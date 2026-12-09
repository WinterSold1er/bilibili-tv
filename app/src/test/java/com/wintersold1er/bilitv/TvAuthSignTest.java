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
 * 纯逻辑单元测试（JVM）：TV 扫码登录签名 + auth_code/poll 响应解析 + local_id 格式。
 * 不触碰 Android API / 网络 / SharedPreferences。
 *
 * 签名期望值由独立实现（Python hashlib.md5 + urllib.parse.urlencode，
 * 与探测报告 tv-login-probe 的最小复现脚本同构）按同一协议规则离线计算；
 * 测试常量全部使用占位假值（XXTESTLOCAL.../test-appsec/ACCESS_KEY_PLACEHOLDER），
 * 不含任何真实凭据。协议依据：replica-audit12/tv-login-probe/REPORT.md §2/§3。
 */
public class TvAuthSignTest {

    private static final String FAKE_APPSEC = "test-appsec";
    private static final String TV_APPKEY = "4409e2ce8ffd12b8";

    // ---------------------------------------------------------------- MD5 基础向量

    @Test
    public void md5HexKnownVector() {
        // 经典公开测试向量，校验 MD5 实现与十六进制小写输出
        assertEquals("900150983cd24fb0d6963f7d28e17f72", TvAuthClient.md5Hex("abc"));
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", TvAuthClient.md5Hex(""));
    }

    // ---------------------------------------------------------------- 签名字典序 + URL 编码规则

    @Test
    public void signParamsTvAuthCodeSet() {
        // 申请二维码参数集（探测最小集 local_id/ts/appkey）：期望值由 python
        // urllib.parse.urlencode(sorted(...)) + md5(+appsec) 独立离线计算
        Map<String, String> p = new LinkedHashMap<>();
        p.put("ts", "1700000000000");
        p.put("appkey", TV_APPKEY);
        p.put("local_id", "XXTESTLOCAL00000000000000000000AA");
        assertEquals("11405c10acf42dbe0f6cb120a8f0ea43",
                TvAuthClient.signParams(p, FAKE_APPSEC));
    }

    @Test
    public void signParamsTvPollSet() {
        // 轮询参数集（同签名参数 + auth_code）：期望值同上独立计算
        Map<String, String> p = new LinkedHashMap<>();
        p.put("ts", "1700000000000");
        p.put("appkey", TV_APPKEY);
        p.put("local_id", "XXTESTLOCAL00000000000000000000AA");
        p.put("auth_code", "a1b2c3d4e5f60718293a4b5c6d7e8f90");
        assertEquals("a90b7786a5ec631a649ecba405d00997",
                TvAuthClient.signParams(p, FAKE_APPSEC));
    }

    @Test
    public void signParamsInsertionOrderIndependent() {
        // 故意乱序插入（LinkedHashMap）：结果必须与字典序实现一致
        Map<String, String> ordered = new LinkedHashMap<>();
        ordered.put("appkey", TV_APPKEY);
        ordered.put("local_id", "XXTESTLOCAL00000000000000000000AA");
        ordered.put("ts", "1700000000000");
        Map<String, String> shuffled = new LinkedHashMap<>();
        shuffled.put("ts", "1700000000000");
        shuffled.put("local_id", "XXTESTLOCAL00000000000000000000AA");
        shuffled.put("appkey", TV_APPKEY);
        assertEquals(TvAuthClient.signParams(ordered, FAKE_APPSEC),
                TvAuthClient.signParams(shuffled, FAKE_APPSEC));
    }

    @Test
    public void signParamsUrlEncodesValues() {
        // 探测脚本用 urllib.parse.urlencode（quote_plus：空格 → '+'）：
        // 期望串 a=x+y&b=1 + "sec" 的 md5 由 python 独立计算
        Map<String, String> p = new LinkedHashMap<>();
        p.put("b", "1");
        p.put("a", "x y");
        assertEquals("0c13fefb09ea8209bd91580cd2dc7d43",
                TvAuthClient.signParams(p, "sec"));
    }

