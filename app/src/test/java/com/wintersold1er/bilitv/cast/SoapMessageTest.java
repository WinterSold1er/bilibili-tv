package com.wintersold1er.bilitv.cast;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * {@link SoapMessage} 纯函数单测：HTTP 请求解析、SOAPACTION/动作名/入参提取、
 * DIDL 提取、响应/fault 构造。边界：空体、畸形行、CDATA、实体、超长 URI。
 */
public class SoapMessageTest {

    // ---------------------------------------------------------------- HTTP 解析

    @Test
    public void parseHttpRequest_soapPost() {
        String raw = "POST /bilibili/control/AVTransport HTTP/1.1\r\n"
                + "HOST: 192.168.1.5:18080\r\n"
                + "Content-Type: text/xml; charset=\"utf-8\"\r\n"
                + "SOAPACTION: \"urn:schemas-upnp-org:service:AVTransport:1#Play\"\r\n"
                + "Content-Length: 10\r\n"
                + "\r\n"
                + "body-data!";
        SoapMessage.HttpRequest req = SoapMessage.parseHttpRequest(raw);
        assertNotNull(req);
        assertEquals("POST", req.method);
        assertEquals("/bilibili/control/AVTransport", req.path);
        assertEquals("body-data!", req.body);
        assertEquals("192.168.1.5:18080", req.header("HOST"));
        assertEquals("text/xml; charset=\"utf-8\"", req.header("content-type"));
        assertTrue(req.header("soapaction").contains("#Play"));
    }

    @Test
    public void parseHttpRequest_headersCaseInsensitive() {
        String raw = "GET /bilibili/description.xml HTTP/1.1\r\n"
                + "User-Agent: ControlPoint/1.0\r\n"
                + "Accept: */*\r\n"
                + "\r\n";
        SoapMessage.HttpRequest req = SoapMessage.parseHttpRequest(raw);
        assertNotNull(req);
        assertEquals("GET", req.method);
        assertEquals("/bilibili/description.xml", req.path);
        assertEquals("ControlPoint/1.0", req.header("user-agent"));
        assertEquals("", req.body);
    }

    @Test
    public void parseHttpRequest_garbageReturnsNull() {
        assertNull(SoapMessage.parseHttpRequest(null));
        assertNull(SoapMessage.parseHttpRequest(""));
        assertNull(SoapMessage.parseHttpRequest("garbage line\r\n\r\n"));
        // 小写方法名不匹配 [A-Z]+ 请求行
        assertNull(SoapMessage.parseHttpRequest("get /x HTTP/1.1\r\n\r\n"));
        // 非 HTTP 协议行
        assertNull(SoapMessage.parseHttpRequest("M-SEARCH * HTTP/1.1\r\n\r\n"));
    }

    @Test
    public void parseHttpRequest_malformedHeaderLineSkipped() {
        String raw = "GET /x HTTP/1.1\r\n"
                + "no-colon-line\r\n"
                + "X-Ok: 1\r\n"
                + "\r\n";
        SoapMessage.HttpRequest req = SoapMessage.parseHttpRequest(raw);
        assertNotNull(req);
        assertEquals("1", req.header("x-ok"));
    }

    // ---------------------------------------------------------------- SOAPACTION

    @Test
    public void soapActionOf_stripsHashSuffixAndQuotes() {
        String raw = "POST /c HTTP/1.1\r\n"
                + "SOAPACTION: \"urn:schemas-upnp-org:service:AVTransport:1#SetAVTransportURI\"\r\n"
                + "\r\n";
        SoapMessage.HttpRequest req = SoapMessage.parseHttpRequest(raw);
        assertEquals("SetAVTransportURI",
                SoapMessage.soapActionOf(req));
    }

    @Test
    public void soapActionOf_missingReturnsNull() {
        String raw = "POST /c HTTP/1.1\r\n\r\n";
        assertNull(SoapMessage.soapActionOf(SoapMessage.parseHttpRequest(raw)));
        assertNull(SoapMessage.soapActionOf(null));
    }

    // ---------------------------------------------------------------- 动作名

    private static final String BODY_TEMPLATE =
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                    + "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\">"
                    + "<s:Body>%s</s:Body></s:Envelope>";

    private static String body(String inner) {
        return String.format(BODY_TEMPLATE, inner);
    }

    @Test
    public void actionNameOf_prefixedAndPlain() {
        assertEquals("Play", SoapMessage.actionNameOf(body(
                "<u:Play xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\">"
                        + "<InstanceID>0</InstanceID><Speed>1</Speed></u:Play>")));
        // 前缀 + 自闭合
        assertEquals("Stop", SoapMessage.actionNameOf(body("<u:Stop/>")));
    }

