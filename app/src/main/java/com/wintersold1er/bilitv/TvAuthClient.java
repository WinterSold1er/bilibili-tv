package com.wintersold1er.bilitv;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * TV 端扫码登录客户端（官方 TV 客户端协议，2026-12-09 探测实证，
 * 见 replica-audit12/tv-login-probe/REPORT.md）：
 * - 申请二维码 POST /x/passport-tv-login/qrcode/auth_code：
 *   最小参数集 local_id（buvid 格式，必需，缺 → -400）+ ts + appkey + sign
 *   → code=0，data.auth_code（32 hex）+ data.url（二维码内容）；
 * - 轮询 POST /x/passport-tv-login/qrcode/poll：同签名参数 + auth_code →
 *   86039 未扫码 / 86038 已失效 / 0 成功（data.access_token 即 TV access_key，
 *   另含 refresh_token/expires_in/mid）；
 * - 签名 sign = md5(除 sign 外参数按 key 字典序、值 RFC 3986 百分号编码拼成 k=v&... 串
 *   + app_secret)（探测报告 §3，服务端真校验：错 sign → -3）；
 * - ts 无防重放时间窗、UA 无要求、二维码会话不绑 appkey（报告 §3 消融实测）；
 * - 轮询建议 ≥3s 一次（由调用方 LoginActivity 控制间隔），二维码有效期 ≥7 分钟；
 * - 纯签名/解析函数不触碰 Android API / 网络 / SharedPreferences，
 *   可在 JVM 单元测试中直接验证。
 *
 * 安全：appkey/appsec 为 B 站 TV 客户端公开常量（构造标准客户端签名用，
 * 非个人凭据）；access_key 等同账号凭据——绝不打日志、绝不进 UI，
 * 只经 {@link TvAuthStore} 落本机私有 prefs。
 */
public final class TvAuthClient {

    private static final String TAG = "BiliTV.TvAuth";

    /** B 站 TV 客户端公开 appkey/appsec（探测报告 §3 实测可用，非个人凭据）。 */
    public static final String APPKEY = "4409e2ce8ffd12b8";
    public static final String APPSEC = "59b43e04ad6965f34319062b478f83dd";

    public static final String AUTH_CODE_URL =
            "https://passport.bilibili.com/x/passport-tv-login/qrcode/auth_code";
    public static final String POLL_URL =
            "https://passport.bilibili.com/x/passport-tv-login/qrcode/poll";

    /** 轮询状态码（探测报告 §2 实测）。 */
    public static final int POLL_OK = 0;
    public static final int POLL_NOT_SCANNED = 86039;
    public static final int POLL_EXPIRED = 86038;
    /** 签名错误：服务端校验 sign 失败（探测报告 §3）。 */
    public static final int CODE_SIGN_ERROR = -3;
    /** 请求参数错误（如缺 local_id / auth_code）。 */
    public static final int CODE_BAD_PARAM = -400;

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .build();
    /** 主线程回调 Handler：懒初始化——纯签名/解析函数（JVM 单测直接调用）
     *  不触发 Android 主线程 API。 */
    private static Handler MAIN;
    private static final MediaType FORM =
            MediaType.parse("application/x-www-form-urlencoded");

    private static synchronized Handler main() {
        if (MAIN == null) {
            MAIN = new Handler(Looper.getMainLooper());
        }
        return MAIN;
    }

    private TvAuthClient() {
    }

    // ---------------------------------------------------------------- 纯逻辑：签名

