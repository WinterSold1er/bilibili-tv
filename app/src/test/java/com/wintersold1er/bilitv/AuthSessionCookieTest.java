package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 纯逻辑单元测试（JVM）：{@link AuthSession#appendBuvid3Fallback} /
 * {@link AuthSession#containsCookieKey} —— Cookie 缺 buvid3 时的回退合并
 * （EMU-08-pixel-diff：auth prefs 通常无 buvid3 键，登录态 search/type 被概率性
 * 风控 HTTP 412，需回退 Prefs.buvid3() 来源追加；已有则不重复、无值不伪造）。
 * 不触碰 SharedPreferences/Android API；Cookie 值均为假样例，不涉及真实凭据。
 */
public class AuthSessionCookieTest {

    /** getCookieHeader 组装出的登录态 Cookie（无 buvid3——auth prefs 常态）。 */
    private static final String AUTH_COOKIE =
            "SESSDATA=fakeSessdataValue; bili_jct=deadbeefcafe; DedeUserID=42; sid=1";
    private static final String BUVID3 = "0f1e2d3c4b5a6978";

    // ------------------------------------------------------------ appendBuvid3Fallback

    @Test
    public void appendsBuvid3WhenHeaderLacksIt() {
        assertEquals(AUTH_COOKIE + "; buvid3=" + BUVID3,
                AuthSession.appendBuvid3Fallback(AUTH_COOKIE, BUVID3));
    }

    @Test
    public void preservesExistingCookieOrderAndValues() {
        // 追加后既有段保持在前且值不变（不破坏既有 Cookie 顺序/去重逻辑）
        String merged = AuthSession.appendBuvid3Fallback(AUTH_COOKIE, BUVID3);
        assertTrue(merged.startsWith(AUTH_COOKIE));
        assertEquals(1, countOccurrences(merged, "SESSDATA="));
        assertEquals(1, countOccurrences(merged, "bili_jct="));
        assertEquals(1, countOccurrences(merged, "DedeUserID="));
        assertEquals(1, countOccurrences(merged, "sid="));
    }

    @Test
    public void keepsExistingBuvid3WithoutDuplicate() {
        String withBuvid3 = AUTH_COOKIE + "; buvid3=" + BUVID3;
        assertEquals(withBuvid3,
                AuthSession.appendBuvid3Fallback(withBuvid3, "some-other-buvid3"));
        assertEquals(1, countOccurrences(withBuvid3, "buvid3="));
    }

    @Test
    public void existingBuvid3NotOverwrittenByFallback() {
        // 键已存在但值不同 → 回退值不覆盖、不追加
        String withOld = "SESSDATA=x; buvid3=oldvalue; sid=1";
        assertEquals(withOld, AuthSession.appendBuvid3Fallback(withOld, BUVID3));
    }

    @Test
    public void nullFallbackKeepsHeaderUntouched() {
        assertEquals(AUTH_COOKIE, AuthSession.appendBuvid3Fallback(AUTH_COOKIE, null));
    }

    @Test
    public void blankFallbackNeverEmitsEmptyBuvid3() {
        // null/空串/纯空白回退值：输出不得出现 "buvid3="（空值）
        for (String blank : new String[]{null, "", "   "}) {
            String out = AuthSession.appendBuvid3Fallback(AUTH_COOKIE, blank);
            assertEquals(AUTH_COOKIE, out);
            assertFalse(out.contains("buvid3="));
        }
    }

    @Test
    public void nullOrEmptyHeaderReturnedAsIs() {
        assertNull(AuthSession.appendBuvid3Fallback(null, BUVID3));
        assertEquals("", AuthSession.appendBuvid3Fallback("", BUVID3));
    }

    @Test
    public void trailingSemicolonHeaderDoesNotProduceDoubleSeparator() {
        assertEquals("SESSDATA=x; buvid3=" + BUVID3,
                AuthSession.appendBuvid3Fallback("SESSDATA=x; ", BUVID3));
        assertEquals("SESSDATA=x; buvid3=" + BUVID3,
                AuthSession.appendBuvid3Fallback("SESSDATA=x;;", BUVID3));
        assertEquals("SESSDATA=x; buvid3=" + BUVID3,
                AuthSession.appendBuvid3Fallback("  SESSDATA=x  ", BUVID3));
    }

    @Test
    public void semicolonOnlyHeaderKeptAsIs() {
        // 仅分号/空白、无真实内容 → 保持原样，不追加
        assertEquals(";;", AuthSession.appendBuvid3Fallback(";;", BUVID3));
        assertEquals("   ", AuthSession.appendBuvid3Fallback("   ", BUVID3));
    }

    @Test
    public void fallbackValueIsTrimmed() {
        assertEquals(AUTH_COOKIE + "; buvid3=" + BUVID3,
                AuthSession.appendBuvid3Fallback(AUTH_COOKIE, "  " + BUVID3 + " "));
    }

    @Test
    public void mergedHeaderParsesBackViaCookieValue() {
        // 与既有纯函数 cookieValueFromString 交叉验证：合并结果可正确按名解析
        String merged = AuthSession.appendBuvid3Fallback(AUTH_COOKIE, BUVID3);
        assertEquals(BUVID3, AuthSession.cookieValueFromString(merged, "buvid3"));
        assertEquals("42", AuthSession.cookieValueFromString(merged, "DedeUserID"));
        assertNull(AuthSession.cookieValueFromString(
                AuthSession.appendBuvid3Fallback(AUTH_COOKIE, null), "buvid3"));
    }

    // ------------------------------------------------------------ containsCookieKey

    @Test
    public void containsKeyDetectsBuvid3Segment() {
        assertTrue(AuthSession.containsCookieKey("SESSDATA=x; buvid3=abc; sid=1", "buvid3"));
        assertTrue(AuthSession.containsCookieKey("buvid3=abc", "buvid3"));
        assertTrue(AuthSession.containsCookieKey("SESSDATA=x ;  buvid3=abc", "buvid3")); // 段内空白容忍
        assertFalse(AuthSession.containsCookieKey("SESSDATA=x; sid=1", "buvid3"));
    }

    @Test
    public void containsKeyIsPrefixAndCaseSafe() {
        // '=' 锚定：buvid3_token 不串扰；大小写敏感与服务端键名口径一致
        assertFalse(AuthSession.containsCookieKey("buvid3_token=abc; sid=1", "buvid3"));
        assertFalse(AuthSession.containsCookieKey("BUVID3=abc", "buvid3"));
    }

    @Test
    public void containsKeyHandlesNullInputs() {
        assertFalse(AuthSession.containsCookieKey(null, "buvid3"));
        assertFalse(AuthSession.containsCookieKey("", "buvid3"));
        assertFalse(AuthSession.containsCookieKey("buvid3=abc", null));
        assertFalse(AuthSession.containsCookieKey("buvid3=abc", ""));
    }

    // ------------------------------------------------------------ helper

    private static int countOccurrences(String s, String sub) {
        int count = 0;
        int idx = s.indexOf(sub);
        while (idx >= 0) {
            count++;
            idx = s.indexOf(sub, idx + sub.length());
        }
        return count;
    }
}
