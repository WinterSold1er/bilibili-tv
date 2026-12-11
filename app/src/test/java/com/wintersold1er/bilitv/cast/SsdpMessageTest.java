package com.wintersold1er.bilitv.cast;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * {@link SsdpMessage} 纯函数单测：M-SEARCH 解析（ST/MAN/MX、\n 换行宽容）、
 * 应答决策、USN 层级、延迟上界、应答/alive/byebye 报文构造。
 */
public class SsdpMessageTest {

    // ---------------------------------------------------------------- M-SEARCH 解析

    @Test
    public void parseMSearch_standard() {
        String raw = "M-SEARCH * HTTP/1.1\r\n"
                + "HOST: 239.255.255.250:1900\r\n"
                + "MAN: \"ssdp:discover\"\r\n"
                + "MX: 3\r\n"
                + "ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n"
                + "\r\n";
        SsdpMessage.MSearch m = SsdpMessage.parseMSearch(raw);
        assertNotNull(m);
        assertEquals("urn:schemas-upnp-org:device:MediaRenderer:1", m.st);
        assertEquals("\"ssdp:discover\"", m.man);
        assertEquals(3, m.mx);
    }

    @Test
    public void parseMSearch_lfOnlyLineEndings() {
        // 部分控制点栈用 \n 换行：宽容接受
        String raw = "M-SEARCH * HTTP/1.1\n"
                + "HOST: 239.255.255.250:1900\n"
                + "ST: upnp:rootdevice\n"
                + "MX: 2\n";
        SsdpMessage.MSearch m = SsdpMessage.parseMSearch(raw);
        assertNotNull(m);
        assertEquals("upnp:rootdevice", m.st);
        assertEquals(2, m.mx);
    }

    @Test
    public void parseMSearch_missingStReturnsNull() {
        assertNull(SsdpMessage.parseMSearch(
                "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n\r\n"));
        assertNull(SsdpMessage.parseMSearch(
                "M-SEARCH * HTTP/1.1\r\nST:\r\n\r\n"));
    }

    @Test
    public void parseMSearch_nonMSearchReturnsNull() {
        assertNull(SsdpMessage.parseMSearch(
                "NOTIFY * HTTP/1.1\r\nNTS: ssdp:alive\r\n\r\n"));
        assertNull(SsdpMessage.parseMSearch(null));
        assertNull(SsdpMessage.parseMSearch(""));
    }

    @Test
    public void parseMSearch_mxDefaultsAndClamps() {
        // MX 缺失 → 3
        SsdpMessage.MSearch m1 = SsdpMessage.parseMSearch(
                "M-SEARCH * HTTP/1.1\r\nST: ssdp:all\r\n\r\n");
        assertEquals(3, m1.mx);
        // MX 非法数字 → 3
        SsdpMessage.MSearch m2 = SsdpMessage.parseMSearch(
                "M-SEARCH * HTTP/1.1\r\nST: ssdp:all\r\nMX: abc\r\n\r\n");
        assertEquals(3, m2.mx);
        // MX 负值 → 0
        SsdpMessage.MSearch m3 = SsdpMessage.parseMSearch(
                "M-SEARCH * HTTP/1.1\r\nST: ssdp:all\r\nMX: -5\r\n\r\n");
        assertEquals(0, m3.mx);
        // MX 超大 → 钳 120
        SsdpMessage.MSearch m4 = SsdpMessage.parseMSearch(
                "M-SEARCH * HTTP/1.1\r\nST: ssdp:all\r\nMX: 99999\r\n\r\n");
        assertEquals(120, m4.mx);
    }

    // ---------------------------------------------------------------- 应答决策

    @Test
    public void shouldRespond_ownTypes() {
        assertTrue(SsdpMessage.shouldRespond("ssdp:all"));
        assertTrue(SsdpMessage.shouldRespond("upnp:rootdevice"));
        assertTrue(SsdpMessage.shouldRespond(DlnaProtocol.DEVICE_TYPE));
        assertTrue(SsdpMessage.shouldRespond(DlnaProtocol.DLNA_DEVICE_TYPE));
        assertTrue(SsdpMessage.shouldRespond(DlnaProtocol.AV_TRANSPORT_TYPE));
        assertTrue(SsdpMessage.shouldRespond(DlnaProtocol.CONNECTION_MANAGER_TYPE));
        assertTrue(SsdpMessage.shouldRespond(DlnaProtocol.RENDERING_CONTROL_TYPE));
    }

