package com.wintersold1er.bilitv.cast;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.net.NetworkRequest;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.wintersold1er.bilitv.BuildConfig;
import com.wintersold1er.bilitv.PlayerActivity;
import com.wintersold1er.bilitv.Prefs;
import com.wintersold1er.bilitv.R;

import java.net.DatagramPacket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketAddress;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * DLNA MediaRenderer 前台服务（投屏接收端 MVP，「云视听小电视」）。
 *
 * <p>架构（全部新文件在 {@code com.wintersold1er.bilitv.cast} 包）：
 * <ul>
 *   <li>{@link DlnaProtocol}：协议常量 + 纯函数工具（UDN/HH:MM:SS/XML 转义/DIDL）；</li>
 *   <li>{@link SoapMessage}：HTTP/SOAP 解析与响应构造（纯函数）；</li>
 *   <li>{@link SsdpMessage}：M-SEARCH 解析与应答构造（纯函数）；</li>
 *   <li>{@link DlnaDeviceXml}：设备描述 + 三份 SCPD 构造（纯函数）；</li>
 *   <li>{@link BiliStreamHosts}：B 站域判定（纯函数）；</li>
 *   <li>{@link BiliHeaderHttpDataSourceFactory}：URL 域条件化注入 B 站头的
 *       media3 数据源工厂（PlayerActivity 直链播放用）；</li>
 *   <li>{@link CastPlaybackBridge}：服务 ↔ PlayerActivity 单例桥；</li>
 *   <li>{@link CastHttpServer}：裸 ServerSocket 控制面 HTTP（零新依赖）；</li>
 *   <li>本类：前台服务生命周期 + SSDP 接收线程 + SOAP 命令分发 + 状态机。</li>
 * </ul>
 *
 * <p>协议身份取证见 {@link DlnaProtocol} javadoc（note#807：libnirvana.so /
 * smali bl 包——官方为 DMR-only，协议层标准 DLNA/UPnP；私有 NirvanaControl/
 * NvaLink 会话不做）。已知边界：手机完全退后台时由服务拉起 Activity 受
 * Android 10+ 后台 Activity 启动限制（目标设备实测口径见交付报告）。
 */
public final class DlnaCastService extends Service implements CastHttpServer.Router {

    private static final String TAG = "BiliTV.CastDMR";
    private static final Charset UTF_8 = Charset.forName("UTF-8");

    private static final String CHANNEL_ID = "dlna_cast";
    private static final int NOTIFICATION_ID = 0x4341;

    /**
     * ssdp:alive 周期（秒）：官方实测 max-age=30（pcap），广播间隔须 &lt; 30s
     * 否则控制点在两次广播之间判离线；取 15s（官方抓包为高频重播形态）。
     */
    private static final int ALIVE_INTERVAL_SECONDS = 15;
    /**
     * SUPPRESS（网络丢失）时 ssdp:byebye 发送轮数：UPnP DA 1.1 §1.3.2 要求
     * 设备下线主动 byebye（不等控制点 max-age=30 过期判离线）；组播有损
     * （控制点可能恰错过一轮/刚切换接收组），多轮小间隔提高到达率。间隔
     * 非协议语义（与 alive 突发同口径，见 SsdpMessage.buildAliveNotifies）。
     */
    private static final int BYEBYE_ROUNDS = 3;
    /** byebye 轮次间隔（毫秒）：小间隔错开发送、提高组播到达率，非协议语义。 */
    private static final long BYEBYE_ROUND_INTERVAL_MS = 60L;
    /**
     * onDestroy byebye 后台线程 join 超时（毫秒）：主线程网络 I/O 被 StrictMode
     * 拦截（NetworkOnMainThreadException，背景见 onDestroy 注释），byebye 移交
     * daemon 线程 "cast-byebye"；主线程仅短暂 join——200ms 足够 7 条本地组播
     * UDP 包一次发送（单包亚毫秒级），又不至于拖慢服务退出过久；join 超时/
     * 中断则继续销毁流程，daemon 线程自行完成剩余发送、或因 socket 已被
     * stopSsdp 关闭而发送失败（仅日志，见 sendByebyeNotify 的 catch）。
     */
    private static final long BYEBYE_DESTROY_JOIN_TIMEOUT_MS = 200L;
    /** 轮询播放器状态周期（毫秒）：1Hz 足够控制点显示进度。 */
    private static final long POLL_INTERVAL_MS = 1000L;
    /**
     * DEF-2 拉起看门狗窗口（毫秒）：launchPlayer 后该窗口内控制器未 attach
     * （应用完全退后台时 Android 10+ 后台 Activity 启动限制拦截，startActivity
     * 不抛异常、ActivityTaskManager 仅打日志）→ transportState 从乐观的
     * PLAYING 降级为 STOPPED，状态机不再对控制点撒谎（GetTransportInfo 不再
     * 恒报幽灵 PLAYING）。BAL 拦截是平台限制，不试图绕过。
     */
    private static final long LAUNCH_ATTACH_TIMEOUT_MS = 4000L;
    /** 订阅者上限（防畸形控制点刷爆）。 */
    private static final int MAX_SUBSCRIBERS = 16;

    // ---------------------------------------------------------------- 静态入口

    /** 按偏好启停服务（MainActivity 生命周期 / 开关切换调用）。 */
    public static void syncWithPrefs(Context context) {
        if (Prefs.getDlnaCastEnabled()) {
            Intent intent = new Intent(context, DlnaCastService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(context, intent);
            } else {
                context.startService(intent);
            }
        } else {
            context.stopService(new Intent(context, DlnaCastService.class));
        }
    }

    // ---------------------------------------------------------------- 生命周期

    private String udn;
    /** 设备描述运行环境字段（官方私有字段集，见 DlnaDeviceXml.DeviceParams）。 */
    private DlnaDeviceXml.DeviceParams deviceParams;
    /**
     * 投屏可达的站点本地 IPv4。null = 无可用候选（见 findLanIp）：此时不拼
     * SSDP LOCATION（startHttpServer 置 locationUrl=null，应答/广播守卫跳过），
     * 绝不以 127.0.0.1 占位——回环地址对控制点不可达，广播出去必败。
     *
     * <p>线程安全：写方为 onCreate（主线程、网络回调注册前）与网络变化回调
     * （{@link #onNetworkPossiblyChanged}，写经 ipLock 串行化）；读方为
     * startHttpServer（主线程、回调注册前）与回调内 ipLock 串行读，无跨线程
     * 裸读——volatile 为防御性保留（与 baseUrl/locationUrl 同组）。
     */
    @Nullable
    private volatile String lanIp;
    /**
     * HTTP 基础地址（http://ip:port），随网络变化与 lanIp 一并重建；写方为网络
     * 回调（ipLock 串行）与 startHttpServer（主线程），现时读方均同线程（拼 URL/
     * 日志）——volatile 与 locationUrl 同组防御对齐。
     */
    private volatile String baseUrl;
    /**
     * 设备描述完整 URL（SSDP LOCATION）；null = 不应答/不广播。写方为网络回调
     * （ipLock 串行）与 startHttpServer（主线程）；读方为 SSDP/调度线程 →
     * volatile 保证跨线程可见。
     */
    private volatile String locationUrl;

    /**
     * 取锁范围仅网络回调路径 {@link #onNetworkPossiblyChanged}：串行化该路径内
     * lanIp/baseUrl/locationUrl 的读-改-写（回调投递线程由平台决定，见
     * networkCallback 注释）。startHttpServer/stopHttpServer 不取锁，靠生命周期
     * 时序保证：onCreate 中 startHttpServer 先于 registerNetworkMonitoring 执行
     * （写入时回调尚不可能触发）；onDestroy 先置 destroyed 并注销回调再执行
     * stopHttpServer，且 stopHttpServer 本身不写这三个字段。
     */
    private final Object ipLock = new Object();
    /** onDestroy 起始置 true：服务停止后网络回调不再更新状态（防泄漏/停后写）。 */
    private volatile boolean destroyed;
    /**
     * 广播状态纪元（reviewer-23 N1）：每次 SSDP 广播状态迁移自增——
     * UPDATE/SUPPRESS（网络回调线程，ipLock 内 locationUrl 更新后自增）与
     * onDestroy（主线程，随 destroyed 置位一并自增）。sendAliveNotify 入口
     * 捕获纪元、每包发送前经 {@link CastAliveGate#allowAliveSend} 复查，不一致
     * 即放弃本次 alive（仅 debug 日志）：在途 alive 不得晚于 byebye（网络丢失
     * 突发 / onDestroy 优雅停止）发出，否则控制点短暂误判在线（max-age=30
     * 可自愈，但违背 UPnP §1.3.2 下线声明语义）。UPDATE 亦自增（恢复语义）：
     * LOCATION 身份已变（旧 IP→新 IP），基于旧 LOCATION 构造的在途 alive 同为
     * 过期，UPDATE 分支的立即重播即新状态的权威公告。竞态残余窗口分析见
     * {@link #sendAliveNotify} 与 {@link CastAliveGate} 类注释。M-SEARCH 延迟
     * 应答复用同一纪元（reviewer-24 N2，见 {@link CastReplyGate} 与
     * {@link #handleSsdpDatagram}）。
     *
     * <p><b>自增前提条件（reviewer-24 N3）</b>：stateEpoch 为 volatile int，
     * {@code ++}（读-改-写）本身非原子，正确性依赖三前提——
     * <ol>
     *   <li>回调串行：回调路径的 RMW 在 ipLock 内，且平台将 ConnectivityManager
     *       回调按序投递至单一回调线程（回调路径无并发 RMW，见 networkCallback
     *       注释）；</li>
     *   <li>destroyed 先行：onDestroy（主线程）先写 destroyed=true、后
     *       stateEpoch++——门判定读到 destroyed=true 即直接拒绝、不依赖纪元值，
     *       故 onDestroy 的过期写不可能产出「纪元相等+未销毁」组合（volatile
     *       一致性可证）；</li>
     *   <li>门读序：门实参自左向右求值、stateEpoch 先于 locationUrl 读取，配合
     *       写方「先写 locationUrl、后 epoch++」的 volatile 写序，保证「读到新
     *       纪元的线程必见新 LOCATION」（见 {@link CastAliveGate} /
     *       {@link CastReplyGate} 类注释）。</li>
     * </ol>
     * <p><b>丢更新说明（reviewer-25 N4）</b>：onDestroy 的自增不在 ipLock 内，
     * 与回调 RMW 并发交错可能丢失一次自增；但丢更新良性——onDestroy 先写
     * destroyed=true 再自增（前提 2 的 volatile 写序），门判定同时读
     * destroyed：丢更新涉及的窗口内 destroyed 已可见，门直接拒绝、不依赖
     * 纪元差值，不会产出错误放行。
     * 若未来新增 ipLock 外/主线程外的写方（如定时器线程直接自增），三前提被
     * 破坏，须改 AtomicInteger 或将自移入 ipLock。
     */
    private volatile int stateEpoch;

