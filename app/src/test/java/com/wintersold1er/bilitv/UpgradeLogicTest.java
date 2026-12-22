package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 版本升级 code 1 纯逻辑单测（JVM 真实断言）：upgradeV2 query/URL 构建
 * （参数顺序、编码、缺省、fawkes 不发送）、响应解析（snake_case/空/非零
 * code/畸形 → null 不抛）、状态机、副文案、ensure/cancel、下载校验、URL 校验。
 */
public class UpgradeLogicTest {

    private static Models.BiliUpgradeInfoV2 info(int isUpgrade, int isForce) {
        Models.BiliUpgradeInfoV2 info = new Models.BiliUpgradeInfoV2();
        info.isUpgrade = isUpgrade;
        info.isForce = isForce;
        info.size = 1024L;
        info.hash = "ABCDEF0123456789";
        info.build = 110000;
        info.url = "https://example.com/bilibili.apk";
        return info;
    }

    @Test
    public void buildUpgradeV2QueryHasOfficialOrderAndValues() {
        String q = UpgradeLogic.buildUpgradeV2Query("android_tv_yst", "Smart TV 4K",
                34, "master", "14", "Google");
        assertEquals("mobi_app=android_tv_yst&model=Smart+TV+4K&sdkint=34"
                + "&channel=master&seed=50&sysver=14&brand=Google", q);
        // fawkes_app_key 未证实：不臆造、不发送。
        assertFalse(q.contains("fawkes"));
        assertFalse(q.contains("access_key"));
    }

    @Test
    public void buildUpgradeV2QueryDefaultsForBlankMobiAppAndChannel() {
        String q = UpgradeLogic.buildUpgradeV2Query(null, "M", 30, "", "13", "B");
        assertTrue(q.startsWith("mobi_app=android_tv_yst&model=M&sdkint=30&channel=master"));
        // model/sysver/brand 缺失 → 发空串而非省略（官方恒传 Build 值）。
        assertEquals("mobi_app=android_tv_yst&model=&sdkint=0&channel=master"
                + "&seed=50&sysver=&brand=", UpgradeLogic.buildUpgradeV2Query("", null, 0, null, null, null));
    }

    @Test
    public void buildUpgradeV2UrlUsesApiBaseAndPath() {
        String url = UpgradeLogic.buildUpgradeV2Url("android_tv_yst", "M", 34,
                "master", "14", "Google");
        assertTrue(url.startsWith("https://api.bilibili.com/x/tv/upgradeV2?mobi_app="));
        assertEquals("https://api.bilibili.com/x/tv/upgradeV2", url.substring(0, url.indexOf('?')));
    }

    @Test
    public void parseUpgradeInfoParsesSnakeCaseFields() {
        String json = "{\"code\":0,\"message\":\"0\",\"data\":{\"appId\":1,"
                + "\"ver\":\"1.9.1\",\"build\":110000,\"size\":12345,"
                + "\"url\":\"https://example.com/a.apk\",\"hash\":\"d41d8cd9\","
                + "\"path\":\"\",\"is_force\":1,\"is_push\":0,\"title\":\"新版本\","
                + "\"desc\":\"修复问题\",\"info\":\"\",\"mtime\":1700000000000,"
                + "\"patch\":{\"new_id\":\"new\",\"old_id\":\"old\",\"c\":\"c1\",\"d\":\"d1\","
                + "\"e\":1234567890123},\"isTvPlatform\":true,"
                + "\"isChannel\":false,\"is_gray\":1,\"is_upgrade\":1,\"policy\":2}}";
        Models.BiliUpgradeInfoV2 info = UpgradeLogic.parseUpgradeInfo(json);
        assertNotNull(info);
        assertEquals(1, info.appId);
        assertEquals("1.9.1", info.ver);
        assertEquals(110000, info.build);
        assertEquals(12345L, info.size);
        assertEquals("https://example.com/a.apk", info.url);
        assertEquals(1, info.isForce);
        assertEquals(0, info.isPush);
        assertEquals(1, info.isGray);
        assertEquals(1, info.isUpgrade);
        assertEquals(2, info.policy);
        assertTrue(info.isTvPlatform);
        assertFalse(info.isChannel);
        assertNotNull(info.patch);
        // 官方形状：new_id/old_id 映射 a/b，e 为数字 long（BiliUpgradeInfoV2$Patch.smali）。
        assertEquals("new", info.patch.a);
        assertEquals("old", info.patch.b);
        assertEquals("c1", info.patch.c);
        assertEquals("d1", info.patch.d);
        assertEquals(1234567890123L, info.patch.e);
    }

