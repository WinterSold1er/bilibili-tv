package com.wintersold1er.bilitv.cast;

/**
 * 设备描述 + 四份 SCPD XML 构造——纯函数，无 Android 依赖，JVM 可单测。
 *
 * <p>字段集取证（note#807 + note#843；官方 TV 端 1.9.0 反编译 + 实测抓取
 * /bilibili/description.xml 双重确认，详见 cast/PROTOCOL_NOTES.md）：
 * <ul>
 *   <li>官方描述字段序（实测逐字段核对）：deviceType → friendlyName →
 *       manufacturer → manufacturerURL → modelDescription → modelName →
 *       X_brandName → hostVersion → modelNumber → serialNumber → ottVersion →
 *       channelName → capability → modelURL → UDN → dlna:X_DLNADOC(DMR-1.50) →
 *       dlna:X_DLNACAP(playcontainer-1-0) → serviceList；UDN 为 &lt;device&gt;
 *       子元素；root 带 configId 属性（实测常量 "12157011"，语义未知）；</li>
 *   <li>服务 URL 为相对路径，模式 /bilibili/&lt;Svc&gt;/&lt;UDN裸hex&gt;/
 *       scpd.xml|control.xml|event.xml（实测）；serviceList 官方顺序：
 *       AVTransport → RenderingControl → ConnectionManager → NirvanaControl；</li>
 *   <li>官方动作/出参命名沿用（GetTransportInfo 出参
 *       CurrentTransportState/CurrentTransportStatus/CurrentSpeed；GetMediaInfo
 *       出参含 MediaDuration）——手机控制点与电视端共用 Nirvana 库按名解析；</li>
 *   <li>NirvanaControl:3 私有服务：SCPD 8 动作按实测抓取原文复刻
 *       （actionList 在前、serviceStateTable 在后，stateVariable 均
 *       sendEvents="no"——与标准三份 SCPD 的顺序相反，按观测如实复刻）。</li>
 * </ul>
 */
public final class DlnaDeviceXml {

    private DlnaDeviceXml() {
    }

    // ---------------------------------------------------------------- 设备参数

    /**
     * 设备描述中随运行环境变化的字段（由服务层从 Android 环境采集后注入，
     * 本类保持纯函数可单测）。
     */
    public static final class DeviceParams {
        /** friendlyName（设备显示名；官方默认 "我的小电视"）。 */
        public final String friendlyName;
        /** modelName（官方实测取 Build.MODEL）。 */
        public final String modelName;
        /** X_brandName（官方实测取 Build.BRAND）。 */
        public final String brandName;
        /** hostVersion（官方实测取 Build.VERSION.SDK_INT）。 */
        public final int hostVersion;
        /** ottVersion（官方实测取 versionCode，如 109000）。 */
        public final int ottVersion;
        /** channelName（官方实测缺省 "master"）。 */
        public final String channelName;
        /** capability 位图（见 DlnaProtocol.CAPABILITY 注释；本实现 0）。 */
        public final int capability;
        /** root configId 属性（官方实测常量；空串则省略该属性）。 */
        public final String configId;

        public DeviceParams(String friendlyName, String modelName, String brandName,
                            int hostVersion, int ottVersion, String channelName,
                            int capability, String configId) {
            this.friendlyName = friendlyName;
            this.modelName = modelName;
            this.brandName = brandName;
            this.hostVersion = hostVersion;
            this.ottVersion = ottVersion;
            this.channelName = channelName;
            this.capability = capability;
            this.configId = configId;
        }
    }

    // ---------------------------------------------------------------- 设备描述

