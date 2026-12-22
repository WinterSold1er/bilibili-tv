package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

/** H5Url 纯逻辑单测（JVM）：https-only 校验、query 追加、vip 派生 URL。 */
public class H5UrlTest {

    private static Map<String, String> params(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    private static Models.VipCombineData combineWith(String vipJumpUrl, String assetJumpUrl) {
        Models.VipCombineData d = new Models.VipCombineData();
        d.personalCard = new Models.VipCombineData.PersonalCard();
        d.personalCard.vipJumpUrl = vipJumpUrl;
        d.personalCard.assetInfo = new Models.VipCombineData.AssetInfo();
        d.personalCard.assetInfo.jumpUrl = assetJumpUrl;
        return d;
    }

    // ------------------------------------------------------------ isAllowedUrl

    @Test
    public void httpsWithHostAllowed() {
        assertTrue(H5Url.isAllowedUrl("https://www.bilibili.com/blackboard/tv/x.html"));
        assertTrue(H5Url.isAllowedUrl("https://example.com"));
        assertTrue(H5Url.isAllowedUrl("https://example.com:8443/path?a=1#frag"));
        assertTrue(H5Url.isAllowedUrl("HTTPS://example.com/x"));
        assertTrue(H5Url.isAllowedUrl("  https://example.com/x  "));
    }

    @Test
    public void nonHttpsAndMalformedRejected() {
        assertFalse(H5Url.isAllowedUrl("http://example.com/x"));
        assertFalse(H5Url.isAllowedUrl("javascript:alert(1)"));
        assertFalse(H5Url.isAllowedUrl("file:///etc/passwd"));
        assertFalse(H5Url.isAllowedUrl("data:text/html,<b>x</b>"));
        assertFalse(H5Url.isAllowedUrl("intent://example.com/#Intent"));
        assertFalse(H5Url.isAllowedUrl(""));
        assertFalse(H5Url.isAllowedUrl("   "));
        assertFalse(H5Url.isAllowedUrl(null));
        assertFalse(H5Url.isAllowedUrl("https://")); // 无 host
        assertFalse(H5Url.isAllowedUrl("https:///path")); // 无 host
        assertFalse(H5Url.isAllowedUrl("example.com/path")); // 无 scheme
        assertFalse(H5Url.isAllowedUrl("not a url"));
        assertFalse(H5Url.isAllowedUrl("https://exa mple.com/")); // 含空白
        assertFalse(H5Url.isAllowedUrl("https://example.com:abc/")); // 非法端口 → host 解析失败
    }

    // ------------------------------------------------------------ appendQuery

    @Test
    public void appendQueryUsesQuestionMarkWithoutExistingQuery() {
        assertEquals("https://example.com/x?a=1&b=2",
                H5Url.appendQuery("https://example.com/x", params("a", "1", "b", "2")));
    }

    @Test
    public void appendQueryUsesAmpersandWithExistingQuery() {
        assertEquals("https://example.com/x?z=9&a=1",
                H5Url.appendQuery("https://example.com/x?z=9", params("a", "1")));
    }

    @Test
    public void appendQueryPreservesExistingQueryAndOrder() {
        assertEquals("https://example.com/x?z=9&y=8&a=1&b=2",
                H5Url.appendQuery("https://example.com/x?z=9&y=8", params("a", "1", "b", "2")));
    }

    @Test
    public void appendQueryDoesNotDuplicateExistingKeys() {
        // 已有 option 时保留原值，不叠加第二个 option。
        assertEquals("https://example.com/x?option=99&spmid_from=ott-platform.ott-me.0.0.pv",
                H5Url.appendQuery("https://example.com/x?option=99",
                        params("option", "26",
                                "spmid_from", "ott-platform.ott-me.0.0.pv")));
        // 全部重复 → 原样返回，不留下孤立分隔符。
        assertEquals("https://example.com/x?option=99",
                H5Url.appendQuery("https://example.com/x?option=99", params("option", "26")));
    }

    @Test
    public void appendQueryHandlesEmptyQueryTrailingAmpersandAndFragment() {
        assertEquals("https://example.com/x?a=1",
                H5Url.appendQuery("https://example.com/x?", params("a", "1")));
        assertEquals("https://example.com/x?z=9&a=1",
                H5Url.appendQuery("https://example.com/x?z=9&", params("a", "1")));
        assertEquals("https://example.com/x?a=1#sec",
                H5Url.appendQuery("https://example.com/x#sec", params("a", "1")));
        assertEquals("https://example.com/x?z=9&a=1#sec",
                H5Url.appendQuery("https://example.com/x?z=9#sec", params("a", "1")));
    }

    @Test
    public void appendQueryEncodesAndSkipsInvalidEntries() {
        assertEquals("https://example.com/x?q=a%2Bb%26c&empty=",
                H5Url.appendQuery("https://example.com/x", params("q", "a+b&c", "empty", "")));
        // null 值 / 空键跳过；全部跳过时原样返回。
        Map<String, String> bad = new LinkedHashMap<>();
        bad.put("ok", null);
        bad.put("", "v");
        assertEquals("https://example.com/x",
                H5Url.appendQuery("https://example.com/x", bad));
        assertEquals("https://example.com/x",
                H5Url.appendQuery("https://example.com/x", null));
        assertEquals("https://example.com/x",
                H5Url.appendQuery("https://example.com/x", new LinkedHashMap<>()));
        assertNull(H5Url.appendQuery(null, params("a", "1")));
    }

    // ------------------------------------------------------------ fallback 常量与解析

    @Test
    public void fallbackConstantsAreAllowedHttpsUrls() {
        assertTrue(H5Url.isAllowedUrl(H5Url.PERMISSION_INFO_FALLBACK_URL));
        assertTrue(H5Url.isAllowedUrl(H5Url.PROJ_GUIDE_FALLBACK_URL));
        assertEquals("https://www.snm0516.aisee.tv/blackboard/tv/activity-upTFdsm9tL.html",
                H5Url.PERMISSION_INFO_FALLBACK_URL);
        assertEquals("https://www.bilibili.com/blackboard/tv/activity-Zogxj2QQMw.html",
                H5Url.PROJ_GUIDE_FALLBACK_URL);
        assertEquals("ott-platform.account.common-functions.scan-cast-entry.click",
                H5Url.PROJ_GUIDE_FROM);
    }

    @Test
    public void resolveSettingUrlsPreferValidUriElseFallback() {
        assertEquals("https://example.com/custom",
                H5Url.resolvePermissionInfoUrl("https://example.com/custom"));
        assertEquals(H5Url.PERMISSION_INFO_FALLBACK_URL, H5Url.resolvePermissionInfoUrl(null));
        assertEquals(H5Url.PERMISSION_INFO_FALLBACK_URL, H5Url.resolvePermissionInfoUrl(""));
        assertEquals(H5Url.PERMISSION_INFO_FALLBACK_URL,
                H5Url.resolvePermissionInfoUrl("http://example.com/x"));
        assertEquals("https://example.com/guide",
                H5Url.resolveProjGuideUrl("https://example.com/guide"));
        assertEquals(H5Url.PROJ_GUIDE_FALLBACK_URL, H5Url.resolveProjGuideUrl(null));
        assertEquals(H5Url.PROJ_GUIDE_FALLBACK_URL, H5Url.resolveProjGuideUrl("javascript:alert(1)"));
    }

    // ------------------------------------------------------------ privilegeUrl

    @Test
    public void privilegeUrlReturnsValidVipJumpUrlOnly() {
        assertEquals("https://example.com/vip",
                H5Url.privilegeUrl(combineWith("https://example.com/vip", null)));
        assertNull(H5Url.privilegeUrl(null));
        assertNull(H5Url.privilegeUrl(new Models.VipCombineData())); // personalCard null
        assertNull(H5Url.privilegeUrl(combineWith(null, null)));
        assertNull(H5Url.privilegeUrl(combineWith("", null)));
        assertNull(H5Url.privilegeUrl(combineWith("http://example.com/vip", null)));
        assertNull(H5Url.privilegeUrl(combineWith("javascript:alert(1)", null)));
    }

    // ------------------------------------------------------------ capitalUrl

    @Test
    public void capitalUrlAppendsOptionAndSpmidInOrder() {
        assertEquals("https://example.com/asset?option=26&spmid_from=ott-platform.ott-me.0.0.pv",
                H5Url.capitalUrl(combineWith(null, "https://example.com/asset")));
        // 已有 query：追加在末尾，不重置已有参数。
        assertEquals("https://example.com/asset?from=mine&option=26&spmid_from=ott-platform.ott-me.0.0.pv",
                H5Url.capitalUrl(combineWith(null, "https://example.com/asset?from=mine")));
    }

    @Test
    public void capitalUrlDoesNotDuplicateExistingParams() {
        // 已有 option/spmid_from：保留原值，不叠加。
        assertEquals("https://example.com/asset?option=7&spmid_from=custom",
                H5Url.capitalUrl(combineWith(null,
                        "https://example.com/asset?option=7&spmid_from=custom")));
        // 仅已有 option：补 spmid_from，不重复 option。
        assertEquals("https://example.com/asset?option=7&spmid_from=ott-platform.ott-me.0.0.pv",
                H5Url.capitalUrl(combineWith(null, "https://example.com/asset?option=7")));
    }

    @Test
    public void capitalUrlNullForMissingOrInvalidJumpUrl() {
        assertNull(H5Url.capitalUrl(null));
        Models.VipCombineData noCard = new Models.VipCombineData();
        assertNull(H5Url.capitalUrl(noCard));
        Models.VipCombineData noAsset = new Models.VipCombineData();
        noAsset.personalCard = new Models.VipCombineData.PersonalCard();
        assertNull(H5Url.capitalUrl(noAsset)); // assetInfo null
        assertNull(H5Url.capitalUrl(combineWith(null, null)));
        assertNull(H5Url.capitalUrl(combineWith(null, "")));
        assertNull(H5Url.capitalUrl(combineWith(null, "http://example.com/asset")));
        assertNull(H5Url.capitalUrl(combineWith(null, "file:///etc/passwd")));
        assertNull(H5Url.capitalUrl(combineWith(null, "https://")));
    }
}