    @Test
    public void shouldRespond_foreignTypesFalse() {
        assertFalse(SsdpMessage.shouldRespond("urn:schemas-upnp-org:device:MediaServer:1"));
        assertFalse(SsdpMessage.shouldRespond("urn:schemas-upnp-org:device:InternetGatewayDevice:1"));
        assertFalse(SsdpMessage.shouldRespond(""));
        assertFalse(SsdpMessage.shouldRespond(null));
        assertFalse(SsdpMessage.shouldRespond("ssdp:unknown"));
    }

    // ---------------------------------------------------------------- USN 层级

    @Test
    public void usnFor_deviceAndRootdevice() {
        String udn = "12345678-1234-1234-1234-1234567890ab";
        assertEquals("uuid:" + udn, SsdpMessage.usnFor(udn, "ssdp:all"));
        assertEquals("uuid:" + udn, SsdpMessage.usnFor(udn, DlnaProtocol.DEVICE_TYPE));
        assertEquals("uuid:" + udn + "::upnp:rootdevice",
                SsdpMessage.usnFor(udn, "upnp:rootdevice"));
    }

    @Test
    public void usnFor_serviceType() {
        String udn = "abcd";
        assertEquals("uuid:" + udn + "::" + DlnaProtocol.AV_TRANSPORT_TYPE,
                SsdpMessage.usnFor(udn, DlnaProtocol.AV_TRANSPORT_TYPE));
    }

    // ---------------------------------------------------------------- 延迟上界

    @Test
    public void randomDelayCeiling_clampedTo3s() {
        assertEquals(0, SsdpMessage.randomDelayCeilingMillis(0));
        assertEquals(1000, SsdpMessage.randomDelayCeilingMillis(1));
        assertEquals(3000, SsdpMessage.randomDelayCeilingMillis(3));
        // 畸形大 MX 钳到 3s（防拖死应答线程）
        assertEquals(3000, SsdpMessage.randomDelayCeilingMillis(120));
        assertEquals(0, SsdpMessage.randomDelayCeilingMillis(-1));
    }

    // ---------------------------------------------------------------- 应答构造

    @Test
    public void buildResponse_headerSet() {
        String udn = "uuid:deadbeef-0000-0000-0000-000000000001";
        String location = "http://192.168.1.5:18080/bilibili/description.xml";
        String resp = SsdpMessage.buildResponse(udn, location,
                DlnaProtocol.DEVICE_TYPE);
        assertTrue(resp.startsWith("HTTP/1.1 200 OK\r\n"));
        // 官方实测 max-age=30（pcap 取证）
        assertTrue(resp.contains("CACHE-CONTROL: max-age=" + DlnaProtocol.SSDP_CACHE_MAX_AGE + "\r\n"));
        assertEquals(30, DlnaProtocol.SSDP_CACHE_MAX_AGE);
        assertTrue("ST 回显", resp.contains("ST: " + DlnaProtocol.DEVICE_TYPE + "\r\n"));
        assertTrue("USN 设备层级", resp.contains("USN: uuid:deadbeef-0000-0000-0000-000000000001\r\n"));
        assertTrue(resp.contains("EXT:\r\n"));
        assertTrue(resp.contains("LOCATION: " + location + "\r\n"));
        assertTrue(resp.contains("SERVER: " + DlnaProtocol.SERVER + "\r\n"));
        assertTrue(resp.contains("BOOTID.UPNP.ORG: 1\r\n"));
        assertTrue(resp.contains("CONFIGID.UPNP.ORG: 1\r\n"));
        assertTrue(resp.contains("DATE: "));
        assertTrue("以空行结束", resp.endsWith("\r\n\r\n"));
    }

    @Test
    public void buildResponse_rootdeviceUsnEcho() {
        String resp = SsdpMessage.buildResponse("uuid:x1", "http://h/l.xml",
                "upnp:rootdevice");
        assertTrue(resp.contains("ST: upnp:rootdevice\r\n"));
        assertTrue(resp.contains("USN: uuid:x1::upnp:rootdevice\r\n"));
    }

