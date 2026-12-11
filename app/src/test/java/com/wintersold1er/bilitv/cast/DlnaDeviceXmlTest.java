package com.wintersold1er.bilitv.cast;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.w3c.dom.Document;
import org.xml.sax.InputSource;

import java.io.StringReader;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

/**
 * {@link DlnaDeviceXml} 构造单测：设备描述/三份 SCPD 的 XML well-formed 性
 * （JDK DocumentBuilder 真实解析）+ 官方取证字段口径（note#807）。
 */
public class DlnaDeviceXmlTest {

    private static final String UDN = "uuid:12345678-1234-1234-1234-1234567890ab";
    private static final String UDN_BARE = "12345678-1234-1234-1234-1234567890ab";

    private static DlnaDeviceXml.DeviceParams params() {
        return new DlnaDeviceXml.DeviceParams(
                "我的小电视", "TestModel", "TestBrand",
                30, 10010, "master", 0, "12157011");
    }

    private static Document parse(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        // 单测仅验结构：禁外部实体（安全默认）
        factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        DocumentBuilder builder = factory.newDocumentBuilder();
        return builder.parse(new InputSource(new StringReader(xml)));
    }

    // ---------------------------------------------------------------- 设备描述

    @Test
    public void description_wellFormed() throws Exception {
        assertNotNull(parse(DlnaDeviceXml.buildDescription(UDN, params())));
    }

    @Test
    public void description_officialFieldSet() {
        String xml = DlnaDeviceXml.buildDescription(UDN, params());
        // note#807 取证字段（libnirvana.so NvaMediaRendererDevice.cpp）
        assertTrue(xml.contains("urn:schemas-upnp-org:device:MediaRenderer:1"));
        assertTrue(xml.contains(">我的小电视<"));
        assertTrue(xml.contains(">Bilibili Inc.<"));
        assertTrue(xml.contains(">https://bilibili.com/<"));
        assertTrue(xml.contains(">https://app.bilibili.com/<"));
        assertTrue("modelDescription 云视听小电视（实测）", xml.contains(">云视听小电视<"));
        assertTrue("UDN 为 device 子元素（AddChildText(device,...) 实证）",
                xml.contains("<UDN>" + UDN + "</UDN>"));
        // 实测 quirk：X_DLNADOC/X_DLNACAP 元素上重复内联 xmlns:dlna 声明
        assertTrue(xml.contains("<dlna:X_DLNADOC xmlns:dlna=\"urn:schemas-dlna-org:device-1-0\">DMR-1.50</dlna:X_DLNADOC>"));
        assertTrue(xml.contains("<dlna:X_DLNACAP xmlns:dlna=\"urn:schemas-dlna-org:device-1-0\">playcontainer-1-0</dlna:X_DLNACAP>"));
        assertTrue(xml.contains("urn:schemas-upnp-org:device-1-0"));
        assertTrue(xml.contains("urn:schemas-dlna-org:device-1-0"));
        // root configId 属性（实测常量）
        assertTrue(xml.contains("configId=\"12157011\""));
        // 私有字段（实测，note#843）：位于 modelName 与 modelURL 之间
        assertTrue(xml.contains("<X_brandName>TestBrand</X_brandName>"));
        assertTrue(xml.contains("<hostVersion>30</hostVersion>"));
        assertTrue(xml.contains("<modelNumber>1024</modelNumber>"));
        assertTrue(xml.contains("<serialNumber>1024</serialNumber>"));
        assertTrue(xml.contains("<ottVersion>10010</ottVersion>"));
        assertTrue(xml.contains("<channelName>master</channelName>"));
        assertTrue(xml.contains("<capability>0</capability>"));
        // 字段序（实测）：X_brandName 在 modelName 后、modelURL 前
        int iModelName = xml.indexOf("<modelName>");
        int iBrand = xml.indexOf("<X_brandName>");
        int iCap = xml.indexOf("<capability>");
        int iModelUrl = xml.indexOf("<modelURL>");
        assertTrue(iModelName < iBrand && iBrand < iCap && iCap < iModelUrl);
    }