    @Test
    public void parseUpgradeInfoPatchUsesOfficialNewIdOldIdNotFieldNames() {
        // 反掩盖：用字段名 a/b 的 JSON 不得填充 a/b（官方键是 new_id/old_id）；
        // e 以数字出现、缺省为 0。
        Models.BiliUpgradeInfoV2 info = UpgradeLogic.parseUpgradeInfo(
                "{\"code\":0,\"data\":{\"patch\":{\"a\":\"WRONG\",\"b\":\"WRONG\"}}}");
        assertNotNull(info);
        assertNotNull(info.patch);
        assertNull(info.patch.a);
        assertNull(info.patch.b);
        assertEquals(0L, info.patch.e);
    }

    @Test
    public void parseUpgradeInfoReturnsNullNotThrowOnBadInput() {
        assertNull(UpgradeLogic.parseUpgradeInfo(null));
        assertNull(UpgradeLogic.parseUpgradeInfo(""));
        assertNull(UpgradeLogic.parseUpgradeInfo("   "));
        assertNull(UpgradeLogic.parseUpgradeInfo("not json"));
        assertNull(UpgradeLogic.parseUpgradeInfo("{\"code\":-1,\"data\":{}}"));
        assertNull(UpgradeLogic.parseUpgradeInfo("{\"code\":0,\"data\":null}"));
        assertNull(UpgradeLogic.parseUpgradeInfo("{\"code\":0}"));
        assertNull(UpgradeLogic.parseUpgradeInfo("[1,2,3]"));
    }

    @Test
    public void decideStateMachineBranches() {
        assertEquals(UpgradeLogic.UpgradeAction.LATEST_TOAST, UpgradeLogic.decide(null));
        Models.BiliUpgradeInfoV2 channel = info(1, 0);
        channel.isChannel = true;
        assertEquals(UpgradeLogic.UpgradeAction.IGNORE, UpgradeLogic.decide(channel));
        // 有意简化（reviewer-49 缺陷 6 选 (b)）：isUpgrade==1 与 !=1 均开弹窗，
        // 非官方 a$d 行为——官方 isUpgrade==1 直接后台下载不弹窗。断言新语义，
        // 不得表述为官方；见 UpgradeLogic 类注释登记。
        assertEquals(UpgradeLogic.UpgradeAction.OPEN_DIALOG, UpgradeLogic.decide(info(1, 0)));
        assertEquals(UpgradeLogic.UpgradeAction.OPEN_DIALOG, UpgradeLogic.decide(info(0, 0)));
        assertEquals(UpgradeLogic.UpgradeAction.OPEN_DIALOG, UpgradeLogic.decide(info(2, 0)));
        assertTrue(UpgradeLogic.shouldOpenDialog(info(1, 0)));
        assertFalse(UpgradeLogic.shouldOpenDialog(null));
        assertFalse(UpgradeLogic.shouldOpenDialog(channel));
    }

    @Test
    public void promptTextColorAndBoldFollowHasUpdate() {
        assertEquals("有新版本", UpgradeLogic.promptText(true, "master"));
        assertEquals("已是最新版本", UpgradeLogic.promptText(false, "master"));
        assertEquals(UpgradeLogic.COLOR_NEED_UPGRADE, UpgradeLogic.promptColor(true));
        assertEquals(0xFFE9653A, UpgradeLogic.COLOR_NEED_UPGRADE);
        assertEquals(UpgradeLogic.COLOR_NEWEST, UpgradeLogic.promptColor(false));
        assertEquals(0x66EEEEEE, UpgradeLogic.COLOR_NEWEST);
        assertTrue(UpgradeLogic.promptBold(true));
        assertFalse(UpgradeLogic.promptBold(false));
        // tcl 简化：无 SP 开关来源 → 恒最新（注明不臆造）。
        assertEquals("已是最新版本", UpgradeLogic.promptText(true, "tcl"));
        assertTrue(UpgradeLogic.isNeedUpgradePrompt("有新版本"));
        assertFalse(UpgradeLogic.isNeedUpgradePrompt("已是最新版本"));
        assertEquals(UpgradeLogic.COLOR_NEED_UPGRADE,
                UpgradeLogic.promptColorForText("有新版本"));
    }