    @Test
    public void actionNameOf_noBodyReturnsNull() {
        assertNull(SoapMessage.actionNameOf(null));
        assertNull(SoapMessage.actionNameOf(""));
        assertNull(SoapMessage.actionNameOf("no envelope here"));
        assertNull(SoapMessage.actionNameOf(body("")));
    }

    // ---------------------------------------------------------------- 入参提取

    @Test
    public void argOf_basicAndMissing() {
        String b = body("<u:SetAVTransportURI xmlns:u=\"urn:x\">"
                + "<InstanceID>0</InstanceID>"
                + "<CurrentURI>http://a/b.mp4</CurrentURI>"
                + "<CurrentURIMetaData></CurrentURIMetaData>"
                + "</u:SetAVTransportURI>");
        assertEquals("0", SoapMessage.argOf(b, "InstanceID"));
        assertEquals("http://a/b.mp4", SoapMessage.argOf(b, "CurrentURI"));
        assertEquals("", SoapMessage.argOf(b, "CurrentURIMetaData"));
        assertNull(SoapMessage.argOf(b, "NotExist"));
        assertNull(SoapMessage.argOf(null, "InstanceID"));
    }

    @Test
    public void argOf_cdataAndEntities() {
        String b = body("<u:X><Target><![CDATA[00:01:30]]></Target>"
                + "<T2>a&amp;b</T2><T3>&lt;tag&gt;</T3></u:X>");
        assertEquals("00:01:30", SoapMessage.argOf(b, "Target"));
        assertEquals("a&b", SoapMessage.argOf(b, "T2"));
        assertEquals("<tag>", SoapMessage.argOf(b, "T3"));
    }

    @Test
    public void argOf_multilineValue() {
        String b = body("<u:X><DIDL>&lt;DIDL-Lite&gt;\n  &lt;res&gt;x&lt;/res&gt;\n"
                + "&lt;/DIDL-Lite&gt;</DIDL></u:X>");
        String v = SoapMessage.argOf(b, "DIDL");
        assertNotNull(v);
        assertTrue(v.contains("<DIDL-Lite>"));
        assertTrue(v.contains("\n"));
    }

    @Test
    public void trimmedArgOf_trims() {
        String b = body("<u:X><Target>  00:01:05  </Target></u:X>");
        assertEquals("00:01:05", SoapMessage.trimmedArgOf(b, "Target"));
        assertNull(SoapMessage.trimmedArgOf(b, "Nope"));
    }

    // ---------------------------------------------------------------- DIDL 提取

    @Test
    public void didlFirstResUrlOf_cdataAndPlain() {
        String didl = "<DIDL-Lite><item><res protocolInfo=\"http-get:*:video/mp4:*\">"
                + "http://a/v.mp4</res></item></DIDL-Lite>";
        String cdataDidl = "<DIDL-Lite><item><res protocolInfo=\"http-get:*:video/mp4:*\">"
                + "<![CDATA[http://a/v.mp4]]></res></item></DIDL-Lite>";
        assertEquals("http://a/v.mp4", SoapMessage.didlFirstResUrlOf(didl));
        assertEquals("http://a/v.mp4", SoapMessage.didlFirstResUrlOf(cdataDidl));
    }

    @Test
    public void didlFirstResUrlOf_missingReturnsNull() {
        assertNull(SoapMessage.didlFirstResUrlOf(null));
        assertNull(SoapMessage.didlFirstResUrlOf(""));
        assertNull(SoapMessage.didlFirstResUrlOf("<DIDL-Lite><item/></DIDL-Lite>"));
        // 空 res 内容 → null（调用方退回 CurrentURI）
        assertNull(SoapMessage.didlFirstResUrlOf("<res>   </res>"));
    }

    @Test
    public void didlFirstResUrlOf_entityUnescaped() {
        String didl = "<res>http://a/v.mp4?x=1&amp;y=2</res>";
        assertEquals("http://a/v.mp4?x=1&y=2", SoapMessage.didlFirstResUrlOf(didl));
    }

    @Test
    public void didlProtocolInfoOf_extracted() {
        String didl = "<DIDL-Lite><item><res protocolInfo=\"http-get:*:video/mp4:*\">"
                + "u</res></item></DIDL-Lite>";
        assertEquals("http-get:*:video/mp4:*", SoapMessage.didlProtocolInfoOf(didl));
        assertNull(SoapMessage.didlProtocolInfoOf("<res>u</res>"));
        assertNull(SoapMessage.didlProtocolInfoOf(null));
    }

