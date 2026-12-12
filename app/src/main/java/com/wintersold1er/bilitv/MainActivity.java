package com.wintersold1er.bilitv;

import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Html;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewStub;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * BiliTV 主页（iBiliTV 1:1 复刻，SPEC.md）：
 * - 双层顶栏：气泡行 51px（搜索/账号/直播快捷气泡）+ tab 行 61.33px（12 个本地 tab）；
 *   右侧时间 HH:mm + 分隔线 + 品牌 logo + 项目标语（switcherTopRight 复刻）。
 * - 内容区按 tab 切页：首页=马赛克（用户卡+大卡+小卡+会员影视榜排行行），
 *   推荐/影视=rcmd/popular，动画/番剧/国创/电影/纪录片/电视剧=PGC 分区，
 *   直播=房间列表，搜索/我的=TV 风格保留原功能。
 * - 焦点导航：tab 行 LEFT/RIGHT 即选中切页；DOWN 进内容；UP（内容顶部）回 tab；
 *   焦点进内容后 tab 行隐藏（iBiliTV title_container 消失行为复刻），UP/BACK 恢复。
 */
public class MainActivity extends ScaledActivityBase {

    private static final String TAG = "BiliTV.Main";

    /** 与 PlayerActivity 的直播入口契约（dev-player 实现该分支）。 */
    static final String EXTRA_LIVE_ROOM_ID = "live_room_id";

    /** GM-025：精选页历史块续播点（秒）——PlayerActivity 续播集成的预留契约。 */
    static final String EXTRA_PLAY_PROGRESS_SEC = "play_progress_sec";

    // fix-home P0：tab 行 = 服务端样式 14 项（HomeTabs：文字/图片混合；图片 tab 宽
    // 138.67px 不可聚焦、点击进入对应页；文字 tab 默认官方 2026-12-07 实测顺序，
    // 可被资源 home_tab_titles 覆盖；服务端 CategoryMeta 接口不可用时保持官方顺序）。
    // 直播/搜索/我的不再是 tab（官方无）：搜索/账号/历史收藏/在追/营销位 → 气泡行
    // （官方 rvTopBubbles），搜索/我的变为内容区覆盖页（气泡 CENTER 进入，BACK 返回）。
    // homeTabs 在 onCreate 加载（字段初始化期 Activity 尚未 attach，不可取 resources）。
    private final List<CategoryMeta> homeTabs = new ArrayList<>();
    /** regionpage-p1：分区管理基准骨架（未经启停过滤的完整列表；服务端列表生效后
     *  同步更新）。onResume 据此把分区管理自定义重新应用到 tab 行（applyManagedTabs）。 */
    private final List<CategoryMeta> baseTabs = new ArrayList<>();

    private static final int REQ_LOGIN = 0x1001;

    // ---------------------------------------------------------------- 视图

    private android.widget.FrameLayout contentRoot;
    private View tabScroll;
    private LinearLayout tabRow;
    private LinearLayout bubbleList;
    private TextView tvTime;

    private View[] tabViews;
    private int selectedTab = -1;

    /** G-08 接线（integration12）：首页 BACK 退出确认弹窗（官方 lib_exit_app 语义：
     *  首按提示、确认退出；弹窗内 BACK/取消仅关闭弹窗）。null = 未展示。 */
    private ExitConfirmDialog exitDialog;

    /** 每个 tab 的内容页（懒加载缓存）。fix-home：onCreate 按 homeTabs.size() 分配。 */
    private View[] pages;
    /** feed 类页面（懒加载缓存，按 tab 索引）。pgcstruct-p1：FeedPage 与新分区页组件
     *  统一走 {@link PageController}（start/isAtTop 同入口）。 */
    private PageController[] feedPages;
    private boolean[] tabStarted;

    /** fix-home：覆盖页（搜索/我的——气泡 CENTER 进入，非 tab；BACK 返回内容 tab）。 */
    private View overlayPage;
    /** fix-tab-overlay-heal-crash（P0）：contentRoot 变更窗口标志。swapContentPage /
     *  showSearchOverlay / showMineOverlay 的 removeAllViews/addView 期间，框架焦点重分配
     *  （旧焦点位于被移除视图内时同步触发）可重入 selectTab/swapContentPage → 嵌套 addView
     *  破坏子数组/父指针（verify-v30 A' 崩溃：heal 路径 addView 遇陈旧父）。窗口内的
     *  重入 selectTab/swap/heal 一律跳过（用户事件为独立消息，不受影响）。 */
    private boolean contentMutating;
    /** fix-tab-overlay-heal-crash：只读不变量观察（{@link #logPageInvariantIfBroken(String)}）
     *  累计「不变量破坏」计数——为将来竞态定位留证据，本身不收敛、不 swap。 */
    private int invariantBrokenCount;
    private View searchPageView;
    private View minePageView;
    /** P3-5/G3-10：最近一次打开「我的」覆盖页的顶栏气泡（个人中心气泡）——
     *  BACK 关闭覆盖页后焦点恢复到该气泡（宿主缺失/隐藏时回退 overlaySourceBubble）。 */
    private View mineBubbleView;
    /** P3-5：触发覆盖页的气泡视图（关闭后焦点恢复回退链）。 */
    private View overlaySourceBubble;
    private boolean searchOverlayStarted;
    /** fix-home：restoreTabFocus 期间抑制「焦点即选中」（选中 tab 为图片 tab 不可聚焦时）。 */
    private boolean suppressFocusSelect;

    // 首页
    private ScrollView homeScroll;
    private View homeStateView;
    private ProgressBar homeStateProgress;
    private TextView homeStateText;
    private Button homeRetryButton;
    private boolean homeLoaded;
    private boolean homeLoading;
    private RankAdapter rankAdapter;
    /** GM-025：精选页顶部历史记录块（仅 PAGE_JX 页；buildFeedPage 注入，selectTab 刷新）。 */
    private JxHistoryBlock jxHistBlock;
    /** GM-027：影视页「热门排行榜」section（仅 PAGE_POPULAR 页 FeedPage 网格
     *  header；buildFeedPage 注入，selectTab 刷新；不参与 FeedPage 分页）。 */
    private PopularRankSectionView popularRankSection;
    /** fix-home：首页组合页单列行卡 feed（手动 LinearLayout，与推荐 tab 行卡
     *  共用 HomeRowAdapter.bindRowView；bindHomeMosaic 填充，同源 rcmd 无额外请求）。 */
    private LinearLayout homeRowFeed;
    /** 气泡行视图（搜索/账号/历史收藏/在追 + 营销位）：遥控 UP 进入与行内遍历用。 */
    private final List<View> bubbleViews = new ArrayList<>();
    private final List<Models.VideoCard> homeCards = new ArrayList<>();
    private View[] homeSmallCards = new View[6];
    private View homeBigCard;
    private ImageView homeLoginAvatar;
    private TextView homeLoginUname;
    private TextView homeLoginVip;
    private Button homeLoginButton;
    private Button homeLogoutButton;
    /** fix-logout-focus：首页用户卡根（item_home_login card_root）视图引用——
     *  登出钮显式焦点链用直接引用而非 R.id.card_root（该 id 被多卡片布局复用，
     *  findViewById 解析有歧义）。bindHomeLoginCard 赋值。 */
    private View homeLoginCardRoot;

    // 搜索
    private KeywordEditText keywordEdit;
    private FeedPage<Models.VideoCard> searchFeed;
    private String lastKeyword = "";

    // 我的（GM-033 官方 VIP 中心：账号页控件 + 会员影视榜）
    private ScrollView mineScroll;
    private TextView mineVipName;
    private TextView mineVipTip;
    private TextView mineLoginButton;
    private TextView mineAssetButton;     // 我的资产（G5-09：仅登录态可见）
    private TextView minePrivilegeButton; // 权益中心（G5-09：仅登录态可见）
    /** fix-account-logout-entry：覆盖页「退出登录」——为可用性新增，非官方 1:1。
     *  官方纯遥控登出在 AccountChooseDialog 当前账号卡（「按OK 退出登录」→
     *  LogoutDialog 确认），该弹窗链超出本任务写范围；官方 VIP 中心页本身无登出钮。
     *  仅登录态可见（applyAccountPage 管理），点击复用 doLogout()（同首页 btn_logout）。 */
    private TextView mineLogoutButton;
    private View[] acctSlots;       // [0]=image_big_layout，[1..6]=image_layout1..6
    private TextView[] acctTitles;  // [0]=title_big，[1..6]=title1..6
    private ImageView[] acctCovers; // [0]=iv_img_big，[1..6]=img1..6
    private RankAdapter acctRankAdapter;
    private List<Models.VideoCard> acctRankCards; // popular 缓存（成功一次后复用）
    private boolean navRefreshing;

    private final Handler clockHandler = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat clockFormat =
            new SimpleDateFormat("HH:mm", Locale.CHINA);

    // ---------------------------------------------------------------- 右侧预览氛围层
    // audit-baseline P1-2 Phase A：官方首页/分区页右半屏氛围层（off_h3
    // common_first_cover：bg_cover 全屏封面 + v_shade 压暗 + tab_br「查看详情」）。
    // replica Phase A = 静态氛围层：选中卡封面（复用卡片已解码位图，低采样模糊
    // 观感）+ 压暗渐变 + 右下「查看详情」视觉入口；不接真实播放器（Phase B）。
    // 视图节点在 activity_main.xml（root 首子 = 列表/z-order 之下，初始 gone）；
    // 显隐/换图由下方全局焦点监听驱动（onAmbientFocusChanged），不触碰
    // swapContentPage/selectTab/contentMutating/不变量检查。
    private View previewAmbient;
    private ImageView ambientBgCover;
    private View ambientJump;
    /** 当前氛围层源位图标识（节流：同一封面不重刷）。 */
    private Bitmap lastAmbientBitmap;
    private final Handler ambientHandler = new Handler(Looper.getMainLooper());
    private Runnable ambientPendingUpdate;

    // fix-ambient-d1：封面未就绪有界重试状态。冷启动初始焦点事件早于封面 Glide
    // 解码完成（或被 contentMutating 窗口挡掉）→ 唯一驱动源（全局焦点监听）没有
    // 「封面就绪」重触发。数据/焦点收敛点经 requestAmbientConverge 补触发；封面
    // 未就绪时按本梯子上限重试——fix-ambient-retry-reset：计数重置只发生在外部
    // 触发入口（tryAmbientConverge fromRetry=false）与 cancelAmbientCoverRetry，
    // 重试链自维持不重置；单梯至多 AMBIENT_COVER_MAX_RETRIES 次 × 300ms，超限
    // 放弃、等下一次外部事件，保持既有降级观感。
    private static final int AMBIENT_COVER_RETRY_DELAY_MS = 300;
    private static final int AMBIENT_COVER_MAX_RETRIES = 3;
    private int ambientCoverRetries = 0;
    private Runnable ambientCoverRetryPending;
    /** fix-ambient-d2：未决防抖更新所属的 tab 类型（-1 = 无未决更新）。切 tab 竞态：
     *  180ms 防抖窗口内切页，旧 pageKind 的 pending 更新落地会把 pill/封面刷回旧 tab
     *  状态 → 收敛时按当前 tab 取消过期 pending（见 tryAmbientConverge）。 */
    private int ambientPendingPageKind = -1;

    /** 全局焦点监听：氛围层显隐/换图的唯一驱动源（decor 级 = 全窗口焦点事件）。 */
    private final ViewTreeObserver.OnGlobalFocusChangeListener ambientFocusListener =
            new ViewTreeObserver.OnGlobalFocusChangeListener() {
                @Override
                public void onGlobalFocusChanged(View oldFocus, View newFocus) {
                    onAmbientFocusChanged(newFocus);
                }
            };

    // ---------------------------------------------------------------- 生命周期

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Prefs.init(this);
        AuthSession.init(this);
        // fix-logout-tv-cred-2（reviewer-15）：与 Prefs/AuthSession 同批 init TV 凭据存储。
        // TvAuthStore.sPrefs 是进程内静态，此前仅 LoginActivity/PlayerActivity init——
        // 冷启动直接从 launcher 进 MainActivity（不经登录页/播放器）后登出，
        // doLogout 的 TvAuthStore.clear() 因 sPrefs==null 空跑，磁盘 bilitv_tv_auth
        // 凭据全留（N4 未真正修复）。此处 init 保证登出前必已初始化，同时覆盖未来
        // MainActivity 侧 TvAuthStore 读取（幂等：已 init 则直接复用）。
        TvAuthStore.init(this);
        // DLNA 投屏接收端（「云视听小电视」MediaRenderer）：随主页生命周期启停
        // （偏好默认开；「我的」页开关行可关，见 toggleDlnaCast）
        com.wintersold1er.bilitv.cast.DlnaCastService.syncWithPrefs(this);
        setContentViewScaled(R.layout.activity_main);

        contentRoot = findViewById(R.id.content_root);
        tabScroll = findViewById(R.id.tab_scroll);
        tabRow = findViewById(R.id.tab_row);
        bubbleList = findViewById(R.id.bubble_list);
        tvTime = findViewById(R.id.tv_time);

        // fix-root-dead-focus 方案A（整窗 root 死焦点修复）：root 代码级去焦。
        // 根因（probe-container-focus REPORT 相邻发现A，5557 实测 p4-d6/p4-root/
        // p4-root-ok/p4-root-up）：activity_main root 原 XML focusable="true"
        // （有意兜底焦）使整窗 root 进入焦点候选集——频道页列表末行再按 DOWN 时
        // 焦点落到全屏 root（无焦点指示黑底），持焦时 OK 无反应、UP 亦无反应
        // （列表非顶部），仅 DOWN 可逃逸到 chips = 用户可感知死焦点。
        // isValidFocus 已认定「root 持焦=无效」但只在切页 heal，导航期不 heal。
        // 去焦后 root 被排除出全部焦点路径（FocusFinder 候选集/requestFocus/
        // ViewRootImpl 补焦均要求 isFocusable()）：方向键焦点搜索失败时焦点原地
        // 停留（与其余 7 处容器实测边缘行为一致，audit REPORT「明确不该修」表），
        // 焦点不消失、必有明确落点；handleDirectionKey/isValidFocus 两处
        // root.hasFocus() 只读检查成为死分支，保留作防御冗余（无害）。退化场景
        // （全窗口无任何可聚焦控件）findFirstFocusable 返回 null 而非 root，由
        // onKeyDown wakeFocus 按键兜底恢复——优于落死焦点。XML 侧同步改
        // focusable="false"（声明与运行时一致），此处代码级再设防未来资源回改。
        View windowRoot = findViewById(R.id.root);
        if (windowRoot != null) {
            windowRoot.setFocusable(false);
            windowRoot.setFocusableInTouchMode(false);
        }

        // audit-baseline P1-2 Phase A：右侧预览氛围层引用 + 全局焦点监听注册。
        // 氛围层节点为 activity_main root 首子（z-order 在 content_root/top_bar
        // 之下），初始 gone；显隐/换图全部由 onAmbientFocusChanged 驱动。
        previewAmbient = findViewById(R.id.preview_ambient);
        ambientBgCover = findViewById(R.id.ambient_bg_cover);
        ambientJump = findViewById(R.id.ambient_jump);
        getWindow().getDecorView().getViewTreeObserver()
                .addOnGlobalFocusChangeListener(ambientFocusListener);

