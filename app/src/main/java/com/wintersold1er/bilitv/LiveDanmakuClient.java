package com.wintersold1er.bilitv;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

/**
 * B 站直播弹幕 WebSocket 客户端（协议规格见 live-ws-spec/SPEC.md，已真实验证）。
 *
 * <p>职责：
 * <ul>
 *   <li>WBI 签名后请求 getDanmuInfo 取 token + host_list（失败重试 1 次，间隔 ≥2s；
 *       token 缓存 ~10 分钟复用，避免重复请求）；</li>
 *   <li>连接 {@code wss://<host>:<wss_port=2245>/sub}，onOpen 立即发鉴权包
 *       （op=7 ver=1，5 秒窗口）；心跳 op=2 每 30s；op=3 回包仅记活；</li>
 *   <li>16B 包头解析 + 累积缓冲切分（WS 帧边界 ≠ 包边界）；ver=2 用
 *       经 LiveDanmakuProtocol.PacketParser 解 zlib 后按同格式拆内层包；解压失败跳过该包不断连；</li>
 *   <li>DANMU_MSG → onDanmaku(text, user, color)；SEND_GIFT_V2/INTERACT_WORD_V2 仅计数；</li>
 *   <li>指数退避重连 5→60s，鉴权成功复位；连败 3 次重拉 token；</li>
 *   <li>风控码（-352/-412/-509/-105）→ 停 ≥120s；close() 关 WS + 停心跳，不重连。</li>
 * </ul>
 *
 * <p>线程：内部单线程调度器做 HTTP/重连调度；回调一律投递到主线程。
 * 一个实例对应一个房间；切换房间/退出不复用时必须 close()。
 */
public class LiveDanmakuClient {

    public static final String TAG = "BiliTV.LiveDanmaku";
    private static final Charset UTF_8 = Charset.forName("UTF-8");

    /** UI 回调（均在主线程触发）。 */
    public interface Callback {
        /** 鉴权成功（op=8 code=0）。 */
        void onConnected();

        /** 收到弹幕。color 为十进制 RGB（info[0][3]）；tsMs 为服务器毫秒时间（info[0][4]）。 */
        void onDanmaku(String text, String user, int color, long tsMs);

        /**
         * 收到弹幕（含模式/字号，供飞行弹幕渲染）。mode：1=滚动 4=底部 5=顶部；
         * fontSize：服务器字号（常见 18/25）。默认回落 onDanmaku，保持旧实现兼容。
         */
        default void onDanmakuEx(String text, String user, int color, long tsMs,
                                 int mode, int fontSize) {
            onDanmaku(text, user, color, tsMs);
        }

        /**
         * 出错。willRetry=true 表示客户端会自动重试/重连。
         */
        void onError(String message, boolean willRetry);

        /** close() 主动关闭后触发（WS 已关、心跳已停）。 */
        void onClosed();
    }

    private static final String DANMU_INFO_URL =
            "https://api.live.bilibili.com/xlive/web-room/v1/index/getDanmuInfo";
    private static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    private static final int WSS_PORT = 2245;
    private static final long HEARTBEAT_INTERVAL_MS = 30_000L;
    /** 连续无数据超过该时长视为死链，主动断开重连。 */
    private static final long DEAD_LINK_MS = 90_000L;
    private static final long BACKOFF_MIN_MS = 5_000L;
    private static final long BACKOFF_MAX_MS = 60_000L;
    /** 风控码命中后的暂停时长（≥120s）。 */
    private static final long RISK_PAUSE_MS = 120_000L;
    /** B 站请求间隔纪律：≥2s、串行。 */
    private static final long MIN_API_INTERVAL_MS = 2_000L;
    private static final long TOKEN_TTL_MS = 10L * 60L * 1000L;
    private static final int MAX_CONSECUTIVE_FOR_REFETCH = 3;

