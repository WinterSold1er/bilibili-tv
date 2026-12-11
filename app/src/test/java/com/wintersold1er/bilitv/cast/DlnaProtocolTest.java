package com.wintersold1er.bilitv.cast;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * {@link DlnaProtocol} 纯函数单测：UDN 派生、HH:MM:SS 解析/格式化、
 * XML 转义、MIME/protocolInfo/DIDL。边界：空值、非法格式、溢出钳制。
 */
public class DlnaProtocolTest {

    // ---------------------------------------------------------------- UDN

    @Test
    public void udnFromAndroidId_deterministicAndUuidFormat() {
        String udn1 = DlnaProtocol.udnFromAndroidId("abc123");
        String udn2 = DlnaProtocol.udnFromAndroidId("abc123");
        assertEquals("同一 ANDROID_ID 派生稳定 UDN", udn1, udn2);
        assertTrue("uuid: 前缀", udn1.startsWith("uuid:"));
        assertEquals("uuid 段 36 字符", 36, udn1.substring(5).length());
        // 标准 UUID 字符集（8-4-4-4-12）
        assertTrue(udn1.substring(5).matches(
                "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"));
    }

    @Test
    public void udnFromAndroidId_differentSeedsDiffer() {
        assertNotEquals(DlnaProtocol.udnFromAndroidId("seed-a"),
                DlnaProtocol.udnFromAndroidId("seed-b"));
    }

    @Test
    public void udnFromAndroidId_nullAndEmpty_fallbackRandom() {
        String fromNull = DlnaProtocol.udnFromAndroidId(null);
        String fromEmpty = DlnaProtocol.udnFromAndroidId("");
        assertNotNull(fromNull);
        assertNotNull(fromEmpty);
        assertTrue(fromNull.startsWith("uuid:"));
        assertTrue(fromEmpty.startsWith("uuid:"));
    }

    // ---------------------------------------------------------------- HH:MM:SS 格式化

    @Test
    public void formatMillisToHms_basic() {
        assertEquals("00:00:00", DlnaProtocol.formatMillisToHms(0));
        assertEquals("00:00:01", DlnaProtocol.formatMillisToHms(1_234));
        assertEquals("00:01:30", DlnaProtocol.formatMillisToHms(90_000));
        assertEquals("01:00:00", DlnaProtocol.formatMillisToHms(3_600_000));
        assertEquals("12:34:56", DlnaProtocol.formatMillisToHms(
                (12 * 3600 + 34 * 60 + 56) * 1000L));
    }

    @Test
    public void formatMillisToHms_negativeClampedToZero() {
        assertEquals("00:00:00", DlnaProtocol.formatMillisToHms(-1));
        assertEquals("00:00:00", DlnaProtocol.formatMillisToHms(-999_999));
    }

    @Test
    public void formatMillisToHms_overflowCapped() {
        // 99:59:59 钳顶（官方 didlFormatTimeStamp 同口径）
        assertEquals("99:59:59", DlnaProtocol.formatMillisToHms(Long.MAX_VALUE));
        assertEquals("99:59:59", DlnaProtocol.formatMillisToHms(
                (100 * 3600L) * 1000L));
    }

    // ---------------------------------------------------------------- HH:MM:SS 解析

    @Test
    public void parseHmsToMillis_basic() {
        assertEquals(0, DlnaProtocol.parseHmsToMillis("00:00:00"));
        assertEquals(1_000, DlnaProtocol.parseHmsToMillis("00:00:01"));
        assertEquals(61_000, DlnaProtocol.parseHmsToMillis("00:01:01"));
        assertEquals(3_600_000, DlnaProtocol.parseHmsToMillis("01:00:00"));
        assertEquals((12 * 3600 + 34 * 60 + 56) * 1000L,
                DlnaProtocol.parseHmsToMillis("12:34:56"));
    }

