package com.wintersold1er.bilitv.cast;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * 投屏可达本机 IPv4 选择（纯函数，从 {@link DlnaCastService} 的网卡枚举逻辑抽取，供单测）。
 *
 * <p><b>缺陷背景</b>：旧实现（findLanIp）在无站点本地 IPv4 时回退 {@code 127.0.0.1}，
 * SSDP LOCATION / 设备描述 URL 因此对投屏控制点不可达（控制点拿不到
 * description.xml，投屏必败）。修复口径：<b>永不返回回环占位地址</b>——无候选时
 * 返回 {@code null}，由上层决定降级（跳过 SSDP 应答/广播，见 DlnaCastService
 * startHttpServer / handleSsdpDatagram / sendAliveNotify 的 locationUrl==null 守卫）。
 *
 * <p><b>候选硬过滤</b>（全部满足才进入候选集）：
 * <ul>
 *   <li>up（接口已启用）；</li>
 *   <li>非 loopback；</li>
 *   <li>非 point-to-point（p2p 直连接口不代表局域网可达地址）；</li>
 *   <li>支持 multicast（SSDP 发现依赖组播收发）；</li>
 *   <li>至少一个站点本地 IPv4（10/8、172.16/12、192.168/16；调用方用
 *       {@code InetAddress.isSiteLocalAddress()} 预筛后以字符串传入）。</li>
 * </ul>
 *
 * <p><b>优先级分层</b>（层号小者优先；同层取枚举序最先出现者，结果确定性）：
 * <ol>
 *   <li>T0 Wi-Fi 实体网卡（名以 wlan/wl 开头且非虚拟）；</li>
 *   <li>T1 以太网实体网卡（名以 eth/en 开头且非虚拟）；</li>
 *   <li>T2 其它实体接口（非虚拟、名字无前缀特征，如 rmnet0）；</li>
 *   <li>T3 虚拟接口（名字含 docker/veth/virbr/vnet/tun/tap/br-/tailscale/utun
 *       前缀，或 {@code NetworkInterface.isVirtual()}==true，API 24+ 才有该判定，
 *       低版本由服务侧传 false）——仅当无任何实体候选时兜底使用。</li>
 * </ol>
 *
 * <p>服务侧回退链：{@link #selectIp(List)} 无候选 → ConnectivityManager
 * activeNetwork 的 LinkProperties 链路地址经 {@link #selectFromAddresses(List)}
 * 取首个合法 IPv4 → 仍无则服务返回 null（绝不回 127.0.0.1）。
 */
public final class CastIpSelector {

    /** 优先级层：Wi-Fi 实体网卡。 */
    static final int TIER_WIFI = 0;
    /** 优先级层：以太网实体网卡。 */
    static final int TIER_ETHERNET = 1;
    /** 优先级层：其它实体接口（非虚拟）。 */
    static final int TIER_OTHER_PHYSICAL = 2;
    /** 优先级层：虚拟接口（最后兜底）。 */
    static final int TIER_VIRTUAL = 3;

    /**
     * 虚拟接口名前缀（通用规则，与 isVirtual() 判定互补；Linux/Android 常见
     * 容器/隧道/VPN 虚拟网卡命名）。可按需扩充，不做测试特判。
     */
    private static final String[] VIRTUAL_NAME_PREFIXES = {
            "docker", "veth", "virbr", "vnet", "tun", "tap", "br-", "tailscale", "utun",
    };

    private CastIpSelector() {
    }

    /**
     * 网卡快照：平台无关的纯函数输入。字段由服务侧从 {@link java.net.NetworkInterface}
     * 采集（API 版本守卫在采集侧），siteLocalIpv4 为已预筛的站点本地 IPv4 主机地址串。
     */
    public static final class IfaceSnapshot {
        /** 接口名（可能为 null，按空串处理）。 */
        public final String name;
        /** NetworkInterface.isUp()。 */
        public final boolean up;
        /** NetworkInterface.isLoopback()。 */
        public final boolean loopback;
        /** NetworkInterface.isPointToPoint()。 */
        public final boolean pointToPoint;
        /** NetworkInterface.isVirtual()（API 24+；低版本采集侧传 false）。 */
        public final boolean virtual;
        /** NetworkInterface.supportsMulticast()（API 23+；低版本采集侧传 true）。 */
        public final boolean multicast;
        /** 站点本地 IPv4 主机地址（可为空列表 = 无 IPv4，如 IPv6-only 接口）。 */
        public final List<String> siteLocalIpv4;

        public IfaceSnapshot(String name, boolean up, boolean loopback,
                boolean pointToPoint, boolean virtual, boolean multicast,
                @Nullable List<String> siteLocalIpv4) {
            this.name = name;
            this.up = up;
            this.loopback = loopback;
            this.pointToPoint = pointToPoint;
            this.virtual = virtual;
            this.multicast = multicast;
            this.siteLocalIpv4 = siteLocalIpv4 == null
                    ? new ArrayList<String>()
                    : new ArrayList<String>(siteLocalIpv4);
        }
    }

    /**
     * 从网卡快照集中选投屏可达 IPv4：硬过滤 + 分层优先级（见类 javadoc）。
     *
     * @return 选中接口的首个站点本地 IPv4；无候选（含 null/空入参）返回 {@code null}。
     *         <b>绝不返回 127.0.0.1 之类回环占位。</b>
     */
    @Nullable
    public static String selectIp(@Nullable List<IfaceSnapshot> snapshots) {
        if (snapshots == null) {
            return null;
        }
        String bestIp = null;
        int bestTier = Integer.MAX_VALUE;
        for (IfaceSnapshot s : snapshots) {
            if (s == null || !isCandidate(s)) {
                continue;
            }
            int tier = tierOf(s);
            if (tier < bestTier) {
                bestTier = tier;
                bestIp = s.siteLocalIpv4.get(0);
            }
        }
        return bestIp;
    }

    /**
     * LinkProperties 回退路径：从（调用方已按站点本地 IPv4 预筛的）地址串列表
     * 取首个合法 IPv4 点分四段。防御性校验格式，垃圾串跳过。
     *
     * @return 首个合法 IPv4；无则 {@code null}。
     */
    @Nullable
    public static String selectFromAddresses(@Nullable List<String> siteLocalIpv4) {
        if (siteLocalIpv4 == null) {
            return null;
        }
        for (String ip : siteLocalIpv4) {
            if (ip != null && isDottedQuadIpv4(ip)) {
                return ip;
            }
        }
        return null;
    }

    /** 硬过滤：up、非 loopback、非 p2p、支持 multicast、有站点本地 IPv4。 */
    static boolean isCandidate(IfaceSnapshot s) {
        return s.up && !s.loopback && !s.pointToPoint && s.multicast
                && !s.siteLocalIpv4.isEmpty();
    }

    /** 分层：Wi-Fi 实体 &gt; 以太网实体 &gt; 其它实体 &gt; 虚拟。 */
    static int tierOf(IfaceSnapshot s) {
        if (s.virtual || isVirtualName(s.name)) {
            return TIER_VIRTUAL;
        }
        String n = s.name == null ? "" : s.name;
        if (n.startsWith("wlan") || n.startsWith("wl")) {
            return TIER_WIFI;
        }
        if (n.startsWith("eth") || n.startsWith("en")) {
            return TIER_ETHERNET;
        }
        return TIER_OTHER_PHYSICAL;
    }

    /** 名字前缀启发式判定虚拟接口（大小写不敏感；null 名返回 false）。 */
    static boolean isVirtualName(@Nullable String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase();
        for (String prefix : VIRTUAL_NAME_PREFIXES) {
            if (lower.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /** IPv4 点分四段格式校验（每段 0-255，无符号/空白）。 */
    static boolean isDottedQuadIpv4(String ip) {
        String[] parts = ip.split("\\.", -1);
        if (parts.length != 4) {
            return false;
        }
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 3) {
                return false;
            }
            for (int i = 0; i < part.length(); i++) {
                char c = part.charAt(i);
                if (c < '0' || c > '9') {
                    return false;
                }
            }
            int value = Integer.parseInt(part);
            if (value > 255) {
                return false;
            }
        }
        return true;
    }
}