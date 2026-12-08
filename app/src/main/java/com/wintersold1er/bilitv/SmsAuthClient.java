package com.wintersold1er.bilitv;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

import java.io.IOException;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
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
 * 手机短信验证码登录客户端（App 端实证协议，见 2026-12 短信接口测试报告）：
 * - 端点（实测可用，勿走错）：发送验证码 POST /x/passport-login/sms/send，
 *   短信登录 POST /x/passport-login/login/sms（登录反而带 login/ 前缀）；
 * - 签名：sign = md5(按 key 字典序拼接的 k=v&... 原始串 + appsec)，
 *   appkey/appsec 为 B 站 Android 客户端公开常量（仅用于构造标准客户端签名）；
 * - 登录必须回传发送接口返回的 captcha_key，否则 code=-400；
 * - 请求头带 Android app UA + buvid（取自 /x/frontend/finger/spi 的 b_3）；
 * - 纯签名/解析函数不触碰 Android API，可在 JVM 单元测试中直接验证。
 *
 * 安全：手机号/验证码/cookie 只在请求与内存中流转，绝不写入日志。
 */
public final class SmsAuthClient {

    private static final String TAG = "BiliTV.SmsAuth";

    /** B 站 Android 客户端公开 appkey/appsec（构造标准客户端签名用，非个人凭据）。 */
    public static final String APPKEY = "1d8b6e7d45233436";
    public static final String APPSEC = "560c52ccd288fed045859ed18bffd973";

    /** 与 build 参数配套的客户端版本号（公开 App 版本标识）。 */
    public static final String BUILD = "7750300";
    /** Android app UA：passport App 端接口要求移动端 UA。 */
    public static final String UA = "Mozilla/5.0 (Linux; Android 12; SM-G970F Build/SP1A.210812.016) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/108.0.0.0 Mobile Safari/537.36 "
            + "BiliApp/" + BUILD;

    public static final String SEND_URL =
            "https://passport.bilibili.com/x/passport-login/sms/send";
    public static final String LOGIN_URL =
            "https://passport.bilibili.com/x/passport-login/login/sms";
    public static final String BUVID_SPI_URL = "https://api.bilibili.com/x/frontend/finger/spi";

    /** 限频错误码：发送/登录均可能返回（-105 通用限频、86203 短信发送限频）。 */
    private static final int CODE_RATE_LIMIT = -105;
    private static final int CODE_SMS_RATE_LIMIT = 86203;

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .build();
    private static final Gson GSON = new Gson();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final MediaType FORM = MediaType.parse("application/x-www-form-urlencoded");

    private SmsAuthClient() {
    }

    // ---------------------------------------------------------------- 纯逻辑：签名