    @Test
    public void parseHmsToMillis_fractional() {
        assertEquals(1_500, DlnaProtocol.parseHmsToMillis("00:00:01.5"));
        assertEquals(1_234, DlnaProtocol.parseHmsToMillis("00:00:01.234"));
        // 超 3 位小数截断
        assertEquals(1_234, DlnaProtocol.parseHmsToMillis("00:00:01.2345"));
        assertEquals(1_000, DlnaProtocol.parseHmsToMillis("00:00:01.000"));
    }

    @Test
    public void parseHmsToMillis_invalidReturnsMinusOne() {
        assertNull2(DlnaProtocol.parseHmsToMillis(null));
        assertNull2(DlnaProtocol.parseHmsToMillis(""));
        assertNull2(DlnaProtocol.parseHmsToMillis("   "));
        assertNull2(DlnaProtocol.parseHmsToMillis("NOT_IMPLEMENTED"));
        assertNull2(DlnaProtocol.parseHmsToMillis("1:2"));          // 两段
        assertNull2(DlnaProtocol.parseHmsToMillis("1:2:3:4"));       // 四段
        assertNull2(DlnaProtocol.parseHmsToMillis("abc:def:ghi"));
        assertNull2(DlnaProtocol.parseHmsToMillis("00:60:00"));      // 分越界
        assertNull2(DlnaProtocol.parseHmsToMillis("00:00:60"));      // 秒越界
        assertNull2(DlnaProtocol.parseHmsToMillis("100:00:00"));     // 时越界（>99）
        assertNull2(DlnaProtocol.parseHmsToMillis("000:00:00"));     // 超两位
        assertNull2(DlnaProtocol.parseHmsToMillis("00:00:01."));     // 空小数
        assertNull2(DlnaProtocol.parseHmsToMillis("00:00:01.x"));    // 非数字小数
        assertNull2(DlnaProtocol.parseHmsToMillis("-1:00:00"));      // 负号
    }

    @Test
    public void parseHmsToMillis_upperBounds() {
        assertEquals((99 * 3600 + 59 * 60 + 59) * 1000L,
                DlnaProtocol.parseHmsToMillis("99:59:59"));
    }

    @Test
    public void parseHmsToMillis_trimsWhitespace() {
        assertEquals(65_000, DlnaProtocol.parseHmsToMillis("  00:01:05 "));
    }

    private static void assertNull2(long value) {
        assertEquals("非法输入应返回 -1", -1L, value);
    }

    // ---------------------------------------------------------------- XML 转义

    @Test
    public void escapeXml_allEntities() {
        assertEquals("&amp;&lt;&gt;&quot;&apos;",
                DlnaProtocol.escapeXml("&<>\"'"));
        assertEquals("", DlnaProtocol.escapeXml(""));
        assertEquals("", DlnaProtocol.escapeXml(null));
        assertEquals("plain", DlnaProtocol.escapeXml("plain"));
    }

    @Test
    public void unescapeXml_roundTrip() {
        String original = "标题 <特殊> & \"引号\" 'apos' 中文";
        assertEquals(original, DlnaProtocol.unescapeXml(DlnaProtocol.escapeXml(original)));
    }

    @Test
    public void unescapeXml_numericEntities() {
        assertEquals("A", DlnaProtocol.unescapeXml("&#65;"));
        assertEquals("A", DlnaProtocol.unescapeXml("&#x41;"));
        assertEquals("A", DlnaProtocol.unescapeXml("&#X41;"));
        assertEquals("中", DlnaProtocol.unescapeXml("&#20013;"));
    }

    @Test
    public void unescapeXml_malformedKeptAsIs() {
        // 无分号/未知实体/超长实体名：原样保留（宽容）
        assertEquals("&amp", DlnaProtocol.unescapeXml("&amp"));
        assertEquals("&foo;", DlnaProtocol.unescapeXml("&foo;"));
        assertEquals("&", DlnaProtocol.unescapeXml("&"));
        assertNull(DlnaProtocol.unescapeXml(null));
    }

