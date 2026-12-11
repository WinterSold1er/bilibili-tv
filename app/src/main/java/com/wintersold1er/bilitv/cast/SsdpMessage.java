package com.wintersold1er.bilitv.cast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

/**
 * SSDP M-SEARCH 解析 + 应答构造——纯函数，无 Android 依赖，JVM 可单测。
 *
 * <p>取证（note#807）：手机 B 站 App 用标准 M-SEARCH 发现电视
 * （{@code ST: urn:schemas-upnp-org:device:MediaRenderer:1}、
 * {@code HOST: 239.255.255.250:1900}），官方设备串见 libnirvana.so
 * （239.255.255.250、/bilibili/description.xml、MediaRenderer:1）。
 * 应答按 UPnP DA 1.1 §1.1.3：ST 回显搜索目标；USN 按搜索对象层级
 * （设备=uuid:UDN / rootdevice=uuid:UDN::upnp:rootdevice /
 * 服务=uuid:UDN::serviceType）；MX 随机延迟由服务层执行
 * （{@link #randomDelayMillis} 提供确定性可测的延迟上界计算）。
 */
public final class SsdpMessage {

    /** 解析后的 M-SEARCH 请求。 */
    public static final class MSearch {
        /** ST 头（搜索目标）。 */
        public final String st;
        /** MAN 头（"ssdp:discover"；缺失时宽容放行）。 */
        public final String man;
        /** MX 头（应答延迟上限秒；缺失=3，非法/负值=0，上限 120）。 */
        public final int mx;

        MSearch(String st, String man, int mx) {
            this.st = st;
            this.man = man;
            this.mx = mx;
        }
    }

    private static final int MX_DEFAULT = 3;
    private static final int MX_MAX = 120;

    private SsdpMessage() {
    }

    // ---------------------------------------------------------------- 解析

