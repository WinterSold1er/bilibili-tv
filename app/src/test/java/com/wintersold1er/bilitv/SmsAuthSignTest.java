package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 纯逻辑单元测试（JVM）：短信登录签名 + sms/send 与 login/sms 响应解析。
 * 不触碰 Android API / 网络 / SharedPreferences。
 *
 * 签名期望值由独立实现（Python hashlib.md5）按同一协议规则离线计算，
 * 测试常量全部使用占位假值（TESTBUVID/TESTCAPKEY/假 appsec），不含任何
 * 真实手机号、验证码或凭据。
 */
public class SmsAuthSignTest {

    private static final String FAKE_APPSEC = "test-appsec";

    // ---------------------------------------------------------------- MD5 基础向量

    @Test
    public void md5HexKnownVector() {
        // 经典公开测试向量，校验 MD5 实现与十六进制小写输出
        assertEquals("900150983cd24fb0d6963f7d28e17f72", SmsAuthClient.md5Hex("abc"));
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", SmsAuthClient.md5Hex(""));
    }

    // ---------------------------------------------------------------- 签名字典序规则

    @Test
    public void signParamsSortedRawConcatWithAppsec() {
        // 登录参数集（字典序）：期望串由独立实现离线计算
        Map<String, String> params = loginParams();
        String sign = SmsAuthClient.signParams(params, FAKE_APPSEC);
        assertEquals("a2f77b441df7bc4d78d5ed698e3e781d", sign);
    }

    @Test
    public void signParamsInsertionOrderIndependent() {
        // 故意乱序插入（LinkedHashMap）：结果必须与字典序实现一致
        Map<String, String> shuffled = new LinkedHashMap<>();
        shuffled.put("ts", "1700000000");
        shuffled.put("appkey", "1d8b6e7d45233436");
        shuffled.put("actionKey", "appkey");
        shuffled.put("cid", "86");
        shuffled.put("device", "phone");
        shuffled.put("buvid", "TESTBUVID");
        shuffled.put("platform", "android");
        shuffled.put("build", "7750300");
        shuffled.put("code", "123456");
        shuffled.put("mobi_app", "android");
        shuffled.put("channel", "bili");
        shuffled.put("tel", "13800000000");
        shuffled.put("captcha_key", "TESTCAPKEY");
        assertEquals(SmsAuthClient.signParams(loginParams(), FAKE_APPSEC),
                SmsAuthClient.signParams(shuffled, FAKE_APPSEC));
    }

    @Test
    public void signParamsValuesStayRawNoPercentEncoding() {
        // 实证协议：值不做 percent-encode（空格/=号原样参与签名）
        Map<String, String> p = new LinkedHashMap<>();
        p.put("c", "");
        p.put("b", "a b");
        p.put("a", "x=y");
        assertEquals("0ef050616bd4997addb798e7e26bf4d9",
                SmsAuthClient.signParams(p, "sec"));
    }

    @Test
    public void signParamsSendParamSetVector() {
        // 发送验证码参数集（with 变体：appkey 参与排序签名）
        Map<String, String> p = new LinkedHashMap<>();
        p.put("ts", "1700000001");
        p.put("tel", "13800000000");
        p.put("source", "main-app");
        p.put("platform", "android");
        p.put("mobi_app", "android");
        p.put("cid", "86");
        p.put("build", "7750300");
        p.put("appkey", "1d8b6e7d45233436");
        assertEquals("d3baaddad8404fbb72d98bd77693d1ae",
                SmsAuthClient.signParams(p, FAKE_APPSEC));
    }

    @Test
    public void signParamsSkipsNullValues() {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("a", "1");
        p.put("b", null); // null 值不参与
        assertEquals(SmsAuthClient.signParams(singleton("a", "1"), FAKE_APPSEC),
                SmsAuthClient.signParams(p, FAKE_APPSEC));
    }

