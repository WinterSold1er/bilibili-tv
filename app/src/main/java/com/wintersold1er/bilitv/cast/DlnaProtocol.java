package com.wintersold1er.bilitv.cast;

import java.nio.charset.Charset;
import java.util.Locale;
import java.util.UUID;

/**
 * DLNA/UPnP MediaRenderer 协议常量 + 纯函数工具（无 Android 依赖，JVM 可单测）。
 *
 * <p>设备身份取证（reviewer-cast note#807，官方云视听小电视 1.9.0 解码）：
 * <ul>
 *   <li>libnirvana.so 内嵌标准 SSDP：239.255.255.250:1900、
 *       {@code urn:schemas-upnp-org:device:MediaRenderer:1}、
 *       设备描述路径 {@code /bilibili/description.xml}、
 *       manufacturer "Bilibili Inc."、manufacturerURL https://bilibili.com/、
 *       modelURL https://app.bilibili.com/、X_DLNADOC=DMR-1.50、
 *       X_DLNACAP=playcontainer-1-0；</li>
 *   <li>官方 AVTransport 服务定义（smali_classes4/bl/g.smali）动作集与出参命名：
 *       GetTransportInfo 出参为 CurrentTransportState/CurrentTransportStatus/
 *       CurrentSpeed（非 UPnP 模板标准名）；GetMediaInfo 出参含 MediaDuration
 *       （非 Duration）——手机 B 站 App 控制点与电视端共用同一 Nirvana 库，
 *       按出参名解析响应，故本实现沿用官方命名以最大化互通；</li>
 *   <li>协议层为标准 DLNA/UPnP（Platinum/Neptune 栈）；官方另有私有 NirvanaControl
 *       服务与 NvaLink 会话（uh3.smali：GetAppInfo/LoginWithCode/
 *       PrepareForMirrorProjection 等）——闭源私有扩展，本实现不做。</li>
 * </ul>
 */
public final class DlnaProtocol {

    // ---------------------------------------------------------------- SSDP 常量
    public static final String SSDP_GROUP = "239.255.255.250";
    public static final int SSDP_PORT = 1900;

    // ---------------------------------------------------------------- 设备/服务类型
    public static final String DEVICE_TYPE = "urn:schemas-upnp-org:device:MediaRenderer:1";
    /** DLNA 论坛变体类型串：部分第三方控制点按此搜索，一并应答。 */
    public static final String DLNA_DEVICE_TYPE = "urn:dlna-org:device:MediaRenderer:1";
    public static final String AV_TRANSPORT_TYPE = "urn:schemas-upnp-org:service:AVTransport:1";
    public static final String CONNECTION_MANAGER_TYPE = "urn:schemas-upnp-org:service:ConnectionManager:1";
    public static final String RENDERING_CONTROL_TYPE = "urn:schemas-upnp-org:service:RenderingControl:1";
    /**
     * 私有 NirvanaControl 服务（观察：官方 TV 端 description.xml serviceList 第四项，
     * SCPD 8 动作，见 PROTOCOL_NOTES.md §3）。serviceId 官方口径为
     * urn:app-bilibili-com:serviceId:NirvanaControl（实测抓取，非 upnp-org 前缀）。
     */
    public static final String NIRVANA_CONTROL_TYPE = "urn:app-bilibili-com:service:NirvanaControl:3";
    public static final String NIRVANA_CONTROL_SERVICE_ID = "urn:app-bilibili-com:serviceId:NirvanaControl";

    // ---------------------------------------------------------------- HTTP 路径
    /**
     * 官方服务 URL 路径模式（观察：/bilibili/&lt;Svc&gt;/&lt;UDN去uuid:前缀&gt;/scpd.xml|control.xml|event.xml，
     * 相对路径，随 Location 主机解析）。服务目录名 = 服务短名：
     * AVTransport / RenderingControl / ConnectionManager / NirvanaControl。
     */
    public static final String DESCRIPTION_PATH = "/bilibili/description.xml";
    public static final String SVC_FOLDER_AV_TRANSPORT = "AVTransport";
    public static final String SVC_FOLDER_RENDERING_CONTROL = "RenderingControl";
    public static final String SVC_FOLDER_CONNECTION_MANAGER = "ConnectionManager";
    public static final String SVC_FOLDER_NIRVANA_CONTROL = "NirvanaControl";

