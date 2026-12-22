package com.wintersold1er.bilitv;

/**
 * TV 账号密码登录客户端（官方 BiliAuthService.getKey / login 对齐）：
 * <ul>
 *   <li>GET /x/passport-tv-login/key → data.hash + data.key（PEM），进程内缓存
 *       {@link #KEY_CACHE_TTL_MS}；过期或未缓存时重新拉取。</li>
 *   <li>POST /x/passport-tv-login/login：username_encrypt（hash+用户名 RSA 加密）+
 *       password（AuthKey.encryptPassword 规则）+ code="" + token=did16 +
 *       login_session_id/spm_id=""/extend=""/device_tourist_id；
 *       无图形验证码 UI（官方 AccountView 固定 code=""）。</li>
 *   <li>错误码映射见 PassportCrypto.errorMessage（-629/-627/-626/-625/-1）。
 *       请求经 TvPassportHttp 合并公共参数 + appkey/sign；/key 经签名 query。</li>
 * </ul>
 * 用户名/密码绝不进日志；fetchKey 失败不缓存旧值冒充成功。仅签名（-3）/
 * 参数（-400）响应错误时失效缓存并最多重试一次；响应解析失败（r == null）
 * 直接报错不重试，本地加密失败在未发请求前可重试一次。
 */
public final class TvAccountClient {

    /** 公钥缓存 TTL：官方未给出，取 10 分钟（短于会话生命周期，过期重拉）。 */
    public static final long KEY_CACHE_TTL_MS = 10 * 60 * 1000L;

    private static PassportCrypto.AuthKey cachedKey;
    private static long cachedAtMs;

    private TvAccountClient() {
    }

    /** 纯逻辑：缓存是否仍有效（单测可直接验证 TTL 边界）。 */
    public static boolean isCacheValid(long cachedAtMs, long now, long ttlMs) {
        return cachedAtMs > 0L && now - cachedAtMs < ttlMs;
    }

    public static synchronized void invalidateKeyCache() {
        cachedKey = null;
        cachedAtMs = 0L;
    }

    /** 拉取（或命中缓存返回）/key 公钥。 */
    public static void fetchKey(final BiliClient.Callback<PassportCrypto.AuthKey> cb) {
        synchronized (TvAccountClient.class) {
            if (cachedKey != null && isCacheValid(cachedAtMs,
                    System.currentTimeMillis(), KEY_CACHE_TTL_MS)) {
                cb.onSuccess(cachedKey);
                return;
            }
        }
        TvPassportHttp.getJson(PassportCrypto.KEY_URL, "key",
                new BiliClient.Callback<String>() {
                    @Override
                    public void onSuccess(String json) {
                        PassportCrypto.AuthKey key = PassportCrypto.parseAuthKey(json);
                        if (key == null) {
                            cb.onError("获取登录公钥失败：响应解析失败");
                            return;
                        }
                        synchronized (TvAccountClient.class) {
                            cachedKey = key;
                            cachedAtMs = System.currentTimeMillis();
                        }
                        cb.onSuccess(key);
                    }

                    @Override
                    public void onError(String reason) {
                        cb.onError(reason);
                    }
                });
    }

    /** 账号密码登录：先拉 key → 加密用户名与密码 → POST /login。 */
    public static void login(final String username, final String password,
                             final String did16, final String loginSessionId,
                             final String deviceTouristId,
                             final BiliClient.Callback<PassportCrypto.AccessToken> cb) {
        if (!PassportCrypto.isValidAccountInput(username, password)) {
            cb.onError("请输入账号和密码");
            return;
        }
        loginAttempt(username, password, did16, loginSessionId, deviceTouristId, cb, false);
    }

    private static void loginAttempt(final String username, final String password,
                                     final String did16, final String loginSessionId,
                                     final String deviceTouristId,
                                     final BiliClient.Callback<PassportCrypto.AccessToken> cb,
                                     final boolean retried) {
        fetchKey(new BiliClient.Callback<PassportCrypto.AuthKey>() {
            @Override
            public void onSuccess(PassportCrypto.AuthKey key) {
                String usernameEncrypt;
                String passwordEncrypt;
                try {
                    usernameEncrypt = PassportCrypto.encryptIdentifier(key, username);
                    passwordEncrypt = PassportCrypto.encryptPassword(key, password);
                } catch (RuntimeException e) {
                    if (!retried) {
                        invalidateKeyCache();
                        loginAttempt(username, password, did16, loginSessionId,
                                deviceTouristId, cb, true);
                        return;
                    }
                    cb.onError("账号/密码加密失败：" + safeMsg(e));
                    return;
                }
                TvPassportHttp.postForm(PassportCrypto.ACCOUNT_LOGIN_URL, "login",
                        PassportCrypto.buildAccountLoginParams(usernameEncrypt,
                                passwordEncrypt, did16, loginSessionId, deviceTouristId),
                        new BiliClient.Callback<String>() {
                            @Override
                            public void onSuccess(String json) {
                                PassportCrypto.AccessToken r =
                                        PassportCrypto.parseAccessToken(json);
                                // 仅 -3/-400 重试一次；解析失败直接报错，不重提交。
                                if (r != null && PassportCrypto.shouldRetryResponse(
                                        r.code, retried)) {
                                    invalidateKeyCache();
                                    loginAttempt(username, password, did16,
                                            loginSessionId, deviceTouristId, cb, true);
                                    return;
                                }
                                String fail = PassportCrypto.loginFailureReason(r);
                                if (fail != null) {
                                    cb.onError(fail);
                                } else {
                                    cb.onSuccess(r);
                                }
                            }

                            @Override
                            public void onError(String reason) {
                                cb.onError(reason);
                            }
                        });
            }

            @Override
            public void onError(String reason) {
                cb.onError(reason);
            }
        });
    }

    private static String safeMsg(Throwable t) {
        String m = t.getMessage();
        return m == null || m.isEmpty() ? t.getClass().getSimpleName() : m;
    }
}