    /**
     * TV 登录标准签名（探测报告 §3 已服务端验证）：除 sign 外全部参数按 key
     * 字典序（TreeMap 自然序）排序，值做 RFC 3986 百分号编码
     * （官方 SignedQuery.b() 口径：空格→%20、*→%2A、~ 不编码、+→%2B；
     * 区别于 URLEncoder 的 form 编码空格→+、* 保留、~→%7E），
     * 拼成 k=v&k=v... 串后末尾直接拼 app_secret，取 32 位小写 MD5。
     * sign 本身不参与排序拼接。QR 链路参数（local_id/ts/auth_code/appkey）
     * 均为字母数字，RFC 3986 与 form 编码结果相同，切换不影响已实证的
     * 扫码申请/轮询；含空格/特殊字符的公共参数（model/brand 等）才需要
     * 与官方 native 签名串一致。
     *
     * @param params 待签名参数（null 键/值跳过；调用方保证 sign 不在其中）
     * @param appsec 客户端 app_secret
     * @return 32 位小写十六进制 MD5
     */
    public static String signParams(Map<String, String> params, String appsec) {
        if (params == null || params.isEmpty()) {
            throw new IllegalArgumentException("签名参数为空");
        }
        StringBuilder sb = new StringBuilder();
        // 先过滤 null 键/值再入 TreeMap（TreeMap 不接受 null 键），
        // 与 encodeFormBody 共用同一过滤口径。
        TreeMap<String, String> sorted = new TreeMap<String, String>();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (e.getKey() != null && e.getValue() != null) {
                sorted.put(e.getKey(), e.getValue());
            }
        }
        for (Map.Entry<String, String> e : sorted.entrySet()) {
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(e.getKey()).append('=').append(rfc3986Encode(e.getValue()));
        }
        if (sb.length() == 0) {
            throw new IllegalArgumentException("签名参数无有效键值");
        }
        sb.append(appsec == null ? "" : appsec);
        return md5Hex(sb.toString());
    }

    /**
     * RFC 3986 百分号编码（UTF-8）：仅未保留字符
     * {@code A-Z a-z 0-9 - _ . ~} 原样保留，其余字节一律 {@code %XX}
     * （大写 hex）。与官方 SignedQuery.b() 一致：空格→%20、*→%2A、
     * +→%2B、~ 保留。签名与表单 body 均用此编码（%20 与 + 在表单
     * 解析端等价解码为空格，签名串以解码后值重新 RFC 3986 编码为准）。
     */
    public static String rfc3986Encode(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (byte b : s.getBytes(Charset.forName("UTF-8"))) {
            int c = b & 0xFF;
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                    || (c >= '0' && c <= '9')
                    || c == '-' || c == '_' || c == '.' || c == '~') {
                sb.append((char) c);
            } else {
                // 大写 hex（%2A 而非 %2a）：与官方 SignedQuery.b() 口径一致
                sb.append('%');
                sb.append("0123456789ABCDEF".charAt((c >> 4) & 0xF));
                sb.append("0123456789ABCDEF".charAt(c & 0xF));
            }
        }
        return sb.toString();
    }

    /** 32 位小写 MD5。 */
    public static String md5Hex(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(s.getBytes(Charset.forName("UTF-8")));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("MD5 不可用", e);
        }
    }

    /**
     * 生成 buvid 格式 local_id（探测报告 §2 实测 code=0 的合成公式）：
     * "XX" + md5 随机大写 hex 的 [2]/[12]/[22] 位 + 全量 32 位 hex（共 37 位）。
     * 稳定性由 {@link TvAuthStore#localId()} 持久化保证（勿每次现生成）。
     */
    public static String generateLocalId() {
        String m = md5Hex(String.valueOf(Math.random()) + System.nanoTime())
                .toUpperCase(Locale.US);
        // md5Hex 恒 32 位 hex，下标安全
        return "XX" + m.substring(2, 3) + m.substring(12, 13) + m.substring(22, 23) + m;
    }

    // ---------------------------------------------------------------- 纯逻辑：响应解析

    /** auth_code 响应解析结果。 */
    public static final class TvQrCode {
        public int code;
        public String message;
        /** 成功时：32 位 hex 一次性码（渲染 data.url 进二维码）。 */
        public String authCode;
        /** 成功时：二维码内容（H5 确认页链接）。 */
        public String url;

        public boolean isSuccess() {
            return code == 0 && !isBlank(authCode) && !isBlank(url);
        }
    }

    /** poll 响应解析结果（code 原样透传，状态机由调用方处理）。 */
    public static final class TvPollResult {
        public int code;
        public String message;
        /** code=0 时：TV access_key（= access_token）。绝不写日志/进 UI。 */
        public String accessToken;
        public String refreshToken;
        /** code=0 时：凭据有效期秒数（服务端未返回时为 0）。 */
        public long expiresIn;
        public long mid;
    }

    /**
     * 解析 auth_code 响应 JSON。
     *
     * @return 解析结果；JSON 非法/结构缺失返回 null（调用方按失败处理）
     */
    public static TvQrCode parseAuthCodeResult(String json) {
        if (json == null || json.isEmpty()) {
            return null;
        }
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            JsonElement codeEl = root.get("code");
            TvQrCode r = new TvQrCode();
            r.code = codeEl == null ? Integer.MIN_VALUE : codeEl.getAsInt();
            r.message = str(root, "message");
            JsonElement data = root.get("data");
            if (data != null && data.isJsonObject()) {
                JsonObject d = data.getAsJsonObject();
                r.authCode = str(d, "auth_code");
                r.url = str(d, "url");
            }
            return r;
        } catch (RuntimeException e) { // JsonSyntaxException / IllegalStateException
            return null;
        }
    }

    /**
     * auth_code 请求失败原因（可直接展示给用户/写日志）。
     *
     * @return null 表示成功；否则中文错误原因（不含任何凭据/secret）
     */
    public static String authCodeFailureReason(TvQrCode r) {
        if (r == null) {
            return "二维码申请失败：响应解析失败";
        }
        if (r.code == 0) {
            if (isBlank(r.authCode) || isBlank(r.url)) {
                return "二维码申请成功但未返回 auth_code/url，请重试";
            }
            return null;
        }
        if (r.code == CODE_SIGN_ERROR) {
            return "签名错误（-3）：签名校验失败，请重试";
        }
        if (r.code == CODE_BAD_PARAM) {
            return "请求参数错误（-400）：请重试";
        }
        return "二维码申请失败（code=" + r.code + "）"
                + (isBlank(r.message) ? "" : "：" + r.message);
    }

    /**
     * 解析 poll 响应 JSON。
     *
     * @return 解析结果；JSON 非法返回 null（调用方按失败处理）
     */
    public static TvPollResult parsePollResult(String json) {
        if (json == null || json.isEmpty()) {
            return null;
        }
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            JsonElement codeEl = root.get("code");
            TvPollResult r = new TvPollResult();
            r.code = codeEl == null ? Integer.MIN_VALUE : codeEl.getAsInt();
            r.message = str(root, "message");
            JsonElement data = root.get("data");
            if (data != null && data.isJsonObject()) {
                JsonObject d = data.getAsJsonObject();
                r.accessToken = str(d, "access_token");
                r.refreshToken = str(d, "refresh_token");
                r.expiresIn = num(d, "expires_in");
                r.mid = num(d, "mid");
            }
            return r;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * poll 轮询终态判定（仅覆盖「不可继续轮询」的失败/成功分支；
     * 86039/86038 等可恢复状态由调用方状态机处理，不走此函数）。
     *
     * @return null 表示仍需继续轮询或已成功；否则中文失败原因
     */
    public static String pollTerminalFailure(TvPollResult r) {
        if (r == null) {
            return "二维码轮询失败：响应解析失败";
        }
        if (r.code == POLL_OK) {
            return isBlank(r.accessToken) ? "登录成功但未返回 access_key，请刷新重试" : null;
        }
        if (r.code == CODE_SIGN_ERROR) {
            return "签名错误（-3）：签名校验失败，请重试";
        }
        if (r.code == CODE_BAD_PARAM) {
            return "请求参数错误（-400）：请重新获取二维码";
        }
        return null; // 86039/86038/其他业务码：交回调用方状态机
    }

    private static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }

    private static long num(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsLong() : 0L;
    }

    // ---------------------------------------------------------------- 网络：申请二维码 / 轮询

    /**
     * 申请二维码：POST auth_code（local_id + ts + appkey + sign）。
     * 成功回调 {@link TvQrCode}（authCode/url 已校验非空）；
     * 网络/HTTP/解析/业务失败均以中文原因走 onError（不含凭据/secret）。
     * 日志只打端点与 code，绝不打请求 body 与签名参数。
     */
    public static void requestQrCode(final String localId,
                                     final BiliClient.Callback<TvQrCode> cb) {
        if (isBlank(localId)) {
            postError(cb, "缺少 local_id（buvid），无法申请二维码");
            return;
        }
        Map<String, String> params = new TreeMap<String, String>();
        params.put("local_id", localId);
        params.put("ts", String.valueOf(System.currentTimeMillis()));
        params.put("appkey", APPKEY);
        postSignedForm(AUTH_CODE_URL, "auth_code", params, new BiliClient.Callback<String>() {
            @Override
            public void onSuccess(String json) {
                TvQrCode r = parseAuthCodeResult(json);
                String fail = authCodeFailureReason(r);
                if (fail != null) {
                    postError(cb, fail);
                } else {
                    postSuccess(cb, r);
                }
            }

            @Override
            public void onError(String reason) {
                postError(cb, reason);
            }
        });
    }

    /**
     * 轮询二维码状态：POST poll（同签名参数 + auth_code）。
     * 任何结构完整的 JSON 响应都经 onSuccess 回传 {@link TvPollResult}
     * （code 原样，状态机由调用方处理：86039 继续 / 86038 重取 / 0 成功）；
     * 仅网络/HTTP/解析失败走 onError。日志只打 code，绝不打响应体
     * （成功响应含 access_key）。
     */
    public static void pollQrCode(final String localId, final String authCode,
                                  final BiliClient.Callback<TvPollResult> cb) {
        if (isBlank(localId) || isBlank(authCode)) {
            postError(cb, "轮询参数不完整（local_id/auth_code）");
            return;
        }
        Map<String, String> params = new TreeMap<String, String>();
        params.put("local_id", localId);
        params.put("ts", String.valueOf(System.currentTimeMillis()));
        params.put("appkey", APPKEY);
        params.put("auth_code", authCode);
        postSignedForm(POLL_URL, "poll", params, new BiliClient.Callback<String>() {
            @Override
            public void onSuccess(String json) {
                TvPollResult r = parsePollResult(json);
                if (r == null) {
                    postError(cb, "二维码轮询失败：响应解析失败");
                    return;
                }
                if (r.code == CODE_SIGN_ERROR) {
                    // 签名错误是确定性失败（重试无意义）：明确记日志（不打 secret），
                    // 同时仍回传结果，由调用方状态机展示并停止轮询
                    Log.w(TAG, "tv login sign error (-3): 签名校验失败");
                } else {
                    Log.d(TAG, "tv poll code=" + r.code);
                }
                postSuccess(cb, r);
            }

            @Override
            public void onError(String reason) {
                postError(cb, reason);
            }
        });
    }

    /** 组签名 body（字典序 + RFC 3986 编码 + sign 追加）→ POST 表单 → 回传原始 JSON。 */
    private static void postSignedForm(final String url, final String label,
                                       Map<String, String> params,
                                       final BiliClient.Callback<String> cb) {
        String body;
        try {
            String sign = signParams(params, APPSEC);
            // body 与签名同一过滤口径：encodeFormBody 跳过 null 键/值，
            // 与 signParams 一致，避免 null 变 "" 后参与 body 却不参与签名。
            body = encodeFormBody(params) + "&sign=" + sign;
        } catch (RuntimeException re) {
            postError(cb, "签名失败：" + safeMsg(re));
            return;
        }
        // 日志只打端点，绝不打 body（含 local_id/ts/sign）
        Log.d(TAG, "POST tv-login " + label);
        Request request = new Request.Builder()
                .url(url)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json, text/plain, */*")
                .post(RequestBody.create(FORM, body))
                .build();
        HTTP.newCall(request).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                postError(cb, "网络请求失败：" + safeMsg(e));
            }

            @Override
            public void onResponse(Call call, Response response) {
                try {
                    ResponseBody rb = response.body();
                    String text = rb == null ? "" : rb.string();
                    if (!response.isSuccessful()) {
                        postError(cb, "HTTP " + response.code());
                        return;
                    }
                    postSuccess(cb, text);
                } catch (IOException e) {
                    postError(cb, "响应读取失败：" + safeMsg(e));
                } catch (RuntimeException re) {
                    Log.e(TAG, "response handling crashed", re);
                    postError(cb, "响应处理异常");
                } finally {
                    response.close();
                }
            }
        });
    }

    /**
     * 表单 body：字典序 k=v（值 RFC 3986 编码），跳过 null 键/值——
     * 与 {@link #signParams} 的 null 过滤口径一致，保证签名串与 body
     * 使用同一参数集。纯逻辑可测（不含 sign，调用方追加 {@code &sign=}）。
     */
    static String encodeFormBody(Map<String, String> params) {
        StringBuilder sb = new StringBuilder();
        TreeMap<String, String> sorted = new TreeMap<String, String>();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (e.getKey() != null && e.getValue() != null) {
                sorted.put(e.getKey(), e.getValue());
            }
        }
        for (Map.Entry<String, String> e : sorted.entrySet()) {
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(e.getKey()).append('=').append(rfc3986Encode(e.getValue()));
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- 工具

    private static void postSuccess(final BiliClient.Callback<?> cb, final Object data) {
        main().post(new Runnable() {
            @Override
            @SuppressWarnings("unchecked")
            public void run() {
                try {
                    ((BiliClient.Callback<Object>) cb).onSuccess(data);
                } catch (RuntimeException re) {
                    Log.e(TAG, "callback crashed", re);
                }
            }
        });
    }

    private static void postError(final BiliClient.Callback<?> cb, final String reason) {
        main().post(new Runnable() {
            @Override
            public void run() {
                try {
                    cb.onError(reason);
                } catch (RuntimeException re) {
                    Log.e(TAG, "error callback crashed", re);
                }
            }
        });
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static String safeMsg(Throwable t) {
        String m = t.getMessage();
        return m == null || m.isEmpty() ? t.getClass().getSimpleName() : m;
    }
}