    /**
     * 设备描述 XML——字段序/属性/相对服务路径均按官方实测复刻
     * （观测样本见 PROTOCOL_NOTES.md §2.1）。
     *
     * @param udn 完整 UDN 串（"uuid:..."；服务 URL 段取裸 hex）
     * @param p   运行环境相关字段
     */
    public static String buildDescription(String udn, DeviceParams p) {
        String bare = DlnaProtocol.udnBare(udn);
        StringBuilder sb = new StringBuilder(3072);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<root");
        if (p != null && p.configId != null && !p.configId.isEmpty()) {
            sb.append(" configId=\"").append(DlnaProtocol.escapeXml(p.configId)).append("\"");
        }
        sb.append(" xmlns=\"urn:schemas-upnp-org:device-1-0\"");
        sb.append(" xmlns:dlna=\"urn:schemas-dlna-org:device-1-0\">\n");
        sb.append("<specVersion><major>1</major><minor>0</minor></specVersion>\n");
        sb.append("<device>\n");
        sb.append("<deviceType>").append(DlnaProtocol.DEVICE_TYPE).append("</deviceType>\n");
        sb.append("<friendlyName>").append(nz(p == null ? null : p.friendlyName,
                DlnaProtocol.FRIENDLY_NAME)).append("</friendlyName>\n");
        sb.append("<manufacturer>").append(DlnaProtocol.MANUFACTURER).append("</manufacturer>\n");
        sb.append("<manufacturerURL>").append(DlnaProtocol.MANUFACTURER_URL)
                .append("</manufacturerURL>\n");
        sb.append("<modelDescription>").append(DlnaProtocol.escapeXml(DlnaProtocol.MODEL_DESCRIPTION))
                .append("</modelDescription>\n");
        sb.append("<modelName>").append(DlnaProtocol.escapeXml(nz(p == null ? null : p.modelName,
                DlnaProtocol.MODEL_NAME))).append("</modelName>\n");
        // 私有字段（实测：均默认命名空间、无前缀；位于 modelName 与 modelURL 之间）
        sb.append("<X_brandName>").append(DlnaProtocol.escapeXml(nz(p == null ? null : p.brandName,
                ""))).append("</X_brandName>\n");
        sb.append("<hostVersion>").append(p == null ? 0 : p.hostVersion).append("</hostVersion>\n");
        sb.append("<modelNumber>").append(DlnaProtocol.MODEL_NUMBER).append("</modelNumber>\n");
        sb.append("<serialNumber>").append(DlnaProtocol.SERIAL_NUMBER).append("</serialNumber>\n");
        sb.append("<ottVersion>").append(p == null ? 0 : p.ottVersion).append("</ottVersion>\n");
        sb.append("<channelName>").append(DlnaProtocol.escapeXml(nz(p == null ? null : p.channelName,
                DlnaProtocol.CHANNEL_NAME_DEFAULT))).append("</channelName>\n");
        sb.append("<capability>").append(p == null ? 0 : p.capability).append("</capability>\n");
        sb.append("<modelURL>").append(DlnaProtocol.MODEL_URL).append("</modelURL>\n");
        sb.append("<UDN>").append(DlnaProtocol.escapeXml(udn == null ? "" : udn)).append("</UDN>\n");
        // 实测quirk：X_DLNADOC/X_DLNACAP 元素上重复内联 xmlns:dlna 声明（root 已声明，
        // 语义冗余但官方如此输出，如实复刻）
        sb.append("<dlna:X_DLNADOC xmlns:dlna=\"urn:schemas-dlna-org:device-1-0\">")
                .append("DMR-1.50</dlna:X_DLNADOC>\n");
        sb.append("<dlna:X_DLNACAP xmlns:dlna=\"urn:schemas-dlna-org:device-1-0\">")
                .append("playcontainer-1-0</dlna:X_DLNACAP>\n");
        sb.append("<serviceList>\n");
        // 官方实测顺序：AVTransport → RenderingControl → ConnectionManager → NirvanaControl
        appendStandardService(sb, bare, DlnaProtocol.SVC_FOLDER_AV_TRANSPORT,
                DlnaProtocol.AV_TRANSPORT_TYPE, "urn:upnp-org:serviceId:AVTransport");
        appendStandardService(sb, bare, DlnaProtocol.SVC_FOLDER_RENDERING_CONTROL,
                DlnaProtocol.RENDERING_CONTROL_TYPE, "urn:upnp-org:serviceId:RenderingControl");
        appendStandardService(sb, bare, DlnaProtocol.SVC_FOLDER_CONNECTION_MANAGER,
                DlnaProtocol.CONNECTION_MANAGER_TYPE, "urn:upnp-org:serviceId:ConnectionManager");
        appendStandardService(sb, bare, DlnaProtocol.SVC_FOLDER_NIRVANA_CONTROL,
                DlnaProtocol.NIRVANA_CONTROL_TYPE, DlnaProtocol.NIRVANA_CONTROL_SERVICE_ID);
        sb.append("</serviceList>\n");
        sb.append("</device>\n");
        sb.append("</root>\n");
        return sb.toString();
    }