    @Test
    public void description_serviceListComplete() {
        String xml = DlnaDeviceXml.buildDescription(UDN, params());
        // 四服务（实测顺序：AVTransport → RenderingControl → ConnectionManager →
        // NirvanaControl）；URL 为相对路径官方模式 /bilibili/<Svc>/<UDN裸hex>/<file>
        assertTrue(xml.contains(DlnaProtocol.AV_TRANSPORT_TYPE));
        assertTrue(xml.contains(DlnaProtocol.CONNECTION_MANAGER_TYPE));
        assertTrue(xml.contains(DlnaProtocol.RENDERING_CONTROL_TYPE));
        assertTrue(xml.contains(DlnaProtocol.NIRVANA_CONTROL_TYPE));
        assertTrue("serviceId 私有口径（实测）",
                xml.contains(DlnaProtocol.NIRVANA_CONTROL_SERVICE_ID));
        assertTrue(xml.contains("/bilibili/AVTransport/" + UDN_BARE + "/scpd.xml"));
        assertTrue(xml.contains("/bilibili/AVTransport/" + UDN_BARE + "/control.xml"));
        assertTrue(xml.contains("/bilibili/AVTransport/" + UDN_BARE + "/event.xml"));
        assertTrue(xml.contains("/bilibili/RenderingControl/" + UDN_BARE + "/scpd.xml"));
        assertTrue(xml.contains("/bilibili/ConnectionManager/" + UDN_BARE + "/scpd.xml"));
        assertTrue(xml.contains("/bilibili/NirvanaControl/" + UDN_BARE + "/scpd.xml"));
        // 相对路径：不含 http:// 前缀
        assertFalse("服务 URL 应为相对路径", xml.contains("<SCPDURL>http://"));
        assertTrue("serviceId 官方口径 urn:upnp-org:serviceId:X",
                xml.contains("urn:upnp-org:serviceId:AVTransport"));
        assertEquals("四个 service 节点", 4, countOccurrences(xml, "<service>"));
    }

    @Test
    public void description_udnEscaped() throws Exception {
        // UDN 含特殊字符时不破坏结构（防御）
        String xml = DlnaDeviceXml.buildDescription("uuid:a&b", params());
        assertTrue(xml.contains("<UDN>uuid:a&amp;b</UDN>"));
        assertNotNull(parse(xml));
    }

    // ---------------------------------------------------------------- AVTransport SCPD

    @Test
    public void avTransportScpd_wellFormed() throws Exception {
        assertNotNull(parse(DlnaDeviceXml.buildAvTransportScpd()));
    }

    @Test
    public void avTransportScpd_actionCoverage() {
        String xml = DlnaDeviceXml.buildAvTransportScpd();
        // 任务 MVP 列表 + 官方 GetTransportSettings/SetPlayMode
        for (String action : new String[]{
                "SetAVTransportURI", "Play", "Pause", "Stop", "Seek",
                "GetPositionInfo", "GetTransportInfo", "GetMediaInfo",
                "GetTransportSettings", "GetCurrentTransportActions", "SetPlayMode"}) {
            assertTrue("缺少动作 " + action, xml.contains("<name>" + action + "</name>"));
        }
        // 未实现动作不声明（控制点调用将得 401 而非误判可用）
        assertTrue(!xml.contains("<name>Next</name>"));
        assertTrue(!xml.contains("<name>Previous</name>"));
        assertTrue(!xml.contains("<name>GetDeviceCapabilities</name>"));
    }

    @Test
    public void avTransportScpd_officialOutputArgNames() {
        String xml = DlnaDeviceXml.buildAvTransportScpd();
        // 官方出参命名（smali bl/g.smali 实证）：手机控制点按名解析
        assertTrue(xml.contains("<name>CurrentTransportState</name>"));
        assertTrue(xml.contains("<name>CurrentTransportStatus</name>"));
        assertTrue(xml.contains("<name>CurrentSpeed</name>"));
        assertTrue(xml.contains("<name>MediaDuration</name>"));
        // GetPositionInfo 标准出参
        for (String arg : new String[]{"Track", "TrackDuration", "TrackMetaData",
                "TrackURI", "RelTime", "AbsTime", "RelCount", "AbsCount"}) {
            assertTrue(xml.contains("<name>" + arg + "</name>"));
        }
        // Seek 入参 Unit/Target
        assertTrue(xml.contains("<name>Unit</name>"));
        assertTrue(xml.contains("<name>Target</name>"));
    }

    @Test
    public void avTransportScpd_stateVariables() {
        String xml = DlnaDeviceXml.buildAvTransportScpd();
        assertTrue(xml.contains("<name>TransportState</name>"));
        assertTrue(xml.contains("<name>AVTransportURI</name>"));
        assertTrue(xml.contains("<name>A_ARG_TYPE_InstanceID</name>"));
        assertTrue("TransportState allowedValueList",
                xml.contains("<allowedValue>PLAYING</allowedValue>"));
    }

