package com.wintersold1er.bilitv;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.util.Arrays;
import java.util.zip.Inflater;

/**
 * 直播弹幕协议解析（纯 Java，无 Android 依赖，便于 host 端用真实样本离线验证）。
 *
 * <p>对应规格 live-ws-spec/SPEC.md §3/§6/§7：
 * <ul>
 *   <li>16B 大端包头（total/hlen/ver/op/seq），累积缓冲 + 按 total_size 切分
 *       （WS 帧边界 ≠ 协议包边界）；</li>
 *   <li>ver=2 的 op=5 包体为 zlib 流（{@link Inflater}），解压后按同格式拆内层包；
 *       解压失败只跳过该包；</li>
 *   <li>DANMU_MSG 字段：文本 info[1]、用户名 info[2][1]、颜色 info[0][3]（十进制 RGB）、
 *       时间 info[0][4]（毫秒）。</li>
 * </ul>
 *
 * <p>非线程安全：只在单一收包线程（OkHttp WebSocket 读回调）使用。
 */
public final class LiveDanmakuProtocol {

    public static final Charset UTF_8 = Charset.forName("UTF-8");
    private static final int MAX_PACKET = 1 << 20;   // 1MB 防御上限
    private static final int MAX_INNER = 4 << 20;    // 解压结果 4MB 上限

    private LiveDanmakuProtocol() {
    }

    /** 协议日志钩子（客户端接 android.util.Log；host 验证接 stdout；可为 null）。 */
    public interface LogSink {
        void log(String msg);
    }

    /** 包事件监听。 */
    public interface PacketListener {
        void onAuthReply(int code);

        void onHeartbeatReply(byte[] body);

        void onCommand(String json);

        void onServerDisconnect(byte[] body);

        void onUnknownOp(int op);
    }

    /** 一条弹幕（DANMU_MSG 提取结果）。 */
    public static final class DanmakuMsg {
        public final String text;
        public final String user;
        public final int color;
        public final long tsMs;
        /** 弹幕模式：1=滚动 4=底部 5=顶部（info[0][1]，缺省 1）。 */
        public final int mode;
        /** 字号（info[0][2]，缺省 25）。 */
        public final int fontSize;

        DanmakuMsg(String text, String user, int color, long tsMs, int mode, int fontSize) {
            this.text = text;
            this.user = user;
            this.color = color;
            this.tsMs = tsMs;
            this.mode = mode;
            this.fontSize = fontSize;
        }
    }

    /** 命令粗分类。 */
    public enum CmdType {
        DANMU, GIFT, INTERACT, OTHER
    }

    /**
     * 协议包解析器：累积缓冲 + 切分 + zlib 内层包 + 按 op 分发。
     */
    public static final class PacketParser {

        private final LogSink log;
        private byte[] buf = new byte[8192];
        private int len;
        private int inflateFailures;

        public PacketParser(LogSink log) {
            this.log = log;
        }

        /** 连续解压失败次数（供上层决策是否重连）。 */
        public int inflateFailures() {
            return inflateFailures;
        }

        /** 投入一个 WS 二进制帧；内部按包边界切分并分发。 */
        public void feed(byte[] data, PacketListener l) {
            if (data == null || data.length == 0) {
                return;
            }
            if (len + data.length > buf.length) {
                int need = Math.max(buf.length * 2, len + data.length);
                need = Math.max(need, 8192);
                if (need > MAX_PACKET * 2) {
                    warn("buffer overflow guard, drop " + len + " bytes");
                    len = 0;
                    need = Math.max(8192, data.length);
                }
                buf = Arrays.copyOf(buf, need);
            }
            System.arraycopy(data, 0, buf, len, data.length);
            len += data.length;
            parse(l);
        }

        private void parse(PacketListener l) {
            int off = 0;
            while (len - off >= 16) {
                int total = beInt(buf, off);
                int hlen = beShort(buf, off + 4);
                int ver = beShort(buf, off + 6);
                int op = beInt(buf, off + 8);
                if (total < 16 || total > MAX_PACKET) {
                    // 非法/截断包：丢弃缓冲重同步（防御性，SPEC §8）
                    warn("bad packet total=" + total + " → drop buffer");
                    len = 0;
                    return;
                }
                if (hlen < 16) {
                    hlen = 16;
                }
                if (len - off < total) {
                    break; // 包不完整，等更多数据
                }
                byte[] body = Arrays.copyOfRange(buf, off + hlen, off + total);
                dispatch(op, ver, body, l);
                off += total;
            }
            if (off > 0) {
                System.arraycopy(buf, off, buf, 0, len - off);
                len -= off;
            }
        }

        private void dispatch(int op, int ver, byte[] body, PacketListener l) {
            switch (op) {
                case 8: // AUTH_REPLY
                    try {
                        l.onAuthReply(new JSONObject(new String(body, UTF_8)).optInt("code", -1));
                    } catch (Exception e) {
                        warn("AUTH_REPLY parse failed: " + e);
                        l.onAuthReply(-1);
                    }
                    break;
                case 3: // HEARTBEAT_REPLY（4 字节大端人气值）
                    l.onHeartbeatReply(body);
                    break;
                case 5: // SEND_MSG_REPLY
                    handleCommandPacket(ver, body, l);
                    break;
                case 6: // DISCONNECT_REPLY
                    l.onServerDisconnect(body);
                    break;
                default:
                    l.onUnknownOp(op);
            }
        }