    /** UDN 去 "uuid:" 前缀（官方服务 URL 段用裸 hex）。 */
    public static String udnBare(String udn) {
        if (udn == null) {
            return "";
        }
        return udn.startsWith("uuid:") ? udn.substring(5) : udn;
    }

    public static String scpdPath(String svcFolder, String udnBare) {
        return "/bilibili/" + svcFolder + "/" + udnBare + "/scpd.xml";
    }

    public static String controlPath(String svcFolder, String udnBare) {
        return "/bilibili/" + svcFolder + "/" + udnBare + "/control.xml";
    }

    public static String eventPath(String svcFolder, String udnBare) {
        return "/bilibili/" + svcFolder + "/" + udnBare + "/event.xml";
    }

    /** 服务目录短名 → serviceType URN；未知目录返回 null。 */
    public static String serviceTypeOfFolder(String svcFolder) {
        if (SVC_FOLDER_AV_TRANSPORT.equals(svcFolder)) {
            return AV_TRANSPORT_TYPE;
        }
        if (SVC_FOLDER_RENDERING_CONTROL.equals(svcFolder)) {
            return RENDERING_CONTROL_TYPE;
        }
        if (SVC_FOLDER_CONNECTION_MANAGER.equals(svcFolder)) {
            return CONNECTION_MANAGER_TYPE;
        }
        if (SVC_FOLDER_NIRVANA_CONTROL.equals(svcFolder)) {
            return NIRVANA_CONTROL_TYPE;
        }
        return null;
    }

    /** 服务路径解析结果；路径不符官方模式时 {@link #parseServicePath} 返回 null。 */
    public static final class ServicePath {
        public final String svcFolder;
        public final String udnBare;
        /** "scpd.xml" / "control.xml" / "event.xml" */
        public final String file;

        ServicePath(String svcFolder, String udnBare, String file) {
            this.svcFolder = svcFolder;
            this.udnBare = udnBare;
            this.file = file;
        }
    }

    /**
     * 解析官方服务路径 /bilibili/&lt;Svc&gt;/&lt;hex&gt;/&lt;file&gt;：Svc 必须为四个已知
     * 服务目录之一，file 必须为三个已知文件名之一；UDN 段合法性由调用方比对。
     * 不符返回 null。
     */
    public static ServicePath parseServicePath(String path) {
        if (path == null || !path.startsWith("/bilibili/")) {
            return null;
        }
        String[] seg = path.substring("/bilibili/".length()).split("/");
        if (seg.length != 3) {
            return null;
        }
        if (serviceTypeOfFolder(seg[0]) == null) {
            return null;
        }
        String file = seg[2];
        if (!"scpd.xml".equals(file) && !"control.xml".equals(file)
                && !"event.xml".equals(file)) {
            return null;
        }
        return new ServicePath(seg[0], seg[1], file);
    }

