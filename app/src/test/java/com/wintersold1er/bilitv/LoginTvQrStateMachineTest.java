package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

/**
 * 纯 JVM 单元测试：LoginActivity.TvQrStateMachine 官方 TV 扫码登录状态机。
 * 不触碰 Android API / 网络 / SharedPreferences；所有输入为占位伪值，
 * 验证状态流转、边界阈值、异常终态与取消语义（不 mock 核心状态机）。
 */
public class LoginTvQrStateMachineTest {

    private static final long POLL_MS = 3000L;
    private static final long EXPIRE_MS = 60000L;
    private static final int MAX_NET_ERRORS = 3;
    private static final int MAX_AUTO_REFRESH = 2;
    private static final String AUTH_CODE = "AUTH_CODE_PLACEHOLDER";
    private static final String QR_URL = "https://example.test/qr/auth?code=placeholder";

    private static LoginActivity.TvQrStateMachine machine() {
        return new LoginActivity.TvQrStateMachine(
                POLL_MS, EXPIRE_MS, MAX_NET_ERRORS, MAX_AUTO_REFRESH);
    }

    private static TvAuthClient.TvQrCode qr(String authCode, String url) {
        TvAuthClient.TvQrCode r = new TvAuthClient.TvQrCode();
        r.code = 0;
        r.authCode = authCode;
        r.url = url;
        return r;
    }

    private static TvAuthClient.TvPollResult poll(int code, String token, String message) {
        TvAuthClient.TvPollResult r = new TvAuthClient.TvPollResult();
        r.code = code;
        r.accessToken = token;
        r.message = message;
        return r;
    }

    private static TvAuthClient.TvPollResult pollSuccess(String token) {
        TvAuthClient.TvPollResult r = poll(0, token, "0");
        r.refreshToken = "REFRESH_TOKEN_PLACEHOLDER";
        r.expiresIn = 2592000L;
        r.mid = 12345L;
        return r;
    }

    /** 驱动到「二维码已展示、等待扫码」态。 */
    private static void loadValidQr(LoginActivity.TvQrStateMachine m, long now) {
        m.beginRequest(true);
        LoginActivity.TvQrStateMachine.Step s = m.onQrLoaded(qr(AUTH_CODE, QR_URL), now);
        assertEquals(LoginActivity.TvQrStateMachine.ACT_POLL, s.action);
        assertEquals(LoginActivity.TvQrStateMachine.STATE_WAITING, m.state());
    }

    // ---------------------------------------------------------------- 配置与初始加载

