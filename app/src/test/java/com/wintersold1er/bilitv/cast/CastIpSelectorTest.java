package com.wintersold1er.bilitv.cast;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * {@link CastIpSelector} 纯函数单测：候选硬过滤、分层优先级（Wi-Fi &gt; 以太网 &gt;
 * 其它实体 &gt; 虚拟）、虚拟接口干扰、无候选 null 语义（绝不回 127.0.0.1）、
 * LinkProperties 回退地址选择。全部真实断言，无 mock。
 */
public class CastIpSelectorTest {

    // ---------------------------------------------------------------- 构造辅助

    private static CastIpSelector.IfaceSnapshot iface(String name, boolean up,
            boolean loopback, boolean p2p, boolean virtual, boolean multicast,
            String... ipv4) {
        return new CastIpSelector.IfaceSnapshot(name, up, loopback, p2p, virtual,
                multicast, Arrays.asList(ipv4));
    }

    /** 正常实体 Wi-Fi 网卡（T0）。 */
    private static CastIpSelector.IfaceSnapshot wlan0() {
        return iface("wlan0", true, false, false, false, true, "192.168.1.100");
    }

    /** 正常实体以太网网卡（T1）。 */
    private static CastIpSelector.IfaceSnapshot eth0() {
        return iface("eth0", true, false, false, false, true, "10.0.0.66");
    }

    // ---------------------------------------------------------------- 硬过滤

    @Test
    public void selectIp_loopbackOnlyReturnsNull() {
        // 仅回环：127.0.0.1 不得被返回（旧缺陷即回退此地址）
        List<CastIpSelector.IfaceSnapshot> snaps = Collections.singletonList(
                iface("lo", true, true, false, false, true, "127.0.0.1"));
        assertNull(CastIpSelector.selectIp(snaps));
    }

    @Test
    public void selectIp_nullOrEmptyListReturnsNull() {
        assertNull(CastIpSelector.selectIp(null));
        assertNull(CastIpSelector.selectIp(Collections.<CastIpSelector.IfaceSnapshot>emptyList()));
        assertNull(CastIpSelector.selectIp(Arrays.asList(
                (CastIpSelector.IfaceSnapshot) null)));
    }

    @Test
    public void selectIp_downInterfaceExcluded() {
        CastIpSelector.IfaceSnapshot downWlan =
                iface("wlan0", false, false, false, false, true, "192.168.1.100");
        // 唯一候选 down：无候选
        assertNull(CastIpSelector.selectIp(Collections.singletonList(downWlan)));
        // down 的 wlan 不得压过 up 的 eth
        assertEquals("10.0.0.66", CastIpSelector.selectIp(
                Arrays.asList(downWlan, eth0())));
    }

    @Test
    public void selectIp_pointToPointExcluded() {
        CastIpSelector.IfaceSnapshot p2p =
                iface("p2p0", true, false, true, false, true, "192.168.49.1");
        assertNull(CastIpSelector.selectIp(Collections.singletonList(p2p)));
        assertEquals("192.168.1.100", CastIpSelector.selectIp(
                Arrays.asList(p2p, wlan0())));
    }

    @Test
    public void selectIp_multicastRequired() {
        // 不支持组播的接口（SSDP 收发不了）不得作为 LOCATION 载体
        CastIpSelector.IfaceSnapshot noMcast =
                iface("eth0", true, false, false, false, false, "10.0.0.66");
        assertNull(CastIpSelector.selectIp(Collections.singletonList(noMcast)));
        // 有组播的 wlan 优先于无组播的 eth（即便 eth 枚举在前）
        assertEquals("192.168.1.100", CastIpSelector.selectIp(
                Arrays.asList(noMcast, wlan0())));
    }

