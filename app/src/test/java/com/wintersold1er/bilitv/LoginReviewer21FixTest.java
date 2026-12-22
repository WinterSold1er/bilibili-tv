package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * reviewer-21 残留缺陷整改回归：A TvSmsClient 首发 retried=false 不预消费
 * 重试预算；B TvAuthStore.deviceMemory MiB 口径；C sendSmsCode 换号先
 * reset 再查冷却；D TvAuthClient postSignedForm/encodeFormBody 与
 * signParams 对 null 的过滤口径一致。网络路径不可在 JVM 直测，A/C/D
 * 的接线以源码切片断言 + 可抽纯逻辑断言双重锁定。
 */
public class LoginReviewer21FixTest {

    private static String readSource(String fileName) throws Exception {
        File dir = new File(System.getProperty("user.dir"));
        for (int depth = 0; depth < 10 && dir != null; depth++, dir = dir.getParentFile()) {
            File candidate = new File(dir,
                    "app/src/main/java/com/wintersold1er/bilitv/" + fileName);
            if (candidate.isFile()) {
                return new String(Files.readAllBytes(candidate.toPath()),
                        StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError(fileName + " not found from " + System.getProperty("user.dir"));
    }

    private static String slice(String source, String start, String end) {
        int s = source.indexOf(start);
        assertTrue("missing marker: " + start, s >= 0);
        int e = end == null ? source.length() : source.indexOf(end, s);
        assertTrue("missing end marker after " + start + ": " + end, e > s);
        return source.substring(s, e);
    }

    // ---------------------------------------------------------------- A

    @Test
    public void loginWithCodeFirstAttemptIsNotRetried() throws Exception {
        String src = readSource("TvSmsClient.java");
        String login = slice(src, "public static void loginWithCode(",
                "private static void loginWithCodeAttempt(");
        // 公开入口只做首发：唯一 attempt 调用必须传 false，绝不直接 doLogin。
        assertTrue("首发必须走 loginWithCodeAttempt(..., false)",
                login.contains("loginWithCodeAttempt(phone, telEncrypt, code, captchaKey, did16,"));
        assertTrue(login.contains("cb, false);"));
        assertFalse("公开入口不得直接 doLogin（会绕过首发/重试拆分）",
                login.contains("doLogin("));
        assertFalse("公开入口不得预消费重试预算（true）", login.contains(", true)"));
    }

    @Test
    public void emptyTelEncryptBranchUsesPassedRetriedFlag() throws Exception {
        String src = readSource("TvSmsClient.java");
        String attempt = slice(src, "private static void loginWithCodeAttempt(",
                "private static void doLogin(");
        // 非空与空分支都把传入的 retried 原样透传给 doLogin：首发 false、
        // 重试 true，空分支不再硬编码 true。
        assertEquals(2, countOccurrences(attempt, "cb, retried)"));
        // 唯一的 cb, true 只能是加密失败重试的 attempt 调用，doLogin 不得硬编码 true。
        assertEquals(1, countOccurrences(attempt, "cb, true)"));
        // 加密失败（请求未发）在未重试时失效缓存并以 true 重取 key 重加密。
        int invalidate = attempt.indexOf("TvAccountClient.invalidateKeyCache()");
        int retry = attempt.indexOf("loginWithCodeAttempt(phone, null");
        assertTrue("加密失败重试必须先失效 key 缓存", invalidate >= 0 && invalidate < retry);
        assertTrue(attempt.substring(retry).contains("cb, true)"));
        assertTrue(attempt.contains("if (!retried)"));
    }

    @Test
    public void doLoginRetryGoesThroughAttemptWithTrueAndNullParseNeverRetries()
            throws Exception {
        String src = readSource("TvSmsClient.java");
        String doLogin = slice(src, "private static void doLogin(",
                "private static String safeMsg(");
        // 重试只经 attempt(..., true) 重走 fetchKey 分支，不得调公开入口重置预算。
        assertTrue(doLogin.contains("r != null && PassportCrypto.shouldRetryResponse(r.code, retried)"));
        assertTrue(doLogin.contains("loginWithCodeAttempt(phone, null"));
        assertTrue(doLogin.substring(doLogin.indexOf("loginWithCodeAttempt(phone, null"))
                .contains("cb, true)"));
        assertFalse(doLogin.contains("loginWithCode(phone, null"));
        // 纯逻辑：r != null 守卫之外，shouldRetryResponse 本身也只允许首次。
        assertTrue(PassportCrypto.shouldRetryResponse(-3, false));
        assertTrue(PassportCrypto.shouldRetryResponse(-400, false));
        assertFalse(PassportCrypto.shouldRetryResponse(-3, true));
        assertFalse(PassportCrypto.shouldRetryResponse(-400, true));
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        int from = 0;
        while ((from = text.indexOf(needle, from)) >= 0) {
            count++;
            from += needle.length();
        }
        return count;
    }

    // ---------------------------------------------------------------- B

    @Test
    public void deviceMemoryConvertsBytesToMiB() {
        assertEquals("4096", TvAuthStore.memoryMiB(4096L * 1048576L));
        assertEquals("1", TvAuthStore.memoryMiB(1048576L));
        assertEquals("8", TvAuthStore.memoryMiB(8L * 1048576L + 123L)); // 向下取整
        assertEquals("0", TvAuthStore.memoryMiB(1048575L)); // 不足 1 MiB
        assertEquals("0", TvAuthStore.memoryMiB(0L));
        assertEquals("0", TvAuthStore.memoryMiB(-1L));
    }

    @Test
    public void deviceMemoryReturnsZeroWhenUnavailable() {
        // JVM 单测无 Context（sAppContext == null）：异常/取不到返回 "0"，
        // 与 MemUtil.getMemoryInfo catch 返回 0 对齐。
        assertEquals("0", TvAuthStore.deviceMemory());
    }

    // ---------------------------------------------------------------- C

    @Test
    public void sendSmsCodeResetsOnPhoneChangeBeforeCooldownCheck() throws Exception {
        String src = readSource("LoginActivity.java");
        String send = slice(src, "private void sendSmsCode()",
                "private void loginWithSms()");
        int phoneCheck = send.indexOf("busyState.smsPhoneMatches(phone)");
        int gateCheck = send.indexOf("smsGate.canSend(System.currentTimeMillis())");
        assertTrue("换号判断必须在冷却判断之前", phoneCheck >= 0 && phoneCheck < gateCheck);
        String beforeGate = send.substring(0, gateCheck);
        assertTrue("换号必须复位 busyState", beforeGate.contains("busyState.reset();"));
        assertTrue("换号必须复位 smsGate 冷却", beforeGate.contains("smsGate.reset();"));
    }

    @Test
    public void phoneChangeGuardLetsNewPhoneSendWhileSamePhoneStaysCooling() {
        // 复现 sendSmsCode 入口守卫的纯逻辑组合：旧号发码后换新号 →
        // reset 后 gate 立即可发；同号不 reset，仍受 60s 冷却。
        LoginBusyState st = new LoginBusyState();
        SmsResendGate gate = new SmsResendGate(PassportCrypto.RESEND_INTERVAL_MS);
        int gen = st.beginSms();
        assertTrue(st.recordSmsSession(gen, "CK-OLD", "13800138000", null));
        gate.recordSent(10_000L);
        // 换号：守卫触发 reset
        if (!st.smsPhoneMatches("13900139000")) {
            st.reset();
            gate.reset();
        }
        assertNull(st.smsPhone());
        assertTrue(gate.canSend(10_001L));
        // 同号重发：守卫不触发，冷却仍在
        LoginBusyState st2 = new LoginBusyState();
        SmsResendGate gate2 = new SmsResendGate(PassportCrypto.RESEND_INTERVAL_MS);
        int gen2 = st2.beginSms();
        assertTrue(st2.recordSmsSession(gen2, "CK-1", "13800138000", null));
        gate2.recordSent(10_000L);
        if (!st2.smsPhoneMatches("13800138000")) {
            st2.reset();
            gate2.reset();
        }
        assertEquals("13800138000", st2.smsPhone());
        assertFalse(gate2.canSend(10_001L));
        assertTrue(gate2.canSend(10_000L + 60_000L));
    }

    // ---------------------------------------------------------------- D

    @Test
    public void encodeFormBodySkipsNullValuesAndKeysSorted() {
        Map<String, String> withNull = new LinkedHashMap<>();
        withNull.put("b", "x y");
        withNull.put("a", null);
        withNull.put(null, "ignored");
        withNull.put("c", "1");
        Map<String, String> without = new LinkedHashMap<>();
        without.put("b", "x y");
        without.put("c", "1");
        assertEquals("b=x%20y&c=1", TvAuthClient.encodeFormBody(withNull));
        assertEquals(TvAuthClient.encodeFormBody(without),
                TvAuthClient.encodeFormBody(withNull));
    }

    @Test
    public void formBodyAndSignParamsShareSameNullFilteredSet() {
        // 签名 = md5(body + appsec)：若 body 与签名过滤集一致，
        // 用 encodeFormBody 拼出的串直接复现 signParams 结果。
        Map<String, String> withNull = new LinkedHashMap<>();
        withNull.put("b", "1");
        withNull.put("a", "x*y");
        withNull.put("drop", null);
        withNull.put(null, "drop");
        assertEquals(TvAuthClient.md5Hex(TvAuthClient.encodeFormBody(withNull) + "sec"),
                TvAuthClient.signParams(withNull, "sec"));
        Map<String, String> without = new LinkedHashMap<>();
        without.put("b", "1");
        without.put("a", "x*y");
        assertEquals(TvAuthClient.signParams(without, "sec"),
                TvAuthClient.signParams(withNull, "sec"));
    }

    @Test
    public void postSignedFormUsesEncodeFormBody() throws Exception {
        String src = readSource("TvAuthClient.java");
        String post = slice(src, "private static void postSignedForm(",
                "static String encodeFormBody(");
        assertTrue("postSignedForm 必须用统一过滤的 encodeFormBody 组 body",
                post.contains("encodeFormBody(params)"));
        assertFalse("postSignedForm 不得自行拼 body（会与签名口径漂移）",
                post.contains("rfc3986Encode(e.getValue())"));
    }
}
