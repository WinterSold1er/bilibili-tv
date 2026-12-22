package com.wintersold1er.bilitv;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.Charset;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;

/**
 * TV passport 登录纯逻辑（官方 decoded 对齐，无 Android API 依赖，JVM 单测可直接验证）：
 * <ul>
 *   <li>公钥：GET /x/passport-tv-login/key → data.hash + data.key（PEM）；
 *       加密规则见官方 AuthKey.smali encryptPassword + RSAEncryptor(c.smali)：
 *       先拼 {@code hash + 明文}，再 RSA/ECB/PKCS1PADDING 公钥加密，Base64 输出。
 *       手机号/用户名走同一 AuthKey 实例（hash+明文同一拼接），AuthKey.smali
 *       已证实该规则。</li>
 *   <li>短信/账号参数：官方 BiliAuthService 的 Retrofit @Field 集合
 *       （cid/tel_encrypt/code/token/login_session_id/spm_id/extend/device_tourist_id
 *       与 username_encrypt/password/...），cid 恒 "86"、code=""（发码/账号）、
 *       token=did16（LoginHandler.k()/m()）。官方 BiliPassportApi.f()/g() 经
 *       LoginParamsInterceptor → DefaultRequestInterceptor.intercept 注入公共参数
 *       （platform/mobi_app/appkey/build/channel/sys_ver/brand/model/uid/tv_brand
 *       + LoginParamHelper 的 device/device_id/bili_local_id/buvid/guid/local_id/
 *       fingerprint）后 LibBili.signQuery 加签；GET /key 同样经 f() 签名。
 *       本实现在 {@link #buildCommonParams}/{@link #signedParams} 复刻该口径
 *       （signParams 字典序+RFC 3986 百分号编码+appsec MD5，与官方
 *       SignedQuery.b() 一致，QR 已服务端实证）；个别公共参数无本地来源时
 *       按下方降级注释取官方可能取值，须真机验证。</li>
 *   <li>成功响应：data.access_token/refresh_token/expires_in/mid[/expires/is_new]
 *       → {@link AccessToken}；与扫码 poll 同字段语义。</li>
 *   <li>错误码：LoginHandler.parseErrorMessage 开关覆盖 -627..-629；
 *       任务背景给出的 -629/-627 密码错、-626 用户不存在、-625 尝试过多、-1 登录失败
 *       在此映射为中文提示。</li>
 * </ul>
 * 安全：本类只做变换与解析；调用方不得把明文手机号/密码/验证码/token 写日志。
 */
public final class PassportCrypto {

    private PassportCrypto() {
    }

    // ---------------------------------------------------------------- 常量

    public static final String KEY_URL =
            "https://passport.bilibili.com/x/passport-tv-login/key";
    public static final String SMS_SEND_URL =
            "https://passport.bilibili.com/x/passport-tv-login/sms/send";
    public static final String SMS_LOGIN_URL =
            "https://passport.bilibili.com/x/passport-tv-login/login/sms";
    public static final String ACCOUNT_LOGIN_URL =
            "https://passport.bilibili.com/x/passport-tv-login/login";

    /** 固定区号（官方 LoginHandler.k() 硬编码 "86"）。 */
    public static final String CID_CN = "86";
    /** 短信验证码位数（官方 PhoneNumberView 仅 6 位才提交）。 */
    public static final int SMS_CODE_LENGTH = 6;
    /** 主大陆手机号位数（官方 PhoneNumberView 校验 length==0xb）。 */
    public static final int PHONE_LENGTH = 11;
    /** 发码后重发倒计时（官方 PhoneNumberView 0x3c = 60s）。 */
    public static final long RESEND_INTERVAL_MS = 60_000L;

    // 错误码
    public static final int ERR_PASSWORD_WRONG = -629;
    public static final int ERR_PASSWORD_WRONG_2 = -627;
    public static final int ERR_USER_NOT_FOUND = -626;
    public static final int ERR_TOO_MANY_ATTEMPTS = -625;
    public static final int ERR_LOGIN_FAILED = -1;

    // ---------------------------------------------------------------- 公钥/加密

    /** /key 响应解析结果。 */
    public static final class AuthKey {
        public String hash;
        public String key; // PEM（含头尾）