    // ---------------------------------------------------------------- ConnectionManager SCPD

    @Test
    public void connectionManagerScpd_wellFormedAndCoverage() throws Exception {
        String xml = DlnaDeviceXml.buildConnectionManagerScpd();
        assertNotNull(parse(xml));
        assertTrue(xml.contains("<name>GetProtocolInfo</name>"));
        assertTrue(xml.contains("<name>GetCurrentConnectionIDs</name>"));
        assertTrue(xml.contains("<name>Source</name>"));
        assertTrue(xml.contains("<name>Sink</name>"));
        assertTrue(xml.contains("<name>CurrentConnectionIDs</name>"));
    }

    // ---------------------------------------------------------------- RenderingControl SCPD

    @Test
    public void renderingControlScpd_wellFormedAndCoverage() throws Exception {
        String xml = DlnaDeviceXml.buildRenderingControlScpd();
        assertNotNull(parse(xml));
        for (String action : new String[]{"GetMute", "SetMute", "GetVolume", "SetVolume"}) {
            assertTrue(xml.contains("<name>" + action + "</name>"));
        }
        assertTrue(xml.contains("<name>CurrentVolume</name>"));
        assertTrue(xml.contains("<name>CurrentMute</name>"));
        assertTrue(xml.contains("<name>DesiredVolume</name>"));
        assertTrue(xml.contains("<name>DesiredMute</name>"));
    }

    // ---------------------------------------------------------------- NirvanaControl SCPD（私有）

    @Test
    public void nirvanaControlScpd_wellFormed() throws Exception {
        assertNotNull(parse(DlnaDeviceXml.buildNirvanaControlScpd()));
    }

    @Test
    public void nirvanaControlScpd_eightActionsObserved() {
        String xml = DlnaDeviceXml.buildNirvanaControlScpd();
        // 实测抓取的 8 动作（官方 TV 端 SCPD 原文）
        for (String action : new String[]{
                "GetAppInfo", "LoginWithCode", "PrepareForMirrorProjection",
                "SetDanmakuSwitch", "AppendDanmaku", "GetPlayInfo",
                "GetAccountInfo", "SwitchQuality"}) {
            assertTrue("缺少动作 " + action, xml.contains("<name>" + action + "</name>"));
        }
        // 关键入参/出参名（实测）
        assertTrue(xml.contains("<name>PackageName</name>"));
        assertTrue(xml.contains("<name>CurrentSignedIn</name>"));
        assertTrue(xml.contains("<name>PushUrl</name>"));
        assertTrue(xml.contains("<name>DanmakuId</name>"));
        assertTrue(xml.contains("<name>VipInfo</name>"));
        assertTrue(xml.contains("<name>Qn</name>"));
    }

    @Test
    public void nirvanaControlScpd_observedStructure() {
        String xml = DlnaDeviceXml.buildNirvanaControlScpd();
        // 实测顺序：actionList 在前、serviceStateTable 在后（与标准三份 SCPD 相反）
        int iActions = xml.indexOf("<actionList>");
        int iStates = xml.indexOf("<serviceStateTable>");
        assertTrue(iActions >= 0 && iStates > iActions);
        // 5 状态变量，均 sendEvents="no"（实测）
        for (String sv : new String[]{"A_ARG_TYPE_UnlimitedString",
                "A_ARG_TYPE_UnlimitedInt", "A_ARG_TYPE_ScreenResolution",
                "SignedIn", "DanmakuSwitch"}) {
            assertTrue(xml.contains("<name>" + sv + "</name>"));
        }
        assertEquals("NirvanaControl 状态变量均不推事件",
                0, countOccurrences(xml, "sendEvents=\"yes\""));
        assertEquals(5, countOccurrences(xml, "sendEvents=\"no\""));
        // 数据类型（实测）：UnlimitedInt=i4、ScreenResolution=ui4、布尔状态变量
        assertTrue(xml.contains("<name>A_ARG_TYPE_UnlimitedInt</name><dataType>i4</dataType>"));
        assertTrue(xml.contains("<name>A_ARG_TYPE_ScreenResolution</name><dataType>ui4</dataType>"));
        assertTrue(xml.contains("<name>SignedIn</name><dataType>boolean</dataType>"));
    }

    // ---------------------------------------------------------------- 工具
    private static int countOccurrences(String haystack, String needle) {
        int count = 0;
        int idx = 0;
        while ((idx = haystack.indexOf(needle, idx)) >= 0) {
            count++;
            idx += needle.length();
        }
        return count;
    }
}
