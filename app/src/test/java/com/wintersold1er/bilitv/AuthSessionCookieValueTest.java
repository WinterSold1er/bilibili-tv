package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/**
 * 纯逻辑单元测试（JVM）：{@link AuthSession#cookieValueFromString} ——
 * 从 "k=v; k=v" Cookie 串按名取单个值（csrf/SESSDATA 等）。
 * 不触碰 SharedPreferences/Android API；任何断言都不涉及真实 Cookie 值。
 */
public class AuthSessionCookieValueTest {

    private static final String COOKIE =
            "SESSDATA=abcSESSDATA123; bili_jct=deadbeefdeadbeef; DedeUserID=42; buvid3=xinfoc; sid=1";

    @Test
    public void extractsNamedValue() {
        assertEquals("deadbeefdeadbeef", AuthSession.cookieValueFromString(COOKIE, "bili_jct"));
        assertEquals("abcSESSDATA123", AuthSession.cookieValueFromString(COOKIE, "SESSDATA"));
        assertEquals("42", AuthSession.cookieValueFromString(COOKIE, "DedeUserID"));
    }

    @Test
    public void missingNameReturnsNull() {
        assertNull(AuthSession.cookieValueFromString(COOKIE, "not_present"));
    }

    @Test
    public void nullOrEmptyInputsReturnNull() {
        assertNull(AuthSession.cookieValueFromString(null, "bili_jct"));
        assertNull(AuthSession.cookieValueFromString("", "bili_jct"));
        assertNull(AuthSession.cookieValueFromString(COOKIE, null));
        assertNull(AuthSession.cookieValueFromString(COOKIE, ""));
    }

    @Test
    public void emptyValueTreatedAsMissing() {
        // 与 parseCookieString 同口径：空 value 的段视为缺失（不得返回 ""）
        assertNull(AuthSession.cookieValueFromString("bili_jct=; SESSDATA=x", "bili_jct"));
    }

    @Test
    public void prefixCollisionSafe() {
        // '=' 锚定前缀匹配：sid 不得命中 sid_token；bili_jct 不得被 x 前缀串扰
        String c = "sid=1; sid_token=2; xbili_jct=y; bili_jct=z";
        assertEquals("1", AuthSession.cookieValueFromString(c, "sid"));
        assertEquals("z", AuthSession.cookieValueFromString(c, "bili_jct"));
    }
}