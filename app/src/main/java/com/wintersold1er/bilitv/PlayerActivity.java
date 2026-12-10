package com.wintersold1er.bilitv;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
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

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.source.MergingMediaSource;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.ui.PlayerView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.json.JSONObject;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;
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
 * - 会员专享（pgc ep_id）：/pgc/player/web/playurl；-403/-404 或 is_preview=1
 *   显示“该内容需要大会员”并可跳登录页；
 * - HttpDataSource 注入 UA/Referer（CDN 无 UA 会 403），登录后附 Cookie；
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

    // ---------------------------------------------------------------- 播放增强 extras/常量

    /** 内容类型："video"（默认）/"live"/"pgc"。 */
    public static final String EXTRA_TYPE = "type";
    /** 直播房间号：dev-ui 契约用 live_room_id；兼容 room_id 与 type=live。 */
    public static final String EXTRA_LIVE_ROOM_ID = "live_room_id";
    public static final String EXTRA_ROOM_ID = "room_id";
    /** 视频 aid（可选；未提供时从 bvid 经 view 接口解析，弹幕/评论需要）。 */
    public static final String EXTRA_AID = "aid";
    /** 视频 cid（可选；播放流程仍以 fetchView 结果为准）。 */
    public static final String EXTRA_CID = "cid";

    private static final String TYPE_LIVE = "live";
    /** MENU 长按阈值（ms）：短按=弹幕开关，长按=底部控制条。 */
    private static final long MENU_LONG_PRESS_MS = 500L;
    /** 顶/底叠层无操作淡出延迟（ms）。 */
    private static final long OVERLAY_HIDE_DELAY_MS = 3_000L;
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
    /** G-08：官方 double_back_exit_play 二次返回窗口（首按提示后 N 秒内再按=退出播放）。 */
    private static final long EXIT_BACK_HINT_WINDOW_MS = 3_000L;

    private PlayerView playerView;
    private ExoPlayer player;
    private DefaultHttpDataSource.Factory dataSourceFactory;
    private TextView titleView;
    private TextView qualityView;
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
     * （btn_icon_comment）；来源不可用（布局变化/已隐藏）时兜底菜单行1首项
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
    /** G-08：首按 BACK 提示时刻（uptimeMillis），3s 内再按退出播放。 */
    private long lastExitBackHintAt;
    private boolean menuLongPressFired;
    /** 控制条可见时 MENU DOWN 直接关菜单并吞掉对应 UP，避免 UP 误触发短按逻辑 */
    private boolean menuKeySwallowUp;

    /** 直播弹幕列表（聊天列表）开关：默认关，控制条「弹幕列表」项切换。 */
    private boolean liveChatListEnabled;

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

    /** 弹幕 overlay 选项 settingId（与 buildDmOverlayOptions 的分组/应用逻辑一一对应）。 */
    private static final int DM_SET_SWITCH = 0;        // 总开关（checkbox，会话态 danmakuEnabled）
    private static final int DM_SET_OPACITY = 1;       // 不透明度（radio，Prefs dm_opacity）
    private static final int DM_SET_FONT = 2;          // 字号（radio，Prefs dm_font_step）
    private static final int DM_SET_AREA = 3;          // 显示区域（radio，Prefs dm_area）
    private static final int DM_SET_SPEED = 4;         // 速度（radio，Prefs dm_speed_step）
    private static final int DM_SET_TYPE_SCROLL = 5;   // 滚动弹幕（checkbox bit 0x1）
    private static final int DM_SET_TYPE_TOP = 6;      // 顶部弹幕（checkbox bit 0x2）
    private static final int DM_SET_TYPE_BOTTOM = 7;   // 底部弹幕（checkbox bit 0x4）
    private static final int DM_SET_TYPE_COLOR = 8;    // 彩色弹幕（checkbox bit 0x8）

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
    private View btnIconComment;
    private View btnIconChatlist;

    // impl-live-info-block：直播页左下信息块（官方 layout_live_decoration_widget
    // 0x7f0c0191 的 video_title_fl：标题/分区/人气 + v_title_bg 底部遮光）。
    // XML 初始全 GONE；仅直播形态按选项 B 显隐（applyLiveInfoBlockUi /
    // syncLiveInfoBlockVisibility），VOD/PGC 恒 GONE 零影响。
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

    // 进度行（官方 iv_play_state + SeekBar unite_progress_bar）
    private ImageView playStateButton;
    private SeekBar seekBar;
    // 6 键菜单行（官方 unite_menu_layout：下一集/弹幕/清晰度/倍速/设置/三连[FAIL#8 type=26]）
    private View btnMenuNext;
    private View btnMenuDanmaku;
    private ImageView ivMenuDmIcon;
    private TextView tvMenuDmLabel;
    private View btnMenuQuality;
    private TextView tvMenuQualityLabel;
    private View btnMenuSpeed;
    private TextView tvMenuSpeedLabel;
    private View btnMenuSettings;
    private View btnMenuTriple;
    /** OGV 批：菜单第 7 项「视频简介」（官方 action_id=56 → OgvDetailDialog 入口）。 */
    private View btnMenuDetail;
    /** impl-share：行1 末尾「分享」（官方菜单 type=44，note #474）→ openShareDialog()；
     *  仅 VOD/PGC 可见（applyMenuVisibilityForContent 与 detail 同置 !isLive）。 */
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
    // audit-player-menu-parity P1：官方底栏两行菜单行1互动项（点赞/投币/收藏）。
    // 端点与实测依据见 BiliClient 互动段注释（2026-12-09：官方 favorites/act Cookie
    // 鉴权恒 -400，收藏走 web 等价端点 deal；like_cancel/coin/add 需 upper_id）。
    private View btnMenuLike;
    private TextView tvMenuLikeLabel;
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
    /** 一键三连进行中（防重入：菜单项与长按 OK 手势共用此闸门，结果回调后复位）。 */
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

    // OGV「视频简介」播放器内浮层（官方 OgvDetailDialog / video_player_ogv_detail_v2 1:1）：
    // 菜单第 7 项 OK → 右侧 #212121 面板；↑↓ 滚动简介、BACK/MENU 关闭（焦点回原菜单项）；
    // 打开不暂停播放（官方 FullScreenDialog 不触碰播放态）。布局 dialog_ogv_detail.xml
    // 由 onCreate 程序化 inflate 挂 root_player（activity_player.xml 写范围仅菜单项）。
    private View ogvDetailOverlay;
    private TextView ogvDetailTitleView;
    private ImageView ogvDetailCoverView;
    private TextView ogvDetailScoreView;
    private View ogvDetailDividerScore;
    private LinearLayout ogvDetailStyleSection;
    private LinearLayout ogvDetailStyleContainer;
    private ScrollView ogvDetailDescScroll;
    private TextView ogvDetailDescView;
    private boolean ogvDetailOpen;
    /** 关闭浮层后焦点回退的目标菜单项（打开时记录，官方关闭后焦点仍在菜单）。 */
    private View ogvDetailReturnFocus;
    /**
     * verify-round20 缺陷1：简介滚动区高度下限（dp）。当前 1024 桶几何满配上栈（标题+封面+
     * 评分/风格+margin）≈342px；画布高不足时 desc_scroll（0dp+weight=1）加权分配会跌破
     * 下限（旧 1920 桶几何满配 642px&gt;画布 576px 时实测 visible:false）。
     * adaptOgvDetailPanel 每次布局后实测：分配 &lt; 下限
     * 时单调收敛上栈（先隐藏封面、再隐藏风格段），保证简介恒 ≥ 本下限。
     */
    private static final float OGV_DESC_MIN_HEIGHT_DP = 120f;
    /**
     * 本次打开内封面是否已被视口收敛抑制（true=布局空间不足，Glide 晚到的成功回调也
     * 不得把封面置回 VISIBLE，否则简介又被挤回 0）。每次 populateOgvDetail 复位。
     */
    private boolean ogvCoverSuppressed;

    // impl-share「分享」播放器内居中面板（官方菜单 type=44 分享项的落地形态）：
    // 行1「分享」OK → 半透明底 + 居中卡片（ZXing 二维码 + 分享 URL 文本 + 扫码提示）；
    // BACK/MENU 关闭（焦点回「分享」菜单项）；打开不触碰播放态（同 OGV 浮层语义）。
    // 官方 /x/tv/share/detail 端点探测（2026-12-09，note #529）：无官方 access_key
    // 恒 code=0+data=None → URL 本地推导（buildShareUrl），二维码内容=该 URL，
    // 面板如实展示、不伪造官方数据。布局 dialog_share.xml 由 onCreate 程序化 inflate
    // 挂 root_player（同 OGV 浮层方式）。
    private View shareOverlay;
    private ImageView shareQrImage;
    private TextView shareUrlView;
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
    // 布局 dialog_watch_phone.xml 由 onCreate 程序化 inflate 挂 root_player（同分享/OGV
    // 浮层方式）。按键路由经 onKeyDown watchPhoneOpen 分支等价实现。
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
    // 程序化 inflate 挂 root_player（同分享/OGV 浮层方式）；打开/关闭/键路由约定同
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
    /** 当前 tab：0=选集 1=系列 2=花絮。官方 off_player_ui dump：选集初始即 selected=true。 */
    private int selectedTab = 0;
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
     * 季详情缓存（OGV「视频简介」浮层数据源：season_title/cover/rating/styles/evaluate）。
     * schedulePgcEpisodeFetch 成功即缓存（即使 episodes 为空也缓存详情）；
     * onNewIntent 切内容时复位。无 season_id 入口时不拉取 → 浮层走降级链。
     */
    private Models.PgcSeasonDetail pgcSeasonDetail;
    /** 顶栏区评兜底分（PlayerInfoClient rating.score，>0 才存）：浮层评分缺 rating 时兜底。 */
    private double pgcTopScore;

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
     * 右上角标签统一经 {@link #displayQuality()} 读取；Prefs 始终保留用户请求
     * 偏好（audit-quality-silent 方案 A：不回写钳回值——用户仍偏好请求档，
     * 对支持该档的下一个视频照常生效）。
     */
    private int actualQualityQn;
    // ---- 设备硬解能力（DASH 选流过滤，见 pickDashVideo）----
    /** 能力位扫描失败哨兵值：选流完全不过滤，保持旧行为。 */
    private static final int HW_CAPS_UNKNOWN = -1;
    private static final int HW_CAP_AVC = 0x1;  // video/avc 硬解
    private static final int HW_CAP_HEVC = 0x2; // video/hevc 硬解
    private static final int HW_CAP_AV01 = 0x4; // video/av01 硬解
    /** 懒加载缓存：设备视频硬解能力位集合（一次性构建，见 scanHwVideoCaps）。 */
    private int hwVideoCapsCache = HW_CAPS_UNKNOWN;
    /**
     * playurl 请求代际守卫：每次发起 playurl 请求（含 durl 回调创建，创建即发起）自增；
     * 回调执行时 gen != playUrlGen 直接丢弃——多次请求交错（快速切清晰度/切集/停滞重拉）时，
     * 旧请求的迟到回调不得覆盖新请求的状态，也不得误置 fetching。
     * DASH 选流副作用（降档/软解回退）改由 {@link DashPickResult} 随调用返回，不再有实例字段。
     */
    private long playUrlGen;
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
     * 手动播放清零；用户显式重新起播的入口（startPlaybackFlow / restartPlayback /
     * enterPlayback）复位——换内容/切集/切清晰度是新起播意图，不得沿用旧暂停。
     * 系统侧 pause 一律不置位（showLoading 加载、showError/showVipRequired 错误与受限、
     * onPreviewEnded 试看结束、pauseForLifecycle 退后台、pauseForFocus 音频焦点、
     * 停滞重试耗尽）——它们不是用户意图，停滞自愈重取后仍须照常自动续播。
     */
    private boolean userPaused;
    private static final int STALL_TICKS_THRESHOLD = 12;
    private static final int BUFFERING_TICKS_THRESHOLD = 15;

    private final Runnable progressTick = new Runnable() {
        @Override
        public void run() {
            updateProgress();
            handler.postDelayed(this, 1000L);
        }
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Prefs.init(this);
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
        qualityView = findViewById(R.id.tv_quality);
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
        btnIconComment = findViewById(R.id.btn_icon_comment);
        btnIconChatlist = findViewById(R.id.btn_icon_chatlist);

        playStateButton = findViewById(R.id.btn_play_state);
        seekBar = findViewById(R.id.player_seek_bar);

        btnMenuNext = findViewById(R.id.btn_menu_next);
        btnMenuDanmaku = findViewById(R.id.btn_menu_danmaku);
        ivMenuDmIcon = findViewById(R.id.iv_menu_dm_icon);
        tvMenuDmLabel = findViewById(R.id.tv_menu_dm_label);
        btnMenuQuality = findViewById(R.id.btn_menu_quality);
        tvMenuQualityLabel = findViewById(R.id.tv_menu_quality_label);
        btnMenuSpeed = findViewById(R.id.btn_menu_speed);
        tvMenuSpeedLabel = findViewById(R.id.tv_menu_speed_label);
        btnMenuSettings = findViewById(R.id.btn_menu_settings);
        btnMenuTriple = findViewById(R.id.btn_menu_triple);
        btnMenuDetail = findViewById(R.id.btn_menu_detail);
        btnMenuShare = findViewById(R.id.btn_menu_share);
        btnMenuLiveSquare = findViewById(R.id.btn_menu_live_square);
        // impl-watch-on-phone：「用手机看」须在 wireMenuControls()（构建 menuRow2Items
        // 数组并逐项 setClick）之前完成赋值——同 fix-booking-wiring-order 契约。
        btnMenuWatchPhone = findViewById(R.id.btn_menu_watch_phone);
        btnMenuLike = findViewById(R.id.btn_menu_like);
        tvMenuLikeLabel = findViewById(R.id.tv_menu_like_label);
        btnMenuCoin = findViewById(R.id.btn_menu_coin);
        tvMenuCoinLabel = findViewById(R.id.tv_menu_coin_label);
        btnMenuFav = findViewById(R.id.btn_menu_fav);
        tvMenuFavLabel = findViewById(R.id.tv_menu_fav_label);
        btnMenuFollow = findViewById(R.id.btn_menu_follow);
        tvMenuFollowLabel = findViewById(R.id.tv_menu_follow_label);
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

        // OGV「视频简介」浮层（官方 OgvDetailDialog）：dialog_ogv_detail.xml 程序化 inflate
        // 挂根容器（activity_player.xml 写范围仅菜单项，浮层不入主布局），默认 GONE。
        // 官方为 FullScreenDialog 独立窗口；本复刻为根容器顶层 overlay（bringToFront），
        // 按键路由经 onKeyDown ogvDetailOpen 分支等价实现。
        FrameLayout ogvRoot = findViewById(R.id.root_player);
        if (ogvRoot != null) {
            ogvDetailOverlay = LayoutInflater.from(this)
                    .inflate(R.layout.dialog_ogv_detail, ogvRoot, false);
            ogvRoot.addView(ogvDetailOverlay, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            ogvDetailOverlay.setVisibility(View.GONE);
            ogvDetailTitleView = ogvDetailOverlay.findViewById(R.id.ogv_detail_title);
            ogvDetailCoverView = ogvDetailOverlay.findViewById(R.id.ogv_detail_cover);
            ogvDetailScoreView = ogvDetailOverlay.findViewById(R.id.ogv_detail_score);
            ogvDetailDividerScore = ogvDetailOverlay.findViewById(R.id.ogv_detail_divider_score);
            ogvDetailStyleSection = ogvDetailOverlay.findViewById(R.id.ogv_detail_style_section);
            ogvDetailStyleContainer = ogvDetailOverlay.findViewById(R.id.ogv_detail_style_container);
            ogvDetailDescScroll = ogvDetailOverlay.findViewById(R.id.ogv_detail_desc_scroll);
            ogvDetailDescView = ogvDetailOverlay.findViewById(R.id.ogv_detail_desc);
            // verify-round20 缺陷1（视口自适应）：浮层打开期间每次全局布局后实测
            // desc_scroll 加权分配并收敛上栈（见 adaptOgvDetailPanel）。常驻监听由
            // ogvDetailOpen 守卫，浮层 GONE 时为空跑；收敛触发的 requestLayout 会
            // 再次进入本监听复查（单调收缩，必然终止）。
            ogvDetailOverlay.getViewTreeObserver().addOnGlobalLayoutListener(
                    new ViewTreeObserver.OnGlobalLayoutListener() {
                        @Override
                        public void onGlobalLayout() {
                            adaptOgvDetailPanel();
                        }
                    });
        }

        // impl-share「分享」居中面板：dialog_share.xml 程序化 inflate 挂根容器
        // （同 OGV 浮层方式，activity_player.xml 写范围仅菜单项），默认 GONE。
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
            shareUrlView = shareOverlay.findViewById(R.id.share_dialog_url);
        }

        // impl-watch-on-phone「用手机看」居中面板：dialog_watch_phone.xml 程序化
        // inflate 挂根容器（同 OGV 浮层/分享面板方式，activity_player.xml 写范围仅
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
        // inflate 挂根容器（同分享/OGV 浮层方式，activity_player.xml 写范围仅菜单项），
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
        // inflate 挂根容器（同 OGV/分享浮层方式），默认 GONE。分组/选项行由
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
        // 直播入口：dev-ui 契约 live_room_id（>0 即直播）；兼容 room_id / type=live
        String type = intent == null ? null : intent.getStringExtra(EXTRA_TYPE);
        long liveRoomId = longExtra(intent, EXTRA_LIVE_ROOM_ID);
        if (liveRoomId <= 0) {
            liveRoomId = longExtra(intent, EXTRA_ROOM_ID);
        }
        isLive = TYPE_LIVE.equals(type) || liveRoomId > 0;
        roomId = liveRoomId;
        // 直播飞行弹幕：DanmakuView 切墙上时钟模式（默认展示）；
        // 聊天列表（LiveDanmakuOverlay）默认关，由控制条「弹幕列表」开关控制。
        if (danmakuView != null) {
            danmakuView.setLiveMode(isLive);
        }
        if (liveDanmakuOverlay != null) {
            liveDanmakuOverlay.setVisibility(View.GONE);
        }
        if (btnIconChatlist != null) {
            btnIconChatlist.setVisibility(isLive ? View.VISIBLE : View.GONE);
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
        playerTabRow = findViewById(R.id.player_tab_row);
        playerKeyHint = findViewById(R.id.player_key_hint);
        // impl-live-menu：起播前应用底栏菜单形态（直播=仅 弹幕/清晰度/设置/直播广场；
        // VOD/PGC=既有两行菜单完全复原）。置于下方参数校验 early-return 分支之前，
        // 错误态（roomId<=0 / 缺参）下菜单形态亦正确。
        applyMenuVisibilityForContent();
        updateChatlistLabel();
        long aidExtra = longExtra(intent, EXTRA_AID);
        if (aidExtra > 0) {
            resolvedAid = aidExtra;
        }
        String title = intent == null ? null : intent.getStringExtra(EXTRA_TITLE);
        if (!TextUtils.isEmpty(title)) {
            titleView.setText(title);
        }
        // 右上角标签读取口径与面板 ✓ / 底栏统一（displayQuality）：起播前
        // actualQualityQn=0 → 回退 effectiveQuality=请求偏好，与旧行为一致。
        qualityView.setText(Prefs.qualityLabel(displayQuality()));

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
        } else if (TextUtils.isEmpty(bvid) && epId <= 0) {
            showError("缺少 bvid/ep_id 参数");
            return;
        }
        buildPlayer();
        startPlaybackFlow();
        scheduleOverlayHide();
    }

    // ---------------------------------------------------------------- 播放器

    private void buildPlayer() {
        // CDN 流地址必须带 UA/Referer；登录后附 Cookie（部分会员流校验）
        Map<String, String> props = new HashMap<>();
        props.put("Referer", BiliClient.REFERER);
        String cookie = AuthSession.getCookieHeader();
        if (cookie != null) {
            props.put("Cookie", cookie);
        }
        dataSourceFactory = new DefaultHttpDataSource.Factory()
                .setUserAgent(BiliClient.UA)
                .setDefaultRequestProperties(props)
                .setConnectTimeoutMs(10_000)
                .setReadTimeoutMs(15_000);

        player = new ExoPlayer.Builder(this).build();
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
                if (isLive && liveFlvAttempted && !liveHlsAttempted) {
                    if (!liveFlvBackupTried && fallbackUrl != null) {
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
                } else if (isLive && playbackState == Player.STATE_ENDED) {
                    // impl-live-end-page：直播流正常结束（媒体源耗尽触底）→ 房间状态
                    // 确认后进入结束页（官方 0x7f0c0192）。vipPreviewActive 仅 VOD 试看
                    // 态置位，与直播互斥，分支序无冲突。网络错误走 onPlayerError（非
                    // ENDED）→ 不进本分支；EOF 误判（CDN 断流）由房间信息确认兜底。
                    onLiveStreamEnded();
                } else if (playbackState == Player.STATE_BUFFERING && !previewShowing) {
                    showLoadingOverlay(null);
                } else if (playbackState == Player.STATE_READY) {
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
                    if (wasLoading || player.isPlaying()) {
                        hideState();
                        if (wasLoading) {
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

    /**
     * 播放入口：普通视频 bvid → view → cid → 清晰度路由；
     * 会员专享 ep_id → pgc 播放接口。
     */
    private void startPlaybackFlow() {
        // fix-stall-respect-pause：新内容起播=新的播放意图，复位用户暂停标志
        // （否则上一内容的暂停会错误压制新内容的自动起播）
        userPaused = false;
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
                showPreview(data);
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
                        // OGV 批：缓存季详情（「视频简介」浮层数据源：season_title/cover/
                        // rating/styles/evaluate）。在空剧集早退之前缓存——episodes 为空
                        // 不妨碍简介浮层展示区评/风格/封面。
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
                        currentEpisodeIndex = locatePgcEpisode(eps);
                        android.util.Log.i(TAG, "pgc episodes loaded: season=" + fetchSeason
                                + " count=" + eps.size() + " current=" + currentEpisodeIndex);
                        // 仅在选集 tab（selectedTab==0）时构建/刷新芯片：buildPgcEpisodeChips 会
                        // 清列表并隐藏空态文案（tvEpisodeEmpty），晚到数据否则会用剧集芯片覆盖
                        // 「系列/花絮」空态（纯视觉错位）。跳过时数据已缓存 pgcEpisodes，
                        // 用户切回选集 tab 时由 toggleEpisodePanel 打开分支重建并复用同一数据源。
                        // focusPgcEpisodeChip 必须只在控制条可见且选集面板真实展示时调用：
                        // requestFocus 不校验祖先可见性，晚到数据会把焦点抢到隐藏芯片上
                        // （bottomBar/面板被收后 episodePanel.getVisibility() 仍为 VISIBLE），
                        // 导致 isEpisodePanelFocusInside 误判、全屏按键（LEFT/RIGHT 快进快退、
                        // DOWN 唤控制条、BACK 退出）被吞。selectedTab==0 门控保留：
                        // 用户已在系列/花絮 tab 时不强行弹面板、不抢焦点。
                        if (selectedTab == 0) {
                            buildPgcEpisodeChips();
                        }
                        if (menuVisible && episodePanel != null
                                && episodePanel.isShown() && selectedTab == 0) {
                            focusPgcEpisodeChip();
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
     * 普通视频清晰度路由：
     * ≥1080P 且大会员 → DASH（fnval=4048）合并音视频；否则 durl。
     * DASH 失败回退 durl 720P 并提示。
     */
    private void requestPlaybackUrl(long cid) {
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
                    if (playData == null) {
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
                actualQualityQn = actual; // 会话级回写实际生效档（三处标签经 displayQuality() 读取）
                qualityView.setText(Prefs.qualityLabel(actual));
                // audit-quality-silent 方案 A：源封顶钳回提示——实际生效档<请求档时
                // 给出明确反馈（旧行为：标签静默改写回低档、全程无提示，用户以为
                // 切换生效）。关键提示走 Critical 通道绕 3s 同文案去重。
                if (actual < requestedQn) {
                    showCenterHintCritical(qualitySourceCappedHint(actual));
                }
                String[] sel = applyLineSelection(url, backupUrlOf(playData, url));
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
                qualityView.setText(Prefs.qualityLabel(actual));
                // audit-quality-silent 方案 A：源封顶钳回提示（实际生效档<请求档）。
                if (actual < requestedQn) {
                    showCenterHintCritical(qualitySourceCappedHint(actual));
                }
                String[] sel = applyLineSelection(url, backupUrlOf(data, url));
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
                if (isVipRequiredReason(reason)) {
                    showVipRequired("该内容需要大会员，请登录大会员账号后观看");
                    return;
                }
                showError("获取播放地址失败：" + reason);
            }
        });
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
                qualityView.setText(Prefs.qualityLabel(actual));
                // audit-quality-silent 方案 A：源封顶钳回提示（实际生效档<请求档）。
                if (actual < requestedQn) {
                    showCenterHintCritical(qualitySourceCappedHint(actual));
                }
                String[] sel = applyLineSelection(url, backupUrlOf(data, url));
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
     * 面板 ✓ / 底栏标签 / 右上角标签三处统一走本方法，保证与「实际生效档」一致；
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
     * 选流规则：视频取不高于请求清晰度的最高档，同档优先 avc1（codecId=7，
     * TV 硬解兼容最好，hvc1/av01 部分设备不支持）；音频取码率最高。
     *
     * @param pick 调用方 {@link #pickDashVideo} 的结果（只选流一次、复用同一结果，
     *             不再重复调用 pickDashVideo——交错请求下两次选流可能不一致）。
     */
    private void prepareDash(Models.PlayurlData data, DashPickResult pick) {
        if (player == null || dataSourceFactory == null || data == null) {
            return;
        }
        Models.DashVideo v = pick != null ? pick.video : null;
        Models.DashAudio a = pickDashAudio(data.dash);
        if (v == null || a == null) {
            // 理论上调用前已检查，双保险：回退 durl
            if (epId <= 0 && currentCid > 0) {
                fallbackToDurl(currentCid, "DASH 选流失败");
            } else {
                showError("DASH 流解析失败");
            }
            return;
        }
        stallTicks = 0;
        bufferingTicks = 0;
        lastPosition = -1;
        currentUrl = v.base_url;
        fallbackUrl = null; // DASH 无备用切换，停滞时走重新拉取
        boolean downgraded = pick != null && pick.downgraded;
        boolean rejected = pick != null && pick.rejected;
        boolean sourceCapped = pick != null && pick.sourceCapped;
        // 实际生效档（audit-quality-silent 方案 A/缺陷2路径②）：DASH 以实际被
        // prepare 的选中轨 id 为准——硬解降档时 data.quality 仍是服务端高档位值，
        // 旧口径标签会高于真实解码档；v.id 无效时回退 data.quality，再回退请求档。
        int actual = v.id > 0 ? v.id : (data.quality > 0 ? data.quality : requestedQn);
        android.util.Log.i(TAG, "prepare DASH requestedQn=" + requestedQn
                + " actual=" + data.quality + " video(id=" + v.id + ",codecid=" + v.codecid
                + ",codecs=" + v.codecs + ") audio(id=" + a.id + ",codecs=" + a.codecs + ")"
                + " hwCaps=" + hwCapsDesc(hwVideoCapsCache)
                + " hwDowngrade=" + downgraded + " hwSoftwareFallback=" + rejected);
        if (rejected) {
            // 候选 DASH 轨全都不可硬解：照常软解播放 legacyBest（不回退 durl——
            // 设备本无硬解时降档毫无收益），胶囊提示原因。
            // 注：strings_player.xml 不在本批写范围、不新增资源，复用既有
            // player_fix_quality_dash_fallback（语义可接受：%s 为原因位；
            // 文案尾缀「已回退 720P」对本场景不准确，属既有文案复用的已知局限）。
            showCenterHint(getString(R.string.player_fix_quality_dash_fallback,
                    "设备不支持该编码硬解，已使用软解播放"));
        } else if (downgraded) {
            // 因设备无硬解能力降档：复用既有回退胶囊提示（字符串含 %s 原因位）。
            showCenterHint(getString(R.string.player_fix_quality_dash_fallback,
                    "设备不支持该编码硬解"));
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
                        .createMediaSource(MediaItem.fromUri(v.base_url));
        ProgressiveMediaSource audioSource =
                new ProgressiveMediaSource.Factory(dataSourceFactory)
                        .createMediaSource(MediaItem.fromUri(a.base_url));
        player.setMediaSource(new MergingMediaSource(videoSource, audioSource));
        player.prepare();
        // fix-stall-respect-pause：与 prepareSource 同语义——DASH/PGC 停滞重取路径
        // 落在本方法，用户手动暂停后同样不得自动续播；未暂停则照旧起播（自愈不变）。
        if (userPaused) {
            player.setPlayWhenReady(false);
            android.util.Log.i(TAG, "prepareDash: user paused, keeping paused after "
                    + "source (re)load");
        } else {
            player.setPlayWhenReady(true);
        }
        scheduleSelectedFormatLog(); // 一次性打印实际解析格式，TV 侧定性硬解
        actualQualityQn = actual; // 会话级回写实际生效档（三处标签经 displayQuality() 读取）
        qualityView.setText(Prefs.qualityLabel(actual));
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
        /** true = 旧选择不可硬解、被过滤降到更低档（供 prepareDash 胶囊提示）。 */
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

        DashPickResult(@Nullable Models.DashVideo video, boolean downgraded,
                       boolean rejected, boolean sourceCapped) {
            this.video = video;
            this.downgraded = downgraded;
            this.rejected = rejected;
            this.sourceCapped = sourceCapped;
        }
    }

    /**
     * 选视频轨：不高于请求清晰度的最高档；同档优先 avc1，再比码率。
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
            return new DashPickResult(null, false, false, false);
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
            if (legacyBest == null || betterVideo(v, legacyBest)) {
                legacyBest = v;
            }
            if (hwFilter && !isHwSupported(capBitOfVideo(v), caps)) {
                continue; // 设备无硬解能力：跳过（仅 caps != 0 时才会走到这里）
            }
            if (best == null || betterVideo(v, best)) {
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
                return new DashPickResult(legacyBest, false, true, false);
            }
            return new DashPickResult(null, false, false, false);
        }
        // 旧选择不可硬解、被过滤降到更低档（best ⊆ 候选，legacyBest 为候选最优，
        // best.id 更小即真实降档；同档 codec 替换不提示）
        boolean downgraded = legacyBest != null && best.id < legacyBest.id;
        // 源封顶判定（audit-quality-silent 方案 A）：选中轨低于请求档且非硬解降档
        // ——legacyBest 同为封顶档（无请求档轨）即纯源封顶；rejected 分支不置位
        // （其成因提示更具体，源封顶信息由 actual 标签体现）。
        boolean sourceCapped = best.id < requestedQn && !downgraded;
        return new DashPickResult(best, downgraded, false, sourceCapped);
    }

    private static boolean betterVideo(Models.DashVideo a, Models.DashVideo b) {
        if (a.id != b.id) {
            return a.id > b.id;
        }
        // 同清晰度优先 H.264/avc1：TV/低端设备硬解兼容最好（hvc1/av01 部分不支持）
        boolean aAvc = isAvc1(a);
        boolean bAvc = isAvc1(b);
        if (aAvc != bAvc) {
            return aAvc;
        }
        return a.bandwidth >= b.bandwidth;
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

    /** durl 的备用地址（与主地址不同才返回，用于 CDN 停滞时切换）。 */
    @Nullable
    private static String backupUrlOf(Models.PlayurlData data, String mainUrl) {
        if (data == null || data.durl == null || data.durl.isEmpty()) {
            return null;
        }
        Models.Durl d = data.durl.get(0);
        if (d == null || d.backup_url == null) {
            return null;
        }
        for (String u : d.backup_url) {
            if (!TextUtils.isEmpty(u) && !u.equals(mainUrl)) {
                return u;
            }
        }
        return null;
    }

    /** 线路选择（设置面板「线路」行）：备用线路 → 备用地址作主地址，原主地址降级为备。 */
    private String[] applyLineSelection(String url, String backupUrl) {
        if (PlayerSettingsPanel.getLineIndex(this) == 1 && !TextUtils.isEmpty(backupUrl)) {
            return new String[]{backupUrl, url};
        }
        return new String[]{url, backupUrl};
    }

    /** 装载媒体源并起播；记录主/备地址供停滞切换。HLS（.m3u8）走 HlsMediaSource。 */
    private void prepareSource(String url, @Nullable String backupUrl) {
        if (player == null || dataSourceFactory == null) {
            return;
        }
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
        // impl-live-info-block：加载/错误/受限态（菜单关）两栏收起 = 叠层隐藏态达成
        // → 直播形态信息块按选项 B 恢复可见（官方 persistent widget 不随状态叠层
        // 隐藏；VOD/PGC 恒 GONE 无感）。
        syncLiveInfoBlockVisibility();
    }

    private void showError(String message) {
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
                prepareSource(backup, null);
            } else if (stallRetries < 2) {
                // MP4 playurl 常无 backup_url；CDN 边缘调度按请求随机，重新拉取
                // playurl 有机会换到健康节点（本环境实测部分边缘节点会停滞）
                stallRetries++;
                android.util.Log.w(TAG, "playback stalled, no backup; refetch playurl (attempt "
                        + stallRetries + ")");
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
     * 分支「UP 交回系统、不动作」同语义）。!ogvDetailOpen/!shareOpen/!watchPhoneOpen
     * 守卫镜像 onKeyDown 分支序（OGV 简介/分享面板/用手机看面板先于 dmSettingsOpen
     * 且与其互斥；设置面板在
     * overlay 打开期间恒 open，dmSettingsOpen 分支须先于它——与 onKeyDown 既有次序一致）。
     */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int keyCode = event.getKeyCode();
        if (dmSettingsOpen && !ogvDetailOpen && !shareOpen && !watchPhoneOpen && !tvLoginDialogOpen
                && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                activateDmOption();
            }
            return true;
        }
        if ((keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)
                && isOkRoutedToActivity()) {
            handleOkKey(event);
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    /** OK 是否应由 Activity 路由（播/暂）：无菜单/面板/预览/错误态且播放器就绪。 */
    private boolean isOkRoutedToActivity() {
        if (ogvDetailOpen) {
            return false; // OGV 简介浮层：模态，OK 不触发播/暂（onKeyDown 分支吞键）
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
        // OGV「视频简介」浮层打开（官方 OgvDetailDialog A1() 键监听等价）：
        // ↑↓ = ACTION_DOWN 时 smoothScrollBy(∓32px→21.33dp) 滚动简介（官方步长 px_60
        // (0x7f0703e8)：1920 桶 60px / 1024 桶 32px，仅 ACTION_DOWN 消费，重复键也吞掉
        // 防冒泡）；BACK/MENU 关闭（MENU 吞 UP 防误触
        // 弹幕开关，同选项面板语义）；其余键（OK/←→/媒体键）一律吞掉——浮层模态，
        // 打开期间不暂停播放、不 seek、不触发播/暂（官方 FullScreenDialog 不触碰播放态）。
        if (ogvDetailOpen) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_DPAD_UP:
                    if (event.getAction() == KeyEvent.ACTION_DOWN && ogvDetailDescScroll != null) {
                        ogvDetailDescScroll.smoothScrollBy(0, -canvasPx(32));
                    }
                    return true;
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    if (event.getAction() == KeyEvent.ACTION_DOWN && ogvDetailDescScroll != null) {
                        ogvDetailDescScroll.smoothScrollBy(0, canvasPx(32));
                    }
                    return true;
                case KeyEvent.KEYCODE_BACK:
                    closeOgvDetailDialog();
                    return true;
                case KeyEvent.KEYCODE_MENU:
                    closeOgvDetailDialog();
                    menuKeySwallowUp = true;
                    return true;
                default:
                    return true; // 模态吞键：防 OK/←→ 误触播/暂与快进快退
            }
        }
        // impl-share「分享」面板打开（模态，同 OGV 浮层键语义）：BACK/MENU 关闭
        // （焦点回「分享」菜单项，closeShareDialog）；MENU 吞 UP 防误触弹幕开关
        // （同选项面板/OGV 浮层语义）；其余键（OK/←→/媒体键）一律吞掉——面板期间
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
        // 弹幕开关（同选项面板/OGV 浮层/分享语义）；其余键（OK/←→/媒体键）一律吞掉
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
        // 误触弹幕开关（同分享/OGV 语义）；←→↑↓ 显式在「去登录」/「稍后」间切焦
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
        // closeDanmakuSettingsOverlay）；MENU 吞 UP 防误触弹幕开关（同分享/OGV 语义）；其余键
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
        // 设置面板打开：按键全部路由给面板（↑↓ 选行 / ←→ 调整 / OK 确认 / BACK 逐层关 / MENU 关）。
        // 修复旧 bug「OK/DOWN/MENU 唤不出面板」：面板现在有显式入口（5 键菜单/图标行「设置」项 OK），
        // 且控制条隐藏时 DOWN 唤出控制条、MENU 长按唤出控制条。
        if (settingsPanel != null && settingsPanel.isOpen()) {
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
        // 不会抢走面板内的左右键）、OK 由焦点芯片消费（点击切集）；UP 确定性回 tab 行；
        // BACK 仅关面板、焦点回「选集」tab。
        if (isEpisodePanelFocusInside()) {
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                episodePanel.setVisibility(View.GONE);
                if (btnTabEpisodes != null) {
                    btnTabEpisodes.requestFocus();
                }
                return true;
            }
            // P2-⑦：面板内 UP 回 tab 行——旧实现交框架几何焦点搜索，落点依赖面板/tab 行
            // 几何关系；现显式 requestFocus btnTabEpisodes（失败再落回默认焦点搜索）。
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP
                    && btnTabEpisodes != null && btnTabEpisodes.isShown()
                    && btnTabEpisodes.requestFocus()) {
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
                    if (!(isEpisodePanelShown() && isFocusOnTabRow() && focusEpisodeChipEntry())) {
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
            if (menuVisible || previewShowing || optionPanelOpen || ogvDetailOpen || shareOpen
                    || watchPhoneOpen || tvLoginDialogOpen || dmSettingsOpen || liveEndedPageShowing
                    || (settingsPanel != null && settingsPanel.isOpen())) {
                // 菜单条目/预览按钮/选项面板/OGV 简介浮层/分享面板/TV 登录引导面板/
                // 弹幕设置 overlay/结束页终态/设置面板：DOWN 已被路由，UP 交回系统
                // （防终态/面板期间 OK-UP 误触播/暂；结束页 OK 由焦点条目消费，
                // 见 isOkRoutedToActivity；TV 登录面板 OK 由焦点按钮消费）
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
        boolean newIsLive = TYPE_LIVE.equals(newType) || newLiveRoomId > 0;
        boolean changed = newIsLive != isLive
                || (newIsLive && newLiveRoomId != roomId)
                || (!newIsLive && !TextUtils.isEmpty(newBvid) && !newBvid.equals(bvid))
                || (newEpId > 0 && newEpId != epId);
        if (!changed) {
            return;
        }
        android.util.Log.i(TAG, "onNewIntent: live=" + newIsLive + ", room=" + newLiveRoomId
                + ", bvid=" + newBvid + ", ep=" + newEpId);
        isLive = newIsLive;
        roomId = newLiveRoomId;
        bvid = newBvid;
        epId = newEpId;
        // PGC 选集复位：清旧季剧集列表、收起面板（新内容由 startPlaybackFlow 按新 season_id 重拉）
        seasonId = newSeasonId;
        pgcEpisodes = null;
        pgcEpisodesLoadedSeason = 0;
        pgcEpisodesFetching = false;
        // OGV 批：切内容复位季详情缓存并关闭「视频简介」浮层（旧内容数据不得残留）
        pgcSeasonDetail = null;
        pgcTopScore = 0;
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
        if (ogvDetailOpen) {
            ogvDetailOpen = false;
            ogvDetailReturnFocus = null;
            if (ogvDetailOverlay != null) {
                ogvDetailOverlay.setVisibility(View.GONE);
            }
            clearActivityFocus();
        }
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
        if (episodePanel != null) {
            episodePanel.setVisibility(View.GONE);
        }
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
        // P2-6：切内容重置在线人数态（旧内容行隐藏；新 cid 起播后重新拉取）
        vodOnlineFetchedCid = -1;
        if (tvPlayerOnline != null) {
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
            liveDanmakuOverlay.setVisibility(View.GONE); // 聊天列表默认关，控制条再开启
        }
        if (btnIconChatlist != null) {
            btnIconChatlist.setVisibility(isLive ? View.VISIBLE : View.GONE);
        }
        // impl-live-menu：切内容（直播 ⇄ VOD/PGC 互切）同步应用菜单形态——新形态先于
        // 菜单收起路径生效：menuVisible 时下方 hideMenu() 收起旧菜单并清焦，不会出现
        // 焦点残留到已 GONE 项；showMenu 默认焦点=进度条（直播形态进度行 GONE →
        // menuDefaultFocusTarget 兜底首个可见菜单项=行1 弹幕，fix-menu-default-seekbar）。
        applyMenuVisibilityForContent();
        updateChatlistLabel();
        String title = intent.getStringExtra(EXTRA_TITLE);
        if (!TextUtils.isEmpty(title)) {
            titleView.setText(title);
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
        startPlaybackFlow();
    }

    /** “去登录”登录成功返回：重建播放器（数据源带上 Cookie）并续播。 */
    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_LOGIN || resultCode != RESULT_OK) {
            return;
        }
        android.util.Log.i(TAG, "login ok via vip prompt: rebuilding player with cookie");
        if (player != null) {
            if (playerView != null) {
                playerView.setPlayer(null);
            }
            player.release();
            player = null;
        }
        buildPlayer();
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
        // impl-live-end-page：结束页态下从直播广场返回（结束页「直播广场」钮跳转，
        // 未置 liveSquareReturnFocusPending——菜单钮 GONE 非来源）→ 焦点收回结束页
        // 首个可聚焦项（直播广场钮），保证 OK 有确定消费者。
        if (liveEndedPageShowing) {
            placeLiveEndFocus();
        }
    }

    @Override
    protected void onPause() {
        // 进入后台：暂停播放并释放音频焦点，杜绝后台出声；弹幕同步停帧
        if (danmakuView != null) {
            danmakuView.setPaused(true);
        }
        // 直播弹幕 WS：退到后台即断开（不重连，省电/防风控）；回前台由 onResume 恢复
        closeLiveDanmakuConnection();
        // H-1：退后台前保存续播点（本地历史进度条/「看到第X集」数据源）
        recordLocalHistory();
        pauseForLifecycle("onPause");
        abandonAudioFocus();
        super.onPause();
    }

    @Override
    protected void onStop() {
        // 兜底：确保进入后台时已暂停（onPause 已处理，双保险）。
        // 回到前台不自动续播，由用户按 OK 恢复，避免自动重播循环
        pauseForLifecycle("onStop");
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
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
        if (player != null) {
            if (playerView != null) {
                playerView.setPlayer(null);
            }
            // impl-4k-stutter-hint：摘除掉帧统计监听（tick 已由上方
            // removeCallbacksAndMessages(null) 清除；release 后不再有误投递风险）
            player.removeAnalyticsListener(stutterAnalyticsListener);
            player.release();
            player = null;
        }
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
     * H-1（fix-live-follow-hist 整合）：本地观看历史记录（未登录时历史页由
     * {@link LocalHistoryStore} 渲染——官方 off_histfav.xml 未登录态=登录覆盖层+本地历史卡）。
     *
     * <p>调用时机：真实起播/恢复播放（onIsPlayingChanged）、退后台（onPause）、
     * 退出播放器（onDestroy，player.release 之前）。同 bvid#cid 去重置顶，
     * 重复调用仅刷新 viewAt/progress，无副作用。</p>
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
        e.progress = player != null ? player.getCurrentPosition() / 1000L : 0;
        long durMs = player != null ? player.getDuration() : 0;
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

    /** 弹幕总开关（MENU 短按/菜单项/设置面板「弹幕开关」行同路径；会话内记忆，不持久化）。 */
    private void setDanmakuEnabled(boolean enabled) {
        danmakuEnabled = enabled;
        if (danmakuView != null) {
            // VOD：滚动飞行弹幕开/关；直播：飞行弹幕开/关（墙上时钟模式同样受此开关控制）
            danmakuView.setEnabled(danmakuEnabled);
        }
        // 直播模式：聊天列表独立由「弹幕列表」开关控制（默认关），此处只同步可见性
        if (isLive && liveDanmakuOverlay != null) {
            liveDanmakuOverlay.setVisibility(danmakuEnabled && liveChatListEnabled
                    ? View.VISIBLE : View.GONE);
            if (!danmakuEnabled) {
                liveDanmakuOverlay.clear();
            } else if (liveChatListEnabled && liveDanmakuWanted) {
                startLiveDanmaku(); // 关闭期间可能已断连，重新拉起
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
                public void onLineChanged(int line) {
                    showHint(getString(R.string.player_hint_line_switched, getString(
                            line == 0 ? R.string.player_line_main : R.string.player_line_backup)));
                    if (!isLive && !previewShowing && currentCid > 0) {
                        restartPlayback(); // 线路变更：按新线路重取地址
                    }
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
            };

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
     * 分组/选项映射（功能等价迁移原 level-1 九行，Prefs 键不变）：
     *  G0 弹幕开关（desc）→ 开启弹幕 checkbox（会话态 danmakuEnabled）
     *  G1 不透明度（desc）→ 100%/80%/60%/40% radio（Prefs dm_opacity）
     *  G2 字号（desc）→ 小/中/大 radio（Prefs dm_font_step）
     *  G3 显示区域（desc）→ 1/4屏/半屏/全屏 radio（Prefs dm_area）
     *  G4 速度（desc）→ 慢/适中/快 radio（Prefs dm_speed_step）
     *  G5 按类型屏蔽（desc）→ 滚动/顶部/底部/彩色 checkbox（Prefs dm_type_mask 位）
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

        addDmGroup(getString(R.string.player_dm_overlay_grp_switch),
                getString(R.string.player_dm_overlay_grp_switch_desc),
                DM_SET_SWITCH, DM_KIND_CHECKBOX,
                new int[]{0},
                new String[]{getString(R.string.player_dm_overlay_opt_enable)});

        String[] opacityLabels = new String[DM_OPACITY_OPTIONS.length];
        for (int i = 0; i < DM_OPACITY_OPTIONS.length; i++) {
            opacityLabels[i] = DM_OPACITY_OPTIONS[i] + "%";
        }
        addDmGroup(getString(R.string.player_dm_overlay_grp_opacity),
                getString(R.string.player_dm_overlay_grp_opacity_desc),
                DM_SET_OPACITY, DM_KIND_RADIO, DM_OPACITY_OPTIONS, opacityLabels);

        addDmGroup(getString(R.string.player_dm_overlay_grp_font),
                getString(R.string.player_dm_overlay_grp_font_desc),
                DM_SET_FONT, DM_KIND_RADIO,
                new int[]{0, 1, 2},
                new String[]{getString(R.string.player_dm_font_small),
                        getString(R.string.player_dm_font_mid),
                        getString(R.string.player_dm_font_big)});

        addDmGroup(getString(R.string.player_dm_overlay_grp_area),
                getString(R.string.player_dm_overlay_grp_area_desc),
                DM_SET_AREA, DM_KIND_RADIO,
                new int[]{0, 1, 2},
                new String[]{getString(R.string.player_dm_area_quarter),
                        getString(R.string.player_dm_area_half),
                        getString(R.string.player_dm_area_full)});

        addDmGroup(getString(R.string.player_dm_overlay_grp_speed),
                getString(R.string.player_dm_overlay_grp_speed_desc),
                DM_SET_SPEED, DM_KIND_RADIO,
                new int[]{0, 1, 2},
                new String[]{getString(R.string.player_dm_speed_slow),
                        getString(R.string.player_dm_speed_mid),
                        getString(R.string.player_dm_speed_fast)});

        addDmGroup(getString(R.string.player_dm_overlay_grp_type),
                getString(R.string.player_dm_overlay_grp_type_desc),
                -1, DM_KIND_CHECKBOX, // 类型组：各行独立位，逐行覆写 settingId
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
    private void addDmGroup(String title, String desc, int settingId, int kind,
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
            addDmOptionRow(values.length > i ? values[i] : 0, kind, labels[i],
                    settingId >= 0 ? settingId : typeSettingIdForBit(values[i]),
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
        danmakuView.setOpacityPercent(Prefs.getDanmakuOpacity());
        danmakuView.setFontScalePercent(fontScales[fontStep]);
        danmakuView.setDisplayArea(Prefs.getDanmakuDisplayArea());
        danmakuView.setSpeedFactor(speedFactors[speedStep]);
        danmakuView.setTypeMask(Prefs.getDanmakuTypeMask());
        android.util.Log.i(TAG, "danmaku settings applied: opacity="
                + Prefs.getDanmakuOpacity() + ", fontStep=" + fontStep
                + ", area=" + Prefs.getDanmakuDisplayArea()
                + ", speedStep=" + speedStep + ", typeMask=0x"
                + Integer.toHexString(Prefs.getDanmakuTypeMask()));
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

    /** 直播「弹幕列表」开关（默认关）：开=右下聊天列表可见并拉起 WS。 */
    private void toggleChatList() {
        if (!isLive) {
            return;
        }
        liveChatListEnabled = !liveChatListEnabled;
        if (liveDanmakuOverlay != null) {
            liveDanmakuOverlay.setVisibility(liveChatListEnabled && danmakuEnabled
                    ? View.VISIBLE : View.GONE);
            if (!liveChatListEnabled) {
                liveDanmakuOverlay.clear();
            }
        }
        if (liveChatListEnabled && liveDanmakuWanted && danmakuEnabled) {
            startLiveDanmaku(); // 关闭期间可能已断连，重新拉起
        }
        updateChatlistLabel();
        showHint(getString(liveChatListEnabled ? R.string.player_hint_chatlist_on
                : R.string.player_hint_chatlist_off));
        android.util.Log.i(TAG, "chat list toggled: "
                + (liveChatListEnabled ? "on" : "off"));
    }

    /** 弹幕列表开关状态：图标行「弹幕列表」槽以透明度表状态（开=1.0 关=0.5）。 */
    private void updateChatlistLabel() {
        if (btnIconChatlist != null) {
            btnIconChatlist.setAlpha(liveChatListEnabled ? 1f : 0.5f);
        }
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
            // 源封顶钳回后不再停留请求档，与面板 ✓ / 右上角标签一致；起播前回退请求偏好。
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
        updateChatlistLabel();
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
        if (liveDanmakuOverlay != null && danmakuEnabled && liveChatListEnabled) {
            liveDanmakuOverlay.setVisibility(View.VISIBLE);
        }
        LiveDanmakuClient client = new LiveDanmakuClient(new LiveDanmakuClient.Callback() {
            @Override
            public void onConnected() {
                liveDanmakuErrorShown = false;
                android.util.Log.i(TAG, "live danmaku connected room=" + roomId);
            }

            @Override
            public void onDanmaku(String text, String user, int color, long tsMs) {
                // 兼容回落路径：默认只喂聊天列表（飞行弹幕走 onDanmakuEx）
                if (liveDanmakuOverlay != null && liveChatListEnabled && danmakuEnabled) {
                    liveDanmakuOverlay.addDanmaku(text, user, color);
                }
                // impl-live-chat-column：右侧聊天列（同 overlay 口径喂同一条流；
                // 当前 client 仅回调 onDanmakuEx，此路径为兼容保留，与 overlay 对称）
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
                // 聊天列表（可选，默认关）：右下列表
                if (liveDanmakuOverlay != null && liveChatListEnabled && danmakuEnabled) {
                    liveDanmakuOverlay.addDanmaku(text, user, color);
                }
                // impl-live-chat-column：右侧聊天列（官方 persistent 装饰，独立于
                // 「弹幕列表」开关 liveChatListEnabled——两者分工见 REPORT）。门控：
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

    /** 显示底部控制条（官方 GM-040）：图标行+进度行+6键菜单行（含「三连」FAIL#8）+分段计时+按键提示+剧集tab。 */
    private void showMenu() {
        menuVisible = true;
        updateMenuLabels();
        // audit-player-menu-parity P1：菜单打开即静默刷新互动状态（同一 aid 只拉一次，
        // 见 refreshInteractionState 的 interactStateAid 防重）；登录前/状态未达时
        // 文案保持默认（点赞/投币/收藏），首次点击或状态到达后切换为已点赞/已收藏等。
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
        // impl-live-info-block：菜单打开 → 信息块 GONE（选项 B：与底栏菜单行
        // 几何零冲突；menuVisible 已置 true，syncLiveInfoBlockVisibility 据此收起）
        syncLiveInfoBlockVisibility();
        showOverlay();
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
        View[][] rows = new View[][]{menuRowItems, menuRow2Items};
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
        clearActivityFocus(); // 确保后续 OK 不被焦点条目截获、能到 Activity（播/暂）
        // impl-live-info-block：菜单关闭 + bottomBar 已 GONE → 叠层隐藏态达成，
        // 直播形态信息块恢复可见（选项 B；VOD/PGC 恒 GONE 无感）
        syncLiveInfoBlockVisibility();
        scheduleOverlayHide();
        android.util.Log.i(TAG, "menu hidden");
    }

    // ---------------------------------------------------------------- impl-live-menu：内容形态菜单分化

    /**
     * 按内容形态应用底栏菜单项可见性（官方双形态架构：VOD/PGC = detail_common_v159_ogv/_ugc
     * 两行菜单；直播 = common_live_v2/_square，note #474）。
     * - 直播：仅保留 弹幕/清晰度/设置/直播广场。点赞/投币/收藏/三连/视频简介/分享（行1）与
     *   下一集/倍速（行2）GONE——官方直播底栏（35 弹幕/40 开播提醒/41 直播广场/8 清晰度/
     *   51 用手机看/46 更多）无任何互动项，此前直播下点击这些项只会触发 interactContentGate
     *   「当前内容暂不支持该操作」提示；GONE 项由既有焦点机制自动跳过（focusMenuButton/
     *   moveMenuFocusVertical 的 VISIBLE 校验、recoverMenuFocus 的 isShown 校验），行内
     *   LEFT/RIGHT 环形只在可见项间转；showMenu 默认焦点=进度条，直播形态进度行 GONE →
     *   menuDefaultFocusTarget 兜底首个可见菜单项（互动行优先=行1 弹幕，与旧默认一致）。
     * - VOD/PGC：完全复原既有两行菜单（直播广场项 GONE），行为与改动前逐字节一致。
     * 「设置」为我方增项：官方直播底栏无此项，因更实用而保留（非官方 1:1，见任务报告）。
     * 已知缺口（本轮不做，需 TV 鉴权/手机端配合）：用手机看（type 51）、
     * 举报（type 47，官方置于「更多」46 子菜单）。开播提醒（type 40）见
     * impl-live-booking（btnMenuLiveBooking，官方语义 = 关注/取关主播）。
     * 调用点：onCreate 起播前（含错误态早退分支之前）/ onNewIntent 切内容 /
     * startLiveFlow（直播流重连/重取：restartPlayback 切清晰度、错误态重试均重入）。
     */
    private void applyMenuVisibilityForContent() {
        // 行1（互动行）：直播形态仅留弹幕（弹幕本身两形态均可用，不动）。
        setMenuButtonVisible(btnMenuLike, !isLive);
        setMenuButtonVisible(btnMenuCoin, !isLive);
        setMenuButtonVisible(btnMenuFav, !isLive);
        setMenuButtonVisible(btnMenuTriple, !isLive);
        setMenuButtonVisible(btnMenuDetail, !isLive);
        // impl-share：分享（官方 type=44）与 detail 同形态门控——官方分享在 VOD/PGC
        // 底栏（detail_common_v159），直播底栏（common_live_v2）无此项；直播下 GONE。
        setMenuButtonVisible(btnMenuShare, !isLive);
        // 行2（播控行）：直播形态隐藏 下一集/倍速、显示 直播广场
        // （清晰度/设置两形态均可用，不动）。
        setMenuButtonVisible(btnMenuNext, !isLive);
        setMenuButtonVisible(btnMenuSpeed, !isLive);
        setMenuButtonVisible(btnMenuLiveSquare, isLive);
        // impl-watch-on-phone：用手机看（官方 common_live_v2 type=51）仅直播且房间号
        // 可用可见——roomId<=0（错误态/缺参）时无可编码链接，GONE（与开播提醒同治理：
        // GONE 项由既有焦点机制跳过，不占焦点位）。VOD/PGC 恒 GONE。
        setMenuButtonVisible(btnMenuWatchPhone, isLive && roomId > 0);
        // impl-follow-tv-auth：追番（官方菜单项 50/48）仅 PGC 可追形态显示——非直播
        // 且 epId>0 且 seasonId>0（season_id 是 /x/tv/follow/* 必填参数，缺失无从
        // 追起；门槛与 schedulePgcEpisodeFetch 一致）。VOD/直播 GONE——GONE 项由既有
        // 焦点机制自动跳过（focusMenuButton/moveMenuFocusVertical 的 VISIBLE 校验、
        // recoverMenuFocus 的 isShown 校验，与 直播广场/下一集 同构），不占焦点位。
        // 换内容复位（followState/防重入/文案）见 onNewIntent 复位段——本方法只管
        // 显隐，与 like/coin/fav 行的形态门控职责划分一致。
        setMenuButtonVisible(btnMenuFollow, !isLive && epId > 0 && seasonId > 0);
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
    }

    /** 菜单项可见性小助手：null 守卫（布局损坏兼容），与 setClick 同风格。 */
    private static void setMenuButtonVisible(View v, boolean visible) {
        if (v != null) {
            v.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    /**
     * impl-live-info-block：直播形态 UI 收口（applyMenuVisibilityForContent 尾部调用，
     * 三调用点 onCreate/onNewIntent/startLiveFlow 全覆盖）。
     * - 直播：VOD 控件泄漏收口——top_bar 整条 / player_progress_row / player_tab_row /
     *   player_key_hint / btn_icon_next / btn_icon_speed 置 GONE（官方直播页均无，
     *   REPORT §3.1 5559 实测泄漏；btn_icon_comment 为我方增项，保留，P3 偏离记录）。
     *   随后按选项 B 同步信息块显隐（syncLiveInfoBlockVisibility）。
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
            setMenuButtonVisible(playerProgressRow, true);
            setMenuButtonVisible(playerTabRow, true);
            setMenuButtonVisible(playerKeyHint, true);
            setMenuButtonVisible(btnIconNext, true);
            setMenuButtonVisible(btnIconSpeed, true);
            return;
        }
        // 直播：VOD 控件泄漏收口（官方直播页无顶栏/进度条/选集 tab/按键提示/下一集/倍速）
        setMenuButtonVisible(topBar, false);
        setMenuButtonVisible(playerProgressRow, false);
        setMenuButtonVisible(playerTabRow, false);
        setMenuButtonVisible(playerKeyHint, false);
        setMenuButtonVisible(btnIconNext, false);
        setMenuButtonVisible(btnIconSpeed, false);
        // impl-live-chat-column：右侧聊天列仅直播形态显示（官方 persistent 装饰，
        // 不随菜单开合收放——与左下信息块的选项 B 口径不同，见 REPORT）。z-order 在
        // 底栏之下（XML 紧跟 player_view）：菜单行/时间组（直播「● 直播中」）绘制于
        // 其上，无遮挡；全节点 focusable=false，焦点落点零变化。
        setMenuButtonVisible(liveChatColumn, true);
        // 信息块 + 底部遮光按选项 B 显隐（isLive && 菜单关 && 叠层隐藏 && 数据到达）
        syncLiveInfoBlockVisibility();
    }

    /**
     * impl-live-info-block：信息块显隐（选项 B，REPORT §5.2）。
     * 可见条件 = isLive && liveInfoLoaded（数据到达，防空块） && !menuVisible &&
     * 叠层隐藏（bottomBar 非 VISIBLE——菜单开/3s 叠层窗口期 bottomBar 均 VISIBLE）。
     * 官方 persistent(true) 常驻的对齐在阶段 2（选项 A）做；阶段 1 用本口径与底栏
     * 菜单行几何零冲突、焦点面零变化。VOD/PGC：show 恒 false → GONE→GONE no-op，
     * 行为与改动前一致。触点：applyLiveInfoBlockUi（三调用点）/ showMenu / hideMenu /
     * hideOverlay endAction / syncStateOverlayBars——全部 isLive 门控。
     */
    private void syncLiveInfoBlockVisibility() {
        if (liveInfoBlock == null) {
            return;
        }
        boolean overlayHidden = !menuVisible
                && (bottomBar == null || bottomBar.getVisibility() != View.VISIBLE);
        boolean show = isLive && liveInfoLoaded && overlayHidden;
        setMenuButtonVisible(liveInfoBlock, show);
        setMenuButtonVisible(vLiveTitleBg, show);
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
        if (ogvDetailOpen) {
            closeOgvDetailDialog();
        }
        if (dmSettingsOpen) {
            closeDanmakuSettingsOverlay();
        }
        if (commentPanel != null && commentPanel.isOpen()) {
            commentPanel.close();
        }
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
     * 结束页推荐卡激活（item_live_card CENTER 契约，与 LiveSquareActivity.playLive
     * 同语义）：singleTop 复用本 Activity 换房间（onNewIntent 复位段收口结束页）。
     * roomid 非法 → 提示不跳转（不做无响应点击）。
     */
    private void openLiveFromEndPage(LiveRoom room) {
        if (room == null || room.roomid <= 0) {
            showHint(getString(R.string.player_live_end_room_invalid));
            return;
        }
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
        if (now - lastExitBackHintAt <= EXIT_BACK_HINT_WINDOW_MS) {
            finish();
            return;
        }
        lastExitBackHintAt = now;
        showHint(getString(R.string.player_exit_back_hint));
    }

    // ---------------------------------------------------------------- 控制条焦点导航（图标行↔进度行↔菜单行↔tab行）

    // fix-player-seekbar-focus：行序 = 官方底栏几何序（官方 dump y：图标行 521 → 进度行 582
    // → 菜单行 634 → 剧集 tab 713）。进度行（单个 player_seek_bar，官方 unite_progress_bar
    // focusable=true）插入图标行与菜单行之间；P2-⑥：UP/DOWN 严格按行上下移动、不环绕
    // （首/末行边界保持不动）；进度行的 LEFT/RIGHT 由 seekbar 自身 OnKeyListener 消费为
    // 快进/快退（见 wireSeekBarFocusKeys），不进入行内移动。
    // audit-player-menu-parity P1：官方底栏为两行菜单（unite_menu_layout line 字段：
    // 行1 互动=弹幕/点赞/投币/收藏/三连/简介，行2 播控=下一集/清晰度/倍速/设置），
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
    /** 两行菜单行2（播控行）：下一集/清晰度/倍速/追番/设置/直播广场（ROW_MENU2 焦点行；
     * 追番仅 PGC 可追形态可见、直播广场仅直播可见，GONE 时导航自动跳过，见
     * applyMenuVisibilityForContent）。 */
    private View[] menuRow2Items;
    private View[] tabRowItems;

    private View[] rowItems(int row) {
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
        // 兜底：行内所有候选 requestFocus 均失败，用框架几何焦点搜索保证焦点移动。
        if (focusedUsable) {
            View target = focused.focusSearch(
                    direction < 0 ? View.FOCUS_LEFT : View.FOCUS_RIGHT);
            if (target != null && target != focused && target.isShown()) {
                target.requestFocus();
            }
        }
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
                btnIconSpeed, btnIconSettings, btnIconComment, btnIconChatlist};
        // fix-player-seekbar-focus：进度行 = 单个可聚焦进度条（官方 unite_progress_bar
        // focusable=true）。seekBar 为 null（布局损坏）时数组含 null 元素，moveMenuFocusVertical
        // 的 null 守卫 + recoverMenuFocus 兜底会跳过该行，不影响其余三行导航。
        progressRowItems = new View[]{seekBar};
        // audit-player-menu-parity P1：官方底栏两行菜单（line 字段）——行1 互动（上，
        // 邻进度行）弹幕/点赞/投币/收藏/三连/视频简介/分享（官方 type=44，impl-share 置
        // 行1 末尾）；行2 播控（下，邻 tab 行）下一集/清晰度/倍速/追番/设置。
        // 数组顺序 = 行内 LEFT/RIGHT 环形序 = XML nextFocus 链序，两者必须一致。
        // impl-follow-tv-auth：追番（官方菜单项 50/48）仅 PGC 可追形态可见——GONE 时
        // focusMenuButton（LEFT/RIGHT）与 moveMenuFocusVertical（UP/DOWN 进入行2）的
        // VISIBLE 校验自动跳过，不占焦点位（见 applyMenuVisibilityForContent）。
        menuRowItems = new View[]{btnMenuDanmaku, btnMenuLike, btnMenuCoin, btnMenuFav,
                btnMenuTriple, btnMenuDetail, btnMenuShare};
        // impl-live-menu：行2 追加「直播广场」（官方 common_live_v2 type=41；默认 GONE，
        // 仅直播形态 VISIBLE——applyMenuVisibilityForContent）。impl-live-booking：
        // 追加「开播提醒」（官方 common_live_v2 type=40；默认 GONE，仅直播且房间信息
        // 确认 live_status==1 VISIBLE——applyMenuVisibilityForContent）。
        // impl-watch-on-phone：追加「用手机看」（官方 common_live_v2 type=51；默认 GONE，
        // 仅直播且 roomId>0 VISIBLE——applyMenuVisibilityForContent），插入位置 =
        // 清晰度之后——官方直播菜单序 35弹幕/40开播提醒/41直播广场/8清晰度/51用手机看/
        // 46更多，51 紧跟 8 清晰度（46 更多我方无对应项）；「设置」为我方增项保留原位。
        // 数组顺序 = XML nextFocus 链序（下一集→清晰度→用手机看→倍速→追番→设置→
        // 开播提醒→直播广场→回下一集）= focusMenuButton 行内环形序，三者一致；
        // 直播形态 下一集/倍速/追番 GONE 被既有机制跳过，可见项环形 = 清晰度→用手机看
        // →设置→开播提醒→直播广场→清晰度（开播提醒未确认直播中时 GONE，环形 = 清晰度
        // →用手机看→设置→直播广场→清晰度；roomId<=0 时 用手机看 亦 GONE）；
        // PGC 形态 用手机看/开播提醒/直播广场 GONE，可见项环形 = 下一集→清晰度→倍速→
        // 追番→设置→回下一集（与改前一致）。
        menuRow2Items = new View[]{btnMenuNext, btnMenuQuality, btnMenuWatchPhone, btnMenuSpeed,
                btnMenuFollow, btnMenuSettings, btnMenuLiveBooking, btnMenuLiveSquare};
        tabRowItems = new View[]{btnTabEpisodes, btnTabSeries, btnTabExtras};

        wireSeekBarFocusKeys();

        setClick(btnIconNext, MENU_NEXT, "btn_icon_next");
        setClick(btnIconDanmaku, MENU_DANMAKU, "btn_icon_danmaku");
        setClick(btnIconQuality, MENU_QUALITY, "btn_icon_quality");
        setClick(btnIconSpeed, MENU_SPEED, "btn_icon_speed");
        setClick(btnIconSettings, MENU_SETTINGS, "btn_icon_settings");
        setClick(btnIconComment, MENU_COMMENT, "btn_icon_comment");
        setClick(btnIconChatlist, MENU_CHATLIST, "btn_icon_chatlist");

        setClick(btnMenuNext, MENU_NEXT, "btn_menu_next");
        setClick(btnMenuDanmaku, MENU_DANMAKU, "btn_menu_danmaku");
        setClick(btnMenuLike, MENU_LIKE, "btn_menu_like");
        setClick(btnMenuCoin, MENU_COIN, "btn_menu_coin");
        setClick(btnMenuFav, MENU_FAV, "btn_menu_fav");
        setClick(btnMenuQuality, MENU_QUALITY, "btn_menu_quality");
        setClick(btnMenuSpeed, MENU_SPEED, "btn_menu_speed");
        setClick(btnMenuFollow, MENU_FOLLOW, "btn_menu_follow");
        android.util.Log.i(TAG, "follow-trace: wire follow wired=" + (btnMenuFollow != null)
                + " hasListener=" + (btnMenuFollow != null && btnMenuFollow.hasOnClickListeners()));
        setClick(btnMenuSettings, MENU_SETTINGS, "btn_menu_settings");
        setClick(btnMenuTriple, MENU_TRIPLE, "btn_menu_triple");
        setClick(btnMenuDetail, MENU_DETAIL, "btn_menu_detail");
        setClick(btnMenuShare, MENU_SHARE, "btn_menu_share");
        setClick(btnMenuLiveSquare, MENU_LIVE_SQUARE, "btn_menu_live_square");
        // impl-live-booking：开播提醒（官方菜单项 40）——与结束页钮共用动作链
        setClick(btnMenuLiveBooking, MENU_LIVE_BOOKING, "btn_menu_live_booking");
        // impl-watch-on-phone：用手机看（官方菜单项 51）→ 本地二维码面板
        setClick(btnMenuWatchPhone, MENU_WATCH_PHONE, "btn_menu_watch_phone");

        setClick(btnTabEpisodes, TAB_EPISODES, "btn_tab_episodes");
        setClick(btnTabSeries, TAB_SERIES, "btn_tab_series");
        setClick(btnTabExtras, TAB_EXTRAS, "btn_tab_extras");

        setClick(btnPreviewPlay, PREVIEW_PLAY, "btn_preview_play");

        // 焦点高亮：两菜单行文字聚焦变白（官方焦点态）；图标行靠 selector 背景高亮；
        // tab 行改官方 selector 状态色（G-17：焦点灰药丸+深字/选中白字），见 syncTabTextStates
        focusTint(menuRowItems);
        focusTint(menuRow2Items);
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
    private final View.OnClickListener MENU_TRIPLE = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            // FAIL#8 官方菜单 type=26「三连」项 → showTripleConnect 等价入口
            requestOneKeyTriple();
        }
    };
    private final View.OnClickListener MENU_DETAIL = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            // OGV 批：官方 action_id=56「视频简介」项 → l.smali L0() isOGV → OgvDetailDialog
            openOgvDetailDialog();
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
    // audit-player-menu-parity P1：行1 互动项（官方菜单 26 点赞 / 27 投币 / 28 收藏）
    private final View.OnClickListener MENU_LIKE = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            requestLikeToggle();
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
    private final View.OnClickListener MENU_COMMENT = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            toggleCommentPanel();
        }
    };
    private final View.OnClickListener MENU_CHATLIST = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            toggleChatList();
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

    /** 下一集（5键菜单/图标行「下一集」）：PGC 按剧集列表顺序切集；VOD 切下一 P；无则提示。 */
    private void onMenuNext() {
        // PGC：按剧集列表顺序切到下一集；已在最后一集给明确提示（不误用 VOD-only 文案）
        if (epId > 0) {
            if (pgcEpisodes == null || pgcEpisodes.isEmpty()) {
                // 剧集列表未就绪（season_id 缺失/拉取失败/为空）：显空态提示，不阻塞播放
                showHint(getString(R.string.player_empty_episodes));
                return;
            }
            int next = currentEpisodeIndex < 0 ? 0 : currentEpisodeIndex + 1;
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
     * 一键三连（官方单一动作，非三个独立按钮）：底栏菜单「三连」项（官方 type=26
     * → TripleConnectData → showTripleConnect）与长按 OK 手势（官方引导文案
     * unite_guide_long_press_sanlian「可以一键三连」）共用此入口。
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

    // ------------------------------------------- 点赞/投币/收藏（官方底栏两行菜单行1，
    // audit-player-menu-parity P1；端点与 2026-12-09 实测依据见 BiliClient 互动段注释）

    /**
     * 互动项公共前置：内容门槛（与 requestOneKeyTriple 同口径并加严——点赞/投币/收藏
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

    /** 追番动作词（提示文案用）：电影/电视剧 →「追剧」；其余 →「追番」（与 updateFollowLabel 同口径）。 */
    private String followActionWord() {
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
     * 按互动状态刷新行1 三个互动项文案（官方两态切换形态）：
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
        currentEpisodeIndex = index;
        Models.Page page = episodePages.get(index);
        if (page.cid > 0) {
            currentCid = page.cid;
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

    /** 剧集 tab（GM-059）：选集 OK 切选集面板；系列/花絮无数据时官方空态。 */
    private void onTabClicked(int tab) {
        selectedTab = tab;
        updateTabSelectedStates();
        if (tab == 0) {
            toggleEpisodePanel();
        } else {
            // 系列/花絮：本批范围无数据源（Models/BiliClient 不可写），显示官方空态
            showEpisodeEmpty(tab == 1 ? R.string.player_empty_series : R.string.player_empty_extras);
        }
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



    /** 选集面板切换：PGC 用 pgcEpisodes 数据源、VOD 用 episodePages；无数据→官方空态。 */
    private void toggleEpisodePanel() {
        if (episodePanel == null) {
            return;
        }
        if (episodePanel.getVisibility() == View.VISIBLE) {
            boolean focusInside = isEpisodePanelFocusInside();
            episodePanel.setVisibility(View.GONE);
            // PGC/VOD 芯片均可聚焦（P2-⑦）：收起时焦点回「选集」tab
            if (focusInside && btnTabEpisodes != null) {
                btnTabEpisodes.requestFocus();
            }
            return;
        }
        // PGC：剧集列表来自 fetchPgcSeasonDetail；未拉取/空 → 官方空态（不崩溃、不阻塞播放）
        if (epId > 0) {
            if (pgcEpisodes == null || pgcEpisodes.isEmpty()) {
                showEpisodeEmpty(R.string.player_empty_episodes);
                return;
            }
            buildPgcEpisodeChips();
            episodePanel.setVisibility(View.VISIBLE);
            focusPgcEpisodeChip();
            return;
        }
        if (episodePages == null || episodePages.isEmpty()) {
            showEpisodeEmpty(R.string.player_empty_episodes);
            return;
        }
        buildEpisodeChips();
        episodePanel.setVisibility(View.VISIBLE);
        // fix-round18-D2：对齐 PGC 分支（focusPgcEpisodeChip）——面板展开后自动聚焦
        // 「当前集」芯片（tag==currentEpisodeIndex，VOD 芯片 buildEpisodeChips 打集序
        // tag）；当前集未定位/芯片缺失时退首个可聚焦芯片（focusEpisodeChipEntry，与
        // tab 行 DOWN 进面板入口同源语义）。空态走 showEpisodeEmpty 提前返回、不触及
        // 此处——不抢焦点。既有入口不变：tab 行 DOWN 进面板（onKeyDown menuVisible
        // 分支）、面板内 LEFT/RIGHT/OK/UP/BACK 路由均不受影响。
        focusEpisodeChipEntry();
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
    }

    /** 构建选集芯片（VOD 多 P = pages；横向滚动，点击切集）。 */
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
            TextView chip = new TextView(this);
            // P2-⑦：VOD 芯片可聚焦 + 打集序号 tag（与 PGC 芯片 buildPgcEpisodeChips 对齐）：
            // tab 行按 DOWN 可把焦点送进芯片列表（focusEpisodeChipEntry）、面板内 LEFT/RIGHT
            // 经框架焦点搜索在集间移动、OK 点击切集；焦点高亮复用 player_bg_episode_chip
            // 既有 state_focused（20% 白），无需改任何资源。
            chip.setTag(index);
            chip.setFocusable(true);
            chip.setText("P" + page.page);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.95f);
            chip.setTextColor(0xFFFFFFFF);
            chip.setGravity(Gravity.CENTER);
            chip.setBackgroundResource(R.drawable.player_bg_episode_chip);
            chip.setPadding(canvasPx(16), canvasPx(8), canvasPx(16), canvasPx(8));
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    switchToEpisode(index);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, canvasPx(8), 0);
            episodeList.addView(chip, lp);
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
     * 构建 PGC 剧集芯片：序号 + 标题 + 时长；badge 非空追加角标
     * （文案经 Episode.badgeLabel() → BadgeText 归一，不硬编码「会员/付费」）。
     * 芯片可聚焦：D-pad 左右经默认焦点搜索在集间移动、OK 切集；
     * 当前播放集高亮（selected + 全不透明，见 updatePgcEpisodeHighlight）。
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
            TextView chip = new TextView(this);
            chip.setTag(index);
            chip.setText(buildPgcEpisodeLabel(index, ep));
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.95f);
            chip.setTextColor(0xFFFFFFFF);
            chip.setGravity(Gravity.CENTER);
            chip.setBackgroundResource(R.drawable.player_bg_episode_chip);
            chip.setPadding(canvasPx(16), canvasPx(8), canvasPx(16), canvasPx(8));
            chip.setFocusable(true);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    switchToPgcEpisode(index);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, canvasPx(8), 0);
            episodeList.addView(chip, lp);
        }
        updatePgcEpisodeHighlight();
    }

    /** PGC 芯片文案：序号 + 标题 + 时长；badge 非空追加角标（BadgeText 归一文案）。 */
    private static String buildPgcEpisodeLabel(int index, Episode ep) {
        StringBuilder sb = new StringBuilder();
        sb.append(index + 1);
        String title = !TextUtils.isEmpty(ep.title) ? ep.title : ep.long_title;
        if (!TextUtils.isEmpty(title)) {
            sb.append(' ').append(title.trim());
        }
        if (ep.duration > 0) {
            sb.append(' ').append(formatPgcDuration(ep.duration));
        }
        String badge = ep.badgeLabel();
        if (!TextUtils.isEmpty(badge)) {
            sb.append(' ').append("〔").append(badge).append("〕");
        }
        return sb.toString();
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
        return menuVisible && episodePanel != null && episodePanel.isShown();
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

    // ---------------------------------------------------------------- 封面预览页（GM-038）

    /** 封面预览页（仅 VOD）：封面/标题/简介/播放按钮；OK 进入播放、BACK 返回。 */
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
        // 封面：Glide（与首页 FeedPage 用法一致；http→https 避免明文限制）
        String url = data.pic == null ? "" : data.pic.replace("http://", "https://");
        if (previewCover != null) {
            Glide.with(this)
                    .load(TextUtils.isEmpty(url) ? null : url)
                    .placeholder(R.drawable.ph_cover)
                    .into(previewCover);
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
        // fix-stall-respect-pause：预览页按播放=显式起播意图，复位暂停标志
        userPaused = false;
        if (previewData == null) {
            startPlaybackFlow();
            return;
        }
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
        // OGV 批：缓存顶栏区评分（PlayerInfoClient rating.score），作「视频简介」浮层
        // score_text 的兜底数据源（季详情 rating 缺失时复用，不另发请求）
        if (score > 0) {
            pgcTopScore = score;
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
     * 预格式化（LiveExt.getPopularityText）；本复刻用 formatOnlineCount + 「人气」后缀
     * （player_live_info_hot）。原 updateSubTitleVisibility() 调用随顶栏 GONE 移除
     * （本方法仅直播调用，playerSubTitle 位于恒 GONE 的 top_bar 内）。
     */
    private void updateLiveOnline(long online) {
        if (tvLiveHot != null) {
            tvLiveHot.setText(getString(R.string.player_live_info_hot,
                    formatOnlineCount(online)));
            tvLiveHot.setVisibility(View.VISIBLE);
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
        tvPlayerOnline.setVisibility(View.VISIBLE);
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

    /** 重取播放地址并起播（清晰度/线路变更、切集后；不走预览页）。 */
    private void restartPlayback() {
        // fix-stall-respect-pause：切清晰度/切集=用户显式重新起播，复位暂停意图
        userPaused = false;
        // impl-4k-stutter-hint：重新选档/切集=新的提示资格（「同一视频只提示一次，
        // 换内容或重新选档后可再次提示」）；同步复位统计窗口，避免旧窗口数据
        // 在重取期间被 tick 误评估
        stutterHintShown = false;
        resetStutterStats();
        if (isLive) {
            startLiveFlow();
            return;
        }
        if (epId > 0) {
            startPgcFlow();
            return;
        }
        if (TextUtils.isEmpty(bvid)) {
            return;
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

    private void toggleCommentPanel() {
        if (commentPanel == null) {
            return;
        }
        if (commentPanel.isOpen()) {
            closeCommentPanel(); // fix-modal-focus-returns：toggle 关闭同 BACK 关闭——焦点回来源项
            return;
        }
        // fix-modal-focus-returns：hideMenu() 清焦点之前记录来源焦点与「从菜单打开」标志
        // （同 openShareDialog/openOptionPanel 口径）——关闭时 closeCommentPanel() 据此回退焦点。
        commentOpenedFromMenu = menuVisible;
        commentReturnFocus = menuVisible ? getCurrentFocus() : null;
        hideMenu();
        ensureAid(new BiliClient.Callback<Long>() {
            @Override
            public void onSuccess(final Long aid) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (aid == null || aid <= 0) {
                            showHint(getString(R.string.player_comments_need_aid));
                            return;
                        }
                        if (commentPanel != null) {
                            commentPanel.open(aid);
                        }
                    }
                });
            }

            @Override
            public void onError(final String reason) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        android.util.Log.w(TAG, "open comments failed, aid: " + reason);
                        showHint(getString(R.string.player_comments_need_aid));
                    }
                });
            }
        });
    }

    /**
     * 关闭评论面板并把焦点交回打开它的来源项（fix-modal-focus-returns；同
     * closeShareDialog/closeOgvDetailDialog 结构）：打开时控制条已被 hideMenu() 收起
     * 并清焦，关闭时先 showMenu() 重新显示控制条，再把焦点交回打开时记录的来源菜单项
     * （btn_icon_comment）；来源不可用（布局变化/已隐藏）时兜底菜单行1首项
     * btnMenuDanmaku（fix-menu-default-seekbar 后 showMenu 默认焦点已改进度条/直播兜底
     * 首个可见项，本兜底项不变——btnIconChatlist 为
     * 直播专属项，VOD/PGC 下 GONE，故不作兜底）。非菜单打开（无记录）时只收面板、
     * 清焦点，不强弹控制条。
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
        int[] qns = {Prefs.QN_360, Prefs.QN_480, Prefs.QN_720,
                Prefs.QN_1080, Prefs.QN_1080P, Prefs.QN_4K};
        // 面板 ✓ 按实际生效档定位（audit-quality-silent 方案 A）：源封顶钳回后
        // 不再停留在请求档；起播前（无回调落地）回退请求偏好（displayQuality 内部）。
        final int cur = displayQuality();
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
        // （与旧行为一致），回调落地后三处标签统一按实际生效档。
        actualQualityQn = 0;
        Prefs.setQuality(qn);
        qualityView.setText(Prefs.qualityLabel(qn));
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
            target.requestFocus();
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
        int next = idx < 0
                ? (direction > 0 ? 0 : count - 1)
                : (idx + direction + count) % count; // 环绕
        View target = optionPanelList.getChildAt(next);
        if (target != null) {
            target.requestFocus();
        }
    }

    // ---------------------------------------------------------------- OGV「视频简介」浮层

    /**
     * 打开「视频简介」浮层（官方 OgvDetailDialog 入口等价：l.smali L0() action_id=56
     * + isOGV → new OgvDetailDialog）。菜单打开时先收菜单（官方全屏浮层与菜单互斥）；
     * 记录原焦点菜单项供关闭时回退；打开不触碰播放态（官方浮层不暂停播放）。
     */
    private void openOgvDetailDialog() {
        if (ogvDetailOverlay == null) {
            return; // 布局损坏守卫：浮层未挂载则静默（不阻塞其它菜单功能）
        }
        ogvDetailReturnFocus = menuVisible ? getCurrentFocus() : null;
        if (menuVisible) {
            hideMenu();
        }
        populateOgvDetail();
        ogvDetailOpen = true;
        ogvDetailOverlay.setVisibility(View.VISIBLE);
        ogvDetailOverlay.bringToFront(); // z-order：浮在设置面板/评论面板之上（官方顶层 Dialog 语义）
        // 焦点落简介滚动区（官方 desc_scroll focusableInTouchMode + blocksDescendants；
        // ↑↓ 由 onKeyDown ogvDetailOpen 分支路由 smoothScrollBy）
        if (ogvDetailDescScroll != null) {
            ogvDetailDescScroll.requestFocus();
        }
        android.util.Log.i(TAG, "ogv detail dialog open");
    }

    /**
     * 关闭「视频简介」浮层（官方 FullScreenDialog BACK/MENU dismiss 语义）：
     * 重新显示控制条并把焦点交回打开它的菜单项（官方关闭后焦点仍在菜单）。
     */
    private void closeOgvDetailDialog() {
        if (!ogvDetailOpen) {
            return;
        }
        ogvDetailOpen = false;
        if (ogvDetailOverlay != null) {
            ogvDetailOverlay.setVisibility(View.GONE);
        }
        clearActivityFocus();
        showMenu();
        if (ogvDetailReturnFocus != null && ogvDetailReturnFocus.isShown()) {
            ogvDetailReturnFocus.requestFocus();
        } else if (btnMenuDetail != null) {
            btnMenuDetail.requestFocus(); // 兜底：原条目不可用（布局变化）时回本项
        }
        ogvDetailReturnFocus = null;
        android.util.Log.i(TAG, "ogv detail dialog close");
    }

    // ---------------------------------------------------------------- impl-share「分享」面板

    /**
     * 打开「分享」居中面板（官方菜单 type=44 分享项的落地形态，note #474）。
     * 菜单打开时先收菜单（官方全屏浮层与菜单互斥，同 OGV 浮层）；记录原焦点菜单项
     * 供关闭时回退；打开不触碰播放态。分享不需要登录——无登录门控（任务契约）。
     * URL 来源：官方 /x/tv/share/detail 探测不可用（note #529：无官方 access_key
     * 恒 code=0+data=None）→ 本地推导链接（{@link #buildShareUrl}），面板如实展示。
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
        shareReturnFocus = menuVisible ? getCurrentFocus() : null;
        if (menuVisible) {
            hideMenu();
        }
        populateShareDialog(url);
        shareOpen = true;
        shareOverlay.setVisibility(View.VISIBLE);
        shareOverlay.bringToFront(); // z-order：浮在设置面板/评论面板之上（官方顶层 Dialog 语义）
        // 焦点落面板容器（focusableInTouchMode，无子可聚焦项）：键事件经焦点分发后
        // 冒泡到 Activity.onKeyDown shareOpen 分支（BACK/MENU 关闭、其余吞掉）。
        View panel = shareOverlay.findViewById(R.id.share_dialog_panel);
        if (panel != null) {
            panel.requestFocus();
        }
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
     * 官方服务端数据。菜单打开时先收菜单（官方全屏浮层与菜单互斥，同分享/OGV 浮层）；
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
     * LoginActivity 并经 EXTRA_MODE=tv_qr 自动定位 TV 扫码登录模式（LoginActivity 仅
     * 新增可选 extra 处理，既有默认 QR 模式流程不变）。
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
        intent.putExtra(LoginActivity.EXTRA_MODE, LoginActivity.EXTRA_MODE_TV_QR);
        startActivity(intent);
        android.util.Log.i(TAG, "tv login dialog: go login -> LoginActivity(EXTRA_MODE=tv_qr)");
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
     * 填充分享面板：URL 文本 + ZXing 本地生成二维码位图（同 LoginActivity 扫码登录
     * 二维码口径：UTF-8、MARGIN=4 静区、纠错 M、640px）。生成失败（WriterException，
     * 短 URL 理论上不可达）时二维码置 GONE、仅留 URL 文本——不伪造空帧。
     */
    private void populateShareDialog(String url) {
        if (shareUrlView != null) {
            shareUrlView.setText(url);
        }
        if (shareQrImage != null) {
            Bitmap bmp = makeShareQrBitmap(url, SHARE_QR_SIZE_PX);
            if (bmp != null) {
                shareQrImage.setImageBitmap(bmp);
                shareQrImage.setVisibility(View.VISIBLE);
            } else {
                shareQrImage.setVisibility(View.GONE);
                android.util.Log.w(TAG, "share qr bitmap unavailable, url text only");
            }
        }
    }

    /**
     * ZXing 本地生成二维码位图（LoginActivity.makeQrBitmap 同实现口径：白底黑码，
     * 纠错 M 平衡扫码鲁棒性/密度；MARGIN=4 满足 QR 规范静区）。
     *
     * @return 位图；编码失败返回 null（调用方降级为仅 URL 文本）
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

    /**
     * 填充「视频简介」浮层数据（官方 E1()=initOgvData 映射；ExtendedDesc 无对应接口，
     * 数据链按内容类型降级，全部空态走官方语义=保持 GONE 不占位）：
     * - PGC（ep_id&gt;0）：pgcSeasonDetail 缓存（schedulePgcEpisodeFetch 拉取）→
     *   title=season_title、cover=cover、score=rating.score（缺失兜底顶栏 pgcTopScore，
     *   PlayerInfoClient 同接口 rating.score）、styles=styles、desc=evaluate（区评；
     *   实测 /pgc/view/web/season 无 description 字段，evaluate 即官方简介同文案）；
     *   无 season_id 入口 → 无季详情：仅 score（顶栏兜底）+ title（顶栏标题），其余空态。
     * - VOD：previewData（view 接口）→ title=title、cover=pic、desc=desc
     *   （UGC 无区评/风格，官方 OgvDetailDialog 亦仅 OGV 创建）。
     * - 直播：无数据源 → 仅 title（顶栏标题），其余官方空态。
     * 奖项/榜单/剧集信息（官方 award/rankInfo/episodeInfo）：无数据源，恒 GONE 占位。
     */
    private void populateOgvDetail() {
        // 1) 复位官方空态（动态段全 GONE；标题还原静态「视频简介」）
        if (ogvDetailTitleView != null) {
            ogvDetailTitleView.setText(R.string.player_ogv_detail_title);
        }
        if (ogvDetailCoverView != null) {
            ogvDetailCoverView.setImageDrawable(null);
            ogvDetailCoverView.setVisibility(View.GONE);
        }
        // verify-round20 缺陷1：每次打开复位封面抑制标记——封面可见性重新由布局实测
        // 决定（空间不足时 adaptOgvDetailPanel 经 Glide 回调闸门再次抑制）。
        ogvCoverSuppressed = false;
        if (ogvDetailScoreView != null) {
            ogvDetailScoreView.setVisibility(View.GONE);
        }
        if (ogvDetailDividerScore != null) {
            ogvDetailDividerScore.setVisibility(View.GONE);
        }
        if (ogvDetailStyleSection != null) {
            ogvDetailStyleSection.setVisibility(View.GONE);
        }
        if (ogvDetailStyleContainer != null) {
            ogvDetailStyleContainer.removeAllViews();
        }
        if (ogvDetailDescView != null) {
            ogvDetailDescView.setText("");
            ogvDetailDescView.setVisibility(View.GONE);
        }
        if (ogvDetailDescScroll != null) {
            ogvDetailDescScroll.scrollTo(0, 0); // 重开复位滚动位置
        }

        // 2) 收集数据（PGC 季详情优先 → VOD view 数据 → 标题兜底顶栏）
        String title = null;
        String coverUrl = null;
        String desc = null;
        double score = 0;
        List<String> styles = null;
        if (!isLive && epId > 0) {
            Models.PgcSeasonDetail d = pgcSeasonDetail;
            if (d != null) {
                title = d.season_title;
                coverUrl = d.cover;
                desc = d.evaluate;
                styles = d.styles;
                if (d.rating != null) {
                    score = d.rating.score;
                }
            }
            if (score <= 0 && pgcTopScore > 0) {
                score = pgcTopScore; // 顶栏区评兜底（PlayerInfoClient rating.score）
            }
        } else if (!isLive) {
            Models.ViewData v = previewData;
            if (v != null) {
                title = v.title;
                coverUrl = v.pic;
                desc = v.desc;
            }
        }
        if (TextUtils.isEmpty(title) && titleView != null) {
            title = titleView.getText().toString(); // 顶栏标题（EXTRA_TITLE / view.title）
        }

        // 3) 渲染（官方 E1() 映射；字段空 → 保持 GONE 官方空态）
        if (!TextUtils.isEmpty(title) && ogvDetailTitleView != null) {
            // 官方 E1()：title 非空 → 用作品标题替换静态「视频简介」（无标题保留静态文案）
            ogvDetailTitleView.setText(title);
        }
        if (!TextUtils.isEmpty(coverUrl) && ogvDetailCoverView != null) {
            // 官方 E1()：封面加载失败保持 GONE（失败回调同语义；成功才置 VISIBLE）
            Glide.with(this)
                    .load(coverUrl)
                    .listener(new RequestListener<Drawable>() {
                        @Override
                        public boolean onLoadFailed(
                                @Nullable com.bumptech.glide.load.engine.GlideException e,
                                Object model,
                                Target<Drawable> failedTarget,
                                boolean isFirstResource) {
                            if (ogvDetailCoverView != null) {
                                ogvDetailCoverView.setVisibility(View.GONE);
                            }
                            return false;
                        }

                        @Override
                        public boolean onResourceReady(
                                Drawable resource, Object model,
                                Target<Drawable> target,
                                com.bumptech.glide.load.DataSource dataSource,
                                boolean isFirstResource) {
                            // verify-round20 缺陷1：晚到的封面成功回调尊重视口收敛——
                            // 若布局实测已因简介分配不足抑制封面，不得置回 VISIBLE
                            // （否则 0dp+weight 的 desc_scroll 又被挤回 0）。
                            if (ogvDetailCoverView != null && !ogvCoverSuppressed) {
                                ogvDetailCoverView.setVisibility(View.VISIBLE);
                            }
                            return false;
                        }
                    })
                    .into(ogvDetailCoverView);
        }
        if (score > 0 && ogvDetailScoreView != null) {
            ogvDetailScoreView.setText(getString(R.string.player_ogv_detail_score_fmt,
                    String.format(Locale.US, "%.1f", score)));
            ogvDetailScoreView.setVisibility(View.VISIBLE);
            if (ogvDetailDividerScore != null) {
                ogvDetailDividerScore.setVisibility(View.VISIBLE);
            }
        }
        if (styles != null && !styles.isEmpty() && ogvDetailStyleSection != null) {
            buildOgvStyleTags(styles);
            ogvDetailStyleSection.setVisibility(View.VISIBLE);
        }
        if (!TextUtils.isEmpty(desc) && ogvDetailDescView != null) {
            ogvDetailDescView.setText(desc);
            ogvDetailDescView.setVisibility(View.VISIBLE);
        }
    }

    /**
     * 风格 tags（官方 z1()=buildStyleTagButton 渲染 PgcIndexEntry：textSize px_28
     * (0x7f070284) 1024 桶 14.93px→9.95sp、chip 底 selector_ogv_tag_bg、高 px_62
     * (0x7f0703fe) 1024 桶 33.07px→22.04dp、可聚焦可点击 → B1() router 跳
     * /index/bangumi）。本复刻无 bangumi 页面 → tags 仅展示：不可聚焦、不设点击监听
     * （差异已在实现报告说明）；chip 底用既有 player_bg_episode_chip（同族焦点 selector）。
     * 几何口径=官方 values-nodpi-1024x600/768 桶 px÷1.5（1920 桶值偏大 1.875x，
     * audit-ogv-width 修正，同 dialog_ogv_detail.xml）。
     */
    private void buildOgvStyleTags(List<String> styles) {
        if (ogvDetailStyleContainer == null) {
            return;
        }
        ogvDetailStyleContainer.removeAllViews();
        for (int i = 0; i < styles.size(); i++) {
            String s = styles.get(i);
            if (TextUtils.isEmpty(s)) {
                continue;
            }
            TextView tag = new TextView(this);
            tag.setText(s);
            tag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.95f); // 官方 px_28（0x7f070284）：1920 桶 28px / 1024 桶 14.93px→9.95sp
            tag.setTextColor(0xB2EEEEEE); // 官方 selector_ogv_tag_text 非聚焦态近似（70% 白）
            tag.setBackgroundResource(R.drawable.player_bg_episode_chip);
            tag.setGravity(Gravity.CENTER);
            tag.setPadding(canvasPx(12.8f), canvasPx(6.4f), canvasPx(12.8f), canvasPx(6.4f)); // 官方 z1() setPadding(px_24,px_12,px_24,px_12)：水平 0x7f070258 1024 桶 12.8px / 垂直 0x7f0701d2 1024 桶 6.4px
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, canvasPx(33.07f)); // 官方 chip 高 px_62（0x7f0703fe）：1920 桶 62px / 1024 桶 33.07px→22.04dp；固定高=官方 LayoutParams(WRAP_CONTENT,px_62) 语义，非 minHeight
            if (i > 0) {
                lp.setMarginStart(canvasPx(6.4f)); // 官方 tags 间距 px_12（0x7f0701d2）：1920 桶 12px / 1024 桶 6.4px（官方 z1() 用 marginEnd，等价间距）
            }
            ogvDetailStyleContainer.addView(tag, lp);
        }
    }

    /**
     * verify-round20 缺陷1（视口自适应收敛）：「视频简介」浮层打开期间，每次全局布局后
     * 实测 desc_scroll（0dp+weight=1）的加权分配高度，低于 {@link #OGV_DESC_MIN_HEIGHT_DP}
     * 时对固定高度上栈做单调收敛：
     * <ol>
     *   <li>① 封面可见 → 隐藏封面（让出封面块 ≈136.5px=91.02dp，上栈最大可收项；官方
     *       语义本就允许封面 GONE——「加载失败保持 gone」，此处只是空间不足时的同款降级。
     *       收敛后简介分配 ≈370px ≥ 180px=120dp）；</li>
     *   <li>② 仍不足 → 隐藏风格段（防御性二级；当前画布几何下①已达标，不会触发）。</li>
     * </ol>
     * 标题/评分/首行与全部官方几何（1024 桶口径：面板宽=屏宽 49.0625%，dimen
     * 0x7f070564 1920 桶 942px / 1024 桶 502.4px→334.93dp、封面 93.51x76.8dp 等）
     * 一律不变——空间充足时（UGC/空态/1080p 与 720p 同画布）满配上栈 ≈342px、
     * desc 分配 ≈234px ≥ 下限 180px，本方法零改动。收敛标记
     * {@link #ogvCoverSuppressed} 令 Glide 晚到的成功回调不再恢复封面（见 populateOgvDetail）。
     * 触发源：onCreate 挂载的 OnGlobalLayoutListener（浮层 GONE 时 ogvDetailOpen 守卫空跑）。
     */
    private void adaptOgvDetailPanel() {
        if (!ogvDetailOpen || ogvDetailDescScroll == null) {
            return;
        }
        int minDescPx = Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, OGV_DESC_MIN_HEIGHT_DP,
                getResources().getDisplayMetrics()));
        int descPx = ogvDetailDescScroll.getHeight();
        if (descPx >= minDescPx) {
            return; // 空间充足：保持官方几何（不收缩、不恢复已抑制项——画布高固定，本次打开内不会回涨）
        }
        if (ogvDetailCoverView != null
                && ogvDetailCoverView.getVisibility() != View.GONE) {
            ogvCoverSuppressed = true;
            ogvDetailCoverView.setVisibility(View.GONE); // 触发重布局，下次布局复查②
            return;
        }
        if (ogvDetailStyleSection != null
                && ogvDetailStyleSection.getVisibility() != View.GONE) {
            ogvDetailStyleSection.setVisibility(View.GONE);
        }
    }

    /** 构建选项行：✓ 选中指示（未选中占位空格对齐）+ 标签 + 大会员角标。 */
    private View buildOptionRow(final OptionItem o) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setFocusable(true);
        row.setBackgroundResource(R.drawable.player_bg_menu_key);
        int padH = canvasPx(12f);
        int padV = canvasPx(7f);
        row.setPadding(padH, padV, padH, padV);

        TextView check = new TextView(this);
        check.setText(o.selected
                ? getString(R.string.player_fix_option_check)
                : getString(R.string.player_fix_option_check_placeholder));
        check.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        check.setTextColor(o.selected ? 0xFFFB7299 : 0x00FFFFFF);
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
        android.util.Log.i(TAG, "4k-stutter: window=" + windowMs + "ms drops="
                + stutterWindowDrops + " rate="
                + String.format(Locale.US, "%.1f", dropsPerSec) + "/s hintShown="
                + stutterHintShown);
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
                        // impl-live-info-block：底栏淡出收起 = 叠层隐藏态达成 →
                        // 直播形态信息块恢复可见（选项 B；VOD/PGC 恒 GONE 无感）
                        syncLiveInfoBlockVisibility();
                    }
                }
            }).start();
        }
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
                        if (info.online > 0) {
                            // impl-live-info-block：移除原 qualityView 直播写入
                            // （top_bar 直播恒 GONE；人气改投信息块 tvLiveHot，
                            // REPORT §5.1C；VOD qualityLabel 路径不受影响）
                            updateLiveOnline(info.online);
                        }
                        syncLiveInfoSubRow();
                        // impl-live-info-block：房间信息到达 → 允许信息块展示（选项 B
                        // 显隐终判在 syncLiveInfoBlockVisibility；此刻加载态菜单关 →
                        // bottomBar GONE → 块可见，叠加载/错误黑底上 = 官方
                        // persistent 装饰语义；未开播 early-return 亦已拿到有效标题/分区）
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
                        liveFlvAttempted = "flv".equals(info.format);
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
                        prepareSource(info.url, info.backupUrl);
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