        public boolean isUsable() {
            return !isBlank(hash) && !isBlank(key);
        }
    }

    /** 解析 /key 响应 JSON；非法/缺字段返回 null。 */
    public static AuthKey parseAuthKey(String json) {
        if (json == null || json.isEmpty()) {
            return null;
        }
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            if (root.get("code") == null || root.get("code").getAsInt() != 0) {
                return null;
            }
            JsonElement data = root.get("data");
            if (data == null || !data.isJsonObject()) {
                return null;
            }
            JsonObject d = data.getAsJsonObject();
            AuthKey k = new AuthKey();
            k.hash = str(d, "hash");
            k.key = str(d, "key");
            return k.isUsable() ? k : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 去 PEM 头尾与全部换行（含 CRLF）（与 AuthKey.smali 的 replace 序列等价）。 */
    public static String stripPem(String pem) {
        if (pem == null) {
            return "";
        }
        return pem.replace("\r", "")
                .replace("-----BEGIN PUBLIC KEY-----\n", "")
                .replace("\n-----END PUBLIC KEY-----\n", "")
                .replace("\n-----END PUBLIC KEY-----", "")
                .replace("\n", "");
    }

    /**
     * RSA/ECB/PKCS1PADDING 公钥加密 → Base64（官方 RSAEncryptor.c.a/b）。
     * 失败抛 IllegalStateException，调用方按发送失败处理（不吞异常假成功）。
     */
    public static String rsaEncryptBase64(String plain, String pemKey) {
        if (isBlank(plain) || isBlank(pemKey)) {
            throw new IllegalArgumentException("加密明文/公钥为空");
        }
        try {
            byte[] der = Base64.getDecoder().decode(stripPem(pemKey).trim());
            PublicKey pub = KeyFactory.getInstance("RSA")
                    .generatePublic(new X509EncodedKeySpec(der));
            javax.crypto.Cipher cipher =
                    javax.crypto.Cipher.getInstance("RSA/ECB/PKCS1PADDING");
            cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, pub);
            return Base64.getEncoder().encodeToString(
                    cipher.doFinal(plain.getBytes(Charset.forName("UTF-8"))));
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("RSA 加密失败", e);
        }
    }

    /** 官方 AuthKey 规则：先拼 hash + 明文，再 RSA 加密。 */
    public static String encryptWithHash(String hash, String plain, String pemKey) {
        if (isBlank(hash)) {
            throw new IllegalArgumentException("AuthKey.hash 为空");
        }
        return rsaEncryptBase64(hash + plain, pemKey);
    }

    /** 密码加密：官方 AuthKey.encryptPassword(password) = encrypt(hash + password)。 */
    public static String encryptPassword(AuthKey key, String password) {
        requireKey(key);
        return encryptWithHash(key.hash, password, key.key);
    }

    /** 手机号/用户名加密：同一 AuthKey 实例、同 hash+明文拼接（AuthKey.smali 证实）。 */
    public static String encryptIdentifier(AuthKey key, String identifier) {
        requireKey(key);
        return encryptWithHash(key.hash, identifier, key.key);
    }

    private static void requireKey(AuthKey key) {
        if (key == null || !key.isUsable()) {
            throw new IllegalStateException("缺少 /key 公钥，无法加密");
        }
    }

    // ---------------------------------------------------------------- 参数构造（纯逻辑）

    /** 发码参数：cid=86、code=""、token=did16（官方 phoneAuthCode @Field 顺序不影响表单）。 */
    public static TreeMap<String, String> buildSmsSendParams(String telEncrypt,
                                                             String did16,
                                                             String loginSessionId,
                                                             String deviceTouristId) {
        TreeMap<String, String> p = new TreeMap<>();
        p.put("cid", CID_CN);
        p.put("tel_encrypt", telEncrypt);
        p.put("code", "");
        p.put("token", did16 == null ? "" : did16);
        p.put("login_session_id", loginSessionId == null ? "" : loginSessionId);
        p.put("spm_id", "");
        p.put("extend", "");
        p.put("device_tourist_id", deviceTouristId == null ? "" : deviceTouristId);
        return p;
    }

