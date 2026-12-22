package com.wintersold1er.bilitv;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

/**
 * 网络诊断纯逻辑 JVM 测试：ping 输出解析、网关解析、四段链状态机短路、
 * FakeRunner 调用顺序/次数与结果文案键映射。均为真实逻辑断言，不触碰 Android API。
 */
public class NetDiagnosisTest {

    // ------------------------------------------------------------------ ping 解析

    @Test
    public void pingAllReceivedSucceeds() {
        NetDiagnosisLogic.PingStats s = NetDiagnosisLogic.parsePingOutput(
                "PING 192.168.1.1 (192.168.1.1): 56 data bytes\n"
                        + "64 bytes from 192.168.1.1: seq=0 ttl=64 time=2.1 ms\n"
                        + "--- 192.168.1.1 ping statistics ---\n"
                        + "5 packets transmitted, 5 received, 0% packet loss, time 4005ms");
        assertTrue(s.hasStats);
        assertEquals(5, s.transmitted);
        assertEquals(5, s.received);
        assertEquals(0, s.loss());
        assertTrue(s.success());
    }

    @Test
    public void pingAllLostFails() {
        NetDiagnosisLogic.PingStats s = NetDiagnosisLogic.parsePingOutput(
                "5 packets transmitted, 0 received, 100% packet loss, time 4005ms");
        assertTrue(s.hasStats);
        assertEquals(5, s.transmitted);
        assertEquals(0, s.received);
        assertEquals(5, s.loss());
        assertFalse(s.success());
    }

    @Test
    public void pingPartialLossWithinToleranceSucceeds() {
        // 与官方 px3.c() 同口径：transmitted - received < 3 即判通（丢 1~2 包容忍）
        NetDiagnosisLogic.PingStats s = NetDiagnosisLogic.parsePingOutput(
                "5 packets transmitted, 3 received, 40% packet loss, time 4005ms");
        assertTrue(s.hasStats);
        assertEquals(2, s.loss());
        assertTrue(s.success());
    }

    @Test
    public void pingPartialLossAtThresholdFails() {
        // 丢 3 包：transmitted - received == 3，不再 < 3 → 判不通
        NetDiagnosisLogic.PingStats s = NetDiagnosisLogic.parsePingOutput(
                "5 packets transmitted, 2 received, 60% packet loss, time 4005ms");
        assertTrue(s.hasStats);
        assertEquals(3, s.loss());
        assertFalse(s.success());
    }

    @Test
    public void pingBsdPacketsReceivedFormSucceeds() {
        // BSD 形态：第二个计数带 "packets" 前缀
        NetDiagnosisLogic.PingStats s = NetDiagnosisLogic.parsePingOutput(
                "5 packets transmitted, 5 packets received, 0.0% packet loss");
        assertTrue(s.hasStats);
        assertEquals(5, s.received);
        assertTrue(s.success());
    }

    @Test
    public void pingNoStatsLineFailsSafely() {
        NetDiagnosisLogic.PingStats s = NetDiagnosisLogic.parsePingOutput(
                "PING host: 56 data bytes\nping: host: Name or service not known");
        assertFalse(s.hasStats);
        assertEquals(-1, s.transmitted);
        assertEquals(-1, s.received);
        assertFalse(s.success());
    }

    @Test
    public void pingEmptyAndNullFailSafely() {
        assertFalse(NetDiagnosisLogic.parsePingOutput("").hasStats);
        assertFalse(NetDiagnosisLogic.parsePingOutput("").success());
        assertFalse(NetDiagnosisLogic.parsePingOutput(null).hasStats);
        assertFalse(NetDiagnosisLogic.parsePingOutput(null).success());
        assertFalse(NetDiagnosisLogic.parsePingOutput("garbage, no numbers at all").success());
    }

    @Test
    public void pingReceivedWithoutTransmittedFails() {
        // 只有 received 数字、缺 transmitted 统计行 → 无完整统计，判不通
        NetDiagnosisLogic.PingStats s =
                NetDiagnosisLogic.parsePingOutput("5 received, 0% packet loss");
        assertFalse(s.hasStats);
        assertFalse(s.success());
    }

    // ------------------------------------------------------------------ 网关解析