    // ---------------------------------------------------------------- 设备身份
    /**
     * 默认设备名（观察：官方 friendlyName 默认 "我的小电视"，TV 端可改名；
     * 本实现无改名 UI，固定默认值）。"云视听小电视" 是官方 modelDescription，
     * 不是 friendlyName——MVP 曾混用，已按实测纠正。
     */
    public static final String FRIENDLY_NAME = "我的小电视";
    public static final String MANUFACTURER = "Bilibili Inc.";
    public static final String MANUFACTURER_URL = "https://bilibili.com/";
    public static final String MODEL_URL = "https://app.bilibili.com/";
    /** modelName 兜底（官方实测取 Build.MODEL，如 "redroid11_x86_64"）。 */
    public static final String MODEL_NAME = "BiliTV";
    /** 观察：官方 modelDescription 固定 "云视听小电视"。 */
    public static final String MODEL_DESCRIPTION = "云视听小电视";
    /** 观察：官方 root configId 属性实测 "12157011"（常量，语义未知——见笔记）。 */
    public static final String CONFIG_ID = "12157011";
    /** 观察：官方 modelNumber/serialNumber 实测均为 "1024"（常量）。 */
    public static final String MODEL_NUMBER = "1024";
    public static final String SERIAL_NUMBER = "1024";
    /**
     * 观察：官方 channelName 实测 "master"（ChannelHelper.getChannel，assets
     * channel 文件缺省时的渠道名）。本实现无渠道机制，沿用实测缺省值。
     */
    public static final String CHANNEL_NAME_DEFAULT = "master";
    /**
     * capability 位图（静态取证：dmr/internal/MediaRendererWrapper.setCapability，
     * 见 PROTOCOL_NOTES.md §2.2）：bit0=support4K, bit1=BiliLink, bit2=LiveDanmaku,
     * bit3=VideoDanmaku, bit4=MultiSpeed, bit5=MultiEpisode, bit6=VideoList,
     * bit7=VideoCollection, bit8=Live。官方实测 254=0xFE（bit0=0，bit1-8=1）。
     * 本接收端未实现任何 B 站内容类型扩展（弹幕推送/合集/直播/BiliLink 均为 0），
     * 如实置 0；手机侧本地发现未发现按 capability 过滤的逻辑（取证范围见笔记），
     * 若实测被隐藏需回看此字段。
     */
    public static final int CAPABILITY = 0;
    /** SSDP/HTTP SERVER 头（官方为 Platinum 栈串 "Linux/3.0.0, UPnP/1.0, Platinum/1.0.5.13"；
     *  此处如实标注本实现，厂商串保持 "Bilibili Inc." 品牌一致）。 */
    public static final String SERVER = "BiliTV/1.0 UPnP/1.0 DMR/1.0";
    /**
     * SSDP CACHE-CONTROL max-age（秒）：官方实测 30（pcap 取证，NOTIFY alive
     * 与抓包 30 条全部 max-age=30——官方设备高频重播维持在线，见
     * PROTOCOL_NOTES.md §2.4）。配套 alive 广播间隔须 &lt; 30s，否则控制点
     * 会在两次广播之间判设备离线。
     */
    public static final int SSDP_CACHE_MAX_AGE = 30;
    /** SUBSCRIBE 默认租期（秒）。 */
    public static final int EVENT_LEASE_SECONDS = 1800;

    // ---------------------------------------------------------------- 状态机常量
    public static final String STATE_STOPPED = "STOPPED";
    public static final String STATE_PLAYING = "PLAYING";
    public static final String STATE_PAUSED_PLAYBACK = "PAUSED_PLAYBACK";
    public static final String STATE_TRANSITIONING = "TRANSITIONING";

    private static final Charset UTF_8 = Charset.forName("UTF-8");

    private DlnaProtocol() {
    }

    // ---------------------------------------------------------------- UDN

    /**
     * 由 {@code Settings.Secure.ANDROID_ID} 派生稳定 UDN（同一设备重装/重启不变，
     * 控制点缓存不失效）。ANDROID_ID 缺失/空时退回随机 UUID（仅本次运行有效）。
     * nameUUIDFromBytes = MD5 派生 v3 UUID（确定性）。
     */
    public static String udnFromAndroidId(String androidId) {
        String seed = (androidId == null || androidId.isEmpty())
                ? UUID.randomUUID().toString()
                : androidId;
        byte[] bytes;
        try {
            bytes = seed.getBytes(UTF_8);
        } catch (Exception e) {
            bytes = seed.getBytes();
        }
        return "uuid:" + UUID.nameUUIDFromBytes(bytes);
    }