    /** 短信登录参数：cid=86、6 位 code、captcha_key 来自发码响应。 */
    public static TreeMap<String, String> buildSmsLoginParams(String telEncrypt,
                                                              String code,
                                                              String captchaKey,
                                                              String loginSessionId,
                                                              String deviceTouristId) {
        TreeMap<String, String> p = new TreeMap<>();
        p.put("cid", CID_CN);
        p.put("tel_encrypt", telEncrypt);
        p.put("code", code);
        p.put("captcha_key", captchaKey == null ? "" : captchaKey);
        p.put("login_session_id", loginSessionId == null ? "" : loginSessionId);
        p.put("spm_id", "");
        p.put("extend", "");
        p.put("device_tourist_id", deviceTouristId == null ? "" : deviceTouristId);
        return p;
    }

    /** 账号密码登录参数：code=""、token=did16（官方 AccountView 固定口径）。 */
    public static TreeMap<String, String> buildAccountLoginParams(String usernameEncrypt,
                                                                  String passwordEncrypt,
                                                                  String did16,
                                                                  String loginSessionId,
                                                                  String deviceTouristId) {
        TreeMap<String, String> p = new TreeMap<>();
        p.put("username_encrypt", usernameEncrypt);
        p.put("password", passwordEncrypt);
        p.put("code", "");
        p.put("token", did16 == null ? "" : did16);
        p.put("login_session_id", loginSessionId == null ? "" : loginSessionId);
        p.put("spm_id", "");
        p.put("extend", "");
        p.put("device_tourist_id", deviceTouristId == null ? "" : deviceTouristId);
        return p;
    }

    // ---------------------------------------------------------------- 公共参数 + 签名（官方拦截器口径，纯逻辑）

    /** TV 客户端 mobi_app（BiliConfig.getMobiApp，BiliClient 已实证）。 */
    public static final String MOBI_APP = "android_tv_yst";
    /** TV 客户端 build（versionCode，apktool.yml 实证，BiliClient 已用）。 */
    public static final String BUILD = "109000";
    /** TV 客户端 channel（BiliConfig.getChannel，BiliClient 已实证）。 */
    public static final String CHANNEL = "master";
    /** 官方 addCommonParam 的 uid：BiliConfig.getBrandUid() 常量 "0"（BiliClient 实证）。 */
    public static final String UID = "0";

    /**
     * 设备上下文快照（调用方从 Build/Settings/WifiManager/TvAuthStore 采集，
     * 取不到的字段留 null/空串）。纯逻辑：本类不读 Android API。
     */
    public static final class DeviceInfo {
        public String brand;          // Build.BRAND
        public String model;          // Build.MODEL
        public String deviceName;     // Build.DEVICE
        public String release;        // Build.VERSION.RELEASE
        public String manufacturer;   // Build.MANUFACTURER
        public String sysVer;         // Build.VERSION.SDK_INT
        public String did;            // 设备 DID（HwIdHelper.getDid 近似）
        public String localId;        // buvid/local_id（TvAuthStore.localId）
        public String networkState;   // LoginParamHelper.b()：wifi/offline/ethernet
        public String fingerprint;    // bl/jk.c()（本应用无来源 → "")
        public String localFingerprint; // bl/jk.a()（本应用无来源 → "")
        public String buildSn;         // Build.SERIAL / ro.serialno（取不到 → "")
        public String memory;          // 设备总内存字节数串（ActivityManager；官方格式未证实，取不到 → "")

        static String orEmpty(String s) {
            return s == null ? "" : s;
        }
    }

    /**
     * 官方 tv_brand 口径（BiliConfig.getBrand()）：BRAND 含 skyworth/coocaa
     * （大小写不敏感）→ {@code "kukai"}，否则返回 channel（本客户端
     * {@link #CHANNEL} = "master"）。恒不等于 Build.BRAND 本身。
     */
    public static String resolveTvBrand(String brand) {
        String b = brand == null ? "" : brand.toLowerCase(java.util.Locale.US);
        if (b.contains("skyworth") || b.contains("coocaa")) {
            return "kukai";
        }
        return CHANNEL;
    }