    private static void appendStandardService(StringBuilder sb, String udnBare, String svcFolder,
                                              String serviceType, String serviceId) {
        sb.append("<service>\n");
        sb.append("<serviceType>").append(serviceType).append("</serviceType>\n");
        sb.append("<serviceId>").append(serviceId).append("</serviceId>\n");
        // UDN 段转义（防御：UDN 含 & 等字符时不破坏 XML 结构）
        sb.append("<SCPDURL>").append(DlnaProtocol.escapeXml(DlnaProtocol.scpdPath(svcFolder, udnBare)))
                .append("</SCPDURL>\n");
        sb.append("<controlURL>").append(DlnaProtocol.escapeXml(DlnaProtocol.controlPath(svcFolder, udnBare)))
                .append("</controlURL>\n");
        sb.append("<eventSubURL>").append(DlnaProtocol.escapeXml(DlnaProtocol.eventPath(svcFolder, udnBare)))
                .append("</eventSubURL>\n");
        sb.append("</service>\n");
    }

    private static String nz(String value, String fallback) {
        return value == null || value.isEmpty() ? fallback : value;
    }

    // ---------------------------------------------------------------- SCPD 公共片段

    private static String scpdHeader(String serviceType) {
        return "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
                + "<scpd xmlns=\"urn:schemas-upnp-org:service-1-0\">\n"
                + "<specVersion><major>1</major><minor>0</minor></specVersion>\n"
                + "<serviceStateTable>\n";
    }

    private static void stateVariable(StringBuilder sb, String name, String dataType,
                                      String allowedValues) {
        stateVariable(sb, name, dataType, allowedValues, true);
    }

    private static void stateVariable(StringBuilder sb, String name, String dataType,
                                      String allowedValues, boolean sendEvents) {
        sb.append("<stateVariable sendEvents=\"").append(sendEvents ? "yes" : "no")
                .append("\"><name>").append(name)
                .append("</name><dataType>").append(dataType).append("</dataType>");
        if (allowedValues != null) {
            sb.append("<allowedValueList>");
            for (String v : allowedValues.split("\\|")) {
                sb.append("<allowedValue>").append(v).append("</allowedValue>");
            }
            sb.append("</allowedValueList>");
        }
        sb.append("</stateVariable>\n");
    }

    private static void action(StringBuilder sb, String name, String[] inArgs, String[] outArgs) {
        sb.append("<action><name>").append(name).append("</name><argumentList>\n");
        if (inArgs != null) {
            for (int i = 0; i < inArgs.length; i += 2) {
                argument(sb, inArgs[i], "in", inArgs[i + 1]);
            }
        }
        if (outArgs != null) {
            for (int i = 0; i < outArgs.length; i += 2) {
                argument(sb, outArgs[i], "out", outArgs[i + 1]);
            }
        }
        sb.append("</argumentList></action>\n");
    }

    private static void argument(StringBuilder sb, String name, String direction,
                                 String relatedStateVariable) {
        sb.append("<argument><name>").append(name).append("</name><direction>")
                .append(direction).append("</direction>");
        if (relatedStateVariable != null && !relatedStateVariable.isEmpty()) {
            sb.append("<relatedStateVariable>").append(relatedStateVariable)
                    .append("</relatedStateVariable>");
        }
        sb.append("</argument>\n");
    }

    // ---------------------------------------------------------------- AVTransport SCPD