    @Test
    public void selectIp_ipv6OnlyInterfaceWithoutIpv4ReturnsNull() {
        // IPv6-only：快照无站点本地 IPv4（服务侧预筛后为空列表）→ 无候选
        CastIpSelector.IfaceSnapshot v6Only = new CastIpSelector.IfaceSnapshot(
                "wlan0", true, false, false, false, true,
                Collections.<String>emptyList());
        assertNull(CastIpSelector.selectIp(Collections.singletonList(v6Only)));
        // null 地址列表同样按无 IPv4 处理（构造器防御）
        assertNull(CastIpSelector.selectIp(Collections.singletonList(
                new CastIpSelector.IfaceSnapshot("wlan0", true, false, false,
                        false, true, null))));
    }

    // ---------------------------------------------------------------- 分层优先级

    @Test
    public void selectIp_wifiBeatsEthernetRegardlessOfOrder() {
        assertEquals("192.168.1.100",
                CastIpSelector.selectIp(Arrays.asList(wlan0(), eth0())));
        assertEquals("192.168.1.100",
                CastIpSelector.selectIp(Arrays.asList(eth0(), wlan0())));
    }

    @Test
    public void selectIp_ethernetBeatsOtherPhysicalInterface() {
        // rmnet0（蜂窝，非虚拟前缀）属 T2，让位以太网 T1
        CastIpSelector.IfaceSnapshot rmnet =
                iface("rmnet0", true, false, false, false, true, "10.87.9.4");
        assertEquals("10.0.0.66", CastIpSelector.selectIp(Arrays.asList(rmnet, eth0())));
        assertEquals("10.0.0.66", CastIpSelector.selectIp(Arrays.asList(eth0(), rmnet)));
        // 仅 T2 候选时兜底可用
        assertEquals("10.87.9.4", CastIpSelector.selectIp(Collections.singletonList(rmnet)));
    }

    @Test
    public void selectIp_wlanPrefixVariantsRecognized() {
        // Linux 风格 wlp2s0 亦按 Wi-Fi 层处理，优先于以太网
        CastIpSelector.IfaceSnapshot wlp =
                iface("wlp2s0", true, false, false, false, true, "192.168.2.20");
        assertEquals("192.168.2.20", CastIpSelector.selectIp(Arrays.asList(eth0(), wlp)));
    }

    @Test
    public void selectIp_sameTierFirstEnumeratedWins() {
        // 同层（两个 Wi-Fi 网卡）：枚举序最先者，结果确定性
        CastIpSelector.IfaceSnapshot wlan1 =
                iface("wlan1", true, false, false, false, true, "192.168.3.30");
        assertEquals("192.168.1.100",
                CastIpSelector.selectIp(Arrays.asList(wlan0(), wlan1)));
        assertEquals("192.168.3.30",
                CastIpSelector.selectIp(Arrays.asList(wlan1, wlan0())));
    }

    @Test
    public void selectIp_multipleIpsOnOneInterfaceFirstWins() {
        CastIpSelector.IfaceSnapshot multi = iface("wlan0", true, false, false,
                false, true, "192.168.1.100", "192.168.1.101");
        assertEquals("192.168.1.100",
                CastIpSelector.selectIp(Collections.singletonList(multi)));
    }

    // ---------------------------------------------------------------- 虚拟接口干扰

    @Test
    public void selectIp_virtualNameInterfacesDeprioritizedEvenIfEnumeratedFirst() {
        // docker/veth/virbr/vnet/tun/tailscale/br-/utun 名：即便枚举在前、
        // 条件全满足，也不得压过实体网卡（旧逻辑 wlan 判定会被这些干扰）
        String[] virtualNames = {"docker0", "veth1234@if7", "virbr0", "vnet0",
                "tun0", "tailscale0", "br-abc123", "utun1"};
        for (String name : virtualNames) {
            CastIpSelector.IfaceSnapshot virt =
                    iface(name, true, false, false, false, true, "172.17.0.1");
            assertTrue("虚拟名前缀应识别: " + name,
                    CastIpSelector.isVirtualName(name));
            assertEquals("干扰项 " + name + " 不得压过 wlan0",
                    "192.168.1.100",
                    CastIpSelector.selectIp(Arrays.asList(virt, wlan0())));
            assertEquals("干扰项 " + name + "（反序）不得压过 wlan0",
                    "192.168.1.100",
                    CastIpSelector.selectIp(Arrays.asList(wlan0(), virt)));
        }
    }

