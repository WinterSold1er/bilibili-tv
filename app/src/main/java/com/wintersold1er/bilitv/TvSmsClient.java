package com.wintersold1er.bilitv;

/**
 * TV 短信登录客户端（官方 BiliAuthService.phoneAuthCode / loginSms 对齐）：
 * <ul>
 *   <li>发码 POST /x/passport-tv-login/sms/send：先用 /key 公钥加密手机号
 *       （tel_encrypt），cid=86、code=""、token=did16、login_session_id、
 *       spm_id=""、extend=""、device_tourist_id；成功取 data.captcha_key。</li>
 *   <li>登录 POST /x/passport-tv-login/login/sms：tel_encrypt + 6 位 code +
 *       captcha_key + 同会话参数；成功返回 {@link PassportCrypto.AccessToken}。</li>
 *   <li>请求经 TvPassportHttp 合并官方公共参数 + appkey/sign（native
 *       signQuery 细节未解码，须真机验证）；手机号/用户名加密为同一 AuthKey
 *       的 hash+明文（AuthKey.smali 证实）。仅明确的签名（-3）/参数（-400）
 *       响应错误时失效缓存并最多重试一次；响应解析失败（r == null）直接
 *       报错返回，绝不重发短信/重提交验证码（首发可能已送达、验证码可能
 *       已被消费）；本地加密失败在未发请求前可重试一次。</li>
 * </ul>
 * 手机号/验证码/captcha_key 绝不进日志。纯参数/解析逻辑在 PassportCrypto。
 */
public final class TvSmsClient {

    private TvSmsClient() {
    }

    /**
     * 发送验证码。先拉 /key（复用 TvAccountClient 缓存）加密手机号，再 POST sms/send。
     * onSuccess 回传 SmsSendResult（captchaKey 已校验非空）；失败走 onError。
     */
    public static void sendCode(final String phone, final String did16,
                                final String loginSessionId, final String deviceTouristId,
                                final BiliClient.Callback<PassportCrypto.SmsSendResult> cb) {
        if (!PassportCrypto.isValidPhone(phone)) {
            cb.onError("请输入正确的手机号（11 位）");
            return;
        }
        sendCodeAttempt(phone, did16, loginSessionId, deviceTouristId, cb, false);
    }