    /**
     * AVTransport:1 SCPD——动作集 = 本实现覆盖集（任务 MVP 列表 + 官方
     * GetTransportSettings/SetPlayMode）；Next/Previous/GetDeviceCapabilities/
     * SetPlayMode 之外的官方动作不声明（声明未实现动作会让控制点误判可调用；
     * 未声明动作被调用时回 UPnPError 401 Invalid Action）。
     */
    public static String buildAvTransportScpd() {
        StringBuilder sb = new StringBuilder(8192);
        sb.append(scpdHeader(DlnaProtocol.AV_TRANSPORT_TYPE));
        stateVariable(sb, "A_ARG_TYPE_InstanceID", "ui4", null);
        stateVariable(sb, "AVTransportURI", "uri", null);
        stateVariable(sb, "AVTransportURIMetaData", "item", null);
        stateVariable(sb, "CurrentTrackURI", "uri", null);
        stateVariable(sb, "CurrentTrackDuration", "ui4", null);
        stateVariable(sb, "CurrentTrackMetaData", "item", null);
        stateVariable(sb, "RelativeTimePosition", "ui4", null);
        stateVariable(sb, "AbsoluteTimePosition", "ui4", null);
        stateVariable(sb, "CurrentMediaDuration", "ui4", null);
        stateVariable(sb, "TransportState", "string",
                "STOPPED|PLAYING|PAUSED_PLAYBACK|TRANSITIONING");
        stateVariable(sb, "TransportStatus", "string",
                "STOPPED|PLAYING|PAUSED_PLAYBACK|TRANSITIONING");
        stateVariable(sb, "TransportPlaySpeed", "string", null);
        stateVariable(sb, "CurrentSpeed", "string", null);
        stateVariable(sb, "PlayMode", "string", null);
        stateVariable(sb, "RecQualityMode", "string", null);
        stateVariable(sb, "Actions", "string", null);
        stateVariable(sb, "A_ARG_TYPE_SeekMode", "string", "REL_TIME|ABS_TIME");
        stateVariable(sb, "LastChange", "string", null);
        sb.append("</serviceStateTable>\n<actionList>\n");

        action(sb, "SetAVTransportURI",
                new String[]{"InstanceID", "A_ARG_TYPE_InstanceID",
                        "CurrentURI", "AVTransportURI",
                        "CurrentURIMetaData", "AVTransportURIMetaData"},
                null);
        action(sb, "Play",
                new String[]{"InstanceID", "A_ARG_TYPE_InstanceID",
                        "Speed", "TransportPlaySpeed"},
                null);
        action(sb, "Pause",
                new String[]{"InstanceID", "A_ARG_TYPE_InstanceID"},
                null);
        action(sb, "Stop",
                new String[]{"InstanceID", "A_ARG_TYPE_InstanceID"},
                null);
        action(sb, "Seek",
                new String[]{"InstanceID", "A_ARG_TYPE_InstanceID",
                        "Unit", "A_ARG_TYPE_SeekMode",
                        "Target", "RelativeTimePosition"},
                null);
        action(sb, "GetPositionInfo",
                new String[]{"InstanceID", "A_ARG_TYPE_InstanceID"},
                new String[]{"Track", "A_ARG_TYPE_InstanceID",
                        "TrackDuration", "CurrentTrackDuration",
                        "TrackMetaData", "CurrentTrackMetaData",
                        "TrackURI", "CurrentTrackURI",
                        "RelTime", "RelativeTimePosition",
                        "AbsTime", "AbsoluteTimePosition",
                        "RelCount", "A_ARG_TYPE_InstanceID",
                        "AbsCount", "A_ARG_TYPE_InstanceID"});
        action(sb, "GetTransportInfo",
                new String[]{"InstanceID", "A_ARG_TYPE_InstanceID"},
                new String[]{"CurrentTransportState", "TransportState",
                        "CurrentTransportStatus", "TransportStatus",
                        "CurrentSpeed", "CurrentSpeed"});
        action(sb, "GetMediaInfo",
                new String[]{"InstanceID", "A_ARG_TYPE_InstanceID"},
                new String[]{"NrTracks", "A_ARG_TYPE_InstanceID",
                        "MediaDuration", "CurrentMediaDuration",
                        "CurrentURI", "AVTransportURI",
                        "CurrentURIMetaData", "AVTransportURIMetaData",
                        "NextURI", "AVTransportURI",
                        "NextURIMetaData", "AVTransportURIMetaData",
                        "PlayMedium", "A_ARG_TYPE_SeekMode",
                        "RecordMedium", "A_ARG_TYPE_SeekMode",
                        "WriteStatus", "A_ARG_TYPE_SeekMode"});
        action(sb, "GetTransportSettings",
                new String[]{"InstanceID", "A_ARG_TYPE_InstanceID"},
                new String[]{"PlayMode", "PlayMode",
                        "RecQualityMode", "RecQualityMode"});
        action(sb, "GetCurrentTransportActions",
                new String[]{"InstanceID", "A_ARG_TYPE_InstanceID"},
                new String[]{"Actions", "Actions"});
        action(sb, "SetPlayMode",
                new String[]{"InstanceID", "A_ARG_TYPE_InstanceID",
                        "NewPlayMode", "PlayMode"},
                null);

        sb.append("</actionList>\n</scpd>\n");
        return sb.toString();
    }