        contentRoot.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                tabScroll.post(new Runnable() {
                    @Override
                    public void run() {
                        syncTabRowVisibility();
                    }
                });
            }
        });

        // integration12 最终行为：tab 行恒以官方本地 14 项骨架为准（HomeTabs.load，
        // 数量/顺序/命名/路由不变）。服务端 region/list 仅作「校对增强」
        // （reconcileToOfficial：同名图片 tab 用服务端图）；服务端 17 项频道列表
        // 不直接渲染（会 17 项错位 + 首页/精选不可达，fix-gaps1 实证）。
        // 10min 缓存命中 → 零网络校对渲染；无缓存/失败 → 纯本地兜底。
        List<TvTabModels.RegionTab> cachedRegionTabs = ServerTabSource.cachedRegionTabs(this);
        List<CategoryMeta> initialTabs = null;
        if (cachedRegionTabs != null && !cachedRegionTabs.isEmpty()) {
            try {
                initialTabs = ServerTabSource.reconcileToOfficial(this, cachedRegionTabs);
            } catch (RuntimeException e) {
                Log.w(TAG, "cached region reconcile failed", e);
            }
        }
        if (initialTabs != null && !initialTabs.isEmpty()) {
            homeTabs.addAll(initialTabs);
        } else {
            homeTabs.addAll(HomeTabs.load(this));
        }
        // regionpage-p1 G5-01：分区管理自定义生效（官方 setting_custom_tab 入口页
        // HomeCategorySettingsFragment 复刻）：baseTabs 记完整骨架，tab 行按
        // 用户顺序/启停应用（图片 tab 锚点不参与，见 RegionStore）。
        baseTabs.addAll(homeTabs);
        List<CategoryMeta> managedTabs = RegionStore.managedTabs(this, homeTabs);
        homeTabs.clear();
        homeTabs.addAll(managedTabs);
        int tabCount = homeTabs.size();
        tabViews = new View[tabCount];
        pages = new View[tabCount];
        feedPages = new PageController[tabCount];
        tabStarted = new boolean[tabCount];

        // 气泡行：topbar/combine 缓存命中 → 服务端气泡（搜索/个人中心/营销位）；
        // 否则静态 4 气泡兜底（buildServerBubbles 内部含不可渲染时静态回退）。
        TvTabModels.TopBarData cachedTopBar = ServerTabSource.cachedTopBar(this);
        if (cachedTopBar != null) {
            buildServerBubbles(cachedTopBar);
        } else {
            buildBubbles();
        }
        buildTabs();
        // fix-tabstart GM 复审⑦：冷启动停「推荐」tab（官方 off_01_cold_start/off_now
        // red_line@383,104 在推荐 375-417 区间；首页 tab 仍存在但非默认）。
        selectTab(HomeTabs.defaultSelectedIndex(homeTabs));

        // R-05 异步刷新：缓存过期/缺失时抓取 region/list + topbar/combine。
        // HomeFetchGate ≥2s 串行（两请求自然拉开 ≥2s；每接口每冷启动 ≤1 请求）。
        refreshServerData();

        // fix-focus P1：初始焦点健壮化——官方冷启动即有首卡焦点。旧 tryInitialFocus
        // 一次性请求失败后无重试；且 5557（redroid/Android 13）冷启动处于触摸模式，
        // requestFocus 被一律拒绝（根因详见「初始焦点健壮化」段注释）。现由三处触发
        // converge 到 ensureInitialFocus：① 布局完成（本 pre-draw，首帧遍历后）；
        // ② onWindowFocusChanged(true)；③ 首页数据加载完成。仅在焦点缺失/无效时介入
        // （幂等守卫，不抢占用户操作）。
        contentRoot.getViewTreeObserver().addOnPreDrawListener(
                new ViewTreeObserver.OnPreDrawListener() {
                    @Override
                    public boolean onPreDraw() {
                        contentRoot.getViewTreeObserver().removeOnPreDrawListener(this);
                        ensureInitialFocus("layout-ready");
                        return true;
                    }
                });
        // 窗口在 onCreate 完成前已获焦点时在此直接触发兜底（pre-draw 亦会触发，幂等）。
        ensureInitialFocus("on-create");
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateTime();
        clockHandler.postDelayed(clockTick, 10_000);
        // regionpage-p1：分区管理页返回后按持久化结果刷新 tab 行（一致则跳过）
        applyManagedTabs();
        // 回到前台刷新登录态（可能刚登录/登出返回）
        refreshAccountAreas();
        // fix-coldstart-focus：从详情/播放返回首页的焦点确定性——窗口焦点回调
        // （onWindowFocusChanged）之外的冗余触发点。焦点有效（播放前卡片仍持焦）
        // 即 no-op（isValidFocus 守卫）；窗口未获焦时同样早退，由 window-focus
        // 触发点接手——不产生抢占。
        ensureInitialFocus("resume");
    }

    @Override
    protected void onPause() {
        super.onPause();
        clockHandler.removeCallbacks(clockTick);
    }

    private final Runnable clockTick = new Runnable() {
        @Override
        public void run() {
            updateTime();
            clockHandler.postDelayed(this, 10_000);
        }
    };

    private void updateTime() {
        tvTime.setText(clockFormat.format(new Date()));
    }

    // ---------------------------------------------------------------- 顶栏：气泡

    private void buildBubbles() {
        // fix-tabstart P1：官方气泡行 = 推荐位/历史收藏/账号 + 营销位（rvTopBubbles
        // [0,0][1184,51]，服务端 TopBarData 下发；GM-016/017/018/复审⑥）。药丸 3 项：16x16
        // bivLeftIcon + 文字 selector（焦点白药丸#eeeeee+字#212121/默认#26ffffff+字
        // #66eeeeee）；营销位：bivLogo 21x21 + 文字 #4dffffff 无药丸。
        // LEFT/RIGHT 遍历由 onKeyDown 按 bubbleViews 索引处理，CENTER 触发跳转。
        // fix-tabstart GM 复审⑥：官方气泡行 = 服务端 TopBarData 4 项（off_now 5555
        // 官方 iBiliTV 实测：推荐位「中国唱将2026」bivLeftIcon 16x16+文字 / 历史/收藏 /
        // 账号 / 营销位「年卡限时加赠」bivLogo 21x21），非静态 5 项（搜索/账号/历史收藏/
        // 在追/营销）。推荐位为动态推荐入口（官方落地页未接 → CENTER 到推荐 tab）。
        addBubble(getString(R.string.bubble_reco_default), new Runnable() {
            @Override
            public void run() {
                // fix-home-tab-refresh：推荐位气泡与 Tab 点击同一语义——已在推荐
                // tab 时点击 = 刷新该页；否则切页。
                onTabActivated(HomeTabs.defaultSelectedIndex(homeTabs));
            }
        });
        // liveentry：顶栏直播入口（本地固定项）——静态兜底无搜索气泡，按
        // 「气泡列表首位之后」稳定位置插入（同 buildServerBubbles 无搜索口径）。
        insertLiveBubble(1);
        addBubble(getString(R.string.bubble_history_fav), new Runnable() {
            @Override
            public void run() {
                // 官方 histfav 页（P1 GM-024）：P0 打开观看历史页
                startActivity(new Intent(MainActivity.this, HistoryActivity.class));
            }
        });
        // P3-5/G3-10：账号气泡 = 「我的」覆盖页入口气泡；记录视图供 BACK 关闭后焦点恢复。
        mineBubbleView = addBubble(getString(R.string.bubble_account), new Runnable() {
            @Override
            public void run() {
                showMineOverlay();
            }
        }, true);
        addMarketingBubble();
    }

    /** fix-home：营销位气泡（rvTopBubbles 第 5 项：bivLogo 21x21 + 营销文字，无药丸）。
     *  CENTER → 账号区覆盖页（官方 VIP 购买页未接入，营销位=年卡权益入口）。 */
    private void addMarketingBubble() {
        View bubble = LayoutInflater.from(this)
                .inflate(R.layout.item_bubble_marketing, bubbleList, false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                getResources().getDimensionPixelSize(R.dimen.bubble_h));
        lp.rightMargin = getResources().getDimensionPixelSize(R.dimen.bubble_gap);
        bubbleList.addView(bubble, lp);
        bubbleViews.add(bubble);
        // audit7 FAIL-1：气泡行统一关闭系统默认焦点高亮——营销位根背景原 @null 无圆角
        // 轮廓，Android 12+ 系统高亮按矩形轮廓绘制 = 灰色方角背板（04_tab_focus3 实测）。
        // 焦点指示改应用自绘圆角胶囊 bg_bubble_marketing（默认透明=官方无药丸实证）。
        disableSystemFocusHighlight(bubble);
        bubble.setBackgroundResource(R.drawable.bg_bubble_marketing);
        bubble.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // P3-5：营销位 = 账号区/VIP 权益覆盖页入口；记录触发气泡供 BACK 焦点恢复
                overlaySourceBubble = bubble;
                showMineOverlay();
                tabScroll.post(MainActivity.this::syncTabRowVisibility);
            }
        });
    }

    private View addBubble(String text, final Runnable action) {
        return addBubble(text, action, false);
    }

    /** 静态气泡构建；opensMine=true 标记该气泡打开「我的」覆盖页（记录触发视图供焦点恢复）。
     *  返回气泡视图（调用方记录账号气泡 mineBubbleView）。 */
    private View addBubble(String text, final Runnable action, final boolean opensMine) {
        View bubble = LayoutInflater.from(this)
                .inflate(R.layout.item_bubble, bubbleList, false);
        TextView bubbleText = bubble.findViewById(R.id.bubble_text);
        bubbleText.setText(text);
        // 高度必须取 item_bubble 的 bubble_h(21.33dp=32px)：
        // 此前用 WRAP_CONTENT 覆写 LayoutParams 导致气泡实测高 23px（审查 §5.3）。
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                getResources().getDimensionPixelSize(R.dimen.bubble_h));
        lp.rightMargin = getResources().getDimensionPixelSize(R.dimen.bubble_gap);
        bubbleList.addView(bubble, lp);
        bubbleViews.add(bubble);
        // audit7 FAIL-1：气泡行统一关闭系统默认焦点高亮（焦点态由 bg_bubble 药丸自绘）。
        disableSystemFocusHighlight(bubble);
        bubble.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (opensMine) {
                    overlaySourceBubble = v;
                }
                action.run();
                // 搜索气泡会 requestFocus 到内容区输入框：焦点离开 tab/气泡区后
                // 无焦点监听触发，需手动同步 tab 行显隐
                tabScroll.post(MainActivity.this::syncTabRowVisibility);
            }
        });
        // 气泡仅焦点高亮，CENTER/点击才触发跳转（避免 UP 到气泡行即误跳转）
        return bubble;
    }

    // ---------------------------------------------------------------- R-05：服务端数据刷新

    /**
     * R-05：异步抓取 region/list（tab）+ topbar/combine（气泡）。两端点经
     * {@link HomeFetchGate}（≥2s 串行风控闸，预约制：两请求自然拉开 ≥2s；
     * 每接口每冷启动 ≤1 请求，缓存命中 0 请求）。失败保持当前数据（静态兜底
     * 或旧缓存），不重试放大请求量（风控预算：任务规格「请求 ≥2s、少请求」）。
     */
    private void refreshServerData() {
        final Context ctx = getApplicationContext();
        HomeFetchGate.run(new Runnable() {
            @Override
            public void run() {
                ServerTabSource.fetchTabs(ctx, new BiliClient.Callback<List<CategoryMeta>>() {
                    @Override
                    public void onSuccess(List<CategoryMeta> tabs) {
                        applyServerTabs(tabs);
                    }

                    @Override
                    public void onError(String reason) {
                        Log.w(TAG, "region/list failed, keep current tabs: " + reason);
                    }
                });
            }
        });
        HomeFetchGate.run(new Runnable() {
            @Override
            public void run() {
                ServerTabSource.fetchTopBar(ctx,
                        new BiliClient.Callback<TvTabModels.TopBarData>() {
                            @Override
                            public void onSuccess(TvTabModels.TopBarData data) {
                                applyServerTopBar(data);
                            }

                            @Override
                            public void onError(String reason) {
                                Log.w(TAG, "topbar/combine failed, keep current bubbles: "
                                        + reason);
                            }
                        });
            }
        });
    }

    /**
     * 服务端 tab 列表（fetchTabs 已按官方 14 项骨架校对，见
     * {@link ServerTabSource#reconcileToOfficial}）生效：与当前列表一致 → 跳过
     * （防无谓重建）；否则整体重建 tab 行。选中态按「内容页类型」保持（重建前
     * 所在 page 在新列表首个同 page 的索引；无则 defaultSelectedIndex）。页面
     * 缓存数组随 tabCount 重建（旧页 View 随 selectTab 换页脱离视图树）。
     */
    private void applyServerTabs(List<CategoryMeta> serverTabs) {
        if (serverTabs == null || serverTabs.isEmpty()) {
            return;
        }
        if (isSameTabs(homeTabs, serverTabs)) {
            return;
        }
        int keepPage = selectedTab >= 0 && selectedTab < homeTabs.size()
                ? homeTabs.get(selectedTab).page : -1;
        homeTabs.clear();
        homeTabs.addAll(serverTabs);
        // regionpage-p1：服务端列表生效后同步基准骨架并重新叠加分区管理自定义
        // （顺序/启停以 tab 名为键，reconcileToOfficial 同名骨架下对服务端列表同样成立）
        baseTabs.clear();
        baseTabs.addAll(serverTabs);
        homeTabs.clear();
        homeTabs.addAll(RegionStore.managedTabs(this, serverTabs));
        rebuildTabRow(keepPage);
    }

    /**
     * regionpage-p1：分区管理页返回后按持久化结果刷新 tab 行（onResume 触发）。
     * 基准 = baseTabs（完整骨架）；与当前行一致 → 跳过（防无谓重建）。
     */
    private void applyManagedTabs() {
        if (baseTabs.isEmpty()) {
            return;
        }
        List<CategoryMeta> managed = RegionStore.managedTabs(this, baseTabs);
        if (isSameTabs(homeTabs, managed)) {
            return;
        }
        int keepPage = selectedTab >= 0 && selectedTab < homeTabs.size()
                ? homeTabs.get(selectedTab).page : -1;
        homeTabs.clear();
        homeTabs.addAll(managed);
        rebuildTabRow(keepPage);
    }

    /** 重建 tab 行：调用方已把目标列表置入 homeTabs 并算好 keepPage（-1/无匹配→默认页）。 */
    private void rebuildTabRow(int keepPage) {
        int n = homeTabs.size();
        tabViews = new View[n];
        pages = new View[n];
        feedPages = new PageController[n];
        tabStarted = new boolean[n];
        tabRow.removeAllViews();
        buildTabs();
        int idx = -1;
        for (int i = 0; i < n; i++) {
            if (homeTabs.get(i).page == keepPage) {
                idx = i;
                break;
            }
        }
        if (idx < 0) {
            idx = HomeTabs.defaultSelectedIndex(homeTabs);
        }
        selectTab(idx);
        // 重建后焦点可能悬空（旧 tab View 已移除）→ 收敛到初始焦点逻辑
        ensureInitialFocus("tabs-rebuild");
    }

    /** 两 tab 列表是否等价（名称/类型/图/页面路由全同 → 无需重建）。 */
    private static boolean isSameTabs(List<CategoryMeta> a, List<CategoryMeta> b) {
        if (a == null || b == null || a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            CategoryMeta x = a.get(i);
            CategoryMeta y = b.get(i);
            if (x == null || y == null
                    || !TextUtils.equals(x.name, y.name)
                    || x.type != y.type
                    || !TextUtils.equals(x.image, y.image)
                    || x.page != y.page
                    || x.pgcType != y.pgcType) {
                return false;
            }
        }
        return true;
    }

    /** 服务端气泡生效：重建气泡行；不可渲染（空 items）→ 保持当前静态气泡。 */
    private void applyServerTopBar(TvTabModels.TopBarData data) {
        if (data == null || !hasRenderableItems(data)) {
            Log.w(TAG, "topbar items 不可渲染，保持当前气泡");
            return;
        }
        bubbleList.removeAllViews();
        bubbleViews.clear();
        // P3-5/G3-10：气泡行整体重建 → 旧入口气泡视图失效，清空引用防 BACK 焦点
        // 恢复指向已脱离视图树的节点（重建后由 addBubble/addServerBubble 重记录）
        mineBubbleView = null;
        overlaySourceBubble = null;
        buildServerBubbles(data);
    }

    /** topbar data 是否含可渲染项（name/icon 至少其一非空；104 空占位项剔除）。 */
    private static boolean hasRenderableItems(TvTabModels.TopBarData data) {
        if (data == null || data.items == null) {
            return false;
        }
        for (TvTabModels.TopBarItem item : data.items) {
            if (isRenderableItem(item)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isRenderableItem(TvTabModels.TopBarItem item) {
        if (item == null) {
            return false;
        }
        boolean hasName = item.name != null && !item.name.trim().isEmpty();
        boolean hasIcon = item.icon != null && !item.icon.isEmpty();
        return hasName || hasIcon;
    }

    /**
     * 按 topbar/combine items 渲染气泡行（服务端顺序）：
     * 101 搜索 → item_bubble_server + Glide(item.icon) → SearchActivity；
     * 103 个人中心 → item_bubble_server + Glide(item.icon) → 账号覆盖页；
     * 4 营销位 → item_bubble_marketing + Glide(item.icon) logo → yst://uri
     * （无处理器 → Toast 提示，任务规格）；其他有 name/icon 项 → 通用气泡
     * （uri 尝试 VIEW，失败 Toast）。red_dot>0 → 药丸右上红点；lottie_url
     * 无播放器不消费（官方 lottie 动画降级静态图标）。bubble{text,...} →
     * 频率许可时追加提示气泡（点击关闭）。全部不可渲染 → 静态 4 气泡兜底。
     * liveentry：气泡行内另插入本地固定「直播」气泡（搜索右侧；无搜索项时
     * 列表首位之后），不依赖服务端下发——服务端缺失/加载失败路径经
     * applyServerTopBar 早退或 buildBubbles 兜底均保留该入口。
     */
    private void buildServerBubbles(TvTabModels.TopBarData data) {
        boolean any = false;
        int searchIndex = -1;
        if (data != null && data.items != null) {
            for (TvTabModels.TopBarItem item : data.items) {
                if (!isRenderableItem(item)) {
                    continue;
                }
                if (item.type == 4) {
                    addMarketingServerBubble(item);
                } else {
                    addServerBubble(item);
                    if (item.type == 101) {
                        searchIndex = bubbleViews.size() - 1;
                    }
                }
                any = true;
            }
        }
        if (!any) {
            // 服务端无可用项 → 官方当前态静态 4 气泡（推荐位/历史收藏/账号/营销位）
            buildBubbles();
            return;
        }
        // liveentry：直播入口插入搜索气泡右侧；服务端未下发搜索项时退到
        // 「气泡列表首位之后」（min(1, size)），保证位置稳定且恒存在。
        insertLiveBubble(searchIndex >= 0
                ? searchIndex + 1 : Math.min(1, bubbleViews.size()));
        TvTabModels.TopBarBubble hint = data.bubble;
        if (hint != null && hint.text != null && !hint.text.trim().isEmpty()
                && hint.frequency != 0 && hintGateAllows(hint.frequency)) {
            addHintBubble(hint.text.trim());
        }
    }

    /** 气泡提示频率闸：frequency=1 → 每日一次（Prefs 日期键）；>1 → 每次加载。 */
    private boolean hintGateAllows(int frequency) {
        if (frequency > 1) {
            return true;
        }
        try {
            java.util.Calendar cal = java.util.Calendar.getInstance();
            int day = cal.get(java.util.Calendar.YEAR) * 1000
                    + cal.get(java.util.Calendar.DAY_OF_YEAR);
            android.content.SharedPreferences prefs = getSharedPreferences(
                    "tv_server_tabs", Context.MODE_PRIVATE);
            int last = prefs.getInt("hint_last_day", 0);
            if (last == day) {
                return false;
            }
            prefs.edit().putInt("hint_last_day", day).apply();
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "hint gate failed", e);
            return true;
        }
    }

    /** 服务端通用气泡（搜索 101/个人中心 103/其他项）：图标 Glide + 文案 + 红点。 */
    private void addServerBubble(final TvTabModels.TopBarItem item) {
        View root = LayoutInflater.from(this)
                .inflate(R.layout.item_bubble_server, bubbleList, false);
        ImageView icon = root.findViewById(R.id.bubble_left_icon);
        TextView text = root.findViewById(R.id.bubble_text);
        View dot = root.findViewById(R.id.bubble_red_dot);
        String label = item.name == null ? "" : item.name.trim();
        if (label.isEmpty()) {
            if (item.type == 101) {
                label = getString(R.string.bubble_search);
            } else if (item.searchExtWord != null && !item.searchExtWord.isEmpty()) {
                label = item.searchExtWord;
            }
        }
        if (text != null) {
            text.setText(label);
            text.setVisibility(label.isEmpty() ? View.GONE : View.VISIBLE);
        }
        // dump 身份键（官方气泡节点语义）：根节点 content-desc = 文案
        root.setContentDescription(label);
        if (icon != null) {
            String iconUrl = item.icon != null && !item.icon.isEmpty()
                    ? item.icon : item.iconFocus;
            if (iconUrl != null && !iconUrl.isEmpty()) {
                Glide.with(this).load(iconUrl).into(icon);
                icon.setVisibility(View.VISIBLE);
            } else {
                icon.setVisibility(View.GONE);
            }
        }
        if (dot != null) {
            dot.setVisibility(item.redDot > 0 ? View.VISIBLE : View.GONE);
        }
        root.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // P3-5/G3-10：个人中心气泡（103）= 覆盖页入口气泡 → 记录触发视图
                if (item.type == 103) {
                    overlaySourceBubble = root;
                }
                onServerBubbleClick(item);
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                getResources().getDimensionPixelSize(R.dimen.bubble_h));
        lp.rightMargin = getResources().getDimensionPixelSize(R.dimen.bubble_gap);
        bubbleList.addView(root, lp);
        bubbleViews.add(root);
        // audit7 FAIL-1：气泡行统一关闭系统默认焦点高亮（焦点态由 bg_bubble 药丸自绘）。
        disableSystemFocusHighlight(root);
        // P3-5/G3-10：个人中心气泡（103）记录为覆盖页入口气泡（BACK 焦点恢复目标）
        if (item.type == 103) {
            mineBubbleView = root;
        }
        // 气泡仅焦点高亮，CENTER/点击才触发跳转（同静态气泡语义）
    }

    /** liveentry：顶栏「直播」气泡（本地固定项，用户需求「直播入口应该在顶栏」）。
     *  复用 item_bubble_server 服务端气泡样式（图标+文案+bg_bubble 焦点药丸，
     *  焦点态/横移语义与既有气泡完全一致——横移由 onKeyDown 按 bubbleViews 索引
     *  驱动，本气泡入列即自动纳入，两端不绕回行为不变）；图标为本地矢量素材
     *  ic_bubble_live，不依赖服务端下发。CENTER → LiveSquareActivity。
     *  @param index 气泡行插入位置（搜索气泡右侧；无搜索项时列表首位之后）。 */
    private void insertLiveBubble(int index) {
        View bubble = LayoutInflater.from(this)
                .inflate(R.layout.item_bubble_server, bubbleList, false);
        ImageView icon = bubble.findViewById(R.id.bubble_left_icon);
        TextView text = bubble.findViewById(R.id.bubble_text);
        View dot = bubble.findViewById(R.id.bubble_red_dot);
        String label = getString(R.string.bubble_live);
        if (text != null) {
            text.setText(label);
            text.setVisibility(View.VISIBLE);
        }
        if (icon != null) {
            icon.setImageResource(R.drawable.ic_bubble_live);
            icon.setVisibility(View.VISIBLE);
        }
        if (dot != null) {
            dot.setVisibility(View.GONE);
        }
        // dump 身份键（同服务端气泡口径）：根节点 content-desc = 文案
        bubble.setContentDescription(label);
        // audit7 FAIL-1 同口径：关闭系统默认焦点高亮（焦点态由 bg_bubble 药丸自绘）
        disableSystemFocusHighlight(bubble);
        bubble.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, LiveSquareActivity.class));
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                getResources().getDimensionPixelSize(R.dimen.bubble_h));
        lp.rightMargin = getResources().getDimensionPixelSize(R.dimen.bubble_gap);
        int pos = Math.max(0, Math.min(index,
                Math.min(bubbleList.getChildCount(), bubbleViews.size())));
        bubbleList.addView(bubble, pos, lp);
        bubbleViews.add(pos, bubble);
    }

    /** 服务端气泡点击路由：101 → 搜索页；103 → 账号覆盖页；其余 → uri/提示。 */
    private void onServerBubbleClick(TvTabModels.TopBarItem item) {
        if (item.type == 101) {
            // 官方搜索入口：内容区覆盖页（与静态搜索入口同行为）
            startActivity(new Intent(MainActivity.this, SearchActivity.class));
        } else if (item.type == 103) {
            showMineOverlay();
        } else {
            openUriOrToast(item.uri);
        }
        // 焦点离开气泡区后无监听触发，手动同步 tab 行显隐（同 addBubble）
        tabScroll.post(new Runnable() {
            @Override
            public void run() {
                syncTabRowVisibility();
            }
        });
    }

    /** 营销位气泡（type=4）：bivLogo Glide(item.icon) + 文案；点击 → yst://uri。 */
    private void addMarketingServerBubble(final TvTabModels.TopBarItem item) {
        View bubble = LayoutInflater.from(this)
                .inflate(R.layout.item_bubble_marketing, bubbleList, false);
        ImageView logo = bubble.findViewById(R.id.biv_logo);
        TextView tv = bubble.findViewById(R.id.tv_marketing);
        String label = item.name == null ? "" : item.name.trim();
        if (tv != null) {
            tv.setText(label.isEmpty() ? getString(R.string.marketing_text) : label);
        }
        if (logo != null) {
            String iconUrl = item.icon != null && !item.icon.isEmpty()
                    ? item.icon : item.iconFocus;
            if (iconUrl != null && !iconUrl.isEmpty()) {
                Glide.with(this).load(iconUrl).into(logo);
            }
            // dump 身份键：logo content-desc = 营销文案（官方 bivLogo 语义）
            logo.setContentDescription(
                    label.isEmpty() ? getString(R.string.marketing_text) : label);
        }
        bubble.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // P3-5：营销位点击恒路由到 VIP 权益覆盖页链路——
                // 有 uri 走 openUriOrToast（yst:// → 覆盖页；其余 VIEW/Toast），
                // 无 uri（服务端缺字段）直接落覆盖页，不再死端 Toast 后焦点悬空。
                overlaySourceBubble = bubble;
                if (item.uri == null || item.uri.trim().isEmpty()) {
                    showMineOverlay();
                } else {
                    openUriOrToast(item.uri);
                }
                tabScroll.post(new Runnable() {
                    @Override
                    public void run() {
                        syncTabRowVisibility();
                    }
                });
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                getResources().getDimensionPixelSize(R.dimen.bubble_h));
        lp.rightMargin = getResources().getDimensionPixelSize(R.dimen.bubble_gap);
        bubbleList.addView(bubble, lp);
        bubbleViews.add(bubble);
        // audit7 FAIL-1：营销位服务端气泡同静态营销位——关闭系统高亮 + 圆角胶囊背板。
        disableSystemFocusHighlight(bubble);
        bubble.setBackgroundResource(R.drawable.bg_bubble_marketing);
    }

    /**
     * 营销位/通用项 URI 打开：官方 yst:// 等 scheme 本机无处理器 →
     * ActivityNotFoundException/SecurityException → Toast 提示（任务规格
     * 「营销→yst://uri（无处理则提示）」）。
     */
    private void openUriOrToast(String uri) {
        if (uri == null || uri.isEmpty()) {
            Toast.makeText(this, R.string.topbar_uri_unsupported,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        // G5-10：营销位 yst://（官方 type=19 由 APK 内营销/VIP 页承接）。
        // 官方 VIP 售卖页为 H5/支付碎片（VipActivity/PayActivity，无布局 dump
        // 证据，复刻即臆造）→ 路由到现有「我的」覆盖页 VIP 卡（开通超级大会员），
        // 消除开发者 Toast「营销入口暂不支持」，营销入口进入 VIP 权益区。
        if (uri.startsWith("yst://")) {
            showMineOverlay();
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(uri)));
        } catch (RuntimeException e) {
            Log.w(TAG, "uri not handled: " + uri, e);
            Toast.makeText(this,
                    getString(R.string.topbar_uri_unsupported_fmt, uri),
                    Toast.LENGTH_SHORT).show();
        }
    }

    /** 气泡提示（topbar data.bubble.text）：行尾追加，点击关闭（移除自身）。 */
    private void addHintBubble(final String hintText) {
        View root = LayoutInflater.from(this)
                .inflate(R.layout.item_bubble_server, bubbleList, false);
        ImageView icon = root.findViewById(R.id.bubble_left_icon);
        TextView text = root.findViewById(R.id.bubble_text);
        View dot = root.findViewById(R.id.bubble_red_dot);
        if (icon != null) {
            icon.setVisibility(View.GONE);
        }
        if (dot != null) {
            dot.setVisibility(View.GONE);
        }
        if (text != null) {
            text.setText(hintText);
        }
        root.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                bubbleViews.remove(root);
                ((ViewGroup) root.getParent()).removeView(root);
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                getResources().getDimensionPixelSize(R.dimen.bubble_h));
        lp.rightMargin = getResources().getDimensionPixelSize(R.dimen.bubble_gap);
        bubbleList.addView(root, lp);
        bubbleViews.add(root);
        // audit7 FAIL-1：气泡行统一关闭系统默认焦点高亮（焦点态由 bg_bubble 药丸自绘）。
        disableSystemFocusHighlight(root);
    }

    // ---------------------------------------------------------------- 顶栏：Tab 行

    private void buildTabs() {
        LayoutInflater inflater = LayoutInflater.from(this);
        // fix-home P0：服务端样式 tab 行——HomeTabs 14 项（文字/图片混合）：
        // 文字 tab 焦点即选中切页；图片 tab（首页/推广位）官方实测宽 78px（位0）/
        // 96px（位2）不可聚焦、点击进入对应页（setupImageTab）。
        for (int i = 0; i < homeTabs.size(); i++) {
            final int index = i;
            final CategoryMeta tabDef = homeTabs.get(i);
            View tab = inflater.inflate(R.layout.item_tab, tabRow, false);
            if (tabDef.isImage()) {
                setupImageTab(tab, tabDef, index);
                tabViews[i] = tab;
                tabRow.addView(tab);
                continue;
            }
            TextView title = tab.findViewById(R.id.tab_title);
            title.setText(tabDef.name);
            // P3-1（replica-audit6 G3-xx）：统一文字 tab 焦点框——应用自绘焦点描边
            // （bg_tab_focus_frame，state_focused 白圆角描边，见 item_tab.xml），并关闭
            // 系统默认焦点高亮（Android 12+）：旧「程序化 requestFocus 无框 / D-pad
            // 焦点搜索有系统框」混用态导致「推荐」与「国创」焦点框不一致。
            disableSystemFocusHighlight(tab);
            tab.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    // fix-home-tab-refresh：显式点击统一入口——重复点击当前 Tab 走
                    // 刷新语义（onTabActivated），切换 Tab 仍走 selectTab。
                    // 注意：焦点路径（onFocusChange 焦点即选中）绝不触发刷新。
                    onTabActivated(index);
                }
            });
            // iBiliTV MainTitleRecyclerAdapter：焦点即选中切页
            // （restoreTabFocus 期间 suppressFocusSelect 抑制，避免图片 tab 占选中位引发切页）
            tab.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    // fix-home：焦点变化必刷三态视觉——聚焦不选中（suppress）场景
                    // 同样需要焦点态视觉（焦点 = #212121 + bold，下划线随焦点显示，
                    // 见 updateTabVisuals）
                    updateTabVisuals();
                    if (hasFocus && !suppressFocusSelect) {
                        selectTab(index);
                    }
                    tabScroll.post(new Runnable() {
                        @Override
                        public void run() {
                            syncTabRowVisibility();
                        }
                    });
                }
            });
            tabViews[i] = tab;
            tabRow.addView(tab);
        }

        // GM-015：「有更新」角标（官方 follow_update_tex，item_tab.xml 默认 gone、tab 右上）
        // 不再占位常显——显隐由追更接口数据到位后按 tab 驱动接入（P1）。

        // ---- p3b-p1 G3-05：分区管理入口恢复（官方 tab1/rec/home 截图右端「✎ 分区管理」；
        // 252945c R-20 误删——旧 dump 判据有误，replica-audit4 截图实证官方存在）。
        // 可聚焦入口（selector 三态样式按官方：底 #26eeeeee/#eeeeee、图标 focused 染黑、
        // 文字 #b3ffffff/#212121）。
        // regionpage-p1 G5-01：官方 setting_custom_tab 入口接真实分区管理页
        // （HomeCategorySettingsFragment 复刻 RegionManageActivity），替换原「待接入」Toast。
        // 分区管理非内容 tab：聚焦不切页（不触发 selectTab）。
        View regionTab = inflater.inflate(R.layout.item_region_tab, tabRow, false);
        // P3-1：分区管理入口自带药丸焦点底（item_region_tab selector），同样关闭
        // 系统默认焦点高亮，保证全 tab 行焦点指示口径一致（应用自绘）。
        disableSystemFocusHighlight(regionTab);
        regionTab.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, RegionManageActivity.class));
            }
        });
        regionTab.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                tabScroll.post(new Runnable() {
                    @Override
                    public void run() {
                        syncTabRowVisibility();
                    }
                });
            }
        });
        tabRow.addView(regionTab);

        updateTabVisuals();
    }

    /** fix-home P0：图片 tab（官方 ScalableImageView iv_title 服务端 banner）：
     *  fix-home2 宽度改官方真机实测——位0 首页 78px / 位2 推广 96px（off_* states
     *  iv_title 78x37 @37,70、96x37 @189,70），高 37.33px 由 ViewStub LayoutParams
     *  接管（推广位代码覆盖 img_tab_w_promo）；
     *  不可聚焦（官方焦点搜索跳过：从首页图片 tab 按 RIGHT 直接到「在追」）；
     *  点击进入对应页（targetTab；服务端 banner 链接未接 → 占位页）。 */
    private void setupImageTab(View view, CategoryMeta tabDef, int index) {
        View title = view.findViewById(R.id.tab_title);
        if (title != null) {
            title.setVisibility(View.GONE);
        }
        View underline = view.findViewById(R.id.tab_underline);
        if (underline != null) {
            underline.setVisibility(View.GONE);
        }
        View badge = view.findViewById(R.id.tab_update_badge);
        if (badge != null) {
            badge.setVisibility(View.GONE);
        }
        view.setFocusable(false);
        view.setFocusableInTouchMode(false);
        view.setClickable(true);
        final int target = tabDef.targetTab;
        view.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // fix-home-tab-refresh：显式点击统一入口（图片 tab 不可聚焦，
                // 仅触摸点击可达；与文字 tab 同一刷新语义）。
                if (target >= 0 && target < homeTabs.size()) {
                    onTabActivated(target);
                }
            }
        });
        // fix-home2：ViewStub inflate 后以 ViewStub LayoutParams 接管尺寸；宽度按官方
        // 真机实测（replica-audit/states off_* iv_title bounds）——位0 首页图片 tab
        // 78px（ViewStub 默认 img_tab_w_home=52dp），位2 推广图片 tab 96px
        // （img_tab_w_promo=64dp，此处覆盖）；高 37.33px（img_tab_h=24.89dp）。
        ViewStub vsImageTitle = view.findViewById(R.id.vs_image_title_view);
        if (vsImageTitle != null) {
            View inflatedTitle = vsImageTitle.inflate();
            // fix-tabstart GM 复审⑤ / R-05：图片 tab banner = 服务端 image URL
            // （Glide 加载；image 空回退 imageFocused/image_selected_v2，再回退
            // 本地 imageRes 默认图）+ 不可聚焦；content-desc = tab 名称
            // （dump 身份键，官方 iv_title 语义）。
            if (inflatedTitle instanceof ImageView) {
                ImageView iv = (ImageView) inflatedTitle;
                String url = tabDef.image;
                if (url == null || url.isEmpty()) {
                    url = tabDef.imageFocused;
                }
                if (url != null && !url.isEmpty()) {
                    Glide.with(this).load(url).into(iv);
                    iv.setBackgroundColor(android.graphics.Color.TRANSPARENT);
                } else if (tabDef.imageRes != 0) {
                    iv.setImageResource(tabDef.imageRes);
                    iv.setBackgroundColor(android.graphics.Color.TRANSPARENT);
                }
                if (tabDef.name != null) {
                    iv.setContentDescription(tabDef.name);
                }
            }
            // R-05：图片 tab 宽度——服务端 image_size 映射（imageWidthRes）优先；
            // 静态 tab（imageWidthRes=0）保持官方实测（位0 首页 78px / 位2 推广
            // 96px，fix-home2），行为不变。
            int widthRes = tabDef.imageWidthRes != 0 ? tabDef.imageWidthRes
                    : (tabDef.page == HomeTabs.PAGE_PROMO
                            ? R.dimen.img_tab_w_promo : R.dimen.img_tab_w_home);
            ViewGroup.LayoutParams lp = inflatedTitle.getLayoutParams();
            if (lp != null) {
                lp.width = Math.round(getResources().getDimension(widthRes));
                inflatedTitle.setLayoutParams(lp);
            }
        }
    }

    /** P3-1：关闭系统默认焦点高亮（Android 12+ View defaultFocusHighlight 白框），
     *  焦点指示统一走应用自绘（item_tab 焦点描边 selector / 分区管理药丸）；
     *  API<31 系统无该高亮，no-op。 */
    private static void disableSystemFocusHighlight(View v) {
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            v.setDefaultFocusHighlightEnabled(false);
        }
    }

    /** tab 三态视觉（官方 SPEC §1.4/§3.2 + decoded 树取证；GM-008/官方审计#124 修正焦点字色）：
     *  焦点（优先）= 深色字 #212121 + bold + red_line 下划线，无背景（官方焦点 tab
     *  为深色字非白字；白底药丸仅气泡布局引用、tab 无——replica-audit/REPORT.md）；
     *  选中（未聚焦）= 白字 #ffffffff + red_line 下划线（常规字重）；
     *  默认 = white_70 #b3ffffff 无下划线。
     *  官方焦点即选中切页（setCurrentItem），聚焦 tab 同时为选中，视觉以焦点态为准。 */
    private void updateTabVisuals() {
        for (int i = 0; i < tabViews.length; i++) {
            View tab = tabViews[i];
            if (tab == null) {
                continue;
            }
            TextView title = tab.findViewById(R.id.tab_title);
            View underline = tab.findViewById(R.id.tab_underline);
            if (title == null) {
                continue;
            }
            boolean selected = i == selectedTab;
            // fix-tabstart：官方 dump 选中 tab 节点 selected=true（off_01/off_now
            // 推荐 tab）；同步 View selected 态供无障碍树/dump 断言（selector 无
            // state_selected 项，视觉不变）。
            tab.setSelected(selected);
            boolean focused = tab.hasFocus();
            boolean imageTab = i < homeTabs.size() && homeTabs.get(i).isImage();
            if (focused) {
                // GM-008/官方审计#124：官方焦点 tab = 深色字 #212121 + bold（非白字；
                // 白底药丸仅气泡布局有、tab 无）。焦点优先于选中（官方焦点即切页
                // setCurrentItem，聚焦 tab 同时为选中），下划线口径不变。图片 tab
                // 不可聚焦，不走本分支（14 tab 结构/文案不变）。
                title.setTextColor(androidx.core.content.ContextCompat.getColor(
                        this, R.color.focus_ink));
                title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                underline.setVisibility(imageTab ? View.GONE : View.VISIBLE);
            } else if (selected) {
                // 官方选中态：白字 + red_line 下划线（常规字重，非 bold）
                title.setTextColor(androidx.core.content.ContextCompat.getColor(
                        this, R.color.white));
                title.setTypeface(android.graphics.Typeface.DEFAULT);
                underline.setVisibility(!imageTab ? View.VISIBLE : View.GONE);
            } else {
                // 官方默认态：white_70 #b3ffffff
                title.setTextColor(androidx.core.content.ContextCompat.getColor(
                        this, R.color.white_70));
                title.setTypeface(android.graphics.Typeface.DEFAULT);
                underline.setVisibility(View.GONE);
            }
        }
    }

    /**
     * G5-12：切页转场。官方首页以 ViewPager 承载 tab 内容（off_tab_zz.xml
     * view_pager 全屏），切页具备过渡；我方旧实现 contentRoot.removeAllViews/
     * addView 直接换页、无过渡（REMAINING-GAPS4 G5-12）。此处加入轻量
     * 淡入+右滑入（220ms，Decelerate）近似官方切页转场，不引入 ViewPager 依赖。
     */
    private void swapContentPage(View page) {
        if (page == null) {
            return;
        }
        // fix-tab-overlay-heal-crash（P0）L3：重入守卫——contentRoot 变更窗口内，框架
        // 焦点重分配可同步重入 swapContentPage（旧焦点在被移除视图内 → 焦点重分配 →
        // 持焦 tab onFocusChange → selectTab → swap；verify-v30 A' 实证根因：嵌套
        // addView 破坏子数组/父指针）→ 跳过本次重入，外层变更自身收敛到终态。
        if (contentMutating) {
            Log.w(TAG, "swap[reentrant-skip] page=" + page.getClass().getSimpleName()
                    + " (content mutation in flight)");
            return;
        }
        // fix-tab-overlay（audit-visual-gaps2 P1-2 实证：点「在追」/「预约」后 rcmd
        // 行卡页与新页在 content_root 内并存叠合渲染、tab 选中态滞留旧 tab）：
        // content_root 的不变量是「任意时刻仅承载一个页面 View」。旧守卫
        // getChildAt(0)==page 在「child0 恰为目标页但同时存在残留子 View」时直接
        // early-return，残留页因此永远不被收敛（后续同页 swap 全部被守卫拦截），
        // 叠合状态自锁。改为仅当「目标页是唯一子 View」时才 early-return；其余
        // 情况一律 removeAllViews+addView 强制收敛到单页不变量。
        if (contentRoot.getChildCount() == 1 && contentRoot.getChildAt(0) == page) {
            return;
        }
        // fix-tab-overlay-heal-crash（P0）L1：防御性 detach + 变更窗口——「残留父
        // detach → removeAllViews → addView」整个序列置于 contentMutating 窗口内
        // （重入被方法首部守卫拦截）。addView 前把 page 从其真实父显式移除：父指针
        // 残留（含 contentRoot 自身陈旧父指针/子数组不一致）时 addView 必抛
        // IllegalStateException（verify-v30 A' 实证 2/2：checkPageInvariant heal 路径
        // 的 addView 遇陈旧父）。类型检查：仅 ViewGroup 父走 removeView；ViewParent
        // 接口契约不含 removeView，非 ViewGroup 父交由下方 detach-stuck 兜底。
        contentMutating = true;
        try {
            ViewParent staleParent = page.getParent();
            if (staleParent != null) {
                Log.w(TAG, "swap[detach] page=" + page.getClass().getSimpleName()
                        + " parent=" + (staleParent == contentRoot ? "contentRoot"
                            : staleParent.getClass().getSimpleName())
                        + " inParentArray=" + (staleParent instanceof ViewGroup
                            ? ((ViewGroup) staleParent).indexOfChild(page) : -1)
                        + " contentChildCount=" + contentRoot.getChildCount());
                if (staleParent instanceof ViewGroup) {
                    ((ViewGroup) staleParent).removeView(page);
                }
                if (page.getParent() != null) {
                    // 残留幽灵：父指针非空但父子数组不含该视图（重入 addView 破坏
                    // 数组——verify-v30 A' 崩溃现场）——removeView 无法 detach。
                    // 废弃引用它的缓存槽位（下次访问重建新实例），放弃本次 swap，
                    // 绝不崩溃。
                    Log.w(TAG, "swap[detach-stuck] page=" + page.getClass().getSimpleName()
                            + " — parent unremovable; invalidating cache slot");
                    invalidateStalePageCache(page);
                    return;
                }
            }
            contentRoot.removeAllViews();
            contentRoot.addView(page);
        } finally {
            contentMutating = false;
        }
        page.setAlpha(0f);
        page.setTranslationX(48f);
        page.animate().alpha(1f).translationX(0f)
                .setDuration(220)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .start();
    }

    /**
     * fix-tab-overlay-heal-crash：只读不变量观察（不收敛、不 swap）。
     *
     * <p>旧 checkPageInvariant 的 heal（不变量破坏时经 {@link #swapContentPage(View)}
     * 强制收敛）已删除：swapContentPage 守卫已改为 getChildCount()==1 &amp;&amp;
     * getChildAt(0)==page，下一次任何 swap 自身就会强制收敛到单页——heal 是冗余的
     * 第二条收敛路径，且该路径（heal → swap）正是 verify-v30 A' 崩溃的直接触发者
     * （在覆盖页与焦点重分配的交错窗口里跑）。冗余收敛路径 = 额外崩溃面。</p>
     *
     * <p>本方法只读观察：发现「无覆盖页打开时 content_root 唯一子 View !=
     * pages[selectedTab]」只打 tabInvariant[broken] 日志 + 累计计数（含 expect 是否
     * 直接子——区分「残留多子叠合」与「幽灵父指针」两类异常态），为将来竞态定位留
     * 证据；收敛交由下一次 swapContentPage 的强制单页守卫。挂载点同旧 heal：
     * {@link #selectTab(int)} 与 {@link #syncTabRowVisibility()} post。</p>
     */
    private void logPageInvariantIfBroken(String reason) {
        if (overlayPage != null || contentRoot == null) {
            return;
        }
        if (selectedTab < 0 || selectedTab >= pages.length || pages[selectedTab] == null) {
            return;
        }
        View expect = pages[selectedTab];
        if (contentRoot.getChildCount() == 1 && contentRoot.getChildAt(0) == expect) {
            return;
        }
        invariantBrokenCount++;
        Log.w(TAG, "tabInvariant[broken] reason=" + reason
                + " selectedTab=" + selectedTab
                + " childCount=" + contentRoot.getChildCount()
                + " expectDirectChild=" + (contentRoot.indexOfChild(expect) >= 0)
                + " count=" + invariantBrokenCount);
    }

    /**
     * fix-home-tab-refresh：Tab 显式点击（onClick——遥控器 CENTER/ENTER 或触摸）
     * 统一入口。
     *
     * <p>与「焦点即选中」焦点路径（onFocusChange → selectTab）严格区分：焦点路径
     * 是导航行为，绝不触发刷新（否则 UP 回 tab 行 / 焦点重放都会重拉数据）；只有
     * 显式点击已选中的 Tab 才是用户「刷新本页」的意图表达。</p>
     *
     * <p>语义：</p>
     * <ul>
     *   <li>目标非当前 Tab → {@link #selectTab(int)} 切页（首次进入加载，缓存命中
     *       直接展示缓存内容——切页不重复拉取）；</li>
     *   <li>目标为当前 Tab 且无覆盖页打开 → {@link #refreshCurrentTab()} 刷新当前页
     *       内容（空/失败 → 全量重载；非空 → 静默刷新，滚动位置不破坏）；</li>
     *   <li>目标为当前 Tab 但覆盖页（搜索/我的）打开 → {@link #selectTab(int)} 关闭
     *       覆盖页返回内容页。</li>
     * </ul>
     */
    private void onTabActivated(int index) {
        if (index >= 0 && index < homeTabs.size()
                && index == selectedTab && overlayPage == null) {
            refreshCurrentTab();
            return;
        }
        selectTab(index);
    }

    /**
     * fix-home-tab-refresh：重复点击当前 Tab 的内容刷新（显式点击语义）。官方 TV 端
     * 重复点击当前 Tab 不刷新；用户期望「点当前 Tab 应刷新该页内容」——本实现采用
     * 「不破坏滚动位置的静默刷新」调和：误触不跳顶、不丢焦点、不放大请求。
     *
     * <p>不销毁重建页面、不重置滚动位置；按页面类型分派：</p>
     * <ul>
     *   <li>首页（PAGE_HOME）：{@link #loadHomeIfNeeded(boolean)} 强制重载（加载态/
     *       失败重试，既有路径）；</li>
     *   <li>FeedPage 系（推荐/影视/推广位等）：列表空（空态/上次失败）→ start() 全量
     *       重载；非空 → {@link FeedPage#refreshOnReclick()} 静默刷新（后台重拉第 1
     *       页、成功原位替换、滚动锚点还原；失败/空返回保留旧内容仅轻提示）；</li>
     *   <li>其他 PageController（在追/精选/频道/PGC 分区）：start()——接口契约「每
     *       次 tab 选中即重置并加载第 1 页，幂等可重复调用」（PgcPartitionPage/
     *       ChannelPage 内部已有「加载保留旧数据、静默替换」语义）。</li>
     * </ul>
     *
     * <p>请求风控统一由 HomeFetchGate 串行（≥2s）；FeedPage 侧另有在途去重
     * （refreshInFlight），连点不放大请求。</p>
     */
    private void refreshCurrentTab() {
        int index = selectedTab;
        if (index < 0 || index >= homeTabs.size()) {
            return;
        }
        int pageKind = homeTabs.get(index).page;
        if (pageKind == HomeTabs.PAGE_HOME) {
            loadHomeIfNeeded(true);
            return;
        }
        PageController feed = feedPages[index];
        if (feed == null) {
            // 防御：当前 Tab 页面未构建（理论上不发生；发生则补建后加载）
            getOrCreatePage(index);
            feed = feedPages[index];
            if (feed == null) {
                return;
            }
            feed.start();
            return;
        }
        if (feed instanceof FeedPage) {
            ((FeedPage<?>) feed).refreshOnReclick();
        } else {
            feed.start();
        }
        // GM-025：精选页历史块同步刷新（与 selectTab 同口径；5min TTL + HomeFetchGate 风控）。
        if (pageKind == HomeTabs.PAGE_JX && jxHistBlock != null) {
            jxHistBlock.refresh(false);
        }
    }

    private void selectTab(int index) {
        if (index < 0 || index >= homeTabs.size()) {
            return;
        }
        // fix-tab-overlay-heal-crash（P0）L3：重入守卫——contentRoot 变更窗口内
        // （覆盖页开合/swapContentPage），框架焦点重分配可同步重入 selectTab（旧焦点
        // 在被移除视图内 → 焦点重分配 → 持焦 tab onFocusChange）。重入会清空
        // overlayPage（覆盖页 View 仍在 content_root 内时状态被抹）并再触发 swap
        // （嵌套 addView 破坏子数组——verify-v30 A' 根因）→ 跳过本次焦点驱动的切页。
        // 用户点击触发的 tab 切换是独立事件消息（当前消息处理完后才分发），不受本守卫影响。
        if (contentMutating) {
            Log.w(TAG, "selectTab[reentrant-skip] index=" + index
                    + " (content mutation in flight)");
            return;
        }
        // fix-home：从覆盖页（搜索/我的，气泡 CENTER 进入）返回内容 tab
        overlayPage = null;
        selectedTab = index;
        updateTabVisuals();

        View page = getOrCreatePage(index);
        swapContentPage(page);

        int pageKind = homeTabs.get(index).page;
        if (pageKind == HomeTabs.PAGE_HOME) {
            loadHomeIfNeeded(false);
        } else if (!tabStarted[index]) {
            tabStarted[index] = true;
            PageController feed = feedPages[index];
            if (feed != null) {
                feed.start();
            }
        }
        // GM-025：精选页历史块——每次选中刷新（5min TTL 缓存 + HomeFetchGate
        // ≥2s 串行风控；未登录零请求渲染登录态）。
        if (pageKind == HomeTabs.PAGE_JX && jxHistBlock != null) {
            jxHistBlock.refresh(false);
        }
        // GM-027：影视页热门排行榜——每次选中刷新（5min TTL 缓存 + HomeFetchGate
        // ≥2s 串行风控；缓存命中零请求）。section 为网格 header，不参与分页。
        if (pageKind == HomeTabs.PAGE_POPULAR && popularRankSection != null) {
            popularRankSection.refresh(false);
        }
        scrollTabIntoView(index);
        // integration12：切页后焦点收敛——缓存页重挂时容器（rv）可能恢复持焦，
        // isValidFocus 判无效后重放到内容区首个可见卡（幂等守卫：焦点已有效不抢占）。
        ensureInitialFocus("page-switch");
        // fix-tab-overlay-heal-crash：切页后 one-shot 只读不变量观察（见 logPageInvariantIfBroken；
        // heal 已删——收敛交由下一次 swapContentPage 的强制单页守卫）。
        contentRoot.post(() -> logPageInvariantIfBroken("select-tab"));
    }

    /** fix-tabscroll：仅当目标 tab 实际被裁切时才滚动 tab 行。
     *  官方 off_01_cold_start dump 实证：冷启动 tab 行保持初始偏移（RecyclerView
     *  [37,70][1153,107]，scrollX≈0），「推荐」selected=true 但不滚动进视野；左侧
     *  首页(图片tab)/在追完整可见。旧实现 selectTab(推荐) 无条件 smoothScrollTo，
     *  冷启动即预滚动 tab 行、左侧 tab 被裁切。现规则：
     *  ① 目标 tab 完全可见 → 不滚动（冷启动 scrollX 保持 0，左侧 tab 不被裁切）；
     *  ② 目标 tab 被裁切（用户 RIGHT/LEFT 移动焦点、切到远处 tab、返回时远处 tab）
     *    → 滚动至左 padding 对齐。滚动只在用户聚焦/移动或切页裁切时发生。 */
    private void scrollTabIntoView(int index) {
        final View tab = tabViews[index];
        if (tab == null || !(tabScroll instanceof android.widget.HorizontalScrollView)) {
            return;
        }
        tabScroll.post(new Runnable() {
            @Override
            public void run() {
                android.widget.HorizontalScrollView hsv =
                        (android.widget.HorizontalScrollView) tabScroll;
                int width = hsv.getWidth();
                if (width <= 0) {
                    return; // 尚未布局：跳过本次滚动，后续焦点/切页事件会再触发
                }
                int scrollX = hsv.getScrollX();
                int left = tab.getLeft() - scrollX;
                int right = tab.getRight() - scrollX;
                if (left >= 0 && right <= width) {
                    return; // 目标 tab 完全可见——不滚动（冷启动保持 scrollX=0）
                }
                int target = Math.max(0, tab.getLeft() - getResources()
                        .getDimensionPixelSize(R.dimen.tab_scroll_pad_l));
                hsv.smoothScrollTo(target, 0);
            }
        });
    }

    /** tab 行显隐（G-01：官方 off_live0 dump 实证内容卡持焦（focused [43,213][389,304]）
     *  时 tab 行 title_container [0,51][1184,112] 仍同屏常显——取消「焦点隐藏」，
     *  tab 行恒显；气泡行恒显）。 */
    private void syncTabRowVisibility() {
        if (tabScroll.getVisibility() != View.VISIBLE) {
            tabScroll.setVisibility(View.VISIBLE);
        }
        // fix-tab-overlay-heal-crash：焦点/按键事件后的只读不变量观察挂载点（post 到帧末，
        // 不干扰本方法的显隐同步语义；覆盖页打开时 logPageInvariantIfBroken 自行跳过）。
        contentRoot.post(() -> logPageInvariantIfBroken("focus-sync"));
    }

    private void restoreTabFocus() {
        tabScroll.setVisibility(View.VISIBLE);
        int focusIndex = selectedTab;
        if (focusIndex < 0 || focusIndex >= tabViews.length
                || tabViews[focusIndex] == null || !tabViews[focusIndex].isFocusable()) {
            // fix-home：选中 tab 为图片 tab（不可聚焦）→ 聚焦首个可聚焦文字 tab；
            // 抑制「焦点即选中」，避免页面被切走（官方焦点搜索同样跳过图片 tab）。
            focusIndex = -1;
            for (int i = 0; i < tabViews.length; i++) {
                if (tabViews[i] != null && tabViews[i].isFocusable()) {
                    focusIndex = i;
                    break;
                }
            }
            suppressFocusSelect = true;
        }
        if (focusIndex >= 0) {
            // fix-focus P1：触摸模式感知（冷启动 touch mode 下裸 requestFocus 被拒）。
            requestFocusForPlace(tabViews[focusIndex]);
            scrollTabIntoView(focusIndex);
        }
        suppressFocusSelect = false;
        syncTabRowVisibility();
    }

    /** 当前内容页是否位于顶部（决定 UP 键是否回 tab 行）。fix-home：覆盖页（搜索/我的）
     *  单独判定——搜索页焦点在输入框或 feed 在顶、我的页滚动在顶。 */
    private boolean isCurrentPageAtTop() {
        if (overlayPage != null) {
            if (overlayPage == minePageView) {
                return mineScroll == null || mineScroll.getScrollY() == 0;
            }
            return (keywordEdit != null && keywordEdit.hasFocus())
                    || (searchFeed != null && searchFeed.isAtTop());
        }
        if (selectedTab < 0 || selectedTab >= pages.length) {
            return true;
        }
        int pageKind = homeTabs.get(selectedTab).page;
        if (pageKind == HomeTabs.PAGE_HOME) {
            return homeScroll == null || homeScroll.getScrollY() == 0;
        }
        PageController feed = feedPages[selectedTab];
        return feed == null || feed.isAtTop();
    }

    /**
     * fix-round18-D1：「登出钮 UP → 回用户卡根」的确定性拦截。
     *
     * <p>根因（verify-round18 实测：btn_logout → UP 落右列小卡根 [936,140][1220,305]，
     * handleDirectionKey 内的显式分支运行时不生效）：按键进入 Activity 后视图层默认
     * 焦点分发先行（持焦视图 onKeyDown → focusSearch 几何搜索）。焦点在 btn_logout 时
     * UP 直接落进框架焦点搜索并被其消费——落点即确定性几何搜索结果（右列小卡），
     * onKeyDown 链里的显式分支排不到执行（死代码）。与 PlayerActivity P1-1（OK 被残留
     * 焦点吞掉）同根因：显式按键路由必须放在 dispatchKeyEvent——最早且确定的拦截点
     * （dispatchKeyEvent 先于焦点分发，见 PlayerActivity P1-1 注释）。</p>
     *
     * <p>语义：焦点在登出钮（登录态卡内唯一可聚焦控件；isViewInContainer 判定覆盖
     * 子 View 持焦的假想情形）+ UP → 触摸感知落位回用户卡根并消费按键。严格限定登出钮：
     * 卡根/其它卡片/tab 行的 UP 不命中本分支，既有行为不变（卡根 UP 仍走内容区顶部
     * 回 tab 行）。落位失败（理论不发生：卡根 focusable+clickable）不吞键，交回默认
     * 焦点分发；onKeyDown 内的显式分支保留为冗余兜底。</p>
     */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && event.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP
                && homeLogoutButton != null
                && homeLoginCardRoot != null
                && isViewInContainer(getCurrentFocus(), homeLogoutButton)) {
            // 与 onKeyDown 同口径：标记用户导航，防数据晚到收敛抢占焦点。
            userNavigatedFocus = true;
            if (requestFocusForPlace(homeLoginCardRoot)) {
                Log.i(TAG, "logoutUp→loginCardRoot focused=" + describeFocus());
                // 与 onKeyDown 同款 post（tab 行显隐同步，幂等）。
                tabScroll.post(this::syncTabRowVisibility);
                return true;
            }
            // 落位失败：不吞键，交回默认焦点分发。
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        // fix-coldstart-focus：任意按键 = 用户交互——置位用户导航标志。此后数据晚到
        // 收敛（ensureInitialFocusAfterData）不再抢占焦点（用户已手动移动过焦点）；
        // 焦点无效（NONE/死容器）时收敛仍执行（修复死状态，非抢占）。
        userNavigatedFocus = true;
        // fix-focus P1：按键兜底——焦点缺失（NONE）时方向键/OK 主动把焦点放到合理
        // 默认控件并消费该事件（官方行为：任意键唤焦点）。旧行为落到 super 默认焦点
        // 搜索，落点不可控（5557 实测 UP→root、DOWN→row_card_root 漂移）。
        if (getCurrentFocus() == null && isFocusWakeKey(keyCode)) {
            boolean placed = placeInitialFocus();
            Log.i(TAG, "wakeFocus(" + KeyEvent.keyCodeToString(keyCode) + ") placed="
                    + placed + " focused=" + describeFocus());
            if (placed) {
                tabScroll.post(new Runnable() {
                    @Override
                    public void run() {
                        syncTabRowVisibility();
                    }
                });
                return true;
            }
            // 极端情况无任何可放置控件：放行给默认焦点搜索，不吞按键。
        }
        // 集成修复（integrator10 Round4）：遥控搜索键补充入口（主入口 = histfav 页头部药丸）。
        // 官方 4 气泡行不含搜索气泡，无此入口时 SearchActivity 仅能 am start 到达。
        if (keyCode == KeyEvent.KEYCODE_SEARCH) {
            startActivity(new Intent(MainActivity.this, SearchActivity.class));
            return true;
        }
        boolean handled = handleDirectionKey(keyCode, event);
        if (!handled) {
            handled = super.onKeyDown(keyCode, event);
        }
        // fix-home：任何焦点变化（显式分支或默认焦点搜索）后同步 tab 行显隐——
        // contentRoot 祖先焦点监听在后代获焦时不触发（真机实证），统一在此 post。
        tabScroll.post(this::syncTabRowVisibility);
        return handled;
    }

    private boolean handleDirectionKey(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            // focus-nav-fix D6：覆盖页（搜索/我的，气泡 CENTER 进入）是焦点边界——UP
            // 绝不回 tab 行（旧路径：isFocusInFirstRow 对覆盖页恒真 → 拦截 restoreTabFocus，
            // 实测 D6：我的覆盖页内 UP → tab_item 泄漏）。overlay 内持焦视图上方无可聚焦
            // 项 → 消费停留；否则放行几何焦点搜索（在 overlay 内上移，不越界）。
            if (overlayPage != null) {
                View overlayFocus = getCurrentFocus();
                if (overlayFocus != null && isViewInContainer(overlayFocus, overlayPage)) {
                    return !hasFocusableCardAbove(overlayFocus, overlayPage);
                }
                // 持焦不在 overlay 内（打开 overlay 时焦点必移入，理论不可达）→ 落常规分支。
            }
            // focus-nav-fix D4：气泡行是最顶焦点行——UP 消费停留。旧路径：气泡在卡容器
            // 之外，isFocusInFirstRow 按「首行」处理 → 拦截 restoreTabFocus 泄漏到 tab 行
            // （实测 D4：气泡 UP → tab_item 推荐；新旧构建同漏，属既有缺陷）。
            if (isFocusInBubbleRow()) {
                return true;
            }
            // fix-logout-focus 方案A：登出钮 → 用户卡根（显式链反向）。R.id.card_root
            // 被多卡片布局复用（item_home_big/small 等），setNextFocusUpId 经
            // findViewById 解析有歧义，故 UP 方向用直接视图引用消费按键；与
            // card_root 的 nextFocusDown（btn_logout id 唯一）构成完整双向链。
            // 未登录态 btn_logout GONE 不持焦，本分支天然不触发。
            if (homeLogoutButton != null && getCurrentFocus() == homeLogoutButton
                    && homeLoginCardRoot != null
                    && requestFocusForPlace(homeLoginCardRoot)) {
                return true;
            }
            // 焦点在 tab 行 → 进入气泡行（官方气泡行位于 tab 行上方；默认焦点搜索
            // 无法到达气泡（审查 §5.4），此处手动聚焦水平方向最近的气泡）
            if (isFocusInTabRow() && focusNearestBubble()) {
                tabScroll.post(this::syncTabRowVisibility);
                return true;
            }
            // 焦点在内容区（含 root 兜底焦点）且内容位于顶部且持焦卡在首行 → 回 tab 行。
            // focus-nav-fix（UP 越级跳顶栏）：首行条件堵越级缺陷——isCurrentPageAtTop
            // 只看滚动位置（首屏/内容不满一屏时恒真），旧实现任意行 UP 都直接
            // restoreTabFocus() 跳过中间行（用户报告：选择视频按 UP 直跳顶栏）。
            // 非首行 return false 放行按键，交几何焦点搜索逐行上移；「首行 → tab 行」
            // 拦截保留（#444 实测 RecyclerView 边沿逃逸不可靠，首次按压常被 RV 吞掉，
            // 不能指望几何搜索保证回 tab）。首页 PAGE_HOME 分支同口径（容器 = homeScroll）。
            boolean inContent = contentRoot.hasFocus()
                    || (findViewById(R.id.root) != null && findViewById(R.id.root).hasFocus());
            if (inContent && isCurrentPageAtTop() && isFocusInFirstRow(getCurrentFocus())) {
                restoreTabFocus();
                return true;
            }
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            // focus-nav-fix D5（lead 裁决）：气泡行 DOWN → 回 Tab 行当前 Tab（官方语义：
            // 气泡行位于 tab 行上方，向下即回 tab 行）。旧 focusFirstContentCard 落
            // 「当前页首个可聚焦元素」（实测 D5：在追页气泡 DOWN → 左竖 tab
            // follow_tab_root [0,400]）。restoreTabFocus 内部已做显隐同步。
            if (isFocusInBubbleRow()) {
                restoreTabFocus();
                return true;
            }
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            // 焦点在气泡行 → 按 bubbleViews 顺序在气泡间遍历（两端不绕回）。
            // 集成修复（integrator10）：两端不绕回 = 消费按键保持焦点在气泡行；
            // 旧实现端点 fall-through 到默认焦点搜索，LEFT 会走出气泡行落到 tab 行
            // （accept case_02 实测「LEFT 走出气泡行」）。
            if (isFocusInBubbleRow()) {
                focusSiblingBubble(keyCode == KeyEvent.KEYCODE_DPAD_RIGHT);
                return true;
            }
            // 集成修复（integrator10）：单列行卡（推荐/影视/PGC 346x91 单列 feed）无横向
            // 邻卡（官方单列 feed 无左右遍历）。旧实现放行默认焦点搜索，RIGHT 把焦点
            // 抛到气泡/tab 行或悬空 NONE（accept case_03/09 实测「未匹配 card_root，
            // 最后焦点 <无>」）。消费按键保持焦点在行卡。
            if (isFocusOnSingleColumnCard()) {
                return true;
            }
            // focus-nav-fix D3/D7：tab 行横向边缘消费——最左/最右可聚焦 tab 处 LEFT/RIGHT
            // 消费停留（不绕回、不越界）。实测 D3：最左文字 tab（在追）LEFT 泄漏到气泡行
            // bubble_server；图片 tab（首页/推广位）不可聚焦不计邻接。
            if (isFocusInTabRow()) {
                View tabEdgeFocus = getCurrentFocus();
                if (tabEdgeFocus != null && hasNoHorizontalNeighbor(tabEdgeFocus, tabRow,
                        keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                    return true;
                }
            }
            // focus-nav-fix D2：feed 容器横向边缘消费——最左/最右列无邻接卡（该方向不存在
            // 「整段位于持焦视图外侧且垂直重叠」的可聚焦项）时，防默认焦点搜索把焦点
            // 抛出页面（tab 行/气泡行）。实测：影视 6 列网格最右列 RIGHT 泄漏到 tab 行
            // region_tab（与 D2 同族；最左列 LEFT 多状态变体未复现，消费为防御性）。
            //
            // 审查 P1（在追页左竖 tab 列 D-pad 不可达）：消费判据须区分「抛顶栏」与
            // 「页内侧栏」。容器边缘处再问一次 focusSearch——
            //   · 目标为 tab 行/气泡行（或 null）→ 消费停留（原 D2 缺陷：飞出顶栏）；
            //   · 目标在本页（如 在追页左竖 tab follow_tab_root——在 follow_grid 容器
            //     外但属本页）→ 不消费，放行交框架焦点搜索，恢复页内导航（LEFT 进
            //     rail、rail 上 RIGHT 回网格）。
            // contentRoot 仅当前页与顶栏 chrome 处于 attached，其它页 detached 不可达
            // focusSearch，故「非 tab 行/气泡行」即在本页内。ChannelPage 左 chips 列同族
            // （已有 dispatchKeyEvent LEFT→chips 前置拦截，本判定为第二重保险）。
            View edgeFocus = getCurrentFocus();
            View edgeContainer = feedNavContainer();
            if (edgeFocus != null && edgeContainer != null
                    && isViewInContainer(edgeFocus, edgeContainer)
                    && hasNoHorizontalNeighbor(edgeFocus, edgeContainer,
                            keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                View searchTarget = edgeFocus.focusSearch(keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                        ? View.FOCUS_RIGHT : View.FOCUS_LEFT);
                boolean inPageTarget = searchTarget != null
                        && !isViewInContainer(searchTarget, tabScroll)
                        && !isViewInContainer(searchTarget, bubbleList);
                if (!inPageTarget) {
                    return true; // 目标为 null 或抛顶栏 → 消费停留
                }
                // 目标在本页（rail/侧栏等容器外元素）→ 放行，框架焦点搜索接管
            }
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER
                || keyCode == KeyEvent.KEYCODE_ENTER) {
            // P3-5：气泡行 CENTER/ENTER 显式派发当前聚焦气泡自身的 click listener——
            // 不依赖框架默认「按键→click」映射（焦点与 click 落点漂移时会出现
            // 「营销位误入 HistFav」类错路由）；保证聚焦气泡执行自己的动作。
            View focused = getCurrentFocus();
            if (focused != null && isViewInContainer(focused, bubbleList)) {
                focused.performClick();
                return true;
            }
        } else if (keyCode == KeyEvent.KEYCODE_BACK) {
            // fix-home：覆盖页（搜索/我的，气泡 CENTER 进入）→ BACK 返回当前 tab 内容页
            if (overlayPage != null) {
                boolean wasMine = overlayPage == minePageView;
                overlayPage = null;
                View page = selectedTab >= 0 && selectedTab < pages.length
                        ? getOrCreatePage(selectedTab) : null;
                swapContentPage(page);
                // fix-focus P1：覆盖页移除后原焦点随之失效 → 焦点恢复。
                // G3-10：「我的」覆盖页关闭 → 恢复焦点到顶栏个人中心入口气泡
                // （宿主缺失/隐藏回退触发气泡，再回退 tab 行），不留悬空 NONE。
                if (wasMine && restoreMineBubbleFocus()) {
                    return true;
                }
                // （要求：切页/返回时焦点恢复到原 tab），避免返回后焦点悬空 NONE。
                restoreTabFocus();
                return true;
            }
            // tab 行隐藏时 BACK 先恢复 tab 行，再按退出流程
            if (tabScroll.getVisibility() == View.GONE) {
                restoreTabFocus();
                return true;
            }
            // G-08 接线（integration12）：首页/各页 BACK 退出 → 官方退出确认弹窗
            // （首次提示、确认退出；弹窗内 BACK/取消仅关闭弹窗，确定才退出）。
            // 播放页 double_back_exit_play（首按提示、窗口内再按退出）行为不变。
            handleBackKeyExit();
            return true;
        }
        return false;
    }

    /**
     * G-08 接线（integration12）：首页 BACK 退出入口——官方退出确认弹窗
     * （ExitConfirmDialog，lib_exit_app 同构：焦点默认「取消」安全侧，D-pad
     * 左右切换，OK 确认 → finish()；取消/BACK 仅关闭弹窗不退出）。
     * 弹窗展示期间重复 BACK 防御（独立窗口已消费按键，此处兜底）。
     */
    private void handleBackKeyExit() {
        if (exitDialog != null && exitDialog.isShowing()) {
            return;
        }
        exitDialog = new ExitConfirmDialog(this, new Runnable() {
            @Override
            public void run() {
                finish();
            }
        });
        exitDialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface dialog) {
                exitDialog = null;
            }
        });
        exitDialog.show();
    }

    /**
     * 系统返回路径兜底（Android 13+ predictive-back 回落等不经 onKeyDown 的
     * 场景）：与 onKeyDown BACK 分支同语义——官方退出确认，不直接 finish。
     */
    @Override
    public void onBackPressed() {
        handleBackKeyExit();
    }

    /** 当前焦点是否位于 tab 行。 */
    private boolean isFocusInTabRow() {
        View focused = getCurrentFocus();
        return focused != null && isViewInContainer(focused, tabScroll);
    }

    /** G3-10：覆盖页关闭后焦点恢复到顶栏入口气泡（个人中心 → 触发气泡 → 失败返回
     *  false 由调用方回退 tab 行）。气泡行重建/隐藏时引用失效 → isShown 兜底跳过。 */
    private boolean restoreMineBubbleFocus() {
        View[] chain = {mineBubbleView, overlaySourceBubble};
        for (View v : chain) {
            if (v != null && v.isShown() && v.isFocusable() && requestFocusForPlace(v)) {
                return true;
            }
        }
        return false;
    }

    /** 当前焦点是否位于气泡行。 */
    private boolean isFocusInBubbleRow() {
        View focused = getCurrentFocus();
        return focused != null && isViewInContainer(focused, bubbleList);
    }

    /** 焦点是否位于单列行卡（推荐/影视/PGC 346x91 单列 feed 卡）。
     *  集成修复（integrator10）：单列 feed 无横向遍历，LEFT/RIGHT 应消费保持焦点。
     *  focus-nav-fix：id 白名单之外补 PageController 容器判定——FollowPage/JxPage
     *  行卡用各自 id（jx_section_row_root 等），旧白名单漏判 → LEFT/RIGHT 放行
     *  几何搜索把焦点抛出页外（integrator10 case_03/09 同族「横向跳顶栏」）。 */
    private boolean isFocusOnSingleColumnCard() {
        View focused = getCurrentFocus();
        if (focused == null) {
            return false;
        }
        // id 白名单（旧口径保留）：首页行卡/PGC 行卡等非 PageController 场景。
        int id = focused.getId();
        if (id == R.id.row_card_root || id == R.id.pgc_row_root) {
            return true;
        }
        // 覆盖页（搜索/我的）保持旧口径（护栏：覆盖页行为不受影响）。
        if (overlayPage != null) {
            return false;
        }
        PageController page = currentFeedController();
        return page != null && page.isSingleColumnCardFocus(focused);
    }

    /** view 是否位于 container 内（含自身）。 */
    private static boolean isViewInContainer(View view, View container) {
        View cur = view;
        while (cur != null) {
            if (cur == container) {
                return true;
            }
            if (!(cur.getParent() instanceof View)) {
                break;
            }
            cur = (View) cur.getParent();
        }
        return false;
    }

    /** focus-nav-fix：当前 tab 页的 PageController（首页/未建页/越界返回 null）。 */
    @Nullable
    private PageController currentFeedController() {
        if (selectedTab < 0 || selectedTab >= feedPages.length) {
            return null;
        }
        return feedPages[selectedTab];
    }

    /**
     * focus-nav-fix（UP 越级跳顶栏）：持焦视图是否位于当前页内容区「首行」——
     * 仅「首行且页面顶格」时 UP 才回 tab 行，否则放行按键交几何焦点搜索逐行上移。
     *
     * <p>判定语义：页面卡内容容器内不存在位于持焦视图上方（底边 ≤ 持焦顶边）的
     * focusable 视图 → 首行。容器：首页 = homeScroll 内容列（马赛克行/区块标题/
     * 排行行/行卡 feed）；各 tab 页 = {@link PageController#getFeedContainer()}。</p>
     *
     * <p>以下持焦位置按首行处理（保持旧拦截语义——它们无「行」概念，UP 回 tab 行
     * 即既有行为）：root/contentRoot 兜底焦点、覆盖页（搜索/我的，护栏⑥：覆盖页
     * 上下逻辑不受影响）、卡容器之外的状态行/侧栏（重试按钮、频道页 chips、在追页
     * 左竖 tab、PGC 入口行）。</p>
     */
    private boolean isFocusInFirstRow(@Nullable View focused) {
        if (focused == null) {
            return true;
        }
        // root 兜底焦点：无行概念，保持旧拦截语义。
        View activityRoot = findViewById(R.id.root);
        if (focused == activityRoot || focused == contentRoot) {
            return true;
        }
        // 覆盖页（搜索/我的）：保持旧口径（护栏⑥）。
        if (overlayPage != null) {
            return true;
        }
        View container;
        if (selectedTab >= 0 && selectedTab < homeTabs.size()
                && homeTabs.get(selectedTab).page == HomeTabs.PAGE_HOME) {
            container = homeScroll;
        } else {
            PageController page = currentFeedController();
            container = page == null ? null : page.getFeedContainer();
        }
        if (container == null) {
            // 页面未缓存/无卡容器：保持旧拦截语义。
            return true;
        }
        if (!isViewInContainer(focused, container)) {
            // 卡容器之外（状态行/侧栏等）：无行概念，保持旧拦截语义。
            return true;
        }
        return !hasFocusableCardAbove(focused, container);
    }

    /**
     * focus-nav-fix：容器子树内是否存在位于持焦视图上方的 focusable 视图（先序
     * 递归枚举）。可见（isShown；GONE/INVISIBLE 子树不计——如 JxPage 历史块隐藏时
     * 首行热门卡即首行）、isFocusable、不在持焦视图子树内、且底边（屏幕坐标）不
     * 超过持焦视图顶边者视为「上方」（整行落在前一行）。
     *
     * <p>行语义：卡片行为横向带，持焦视图上方（底边 ≤ 持焦顶边）的任何 focusable
     * 视图都属于前一行；同行（顶/底边相同）或下方视图不命中。列表顶格时首行完整
     * 可见，枚举覆盖已布局子树即可（RecyclerView 可见子级 + 首页 column 静态视图）。</p>
     */
    private static boolean hasFocusableCardAbove(View focused, View container) {
        int[] focusedLoc = new int[2];
        focused.getLocationOnScreen(focusedLoc);
        int focusedTop = focusedLoc[1];
        return scanForCardAbove(container, focused, focusedTop);
    }

    /** hasFocusableCardAbove 的先序遍历实现：命中「上方」focusable 视图即返回 true。 */
    private static boolean scanForCardAbove(View v, View focused, int focusedTop) {
        if (v == focused) {
            // 持焦视图自身不计，也不下钻其子树（内部控件在持焦卡内，不在「上方」）。
            return false;
        }
        if (!v.isShown()) {
            // GONE/INVISIBLE（含祖先链）：不计入。
            return false;
        }
        if (v.isFocusable()) {
            int[] loc = new int[2];
            v.getLocationOnScreen(loc);
            if (loc[1] + v.getHeight() <= focusedTop) {
                return true;
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (scanForCardAbove(group.getChildAt(i), focused, focusedTop)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * focus-nav-fix D2/D3/D7：横向边缘判定——容器内不存在「整段位于持焦视图指定方向
     * 外侧（forward：左缘 ≥ 持焦右缘；反向：右缘 ≤ 持焦左缘）且与持焦视图垂直重叠」
     * 的 focusable 邻接项时返回 true（调用方消费按键，焦点停留边缘）。
     *
     * <p>口径与 {@link #hasFocusableCardAbove} 同款：先序递归、跳过持焦子树、
     * GONE/INVISIBLE 子树不计（isShown）。横向滚动容器（rankRv/bubbleList 等）的
     * 屏外已布局子级仍按屏幕坐标计入邻接——LEFT 在已右滚的行卡上能找到左邻放行，
     * 仅真边缘（无邻接）消费。</p>
     */
    private static boolean hasNoHorizontalNeighbor(View focused, View container, boolean forward) {
        int[] focusedLoc = new int[2];
        focused.getLocationOnScreen(focusedLoc);
        int focusedLeft = focusedLoc[0];
        int focusedRight = focusedLoc[0] + focused.getWidth();
        int focusedTop = focusedLoc[1];
        int focusedBottom = focusedLoc[1] + focused.getHeight();
        return !scanForHorizontalNeighbor(container, focused, forward,
                focusedLeft, focusedRight, focusedTop, focusedBottom);
    }

    /** hasNoHorizontalNeighbor 的先序遍历实现：命中「整段外侧 + 垂直重叠」focusable 视图即 true。 */
    private static boolean scanForHorizontalNeighbor(View v, View focused, boolean forward,
            int focusedLeft, int focusedRight, int focusedTop, int focusedBottom) {
        if (v == focused) {
            // 持焦视图自身不计，也不下钻其子树。
            return false;
        }
        if (!v.isShown()) {
            // GONE/INVISIBLE（含祖先链）：不计入。
            return false;
        }
        if (v.isFocusable()) {
            int[] loc = new int[2];
            v.getLocationOnScreen(loc);
            boolean verticalOverlap = loc[1] < focusedBottom && focusedTop < loc[1] + v.getHeight();
            boolean strictlySide = forward
                    ? loc[0] >= focusedRight               // 整段位于右侧
                    : loc[0] + v.getWidth() <= focusedLeft; // 整段位于左侧
            if (verticalOverlap && strictlySide) {
                return true;
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (scanForHorizontalNeighbor(group.getChildAt(i), focused, forward,
                        focusedLeft, focusedRight, focusedTop, focusedBottom)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * focus-nav-fix D2：横向边缘消费用容器口径，与 {@link #isFocusInFirstRow} 一致——
     * 首页 = homeScroll 内容列；各 tab 页 = {@link PageController#getFeedContainer()}。
     * 覆盖页（overlayPage != null）返回 null：overlay 内横向边缘不在本批修复范围
     * （D6 仅纵向边界）。
     */
    @Nullable
    private View feedNavContainer() {
        if (overlayPage != null) {
            return null;
        }
        if (selectedTab >= 0 && selectedTab < homeTabs.size()
                && homeTabs.get(selectedTab).page == HomeTabs.PAGE_HOME) {
            return homeScroll;
        }
        PageController page = currentFeedController();
        return page == null ? null : page.getFeedContainer();
    }

    /** tab 行 UP：聚焦水平方向最近的气泡（搜索/账号/直播）。 */
    private boolean focusNearestBubble() {
        if (bubbleViews.isEmpty()) {
            return false;
        }
        int focusCenter = Integer.MIN_VALUE;
        View focused = getCurrentFocus();
        if (focused != null) {
            int[] loc = new int[2];
            focused.getLocationOnScreen(loc);
            focusCenter = loc[0] + focused.getWidth() / 2;
        }
        View best = null;
        int bestDist = Integer.MAX_VALUE;
        int[] loc = new int[2];
        for (View bubble : bubbleViews) {
            bubble.getLocationOnScreen(loc);
            int center = loc[0] + bubble.getWidth() / 2;
            int dist = Math.abs(center - focusCenter);
            if (dist < bestDist) {
                bestDist = dist;
                best = bubble;
            }
        }
        // fix-home-focus-sweep P2-2：触摸感知落位（requestFocusForPlace）——裸
        // requestFocus 在触摸模式窗口（5558 模拟器实测）对仅 focusable 视图静默
        // 失败 → tab 行 UP 回气泡行被吞（audit 1.2：UP#2 无落点、焦点悬空）。
        // 与 placeInitialFocus/restoreTabFocus 同口径。
        return best != null && requestFocusForPlace(best);
    }

    /** 气泡行 LEFT/RIGHT：聚焦相邻气泡（右移 forward=true；两端不绕回）。 */
    private boolean focusSiblingBubble(boolean forward) {
        View focused = getCurrentFocus();
        int idx = bubbleViews.indexOf(focused);
        if (idx < 0) {
            return false;
        }
        int next = forward ? idx + 1 : idx - 1;
        if (next < 0 || next >= bubbleViews.size()) {
            return false;
        }
        // fix-home-focus-sweep P2-2：同上，气泡间横移改触摸感知落位。
        return requestFocusForPlace(bubbleViews.get(next));
    }

    /** 气泡行 DOWN / 初始焦点：聚焦当前内容页（含覆盖页）第一个可聚焦的可见视图。
     *  fix-coldstart-focus：严格口径 findFirstFocusableCard（可点击、非滚动容器）——
     *  空 feed/加载中不再落死容器；无合法目标返回 false（初始焦点链转 tab 行占位；
     *  DOWN 键路径放行默认焦点搜索，同既有兜底）。 */
    private boolean focusFirstContentCard() {
        View page;
        if (overlayPage != null) {
            page = overlayPage;
        } else if (selectedTab >= 0 && selectedTab < pages.length) {
            page = pages[selectedTab];
        } else {
            return false;
        }
        if (page == null) {
            return false;
        }
        View target = findFirstFocusableCard(page);
        return target != null && requestFocusForPlace(target);
    }

    /** 先序查找第一个可聚焦的可见视图：先查子视图再查容器自身——避免落到
     *  ScrollView/RecyclerView 等可聚焦滚动容器自身（容器被聚焦时 a11y/焦点
     *  分发行为异常，见 REPORT 冷启动焦点时序）；卡片根无聚焦子控件时仍返回
     *  卡片根（与默认焦点搜索「DOWN 落到卡片根」行为一致）。 */
    private static View findFirstFocusable(View root) {
        if (root == null || root.getVisibility() != View.VISIBLE) {
            return null;
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findFirstFocusable(group.getChildAt(i));
                if (found != null) {
                    return found;
                }
            }
        }
        return root.isFocusable() ? root : null;
    }

    /** fix-coldstart-focus：初始焦点目标严格搜索——先序第一个「可见 + 可聚焦 +
     *  可点击 + 非滚动容器」的具体控件。根因（verify-tab-refresh-clean 实证
     *  focused=RecyclerView@0x1）：RecyclerView 默认 focusable=true，空 feed（首屏
     *  数据晚到）时无子视图，旧 findFirstFocusable 返回容器自身 → 焦点落到不可点击
     *  的 RecyclerView（CENTER no-op），isValidFocus 判无效 → 重试 give up。
     *  本搜索把滚动容器（RecyclerView/ScrollView/HorizontalScrollView）一律排除出
     *  焦点落点（只递归其子视图）；卡片根（item_home_row/item_video_card 等
     *  focusable+clickable 的 LinearLayout）与重试按钮为合法目标——OK/CENTER 必有
     *  实际动作（播放/重试），杜绝死焦点。 */
    private static View findFirstFocusableCard(View root) {
        if (root == null || root.getVisibility() != View.VISIBLE) {
            return null;
        }
        if (isScrollContainer(root)) {
            // 滚动容器自身不可落焦（持焦 = CENTER no-op / 焦点分发异常）：
            // 仅递归子视图；空容器无子视图 → null（调用方转 tab 行占位）。
            if (root instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) root;
                for (int i = 0; i < group.getChildCount(); i++) {
                    View found = findFirstFocusableCard(group.getChildAt(i));
                    if (found != null) {
                        return found;
                    }
                }
            }
            return null;
        }
        if (root instanceof ViewGroup) {
            // fix-home-focus-sweep P2-3 原子卡规则：focusable+clickable 的卡根本身
            // 即焦点落点，不再下钻其子控件找「第一个可聚焦者」。
            // 根因：旧实现「先递归子视图、后检查自身」会 descended 进可聚焦卡片
            // （首页用户卡 item_home_login 的 card_root）拿到内部动作按钮
            // （登录态 btn_login GONE / btn_logout VISIBLE）当初始焦点目标 →
            // 冷启动收敛落「退出登录」（audit 1.7：误按 OK 弹登出对话框）。
            // 卡片语义 = 原子焦点单元（bg_card_focus 在根上画焦点框；内部按钮
            // = 微动作，仍 focusable）。fix-logout-focus：verify-round17 实证原子卡
            // 规则后几何焦点搜索从任何方向都落卡根、btn_logout 不可达——登出链改
            // 显式 nextFocus（updateHomeLogoutFocusChain：卡根 nextFocusDown →
            // btn_logout，UP 经 handleDirectionKey 显式分支回卡根），不再依赖
            // 框架几何搜索。
            // 仅影响「可聚焦+可点击的 ViewGroup」；state_view 等非聚焦容器、
            // 叶子按钮、follow/PGC 卡（子视图均不可聚焦）行为不变。
            if (root.isFocusable() && root.isClickable()) {
                return root;
            }
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findFirstFocusableCard(group.getChildAt(i));
                if (found != null) {
                    return found;
                }
            }
        }
        return (root.isFocusable() && root.isClickable()) ? root : null;
    }

    /** fix-coldstart-focus：滚动容器判定（与 isValidFocus 的容器无效口径一致）。 */
    private static boolean isScrollContainer(View v) {
        return v instanceof RecyclerView || v instanceof ScrollView
                || v instanceof android.widget.HorizontalScrollView;
    }

    // ---------------------------------------------------------- 初始焦点健壮化
    // fix-focus P1：冷启动初始焦点缺失修复（harness-fix2 5557 实测 focused NONE）。
    // 两层根因（5557 实证）：
    // ① 旧 tryInitialFocus 一次性（initialFocusDone）且只在 onWindowFocusChanged 触发，
    //    失败后无重试；
    // ② 真正阻断：redroid（Android 13）冷启动无遥控器输入时窗口处于触摸模式，
    //    focusable 视图未设 focusableInTouchMode → requestFocus 一律返回 false
    //    （诊断实证：视图 focusable/shown/attached/laidOut 全真、窗口有焦点、
    //    touchMode=true、liveReq=false）；首个方向键到达后框架退出触摸模式，
    //    故「UP/DOWN 可唤醒」。官方 TV 硬件冷启动即非触摸模式，首卡即有焦点。
    // fix-coldstart-focus：第三层根因（verify-tab-refresh-clean 5558 实证
    // 「gave up after 3 attempts (focused=RecyclerView@0x1)」）：
    // ③ 冷启动默认 tab=推荐=FeedPage 行卡模式，grid（RecyclerView，默认 focusable）
    //    首屏数据经 HomeFetchGate ≥2s 串行晚到；空 feed 期间 findFirstFocusable 返回
    //    容器自身 → 焦点放到不可点击的 RecyclerView → isValidFocus 判无效 → 有界重试
    //    3 次 give up → 按 OK/CENTER 纯 no-op（「按 OK 没反应」）。且推荐 tab 无数据
    //    晚到触发点（仅首页有 home-data），焦点永停死容器。
    // 修复：多触发点（窗口焦点/数据加载完成/布局完成/覆盖返回）converge 到
    // ensureInitialFocus + 焦点有效性校验 + 有界重试 + 按键兜底 + 触摸模式感知
    // requestFocus（requestFocusForPlace）；首卡搜索严格口径（findFirstFocusableCard：
    // 可点击、非滚动容器）——无卡时落 tab 行当前 Tab 占位（可点击，OK 触发刷新/进入），
    // 数据晚到由 ensureInitialFocusAfterData 再收敛到首卡（fetchGen 代际守卫 +
    // userNavigatedFocus/initialFocusFallbackActive 双守卫，不抢占用户焦点）。

    /** fix-focus：初始焦点放置尝试上限——requestFocus 被 ViewRootImpl 扣住时经
     *  下一帧 pre-draw 复检重试；上限防无限循环（有焦点即停，无抖动）。 */
    private static final int MAX_INITIAL_FOCUS_ATTEMPTS = 3;
    private int initialFocusAttempts = 0;

    /** fix-focus：初始焦点兜底再入守卫（同帧多触发点：窗口焦点/数据/布局）。 */
    private boolean initialFocusPending = false;

    /** fix-coldstart-focus：用户已手动移动焦点（onKeyDown 任意按键置位）。
     *  数据晚到收敛自此不抢占用户焦点；仅「程序化 tab 占位 + 用户未动过焦点」
     *  才允许在晚到数据到达时收敛到首卡（见 ensureInitialFocusAfterData）。 */
    private boolean userNavigatedFocus = false;

    /** fix-coldstart-focus：初始焦点是否落在「tab 行占位」（内容区暂无可点击卡片时的
     *  兜底落点，非用户选择）。true = 晚到数据到达且用户未动焦点时允许收敛到首卡；
     *  false = 卡片/其他控件放置，数据到达不再移动焦点。由 placeInitialFocus 维护。 */
    private boolean initialFocusFallbackActive = false;

    /** fix-focus：初始焦点健壮化统一入口。仅在 getCurrentFocus() 为 null 或 focused
     *  节点无效（未挂载/不可聚焦/不可见/容器自身）时介入——已有有效焦点即 no-op
     *  （幂等守卫：不抢占用户操作、不产生抖动）。窗口未获焦时不消耗机会（requestFocus
     *  会被 ViewRootImpl 扣住），等 onWindowFocusChanged(true) 再触发。
     *  放置优先级：内容区首个可见卡 → tab 行 → 窗口内任意可聚焦视图。 */
    private void ensureInitialFocus(String reason) {
        // fix-ambient-d2：焦点收敛触发点（含 selectTab 的 page-switch）post 一次氛围层
        // 收敛——「查看详情」pill 显隐按 ambientJumpEnabledFor(当前 tab) 在收敛时机
        // 立即判定，不只靠焦点事件：切 tab 窗口期焦点事件被 contentMutating 丢弃或
        // 尚未到达（焦点停留 tab 行时本方法有效焦点守卫直接早退、runInitialFocus 不
        // 执行），旧 pill 会短暂残留。只读视图状态 + 防抖 setVisibility，不触碰焦点
        // 放置与页面切换核心（swapContentPage/selectTab/contentMutating/不变量检查）。
        if (contentRoot != null) {
            contentRoot.post(new Runnable() {
                @Override
                public void run() {
                    requestAmbientConverge("ensure:" + reason);
                }
            });
        }
        if (initialFocusPending) {
            return;
        }
        if (isValidFocus(getCurrentFocus())) {
            return;
        }
        if (contentRoot == null || !contentRoot.hasWindowFocus()) {
            return;
        }
        runInitialFocus(reason, false);
    }

    /** fix-coldstart-focus：数据晚到收敛入口（首屏 feed 回调/首页数据回调触发）。
     *  与 ensureInitialFocus 的区别：允许越过「有效焦点即 no-op」守卫——否则 tab 行
     *  占位（有效焦点）会永远挡住晚到数据的首卡收敛；但绝不越过用户交互守卫：
     *  ① 覆盖页（搜索/我的）打开 → 焦点归属覆盖页，不动；
     *  ② 焦点有效且（用户已手动移动焦点 或 非 tab 占位放置）→ 不抢；
     *  ③ 焦点无效（NONE/死容器）→ 收敛修复死状态（用户未操作任何有效控件，非抢占）。 */
    private void ensureInitialFocusAfterData(String reason) {
        if (overlayPage != null) {
            return;
        }
        if (isValidFocus(getCurrentFocus())) {
            if (userNavigatedFocus || !initialFocusFallbackActive) {
                return;
            }
            // 有效焦点 = 程序化 tab 占位且用户未动过焦点 → 允许数据到达收敛到首卡
        }
        if (contentRoot == null || !contentRoot.hasWindowFocus()) {
            return;
        }
        runInitialFocus(reason, true);
    }

    /** fix-focus：收敛执行体（再入守卫 + post 时序 + 有界重试）。pastValidGuard=true
     *  （数据晚到收敛）时，post 执行期焦点已变有效的检查同样放行「tab 占位且用户未
     *  动焦点」状态；用户在 post 间隙手动移动焦点（userNavigatedFocus 置位）或焦点
     *  已被其他放置收敛（initialFocusFallbackActive 复位）→ 仍放弃本轮，不抢占。 */
    private void runInitialFocus(String reason, boolean pastValidGuard) {
        initialFocusPending = true;
        // 每个触发点独立计数：新触发重置上限（窗口焦点阶段的失败不应饿死后续触发点）。
        initialFocusAttempts = 0;
        // post：当前布局遍历完成后执行，避免 measure/layout 中 requestFocus 被扣住。
        contentRoot.post(new Runnable() {
            @Override
            public void run() {
                initialFocusPending = false;
                if (isValidFocus(getCurrentFocus())) {
                    if (!pastValidGuard || userNavigatedFocus
                            || !initialFocusFallbackActive) {
                        // fix-ambient-d1：「不移动焦点」路径也补一次氛围层收敛——
                        // 切页窗口期焦点变化被 contentMutating 丢弃时，此处是重触发点。
                        requestAmbientConverge(reason + ":ambient");
                        return;
                    }
                    // tab 占位仍未被用户触碰 → 继续收敛到首卡
                }
                attemptInitialFocus(reason);
                // fix-ambient-d1：焦点放置后复检——冷启动初始焦点事件早于封面 Glide
                // 解码完成（或被 contentMutating 丢弃），唯一驱动源无「封面就绪」
                // 重触发；本数据/焦点收敛点补触发氛围层（封面未就绪走有界重试）。
                requestAmbientConverge(reason + ":ambient");
            }
        });
    }

    /** fix-focus：执行焦点放置并校验；requestFocus 被扣住（焦点仍无效）→ 下一帧
     *  pre-draw 复检重试（有界）。放置成功后同步 tab 行显隐（官方：内容聚焦隐藏 tab 行）。 */
    private void attemptInitialFocus(String reason) {
        initialFocusAttempts++;
        boolean placed = placeInitialFocus();
        boolean valid = isValidFocus(getCurrentFocus());
        Log.i(TAG, "initialFocus[" + reason + "] attempt=" + initialFocusAttempts
                + " placed=" + placed + " valid=" + valid
                + " focused=" + describeFocus());
        tabScroll.post(new Runnable() {
            @Override
            public void run() {
                syncTabRowVisibility();
            }
        });
        if (valid) {
            return;
        }
        if (initialFocusAttempts >= MAX_INITIAL_FOCUS_ATTEMPTS) {
            Log.w(TAG, "initialFocus[" + reason + "] gave up after "
                    + MAX_INITIAL_FOCUS_ATTEMPTS + " attempts (focused="
                    + describeFocus() + ")");
            return;
        }
        // 下一帧布局完成复检：焦点仍无效才重试（幂等，无焦点不放置→无循环）。
        contentRoot.getViewTreeObserver().addOnPreDrawListener(
                new ViewTreeObserver.OnPreDrawListener() {
                    @Override
                    public boolean onPreDraw() {
                        contentRoot.getViewTreeObserver().removeOnPreDrawListener(this);
                        if (!isValidFocus(getCurrentFocus()) && contentRoot.hasWindowFocus()) {
                            attemptInitialFocus(reason + ":retry");
                        }
                        return true;
                    }
                });
    }

    /** fix-focus：放置优先级链——内容区首个可见卡 → tab 行 → 任意可聚焦视图。
     *  fix-coldstart-focus：首卡搜索改严格口径（findFirstFocusableCard：可点击、
     *  非滚动容器）——空 feed 不再把焦点放到 RecyclerView 容器自身（isValidFocus
     *  判无效 → 重试 give up → CENTER no-op 死焦点）；无卡时由 tab 行占位承接，
     *  并记 initialFocusFallbackActive 供数据晚到收敛判定。 */
    private boolean placeInitialFocus() {
        if (focusFirstContentCard()) {
            initialFocusFallbackActive = false;
            return true;
        }
        if (restoreTabRowFocus()) {
            initialFocusFallbackActive = true;
            return true;
        }
        initialFocusFallbackActive = false;
        return focusAnyFocusable();
    }

    /** fix-focus：触摸模式感知的 requestFocus——5557（redroid/Android 13）实证根因：
     *  冷启动无遥控器输入时窗口处于触摸模式（touchMode=true），focusable 但未设
     *  focusableInTouchMode 的视图 requestFocus 一律返回 false（实测 liveReq=false，
     *  视图 focusable/shown/attached/laidOut 全真、窗口有焦点）→ 初始焦点恒 NONE；
     *  首个方向键到达后框架退出触摸模式，故「UP/DOWN 可唤醒」。官方 TV 硬件
     *  （uiMode=television）冷启动即非触摸模式，不存在此限制。
     *  对策：放置前给目标视图补 focusableInTouchMode（TV 应用无触摸焦点交互场景，
     *  无副作用；遥控器首次按键后该标志即不再起作用）。 */
    private boolean requestFocusForPlace(View target) {
        if (target == null) {
            return false;
        }
        if (target.isInTouchMode() && !target.isFocusableInTouchMode()) {
            target.setFocusableInTouchMode(true);
        }
        if (target.requestFocus()) {
            return true;
        }
        // fix-coldstart-focus：触摸模式（emulator uiMode 非 television）下 requestFocus
        // 可能静默失败 → requestFocusFromTouch 兜底（与 FeedPage.focusFirstItemRetry/
        // showState 既有口径一致）。非触摸模式 requestFocusFromTouch 委托 requestFocus
        // （已失败）→ 同败，无副作用；标志只补在目标视图（卡片/Tab 等落焦视图），非全局。
        return target.requestFocusFromTouch();
    }

    /** fix-focus：focused 节点有效性——null/未挂载/不可聚焦/不可见/容器自身
     *  （内容区、tab 滚动、滚动容器、root 兜底）均视为无效：容器聚焦时焦点分发
     *  与 a11y 行为异常（findFirstFocusable 同结论），需重放到具体控件。 */
    private boolean isValidFocus(@Nullable View focused) {
        if (focused == null || !focused.isAttachedToWindow() || !focused.isShown()
                || !focused.isFocusable()) {
            return false;
        }
        if (focused == contentRoot || focused == tabScroll || focused == homeScroll
                || focused == mineScroll) {
            return false;
        }
        // integration12：滚动容器（RecyclerView）自身持焦 = 无效——与 homeScroll/
        // mineScroll 同语义（容器持焦时焦点分发/a11y 异常，需重放到具体卡片）；
        // 精选页 rv 抢焦实证（5560：双图卡不可聚焦）。
        if (focused instanceof RecyclerView) {
            return false;
        }
        View root = findViewById(R.id.root);
        return focused != root;
    }

    /** fix-focus：tab 行焦点恢复（复用 restoreTabFocus 的「焦点即选中」与图片 tab
     *  跳过逻辑）；返回焦点是否真实落定。 */
    private boolean restoreTabRowFocus() {
        restoreTabFocus();
        return isValidFocus(getCurrentFocus());
    }

    /** fix-focus：末位兜底——窗口 decor 内先序第一个可见可聚焦视图。 */
    private boolean focusAnyFocusable() {
        View decor = getWindow() != null ? getWindow().getDecorView() : null;
        View target = findFirstFocusable(decor);
        return requestFocusForPlace(target);
    }

    /** fix-focus：按键兜底判定——方向键/OK（官方行为：任意键唤焦点）。 */
    private static boolean isFocusWakeKey(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_DPAD_UP
                || keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                || keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                || keyCode == KeyEvent.KEYCODE_DPAD_CENTER
                || keyCode == KeyEvent.KEYCODE_ENTER;
    }

    /** fix-focus：焦点描述（日志/断言证据）：类名+id，无焦点为 NONE。 */
    private String describeFocus() {
        View focused = getCurrentFocus();
        if (focused == null) {
            return "NONE";
        }
        return focused.getClass().getSimpleName() + "@0x"
                + Integer.toHexString(focused.getId());
    }

    // ---------------------------------------------------------------- 右侧预览氛围层
    // audit-baseline P1-2 Phase A 控制器。设计要点：
    // ① 唯一驱动源 = decor 级全局焦点监听（onGlobalFocusChanged），不侵入
    //    swapContentPage/selectTab/contentMutating/不变量检查任何一行；
    // ② 封面源 = 选中卡 iv_cover 上已解码位图（卡片适配器 Glide 请求的共享
    //    Bitmap）：零额外网络、零新依赖、低采样上采样即「模糊压暗」观感；
    // ③ 节流 = 180ms 防抖 + 同位图标识跳过；
    // ④ 失败降级 = 封面未就绪/加载失败 → 保持现状（首帧前为 gone = 右半黑，
    //    与官方封面加载失败观感一致，papercut 05-content-loaded 实证），不崩溃；
    // ⑤ 焦点零影响 = 氛围层全节点 focusable=false，永不入 FocusFinder 候选集。

    /** Phase A 启用开关（集中控制，便于后续扩展）：启用右半屏氛围层的页面类型。
     *  推荐/影视/推广位(蓝色星球3)/精选 = 右半屏全黑的四个场景（报告场景 01/02/03/05）。
     *  番剧(PAGE_PGC)不启用：PgcPartitionPage 右半屏已有详情区（pgc_detail_cover
     *  [503,148][1280,586] + 信息栏 tv_score/fl_tags/pgc_desc_row，golden-v1
     *  04_tab_anime.xml 实证），已承担官方 bg_cover 角色；且官方 tab 页预览容器
     *  之外背景为纯黑（off_tab_fanju：bg_cover 仅 [562,118][1184,469]），全屏封面
     *  反而偏离官方。Phase B（内嵌预览 + 追剧按钮 + 完整信息栏）落地后一行开启。 */
    private static boolean ambientEnabledFor(int pageKind) {
        return pageKind == HomeTabs.PAGE_RCMD
                || pageKind == HomeTabs.PAGE_POPULAR
                || pageKind == HomeTabs.PAGE_PROMO
                || pageKind == HomeTabs.PAGE_JX;
    }

    /** 「查看详情」入口启用开关：仅首页/推荐页。官方 off_h3/off_01 的 tab_br
     *  fl_jump [1034,651][1184,720] 存在于首页；官方 tab 页（off_tab_fanju）右下
     *  为信息栏 mPlayAllTv「追剧」[1043,656][1136,688]（Phase B 目标），无「查看
     *  详情」——tab 页放该入口会与 Phase B 信息栏/追剧钮同角落冲突。 */
    private static boolean ambientJumpEnabledFor(int pageKind) {
        return pageKind == HomeTabs.PAGE_RCMD;
    }

    /** 全局焦点变化入口：氛围层显隐/换图的唯一决策点。 */
    private void onAmbientFocusChanged(View newFocus) {
        if (previewAmbient == null || ambientBgCover == null) {
            return;
        }
        // 页面切换重入窗口内的焦点重分配事件跳过：切换完成后 ensureInitialFocus
        // 会再发一次焦点事件收敛氛围层（避免 swap 中途读到半切换状态）。
        if (contentMutating) {
            return;
        }
        // 搜索/我的等覆盖页打开：氛围层让位（覆盖页自有背景语义）。
        if (overlayPage != null) {
            hideAmbientLayer();
            return;
        }
        int pageKind = currentTabPageKind();
        if (pageKind < 0) {
            return;
        }
        View card = findCardItemView(newFocus);
        if (card == null) {
            // 焦点不在卡片上：未启用页面的任何持焦位（rail tab/容器/状态视图等）
            // 一律隐藏，避免旧封面透出到未启用页面；
            // 启用页面内：仅当落在 tab 行且目标 tab 未启用时隐藏（页面切换随
            // selectTab 跟进，此处先隐藏）；其余位置（气泡行/根容器/失焦）保持
            // 现状——官方氛围层在页内导航期间常驻，不随焦点离卡消失。
            if (!ambientEnabledFor(pageKind)) {
                hideAmbientLayer();
                return;
            }
            if (newFocus != null && tabRow instanceof ViewGroup
                    && isDescendantOf(newFocus, (ViewGroup) tabRow)) {
                int tabIdx = indexOfTabView(newFocus);
                if (tabIdx >= 0 && !ambientEnabledFor(homeTabs.get(tabIdx).page)) {
                    hideAmbientLayer();
                }
            }
            return;
        }
        if (!ambientEnabledFor(pageKind)) {
            // 焦点落在未启用页面的卡片上（如在追/频道）：隐藏氛围层。
            hideAmbientLayer();
            return;
        }
        Bitmap cover = coverBitmapOf(card);
        if (cover == null || cover == lastAmbientBitmap) {
            // 封面未解码/加载失败 → 保持现状（不隐藏、不崩溃）；同封面 → 节流跳过。
            return;
        }
        scheduleAmbientUpdate(cover, pageKind);
    }

    /** 当前选中 tab 的页面类型（-1 = 非法/未初始化）。 */
    private int currentTabPageKind() {
        int idx = selectedTab;
        if (idx < 0 || homeTabs == null || idx >= homeTabs.size()) {
            return -1;
        }
        return homeTabs.get(idx).page;
    }

    /** 从焦点视图上溯到 RecyclerView 直接子视图 = 卡片 item 视图；
     *  途中触及 contentRoot（页根本身持焦）或非卡结构 → null。 */
    private View findCardItemView(View v) {
        View cur = v;
        while (cur != null) {
            ViewParent parent = cur.getParent();
            if (parent instanceof RecyclerView) {
                return cur;
            }
            if (parent == contentRoot) {
                return null;
            }
            cur = parent instanceof View ? (View) parent : null;
        }
        return null;
    }

    /** 卡片封面源位图：item 根内 iv_cover 的已解码 Bitmap（与卡片共用同一
     *  Bitmap 实例，零额外解码/网络）；非位图源/过小/未加载 → null（降级）。 */
    private Bitmap coverBitmapOf(View cardView) {
        if (!(cardView instanceof ViewGroup)) {
            return null;
        }
        View cover = ((ViewGroup) cardView).findViewById(R.id.iv_cover);
        if (!(cover instanceof ImageView)) {
            return null;
        }
        Drawable d = ((ImageView) cover).getDrawable();
        if (d instanceof BitmapDrawable) {
            Bitmap b = ((BitmapDrawable) d).getBitmap();
            if (b != null && !b.isRecycled() && b.getWidth() >= 48
                    && b.getHeight() >= 27) {
                return b;
            }
        }
        return null;
    }

    /** 防抖 180ms 应用氛围层：置位图 + 显隐容器/「查看详情」入口。 */
    private void scheduleAmbientUpdate(final Bitmap cover, final int pageKind) {
        // fix-ambient-d1：新的氛围更新已接管 → 取消未决的封面重试（避免旧梯子
        // 在更新落地后再跑一轮无谓复检；复检幂等，取消只为收敛时机清晰）。
        cancelAmbientCoverRetry();
        if (ambientPendingUpdate != null) {
            ambientHandler.removeCallbacks(ambientPendingUpdate);
        }
        ambientPendingUpdate = new Runnable() {
            @Override
            public void run() {
                ambientPendingUpdate = null;
                ambientPendingPageKind = -1;
                if (isFinishing() || previewAmbient == null || ambientBgCover == null) {
                    return;
                }
                lastAmbientBitmap = cover;
                ambientBgCover.setImageBitmap(cover);
                previewAmbient.setVisibility(View.VISIBLE);
                ambientJump.setVisibility(ambientJumpEnabledFor(pageKind)
                        ? View.VISIBLE : View.GONE);
            }
        };
        ambientPendingPageKind = pageKind;
        ambientHandler.postDelayed(ambientPendingUpdate, 180);
    }

    /** fix-ambient-d1/d2：氛围层收敛触发入口——为唯一驱动源（全局焦点监听）补
     *  「数据/焦点收敛点」重触发。冷启动盲区（D1）：初始焦点事件早于封面 Glide
     *  解码完成（或被切页 contentMutating 窗口丢弃），此后无焦点事件再触发 →
     *  右半屏全黑直到首次按键；切 tab 窗口期（D2）：焦点事件被丢弃/未到达，
     *  「查看详情」pill 短暂残留。调用点：runInitialFocus post 收敛体（两出口）
     *  与 ensureInitialFocus 触发点（含 selectTab 的 page-switch）。 */
    private void requestAmbientConverge(String reason) {
        if (isFinishing() || contentRoot == null
                || previewAmbient == null || ambientBgCover == null) {
            return;
        }
        if (contentMutating) {
            // 被页面切换窗口挡住（切换中焦点事件已被 onAmbientFocusChanged 丢弃）
            // → post 延后到下一消息一次性复检；届时仍在窗口内则放弃（不递归、不轮询）。
            contentRoot.post(new Runnable() {
                @Override
                public void run() {
                    if (!contentMutating) {
                        tryAmbientConverge(reason);
                    }
                }
            });
            return;
        }
        tryAmbientConverge(reason);
    }

    /** fix-ambient-d1/d2：单次氛围收敛检查（只读视图状态 + 防抖 setVisibility，
     *  焦点零影响）。口径与 onAmbientFocusChanged 对齐：覆盖页让位 → 未启用页隐藏
     *  → pill 按当前 tab 立即收敛（D2，不等封面）→ 焦点卡/内容区首卡封面 →
     *  未解码有界重试（D1）。
     *  fix-ambient-retry-reset：单参版 = 外部触发入口（仅 requestAmbientConverge
     *  调用），收敛前无条件重置重试梯子；重试链自维持走双参版 fromRetry=true
     *  不重置 → 梯子保持有界。 */
    private void tryAmbientConverge(String reason) {
        tryAmbientConverge(reason, false);
    }

    private void tryAmbientConverge(String reason, boolean fromRetry) {
        if (!fromRetry) {
            // fix-ambient-retry-reset：外部触发 = 新梯子——无条件重置计数并取消旧
            // pending 重试。旧实现只在 scheduleAmbientCoverRetry 的「pending !=
            // null」分支重置：梯子耗尽（3×300ms）后 pending==null、count==3 永不
            // 复位 → 之后所有收敛触发（含 feed-data:ambient）直奔 exhausted 分支
            // 放弃 → 慢封面场景氛围层永不出现（v36 实测）。
            resetAmbientCoverLadder();
        }
        if (isFinishing() || previewAmbient == null || ambientBgCover == null) {
            return;
        }
        // 覆盖页让位：覆盖页打开期间不动氛围层状态（同 onAmbientFocusChanged）。
        if (overlayPage != null) {
            return;
        }
        int pageKind = currentTabPageKind();
        if (pageKind < 0) {
            return;
        }
        // D2 竞态加固：180ms 防抖窗口内切 tab 时，旧 pageKind 的 pending 更新落地
        // 会把 pill/封面刷回旧 tab 状态（残留复现）→ 取消过期 pending，状态收敛到
        // 当前 tab（同 tab 的 pending 不取消，保留防抖语义）。
        if (ambientPendingUpdate != null && ambientPendingPageKind != pageKind) {
            ambientHandler.removeCallbacks(ambientPendingUpdate);
            ambientPendingUpdate = null;
            ambientPendingPageKind = -1;
        }
        if (!ambientEnabledFor(pageKind)) {
            // 未启用页：收敛到隐藏（同 onAmbientFocusChanged「焦点不在卡片」分支
            // 口径），防切 tab 窗口期旧封面 + pill 透出（D2）。
            hideAmbientLayer();
            return;
        }
        // D2：pill 显隐按当前 tab 立即收敛——ambient_jump 是 preview_ambient 子节点，
        // 容器 gone 时 pill 自然不可见，提前置位无副作用；全部节点 focusable=false。
        if (ambientJump != null) {
            ambientJump.setVisibility(ambientJumpEnabledFor(pageKind)
                    ? View.VISIBLE : View.GONE);
        }
        View card = findCardItemView(getCurrentFocus());
        if (card == null) {
            // 焦点不在卡上（收敛点早于焦点放置/焦点在别处）：回退内容区首个可见卡
            // （与 placeInitialFocus 首卡搜索同口径；contentRoot 单页不变量保证
            // 搜到的必是当前页卡片）。
            card = findFirstFocusableCard(contentRoot);
        }
        Bitmap cover = card == null ? null : coverBitmapOf(card);
        if (cover == null) {
            // 封面未解码（Glide 在途）/无卡 → 有界重试（D1）；超限放弃 = 既有降级
            // 观感（右半黑直到下次焦点事件/数据触发），不崩溃、不无限轮询。
            Log.i(TAG, "ambientConverge[" + reason + "] cover not ready"
                    + " (card=" + (card == null ? "null" : card.getClass().getSimpleName())
                    + ") → bounded retry");
            scheduleAmbientCoverRetry(reason);
            return;
        }
        if (cover == lastAmbientBitmap) {
            return; // 节流：同封面不重刷（pill 已在上方收敛）。
        }
        scheduleAmbientUpdate(cover, pageKind);
    }

    /** fix-ambient-d1/retry-reset：封面未就绪有界重试调度。梯子重置只属于外部触发
     *  入口（tryAmbientConverge fromRetry=false → resetAmbientCoverLadder）与
     *  cancelAmbientCoverRetry；本方法只调度并递增计数——重试链
     *  （retry → tryAmbientConverge(_, true) → scheduleAmbientCoverRetry）不重置，
     *  计数单调递增至 AMBIENT_COVER_MAX_RETRIES 后在 exhausted 分支停止，必然终止；
     *  闭包只持 String reason，不持有 Bitmap。 */
    private void scheduleAmbientCoverRetry(String reason) {
        if (ambientCoverRetryPending != null) {
            // 防御：到达此处 pending 通常应为空（外部入口已清；重试链在复检前
            // 置空）。若仍有残留则取消旧重试避免双链——但不得在此重置计数：
            // 计数重置只属于外部触发与 cancelAmbientCoverRetry。
            ambientHandler.removeCallbacks(ambientCoverRetryPending);
            ambientCoverRetryPending = null;
        }
        if (ambientCoverRetries >= AMBIENT_COVER_MAX_RETRIES) {
            Log.i(TAG, "ambientConverge[" + reason + "] retry ladder exhausted ("
                    + AMBIENT_COVER_MAX_RETRIES + ") — keeping existing degradation");
            return;
        }
        ambientCoverRetries++;
        ambientCoverRetryPending = new Runnable() {
            @Override
            public void run() {
                ambientCoverRetryPending = null;
                // 重试链自维持：fromRetry=true → 不重置计数 → 梯子有界。
                tryAmbientConverge(reason + ":retry", true);
            }
        };
        ambientHandler.postDelayed(ambientCoverRetryPending,
                AMBIENT_COVER_RETRY_DELAY_MS);
    }

    /** fix-ambient-d1：取消未决封面重试（收敛成功/氛围层主动隐藏/新更新接管）。
     *  fix-ambient-retry-reset：取消 = 梯子结束 → 计数复位，下次外部触发按全新
     *  梯子起算（否则耗尽/取消后 count==MAX 会让后续所有触发直奔 exhausted）。 */
    private void cancelAmbientCoverRetry() {
        resetAmbientCoverLadder();
    }

    /** fix-ambient-retry-reset：重试梯子归零——取消并清空 pending + 计数清零。
     *  调用点仅限两处：① 外部触发入口（tryAmbientConverge fromRetry=false）；
     *  ② cancelAmbientCoverRetry（隐藏/新更新接管 = 梯子结束）。重试链自维持
     *  不得调用本方法——否则每次复检都重置计数，梯子将无限循环。 */
    private void resetAmbientCoverLadder() {
        ambientCoverRetries = 0;
        if (ambientCoverRetryPending != null) {
            ambientHandler.removeCallbacks(ambientCoverRetryPending);
            ambientCoverRetryPending = null;
        }
    }

    /** 隐藏氛围层并释放位图引用（回到右半黑现状；下次卡焦点再显示）。 */
    private void hideAmbientLayer() {
        if (ambientPendingUpdate != null) {
            ambientHandler.removeCallbacks(ambientPendingUpdate);
            ambientPendingUpdate = null;
        }
        // fix-ambient-d1：主动隐藏（覆盖页/未启用页/焦点离开启用页）= 取消未决封面
        // 重试——重试只服务「封面就绪后显示」，隐藏语义下不得再复检重显。
        cancelAmbientCoverRetry();
        if (previewAmbient != null
                && previewAmbient.getVisibility() == View.VISIBLE) {
            previewAmbient.setVisibility(View.GONE);
            ambientBgCover.setImageDrawable(null);
            lastAmbientBitmap = null;
        }
    }

    private static boolean isDescendantOf(View v, ViewGroup potentialAncestor) {
        if (v == null || potentialAncestor == null) {
            return false;
        }
        View cur = v;
        while (cur != null) {
            if (cur == potentialAncestor) {
                return true;
            }
            ViewParent p = cur.getParent();
            cur = p instanceof View ? (View) p : null;
        }
        return false;
    }

    /** 焦点视图 → tab 行内下标（图片 tab/文本 tab 通用；-1 = 不在 tab 行）。 */
    private int indexOfTabView(View v) {
        if (tabViews == null) {
            return -1;
        }
        for (int i = 0; i < tabViews.length; i++) {
            if (tabViews[i] instanceof ViewGroup
                    && isDescendantOf(v, (ViewGroup) tabViews[i])) {
                return i;
            }
        }
        return -1;
    }

    // ---------------------------------------------------------------- 页面工厂

    private View getOrCreatePage(int index) {
        if (pages[index] != null) {
            return pages[index];
        }
        // fix-home：页面工厂按 HomeTabs 内容页类型分发（搜索/我的不再是 tab，
        // 为气泡 CENTER 进入的覆盖页）。
        int pageKind = homeTabs.get(index).page;
        View page;
        if (pageKind == HomeTabs.PAGE_HOME) {
            page = buildHomePage();
        } else {
            page = buildFeedPage(index);
        }
        pages[index] = page;
        return page;
    }

    /** fix-tab-overlay-heal-crash：废弃引用给定视图的页面缓存槽位（pages/feedPages
     *  置 null + tabStarted 复位，下次 getOrCreatePage 重建新实例并由 selectTab 正常
     *  start()）。
     *
     *  <p>为何无法避免（仅 {@link #swapContentPage(View)} 的 detach-stuck 分支调用）：
     *  「幽灵」态（视图 mParent 非空、但父子数组不含它——重入 addView 遗留的数组/指针
     *  不一致）下 removeView 无法 detach，swapContentPage 只能放弃本次 swap。若不废弃
     *  缓存槽位，pages[index] 仍引用该幽灵视图 → 此后每次选中该 tab 都重蹈「detach
     *  失败 → 放弃 swap」→ 该 tab 永久白屏直至进程重启。废弃槽位把「永久卡死」降级为
     *  「一次 swap 跳过 + 下次访问重建」，是 detach-stuck 分支保住可用性的最小必要恢复。
     *  重入守卫（contentMutating）已从源头阻止幽灵态产生，本分支是最后防线。</p> */
    private void invalidateStalePageCache(View page) {
        if (pages == null || page == null) {
            return;
        }
        for (int i = 0; i < pages.length; i++) {
            if (pages[i] == page) {
                pages[i] = null;
                if (feedPages != null && i < feedPages.length) {
                    feedPages[i] = null;
                }
                if (tabStarted != null && i < tabStarted.length) {
                    tabStarted[i] = false;
                }
                return;
            }
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private View buildFeedPage(int index) {
        final int tab = index;
        // fix-home P0：按 HomeTabs 内容页类型分发；全部 B 站请求经 HomeFetchGate
        // （≥2s 串行风控闸，批次验收要求）。
        final int pageKind = homeTabs.get(tab).page;
        // pgcstruct-p1：页面视图（View）与控制器（PageController）双职责——
        // addView/return 走 View，feedPages 缓存走 PageController（start/isAtTop）。
        View feed;
        if (pageKind == HomeTabs.PAGE_RCMD) {
            // P0 核心：推荐 tab = 官方单列行卡（rv_list x=27，346x91 垂直滚动），
            // 数据源不变 = rcmd（与网格卡同源，仅布局不同）。
            feed = new FeedPage<Models.VideoCard>(this,
                    (page, cb) -> HomeFetchGate.run(() -> BiliClient.fetchRcmd(page,
                            new BiliClient.Callback<Models.RcmdData>() {
                                @Override
                                public void onSuccess(Models.RcmdData data) {
                                    // fix-ad-card-filter：rcmd 混入广告卡（goto=ad / is_ad=true，
                                    // 顶层 bvid/pic/title 全空），不过滤则 Glide 加载空值透出
                                    // ph_cover_bg 灰底放大镜占位卡、点击空 bvid 只弹「视频信息
                                    // 不完整」死焦点位；与 bindHomeMosaic 同源 G-04 过滤。
                                    // hasNext 仍按原始列表判定，保留原分页语义。
                                    List<Models.VideoCard> raw = data == null ? null : data.item;
                                    List<Models.VideoCard> items = filterPlayableCards(raw);
                                    cb.onResult(items, raw != null && !raw.isEmpty());
                                }

                                @Override
                                public void onError(String reason) {
                                    cb.onError(reason);
                                }
                            })),
                    cb -> new HomeRowAdapter(MainActivity.this, card -> playVideo(card)),
                    card -> playVideo(card),
                    true);
        } else if (pageKind == HomeTabs.PAGE_FOLLOW) {
            // pgcstruct-p1：在追页 = 左竖 tab（追更/追番/追剧/预约）+ 右侧内容。
            // 我的常看 → HistoryActivity；登录卡 → LoginActivity；推荐卡 → 番剧索引接口；
            // 追番/追剧/预约无可用 API → 官方空态。结构与数据映射见 FollowPage javadoc。
            feed = new FollowPage(this,
                    season -> playPgc(season),
                    () -> startActivity(new Intent(MainActivity.this, HistoryActivity.class)),
                    this::doLogin);
        } else if (pageKind == HomeTabs.PAGE_PROMO) {
            // 推广位 P0 占位：rcmd 网格（官方推广内容 = P1 GM-026），数据源保留。
            feed = new FeedPage<Models.VideoCard>(this,
                    (page, cb) -> HomeFetchGate.run(() -> BiliClient.fetchRcmd(page,
                            new BiliClient.Callback<Models.RcmdData>() {
                                @Override
                                public void onSuccess(Models.RcmdData data) {
                                    // fix-ad-card-filter：推广位与推荐 tab 同源 rcmd，广告卡
                                    // 同样原样透传渲染为占位空卡，按同一 G-04 口径过滤
                                    // （可播卡行为不变；hasNext 按原始列表判定）。
                                    List<Models.VideoCard> raw = data == null ? null : data.item;
                                    List<Models.VideoCard> items = filterPlayableCards(raw);
                                    cb.onResult(items, raw != null && !raw.isEmpty());
                                }

                                @Override
                                public void onError(String reason) {
                                    cb.onError(reason);
                                }
                            })),
                    cb -> new VideoGridAdapter(card -> playVideo(card)),
                    card -> playVideo(card));
        } else if (pageKind == HomeTabs.PAGE_CHANNEL) {
            // pgcstruct-p1：频道页 = 左 chips 列（157x48 pitch 59）+ 右侧单列行卡。
            // mCardListRv 宽：dump 来源 147..535（=388px）与官方资源 wrap_content 口径冲突，按 dump 宽 388px 实施。
            // 官方频道内容无拉取 API → chips 承载结构/焦点/选中态 1:1，
            // 右侧 = popular feed（与替换前占位同源）。详见 ChannelPage javadoc。
            feed = new ChannelPage(this, card -> playVideo(card));
        } else if (pageKind == HomeTabs.PAGE_JX) {
            // jxpage-p1 R-01：精选页 = 官方 sections 纵向（双图行 llTwoPicture + 历史记录块 +
            // 分区行卡），popular 6 列网格废弃。数据映射（现有接口，HomeFetchGate ≥2s 串行风控）：
            // popular p1（前 2 条=双图行，其余=「为你推荐」行卡；触底加载 p2，分页 ≤2）
            // + rcmd（「大家都在看」）；失败/空 → 官方空态（可点重试）。详见 JxPage javadoc。
            JxPage jx = new JxPage(this, new JxPage.Callbacks() {
                @Override
                public void onPlayCard(Models.VideoCard card) {
                    playVideo(card);
                }

                @Override
                public void onOpenHistory() {
                    startActivity(new Intent(MainActivity.this, HistoryActivity.class));
                }

                @Override
                public void onNeedLogin() {
                    doLogin();
                }

                @Override
                public void onPlayHistory(Models.HistoryItem item) {
                    playHistoryItem(item);
                }
            });
            jxHistBlock = jx.getHistoryBlock();
            feed = jx;
        } else if (pageKind == HomeTabs.PAGE_PGC) {
            // pgcstruct-p1：PGC 分区页 = 入口行（推荐/热播，焦点即选中切 sort）+
            // 单列行卡（346x91）+ 右侧详情区（预览位+信息栏，焦点联动）。
            // seasonType 来自 HomeTabs（官方分区映射）；详见 PgcPartitionPage javadoc。
            final CategoryMeta catMeta = homeTabs.get(tab);
            final int seasonType = catMeta.pgcType;
            // gaps4-p1 G-12：分区展示名传入（榜单标签/竖排提示文案）
            feed = new PgcPartitionPage(this, seasonType, catMeta.name,
                    season -> playPgc(season));
        } else {
            // PAGE_POPULAR（影视/热门）：6 列网格，现有数据源
            FeedPage<Models.VideoCard> popularFeed = new FeedPage<Models.VideoCard>(this,
                    (page, cb) -> HomeFetchGate.run(() -> BiliClient.fetchPopular(page,
                            new BiliClient.Callback<Models.PopularData>() {
                                @Override
                                public void onSuccess(Models.PopularData data) {
                                    List<Models.VideoCard> items = data == null
                                            ? null : data.list;
                                    boolean hasNext = items != null && items.size() >= 20;
                                    cb.onResult(items, hasNext);
                                }

                                @Override
                                public void onError(String reason) {
                                    cb.onError(reason);
                                }
                            })),
                    cb -> new VideoGridAdapter(card -> playVideo(card)),
                    card -> playVideo(card));
            // GM-027：官方影视页底部 [热门排行榜] section（SPEC.md:161-167，
            // main_initial.xml 1184x720 dump 实测）——replica 为网格 header
            // （span 6 全宽）：标题 + 4 子 tab（电影榜/纪录片榜/电视剧榜/综艺榜）
            // + 横向排行卡行。section 自带 season 映射与 5min TTL 缓存，不参与
            // FeedPage 分页；卡点击 → fetchPgcSeasonDetail 解首集 → playPgc。
            popularRankSection = new PopularRankSectionView(this, season -> playPgc(season));
            popularFeed.setHeaderView(popularRankSection);
            feed = popularFeed;
        }
        // fix-coldstart-focus：FeedPage 系内容页（推荐/影视/推广位）首屏数据晚到
        // （HomeFetchGate ≥2s 串行 + 网络）→ 冷启动初始焦点曾只能落 tab 行占位或
        // 死容器。FeedPage 在首屏回调过 fetchGen 代际守卫、首卡布局完成后通知此处
        // 再收敛一次初始焦点（用户已手动移动焦点/覆盖页打开时不抢占）。
        if (feed instanceof FeedPage) {
            // fix-home-focus-sweep P1/P2-1：网格容器不得持焦。RecyclerView 构造器
            // setFocusableInTouchMode(true)（1.3.2 字节码实证）→ 默认可持焦；几何寻焦
            // 常落容器（顶缘不比首卡远）→ 容器持焦 = 死焦点（clickable=false，OK 静默
            // no-op）且违反 isValidFocus 自判「RecyclerView 持焦 = 无效」（audit 1.5/1.6：
            // 影视/蓝色星球3 DOWN 落容器、卡片无路径可达）。显式去焦后卡片是内容区唯一
            // 焦点候选 → DOWN 一步落卡、首屏晚到（空网格）时焦点保持 tab 行不再落死容器。
            // scroll-to-focus 不受影响：RecyclerView.requestChildFocus →
            // LayoutManager.onRequestChildFocus → requestChildOnScreen 无条件滚动，
            // 与容器焦点位无关（fix-search-jx-focus 1.3.2 字节码实证）。
            // 同款去焦模式 = setupImageTab 图片 tab（本文件 941-942）/ SearchActivity。
            RecyclerView feedGrid = ((FeedPage<?>) feed).getGrid();
            feedGrid.setFocusable(false);
            feedGrid.setFocusableInTouchMode(false);
            ((FeedPage<?>) feed).setOnFirstScreenDataListener(new Runnable() {
                @Override
                public void run() {
                    ensureInitialFocusAfterData("feed-data");
                }
            });
        }
        feedPages[index] = (PageController) feed;
        // jxpage-p1：精选页历史块由 JxPage 内部持有（sections 纵向：双图行 → 历史块 → 分区行卡），
        // selectTab 仍经 jxHistBlock 引用每次选中刷新（5min TTL + HomeFetchGate 风控）。
        return feed;
    }

    // ---------------------------------------------------------------- 首页（马赛克）

    private View buildHomePage() {
        android.widget.FrameLayout wrapper = new android.widget.FrameLayout(this);
        LayoutInflater inflater = LayoutInflater.from(this);

        homeScroll = new ScrollView(this);
        homeScroll.setId(View.generateViewId());
        // fix-home-focus-sweep P2-1/P2-3：首页内容容器不得持焦——ScrollView 默认
        // focusable=true（5558 dump 实证），几何寻焦可落容器 = 死焦点（同 FeedPage
        // 网格容器语义；isValidFocus 本就把 homeScroll 持焦判无效）。去焦后 tab 行
        // DOWN 直落马赛克卡；子视图获焦滚动不受影响（scroll-to-focus 与容器焦点位无关）。
        homeScroll.setFocusable(false);
        homeScroll.setFocusableInTouchMode(false);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        int margin = getResources().getDimensionPixelSize(R.dimen.home_margin);
        column.setPadding(margin, 0, margin, 24);
        homeScroll.addView(column, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        int gapA = getResources().getDimensionPixelSize(R.dimen.home_gap_a);
        int gapB = getResources().getDimensionPixelSize(R.dimen.home_gap_b);
        int smallW = getResources().getDimensionPixelSize(R.dimen.home_small_w);
        int smallH = getResources().getDimensionPixelSize(R.dimen.home_small_h);
        int bigH = getResources().getDimensionPixelSize(R.dimen.home_big_h);

        // 第一行：用户卡 + 大卡 + 右列两小卡
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setGravity(Gravity.CENTER_VERTICAL);
        row1.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        View loginCard = inflater.inflate(R.layout.item_home_login, row1, false);
        bindHomeLoginCard(loginCard);
        row1.addView(loginCard);

        homeBigCard = inflater.inflate(R.layout.item_home_big, row1, false);
        int bigW = getResources().getDimensionPixelSize(R.dimen.home_big_w);
        LinearLayout.LayoutParams bigLp = new LinearLayout.LayoutParams(bigW, bigH);
        bigLp.leftMargin = gapA;
        row1.addView(homeBigCard, bigLp);
        homeBigCard.setOnClickListener(v -> onHomeCardActivated(0));

        LinearLayout rightColumn = new LinearLayout(this);
        rightColumn.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        colLp.leftMargin = gapB;
        for (int i = 0; i < 2; i++) {
            View small = inflater.inflate(R.layout.item_home_small, rightColumn, false);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(smallW, smallH);
            if (i > 0) {
                slp.topMargin = gapB;
            }
            rightColumn.addView(small, slp);
            final int idx = i + 1;
            small.setOnClickListener(v -> onHomeCardActivated(idx));
            homeSmallCards[idx - 1] = small;
        }
        row1.addView(rightColumn, colLp);
        column.addView(row1);

        // 第二行：四小卡
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams row2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        row2Lp.topMargin = gapB;
        for (int i = 0; i < 4; i++) {
            View small = inflater.inflate(R.layout.item_home_small, row2, false);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(smallW, smallH);
            if (i > 0) {
                slp.leftMargin = gapB;
            }
            row2.addView(small, slp);
            final int idx = i + 3;
            small.setOnClickListener(v -> onHomeCardActivated(idx));
            homeSmallCards[idx - 1] = small;
        }
        column.addView(row2, row2Lp);

        // 区块标题：官方「会员影视榜奉上~精彩一键直达」(48,561)-(432,590)，
        // GM-064：固定宽 384px=256dp acct_section_w（官方 off_08_home2 dump 384x29@48,561），gravity start；
        // 列 padding 43.2 + marginStart 4.8 对齐官方 x=48
        TextView sectionTitle = new TextView(this);
        sectionTitle.setText(R.string.home_section_title);
        sectionTitle.setTextColor(androidx.core.content.ContextCompat.getColor(
                this, R.color.white));
        sectionTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                getResources().getDimension(R.dimen.section_title));
        // GM-064 垂直对齐（官方 off_08_home2.fmt.xml:67 #title 384x29@48,561 设计px）：
        // 高 wrap_content(24px，12.67sp 字体度量)→固定 29px=dp(19.33f)，字垂直居中；
        // topMargin 24→33px=dp(22f)：实测标题顶 552 设计px(690 设备px)，+9 → 官方 561 设计px(701.25 设备px)。
        // 标题与其下排行行整块同移（区块内间距不变），排行卡顶 606 设计px 与官方 sub_content 卡顶一致。
        sectionTitle.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                getResources().getDimensionPixelSize(R.dimen.acct_section_w),
                // 官方 #title 高 29 设计px（384x29@48,561）；复用 acct_section_h
                // （19.33dp，29px 底部标题高）——dp() 与 getDimensionPixelSize 同走
                // Activity resources（densityDpi 固定 240 设计基准），换算等价。
                getResources().getDimensionPixelSize(R.dimen.acct_section_h));
        titleLp.topMargin = dp(22f); // 官方 y=561 设计px：实测 552+9=561；22dp×1.5=33px
        titleLp.setMarginStart(getResources().getDimensionPixelSize(R.dimen.card_pad));
        column.addView(sectionTitle, titleLp);

        // 排行行：官方 sub_content 横滑（43,604)-(1024,720)，每卡 = 序号区 92x111 +
        // 竖版封面 125x111 + 角标 37x21，卡 pitch 238；数据源 popular 热门接口（rank=序）。
        rankAdapter = new RankAdapter(card -> playVideo(card));
        RecyclerView rankRow = new RecyclerView(this);
        rankRow.setId(View.generateViewId());
        // fix-home-focus-sweep P2-1：排行行同为可持焦容器（RecyclerView 构造器默认）
        // ——去焦后排行卡（item_rank_card）是该行唯一焦点候选，容器不再截胡焦点。
        rankRow.setFocusable(false);
        rankRow.setFocusableInTouchMode(false);
        rankRow.setLayoutManager(new LinearLayoutManager(
                this, LinearLayoutManager.HORIZONTAL, false));
        rankRow.setClipToPadding(false);
        // 官方首卡 x=48：列 padding 43.2 + 行 padding 4.8
        int rankPad = getResources().getDimensionPixelSize(R.dimen.card_pad);
        rankRow.setPadding(rankPad, 0, rankPad, 0);
        int rankRowH = getResources().getDimensionPixelSize(R.dimen.rank_card_h);
        LinearLayout.LayoutParams popLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, rankRowH);
        // 官方标题底 590 → 卡顶 604，官方间距 14px；topMargin dp(10.67f)=16px 为
        // 既有实现值（按旧注释 588 推算所致，2px 偏差，reviewer-9 判定非阻塞）。
        popLp.topMargin = dp(10.67f);
        rankRow.setAdapter(rankAdapter);
        column.addView(rankRow, popLp);

        // fix-home P0：官方首页组合 = 推荐马赛克头 + 区块标题 + 排行行 + 单列行卡 feed。
        // 行卡（346x91 垂直单列）嵌在 homeScroll 内统一滚动，与马赛克/排行同源
        // rcmd+popular，无额外请求。用手动 LinearLayout feed（RecyclerView
        // wrap_content 嵌 ScrollView 会塌缩为 0 高），绑定逻辑与推荐 tab 行卡
        // adapter 共用 HomeRowAdapter.bindRowView；数据在 bindHomeMosaic 填充。
        homeRowFeed = new LinearLayout(this);
        homeRowFeed.setId(View.generateViewId());
        homeRowFeed.setOrientation(LinearLayout.VERTICAL);
        int feedIndent = getResources().getDimensionPixelSize(R.dimen.feed_indent);
        homeRowFeed.setPadding(feedIndent, 0, feedIndent, 0);
        LinearLayout.LayoutParams rowFeedLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowFeedLp.topMargin = dp(16f); // 排行行与行卡区间距
        column.addView(homeRowFeed, rowFeedLp);

        wrapper.addView(homeScroll, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 首页状态层（加载/失败重试）
        inflater.inflate(R.layout.view_page_state, wrapper, true);
        homeStateView = wrapper.findViewById(R.id.state_view);
        homeStateProgress = wrapper.findViewById(R.id.state_progress);
        homeStateText = wrapper.findViewById(R.id.state_text);
        homeRetryButton = wrapper.findViewById(R.id.retry_button);
        homeRetryButton.setOnClickListener(v -> loadHomeIfNeeded(true));

        return wrapper;
    }

    private void bindHomeLoginCard(View card) {
        homeLoginAvatar = card.findViewById(R.id.iv_avatar);
        homeLoginUname = card.findViewById(R.id.tv_uname);
        homeLoginVip = card.findViewById(R.id.tv_vip_status);
        homeLoginButton = card.findViewById(R.id.btn_login);
        homeLogoutButton = card.findViewById(R.id.btn_logout);
        // fix-logout-focus 方案A：留存卡根引用（显式焦点链用；R.id.card_root 被
        // 多卡片布局复用不可作解析键）。链本身随登录态在 updateHomeLogoutFocusChain
        // 设置/清除（本方法尾部 refreshAccountAreas 首绑时即生效）。
        homeLoginCardRoot = card;
        homeLoginButton.setOnClickListener(v -> doLogin());
        homeLogoutButton.setOnClickListener(v -> doLogout());
        card.setOnClickListener(v -> {
            // fix-home-focus-sweep P2-3：原子卡规则后初始焦点落在用户卡根本身
            // （card_root）——旧实现登录态 no-op，卡根持焦后 OK 即「死焦点」。
            // 登录态 → 打开「我的」覆盖页（账号卡语义，与个人中心气泡同一入口
            // 链路：overlayPage=minePageView，BACK 经 restoreMineBubbleFocus 回顶栏）；
            // 未登录态保持 doLogin。登出钮（btn_logout）独立可聚焦/可点击——
            // fix-logout-focus：登出入口 = 卡根持焦 DOWN 显式达 btn_logout
            // （updateHomeLogoutFocusChain），登出后锚回 btn_login（doLogout）。
            if (!AuthSession.isLogin()) {
                doLogin();
            } else {
                showMineOverlay();
            }
        });
        // G-05：首页页懒构建（getOrCreatePage）晚于 onCreate/onResume 的
        // refreshAccountAreas（彼时 homeLoginUname 尚 null，applyAccountTo 早退），
        // 不在此补渲染则「未登录/登录后可观看大会员清晰度」两行文案全缺
        // （self/s52_home_mosaic 仅剩头像+登录按钮）。官方 vip_header
        // (48,126)-(266,391) 218x265 卡含该两行文案；卡片几何维持官方值。
        refreshAccountAreas();
    }

    private void loadHomeIfNeeded(boolean retry) {
        if (homeLoading || (homeLoaded && !retry)) {
            return;
        }
        homeLoading = true;
        homeStateView.setVisibility(View.VISIBLE);
        homeStateProgress.setVisibility(View.VISIBLE);
        homeStateText.setText(R.string.loading);
        homeRetryButton.setVisibility(View.GONE);

        // fix-home P0 风控：首页流请求经 HomeFetchGate（≥2s 串行）——冷启动
        // rcmd+popular 自动拉开 2s，批次验收「B 站请求间隔 ≥2s」由闸兜底。
        HomeFetchGate.run(() -> BiliClient.fetchRcmd(1, new BiliClient.Callback<Models.RcmdData>() {
            @Override
            public void onSuccess(Models.RcmdData data) {
                homeLoading = false;
                homeLoaded = true;
                bindHomeMosaic(data == null ? null : data.item);
                homeStateView.setVisibility(View.GONE);
                // fix-focus P1：触发点③ 数据加载完成——冷启动窗口焦点早于本回调时
                // 初始焦点曾竞争失败（focused NONE）；此处卡片已绑定，焦点缺失即补放。
                // fix-coldstart-focus：改走数据晚到收敛口径——焦点为 tab 行占位（有效）
                // 且用户未动焦点时同样收敛到首卡；用户已手动移动焦点则不抢占。
                ensureInitialFocusAfterData("home-data");
            }

            @Override
            public void onError(String reason) {
                homeLoading = false;
                homeStateView.setVisibility(View.VISIBLE);
                homeStateProgress.setVisibility(View.GONE);
                homeStateText.setText(getString(R.string.load_failed,
                        reason == null ? "未知错误" : reason));
                homeRetryButton.setVisibility(View.VISIBLE);
                // fix-focus P1：触摸模式感知——否则冷启动加载失败时重试按钮也拿不到焦点。
                requestFocusForPlace(homeRetryButton);
            }
        }));
        HomeFetchGate.run(() -> BiliClient.fetchPopular(1, new BiliClient.Callback<Models.PopularData>() {
            @Override
            public void onSuccess(Models.PopularData data) {
                rankAdapter.setItems(data == null ? null : data.list);
            }

            @Override
            public void onError(String reason) {
                // 排行行失败不阻塞首页主体，仅提示
                Toast.makeText(MainActivity.this,
                        getString(R.string.load_more_failed,
                                reason == null ? "未知错误" : reason),
                        Toast.LENGTH_SHORT).show();
            }
        }));
    }

    /** G-04 可播放性判定（口径唯一来源）：可播卡 = bvid 非空 且（标题 或 封面非空）。
     *  rcmd 流混入广告卡（goto=ad / business_info.is_ad=true，顶层 bvid/pic/title/
     *  duration/owner/stat 全空，内容仅在 business_info），由此判定过滤。官方 TV 端
     *  广告走独立 AdExtra/adtrack 基础设施自渲染、不会出现空卡；我方无广告渲染，
     *  过滤即正确处置——不以 business_info 硬造广告卡。 */
    private static boolean isPlayableCard(@Nullable Models.VideoCard c) {
        return c != null && !TextUtils.isEmpty(c.bvid)
                && (!TextUtils.isEmpty(c.title) || !TextUtils.isEmpty(c.pic));
    }

    /** G-04 过滤：返回保序新列表，剔除 null 项与不可播卡（广告卡/空卡）；
     *  入参 null 原样返回 null，保留 FeedPage.onResult 的「null=无数据」语义。 */
    private static List<Models.VideoCard> filterPlayableCards(
            @Nullable List<Models.VideoCard> items) {
        if (items == null) {
            return null;
        }
        List<Models.VideoCard> out = new ArrayList<>(items.size());
        for (Models.VideoCard c : items) {
            if (isPlayableCard(c)) {
                out.add(c);
            }
        }
        return out;
    }

    /** 马赛克绑定：items[0]=大卡，[1..2]=右列小卡，[3..6]=第二行小卡。
     *  rcmd 流可能混入无 bvid 的特殊卡（广告/OGV/直播位），过滤后只保留可播视频卡，
     *  避免大卡等槽位绑定到不可播条目（点击无响应）。 */
    private void bindHomeMosaic(@Nullable List<Models.VideoCard> items) {
        homeCards.clear();
        if (items != null) {
            for (Models.VideoCard c : items) {
                // G-04：空卡禁入首页 feed/马赛克——除 bvid 外，标题与封面均空的卡
                // 过滤（官方 home 列表每行均有 tv_title+tv_source，off_01_cold_start
                // y122/213/…；空卡只显占位图且抢占焦点，self/s31_home_focus
                // row_card_root[51,390] 空节点可聚焦）。
                if (isPlayableCard(c)) {
                    homeCards.add(c);
                }
            }
        }
        for (int i = 0; i < 7; i++) {
            View card = i == 0 ? homeBigCard : homeSmallCards[i - 1];
            if (card == null || i >= homeCards.size()) {
                if (card != null) {
                    TextView title = card.findViewById(R.id.tv_title);
                    if (title != null) {
                        title.setText("");
                    }
                }
                continue;
            }
            Models.VideoCard vc = homeCards.get(i);
            ImageView cover = card.findViewById(R.id.iv_cover);
            TextView title = card.findViewById(R.id.tv_title);
            VideoGridAdapter.bindCover(card, cover, vc.pic, title, vc.title, vc.pic);
        }

        // fix-home P0：填充单列行卡 feed（官方首页 = 推荐马赛克头 + 排行行 + 行卡，
        // 行卡与马赛克同源 rcmd 数据，bindHomeMosaic 一并填充，无额外请求）。
        if (homeRowFeed != null) {
            homeRowFeed.removeAllViews();
            LayoutInflater fi = LayoutInflater.from(this);
            int rowW = getResources().getDimensionPixelSize(R.dimen.row_card_w);
            int rowH = getResources().getDimensionPixelSize(R.dimen.row_card_h);
            int rowGap = getResources().getDimensionPixelSize(R.dimen.row_gap);
            for (Models.VideoCard c : homeCards) {
                View row = fi.inflate(R.layout.item_home_row, homeRowFeed, false);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(rowW, rowH);
                rlp.bottomMargin = rowGap;
                HomeRowAdapter.bindRowView(row, c, this, this::onHomeRowActivated);
                homeRowFeed.addView(row, rlp);
            }
        }
    }

    private void onHomeCardActivated(int index) {
        if (index >= homeCards.size()) {
            Toast.makeText(this, "视频信息不完整，无法播放", Toast.LENGTH_SHORT).show();
            return;
        }
        playVideo(homeCards.get(index));
    }

    /** fix-home：首页单列行卡点击 → 播放（与马赛克卡一致）。 */
    private void onHomeRowActivated(Models.VideoCard card) {
        playVideo(card);
    }

    // ---------------------------------------------------------------- 覆盖页（搜索/我的）

    /** fix-home P0：搜索覆盖页——气泡「搜索」CENTER 进入（官方搜索为独立入口，非 tab）。
     *  返回：BACK 或选中任一内容 tab。 */
    private void showSearchOverlay() {
        if (searchPageView == null) {
            searchPageView = buildSearchPage();
        }
        overlayPage = searchPageView;
        // fix-tab-overlay-heal-crash（P0）L3：变更窗口——removeAllViews/addView 期间
        // 焦点重分配（旧焦点在被移除页内）可重入 selectTab 清空 overlayPage/破坏子数组
        // （verify-v30 A' 根因）→ 重入被 selectTab/swapContentPage 首部守卫拦截。
        contentMutating = true;
        try {
            contentRoot.removeAllViews();
            contentRoot.addView(searchPageView);
        } finally {
            contentMutating = false;
        }
        syncTabRowVisibility();
        if (!searchOverlayStarted && searchFeed != null) {
            searchOverlayStarted = true;
            searchFeed.showEmpty(getString(R.string.search_first));
        }
        if (keywordEdit != null) {
            keywordEdit.requestFocus();
        }
    }

    /** fix-home P0：我的覆盖页——气泡「账号」/「营销位」CENTER 进入。 */
    private void showMineOverlay() {
        if (minePageView == null) {
            minePageView = buildMinePage();
            minePageView.setLayoutParams(new android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        overlayPage = minePageView;
        // fix-tab-overlay-heal-crash（P0）L3：变更窗口——移除内容页（持焦卡所在页）时
        // 框架同步焦点重分配 → 持焦 tab onFocusChange → 重入 selectTab 清空 overlayPage
        // 并嵌套 swap（verify-v30 A' 崩溃根因：影视持焦 → 个人中心 → 崩溃）→ 窗口内
        // 重入一律被守卫拦截，overlayPage 不被抹、子数组不被破坏。
        contentMutating = true;
        try {
            contentRoot.removeAllViews();
            contentRoot.addView(minePageView);
        } finally {
            contentMutating = false;
        }
        syncTabRowVisibility();
        refreshMine();
        // fix-auth G3-10：账号页初始焦点——旧实现打开覆盖页后无任何焦点放置，
        // dump 无 focused 节点（遥控「无焦点」观感），首个 DOWN 直接落最底部榜单卡。
        // 气泡 CENTER 进入时旧焦点（气泡行）仍「有效」，ensureInitialFocus 幂等
        // 守卫会 no-op → 焦点滞留气泡行。先显式收敛到覆盖页顶部主按钮
        // （登录/开通超级大会员 = 官方顶部用户卡位），失败再交 ensureInitialFocus
        // 有界重试兜底。DOWN 按卡序遍历，不落底、不跳空。
        convergeMineOverlayFocus();
        ensureInitialFocus("mine-overlay");
    }

    /** G3-10：「我的」覆盖页焦点收敛——顶部主按钮（登录/开通超级大会员）优先，
     *  隐藏/不可聚焦时回退覆盖页首个可聚焦可见控件（findFirstFocusable 口径）；
     *  两者皆败返回 false 由调用方 ensureInitialFocus 兜底。 */
    private void convergeMineOverlayFocus() {
        View top = mineLoginButton;
        if (top == null || !top.isShown() || !top.isFocusable()) {
            top = findFirstFocusable(minePageView);
        }
        if (top != null && requestFocusForPlace(top)) {
            tabScroll.post(this::syncTabRowVisibility);
        }
    }

    // ---------------------------------------------------------------- 搜索页

    private View buildSearchPage() {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        // content_root 是 FrameLayout，子 View 用 FrameLayout.LayoutParams
        container.setLayoutParams(new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LayoutInflater.from(this).inflate(R.layout.search_bar, container, true);
        keywordEdit = container.findViewById(R.id.keyword_edit);
        Button searchButton = container.findViewById(R.id.search_button);

        searchButton.setOnClickListener(v -> doSearch());
        keywordEdit.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEARCH
                        || actionId == EditorInfo.IME_ACTION_DONE
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                    doSearch();
                    return true;
                }
                return false;
            }
        });

        searchFeed = new FeedPage<>(this,
                (page, cb) -> BiliClient.search(lastKeyword, page,
                        new BiliClient.Callback<Models.SearchData>() {
                            @Override
                            public void onSuccess(Models.SearchData data) {
                                List<Models.VideoCard> cards = convertSearch(
                                        data == null ? null : data.result);
                                boolean hasNext = data != null
                                        && data.page < data.numPages;
                                cb.onResult(cards, hasNext);
                            }

                            @Override
                            public void onError(String reason) {
                                cb.onError(reason);
                            }
                        }),
                cb -> new VideoGridAdapter(card -> playVideo(card)),
                card -> playVideo(card));
        searchFeed.setEmptyText(getString(R.string.search_empty));
        LinearLayout.LayoutParams feedLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        feedLp.topMargin = dp(10);
        container.addView(searchFeed, feedLp);
        return container;
    }

    private void doSearch() {
        String kw = keywordEdit.getText() == null
                ? "" : keywordEdit.getText().toString().trim();
        if (TextUtils.isEmpty(kw)) {
            Toast.makeText(this, "请输入搜索关键词", Toast.LENGTH_SHORT).show();
            return;
        }
        lastKeyword = kw;
        if (searchFeed != null) {
            searchFeed.start();
        }
    }

    /** 搜索结果 → VideoCard（标题去 <em> 标签与 HTML 实体）。 */
    private List<Models.VideoCard> convertSearch(@Nullable List<Models.SearchResult> results) {
        List<Models.VideoCard> cards = new ArrayList<>();
        if (results == null) {
            return cards;
        }
        for (Models.SearchResult r : results) {
            if (r == null || !"video".equals(r.type) || TextUtils.isEmpty(r.bvid)) {
                continue;
            }
            Models.VideoCard c = new Models.VideoCard();
            c.bvid = r.bvid;
            c.cid = 0; // 搜索接口不带 cid，播放前走 view 接口
            c.pic = r.pic;
            c.title = TextUtils.isEmpty(r.title) ? ""
                    : Html.fromHtml(r.title).toString().trim();
            c.duration = parseClock(r.duration);
            c.owner = new Models.Owner();
            c.owner.name = r.author == null ? "未知UP主" : r.author;
            c.stat = new Models.Stat();
            c.stat.view = r.play;
            cards.add(c);
        }
        return cards;
    }

    /** "12:34" / "1:02:33" → 秒；解析失败返回 0。 */
    private static long parseClock(@Nullable String clock) {
        if (TextUtils.isEmpty(clock)) {
            return 0;
        }
        String[] parts = clock.split(":");
        long seconds = 0;
        for (String p : parts) {
            try {
                seconds = seconds * 60 + Long.parseLong(p.trim());
            } catch (NumberFormatException e) {
                return 0;
            }
        }
        return seconds;
    }

    // ---------------------------------------------------------------- 我的页

    /** GM-033：我的覆盖页 = 官方 VIP 中心 1:1 复刻（off_08_home2.xml）。
     *  VIP 卡（vip_name/vip_tip/login/我的资产/权益中心）+ 会员影视榜区（大卡位+title_big、
     *  右列/第二行小卡位+title1..6、底部标题、sub_content 排行行）。
     *  旧自研清晰度单选/登出按钮/版本号非官方页面结构，移除——清晰度在播放器设置面板设置，
     *  登出保留在首页用户卡（applyAccountTo home 分支）。 */
    private View buildMinePage() {
        View page = LayoutInflater.from(this).inflate(R.layout.page_account, null);
        mineScroll = page.findViewById(R.id.mine_scroll);
        // fix-home-focus-sweep：「我的」覆盖页容器同口径去焦——ScrollView 默认
        // focusable=true（isValidFocus 本就把 mineScroll 持焦判无效），去焦保持与
        // homeScroll/FeedPage 网格一致的「容器不持焦」语义；子视图获焦滚动不受影响。
        mineScroll.setFocusable(false);
        mineScroll.setFocusableInTouchMode(false);

        // VIP 卡控件（官方 id 原样保留，便于真机 XML dump 与官方对照断言）
        mineVipName = page.findViewById(R.id.vip_name);
        mineVipTip = page.findViewById(R.id.vip_tip);
        mineLoginButton = page.findViewById(R.id.login);
        mineLoginButton.setOnClickListener(v -> doLogin());
        mineAssetButton = page.findViewById(R.id.vip_header_coupon_bt);
        minePrivilegeButton = page.findViewById(R.id.vip_header_privilege_bt);
        // fix-acct-notice（A）：官方两钮为服务端 H5 跳转——privilege_button→
        // personalCard.vipJumpUrl、cl_my_asset→AssetInfo.jumpurl，均经
        // RouteHelper.handStrUrl（reviewer-8 核实）。本客户端无 TV access_key/权益
        // 接口、取不到真实数据 → OK 弹说明对话框（我的资产含 AuthSession 已有的
        // 当前账号/大会员到期），不造数据、不仿造官方 H5。焦点/可见性口径不变：
        // 保持可聚焦、仅登录态出现（applyAccountPage G5-09），未登录两钮 GONE。
        mineAssetButton.setOnClickListener(v -> showAcctNoticeDialog(v,
                getString(R.string.acct_coupon_bt), acctAssetNoticeMessage()));
        minePrivilegeButton.setOnClickListener(v -> showAcctNoticeDialog(v,
                getString(R.string.acct_privilege_bt),
                getString(R.string.acct_notice_privilege_msg)));
        // G5-02 修复：「直播广场」入口（官方个人中心 LiveJumpHelper → /livesquare）。
        View liveSquareEntry = page.findViewById(R.id.live_square_entry);
        if (liveSquareEntry != null) {
            liveSquareEntry.setOnClickListener(v ->
                    startActivity(new Intent(this, LiveSquareActivity.class)));
        }
        // fix-account-logout-entry：覆盖页「退出登录」入口（为可用性新增，非官方 1:1——
        // 官方登出在 AccountChooseDialog 当前账号卡「按OK 退出登录」+ LogoutDialog
        // 确认，取证见 page_account.xml btn_mine_logout 注释）。点击复用 doLogout()
        // （与首页用户卡 btn_logout 同一登出实现，无确认弹窗——同既有 btn_logout 口径）。
        mineLogoutButton = page.findViewById(R.id.btn_mine_logout);
        if (mineLogoutButton != null) {
            mineLogoutButton.setOnClickListener(v -> doLogout());
        }

        // fix-acct-notice 常用设置区块（官方 fragment_main_my_ex 行入口结构；为可用性
        // 新增，非官方 VIP 中心页元素）：关于我们 → AboutActivity；用户协议/隐私政策/
        // 未成年人保护 → LegalTextActivity（三篇自撰摘要，标题/正文经 Intent extra 传入）。
        // 行入口口径同 btn_mine_logout/live_square_entry（bg_acct_btn selector 焦点态）。
        View btnSettingAbout = page.findViewById(R.id.btn_setting_about);
        if (btnSettingAbout != null) {
            btnSettingAbout.setOnClickListener(v ->
                    startActivity(new Intent(this, AboutActivity.class)));
        }
        View btnSettingAgreement = page.findViewById(R.id.btn_setting_agreement);
        if (btnSettingAgreement != null) {
            btnSettingAgreement.setOnClickListener(v -> LegalTextActivity.open(this,
                    R.string.legal_agreement_title, R.string.legal_agreement_body));
        }
        View btnSettingPrivacy = page.findViewById(R.id.btn_setting_privacy);
        if (btnSettingPrivacy != null) {
            btnSettingPrivacy.setOnClickListener(v -> LegalTextActivity.open(this,
                    R.string.legal_privacy_title, R.string.legal_privacy_body));
        }
        View btnSettingMinor = page.findViewById(R.id.btn_setting_minor);
        if (btnSettingMinor != null) {
            btnSettingMinor.setOnClickListener(v -> LegalTextActivity.open(this,
                    R.string.legal_minor_title, R.string.legal_minor_body));
        }

        // 会员影视榜区：大卡位 + 6 小卡位（title_big/title1..6 + 封面），popular 数据填充
        acctSlots = new View[]{
                page.findViewById(R.id.image_big_layout),
                page.findViewById(R.id.image_layout1),
                page.findViewById(R.id.image_layout2),
                page.findViewById(R.id.image_layout3),
                page.findViewById(R.id.image_layout4),
                page.findViewById(R.id.image_layout5),
                page.findViewById(R.id.image_layout6)};
        acctTitles = new TextView[]{
                page.findViewById(R.id.title_big),
                page.findViewById(R.id.title1),
                page.findViewById(R.id.title2),
                page.findViewById(R.id.title3),
                page.findViewById(R.id.title4),
                page.findViewById(R.id.title5),
                page.findViewById(R.id.title6)};
        acctCovers = new ImageView[]{
                page.findViewById(R.id.iv_img_big),
                page.findViewById(R.id.img1),
                page.findViewById(R.id.img2),
                page.findViewById(R.id.img3),
                page.findViewById(R.id.img4),
                page.findViewById(R.id.img5),
                page.findViewById(R.id.img6)};

        // sub_content 排行行：复用首页 RankAdapter（官方 main_left6 sub_content 复刻：
        // 序号区 92 + 竖版封面 125 + 角标 37x21，卡 pitch 238）
        acctRankAdapter = new RankAdapter(this::playVideo);
        RecyclerView rankRow = page.findViewById(R.id.sub_content);
        // fix-home-focus-sweep P2-1：覆盖页排行行同口径去焦（容器不持焦）。
        rankRow.setFocusable(false);
        rankRow.setFocusableInTouchMode(false);
        rankRow.setLayoutManager(new LinearLayoutManager(
                this, LinearLayoutManager.HORIZONTAL, false));
        rankRow.setAdapter(acctRankAdapter);

        // DLNA 投屏开关行（为可用性新增，非官方 1:1——官方 TV 端无本地投屏开关，
        // 「必须可关」需求在此满足）：原 page 根（ScrollView）包进竖向 LinearLayout，
        // 开关行置其下（滚动区 weight=1 + 开关行 wrap）。可聚焦入口口径同
        // btn_mine_logout（bg_acct_btn selector 焦点态 + OK 切换）。
        LinearLayout mineWrapper = new LinearLayout(this);
        mineWrapper.setOrientation(LinearLayout.VERTICAL);
        mineWrapper.addView(mineScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        TextView dlnaToggle = new TextView(this);
        dlnaToggle.setFocusable(true);
        dlnaToggle.setClickable(true);
        dlnaToggle.setGravity(Gravity.CENTER_VERTICAL);
        dlnaToggle.setPadding(dp(16), dp(8), dp(16), dp(8));
        dlnaToggle.setBackgroundResource(R.drawable.bg_acct_btn);
        dlnaToggle.setTextColor(androidx.core.content.ContextCompat.getColor(
                this, R.color.acct_grey_70));
        dlnaToggle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, dp(14));
        dlnaToggle.setMaxLines(1);
        dlnaToggle.setEllipsize(TextUtils.TruncateAt.END);
        dlnaToggle.setText(dlnaToggleText(Prefs.getDlnaCastEnabled()));
        dlnaToggle.setOnClickListener(v -> toggleDlnaCast(v));
        mineWrapper.addView(dlnaToggle, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return mineWrapper;
    }

    /** 投屏开关行文案：「手机投屏：已开启/已关闭」。 */
    private String dlnaToggleText(boolean enabled) {
        return getString(R.string.mine_dlna_label) + "："
                + getString(enabled ? R.string.mine_dlna_on : R.string.mine_dlna_off);
    }

    /** 投屏开关切换：写偏好 + 同步服务启停 + 行文案/Toast 反馈。 */
    private void toggleDlnaCast(View row) {
        boolean next = !Prefs.getDlnaCastEnabled();
        Prefs.setDlnaCastEnabled(next);
        com.wintersold1er.bilitv.cast.DlnaCastService.syncWithPrefs(this);
        if (row instanceof TextView) {
            ((TextView) row).setText(dlnaToggleText(next));
        }
        Toast.makeText(this, dlnaToggleText(next), Toast.LENGTH_SHORT).show();
    }

    /** fix-acct-notice：「我的资产」对话框正文 = 接口说明 + 当前账号/大会员到期
     *  （AuthSession 已有 nav 缓存数据；uname 空回退「已登录」——同 applyAccountTo
     *  口径）。两钮仅登录态可见（applyAccountPage），此处无需再判登录态。 */
    private String acctAssetNoticeMessage() {
        String name = TextUtils.isEmpty(AuthSession.uname())
                ? getString(R.string.account_login_done) : AuthSession.uname();
        return getString(R.string.acct_notice_asset_msg) + "\n"
                + getString(R.string.acct_notice_account_fmt, name, AuthSession.vipLabel());
    }

    /**
     * fix-acct-notice（A）：「我的资产/权益中心」说明对话框（服务端 H5 入口未接入的
     * 如实告知，不造数据）。
     *
     * <p>窗口口径复用 {@link ExitConfirmDialog}：Dialog 是独立窗口、不经过
     * ScaledLayout → 透明全屏窗口 + dim 0.6 + 对面板按 UiScale 同公式
     * （min(W/1024, H/576)）缩放、pivot=面板自身中心（P3-4 结论：面板
     * layout_gravity=center 居中后绕自身中心缩放不移动视觉中心）。面板为退出
     * 弹窗同款 313dp 宽黑色圆角面板（dialog_exit_bg），单枚「确定」钮
     * 114x32dp（dialog_exit_btn_bg 焦点态，同退出弹窗钮固定尺寸）。</p>
     *
     * <p>D-pad：唯一可聚焦钮默认落焦，焦点无其它候选、几何搜索不会逃逸；
     * BACK 关闭 = Dialog 默认 cancelable 语义。关闭后焦点显式回来源钮
     * （同 restoreMineBubbleFocus 防御口径——不依赖框架恢复旧窗口焦点；
     * 来源钮 GONE/不可聚焦时跳过，由框架焦点搜索兜底）。</p>
     */
    private void showAcctNoticeDialog(final View sourceButton, String title, String message) {
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        // 根节点 + 面板：面板 313dp 宽（退出弹窗同宽），layout_gravity=center 居中。
        // root 显式 match_parent（setContentView 保留既有 params）——全屏根节点 +
        // 中心 pivot 缩放才不会裁切放大后的面板（同 dialog_exit_confirm 根口径）。
        FrameLayout root = new FrameLayout(this);
        root.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundResource(R.drawable.dialog_exit_bg);
        // 左右内边距 16dp（24px）、上下 21.33dp（32px，退出弹窗钮行上下 margin 同值）
        panel.setPadding(dp(16), dp(21.33f), dp(16), dp(21.33f));
        root.addView(panel, new FrameLayout.LayoutParams(dp(313),
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        // 标题：退出弹窗标题同值 14.22sp（21.33px）white_text，居中。
        TextView titleView = new TextView(this);
        titleView.setText(title);
        titleView.setTextColor(androidx.core.content.ContextCompat.getColor(this, R.color.white_text));
        titleView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 14.22f);
        titleView.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.gravity = Gravity.CENTER_HORIZONTAL;
        panel.addView(titleView, titleLp);

        // 正文说明：10.67sp（16px）white_text_70，行距 +4dp（多行说明含账号行）。
        TextView messageView = new TextView(this);
        messageView.setText(message);
        messageView.setTextColor(androidx.core.content.ContextCompat.getColor(this, R.color.white_text_70));
        messageView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 10.67f);
        messageView.setLineSpacing(dp(4), 1f);
        LinearLayout.LayoutParams msgLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        msgLp.topMargin = dp(13.33f);
        panel.addView(messageView, msgLp);

        // 单枚「确定」钮：114x32dp（退出弹窗钮同固定尺寸），OK 关闭。
        TextView confirm = new TextView(this);
        confirm.setText(R.string.acct_notice_confirm);
        confirm.setBackgroundResource(R.drawable.dialog_exit_btn_bg);
        confirm.setTextColor(androidx.core.content.ContextCompat.getColor(this, R.color.white_text));
        confirm.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 12.8f);
        confirm.setGravity(Gravity.CENTER);
        confirm.setFocusable(true);
        confirm.setFocusableInTouchMode(true);
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(dp(114), dp(32));
        btnLp.gravity = Gravity.CENTER_HORIZONTAL;
        btnLp.topMargin = dp(21.33f);
        confirm.setOnClickListener(v -> dialog.dismiss());
        panel.addView(confirm, btnLp);

        dialog.setContentView(root);
        dialog.setOnDismissListener(d -> {
            // 关闭后焦点显式回来源钮（防御；GONE/不可聚焦 → 跳过，框架几何搜索兜底）。
            // post 执行：dismiss 监听时窗口焦点尚未交还 Activity 窗口，
            // 立即 requestFocus 会被拒（5556 实测）；post 到下一帧窗口已复焦。
            if (sourceButton != null) {
                sourceButton.post(() -> {
                    if (sourceButton.isShown() && sourceButton.isFocusable()) {
                        sourceButton.requestFocus();
                    }
                });
            }
        });
        dialog.show();
        // 窗口属性必须在 show() 之后设置（同 ExitConfirmDialog onCreate 时机）：
        // 主题在 show 期间应用并重置窗口属性，show 前 setAttributes 会被冲掉 →
        // 浮动 wrap 窗口（实测 470x310、面板被缩到 0.45x）；show 后设置才生效为
        // 全屏窗口（5556 实测退出弹窗同口径 1280x648 → 缩放 1.125）。
        Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowManager.LayoutParams lp = win.getAttributes();
            // 窗口必须全屏：根节点 MatchParent + 中心 pivot 缩放才不会裁切放大后的面板
            lp.width = WindowManager.LayoutParams.MATCH_PARENT;
            lp.height = WindowManager.LayoutParams.MATCH_PARENT;
            lp.gravity = Gravity.CENTER;
            lp.dimAmount = 0.6f;
            win.setAttributes(lp);
            win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        // 面板缩放（同 ExitConfirmDialog：root.post 取 root 尺寸按 UiScale 公式，
        // pivot=面板自身中心——面板 layout_gravity=center 居中后绕自身中心缩放
        // 不移动视觉中心）。
        root.post(() -> {
            int w = root.getWidth();
            int h = root.getHeight();
            if (w > 0 && h > 0) {
                float scale = Math.min(w / (float) UiScale.DESIGN_W_PX,
                        h / (float) UiScale.DESIGN_H_PX);
                if (scale > 0) {
                    panel.setPivotX(panel.getWidth() / 2f);
                    panel.setPivotY(panel.getHeight() / 2f);
                    panel.setScaleX(scale);
                    panel.setScaleY(scale);
                }
            }
        });
        confirm.requestFocus();
    }

    @Override
    protected void onDestroy() {
        // DLNA 投屏：应用真正退出（isFinishing）即停接收服务（设备从局域网消失，
        // 与开关关闭同效）。后台被系统回收（非 finishing）不停——投屏连续性优先。
        if (isFinishing()) {
            stopService(new Intent(this,
                    com.wintersold1er.bilitv.cast.DlnaCastService.class));
        }
        super.onDestroy();
    }

    private void refreshMine() {
        refreshAccountAreas();
        clampQualityToVip();
        refreshNavIfLogin();
        loadAcctRankFeed();
    }

    // ---------------------------------------------------------------- 账号

    private void doLogin() {
        startActivityForResult(new Intent(this, LoginActivity.class), REQ_LOGIN);
    }

    private void doLogout() {
        AuthSession.clear();
        // fix-logout-tv-cred（reviewer-14 N4）：登出同时清 TV 扫码凭据——TvAuthStore
        // （bilitv_tv_auth：access_key/refresh_token/mid/expires_at）与 Web Cookie
        // （AuthSession 的 bilitv_auth）分文件存储，只清 AuthSession 会残留 TV 凭据。
        // fix-logout-tv-cred-2（reviewer-15）：onCreate 已同批 TvAuthStore.init（与
        // Prefs/AuthSession 并列）——sPrefs 为进程内静态，此前仅 LoginActivity/
        // PlayerActivity init，冷启动直达主页登出会因 sPrefs==null 令 clear() 空跑、
        // 磁盘凭据全留；init 后 clear() 必生效（sPrefs==null 守卫仅余防御冗余）。
        // 只 remove 四个凭据键、保留 tv_local_id（扫码会话标识，非凭据）——不误清
        // Prefs/历史等其它偏好。
        TvAuthStore.clear();
        clampQualityToVip();
        refreshAccountAreas();
        // 焦点原在登出按钮（首页用户卡），其变 GONE 后显式锚回登录入口，避免焦点跳走。
        // fix-home-focus-sweep：触摸感知落位——裸 requestFocus 在触摸模式窗口静默
        // 失败 → 登出后焦点悬空 NONE（同 P2-2 家族）。
        if (homeLoginButton != null && homeLoginButton.getVisibility() == View.VISIBLE) {
            requestFocusForPlace(homeLoginButton);
        }
        // fix-account-logout-entry：覆盖页登出（btn_mine_logout）同锚定口径——登出后
        // 登出钮 GONE（refreshAccountAreas 先行），焦点原在其上已失效；锚回登录钮
        // （两态按钮恒在，文案翻转为「登录」）。触摸感知落位同 homeLoginButton 分支
        // （裸 requestFocus 在触摸模式窗口静默失败 → 焦点悬空 NONE）。覆盖页未打开/
        // 未构建时 mineLoginButton 不可见/未挂载 → requestFocusForPlace 失败无副作用。
        if (mineLoginButton != null && mineLoginButton.getVisibility() == View.VISIBLE) {
            requestFocusForPlace(mineLoginButton);
        }
        Toast.makeText(this, "已退出登录", Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_LOGIN && resultCode == RESULT_OK) {
            refreshAccountAreas();
            clampQualityToVip();
            refreshNavIfLogin();
            // fix-booking-action-final 必改3：登录返回后刷新预约页——已登录时
            // tv_right_action 复刻钮隐藏 + 预约面板按新登录态重渲染。仅命中
            // 已构建的当前 tab FollowPage 实例；未构建时其构造器
            // updateBookingRightAction 直接读最新登录态，无需补刷。
            if (feedPages != null && selectedTab >= 0 && selectedTab < feedPages.length
                    && feedPages[selectedTab] instanceof FollowPage) {
                ((FollowPage) feedPages[selectedTab]).onLoginStateChanged();
            }
            // 页面控件无可见性变化，焦点自然保留在登录按钮（官方两态按钮恒在）
        }
    }

    /** 按登录态渲染所有账号区（首页用户卡 + 账号页 VIP 卡）。 */
    private void refreshAccountAreas() {
        applyAccountTo(homeLoginAvatar, homeLoginUname, homeLoginVip,
                homeLoginButton, homeLogoutButton);
        // fix-logout-focus 方案A：可见性翻转后立即同步登出钮显式焦点链
        // （登录态建立卡根→btn_logout 链；未登录态 btn_logout GONE 即清除，
        // 不留指向不可见视图的 nextFocus）。所有登录态变更入口（首绑/onResume/
        // 登录回跳/登出/nav 过期降级）均汇于此，链与可见性恒同帧一致。
        updateHomeLogoutFocusChain();
        applyAccountPage();
    }

    /** fix-logout-focus 方案A：首页用户卡「卡根 ↔ 登出钮」显式焦点链维护。
     *
     *  <p>根因（verify-round17 实证）：原子卡规则（findFirstFocusableCard）后
     *  card_root 为原子焦点单元，几何焦点搜索从任何方向都落卡根，btn_logout
     *  虽 focusable=true 但方向键不可达 → 遥控器无法登出。</p>
     *
     *  <p>链定义（随登录态两态切换，本方法为唯一维护点）：
     *  <ul>
     *    <li>登录态（btn_logout VISIBLE）：card_root.nextFocusDown → btn_logout
     *        （btn_logout id 全应用唯一，findViewById 解析无歧义）；UP 方向由
     *        handleDirectionKey 显式分支回卡根（R.id.card_root 被多卡片布局
     *        复用，不可作 setNextFocusUpId 解析键）；</li>
     *    <li>未登录态（btn_logout GONE）：清除卡根 nextFocusDown（View.NO_ID），
     *        DOWN 回退框架默认几何搜索——不产生「指向 GONE 视图」的悬空链，
     *        杜绝方向键卡死在不可见视图。</li>
     *  </ul>
     *
     *  <p>验收键程序列（登录态，首页）：冷启动焦点收敛卡根 → DOWN ×1 达
     *  btn_logout → OK ×1 登出（doLogout：清会话 + 焦点锚回 btn_login）；
     *  btn_logout 上 UP ×1 回卡根，无 stranded。未登录态 btn_logout GONE
     *  不持焦、无悬空链。</p> */
    private void updateHomeLogoutFocusChain() {
        if (homeLoginCardRoot == null || homeLogoutButton == null) {
            return; // 首页尚未构建（onCreate 早于 getOrCreatePage 的调用序）
        }
        boolean logoutReachable = homeLogoutButton.getVisibility() == View.VISIBLE
                && homeLogoutButton.isFocusable();
        if (logoutReachable) {
            homeLoginCardRoot.setNextFocusDownId(R.id.btn_logout);
        } else {
            // GONE/不可聚焦：清除显式链，回退默认几何搜索（无悬空 nextFocus）。
            homeLoginCardRoot.setNextFocusDownId(View.NO_ID);
        }
    }

    /** GM-033 + fix-auth G3-01：账号页 VIP 卡按登录态三态渲染。
     *  未登录（官方 home.png）：未登录 + 登录后可观看大会员清晰度 + 「登录」按钮；
     *  已登录非大会员（官方 off_08_home2）：昵称 + 尚未开通 + 「开通超级大会员」；
     *  已登录大会员：昵称 + vipLabel（到期日）+ 「开通超级大会员」。
     *  旧实现未登录态复用已登录非会员默认文案（昵称空 + 尚未开通 + 开通超级大会员），
     *  与官方不符——「尚未开通」仅属已登录非会员态。按钮点击恒走 doLogin()
     *  （官方「开通超级大会员」为购买 H5，TV 端无对应页面）。 */
    private void applyAccountPage() {
        if (mineVipName == null) {
            return; // 页面尚未构建
        }
        if (AuthSession.isLogin()) {
            String name = AuthSession.uname();
            mineVipName.setText(TextUtils.isEmpty(name)
                    ? getString(R.string.account_login_done) : name);
            mineVipTip.setText(AuthSession.isVip() ? AuthSession.vipLabel()
                    : getString(R.string.home_vip_inactive));
            mineLoginButton.setText(R.string.acct_login_open_vip);
        } else {
            mineVipName.setText(R.string.account_not_login);
            mineVipTip.setText(R.string.home_login_tip);
            mineLoginButton.setText(R.string.home_login_action);
        }
        // G5-09：「我的资产/权益中心」仅登录态出现（官方 home.png 未登录卡无此二钮，
        // off_08_home2.xml 登录非 VIP 态才有）——未登录态隐藏，避免残留。
        int assetVis = AuthSession.isLogin() ? View.VISIBLE : View.GONE;
        if (mineAssetButton != null) {
            mineAssetButton.setVisibility(assetVis);
        }
        if (minePrivilegeButton != null) {
            minePrivilegeButton.setVisibility(assetVis);
        }
        // fix-account-logout-entry：「退出登录」仅登录态出现（官方口径：仅当前账号卡
        // 有「按OK 退出登录」，未登录无登出语义）——与资产/权益同帧同判据 GONE/VISIBLE。
        // GONE 自动退出几何焦点搜索，未登录态无悬空焦点目标。
        if (mineLogoutButton != null) {
            mineLogoutButton.setVisibility(assetVis);
        }
    }

    private void applyAccountTo(@Nullable ImageView avatar, @Nullable TextView uname,
                                @Nullable TextView vip, @Nullable Button loginB,
                                @Nullable Button logoutB) {
        if (uname == null) {
            return; // 页面尚未构建
        }
        if (AuthSession.isLogin()) {
            String name = AuthSession.uname();
            uname.setText(TextUtils.isEmpty(name) ? getString(R.string.account_login_done) : name);
            vip.setText(AuthSession.isVip() ? AuthSession.vipLabel()
                    : getString(R.string.account_non_vip));
            if (loginB != null) {
                loginB.setVisibility(View.GONE);
            }
            if (logoutB != null) {
                logoutB.setVisibility(View.VISIBLE);
            }
            if (avatar != null) {
                String face = AuthSession.face();
                if (!TextUtils.isEmpty(face)) {
                    Glide.with(this).load(face).into((ImageView) avatar);
                }
            }
        } else {
            uname.setText(R.string.account_not_login);
            vip.setText(R.string.home_login_tip);
            if (loginB != null) {
                loginB.setVisibility(View.VISIBLE);
            }
            if (logoutB != null) {
                logoutB.setVisibility(View.GONE);
            }
            if (avatar != null) {
                avatar.setImageDrawable(null);
            }
        }
    }

    /** 已登录时异步刷新 nav（大会员状态可能变化）。 */
    private void refreshNavIfLogin() {
        if (!AuthSession.isLogin() || navRefreshing) {
            return;
        }
        navRefreshing = true;
        BiliClient.fetchNav(new BiliClient.Callback<Models.NavData>() {
            @Override
            public void onSuccess(Models.NavData data) {
                navRefreshing = false;
                if (data != null && data.isLogin) {
                    AuthSession.saveNavInfo(data.uname, data.face, data.vipStatus,
                            data.vipType, data.vipDueDate);
                    refreshAccountAreas();
                    clampQualityToVip();
                } else {
                    // nav 正常返回但 isLogin=false：SESSDATA 已过期，降级为未登录
                    AuthSession.clear();
                    refreshAccountAreas();
                    clampQualityToVip();
                    Toast.makeText(MainActivity.this, "登录状态已过期，请重新登录",
                            Toast.LENGTH_SHORT).show();
                }
            }

            @Override
            public void onError(String reason) {
                navRefreshing = false;
                // 网络错误不改变登录态，静默
            }
        });
    }

    // ---------------------------------------------------------------- 清晰度 / 账号页榜单

    /** 非大会员把清晰度钳回可用范围（账号态变化时调用；清晰度在播放器设置面板设置）。 */
    private void clampQualityToVip() {
        if (!AuthSession.isVip() && Prefs.getQuality() >= Prefs.QN_VIP_MIN) {
            Prefs.setQuality(Prefs.QN_720);
        }
    }

    /** GM-033：账号页「会员影视榜」数据（popular，经 HomeFetchGate ≥2s 节流）。
     *  成功后缓存复用；失败不缓存，下次进页重试（不阻塞页面主体）。 */
    private void loadAcctRankFeed() {
        if (acctRankCards != null) {
            applyAcctRankFeed();
            return;
        }
        HomeFetchGate.run(() -> BiliClient.fetchPopular(1, new BiliClient.Callback<Models.PopularData>() {
            @Override
            public void onSuccess(Models.PopularData data) {
                if (data != null && data.list != null && !data.list.isEmpty()) {
                    acctRankCards = data.list;
                }
                applyAcctRankFeed();
            }

            @Override
            public void onError(String reason) {
                // 榜单失败静默：槽位保持可聚焦（焦点描边可见），下次进页重试
            }
        }));
    }

    /** 把 popular 数据落到榜单行 + 大卡位/6 小卡位（title_big=第 1 条，title1..6=第 2..7 条）。 */
    private void applyAcctRankFeed() {
        if (acctRankAdapter == null || acctRankCards == null) {
            return;
        }
        acctRankAdapter.setItems(acctRankCards);
        fillAcctSlots(acctRankCards);
    }

    /** 填充 7 个卡位：标题（官方实测 title_big 与 title1..6 为不同条目）+ 封面 + 点击播放。
     *  条目不足或失败时槽位无标题/封面无图，仍可聚焦（官方焦点描边），点击无动作。 */
    private void fillAcctSlots(@Nullable List<Models.VideoCard> list) {
        if (acctSlots == null || list == null) {
            return;
        }
        for (int i = 0; i < acctSlots.length; i++) {
            View slot = acctSlots[i];
            TextView title = acctTitles[i];
            ImageView cover = acctCovers[i];
            if (slot == null || title == null || cover == null || i >= list.size()) {
                continue;
            }
            final Models.VideoCard card = list.get(i);
            if (card == null) {
                continue;
            }
            title.setText(card.title);
            // 封面统一入口（P3-2 同口径）：normalizeCoverUrl 归一 + loadCover（透明
            // 占位露卡位 bg_acct_slot 底 + 圆角 + 失败 1.2s 重试）。
            int radius = cover.getResources().getDimensionPixelSize(R.dimen.cover_radius);
            PgcAdapter.loadCover(cover, cover,
                    PgcAdapter.normalizeCoverUrl(card.pic), radius);
            final View slotFinal = slot;
            slotFinal.setOnClickListener(v -> playVideo(card));
        }
    }

    // ---------------------------------------------------------------- 播放入口

    private void playVideo(@Nullable Models.VideoCard card) {
        if (card == null || TextUtils.isEmpty(card.bvid)) {
            Toast.makeText(this, "视频信息不完整，无法播放", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra(PlayerActivity.EXTRA_BVID, card.bvid);
        intent.putExtra(PlayerActivity.EXTRA_TITLE, card.title);
        startActivity(intent);
    }

    /**
     * GM-025：精选页历史块——观看历史续播（官方历史卡 CENTER 行为）。
     * bvid/aid(oid)/cid 取 history 子对象（API.md §3：bvid 不在顶层）；
     * progress=已看秒数经 EXTRA_PLAY_PROGRESS_SEC 传递（续播集成预留契约）。
     */
    private void playHistoryItem(@Nullable Models.HistoryItem item) {
        if (item == null || item.history == null || TextUtils.isEmpty(item.history.bvid)) {
            Toast.makeText(this, "视频信息不完整，无法播放", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra(PlayerActivity.EXTRA_BVID, item.history.bvid);
        intent.putExtra(PlayerActivity.EXTRA_TITLE, item.title);
        intent.putExtra(PlayerActivity.EXTRA_AID, item.history.oid);
        intent.putExtra(PlayerActivity.EXTRA_CID, item.history.cid);
        intent.putExtra(EXTRA_PLAY_PROGRESS_SEC, item.progress);
        startActivity(intent);
    }

    private void playPgc(@Nullable Season season) {
        if (season == null) {
            Toast.makeText(this, "节目信息不完整，无法播放", Toast.LENGTH_SHORT).show();
            return;
        }
        long epId = season.first_ep == null ? 0 : season.first_ep.ep_id;
        if (epId <= 0) {
            Toast.makeText(this, "该节目暂无可播放剧集", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra(PlayerActivity.EXTRA_EP_ID, epId);
        // GM-059：PGC 季编号透传（Season.season_id，long）→ PlayerActivity
        // fetchPgcSeasonDetail 异步拉剧集列表填充选集面板；缺失=面板空态。
        intent.putExtra(PlayerActivity.EXTRA_SEASON_ID, season.season_id);
        intent.putExtra(PlayerActivity.EXTRA_TITLE, season.title);
        startActivity(intent);
    }

    /** 直播入口：契约 EXTRA_LIVE_ROOM_ID（dev-player 在 PlayerActivity 实现直播分支）。 */
    private void playLive(@Nullable LiveRoom room) {
        if (room == null || room.roomid <= 0) {
            Toast.makeText(this, "房间信息不完整，无法播放", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra(EXTRA_LIVE_ROOM_ID, room.roomid);
        intent.putExtra(PlayerActivity.EXTRA_TITLE, room.title);
        startActivity(intent);
    }

    // ---------------------------------------------------------------- 沉浸式

    // 用 Activity resources（densityDpi 已固定 240 设计基准）做 dp→px，
    // 不能用 Resources.getSystem()（电视真实 density 会与设计基准不一致）。
    private int dp(float value) {
        return Math.round(android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_DIP, value,
                getResources().getDisplayMetrics()));
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            enterImmersive();
            // fix-focus P1：触发点① 窗口获得焦点（ViewRootImpl 只在窗口焦点后分配
            // 焦点）。焦点缺失/无效即补放（幂等），不再是一次性请求——冷启动竞态
            // 失败后由本处/数据/布局触发点重试，杜绝 focused NONE。
            ensureInitialFocus("window-focus");
        }
    }

    private void enterImmersive() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }
}
