package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 登录三模式状态机 + 倒计时 gate 纯逻辑单测（JVM，无 Android 依赖）。
 * 对应官方：LoginAdapter 焦点切换 visible/gone；PhoneNumberView 60s 重发。
 */
public class LoginModesTest {

    @Test
    public void defaultModeIsQrAndOnlyQrVisible() {
        LoginModeStateMachine m = new LoginModeStateMachine();
        assertEquals(LoginModeStateMachine.Mode.QR, m.current());
        LoginModeStateMachine.Visibility v = m.visibilityFor(LoginModeStateMachine.Mode.QR);
        assertTrue(v.qr);
        assertFalse(v.sms);
        assertFalse(v.account);
    }

    @Test
    public void focusSmsShowsOnlySmsPanel() {
        LoginModeStateMachine m = new LoginModeStateMachine();
        LoginModeStateMachine.Visibility v =
                m.onFocusGained(LoginModeStateMachine.Mode.SMS);
        assertEquals(LoginModeStateMachine.Mode.SMS, m.current());
        assertFalse(v.qr);
        assertTrue(v.sms);
        assertFalse(v.account);
    }

    @Test
    public void focusAccountThenBackToQrSwitchesPanels() {
        LoginModeStateMachine m = new LoginModeStateMachine();
        LoginModeStateMachine.Visibility a =
                m.onFocusGained(LoginModeStateMachine.Mode.ACCOUNT);
        assertTrue(a.account);
        assertFalse(a.qr);
        assertFalse(a.sms);
        LoginModeStateMachine.Visibility q =
                m.onFocusGained(LoginModeStateMachine.Mode.QR);
        assertTrue(q.qr);
        assertFalse(q.sms);
        assertFalse(q.account);
    }

    @Test
    public void nullFocusKeepsCurrentMode() {
        LoginModeStateMachine m = new LoginModeStateMachine();
        m.onFocusGained(LoginModeStateMachine.Mode.SMS);
        LoginModeStateMachine.Visibility v = m.onFocusGained(null);
        assertEquals(LoginModeStateMachine.Mode.SMS, m.current());
        assertTrue(v.sms);
    }

    @Test
    public void resendGateBlocksWithin60sAndOpensAfter() {
        SmsResendGate gate = new SmsResendGate(PassportCrypto.RESEND_INTERVAL_MS);
        assertTrue(gate.canSend(1_000L)); // 未发过
        gate.recordSent(10_000L);
        assertFalse(gate.canSend(10_000L));
        assertFalse(gate.canSend(10_000L + 59_999L));
        assertEquals(1L, gate.remainingMs(10_000L + 59_999L));
        assertTrue(gate.canSend(10_000L + 60_000L));
        assertEquals(0L, gate.remainingMs(10_000L + 61_000L));
    }

    @Test
    public void resendGateResetAllowsImmediateSend() {
        SmsResendGate gate = new SmsResendGate(60_000L);
        gate.recordSent(5_000L);
        assertFalse(gate.canSend(6_000L));
        gate.reset();
        assertTrue(gate.canSend(6_000L));
    }

    @Test(expected = IllegalArgumentException.class)
    public void resendGateRejectsNonPositiveInterval() {
        new SmsResendGate(0L);
    }

    @Test
    public void smsCountdownSecondsFloorNoPlusOne() {
        assertEquals(60, SmsResendGate.countdownSeconds(60_000L));
        assertEquals(59, SmsResendGate.countdownSeconds(59_999L));
        assertEquals(59, SmsResendGate.countdownSeconds(59_500L));
        assertEquals(1, SmsResendGate.countdownSeconds(1_000L));
        assertEquals(0, SmsResendGate.countdownSeconds(999L));
        assertEquals(0, SmsResendGate.countdownSeconds(0L));
        assertEquals(0, SmsResendGate.countdownSeconds(-5L));
    }