    @Test
    public void ensureLabelAndCancelVisibilityByFlags() {
        assertEquals("前往更新", UpgradeLogic.ensureLabel(info(1, 0)));
        assertEquals("知道啦～", UpgradeLogic.ensureLabel(info(0, 0)));
        assertEquals("前往更新", UpgradeLogic.ensureLabel(info(2, 0)));
        assertEquals("前往更新", UpgradeLogic.ensureLabel(null));
        assertTrue(UpgradeLogic.isCancelHidden(info(1, 1)));
        assertTrue(UpgradeLogic.isCancelHidden(info(0, 0)));
        assertFalse(UpgradeLogic.isCancelHidden(info(1, 0)));
        assertFalse(UpgradeLogic.isCancelHidden(info(2, 0)));
        assertFalse(UpgradeLogic.isCancelHidden(null));
    }

    @Test
    public void isDownloadValidRequiresSizeAndMd5() {
        Models.BiliUpgradeInfoV2 info = info(1, 0);
        assertTrue(UpgradeLogic.isDownloadValid(1024L, "abcdef0123456789", info));
        assertTrue(UpgradeLogic.isDownloadValid(1024L, "ABCDEF0123456789", info)); // 大小写不敏感
        assertFalse(UpgradeLogic.isDownloadValid(1023L, "ABCDEF0123456789", info));
        assertFalse(UpgradeLogic.isDownloadValid(1024L, "0000000000000000", info));
        assertFalse(UpgradeLogic.isDownloadValid(1024L, null, info));
        assertFalse(UpgradeLogic.isDownloadValid(0L, "ABCDEF0123456789", info));
        Models.BiliUpgradeInfoV2 zeroSize = info(1, 0);
        zeroSize.size = 0;
        assertFalse(UpgradeLogic.isDownloadValid(0L, "ABCDEF0123456789", zeroSize));
        assertFalse(UpgradeLogic.isDownloadValid(1024L, "ABCDEF0123456789", null));
    }

    @Test
    public void isUpgradeUrlAcceptsOnlyHttps() {
        assertTrue(UpgradeLogic.isUpgradeUrl("https://example.com/a.apk"));
        assertFalse(UpgradeLogic.isUpgradeUrl("http://example.com/a.apk"));
        assertFalse(UpgradeLogic.isUpgradeUrl(""));
        assertFalse(UpgradeLogic.isUpgradeUrl(null));
        assertFalse(UpgradeLogic.isUpgradeUrl("javascript:alert(1)"));
        assertFalse(UpgradeLogic.isUpgradeUrl("https://"));
        assertFalse(UpgradeLogic.isUpgradeUrl("not-a-url"));
    }

    @Test
    public void isAllowedContentTypeOnlyApkAndOctetStream() {
        assertTrue(UpgradeLogic.isAllowedContentType("application/vnd.android.package-archive"));
        assertTrue(UpgradeLogic.isAllowedContentType("application/octet-stream"));
        assertTrue(UpgradeLogic.isAllowedContentType(
                "application/vnd.android.package-archive; charset=binary"));
        assertTrue(UpgradeLogic.isAllowedContentType("Application/Octet-Stream"));
        assertFalse(UpgradeLogic.isAllowedContentType("text/html"));
        assertFalse(UpgradeLogic.isAllowedContentType("application/zip"));
        assertFalse(UpgradeLogic.isAllowedContentType(""));
        assertFalse(UpgradeLogic.isAllowedContentType(null));
    }

    @Test
    public void downloadFileNameUsesBuild() {
        assertEquals("bilibili_110000.apk", UpgradeLogic.downloadFileName(info(1, 0)));
        Models.BiliUpgradeInfoV2 noBuild = info(1, 0);
        noBuild.build = 0;
        assertEquals("bilibili.apk", UpgradeLogic.downloadFileName(noBuild));
        assertEquals("bilibili.apk", UpgradeLogic.downloadFileName(null));
    }
}
