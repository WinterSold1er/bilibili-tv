package com.wintersold1er.bilitv.cast;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * HTTP 请求解析 + SOAP（UPnP Control）解析/响应构造——纯函数，无 Android 依赖，
 * JVM 可单测。DlnaCastService（网络线程）与单测共用同一实现。
 *
 * <p>解析策略：控制点（手机 B 站 App / BubbleUPnP 等）发来的 SOAP 报文是
 * well-formed 的 UPnP 标准报文；本类用定向正则 + 小状态机解析（不引 XML 解析器
 * 依赖——Android 无 JAXP，XmlPullParser 又不可 JVM 单测）。局限（已知且接受）：
 * 不处理同名嵌套/属性内 CDATA 等畸形输入；对合法输入全兼容。
 */
public final class SoapMessage {

    /** 解析后的 HTTP 请求（头部键统一小写）。 */
    public static final class HttpRequest {
        public final String method;
        public final String path;
        public final Map<String, String> headers;
        public final String body;

        HttpRequest(String method, String path, Map<String, String> headers, String body) {
            this.method = method;
            this.path = path;
            this.headers = headers;
            this.body = body == null ? "" : body;
        }

        public String header(String name) {
            return headers.get(name.toLowerCase(java.util.Locale.US));
        }
    }

    private static final Pattern REQUEST_LINE =
            Pattern.compile("^([A-Z]+) (\\S+) HTTP/1\\.[01]\\r?$");
    private static final Pattern BODY_OPEN =
            Pattern.compile("<(?:[\\w.-]+:)?Body(?:\\s[^>]*)?>(.*)</(?:[\\w.-]+:)?Body>",
                    Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    /** Body 内第一个子元素名（动作名）：支持前缀（u:Play）与自闭合（<u:Stop/>）。 */
    private static final Pattern FIRST_BODY_CHILD =
            Pattern.compile("^\\s*<([\\w.-]+(?::[\\w.-]+)?)(?=[\\s>/])");
    /** 参数元素：可选前缀；内容跨行；非贪婪。 */
    private static Pattern argPattern(String name) {
        return Pattern.compile(
                "<(?:[\\w.-]+:)?" + Pattern.quote(name) + "(?:\\s[^>]*)?>(.*?)</(?:[\\w.-]+:)?"
                        + Pattern.quote(name) + ">",
                Pattern.DOTALL);
    }
    private static final Pattern CDATA = Pattern.compile("^<!\\[CDATA\\[(.*)\\]\\]>$", Pattern.DOTALL);
    private static final Pattern RES_TAG = Pattern.compile("<res\\b([^>]*)>(.*?)</res>", Pattern.DOTALL);
    private static final Pattern PROTOCOL_INFO_ATTR = Pattern.compile(
            "protocolInfo\\s*=\\s*(\"([^\"]*)\"|'([^']*)')");

    private SoapMessage() {
    }

    // ---------------------------------------------------------------- HTTP 请求解析

    /**
     * 解析原始 HTTP 请求文本（请求行 + 头 + body 已按 Content-Length 读全）。
     * 请求行/头非法 → null；body 缺失允许（GET/SUBSCRIBE 无体）。
     */
    public static HttpRequest parseHttpRequest(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        int headerEnd = raw.indexOf("\r\n\r\n");
        String headBlock;
        String body;
        if (headerEnd >= 0) {
            headBlock = raw.substring(0, headerEnd);
            body = raw.substring(headerEnd + 4);
        } else {
            // 无空行（畸形/截断）：整段按头处理，body 空
            headBlock = raw;
            body = "";
        }
        String[] lines = headBlock.split("\r\n");
        if (lines.length == 0 || lines[0].isEmpty()) {
            return null;
        }
        Matcher m = REQUEST_LINE.matcher(lines[0]);
        if (!m.matches()) {
            return null;
        }
        Map<String, String> headers = new LinkedHashMap<>();
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon <= 0) {
                continue; // 畸形头行跳过（宽容）
            }
            String key = lines[i].substring(0, colon).trim().toLowerCase(java.util.Locale.US);
            String value = lines[i].substring(colon + 1).trim();
            // 同名头逗号合并（极少见；控制点单值为主）
            String prev = headers.get(key);
            headers.put(key, prev == null ? value : prev + "," + value);
        }
        return new HttpRequest(m.group(1), m.group(2), headers, body);
    }

    /** SOAPACTION 头值（去 "#动作名" 后缀）；无 → null。 */
    public static String soapActionOf(HttpRequest req) {
        if (req == null) {
            return null;
        }
        String v = req.header("soapaction");
        if (v == null) {
            return null;
        }
        v = v.trim();
        // 先剥整值引号（部分栈带引号包裹），再取 # 后动作名
        if (v.length() >= 2 && v.charAt(0) == '"' && v.charAt(v.length() - 1) == '"') {
            v = v.substring(1, v.length() - 1);
        }
        int hash = v.indexOf('#');
        if (hash >= 0) {
            v = v.substring(hash + 1);
        }
        return v.trim().isEmpty() ? null : v.trim();
    }

    // ---------------------------------------------------------------- SOAP 体解析

    /** Body 内第一个子元素名 = 动作名（去命名空间前缀）；解析失败 → null。 */
    public static String actionNameOf(String body) {
        if (body == null) {
            return null;
        }
        Matcher bm = BODY_OPEN.matcher(body);
        if (!bm.find()) {
            return null;
        }
        Matcher am = FIRST_BODY_CHILD.matcher(bm.group(1));
        if (!am.lookingAt()) {
            return null;
        }
        String name = am.group(1);
        int colon = name.indexOf(':');
        return colon >= 0 ? name.substring(colon + 1) : name;
    }

    /**
     * 取 SOAP 入参/出参元素文本（可选命名空间前缀、CDATA 包裹、实体反转义）。
     * 不存在 → null；存在但空 → ""。
     */
    public static String argOf(String body, String name) {
        if (body == null || name == null) {
            return null;
        }
        Matcher m = argPattern(name).matcher(body);
        if (!m.find()) {
            return null;
        }
        String value = m.group(1);
        Matcher cdata = CDATA.matcher(value);
        if (cdata.matches()) {
            value = cdata.group(1);
        }
        return DlnaProtocol.unescapeXml(value);
    }

    /** 取 SOAP 入参并 trim（URL/时间等标量常用）。 */
    public static String trimmedArgOf(String body, String name) {
        String v = argOf(body, name);
        return v == null ? null : v.trim();
    }

    // ---------------------------------------------------------------- DIDL 提取

    /** DIDL-Lite 第一个 {@code <res>} 的 protocolInfo 属性值；无 → null。 */
    public static String didlProtocolInfoOf(String didl) {
        if (didl == null) {
            return null;
        }
        Matcher res = RES_TAG.matcher(didl);
        while (res.find()) {
            Matcher pi = PROTOCOL_INFO_ATTR.matcher(res.group(1));
            if (pi.find()) {
                String v = pi.group(2) != null ? pi.group(2) : pi.group(3);
                return DlnaProtocol.unescapeXml(v);
            }
        }
        return null;
    }

    /**
     * DIDL-Lite 第一个 {@code <res>} 的文本内容（资源 URL，实体已反转义、
     * CDATA 已剥）；无 res 或内容为空 → null（调用方退回 CurrentURI 原始地址）。
     */
    public static String didlFirstResUrlOf(String didl) {
        if (didl == null) {
            return null;
        }
        Matcher res = RES_TAG.matcher(didl);
        if (!res.find()) {
            return null;
        }
        String url = res.group(2).trim();
        Matcher cdata = CDATA.matcher(url);
        if (cdata.matches()) {
            url = cdata.group(1).trim();
        }
        url = DlnaProtocol.unescapeXml(url);
        return url.isEmpty() ? null : url;
    }

    /**
     * DIDL-Lite 标题：{@code <dc:title>}（或无前缀 {@code <title>}）文本，
     * 实体已反转义；无 → null。
     */
    public static String didlTitleOf(String didl) {
        if (didl == null) {
            return null;
        }
        Matcher m = Pattern.compile(
                "<(?:[\\w.-]+:)?title(?:\\s[^>]*)?>(.*?)</(?:[\\w.-]+:)?title>",
                Pattern.DOTALL).matcher(didl);
        if (!m.find()) {
            return null;
        }
        String title = m.group(1).trim();
        Matcher cdata = CDATA.matcher(title);
        if (cdata.matches()) {
            title = cdata.group(1).trim();
        }
        title = DlnaProtocol.unescapeXml(title);
        return title.isEmpty() ? null : title;
    }

    // ---------------------------------------------------------------- 响应构造

    /**
     * 标准 UPnP SOAP 成功响应封套：
     * {@code <u:<Action>Response xmlns:u="<serviceType>">innerArgs</u:...>}。
     *
     * @param innerArgsXml 出参元素串（无出参传 ""）
     */
    public static String soapResponse(String serviceType, String actionName, String innerArgsXml) {
        StringBuilder sb = new StringBuilder(512);
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>");
        sb.append("<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"");
        sb.append(" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">");
        sb.append("<s:Body>");
        sb.append("<u:").append(actionName).append("Response xmlns:u=\"").append(serviceType)
                .append("\">");
        sb.append(innerArgsXml == null ? "" : innerArgsXml);
        sb.append("</u:").append(actionName).append("Response>");
        sb.append("</s:Body></s:Envelope>");
        return sb.toString();
    }

    /**
     * 出参元素快捷构造：{@code <name>escaped</name>} 串联。
     * 值已按 XML 文本转义（DIDL 等富文本由调用方先转义再作为「原样串」传入时，
     * 用 {@link #rawOutArg}）。
     */
    public static String outArg(String name, String value) {
        return "<" + name + ">" + DlnaProtocol.escapeXml(value == null ? "" : value) + "</" + name + ">";
    }

    /** 原样出参元素（value 已是合法 XML 片段/已转义串，不再二次转义）。 */
    public static String rawOutArg(String name, String rawXmlValue) {
        return "<" + name + ">" + (rawXmlValue == null ? "" : rawXmlValue) + "</" + name + ">";
    }

    /**
     * UPnPError SOAP fault 封套（UDA 1.1：faultcode s:Client、faultstring UPnPError、
     * detail/UPnPError@urn:schemas-upnp-org:control-1-0；errorCode/errorDescription
     * 小写元素名为 UPnP 生态事实标准）。HTTP 状态由服务层置 500。
     */
    public static String soapFault(int errorCode, String errorDescription) {
        StringBuilder sb = new StringBuilder(512);
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>");
        sb.append("<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"");
        sb.append(" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">");
        sb.append("<s:Body><s:Fault>");
        sb.append("<faultcode>s:Client</faultcode>");
        sb.append("<faultstring>UPnPError</faultstring>");
        sb.append("<detail>");
        sb.append("<UPnPError xmlns=\"urn:schemas-upnp-org:control-1-0\">");
        sb.append("<errorCode>").append(errorCode).append("</errorCode>");
        sb.append("<errorDescription>")
                .append(DlnaProtocol.escapeXml(errorDescription == null ? "" : errorDescription))
                .append("</errorDescription>");
        sb.append("</UPnPError>");
        sb.append("</detail>");
        sb.append("</s:Fault></s:Body></s:Envelope>");
        return sb.toString();
    }

    /**
     * UPnP 标准错误码常量（取证：UPnP-av-AVTransport-v1/v2、ConnectionManager-v1、
     * MS-DTAG UPnPError；UDA 4xx 段）：
     * 401 Invalid Action（未知动作）/ 402 Invalid Args（入参缺失/非法）/
     * 501 Action Failed（动作合法但未实现/执行失败）/
     * 701 Transition not available（状态不允许）/ 702 No contents（无媒体内容）。
     */
    public static final class UpnpError {
        public static final int INVALID_ACTION = 401;
        public static final int INVALID_ARGS = 402;
        public static final int ACTION_FAILED = 501;
        public static final int TRANSITION_NOT_AVAILABLE = 701;
        public static final int NO_CONTENTS = 702;

        public static String descriptionOf(int code) {
            switch (code) {
                case INVALID_ACTION:
                    return "Invalid Action";
                case INVALID_ARGS:
                    return "Invalid Args";
                case ACTION_FAILED:
                    return "Action Failed";
                case TRANSITION_NOT_AVAILABLE:
                    return "Transition not available";
                case NO_CONTENTS:
                    return "No contents";
                default:
                    return "Action failed";
            }
        }

        private UpnpError() {
        }
    }

    // ---------------------------------------------------------------- 杂项

    /** URL 查询值解码（%xx / +）；失败原样返回。 */
    public static String urlDecode(String s) {
        if (s == null) {
            return null;
        }
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (UnsupportedEncodingException | IllegalArgumentException e) {
            return s;
        }
    }
}
