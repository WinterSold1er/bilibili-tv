package com.wintersold1er.bilitv.cast;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/**
 * {@link CastNetworkChange} 纯函数单测：新旧 IP diff 判定（相同 IP / 变 null /
 * 变新 IP / 首次未知 / 双方不可用 / 空串防御）与 baseUrl 构造。全部真实断言，
 * 无 mock。
 */
public class CastNetworkChangeTest {

    // ---------------------------------------------------------------- classify

    @Test
    public void classify_sameIpReturnsNone() {
        // 网络事件触发但 IP 未变（onCapabilitiesChanged 风暴）：不得冗余更新
        assertEquals(CastNetworkChange.Action.NONE,
                CastNetworkChange.classify("192.168.1.100", "192.168.1.100"));
    }

    @Test
    public void classify_bothUnusableReturnsNone() {
        // 双方 null：仍无候选，无需动作
        assertEquals(CastNetworkChange.Action.NONE,
                CastNetworkChange.classify(null, null));
        // 空串防御口径：与 null 同义
        assertEquals(CastNetworkChange.Action.NONE,
                CastNetworkChange.classify("", ""));
        assertEquals(CastNetworkChange.Action.NONE,
                CastNetworkChange.classify(null, ""));
        assertEquals(CastNetworkChange.Action.NONE,
                CastNetworkChange.classify("", null));
    }

    @Test
    public void classify_firstKnownIpReturnsUpdate() {
        // 首次未知（服务启动时无网）→ 连网后出现可用 IP
        assertEquals(CastNetworkChange.Action.UPDATE,
                CastNetworkChange.classify(null, "192.168.1.100"));
        assertEquals(CastNetworkChange.Action.UPDATE,
                CastNetworkChange.classify("", "10.0.0.66"));
    }

    @Test
    public void classify_differentIpReturnsUpdate() {
        // Wi-Fi 更换/热点切换/以太网插拔：新旧 IP 不同
        assertEquals(CastNetworkChange.Action.UPDATE,
                CastNetworkChange.classify("192.168.1.100", "192.168.31.42"));
        assertEquals(CastNetworkChange.Action.UPDATE,
                CastNetworkChange.classify("192.168.1.100", "10.0.0.66"));
    }

    @Test
    public void classify_ipLostReturnsSuppress() {
        // 断网：可用 IP → null/空串，停止 SSDP 应答/广播
        assertEquals(CastNetworkChange.Action.SUPPRESS,
                CastNetworkChange.classify("192.168.1.100", null));
        assertEquals(CastNetworkChange.Action.SUPPRESS,
                CastNetworkChange.classify("192.168.1.100", ""));
    }

    @Test
    public void classify_networkSwitchSequence() {
        // 完整换网序列：首连 → 切新 IP → 断网 → 重连（同一新 IP）→ 重复回调
        String first = "192.168.1.100";
        String second = "192.168.31.42";
        assertEquals(CastNetworkChange.Action.UPDATE,
                CastNetworkChange.classify(null, first));
        assertEquals(CastNetworkChange.Action.UPDATE,
                CastNetworkChange.classify(first, second));
        assertEquals(CastNetworkChange.Action.SUPPRESS,
                CastNetworkChange.classify(second, null));
        assertEquals(CastNetworkChange.Action.UPDATE,
                CastNetworkChange.classify(null, second));
        // 重连后重复回调同一 IP：不再产生更新
        assertEquals(CastNetworkChange.Action.NONE,
                CastNetworkChange.classify(second, second));
    }

    // ---------------------------------------------------------------- buildBaseUrl

    @Test
    public void buildBaseUrl_normalIpAndPort() {
        assertEquals("http://192.168.1.100:18080",
                CastNetworkChange.buildBaseUrl("192.168.1.100", 18080));
        // PREFERRED_PORT 被占退临时端口的场景
        assertEquals("http://10.0.0.66:41234",
                CastNetworkChange.buildBaseUrl("10.0.0.66", 41234));
    }

    @Test
    public void buildBaseUrl_unusableIpReturnsNull() {
        assertNull(CastNetworkChange.buildBaseUrl(null, 18080));
        assertNull(CastNetworkChange.buildBaseUrl("", 18080));
    }

    @Test
    public void buildBaseUrl_invalidPortReturnsNull() {
        // port<=0：HTTP 未启动/绑定失败 → 无 LOCATION 可拼（宁缺勿错）
        assertNull(CastNetworkChange.buildBaseUrl("192.168.1.100", 0));
        assertNull(CastNetworkChange.buildBaseUrl("192.168.1.100", -1));
    }
}