        private void handleCommandPacket(int ver, byte[] body, PacketListener l) {
            if (ver == 2) {
                byte[] inner = inflate(body);
                if (inner == null || inner.length == 0) {
                    return; // 解压失败：跳过该包，不断连
                }
                // 内层可能是多个协议包（各自 16B 头，内层 ver=0）
                boolean any = false;
                int off = 0;
                while (inner.length - off >= 16) {
                    int total = beInt(inner, off);
                    int hlen = beShort(inner, off + 4);
                    if (total < 16 || hlen < 16 || total > MAX_PACKET
                            || inner.length - off < total) {
                        break;
                    }
                    byte[] cmdBody = Arrays.copyOfRange(inner, off + hlen, off + total);
                    l.onCommand(new String(cmdBody, UTF_8));
                    any = true;
                    off += total;
                }
                if (!any) {
                    // 兜底：整段解压结果按单个 JSON 试解析（SPEC §6）
                    l.onCommand(new String(inner, UTF_8));
                }
            } else {
                // ver=0/1：body 直接是命令 JSON
                l.onCommand(new String(body, UTF_8));
            }
        }

        /** zlib 解压；失败返回 null 并计数（跳过该包，不断连）。 */
        private byte[] inflate(byte[] data) {
            Inflater inflater = new Inflater();
            try {
                inflater.setInput(data);
                ByteArrayOutputStream bos =
                        new ByteArrayOutputStream(Math.max(64, data.length * 4));
                byte[] chunk = new byte[4096];
                while (!inflater.finished()) {
                    int n = inflater.inflate(chunk);
                    if (n == 0) {
                        warn("inflate incomplete (needsInput=" + inflater.needsInput()
                                + " dict=" + inflater.needsDictionary() + ")");
                        inflateFailures++;
                        return null;
                    }
                    bos.write(chunk, 0, n);
                    if (bos.size() > MAX_INNER) {
                        warn("inflated too large, skip packet");
                        inflateFailures++;
                        return null;
                    }
                }
                return bos.toByteArray();
            } catch (Exception e) {
                warn("inflate failed (skip packet): " + e);
                inflateFailures++;
                return null;
            } finally {
                inflater.end();
            }
        }

        private void warn(String msg) {
            if (log != null) {
                log.log(msg);
            }
        }
    }

    private static int beInt(byte[] b, int off) {
        return ((b[off] & 0xFF) << 24) | ((b[off + 1] & 0xFF) << 16)
                | ((b[off + 2] & 0xFF) << 8) | (b[off + 3] & 0xFF);
    }

    private static int beShort(byte[] b, int off) {
        return ((b[off] & 0xFF) << 8) | (b[off + 1] & 0xFF);
    }

    /** 命令 JSON 的 cmd 字段粗分类；解析失败返回 OTHER。 */
    public static CmdType classify(String json) {
        try {
            String cmd = new JSONObject(json).optString("cmd", "");
            if ("DANMU_MSG".equals(cmd)) {
                return CmdType.DANMU;
            }
            if ("SEND_GIFT_V2".equals(cmd) || "SEND_GIFT".equals(cmd)) {
                return CmdType.GIFT;
            }
            if ("INTERACT_WORD_V2".equals(cmd) || "INTERACT_WORD".equals(cmd)) {
                return CmdType.INTERACT;
            }
            return CmdType.OTHER;
        } catch (Exception e) {
            return CmdType.OTHER;
        }
    }

    /**
     * 提取 DANMU_MSG；非弹幕或结构异常返回 null。
     * 颜色取 info[0][3]（十进制 RGB，0 视为白色）；时间取 info[0][4]（毫秒，<=0 忽略）。
     */
    public static DanmakuMsg extractDanmaku(String json) {
        try {
            JSONObject cmd = new JSONObject(json);
            if (!"DANMU_MSG".equals(cmd.optString("cmd", ""))) {
                return null;
            }
            JSONArray info = cmd.optJSONArray("info");
            if (info == null || info.length() < 3) {
                return null;
            }
            String text = info.optString(1, "");
            int color = 16777215;
            long ts = 0;
            int mode = 1;      // 缺省滚动
            int fontSize = 25; // 缺省字号（与 VOD 常见值一致）
            JSONArray meta = info.optJSONArray(0);
            if (meta != null) {
                if (meta.length() > 1) {
                    int m = meta.optInt(1, 1);
                    if (m >= 1 && m <= 8) {
                        mode = m; // info[0][1]：1=滚动 4=底部 5=顶部（实测样本佐证）
                    }
                }
                if (meta.length() > 2) {
                    int fs = meta.optInt(2, 0);
                    if (fs >= 10 && fs <= 50) {
                        fontSize = fs; // info[0][2]：实测样本为 25
                    }
                }
                if (meta.length() > 3) {
                    color = meta.optInt(3, color);
                }
                if (meta.length() > 4) {
                    ts = meta.optLong(4, 0);
                }
            }
            String user = "";
            JSONArray u = info.optJSONArray(2);
            if (u != null && u.length() > 1) {
                user = u.optString(1, "");
            }
            return new DanmakuMsg(text, user, color == 0 ? 16777215 : color, ts, mode, fontSize);
        } catch (Exception e) {
            return null;
        }
    }
}