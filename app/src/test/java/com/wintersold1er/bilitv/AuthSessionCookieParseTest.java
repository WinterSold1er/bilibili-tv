package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 纯逻辑单元测试（JVM）：扫码成功 Set-Cookie 头解析 + Cookie 串解析。
 * 不触碰 Android API / 网络 / SharedPreferences。
 */
public class AuthSessionCookieParseTest {

    /** 模拟 B 站扫码登录成功 poll(code=0) 响应头的 Set-Cookie（含属性段）。 */
    private static final List<String> QR_SUCCESS_HEADERS = Arrays.asList(
            "SESSDATA=abcSESSDATA123; Domain=.bilibili.com; Path=/; Expires=Wed, 01 Jan 2031 00:00:00 GMT; HttpOnly",
            "bili_jct=deadbeefdeadbeefdeadbeefdeadbeef; Domain=.bilibili.com; Path=/",
            "DedeUserID=12345678; Domain=.bilibili.com; Path=/",
            "buvid3=xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxxinfoc; Domain=.bilibili.com; Path=/");

    @Test
    public void setCookieHeadersKeepNameValuePairs() {
        String cookie = AuthSession.cookieFromSetCookieHeaders(QR_SUCCESS_HEADERS);
        assertEquals("SESSDATA=abcSESSDATA123"
                        + "; bili_jct=deadbeefdeadbeefdeadbeefdeadbeef"
                        + "; DedeUserID=12345678"
                        + "; buvid3=xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxxinfoc",
                cookie);
    }

    @Test
    public void missingSessdataRejected() {
        List<String> noSess = Arrays.asList(
                "bili_jct=x; Path=/", "DedeUserID=9; Path=/");
        assertNull(AuthSession.cookieFromSetCookieHeaders(noSess));
    }

    @Test
    public void nullAndEmptyHeadersRejected() {
        assertNull(AuthSession.cookieFromSetCookieHeaders(null));
        assertNull(AuthSession.cookieFromSetCookieHeaders(Collections.<String>emptyList()));
    }

    @Test
    public void malformedHeadersSkipped() {
        List<String> messy = Arrays.asList("", "  ", "garbage-no-equals",
                "=nokey", "SESSDATA=x");
        assertEquals("SESSDATA=x", AuthSession.cookieFromSetCookieHeaders(messy));
    }

    @Test
    public void valueContainingEqualsPreserved() {
        List<String> h = Collections.singletonList("SESSDATA=a=b=c; Path=/");
        assertEquals("SESSDATA=a=b=c", AuthSession.cookieFromSetCookieHeaders(h));
    }

    @Test
    public void parseCookieStringMultiLineAndComments() {
        String raw = "# Netscape comment\nSESSDATA=abc\nbili_jct=def; DedeUserID=42\nnoequals\n=empty";
        Map<String, String> kv = AuthSession.parseCookieString(raw);
        assertEquals(3, kv.size());
        assertEquals("abc", kv.get("SESSDATA"));
        assertEquals("def", kv.get("bili_jct"));
        assertEquals("42", kv.get("DedeUserID"));
    }

    @Test
    public void parseCookieStringNullYieldsEmptyMap() {
        assertTrue(AuthSession.parseCookieString(null).isEmpty());
        assertTrue(AuthSession.parseCookieString("").isEmpty());
    }
}