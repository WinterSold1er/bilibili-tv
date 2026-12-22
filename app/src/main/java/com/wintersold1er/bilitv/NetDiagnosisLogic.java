package com.wintersold1er.bilitv;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 网络诊断纯逻辑（个人中心 code 5 {@code net_diagnosis}，官方
 * {@code NetDiagnosisActivity} + Presenter {@code bl/hf3} 的本地重建）。
 *
 * <p>零 Android 依赖：命令执行、Connectivity 判定、服务器域名与回调全部经接口/
 * 参数注入，JVM 单测可直接驱动。官方链路（decoded smali 核实）：
 * <ol>
 *   <li>TV→路由器：{@code ip route list table 0} 首行取网关（{@code px3.a()}），
 *       {@code ping -c 5 <网关>} 解析 {@code packets transmitted} 行判通断
 *       （{@code px3.c()}：transmitted - received &lt; 3 判通）；</li>
 *   <li>Internet：{@code ConnectivityManager.getAllNetworks()} 任一
 *       {@code NetworkInfo.State == CONNECTED}（{@code hf3.f0()}，含 ~1s 延迟）；</li>
 *   <li>服务器：{@code ping -c 5 <域名>}（debug {@code api.bilibili.com} /
 *       release {@code api.snm0516.aisee.tv}，{@code hf3.l0()}）；</li>
 *   <li>四段 UI（{@code diagnosis_tv}/{@code diagnosis_route}/
 *       {@code diagnosis_internet}/{@code diagnosis_server}）：第 1 段 ping 网关同时
 *       决定 TV 与路由器两段；顺序执行、首段失败即短路。</li>
 * </ol>
 *
 * <p>TV/ROUTE 失败语义（官方 {@code NetDiagnosisActivity.n1(Z)}）：网关 ping 失败
 * （无网关 / 异常 / 命令失败 / 无统计行）时 {@code b=diagnosis_tv} 恒
 * {@link SegmentStatus#SUCCESS}、仅 {@code c=diagnosis_route}
 * {@link SegmentStatus#ERROR} 后短路；成功时两者均 SUCCESS。</p>
 *
 * <p>失败语义：命令不可用 / 异常 / 超时 / 无统计行一律转为对应段
 * {@link SegmentStatus#ERROR} 与失败结果文案，{@link #run()} 不抛异常。
 * 仅本地网络，无业务 API、无 access_key。</p>
 */
public class NetDiagnosisLogic {

    /** 每段 ping 的包数（官方 {@code -c 5}）。 */
    public static final int PING_COUNT = 5;
    /** 网关 ping / 服务器 ping 默认超时（ms）：-c 5 默认 1s 间隔最坏 ~6s，留足裕量。 */
    public static final long PING_TIMEOUT_MS = 20_000L;
    /** {@code ip route} 默认超时（ms）。 */
    public static final long GATEWAY_TIMEOUT_MS = 5_000L;
    /** Internet 段判定前延迟（ms，官方 ~1s：给路由/网络栈收敛时间）。 */
    public static final long INTERNET_DELAY_MS = 1_000L;

    /** 四段 UI 段（顺序即链路顺序）。 */
    public enum Segment {
        TV("diagnosis_tv"),
        ROUTE("diagnosis_route"),
        NET("diagnosis_internet"),
        SERVER("diagnosis_server");

        private final String stringKey;

        Segment(String stringKey) {
            this.stringKey = stringKey;
        }

        /** 对应 {@code strings_net_diagnosis.xml} 中的段标题键。 */
        public String stringKey() {
            return stringKey;
        }
    }

    /** 单段状态。 */
    public enum SegmentStatus {
        PENDING,
        DETECTING,
        SUCCESS,
        ERROR
    }

    /** 诊断终局（文案键与官方 {@code strings.xml:207-214} 一致）。 */
    public enum Result {
        CHECKING("diagnosis_checking"),
        ALL_OK("diagnosis_eve_ok"),
        ROUTE_UNREACHABLE("diagnosis_route_unreachable"),
        NET_UNREACHABLE("diagnosis_net_unreachable"),
        SERVER_UNREACHABLE("diagnosis_server_unreachable");

        private final String stringKey;

        Result(String stringKey) {
            this.stringKey = stringKey;
        }

        /** 对应 {@code strings_net_diagnosis.xml} 中的文案键。 */
        public String stringKey() {
            return stringKey;
        }
    }

    /** 进度回调：由 {@link #run()} 在调用线程同步触发；Activity 须自行切回主线程。 */
    public interface Listener {
        void onSegmentUpdated(Segment segment, SegmentStatus status);

        void onFinished(DiagnosisResult result);
    }

    /** ping 执行器：返回 stdout 全文；失败抛异常（逻辑层转为 ERROR，不崩）。 */
    public interface PingRunner {
        String ping(String host, int count) throws Exception;
    }

    /** 网关路由执行器：返回 {@code ip route list table 0} stdout 全文。 */
    public interface GatewayRunner {
        String runIpRoute() throws Exception;
    }

    /** 网络连通判定（Android 实现见 {@code NetDiagnosisActivity}）。 */
    public interface NetworkChecker {
        boolean hasConnectedNetwork();
    }

    /** 一次 {@link #run()} 的不可变快照。 */
    public static final class DiagnosisResult {
        private final SegmentStatus[] statuses;
        private final Result result;

        DiagnosisResult(SegmentStatus[] statuses, Result result) {
            this.statuses = statuses.clone();
            this.result = result;
        }

        public Result result() {
            return result;
        }

        /** 文案键（{@code strings_net_diagnosis.xml}）。 */
        public String resultKey() {
            return result.stringKey();
        }

        public boolean success() {
            return result == Result.ALL_OK;
        }

        /** 四段状态，顺序与 {@link Segment} 的 ordinal 一致；返回副本。 */
        public SegmentStatus[] segmentStatuses() {
            return statuses.clone();
        }

        public SegmentStatus statusOf(Segment segment) {
            return statuses[segment.ordinal()];
        }
    }

    /** {@code ping -c N} 统计行解析结果。 */
    public static final class PingStats {
        public final boolean hasStats;
        /** 发出包数；无统计行时 -1。 */
        public final int transmitted;
        /** 收到包数；无统计行时 -1。 */
        public final int received;

        PingStats(boolean hasStats, int transmitted, int received) {
            this.hasStats = hasStats;
            this.transmitted = transmitted;
            this.received = received;
        }

        /** 丢失包数；无统计行时 -1。 */
        public int loss() {
            return hasStats ? transmitted - received : -1;
        }

        /**
         * 成功判据（对齐官方 {@code px3.c()}）：有完整统计行、至少收到 1 包且
         * 丢失 &lt; 3 包（-c 5 时丢 1~2 包容忍，丢 ≥3 或全丢判不通）。
         * 无统计行 / 异常输出 / 0 received 一律不成功。
         */
        public boolean success() {
            return hasStats && received > 0 && transmitted - received < 3;
        }
    }

    private static final Pattern TRANSMITTED_PATTERN =
            Pattern.compile("(\\d+)\\s+packets\\s+transmitted");
    private static final Pattern RECEIVED_PATTERN =
            Pattern.compile("(\\d+)\\s+(?:packets\\s+)?received");
    private static final Pattern IPV4_PATTERN =
            Pattern.compile("^\\d{1,3}(?:\\.\\d{1,3}){3}$");

    /** 合法 IP（IPv4 各段 0-255 / IPv6 含 {@code ::} 压缩与可选 {@code %zone}）。 */
    static boolean isValidIpAddress(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        if (text.indexOf(':') >= 0) {
            return isValidIpv6(text);
        }
        if (!IPV4_PATTERN.matcher(text).matches()) {
            return false;
        }
        for (String octet : text.split("\\.")) {
            try {
                int value = Integer.parseInt(octet);
                if (value < 0 || value > 255) {
                    return false;
                }
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return true;
    }

    private static boolean isValidIpv6(String text) {
        String address = text;
        int zoneIndex = address.indexOf('%');
        if (zoneIndex >= 0) {
            if (zoneIndex == address.length() - 1) {
                return false;
            }
            address = address.substring(0, zoneIndex);
        }
        if (address.isEmpty() || address.indexOf(':') < 0) {
            return false;
        }
        int compression = address.indexOf("::");
        if (compression >= 0 && address.indexOf("::", compression + 2) >= 0) {
            return false;
        }
        String[] sides = compression >= 0
                ? new String[]{address.substring(0, compression),
                        address.substring(compression + 2)}
                : new String[]{address, null};
        int groups = countIpv6Groups(sides[0]);
        if (groups < 0) {
            return false;
        }
        if (sides[1] == null) {
            return groups == 8;
        }
        int rightGroups = countIpv6Groups(sides[1]);
        if (rightGroups < 0) {
            return false;
        }
        // :: 至少压缩一组，左右合计 <= 7。
        return groups + rightGroups <= 7;
    }

    /** 统计一段 IPv6 十六进制组数；空串为 0 组，任一组非法返回 -1。 */
    private static int countIpv6Groups(String side) {
        if (side.isEmpty()) {
            return 0;
        }
        String[] groups = side.split(":", -1);
        for (String group : groups) {
            if (group.isEmpty() || group.length() > 4) {
                return -1;
            }
            for (int i = 0; i < group.length(); i++) {
                char c = group.charAt(i);
                boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')
                        || (c >= 'A' && c <= 'F');
                if (!hex) {
                    return -1;
                }
            }
        }
        return groups.length;
    }

    private final PingRunner pingRunner;
    private final GatewayRunner gatewayRunner;
    private final NetworkChecker networkChecker;
    private final String serverHost;
    private final long internetDelayMs;
    private final Listener listener;

    public NetDiagnosisLogic(PingRunner pingRunner, GatewayRunner gatewayRunner,
                             NetworkChecker networkChecker, String serverHost,
                             long internetDelayMs, Listener listener) {
        this.pingRunner = pingRunner;
        this.gatewayRunner = gatewayRunner;
        this.networkChecker = networkChecker;
        this.serverHost = serverHost;
        this.internetDelayMs = Math.max(0, internetDelayMs);
        this.listener = listener;
    }

    /**
     * 顺序执行三段检查，首段失败即短路（后续段保持 PENDING、对应执行器不再调用）。
     * 全部异常内收敛为 ERROR + 失败文案，本方法不抛异常。
     */
    public DiagnosisResult run() {
        SegmentStatus[] statuses = new SegmentStatus[Segment.values().length];
        Arrays_fill(statuses, SegmentStatus.PENDING);

        // 1) TV → 路由器：取网关后 ping，决定 TV 与 ROUTE 两段。
        setStatus(statuses, Segment.TV, SegmentStatus.DETECTING);
        setStatus(statuses, Segment.ROUTE, SegmentStatus.DETECTING);
        if (!checkRouterLink()) {
            // 官方 n1(false)：TV 恒 SUCCESS，仅 ROUTE ERROR 后短路。
            setStatus(statuses, Segment.TV, SegmentStatus.SUCCESS);
            setStatus(statuses, Segment.ROUTE, SegmentStatus.ERROR);
            return finish(statuses, Result.ROUTE_UNREACHABLE);
        }
        setStatus(statuses, Segment.TV, SegmentStatus.SUCCESS);
        setStatus(statuses, Segment.ROUTE, SegmentStatus.SUCCESS);

        // 2) Internet：延迟后查任一网络 CONNECTED。
        setStatus(statuses, Segment.NET, SegmentStatus.DETECTING);
        if (!checkInternet()) {
            setStatus(statuses, Segment.NET, SegmentStatus.ERROR);
            return finish(statuses, Result.NET_UNREACHABLE);
        }
        setStatus(statuses, Segment.NET, SegmentStatus.SUCCESS);

        // 3) 服务器：ping 域名。
        setStatus(statuses, Segment.SERVER, SegmentStatus.DETECTING);
        if (!checkServer()) {
            setStatus(statuses, Segment.SERVER, SegmentStatus.ERROR);
            return finish(statuses, Result.SERVER_UNREACHABLE);
        }
        setStatus(statuses, Segment.SERVER, SegmentStatus.SUCCESS);

        return finish(statuses, Result.ALL_OK);
    }

    private boolean checkRouterLink() {
        try {
            String gateway = parseGateway(gatewayRunner.runIpRoute());
            if (gateway == null) {
                return false;
            }
            return parsePingOutput(pingRunner.ping(gateway, PING_COUNT)).success();
        } catch (Exception e) {
            // 命令不可用 / 超时 / 权限等：转为 ERROR，不向上传播。
            return false;
        }
    }

    private boolean checkInternet() {
        // 官方 hf3.g0()：先 f0() 采样，再 Task.delay(1000) 延迟回调，
        // 延迟不影响已采样的判定结果。
        boolean connected;
        try {
            connected = networkChecker.hasConnectedNetwork();
        } catch (RuntimeException e) {
            connected = false;
        }
        if (internetDelayMs > 0) {
            try {
                Thread.sleep(internetDelayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                // 中断仅影响等待，返回已采样的判定结果（与官方延迟回调同口径）。
            }
        }
        return connected;
    }

    private boolean checkServer() {
        try {
            if (serverHost == null || serverHost.trim().isEmpty()) {
                return false;
            }
            return parsePingOutput(pingRunner.ping(serverHost.trim(), PING_COUNT)).success();
        } catch (Exception e) {
            return false;
        }
    }

    private void setStatus(SegmentStatus[] statuses, Segment segment, SegmentStatus status) {
        statuses[segment.ordinal()] = status;
        if (listener != null) {
            listener.onSegmentUpdated(segment, status);
        }
    }

    private DiagnosisResult finish(SegmentStatus[] statuses, Result result) {
        DiagnosisResult diagnosisResult = new DiagnosisResult(statuses, result);
        if (listener != null) {
            listener.onFinished(diagnosisResult);
        }
        return diagnosisResult;
    }

    private static void Arrays_fill(SegmentStatus[] array, SegmentStatus value) {
        for (int i = 0; i < array.length; i++) {
            array[i] = value;
        }
    }

    /**
     * 解析 {@code ping -c 5} 输出的统计行
     * （如 {@code 5 packets transmitted, 5 received, 0% packet loss, time 4005ms}，
     * 兼容 BSD 形态 {@code 5 packets received}）。
     * 无统计行 / 只有一侧计数 / 空或 null / 异常文本 → {@code hasStats=false}、
     * 计数 -1、判不成功。
     */
    public static PingStats parsePingOutput(String output) {
        if (output == null || output.isEmpty()) {
            return new PingStats(false, -1, -1);
        }
        Integer transmitted = null;
        Integer received = null;
        for (String line : output.split("\\R")) {
            if (!line.contains("packets transmitted")) {
                continue;
            }
            Matcher t = TRANSMITTED_PATTERN.matcher(line);
            if (t.find()) {
                transmitted = parseIntOrNull(t.group(1));
            }
            Matcher r = RECEIVED_PATTERN.matcher(line);
            if (r.find()) {
                received = parseIntOrNull(r.group(1));
            }
            break; // 统计行只取首条
        }
        if (transmitted == null || received == null || transmitted < 0 || received < 0
                || received > transmitted) {
            return new PingStats(false, -1, -1);
        }
        return new PingStats(true, transmitted, received);
    }

    /**
     * 解析 {@code ip route list table 0} 输出的首条默认网关：
     * 逐行找 {@code default via <地址>}，地址接受合法 IPv4 / IPv6 next-hop
     * （如 {@code default via fe80::1 dev wlan0}，兼容任意行序 / 前置直连路由行）；
     * 兜底兼容官方 {@code px3.a()} 口径：首个非空行第 3 字段为合法 IP 时取它
     * （形如 {@code default via 192.168.1.1 dev ...} 的首行即命中首规则）。
     * 无默认路由 / 空 / null / via 后非合法 IP、兜底字段非 IP → {@code null}，
     * 不误取 {@code dev}/{@code proto} 等字段。
     */
    public static String parseGateway(String routeOutput) {
        if (routeOutput == null || routeOutput.trim().isEmpty()) {
            return null;
        }
        String[] lines = routeOutput.split("\\R");
        for (String line : lines) {
            String[] tokens = line.trim().split("\\s+");
            for (int i = 0; i + 1 < tokens.length; i++) {
                if ("via".equals(tokens[i])) {
                    // 优先只认 default 行的 via；非 default 行的 via（如多路径）跳过。
                    if (i > 0 && "default".equals(tokens[i - 1])
                            && isValidIpAddress(tokens[i + 1])) {
                        return tokens[i + 1];
                    }
                }
            }
        }
        // 兜底：首个非空行 token[2] 为合法 IP（官方 px3.a() 取法，不校验类型）。
        for (String line : lines) {
            if (line.trim().isEmpty()) {
                continue;
            }
            String[] first = line.trim().split("\\s+");
            if (first.length > 2 && isValidIpAddress(first[2])) {
                return first[2];
            }
            break;
        }
        return null;
    }

    private static Integer parseIntOrNull(String text) {
        try {
            return Integer.valueOf(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ 默认执行器

    /**
     * 默认 {@link PingRunner}：{@code Runtime.exec("ping -c <count> <host>")}，
     * 读 stdout（独立线程排空防管道阻塞），带超时、超时/异常时销毁进程并抛
     * {@link IOException} 交逻辑层收敛为 ERROR。
     */
    public static class ProcessPingRunner implements PingRunner {
        private final long timeoutMs;

        public ProcessPingRunner() {
            this(PING_TIMEOUT_MS);
        }

        public ProcessPingRunner(long timeoutMs) {
            this.timeoutMs = Math.max(1, timeoutMs);
        }

        @Override
        public String ping(String host, int count) throws IOException {
            if (host == null || host.trim().isEmpty() || count <= 0) {
                throw new IOException("invalid ping request: host=" + host + " count=" + count);
            }
            Process process = Runtime.getRuntime().exec(
                    new String[]{"ping", "-c", String.valueOf(count), host.trim()});
            try {
                return readWithTimeout(process, timeoutMs);
            } finally {
                if (process.isAlive()) {
                    process.destroy();
                }
            }
        }
    }

    /** 默认 {@link GatewayRunner}：{@code Runtime.exec("ip route list table 0")}。 */
    public static class ProcessGatewayRunner implements GatewayRunner {
        private final long timeoutMs;

        public ProcessGatewayRunner() {
            this(GATEWAY_TIMEOUT_MS);
        }

        public ProcessGatewayRunner(long timeoutMs) {
            this.timeoutMs = Math.max(1, timeoutMs);
        }

        @Override
        public String runIpRoute() throws IOException {
            Process process = Runtime.getRuntime().exec(
                    new String[]{"ip", "route", "list", "table", "0"});
            try {
                return readWithTimeout(process, timeoutMs);
            } finally {
                if (process.isAlive()) {
                    process.destroy();
                }
            }
        }
    }

    /**
     * 带超时的进程 stdout 读取：stdout / stderr 各一读流线程排空管道
     * （stderr 仅排空丢弃，避免子进程写满 stderr 缓冲而阻塞），主线程轮询进程存活
     * （minSdk 21 无 {@code Process.waitFor(long, TimeUnit)}）；超时销毁进程、
     * join 两个读线程后再抛异常。
     */
    static String readWithTimeout(Process process, long timeoutMs) throws IOException {
        final StringBuilder collected = new StringBuilder();
        Thread reader = startDrainer(process.getInputStream(), collected, "stdout");
        Thread stderrDrainer = startDrainer(process.getErrorStream(), null, "stderr");

        long deadline = System.currentTimeMillis() + timeoutMs;
        while (process.isAlive()) {
            if (System.currentTimeMillis() >= deadline) {
                process.destroy();
                joinQuietly(reader, 1000);
                joinQuietly(stderrDrainer, 1000);
                throw new IOException("process timed out after " + timeoutMs + "ms");
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                process.destroy();
                joinQuietly(reader, 1000);
                joinQuietly(stderrDrainer, 1000);
                throw new IOException("process wait interrupted", e);
            }
        }
        joinQuietly(reader, 1000);
        joinQuietly(stderrDrainer, 1000);
        // 非零退出码（如 ping 全丢包 exit 1）仍返回已读统计行，由解析判定；
        // 只有无任何输出时才视为命令不可用。
        if (collected.length() == 0) {
            throw new IOException("process produced no output (exit=" + exitCodeQuietly(process) + ")");
        }
        return collected.toString();
    }

    /** 启动读流排空线程；{@code sink} 为 null 时仅排空丢弃（stderr）。 */
    private static Thread startDrainer(java.io.InputStream stream, StringBuilder sink,
                                       String kind) {
        Thread drainer = new Thread(() -> {
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (sink != null) {
                        sink.append(line).append('\n');
                    }
                }
            } catch (IOException ignored) {
                // 进程被销毁 / 流关闭时排空线程退出即可，超时与退出码由调用方判定。
            }
        }, "net-diagnosis-process-" + kind + "-reader");
        drainer.setDaemon(true);
        drainer.start();
        return drainer;
    }

    private static void joinQuietly(Thread thread, long timeoutMs) {
        try {
            thread.join(timeoutMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static int exitCodeQuietly(Process process) {
        try {
            return process.exitValue();
        } catch (IllegalThreadStateException e) {
            return -1;
        }
    }
}