    @Test
    public void busyStateResetOnModeSwitchClearsBusyAndSmsSession() {
        LoginBusyState st = new LoginBusyState();
        int gen = st.beginSms();
        assertTrue(st.recordSmsSession(gen, "CK-1", "13800138000", "TEL_ENC"));
        int acctGen = st.beginAccount();
        assertTrue(st.isSmsBusy());
        assertTrue(st.isAccountBusy());
        st.reset(); // 切模式/onPause
        assertFalse(st.isSmsBusy());
        assertFalse(st.isAccountBusy());
        assertNull(st.smsCaptchaKey());
        assertNull(st.smsPhone());
        assertNull(st.smsTelEncrypt());
        // 旧代次回调不再复位/写入
        assertFalse(st.finishSms(gen));
        assertFalse(st.finishAccount(acctGen));
        assertFalse(st.recordSmsSession(gen, "OLD", "13800138000", "OLD_ENC"));
    }

    @Test
    public void busyStateFinishOnlyForCurrentGeneration() {
        LoginBusyState st = new LoginBusyState();
        int first = st.beginSms();
        int second = st.beginSms();
        assertTrue(first != second);
        assertFalse(st.finishSms(first)); // 旧代次丢弃，busy 归新请求
        assertTrue(st.isSmsBusy());
        assertTrue(st.finishSms(second));
        assertFalse(st.isSmsBusy());
    }

    @Test
    public void busyStateResetForPausePreservesSmsSessionClearsBusy() {
        LoginBusyState st = new LoginBusyState();
        int gen = st.beginSms();
        assertTrue(st.recordSmsSession(gen, "CK-PAUSE", "13800138000", "TEL_ENC"));
        int acctGen = st.beginAccount();
        assertTrue(st.isSmsBusy());
        st.resetForPause(); // onPause：只复位 busy/代次，保留短信会话
        assertFalse(st.isSmsBusy());
        assertFalse(st.isAccountBusy());
        assertEquals("CK-PAUSE", st.smsCaptchaKey());
        assertEquals("13800138000", st.smsPhone());
        assertEquals("TEL_ENC", st.smsTelEncrypt());
        // 在途回调代次已作废
        assertFalse(st.finishSms(gen));
        assertFalse(st.finishAccount(acctGen));
        assertFalse(st.recordSmsSession(gen, "OLD", "13800138000", "OLD_ENC"));
        // resume 后可用保留的会话继续登录
        int next = st.beginSms();
        assertTrue(st.recordSmsSession(next, "CK-PAUSE", "13800138000", "TEL_ENC"));
    }

    @Test
    public void pauseResetKeepsCaptchaKeyWhileResendGateStillCooling() {
        // 一致性：onPause 后 captcha_key 保留而重发冷却仍在——用户可直接
        // 用已有验证码登录，不被迫等满 60s；冷却仅约束重发。
        LoginBusyState st = new LoginBusyState();
        SmsResendGate gate = new SmsResendGate(PassportCrypto.RESEND_INTERVAL_MS);
        int gen = st.beginSms();
        st.recordSmsSession(gen, "CK-1", "13800138000", null);
        gate.recordSent(10_000L);
        st.resetForPause();
        assertEquals("CK-1", st.smsCaptchaKey()); // 可登录
        assertFalse(gate.canSend(10_000L + 30_000L)); // 冷却仍约束重发
        assertTrue(gate.canSend(10_000L + 60_000L));
    }

    @Test
    public void busyStateSmsPhoneMatchPreventsStaleLogin() {
        LoginBusyState st = new LoginBusyState();
        int gen = st.beginSms();
        st.recordSmsSession(gen, "CK-1", "13800138000", null);
        assertTrue(st.smsPhoneMatches("13800138000"));
        assertFalse(st.smsPhoneMatches("13900139000"));
        LoginBusyState empty = new LoginBusyState();
        assertTrue(empty.smsPhoneMatches("13800138000")); // 未发码时不拦截
    }
}