    // ---------------------------------------------------------------- MIME / protocolInfo

    @Test
    public void mimeFromUrl_byExtension() {
        assertEquals("application/x-mpegURL",
                DlnaProtocol.mimeFromUrl("http://a/b/index.m3u8"));
        assertEquals("video/mp4", DlnaProtocol.mimeFromUrl("http://a/b/video.mp4"));
        assertEquals("video/x-flv", DlnaProtocol.mimeFromUrl("http://a/b/x.flv"));
        assertEquals("audio/mpeg", DlnaProtocol.mimeFromUrl("http://a/b/s.mp3"));
        assertEquals("image/jpeg", DlnaProtocol.mimeFromUrl("http://a/b/p.jpg"));
    }

    @Test
    public void mimeFromUrl_queryAndEdgeCases() {
        // 查询参数不影响扩展名判定
        assertEquals("application/x-mpegURL",
                DlnaProtocol.mimeFromUrl("http://a/b/index.m3u8?sig=abc&expires=1"));
        // 无扩展名/点结尾/未知扩展 → video/mp4 兜底
        assertEquals("video/mp4", DlnaProtocol.mimeFromUrl("http://a/b/stream"));
        assertEquals("video/mp4", DlnaProtocol.mimeFromUrl("http://a/b/"));
        assertEquals("video/mp4", DlnaProtocol.mimeFromUrl("http://a/b/x.unknownext"));
        assertEquals("video/mp4", DlnaProtocol.mimeFromUrl(null));
        assertEquals("video/mp4", DlnaProtocol.mimeFromUrl(""));
    }

    @Test
    public void protocolInfoForUrl_httpGetFamily() {
        assertEquals("http-get:*:application/x-mpegURL:*",
                DlnaProtocol.protocolInfoForUrl("http://a/b/index.m3u8"));
        assertEquals("http-get:*:video/mp4:*",
                DlnaProtocol.protocolInfoForUrl("http://a/b/v.mp4"));
    }

    // ---------------------------------------------------------------- DIDL-Lite

    @Test
    public void buildDidlLite_structureAndEscaping() {
        String didl = DlnaProtocol.buildDidlLite("测试<标题>&", "http://a/b.mp4?x=1&y=2");
        assertTrue(didl.contains("<DIDL-Lite"));
        assertTrue("object.item.videoItem.movie",
                didl.contains("object.item.videoItem.movie"));
        assertTrue("标题转义", didl.contains("测试&lt;标题&gt;&amp;"));
        assertTrue("URL 转义", didl.contains("http://a/b.mp4?x=1&amp;y=2"));
        assertTrue("protocolInfo 注入", didl.contains("http-get:*:video/mp4:*"));
        // 反转义还原
        assertEquals("测试<标题>&", SoapMessage.didlTitleOf(didl));
        assertEquals("http://a/b.mp4?x=1&y=2", SoapMessage.didlFirstResUrlOf(didl));
    }

    @Test
    public void buildDidlLite_nullTitleFallsBackToFriendlyName() {
        String didl = DlnaProtocol.buildDidlLite(null, "http://a/b.mp4");
        assertTrue(didl.contains(">" + DlnaProtocol.FRIENDLY_NAME + "</dc:title>"));
    }

    @Test
    public void buildDidlLite_emptyUrlStillValid() {
        String didl = DlnaProtocol.buildDidlLite("t", "");
        assertTrue(didl.contains("<res"));
        assertTrue(didl.contains("</res>"));
    }

    // ---------------------------------------------------------------- 常量口径