    @Test
    public void rejectsInvalidConfiguration() {
        try {
            new LoginActivity.TvQrStateMachine(0L, EXPIRE_MS, 3, 2);
            fail("pollIntervalMs<=0 应抛 IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // ok
        }
        try {
            new LoginActivity.TvQrStateMachine(POLL_MS, 0L, 3, 2);
            fail("localExpireMs<=0 应抛 IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // ok
        }
        try {
            new LoginActivity.TvQrStateMachine(POLL_MS, EXPIRE_MS, 0, 2);
            fail("maxNetErrors<=0 应抛 IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // ok
        }
        try {
            new LoginActivity.TvQrStateMachine(POLL_MS, EXPIRE_MS, 3, -1);
            fail("maxAutoRefreshes<0 应抛 IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // ok
        }
    }

    @Test
    public void initialLoadingIgnoresPollUntilQrLoaded() {
        LoginActivity.TvQrStateMachine m = machine();
        assertEquals(LoginActivity.TvQrStateMachine.STATE_IDLE, m.state());
        m.beginRequest(true);
        assertEquals(LoginActivity.TvQrStateMachine.STATE_LOADING, m.state());
        assertFalse(m.isPollActive());
        assertNull(m.authCode());

        // 二维码尚未加载完成时回调 poll 不应推进状态
        LoginActivity.TvQrStateMachine.Step s =
                m.onPollResult(poll(0, "ACCESS_KEY_PLACEHOLDER", "0"), 2000L);
        assertEquals(LoginActivity.TvQrStateMachine.ACT_NONE, s.action);
        assertEquals(LoginActivity.TvQrStateMachine.STATE_LOADING, m.state());
    }

    @Test
    public void qrLoadedEntersWaitingWithPollDelayAndCountdown() {
        LoginActivity.TvQrStateMachine m = machine();
        m.beginRequest(true);
        LoginActivity.TvQrStateMachine.Step s = m.onQrLoaded(qr(AUTH_CODE, QR_URL), 1000L);
        assertEquals(LoginActivity.TvQrStateMachine.ACT_POLL, s.action);
        assertEquals(POLL_MS, s.delayMs);
        assertNotNull(s.status);
        assertTrue("状态应提示扫码: " + s.status, s.status.contains("扫码"));
        assertEquals(LoginActivity.TvQrStateMachine.STATE_WAITING, m.state());
        assertTrue(m.isPollActive());
        assertEquals(AUTH_CODE, m.authCode());

        assertEquals(EXPIRE_MS, m.remainingMs(1000L));
        assertEquals(EXPIRE_MS - 30000L, m.remainingMs(31000L));
        assertEquals(0L, m.remainingMs(1000L + EXPIRE_MS + 5000L));
    }

    @Test
    public void qrLoadedRejectsIncompleteResponses() {
        LoginActivity.TvQrStateMachine m = machine();
        m.beginRequest(true);
        LoginActivity.TvQrStateMachine.Step s1 = m.onQrLoaded(qr(null, QR_URL), 1000L);
        assertEquals(LoginActivity.TvQrStateMachine.ACT_FAIL, s1.action);
        assertEquals(LoginActivity.TvQrStateMachine.STATE_ERROR, m.state());
        assertNull(m.authCode());
        assertFalse(m.isPollActive());

        m.beginRequest(true);
        LoginActivity.TvQrStateMachine.Step s2 =
                m.onQrLoaded(qr(AUTH_CODE, ""), 1000L);
        assertEquals(LoginActivity.TvQrStateMachine.ACT_FAIL, s2.action);
        assertTrue("提示应包含刷新重试: " + s2.status, s2.status.contains("刷新"));
        assertEquals(LoginActivity.TvQrStateMachine.STATE_ERROR, m.state());

        m.beginRequest(true);
        LoginActivity.TvQrStateMachine.Step s3 = m.onQrLoaded(null, 1000L);
        assertEquals(LoginActivity.TvQrStateMachine.ACT_FAIL, s3.action);
        assertEquals(LoginActivity.TvQrStateMachine.STATE_ERROR, m.state());
    }

    @Test
    public void qrLoadErrorAndRenderFailureAreRetryableErrors() {
        LoginActivity.TvQrStateMachine m = machine();
        m.beginRequest(true);
        LoginActivity.TvQrStateMachine.Step s = m.onQrLoadError("网络请求失败");
        assertEquals(LoginActivity.TvQrStateMachine.ACT_FAIL, s.action);
        assertTrue("应透传失败原因: " + s.status, s.status.contains("网络请求失败"));
        assertEquals(LoginActivity.TvQrStateMachine.STATE_ERROR, m.state());
        assertFalse(m.isPollActive());
        // ERROR 态收到迟到的加载结果不推进
        assertEquals(LoginActivity.TvQrStateMachine.ACT_NONE,
                m.onQrLoaded(qr(AUTH_CODE, QR_URL), 2000L).action);

        m.beginRequest(true);
        m.onQrLoaded(qr(AUTH_CODE, QR_URL), 1000L);
        LoginActivity.TvQrStateMachine.Step r = m.onQrRenderFailed();
        assertEquals(LoginActivity.TvQrStateMachine.ACT_FAIL, r.action);
        assertTrue("提示应包含渲染失败: " + r.status, r.status.contains("渲染失败"));
        assertEquals(LoginActivity.TvQrStateMachine.STATE_ERROR, m.state());
        assertFalse(m.isPollActive());
    }

    // ---------------------------------------------------------------- 轮询状态机

    @Test
    public void notScannedKeepsWaitingAndSchedulesNextPoll() {
        LoginActivity.TvQrStateMachine m = machine();
        loadValidQr(m, 1000L);
        LoginActivity.TvQrStateMachine.Step s =
                m.onPollResult(poll(86039, null, "二维码尚未验证"), 4000L);
        assertEquals(LoginActivity.TvQrStateMachine.ACT_POLL, s.action);
        assertEquals(POLL_MS, s.delayMs);
        assertEquals(LoginActivity.TvQrStateMachine.STATE_WAITING, m.state());
        assertTrue(m.isPollActive());
        assertEquals(0, m.netErrors());
    }

    @Test
    public void pollSuccessWithAccessTokenTransitionsToSuccess() {
        LoginActivity.TvQrStateMachine m = machine();
        loadValidQr(m, 1000L);
        TvAuthClient.TvPollResult ok = pollSuccess("ACCESS_KEY_PLACEHOLDER");
        LoginActivity.TvQrStateMachine.Step s = m.onPollResult(ok, 4000L);
        assertEquals(LoginActivity.TvQrStateMachine.ACT_SUCCESS, s.action);
        assertEquals(LoginActivity.TvQrStateMachine.STATE_SUCCESS, m.state());
        assertFalse(m.isPollActive());
        assertEquals("ACCESS_KEY_PLACEHOLDER", ok.accessToken);
        assertEquals(12345L, ok.mid);
    }

    @Test
    public void pollSuccessWithoutAccessTokenIsFailureNotSuccess() {
        LoginActivity.TvQrStateMachine m = machine();
        loadValidQr(m, 1000L);
        LoginActivity.TvQrStateMachine.Step s =
                m.onPollResult(poll(0, null, "0"), 4000L);
        assertEquals(LoginActivity.TvQrStateMachine.ACT_FAIL, s.action);
        assertNotNull(s.status);
        assertTrue("失败原因应指出 access_key: " + s.status,
                s.status.contains("access_key"));
        assertEquals(LoginActivity.TvQrStateMachine.STATE_ERROR, m.state());
        assertFalse(m.isPollActive());
        assertNull(m.authCode());
    }

    @Test
    public void expiredQrAutoRefreshesUpToLimitThenRequiresManual() {
        LoginActivity.TvQrStateMachine m = machine();
        loadValidQr(m, 1000L);

        // 第 1 次过期：自动刷新，计数 1
        LoginActivity.TvQrStateMachine.Step s1 =
                m.onPollResult(poll(86038, null, "二维码已失效"), 4000L);
        assertEquals(LoginActivity.TvQrStateMachine.ACT_REFRESH, s1.action);
        assertEquals(1, m.autoRefreshes());
        assertEquals(LoginActivity.TvQrStateMachine.STATE_LOADING, m.state());
        assertFalse(m.isPollActive());

        // 自动重取（manual=false）保留自动刷新计数
        m.beginRequest(false);
        assertEquals(1, m.autoRefreshes());
        m.onQrLoaded(qr(AUTH_CODE, QR_URL), 5000L);

        // 第 2 次过期：仍自动刷新，计数 2（到达上限）
        LoginActivity.TvQrStateMachine.Step s2 =
                m.onPollResult(poll(86038, null, "二维码已失效"), 8000L);
        assertEquals(LoginActivity.TvQrStateMachine.ACT_REFRESH, s2.action);
        assertEquals(2, m.autoRefreshes());

        m.beginRequest(false);
        m.onQrLoaded(qr(AUTH_CODE, QR_URL), 9000L);

        // 第 3 次过期：不再自动刷新，停止轮询并要求手动刷新
        LoginActivity.TvQrStateMachine.Step s3 =
                m.onPollResult(poll(86038, null, "二维码已失效"), 12000L);
        assertEquals(LoginActivity.TvQrStateMachine.ACT_FAIL, s3.action);
        assertTrue("应提示手动刷新: " + s3.status, s3.status.contains("请点击刷新"));
        assertEquals(LoginActivity.TvQrStateMachine.STATE_ERROR, m.state());
        assertEquals(2, m.autoRefreshes());
        assertFalse(m.isPollActive());

        // 手动刷新（manual=true）重置自动刷新计数
        m.beginRequest(true);
        assertEquals(0, m.autoRefreshes());
        assertEquals(LoginActivity.TvQrStateMachine.STATE_LOADING, m.state());
    }

    @Test
    public void localExpiryTriggersAutoRefreshBeforeNextPoll() {
        LoginActivity.TvQrStateMachine m = machine();
        loadValidQr(m, 1000L);
        assertEquals(LoginActivity.TvQrStateMachine.ACT_NONE,
                m.checkExpiry(1000L + EXPIRE_MS - 1L).action);
        LoginActivity.TvQrStateMachine.Step s = m.checkExpiry(1000L + EXPIRE_MS);
        assertEquals(LoginActivity.TvQrStateMachine.ACT_REFRESH, s.action);
        assertEquals(1, m.autoRefreshes());
        assertEquals(LoginActivity.TvQrStateMachine.STATE_LOADING, m.state());

        // 轮询回调在本地过期后到达也按过期处理（不误判成功）
        loadValidQr(m, 1000L);
        LoginActivity.TvQrStateMachine.Step s2 =
                m.onPollResult(pollSuccess("ACCESS_KEY_PLACEHOLDER"), 1000L + EXPIRE_MS + 1L);
        assertEquals(LoginActivity.TvQrStateMachine.ACT_REFRESH, s2.action);
        assertEquals(LoginActivity.TvQrStateMachine.STATE_LOADING, m.state());
    }

    @Test
    public void networkErrorsToleratedUntilThresholdAndResetBySuccessPoll() {
        LoginActivity.TvQrStateMachine m = machine();
        loadValidQr(m, 1000L);

        LoginActivity.TvQrStateMachine.Step e1 = m.onPollError("网络请求失败", 4000L);
        assertEquals(LoginActivity.TvQrStateMachine.ACT_POLL, e1.action);
        assertEquals(POLL_MS, e1.delayMs);
        assertEquals(1, m.netErrors());
        assertEquals(LoginActivity.TvQrStateMachine.STATE_WAITING, m.state());

        LoginActivity.TvQrStateMachine.Step e2 = m.onPollError("网络请求失败", 7000L);
        assertEquals(LoginActivity.TvQrStateMachine.ACT_POLL, e2.action);
        assertEquals(2, m.netErrors());

        // 一次成功轮询（未扫码）清零连续错误计数
        LoginActivity.TvQrStateMachine.Step okPoll =
                m.onPollResult(poll(86039, null, "二维码尚未验证"), 10000L);
        assertEquals(LoginActivity.TvQrStateMachine.ACT_POLL, okPoll.action);
        assertEquals(0, m.netErrors());

        // 阈值 3：前两次继续，第 3 次终态失败并停止轮询
        m.onPollError("timeout-1", 13000L);
        m.onPollError("timeout-2", 16000L);
        LoginActivity.TvQrStateMachine.Step fail = m.onPollError("timeout-3", 19000L);
        assertEquals(LoginActivity.TvQrStateMachine.ACT_FAIL, fail.action);
        assertTrue("应提示网络异常: " + fail.status, fail.status.contains("网络异常"));
        assertTrue("应提示手动刷新: " + fail.status, fail.status.contains("刷新"));
        assertEquals(LoginActivity.TvQrStateMachine.STATE_ERROR, m.state());
        assertFalse(m.isPollActive());
    }

    @Test
    public void signErrorBadParamAndUnknownCodeStopPolling() {
        LoginActivity.TvQrStateMachine m = machine();
        loadValidQr(m, 1000L);
        LoginActivity.TvQrStateMachine.Step sign =
                m.onPollResult(poll(-3, null, "签名错误"), 4000L);
        assertEquals(LoginActivity.TvQrStateMachine.ACT_FAIL, sign.action);
        assertTrue("应标明 -3: " + sign.status, sign.status.contains("-3"));
        assertEquals(LoginActivity.TvQrStateMachine.STATE_ERROR, m.state());
        assertFalse(m.isPollActive());

        loadValidQr(m, 2000L);
        LoginActivity.TvQrStateMachine.Step badParam =
                m.onPollResult(poll(-400, null, "请求错误"), 5000L);
        assertEquals(LoginActivity.TvQrStateMachine.ACT_FAIL, badParam.action);
        assertTrue("应标明 -400: " + badParam.status, badParam.status.contains("-400"));
        assertEquals(LoginActivity.TvQrStateMachine.STATE_ERROR, m.state());

        loadValidQr(m, 3000L);
        LoginActivity.TvQrStateMachine.Step unknown =
                m.onPollResult(poll(9999, null, "unknown"), 6000L);
        assertEquals(LoginActivity.TvQrStateMachine.ACT_FAIL, unknown.action);
        assertTrue("应包含未知业务码: " + unknown.status, unknown.status.contains("9999"));
        assertEquals(LoginActivity.TvQrStateMachine.STATE_ERROR, m.state());
        assertFalse(m.isPollActive());
    }

    @Test
    public void nullPollResultCountsAsNetworkErrorNotSuccess() {
        LoginActivity.TvQrStateMachine m = machine();
        loadValidQr(m, 1000L);
        LoginActivity.TvQrStateMachine.Step s = m.onPollResult(null, 4000L);
        assertEquals(LoginActivity.TvQrStateMachine.ACT_POLL, s.action);
        assertEquals(1, m.netErrors());
        assertEquals(LoginActivity.TvQrStateMachine.STATE_WAITING, m.state());
    }

    @Test
    public void storageFailureBecomesRetryableError() {
        LoginActivity.TvQrStateMachine m = machine();
        loadValidQr(m, 1000L);
        LoginActivity.TvQrStateMachine.Step s = m.onStorageFailed("TV 凭据保存失败，请刷新重试");
        assertEquals(LoginActivity.TvQrStateMachine.ACT_FAIL, s.action);
        assertEquals("TV 凭据保存失败，请刷新重试", s.status);
        assertEquals(LoginActivity.TvQrStateMachine.STATE_ERROR, m.state());
        assertNull(m.authCode());
        assertFalse(m.isPollActive());

        LoginActivity.TvQrStateMachine.Step fallback = m.onStorageFailed("");
        assertTrue("空消息应有默认失败提示: " + fallback.status,
                fallback.status.contains("保存失败"));
    }

    @Test
    public void cancelInvalidatesLateCallbacks() {
        LoginActivity.TvQrStateMachine m = machine();
        loadValidQr(m, 1000L);
        assertTrue(m.isPollActive());
        m.cancel();
        assertEquals(LoginActivity.TvQrStateMachine.STATE_IDLE, m.state());
        assertFalse(m.isPollActive());
        assertNull(m.authCode());
        assertEquals(0L, m.remainingMs(2000L));

        // 取消后到达的轮询成功/失败/过期回调均必须被丢弃
        assertEquals(LoginActivity.TvQrStateMachine.ACT_NONE,
                m.onPollResult(pollSuccess("ACCESS_KEY_PLACEHOLDER"), 4000L).action);
        assertEquals(LoginActivity.TvQrStateMachine.ACT_NONE,
                m.onPollError("offline", 4000L).action);
        assertEquals(LoginActivity.TvQrStateMachine.ACT_NONE,
                m.checkExpiry(1000L + EXPIRE_MS + 1L).action);
        assertEquals(LoginActivity.TvQrStateMachine.STATE_IDLE, m.state());
        assertEquals(0, m.autoRefreshes());
    }

    @Test
    public void formatDurationBoundaries() {
        assertEquals("00:00", LoginActivity.TvQrStateMachine.formatDuration(0L));
        assertEquals("00:00", LoginActivity.TvQrStateMachine.formatDuration(-500L));
        assertEquals("00:01", LoginActivity.TvQrStateMachine.formatDuration(1000L));
        assertEquals("00:59", LoginActivity.TvQrStateMachine.formatDuration(59999L));
        assertEquals("01:00", LoginActivity.TvQrStateMachine.formatDuration(60000L));
        assertEquals("01:01", LoginActivity.TvQrStateMachine.formatDuration(61000L));
        assertEquals("06:00", LoginActivity.TvQrStateMachine.formatDuration(360000L));
    }
}
