package com.wintersold1er.bilitv;

import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * 弹幕解析器（零第三方依赖，纯 Java）：
 * - {@link #parseSegSo(byte[])}：seg.so 分段弹幕 protobuf。顶层 field 1（wire 2）为
 *   repeated DanmakuElem；Elem 内 f1=id、f2=progress(毫秒)、f3=mode、f4=fontsize、
 *   f5=color、f6=id_str、f7=text、f8=ctime、f9=weight。未知字段一律跳过，
 *   单个元素损坏只跳过该元素（不抛异常），防止越界/截断击穿调用方。
 * - {@link #parseListSo(byte[])}：list.so 旧版通道。响应体是 raw deflate（无 zlib 头，
 *   wbits=-15，实测确认），解压后为 XML：{@code <d p="time,mode,fontsize,color,...">文本</d>}，
 *   文本直接在 <d> 标签内（无 <p> 子标签）。解压失败时回退尝试 zlib 包装格式。
 */
public final class DanmakuParser {

    private static final String TAG = "BiliTV.DanmakuParse";

    private DanmakuParser() {
    }

    // ---------------------------------------------------------------- seg.so protobuf

    /** list.so XML 单条弹幕：<d p="...">text</d>。 */
    private static final Pattern XML_D =
            Pattern.compile("<d\\s+p=\"([^\"]*)\">([\\s\\S]*?)</d>");

    /**
     * 解析 seg.so protobuf 字节流。任何坏字段/坏元素只跳过，不抛出。
     *
     * @param data seg.so 响应体（application/octet-stream）
     * @return 弹幕列表（可能为空，不为 null）
     */
    public static List<DanmakuItem> parseSegSo(byte[] data) {
        List<DanmakuItem> out = new ArrayList<>();
        if (data == null || data.length == 0) {
            return out;
        }
        int[] pos = {0};
        int badElems = 0;
        String truncReason = null;
        try {
            while (pos[0] < data.length) {
                long key = readVarint(data, pos);
                int field = (int) (key >>> 3);
                int wireType = (int) (key & 7);
                if (field == 1 && wireType == 2) {
                    // repeated DanmakuElem（长度前缀）
                    long len = readVarint(data, pos);
                    if (len < 0 || len > Integer.MAX_VALUE - pos[0]) {
                        truncReason = "elem len invalid @" + pos[0];
                        break; // 截断/损坏：停止而不是越界
                    }
                    int start = pos[0];
                    int end = start + (int) len;
                    if (end > data.length) {
                        truncReason = "elem body truncated @" + pos[0] + " need " + len
                                + " have " + (data.length - pos[0]);
                        break;
                    }
                    DanmakuItem item = parseElem(data, start, end);
                    if (item != null) {
                        out.add(item);
                    } else {
                        badElems++; // 坏元素：跳过并计数（不静默）
                    }
                    pos[0] = end;
                } else {
                    pos[0] = skipField(data, pos, wireType); // field 4/5 等附加信息：跳过
                }
            }
        } catch (RuntimeException e) {
            // 结构损坏：保留已解析出的部分（截断保护），记录原因不静默
            truncReason = "structure corrupt @" + pos[0] + ": "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
        if (badElems > 0 || truncReason != null) {
            Log.w(TAG, "parseSegSo: items=" + out.size() + ", badElems=" + badElems
                    + (truncReason == null ? "" : ", " + truncReason));
        }
        return out;
    }

    /** 解析单个 DanmakuElem；文本缺失/为空的元素返回 null（无用数据）。 */
    private static DanmakuItem parseElem(byte[] b, int start, int end) {
        DanmakuItem item = new DanmakuItem();
        boolean hasText = false;
        int[] pos = {start};
        while (pos[0] < end) {
            long key = readVarint(b, pos);
            int field = (int) (key >>> 3);
            int wireType = (int) (key & 7);
            if (wireType == 0) {
                long v = readVarint(b, pos);
                switch (field) {
                    case 1: item.id = v; break;              // id（int64）
                    case 2: item.progressMs = v; break;      // progress 毫秒
                    case 3: item.mode = (int) v; break;
                    case 4: item.fontSize = (int) v; break;
                    case 5: item.color = (int) v; break;
                    case 8: item.ctime = v; break;
                    default: break;                          // f9 weight 等忽略
                }
            } else if (wireType == 2) {
                long len = readVarint(b, pos);
                if (len < 0 || len > Integer.MAX_VALUE - pos[0] || pos[0] + len > end) {
                    return null; // 截断：放弃该元素
                }
                int s = pos[0];
                if (field == 7) {
                    // f7=text（注意 f6 是 hex id_str，文本在 f7）；
                    // 去首尾空白，与勘察参考实现一致，避免纯空白弹幕
                    String t = new String(b, s, (int) len, java.nio.charset.StandardCharsets.UTF_8);
                    item.text = t == null ? null : t.trim();
                    hasText = item.text != null && !item.text.isEmpty();
                }
                pos[0] = s + (int) len;
            } else {
                pos[0] = skipField(b, pos, wireType);
            }
        }
        return hasText ? item : null;
    }

    /** 读取 LEB128 varint；越界/超长抛 IndexOutOfBoundsException（由调用方兜底）。 */
    private static long readVarint(byte[] b, int[] pos) {
        long result = 0;
        int shift = 0;
        while (true) {
            if (pos[0] >= b.length) {
                throw new IndexOutOfBoundsException("varint truncated at " + pos[0]);
            }
            byte cur = b[pos[0]++];
            result |= ((long) (cur & 0x7F)) << shift;
            if ((cur & 0x80) == 0) {
                return result;
            }
            shift += 7;
            if (shift >= 64) {
                throw new IndexOutOfBoundsException("varint too long");
            }
        }
    }

    /** 按 wire type 跳过一个字段；返回新的读取位置。 */
    private static int skipField(byte[] b, int[] pos, int wireType) {
        switch (wireType) {
            case 0: // varint
                readVarint(b, pos);
                return pos[0];
            case 1: // 64-bit
                requireCapacity(b, pos[0] + 8);
                return pos[0] + 8;
            case 2: { // 长度前缀
                long len = readVarint(b, pos);
                if (len < 0 || len > Integer.MAX_VALUE - pos[0]) {
                    throw new IndexOutOfBoundsException("length prefix corrupted");
                }
                requireCapacity(b, pos[0] + (int) len);
                return pos[0] + (int) len;
            }
            case 5: // 32-bit
                requireCapacity(b, pos[0] + 4);
                return pos[0] + 4;
            default:
                // wire 3/4（group）在弹幕协议中不存在；无法安全前进，按截断处理
                throw new IndexOutOfBoundsException("unsupported wire type " + wireType);
        }
    }

    private static void requireCapacity(byte[] b, int need) {
        if (need < 0 || need > b.length) {
            throw new IndexOutOfBoundsException("truncated payload at " + need);
        }
    }

    // ---------------------------------------------------------------- list.so XML + deflate

    /**
     * 解析 list.so 响应体（raw deflate，wbits=-15）。
     *
     * @throws IOException 解压彻底失败（raw 与 zlib 两种格式都解不出）
     */
    public static List<DanmakuItem> parseListSo(byte[] data) throws IOException {
        List<DanmakuItem> out = new ArrayList<>();
        if (data == null || data.length == 0) {
            return out;
        }
        byte[] xml = inflateDeflate(data);
        String text = new String(xml, java.nio.charset.StandardCharsets.UTF_8);
        Matcher m = XML_D.matcher(text);
        while (m.find()) {
            try {
                DanmakuItem item = parseXmlAttrs(m.group(1), m.group(2));
                if (item != null) {
                    out.add(item);
                }
            } catch (RuntimeException e) {
                // 单条属性损坏：跳过该条，继续解析后续
            }
        }
        return out;
    }

    /** p 属性 9 字段：time(秒,浮点),mode,fontsize,color,ctime,pool,uid_hash,id,weight。 */
    private static DanmakuItem parseXmlAttrs(String pAttr, String rawText) {
        String[] parts = pAttr.split(",");
        if (parts.length < 4) {
            return null;
        }
        DanmakuItem item = new DanmakuItem();
        double seconds = Double.parseDouble(parts[0].trim());
        item.progressMs = (long) (seconds * 1000);
        item.mode = (int) Double.parseDouble(parts[1].trim());
        item.fontSize = (int) Double.parseDouble(parts[2].trim());
        item.color = (int) Double.parseDouble(parts[3].trim());
        if (parts.length >= 5) {
            item.ctime = (long) Double.parseDouble(parts[4].trim());
        }
        String t = decodeXmlEntities(rawText);
        if (t != null) {
            t = t.trim(); // 与勘察参考实现一致：去首尾空白
        }
        if (t == null || t.isEmpty()) {
            return null;
        }
        item.text = t;
        return item;
    }

    /** 常见 XML 实体反转义（弹幕文本里出现 &amp; 等）。 */
    private static String decodeXmlEntities(String s) {
        if (s == null || s.indexOf('&') < 0) {
            return s;
        }
        StringBuilder sb = new StringBuilder(s.length());
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c != '&') {
                sb.append(c);
                i++;
                continue;
            }
            int semi = s.indexOf(';', i);
            if (semi < 0 || semi - i > 10) {
                sb.append(c);
                i++;
                continue;
            }
            String entity = s.substring(i + 1, semi);
            if ("amp".equals(entity)) {
                sb.append('&');
            } else if ("lt".equals(entity)) {
                sb.append('<');
            } else if ("gt".equals(entity)) {
                sb.append('>');
            } else if ("quot".equals(entity)) {
                sb.append('"');
            } else if ("apos".equals(entity)) {
                sb.append('\'');
            } else {
                sb.append('&').append(entity).append(';');
            }
            i = semi + 1;
        }
        return sb.toString();
    }

    /**
     * 解压 list.so 响应体：优先 raw deflate（wbits=-15，实测无 zlib 头）；
     * 失败回退标准 zlib 包装。截断数据接受已解压部分（XML 正则只取完整 <d> 条目）。
     */
    static byte[] inflateDeflate(byte[] data) throws IOException {
        try {
            return inflateRun(new Inflater(true), data);
        } catch (DataFormatException rawFail) {
            try {
                return inflateRun(new Inflater(false), data);
            } catch (DataFormatException | IOException zlibFail) {
                throw new IOException("弹幕数据解压失败", rawFail);
            }
        }
    }

    private static byte[] inflateRun(Inflater inf, byte[] data) throws IOException, DataFormatException {
        try {
            inf.setInput(data);
            int capacity = Math.min(64 * 1024 * 1024, Math.max(256 * 1024, data.length * 8));
            byte[] buf = new byte[64 * 1024];
            ByteArrayOutputStream bos = new ByteArrayOutputStream(Math.min(capacity, data.length * 4 + 1024));
            while (!inf.finished()) {
                int n = inf.inflate(buf);
                if (n <= 0) {
                    // 无进展（输入耗尽/截断/需要字典）：接受已解压部分，避免死循环
                    break;
                }
                bos.write(buf, 0, n);
                if (bos.size() > capacity) {
                    throw new IOException("解压结果超过上限");
                }
            }
            return bos.toByteArray();
        } finally {
            inf.end();
        }
    }
}