    @Test
    public void signParamsRejectsEmpty() {
        try {
            SmsAuthClient.signParams(new LinkedHashMap<String, String>(), FAKE_APPSEC);
            fail("空参数应抛 IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // ok
        }
        try {
            Map<String, String> allNull = new LinkedHashMap<>();
            allNull.put("a", null);
            SmsAuthClient.signParams(allNull, FAKE_APPSEC);
            fail("全 null 值参数应抛 IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // ok
        }
    }

    private static Map<String, String> singleton(String k, String v) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put(k, v);
        return m;
    }

    private static Map<String, String> loginParams() {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("actionKey", "appkey");
        p.put("appkey", "1d8b6e7d45233436");
        p.put("build", "7750300");
        p.put("buvid", "TESTBUVID");
        p.put("captcha_key", "TESTCAPKEY");
        p.put("channel", "bili");
        p.put("cid", "86");
        p.put("code", "123456");
        p.put("device", "phone");
        p.put("mobi_app", "android");
        p.put("platform", "android");
        p.put("tel", "13800000000");
        p.put("ts", "1700000000");
        return p;
    }

    // ---------------------------------------------------------------- sms/send 响应解析

    @Test
    public void parseSendResultSuccessExtractsCaptchaKey() {
        String json = "{\"code\":0,\"message\":\"0\",\"ttl\":1,\"data\":"
                + "{\"is_new\":false,\"captcha_key\":\"TESTCAPKEY\","
                + "\"recaptcha_url\":\"\",\"actual_channel\":\"sms\"}}";
        SmsAuthClient.SmsSendResult r = SmsAuthClient.parseSendResult(json);
        assertNotNull(r);
        assertEquals(0, r.code);
        assertEquals("TESTCAPKEY", r.captchaKey);
        assertEquals("sms", r.actualChannel);
        assertTrue(r.isSuccess());
        assertNull(SmsAuthClient.sendFailureReason(r));
    }

    @Test
    public void parseSendResultRecaptchaTriggered() {
        // 极验触发：data 带 recaptcha_url，必须给出明确中文原因而非静默
        String json = "{\"code\":-105,\"message\":\"risk\","
                + "\"data\":{\"captcha_key\":\"\",\"recaptcha_url\":\"https://gcaptcha.example/x\"}}";
        SmsAuthClient.SmsSendResult r = SmsAuthClient.parseSendResult(json);
        assertNotNull(r);
        assertFalse(r.isSuccess());
        String reason = SmsAuthClient.sendFailureReason(r);
        assertNotNull(reason);
        assertTrue(reason.contains("人机验证"));
    }

    @Test
    public void parseSendResultRateLimitCodes() {
        String json105 = "{\"code\":-105,\"message\":\"frequent\"}";
        String json86203 = "{\"code\":86203,\"message\":\"sms limit\"}";
        for (String json : new String[]{json105, json86203}) {
            SmsAuthClient.SmsSendResult r = SmsAuthClient.parseSendResult(json);
            assertNotNull(r);
            String reason = SmsAuthClient.sendFailureReason(r);
            assertNotNull(reason);
            assertTrue("限频原因应明确：got " + reason, reason.contains("频繁"));
        }
    }

    @Test
    public void parseSendResultZeroCodeWithoutCaptchaKeyIsFailure() {
        String json = "{\"code\":0,\"message\":\"0\",\"data\":{\"captcha_key\":\"\"}}";
        SmsAuthClient.SmsSendResult r = SmsAuthClient.parseSendResult(json);
        assertNotNull(r);
        assertFalse(r.isSuccess());
        String reason = SmsAuthClient.sendFailureReason(r);
        assertNotNull(reason);
        assertTrue(reason.contains("captcha_key"));
    }

    @Test
    public void parseSendResultMalformedJsonReturnsNull() {
        assertNull(SmsAuthClient.parseSendResult(null));
        assertNull(SmsAuthClient.parseSendResult(""));
        assertNull(SmsAuthClient.parseSendResult("not json"));
        assertNull(SmsAuthClient.parseSendResult("[1,2,3]")); // 非对象
        String reason = SmsAuthClient.sendFailureReason(null);
        assertNotNull(reason); // null 结果必须有明确失败原因，不得静默
    }

    // ---------------------------------------------------------------- login/sms 响应解析

    @Test
    public void parseLoginResultAssemblesCookieString() {
        String json = "{\"code\":0,\"message\":\"0\",\"ttl\":1,\"data\":{"
                + "\"cookie_info\":{\"cookies\":["
                + "{\"name\":\"bili_jct\",\"value\":\"JCTVAL\",\"http_only\":false},"
                + "{\"name\":\"SESSDATA\",\"value\":\"SESSVAL\"},"
                + "{\"name\":\"DedeUserID\",\"value\":\"12345678\"},"
                + "{\"name\":\"buvid3\",\"value\":\"BUVID3VAL\"}]}}}";
        SmsAuthClient.SmsLoginResult r = SmsAuthClient.parseLoginResult(json);
        assertNotNull(r);
        assertTrue(r.isSuccess());
        // 保持响应顺序，"; " 分隔
        assertEquals("bili_jct=JCTVAL; SESSDATA=SESSVAL; DedeUserID=12345678; buvid3=BUVID3VAL",
                r.cookie);
        assertNull(SmsAuthClient.loginFailureReason(r));
    }

    @Test
    public void parseLoginResultRejectsMissingSessdata() {
        String json = "{\"code\":0,\"data\":{\"cookie_info\":{\"cookies\":["
                + "{\"name\":\"bili_jct\",\"value\":\"J\"},"
                + "{\"name\":\"DedeUserID\",\"value\":\"1\"}]}}}";
        SmsAuthClient.SmsLoginResult r = SmsAuthClient.parseLoginResult(json);
        assertNotNull(r);
        assertFalse(r.isSuccess());
        assertNull(r.cookie);
        assertEquals(SmsAuthClient.LOGIN_ERR_INCOMPLETE_CREDENTIALS, r.failKind);
        String reason = SmsAuthClient.loginFailureReason(r);
        assertNotNull(reason);
        assertTrue(reason.contains("SESSDATA"));
    }

    @Test
    public void parseLoginResultRejectsMissingCookieInfo() {
        // code=0 但无 cookie_info.cookies：不得伪造成功
        String json = "{\"code\":0,\"message\":\"0\",\"data\":{\"status\":1}}";
        SmsAuthClient.SmsLoginResult r = SmsAuthClient.parseLoginResult(json);
        assertNotNull(r);
        assertFalse(r.isSuccess());
        assertEquals(SmsAuthClient.LOGIN_ERR_INCOMPLETE_CREDENTIALS, r.failKind);
        assertNotNull(SmsAuthClient.loginFailureReason(r));
    }

    @Test
    public void parseLoginResultErrorCodesPassThrough() {
        // 缺 captcha_key → -400（报告实证）
        String json = "{\"code\":-400,\"message\":\"请求错误\"}";
        SmsAuthClient.SmsLoginResult r = SmsAuthClient.parseLoginResult(json);
        assertNotNull(r);
        assertFalse(r.isSuccess());
        String reason = SmsAuthClient.loginFailureReason(r);
        assertNotNull(reason);
        assertTrue(reason.contains("-400") || reason.contains("验证码"));
        // 限频码
        String json2 = "{\"code\":-105,\"message\":\"frequent\"}";
        SmsAuthClient.SmsLoginResult r2 = SmsAuthClient.parseLoginResult(json2);
        assertNotNull(SmsAuthClient.loginFailureReason(r2));
        assertTrue(SmsAuthClient.loginFailureReason(r2).contains("频繁"));
    }

    @Test
    public void parseLoginResultMalformedReturnsNull() {
        assertNull(SmsAuthClient.parseLoginResult(null));
        assertNull(SmsAuthClient.parseLoginResult(""));
        assertNull(SmsAuthClient.parseLoginResult("garbage"));
        assertNotNull(SmsAuthClient.loginFailureReason(null));
    }

    @Test
    public void parseLoginResultSkipsMalformedCookieEntries() {
        // cookies 数组内畸形项（缺 name/value）跳过，不影响有效凭据组装
        String json = "{\"code\":0,\"data\":{\"cookie_info\":{\"cookies\":["
                + "{\"name\":\"\",\"value\":\"x\"},"
                + "{\"name\":\"SESSDATA\",\"value\":\"\"},"
                + "null,"
                + "{\"name\":\"SESSDATA\",\"value\":\"S\"},"
                + "{\"name\":\"bili_jct\",\"value\":\"J\"},"
                + "{\"name\":\"DedeUserID\",\"value\":\"9\"}]}}}";
        SmsAuthClient.SmsLoginResult r = SmsAuthClient.parseLoginResult(json);
        assertNotNull(r);
        assertTrue(r.isSuccess());
        assertEquals("SESSDATA=S; bili_jct=J; DedeUserID=9", r.cookie);
    }
}