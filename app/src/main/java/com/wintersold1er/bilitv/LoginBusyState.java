package com.wintersold1er.bilitv;

/**
 * 短信/账号登录在途状态（纯逻辑，无 Android 依赖，JVM 单测可直接验证）：
 * 修复切模式/onPause 后 busy 永久锁死与短信缓存串号问题。
 * <p>
 * 规则：每次开始新请求自增 generation 并置对应 busy；回调仅当代次与当前
 * generation 相符时才复位 busy（过期回调丢弃且不触碰 busy——切模式时
 * 已由 {@link #reset()} 统一复位）。切模式调 {@link #reset()}：复位两
 * busy 并清 smsCaptchaKey/smsPhone/smsTelEncrypt。onPause 调
 * {@link #resetForPause()}：只复位 busy/代次、保留短信会话缓存，与
 * SmsResendGate 冷却期一致——暂停回来后已有 captcha_key 仍可直接登录，
 * 无需在冷却期内被迫重发。
 */
public final class LoginBusyState {

    private int generation;
    private boolean smsBusy;
    private boolean accountBusy;
    private String smsCaptchaKey;
    private String smsPhone;
    private String smsTelEncrypt;

    /** 开始短信请求（发码/登录）：自增代次并置 smsBusy。 */
    public int beginSms() {
        generation++;
        smsBusy = true;
        return generation;
    }

    /** 开始账号请求：自增代次并置 accountBusy。 */
    public int beginAccount() {
        generation++;
        accountBusy = true;
        return generation;
    }

    /** 当前代次（回调守卫用）。 */
    public int generation() {
        return generation;
    }

    public boolean isSmsBusy() {
        return smsBusy;
    }

    public boolean isAccountBusy() {
        return accountBusy;
    }

    /** 短信回调收尾：代次过期直接丢弃（busy 已由 reset 复位或归新请求）。 */
    public boolean finishSms(int gen) {
        if (gen != generation) {
            return false;
        }
        smsBusy = false;
        return true;
    }

    /** 账号回调收尾：代次过期直接丢弃。 */
    public boolean finishAccount(int gen) {
        if (gen != generation) {
            return false;
        }
        accountBusy = false;
        return true;
    }

    /** 发码成功后记录会话缓存（代次过期则不写，避免旧 key 覆盖）。 */
    public boolean recordSmsSession(int gen, String captchaKey, String phone,
                                    String telEncrypt) {
        if (gen != generation) {
            return false;
        }
        smsCaptchaKey = captchaKey;
        smsPhone = phone;
        smsTelEncrypt = telEncrypt;
        return true;
    }

    public String smsCaptchaKey() {
        return smsCaptchaKey;
    }

    public String smsPhone() {
        return smsPhone;
    }

    public String smsTelEncrypt() {
        return smsTelEncrypt;
    }

    /** 当前输入手机号与发码时缓存的手机号是否一致（不一致须重新发码）。 */
    public boolean smsPhoneMatches(String currentPhone) {
        if (smsPhone == null || smsPhone.isEmpty()) {
            return true;
        }
        return smsPhone.equals(currentPhone);
    }

    /** 切模式复位：busy 清零、短信会话缓存清空、代次自增作废在途回调。 */
    public void reset() {
        generation++;
        smsBusy = false;
        accountBusy = false;
        smsCaptchaKey = null;
        smsPhone = null;
        smsTelEncrypt = null;
    }

    /**
     * onPause 复位：busy 清零、代次自增作废在途回调，但<b>保留</b>
     * smsCaptchaKey/smsPhone/smsTelEncrypt。SmsResendGate 的重发冷却期
     * 在暂停期间不复位；若连 captcha_key 一并清空，冷却期内用户既不能
     * 登录（无 key）也不能重发（冷却中），只能等满 60s。保留会话后
     * onResume 可直接用已有验证码登录，冷却仅约束重发（其本意）。
     */
    public void resetForPause() {
        generation++;
        smsBusy = false;
        accountBusy = false;
    }
}