    // ---------------------------------------------------------------- ConnectionManager SCPD

    /**
     * ConnectionManager:1 SCPD——只声明实现的两个动作（GetProtocolInfo /
     * GetCurrentConnectionIDs）；GetCurrentConnectionInfo 不声明（投屏推送
     * 场景控制点不调用连接管理）。
     */
    public static String buildConnectionManagerScpd() {
        StringBuilder sb = new StringBuilder(2048);
        sb.append(scpdHeader(DlnaProtocol.CONNECTION_MANAGER_TYPE));
        stateVariable(sb, "Source", "string", null);
        stateVariable(sb, "Sink", "string", null);
        stateVariable(sb, "CurrentConnectionIDs", "string", null);
        sb.append("</serviceStateTable>\n<actionList>\n");
        action(sb, "GetProtocolInfo", null,
                new String[]{"Source", "Source", "Sink", "Sink"});
        action(sb, "GetCurrentConnectionIDs", null,
                new String[]{"CurrentConnectionIDs", "CurrentConnectionIDs"});
        sb.append("</actionList>\n</scpd>\n");
        return sb.toString();
    }

    // ---------------------------------------------------------------- RenderingControl SCPD

    /**
     * RenderingControl:1 SCPD——GetMute/SetMute/GetVolume/SetVolume 四动作
     * （手机控制点音量条所需最小集；ListPresets/SelectPreset 不做）。
     */
    public static String buildRenderingControlScpd() {
        StringBuilder sb = new StringBuilder(2048);
        sb.append(scpdHeader(DlnaProtocol.RENDERING_CONTROL_TYPE));
        stateVariable(sb, "A_ARG_TYPE_Channel", "ui4", null);
        stateVariable(sb, "A_ARG_TYPE_Volume", "i4", null);
        stateVariable(sb, "A_ARG_TYPE_Mute", "boolean", null);
        stateVariable(sb, "LastChange", "string", null);
        sb.append("</serviceStateTable>\n<actionList>\n");
        action(sb, "GetMute",
                new String[]{"InstanceID", "A_ARG_TYPE_InstanceID",
                        "Channel", "A_ARG_TYPE_Channel"},
                new String[]{"CurrentMute", "A_ARG_TYPE_Mute"});
        action(sb, "SetMute",
                new String[]{"InstanceID", "A_ARG_TYPE_InstanceID",
                        "Channel", "A_ARG_TYPE_Channel",
                        "DesiredMute", "A_ARG_TYPE_Mute"},
                null);
        action(sb, "GetVolume",
                new String[]{"InstanceID", "A_ARG_TYPE_InstanceID",
                        "Channel", "A_ARG_TYPE_Channel"},
                new String[]{"CurrentVolume", "A_ARG_TYPE_Volume"});
        action(sb, "SetVolume",
                new String[]{"InstanceID", "A_ARG_TYPE_InstanceID",
                        "Channel", "A_ARG_TYPE_Channel",
                        "DesiredVolume", "A_ARG_TYPE_Volume"},
                null);
        sb.append("</actionList>\n</scpd>\n");
        return sb.toString();
    }