    /**
     * 官方 DefaultRequestInterceptor.addCommonParam + LoginParamHelper
     * .getLoginCommonParams 的公共参数集。恒发字段均写入；无本地来源的
     * 字段按降级注释取官方可能取值/空串，不声称复刻实测值：
     * <ul>
     *   <li>{@code teenager_mode}：官方为 getHomeModeStorage() 整数串，
     *       本应用无该存储来源，降级默认模式 "0"。</li>
     *   <li>{@code build_sn}：官方为真实设备 SN；DeviceInfo.buildSn
     *       （Build.SERIAL / ro.serialno）取不到时空串（明确取不到）。</li>
     *   <li>{@code top_speed} / {@code product_top_speed}：官方测速
     *       Delegate 返回 "0"/"1"/"2"；本应用未做测速，降级 "0"
     *       （未测速的官方可能取值之一，非实测）。</li>
     *   <li>{@code memory}：官方恒发（DefaultRequestInterceptor:232-246），
     *       DeviceInfo.memory（ActivityManager 总内存字节数串）取不到时
     *       空串；官方确切取值格式未证实（decoded smali 不在本仓库）。</li>
     *   <li>{@code mode_switch}：官方 BiliConfig.homeModeSwitch 默认 TRUE，
     *       按 Boolean 序列化写 "true"；确切序列化形式未证实。</li>
     *   <li>guest_id/guest_access_key/statistics 等仍依赖官方运行时
     *       状态、官方仅在非空时注入，本应用不携带。</li>
     * </ul>
     */
    public static TreeMap<String, String> buildCommonParams(DeviceInfo dev) {
        DeviceInfo d = dev == null ? new DeviceInfo() : dev;
        String brand = DeviceInfo.orEmpty(d.brand);
        String model = DeviceInfo.orEmpty(d.model);
        String localId = DeviceInfo.orEmpty(d.localId);
        TreeMap<String, String> p = new TreeMap<>();
        // DefaultRequestInterceptor.addCommonParam
        p.put("platform", "android");
        p.put("mobi_app", MOBI_APP);
        p.put("appkey", TvAuthClient.APPKEY);
        p.put("build", BUILD);
        p.put("channel", CHANNEL);
        p.put("sys_ver", DeviceInfo.orEmpty(d.sysVer));
        p.put("brand", brand);
        p.put("model", model);
        p.put("uid", UID);
        p.put("tv_brand", resolveTvBrand(brand));
        p.put("teenager_mode", "0"); // 降级：无 home mode 存储来源，默认模式
        p.put("build_sn", DeviceInfo.orEmpty(d.buildSn)); // 取不到 = 空串
        p.put("child_lock", "0");
        p.put("top_speed", "0"); // 降级：未测速，官方可能取值之一（见上）
        p.put("product_top_speed", "0"); // 降级：同 top_speed，未测速
        p.put("memory", DeviceInfo.orEmpty(d.memory)); // 格式未证实，取不到空串
        p.put("mode_switch", "true"); // BiliConfig.homeModeSwitch 默认 TRUE
        // LoginParamHelper.getLoginCommonParams
        p.put("device", brand);
        p.put("device_id", DeviceInfo.orEmpty(d.did));
        p.put("bili_local_id", DeviceInfo.orEmpty(d.did));
        p.put("device_name", DeviceInfo.orEmpty(d.deviceName));
        // LoginParamHelper.a()："Android" + RELEASE + MANUFACTURER + MODEL
        p.put("device_platform", "Android" + DeviceInfo.orEmpty(d.release)
                + DeviceInfo.orEmpty(d.manufacturer) + model);
        p.put("networkstate", DeviceInfo.orEmpty(d.networkState));
        p.put("buvid", localId);
        p.put("guid", localId);
        p.put("local_id", localId);
        p.put("local_fingerprint", DeviceInfo.orEmpty(d.localFingerprint));
        p.put("fingerprint", DeviceInfo.orEmpty(d.fingerprint));
        return p;
    }

