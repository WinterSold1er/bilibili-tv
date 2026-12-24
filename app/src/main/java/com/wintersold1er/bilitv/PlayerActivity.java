package com.wintersold1er.bilitv;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;

import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlaybackException;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.RenderersFactory;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.source.MergingMediaSource;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.ui.PlayerView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.wintersold1er.bilitv.cast.BiliHeaderHttpDataSourceFactory;
import com.wintersold1er.bilitv.cast.CastPlaybackBridge;
import com.wintersold1er.bilitv.cast.DlnaProtocol;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.json.JSONObject;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 播放页：view 接口拿 cid → playurl 取流 → ExoPlayer 播放。
 * - 清晰度路由：≤720P 走 durl（fnval=1，MP4 混流）；大会员 1080P/1080P+/4K
 *   走 DASH（fnval=4048，音视频分离，MergingMediaSource 合并）；
 *   DASH 失败自动回退 durl 720P 并提示；非大会员选高清晰度钳回 720P 并提示；
 * - fix-4003 解码失败自动降级：视频渲染器解码族错误（4001-4005，典型如厂商硬解
 *   4K HEVC 中途 error）与泄漏为 1004 的解码器运行时失败不再死在错误页——同档换
 *   编码 → 降清晰度档 → durl/PGC 720。按渲染器类型分流（isVideoRendererError；
 *   1004 丢失 rendererFormat，由 isLeakedDecoderRuntimeError 正向识别视频渲染器
 *   栈帧）：音频解码错误降视频码率无益，落错误页而非降档阶梯；编码族未知时不入
 *   黑名单、直接降档（防黑名单静默失效）。预算语义=「一次失败事件一次消耗」
 *   （失败入口计数，级联修复链不重复计数），{@link #MAX_DECODER_FALLBACK_ACTIONS}
 *   上界防循环；会话状态由 {@link DecoderFallbackSession} 承载，全部新播放意图
 *   入口（startPlaybackFlow/restartPlayback/enterPlayback/switchToSeason）复位。
 *   软解兜底仅在设备明确无该编码族硬解、且平台存在该族软解组件（scanSwVideoCaps
 *   实证）、且该族未入黑名单（入黑名单=该族运行时已翻车，重prepare同族是无效
 *   循环）时成立——硬解存在但运行时不稳定、该族运行时已失败、或该族无任何解码
 *   组件时降档/错误页，不假装软解（禁止文案撒谎）。
 *   media3 的 setEnableDecoderFallback 只覆盖解码器"初始化"失败，运行时解码失败
 *   不触发（media3 1.3.1 MediaCodecRenderer.java:841-852 直接抛
 *   ERROR_CODE_DECODING_FAILED），故降级决策在应用层基于失败反馈做；
 * - 会员专享（pgc ep_id）：/pgc/player/web/playurl；-403/-404 或 is_preview=1
 *   显示“该内容需要大会员”并可跳登录页；
 * - HttpDataSource 头注入双模式（cast.BiliHeaderHttpDataSourceFactory，fix-pgc-cdn）：
 *   播放链路（本应用 playurl 响应）无条件注入 UA/Referer（B 站 CDN 与合作 CDN
 *   均需浏览器头，无头 403；Cookie 仅 B 站域注入）；投屏直链入口
 *   （EXTRA_PLAY_URL）按目标域条件注入（非 B 站域清头，防凭据/错误 Referer 外发）；
 * - DLNA 投屏接收（「云视听小电视」）：DlnaCastService 推直链 → 本 Activity
 *   startDirectUrlFlow 起播 + CastPlaybackBridge 供控制点查询/指令；
 * - 控件极简：标题、实际清晰度、进度时间（1s 刷新）、加载 spinner、错误 + 重试；
 * - D-pad：OK 播放/暂停，左右 ±10s，BACK 返回并释放；
 * - 音频焦点：前台持有 GAIN 焦点，失去焦点暂停、获得时恢复（仅当之前是播放态）；
 *   进入后台（HOME/锁屏）暂停播放并释放焦点，回前台不自动续播；
 * - onDestroy 释放 ExoPlayer 与音频焦点，避免泄漏/后台出声/重复释放。
 */
public class PlayerActivity extends ScaledActivityBase {

    public static final String EXTRA_BVID = "bvid";
    public static final String EXTRA_TITLE = "title";
    /** 会员专享内容（番剧/课程等）：传 ep_id 走 pgc 播放接口。 */
    public static final String EXTRA_EP_ID = "ep_id";
    /** PGC 季编号（可选）：fetchPgcSeasonDetail 拉剧集列表填选集面板；缺失=面板空态。 */
    public static final String EXTRA_SEASON_ID = "season_id";
    /** “去登录”跳 LoginActivity 的请求码（与 MainActivity 的 0x1001 区分）。 */
    private static final int REQ_LOGIN = 0x1002;
    /** 903 问题反馈跳 HelpFeedbackActivity 的请求码：官方 MoreMenuData$b.V()
     *  BLRouter /faq requestCode 0x3040 同源；onActivityResult 仅处理 REQ_LOGIN，
     *  其余码（含本码）直接返回——返回后不重建播放器、不自动续播。 */
    private static final int REQ_FEEDBACK = 0x3040;

    // ---------------------------------------------------------------- 播放增强 extras/常量

    /** 内容类型："video"（默认）/"live"/"pgc"。 */
    public static final String EXTRA_TYPE = "type";
    /** 直播房间号：dev-ui 契约用 live_room_id；兼容 room_id 与 type=live。 */
    public static final String EXTRA_LIVE_ROOM_ID = "live_room_id";
    /** 直播卡片 live_ext.chat_title（官方 AutoPlayCard.live_ext → LiveExt，
     *  SearchActivity 搜索直播卡透传；缺省=本地保底「聊天」）。Room/get_info 无此字段。 */
    public static final String EXTRA_LIVE_CHAT_TITLE = "live_chat_title";
    /** 直播卡片 live_ext.popularity_text（官方 LiveExt.getPopularityText()；
     *  缺省=formatOnlineCount + 「人气」本地模板）。Room/get_info 无此字段。 */
    public static final String EXTRA_LIVE_POPULARITY_TEXT = "live_popularity_text";
    public static final String EXTRA_ROOM_ID = "room_id";
    /** 视频 aid（可选；未提供时从 bvid 经 view 接口解析，弹幕/评论需要）。 */
    public static final String EXTRA_AID = "aid";
    /** 视频 cid（可选；播放流程仍以 fetchView 结果为准）。 */
    public static final String EXTRA_CID = "cid";

    // ---------------------------------------------------------------- DLNA 投屏直链入口

    /**
     * 投屏直链播放 URL（DlnaCastService 收到控制点 SetAVTransportURI+Play 后
     * 拉起本 Activity 时注入）：非空即进入直链模式（startDirectUrlFlow），
     * 不走 bvid/pgc/live 流程。
     */
    public static final String EXTRA_PLAY_URL = "play_url";
    /** 直链模式标题（控制点 DIDL 标题或设备名占位；标题栏显示）。 */
    public static final String EXTRA_PLAY_TITLE = "play_title";

    private static final String TYPE_LIVE = "live";
    /** MENU 长按阈值（ms）：短按=弹幕开关，长按=底部控制条。 */
    private static final long MENU_LONG_PRESS_MS = 500L;
    /** 顶/底叠层无操作淡出延迟（ms）。 */
    private static final long OVERLAY_HIDE_DELAY_MS = 3_000L;
    /** fix-overlay-auto-hide：控制条自动隐藏延迟（ms）——显示后 3s 无按键活动自动收起（官方 GM-040 对齐）。 */
    private static final long MENU_AUTO_HIDE_DELAY_MS = 3_000L;
    /** 弹幕加载段数上限：seg.so 每段 6 分钟，20 段覆盖前 2 小时（安全上限）。 */
    private static final int DANMAKU_MAX_SEGMENTS = 20;
    /** seg.so 单段覆盖时长（秒）：段数按视频时长计算，避免越界段请求。 */
    private static final long DANMAKU_SEG_SEC = 360L;

    /**
     * long extra 读取：一次取原始值按类型分派，不走类型化 getter。
     * 背景（fix-aid-and-uploader 顺带项）：AOSP BaseBundle 的类型化 getter
     * （getLongExtra/getStringExtra 等）在「键存在但值类型不符」时抛
     * ClassCastException 并打 W 级 typeWarning（"Key X expected Long but value
     * was a java.lang.String..."，API 34 源码核实）；旧实现 getLongExtra →
     * getStringExtra 回退链在 shell 测试路径（`am start --ei` 只支持 int32，
     * 64 位 aid/cid 用 --es 传字符串）必中该告警（onNewIntent 一次切换即触发
     * 6 处读取）。改为 Bundle.get 原始值分派后零告警，语义不变且更稳：数值
     * （Long/Integer 等）→ longValue；数字串 → 解析；其余 → 0。
     */
    private static long longExtra(@Nullable Intent intent, String key) {
        if (intent == null) {
            return 0L;
        }
        Bundle extras = intent.getExtras();
        Object v = extras == null ? null : extras.get(key);
        if (v instanceof Number) {
            return ((Number) v).longValue();
        }
        if (v instanceof String) {
            try {
                return Long.parseLong(((String) v).trim());
            } catch (NumberFormatException ignored) {
                // 非法数字串按未提供处理
            }
        }
        return 0L;
    }

    private static final String TAG = "BiliTV.Player";
    private static final long SEEK_STEP_MS = 10_000L;
    /**
     * G-08 / TRI-22：官方 double_back_exit_play 二次返回窗口。decoded 证据：
     * {@code smali_classes6/bl/t91.smali:2450}（ExitToastService.onBackPressed）
     * 二次 BACK 判定 {@code |now - i| < 0x1388}（= 5000ms），toast 自动消失亦
     * {@code 0x1388}（:2291）；app 沿用既有「窗口内二按直接 finish」语义（官方为
     * 收 toast 后继续退出流程，语义差异登记在案），仅对齐窗口时长 5000ms。
     * 边界：{@code now - last <= 5000} 退出（含恰好 5000ms），&gt; 5000ms 只提示并重置。
     */
    static final long EXIT_BACK_HINT_WINDOW_MS = 5_000L;

    // ---------------------------------------------------------------- 断点续播（fix-resume-playback）

    /**
     * 续播阈值（秒）：已看 &lt;5s 视为未看（不续播，从头播）。用户误触/秒退不应
     * 产生「续播点」——下次进入从头播才是正确语义。
     */
    static final long RESUME_MIN_PROGRESS_SEC = 5L;
    /**
     * 续播 seek 尾部保护（ms）：续播点距结尾不足 10s 时不 seek（从头播，需求口径）——
     * 避免落在 ENDED 边界反复触底/重播循环，也让 seek 始终有足额可播段。
     */
    static final long RESUME_TAIL_GUARD_MS = 10_000L;
    /** resolveResumeSeekMs 哨兵返回值：本轮不 seek（&lt;0 均视为 skip）。 */
    static final long RESUME_SEEK_SKIP = -1L;
    /**
     * fix-resume-retry：续播 seek 时长未知的重试上限。「时长未知」评估达到该次数后
     * 放弃本轮续播（消费 resumeSeekApplied）。依据：DASH/MergingMediaSource 首个
     * READY 的 duration 常为 C.TIME_UNSET，但 view 接口时长/后续 READY 数秒内即就绪；
     * 3 次评估（约 3s，READY + 1Hz tick）仍未知属异常场景——放弃优于迟到 seek
     * 把已前进的进度拽回（见 {@link #applyResumeSeekIfNeeded()}）。
     */
    static final int RESUME_SEEK_MAX_ATTEMPTS = 3;
    /**
     * fix-resume-server-history：服务端观看历史周期上报间隔（ms）——对齐官方客户端
     * 约 30s 一次的上报节流节奏（api-probe 实测 /x/v2/history/report 无服务端强限流，
     * 但高频上报无意义且浪费请求/风控额度）。暂停（onPause）/退出（onDestroy）补报
     * 与切集/换内容后的重拉不受本周期约束（fire-and-forget，失败仅日志）。
     */
    private static final long HISTORY_REPORT_INTERVAL_MS = 30_000L;

    /**
     * 续播目标位置（ms，&lt;=0 = 无续播）。进入播放页（onCreate）/换内容（onNewIntent）
     * 经 {@link #computeResumePosition} 一次性判定：Intent extra "play_progress_sec"
     * （MainActivity.playHistoryItem 预留契约）优先，缺失/<=0 回退本地历史
     * {@link LocalHistoryStore#find} 的 progress；仅 >=5s 才置位。直播/试看/PGC 不续播。
     */
    private long resumePositionMs;
    /**
     * 续播 seek 是否已消费（一次进入播放页只 seek 一次）。消费（seek 成功或按边界规则
     * 放弃）后置位；之后停滞自愈重取/中途切清晰度/缓冲恢复再触发的 READY 一律不再
     * seek（此时用户已在续播点附近或已手动操作，重复 seek 会跳回旧位置）。仅 onNewIntent
     * 换内容时复位（新一轮播放）。详见 {@link #applyResumeSeekIfNeeded()} 注释。
     * <p>fix-resume-retry 例外：时长未知（三级取值后仍无效）不再消费本标志——由
     * {@link #resumeSeekAttempts} 计数重试，达 {@link #RESUME_SEEK_MAX_ATTEMPTS} 才放弃。
     */
    private boolean resumeSeekApplied;
    /**
     * fix-resume-retry：本轮「时长未知」评估计数（重试计数器）。DASH/MergingMediaSource
     * 首个 READY 常 duration=C.TIME_UNSET——此时若消费 resumeSeekApplied，即使随后
     * duration 就绪也永不 seek，即真机间歇性「续播失败从头播」的根因。时长未知时
     * 不消费标志，由 updateProgress 的 1Hz tick 重试；计数达
     * {@link #RESUME_SEEK_MAX_ATTEMPTS} 放弃本轮。computeResumePosition 复位
     * （换内容=新一轮）。
     */
    private int resumeSeekAttempts;
    /**
     * fix-resume-armed（真机根因 D，reviewer-4 D1 主闸门）：真实源 prepare() 是否已
     * 下发。封面预览页阶段 player 是空 timeline（STATE_IDLE）——media3 1.3.1 的
     * seekTo 只写 maskingWindowPositionMs，随后 setMediaSource(resetPosition=true)
     * 会把它重置为 0：预览期的 seek 被静默丢弃，但旧逻辑仍消费
     * resumeSeekApplied/resumePositionMs → enterPlayback 真正 prepare 后位置从 0
     * 开始、标志已消费不再 seek（真机实证：两次 launch 均 SEEKED
     * target=12000/48000 state=1(IDLE)，随后真正起播位置 0）。
     * prepareDash/prepareSource 的 prepare() 后置 true；computeResumePosition 复位
     * （换内容=新一轮，同时覆盖 onNewIntent 旧播放器残留窗口路径）。
     */
    private boolean resumeSeekArmed;
    /** 续播点来源：true=Intent extra（历史卡续播契约）/false=本地历史回退。仅日志用。 */
    private boolean resumeFromIntent;
    /**
     * fix-resume-multi-p（D1/D5）：入口 Intent EXTRA_CID 所指的分 P cid（待定目标
     * cid；<=0=未传/未知）。多 P 视频 view 接口 data.cid 是 P1 的 cid，入口进度未必
     * 属于 P1——view 返回后在 startPlaybackFlow 回调校验：目标 cid 在 pages 中 →
     * 切到对应分 P（选集定位与续播点对齐，服务端历史拉取/本地上报均按该 cid）；
     * 不在 pages（分 P 已删/重传换 cid）→ 清续播点（不跨 P seek 到错误位置）。
     * fix-resume-multi-p（D5）：computeResumePosition 无条件记录（不再绑定
     * extra 进度源）——历史页卡（HistFavBase.playHistory）只传 EXTRA_CID 不传进度
     * extra，本地回退路径同样需要归属校验。computeResumePosition 按内容置位/复位；
     * view 回调消费（清零），每内容只应用一次（retry/重拉幂等）。
     */
    private long resumeTargetCid;
    /**
     * fix-resume-multi-p（D6）：本地回退续播点的归属分 P cid——LocalHistoryStore.find
     * 在 cid<=0 或无精确匹配时回退「同 bvid 最新条」，返回条目的 cid 未必属于当前
     * 分 P（如看 P3 后从搜索/收藏/首页打开同视频，只传 bvid）。computeResumePosition
     * 本地回退分支记录条目 cid（0=非本地回退/无条目，不校验）；view 回调 D1 三分支
     * 确定 currentCid 后，归属 cid != 当前分 P → 清续播点（不跨 P seek）。
     */
    private long resumeLocalCid;

    /**
     * fix-resume-server-history：服务端历史同步代际——换内容（onNewIntent）与切集
     * （switchToEpisode，cid 变更）时自增；旧内容/旧集的在途与晚到历史响应按代际
     * 校验整体丢弃（与 playUrlGen/interactRefreshGen 同思路）。
     */
    private long historySyncGen;
    /**
     * fix-resume-server-history：已发起服务端历史拉取的代际——保证每代至多发起一次
     * fetch（同一会话内 preview/retry/重选档多次经 fetchView 回调不重复请求）。
     * 换内容/切集自增 historySyncGen 后复位 -1 重新放行；登录成功（onActivityResult）
     * 复位 -1 补拉（登录前的拉取被登录闸门拦截必然失败）。
     */
    private long historyFetchIssuedGen = -1;
    /**
     * fix-resume-server-history：最近一次已上报的服务端进度秒数（上报去重）——同一
     * 秒数不重复上报（暂停期间位置冻结的周期 tick 去重命中；同秒失败不重试，位置
     * 前进后自然按新秒数上报）。换内容/切集复位 0（新内容独立去重）。
     */
    private long lastReportedHistorySec;

    private PlayerView playerView;
    /**
     * impl-4k-surface-view：4K SurfaceView 直出模式标志（onCreate 起播前一次性决策，
     * 见 {@link #applySurfaceViewFor4K()}）。true 时 playerView 指向画布外挂载的
     * SurfaceView 形态 PlayerView，画布内 texture_view 原实例置 GONE 作回退路径。
     */
    private boolean surfaceViewMode4K;
    // impl-4k-surface-view：SurfaceView 模式「enter/exit」一对——启用时记录的三层
    // 不透明背景原值（root_player / ScaledLayout / 窗口 decor），退出（异常回退或
    // onDestroy）时经 {@link #restoreSurfaceViewBackgrounds()} 还原。机制依据见
    // applySurfaceViewFor4K 注释：三层黑底在打洞失效的 ROM 上会遮住视频层。
    @Nullable
    private Drawable rootPlayerBgOriginal;
    @Nullable
    private Drawable scaledLayoutBgOriginal;
    @Nullable
    private Drawable windowBgOriginal;
    private ExoPlayer player;
    // fix-pgc-cdn：具体工厂类型（原 HttpDataSource.Factory 接口无法触达
    // setTrustedPlayback 模式切换）；工厂实现该接口，媒体源接线不变。
    private BiliHeaderHttpDataSourceFactory dataSourceFactory;
    private TextView titleView;
    private View centerState;
    private ProgressBar playerProgress;
    private TextView stateText;
    private Button retryButton;
    private Button vipLoginButton;

    // ---------------------------------------------------------------- 播放增强控件

    private DanmakuView danmakuView;
    private CommentPanel commentPanel;
    /**
     * fix-modal-focus-returns：评论面板从菜单打开时记录的来源焦点与「从菜单打开」标志
     * （hideMenu() 清焦点之前取值，同 optionPanelReturnFocus/shareReturnFocus 口径）。
     * 关闭时 closeCommentPanel() 据此重新显示控制条并把焦点交回打开它的来源项
     * ；来源不可用（布局变化/已隐藏）时兜底菜单行1首项
     * btnMenuDanmaku（fix-menu-default-seekbar 后 showMenu 默认焦点已改进度条/直播
     * 兜底首个可见项，本兜底项不变）。非菜单打开不记录 →
     * 关闭只收面板、清焦点，不强弹控制条。
     */
    private View commentReturnFocus;
    private boolean commentOpenedFromMenu;
    private TextView hintView;
    private TextView liveBadge;

    // ---------------------------------------------------------------- 直播实时弹幕（WS）

    /** 直播弹幕列表覆盖层（右下角，最近 N 条）。 */
    private LiveDanmakuOverlay liveDanmakuOverlay;
    // impl-live-chat-column：直播页右侧聊天列（官方 layout_live_decoration_widget
    // 0x7f0c0191 右侧聊天列，audit-from-baseline P2）。XML 初始 gone，仅 isLive 置
    // VISIBLE（applyLiveInfoBlockUi 收口），VOD/PGC 恒 GONE 零影响；全链路
    // focusable=false 不入焦点链。数据流复用 onDanmakuEx（与 overlay 同源，不新建
    // 连接）；LiveChatAdapter 合并刷新（100ms 窗口、50 条上限、自动滚底不抢焦点）。
    private View liveChatColumn;
    private RecyclerView liveChatList;
    private LiveChatAdapter liveChatAdapter;
    /**
     * 右侧聊天列标题（官方 layout_live_decoration_widget 的 liveChatTitle）。
     * 官方文案服务端下发（LiveExt.chat_title → getChatTitle()，smali a.smali:1537-1553）；
     * 数据源=直播卡片 live_ext 经 EXTRA_LIVE_CHAT_TITLE 透传 → resolveLiveChatTitle
     * 优先服务端文本、空则保底 @string/player_live_chat_title。
     * Room/get_info 无 chat_title，不得改走 get_info。
     */
    private TextView liveChatTitle;
    /** 入口透传的卡片 live_ext.chat_title（onCreate/onNewIntent 读取；缺省 null）。 */
    private String serverChatTitle;
    /** 入口透传的卡片 live_ext.popularity_text（onCreate/onNewIntent 读取；缺省 null）。 */
    private String serverPopularityText;
    /** 直播弹幕 WS 客户端（一次会话一个实例；close 后不复用）。 */
    private LiveDanmakuClient liveDanmakuClient;
    /** 直播弹幕是否应处于运行态（切房间/退出时清除；onPause 关闭连接但保留标记）。 */
    private boolean liveDanmakuWanted;
    /** 本次会话是否已提示过弹幕错误（避免重连期间刷屏）。 */
    private boolean liveDanmakuErrorShown;
    private View topBar;
    private View bottomBar;

    /** 弹幕开关（MENU 短按切换；默认开，会话内记忆）。 */
    private boolean danmakuEnabled = true;
    private boolean menuVisible;
    /** G-08：首按 BACK 提示时刻（uptimeMillis），窗口内再按退出播放；-1L 哨兵=从未提示
     *  （首按绝不退出：uptime 初始值 0 时 now-0<=5000 会误判为窗口内二按）。 */
    private long lastExitBackHintAt = -1L;
    private boolean menuLongPressFired;
    /** 控制条可见时 MENU DOWN 直接关菜单并吞掉对应 UP，避免 UP 误触发短按逻辑 */
    private boolean menuKeySwallowUp;

    // ---------------------------------------------------------------- P0 播放器 UI 复刻（player-p0）

    /** 设置面板（官方右侧 268x43 行式；UP/DOWN 选行、←→ 改值、OK 确认、BACK 逐层关）。 */
    private PlayerSettingsPanel settingsPanel;
    /**
     * fix-settings-close-focus：设置面板打开时记录的来源项（OK 点击时持焦的菜单行/图标行
     * 「设置」条目，与 optionPanelReturnFocus/shareReturnFocus/commentReturnFocus 同口径）。
     * BACK/MENU 关面板时焦点优先交还本项；来源不可用（布局变化/已隐藏）或未记录时兜底
     * showMenu 默认焦点目标（VOD/PGC=player_seek_bar、直播=首个可见菜单项）。
     */
    private View settingsPanelReturnFocus;

    // ---------------------------------------------------------------- P2 弹幕设置全屏 overlay
    // 官方 0x7f0c021f/0220/021e 形态：左侧 334.93dp #141414 面板 + 分组标题/说明 + 选项行
    // （勾选标记 iv_mark）。由设置面板「弹幕设置」行 OK 打开（Listener.onOpenDanmakuSettings），
    // 替换原 level-1 九行弹幕子菜单（能力等价迁移，Prefs 键不变）。模态：onKeyDown
    // dmSettingsOpen 分支吞键（OK 不播/暂、←→ 不 seek），关闭后焦点回设置面板「弹幕设置」行。

    /** 弹幕 overlay 选项 settingId（与 buildDmOverlayOptions 的分组/应用逻辑一一对应）。
     *  包可见：{@link #dmOverlayGroupSettingIds()} 的组序回归测试以符号常量断言。 */
    static final int DM_SET_SWITCH = 0;        // 总开关（checkbox，会话态 danmakuEnabled）
    static final int DM_SET_OPACITY = 1;       // 不透明度（radio，Prefs dm_opacity）
    static final int DM_SET_FONT = 2;          // 字号（radio，Prefs dm_font_step）
    static final int DM_SET_AREA = 3;          // 显示区域（radio，Prefs dm_area）
    static final int DM_SET_SPEED = 4;         // 速度（radio，Prefs dm_speed_step）
    static final int DM_SET_TYPE_SCROLL = 5;   // 滚动弹幕（checkbox bit 0x1）
    static final int DM_SET_TYPE_TOP = 6;      // 顶部弹幕（checkbox bit 0x2）
    static final int DM_SET_TYPE_BOTTOM = 7;   // 底部弹幕（checkbox bit 0x4）
    static final int DM_SET_TYPE_COLOR = 8;    // 彩色弹幕（checkbox bit 0x8）
    static final int DM_SET_REMEMBER = 9;      // 5205 记忆弹幕开关状态（Prefs danmaku_switch_save）
    static final int DM_SET_BOTTOM_BLANK = 10; // 5206 底部字幕区域防挡（Prefs danmaku_bottom_blank）

    /**
     * 弹幕设置 overlay 各分组的 settingId 序列（构建唯一真相源：
     * {@link #initDanmakuSettingsOverlay()} 的 7 次 {@code addDmGroup} 按下标消费本表，
     * 组内顺序即行序、组序即焦点上下序）。每次返回新数组，调用方不可污染共享态。
     *
     * <p>官方 menu_v2_default.json 52 组序：G0 首项为 5205 记忆弹幕开关状态
     * （{@link #DM_SET_REMEMBER}），总开关（{@link #DM_SET_SWITCH}）次之；
     * 随后 5201 速度 / 5202 字号 / 5203 不透明度 / 5204 显示区域 /
     * 5206 底部防挡（末项），类型屏蔽组置于 52 组之后（本实现既有分组）。
     * 打开 overlay 时 {@code dmFocusedIndex = 0}，故首项即默认焦点。
     */
    static int[][] dmOverlayGroupSettingIds() {
        return new int[][]{
                {DM_SET_REMEMBER, DM_SET_SWITCH},
                {DM_SET_SPEED, DM_SET_SPEED, DM_SET_SPEED},
                {DM_SET_FONT, DM_SET_FONT, DM_SET_FONT},
                {DM_SET_OPACITY, DM_SET_OPACITY, DM_SET_OPACITY, DM_SET_OPACITY},
                {DM_SET_AREA, DM_SET_AREA, DM_SET_AREA},
                {DM_SET_BOTTOM_BLANK},
                {DM_SET_TYPE_SCROLL, DM_SET_TYPE_TOP, DM_SET_TYPE_BOTTOM, DM_SET_TYPE_COLOR},
        };
    }

    /** 选项 kind：radio=单选（置为该值）；checkbox=翻转（开关/类型位）。 */
    private static final int DM_KIND_RADIO = 0;
    private static final int DM_KIND_CHECKBOX = 1;

    /** 不透明度候选（沿用原 DanmakuSettingsPanel/level-1 子菜单，功能等价）。 */
    private static final int[] DM_OPACITY_OPTIONS = {100, 80, 60, 40};

    private View dmSettingsOverlay;
    private ScrollView dmSettingsScroll;
    private LinearLayout dmSettingsGroupContainer;
    private boolean dmSettingsOpen;

    /** 每个选项元数据 {settingId, kind, valueOrBit}（valueOrBit：radio=值、type checkbox=位、switch=0）。 */
    private final java.util.List<int[]> dmOptionMeta = new java.util.ArrayList<>();
    private final java.util.List<View> dmOptionRows = new java.util.ArrayList<>();
    private final java.util.List<View> dmOptionChecks = new java.util.ArrayList<>();
    private final java.util.List<TextView> dmOptionNames = new java.util.ArrayList<>();
    /** 各分组首个选项的扁平索引（←→ 切分组用），与分组构建顺序一致。 */
    private final java.util.List<Integer> dmGroupStarts = new java.util.ArrayList<>();
    private int dmFocusedIndex;

    /** 选项行/分组背景（官方 0x7f080124 selector：focused #eeeeee / 默认 #212121，圆角 2.84dp）。 */
    private GradientDrawable dmRowBgFocused;
    private GradientDrawable dmRowBgDefault;

    // 顶栏信息行（官方 sub_title：全N集 | N.N分 | N人正在看）
    private View playerSubTitle;
    private TextView tvPlayerEpisode;
    private TextView tvPlayerScore;
    private View vInfoDivider;
    private TextView tvPlayerOnline;
    private TextView tvPlayerUp;

    // VIP 试看叠层（官方 GM-043 preview_tip2_context）：会员专享试看时显示，
    // 按【OK】键开通超级大会员 → 自研无会员半屏页，OK 触发受限提示+登录入口。
    private View vipPreviewOverlay;
    private boolean vipPreviewActive;
    // 试看结束引导（官方 MediaPlayController：preview end complete → pause → 购买引导）：
    // 试看段播完（STATE_ENDED 且试看态）收起底部试看条、居中显示开通会员引导卡；
    // OK=受限提示+登录入口（复用既有 VIP 入口，不自造支付流程），BACK 仅关引导。
    private View previewEndOverlay;
    private boolean previewEndGuideShowing;

    // 底部控制区：图标行（官方 rv_top_menu 6×38x38 step54）
    private View btnIconNext;
    private View btnIconDanmaku;
    private View btnIconQuality;
    private View btnIconSpeed;
    private View btnIconSettings;

    // impl-live-info-persistent：直播页左下信息块（官方 layout_live_decoration_widget
    // 0x7f0c0191 的 video_title_fl：标题/分区/人气 + v_title_bg 底部遮光）。
    // XML 初始全 GONE；仅直播形态 persistent 常驻（isLive && liveInfoLoaded，
    // 不随菜单/叠层收放；applyLiveInfoBlockUi / syncLiveInfoBlockVisibility），
    // VOD/PGC 恒 GONE 零影响。
    private View liveInfoBlock;
    private View vLiveTitleBg;
    private TextView tvLiveTitle;
    private TextView tvLiveArea;
    private View vLiveHotDivider;
    private TextView tvLiveHot;
    /** 信息块数据到达标志：false → 块恒 GONE（起播加载窗口/切内容复位后，
     *  避免空块——标题/分区/人气未到达前不展示空信息块）。 */
    private boolean liveInfoLoaded;

    // ---------------------------------------------------------------- impl-live-end-page：直播结束页
    // 官方 layout_live_end_page_widget（0x7f0c0192，audit-from-baseline P2 F-C）。
    // XML 初始 GONE（root_player 最顶层子节点）；仅直播流结束态置 VISIBLE
    // （showLiveEndedPage：STATE_ENDED 确认 / live_status=2 进入），VOD/PGC 恒 GONE
    // （applyLiveInfoBlockUi 逆操作 + onNewIntent 复位段）。焦点链 = 开播提醒钮
    // （btnLiveEndBooking，首项）+ 直播广场钮 + 推荐卡（item_live_card 自身
    // focusable）；推荐 RV 容器 focusable=false。
    // 「开播提醒」钮：impl-live-booking 已实现——TV 语义 = 关注/取关主播
    // （/x/tv/upper/follow|unfollow src=402，无状态查询端点，成功判据 = 写 code=0，
    // 见 BiliClient.tvLiveBooking 取证注释），与底栏菜单项共用状态/动作链。
    private View liveEndPage;
    private TextView tvLiveEndTitle;
    private View btnLiveEndSquare;
    private RecyclerView liveEndRecommendList;
    private LiveSquareAdapter liveEndRecommendAdapter;
    /** 结束页展示态（终态标志）：onKeyDown 终态路由 / 异步回调过期守卫 / onResume 焦点恢复。 */
    private boolean liveEndedPageShowing;
    /** STATE_ENDED 后房间信息确认「仍在直播」时的有界重试标志（防 EOF 误判 → 无限重连）。 */
    private boolean liveEndedRetryUsed;

    // ---------------------------------------------------------------- impl-live-booking：开播提醒
    // 官方 common_live_v2 菜单项 type=40 + 结束页 liveNotification 钮（note #747
    // 取证：TV 语义 = 关注/取关主播 /x/tv/upper/follow|unfollow src=402）。底栏菜单项
    // btnMenuLiveBooking（行2，设置↔直播广场之间，默认 GONE）与结束页钮
    // btnLiveEndBooking 共用同一状态/动作链（requestLiveBookingToggle）。
    private View btnMenuLiveBooking;
    private TextView tvMenuLiveBookingLabel;
    private View btnLiveEndBooking;
    private TextView tvLiveEndBookingLabel;
    /** 主播 uid（LiveRoomInfo.uid，startLiveFlow 房间信息到达回填；<=0=未知）。开播提醒写请求 fid 参数。 */
    private long liveRoomUid;
    /**
     * 房间信息已确认 live_status==1（直播中）：菜单开播提醒项显隐条件
     * （applyMenuVisibilityForContent：isLive && liveStreamingConfirmed）。
     * 未开播（status=0 错误态）/已结束（status=2 结束页）/未知 = false → GONE——
     * 官方语义：菜单 40 属直播播放器菜单；结束态由结束页自带「开播提醒」钮承载。
     * startLiveFlow 房间信息回调回填后立即重判显隐；换内容复位 false。
     */
    private boolean liveStreamingConfirmed;
    /**
     * 本地预约状态：false=未预约（默认展示「开播提醒」）/ true=已预约。
     * 无服务端初始状态源（TV 族无关注 UP 主状态查询端点，web get_info 无
     * has_follow 字段——见 BiliClient.tvLiveBooking 注释）→ 写 code=0 后本地翻转，
     * 换内容复位 false（不误报已预约）。已知局限：已在官方 App/web 关注过主播的
     * 用户初始显示「开播提醒」，首次点击发关注，服务端幂等性未知（code!=0 如实报错）。
     */
    private boolean liveBooked;
    /** 开播提醒进行中（防重入：与 followInProgress 同构，结果回调后复位；换内容复位段同复位）。 */
    private boolean liveBookingInProgress;
    /** 发起开播提醒动作时的房间号（-1=无）：异步回调过期判定（切房间丢弃旧响应）。 */
    private long liveBookingReqRoom = -1;

    // 直播形态隐藏控件（官方直播页无：VOD 顶栏/进度行/选集 tab 行/按键提示/
    // 下一集/倍速图标——REPORT §3.1 5559 实测泄漏）。applyLiveInfoBlockUi 直播
    // 置 GONE、VOD/PGC 复位 VISIBLE（XML 默认态）；onNewIntent 直播⇄VOD 双向复位。
    private View playerProgressRow;
    private View playerTabRow;
    private View playerKeyHint;
    /** 906「进度显示」门控的分段计时组（与 player_progress_row 同开关）。 */
    private View playerTimeGroup;
    /** TRI-04/34 902「视频信息」浮层（程序化构建，见 initVideoInfoOverlay）。 */
    private FrameLayout videoInfoOverlay;
    private LinearLayout videoInfoRows;
    private boolean videoInfoOpen;

    // 进度行（官方 iv_play_state + SeekBar unite_progress_bar）
    private ImageView playStateButton;
    private SeekBar seekBar;
    // 两行菜单（官方 unite_menu_layout line 字段）：行1 互动=弹幕/点赞/不感兴趣/收藏/投币/分享，
    // 行2 播控=下一集/清晰度/倍速/追番/设置（及直播专属项）。type=26 是点赞（非三连，
    // note #475；三连=官方 58 子菜单 5802 + 长按 OK 手势，不在默认行1）。
    private View btnMenuNext;
    private View btnMenuDanmaku;
    private ImageView ivMenuDmIcon;
    private TextView tvMenuDmLabel;
    /** 官方直播底栏单行几何（common_live_v2）；applyLiveMenuRowLayout 在直播形态把
     *  btnMenuDanmaku 动态并入行2 并隐藏空行1，VOD/PGC 原位迁回行1。 */
    private ViewGroup playerMenuRow;
    private ViewGroup playerMenuRow2;
    private ViewGroup.LayoutParams menuDanmakuRow1Lp;
    /** 直播形态单行菜单焦点顺序（见 applyLiveMenuRowLayout 注释）。 */
    private View[] liveMenuRow2Items;
    private View btnMenuQuality;
    private TextView tvMenuQualityLabel;
    private View btnMenuSpeed;
    private TextView tvMenuSpeedLabel;
    /** 仅 VOD/PGC 可见（applyMenuVisibilityForContent / applyLiveInfoBlockUi 与
     *  btnIconSettings 同置 settingsEntryVisible(isLive)）。 */
    private View btnMenuSettings;
    /** impl-share：行1 末尾「分享」（官方菜单 type=44，note #474）→ openShareDialog()；
     *  仅 VOD/PGC 可见（applyMenuVisibilityForContent 与 like/fav/coin 同置 !isLive）。 */
    private View btnMenuShare;
    /** impl-live-menu：直播专属菜单项「直播广场」（官方 common_live_v2 type=41，note #474）
     *  → LiveSquareActivity；默认 GONE，仅直播形态置 VISIBLE（applyMenuVisibilityForContent）。 */
    private View btnMenuLiveSquare;
    /** impl-watch-on-phone：直播专属菜单项「用手机看」（官方 common_live_v2 type=51，
     *  note #756 取证：官方点击 → C2() → GET /x/tv/live/share_qr → 服务端生成二维码图
     *  → chronos 挂件渲染；TV 私有接口需官方 access_key 无法复刻 → 本地 ZXing 生成
     *  直播间规范链接二维码等价实现）→ openWatchPhoneDialog()；默认 GONE，仅直播且
     *  roomId>0 置 VISIBLE（applyMenuVisibilityForContent）。 */
    private View btnMenuWatchPhone;
    // audit-player-menu-parity P1 / 行1序对齐：官方底栏两行菜单行1互动项（点赞/收藏/投币；
    // 官方序 弹幕/点赞/[不感兴趣]/收藏/投币/分享，type=26 点赞、28 收藏、27 投币；
    // 不感兴趣 type=34 已接反馈面板（openFeedFeedbackPanel / BiliClient
    // fetchTvFeedFeedbackList/submitTvFeedFeedback）。
    // 端点与实测依据见 BiliClient 互动段注释（2026-12-09：官方 favorites/act Cookie
    // 鉴权恒 -400，收藏走 web 等价端点 deal；like_cancel/coin/add 需 upper_id）。
    private View btnMenuLike;
    private TextView tvMenuLikeLabel;
    /** TRI-07 不感兴趣（官方菜单 type=34，行1 第 3 项）：仅 VOD/PGC 可见
     *  （applyMenuVisibilityForContent 与 like/fav/coin 同置 !isLive）。 */
    private View btnMenuDisliked;
    /** TRI-06 直播举报（官方菜单 type=47，各直播页独立末行 tab）：行2 末尾，
     *  仅直播且 roomId>0 可见（applyMenuVisibilityForContent）。 */
    private View btnMenuReport;
    /** TRI-33 直播「更多」（官方菜单 type=46，common_live_v2 首组末项，位于
     *  51 用手机看之后）：仅入 liveMenuRow2Items（WatchPhone 之后、Speed 之前，
     *  同 btnMenuReport「仅直播数组」口径，不入 VOD/PGC 的 menuRow2Items）；
     *  仅直播可见（liveMoreEntryVisible）。OK 打开直播专用子面板（901 弹幕开关，
     *  见 openLiveMorePanel；与 VOD/PGC type=9「更多」二级面板互斥）。 */
    private View btnMenuMore;
    private View btnMenuCoin;
    private TextView tvMenuCoinLabel;
    private View btnMenuFav;
    private TextView tvMenuFavLabel;
    // impl-follow-tv-auth：追番/追剧（官方菜单项 50/48，PGC 季追更开关；重做版——
    // 真端点 TV 族）：行2 播控行条目，仅 PGC 可追形态（非直播且 epId>0 且 seasonId>0，
    // season_id 是 /x/tv/follow/* 必填参数）显示，VOD/直播 GONE（不占焦点位，
    // applyMenuVisibilityForContent + 既有焦点跳过机制）。端点与成功判据
    // （fix-follow-criterion：TV 列表核验优先 / 写 code=0 兜底，web user_status
    // 仅作初始化）见 BiliClient.tvFollowBangumi / verifyFollowEffect。
    private View btnMenuFollow;
    private TextView tvMenuFollowLabel;
    /** TRI-29/线路14：底栏行2 末尾一级「线路」（官方 type=14，几乎所有页为独立 tab 行）。
     *  直播：liveLineList 非空可见（官方 i() size&gt;0；单线亦显示，见
     *  refreshLineEntryVisibility 注释）；VOD/PGC：线路数 &gt;=2 可见。
     *  OK 按 N 线路 wrap 步进并与设置面板线路行同源（PlayerSettingsPanel
     *  nextLineIndex(cur,size,dir) + setLineIndex + handleLineChanged）。 */
    private View btnMenuLine;
    /** 最近一次成功解析的直播播放信息（线路切换复用其 lineUrls，不重取 URL，官方 m() 同语义）。 */
    @Nullable
    private LivePlayInfo currentLivePlayInfo;
    /** VOD/PGC 最近一次 prepare 的线路候选数（门控/钳制/面板回填用；未取流前默认 2 保旧可见行为）。 */
    private int currentLineCount = 2;
    /**
     * VOD 线路切换待恢复位置意图（单次消费、带代际）：仅 handleLineChanged 的
     * VOD 分支 arm；下一次 prepareDash/prepareSource 消费一次后即失效。切集/
     * 切清晰度/enterPlayback/所有取流失败与错误页/非线路 restartPlayback
     * 均 invalidate——失败或换内容后不得把旧集位置 seek 到新源（reviewer-11 #1）。
     */
    private final LineSwitchIntent pendingLineSwitch = new LineSwitchIntent();
    /** restartPlayback 是否由线路切换触发（arm 后紧随其后调用时置位；其余调用清意图）。 */
    private boolean lineSwitchRestartPending;
    /**
     * 同内容重 prepare 保位意图（停滞自愈 / 解码降级 / 手动切档重启）：与
     * {@link #pendingLineSwitch} 共用 {@link LineSwitchIntent} 状态机（cid+位置+
     * 代际、单次消费），但 arm 触发点互斥——线路切换只 arm 前者，其余同内容
     * 重 prepare 只 arm 本者，prepare 消费点统一先读线路意图、再读本意图，
     * 不双重 arm、不重复保存同一位置。直播/换内容/切集/失败路径均 invalidate
     * 两者（见 {@link #invalidateRestoreIntents()}）。
     */
    private final LineSwitchIntent pendingReprepareRestore = new LineSwitchIntent();
    /** restartPlayback 是否由切集触发（切集=换内容：不 arm 保位意图，restartPlayback 读后清）。 */
    private boolean restartSuppressRestoreArm;
    /** prepare 时刻时长未知、待 READY 兜底消费的恢复位置（-1=无待办）；READY 后清。 */
    private long pendingRestoreSeekMs = -1L;
    /** {@link #pendingRestoreSeekMs} 所属内容身份（currentCid，PGC 回退 epId）。 */
    private long pendingRestoreCid = -1L;
    /** TRI-13：底栏行2 末尾一级「播放列表」（官方 type=33，仅 carousel 页行0）。
     *  队列 = 当前可播列表（PGC pgcEpisodes / UGC episodePages），队列 <2 或直播时
     *  GONE（playlistEntryVisible 门控）；OK 打开复用选集面板的队列芯片浮层，
     *  选中项走现有 switchToPgcEpisode/switchToEpisode 切集路径。 */
    private View btnMenuPlaylist;
    /** 播放列表浮层是否展开（复用 episodePanel 承载；与 panelContentTab 互斥——
     *  打开时 panelContentTab 保持 -1，BACK/UP 焦点回退走 btnMenuPlaylist 分支）。 */
    private boolean playlistOpen;
    /**
     * 追番状态（与 likeState/favState 同构）：-1=未知——未拉到季详情前按「追番」
     * 展示，不误报已追；0=未追；1=已追。初始化来源=fetchPgcSeasonDetail 的
     * user_status.follow（web 读）——仅作初始化：TV 族写与 web user_status 不同步
     * （note #499/#715 实测），web user_status 不能当写后判据（见 BiliClient.
     * verifyFollowEffect）；写后状态以 tvFollowBangumi 回调为准（followResultCallback）。
     * 换内容复位 -1（见 onNewIntent）。
     */
    private int followState = -1;
    /** 追番进行中（防重入：与 likeInProgress/coinInProgress/favInProgress 同构，结果回调后复位）。 */
    private boolean followInProgress;
    /**
     * 已发起过追番切换动作的季号（-1=无）：季详情初始化回调（schedulePgcEpisodeFetch）
     * 据此跳过状态回填——初始化响应携带的是请求时刻的 user_status 快照，若追番动作
     * 已在同季发起（其写后核验拥有最新状态），晚到的初始化旧快照不得覆盖核验结果
     * （与 fix-coin-stale-refresh 的 stale 快照防护同口径）。换内容复位 -1。
     */
    private long followTouchedSeason = -1;
    // 互动状态（-1=未知：默认按未点赞/未收藏展示，菜单打开时静默刷新，首次点击后必刷新；
    // 0=未做；1=已做）。状态读取：/x/web-interface/archive/relation（like/favorite/coin）
    // + /x/tv/pgc/coin（had_coin + 官方钱包文案 coin_msg_buttom）。
    private int likeState = -1;
    private int favState = -1;
    /** 本视频已投硬币枚数（relation.coin / pgc/coin.had_coin，-1=未知）。 */
    private int coinHad = -1;
    /** 已拉取互动状态的 aid（防 showMenu 每次重复拉取；换内容/动作后置 -1 强刷）。 */
    private long interactStateAid = -1;
    /**
     * fix-coin-stale-refresh：互动状态校正刷新代际计数（与 playUrlGen/formatLogGen 同口径：
     * 主线程读写、每次校正重拉发起前自增、回调校验 gen==interactRefreshGen 才应用）。
     * 换内容（onNewIntent）同步自增并移除待执行校正任务，旧内容的在途校正响应整体作废。
     * 背景：投币成功后服务端副本更新滞后于动作响应（verify-v25 实测：成功后 119ms
     * 强拉 relation 读回 coin=0 stale），过期代际的迟到响应不得覆盖乐观值或新一代结果。
     */
    private long interactRefreshGen;
    /** fix-coin-stale-refresh：投币成功后两次延迟校正重拉的延时（ms，见 scheduleCoinCorrectionRefresh）。 */
    private static final long COIN_CORRECTION_DELAY_1_MS = 800L;
    private static final long COIN_CORRECTION_DELAY_2_MS = 2000L;
    /**
     * fix-coin-stale-refresh：投币成功后的延迟校正任务（800ms/2000ms 各 post 一次，同一 Runnable）。
     * 再次投币先 removeCallbacks 再重新排期（同一时刻至多两个待执行任务，不叠加）；
     * 换内容时 onNewIntent 移除；onDestroy 的 removeCallbacksAndMessages(null) 兜底清理。
     */
    private final Runnable coinCorrectionRefreshTask = new Runnable() {
        @Override
        public void run() {
            issueCoinCorrectionRefresh();
        }
    };
    private boolean likeInProgress;
    private boolean coinInProgress;
    private boolean favInProgress;
    /** UP主 mid（like_cancel/coin/add 必填；ensureAid 的 view 请求顺带解析，-1=未知）。 */
    private volatile long resolvedUpperMid = -1;
    /**
     * fix-aid-and-uploader 缺陷1：upperMid 补齐请求在途标志（EXTRA_AID 短路路径防重入，
     * 仅主线程读写，与 aidResolving 同口径）。onNewIntent 换内容复位；补齐完成回调按
     * aid 过期守卫（见 fillUpperMidByAid）。
     */
    private boolean upperMidFilling;
    /**
     * fix-aid-and-uploader 缺陷1要求2：upperMid 补齐进行中的提示文案。本任务写范围锁定
     * 资源文件（不得改 strings.xml），故内联于此——与本文件既有硬编码提示（如
     * 「缺少 bvid/ep_id 参数」「一键三连失败：响应为空」）同惯例；后续如开放资源
     * 写范围可平移为 string resource。
     */
    private static final String HINT_UPPER_MID_FILLING = "正在获取视频信息…";
    /** 一键三连进行中（防重入：官方 58 子菜单 5802 / 长按 OK 手势共用此闸门，结果回调后复位）。 */
    private boolean tripleInProgress;
    // 分段计时（官方 time 03:11 + /46:32）
    private TextView tvTimeCurrent;
    private TextView tvTimeTotal;
    // 剧集 tab + 选集面板（官方 GM-059/060）
    private View btnTabEpisodes;
    private View btnTabSeries;
    private View btnTabExtras;
    private TextView tvTabEpisodes;
    private TextView tvTabSeries;
    private TextView tvTabExtras;

    // P1-3 清晰度/倍速选择面板（官方 PlayerMenuSecondView 二级面板形态：
    // 菜单项 OK → 弹列表面板，选中指示 ✓ + 大会员角标；UP/DOWN/←→/OK/BACK 面板自路由）
    private View optionPanelOverlay;
    private LinearLayout optionPanelList;
    private TextView tvOptionPanelTitle;
    private boolean optionPanelOpen;
    // TRI-33 直播「更多」(46) 专用二级面板（官方 common_live 46 → button 组
    // 901 弹幕开关 / 903 问题反馈；common_live_v2 首组 46 无 JSON button 子组，
    // MoreMenuData.m() 硬编码 getSubMenu(page,"9") 亦不覆盖 v2 46，子项构成
    // 以 common_live 显式声明为准——901 已核 MoreMenuData$b.Y() 本地翻转弹幕
    // 可见性，903 的 V() 经 BLRouter 跳官方内嵌 /faq（requestCode 0x3040）
    // 后暂停播放——本 app 已有 HelpFeedbackActivity，903 已落地为暂停后
    // startActivityForResult(REQ_FEEDBACK)）。
    // 与 VOD/PGC type=9「更多」（PlayerSettingsPanel.moreOpen）完全独立：
    // 独立 overlay/状态/按键分支，901 复用 toggleDanmaku() 与 35 同一
    // danmakuEnabled 状态与 toast（player_hint_danmaku_on/off）。
    private View liveMorePanelOverlay;
    private LinearLayout liveMorePanelList;
    private TextView tvLiveMorePanelTitle;
    private boolean liveMorePanelOpen;
    /** 面板内当前选中行（901/903 两行，UP/DOWN 环形；打开默认首行 901）。 */
    private int liveMoreSelectedRow;
    /** 关闭后焦点回退目标（打开时记录的「更多」按钮，同 optionPanelReturnFocus 口径）。 */
    private View liveMoreReturnFocus;
    /**
     * 903 外部跳转在途标志（reviewer-39 #1）：openHelpFeedback() 置位，
     * onActivityResult(REQ_FEEDBACK)/onResume 消费清除。置位期间
     * dispatchKeyEvent/onKeyUp/isOkRoutedToActivity 吞 OK（DPAD_CENTER/ENTER），
     * 防开面板 DOWN 收口后同一次按键的 UP 落 handleOkKey 撤销 pauseForFeedback
     * （togglePlayPause+showMenu）；其它键不受影响。
     */
    private boolean feedbackLaunchPending;
    /** 903 来源：true=设置面板「更多」二级面板，false=直播「更多」子面板。 */
    private boolean feedbackLaunchFromSettings;
    /**
     * 903 返回焦点来源（静默收口前捕获：直播=liveMoreReturnFocus「更多」按钮；
     * 设置=打开设置面板时记录的来源项）。返回时 restoreFeedbackReturnFocus 消费。
     */
    private View feedbackLaunchReturnFocus;
    /** 901 行值 TextView（切换后原地刷新 开启/关闭，与 35 标签同源）。 */
    private TextView liveMoreDanmakuValue;
    // TRI-07/06 反馈面板（不感兴趣 34 / 直播举报 47）：两步形态（先拉原因列表，
    // 选原因再提交），模态自路由（onKeyDown feedbackPanelOpen 分支）。代际守卫
    // feedbackGen：每次打开/关闭/重试/换内容/销毁自增，异步回调校验代际与
    // feedbackPanelOpen/feedbackKind 才更新面板——旧内容/已关面板的迟到响应丢弃。
    private View feedbackPanelOverlay;
    private LinearLayout feedbackPanelList;
    private TextView tvFeedbackPanelTitle;
    private TextView tvFeedbackPanelSubtitle;
    private TextView tvFeedbackPanelStatus;
    private View btnFeedbackRetry;
    private boolean feedbackPanelOpen;
    /** 提交在途（防重复提交；回调/关闭后复位）。 */
    private boolean feedbackSubmitting;
    private int feedbackGen;
    /** 1=不感兴趣(feed) / 2=直播举报(live) / 0=未打开。 */
    private int feedbackKind;
    private View feedbackReturnFocus;
    private boolean feedbackOpenedFromMenu;
    /** 直播举报打开时捕获的 roomId/upMid（提交用打开时快照，防换内容串用）。 */
    private long feedbackLiveRoomId;
    private String feedbackLiveUpMid;
    /** 不感兴趣打开时捕获的 aid/cid/sid/epid/upid 快照（提交用打开时快照，
     *  防切集/自动连播后旧原因行以新集标识提交）；面板关闭时复位为 null。 */
    private FeedFeedbackSnapshot feedbackFeedSnapshot;
    /** 面板是否从菜单打开（BACK 关面板时返回菜单，官方二级面板语义）。 */
    private boolean optionPanelOpenedFromMenu;
    /**
     * verify-round20 缺陷2：打开面板时记录的来源按钮（点击时持焦的菜单行/图标行条目）。
     * BACK/MENU 关面板 showMenu() 后把焦点交还它——showMenu 默认焦点在进度条
     * （fix-menu-default-seekbar），而清晰度/倍速是行2 播控项，
     * 跨行回退必须直接持引用 requestFocus（不依赖焦点链）。非菜单打开不记录，
     * 关面板走既有行为（清焦点、不恢复）。
     */
    private View optionPanelReturnFocus;

    // impl-share「分享」播放器内右侧抽屉面板（官方菜单 type=44 分享项的落地形态；
    // worker-fix-share 按官方 0x7f0c00b4 重写：右缘 334.93dp 全高抽屉 #212121，
    // 仅 标题 + 白底 QR 框 + tip 三元素，无 URL 行/关闭提示）：
    // 行1「分享」OK → 半透明底 #80000000 + 右侧抽屉（ZXing 二维码）；
    // BACK/MENU 关闭（焦点回「分享」菜单项）；打开不触碰播放态。
    // 官方 /x/tv/share/detail 端点探测（2026-12-09，note #529）：无官方 access_key
    // 恒 code=0+data=None → URL 本地推导（buildShareUrl），二维码内容=该 URL。
    // 布局 dialog_share.xml 由 onCreate 程序化 inflate 挂 root_player。
    // 官方面板不可聚焦 → 焦点锚点=root scrim（面板外部），BACK 退出。
    private View shareOverlay;
    private ImageView shareQrImage;
    private boolean shareOpen;
    /** 关闭面板后焦点回退的目标菜单项（打开时记录，官方关闭后焦点仍在菜单）。 */
    private View shareReturnFocus;
    /** 分享二维码位图边长（px，与 LoginActivity 扫码登录二维码同口径 640）。 */
    private static final int SHARE_QR_SIZE_PX = 640;

    // impl-watch-on-phone「用手机看」播放器内居中面板（官方菜单 type=51「用手机看」项的
    // 落地形态，note #756）：官方链路 = 点击 → PlayerControlWidget.C2() → GET
    // api.bilibili.com/x/tv/live/share_qr?access_key&mid&room_id → LiveShareBean
    // {title, desc, qr_image_url} → 服务端生成二维码图经 chronos 挂件渲染——TV 私有
    // 接口需官方 access_key，BiliClient 冻结无法加端点 → 等价实现：本地 ZXing 生成
    // 直播间规范链接 https://live.bilibili.com/{room_id} 的二维码（同分享面板口径，
    // 复用 makeShareQrBitmap + SHARE_QR_SIZE_PX），面板如实展示 URL、不伪造官方数据。
    // BACK/MENU 关闭（焦点回「用手机看」菜单项）；打开不触碰播放态（同分享面板语义）。
    // 布局 dialog_watch_phone.xml 由 onCreate 程序化 inflate 挂 root_player（同分享面板
    // 方式）。按键路由经 onKeyDown watchPhoneOpen 分支等价实现。
    private View watchPhoneOverlay;
    private ImageView watchPhoneQrImage;
    private TextView watchPhoneUrlView;
    private boolean watchPhoneOpen;
    /** 关闭面板后焦点回退的目标菜单项（打开时记录，官方关闭后焦点仍在菜单）。 */
    private View watchPhoneReturnFocus;

    // fix-tv-login-cta「追番需要 TV 端登录」引导面板：tv-login-missing 守卫的反馈从
    // 1.6s 瞬态胶囊（用户几乎注意不到，观感「按了没反应」）升级为带动作的持久面板
    // （「去登录」跳 LoginActivity 自动定位 TV 扫码模式 /「稍后」关闭）。仅该守卫走
    // 面板，其它提示（弹幕开关等）保持胶囊原样。布局 dialog_tv_login.xml 由 onCreate
    // 程序化 inflate 挂 root_player（同分享面板方式）；打开/关闭/键路由约定同
    // impl-share 分享面板（onKeyDown tvLoginDialogOpen 分支 + isOkRoutedToActivity +
    // onKeyUp OK-UP 守卫三处同步）。
    private View tvLoginDialogOverlay;
    private boolean tvLoginDialogOpen;
    /** 关闭面板后焦点回退的目标菜单项（打开时记录=「追番」，同 shareReturnFocus 约定）。 */
    private View tvLoginDialogReturnFocus;
    private TextView tvLoginDialogTitle;
    private View btnTvLoginGo;
    private View btnTvLoginLater;
    /** 一次性标志：「去登录」跳登录页返回后把焦点收回「追番」菜单项（onResume 消费，
     *  同 liveSquareReturnFocusPending 约定——TV 登录完成后用户可直接再按 OK 追番）。 */
    private boolean tvLoginGoReturnFocusPending;

    // P2-10 屏幕中央暂停反馈图标（暂停期间常驻，恢复/错误态收起）
    private View pauseCenterIcon;
    // P2-11/P3-13 加载/错误态全屏黑底（官方 rec.png 观感）+ 加载文案
    private View loadingScrim;
    private TextView tvPlayerLoading;

    // P2-6 VOD 在线人数拉取去重（cid 粒度；换内容/重开时重置）
    private long vodOnlineFetchedCid = -1;
    // P2-7 中央胶囊提示去重防抖（同文案 3s 内不重复弹）
    private String lastCenterHintText;
    private long lastCenterHintAt;

    private View episodePanel;
    private View episodeScroll;
    private LinearLayout episodeList;
    private TextView tvEpisodeEmpty;
    /** impl-pgc-sections P1-2：面板标题行（选集（N）/系列（N）/花絮（N）计数文案）。 */
    private TextView tvEpisodePanelTitle;
    /** 当前 tab：0=选集 1=系列 2=花絮。官方 off_player_ui dump：选集初始即 selected=true。 */
    private int selectedTab = 0;
    /**
     * impl-pgc-sections P1-1：面板当前展示的内容所属 tab（-1=面板收起/未展示）。
     * 与 selectedTab（tab 高亮）分离：toggle 语义判定「重复点当前已展开的同一 tab 才收起」
     * 依据本字段——点任一 tab 恒展示该 tab 内容，仅本字段==所点 tab 且面板展示中才收起。
     */
    private int panelContentTab = -1;
    /** 剧集列表（VOD 多 P = pages；单 P/PGC/直播为空 → 官方空态）。 */
    private List<Models.Page> episodePages;
    private int currentEpisodeIndex = -1;

    // PGC 选集（GM-059 扩展）：season_id → fetchPgcSeasonDetail → episodes，
    // 与 VOD episodePages 并行的数据源（选集面板复用同一套 UI，切集走 PGC 播放路径）。
    /** PGC 季编号（EXTRA_SEASON_ID；<=0 = 无选集数据源 → 面板空态，不拉取）。 */
    private long seasonId;
    /** PGC 剧集列表（按需拉取；空/未拉取 → 面板空态，不阻塞播放）。 */
    private List<Episode> pgcEpisodes;
    /** 已加载剧集列表的季编号（0=未加载；切集/切清晰度重启播放时防重复拉取）。 */
    private long pgcEpisodesLoadedSeason;
    /** 剧集列表请求在途（防重入）。 */
    private boolean pgcEpisodesFetching;
    /**
     * impl-pgc-sections P0-1：系列切季代际守卫。switchToSeason 发起时自增并捕获本代；
     * 异步 onSuccess/onError 仅当捕获代 == 当前代才落地。onNewIntent 换内容 / 再次切季
     * 自增即作废在途请求（避免晚到的旧季响应污染新季数据，与 schedulePgcEpisodeFetch
     * 的 fetchSeason!=seasonId 守卫互补——本守卫覆盖「切季在途时再次切季/换内容」）。
     */
    private int seasonSwitchGen = 0;
    /**
     * 季详情缓存（追番状态/季列表/花絮分组/剧集定位数据源：type、seasons、section 等）。
     * schedulePgcEpisodeFetch 成功即缓存（即使 episodes 为空也缓存详情）；
     * onNewIntent 切内容时复位。
     */
    private Models.PgcSeasonDetail pgcSeasonDetail;

    // 封面预览页（GM-038：仅 VOD；OK 进入播放、BACK 返回）
    private View previewOverlay;
    private ImageView previewCover;
    private TextView tvPreviewTitle;
    private TextView tvPreviewDesc;
    /** gaps4-p1 G-18：预览页在线人数行（官方「300+人正在看」；VOD 空态隐藏）。 */
    private TextView tvPreviewOnline;
    /** gaps4-p1 G-18：预览页 UP 行（view 接口 owner.name）。 */
    private TextView tvPreviewUp;
    private View btnPreviewPlay;
    private boolean previewShowing;
    /** 预览页数据（fetchView 结果；进入播放时复用）。 */
    private Models.ViewData previewData;

    // 长按 OK（设置面板「全屏长按【OK】效果」：1=二倍速（默认）/ 0=一键三连；
    // 对应官方菜单 58 子菜单 5801 二倍速 / 5802 一键三连，默认二倍速——
    // 官方 TvPreferenceHelper.getLongPressOkAction 默认 1 且归一化到 {1,2}）
    private boolean okSpeedBurst;
    private boolean okLongPressFired;
    private long okPressTime;
    private final Runnable okLongPressRunnable = new Runnable() {
        @Override
        public void run() {
            okLongPressFired = true;
            triggerOkLongPress();
        }
    };

    private final Runnable menuLongPressRunnable = new Runnable() {
        @Override
        public void run() {
            if (!menuLongPressFired) {
                menuLongPressFired = true;
                toggleMenu();
            }
        }
    };

    // 直播状态
    private boolean isLive;
    private long roomId;
    /** FLV 已尝试过播放（media3 无 FLV 提取器，失败后自动降级 HLS）。 */
    private boolean liveFlvAttempted;
    /** FLV 备用 CDN 已尝试（主 CDN 失败先换备用 CDN，再失败才降级 HLS）。 */
    private boolean liveFlvBackupTried;
    private boolean liveHlsAttempted;
    /** impl-live-menu：直播广场跳转返回后的焦点恢复标志（MENU_LIVE_SQUARE 点击置位，
     *  onResume 消费——把焦点交还给跳转来源项「直播广场」，见该处注释）。 */
    private boolean liveSquareReturnFocusPending;

    /** 视频时长（秒，view 接口）：决定弹幕 seg.so 段数，避免越界请求。 */
    private long videoDurationSec;
    /** 渐进加载已收到的弹幕段合计（仅统计/日志）。 */
    private final List<DanmakuItem> danmakuAccum = new ArrayList<>();

    // aid 解析（ViewData 无 aid 字段；弹幕/评论需要 aid，intent 未传时经 view 接口解析）
    private boolean aidResolving;
    private long resolvedAid = -1;
    private final List<BiliClient.Callback<Long>> aidWaiters = new ArrayList<>();
    private OkHttpClient auxHttp; // 辅助请求（aid 解析 / 直播 HLS 地址）

    // 叠层淡出
    private final Runnable overlayHideRunnable = new Runnable() {
        @Override
        public void run() {
            hideOverlay();
        }
    };
    /**
     * fix-overlay-auto-hide：控制条自动隐藏——showMenu 显示后 3s 无按键活动收起
     * （对齐官方 TV 播放器；旧缺陷：menuVisible=true 时 scheduleOverlayHide/hideOverlay
     * 双双早退且 showMenu 不排定任何回调，控制条唤出后永不自动隐藏）。
     * 模态（设置面板/选集面板/弹幕设置 overlay）打开期间保持显示并周期重排，
     * 关闭后自然恢复隐藏。
     */
    private final Runnable menuHideRunnable = new Runnable() {
        @Override
        public void run() {
            if (!menuVisible) {
                return;
            }
            if (isMenuModalOpen()) {
                handler.postDelayed(this, MENU_AUTO_HIDE_DELAY_MS); // 模态期间不隐藏，周期复查
                return;
            }
            hideMenu();
        }
    };
    private final Runnable hintHideRunnable = new Runnable() {
        @Override
        public void run() {
            if (hintView != null) {
                hintView.animate().alpha(0f).setDuration(250).withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (hintView != null) {
                            hintView.setVisibility(View.GONE);
                        }
                    }
                }).start();
            }
        }
    };

    // 音频焦点：前台持有 GAIN 焦点；失去焦点暂停，重新获得时恢复（仅当失去前处于播放态）
    @Nullable
    private AudioManager audioManager;
    @Nullable
    private AudioFocusRequest audioFocusRequest; // API 26+；API 24/25 走旧 API
    private boolean hasAudioFocus;
    private boolean resumeOnFocusGain;
    private final AudioManager.OnAudioFocusChangeListener audioFocusListener =
            new AudioManager.OnAudioFocusChangeListener() {
                @Override
                public void onAudioFocusChange(int focusChange) {
                    handleAudioFocusChange(focusChange);
                }
            };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private String bvid;
    /** >0 表示会员专享内容（pgc），走 /pgc/player/web/playurl。 */
    private long epId;
    /** 本次请求的目标清晰度（用于 DASH 选流与回退提示）。 */
    private int requestedQn;
    /**
     * 会话级「实际生效清晰度」（0=尚无 playurl 回调落地）：四处 playurl 回调
     * （prepareDash/durl/pgc/pgcDurl）以实际生效档回写。面板 ✓ / 底栏标签 /
     * 右上角标签统一经 {@link #displayQuality()} 读取（GM-057 对齐官方：右上
     * 清晰度角标已移除，仅余面板 ✓ 与底栏标签两处）；Prefs 始终保留用户请求
     * 偏好（audit-quality-silent 方案 A：不回写钳回值——用户仍偏好请求档，
     * 对支持该档的下一个视频照常生效）。
     */
    private int actualQualityQn;
    /**
     * 当前源支持的清晰度档（playurl accept_quality；null/empty=未知）：四处 playurl
     * onSuccess 回调开头经 {@link #noteSourceAcceptQuality(Models.PlayurlData)} 回写；
     * 换内容/切集/重发 playurl 的入口先复位 null（新 playurl 在途或 onError 时面板
     * 退回全 6 档），新源数据到达后回填。清晰度面板经 {@link #qualityListFor(List, int)}
     * 按源过滤行（官方 setting_4k_dec 口径：仅展示当前视频支持的清晰度档，见官方
     * decoded strings.xml:754（setting_4k_dec））。
     */
    private volatile List<Integer> sourceAcceptQuality;
    // ---- 设备硬解能力（DASH 选流过滤，见 pickDashVideo）----
    /** 能力位扫描失败哨兵值：选流完全不过滤，保持旧行为。 */
    private static final int HW_CAPS_UNKNOWN = -1;
    private static final int HW_CAP_AVC = 0x1;  // video/avc 硬解
    private static final int HW_CAP_HEVC = 0x2; // video/hevc 硬解
    private static final int HW_CAP_AV01 = 0x4; // video/av01 硬解
    /** 懒加载缓存：设备视频硬解能力位集合（一次性构建，见 scanHwVideoCaps）。 */
    private int hwVideoCapsCache = HW_CAPS_UNKNOWN;
    /**
     * 懒加载缓存：设备视频软解能力位集合（一次性构建，见 scanSwVideoCaps）。
     * 与硬解扫描对称（API 29+ isHardwareAccelerated()==false；API 21–28 按
     * OMX.google./c2.android. 组件名判定）。语义差异：扫描成功但 0 位=「设备
     * 无视频软解组件」是有效结论（软解兜底不成立），不归一化为 UNKNOWN；
     * 仅扫描异常才 UNKNOWN（调用方按无实证处理）。
     */
    private int swVideoCapsCache = HW_CAPS_UNKNOWN;
    // ---- fix-4003 解码失败自动降级（见 handleDecoderFailureFallback）----
    /**
     * 单次播放会话自动降级预算（reviewer 门禁项：一次失败=一次消耗）：预算在
     * 失败入口 handleDecoderFailureFallback 计数，同一失败的级联修复链（同档
     * 换编码/降档/重拉失败续降）不重复计数；超限显示错误页（用户可手动重试/
     * 切档）。级联长度由清晰度阶梯严格递减天然限界，防 flaky 设备无限降级循环。
     * package-private 供 PlayerDecoderFallbackSessionTest 单测。
     */
    static final int MAX_DECODER_FALLBACK_ACTIONS = 4;
    /**
     * 降级会话状态（预算计数 + 运行时不稳定编码黑名单）：与 Activity 实例无关的
     * 纯对象，可直接单测；复位语义见 {@link DecoderFallbackSession}。
     */
    private final DecoderFallbackSession decoderFallbackSession = new DecoderFallbackSession();
    /** 最近一次 prepare 是否走 DASH 路径（决定降级动作能否走同档换编码分支）。 */
    private boolean lastPrepareWasDash;
    /**
     * 本次 prepare 实际选中轨的能力位（prepareDash 回写）：失败 Format 的 codecs
     * 为 null/未识别时 capBitOfCodec=0 黑名单不生效，以此兜底识别失败编码族。
     */
    private int lastPickedVideoCapBit;
    /**
     * playurl 请求代际守卫：每次发起 playurl 请求（含 durl 回调创建，创建即发起）自增；
     * 回调执行时 gen != playUrlGen 直接丢弃——多次请求交错（快速切清晰度/切集/停滞重拉）时，
     * 旧请求的迟到回调不得覆盖新请求的状态，也不得误置 fetching。
     * DASH 选流副作用（降档/软解回退）改由 {@link DashPickResult} 随调用返回，不再有实例字段。
     */
    private long playUrlGen;
    /**
     * card/view_v2 代际守卫（gated 数据层）：换内容（onNewIntent）与切集
     * （cid 变更）时自增；STATE_READY 拉取时捕获代，回调代不符/页面销毁
     * 即丢弃。viewV2IssuedKey 按代+card_type+object_id 去重——同一内容
     * 多次 READY 至多拉一次；无 key 时 BiliClient 门控不发请求，issuedKey
     * 仍占位防重复判定（保持现状不显示）。
     */
    private long viewV2Gen;
    private String viewV2IssuedKey;
    /**
     * 最近一次 view_v2 响应（39/53 只解析存字段不消费，59 不建消费入口）；
     * 仅 42 的 ugc_ext.up_ext.live_room roomId 经 openLiveFromEndPage 路由。
     */
    private Models.AutoPlayCard lastViewV2Card;
    // 907 片头/片尾：TV playurl clip 与现有流请求并行拉取；陈旧判据用内容键
    // （ClipFetchGate type|object_id|cid），降档/回退自增 playUrlGen 不误杀
    // 在途 clip 回调；复位只清当前内容状态（不写 pendingRestore*、不失效恢复意图）。
    private Models.Clip currentClip;
    private ClipSkipLogic.Tracker clipTracker;
    private final ClipSkipLogic.ClipFetchGate clipFetchGate = new ClipSkipLogic.ClipFetchGate();
    private final java.util.Map<String, Models.Clip> clipCache = new java.util.HashMap<>();
    /** 起播后一次性格式日志：代际计数 + 待执行回调（防切档后旧日志迟到）。 */
    private long formatLogGen;
    @Nullable
    private Runnable pendingFormatLog;
    private boolean fetching;

    // CDN 停滞检测：主地址长时间无进度/持续缓冲时切备用地址
    @Nullable
    private String currentUrl;
    @Nullable
    private String fallbackUrl;
    private int stallTicks;
    private int bufferingTicks;
    private int stallRetries;
    private long currentCid;
    private long lastPosition = -1;
    /**
     * fix-stall-respect-pause：用户意图暂停标志。仅 togglePlayPause 手动暂停置位、
     * 手动播放清零；startPlaybackFlow（新内容入口）复位——换内容是新起播意图，
     * 不得沿用旧暂停。
     * 系统侧 pause 一律不置位（showLoading 加载、showError/showVipRequired 错误与受限、
     * onPreviewEnded 试看结束、pauseForLifecycle 退后台、pauseForFocus 音频焦点、
     * 停滞重试耗尽）——它们不是用户意图，停滞自愈重取后仍须照常自动续播。
     *
     * fix-pause-hud P2-1/P2-2：restartPlayback（切清晰度/切线路/切集）与 enterPlayback
     * （错误态「重试」）不再复位本标志——它们不是显式起播意图：暂停态（本标志=true）下
     * 切清晰度/切线路/重试均须保持暂停。显式起播仅由 togglePlayPause 播放分支与
     * 预览页入口（预览 OK 键 / PREVIEW_PLAY 按钮）复位；直播重取仍复位（既有语义）。
     */
    private boolean userPaused;

    // ---------------------------------------------------------------- DLNA 投屏直链

    /** 投屏直链播放 URL（EXTRA_PLAY_URL）；非空 = 直链模式（startDirectUrlFlow）。
     *  volatile：主线程写（onCreate/onNewIntent），cast 桥 castCurrentUri 供
     *  服务 HTTP 线程读（avPlay 判内容是否切换）。 */
    private volatile String directPlayUrl;

    // cast 桥状态快照：1Hz progressTick（应用线程）写，cast 轮询线程只读 volatile。
    // media3 ExoPlayer 强制应用线程访问（ExoPlayerImpl.verifyApplicationThread 会
    // 对非创建线程抛 IllegalStateException），cast 侧 1Hz 轮询容忍一个 tick 滞后。
    private volatile long castCachedPositionMs;
    private volatile long castCachedDurationMs;
    private volatile String castCachedTransportState = DlnaProtocol.STATE_STOPPED;

    /**
     * 投屏控制点桥（DlnaCastService 1Hz 轮询 / SOAP 指令）：仅直链模式注册
     * （attach/detach 见 startDirectUrlFlow / onDestroy）。指令经 handler.post
     * 转 ExoPlayer；状态读取走 {@link #castCachedPositionMs} 等快照（应用线程
     * 1Hz 刷新），映射 DLNA 词汇。
     */
    private final CastPlaybackBridge.Controller castController =
            new CastPlaybackBridge.Controller() {
        @Override
        public void castPlay() {
            // DEF-1：DLNA Play=播放意图。IDLE/ENDED（Stop 后/播完）→ replay
            // （重新 prepare 直链，从 0 起）；否则 resume。只 setPlayWhenReady
            // 对 IDLE 播放器无效（无媒体），是 DEF-1 变体②③ no-op 的另一半根因。
            // 注：匿名内部类内 this 指 Controller，须显式外部类限定。
            handler.post(PlayerActivity.this::resumeOrReplayDirectUrl);
        }

        @Override
        public void castPause() {
            handler.post(() -> {
                if (player != null) {
                    player.setPlayWhenReady(false);
                }
            });
        }

        @Override
        public void castStop() {
            handler.post(() -> {
                if (player != null) {
                    player.stop();
                }
            });
        }

        @Override
        public void castSeek(long positionMs) {
            handler.post(() -> {
                if (player != null) {
                    player.seekTo(Math.max(0, positionMs));
                }
            });
        }

        @Override
        public long castPositionMs() {
            return castCachedPositionMs;
        }

        @Override
        public long castDurationMs() {
            return castCachedDurationMs;
        }

        @Override
        public String castTransportState() {
            return castCachedTransportState;
        }

        @Override
        public String castCurrentUri() {
            // 服务侧 avPlay 判「Set 是否换了新直链」的依据（主线程写
            // directPlayUrl，服务线程读——字段已 volatile）。
            return directPlayUrl;
        }
    };

    /**
     * DEF-1：DLNA Play 意图落点（cast 桥 {@code castPlay} 与 onNewIntent
     * 同 URL cast 特判共用；主线程调用——读 player 状态）。播放器为空或
     * IDLE/ENDED（Stop 后 / 自然播完）→ replay 语义：重新 prepare 直链
     * （{@link #startDirectUrlFlow()}，从 0 起播）；否则 resume 语义：清
     * 用户暂停意图（userPaused——否则遥控器暂停态下控制层逻辑会再次压停）
     * 并 setPlayWhenReady(true)。
     */
    private void resumeOrReplayDirectUrl() {
        if (player == null) {
            startDirectUrlFlow();
            return;
        }
        int playbackState = player.getPlaybackState();
        if (playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED) {
            startDirectUrlFlow();
            return;
        }
        userPaused = false;
        player.setPlayWhenReady(true);
        android.util.Log.i(TAG, "cast play intent: resume direct url playback");
    }
    private static final int STALL_TICKS_THRESHOLD = 12;
    private static final int BUFFERING_TICKS_THRESHOLD = 15;

    private final Runnable progressTick = new Runnable() {
        @Override
        public void run() {
            updateProgress();
            cacheCastPlayerState();
            handler.postDelayed(this, 1000L);
        }
    };

    /**
     * cast 桥状态快照刷新：由 1Hz progressTick 在应用线程调用（media3 要求
     * ExoPlayer 访问限创建线程）。player 为空时回落 STOPPED/0 默认值。
     */
    private void cacheCastPlayerState() {
        // DEF-4：player 为空或 IDLE（Stop 后）快照归零——media3 IDLE 态
        // getCurrentPosition() 可能仍返回旧位置（实测 Stop 后控制点查得
        // RelTime 00:05:00），显式置 0 保证 castPositionMs 在 IDLE 态返回
        // 0；服务侧 poller 另有 STOPPED 态不覆盖闸门，两层独立生效。
        if (player == null || player.getPlaybackState() == Player.STATE_IDLE) {
            castCachedPositionMs = 0;
            castCachedDurationMs = 0;
            castCachedTransportState = DlnaProtocol.STATE_STOPPED;
            return;
        }
        castCachedPositionMs = Math.max(0, player.getCurrentPosition());
        long dur = player.getDuration();
        castCachedDurationMs = dur == C.TIME_UNSET ? 0 : Math.max(0, dur);
        castCachedTransportState = mapCastTransportState(
                player.getPlaybackState(), player.getPlayWhenReady());
    }

    /** media3 播放状态 → DLNA TransportState 词汇映射。 */
    private static String mapCastTransportState(int playbackState, boolean playWhenReady) {
        if (playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED) {
            return DlnaProtocol.STATE_STOPPED;
        }
        if (playbackState == Player.STATE_BUFFERING) {
            return playWhenReady
                    ? DlnaProtocol.STATE_TRANSITIONING
                    : DlnaProtocol.STATE_PAUSED_PLAYBACK;
        }
        return playWhenReady
                ? DlnaProtocol.STATE_PLAYING
                : DlnaProtocol.STATE_PAUSED_PLAYBACK;
    }

    /**
     * fix-resume-server-history：服务端观看历史周期上报任务（约
     * {@link #HISTORY_REPORT_INTERVAL_MS} 周期）。任务体每次执行都重判全部门控
     * （player/直播/PGC/登录态/aid/cid/position/秒数去重，见
     * {@link #reportHistoryProgressNow()}）——重选档/切集/停滞重取无需重置；
     * onDestroy 的 removeCallbacksAndMessages(null) 后不再自排。
     */
    private final Runnable historyReportTick = new Runnable() {
        @Override
        public void run() {
            reportHistoryProgressNow();
            handler.postDelayed(this, HISTORY_REPORT_INTERVAL_MS);
        }
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Prefs.init(this);
        // TRI-02 5205：开记忆 → 恢复上次弹幕开关；关记忆 → 恒默认开启。
        danmakuEnabled = Prefs.resolveInitialDanmakuEnabled(
                Prefs.getDanmakuSwitchSave(), Prefs.getDanmakuSwitchPersisted());
        AuthSession.init(this);
        // impl-follow-tv-auth：TV 凭据存储初始化（幂等；LoginActivity TV 扫码登录已
        // init 过则直接复用）。追番项的 TvAuthStore.isValid/accessKey 守卫依赖它——
        // 未经 LoginActivity 直达播放页时未 init 会令守卫恒 false（isValid 对未 init
        // 安全返回 false，不抛异常），此处 init 保证凭据可用时必能读到。
        TvAuthStore.init(this);
        setContentViewScaled(R.layout.activity_player);
        enterImmersive();

        playerView = findViewById(R.id.player_view);
        titleView = findViewById(R.id.tv_player_title);
        centerState = findViewById(R.id.center_state);
        playerProgress = findViewById(R.id.player_progress);
        stateText = findViewById(R.id.tv_player_state);
        retryButton = findViewById(R.id.btn_player_retry);
        vipLoginButton = findViewById(R.id.btn_vip_login);

        // 播放增强控件：弹幕/评论面板/提示/直播标识/叠层
        danmakuView = findViewById(R.id.danmaku_view);
        commentPanel = findViewById(R.id.comment_panel);
        hintView = findViewById(R.id.tv_player_hint);
        liveBadge = findViewById(R.id.tv_live_badge);
        liveDanmakuOverlay = findViewById(R.id.live_danmaku_overlay);
        // impl-live-chat-column：右侧聊天列接线（XML 初始 gone；仅 isLive 置 VISIBLE——
        // applyLiveInfoBlockUi 收口）。LinearLayoutManager stackFromEnd=true：消息自底端
        // 起排、新消息自动锚定底部（聊天日志语义）；适配器 attach 驱动 flush 后滚底。
        // 不入 DPAD 焦点链、滚底纯程序化不抢焦点。注意：XML 的 focusable="false"
        // 对 RecyclerView 无效——androidx.recyclerview 1.3.2 构造器内部调
        // setFocusableInTouchMode(true)，View.setFocusableInTouchMode(true) 又连带
        // setFocusable(true)，运行时把 XML 声明翻回可聚焦（v41 真机实证：直播态首个
        // DPAD_DOWN 焦点被聊天列吸收、菜单唤不出）。故必须在代码里显式去焦。
        liveChatColumn = findViewById(R.id.live_chat_column);
        liveChatList = findViewById(R.id.live_chat_list);
        liveChatTitle = findViewById(R.id.liveChatTitle);
        if (liveChatList != null) {
            // 代码级去焦（构造器覆盖 XML 后的唯一可靠手段）：容器与后代全部不持焦。
            liveChatList.setFocusable(false);
            liveChatList.setFocusableInTouchMode(false);
            liveChatList.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            liveChatAdapter = new LiveChatAdapter();
            liveChatAdapter.attach(liveChatList);
            LinearLayoutManager chatLm = new LinearLayoutManager(this);
            chatLm.setStackFromEnd(true);
            liveChatList.setLayoutManager(chatLm);
            liveChatList.setAdapter(liveChatAdapter);
        }
        topBar = findViewById(R.id.top_bar);
        bottomBar = findViewById(R.id.bottom_bar);
        // 评论面板宽度 = 设计画布宽一半（面板在 ScaledLayout 画布内，
        // 必须按画布 1280px 计算而非物理屏宽，否则电视上会超出画布）
        if (commentPanel != null && commentPanel.getLayoutParams() != null) {
            commentPanel.getLayoutParams().width = UiScale.DESIGN_W_PX / 2;
        }

        // ===== P0 播放器 UI 复刻（player-p0）：顶栏信息行/底部控制区/预览页/设置面板 =====
        playerSubTitle = findViewById(R.id.player_sub_title);
        tvPlayerEpisode = findViewById(R.id.tv_player_episode);
        tvPlayerScore = findViewById(R.id.tv_player_score);
        vInfoDivider = findViewById(R.id.v_info_divider);
        tvPlayerOnline = findViewById(R.id.tv_player_online);
        tvPlayerUp = findViewById(R.id.tv_player_up);

        // VIP 试看叠层（GM-043）：纯展示，不抢焦点（OK/BACK 仍由 Activity 派发）
        vipPreviewOverlay = findViewById(R.id.vip_preview_overlay);
        // 试看结束引导卡：同上纯展示不抢焦点，OK/BACK 由 Activity 按键路由消费
        previewEndOverlay = findViewById(R.id.preview_end_overlay);

        btnIconNext = findViewById(R.id.btn_icon_next);
        btnIconDanmaku = findViewById(R.id.btn_icon_danmaku);
        btnIconQuality = findViewById(R.id.btn_icon_quality);
        btnIconSpeed = findViewById(R.id.btn_icon_speed);
        btnIconSettings = findViewById(R.id.btn_icon_settings);

        playStateButton = findViewById(R.id.btn_play_state);
        seekBar = findViewById(R.id.player_seek_bar);

        btnMenuNext = findViewById(R.id.btn_menu_next);
        btnMenuDanmaku = findViewById(R.id.btn_menu_danmaku);
        ivMenuDmIcon = findViewById(R.id.iv_menu_dm_icon);
        tvMenuDmLabel = findViewById(R.id.tv_menu_dm_label);
        playerMenuRow = findViewById(R.id.player_menu_row);
        playerMenuRow2 = findViewById(R.id.player_menu_row2);
        btnMenuQuality = findViewById(R.id.btn_menu_quality);
        tvMenuQualityLabel = findViewById(R.id.tv_menu_quality_label);
        btnMenuSpeed = findViewById(R.id.btn_menu_speed);
        tvMenuSpeedLabel = findViewById(R.id.tv_menu_speed_label);
        btnMenuSettings = findViewById(R.id.btn_menu_settings);
        btnMenuShare = findViewById(R.id.btn_menu_share);
        btnMenuLiveSquare = findViewById(R.id.btn_menu_live_square);
        // impl-watch-on-phone：「用手机看」须在 wireMenuControls()（构建 menuRow2Items
        // 数组并逐项 setClick）之前完成赋值——同 fix-booking-wiring-order 契约。
        btnMenuWatchPhone = findViewById(R.id.btn_menu_watch_phone);
        btnMenuLike = findViewById(R.id.btn_menu_like);
        tvMenuLikeLabel = findViewById(R.id.tv_menu_like_label);
        btnMenuDisliked = findViewById(R.id.btn_menu_disliked);
        btnMenuReport = findViewById(R.id.btn_menu_report);
        // TRI-33：直播「更多」(46) 须在 wireMenuControls()（构建 liveMenuRow2Items
        // 引用）之前赋值——同 fix-booking-wiring-order 契约。
        btnMenuMore = findViewById(R.id.btn_menu_more);
        btnMenuCoin = findViewById(R.id.btn_menu_coin);
        tvMenuCoinLabel = findViewById(R.id.tv_menu_coin_label);
        btnMenuFav = findViewById(R.id.btn_menu_fav);
        tvMenuFavLabel = findViewById(R.id.tv_menu_fav_label);
        btnMenuFollow = findViewById(R.id.btn_menu_follow);
        tvMenuFollowLabel = findViewById(R.id.tv_menu_follow_label);
        // TRI-29/13：行2 末尾「线路」「播放列表」须在 wireMenuControls()（构建
        // menuRow2Items 数组并逐项 setClick）之前完成赋值——同 fix-booking-wiring-order
        // 契约，字段为 null 时 setClick 静默跳过 → 无 listener。
        btnMenuLine = findViewById(R.id.btn_menu_line);
        btnMenuPlaylist = findViewById(R.id.btn_menu_playlist);
        // fix-booking-wiring-order：「开播提醒」菜单项必须在本块（wireMenuControls()
        // 之前）完成赋值——wiring 构建 menuRow2Items 数组并逐项 setClick，字段为 null
        // 时旧 setClick 静默跳过 → 无 listener + 焦点环跳过 null 项（verify-v58 实测：
        // 按钮可见但 CENTER 无效、焦点两向跳过、视图树无 C 标志）。结束页钮仍留在下方
        // impl-live-booking 块（赋值后即时内联接线，无顺序依赖）。
        btnMenuLiveBooking = findViewById(R.id.btn_menu_live_booking);
        tvMenuLiveBookingLabel = findViewById(R.id.tv_menu_live_booking_label);

        tvTimeCurrent = findViewById(R.id.tv_time_current);
        tvTimeTotal = findViewById(R.id.tv_time_total);

        btnTabEpisodes = findViewById(R.id.btn_tab_episodes);
        btnTabSeries = findViewById(R.id.btn_tab_series);
        btnTabExtras = findViewById(R.id.btn_tab_extras);
        tvTabEpisodes = findViewById(R.id.tv_tab_episodes);
        tvTabSeries = findViewById(R.id.tv_tab_series);
        tvTabExtras = findViewById(R.id.tv_tab_extras);


        episodePanel = findViewById(R.id.player_episode_panel);
        episodeScroll = findViewById(R.id.player_episode_scroll);
        episodeList = findViewById(R.id.player_episode_list);
        tvEpisodeEmpty = findViewById(R.id.tv_episode_empty);
        tvEpisodePanelTitle = findViewById(R.id.tv_episode_panel_title);

        previewOverlay = findViewById(R.id.preview_overlay);
        previewCover = findViewById(R.id.preview_cover);
        tvPreviewTitle = findViewById(R.id.tv_preview_title);
        tvPreviewDesc = findViewById(R.id.tv_preview_desc);
        tvPreviewOnline = findViewById(R.id.tv_preview_online);
        tvPreviewUp = findViewById(R.id.tv_preview_up);
        btnPreviewPlay = findViewById(R.id.btn_preview_play);

        // P1-3 选项面板 / P2-10 中央暂停图标 / P2-11 加载黑底与文案
        optionPanelOverlay = findViewById(R.id.option_panel_overlay);
        optionPanelList = findViewById(R.id.option_panel_list);
        tvOptionPanelTitle = findViewById(R.id.tv_option_panel_title);
        // TRI-33 直播「更多」子面板（须在 wireMenuControls 之前绑定，同反馈面板契约）
        liveMorePanelOverlay = findViewById(R.id.live_more_panel_overlay);
        liveMorePanelList = findViewById(R.id.live_more_panel_list);
        tvLiveMorePanelTitle = findViewById(R.id.tv_live_more_panel_title);
        // TRI-07/06 反馈面板（须在 wireMenuControls 之前绑定：MENU_DISLIKED/
        // MENU_REPORT 点击链依赖 btnMenuDisliked/btnMenuReport 已赋值）
        feedbackPanelOverlay = findViewById(R.id.feedback_panel_overlay);
        feedbackPanelList = findViewById(R.id.feedback_panel_list);
        tvFeedbackPanelTitle = findViewById(R.id.tv_feedback_panel_title);
        tvFeedbackPanelSubtitle = findViewById(R.id.tv_feedback_panel_subtitle);
        tvFeedbackPanelStatus = findViewById(R.id.tv_feedback_panel_status);
        btnFeedbackRetry = findViewById(R.id.btn_feedback_retry);
        pauseCenterIcon = findViewById(R.id.iv_pause_center);
        loadingScrim = findViewById(R.id.loading_scrim);
        tvPlayerLoading = findViewById(R.id.tv_player_loading);

        // 设置面板（官方右侧 268x43 行式）：程序化挂到根容器右上，默认隐藏
        FrameLayout root = findViewById(R.id.root_player);
        if (root != null) {
            settingsPanel = new PlayerSettingsPanel(this, settingsListener);
            FrameLayout.LayoutParams splp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.END | Gravity.TOP);
            splp.rightMargin = canvasPx(48);  // 官方右边距 48px（画布 1280 → 面板 x=964）
            splp.topMargin = canvasPx(40);  // 官方标题 y48（容器顶 40 + 标题内边距 8）
            root.addView(settingsPanel, splp);
            settingsPanel.setVisibility(View.GONE);
        }
        // TRI-04/34 902「视频信息」浮层：程序化构建（同设置面板右侧行式口径），默认 GONE。
        buildVideoInfoOverlay();

        // impl-share「分享」右侧抽屉面板：dialog_share.xml 程序化 inflate 挂根容器
        // （activity_player.xml 写范围仅菜单项），默认 GONE。
        // 按键路由经 onKeyDown shareOpen 分支等价实现（官方独立 Dialog 语义）。
        FrameLayout shareRoot = findViewById(R.id.root_player);
        if (shareRoot != null) {
            shareOverlay = LayoutInflater.from(this)
                    .inflate(R.layout.dialog_share, shareRoot, false);
            shareRoot.addView(shareOverlay, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            shareOverlay.setVisibility(View.GONE);
            shareQrImage = shareOverlay.findViewById(R.id.share_qr_image);
        }

        // impl-watch-on-phone「用手机看」居中面板：dialog_watch_phone.xml 程序化
        // inflate 挂根容器（同分享面板方式，activity_player.xml 写范围仅
        // 菜单项），默认 GONE。按键路由经 onKeyDown watchPhoneOpen 分支等价实现
        // （官方独立 Dialog 语义）。
        FrameLayout watchPhoneRoot = findViewById(R.id.root_player);
        if (watchPhoneRoot != null) {
            watchPhoneOverlay = LayoutInflater.from(this)
                    .inflate(R.layout.dialog_watch_phone, watchPhoneRoot, false);
            watchPhoneRoot.addView(watchPhoneOverlay, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            watchPhoneOverlay.setVisibility(View.GONE);
            watchPhoneQrImage = watchPhoneOverlay.findViewById(R.id.watch_phone_qr_image);
            watchPhoneUrlView = watchPhoneOverlay.findViewById(R.id.watch_phone_dialog_url);
        }

        // fix-tv-login-cta「追番需要 TV 端登录」引导面板：dialog_tv_login.xml 程序化
        // inflate 挂根容器（同分享面板方式，activity_player.xml 写范围仅菜单项），
        // 默认 GONE。按键路由经 onKeyDown tvLoginDialogOpen 分支等价实现（官方 Dialog 语义）。
        FrameLayout tvLoginRoot = findViewById(R.id.root_player);
        if (tvLoginRoot != null) {
            tvLoginDialogOverlay = LayoutInflater.from(this)
                    .inflate(R.layout.dialog_tv_login, tvLoginRoot, false);
            tvLoginRoot.addView(tvLoginDialogOverlay, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            tvLoginDialogOverlay.setVisibility(View.GONE);
            tvLoginDialogTitle = tvLoginDialogOverlay.findViewById(R.id.tv_login_dialog_title);
            btnTvLoginGo = tvLoginDialogOverlay.findViewById(R.id.tv_login_go);
            btnTvLoginLater = tvLoginDialogOverlay.findViewById(R.id.tv_login_later);
            if (btnTvLoginGo != null) {
                btnTvLoginGo.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        onTvLoginDialogGo();
                    }
                });
            }
            if (btnTvLoginLater != null) {
                btnTvLoginLater.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        closeTvLoginDialog();
                    }
                });
            }
        }

        // P2 弹幕设置全屏 overlay（官方 0x7f0c021f 形态）：dialog_danmaku_settings.xml 程序化
        // inflate 挂根容器（同分享面板方式），默认 GONE。分组/选项行由
        // initDanmakuSettingsOverlay 程序化构建（官方 RecyclerView adapter 的数据驱动等价）。
        // 按键路由经 onKeyDown dmSettingsOpen 分支等价实现（模态吞键）。
        FrameLayout dmRoot = findViewById(R.id.root_player);
        if (dmRoot != null) {
            dmSettingsOverlay = LayoutInflater.from(this)
                    .inflate(R.layout.dialog_danmaku_settings, dmRoot, false);
            dmRoot.addView(dmSettingsOverlay, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            dmSettingsOverlay.setVisibility(View.GONE);
            dmSettingsScroll = dmSettingsOverlay.findViewById(R.id.dm_settings_scroll);
            dmSettingsGroupContainer = dmSettingsOverlay.findViewById(R.id.dm_settings_group_container);
            // P0 修复（焦点锚点）：XML 根 focusable=false、选项行手动高亮（focusable=false），
            // overlay 内无任何可聚焦项——clearActivityFocus() 后默认焦点搜索会把焦点夺回图标行
            // 可点击项（verify-v39：btn_icon_next），performClick 吞掉 OK。此处给根置
            // focusable（含 InTouchMode 兜底）作为 overlay 内唯一稳定焦点锚点：
            // openDanmakuSettingsOverlay 的 post 守卫 requestFocus 落点。根不可点击
            // （XML clickable=false），OK 不会被其 performClick 消费，键事件照常冒泡到
            // Activity.onKeyDown dmSettingsOpen 分支。GONE 态自动不可持焦，不影响其它状态。
            dmSettingsOverlay.setFocusable(true);
            dmSettingsOverlay.setFocusableInTouchMode(true);
            initDanmakuSettingsOverlay();
        }

        // 点击/焦点接线（5 键菜单行 + 图标行 + 剧集 tab + 预览播放按钮）
        wireMenuControls();

        // Prefs 弹幕设置 → DanmakuView（VOD/直播通用；播放页启动即生效）
        applyDanmakuSettings();

        playerView.setUseController(false);

        Intent intent = getIntent();
        bvid = intent == null ? null : intent.getStringExtra(EXTRA_BVID);
        epId = longExtra(intent, EXTRA_EP_ID);
        seasonId = longExtra(intent, EXTRA_SEASON_ID);
        // DLNA 投屏直链入口：play_url 非空即直链模式（startDirectUrlFlow，
        // 跳过 bvid/pgc/live 流程；DlnaCastService 拉起时注入）
        directPlayUrl = intent == null ? null : intent.getStringExtra(EXTRA_PLAY_URL);
        String playTitle = intent == null ? null : intent.getStringExtra(EXTRA_PLAY_TITLE);
        // 直播入口：dev-ui 契约 live_room_id（>0 即直播）；兼容 room_id / type=live
        String type = intent == null ? null : intent.getStringExtra(EXTRA_TYPE);
        long liveRoomId = longExtra(intent, EXTRA_LIVE_ROOM_ID);
        if (liveRoomId <= 0) {
            liveRoomId = longExtra(intent, EXTRA_ROOM_ID);
        }
        isLive = TYPE_LIVE.equals(type) || liveRoomId > 0;
        roomId = liveRoomId;
        // 官方链路：入口卡片 live_ext 透传（仅 SearchActivity 搜索直播卡）；
        // Room/get_info 无此二字段，startLiveFlow 以此为准、online 仍取 get_info。
        serverChatTitle = intent == null ? null
                : intent.getStringExtra(EXTRA_LIVE_CHAT_TITLE);
        serverPopularityText = intent == null ? null
                : intent.getStringExtra(EXTRA_LIVE_POPULARITY_TEXT);
        // 直播飞行弹幕：DanmakuView 切墙上时钟模式（默认展示）；
        // 聊天列表（LiveDanmakuOverlay）默认关（原非官方「弹幕列表」入口已移除）。
        if (danmakuView != null) {
            danmakuView.setLiveMode(isLive);
        }
        if (liveDanmakuOverlay != null) {
            liveDanmakuOverlay.setVisibility(View.GONE);
        }
        // impl-live-info-block：直播页左下信息块 + 直播形态隐藏控件。XML 初始全
        // GONE（VOD/PGC 零影响）；下方 applyMenuVisibilityForContent →
        // applyLiveInfoBlockUi 按形态决定 VISIBLE/GONE（含错误态早退分支，同
        // impl-live-menu 口径）。null 守卫沿用 setMenuButtonVisible 风格。
        liveInfoBlock = findViewById(R.id.live_info_block);
        vLiveTitleBg = findViewById(R.id.vLiveTitleBg);
        tvLiveTitle = findViewById(R.id.tvLiveTitle);
        tvLiveArea = findViewById(R.id.tvLiveArea);
        vLiveHotDivider = findViewById(R.id.vLiveHotDivider);
        tvLiveHot = findViewById(R.id.tvLiveHot);
        // impl-live-end-page：直播结束页节点组（XML 初始 GONE，仅直播结束态置显）
        liveEndPage = findViewById(R.id.live_end_page);
        tvLiveEndTitle = findViewById(R.id.tvLiveEndTitle);
        btnLiveEndSquare = findViewById(R.id.btnLiveEndSquare);
        liveEndRecommendList = findViewById(R.id.live_end_recommend_list);
        if (btnLiveEndSquare != null) {
            // 与底栏「直播广场」菜单项同入口（官方 common_live_v2 type=41 →
            // LiveSquareActivity）；不收结束页，返回后 onResume 按
            // liveEndedPageShowing 恢复焦点到钮（placeLiveEndFocus）。
            btnLiveEndSquare.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openLiveSquareFromEndPage();
                }
            });
        }
        // impl-live-booking：开播提醒结束页 liveNotification 钮（底栏菜单项
        // btnMenuLiveBooking/tvMenuLiveBookingLabel 已前移至上方菜单按钮块——
        // fix-booking-wiring-order：必须在 wireMenuControls() 之前赋值）
        btnLiveEndBooking = findViewById(R.id.btnLiveEndBooking);
        tvLiveEndBookingLabel = findViewById(R.id.tvLiveEndBookingLabel);
        if (btnLiveEndBooking != null) {
            // 与底栏菜单项共用同一动作链（requestLiveBookingToggle）；官方结束页
            // liveNotification 钮同语义（关注/取关主播 src=402，见 BiliClient.
            // tvLiveBooking 取证注释）。
            btnLiveEndBooking.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    requestLiveBookingToggle();
                }
            });
        }
        playerProgressRow = findViewById(R.id.player_progress_row);
        playerTimeGroup = findViewById(R.id.player_time_group);
        playerTabRow = findViewById(R.id.player_tab_row);
        playerKeyHint = findViewById(R.id.player_key_hint);
        // impl-live-menu：起播前应用底栏菜单形态（直播=仅 弹幕/清晰度/设置/直播广场；
        // VOD/PGC=既有两行菜单完全复原）。置于下方参数校验 early-return 分支之前，
        // 错误态（roomId<=0 / 缺参）下菜单形态亦正确。
        applyMenuVisibilityForContent();
        long aidExtra = longExtra(intent, EXTRA_AID);
        if (aidExtra > 0) {
            resolvedAid = aidExtra;
        }
        String title = intent == null ? null : intent.getStringExtra(EXTRA_TITLE);
        if (directPlayUrl != null && TextUtils.isEmpty(title)) {
            title = playTitle; // 投屏模式：控制点 DIDL 标题（缺失时服务侧设备名占位）
        }
        if (!TextUtils.isEmpty(title)) {
            titleView.setText(title);
        }

        retryButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // 预览数据已加载则跳过预览页直接起播；否则重拉 view 数据
                if (previewData != null) {
                    enterPlayback();
                } else {
                    startPlaybackFlow();
                }
            }
        });
        vipLoginButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivityForResult(
                        new Intent(PlayerActivity.this, LoginActivity.class), REQ_LOGIN);
            }
        });

        if (isLive) {
            if (roomId <= 0) {
                showError(getString(R.string.player_missing_room));
                return;
            }
            liveBadge.setVisibility(View.VISIBLE);
        } else if (TextUtils.isEmpty(directPlayUrl) && TextUtils.isEmpty(bvid) && epId <= 0) {
            showError("缺少 bvid/ep_id/play_url 参数");
            return;
        }
        // fix-resume-playback：进入播放页一次性判定续播点（仅 VOD UGC；直播/试看/PGC
        // 不续播，见 computeResumePosition）。置于参数校验之后：错误路径不续播；
        // 首次 READY 的消费（applyResumeSeekIfNeeded）必然发生在本调用之后。
        computeResumePosition(intent);
        // impl-4k-surface-view：4K 直出 SurfaceView 的一次性决策（仅 Prefs 请求档=4K
        // 时启用）。置于参数校验之后：错误路径不启用；播放中途切 4K 不追溯（重进
        // 播放页生效），机制与风险见 applySurfaceViewFor4K 注释。
        applySurfaceViewFor4K();
        applyMirrorPlayback(); // 908 镜像：SurfaceView 决策后应用持久化翻转（新旧 playerView 均覆盖）
        buildPlayer();
        if (directPlayUrl != null) {
            startDirectUrlFlow();
        } else {
            startPlaybackFlow();
        }
        scheduleOverlayHide();
    }

    // ---------------------------------------------------------------- 播放器

    // ---------------------------------------------------------------- impl-4k-surface-view：4K SurfaceView 直出

    /**
     * impl-4k-surface-view：4K 播放切 SurfaceView 直出（硬件叠加层），绕过
     * TextureView 的 HWUI 合成瓶颈。
     *
     * <p>背景（TCL 55T7G 真机实测）：4K（3840x2160，OMX.MS.AVC.Decoder 硬解成立）
     * 时 SurfaceFlinger 视频层帧间隔 p50=24.2ms / p90=41.9ms / >33ms 占 24.6% /
     * max=191ms——解码正常、画面正常，瓶颈在「帧到屏」段：现渲染路径 TextureView
     * 每帧作为 GL 纹理由 HWUI 合成进窗口 buffer 再缩放，4K 填充率顶到 SoC 合成上限。
     * SurfaceView 让解码器直出独立硬件层，4K→屏 缩放交给 SurfaceFlinger 硬件
     * scaler，绕过 GPU 合成。同机官方「云视听小电视」4K 流畅，佐证瓶颈在我方路径。
     *
     * <p>为什么不能只改 XML surface_type：整个播放页包在 ScaledLayout（1024x576
     * 画布，scaleX/scaleY 缩放）里，而 SurfaceView 的 surface 由窗口框架按 View
     * 在窗口中的位置/尺寸定位、不跟随 View 的 scale 变换——留在画布内视频会停在
     * 未缩放位置（activity_player.xml 原注释即有「错位黑屏」实测记录）。故把新
     * PlayerView 挂到画布外的窗口 content 根。
     *
     * <p>遮挡处理（关键，enter/exit 一对）：SurfaceView 的 surface 默认在窗口
     * surface 之下，标准机制是 ViewRootImpl 用 transparent region 在窗口上「打洞」
     * 透出视频层；但厂商 ROM 打洞可能失效，此时窗口自身不透明像素会遮住视频 →
     * 黑屏。本页有三层不透明背景覆盖全窗口：① root_player 的
     * android:background=@color/black；② ScaledLayout.init() 的黑底填充（画布外
     * letterbox 填充色，16:9 屏上铺满不可见但像素不透明）；③ 主题
     * windowBackground=root_black（decor 层）。启用时三层全部置透明（记录原值，
     * {@link #restoreSurfaceViewBackgrounds()} 还原）：即使打洞失效，SurfaceFlinger
     * 按逐像素 alpha 合成窗口层时透明像素即透出下层视频层——第二条透出路径。
     *
     * <p>几何：视频层全窗口 MATCH_PARENT。画布恒 16:9、播放页 enterImmersive 隐藏
     * 系统栏全屏、电视屏亦 16:9 → 全窗口 surface 与缩放后画布视频区几何一致。
     * 风险：窗口非 16:9（系统栏侵占/异形屏）时与画布 UI 不对位（PlayerView 默认
     * FIT resize 会 letterbox），TV 场景可接受，列真机验证项。
     *
     * <p>z 序：显式不调用 setZOrderOnTop / setZOrderMediaOverlay（全项目零调用）——
     * SurfaceView surface 在窗口之后，窗口层 UI（弹幕/菜单/面板）天然合成在视频之上。
     *
     * <p>media3 1.3.1 实现事实（javap 自项目实际解析的 media3-ui-1.3.1.aar 验证）：
     * PlayerView 无运行时 setSurfaceType（1.4.0 才引入）；surface 类型构造期由
     * app:surface_type 属性决定，属性缺省默认值 = SurfaceView（三参构造
     * tableswitch default 分支 → new SurfaceView）。故直接 new 一个无 XML 属性的
     * PlayerView 即得 SurfaceView 形态。
     *
     * <p>门控：仅用户请求档为 4K（Prefs.getQuality()==QN_4K，起播前读取、无
     * effectiveQuality 的 VIP 钳位副作用）时启用；1080P 及以下保持 texture_view
     * 路径零回归。注：播放中途在清晰度面板切到 4K 不即时切换（onCreate 一次性
     * 决策），重进播放页生效——切换过程旧路径照常播 4K（仍 TextureView 合成），
     * 不崩不错位。
     *
     * <p>回退：任何 RuntimeException → 移除半成品实例、恢复原 texture_view 实例与
     * 三层背景、字段指回原实例，不阻断播放。
     */
    private void applySurfaceViewFor4K() {
        if (playerView == null || surfaceViewMode4K || Prefs.getQuality() != Prefs.QN_4K) {
            return; // 非 4K / 已启用：保持 texture_view 路径
        }
        PlayerView canvasInstance = playerView; // 画布内 texture_view 实例（回退路径保留）
        PlayerView surfacePlayerView = null;
        try {
            ViewGroup contentRoot = (ViewGroup) findViewById(android.R.id.content);
            if (contentRoot == null) {
                return; // 拿不到窗口 content 根：保持原路径
            }
            // ---- 三层不透明背景置透明（记录原值，退出时还原）----
            View rootPlayer = findViewById(R.id.root_player);
            if (rootPlayer != null) {
                rootPlayerBgOriginal = rootPlayer.getBackground();
                rootPlayer.setBackgroundColor(Color.TRANSPARENT);
            }
            // ScaledLayout = content 根里挂新实例前唯一的子 View（setContentViewScaled
            // 所设内容视图）；其 init() 黑底填充覆盖全窗口，同样会遮住 SurfaceView。
            for (int i = 0; i < contentRoot.getChildCount(); i++) {
                View child = contentRoot.getChildAt(i);
                if (child instanceof ScaledLayout) {
                    scaledLayoutBgOriginal = child.getBackground();
                    child.setBackgroundColor(Color.TRANSPARENT);
                    break;
                }
            }
            // decor 层背景 = 主题 windowBackground（root_black 不透明）。
            Drawable decorBg = getWindow().getDecorView().getBackground();
            if (decorBg != null) {
                windowBgOriginal = decorBg;
                getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            }
            // 原 texture_view 实例置 GONE：不绘制、不建 SurfaceTexture、零开销；
            // 保留在画布内作为异常回退路径。
            canvasInstance.setVisibility(View.GONE);
            // 新建 PlayerView（media3 1.3.1 构造期缺省 = SurfaceView 形态，见方法注释）。
            surfacePlayerView = new PlayerView(this);
            surfacePlayerView.setUseController(false);
            // 挂窗口 content 根 index 0（画布外）：视图 z 序位于 ScaledLayout 之下，
            // 画布全部内容（弹幕/菜单/面板）合成在其上；surface 在窗口之后，
            // UI 天然叠在视频之上（无需也不得 setZOrderOnTop）。
            contentRoot.addView(surfacePlayerView, 0, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            // 下游 setPlayer/setPlayer(null)（buildPlayer / onActivityResult 重建 /
            // onDestroy）均经本字段：统一指向 SurfaceView 新实例。
            playerView = surfacePlayerView;
            surfaceViewMode4K = true;
            android.util.Log.i(TAG, "4K playback: SurfaceView mode enabled"
                    + " (outside canvas, 3 opaque layers made transparent)");
        } catch (RuntimeException e) {
            android.util.Log.w(TAG, "4K SurfaceView switch failed, fallback texture_view", e);
            // 回退：移除已部分挂载的新实例（此时尚未 setPlayer，防御性解绑）、
            // 恢复原实例可见性与三层背景、字段指回原实例——texture_view 照常播放。
            try {
                if (surfacePlayerView != null) {
                    surfacePlayerView.setPlayer(null);
                    ViewGroup parent = (ViewGroup) surfacePlayerView.getParent();
                    if (parent != null) {
                        parent.removeView(surfacePlayerView);
                    }
                }
            } catch (RuntimeException cleanupErr) {
                // 移除失败不阻断回退：新实例未绑定 player，随窗口销毁回收。
                android.util.Log.w(TAG, "4K SurfaceView fallback cleanup failed", cleanupErr);
            }
            canvasInstance.setVisibility(View.VISIBLE);
            restoreSurfaceViewBackgrounds();
            playerView = canvasInstance;
            surfaceViewMode4K = false;
        }
    }

    /**
     * impl-4k-surface-view：还原 {@link #applySurfaceViewFor4K()} 记录的三层背景
     * 原值（enter/exit 一对的 exit 半边）。调用点：① applySurfaceViewFor4K 异常
     * 回退；② onDestroy（正常退出时窗口随 Activity 销毁，还原仅为对称与防御——
     * 覆盖窗口存续的假设路径）。非 SurfaceView 模式下三记录字段恒 null，本方法空操作。
     */
    private void restoreSurfaceViewBackgrounds() {
        View rootPlayer = findViewById(R.id.root_player);
        if (rootPlayer != null && rootPlayerBgOriginal != null) {
            rootPlayer.setBackground(rootPlayerBgOriginal);
            rootPlayerBgOriginal = null;
        }
        ViewGroup contentRoot = (ViewGroup) findViewById(android.R.id.content);
        if (contentRoot != null && scaledLayoutBgOriginal != null) {
            for (int i = 0; i < contentRoot.getChildCount(); i++) {
                View child = contentRoot.getChildAt(i);
                if (child instanceof ScaledLayout) {
                    child.setBackground(scaledLayoutBgOriginal);
                    break;
                }
            }
            scaledLayoutBgOriginal = null;
        }
        if (windowBgOriginal != null) {
            getWindow().setBackgroundDrawable(windowBgOriginal);
            windowBgOriginal = null;
        }
    }

    private void buildPlayer() {
        // CDN 流地址必须带 UA/Referer；登录后附 Cookie（部分会员流校验）。
        // fix-pgc-cdn：URL 来源分信任级——播放链路（本应用 playurl 响应）目标
        // 可能是 B 站合作 CDN（非 bilibili.com 系域，如 edge.mountaintoys.cn），
        // 同样需浏览器头（无头 403，bughunt-3 根因）；投屏直链入口
        // （EXTRA_PLAY_URL）可能是任意公网直链（不应带 B 站头）。BiliHeaderHttpDataSourceFactory
        // 按信任级注入（见其类注释）。初始模式=当前入口是否直链；两种播放模式
        // 入口（startPlaybackFlow/startDirectUrlFlow）各自再置位，模式切换经
        // setTrustedPlayback 生效。
        dataSourceFactory = new BiliHeaderHttpDataSourceFactory(10_000, 15_000,
                directPlayUrl == null);

        // impl-4k-decoder-fallback：显式启用解码器回退（media3 1.3.1 javap 验证：
        // DefaultRenderersFactory(Context) 构造 + setEnableDecoderFallback(boolean)
        // 存在，标志透传 buildVideoRenderers 追加软解渲染器）。硬解失败（初始化/
        // 运行错误）时自动回退软解而非直接抛播放错误——4K 高码率下解码器健壮性
        // 兜底；正常硬解路径行为不变。
        RenderersFactory renderersFactory = new DefaultRenderersFactory(this)
                .setEnableDecoderFallback(true);
        player = new ExoPlayer.Builder(this, renderersFactory).build();
        // 应用持久化倍速（设置面板「倍速」行；长按 OK 二倍速为临时覆盖）
        player.setPlaybackSpeed(PlayerSettingsPanel.getPlaybackSpeed(this));
        playerView.setPlayer(player);
        // impl-4k-stutter-hint：掉帧统计监听（仅 4K 档计数，见 stutterAnalyticsListener）
        player.addAnalyticsListener(stutterAnalyticsListener);
        player.addListener(new Player.Listener() {
            @Override
            public void onPlayerError(@NonNull PlaybackException error) {
                String detail = "错误码 " + error.errorCode + "(" + error.getErrorCodeName() + ")"
                        + (error.getMessage() == null ? "" : "：" + error.getMessage());
                android.util.Log.w(TAG, "player error: " + detail, error);
                if (isLive && liveHlsGate(liveFlvAttempted, liveHlsAttempted)) {
                    if (liveFlvBackupGate(liveFlvAttempted, liveHlsAttempted,
                            liveFlvBackupTried, fallbackUrl != null)) {
                        // FLV 主 CDN 失败：先换备用 CDN（多 CDN fallback），仍失败才降级 HLS
                        liveFlvBackupTried = true;
                        android.util.Log.i(TAG, "live FLV primary CDN failed, "
                                + "trying backup CDN");
                        showLoading(getString(R.string.player_live_addr_loading));
                        prepareSource(fallbackUrl, null);
                        return;
                    }
                    // media3 无 FLV 提取器：FLV 播放失败自动降级 HLS（getRoomPlayInfo protocol=1）
                    liveHlsAttempted = true;
                    android.util.Log.i(TAG, "live FLV playback failed, falling back to HLS");
                    showLoading(getString(R.string.player_live_addr_loading));
                    fetchLiveHlsUrl();
                    return;
                }
                // fix-4003：视频渲染器解码族运行时失败自动降级（预算内派发降级动作
                // 即 return，不进错误页）。按错误类型分流（reviewer 门禁项）：
                // isVideoRendererError 仅对 video/* rendererFormat 返回 true——音频
                // 渲染器解码失败不白降视频档（落错误页=报错而非降码率），无法识别
                // 渲染器类型的错误同样不进降级阶梯（宁可漏降不可误降）；预算耗尽/
                // 非解码族错误落回旧错误页行为。
                // fix-1004：解码器运行时失败的另一分类路径——media3 仅把命中
                // isMediaCodecException 的 ISE 包成 4003，解码管线帧的其它 ISE 原样
                // 重抛（MediaCodecRenderer.java:840-853），由 ExoPlayerImplInternal
                // 包成 1004（ExoPlayerImplInternal.java:690-698）且丢失
                // rendererFormat。isLeakedDecoderRuntimeError 扫描 cause 栈帧中的
                // 视频渲染器包帧正向识别该形态（音频管线泄漏恒不含视频帧，不误降），
                // 进同一条降级阶梯。
                if (!isLive
                        && ((isDecoderErrorCode(error.errorCode)
                                && isVideoRendererError(error))
                                || isLeakedDecoderRuntimeError(error))
                        && handleDecoderFailureFallback()) {
                    return;
                }
                showError(detail);
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                android.util.Log.i(TAG, "onIsPlayingChanged: " + isPlaying);
                // impl-4k-stutter-hint：isPlaying() 仅在 STATE_READY 为真（media3 1.3.1
                // PlaybackInfo.isPlaying = state==READY && playWhenReady，javap 确认），
                // 故本回调天然覆盖全部「播放中断/恢复」边界：进缓冲/暂停/抑制 → false
                // （统计中断+宽限锚点）；起播/缓冲结束恢复/续播 → true（宽限锚点+确保
                // 4K 掉帧 tick）。onPlaybackStateChanged 无需重复挂钩。
                if (isPlaying) {
                    onStutterPlaybackStarted();
                    hideState();
                    showOverlay();
                    scheduleOverlayHide();
                    // H-1（fix-live-follow-hist 整合）：真实起播/恢复播放即记录本地观看
                    recordLocalHistory();
                    // 试看结束引导与播放互斥：任意路径恢复播放（回播试看段/音频焦点恢复）
                    // 即收起引导；试看态下恢复底部试看提示条（官方试看期间提示条常驻）。
                    if (previewEndGuideShowing) {
                        hidePreviewEndGuide();
                    }
                    if (vipPreviewActive) {
                        showVipPreviewOverlay();
                    }
                } else {
                    // impl-4k-stutter-hint：暂停/进入缓冲/音频焦点抑制=统计中断，
                    // 清窗口并重置宽限锚点（恢复播放时 onStutterPlaybackStarted 重新锚定）
                    onStutterPlaybackDisrupted();
                }
            }

            @Override
            public void onPlaybackStateChanged(int playbackState) {
                String name;
                switch (playbackState) {
                    case Player.STATE_IDLE: name = "IDLE"; break;
                    case Player.STATE_BUFFERING: name = "BUFFERING"; break;
                    case Player.STATE_READY: name = "READY"; break;
                    case Player.STATE_ENDED: name = "ENDED"; break;
                    default: name = String.valueOf(playbackState);
                }
                android.util.Log.i(TAG, "onPlaybackStateChanged: " + name
                        + ", playWhenReady=" + player.getPlayWhenReady()
                        + ", buffered=" + player.getBufferedPosition()
                        + ", duration=" + player.getDuration());
                // 试看结束判定（官方 MediaPlayController.progressRunnable：pos>=previewEndPosition
                // → 日志 "preview end complete" → pause → 购买引导）。web playurl 响应仅有
                // is_preview、无 preview_clip 字段（Models/BiliClient 不在本批写范围），而匿名
                // 试看流 durl/DASH 只含试看段——播放自然触底即试看结束，以 STATE_ENDED+试看态判定。
                // P2-11：起播/卡顿缓冲期间展示加载态（黑底 + spinner + 「加载中...」），
                // 不暂停播放器（暂停会中断缓冲加载）；隐藏由 STATE_READY（加载遮罩可见
                // 或实际起播，见 fix-scrim-state-ready 缺陷1）或 onIsPlayingChanged(true) 触发。
                // 预览页期间播放器未 prepare、不会触发 BUFFERING，仍加 previewShowing 防御。
                if (playbackState == Player.STATE_ENDED && vipPreviewActive) {
                    onPreviewEnded();
                } else if (playbackState == Player.STATE_ENDED && !isLive) {
                    // TRI-08 官方 25：自动连播→下一集；单集循环→seek(0) 重播；
                    // 单集→停住（ENDED 自然停在末帧，按 OK 从头再播语义保留）。
                    handleVodEndedByPlayMode();
                } else if (isLive && playbackState == Player.STATE_ENDED) {
                    // impl-live-end-page：直播流正常结束（媒体源耗尽触底）→ 房间状态
                    // 确认后进入结束页（官方 0x7f0c0192）。vipPreviewActive 仅 VOD 试看
                    // 态置位，与直播互斥，分支序无冲突。网络错误走 onPlayerError（非
                    // ENDED）→ 不进本分支；EOF 误判（CDN 断流）由房间信息确认兜底。
                    onLiveStreamEnded();
                } else if (playbackState == Player.STATE_BUFFERING && !previewShowing) {
                    showLoadingOverlay(null);
                } else if (playbackState == Player.STATE_READY) {
                    // fix-resume-playback：首次 READY 消费续播点（一次进入播放页只
                    // seek 一次；停滞重取/切清晰度再触发的 READY 不重复 seek——
                    // 为什么只 seek 一次见 applyResumeSeekIfNeeded 注释）。置于本分支
                    // 最前：seek 不依赖 UI 态，且先于 hideState/起播 HUD 恢复执行。
                    // 重 prepare 保位优先于初始续播：重 prepare 位置为播放中较新
                    // 位置，成功后压制初始续播点（applyReprepareRestoreSeekIfNeeded
                    // 内处理）；无待办时惰性返回，初始续播语义不变。
                    applyReprepareRestoreSeekIfNeeded();
                    applyResumeSeekIfNeeded();
                    // gated card/view_v2：播放就绪后代际守卫拉取（无 key 不请求、
                    // 仅 roomId>0 经 openLiveFromEndPage 路由，见 maybeFetchViewV2ForReady）
                    maybeFetchViewV2ForReady();
                    // fix-scrim-block-menu：加载叠层→起播瞬间恢复 HUD 顶/底栏
                    // （enterPlayback「显示控制区」意图）：loading_scrim 移至两栏
                    // 之下后，加载态由 showLoadingOverlay 在菜单未开时收起两栏；
                    // 起播后恢复，随后 onIsPlayingChanged(true) 的 showOverlay +
                    // scheduleOverlayHide 照常 3s 淡出收起。非加载态 wasLoading=false
                    // 行为不变。判定须在 hideState 前取（hideState 会置 GONE
                    // tvPlayerLoading）；READY 回调先于 onIsPlayingChanged(true)，
                    // 故恢复逻辑落在此处而非 onIsPlayingChanged。
                    // fix-scrim-state-ready 缺陷1：不再强依赖 player.isPlaying()——
                    // 「缓冲中暂停」时序（DOWN 唤菜单 → UP 到进度条 → OK 暂停，
                    // playWhenReady=false）下 ExoPlayer 仍继续缓冲，达阈值后状态变
                    // STATE_READY 而 isPlaying()==false；旧条件 STATE_READY &&
                    // isPlaying() 恒 false → hideState 永不执行，黑底遮罩+「加载中...」
                    // 永久盖住暂停帧。改为：wasLoading（加载遮罩可见）进入 READY 即
                    // hideState + updatePlayStateIcon（暂停时中央大暂停图标/底栏
                    // 播暂图标即时同步，再次 OK 正常续播）。
                    // 前提：错误态/VIP 受限态下 showError/showVipRequired 显式置
                    // tvPlayerLoading 为 GONE，故 wasLoading==false；且两态均已
                    // pause()、isPlaying()==false——两个隐藏条件均不成立，不会误清
                    // 错误页/受限页（行为与旧版一致）。
                    boolean wasLoading = tvPlayerLoading != null
                            && tvPlayerLoading.getVisibility() == View.VISIBLE;
                    boolean restoreHud = wasLoading;
                    if (restoreHud || player.isPlaying()) {
                        hideState();
                        if (restoreHud) {
                            // 中央暂停图标显隐由 updatePlayStateIcon 按 centerState
                            // 判定，必须在 hideState（置 GONE centerState）之后调用
                            updatePlayStateIcon();
                            // fix-scrim-state-ready 缺陷2：加载结束 topBar 无条件恢复
                            // VISIBLE（不受 menuVisible 影响）——缓冲中 syncStateOverlayBars
                            // 可能已置 topBar GONE，若 READY 时菜单恰开着，旧
                            // wasLoading && !menuVisible 守卫会跳过恢复，关掉菜单后
                            // topBar（标题/UP/在线人数/清晰度/LIVE/Logo）在本次播放
                            // 剩余生命周期内永久 GONE。bottomBar 仍按 !menuVisible
                            // 守卫（菜单开着时本就 VISIBLE，由 showMenu 置显）。
                            // impl-live-info-block：直播形态顶栏恒 GONE（官方直播无顶栏，
                            // applyLiveInfoBlockUi 已收口）——此处恢复加 !isLive 门控，
                            // 否则直播缓冲结束（STATE_READY）顶栏又会从 GONE 冒出来。
                            // VOD/PGC 行为不变。
                            if (topBar != null && !isLive) {
                                topBar.setVisibility(View.VISIBLE);
                            }
                            if (bottomBar != null && !menuVisible) {
                                bottomBar.setVisibility(View.VISIBLE);
                            }
                        }
                    }
                }
            }
        });
        handler.post(progressTick);
    }

    // ---------------------------------------------------------------- 断点续播：判定与消费

    /**
     * 续播点选取（纯逻辑，JVM 可单测）：Intent extra 进度（秒）优先，缺失/<=0 回退
     * 本地历史进度；仅 >= {@link #RESUME_MIN_PROGRESS_SEC} 才采纳，返回 0 = 不续播。
     *
     * @param extraProgressSec Intent extra "play_progress_sec"（历史卡续播契约，秒）
     * @param localProgressSec 本地历史 {@link LocalHistoryStore} 记录的 progress（秒）
     * @return 采纳的进度秒数；&lt;5s 或两源皆无 → 0（从头播）
     */
    static long resolveResumeProgressSec(long extraProgressSec, long localProgressSec) {
        long progress = extraProgressSec > 0 ? extraProgressSec : localProgressSec;
        return progress >= RESUME_MIN_PROGRESS_SEC ? progress : 0L;
    }

    /**
     * fix-resume-multi-p（D6，纯逻辑，JVM 可单测）：本地回退续播点是否须按「跨分 P」
     * 清除。LocalHistoryStore.find 在 cid<=0 或无精确匹配时回退「同 bvid 最新条」，
     * 条目 cid 未必属于当前分 P（如看 P3 后从搜索/收藏/首页打开同视频只传 bvid，
     * find 回退到 P3 条目而 view 的 data.cid 是 P1）。
     *
     * <p>规则：归属 cid&gt;0 且 != 当前分 P cid → true（清续播点，不跨 P seek 到
     * 错误位置）；归属 cid<=0（非本地回退/无条目，无从校验）或归属一致 → false
     * （保留续播点）。在 view 回调 D1 三分支（currentCid 已确定）之后判定。</p>
     *
     * @param resumeLocalCid 本地回退条目的 cid（<=0=无归属信息）
     * @param currentCid     view 回调确定的当前分 P cid
     * @return true = 清除续播点
     */
    static boolean shouldClearResumeForCrossPart(long resumeLocalCid, long currentCid) {
        return resumeLocalCid > 0 && resumeLocalCid != currentCid;
    }

    /**
     * fix-resume-server-history（纯逻辑，JVM 可单测）：服务端历史同步（读+报）适用
     * 闸门——仅 VOD UGC（非直播、非 PGC、bvid 非空）读写服务端历史。直播无固定续播点、
     * PGC 观看引用为 ep_id（服务端历史按 aid/cid 记录），均不读不报（与
     * {@link #computeResumePosition} 的范围判定同口径）。
     *
     * @param isLive  是否直播
     * @param epId    PGC 集 id（&gt;0 = PGC）
     * @param hasBvid bvid 是否非空
     * @return true = 适用服务端历史同步
     */
    static boolean serverHistorySyncApplicable(boolean isLive, long epId, boolean hasBvid) {
        return !isLive && epId <= 0 && hasBvid;
    }

    /**
     * fix-resume-server-history（纯逻辑，JVM 可单测）：三方合并——服务端历史进度（秒）
     * 与既有续播点（Intent extra / 本地历史，已换算 ms）取大者。
     *
     * <p>规则：serverSec&lt;=0（服务端无记录/异常值）保持原续播点；播放头已越过服务端
     * 进度（手动快进/自然播放超过后才晚到的响应）不产生续播点——迟到的服务端进度不得
     * 把已前进的位置拽回（与 {@link #resumeSeekApplied}「只 seek 一次」同 philosophy）；
     * 其余取 max（服务端大于既有续播点则升级，反之保持）。</p>
     *
     * @param currentMs  既有续播点（ms，&lt;=0 = 无续播点）
     * @param serverSec  服务端历史进度（秒，0 = 服务端无记录）
     * @param playheadMs 当前播放头（ms；&lt;=0 = 未知/未起播，如封面预览页）
     * @return 合并后的续播点（ms）
     */
    static long mergeServerResumeProgressMs(long currentMs, long serverSec, long playheadMs) {
        if (serverSec <= 0) {
            return currentMs; // 服务端无记录/异常：保持 Intent/本地续播点
        }
        long serverMs = serverSec * 1000L;
        if (playheadMs > serverMs) {
            return currentMs; // 播放头已越过服务端进度：晚到响应不拽回
        }
        return Math.max(currentMs, serverMs);
    }

    /**
     * fix-resume-server-history（纯逻辑，JVM 可单测）：是否按本位置发起服务端上报。
     * 去重口径：posSec&lt;=0（未起播/未前进）不上报；与最近已上报秒数相同视为重复
     * （暂停期间位置冻结的周期 tick 命中去重；同秒失败不即时重试——位置前进后按
     * 新秒数自然上报，暂停/退出另有补报）。
     *
     * @param posSec          当前播放位置（秒）
     * @param lastReportedSec 最近一次已上报的进度秒数
     * @return true = 应发起上报
     */
    static boolean shouldReportHistoryProgress(long posSec, long lastReportedSec) {
        return posSec > 0 && posSec != lastReportedSec;
    }

    /**
     * 续播 seek 目标判定（纯逻辑，JVM 可单测）：把续播点钳制到 [0, duration-10s]。
     *
     * <p>返回语义：
     * <ul>
     * <li>&gt;=0：seek 目标（ms）——必然满足 0 &lt; 目标 &lt; duration-{@value #RESUME_TAIL_GUARD_MS}；</li>
     * <li>{@link #RESUME_SEEK_SKIP}：不 seek——续播点无效（<=0）/时长未知（duration<=0，
     *     含 media3 {@code C.TIME_UNSET}=Long.MIN_VALUE）/时长过短（<=10s，无有效续播区间）/
     *     续播点已接近结尾（>=duration-10s，按需求从头播）。</li>
     * </ul>
     */
    static long resolveResumeSeekMs(long resumePositionMs, long durationMs) {
        if (resumePositionMs <= 0 || durationMs <= 0) {
            // duration<=0 已覆盖 C.TIME_UNSET（Long.MIN_VALUE）：时长未知不 seek，
            // 消费方置 resumeSeekApplied 放弃本轮（迟到的 seek 会把已前进的进度拽回）
            return RESUME_SEEK_SKIP;
        }
        long limit = durationMs - RESUME_TAIL_GUARD_MS;
        if (limit <= 0 || resumePositionMs >= limit) {
            // 时长过短（<10s）无有效续播区间；或续播点距结尾不足 10s → 从头播
            return RESUME_SEEK_SKIP;
        }
        return Math.min(resumePositionMs, limit); // 防御性钳制（正常路径 target < limit）
    }

    /**
     * fix-resume-retry：续播时长三级取值（纯逻辑，JVM 可单测）。
     *
     * <p>1) player.getDuration()（有效 = &gt;0 且 != {@code C.TIME_UNSET}）优先；
     * 2) 无效时回退 view 接口总时长 {@code videoDurationSec}（秒）*1000——view 响应
     * 先于 buildPlayer/prepare 到达，DASH 首个 READY 时长未就绪时本源通常已可用；
     * 3) 两源皆未知返回 0，由消费方按 {@link #shouldGiveUpResumeSeek} 决定重试或放弃。</p>
     *
     * @param playerDurationMs player.getDuration() 原值（可能为 0 或 C.TIME_UNSET）
     * @param videoDurationSec view 接口时长（秒，可能为 0=未就绪）
     * @return 有效时长（ms）；0 = 两源皆未知
     */
    static long resolveResumeDurationMs(long playerDurationMs, long videoDurationSec) {
        if (playerDurationMs > 0 && playerDurationMs != C.TIME_UNSET) {
            return playerDurationMs;
        }
        return videoDurationSec > 0 ? videoDurationSec * 1000L : 0L;
    }

    /**
     * fix-resume-retry：时长未知的重试判定（纯逻辑，JVM 可单测）。按「时长未知」
     * 评估次数计数（1 基，首次评估=1）：达到 {@link #RESUME_SEEK_MAX_ATTEMPTS}
     * 返回 true——消费方放弃本轮续播并置消费标志（迟到的 seek 会把已前进的进度
     * 拽回）；否则返回 false——不消费标志，等下一次重试（1Hz progressTick /
     * 后续 READY）。
     *
     * @param attempt 本轮时长未知的评估次数（1 基）
     * @return true = 放弃本轮（消费标志）；false = 不消费，等待下次重试
     */
    static boolean shouldGiveUpResumeSeek(int attempt) {
        return attempt >= RESUME_SEEK_MAX_ATTEMPTS;
    }

    /**
     * fix-resume-armed（真机根因 D 双保险，纯逻辑，JVM 可单测）：播放状态为 IDLE
     * （真实源尚未 prepare，如封面预览页）→ 不得消费续播点。主闸门是
     * {@link #resumeSeekArmed}（prepare 下发后才允许消费）；此处兜底状态回落到
     * IDLE 的情形——该状态下 seekTo 同样无效，消费只会白白丢掉续播点。
     *
     * @param playbackState player.getPlaybackState() 原值
     * @return true = 本轮不消费（等真正 prepare 后的 READY / 1Hz tick 重试）；
     *         false = 走正常消费流程
     */
    static boolean shouldDeferResumeSeekWhileIdle(int playbackState) {
        return playbackState == Player.STATE_IDLE;
    }

    /**
     * 断点续播：进入播放页（onCreate）/换内容（onNewIntent）时判定续播点。
     *
     * <p>范围：仅 VOD UGC（!isLive && epId <= 0 && bvid 非空）——直播无固定续播点；
     * PGC（ep_id）与会员试看（vipPreviewActive）按需求不续播。试看态要等 playurl
     * 响应后才异步置位（onCreate 时未知），最终闸门在 seek 消费处
     * （{@link #applyResumeSeekIfNeeded()}）再核一次。</p>
     *
     * <p>续播点选取（{@link #resolveResumeProgressSec}）：
     * a) Intent extra "play_progress_sec"（MainActivity.playHistoryItem 的预留契约，
     *    包级常量 {@link MainActivity#EXTRA_PLAY_PROGRESS_SEC}）优先——经类型安全的
     *    {@link #longExtra} 读取，规避 int/long 类型不符的 ClassCastException；
     * b) extra 缺失/<=0 时回退本地历史 {@link LocalHistoryStore#find} 的 progress。
     *    cid 取 EXTRA_CID（可选；<=0 时 find 取同 bvid 最新一条）；
     * c) 仅 progress >= {@link #RESUME_MIN_PROGRESS_SEC} 才采纳（&lt;5s 视为未看）。</p>
     *
     * <p>fix-resume-multi-p（D1/D5）：入口 EXTRA_CID 所指分 P 的进度归属经
     * {@link #resumeTargetCid} 校验——D5 起无条件记录（不再绑定 a 路径进度源）：
     * 历史页卡（HistFavBase.playHistory）只传 EXTRA_CID 不传进度 extra，本地回退
     * （b 路径）的进度同样归属 EXTRA_CID 所指分 P，而 view 接口 data.cid 是 P1 的
     * cid——不校验则 P1 从其它分 P 的进度起播。view 返回后在 startPlaybackFlow
     * 回调校验：pages 含该 cid → 切到对应分 P 并保留续播点；不含 → 清续播点
     * （不跨 P seek 到错误位置）；单 P/pages 缺失（目标 cid==顶层 cid）→ 保留。
     * 无 EXTRA_CID 入口（搜索/首页）→ 恒 0，校验跳过、行为不变。</p>
     *
     * <p>fix-resume-multi-p（D6）：b 路径本地回退另记 {@link #resumeLocalCid}
     * （find 返回条目的 cid）——find 回退「同 bvid 最新条」时条目 cid 未必属于
     * 当前分 P，view 回调经 {@link #shouldClearResumeForCrossPart} 校验清除。</p>
     *
     * <p>同时复位 {@link #resumeSeekApplied}：换内容=新一轮播放，新内容的首次 READY
     * 须允许消费新续播点（与 onNewIntent 其它「换内容复位」字段同口径）。</p>
     */
    private void computeResumePosition(@Nullable Intent intent) {
        resumePositionMs = 0;
        resumeSeekApplied = false;
        resumeSeekAttempts = 0; // fix-resume-retry：换内容=新一轮，重试计数清零
        resumeSeekArmed = false; // fix-resume-armed：换内容=新一轮，待新源 prepare 再武装
        resumeFromIntent = false;
        resumeTargetCid = 0; // fix-resume-multi-p：换内容=新一轮，待定分 P 归属复位
        resumeLocalCid = 0; // fix-resume-multi-p（D6）：换内容=新一轮，本地回退归属复位
        if (isLive || epId > 0 || TextUtils.isEmpty(bvid)) {
            return; // 直播/PGC 不续播（试看态闸门在 seek 消费处，见 applyResumeSeekIfNeeded）
        }
        long extraProgressSec = longExtra(intent, MainActivity.EXTRA_PLAY_PROGRESS_SEC);
        // fix-resume-multi-p（D5）：无条件记录 EXTRA_CID 为待定目标 cid——历史页卡
        // （HistFavBase.playHistory）只传 EXTRA_CID 不传进度 extra，若绑定
        // extraProgressSec>0 则本地回退路径漏校验：view 回调把 currentCid 置为
        // data.cid（P1）而续播点属于 EXTRA_CID 所指分 P → 跨 P 起播。校验统一在
        // view 回调（startPlaybackFlow onSuccess）：pages 含该 cid → 切到对应分 P
        // 并保留续播点；不含 → 清续播点。单 P/pages 缺失（目标 cid==顶层 cid）走
        // 既有保留分支；无 EXTRA_CID（搜索/首页）恒 0，行为不变。
        resumeTargetCid = longExtra(intent, EXTRA_CID);
        long localProgressSec = 0;
        if (extraProgressSec <= 0) {
            LocalHistoryStore.Entry entry = LocalHistoryStore.find(
                    this, bvid, longExtra(intent, EXTRA_CID));
            localProgressSec = entry == null ? 0 : entry.progress;
            // fix-resume-multi-p（D6）：记录回退条目的归属 cid——find 在 cid<=0 或
            // 无精确匹配时回退「同 bvid 最新条」，条目 cid 未必属于当前分 P，
            // view 回调经 shouldClearResumeForCrossPart 校验（见 startPlaybackFlow）
            resumeLocalCid = entry == null ? 0 : entry.cid;
        }
        long progressSec = resolveResumeProgressSec(extraProgressSec, localProgressSec);
        if (progressSec <= 0) {
            return; // <5s 或两源皆无记录：从头播
        }
        resumePositionMs = progressSec * 1000L;
        resumeFromIntent = extraProgressSec > 0;
        android.util.Log.i(TAG, "resume: point determined " + resumePositionMs
                + "ms (source=" + (resumeFromIntent ? "intent" : "local") + ")");
    }

    /**
     * 断点续播：STATE_READY / 1Hz progressTick 时消费续播点（一次进入播放页只 seek 一次）。
     *
     * <p>挂载点：① onPlaybackStateChanged(STATE_READY)——READY 先于
     * onIsPlayingChanged(true)（见 fix-scrim-state-ready 注释），此处 seek 使首帧
     * 即渲染在续播点，无「从 0 播一下再跳回」的闪回；② updateProgress 的 1Hz tick
     * （fix-resume-retry）——首个 READY 时长未知（DASH/MergingMediaSource 常态）时
     * 续播点不被消费，在此重试直至时长就绪或达 {@link #RESUME_SEEK_MAX_ATTEMPTS}。</p>
     *
     * <p>为什么只 seek 一次（{@link #resumeSeekApplied}）：进入播放页后 READY 可能
     * 多次触发——① 停滞自愈重取（detectStall → prepareSource/refetchPlayUrl →
     * prepareDash/prepareSource 重新 prepare）；② 用户中途切清晰度（重新 prepare）；
     * ③ 缓冲恢复（READY→BUFFERING→READY）。届时用户已在续播点附近（或已手动
     * seek/暂停），再 seek 回旧续播点会跳回、覆盖用户操作——故一经消费（seek 成功
     * 或按边界规则放弃），本轮播放不再 seek。</p>
     *
     * <p>为什么不影响停滞自愈重取：停滞重取/切清晰度都不复位 resumeSeekApplied
     * （仅 onNewIntent 换内容复位），重取后的 READY 命中标志直接返回；「播完按 OK
     * 从头再播」走 togglePlayPause 自身的 seekTo(0)（STATE_ENDED 路径），不经过本方法。</p>
     *
     * <p>边界处理：时长未知（三级取值 {@link #resolveResumeDurationMs}：player →
     * view 接口 videoDurationSec，皆未知）→ 不消费续播点，按
     * {@link #resumeSeekAttempts} 计数由 1Hz tick 重试；达
     * {@link #RESUME_SEEK_MAX_ATTEMPTS} 放弃本轮并消费标志（迟到的 seek 会把已前进
     * 的进度拽回）。时长已知但续播点距结尾不足 10s / 时长过短（<=10s）→ 按既有规则
     * 放弃本轮并消费标志（见 {@link #resolveResumeSeekMs}）。</p>
     */
    private void applyResumeSeekIfNeeded() {
        if (player == null || resumeSeekApplied || resumePositionMs <= 0) {
            return;
        }
        // fix-resume-armed（真机根因 D 主闸门）：封面预览页阶段真实源 prepare() 尚未
        // 下发——此时 seekTo 只写 maskingWindowPositionMs，会被随后的
        // setMediaSource(resetPosition=true) 静默重置为 0，消费续播点只会让真正
        // prepare 后位置归零。静默返回（1Hz tick 会刷屏，此为等待起播的预期态）。
        if (!resumeSeekArmed) {
            return;
        }
        // fix-resume-armed 双保险（M1）：状态 IDLE（真实源未 prepare）一律不消费——
        // 不消费、不计 attempt，等真正 prepare 后的 READY / tick。直播/试看/PGC 不受
        // 影响：直播/PGC 的 resumePositionMs 恒 0（computeResumePosition 已拦截），
        // 根本到不了这里；试看闸门须在 playurl 响应后复核，彼时 prepare 已下发
        // （armed=true）且状态已离开 IDLE，闸门「消费防无限重试」语义不变。
        if (shouldDeferResumeSeekWhileIdle(player.getPlaybackState())) {
            return;
        }
        if (vipPreviewActive || isLive || epId > 0) {
            // 防御闸门：试看/直播/PGC 不续播。直播/PGC 在 computeResumePosition 已拦截
            // （resumePositionMs 恒 0，此处为双保险）；vipPreviewActive 在 playurl
            // 响应后才异步置位，onCreate 判定时无从知晓 → 必须在此复核。
            resumeSeekApplied = true; // 消费：本轮不再尝试（避免后续 READY 反复评估）
            android.util.Log.i(TAG, "resume: skipped (vipPreview/live/pgc gate)");
            return;
        }
        // fix-resume-retry：时长三级取值（player → view 接口 videoDurationSec）。DASH/
        // MergingMediaSource 首个 READY 常 duration=C.TIME_UNSET——此时不得消费续播点
        // （否则间歇性「续播失败从头播」：标志一经消费，duration 就绪也永不 seek）。
        // 仍未知 → 不消费标志，由 1Hz progressTick 重试；达上限才放弃本轮。
        long duration = resolveResumeDurationMs(player.getDuration(), videoDurationSec);
        if (duration <= 0) {
            // fix-resume-armed S2：仅 READY 才计数——起播慢时缓冲期（BUFFERING）不烧
            // 3 次机会（弱网下时长常起播数秒后才就绪，缓冲期烧完会误判「时长未知放弃」）。
            if (player.getPlaybackState() != Player.STATE_READY) {
                return;
            }
            resumeSeekAttempts++;
            if (shouldGiveUpResumeSeek(resumeSeekAttempts)) {
                // 上限到达：放弃本轮续播（迟到的 seek 会把已前进的进度拽回）
                resumeSeekApplied = true;
                android.util.Log.i(TAG, "resume: skipped (duration unknown after "
                        + resumeSeekAttempts + " attempts)");
            } else {
                android.util.Log.i(TAG, "resume: duration unknown, retry pending (attempt "
                        + resumeSeekAttempts + "/" + RESUME_SEEK_MAX_ATTEMPTS + ")");
            }
            return;
        }
        long seekTarget = resolveResumeSeekMs(resumePositionMs, duration);
        if (seekTarget == RESUME_SEEK_SKIP) {
            // 放弃本轮续播（时长过短，或续播点接近结尾）：置消费标志，
            // 后续停滞重取/切档的 READY 不得再 seek（见方法注释「为什么只 seek 一次」）
            resumeSeekApplied = true;
            android.util.Log.i(TAG, "resume: skipped (target=" + resumePositionMs
                    + "ms, duration=" + duration + "ms)");
            return;
        }
        player.seekTo(seekTarget);
        resumeSeekApplied = true;
        resumePositionMs = 0; // 消费续播点：1Hz tick 重试钩子不再命中本轮
        android.util.Log.i(TAG, "resume: seekTo " + seekTarget + "ms (source="
                + (resumeFromIntent ? "intent" : "local") + ")");
    }

    // ---------------------------------------------------------------- fix-resume-server-history：服务端历史同步（读+报）

    /**
     * fix-resume-server-history（读）：为当前内容（bvid+cid）发起一次服务端观看历史
     * 拉取（官方多端同步历史，BiliClient.fetchHistoryProgress）。
     *
     * <p>触发时机：startPlaybackFlow 的 fetchView 返回置 currentCid 之后（覆盖进入
     * 播放页/retry/重选档全路径），以及切集（switchToEpisode）cid 变更后。每代至多
     * 发起一次（{@link #historyFetchIssuedGen} 守卫）；换内容（onNewIntent）/切集自增
     * {@link #historySyncGen} 后重新放行。</p>
     *
     * <p>合并规则：服务端进度与 Intent extra/本地历史续播点取大者
     * （{@link #mergeServerResumeProgressMs}）；Intent/本地判定保持不变，仍是 fetch
     * 返回前的即时续播点。响应晚于续播点消费（seek 成功/按规则放弃）时只记录日志，
     * 不再 seek；播放头已越过服务端进度时同样不拽回。</p>
     *
     * <p>失败降级：未登录/网络/解析失败一律 onError——仅日志、不阻塞、不弹错，回落
     * Intent/本地续播点。发起拉取的同时排定周期上报任务（{@link #historyReportTick}，
     * remove-then-post 保证每代仅一个实例）。</p>
     */
    private void fetchServerHistoryIfPending() {
        if (!serverHistorySyncApplicable(isLive, epId, !TextUtils.isEmpty(bvid))) {
            return; // 直播/PGC 不续播，亦不读不报
        }
        if (historyFetchIssuedGen == historySyncGen) {
            return; // 本代已发起：同会话内多次触发（preview/retry/重选档）不重复请求
        }
        historyFetchIssuedGen = historySyncGen;
        final long reqGen = historySyncGen;
        // cid 取真实值（view 接口/切集所得）；未得时回退 Intent EXTRA_CID（历史卡入口契约）
        final long reqCid = currentCid > 0 ? currentCid : longExtra(getIntent(), EXTRA_CID);
        BiliClient.fetchHistoryProgress(bvid, reqCid, new BiliClient.Callback<Long>() {
            @Override
            public void onSuccess(Long progressSec) {
                // 过期守卫：换内容/切集后旧 cid 的晚到响应不得作用于新内容（同 playUrlGen 思路）
                if (reqGen != historySyncGen || isFinishing()) {
                    return;
                }
                long serverSec = progressSec == null ? 0L : progressSec.longValue();
                if (serverSec <= 0) {
                    // 服务端无记录（0）/异常值：保持 Intent/本地续播点
                    android.util.Log.i(TAG, "resume: server no record, keep local/intent point");
                    return;
                }
                mergeServerResumeProgress(serverSec);
            }

            @Override
            public void onError(String reason) {
                if (reqGen != historySyncGen || isFinishing()) {
                    return;
                }
                // 失败降级：仅日志、不阻塞播放、不弹错——回落 Intent/本地续播点
                android.util.Log.i(TAG, "resume: server progress unavailable, fallback local ("
                        + reason + ")");
            }
        });
        // 排定周期上报任务（每代仅一个实例；任务体每次执行重判门控，登录态变化自动生效）
        handler.removeCallbacks(historyReportTick);
        handler.postDelayed(historyReportTick, HISTORY_REPORT_INTERVAL_MS);
    }

    /**
     * fix-resume-server-history（读）：应用服务端历史进度。续播点未消费
     * （!{@link #resumeSeekApplied}）时并入 {@link #resumePositionMs}（取大者，
     * {@link #mergeServerResumeProgressMs}）；已消费（seek 成功/按规则放弃）只记录
     * 日志不再 seek——迟到的响应不得把用户已前进/已手动调整的位置拽回。
     *
     * @param serverSec 服务端历史进度（秒，调用方已保证 &gt;0）
     */
    private void mergeServerResumeProgress(long serverSec) {
        if (resumeSeekApplied) {
            android.util.Log.i(TAG, "resume: server progress=" + serverSec
                    + "s ignored (resume seek already consumed)");
            return;
        }
        // 播放头已越过服务端进度（手动快进/自然播放超过后才晚到的响应）：不产生续播点，
        // 只记录日志——迟到的服务端进度不得把已前进的位置拽回
        long playheadMs = player != null ? player.getCurrentPosition() : 0L;
        if (playheadMs > serverSec * 1000L) {
            android.util.Log.i(TAG, "resume: server progress=" + serverSec
                    + "s ignored (playhead already ahead)");
            return;
        }
        resumePositionMs = mergeServerResumeProgressMs(resumePositionMs, serverSec, playheadMs);
        android.util.Log.i(TAG, "resume: server progress=" + serverSec + "s merged (target="
                + resumePositionMs + "ms)");
    }

    /**
     * fix-resume-server-history（写）：上报当前播放进度到服务端（fire-and-forget）。
     * TV 与手机等多端同步的写路径；周期 tick / onPause / onDestroy 补报共用。
     *
     * <p>门控：player 存在、非直播/非 PGC（{@link #serverHistorySyncApplicable}）、
     * 已登录（未登录时上报 API 恒失败，不发起）、aid/cid 有效、position&gt;0；
     * 同一秒数去重（{@link #shouldReportHistoryProgress} +
     * {@link #lastReportedHistorySec}）避免重复上报。</p>
     *
     * <p>防污染：与本地历史回写（{@link #recordLocalHistory}）同口径复用防御③④——
     * 续播点未消费（播放器可能仍停在 0 附近）不上报；刚起播（&lt;
     * {@link #RESUME_MIN_PROGRESS_SEC}）且显著小于既有进度不上报。</p>
     *
     * <p>失败降级：回调仅日志（true/false），不影响播放/退出、不弹任何 UI。aid 取
     * resolvedAid（回退 Intent EXTRA_AID；两者皆无——无 EXTRA_AID 的常规入口——经
     * 既有 ensureAid 幂等补齐，见方法内注释），cid 取 currentCid（回退 Intent
     * EXTRA_CID）。</p>
     */
    private void reportHistoryProgressNow() {
        if (player == null
                || !serverHistorySyncApplicable(isLive, epId, !TextUtils.isEmpty(bvid))) {
            return;
        }
        if (!AuthSession.isLogin()) {
            return; // 未登录：上报 API 恒失败（BiliClient 内部短路），不发起
        }
        long aid = resolvedAid > 0 ? resolvedAid : longExtra(getIntent(), EXTRA_AID);
        long cid = currentCid > 0 ? currentCid : longExtra(getIntent(), EXTRA_CID);
        long posSec = player.getCurrentPosition() / 1000L;
        if (cid <= 0 || posSec <= 0) {
            return; // cid 缺失/未前进：不发起
        }
        if (!shouldReportHistoryProgress(posSec, lastReportedHistorySec)) {
            return; // 同一秒数已上报：去重（暂停期间位置冻结的重复 tick 命中）
        }
        if (aid <= 0) {
            // fix-resume-server-history：aid 未解析（无 EXTRA_AID 的常规入口——搜索/首页
            // 进入时 resolvedAid=-1；服务端上报 aid 必填）。触发既有 ensureAid 补齐
            // （view?bvid= 解析 data.aid，与互动路径同一幂等机制——在途仅排队不重复
            // 请求）。fire-and-forget：补齐完成主线程写回 resolvedAid，后续周期/补报
            // 自然携带；失败下一 tick 重试（aidResolving 已复位）。不记去重账——尚未
            // 发生任何上报。
            ensureAid(new BiliClient.Callback<Long>() {
                @Override
                public void onSuccess(Long resolvedAidValue) {
                    // fire-and-forget：resolvedAid 已写回，后续 tick 自动携带，无需动作
                }

                @Override
                public void onError(String reason) {
                    android.util.Log.i(TAG, "history report: aid resolve failed,"
                            + " retry next tick (" + reason + ")");
                }
            });
            return;
        }
        // 防污染（与 recordLocalHistory 防御③④同口径）：续播点未消费 / 刚起播显著
        // 小于既有进度 → 不上报，服务端保持既有值（与本地记录语义一致）
        LocalHistoryStore.Entry existing = LocalHistoryStore.find(this, bvid, cid);
        long existingProgress = existing != null && existing.progress > 0 ? existing.progress : 0L;
        if (shouldDeferRecordForPendingResume(resumePositionMs, resumeSeekApplied)
                || shouldDeferRecordForSmallRestart(posSec, existingProgress)) {
            android.util.Log.i(TAG, "history report: deferred (resume pending/just restarted,"
                    + " pos=" + posSec + "s)");
            return;
        }
        lastReportedHistorySec = posSec; // 发起即记账：同秒不重复上报（失败不即时重试）
        BiliClient.reportHistoryProgress(aid, cid, posSec, new BiliClient.Callback<Boolean>() {
            @Override
            public void onSuccess(Boolean ok) {
                // 上报为静默增强：成功/失败均仅日志，不弹 UI、不影响播放/退出
                android.util.Log.i(TAG, "history report: aid=" + aid + " cid=" + cid
                        + " progress=" + posSec + "s " + (Boolean.TRUE.equals(ok) ? "ok" : "failed"));
            }

            @Override
            public void onError(String reason) {
                // 防御兜底：reportHistoryProgress 内部已将失败包装为 onSuccess(false)，
                // 本分支正常不可达——仍按可感知失败记录日志
                android.util.Log.w(TAG, "history report callback error: " + reason);
            }
        });
    }

    /**
     * 播放入口：普通视频 bvid → view → cid → 清晰度路由；
     * 会员专享 ep_id → pgc 播放接口。
     */
    /**
     * DLNA 投屏直链播放（cast 接收端入口，DlnaCastService 以 EXTRA_PLAY_URL
     * 拉起）：不走 view/pgc/live 流程，ExoPlayer 直接准备直链 URL（B 站域
     * 自动注入 UA/Referer/Cookie，见 BiliHeaderHttpDataSourceFactory；非 B
     * 站域不带 B 站头）。投屏默认即起播（userPaused=false——控制点经 Play
     * 指令已表达播放意图）；注册 CastPlaybackBridge
     * 供控制点查询状态/下发指令（onDestroy detach）。
     */
    private void startDirectUrlFlow() {
        // 907：直链新内容入口与其它入口一致复位当前 clip 状态（清 currentClip/
        // Tracker 与门闩全部键态，旧拉取回调 token 失效），旧内容 clip 不带入直链。
        resetClipState();
        // fix-pgc-cdn：外部来源模式——投屏直链按域条件注入（B 站域带头；
        // 非 B 站域清头，防错误 Referer/凭据外发）。null 守卫：resumeOrReplayDirectUrl
        // 在 player==null（工厂同 null）路径也会进入本方法。
        if (dataSourceFactory != null) {
            dataSourceFactory.setTrustedPlayback(false);
        }
        userPaused = false;
        stallRetries = 0;
        hideVipPreviewOverlay();
        showLoading(getString(R.string.player_loading));
        CastPlaybackBridge.get().attach(castController);
        prepareSource(directPlayUrl, null);
        android.util.Log.i(TAG, "cast direct url flow: " + directPlayUrl);
    }

    private void startPlaybackFlow() {
        // 新内容入口：任何上一内容的恢复意图作废（fetching 守卫短路亦然）。
        invalidateRestoreIntents();
        // fix-pgc-cdn：可信播放链路模式——playurl/liveinfo URL 无条件注入
        // UA/Referer（B 站 CDN 与合作 CDN 均需浏览器头，无头 403），Cookie
        // 仅 B 站域注入（隐私最小化）。置于 fetching 守卫之前：守卫短路
        // 本次进入时模式也已按新入口置位。null 守卫同 startDirectUrlFlow。
        if (dataSourceFactory != null) {
            dataSourceFactory.setTrustedPlayback(true);
        }
        // fix-stall-respect-pause：新内容起播=新的播放意图，复位用户暂停标志
        // （否则上一内容的暂停会错误压制新内容的自动起播）
        userPaused = false;
        // fix-4003：新内容=新的播放会话，复位自动降级预算与不稳定编码黑名单。
        resetDecoderFallbackState();
        // GM-043：新内容入口复位试看态并收起叠层（会员专享内容重新评估 is_preview）
        hideVipPreviewOverlay();
        if (fetching) {
            return;
        }
        if (isLive) {
            startLiveFlow();
            return;
        }
        if (epId > 0) {
            // 官方 PGC（番剧/影视）无封面预览页、直进播放器。
            startPgcFlow();
            return;
        }
        if (TextUtils.isEmpty(bvid)) {
            return;
        }
        stallRetries = 0;
        fetching = true;
        showLoading(getString(R.string.player_loading));

        // fix-aid-and-uploader 缺陷1（优化项）：发起请求时的 bvid 快照，回调内做过期守卫
        final String fetchBvid = bvid;
        BiliClient.fetchView(bvid, new BiliClient.Callback<Models.ViewData>() {
            @Override
            public void onSuccess(Models.ViewData data) {
                fetching = false;
                // fix-aid-and-uploader 缺陷1：主 view 数据已含 owner.mid——EXTRA_AID
                // 短路路径（历史卡播放）在此顺带补齐 resolvedUpperMid，首次互动/弹幕
                // 加载无需再发 view?aid= 补齐请求（ensureAid 的补齐分支退为兜底：
                // view 数据未达/无 owner 时仍会触发）。过期守卫：换内容后旧 bvid 的
                // 晚到响应不写 mid（防污染新内容的互动参数）。
                if (fetchBvid != null && fetchBvid.equals(bvid)
                        && data != null && data.owner != null && data.owner.mid > 0) {
                    resolvedUpperMid = data.owner.mid;
                }
                long cid = data.cid;
                if (cid <= 0 && data.pages != null && !data.pages.isEmpty()) {
                    cid = data.pages.get(0).cid;
                }
                if (cid <= 0) {
                    showError("未获取到 cid（视频可能已失效）");
                    return;
                }
                currentCid = cid;
                videoDurationSec = data.duration > 0 ? data.duration
                        : (data.pages != null && !data.pages.isEmpty()
                                ? data.pages.get(0).duration : 0);
                if (!TextUtils.isEmpty(data.title)) {
                    titleView.setText(data.title);
                }
                // 封面预览页（GM-038）：封面/标题/简介/播放按钮，OK 进入播放。
                // 预览期不拉播放地址/弹幕段（省风控请求）。
                previewData = data;
                episodePages = data.pages;
                currentEpisodeIndex = indexOfCurrentPage(data);
                // fix-resume-multi-p（D1）：历史卡入口进度归属 EXTRA_CID 所指分 P，而
                // view 的 data.cid 是 P1 的 cid——待定目标 cid 在 pages 中则切到对应分 P
                // （选集定位与续播点对齐；下方服务端历史拉取随之按该分 P cid 进行）；
                // 目标 cid 即顶层 cid（单 P/ pages 缺失——无需切换）则保留续播点；
                // 两者皆非（分 P 已删/重传换 cid）→ 进度无法归属任何现有分 P，清续播点
                // （不跨 P seek 到错误位置）。消费后清零：每内容只应用一次（retry/重拉幂等）
                if (resumeTargetCid > 0) {
                    int targetIdx = indexOfCidInPages(data, resumeTargetCid);
                    if (targetIdx >= 0) {
                        currentCid = resumeTargetCid;
                        currentEpisodeIndex = targetIdx;
                        long targetDurationSec = data.pages.get(targetIdx).duration;
                        if (targetDurationSec > 0) {
                            videoDurationSec = targetDurationSec; // 与 switchToEpisode 同口径：分 P 时长优先
                        }
                        android.util.Log.i(TAG, "resume: multi-P entry cid=" + resumeTargetCid
                                + " matched P" + (targetIdx + 1) + ", resume point kept");
                    } else if (resumeTargetCid == cid) {
                        // 单 P / pages 缺失：目标 cid 即当前生效 cid，无需切换，保留续播点
                        android.util.Log.i(TAG, "resume: entry cid=" + resumeTargetCid
                                + " equals current cid (single-part), resume point kept");
                    } else {
                        resumePositionMs = 0;
                        android.util.Log.w(TAG, "resume: multi-P entry cid=" + resumeTargetCid
                                + " not in pages, resume point cleared (no cross-part seek)");
                    }
                    resumeTargetCid = 0;
                }
                // fix-resume-multi-p（D6）：本地回退续播点的归属分 P 校验——find 回退
                // 「同 bvid 最新条」时条目 cid 未必属于当前分 P（看 P3 后从搜索/收藏/
                // 首页打开同视频只传 bvid）。上方 D1 三分支已确定 currentCid，此处
                // 归属 cid != 当前分 P → 清续播点（不跨 P seek）；同口径覆盖「EXTRA_CID
                // 给出但 find 回退到其它分 P」变体（D1 已切/清后此处复核归属）。
                if (shouldClearResumeForCrossPart(resumeLocalCid, currentCid)) {
                    long belongCid = resumeLocalCid;
                    resumePositionMs = 0;
                    resumeLocalCid = 0;
                    android.util.Log.w(TAG, "resume: local history belongs to other part cid="
                            + belongCid + " (current cid=" + currentCid
                            + "), resume point cleared (no cross-part seek)");
                }
                // 封面预览页（GM-038）：封面/标题/UP主/简介/播放按钮，按 OK 进入播放。
                showPreview(data);
                // fix-resume-server-history：真实 cid 已得——发起一次服务端观看历史拉取
                // （每代至多一次，多入口复用不重发；失败静默回落 Intent/本地续播点）
                fetchServerHistoryIfPending();
            }

            @Override
            public void onError(String reason) {
                fetching = false;
                showError("获取视频信息失败：" + reason);
            }
        });
    }

    /** 会员专享内容（pgc）播放流程。 */
    private void startPgcFlow() {
        if (epId <= 0) {
            return;
        }
        stallRetries = 0;
        fetching = true;
        showLoading(getString(R.string.player_loading));
        // 顶栏信息行（官方 sub_title：全N集 | N.N分）：PGC 走 season 接口拉集数/区评；
        // 失败静默显官方空态（隐藏），不影响播放主流程。
        fetchPgcTopInfo();
        // 选集面板数据源：按 season_id 拉剧集列表（失败/空/缺 season_id → 面板空态，不阻塞播放）。
        schedulePgcEpisodeFetch();
        requestPgcPlaybackUrl();
    }

    /** 顶栏信息行 PGC 数据拉取（PlayerInfoClient；ep_id 直查，失败静默=官方空态）。 */
    private void fetchPgcTopInfo() {
        if (epId <= 0) {
            return;
        }
        PlayerInfoClient.fetchSeasonInfoByEp(epId, new PlayerInfoClient.Callback() {
            @Override
            public void onSeasonInfo(double score, int episodeCount) {
                updateTopInfoPgc(episodeCount, score);
            }
        });
    }

    /**
     * PGC 剧集列表拉取：season_id → fetchPgcSeasonDetail → episodes 填选集面板数据源。
     * - 跳过条件：直播/非 PGC、season_id 缺失、本季已加载、请求在途（切集/切清晰度复用同一列表）；
     * - episodes 为空/接口失败/season_id 缺失 → 面板保持空态（官方空态），不崩溃、不阻塞播放；
     * - 回调主线程（BiliClient 保证）；onNewIntent 切内容后季号不符的旧响应丢弃。
     */
    private void schedulePgcEpisodeFetch() {
        if (isLive || epId <= 0 || seasonId <= 0) {
            return;
        }
        if (pgcEpisodesLoadedSeason == seasonId || pgcEpisodesFetching) {
            return;
        }
        final long fetchSeason = seasonId;
        pgcEpisodesFetching = true;
        BiliClient.fetchPgcSeasonDetail(fetchSeason,
                new BiliClient.Callback<Models.PgcSeasonDetail>() {
                    @Override
                    public void onSuccess(Models.PgcSeasonDetail data) {
                        // 过期判断前置：已切内容/Activity 结束→旧季响应直接丢弃，且不动任何标志——
                        // 否则会把新季的在途标志（pgcEpisodesFetching）误清成 false，
                        // 新季在途期间 restartPlayback（如切清晰度）会再发一次重复请求。
                        if (isFinishing() || fetchSeason != seasonId) {
                            return; // 已切内容：丢弃旧季响应
                        }
                        pgcEpisodesFetching = false;
                        // OGV 批：缓存季详情（追番/季列表/花絮分组数据源）。在空剧集早退
                        // 之前缓存——episodes 为空不妨碍 season 详情消费方读取。
                        pgcSeasonDetail = data;
                        // impl-follow-tv-auth / fix-follow-criterion：追番状态初始化——
                        // user_status.follow（0/1）。web user_status 仅作初始化来源：
                        // TV 族写（/x/tv/follow/*）与 web 状态不同步（note #499/#715
                        // 实测），不能当写后判据（写后判据见 BiliClient.verifyFollowEffect）。
                        // userStatus 缺失（接口异常/字段裁剪）保持 -1 未知态→「追番」
                        // 文案，不误报已追；type 字段同于此处落地，供「追番/追剧」
                        // 文案区分（updateFollowLabel）。
                        // followTouchedSeason 守卫：同季已发起过切换动作时，晚到的
                        // 初始化旧快照（请求时刻生成）不得覆盖动作核验结果。
                        if (data != null && data.userStatus != null
                                && followTouchedSeason != fetchSeason) {
                            followState = data.userStatus.follow == 1 ? 1 : 0;
                            updateFollowLabel();
                        }
                        List<Episode> eps = data == null ? null : data.episodes;
                        if (eps == null || eps.isEmpty()) {
                            // 空态：面板显「暂无选集」，不影响播放
                            android.util.Log.w(TAG, "pgc episodes empty: season=" + fetchSeason);
                            return;
                        }
                        pgcEpisodes = eps;
                        pgcEpisodesLoadedSeason = fetchSeason;
                        // TRI-13：队列到达 → 刷新「播放列表」门控（菜单已开时即时显现）。
                        refreshPlaylistEntryVisibility();
                        currentEpisodeIndex = locatePgcEpisode(eps);
                        android.util.Log.i(TAG, "pgc episodes loaded: season=" + fetchSeason
                                + " count=" + eps.size() + " current=" + currentEpisodeIndex);
                        // impl-pgc-sections P1-3：剧集定位后把 currentCid/时长落到当前集
                        // （弹幕段数与 seek 对齐口径，与 switchToPgcEpisode 一致）；并以当前集
                        // aid+cid 加载弹幕——PGC 弹幕此前从不加载（scheduleDanmakuLoad 首行
                        // epId>0 直接 return，三处调用点全 VOD-only，见 schedulePgcDanmakuLoad）。
                        if (currentEpisodeIndex >= 0 && currentEpisodeIndex < eps.size()) {
                            Episode cur = eps.get(currentEpisodeIndex);
                            if (cur != null) {
                                if (cur.cid > 0) {
                                    currentCid = cur.cid;
                                    // 907 D1：首播时 requestPgcPlaybackUrl 可能因 cid
                                    // 未就绪跳过 clip，cid 晚到后补拉（门闩去重）。
                                    maybeFetchPgcClipBackfill();
                                }
                                if (cur.duration > 0) {
                                    videoDurationSec = cur.duration / 1000; // 单位毫秒
                                }
                                schedulePgcDanmakuLoad(cur);
                                // P2-3：顶栏标题为空（换内容未带 EXTRA_TITLE）时按当前集
                                // 标题回填（非空不覆盖入口传入的更完整标题）。
                                refillTopTitleFromEpisode(cur);
                            }
                        } else {
                            // P2-1：定位失败——直接以花絮 ep_id 进入（onNewIntent/历史/收藏
                            // 路径）时花絮集在 section 组内、不在主剧集列表，locatePgcEpisode
                            // 不命中 → currentEpisodeIndex=-1，上方弹幕加载被门控跳过
                            // （实测无 danmaku load / seg.so）。此处按 ep_id 在 section 组内
                            // 找到对应 Episode，以该集 aid+cid 加载弹幕（与花絮 tab 点击路径
                            // switchToPgcEpisodeDirect 同口径）；不退化成用正片 aid——花絮
                            // 弹幕挂花絮集（实测 PV oid/pid 与正片 aid 不同）。currentEpisodeIndex
                            // 保持 -1（花絮集不在主列表，选集 tab 不高亮；P2-2「下一集」据此防误跳）。
                            Episode extrasHit = findEpisodeInSection(data, epId);
                            if (extrasHit != null) {
                                if (extrasHit.cid > 0) {
                                    currentCid = extrasHit.cid;
                                    // 907 D1：花絮路径 cid 晚到回填同样补拉 clip。
                                    maybeFetchPgcClipBackfill();
                                }
                                if (extrasHit.duration > 0) {
                                    videoDurationSec = extrasHit.duration / 1000; // 单位毫秒
                                }
                                schedulePgcDanmakuLoad(extrasHit);
                                refillTopTitleFromEpisode(extrasHit);
                                android.util.Log.i(TAG, "pgc extras danmaku located: ep=" + epId);
                            }
                        }
                        // impl-pgc-sections P0：晚到剧集数据按当前 tab 刷新芯片（选集芯片/系列季/
                        // 花絮 section 集同源本季详情）。选集 tab 焦点语义不变（focusPgcEpisodeChip
                        // 只在控制条可见且面板真实展示时调用——requestFocus 不校验祖先可见性，晚到
                        // 数据会把焦点抢到隐藏芯片上致全屏按键被吞，见原注释）；系列/花絮 tab 只重建
                        // 内容、不动焦点。selectedTab!=0 时数据已缓存，用户切回对应 tab 由
                        // showTabContent 重建并复用同一数据源。
                        // P2-4：晚到数据同时补计数标题——用户在数据到达前打开 tab 时
                        // showTabContent 已走空态（标题 GONE），数据到达后只重建芯片
                        // 不补标题会「有芯片无计数」。仅面板真实展示当前 tab 内容时补
                        // （isShown && panelContentTab==selectedTab）；面板已收起或非
                        // 当前 tab 不硬顶出来——用户切回时 showTabContent 会设标题。
                        boolean panelShowingCurrentTab = episodePanel != null
                                && episodePanel.isShown()
                                && panelContentTab == selectedTab;
                        if (selectedTab == 0) {
                            buildPgcEpisodeChips();
                            if (panelShowingCurrentTab) {
                                setEpisodePanelTitle(R.string.player_panel_title_episodes_count,
                                        eps.size());
                            }
                        }
                        if (menuVisible && episodePanel != null
                                && episodePanel.isShown() && selectedTab == 0) {
                            focusPgcEpisodeChip();
                        }
                        if (selectedTab == 1) {
                            List<Models.PgcSeasonDetail.DetailSeason> seasons =
                                    pgcSeasonDetail == null ? null : pgcSeasonDetail.seasons;
                            if (seasons != null && !seasons.isEmpty()) {
                                buildSeriesChips(seasons);
                                if (panelShowingCurrentTab) {
                                    setEpisodePanelTitle(
                                            R.string.player_panel_title_series_count,
                                            seasons.size());
                                }
                            }
                        } else if (selectedTab == 2) {
                            List<Models.PgcSeasonDetail.Section> sections =
                                    pgcSeasonDetail == null ? null : pgcSeasonDetail.section;
                            if (sections != null && !sections.isEmpty()) {
                                buildExtrasChips(sections);
                                if (panelShowingCurrentTab) {
                                    setEpisodePanelTitle(
                                            R.string.player_panel_title_extras_count,
                                            extrasTotalCount(sections));
                                }
                            }
                        }
                    }

                    @Override
                    public void onError(String reason) {
                        // 过期判断前置：已切内容/Activity 结束→旧季错误直接丢弃，不动在途标志
                        // （与 onSuccess 同理——否则误清新季在途标志，造成重复请求）。
                        if (isFinishing() || fetchSeason != seasonId) {
                            return;
                        }
                        pgcEpisodesFetching = false;
                        // 失败静默：选集面板保持空态（官方空态），不打断播放主流程
                        android.util.Log.w(TAG, "pgc episode fetch failed: season="
                                + fetchSeason + " (" + reason + ")");
                    }
                });
    }

    /**
     * PGC 列表内定位当前集：先按 ep_id 匹配（Episode.id 即 ep_id），
     * 再按 cid 兼容匹配（官方 id/ep_id 口径可能不同；均未命中返回 -1 = 不高亮）。
     */
    private int locatePgcEpisode(List<Episode> eps) {
        for (int i = 0; i < eps.size(); i++) {
            Episode ep = eps.get(i);
            if (ep != null && ep.id > 0 && ep.id == epId) {
                return i;
            }
        }
        if (currentCid > 0) {
            for (int i = 0; i < eps.size(); i++) {
                Episode ep = eps.get(i);
                if (ep != null && ep.cid > 0 && ep.cid == currentCid) {
                    return i;
                }
            }
        }
        return -1;
    }

    /**
     * P2-1/P2-2：按 ep_id 在 section 组内定位集（花絮集与主 episodes 同形状，
     * Episode.id 即 ep_id）。直接以花絮 ep_id 进入时 locatePgcEpisode 在主列表
     * 不命中，弹幕加载与「下一集」防误跳均以此为准；不按 type 过滤（实测 type=1
     * 的组亦含花絮语义，见 Models.PgcSeasonDetail.Section 注释）。未命中返回 null。
     */
    private static Episode findEpisodeInSection(Models.PgcSeasonDetail detail, long targetEpId) {
        if (detail == null || detail.section == null || targetEpId <= 0) {
            return null;
        }
        for (Models.PgcSeasonDetail.Section s : detail.section) {
            if (s == null || s.episodes == null) {
                continue;
            }
            for (Episode ep : s.episodes) {
                if (ep != null && ep.id > 0 && ep.id == targetEpId) {
                    return ep;
                }
            }
        }
        return null;
    }

    /**
     * P2-3：顶栏标题为空时（换内容未带 EXTRA_TITLE → onNewIntent 已清空；或入口
     * 无标题）按集标题回填。仅在空时回填——不覆盖入口传入的更完整标题（历史/
     * 搜索卡 title）。VOD 无需此路径（fetchView 回调恒按 data.title 重设）。
     */
    private void refillTopTitleFromEpisode(Episode ep) {
        if (ep == null || titleView == null) {
            return;
        }
        if (!TextUtils.isEmpty(titleView.getText())) {
            return;
        }
        String t = !TextUtils.isEmpty(ep.title) ? ep.title : ep.long_title;
        if (!TextUtils.isEmpty(t)) {
            titleView.setText(t);
        }
    }

    /**
     * 回写当前源支持的清晰度档（四处 playurl onSuccess 回调开头调用）。
     * accept_quality null/empty=源能力未知：{@link #qualityListFor(List, int)} 退回全档；
     * 原值打 log 便于设备 logcat 排查清晰度问题。
     */
    private void noteSourceAcceptQuality(Models.PlayurlData data) {
        List<Integer> accept = data != null ? data.accept_quality : null;
        sourceAcceptQuality = accept;
        android.util.Log.i(TAG, "playurl accept_quality=" + accept);
    }

    /**
     * 普通视频清晰度路由：
     * ≥1080P 且大会员 → DASH（fnval=4048）合并音视频；否则 durl。
     * DASH 失败回退 durl 720P 并提示。
     */
    private void requestPlaybackUrl(long cid) {
        // fix-accept-reset：新 playurl 请求发起即复位源支持档——新内容/切集/切档/停滞
        // 重拉在途或 onError 期间，面板对未知退回全 6 档（qualityListFor null 分支），
        // 不再显示上一源的档位。回写仅发生在下方回调的代际守卫之后，复位不影响守卫。
        sourceAcceptQuality = null;
        resetClipState(); // 907：新内容/切集/切档复位当前 clip 状态，旧 clip 不带入新请求
        int qn = effectiveQuality();
        requestedQn = qn;
        if (qn >= Prefs.QN_VIP_MIN) {
            final long gen = ++playUrlGen; // 代际守卫：发起时自增，回调按代丢弃旧请求
            BiliClient.fetchPlayUrlDash(bvid, cid, qn, new BiliClient.Callback<Models.PlayurlData>() {
                @Override
                public void onSuccess(Models.PlayurlData playData) {
                    if (gen != playUrlGen) {
                        android.util.Log.i(TAG, "playurl callback discarded: stale gen "
                                + gen + " != " + playUrlGen);
                        return; // 已有更新的请求发起：旧回调不得覆盖新状态（fetching 归新请求所有）
                    }
                    fetching = false;
                    noteSourceAcceptQuality(playData); // 回写源支持档（面板按此过滤；陈旧代已在上文丢弃）
                    if (playData == null) {
                        // DASH 取流失败回退 durl：线路意图作废（回退从头播）。
                        invalidateRestoreIntents();
                        fallbackToDurl(cid, "该清晰度未返回 DASH 流");
                        return;
                    }
                    DashPickResult pick = playData.dash != null
                            ? pickDashVideo(playData.dash) : null;
                    if (pick != null && pick.video != null
                            && pickDashAudio(playData.dash) != null) {
                        // pick.rejected = 候选轨全都不可硬解：照常软解播放 legacyBest
                        // + 提示（prepareDash 处理），不强行降档 durl——设备本无硬解时
                        // 降档毫无收益且 html5 durl 常被钳到 480/720P。
                        prepareDash(playData, pick);
                    } else {
                        // 仅无任何可播 DASH 视频轨（无候选/缺音频轨）才回退 durl
                        // （线路意图作废：回退从头播，不带旧集位置）。
                        invalidateRestoreIntents();
                        fallbackToDurl(cid, "该清晰度未返回 DASH 流");
                    }
                }

                @Override
                public void onError(String reason) {
                    if (gen != playUrlGen) {
                        android.util.Log.i(TAG, "playurl error callback discarded: stale gen");
                        return;
                    }
                    fetching = false;
                    // 线路切换重取失败：意图作废（durl 回退不带旧位置）。
                    invalidateRestoreIntents();
                    if (isVipRequiredReason(reason)) {
                        showVipRequired("该内容需要大会员，请登录大会员账号后观看");
                        return;
                    }
                    fallbackToDurl(cid, reason);
                }
            });
        } else {
            BiliClient.fetchPlayUrl(bvid, cid, qn, durlCallback(cid, false));
        }
        // 907：与流请求并行取 clip（主请求已自增代际，clip 回调以 playUrlGen 守卫）。
        // UGC clip 恒 null 时静默无操作；aid 未就绪则跳过（不以 cid 冒充 object_id）。
        if (resolvedAid > 0) {
            fetchClipForPlayback(1, resolvedAid, cid, "", 0L);
        }
    }

    /** durl 路径回调（≤720P 或 DASH 回退）。创建即发起请求：代际守卫在此自增。 */
    private BiliClient.Callback<Models.PlayurlData> durlCallback(final long cid,
                                                                 final boolean isFallback) {
        final long gen = ++playUrlGen;
        return new BiliClient.Callback<Models.PlayurlData>() {
            @Override
            public void onSuccess(Models.PlayurlData playData) {
                if (gen != playUrlGen) {
                    android.util.Log.i(TAG, "durl playurl callback discarded: stale gen "
                            + gen + " != " + playUrlGen);
                    return; // 已有更新的请求发起：旧回调不得覆盖新状态
                }
                fetching = false;
                noteSourceAcceptQuality(playData); // 回写源支持档（面板按此过滤）
                String url = firstPlayableUrl(playData);
                if (url == null) {
                    showError(isFallback
                            ? "未获取到播放地址（回退 durl 仍为空）"
                            : "未获取到播放地址（durl 为空，可能需要登录）");
                    return;
                }
                hideState();
                if (player == null) {
                    buildPlayer();
                }
                int actual = playData.quality > 0 ? playData.quality : requestedQn;
                actualQualityQn = actual; // 会话级回写实际生效档（面板 ✓ / 底栏标签经 displayQuality() 读取）
                // audit-quality-silent 方案 A：源封顶钳回提示——实际生效档<请求档时
                // 给出明确反馈（旧行为：标签静默改写回低档、全程无提示，用户以为
                // 切换生效）。关键提示走 Critical 通道绕 3s 同文案去重。
                if (actual < requestedQn) {
                    showCenterHintCritical(qualitySourceCappedHint(actual));
                }
                String[] sel = selectLineFromCandidates(durlLineCandidates(playData),
                        PlayerSettingsPanel.getLineIndex(PlayerActivity.this));
                if (sel == null) {
                    showError(isFallback
                            ? "未获取到播放地址（回退 durl 仍为空）"
                            : "未获取到播放地址（durl 为空，可能需要登录）");
                    return;
                }
                currentLineCount = durlLineCandidates(playData).size();
                refreshLineEntryVisibility();
                prepareSource(sel[0], sel[1]);
                // P2-6：起播后拉取 VOD 在线人数（顶栏「N人正在看」）
                scheduleVodOnlineFetch();
            }

            @Override
            public void onError(String reason) {
                if (gen != playUrlGen) {
                    android.util.Log.i(TAG, "durl playurl error callback discarded: stale gen");
                    return;
                }
                fetching = false;
                invalidateRestoreIntents(); // 取流失败：线路意图作废（showError 同口径）
                if (isVipRequiredReason(reason)) {
                    showVipRequired("该内容需要大会员，请登录大会员账号后观看");
                    return;
                }
                showError("获取播放地址失败：" + reason);
            }
        };
    }

    /** pgc 播放地址请求（会员专享）：DASH 优先，无 DASH 用 durl；试看=播试看段+GM-043 叠层。 */
    private void requestPgcPlaybackUrl() {
        // fix-accept-reset：同 requestPlaybackUrl——新 playurl 在途/失败时面板退回全 6 档
        sourceAcceptQuality = null;
        resetClipState(); // 907：新内容/切集/切季复位当前 clip 状态，旧集 clip 不带入新集
        // GM-043：每次 playurl 请求重新评估试看态（切集/切清晰度后复位旧叠层）
        hideVipPreviewOverlay();
        int qn = effectiveQuality();
        requestedQn = qn;
        final long gen = ++playUrlGen; // 代际守卫：发起时自增，回调按代丢弃旧请求
        BiliClient.fetchPgcPlayUrl(epId, qn, new BiliClient.Callback<Models.PlayurlData>() {
            @Override
            public void onSuccess(Models.PlayurlData data) {
                if (gen != playUrlGen) {
                    android.util.Log.i(TAG, "pgc playurl callback discarded: stale gen "
                            + gen + " != " + playUrlGen);
                    return; // 已有更新的请求发起：旧回调不得覆盖新状态
                }
                fetching = false;
                noteSourceAcceptQuality(data); // 回写源支持档（面板按此过滤）
                // GM-043：会员专享试看——不再拦截为受限提示，而是播放试看段
                // 并显示底部 VIP 提示叠层（官方 preview_tip2：按【OK】键开通超级大会员）。
                if (data.is_preview == 1) {
                    vipPreviewActive = true;
                }
                if (data.dash != null) {
                    DashPickResult pick = pickDashVideo(data.dash);
                    if (pick.video != null && pickDashAudio(data.dash) != null) {
                        // pick.rejected = 候选轨全都不可硬解：照常软解播放 legacyBest
                        // + 提示（prepareDash 处理）——不再降 720 durl（DASH 响应 durl
                        // 常为 null，降档后仍无地址 → showError，会员试看全失效）。
                        // 仅 pick.video == null（无任何候选轨）才落到下方 durl 回退。
                        prepareDash(data, pick);
                        if (vipPreviewActive) {
                            showVipPreviewOverlay();
                        }
                        return;
                    }
                }
                String url = firstPlayableUrl(data);
                if (url == null) {
                    // DASH/durl 均为空：降清晰度再试一次（720 以下 pgc 给 mp4 durl）
                    if (qn > Prefs.QN_720) {
                        // P2-7：深色胶囊提示替换系统白卡 Toast
                        showCenterHint(getString(R.string.player_fix_quality_stream_fallback));
                        requestedQn = Prefs.QN_720;
                        BiliClient.fetchPgcPlayUrl(epId, Prefs.QN_720,
                                pgcDurlCallback());
                        // 907 D2：pgc 降档回退兜底重拉 clip（内容键判陈旧）。
                        refetchClipAfterFallback(currentCid);
                    } else if (vipPreviewActive) {
                        // 试看流也取不到：回到受限提示（官方空态兜底，不播错误页）
                        showVipRequired("该内容为大会员专享，当前仅可试看。请登录大会员账号后观看");
                    } else {
                        showError("未获取到播放地址（pgc 返回为空）");
                    }
                    return;
                }
                hideState();
                if (player == null) {
                    buildPlayer();
                }
                int actual = data.quality > 0 ? data.quality : requestedQn;
                actualQualityQn = actual; // 会话级回写实际生效档
                // audit-quality-silent 方案 A：源封顶钳回提示（实际生效档<请求档）。
                if (actual < requestedQn) {
                    showCenterHintCritical(qualitySourceCappedHint(actual));
                }
                String[] sel = selectLineFromCandidates(durlLineCandidates(data),
                        PlayerSettingsPanel.getLineIndex(PlayerActivity.this));
                if (sel == null) {
                    showError("未获取到播放地址（pgc 返回为空）");
                    return;
                }
                currentLineCount = durlLineCandidates(data).size();
                refreshLineEntryVisibility();
                prepareSource(sel[0], sel[1]);
                if (vipPreviewActive) {
                    showVipPreviewOverlay();
                }
            }

            @Override
            public void onError(String reason) {
                if (gen != playUrlGen) {
                    android.util.Log.i(TAG, "pgc playurl error callback discarded: stale gen");
                    return;
                }
                fetching = false;
                invalidateRestoreIntents(); // 取流失败：线路意图作废（showError 同口径）
                if (isVipRequiredReason(reason)) {
                    showVipRequired("该内容需要大会员，请登录大会员账号后观看");
                    return;
                }
                showError("获取播放地址失败：" + reason);
            }
        });
        // 907：与 pgc 流请求并行取 clip（object_id=ep_id、ogv_aid=avid、season_id）。
        // cid 未就绪（currentCid<=0）时跳过——TV playurl 要求 cid，不以 ep_id 冒充。
        if (epId > 0 && currentCid > 0) {
            fetchClipForPlayback(2, epId, currentCid,
                    resolvedAid > 0 ? String.valueOf(resolvedAid) : "", seasonId);
        }
    }

    // ---------------------------------------------------------------- 907 clip 跳过片头片尾

    /** 复位当前内容 clip 状态（新内容/切集/切季入口同处调用）：仅清当前 clip 与
     *  Tracker，内存缓存按 type|object_id|cid 保留供同内容切档复用；不写
     *  pendingRestore*、不调 invalidateRestoreIntents。 */
    private void resetClipState() {
        currentClip = null;
        clipTracker = null;
        clipFetchGate.resetAll(); // 全部键复位：旧拉取的迟到回调 token 失效，不清新拉取
        if (settingsPanel != null) {
            settingsPanel.setClipAvailable(false);
        }
    }

    /** 并行取 clip：缓存命中直接落地，否则异步拉取；陈旧判据用内容键门闩
     *  （ClipFetchGate per-key + token），降档/回退自增 playUrlGen 不误杀在途
     *  回调；在途/已终结同键不重复拉取（cid 晚到回填与回退重拉均经此去重），
     *  不同键互不阻塞（cid 修正 X→Y 时 Y 不被 X 的在途/终结态挡住）。回调携带
     *  begin 返回的 token：切档复位或同键重拉后旧 token 失效，迟到回调丢弃，
     *  不清新拉取的在途态。失败/无 clip 静默不设 clip，播放不受影响。 */
    private void fetchClipForPlayback(int type, long objectId, long cid,
                                      String ogvAid, long seasonId) {
        if (type <= 0 || objectId <= 0 || cid <= 0) {
            return;
        }
        final String key = ClipSkipLogic.cacheKey(type, objectId, cid);
        Models.Clip cached = clipCache.get(key);
        if (cached != null) {
            clipFetchGate.markCached(key);
            applyClip(cached);
            return;
        }
        final String token = clipFetchGate.begin(key);
        if (token == null) {
            return; // 同键已在途或已终结（缺失/无 clip）：不重复拉取
        }
        BiliClient.fetchTvPlayUrlClip(type, objectId, cid, ogvAid, seasonId,
                new BiliClient.Callback<Models.PlayurlData>() {
                    @Override
                    public void onSuccess(Models.PlayurlData data) {
                        if (!clipFetchGate.complete(key, token)) {
                            android.util.Log.i(TAG, "tv clip callback discarded: stale clip "
                                    + "fetch token for " + key);
                            return;
                        }
                        if (data == null || data.clip == null) {
                            android.util.Log.i(TAG, "tv clip missing: no clip in response"
                                    + " (type=" + type + ", object_id=" + objectId + ")");
                            return;
                        }
                        clipCache.put(key, data.clip);
                        applyClip(data.clip);
                    }

                    @Override
                    public void onError(String reason) {
                        // clip missing（响应合法但无分段）为终结态：后续 cid 回填/回退
                        // 不再重拉；网络/HTTP/code/非法参数为非终结态，允许重试。
                        if (reason != null && reason.startsWith("clip missing")) {
                            if (!clipFetchGate.complete(key, token)) {
                                return; // 已切内容（门闩已复位）或 token 已失效：旧回调丢弃
                            }
                            android.util.Log.i(TAG, "tv clip missing: " + reason
                                    + " (playback unaffected)");
                        } else {
                            if (!clipFetchGate.fail(key, token)) {
                                return; // 已切内容（门闩已复位）或 token 已失效：旧回调丢弃
                            }
                            android.util.Log.w(TAG, "tv clip fetch failed: " + reason
                                    + " (playback unaffected)");
                        }
                    }
                });
    }

    /** PGC 首播 cid 晚到回填（schedulePgcEpisodeFetch 异步回填 currentCid 后）：
     *  requestPgcPlaybackUrl 在 cid 未就绪时跳过 clip，此处补拉；经
     *  fetchClipForPlayback 的 per-key token 门闩去重——同键已拉/在途不重复，
     *  与其它键在途/终结互不阻塞，回调 token 判据丢弃陈旧拉取。 */
    private void maybeFetchPgcClipBackfill() {
        if (isLive || epId <= 0 || currentCid <= 0) {
            return;
        }
        fetchClipForPlayback(2, epId, currentCid,
                resolvedAid > 0 ? String.valueOf(resolvedAid) : "", seasonId);
    }

    /** 降档/回退兜底重拉：以当前内容（PGC epId / VOD aid + 指定 cid）再走一次
     *  fetchClipForPlayback——缓存命中直接 applyClip，per-key token 门闩判据：
     *  同键在途不重复、非终结失败重试、其它键状态不阻塞本键重拉。 */
    private void refetchClipAfterFallback(long cid) {
        if (epId > 0) {
            if (cid > 0) {
                fetchClipForPlayback(2, epId, cid,
                        resolvedAid > 0 ? String.valueOf(resolvedAid) : "", seasonId);
            }
        } else if (resolvedAid > 0 && cid > 0) {
            fetchClipForPlayback(1, resolvedAid, cid, "", 0L);
        }
    }

    /** 落地 clip：建 Tracker 并同步 907 行门控（面板打开时 rebuildRows 插拔 907）。 */
    private void applyClip(Models.Clip clip) {
        currentClip = clip;
        clipTracker = new ClipSkipLogic.Tracker(clip);
        if (settingsPanel != null) {
            settingsPanel.setClipAvailable(ClipSkipLogic.isAvailable(clip));
        }
    }

    /** updateProgress 续播钩子之后的 clip 判定：预警弹 tv_toast 一次、区间内
     *  seekTo(end*1000) 并弹 tv_toast_done（抑制规则在 ClipSkipLogic）；clip
     *  seek 不写 pendingRestore*、不调 invalidateRestoreIntents。 */
    private void checkClipSkip() {
        if (isLive || player == null || clipTracker == null) {
            return;
        }
        // D5：恢复 seek 未消费期间（pendingRestoreSeekMs>0 待 READY 落地，或初始
        // 续播 resumePositionMs>0 未消费、时长未知待 tick 重试）暂缓消费分段——
        // seek 与预警均暂缓，不重置 Tracker；两来源均消费/清零后 tick 恢复。
        if (ClipSkipLogic.shouldDeferClipCheck(pendingRestoreSeekMs,
                resumePositionMs, resumeSeekApplied)) {
            return;
        }
        long posSec = player.getCurrentPosition() / 1000L;
        long dur = player.getDuration();
        boolean durationKnown = dur > 0 && dur != C.TIME_UNSET;
        ClipSkipLogic.TickResult result = clipTracker.tick(posSec,
                Prefs.getSkipTitlesAndEndings(), durationKnown,
                durationKnown ? dur / 1000L : 0L);
        if (result.kind == ClipSkipLogic.TickResult.Kind.SEEK) {
            player.seekTo(result.seekToMs);
            if (result.toastText != null && !result.toastText.isEmpty()) {
                showHint(result.toastText);
            }
        } else if (result.kind == ClipSkipLogic.TickResult.Kind.WARN) {
            if (result.toastText != null && !result.toastText.isEmpty()) {
                showHint(result.toastText);
            }
        }
    }

    /** prepare 前是否有恢复意图待消费（决定 OP start==0 初位置是否让位于恢复 seek）。 */
    private boolean hasPendingRestoreIntent() {
        return pendingLineSwitch.isArmed() || pendingReprepareRestore.isArmed()
                || pendingRestoreSeekMs > 0
                || (!resumeSeekApplied && resumePositionMs > 0);
    }

    /** OP start==0 初位置门控（prepare 消费恢复意图之后调用）：无恢复意图且
     *  clip 已就绪时 seek 到 end*1000；clip 迟到则由 updateProgress 的 tick 兜底。 */
    private void applyClipInitialPosition(boolean hasRestoreIntent) {
        if (isLive || player == null || hasRestoreIntent) {
            return;
        }
        long target = ClipSkipLogic.initialSeekMs(currentClip,
                Prefs.getSkipTitlesAndEndings(), hasRestoreIntent);
        if (target >= 0) {
            player.seekTo(target);
        }
    }

    /** pgc 降清晰度回退时的 durl 回调。创建即发起请求：代际守卫在此自增。 */
    private BiliClient.Callback<Models.PlayurlData> pgcDurlCallback() {
        final long gen = ++playUrlGen;
        return new BiliClient.Callback<Models.PlayurlData>() {
            @Override
            public void onSuccess(Models.PlayurlData data) {
                if (gen != playUrlGen) {
                    android.util.Log.i(TAG, "pgc durl callback discarded: stale gen "
                            + gen + " != " + playUrlGen);
                    return; // 已有更新的请求发起：旧回调不得覆盖新状态
                }
                fetching = false;
                noteSourceAcceptQuality(data); // 回写源支持档（面板按此过滤）
                // GM-043：降清晰度回退路径同样支持试看叠层
                if (data.is_preview == 1) {
                    vipPreviewActive = true;
                }
                String url = firstPlayableUrl(data);
                if (url == null) {
                    if (vipPreviewActive) {
                        showVipRequired("该内容为大会员专享，当前仅可试看。请登录大会员账号后观看");
                    } else {
                        showError("未获取到播放地址（pgc 回退后仍为空）");
                    }
                    return;
                }
                hideState();
                if (player == null) {
                    buildPlayer();
                }
                int actual = data.quality > 0 ? data.quality : requestedQn;
                actualQualityQn = actual; // 会话级回写实际生效档
                // audit-quality-silent 方案 A：源封顶钳回提示（实际生效档<请求档）。
                if (actual < requestedQn) {
                    showCenterHintCritical(qualitySourceCappedHint(actual));
                }
                String[] sel = selectLineFromCandidates(durlLineCandidates(data),
                        PlayerSettingsPanel.getLineIndex(PlayerActivity.this));
                if (sel == null) {
                    showError("未获取到播放地址（pgc 返回为空）");
                    return;
                }
                currentLineCount = durlLineCandidates(data).size();
                refreshLineEntryVisibility();
                prepareSource(sel[0], sel[1]);
                if (vipPreviewActive) {
                    showVipPreviewOverlay();
                }
            }

            @Override
            public void onError(String reason) {
                if (gen != playUrlGen) {
                    android.util.Log.i(TAG, "pgc durl error callback discarded: stale gen");
                    return;
                }
                fetching = false;
                invalidateRestoreIntents(); // 取流失败：线路意图作废（showError 同口径）
                if (isVipRequiredReason(reason)) {
                    showVipRequired("该内容需要大会员，请登录大会员账号后观看");
                    return;
                }
                showError("获取播放地址失败：" + reason);
            }
        };
    }

    /** DASH 失败回退 durl 720P（普通视频）。 */
    private void fallbackToDurl(long cid, String why) {
        android.util.Log.w(TAG, "DASH fallback to durl: " + why);
        // P2-7：深色胶囊提示替换系统白卡 Toast
        showCenterHint(getString(R.string.player_fix_quality_dash_fallback, why));
        requestedQn = Prefs.QN_720;
        BiliClient.fetchPlayUrl(bvid, cid, Prefs.QN_720, durlCallback(cid, true));
        // 907 D2：回退自增 playUrlGen 不再误杀 clip，但显式兜底重拉——
        // 缓存命中直接 applyClip，在途不重复，非终结失败重试。
        refetchClipAfterFallback(cid);
    }

    // ---------------------------------------------------------------- fix-4003 解码失败自动降级

    /**
     * 解码族错误码（4001-4005）：解码器初始化/查询/解码/格式能力族——自动降级的
     * 触发面。IO/DRM/解析族错误不在此列（降级无益，落回旧错误页）。
     * package-private 供 PlayerDecoderErrorRoutingTest 单测。
     */
    static boolean isDecoderErrorCode(int errorCode) {
        return errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                || errorCode == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED
                || errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED
                || errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES
                || errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED;
    }

    /**
     * 解码族错误的渲染器类型分流（reviewer 门禁项：音频解码错误不得进视频降级阶梯）：
     * <ul>
     *   <li>rendererFormat 为 video/* → true（视频解码器失败，进降级阶梯）；</li>
     *   <li>audio/* → false（音频解码失败降视频码率无益；调用方落回错误页——
     *       「报错」而非「降码率」）；</li>
     *   <li>无法识别（非 ExoPlaybackException / rendererFormat 或 sampleMimeType
     *       缺失）→ false：宁可漏降不可误降（旧行为=错误页）。</li>
     * </ul>
     * 正向识别的安全性依据：media3 1.3.1 MediaCodecRenderer 运行期解码失败经
     * createRendererException(cause, inputFormat, ..., ERROR_CODE_DECODING_FAILED)
     * 抛出（1.3.1 源码核实），视频/音频渲染器异常均携带对应轨 format，「无法识别」
     * 分支仅为防御兜底，不影响真实 4003 链路。
     * package-private 供 PlayerDecoderErrorRoutingTest 单测。
     */
    static boolean isVideoRendererError(PlaybackException error) {
        if (!(error instanceof ExoPlaybackException)) {
            return false;
        }
        Format rendererFormat = ((ExoPlaybackException) error).rendererFormat;
        if (rendererFormat == null || rendererFormat.sampleMimeType == null) {
            return false;
        }
        return rendererFormat.sampleMimeType.startsWith("video/");
    }

    /**
     * 识别「media3 未能归类的解码器运行时失败」（fix-1004，media3 1.3.1 源码逐行
     * 证实）：MediaCodecRenderer.render 仅当 isMediaCodecException 命中
     * （instanceof MediaCodec.CodecException，或栈顶帧精确等于
     * android.media.MediaCodec）时才把 ISE 包成 4003 携带 rendererFormat
     * （MediaCodecRenderer.java:840-853, 2469-2476），其余 ISE 经 :853 原样重抛；
     * 泄漏的 ISE 到达 ExoPlayerImplInternal 的 catch(RuntimeException) 被包成 1004
     * （ERROR_CODE_FAILED_RUNTIME_CHECK，ExoPlayerImplInternal.java:690-698），此时
     * rendererFormat=null（ExoPlaybackException.createForUnexpected，
     * ExoPlaybackException.java:215-227），无法按 4003 族方式分流渲染器类型。
     * 真机 TCL 上同一厂商 OMX 4K 运行时错误（errcode 0x90000001）有时分类为 4003
     * （降级救回）、有时泄漏为 1004（卡死错误页）：分类取决于 ISE 抛出帧位置，
     * 非确定性。
     * <p>
     * 判定机理（正向识别，与 {@link #isVideoRendererError} 同一门禁哲学——音频
     * 错误不得进视频降级阶梯；不针对特定视频/format 特判）：1004 只可能由播放
     * 线程泄漏的 ISE 包装而来（源码证实）；扫描 cause 的全部栈帧——构造时栈=
     * 抛出点+调用链——仅当出现视频渲染器包帧才判定泄漏源自视频解码管线：
     * <ul>
     *   <li>视频解码管线泄漏必含 androidx.media3.exoplayer.video.* 帧：播放线程
     *       对 Renderer.render 的接口派发必然落在 MediaCodecVideoRenderer.render
     *       override（media3 1.3.1 字节码核实），其内部经 super.render 进入共享
     *       解码管线——视频帧恒在调用链上，厂商/框架/适配器各层抛出点均覆盖；</li>
     *   <li>音频解码管线泄漏恒不含视频包帧：音频调用链不引用
     *       androidx.media3.exoplayer.video（MediaCodecAudioRenderer 字节码核实
     *       0 处引用），音频渲染器不 override render（派发落点为
     *       MediaCodecRenderer.render 基类帧）——音频 MediaCodec 路径泄漏的 1004
     *       不会误入视频降级/污染视频黑名单，按门禁落错误页；</li>
     *   <li>IAE（参数误用族）保守排除；网络/IO/DRM/解析族错误码空间
     *       （1000-1003/2000+/3000+/6000+）与 1004 不相交，天然不会误入本分支。</li>
     * </ul>
     * 残余权衡（诚实声明）：视频渲染器实例的泄漏栈若不含视频包帧（如消息路径
     * flush 类泄漏，handleMessage 为继承的基类帧），不进阶梯、落错误页——真机
     * 已证实的厂商 OMX 运行时失败均发生在 render 输出处理路径（视频帧必然在
     * 栈上），该残余不影响已证实的救回面；旧「歧义时仍进阶梯」权衡会使音频
     * 泄漏误入视频阶梯（污染视频黑名单+无谓降档），与 isVideoRendererError 的
     * 音频分流门禁自相矛盾，故废弃。
     * package-private 供 PlayerDecoderErrorRoutingTest 纯函数单测。
     */
    static boolean isLeakedDecoderRuntimeError(PlaybackException error) {
        if (error.errorCode != PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK) {
            return false;
        }
        Throwable cause = error.getCause();
        if (!(cause instanceof IllegalStateException)) {
            return false;
        }
        for (StackTraceElement frame : cause.getStackTrace()) {
            if (frame.getClassName().startsWith("androidx.media3.exoplayer.video.")) {
                return true; // 栈含视频渲染器帧：泄漏位于视频解码管线
            }
        }
        return false;
    }

    /** 复位自动降级预算与运行时不稳定编码黑名单（新内容/切集/切档/重试/切季入口调用）。 */
    private void resetDecoderFallbackState() {
        decoderFallbackSession.reset();
    }

    /**
     * fix-4003 降级会话状态机（纯数据+纯判定，package-private 供
     * PlayerDecoderFallbackSessionTest 单测）：
     * <ul>
     *   <li>actionsUsed：本播放会话已消耗的降级预算（失败入口计数，级联修复链
     *       不重复计数）；</li>
     *   <li>unstableCodecBits：运行时实证不可靠的编码能力位掩码——入黑名单只
     *       证明该编码族运行时真实失败过（硬解或软解侧），不证明尝试过其硬解；
     *       文案消费方必须结合设备静态能力声明判定归因（见 rejectedPickReason /
     *       downgradeReason）。与 hwVideoCapsCache（静态能力声明）互补：一个说
     *       "设备声称支持"，一个说"运行时实测翻车"。选流避开（pickDashVideo 的
     *       best 循环）与软解兜底基准（legacyBest）互不影响——保留"切软解"最后
     *       手段。</li>
     * </ul>
     * 复位语义：新播放意图=新播放会话（设备运行时状态可能已恢复，给用户新机会），
     * 全部入口经 {@link #resetDecoderFallbackState()} 复位：startPlaybackFlow
     * （新内容）/ restartPlayback（切档/切集/切线路）/ enterPlayback（错误态重试/
     * 预览页起播）/ switchToSeason（切季）。
     */
    static final class DecoderFallbackSession {
        /** 本会话已消耗的降级预算（失败入口计数）。 */
        int actionsUsed;
        /** 运行时实证不可靠的编码能力位掩码（失败入口按位或入）。 */
        int unstableCodecBits;

        /** 新播放意图复位：预算与黑名单清零。 */
        void reset() {
            actionsUsed = 0;
            unstableCodecBits = 0;
        }

        /** 预算是否耗尽（失败入口检查：超限 → 放弃降级落错误页）。 */
        boolean budgetExhausted() {
            return actionsUsed >= MAX_DECODER_FALLBACK_ACTIONS;
        }

        /**
         * 失败入口：消耗一次预算并登记实际失败的编码族。一次失败=一次消耗；
         * capBit=0（未知族）消耗预算但不入黑名单——bit 0 过滤不掉任何轨，
         * 登记无意义（codecFamilyKnown 分支语义）。
         */
        void consumeFailure(int failedCapBit) {
            actionsUsed++;
            if (failedCapBit != 0) {
                unstableCodecBits |= failedCapBit;
            }
        }

        /** 该编码族是否运行时实证不稳定（capBit=0 恒 false：未知族不入黑名单口径）。 */
        boolean isUnstable(int capBit) {
            return capBit != 0 && (unstableCodecBits & capBit) != 0;
        }
    }

    /**
     * 解码失败自动降级入口（onPlayerError 非直播分支）。返回 true = 已派发降级
     * 动作（调用方不得再显示错误页）；false = 预算耗尽/无可降级依据，调用方落回
     * 旧错误页。决策依据=运行时失败反馈（失败 Format 的编码族 + 清晰度档阶梯）
     * 与设备能力声明，不针对特定视频/特定 format 字符串特判。
     * 预算语义（reviewer 门禁项）：一次失败事件=一次预算消耗，仅在本入口计数；
     * 后续级联（同档换编码/降档/重拉失败续降）属同一失败的修复链，不再计数——
     * 级联长度由清晰度阶梯严格递减天然限界。
     */
    private boolean handleDecoderFailureFallback() {
        if (epId <= 0 && currentCid <= 0) {
            return false; // 直链/投屏等无 cid/ep 入口：无降级依据，落回错误页
        }
        if (decoderFallbackSession.budgetExhausted()) {
            android.util.Log.w(TAG, "decoder fallback budget exhausted ("
                    + MAX_DECODER_FALLBACK_ACTIONS + " failures remediated), surfacing error");
            return false;
        }
        // 预算内才派发降级：派发前保存当前播放头，级联（同档换编码/降档）至
        // prepare 消费一次；预算耗尽/无更低档落错误页时 showError invalidate。
        armReprepareRestore();
        Format failedFormat = player != null ? player.getVideoFormat() : null;
        int failedBit = failedFormat != null ? capBitOfCodec(failedFormat.codecs) : 0;
        if (failedBit == 0 && lastPrepareWasDash) {
            // codecs 为 null/未识别且本会话为 DASH 源：以本次 prepare 实际选中轨
            // 的能力位兜底（prepareDash 回写），识别失败编码族。durl 会话不借用
            // 历史 DASH prepare 的陈旧位（防归因串味）。
            failedBit = lastPickedVideoCapBit;
        }
        // 一次失败=一次消耗：失败入口计一次并登记实际失败族；级联派发处不得再
        // 计数（旧口径在派发点计数，「同档换编码被拒后续降档」会把同一次失败计
        // 两次，名义 4 次预算实际不足）。capBit=0（未知族）消耗预算但不入黑名单
        // （bit 0 过滤不掉任何轨，登记无意义）。
        decoderFallbackSession.consumeFailure(failedBit);
        // 编码族未知（codecs null/未识别且无兜底）时的安全分支（reviewer 门禁项，
        // 不得静默失效）：不走「同档换编码」——黑名单滤不掉未知族，重拉必然选回
        // 同一路白耗预算——直接按更保守策略降档。
        boolean codecFamilyKnown = failedBit != 0;
        android.util.Log.w(TAG, "decoder runtime failure, auto downgrade: codec="
                + (failedFormat != null
                        ? failedFormat.codecs + " " + failedFormat.width + "x" + failedFormat.height
                        : "unknown")
                + " failedBit=" + failedBit
                + " codecFamilyKnown=" + codecFamilyKnown
                + " unstableBits=" + hwCapsDesc(decoderFallbackSession.unstableCodecBits)
                + " requestedQn=" + requestedQn + " epId=" + epId);
        if (codecFamilyKnown && lastPrepareWasDash
                && requestedQn >= Prefs.QN_VIP_MIN && epId <= 0) {
            // UGC DASH 动作=同档换编码：原档重拉 DASH，选流避开运行时不稳定编码族
            // （pickDashVideo 黑名单过滤）。该档无其它编码可选时回调继续降档。
            fetching = true;
            showLoading(getString(R.string.player_loading));
            showCenterHintCritical(getString(R.string.player_decode_fallback_hint,
                    "正在切换编码重试"));
            BiliClient.fetchPlayUrlDash(bvid, currentCid, requestedQn,
                    decoderFallbackDashCallback(currentCid));
            return true;
        }
        return stepDownDecoderFallback(codecFamilyKnown
                ? "解码失败" : "解码失败（编码族未知，直接降档）");
    }

    /**
     * 降一档清晰度：DASH 档阶梯下移 / durl 档下移 / PGC 复用既有「720 durl 降档」
     * 路径（pgc durl 仅 ≤720 档可用，钳到该档）。派发成功返回 true；已无更低档
     * 返回 false（调用方落回错误页）。预算已在失败入口计过（handleDecoderFailure-
     * Fallback），本方法属同一失败的修复链：不重复计数、不再查预算——级联长度
     * 由 {@link #nextLowerQuality} 严格递减天然限界。
     */
    private boolean stepDownDecoderFallback(String why) {
        int next = nextLowerQuality(requestedQn);
        if (next <= 0) {
            android.util.Log.w(TAG, "no lower quality tier below " + requestedQn
                    + ", surfacing error");
            return false;
        }
        fetching = true;
        if (epId > 0) {
            // PGC：durl 仅 ≤720 档可用（与既有空地址降档路径同口径），钳到该档。
            int pgcTarget = Math.min(next, Prefs.QN_720);
            requestedQn = pgcTarget;
            android.util.Log.i(TAG, "pgc decoder fallback: durl " + pgcTarget + " (" + why + ")");
            showLoading(getString(R.string.player_loading));
            showCenterHintCritical(getString(R.string.player_decode_fallback_hint,
                    "已降档 " + Prefs.qualityLabel(pgcTarget) + " 重试"));
            BiliClient.fetchPgcPlayUrl(epId, pgcTarget, pgcDurlCallback());
            // 907 D2：降档回退兜底重拉 clip。
            refetchClipAfterFallback(currentCid);
            return true;
        }
        requestedQn = next;
        android.util.Log.i(TAG, "decoder fallback step-down: qn=" + next + " (" + why + ")");
        showLoading(getString(R.string.player_loading));
        showCenterHintCritical(getString(R.string.player_decode_fallback_hint,
                "已降档 " + Prefs.qualityLabel(next) + " 重试"));
        if (next >= Prefs.QN_VIP_MIN) {
            BiliClient.fetchPlayUrlDash(bvid, currentCid, next,
                    decoderFallbackDashCallback(currentCid));
        } else {
            BiliClient.fetchPlayUrl(bvid, currentCid, next, durlCallback(currentCid, true));
        }
        // 907 D2：降档回退兜底重拉 clip（在途不重复、缓存命中直接落地）。
        refetchClipAfterFallback(currentCid);
        return true;
    }

    /**
     * 解码失败降级专用 DASH 重拉回调（选流已带运行时不稳定编码黑名单）。
     * 选中非不稳定族（含降档后低档）→ 直接播放并提示；只剩不稳定族（rejected）→
     * 软解实证成立时软解兜底，否则继续降档；无可播轨 → 继续降档。所有 stepDown
     * 派发处统一经 {@link #closeDecoderFallbackDispatch} 收口：false（无更低档）
     * 必须落错误页，防 loading 遮罩无错误页悬挂。
     */
    private BiliClient.Callback<Models.PlayurlData> decoderFallbackDashCallback(final long cid) {
        final long gen = ++playUrlGen;
        return new BiliClient.Callback<Models.PlayurlData>() {
            @Override
            public void onSuccess(Models.PlayurlData playData) {
                if (gen != playUrlGen) {
                    android.util.Log.i(TAG, "decoder fallback dash callback discarded: stale gen");
                    return;
                }
                fetching = false;
                noteSourceAcceptQuality(playData);
                if (playData == null || playData.dash == null) {
                    closeDecoderFallbackDispatch(
                            stepDownDecoderFallback("DASH 流不可用"),
                            () -> showDecoderFallbackExhausted());
                    return;
                }
                DashPickResult pick = pickDashVideo(playData.dash);
                Models.DashAudio audio = pickDashAudio(playData.dash);
                if (pick.video == null || audio == null) {
                    closeDecoderFallbackDispatch(
                            stepDownDecoderFallback("无可播 DASH 轨"),
                            () -> showDecoderFallbackExhausted());
                    return;
                }
                if (pick.rejected) {
                    // rejected 语义必须区分（动作与文案一致，reviewer 门禁项：
                    // 禁止文案撒谎）：动作由纯函数 rejectedPickReason 判定（可单测，
                    // 与 prepareDash 常规路径同一口径）——
                    // ① SW_DECODING（设备明确无该编码族硬解 且 平台存在该族软解组件
                    //    [MediaCodecList 实证，见 scanSwVideoCaps] 且 该族未入黑名单）
                    //    → media3 maybeInitCodecWithFallback 逐个尝试 selector 返回
                    //    的解码器（1.3.1 源码核实），该族唯一可用解码器即软解组件 →
                    //    prepareDash(legacyBest) 真实走软解，「已切换软解播放」文案成立；
                    // ② 其余成因（HW_UNSTABLE/RUNTIME_FAILED/UNKNOWN）→ 继续降档：
                    //    硬解存在但运行时不稳定时 prepareDash(legacyBest) 仍会由 media3
                    //    选同族硬解（setEnableDecoderFallback 只覆盖初始化失败）；该族
                    //    运行时已失败过（入黑名单）时重 prepare 同族是无效循环
                    //    （同一条轨反复失败直到预算耗尽）——一律改走降档；无更低档时
                    //    经 closeDecoderFallbackDispatch 诚实落错误页。
                    int rejectedBit = capBitOfVideo(pick.video);
                    int rejectedReason = rejectedPickReason(rejectedBit, hwVideoCaps(),
                            swVideoCaps(), decoderFallbackSession.unstableCodecBits);
                    if (rejectedReason == REJECTED_REASON_SW_DECODING) {
                        prepareDash(playData, pick);
                        showCenterHintCritical(getString(R.string.player_decode_fallback_hint,
                                getString(R.string.player_rejected_sw_decoding_hint)));
                        return;
                    }
                    closeDecoderFallbackDispatch(
                            stepDownDecoderFallback("该档无替代编码"),
                            () -> showDecoderFallbackExhausted());
                    return;
                }
                int pickedBit = capBitOfVideo(pick.video);
                if (decoderFallbackSession.isUnstable(pickedBit)) {
                    // 防御：黑名单应已把不稳定族滤出 best，走到这里说明口径矛盾——继续降档。
                    closeDecoderFallbackDispatch(
                            stepDownDecoderFallback("黑名单外仍选中不稳定编码"),
                            () -> showDecoderFallbackExhausted());
                    return;
                }
                prepareDash(playData, pick);
                showCenterHintCritical(getString(R.string.player_decode_fallback_hint,
                        pickedBit == 0
                                ? "已切换 " + Prefs.qualityLabel(pick.video.id) + " 重试"
                                : "已切换 " + codecFamilyLabel(pickedBit) + " "
                                        + Prefs.qualityLabel(pick.video.id) + " 重试"));
            }

            @Override
            public void onError(String reason) {
                if (gen != playUrlGen) {
                    android.util.Log.i(TAG, "decoder fallback dash error callback discarded: stale gen");
                    return;
                }
                fetching = false;
                android.util.Log.w(TAG, "decoder fallback dash fetch failed: " + reason);
                closeDecoderFallbackDispatch(
                        stepDownDecoderFallback("DASH 重拉失败：" + reason),
                        () -> showDecoderFallbackExhausted());
            }
        };
    }

    /**
     * 降档派发结果收口（契约执行点，package-private 供单测）：
     * {@link #stepDownDecoderFallback} true=已派发新请求（调用方直接返回，等重拉
     * 回调）；false=已无更低档，必须落错误页收口（showError 收起 loading 遮罩、
     * 重试按钮可见）——全部降级重拉回调派发处统一经本收口，防止漏判 false 返回值
     * 时 loading 遮罩无错误页悬挂（reviewer 门禁项）。
     */
    static void closeDecoderFallbackDispatch(boolean stepDownDispatched, Runnable errorPage) {
        if (!stepDownDispatched) {
            errorPage.run();
        }
    }

    /** 降级链无更低档时的错误页收口（全部 stepDown false 派发处统一文案）。 */
    private void showDecoderFallbackExhausted() {
        showError(getString(R.string.player_decoder_fallback_exhausted));
    }

    /**
     * 清晰度档阶梯（高→低）：返回严格低于当前档的最高档；已最低档返回 0（无可降）。
     * package-private 供 {@link PlayerQualityLadderTest} 纯函数单测。
     */
    static int nextLowerQuality(int qn) {
        if (qn <= 0) {
            return 0;
        }
        int[] ladder = {Prefs.QN_4K, Prefs.QN_1080P, Prefs.QN_1080, Prefs.QN_720,
                Prefs.QN_480, Prefs.QN_360};
        for (int i = 0; i < ladder.length; i++) {
            if (ladder[i] < qn) {
                return ladder[i];
            }
        }
        return 0;
    }

    /** 编码能力位 → 编码族标签（降级提示文案用）；未识别位返回「未知编码」。 */
    private static String codecFamilyLabel(int capBit) {
        if (capBit == HW_CAP_AVC) {
            return "AVC";
        }
        if (capBit == HW_CAP_HEVC) {
            return "HEVC";
        }
        if (capBit == HW_CAP_AV01) {
            return "AV1";
        }
        return "未知编码";
    }

    /**
     * 实际生效清晰度：非大会员把 1080P+ 钳回 720 并提示
     * （设置页选项已隐藏，此处防御持久化残留/旧值）。
     */
    private int effectiveQuality() {
        int qn = Prefs.getQuality();
        if (qn >= Prefs.QN_VIP_MIN && !AuthSession.isVip()) {
            // P2-7：深色胶囊提示替换系统白卡 Toast；effectiveQuality 在每次
            // requestPlaybackUrl 调用，去重防抖避免重启播放时重复弹（见 showCenterHint）
            showCenterHint(getString(R.string.player_fix_quality_vip_clamped));
            return Prefs.QN_720;
        }
        return qn;
    }

    /**
     * 展示口径清晰度（audit-quality-silent 方案 A）：优先返回会话级实际生效档
     * （actualQualityQn，由四处 playurl 回调回写）；尚无回调落地（起播前/预览页）
     * 时回退 {@link #effectiveQuality()}（=Prefs 请求偏好+VIP 钳位，旧行为）。
     * 面板 ✓ / 底栏标签两处统一走本方法，保证与「实际生效档」一致
     * （GM-057 对齐官方：右上角清晰度角标已移除）；
     * Prefs 不回写钳回值——用户偏好保留，对支持该档的下一个视频仍生效。
     */
    private int displayQuality() {
        if (actualQualityQn > 0) {
            return actualQualityQn;
        }
        return effectiveQuality();
    }

    /** playurl 错误原因是否指向会员/登录限制（-403/-404）。 */
    private static boolean isVipRequiredReason(String reason) {
        return reason != null && (reason.contains("code=-403") || reason.contains("code=-404"));
    }

    /** 会员受限提示：显示“该内容需要大会员”+ 去登录按钮。 */
    private void showVipRequired(String message) {
        // 线路切换重取失败（会员受限）：意图作废，勿把旧位置带入下一次 prepare。
        invalidateRestoreIntents();
        android.util.Log.w(TAG, "vip required: " + message);
        // GM-043：中心受限态与底部试看叠层不同时显示（避免双重提示）
        hideVipPreviewOverlay();
        // P2-11：受限态与加载/错误态同用全屏黑底
        if (loadingScrim != null) {
            loadingScrim.setVisibility(View.VISIBLE);
        }
        // fix-scrim-block-menu：同 showError——受限态菜单未开时收起顶/底栏保持纯黑
        // 观感（「去登录」按钮在 center_state，requestFocus 不受 z-order 影响）。
        syncStateOverlayBars();
        centerState.setVisibility(View.VISIBLE);
        playerProgress.setVisibility(View.GONE);
        if (tvPlayerLoading != null) {
            tvPlayerLoading.setVisibility(View.GONE);
        }
        stateText.setVisibility(View.VISIBLE);
        stateText.setText(message);
        retryButton.setVisibility(View.GONE);
        vipLoginButton.setVisibility(View.VISIBLE);
        vipLoginButton.requestFocus();
        // singleTop 复用时底栏可能残留上一视频的进度，重置避免误导
        if (tvTimeCurrent != null) {
            tvTimeCurrent.setText("--:--");
        }
        if (tvTimeTotal != null) {
            tvTimeTotal.setVisibility(View.GONE);
        }
        if (player != null) {
            player.pause();
        }
    }

    /**
     * GM-043：显示 VIP 试看叠层（官方 preview_tip2_context：底部 1184x160 渐变条 +
     * 「按【OK】键」+「开通超级大会员」胶囊按钮）。仅会员专享试看（is_preview=1）
     * 且试看流可播时调用；纯展示不抢焦点，OK 键由 handleOkKey 触发会员提示。
     */
    private void showVipPreviewOverlay() {
        if (vipPreviewOverlay == null) {
            return;
        }
        vipPreviewOverlay.setVisibility(View.VISIBLE);
        android.util.Log.i(TAG, "vip preview overlay shown: ep=" + epId);
    }

    /** GM-043：收起 VIP 试看叠层并复位试看态（换内容/受限提示/错误态调用）。 */
    private void hideVipPreviewOverlay() {
        vipPreviewActive = false;
        hidePreviewEndGuide();
        if (vipPreviewOverlay != null) {
            vipPreviewOverlay.setVisibility(View.GONE);
        }
    }

    /**
     * 试看结束（官方 MediaPlayController 语义：progressRunnable 判定 pos>=previewEndPosition
     * → 日志 "preview end complete" → pause() → 派发购买引导）。官方 UI 层
     * JumpHalfPayScreen 跳 /pay 半屏收银台；自研无会员半屏页 → 收起底部试看条、
     * 居中显示「试看结束」引导卡（OK=VIP 入口，BACK 关引导）。试看态保持
     * （vipPreviewActive 不复位：内容仍会员专享，回播试看段时底部提示条可恢复）。
     */
    private void onPreviewEnded() {
        android.util.Log.i(TAG, "preview end complete: ep=" + epId);
        if (player != null) {
            player.pause();
        }
        if (vipPreviewOverlay != null) {
            vipPreviewOverlay.setVisibility(View.GONE);
        }
        previewEndGuideShowing = true;
        if (previewEndOverlay != null) {
            previewEndOverlay.setVisibility(View.VISIBLE);
        }
        updatePlayStateIcon(); // 引导卡显示期间收起中央暂停图标，避免叠影
    }

    /** 收起试看结束引导卡（BACK/OK 进受限态/换内容/恢复播放时调用；幂等）。 */
    private void hidePreviewEndGuide() {
        previewEndGuideShowing = false;
        if (previewEndOverlay != null) {
            previewEndOverlay.setVisibility(View.GONE);
        }
        updatePlayStateIcon();
    }

    /**
     * 试看结束引导按 OK：跳转 VIP 开通入口——复用既有受限提示+「去登录」入口
     * （btn_vip_login → LoginActivity；登录成功返回后 onActivityResult 重建播放器
     * 重评 is_preview）。不自造支付流程。
     */
    private void openVipEntryFromPreviewEnd() {
        hidePreviewEndGuide();
        showVipRequired(getString(R.string.player_preview_end_vip_required));
    }

    // ---------------------------------------------------------------- DASH 选流

    // ---- 设备硬解能力集合（一次性懒加载，供选流过滤）----

    /**
     * 设备视频硬解能力位集合（懒加载、缓存到 {@link #hwVideoCapsCache}）。
     * 构建失败返回 {@link #HW_CAPS_UNKNOWN}，选流完全不过滤（保持旧行为）。
     */
    private int hwVideoCaps() {
        if (hwVideoCapsCache != HW_CAPS_UNKNOWN) {
            return hwVideoCapsCache;
        }
        int caps = scanHwVideoCaps();
        if (caps == 0) {
            // 一个视频硬解组件都没检出（如 redroid 只有 OMX.google.* 软解实现）：
            // 此时若按 caps=0 启用硬解过滤，会跳过全部候选轨（含 avc1）→ 所有 DASH
            // 不可播（best==null 但 hwFilter=true 的回归）。归一化为 UNKNOWN：
            // 选流完全不过滤，保持旧行为（ExoPlayer 照常软解，降档毫无收益）。
            android.util.Log.w(TAG, "no video hw decoder component detected;"
                    + " hw filter disabled (caps treated as unknown)");
            caps = HW_CAPS_UNKNOWN;
        }
        hwVideoCapsCache = caps;
        return caps;
    }

    /**
     * 遍历 {@link MediaCodecList} 收集设备视频硬解能力位。
     * API 29+：用 {@link MediaCodecInfo#isHardwareAccelerated()} 精确判定；
     * API 21–28 无该 API，按组件名兜底：以 OMX./c2. 开头且非
     * OMX.google./c2.android.（Google 软解实现）视为硬解组件。
     * 个别 ROM 的 MediaCodecList 可能抛 RuntimeException：不吞异常，
     * Log.w 记录后返回 UNKNOWN（降级为不过滤）。
     */
    private static int scanHwVideoCaps() {
        int caps = 0;
        try {
            MediaCodecList list = new MediaCodecList(MediaCodecList.REGULAR_CODECS);
            boolean exactHw = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q;
            for (MediaCodecInfo info : list.getCodecInfos()) {
                if (info.isEncoder()) {
                    continue; // 只关心解码器
                }
                boolean hw;
                if (exactHw) {
                    hw = info.isHardwareAccelerated(); // API 29+
                } else {
                    String name = info.getName();
                    hw = (name.startsWith("OMX.") || name.startsWith("c2."))
                            && !name.startsWith("OMX.google.")
                            && !name.startsWith("c2.android.");
                }
                if (!hw) {
                    continue;
                }
                for (String type : info.getSupportedTypes()) {
                    if ("video/avc".equals(type)) {
                        caps |= HW_CAP_AVC;
                    } else if ("video/hevc".equals(type)) {
                        caps |= HW_CAP_HEVC;
                    } else if ("video/av01".equals(type)) {
                        caps |= HW_CAP_AV01;
                    }
                }
            }
            android.util.Log.i(TAG, "hw caps scanned: " + hwCapsDesc(caps)
                    + " (exactHw=" + exactHw + ")");
        } catch (RuntimeException e) {
            android.util.Log.w(TAG, "MediaCodecList scan failed, hw filter disabled", e);
            return HW_CAPS_UNKNOWN;
        }
        return caps;
    }

    /** 日志用：能力位描述，如 "avc=1,hevc=0,av01=0"；UNKNOWN 时为 "unknown"。 */
    private static String hwCapsDesc(int caps) {
        if (caps == HW_CAPS_UNKNOWN) {
            return "unknown";
        }
        return "avc=" + ((caps & HW_CAP_AVC) != 0 ? 1 : 0)
                + ",hevc=" + ((caps & HW_CAP_HEVC) != 0 ? 1 : 0)
                + ",av01=" + ((caps & HW_CAP_AV01) != 0 ? 1 : 0);
    }

    /**
     * 设备视频软解能力位集合（懒加载、缓存到 {@link #swVideoCapsCache}）。
     * 用途：fix-4003 软解兜底提示的实证前提——只有平台确实存在该编码族软解
     * 组件时，「已切换软解播放」文案才与实现相符（reviewer 门禁项：禁止文案
     * 撒谎）。扫描失败返回 {@link #HW_CAPS_UNKNOWN}，调用方按无实证处理。
     */
    private int swVideoCaps() {
        if (swVideoCapsCache != HW_CAPS_UNKNOWN) {
            return swVideoCapsCache;
        }
        int caps = scanSwVideoCaps();
        swVideoCapsCache = caps;
        return caps;
    }

    /**
     * 遍历 {@link MediaCodecList} 收集设备视频软解能力位，与
     * {@link #scanHwVideoCaps} 对称：API 29+ 用 {@code !isHardwareAccelerated()}
     * 判定；API 21–28 按组件名兜底（OMX.google./c2.android. 前缀为 Google 软解
     * 实现）。扫描成功但 0 位是有效结论（无软解组件），不归一化为 UNKNOWN；
     * 个别 ROM 的 MediaCodecList 可能抛 RuntimeException：不吞异常，Log.w 记录
     * 后返回 UNKNOWN（调用方按无实证处理，软解提示不成立）。
     */
    private static int scanSwVideoCaps() {
        int caps = 0;
        try {
            MediaCodecList list = new MediaCodecList(MediaCodecList.REGULAR_CODECS);
            boolean exactHw = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q;
            for (MediaCodecInfo info : list.getCodecInfos()) {
                if (info.isEncoder()) {
                    continue; // 只关心解码器
                }
                boolean sw;
                if (exactHw) {
                    sw = !info.isHardwareAccelerated(); // API 29+
                } else {
                    String name = info.getName();
                    sw = name.startsWith("OMX.google.") || name.startsWith("c2.android.");
                }
                if (!sw) {
                    continue;
                }
                for (String type : info.getSupportedTypes()) {
                    if ("video/avc".equals(type)) {
                        caps |= HW_CAP_AVC;
                    } else if ("video/hevc".equals(type)) {
                        caps |= HW_CAP_HEVC;
                    } else if ("video/av01".equals(type)) {
                        caps |= HW_CAP_AV01;
                    }
                }
            }
            android.util.Log.i(TAG, "sw caps scanned: " + hwCapsDesc(caps)
                    + " (exactHw=" + exactHw + ")");
        } catch (RuntimeException e) {
            android.util.Log.w(TAG, "MediaCodecList scan failed, sw caps unknown", e);
            return HW_CAPS_UNKNOWN;
        }
        return caps;
    }

    /** 该编码族是否有平台软解组件实证（能力位 0 / 扫描 UNKNOWN 均返回 false）。 */
    private static boolean hasSoftwareDecoderBit(int capBit, int swCaps) {
        return capBit != 0 && swCaps != HW_CAPS_UNKNOWN && (swCaps & capBit) != 0;
    }

    /**
     * rejected 分支语义常量：prepareDash 的 rejected 胶囊文案与
     * {@link #rejectedPickReason} 返回值一一对应。
     */
    /** 原因不可断言（编码族无法识别 / 能力 UNKNOWN 且无黑名单实证 / 无软解实证等）→ 中性文案。 */
    static final int REJECTED_REASON_UNKNOWN = 0;
    /**
     * 设备无该族硬解、平台实证存在该族软解组件、且该族未入黑名单（未入=该族尚未
     * 运行时失败过）→ 「已切换软解播放」文案成立。
     */
    static final int REJECTED_REASON_SW_DECODING = 1;
    /** 设备能力声明有该族硬解且该族运行时实证不稳定（黑名单）→ 「硬解此前播放异常」成立。 */
    static final int REJECTED_REASON_HW_UNSTABLE = 2;
    /**
     * 该族运行时实证失败过（黑名单）但无法断言硬解归因——设备能力声明无该族硬解
     * （此前失败发生在软解侧）或能力 UNKNOWN（归因未知）：只能说「此前播放异常」，
     * 不得说「硬解异常」，也不得说「已切换软解」（该族运行时已失败过，重 prepare
     * 同族是无效循环）。
     */
    static final int REJECTED_REASON_RUNTIME_FAILED = 3;

    /**
     * rejected 分支语义判定（纯函数，供 PlayerRejectedReasonTest 单测）。
     * rejected=true 只说明「候选轨全被过滤」，成因有三类，胶囊文案必须与
     * 实际行为一致（reviewer 门禁项：禁止文案撒谎）。旧实现对一切 rejected
     * 都宣称「设备不支持该编码硬解，已使用软解播放」，两处不成立：
     * ① 无该族软解组件实证时也宣称软解；
     * ② fix-4003 黑名单过滤（unstableCodecBits）加入后，rejected 还
     *    可能因「硬解存在但该族运行时实证不稳定」——此时 media3 仍会选同族
     *    硬解，「不支持/软解」均不成立。判定规则：
     * <ul>
     *   <li>运行时实证优先（与 {@link #downgradeReason} 同判定序，先于能力
     *       UNKNOWN 守卫——hwFilter=false 时黑名单过滤依然生效且是唯一起因）：
     *       该族已入黑名单只证明该族运行时真实失败过（硬解或软解侧），不证明
     *       尝试过其硬解——HW_UNSTABLE 文案含「硬解」断言，仅当设备能力声明
     *       有该族硬解时成立；否则（无硬解声明/能力 UNKNOWN）落
     *       RUNTIME_FAILED（只说「此前播放异常」）；</li>
     *   <li>未入黑名单且能力 UNKNOWN：静态能力不可断言、亦无运行时实证 →
     *       UNKNOWN；</li>
     *   <li>无该族硬解且平台实证存在该族软解组件（MediaCodecList 扫描，见
     *       {@link #scanSwVideoCaps}）→ SW_DECODING（media3
     *       maybeInitCodecWithFallback 逐个回退到软解组件，真实走软解）；</li>
     *   <li>其余（编码族无法识别 / 无硬解且无软解实证）→ UNKNOWN。</li>
     * </ul>
     */
    static int rejectedPickReason(int capBit, int hwCaps, int swCaps, int unstableBits) {
        if (capBit == 0) {
            return REJECTED_REASON_UNKNOWN;
        }
        if ((unstableBits & capBit) != 0) {
            // 运行时实证优先于能力 UNKNOWN 守卫（与 downgradeReason 同判定序）：
            // 入黑名单=该族运行时真实失败过，无论能力集是否可知都成立。HW_UNSTABLE
            // 文案含「硬解」断言，仅当设备能力声明有该族硬解时成立；HW_CAPS_UNKNOWN
            // (-1) 按位与全命中，isHwSupported 必须先过 UNKNOWN 守卫。
            return hwCaps != HW_CAPS_UNKNOWN && isHwSupported(capBit, hwCaps)
                    ? REJECTED_REASON_HW_UNSTABLE
                    : REJECTED_REASON_RUNTIME_FAILED;
        }
        if (hwCaps == HW_CAPS_UNKNOWN) {
            return REJECTED_REASON_UNKNOWN;
        }
        if (!isHwSupported(capBit, hwCaps) && hasSoftwareDecoderBit(capBit, swCaps)) {
            return REJECTED_REASON_SW_DECODING;
        }
        return REJECTED_REASON_UNKNOWN;
    }

    /**
     * downgraded 分支语义常量：prepareDash 的 downgraded 胶囊文案与
     * {@link #downgradeReason} 返回值一一对应。
     */
    /** 原因不可断言（编码族无法识别 / 能力 UNKNOWN 且无黑名单实证）→ 中性文案。 */
    static final int DOWNGRADE_REASON_UNKNOWN = 0;
    /** 设备静态能力声明无该族硬解且无运行时黑名单实证 → 「不支持硬解」文案成立。 */
    static final int DOWNGRADE_REASON_NO_HW = 1;
    /** 该族运行时实证不稳定（黑名单）→ 说「播放异常」，不得说「不支持」。 */
    static final int DOWNGRADE_REASON_HW_UNSTABLE = 2;

    /**
     * downgraded 分支语义判定（纯函数，供 PlayerDowngradeReasonTest 单测；与
     * {@link #rejectedPickReason} 对称）。downgraded=true 只说明「原最优轨
     * （pickDashVideo 的 legacyBest）被过滤、best.id 更低」，成因判定规则：
     * <ul>
     *   <li>运行时实证优先：该族已入黑名单说明该族运行时真实失败过（硬解或软解
     *       侧——入黑名单不证明尝试过其硬解）→ HW_UNSTABLE。本分支文案「该编码
     *       清晰度播放异常」不断言硬/软解归因，两种情形均成立；说「设备不支持
     *       该编码硬解」才撒谎——硬解可能存在，只是此前运行时翻车。黑名单过滤
     *       在 hwFilter=false（能力 UNKNOWN）时依然生效且是唯一起因，故先于
     *       UNKNOWN 守卫（{@link #rejectedPickReason} 同判定序；其 HW_UNSTABLE
     *       文案含「硬解」断言，能力 UNKNOWN/无硬解声明时落 RUNTIME_FAILED）；</li>
     *   <li>能力集明确且无该族硬解位 → NO_HW（「不支持硬解」才成立）；</li>
     *   <li>其余（编码族无法识别 capBit=0 / 能力 UNKNOWN 且无黑名单实证 /
     *       硬解存在且稳定[理论不可达]）→ UNKNOWN。</li>
     * </ul>
     * 与 rejectedPickReason 不同：本分支文案不断言软解，无需 swCaps 入参。
     */
    static int downgradeReason(int capBit, int hwCaps, int unstableBits) {
        if (capBit == 0) {
            return DOWNGRADE_REASON_UNKNOWN;
        }
        if ((unstableBits & capBit) != 0) {
            return DOWNGRADE_REASON_HW_UNSTABLE;
        }
        if (hwCaps != HW_CAPS_UNKNOWN && !isHwSupported(capBit, hwCaps)) {
            return DOWNGRADE_REASON_NO_HW;
        }
        return DOWNGRADE_REASON_UNKNOWN;
    }

    /**
     * codec 字符串 → 硬解能力位；无法识别返回 0。
     * B 站 DASH 视频轨编码仅 avc1/hvc1/hev1/av01 四类，覆盖完整。
     */
    private static int capBitOfCodec(@Nullable String codecs) {
        if (codecs != null) {
            if (codecs.startsWith("avc1")) {
                return HW_CAP_AVC;
            }
            if (codecs.startsWith("hvc1") || codecs.startsWith("hev1")) {
                return HW_CAP_HEVC;
            }
            if (codecs.startsWith("av01")) {
                return HW_CAP_AV01;
            }
        }
        return 0;
    }

    /** DASH 视频轨 → 硬解能力位：codecs 字符串优先，codecid 兜底（7/12/13/16）。 */
    private static int capBitOfVideo(Models.DashVideo v) {
        int bit = capBitOfCodec(v.codecs);
        if (bit != 0) {
            return bit;
        }
        switch (v.codecid) {
            case 7:
                return HW_CAP_AVC;
            case 12: // HEVC
            case 13:
                return HW_CAP_HEVC;
            case 16:
                return HW_CAP_AV01;
            default:
                return 0;
        }
    }

    /** 该能力位的轨/格式设备是否可硬解（能力位 0=无法识别 → 不可硬解）。 */
    private static boolean isHwSupported(int capBit, int caps) {
        return capBit != 0 && (caps & capBit) != 0;
    }

    /** 日志用：某 codec 字符串在设备上的硬解判定：yes/no/unknown/n-a。 */
    private static String hwFlagOfCodec(@Nullable String codecs, int caps) {
        if (caps == HW_CAPS_UNKNOWN) {
            return "unknown";
        }
        int bit = capBitOfCodec(codecs);
        if (bit == 0) {
            return "n/a";
        }
        return (caps & bit) != 0 ? "yes" : "no";
    }

    /**
     * 日志用：DASH 视频轨 id → 分辨率标签。补 116=1080P 高帧率档——
     * {@link Prefs#qualityLabel} 未覆盖该档会兜底成 "720P"（误导对照日志）。
     * 真实分辨率以起播后 hw-check 日志的 width x height 为准。
     */
    private static String dashTrackResLabel(int qn) {
        return qn == 116 ? "1080P60" : Prefs.qualityLabel(qn);
    }

    /**
     * 起播后一次性打印 ExoPlayer 实际解析出的视频格式（约 2s 后），
     * 供 TV 侧一次 logcat 定性硬解是否生效：
     * codecs 为设备可硬解编码且 hwSupported=yes 即硬解路径在用。
     * 切档/重播时旧回调经代际计数作废。
     */
    private void scheduleSelectedFormatLog() {
        if (pendingFormatLog != null) {
            handler.removeCallbacks(pendingFormatLog);
        }
        final long gen = ++formatLogGen;
        pendingFormatLog = new Runnable() {
            @Override
            public void run() {
                pendingFormatLog = null;
                if (gen != formatLogGen || player == null) {
                    return; // 已被新的起播/切档取代
                }
                Format fmt = player.getVideoFormat();
                if (fmt == null) {
                    android.util.Log.i(TAG, "hw-check: video format not resolved yet");
                    return;
                }
                android.util.Log.i(TAG, "hw-check video format: codecs=" + fmt.codecs
                        + " bitrate=" + fmt.bitrate
                        + " " + fmt.width + "x" + fmt.height
                        + " hwSupported=" + hwFlagOfCodec(fmt.codecs, hwVideoCapsCache));
            }
        };
        handler.postDelayed(pendingFormatLog, 2_000L);
    }

    /**
     * DASH 合并播放：视频轨 + 音频轨 → MergingMediaSource。
     * 选流规则：视频取不高于请求清晰度的最高档；同档 codec 优选见
     * {@link #betterVideo}（impl-4k-codec-rank：1080P+ 档 HEVC>AV1>AVC，
     * 低档 AVC 优先）；音频取码率最高。
     *
     * @param pick 调用方 {@link #pickDashVideo} 的结果（只选流一次、复用同一结果，
     *             不再重复调用 pickDashVideo——交错请求下两次选流可能不一致）。
     */
    private void prepareDash(Models.PlayurlData data, DashPickResult pick) {
        if (player == null || dataSourceFactory == null || data == null) {
            invalidateRestoreIntents(); // early-return：无 prepare 可消费，防意图悬挂残留
            return;
        }
        lastPrepareWasDash = true; // fix-4003：降级动作分支依据（DASH vs durl 源）
        Models.DashVideo v = pick != null ? pick.video : null;
        lastPickedVideoCapBit = v != null ? capBitOfVideo(v) : 0; // fix-4003 失败编码族兜底
        Models.DashAudio a = pickDashAudio(data.dash);
        if (v == null || a == null) {
            // 理论上调用前已检查，双保险：回退 durl。DASH 选流失败属于本次
            // （线路）重取失败：意图作废，durl 回退从头播，不带旧位置。
            invalidateRestoreIntents();
            if (epId <= 0 && currentCid > 0) {
                fallbackToDurl(currentCid, "DASH 选流失败");
            } else {
                showError("DASH 流解析失败");
            }
            return;
        }
        // 线路（官方 o()/p()）：当前清晰度视频轨候选 = [base_url] + backup_url，
        // 按持久化 line_index 选址（0 主、i backup[i-1]）；fallback = 另一条线
        // （非 null——旧实现忽略 backup_url）。app 每次 prepareDash 均持最新
        // PlayurlData，故与官方“已解析选址不重取”行为等价（重取发生在
        // handleLineChanged 的 restartPlayback，不在此）。
        java.util.List<String> lineCandidates = dashVideoLineCandidates(v);
        // currentLineCount 取视频轨候选数（官方 g() 以当前清晰度 DashMediaIndex
        // 的 backup_url 计数，面板/入口门控以视频轨为准）；音频只跟随同一
        // dashLine 选址、越界回退主址，不反向扩大线路数（否则面板会显示
        // 无对应视频线的假线路）。
        currentLineCount = lineCandidates.size();
        refreshLineEntryVisibility();
        // 与直播/切换同口径 wrap（官方 m() %size），不 clamp：持久化 4、候选 3
        // 时落 1 而非 2，与 handleLineChanged 切换结果一致。
        int dashLine = LivePlayInfo.wrapLineIndex(
                PlayerSettingsPanel.getLineIndex(this), lineCandidates.size());
        if (dashLine < 0) {
            dashLine = 0;
        }
        if (dashLine != PlayerSettingsPanel.getLineIndex(this)) {
            PlayerSettingsPanel.setLineIndex(this, dashLine);
        }
        String selectedVideoUrl = lineUrlAt(lineCandidates, dashLine);
        if (selectedVideoUrl == null) {
            selectedVideoUrl = v.base_url;
        }
        // 音频轨按同一 dashLine 选址（[base_url]+backup_url 去重；越界回退
        // base_url）——切线路时音频不再留在失效的旧 CDN（reviewer-11 #3）。
        String selectedAudioUrl = selectDashAudioUrl(a, dashLine);
        stallTicks = 0;
        bufferingTicks = 0;
        lastPosition = -1;
        currentUrl = selectedVideoUrl;
        fallbackUrl = fallbackForLine(lineCandidates, selectedVideoUrl);
        boolean downgraded = pick != null && pick.downgraded;
        boolean rejected = pick != null && pick.rejected;
        boolean sourceCapped = pick != null && pick.sourceCapped;
        // 实际生效档（audit-quality-silent 方案 A/缺陷2路径②）：DASH 以实际被
        // prepare 的选中轨 id 为准——硬解降档时 data.quality 仍是服务端高档位值，
        // 旧口径标签会高于真实解码档；v.id 无效时回退 data.quality，再回退请求档。
        int actual = v.id > 0 ? v.id : (data.quality > 0 ? data.quality : requestedQn);
        // impl-4k-codec-rank 日志：补所选轨的位率/分辨率/编码排序结论与硬解判定，
        // 真机 4K 对照时可直接定性「选了哪条轨、为什么是它」（与起播 2s 后的
        // hw-check 日志——真实解析格式的 codecs/width x height——互为印证）。
        // 与实际选流策略一致：rejected（选中 legacyBest 软解回退轨，AVC-first）或
        // caps=UNKNOWN（未过硬解过滤，AVC-first 旧行为）时均非 hevc-first。
        boolean hevcFirstRank = !rejected && hwVideoCaps() != HW_CAPS_UNKNOWN
                && v.id >= Prefs.QN_1080P;
        android.util.Log.i(TAG, "prepare DASH requestedQn=" + requestedQn
                + " actual=" + data.quality + " video(id=" + v.id + ",codecid=" + v.codecid
                + ",codecs=" + v.codecs + ",bitrate=" + v.bandwidth
                + ",res=" + dashTrackResLabel(v.id)
                + ",codecRank=" + (hevcFirstRank ? "hevc>av1>avc" : "avc-first")
                + ",hwDecodable=" + hwFlagOfCodec(v.codecs, hwVideoCapsCache) + ")"
                + " audio(id=" + a.id + ",codecs=" + a.codecs + ")"
                + " hwCaps=" + hwCapsDesc(hwVideoCapsCache)
                + " hwDowngrade=" + downgraded + " hwSoftwareFallback=" + rejected);
        if (rejected) {
            // 候选 DASH 轨全被过滤：照常播放 legacyBest（不回退 durl——设备本无
            // 硬解时降档毫无收益）。胶囊文案必须与实际行为一致（reviewer 门禁
            // 项：禁止文案撒谎）：rejected 成因分别断言——无该族硬解且平台实证
            // 存在该族软解组件、且该族未入黑名单 → 才说软解；硬解存在但该族
            // 运行时实证不稳定（黑名单）→ 说「硬解此前播放异常」；该族运行时
            // 已失败但硬解归因不成立（无硬解声明/能力 UNKNOWN）→ 只说「此前
            // 播放异常」；原因不可断言 → 中性告知。判定为纯函数
            // （rejectedPickReason，可单测），文案走 strings_player.xml 资源。
            int rejectedReason = rejectedPickReason(capBitOfVideo(v), hwVideoCaps(),
                    swVideoCaps(), decoderFallbackSession.unstableCodecBits);
            if (rejectedReason == REJECTED_REASON_SW_DECODING) {
                showCenterHint(getString(R.string.player_rejected_sw_decoding_hint));
            } else if (rejectedReason == REJECTED_REASON_HW_UNSTABLE) {
                showCenterHint(getString(R.string.player_rejected_hw_unstable_hint));
            } else if (rejectedReason == REJECTED_REASON_RUNTIME_FAILED) {
                showCenterHint(getString(R.string.player_rejected_runtime_failed_hint));
            } else {
                showCenterHint(getString(R.string.player_rejected_unknown_hint));
            }
        } else if (downgraded) {
            // 原最优轨被 pickDashVideo 过滤降档：选中轨 v 是「降档后」一侧，其
            // 能力位不能代表成因；成因依据 = pick 结果携带的原最优轨能力位
            // （downgradedFromCapBit）。胶囊文案必须与实际成因一致（reviewer
            // 门禁项：禁止文案撒谎）：运行时黑名单过滤（该族此前播放异常——
            // 硬解或软解侧）→ 说「播放异常」；设备确无该族硬解 → 才说「不支持硬解」；
            // 原因不可断言 → 中性告知。判定为纯函数（downgradeReason，与
            // rejectedPickReason 对称，可单测），文案走 strings_player.xml 资源。
            int downgradeReasonCode = downgradeReason(pick.downgradedFromCapBit,
                    hwVideoCaps(), decoderFallbackSession.unstableCodecBits);
            if (downgradeReasonCode == DOWNGRADE_REASON_HW_UNSTABLE) {
                showCenterHint(getString(R.string.player_downgraded_hw_unstable_hint));
            } else if (downgradeReasonCode == DOWNGRADE_REASON_NO_HW) {
                showCenterHint(getString(R.string.player_downgraded_no_hw_hint));
            } else {
                showCenterHint(getString(R.string.player_downgraded_unknown_hint));
            }
        } else if (sourceCapped || actual < requestedQn) {
            // audit-quality-silent 方案 A：源封顶钳回——请求档超出片源最高档时服务端
            // 静默钳回（DASH 只给 ≤封顶档 轨、quality=封顶档），此前全程无提示、
            // 标签停在请求值（「选了不生效」）。此处给出明确反馈；硬解降档/软解回退
            // 分支成因更具体，优先于本分支（else-if 互斥）。
            // Prefs 不回写——用户对请求档的偏好保留，对支持该档的下一个视频照常生效。
            showCenterHintCritical(qualitySourceCappedHint(actual));
        }
        ProgressiveMediaSource videoSource =
                new ProgressiveMediaSource.Factory(dataSourceFactory)
                        .createMediaSource(MediaItem.fromUri(selectedVideoUrl));
        ProgressiveMediaSource audioSource =
                new ProgressiveMediaSource.Factory(dataSourceFactory)
                        .createMediaSource(MediaItem.fromUri(selectedAudioUrl));
        player.setMediaSource(new MergingMediaSource(videoSource, audioSource));
        player.prepare();
        // fix-resume-armed：真实源 prepare 已下发——续播点自此才允许被消费（预览期的
        // seek 会被 setMediaSource 静默丢弃，见 applyResumeSeekIfNeeded 注释）。
        resumeSeekArmed = true;
        // fix-stall-respect-pause：与 prepareSource 同语义——DASH/PGC 停滞重取路径
        // 落在本方法，用户手动暂停后同样不得自动续播；未暂停则照旧起播（自愈不变）。
        if (userPaused) {
            player.setPlayWhenReady(false);
            android.util.Log.i(TAG, "prepareDash: user paused, keeping paused after "
                    + "source (re)load");
        } else {
            player.setPlayWhenReady(true);
        }
        // 同内容重 prepare 保进度（线路切换 / 停滞自愈 / 解码降级 / 手动切档）：
        // 统一单次消费（时长未知待 READY 兜底），意图已被失效时无操作。
        boolean clipHasRestoreIntent = hasPendingRestoreIntent();
        consumeRestoreSeekAfterPrepare();
        // 907：OP start==0 初位置仅在无恢复意图时应用（否则依赖 tick 兜底）
        applyClipInitialPosition(clipHasRestoreIntent);
        scheduleSelectedFormatLog(); // 一次性打印实际解析格式，TV 侧定性硬解
        actualQualityQn = actual; // 会话级回写实际生效档（面板 ✓ / 底栏标签经 displayQuality() 读取）
        hideState();
        // P2-6：DASH 路径起播后同样拉取 VOD 在线人数
        scheduleVodOnlineFetch();
    }

    /**
     * pickDashVideo 的返回值：选中轨 + 硬解过滤副作用。
     * 取代旧跨实例字段 lastPickHwDowngraded/lastPickHwRejected——多次 playurl 请求
     * 交错时实例字段会被后发请求覆写，先发的回调读到错误状态（状态串味）；
     * 返回值对象随调用链传递，天然按请求隔离。
     */
    private static final class DashPickResult {
        /** 选中视频轨（含软解回退轨）；null = 无任何候选轨，调用方回退 durl。 */
        @Nullable
        final Models.DashVideo video;
        /**
         * true = 原最优轨被过滤、降到更低档——成因可能是设备无该族硬解，
         * 也可能是运行时黑名单过滤（该族此前播放异常，硬解/软解侧）；供 prepareDash
         * 胶囊提示（成因判定所需能力位见 {@link #downgradedFromCapBit}）。
         */
        final boolean downgraded;
        /** true = 候选轨全都不可硬解：video 为 legacyBest 软解轨，调用方照常播放并提示。 */
        final boolean rejected;
        /**
         * true = 源封顶导致回落（audit-quality-silent 方案 A）：选中轨低于请求档且
         * 非硬解降档/软解回退——服务端 playurl 对超源档请求静默钳回（DASH 只给
         * ≤封顶档 轨）的唯一信号。供 prepareDash 弹「该视频最高支持 X」提示；
         * durl 路径无 pick，由回调直接比较 actual<requestedQn。
         */
        final boolean sourceCapped;

        /**
         * downgraded=true 时被过滤的原最优轨（pickDashVideo 的 legacyBest）
         * 硬解能力位（capBitOfVideo 口径；0=非降档）。prepareDash 的
         * downgradeReason 据此判定降档成因——选中轨 video 是降档后一侧，
         * 其能力位不能代表成因。
         */
        final int downgradedFromCapBit;

        DashPickResult(@Nullable Models.DashVideo video, boolean downgraded,
                       boolean rejected, boolean sourceCapped,
                       int downgradedFromCapBit) {
            this.video = video;
            this.downgraded = downgraded;
            this.rejected = rejected;
            this.sourceCapped = sourceCapped;
            this.downgradedFromCapBit = downgradedFromCapBit;
        }
    }

    /**
     * 选视频轨：不高于请求清晰度的最高档；同档 codec 优选见 {@link #betterVideo}
     * （impl-4k-codec-rank：1080P+ 档 HEVC>AV1>AVC，低档保持 AVC 优先），再比码率。
     * 设备硬解过滤（能力集合构建失败、或一个硬解组件都没检出 → 完全不过滤=旧行为，
     * caps=0 已在 {@link #hwVideoCaps()} 归一化为 UNKNOWN）：
     * 仅当 caps != 0 时跳过设备不可硬解的轨（高清晰度档常见仅 hevc/av01），
     * 改选设备可硬解的最高档；若候选轨全都不可硬解，返回 legacyBest（可软解）
     * 并置 rejected=true——调用方照常软解播放 + 提示，不让视频变成不可播
     * （设备本无硬解时降档 durl 毫无收益）；只有无任何候选轨才返回 video=null，
     * 由调用方回退 durl。
     */
    private DashPickResult pickDashVideo(@Nullable Models.Dash dash) {
        if (dash == null || dash.video == null || dash.video.isEmpty()) {
            return new DashPickResult(null, false, false, false, 0);
        }
        int caps = hwVideoCaps();
        boolean hwFilter = caps != HW_CAPS_UNKNOWN; // caps=0 已归一化为 UNKNOWN → 不过滤
        Models.DashVideo best = null;       // 设备可硬解的最优轨
        Models.DashVideo legacyBest = null; // 不过滤时的最优轨（判定降档/软解回退基准）
        for (Models.DashVideo v : dash.video) {
            if (v == null || TextUtils.isEmpty(v.base_url)) {
                continue;
            }
            if (v.id > requestedQn) {
                continue; // 不超请求清晰度
            }
            // legacyBest（未过滤基准）保持 AVC 优先：其唯一消费点是 rejected 场景的
            // 软解回退轨——软解兼容/开销以 AVC 最低，新编码排序不适用（降档/源封顶
            // 判定只比 id，不受 codec 排序影响）。
            if (legacyBest == null || betterVideo(v, legacyBest, false)) {
                legacyBest = v;
            }
            if (hwFilter && !isHwSupported(capBitOfVideo(v), caps)) {
                continue; // 设备无硬解能力：跳过（仅 caps != 0 时才会走到这里）
            }
            // fix-4003：运行时实证不可靠的编码族（该族运行时翻车过，硬解/软解侧）
            // 同样跳过——与静态能力过滤互补；legacyBest（软解兜底基准）不受此过滤，
            // 保留最后手段。
            if (decoderFallbackSession.isUnstable(capBitOfVideo(v))) {
                continue;
            }
            // hevc-first 仅在设备有硬解能力集（hwFilter=true）时启用；UNKNOWN 路径
            // （hwFilter=false）候选轨未经硬解过滤，保持 AVC-first 旧行为，不把无硬解
            // 保证的 HEVC/AV1 选进 best。hwFilter=true 时 best 循环内的轨已全部通过
            // 硬解过滤（不可硬解者上方 continue），同档排序只在「可硬解」轨之间生效
            // ——1080P+ 档 HEVC>AV1>AVC。
            if (best == null || betterVideo(v, best, hwFilter && v.id >= Prefs.QN_1080P)) {
                best = v;
            }
        }
        if (best == null) {
            if (legacyBest != null) {
                // hwFilter 必为 true（hwFilter=false 时候选轨同时进 best/legacyBest，
                // best==null 则 legacyBest 必为 null）：有候选轨但全都不可硬解。
                // 返回 legacyBest 软解播放 + rejected=true 供提示，不让视频不可播。
                android.util.Log.w(TAG, "DASH hw filter: no hardware-decodable video track,"
                        + " play via software decode; requestedQn=" + requestedQn
                        + " caps=" + hwCapsDesc(caps));
                return new DashPickResult(legacyBest, false, true, false, 0);
            }
            return new DashPickResult(null, false, false, false, 0);
        }
        // 原最优轨被过滤（设备无该族硬解 / 运行时黑名单实证不稳定）、降到更低档
        // （best ⊆ 候选，legacyBest 为候选最优，best.id 更小即真实降档；同档
        // codec 替换不提示）
        boolean downgraded = legacyBest != null && best.id < legacyBest.id;
        // 源封顶判定（audit-quality-silent 方案 A）：选中轨低于请求档且非硬解降档
        // ——legacyBest 同为封顶档（无请求档轨）即纯源封顶；rejected 分支不置位
        // （其成因提示更具体，源封顶信息由 actual 标签体现）。
        boolean sourceCapped = best.id < requestedQn && !downgraded;
        return new DashPickResult(best, downgraded, false, sourceCapped,
                downgraded ? capBitOfVideo(legacyBest) : 0);
    }

    /**
     * 比较同一候选集内的两个视频轨：先比质量档（id 恒优先），同档比 codec 优选，
     * 最后比码率。
     *
     * @param hevcFirstCodecRank 同档 codec 优选（仅 id 相等时参与比较）：
     *        <ul>
     *          <li>true = HEVC(hvc1/hev1) > AV1(av01) > AVC(avc1)——1080P+ 档
     *              （impl-4k-codec-rank：高档 AVC 硬解吞吐吃紧，TCL 55T7G 4K AVC
     *              实测帧到屏节拍抖动；官方客户端 4K 走 HEVC/AV1。本比较的 best
     *              候选已全部过硬解过滤，排序只在可硬解轨间生效，不会把不可硬解
     *              轨选进 best）；</li>
     *          <li>false = AVC 优先（旧行为）——低档与 legacyBest 未过滤基准：
     *              低档兼容代价最小；legacyBest 的消费点是 rejected 软解回退轨，
     *              软解兼容/开销以 AVC 最低。</li>
     *        </ul>
     */
    private static boolean betterVideo(Models.DashVideo a, Models.DashVideo b,
                                       boolean hevcFirstCodecRank) {
        if (a.id != b.id) {
            return a.id > b.id; // 质量档恒优先
        }
        if (hevcFirstCodecRank) {
            int rankA = highTierCodecRank(a);
            int rankB = highTierCodecRank(b);
            if (rankA != rankB) {
                return rankA < rankB; // 秩小者优先：HEVC > AV1 > AVC > 未知
            }
        } else {
            // 同清晰度优先 H.264/avc1：TV/低端设备硬解兼容最好（hvc1/av01 部分不支持）
            boolean aAvc = isAvc1(a);
            boolean bAvc = isAvc1(b);
            if (aAvc != bAvc) {
                return aAvc;
            }
        }
        return a.bandwidth >= b.bandwidth;
    }

    /**
     * impl-4k-codec-rank：1080P+ 档同层 codec 优先级秩（小=优先）：
     * HEVC=0 > AV1=1 > AVC=2 > 未知编码=3。判定口径与 {@link #capBitOfVideo}
     * 一致（codecs 字符串优先、codecid 兜底 7/12/13/16），保证排序结论与硬解
     * 过滤口径不矛盾。
     */
    private static int highTierCodecRank(Models.DashVideo v) {
        String codecs = v.codecs;
        if (codecs != null) {
            if (codecs.startsWith("hvc1") || codecs.startsWith("hev1")) {
                return 0; // HEVC
            }
            if (codecs.startsWith("av01")) {
                return 1; // AV1
            }
            if (codecs.startsWith("avc1")) {
                return 2; // AVC
            }
        }
        switch (v.codecid) {
            case 12: // HEVC
            case 13:
                return 0;
            case 16: // AV1
                return 1;
            case 7: // AVC
                return 2;
            default:
                return 3;
        }
    }

    private static boolean isAvc1(Models.DashVideo v) {
        return (v.codecs != null && v.codecs.startsWith("avc1")) || v.codecid == 7;
    }

    /** 选音频轨：码率最高者（30280 > 30232 > 30216）。 */
    @Nullable
    private static Models.DashAudio pickDashAudio(@Nullable Models.Dash dash) {
        if (dash == null || dash.audio == null || dash.audio.isEmpty()) {
            return null;
        }
        Models.DashAudio best = null;
        for (Models.DashAudio a : dash.audio) {
            if (a == null || TextUtils.isEmpty(a.base_url)) {
                continue;
            }
            if (best == null || a.bandwidth > best.bandwidth) {
                best = a;
            }
        }
        return best;
    }

    @Nullable
    private static String firstPlayableUrl(Models.PlayurlData data) {
        if (data == null || data.durl == null || data.durl.isEmpty()) {
            return null;
        }
        Models.Durl d = data.durl.get(0);
        if (d != null && !TextUtils.isEmpty(d.url)) {
            return d.url;
        }
        if (d != null && d.backup_url != null && !d.backup_url.isEmpty()
                && !TextUtils.isEmpty(d.backup_url.get(0))) {
            return d.backup_url.get(0);
        }
        return null;
    }

    /**
     * VOD 线路候选构造（纯逻辑，单测覆盖）：[主址] + backup_url，空串过滤、
     * 按 URL 去重保序（官方 p() 语义：0=reset 主址、i=backup[i-1]；官方对空/
     * 越界返回 null 不播，此处构造阶段先去重/过滤使下标与候选一一对应）。
     */
    static java.util.List<String> buildLineCandidates(@Nullable String primary,
                                                      @Nullable java.util.List<String> backups) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (primary != null && !primary.isEmpty()) {
            out.add(primary);
        }
        if (backups != null) {
            for (String u : backups) {
                if (u != null && !u.isEmpty() && !out.contains(u)) {
                    out.add(u);
                }
            }
        }
        return out;
    }

    static java.util.List<String> durlLineCandidates(@Nullable Models.PlayurlData data) {
        if (data == null || data.durl == null || data.durl.isEmpty()) {
            return new java.util.ArrayList<>();
        }
        Models.Durl d = data.durl.get(0);
        return d == null ? new java.util.ArrayList<String>()
                : buildLineCandidates(d.url, d.backup_url);
    }

    static java.util.List<String> dashVideoLineCandidates(@Nullable Models.DashVideo v) {
        return v == null ? new java.util.ArrayList<String>()
                : buildLineCandidates(v.base_url, v.backup_url);
    }

    /** DASH 音频轨线路候选（与视频轨同构：[base_url] + backup_url 去重保序）。 */
    static java.util.List<String> dashAudioLineCandidates(@Nullable Models.DashAudio a) {
        return a == null ? new java.util.ArrayList<String>()
                : buildLineCandidates(a.base_url, a.backup_url);
    }

    /**
     * 按线路 index 选音频地址（纯逻辑，单测覆盖）：同一 dashLine 作用于音频
     * 候选；越界/无候选 → 回退 {@code a.base_url}（官方 o()/p() 越界返回 null
     * 不 play 的保守化：音频缺 backup 时视频已选线，音频留在主址不阻断播放）。
     */
    @Nullable
    static String selectDashAudioUrl(@Nullable Models.DashAudio a, int lineIndex) {
        if (a == null) {
            return null;
        }
        String selected = lineUrlAt(dashAudioLineCandidates(a), lineIndex);
        return selected != null ? selected : a.base_url;
    }

    /**
     * 按线路 index 选址（纯逻辑，单测覆盖）：候选空/越界/负数 → null；
     * 0 → 主址，i → 第 i 个候选（即 backup[i-1]）。
     */
    @Nullable
    static String lineUrlAt(@Nullable java.util.List<String> candidates, int index) {
        if (candidates == null || index < 0 || index >= candidates.size()) {
            return null;
        }
        String u = candidates.get(index);
        return (u == null || u.isEmpty()) ? null : u;
    }

    /** 停滞切换用 fallback：候选中首个与选中地址不同的地址，无则 null。 */
    @Nullable
    static String fallbackForLine(@Nullable java.util.List<String> candidates,
                                  @Nullable String selected) {
        if (candidates == null) {
            return null;
        }
        for (String u : candidates) {
            if (u != null && !u.isEmpty() && !u.equals(selected)) {
                return u;
            }
        }
        return null;
    }

    /**
     * durl 线路选址（纯逻辑，单测覆盖）：返回 {选中地址, fallback}；候选空 → null。
     * index 按候选数 wrap（官方 m() %size，与直播/prepareDash/切换同口径）：
     * 持久化 4、候选 3 时落 1，不 clamp 到 2。
     */
    @Nullable
    static String[] selectLineFromCandidates(@Nullable java.util.List<String> candidates,
                                             int lineIndex) {
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        int idx = LivePlayInfo.wrapLineIndex(lineIndex, candidates.size());
        String selected = lineUrlAt(candidates, idx);
        if (selected == null) {
            return null;
        }
        return new String[]{selected, fallbackForLine(candidates, selected)};
    }

    /** VOD 线路切换保进度（纯逻辑，单测覆盖）：直播恒 0（从边缘重播）；VOD 保留当前播放位置。 */
    static long lineSwitchResumePosition(long currentPosition, boolean isLive) {
        return isLive ? 0L : Math.max(0L, currentPosition);
    }

    /**
     * 线路切换保进度意图（单次消费 + 代际失效，纯逻辑状态机，单测覆盖）：
     * <ul>
     *   <li>{@link #arm} 仅由 handleLineChanged(VOD) 调用，记录位置并自增代际；</li>
     *   <li>{@link #consume} 仅首次返回位置（随后自增代际并 disarm），第二次恒 -1；</li>
     *   <li>{@link #invalidate} 在一切非线路重启/切集/切清晰度/失败路径调用，
     *       使已 arm 的意图作废（代际自增，旧 arm 不可能再被消费）。</li>
     * </ul>
     * 代际只用于证明「arm 后被 invalidate 过的意图不可消费」这一不变量，
     * 消费判定本身以 armed 标志为准（invalidate 后 armed=false）。
     */
    static final class LineSwitchIntent {
        /** 一次 arm 的快照（prepare 消费点统一读取；cid&lt;=0=未记录身份，按旧线路语义不限定）。 */
        static final class Snapshot {
            final long cid;
            final long position;

            Snapshot(long cid, long position) {
                this.cid = cid;
                this.position = position;
            }
        }

        private long cid = -1;
        private long position = -1;
        private boolean armed;
        private int generation;

        void arm(long pos) {
            arm(-1L, pos);
        }

        /** arm 记录内容身份 + 位置并自增代际；同内容重 prepare 触发点专用。 */
        void arm(long cid, long pos) {
            this.cid = cid;
            position = Math.max(0L, pos);
            armed = true;
            generation++;
        }

        void invalidate() {
            cid = -1;
            position = -1;
            armed = false;
            generation++;
        }

        /** 首次消费返回位置并 disarm；未 arm / 已消费 / 已失效返回 -1。 */
        long consume() {
            if (!armed) {
                return -1;
            }
            Snapshot snap = consumeSnapshot();
            return snap == null ? -1L : snap.position;
        }

        /** 首次消费返回 (cid, position) 快照并 disarm；未 arm / 已消费 / 已失效返回 null。 */
        Snapshot consumeSnapshot() {
            if (!armed) {
                return null;
            }
            armed = false;
            Snapshot snap = new Snapshot(cid, position);
            cid = -1;
            position = -1;
            generation++;
            return snap;
        }

        boolean isArmed() {
            return armed;
        }

        int generation() {
            return generation;
        }
    }

    /**
     * 同内容重 prepare 恢复 seek 目标判定（纯逻辑，JVM 可单测）：返回 -1 = 不恢复。
     * <ul>
     *   <li>不恢复：cid 不匹配、savedMs&lt;=0、时长未知（durationMs&lt;=0 含
     *       {@code C.TIME_UNSET}=Long.MIN_VALUE）、savedMs&gt;=duration、距结尾
     *       &lt;{@link #RESUME_TAIL_GUARD_MS}（10s）。</li>
     *   <li>时长未知保守不恢复：首个 READY 时长常未就绪，调用侧在 prepare 时刻
     *       时长未知时暂存待 READY 重判（见 consumeRestoreSeekAfterPrepare），
     *       READY 仍未知则放弃——避免盲 seek 拽回已前进的播放头。</li>
     *   <li>否则返回 savedMs（已由 arm 钳制 &gt;=0）。</li>
     * </ul>
     */
    static long resolveRestoreSeekMs(long savedMs, long durationMs, boolean cidMatch) {
        if (!cidMatch || savedMs <= 0 || durationMs <= 0 || durationMs == C.TIME_UNSET) {
            return -1L;
        }
        if (savedMs >= durationMs || durationMs - savedMs < RESUME_TAIL_GUARD_MS) {
            return -1L;
        }
        return Math.max(0L, savedMs);
    }

    /** 当前内容身份：currentCid 优先，PGC cid 未就绪时回退 epId；无身份返回 -1。 */
    private long restoreIdentity() {
        return currentCid > 0 ? currentCid : (epId > 0 ? epId : -1L);
    }

    /** arm 快照身份与当前内容是否同一：未记录身份（cid&lt;=0，旧线路 arm）不限定。 */
    private boolean restoreIdentityMatches(long snapshotCid) {
        return snapshotCid <= 0 || snapshotCid == restoreIdentity();
    }

    /** 作废两套恢复意图 + READY 待办：所有换内容/切集/失败/错误页/直播路径统一收口。 */
    private void invalidateRestoreIntents() {
        pendingLineSwitch.invalidate();
        pendingReprepareRestore.invalidate();
        pendingRestoreSeekMs = -1L;
        pendingRestoreCid = -1L;
    }

    /**
     * arm 同内容重 prepare 保位（直播/无身份/无 player 时不 arm）：保存当前
     * player 位置（调用方在 prepare/fetch 派发前调用，位置为重 prepare 前的
     * 播放头）。handleLineChanged 的线路 arm 不走此处（保位来源唯一）。
     */
    private void armReprepareRestore() {
        if (isLive || player == null) {
            return;
        }
        long id = restoreIdentity();
        if (id <= 0) {
            return;
        }
        pendingReprepareRestore.arm(id, player.getCurrentPosition());
    }

    /** 同 {@link #armReprepareRestore()}，但位置取调用方已捕获值（detectStall 的 tick 位置）。 */
    private void armReprepareRestore(long positionMs) {
        if (isLive || player == null) {
            return;
        }
        long id = restoreIdentity();
        if (id <= 0) {
            return;
        }
        pendingReprepareRestore.arm(id, positionMs);
    }

    /**
     * prepare 成功（player.prepare() 已下发）后统一消费恢复意图：线路意图优先、
     * 其次重 prepare 意图，恰好一次。时长已知且合法则立即 seekTo（与既有线路
     * 切换保位同口径）；时长未知则暂存待 READY 重判（applyReprepareRestoreSeek-
     * IfNeeded）；已知时长但尾部/越界则放弃。直播一律作废不 seek。
     */
    private void consumeRestoreSeekAfterPrepare() {
        if (player == null) {
            return;
        }
        if (isLive) {
            invalidateRestoreIntents();
            return;
        }
        LineSwitchIntent.Snapshot snap = pendingLineSwitch.consumeSnapshot();
        boolean fromLine = snap != null;
        if (!fromLine || !restoreIdentityMatches(snap.cid)) {
            // 线路意图未 arm 或 cid 不匹配（已消费丢弃）：回退重 prepare 意图
            // （线路优先、其次重 prepare；cid 守卫仍在最终校验处兜底）。
            snap = pendingReprepareRestore.consumeSnapshot();
        }
        if (snap == null || !restoreIdentityMatches(snap.cid)) {
            return;
        }
        // 本次意图已单次消费：清掉此前时长未知暂存的 READY 待办并失效另一意图，
        // 否则立即 seek 后 READY 会以旧暂存再次 seekTo 把播放头拽回旧位置，
        // 尾部/越界放弃时旧暂存同样残留。仅从线路意图消费时重 prepare 意图
        // 可能仍 armed（detectStall 先 arm、随后切线路）；从重 prepare 消费时
        // 线路意图已在上方消费/丢弃，无需再失效。
        pendingRestoreSeekMs = -1L;
        pendingRestoreCid = -1L;
        if (fromLine) {
            pendingReprepareRestore.invalidate();
        }
        long duration = resolveResumeDurationMs(player.getDuration(), videoDurationSec);
        long target = resolveRestoreSeekMs(snap.position, duration, true);
        if (target >= 0) {
            player.seekTo(target);
            resumeSeekApplied = true;
            resumePositionMs = 0;
            return;
        }
        if (duration <= 0) {
            pendingRestoreSeekMs = snap.position;
            pendingRestoreCid = snap.cid;
        }
    }

    /**
     * READY 兜底：prepare 时刻时长未知而暂存的恢复位置在此重判一次。成功 seek
     * 后压制未消费的初始续播点（重 prepare 位置是播放中较新的位置，初始续播点
     * 是起播点，重复 seek 会拽回）；READY 仍无时长或尾部/越界则放弃并清待办。
     */
    private void applyReprepareRestoreSeekIfNeeded() {
        if (pendingRestoreSeekMs <= 0 || player == null) {
            return;
        }
        if (isLive || !restoreIdentityMatches(pendingRestoreCid)) {
            pendingRestoreSeekMs = -1L;
            pendingRestoreCid = -1L;
            return;
        }
        long duration = resolveResumeDurationMs(player.getDuration(), videoDurationSec);
        long target = resolveRestoreSeekMs(pendingRestoreSeekMs, duration, true);
        long saved = pendingRestoreSeekMs;
        pendingRestoreSeekMs = -1L;
        pendingRestoreCid = -1L;
        if (target < 0) {
            android.util.Log.i(TAG, "reprepare restore: skipped (saved=" + saved
                    + "ms, duration=" + duration + "ms)");
            return;
        }
        player.seekTo(target);
        resumeSeekApplied = true;
        resumePositionMs = 0;
        android.util.Log.i(TAG, "reprepare restore: seekTo " + target + "ms on READY");
    }

    /** 直播 FLV 主 CDN 失败后是否先试备用 CDN（onPlayerError 门控纯逻辑，单测覆盖）。 */
    static boolean liveFlvBackupGate(boolean liveFlvAttempted, boolean liveHlsAttempted,
                                     boolean liveFlvBackupTried, boolean hasFallback) {
        return liveFlvAttempted && !liveHlsAttempted && !liveFlvBackupTried && hasFallback;
    }

    /** 直播 FLV 失败后是否降级 HLS（备用 CDN 已试或无备用时；onPlayerError 门控纯逻辑）。 */
    static boolean liveHlsGate(boolean liveFlvAttempted, boolean liveHlsAttempted) {
        return liveFlvAttempted && !liveHlsAttempted;
    }

    /**
     * 新线路/重取流时复位直播故障转移标志（与 onNewIntent 同口径）：切线或
     * 重新取流后，新线须重新获得「先试自身备用 CDN、再降级 HLS」的机会，
     * 旧线的 liveFlvBackupTried/liveHlsAttempted 不得带入新线（reviewer-11 #2）。
     */
    private void resetLiveFailoverForNewLine(boolean isFlv) {
        liveFlvAttempted = isFlv;
        liveFlvBackupTried = false;
        liveHlsAttempted = false;
    }

    /** 线路入口门控（纯逻辑，单测覆盖）：直播按官方 i() size&gt;0；VOD 需 &gt;=2（单线无切换意义，不做假入口）。 */
    static boolean lineEntryVisible(boolean isLive, int lineCount) {
        return isLive ? lineCount > 0 : lineCount >= 2;
    }

    /** 线路显示名（官方命名：0 主线路、i 备用线路+i；越界按 %size wrap，与切换同口径）。 */
    private String lineDisplayName(int line) {
        int idx = LivePlayInfo.wrapLineIndex(line, Math.max(1, currentLineCount));
        return PlayerSettingsPanel.lineValueText(this, idx < 0 ? 0 : idx);
    }

    /** 刷新底栏线路入口显隐（直播：当前 lineUrls 非空；VOD：候选数 &gt;=2）。 */
    private void refreshLineEntryVisibility() {
        if (btnMenuLine == null) {
            return;
        }
        int count = isLive ? (currentLivePlayInfo != null && currentLivePlayInfo.lineUrls != null
                ? currentLivePlayInfo.lineUrls.size() : 0) : currentLineCount;
        // 官方 i()：直播 size>0 即显示（含单线——官方生成 1 项菜单）；此处与官方
        // 对齐，单线切换为无操作自环（wrap 回同一条）。VOD 单线则无切换对象，GONE。
        // 注意官方 f()/i() 对 mVodIndex 的判定互相矛盾（f 要求非空才取列表、
        // i 非空直接 false），本实现以 i() 的 size>0 为唯一门控并记录此风险。
        setMenuButtonVisible(btnMenuLine, lineEntryVisible(isLive, count));
    }

    /** 装载媒体源并起播；记录主/备地址供停滞切换。HLS（.m3u8）走 HlsMediaSource。 */
    private void prepareSource(String url, @Nullable String backupUrl) {
        if (player == null || dataSourceFactory == null) {
            invalidateRestoreIntents(); // early-return：无 prepare 可消费，防意图悬挂残留
            return;
        }
        lastPrepareWasDash = false; // fix-4003：durl/直播源——降级走降档分支
        // 作废待执行的 hw-check 格式日志：DASH 起播 2s 内切到 durl/直播时，
        // 旧回调若不作废会对新源打出一次过期的 hw-check 日志（误导硬解定性）。
        if (pendingFormatLog != null) {
            handler.removeCallbacks(pendingFormatLog);
        }
        ++formatLogGen;
        currentUrl = url;
        fallbackUrl = backupUrl;
        stallTicks = 0;
        bufferingTicks = 0;
        lastPosition = -1;
        // impl-4k-stutter-hint：新源=新统计周期（窗口/锚点复位；提示资格由
        // restartPlayback 控制——停滞自愈重取不重置 stutterHintShown，保持
        // 「同一视频只提示一次」）
        resetStutterStats();
        boolean hls = isHlsUrl(url);
        android.util.Log.i(TAG, "prepare url=" + (hls ? "(HLS) " : "") + url
                + (backupUrl == null ? "" : " (backup available)"));
        MediaSource source;
        if (hls) {
            source = new HlsMediaSource.Factory(dataSourceFactory)
                    .createMediaSource(MediaItem.fromUri(url));
        } else {
            source = new ProgressiveMediaSource.Factory(dataSourceFactory)
                    .createMediaSource(MediaItem.fromUri(url));
        }
        player.setMediaSource(source);
        player.prepare();
        // fix-resume-armed：真实源 prepare 已下发——续播点自此才允许被消费（见
        // applyResumeSeekIfNeeded 注释；停滞重取/切清晰度路径同样武装，但续播点
        // 一经消费不再 seek，语义不变）。
        resumeSeekArmed = true;
        // fix-stall-respect-pause：用户已手动暂停时，停滞重取/换源落地不得自动续播——
        // 保持暂停等待用户再按播放键；非用户暂停（首启/切集/切清晰度/自愈重取时未暂停）
        // 照旧自动起播，停滞自愈行为不变。
        if (userPaused) {
            player.setPlayWhenReady(false);
            android.util.Log.i(TAG, "prepareSource: user paused, keeping paused after "
                    + "source (re)load");
        } else {
            player.setPlayWhenReady(true);
        }
        // 同内容重 prepare 保进度（线路切换 / 停滞自愈备用线 / 解码降级 durl）：
        // 直播不经 arm、消费侧 isLive 作废（handleLineChanged 直播分支从边缘起播）。
        boolean clipHasRestoreIntent = hasPendingRestoreIntent();
        consumeRestoreSeekAfterPrepare();
        // 907：OP start==0 初位置仅在无恢复意图时应用（否则依赖 tick 兜底）
        applyClipInitialPosition(clipHasRestoreIntent);
    }

    /** 直播 HLS 地址判定：B 站直播 HLS 流均为 .m3u8（可带查询参数）。 */
    private static boolean isHlsUrl(@Nullable String url) {
        if (url == null) {
            return false;
        }
        String lower = url.toLowerCase(Locale.ROOT);
        return lower.contains(".m3u8");
    }

    // ---------------------------------------------------------------- 状态展示

    private void showLoading(String text) {
        // P2-11：官方 rec.png 加载样式——全屏黑底（loading_scrim）+ 粉色 spinner
        // + 下方「加载中...」文案；不再使用 center_state 小矩形背板（P3-13）。
        showLoadingOverlay(text);
        if (player != null) {
            player.pause();
        }
    }

    /**
     * P2-11：展示加载态叠层（全屏黑底 + 粉色 spinner + 「加载中...」文案）但不暂停播放器。
     * 供播放中 STATE_BUFFERING 使用：pause() 会中断 ExoPlayer 加载、缓冲结束后无法自动恢复，
     * 故缓冲态只叠层不暂停；隐藏由 STATE_READY（加载遮罩可见或实际起播，见
     * fix-scrim-state-ready 缺陷1）/ onIsPlayingChanged(true) 触发。
     */
    private void showLoadingOverlay(String text) {
        if (loadingScrim != null) {
            loadingScrim.setVisibility(View.VISIBLE);
        }
        // fix-scrim-block-menu：遮罩已移至 bottom_bar/top_bar 之下，加载态两栏若仍
        // VISIBLE 会浮在黑底之上；菜单未开时收起保持纯黑加载观感，菜单已开
        // （缓冲中唤出控制条）则保持可见——官方缓冲语义：遮罩与控制条并存。
        syncStateOverlayBars();
        centerState.setVisibility(View.VISIBLE);
        playerProgress.setVisibility(View.VISIBLE);
        if (tvPlayerLoading != null) {
            tvPlayerLoading.setText(text != null && !text.isEmpty()
                    ? text : getString(R.string.player_fix_loading_text));
            tvPlayerLoading.setVisibility(View.VISIBLE);
        }
        stateText.setVisibility(View.GONE);
        retryButton.setVisibility(View.GONE);
        vipLoginButton.setVisibility(View.GONE);
    }

    /**
     * fix-scrim-block-menu：状态叠层（加载/错误/受限）置显时统一处理 HUD 顶/底栏。
     * loading_scrim 现位于 bottom_bar/top_bar 之下（FrameLayout 声明序），两栏绘制
     * 在遮罩之上，故：
     * - 菜单未打开：收起两栏（GONE + 清焦，与 hideMenu 同款防焦点残留——focusable
     *   的 player_seek_bar 不得在不可见态持焦消费 DPAD），保持纯黑加载/错误观感；
     * - 菜单已打开（缓冲中唤出控制条）：保持可见——遮罩 + 「加载中...」仍在，
     *   控制条可见可操作（暂停/退出），官方缓冲语义。
     */
    private void syncStateOverlayBars() {
        if (menuVisible) {
            return;
        }
        if (topBar != null) {
            topBar.setVisibility(View.GONE);
        }
        if (bottomBar != null) {
            bottomBar.setVisibility(View.GONE);
            bottomBar.clearFocus();
        }
        // impl-live-info-persistent：加载/错误/受限态（菜单关）两栏收起；直播信息块
        // 按官方 persistent 常驻口径同步（不随状态叠层/菜单隐藏；VOD/PGC 恒 GONE）。
        syncLiveInfoBlockVisibility();
    }

    private void showError(String message) {
        // 所有错误页终态：线路切换意图作废——失败后用户切集/切档/重试时
        // 新源 prepare 不得消费残留的旧集位置（reviewer-11 #1 集中失效点）。
        invalidateRestoreIntents();
        android.util.Log.w(TAG, "player error: " + message);
        // GM-043：错误态下试看叠层无意义，收起
        hideVipPreviewOverlay();
        // P2-11：错误态同样用全屏黑底（官方错误页黑底观感）
        if (loadingScrim != null) {
            loadingScrim.setVisibility(View.VISIBLE);
        }
        // fix-scrim-block-menu：遮罩现位于两栏之下——错误态菜单未开时收起顶/底栏
        // 保持纯黑错误页观感（重试按钮在 center_state，不受影响）；菜单已开则
        // 控制条保持可见浮在遮罩上（收条/退出按键路由不变）。
        syncStateOverlayBars();
        centerState.setVisibility(View.VISIBLE);
        playerProgress.setVisibility(View.GONE);
        if (tvPlayerLoading != null) {
            tvPlayerLoading.setVisibility(View.GONE);
        }
        stateText.setVisibility(View.VISIBLE);
        stateText.setText(getString(R.string.player_error, message));
        retryButton.setVisibility(View.VISIBLE);
        retryButton.requestFocus();
        vipLoginButton.setVisibility(View.GONE);
        if (player != null) {
            player.pause();
        }
    }

    private void hideState() {
        centerState.setVisibility(View.GONE);
        if (loadingScrim != null) {
            loadingScrim.setVisibility(View.GONE);
        }
        if (tvPlayerLoading != null) {
            tvPlayerLoading.setVisibility(View.GONE);
        }
    }

    /**
     * P2-⑧：错误/受限态「动作按钮」是否可见（center_state 可见且重试/登录按钮可见）。
     * 仅错误态（showError）与会员受限态（showVipRequired）命中——加载态
     * （showLoadingOverlay）两按钮均 GONE、不命中，保留「缓冲中 DOWN/MENU 唤出控制条」
     * 官方语义（fix-scrim-block-menu / fix-scrim-state-ready）。供 onKeyDown 的
     * 错误态按键路由（UP/DOWN 不吞键不唤条）判定。
     */
    private boolean isStateActionButtonVisible() {
        if (centerState == null || centerState.getVisibility() != View.VISIBLE) {
            return false;
        }
        return (retryButton != null && retryButton.getVisibility() == View.VISIBLE)
                || (vipLoginButton != null && vipLoginButton.getVisibility() == View.VISIBLE);
    }

    private void updateProgress() {
        if (player == null) {
            return;
        }
        // fix-resume-retry：续播 seek 的 1Hz 重试钩子——首个 READY 时长未知（DASH/
        // MergingMediaSource 常态）时 applyResumeSeekIfNeeded 不消费续播点，在此重试
        // 直至时长就绪或达 RESUME_SEEK_MAX_ATTEMPTS。resumeSeekApplied（已消费：seek
        // 成功或按规则放弃）/无续播点时钩子惰性——停滞重取/切档后的 READY 不会重复
        // seek（与 applyResumeSeekIfNeeded「只 seek 一次」语义一致）。
        if (!resumeSeekApplied && resumePositionMs > 0) {
            applyResumeSeekIfNeeded();
        }
        // 907：续播钩子之后判定片头/片尾（恢复落入 OP 区间时 tick 随后跳过）
        checkClipSkip();
        long pos = player.getCurrentPosition();
        if (isLive) {
            // 直播无固定时长：分段计时只显示直播状态标识（官方直播态无 dump，按现有行为保留）
            if (tvTimeCurrent != null) {
                tvTimeCurrent.setText("● " + getString(R.string.player_live_status));
            }
            if (tvTimeTotal != null) {
                tvTimeTotal.setVisibility(View.GONE);
            }
        } else {
            long dur = player.getDuration();
            boolean hasDur = dur > 0 && dur != C.TIME_UNSET;
            // 分段计时（官方 GM-058：03:11@1045,638 + /46:32@1087,638，右对齐两段）
            if (tvTimeCurrent != null) {
                tvTimeCurrent.setText(formatMs(pos));
            }
            if (tvTimeTotal != null) {
                tvTimeTotal.setVisibility(View.VISIBLE);
                tvTimeTotal.setText(getString(R.string.player_time_total_prefix,
                        hasDur ? formatMs(dur) : "--:--"));
            }
            // 进度条 + 播/暂状态 icon（官方 iv_play_state 19x17）
            if (seekBar != null) {
                seekBar.setProgress(hasDur ? (int) (pos * 1000 / dur) : 0);
                // P2-4：二级进度=已缓冲位置（B 站粉进度条缓冲段 #66FFFFFF）；
                // bufferedPosition 可能为 C.TIME_UNSET 或落后播放头，取 max 兜底
                if (hasDur) {
                    long buffered = player.getBufferedPosition();
                    long sec = buffered > pos ? buffered : pos;
                    seekBar.setSecondaryProgress((int) (sec * 1000 / dur));
                }
            }
            updatePlayStateIcon();
            detectStall(pos);
        }
        if (!isLive && danmakuView != null) {
            danmakuView.updatePlayback(pos, player.isPlaying());
        }
    }

    /** 播/暂状态 icon：播放中=暂停图标，否则=播放图标（官方 iv_play_state 语义）。 */
    private void updatePlayStateIcon() {
        if (playStateButton == null) {
            return;
        }
        playStateButton.setImageResource(player != null && player.isPlaying()
                ? R.drawable.ic_player_pause_small : R.drawable.ic_player_play_small);
        // P2-10：中央大暂停图标——暂停期间常驻（官方暂停中央大图标反馈），
        // 恢复播放/加载/错误/预览态收起。updateProgress 每秒同步 + togglePlayPause 即时触发。
        if (pauseCenterIcon != null) {
            boolean showPauseIcon = player != null && !player.isPlaying()
                    && centerState != null && centerState.getVisibility() != View.VISIBLE
                    && !previewShowing && !previewEndGuideShowing;
            pauseCenterIcon.setVisibility(showPauseIcon ? View.VISIBLE : View.GONE);
        }
    }

    /**
     * 停滞检测（每秒 tick）：
     * 1. 播放头连续 12s 无推进（READY 渲染冻结或 BUFFERING 下载停滞均覆盖）；
     * 2. 或连续 BUFFERING 超过 15s。
     * 满足任一条件即恢复：优先切 durl 备用地址；无备用则重新拉取 playurl
     * （CDN 边缘按请求随机调度，最多 2 次）；仍失败则提示错误+重试。
     */
    private void detectStall(long pos) {
        if (isLive) {
            return; // 直播流无固定时长/CDN 调度不同，停滞重取逻辑不适用
        }
        if (player == null || currentUrl == null) {
            return;
        }
        int state = player.getPlaybackState();
        if (state == Player.STATE_IDLE || state == Player.STATE_ENDED
                || !player.getPlayWhenReady()) {
            bufferingTicks = 0;
            return;
        }
        if (state == Player.STATE_BUFFERING) {
            bufferingTicks++;
        } else {
            bufferingTicks = 0;
        }
        // 位置连续 12s 不动即判定停滞：本环境实测部分编码/CDN 节点会让
        // 播放头在 READY（缓冲充足但渲染管线冻结）和 BUFFERING 两种状态下卡死
        boolean frozen = (pos == lastPosition);
        lastPosition = pos;
        if (frozen) {
            stallTicks++;
        } else {
            stallTicks = 0;
        }
        if (bufferingTicks >= BUFFERING_TICKS_THRESHOLD || stallTicks >= STALL_TICKS_THRESHOLD) {
            if (fallbackUrl != null) {
                android.util.Log.w(TAG, "playback stalled (bufferingTicks=" + bufferingTicks
                        + ", stallTicks=" + stallTicks + ") on " + currentUrl
                        + ", switching to backup url");
                String backup = fallbackUrl;
                armReprepareRestore(pos); // 备用线 prepare 前保存当前播放头，消费侧保位
                prepareSource(backup, null);
            } else if (stallRetries < 2) {
                // MP4 playurl 常无 backup_url；CDN 边缘调度按请求随机，重新拉取
                // playurl 有机会换到健康节点（本环境实测部分边缘节点会停滞）
                stallRetries++;
                android.util.Log.w(TAG, "playback stalled, no backup; refetch playurl (attempt "
                        + stallRetries + ")");
                armReprepareRestore(pos); // refetch 前保存播放头；fetch 失败回退时 invalidate
                showLoading(getString(R.string.player_loading));
                refetchPlayUrl();
            } else {
                android.util.Log.w(TAG, "playback stalled, retries exhausted");
                player.pause();
                showError("播放持续卡顿，请重试");
            }
        }
    }

    /** 停滞恢复：重新拉取 playurl（新请求可能调度到健康的 CDN 边缘）。 */
    /** 停滞自愈重拉：按当前模式（pgc / 普通视频）走同一清晰度路由。 */
    private void refetchPlayUrl() {
        if (fetching) {
            invalidateRestoreIntents(); // 在途守卫短路：arm 了但不派发，防悬挂
            return;
        }
        if (epId > 0) {
            requestPgcPlaybackUrl();
            return;
        }
        if (TextUtils.isEmpty(bvid) || currentCid <= 0) {
            showError("获取播放地址失败：缺少视频信息");
            return;
        }
        requestPlaybackUrl(currentCid);
    }

    static String formatMs(long ms) {
        long totalSeconds = ms / 1000;
        long h = totalSeconds / 3600;
        long m = (totalSeconds % 3600) / 60;
        long s = totalSeconds % 60;
        if (h > 0) {
            return String.format(Locale.CHINA, "%d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.CHINA, "%02d:%02d", m, s);
    }

    // ---------------------------------------------------------------- 按键

    /**
     * fix-settings-panel-key-steal（D1 层序修复）：设置面板按键归属层序纯函数——
     * dispatchKeyEvent 预路由与 onKeyDown settingsPanel 分支共用的唯一层序真相
     * （单测见 SettingsPanelKeyLayerTest），杜绝两处判断各自为政而漂移。
     *
     * <p>设置面板是最底层模态：任何更高模态层打开时按键归属高层——即使
     * settingsPanel.isOpen() 仍为 true（openDanmakuSettingsOverlay 只把面板视图置
     * GONE、保留 open 旗标，overlay 打开期间面板恒「开」）。高层集合镜像 onKeyDown
     * 分支序：分享 → 用手机看 → TV 登录 → 弹幕设置 overlay → 选项面板
     * 均先于设置面板分支且全键吞掉；评论面板/封面预览页/直播结束页同为更高模态面。
     *
     * @param panelOpen            settingsPanel.isOpen()
     * @param dmSettingsOpen       弹幕设置 overlay 打开
     * @param shareOpen            分享面板打开
     * @param watchPhoneOpen       用手机看面板打开
     * @param tvLoginDialogOpen    TV 登录引导面板打开（镜像 dispatchKeyEvent dmSettingsOpen
     *                             OK 分支既有守卫与 onKeyDown 分支序）
     * @param optionPanelOpen      选项/清晰度面板打开
     * @param commentOpen          评论面板打开（commentPanel.isOpen()）
     * @param previewShowing       封面预览页展示中（GM-038）
     * @param liveEndedPageShowing 直播结束页终态展示中
     * @return 面板打开且无更高模态打开时，设置面板拥有按键权
     */
    static boolean settingsPanelOwnsKeyInput(boolean panelOpen, boolean dmSettingsOpen,
            boolean shareOpen, boolean watchPhoneOpen,
            boolean tvLoginDialogOpen, boolean optionPanelOpen, boolean commentOpen,
            boolean previewShowing, boolean liveEndedPageShowing) {
        return settingsPanelOwnsKeyInput(panelOpen, dmSettingsOpen, shareOpen,
                watchPhoneOpen, tvLoginDialogOpen, optionPanelOpen, commentOpen,
                previewShowing, liveEndedPageShowing, false);
    }

    static boolean settingsPanelOwnsKeyInput(boolean panelOpen, boolean dmSettingsOpen,
            boolean shareOpen, boolean watchPhoneOpen,
            boolean tvLoginDialogOpen, boolean optionPanelOpen, boolean commentOpen,
            boolean previewShowing, boolean liveEndedPageShowing, boolean videoInfoOpen) {
        if (!panelOpen) {
            return false;
        }
        return !(dmSettingsOpen || shareOpen || watchPhoneOpen
                || tvLoginDialogOpen || optionPanelOpen || commentOpen
                || previewShowing || liveEndedPageShowing || videoInfoOpen);
    }

    /**
     * 纯逻辑（JVM 单测）：用 MENU 关模态浮层/面板时须吞掉对应 ACTION_UP，
     * 否则 onKeyUp 的 handleMenuKey 会误触弹幕开关/菜单收起；BACK/ESCAPE
     * 无 MENU-UP 路由，不需要吞。902 浮层关与 option/settings/liveEnded 关共用口径。
     */
    static boolean menuCloseNeedsSwallowUp(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_MENU;
    }

    /**
     * P1-1：OK 键严格播/暂——菜单隐藏且无面板/预览/错误态时，OK 由 Activity 直接
     * 路由 handleOkKey，不被残留焦点的不可见菜单按钮（btn_menu_next/danmaku 等）
     * 消费。旧 bug 根因：叠层淡出/收菜单路径上焦点残留在隐藏控件，OK 被其点击监听
     * 吞掉导致「按 OK 不播/暂」。dispatchKeyEvent 先于焦点分发，是最早且确定的拦截点。
     *
     * P0 修复（弹幕设置 overlay OK 全部失效，verify-v39 定位）：overlay 打开后
     * clearActivityFocus() 触发下一次布局的默认焦点搜索，把焦点夺回图标行可点击项
     * （btn_icon_next 等：XML focusable=true + setClick 监听；实测 focused 落在
     * btn_icon_next [60,410][108,458]），super.dispatchKeyEvent → 焦点视图
     * performClick 吞掉 DPAD_CENTER，onKeyDown dmSettingsOpen 分支的 activateDmOption
     * 永不执行。此处同 P1-1 治理点最早拦截：dmSettingsOpen 时 OK 不经焦点分发，
     * ACTION_DOWN 直接 activateDmOption()（不依赖焦点落点/布局时序）；UP/重复键仅
     * 消费不动作（防 OK-UP 误触播/暂、防长按重复翻转开关——与 onKeyUp dmSettingsOpen
     * 分支「UP 交回系统、不动作」同语义）。!shareOpen/!watchPhoneOpen
     * 守卫镜像 onKeyDown 分支序（分享面板/用手机看面板先于 dmSettingsOpen
     * 且与其互斥；设置面板在
     * overlay 打开期间恒 open，dmSettingsOpen 分支须先于它——与 onKeyDown 既有次序一致）。
     */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int keyCode = event.getKeyCode();
        // reviewer-39 #1：903 外部跳转在途时吞 OK——直播路径 DOWN 已由
        // onKeyDown liveMore 分支收口面板（liveMorePanelOpen=false、
        // hideMenu 已使 menuVisible=false），同一次按键的 UP 若无 ACTION
        // 过滤会直达下方 isOkRoutedToActivity()->handleOkKey 撤销
        // pauseForFeedback；设置路径同理。仅吞 DPAD_CENTER/ENTER，
        // 其它键（含 BACK 返回）正常派发。
        if (feedbackLaunchPending
                && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
            return true;
        }
        if (dmSettingsOpen && !shareOpen && !watchPhoneOpen && !tvLoginDialogOpen
                && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                activateDmOption();
            }
            return true;
        }
        // fix-settings-panel-key-steal：设置面板打开时方向键/OK 须先于视图层消费路由给面板。
        // 缺陷（bughunt-2 a09 同现象，路径 B 复现）：面板行不可聚焦、开面板不移动焦点，若开面板
        // 时焦点仍停在进度条（触摸/tap 开面板、或焦点残留在控制条项），seekbar OnKeyListener 会
        // 在 onKeyDown 之前把 UP/DOWN/LEFT/RIGHT 消费为切行/快进快退，框架方向性 focusSearch 也会
        // 从任意持焦控制条项抢键——表现为面板行冻结、焦点跳到控制条（实测：tap 开面板后 DOWN，
        // 面板停「播放方式」、焦点跳到行1「开启」）。纯 D-pad 路径（焦点在「设置」项上 OK 开面板）
        // 不受影响。预路由置于 dispatchKeyEvent 层是唯一能拦截全部消费源（seekbar OnKeyListener /
        // 框架 focusSearch）的收口点；语义与 onKeyDown 的 settingsPanel 分支完全一致（UP/DOWN 选行、
        // LEFT/RIGHT 调整、OK 确认；面板关闭时的焦点放置由 placeSettingsCloseFocus 兜底）。
        // D1（reviewer-5 REJECT 根因）：预路由 guard 必须排除所有更高模态层——弹幕 overlay
        // 打开期间 settingsPanel.isOpen() 仍为 true（openDanmakuSettingsOverlay 只置面板
        // GONE），若不排除，overlay 内方向键被预路由进隐藏面板：onPanelKeyDown 改隐藏面板
        // selectedRow 即 return true，onKeyDown dmSettingsOpen 分支永不可达（overlay 方向键
        // 冻结）；LEFT/RIGHT 更经 adjust()→onLineChanged→restartPlayback() 无故重起播。
        // 层序判断与 onKeyDown settingsPanel 分支共用 settingsPanelOwnsKeyInput 纯函数
        // （杜绝两份真相漂移；本块上方 :4096-4099 注释的层序要求由此落到代码）。
        // BACK/MENU 不预路由：无视图层消费源，onKeyDown 分支逐层关语义保持不变。
        if (settingsPanel != null && !feedbackPanelOpen && !liveMorePanelOpen && settingsPanelOwnsKeyInput(settingsPanel.isOpen(),
                dmSettingsOpen, shareOpen, watchPhoneOpen, tvLoginDialogOpen,
                optionPanelOpen, commentPanel != null && commentPanel.isOpen(),
                previewShowing, liveEndedPageShowing, videoInfoOpen)
                && (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                || keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                || keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                // D1 清理（死防御）：预路由键集（UP/DOWN/LEFT/RIGHT/OK）在 onPanelKeyDown
                // 内永不触发面板关闭（仅 BACK/MENU/ESCAPE 关闭，且均不预路由），原
                // 「onPanelKeyDown 成功且 !isOpen() → placeSettingsCloseFocus()」在此不可达，
                // 已删除；面板关闭后的焦点放置唯一由 onKeyDown settingsPanel 分支承载。
                // 该调用对预路由键集返回值恒 true（open 由 guard 保证 + 各键均在 switch 内），
                // 无需分支。
                settingsPanel.onPanelKeyDown(keyCode);
                if (menuVisible) {
                    scheduleMenuAutoHide();
                }
            }
            return true;
        }
        if ((keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)
                && isOkRoutedToActivity()) {
            handleOkKey(event);
            return true;
        }
        boolean handled = super.dispatchKeyEvent(event);
        // fix-overlay-auto-hide：菜单可见期间的任何按键活动重置自动隐藏计时——
        // 含被焦点条目/seekbar OnKeyListener/面板消费的键（不经 onKeyDown 到达本类），
        // 故以 dispatchKeyEvent 为唯一收口点；收口置于 super 之后：本次按键若已收起
        // 菜单（BACK/MENU），menuVisible 已为 false，自然跳过不排定。
        if (menuVisible && event.getAction() == KeyEvent.ACTION_DOWN) {
            scheduleMenuAutoHide();
        }
        return handled;
    }

    /** OK 是否应由 Activity 路由（播/暂）：无菜单/面板/预览/错误态且播放器就绪。 */
    private boolean isOkRoutedToActivity() {
        if (feedbackLaunchPending) {
            return false; // 903 外部跳转在途：OK 不触发播/暂（dispatchKeyEvent 已先吞）
        }
        if (shareOpen) {
            return false; // 分享面板：模态，OK 不触发播/暂（onKeyDown 分支吞键）
        }
        if (watchPhoneOpen) {
            return false; // 用手机看面板：模态，OK 不触发播/暂（onKeyDown 分支吞键）
        }
        if (tvLoginDialogOpen) {
            return false; // fix-tv-login-cta TV 登录引导面板：模态，OK 由焦点按钮消费（去登录/稍后），不触发播/暂
        }
        if (dmSettingsOpen) {
            return false; // 弹幕设置 overlay：模态，OK 不触发播/暂（dispatchKeyEvent dmSettingsOpen 分支消费 → activateDmOption）
        }
        if (optionPanelOpen) {
            return false; // 选项面板：焦点选项行消费 OK
        }
        if (liveMorePanelOpen) {
            return false; // TRI-33 直播「更多」子面板：焦点行消费 OK（onKeyDown 分支切换 901）
        }
        if (feedbackPanelOpen) {
            return false; // TRI-07/06 反馈面板：焦点原因行消费 OK（onKeyDown 分支交回 super）
        }
        if (menuVisible) {
            return false; // 菜单打开：焦点条目消费 OK
        }
        if (previewShowing) {
            return false; // 预览页：播放按钮消费 OK
        }
        if (settingsPanel != null && settingsPanel.isOpen()) {
            return false; // 设置面板：面板自路由
        }
        if (commentPanel != null && commentPanel.isOpen()) {
            return false; // 评论面板：列表焦点消费
        }
        if (centerState != null && centerState.getVisibility() == View.VISIBLE) {
            return false; // 加载/错误/受限态：重试/登录按钮消费 OK
        }
        if (liveEndedPageShowing) {
            return false; // impl-live-end-page：结束页终态——焦点条目（直播广场钮/推荐卡）消费 OK，不播/暂
        }
        return player != null;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        // impl-share「分享」面板打开（模态）：BACK/MENU 关闭
        // （焦点回「分享」菜单项，closeShareDialog）；MENU 吞 UP 防误触弹幕开关
        // （同选项面板语义）；其余键（OK/←→/媒体键）一律吞掉——面板期间
        // 不暂停播放、不 seek、不触发播/暂。
        if (shareOpen) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_BACK:
                    closeShareDialog();
                    return true;
                case KeyEvent.KEYCODE_MENU:
                    closeShareDialog();
                    menuKeySwallowUp = true;
                    return true;
                default:
                    return true; // 模态吞键：防 OK/←→ 误触播/暂与快进快退
            }
        }
        // impl-watch-on-phone「用手机看」面板打开（模态，同分享面板键语义）：BACK/MENU
        // 关闭（焦点回「用手机看」菜单项，closeWatchPhoneDialog）；MENU 吞 UP 防误触
        // 弹幕开关（同选项面板/分享语义）；其余键（OK/←→/媒体键）一律吞掉
        // ——面板期间不暂停播放、不 seek、不触发播/暂。
        if (watchPhoneOpen) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_BACK:
                    closeWatchPhoneDialog();
                    return true;
                case KeyEvent.KEYCODE_MENU:
                    closeWatchPhoneDialog();
                    menuKeySwallowUp = true;
                    return true;
                default:
                    return true; // 模态吞键：防 OK/←→ 误触播/暂与快进快退
            }
        }
        // fix-tv-login-cta「追番需要 TV 端登录」引导面板打开（模态，同分享面板键语义）：
        // BACK/「稍后」关闭（焦点回「追番」菜单项，closeTvLoginDialog）；MENU 吞 UP 防
        // 误触弹幕开关（同分享语义）；←→↑↓ 显式在「去登录」/「稍后」间切焦
        // （focusTvLoginDialogButton——同 focusMenuButton/moveOptionFocus 的确定性放置
        // 口径，不依赖几何焦点搜索）；OK 由焦点按钮消费（dispatchKeyEvent isOkRoutedToActivity
        // 对本分支返回 false → super 焦点分发 → 按钮 performClick；焦点不在按钮上时
        // 兜底交回系统）；其余键模态吞掉（不暂停播放、不 seek、不触发播/暂）。
        if (tvLoginDialogOpen) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_BACK:
                    closeTvLoginDialog();
                    return true;
                case KeyEvent.KEYCODE_MENU:
                    closeTvLoginDialog();
                    menuKeySwallowUp = true;
                    return true;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_DPAD_UP:
                    focusTvLoginDialogButton(true);
                    return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    focusTvLoginDialogButton(false);
                    return true;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                    return super.onKeyDown(keyCode, event); // 焦点按钮消费 OK（点击）；焦点不在按钮上时交回系统
                default:
                    return true; // 模态吞键：防 OK/←→ 误触播/暂与快进快退
            }
        }
        // P2 弹幕设置 overlay 打开（模态，官方弹幕设置子页 overlay 形态）：UP/DOWN 选项间移动、
        // ←→ 切换分组、OK 选中/翻转当前选项并即时生效、BACK/MENU 关闭（回设置面板「弹幕设置」行，
        // closeDanmakuSettingsOverlay）；MENU 吞 UP 防误触弹幕开关（同分享语义）；其余键
        // （OK 已由上案消费/媒体键）一律吞掉——overlay 期间不暂停播放、不 seek、不触发播/暂。
        // 本分支必须先于下方 settingsPanel.isOpen() 分支（overlay 打开时设置面板仍 open）。
        if (dmSettingsOpen) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_DPAD_UP:
                    moveDmFocus(-1);
                    return true;
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    moveDmFocus(1);
                    return true;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    jumpDmGroup(-1);
                    return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    jumpDmGroup(1);
                    return true;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                    activateDmOption();
                    return true;
                case KeyEvent.KEYCODE_BACK:
                    closeDanmakuSettingsOverlay();
                    return true;
                case KeyEvent.KEYCODE_MENU:
                    closeDanmakuSettingsOverlay();
                    menuKeySwallowUp = true;
                    return true;
                default:
                    return true; // 模态吞键：防 OK/←→ 误触播/暂与快进快退
            }
        }
        // TRI-07/06 反馈面板打开：↑↓←→ 原因行循环（跳过分组头/不可聚焦子节点）、
        // OK 由焦点原因行消费（提交）、BACK/MENU 关面板（焦点回来源菜单项）；
        // MENU 吞 UP 防误触弹幕开关（同选项面板语义）；其余键一律吞掉——面板期间
        // 不暂停播放、不 seek、不触发播/暂。本分支先于设置面板/菜单分支（模态最高）。
        if (feedbackPanelOpen) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    moveFeedbackFocus(-1);
                    return true;
                case KeyEvent.KEYCODE_DPAD_DOWN:
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    moveFeedbackFocus(1);
                    return true;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                    return super.onKeyDown(keyCode, event); // 焦点原因行消费（UP 触发点击提交）
                case KeyEvent.KEYCODE_BACK:
                    closeFeedbackPanel();
                    return true;
                case KeyEvent.KEYCODE_MENU:
                    closeFeedbackPanel();
                    menuKeySwallowUp = true;
                    return true;
                default:
                    return true; // 模态吞键：防 OK/←→ 误触播/暂与快进快退
            }
        }
        // P1-3 选项面板打开：↑↓←→ 行循环、OK 由焦点行消费、BACK/MENU 关面板（返回菜单）。
        if (optionPanelOpen) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    moveOptionFocus(-1);
                    return true;
                case KeyEvent.KEYCODE_DPAD_DOWN:
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    moveOptionFocus(1);
                    return true;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                    return super.onKeyDown(keyCode, event); // 焦点选项行消费（UP 触发点击）
                case KeyEvent.KEYCODE_BACK:
                    closeOptionPanel();
                    return true;
                case KeyEvent.KEYCODE_MENU:
                    closeOptionPanel();
                    menuKeySwallowUp = true;
                    return true;
                default:
                    return true; // 面板打开时吞掉其它按键
            }
        }
        // TRI-33 直播「更多」(46) 子面板打开：UP/DOWN 环形选行（901/903，
        // 选中行 requestFocus 高亮）；←→/OK 按选中行分流——901 切换弹幕开关
        // （与 35 同状态/同 toast，面板保持打开刷新行值——官方
        // MoreMenuData$b.T() 开关型不关面板），903 暂停后开反馈页
        // （closeLiveMorePanelSilently 收口后 openHelpFeedback）；BACK/MENU/
        // ESCAPE 关闭并回焦「更多」按钮（closeLiveMorePanel）。其余键一律
        // 吞掉——面板期间不暂停播放、不 seek、不触发播/暂。本分支先于设置面板
        // 分支：直播形态设置面板不可达，亦防 46 面板与 VOD type=9 面板同开串项。
        if (liveMorePanelOpen) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_DPAD_UP:
                    liveMoreSelectedRow = liveMoreNextSelection(liveMoreSelectedRow,
                            keyCode, liveMoreRowCount());
                    focusLiveMoreRow();
                    return true;
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    liveMoreSelectedRow = liveMoreNextSelection(liveMoreSelectedRow,
                            keyCode, liveMoreRowCount());
                    focusLiveMoreRow();
                    return true;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                    // 仅首次 ACTION_DOWN 激活：ACTION_DOWN 自动重复
                    // （getRepeatCount()>0）不得再次翻转开关/重复跳转；
                    // UP/DOWN 行内移动保留自动重复（导航语义）。
                    if (event.getRepeatCount() == 0) {
                        handleLiveMoreConfirm();
                    }
                    return true;
                case KeyEvent.KEYCODE_BACK:
                case KeyEvent.KEYCODE_ESCAPE:
                    closeLiveMorePanel();
                    return true;
                case KeyEvent.KEYCODE_MENU:
                    closeLiveMorePanel();
                    menuKeySwallowUp = true;
                    return true;
                default:
                    return true; // 模态吞键：防 OK/←→ 误触播/暂与快进快退
            }
        }
        // TRI-04/34 902 视频信息浮层打开：BACK/MENU 关浮层并恢复设置面板，其余键吞掉（模态）。
        // MENU 关浮层须置 menuKeySwallowUp（同 option/settings/liveEnded 口径）：否则
        // ACTION_UP 经 onKeyUp handleMenuKey 误触 toggleDanmaku()/hideMenu()。
        if (videoInfoOpen) {
            if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_MENU
                    || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                if (menuCloseNeedsSwallowUp(keyCode)) {
                    menuKeySwallowUp = true;
                }
                closeVideoInfo();
            }
            return true;
        }
        // 设置面板打开：按键全部路由给面板（↑↓ 选行 / ←→ 调整 / OK 确认 / BACK 逐层关 / MENU 关）。
        // 修复旧 bug「OK/DOWN/MENU 唤不出面板」：面板现在有显式入口（5 键菜单/图标行「设置」项 OK），
        // 且控制条隐藏时 DOWN 唤出控制条、MENU 长按唤出控制条。
        // D1（reviewer-5）：层序判断与 dispatchKeyEvent 预路由共用 settingsPanelOwnsKeyInput
        // 纯函数——弹幕 overlay 打开期间面板仍 isOpen（仅 GONE），若本分支独立判断会与
        // 预路由 guard 各持一份真相而漂移；上方更高模态分支已先于本分支全键吞掉，共用
        // 纯函数同时消除评论/预览/结束页与面板同开时的归属歧义（按键归可见高层）。
        if (settingsPanel != null && settingsPanelOwnsKeyInput(settingsPanel.isOpen(),
                dmSettingsOpen, shareOpen, watchPhoneOpen, tvLoginDialogOpen,
                optionPanelOpen, commentPanel != null && commentPanel.isOpen(),
                previewShowing, liveEndedPageShowing, videoInfoOpen)) {
            if (settingsPanel.onPanelKeyDown(keyCode)) {
                if (keyCode == KeyEvent.KEYCODE_MENU) {
                    // 面板用 MENU 关闭时吞掉对应 UP，防止 onKeyUp 误触短按弹幕开关
                    menuKeySwallowUp = true;
                }
                // fix-settings-close-focus：本次按键关闭面板（BACK/MENU）后的确定性焦点
                // 放置——来源项优先 → showMenu 默认兜底，失败安全三件套，绝不悬空 (none)。
                // 注意：onPanelKeyDown 内部已调 settingsPanel.close()，此处面板已关，
                // 直接执行放置（不经其打开态守卫）。
                if (!settingsPanel.isOpen()) {
                    placeSettingsCloseFocus();
                }
                return true;
            }
            return super.onKeyDown(keyCode, event);
        }
        // 封面预览页（GM-038）：OK 进入播放、BACK 返回
        if (previewShowing) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                    // fix-pause-hud P2-2：预览页按播放=显式起播意图——复位暂停标志。
                    // 该复位原在 enterPlayback 内部，但错误态「重试」按钮同走
                    // enterPlayback 且不是起播意图（暂停态重试须保持暂停），故移到
                    // 本显式起播调用点（PREVIEW_PLAY 同口径）。
                    userPaused = false;
                    enterPlayback(); // 焦点在播放按钮上时由按钮点击消费（同路径）
                    return true;
                case KeyEvent.KEYCODE_BACK:
                    finish();
                    return true;
                default:
                    return super.onKeyDown(keyCode, event);
            }
        }
        // 评论面板打开：BACK 关闭面板（焦点回来源菜单项，closeCommentPanel——
        // fix-modal-focus-returns）；其余按键交给面板 RecyclerView 焦点导航
        if (commentPanel != null && commentPanel.isOpen()) {
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                closeCommentPanel();
                return true;
            }
            return super.onKeyDown(keyCode, event);
        }
        // 选集面板焦点内（P2-⑦ 起 VOD/PGC 芯片均可聚焦，本分支对两者都生效）：
        // LEFT/RIGHT 交框架焦点搜索在集间移动（本分支先于 menuVisible 分支，tab 行
        // 不会抢走面板内的左右键）、OK 由焦点芯片消费（点击切集/切季）；UP 确定性回 tab 行；
        // BACK 仅关面板、焦点回当前内容对应 tab；DOWN 保持芯片上（P2-2，见下）。
        if (isEpisodePanelFocusInside()) {
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                // impl-pgc-sections：BACK 关面板，焦点回当前展示内容对应 tab（旧实现硬编码
                // 「选集」tab；系列/花絮现有真实内容，焦点回退须与打开它们的 tab 对齐）。
                collapseEpisodePanel(episodeCollapseTargetTab(panelContentTab, selectedTab));
                return true;
            }
            // P2-⑦ + impl-pgc-sections：面板内 UP 确定性回 tab 行——焦点回当前展示内容对应
            // tab（选集→选集/系列→系列/花絮→花絮）；显式 requestFocus（失败再落回默认焦点搜索）。
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                // TRI-13：播放列表浮层 UP 回「播放列表」入口（行2），不回 tab 行。
                if (playlistOpen) {
                    if (btnMenuPlaylist != null && btnMenuPlaylist.isShown()
                            && btnMenuPlaylist.requestFocus()) {
                        return true;
                    }
                }
                View upTab = panelContentTab == 1 ? btnTabSeries
                        : (panelContentTab == 2 ? btnTabExtras : btnTabEpisodes);
                if (upTab != null && upTab.isShown() && upTab.requestFocus()) {
                    return true;
                }
            }
            // impl-pgc-sections P2-2：芯片行 DOWN 与 UP 对称——保持焦点在芯片上（吞键），
            // 不让框架几何焦点搜索把焦点甩到图标/互动行（旧实现 DOWN 落 super.onKeyDown
            // 跨行跳变，表现为「焦点甩到弹幕」）。芯片行是独立横向焦点带，下方无有意义的
            // 下一行；用户以 UP 回 tab 行、BACK 关面板。
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                return true;
            }
            return super.onKeyDown(keyCode, event);
        }
        // impl-live-end-page：直播结束页终态路由（先于 menuVisible/seek/唤条分支——
        // 终态下 seek/唤条/播暂均无意义）。DPAD 四向交 super.onKeyDown → 焦点视图
        // 框架焦点搜索（直播广场钮 ↔ 推荐卡，见 placeLiveEndFocus/推荐 RV 焦点链）；
        // OK 由焦点条目消费（dispatchKeyEvent isOkRoutedToActivity 对终态返回 false，
        // onKeyUp OK-UP 守卫同口径）；BACK 走既有双次 BACK 退出（handleExitBackKey：
        // 首次提示、再次 finish——退出语义与直播页其它状态一致，返回上一页/直播广场）；
        // MENU 吞键（终态无菜单，防 handleMenuKey 唤条/弹幕开关）。
        if (liveEndedPageShowing) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_BACK:
                    handleExitBackKey();
                    return true;
                case KeyEvent.KEYCODE_MENU:
                    menuKeySwallowUp = true;
                    return true;
                default:
                    return super.onKeyDown(keyCode, event);
            }
        }
        // 控制条可见：BACK 关闭；UP/DOWN 切行（图标行↔进度行↔菜单行↔tab 行，P2-⑥ 严格
        // 逐行不环绕）；LEFT/RIGHT 行内移动；OK 由焦点条目消费（点击执行动作；进度条的
        // OK=播/暂、LEFT/RIGHT=快进快退，由其 OnKeyListener 先行消费、不会到达此处，见
        // wireSeekBarFocusKeys）；MENU 直接关闭
        if (menuVisible) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_BACK:
                    // fix-player-nav P3a：选集面板真实展示时（无论焦点在面板内还是外，如
                    // 焦点停在 tab 行），BACK 的首要职责是关闭模态面板——与
                    // isEpisodePanelFocusInside 分支同语义：关面板吞键、控制条保持可见、
                    // 不喂退出流程。旧实现让「面板展示+焦点在面板外」落入本分支：hideMenu
                    // 顺带收起面板、handleExitBackKey 弹出「再次按返回键退出播放」提示，
                    // 表现为「面板消失但同出退出提示」。关面板后再按 BACK 才回收条+退出
                    // 流程，双次 BACK 退出语义不变。
                    if (isEpisodePanelShown()) {
                        collapseEpisodePanel(episodeCollapseTargetTab(panelContentTab, selectedTab));
                        return true;
                    }
                    // G-08 修复（控制条可见时 BACK 需 3 次才退出）：控制条可见时 BACK = 收控制条
                    // + 启动双次 BACK 退出流程（收条+提示一次完成）。旧行为用一次 BACK 只收控制条
                    // （不出提示、不计退出），再按才出提示、再按才退出——合计 3 次，被实测报告点名
                    // 「多了一次」。官方 ExitToastService 的退出流程是自包含的（提示→退出，无收菜单
                    // 步骤），控制条是非模态 HUD；无模态层打开时 BACK 的首要职责就是喂退出流程。
                    // 同一次按键收控制条既保留「BACK 收控制条」语义，又不额外吃掉一次退出按键。
                    hideMenu();
                    handleExitBackKey();
                    return true;
                case KeyEvent.KEYCODE_DPAD_UP:
                    moveMenuFocusVertical(-1);
                    return true;
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    // P2-⑦：选集面板真实展示且焦点在 tab 行（末行）时，DOWN 把焦点送进芯片
                    // 列表（VOD 芯片 P2-⑦ 起可聚焦，与 PGC 同路径）；面板无可聚焦芯片（空态）
                    // 或焦点不在 tab 行时按常规逐行移动（tab 行+面板收起=边界保持不动，P2-⑥）。
                    // P3：入口按面板内容 tab 分派（focusPanelChipEntry）——系列面板落当前季
                    // 芯片而非首季（旧实现统一 focusEpisodeChipEntry，Integer tag 匹配不到
                    // 系列芯片的 Long tag，永远落首芯片）。
                    if (!(isEpisodePanelShown() && isFocusOnTabRow() && focusPanelChipEntry())) {
                        moveMenuFocusVertical(1);
                    }
                    return true;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    focusMenuButton(-1);
                    return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    focusMenuButton(1);
                    return true;
                case KeyEvent.KEYCODE_MENU:
                    // 控制条可见时 MENU 直接关闭（不走长按计时）
                    hideMenu();
                    menuKeySwallowUp = true;
                    return true;
                default:
                    return super.onKeyDown(keyCode, event);
            }
        }
        // 试看结束引导：BACK 仅关闭引导；退出播放器仍走下方既有双次 BACK 逻辑（行为不变）。
        // 面板/菜单/预览/评论层的 BACK 已在上方逐层消费——面板打开时优先面板。
        if (keyCode == KeyEvent.KEYCODE_BACK && previewEndGuideShowing) {
            hidePreviewEndGuide();
            // fix-modal-focus-returns：试看结束引导是「终端态」纯展示卡——布局
            // focusable=false、onPreviewEnded 不抢焦点（XML 注释「纯展示不抢焦点」），
            // 引导自身从不持焦，关闭不产生「焦点随 GONE 悬空」；且本分支仅在
            // menuVisible=false 时可达（menuVisible 分支的 BACK 已先行消费），此处
            // showMenu() 将是无条件的强弹控制条，违反「BACK 仅关闭引导」既定语义
            // （引导为试看结束终端态：用户只能 OK 去开通或继续 BACK 退出，无菜单语境）。
            // 故只做清焦兜底：确保关闭后无残留焦点持有者（不指向任何已 GONE 视图）；
            // 用户随后 DOWN/MENU/UP 唤出控制条时由既有 showMenu() 路径落焦进度条
            // （直播形态进度行 GONE → 兜底首个可见菜单项，fix-menu-default-seekbar）。
            clearActivityFocus();
            return true;
        }
        // P2-⑧：错误/受限态（center_state 可见且重试/登录按钮可见）按键路由。
        // 旧实现「焦点陷阱」根因：焦点落在状态按钮上（showError/showVipRequired 的
        // requestFocus），UP 无分支承接落到框架被静默吞掉、无落点；DOWN 在 player!=null
        // 时会在错误页上唤出控制条、player==null 时同样被吞——方向键或无反应或行为不一。
        // 现 UP/DOWN 不由本层消费、交回框架焦点搜索——此态下唯一可聚焦目标即状态按钮，
        // 焦点保持原地（重试/登录按钮保持可聚焦可点击；OK 仍由聚焦状态按钮消费：
        // dispatchKeyEvent 的 isOkRoutedToActivity 对 centerState 可见返回 false，契约不变）；
        // BACK 走下方既有双次 BACK 退出流程。加载态（showLoadingOverlay）两按钮均 GONE、
        // 不命中本分支——「缓冲中 DOWN/MENU 唤出控制条」官方语义保留（fix-scrim-block-menu）。
        if (isStateActionButtonVisible()) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                return super.onKeyDown(keyCode, event); // 不吞键不唤条：焦点搜索无其它落点→保持
            }
            // fix-round18-D5：错误/受限态 BACK 显式路由——首按 BACK 同一次按键收状态叠层
            // （hideState：loading_scrim + center_state 收起，重试/登录按钮随之不可见）
            // 并喂退出窗口（handleExitBackKey 出退出提示并起窗，与常规态同一计时源）；
            // 窗口内二按 BACK 退出——此时 centerState 已收 → isStateActionButtonVisible
            // 转假 → 落下方通用 BACK 分支 finish()。合计 2 次有效退出按键，与常规态
            // 「首按提示、二按退出」语义一致，消除 verify-round18 报告的「首个 BACK 被
            // 错误叠层吃掉」路径（首按必有可见效果：叠层收起 + 提示）。
            // 菜单打开时错误态：menuVisible 分支 BACK 先行（收条 + 同款提示），二按落
            // 本分支 hideState + 窗口内退出——合计同样 2 次。加载态两按钮 GONE 不命中
            // 本分支，「缓冲中 DOWN/MENU 唤出控制条」官方语义不变。
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                hideState();
                handleExitBackKey();
                return true;
            }
        }
        // G-08 官方「再次按返回键退出播放」：控制条隐藏时首按 BACK 出提示文案，
        // 窗口内再按才退出播放（回首页）；面板/预览/评论层的 BACK 已在上方逐层消费。
        // 提示→退出判定收敛到 handleExitBackKey()，与「控制条可见时 BACK 收条+提示」共用同一窗口计时。
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            handleExitBackKey();
            return true;
        }
        if (player == null) {
            return super.onKeyDown(keyCode, event);
        }
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                // 焦点在重试按钮上时由按钮消费，不会走到这里。
                // 短按=播/暂（UP 触发）；长按（系统阈值，okLongPressThresholdMs）按设置
                // 「全屏长按【OK】效果」分派：二倍速（默认）→ 按住期间临时二倍速；
                // 一键三连 → 三连（见 handleOkKey/triggerOkLongPress）
                handleOkKey(event);
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                seekRelative(-SEEK_STEP_MS);
                showOverlay();
                scheduleOverlayHide();
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                seekRelative(SEEK_STEP_MS);
                showOverlay();
                scheduleOverlayHide();
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                // P2-⑤：隐藏态 UP/DOWN 都唤出底部控制条（官方 TV 语义：上/下键均可唤出 HUD）。
                // 旧实现只接 DOWN：隐藏态按 UP 落到框架几何焦点搜索，而菜单隐藏时没有任何
                // 可聚焦落点——焦点无落点且按键被静默吞掉（「UP 唤不出控制条、起播后按 UP
                // 焦点无落点」）。showMenu() 内部放置默认焦点（进度条；直播形态进度行 GONE
                // → 兜底首个可见菜单项，fix-menu-default-seekbar），唤出控制条
                // 后焦点有确定落点。取证说明：工作区无 ibili-spec/decoded 与官方
                // dump 可用（已 find 核实），按官方 TV 客户端 UP/DOWN 均唤出控制条的既有
                // 行为对齐；本仓既有注释（:2067「控制条隐藏时 DOWN 唤出控制条」）只记录了
                // DOWN 半边，UP 半边即本缺陷根因。
                showMenu();
                return true;
            case KeyEvent.KEYCODE_MENU:
                // 短按 = 弹幕开/关（屏幕提示）；长按 = 底部控制条
                handleMenuKey(event);
                return true;
            default:
                return super.onKeyDown(keyCode, event);
        }
    }

    /** MENU 的 ACTION_UP 系统派发到 onKeyUp（不经 onKeyDown），在此路由以完成短按/长按判定 */
    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            if (menuKeySwallowUp) {
                menuKeySwallowUp = false;
                return true;
            }
            if (commentPanel != null && commentPanel.isOpen()) {
                return super.onKeyUp(keyCode, event);
            }
            handleMenuKey(event);
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
            if (feedbackLaunchPending || menuVisible || previewShowing || optionPanelOpen || shareOpen
                    || watchPhoneOpen || tvLoginDialogOpen || dmSettingsOpen || liveEndedPageShowing
                    || liveMorePanelOpen
                    || (settingsPanel != null && settingsPanel.isOpen())) {
                // 菜单条目/预览按钮/选项面板/分享面板/TV 登录引导面板/
                // 弹幕设置 overlay/直播「更多」子面板/结束页终态/设置面板：DOWN 已被
                // 路由，UP 交回系统（防终态/面板期间 OK-UP 误触播/暂；结束页 OK 由焦点
                // 条目消费，见 isOkRoutedToActivity；TV 登录面板 OK 由焦点按钮消费；
                // liveMorePanelOpen 漏守卫时 UP 落 handleOkKey → togglePlayPause() +
                // showMenu()，面板仍打开时菜单复活并夺走焦点）
                return super.onKeyUp(keyCode, event);
            }
            if (player != null) {
                handleOkKey(event); // ACTION_UP 分支：短按播/暂、长按恢复原速
                return true;
            }
        }
        return super.onKeyUp(keyCode, event);
    }

    /**
     * OK 键长按阈值（ms）：对齐官方 PlayerKeyEventDelegate——计时通道用
     * {@link ViewConfiguration#getLongPressTimeout()}（系统标准长按阈值，通常
     * 500ms、随设备配置变化），与系统 FLAG_LONG_PRESS 通道（event.isLongPress()）
     * 同源，两通道判定一致。MENU 键长按阈值不变（MENU_LONG_PRESS_MS=500）。
     */
    private long okLongPressThresholdMs() {
        return ViewConfiguration.get(this).getLongPressTimeout();
    }

    /**
     * OK 键短按/长按判定（与 MENU 键同款双通道：系统 FLAG_LONG_PRESS + 计时兜底）。
     * 短按=播/暂；长按按设置面板「全屏长按【OK】效果」分派（官方 PlayerKeyEventDelegate.e()）：
     * 二倍速（默认）→ 按住期间临时二倍速，UP 恢复原速；一键三连 → 一键三连。
     * 官方门控 isPlaying() && !isControllerShowing()：暂停态长按无效；后者由
     * dispatchKeyEvent/isOkRoutedToActivity 路由保证（菜单/面板可见时 OK 由焦点条目消费）。
     */
    private void handleOkKey(KeyEvent event) {
        final int action = event.getAction();
        if (action == KeyEvent.ACTION_DOWN) {
            if (event.isLongPress()) {
                handler.removeCallbacks(okLongPressRunnable);
                if (!okLongPressFired) {
                    okLongPressFired = true;
                    triggerOkLongPress();
                }
            } else if (event.getRepeatCount() == 0) {
                okLongPressFired = false;
                okPressTime = System.currentTimeMillis();
                handler.removeCallbacks(okLongPressRunnable);
                handler.postDelayed(okLongPressRunnable, okLongPressThresholdMs());
            }
        } else if (action == KeyEvent.ACTION_UP) {
            handler.removeCallbacks(okLongPressRunnable);
            if (okLongPressFired) {
                // 仅当长按确实触发过二倍速才恢复倍速并提示；长按三连（效果=一键三连）
                // 不走倍速恢复，避免弹出无关的「倍速已恢复」提示（FAIL#8 适配）。
                if (okSpeedBurst) {
                    restorePlaybackSpeed();
                }
                return;
            }
            if (System.currentTimeMillis() - okPressTime >= okLongPressThresholdMs()) {
                // 按住≥阈值但双通道长按判定均漏判（系统标志与计时兜底都未触发）：
                // 官方 e() 门控 isPlaying()——暂停态无效；效果=一键三连 → 仍按长按
                // 意图触发三连；效果=二倍速 → 吞掉（倍速爆发语义需按住，松手后
                // 已无法成立，与原行为一致）。
                if (PlayerSettingsPanel.getLongPressOkEffect(this) != 1
                        && player != null && player.isPlaying()) {
                    requestOneKeyTriple();
                }
                return;
            }
            // 试看结束引导：短按 OK = 开通会员入口（受限提示+「去登录」；官方按【OK】
            // 打开会员半屏页，自研无支付流程 → 复用既有 VIP 入口，不自造）。
            // 置于 togglePlayPause 之前：引导期间禁止「播完按 OK 从头再播」复活试看段。
            if (previewEndGuideShowing) {
                openVipEntryFromPreviewEnd();
                return;
            }
            // GM-043：试看态短按 OK =「开通超级大会员」提示（官方按【OK】键打开会员
            // 半屏页；自研无会员页 → 显示受限提示+登录入口，登录成功返回后续播）。
            if (vipPreviewActive && vipPreviewOverlay != null
                    && vipPreviewOverlay.getVisibility() == View.VISIBLE) {
                showVipRequired("该内容为大会员专享，当前仅可试看。请登录大会员账号后观看");
                return;
            }
            togglePlayPause();
            showMenu(); // OK 同时唤出底部控制条（验收：OK 唤醒菜单）
        }
    }

    /**
     * 长按 OK 触发（官方 PlayerKeyEventDelegate.e() 语义，FAIL#8 官方长按手势）：
     * - 门控 isPlaying()：官方暂停态长按 OK 无效（e() 首判 !isPlaying → return，
     *   二倍速与三连同受此门控）；官方另一门控 !isControllerShowing() 由
     *   dispatchKeyEvent/isOkRoutedToActivity 路由等价保证（菜单/面板可见时 OK
     *   由焦点条目消费，不会走到这里）；
     * - 官方「倍速不支持 → 三连兜底」分支不适用：本应用 media3 恒支持倍速；
     * - 效果=二倍速（默认，对应官方 5801）→ 按住期间临时 2.0x，UP 恢复原倍速
     *   （官方 k()：burst 起始保存 getSpeed()、setSpeed(2.0f)、松手恢复保存值）；
     * - 效果=一键三连（对应官方 5802）→ 既有三连逻辑（官方 j()：showTripleConnect）。
     */
    private void triggerOkLongPress() {
        // 官方 e() 门控：播放中才响应长按 OK（暂停/播完态无效，两效果同受门控）。
        if (player == null || !player.isPlaying()) {
            return;
        }
        if (PlayerSettingsPanel.getLongPressOkEffect(this) == 1) {
            okSpeedBurst = true;
            player.setPlaybackSpeed(2.0f);
            showHint(getString(R.string.player_hint_longpress_2x));
            return;
        }
        requestOneKeyTriple();
    }

    /**
     * 恢复长按二倍速前的倍速（长按 UP 时；官方 l()「stopLongPressSpeed: restored to …」
     * 语义——恢复 burst 前倍速）。倍速唯一事实源为设置面板持久化值
     * 「playback_speed」（起播应用 + 倍速面板写入同源），burst 期间不变，
     * 故恢复持久化值即官方「恢复起始保存值」。
     */
    private void restorePlaybackSpeed() {
        okSpeedBurst = false;
        if (player == null) {
            return;
        }
        float speed = PlayerSettingsPanel.getPlaybackSpeed(this);
        player.setPlaybackSpeed(speed);
        showHint(getString(R.string.player_hint_speed_restored,
                PlayerSettingsPanel.speedLabel(speed)));
    }

    /** 播/暂停切换（保留既有行为：播完按 OK 从头再播）。 */
    private void togglePlayPause() {
        if (player == null) {
            return;
        }
        // fix-scrim-block-menu：缓冲中（STATE_BUFFERING）isPlaying()==false 但加载
        // 意图仍在（playWhenReady==true）——旧逻辑落入 play() 空转分支，「缓冲中
        // 唤出控制条按暂停」无效（用户感知「按了没反应」）。改以 playWhenReady
        // 判定播放意图（切换即 pause()，media3 会暂停加载器、再次 play() 恢复）；
        // STATE_ENDED 排除在外——保留「播完按 OK 从头再播」既有语义。
        boolean playIntent = player.getPlayWhenReady()
                && player.getPlaybackState() != Player.STATE_ENDED;
        if (player.isPlaying() || playIntent) {
            // fix-stall-respect-pause：手动暂停记录用户意图——停滞重取（prepareSource/
            // prepareDash）落地时保持暂停，不得自动续播覆盖用户操作
            userPaused = true;
            player.pause();
        } else {
            long dur = player.getDuration();
            if (dur > 0 && dur != C.TIME_UNSET
                    && player.getCurrentPosition() >= dur - 500) {
                player.seekTo(0); // 播完后按 OK 从头再播
            }
            // fix-stall-respect-pause：手动播放清除暂停意图（含播完重播路径）
            userPaused = false;
            player.play();
        }
        updatePlayStateIcon();
        showOverlay();
        scheduleOverlayHide();
        // fix-overlay-auto-hide：播/暂切换后重排控制条自动隐藏（常规暂停同样 3s 收起，
        // 与叠层同语义）。
        scheduleMenuAutoHide();
    }

    /**
     * MENU 键：短按触发 onShortPress（弹幕开关/关菜单），长按（≥500ms）触发控制条。
     * DOWN(repeat=0) 起计时；UP 取消计时，未达阈值按短按处理。
     */
    private void handleMenuKey(KeyEvent event) {
        final int action = event.getAction();
        if (action == KeyEvent.ACTION_DOWN) {
            if (event.isLongPress()) {
                // 系统已判定长按（FLAG_LONG_PRESS：input --longpress / 遥控器按住超过系统阈值）
                handler.removeCallbacks(menuLongPressRunnable);
                if (!menuLongPressFired) {
                    menuLongPressFired = true;
                    toggleMenu();
                }
            } else if (event.getRepeatCount() == 0) {
                // 兜底：对不发送 FLAG_LONG_PRESS 的遥控器做计时长按检测
                menuLongPressFired = false;
                handler.postDelayed(menuLongPressRunnable, MENU_LONG_PRESS_MS);
            }
        } else if (action == KeyEvent.ACTION_UP) {
            handler.removeCallbacks(menuLongPressRunnable);
            if (menuLongPressFired) {
                return; // 长按已处理
            }
            if (menuVisible) {
                hideMenu();
            } else {
                toggleDanmaku();
            }
        }
    }

    /** 相对当前位置 seek，结果夹在 [0, duration]；未装载媒体（IDLE）时不响应。 */
    private void seekRelative(long deltaMs) {
        if (player == null || player.getPlaybackState() == Player.STATE_IDLE) {
            return;
        }
        long target = player.getCurrentPosition() + deltaMs;
        if (target < 0) {
            target = 0;
        }
        long dur = player.getDuration();
        if (dur > 0 && dur != C.TIME_UNSET && target > dur) {
            target = dur;
        }
        player.seekTo(target);
        // fix-resume-armed S3：用户手动 seek=位置已被用户接管——立即消费续播点
        // （置 resumeSeekApplied、清零 resumePositionMs）：迟到的 1Hz tick 重试不得
        // 把用户快进/快退拽回旧续播点。消费后 recordLocalHistory 按用户 seek 后的
        // 位置正常记录（M2 防御③不再拦截）。
        resumeSeekApplied = true;
        resumePositionMs = 0;
        if (danmakuView != null) {
            danmakuView.hardSync(target); // seek 后弹幕立即对齐（不等下一秒 tick）
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        // singleTop 复用：换 bvid/ep_id/live_room_id 重新走播放流程
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent == null) {
            return;
        }
        String newType = intent.getStringExtra(EXTRA_TYPE);
        String newBvid = intent.getStringExtra(EXTRA_BVID);
        long newEpId = longExtra(intent, EXTRA_EP_ID);
        long newSeasonId = longExtra(intent, EXTRA_SEASON_ID);
        long newLiveRoomId = longExtra(intent, EXTRA_LIVE_ROOM_ID);
        if (newLiveRoomId <= 0) {
            newLiveRoomId = longExtra(intent, EXTRA_ROOM_ID);
        }
        // DLNA 投屏直链（DlnaCastService 二次推流复用本 Activity 时注入）
        String newPlayUrl = intent.getStringExtra(EXTRA_PLAY_URL);
        // DEF-1 特判：cast 意图 + 同一验证过的直链 URL（singleTop 复用、
        // 控制点对同内容再次推 Play）——不按 changed=false 早退，改为
        // resume/replay 语义（IDLE/ENDED → replay，否则 resume）。下方
        // changed=false 早退整体保留：它保护非 cast 的同内容重入不重置
        // 进度，不得动。主路径是 DlnaCastService 桥接直达 castPlay；本
        // 分支兜底「桥未 attach 而 Activity 存活」时服务侧回落 launchPlayer
        // 的竞态窗口。
        if (newPlayUrl != null && newPlayUrl.equals(directPlayUrl)) {
            android.util.Log.i(TAG,
                    "onNewIntent: cast same-url play intent -> resume/replay");
            handler.post(this::resumeOrReplayDirectUrl);
            return;
        }
        String newServerChatTitle = intent.getStringExtra(EXTRA_LIVE_CHAT_TITLE);
        String newServerPopularityText = intent.getStringExtra(EXTRA_LIVE_POPULARITY_TEXT);
        boolean newIsLive = TYPE_LIVE.equals(newType) || newLiveRoomId > 0;
        boolean changed = newIsLive != isLive
                || (newIsLive && newLiveRoomId != roomId)
                || (newIsLive && !java.util.Objects.equals(newServerChatTitle, serverChatTitle))
                || (newIsLive && !java.util.Objects.equals(newServerPopularityText, serverPopularityText))
                || (!newIsLive && !TextUtils.isEmpty(newBvid) && !newBvid.equals(bvid))
                || (newEpId > 0 && newEpId != epId)
                // 投屏直链 URL 变化（含 VOD/直播 → 直链、直链 → VOD 的模式切换；
                // 直链模式下 bvid 恒 null，VOD 新意图经上方 bvid 子句判变）
                || (newPlayUrl != null && !newPlayUrl.equals(directPlayUrl));
        if (!changed) {
            return;
        }
        android.util.Log.i(TAG, "onNewIntent: live=" + newIsLive + ", room=" + newLiveRoomId
                + ", bvid=" + newBvid + ", ep=" + newEpId);
        isLive = newIsLive;
        roomId = newLiveRoomId;
        // 卡片 live_ext 透传随换内容复位（同房间换卡亦更新，防旧标题残留）。
        serverChatTitle = newServerChatTitle;
        serverPopularityText = newServerPopularityText;
        bvid = newBvid;
        epId = newEpId;
        // DLNA 投屏：直链 URL 随新意图复位（null=退出直链模式，VOD/直播流程接管）
        directPlayUrl = newPlayUrl;
        // PGC 选集复位：清旧季剧集列表、收起面板（新内容由 startPlaybackFlow 按新 season_id 重拉）
        seasonId = newSeasonId;
        pgcEpisodes = null;
        pgcEpisodesLoadedSeason = 0;
        pgcEpisodesFetching = false;
        // fix-pgc-cid-stale：换内容复位 currentCid（与 switchToSeason 同口径）。缺复位时
        // 同季「正片→花絮」onNewIntent 会残留上一片 cid：locatePgcEpisode 的 cid 兼容回退
        // 拿旧 cid 在主 episodes 里误命中旧集（实测 current=0、花絮按正片起播、下一集跳
        // 正片 E2）。清 0 后回退跳过、花絮走 findEpisodeInSection 兜底。清零安全性核查：
        // ①VOD 换片 self-heal——fetchView 回调先置 currentCid，playurl/弹幕/历史等 cid
        // 消费点均在 view 回调之后或带 cid>0 闸门；②同内容重复进入 changed=false 提前
        // return，复位不执行；③历史上报/查询 cid<=0 短路或回退同 bvid 最新条（中性）；
        // ④fallbackToDurl/scheduleVodOnlineFetch 等调用点均在 cid 确定后触发。
        currentCid = 0;
        // 线路：换内容复位旧直播线路列表（新内容取流后重建）；line_index 持久化保留
        // （官方直播/VOD 共用同一值，换源后按新候选数钳制）。
        currentLivePlayInfo = null;
        currentLineCount = 2;
        invalidateRestoreIntents();
        lineSwitchRestartPending = false;
        // fix-accept-reset：换内容复位源支持档——新内容 playurl 回写前的窗口期（含切
        // 投屏直链：不经 playurl 请求、无其它复位点）面板对未知退回全 6 档，不显示旧源档位。
        sourceAcceptQuality = null;
        // OGV 批：切内容复位季详情缓存（旧内容数据不得残留）
        pgcSeasonDetail = null;
        // fix-interact-state-reset：换片复位互动状态——落地字段注释「换内容/动作后置
        // -1 强刷」的约定。缺复位时 refreshInteractionState 拉取失败（静默）会残留
        // 上一片的「已点赞/已收藏/已投币」展示；且 likeState=1 残留会让下一次点击
        // 对未点赞视频误发 like_cancel。resolvedUpperMid 同属换内容即失效（owner.mid
        // 逐视频解析，见 ensureAid），一并置 -1 由新内容的 view 请求重解析。
        likeState = -1;
        favState = -1;
        coinHad = -1;
        interactStateAid = -1;
        // impl-follow-tv-auth：换内容复位追番状态（与 likeState/favState 同构）——
        // followState=-1（未知→「追番」，不误报已追；新季 user_status.follow 由
        // schedulePgcEpisodeFetch 重拉回填）+ followInProgress=false（在途旧季请求的
        // 响应携带 reqSeason 过期判定在 followResultCallback 丢弃、自身不复位标志——
        // 若换内容时不复位，旧请求在途期间切内容会让新内容的防重入闸门永久卡死）
        // + followTouchedSeason=-1（新季初始化回填闸门）+ 文案按新内容复位
        // （pgcSeasonDetail 已置 null → type 未知 →「追番」）。可见性由下方
        // applyMenuVisibilityForContent 按新内容形态重判（同一调用链）。
        followState = -1;
        followInProgress = false;
        followTouchedSeason = -1;
        updateFollowLabel();
        // impl-live-booking：换内容复位开播提醒状态（与 followState 同构）——
        // liveRoomUid=0 / liveStreamingConfirmed=false（菜单开播提醒项 GONE，待新
        // 房间信息到达由 startLiveFlow 回调重判）+ liveBooked=false（默认「开播提醒」，
        // 不误报已预约；无服务端初始状态源，见 BiliClient.tvLiveBooking 注释）
        // + liveBookingInProgress=false（在途旧房间请求的响应携带 reqRoom 过期判定
        // 在 liveBookingResultCallback 丢弃、自身不复位标志——若换内容时不复位，
        // 旧请求在途期间切内容会让新内容的防重入闸门永久卡死）+ liveBookingReqRoom=-1
        // + 文案复位（updateLiveBookingLabels）。
        liveRoomUid = 0;
        liveStreamingConfirmed = false;
        liveBooked = false;
        liveBookingInProgress = false;
        liveBookingReqRoom = -1;
        updateLiveBookingLabels();
        // fix-coin-stale-refresh：换内容自增代际并移除待执行的投币延迟校正任务——
        // 旧内容排期的校正与在途校正响应（代际校验失败）整体作废，不污染新内容状态。
        interactRefreshGen++;
        handler.removeCallbacks(coinCorrectionRefreshTask);
        resolvedUpperMid = -1;
        // impl-share：切内容同步关闭分享面板（旧内容的分享 URL/二维码不得残留）
        if (shareOpen) {
            shareOpen = false;
            shareReturnFocus = null;
            if (shareOverlay != null) {
                shareOverlay.setVisibility(View.GONE);
            }
            clearActivityFocus();
        }
        // impl-watch-on-phone：切内容同步关闭用手机看面板（旧房间的二维码/链接不得残留）
        if (watchPhoneOpen) {
            watchPhoneOpen = false;
            watchPhoneReturnFocus = null;
            if (watchPhoneOverlay != null) {
                watchPhoneOverlay.setVisibility(View.GONE);
            }
            clearActivityFocus();
        }
        // TRI-07/06：切内容同步关闭反馈面板并作废在途拉取/提交（旧内容的迟到
        // 响应经 feedbackGen 守卫丢弃，不更新新内容面板）；不回菜单焦点（换内容
        // 后由起播流程收敛焦点），仅隐藏面板 + 复位提交闸门。
        if (feedbackPanelOpen) {
            feedbackPanelOpen = false;
            feedbackSubmitting = false;
            feedbackReturnFocus = null;
            feedbackKind = 0;
            if (feedbackPanelOverlay != null) {
                feedbackPanelOverlay.setVisibility(View.GONE);
            }
            if (feedbackPanelList != null) {
                feedbackPanelList.removeAllViews();
            }
            clearActivityFocus();
        }
        // TRI-33：切内容收口直播「更多」子面板（旧房间面板不得残留到新内容；
        // 不回焦——换内容后由起播流程收敛焦点，同反馈面板口径）。
        closeLiveMorePanelSilently();
        feedbackGen++;
        if (episodePanel != null) {
            episodePanel.setVisibility(View.GONE);
        }
        // impl-pgc-sections P2-1 + P0-1：换内容复位 tab 高亮到「选集」+ 清面板内容态 +
        // 作废在途系列切季。旧实现 selectedTab 仅 :746 初始化、换内容不复位 → 切到另一部
        // 番剧时 tab 高亮残留在上次「系列/花絮」视图（P2-1）。seasonSwitchGen++ 作废切季
        // 在途请求（其 onSuccess 代际守卫丢弃，不污染新内容）。
        selectedTab = 0;
        panelContentTab = -1;
        seasonSwitchGen++;
        updateTabSelectedStates();
        long aidExtra = longExtra(intent, EXTRA_AID);
        resolvedAid = aidExtra > 0 ? aidExtra : -1;
        aidWaiters.clear();
        aidResolving = false;
        // fix-aid-and-uploader 缺陷1：upperMid 补齐在途标志一并复位（旧补齐的晚到响应
        // 由 fillUpperMidByAid 的 aid 过期守卫整体丢弃，不会误清新内容的在途标志）
        upperMidFilling = false;
        liveFlvAttempted = false;
        liveFlvBackupTried = false;
        liveHlsAttempted = false;
        videoDurationSec = 0;
        danmakuAccum.clear();
        fetching = false;
        // P2-6：切内容重置在线人数态（旧内容行隐藏；新 cid 起播后重新拉取）。
        // 同步清文本（同 tvLiveHot 口径）：只 GONE 不清文本时，applyOnlineDisplay
        // 以陈旧文本复显会让新内容短暂复现上一视频在线人数。
        vodOnlineFetchedCid = -1;
        if (tvPlayerOnline != null) {
            tvPlayerOnline.setText("");
            tvPlayerOnline.setVisibility(View.GONE);
        }
        // fix-aid-and-uploader 缺陷2：切内容立即清空顶栏信息行各字段。旧实现只在新
        // 数据到达时更新（updateTopInfo/updateTopInfoPgc），UGC→PGC 切换时顶栏 UP 行
        // （tvPlayerUp，VOD 专属）残留上一个视频的 UP 名——PGC 路径从不调 updateTopInfo，
        // updateTopInfoPgc 也不清它。此处清空后由新内容数据到达按类型填充（VOD：集数/
        // 评分/UP 名；PGC：集数/评分，UP 行恒隐藏，见 updateTopInfoPgc），加载窗口期
        // 顶栏显官方空态（整行隐藏，updateSubTitleVisibility 判定）。
        if (tvPlayerUp != null) {
            tvPlayerUp.setText("");
            tvPlayerUp.setVisibility(View.GONE);
        }
        if (tvPlayerEpisode != null) {
            tvPlayerEpisode.setText("");
            tvPlayerEpisode.setVisibility(View.GONE);
        }
        if (tvPlayerScore != null) {
            tvPlayerScore.setText("");
            tvPlayerScore.setVisibility(View.GONE);
        }
        // impl-live-info-block：切内容复位信息块——旧房间的标题/分区/人气不得残留
        // 进新内容；liveInfoLoaded=false → 块保持 GONE（空块守卫），直到新内容
        // startLiveFlow 数据到达再置 true。直播→VOD/PGC 时本复位 + 下方
        // applyMenuVisibilityForContent → applyLiveInfoBlockUi 的逆操作（B 表控件
        // 恢复 VISIBLE + 信息块 GONE）共同保证双向复位完整（REPORT §6.2）。
        liveInfoLoaded = false;
        if (tvLiveTitle != null) {
            tvLiveTitle.setText("");
        }
        if (tvLiveArea != null) {
            tvLiveArea.setText("");
            tvLiveArea.setVisibility(View.GONE);
        }
        if (tvLiveHot != null) {
            tvLiveHot.setText("");
            tvLiveHot.setVisibility(View.GONE);
        }
        if (vLiveHotDivider != null) {
            vLiveHotDivider.setVisibility(View.GONE);
        }
        // impl-live-chat-title：切内容复位聊天列标题为本地保底（旧房间服务端标题
        // 不得残留；新房间数据到达由 applyLiveChatTitle 重填）。
        if (liveChatTitle != null) {
            liveChatTitle.setText(R.string.player_live_chat_title);
        }
        updateSubTitleVisibility();
        if (commentPanel != null && commentPanel.isOpen()) {
            commentPanel.close();
        }
        // fix-modal-focus-returns：切内容作废评论面板来源焦点记录——切内容的收焦由下方
        // hideMenu/清焦路径处理，旧内容的菜单项不可信，不做来源回退。
        commentOpenedFromMenu = false;
        commentReturnFocus = null;
        if (danmakuView != null) {
            danmakuView.setItems(null);
        }
        if (liveBadge != null) {
            liveBadge.setVisibility(isLive ? View.VISIBLE : View.GONE);
        }
        // 切房间/切内容：关闭旧直播弹幕 WS（间隔纪律由 client 内部保证），清理列表
        stopLiveDanmaku();
        // impl-live-end-page：切内容复位结束页——旧房间结束态（终态标志/重试预算/
        // 标题缓存/推荐卡）不得带入新内容；置 GONE 后持焦由下方 hideMenu/清焦路径
        // 与框架 GONE 失焦双保险清掉。直播→直播换房间同样经本复位（结束页不残留）。
        resetLiveEndedPage();
        // 直播 ⇄ VOD 切换：DanmakuView 在墙上时钟（直播）与播放器时钟（VOD）间切换
        if (danmakuView != null) {
            danmakuView.setLiveMode(isLive);
        }
        if (liveDanmakuOverlay != null) {
            liveDanmakuOverlay.setVisibility(View.GONE); // 聊天列表默认关（入口已移除）
        }
        // impl-live-menu：切内容（直播 ⇄ VOD/PGC 互切）同步应用菜单形态——新形态先于
        // 菜单收起路径生效：menuVisible 时下方 hideMenu() 收起旧菜单并清焦，不会出现
        // 焦点残留到已 GONE 项；showMenu 默认焦点=进度条（直播形态进度行 GONE →
        // menuDefaultFocusTarget 兜底首个可见菜单项=行1 弹幕，fix-menu-default-seekbar）。
        applyMenuVisibilityForContent();
        String title = intent.getStringExtra(EXTRA_TITLE);
        if (directPlayUrl != null && TextUtils.isEmpty(title)) {
            title = intent.getStringExtra(EXTRA_PLAY_TITLE); // 投屏模式标题（与 onCreate 同口径）
        }
        if (!TextUtils.isEmpty(title)) {
            titleView.setText(title);
        } else {
            // P2-3：换内容复位顶栏标题——旧实现仅 EXTRA_TITLE 非空时 set，否则上一
            // 内容的标题残留进新内容页（实测 VOD 标题残留到随后播放的 PGC 花絮页；
            // 顶栏信息行/直播信息块已在上方复位，独缺此标题）。宁空勿旧：清空后由
            // 新内容数据到达回填（PGC：剧集定位/花絮定位 refillTopTitleFromEpisode；
            // VOD：fetchView 回调按 data.title 重设）。
            titleView.setText("");
        }
        // fix-scrim-block-menu：切内容先收起旧控制条/菜单态——menuVisible 残留为真
        // 会让 syncStateOverlayBars 在新视频加载态跳过收起两栏，旧菜单浮在遮罩上。
        // 复用 hideMenu 语义（GONE + 清焦 + 收选集面板），与「BACK 收条」一致。
        if (menuVisible) {
            hideMenu();
        } else {
            // fix-coin-label-and-menu-focus O3：菜单未开时切内容也可能有焦点残留持有者
            // （底栏 300ms alpha 淡出窗口——「不可见但可聚焦」态 / 晚到数据抢焦到的隐藏
            // 芯片 / 旧菜单按钮）。新内容从干净焦点态起步：清掉残留焦点，showMenu 的
            // 默认焦点（进度条；直播兜底首个可见菜单项，fix-menu-default-seekbar）不再被
            // 上一内容的残留持有者干扰（round23「切换后首次
            // 开菜单焦点落图标行」的残留来源之一）。菜单隐藏态焦点本就该无处持有
            // （与 hideMenu 的 clearActivityFocus 同语义），清除无副作用。
            clearActivityFocus();
        }
        // P0 修复防御：切内容时同步图标行 focusable 与 overlay 态——overlay 已关闭时确保
        // 恢复（防异常路径泄漏「永久不可聚焦」）；overlay 仍打开时保持屏蔽（焦点守卫延续）。
        setIconRowFocusableDuringOverlay(!dmSettingsOpen);
        // fix-resume-server-history：换内容复位服务端同步代际/上报去重/周期任务——
        // 旧内容的在途历史响应按代际校验整体作废；新内容经 fetchView 回调重新拉取
        // 并重新排定上报任务（直播/PGC 新内容则不读不报，任务已移除）
        historySyncGen++;
        historyFetchIssuedGen = -1;
        lastReportedHistorySec = 0;
        // card/view_v2：换内容自增代际作废在途拉取，并清已拉标记/存字段
        viewV2Gen++;
        viewV2IssuedKey = null;
        lastViewV2Card = null;
        handler.removeCallbacks(historyReportTick);
        // fix-resume-playback：换内容复位并按新内容重算续播点（与 onCreate 同口径——
        // 仅 VOD UGC；直播/试看/PGC 不续播）。computeResumePosition 内部同步复位
        // resumeSeekApplied，新内容的首次 READY 方可消费新续播点。
        computeResumePosition(intent);
        if (directPlayUrl != null) {
            startDirectUrlFlow();
        } else {
            startPlaybackFlow();
        }
    }

    /** “去登录”登录成功返回：重建播放器（数据源带上 Cookie）并续播。 */
    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        // reviewer-39 #2：903 返回不重建播放器，但必须恢复焦点（直播
        // 静默收口丢弃了 liveMoreReturnFocus、菜单已 hideMenu；设置
        // 路径面板已 close）——按来源恢复，任意 resultCode 均恢复。
        if (requestCode == REQ_FEEDBACK) {
            restoreFeedbackReturnFocus();
            return;
        }
        if (requestCode != REQ_LOGIN || resultCode != RESULT_OK) {
            return;
        }
        android.util.Log.i(TAG, "login ok via vip prompt: rebuilding player with cookie");
        // fix-resume-server-history：登录成功后放行服务端历史重拉——登录前的拉取被
        // 登录闸门拦截（onError 静默降级），登录态就绪后按本代重新发起（周期上报
        // 任务本就在每次 tick 重判 isLogin，无需重置）
        historyFetchIssuedGen = -1;
        if (player != null) {
            if (playerView != null) {
                playerView.setPlayer(null);
            }
            player.release();
            player = null;
        }
        buildPlayer();
        // fix-resume-multi-p（D7）：登录返回重建播放流程前重判续播点——resumeTargetCid/
        // 续播点在首轮 view 回调已消费（清零），不重判则重建后 currentCid 回落 P1 而
        // 目标分 P 丢失（多 P 历史卡经 VIP 登录路径跨 P）。getIntent() 为最新 Intent
        // （onNewIntent 已 setIntent），EXTRA_CID/进度 extra 仍在；本地历史经 onPause
        // 的 recordLocalHistory 已补报至最新位置，重判得到用户当前位置而非旧值。
        // 未消费态（预览期登录）重判无损；直播/PGC 在 computeResumePosition 入口拦截，
        // 非登录路径不经过本方法，行为不变。
        computeResumePosition(getIntent());
        startPlaybackFlow();
    }

    // ---------------------------------------------------------------- 生命周期与音频焦点

    @Override
    protected void onResume() {
        super.onResume();
        if (danmakuView != null) {
            danmakuView.setPaused(false);
        }
        // 直播弹幕：回前台恢复连接（onPause 已关闭；token 有缓存不会重复打接口）
        if (isLive && liveDanmakuWanted && danmakuEnabled) {
            startLiveDanmaku();
        }
        requestAudioFocus();
        // impl-live-menu：直播广场跳转返回后的焦点恢复（菜单仍开 → 焦点交还来源项
        // 「直播广场」；见 restoreMenuFocusAfterLiveSquareReturn）。
        if (liveSquareReturnFocusPending) {
            liveSquareReturnFocusPending = false;
            restoreMenuFocusAfterLiveSquareReturn();
        }
        // fix-tv-login-cta：「去登录」跳登录页返回后的焦点恢复（面板打开时菜单已收起 →
        // showMenu + 焦点回「追番」，TV 登录完成后用户可直接再按 OK 追番；见
        // restoreFocusAfterTvLoginReturn）。
        if (tvLoginGoReturnFocusPending) {
            tvLoginGoReturnFocusPending = false;
            restoreFocusAfterTvLoginReturn();
        }
        // reviewer-39 #2：903 返回焦点恢复兜底（onActivityResult 已消费时
        // feedbackLaunchPending 为 false，本分支空操作；未收到结果回调的
        // 异常路径在此恢复，避免焦点悬空 (none)）。
        if (feedbackLaunchPending) {
            restoreFeedbackReturnFocus();
        }
        // impl-live-end-page：结束页态下从直播广场返回（结束页「直播广场」钮跳转，
        // 未置 liveSquareReturnFocusPending——菜单钮 GONE 非来源）→ 焦点收回结束页
        // 首个可聚焦项（直播广场钮），保证 OK 有确定消费者。
        if (liveEndedPageShowing) {
            placeLiveEndFocus();
        }
        // fix-overlay-auto-hide：onPause 已移除自动隐藏回调——回前台若控制条仍可见
        // （如直播广场跳转返回）重排计时，避免回前台后控制条常显。
        if (menuVisible) {
            scheduleMenuAutoHide();
        }
    }

    @Override
    protected void onPause() {
        // fix-overlay-auto-hide：退后台移除控制条自动隐藏回调（回前台 onResume 重排）
        handler.removeCallbacks(menuHideRunnable);
        // 进入后台：暂停播放并释放音频焦点，杜绝后台出声；弹幕同步停帧
        if (danmakuView != null) {
            danmakuView.setPaused(true);
        }
        // 直播弹幕 WS：退到后台即断开（不重连，省电/防风控）；回前台由 onResume 恢复
        closeLiveDanmakuConnection();
        // H-1：退后台前保存续播点（本地历史进度条/「看到第X集」数据源）
        recordLocalHistory();
        // fix-resume-server-history：退后台前向服务端补报当前进度（TV/手机多端同步；
        // fire-and-forget——失败仅日志，不影响退后台）。周期任务保持排定：后台期间
        // 位置冻结由秒数去重挡住重复上报，回前台位置前进后自然恢复上报
        reportHistoryProgressNow();
        pauseForLifecycle("onPause");
        abandonAudioFocus();
        super.onPause();
    }

    @Override
    protected void onStop() {
        // fix-overlay-auto-hide：双保险——onPause 已移除，此处防漏排路径
        handler.removeCallbacks(menuHideRunnable);
        // 兜底：确保进入后台时已暂停（onPause 已处理，双保险）。
        // 回到前台不自动续播，由用户按 OK 恢复，避免自动重播循环
        pauseForLifecycle("onStop");
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        // TRI-07/06：作废反馈面板在途回调（迟到响应经代际守卫丢弃，不更新已销毁面板）
        feedbackGen++;
        feedbackPanelOpen = false;
        feedbackSubmitting = false;
        // TRI-33：直播「更多」子面板收口（不回焦，Activity 正在销毁）
        liveMorePanelOpen = false;
        liveMoreDanmakuValue = null;
        liveMoreReturnFocus = null;
        feedbackLaunchPending = false;
        feedbackLaunchFromSettings = false;
        feedbackLaunchReturnFocus = null;
        if (liveMorePanelOverlay != null) {
            liveMorePanelOverlay.setVisibility(View.GONE);
        }
        // DLNA 投屏：注销控制点桥（服务侧持本 Activity 引用；漏 detach=泄漏
        // + 对已释放播放器的指令。detach 按实例匹配，误删不了新实例）
        CastPlaybackBridge.get().detach(castController);
        handler.removeCallbacksAndMessages(null);
        // fix-overlay-auto-hide：显式双保险（上一行 removeCallbacksAndMessages(null) 已
        // 覆盖；与 historyReportTick 显式 removeCallbacks 同口径，防未来重排遗漏）
        handler.removeCallbacks(menuHideRunnable);
        // P0 修复防御：销毁前恢复图标行 focusable（不留状态泄漏到视图复用/重建路径）。
        // 注：上方 removeCallbacksAndMessages(null) 已移除 overlay 打开时 post 的焦点守卫，
        // 不会有 post 在销毁后把焦点拉回。
        setIconRowFocusableDuringOverlay(true);
        abandonAudioFocus();
        // 直播弹幕：退出页面关闭 WS + 取消心跳 + 打印请求统计（风控记录）
        if (liveDanmakuClient != null) {
            android.util.Log.i(TAG, "live danmaku final stats: "
                    + liveDanmakuClient.statsLine());
        }
        stopLiveDanmaku();
        if (danmakuView != null) {
            danmakuView.shutdown();
        }
        if (commentPanel != null) {
            commentPanel.shutdown();
        }
        // H-1：退出播放器前兜底保存续播点（onPause 已记录；此处覆盖异常退出路径。
        // 必须在 player.release() 之前读取播放位置）
        recordLocalHistory();
        // fix-resume-server-history：停周期上报任务 + 退出前补报当前进度（TV/手机
        // 多端同步；fire-and-forget——失败仅日志不影响退出）。须在 player.release()
        // 之前读取播放位置；顶部 removeCallbacksAndMessages(null) 已清除本任务，
        // 此处 removeCallbacks 为显式双保险（与补报同点收口，防未来重排遗漏）
        handler.removeCallbacks(historyReportTick);
        reportHistoryProgressNow();
        if (player != null) {
            if (playerView != null) {
                // impl-4k-surface-view：playerView 字段统一指向当前活动实例（4K 时
                // 为画布外 SurfaceView 新实例，否则为画布内原实例）——setPlayer(null)
                // 即解绑活动实例；另一侧实例从未绑定 player，无双实例泄漏。
                playerView.setPlayer(null);
            }
            // impl-4k-stutter-hint：摘除掉帧统计监听（tick 已由上方
            // removeCallbacksAndMessages(null) 清除；release 后不再有误投递风险）
            player.removeAnalyticsListener(stutterAnalyticsListener);
            player.release();
            player = null;
        }
        // impl-4k-surface-view：SurfaceView 模式 enter/exit 一对的收尾——还原三层
        // 背景原值（异常回退路径已还原时本调用空操作；正常退出窗口随 Activity
        // 销毁，还原仅为对称与防御）。
        restoreSurfaceViewBackgrounds();
        super.onDestroy();
    }

    /** 进入后台时暂停；仅在确实处于播放/待播态时调用并记录日志。 */
    private void pauseForLifecycle(String reason) {
        if (player == null) {
            return;
        }
        if (player.isPlaying() || player.getPlayWhenReady()) {
            android.util.Log.i(TAG, reason + ": pausing playback (background)");
            player.pause();
        }
    }

    /**
     * fix-resume-armed M2 防御③（纯逻辑，JVM 可单测）：本轮续播点尚未消费
     * （resumePositionMs&gt;0 且 !resumeSeekApplied）——真正 seek 还没发生，播放器
     * 可能仍停在 0 附近（或时长未知等待 READY），此时回写当前小 position 会把既有
     * 进度污染成小值（真机次生问题：从头播 2s 把既有 48s 回写成 2s）。消费后
     * （seek 成功或按规则放弃）返回 false——正常记录不受影响。
     *
     * @param resumePositionMs  当前未消费的续播点（ms，&lt;=0=无续播点）
     * @param resumeSeekApplied 续播点是否已消费
     * @return true = 保留既有进度，不用当前小 position 覆盖
     */
    static boolean shouldDeferRecordForPendingResume(long resumePositionMs,
                                                     boolean resumeSeekApplied) {
        return resumePositionMs > 0 && !resumeSeekApplied;
    }

    /**
     * fix-resume-armed M2 防御④（纯逻辑，JVM 可单测）：刚起播且显著小于既有进度
     * → 保留旧值。判据（不引入新魔法数字）：posSec &lt; {@link #RESUME_MIN_PROGRESS_SEC}
     * （复用续播阈值作「起播不足 5s」口径——与「&lt;5s 视为未看」同源）且既有进度大于
     * 本次 position。覆盖续播点已失效/未消费但播放器实际从 0 起播的场景（如旧路径
     * seek 被静默丢弃后的重入）。posSec&lt;=0 由防御②处理（保留旧值），本函数对非正
     * 值返回 false；posSec&gt;=5s 视为真实新观看，正常记录。
     *
     * @param posSec              本次播放位置（秒）
     * @param existingProgressSec 既有记录进度（秒，无记录=0）
     * @return true = 保留既有进度
     */
    static boolean shouldDeferRecordForSmallRestart(long posSec, long existingProgressSec) {
        return posSec > 0 && posSec < RESUME_MIN_PROGRESS_SEC
                && existingProgressSec > posSec;
    }

    /**
     * H-1（fix-live-follow-hist 整合）：本地观看历史记录（未登录时历史页由
     * {@link LocalHistoryStore} 渲染——官方 off_histfav.xml 未登录态=登录覆盖层+本地历史卡）。
     *
     * <p>调用时机：真实起播/恢复播放（onIsPlayingChanged）、退后台（onPause）、
     * 退出播放器（onDestroy，player.release 之前）。同 bvid#cid 去重置顶，
     * 重复调用仅刷新 viewAt/progress，无副作用。</p>
     *
     * <p>fix-resume-history-overwrite 防 0 覆盖（真机间歇性「续播失败从头播」根因2）：
     * ① 仅「本次确实装载/播放过」才记录——封面预览页（历史卡进入未真正起播）
     * player 未 prepare（STATE_IDLE）或未创建（null），此时退出不得写记录；
     * ② 本次 position <=0（进入未前进）时保留既有记录的 progress（只刷新
     * 标题/封面/时长等元数据），无既有记录才写 0——「秒退未看」不得把已累积
     * 的续播点抹 0。不改 {@link LocalHistoryStore} 存储格式与 record 语义。</p>
     *
     * <p>范围：仅 VOD（bvid 为播放引用）。直播无 bvid；PGC（ep_id）播放引用亦为
     * ep_id——{@link LocalHistoryStore#record} 契约空 bvid=无效记录，且本地历史卡
     * 续播路径（HistFavBase.playHistory）按 bvid 拉起播放器，故不记录伪 bvid。
     * 所有字段可空：store 内部做 null/空校验，本方法绝不影响播放主流程。</p>
     */
    private void recordLocalHistory() {
        if (isLive || epId > 0 || TextUtils.isEmpty(bvid)) {
            return;
        }
        // fix-resume-history-overwrite 防御①：player 未创建/未 prepare（预览页未起播）
        // → 直接返回，不写记录（此时 getCurrentPosition()=0 会抹掉既有续播点）。
        if (player == null || player.getPlaybackState() == Player.STATE_IDLE) {
            return;
        }
        LocalHistoryStore.Entry e = new LocalHistoryStore.Entry();
        e.bvid = bvid;
        Models.ViewData view = previewData;
        e.title = view != null && !TextUtils.isEmpty(view.title)
                ? view.title
                : (titleView != null ? titleView.getText().toString() : null);
        e.cover = view == null ? null : view.pic;
        e.cid = currentCid;
        e.aid = resolvedAid > 0 ? resolvedAid : 0;
        if (episodePages != null && currentEpisodeIndex >= 0
                && currentEpisodeIndex < episodePages.size()) {
            e.page = episodePages.get(currentEpisodeIndex).page;
        } else {
            e.page = 1;
        }
        e.business = "archive";
        // fix-resume-history-overwrite 防御②③④（判据见 shouldDeferRecord* 纯函数）：
        // ② 本次 position<=0（进入未前进）；③ 续播点尚未消费（真正 seek 未发生，
        // 播放器可能仍停在 0 附近）；④ 刚起播（<RESUME_MIN_PROGRESS_SEC）且显著小于
        // 既有进度——三种情形均保留既有进度（find 同 bvid#cid 口径，cid<=0 回退同
        // bvid 最新条），只刷新元数据，防小值污染续播点。消费后/位置>=5s 正常记录。
        long posSec = player.getCurrentPosition() / 1000L;
        LocalHistoryStore.Entry existing = LocalHistoryStore.find(this, bvid, currentCid);
        long existingProgress = existing != null && existing.progress > 0 ? existing.progress : 0L;
        if (posSec <= 0
                || shouldDeferRecordForPendingResume(resumePositionMs, resumeSeekApplied)
                || shouldDeferRecordForSmallRestart(posSec, existingProgress)) {
            e.progress = existingProgress;
            if (posSec > 0) {
                android.util.Log.i(TAG, "history: keep existing progress=" + existingProgress
                        + "s (this pos=" + posSec + "s, resume pending/just restarted)");
            }
        } else {
            e.progress = posSec;
        }
        long durMs = player.getDuration();
        e.duration = videoDurationSec > 0 ? videoDurationSec
                : (durMs > 0 && durMs != C.TIME_UNSET ? durMs / 1000L : 0);
        e.authorName = view != null && view.owner != null ? view.owner.name : null;
        LocalHistoryStore.record(this, e);
    }

    /** API 26+ 用 AudioFocusRequest，API 24/25 用旧版 requestAudioFocus。 */
    @SuppressWarnings("deprecation")
    private void requestAudioFocus() {
        if (audioManager == null) {
            audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        }
        if (audioManager == null) {
            android.util.Log.w(TAG, "audioManager unavailable, skip focus request");
            return;
        }
        int result;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (audioFocusRequest == null) {
                audioFocusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                                .build())
                        .setOnAudioFocusChangeListener(audioFocusListener)
                        .build();
            }
            result = audioManager.requestAudioFocus(audioFocusRequest);
        } else {
            result = audioManager.requestAudioFocus(audioFocusListener,
                    AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
        }
        hasAudioFocus = (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED);
        android.util.Log.i(TAG, "requestAudioFocus result=" + result
                + " (granted=" + hasAudioFocus + ")");
    }

    /** 释放音频焦点；重复调用安全（幂等），BACK/HOME/销毁路径不会重复释放。 */
    @SuppressWarnings("deprecation")
    private void abandonAudioFocus() {
        resumeOnFocusGain = false;
        if (audioManager == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (audioFocusRequest != null) {
                audioManager.abandonAudioFocusRequest(audioFocusRequest);
            }
        } else if (hasAudioFocus) {
            audioManager.abandonAudioFocus(audioFocusListener);
        }
        hasAudioFocus = false;
    }

    private void handleAudioFocusChange(int focusChange) {
        if (player == null) {
            return;
        }
        switch (focusChange) {
            case AudioManager.AUDIOFOCUS_LOSS:
                // 永久失去：暂停，之后不再自动恢复
                resumeOnFocusGain = false;
                pauseForFocus("AUDIOFOCUS_LOSS");
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                // 临时失去：记住播放态，焦点回来时恢复
                resumeOnFocusGain = player.isPlaying() || player.getPlayWhenReady();
                pauseForFocus("AUDIOFOCUS_LOSS_TRANSIENT");
                break;
            case AudioManager.AUDIOFOCUS_GAIN:
                if (resumeOnFocusGain) {
                    resumeOnFocusGain = false;
                    if (player.getPlaybackState() != Player.STATE_ENDED) {
                        player.play();
                        android.util.Log.i(TAG, "audio focus regained: resumed playback");
                    }
                }
                break;
            default:
                // AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK 等：不降音不暂停，保持原状
                android.util.Log.i(TAG, "audio focus change ignored: " + focusChange);
                break;
        }
    }

    private void pauseForFocus(String reason) {
        if (player != null && (player.isPlaying() || player.getPlayWhenReady())) {
            player.pause();
            android.util.Log.i(TAG, "paused by audio focus: " + reason);
        }
    }

    private void enterImmersive() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            enterImmersive();
        }
    }

    // ---------------------------------------------------------------- 弹幕

    /** 视频流拿到 cid 后安排弹幕加载（直播/PGC 跳过；直播弹幕 WS 不要求）。 */
    private void scheduleDanmakuLoad(final long cid) {
        if (isLive || epId > 0 || cid <= 0) {
            return;
        }
        ensureAid(new BiliClient.Callback<Long>() {
            @Override
            public void onSuccess(final Long aid) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        loadDanmakuSegments(aid == null ? -1L : aid, cid);
                    }
                });
            }

            @Override
            public void onError(final String reason) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        android.util.Log.w(TAG, "aid resolve failed: " + reason);
                        showHint(getString(R.string.player_danmaku_load_failed));
                    }
                });
            }
        });
    }

    /**
     * seg.so 加载：段数按视频时长计算（ceil(duration/360s)，上限 DANMAKU_MAX_SEGMENTS），
     * 只请求有效段；首段完成即渐进显示；部分段失败由 BiliClient 内部降级 list.so 合并；
     * 全部失败/空结果再降级 list.so。
     */
    private void loadDanmakuSegments(final long aid, final long cid) {
        if (aid <= 0) {
            showHint(getString(R.string.player_danmaku_load_failed));
            return;
        }
        int segments = DANMAKU_MAX_SEGMENTS;
        if (videoDurationSec > 0) {
            long need = (videoDurationSec + DANMAKU_SEG_SEC - 1) / DANMAKU_SEG_SEC;
            segments = (int) Math.max(1L, Math.min((long) DANMAKU_MAX_SEGMENTS, need));
        }
        danmakuAccum.clear();
        android.util.Log.i(TAG, "danmaku load: duration=" + videoDurationSec
                + "s, segments=" + segments);
        BiliClient.loadDanmaku(aid, cid, segments,
                new BiliClient.DanmakuBatchListener() {
                    @Override
                    public void onBatch(final List<DanmakuItem> batch) {
                        // BiliClient 保证主线程回调
                        danmakuAccum.addAll(batch);
                        if (danmakuView != null) {
                            danmakuView.appendItems(batch);
                        }
                        android.util.Log.i(TAG, "danmaku partial: +" + batch.size()
                                + ", total=" + danmakuAccum.size());
                    }
                },
                new BiliClient.Callback<List<DanmakuItem>>() {
            @Override
            public void onSuccess(final List<DanmakuItem> list) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (list != null && !list.isEmpty()) {
                            applyDanmaku(list, "seg");
                        } else {
                            android.util.Log.i(TAG, "seg.so empty, trying list.so");
                            loadDanmakuLegacyFallback(cid);
                        }
                    }
                });
            }

            @Override
            public void onError(final String reason) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        android.util.Log.w(TAG, "danmaku seg.so failed: " + reason);
                        showHint(getString(R.string.player_danmaku_load_failed));
                        loadDanmakuLegacyFallback(cid);
                    }
                });
            }
        });
    }

    private void loadDanmakuLegacyFallback(final long cid) {
        BiliClient.loadDanmakuLegacy(cid, new BiliClient.Callback<List<DanmakuItem>>() {
            @Override
            public void onSuccess(final List<DanmakuItem> list) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (list != null && !list.isEmpty()) {
                            applyDanmaku(list, "legacy");
                        } else {
                            showHint(getString(R.string.player_danmaku_empty));
                        }
                    }
                });
            }

            @Override
            public void onError(final String reason) {
                android.util.Log.w(TAG, "danmaku legacy failed: " + reason);
            }
        });
    }

    private void applyDanmaku(List<DanmakuItem> list, String channel) {
        if (danmakuView == null) {
            return;
        }
        danmakuView.setItems(list);
        if (player != null) {
            danmakuView.updatePlayback(player.getCurrentPosition(), player.isPlaying());
        }
        android.util.Log.i(TAG, "danmaku applied (" + channel + "): " + list.size() + " items");
    }

    /**
     * 确保 aid 可用（弹幕/评论依赖）。intent 带 aid 直接用；否则解析
     * /x/web-interface/view?bvid= 的 data.aid（ViewData 无 aid 字段，BiliClient 不在本任务改动范围）。
     * 结果缓存并通知所有等待者；回调统一切主线程。
     * fix-aid-and-uploader 缺陷1：aid 已知（EXTRA_AID 短路路径）但 resolvedUpperMid
     * 未补齐时不再直接放行——先入等待队列并异步补拉一次 view 补 owner.mid
     * （见 fillUpperMidByAid），补齐完成统一通知。
     */
    private void ensureAid(final BiliClient.Callback<Long> cb) {
        if (resolvedAid > 0) {
            if (resolvedUpperMid > 0) {
                cb.onSuccess(resolvedAid);
                return;
            }
            // fix-aid-and-uploader 缺陷1：旧实现「aid 已知」直接短路，view 解析
            // （owner.mid 唯一来源）从不执行 → resolvedUpperMid 恒 -1，取消点赞/
            // 投币被 BiliClient「缺少 UP 主信息」拦截（历史卡播放必中）。此处调用方
            // 入等待队列并触发一次异步补齐；补齐完成（无论成败）按 resolvedAid 通知
            // 等待者——失败时取消点赞/投币回落到 BiliClient 内部「缺少 UP 主信息」
            // 拦截文案（要求3：仅补齐失败才回落），下次调用重试补齐。
            aidWaiters.add(cb);
            if (upperMidFilling) {
                return; // 已有补齐在途：仅排队，不重复发请求
            }
            upperMidFilling = true;
            fillUpperMidByAid();
            return;
        }
        aidWaiters.add(cb);
        if (aidResolving) {
            return;
        }
        if (TextUtils.isEmpty(bvid)) {
            notifyAidWaiters("缺少 bvid");
            return;
        }
        aidResolving = true;
        final String target = bvid;
        new Thread(new Runnable() {
            @Override
            public void run() {
                long aid = -1;
                String err = null;
                Request req = new Request.Builder()
                        .url("https://api.bilibili.com/x/web-interface/view?bvid=" + target)
                        .header("User-Agent", BiliClient.UA)
                        .header("Referer", BiliClient.REFERER)
                        .get().build();
                Response resp = null;
                try {
                    resp = auxHttp().newCall(req).execute();
                    if (!resp.isSuccessful() || resp.body() == null) {
                        err = "HTTP " + resp.code();
                    } else {
                        JSONObject root = new JSONObject(resp.body().string());
                        JSONObject data = root.optJSONObject("data");
                        aid = data == null ? -1 : data.optLong("aid", -1);
                        if (aid <= 0) {
                            err = "响应无 aid";
                        }
                        // like_cancel/coin/add 需 upper_id（2026-12-09 实测：like_cancel
                        // 缺 upper_id 返回 76150「稿件不存在」）：同一 view 请求顺带解析
                        // owner.mid，避免互动操作再发一次请求。解析失败保持 -1（调用方报错）。
                        if (data != null) {
                            JSONObject owner = data.optJSONObject("owner");
                            long umid = owner == null ? -1 : owner.optLong("mid", -1);
                            if (umid > 0) {
                                resolvedUpperMid = umid;
                            }
                        }
                    }
                } catch (Exception e) {
                    err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                } finally {
                    if (resp != null) {
                        resp.close();
                    }
                }
                final long fAid = aid;
                final String fErr = err;
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        aidResolving = false;
                        if (fAid > 0) {
                            resolvedAid = fAid;
                            android.util.Log.i(TAG, "aid resolved: " + fAid);
                            List<BiliClient.Callback<Long>> waiters =
                                    new ArrayList<>(aidWaiters);
                            aidWaiters.clear();
                            for (BiliClient.Callback<Long> w : waiters) {
                                w.onSuccess(fAid);
                            }
                        } else {
                            notifyAidWaiters(fErr == null ? "解析失败" : fErr);
                        }
                    }
                });
            }
        }, "aid-resolve").start();
    }

    private void notifyAidWaiters(String reason) {
        List<BiliClient.Callback<Long>> waiters = new ArrayList<>(aidWaiters);
        aidWaiters.clear();
        for (BiliClient.Callback<Long> w : waiters) {
            w.onError(reason == null ? "失败" : reason);
        }
        android.util.Log.w(TAG, "aid resolve failed: " + reason);
    }

    /**
     * fix-aid-and-uploader 缺陷1：异步补齐 resolvedUpperMid（顺带缺时补齐 bvid）。
     * GET /x/web-interface/view?aid=&lt;resolvedAid&gt; → data.owner.mid / data.bvid，
     * 与 ensureAid 的 bvid 解析路径同 auxHttp 通道、同解析口径。后台线程发请求，
     * 完成切主线程写回并通知 aidWaiters。
     * 过期守卫（与 schedulePgcEpisodeFetch 的季号判定同口径）：onNewIntent 换内容后
     * resolvedAid 已变，旧视频的晚到响应整体丢弃——不写 resolvedUpperMid（防污染新
     * 内容的互动参数）、不动 upperMidFilling（防误清新内容的在途标志）、不通知等待者。
     * 补齐失败（HTTP 错/响应无 owner.mid/网络异常）同样按成功通知等待者：取消点赞/
     * 投币回落到 BiliClient「缺少 UP 主信息」拦截（要求3：仅补齐失败才回落该文案），
     * 而非在 aid 层报错；upperMidFilling 复位，下次互动重试补齐。
     */
    private void fillUpperMidByAid() {
        final long targetAid = resolvedAid;
        new Thread(new Runnable() {
            @Override
            public void run() {
                long umid = -1;
                String vbvid = null;
                String err = null;
                Request req = new Request.Builder()
                        .url("https://api.bilibili.com/x/web-interface/view?aid=" + targetAid)
                        .header("User-Agent", BiliClient.UA)
                        .header("Referer", BiliClient.REFERER)
                        .get().build();
                Response resp = null;
                try {
                    resp = auxHttp().newCall(req).execute();
                    if (!resp.isSuccessful() || resp.body() == null) {
                        err = "HTTP " + resp.code();
                    } else {
                        JSONObject root = new JSONObject(resp.body().string());
                        JSONObject data = root.optJSONObject("data");
                        if (data == null) {
                            err = "响应无 data";
                        } else {
                            vbvid = data.optString("bvid", null);
                            JSONObject owner = data.optJSONObject("owner");
                            umid = owner == null ? -1 : owner.optLong("mid", -1);
                            if (umid <= 0) {
                                err = "响应无 owner.mid";
                            }
                        }
                    }
                } catch (Exception e) {
                    err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                } finally {
                    if (resp != null) {
                        resp.close();
                    }
                }
                final long fUmid = umid;
                final String fBvid = vbvid;
                final String fErr = err;
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || targetAid != resolvedAid) {
                            return; // 换内容/Activity 结束：过期响应整体丢弃（标志与等待者均不动）
                        }
                        upperMidFilling = false;
                        if (fUmid > 0) {
                            resolvedUpperMid = fUmid;
                            android.util.Log.i(TAG, "upperMid filled: " + fUmid
                                    + " (aid=" + targetAid + ")");
                        } else {
                            android.util.Log.w(TAG, "upperMid fill failed (aid=" + targetAid
                                    + "): " + (fErr == null ? "未知错误" : fErr));
                        }
                        if (TextUtils.isEmpty(bvid) && !TextUtils.isEmpty(fBvid)) {
                            bvid = fBvid; // 顺带补齐 bvid（纯 aid 入口；互动状态刷新等门槛依赖）
                        }
                        List<BiliClient.Callback<Long>> waiters = new ArrayList<>(aidWaiters);
                        aidWaiters.clear();
                        for (BiliClient.Callback<Long> w : waiters) {
                            // 成败均按成功通知：失败时取消点赞/投币由 BiliClient 回落
                            // 「缺少 UP 主信息」拦截（要求3），不在 aid 层另报错
                            w.onSuccess(resolvedAid);
                        }
                    }
                });
            }
        }, "uppermid-fill").start();
    }

    private synchronized OkHttpClient auxHttp() {
        if (auxHttp == null) {
            auxHttp = new OkHttpClient.Builder()
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(15, TimeUnit.SECONDS)
                    .build();
        }
        return auxHttp;
    }

    // ---------------------------------------------------------------- 弹幕开关 / 控制条 / 提示

    private void toggleDanmaku() {
        setDanmakuEnabled(!danmakuEnabled);
    }

    /**
     * 线路变更生效（设置面板线路行与底栏一级「线路」入口同源收口）。
     * 直播（官方 LineMenuData.m()）：复用已解析 lineUrls（不重取 URL），
     * index&lt;0→0、&gt;=size→%size 选线，prepareSource 新线地址（fallback 另一线）
     * 并从直播边缘起播（不 seek 进度）。无可用线路安全 no-op。
     * VOD/PGC（官方 o()/p()）：记录当前播放位置后重取地址，新源 prepare 后
     * seek 回该位置保进度；prepareDash/durl 均按持久化 line_index 选址。
     * line_index 持久化共用 PlayerSettingsPanel 键（官方直播/VOD 共用同一内存值 y 的同构）。
     */
    private void handleLineChanged(int line) {
        if (isLive) {
            invalidateRestoreIntents(); // 直播不 seek：残留 VOD 意图一并作废
            lineSwitchRestartPending = false;
            if (currentLivePlayInfo == null || currentLivePlayInfo.lineUrls == null
                    || currentLivePlayInfo.lineUrls.isEmpty()) {
                showHint(getString(R.string.player_hint_line_switched,
                        getString(R.string.player_line)));
                return;
            }
            int idx = LivePlayInfo.wrapLineIndex(line, currentLivePlayInfo.lineUrls.size());
            if (idx < 0) {
                return;
            }
            PlayerSettingsPanel.setLineIndex(this, idx);
            String selected = currentLivePlayInfo.lineUrls.get(idx);
            showHint(getString(R.string.player_hint_line_switched,
                    LivePlayInfo.lineName(idx)));
            // 新线复位 FLV/HLS 故障转移标志（reviewer-11 #2）：新线须重新获得
            // 「自身备用 CDN → HLS」机会，不继承旧线的 backupTried/HLS 尝试。
            resetLiveFailoverForNewLine("flv".equals(currentLivePlayInfo.format));
            prepareSource(selected,
                    fallbackForLine(currentLivePlayInfo.lineUrls, selected));
            refreshLineEntryVisibility();
            return;
        }
        showHint(getString(R.string.player_hint_line_switched, lineDisplayName(line)));
        if (!previewShowing && (currentCid > 0 || epId > 0)) {
            // 线路意图与重 prepare 意图互斥：detectStall 已 arm 的 reprepare
            // 意图（如有）作废 + READY 暂存清零，仅线路意图生效（最多一个
            // 位置意图；restartPlayback 线路分支再作第二道失效）。
            invalidateRestoreIntents();
            pendingLineSwitch.arm(restoreIdentity(), lineSwitchResumePosition(
                    player != null ? player.getCurrentPosition() : 0L, false));
            lineSwitchRestartPending = true;
            restartPlayback(); // 线路变更：按新线路重取地址，prepare 后 seek 保进度
        }
    }

    /**
     * 底栏一级「线路」OK：按当前线路总数 wrap 前进并持久化（与设置面板线路行
     * adjust 同源——切换后打开设置面板行2 显示值一致），再走 handleLineChanged 生效。
     */
    private void handleLineToggle() {
        int count = isLive ? (currentLivePlayInfo != null && currentLivePlayInfo.lineUrls != null
                ? currentLivePlayInfo.lineUrls.size() : 0) : currentLineCount;
        if (count <= 0) {
            return;
        }
        int next = PlayerSettingsPanel.nextLineIndex(
                PlayerSettingsPanel.getLineIndex(this), count, 1);
        PlayerSettingsPanel.setLineIndex(this, next);
        handleLineChanged(next);
    }

    /** 弹幕总开关（MENU 短按/菜单项/设置面板「弹幕开关」行同路径）。
     *  5205 开记忆时每次切换即落盘 {@code danmaku_switch}，下次进入恢复；关记忆不落盘。 */
    private void setDanmakuEnabled(boolean enabled) {
        danmakuEnabled = enabled;
        if (Prefs.getDanmakuSwitchSave()) {
            Prefs.setDanmakuSwitchPersisted(enabled);
        }
        if (danmakuView != null) {
            // VOD：滚动飞行弹幕开/关；直播：飞行弹幕开/关（墙上时钟模式同样受此开关控制）
            danmakuView.setEnabled(danmakuEnabled);
        }
        // 直播模式：遗留聊天列表 overlay 恒 GONE（「弹幕列表」入口已按官方证据移除）
        if (isLive && liveDanmakuOverlay != null) {
            liveDanmakuOverlay.setVisibility(View.GONE);
            if (!danmakuEnabled) {
                liveDanmakuOverlay.clear();
            }
        }
        // impl-live-chat-column：弹幕总开关关 → 清右侧聊天列内容（与 overlay clear
        // 同口径：弹幕关 → 任何弹幕文字不再渲染）。列本身是 persistent 装饰，可见性
        // 不受本开关影响（空列 = 官方空聊天日志形态）；重开弹幕后新消息恢复流入。
        if (!danmakuEnabled && liveChatAdapter != null) {
            liveChatAdapter.clear();
        }
        showHint(getString(danmakuEnabled ? R.string.player_hint_danmaku_on
                : R.string.player_hint_danmaku_off));
        updateMenuDanmakuLabel();
        android.util.Log.i(TAG, "danmaku toggled: " + (danmakuEnabled ? "on" : "off")
                + (isLive ? " (live)" : ""));
    }

    // ---------------------------------------------------------------- 弹幕设置面板 / 聊天列表

    /** 设置面板持久化回调：写 Prefs（重启播放页生效）+ 日志。 */
    /** 设置面板回调：应用变更并持久化（播放键走 PlayerSettingsPanel 独立 SP；弹幕项已迁至 overlay）。 */
    private final PlayerSettingsPanel.Listener settingsListener =
            new PlayerSettingsPanel.Listener() {
                // G-07：清晰度/倍速行已从设置面板移除（官方在底栏五键菜单直接可调），
                // 面板不再回调 onQualityChanged/onSpeedChanged；底栏清晰度/倍速项打开
                // 官方二级选择面板（openQualityPanel/openSpeedPanel）自含提示。
                // P2：弹幕各项（开关/不透明度/字号/区域/速度/类型）迁至全屏 overlay，
                // 面板只保留 onOpenDanmakuSettings 入口回调。

                @Override
                public void onPlayModeChanged(boolean autoNext) {
                    showHint(getString(R.string.player_hint_play_mode, getString(
                            autoNext ? R.string.player_play_mode_auto : R.string.player_play_mode_single)));
                }

                @Override
                public void onPlayModeSelected(int mode) {
                    int res = mode == PlayerSettingsPanel.MODE_LOOP
                            ? R.string.player_play_mode_loop
                            : mode == PlayerSettingsPanel.MODE_SINGLE
                            ? R.string.player_play_mode_single
                            : R.string.player_play_mode_auto;
                    showHint(getString(R.string.player_hint_play_mode, getString(res)));
                }

                @Override
                public void onLineChanged(int line) {
                    handleLineChanged(line);
                }

                @Override
                public void onLongPressOkChanged(int effect) {
                    // 设置面板切换「全屏长按【OK】效果」即时提示当前效果：
                    // 1=二倍速（长按 OK 按住期间临时二倍速）；0=一键三连（长按 OK
                    // 触发三连，FAIL#8 官方长按手势）。对应官方菜单 58 子菜单
                    // 5801/5802 两选项。
                    showHint(getString(effect == 1 ? R.string.player_longpress_2x
                            : R.string.player_triple_longpress_hint));
                }

                @Override
                public void onOpenDanmakuSettings() {
                    // 设置面板「弹幕设置」行 OK → 打开官方形态弹幕设置 overlay（模态）。
                    openDanmakuSettingsOverlay();
                }

                @Override
                public void onBeforeOpenMore() {
                    // 进「更多」rebuildRows 前同步 901 态：overlay 总开关
                    // (DM_SET_SWITCH) 期间已翻转 danmakuEnabled，面板
                    // danmakuOn 陈旧——以运行时态回填，幂等。
                    if (settingsPanel != null) {
                        settingsPanel.setDanmakuVisible(danmakuEnabled);
                    }
                }

                @Override
                public void onMoreProgressChanged(boolean show) {
                    applyProgressDisplay();
                }

                @Override
                public void onMoreDanmakuChanged(boolean on) {
                    // 面板已翻转内部态，on 即目标态（== !danmakuEnabled）：
                    // 走统一 setDanmakuEnabled（显隐 + 直播清理 + hint + 5205 记忆落盘）。
                    setDanmakuEnabled(on);
                }

                @Override
                public void onMoreOnlineChanged(boolean show) {
                    applyOnlineDisplay();
                }

                @Override
                public void onMoreMirrorChanged(boolean on) {
                    applyMirrorPlayback();
                }

                @Override
                public void onOpenVideoInfo() {
                    openVideoInfo();
                }

                @Override
                public void onOpenFeedback() {
                    // 903：先收设置面板（onPause 亦会暂停），再暂停后开反馈页；
                    // 返回时不自动续播（pauseForFeedback 置 userPaused + pause()）。
                    // 标记设置来源并捕获来源项，供返回时重开设置面板回焦「更多」行。
                    feedbackLaunchFromSettings = true;
                    feedbackLaunchReturnFocus = settingsPanelReturnFocus;
                    if (settingsPanel != null) {
                        settingsPanel.close();
                    }
                    openHelpFeedback();
                }

            };

    // ------------------------------------------------ TRI-04/34「更多」二级面板落地

    /**
     * 906「进度显示」应用：直播恒收口——进度行 GONE、分段计时组恒 VISIBLE
     * （「● 直播」状态，updateProgress）；VOD/PGC 按 Prefs 显隐进度行+计时组。
     * 直播分支与 applyLiveInfoBlockUi 直播分支同口径（该方法亦显式置计时组
     * VISIBLE），906 开关在直播不影响计时组；偏好仍持久化，切回 VOD 即恢复。
     */
    private void applyProgressDisplay() {
        int[] visible = progressDisplayVisibility(isLive, Prefs.getProgressDisplay());
        setMenuButtonVisible(playerProgressRow, visible[0] == 1);
        setMenuButtonVisible(playerTimeGroup, visible[1] == 1);
    }

    /** 纯逻辑（JVM 单测）：906 显隐 → {进度行, 计时组}（1=VISIBLE/0=GONE）。
     *  直播恒 {0, 1}（进度行无、计时组保留「● 直播」），与 906 开关无关。 */
    static int[] progressDisplayVisibility(boolean isLive, boolean show) {
        if (isLive) {
            return new int[]{0, 1};
        }
        return new int[]{show ? 1 : 0, show ? 1 : 0};
    }

    /**
     * 911「在线人数显示」应用：关→顶栏在线行与直播人气行即时隐藏（数据仍在，
     * 重新打开时按已有文本恢复，不重复请求）；开→已有文本则恢复可见。
     */
    private void applyOnlineDisplay() {
        boolean show = Prefs.getOnlineDisplay();
        if (tvPlayerOnline != null) {
            tvPlayerOnline.setVisibility(
                    onlineRowVisible(show, tvPlayerOnline.getText())
                            ? View.VISIBLE : View.GONE);
        }
        if (tvLiveHot != null) {
            tvLiveHot.setVisibility(
                    onlineRowVisible(show, tvLiveHot.getText())
                            ? View.VISIBLE : View.GONE);
        }
        updateSubTitleVisibility();
    }

    /** 纯逻辑（JVM 单测）：911 行可见须开关开且有文本；切内容复位已清空文本，
     *  故陈旧文本不会在此复显（长度判定等价于 TextUtils.isEmpty，避开
     *  unitTests.returnDefaultValues 下 TextUtils 恒返 false 的桩）。 */
    static boolean onlineRowVisible(boolean show, CharSequence text) {
        return show && text != null && text.length() > 0;
    }

    /** 908「镜像播放」应用：渲染层水平翻转（PlayerView scaleX=-1），持久化值即时生效。
     *  调用点在 applySurfaceViewFor4K 之后（onCreate），故 SurfaceView 形态新
     *  playerView 与 TextureView 原实例均被翻转，翻转走 View 变换层。 */
    private void applyMirrorPlayback() {
        if (playerView != null) {
            playerView.setScaleX(mirrorScaleX(Prefs.getMirrorPlayback()));
        }
    }

    /** 纯逻辑（JVM 单测）：908 镜像 → PlayerView scaleX（开=-1f 水平翻转，关=1f 原样）。 */
    static float mirrorScaleX(boolean on) {
        return on ? -1f : 1f;
    }

    /** 902「视频信息」浮层构建（onCreate 一次，右侧行式面板，同设置面板口径；行内容每次打开重建）。 */
    private void buildVideoInfoOverlay() {
        FrameLayout root = findViewById(R.id.root_player);
        if (root == null) {
            return;
        }
        videoInfoOverlay = new FrameLayout(this);
        videoInfoOverlay.setFocusable(false);
        videoInfoOverlay.setClickable(false);
        videoInfoOverlay.setBackgroundResource(R.drawable.player_bg_settings_panel);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(canvasPx(12), canvasPx(8), canvasPx(12), canvasPx(8));
        TextView title = new TextView(this);
        title.setText(R.string.player_more_video_info);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.95f);
        title.setTextColor(0xFFFFFFFF);
        col.addView(title, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        videoInfoRows = new LinearLayout(this);
        videoInfoRows.setOrientation(LinearLayout.VERTICAL);
        col.addView(videoInfoRows, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        videoInfoOverlay.addView(col, new FrameLayout.LayoutParams(
                canvasPx(268), FrameLayout.LayoutParams.WRAP_CONTENT));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.END | Gravity.TOP);
        lp.rightMargin = canvasPx(48);
        lp.topMargin = canvasPx(40);
        root.addView(videoInfoOverlay, lp);
        videoInfoOverlay.setVisibility(View.GONE);
    }

    /** 902 打开：用当前真实字段（顶栏文本/时长/aid/cid/bvid）重建行，面板保持 open 仅置 GONE。
     *  直播守卫：官方直播无顶栏字段（topBar 恒 GONE），902 仅 VOD/PGC。 */
    private void openVideoInfo() {
        if (!canOpenVideoInfo(isLive, videoInfoOverlay != null && videoInfoRows != null)) {
            return;
        }
        String[] labels = {
                getString(R.string.player_more_info_title),
                getString(R.string.player_more_info_up),
                getString(R.string.player_more_info_episode),
                getString(R.string.player_more_info_score),
                getString(R.string.player_more_info_online),
                getString(R.string.player_more_info_duration),
                getString(R.string.player_more_info_aid),
                getString(R.string.player_more_info_cid),
                getString(R.string.player_more_info_bvid)};
        String durationText = videoDurationSec > 0 ? formatMs(videoDurationSec * 1000L)
                : (player != null && player.getDuration() > 0 ? formatMs(player.getDuration()) : "");
        java.util.List<String[]> rows = buildVideoInfoRows(labels,
                textIfVisible(titleView), textIfVisible(tvPlayerUp),
                textIfVisible(tvPlayerEpisode), textIfVisible(tvPlayerScore),
                textIfVisible(tvPlayerOnline), durationText,
                resolvedAid, currentCid, bvid);
        videoInfoRows.removeAllViews();
        for (String[] row : rows) {
            LinearLayout line = new LinearLayout(this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            line.setGravity(Gravity.CENTER_VERTICAL);
            TextView k = new TextView(this);
            k.setText(row[0]);
            k.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.95f);
            k.setTextColor(0x99FFFFFF);
            line.addView(k, new LinearLayout.LayoutParams(
                    canvasPx(72), LinearLayout.LayoutParams.WRAP_CONTENT));
            TextView v = new TextView(this);
            v.setText(row[1]);
            v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.95f);
            v.setTextColor(0xFFFFFFFF);
            line.addView(v, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            videoInfoRows.addView(line, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, canvasPx(32)));
        }
        if (settingsPanel != null) {
            settingsPanel.setVisibility(View.GONE);
        }
        videoInfoOpen = true;
        videoInfoOverlay.setVisibility(View.VISIBLE);
    }

    /** 关闭 902 浮层并恢复设置面板（「更多」二级面板仍在，焦点链由面板自身维持）。 */
    private void closeVideoInfo() {
        if (!videoInfoOpen) {
            return;
        }
        videoInfoOpen = false;
        if (videoInfoOverlay != null) {
            videoInfoOverlay.setVisibility(View.GONE);
        }
        if (settingsPanel != null && settingsPanel.isOpen()) {
            settingsPanel.setVisibility(View.VISIBLE);
        }
    }

    /** 纯逻辑（JVM 单测）：902 仅取当前真实可见文本——祖先 GONE（topBar 直播
     *  恒 GONE）时 isShown()==false，陈旧文本不进入浮层。 */
    static String textIfShown(boolean shown, CharSequence text) {
        return shown && text != null && text.length() > 0 ? text.toString() : "";
    }

    private static String textIfVisible(TextView tv) {
        // isShown 含祖先链：自身 VISIBLE 但 topBar GONE 时仍判不可见（仅查自身
        // getVisibility 会读到隐藏顶栏下的陈旧文本）。
        return tv == null ? "" : textIfShown(tv.isShown(), tv.getText());
    }

    /** 纯逻辑（JVM 单测）：902 仅 VOD/PGC 且浮层已构建时可开；直播恒拒。 */
    static boolean canOpenVideoInfo(boolean isLive, boolean overlayReady) {
        return !isLive && overlayReady;
    }

    /**
     * 902 视频信息行构建（纯逻辑，单测覆盖）：字段序 = labels 序
     * （标题/UP 主/集数/评分/在线人数/时长/视频 ID/分 P ID/BV 号）；
     * 空文本跳过，aid/cid ≤ 0 跳过。labels 长度不足时取已有部分。
     */
    static java.util.List<String[]> buildVideoInfoRows(String[] labels, String title, String up,
            String episode, String score, String online, String durationText,
            long aid, long cid, String bvid) {
        String[] values = {title, up, episode, score, online, durationText,
                aid > 0 ? String.valueOf(aid) : "", cid > 0 ? String.valueOf(cid) : "",
                bvid};
        java.util.List<String[]> rows = new java.util.ArrayList<>();
        for (int i = 0; i < values.length && i < labels.length; i++) {
            // 纯长度判定（不用 TextUtils.isEmpty：unitTests.returnDefaultValues 下
            // JVM 测试恒返 false，空行过滤不可验证；设备端语义等价）
            if (values[i] != null && values[i].length() > 0) {
                rows.add(new String[]{labels[i], values[i]});
            }
        }
        return rows;
    }

    // ------------------------------------------------ P2 弹幕设置全屏 overlay（官方形态）

    /**
     * 构建弹幕设置 overlay 结构（onCreate 一次；官方 RecyclerView adapter 数据驱动等价）。
     *
     * 官方分组 item（0x7f0c0220，LinearLayout vertical）：tv_outline_menu_name（9.95sp
     * #eeeeee）→ rv_outline_child（marginTop 8.53px=5.69dp，选项行容器）→
     * tv_outline_menu_desc（8.53sp #66eeeeee、marginTop 同、默认 gone）——即说明文字
     * 在选项之下，本实现同序。
     *
     * 官方选项行（0x7f0c021e）：高 42.67px=28.45dp、bg selector（focused #eeeeee /
     * 默认 #212121、圆角 4.27px=2.84dp）；fl_select_mark（21.33x16px=14.22x10.67dp）内
     * iv_mark 勾选 + tv_inline_item_name（9.95sp）。未勾选态官方 gone 会致文字横移，
     * 本实现以 INVISIBLE 占位防抖；勾选标记按行墨色 setColorFilter（聚焦 #212121 /
     * 非聚焦 #eeeeee）保证两种底色上均可辨。
     *
     * 分组/选项映射（功能等价迁移原 level-1 九行，Prefs 键不变；组序与组内行序
     * 唯一真相源为 {@link #dmOverlayGroupSettingIds()}，本方法按下标消费）：
     *  官方 52 组序：G0 弹幕开关 → 5205 记忆弹幕开关状态（首项，默认焦点）
     *      + 开启弹幕总开关（次项）
     *  G1 速度（5201）→ 慢/适中/快 radio（Prefs dm_speed_step）
     *  G2 字号（5202）→ 小/中/大 radio（Prefs dm_font_step）
     *  G3 不透明度（5203）→ 100%/80%/60%/40% radio（Prefs dm_opacity）
     *  G4 显示区域（5204）→ 1/4屏/半屏/全屏 radio（Prefs dm_area）
     *  G5 底部字幕区域防挡（5206）→ checkbox（Prefs danmaku_bottom_blank）
     *  G6 按类型屏蔽（desc）→ 滚动/顶部/底部/彩色 checkbox（Prefs dm_type_mask 位）
     */
    private void initDanmakuSettingsOverlay() {
        if (dmSettingsGroupContainer == null) {
            return;
        }
        dmOptionMeta.clear();
        dmOptionRows.clear();
        dmOptionChecks.clear();
        dmOptionNames.clear();
        dmGroupStarts.clear();
        dmSettingsGroupContainer.removeAllViews();

        dmRowBgFocused = makeDmRowBg(0xFFEEEEEE);
        dmRowBgDefault = makeDmRowBg(0xFF212121);

        // 官方 52 组顺序（menu_v2_default.json）：5205 记忆弹幕开关状态（首项，
        // G0 首行，dmFocusedIndex=0 打开即聚焦此行）→ 开启弹幕总开关（G0 次行）
        // → 5201 滚动速度 → 5202 字号大小 → 5203 不透明度 → 5204 显示区域
        // → 5206 底部字幕区域防挡（52 组末项）。组序/行序由
        // dmOverlayGroupSettingIds() 唯一定义，见上方注释；类型屏蔽为本实现
        // 既有分组，置于 52 组之后。
        int[][] dmGroups = dmOverlayGroupSettingIds();
        addDmGroup(getString(R.string.player_dm_overlay_grp_switch),
                getString(R.string.player_dm_overlay_grp_switch_desc),
                dmGroups[0], DM_KIND_CHECKBOX,
                new int[]{0, 0},
                new String[]{getString(R.string.player_dm_remember_switch),
                        getString(R.string.player_dm_overlay_opt_enable)});

        addDmGroup(getString(R.string.player_dm_overlay_grp_speed),
                getString(R.string.player_dm_overlay_grp_speed_desc),
                dmGroups[1], DM_KIND_RADIO,
                new int[]{0, 1, 2},
                new String[]{getString(R.string.player_dm_speed_slow),
                        getString(R.string.player_dm_speed_mid),
                        getString(R.string.player_dm_speed_fast)});

        addDmGroup(getString(R.string.player_dm_overlay_grp_font),
                getString(R.string.player_dm_overlay_grp_font_desc),
                dmGroups[2], DM_KIND_RADIO,
                new int[]{0, 1, 2},
                new String[]{getString(R.string.player_dm_font_small),
                        getString(R.string.player_dm_font_mid),
                        getString(R.string.player_dm_font_big)});

        String[] opacityLabels = new String[DM_OPACITY_OPTIONS.length];
        for (int i = 0; i < DM_OPACITY_OPTIONS.length; i++) {
            opacityLabels[i] = DM_OPACITY_OPTIONS[i] + "%";
        }
        addDmGroup(getString(R.string.player_dm_overlay_grp_opacity),
                getString(R.string.player_dm_overlay_grp_opacity_desc),
                dmGroups[3], DM_KIND_RADIO, DM_OPACITY_OPTIONS, opacityLabels);

        addDmGroup(getString(R.string.player_dm_overlay_grp_area),
                getString(R.string.player_dm_overlay_grp_area_desc),
                dmGroups[4], DM_KIND_RADIO,
                new int[]{0, 1, 2},
                new String[]{getString(R.string.player_dm_area_quarter),
                        getString(R.string.player_dm_area_half),
                        getString(R.string.player_dm_area_full)});

        addDmGroup(getString(R.string.player_dm_bottom_blank),
                getString(R.string.player_dm_bottom_blank_desc),
                dmGroups[5], DM_KIND_CHECKBOX,
                new int[]{0},
                new String[]{getString(R.string.player_dm_bottom_blank)});

        addDmGroup(getString(R.string.player_dm_overlay_grp_type),
                getString(R.string.player_dm_overlay_grp_type_desc),
                dmGroups[6], DM_KIND_CHECKBOX, // 类型组：各行独立位，逐行覆写 settingId
                new int[]{0x1, 0x2, 0x4, 0x8},
                new String[]{getString(R.string.player_dm_type_scroll),
                        getString(R.string.player_dm_type_top),
                        getString(R.string.player_dm_type_bottom),
                        getString(R.string.player_dm_type_color)});

        // 底部操作提示（TV 可达性；官方 overlay 无此元素，为 app 内浮层惯例补充）
        TextView hint = new TextView(this);
        hint.setText(getString(R.string.player_dm_overlay_hint));
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.53f);
        hint.setTextColor(0x66EEEEEE);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = canvasPx(24f);
        dmSettingsGroupContainer.addView(hint, hlp);
    }

    /**
     * 追加一个官方分组：标题（9.95sp #eeeeee）→ 选项行 → 说明（8.53sp #66eeeeee，官方同序）。
     *
     * @param settingId 组内各选项共用的 settingId；类型屏蔽组传 -1，各行按 values 中的位
     *                  经 {@link #typeSettingIdForBit(int)} 逐行映射为独立 settingId。
     * @param kind      DM_KIND_RADIO / DM_KIND_CHECKBOX
     * @param values    与 labels 平行：radio=选项值、checkbox=类型位（开关组占位 0）
     */
    /** 单 settingId 版：组内各行共用同一 settingId（类型组传 -1 逐行映射位）。 */
    private void addDmGroup(String title, String desc, int settingId, int kind,
                            int[] values, String[] labels) {
        int[] ids = new int[labels.length];
        java.util.Arrays.fill(ids, settingId);
        addDmGroup(title, desc, ids, kind, values, labels);
    }

    /** 每行独立 settingId 版（5205 与总开关同组：各行语义不同）。 */
    private void addDmGroup(String title, String desc, int[] settingIds, int kind,
                            int[] values, String[] labels) {
        boolean firstGroup = dmGroupStarts.isEmpty();
        // 分组标题（官方 tv_outline_menu_name 9.95sp #eeeeee）
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.95f);
        tv.setTextColor(0xFFEEEEEE);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = firstGroup ? 0 : canvasPx(24f); // 组间距（官方 rv_menu 无显式 decoration，取 16dp）
        dmSettingsGroupContainer.addView(tv, tlp);

        // 选项行（官方高 42.67px=28.45dp；首行 marginTop 8.53px=官方 rv_outline_child marginTop）
        dmGroupStarts.add(dmOptionRows.size());
        for (int i = 0; i < labels.length; i++) {
            int sid = i < settingIds.length ? settingIds[i] : -1;
            addDmOptionRow(values.length > i ? values[i] : 0, kind, labels[i],
                    sid >= 0 ? sid : typeSettingIdForBit(values[i]),
                    i == 0 ? canvasPx(8.53f) : canvasPx(3f));
        }

        // 组说明（官方 tv_outline_menu_desc：选项之下、8.53sp #66eeeeee、marginTop 8.53px）
        TextView dv = new TextView(this);
        dv.setText(desc);
        dv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.53f);
        dv.setTextColor(0x66EEEEEE);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = canvasPx(8.53f);
        dmSettingsGroupContainer.addView(dv, dlp);
    }

    /** 类型屏蔽位 → 对应 settingId（checkbox 行逐行区分滚动/顶部/底部/彩色）。 */
    private static int typeSettingIdForBit(int bit) {
        switch (bit) {
            case 0x1: return DM_SET_TYPE_SCROLL;
            case 0x2: return DM_SET_TYPE_TOP;
            case 0x4: return DM_SET_TYPE_BOTTOM;
            case 0x8: return DM_SET_TYPE_COLOR;
            default: return DM_SET_TYPE_SCROLL;
        }
    }

    /**
     * 追加一个官方选项行（0x7f0c021e）：高 28.45dp、圆角 bg（默认 #212121）、
     * 勾选标记槽（14.22x10.67dp，未勾选 INVISIBLE 占位）+ 选项名（9.95sp）。
     * 手动高亮（focusable=false）：键路由经 onKeyDown dmSettingsOpen 分支，
     * 同 PlayerSettingsPanel 行式口径。
     */
    private void addDmOptionRow(int valueOrBit, int kind, String label, int settingId, int topMarginPx) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setFocusable(false);
        row.setClickable(false);
        row.setPadding(canvasPx(15f), 0, canvasPx(15f), 0); // 行内边距 10dp（文字不贴圆角边）

        // 勾选标记（官方 fl_select_mark 21.33x16px 内 iv_mark 16px；INVISIBLE 占位防文字抖动）
        ImageView check = new ImageView(this);
        check.setImageResource(R.drawable.ic_dm_check);
        check.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                canvasPx(21.33f), canvasPx(16f));
        clp.rightMargin = canvasPx(6f);
        row.addView(check, clp);

        // 选项名（官方 tv_inline_item_name 14.93px=9.95sp；墨色随聚焦态刷新）
        TextView name = new TextView(this);
        name.setText(label);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.95f);
        name.setSingleLine(true);
        row.addView(name, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, canvasPx(42.67f)); // 官方行高 28.45dp
        rlp.topMargin = topMarginPx;
        dmSettingsGroupContainer.addView(row, rlp);

        dmOptionMeta.add(new int[]{settingId, kind, valueOrBit});
        dmOptionRows.add(row);
        dmOptionChecks.add(check);
        dmOptionNames.add(name);
    }

    /** 选项行背景（官方 0x7f080124 selector 色值，圆角 4.27px=2.84dp）。 */
    private GradientDrawable makeDmRowBg(int color) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(canvasPx(4.27f));
        return bg;
    }

    /**
     * 刷新 overlay 行态：焦点行 bg #eeeeee/墨色 #212121，其余 bg #212121/墨色 #eeeeee；
     * 勾选标记按当前值显示（radio=当前值行、checkbox=开/位命中），标记色随墨色。
     * 每次打开/移动焦点/值变更后调用，并触发焦点行自动滚动。
     */
    private void refreshDanmakuOverlayRows() {
        int mask = Prefs.getDanmakuTypeMask();
        int opacity = Prefs.getDanmakuOpacity();
        int fontStep = Math.max(0, Math.min(2, Prefs.getDanmakuFontStep()));
        int area = Math.max(0, Math.min(2, Prefs.getDanmakuDisplayArea()));
        int speedStep = Math.max(0, Math.min(2, Prefs.getDanmakuSpeedStep()));
        for (int i = 0; i < dmOptionRows.size(); i++) {
            int[] meta = dmOptionMeta.get(i);
            int settingId = meta[0];
            int val = meta[2];
            boolean checked;
            switch (settingId) {
                case DM_SET_SWITCH:
                    checked = danmakuEnabled;
                    break;
                case DM_SET_REMEMBER: // 5205
                    checked = Prefs.getDanmakuSwitchSave();
                    break;
                case DM_SET_BOTTOM_BLANK: // 5206
                    checked = Prefs.getDanmakuBottomBlank();
                    break;
                case DM_SET_OPACITY:
                    checked = val == opacity;
                    break;
                case DM_SET_FONT:
                    checked = val == fontStep;
                    break;
                case DM_SET_AREA:
                    checked = val == area;
                    break;
                case DM_SET_SPEED:
                    checked = val == speedStep;
                    break;
                default: // 类型 checkbox：位命中
                    checked = (mask & val) != 0;
                    break;
            }
            boolean focused = i == dmFocusedIndex;
            dmOptionRows.get(i).setBackground(focused ? dmRowBgFocused : dmRowBgDefault);
            int ink = focused ? 0xFF212121 : 0xFFEEEEEE;
            dmOptionNames.get(i).setTextColor(ink);
            View check = dmOptionChecks.get(i);
            check.setVisibility(checked ? View.VISIBLE : View.INVISIBLE);
            ((ImageView) check).setColorFilter(ink);
        }
        scrollDmFocusIntoView();
    }

    /** 打开弹幕设置 overlay：隐设置面板视图（保 open 旗标）→ 清焦点 → 模态可见置顶。 */
    private void openDanmakuSettingsOverlay() {
        if (dmSettingsOverlay == null || dmSettingsOpen) {
            return;
        }
        // 设置面板视图 GONE 但保持 open 旗标：overlay 是其模态子层，关闭时恢复 VISIBLE
        // 并回焦「弹幕设置」行；BACK 层级链 overlay → 设置面板 → 控制条 → 退出不变。
        if (settingsPanel != null) {
            settingsPanel.setVisibility(View.GONE);
        }
        // P0 修复（根因治理）：立即把图标行可点击项移出焦点候选池——在下一次布局前
        // 堵住「默认焦点搜索夺焦回 btn_icon_next 等」（XML focusable=true + click 监听，
        // verify-v39 证据：夺焦后 focused 落 btn_icon_next，performClick 吞掉 OK）。
        // 关闭（closeDanmakuSettingsOverlay）/切内容（onNewIntent）/onDestroy 恢复，
        // 不留永久不可聚焦态。
        setIconRowFocusableDuringOverlay(false);
        // 清焦点：防 OK 被焦点控件截获（如「设置」菜单项 performClick 抢走 DPAD_CENTER）
        clearActivityFocus();
        // 首项即默认焦点：dmOverlayGroupSettingIds() G0 首行 = 5205 记忆弹幕开关状态
        dmFocusedIndex = 0;
        dmSettingsOpen = true;
        refreshDanmakuOverlayRows();
        dmSettingsOverlay.setVisibility(View.VISIBLE);
        dmSettingsOverlay.bringToFront(); // z-order：视频与控制条之上（root_player 末位子 View）
        // P0 修复（焦点守卫）：post 到本消息（布局/按键派发）完成后，再清一次焦点并显式
        // requestFocus 到 overlay 根（onCreate inflate 处置的焦点锚点）。即便中途默认焦点
        // 搜索把焦点抢到别的可聚焦项，post 也会把焦点收回 overlay 内；与 dispatchKeyEvent
        // dmSettingsOpen 分支的最早拦截（OK 不依赖焦点落点）双保险。关闭时 dmSettingsOpen=false
        // 使 post 空跑，不把焦点拉回已关 overlay。
        dmSettingsOverlay.post(new Runnable() {
            @Override
            public void run() {
                if (!dmSettingsOpen) {
                    return; // post 窗口内已关闭（BACK/MENU）：不把焦点拉回
                }
                clearActivityFocus();
                if (dmSettingsOverlay.requestFocus()) {
                    android.util.Log.i(TAG, "dm overlay focus guard: anchored to overlay root");
                } else {
                    // 理论不可达（根 focusable=true + VISIBLE）；OK 路由有 dispatchKeyEvent
                    // 最早拦截兜底，不受焦点落点影响。打日志便于后续排查。
                    android.util.Log.w(TAG, "dm overlay focus guard: requestFocus failed");
                }
            }
        });
        if (dmSettingsScroll != null) {
            dmSettingsScroll.scrollTo(0, 0);
        }
        android.util.Log.i(TAG, "danmaku settings overlay open");
    }

    /** 关闭弹幕设置 overlay：GONE → 恢复设置面板 VISIBLE → 焦点回「弹幕设置」行。 */
    private void closeDanmakuSettingsOverlay() {
        if (!dmSettingsOpen) {
            return;
        }
        dmSettingsOpen = false;
        // P0 修复：与关闭同回合恢复图标行 focusable——不留永久不可聚焦态。
        setIconRowFocusableDuringOverlay(true);
        if (dmSettingsOverlay != null) {
            dmSettingsOverlay.setVisibility(View.GONE);
        }
        if (settingsPanel != null) {
            settingsPanel.setVisibility(View.VISIBLE);
            // overlay 总开关已翻转 danmakuEnabled：关闭时同步面板 901 态
            // （与进「更多」前 onBeforeOpenMore 双保险，幂等）。
            settingsPanel.setDanmakuVisible(danmakuEnabled);
            settingsPanel.focusDanmakuSettingsRow(); // 焦点回「弹幕设置」行（index 1）
        }
        clearActivityFocus();
        android.util.Log.i(TAG, "danmaku settings overlay close -> settings row 1");
    }

    /**
     * P0 修复：图标行可点击项 focusable 的临时屏蔽/恢复（焦点候选池开关）。
     * overlay 打开期间，图标行各项（btn_icon_*：XML focusable=true + setClick 监听）
     * 会成为默认焦点搜索的落点，把焦点从 overlay 夺回，且其 performClick 会吞掉
     * DPAD_CENTER（verify-v39 根因：focused 落 btn_icon_next，OK 选中/翻转全部失效）。
     * 此处直接把它们移出焦点候选池。只动 focusable，不动 clickable/visibility/子 View：
     * 恢复后焦点/OK 行为与打开前完全一致。调用时机：打开置 false
     * （openDanmakuSettingsOverlay，clearActivityFocus 前同步）；关闭置 true
     * （closeDanmakuSettingsOverlay）、切内容（onNewIntent，随 overlay 态同步）、
     * onDestroy（防御）——不留永久不可聚焦态。
     */
    private void setIconRowFocusableDuringOverlay(boolean focusable) {
        if (iconRowItems == null) {
            return;
        }
        for (View item : iconRowItems) {
            if (item != null) {
                item.setFocusable(focusable);
            }
        }
    }

    /** UP/DOWN：选项间移动（clamp 不循环，同列表惯例）。 */
    private void moveDmFocus(int delta) {
        if (dmOptionRows.isEmpty()) {
            return;
        }
        int next = dmFocusedIndex + delta;
        if (next < 0) {
            next = 0;
        } else if (next >= dmOptionRows.size()) {
            next = dmOptionRows.size() - 1;
        }
        if (next != dmFocusedIndex) {
            dmFocusedIndex = next;
            refreshDanmakuOverlayRows();
        }
    }

    /** ←→：跳转上/下一分组首个选项（官方子页分组语义；首/末组边界停驻）。 */
    private void jumpDmGroup(int delta) {
        if (dmGroupStarts.isEmpty()) {
            return;
        }
        int g = currentDmGroup();
        int target = g + delta;
        if (target < 0 || target >= dmGroupStarts.size()) {
            return;
        }
        int next = dmGroupStarts.get(target);
        if (next != dmFocusedIndex) {
            dmFocusedIndex = next;
            refreshDanmakuOverlayRows();
        }
    }

    /** 当前焦点所属分组索引（dmGroupStarts 中 ≤ dmFocusedIndex 的最大者）。 */
    private int currentDmGroup() {
        int g = 0;
        for (int i = 0; i < dmGroupStarts.size(); i++) {
            if (dmGroupStarts.get(i) <= dmFocusedIndex) {
                g = i;
            }
        }
        return g;
    }

    /**
     * OK：选中/翻转焦点选项并即时生效。
     *  开关 → setDanmakuEnabled（既有口径：显隐 + 提示 + 底栏标签）；
     *  radio → 写 Prefs + applyDanmakuSettings（overlay 右侧透明区即时可见效果）；
     *  类型 checkbox → 翻转 dm_type_mask 位 + applyDanmakuSettings。
     * 值变更不打 toast（勾选标记 + 右侧实时弹幕即反馈；官方 overlay 同无提示）。
     */
    private void activateDmOption() {
        if (dmFocusedIndex < 0 || dmFocusedIndex >= dmOptionMeta.size()) {
            return;
        }
        int[] meta = dmOptionMeta.get(dmFocusedIndex);
        int settingId = meta[0];
        int kind = meta[1];
        int val = meta[2];
        if (settingId == DM_SET_SWITCH) {
            setDanmakuEnabled(!danmakuEnabled);
        } else if (settingId == DM_SET_REMEMBER) { // 5205：翻转记忆开关；开时立即落盘当前状态
            boolean on = !Prefs.getDanmakuSwitchSave();
            Prefs.setDanmakuSwitchSave(on);
            if (on) {
                Prefs.setDanmakuSwitchPersisted(danmakuEnabled);
            }
        } else if (settingId == DM_SET_BOTTOM_BLANK) { // 5206：翻转防挡并即时应用
            Prefs.setDanmakuBottomBlank(!Prefs.getDanmakuBottomBlank());
            applyDanmakuSettings();
        } else if (kind == DM_KIND_RADIO) {
            switch (settingId) {
                case DM_SET_OPACITY:
                    Prefs.setDanmakuOpacity(val);
                    break;
                case DM_SET_FONT:
                    Prefs.setDanmakuFontStep(val);
                    break;
                case DM_SET_AREA:
                    Prefs.setDanmakuDisplayArea(val);
                    break;
                case DM_SET_SPEED:
                    Prefs.setDanmakuSpeedStep(val);
                    break;
                default:
                    break;
            }
            applyDanmakuSettings();
        } else { // 类型 checkbox：位翻转
            int mask = Prefs.getDanmakuTypeMask();
            Prefs.setDanmakuTypeMask((mask & val) == 0 ? (mask | val) : (mask & ~val));
            applyDanmakuSettings();
        }
        refreshDanmakuOverlayRows(); // 勾选标记随值更新
    }

    /** 焦点行自动滚动进可视区（ScrollView；post 待布局后取真实 top/height）。 */
    private void scrollDmFocusIntoView() {
        if (dmSettingsScroll == null || dmFocusedIndex >= dmOptionRows.size()) {
            return;
        }
        final View row = dmOptionRows.get(dmFocusedIndex);
        dmSettingsScroll.post(new Runnable() {
            @Override
            public void run() {
                if (row.getHeight() <= 0) {
                    return; // 未完成布局：跳过（下次焦点变更/打开时会再触发）
                }
                int scrollY = dmSettingsScroll.getScrollY();
                int rowTop = row.getTop();
                int rowBottom = rowTop + row.getHeight();
                int viewH = dmSettingsScroll.getHeight();
                if (rowTop < scrollY) {
                    dmSettingsScroll.scrollTo(0, rowTop);
                } else if (rowBottom > scrollY + viewH) {
                    dmSettingsScroll.scrollTo(0, rowBottom - viewH);
                }
            }
        });
    }

    /** Prefs 弹幕设置 → DanmakuView（onCreate/onNewIntent 调用；播放页启动即生效）。 */
    private void applyDanmakuSettings() {
        if (danmakuView == null) {
            return;
        }
        float[] fontScales = {0.8f, 1.0f, 1.3f};   // 小/中/大
        float[] speedFactors = {1.3f, 1.0f, 0.75f}; // 慢/适中/快
        int fontStep = Math.max(0, Math.min(2, Prefs.getDanmakuFontStep()));
        int speedStep = Math.max(0, Math.min(2, Prefs.getDanmakuSpeedStep()));
        danmakuView.setEnabled(danmakuEnabled);
        danmakuView.setOpacityPercent(Prefs.getDanmakuOpacity());
        danmakuView.setFontScalePercent(fontScales[fontStep]);
        danmakuView.setDisplayArea(Prefs.getDanmakuDisplayArea());
        danmakuView.setBottomBlank(Prefs.getDanmakuBottomBlank()); // 5206 即时生效
        danmakuView.setSpeedFactor(speedFactors[speedStep]);
        danmakuView.setTypeMask(Prefs.getDanmakuTypeMask());
        if (BuildConfig.DEBUG) { // P2-C：DEBUG 门控（启动一次性诊断日志，release 零输出）
            android.util.Log.i(TAG, "danmaku settings applied: opacity="
                    + Prefs.getDanmakuOpacity() + ", fontStep=" + fontStep
                    + ", area=" + Prefs.getDanmakuDisplayArea()
                    + ", speedStep=" + speedStep + ", typeMask=0x"
                    + Integer.toHexString(Prefs.getDanmakuTypeMask()));
        }
    }

    /** 5 键菜单/图标行「设置」项：收起控制条并打开设置面板（修复旧版唤不出口碑问题的显式入口）。 */
    private void openSettingsPanel() {
        if (settingsPanel == null) {
            return;
        }
        // 面板已打开时（焦点停在「设置」项上再按 OK）：按钮 performClick 会截获 DPAD_CENTER，
        // Activity.onKeyDown 不再触发；此处把该次 OK 转发为面板「确认」（弹幕设置行→开 overlay），
        // 避免重开面板把选中行重置回首行。
        if (settingsPanel.isOpen()) {
            settingsPanel.onPanelKeyDown(KeyEvent.KEYCODE_DPAD_CENTER);
            return;
        }
        // 保留控制条可见：设置面板是其子层，BACK 逐层关闭（面板 → 控制条 → 退出）
        // fix-settings-close-focus：打开前记录来源项（同 openOptionPanel 口径：OK 点击时
        // 持焦的菜单项；须在 open() 之前取、且菜单可见时才有效）。BACK/MENU 关面板时
        // placeSettingsCloseFocus() 优先把焦点交还本项；非菜单打开（无焦点）不记录。
        View sourceAtOpen = menuVisible ? getCurrentFocus() : null;
        settingsPanelReturnFocus = sourceAtOpen != null && sourceAtOpen.isShown()
                ? sourceAtOpen : null;
        // 直播未取流（currentLivePlayInfo==null）时线路数未知：传 0 哨兵——
        // 面板不得钳制/落盘持久化 line_index（与底栏 handleLineToggle count<=0
        // 安全返回同口径），取流后重新打开面板才按真实线数归一。
        settingsPanel.setLineCount(isLive
                ? (currentLivePlayInfo != null && currentLivePlayInfo.lineUrls != null
                        ? currentLivePlayInfo.lineUrls.size() : 0)
                : currentLineCount);
        // 901 弹幕开关行值取运行时当前态（勿用 Prefs 缺省），须在 open() 前同步。
        settingsPanel.setDanmakuVisible(danmakuEnabled);
        settingsPanel.open();
        android.util.Log.i(TAG, "settings panel opened (menu kept visible for layered BACK)");
    }

    /**
     * fix-settings-close-focus：设置面板关闭后的确定性焦点放置（BACK/MENU 关面板共用）。
     *
     * 旧路径（onKeyDown 设置分支）只在 menuVisible 时对 btnMenuSettings 裸 requestFocus：
     * ① 无 isShown/返回值校验、无兜底——放置失败时焦点悬空原地（若此前已被清焦即 (none)）；
     * ② 不记录来源项——从图标行「设置」打开也跳到菜单行「设置」（实测：btn_icon_settings
     *    开面板 → BACK 后焦点跳 btn_menu_settings，跨行乱跳）；
     * ③ menuVisible=false（面板打开期间控制条被收起的异常路径）时完全不放置。
     *
     * 现口径（沿用 closeOptionPanel/closeShareDialog/closeCommentPanel 的「来源项优先 →
     * 兜底 showMenu 默认」约定与失败安全三件套，不改 showMenu 默认焦点逻辑本身）：
     * - 优先回打开面板时记录的来源项（isShown 校验）；
     * - 放置统一走 placeMenuDefaultFocus 三件套（残留焦点守卫 + requestFocus 返回值
     *   校验 + 失败清焦重试一次）；
     * - 来源不可用或放置失败 → 兜底 menuDefaultFocusTarget()（VOD/PGC=player_seek_bar、
     *   直播=首个可见菜单项——与 showMenu 默认焦点完全一致）；进度条目标再失败时
     *   firstVisibleMenuItem() 末级兜底（与 showMenu 的末级兜底同构）；
     * - 面板打开期间控制条被收起（异常）→ showMenu() 重新唤出控制条并按默认口径放置，
     *   来源项仍可用则再交还来源（同其它面板关闭时 showMenu() 的语义）。
     * 关闭后焦点必有落点（来源项或 showMenu 默认目标），绝不悬空 (none)。
     */
    private void placeSettingsCloseFocus() {
        View source = settingsPanelReturnFocus;
        settingsPanelReturnFocus = null;
        if (!menuVisible) {
            // 异常路径：面板打开期间控制条被收起——showMenu() 重新唤出控制条并放置
            // 默认焦点（与关闭其它面板时的 showMenu() 语义一致）；来源项随控制条恢复
            // 可见后仍可用则优先交还来源。
            showMenu();
            if (source != null && source.isShown()) {
                placeMenuDefaultFocus(source);
            }
            android.util.Log.i(TAG, "settings panel close: menu was hidden -> showMenu default focus");
            return;
        }
        // 常规分层 BACK：控制条仍可见——优先回来源项，失败兜底 showMenu 默认焦点目标。
        if (source != null && source.isShown()) {
            if (placeMenuDefaultFocus(source)) {
                android.util.Log.i(TAG, "settings panel close: focus returned to source");
                return;
            }
        }
        View fallback = menuDefaultFocusTarget();
        if (fallback != null && !placeMenuDefaultFocus(fallback) && fallback == seekBar) {
            View lastResort = firstVisibleMenuItem();
            if (lastResort != null) {
                placeMenuDefaultFocus(lastResort);
            }
        }
        android.util.Log.i(TAG, "settings panel close: focus fell back to menu default target");
    }

    private void updateMenuDanmakuLabel() {
        if (tvMenuDmLabel != null) {
            tvMenuDmLabel.setText(danmakuEnabled
                    ? R.string.player_menu_dm_state_on : R.string.player_menu_dm_state_off);
        }
        if (btnIconDanmaku != null) {
            btnIconDanmaku.setAlpha(danmakuEnabled ? 1f : 0.5f);
        }
    }

    private void updateMenuQualityLabel() {
        if (tvMenuQualityLabel != null) {
            // G5-07：底栏清晰度 = 分辨率+等级名（官方「480P 标清」）
            // audit-quality-silent 方案 A：按实际生效档展示（displayQuality）——
            // 源封顶钳回后不再停留请求档，与面板 ✓ 一致；起播前回退请求偏好。
            tvMenuQualityLabel.setText(Prefs.qualityLabelDesc(displayQuality()));
        }
    }

    private void updateMenuSpeedLabel() {
        if (tvMenuSpeedLabel != null) {
            tvMenuSpeedLabel.setText(getString(R.string.player_menu_speed_value,
                    PlayerSettingsPanel.speedLabel(
                            PlayerSettingsPanel.getPlaybackSpeed(this))));
        }
    }

    /** 控制条显示时统一刷新各菜单项文案/状态。 */
    private void updateMenuLabels() {
        updateMenuDanmakuLabel();
        updateMenuQualityLabel();
        updateMenuSpeedLabel();
    }

    // ---------------------------------------------------------------- 直播实时弹幕（WS）

    /**
     * 拉起直播弹幕：WBI → getDanmuInfo → WS（client 内部处理鉴权/心跳/重连/风控）。
     * 仅直播模式调用；已在连接中则幂等跳过。与 VOD 弹幕互斥：直播不加载 seg.so。
     */
    private void startLiveDanmaku() {
        if (!isLive || roomId <= 0) {
            return;
        }
        if (liveDanmakuClient != null && liveDanmakuClient.isActive()) {
            return; // 已在连接/已连接
        }
        liveDanmakuWanted = true;
        liveDanmakuErrorShown = false;
        LiveDanmakuClient client = new LiveDanmakuClient(new LiveDanmakuClient.Callback() {
            @Override
            public void onConnected() {
                liveDanmakuErrorShown = false;
                android.util.Log.i(TAG, "live danmaku connected room=" + roomId);
            }

            @Override
            public void onDanmaku(String text, String user, int color, long tsMs) {
                // 兼容回落路径：飞行弹幕走 onDanmakuEx；右侧聊天列喂同一条流
                if (liveChatAdapter != null && liveChatColumn != null
                        && liveChatColumn.isShown() && danmakuEnabled) {
                    liveChatAdapter.addMessage(text, user, color);
                }
            }

            @Override
            public void onDanmakuEx(String text, String user, int color, long tsMs,
                                    int mode, int fontSize) {
                // 飞行弹幕（直播默认形态）：墙上时钟模式推入 DanmakuView
                if (danmakuView != null && danmakuView.isLiveMode() && danmakuEnabled) {
                    DanmakuItem item = new DanmakuItem();
                    item.text = text;
                    item.color = color;
                    item.mode = mode;
                    item.fontSize = fontSize > 0 ? fontSize : 25;
                    item.progressMs = tsMs;
                    danmakuView.pushLive(item);
                }
                // impl-live-chat-column：右侧聊天列（官方 persistent 装饰）。门控：
                // 列已显示（isShown 含 isLive+祖先链）&& 弹幕总开关开（与 overlay
                // 同口径：弹幕关 → 任何弹幕文字不再渲染）。适配器内 100ms 窗口合并
                // 刷新、50 条上限，无逐条 UI 抖动；主线程回调（client 已 post main）。
                if (liveChatAdapter != null && liveChatColumn != null
                        && liveChatColumn.isShown() && danmakuEnabled) {
                    liveChatAdapter.addMessage(text, user, color);
                }
            }

            @Override
            public void onError(String message, boolean willRetry) {
                android.util.Log.w(TAG, "live danmaku error: " + message
                        + " willRetry=" + willRetry);
                if (liveDanmakuErrorShown) {
                    return; // 重连期间只提示一次，避免刷屏
                }
                liveDanmakuErrorShown = true;
                if (danmakuEnabled) {
                    showHint(getString(R.string.player_live_danmaku_error, message));
                }
            }

            @Override
            public void onClosed() {
                android.util.Log.i(TAG, "live danmaku closed room=" + roomId);
            }
        });
        liveDanmakuClient = client;
        client.start(roomId);
    }

    /** 仅关闭 WS 连接（onPause 路径）：保留 wanted 标记，onResume 可恢复。 */
    private void closeLiveDanmakuConnection() {
        if (liveDanmakuClient != null) {
            android.util.Log.i(TAG, "close live danmaku (background): "
                    + liveDanmakuClient.statsLine());
            liveDanmakuClient.close();
            liveDanmakuClient = null;
        }
    }

    /** 停止直播弹幕（切房间/退出/转 VOD）：关 WS + 清列表 + 清标记。 */
    private void stopLiveDanmaku() {
        if (liveDanmakuClient != null) {
            liveDanmakuClient.close();
            liveDanmakuClient = null;
        }
        liveDanmakuWanted = false;
        if (liveDanmakuOverlay != null) {
            liveDanmakuOverlay.clear();
        }
        // impl-live-chat-column：清右侧聊天列（旧房间/旧内容消息不得残留）。
        // onDestroy 经本方法 → 适配器同时移除待执行 flush 任务（Handler 回调清零）。
        if (liveChatAdapter != null) {
            liveChatAdapter.clear();
        }
    }

    private void toggleMenu() {
        if (menuVisible) {
            hideMenu();
        } else {
            showMenu();
        }
    }

    /** 显示底部控制条（官方 GM-040）：图标行+进度行+两行菜单行（行1互动/行2播控）+分段计时+按键提示+剧集tab。 */
    private void showMenu() {
        menuVisible = true;
        // TRI-13：队列数据可能在上次 applyMenuVisibilityForContent 后晚到
        // （PGC fetchPgcSeasonDetail 异步），开菜单时按当前队列重判「播放列表」门控。
        refreshPlaylistEntryVisibility();
        updateMenuLabels();
        // audit-player-menu-parity P1：菜单打开即静默刷新互动状态（同一 aid 只拉一次，
        // 见 refreshInteractionState 的 interactStateAid 防重）；登录前/状态未达时
        // 文案保持默认（点赞/收藏/投币），首次点击或状态到达后切换为已点赞/已收藏等。
        updateInteractionLabels();
        refreshInteractionState(false);
        updateTabSelectedStates();
        // fix-scrim-state-ready 缺陷2：菜单打开时同步恢复 topBar 为 VISIBLE——
        // 缓冲中 syncStateOverlayBars 已置 topBar GONE，而 showOverlay 只恢复
        // alpha 不恢复可见性；缺此行时「缓冲中 DOWN 唤出控制条」后 topBar
        // （标题/UP/在线人数/清晰度/LIVE/Logo）会持续 GONE。与 syncStateOverlayBars
        // 语义成对：菜单打开 → 顶/底栏都可见并浮在遮罩之上（top_bar 无 focusable
        // 子项，置显不影响 DPAD 焦点路由）。
        // impl-live-info-block：直播形态顶栏恒 GONE（官方直播无顶栏，信息在左下块）——
        // 此处置显加 !isLive 门控，否则菜单一开 VOD 顶栏（标题/在线/清晰度/Logo）
        // 又从 applyLiveInfoBlockUi 的 GONE 态冒出来。VOD/PGC 行为不变。
        if (topBar != null && !isLive) {
            topBar.setVisibility(View.VISIBLE);
        }
        if (bottomBar != null) {
            bottomBar.setVisibility(View.VISIBLE);
            bottomBar.setAlpha(1f);
        }
        // impl-live-info-persistent：菜单开合不隐藏 persistent 信息块；此处保持
        // 幂等同步（仅按 isLive && liveInfoLoaded 判定，底栏/菜单开合无影响）。
        syncLiveInfoBlockVisibility();
        showOverlay();
        // fix-overlay-auto-hide：控制条显示即排定 3s 自动隐藏（无按键活动收起，对齐
        // 官方 TV 播放器）。
        scheduleMenuAutoHide();
        // fix-menu-default-seekbar：默认焦点 = 进度条 player_seek_bar（进度行可见时）。
        // 官方 TV 语义：唤出控制条后按 OK 应直接暂停——旧默认焦点 btnMenuDanmaku（行1 互动
        // 首项）使 DOWN 唤条后 OK 误触弹幕开关，暂停需 DOWN→UP→OK 三步（TCL 真机 2026-12-09
        // 复核）；现默认焦点落进度行，DOWN（或 UP/MENU/OK）唤条 → OK 立即暂停（再按恢复——
        // wireSeekBarFocusKeys 对聚焦 seekbar 的 OK 消费为播/暂）。
        // 直播形态：applyLiveInfoBlockUi 已置进度行 GONE → seekBar.isShown()==false，
        // requestFocus 必失败（View.canTakeFocus 可见性校验）→ menuDefaultFocusTarget 兜底
        // 到首个可见菜单项（互动行优先 = btnMenuDanmaku，直播唯一可见互动项——与旧默认一致，
        // 直播行为零变化）。不可写死 seekBar：默认焦点指向 GONE 视图 = 焦点无落点。
        // 失败安全三件套不变（与 focusMenuButton/restoreMenuFocusAfterLiveSquareReturn 同套），
        // 仅作用对象换为新目标：① 残留焦点守卫——隐藏（!isShown）持有者是非法锚点，先清焦
        // （round23 实测：UGC→PGC 切换后首次开菜单焦点落图标行 col0——晚到数据/淡出叠层
        // 残留持有者会阻挡新目标，requestFocus 不校验祖先可见性）；② 校验 requestFocus
        // 返回值；③ 失败清焦后重试一次。onNewIntent 侧另有换内容清焦（见其 else 分支）双保险。
        // 三件套耗尽仍无法持焦（仅可能为进度条目标，瞬时焦点冲突）→ 末级兜底首个可见菜单项，
        // 确保默认焦点必有落点（OK 有确定消费者）。
        View defaultFocus = menuDefaultFocusTarget();
        if (defaultFocus != null) {
            boolean placed = placeMenuDefaultFocus(defaultFocus);
            if (!placed && defaultFocus == seekBar) {
                View fallback = firstVisibleMenuItem();
                placed = fallback != null && placeMenuDefaultFocus(fallback);
            }
            if (!placed) {
                android.util.Log.w(TAG, "menu default focus placement failed");
            }
        }
        android.util.Log.i(TAG, "menu shown");
    }

    /**
     * fix-menu-default-seekbar：控制条默认焦点目标。
     * VOD/PGC（进度行可见）→ 进度条 player_seek_bar：唤条后 OK = 播/暂一步到位
     * （wireSeekBarFocusKeys 消费聚焦 seekbar 的 OK）。直播（applyLiveInfoBlockUi 置
     * 进度行 GONE，seekBar.isShown()==false）→ 首个可见菜单项：互动行优先
     * （btnMenuDanmaku——直播唯一可见互动项，与旧默认一致），其次播控行。
     * 两菜单行均不可用（布局损坏）→ null，showMenu 跳过焦点放置（与旧 btnMenuDanmaku
     * null 守卫一致）。
     */
    private View menuDefaultFocusTarget() {
        if (seekBar != null && seekBar.isShown()) {
            return seekBar;
        }
        return firstVisibleMenuItem();
    }

    /**
     * 两菜单行首个可见项（互动行优先 → 播控行，与 recoverMenuFocus 的行优先一致）；
     * isShown 校验自身+祖先可见性（直播 GONE 项/隐藏面板芯片不误选）。
     */
    private View firstVisibleMenuItem() {
        View[][] rows = new View[][]{rowItems(ROW_MENU), rowItems(ROW_MENU2)};
        for (View[] items : rows) {
            if (items == null) {
                continue;
            }
            for (View item : items) {
                if (item != null && item.isShown()) {
                    return item;
                }
            }
        }
        return null;
    }

    /**
     * 失败安全焦点放置（与 focusMenuButton/restoreMenuFocusAfterLiveSquareReturn 同套三件套）：
     * ① 残留焦点守卫——隐藏（!isShown）持有者是非法锚点，先清焦（requestFocus 不校验
     * 祖先可见性，残留持有者会阻挡新目标）；② 校验 requestFocus 返回值；③ 失败清焦后
     * 重试一次。
     * @return true = 焦点已落目标（requestFocus 接受）。
     */
    private boolean placeMenuDefaultFocus(View target) {
        View focused = getCurrentFocus();
        if (focused != null && focused != target && !focused.isShown()) {
            focused.clearFocus();
        }
        if (target.requestFocus()) {
            return true;
        }
        clearActivityFocus();
        return target.requestFocus();
    }

    private void hideMenu() {
        menuVisible = false;
        // fix-overlay-auto-hide：菜单收起即撤销自动隐藏回调（BACK/MENU 手动收起或
        // 自动隐藏自身触发均适用；防残留回调在后续显示周期误触）。
        handler.removeCallbacks(menuHideRunnable);
        if (bottomBar != null) {
            bottomBar.setVisibility(View.GONE);
            bottomBar.clearFocus();
        }
        // 同步收起选集面板：控制条隐藏后面板不得残留 VISIBLE——否则晚到的 PGC 数据
        // 会向隐藏面板补芯片并抢焦点（requestFocus 不校验祖先可见性）。
        // 「BACK 只关面板、焦点回 btnTabEpisodes」路径（onKeyDown 焦点在面板内分支）
        // 自行置 GONE 且不经此处，行为保持不变。
        if (episodePanel != null) {
            episodePanel.setVisibility(View.GONE);
        }
        // TRI-13：收起菜单即退出播放列表态（防下次开菜单误判 playlistOpen 拦截 BACK）。
        playlistOpen = false;
        clearActivityFocus(); // 确保后续 OK 不被焦点条目截获、能到 Activity（播/暂）
        // impl-live-info-persistent：菜单关闭后保持幂等同步（persistent 不依赖底栏
        // 显隐；VOD/PGC 恒 GONE）。
        syncLiveInfoBlockVisibility();
        scheduleOverlayHide();
        android.util.Log.i(TAG, "menu hidden");
    }

    // ---------------------------------------------------------------- impl-live-menu：内容形态菜单分化

    /**
     * impl-live-info-persistent：直播底栏单行化（官方 common_live_v2 单行 + persistent
     * 信息块几何对齐）。
     *
     * <p>官方证据：`menu_v2_default.json` 的 common_live_v2 首组 tab = 35 弹幕/40 开播
     * 提醒/41 直播广场/8 清晰度/51 用手机看/46 更多（单行）；layout_live_decoration_widget
     * 0x7f0c0191 的 video_title_fl 底边 = 画布 y 576−85.33 = 490.67，恰压单行菜单顶边
     * 490（row2 底带：marginBottom 32dp + 高 25.33dp → 画布顶 490.4）——persistent 常驻
     * 信息块与菜单零叠压的前提。我方 VOD/PGC 保持 XML 两行菜单与焦点数组契约
     * （PlayerMenuRowOrderTest 校验 XML 行1 顺序）；直播形态仅将行1 唯一保留项
     * btnMenuDanmaku 运行时并入行2（btnMenuNext 占位之后，直播 next GONE 故为可见
     * 首项；几何落 [490,528] 带）、行1 容器 GONE；
     * 切回 VOD/PGC 时原位（行1 index 0）迁回并恢复行1 VISIBLE，XML/行1 序零改动。
     *
     * <p>焦点面：直播形态 rowItems(ROW_MENU) 返回空行、rowItems(ROW_MENU2) 返回
     * liveMenuRow2Items（[btnMenuNext(GONE), btnMenuDanmaku, btnMenuLiveBooking,
     * btnMenuLiveSquare, btnMenuQuality, btnMenuWatchPhone, btnMenuMore,
     * btnMenuSpeed, btnMenuFollow, btnMenuSettings, btnMenuReport]，与行2 实际
     * 布局序一致：可见序 = 官方 common_live_v2 弹幕→开播提醒→直播广场→清晰度
     * →用手机看→更多(46)→举报(47)；弹幕居 index1 与图标行 btnIconDanmaku
     * 同列，GONE 项由既有 isShown 校验跳过）。VOD/PGC 仍用既有
     * menuRowItems/menuRow2Items，行为逐字节不变。
     */
    private void applyLiveMenuRowLayout() {
        if (playerMenuRow == null || playerMenuRow2 == null || btnMenuDanmaku == null) {
            return;
        }
        if (isLive) {
            if (btnMenuDanmaku.getParent() != playerMenuRow2) {
                ViewGroup.LayoutParams lp = btnMenuDanmaku.getLayoutParams();
                if (lp != null) {
                    menuDanmakuRow1Lp = lp;
                }
                ViewGroup oldParent = (ViewGroup) btnMenuDanmaku.getParent();
                if (oldParent != null) {
                    oldParent.removeView(btnMenuDanmaku);
                }
                ViewGroup.LayoutParams useLp = menuDanmakuRow1Lp != null
                        ? menuDanmakuRow1Lp
                        : new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT);
                // 行2 XML 序：btnMenuNext → btnMenuLiveBooking → btnMenuLiveSquare →
                // btnMenuQuality → btnMenuWatchPhone → btnMenuMore → btnMenuSpeed →
                // btnMenuFollow → btnMenuSettings → btnMenuLine → btnMenuPlaylist →
                // btnMenuReport。
                // 弹幕插在 btnMenuNext 之后（直播 next GONE，故为视觉首项），使实际
                // 布局序与 liveMenuRow2Items 数组序、可见序一致：
                // 弹幕(35) → 开播提醒(40) → 直播广场(41) → 清晰度(8) → 用手机看(51)
                // → 更多(46) → 举报(47)。TRI-06：47 官方为行0 之后的独立末行 tab，本
                // app 压缩单行后置行2 末尾（可见序在 46 之后），35/40/41/8/51/46
                // 官方相对序不变（46 居 51 之后、倍速之前，见 liveMenuRow2Items）。
                int nextSlot = playerMenuRow2.indexOfChild(btnMenuNext);
                int insertAt = nextSlot >= 0 ? nextSlot + 1 : 0;
                playerMenuRow2.addView(btnMenuDanmaku, insertAt, useLp);
            }
            playerMenuRow.setVisibility(View.GONE);
            if (liveMenuRow2Items == null) {
                // 数组序：btnMenuNext 占位（直播 GONE，被 isShown 跳过）→ btnMenuDanmaku
                // 居 index1，与图标行 btnIconDanmaku（index1）上下同列：直播态图标行
                // DOWN 仍落首个可见项弹幕（既有验收口径）；其后严格按行2 XML 序
                // （开播提醒→直播广场→清晰度→用手机看→更多(46)→倍速→追番→设置→
                // 线路(14)→举报(47)）；直播下倍速/追番/设置 GONE，更多(46) 居 51
                // 之后（官方 common_live_v2 首组末项相对位）。官方 type=14 在
                // common_live_v2 的 list[3]（弹幕设置行之后、举报 list[4] 之前），
                // 压缩单行后置于设置之后、举报之前，既有项相对序不变；播放列表
                // 无直播队列不入直播数组。
                liveMenuRow2Items = new View[]{btnMenuNext, btnMenuDanmaku, btnMenuLiveBooking,
                        btnMenuLiveSquare, btnMenuQuality, btnMenuWatchPhone, btnMenuMore,
                        btnMenuSpeed, btnMenuFollow, btnMenuSettings, btnMenuLine,
                        btnMenuReport};
            }
            return;
        }
        // VOD/PGC：迁回 XML 原父容器（行1 index 0）并恢复行1 容器可见（XML 默认态）。
        if (btnMenuDanmaku.getParent() != playerMenuRow) {
            ViewGroup.LayoutParams restoreLp = menuDanmakuRow1Lp != null
                    ? menuDanmakuRow1Lp : btnMenuDanmaku.getLayoutParams();
            ViewGroup oldParent = (ViewGroup) btnMenuDanmaku.getParent();
            if (oldParent != null) {
                oldParent.removeView(btnMenuDanmaku);
            }
            playerMenuRow.addView(btnMenuDanmaku, 0, restoreLp);
        }
        playerMenuRow.setVisibility(View.VISIBLE);
    }

    /**
     * 按内容形态应用底栏菜单项可见性（官方双形态架构：VOD/PGC = detail_common_v159_ogv/_ugc
     * 两行菜单；直播 = common_live_v2/_square，note #474）。
     * - 直播：仅保留 弹幕/开播提醒/直播广场/清晰度/用手机看（官方单行可见序）。点赞/收藏/投币/分享（行1）
     *   与 下一集/倍速/设置（行2）GONE——官方直播底栏（common_live_v2：35 弹幕/
     *   40 开播提醒/41 直播广场/8 清晰度/51 用手机看/46 更多）无任何互动项，亦无「设置」；
     *   GONE 项由既有焦点机制自动跳过（focusMenuButton/moveMenuFocusVertical 的 isShown
     *   校验、recoverMenuFocus 的 isShown 校验），行内 LEFT/RIGHT 环形只在可见项间转；
     *   showMenu 默认焦点=进度条，直播形态进度行 GONE → menuDefaultFocusTarget 兜底首个
     *   可见菜单项（互动行优先=行1 弹幕，与旧默认一致）。
     * - VOD/PGC：完全复原既有两行菜单（直播广场项 GONE），行为与改动前逐字节一致。
     * TRI-33：46「更多」已接——官方 common_live_v2 首组 tab 第 6 项
     * （menu_v2_default.json type=46/name=更多，位于 51 用手机看之后），
     * common_live 显式声明其 button 子组 901 弹幕开关 / 903 问题反馈；
     * 本 app 置 liveMenuRow2Items 的 WatchPhone 之后（btnMenuMore），仅直播
     * 可见，OK 打开直播专用子面板（901 复用 toggleDanmaku；903 暂停后开
     * HelpFeedbackActivity，官方 /faq + 随后暂停，见 openLiveMorePanel）。
     * 14 线路直播已接（btnMenuLine 按 liveLineList 非空可见，list[3] 相对位）；
     * 47 举报见 btnMenuReport。
     * 开播提醒（type 40）见 impl-live-booking（btnMenuLiveBooking，官方语义 = 关注/取关主播）。
     * 调用点：onCreate 起播前（含错误态早退分支之前）/ onNewIntent 切内容 /
     * startLiveFlow（直播流重连/重取：restartPlayback 切清晰度、错误态重试均重入）。
     */
    private void applyMenuVisibilityForContent() {
        // impl-live-info-persistent：直播单行菜单几何（在显隐与焦点使用前完成形态布局）
        applyLiveMenuRowLayout();
        // 行1（互动行）：直播形态仅留弹幕（弹幕本身两形态均可用，不动）。
        // 官方行1序 弹幕/点赞/不感兴趣/收藏/投币/分享；同形态门控。
        setMenuButtonVisible(btnMenuLike, !isLive);
        // TRI-07：不感兴趣（34）仅 VOD/PGC（官方 detail_common_v159* 行1）；
        // 直播页无此项（行1 容器 GONE），同 like/fav/coin 置 !isLive。
        setMenuButtonVisible(btnMenuDisliked, feedbackEntryVisible(isLive));
        setMenuButtonVisible(btnMenuFav, !isLive);
        setMenuButtonVisible(btnMenuCoin, !isLive);
        // impl-share：分享（官方 type=44）与点赞/收藏/投币同形态门控——官方分享在 VOD/PGC
        // 底栏（detail_common_v159），直播底栏（common_live_v2）无此项；直播下 GONE。
        setMenuButtonVisible(btnMenuShare, !isLive);
        // 行2（播控行）：直播形态隐藏 下一集/倍速/设置、显示 直播广场
        // （官方直播底栏 common_live_v2 无「设置」；清晰度两形态均可用，不动）。
        setMenuButtonVisible(btnMenuNext, !isLive);
        setMenuButtonVisible(btnMenuSpeed, !isLive);
        setMenuButtonVisible(btnMenuSettings, settingsEntryVisible(isLive));
        // 图标行同步隐藏「设置」（官方 common_live_v2 无「设置」入口，图标行
        // btn_icon_settings 直播形态若残留会经 OK 打开 VOD 设置面板）。
        setMenuButtonVisible(btnIconSettings, settingsEntryVisible(isLive));
        setMenuButtonVisible(btnMenuLiveSquare, isLive);
        // TRI-06：直播举报（47）仅直播且 roomId>0 可见——官方各直播页独立末行
        // tab（list 末项），本 app 置行2 末尾（liveMenuRow2Items 末位）；roomId<=0
        // 无反馈请求参数，GONE（同用手机看门控）。VOD/PGC 恒 GONE。
        setMenuButtonVisible(btnMenuReport, liveReportEntryVisible(isLive, roomId));
        // impl-watch-on-phone：用手机看（官方 common_live_v2 type=51）仅直播且房间号
        // 可用可见——roomId<=0（错误态/缺参）时无可编码链接，GONE（与开播提醒同治理：
        // GONE 项由既有焦点机制跳过，不占焦点位）。VOD/PGC 恒 GONE。
        setMenuButtonVisible(btnMenuWatchPhone, isLive && roomId > 0);
        // TRI-33：直播「更多」(46) 仅直播可见（官方 common_live_v2 首组末项，
        // 无 roomId 门控——与 47/51 的 roomId>0 门控不同，46 子面板 901 不需
        // 房间参数）。VOD/PGC 恒 GONE（VOD/PGC「更多」由设置面板 type=9 承载，
        // 两套互斥，见 openLiveMorePanel）。
        setMenuButtonVisible(btnMenuMore, liveMoreEntryVisible(isLive));
        // impl-follow-tv-auth：追番（官方菜单项 50/48）仅 PGC 可追形态显示——非直播
        // 且 epId>0 且 seasonId>0（season_id 是 /x/tv/follow/* 必填参数，缺失无从
        // 追起；门槛与 schedulePgcEpisodeFetch 一致）。VOD/直播 GONE——GONE 项由既有
        // 焦点机制自动跳过（focusMenuButton/moveMenuFocusVertical 的 VISIBLE 校验、
        // recoverMenuFocus 的 isShown 校验，与 直播广场/下一集 同构），不占焦点位。
        // 换内容复位（followState/防重入/文案）见 onNewIntent 复位段——本方法只管
        // 显隐，与 like/coin/fav 行的形态门控职责划分一致。
        setMenuButtonVisible(btnMenuFollow, !isLive && epId > 0 && seasonId > 0);
        // 线路（14）：直播按官方 i() liveLineList.size()>0 可见（取流前未解析则 GONE，
        // fetchLiveStream 成功后 refreshLineEntryVisibility 重判）；VOD/PGC 按候选数
        // >=2（单线无切换对象 GONE，见 lineEntryVisible）。
        refreshLineEntryVisibility();
        // TRI-13：「播放列表」按当前队列门控（队列 >=2 且非直播；数据晚到时由
        // showMenu / 队列赋值点再次 refreshPlaylistEntryVisibility 收口）。
        refreshPlaylistEntryVisibility();
        // impl-live-booking：开播提醒（官方菜单项 40）仅直播且房间信息确认
        // live_status==1 可见——未开播（status=0 错误态）/已结束（status=2 结束页）
        // GONE（官方语义：菜单 40 属直播播放器菜单；结束态由结束页自带「开播提醒」
        // 钮承载，菜单整体收起——见 BiliClient.tvLiveBooking 取证注释）。
        // liveStreamingConfirmed 由 startLiveFlow 房间信息回调回填后立即重判显隐
        // （回调内直接 setMenuButtonVisible，不等下一轮本方法）；换内容复位段置
        // false → GONE，新房间信息到达再重判。GONE 项被既有焦点机制跳过（同
        // 追番/直播广场项）。
        setMenuButtonVisible(btnMenuLiveBooking, isLive && liveStreamingConfirmed);
        // impl-live-info-block：直播形态 UI 统一收口——本方法三调用点（onCreate /
        // onNewIntent / startLiveFlow）即信息块与 B 表控件显隐的全部入口，切内容
        // 复位完整（REPORT §5.0/§6.2）。
        applyLiveInfoBlockUi();
        // 形态/显隐变更收口后重写菜单行 nextFocus 可见闭环（直播行2 官方序与
        // VOD/PGC 恢复都覆盖；GONE 项不参与邻接）。
        syncMenuNextFocus();
    }

    /**
     * 菜单行 nextFocus 邻接闭环（按当前形态实际可见项重写；形态/显隐变更点调用）。
     *
     * <p>XML 静态 nextFocus 链只对应 XML 行序；直播形态将 btnMenuDanmaku 迁入行2，
     * 且下一集/倍速/追番/设置等为 GONE。若沿用静态链，LEFT/RIGHT 与兜底 focusSearch
     * 会指向 GONE 控件（reviewer-r4b 缺陷 3）。本方法按 rowItems 顺序取
     * getVisibility()==VISIBLE 的菜单项组成环形邻接并回写 nextFocusLeft/Right，
     * 不可见项指向自身（不残留跨形态引用）；VOD/PGC 切回后同样按可见序重写，
     * 恢复行1/行2 原有闭环。
     */
    private void syncMenuNextFocus() {
        syncRowNextFocus(rowItems(ROW_MENU));
        syncRowNextFocus(rowItems(ROW_MENU2));
    }

    private static void syncRowNextFocus(View[] items) {
        if (items == null || items.length == 0) {
            return;
        }
        boolean[] shown = new boolean[items.length];
        for (int i = 0; i < items.length; i++) {
            shown[i] = items[i] != null && items[i].getVisibility() == View.VISIBLE;
        }
        int[] left = visibleRingNeighbors(shown, -1);
        int[] right = visibleRingNeighbors(shown, 1);
        for (int i = 0; i < items.length; i++) {
            View item = items[i];
            if (item == null) {
                continue;
            }
            int selfId = item.getId();
            int leftId = selfId;
            int rightId = selfId;
            if (shown[i]) {
                if (left[i] >= 0 && items[left[i]] != null) {
                    leftId = items[left[i]].getId();
                }
                if (right[i] >= 0 && items[right[i]] != null) {
                    rightId = items[right[i]].getId();
                }
            }
            item.setNextFocusLeftId(leftId);
            item.setNextFocusRightId(rightId);
        }
    }

    /**
     * 纯函数（JVM 单测）：可见项环形邻接下标。对每个可见项 i，沿 direction
     * （+1 右 / -1 左）寻找下一个可见项下标（最多绕一圈）；不可见项返回 -1。
     * 仅一项可见时左右邻均为自身；无可见项时全 -1。
     */
    static int[] visibleRingNeighbors(boolean[] shown, int direction) {
        int n = shown == null ? 0 : shown.length;
        int[] out = new int[n];
        if (n == 0) {
            return out;
        }
        int step = direction < 0 ? -1 : 1;
        for (int i = 0; i < n; i++) {
            out[i] = -1;
            if (!shown[i]) {
                continue;
            }
            int j = i;
            for (int guard = 0; guard < n; guard++) {
                j = (j + step + n) % n;
                if (shown[j]) {
                    out[i] = j;
                    break;
                }
            }
        }
        return out;
    }

    /** 菜单项可见性小助手：null 守卫（布局损坏兼容），与 setClick 同风格。 */
    private static void setMenuButtonVisible(View v, boolean visible) {
        if (v != null) {
            v.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    /**
     * 底栏「设置」入口可见性纯函数（菜单行 btnMenuSettings + 图标行 btnIconSettings 共用）：
     * 官方直播底栏 common_live_v2 无任何「设置」入口，仅 VOD/PGC 展示。
     * 抽为纯函数供 JVM 单测断言两处显隐口径一致。
     */
    static boolean settingsEntryVisible(boolean isLive) {
        return !isLive;
    }

    // ---------------------------------------------------------------- TRI-33 直播「更多」(46) 子面板纯逻辑

    /**
     * 直播「更多」(46) 入口可见性纯函数：仅直播形态（官方 common_live_v2 /
     * common_live 首组 46；VOD/PGC 底栏无 46，更多由设置面板 type=9 承载）。
     * 与 47 举报 / 51 用手机看 的 roomId&gt;0 门控不同——901 弹幕开关不需房间参数。
     */
    static boolean liveMoreEntryVisible(boolean isLive) {
        return isLive;
    }

    /** 直播「更多」子面板 901 弹幕开关行 id。 */
    static final int LIVE_MORE_DANMAKU = 901;
    /** 直播「更多」子面板 903 问题反馈行 id（官方 /faq，HelpFeedbackActivity）。 */
    static final int LIVE_MORE_FEEDBACK = 903;

    /**
     * 直播「更多」子面板行 id（官方 common_live 46 button 组序：901 弹幕开关 /
     * 903 问题反馈）。903 经 HelpFeedbackActivity 落地（暂停后跳转，
     * MoreMenuData$b.V() 的 /faq + 随后暂停语义）。每次返回新数组防调用方污染。
     */
    static int[] liveMoreRowIds() {
        return new int[]{LIVE_MORE_DANMAKU, LIVE_MORE_FEEDBACK};
    }

    /** 按选中下标取直播「更多」行 id（越界钳制到合法范围，防陈旧下标）。 */
    static int liveMoreRowIdAt(int index) {
        int[] ids = liveMoreRowIds();
        if (ids.length == 0) {
            return -1;
        }
        return ids[Math.max(0, Math.min(index, ids.length - 1))];
    }

    /** 直播「更多」行是否为 903 问题反馈（OK/←→ 分流：903 跳转、901 切换开关）。 */
    static boolean liveMoreRowIsFeedback(int rowId) {
        return rowId == LIVE_MORE_FEEDBACK;
    }

    /** 直播「更多」子面板行数（= liveMoreRowIds().length，单测锚定）。 */
    static int liveMoreRowCount() {
        return liveMoreRowIds().length;
    }

    /** 直播「更多」子面板各行 label 资源 ID（与 liveMoreRowIds 同序）。 */
    static int[] liveMoreRowLabelRes() {
        return new int[]{R.string.player_live_more_danmaku_switch,
                R.string.player_live_more_feedback};
    }

    /** 外部跳转（903 反馈页）前是否须暂停：播放中或待播（playWhenReady）时暂停；
     *  已暂停/无播放意图时 no-op。pauseForFeedback 与纯逻辑单测同源。 */
    static boolean shouldPauseForExternal(boolean isPlaying, boolean playWhenReady) {
        return isPlaying || playWhenReady;
    }

    /** 901 行值资源：与 35 弹幕按钮标签同源（player_menu_dm_state_on/off）。 */
    static int liveMoreDanmakuValueRes(boolean danmakuEnabled) {
        return danmakuEnabled ? R.string.player_menu_dm_state_on
                : R.string.player_menu_dm_state_off;
    }

    /** 打开直播「更多」子面板守卫：仅直播且 overlay 就绪（行数 &gt; 0 由构成保证）。 */
    static boolean canOpenLiveMore(boolean isLive, boolean overlayReady) {
        return isLive && overlayReady && liveMoreRowIds().length > 0;
    }

    /** 子面板 UP/DOWN 环形选行（count 行）；其它键不变。与 onKeyDown liveMore 分支同源。 */
    static int liveMoreNextSelection(int current, int keyCode, int count) {
        if (count <= 0) {
            return current;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            return (current + count - 1) % count;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            return (current + 1) % count;
        }
        return current;
    }

    /**
     * impl-live-info-block：直播形态 UI 收口（applyMenuVisibilityForContent 尾部调用，
     * 三调用点 onCreate/onNewIntent/startLiveFlow 全覆盖）。
     * - 直播：VOD 控件泄漏收口——top_bar 整条 / player_progress_row / player_tab_row /
     *   player_key_hint / btn_icon_next / btn_icon_speed / btn_icon_settings 置 GONE（官方直播页均无，
     *   REPORT §3.1 5559 实测泄漏；自研/无官方实证图标项已移除）。
     *   随后按官方 persistent(true) 常驻口径同步信息块显隐（syncLiveInfoBlockVisibility）。
     * - VOD/PGC：逆操作——上述控件全部恢复 VISIBLE（XML 默认态），信息块 + 底部遮光
     *   GONE。保证 onNewIntent 直播→VOD/PGC 切换后进度行/tab 行/按键提示/顶栏/图标
     *   完整恢复（否则切内容后 VOD 丢控件——REPORT §6.2 镜像风险）。topBar 另复位
     *   alpha=1：直播态 hideOverlay 可能把 alpha 动画到 0，恢复 VISIBLE 后若 alpha
     *   残留 0 会「可见但全透明」；置 1 回到 XML 默认态（加载态 syncStateOverlayBars
     *   仍会按既有逻辑收起，VOD 行为不变）。
     * 焦点面：GONE 项由 focusMenuButton/moveMenuFocusVertical 的 isShown()+requestFocus
     * 双校验跳过（fix-focus-isShown：isShown 含祖先链，进度行/tab 行整行 GONE 时
     * 其子项不会因自身标志 VISIBLE 被误判可聚焦；moveMenuFocusVertical 并跳过整行
     * 不可见的行），iconRowItems 数组不动；信息块全节点 focusable=false，不入任何
     * 焦点数组——DPAD 路由零变化。
     */
    private void applyLiveInfoBlockUi() {
        if (!isLive) {
            // VOD/PGC：信息块恒 GONE + B 表控件逆操作恢复（XML 默认态）
            setMenuButtonVisible(liveInfoBlock, false);
            setMenuButtonVisible(vLiveTitleBg, false);
            // impl-live-chat-column：右侧聊天列 VOD/PGC 恒 GONE（XML 初始 gone 即默认态；
            // 此处显式置 GONE 覆盖直播→VOD/PGC 切内容的残留 VISIBLE，GONE→GONE 幂等 no-op）
            setMenuButtonVisible(liveChatColumn, false);
            // impl-live-end-page：VOD/PGC 恒不显示结束页（与聊天列同口径；onNewIntent
            // 复位段已先复位，此处为错误态早退分支/重复调用的双保险）
            resetLiveEndedPage();
            setMenuButtonVisible(topBar, true);
            if (topBar != null) {
                topBar.setAlpha(1f);
            }
            // 906「进度显示」：VOD/PGC 进度行+计时组按 Prefs 显隐（直播分支恒收口见下）
            applyProgressDisplay();
            setMenuButtonVisible(playerTabRow, true);
            setMenuButtonVisible(playerKeyHint, true);
            setMenuButtonVisible(btnIconNext, true);
            setMenuButtonVisible(btnIconSpeed, true);
            setMenuButtonVisible(btnIconSettings, settingsEntryVisible(false));
            return;
        }
        // 直播：VOD 控件泄漏收口（官方直播页无顶栏/进度条/选集 tab/按键提示/下一集/倍速/设置）
        setMenuButtonVisible(topBar, false);
        setMenuButtonVisible(playerProgressRow, false);
        // 906 直播收口：进度行 GONE 但分段计时组恒 VISIBLE（「● 直播」）——
        // VOD 关 906 后切直播时计时组须强制恢复，不得残留 GONE（与
        // applyProgressDisplay 直播分支同口径）。
        setMenuButtonVisible(playerTimeGroup, true);
        setMenuButtonVisible(playerTabRow, false);
        setMenuButtonVisible(playerKeyHint, false);
        setMenuButtonVisible(btnIconNext, false);
        setMenuButtonVisible(btnIconSpeed, false);
        setMenuButtonVisible(btnIconSettings, settingsEntryVisible(true));
        // impl-live-chat-column / impl-live-info-persistent：右侧聊天列与左下信息块
        // 同属官方 persistent 装饰（0x7f0c0191），仅直播形态显示、不随菜单/底栏/
        // 状态叠层开合收放。z-order 在装饰层（XML 紧跟 player_view，先于
        // danmaku/loading_scrim/bottom_bar）：控制条/菜单/叠层绘制其上，遮挡关系
        // 与官方装饰层一致；全节点 focusable=false，焦点落点零变化。
        setMenuButtonVisible(liveChatColumn, true);
        // 信息块 + 底部遮光按官方 persistent 常驻口径（isLive && 数据到达）
        syncLiveInfoBlockVisibility();
    }

    /**
     * impl-live-info-persistent：直播信息块显隐（官方 persistent(true) 常驻口径）。
     *
     * <p>官方证据：layout_live_decoration_widget（0x7f0c0191）的 LiveDecorationWidget
     * getFunctionWidgetConfig() = Builder().setChronosLevel(0).persistent(true).build()
     * （smali a.smali:2665-2690）；FunctionWidgetConfig.FLAG_PERSISTENT_WIDGET=0x10
     * （FunctionWidgetConfig.smali:37，Builder.smali:295-315）在 functionwidget/a.smali
     * 314-330 使 widget record 常驻，不随控制条/菜单开合或状态叠层隐藏。故可见条件
     * 仅剩形态与数据就绪：isLive && liveInfoLoaded（数据到达前防展示空块——官方
     * widget 亦由 AutoPlayCard 数据绑定标题/分区/人气）。不再依赖 menuVisible /
     * bottomBar 可见性；菜单/底栏/加载叠层与其遮挡关系由 XML 声明序保证（装饰层
     * 置于控制/状态叠层之下）。VOD/PGC：isLive=false → 恒 GONE（no-op）。
     * 触点：applyLiveInfoBlockUi（三调用点）/ showMenu / hideMenu / hideOverlay /
     * syncStateOverlayBars 保持幂等同步。
     */
    private void syncLiveInfoBlockVisibility() {
        if (liveInfoBlock == null) {
            return;
        }
        boolean show = liveInfoBlockVisible(isLive, liveInfoLoaded);
        setMenuButtonVisible(liveInfoBlock, show);
        setMenuButtonVisible(vLiveTitleBg, show);
    }

    /**
     * 纯函数（JVM 单测）：persistent 信息块可见性只取决于直播形态 + 数据到达，
     * 不随菜单/底栏/叠层开关变化（官方 persistent(true) 语义）。
     */
    static boolean liveInfoBlockVisible(boolean isLive, boolean infoLoaded) {
        return isLive && infoLoaded;
    }

    // ---------------------------------------------------------------- impl-live-end-page：直播结束页

    /**
     * 直播流结束信号处理（onPlaybackStateChanged STATE_ENDED && isLive 触发）。
     *
     * 信号依据（现有代码可得的信号，不凭空造）：
     * 1. 主信号 = ExoPlayer {@code STATE_ENDED}（媒体源耗尽触底）。直播流（本实现
     *    实际走 HLS：media3 无 FLV 提取器，FLV 失败自动降级 HLS——onPlayerError
     *    既有链路）被服务端正常关闭时源耗尽 → ENDED；
     * 2. 确认信号 = {@link BiliClient#fetchLiveRoomInfo}（startLiveFlow 既有调用，
     *    非新建链路）的 {@code live_status}：==1 房间仍在直播 → ENDED 系断流误判
     *    （CDN 断连 EOF 等）→ 有界重试一次起播（restartPlayback → startLiveFlow
     *    重取地址）；!=1 → 确认结束；
     * 3. 确认请求失败（网络异常，无法区分断流/结束）→ STATE_ENDED 仍是源耗尽的
     *    直接证据，兜底进结束页（推荐拉取失败则列表留空）。
     *
     * 已知局限（任务报告同步说明）：若 CDN 在流结束后保持连接不关闭（无 EOF），
     * 播放器停留 BUFFERING 而不达 ENDED——本路径不触发（detectStall 直播态早退，
     * 无看门狗），用户可 BACK 退出；不新增轮询信号（超出现有信号面）。
     */
    private void onLiveStreamEnded() {
        if (liveEndedPageShowing) {
            return; // 幂等：ENDED 可能重复回调/确认在途时再触发
        }
        android.util.Log.i(TAG, "live stream ended (STATE_ENDED), confirming room status");
        // 流已结束：加载叠层无意义（结束页/确认重试接管画面）；错误态不会与本态共存
        // （错误路径走 onPlayerError），hideState 为防御性收口。
        hideState();
        BiliClient.fetchLiveRoomInfo(roomId, new BiliClient.Callback<LiveRoomInfo>() {
            @Override
            public void onSuccess(LiveRoomInfo info) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!isLive || liveEndedPageShowing) {
                            return; // 切内容/已进结束页：过期响应丢弃
                        }
                        if (info != null && info.isLive()) {
                            // 房间仍在直播：ENDED 系断流误判 → 有界重试一次（重取流地址）
                            if (!liveEndedRetryUsed) {
                                liveEndedRetryUsed = true;
                                android.util.Log.i(TAG, "room still live (status=1), "
                                        + "retrying live playback after EOF");
                                restartPlayback();
                                return;
                            }
                            android.util.Log.w(TAG, "room still live but stream ended again,"
                                    + " showing end page");
                        }
                        showLiveEndedPage();
                    }
                });
            }

            @Override
            public void onError(String reason) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!isLive || liveEndedPageShowing) {
                            return;
                        }
                        // 房间信息拉取失败：无法确认房间状态，STATE_ENDED 兜底进结束页
                        android.util.Log.w(TAG, "live ended confirm failed: " + reason
                                + "; showing end page");
                        showLiveEndedPage();
                    }
                });
            }
        });
    }

    /**
     * 展示直播结束页（官方 0x7f0c0192 形态）。终态收口：
     * 收菜单/模态层（结束页为唯一终态，其下焦点面/按键路由会盖过终态）→
     * 停弹幕 WS → 标题投官方固定文案（官方静态字符串，见方法内注释）→ 置显 → 拉推荐 →
     * 焦点落首个可聚焦项。幂等守卫 liveEndedPageShowing；异步回调以该标志过滤。
     */
    private void showLiveEndedPage() {
        if (liveEndPage == null || liveEndedPageShowing) {
            return;
        }
        if (!isLive) {
            return; // VOD/PGC 恒不显示（防御双保险；正常路径仅直播触发）
        }
        liveEndedPageShowing = true;
        fetching = false; // 终态复位起播请求标志（live_status=2 入口经 startLiveFlow
        // 置 true 后无对应复位点；结束页终态无在途播放请求，防陈旧标志阻塞后续
        // startPlaybackFlow——onNewIntent 同口径复位）
        // 终态收口：控制条/菜单收起（hideMenu 幂等——menuVisible=false 时仅重复置
        // GONE/清焦，无副作用）；模态层逐一关闭（防其按键路由/焦点面盖过终态）。
        hideMenu();
        if (settingsPanel != null && settingsPanel.isOpen()) {
            settingsPanel.close();
        }
        if (optionPanelOpen) {
            closeOptionPanel();
        }
        if (shareOpen) {
            closeShareDialog();
        }
        if (watchPhoneOpen) {
            closeWatchPhoneDialog();
        }
        if (dmSettingsOpen) {
            closeDanmakuSettingsOverlay();
        }
        if (commentPanel != null && commentPanel.isOpen()) {
            commentPanel.close();
        }
        closeFeedbackPanelSilently(); // 举报/不感兴趣面板亦收口：不走 showMenu 分支，
        // 否则 BACK 关面板会复活菜单盖住结束页；代际作废丢弃在途回调。
        closeLiveMorePanelSilently(); // TRI-33：直播「更多」子面板亦收口（不回焦/不
        // showMenu，否则会复活菜单盖住结束页）
        hideState(); // centerState/加载叠层 GONE（防御性收口）
        // 流已结束：关弹幕 WS + 清聊天列/浮层（stopLiveDanmaku 幂等；onNewIntent/
        // onDestroy 同口径复用）。信息块/聊天列按官方 persistent 装饰语义保留在
        // 半透明遮罩（#b3000000）下，不额外收口。
        stopLiveDanmaku();
        // 标题：恒定官方固定文案——官方 0x7f0c0192 liveTitle 为静态字符串，不显示
        // 房间标题。依据（decoded）：res/layout/APKTOOL_RENAMED_0x7f0c0192.xml liveTitle
        // n0:text「直播已结束，不要错过下次直播哦~」；smali_classes6 .../unite/endPage/
        // c.smali 运行期对 liveTitle 字段无 setText（仅 topMargin LayoutParams 调整）。
        if (tvLiveEndTitle != null) {
            tvLiveEndTitle.setText(R.string.player_live_end_title);
        }
        liveEndPage.setVisibility(View.VISIBLE);
        loadLiveEndRecommendations();
        placeLiveEndFocus();
        android.util.Log.i(TAG, "live end page shown");
    }

    /**
     * 结束页复位（onNewIntent 切内容 / applyLiveInfoBlockUi 非直播形态调用）：
     * 置 GONE + 清终态标志与重试标志 + 清推荐数据（旧房间推荐卡不得残留到
     * 新内容）。持焦复位由调用点既有 clearActivityFocus/hideMenu 链完成（GONE
     * 视图失焦由框架自动处理）。
     */
    private void resetLiveEndedPage() {
        liveEndedPageShowing = false;
        liveEndedRetryUsed = false;
        if (liveEndPage != null && liveEndPage.getVisibility() != View.GONE) {
            liveEndPage.setVisibility(View.GONE);
        }
        if (liveEndRecommendAdapter != null) {
            liveEndRecommendAdapter.setItems(null);
        }
    }

    /**
     * 进入结束页/从直播广场返回时的焦点落点：第一个可聚焦项 = 「开播提醒」钮
     * （impl-live-booking：官方 liveNotification 位于 liveSquare 之前，按钮前置
     * 插入后焦点链首项相应前移——原注释预留口径）；布局缺失/不可见时回退
     * 「直播广场」钮（防御）。失败安全三件套与 placeMenuDefaultFocus 同套：残留
     * 隐藏焦点先清 → 校验 requestFocus 返回值 → 失败清焦重试一次。
     */
    private void placeLiveEndFocus() {
        if (!liveEndedPageShowing) {
            return;
        }
        View target = btnLiveEndBooking != null && btnLiveEndBooking.isShown()
                ? btnLiveEndBooking
                : (btnLiveEndSquare != null && btnLiveEndSquare.isShown()
                        ? btnLiveEndSquare : null);
        if (target == null) {
            return;
        }
        View focused = getCurrentFocus();
        if (focused != null && focused != target && !focused.isShown()) {
            focused.clearFocus();
        }
        if (!target.requestFocus()) {
            clearActivityFocus();
            target.requestFocus();
        }
    }

    /**
     * 结束页推荐横列（官方 liveRecommendList）数据装配。复用既有链路，不新建网络
     * 请求：{@link BiliClient#fetchLiveRooms}（parent_area_id=0「全部房间」口径，
     * 与 LiveSquareActivity「全部推荐」组同源）+ {@link LiveSquareAdapter} +
     * item_live_card 行卡。LiveRoomInfo 无分区 id 字段（仅 area_name/parent_area_name
     * 名称），同区推荐不可得 → 全部房间口径（任务报告说明）。
     * 卡间距：LiveSquareAdapter 在 LiveSquare*.java 写禁范围（只调用不改），其
     * onCreateViewHolder 仅设纵排 bottomMargin → 横列间距由本类 ItemDecoration 补。
     * 拉取失败/空列表 → 列表留空（官方空态无列表），不打扰结束页。
     */
    private void loadLiveEndRecommendations() {
        if (liveEndRecommendList == null) {
            return;
        }
        if (liveEndRecommendAdapter == null) {
            liveEndRecommendAdapter = new LiveSquareAdapter(new FeedPage.ItemCallback<LiveRoom>() {
                @Override
                public void onActivate(LiveRoom item) {
                    openLiveFromEndPage(item);
                }
            });
            liveEndRecommendList.setLayoutManager(new LinearLayoutManager(
                    this, LinearLayoutManager.HORIZONTAL, false));
            liveEndRecommendList.setAdapter(liveEndRecommendAdapter);
            final float gapPx = getResources().getDimension(R.dimen.live_end_card_gap);
            liveEndRecommendList.addItemDecoration(new RecyclerView.ItemDecoration() {
                @Override
                public void getItemOffsets(@NonNull android.graphics.Rect outRect,
                        @NonNull View view, @NonNull RecyclerView parent,
                        @NonNull RecyclerView.State state) {
                    outRect.right = Math.round(gapPx);
                }
            });
        }
        BiliClient.fetchLiveRooms(0, 1, new BiliClient.Callback<List<LiveRoom>>() {
            @Override
            public void onSuccess(List<LiveRoom> data) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!liveEndedPageShowing || liveEndRecommendAdapter == null) {
                            return; // 切内容/已复位：过期响应丢弃
                        }
                        liveEndRecommendAdapter.setItems(data);
                    }
                });
            }

            @Override
            public void onError(String reason) {
                android.util.Log.w(TAG, "live end recommendations fetch failed: " + reason);
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (liveEndedPageShowing && liveEndRecommendAdapter != null) {
                            liveEndRecommendAdapter.setItems(null); // 留空（官方空态）
                        }
                    }
                });
            }
        });
    }

    /**
     * gated card/view_v2 拉取（STATE_READY 挂载）：仅 UGC（非直播、epId<=0、
     * resolvedAid>0）以 card_type="1"、object_id=aid 拉取——PGC/直播的
     * card_type/object_id 口径未带 key 实证，不拉。无 key 时 BiliClient
     * 门控不发请求（本方法不预判登录态，保持现状）。回调代际校验后仅存
     * lastViewV2Card（39/53 只解析不消费，59 不建消费入口）；仅
     * ugc_ext.up_ext.live_room 的 roomId&gt;0 时经现有 openLiveFromEndPage
     * 路由（42 正在直播）。失败静默（播放不受影响，不打扰用户）。
     */
    private void maybeFetchViewV2ForReady() {
        if (isLive || epId > 0 || resolvedAid <= 0 || isFinishing() || isDestroyed()) {
            return;
        }
        final String cardType = "1";
        final String objectId = String.valueOf(resolvedAid);
        final String issuedKey = viewV2Gen + "|" + cardType + "|" + objectId;
        if (issuedKey.equals(viewV2IssuedKey)) {
            return; // 同代同内容已拉/已判定（无 key 时 BiliClient 门控亦在此去重）
        }
        viewV2IssuedKey = issuedKey;
        final long gen = viewV2Gen;
        BiliClient.fetchViewV2(cardType, objectId, new BiliClient.Callback<Models.AutoPlayCard>() {
            @Override
            public void onSuccess(Models.AutoPlayCard data) {
                if (gen != viewV2Gen || isFinishing() || isDestroyed()) {
                    return; // 换内容/切集后旧响应丢弃
                }
                lastViewV2Card = data; // 39/53/59：只解析存字段，不消费
                long roomId = -1L;
                if (data != null && data.ugcExt != null && data.ugcExt.upExt != null) {
                    roomId = Models.AutoPlayCard.extractRoomIdFromLiveRoom(
                            data.ugcExt.upExt.live_room);
                }
                if (roomId > 0) { // 42 正在直播：经现有结束页路由换房间
                    LiveRoom room = new LiveRoom();
                    room.roomid = roomId;
                    openLiveFromEndPage(room);
                }
            }

            @Override
            public void onError(String reason) {
                // gated 失败（无 key/code!=0/网络）静默：播放不受影响，不显示
                android.util.Log.i(TAG, "card/view_v2 fetch failed (playback unaffected): "
                        + reason);
            }
        });
    }

    /**
     * 结束页推荐卡激活（item_live_card CENTER 契约，与 LiveSquareActivity.playLive
     * 同语义）：singleTop 复用本 Activity 换房间（onNewIntent 复位段收口结束页）。
     * roomid 非法 → 提示不跳转（不做无响应点击）。
     */
    private void openLiveFromEndPage(LiveRoom room) {
        if (room == null || room.roomid <= 0) {
            showHint(getString(R.string.player_live_end_room_invalid));
            return;
        }
        // 结束页推荐卡来自 area/getRoomList（LiveRoom 无 live_ext）→ 缺省，
        // PlayerActivity 走本地保底；live_ext 透传仅 SearchActivity 搜索卡链路。
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra(EXTRA_LIVE_ROOM_ID, room.roomid);
        if (!TextUtils.isEmpty(room.title)) {
            intent.putExtra(EXTRA_TITLE, room.title);
        }
        startActivity(intent);
    }

    /** 结束页「直播广场」钮：与底栏菜单项同入口（官方 type=41 → LiveSquareActivity）。 */
    private void openLiveSquareFromEndPage() {
        startActivity(new Intent(this, LiveSquareActivity.class));
    }

    /**
     * impl-live-info-block：信息块分区/人气子行可见性（官方 U() 同口径：人气文案为空
     * → 分隔线 GONE；分区无数据 → 分区 GONE）。分隔线仅在「分区与人气均可见」时显示，
     * 避免空分区时行首孤线。startLiveFlow 数据接线与 updateLiveOnline 调用。
     */
    private void syncLiveInfoSubRow() {
        if (vLiveHotDivider == null) {
            return;
        }
        boolean areaShown = tvLiveArea != null
                && tvLiveArea.getVisibility() == View.VISIBLE
                && !TextUtils.isEmpty(tvLiveArea.getText());
        boolean hotShown = tvLiveHot != null
                && tvLiveHot.getVisibility() == View.VISIBLE
                && !TextUtils.isEmpty(tvLiveHot.getText());
        vLiveHotDivider.setVisibility(areaShown && hotShown ? View.VISIBLE : View.GONE);
    }

    /**
     * impl-live-menu：直播广场跳转返回后的焦点恢复（onResume 消费标志
     * liveSquareReturnFocusPending）。菜单仍开（跳转期间不收菜单）且来源项可见 →
     * 焦点交还「直播广场」（与 showMenu 默认焦点同套失败安全三件套：残留焦点守卫 +
     * requestFocus 返回值校验 + 失败清焦重试一次）；项不可用（形态已变）→ 不抢焦点，
     * 后续 DPAD 导航经 recoverMenuFocus 自愈收回可见菜单项；菜单已关 → 不抢焦点
     * （OK 保持落回 Activity 播/暂语义）。
     */
    private void restoreMenuFocusAfterLiveSquareReturn() {
        if (!menuVisible || btnMenuLiveSquare == null || !btnMenuLiveSquare.isShown()) {
            return;
        }
        View focused = getCurrentFocus();
        if (focused != null && focused != btnMenuLiveSquare && !focused.isShown()) {
            focused.clearFocus();
        }
        if (!btnMenuLiveSquare.requestFocus()) {
            clearActivityFocus();
            btnMenuLiveSquare.requestFocus();
        }
    }

    /**
     * G-08 官方「再次按返回键退出播放」判定：首按 BACK 出提示文案并记录时间戳，
     * 窗口（{@link #EXIT_BACK_HINT_WINDOW_MS}）内再按 BACK 才退出播放（回首页）。
     * 由两处共用：① 控制条隐藏时的裸 BACK；② 控制条可见时的 BACK（先收控制条再走本判定），
     * 保证「收控制条」与「退出提示」共用同一窗口计时——从控制条可见状态退出最多两次有效按键。
     */
    private void handleExitBackKey() {
        long now = SystemClock.uptimeMillis();
        if (shouldExitOnBack(now, lastExitBackHintAt)) {
            finish();
            return;
        }
        lastExitBackHintAt = now;
        showHint(getString(R.string.player_exit_back_hint));
    }

    /**
     * TRI-22 纯判定（JVM 单测）：距上次退出提示 {@code <= 5000ms}（含恰好
     * 5000ms 边界点）再按 BACK 退出；&gt; 5000ms 只提示并由调用方重置时间戳。
     * {@code lastHintAt < 0}（哨兵 -1L，字段初值）= 从未提示，恒返回 false——
     * 开机后 5 秒内首按只提示，不以 now-0<=5000 误判为窗口内二按退出。
     * 窗口常量即官方 0x1388=5000ms，测试直接锚定该常量。
     */
    static boolean shouldExitOnBack(long now, long lastHintAt) {
        if (lastHintAt < 0L) {
            return false;
        }
        return now - lastHintAt <= EXIT_BACK_HINT_WINDOW_MS;
    }

    // ---------------------------------------------------------------- 控制条焦点导航（图标行↔进度行↔菜单行↔tab行）

    // fix-player-seekbar-focus：行序 = 官方底栏几何序（官方 dump y：图标行 521 → 进度行 582
    // → 菜单行 634 → 剧集 tab 713）。进度行（单个 player_seek_bar，官方 unite_progress_bar
    // focusable=true）插入图标行与菜单行之间；P2-⑥：UP/DOWN 严格按行上下移动、不环绕
    // （首/末行边界保持不动）；进度行的 LEFT/RIGHT 由 seekbar 自身 OnKeyListener 消费为
    // 快进/快退（见 wireSeekBarFocusKeys），不进入行内移动。
    // audit-player-menu-parity P1 / 行1序对齐：官方底栏为两行菜单（unite_menu_layout line 字段：
    // 行1 互动=弹幕/点赞/不感兴趣/收藏/投币/分享，行2 播控=下一集/清晰度/倍速/设置），
    // 原 ROW_MENU 拆为 ROW_MENU（行1 互动，上，邻进度行）+ ROW_MENU2（行2 播控，下，邻 tab 行）；
    // 几何自上而下 图标(0)→进度(1)→行1互动(2)→行2播控(3)→tab(4)（与 XML marginBottom
    // 140/104/68/32/0dp 一致）；UP=-1（行号-1，视觉向上）/DOWN=+1（行号+1，视觉向下）：
    // 行1 UP 一步直达进度行、行2 UP 先到行1 再 UP 到进度行；LEFT/RIGHT 行内环形不变。
    private static final int ROW_ICON = 0;
    private static final int ROW_PROGRESS = 1;
    private static final int ROW_MENU = 2;
    private static final int ROW_MENU2 = 3;
    private static final int ROW_TAB = 4;
    private static final int ROW_COUNT = 5;

    private View[] iconRowItems;
    private View[] progressRowItems;
    private View[] menuRowItems;
    /** 两行菜单行2（播控行）XML 序：下一集/开播提醒/直播广场/清晰度/用手机看/倍速/
     * 追番/设置（ROW_MENU2 焦点行；追番仅 PGC 可追形态可见、设置仅 VOD/PGC 可见、
     * 开播提醒/直播广场/用手机看仅直播可见，GONE 时导航自动跳过，
     * 见 applyMenuVisibilityForContent）。 */
    private View[] menuRow2Items;
    private View[] tabRowItems;
    /** 直播单行菜单形态下逻辑行1 为空（btnMenuDanmaku 已并入行2，见
     *  applyLiveMenuRowLayout）；VOD/PGC 不使用。 */
    private static final View[] EMPTY_MENU_ROW = new View[0];

    private View[] rowItems(int row) {
        if (isLive) {
            if (row == ROW_MENU) {
                return EMPTY_MENU_ROW;
            }
            if (row == ROW_MENU2 && liveMenuRow2Items != null) {
                return liveMenuRow2Items;
            }
        }
        switch (row) {
            case ROW_ICON:
                return iconRowItems;
            case ROW_PROGRESS:
                return progressRowItems;
            case ROW_MENU:
                return menuRowItems;
            case ROW_MENU2:
                return menuRow2Items;
            default:
                return tabRowItems;
        }
    }

    /**
     * 行内焦点移动（LEFT/RIGHT；跳过隐藏项，最多绕行一圈）。
     * fix-player-seekbar-focus：锚点识别覆盖四行（含进度行）。进度行只有单个 seekbar 且
     * 其 LEFT/RIGHT 由自身 OnKeyListener 消费为快进/快退、正常不会以进度行为锚点进入本
     * 方法；即便进入，单项行的「移动」即对自身 requestFocus（幂等 no-op），行为安全。
     *
     * 失败安全（修复「菜单行 LEFT/RIGHT 在 btn_menu_speed 附近偶发按不动」）：
     * 旧实现直接 {@code items[next].requestFocus()} 并忽略返回值——一旦目标项 requestFocus
     * 失败（焦点被晚到数据抢到隐藏芯片/淡出叠层下仍持焦的菜单按钮等残留态），按键仍被
     * onKeyDown 消费（return true）但焦点纹丝不动，表现为「按 LEFT/RIGHT 不动」。
     * 现在：① 残留焦点守卫——getCurrentFocus() 返回隐藏视图（!isShown()）时不作为行列锚点；
     * ② 校验 requestFocus() 返回值，失败则继续找下一可见项，绝不静默吞键；
     * ③ 行内全部失败时用框架几何 focusSearch 兜底，保证焦点必定移动。
     */
    private void focusMenuButton(int direction) {
        View focused = getCurrentFocus();
        // 残留焦点守卫：晚到的 PGC 数据会向隐藏面板补芯片并抢焦点（requestFocus 不校验祖先
        // 可见性，见 hideMenu 注释），淡出叠层下菜单按钮也可能残留焦点。隐藏视图 !isShown()，
        // 不能作合法行列锚点——视为「无可用焦点」，走恢复分支把焦点收回可见控制条。
        boolean focusedUsable = focused != null && focused.isShown();
        int row = -1;
        int col = 0;
        if (focusedUsable) {
            for (int r = 0; r < ROW_COUNT; r++) {
                View[] items = rowItems(r);
                if (items == null) {
                    continue;
                }
                for (int c = 0; c < items.length; c++) {
                    if (items[c] == focused) {
                        row = r;
                        col = c;
                    }
                }
            }
        }
        if (row < 0) {
            // 无可用锚点（残留焦点/焦点不在控制条各行内）：恢复焦点到可见菜单项，
            // 下一次 LEFT/RIGHT 即可从可见控制条正常导航，而不是静默原地不动。
            recoverMenuFocus();
            return;
        }
        View[] items = rowItems(row);
        if (items == null || items.length == 0) {
            return;
        }
        int next = (col + direction + items.length) % items.length;
        for (int guard = 0; guard < items.length; guard++) {
            // 校验 requestFocus() 返回值：失败说明该目标项此刻无法持焦（瞬时焦点冲突），
            // 继续绕行下一可见项，绝不静默吞键导致「按了不动」。
            // fix-focus-isShown：可聚焦性按 isShown()（含祖先链）判定——与
            // moveMenuFocusVertical 同套治理，不把焦点送到「自身标志 VISIBLE 但
            // 祖先 GONE」的不可见控件（直播态整行 GONE 的行内项）。
            if (items[next] != null && items[next].isShown()
                    && items[next].requestFocus()) {
                return;
            }
            next = (next + direction + items.length) % items.length;
        }
        // 兜底：行内所有候选 requestFocus 均失败时，仅接受同一焦点行内、当前可见的
        // 框架搜索结果（nextFocus 已由 syncMenuNextFocus 按可见序同步；仍校验归属
        // 当前行，避免几何/失效链把焦点送出行或落到 GONE 控件）。
        if (focusedUsable) {
            View target = focused.focusSearch(
                    direction < 0 ? View.FOCUS_LEFT : View.FOCUS_RIGHT);
            if (target != null && target != focused && target.isShown()
                    && rowContains(items, target)) {
                target.requestFocus();
            }
        }
    }

    private static boolean rowContains(View[] items, View target) {
        if (items == null || target == null) {
            return false;
        }
        for (View item : items) {
            if (item == target) {
                return true;
            }
        }
        return false;
    }

    /**
     * 残留焦点恢复：把焦点收回可见控制条菜单行（行1 互动项优先，其次行2 播控项，
     * 各按布局序取首个可见项）。用于 getCurrentFocus() 返回隐藏/不可用视图时——避免
     * LEFT/RIGHT 因锚点失效而原地不动或乱跳。两菜单行全部不可用时清除残留焦点，
     * 防止后续 OK/导航被隐藏控件截获（同 P1-1 治理思路）。
     */
    private void recoverMenuFocus() {
        View[][] rows = new View[][]{rowItems(ROW_MENU), rowItems(ROW_MENU2)};
        for (View[] items : rows) {
            if (items == null) {
                continue;
            }
            for (View item : items) {
                if (item != null && item.isShown() && item.requestFocus()) {
                    return;
                }
            }
        }
        clearActivityFocus();
    }

    /**
     * 焦点行切换（UP/DOWN，严格按行上下移动、尽量保持列）。行序自上而下=行号升序：
     * 图标行(ROW_ICON=0)→进度行(ROW_PROGRESS=1)→行1 互动(ROW_MENU=2)→行2 播控
     * (ROW_MENU2=3)→剧集tab行(ROW_TAB=4)，与 XML marginBottom 140/104/68/32/0dp 一致。
     * 方向语义：direction=UP=-1（行号-1，视觉向上）/DOWN=+1（行号+1，视觉向下）——
     * 行1 按 UP 一步直达进度行；行2 按 UP 先到行1、再 UP 才到进度行。
     * fix-player-seekbar-focus：进度行（player_seek_bar）按官方几何序插入图标行与行1 之间。
     * audit-player-menu-parity P1：官方底栏为两行菜单（line 字段），ROW_MENU 拆为
     * ROW_MENU（行1 互动，上，邻进度行）+ ROW_MENU2（行2 播控，下，邻 tab 行），
     * 行数 4→5，本方法按 ROW_COUNT 泛化、无需改动行序逻辑。
     * 验收路径（fix-menu-default-seekbar）：DOWN 唤菜单 → 默认焦点=进度条 → OK 直接暂停
     * （VOD/PGC）；直播态进度行 GONE，默认焦点=首个可见菜单项（menuDefaultFocusTarget）。
     * P2-⑥（越行/环绕修复）：旧实现用 (row+direction+ROW_COUNT)%ROW_COUNT 做行环绕——
     * 首行按 UP 跳末行 tab、末行按 DOWN 跳首行图标行，表现为「越行/环绕异常」；且目标行
     * 全不可用时兜底 recoverMenuFocus() 会把焦点甩到菜单行（同样越行）。现在：
     * ① 首/末行边界直接保持不动（焦点留在当前行项上，不触碰焦点）；
     * ② 严格按行 ±1 移动、不越级（相邻行即目标行，即使相邻行暂不可用也不跳过它去更远行）；
     * ③ 目标行全部候选 requestFocus 失败时保持不动并有焦点（不再 recoverMenuFocus 越行）。
     * 与 focusMenuButton 的水平语义严格区分：focusMenuButton 的 LEFT/RIGHT 才是行内环形
     * 移动（最多绕行一圈），本方法的 UP/DOWN 永不环绕。
     * 同套失败安全：残留焦点守卫 + requestFocus 返回值校验（绝不静默吞键）。
     * fix-focus-isShown（焦点可见性漏洞，fix-menu-default-seekbar 观察项）：目标行
     * 可聚焦性从控件自身 getVisibility() 标志改为 isShown()（含祖先链）——直播形态
     * player_progress_row / player_tab_row 整行 GONE 但 seekBar/tab 项自身标志仍
     * VISIBLE，旧判据会误判其可聚焦，requestFocus()（不校验祖先可见性）把焦点抢到
     * 不可见控件上 → 用户「焦点消失」。整行不可见（全部项 !isShown()）的行在焦点
     * 模型中视为「行不存在」：同方向继续扫描跳过——直播态图标行 DOWN 跳过 GONE
     * 进度行落到行1 互动行首个可见项（弹幕按钮）。VOD/PGC 全行可见、无跳过、行为
     * 不变。与 P2-⑥② 的边界：「可见但 requestFocus 瞬时失败」的行仍不跳过（保持
     * 不动，P2-⑥③）——只跳过 isShown()==false 的行。
     */
    private void moveMenuFocusVertical(int direction) {
        View focused = getCurrentFocus();
        boolean focusedUsable = focused != null && focused.isShown();
        int row = -1;
        int col = 0;
        if (focusedUsable) {
            for (int r = 0; r < ROW_COUNT; r++) {
                View[] items = rowItems(r);
                if (items == null) {
                    continue;
                }
                for (int c = 0; c < items.length; c++) {
                    if (items[c] == focused) {
                        row = r;
                        col = c;
                    }
                }
            }
        }
        if (row < 0) {
            recoverMenuFocus();
            return;
        }
        // fix-focus-isShown：严格按方向 ±1 逐行扫描；整行不可见（全部项 !isShown()）
        // 的行视为「行不存在」——同方向继续扫描跳过（直播态：图标行 DOWN 跳过 GONE
        // 进度行 → 行1 互动行首个可见项；行2 播控 DOWN 跳过 GONE tab 行 → 边界保持
        // 不动）。可见但 requestFocus 瞬时失败的行仍不跳过（P2-⑥②/③：保持不动、
        // 不越行）。首/末行边界不环绕（P2-⑥①，旧 % ROW_COUNT 会在边界跳行）。
        for (int nextRow = row + direction; nextRow >= 0 && nextRow < ROW_COUNT;
                nextRow += direction) {
            View[] items = rowItems(nextRow);
            if (items == null || items.length == 0) {
                continue; // 空行（布局损坏）= 不可见行：继续跳过
            }
            // 进入剧集 tab 行默认定位「选集」（col 0，主 tab）——验收：DOWN→选集
            int col2 = (nextRow == ROW_TAB) ? 0 : Math.min(col, items.length - 1);
            boolean rowHasShownItem = false;
            for (int guard = 0; guard < items.length; guard++) {
                // fix-focus-isShown：isShown() 含祖先链——整行 GONE 的行内项即使自身
                // 标志 VISIBLE 也不会被抢到焦点（「焦点消失」漏洞根治）。
                if (items[col2] != null && items[col2].isShown()
                        && items[col2].requestFocus()) {
                    return;
                }
                rowHasShownItem |= items[col2] != null && items[col2].isShown();
                col2 = (col2 + 1) % items.length;
            }
            if (rowHasShownItem) {
                // 行内有可见项但 requestFocus 全部失败（瞬时焦点冲突/行损坏）——
                // P2-⑥③：保持不动并有焦点，不跳到更远行（也不 recoverMenuFocus
                // 兜底：那会把焦点甩到菜单行，越行）。用户可再按反向键正常移动。
                return;
            }
            // 整行不可见：视为不存在，同方向继续扫描下一行。
        }
        // 到顶/到底边界（或该方向已无可见行）：保持不动并有焦点（焦点仍在当前行
        // 项上，不触碰焦点、不清焦）——P2-⑥① 边界语义不变。
    }

    // ---------------------------------------------------------------- 控制条接线与动作（player-p0）

    /** 5键菜单行+图标行+剧集tab+预览播放按钮的点击/焦点接线（onCreate 调用）。 */
    private void wireMenuControls() {
        iconRowItems = new View[]{btnIconNext, btnIconDanmaku, btnIconQuality,
                btnIconSpeed, btnIconSettings};
        // fix-player-seekbar-focus：进度行 = 单个可聚焦进度条（官方 unite_progress_bar
        // focusable=true）。seekBar 为 null（布局损坏）时数组含 null 元素，moveMenuFocusVertical
        // 的 null 守卫 + recoverMenuFocus 兜底会跳过该行，不影响其余三行导航。
        progressRowItems = new View[]{seekBar};
        // audit-player-menu-parity P1 / 行1序对齐：官方底栏两行菜单（line 字段）——行1 互动
        // （上，邻进度行）官方 6 项序 35 弹幕 / 26 点赞 / 34 不感兴趣 / 28 收藏 / 27 投币 /
        // 44 分享（menu_v2_default.json detail_common_v159*）；TRI-07：34 不感兴趣已接
        // BiliClient.fetchTvFeedFeedbackList/submitTvFeedFeedback 反馈面板（反馈原因
        // 列表 → 选原因 → 提交），行1 补齐官方 6 项：弹幕 → 点赞 → 不感兴趣 → 收藏 →
        // 投币 → 分享。原行1「三连」（官方 58 子菜单 5802 + 长按 OK，
        // type=26 是点赞而非三连，note #475）已移出固定行1。
        // 【type=56 OGV 浮层移除决策（activity_player.xml 行1注释引用本段）】官方
        // 「视频简介」唯一入口 = 服务端下发菜单项 type=56（action_id=56，MenuViewHolder
        // 服务端驱动 → OgvDetailDialog）；默认菜单 detail_common_v159 行1 无静态槽，当前
        // 无官方入口 → 按「不保留无入口死代码、不造非官方入口」原则整体移除 OGV 浮层：
        // btn_menu_detail 菜单项、dialog_ogv_detail.xml、ogvDetailOverlay/openOgvDetailDialog/
        // closeOgvDetailDialog/populateOgvDetail/adaptOgvDetailPanel 等实现、
        // player_menu_detail 及 player_ogv_detail_* 字符串全部移除；Models.PgcSeasonDetail
        // 的 rating/cover/subtitle 仅保留响应字段映射（无 OGV 消费方，rating 现无 Java 引用）。
        // 后续如接服务端菜单（type=56 下发）再接回。行2 播控（下，邻 tab 行）XML 序
        // 下一集 → 开播提醒 → 直播广场 → 清晰度 → 用手机看 → 倍速 → 追番 → 设置。
        // 数组顺序 = 行内 LEFT/RIGHT 环形序 = XML nextFocus 链序，两者必须一致。
        // impl-follow-tv-auth：追番（官方菜单项 50/48）仅 PGC 可追形态可见——GONE 时
        // focusMenuButton（LEFT/RIGHT）与 moveMenuFocusVertical（UP/DOWN 进入行2）的
        // VISIBLE 校验自动跳过，不占焦点位（见 applyMenuVisibilityForContent）。
        menuRowItems = new View[]{btnMenuDanmaku, btnMenuLike, btnMenuDisliked, btnMenuFav,
                btnMenuCoin, btnMenuShare};
        // impl-live-menu：行2 追加「直播广场」（官方 common_live_v2 type=41；默认 GONE，
        // 仅直播形态 VISIBLE——applyMenuVisibilityForContent）。impl-live-booking：
        // 追加「开播提醒」（官方 common_live_v2 type=40；默认 GONE，仅直播且房间信息
        // 确认 live_status==1 VISIBLE——applyMenuVisibilityForContent）。
        // impl-watch-on-phone：追加「用手机看」（官方 common_live_v2 type=51；默认 GONE，
        // 仅直播且 roomId>0 VISIBLE——applyMenuVisibilityForContent）。
        // TRI-33：追加「更多」(46)——XML 序位于用手机看(51) 之后、倍速之前，
        // 仅入 liveMenuRow2Items（直播单行官方相对位：…51→46→（14/47 后置组）），
        // 不入本 VOD/PGC 数组（VOD/PGC「更多」由设置面板 type=9 承载，互斥）。
        // 行2 XML 序 = 下一集 → 开播提醒(40) → 直播广场(41) → 清晰度(8) → 用手机看(51)
        // → 更多(46) → 倍速 → 追番 → 设置 → 线路(14) → 播放列表(33)；直播形态下一集/倍速/追番/
        // 设置/线路/播放列表 GONE，弹幕(35) 运行时插入行2（下一集占位之后），可见项
        // 环形 = 弹幕→开播提醒→直播广场→清晰度→用手机看→更多(46)→举报(47)（官方
        // common_live_v2 首组序 + 47 末行 tab 压缩单行口径）。VOD/PGC 可见项环形 =
        // 下一集→清晰度→(倍速→追番→)设置→线路→(播放列表→)回下一集（既有项相对序不变）。
        // 数组顺序 = 行2 XML nextFocus 链序 = 实际布局序（focusMenuButton 行内环形序
        // 一致）；运行期由 syncMenuNextFocus 按实际可见项重写 nextFocus 闭环。
        // TRI-29/13：行2 末尾追加「线路」(14) → 「播放列表」(33)，均为一级 tab 入口
        // （官方多为独立行/行0 tab；本 app 两行压缩布局中置于行2 末尾、既有项相对序
        // 零变化）。线路直播按 lineUrls 非空可见、VOD/PGC 按候选数 >=2 可见；播放列表仅队列 >=2
        // 且非直播可见（playlistEntryVisible 门控，refreshPlaylistEntryVisibility）。
        // 两项不入 liveMenuRow2Items（直播单行官方序不变）。
        menuRow2Items = new View[]{btnMenuNext, btnMenuLiveBooking, btnMenuLiveSquare,
                btnMenuQuality, btnMenuWatchPhone, btnMenuSpeed, btnMenuFollow, btnMenuSettings,
                btnMenuLine, btnMenuPlaylist};
        tabRowItems = new View[]{btnTabEpisodes, btnTabSeries, btnTabExtras};

        wireSeekBarFocusKeys();

        setClick(btnIconNext, MENU_NEXT, "btn_icon_next");
        setClick(btnIconDanmaku, MENU_DANMAKU, "btn_icon_danmaku");
        setClick(btnIconQuality, MENU_QUALITY, "btn_icon_quality");
        setClick(btnIconSpeed, MENU_SPEED, "btn_icon_speed");
        setClick(btnIconSettings, MENU_SETTINGS, "btn_icon_settings");

        setClick(btnMenuNext, MENU_NEXT, "btn_menu_next");
        setClick(btnMenuDanmaku, MENU_DANMAKU, "btn_menu_danmaku");
        setClick(btnMenuLike, MENU_LIKE, "btn_menu_like");
        // TRI-07：不感兴趣（官方 34）→ 反馈原因面板（openFeedFeedbackPanel）。
        setClick(btnMenuDisliked, MENU_DISLIKED, "btn_menu_disliked");
        setClick(btnMenuFav, MENU_FAV, "btn_menu_fav");
        setClick(btnMenuCoin, MENU_COIN, "btn_menu_coin");
        setClick(btnMenuQuality, MENU_QUALITY, "btn_menu_quality");
        setClick(btnMenuSpeed, MENU_SPEED, "btn_menu_speed");
        setClick(btnMenuFollow, MENU_FOLLOW, "btn_menu_follow");
        android.util.Log.i(TAG, "follow-trace: wire follow wired=" + (btnMenuFollow != null)
                + " hasListener=" + (btnMenuFollow != null && btnMenuFollow.hasOnClickListeners()));
        setClick(btnMenuSettings, MENU_SETTINGS, "btn_menu_settings");
        // TRI-29：行2 末尾一级「线路」（官方 type=14）→ 主/备线翻转（handleLineToggle）。
        setClick(btnMenuLine, MENU_LINE, "btn_menu_line");
        // TRI-13：行2 末尾一级「播放列表」（官方 type=33）→ 队列浮层（togglePlaylist）。
        setClick(btnMenuPlaylist, MENU_PLAYLIST, "btn_menu_playlist");
        setClick(btnMenuShare, MENU_SHARE, "btn_menu_share");
        setClick(btnMenuLiveSquare, MENU_LIVE_SQUARE, "btn_menu_live_square");
        // impl-live-booking：开播提醒（官方菜单项 40）——与结束页钮共用动作链
        setClick(btnMenuLiveBooking, MENU_LIVE_BOOKING, "btn_menu_live_booking");
        // impl-watch-on-phone：用手机看（官方菜单项 51）→ 本地二维码面板
        setClick(btnMenuWatchPhone, MENU_WATCH_PHONE, "btn_menu_watch_phone");
        // TRI-06：直播举报（官方 47，独立末行 tab）→ 举报原因面板（openLiveFeedbackPanel）。
        setClick(btnMenuReport, MENU_REPORT, "btn_menu_report");
        // TRI-33：直播「更多」(46) → 直播专用子面板（901 弹幕开关 / 903 问题反馈）。
        setClick(btnMenuMore, MENU_LIVE_MORE, "btn_menu_more");

        setClick(btnTabEpisodes, TAB_EPISODES, "btn_tab_episodes");
        setClick(btnTabSeries, TAB_SERIES, "btn_tab_series");
        setClick(btnTabExtras, TAB_EXTRAS, "btn_tab_extras");

        setClick(btnPreviewPlay, PREVIEW_PLAY, "btn_preview_play");

        // 焦点高亮：两菜单行文字聚焦变白（官方焦点态）；图标行靠 selector 背景高亮；
        // tab 行改官方 selector 状态色（G-17：焦点灰药丸+深字/选中白字），见 syncTabTextStates
        focusTint(menuRowItems);
        focusTint(menuRow2Items);
        // 举报(47) 与 更多(46) 仅入 liveMenuRow2Items，不在 menuRow2Items 内：
        // 补 tint 使聚焦时文字转白，与其它菜单项一致。
        focusTint(new View[]{btnMenuReport, btnMenuMore});
        syncTabTextStates();
        updateTabSelectedStates();

        updateMenuLabels();
        updateInteractionLabels();
    }

    /**
     * fix-player-seekbar-focus：进度条聚焦时的按键路由（官方语义：unite_progress_bar
     * focusable=true + focusableInTouchMode=true，官方提示「按OK键或者松开按键完成快进快退」）。
     *
     * 为什么必须用 OnKeyListener 接管：聚焦 SeekBar 的左右键会被框架 AbsSeekBar.onKeyDown
     * 先行消费，按 keyProgressIncrement 裸改 progress（max=1000 → 每键 5% 时长：非时间步进、
     * 无弹幕 hardSync、无叠层反馈），消费后按键根本到不了 Activity.onKeyDown 的 seekRelative
     * 路由。View 派发 OnKeyListener 先于 View.onKeyDown，此处是唯一确定的拦截点。五键语义：
     * - LEFT/RIGHT = ∓10s 时间 seek（与菜单隐藏时的官方快进/快退同语义，复用 seekRelative）；
     * - UP/DOWN   = 控制条行切换（委托 moveMenuFocusVertical，进度行参与严格按行移动，
     *   P2-⑥ 不环绕：进度行 UP→图标行、DOWN→菜单行）；
     * - OK(UP)    = 播/暂切换（验收「3 步内暂停」的第三步；菜单可见时 dispatchKeyEvent 的
     *   OK 严格路由不拦截——isOkRoutedToActivity 对 menuVisible 返回 false——与「焦点条目
     *   消费 OK」既有契约一致，长按 OK 的二倍速/三连语义在菜单可见时本就不生效）。
     * 所有已处理键的 DOWN/UP 均返回 true（成对消费，防 unpaired key）；BACK/MENU 等放行
     * 冒泡给 Activity（menuVisible 分支的收条/退出逻辑不变）。
     * 隐藏态守卫（fix-hw-regression 缺陷2）：menuVisible==false 时 onKey 直接返回 false
     * 让按键正常冒泡——enterPlayback() 会在菜单隐藏态把 bottomBar 置 VISIBLE（3s 后
     * hideOverlay 只淡出 alpha 不置 GONE 时），focusable 的 player_seek_bar 可能持焦，
     * 无守卫则 DPAD_DOWN 被 moveMenuFocusVertical 消费、showMenu 永不触发（唤不出控制条）。
     * 与 hideOverlay 结束时的 GONE+clearFocus 构成双保险。
     */
    private void wireSeekBarFocusKeys() {
        if (seekBar == null) {
            return;
        }
        seekBar.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (!menuVisible) {
                    return false; // 菜单隐藏：不消费，冒泡给 Activity（DPAD_DOWN → showMenu）
                }
                switch (keyCode) {
                    case KeyEvent.KEYCODE_DPAD_LEFT:
                    case KeyEvent.KEYCODE_DPAD_RIGHT:
                        if (event.getAction() == KeyEvent.ACTION_DOWN) {
                            seekRelative(keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                                    ? SEEK_STEP_MS : -SEEK_STEP_MS);
                            showOverlay();
                            scheduleOverlayHide();
                        }
                        return true; // 拦住 AbsSeekBar 的裸 progress 步进
                    case KeyEvent.KEYCODE_DPAD_UP:
                        if (event.getAction() == KeyEvent.ACTION_DOWN) {
                            moveMenuFocusVertical(-1);
                        }
                        return true;
                    case KeyEvent.KEYCODE_DPAD_DOWN:
                        if (event.getAction() == KeyEvent.ACTION_DOWN) {
                            moveMenuFocusVertical(1);
                        }
                        return true;
                    case KeyEvent.KEYCODE_DPAD_CENTER:
                    case KeyEvent.KEYCODE_ENTER:
                        if (event.getAction() == KeyEvent.ACTION_UP) {
                            togglePlayPause(); // 进度条上 OK = 播/暂（官方焦点进度条语义）
                        }
                        return true;
                    default:
                        return false; // 其它键冒泡：BACK/MENU 等走 Activity menuVisible 分支
                }
            }
        });
    }

    private final View.OnClickListener MENU_NEXT = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            onMenuNext();
        }
    };
    private final View.OnClickListener MENU_DANMAKU = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            toggleDanmaku();
        }
    };
    private final View.OnClickListener MENU_QUALITY = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            // P1-3：官方二级面板形态（替换旧循环切换）
            openQualityPanel();
        }
    };
    private final View.OnClickListener MENU_SPEED = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            // P1-3：官方二级面板形态（替换旧循环切换）
            openSpeedPanel();
        }
    };
    private final View.OnClickListener MENU_SETTINGS = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            openSettingsPanel();
        }
    };
    // TRI-29：行2 一级「线路」（官方 type=14）→ 主/备线翻转，与设置面板线路行同源。
    private final View.OnClickListener MENU_LINE = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            handleLineToggle();
        }
    };
    // TRI-13：行2 一级「播放列表」（官方 type=33）→ 队列浮层开关（队列 <2 时按钮 GONE）。
    private final View.OnClickListener MENU_PLAYLIST = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            togglePlaylist();
        }
    };
    private final View.OnClickListener MENU_SHARE = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            // impl-share：官方菜单 type=44「分享」项 → 居中二维码面板。
            // 分享不需要登录（无登录门控）；直播形态本项 GONE 不可点击。
            openShareDialog();
        }
    };
    private final View.OnClickListener MENU_LIVE_SQUARE = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            // impl-live-menu：官方 common_live_v2 type=41「直播广场」→ LiveSquareActivity
            // （与「我的」页 VIP 卡入口同目标）。不收菜单：返回后 onResume 消费
            // liveSquareReturnFocusPending 把焦点交还本项；按钮在非直播形态 GONE，
            // 不可点击（形态由 applyMenuVisibilityForContent 保证）。
            liveSquareReturnFocusPending = true;
            startActivity(new Intent(PlayerActivity.this, LiveSquareActivity.class));
        }
    };
    // impl-live-booking：行2 开播提醒项（官方 common_live_v2 type=40；仅直播且房间
    // 信息确认 live_status==1 可见，见 applyMenuVisibilityForContent）。点击切换
    // 关注/取关主播（TV /x/tv/upper/follow|unfollow src=402，见 BiliClient.
    // tvLiveBooking 取证注释）——与结束页「开播提醒」钮共用 requestLiveBookingToggle。
    private final View.OnClickListener MENU_LIVE_BOOKING = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            requestLiveBookingToggle();
        }
    };
    // impl-watch-on-phone：行2「用手机看」项（官方 common_live_v2 type=51；仅直播且
    // roomId>0 可见，见 applyMenuVisibilityForContent）。点击 → 居中二维码面板
    // （本地 ZXing 生成直播间规范链接二维码——官方 /x/tv/live/share_qr 服务端链路
    // 无法复刻，见 openWatchPhoneDialog 注释）。不收菜单之外的任何状态：打开面板
    // 不触碰播放态（同分享面板）。
    private final View.OnClickListener MENU_WATCH_PHONE = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            openWatchPhoneDialog();
        }
    };
    // audit-player-menu-parity P1 / 行1序对齐：行1 互动项（官方菜单 26 点赞 / 28 收藏 / 27 投币；
    // 布局与数组序 = 弹幕/点赞/不感兴趣/收藏/投币/分享）
    private final View.OnClickListener MENU_LIKE = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            requestLikeToggle();
        }
    };
    // TRI-07：不感兴趣（官方 34）→ 反馈原因面板（先拉列表、选原因再提交）。
    private final View.OnClickListener MENU_DISLIKED = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            openFeedFeedbackPanel();
        }
    };
    // TRI-06：直播举报（官方 47）→ 举报原因面板（先拉列表、选原因再提交）。
    private final View.OnClickListener MENU_REPORT = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            openLiveFeedbackPanel();
        }
    };
    // TRI-33：直播「更多」(46) → 直播专用子面板（901 弹幕开关 / 903 问题反馈）。
    private final View.OnClickListener MENU_LIVE_MORE = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            openLiveMorePanel();
        }
    };
    private final View.OnClickListener MENU_COIN = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            requestCoinAdd();
        }
    };
    private final View.OnClickListener MENU_FAV = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            requestFavToggle();
        }
    };
    // impl-follow-tv-auth：行2 追番/追剧项（官方菜单项 50/48；仅 PGC 可追形态可见，
    // 点击切换 add/delete——TV 族真端点，见 BiliClient.tvFollowBangumi）
    private final View.OnClickListener MENU_FOLLOW = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            android.util.Log.i(TAG, "follow-trace: MENU_FOLLOW onClick fired");
            requestFollowToggle();
        }
    };
    private final View.OnClickListener TAB_EPISODES = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            onTabClicked(0);
        }
    };
    private final View.OnClickListener TAB_SERIES = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            onTabClicked(1);
        }
    };
    private final View.OnClickListener TAB_EXTRAS = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            onTabClicked(2);
        }
    };
    private final View.OnClickListener PREVIEW_PLAY = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            // fix-pause-hud P2-2：预览页播放按钮=显式起播意图——复位暂停标志
            // （与预览 OK 键同口径；enterPlayback 本身不再复位，重试路径须保留暂停）。
            userPaused = false;
            enterPlayback();
        }
    };

    /**
     * fix-booking-wiring-order 防御：挂 listener 前的非空检查 + 明确告警。旧实现对
     * null 静默跳过（View 缺失 / 字段在 wireMenuControls() 之后才赋值），同类初始化
     * 顺序缺陷会静默失效（无 listener + 焦点环跳过），难以定位。现 null 时打
     * Log.w（含按钮 id），问题在 wiring 现场即暴露。仅 wireMenuControls() 调用。
     */
    private void setClick(View v, View.OnClickListener l, String id) {
        if (v == null) {
            android.util.Log.w(TAG, "menu button missing: " + id);
            return;
        }
        v.setOnClickListener(l);
    }

    /** 菜单行/tab行文字聚焦变白（官方焦点态：文字白+背景高亮）。 */
    private void focusTint(View[] items) {
        for (View v : items) {
            if (v == null) {
                continue;
            }
            v.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View view, boolean hasFocus) {
                    applyFocusTint(view, hasFocus);
                }
            });
        }
    }

    private void applyFocusTint(View view, boolean hasFocus) {
        int color = hasFocus ? 0xFFFFFFFF : 0x99FFFFFF;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child instanceof TextView) {
                    ((TextView) child).setTextColor(color);
                }
            }
        }
    }

    /**
     * VOD/PGC 播完（STATE_ENDED，非试看/直播）按播放方式分流：
     * 自动连播且有下一集 → onMenuNext；单集循环 → seek(0) 重播本集；
     * 其余（单集 / 自动连播无下一集）→ 停住。seek(0) 后 ExoPlayer 回 READY
     * 不再触发 ENDED，循环不重入；切换集走 switchTo* 重新 prepare 同理。
     */
    private void handleVodEndedByPlayMode() {
        // 自动连播/循环均属内容边界：旧集反馈面板静默关闭并作废代际，
        // 旧原因行不得以新集标识提交（切集入口亦有同口径防御，双保险）。
        closeFeedbackPanelSilently();
        if (player == null) {
            return;
        }
        int mode = PlayerSettingsPanel.getPlayMode(this);
        int action = PlayerSettingsPanel.endedAction(mode, hasNextEpisode());
        if (action == PlayerSettingsPanel.ENDED_LOOP) {
            player.seekTo(0);
            player.play();
        } else if (action == PlayerSettingsPanel.ENDED_NEXT) {
            onMenuNext();
        }
        // ENDED_STOP：保持 ENDED 停住（togglePlayPause 的 seekTo(0) 路径仍可用）
    }

    /** 当前内容是否存在下一集/P（与 onMenuNext 的可切集判定同口径）。 */
    private boolean hasNextEpisode() {
        if (epId > 0) {
            if (pgcEpisodes == null || pgcEpisodes.isEmpty()) {
                return false;
            }
            if (currentEpisodeIndex < 0) {
                return findEpisodeInSection(pgcSeasonDetail, epId) == null;
            }
            return currentEpisodeIndex + 1 < pgcEpisodes.size();
        }
        return episodePages != null && !episodePages.isEmpty()
                && currentEpisodeIndex >= 0
                && currentEpisodeIndex < episodePages.size() - 1;
    }

    /** 下一集（5键菜单/图标行「下一集」）：PGC 按剧集列表顺序切集；VOD 切下一 P；无则提示。 */
    private void onMenuNext() {
        // PGC：按剧集列表顺序切到下一集；已在最后一集给明确提示（不误用 VOD-only 文案）
        if (epId > 0) {
            if (pgcEpisodes == null || pgcEpisodes.isEmpty()) {
                // 剧集列表未就绪（season_id 缺失/拉取失败/为空）：显空态提示，不阻塞播放
                showHint(getString(R.string.player_empty_episodes));
                return;
            }
            int next;
            if (currentEpisodeIndex < 0) {
                if (findEpisodeInSection(pgcSeasonDetail, epId) != null) {
                    // P2-2：花絮态——花絮集不在主剧集列表（currentEpisodeIndex=-1），
                    // 「下一集」不得退化成跳正片 E1（旧实现 currentEpisodeIndex<0?0
                    // → 实测花絮集按「下一集」跳进正片 first_ep）。提示「没有下一集」
                    // （复用 VOD 同口径串；不维护花絮组内游标——选风险小的方案）。
                    showHint(getString(R.string.player_hint_no_next));
                    return;
                }
                // 未定位但正片集（cid 口径未命中等）：落首集（既有语义不变）
                next = 0;
            } else {
                next = currentEpisodeIndex + 1;
            }
            if (next >= pgcEpisodes.size()) {
                showHint("已经是最后一集");
                return;
            }
            switchToPgcEpisode(next);
            return;
        }
        if (episodePages == null || episodePages.isEmpty()
                || currentEpisodeIndex < 0 || currentEpisodeIndex >= episodePages.size() - 1) {
            showHint(getString(R.string.player_hint_no_next));
            return;
        }
        switchToEpisode(currentEpisodeIndex + 1);
    }

    // ---------------------------------------------------------------- 一键三连（FAIL#8）

    /**
     * 一键三连（官方单一动作，非三个独立按钮）：官方入口 = 58 子菜单 5802「一键三连」
     * （MenuViewHolder 服务端下发，l.smali showTripleConnect）与长按 OK 手势（官方引导文案
     * unite_guide_long_press_sanlian「可以一键三连」）共用此入口。默认菜单行1 无静态
     * 三连项（type=26 是点赞，note #475），原行1 三连按钮已随行1序对齐移除。
     * - 未登录 → showCenterHint「登录后才能一键三连哦」，不发请求
     *   （BiliClient.oneKeyTripleConnect 内另有同款拦截，双保险）；
     * - 直播/PGC 无 UGC aid → 提示不支持（官方三连项亦不出现在此类内容）；
     * - 已登录 → ensureAid 解析 aid → 官方单请求端点三连；
     * - tripleInProgress 防重入，结果回调后复位；失败透传具体原因，不留半状态。
     */
    private void requestOneKeyTriple() {
        if (tripleInProgress) {
            showCenterHint(getString(R.string.player_triple_in_progress));
            return;
        }
        if (!AuthSession.isLogin()) {
            showCenterHint(getString(R.string.player_triple_need_login));
            return;
        }
        if (isLive || TextUtils.isEmpty(bvid)) {
            showCenterHint(getString(R.string.player_triple_unsupported));
            return;
        }
        // fix-aid-and-uploader 缺陷1要求2：upperMid 待补齐时提示覆盖为「正在获取视频
        // 信息…」（三连请求已入 ensureAid 队列，补齐完成自动执行；「三连中」提示被
        // 更具体的补齐提示覆盖，语义不冲突）
        final boolean upperMidFillHint = upperMidFillPending();
        tripleInProgress = true;
        showCenterHint(getString(R.string.player_triple_pending));
        ensureAid(new BiliClient.Callback<Long>() {
            @Override
            public void onSuccess(Long aid) {
                if (aid == null || aid <= 0) {
                    tripleInProgress = false;
                    showCenterHint(getString(R.string.player_triple_aid_fail, "aid 无效"));
                    return;
                }
                BiliClient.oneKeyTripleConnect(aid, tripleCallback);
            }

            @Override
            public void onError(String reason) {
                tripleInProgress = false;
                showCenterHint(getString(R.string.player_triple_aid_fail,
                        reason == null ? "未知错误" : reason));
            }
        });
        if (upperMidFillHint) {
            showCenterHint(HINT_UPPER_MID_FILLING);
        }
    }

    /**
     * 一键三连结果回调（主线程；BiliClient 已把错误映射为中文原因）：
     * repeat_toast（服务端「已经完成三连」）→ 全成功 → 「已成功一键三连」；
     * 部分失败按三个子状态如实拼「点赞成功/失败、投币…、收藏…」，不留半状态。
     */
    private final BiliClient.Callback<BiliClient.TripleData> tripleCallback =
            new BiliClient.Callback<BiliClient.TripleData>() {
                @Override
                public void onSuccess(BiliClient.TripleData data) {
                    tripleInProgress = false;
                    if (data == null) {
                        showCenterHint("一键三连失败：响应为空");
                        return;
                    }
                    if (data.repeat_toast != null && !data.repeat_toast.isEmpty()) {
                        showCenterHint(data.repeat_toast); // 官方重复三连文案，服务端下发
                        return;
                    }
                    if (data.like && data.coin && data.fav) {
                        showCenterHint(getString(R.string.player_triple_success));
                        return;
                    }
                    String ok = getString(R.string.player_triple_step_ok);
                    String fail = getString(R.string.player_triple_step_fail);
                    showCenterHint(getString(R.string.player_triple_partial,
                            data.like ? ok : fail,
                            data.coin ? ok : fail,
                            data.fav ? ok : fail));
                }

                @Override
                public void onError(String reason) {
                    tripleInProgress = false;
                    showCenterHint(reason == null || reason.isEmpty()
                            ? "一键三连失败，请稍后再试" : reason);
                }
            };

    // ------------------------------------------- 点赞/收藏/投币（官方底栏两行菜单行1，
    // audit-player-menu-parity P1；端点与 2026-12-09 实测依据见 BiliClient 互动段注释）

    /**
     * 互动项公共前置：内容门槛（与 requestOneKeyTriple 同口径并加严——点赞/收藏/投币
     * 均需 UGC aid，直播/PGC 无 UGC 互动流，官方此类内容亦不出现这三项）。
     * @return true=可继续发请求；false=已提示「当前内容暂不支持该操作」。
     */
    private boolean interactContentGate() {
        if (isLive || epId > 0 || TextUtils.isEmpty(bvid)) {
            showCenterHint(getString(R.string.player_interact_unsupported));
            return false;
        }
        return true;
    }

    /**
     * fix-aid-and-uploader 缺陷1要求2：upperMid 是否待补齐（EXTRA_AID 短路路径：aid
     * 已知但 owner.mid 未补齐）。为 true 时互动请求在 ensureAid 入队、补齐完成后自动
     * 执行；点击当时应给出「正在获取视频信息…」提示（{@link #HINT_UPPER_MID_FILLING}），
     * 让用户知道系统在补齐，而非误报「缺少 UP 主信息」（补齐失败才回落该拦截文案）。
     * 常规 bvid 路径（resolvedAid&lt;=0）不受影响：aid 解析本就走等待队列。
     */
    private boolean upperMidFillPending() {
        return resolvedAid > 0 && resolvedUpperMid <= 0;
    }

    /**
     * 点赞切换（官方菜单 type=26「点赞」；注意官方 26 是点赞而非三连，note #475 更正）：
     * - 未登录 → 「登录后才能点赞哦」，不发请求（与三连同口径，BiliClient 内另有双保险）；
     * - 状态未知（likeState=-1）按未点赞处理 → 发 like；已点赞(1) → 发 like_cancel
     *   （取消点赞端点需 upper_id，2026-12-09 实测缺省返回 76150「稿件不存在」；
     *   upperMid 由 ensureAid 的 view 请求顺带解析，见 resolvedUpperMid）；
     * - likeInProgress 防重入；成功更新文案（已点赞↔点赞）并提示；失败透传服务端原因。
     */
    private void requestLikeToggle() {
        if (likeInProgress) {
            showCenterHint(getString(R.string.player_like_in_progress));
            return;
        }
        if (!AuthSession.isLogin()) {
            showCenterHint(getString(R.string.player_like_need_login));
            return;
        }
        if (!interactContentGate()) {
            return;
        }
        // fix-aid-and-uploader 缺陷1要求2：upperMid 待补齐时先提示「正在获取视频信息…」
        // （请求已入 ensureAid 队列，补齐完成自动执行；补齐失败才回落「缺少 UP 主信息」）
        final boolean upperMidFillHint = upperMidFillPending();
        likeInProgress = true;
        ensureAid(new BiliClient.Callback<Long>() {
            @Override
            public void onSuccess(Long aid) {
                if (aid == null || aid <= 0) {
                    likeInProgress = false;
                    showCenterHint(getString(R.string.player_interact_aid_fail, "aid 无效"));
                    return;
                }
                boolean targetLike = likeState != 1; // 未知(-1)/未点赞(0)→点赞；已点赞(1)→取消
                if (targetLike) {
                    BiliClient.likeVideo(aid, resolvedUpperMid, likeResultCallback(true));
                } else {
                    BiliClient.cancelLike(aid, resolvedUpperMid, likeResultCallback(false));
                }
            }

            @Override
            public void onError(String reason) {
                likeInProgress = false;
                showCenterHint(getString(R.string.player_interact_aid_fail,
                        reason == null ? "未知错误" : reason));
            }
        });
        if (upperMidFillHint) {
            showCenterHint(HINT_UPPER_MID_FILLING);
        }
    }

    /** 点赞/取消点赞结果回调：成功置位 likeState 并刷新文案；失败透传原因（BiliClient 已映射）。 */
    private BiliClient.Callback<com.google.gson.JsonElement> likeResultCallback(
            final boolean targetLike) {
        return new BiliClient.Callback<com.google.gson.JsonElement>() {
            @Override
            public void onSuccess(com.google.gson.JsonElement data) {
                likeInProgress = false;
                likeState = targetLike ? 1 : 0;
                updateInteractionLabels();
                showCenterHint(getString(targetLike
                        ? R.string.player_like_success : R.string.player_like_cancel_success));
            }

            @Override
            public void onError(String reason) {
                likeInProgress = false;
                showCenterHint(reason == null || reason.isEmpty()
                        ? getString(R.string.player_like_fail) : reason);
            }
        };
    }

    /**
     * 投 1 枚硬币（官方菜单 type=27「投币」）：硬币不可退；余额不足/达上限时服务端
     * 官方文案透传展示（2026-12-09 实测余额 0 → 34005「超过投币上限啦~」，经
     * friendlyInteractError 拼「投币失败：<官方文案>」）；coinInProgress 防重入；
     * 成功后乐观置 coinHad+1 立即刷「投币(已投N)」，再由 800ms/2000ms 代际守卫延迟
     * 校正用服务端真值覆盖（见 coinResultCallback / fix-coin-stale-refresh）。
     */
    private void requestCoinAdd() {
        if (coinInProgress) {
            showCenterHint(getString(R.string.player_coin_in_progress));
            return;
        }
        if (!AuthSession.isLogin()) {
            showCenterHint(getString(R.string.player_coin_need_login));
            return;
        }
        if (!interactContentGate()) {
            return;
        }
        // fix-aid-and-uploader 缺陷1要求2：upperMid 待补齐时先提示「正在获取视频信息…」
        // （请求已入 ensureAid 队列，补齐完成自动执行；补齐失败才回落「缺少 UP 主信息」）
        final boolean upperMidFillHint = upperMidFillPending();
        coinInProgress = true;
        ensureAid(new BiliClient.Callback<Long>() {
            @Override
            public void onSuccess(Long aid) {
                if (aid == null || aid <= 0) {
                    coinInProgress = false;
                    showCenterHint(getString(R.string.player_interact_aid_fail, "aid 无效"));
                    return;
                }
                // upperMid<=0 时 BiliClient.addCoin 内部拦截（「缺少 UP 主信息」），不空发
                BiliClient.addCoin(aid, resolvedUpperMid, coinResultCallback);
            }

            @Override
            public void onError(String reason) {
                coinInProgress = false;
                showCenterHint(getString(R.string.player_interact_aid_fail,
                        reason == null ? "未知错误" : reason));
            }
        });
        if (upperMidFillHint) {
            showCenterHint(HINT_UPPER_MID_FILLING);
        }
    }

    /**
     * 投币结果回调：成功提示并刷新投币状态；失败透传服务端官方文案（不静默吞）。
     * fix-coin-stale-refresh（O2 残留）：投币成功后服务端副本更新滞后于动作响应——
     * verify-v25 实测成功后 119ms 强拉 relation 读回 coin=0（stale），旧实现的立即
     * refreshCoinState 把标签打回旧「投币」态；且该刷新置回 interactStateAid=aid 后
     * 去重挡住后续 showMenu 重拉，标签停在旧态直到冷启动。组合修复：
     * ① 乐观本地更新：coinHad+1（-1=未知视作已投 1 枚）立即刷标签，用户马上看到
     *    「投币(已投N)」；
     * ② 800ms/2000ms 两次代际守卫的延迟校正重拉（scheduleCoinCorrectionRefresh →
     *    refreshCoinStateGuarded）：服务端真值到达即覆盖乐观值，过期代际响应整体丢弃；
     * ③ 不再立即强拉（stale 源头）；interactStateAid=-1 保留「动作成功=强刷」约定——
     *    校正全部失败时保留乐观值（仅记 W、不提示用户），下次菜单打开可重拉自愈；
     * ④ 校正重拉不查 interactStateAid 去重，两次校正不会被防重挡住。
     * 点赞/收藏无同类竞态：likeResultCallback/favResultCallback 成功时按动作目标态
     * 本地置位 likeState/favState 并刷文案，不发重拉，标签不依赖重拉结果。
     */
    private final BiliClient.Callback<com.google.gson.JsonElement> coinResultCallback =
            new BiliClient.Callback<com.google.gson.JsonElement>() {
                @Override
                public void onSuccess(com.google.gson.JsonElement data) {
                    coinInProgress = false;
                    showCenterHint(getString(R.string.player_coin_success));
                    // ① 乐观本地更新：标签立即「投币(已投N)」（-1=未知视作已投 1 枚）
                    coinHad = coinHad < 0 ? 1 : coinHad + 1;
                    updateInteractionLabels();
                    interactStateAid = -1; // 动作成功=强刷约定：校正失败后下次菜单打开可重拉自愈
                    // ② 800ms/2000ms 代际守卫延迟校正：服务端真值覆盖乐观值；全失败→保留乐观值
                    scheduleCoinCorrectionRefresh();
                }

                @Override
                public void onError(String reason) {
                    coinInProgress = false;
                    showCenterHint(reason == null || reason.isEmpty()
                            ? "投币失败，请稍后再试" : reason);
                }
            };

    /**
     * 收藏切换（官方菜单 type=28「收藏」）：官方 /x/tv/favorites/act 实测 Cookie 鉴权
     * 恒 -400（需 app 签名/access_key，2026-12-09 全组合验证），改用 web 等价端点
     * /medialist/gateway/coll/resource/deal（实测 code=0，加/删均可，见 BiliClient）。
     * 流程：ensureAid → fetchDefaultFavFolderId（默认收藏夹，按「默认收藏夹」名匹配、
     * 回落列表首个）→ add/del；favInProgress 防重入；成功置位 favState 并刷新文案。
     */
    private void requestFavToggle() {
        if (favInProgress) {
            showCenterHint(getString(R.string.player_fav_in_progress));
            return;
        }
        if (!AuthSession.isLogin()) {
            showCenterHint(getString(R.string.player_fav_need_login));
            return;
        }
        if (!interactContentGate()) {
            return;
        }
        // fix-aid-and-uploader 缺陷1要求2：upperMid 待补齐时先提示「正在获取视频信息…」
        // （请求已入 ensureAid 队列，补齐完成自动执行；补齐失败才回落「缺少 UP 主信息」）
        final boolean upperMidFillHint = upperMidFillPending();
        favInProgress = true;
        ensureAid(new BiliClient.Callback<Long>() {
            @Override
            public void onSuccess(Long aid) {
                if (aid == null || aid <= 0) {
                    favInProgress = false;
                    showCenterHint(getString(R.string.player_interact_aid_fail, "aid 无效"));
                    return;
                }
                BiliClient.fetchDefaultFavFolderId(new BiliClient.Callback<Long>() {
                    @Override
                    public void onSuccess(Long folderId) {
                        if (folderId == null || folderId <= 0) {
                            favInProgress = false;
                            showCenterHint(getString(R.string.player_fav_no_folder));
                            return;
                        }
                        boolean targetFav = favState != 1; // 未知(-1)/未收藏(0)→收藏；已收藏(1)→取消
                        BiliClient.favVideoAct(aid, folderId, targetFav,
                                favResultCallback(targetFav));
                    }

                    @Override
                    public void onError(String reason) {
                        favInProgress = false;
                        showCenterHint(reason == null || reason.isEmpty()
                                ? getString(R.string.player_fav_no_folder) : reason);
                    }
                });
            }

            @Override
            public void onError(String reason) {
                favInProgress = false;
                showCenterHint(getString(R.string.player_interact_aid_fail,
                        reason == null ? "未知错误" : reason));
            }
        });
        if (upperMidFillHint) {
            showCenterHint(HINT_UPPER_MID_FILLING);
        }
    }

    /** 收藏/取消收藏结果回调：成功置位 favState 并刷新文案；失败透传原因。 */
    private BiliClient.Callback<com.google.gson.JsonElement> favResultCallback(
            final boolean targetFav) {
        return new BiliClient.Callback<com.google.gson.JsonElement>() {
            @Override
            public void onSuccess(com.google.gson.JsonElement data) {
                favInProgress = false;
                favState = targetFav ? 1 : 0;
                updateInteractionLabels();
                showCenterHint(getString(targetFav
                        ? R.string.player_fav_success : R.string.player_fav_cancel_success));
            }

            @Override
            public void onError(String reason) {
                favInProgress = false;
                showCenterHint(reason == null || reason.isEmpty()
                        ? "收藏失败，请稍后再试" : reason);
            }
        };
    }

    // ------------------------------------------- impl-follow-tv-auth：追番/追剧（官方菜单项
    // 50/48，PGC 季追更开关；重做版——TV 族真端点 + 写后核验；端点与判据依据见
    // BiliClient.tvFollowBangumi / verifyFollowEffect，官方 smali
    // BiliApiApiService favorite/unfavorite @Field("access_key")+@Field("sid")）

    /**
     * 追番项文案（官方两态切换形态，与点赞/收藏同构）：未追/未知 →「追番」；已追 →「已追番」。
     * 内容类型区分（官方在追 tab 追番/追剧同词汇口径；type 实测 1=番剧 2=电影 3=纪录片
     * 4=国创 5=电视剧，见 Models.PgcSeasonDetail.type）：电影(2)/电视剧(5) →「追剧/已追剧」；
     * 其余（番剧/纪录片/国创/未知）→「追番/已追番」。type 未落地（pgcSeasonDetail=null，
     * 如换内容复位后/接口异常）按未知 →「追番」，不误报。
     */
    private void updateFollowLabel() {
        if (tvMenuFollowLabel == null) {
            return;
        }
        int pgcType = pgcSeasonDetail != null ? pgcSeasonDetail.type : 0;
        boolean drama = pgcType == 2 || pgcType == 5; // 电影/电视剧 →「追剧」；其余 →「追番」
        if (followState == 1) {
            tvMenuFollowLabel.setText(drama
                    ? R.string.player_menu_followed_drama : R.string.player_menu_followed);
        } else {
            tvMenuFollowLabel.setText(drama
                    ? R.string.player_menu_follow_drama : R.string.player_menu_follow);
        }
    }

    /**
     * 追番动作词（提示文案用）：直播 →「开播提醒」；电影/电视剧 →「追剧」；
     * 其余 →「追番」（与 updateFollowLabel 同口径）。
     * fix-p2-live-wording：直播「开播提醒」与追番共用 openTvLoginDialog 守卫
     * 面板（requestLiveBookingToggle 的 tv-login-missing 分支）——原实现无直播
     * 分支，直播语境误弹「追番需要 TV 端登录」。其它调用点（requestFollowToggle
     * 的 in-progress/need-login 守卫、followResultCallback 文案）仅 PGC 形态
     * 可达（btnMenuFollow 显隐 !isLive，applyMenuVisibilityForContent），
     * isLive=false 走原分支，语义不变。
     */
    private String followActionWord() {
        if (isLive) {
            return getString(R.string.player_follow_action_live);
        }
        int pgcType = pgcSeasonDetail != null ? pgcSeasonDetail.type : 0;
        return getString((pgcType == 2 || pgcType == 5)
                ? R.string.player_follow_action_drama : R.string.player_follow_action_anime);
    }

    /**
     * 追番切换（官方菜单项 50/48；与 requestLikeToggle/requestFavToggle 同构）：
     * - followInProgress 防重入，结果回调后复位；
     * - 未 web 登录 →「登录后才能追番哦」（追番菜单初始状态来自 web user_status 读，
     *   BiliClient 另有同口径守卫双保险），不发请求；
     * - 未 TV 扫码登录/凭据过期 →「需要先在登录页完成 TV 扫码登录」（/x/tv/follow/*
     *   需 TV OAuth access_key；BiliClient.tvFollowBangumi 另有守卫双保险），不发请求；
     * - 状态未知(-1)/未追(0) → 发 add；已追(1) → 发 delete（/x/tv/follow/add|delete）；
     * - 成功判定由 BiliClient 内置（fix-follow-criterion）：写 code=0 即成功基准——
     *   首选 TV 列表（GET /x/tv/follow）确认 sid 在列，读不到/不确认即兜底 code=0
     *   成功（中性文案）；code=0 时绝不报失败（旧 web user_status 判据因 TV/web
     *   不同步必然误报，note #499/#715）——本回调只消费判据结果；
     * - 失败透传原因（写失败 code!=0 经 friendlyInteractError 映射）。
     */
    private void requestFollowToggle() {
        android.util.Log.i(TAG, "follow-trace: requestFollowToggle enter inProgress="
                + followInProgress + " live=" + isLive + " epId=" + epId + " seasonId=" + seasonId);
        if (followInProgress) {
            android.util.Log.i(TAG, "follow-trace: return guard=in-progress");
            showCenterHint(getString(R.string.player_follow_in_progress, followActionWord()));
            return;
        }
        if (!AuthSession.isLogin()) {
            android.util.Log.i(TAG, "follow-trace: return guard=web-login-missing");
            showCenterHint(getString(R.string.player_follow_need_login, followActionWord()));
            return;
        }
        if (!TvAuthStore.isValid()) {
            // TV 凭据守卫（本次重做核心前提）：未 TV 扫码登录/过期——不发请求。
            // fix-tv-login-cta：反馈从 1.6s 瞬态胶囊（用户几乎注意不到，观感「按了
            // 没反应」）升级为带动作的持久引导面板——「去登录」跳 LoginActivity 并自动
            // 定位 TV 扫码模式，「稍后」/BACK 关闭、焦点回本项。仅此守卫走面板，
            // 其它守卫提示（in-progress/web-login-missing/unsupported-content）保持
            // showCenterHint 胶囊原样。
            android.util.Log.i(TAG, "follow-trace: return guard=tv-login-missing");
            openTvLoginDialog();
            return;
        }
        if (isLive || epId <= 0 || seasonId <= 0) {
            // 防御：该项仅在 PGC 可追形态 VISIBLE（applyMenuVisibilityForContent），正常不可达
            android.util.Log.i(TAG, "follow-trace: return guard=unsupported-content");
            showCenterHint(getString(R.string.player_follow_unsupported));
            return;
        }
        followInProgress = true;
        followTouchedSeason = seasonId; // 初始化回填闸门：晚到的季详情旧快照不得覆盖本动作核验结果
        final long reqSeason = seasonId;
        final boolean targetFollow = followState != 1; // 未知(-1)/未追(0)→追番；已追(1)→取消
        android.util.Log.i(TAG, "follow-trace: dispatch request season=" + reqSeason
                + " targetFollow=" + targetFollow);
        BiliClient.tvFollowBangumi(seasonId, targetFollow,
                followResultCallback(reqSeason, targetFollow));
    }

    /**
     * 追番结果回调：过期判定前置（已切内容/季 → 旧响应丢弃且不动任何标志——与
     * schedulePgcEpisodeFetch 同理；在途标志已由换内容的 onNewIntent 复位段复位，
     * 此处再清会误清新内容在途请求的闸门）。onSuccess = BiliClient 判据通过
     * （fix-follow-criterion：写 code=0 即成功基准——TV 列表确认或兜底，见
     * BiliClient.verifyFollowEffect）→ 置位 followState 并刷新文案 + 轻提示；
     * 轻提示文案由 BiliClient 按判据给出（列表确认 →「追番成功」；兜底 code=0 →
     * 中性「已追番」/「已取消追番」，不声称服务端状态已确认），本回调只消费展示；
     * onError 透传原因（写失败 code!=0）；成功/失败两条路径均复位 followInProgress。
     */
    private BiliClient.Callback<String> followResultCallback(final long reqSeason,
                                                            final boolean targetFollow) {
        return new BiliClient.Callback<String>() {
            @Override
            public void onSuccess(String hint) {
                if (isFinishing() || reqSeason != seasonId) {
                    return; // 已切内容/季：旧响应丢弃
                }
                followInProgress = false;
                followState = targetFollow ? 1 : 0;
                updateFollowLabel();
                // 文案由 BiliClient 按判据给出（判据相关文案单一来源）；
                // 空则回退既有字符串资源（防御，正常不触发）
                showCenterHint(hint == null || hint.isEmpty()
                        ? getString(targetFollow
                                ? R.string.player_follow_success : R.string.player_follow_cancel_success,
                                followActionWord())
                        : hint);
            }

            @Override
            public void onError(String reason) {
                if (isFinishing() || reqSeason != seasonId) {
                    return; // 已切内容/季：旧响应丢弃
                }
                followInProgress = false;
                showCenterHint(reason == null || reason.isEmpty()
                        ? getString(R.string.player_follow_fail, followActionWord()) : reason);
            }
        };
    }

    // ------------------------------------------- impl-live-booking：开播提醒（官方菜单项 40 +
    // 结束页 liveNotification 钮；TV 语义 = 关注/取关主播 /x/tv/upper/follow|unfollow
    // src=402，无状态查询端点——端点取证/成功判据/局限见 BiliClient.tvLiveBooking）

    /**
     * 开播提醒两态文案（底栏菜单项 + 结束页钮同步）：未预约 →「开播提醒」；
     * 已预约 →「已预约」。无服务端初始状态源（BiliClient.tvLiveBooking 注释）——
     * 初始恒「开播提醒」，写 code=0 后本地翻转，换内容复位（onNewIntent 复位段）。
     */
    private void updateLiveBookingLabels() {
        int label = liveBooked
                ? R.string.player_menu_live_booked : R.string.player_menu_live_booking;
        if (tvMenuLiveBookingLabel != null) {
            tvMenuLiveBookingLabel.setText(label);
        }
        if (tvLiveEndBookingLabel != null) {
            tvLiveEndBookingLabel.setText(label);
        }
    }

    /**
     * 开播提醒切换（与 requestFollowToggle 同构；官方菜单项 40 语义 = 关注/取关
     * 主播，见 BiliClient.tvLiveBooking 取证注释）：
     * - liveBookingInProgress 防重入，结果回调后复位；
     * - 未 web 登录 →「登录后才能预约哦」（BiliClient 另有同口径守卫双保险），不发请求；
     * - 未 TV 扫码登录/凭据过期 → openTvLoginDialog()（与追番守卫同面板，不新建；
     *   /x/tv/upper/* 需 TV OAuth access_key，BiliClient.tvLiveBooking 另有守卫双保险）；
     * - 防御：非直播/主播 uid 缺失（房间信息未到达）→「当前直播间暂不支持开播提醒」
     *   （该项仅在直播且 live_status==1 确认时 VISIBLE，正常不可达）；
     * - 未预约 → 发关注（添加开播提醒）；已预约 → 发取关（取消开播提醒）；
     * - 成功判定由 BiliClient 内置：写 code=0 即成功（无状态查询端点，文案取官方
     *   toast 口径，中性）；code=0 时绝不报失败；失败透传原因；
     * - 底栏菜单项与结束页钮共用本方法（状态单一来源 liveBooked）。
     */
    private void requestLiveBookingToggle() {
        android.util.Log.i(TAG, "live-booking: toggle enter inProgress="
                + liveBookingInProgress + " live=" + isLive + " room=" + roomId
                + " uid=" + liveRoomUid + " booked=" + liveBooked);
        if (liveBookingInProgress) {
            android.util.Log.i(TAG, "live-booking: return guard=in-progress");
            showCenterHint(getString(R.string.player_live_booking_in_progress));
            return;
        }
        if (!AuthSession.isLogin()) {
            android.util.Log.i(TAG, "live-booking: return guard=web-login-missing");
            showCenterHint(getString(R.string.player_live_booking_need_login));
            return;
        }
        if (!TvAuthStore.isValid()) {
            // TV 凭据守卫（与追番守卫同口径同面板）：未 TV 扫码登录/过期——不发请求
            android.util.Log.i(TAG, "live-booking: return guard=tv-login-missing");
            openTvLoginDialog();
            return;
        }
        if (!isLive || liveRoomUid <= 0) {
            // 防御：该项仅在直播且房间信息确认 live_status==1 时 VISIBLE
            // （applyMenuVisibilityForContent），正常不可达
            android.util.Log.i(TAG, "live-booking: return guard=unsupported live="
                    + isLive + " uid=" + liveRoomUid);
            showCenterHint(getString(R.string.player_live_booking_unsupported));
            return;
        }
        liveBookingInProgress = true;
        liveBookingReqRoom = roomId;
        final boolean targetBook = !liveBooked; // 未预约 → 关注（添加）；已预约 → 取关（取消）
        android.util.Log.i(TAG, "live-booking: dispatch room=" + roomId
                + " uid=" + liveRoomUid + " targetBook=" + targetBook);
        BiliClient.tvLiveBooking(liveRoomUid, targetBook,
                liveBookingResultCallback(liveBookingReqRoom, targetBook));
    }

    /**
     * 开播提醒结果回调：过期判定前置（已切房间 → 旧响应丢弃且不动任何标志——在途
     * 标志已由换内容的 onNewIntent 复位段复位，此处再清会误清新内容在途请求的闸门，
     * 与 followResultCallback 同理）。onSuccess = BiliClient 判据通过（写 code=0 即
     * 成功，文案官方口径）→ 置位 liveBooked 并刷新两钮文案 + 轻提示；onError 透传
     * 原因（写失败 code!=0 经 friendlyInteractError 映射）；成功/失败均复位
     * liveBookingInProgress。
     */
    private BiliClient.Callback<String> liveBookingResultCallback(final long reqRoom,
                                                                  final boolean targetBook) {
        return new BiliClient.Callback<String>() {
            @Override
            public void onSuccess(String hint) {
                if (isFinishing() || reqRoom != roomId || !isLive) {
                    return; // 已切房间/形态：旧响应丢弃
                }
                liveBookingInProgress = false;
                liveBooked = targetBook;
                updateLiveBookingLabels();
                // 文案由 BiliClient 按官方口径给出（单一来源）；空则回退字符串资源（防御）
                showCenterHint(hint == null || hint.isEmpty()
                        ? getString(targetBook
                                ? R.string.player_live_booking_success
                                : R.string.player_live_booking_cancel_success)
                        : hint);
            }

            @Override
            public void onError(String reason) {
                if (isFinishing() || reqRoom != roomId || !isLive) {
                    return; // 已切房间/形态：旧响应丢弃
                }
                liveBookingInProgress = false;
                showCenterHint(reason == null || reason.isEmpty()
                        ? getString(targetBook
                                ? R.string.player_live_booking_fail
                                : R.string.player_live_booking_cancel_fail)
                        : reason);
            }
        };
    }

    /**
     * 互动状态初始化/刷新（登录且 UGC 内容才发）：relation（like/favorite/coin 一次拿全）。
     * force=false 时同一 aid 只拉一次（showMenu 每次打开调用，防重复请求）；动作成功/
     * 换内容后置 interactStateAid=-1（见 coinResultCallback），下次菜单打开可重拉自愈。
     * 投币成功后的状态同步不走本方法的立即刷新——服务端副本更新滞后会读回 stale
     * coin=0（verify-v25 实测），改由 800ms/2000ms 代际守卫延迟校正承接
     * （refreshCoinStateGuarded，不查本方法去重，见 fix-coin-stale-refresh）。
     * fix-coin-label-and-menu-focus O2：本方法只达 UGC 内容（epId&gt;0 已在下方早退），
     * UGC 投币状态以 relation.coin 为唯一可靠来源——不再无条件附带 fetchPgcCoin：
     * pgc/coin 对 UGC aid 不可靠（verify-round23 实测投币成功后标签不更新），且其
     * had_coin 与 relation.coin 竞争写同一 coinHad，晚到的旧值会覆盖正确值。
     * pgc/coin 现仅用于 PGC/直播投币状态（refreshCoinStateGuarded 非 UGC 分支）。
     * 状态拉取失败静默（保持默认「未点赞/未收藏」展示，不打扰播放）——与官方
     * 「状态未知按未做展示、首次交互后刷新」的容错口径一致。
     */
    private void refreshInteractionState(boolean force) {
        if (!AuthSession.isLogin()) {
            return;
        }
        if (isLive || epId > 0 || TextUtils.isEmpty(bvid)) {
            return;
        }
        ensureAid(new BiliClient.Callback<Long>() {
            @Override
            public void onSuccess(Long aid) {
                if (aid == null || aid <= 0) {
                    return;
                }
                if (!force && aid == interactStateAid) {
                    return; // 同一 aid 已拉过，不重复请求
                }
                interactStateAid = aid;
                // fix-coin-label-and-menu-focus O2：UGC 只拉 relation（like/favorite/coin
                // 一次拿全，coinHad=data.coin 为投币标签唯一来源）。旧实现此处无条件
                // 附带 fetchPgcCoin——pgc/coin 对 UGC aid 不可靠（round23 实测），且与
                // relation.coin 竞争写 coinHad：晚到响应携带旧值（如 0）会覆盖正确值，
                // 「投币(已投N)」标签停旧态。PGC 投币状态仍走 pgc/coin（refreshCoinStateGuarded）。
                BiliClient.fetchRelation(aid, relationCallback);
            }

            @Override
            public void onError(String reason) {
                // 静默：状态刷新属增强，失败保持默认态
                android.util.Log.w(TAG, "interaction state aid resolve failed: " + reason);
            }
        });
    }

    // ---- fix-coin-stale-refresh：投币成功后的乐观更新 + 代际守卫延迟校正 ----

    /**
     * fix-coin-stale-refresh：排期两次延迟校正重拉（800ms/2000ms）。先移除旧的待执行
     * 任务再排期：再次投币时校正窗口随最近一次动作重排，同一时刻至多两个待执行任务。
     */
    private void scheduleCoinCorrectionRefresh() {
        handler.removeCallbacks(coinCorrectionRefreshTask);
        handler.postDelayed(coinCorrectionRefreshTask, COIN_CORRECTION_DELAY_1_MS);
        handler.postDelayed(coinCorrectionRefreshTask, COIN_CORRECTION_DELAY_2_MS);
    }

    /** fix-coin-stale-refresh：发起一次校正重拉。每次重拉前自增代际——更早代际的
     * 在途/迟到响应由回调的 gen 校验整体丢弃（含上一代校正与旧内容的晚到响应）。 */
    private void issueCoinCorrectionRefresh() {
        final long gen = ++interactRefreshGen;
        refreshCoinStateGuarded(gen);
    }

    /**
     * fix-coin-stale-refresh：代际守卫的投币状态校正重拉（800ms/2000ms 延迟校正专用）。
     * 路由与原 refreshCoinState 一致：UGC（!isLive && epId==0 && bvid 非空）走 relation
     * （coinHad 唯一可靠来源；旧实现成功后立即重拉会撞上服务端副本更新滞后读回 stale
     * coin=0，verify-v25 实测），其余（PGC/直播）走 pgc/coin（had_coin）。与旧立即刷新的差异：
     * ① 校正重拉不查 interactStateAid 去重——两次校正不会被防重挡住（成功侧的
     *    interactStateAid=-1 约定保留，供校正全失败后菜单打开自愈）；
     * ② 回调校验代际，过期响应整体丢弃；服务端真值到达后覆盖乐观值；
     * ③ 失败仅记 W、保留乐观值（不回滚），不向用户提示失败。
     */
    private void refreshCoinStateGuarded(final long gen) {
        if (gen != interactRefreshGen) {
            return; // 发起即过期（换内容/更新的校正已推进代际）：不请求
        }
        if (!isLive && epId == 0 && !TextUtils.isEmpty(bvid)) {
            refreshInteractionStateGuarded(gen);
            return;
        }
        ensureAid(new BiliClient.Callback<Long>() {
            @Override
            public void onSuccess(Long aid) {
                if (aid == null || aid <= 0) {
                    return;
                }
                if (gen != interactRefreshGen) {
                    return; // 过期代际：丢弃，不请求
                }
                BiliClient.fetchPgcCoin(aid, guardedPgcCoinCallback(gen));
            }

            @Override
            public void onError(String reason) {
                // 校正失败：保留乐观值，仅记 W，不提示用户（不吞异常——落日志可查）
                android.util.Log.w(TAG, "coin correction pgc aid resolve failed (keep optimistic coinHad): "
                        + reason);
            }
        });
    }

    /**
     * fix-coin-stale-refresh：代际守卫的 UGC 互动状态校正重拉（relation，like/favorite/coin
     * 一次拿全）。UGC 门槛与 refreshInteractionState 一致；不查 interactStateAid 去重
     * （校正请求必达），发起时置位 interactStateAid=aid，后续 showMenu 的 force=false
     * 刷新照常防重。
     */
    private void refreshInteractionStateGuarded(final long gen) {
        if (!AuthSession.isLogin()) {
            return;
        }
        if (isLive || epId > 0 || TextUtils.isEmpty(bvid)) {
            return;
        }
        ensureAid(new BiliClient.Callback<Long>() {
            @Override
            public void onSuccess(Long aid) {
                if (aid == null || aid <= 0) {
                    return;
                }
                if (gen != interactRefreshGen) {
                    return; // 过期代际（换内容/更新的校正已发起）：丢弃，不请求
                }
                interactStateAid = aid;
                BiliClient.fetchRelation(aid, guardedRelationCallback(gen));
            }

            @Override
            public void onError(String reason) {
                // 校正失败：保留乐观值，仅记 W，不提示用户
                android.util.Log.w(TAG, "coin correction relation aid resolve failed (keep optimistic coinHad): "
                        + reason);
            }
        });
    }

    /**
     * fix-coin-stale-refresh：代际守卫的 relation 校正回调。gen != interactRefreshGen
     * （更新的校正已发起/已换内容）时，响应可能携带旧副本 stale 值（如 coin=0），整体
     * 丢弃，不覆盖乐观值与新一代结果；代际有效时服务端真值覆盖乐观值。失败仅记 W +
     * 回滚防重标记（fix-interact-state-reset 同口径：下次菜单打开可重拉自愈），
     * 保留乐观值、不提示用户。
     */
    private BiliClient.Callback<BiliClient.RelationData> guardedRelationCallback(final long gen) {
        return new BiliClient.Callback<BiliClient.RelationData>() {
            @Override
            public void onSuccess(BiliClient.RelationData data) {
                if (data == null) {
                    return;
                }
                if (gen != interactRefreshGen) {
                    // 代际守卫：丢弃过期响应（旧副本 stale 值不得覆盖乐观值/新一代结果）
                    android.util.Log.i(TAG, "coin correction relation response dropped (stale gen "
                            + gen + " < " + interactRefreshGen + ")");
                    return;
                }
                likeState = data.like ? 1 : 0;
                favState = data.favorite ? 1 : 0;
                coinHad = data.coin; // 服务端真值覆盖乐观值
                updateInteractionLabels();
            }

            @Override
            public void onError(String reason) {
                // 校正失败：保留乐观值（不回滚），仅记 W，不提示用户
                android.util.Log.w(TAG, "coin correction relation refresh failed (keep optimistic coinHad): "
                        + reason);
                if (gen == interactRefreshGen) {
                    // 回滚防重标记：下次菜单打开 refreshInteractionState(false) 可再拉自愈
                    interactStateAid = -1;
                }
            }
        };
    }

    /**
     * fix-coin-stale-refresh：代际守卫的 pgc/coin 校正回调（PGC/直播分支）。
     * 代际语义与 guardedRelationCallback 相同：过期丢弃、真值覆盖乐观值、失败保留。
     */
    private BiliClient.Callback<BiliClient.PgcCoinData> guardedPgcCoinCallback(final long gen) {
        return new BiliClient.Callback<BiliClient.PgcCoinData>() {
            @Override
            public void onSuccess(BiliClient.PgcCoinData data) {
                if (data == null) {
                    return;
                }
                if (gen != interactRefreshGen) {
                    android.util.Log.i(TAG, "coin correction pgc response dropped (stale gen "
                            + gen + " < " + interactRefreshGen + ")");
                    return;
                }
                coinHad = data.had_coin; // 服务端真值覆盖乐观值
                updateInteractionLabels();
            }

            @Override
            public void onError(String reason) {
                // 校正失败：保留乐观值（不回滚），仅记 W，不提示用户
                android.util.Log.w(TAG, "coin correction pgc coin refresh failed (keep optimistic coinHad): "
                        + reason);
                if (gen == interactRefreshGen) {
                    interactStateAid = -1;
                }
            }
        };
    }

    private final BiliClient.Callback<BiliClient.RelationData> relationCallback =
            new BiliClient.Callback<BiliClient.RelationData>() {
                @Override
                public void onSuccess(BiliClient.RelationData data) {
                    if (data == null) {
                        return;
                    }
                    likeState = data.like ? 1 : 0;
                    favState = data.favorite ? 1 : 0;
                    coinHad = data.coin;
                    updateInteractionLabels();
                }

                @Override
                public void onError(String reason) {
                    android.util.Log.w(TAG, "relation state failed: " + reason);
                    // fix-interact-state-reset：拉取失败回滚防重标记——否则本 aid 的
                    // 瞬时失败会让后续 showMenu 永远跳过刷新（状态停在「未知」不自愈）。
                    interactStateAid = -1;
                }
            };

    // fix-coin-stale-refresh：原 pgcCoinCallback 随 refreshCoinState（唯一调用方）移除——
    // PGC/直播投币校正改走 guardedPgcCoinCallback（代际守卫 + 失败保留乐观值，
    // 防重标记回滚语义与 fix-interact-state-reset 一致）。

    /**
     * 按互动状态刷新行1 互动项文案（点赞/收藏/投币，官方两态切换形态）：
     * 点赞↔已点赞；收藏↔已收藏；投币 → 已投时「投币(已投N)」。
     * coin_stat（如 (1/1)）仅三连响应携带；独立投币流以 had_coin（本视频已投枚数）
     * 如实展示，钱包余额文案（coin_msg_buttom）由服务端在动作提示中透传。
     */
    private void updateInteractionLabels() {
        if (tvMenuLikeLabel != null) {
            tvMenuLikeLabel.setText(likeState == 1
                    ? R.string.player_menu_liked : R.string.player_menu_like);
        }
        if (tvMenuCoinLabel != null) {
            if (coinHad > 0) {
                tvMenuCoinLabel.setText(getString(R.string.player_coin_label_tipped, coinHad));
            } else {
                tvMenuCoinLabel.setText(R.string.player_menu_coin);
            }
        }
        if (tvMenuFavLabel != null) {
            tvMenuFavLabel.setText(favState == 1
                    ? R.string.player_menu_faved : R.string.player_menu_fav);
        }
    }

    /** 切集：更新 cid/标题 → 重取播放地址（不走预览页）。 */
    private void switchToEpisode(int index) {
        if (episodePages == null || index < 0 || index >= episodePages.size()) {
            return;
        }
        // 切集：旧集线路切换意图作废（与 resumePositionMs 清零同口径）。
        invalidateRestoreIntents();
        restartSuppressRestoreArm = true; // 换内容：restartPlayback 不 arm 保位
        closeFeedbackPanelSilently(); // 切集收口旧集反馈面板并作废代际
        currentEpisodeIndex = index;
        Models.Page page = episodePages.get(index);
        if (page.cid > 0) {
            // fix-resume-multi-p（D8）：重选当前分 P（cid 相同）不是切集——不清未消费的
            // 续播点（loading 窗口开菜单点当前芯片不应丢续播点），也不作废服务端历史
            // 代际（同 cid 无旧集响应可作废）；仅 cid 实际变更才执行下方切集语义。
            boolean cidChanged = page.cid != currentCid;
            currentCid = page.cid;
            if (cidChanged) {
                // fix-resume-multi-p（D3）：切集=cid 变更，旧续播点属于旧分 P——清除续播点
                // 并置消费标志：loading 窗口（首 READY 前）可开菜单选集，此时旧内容的续播点
                // 尚未被消费（resumeSeekApplied=false），不清则新分 P 的首个 READY/1Hz tick
                // 会把新 P seek 到旧 P 的续播位置。清除后新 P 从头播（与官方口径一致：
                // 切集不继承旧分 P 续播点；服务端历史合并同被消费标志拦截，见
                // mergeServerResumeProgress）。
                resumeSeekApplied = true;
                resumePositionMs = 0;
                android.util.Log.i(TAG, "episode switch: resume point cleared (new part does not inherit old resume)");
                // fix-resume-server-history：切集=cid 变更（服务端历史按 aid/cid 记录）——
                // 自增代际使旧集的在途/晚到响应整体作废，复位发起标志与新集重拉重报；
                // 上报去重口径亦按集独立复位
                historySyncGen++;
                historyFetchIssuedGen = -1;
                lastReportedHistorySec = 0;
                // card/view_v2：切集自增代际作废在途拉取，并清已拉标记/存字段
                viewV2Gen++;
                viewV2IssuedKey = null;
                lastViewV2Card = null;
                // 911 在线人数：切集=cid 变更（与 onNewIntent 切内容同口径）——同步清
                // 文本并置 GONE：只 GONE 不清文本时，applyOnlineDisplay 以陈旧文本
                // 复显会让新集短暂复现上一分 P 的在线人数。置于 restartPlayback
                // 之前，确保新集起播后重新拉取前顶栏不残留旧集人数。
                vodOnlineFetchedCid = -1;
                if (tvPlayerOnline != null) {
                    tvPlayerOnline.setText("");
                    tvPlayerOnline.setVisibility(View.GONE);
                }
            }
        }
        if (!TextUtils.isEmpty(page.part)) {
            titleView.setText(page.part);
        }
        if (page.duration > 0) {
            videoDurationSec = page.duration;
        }
        updateEpisodeHighlight();
        restartPlayback();
        showHint(getString(R.string.player_episode_switched, page.page));
        android.util.Log.i(TAG, "episode switched: P" + page.page + " cid=" + page.cid);
        // fix-resume-server-history：为新集 cid 重发服务端历史拉取（内部按代际/类型
        // 门控；PGC 等不适用情形静默跳过）
        fetchServerHistoryIfPending();
    }

    /**
     * PGC 切集：更新 ep_id/标题/时长 → restartPlayback 按 epId>0 路由 startPgcFlow
     * 重取播放地址（switchToEpisode 的 PGC 等价路径；GM-043 试看态随新集重新评估）。
     */
    private void switchToPgcEpisode(int index) {
        if (pgcEpisodes == null || index < 0 || index >= pgcEpisodes.size()) {
            return;
        }
        Episode ep = pgcEpisodes.get(index);
        if (ep == null || ep.id <= 0) {
            return; // 无效集不切（与 VOD 越界静默防御一致）
        }
        // 切集：旧集线路切换意图作废（restartPlayback 亦会失效，此处显式收口）。
        invalidateRestoreIntents();
        restartSuppressRestoreArm = true; // 换内容：restartPlayback 不 arm 保位
        closeFeedbackPanelSilently(); // 切集收口旧集反馈面板并作废代际
        currentEpisodeIndex = index;
        epId = ep.id;
        if (ep.cid > 0) {
            currentCid = ep.cid;
        }
        if (ep.duration > 0) {
            videoDurationSec = ep.duration / 1000; // episodes.duration 单位毫秒
        }
        String epTitle = !TextUtils.isEmpty(ep.title) ? ep.title : ep.long_title;
        if (!TextUtils.isEmpty(epTitle)) {
            titleView.setText(epTitle);
        }
        updatePgcEpisodeHighlight();
        restartPlayback();
        showHint("已切换到第" + (index + 1) + "集");
        android.util.Log.i(TAG, "pgc episode switched: ep=" + ep.id + " index=" + index);
        // impl-pgc-sections P1-3：切集后随新集 aid+cid 重载弹幕（弹幕随集变化）
        schedulePgcDanmakuLoad(ep);
    }

    /** 倍速循环：0.5→0.75→1.0→1.25→1.5→2.0→0.5；持久化+应用+菜单标签同步。 */
    /**
     * P1-3 倍速选择面板（官方 PlayerMenuSecondView 二级面板形态）：
     * 替换旧「循环切换」——面板列出 0.5x~2.0x，当前项 ✓ 高亮，OK 确认。
     */
    private void openSpeedPanel() {
        final float cur = PlayerSettingsPanel.getPlaybackSpeed(this);
        float[] speeds = {0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f};
        List<OptionItem> options = new ArrayList<OptionItem>();
        for (final float s : speeds) {
            options.add(new OptionItem(
                    PlayerSettingsPanel.speedLabel(s),
                    false,
                    Math.abs(s - cur) < 0.001f,
                    new Runnable() {
                        @Override
                        public void run() {
                            applySpeedOption(s);
                        }
                    }));
        }
        openOptionPanel(getString(R.string.player_fix_option_speed_title), options);
    }

    /** 倍速面板确认：持久化 + 应用到播放中的播放器 + 菜单标签同步。 */
    private void applySpeedOption(float speed) {
        closeOptionPanel();
        PlayerSettingsPanel.setPlaybackSpeed(this, speed);
        if (player != null) {
            player.setPlaybackSpeed(speed);
        }
        updateMenuSpeedLabel();
        showHint(getString(R.string.player_hint_speed_restored,
                PlayerSettingsPanel.speedLabel(speed)));
        android.util.Log.i(TAG, "speed selected: " + speed);
    }

    /**
     * 剧集 tab（GM-059 + impl-pgc-sections P0/P1-1）：
     * - 点任一 tab 恒展示该 tab 内容（选集=剧集芯片、系列=季列表、花絮=section 集）；
     * - 仅重复点「当前已展开的同一 tab」才收起（与官方语义一致）。
     * 旧缺陷（「点了没用」成因）：① tab1/2 硬编码 showEpisodeEmpty 空壳（数据其实就在
     * 已调的 season 接口里，Models 缺字段被 Gson 静默丢弃）；② toggleEpisodePanel 在面板
     * VISIBLE 时无条件收起、onTabClicked 不区分「切 tab」与「收起」——看过系列/花絮空态后
     * 首次点「选集」反而把面板关掉。toggle 判定依据 panelContentTab（面板当前内容所属 tab）。
     */
    private void onTabClicked(int tab) {
        boolean panelShowing = episodePanel != null
                && episodePanel.getVisibility() == View.VISIBLE;
        // 重复点当前已展开的同一 tab = 收起（P1-1：只有同 tab 才收起）
        if (panelShowing && panelContentTab == tab) {
            collapseEpisodePanel(tab);
            return;
        }
        selectedTab = tab;
        updateTabSelectedStates();
        showTabContent(tab);
    }

    private void updateTabSelectedStates() {
        syncTabTextStates();
    }

    /** G-17 选中态同步：官方 MultiTabAdapter 以 setSelected 驱动
     *  selector_multi_tab_text（选中=#eeeeee 白字）；焦点色由 ColorStateList 处理。 */
    private void syncTabTextStates() {
        if (tvTabEpisodes != null) {
            tvTabEpisodes.setSelected(selectedTab == 0);
        }
        if (tvTabSeries != null) {
            tvTabSeries.setSelected(selectedTab == 1);
        }
        if (tvTabExtras != null) {
            tvTabExtras.setSelected(selectedTab == 2);
        }
    }



    // ---------------------------------------------------------------- TRI-13 播放列表（33）

    /**
     * 播放列表入口门控（纯逻辑，单测覆盖）：官方 type=33 仅 carousel 页出现、
     * 数据源为播放器队列（PlayerDataSource.getAvailableVideoItemList，封面/标题项）；
     * 本 app 队列 = PGC 剧集 / UGC 分 P，队列 <2（单集）无列表可看 → 隐藏入口，
     * 直播无队列 → 隐藏。避免单集时弹出只有一项的浮层。
     */
    static boolean playlistEntryVisible(boolean isLive, int queueSize) {
        return !isLive && queueSize >= 2;
    }

    /** 当前可播队列规模：PGC → pgcEpisodes，UGC → episodePages（与 showTabContent tab0 同源）。 */
    private int currentQueueSize() {
        if (epId > 0) {
            return pgcEpisodes == null ? 0 : pgcEpisodes.size();
        }
        return episodePages == null ? 0 : episodePages.size();
    }

    /** 按当前队列门控刷新「播放列表」入口显隐并重写行2 nextFocus 闭环。 */
    private void refreshPlaylistEntryVisibility() {
        if (btnMenuPlaylist == null) {
            return;
        }
        setMenuButtonVisible(btnMenuPlaylist,
                playlistEntryVisible(isLive, currentQueueSize()));
        syncMenuNextFocus();
    }

    /** 「播放列表」OK：展开 ↔ 收起（同 onTabClicked 重复点收起语义）。 */
    private void togglePlaylist() {
        if (playlistOpen) {
            closePlaylist();
            return;
        }
        openPlaylist();
    }

    /**
     * 展开播放列表浮层：复用选集面板（episodePanel）承载当前队列芯片——PGC
     * buildPgcEpisodeChips / UGC buildEpisodeChips（封面+标题、当前项高亮、
     * 点击走现有 switchToPgcEpisode/switchToEpisode 切集路径），仅标题改
     * 「播放列表（N）」。不新建第二套浮层/数据，与选集 tab0 同源；panelContentTab
     * 保持 -1（非 tab 内容），BACK/UP 焦点回退由 playlistOpen 分支收口。
     */
    private void openPlaylist() {
        if (episodePanel == null) {
            return;
        }
        if (!playlistEntryVisible(isLive, currentQueueSize())) {
            return; // 门控复核：入口可见时队列可能已收缩（如切季清空），不弹空浮层
        }
        playlistOpen = true;
        if (epId > 0) {
            setEpisodePanelTitle(R.string.player_panel_title_playlist_count,
                    pgcEpisodes.size());
            buildPgcEpisodeChips();
            episodePanel.setVisibility(View.VISIBLE);
            focusPgcEpisodeChip();
        } else {
            setEpisodePanelTitle(R.string.player_panel_title_playlist_count,
                    episodePages.size());
            buildEpisodeChips();
            episodePanel.setVisibility(View.VISIBLE);
            focusEpisodeChipEntry();
        }
    }

    /** 收起播放列表浮层；焦点在面板内时回退「播放列表」入口（与 collapseEpisodePanel 同构）。 */
    private void closePlaylist() {
        if (episodePanel == null) {
            playlistOpen = false;
            return;
        }
        boolean focusInside = isEpisodePanelFocusInside();
        playlistOpen = false;
        episodePanel.setVisibility(View.GONE);
        if (focusInside && btnMenuPlaylist != null) {
            btnMenuPlaylist.requestFocus();
        }
    }

    /**
     * impl-pgc-sections P0：展示指定 tab 内容并展开面板（onTabClicked 非收起分支调用）。
     * 选集(tab0)：PGC 用 pgcEpisodes / VOD 用 episodePages 芯片列表（原 toggleEpisodePanel
     * 选集分支语义不变）；系列(tab1)：PGC 用 pgcSeasonDetail.seasons（点击切季重入播放），
     * VOD/无数据源 → 官方空态；花絮(tab2)：PGC 用 pgcSeasonDetail.section（分组集，点击切集），
     * VOD/无数据源 → 官方空态。数据缺失一律 showEpisodeEmpty 兜底（不崩溃、不阻塞播放）。
     */
    private void showTabContent(int tab) {
        if (episodePanel == null) {
            return;
        }
        // TRI-13：tab 内容与播放列表浮层互斥——切到 tab 即退出播放列表态（panelContentTab
        // 由本方法重新赋值，BACK 焦点回退按 tab 走，不再回「播放列表」入口）。
        playlistOpen = false;
        panelContentTab = tab;
        if (tab == 1) {
            // 系列：seasons 来自已调的 season 接口（Models.PgcSeasonDetail.seasons，Gson 自动映射）
            List<Models.PgcSeasonDetail.DetailSeason> seasons =
                    pgcSeasonDetail == null ? null : pgcSeasonDetail.seasons;
            if (seasons == null || seasons.isEmpty()) {
                showEpisodeEmpty(R.string.player_empty_series);
                return;
            }
            setEpisodePanelTitle(R.string.player_panel_title_series_count, seasons.size());
            buildSeriesChips(seasons);
            episodePanel.setVisibility(View.VISIBLE);
            focusSeriesChipEntry();
            return;
        }
        if (tab == 2) {
            // 花絮：section 分组（Models.PgcSeasonDetail.section）；总集数=各组 episodes 之和
            List<Models.PgcSeasonDetail.Section> sections =
                    pgcSeasonDetail == null ? null : pgcSeasonDetail.section;
            int total = extrasTotalCount(sections);
            if (sections == null || sections.isEmpty() || total == 0) {
                showEpisodeEmpty(R.string.player_empty_extras);
                return;
            }
            setEpisodePanelTitle(R.string.player_panel_title_extras_count, total);
            buildExtrasChips(sections);
            episodePanel.setVisibility(View.VISIBLE);
            focusExtrasChipEntry();
            return;
        }
        // tab0 选集：PGC 剧集列表来自 fetchPgcSeasonDetail；VOD 多 P 来自 view pages
        if (epId > 0) {
            if (pgcEpisodes == null || pgcEpisodes.isEmpty()) {
                showEpisodeEmpty(R.string.player_empty_episodes);
                return;
            }
            setEpisodePanelTitle(R.string.player_panel_title_episodes_count, pgcEpisodes.size());
            buildPgcEpisodeChips();
            episodePanel.setVisibility(View.VISIBLE);
            focusPgcEpisodeChip();
            return;
        }
        if (episodePages == null || episodePages.isEmpty()) {
            showEpisodeEmpty(R.string.player_empty_episodes);
            return;
        }
        setEpisodePanelTitle(R.string.player_panel_title_episodes_count, episodePages.size());
        buildEpisodeChips();
        episodePanel.setVisibility(View.VISIBLE);
        // fix-round18-D2：面板展开后自动聚焦「当前集」芯片（tag==currentEpisodeIndex）；
        // 当前集未定位/芯片缺失时退首个可聚焦芯片（focusEpisodeChipEntry，与 tab 行 DOWN
        // 进面板入口同源语义）。空态走 showEpisodeEmpty 提前返回、不触及此处——不抢焦点。
        focusEpisodeChipEntry();
    }

    /**
     * impl-pgc-sections P1-1：收起面板并把焦点送回 tab 对应 tab 按钮（仅当该 tab 已展开时
     * 由 onTabClicked/BACK 调用）。焦点原在面板内才回退（与旧 toggleEpisodePanel 收起分支同语义），
     * 避免把焦点从别处抢到 tab 按钮。
     */
    private void collapseEpisodePanel(int tab) {
        if (episodePanel == null) {
            return;
        }
        // TRI-13：播放列表浮层收起走 closePlaylist（焦点回「播放列表」入口，
        // 而非本方法的 tab 映射）；两处 BACK 路由均经本方法，故在此统一拦截。
        if (playlistOpen) {
            closePlaylist();
            return;
        }
        boolean focusInside = isEpisodePanelFocusInside();
        episodePanel.setVisibility(View.GONE);
        panelContentTab = -1;
        if (focusInside) {
            View tabBtn = tab == 1 ? btnTabSeries : (tab == 2 ? btnTabExtras : btnTabEpisodes);
            if (tabBtn != null) {
                tabBtn.requestFocus();
            }
        }
    }

    /**
     * P2-4：花絮总集数 = 各 section 组 episodes 之和（showTabContent 花絮 tab 与
     * 晚到数据补计数标题同源口径）。
     */
    private static int extrasTotalCount(List<Models.PgcSeasonDetail.Section> sections) {
        int total = 0;
        if (sections != null) {
            for (Models.PgcSeasonDetail.Section s : sections) {
                if (s != null && s.episodes != null) {
                    total += s.episodes.size();
                }
            }
        }
        return total;
    }

    /**
     * impl-pgc-sections P1-2：面板标题计数文案。官方一手实证全角括号格式（选集（%s）/花絮（%s），
     * gemini selector count>0 才带括号）。count>0 → 「选集（N）」等 + VISIBLE；count==0 → GONE
     * （空态文案已自解释，避免「选集」+「暂无选集」冗余叠显）。
     */
    private void setEpisodePanelTitle(int countRes, int count) {
        if (tvEpisodePanelTitle == null) {
            return;
        }
        if (count > 0) {
            tvEpisodePanelTitle.setText(getString(countRes, count));
            tvEpisodePanelTitle.setVisibility(View.VISIBLE);
        } else {
            tvEpisodePanelTitle.setVisibility(View.GONE);
        }
    }

    private void showEpisodeEmpty(int emptyRes) {
        if (episodePanel == null) {
            return;
        }
        episodePanel.setVisibility(View.VISIBLE);
        if (episodeList != null) {
            episodeList.removeAllViews();
        }
        if (tvEpisodeEmpty != null) {
            tvEpisodeEmpty.setText(emptyRes);
            tvEpisodeEmpty.setVisibility(View.VISIBLE);
        }
        // impl-pgc-sections P1-2：空态隐藏标题行（count==0 无数据，避免「选集」+「暂无选集」冗余）
        if (tvEpisodePanelTitle != null) {
            tvEpisodePanelTitle.setVisibility(View.GONE);
        }
    }

    // ---------------------------------------------------------------- impl-pgc-sections P0-1 系列 tab

    /**
     * 系列 tab 季卡片列表（数据源 pgcSeasonDetail.seasons，实测 seasons[] 含当前季）。
     * impl-cts-panel：CTS 卡片形态（item_player_episode_card.xml，官方
     * recycler_item_common_cts 复刻——封面 217.6x122.67 + 两行标题 + 角标）；
     * 标题 = 季标题 + 集数（new_ep.index_show 如「全13话」）；封面缺失退 new_ep.cover，
     * 再缺失 = 渐变占位 + index_show 文字。角标 badgeLabel 封面右下（BadgeText 归一）。
     * 点击某季 → switchToSeason(season_id) 带新季重入播放（重取首集走 startPgcFlow，
     * 不把旧季 epId 带错）——点击路径不变。当前季（seasonId）高亮（Long tag 口径不变，
     * updateSeriesHighlight 消费）。卡片可聚焦：LEFT/RIGHT 季间移动、OK 切季。
     */
    private void buildSeriesChips(List<Models.PgcSeasonDetail.DetailSeason> seasons) {
        if (episodeList == null || seasons == null || seasons.isEmpty()) {
            return;
        }
        episodeList.removeAllViews();
        if (tvEpisodeEmpty != null) {
            tvEpisodeEmpty.setVisibility(View.GONE);
        }
        for (int i = 0; i < seasons.size(); i++) {
            final Models.PgcSeasonDetail.DetailSeason season = seasons.get(i);
            if (season == null || season.season_id <= 0) {
                continue; // 无效季不渲染（与剧集卡片无效集静默防御一致）
            }
            final long targetSeasonId = season.season_id;
            // 封面：season.cover 优先，缺失退 new_ep.cover（两实测字段均存在时前者有值）
            String coverUrl = season.cover;
            if (TextUtils.isEmpty(coverUrl) && season.new_ep != null) {
                coverUrl = season.new_ep.cover;
            }
            StringBuilder titleSb = new StringBuilder();
            if (!TextUtils.isEmpty(season.season_title)) {
                titleSb.append(season.season_title.trim());
            }
            String indexShow = season.new_ep != null && !TextUtils.isEmpty(season.new_ep.index_show)
                    ? season.new_ep.index_show.trim() : "";
            if (!indexShow.isEmpty()) {
                titleSb.append(' ').append(indexShow);
            }
            View card = inflateCtsCard();
            bindCtsCard(card, titleSb.toString(), coverUrl, null, season.badgeLabel(), indexShow);
            card.setTag(season.season_id); // Long tag：当前季高亮/焦点定位用（口径不变）
            card.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    switchToSeason(targetSeasonId);
                }
            });
            episodeList.addView(card, lpCtsCard());
        }
        updateSeriesHighlight();
    }

    /** 系列当前季高亮：selected + 全不透明；其它季 60% 透明（与剧集芯片同口径）。 */
    private void updateSeriesHighlight() {
        if (episodeList == null) {
            return;
        }
        for (int i = 0; i < episodeList.getChildCount(); i++) {
            View child = episodeList.getChildAt(i);
            if (child == null) {
                continue;
            }
            Object tag = child.getTag();
            boolean selected = tag instanceof Long && (Long) tag == seasonId;
            child.setSelected(selected);
            child.setAlpha(selected ? 1f : 0.6f);
        }
    }

    /** 系列 tab 焦点入口：优先聚焦当前季芯片（tag==seasonId）；未命中退首个可聚焦芯片。
     *  返回是否成功落焦（tab 行 DOWN 分派据此决定回退逐行移动）。 */
    private boolean focusSeriesChipEntry() {
        View target = null;
        if (episodeList != null) {
            for (int i = 0; i < episodeList.getChildCount(); i++) {
                View child = episodeList.getChildAt(i);
                Object tag = child == null ? null : child.getTag();
                if (child != null && child.isShown() && child.isFocusable()
                        && tag instanceof Long && (Long) tag == seasonId) {
                    target = child;
                    break;
                }
            }
            if (target == null) {
                for (int i = 0; i < episodeList.getChildCount(); i++) {
                    View child = episodeList.getChildAt(i);
                    if (child != null && child.isShown() && child.isFocusable()) {
                        target = child;
                        break;
                    }
                }
            }
        }
        if (target != null) {
            return target.requestFocus();
        }
        return false;
    }

    /**
     * impl-pgc-sections P0-1：系列 tab 点击某季——带新 season_id 重入播放。
     * 复位旧季剧集/追番态（与 onNewIntent 换内容复位同构）→ 拉新季详情取首集（first_ep）
     * → 落地 epId/currentCid/标题/时长 → 缓存新季 episodes（startPgcFlow 内
     * schedulePgcEpisodeFetch 因同季跳过重复拉取）→ startPgcFlow 重取播放地址。
     * ⚠️ 不把旧季 epId 带错（旧集不在新季列表，locatePgcEpisode 不命中→不高亮）。
     * 过期守卫：seasonSwitchGen 代际——onNewIntent 换内容/再次切季自增作废在途请求。
     */
    private void switchToSeason(final long newSeasonId) {
        if (isLive || newSeasonId <= 0) {
            return;
        }
        if (newSeasonId == seasonId) {
            // 点击当前季：无需切季，收起面板回选集视图（避免「点了没用」式死响应）
            collapseEpisodePanel(panelContentTab >= 0 ? panelContentTab : selectedTab);
            return;
        }
        android.util.Log.i(TAG, "pgc series switch: season " + seasonId + " -> " + newSeasonId);
        // 换内容收口：作废两套恢复意图 + READY 暂存并复位线路重启标记，
        // 不依赖 restoreIdentityMatches 的 cid 守卫兜底（startPgcFlow 本身
        // 不失效——手动切档路径需保留 arm；切季在此入口与首集落地前双收口）。
        invalidateRestoreIntents();
        lineSwitchRestartPending = false;
        // 收起面板并复位到选集 tab（新季内容拉取完成后由 buildPgcEpisodeChips 重建）
        if (episodePanel != null) {
            episodePanel.setVisibility(View.GONE);
        }
        panelContentTab = -1;
        selectedTab = 0;
        updateTabSelectedStates();
        // 复位旧季剧集/追番态（onNewIntent 换内容复位同构，保证新季数据不被旧季污染）
        pgcEpisodes = null;
        pgcEpisodesLoadedSeason = 0;
        pgcEpisodesFetching = false;
        pgcSeasonDetail = null;
        followTouchedSeason = -1;
        followState = -1;
        updateFollowLabel();
        currentEpisodeIndex = -1;
        currentCid = 0;
        // fix-4003：切季=新内容=新播放会话——复位自动降级预算与黑名单。本路径成功
        // 后直接调 startPgcFlow（绕过 restartPlayback 的复位入口），不复位会让新季
        // 继承旧季耗尽的预算/失败编码黑名单。
        resetDecoderFallbackState();
        final int gen = ++seasonSwitchGen; // 代际守卫：onNewIntent/再次切季自增作废本请求
        showLoading(getString(R.string.player_loading));
        fetching = true;
        BiliClient.fetchPgcSeasonDetail(newSeasonId, new BiliClient.Callback<Models.PgcSeasonDetail>() {
            @Override
            public void onSuccess(Models.PgcSeasonDetail data) {
                if (isFinishing() || gen != seasonSwitchGen) {
                    return; // 已换内容/已有更新的切季：丢弃旧响应
                }
                fetching = false;
                List<Episode> eps = data == null ? null : data.episodes;
                Episode first = (eps == null || eps.isEmpty()) ? null : eps.get(0);
                if (first == null || first.id <= 0) {
                    showError("获取该季剧集列表失败");
                    return;
                }
                // 落地 season_id + 新季首集（first_ep）——不带旧季 epId
                seasonId = newSeasonId;
                pgcSeasonDetail = data;
                epId = first.id;
                currentEpisodeIndex = 0;
                if (first.cid > 0) {
                    currentCid = first.cid;
                }
                if (first.duration > 0) {
                    videoDurationSec = first.duration / 1000; // episodes.duration 单位毫秒
                }
                String t = !TextUtils.isEmpty(first.title) ? first.title : first.long_title;
                if (!TextUtils.isEmpty(t)) {
                    titleView.setText(t);
                }
                // 缓存新季 episodes（startPgcFlow 内 schedulePgcEpisodeFetch 因同季跳过）
                pgcEpisodes = eps;
                pgcEpisodesLoadedSeason = newSeasonId;
                // TRI-13：切季队列更新 → 刷新「播放列表」门控。
                refreshPlaylistEntryVisibility();
                // 追番态初始化（新季 user_status.follow；缺失保持 -1 未知态→「追番」）
                if (data.userStatus != null) {
                    followState = data.userStatus.follow == 1 ? 1 : 0;
                }
                updateFollowLabel();
                // 首集落地前再次收口（入口失效之后在途期间不得残留旧季意图）：
                // 换内容不恢复旧季位置，lineSwitchRestartPending 复位防误判线路重启。
                invalidateRestoreIntents();
                lineSwitchRestartPending = false;
                // 重取播放地址（startPgcFlow：fetchPgcTopInfo + schedulePgcEpisodeFetch(跳过) + requestPgcPlaybackUrl）
                startPgcFlow();
                // 重建新季选集芯片 + 新季首集 aid+cid 重载弹幕（P1-3）。
                // P3：切季成功后的焦点落点——菜单仍可见时重开展示选集面板并聚焦新季
                // 首集芯片（currentEpisodeIndex=0 → focusPgcEpisodeChip 命中当前集）；
                // 旧实现面板在切季开始时置 GONE 后焦点悬空，被框架甩到图标行「下一集」
                // 图标。菜单已自动淡出（切季在途超 3s）时保持旧行为：只重建芯片不强弹。
                if (menuVisible) {
                    showTabContent(0);
                } else {
                    buildPgcEpisodeChips();
                }
                schedulePgcDanmakuLoad(first);
                showHint(getString(R.string.player_series_switched,
                        data.season_title == null ? "" : data.season_title));
                android.util.Log.i(TAG, "pgc series switched: season=" + newSeasonId
                        + " first_ep=" + first.id);
            }

            @Override
            public void onError(String reason) {
                if (isFinishing() || gen != seasonSwitchGen) {
                    return;
                }
                fetching = false;
                showError("切换系列失败：" + reason);
                android.util.Log.w(TAG, "pgc series switch failed: season="
                        + newSeasonId + " (" + reason + ")");
            }
        });
    }

    // ---------------------------------------------------------------- impl-pgc-sections P0-2 花絮 tab

    /**
     * 花絮 tab section 分组集列表（数据源 pgcSeasonDetail.section，实测 section[] 无花絮=null）。
     * impl-cts-panel：每组先渲染分组标题（不可聚焦 label，如「PV＆其他」；加高后面板
     * 内容 ~216px，label 改满高垂直居中——旧 wrap 高度在 211px 卡片旁悬顶），后接该组
     * CTS 集卡片（与选集/系列同款：封面 + 标题 + 时长角标）。花絮集与主 episodes 同形状
     * （id=ep_id/aid/cid/cover/section_type），复用 Episode 类；点击仍走
     * switchToPgcEpisodeDirect 切集（路径不变），无序号 tag（currentEpisodeIndex=-1
     * 不高亮，口径不变）。多组横向滚动顺次排布；分组标题 focusable=false，D-pad
     * LEFT/RIGHT 自动跳过、焦点入口直落集卡片。
     */
    private void buildExtrasChips(List<Models.PgcSeasonDetail.Section> sections) {
        if (episodeList == null || sections == null || sections.isEmpty()) {
            return;
        }
        episodeList.removeAllViews();
        if (tvEpisodeEmpty != null) {
            tvEpisodeEmpty.setVisibility(View.GONE);
        }
        for (int i = 0; i < sections.size(); i++) {
            Models.PgcSeasonDetail.Section section = sections.get(i);
            if (section == null) {
                continue;
            }
            // 分组标题（不可聚焦 label）：组名如「PV＆其他」
            if (!TextUtils.isEmpty(section.title)) {
                TextView groupLabel = new TextView(this);
                groupLabel.setText(section.title.trim());
                groupLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.95f);
                groupLabel.setTextColor(0xFFEEEEEE);
                groupLabel.setGravity(Gravity.CENTER);
                groupLabel.setPadding(canvasPx(8), 0, canvasPx(16), 0);
                groupLabel.setFocusable(false);
                episodeList.addView(groupLabel, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.MATCH_PARENT));
            }
            List<Episode> eps = section.episodes;
            if (eps == null) {
                continue;
            }
            for (int j = 0; j < eps.size(); j++) {
                final Episode ep = eps.get(j);
                if (ep == null || ep.id <= 0) {
                    continue; // 无效集不渲染
                }
                View card = inflateCtsCard();
                String title = !TextUtils.isEmpty(ep.title) ? ep.title : ep.long_title;
                String marker = ep.duration > 0 ? formatPgcDuration(ep.duration) : null;
                bindCtsCard(card, title, ep.cover, marker, ep.badgeLabel(), null);
                card.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        switchToPgcEpisodeDirect(ep);
                    }
                });
                episodeList.addView(card, lpCtsCard());
            }
        }
    }

    /** 花絮 tab 焦点入口：聚焦首个可聚焦集芯片（分组标题不可聚焦自动跳过）。
     *  返回是否成功落焦（tab 行 DOWN 分派据此决定回退逐行移动）。 */
    private boolean focusExtrasChipEntry() {
        if (episodeList == null) {
            return false;
        }
        for (int i = 0; i < episodeList.getChildCount(); i++) {
            View child = episodeList.getChildAt(i);
            if (child != null && child.isShown() && child.isFocusable()) {
                return child.requestFocus();
            }
        }
        return false;
    }

    /**
     * impl-pgc-sections P0-2：按集对象切集（花絮 section 集等不在主列表的 Episode）。
     * 与 switchToPgcEpisode(index) 同路径但不依赖 pgcEpisodes 下标——花絮集不在主剧集
     * 列表，currentEpisodeIndex 置 -1（选集 tab 不高亮该集）。切集后随新集 aid+cid 重载
     * 弹幕（P1-3）。无效集（id<=0）静默不切（与 switchToPgcEpisode 越界防御一致）。
     */
    private void switchToPgcEpisodeDirect(Episode ep) {
        if (ep == null || ep.id <= 0) {
            return;
        }
        invalidateRestoreIntents(); // 切集：线路切换意图作废
        restartSuppressRestoreArm = true; // 换内容：restartPlayback 不 arm 保位
        closeFeedbackPanelSilently(); // 切集收口旧集反馈面板并作废代际
        epId = ep.id;
        if (ep.cid > 0) {
            currentCid = ep.cid;
        }
        if (ep.duration > 0) {
            videoDurationSec = ep.duration / 1000; // episodes.duration 单位毫秒
        }
        String epTitle = !TextUtils.isEmpty(ep.title) ? ep.title : ep.long_title;
        if (!TextUtils.isEmpty(epTitle)) {
            titleView.setText(epTitle);
        }
        // 花絮集不在主剧集列表：清当前集下标（选集 tab 不高亮；回选集 tab 重建芯片）
        currentEpisodeIndex = -1;
        restartPlayback();
        showHint(!TextUtils.isEmpty(epTitle)
                ? getString(R.string.player_extras_switched, epTitle)
                : getString(R.string.player_extras_switched, "花絮"));
        android.util.Log.i(TAG, "pgc extras episode switched: ep=" + ep.id
                + " section_type=" + ep.section_type);
        // P1-3：随新集 aid+cid 重载弹幕（切集后弹幕变化）
        schedulePgcDanmakuLoad(ep);
    }

    // ---------------------------------------------------------------- impl-pgc-sections P1-3 PGC 弹幕

    /**
     * PGC 弹幕加载：PGC 剧集数据自带 aid/cid（seg.so 需 aid+cid 配对），剧集信息到位后
     * （初始剧集列表到达 / 切集 / 切季）以该集 aid+cid 直接加载。
     * 旧缺陷：scheduleDanmakuLoad 首行 {@code epId > 0} 直接 return，且三处调用点
     * （showPreview/enterPlayback/restartPlayback）全 VOD-only → PGC 弹幕从不加载。
     * 本方法不走 ensureAid（PGC 无 bvid，aid 由剧集数据直供）；直播/无效集静默跳过。
     * ⚠️ 不改 DanmakuView（字形位图缓存刚被别人修过），只负责把 PGC 数据接上。
     */
    private void schedulePgcDanmakuLoad(final Episode ep) {
        if (isLive || ep == null || ep.aid <= 0 || ep.cid <= 0) {
            return;
        }
        handler.post(new Runnable() {
            @Override
            public void run() {
                loadDanmakuSegments(ep.aid, ep.cid);
            }
        });
    }

    /**
     * 构建选集卡片（VOD 多 P = pages；横向滚动，点击切集）。
     * impl-cts-panel：VOD 同款 CTS 卡片形态；VOD 无封面/角标/时长逐 P 数据源 →
     * 封面区渐变占位 + 「PN」序号文字（不造假封面），标题 = part 兜底 PN。
     * P2-⑦ 焦点契约不变：卡片可聚焦 + Integer tag（focusEpisodeChipEntry 匹配
     * currentEpisodeIndex）、面板内 LEFT/RIGHT 框架焦点搜索、OK 点击切集。
     */
    private void buildEpisodeChips() {
        if (episodeList == null) {
            return;
        }
        episodeList.removeAllViews();
        if (tvEpisodeEmpty != null) {
            tvEpisodeEmpty.setVisibility(View.GONE);
        }
        for (int i = 0; i < episodePages.size(); i++) {
            final int index = i;
            final Models.Page page = episodePages.get(i);
            View card = inflateCtsCard();
            String part = page.part == null ? "" : page.part.trim();
            String pn = "P" + page.page;
            bindCtsCard(card, !TextUtils.isEmpty(part) ? part : pn, null, null, null, pn);
            card.setTag(index);
            card.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    switchToEpisode(index);
                }
            });
            episodeList.addView(card, lpCtsCard());
        }
        updateEpisodeHighlight();
    }

    /** 当前集芯片高亮（selected 态）。 */
    private void updateEpisodeHighlight() {
        if (episodeList == null) {
            return;
        }
        for (int i = 0; i < episodeList.getChildCount(); i++) {
            episodeList.getChildAt(i).setSelected(i == currentEpisodeIndex);
        }
    }

    // ---------------------------------------------------------------- PGC 选集芯片（fetchPgcSeasonDetail 数据源）

    /**
     * 构建 PGC 剧集卡片（impl-cts-panel：官方 CTS 选集抽屉卡片形态）：
     * 封面（Glide，ep.cover）+ 标题「N 标题」（两行省略，官方 maxLines=2 口径）+
     * 时长角标（封面右上）+ 内容角标（badgeLabel 非空才显示，BadgeText 归一，
     * 不硬编码「会员/付费」）+ 当前集播放进度（仅真实数据，bindCtsCardProgress）。
     * 卡片可聚焦：D-pad 左右经默认焦点搜索在卡间移动、OK 切集（点击路径
     * switchToPgcEpisode 不变）；当前播放集高亮（selected + 全不透明 + Integer tag，
     * updatePgcEpisodeHighlight/focusPgcEpisodeChip 口径均不变）。
     */
    private void buildPgcEpisodeChips() {
        if (episodeList == null || pgcEpisodes == null || pgcEpisodes.isEmpty()) {
            return;
        }
        episodeList.removeAllViews();
        if (tvEpisodeEmpty != null) {
            tvEpisodeEmpty.setVisibility(View.GONE);
        }
        for (int i = 0; i < pgcEpisodes.size(); i++) {
            Episode ep = pgcEpisodes.get(i);
            if (ep == null) {
                continue;
            }
            final int index = i;
            View card = inflateCtsCard();
            String title = !TextUtils.isEmpty(ep.title) ? ep.title : ep.long_title;
            String cardTitle = (index + 1)
                    + (TextUtils.isEmpty(title) ? "" : " " + title.trim());
            String marker = ep.duration > 0 ? formatPgcDuration(ep.duration) : null;
            bindCtsCard(card, cardTitle, ep.cover, marker, ep.badgeLabel(), null);
            bindCtsCardProgress(card, index, ep);
            card.setTag(index);
            card.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    switchToPgcEpisode(index);
                }
            });
            episodeList.addView(card, lpCtsCard());
        }
        updatePgcEpisodeHighlight();
    }

    /** 毫秒 → h:mm:ss / mm:ss（选集芯片时长展示）。 */
    private static String formatPgcDuration(long millis) {
        long totalSec = millis / 1000;
        long h = totalSec / 3600;
        long m = (totalSec % 3600) / 60;
        long s = totalSec % 60;
        if (h > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.US, "%02d:%02d", m, s);
    }

    // ---------------------------------------------------------------- impl-cts-panel CTS 卡片构件

    /**
     * CTS 卡片尺寸/间距常量（官方 1024 桶 px == 画布 px，calib-p1 口径 note #206/#284）：
     * 卡 217.6x211.2 = dimen 0x7f070313/0x7f070305 @values-nodpi-1024x600（×1.875
     * 回验 = 官方标称 408x396/1920 桶）；卡间距 = marginRight 0x7f0702dd 19.2px。
     * 规格换算全记录见 item_player_episode_card.xml 头注释。
     */
    private static final float CTS_CARD_W_PX = 217.6f;
    private static final float CTS_CARD_H_PX = 211.2f;
    private static final float CTS_CARD_GAP_PX = 19.2f;

    /** 实例化 CTS 卡片（item_player_episode_card.xml；焦点态 bg_card_focus=官方 0x7f0802c7 复刻）。 */
    private View inflateCtsCard() {
        return LayoutInflater.from(this).inflate(R.layout.item_player_episode_card, episodeList, false);
    }

    /** CTS 卡片布局参数：固定卡尺寸（画布 px）+ 官方 19.2px 右间距。 */
    private LinearLayout.LayoutParams lpCtsCard() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                canvasPx(CTS_CARD_W_PX), canvasPx(CTS_CARD_H_PX));
        lp.setMargins(0, 0, canvasPx(CTS_CARD_GAP_PX), 0);
        return lp;
    }

    /**
     * 绑定 CTS 卡片公共字段：标题（两行省略，官方 cts_tv_title maxLines=2+ellipsize）、
     * 封面（PgcAdapter.loadCover 统一入口：normalizeCoverUrl 归一 + 透明 placeholder +
     * RoundedCorners(cover_radius 2.85dp≈官方 0x7f0704c5 4.27px) + 失败 1.2s 重试一次）、
     * 时长角标 markerText（非空才显示）、内容角标 badgeText（非空才显示）、无封面占位
     * placeholderText（VOD「PN」/系列 index_show；null/空 = 纯渐变占位）。
     */
    private void bindCtsCard(View card, String title, String coverUrl, String markerText,
                             String badgeText, String placeholderText) {
        TextView titleView = card.findViewById(R.id.tv_card_title);
        titleView.setText(title == null ? "" : title);
        TextView marker = card.findViewById(R.id.tv_card_marker);
        if (!TextUtils.isEmpty(markerText)) {
            marker.setText(markerText);
            marker.setVisibility(View.VISIBLE);
        } else {
            marker.setVisibility(View.GONE);
        }
        TextView badge = card.findViewById(R.id.tv_card_badge);
        if (!TextUtils.isEmpty(badgeText)) {
            badge.setText(badgeText);
            badge.setVisibility(View.VISIBLE);
        } else {
            badge.setVisibility(View.GONE);
        }
        ImageView cover = card.findViewById(R.id.iv_card_cover);
        TextView placeholder = card.findViewById(R.id.tv_card_placeholder);
        // 封面统一入口（P3-2 同口径）：归一 + loadCover（透明 placeholder + 圆角 +
        // 失败 1.2s 重试一次）；空 URL 分支保持官方文字占位（视觉不变）。
        String url = PgcAdapter.normalizeCoverUrl(coverUrl);
        if (TextUtils.isEmpty(url)) {
            // reviewer-22 N2：空 URL 分支绕过 loadCover（未经入口 setTag）——旧重试会把
            // 旧封面画到本卡。补清 tag（loadCover 的空 URL 分支入口已 setTag(null)）。
            cover.setTag(R.id.cover_retry_url_tag, null);
            cover.setTag(R.id.cover_loaded_url_tag, null);
            cover.setVisibility(View.GONE);
            placeholder.setText(placeholderText == null ? "" : placeholderText);
            placeholder.setVisibility(View.VISIBLE);
        } else {
            cover.setVisibility(View.VISIBLE);
            placeholder.setVisibility(View.GONE);
            int radius = getResources().getDimensionPixelSize(R.dimen.cover_radius);
            // anchor=卡片视图（loadCover 要求 View 锚点；Glide 经其 context 解析，
            // 与原 Glide.with(this) 同生命周期口径）。
            PgcAdapter.loadCover(card, cover, url, radius);
        }
    }

    /**
     * CTS 卡片播放进度（仅真实数据，不造假）：官方逐集 WatchProgress 本仓未解析
     * （无数据源），故仅当前集用播放器实时位置画进度条（player.getCurrentPosition()
     * / 该集 duration，面板展开时点查一次）；其余集/位置未知/时长缺失恒隐藏。
     */
    private void bindCtsCardProgress(View card, int index, Episode ep) {
        View track = card.findViewById(R.id.v_card_progress_track);
        View fill = card.findViewById(R.id.v_card_progress_fill);
        long posMs = player != null ? player.getCurrentPosition() : 0L;
        if (index != currentEpisodeIndex || ep == null || ep.duration <= 0 || posMs <= 0) {
            track.setVisibility(View.GONE);
            fill.setVisibility(View.GONE);
            return;
        }
        float frac = Math.min(1f, Math.max(0f, posMs / (float) ep.duration));
        track.setVisibility(View.VISIBLE);
        fill.setVisibility(View.VISIBLE);
        FrameLayout.LayoutParams flp = (FrameLayout.LayoutParams) fill.getLayoutParams();
        flp.width = Math.round(canvasPx(CTS_CARD_W_PX) * frac);
        fill.setLayoutParams(flp);
    }

    /**
     * PGC 当前集高亮：selected + 全不透明；非当前集 60% 透明度
     * （player_bg_episode_chip 无 selected 态，用透明度区分当前集）。
     */
    private void updatePgcEpisodeHighlight() {
        if (episodeList == null) {
            return;
        }
        for (int i = 0; i < episodeList.getChildCount(); i++) {
            View child = episodeList.getChildAt(i);
            Object tag = child.getTag();
            boolean selected = tag instanceof Integer && (Integer) tag == currentEpisodeIndex;
            child.setSelected(selected);
            child.setAlpha(selected ? 1f : 0.6f);
        }
    }

    /**
     * D-pad 入口：焦点落在当前集芯片（HorizontalScrollView 自动跟随滚动）；
     * 当前集未定位（id/cid 均未命中）时聚焦首个芯片作为导航入口。
     */
    private void focusPgcEpisodeChip() {
        if (episodeList == null) {
            return;
        }
        View target = null;
        for (int i = 0; i < episodeList.getChildCount(); i++) {
            View child = episodeList.getChildAt(i);
            Object tag = child.getTag();
            if (tag instanceof Integer && (Integer) tag == currentEpisodeIndex) {
                target = child;
                break;
            }
            if (currentEpisodeIndex < 0 && target == null) {
                target = child;
            }
        }
        if (target != null) {
            target.requestFocus();
        }
    }

    /**
     * 当前焦点是否在选集面板内（面板内芯片导航分支用；P2-⑦ 起 VOD 芯片亦可聚焦，
     * 本分支对 VOD/PGC 都生效）。
     * 可见链门控：必须 menuVisible 为真、面板非空且 isShown()——isShown() 校验整条祖先链，
     * bottomBar 被 hideMenu 收起时即使面板自身 visibility 仍为 VISIBLE 也视为未展示。
     * 防止晚到数据把焦点抢到隐藏芯片后本方法误判为「焦点在面板内」而吞掉全屏按键。
     */
    private boolean isEpisodePanelFocusInside() {
        if (!menuVisible || episodePanel == null || !episodePanel.isShown()) {
            return false;
        }
        View node = getCurrentFocus();
        while (node != null) {
            if (node == episodePanel) {
                return true;
            }
            android.view.ViewParent parent = node.getParent();
            node = parent instanceof View ? (View) parent : null;
        }
        return false;
    }

    /**
     * P2-⑦：选集面板是否真实展示（菜单可见且面板 isShown——与 isEpisodePanelFocusInside
     * 同款可见链门控：bottomBar 被 hideMenu 收起时面板自身 VISIBLE 不算展示）。
     */
    private boolean isEpisodePanelShown() {
        return episodePanelActuallyShown(menuVisible, episodePanel != null,
                episodePanel != null && episodePanel.isShown());
    }

    /**
     * fix-player-nav P3a：选集面板「真实展示」纯判定（自 isEpisodePanelShown 可见链
     * 门控抽取，JVM 单测零 Android 依赖）：菜单可见且面板实例存在且面板 isShown 三者
     * 同时成立才算展示——bottomBar 被 hideMenu 收起时面板自身 VISIBLE 不算展示。
     * 控制条 BACK 路由（onKeyDown menuVisible 分支）以此决定是否优先关面板。
     */
    static boolean episodePanelActuallyShown(boolean menuVisible, boolean panelExists,
            boolean panelShown) {
        return menuVisible && panelExists && panelShown;
    }

    /**
     * fix-player-nav P3a：选集面板收起后焦点回退的目标 tab 纯判定——panelContentTab
     * 有值（0 选集/1 系列/2 花絮）时用它；-1 哨兵（未展开过面板内容）退 selectedTab。
     * 自 onKeyDown 两处内联三元抽取，JVM 单测零 Android 依赖。
     */
    static int episodeCollapseTargetTab(int panelContentTab, int selectedTab) {
        return panelContentTab >= 0 ? panelContentTab : selectedTab;
    }

    /** P2-⑦：当前焦点是否在剧集 tab 行（tab 行）——DOWN 是否应送焦点进选集面板的判定。 */
    private boolean isFocusOnTabRow() {
        View focused = getCurrentFocus();
        if (focused == null || !focused.isShown() || tabRowItems == null) {
            return false;
        }
        for (View item : tabRowItems) {
            if (item == focused) {
                return true;
            }
        }
        return false;
    }

    /**
     * P2-⑦：选集芯片焦点入口（tab 行 DOWN 进面板，VOD/PGC 通用）。优先聚焦当前集芯片
     * （与 focusPgcEpisodeChip 语义对齐）；当前集未定位（id/cid 均未命中）或芯片缺失时
     * 取首个可聚焦芯片作导航入口。面板无可聚焦芯片（空态/布局损坏）返回 false，
     * 调用方回退常规逐行移动（tab 行末行边界=保持不动）。HorizontalScrollView 会随
     * requestFocus 自动滚动到可见位置（同 PGC focusPgcEpisodeChip 注释）。
     */
    private boolean focusEpisodeChipEntry() {
        if (episodeList == null) {
            return false;
        }
        View target = null;
        if (currentEpisodeIndex >= 0) {
            for (int i = 0; i < episodeList.getChildCount(); i++) {
                View child = episodeList.getChildAt(i);
                Object tag = child == null ? null : child.getTag();
                if (child != null && child.isShown() && child.isFocusable()
                        && tag instanceof Integer && (Integer) tag == currentEpisodeIndex) {
                    target = child;
                    break;
                }
            }
        }
        if (target == null) {
            // 当前集未定位或当前集芯片缺失：取首个可聚焦芯片，不让 DOWN 空悬
            for (int i = 0; i < episodeList.getChildCount(); i++) {
                View child = episodeList.getChildAt(i);
                if (child != null && child.isShown() && child.isFocusable()) {
                    target = child;
                    break;
                }
            }
        }
        return target != null && target.requestFocus();
    }

    /**
     * P3：tab 行 DOWN 进面板的入口分派——按面板内容所属 tab 送焦点：选集→当前集
     * 芯片 / 系列→当前季芯片（Long tag==seasonId）/ 花絮→首个集芯片。旧实现统一
     * focusEpisodeChipEntry（Integer tag==currentEpisodeIndex）：系列芯片 tag 为
     * Long（season_id）永不匹配 → 恒退首个芯片（落首季而非当前季）。各 tab 入口
     * 与 showTabContent 展开时的落焦同源（focusEpisodeChipEntry/focusSeriesChipEntry/
     * focusExtrasChipEntry）。
     */
    private boolean focusPanelChipEntry() {
        if (panelContentTab == 1) {
            return focusSeriesChipEntry();
        }
        if (panelContentTab == 2) {
            return focusExtrasChipEntry();
        }
        return focusEpisodeChipEntry();
    }

    // ---------------------------------------------------------------- 封面预览页（GM-038）

    /**
     * 封面预览页（仅 VOD）：封面/标题/简介/播放按钮；OK 进入播放、BACK 返回。
     * 官方默认入口：VOD UGC fetchView 成功后先展示本页，按 OK 进入播放。
     */
    private void showPreview(Models.ViewData data) {
        // fix-logout-and-glide P3：showPreview 经 fetchView 异步回调进入
        // （onSuccess → showPreview），用户可在回调到达前 finish 本 Activity；
        // 此时 Glide.with(this) 抛 IllegalArgumentException("You cannot start a
        // load for a destroyed activity")（verify-round17 logcat 实证的非致命
        // 异常）。入口守卫一次性覆盖本方法全部 UI 写分支（标题/简介/UP/在线
        // 人数 + Glide 封面加载 + 预览层显隐 + 播放钮聚焦），销毁后直接返回。
        if (isFinishing() || isDestroyed()) {
            return;
        }
        hideState();
        previewShowing = true;
        if (topBar != null) {
            topBar.setVisibility(View.GONE);
        }
        if (bottomBar != null) {
            bottomBar.setVisibility(View.GONE);
        }
        if (tvPreviewTitle != null) {
            tvPreviewTitle.setText(data.title);
        }
        if (tvPreviewDesc != null) {
            if (!TextUtils.isEmpty(data.desc)) {
                tvPreviewDesc.setText(data.desc);
                tvPreviewDesc.setVisibility(View.VISIBLE);
            } else {
                tvPreviewDesc.setVisibility(View.GONE);
            }
        }
        // gaps4-p1 G-18：UP 行（view 接口 owner.name；无数据按官方空态隐藏）。
        if (tvPreviewUp != null) {
            String up = data.owner == null ? "" : data.owner.name;
            if (!TextUtils.isEmpty(up)) {
                tvPreviewUp.setText(getString(R.string.player_preview_up_fmt, up));
                tvPreviewUp.setVisibility(View.VISIBLE);
            } else {
                tvPreviewUp.setVisibility(View.GONE);
            }
        }
        // gaps4-p1 G-18：在线人数行——VOD 预览无数据源按官方空态隐藏；
        // 直播由 updateLiveOnline 在在线人数到达后补显（官方 off_detail1「300+人正在看」）。
        if (tvPreviewOnline != null) {
            tvPreviewOnline.setVisibility(View.GONE);
        }
        // 封面统一入口（P3-2 同口径）：normalizeCoverUrl 归一 + loadCover（透明占位
        // 露 ImageView 自身 cover_placeholder 底 + 圆角 + 失败 1.2s 重试）。仅改显示
        // 加载：data.pic 原值不改写（其它消费方仍用原 URL）。
        if (previewCover != null) {
            int radius = previewCover.getResources().getDimensionPixelSize(
                    R.dimen.cover_radius);
            PgcAdapter.loadCover(previewCover, previewCover,
                    PgcAdapter.normalizeCoverUrl(data.pic), radius);
        }
        if (previewOverlay != null) {
            previewOverlay.setVisibility(View.VISIBLE);
        }
        updateTopInfo(data);
        if (btnPreviewPlay != null) {
            btnPreviewPlay.requestFocus();
        }
        android.util.Log.i(TAG, "preview shown: cid=" + currentCid);
    }

    /** 预览页进入播放：隐藏预览 → 显示控制区 → 拉播放地址起播（含弹幕段）。 */
    private void enterPlayback() {
        // 错误重试/预览起播是新取流意图：线路切换保进度意图作废。
        invalidateRestoreIntents();
        // fix-pause-hud P2-2：不再无条件复位 userPaused——本方法有两个入口：
        // ① 预览页播放（OK 键 / PREVIEW_PLAY）=显式起播意图，复位已移至各调用点；
        // ② 错误态「重试」按钮（previewData != null 时）=重取意图而非起播意图：
        // 用户暂停态下网络失败按重试，必须保持暂停、不自动起播。
        // （previewData == null 的重试分支走 startPlaybackFlow：view 重拉成功后
        // 重新展示封面预览页。）
        if (previewData == null) {
            startPlaybackFlow();
            return;
        }
        // fix-4003：本方法是「新播放意图」入口——错误态「重试」（UGC view 成功后
        // previewData 恒非空，走本分支而非 startPlaybackFlow）与预览页起播共用；
        // 统一复位自动降级预算与黑名单：不复位则重试继承旧会话耗尽的预算（再次
        // 失败直接错误页）与失败编码黑名单（设备运行时状态可能已恢复，给用户新
        // 机会，与 restartPlayback 同口径）。预览页起播时状态本为新值，复位幂等。
        resetDecoderFallbackState();
        previewShowing = false;
        if (previewOverlay != null) {
            previewOverlay.setVisibility(View.GONE);
        }
        // impl-live-info-block：预览页 VOD 专属（直播直进播放，previewData 恒 null、
        // 本方法直播不可达）；顶栏恢复仍加 !isLive 门控，使「topBar 置显全触点
        // isLive 门控」不变式成立（防御性，直播零行为差异）。
        if (topBar != null && !isLive) {
            topBar.setVisibility(View.VISIBLE);
        }
        if (bottomBar != null) {
            bottomBar.setVisibility(View.VISIBLE);
        }
        clearActivityFocus();
        showOverlay();
        scheduleOverlayHide();
        fetching = true;
        showLoading(getString(R.string.player_loading));
        requestPlaybackUrl(currentCid);
        scheduleDanmakuLoad(currentCid);
        android.util.Log.i(TAG, "enter playback: cid=" + currentCid);
    }

    // ---------------------------------------------------------------- 顶栏信息行 / 线路 / 杂项

    /** 顶栏信息行（官方 sub_title：全N集 | N.N分 | N人正在看）：VOD 显集数、直播显在线人数。 */
    private void updateTopInfo(Models.ViewData data) {
        boolean showEpisode = data != null && data.pages != null && data.pages.size() > 1;
        if (tvPlayerEpisode != null) {
            if (showEpisode) {
                tvPlayerEpisode.setText(getString(
                        R.string.player_info_episode_all, data.pages.size()));
                tvPlayerEpisode.setVisibility(View.VISIBLE);
            } else {
                tvPlayerEpisode.setVisibility(View.GONE);
            }
        }
        // UGC 无区评数据：评分段显官方空态（隐藏；PGC 由 updateTopInfoPgc 填充）
        if (tvPlayerScore != null) {
            tvPlayerScore.setVisibility(View.GONE);
        }
        // UGC 副标段：UP 名（官方 sub_title 同族灰白字；无数据显空态=隐藏）
        if (tvPlayerUp != null) {
            String upName = data != null && data.owner != null ? data.owner.name : null;
            if (upName != null && !upName.trim().isEmpty()) {
                tvPlayerUp.setText(upName);
                tvPlayerUp.setVisibility(View.VISIBLE);
            } else {
                tvPlayerUp.setVisibility(View.GONE);
            }
        }
        updateSubTitleVisibility();
    }

    /**
     * 顶栏信息行 PGC 数据（官方 sub_title：全84集 | 9.9分 | 分隔 | 300+人正在看）。
     * 集数仅 &gt;1 显示（单部电影不显「全1集」）；评分 &gt;0 显示；
     * 在线人数仅直播有数据源（updateLiveOnline），VOD 显官方空态（隐藏）。
     */
    private void updateTopInfoPgc(int episodeCount, double score) {
        if (tvPlayerEpisode != null && episodeCount > 1) {
            tvPlayerEpisode.setText(getString(
                    R.string.player_info_episode_all, episodeCount));
            tvPlayerEpisode.setVisibility(View.VISIBLE);
        }
        if (tvPlayerScore != null && score > 0) {
            tvPlayerScore.setText(getString(R.string.player_info_score,
                    String.format(Locale.US, "%.1f", score)));
            tvPlayerScore.setVisibility(View.VISIBLE);
        }
        // fix-aid-and-uploader 缺陷2：PGC 顶栏无 UP 主行（官方 sub_title：集数 | 评分 |
        // 在线人数，无 UP 名）——即使存在旧 UGC UP 名残留路径（如未经 onNewIntent 复位
        // 的切换），也在此确保隐藏：PGC 顶栏只展示季/剧集相关信息。
        if (tvPlayerUp != null) {
            tvPlayerUp.setText("");
            tvPlayerUp.setVisibility(View.GONE);
        }
        updateSubTitleVisibility();
    }

    /**
     * 直播在线人数（官方「300+人正在看」）。
     * impl-live-info-block：直播形态 top_bar 整条 GONE（官方直播无顶栏），在线/人气
     * 改投左下信息块 tvLiveHot（官方 tvLiveHot 数据源同为房间信息 LiveRoomClientReceiver
     * / 周期刷新 TopPeopleSumReceiver，REPORT §1.2）；tv_player_online 不再写入
     * （VOD 专用，数据源 scheduleVodOnlineFetch 独立路径）。官方 tvLiveHot 文案为服务端
     * 预格式化（LiveExt.getPopularityText → LiveExt.popularity_text，smali
     * a.smali:1505-1521/1642-1660）；数据源=入口卡片 live_ext 透传
     * （EXTRA_LIVE_POPULARITY_TEXT，Room/get_info 无此字段）非空时优先使用服务端
     * 预格式化文案，空/空白/缺省时回退 formatOnlineCount + 「人气」本地模板
     * （player_live_info_hot）。原
     * updateSubTitleVisibility() 调用随顶栏 GONE 移除（本方法仅直播调用，
     * playerSubTitle 位于恒 GONE 的 top_bar 内）。
     */
    private void updateLiveOnline(long online, String serverPopularityText) {
        if (tvLiveHot != null) {
            String fallback = getString(R.string.player_live_info_hot,
                    formatOnlineCount(online));
            String text = resolveLivePopularityText(serverPopularityText, fallback);
            tvLiveHot.setText(text);
            // 911「在线人数显示」：关闭时文本仍更新、人气行保持隐藏
            tvLiveHot.setVisibility(
                    !TextUtils.isEmpty(text) && Prefs.getOnlineDisplay()
                            ? View.VISIBLE : View.GONE);
        }
        syncLiveInfoSubRow();
        // gaps4-p1 G-18：预览态下在线人数到达时补显预览页「N人正在看」行。
        // （预览页 VOD 专属、直播直进播放不经预览；既有分支原样保留，零行为变化）
        if (tvPreviewOnline != null && previewShowing) {
            tvPreviewOnline.setText(getString(R.string.player_info_online,
                    formatOnlineCount(online)));
            tvPreviewOnline.setVisibility(View.VISIBLE);
        }
    }

    /**
     * impl-live-chat-title：右侧聊天列标题（官方 layout_live_decoration_widget 的
     * liveChatTitle；文案服务端字段 LiveExt.chat_title → getChatTitle()，smali
     * a.smali:1537-1553）。数据源=入口卡片 live_ext 透传
     * （EXTRA_LIVE_CHAT_TITLE，Room/get_info 无此字段）非空时优先服务端文案，
     * 空/空白/缺省回退 @string/player_live_chat_title「聊天」。
     */
    private void applyLiveChatTitle(String serverChatTitle) {
        if (liveChatTitle == null) {
            return;
        }
        liveChatTitle.setText(resolveLiveChatTitle(serverChatTitle,
                getString(R.string.player_live_chat_title)));
    }

    /**
     * 纯函数（JVM 单测）：服务端 chat_title 非空优先（trim 后返回），空/空白/缺省
     * 回退本地保底文案。
     */
    static String resolveLiveChatTitle(String serverChatTitle, String fallback) {
        if (serverChatTitle != null) {
            String trimmed = serverChatTitle.trim();
            if (!trimmed.isEmpty()) {
                return trimmed;
            }
        }
        return fallback == null ? "" : fallback;
    }

    /**
     * 纯函数（JVM 单测）：人气文案服务端 popularity_text 非空优先（trim 后返回），
     * 空/空白/缺省回退本地 formatOnlineCount + 「人气」模板。
     */
    static String resolveLivePopularityText(String serverPopularityText, String fallback) {
        if (serverPopularityText != null) {
            String trimmed = serverPopularityText.trim();
            if (!trimmed.isEmpty()) {
                return trimmed;
            }
        }
        return fallback == null ? "" : fallback;
    }

    // ---------------------------------------------------------------- P2-6 VOD 在线人数

    /**
     * P2-6 VOD 在线人数（官方 sub_title「N人正在看」数据源）：
     * GET /x/player/online/total?bvid&cid，data.total 为格式化字符串（"9.4万+"/"239"）。
     * cid 粒度去重（restartPlayback/切清晰度复用同一 cid 不重拉）；
     * 失败按官方空态优雅隐藏（不提示、不打扰播放）。
     */
    private void scheduleVodOnlineFetch() {
        if (isLive || epId > 0) {
            return; // PGC/直播无 bvid+cid 在线数据源（接口以 bvid+cid 为键）
        }
        if (TextUtils.isEmpty(bvid) || currentCid <= 0) {
            return;
        }
        if (vodOnlineFetchedCid == currentCid) {
            return; // 同 cid 已拉取
        }
        vodOnlineFetchedCid = currentCid;
        final String fetchBvid = bvid;
        final long fetchCid = currentCid;
        BiliClient.fetchOnlineTotal(fetchBvid, fetchCid, new BiliClient.Callback<String>() {
            @Override
            public void onSuccess(final String total) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        // 内容已切换（bvid/cid 变化）则丢弃过期结果
                        if (fetchBvid.equals(bvid) && fetchCid == currentCid) {
                            applyVodOnline(total);
                        }
                    }
                });
            }

            @Override
            public void onError(String reason) {
                // 优雅隐藏：保持该行隐藏（官方空态），不提示
            }
        });
    }

    /** 顶栏信息行显示在线人数（复用 player_info_online「%1$s人正在看」格式）。 */
    private void applyVodOnline(String total) {
        if (tvPlayerOnline == null || TextUtils.isEmpty(total)) {
            return;
        }
        tvPlayerOnline.setText(getString(R.string.player_info_online, total));
        // 911「在线人数显示」：关闭时数据仍写入文本、行保持隐藏
        tvPlayerOnline.setVisibility(
                Prefs.getOnlineDisplay() ? View.VISIBLE : View.GONE);
        updateSubTitleVisibility();
    }

    private void updateSubTitleVisibility() {
        if (playerSubTitle == null) {
            return;
        }
        boolean ep = tvPlayerEpisode != null && tvPlayerEpisode.getVisibility() == View.VISIBLE;
        boolean score = tvPlayerScore != null
                && tvPlayerScore.getVisibility() == View.VISIBLE;
        boolean on = tvPlayerOnline != null && tvPlayerOnline.getVisibility() == View.VISIBLE;
        boolean up = tvPlayerUp != null
                && tvPlayerUp.getVisibility() == View.VISIBLE;
        playerSubTitle.setVisibility(ep || score || on || up
                ? View.VISIBLE : View.GONE);
        if (vInfoDivider != null) {
            // 官方分隔线位于「集数|评分」组与「在线人数」之间：左组任一可见且在线可见才显示
            vInfoDivider.setVisibility((ep || score) && on
                    ? View.VISIBLE : View.GONE);
        }
    }

    /** 在线人数格式化（官方「300+人正在看」）：≥1万→X万+；≥100→百位+；否则精确值。 */
    private static String formatOnlineCount(long n) {
        if (n >= 10000) {
            String s = String.format(Locale.US, "%.1f", n / 10000.0);
            if (s.endsWith(".0")) {
                s = s.substring(0, s.length() - 2);
            }
            return s + "万+";
        }
        if (n >= 100) {
            return (n / 100 * 100) + "+";
        }
        return String.valueOf(n);
    }

    /** 当前 cid 在 pages 中的下标（选集定位）。 */
    private static int indexOfCurrentPage(Models.ViewData data) {
        if (data == null || data.pages == null || data.pages.isEmpty()) {
            return -1;
        }
        for (int i = 0; i < data.pages.size(); i++) {
            if (data.pages.get(i).cid == data.cid) {
                return i;
            }
        }
        return 0;
    }

    /**
     * fix-resume-multi-p（D1）：指定 cid 在 pages 中的下标（-1=不含/参数无效）。
     * 历史卡入口分 P 定位用：view.data.cid 是 P1 的 cid，待定目标 cid 须在 pages
     * 中自行定位（与 {@link #indexOfCurrentPage} 同扫描口径，另防元素 null）。
     */
    private static int indexOfCidInPages(Models.ViewData data, long cid) {
        if (data == null || data.pages == null || cid <= 0) {
            return -1;
        }
        for (int i = 0; i < data.pages.size(); i++) {
            Models.Page page = data.pages.get(i);
            if (page != null && page.cid == cid) {
                return i;
            }
        }
        return -1;
    }

    /**
     * 重取播放地址并继续播放（清晰度/线路变更、切集后；不走预览页）。
     *
     * <p>fix-pause-hud P2-1：暂停意图（userPaused）跨重取保留——切清晰度/切线路/
     * 切集不是显式起播意图：暂停态（userPaused=true）下切档/切线路必须保持暂停
     * （prepareSource/prepareDash 消费标志置 playWhenReady=false，落地仍是暂停首帧）；
     * 正常播放中（userPaused=false）切档/切线路标志恒 false，照旧自动续播。
     * 显式起播仅由 togglePlayPause 播放分支复位。</p>
     */
    private void restartPlayback() {
        // 线路切换意图只允许 handleLineChanged 的 arm 后的这次 restart 消费；
        // 非线路 restart 先作废线路意图，再按调用来源决定是否 arm 重 prepare
        // 保位：切集（换内容，restartSuppressRestoreArm）与直播不 arm；同 cid
        // 手动切档重启 arm 当前位置（prepare 消费一次），不与线路 arm 重叠。
        boolean fromLineSwitch = lineSwitchRestartPending;
        lineSwitchRestartPending = false;
        boolean suppressRestoreArm = restartSuppressRestoreArm;
        restartSuppressRestoreArm = false;
        if (!fromLineSwitch) {
            invalidateRestoreIntents();
        } else {
            // 线路分支保留线路意图，但作废可能残留的重 prepare 意图与 READY
            // 暂存（与 handleLineChanged arm 时互斥第二道收口，确保最多一个
            // 位置意图生效，不破坏线路保位）。
            pendingReprepareRestore.invalidate();
            pendingRestoreSeekMs = -1L;
            pendingRestoreCid = -1L;
        }
        // impl-4k-stutter-hint：重新选档/切集=新的提示资格（「同一视频只提示一次，
        // 换内容或重新选档后可再次提示」）；同步复位统计窗口，避免旧窗口数据
        // 在重取期间被 tick 误评估
        stutterHintShown = false;
        resetStutterStats();
        // fix-4003：切档/切集/切线路/错误态重试=新的播放意图——复位自动降级预算
        // 与运行时不稳定编码黑名单（设备运行时状态可能已恢复，给用户新机会）。
        resetDecoderFallbackState();
        if (isLive) {
            // fix-stall-respect-pause：直播重取（切清晰度/EOF 自愈重取等）保持既有
            // 语义——复位暂停意图后起播（直播零行为差异）。
            userPaused = false;
            startLiveFlow();
            return;
        }
        if (epId > 0) {
            if (!fromLineSwitch && !suppressRestoreArm) {
                armReprepareRestore(); // 手动切档：同集保位（线路切换走线路意图）
            }
            startPgcFlow();
            return;
        }
        if (TextUtils.isEmpty(bvid)) {
            // 未发起取流：意图无 prepare 可消费，作废防残留。
            invalidateRestoreIntents();
            return;
        }
        if (!fromLineSwitch && !suppressRestoreArm) {
            armReprepareRestore(); // 手动切档：同 cid 保位
        }
        stallRetries = 0;
        fetching = true;
        showLoading(getString(R.string.player_loading));
        requestPlaybackUrl(currentCid);
        scheduleDanmakuLoad(currentCid);
    }

    /** 官方画布 px → 实际 px（density 强制 240，dp=px/1.5 渲染 1:1）。 */
    private int canvasPx(float designPx) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, designPx / 1.5f,
                getResources().getDisplayMetrics()));
    }

    /** 清除 Activity 当前焦点（隐藏菜单/进入播放后，确保 OK 不被焦点条目截获）。 */
    private void clearActivityFocus() {
        View f = getCurrentFocus();
        if (f != null) {
            f.clearFocus();
        }
    }

    /**
     * 关闭评论面板并把焦点交回打开它的来源项（fix-modal-focus-returns；同
     * closeShareDialog 结构）：打开时控制条已被 hideMenu() 收起
     * 并清焦，关闭时先 showMenu() 重新显示控制条，再把焦点交回打开时记录的来源菜单项
     * ；来源不可用（布局变化/已隐藏）时兜底菜单行1首项 btnMenuDanmaku（fix-menu-default-
     * seekbar 后 showMenu 默认焦点已改进度条/直播兜底首个可见项，本兜底项不变）。
     * 非菜单打开（无记录）时只收面板、清焦点，不强弹控制条。
     */
    private void closeCommentPanel() {
        if (commentPanel == null || !commentPanel.isOpen()) {
            return;
        }
        boolean fromMenu = commentOpenedFromMenu;
        View source = commentReturnFocus;
        commentPanel.close();
        commentOpenedFromMenu = false;
        commentReturnFocus = null;
        if (!fromMenu) {
            clearActivityFocus(); // 非菜单打开：只收面板，确保无残留焦点持有者
            android.util.Log.i(TAG, "comment panel close: not from menu");
            return;
        }
        clearActivityFocus();
        showMenu();
        if (source != null && source.isShown()) {
            source.requestFocus(); // 焦点回打开它的来源项
        } else if (btnMenuDanmaku != null && btnMenuDanmaku.isShown()) {
            btnMenuDanmaku.requestFocus(); // 兜底：菜单行1首项（isShown 校验，不抢 GONE 项）
        }
        android.util.Log.i(TAG, "comment panel close: focus returned to source");
    }

    /** 清晰度循环切换：360→480→720→1080→1080P+→4K→360；切换后重取播放地址（不走预览页）。 */
    /**
     * P1-3 清晰度选择面板（官方 PlayerMenuSecondView 二级面板形态）：
     * 替换旧「循环切换」——面板列出 360P~4K，当前项 ✓ 高亮，≥1080P 带大会员角标。
     */
    private void openQualityPanel() {
        if (isLive) {
            showHint(getString(R.string.player_quality_live));
            return; // 直播流无清晰度选择（官方同语义）
        }
        // 面板 ✓ 按实际生效档定位（audit-quality-silent 方案 A）：源封顶钳回后
        // 不再停留在请求档；起播前（无回调落地）回退请求偏好（displayQuality 内部）。
        final int cur = displayQuality();
        // 源能力过滤（官方 setting_4k_dec 口径）：仅展示当前源支持的档；accept 未知退回全 6 档。
        int[] qns = qualityListFor(sourceAcceptQuality, cur);
        android.util.Log.i(TAG, "quality panel: accept=" + sourceAcceptQuality
                + " cur=" + cur + " qns=" + Arrays.toString(qns));
        List<OptionItem> options = new ArrayList<OptionItem>();
        for (final int qn : qns) {
            options.add(new OptionItem(
                    Prefs.qualityLabelDesc(qn),
                    qn >= Prefs.QN_VIP_MIN,
                    qn == cur,
                    new Runnable() {
                        @Override
                        public void run() {
                            applyQualityOption(qn);
                        }
                    }));
        }
        openOptionPanel(getString(R.string.player_fix_option_quality_title), options);
    }

    /**
     * 清晰度面板确认。大会员专享档（≥1080P）非会员选中：官方面板 VIP 项语义——
     * 提示但不应用（避免旧 effectiveQuality 钳位+Toast 的被动体验）。
     */
    private void applyQualityOption(int qn) {
        // 切清晰度是新的取流意图：线路切换保进度意图作废（restartPlayback 亦失效）。
        invalidateRestoreIntents();
        closeOptionPanel();
        if (qn >= Prefs.QN_VIP_MIN && !AuthSession.isVip()) {
            showCenterHint(getString(R.string.player_fix_quality_vip_required));
            return;
        }
        // 未变化判定按实际生效档而非 Prefs 请求偏好（audit-quality-silent 方案 A）：
        // 源封顶钳回后 Prefs 仍是请求档（偏好保留、不回写），若仍按 Prefs 判等，
        // 用户对同一请求档的再次选择会被吞成 no-op（死按键）——按 displayQuality()
        // 判等保证「当前实际 720P、再点 1080P」仍能重新请求并得到钳回提示。
        if (qn == displayQuality()) {
            return; // 未变化：不重启播放
        }
        // 切档=新的待定请求：旧实际生效档清零，切换窗口期底栏/面板 ✓ 显示请求档
        // （与旧行为一致），回调落地后统一按实际生效档。
        actualQualityQn = 0;
        Prefs.setQuality(qn);
        updateMenuQualityLabel();
        // audit-quality-silent 方案 A：中性化选中提示——旧「清晰度：1080P」是肯定式
        // 口径，源封顶钳回时变成「先肯定后静默否定」的误导；是否实际生效由回调处
        // 的钳回提示（qualitySourceCappedHint）负责，此处只报告「正在切换」。
        // 注：strings_player.xml 不在本批写范围，文案以字面量承载
        // （旧 player_quality_changed 资源弃用）。
        showHint("正在切换清晰度…");
        android.util.Log.i(TAG, "quality selected: " + qn);
        if (!previewShowing && currentCid > 0) {
            restartPlayback();
        }
    }

    // ---------------------------------------------------------------- P1-3 选项面板机制

    /** 面板选项条目：标签 + 大会员角标 + 选中指示 + 确认动作。 */
    private static final class OptionItem {
        final String label;
        final boolean vip;
        final boolean selected;
        final Runnable action;

        OptionItem(String label, boolean vip, boolean selected, Runnable action) {
            this.label = label;
            this.vip = vip;
            this.selected = selected;
            this.action = action;
        }
    }

    /** 打开选项面板（清晰度/倍速共用）。菜单打开时先收菜单（焦点移交面板）。 */
    private void openOptionPanel(String title, List<OptionItem> options) {
        if (optionPanelOverlay == null || optionPanelList == null
                || options == null || options.isEmpty()) {
            return;
        }
        optionPanelOpenedFromMenu = menuVisible;
        // verify-round20 缺陷2：记录打开面板的来源按钮——点击时持焦的菜单行条目（清晰度/
        // 倍速在行2；也可能为图标行同名项，此时底栏可见、isShown 成立）。必须在 hideMenu()
        // 清焦点之前取。非菜单打开不记录 → 关面板兜底既有行为（清焦点、不恢复）。
        View sourceAtOpen = menuVisible ? getCurrentFocus() : null;
        optionPanelReturnFocus = sourceAtOpen != null && sourceAtOpen.isShown()
                ? sourceAtOpen : null;
        if (menuVisible) {
            hideMenu();
        }
        optionPanelOpen = true;
        if (tvOptionPanelTitle != null) {
            tvOptionPanelTitle.setText(title);
        }
        optionPanelList.removeAllViews();
        int selectedIndex = -1;
        for (int i = 0; i < options.size(); i++) {
            OptionItem o = options.get(i);
            if (o.selected) {
                selectedIndex = i;
            }
            optionPanelList.addView(buildOptionRow(o), new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        optionPanelOverlay.setVisibility(View.VISIBLE);
        optionPanelOverlay.bringToFront();
        // 焦点落在当前选中项（官方二级面板默认焦点=当前值）
        View target = selectedIndex >= 0 && selectedIndex < optionPanelList.getChildCount()
                ? optionPanelList.getChildAt(selectedIndex)
                : optionPanelList.getChildAt(0);
        if (target != null) {
            // fix-qpanel-touch-focus：失败安全三件套（placeMenuDefaultFocus 同套）——
            // ① 残留隐藏持有者（!isShown）先清焦，避免阻挡新目标；② 校验 requestFocus
            // 返回值；③ 失败清焦后重试一次。touch 路径开焦失败的根因是行未设
            // focusableInTouchMode（buildOptionRow 修复），此处三件套防御瞬时焦点冲突。
            View focused = getCurrentFocus();
            if (focused != null && focused != target && !focused.isShown()) {
                focused.clearFocus();
            }
            if (!target.requestFocus()) {
                clearActivityFocus();
                target.requestFocus();
            }
        }
        android.util.Log.i(TAG, "option panel open: " + title + ", selected=" + selectedIndex);
    }

    /**
     * 关闭选项面板；从菜单打开时返回菜单（官方二级面板 BACK 语义）。
     * verify-round20 缺陷2：BACK/MENU 关面板后焦点交还打开面板的来源按钮
     * （{optionPanelReturnFocus}，见 openOptionPanel 记录）；未记录或来源不可用时
     * 兜底 showMenu 默认焦点（既有行为）。
     */
    private void closeOptionPanel() {
        if (!optionPanelOpen) {
            return;
        }
        optionPanelOpen = false;
        if (optionPanelOverlay != null) {
            optionPanelOverlay.setVisibility(View.GONE);
        }
        if (optionPanelList != null) {
            optionPanelList.removeAllViews();
        }
        clearActivityFocus();
        if (optionPanelOpenedFromMenu) {
            optionPanelOpenedFromMenu = false;
            showMenu();
            // 跨行回退：showMenu 默认焦点在进度条（fix-menu-default-seekbar），而清晰度/
            // 倍速是行2 播控项——直接持
            // 来源引用 requestFocus（焦点链/nextFocus 跨行不可靠）。来源不可用（布局
            // 变化/已隐藏）时焦点停留在 showMenu 默认项（进度条），与统一唤条行为一致。
            if (optionPanelReturnFocus != null && optionPanelReturnFocus.isShown()) {
                optionPanelReturnFocus.requestFocus();
            }
        }
        optionPanelReturnFocus = null;
    }

    // ---------------------------------------------------------------- TRI-33 直播「更多」(46) 子面板

    /**
     * 打开直播专用「更多」子面板（官方 type=46，common_live button 组序
     * 901 弹幕开关 / 903 问题反馈）。证据核实（decoded）：
     * <ul>
     *   <li>{@code menu_v2_default.json}：common_live group[2] 46 → button
     *       {@code [{901 弹幕开关}, {903 问题反馈}]}；common_live_v2 首组 46
     *       在 51 之后、无 JSON button 子组，子项构成以 common_live 显式
     *       声明为准（同为 type=46「更多」类入口，MoreMenuData.m() 硬编码
     *       {@code getSubMenu(page, "9")} 亦不覆盖 v2 46，不据此臆造）。</li>
     *   <li>901：{@code MoreMenuData$b.T()} → {@code Y()} 仅翻转弹幕可见性
     *       （isDanmakuVisible 取反 → show/hideDanmaku），无网络；本实现复用
     *       {@link #toggleDanmaku()}——与 35 弹幕按钮同一 {@code danmakuEnabled}
     *       状态与 {@code player_hint_danmaku_on/off} toast，切换后
     *       {@link #updateMenuDanmakuLabel()} 同步 35 图标/标签。官方 T() 尾部
     *       901 属开关型列表不调 {@code l()}（不关面板），故切换后面板保持
     *       打开并原地刷新行值。</li>
     *   <li>903：{@code MoreMenuData$b.V()} 经 BLRouter 跳官方内嵌
     *       {@code /faq}（requestCode 0x3040）后暂停播放（{@code M(0,?,1)}）；
     *       本 app 已有 {@link HelpFeedbackActivity}，落地为收口面板 →
     *       {@link #openHelpFeedback()}（暂停后 startActivityForResult，
     *       REQ_FEEDBACK=0x3040 同源），返回不自动续播。</li>
     * </ul>
     * 与 VOD/PGC type=9「更多」（PlayerSettingsPanel 二级面板 906/902/903/908/911）
     * 独立：本面板只含直播 901/903，不带入 VOD 专属子项；入口仅直播可见
     * （liveMoreEntryVisible），VOD/PGC 打开守卫 {@link #canOpenLiveMore}
     * 直接拒绝。打开先收菜单、记录来源「更多」按钮；BACK/MENU 关闭并回焦
     * 来源（closeLiveMorePanel）；切内容/直播结束/onDestroy 由
     * closeLiveMorePanelSilently() 收口，不泄漏 liveMorePanelOpen。
     */
    private void openLiveMorePanel() {
        if (!canOpenLiveMore(isLive, liveMorePanelOverlay != null
                && liveMorePanelList != null)) {
            return;
        }
        if (liveMorePanelOpen) {
            return;
        }
        liveMoreSelectedRow = 0;
        liveMoreReturnFocus = menuVisible && getCurrentFocus() != null
                && getCurrentFocus().isShown() ? getCurrentFocus() : btnMenuMore;
        if (menuVisible) {
            hideMenu();
        }
        liveMorePanelOpen = true;
        if (tvLiveMorePanelTitle != null) {
            tvLiveMorePanelTitle.setText(R.string.player_menu_more);
        }
        liveMorePanelList.removeAllViews();
        // 官方 common_live 46 组序：901 弹幕开关 → 903 问题反馈（两行各
        // WRAP_CONTENT，overlay wrap_content 高度随行数自动增高，无固定行数假设）。
        liveMorePanelList.addView(buildLiveMoreDanmakuRow(),
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
        liveMorePanelList.addView(buildLiveMoreFeedbackRow(),
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
        liveMorePanelOverlay.setVisibility(View.VISIBLE);
        liveMorePanelOverlay.bringToFront();
        // 首项（唯一项）默认焦点：失败安全三件套（同 openOptionPanel 口径）
        View first = liveMorePanelList.getChildAt(0);
        if (first != null) {
            View focused = getCurrentFocus();
            if (focused != null && focused != first && !focused.isShown()) {
                focused.clearFocus();
            }
            if (!first.requestFocus()) {
                clearActivityFocus();
                first.requestFocus();
            }
        }
        android.util.Log.i(TAG, "live more panel open (46/901,903)");
    }

    /** 901 行：标签 + 开启/关闭值（与 35 标签同源）；OK/←→ 切换弹幕开关。 */
    private View buildLiveMoreDanmakuRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setFocusable(true);
        row.setFocusableInTouchMode(true);
        row.setBackgroundResource(R.drawable.player_bg_menu_key);
        int padH = canvasPx(12f);
        int padV = canvasPx(7f);
        row.setPadding(padH, padV, padH, padV);
        // 单行焦点闭环：四向均指向自身（UP/DOWN/←→ 由 onKeyDown 分支处理）
        row.setId(View.generateViewId());
        row.setNextFocusUpId(row.getId());
        row.setNextFocusDownId(row.getId());
        row.setNextFocusLeftId(row.getId());
        row.setNextFocusRightId(row.getId());

        TextView label = new TextView(this);
        label.setText(R.string.player_live_more_danmaku_switch);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        label.setTextColor(0xFFFFFFFF);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        llp.setMargins(canvasPx(8f), 0, canvasPx(8f), 0);
        row.addView(label, llp);

        liveMoreDanmakuValue = new TextView(this);
        refreshLiveMoreDanmakuValue();
        liveMoreDanmakuValue.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        liveMoreDanmakuValue.setTextColor(0xE6FFFFFF);
        row.addView(liveMoreDanmakuValue, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleLiveMoreDanmaku();
            }
        });
        return row;
    }

    /** 901 切换：与 35 同一 toggleDanmaku()（状态 + toast + 35 标签同步），再刷行值。 */
    private void toggleLiveMoreDanmaku() {
        toggleDanmaku();
        refreshLiveMoreDanmakuValue();
    }

    /** 901 行值刷新（开面板/切换后调用；面板关闭时 liveMoreDanmakuValue 为 null 守卫）。 */
    private void refreshLiveMoreDanmakuValue() {
        if (liveMoreDanmakuValue != null) {
            liveMoreDanmakuValue.setText(liveMoreDanmakuValueRes(danmakuEnabled));
        }
    }

    /** 903 行：标签 + 点击开反馈页；DPAD 导航由 onKeyDown liveMore 分支按
     *  liveMoreSelectedRow 分流（行焦点高亮走 player_bg_menu_key state_focused）。 */
    private View buildLiveMoreFeedbackRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setFocusable(true);
        row.setFocusableInTouchMode(true);
        row.setBackgroundResource(R.drawable.player_bg_menu_key);
        int padH = canvasPx(12f);
        int padV = canvasPx(7f);
        row.setPadding(padH, padV, padH, padV);
        // 焦点邻接自指向（DPAD 上下由 onKeyDown 分支 + focusLiveMoreRow 驱动）
        row.setId(View.generateViewId());
        row.setNextFocusUpId(row.getId());
        row.setNextFocusDownId(row.getId());
        TextView label = new TextView(this);
        label.setText(R.string.player_live_more_feedback);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        label.setTextColor(0xFFFFFFFF);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        llp.setMargins(canvasPx(8f), 0, canvasPx(8f), 0);
        row.addView(label, llp);
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // reviewer-39 #3：触摸直达反馈启动口，不经按选中行分流的
                // 确认方法（selectedRow 默认 0 时会误切弹幕）。
                launchFeedbackFromLiveMore();
            }
        });
        return row;
    }

    /** 选中行激活：903 → 收口面板后暂停开反馈页；901 → 切换弹幕开关。 */
    private void handleLiveMoreConfirm() {
        if (liveMoreRowIsFeedback(liveMoreRowIdAt(liveMoreSelectedRow))) {
            launchFeedbackFromLiveMore();
            return;
        }
        toggleLiveMoreDanmaku();
    }

    /**
     * 直播「更多」903 唯一启动口（键盘分流与触摸行共用）：先捕获
     * liveMoreReturnFocus 再静默收口（收口会置空回焦目标），标记直播来源
     * 后开反馈页。触摸行直达本方法，不依赖 liveMoreSelectedRow，避免
     * 默认选中 0（901）时点 903 行误切弹幕。
     */
    private void launchFeedbackFromLiveMore() {
        feedbackLaunchReturnFocus = liveMoreReturnFocus;
        feedbackLaunchFromSettings = false;
        closeLiveMorePanelSilently();
        openHelpFeedback();
    }

    /** 把焦点交给当前选中行（UP/DOWN 后调用；行缺失/越界时不操作）。 */
    private void focusLiveMoreRow() {
        if (liveMorePanelList == null) {
            return;
        }
        View child = liveMorePanelList.getChildAt(liveMoreSelectedRow);
        if (child != null) {
            child.requestFocus();
        }
    }

    /**
     * 903 外部跳转前暂停：播放中/待播时 pause() 并置 userPaused——返回后
     * 停滞自愈（prepareSource/prepareDash）不得自动续播覆盖本次外部中断，
     * 须用户按 OK 恢复（与 onPause/onStop 退后台不自动续播同口径；onPause
     * 随后仍会再调 pauseForLifecycle，幂等）。已暂停时 no-op。
     */
    private void pauseForFeedback() {
        if (player == null) {
            return;
        }
        if (shouldPauseForExternal(player.isPlaying(), player.getPlayWhenReady())) {
            userPaused = true;
            player.pause();
            updatePlayStateIcon();
        }
    }

    /** 903 问题反馈：暂停播放后开 HelpFeedbackActivity（官方 /faq +
     *  随后暂停；requestCode 0x3040 同源，返回不重建播放器）。 */
    private void openHelpFeedback() {
        // 跳转前置位吞键/回焦标志：同一次 OK 的 UP 可能在 onPause 前派回
        // 本 Activity（见 dispatchKeyEvent 守卫注释），返回时由
        // onActivityResult(REQ_FEEDBACK)/onResume 消费 restoreFeedbackReturnFocus。
        feedbackLaunchPending = true;
        pauseForFeedback();
        try {
            startActivityForResult(
                    new Intent(this, HelpFeedbackActivity.class), REQ_FEEDBACK);
        } catch (android.content.ActivityNotFoundException
                | SecurityException | IllegalStateException e) {
            // 启动失败未进入 onPause/onResume：pending 必须复位，否则
            // dispatchKeyEvent/onKeyUp/isOkRoutedToActivity 永久吞 OK。
            // 先经 restoreFeedbackReturnFocus 按 pending 门恢复来源焦点
            // （消费后清标志），再显式兜底清标志防任何路径残留。
            // 播放态最小副作用：pauseForFeedback 的暂停/userPaused 保留、
            // 不自动续播，用户按 OK（现已解封）自行恢复。
            android.util.Log.e(TAG, "903 feedback launch failed", e);
            Toast.makeText(this, "打开反馈页失败，请稍后再试",
                    Toast.LENGTH_SHORT).show();
            restoreFeedbackReturnFocus();
            feedbackLaunchPending = false;
        }
    }

    /**
     * 903 返回焦点恢复（reviewer-39 #2）：按 closeLiveMorePanel 口径
     * 先 showMenu() 再回焦来源——直播来源回焦静默收口前捕获的「更多」按钮
     * （不可用则停留在 showMenu 默认焦点）；设置来源重开设置面板并回焦
     * 「更多」行（selectedRow=4，与二级面板 BACK 逐层返回同口径）。仅在
     * feedbackLaunchPending 时生效，首个消费者（onActivityResult 优先、
     * onResume 兜底）清标志后幂等。
     */
    private void restoreFeedbackReturnFocus() {
        if (!feedbackLaunchPending) {
            return;
        }
        feedbackLaunchPending = false;
        boolean fromSettings = feedbackLaunchFromSettings;
        View target = feedbackLaunchReturnFocus;
        feedbackLaunchFromSettings = false;
        feedbackLaunchReturnFocus = null;
        if (fromSettings && settingsPanel != null) {
            // 901 行值重开时亦须取运行时当前态（restoreAtMoreRow 内部 open()）。
            settingsPanel.setDanmakuVisible(danmakuEnabled);
            settingsPanel.restoreAtMoreRow();
            if (settingsPanel.isOpen()) {
                android.util.Log.i(TAG, "903 feedback return: settings panel restored at more row");
                return;
            }
        }
        showMenu();
        if (target != null && target.isShown()) {
            placeMenuDefaultFocus(target);
        }
        android.util.Log.i(TAG, "903 feedback return: menu shown, focus restored to source");
    }

    /**
     * 关闭直播「更多」子面板并回焦「更多」按钮（BACK/MENU/ESCAPE 语义）。
     * 来源不可用（已 GONE/布局变化）时兜底 showMenu 默认焦点。
     */
    private void closeLiveMorePanel() {
        if (!liveMorePanelOpen) {
            return;
        }
        View returnTarget = liveMoreReturnFocus;
        closeLiveMorePanelSilently();
        // 打开时 hideMenu() 已收起控制条：先 showMenu() 恢复菜单，再把焦点交回
        // 「更多」按钮（来源不可用时停留在 showMenu 默认焦点）。
        showMenu();
        if (returnTarget != null && returnTarget.isShown()) {
            returnTarget.requestFocus();
        }
    }

    /** 静默收口（切内容/直播结束/onDestroy/再打开前）：只隐藏 + 复位状态，不回焦。 */
    private void closeLiveMorePanelSilently() {
        if (!liveMorePanelOpen) {
            return;
        }
        liveMorePanelOpen = false;
        liveMoreSelectedRow = 0;
        liveMoreDanmakuValue = null;
        liveMoreReturnFocus = null;
        if (liveMorePanelOverlay != null) {
            liveMorePanelOverlay.setVisibility(View.GONE);
        }
        if (liveMorePanelList != null) {
            liveMorePanelList.removeAllViews();
        }
        clearActivityFocus();
    }

    /** 面板内 ↑↓←→ 焦点移动（行循环）。 */
    private void moveOptionFocus(int direction) {
        if (optionPanelList == null) {
            return;
        }
        int count = optionPanelList.getChildCount();
        if (count == 0) {
            return;
        }
        View focused = getCurrentFocus();
        int idx = -1;
        for (int i = 0; i < count; i++) {
            if (optionPanelList.getChildAt(i) == focused) {
                idx = i;
                break;
            }
        }
        int next = optionWrapIndex(idx, direction, count);
        View target = optionPanelList.getChildAt(next);
        if (target != null) {
            target.requestFocus();
        }
    }

    /**
     * fix-qpanel-touch-focus：面板行环绕索引纯函数（单测见 OptionPanelFocusWrapTest）。
     * 有锚点（idx>=0）按方向环形移动；无锚点（idx<0，焦点未落行——如 touch 路径开焦
     * 失败的历史缺陷态）DOWN 取首行、UP 取末行。count<=0 返回 -1（调用方守卫）。
     */
    static int optionWrapIndex(int idx, int direction, int count) {
        if (count <= 0) {
            return -1;
        }
        if (idx < 0) {
            return direction > 0 ? 0 : count - 1;
        }
        return (idx + direction + count) % count;
    }

    /** 已知清晰度档全集（低→高）：清晰度面板行全集，亦为源过滤白名单。 */
    private static final int[] KNOWN_QUALITIES = {
            Prefs.QN_360, Prefs.QN_480, Prefs.QN_720,
            Prefs.QN_1080, Prefs.QN_1080P, Prefs.QN_4K};

    /**
     * 按当前源 accept_quality 生成清晰度面板档位列表的纯函数（单测见
     * QualityListFilterTest）。官方口径（strings.xml setting_4k_dec）：
     * 「4K清晰度仅在当前视频支持该清晰度时展示」——推广为仅展示当前源支持的档位。
     * <ul>
     *   <li>accept 非空：仅保留 accept 中出现的已知档（低→高顺序）；未知值
     *       （如 116=1080P60，不在面板 6 档全集）忽略；currentQn 为已知档但不在
     *       accept 中时按低→高位置补入，避免面板无选中项。</li>
     *   <li>accept 空/null（源能力未知）：退回全 6 档。</li>
     * </ul>
     */
    static int[] qualityListFor(List<Integer> accept, int currentQn) {
        if (accept == null || accept.isEmpty()) {
            android.util.Log.i(TAG, "accept_quality unknown, fallback all");
            return KNOWN_QUALITIES.clone();
        }
        List<Integer> picked = new ArrayList<Integer>();
        for (int qn : KNOWN_QUALITIES) {
            if (accept.contains(qn)) {
                picked.add(qn); // KNOWN_QUALITIES 低→高有序，picked 天然保持原顺序
            }
        }
        boolean knownCurrent = false;
        for (int qn : KNOWN_QUALITIES) {
            if (qn == currentQn) {
                knownCurrent = true;
                break;
            }
        }
        if (knownCurrent && !picked.contains(currentQn)) {
            // 当前档不在源支持列表：按低→高位置补入，避免面板无选中项。
            // 语义注明：源不支持当前档时该档仍补入显示——已知取舍：宁多显当前档
            // 保住面板 ✓ 定位基准，也不让面板失去选中项（官方 setting_4k_dec 未定义此形态）。
            int at = picked.size();
            for (int i = 0; i < picked.size(); i++) {
                if (picked.get(i) > currentQn) {
                    at = i;
                    break;
                }
            }
            picked.add(at, currentQn);
        }
        if (picked.isEmpty()) {
            // 防御：accept 只含未知值（无任何已知档）视为未知，退回全集（面板不可为空）
            android.util.Log.i(TAG, "accept_quality has no known quality, fallback all");
            return KNOWN_QUALITIES.clone();
        }
        int[] out = new int[picked.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = picked.get(i);
        }
        return out;
    }

    // ---------------------------------------------------------------- impl-share「分享」面板

    /**
     * 打开「分享」右侧抽屉面板（官方菜单 type=44 分享项的落地形态，note #474；
     * worker-fix-share 按官方 0x7f0c00b4 重写：右缘全高抽屉 #212121，仅 QR，无
     * URL 行/关闭提示）。菜单打开时先收菜单（官方全屏浮层与菜单互斥）；
     * 记录原焦点菜单项供关闭时回退；打开不触碰播放态。分享不需要登录
     * ——无登录门控（任务契约）。URL 来源：官方 /x/tv/share/detail 探测不可用
     * （note #529：无官方 access_key 恒 code=0+data=None）→ 本地推导链接
     * （{@link #buildShareUrl}），二维码内容=该 URL。官方面板无 URL 行 → QR
     * 生成失败时不开空面板、如实提示。
     */
    private void openShareDialog() {
        if (shareOverlay == null) {
            return; // 布局损坏守卫：面板未挂载则静默（不阻塞其它菜单功能）
        }
        String url = buildShareUrl();
        if (url == null) {
            // 无可用链接（理论上不可达：分享项仅 VOD/PGC 可见，两形态均有 bvid/epId）：
            // 如实提示，不打开空面板、不伪造链接。
            showHint(getString(R.string.player_share_url_fail));
            android.util.Log.w(TAG, "share dialog open aborted: no derivable url");
            return;
        }
        if (!populateShareDialog(url)) {
            // QR 生成失败（WriterException，短 URL 理论上不可达）：官方抽屉仅 QR，
            // 不开空面板、如实提示（旧版「仅留 URL 文本」降级已随 URL 行移除失效）。
            showHint(getString(R.string.player_share_qr_fail));
            android.util.Log.w(TAG, "share dialog open aborted: qr bitmap unavailable");
            return;
        }
        shareReturnFocus = menuVisible ? getCurrentFocus() : null;
        if (menuVisible) {
            hideMenu();
        }
        shareOpen = true;
        shareOverlay.setVisibility(View.VISIBLE);
        shareOverlay.bringToFront(); // z-order：浮在设置面板/评论面板之上（官方顶层 Dialog 语义）
        // 焦点锚点=root scrim（面板外部；官方面板不可聚焦）：键事件经焦点分发后
        // 冒泡到 Activity.onKeyDown shareOpen 分支（BACK/MENU 关闭、其余吞掉）。
        shareOverlay.requestFocus();
        android.util.Log.i(TAG, "share dialog open: url=" + url);
    }

    /**
     * 关闭「分享」面板（官方 FullScreenDialog BACK/MENU dismiss 语义）：
     * 重新显示控制条并把焦点交回打开它的菜单项「分享」（官方关闭后焦点仍在菜单）。
     */
    private void closeShareDialog() {
        if (!shareOpen) {
            return;
        }
        shareOpen = false;
        if (shareOverlay != null) {
            shareOverlay.setVisibility(View.GONE);
        }
        clearActivityFocus();
        showMenu();
        if (shareReturnFocus != null && shareReturnFocus.isShown()) {
            shareReturnFocus.requestFocus();
        } else if (btnMenuShare != null) {
            btnMenuShare.requestFocus(); // 兜底：原条目不可用（布局变化）时回分享项
        }
        shareReturnFocus = null;
        android.util.Log.i(TAG, "share dialog close");
    }

    // ---------------------------------------------------------------- impl-watch-on-phone「用手机看」面板

    /**
     * 打开「用手机看」居中面板（官方菜单 type=51「用手机看」项的落地形态，note #756）。
     * 官方链路：点击 → PlayerControlWidget.C2() → GET api.bilibili.com/x/tv/live/
     * share_qr?access_key&mid&room_id → LiveShareBean{title, desc, qr_image_url} →
     * 服务端生成二维码图经 chronos 挂件渲染（失败 toast「正在努力准备中，请稍后再试
     * 一次！」）——TV 私有接口需官方 access_key，BiliClient 冻结无法加端点 → 等价
     * 实现：本地 ZXing 生成直播间规范链接 https://live.bilibili.com/{room_id} 的
     * 二维码（同 LoginActivity 扫码登录/分享面板口径），面板如实展示该 URL，不伪造
     * 官方服务端数据。菜单打开时先收菜单（官方全屏浮层与菜单互斥，同分享面板）；
     * 记录原焦点菜单项供关闭时回退；打开不触碰播放态。
     * roomId<=0 守卫：菜单项在该态 GONE（applyMenuVisibilityForContent），正常不可达；
     * 若到达（时序异常）如实提示，不打开空面板、不伪造链接。
     */
    private void openWatchPhoneDialog() {
        if (watchPhoneOverlay == null) {
            return; // 布局损坏守卫：面板未挂载则静默（不阻塞其它菜单功能）
        }
        if (roomId <= 0) {
            showHint(getString(R.string.player_watch_phone_url_fail));
            android.util.Log.w(TAG, "watch phone dialog open aborted: roomId<=0");
            return;
        }
        String url = "https://live.bilibili.com/" + roomId;
        watchPhoneReturnFocus = menuVisible ? getCurrentFocus() : null;
        if (menuVisible) {
            hideMenu();
        }
        populateWatchPhoneDialog(url);
        watchPhoneOpen = true;
        watchPhoneOverlay.setVisibility(View.VISIBLE);
        watchPhoneOverlay.bringToFront(); // z-order：浮在设置面板/评论面板之上（官方顶层 Dialog 语义）
        // 焦点落面板容器（focusableInTouchMode，无子可聚焦项）：键事件经焦点分发后
        // 冒泡到 Activity.onKeyDown watchPhoneOpen 分支（BACK/MENU 关闭、其余吞掉）。
        View panel = watchPhoneOverlay.findViewById(R.id.watch_phone_dialog_panel);
        if (panel != null) {
            panel.requestFocus();
        }
        android.util.Log.i(TAG, "watch phone dialog open: url=" + url);
    }

    /**
     * 填充「用手机看」面板：直播间链接文本 + ZXing 本地生成二维码位图（同分享面板
     * populateShareDialog 口径：UTF-8、MARGIN=4 静区、纠错 M、640px，复用
     * makeShareQrBitmap）。生成失败（WriterException，短 URL 理论上不可达）时二维码
     * 置 GONE、仅留 URL 文本——不伪造空帧。
     */
    private void populateWatchPhoneDialog(String url) {
        if (watchPhoneUrlView != null) {
            watchPhoneUrlView.setText(url);
        }
        if (watchPhoneQrImage != null) {
            Bitmap bmp = makeShareQrBitmap(url, SHARE_QR_SIZE_PX);
            if (bmp != null) {
                watchPhoneQrImage.setImageBitmap(bmp);
                watchPhoneQrImage.setVisibility(View.VISIBLE);
            } else {
                watchPhoneQrImage.setVisibility(View.GONE);
                android.util.Log.w(TAG, "watch phone qr bitmap unavailable, url text only");
            }
        }
    }

    /**
     * 关闭「用手机看」面板（官方 BACK/MENU dismiss 语义，同分享面板）：重新显示控制条
     * 并把焦点交回打开它的菜单项「用手机看」（官方关闭后焦点仍在菜单）。
     */
    private void closeWatchPhoneDialog() {
        if (!watchPhoneOpen) {
            return;
        }
        watchPhoneOpen = false;
        if (watchPhoneOverlay != null) {
            watchPhoneOverlay.setVisibility(View.GONE);
        }
        clearActivityFocus();
        showMenu();
        if (watchPhoneReturnFocus != null && watchPhoneReturnFocus.isShown()) {
            watchPhoneReturnFocus.requestFocus();
        } else if (btnMenuWatchPhone != null) {
            btnMenuWatchPhone.requestFocus(); // 兜底：原条目不可用（布局变化）时回本项
        }
        watchPhoneReturnFocus = null;
        android.util.Log.i(TAG, "watch phone dialog close");
    }

    // ---------------------------------------------------------------- fix-tv-login-cta「追番需要 TV 端登录」引导面板
    /**
     * 打开「追番需要 TV 端登录」引导面板（tv-login-missing 守卫反馈升级：1.6s 瞬态
     * 胶囊 → 带动作的持久面板）。打开/关闭约定同 impl-share 分享面板：菜单打开时
     * 先收菜单并记录来源项（「追番」）供关闭时回退焦点；打开不触碰播放态。
     * 标题按 followActionWord() 填词（追番/追剧需要 TV 端登录，与菜单项措辞同口径）；
     * 默认焦点=「去登录」（主行动，显式 requestFocus + post 兜底，同 LoginActivity.
     * showMode 口径——不依赖默认焦点搜索）。仅 requestFollowToggle 的 tv-login-missing
     * 守卫调用本面板；其它提示路径不变。
     */
    private void openTvLoginDialog() {
        if (tvLoginDialogOverlay == null) {
            return; // 布局损坏守卫：面板未挂载则静默（不阻塞其它菜单功能）
        }
        tvLoginDialogReturnFocus = menuVisible ? getCurrentFocus() : null;
        if (menuVisible) {
            hideMenu();
        }
        if (tvLoginDialogTitle != null) {
            tvLoginDialogTitle.setText(getString(R.string.player_tv_login_dialog_title,
                    followActionWord()));
        }
        tvLoginDialogOpen = true;
        tvLoginDialogOverlay.setVisibility(View.VISIBLE);
        tvLoginDialogOverlay.bringToFront(); // z-order：浮在设置面板/评论面板之上（官方顶层 Dialog 语义）
        // 默认焦点落「去登录」：显式 requestFocus，失败 post 到首布局后重试
        // （同 LoginActivity.showMode 焦点兜底——onCreate 后首次打开时视图树可能未布局完）。
        if (btnTvLoginGo != null) {
            if (!btnTvLoginGo.requestFocus()) {
                btnTvLoginGo.post(new Runnable() {
                    @Override
                    public void run() {
                        btnTvLoginGo.requestFocus();
                    }
                });
            }
        } else if (btnTvLoginLater != null) {
            btnTvLoginLater.requestFocus();
        }
        android.util.Log.i(TAG, "tv login dialog open: follow guard=tv-login-missing");
    }

    /**
     * 关闭「追番需要 TV 端登录」引导面板（官方 Dialog dismiss 语义，同 closeShareDialog）：
     * 重新显示控制条并把焦点交回打开它的菜单项「追番」（来源项优先；原条目不可用
     * （布局变化）时兜底追番项——沿用既有焦点回退约定）。
     */
    private void closeTvLoginDialog() {
        if (!tvLoginDialogOpen) {
            return;
        }
        tvLoginDialogOpen = false;
        if (tvLoginDialogOverlay != null) {
            tvLoginDialogOverlay.setVisibility(View.GONE);
        }
        clearActivityFocus();
        showMenu();
        if (tvLoginDialogReturnFocus != null && tvLoginDialogReturnFocus.isShown()) {
            tvLoginDialogReturnFocus.requestFocus();
        } else if (btnMenuFollow != null) {
            btnMenuFollow.requestFocus(); // 兜底：原条目不可用（布局变化）时回追番项
        }
        tvLoginDialogReturnFocus = null;
        android.util.Log.i(TAG, "tv login dialog close");
    }

    /**
     * 「去登录」动作：关闭面板（不复位焦点/不弹菜单——正跳转登录页），置一次性标志
     * （onResume 返回后把焦点收回「追番」，见 restoreFocusAfterTvLoginReturn），再跳
     * LoginActivity（登录页仅 TV 扫码登录单一流程，无需 extra）。
     * TV 登录成功后 TvAuthStore 直接落 prefs（LoginActivity.handleTvLoginSuccess），
     * 本页无需等待结果——下次追番按压时 TvAuthStore.isValid() 实时读取自然放行。
     */
    private void onTvLoginDialogGo() {
        if (tvLoginDialogOpen) {
            tvLoginDialogOpen = false;
            if (tvLoginDialogOverlay != null) {
                tvLoginDialogOverlay.setVisibility(View.GONE);
            }
            tvLoginDialogReturnFocus = null;
        }
        clearActivityFocus();
        tvLoginGoReturnFocusPending = true;
        Intent intent = new Intent(this, LoginActivity.class);
        startActivity(intent);
        android.util.Log.i(TAG, "tv login dialog: go login -> LoginActivity");
    }

    /**
     * fix-tv-login-cta：引导面板内「去登录」/「稍后」显式切焦（同 focusMenuButton/
     * moveOptionFocus 的确定性放置口径——焦点链/nextFocus 跨行不可靠的教训同样适用
     * 于方向键，不依赖几何焦点搜索）。targetGo=true（←↑）→ 落「去登录」，否则（→↓）
     * 落「稍后」；目标不可用/已持焦时保持不动（焦点不悬空）。
     */
    private void focusTvLoginDialogButton(boolean targetGo) {
        View target = targetGo ? btnTvLoginGo : btnTvLoginLater;
        if (target != null && target.isShown() && !target.hasFocus()) {
            target.requestFocus();
        }
    }

    /**
     * fix-tv-login-cta：「去登录」跳登录页返回后的焦点恢复（onResume 消费一次性标志
     * tvLoginGoReturnFocusPending）：面板打开时菜单已收起 → 先 showMenu() 唤出控制条，
     * 再把焦点交回「追番」菜单项（TV 登录完成后用户可直接再按 OK 追番；同
     * restoreMenuFocusAfterLiveSquareReturn 的失败安全三件套：残留焦点守卫 +
     * requestFocus 返回值校验 + 失败清焦重试一次）。项不可用（内容形态已变、追番项
     * GONE）→ 不抢焦点，保持 showMenu 默认焦点（后续 DPAD 导航经 recoverMenuFocus
     * 自愈收回可见菜单项）。
     */
    private void restoreFocusAfterTvLoginReturn() {
        if (!menuVisible) {
            showMenu();
        }
        if (btnMenuFollow == null || !btnMenuFollow.isShown()) {
            return; // 内容形态已变（追番项 GONE）：不抢焦点，保持 showMenu 默认焦点
        }
        View focused = getCurrentFocus();
        if (focused != null && focused != btnMenuFollow && !focused.isShown()) {
            focused.clearFocus();
        }
        if (!btnMenuFollow.requestFocus()) {
            clearActivityFocus();
            btnMenuFollow.requestFocus();
        }
    }

    /**
     * 分享链接构造（本地推导，非官方接口返回——官方 /x/tv/share/detail 探测结论
     * note #529：无官方 access_key 恒 code=0+data=None，拿不到官方 share_url）。
     * 链接格式 2026-12-09 实测可用：
     * - PGC：epId&gt;0 → https://www.bilibili.com/bangumi/play/ep&lt;epId&gt;（实测 200）；
     *   无 epId 有 seasonId → .../play/ss&lt;seasonId&gt;（实测 200）；
     * - UGC：bvid 非空 → https://www.bilibili.com/video/&lt;bvid&gt;（实测 301→同 URL
     *   加尾斜杠，正常重定向）；无 bvid 有 aid → .../video/av&lt;aid&gt;（实测 301 同上）。
     * - 直播：无分享语义（菜单项已 GONE，双保险返回 null）。
     */
    @Nullable
    private String buildShareUrl() {
        if (isLive) {
            return null;
        }
        if (epId > 0) {
            return "https://www.bilibili.com/bangumi/play/ep" + epId;
        }
        if (seasonId > 0) {
            return "https://www.bilibili.com/bangumi/play/ss" + seasonId;
        }
        if (!TextUtils.isEmpty(bvid)) {
            return "https://www.bilibili.com/video/" + bvid;
        }
        if (resolvedAid > 0) {
            return "https://www.bilibili.com/video/av" + resolvedAid;
        }
        return null;
    }

    /**
     * 填充分享面板：ZXing 本地生成二维码位图（同 LoginActivity 扫码登录二维码
     * 口径：UTF-8、MARGIN=4 静区、纠错 M、640px）。worker-fix-share：官方右侧
     * 抽屉仅 QR（无 URL 行）→ 返回生成是否成功；失败时调用方 openShareDialog
     * 不开面板、如实提示——旧版「QR 置 GONE、仅留 URL 文本」降级已失效（URL 行
     * 已随官方形态移除）。
     */
    private boolean populateShareDialog(String url) {
        if (shareQrImage == null) {
            return false; // 布局损坏：图片未挂载，不开空面板
        }
        Bitmap bmp = makeShareQrBitmap(url, SHARE_QR_SIZE_PX);
        if (bmp == null) {
            return false;
        }
        shareQrImage.setImageBitmap(bmp);
        shareQrImage.setVisibility(View.VISIBLE);
        return true;
    }

    /**
     * ZXing 本地生成二维码位图（LoginActivity.makeQrBitmap 同实现口径：白底黑码，
     * 纠错 M 平衡扫码鲁棒性/密度；MARGIN=4 满足 QR 规范静区）。
     *
     * @return 位图；编码失败返回 null（用手机看面板降级为仅 URL 文本；分享右侧
     *         抽屉仅 QR，失败时由 openShareDialog 不开面板、如实提示）
     */
    @Nullable
    private static Bitmap makeShareQrBitmap(String content, int sizePx) {
        if (TextUtils.isEmpty(content) || sizePx <= 0) {
            return null;
        }
        try {
            Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
            hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
            hints.put(EncodeHintType.MARGIN, 4);
            hints.put(EncodeHintType.ERROR_CORRECTION,
                    com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M);
            BitMatrix matrix = new QRCodeWriter().encode(
                    content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints);
            int w = matrix.getWidth();
            int h = matrix.getHeight();
            int[] pixels = new int[w * h];
            for (int y = 0; y < h; y++) {
                int offset = y * w;
                for (int x = 0; x < w; x++) {
                    pixels[offset + x] = matrix.get(x, y) ? Color.BLACK : Color.WHITE;
                }
            }
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            bmp.setPixels(pixels, 0, w, 0, 0, w, h);
            return bmp;
        } catch (WriterException e) {
            android.util.Log.w(TAG, "share qr bitmap failed", e);
            return null;
        }
    }

    /** 构建选项行：✓ 选中指示（未选中占位空格对齐）+ 标签 + 大会员角标。 */
    private View buildOptionRow(final OptionItem o) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setFocusable(true);
        // fix-qpanel-touch-focus：行须 touch mode 下可聚焦——tap 路径开面板时
        // ViewRootImpl 处于 touch mode，仅 FOCUSABLE 的行 requestFocus 失败 →
        // 开面板焦点悬空（首 UP 环绕到 4K、OK 误触大会员门，设备复现实证）。
        // TV dpad 形态 touch mode 恒关，本行零影响；官方二级面板默认焦点=当前值。
        row.setFocusableInTouchMode(true);
        row.setBackgroundResource(R.drawable.player_bg_menu_key);
        int padH = canvasPx(12f);
        int padV = canvasPx(7f);
        row.setPadding(padH, padV, padH, padV);

        TextView check = new TextView(this);
        check.setText(o.selected
                ? getString(R.string.player_fix_option_check)
                : getString(R.string.player_fix_option_check_placeholder));
        check.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        // GM-050：选中勾 = 官方品牌粉 #FF6186（全仓唯一品牌粉）
        check.setTextColor(o.selected ? 0xFFFF6186 : 0x00FFFFFF);
        row.addView(check, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView label = new TextView(this);
        label.setText(o.label);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        label.setTextColor(o.selected ? 0xFFFFFFFF : 0xE6FFFFFF);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        llp.setMargins(canvasPx(8f), 0, canvasPx(8f), 0);
        row.addView(label, llp);

        if (o.vip) {
            TextView badge = new TextView(this);
            badge.setText(R.string.player_fix_vip_badge);
            badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f);
            badge.setTextColor(0xFFFFFFFF);
            badge.setBackgroundResource(R.drawable.player_bg_up_badge);
            badge.setPadding(canvasPx(4f), canvasPx(1f), canvasPx(4f), canvasPx(1f));
            row.addView(badge, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (o.action != null) {
                    o.action.run();
                }
            }
        });
        return row;
    }

    // ---------------------------------------------------------------- TRI-07/06 反馈面板
    // 官方两步形态：先拉原因列表（GET /x/tv/feed/feedback/list 或
    // /x/tv/live/feedback/list），选原因后再提交（POST .../feedback/add）。
    // 面板只展示服务端真实返回的原因（空/失败/未登录给状态行 + 重试，不造假选项）；
    // 异步回调经 feedbackGen 代际 + feedbackPanelOpen/feedbackKind 守卫，换内容/
    // 关闭/销毁后的迟到响应不更新面板；提交经 feedbackSubmitting 防重复提交。

    static final int FEEDBACK_KIND_FEED = 1;
    static final int FEEDBACK_KIND_LIVE = 2;

    /** 反馈面板一行（纯数据）：feed 时 groupId=分组 id（提交 type_id）、
     *  optionId=选项 id（提交 content=String.valueOf(optionId)）；live 时
     *  groupId/optionId=-1、label=contents[] 原文（提交 reason=原文）。 */
    static final class FeedbackRow {
        final int groupId;
        final int optionId;
        final String label;
        /** 分组头文案（feed 的 type 优先、subTitle 兜底；live 为 ""）。 */
        final String header;

        FeedbackRow(int groupId, int optionId, String label, String header) {
            this.groupId = groupId;
            this.optionId = optionId;
            this.label = label;
            this.header = header == null ? "" : header;
        }
    }

    /** 不感兴趣提交参数（纯数据，由 buildFeedFeedbackSubmitParams 派生）。 */
    static final class FeedFeedbackSubmitParams {
        long aid;
        long cid;
        long sid;
        long epid;
        int epType;
        long upid;
        int typeId;
        String content;
        int scene;
        String fromSpmid;
        String spmid;
        int isAd;
    }

    /** 打开反馈面板时捕获的内容标识快照（不可变）：后续切集/自动连播改变
     *  currentCid/seasonId/epId 时，拉取与提交仍以打开时内容为准，不串集。 */
    static final class FeedFeedbackSnapshot {
        final long aid;
        final long cid;
        final long sid;
        final long epid;
        final long upid;

        FeedFeedbackSnapshot(long aid, long cid, long sid, long epid, long upid) {
            this.aid = aid;
            this.cid = cid;
            this.sid = sid;
            this.epid = epid;
            this.upid = upid;
        }
    }

    /** 捕获打开时内容标识（纯函数：返回值与后续可变字段变化无关）。 */
    static FeedFeedbackSnapshot captureFeedFeedbackSnapshot(
            long aid, long cid, long sid, long epid, long upid) {
        return new FeedFeedbackSnapshot(aid, cid, sid, epid, upid);
    }

    /** 提交 typeId 校验：typeId<=0（无有效分组）不得发提交请求。 */
    static boolean feedFeedbackTypeIdValid(int typeId) {
        return typeId > 0;
    }

    /** 直播举报标题渲染（纯函数）：服务端 title 非空白时用原文，否则回退骨架标题。 */
    static String liveFeedbackPanelTitle(String dataTitle, String fallback) {
        String trimmed = feedbackTrimmed(dataTitle);
        return trimmed.isEmpty() ? (fallback == null ? "" : fallback) : trimmed;
    }

    /** 直播举报副标题渲染（纯函数）：服务端 subTitle 去空白，缺失/空白为 ""。 */
    static String liveFeedbackPanelSubtitle(String dataSubtitle) {
        return feedbackTrimmed(dataSubtitle);
    }

    /** TRI-07 入口门控：不感兴趣（34）仅 VOD/PGC（官方 detail_common_v159* 行1）。 */
    static boolean feedbackEntryVisible(boolean isLive) {
        return !isLive;
    }

    /** TRI-06 入口门控：直播举报（47）仅直播且 roomId>0（无房间号无请求参数）。 */
    static boolean liveReportEntryVisible(boolean isLive, long roomId) {
        return isLive && roomId > 0;
    }

    /** 提交闸门：面板打开且无提交在途才可提交（防重复提交）。 */
    static boolean canSubmitFeedback(boolean open, boolean submitting) {
        return open && !submitting;
    }

    /** 代际守卫：回调捕获的代际须与当前代际一致才可更新面板。 */
    static boolean isCurrentFeedbackGeneration(int captured, int current) {
        return captured == current;
    }

    private static String feedbackTrimmed(String s) {
        return s == null ? "" : s.trim();
    }

    /** feed 反馈列表 → 面板行（纯函数，单测覆盖）：跳过空分组/空选项/空白
     *  选项文案；分组头取 type（优先）/subTitle（兜底），空白则无头。 */
    static List<FeedbackRow> flattenFeedFeedback(FeedbackModels.FeedFeedbackData data) {
        List<FeedbackRow> rows = new ArrayList<>();
        if (data == null || data.list == null) {
            return rows;
        }
        for (FeedbackModels.FeedFeedbackGroup group : data.list) {
            if (group == null || group.content == null) {
                continue;
            }
            String header = feedbackTrimmed(group.type);
            if (header.isEmpty()) {
                header = feedbackTrimmed(group.subTitle);
            }
            for (FeedbackModels.FeedFeedbackContent option : group.content) {
                if (option == null || feedbackTrimmed(option.content).isEmpty()) {
                    continue;
                }
                rows.add(new FeedbackRow(group.id, option.id, option.content, header));
            }
        }
        return rows;
    }

    /** 直播举报列表 → 面板行（纯函数）：跳过 null/空白原因，原文保留（提交 reason）。 */
    static List<FeedbackRow> liveFeedbackRows(FeedbackModels.LiveFeedbackData data) {
        List<FeedbackRow> rows = new ArrayList<>();
        if (data == null || data.contents == null) {
            return rows;
        }
        for (String reason : data.contents) {
            if (feedbackTrimmed(reason).isEmpty()) {
                continue;
            }
            rows.add(new FeedbackRow(-1, -1, reason, ""));
        }
        return rows;
    }

    /** 构造不感兴趣提交参数（纯函数）：epType/scene/isAd 经 BiliClient 官方
     *  派生 helpers（f0/g0/m0）；upid 缺省 0；content=String.valueOf(optionId)；
     *  spmid/fromSpmid 无现有存储时以空串（官方 b0 缺省 "" 口径）下发。 */
    static FeedFeedbackSubmitParams buildFeedFeedbackSubmitParams(
            long aid, long cid, long sid, long epid, long upid,
            int groupId, int optionId, Integer rawEpType, String spmid, boolean isAd) {
        FeedFeedbackSubmitParams p = new FeedFeedbackSubmitParams();
        p.aid = aid;
        p.cid = cid;
        p.sid = sid;
        p.epid = epid;
        p.epType = BiliClient.deriveFeedEpType(rawEpType);
        p.upid = upid > 0 ? upid : 0;
        p.typeId = groupId;
        p.content = String.valueOf(optionId);
        p.scene = BiliClient.deriveFeedScene(spmid);
        p.fromSpmid = "";
        p.spmid = spmid == null ? "" : spmid;
        p.isAd = BiliClient.deriveFeedIsAd(isAd);
        return p;
    }

    private long currentFeedbackAid() {
        if (resolvedAid > 0) {
            return resolvedAid;
        }
        long extra = longExtra(getIntent(), EXTRA_AID);
        return extra > 0 ? extra : 0;
    }

    private long currentFeedbackCid() {
        if (currentCid > 0) {
            return currentCid;
        }
        long extra = longExtra(getIntent(), EXTRA_CID);
        return extra > 0 ? extra : 0;
    }

    /** TRI-07：打开不感兴趣反馈面板（行1 34）。无可用标识时提示不发请求。 */
    private void openFeedFeedbackPanel() {
        if (isLive) {
            return; // 直播形态按钮 GONE，防御直调
        }
        if (currentFeedbackAid() <= 0 && seasonId <= 0 && epId <= 0) {
            showHint(getString(R.string.player_feedback_missing_video));
            return;
        }
        // 打开时快照内容标识：切集/自动连播后拉取与提交仍以本集为准，不串集。
        feedbackFeedSnapshot = captureFeedFeedbackSnapshot(
                currentFeedbackAid(), currentFeedbackCid(), seasonId, epId,
                resolvedUpperMid > 0 ? resolvedUpperMid : 0);
        openFeedbackPanelSkeleton(FEEDBACK_KIND_FEED,
                getString(R.string.player_feedback_title), btnMenuDisliked);
        loadFeedFeedback();
    }

    /** TRI-06：打开直播举报面板（行2 末尾 47）。无房间号时提示不发请求。 */
    private void openLiveFeedbackPanel() {
        if (!isLive || roomId <= 0) {
            showHint(getString(R.string.player_report_missing_room));
            return;
        }
        feedbackLiveRoomId = roomId;
        feedbackLiveUpMid = liveRoomUid > 0 ? String.valueOf(liveRoomUid) : "";
        feedbackFeedSnapshot = null; // 直播举报不复用上次 feed 快照
        openFeedbackPanelSkeleton(FEEDBACK_KIND_LIVE,
                getString(R.string.player_report_title), btnMenuReport);
        loadLiveFeedback();
    }

    /** 反馈面板骨架：收菜单、记录来源焦点、清空列表、进入加载态。 */
    private void openFeedbackPanelSkeleton(int kind, String title, View source) {
        if (feedbackPanelOverlay == null || feedbackPanelList == null) {
            return;
        }
        feedbackOpenedFromMenu = menuVisible;
        feedbackReturnFocus = menuVisible && source != null && source.isShown()
                ? source : null;
        if (menuVisible) {
            hideMenu();
        }
        feedbackKind = kind;
        feedbackSubmitting = false;
        feedbackPanelOpen = true;
        feedbackGen++;
        if (tvFeedbackPanelTitle != null) {
            tvFeedbackPanelTitle.setText(title);
        }
        if (tvFeedbackPanelSubtitle != null) {
            tvFeedbackPanelSubtitle.setText("");
        }
        feedbackPanelList.removeAllViews();
        setFeedbackStatus(kind == FEEDBACK_KIND_LIVE
                ? getString(R.string.player_report_loading)
                : getString(R.string.player_feedback_loading));
        setFeedbackRetryVisible(false);
        feedbackPanelOverlay.setVisibility(View.VISIBLE);
        feedbackPanelOverlay.bringToFront();
        if (btnFeedbackRetry != null) {
            btnFeedbackRetry.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    retryFeedbackFetch();
                }
            });
        }
        clearActivityFocus();
    }

    private void loadFeedFeedback() {
        if (!feedbackPanelOpen || feedbackKind != FEEDBACK_KIND_FEED) {
            return;
        }
        setFeedbackStatus(getString(R.string.player_feedback_loading));
        setFeedbackRetryVisible(false);
        if (feedbackPanelList != null) {
            feedbackPanelList.removeAllViews();
        }
        final int gen = feedbackGen;
        FeedFeedbackSnapshot snapshot = feedbackFeedSnapshot;
        if (snapshot == null) {
            return; // 无打开时快照不发请求（面板已静默关闭时 load 不应复活请求）
        }
        BiliClient.fetchTvFeedFeedbackList(
                snapshot.aid > 0 ? Long.valueOf(snapshot.aid) : null,
                snapshot.sid > 0 ? Long.valueOf(snapshot.sid) : null,
                snapshot.epid > 0 ? Long.valueOf(snapshot.epid) : null,
                null, // business 取值未证实：不猜，省略（数据层 @Nullable 口径）
                new BiliClient.Callback<FeedbackModels.FeedFeedbackData>() {
                    @Override
                    public void onSuccess(FeedbackModels.FeedFeedbackData data) {
                        if (!isCurrentFeedbackGeneration(gen, feedbackGen)
                                || !feedbackPanelOpen
                                || feedbackKind != FEEDBACK_KIND_FEED || isFinishing()) {
                            return;
                        }
                        List<FeedbackRow> rows = flattenFeedFeedback(data);
                        if (rows.isEmpty()) {
                            setFeedbackStatus(getString(R.string.player_feedback_empty));
                            setFeedbackRetryVisible(true);
                            focusFeedbackRetry();
                            return;
                        }
                        buildFeedbackRows(rows);
                    }

                    @Override
                    public void onError(String reason) {
                        if (!isCurrentFeedbackGeneration(gen, feedbackGen)
                                || !feedbackPanelOpen
                                || feedbackKind != FEEDBACK_KIND_FEED || isFinishing()) {
                            return;
                        }
                        setFeedbackStatus(feedbackTrimmed(reason).isEmpty()
                                ? getString(R.string.player_feedback_load_fail) : reason);
                        setFeedbackRetryVisible(true);
                        focusFeedbackRetry();
                    }
                });
    }

    private void loadLiveFeedback() {
        if (!feedbackPanelOpen || feedbackKind != FEEDBACK_KIND_LIVE) {
            return;
        }
        setFeedbackStatus(getString(R.string.player_report_loading));
        setFeedbackRetryVisible(false);
        if (feedbackPanelList != null) {
            feedbackPanelList.removeAllViews();
        }
        final int gen = feedbackGen;
        final long roomId = feedbackLiveRoomId;
        final String upMid = feedbackLiveUpMid;
        if (roomId <= 0) {
            setFeedbackStatus(getString(R.string.player_report_missing_room));
            setFeedbackRetryVisible(true);
            focusFeedbackRetry();
            return;
        }
        BiliClient.fetchTvLiveFeedbackList(roomId, upMid,
                new BiliClient.Callback<FeedbackModels.LiveFeedbackData>() {
                    @Override
                    public void onSuccess(FeedbackModels.LiveFeedbackData data) {
                        if (!isCurrentFeedbackGeneration(gen, feedbackGen)
                                || !feedbackPanelOpen
                                || feedbackKind != FEEDBACK_KIND_LIVE || isFinishing()) {
                            return;
                        }
                        if (tvFeedbackPanelTitle != null) {
                            tvFeedbackPanelTitle.setText(liveFeedbackPanelTitle(
                                    data != null ? data.title : null,
                                    getString(R.string.player_report_title)));
                        }
                        if (tvFeedbackPanelSubtitle != null) {
                            tvFeedbackPanelSubtitle.setText(liveFeedbackPanelSubtitle(
                                    data != null ? data.subTitle : null));
                        }
                        List<FeedbackRow> rows = liveFeedbackRows(data);
                        if (rows.isEmpty()) {
                            setFeedbackStatus(getString(R.string.player_report_empty));
                            setFeedbackRetryVisible(true);
                            focusFeedbackRetry();
                            return;
                        }
                        buildFeedbackRows(rows);
                    }

                    @Override
                    public void onError(String reason) {
                        if (!isCurrentFeedbackGeneration(gen, feedbackGen)
                                || !feedbackPanelOpen
                                || feedbackKind != FEEDBACK_KIND_LIVE || isFinishing()) {
                            return;
                        }
                        setFeedbackStatus(feedbackTrimmed(reason).isEmpty()
                                ? getString(R.string.player_report_load_fail) : reason);
                        setFeedbackRetryVisible(true);
                        focusFeedbackRetry();
                    }
                });
    }

    private void retryFeedbackFetch() {
        if (!feedbackPanelOpen || feedbackSubmitting) {
            return;
        }
        if (feedbackKind == FEEDBACK_KIND_FEED) {
            loadFeedFeedback();
        } else if (feedbackKind == FEEDBACK_KIND_LIVE) {
            loadLiveFeedback();
        }
    }

    private void buildFeedbackRows(List<FeedbackRow> rows) {
        if (feedbackPanelList == null || rows == null) {
            return;
        }
        feedbackPanelList.removeAllViews();
        setFeedbackStatus("");
        setFeedbackRetryVisible(false);
        String lastHeader = null;
        for (FeedbackRow row : rows) {
            if (row == null || feedbackTrimmed(row.label).isEmpty()) {
                continue;
            }
            if (!row.header.isEmpty() && !row.header.equals(lastHeader)) {
                TextView header = new TextView(this);
                header.setText(row.header);
                header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                header.setTextColor(0x99FFFFFF);
                header.setFocusable(false);
                header.setPadding(0, canvasPx(8f), 0, canvasPx(4f));
                feedbackPanelList.addView(header, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
                lastHeader = row.header;
            }
            feedbackPanelList.addView(buildFeedbackOptionRow(row),
                    new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        focusFirstFeedbackRow();
    }

    private View buildFeedbackOptionRow(final FeedbackRow row) {
        LinearLayout option = new LinearLayout(this);
        option.setOrientation(LinearLayout.HORIZONTAL);
        option.setGravity(Gravity.CENTER_VERTICAL);
        option.setFocusable(true);
        option.setFocusableInTouchMode(true);
        option.setBackgroundResource(R.drawable.player_bg_menu_key);
        int padH = canvasPx(12f);
        int padV = canvasPx(7f);
        option.setPadding(padH, padV, padH, padV);
        TextView label = new TextView(this);
        label.setText(row.label);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        label.setTextColor(0xFFFFFFFF);
        option.addView(label, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        option.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (feedbackKind == FEEDBACK_KIND_LIVE) {
                    submitLiveFeedback(row.label);
                } else if (feedbackKind == FEEDBACK_KIND_FEED) {
                    submitFeedFeedback(row);
                }
            }
        });
        return option;
    }

    private void submitFeedFeedback(FeedbackRow row) {
        if (!canSubmitFeedback(feedbackPanelOpen, feedbackSubmitting)) {
            return;
        }
        if (row == null) {
            return;
        }
        FeedFeedbackSnapshot snapshot = feedbackFeedSnapshot;
        if (snapshot == null) {
            // 无打开时快照（如面板已被静默关闭后迟到点击）不发请求。
            Toast.makeText(this, getString(R.string.player_feedback_fail),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        // 提交参数取打开时快照，不现读 currentFeedbackAid/Cid/seasonId/epId——
        // 切集/自动连播后旧原因行不得以新集标识提交。
        FeedFeedbackSubmitParams p = buildFeedFeedbackSubmitParams(
                snapshot.aid, snapshot.cid, snapshot.sid, snapshot.epid,
                snapshot.upid,
                row.groupId, row.optionId, null, "", false);
        if (!feedFeedbackTypeIdValid(p.typeId)) {
            // 数据层亦会拦截；UI 侧先行提示不发请求（与 BiliClient 校验同口径）。
            Toast.makeText(this, getString(R.string.player_feedback_fail),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        feedbackSubmitting = true;
        setFeedbackStatus(getString(R.string.player_feedback_submit_pending));
        final int gen = feedbackGen;
        BiliClient.submitTvFeedFeedback(p.aid, p.cid, p.sid, p.epid, p.epType, p.upid,
                p.typeId, p.content, p.scene, p.fromSpmid, p.spmid, p.isAd,
                new BiliClient.Callback<com.google.gson.JsonElement>() {
                    @Override
                    public void onSuccess(com.google.gson.JsonElement data) {
                        if (!isCurrentFeedbackGeneration(gen, feedbackGen)
                                || !feedbackPanelOpen || isFinishing()) {
                            return;
                        }
                        feedbackSubmitting = false;
                        closeFeedbackPanel();
                        Toast.makeText(PlayerActivity.this,
                                getString(R.string.player_feedback_success),
                                Toast.LENGTH_SHORT).show();
                    }

                    @Override
                    public void onError(String reason) {
                        if (!isCurrentFeedbackGeneration(gen, feedbackGen)
                                || !feedbackPanelOpen || isFinishing()) {
                            return;
                        }
                        feedbackSubmitting = false;
                        setFeedbackStatus(feedbackTrimmed(reason).isEmpty()
                                ? getString(R.string.player_feedback_fail) : reason);
                        Toast.makeText(PlayerActivity.this,
                                getString(R.string.player_feedback_fail),
                                Toast.LENGTH_SHORT).show();
                        focusFirstFeedbackRow();
                    }
                });
    }

    private void submitLiveFeedback(String reason) {
        if (!canSubmitFeedback(feedbackPanelOpen, feedbackSubmitting)) {
            return;
        }
        if (feedbackTrimmed(reason).isEmpty() || feedbackLiveRoomId <= 0) {
            Toast.makeText(this, getString(R.string.player_report_fail),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        feedbackSubmitting = true;
        setFeedbackStatus(getString(R.string.player_report_submit_pending));
        final int gen = feedbackGen;
        final long roomId = feedbackLiveRoomId;
        final String upMid = feedbackLiveUpMid;
        BiliClient.submitTvLiveFeedback(roomId, upMid, reason,
                new BiliClient.Callback<com.google.gson.JsonElement>() {
                    @Override
                    public void onSuccess(com.google.gson.JsonElement data) {
                        if (!isCurrentFeedbackGeneration(gen, feedbackGen)
                                || !feedbackPanelOpen || isFinishing()) {
                            return;
                        }
                        feedbackSubmitting = false;
                        closeFeedbackPanel();
                        Toast.makeText(PlayerActivity.this,
                                getString(R.string.player_report_success),
                                Toast.LENGTH_SHORT).show();
                    }

                    @Override
                    public void onError(String errorReason) {
                        if (!isCurrentFeedbackGeneration(gen, feedbackGen)
                                || !feedbackPanelOpen || isFinishing()) {
                            return;
                        }
                        feedbackSubmitting = false;
                        setFeedbackStatus(feedbackTrimmed(errorReason).isEmpty()
                                ? getString(R.string.player_report_fail) : errorReason);
                        Toast.makeText(PlayerActivity.this,
                                getString(R.string.player_report_fail),
                                Toast.LENGTH_SHORT).show();
                        focusFirstFeedbackRow();
                    }
                });
    }

    /**
     * 静默关闭反馈面板（终态/换内容收口专用）：隐藏面板 + 作废代际
     * （feedbackGen++ 使在途拉取/提交回调丢弃）+ 复位提交闸门/种类/快照/焦点，
     * 但不 showMenu、不恢复焦点——调用方（直播结束页、自动连播、切集）随后
     * 自行收敛焦点/终态，复活菜单会盖住结束页或新集起播态。面板未打开时
     * no-op（无在途反馈请求可作废）。
     */
    private void closeFeedbackPanelSilently() {
        if (!feedbackPanelOpen) {
            return;
        }
        feedbackPanelOpen = false;
        feedbackSubmitting = false;
        feedbackKind = 0;
        feedbackGen++;
        feedbackFeedSnapshot = null;
        feedbackLiveRoomId = 0;
        feedbackLiveUpMid = null;
        feedbackReturnFocus = null;
        feedbackOpenedFromMenu = false;
        if (feedbackPanelOverlay != null) {
            feedbackPanelOverlay.setVisibility(View.GONE);
        }
        if (feedbackPanelList != null) {
            feedbackPanelList.removeAllViews();
        }
        clearActivityFocus();
    }

    private void closeFeedbackPanel() {
        if (!feedbackPanelOpen) {
            return;
        }
        feedbackPanelOpen = false;
        feedbackSubmitting = false;
        feedbackKind = 0;
        feedbackGen++;
        feedbackFeedSnapshot = null;
        feedbackLiveRoomId = 0;
        feedbackLiveUpMid = null;
        if (feedbackPanelOverlay != null) {
            feedbackPanelOverlay.setVisibility(View.GONE);
        }
        if (feedbackPanelList != null) {
            feedbackPanelList.removeAllViews();
        }
        View returnFocus = feedbackReturnFocus;
        feedbackReturnFocus = null;
        boolean fromMenu = feedbackOpenedFromMenu;
        feedbackOpenedFromMenu = false;
        clearActivityFocus();
        if (fromMenu) {
            showMenu();
            if (returnFocus != null && returnFocus.isShown()) {
                returnFocus.requestFocus();
            }
        }
    }

    /** 面板内 ↑↓←→ 焦点移动：仅在可聚焦原因行/重试钮间环绕（分组头不可聚焦）。 */
    private void moveFeedbackFocus(int direction) {
        if (feedbackPanelList == null) {
            return;
        }
        List<View> focusable = new ArrayList<>();
        for (int i = 0; i < feedbackPanelList.getChildCount(); i++) {
            View child = feedbackPanelList.getChildAt(i);
            if (child != null && child.isFocusable() && child.isShown()) {
                focusable.add(child);
            }
        }
        if (btnFeedbackRetry != null && btnFeedbackRetry.getVisibility() == View.VISIBLE
                && btnFeedbackRetry.isFocusable()) {
            focusable.add(btnFeedbackRetry);
        }
        if (focusable.isEmpty()) {
            return;
        }
        int idx = -1;
        View focused = getCurrentFocus();
        for (int i = 0; i < focusable.size(); i++) {
            if (focusable.get(i) == focused) {
                idx = i;
                break;
            }
        }
        focusable.get(optionWrapIndex(idx, direction, focusable.size())).requestFocus();
    }

    private void focusFirstFeedbackRow() {
        if (feedbackPanelList == null) {
            return;
        }
        for (int i = 0; i < feedbackPanelList.getChildCount(); i++) {
            View child = feedbackPanelList.getChildAt(i);
            if (child != null && child.isFocusable() && child.isShown()) {
                child.requestFocus();
                return;
            }
        }
    }

    private void focusFeedbackRetry() {
        if (btnFeedbackRetry != null && btnFeedbackRetry.getVisibility() == View.VISIBLE) {
            btnFeedbackRetry.requestFocus();
        }
    }

    private void setFeedbackStatus(String text) {
        if (tvFeedbackPanelStatus != null) {
            tvFeedbackPanelStatus.setText(text == null ? "" : text);
        }
    }

    private void setFeedbackRetryVisible(boolean visible) {
        if (btnFeedbackRetry != null) {
            btnFeedbackRetry.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    /** 居中提示（1.6s 后自动淡出）。 */
    private void showHint(String text) {
        if (hintView == null) {
            return;
        }
        handler.removeCallbacks(hintHideRunnable);
        hintView.setText(text);
        hintView.setAlpha(1f);
        hintView.setVisibility(View.VISIBLE);
        handler.postDelayed(hintHideRunnable, 1600);
    }

    /**
     * P2-7 深色胶囊提示（player_bg_hint）+ 去重防抖：同文案 3s 内不重复弹。
     * 用于替换系统白卡 Toast（VIP 钳位/回退提示）；effectiveQuality 每次重启播放
     * 都会调用，去重避免重复弹出。
     */
    private void showCenterHint(String text) {
        long now = SystemClock.uptimeMillis();
        boolean deduped = text != null && text.equals(lastCenterHintText)
                && now - lastCenterHintAt < 3_000L;
        android.util.Log.i(TAG, "follow-trace: showCenterHint text=" + text + " deduped=" + deduped);
        if (deduped) {
            return;
        }
        lastCenterHintText = text;
        lastCenterHintAt = now;
        showHint(text);
    }

    /**
     * 关键胶囊提示：绕开 showCenterHint 的同文案 3s 去重（audit-quality-silent
     * 方案 A 要求 5）。源封顶钳回提示「该视频最高支持 X」必须对每次用户切档都
     * 给出反馈：交错切档（1080P→720P→1080P，3s 窗口内）时同文案去重会把后一次
     * 请求的关键提示吃掉，重演「选了不生效」的静默体验。
     * 量控：本提示只在四处 playurl 回调触发；自动重取（停滞自愈）单内容最多
     * 2 次（stallRetries<2，切内容复位），量有界，豁免去重安全。
     */
    private void showCenterHintCritical(String text) {
        showHint(text);
    }

    /**
     * 源封顶钳回提示文案（audit-quality-silent 方案 A）：「该视频最高支持 720P」。
     * 注：strings_player.xml 不在本批写范围、不新增资源——文案以代码内字面量
     * 承载，后续开放资源写范围时应迁移为 player_fix_quality_source_capped。
     */
    private static String qualitySourceCappedHint(int actualQn) {
        return "该视频最高支持 " + Prefs.qualityLabel(actualQn);
    }

    // ---------------------------------------------------------------- impl-4k-stutter-hint：4K 掉帧检测与一次性告知

    /**
     * 4K 播放掉帧告知（只告知不禁止）：用户选 4K 且实际稳定播放期掉帧严重时，
     * 弹一次胶囊提示「4K 播放可能卡顿，可切换到 1080P」。不拦截选档、不自动降档。
     *
     * <p>数据源（media3 1.3.1，javap 自项目实际解析的 media3-exoplayer-1.3.1.aar 确认）：
     * {@code androidx.media3.exoplayer.analytics.AnalyticsListener#onDroppedVideoFrames(
     * AnalyticsListener.EventTime eventTime, int droppedFrames, long elapsedMs)}。
     * 默认渲染路径 MediaCodecVideoRenderer（DefaultRenderersFactory.buildVideoRenderers，
     * javap 确认其构造尾参 bipush 50 → maxDroppedFramesToNotify=50）按
     * updateDroppedBufferCounters 累积 input+output 丢弃帧，每攒满 50 帧经
     * maybeNotifyDroppedFrames → EventDispatcher 批量上报一次（elapsedMs=距上次上报的
     * elapsedRealtime）。即：回调=真实渲染丢弃帧计数，与帧率节拍无关——24fps 内容
     * 天然帧间隔 41.7ms 不会触发任何丢弃计数，不会把帧率当掉帧。</p>
     *
     * <p>线程：ExoPlayer.Builder.looper 默认 Util.getCurrentOrMainLooper()（javap 确认），
     * buildPlayer 于主线程调用 → EventDispatcher 投递主线程，与本类 handler tick 同线程，
     * 计数无需加锁。</p>
     *
     * <p>门控（三层，全部满足才可能提示）：
     * ① 档位：actualQualityQn==QN_4K 且非直播（直播流不写 actualQualityQn，isLive
     *   守卫防跨内容残留值；非 4K 档 listener/tick 均直接短路，零行为变化）；
     * ② 稳定期：isPlaying()（media3 1.3.1 PlaybackInfo.isPlaying=state==READY&&
     *   playWhenReady，javap 确认）为真才计数——起播/切档/缓冲/暂停/焦点抑制期间
     *   onIsPlayingChanged(false) 中断统计；恢复播放重设 8s 宽限锚点（解码器预热
     *   天然掉帧不计）；
     * ③ 一次性：stutterHintShown 会话级门控，仅 restartPlayback（重新选档/切集=
     *   换内容语义）复位——停滞自愈重取（prepareSource）不重置，同一视频不重复打扰。
     * 阈值：窗口内每秒掉帧 > 5 帧（24fps 内容≈21% 丢帧、肉眼可感卡顿；健康播放
     * 丢弃帧近 0）。弃用「掉帧比例」口径：总帧数无现成回调（DecoderCounters 内部
     * 字段），按 frameRate 估算不可靠（常为 0/标称值）；且 5帧/s×12s=60 帧 > 渲染器
     * 50 帧批量上报门槛，真阳性窗口必然产生回调数据，阈值与上报粒度自洽。</p>
     */
    // 掉帧统计窗口（ms）：攒满后评估一次（Lead 建议 10~15s，取 12s）。
    private static final long STUTTER_WINDOW_MS = 12_000L;
    /** 稳定期宽限（ms）：起播/恢复播放后 N ms 内不统计（解码器预热天然掉帧）。 */
    private static final long STUTTER_GRACE_MS = 8_000L;
    /** 判定阈值：窗口内每秒掉帧数 > 此值判定「真卡顿」（依据见上方类注释）。 */
    private static final float STUTTER_DROPS_PER_SEC_THRESHOLD = 5f;

    /** 最近一次播放中断/起播时刻（宽限锚点，uptimeMillis）。 */
    private long stutterAnchorMs;
    /** 当前统计窗口起点（0=未开始）。 */
    private long stutterWindowStartMs;
    /** 当前窗口累积掉帧数（渲染器每 50 帧批量上报一次，见 stutterAnalyticsListener）。 */
    private int stutterWindowDrops;
    /** 当前播放会话是否已提示过（restartPlayback 复位：重新选档/切集后可再次提示）。 */
    private boolean stutterHintShown;
    /** 1s tick 是否已在队列（防重复调度）。 */
    private boolean stutterTickActive;

    /**
     * 掉帧数据源：仅 4K 档计数（非 4K 一次比较即返回，零行为变化）。
     * 只累积计数，速率评估在 stutterTick（主线程）按自有窗口时间戳完成，
     * 不依赖回调 elapsedMs 语义。
     */
    private final AnalyticsListener stutterAnalyticsListener = new AnalyticsListener() {
        @Override
        public void onDroppedVideoFrames(EventTime eventTime, int droppedFrames, long elapsedMs) {
            if (!isLive && actualQualityQn == Prefs.QN_4K) {
                stutterWindowDrops += droppedFrames;
            }
        }
    };

    /**
     * 4K 掉帧统计 tick（1s 自续）：仅在「4K && 播放中 && 非直播 && 宽限期已过」
     * 时累积评估；任一条件不满足即静默退出不自续（恢复播放由
     * onIsPlayingChanged(true)→onStutterPlaybackStarted 重新拉起）。
     */
    private final Runnable stutterTick = new Runnable() {
        @Override
        public void run() {
            stutterTickActive = false;
            if (player == null || isLive || actualQualityQn != Prefs.QN_4K
                    || !player.isPlaying()) {
                return; // 非4K/直播/未播放（含缓冲中 isPlaying==false）：退出
            }
            long now = SystemClock.uptimeMillis();
            if (now - stutterAnchorMs < STUTTER_GRACE_MS) {
                stutterTickActive = true;
                handler.postDelayed(stutterTick, 1_000L);
                return; // 宽限期内：只等待不统计
            }
            if (stutterWindowStartMs == 0) {
                // 窗口起点：同时清零累积计数——宽限期内渲染器已上报的预热掉帧
                // 不计入首个统计窗口（否则 8s 预热掉帧会摊进 12s 窗口造成误判）
                stutterWindowStartMs = now;
                stutterWindowDrops = 0;
            }
            if (now - stutterWindowStartMs >= STUTTER_WINDOW_MS) {
                evaluateStutterWindow(now);
            }
            stutterTickActive = true;
            handler.postDelayed(stutterTick, 1_000L);
        }
    };

    /** 起播/恢复播放（isPlaying true）：重设宽限锚点+清窗口+确保 tick（仅 4K 调度）。 */
    private void onStutterPlaybackStarted() {
        stutterAnchorMs = SystemClock.uptimeMillis();
        stutterWindowStartMs = 0;
        stutterWindowDrops = 0;
        if (!isLive && actualQualityQn == Prefs.QN_4K && !stutterTickActive) {
            stutterTickActive = true;
            handler.post(stutterTick);
        }
    }

    /** 播放中断（暂停/进入缓冲/焦点抑制，isPlaying false）：清窗口+锚点宽限。 */
    private void onStutterPlaybackDisrupted() {
        stutterAnchorMs = SystemClock.uptimeMillis();
        stutterWindowStartMs = 0;
        stutterWindowDrops = 0;
    }

    /** 新源准备（prepareSource）：复位统计周期。不重置 stutterHintShown——
     * 「同一视频只提示一次」由 restartPlayback（重新选档/切集）控制，
     * 停滞自愈重取不获得二次提示资格。 */
    private void resetStutterStats() {
        stutterAnchorMs = SystemClock.uptimeMillis();
        stutterWindowStartMs = 0;
        stutterWindowDrops = 0;
    }

    /** 窗口评估：每秒掉帧 > 阈值且本会话未提示过 → 一次性胶囊提示。 */
    private void evaluateStutterWindow(long now) {
        long windowMs = now - stutterWindowStartMs;
        float dropsPerSec = windowMs > 0 ? stutterWindowDrops * 1000f / windowMs : 0f;
        // impl-4k-stutter-log：节拍日志附当前 ExoPlayer 实际解析格式的 codec+位率，
        // 真机对照可直接定性「哪条轨在卡」（与 prepare DASH / hw-check 日志互证；
        // 4K 切 HEVC 后若 rate 仍高，说明瓶颈不在 codec 而在合成/缩放路径）。
        Format fmt = player != null ? player.getVideoFormat() : null;
        android.util.Log.i(TAG, "4k-stutter: window=" + windowMs + "ms drops="
                + stutterWindowDrops + " rate="
                + String.format(Locale.US, "%.1f", dropsPerSec) + "/s hintShown="
                + stutterHintShown
                + " codecs=" + (fmt != null ? fmt.codecs : "n/a")
                + " bitrate=" + (fmt != null ? fmt.bitrate : 0));
        stutterWindowStartMs = now;
        stutterWindowDrops = 0;
        if (!stutterHintShown && dropsPerSec > STUTTER_DROPS_PER_SEC_THRESHOLD) {
            stutterHintShown = true;
            // 胶囊提示（非阻塞、不打断播放）：showCenterHint 自带同文案 3s 去重，
            // 本侧另有会话级一次性门控，双保险不重复打扰
            showCenterHint(getString(R.string.player_hint_4k_stutter));
        }
    }

    // ---------------------------------------------------------------- 叠层淡出（3s 无操作）

    private void showOverlay() {
        handler.removeCallbacks(overlayHideRunnable);
        if (topBar != null) {
            topBar.setAlpha(1f);
        }
        if (bottomBar != null) {
            bottomBar.setAlpha(1f);
        }
    }

    private void scheduleOverlayHide() {
        // 菜单/评论面板打开时不隐藏叠层
        if (menuVisible || (commentPanel != null && commentPanel.isOpen())) {
            return;
        }
        handler.removeCallbacks(overlayHideRunnable);
        handler.postDelayed(overlayHideRunnable, OVERLAY_HIDE_DELAY_MS);
    }

    private void hideOverlay() {
        if (menuVisible || (commentPanel != null && commentPanel.isOpen())) {
            return;
        }
        if (topBar != null) {
            topBar.animate().alpha(0f).setDuration(300).start();
        }
        if (bottomBar != null) {
            bottomBar.animate().alpha(0f).setDuration(300).withEndAction(new Runnable() {
                @Override
                public void run() {
                    // fix-hw-regression 缺陷2：菜单隐藏时置 GONE + 清焦（与 hideMenu 一致），
                    // 彻底消除 alpha=0 底栏「不可见但可聚焦」态——player_seek_bar
                    // focusable=true，隐藏态持焦会被 wireSeekBarFocusKeys 消费 DPAD_DOWN，
                    // showMenu 永不触发（唤不出控制条）。listener 守卫 + 此处 GONE 双保险。
                    if (!menuVisible) {
                        bottomBar.setVisibility(View.GONE);
                        bottomBar.clearFocus();
                        // impl-live-info-persistent：底栏淡出后幂等同步（persistent
                        // 信息块不依赖底栏显隐；VOD/PGC 恒 GONE）
                        syncLiveInfoBlockVisibility();
                    }
                }
            }).start();
        }
    }

    /**
     * fix-overlay-auto-hide：排定控制条自动隐藏（幂等重排）。菜单不可见时仅移除待执行回调。
     * 模态打开时照常排定——{@link #menuHideRunnable} 内部周期重排保持显示，关闭后
     * 自然恢复隐藏（各关闭路径无需逐一重排）。
     */
    private void scheduleMenuAutoHide() {
        handler.removeCallbacks(menuHideRunnable);
        if (!menuVisible) {
            return;
        }
        handler.postDelayed(menuHideRunnable, MENU_AUTO_HIDE_DELAY_MS);
    }

    /**
     * fix-overlay-auto-hide：控制条自动隐藏的模态判定——仅计与菜单可见态共存的模态：
     * 设置面板（打开时控制条保留可见）、弹幕设置 overlay（设置面板的模态子层）、
     * 选集面板（菜单 tab 展开的子层）。选项/分享/用手机看/TV 登录/评论面板
     * 打开前均先 hideMenu()、关闭时 showMenu() 重排，不在此列。
     */
    private boolean isMenuModalOpen() {
        return (settingsPanel != null && settingsPanel.isOpen())
                || dmSettingsOpen
                || (episodePanel != null && episodePanel.getVisibility() == View.VISIBLE);
    }

    // ---------------------------------------------------------------- 直播

    private void startLiveFlow() {
        // impl-live-menu：直播形态菜单应用——覆盖直播流重连/重取路径（restartPlayback
        // 切清晰度、错误态重试按钮 → startPlaybackFlow 均重入本方法）；幂等可重复调用。
        applyMenuVisibilityForContent();
        if (roomId <= 0) {
            showError(getString(R.string.player_missing_room));
            return;
        }
        fetching = true;
        showLoading(getString(R.string.player_loading));
        liveBadge.setVisibility(View.VISIBLE);
        android.util.Log.i(TAG, "live flow: room=" + roomId);
        BiliClient.fetchLiveRoomInfo(roomId, new BiliClient.Callback<LiveRoomInfo>() {
            @Override
            public void onSuccess(final LiveRoomInfo info) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        fetching = false;
                        if (info == null) {
                            showError(getString(R.string.player_live_info_failed, "空响应"));
                            return;
                        }
                        if (!TextUtils.isEmpty(info.title)) {
                            titleView.setText(info.title);
                            // impl-live-info-block：标题同步投左下信息块（官方
                            // video_title，BoldTextView 21.33px bold #eeeeee）
                            if (tvLiveTitle != null) {
                                tvLiveTitle.setText(info.title);
                            }
                        }
                        // impl-live-info-block：分区（官方 subtitle=UniteCategoryLayout；
                        // 数据源 LiveRoomInfo.area_name，兜底 parent_area_name——REPORT §4
                        // 「area_name 现成未用」即此接线点）
                        String areaName = !TextUtils.isEmpty(info.area_name)
                                ? info.area_name : info.parent_area_name;
                        if (tvLiveArea != null) {
                            if (!TextUtils.isEmpty(areaName)) {
                                tvLiveArea.setText(areaName);
                                tvLiveArea.setVisibility(View.VISIBLE);
                            } else {
                                tvLiveArea.setText("");
                                tvLiveArea.setVisibility(View.GONE);
                            }
                        }
                        // 官方链路：popularity_text / chat_title 仅来自入口卡片
                        // live_ext 透传（serverPopularityText / serverChatTitle），
                        // Room/get_info 无此二字段；online 计数仍取 get_info。
                        boolean hasServerPopularity = serverPopularityText != null
                                && !serverPopularityText.trim().isEmpty();
                        if (info.online > 0 || hasServerPopularity) {
                            // impl-live-info-block：移除原 qualityView 直播写入
                            // （top_bar 直播恒 GONE；人气改投信息块 tvLiveHot，
                            // REPORT §5.1C；VOD qualityLabel 路径不受影响）
                            updateLiveOnline(info.online, serverPopularityText);
                        }
                        syncLiveInfoSubRow();
                        // impl-live-chat-title：官方 liveChatTitle 由服务端
                        // LiveExt.chat_title 驱动（卡片 live_ext 透传），非空优先，
                        // 空/空白由 helper 回退「聊天」。
                        applyLiveChatTitle(serverChatTitle);
                        // impl-live-info-persistent：房间信息到达 → liveInfoLoaded=true
                        // 后 persistent 信息块常驻（不再等菜单/叠层隐藏态；装饰层在
                        // loading_scrim/bottom_bar 之下，遮挡关系与官方一致；未开播
                        // early-return 亦已拿到有效标题/分区）。
                        liveInfoLoaded = true;
                        syncLiveInfoBlockVisibility();
                        // impl-live-booking：主播 uid + 直播中确认回填——开播提醒项
                        // 显隐（isLive && liveStreamingConfirmed）与写请求 fid 参数
                        // （BiliClient.tvLiveBooking）的数据源。status==2（结束页）/
                        // status==0（未开播错误态）→ false → GONE；status==1 → VISIBLE。
                        // 本方法亦在重连/切清晰度路径重入（startLiveFlow），同房间
                        // 回填幂等；liveBooked 不在此复位（换内容复位段负责，防切
                        // 清晰度丢「已预约」展示）。
                        liveRoomUid = info.uid;
                        liveStreamingConfirmed = info.live_status == 1;
                        setMenuButtonVisible(btnMenuLiveBooking,
                                isLive && liveStreamingConfirmed);
                        // 开播提醒显隐随房间信息确认变化 → 行2 可见序变了，重写
                        // nextFocus 闭环（直播行2 与 VOD/PGC 恢复同口径）。
                        syncMenuNextFocus();
                        updateLiveBookingLabels();
                        if (info.live_status == 2) {
                            // impl-live-end-page：轮播/已结束（LiveRoomInfo 注释「2=轮播」；
                            // 任务依据=服务端下发 live_status=2 即已结束）→ 直接进官方
                            // 结束页形态（标题+动作钮+推荐横列），不取流不报错。
                            // live_status=0（未开播）保持既有错误态——「未开播」非「已结束」。
                            android.util.Log.i(TAG, "room " + roomId + " ended/rotation"
                                    + " (live_status=2), showing end page");
                            showLiveEndedPage();
                            return;
                        }
                        if (!info.isLive()) {
                            android.util.Log.i(TAG, "room " + roomId + " not live, status="
                                    + info.live_status);
                            showError(getString(R.string.player_live_not_started));
                            return;
                        }
                        fetchLiveStream();
                    }
                });
            }

            @Override
            public void onError(final String reason) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        fetching = false;
                        android.util.Log.w(TAG, "live room info failed: " + reason);
                        showError(getString(R.string.player_live_info_failed,
                                reason == null ? "网络异常" : reason));
                    }
                });
            }
        });
    }

    /** 拉直播流地址：BiliClient 内部 FLV 优先；FLV 播放失败时 onPlayerError 降级 HLS。 */
    private void fetchLiveStream() {
        showLoading(getString(R.string.player_live_addr_loading));
        BiliClient.fetchLivePlayInfo(roomId, new BiliClient.Callback<LivePlayInfo>() {
            @Override
            public void onSuccess(final LivePlayInfo info) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (info == null || TextUtils.isEmpty(info.url)) {
                            showError(getString(R.string.player_live_no_stream));
                            return;
                        }
                        hideState();
                        currentLivePlayInfo = info;
                        // 重取流后线路归一与手动切换同口径（官方 LineMenuData.m() /
                        // PlayIndex.changeFormat 的 a%size wrap）：持久化 4、新列表
                        // size=3 时重取与手动切换都落 1，不再 clamp→2 与 wrap→1 分叉。
                        int liveLine = -1;
                        if (info.lineUrls != null && !info.lineUrls.isEmpty()) {
                            liveLine = LivePlayInfo.wrapLineIndex(
                                    PlayerSettingsPanel.getLineIndex(PlayerActivity.this),
                                    info.lineUrls.size());
                            if (liveLine >= 0
                                    && liveLine != PlayerSettingsPanel.getLineIndex(PlayerActivity.this)) {
                                PlayerSettingsPanel.setLineIndex(PlayerActivity.this, liveLine);
                            }
                        }
                        refreshLineEntryVisibility();
                        // 新取流复位故障转移标志（reviewer-11 #2）：新线重新获得
                        // 「自身备用 CDN → HLS」机会，与 handleLineChanged/onNewIntent 同口径。
                        resetLiveFailoverForNewLine("flv".equals(info.format));
                        // 直播流地址就绪：拉起实时弹幕 WS（与 VOD seg.so 弹幕互斥，直播不加载）
                        startLiveDanmaku();
                        android.util.Log.i(TAG, "live stream: format=" + info.format
                                + ", qn=" + info.qn + ", codec=" + info.codec);
                        if (BuildConfig.DEBUG && getIntent() != null
                                && getIntent().getBooleanExtra("debug_skip_flv", false)) {
                            // 调试参数（仅 debug 构建生效）：跳过 FLV 主路径，
                            // 直接执行 HLS 回退链路，验证回退真实可播。
                            android.util.Log.i(TAG, "debug_skip_flv: "
                                    + "skipping FLV primary, exercising HLS fallback");
                            liveFlvAttempted = true;
                            fetchLiveHlsUrl();
                            return;
                        }
                        // 上方已 wrap 归一并回写持久化；fallback 另一线。直播从边缘起播。
                        if (liveLine >= 0) {
                            String selected = info.lineUrls.get(liveLine);
                            prepareSource(selected,
                                    fallbackForLine(info.lineUrls, selected));
                        } else {
                            prepareSource(info.url, info.backupUrl);
                        }
                    }
                });
            }

            @Override
            public void onError(final String reason) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        fetching = false;
                        android.util.Log.w(TAG, "live playinfo failed: " + reason);
                        showError(getString(R.string.player_live_addr_failed,
                                reason == null ? "网络异常" : reason));
                    }
                });
            }
        });
    }

    /**
     * HLS 降级地址：直连 getRoomPlayInfo（protocol=1 仅 HLS）。
     * URL = url_info[0].host + codec[].base_url + url_info[0].extra（与 BiliClient 同规则）。
     */
    private void fetchLiveHlsUrl() {
        final long target = roomId;
        new Thread(new Runnable() {
            @Override
            public void run() {
                String url = null;
                String err = null;
                Request req = new Request.Builder()
                        .url("https://api.live.bilibili.com/xlive/web-room/v2/index/getRoomPlayInfo"
                                + "?room_id=" + target + "&protocol=1&format=1,2&codec=0,1"
                                + "&qn=10000&platform=web&ptype=8")
                        .header("User-Agent", BiliClient.UA)
                        .header("Referer", BiliClient.LIVE_REFERER)
                        .get().build();
                Response resp = null;
                try {
                    resp = auxHttp().newCall(req).execute();
                    if (!resp.isSuccessful() || resp.body() == null) {
                        err = "HTTP " + resp.code();
                    } else {
                        url = parseHlsUrl(new JSONObject(resp.body().string()));
                        if (url == null) {
                            err = "响应中未找到 HLS 地址（playurl 解析为空）";
                        }
                    }
                } catch (Exception e) {
                    err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                } finally {
                    if (resp != null) {
                        resp.close();
                    }
                }
                final String fUrl = url;
                final String fErr = err;
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        fetching = false;
                        if (!TextUtils.isEmpty(fUrl)) {
                            android.util.Log.i(TAG, "live HLS fallback url ok");
                            showHint(getString(R.string.player_live_hls_fallback));
                            hideState();
                            currentLivePlayInfo = null; // HLS 降级仅单地址：无线路切换
                            refreshLineEntryVisibility();
                            prepareSource(fUrl, null);
                        } else {
                            android.util.Log.w(TAG, "live HLS fallback failed: " + fErr);
                            showError(getString(R.string.player_live_addr_failed,
                                    fErr == null ? "HLS 不可用" : fErr));
                        }
                    }
                });
            }
        }, "live-hls").start();
    }

    /** 从 getRoomPlayInfo JSON 提取 HLS 地址：http_hls → ts 优先 → avc 优先。 */
    private static String parseHlsUrl(JSONObject root) throws Exception {
        JSONObject data = root.optJSONObject("data");
        JSONObject playurlInfo = data == null ? null : data.optJSONObject("playurl_info");
        JSONObject playurl = playurlInfo == null ? null : playurlInfo.optJSONObject("playurl");
        if (playurl == null) {
            return null;
        }
        org.json.JSONArray streams = playurl.optJSONArray("stream");
        if (streams == null) {
            return null;
        }
        JSONObject targetCodec = null;
        for (int i = 0; i < streams.length() && targetCodec == null; i++) {
            JSONObject stream = streams.optJSONObject(i);
            if (stream == null || !"http_hls".equals(stream.optString("protocol_name"))) {
                continue;
            }
            org.json.JSONArray formats = stream.optJSONArray("format");
            if (formats == null) {
                continue;
            }
            for (int j = 0; j < formats.length(); j++) {
                JSONObject format = formats.optJSONObject(j);
                if (format == null || !"ts".equals(format.optString("format_name"))) {
                    continue;
                }
                org.json.JSONArray codecs = format.optJSONArray("codec");
                if (codecs == null) {
                    continue;
                }
                for (int k = 0; k < codecs.length(); k++) {
                    JSONObject codec = codecs.optJSONObject(k);
                    if (codec == null || TextUtils.isEmpty(codec.optString("base_url"))) {
                        continue;
                    }
                    if ("avc".equals(codec.optString("codec_name")) || targetCodec == null) {
                        targetCodec = codec;
                    }
                    if ("avc".equals(codec.optString("codec_name"))) {
                        break;
                    }
                }
            }
        }
        if (targetCodec == null) {
            return null;
        }
        // url_info 挂在 codec 对象上（host + extra 拼出完整带签名 CDN 地址）
        org.json.JSONArray urlInfos = targetCodec.optJSONArray("url_info");
        String host = null;
        String extra = "";
        if (urlInfos != null) {
            for (int i = 0; i < urlInfos.length(); i++) {
                JSONObject ui = urlInfos.optJSONObject(i);
                if (ui != null && !TextUtils.isEmpty(ui.optString("host"))) {
                    host = ui.optString("host");
                    extra = ui.optString("extra");
                    break;
                }
            }
        }
        if (TextUtils.isEmpty(host)) {
            return null;
        }
        return host + targetCodec.optString("base_url") + extra;
    }
}