    /** SSDP 组播 socket：SSDP 线程写；网络回调线程读（变化后立即 alive）→ volatile。 */
    private volatile MulticastSocket ssdpSocket;
    private WifiManager.MulticastLock multicastLock;
    private Thread ssdpThread;
    /**
     * 调度器：主线程创建（onCreate）/销毁（onDestroy）；读方为 SSDP 线程
     * （handleSsdpDatagram 延迟应答分支）与 HTTP 线程（scheduleLaunchWatchdog）
     * → volatile 保证跨线程可见（reviewer-25 N3）。onCreate 先 startSsdp 后
     * startScheduler：此间 SSDP 线程可能读到 null，走即时应答兜底分支——该
     * 分支本就是 scheduler 不可用时的设计降级路径（微秒级窗口，主线程连续
     * 语句），行为正确。
     */
    private volatile ScheduledExecutorService scheduler;
    private CastHttpServer httpServer;

    // 播放状态机（HTTP 线程写 / 轮询线程读，volatile + synchronized 更新）
    private final Object stateLock = new Object();
    private String currentUri;
    private String currentTitle;
    private String currentMetaData;
    private String transportState = DlnaProtocol.STATE_STOPPED;
    private String playSpeed = "1";
    private long positionMs;
    private long durationMs;

    // 事件订阅（SID → 回调地址；MVP 不推 NOTIFY，仅登记租期）
    private final Map<String, String> subscribers =
            Collections.synchronizedMap(new LinkedHashMap<String, String>() {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > MAX_SUBSCRIBERS;
                }
            });

    private ScheduledFuture<?> pollFuture;
    private ScheduledFuture<?> aliveFuture;
    /** DEF-2 拉起看门狗（launchPlayer 排定；新 Play/重排前取消旧任务）。 */
    private volatile ScheduledFuture<?> launchWatchdog;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    public void onCreate() {
        super.onCreate();
        Log.i(TAG, "DlnaCastService onCreate");
        Prefs.init(this);
        // 官方私有字段实测口径：modelName=Build.MODEL、X_brandName=Build.BRAND、
        // hostVersion=SDK_INT、ottVersion=versionCode、channelName="master"、
        // capability 位图（本实现 0，见 DlnaProtocol.CAPABILITY 注释）
        deviceParams = new DlnaDeviceXml.DeviceParams(
                DlnaProtocol.FRIENDLY_NAME,
                Build.MODEL != null && !Build.MODEL.isEmpty()
                        ? Build.MODEL : DlnaProtocol.MODEL_NAME,
                Build.BRAND == null ? "" : Build.BRAND,
                Build.VERSION.SDK_INT,
                BuildConfig.VERSION_CODE,
                DlnaProtocol.CHANNEL_NAME_DEFAULT,
                DlnaProtocol.CAPABILITY,
                DlnaProtocol.CONFIG_ID);
        udn = DlnaProtocol.udnFromAndroidId(
                Settings.Secure.getString(getContentResolver(), Settings.Secure.ANDROID_ID));
        lanIp = findLanIp();
        showNotification();
        acquireMulticastLock();
        startHttpServer();
        startSsdp();
        startScheduler();
        // 网络变化监听放最后注册：回调触发时 HTTP/SSDP 状态已完全初始化
        registerNetworkMonitoring();
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        // 每次启动重查偏好：开关关闭时被拉起（如系统重启）立即自停
        if (!Prefs.getDlnaCastEnabled()) {
            Log.i(TAG, "cast disabled by prefs, stopping");
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        Log.i(TAG, "DlnaCastService onDestroy");
        // 先注销网络监听并置停止标记：在途回调不再更新状态、不泄漏注册。
        // 一并自增纪元（reviewer-23 N1）：stopScheduler 不等待在途 alive 任务
        // （cancel(false)+shutdownNow），已通过 destroyed 检查的在途 alive 由
        // 逐包纪元复查作废——下方 byebye 不得被过期 alive 抢跑。
        destroyed = true;
        stateEpoch++;
        unregisterNetworkMonitoring();
        stopScheduler();
        // UPnP DA 1.1 §1.3.2 优雅停止：SSDP socket 关闭前发 ssdp:byebye 令
        // 控制点即时判离线（而非等 max-age=30 过期）。仅在此前在广播时发
        // （locationUrl 非 null；从未广播则无公告可撤销）；单轮无间隔。调度器
        // 已停（无并发 alive）、网络回调已注销（无并发 byebye 突发）、
        // multicastLock 尚未释放——byebye 在 stopHttpServer/stopSsdp 之前由
        // "cast-byebye" daemon 线程发起；join 超时则 daemon 线程可能跨过这些
        // 调用继续发送：stopSsdp 关 socket 前已发出的包正常生效，其余因 socket
        // 关闭而发送失败（仅日志，见 sendByebyeNotify 的 catch）——可能部分发送。
        // 线程模型：StrictMode（部分模拟器/ROM 强制启用，或构建开启 StrictMode）
        // 对主线程网络 I/O 抛 NetworkOnMainThreadException，异常被
        // sendByebyeNotify 的 catch(IOException|RuntimeException) 捕获记日志，
        // byebye 实际未发出（控制点只能等 max-age=30 过期判离线）——故移交
        // daemon 线程 "cast-byebye" 单轮发送，主线程仅短暂 join（超时取舍见
        // BYEBYE_DESTROY_JOIN_TIMEOUT_MS）：join 超时/中断则继续销毁流程；
        // 线程异常仅日志（沿用 sendByebyeNotify 的 catch），不新建线程池。
        MulticastSocket byebyeSocket = ssdpSocket;
        if (byebyeSocket != null && locationUrl != null) {
            Log.i(TAG, "onDestroy: sending ssdp:byebye");
            Thread byebyeThread = new Thread(() -> sendByebyeNotify(byebyeSocket),
                    "cast-byebye");
            byebyeThread.setDaemon(true);
            byebyeThread.start();
            try {
                byebyeThread.join(BYEBYE_DESTROY_JOIN_TIMEOUT_MS);
                // reviewer-29 N2：诊断日志（不改变控制流）——join 超时后线程仍存活，
                // 即 byebye 未在 200ms 内完成，daemon 线程继续后台发送（可能跨过
                // stopHttpServer/stopSsdp，见上方注释）；供运行时诊断与 StrictMode 复验。
                if (byebyeThread.isAlive()) {
                    Log.d(TAG, "onDestroy: cast-byebye still alive after join timeout");
                }
            } catch (InterruptedException e) {
                // 复位中断标志后继续销毁流程（byebye 线程为 daemon，不阻进程退出）。
                Thread.currentThread().interrupt();
            }
        }
        stopHttpServer();
        stopSsdp();
        releaseMulticastLock();
        synchronized (stateLock) {
            currentUri = null;
            currentTitle = null;
            currentMetaData = null;
            transportState = DlnaProtocol.STATE_STOPPED;
        }
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(@Nullable Intent intent) {
        return null; // 非绑定服务
    }

    // ---------------------------------------------------------------- 前台通知

    private void showNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm =
                    (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                NotificationChannel channel = new NotificationChannel(
                        CHANNEL_ID, getString(R.string.dlna_channel_name),
                        NotificationManager.IMPORTANCE_LOW);
                channel.setShowBadge(false);
                nm.createNotificationChannel(channel);
            }
        }
        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(getString(R.string.dlna_notification_title))
                .setContentText(getString(R.string.dlna_notification_text))
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .build();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    // ---------------------------------------------------------------- 网络接口

    private void acquireMulticastLock() {
        try {
            WifiManager wm = (WifiManager) getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                multicastLock = wm.createMulticastLock("bilitv-cast-ssdp");
                multicastLock.setReferenceCounted(false);
                multicastLock.acquire();
            }
        } catch (RuntimeException e) {
            // 无 WIFI 权限/服务不可用：SSDP 可能收不到组播，HTTP 控制面仍可用
            Log.w(TAG, "multicast lock unavailable", e);
        }
    }

    private void releaseMulticastLock() {
        try {
            if (multicastLock != null && multicastLock.isHeld()) {
                multicastLock.release();
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "multicast lock release failed", e);
        }
        multicastLock = null;
    }

    /**
     * 枚举网卡选投屏可达的站点本地 IPv4（选择规则见 {@link CastIpSelector} 类
     * javadoc：up/非 loopback/非 p2p/支持 multicast/有站点本地 IPv4 硬过滤，
     * Wi-Fi &gt; 以太网 &gt; 其它实体 &gt; 虚拟分层）。
     *
     * <p><b>null 语义</b>：接口枚举无候选时回退 ConnectivityManager activeNetwork
     * 的 LinkProperties 链路地址（findLanIpFromActiveNetwork）；仍无则返回 null
     * 并记 WARN——<b>绝不返回 127.0.0.1</b>。上层处置：lanIp==null 时
     * startHttpServer 不拼 LOCATION（locationUrl=null），handleSsdpDatagram /
     * sendAliveNotify 的 locationUrl==null 守卫使 SSDP 不应答、不广播，
     * HTTP 控制面仍监听 0.0.0.0（已知地址的控制点可用），服务不崩溃。
     */
    @Nullable
    private String findLanIp() {
        String fromIfaces = null;
        try {
            List<CastIpSelector.IfaceSnapshot> snapshots = new ArrayList<>();
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                List<String> ipv4 = new ArrayList<>();
                for (InetAddress addr : Collections.list(ni.getInetAddresses())) {
                    if (addr instanceof Inet4Address && addr.isSiteLocalAddress()) {
                        ipv4.add(addr.getHostAddress());
                    }
                }
                // minSdk 21 版本守卫：supportsMulticast API 23+（低版本假定支持
                // 组播，宁宽勿缺）；isVirtual API 24+（低版本传 false，由
                // CastIpSelector 的接口名前缀规则兜底判定虚拟接口）。
                boolean multicast =
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? ni.supportsMulticast() : true;
                boolean virtual =
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && ni.isVirtual();
                snapshots.add(new CastIpSelector.IfaceSnapshot(
                        ni.getName(), ni.isUp(), ni.isLoopback(), ni.isPointToPoint(),
                        virtual, multicast, ipv4));
            }
            fromIfaces = CastIpSelector.selectIp(snapshots);
        } catch (RuntimeException | java.io.IOException e) {
            Log.w(TAG, "lan ip interface enumeration failed", e);
        }
        if (fromIfaces != null) {
            return fromIfaces;
        }
        Log.w(TAG, "no usable cast interface; falling back to active network link properties");
        return findLanIpFromActiveNetwork();
    }

    /**
     * 回退路径：取 ConnectivityManager activeNetwork 的 LinkProperties 链路地址
     * 中的站点本地 IPv4（覆盖接口枚举受限/异常的场景）。
     *
     * <p>minSdk 21 兼容：{@code ConnectivityManager.getActiveNetwork()} 为
     * API 23+；21-22 用 {@code getAllNetworks()} + {@code getNetworkInfo(Network)}
     * （deprecated，该版本段唯一途径）找已连接网络。{@code getLinkProperties}
     * /{@code LinkAddress.getAddress} 均为 API 21+，无需守卫。
     */
    @Nullable
    @SuppressWarnings("deprecation") // getNetworkInfo(Network)：API 21-22 唯一途径
    private String findLanIpFromActiveNetwork() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getApplicationContext()
                    .getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return null;
            }
            Network active = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                active = cm.getActiveNetwork();
            } else {
                for (Network n : cm.getAllNetworks()) {
                    NetworkInfo info = cm.getNetworkInfo(n);
                    if (info != null && info.isConnected()) {
                        active = n;
                        break;
                    }
                }
            }
            if (active == null) {
                return null;
            }
            LinkProperties lp = cm.getLinkProperties(active);
            if (lp == null) {
                return null;
            }
            List<String> ipv4 = new ArrayList<>();
            for (LinkAddress la : lp.getLinkAddresses()) {
                InetAddress addr = la.getAddress();
                if (addr instanceof Inet4Address && addr.isSiteLocalAddress()) {
                    ipv4.add(addr.getHostAddress());
                }
            }
            String ip = CastIpSelector.selectFromAddresses(ipv4);
            if (ip != null) {
                Log.i(TAG, "lan ip from active network link properties: " + ip);
            }
            return ip;
        } catch (RuntimeException e) {
            Log.w(TAG, "active network link properties lookup failed", e);
            return null;
        }
    }

    // ---------------------------------------------------------------- 网络变化监听

    /**
     * 默认网络变化回调：onAvailable / onLost / onCapabilitiesChanged /
     * onLinkPropertiesChanged（均 API 21 起即存在）与 onUnavailable（API 26 起，
     * 21-25 平台无此方法、覆写惰性）统一走 {@link #onNetworkPossiblyChanged}
     * 的「重解析 + diff」处理。投递线程由平台决定（emulator-5554 实测为独立
     * 线程、非主线程）；状态写经 ipLock 串行化、字段 volatile，SSDP/调度线程
     * 读取安全。
     */
    private final ConnectivityManager.NetworkCallback networkCallback =
            new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    onNetworkPossiblyChanged("available");
                }

                @Override
                public void onLost(Network network) {
                    onNetworkPossiblyChanged("lost");
                }

                @Override
                public void onCapabilitiesChanged(Network network,
                        NetworkCapabilities networkCapabilities) {
                    onNetworkPossiblyChanged("capabilities");
                }

                @Override
                public void onLinkPropertiesChanged(Network network,
                        LinkProperties linkProperties) {
                    // API 21 起即存在（与 onAvailable/onLost 同代，两条注册路径
                    // 均投递）：覆盖链路地址变而能力集不变的场景（DHCP 换址等，
                    // 此时 onCapabilitiesChanged 不触发）→ 与 onAvailable 同处理
                    onNetworkPossiblyChanged("linkProperties");
                }

                @Override
                public void onUnavailable() {
                    // 触发限定（AOSP NetworkCallback#onUnavailable javadoc）：仅
                    // requestNetwork 注册路径（超时或请求无法满足）或网络预订被
                    // 移除时触发；registerDefaultNetworkCallback 默认网络路径（本
                    // 实现 API 24+ 分支）不触发——默认网络丢失走 onLost。本实现
                    // API 21-23 分支为 registerNetworkCallback（监视式注册，同不
                    // 属 requestNetwork 路径，网络丢失走 onLost）。且本方法 API 26
                    // 起才存在（21-25 平台覆写惰性、不会被调）→ 本实现下实际不会
                    // 触发，纯防御兜底；若触发语义为：请求的网络无法满足 → 与
                    // onLost 同处理
                    onNetworkPossiblyChanged("unavailable");
                }
            };

    /**
     * 注册网络变化监听。minSdk 21 兼容：
     * <ul>
     *   <li>API 24+（N）：{@code registerDefaultNetworkCallback}——默认网络
     *       回调，覆盖 Wi-Fi 更换/热点/以太网插拔等场景；</li>
     *   <li>API 21-23：{@code registerNetworkCallback(NetworkRequest, callback)}
     *       （API 21 起可用）。<b>不用</b> CONNECTIVITY_ACTION 广播兜底：Android
     *       7.0 行为变更仅拦截 targetSdk≥24 应用的 manifest 声明接收，动态
     *       registerReceiver 仍可接收（21-23 设备亦然）——但该常量 API 28 起
     *       已废弃，NetworkRequest/NetworkCallback 才是官方推荐路径（全 API
     *       行为一致、事件语义更精确），本实现统一走后者。</li>
     * </ul>
     * 注册失败仅降级为「网络变化不更新 IP」（等价旧行为），既有 SSDP/HTTP
     * 语义不受影响。
     */
    private void registerNetworkMonitoring() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getApplicationContext()
                    .getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                Log.w(TAG, "ConnectivityManager unavailable; network change monitoring disabled");
                return;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                cm.registerDefaultNetworkCallback(networkCallback);
            } else {
                NetworkRequest request = new NetworkRequest.Builder()
                        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        .build();
                cm.registerNetworkCallback(request, networkCallback);
            }
            Log.i(TAG, "network change monitoring registered (SDK "
                    + Build.VERSION.SDK_INT + ")");
        } catch (RuntimeException e) {
            Log.w(TAG, "network change monitoring registration failed", e);
        }
    }

    /** 注销网络变化监听（onDestroy 调用；两条注册路径同一 callback 注销）。 */
    private void unregisterNetworkMonitoring() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getApplicationContext()
                    .getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                cm.unregisterNetworkCallback(networkCallback);
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "network change monitoring unregister failed", e);
        }
    }

    /**
     * 网络事件处理：重解析 LAN IP 并 diff 更新 locationUrl。
     *
     * <p>判定与动作（判定逻辑见纯函数 {@link CastNetworkChange}）：
     * <ul>
     *   <li>NONE（新旧一致，含双方 null）→ 直接返回（onCapabilitiesChanged
     *       风暴不产生冗余更新）；</li>
     *   <li>UPDATE（出现可用新 IP，含首次 null→IP）→ ipLock 下重建
     *       baseUrl/locationUrl（HTTP 端口不变），随后立即重播 ssdp:alive
     *       令控制点尽快以新 LOCATION 重发现；SSDP socket 未就绪时由 15s
     *       周期 alive 与 M-SEARCH 应答自然覆盖；</li>
     *   <li>SUPPRESS（IP 丢失 → null）→ locationUrl 置 null，
     *       handleSsdpDatagram / sendAliveNotify 既有守卫停止应答与广播
     *       （绝不广播不可达地址），并立即发 ssdp:byebye（多轮小间隔，
     *       见 {@link #sendByebyeBurst}）令控制点即时判离线。</li>
     * </ul>
     * destroyed 置位后（onDestroy）回调不再更新状态。
     */
    private void onNetworkPossiblyChanged(String reason) {
        if (destroyed) {
            return;
        }
        String newIp;
        try {
            newIp = findLanIp();
        } catch (RuntimeException e) {
            Log.w(TAG, "lan ip re-resolve failed on network " + reason, e);
            return;
        }
        String previousIp;
        CastNetworkChange.Action action;
        synchronized (ipLock) {
            previousIp = lanIp;
            action = CastNetworkChange.classify(previousIp, newIp);
            if (action == CastNetworkChange.Action.NONE) {
                return;
            }
            lanIp = newIp;
            // HTTP 服务已启动则端口不变（getActualPort 成功后恒 >0；-1 为
            // 未启动/异常态防御，此时 buildBaseUrl 返回 null → locationUrl 置空）。
            // 先局部捕获再判空：stopHttpServer（onDestroy、主线程）会置 null
            // httpServer，两次字段读之间留极窄 NPE 窗口；捕获后即便被置 null，
            // 局部引用仍有效（停止后的 server getActualPort 安全返回 -1/旧端口）。
            // httpServer 不加 volatile：写方均主线程，销毁窗口内过期读无害
            // （destroyed 标记已把关主路径），保持最小改动。
            final CastHttpServer server = httpServer;
            int port = server != null ? server.getActualPort() : -1;
            baseUrl = CastNetworkChange.buildBaseUrl(newIp, port);
            locationUrl = baseUrl == null ? null
                    : baseUrl + DlnaProtocol.DESCRIPTION_PATH;
            // 广播状态迁移（UPDATE/SUPPRESS）自增纪元：基于旧状态构造的在途
            // alive 由 sendAliveNotify 的逐包纪元复查作废（reviewer-23 N1）。
            // 自增必须在 locationUrl 写之后：JMM volatile 写序保证「读到新纪元
            // 的线程必见到新 locationUrl」，不会出现新纪元+旧 LOCATION 组合
            // 通过复查放行；反向（旧纪元+新 LOCATION）由发送前复查捕获。
            stateEpoch++;
        }
        Log.i(TAG, "network changed (" + reason + "): lan ip " + previousIp
                + " -> " + newIp + " => " + action);
        MulticastSocket socket = ssdpSocket;
        if (action == CastNetworkChange.Action.UPDATE) {
            // 立即重播 alive：控制点缓存的旧 LOCATION（max-age=30）尽快刷新；
            // sendAliveNotify 读 volatile locationUrl（已更新），内部自带异常防护
            if (socket != null) {
                sendAliveNotify(socket);
            }
        } else if (action == CastNetworkChange.Action.SUPPRESS && socket != null) {
            // IP 丢失：立即发 ssdp:byebye（多轮小间隔提高组播到达率），控制点
            // 即时判离线，无需等 max-age=30 过期。突发在本回调线程执行（与
            // UPDATE 分支 alive 同一线程模型，不新建线程）；轮间复查恢复/销毁
            // 状态防与 UPDATE 重播乱序（见 sendByebyeBurst）。
            Log.i(TAG, "network lost: sending ssdp:byebye (" + BYEBYE_ROUNDS
                    + " rounds)");
            sendByebyeBurst(socket);
        }
        // SUPPRESS 且 socket 未就绪（SSDP 绑定失败/线程退出中）：不发 byebye，
        // 控制点按 max-age 过期自行判离线（既有降级语义）。
    }

    // ---------------------------------------------------------------- HTTP 服务

    private void startHttpServer() {
        httpServer = new CastHttpServer(this, CastHttpServer.PREFERRED_PORT);
        try {
            httpServer.start();
            int port = httpServer.getActualPort();
            // 无投屏可达 IPv4（buildBaseUrl 返回 null）：控制面仍监听 0.0.0.0
            // （已知本机地址的控制点可用），但不拼 LOCATION——127.0.0.1 占位
            // 对控制点不可达，广播不可达地址不如不广播。SSDP 应答/alive 由
            // locationUrl==null 守卫跳过（handleSsdpDatagram / sendAliveNotify）。
            baseUrl = CastNetworkChange.buildBaseUrl(lanIp, port);
            locationUrl = baseUrl == null ? null : baseUrl + DlnaProtocol.DESCRIPTION_PATH;
            if (locationUrl == null) {
                Log.w(TAG, "cast HTTP listening on port " + port
                        + " but no LAN IP found; SSDP discovery suppressed");
            } else {
                Log.i(TAG, "cast HTTP ready at " + baseUrl);
            }
        } catch (java.io.IOException e) {
            Log.e(TAG, "cast HTTP server start failed", e);
            httpServer = null;
            baseUrl = null;
            locationUrl = null;
        }
    }

    private void stopHttpServer() {
        if (httpServer != null) {
            httpServer.stop();
            httpServer = null;
        }
    }

    // ---------------------------------------------------------------- SSDP

    private void startSsdp() {
        ssdpThread = new Thread(this::ssdpLoop, "bilitv-cast-ssdp");
        ssdpThread.setDaemon(true);
        ssdpThread.start();
    }

    private void ssdpLoop() {
        MulticastSocket socket = null;
        try {
            socket = bindSsdpWithRetry();
            if (socket == null) {
                // 端口持续被占（如同 TV 另一 DLNA 应用/容器进程持 1900）：
                // 发现能力降级禁用，HTTP 控制面（已知 LOCATION 的控制点）仍可用
                Log.w(TAG, "SSDP port " + DlnaProtocol.SSDP_PORT
                        + " unavailable after retries; discovery disabled");
                return;
            }
            InetAddress group = InetAddress.getByName(DlnaProtocol.SSDP_GROUP);
            NetworkInterface wlanIface = findWlanInterface();
            if (wlanIface != null) {
                socket.joinGroup(new InetSocketAddress(group, DlnaProtocol.SSDP_PORT), wlanIface);
            } else {
                socket.joinGroup(group);
            }
            ssdpSocket = socket;
            Log.i(TAG, "SSDP listening on " + DlnaProtocol.SSDP_GROUP + ":"
                    + DlnaProtocol.SSDP_PORT);
            // 启动即广播一次 alive（可选能力；控制点被动发现也可靠）
            sendAliveNotify(socket);
            byte[] buffer = new byte[4096];
            while (!Thread.currentThread().isInterrupted()) {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                socket.receive(packet);
                String text = new String(buffer, 0, packet.getLength(), UTF_8);
                handleSsdpDatagram(text, packet.getSocketAddress(), socket);
            }
        } catch (java.io.IOException e) {
            if (!Thread.currentThread().isInterrupted()) {
                Log.w(TAG, "SSDP loop error", e);
            }
        } finally {
            if (socket != null) {
                try {
                    socket.close();
                } catch (RuntimeException ignored) {
                    // 关闭异常无需处理
                }
            }
            ssdpSocket = null;
        }
    }

    /**
     * 绑定 SSDP 端口（有界退避重试，成功返回已绑定 socket，耗尽返回 null）。
     *
     * <p>注意：Android libcore 的无参 {@code MulticastSocket()} 构造会急绑定
     * 到随机端口（API 30 实测 {@code getLocalPort() != -1}，随后 bind(目标端口)
     * 必抛 "already bound"），故用 {@code MulticastSocket(int)} 构造直绑目标
     * 端口。代价是无法在 bind 前设 SO_REUSEADDR——面对另一 REUSEADDR socket
     * 的持续占用无法共绑；瞬时占用（如本服务旧实例退出中）由重试覆盖。
     * 重试窗口约 1+2+4+8+16+32 ≈ 63s。
     */
    private static MulticastSocket bindSsdpWithRetry() {
        final int maxAttempts = 6;
        long backoffMs = 1000;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                return new MulticastSocket(DlnaProtocol.SSDP_PORT);
            } catch (java.io.IOException e) {
                if (Thread.currentThread().isInterrupted()) {
                    return null;
                }
                Log.w(TAG, "SSDP bind attempt " + attempt + "/" + maxAttempts
                        + " failed: " + e);
                if (attempt == maxAttempts) {
                    return null;
                }
                try {
                    Thread.sleep(backoffMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return null;
                }
                backoffMs = Math.min(backoffMs * 2, 30_000);
            }
        }
        return null;
    }

    private static NetworkInterface findWlanInterface() {
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                if (ni.isUp() && !ni.isLoopback()
                        && (ni.getName().startsWith("wlan") || ni.getName().startsWith("eth"))) {
                    return ni;
                }
            }
        } catch (java.io.IOException e) {
            Log.w(TAG, "iface enumeration failed", e);
        }
        return null;
    }

    private void handleSsdpDatagram(String text, SocketAddress from, MulticastSocket socket) {
        // 销毁窗口守卫（reviewer-25 N1，零锁裸读）：onDestroy 置位 destroyed 后
        // stopSsdp 前本线程仍可能收到 M-SEARCH，若无此守卫，即时应答分支会发出
        // 指向已停止 HTTP 的 LOCATION（延迟分支另有 CastReplyGate 复查，但排定
        // 与发送同样多余）。入口直接拒绝：destroyed 置位后新到的搜索不应答；
        // 置位前已进入处理中的请求仍可能走完发出（极窄窗口；后果为发送失败
        // 或过期应答，由控制点重试自愈）。
        if (destroyed) {
            return;
        }
        if (text == null || !text.startsWith("M-SEARCH")) {
            return; // NOTIFY/其它：MVP 不处理
        }
        SsdpMessage.MSearch search = SsdpMessage.parseMSearch(text);
        if (search == null) {
            return;
        }
        if (!SsdpMessage.shouldRespond(search.st)) {
            return; // 非本设备搜索目标
        }
        // 读序不变量（reviewer-24 N4；措辞修正 reviewer-25 N4）：先读 epoch、后读
        // locationUrl，不可交换——写方为「先写 locationUrl、后 stateEpoch++」
        // （volatile 写序），读方 epoch 先行才可保证「读到新纪元的线程必见新
        // LOCATION」，令 epoch 判定不会放行「新纪元+旧 LOCATION」组合。反向
        // （先读 loc 后读 epoch）捕获对可能成为「新纪元+旧 LOCATION」，epoch
        // 判定会被骗过误放行，但 CastReplyGate 的身份复查（captured ≠ current）
        // 仍会拒绝——读序的刚性需求实际在 CastAliveGate 一侧：alive 门无身份
        // 复查，反向读序会让旧 LOCATION 的 alive 通过放行。「旧纪元+新 LOCATION」
        // 撕裂读（限定迁移恰落在门内 epoch→locationUrl 两次读之间）由
        // CastReplyGate 的身份复查（captured vs current）拦截。
        final int epochAtSchedule = stateEpoch;
        // 先捕获 volatile 字段到局部再判空：并发 SUPPRESS（网络回调，ipLock 下）
        // 可能置 locationUrl 为 null，两次字段读之间留极窄 TOCTOU 窗口——间隙中
        // 变 null 会使 buildResponse 构造出空 LOCATION 头（location==null 时发 ""）
        final String loc = locationUrl;
        if (loc == null) {
            return; // HTTP 未就绪：无 LOCATION 可给，不应答
        }
        // MX 随机延迟（UPnP DA：0..MX 秒内随机；钳制见 randomDelayCeilingMillis，
        // 上界 3s）——分布与钳制均不因加固改动
        int ceiling = SsdpMessage.randomDelayCeilingMillis(search.mx);
        int delayMs = ceiling == 0 ? 0 : new Random().nextInt(ceiling);
        String response = SsdpMessage.buildResponse(udn, loc, search.st);
        byte[] bytes = response.getBytes(UTF_8);
        if (delayMs <= 0) {
            sendSsdp(socket, bytes, from);
        } else {
            // 局部捕获（reviewer-26 N2 竞态修复）：scheduler 为 volatile 字段，
            // stopScheduler 会 shutdownNow 后置 null；分支内多次裸读字段存在
            // 竞态——判空通过后字段被并发置 null，后续调用 NPE，且 NPE 不被
            // 下方 catch（RE/ISE）覆盖，ssdpLoop 仅 catch IOException，异常会
            // 击穿 SSDP 守护线程。入口一次性捕获到 final 局部变量，之后统一
            // 用局部变量判空调用；null → 走既有即时应答降级。
            final ScheduledExecutorService sched = scheduler;
            if (sched != null && !sched.isShutdown()) {
                // 延迟应答状态复查（reviewer-24 N2）：MX 随机延迟窗口上界 3s，期间
                // 网络回调线程 UPDATE/SUPPRESS 或主线程 onDestroy 均可能迁移广播
                // 状态——本应答基于解析时的 loc 构造，迁移后发出即过期应答（控制点
                // 按旧/不可达 LOCATION 拉取 description.xml；onDestroy 后 HTTP 已
                // 停止）。执行前经 {@link CastReplyGate#allowDelayedReply} 复查（与
                // alive 门同一 stateEpoch 真相）：未销毁、lanIp 可用、纪元未变且
                // locationUrl 与捕获值相同 → 发送；否则丢弃（仅 debug 日志）。
                // 正常路径（无迁移）恒放行，行为不变；判定无锁、不改延迟分布。
                // stopScheduler 的 shutdownNow 不等已开跑任务，destroyed/纪元复查
                // 为 onDestroy 竞态的最后防线。
                // 排定竞态（reviewer-25 N2；ISE 措辞修正 reviewer-26 N2）：预检与本调用之间 onDestroy 可并发
                // shutdownNow——ScheduledThreadPoolExecutor#schedule 关停后经
                // delayedExecute→reject 恒抛 RejectedExecutionException（ISE 在
                // 本调用契约下不可达，catch 保留纯属防御）；预检不保证调用安全，
                // catch 兜底：丢弃本次应答（仅 debug 日志），不做即时回退。
                try {
                    sched.schedule(() -> {
                        if (!CastReplyGate.allowDelayedReply(epochAtSchedule, stateEpoch,
                                lanIp, destroyed, loc, locationUrl)) {
                            Log.d(TAG, "delayed M-SEARCH reply dropped: state transitioned"
                                    + " (epoch " + epochAtSchedule + " -> " + stateEpoch + ")");
                            return;
                        }
                        sendSsdp(socket, bytes, from);
                    }, delayMs, TimeUnit.MILLISECONDS);
                } catch (RejectedExecutionException | IllegalStateException e) {
                    Log.d(TAG, "delayed M-SEARCH reply dropped: scheduler rejected schedule ("
                            + e.getClass().getSimpleName() + ")");
                }
            } else {
                // 销毁窗口复查（reviewer-27 非阻塞②）：入口守卫通过后至本分支，
                // onDestroy 可能已置 destroyed（并关停/置 null scheduler——恰
                // 触发本降级）——复查避免即时回退仍发出指向已停止 HTTP 的过期
                // 应答。正常路径（未销毁）行为不变。
                if (destroyed) {
                    return;
                }
                sendSsdp(socket, bytes, from);
            }
        }
    }

    private static void sendSsdp(MulticastSocket socket, byte[] bytes, SocketAddress to) {
        try {
            socket.send(new DatagramPacket(bytes, bytes.length, to));
        } catch (java.io.IOException e) {
            Log.w(TAG, "ssdp send failed", e);
        }
    }

    /**
     * 发送一轮 ssdp:alive（7 条 NOTIFY）。三个调用点共用本方法：15s 调度周期
     * （startScheduler lambda）、网络 UPDATE 重播（onNetworkPossiblyChanged）、
     * SSDP 绑定后首播（ssdpLoop）——纪元快照统一在本方法入口捕获（三处调用前
     * 仅隔 trivial 的 socket 判空/分支，无需调用方分别捕获）。
     *
     * <p><b>纪元加固（reviewer-23 N1）</b>：入口捕获 stateEpoch 快照，每包
     * socket.send 前经 {@link CastAliveGate#allowAliveSend} 复查（判定输入：
     * epochAtStart/epochNow/lanIp/destroyed/locationUrl 可用），不一致即放弃
     * 剩余包（仅 debug 日志）：15s 调度线程与 SUPPRESS byebye 突发（网络回调
     * 线程）/onDestroy byebye（"cast-byebye" daemon 线程，主线程仅 join 至多
     * BYEBYE_DESTROY_JOIN_TIMEOUT_MS）并发时，基于旧状态构造的在途 alive
     * 不得晚于 byebye 发出（否则控制点短暂误判在线，违背 UPnP §1.3.2 下线
     * 声明语义）。
     *
     * <p><b>竞态残余窗口</b>：check-then-act 非原子——判定通过到本包 send 生效
     * 间存在微秒级间隙（volatile 读+分支+send 系统调用入口），并发迁移+byebye
     * 发出+本包发送恰在间隙内完成才可抢跑；逐包复查已把暴露面从「整轮 7 包
     * 突发+地址解析（毫秒级）可整体晚于 byebye」收窄到「单包尾段（微秒级）」。
     * 清零需发送路径加锁串行 alive/byebye（网络回调线程被突发时长阻塞 ~120ms+）
     * 或有序发送队列，超出最小加固范围。
     *
     * <p><b>残余窗口后果（reviewer-24 N1）</b>：其一为「byebye 之后 alive 抢跑」
     * （上段，控制点短暂误判在线）；其二为「基于旧 LOCATION 的 alive 晚于 UPDATE
     * 重播到达」——迁移（locationUrl 写毕、epoch++ 未执行）恰落在判定两次读
     * （epoch 读、locationUrl 读）之间的间隙时，旧纪元判定误放行，而本包按入口
     * 捕获的旧 loc 构造，控制点短暂重新缓存旧 LOCATION，由其下一轮 15s alive
     * 或 max-age=30 过期自愈。M-SEARCH 延迟应答侧的同类后果（旧 LOCATION 应答
     * 晚于状态迁移）已由 {@link CastReplyGate} 身份复查闭合（reviewer-24 N2）。
     * 极端抢跑仍由控制点 max-age=30 过期自愈（加固前后语义一致，仅窗口量级
     * 不同）。失败路径仅日志不抛。
     */
    private void sendAliveNotify(MulticastSocket socket) {
        // 纪元快照（发送路径入口）：此后任何广播状态迁移（UPDATE/SUPPRESS 经
        // ipLock、onDestroy 经主线程）自增 stateEpoch，本 alive 即过期。
        // 读序不变量（reviewer-24 N4）：先读 epoch、后读 locationUrl，不可交换
        // ——与 handleSsdpDatagram 入口 / CastReplyGate 类注释同一论证
        final int epochAtStart = stateEpoch;
        // 先捕获 volatile 字段到局部再判空：与 handleSsdpDatagram 同理（并发
        // SUPPRESS 置 null，两次读之间变 null 会使 buildAliveNotifies 构造空
        // LOCATION 头）
        final String loc = locationUrl;
        if (loc == null) {
            return;
        }
        try {
            SocketAddress group = new InetSocketAddress(
                    InetAddress.getByName(DlnaProtocol.SSDP_GROUP), DlnaProtocol.SSDP_PORT);
            // 官方实测：每次 alive 广播 7 条 NOTIFY（rootdevice/裸 uuid/设备类型/
            // 四服务含 NirvanaControl:3），见 SsdpMessage.buildAliveNotifies
            for (String packet : SsdpMessage.buildAliveNotifies(udn, loc)) {
                byte[] bytes = packet.getBytes(UTF_8);
                // 每包发送前复查（紧挨 send，间隙最小化）：状态已迁移/已销毁/
                // 已无 LOCATION 或 IP → 放弃剩余包
                if (!CastAliveGate.allowAliveSend(epochAtStart, stateEpoch,
                        lanIp, destroyed, locationUrl == null)) {
                    Log.d(TAG, "alive send abandoned: broadcast state transitioned"
                            + " (epoch " + epochAtStart + " -> " + stateEpoch + ")");
                    return;
                }
                socket.send(new DatagramPacket(bytes, bytes.length, group));
            }
        } catch (java.io.IOException | RuntimeException e) {
            Log.w(TAG, "ssdp alive send failed", e);
        }
    }

    /**
     * SUPPRESS 路径 byebye 突发：多轮（{@link #BYEBYE_ROUNDS}）小间隔
     * （{@link #BYEBYE_ROUND_INTERVAL_MS}）发送，提高组播到达率。
     *
     * <p>线程模型：在调用方线程（网络回调线程，与 UPDATE 分支 alive 重播
     * 同路径）执行，不新建线程；每轮发送前复查——destroyed 置位（onDestroy
     * 并发）或网络已恢复（lanIp 非 null，UPDATE 回调已重播 alive）即停止
     * 剩余轮次，避免 byebye 晚于 alive 到达令控制点误判离线（乱序守卫）。
     * 发送失败仅记日志不抛（socket 并发关闭/网络异常）。
     */
    private void sendByebyeBurst(MulticastSocket socket) {
        for (int round = 1; round <= BYEBYE_ROUNDS; round++) {
            if (destroyed || lanIp != null) {
                return;
            }
            sendByebyeNotify(socket);
            if (round < BYEBYE_ROUNDS) {
                try {
                    Thread.sleep(BYEBYE_ROUND_INTERVAL_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    /**
     * 单轮 byebye 突发：对每条 alive 公告发一条 NOTIFY ssdp:byebye（7 条，
     * USN/NT 层级与 alive 同构、不带 LOCATION/CACHE-CONTROL，见
     * {@link SsdpMessage#buildByebyeNotifies}），发往 SSDP 组播组。复用
     * volatile ssdpSocket（调用方判非空）；发送失败仅记日志不抛。
     */
    private void sendByebyeNotify(MulticastSocket socket) {
        try {
            SocketAddress group = new InetSocketAddress(
                    InetAddress.getByName(DlnaProtocol.SSDP_GROUP), DlnaProtocol.SSDP_PORT);
            for (String packet : SsdpMessage.buildByebyeNotifies(udn)) {
                byte[] bytes = packet.getBytes(UTF_8);
                socket.send(new DatagramPacket(bytes, bytes.length, group));
            }
        } catch (java.io.IOException | RuntimeException e) {
            Log.w(TAG, "ssdp byebye send failed", e);
        }
    }

    private void stopSsdp() {
        if (ssdpThread != null) {
            ssdpThread.interrupt();
            try {
                ssdpThread.join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            ssdpThread = null;
        }
        if (ssdpSocket != null) {
            try {
                ssdpSocket.close();
            } catch (RuntimeException ignored) {
                // 关闭异常无需处理
            }
            ssdpSocket = null;
        }
    }

    // ---------------------------------------------------------------- 调度器

    private void startScheduler() {
        scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread t = new Thread(runnable, "bilitv-cast-sched");
            t.setDaemon(true);
            return t;
        });
        pollFuture = scheduler.scheduleWithFixedDelay(this::pollPlayerState,
                POLL_INTERVAL_MS, POLL_INTERVAL_MS, TimeUnit.MILLISECONDS);
        aliveFuture = scheduler.scheduleWithFixedDelay(() -> {
            MulticastSocket socket = ssdpSocket;
            if (socket != null) {
                sendAliveNotify(socket);
            }
        }, ALIVE_INTERVAL_SECONDS, ALIVE_INTERVAL_SECONDS, TimeUnit.SECONDS);
    }

    private void stopScheduler() {
        if (pollFuture != null) {
            pollFuture.cancel(false);
            pollFuture = null;
        }
        if (aliveFuture != null) {
            aliveFuture.cancel(false);
            aliveFuture = null;
        }
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
    }

    /** 1Hz 轮询直链播放器：刷新快照位置/时长；状态跟随播放器（用户遥控器操作同步）。 */
    private void pollPlayerState() {
        try {
            CastPlaybackBridge.Controller controller =
                    CastPlaybackBridge.get().getController();
            if (controller == null) {
                return;
            }
            long pos = controller.castPositionMs();
            long dur = controller.castDurationMs();
            String state = controller.castTransportState();
            synchronized (stateLock) {
                if (currentUri != null) {
                    // DEF-4：STOPPED 态不用播放器缓存覆盖位置快照——avStop 已把
                    // positionMs 置 0，而 media3 IDLE 态的位置缓存可能仍保留旧值
                    // （实测 Stop 后控制点查得 RelTime 仍 00:05:00），覆盖即令
                    // Stop 后 RelTime 不归零。controller==null 的早退同理保证
                    // 无控制器时不覆盖。PlayerActivity 侧另有 IDLE 快照归零
                    // 兜底（cacheCastPlayerState），两层独立生效。
                    if (!DlnaProtocol.STATE_STOPPED.equals(transportState)) {
                        positionMs = Math.max(0, pos);
                        durationMs = Math.max(0, dur);
                    }
                    if (state != null && !state.isEmpty()) {
                        transportState = state;
                    }
                }
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "poll error", e);
        }
    }

    // ---------------------------------------------------------------- HTTP 路由

    @Override
    public CastHttpServer.Response route(SoapMessage.HttpRequest request) {
        String path = request.path;
        int query = path.indexOf('?');
        if (query >= 0) {
            path = path.substring(0, query);
        }
        String method = request.method;

        if ("GET".equals(method) || "HEAD".equals(method)) {
            if (DlnaProtocol.DESCRIPTION_PATH.equals(path)) {
                return CastHttpServer.Response.xml(200,
                        DlnaDeviceXml.buildDescription(udn, deviceParams));
            }
            // 官方路径模式 /bilibili/<Svc>/<UDN裸hex>/scpd.xml（UDN 段须匹配本机）
            DlnaProtocol.ServicePath sp = DlnaProtocol.parseServicePath(path);
            if (sp != null && "scpd.xml".equals(sp.file)
                    && sp.udnBare.equals(DlnaProtocol.udnBare(udn))) {
                String scpd = scpdForFolder(sp.svcFolder);
                if (scpd != null) {
                    return CastHttpServer.Response.xml(200, scpd);
                }
            }
            return null; // 404
        }

        if ("POST".equals(method)) {
            DlnaProtocol.ServicePath sp = DlnaProtocol.parseServicePath(path);
            if (sp != null && sp.udnBare.equals(DlnaProtocol.udnBare(udn))) {
                if ("control.xml".equals(sp.file)) {
                    if (DlnaProtocol.SVC_FOLDER_AV_TRANSPORT.equals(sp.svcFolder)) {
                        return handleAvTransport(request);
                    }
                    if (DlnaProtocol.SVC_FOLDER_CONNECTION_MANAGER.equals(sp.svcFolder)) {
                        return handleConnectionManager(request);
                    }
                    if (DlnaProtocol.SVC_FOLDER_RENDERING_CONTROL.equals(sp.svcFolder)) {
                        return handleRenderingControl(request);
                    }
                    if (DlnaProtocol.SVC_FOLDER_NIRVANA_CONTROL.equals(sp.svcFolder)) {
                        return handleNirvanaControl(request);
                    }
                }
                if ("event.xml".equals(sp.file)) {
                    // DLNA 控制点兼容：部分栈（如 Android HttpURLConnection）不支持
                    // SUBSCRIBE/UNSUBSCRIBE 扩展方法，改用 POST + NT/SID 头操作 eventing
                    String nt = request.header("nt");
                    if (nt != null && nt.toLowerCase().contains("upnp:event")) {
                        return handleSubscribe(request);
                    }
                    String sid = request.header("sid");
                    if (sid != null) {
                        subscribers.remove(sid);
                        return CastHttpServer.Response.empty(200);
                    }
                }
            }
            return null; // 404
        }

        if ("SUBSCRIBE".equals(method)) {
            return handleSubscribe(request);
        }
        if ("UNSUBSCRIBE".equals(method)) {
            String sid = request.header("sid");
            if (sid != null) {
                subscribers.remove(sid);
            }
            return CastHttpServer.Response.empty(200);
        }

        return new CastHttpServer.Response(405, "text/plain; charset=\"utf-8\"",
                "Method Not Allowed".getBytes(UTF_8), null);
    }

    /** 服务目录短名 → SCPD XML；未知目录返回 null。 */
    private static String scpdForFolder(String svcFolder) {
        if (DlnaProtocol.SVC_FOLDER_AV_TRANSPORT.equals(svcFolder)) {
            return DlnaDeviceXml.buildAvTransportScpd();
        }
        if (DlnaProtocol.SVC_FOLDER_RENDERING_CONTROL.equals(svcFolder)) {
            return DlnaDeviceXml.buildRenderingControlScpd();
        }
        if (DlnaProtocol.SVC_FOLDER_CONNECTION_MANAGER.equals(svcFolder)) {
            return DlnaDeviceXml.buildConnectionManagerScpd();
        }
        if (DlnaProtocol.SVC_FOLDER_NIRVANA_CONTROL.equals(svcFolder)) {
            return DlnaDeviceXml.buildNirvanaControlScpd();
        }
        return null;
    }

    /**
     * NirvanaControl:3 控制面（私有服务，SCPD 见 DlnaDeviceXml.buildNirvanaControlScpd）。
     *
     * <p>仅 GetAppInfo 如实应答：本接收端不是 B 站官方应用——无 AppKey/Signature
     * （留空如实）、未接入 B 站账号体系（CurrentSignedIn=false）。其余 7 动作
     * （LoginWithCode 扫码登录 / PrepareForMirrorProjection 镜像 / SetDanmakuSwitch +
     * AppendDanmaku 弹幕推送 / GetPlayInfo + GetAccountInfo + SwitchQuality 云播放
     * 上下文）依赖 NvaLink 会话栈与 B 站账号，本实现不覆盖，回 UPnPError 501
     * 如实标注未实现——不假装处理（PROTOCOL_NOTES.md §3）。
     */
    private CastHttpServer.Response handleNirvanaControl(SoapMessage.HttpRequest request) {
        String body = request.body;
        String action = SoapMessage.actionNameOf(body);
        if (action == null) {
            return CastHttpServer.Response.xml(500,
                    SoapMessage.soapFault(SoapMessage.UpnpError.INVALID_ACTION,
                            "Invalid Action"));
        }
        if ("GetAppInfo".equals(action)) {
            return CastHttpServer.Response.xml(200, SoapMessage.soapResponse(
                    DlnaProtocol.NIRVANA_CONTROL_TYPE, "GetAppInfo",
                    SoapMessage.outArg("PackageName", getPackageName())
                            + SoapMessage.outArg("AppKey", "")
                            + SoapMessage.outArg("Signature", "")
                            + SoapMessage.outArg("CurrentSignedIn", "false")));
        }
        return CastHttpServer.Response.xml(501,
                SoapMessage.soapFault(SoapMessage.UpnpError.ACTION_FAILED,
                        "NirvanaControl action not implemented: " + action));
    }

    private CastHttpServer.Response handleSubscribe(SoapMessage.HttpRequest request) {
        String sid = request.header("sid");
        String callback = request.header("callback");
        if (sid == null || sid.isEmpty() || !subscribers.containsKey(sid)) {
            if (callback == null || callback.isEmpty()) {
                // 无 CALLBACK 且非续订 → 412 Precondition Failed（UPnP 事件惯例）
                return new CastHttpServer.Response(412, "text/plain; charset=\"utf-8\"",
                        "Precondition Failed".getBytes(UTF_8), null);
            }
            sid = "uuid:" + UUID.randomUUID();
        }
        subscribers.put(sid, callback);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("SID", sid);
        // UPnP 事件惯例：返回租期 ≤ 请求值（Second-N/Second-infinite 解析，
        // 上限 EVENT_LEASE_SECONDS；缺省/非法 → 上限）
        headers.put("TIMEOUT", "Second-"
                + parseLeaseSeconds(request.header("timeout")));
        return new CastHttpServer.Response(200, "text/xml; charset=\"utf-8\"",
                new byte[0], headers);
    }

    /** 解析 SUBSCRIBE TIMEOUT 头（Second-N / Second-infinite）；非法 → 默认上限。 */
    private static long parseLeaseSeconds(String timeoutHeader) {
        long lease = DlnaProtocol.EVENT_LEASE_SECONDS;
        if (timeoutHeader != null) {
            String t = timeoutHeader.trim();
            if (t.toLowerCase().startsWith("second-")) {
                String num = t.substring("second-".length()).trim();
                if (!"infinite".equalsIgnoreCase(num)) {
                    try {
                        long v = Long.parseLong(num);
                        if (v > 0) {
                            lease = Math.min(v, DlnaProtocol.EVENT_LEASE_SECONDS);
                        }
                    } catch (NumberFormatException ignored) {
                        // 非法数值 → 保持默认上限
                    }
                }
            }
        }
        return Math.max(1, Math.min(lease, DlnaProtocol.EVENT_LEASE_SECONDS));
    }

    // ---------------------------------------------------------------- AVTransport 命令

    private CastHttpServer.Response handleAvTransport(SoapMessage.HttpRequest request) {
        String body = request.body;
        String action = SoapMessage.actionNameOf(body);
        if (action == null) {
            return CastHttpServer.Response.xml(500,
                    SoapMessage.soapFault(SoapMessage.UpnpError.INVALID_ACTION,
                            "Invalid Action"));
        }
        // InstanceID 仅支持 0（单实例渲染器）；缺失/非法 → 402
        String instanceId = SoapMessage.trimmedArgOf(body, "InstanceID");
        if (!"0".equals(instanceId)) {
            return CastHttpServer.Response.xml(500,
                    SoapMessage.soapFault(SoapMessage.UpnpError.INVALID_ARGS,
                            "Invalid InstanceID"));
        }
        switch (action) {
            case "SetAVTransportURI":
                return avSetAVTransportURI(body);
            case "Play":
                return avPlay(body);
            case "Pause":
                return avPause();
            case "Stop":
                return avStop();
            case "Seek":
                return avSeek(body);
            case "GetPositionInfo":
                return avGetPositionInfo();
            case "GetTransportInfo":
                return avGetTransportInfo();
            case "GetMediaInfo":
                return avGetMediaInfo();
            case "GetTransportSettings":
                return CastHttpServer.Response.xml(200, SoapMessage.soapResponse(
                        DlnaProtocol.AV_TRANSPORT_TYPE, "GetTransportSettings",
                        SoapMessage.outArg("PlayMode", "NORMAL_0")
                                + SoapMessage.outArg("RecQualityMode", "NOT_IMPLEMENTED")));
            case "GetCurrentTransportActions":
                return CastHttpServer.Response.xml(200, SoapMessage.soapResponse(
                        DlnaProtocol.AV_TRANSPORT_TYPE, "GetCurrentTransportActions",
                        SoapMessage.outArg("Actions", "Play, Pause, Stop, Seek")));
            case "SetPlayMode":
                String newPlayMode = SoapMessage.trimmedArgOf(body, "NewPlayMode");
                if (newPlayMode == null || newPlayMode.isEmpty()) {
                    return CastHttpServer.Response.xml(500,
                            SoapMessage.soapFault(SoapMessage.UpnpError.INVALID_ARGS,
                                    "Missing NewPlayMode"));
                }
                return CastHttpServer.Response.xml(200, SoapMessage.soapResponse(
                        DlnaProtocol.AV_TRANSPORT_TYPE, "SetPlayMode", ""));
            default:
                return CastHttpServer.Response.xml(500,
                        SoapMessage.soapFault(SoapMessage.UpnpError.INVALID_ACTION,
                                "Invalid Action: " + action));
        }
    }

    private CastHttpServer.Response avSetAVTransportURI(String body) {
        String uri = SoapMessage.trimmedArgOf(body, "CurrentURI");
        String meta = SoapMessage.argOf(body, "CurrentURIMetaData");
        if (uri == null || uri.isEmpty()) {
            return CastHttpServer.Response.xml(500,
                    SoapMessage.soapFault(SoapMessage.UpnpError.INVALID_ARGS,
                            "Missing CurrentURI"));
        }
        // DIDL 元数据优先：部分控制点把真实流地址放 <res>（CurrentURI 仅为占位）
        String didlUrl = SoapMessage.didlFirstResUrlOf(meta);
        if (didlUrl == null && (uri.contains("<DIDL-Lite") || uri.startsWith("<?xml"))) {
            didlUrl = SoapMessage.didlFirstResUrlOf(uri); // CurrentURI 本身是 DIDL 的畸形用法
        }
        String effectiveUri = (didlUrl != null && !didlUrl.isEmpty()) ? didlUrl : uri;
        String title = SoapMessage.didlTitleOf(meta);
        if (title == null) {
            title = SoapMessage.didlTitleOf(uri.contains("<DIDL-Lite") ? uri : null);
        }
        if (title == null || title.isEmpty()) {
            title = DlnaProtocol.FRIENDLY_NAME; // 无元数据标题：设备名占位
        }
        synchronized (stateLock) {
            currentUri = effectiveUri;
            currentTitle = title;
            currentMetaData = (meta == null || meta.isEmpty())
                    ? DlnaProtocol.buildDidlLite(title, effectiveUri) : meta;
            transportState = DlnaProtocol.STATE_STOPPED;
            playSpeed = "1";
            positionMs = 0;
            durationMs = 0;
        }
        Log.i(TAG, "SetAVTransportURI: " + effectiveUri + " title=" + title);
        return CastHttpServer.Response.xml(200, SoapMessage.soapResponse(
                DlnaProtocol.AV_TRANSPORT_TYPE, "SetAVTransportURI", ""));
    }

    private CastHttpServer.Response avPlay(String body) {
        String speed = SoapMessage.trimmedArgOf(body, "Speed");
        if (speed != null && !speed.isEmpty()) {
            try {
                double v = Double.parseDouble(speed);
                if (v <= 0) {
                    throw new NumberFormatException("non-positive");
                }
            } catch (NumberFormatException e) {
                return CastHttpServer.Response.xml(500,
                        SoapMessage.soapFault(SoapMessage.UpnpError.INVALID_ARGS,
                                "Invalid Speed"));
            }
        } else {
            speed = "1";
        }
        String uri;
        synchronized (stateLock) {
            uri = currentUri;
            if (uri == null || uri.isEmpty()) {
                return CastHttpServer.Response.xml(500,
                        SoapMessage.soapFault(SoapMessage.UpnpError.NO_CONTENTS,
                                "No contents"));
            }
            playSpeed = speed;
            transportState = DlnaProtocol.STATE_PLAYING;
        }
        // DEF-1：Play 指令分流——
        // ① 控制器已 attach 且播放器当前内容 == 目标 URI：指令直达控制器，
        //   由 PlayerActivity 按播放器实况决定 resume（清用户暂停意图 +
        //   setPlayWhenReady(true)）还是 replay（IDLE/ENDED → 重新 prepare
        //   直链，从 0 起）。不走 startActivity 的原因：singleTop 复用下
        //   onNewIntent 对同 URL changed=false 早退，是 DEF-1 四变体全
        //   no-op 的根因。
        // ② 无控制器，或 Set 已换新直链（castCurrentUri != 目标 URI）：
        //   必须走 Intent 投递——新 URL 只能经 onNewIntent 判变（changed=true）
        //   切进播放器；直达路径会令「Set 新 URL + Play」继续播旧内容。
        CastPlaybackBridge.Controller controller = CastPlaybackBridge.get().getController();
        if (controller != null && uri.equals(controller.castCurrentUri())) {
            controller.castPlay();
        } else {
            launchPlayer(uri, currentTitleSnapshot());
            scheduleLaunchWatchdog(uri);
        }
        return CastHttpServer.Response.xml(200, SoapMessage.soapResponse(
                DlnaProtocol.AV_TRANSPORT_TYPE, "Play", ""));
    }

    /**
     * DEF-2：排定拉起看门狗。{@code uri} 仍为当前内容、状态仍停在乐观的
     * PLAYING 且控制器始终未 attach（后台拉起被平台拦截的典型特征）时，
     * 把 transportState 降级为 STOPPED 并记日志。控制器如期 attach、或
     * 期间已有 Stop/Set/新 Play（状态或 URI 已变）→ 看门狗空转，不误伤。
     */
    private void scheduleLaunchWatchdog(String uri) {
        // 局部捕获（reviewer-27 非阻塞①，与 SSDP 延迟应答分支同模式）：scheduler
        // 为 volatile 字段，onDestroy 的 stopScheduler 会 shutdownNow 后置
        // null——判空通过与 schedule 调用之间 check-then-act 竞态：并发置
        // null → NPE，或已关停 → RE；两者均不被服务内覆盖，会击穿到
        // CastHttpServer 被 RuntimeException 捕获 → 500（仅本次 Play 请求
        // 失败）。入口一次性捕获到 final 局部，之后统一用局部变量判空调
        // 用；RE/ISE catch 兜底：丢弃本次看门狗（仅 debug 日志），不影响
        // 已投递的 Play。
        final ScheduledExecutorService sched = scheduler;
        if (sched == null) {
            return;
        }
        ScheduledFuture<?> previous = launchWatchdog;
        if (previous != null) {
            previous.cancel(false);
        }
        try {
            launchWatchdog = sched.schedule(() -> {
                synchronized (stateLock) {
                    if (uri.equals(currentUri)
                            && DlnaProtocol.STATE_PLAYING.equals(transportState)
                            && CastPlaybackBridge.get().getController() == null) {
                        Log.w(TAG, "cast launch watchdog: controller not attached within "
                                + LAUNCH_ATTACH_TIMEOUT_MS + "ms (background activity launch "
                                + "likely blocked by platform); demoting PLAYING -> STOPPED");
                        transportState = DlnaProtocol.STATE_STOPPED;
                    }
                }
            }, LAUNCH_ATTACH_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException | IllegalStateException e) {
            Log.d(TAG, "cast launch watchdog dropped: scheduler rejected schedule ("
                    + e.getClass().getSimpleName() + ")");
        }
    }

    private CastHttpServer.Response avPause() {
        CastPlaybackBridge.Controller controller = CastPlaybackBridge.get().getController();
        synchronized (stateLock) {
            if (currentUri == null || currentUri.isEmpty()) {
                return CastHttpServer.Response.xml(500,
                        SoapMessage.soapFault(SoapMessage.UpnpError.NO_CONTENTS,
                                "No contents"));
            }
            if (controller == null) {
                return CastHttpServer.Response.xml(500,
                        SoapMessage.soapFault(SoapMessage.UpnpError.TRANSITION_NOT_AVAILABLE,
                                "Player not attached"));
            }
            transportState = DlnaProtocol.STATE_PAUSED_PLAYBACK;
        }
        controller.castPause();
        return CastHttpServer.Response.xml(200, SoapMessage.soapResponse(
                DlnaProtocol.AV_TRANSPORT_TYPE, "Pause", ""));
    }

    private CastHttpServer.Response avStop() {
        CastPlaybackBridge.Controller controller = CastPlaybackBridge.get().getController();
        synchronized (stateLock) {
            if (currentUri == null || currentUri.isEmpty()) {
                return CastHttpServer.Response.xml(500,
                        SoapMessage.soapFault(SoapMessage.UpnpError.NO_CONTENTS,
                                "No contents"));
            }
            if (controller == null) {
                return CastHttpServer.Response.xml(500,
                        SoapMessage.soapFault(SoapMessage.UpnpError.TRANSITION_NOT_AVAILABLE,
                                "Player not attached"));
            }
            transportState = DlnaProtocol.STATE_STOPPED;
            positionMs = 0;
        }
        controller.castStop();
        return CastHttpServer.Response.xml(200, SoapMessage.soapResponse(
                DlnaProtocol.AV_TRANSPORT_TYPE, "Stop", ""));
    }

    private CastHttpServer.Response avSeek(String body) {
        String unit = SoapMessage.trimmedArgOf(body, "Unit");
        if (unit == null || unit.isEmpty()) {
            return CastHttpServer.Response.xml(500,
                    SoapMessage.soapFault(SoapMessage.UpnpError.INVALID_ARGS,
                            "Missing Unit"));
        }
        if (!"REL_TIME".equals(unit) && !"ABS_TIME".equals(unit)) {
            return CastHttpServer.Response.xml(500,
                    SoapMessage.soapFault(SoapMessage.UpnpError.INVALID_ARGS,
                            "Invalid Unit: " + unit));
        }
        String target = SoapMessage.trimmedArgOf(body, "Target");
        long targetMs = DlnaProtocol.parseHmsToMillis(target);
        if (targetMs < 0) {
            return CastHttpServer.Response.xml(500,
                    SoapMessage.soapFault(SoapMessage.UpnpError.INVALID_ARGS,
                            "Invalid Target time: " + target));
        }
        CastPlaybackBridge.Controller controller = CastPlaybackBridge.get().getController();
        synchronized (stateLock) {
            if (currentUri == null || currentUri.isEmpty()) {
                return CastHttpServer.Response.xml(500,
                        SoapMessage.soapFault(SoapMessage.UpnpError.NO_CONTENTS,
                                "No contents"));
            }
            if (controller == null) {
                return CastHttpServer.Response.xml(500,
                        SoapMessage.soapFault(SoapMessage.UpnpError.TRANSITION_NOT_AVAILABLE,
                                "Player not attached"));
            }
            // STOPPED 下 Seek 亦宽容接受（先 Seek 后 Play 的控制点流程），快照即时更新
            positionMs = targetMs;
        }
        controller.castSeek(targetMs);
        return CastHttpServer.Response.xml(200, SoapMessage.soapResponse(
                DlnaProtocol.AV_TRANSPORT_TYPE, "Seek", ""));
    }

    private CastHttpServer.Response avGetPositionInfo() {
        String uri;
        String meta;
        String title;
        long pos;
        long dur;
        synchronized (stateLock) {
            uri = currentUri;
            meta = currentMetaData;
            title = currentTitle;
            pos = positionMs;
            dur = durationMs;
        }
        boolean hasContent = uri != null && !uri.isEmpty();
        String trackMetaData = "";
        String trackUri = "";
        if (hasContent) {
            trackMetaData = (meta != null && !meta.isEmpty())
                    ? meta : DlnaProtocol.buildDidlLite(title, uri);
            trackUri = uri;
        }
        String inner = SoapMessage.outArg("Track", hasContent ? "1" : "0")
                + SoapMessage.rawOutArg("TrackDuration",
                        DlnaProtocol.formatMillisToHms(hasContent ? dur : 0))
                + SoapMessage.rawOutArg("TrackMetaData", trackMetaData)
                + SoapMessage.outArg("TrackURI", trackUri)
                + SoapMessage.rawOutArg("RelTime",
                        DlnaProtocol.formatMillisToHms(hasContent ? pos : 0))
                + SoapMessage.rawOutArg("AbsTime",
                        DlnaProtocol.formatMillisToHms(hasContent ? pos : 0))
                + SoapMessage.outArg("RelCount", "2147483647")
                + SoapMessage.outArg("AbsCount", "2147483647");
        return CastHttpServer.Response.xml(200, SoapMessage.soapResponse(
                DlnaProtocol.AV_TRANSPORT_TYPE, "GetPositionInfo", inner));
    }

    private CastHttpServer.Response avGetTransportInfo() {
        String state;
        String speed;
        synchronized (stateLock) {
            state = transportState;
            speed = playSpeed;
        }
        // 官方出参命名（CurrentTransportState/CurrentTransportStatus/CurrentSpeed，
        // smali bl/g.smali 实证）；TransportStatus 与 TransportState 同词汇表
        String inner = SoapMessage.outArg("CurrentTransportState", state)
                + SoapMessage.outArg("CurrentTransportStatus", state)
                + SoapMessage.outArg("CurrentSpeed", speed);
        return CastHttpServer.Response.xml(200, SoapMessage.soapResponse(
                DlnaProtocol.AV_TRANSPORT_TYPE, "GetTransportInfo", inner));
    }

    private CastHttpServer.Response avGetMediaInfo() {
        String uri;
        String meta;
        String title;
        long dur;
        synchronized (stateLock) {
            uri = currentUri;
            meta = currentMetaData;
            title = currentTitle;
            dur = durationMs;
        }
        boolean hasContent = uri != null && !uri.isEmpty();
        String currentMetaDataOut = "";
        if (hasContent) {
            currentMetaDataOut = (meta != null && !meta.isEmpty())
                    ? meta : DlnaProtocol.buildDidlLite(title, uri);
        }
        // 官方出参命名（MediaDuration 而非标准 Duration，bl/g.smali 实证）；
        // 时间字段统一 HH:MM:SS（DLNA 惯例）；录制类字段本设备无此能力
        String inner = SoapMessage.outArg("NrTracks", hasContent ? "1" : "0")
                + SoapMessage.rawOutArg("MediaDuration",
                        DlnaProtocol.formatMillisToHms(hasContent ? dur : 0))
                + SoapMessage.outArg("CurrentURI", hasContent ? uri : "")
                + SoapMessage.rawOutArg("CurrentURIMetaData", currentMetaDataOut)
                + SoapMessage.outArg("NextURI", "")
                + SoapMessage.outArg("NextURIMetaData", "")
                + SoapMessage.outArg("PlayMedium", "hnl")
                + SoapMessage.outArg("RecordMedium", "NOT_IMPLEMENTED")
                + SoapMessage.outArg("WriteStatus", "NOT_WRITABLE");
        return CastHttpServer.Response.xml(200, SoapMessage.soapResponse(
                DlnaProtocol.AV_TRANSPORT_TYPE, "GetMediaInfo", inner));
    }

    // ---------------------------------------------------------------- ConnectionManager / RenderingControl

    private CastHttpServer.Response handleConnectionManager(SoapMessage.HttpRequest request) {
        String action = SoapMessage.actionNameOf(request.body);
        if (action == null) {
            return CastHttpServer.Response.xml(500,
                    SoapMessage.soapFault(SoapMessage.UpnpError.INVALID_ACTION,
                            "Invalid Action"));
        }
        switch (action) {
            case "GetProtocolInfo": {
                String sink = "http-get:*:video/mp4:*,http-get:*:application/x-mpegURL:*,"
                        + "http-get:*:video/x-flv:*,http-get:*:video/mp2t:*,"
                        + "http-get:*:video/x-matroska:*,http-get:*:video/quicktime:*,"
                        + "http-get:*:audio/mpeg:*,http-get:*:audio/mp4:*,"
                        + "http-get:*:image/jpeg:*,http-get:*:image/png:*";
                String inner = SoapMessage.outArg("Source", "")
                        + SoapMessage.outArg("Sink", sink);
                return CastHttpServer.Response.xml(200, SoapMessage.soapResponse(
                        DlnaProtocol.CONNECTION_MANAGER_TYPE, "GetProtocolInfo", inner));
            }
            case "GetCurrentConnectionIDs":
                return CastHttpServer.Response.xml(200, SoapMessage.soapResponse(
                        DlnaProtocol.CONNECTION_MANAGER_TYPE, "GetCurrentConnectionIDs",
                        SoapMessage.outArg("CurrentConnectionIDs", "0")));
            default:
                return CastHttpServer.Response.xml(500,
                        SoapMessage.soapFault(SoapMessage.UpnpError.INVALID_ACTION,
                                "Invalid Action: " + action));
        }
    }

    private CastHttpServer.Response handleRenderingControl(SoapMessage.HttpRequest request) {
        String action = SoapMessage.actionNameOf(request.body);
        if (action == null) {
            return CastHttpServer.Response.xml(500,
                    SoapMessage.soapFault(SoapMessage.UpnpError.INVALID_ACTION,
                            "Invalid Action"));
        }
        AudioManager audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (audio == null) {
            return CastHttpServer.Response.xml(500,
                    SoapMessage.soapFault(SoapMessage.UpnpError.TRANSITION_NOT_AVAILABLE,
                            "Audio unavailable"));
        }
        switch (action) {
            case "GetVolume": {
                int max = Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
                int volume = (int) Math.round(
                        audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100.0 / max);
                return CastHttpServer.Response.xml(200, SoapMessage.soapResponse(
                        DlnaProtocol.RENDERING_CONTROL_TYPE, "GetVolume",
                        SoapMessage.outArg("CurrentVolume", String.valueOf(volume))));
            }
            case "SetVolume": {
                String desired = SoapMessage.trimmedArgOf(request.body, "DesiredVolume");
                int target;
                try {
                    target = Integer.parseInt(desired);
                } catch (RuntimeException e) {
                    return CastHttpServer.Response.xml(500,
                            SoapMessage.soapFault(SoapMessage.UpnpError.INVALID_ARGS,
                                    "Invalid DesiredVolume"));
                }
                if (target < 0 || target > 100) {
                    return CastHttpServer.Response.xml(500,
                            SoapMessage.soapFault(SoapMessage.UpnpError.INVALID_ARGS,
                                    "DesiredVolume out of range"));
                }
                int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                int level = (int) Math.round(max * target / 100.0);
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, level, 0);
                return CastHttpServer.Response.xml(200, SoapMessage.soapResponse(
                        DlnaProtocol.RENDERING_CONTROL_TYPE, "SetVolume", ""));
            }
            case "GetMute": {
                boolean muted = isMuted(audio);
                return CastHttpServer.Response.xml(200, SoapMessage.soapResponse(
                        DlnaProtocol.RENDERING_CONTROL_TYPE, "GetMute",
                        SoapMessage.outArg("CurrentMute", muted ? "1" : "0")));
            }
            case "SetMute": {
                String desired = SoapMessage.trimmedArgOf(request.body, "DesiredMute");
                boolean mute;
                if ("1".equals(desired) || "true".equalsIgnoreCase(desired)) {
                    mute = true;
                } else if ("0".equals(desired) || "false".equalsIgnoreCase(desired)) {
                    mute = false;
                } else {
                    return CastHttpServer.Response.xml(500,
                            SoapMessage.soapFault(SoapMessage.UpnpError.INVALID_ARGS,
                                    "Invalid DesiredMute"));
                }
                setMuted(audio, mute);
                return CastHttpServer.Response.xml(200, SoapMessage.soapResponse(
                        DlnaProtocol.RENDERING_CONTROL_TYPE, "SetMute", ""));
            }
            default:
                return CastHttpServer.Response.xml(500,
                        SoapMessage.soapFault(SoapMessage.UpnpError.INVALID_ACTION,
                                "Invalid Action: " + action));
        }
    }

    private static boolean isMuted(AudioManager audio) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return audio.isStreamMute(AudioManager.STREAM_MUSIC);
        }
        // API < 28：无声即视为静音（近似）
        return audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0;
    }

    private static void setMuted(AudioManager audio, boolean mute) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                    mute ? AudioManager.ADJUST_MUTE : AudioManager.ADJUST_UNMUTE, 0);
        } else {
            // API < 28 无静音 API：退化为音量 0（取消静音无法恢复原音量，已知限制）
            if (mute) {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);
            }
        }
    }

    // ---------------------------------------------------------------- 播放器拉起

    private String currentTitleSnapshot() {
        synchronized (stateLock) {
            return currentTitle;
        }
    }

    /**
     * 拉起 PlayerActivity 直链播放。注意：应用完全退后台时受 Android 10+
     * 后台 Activity 启动限制（targetSdk 34）——部分设备/ROM 会拦截并仅打日志；
     * 前台有界面时不受影响。手机控制点通常先发 SetAVTransportURI 再 Play，
     * 此时应用多在前台或近期前台，实测口径见交付报告。
     */
    private void launchPlayer(String url, String title) {
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra(PlayerActivity.EXTRA_PLAY_URL, url);
        intent.putExtra(PlayerActivity.EXTRA_PLAY_TITLE,
                title == null ? "" : title);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(intent);
            Log.i(TAG, "PlayerActivity launched for cast url");
        } catch (RuntimeException e) {
            Log.e(TAG, "launch PlayerActivity failed (background activity launch "
                    + "restriction?)", e);
        }
    }
}