    @Test
    public void signParamsSkipsNullValues() {
        Map<String, String> withNull = new LinkedHashMap<>();
        withNull.put("a", "1");
        withNull.put("b", null); // null 值不参与
        Map<String, String> without = new LinkedHashMap<>();
        without.put("a", "1");
        assertEquals(TvAuthClient.signParams(without, FAKE_APPSEC),
                TvAuthClient.signParams(withNull, FAKE_APPSEC));
    }

    @Test
    public void signParamsRejectsEmpty() {
        try {
            TvAuthClient.signParams(new LinkedHashMap<String, String>(), FAKE_APPSEC);
            fail("空参数应抛 IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // ok
        }
        try {
            Map<String, String> allNull = new LinkedHashMap<>();
            allNull.put("a", null);
            TvAuthClient.signParams(allNull, FAKE_APPSEC);
            fail("全 null 值参数应抛 IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // ok
        }
    }

    // ---------------------------------------------------------------- local_id 生成

    @Test
    public void generateLocalIdFormat() {
        // 探测实证公式：XX + md5 大写 hex 的 [2]/[12]/[22] 位 + 全量 32 hex（共 37 位）
        for (int i = 0; i < 5; i++) {
            String id = TvAuthClient.generateLocalId();
            assertNotNull(id);
            assertTrue("local_id 应以 XX 开头: " + id, id.startsWith("XX"));
            assertEquals("local_id 长度应为 37: " + id, 37, id.length());
            assertTrue("XX 后应为 35 位大写 hex: " + id,
                    id.substring(2).matches("[0-9A-F]{35}"));
        }
    }

    @Test
    public void generateLocalIdNotConstant() {
        // 随机性：两次生成不应相同（持久化稳定性由 TvAuthStore.localId 保证）
        assertFalse(TvAuthClient.generateLocalId().equals(TvAuthClient.generateLocalId()));
    }

    // ---------------------------------------------------------------- auth_code 响应解析

    @Test
    public void parseAuthCodeResultSuccess() {
        // 报告 §2 实测响应结构
        String json = "{\"code\":0,\"message\":\"OK\",\"ttl\":1,\"data\":{"
                + "\"auth_code\":\"a1b2c3d4e5f60718293a4b5c6d7e8f90\","
                + "\"url\":\"https://passport.bilibili.com/x/passport-tv-login/"
                + "h5/qrcode/auth?auth_code=a1b2c3d4e5f60718293a4b5c6d7e8f90\"}}";
        TvAuthClient.TvQrCode r = TvAuthClient.parseAuthCodeResult(json);
        assertNotNull(r);
        assertEquals(0, r.code);
        assertEquals("a1b2c3d4e5f60718293a4b5c6d7e8f90", r.authCode);
        assertTrue(r.url.startsWith("https://passport.bilibili.com/"));
        assertTrue(r.isSuccess());
        assertNull(TvAuthClient.authCodeFailureReason(r));
    }

    @Test
    public void parseAuthCodeResultSignErrorIsExplicitFailure() {
        // 服务端校验签名：错 sign → -3（报告 §3），必须给出明确原因
        TvAuthClient.TvQrCode r = TvAuthClient.parseAuthCodeResult(
                "{\"code\":-3,\"message\":\"签名错误\"}");
        assertNotNull(r);
        assertFalse(r.isSuccess());
        String reason = TvAuthClient.authCodeFailureReason(r);
        assertNotNull(reason);
        assertTrue("签名错误原因应明确 -3: " + reason, reason.contains("-3"));
    }

    @Test
    public void parseAuthCodeResultZeroWithoutAuthCodeIsFailure() {
        // code=0 但缺 auth_code/url：不得伪造成功
        TvAuthClient.TvQrCode r = TvAuthClient.parseAuthCodeResult(
                "{\"code\":0,\"data\":{\"url\":\"https://x\"}}");
        assertNotNull(r);
        assertFalse(r.isSuccess());
        String reason = TvAuthClient.authCodeFailureReason(r);
        assertNotNull(reason);
        assertTrue(reason.contains("auth_code"));
    }

    @Test
    public void parseAuthCodeResultBadParamIsFailure() {
        // 缺 local_id → -400（报告 §2 消融实测）
        TvAuthClient.TvQrCode r = TvAuthClient.parseAuthCodeResult(
                "{\"code\":-400,\"message\":\"请求错误\"}");
        String reason = TvAuthClient.authCodeFailureReason(r);
        assertNotNull(reason);
        assertTrue(reason.contains("-400"));
    }

    @Test
    public void parseAuthCodeResultMalformedReturnsNull() {
        assertNull(TvAuthClient.parseAuthCodeResult(null));
        assertNull(TvAuthClient.parseAuthCodeResult(""));
        assertNull(TvAuthClient.parseAuthCodeResult("not json"));
        assertNull(TvAuthClient.parseAuthCodeResult("[1,2]")); // 非对象
        // null 结果必须有明确失败原因，不得静默
        assertNotNull(TvAuthClient.authCodeFailureReason(null));
    }

    // ---------------------------------------------------------------- poll 响应解析 + 状态机判定

    @Test
    public void parsePollResultNotScannedKeepsPolling() {
        TvAuthClient.TvPollResult r = TvAuthClient.parsePollResult(
                "{\"code\":86039,\"message\":\"二维码尚未验证\"}");
        assertNotNull(r);
        assertEquals(TvAuthClient.POLL_NOT_SCANNED, r.code);
        // 86039 非终态失败：状态机继续轮询
        assertNull(TvAuthClient.pollTerminalFailure(r));
    }

    @Test
    public void parsePollResultExpiredIsRecoverable() {
        TvAuthClient.TvPollResult r = TvAuthClient.parsePollResult(
                "{\"code\":86038,\"message\":\"二维码已失效\"}");
        assertNotNull(r);
        assertEquals(TvAuthClient.POLL_EXPIRED, r.code);
        // 86038 由调用方状态机重取二维码，不属于网络层终态失败
        assertNull(TvAuthClient.pollTerminalFailure(r));
    }

    @Test
    public void parsePollResultSuccessExtractsAccessToken() {
        // 报告 §2：成功 data 含 access_token/refresh_token/expires_in/mid
        String json = "{\"code\":0,\"message\":\"0\",\"data\":{"
                + "\"access_token\":\"ACCESS_KEY_PLACEHOLDER\","
                + "\"refresh_token\":\"REFRESH_TOKEN_PLACEHOLDER\","
                + "\"expires_in\":2592000,\"mid\":12345,\"is_new\":false}}";
        TvAuthClient.TvPollResult r = TvAuthClient.parsePollResult(json);
        assertNotNull(r);
        assertEquals(0, r.code);
        assertEquals("ACCESS_KEY_PLACEHOLDER", r.accessToken);
        assertEquals("REFRESH_TOKEN_PLACEHOLDER", r.refreshToken);
        assertEquals(2592000L, r.expiresIn);
        assertEquals(12345L, r.mid);
        assertNull(TvAuthClient.pollTerminalFailure(r));
    }

    @Test
    public void parsePollResultZeroWithoutAccessTokenIsFailure() {
        // code=0 但缺 access_token：不得伪造登录成功
        TvAuthClient.TvPollResult r = TvAuthClient.parsePollResult(
                "{\"code\":0,\"data\":{\"is_new\":false}}");
        String reason = TvAuthClient.pollTerminalFailure(r);
        assertNotNull(reason);
        assertTrue(reason.contains("access_key"));
    }

    @Test
    public void parsePollResultSignErrorIsTerminalFailure() {
        TvAuthClient.TvPollResult r = TvAuthClient.parsePollResult(
                "{\"code\":-3,\"message\":\"签名错误\"}");
        String reason = TvAuthClient.pollTerminalFailure(r);
        assertNotNull(reason);
        assertTrue(reason.contains("-3"));
    }

    @Test
    public void parsePollResultMalformedReturnsNull() {
        assertNull(TvAuthClient.parsePollResult(null));
        assertNull(TvAuthClient.parsePollResult(""));
        assertNull(TvAuthClient.parsePollResult("garbage"));
        // null 结果必须有明确失败原因，不得静默
        String reason = TvAuthClient.pollTerminalFailure(null);
        assertNotNull(reason);
        assertTrue(reason.contains("解析失败"));
    }
}