    @Test
    public void gatewayParsesDefaultViaFirstLine() {
        assertEquals("192.168.1.1", NetDiagnosisLogic.parseGateway(
                "default via 192.168.1.1 dev wlan0 proto dhcp metric 100\n"
                        + "192.168.1.0/24 dev wlan0 proto kernel scope link src 192.168.1.42"));
    }

    @Test
    public void gatewayFindsDefaultViaOnLaterLine() {
        assertEquals("10.0.0.1", NetDiagnosisLogic.parseGateway(
                "192.168.1.0/24 dev wlan0 proto kernel scope link\n"
                        + "default via 10.0.0.1 dev eth0 proto dhcp metric 100"));
    }

    @Test
    public void gatewayNoDefaultRouteReturnsNull() {
        assertNull(NetDiagnosisLogic.parseGateway(
                "192.168.1.0/24 dev wlan0 proto kernel scope link src 192.168.1.42\n"
                        + "10.8.0.0/24 dev tun0 proto kernel scope link"));
    }

    @Test
    public void gatewayEmptyAndNullReturnNull() {
        assertNull(NetDiagnosisLogic.parseGateway(""));
        assertNull(NetDiagnosisLogic.parseGateway(null));
        assertNull(NetDiagnosisLogic.parseGateway("   \n  "));
    }

    @Test
    public void gatewayViaWithoutIpReturnsNull() {
        // via 后不是 IPv4（如缺失/异常文本）不应误取其它字段
        assertNull(NetDiagnosisLogic.parseGateway("default via dev wlan0 proto dhcp"));
    }

    // ------------------------------------------------------------------ 状态机

    private static final String OK_PING =
            "5 packets transmitted, 5 received, 0% packet loss, time 4005ms";
    private static final String BAD_PING =
            "5 packets transmitted, 0 received, 100% packet loss, time 4005ms";
    private static final String ROUTE_OUT = "default via 192.168.1.1 dev wlan0 proto dhcp";

    /** 记录调用顺序的 FakeRunner：按 host 返回预置输出，异常 host 抛 IOException。 */
    private static final class FakePingRunner implements NetDiagnosisLogic.PingRunner {
        final List<String> calls = new ArrayList<>();
        String gatewayHost = "192.168.1.1";
        String gatewayPing = OK_PING;
        String serverPing = OK_PING;
        boolean throwOnGateway;
        boolean throwOnServer;

        @Override
        public String ping(String host, int count) throws Exception {
            calls.add(host + "#" + count);
            if (gatewayHost.equals(host)) {
                if (throwOnGateway) {
                    throw new java.io.IOException("ping unavailable");
                }
                return gatewayPing;
            }
            if (throwOnServer) {
                throw new java.io.IOException("ping unavailable");
            }
            return serverPing;
        }
    }

    private static final class FakeGatewayRunner implements NetDiagnosisLogic.GatewayRunner {
        int calls;
        String output = ROUTE_OUT;
        boolean throwOnRun;

        @Override
        public String runIpRoute() throws Exception {
            calls++;
            if (throwOnRun) {
                throw new java.io.IOException("ip unavailable");
            }
            return output;
        }
    }

    private static final class FakeNetworkChecker implements NetDiagnosisLogic.NetworkChecker {
        int calls;
        boolean connected = true;
        boolean throwOnCheck;

        @Override
        public boolean hasConnectedNetwork() {
            calls++;
            if (throwOnCheck) {
                throw new IllegalStateException("connectivity unavailable");
            }
            return connected;
        }
    }

    private static final class RecordingListener implements NetDiagnosisLogic.Listener {
        final List<String> events = new ArrayList<>();

        @Override
        public void onSegmentUpdated(NetDiagnosisLogic.Segment segment,
                                     NetDiagnosisLogic.SegmentStatus status) {
            events.add(segment.name() + ":" + status.name());
        }

        @Override
        public void onFinished(NetDiagnosisLogic.DiagnosisResult result) {
            events.add("FINISHED:" + result.result().name());
        }
    }

    private NetDiagnosisLogic logic(NetDiagnosisLogic.PingRunner ping,
                                    NetDiagnosisLogic.GatewayRunner gateway,
                                    NetDiagnosisLogic.NetworkChecker checker,
                                    NetDiagnosisLogic.Listener listener) {
        return new NetDiagnosisLogic(ping, gateway, checker, "api.bilibili.com", 0, listener);
    }

