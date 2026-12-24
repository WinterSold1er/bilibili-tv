package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Map;

/**
 * BiliClient TV playurl clip 参数拼装单测（纯函数）：type1 object_id=aid /
 * ogv_aid="" / 无 season_id；type2 object_id=ep_id / ogv_aid=avid / 有
 * season_id；公共参数与签名口径。网络层不在单测范围（emulator 验证后续）。
 */
public class TvPlayUrlClipParamsTest {

    @Test
    public void type1UsesAidAndEmptyOgvAidWithoutSeasonId() {
        Map<String, String> p = BiliClient.buildTvPlayUrlClipParams(
                1, 123456L, 789L, "", 0L, null, 1700000000L, 34);
        assertEquals("1", p.get("playurl_type"));
        assertEquals("123456", p.get("object_id"));
        assertEquals("789", p.get("cid"));
        assertEquals("", p.get("ogv_aid"));
        assertFalse("type1 must not send season_id", p.containsKey("season_id"));
        assertFalse(p.containsKey("access_key"));
        assertEquals("4048", p.get("fnval"));
        assertEquals("0", p.get("fnver"));
        assertEquals("80", p.get("qn"));
        assertEquals("bilibili", p.get("resource_from"));
    }

    @Test
    public void type2UsesEpIdAndOgvAidWithSeasonId() {
        Map<String, String> p = BiliClient.buildTvPlayUrlClipParams(
                2, 276902L, 12345L, "98765", 28000L, null, 1700000000L, 34);
        assertEquals("2", p.get("playurl_type"));
        assertEquals("276902", p.get("object_id"));
        assertEquals("12345", p.get("cid"));
        assertEquals("98765", p.get("ogv_aid"));
        assertEquals("28000", p.get("season_id"));
    }

    @Test
    public void type1IgnoresSeasonIdEvenWhenPositive() {
        // D6：type=1（UGC）season_id 无意义——即使调用方误传 >0 也不下发
        Map<String, String> p = BiliClient.buildTvPlayUrlClipParams(
                1, 123456L, 789L, "", 28000L, null, 1700000000L, 34);
        assertFalse("type1 must ignore season_id", p.containsKey("season_id"));
        assertEquals("1", p.get("playurl_type"));
        assertEquals("123456", p.get("object_id"));
    }

    @Test
    public void type2WithoutSeasonIdOmitsSeasonIdKey() {
        Map<String, String> p = BiliClient.buildTvPlayUrlClipParams(
                2, 276902L, 12345L, "98765", 0L, null, 1700000000L, 34);
        assertFalse(p.containsKey("season_id"));
    }

    @Test
    public void commonParamsMatchTvInterceptorAndAccessKeyOnlyWhenNonEmpty() {
        Map<String, String> p = BiliClient.buildTvPlayUrlClipParams(
                2, 1L, 2L, "3", 4L, "KEY123", 1700000000L, 34);
        assertEquals("android", p.get("platform"));
        assertEquals("android_tv_yst", p.get("mobi_app"));
        assertEquals(TvAuthClient.APPKEY, p.get("appkey"));
        assertEquals("109000", p.get("build"));
        assertEquals("master", p.get("channel"));
        assertEquals("34", p.get("sys_ver"));
        assertEquals("Android", p.get("brand"));
        assertEquals("TV", p.get("model"));
        assertEquals("0", p.get("uid"));
        assertEquals("master", p.get("tv_brand"));
        assertEquals("1700000000", p.get("ts"));
        assertEquals("KEY123", p.get("access_key"));
        // 空白 access_key 不下发
        Map<String, String> blank = BiliClient.buildTvPlayUrlClipParams(
                1, 1L, 2L, "", 0L, "  ", 1700000000L, 34);
        assertFalse(blank.containsKey("access_key"));
        Map<String, String> nullOgv = BiliClient.buildTvPlayUrlClipParams(
                1, 1L, 2L, null, 0L, null, 1700000000L, 34);
        assertEquals("", nullOgv.get("ogv_aid"));
    }