    /**
     * App 端标准签名：参数按 key 字典序（TreeMap 自然序）拼成 k=v&k=v... 原始串
     * （值不做 percent-encode，与 App 实证协议一致），末尾直接拼 appsec 后取
     * 32 位小写 MD5。sign 本身不参与排序拼接。
     *
     * @param params 待签名参数（null 值跳过；调用方保证 sign 不在其中）
     * @param appsec 客户端 appsec
     * @return 32 位小写十六进制 MD5
     */
    public static String signParams(Map<String, String> params, String appsec) {
        if (params == null || params.isEmpty()) {
            throw new IllegalArgumentException("签名参数为空");
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : new TreeMap<String, String>(params).entrySet()) {
            if (e.getKey() == null || e.getValue() == null) {
                continue; // null 键/值不参与签名
            }
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        if (sb.length() == 0) {
            throw new IllegalArgumentException("签名参数无有效键值");
        }
        sb.append(appsec == null ? "" : appsec);
        return md5Hex(sb.toString());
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

    // ---------------------------------------------------------------- 纯逻辑：响应解析

    /** sms/send 响应解析结果（原始字段保留，错误文案由 {@link #sendFailureReason} 生成）。 */
    public static final class SmsSendResult {
        public int code;
        public String message;
        public String captchaKey;
        public String recaptchaUrl;
        public String actualChannel;

        /** 是否发送成功：code=0 且返回 captcha_key。 */
        public boolean isSuccess() {
            return code == 0 && captchaKey != null && !captchaKey.isEmpty();
        }
    }

    /**
     * 解析 sms/send 响应 JSON。
     *
     * @return 解析结果；JSON 非法/结构缺失返回 null（调用方按失败处理）
     */
    public static SmsSendResult parseSendResult(String json) {
        if (json == null || json.isEmpty()) {
            return null;
        }
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            JsonElement codeEl = root.get("code");
            SmsSendResult r = new SmsSendResult();
            r.code = codeEl == null ? Integer.MIN_VALUE : codeEl.getAsInt();
            r.message = str(root, "message");
            JsonElement data = root.get("data");
            if (data != null && data.isJsonObject()) {
                JsonObject d = data.getAsJsonObject();
                r.captchaKey = str(d, "captcha_key");
                r.recaptchaUrl = str(d, "recaptcha_url");
                r.actualChannel = str(d, "actual_channel");
            }
            return r;
        } catch (RuntimeException e) { // JsonSyntaxException / IllegalStateException
            Log.w(TAG, "send result parse failed", e);
            return null;
        }
    }

    /**
     * 发送验证码失败原因（可直接展示给用户）。
     *
     * @return null 表示成功；否则中文错误原因
     */
    public static String sendFailureReason(SmsSendResult r) {
        if (r == null) {
            return "验证码发送失败：响应解析失败";
        }
        if (r.isSuccess()) {
            return null;
        }
        if (r.recaptchaUrl != null && !r.recaptchaUrl.isEmpty()) {
            return "触发人机验证（极验），请稍后重试或改用扫码登录";
        }
        if (r.code == CODE_RATE_LIMIT || r.code == CODE_SMS_RATE_LIMIT) {
            return "验证码发送过于频繁，请稍后再试";
        }
        if (r.code == 0) {
            return "验证码发送成功但未返回 captcha_key，请重试";
        }
        return "验证码发送失败（code=" + r.code + "）"
                + (r.message == null || r.message.isEmpty() ? "" : "：" + r.message);
    }

    /** login/sms 响应解析结果。 */
    public static final class SmsLoginResult {
        public int code;
        public String message;
        /** 成功时由 cookie_info.cookies 组装的 Cookie 串；失败/不完整为 null。 */
        public String cookie;
        /** 失败细分原因码：缺凭据（LOGIN_ERR_INCOMPLETE_CREDENTIALS）。 */
        public int failKind;

        public boolean isSuccess() {
            return code == 0 && cookie != null && !cookie.isEmpty();
        }
    }

    /** 登录响应解析失败类型：凭据不完整。 */
    public static final int LOGIN_ERR_INCOMPLETE_CREDENTIALS = 1;

    /**
     * 解析 login/sms 响应：code=0 时从 data.cookie_info.cookies[]（name/value 数组）
     * 组装 "name=value; name=value" Cookie 串，并校验至少含 SESSDATA、bili_jct、
     * DedeUserID（缺任一则视为凭据不完整，不允许半登录态）。
     *
     * @return 解析结果；JSON 非法返回 null
     */
    public static SmsLoginResult parseLoginResult(String json) {
        if (json == null || json.isEmpty()) {
            return null;
        }
        SmsLoginResult r = new SmsLoginResult();
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            JsonElement codeEl = root.get("code");
            r.code = codeEl == null ? Integer.MIN_VALUE : codeEl.getAsInt();
            r.message = str(root, "message");
            if (r.code != 0) {
                return r;
            }
            JsonElement data = root.get("data");
            JsonObject cookieInfo = data != null && data.isJsonObject()
                    ? obj(data.getAsJsonObject(), "cookie_info") : null;
            JsonElement cookies = cookieInfo == null ? null : cookieInfo.get("cookies");
            if (cookies == null || !cookies.isJsonArray()) {
                r.failKind = LOGIN_ERR_INCOMPLETE_CREDENTIALS;
                return r;
            }
            StringBuilder sb = new StringBuilder();
            boolean hasSessdata = false, hasJct = false, hasUid = false;
            for (JsonElement el : cookies.getAsJsonArray()) {
                if (el == null || !el.isJsonObject()) {
                    continue;
                }
                JsonObject c = el.getAsJsonObject();
                String name = str(c, "name");
                String value = str(c, "value");
                if (name == null || name.isEmpty() || value == null || value.isEmpty()) {
                    continue;
                }
                if ("SESSDATA".equals(name)) {
                    hasSessdata = true;
                } else if ("bili_jct".equals(name)) {
                    hasJct = true;
                } else if ("DedeUserID".equals(name)) {
                    hasUid = true;
                }
                if (sb.length() > 0) {
                    sb.append("; ");
                }
                sb.append(name).append('=').append(value);
            }
            if (!hasSessdata || !hasJct || !hasUid) {
                r.failKind = LOGIN_ERR_INCOMPLETE_CREDENTIALS;
                return r;
            }
            r.cookie = sb.toString();
            return r;
        } catch (RuntimeException e) {
            Log.w(TAG, "login result parse failed", e);
            return null;
        }
    }