    @Test
    public void allStagesPassReportsEveOk() {
        FakePingRunner ping = new FakePingRunner();
        FakeGatewayRunner gateway = new FakeGatewayRunner();
        FakeNetworkChecker net = new FakeNetworkChecker();
        RecordingListener listener = new RecordingListener();

        NetDiagnosisLogic.DiagnosisResult r = logic(ping, gateway, net, listener).run();

        assertEquals(NetDiagnosisLogic.Result.ALL_OK, r.result());
        assertEquals("diagnosis_eve_ok", r.resultKey());
        assertTrue(r.success());
        assertArrayEquals(new NetDiagnosisLogic.SegmentStatus[]{
                        NetDiagnosisLogic.SegmentStatus.SUCCESS,
                        NetDiagnosisLogic.SegmentStatus.SUCCESS,
                        NetDiagnosisLogic.SegmentStatus.SUCCESS,
                        NetDiagnosisLogic.SegmentStatus.SUCCESS},
                r.segmentStatuses());
        // 网关 ping 在前、服务器 ping 在后，均用 -c 5
        assertEquals(Arrays.asList("192.168.1.1#5", "api.bilibili.com#5"), ping.calls);
        assertEquals(1, gateway.calls);
        assertEquals(1, net.calls);
        assertTrue(listener.events.contains("TV:DETECTING"));
        assertTrue(listener.events.contains("SERVER:SUCCESS"));
        assertEquals("FINISHED:ALL_OK", listener.events.get(listener.events.size() - 1));
    }

    @Test
    public void routerPingFailureShortCircuitsBeforeInternetAndServer() {
        FakePingRunner ping = new FakePingRunner();
        ping.gatewayPing = BAD_PING;
        FakeGatewayRunner gateway = new FakeGatewayRunner();
        FakeNetworkChecker net = new FakeNetworkChecker();
        RecordingListener listener = new RecordingListener();

        NetDiagnosisLogic.DiagnosisResult r = logic(ping, gateway, net, listener).run();

        assertEquals(NetDiagnosisLogic.Result.ROUTE_UNREACHABLE, r.result());
        assertEquals("diagnosis_route_unreachable", r.resultKey());
        assertFalse(r.success());
        // 官方 n1(false)：TV 恒 SUCCESS，仅 ROUTE ERROR。
        assertArrayEquals(new NetDiagnosisLogic.SegmentStatus[]{
                        NetDiagnosisLogic.SegmentStatus.SUCCESS,
                        NetDiagnosisLogic.SegmentStatus.ERROR,
                        NetDiagnosisLogic.SegmentStatus.PENDING,
                        NetDiagnosisLogic.SegmentStatus.PENDING},
                r.segmentStatuses());
        assertTrue(listener.events.contains("TV:SUCCESS"));
        assertTrue(listener.events.contains("ROUTE:ERROR"));
        // 只执行第 1 段：网关 ping 一次，Internet 与服务器均未触达
        assertEquals(Arrays.asList("192.168.1.1#5"), ping.calls);
        assertEquals(0, net.calls);
        assertFalse(listener.events.contains("NET:DETECTING"));
        assertFalse(listener.events.contains("SERVER:DETECTING"));
    }

    @Test
    public void missingGatewayShortCircuitsWithoutPing() {
        FakePingRunner ping = new FakePingRunner();
        FakeGatewayRunner gateway = new FakeGatewayRunner();
        gateway.output = "192.168.1.0/24 dev wlan0 proto kernel scope link";
        FakeNetworkChecker net = new FakeNetworkChecker();

        NetDiagnosisLogic.DiagnosisResult r =
                logic(ping, gateway, net, new RecordingListener()).run();

        assertEquals(NetDiagnosisLogic.Result.ROUTE_UNREACHABLE, r.result());
        // 无网关同样按 n1(false)：TV SUCCESS、仅 ROUTE ERROR。
        assertEquals(NetDiagnosisLogic.SegmentStatus.SUCCESS,
                r.segmentStatuses()[NetDiagnosisLogic.Segment.TV.ordinal()]);
        assertEquals(NetDiagnosisLogic.SegmentStatus.ERROR,
                r.segmentStatuses()[NetDiagnosisLogic.Segment.ROUTE.ordinal()]);
        assertEquals(NetDiagnosisLogic.SegmentStatus.PENDING,
                r.segmentStatuses()[NetDiagnosisLogic.Segment.NET.ordinal()]);
        assertTrue(ping.calls.isEmpty());
        assertEquals(0, net.calls);
    }