    @Test
    public void selectIp_isVirtualFlagBeatsPhysicalName() {
        // isVirtual()=true 但名叫 wlan0（API 24+ 判定）：按虚拟层处理，
        // 让位真以太网
        CastIpSelector.IfaceSnapshot fakeWlan =
                iface("wlan0", true, false, false, true, true, "192.168.1.100");
        assertEquals("10.0.0.66",
                CastIpSelector.selectIp(Arrays.asList(fakeWlan, eth0())));
    }

    @Test
    public void selectIp_virtualOnlyCandidateStillUsable() {
        // 仅虚拟候选（无实体、无 LinkProperties 之外的信息）：兜底可用，
        // 优于返回 null 让服务彻底静默——但仍绝不是 127.0.0.1
        CastIpSelector.IfaceSnapshot virt =
                iface("docker0", true, false, false, false, true, "172.17.0.1");
        assertEquals("172.17.0.1", CastIpSelector.selectIp(Collections.singletonList(virt)));
    }

    @Test
    public void isVirtualName_realInterfaceNamesNotFlagged() {
        assertFalse(CastIpSelector.isVirtualName("wlan0"));
        assertFalse(CastIpSelector.isVirtualName("eth0"));
        assertFalse(CastIpSelector.isVirtualName("enp3s0"));
        assertFalse(CastIpSelector.isVirtualName("rmnet0"));
        assertFalse(CastIpSelector.isVirtualName(null));
        assertFalse(CastIpSelector.isVirtualName(""));
    }

    @Test
    public void selectIp_nullNameTreatedAsOtherPhysical() {
        // 名字缺失（getName() 异常路径）：无前缀特征、非虚拟 → T2 兜底可用
        CastIpSelector.IfaceSnapshot nameless =
                iface(null, true, false, false, false, true, "192.168.9.9");
        assertEquals("192.168.9.9", CastIpSelector.selectIp(Collections.singletonList(nameless)));
        // 与实体以太网共存时让位
        assertEquals("10.0.0.66", CastIpSelector.selectIp(Arrays.asList(nameless, eth0())));
    }

    // ---------------------------------------------------------------- LinkProperties 回退

    @Test
    public void selectFromAddresses_firstValidWins() {
        assertEquals("10.0.0.7", CastIpSelector.selectFromAddresses(
                Arrays.asList("10.0.0.7", "192.168.0.9")));
    }

    @Test
    public void selectFromAddresses_skipsGarbageAndIpv6() {
        // 垃圾串/IPv6 串/越界段跳过，取首个合法 IPv4
        assertEquals("172.16.5.5", CastIpSelector.selectFromAddresses(
                Arrays.asList(null, "", "bogus", "fe80::1", "999.1.1.1",
                        "1.2.3", "172.16.5.5")));
        // 全垃圾 → null（不回退任何占位地址）
        assertNull(CastIpSelector.selectFromAddresses(
                Arrays.asList(null, "bogus", "256.0.0.1")));
        assertNull(CastIpSelector.selectFromAddresses(null));
        assertNull(CastIpSelector.selectFromAddresses(
                Collections.<String>emptyList()));
    }

    @Test
    public void linkPropertiesFallbackChain_noInterfaceCandidateThenAddressList() {
        // 模拟服务侧回退链：接口枚举只剩 loopback（无候选）→ selectIp 返回
        // null → 服务改走 LinkProperties 链路地址列表 → selectFromAddresses 给出结果
        List<CastIpSelector.IfaceSnapshot> snaps = Collections.singletonList(
                iface("lo", true, true, false, false, true, "127.0.0.1"));
        assertNull(CastIpSelector.selectIp(snaps));
        List<String> linkAddresses = new ArrayList<>(Arrays.asList("10.0.0.7"));
        assertEquals("10.0.0.7", CastIpSelector.selectFromAddresses(linkAddresses));
        // 回退链也无地址 → 最终 null（上层静默 SSDP，不广播不可达 LOCATION）
        assertNull(CastIpSelector.selectFromAddresses(
                Collections.<String>emptyList()));
    }
}