    // ---------------------------------------------------------------- NirvanaControl SCPD（私有）

    /**
     * NirvanaControl:3 SCPD——按官方实测抓取原文复刻（8 动作 + 5 状态变量；
     * 观测顺序 actionList 在前、serviceStateTable 在后，stateVariable 均
     * sendEvents="no"）。动作签名（观测）：
     * <ul>
     *   <li>GetAppInfo → PackageName/AppKey/Signature/CurrentSignedIn(bool)</li>
     *   <li>LoginWithCode(Code) —— 扫码登录，本实现不做（无 B 站账号体系）</li>
     *   <li>PrepareForMirrorProjection → ScreenWidth/ScreenHeight/PushUrl</li>
     *   <li>SetDanmakuSwitch(DesiredSwitch) / AppendDanmaku(Content,Size,Type,
     *       Color,DanmakuId,Action) —— 弹幕推送，本实现不做</li>
     *   <li>GetPlayInfo(Params) → Content / GetAccountInfo → VipInfo(i4) /
     *       SwitchQuality(Qn) —— 云播放上下文，本实现不做</li>
     * </ul>
     * 声明 SCPD 使发现层与官方一致；控制面仅 GetAppInfo 如实应答，其余回
     * UPnPError 501（见 DlnaCastService.handleNirvanaControl）。
     */
    public static String buildNirvanaControlScpd() {
        StringBuilder sb = new StringBuilder(4096);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<scpd xmlns=\"urn:schemas-upnp-org:service-1-0\">\n");
        sb.append("<specVersion><major>1</major><minor>0</minor></specVersion>\n");
        sb.append("<actionList>\n");
        action(sb, "GetAppInfo", null,
                new String[]{"PackageName", "A_ARG_TYPE_UnlimitedString",
                        "AppKey", "A_ARG_TYPE_UnlimitedString",
                        "Signature", "A_ARG_TYPE_UnlimitedString",
                        "CurrentSignedIn", "SignedIn"});
        action(sb, "LoginWithCode",
                new String[]{"Code", "A_ARG_TYPE_UnlimitedString"}, null);
        action(sb, "PrepareForMirrorProjection", null,
                new String[]{"ScreenWidth", "A_ARG_TYPE_ScreenResolution",
                        "ScreenHeight", "A_ARG_TYPE_ScreenResolution",
                        "PushUrl", "A_ARG_TYPE_UnlimitedString"});
        action(sb, "SetDanmakuSwitch",
                new String[]{"DesiredSwitch", "DanmakuSwitch"}, null);
        action(sb, "AppendDanmaku",
                new String[]{"Content", "A_ARG_TYPE_UnlimitedString",
                        "Size", "A_ARG_TYPE_UnlimitedInt",
                        "Type", "A_ARG_TYPE_UnlimitedInt",
                        "Color", "A_ARG_TYPE_UnlimitedInt",
                        "DanmakuId", "A_ARG_TYPE_UnlimitedString",
                        "Action", "A_ARG_TYPE_UnlimitedString"}, null);
        action(sb, "GetPlayInfo",
                new String[]{"Params", "A_ARG_TYPE_UnlimitedString"},
                new String[]{"Content", "A_ARG_TYPE_UnlimitedString"});
        action(sb, "GetAccountInfo", null,
                new String[]{"VipInfo", "A_ARG_TYPE_UnlimitedInt"});
        action(sb, "SwitchQuality",
                new String[]{"Qn", "A_ARG_TYPE_UnlimitedInt"}, null);
        sb.append("</actionList>\n");
        sb.append("<serviceStateTable>\n");
        stateVariable(sb, "A_ARG_TYPE_UnlimitedString", "string", null, false);
        stateVariable(sb, "A_ARG_TYPE_UnlimitedInt", "i4", null, false);
        stateVariable(sb, "A_ARG_TYPE_ScreenResolution", "ui4", null, false);
        stateVariable(sb, "SignedIn", "boolean", null, false);
        stateVariable(sb, "DanmakuSwitch", "boolean", null, false);
        sb.append("</serviceStateTable>\n</scpd>\n");
        return sb.toString();
    }
}
