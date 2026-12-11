package com.wintersold1er.bilitv.cast;

/**
 * 网络变化后 LAN IP 重解析的处置判定（纯函数，无 Android 依赖，JVM 可单测）。
 *
 * <p><b>缺陷背景</b>：旧实现仅在 startHttpServer 时解析一次 LAN IP，网络后连/
 * 切换（Wi-Fi 更换、热点、以太网插拔）后 SSDP LOCATION 仍指向旧地址，控制点
 * 拉取 description.xml 必败。修复口径：服务注册网络变化回调（API 24+
 * registerDefaultNetworkCallback；21-23 registerNetworkCallback(NetworkRequest,
 * ...)），每次事件重跑 findLanIp() 后由 {@link #classify} 判定动作：
 * <ul>
 *   <li>{@link Action#NONE}：新旧一致（含双方不可用）→ 不动 locationUrl、
 *       不重广播（onCapabilitiesChanged 风暴无冗余更新）；</li>
 *   <li>{@link Action#UPDATE}：出现可用新 IP（含首次 null→IP）→ 更新
 *       baseUrl/locationUrl（HTTP 端口不变），立即重播 ssdp:alive；</li>
 *   <li>{@link Action#SUPPRESS}：IP 丢失（→null）→ locationUrl 置 null，
 *       handleSsdpDatagram / sendAliveNotify 既有守卫停止应答与广播
 *       （绝不广播 127.0.0.1 等不可达地址）；服务层随后主动发 ssdp:byebye
 *       令控制点即时判离线（见 DlnaCastService.sendByebyeBurst）。</li>
 * </ul>
 */
public final class CastNetworkChange {

    /** IP 变化后的处置动作。 */
    public enum Action {
        /** 新旧一致（含双方 null/空串）：无更新、无重广播。 */
        NONE,
        /** 出现可用新 IP（含首次已知）：更新 LOCATION 并重播 alive。 */
        UPDATE,
        /** 丢失可用 IP：停止 SSDP 应答/广播（locationUrl 置 null）并主动 byebye。 */
        SUPPRESS
    }

    private CastNetworkChange() {
    }

    /**
     * 由新旧 IP 判定处置动作。「可用」= 非 null 且非空串（findLanIp 契约返回
     * null 或合法 IPv4 串；空串为防御口径，与 null 同义）。
     *
     * <ul>
     *   <li>双方可用：相等 → NONE，不等 → UPDATE（换网/换热点）；</li>
     *   <li>双方不可用：NONE（仍无候选，无需动作）；</li>
     *   <li>一方可用：可用方为 new → UPDATE（含首次 null→IP），
     *       可用方为 previous → SUPPRESS（断网）。</li>
     * </ul>
     */
    public static Action classify(String previousIp, String newIp) {
        boolean previousUsable = isUsable(previousIp);
        boolean nextUsable = isUsable(newIp);
        if (previousUsable && nextUsable) {
            return previousIp.equals(newIp) ? Action.NONE : Action.UPDATE;
        }
        if (!previousUsable && !nextUsable) {
            return Action.NONE;
        }
        return nextUsable ? Action.UPDATE : Action.SUPPRESS;
    }

    /**
     * 由 IP 与 HTTP 端口构造 baseUrl；IP 不可用或端口非法（&lt;=0，HTTP 未启动/
     * 绑定失败）→ null（调用方据此把 locationUrl 置空，SSDP 静默）。
     */
    public static String buildBaseUrl(String ip, int port) {
        if (!isUsable(ip) || port <= 0) {
            return null;
        }
        return "http://" + ip + ":" + port;
    }

    private static boolean isUsable(String ip) {
        return ip != null && !ip.isEmpty();
    }
}