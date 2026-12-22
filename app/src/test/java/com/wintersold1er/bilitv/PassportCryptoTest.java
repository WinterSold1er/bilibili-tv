package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;

/**
 * PassportCrypto 纯逻辑单测：RSA hash+明文拼接（用测试密钥对解密验证）、
 * /key 与 AccessToken 解析、参数构造、错误映射、手机号/验证码校验、
 * TvAccountClient 公钥缓存 TTL。占位假值，无真实凭据。
 */
public class PassportCryptoTest {

    private static String testPem(KeyPair kp) throws Exception {
        return "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(
                        kp.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----";
    }

    private static String rsaDecrypt(String base64, PrivateKey priv) throws Exception {
        javax.crypto.Cipher c =
                javax.crypto.Cipher.getInstance("RSA/ECB/PKCS1PADDING");
        c.init(javax.crypto.Cipher.DECRYPT_MODE, priv);
        return new String(c.doFinal(Base64.getDecoder().decode(base64)),
                StandardCharsets.UTF_8);
    }

    @Test
    public void encryptPasswordUsesHashPlusPlaintext() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(1024);
        KeyPair kp = g.generateKeyPair();
        PassportCrypto.AuthKey key = new PassportCrypto.AuthKey();
        key.hash = "HASHPREFIX";
        key.key = testPem(kp);
        String enc = PassportCrypto.encryptPassword(key, "secret123");
        assertNotNull(enc);
        // 解密后必须是 hash + 明文（官方 AuthKey 拼接顺序），而非仅明文
        assertEquals("HASHPREFIXsecret123", rsaDecrypt(enc, kp.getPrivate()));
    }

    @Test
    public void encryptIdentifierUsesSameHashPrefix() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(1024);
        KeyPair kp = g.generateKeyPair();
        PassportCrypto.AuthKey key = new PassportCrypto.AuthKey();
        key.hash = "H";
        key.key = testPem(kp);
        assertEquals("H13800138000",
                rsaDecrypt(PassportCrypto.encryptIdentifier(key, "13800138000"),
                        kp.getPrivate()));
    }

    @Test
    public void stripPemRemovesHeadersAndNewlines() {
        String pem = "-----BEGIN PUBLIC KEY-----\nAAA\nBBB\n-----END PUBLIC KEY-----\n";
        assertEquals("AAABBB", PassportCrypto.stripPem(pem));
    }

    @Test
    public void stripPemHandlesCrlfLineEndings() {
        String pem = "-----BEGIN PUBLIC KEY-----\r\nAAA\r\nBBB\r\n-----END PUBLIC KEY-----\r\n";
        assertEquals("AAABBB", PassportCrypto.stripPem(pem));
        String bareEnd = "-----BEGIN PUBLIC KEY-----\r\nAAA\r\n-----END PUBLIC KEY-----";
        assertEquals("AAA", PassportCrypto.stripPem(bareEnd));
    }

    @Test(expected = IllegalStateException.class)
    public void encryptWithMissingKeyThrows() {
        PassportCrypto.encryptPassword(null, "x");
    }

    @Test
    public void parseAuthKeyAcceptsValidResponse() {
        PassportCrypto.AuthKey k = PassportCrypto.parseAuthKey(
                "{\"code\":0,\"data\":{\"hash\":\"abc\",\"key\":\"-----BEGIN PUBLIC KEY-----\\nXYZ\\n-----END PUBLIC KEY-----\"}}");
        assertNotNull(k);
        assertEquals("abc", k.hash);
        assertTrue(k.isUsable());
    }

    @Test
    public void parseAuthKeyRejectsErrorAndMalformed() {
        assertNull(PassportCrypto.parseAuthKey(
                "{\"code\":-400,\"data\":{\"hash\":\"a\",\"key\":\"b\"}}"));
        assertNull(PassportCrypto.parseAuthKey("not json"));
        assertNull(PassportCrypto.parseAuthKey(null));
        assertNull(PassportCrypto.parseAuthKey("{\"code\":0,\"data\":{\"hash\":\"\"}}"));
    }

    @Test
    public void buildSmsSendParamsMatchesOfficialFields() {
        TreeMap<String, String> p = PassportCrypto.buildSmsSendParams(
                "TEL_ENC", "did16value", "sess-1", "tourist-1");
        assertEquals("86", p.get("cid"));
        assertEquals("TEL_ENC", p.get("tel_encrypt"));
        assertEquals("", p.get("code"));
        assertEquals("did16value", p.get("token"));
        assertEquals("sess-1", p.get("login_session_id"));
        assertEquals("", p.get("spm_id"));
        assertEquals("", p.get("extend"));
        assertEquals("tourist-1", p.get("device_tourist_id"));
        assertEquals(8, p.size());
    }

    @Test
    public void buildSmsLoginParamsCarriesCaptchaKeyAndCode() {
        TreeMap<String, String> p = PassportCrypto.buildSmsLoginParams(
                "TEL_ENC", "123456", "CAPTCHA", "sess-2", "tourist-2");
        assertEquals("86", p.get("cid"));
        assertEquals("123456", p.get("code"));
        assertEquals("CAPTCHA", p.get("captcha_key"));
        assertEquals(8, p.size());
    }

    @Test
    public void buildAccountLoginParamsFixedEmptyCodeAndDidToken() {
        TreeMap<String, String> p = PassportCrypto.buildAccountLoginParams(
                "USER_ENC", "PASS_ENC", "did16value", "sess-3", "tourist-3");
        assertEquals("USER_ENC", p.get("username_encrypt"));
        assertEquals("PASS_ENC", p.get("password"));
        assertEquals("", p.get("code"));
        assertEquals("did16value", p.get("token"));
        assertEquals(8, p.size());
    }

    @Test
    public void parseAccessTokenMapsAllFields() {
        PassportCrypto.AccessToken t = PassportCrypto.parseAccessToken(
                "{\"code\":0,\"data\":{\"access_token\":\"AT_PLACEHOLDER\","
                        + "\"refresh_token\":\"RT_PLACEHOLDER\",\"expires_in\":604800,"
                        + "\"mid\":42,\"is_new\":true}}");
        assertNotNull(t);
        assertTrue(t.isSuccess());
        assertEquals("AT_PLACEHOLDER", t.accessToken);
        assertEquals("RT_PLACEHOLDER", t.refreshToken);
        assertEquals(604_800L, t.expiresIn);
        assertEquals(42L, t.mid);
        assertTrue(t.isNew);
        assertEquals(1_000_000L + 604_800_000L, t.expiresAtMillis(1_000_000L));
    }

    @Test
    public void parseAccessTokenSecondsExpiresConvertedToMillis() {
        PassportCrypto.AccessToken t = PassportCrypto.parseAccessToken(
                "{\"code\":0,\"data\":{\"access_token\":\"AT\",\"expires\":1700000000,\"mid\":1}}");
        assertEquals(1_700_000_000_000L, t.expiresAtMillis(999L));
    }

    @Test
    public void expiresIsStrictlySecondsNoMillisHeuristic() {
        // 官方 expires 按秒：小值也 ×1000，不再用 >1e12 启发式判定毫秒
        PassportCrypto.AccessToken t = PassportCrypto.parseAccessToken(
                "{\"code\":0,\"data\":{\"access_token\":\"AT\",\"expires\":999}}");
        assertEquals(999_000L, t.expiresAtMillis(123_456L));
    }

    @Test
    public void parseAccessTokenRejectsMalformedAndFailureReason() {
        assertNull(PassportCrypto.parseAccessToken("{"));
        PassportCrypto.AccessToken t = PassportCrypto.parseAccessToken(
                "{\"code\":-629,\"message\":\"wrong\"}");
        assertFalse(t.isSuccess());
        assertEquals("密码错误，请重新输入",
                PassportCrypto.loginFailureReason(t));
    }

    @Test
    public void parseSmsSendResultExtractsCaptchaKey() {
        PassportCrypto.SmsSendResult r = PassportCrypto.parseSmsSendResult(
                "{\"code\":0,\"data\":{\"captcha_key\":\"CK-1\"}}");
        assertNotNull(r);
        assertTrue(r.isSuccess());
        assertEquals("CK-1", r.captchaKey);
        PassportCrypto.SmsSendResult bad = PassportCrypto.parseSmsSendResult(
                "{\"code\":-400,\"message\":\"bad\"}");
        assertFalse(bad.isSuccess());
    }

    @Test
    public void errorMessageMappingCoversOfficialCodes() {
        assertEquals("密码错误，请重新输入", PassportCrypto.errorMessage(-629, null));
        assertEquals("密码错误，请重新输入", PassportCrypto.errorMessage(-627, null));
        assertEquals("用户不存在，请检查账号", PassportCrypto.errorMessage(-626, null));
        assertEquals("尝试次数过多，请稍后再试", PassportCrypto.errorMessage(-625, null));
        assertEquals("登录失败，请重试", PassportCrypto.errorMessage(-1, null));
        assertEquals("登录失败（code=999）：srv",
                PassportCrypto.errorMessage(999, "srv"));
    }

    @Test
    public void phoneAndCodeValidationBoundaries() {
        assertTrue(PassportCrypto.isValidPhone("13800138000"));
        assertFalse(PassportCrypto.isValidPhone("1380013800"));   // 10 位
        assertFalse(PassportCrypto.isValidPhone("138001380000")); // 12 位
        assertFalse(PassportCrypto.isValidPhone("23800138000"));  // 非 1 开头
        assertFalse(PassportCrypto.isValidPhone("1380013800a"));  // 非数字
        assertFalse(PassportCrypto.isValidPhone(null));
        assertTrue(PassportCrypto.isValidSmsCode("123456"));
        assertFalse(PassportCrypto.isValidSmsCode("12345"));
        assertFalse(PassportCrypto.isValidSmsCode("1234567"));
        assertFalse(PassportCrypto.isValidSmsCode("12a456"));
        assertFalse(PassportCrypto.isValidSmsCode(null));
        assertTrue(PassportCrypto.isValidAccountInput("user", "pw"));
        assertFalse(PassportCrypto.isValidAccountInput("  ", "pw"));
        assertFalse(PassportCrypto.isValidAccountInput("user", ""));
    }

    @Test
    public void did16DerivationIsStable16Hex() {
        String a = PassportCrypto.deriveDid16("XXTESTLOCAL00000000000000000000AA");
        String b = PassportCrypto.deriveDid16("XXTESTLOCAL00000000000000000000AA");
        assertEquals(a, b);
        assertEquals(16, a.length());
        for (int i = 0; i < a.length(); i++) {
            assertTrue(Character.digit(a.charAt(i), 16) >= 0);
        }
        assertEquals("", PassportCrypto.deriveDid16(""));
        assertEquals("", PassportCrypto.deriveDid16(null));
    }

    @Test
    public void did16IsMd5OfDidLast16NotFirst16() {
        // 官方 HwIdHelper.getDid16：md5(getDid(context)).substring(16)（后 16 位）
        String did = "device-did-fixture-0123456789";
        String md5 = TvAuthClient.md5Hex(did);
        assertEquals(md5.substring(16), PassportCrypto.deriveDid16(did));
        assertFalse(md5.substring(0, 16).equals(PassportCrypto.deriveDid16(did)));
        assertEquals(16, PassportCrypto.deriveDid16(did).length());
    }

    @Test
    public void keyCacheValidOnlyWithinTtl() {
        assertFalse(TvAccountClient.isCacheValid(0L, 1_000L, 600_000L));
        assertTrue(TvAccountClient.isCacheValid(1_000L, 600_999L, 600_000L));
        assertFalse(TvAccountClient.isCacheValid(1_000L, 601_000L, 600_000L));
    }

    @Test
    public void loginFailureReasonNullOnlyOnCompleteSuccess() {
        assertEquals("登录失败：响应解析失败",
                PassportCrypto.loginFailureReason(null));
        PassportCrypto.AccessToken ok = PassportCrypto.parseAccessToken(
                "{\"code\":0,\"data\":{\"access_token\":\"AT\"}}");
        assertNull(PassportCrypto.loginFailureReason(ok));
        PassportCrypto.AccessToken noToken = PassportCrypto.parseAccessToken(
                "{\"code\":0,\"data\":{}}");
        assertEquals("登录成功但未返回 access_token，请重试",
                PassportCrypto.loginFailureReason(noToken));
    }

    @Test
    public void rsaEncryptRejectsBlankPlaintext() {
        try {
            PassportCrypto.rsaEncryptBase64("", "key");
            fail("应抛 IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // expected
        }
    }

    private static PassportCrypto.DeviceInfo fixtureDevice() {
        PassportCrypto.DeviceInfo d = new PassportCrypto.DeviceInfo();
        d.brand = "TestBrand";
        d.model = "TestModel";
        d.deviceName = "TestDevice";
        d.release = "14";
        d.manufacturer = "TestMaker";
        d.sysVer = "34";
        d.did = "did-fixture";
        d.localId = "XXLOCALIDFIXTURE0000000000000000";
        d.networkState = "wifi";
        d.buildSn = "SN-FIXTURE";
        d.memory = "4096";
        return d;
    }

    @Test
    public void commonParamsCarryOfficialInterceptorKeys() {
        TreeMap<String, String> p = PassportCrypto.buildCommonParams(fixtureDevice());
        assertEquals("android", p.get("platform"));
        assertEquals("android_tv_yst", p.get("mobi_app"));
        assertEquals(TvAuthClient.APPKEY, p.get("appkey"));
        assertEquals("109000", p.get("build"));
        assertEquals("master", p.get("channel"));
        assertEquals("34", p.get("sys_ver"));
        assertEquals("TestBrand", p.get("brand"));
        assertEquals("TestModel", p.get("model"));
        assertEquals("0", p.get("uid"));
        // 官方 BiliConfig.getBrand()：非 skyworth/coocaa → channel "master"
        //（永不等于 Build.BRAND 本身）
        assertEquals("master", p.get("tv_brand"));
        assertEquals("0", p.get("teenager_mode")); // 降级默认模式
        assertEquals("SN-FIXTURE", p.get("build_sn"));
        assertEquals("0", p.get("top_speed")); // 降级未测速
        assertEquals("0", p.get("product_top_speed"));
        assertEquals("4096", p.get("memory"));
        assertEquals("true", p.get("mode_switch")); // homeModeSwitch 默认 TRUE
        // LoginParamHelper 字段
        assertEquals("TestBrand", p.get("device"));
        assertEquals("did-fixture", p.get("device_id"));
        assertEquals("did-fixture", p.get("bili_local_id"));
        assertEquals("TestDevice", p.get("device_name"));
        assertEquals("Android14TestMakerTestModel", p.get("device_platform"));
        assertEquals("wifi", p.get("networkstate"));
        assertEquals("XXLOCALIDFIXTURE0000000000000000", p.get("buvid"));
        assertEquals("XXLOCALIDFIXTURE0000000000000000", p.get("guid"));
        assertEquals("XXLOCALIDFIXTURE0000000000000000", p.get("local_id"));
        assertEquals("", p.get("fingerprint"));
        assertEquals("", p.get("local_fingerprint"));
    }

    @Test
    public void commonParamsFallbackEmptyWhenDeviceMissing() {
        TreeMap<String, String> p = PassportCrypto.buildCommonParams(null);
        assertEquals("android", p.get("platform"));
        assertEquals("", p.get("brand"));
        assertEquals("", p.get("model"));
        assertEquals("", p.get("device_id"));
        assertEquals("", p.get("local_id"));
        assertEquals("Android", p.get("device_platform"));
    }

    @Test
    public void signedParamsAddsAppkeySignAndCommonParams() {
        TreeMap<String, String> business = PassportCrypto.buildSmsSendParams(
                "TEL_ENC", "did16value", "sess-1", "");
        TreeMap<String, String> signed = PassportCrypto.signedParams(
                business, PassportCrypto.buildCommonParams(fixtureDevice()));
        // 业务字段保留
        assertEquals("86", signed.get("cid"));
        assertEquals("TEL_ENC", signed.get("tel_encrypt"));
        assertEquals("did16value", signed.get("token"));
        // 公共参数 + appkey/sign 齐全（非裸 8 字段）
        assertEquals(TvAuthClient.APPKEY, signed.get("appkey"));
        assertEquals("android_tv_yst", signed.get("mobi_app"));
        assertEquals("TestBrand", signed.get("brand"));
        assertTrue(signed.size() > 8);
        assertNotNull(signed.get("sign"));
        // sign 与 TvAuthClient.signParams 口径一致（不含 sign 本身）
        TreeMap<String, String> withoutSign = new TreeMap<>(signed);
        withoutSign.remove("sign");
        assertEquals(TvAuthClient.signParams(withoutSign, TvAuthClient.APPSEC),
                signed.get("sign"));
    }

    @Test
    public void signedQueryStringForKeyCarriesAppkeyAndSign() {
        String q = PassportCrypto.signedQueryString(
                PassportCrypto.buildCommonParams(fixtureDevice()));
        assertTrue(q.startsWith("?"));
        assertTrue(q.contains("appkey=" + TvAuthClient.APPKEY));
        assertTrue(q.contains("&sign="));
        assertTrue(q.contains("platform=android"));
        assertTrue(q.contains("mobi_app=android_tv_yst"));
        assertTrue(q.contains("device_id=did-fixture"));
    }

    @Test
    public void keyRetryableOnlySignAndBadParam() {
        assertTrue(PassportCrypto.isKeyRetryableCode(-3));
        assertTrue(PassportCrypto.isKeyRetryableCode(-400));
        assertFalse(PassportCrypto.isKeyRetryableCode(-629));
        assertFalse(PassportCrypto.isKeyRetryableCode(0));
    }

    @Test
    public void tvBrandKukaiForSkyworthAndCoocaaOnly() {
        // BiliConfig.getBrand()：BRAND 含 skyworth/coocaa（大小写不敏感）→ kukai
        assertEquals("kukai", PassportCrypto.resolveTvBrand("skyworth"));
        assertEquals("kukai", PassportCrypto.resolveTvBrand("Skyworth"));
        assertEquals("kukai", PassportCrypto.resolveTvBrand("coocaa"));
        assertEquals("kukai", PassportCrypto.resolveTvBrand("COOCAA-TV"));
        // 其余品牌 → channel（master），永不返回 Build.BRAND 本身
        assertEquals("master", PassportCrypto.resolveTvBrand("TestBrand"));
        assertEquals("master", PassportCrypto.resolveTvBrand("Xiaomi"));
        assertEquals("master", PassportCrypto.resolveTvBrand(""));
        assertEquals("master", PassportCrypto.resolveTvBrand(null));
    }

    @Test
    public void commonParamsTvBrandFollowsKukaiRuleNotRawBrand() {
        PassportCrypto.DeviceInfo d = fixtureDevice();
        d.brand = "skyworth";
        TreeMap<String, String> p = PassportCrypto.buildCommonParams(d);
        assertEquals("skyworth", p.get("brand")); // brand 仍为原始 Build.BRAND
        assertEquals("kukai", p.get("tv_brand"));
        d.brand = "Coocaa";
        assertEquals("kukai", PassportCrypto.buildCommonParams(d).get("tv_brand"));
    }

    @Test
    public void commonParamsDegradedDefaultsAreExplicitIntStrings() {
        // 无来源时：teenager_mode/top_speed/product_top_speed 降级为官方
        // 可能的整数串 "0"（非空串冒充），build_sn/memory 取不到为 ""，
        // mode_switch 为 homeModeSwitch 默认 TRUE 的序列化形式。
        TreeMap<String, String> p = PassportCrypto.buildCommonParams(null);
        assertEquals("0", p.get("teenager_mode"));
        assertEquals("0", p.get("top_speed"));
        assertEquals("0", p.get("product_top_speed"));
        assertEquals("", p.get("build_sn"));
        assertEquals("", p.get("memory"));
        assertEquals("true", p.get("mode_switch"));
        assertEquals("master", p.get("tv_brand"));
    }

    @Test
    public void responseRetryOnlyOnFirstSignOrBadParamAttempt() {
        // 仅 -3/-400 且首次尝试可重试；解析失败由调用方 r==null 分支
        // 直接报错（本判定不被调用），业务错误与已重试过均不可重试。
        assertTrue(PassportCrypto.shouldRetryResponse(-3, false));
        assertTrue(PassportCrypto.shouldRetryResponse(-400, false));
        assertFalse(PassportCrypto.shouldRetryResponse(-3, true));
        assertFalse(PassportCrypto.shouldRetryResponse(-400, true));
        assertFalse(PassportCrypto.shouldRetryResponse(0, false));
        assertFalse(PassportCrypto.shouldRetryResponse(-629, false));
        assertFalse(PassportCrypto.shouldRetryResponse(-1, false));
    }

    @Test
    public void encodeSignedQueryUsesRfc3986NotFormEncoding() {
        TreeMap<String, String> signed = new TreeMap<>();
        signed.put("model", "Test Model *~+");
        signed.put("brand", "中文");
        signed.put("sign", "deadbeef");
        String q = PassportCrypto.encodeSignedQuery(signed);
        // RFC 3986：空格 %20、* %2A、~ 保留、+ %2B、中文 UTF-8 %XX
        assertTrue("应含 RFC3986 编码的 model: " + q,
                q.contains("model=Test%20Model%20%2A~%2B"));
        assertTrue("应含 UTF-8 编码的 brand: " + q,
                q.contains("brand=%E4%B8%AD%E6%96%87"));
        assertFalse(q.contains("+"));
        assertFalse(q.contains("%7E"));
    }
}
