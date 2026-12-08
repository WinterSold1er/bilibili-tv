package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Arrays;
import java.util.List;

/**
 * 仪器化测试（设备 5557）：扫码成功分支的完整链路——
 * Set-Cookie 响应头 → Cookie 串 → saveCookieString 写入 Prefs → getCookieHeader 可读出。
 */
@RunWith(AndroidJUnit4.class)
public class AuthSessionPrefsTest {

    private Context ctx;

    @Before
    public void setUp() {
        ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        AuthSession.init(ctx);
        AuthSession.clear();
    }

    @After
    public void tearDown() {
        AuthSession.clear();
    }

    @Test
    public void qrSuccessHeadersPersistToPrefs() {
        List<String> headers = Arrays.asList(
                "SESSDATA=fakeSess; Path=/; Domain=.bilibili.com; HttpOnly",
                "bili_jct=fakeJct; Path=/",
                "DedeUserID=42; Path=/",
                "buvid3=fakeBuvid; Path=/");
        String cookie = AuthSession.cookieFromSetCookieHeaders(headers);
        assertTrue(AuthSession.saveCookieString(cookie));
        assertTrue(AuthSession.isLogin());
        String header = AuthSession.getCookieHeader();
        assertTrue(header.contains("SESSDATA=fakeSess"));
        assertTrue(header.contains("bili_jct=fakeJct"));
        assertTrue(header.contains("DedeUserID=42"));
        assertTrue(header.contains("buvid3=fakeBuvid"));
    }

    @Test
    public void incompleteCredentialsRejected() {
        assertFalse(AuthSession.saveCookieString("SESSDATA=only"));
        assertFalse(AuthSession.isLogin());
    }

    @Test
    public void clearRemovesLoginState() {
        assertTrue(AuthSession.saveCookieString(
                "SESSDATA=a; bili_jct=b; DedeUserID=1"));
        assertTrue(AuthSession.isLogin());
        AuthSession.clear();
        assertFalse(AuthSession.isLogin());
        assertEquals(null, AuthSession.getCookieHeader());
    }
}