    @Test
    public void gatewayCommandExceptionBecomesRouteErrorNotCrash() {
        FakeGatewayRunner gateway = new FakeGatewayRunner();
        gateway.throwOnRun = true;
        NetDiagnosisLogic.DiagnosisResult r = logic(new FakePingRunner(), gateway,
                new FakeNetworkChecker(), new RecordingListener()).run();
        assertEquals(NetDiagnosisLogic.Result.ROUTE_UNREACHABLE, r.result());
        assertEquals(NetDiagnosisLogic.SegmentStatus.SUCCESS,
                r.segmentStatuses()[NetDiagnosisLogic.Segment.TV.ordinal()]);
        assertEquals(NetDiagnosisLogic.SegmentStatus.ERROR,
                r.segmentStatuses()[NetDiagnosisLogic.Segment.ROUTE.ordinal()]);
    }

    @Test
    public void pingExceptionBecomesRouteErrorNotCrash() {
        FakePingRunner ping = new FakePingRunner();
        ping.throwOnGateway = true;
        NetDiagnosisLogic.DiagnosisResult r = logic(ping, new FakeGatewayRunner(),
                new FakeNetworkChecker(), new RecordingListener()).run();
        assertEquals(NetDiagnosisLogic.Result.ROUTE_UNREACHABLE, r.result());
        assertEquals(NetDiagnosisLogic.SegmentStatus.SUCCESS,
                r.segmentStatuses()[NetDiagnosisLogic.Segment.TV.ordinal()]);
        assertEquals(NetDiagnosisLogic.SegmentStatus.ERROR,
                r.segmentStatuses()[NetDiagnosisLogic.Segment.ROUTE.ordinal()]);
    }

    @Test
    public void gatewayPingNoStatsBecomesRouteErrorNotCrash() {
        FakePingRunner ping = new FakePingRunner();
        ping.gatewayPing = "PING 192.168.1.1: 56 data bytes\nping: sendmsg: Network unreachable";
        NetDiagnosisLogic.DiagnosisResult r = logic(ping, new FakeGatewayRunner(),
                new FakeNetworkChecker(), new RecordingListener()).run();
        assertEquals(NetDiagnosisLogic.Result.ROUTE_UNREACHABLE, r.result());
        assertEquals(NetDiagnosisLogic.SegmentStatus.SUCCESS,
                r.segmentStatuses()[NetDiagnosisLogic.Segment.TV.ordinal()]);
        assertEquals(NetDiagnosisLogic.SegmentStatus.ERROR,
                r.segmentStatuses()[NetDiagnosisLogic.Segment.ROUTE.ordinal()]);
    }

    @Test
    public void internetFailureReportsNetUnreachableAndSkipsServer() {
        FakePingRunner ping = new FakePingRunner();
        FakeNetworkChecker net = new FakeNetworkChecker();
        net.connected = false;

        NetDiagnosisLogic.DiagnosisResult r = logic(ping, new FakeGatewayRunner(), net,
                new RecordingListener()).run();

        assertEquals(NetDiagnosisLogic.Result.NET_UNREACHABLE, r.result());
        assertEquals("diagnosis_net_unreachable", r.resultKey());
        assertEquals(NetDiagnosisLogic.SegmentStatus.SUCCESS,
                r.segmentStatuses()[NetDiagnosisLogic.Segment.TV.ordinal()]);
        assertEquals(NetDiagnosisLogic.SegmentStatus.ERROR,
                r.segmentStatuses()[NetDiagnosisLogic.Segment.NET.ordinal()]);
        assertEquals(NetDiagnosisLogic.SegmentStatus.PENDING,
                r.segmentStatuses()[NetDiagnosisLogic.Segment.SERVER.ordinal()]);
        // 服务器未 ping
        assertEquals(Arrays.asList("192.168.1.1#5"), ping.calls);
        assertEquals(1, net.calls);
    }