    private static void sendCodeAttempt(final String phone, final String did16,
                                        final String loginSessionId,
                                        final String deviceTouristId,
                                        final BiliClient.Callback<PassportCrypto.SmsSendResult> cb,
                                        final boolean retried) {
        TvAccountClient.fetchKey(new BiliClient.Callback<PassportCrypto.AuthKey>() {
            @Override
            public void onSuccess(PassportCrypto.AuthKey key) {
                String telEncrypt;
                try {
                    telEncrypt = PassportCrypto.encryptIdentifier(key, phone);
                } catch (RuntimeException e) {
                    if (!retried) {
                        TvAccountClient.invalidateKeyCache();
                        sendCodeAttempt(phone, did16, loginSessionId, deviceTouristId, cb, true);
                        return;
                    }
                    cb.onError("手机号加密失败：" + safeMsg(e));
                    return;
                }
                TvPassportHttp.postForm(PassportCrypto.SMS_SEND_URL, "sms/send",
                        PassportCrypto.buildSmsSendParams(telEncrypt, did16,
                                loginSessionId, deviceTouristId),
                        new BiliClient.Callback<String>() {
                            @Override
                            public void onSuccess(String json) {
                                PassportCrypto.SmsSendResult r =
                                        PassportCrypto.parseSmsSendResult(json);
                                // 仅 -3/-400 响应错误重试一次；r == null（解析失败）
                                // 直接报错：首发可能已送达，绝不重复发短信。
                                if (r != null && PassportCrypto.shouldRetryResponse(
                                        r.code, retried)) {
                                    TvAccountClient.invalidateKeyCache();
                                    sendCodeAttempt(phone, did16, loginSessionId,
                                            deviceTouristId, cb, true);
                                    return;
                                }
                                if (r == null) {
                                    cb.onError("验证码发送失败：响应解析失败");
                                } else if (!r.isSuccess()) {
                                    cb.onError(PassportCrypto.errorMessage(r.code, r.message));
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

    /**
     * 短信验证码登录。telEncrypt 由调用方保存复用（发码时加密结果），
     * 避免重复拉 key；若为空则重新拉 key 加密。
     */
    public static void loginWithCode(final String phone, final String telEncrypt,
                                     final String code, final String captchaKey,
                                     final String did16, final String loginSessionId,
                                     final String deviceTouristId,
                                     final BiliClient.Callback<PassportCrypto.AccessToken> cb) {
        if (!PassportCrypto.isValidSmsCode(code)) {
            cb.onError("请输入 6 位验证码");
            return;
        }
        if (PassportCrypto.isBlank(captchaKey)) {
            cb.onError("请先获取验证码");
            return;
        }
        // 首发恒 retried=false：重试预算只在 -3/-400 响应或本地加密失败时
        // 由 loginWithCodeAttempt 以 retried=true 消费一次，绝不预消费。
        loginWithCodeAttempt(phone, telEncrypt, code, captchaKey, did16,
                loginSessionId, deviceTouristId, cb, false);
    }

    private static void loginWithCodeAttempt(final String phone, final String telEncrypt,
                                             final String code, final String captchaKey,
                                             final String did16, final String loginSessionId,
                                             final String deviceTouristId,
                                             final BiliClient.Callback<PassportCrypto.AccessToken> cb,
                                             final boolean retried) {
        if (!PassportCrypto.isBlank(telEncrypt)) {
            doLogin(phone, telEncrypt, code, captchaKey, did16, loginSessionId,
                    deviceTouristId, cb, retried);
            return;
        }
        if (!PassportCrypto.isValidPhone(phone)) {
            cb.onError("请输入正确的手机号（11 位）");
            return;
        }
        TvAccountClient.fetchKey(new BiliClient.Callback<PassportCrypto.AuthKey>() {
            @Override
            public void onSuccess(PassportCrypto.AuthKey key) {
                try {
                    doLogin(phone, PassportCrypto.encryptIdentifier(key, phone), code,
                            captchaKey, did16, loginSessionId, deviceTouristId, cb, retried);
                } catch (RuntimeException e) {
                    // 本地加密失败（请求尚未发出）：未重试过则失效缓存、
                    // 重取 key 重加密一次；已重试则报错收尾。
                    if (!retried) {
                        TvAccountClient.invalidateKeyCache();
                        loginWithCodeAttempt(phone, null, code, captchaKey, did16,
                                loginSessionId, deviceTouristId, cb, true);
                        return;
                    }
                    cb.onError("手机号加密失败：" + safeMsg(e));
                }
            }

            @Override
            public void onError(String reason) {
                cb.onError(reason);
            }
        });
    }

    private static void doLogin(String phone, String telEncrypt, String code,
                                String captchaKey, String did16, String loginSessionId,
                                String deviceTouristId,
                                final BiliClient.Callback<PassportCrypto.AccessToken> cb,
                                boolean retried) {
        TvPassportHttp.postForm(PassportCrypto.SMS_LOGIN_URL, "login/sms",
                PassportCrypto.buildSmsLoginParams(telEncrypt, code, captchaKey,
                        loginSessionId, deviceTouristId),
                new BiliClient.Callback<String>() {
                    @Override
                    public void onSuccess(String json) {
                        PassportCrypto.AccessToken r =
                                PassportCrypto.parseAccessToken(json);
                        // 仅 -3/-400 响应错误重试一次（失效缓存、用新 key
                        // 重新加密；telEncrypt 为密文不可逆，故以明文 phone
                        // 重走 fetchKey 分支）。r == null（解析失败）绝不
                        // 重试：验证码可能已被服务端消费，禁止重提交。
                        if (r != null && PassportCrypto.shouldRetryResponse(r.code, retried)
                                && PassportCrypto.isValidPhone(phone)) {
                            TvAccountClient.invalidateKeyCache();
                            // 重试必须以 retried=true 重走 fetchKey 分支：直接
                            // 调用公开 loginWithCode 会把预算重置为首发。
                            loginWithCodeAttempt(phone, null, code, captchaKey, did16,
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

    private static String safeMsg(Throwable t) {
        String m = t.getMessage();
        return m == null || m.isEmpty() ? t.getClass().getSimpleName() : m;
    }
}