    @Test
    public void didlTitleOf_prefixedAndPlain() {
        assertEquals("标题A", SoapMessage.didlTitleOf(
                "<DIDL-Lite xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
                        + "<item><dc:title>标题A</dc:title></item></DIDL-Lite>"));
        assertEquals("标题B", SoapMessage.didlTitleOf(
                "<DIDL-Lite><item><title>标题B</title></item></DIDL-Lite>"));
        assertNull(SoapMessage.didlTitleOf("<item/>"));
        assertNull(SoapMessage.didlTitleOf(null));
    }

    // ---------------------------------------------------------------- 响应构造

    @Test
    public void soapResponse_envelopeStructure() {
        String resp = SoapMessage.soapResponse(
                "urn:schemas-upnp-org:service:AVTransport:1", "Play",
                SoapMessage.outArg("X", "1"));
        assertTrue(resp.contains("<s:Envelope"));
        assertTrue(resp.contains("s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\""));
        assertTrue(resp.contains("<u:PlayResponse xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\">"));
        assertTrue(resp.contains("<X>1</X>"));
        assertTrue(resp.contains("</u:PlayResponse>"));
    }

    @Test
    public void soapResponse_emptyInnerArgs() {
        String resp = SoapMessage.soapResponse("urn:x", "Pause", "");
        assertTrue(resp.contains("<u:PauseResponse"));
        assertTrue(resp.contains("</u:PauseResponse>"));
    }

    @Test
    public void outArg_escapesValue() {
        assertEquals("<X>a&amp;b</X>", SoapMessage.outArg("X", "a&b"));
        assertEquals("<X></X>", SoapMessage.outArg("X", null));
    }

    @Test
    public void rawOutArg_noEscaping() {
        assertEquals("<DIDL>&lt;x&gt;</DIDL>",
                SoapMessage.rawOutArg("DIDL", "&lt;x&gt;"));
    }

    @Test
    public void soapFault_upnpErrorStructure() {
        String fault = SoapMessage.soapFault(401, "Invalid Action");
        assertTrue(fault.contains("<faultcode>s:Client</faultcode>"));
        assertTrue(fault.contains("<faultstring>UPnPError</faultstring>"));
        assertTrue(fault.contains("<UPnPError xmlns=\"urn:schemas-upnp-org:control-1-0\">"));
        assertTrue(fault.contains("<errorCode>401</errorCode>"));
        assertTrue(fault.contains("<errorDescription>Invalid Action</errorDescription>"));
    }

    @Test
    public void soapFault_descriptionEscaped() {
        String fault = SoapMessage.soapFault(402, "Bad <value> & \"x\"");
        assertTrue(fault.contains("&lt;value&gt; &amp; &quot;x&quot;"));
    }

    @Test
    public void upnpErrorCodes_standardSet() {
        assertEquals(401, SoapMessage.UpnpError.INVALID_ACTION);
        assertEquals(402, SoapMessage.UpnpError.INVALID_ARGS);
        assertEquals(701, SoapMessage.UpnpError.TRANSITION_NOT_AVAILABLE);
        assertEquals(702, SoapMessage.UpnpError.NO_CONTENTS);
        assertEquals("Invalid Action", SoapMessage.UpnpError.descriptionOf(401));
        assertEquals("Invalid Args", SoapMessage.UpnpError.descriptionOf(402));
        assertEquals("Transition not available",
                SoapMessage.UpnpError.descriptionOf(701));
        assertEquals("No contents", SoapMessage.UpnpError.descriptionOf(702));
        assertNotNull(SoapMessage.UpnpError.descriptionOf(999));
    }

    // ---------------------------------------------------------------- 超长/边界

    @Test
    public void argOf_veryLongUri() {
        // 256KB 级 URI（控制点可能塞长签名）：解析不溢出、内容完整
        StringBuilder longUri = new StringBuilder("http://a/v.mp4?sig=");
        for (int i = 0; i < 32 * 1024; i++) {
            longUri.append((char) ('a' + i % 26));
        }
        String b = body("<u:SetAVTransportURI><CurrentURI>"
                + longUri + "</CurrentURI></u:SetAVTransportURI>");
        String extracted = SoapMessage.argOf(b, "CurrentURI");
        assertEquals(longUri.toString(), extracted);
    }

    @Test
    public void parseHttpRequest_noHeadersAfterRequestLine() {
        // 仅请求行 + 空行（无头）
        SoapMessage.HttpRequest req = SoapMessage.parseHttpRequest(
                "GET /x HTTP/1.1\r\n\r\n");
        assertNotNull(req);
        assertEquals("/x", req.path);
    }
}