    @Test
    public void constants_matchOfficialForensics() {
        // note#807 取证口径（libnirvana.so）
        assertEquals("239.255.255.250", DlnaProtocol.SSDP_GROUP);
        assertEquals(1900, DlnaProtocol.SSDP_PORT);
        assertEquals("urn:schemas-upnp-org:device:MediaRenderer:1",
                DlnaProtocol.DEVICE_TYPE);
        assertEquals("/bilibili/description.xml", DlnaProtocol.DESCRIPTION_PATH);
        // 实测纠正（note#843）：官方 friendlyName 默认 "我的小电视"；
        // "云视听小电视" 是 modelDescription，不是 friendlyName
        assertEquals("我的小电视", DlnaProtocol.FRIENDLY_NAME);
        assertEquals("云视听小电视", DlnaProtocol.MODEL_DESCRIPTION);
        assertEquals("Bilibili Inc.", DlnaProtocol.MANUFACTURER);
        assertEquals("https://bilibili.com/", DlnaProtocol.MANUFACTURER_URL);
        assertEquals("https://app.bilibili.com/", DlnaProtocol.MODEL_URL);
        // 私有字段实测常量（note#843）
        assertEquals("12157011", DlnaProtocol.CONFIG_ID);
        assertEquals("1024", DlnaProtocol.MODEL_NUMBER);
        assertEquals("1024", DlnaProtocol.SERIAL_NUMBER);
        assertEquals("master", DlnaProtocol.CHANNEL_NAME_DEFAULT);
        assertEquals("urn:app-bilibili-com:service:NirvanaControl:3",
                DlnaProtocol.NIRVANA_CONTROL_TYPE);
        assertEquals("urn:app-bilibili-com:serviceId:NirvanaControl",
                DlnaProtocol.NIRVANA_CONTROL_SERVICE_ID);
    }

    @Test
    public void servicePath_officialPattern() {
        // 实测路径模式 /bilibili/<Svc>/<UDN裸hex>/scpd.xml|control.xml|event.xml
        assertEquals("/bilibili/AVTransport/hex123/scpd.xml",
                DlnaProtocol.scpdPath("AVTransport", "hex123"));
        assertEquals("/bilibili/NirvanaControl/hex123/control.xml",
                DlnaProtocol.controlPath("NirvanaControl", "hex123"));
        assertEquals("/bilibili/RenderingControl/hex123/event.xml",
                DlnaProtocol.eventPath("RenderingControl", "hex123"));
        assertEquals("hex123", DlnaProtocol.udnBare("uuid:hex123"));
        assertEquals("hex123", DlnaProtocol.udnBare("hex123"));
        DlnaProtocol.ServicePath sp =
                DlnaProtocol.parseServicePath("/bilibili/AVTransport/hex123/scpd.xml");
        assertNotNull(sp);
        assertEquals("AVTransport", sp.svcFolder);
        assertEquals("hex123", sp.udnBare);
        assertEquals("scpd.xml", sp.file);
        assertEquals(DlnaProtocol.AV_TRANSPORT_TYPE,
                DlnaProtocol.serviceTypeOfFolder("AVTransport"));
        assertEquals(DlnaProtocol.NIRVANA_CONTROL_TYPE,
                DlnaProtocol.serviceTypeOfFolder("NirvanaControl"));
        // 非法路径 → null
        assertNull(DlnaProtocol.parseServicePath("/bilibili/Unknown/svc.xml"));
        assertNull(DlnaProtocol.parseServicePath("/bilibili/AVTransport/hex/scpdX.xml"));
        assertNull(DlnaProtocol.parseServicePath("/bilibili/AVTransport/hex/a/b"));
        assertNull(DlnaProtocol.parseServicePath("/other/path"));
        assertNull(DlnaProtocol.parseServicePath(null));
    }

    @Test
    public void stateConstants_upnpVocabulary() {
        assertEquals("STOPPED", DlnaProtocol.STATE_STOPPED);
        assertEquals("PLAYING", DlnaProtocol.STATE_PLAYING);
        assertEquals("PAUSED_PLAYBACK", DlnaProtocol.STATE_PAUSED_PLAYBACK);
        assertEquals("TRANSITIONING", DlnaProtocol.STATE_TRANSITIONING);
        assertFalse(DlnaProtocol.STATE_STOPPED.isEmpty());
    }
}