    /**
     * 业务参数 + 公共参数合并后加签（官方 LibBili.signQuery 口径的本地复刻）：
     * 业务字段优先（公共参数不覆盖业务键），再补 appkey 并以
     * {@link TvAuthClient#signParams}（字典序 + RFC 3986 编码 + appsec MD5）生成 sign。
     * 返回新 TreeMap，调用方原 map 不被修改。
     */
    public static TreeMap<String, String> signedParams(Map<String, String> business,
                                                       Map<String, String> common) {
        TreeMap<String, String> merged = new TreeMap<>();
        if (common != null) {
            for (Map.Entry<String, String> e : common.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    merged.put(e.getKey(), e.getValue());
                }
            }
        }
        if (business != null) {
            for (Map.Entry<String, String> e : business.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    merged.put(e.getKey(), e.getValue());
                }
            }
        }
        merged.put("appkey", TvAuthClient.APPKEY);
        merged.put("sign", TvAuthClient.signParams(merged, TvAuthClient.APPSEC));
        return merged;
    }

    /** 签名后表单/query 串：字典序 k=v（值 RFC 3986 编码）&amp;...，含 sign。 */
    public static String encodeSignedQuery(Map<String, String> signed) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : new TreeMap<>(signed).entrySet()) {
            if (e.getKey() == null || e.getValue() == null) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(e.getKey()).append('=').append(TvAuthClient.rfc3986Encode(e.getValue()));
        }
        return sb.toString();
    }

    /** GET 签名 query（仅公共参数，如 /key）：返回 "?..." 或 ""（无参数时）。 */
    public static String signedQueryString(Map<String, String> common) {
        TreeMap<String, String> signed = signedParams(null, common);
        String q = encodeSignedQuery(signed);
        return q.isEmpty() ? "" : "?" + q;
    }

    /** 是否应因 key/签名/解密失败失效缓存并重试一次（-3 签名、-400 参数）。 */
    public static boolean isKeyRetryableCode(int code) {
        return code == TvAuthClient.CODE_SIGN_ERROR || code == TvAuthClient.CODE_BAD_PARAM;
    }

    /**
     * 响应级重试判定（调用方须先确认响应已成功解析、r != null）：
     * 仅签名错误（-3）/参数错误（-400）且尚未重试过才允许失效 key
     * 缓存重试一次。响应解析失败（r == null）<b>绝不</b>重试——发码
     * 首发可能已送达、登录验证码可能已被服务端消费，重复提交会造成
     * 重复发短信或重提交已消费验证码。加密异常等本地失败不经过本判定，
     * 由调用方在未发请求前处理。
     */
    public static boolean shouldRetryResponse(int code, boolean retried) {
        return !retried && isKeyRetryableCode(code);
    }

    /**
     * did16 官方口径（HwIdHelper.getDid16）：{@code md5(设备 DID).substring(16)}
     * ——取 MD5 十六进制的<b>后</b> 16 位，源为设备 DID（非 local_id）。
     * DID 采集见 {@link TvAuthStore#deviceDid()}（ANDROID_ID/Wi-Fi MAC 近似，
     * encode() 原生混淆未复刻，属未证实点）；本函数只做 md5+截取，纯逻辑可测。
     */
    public static String deriveDid16(String did) {
        if (isBlank(did)) {
            return "";
        }
        String md5 = TvAuthClient.md5Hex(did);
        return md5.length() > 16 ? md5.substring(16) : md5;
    }

    // ---------------------------------------------------------------- 响应解析

    /** 发码响应解析结果（data.captcha_key）。 */
    public static final class SmsSendResult {
        public int code;
        public String message;
        public String captchaKey;

        public boolean isSuccess() {
            return code == 0 && !isBlank(captchaKey);
        }
    }

    public static SmsSendResult parseSmsSendResult(String json) {
        if (json == null || json.isEmpty()) {
            return null;
        }
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            SmsSendResult r = new SmsSendResult();
            r.code = root.get("code") == null ? Integer.MIN_VALUE
                    : root.get("code").getAsInt();
            r.message = str(root, "message");
            JsonElement data = root.get("data");
            if (data != null && data.isJsonObject()) {
                r.captchaKey = str(data.getAsJsonObject(), "captcha_key");
            }
            return r;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 登录成功响应（短信/账号共用，字段同扫码 poll 的 AccessToken 语义）。 */
    public static final class AccessToken {
        public int code;
        public String message;
        public String accessToken;
        public String refreshToken;
        public long expiresIn;
        /** 服务端 expires 绝对时间戳（官方按<b>秒</b>处理）；0=未返回。 */
        public long expires;
        public long mid;
        public boolean isNew;

        public boolean isSuccess() {
            return code == 0 && !isBlank(accessToken);
        }

        /** 由服务端 expires（秒）计算落库过期时刻（毫秒）；无则按 now+expires_in；皆无返回 0。 */
        public long expiresAtMillis(long now) {
            if (expires > 0L) {
                return expires * 1000L;
            }
            return expiresIn > 0L ? now + expiresIn * 1000L : 0L;
        }
    }

    public static AccessToken parseAccessToken(String json) {
        if (json == null || json.isEmpty()) {
            return null;
        }
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            AccessToken r = new AccessToken();
            r.code = root.get("code") == null ? Integer.MIN_VALUE
                    : root.get("code").getAsInt();
            r.message = str(root, "message");
            JsonElement data = root.get("data");
            if (data != null && data.isJsonObject()) {
                JsonObject d = data.getAsJsonObject();
                r.accessToken = str(d, "access_token");
                r.refreshToken = str(d, "refresh_token");
                r.expiresIn = num(d, "expires_in");
                r.expires = num(d, "expires");
                r.mid = num(d, "mid");
                JsonElement n = d.get("is_new");
                r.isNew = n != null && n.isJsonPrimitive() && n.getAsBoolean();
            }
            return r;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * 业务错误码 → 中文提示（不含任何凭据）。
     * 覆盖官方 parseErrorMessage 开关（-627..-629）与任务背景给出的映射；
     * 未知码回落为通用文案并附 code（不吞错误）。
     */
    public static String errorMessage(int code, String serverMessage) {
        switch (code) {
            case ERR_PASSWORD_WRONG:
            case ERR_PASSWORD_WRONG_2:
                return "密码错误，请重新输入";
            case ERR_USER_NOT_FOUND:
                return "用户不存在，请检查账号";
            case ERR_TOO_MANY_ATTEMPTS:
                return "尝试次数过多，请稍后再试";
            case ERR_LOGIN_FAILED:
                return "登录失败，请重试";
            case TvAuthClient.CODE_SIGN_ERROR:
                return "签名错误（-3），请重试";
            case TvAuthClient.CODE_BAD_PARAM:
                return "请求参数错误（-400），请重试";
            default:
                return "登录失败（code=" + code + "）"
                        + (isBlank(serverMessage) ? "" : "：" + serverMessage);
        }
    }

    /** 登录类响应失败原因：null 表示成功。 */
    public static String loginFailureReason(AccessToken r) {
        if (r == null) {
            return "登录失败：响应解析失败";
        }
        if (r.code == 0 && isBlank(r.accessToken)) {
            return "登录成功但未返回 access_token，请重试";
        }
        return r.code == 0 ? null : errorMessage(r.code, r.message);
    }

    // ---------------------------------------------------------------- 校验（纯逻辑）

    /** 主大陆手机号：11 位数字且首位为 1（官方仅校验长度 11，首位规则为本地收紧）。 */
    public static boolean isValidPhone(String phone) {
        if (phone == null || phone.length() != PHONE_LENGTH || phone.charAt(0) != '1') {
            return false;
        }
        for (int i = 0; i < phone.length(); i++) {
            if (!Character.isDigit(phone.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /** 短信验证码：恰好 6 位数字（官方 PhoneNumberView 仅 6 位才提交）。 */
    public static boolean isValidSmsCode(String code) {
        if (code == null || code.length() != SMS_CODE_LENGTH) {
            return false;
        }
        for (int i = 0; i < code.length(); i++) {
            if (!Character.isDigit(code.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /** 账号输入非空（用户名/手机号/邮箱 + 密码）；具体格式由服务端判定。 */
    public static boolean isValidAccountInput(String username, String password) {
        return !isBlank(username) && !isBlank(password);
    }

    // ---------------------------------------------------------------- 工具

    public static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }

    private static long num(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsLong() : 0L;
    }
}