    @Test
    public void buildResponse_udnWithPrefixNotDoubled() {
        // 传入已带 uuid: 前缀的 UDN 不应产生 "uuid:uuid:"
        String resp = SsdpMessage.buildResponse("uuid:abc", "http://h/l.xml", "ssdp:all");
        assertFalse(resp.contains("uuid:uuid:"));
        assertTrue(resp.contains("USN: uuid:abc\r\n"));
    }

    @Test
    public void buildAliveNotifies_sevenPacketsObservedSet() {
        // 官方实测（pcap）：每次 alive 广播 7 条 NOTIFY——rootdevice/裸 uuid/
        // 设备类型/四服务（含私有 NirvanaControl:3）
        java.util.List<String> notifies = SsdpMessage.buildAliveNotifies("uuid:abc",
                "http://192.168.1.5:18080/bilibili/description.xml");
        assertEquals(7, notifies.size());
        String joined = String.join("\n", notifies);
        assertTrue(joined.contains("NT: upnp:rootdevice\r\n"));
        assertTrue(joined.contains("USN: uuid:abc::upnp:rootdevice\r\n"));
        // 裸 uuid 条目：USN 无 :: 后缀
        assertTrue(joined.contains("NT: uuid:abc\r\n"));
        assertTrue(joined.contains("USN: uuid:abc\r\n"));
        assertTrue(joined.contains("NT: " + DlnaProtocol.DEVICE_TYPE + "\r\n"));
        assertTrue(joined.contains("NT: " + DlnaProtocol.NIRVANA_CONTROL_TYPE + "\r\n"));
        assertTrue(joined.contains("USN: uuid:abc::" + DlnaProtocol.NIRVANA_CONTROL_TYPE + "\r\n"));
        // 每条报文头集完整
        for (String notify : notifies) {
            assertTrue(notify.startsWith("NOTIFY * HTTP/1.1\r\n"));
            assertTrue(notify.contains("HOST: 239.255.255.250:1900\r\n"));
            assertTrue(notify.contains("NTS: ssdp:alive\r\n"));
            assertTrue(notify.contains(
                    "LOCATION: http://192.168.1.5:18080/bilibili/description.xml\r\n"));
            assertTrue(notify.endsWith("\r\n\r\n"));
        }
    }

    @Test
    public void shouldRespond_nirvanaControlService() {
        // 官方设备 advertise NirvanaControl:3，M-SEARCH 该目标也应答
        assertTrue(SsdpMessage.shouldRespond(DlnaProtocol.NIRVANA_CONTROL_TYPE));
        String resp = SsdpMessage.buildResponse("uuid:abc", "http://h/l.xml",
                DlnaProtocol.NIRVANA_CONTROL_TYPE);
        assertTrue(resp.contains("USN: uuid:abc::" + DlnaProtocol.NIRVANA_CONTROL_TYPE + "\r\n"));
    }

    // ---------------------------------------------------------------- byebye 构造

    @Test
    public void buildByebyeNotifies_sevenPacketsNtsUsnHierarchy() {
        // UPnP DA §1.3.2：下线主动 byebye。报文集 7 条，NTS 必须为 ssdp:byebye
        java.util.List<String> notifies = SsdpMessage.buildByebyeNotifies("uuid:abc");
        assertEquals(7, notifies.size());
        String joined = String.join("\n", notifies);
        // USN/NT 层级与 alive 一致：rootdevice / 裸 uuid（无 :: 后缀）/ 设备类型 / 四服务
        assertTrue(joined.contains("NT: upnp:rootdevice\r\n"));
        assertTrue(joined.contains("USN: uuid:abc::upnp:rootdevice\r\n"));
        assertTrue(joined.contains("NT: uuid:abc\r\n"));
        assertTrue(joined.contains("USN: uuid:abc\r\n"));
        assertTrue(joined.contains("NT: " + DlnaProtocol.DEVICE_TYPE + "\r\n"));
        assertTrue(joined.contains("USN: uuid:abc::" + DlnaProtocol.DEVICE_TYPE + "\r\n"));
        assertTrue(joined.contains("NT: " + DlnaProtocol.AV_TRANSPORT_TYPE + "\r\n"));
        assertTrue(joined.contains("NT: " + DlnaProtocol.RENDERING_CONTROL_TYPE + "\r\n"));
        assertTrue(joined.contains("NT: " + DlnaProtocol.CONNECTION_MANAGER_TYPE + "\r\n"));
        assertTrue(joined.contains("NT: " + DlnaProtocol.NIRVANA_CONTROL_TYPE + "\r\n"));
        assertTrue(joined.contains("USN: uuid:abc::" + DlnaProtocol.NIRVANA_CONTROL_TYPE + "\r\n"));
        for (String notify : notifies) {
            assertTrue("NTS 必须为 ssdp:byebye", notify.contains("NTS: ssdp:byebye\r\n"));
            assertFalse("不得出现 ssdp:alive 残留", notify.contains("ssdp:alive"));
        }
    }