    @Test
    public void networkCheckerExceptionReportsNetUnreachableNotCrash() {
        FakeNetworkChecker net = new FakeNetworkChecker();
        net.throwOnCheck = true;
        NetDiagnosisLogic.DiagnosisResult r = logic(new FakePingRunner(),
                new FakeGatewayRunner(), net, new RecordingListener()).run();
        assertEquals(NetDiagnosisLogic.Result.NET_UNREACHABLE, r.result());
    }

    @Test
    public void serverPingFailureReportsServerUnreachable() {
        FakePingRunner ping = new FakePingRunner();
        ping.serverPing = BAD_PING;

        NetDiagnosisLogic.DiagnosisResult r = logic(ping, new FakeGatewayRunner(),
                new FakeNetworkChecker(), new RecordingListener()).run();

        assertEquals(NetDiagnosisLogic.Result.SERVER_UNREACHABLE, r.result());
        assertEquals("diagnosis_server_unreachable", r.resultKey());
        assertEquals(NetDiagnosisLogic.SegmentStatus.SUCCESS,
                r.segmentStatuses()[NetDiagnosisLogic.Segment.NET.ordinal()]);
        assertEquals(NetDiagnosisLogic.SegmentStatus.ERROR,
                r.segmentStatuses()[NetDiagnosisLogic.Segment.SERVER.ordinal()]);
        assertEquals(Arrays.asList("192.168.1.1#5", "api.bilibili.com#5"), ping.calls);
    }

    @Test
    public void serverPingExceptionReportsServerUnreachableNotCrash() {
        FakePingRunner ping = new FakePingRunner();
        ping.throwOnServer = true;
        NetDiagnosisLogic.DiagnosisResult r = logic(ping, new FakeGatewayRunner(),
                new FakeNetworkChecker(), new RecordingListener()).run();
        assertEquals(NetDiagnosisLogic.Result.SERVER_UNREACHABLE, r.result());
    }

    @Test
    public void nullListenerStillRunsToCompletion() {
        NetDiagnosisLogic.DiagnosisResult r = logic(new FakePingRunner(),
                new FakeGatewayRunner(), new FakeNetworkChecker(), null).run();
        assertEquals(NetDiagnosisLogic.Result.ALL_OK, r.result());
    }

    @Test
    public void resultKeyMappingCoversAllOutcomes() {
        assertEquals("diagnosis_checking", NetDiagnosisLogic.Result.CHECKING.stringKey());
        assertEquals("diagnosis_eve_ok", NetDiagnosisLogic.Result.ALL_OK.stringKey());
        assertEquals("diagnosis_route_unreachable",
                NetDiagnosisLogic.Result.ROUTE_UNREACHABLE.stringKey());
        assertEquals("diagnosis_net_unreachable",
                NetDiagnosisLogic.Result.NET_UNREACHABLE.stringKey());
        assertEquals("diagnosis_server_unreachable",
                NetDiagnosisLogic.Result.SERVER_UNREACHABLE.stringKey());
    }

    @Test
    public void segmentLabelKeysMatchOfficialIds() {
        assertEquals("diagnosis_tv", NetDiagnosisLogic.Segment.TV.stringKey());
        assertEquals("diagnosis_route", NetDiagnosisLogic.Segment.ROUTE.stringKey());
        // 官方 strings.xml:209 只有 diagnosis_internet，没有 diagnosis_net 标题键。
        assertEquals("diagnosis_internet", NetDiagnosisLogic.Segment.NET.stringKey());
        assertEquals("diagnosis_server", NetDiagnosisLogic.Segment.SERVER.stringKey());
    }

    // ------------------------------------------------------------------ IPv6 网关

    @Test
    public void gatewayParsesIpv6DefaultViaFirstLine() {
        assertEquals("fe80::1", NetDiagnosisLogic.parseGateway(
                "default via fe80::1 dev wlan0 proto ra metric 1024\n"
                        + "fe80::/64 dev wlan0 proto kernel metric 256"));
    }