    // ---------------------------------------------------------------- 时间 HH:MM:SS

    /**
     * 毫秒 → DLNA 时间串 {@code HH:MM:SS}（负值钳 0，超 99:59:59 钳顶；
     * 官方 didlFormatTimeStamp 同口径）。
     */
    public static String formatMillisToHms(long millis) {
        long totalSec = millis < 0 ? 0 : millis / 1000L;
        long cap = 99L * 3600 + 59 * 60 + 59;
        if (totalSec > cap) {
            totalSec = cap;
        }
        long h = totalSec / 3600;
        long m = (totalSec % 3600) / 60;
        long s = totalSec % 60;
        return String.format(Locale.US, "%02d:%02d:%02d", h, m, s);
    }

    /**
     * DLNA 时间串 {@code HH:MM:SS[.fff]} → 毫秒；非法返回 -1。
     * <p>严格三段数字（时 0-99、分/秒 0-59），可选小数部分（≤3 位，忽略更多位）；
     * 不接受 "NOT_IMPLEMENTED"/空串/其它格式（Seek 目标非法 → SOAP 402）。
     */
    public static long parseHmsToMillis(String hms) {
        if (hms == null) {
            return -1;
        }
        String s = hms.trim();
        if (s.isEmpty()) {
            return -1;
        }
        String[] parts = s.split(":", -1);
        if (parts.length != 3) {
            return -1;
        }
        long h = parseTimePart(parts[0], 0, 99);
        long m = parseTimePart(parts[1], 0, 59);
        String secPart = parts[2];
        long sec;
        long fracMs = 0;
        int dot = secPart.indexOf('.');
        if (dot >= 0) {
            sec = parseTimePart(secPart.substring(0, dot), 0, 59);
            String frac = secPart.substring(dot + 1);
            if (!isAllDigits(frac) || frac.isEmpty()) {
                return -1;
            }
            if (frac.length() > 3) {
                frac = frac.substring(0, 3);
            }
            while (frac.length() < 3) {
                frac = frac + "0";
            }
            fracMs = Long.parseLong(frac);
        } else {
            sec = parseTimePart(secPart, 0, 59);
        }
        if (h < 0 || m < 0 || sec < 0) {
            return -1;
        }
        return h * 3600_000L + m * 60_000L + sec * 1000L + fracMs;
    }

    private static long parseTimePart(String part, long min, long max) {
        if (!isAllDigits(part) || part.isEmpty()) {
            return -1;
        }
        if (part.length() > 2) {
            // 时允许 2 位（00-99）；前导零两位内解析。超过两位拒绝（防溢出/畸形）。
            return -1;
        }
        long v = Long.parseLong(part);
        if (v < min || v > max) {
            return -1;
        }
        return v;
    }