    /**
     * 短信登录失败原因（可直接展示给用户）。
     *
     * @return null 表示成功；否则中文错误原因
     */
    public static String loginFailureReason(SmsLoginResult r) {
        if (r == null) {
            return "短信登录失败：响应解析失败";
        }
        if (r.isSuccess()) {
            return null;
        }
        if (r.failKind == LOGIN_ERR_INCOMPLETE_CREDENTIALS) {
            return "登录成功但凭据不完整（缺 SESSDATA/bili_jct/DedeUserID），请重试";
        }
        if (r.code == CODE_RATE_LIMIT || r.code == CODE_SMS_RATE_LIMIT) {
            return "登录请求过于频繁，请稍后再试";
        }
        if (r.code == -400) {
            return "请求错误：请重新获取验证码后再登录";
        }
        return "短信登录失败（code=" + r.code + "）"
                + (r.message == null || r.message.isEmpty() ? "" : "：" + r.message);
    }

    private static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }

    private static JsonObject obj(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : null;
    }

    // ---------------------------------------------------------------- 网络：buvid / 发送 / 登录

    /**
     * 获取 buvid：GET /x/frontend/finger/spi 取 data.b_3。
     * 请求失败或字段缺失明确走 onError（不静默吞掉、不伪造 buvid）。
     */
    public static void ensureBuvid(final BiliClient.Callback<String> cb) {
        Request request = new Request.Builder()
                .url(BUVID_SPI_URL)
                .header("User-Agent", UA)
                .header("Accept", "application/json, text/plain, */*")
                .get()
                .build();
        Log.d(TAG, "GET buvid spi");
        HTTP.newCall(request).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                postError(cb, "获取 buvid 失败：" + safeMsg(e));
            }

            @Override
            public void onResponse(Call call, Response response) {
                try {
                    ResponseBody body = response.body();
                    String text = body == null ? "" : body.string();
                    if (!response.isSuccessful()) {
                        postError(cb, "获取 buvid 失败：HTTP " + response.code());
                        return;
                    }
                    JsonObject root = JsonParser.parseString(text).getAsJsonObject();
                    JsonElement codeEl = root.get("code");
                    if (codeEl == null || codeEl.getAsInt() != 0) {
                        postError(cb, "获取 buvid 失败：spi 接口 code="
                                + (codeEl == null ? "null" : codeEl.getAsInt()));
                        return;
                    }
                    JsonElement data = root.get("data");
                    String buvid = data != null && data.isJsonObject()
                            ? str(data.getAsJsonObject(), "b_3") : null;
                    if (buvid == null || buvid.isEmpty()) {
                        postError(cb, "获取 buvid 失败：响应缺少 data.b_3");
                        return;
                    }
                    postSuccess(cb, buvid);
                } catch (JsonSyntaxException e) {
                    postError(cb, "获取 buvid 失败：响应解析失败");
                } catch (IOException e) {
                    postError(cb, "获取 buvid 失败：响应读取失败");
                } catch (RuntimeException re) {
                    Log.e(TAG, "buvid response handling crashed", re);
                    postError(cb, "获取 buvid 失败：响应处理异常");
                } finally {
                    response.close();
                }
            }
        });
    }

    /**
     * 发送短信验证码：先 ensureBuvid 拿 buvid 请求头，再 POST sms/send。
     * 成功后回调 data.captcha_key（登录时必须回传）；各类失败（极验/限频/网络）
     * 均以中文原因走 onError。
     */
    public static void sendSmsCode(final String cid, final String tel,
                                   final BiliClient.Callback<String> cb) {
        if (isBlank(cid) || isBlank(tel)) {
            postError(cb, "请输入手机号后再发送验证码");
            return;
        }
        ensureBuvid(new BiliClient.Callback<String>() {
            @Override
            public void onSuccess(final String buvid) {
                Map<String, String> params = new TreeMap<String, String>();
                params.put("appkey", APPKEY);
                params.put("build", BUILD);
                params.put("cid", cid.trim());
                params.put("mobi_app", "android");
                params.put("platform", "android");
                params.put("source", "main-app");
                params.put("tel", tel.trim());
                params.put("ts", String.valueOf(System.currentTimeMillis() / 1000L));
                postForm(SEND_URL, params, APPSEC, buvid, new BiliClient.Callback<String>() {
                    @Override
                    public void onSuccess(String captchaKey) {
                        postSuccess(cb, captchaKey);
                    }

                    @Override
                    public void onError(String reason) {
                        postError(cb, reason);
                    }
                });
            }

            @Override
            public void onError(String reason) {
                postError(cb, reason);
            }
        });
    }

    /**
     * 短信验证码登录：先 ensureBuvid，再 POST login/sms（参数集含 captcha_key、
     * buvid、actionKey、channel、device 等，字典序签名）。成功回调组装好的
     * Cookie 串（已校验含 SESSDATA/bili_jct/DedeUserID）；持久化与 nav 校验
     * 由调用方（LoginActivity）经 AuthSession/BiliClient 完成。
     */
    public static void loginWithSms(final String cid, final String tel, final String code,
                                    final String captchaKey,
                                    final BiliClient.Callback<String> cb) {
        if (isBlank(cid) || isBlank(tel) || isBlank(code) || isBlank(captchaKey)) {
            postError(cb, "参数不完整：请重新获取验证码");
            return;
        }
        ensureBuvid(new BiliClient.Callback<String>() {
            @Override
            public void onSuccess(final String buvid) {
                Map<String, String> params = new TreeMap<String, String>();
                params.put("actionKey", "appkey");
                params.put("appkey", APPKEY);
                params.put("build", BUILD);
                params.put("buvid", buvid);
                params.put("captcha_key", captchaKey.trim());
                params.put("channel", "bili");
                params.put("cid", cid.trim());
                params.put("code", code.trim());
                params.put("device", "phone");
                params.put("mobi_app", "android");
                params.put("platform", "android");
                params.put("tel", tel.trim());
                params.put("ts", String.valueOf(System.currentTimeMillis() / 1000L));
                postForm(LOGIN_URL, params, APPSEC, buvid, new BiliClient.Callback<String>() {
                    @Override
                    public void onSuccess(String cookie) {
                        postSuccess(cb, cookie);
                    }

                    @Override
                    public void onError(String reason) {
                        postError(cb, reason);
                    }
                });
            }

            @Override
            public void onError(String reason) {
                postError(cb, reason);
            }
        });
    }

    /** 组 body（字典序签名 + sign 追加）→ POST 表单 → 按 URL 分派解析。 */
    private static void postForm(final String url, Map<String, String> params,
                                 final String appsec, final String buvid,
                                 final BiliClient.Callback<String> cb) {
        String query;
        try {
            String sign = signParams(params, appsec);
            StringBuilder body = new StringBuilder();
            for (Map.Entry<String, String> e : new TreeMap<String, String>(params).entrySet()) {
                if (body.length() > 0) {
                    body.append('&');
                }
                body.append(e.getKey()).append('=').append(e.getValue());
            }
            query = body + "&sign=" + sign;
        } catch (RuntimeException re) {
            postError(cb, "签名失败：" + safeMsg(re));
            return;
        }
        // 注意：日志只打端点，绝不打 body（含手机号/验证码）
        Log.d(TAG, "POST " + url);
        Request request = new Request.Builder()
                .url(url)
                .header("User-Agent", UA)
                .header("buvid", buvid)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json, text/plain, */*")
                .post(RequestBody.create(FORM, query))
                .build();
        final boolean isLogin = LOGIN_URL.equals(url);
        HTTP.newCall(request).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                postError(cb, "网络请求失败：" + safeMsg(e));
            }

            @Override
            public void onResponse(Call call, Response response) {
                try {
                    ResponseBody body = response.body();
                    String text = body == null ? "" : body.string();
                    if (!response.isSuccessful()) {
                        postError(cb, "HTTP " + response.code());
                        return;
                    }
                    if (isLogin) {
                        SmsLoginResult r = parseLoginResult(text);
                        String fail = loginFailureReason(r);
                        if (fail != null) {
                            postError(cb, fail);
                        } else {
                            postSuccess(cb, r.cookie);
                        }
                    } else {
                        SmsSendResult r = parseSendResult(text);
                        String fail = sendFailureReason(r);
                        if (fail != null) {
                            postError(cb, fail);
                        } else {
                            postSuccess(cb, r.captchaKey);
                        }
                    }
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

    // ---------------------------------------------------------------- 工具

    private static void postSuccess(final BiliClient.Callback<String> cb, final String data) {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                try {
                    cb.onSuccess(data);
                } catch (RuntimeException re) {
                    Log.e(TAG, "callback crashed", re);
                    postError(cb, "数据处理异常");
                }
            }
        });
    }

    private static void postError(final BiliClient.Callback<String> cb, final String reason) {
        MAIN.post(new Runnable() {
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