    private final OkHttpClient http;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Callback callback;
    private final ScheduledExecutorService sched =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "live-danmaku");
                t.setDaemon(true);
                return t;
            });

    // ---- 会话状态（调度线程/主线程访问，volatile 保证可见性）----
    private volatile boolean closed;
    private volatile long roomId;
    private volatile WebSocket ws;
    private final LiveDanmakuProtocol.PacketParser parser =
            new LiveDanmakuProtocol.PacketParser(m -> Log.w(TAG, m));

    private String token;
    private long tokenAtMs;
    private final List<String> hosts = new ArrayList<>();
    private int hostIdx;
    private long backoffMs = BACKOFF_MIN_MS;
    private int consecutiveFailures;
    private boolean reconnectScheduled;
    private volatile long lastRecvMs;
    private volatile long riskUntilMs;
    private ScheduledFuture<?> heartbeatTask;

    // ---- 统计（风控记录/验收）----
    private int danmuInfoCount;
    private int wsConnectCount;
    private int danmuCount;
    private int giftCount;
    private int interactCount;

    public LiveDanmakuClient(Callback callback) {
        this.callback = callback;
        // WebSocket 长连接：读超时禁用，避免心跳间隙被误杀（SPEC §9.4）。
        // 强制 HTTP/1.1：实测 B 站风控对「Conscrypt/JSSE 指纹 + h2 ALPN + 无 buvid」
        // 组合返回 -352；带 buvid3 后 JSSE 可通过，但 redroid Conscrypt + h2 仍 -352，
        // 收敛 ALPN 为 http/1.1 进一步降低机器人特征（curl h1 / python h1 实测均 code=0）。
        this.http = new OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .writeTimeout(10, TimeUnit.SECONDS)
                .protocols(java.util.Collections.singletonList(okhttp3.Protocol.HTTP_1_1))
                .build();
    }

    /**
     * 启动：取弹幕服务器信息（WBI）→ 连接 WS。
     * 每个实例只调用一次；close() 后不可复用（需新建实例）。
     */
    public void start(long roomId) {
        this.roomId = roomId;
        this.closed = false;
        this.hostIdx = 0;
        this.backoffMs = BACKOFF_MIN_MS;
        this.consecutiveFailures = 0;
        Log.i(TAG, "start room=" + roomId);
        sched.execute(this::bootSequence);
    }

    /** 主动关闭：关 WS、停心跳、取消重连，不再自动恢复。幂等。 */
    public void close() {
        if (closed && heartbeatTask == null && ws == null) {
            return;
        }
        closed = true;
        main.removeCallbacksAndMessages(null);
        if (heartbeatTask != null) {
            heartbeatTask.cancel(false);
            heartbeatTask = null;
        }
        WebSocket w = ws;
        ws = null;
        if (w != null) {
            try {
                w.close(1000, "client-close");
                // 部分服务器不立即响应 close 帧仍持续推流；cancel 强制断开，
                // 确保退出直播间后不再产生任何 WS 流量。
                w.cancel();
            } catch (Exception ignored) {
                // 关闭失败无需处理：进程退出路径
            }
            Log.i(TAG, "WS close sent");
        }
        sched.shutdownNow();
        Log.i(TAG, "closed. stats: " + statsLine());
        main.post(callback::onClosed);
    }

    /** 是否处于活跃会话（未 close 且已指定房间）。 */
    public boolean isActive() {
        return !closed && roomId > 0;
    }

    /** 统计串（nav 计数在 WbiSigner）。 */
    public String statsLine() {
        return "danmu=" + danmuCount + ", giftV2=" + giftCount + ", interactV2=" + interactCount
                + ", danmuInfoReq=" + danmuInfoCount + ", wsConn=" + wsConnectCount
                + ", navReq=" + WbiSigner.navRequestCount() + ", inflateFail=" + parser.inflateFailures();
    }

    // ---------------------------------------------------------------- 启动/取信息

    private void bootSequence() {
        if (closed) {
            return;
        }
        // token 缓存复用（同房间 ~10 分钟内不再打 getDanmuInfo）
        if (token != null && System.currentTimeMillis() - tokenAtMs < TOKEN_TTL_MS) {
            Log.i(TAG, "reuse cached token (age="
                    + ((System.currentTimeMillis() - tokenAtMs) / 1000) + "s)");
            connectNextHost();
            return;
        }
        fetchDanmuInfo(true);
    }

    /**
     * getDanmuInfo（WBI 签名）。allowRetry=true 时失败重试 1 次（间隔 ≥2s）；
     * 风控码命中 → 停 ≥120s 后再试。
     */
    private void fetchDanmuInfo(final boolean allowRetry) {
        if (closed) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now < riskUntilMs) {
            long wait = riskUntilMs - now;
            Log.w(TAG, "risk-control cooldown " + (wait / 1000) + "s, postpone getDanmuInfo");
            postError("弹幕接口风控冷却中，稍后重连", true);
            main.postDelayed(() -> fetchDanmuInfo(true), wait);
            return;
        }
        sched.execute(() -> {
            if (closed) {
                return;
            }
            try {
                String mixin = WbiSigner.mixinKey(http);
                Map<String, String> params = new HashMap<>(2);
                params.put("room_id", String.valueOf(roomId));
                params.put("id", String.valueOf(roomId));
                // 串行 + ≥2s 间隔纪律：getDanmuInfo 与 nav 共享 WbiSigner 闸门
                WbiSigner.awaitApiSlot(MIN_API_INTERVAL_MS);
                String query = WbiSigner.signParams(params, mixin);
                Request req = new Request.Builder()
                        .url(DANMU_INFO_URL + "?" + query)
                        .header("User-Agent", UA)
                        .header("Referer", "https://live.bilibili.com/")
                        .header("Cookie", WbiSigner.buvid3Cookie())
                        .build();
                danmuInfoCount++;
                Log.i(TAG, "getDanmuInfo #" + danmuInfoCount + " room=" + roomId);
                try (Response resp = http.newCall(req).execute()) {
                    String text = resp.body() == null ? "" : resp.body().string();
                    JSONObject root = new JSONObject(text);
                    int code = root.optInt("code", -1);
                    if (isRiskCode(code)) {
                        riskUntilMs = System.currentTimeMillis() + RISK_PAUSE_MS;
                        WbiSigner.invalidateCache();
                        Log.w(TAG, "getDanmuInfo RISK code=" + code
                                + " → pause " + (RISK_PAUSE_MS / 1000) + "s");
                        postError("弹幕接口风控（code=" + code + "），暂停 120 秒", true);
                        main.postDelayed(() -> fetchDanmuInfo(true), RISK_PAUSE_MS);
                        return;
                    }
                    if (code != 0) {
                        throw new IOException("getDanmuInfo code=" + code
                                + " msg=" + root.optString("message"));
                    }
                    JSONObject data = root.getJSONObject("data");
                    String t = data.optString("token", "");
                    if (t.isEmpty()) {
                        throw new IOException("empty token");
                    }
                    token = t;
                    tokenAtMs = System.currentTimeMillis();
                    synchronized (hosts) {
                        hosts.clear();
                        JSONArray arr = data.optJSONArray("host_list");
                        if (arr != null) {
                            for (int i = 0; i < arr.length(); i++) {
                                JSONObject h = arr.optJSONObject(i);
                                if (h != null) {
                                    String host = h.optString("host", "");
                                    if (!host.isEmpty()) {
                                        hosts.add(host);
                                    }
                                }
                            }
                        }
                    }
                    if (hosts.isEmpty()) {
                        throw new IOException("empty host_list");
                    }
                    hostIdx = 0;
                    Log.i(TAG, "getDanmuInfo ok: hosts=" + hosts.size()
                            + " tokenLen=" + token.length()
                            + " first=" + hosts.get(0));
                    connectNextHost();
                }
            } catch (Exception e) {
                if (closed) {
                    return;
                }
                Log.w(TAG, "getDanmuInfo failed: " + e);
                if (allowRetry) {
                    // 重试 1 次，间隔 ≥2s
                    main.postDelayed(() -> fetchDanmuInfo(false), MIN_API_INTERVAL_MS);
                } else {
                    postError("获取弹幕服务器失败：" + e.getMessage(), true);
                    scheduleReconnect("danmuinfo-failed");
                }
            }
        });
    }

    private static boolean isRiskCode(int code) {
        return code == -352 || code == -412 || code == -509 || code == -105;
    }

    // ---------------------------------------------------------------- WebSocket

    private void connectNextHost() {
        if (closed) {
            return;
        }
        String host;
        synchronized (hosts) {
            if (hostIdx >= hosts.size()) {
                host = null;
            } else {
                host = hosts.get(hostIdx);
            }
        }
        if (host == null) {
            Log.w(TAG, "host list exhausted → refetch danmuInfo");
            scheduleReconnect("hosts-exhausted");
            return;
        }
        wsConnectCount++;
        Log.i(TAG, "WS connect #" + wsConnectCount + " wss://" + host + ":" + WSS_PORT + "/sub");
        Request req = new Request.Builder()
                .url("wss://" + host + ":" + WSS_PORT + "/sub")
                .header("User-Agent", UA)
                .header("Origin", "https://live.bilibili.com")
                .header("Cookie", WbiSigner.buvid3Cookie())
                .build();
        ws = http.newWebSocket(req, new WebSocketListener() {
            @Override
            public void onOpen(WebSocket webSocket, Response response) {
                // 鉴权必须在连接后 5 秒内发送（SPEC §4.1）
                Log.i(TAG, "WS open → send auth (room=" + roomId + ")");
                JSONObject auth = new JSONObject();
                try {
                    auth.put("uid", 0);
                    auth.put("roomid", roomId);
                    auth.put("protover", 2);
                    auth.put("platform", "web");
                    auth.put("type", 2);
                    auth.put("key", token == null ? "" : token);
                    sendPacket(webSocket, 7, 1, auth.toString().getBytes(UTF_8));
                } catch (Exception e) {
                    Log.e(TAG, "auth build failed", e);
                }
            }

            @Override
            public void onMessage(WebSocket webSocket, String text) {
                // 服务器消息均为二进制帧；文本帧忽略
            }

            @Override
            public void onMessage(WebSocket webSocket, ByteString bytes) {
                if (closed) {
                    // 主动关闭后服务器可能仍在推送在途帧（graceful close 不保证立即断流）；
                    // 丢弃而非继续解析，避免退出直播间后 WS 流量与回调泄漏。
                    return;
                }
                lastRecvMs = System.currentTimeMillis();
                parser.feed(bytes.toByteArray(), parserListener);
            }

            @Override
            public void onClosing(WebSocket webSocket, int code, String reason) {
                webSocket.close(1000, null);
            }

            @Override
            public void onClosed(WebSocket webSocket, int code, String reason) {
                if (!closed) {
                    Log.i(TAG, "WS closed code=" + code + " reason=" + reason);
                    advanceHost();
                    scheduleReconnect("closed");
                }
            }

            @Override
            public void onFailure(WebSocket webSocket, Throwable t, Response response) {
                if (!closed) {
                    Log.w(TAG, "WS failure: " + t
                            + (response != null ? " http=" + response.code() : ""));
                    advanceHost();
                    scheduleReconnect("failure");
                }
            }
        });
        startHeartbeat();
    }

    private void advanceHost() {
        synchronized (hosts) {
            if (!hosts.isEmpty()) {
                hostIdx = Math.min(hostIdx + 1, hosts.size());
            }
        }
    }

    /** 发送协议包：16B 大端头（total/hlen=16/ver/op/seq=1）+ body。 */
    private static void sendPacket(WebSocket webSocket, int op, int ver, byte[] body) {
        if (webSocket == null) {
            return;
        }
        ByteBuffer head = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN);
        head.putInt(16 + body.length)
                .putShort((short) 16)
                .putShort((short) ver)
                .putInt(op)
                .putInt(1);
        byte[] packet = new byte[16 + body.length];
        System.arraycopy(head.array(), 0, packet, 0, 16);
        System.arraycopy(body, 0, packet, 16, body.length);
        webSocket.send(ByteString.of(packet));
    }

    // ---------------------------------------------------------------- 心跳

    private void startHeartbeat() {
        stopHeartbeat();
        lastRecvMs = System.currentTimeMillis();
        heartbeatTask = sched.scheduleAtFixedRate(() -> {
            if (closed) {
                return;
            }
            long now = System.currentTimeMillis();
            if (now - lastRecvMs > DEAD_LINK_MS) {
                Log.w(TAG, "dead link: no data for >" + (DEAD_LINK_MS / 1000) + "s → reconnect");
                closeWsQuietly();
                scheduleReconnect("heartbeat-timeout");
                return;
            }
            WebSocket w = ws;
            if (w != null) {
                // 应用层心跳 op=2（服务器只认这个，WS ping 不能替代）
                sendPacket(w, 2, 1, "{}".getBytes(UTF_8));
                Log.d(TAG, "heartbeat sent (op=2)");
            }
        }, HEARTBEAT_INTERVAL_MS, HEARTBEAT_INTERVAL_MS, TimeUnit.MILLISECONDS);
    }

    private void stopHeartbeat() {
        if (heartbeatTask != null) {
            heartbeatTask.cancel(false);
            heartbeatTask = null;
            Log.i(TAG, "heartbeat cancelled");
        }
    }

    private void closeWsQuietly() {
        WebSocket w = ws;
        ws = null;
        if (w != null) {
            try {
                w.close(1000, "reconnect");
            } catch (Exception ignored) {
                // 忽略
            }
        }
    }

    // ---------------------------------------------------------------- 收包分发

    private final LiveDanmakuProtocol.PacketListener parserListener = new LiveDanmakuProtocol.PacketListener() {
        @Override
        public void onAuthReply(int code) {
            if (code == 0) {
                backoffMs = BACKOFF_MIN_MS;
                consecutiveFailures = 0;
                Log.i(TAG, "AUTH_REPLY code=0 → connected room=" + roomId);
                main.post(callback::onConnected);
            } else if (code == -101) {
                Log.w(TAG, "AUTH_REPLY code=-101 (token error) → refetch token");
                token = null;
                closeWsQuietly();
                scheduleReconnect("token-error");
            } else {
                Log.w(TAG, "AUTH_REPLY code=" + code + " → refetch token + reconnect");
                token = null;
                closeWsQuietly();
                scheduleReconnect("auth-failed");
            }
        }

        @Override
        public void onHeartbeatReply(byte[] body) {
            lastRecvMs = System.currentTimeMillis();
            // body 为 4 字节大端人气值，非 JSON，忽略
            if (body != null && body.length == 4) {
                int pop = ((body[0] & 0xFF) << 24) | ((body[1] & 0xFF) << 16)
                        | ((body[2] & 0xFF) << 8) | (body[3] & 0xFF);
                Log.d(TAG, "heartbeat reply, popularity=" + pop);
            }
        }

        @Override
        public void onCommand(String json) {
            handleCommand(json);
        }

        @Override
        public void onServerDisconnect(byte[] body) {
            Log.w(TAG, "server DISCONNECT_REPLY → reconnect");
            closeWsQuietly();
            scheduleReconnect("server-disconnect");
        }

        @Override
        public void onUnknownOp(int op) {
            Log.d(TAG, "ignore op=" + op);
        }
    };

    /** 解析命令 JSON：委托 LiveDanmakuProtocol 分类/提取；礼物/进场 V2 仅计数；其余忽略。 */
    private void handleCommand(String json) {
        try {
            LiveDanmakuProtocol.CmdType type = LiveDanmakuProtocol.classify(json);
            switch (type) {
                case DANMU:
                    LiveDanmakuProtocol.DanmakuMsg msg = LiveDanmakuProtocol.extractDanmaku(json);
                    if (msg == null) {
                        return; // 非弹幕或结构异常
                    }
                    danmuCount++;
                    if (danmuCount <= 10 || danmuCount % 50 == 0) {
                        Log.i(TAG, "DANMU_MSG #" + danmuCount + " user=" + msg.user
                                + " color=" + msg.color + " text=" + msg.text);
                    }
                    final String ft = msg.text;
                    final String fu = msg.user;
                    final int fc = msg.color;
                    final long fts = msg.tsMs > 0 ? msg.tsMs : System.currentTimeMillis();
                    final int fmode = msg.mode;
                    final int ffs = msg.fontSize;
                    main.post(() -> callback.onDanmakuEx(ft, fu, fc, fts, fmode, ffs));
                    break;
                case GIFT:
                    giftCount++;
                    Log.d(TAG, "SEND_GIFT count=" + giftCount + " (protobuf 载荷，忽略)");
                    break;
                case INTERACT:
                    interactCount++;
                    Log.d(TAG, "INTERACT_WORD count=" + interactCount + " (忽略)");
                    break;
                default:
                    // 其余 cmd（LOG_IN_NOTICE/WATCHED_CHANGE/ONLINE_RANK_*/ENTRY_EFFECT/...）忽略
                    break;
            }
        } catch (Exception e) {
            Log.w(TAG, "command parse failed: " + e);
        }
    }

    // ---------------------------------------------------------------- 重连

    /** 指数退避 5→60s；风控冷却期内延迟拉长到冷却结束；连败 ≥3 次重拉 token。 */
    private synchronized void scheduleReconnect(String reason) {
        if (closed || reconnectScheduled) {
            return;
        }
        reconnectScheduled = true;
        consecutiveFailures++;
        if (consecutiveFailures >= MAX_CONSECUTIVE_FOR_REFETCH) {
            Log.i(TAG, "consecutive failures=" + consecutiveFailures + " → refetch token");
            token = null;
        }
        long delay = backoffMs;
        long now = System.currentTimeMillis();
        if (now < riskUntilMs) {
            delay = Math.max(delay, riskUntilMs - now);
        }
        Log.i(TAG, "reconnect (" + reason + ") in " + delay + "ms, failures="
                + consecutiveFailures);
        final String fReason = reason;
        main.postDelayed(() -> {
            reconnectScheduled = false;
            attemptReconnect(fReason);
        }, delay);
        backoffMs = Math.min(backoffMs * 2, BACKOFF_MAX_MS);
        postError("弹幕连接断开，" + (delay / 1000) + " 秒后重连", true);
    }

    private void attemptReconnect(String reason) {
        if (closed) {
            return;
        }
        Log.i(TAG, "attempt reconnect after " + reason);
        bootSequence();
    }

    // ---------------------------------------------------------------- 回调投递

    private void postConnected() {
        main.post(callback::onConnected);
    }

    private void postError(final String message, final boolean willRetry) {
        main.post(() -> callback.onError(message, willRetry));
    }

}