    @Test
    public void gatewayParsesIpv6DefaultViaOnLaterLine() {
        assertEquals("2001:db8::1", NetDiagnosisLogic.parseGateway(
                "192.168.1.0/24 dev wlan0 proto kernel scope link\n"
                        + "default via 2001:db8::1 dev eth0 proto ra metric 1024"));
    }

    @Test
    public void gatewayParsesIpv6ZoneId() {
        assertEquals("fe80::1%wlan0", NetDiagnosisLogic.parseGateway(
                "default via fe80::1%wlan0 dev wlan0 proto ra metric 1024"));
    }

    @Test
    public void gatewayRejectsInvalidIpNextHops() {
        assertNull(NetDiagnosisLogic.parseGateway("default via ::: dev wlan0"));
        assertNull(NetDiagnosisLogic.parseGateway("default via 999.1.1.1 dev wlan0"));
        assertNull(NetDiagnosisLogic.parseGateway("default via 192.168.1 dev wlan0"));
        assertNull(NetDiagnosisLogic.parseGateway("default via fe80::1::2 dev wlan0"));
        assertNull(NetDiagnosisLogic.parseGateway("default via fe80::gggg dev wlan0"));
        // 兜底行 token[2] 非 IP（proto/dev）不应误取。
        assertNull(NetDiagnosisLogic.parseGateway("192.168.1.0/24 dev wlan0 proto kernel"));
    }

    @Test
    public void ipv6GatewayRunPingsIpv6NextHop() {
        FakePingRunner ping = new FakePingRunner();
        ping.gatewayHost = "fe80::1";
        FakeGatewayRunner gateway = new FakeGatewayRunner();
        gateway.output = "default via fe80::1 dev wlan0 proto ra metric 1024";

        NetDiagnosisLogic.DiagnosisResult r = logic(ping, gateway,
                new FakeNetworkChecker(), new RecordingListener()).run();

        assertEquals(NetDiagnosisLogic.Result.ALL_OK, r.result());
        assertEquals(Arrays.asList("fe80::1#5", "api.bilibili.com#5"), ping.calls);
    }

    // ------------------------------------------------------------------ g0 采样时序

    @Test
    public void internetSampledBeforeDelayLikeOfficialG0() {
        FakePingRunner ping = new FakePingRunner();
        FakeNetworkChecker net = new FakeNetworkChecker();
        long start = System.currentTimeMillis();
        // 记录采样时刻的 checker 包装。
        NetDiagnosisLogic.NetworkChecker timed = () -> {
            long sampledAt = System.currentTimeMillis() - start;
            net.hasConnectedNetwork();
            assertTrue("官方 g0 先 f0() 采样再 delay，采样应在 delay 前，实际=" + sampledAt,
                    sampledAt < 200);
            return net.connected;
        };
        NetDiagnosisLogic logic = new NetDiagnosisLogic(ping, new FakeGatewayRunner(),
                timed, "api.bilibili.com", 300, new RecordingListener());
        NetDiagnosisLogic.DiagnosisResult r = logic.run();
        assertEquals(NetDiagnosisLogic.Result.ALL_OK, r.result());
        assertTrue("应等待约 300ms delay，实际=" + (System.currentTimeMillis() - start),
                System.currentTimeMillis() - start >= 300);
    }

    // ------------------------------------------------------------------ readWithTimeout

    @Test
    public void readWithTimeoutDrainsStderrAndReturnsStdout() throws Exception {
        Process process = new ProcessBuilder("sh", "-c",
                "printf 'hello\\n'; printf 'oops\\n' >&2").start();
        String out = NetDiagnosisLogic.readWithTimeout(process, 5_000);
        assertEquals("hello\n", out);
    }

    @Test
    public void readWithTimeoutTimesOutAndReturnsPromptly() throws Exception {
        Process process = new ProcessBuilder("sh", "-c", "sleep 30").start();
        long start = System.currentTimeMillis();
        try {
            NetDiagnosisLogic.readWithTimeout(process, 200);
            org.junit.Assert.fail("应超时抛 IOException");
        } catch (java.io.IOException expected) {
            assertTrue("超时应尽快返回，实际=" + (System.currentTimeMillis() - start),
                    System.currentTimeMillis() - start < 3_000);
        } finally {
            process.destroy();
        }
    }
}