    private static boolean isAllDigits(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    // ---------------------------------------------------------------- XML 转义

    /** XML 文本/属性值转义（DIDL 标题/URL 注入防破坏结构）。 */
    public static String escapeXml(String s) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&':
                    sb.append("&amp;");
                    break;
                case '<':
                    sb.append("&lt;");
                    break;
                case '>':
                    sb.append("&gt;");
                    break;
                case '"':
                    sb.append("&quot;");
                    break;
                case '\'':
                    sb.append("&apos;");
                    break;
                default:
                    sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * XML 反转义（DIDL/SOAP 取值还原）：基础五实体 + 数字实体（&#dd; / &#xhh;）。
     * 未知实体原样保留（宽容）；null → null。
     */
    public static String unescapeXml(String s) {
        if (s == null) {
            return null;
        }
        if (s.indexOf('&') < 0) {
            return s;
        }
        StringBuilder sb = new StringBuilder(s.length());
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c != '&') {
                sb.append(c);
                i++;
                continue;
            }
            int semi = s.indexOf(';', i + 1);
            if (semi < 0 || semi - i > 12) {
                sb.append(c);
                i++;
                continue;
            }
            String entity = s.substring(i + 1, semi);
            String replacement = null;
            if (entity.equals("amp")) {
                replacement = "&";
            } else if (entity.equals("lt")) {
                replacement = "<";
            } else if (entity.equals("gt")) {
                replacement = ">";
            } else if (entity.equals("quot")) {
                replacement = "\"";
            } else if (entity.equals("apos")) {
                replacement = "'";
            } else if (entity.length() > 1 && entity.charAt(0) == '#') {
                replacement = parseNumericEntity(entity);
            }
            if (replacement != null) {
                sb.append(replacement);
                i = semi + 1;
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }

    private static String parseNumericEntity(String entity) {
        try {
            String digits = entity.substring(1);
            int codePoint;
            if (digits.length() > 1 && (digits.charAt(0) == 'x' || digits.charAt(0) == 'X')) {
                codePoint = Integer.parseInt(digits.substring(1), 16);
            } else {
                codePoint = Integer.parseInt(digits);
            }
            if (codePoint <= 0 || codePoint > Character.MAX_CODE_POINT) {
                return null;
            }
            return new String(Character.toChars(codePoint));
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- MIME / protocolInfo / DIDL

    /** 按扩展名猜 MIME（DIDL res 无显式类型时的退路；未知 → video/mp4）。 */
    public static String mimeFromUrl(String url) {
        if (url == null) {
            return "video/mp4";
        }
        String path = url;
        int q = path.indexOf('?');
        if (q >= 0) {
            path = path.substring(0, q);
        }
        int slash = path.lastIndexOf('/');
        if (slash >= 0) {
            path = path.substring(slash + 1);
        }
        int dot = path.lastIndexOf('.');
        if (dot < 0 || dot == path.length() - 1) {
            return "video/mp4";
        }
        String ext = path.substring(dot + 1).toLowerCase(Locale.US);
        switch (ext) {
            case "m3u8":
                return "application/x-mpegURL";
            case "mp4":
                return "video/mp4";
            case "flv":
                return "video/x-flv";
            case "ts":
                return "video/mp2t";
            case "mkv":
                return "video/x-matroska";
            case "mov":
                return "video/quicktime";
            case "avi":
                return "video/x-msvideo";
            case "webm":
                return "video/webm";
            case "mp3":
                return "audio/mpeg";
            case "m4a":
            case "aac":
                return "audio/mp4";
            case "wav":
                return "audio/wav";
            case "jpg":
            case "jpeg":
                return "image/jpeg";
            case "png":
                return "image/png";
            default:
                return "video/mp4";
        }
    }

    /**
     * DIDL res 的 protocolInfo（http-get 协议族）：
     * {@code http-get:*:<mime>:*}（DLNA.ORG_* 扩展字段不强制，保持最小）。
     */
    public static String protocolInfoForUrl(String url) {
        return "http-get:*:" + mimeFromUrl(url) + ":*";
    }

    /**
     * 最小 DIDL-Lite（GetPositionInfo 的 TrackMetaData 回退 / SetAVTransportURI
     * 未带元数据时生成）：单 item、object.item.videoItem.movie、单 res。
     */
    public static String buildDidlLite(String title, String url) {
        String safeTitle = escapeXml(title == null || title.isEmpty() ? FRIENDLY_NAME : title);
        String safeUrl = escapeXml(url == null ? "" : url);
        return "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\""
                + " xmlns:dc=\"http://purl.org/dc/elements/1.1/\""
                + " xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">"
                + "<item id=\"0\" parentID=\"-1\" restricted=\"1\">"
                + "<dc:title>" + safeTitle + "</dc:title>"
                + "<upnp:class>object.item.videoItem.movie</upnp:class>"
                + "<res protocolInfo=\"" + escapeXml(protocolInfoForUrl(url)) + "\">"
                + safeUrl + "</res>"
                + "</item></DIDL-Lite>";
    }

}