    @Test
    public void buildByebyeNotifies_noLocationNoCacheControl() {
        // byebye 不带 LOCATION（地址不可达/即将下线）与 CACHE-CONTROL（下线
        // 声明不承载缓存语义）；其余头集与 alive 同风格（HOST/SERVER/BOOTID/CONFIGID）
        java.util.List<String> notifies = SsdpMessage.buildByebyeNotifies(
                "uuid:deadbeef-0000-0000-0000-000000000001");
        for (String notify : notifies) {
            assertTrue(notify.startsWith("NOTIFY * HTTP/1.1\r\n"));
            assertTrue(notify.contains("HOST: 239.255.255.250:1900\r\n"));
            assertFalse("byebye 不得携带 LOCATION", notify.contains("LOCATION"));
            assertFalse("byebye 不得携带 CACHE-CONTROL", notify.contains("CACHE-CONTROL"));
            assertTrue(notify.contains("SERVER: " + DlnaProtocol.SERVER + "\r\n"));
            assertTrue(notify.contains("BOOTID.UPNP.ORG: 1\r\n"));
            assertTrue(notify.contains("CONFIGID.UPNP.ORG: 1\r\n"));
            assertTrue("以空行结束", notify.endsWith("\r\n\r\n"));
        }
    }

    @Test
    public void buildByebyeNotifies_ntUsnIdenticalToAlivePerPacket() {
        // 逐条对照：byebye 与 alive 同序同构，仅 NTS 与 LOCATION/CACHE-CONTROL 差异
        String udn = "uuid:deadbeef-0000-0000-0000-000000000001";
        String location = "http://192.168.1.5:18080/bilibili/description.xml";
        java.util.List<String> alive = SsdpMessage.buildAliveNotifies(udn, location);
        java.util.List<String> byebye = SsdpMessage.buildByebyeNotifies(udn);
        assertEquals(alive.size(), byebye.size());
        for (int i = 0; i < byebye.size(); i++) {
            assertEquals("第 " + i + " 条 NT 与 alive 一致",
                    headerOf(alive.get(i), "NT"), headerOf(byebye.get(i), "NT"));
            assertEquals("第 " + i + " 条 USN 与 alive 一致",
                    headerOf(alive.get(i), "USN"), headerOf(byebye.get(i), "USN"));
            assertEquals("NTS 为 byebye", "ssdp:byebye", headerOf(byebye.get(i), "NTS"));
            assertEquals("alive NTS 对照", "ssdp:alive", headerOf(alive.get(i), "NTS"));
        }
    }

    @Test
    public void buildByebyeNotifies_udnPrefixNotDoubled() {
        // 传入已带 uuid: 前缀的 UDN 不应产生 "uuid:uuid:"；与裸 uuid 输入等价
        java.util.List<String> withPrefix = SsdpMessage.buildByebyeNotifies("uuid:abc");
        java.util.List<String> bare = SsdpMessage.buildByebyeNotifies("abc");
        assertEquals(withPrefix, bare);
        for (String notify : withPrefix) {
            assertFalse(notify.contains("uuid:uuid:"));
        }
        assertTrue(withPrefix.get(0).contains("USN: uuid:abc::upnp:rootdevice\r\n"));
    }

    /** 从报文中提取指定头的值（大小写不敏感；缺失返回 null）。测试辅助。 */
    private static String headerOf(String packet, String name) {
        for (String line : packet.split("\r\n")) {
            int colon = line.indexOf(':');
            if (colon > 0 && line.substring(0, colon).trim().equalsIgnoreCase(name)) {
                return line.substring(colon + 1).trim();
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- DATE 格式

    @Test
    public void rfc1123Gmt_format() {
        String date = SsdpMessage.rfc1123Gmt(new java.util.Date(0L));
        // Unix 纪元 = Thu, 01 Jan 1970 00:00:00 GMT
        assertEquals("Thu, 01 Jan 1970 00:00:00 GMT", date);
    }
}