    /**
     * 解析 M-SEARCH 请求报文（已按 UDP 数据报读全的文本）。
     * 请求行非 {@code M-SEARCH * HTTP/1.x} → null；无 ST 头 → null
     * （ST 是应答决策的唯一必要输入；MAN 缺失宽容放行）。
     */
    public static MSearch parseMSearch(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        // SSDP 数据报可能以 \n 换行（非严格 \r\n）：两种都接受
        String normalized = raw.replace("\r\n", "\n");
        String[] lines = normalized.split("\n");
        if (lines.length == 0) {
            return null;
        }
        String requestLine = lines[0].trim();
        // M-SEARCH * HTTP/1.1（也宽容 M-SEARCH 后的其它 target）
        String[] rl = requestLine.split("\\s+");
        if (rl.length < 3 || !rl[0].equalsIgnoreCase("M-SEARCH")) {
            return null;
        }
        String st = null;
        String man = null;
        int mx = MX_DEFAULT;
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) {
                continue;
            }
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String key = line.substring(0, colon).trim().toLowerCase(Locale.US);
            String value = line.substring(colon + 1).trim();
            if (key.equals("st")) {
                st = value;
            } else if (key.equals("man")) {
                man = value;
            } else if (key.equals("mx")) {
                try {
                    mx = Integer.parseInt(value);
                } catch (NumberFormatException e) {
                    mx = MX_DEFAULT;
                }
            }
        }
        if (st == null || st.isEmpty()) {
            return null;
        }
        if (mx < 0) {
            mx = 0;
        }
        if (mx > MX_MAX) {
            mx = MX_MAX;
        }
        return new MSearch(st, man, mx);
    }

    /**
     * 是否应答该搜索目标：ssdp:all / upnp:rootdevice / 本设备类型
     * （含 DLNA 变体）/ 四个已实现服务类型（含私有 NirvanaControl——官方
     * 设备同样 advertise 它，实测 SSDP 抓包确认）。其它 ST（如
     * InternetGatewayDevice）不应答——避免噪音也避免控制点误判。
     */
    public static boolean shouldRespond(String st) {
        if (st == null) {
            return false;
        }
        String s = st.trim();
        return s.equals("ssdp:all")
                || s.equals("upnp:rootdevice")
                || s.equals(DlnaProtocol.DEVICE_TYPE)
                || s.equals(DlnaProtocol.DLNA_DEVICE_TYPE)
                || s.equals(DlnaProtocol.AV_TRANSPORT_TYPE)
                || s.equals(DlnaProtocol.CONNECTION_MANAGER_TYPE)
                || s.equals(DlnaProtocol.RENDERING_CONTROL_TYPE)
                || s.equals(DlnaProtocol.NIRVANA_CONTROL_TYPE);
    }

    /**
     * 应答 USN：按搜索对象层级——
     * ssdp:all/设备类型 → {@code uuid:<udn>}；rootdevice →
     * {@code uuid:<udn>::upnp:rootdevice}；服务类型 → {@code uuid:<udn>::<serviceType>}。
     */
    public static String usnFor(String udn, String st) {
        String base = "uuid:" + udn;
        if (st == null) {
            return base;
        }
        String s = st.trim();
        if (s.equals("upnp:rootdevice")) {
            return base + "::upnp:rootdevice";
        }
        if (s.startsWith("urn:schemas-upnp-org:service:")
                || s.startsWith("urn:dlna-org:service:")
                || s.startsWith("urn:app-bilibili-com:service:")) {
            return base + "::" + s;
        }
        return base;
    }

    /**
     * 随机延迟上界（毫秒）：{@code min(mx, 3) * 1000}——UPnP DA 允许 0..MX 秒
     * 随机延迟；MX 异常大（>3）时钳到 3 秒（控制点实测 MX≤3，防止畸形 MX
     * 拖死应答线程）。确定性纯函数（随机数由调用方施加）。
     */
    public static int randomDelayCeilingMillis(int mx) {
        int capped = Math.min(Math.max(mx, 0), 3);
        return capped * 1000;
    }

    // ---------------------------------------------------------------- 应答构造

    /**
     * 构造 M-SEARCH 应答报文（UPnP DA 1.1 §1.1.3 头集）：
     * CACHE-CONTROL / ST（回显）/ USN / EXT / LOCATION / SERVER /
     * BOOTID.UPNP.ORG / CONFIGID.UPNP.ORG / DATE。
     *
     * @param udn      设备 UDN（"uuid:..." 完整串或裸 uuid 均可）
     * @param location 设备描述完整 URL（http://lanIp:port/bilibili/description.xml）
     * @param st       回显的搜索目标
     */
    public static String buildResponse(String udn, String location, String st) {
        String bareUdn = udn != null && udn.startsWith("uuid:") ? udn.substring(5) : udn;
        StringBuilder sb = new StringBuilder(512);
        sb.append("HTTP/1.1 200 OK\r\n");
        sb.append("CACHE-CONTROL: max-age=").append(DlnaProtocol.SSDP_CACHE_MAX_AGE).append("\r\n");
        sb.append("ST: ").append(st == null ? DlnaProtocol.DEVICE_TYPE : st).append("\r\n");
        sb.append("USN: ").append(usnFor(bareUdn, st)).append("\r\n");
        sb.append("EXT:\r\n");
        sb.append("LOCATION: ").append(location == null ? "" : location).append("\r\n");
        sb.append("SERVER: ").append(DlnaProtocol.SERVER).append("\r\n");
        sb.append("BOOTID.UPNP.ORG: 1\r\n");
        sb.append("CONFIGID.UPNP.ORG: 1\r\n");
        sb.append("DATE: ").append(rfc1123Gmt(new Date())).append("\r\n");
        sb.append("\r\n");
        return sb.toString();
    }

    /**
     * 构造 NOTIFY ssdp:alive 报文组（服务层启动后/周期广播）。
     *
     * <p>官方实测（pcap 取证，PROTOCOL_NOTES.md §2.4）：每次 alive 广播发
     * 7 条独立 NOTIFY——rootdevice、裸 uuid、设备类型、四个服务（含私有
     * NirvanaControl:3）；USN 层级 uuid:&lt;hex&gt;::&lt;对象&gt;（裸 uuid 条目
     * USN 无 :: 后缀）。头集与 M-SEARCH 应答同构（NTS/NT/BOOTID/CONFIGID
     * 差异项）。官方多条之间约 50ms 间隔，本实现同突发发送（间隔非协议
     * 语义，控制点按 max-age 收敛）。
     */
    public static List<String> buildAliveNotifies(String udn, String location) {
        String bareUdn = udn != null && udn.startsWith("uuid:") ? udn.substring(5) : udn;
        List<String> out = new ArrayList<>(7);
        // 1. rootdevice
        out.add(alivePacket(bareUdn, location, "upnp:rootdevice",
                "uuid:" + bareUdn + "::upnp:rootdevice"));
        // 2. 裸 uuid（USN 无 :: 后缀）
        out.add(alivePacket(bareUdn, location, "uuid:" + bareUdn,
                "uuid:" + bareUdn));
        // 3. 设备类型
        out.add(alivePacket(bareUdn, location, DlnaProtocol.DEVICE_TYPE,
                "uuid:" + bareUdn + "::" + DlnaProtocol.DEVICE_TYPE));
        // 4-7. 四个服务（官方实测顺序：AVTransport → RenderingControl →
        // ConnectionManager → NirvanaControl）
        out.add(alivePacket(bareUdn, location, DlnaProtocol.AV_TRANSPORT_TYPE,
                "uuid:" + bareUdn + "::" + DlnaProtocol.AV_TRANSPORT_TYPE));
        out.add(alivePacket(bareUdn, location, DlnaProtocol.RENDERING_CONTROL_TYPE,
                "uuid:" + bareUdn + "::" + DlnaProtocol.RENDERING_CONTROL_TYPE));
        out.add(alivePacket(bareUdn, location, DlnaProtocol.CONNECTION_MANAGER_TYPE,
                "uuid:" + bareUdn + "::" + DlnaProtocol.CONNECTION_MANAGER_TYPE));
        out.add(alivePacket(bareUdn, location, DlnaProtocol.NIRVANA_CONTROL_TYPE,
                "uuid:" + bareUdn + "::" + DlnaProtocol.NIRVANA_CONTROL_TYPE));
        return out;
    }

    /**
     * 构造 NOTIFY ssdp:byebye 报文组（网络丢失 SUPPRESS / 服务优雅停止）。
     *
     * <p>UPnP DA 1.1 §1.3.2（Device Shutdown）：设备下线应对其发过的每条
     * alive 公告立即发 byebye，令控制点无需等 max-age 过期即判离线。报文
     * 集与 USN/NT 层级与 {@link #buildAliveNotifies} 完全同构（7 条：
     * rootdevice、裸 uuid、设备类型、四个服务，同序）；差异：NTS 为
     * ssdp:byebye、<b>不带 LOCATION</b>（地址已不可达/即将下线，携带无
     * 意义）、<b>不带 CACHE-CONTROL</b>（下线声明不承载缓存语义，Cling
     * 等主流栈同此口径）。
     */
    public static List<String> buildByebyeNotifies(String udn) {
        String bareUdn = udn != null && udn.startsWith("uuid:") ? udn.substring(5) : udn;
        List<String> out = new ArrayList<>(7);
        // 1. rootdevice
        out.add(byebyePacket(bareUdn, "upnp:rootdevice",
                "uuid:" + bareUdn + "::upnp:rootdevice"));
        // 2. 裸 uuid（USN 无 :: 后缀）
        out.add(byebyePacket(bareUdn, "uuid:" + bareUdn,
                "uuid:" + bareUdn));
        // 3. 设备类型
        out.add(byebyePacket(bareUdn, DlnaProtocol.DEVICE_TYPE,
                "uuid:" + bareUdn + "::" + DlnaProtocol.DEVICE_TYPE));
        // 4-7. 四个服务（与 alive 同序：AVTransport → RenderingControl →
        // ConnectionManager → NirvanaControl）
        out.add(byebyePacket(bareUdn, DlnaProtocol.AV_TRANSPORT_TYPE,
                "uuid:" + bareUdn + "::" + DlnaProtocol.AV_TRANSPORT_TYPE));
        out.add(byebyePacket(bareUdn, DlnaProtocol.RENDERING_CONTROL_TYPE,
                "uuid:" + bareUdn + "::" + DlnaProtocol.RENDERING_CONTROL_TYPE));
        out.add(byebyePacket(bareUdn, DlnaProtocol.CONNECTION_MANAGER_TYPE,
                "uuid:" + bareUdn + "::" + DlnaProtocol.CONNECTION_MANAGER_TYPE));
        out.add(byebyePacket(bareUdn, DlnaProtocol.NIRVANA_CONTROL_TYPE,
                "uuid:" + bareUdn + "::" + DlnaProtocol.NIRVANA_CONTROL_TYPE));
        return out;
    }

    private static String byebyePacket(String bareUdn, String nt, String usn) {
        StringBuilder sb = new StringBuilder(256);
        sb.append("NOTIFY * HTTP/1.1\r\n");
        sb.append("HOST: ").append(DlnaProtocol.SSDP_GROUP).append(":")
                .append(DlnaProtocol.SSDP_PORT).append("\r\n");
        sb.append("NT: ").append(nt).append("\r\n");
        sb.append("NTS: ssdp:byebye\r\n");
        sb.append("USN: ").append(usn).append("\r\n");
        sb.append("SERVER: ").append(DlnaProtocol.SERVER).append("\r\n");
        sb.append("BOOTID.UPNP.ORG: 1\r\n");
        sb.append("CONFIGID.UPNP.ORG: 1\r\n");
        sb.append("\r\n");
        return sb.toString();
    }

    private static String alivePacket(String bareUdn, String location, String nt, String usn) {
        StringBuilder sb = new StringBuilder(512);
        sb.append("NOTIFY * HTTP/1.1\r\n");
        sb.append("HOST: ").append(DlnaProtocol.SSDP_GROUP).append(":")
                .append(DlnaProtocol.SSDP_PORT).append("\r\n");
        sb.append("CACHE-CONTROL: max-age=").append(DlnaProtocol.SSDP_CACHE_MAX_AGE).append("\r\n");
        sb.append("NT: ").append(nt).append("\r\n");
        sb.append("NTS: ssdp:alive\r\n");
        sb.append("USN: ").append(usn).append("\r\n");
        sb.append("LOCATION: ").append(location == null ? "" : location).append("\r\n");
        sb.append("SERVER: ").append(DlnaProtocol.SERVER).append("\r\n");
        sb.append("BOOTID.UPNP.ORG: 1\r\n");
        sb.append("CONFIGID.UPNP.ORG: 1\r\n");
        sb.append("\r\n");
        return sb.toString();
    }

    /** RFC 1123 GMT 时间串（SSDP DATE 头）：EEE, dd MMM yyyy HH:mm:ss 'GMT'。 */
    public static String rfc1123Gmt(Date date) {
        SimpleDateFormat fmt = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("GMT"));
        return fmt.format(date == null ? new Date() : date);
    }

    /** 头部小写键值 Map → 取头（服务层复用；大小写不敏感）。 */
    public static String headerOf(Map<String, String> headers, String name) {
        if (headers == null || name == null) {
            return null;
        }
        String v = headers.get(name);
        if (v != null) {
            return v;
        }
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(name)) {
                return e.getValue();
            }
        }
        return null;
    }
}