    @Test
    public void signedUrlContainsSignAndAllBusinessParams() {
        Map<String, String> p = BiliClient.buildTvPlayUrlClipParams(
                2, 276902L, 12345L, "98765", 28000L, null, 1700000000L, 34);
        String sign = TvAuthClient.signParams(p, TvAuthClient.APPSEC);
        assertNotNull(sign);
        assertEquals(32, sign.length());
        p.put("sign", sign);
        String url = BiliClient.tvPlayUrlClipUrl(p);
        assertTrue("clip URL must use https BASE (access_key must not go plaintext)",
                url.startsWith("https://api.bilibili.com/x/tv/playurl?"));
        assertFalse(url.startsWith("http://"));
        assertTrue(url.contains("sign=" + sign));
        assertTrue(url.contains("object_id=276902"));
        assertTrue(url.contains("season_id=28000"));
        assertTrue(url.contains("fnval=4048"));
        assertTrue(url.contains("ts=1700000000"));
        // 同一参数集签名确定性（字典序口径）
        Map<String, String> p2 = BiliClient.buildTvPlayUrlClipParams(
                2, 276902L, 12345L, "98765", 28000L, null, 1700000000L, 34);
        assertEquals(sign, TvAuthClient.signParams(p2, TvAuthClient.APPSEC));
    }

    @Test
    public void tvPlayUrlClipUrlSortsKeysAndRfc3986EncodesValues() {
        // 乱序输入 + 特殊字符值：URL 须按键字典序排列且 RFC 3986 编码
        // （空格 %20、+ %2B、/ %2F、= %3D、& %26，与签名口径一致）
        java.util.Map<String, String> raw = new java.util.LinkedHashMap<>();
        raw.put("ts", "1700000000");
        raw.put("access_key", "A B+C/D=E&F");
        raw.put("cid", "789");
        raw.put("sign", "abc123");
        String url = BiliClient.tvPlayUrlClipUrl(raw);
        assertTrue(url.startsWith("https://api.bilibili.com/x/tv/playurl?"));
        int iAccess = url.indexOf("access_key=");
        int iCid = url.indexOf("cid=");
        int iSign = url.indexOf("sign=");
        int iTs = url.indexOf("ts=");
        assertTrue("keys must be sorted: access_key<cid<sign<ts",
                0 <= iAccess && iAccess < iCid && iCid < iSign && iSign < iTs);
        assertTrue("special chars must be RFC 3986 encoded",
                url.contains("access_key=A%20B%2BC%2FD%3DE%26F"));
        assertFalse("raw space must not leak into URL", url.contains("access_key=A B"));
    }

    @Test
    public void tvPlayUrlClipUrlUsesHttpsBaseNotHardcodedHttp() throws Exception {
        // 源码级断言：URL 拼装走 BASE 常量（https），不再硬编码 http://
        String src = new String(java.nio.file.Files.readAllBytes(
                locateRepoFile("app/src/main/java/com/wintersold1er/bilitv/BiliClient.java")
                        .toPath()), java.nio.charset.StandardCharsets.UTF_8);
        String method = src.substring(src.indexOf("static String tvPlayUrlClipUrl"),
                src.indexOf("static String tvPlayUrlClipUrl") + 800);
        assertTrue("tvPlayUrlClipUrl must build on BASE (https)",
                method.contains("BASE + \"/x/tv/playurl?\""));
        assertFalse("tvPlayUrlClipUrl must not hardcode plaintext http",
                method.contains("\"http://api.bilibili.com"));
    }

    @Test
    public void invalidParamsUseDistinctPrefixFromRealClipMissing() throws Exception {
        String src = new String(java.nio.file.Files.readAllBytes(
                locateRepoFile("app/src/main/java/com/wintersold1er/bilitv/BiliClient.java")
                        .toPath()), java.nio.charset.StandardCharsets.UTF_8);
        int start = src.indexOf("public static void fetchTvPlayUrlClip");
        String head = src.substring(start, src.indexOf("String accessKey = null", start));
        assertTrue("invalid params must use 'clip invalid params' prefix",
                head.contains("clip invalid params:"));
        assertFalse("invalid params postError must not reuse 'clip missing' prefix",
                head.contains("postError(cb, \"clip missing"));
        // 真实缺失（data.clip 为空）仍用 clip missing 前缀，与调用方 Log.i 区分
        assertTrue(src.contains("postError(cb, \"clip missing: data.clip 为空\")"));
    }

    private static java.io.File locateRepoFile(String repoRelativePath) {
        java.io.File dir = new java.io.File(
                System.getProperty("user.dir", ".")).getAbsoluteFile();
        for (int depth = 0; depth < 10 && dir != null; depth++, dir = dir.getParentFile()) {
            java.io.File candidate = new java.io.File(dir, repoRelativePath);
            if (candidate.isFile()) {
                return candidate;
            }
        }
        throw new AssertionError("Cannot locate repo file '" + repoRelativePath + "'");
    }
}
