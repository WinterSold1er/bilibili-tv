package com.wintersold1er.bilitv;

import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * P0⑧ 历史/收藏两级导航基类（GM-034/035，HistoryActivity/FavActivity 共用）。
 *
 * <p>官方结构（off_histfav.xml）：左 rail1「历史记录/我的收藏」+ 历史态左 rail2 子 tab
 * 「全部/连载/影视/视频/课堂」（收藏态官方 rail2 为收藏夹列表）+ 右侧内容区（历史=横向卡片流；收藏=夹列表→夹内网格）
 * + 未登录右侧浮层三段式（标题/副标题/立即登录）。本基类在原位切换两模式
 * （对应官方 vp_right_page 双 ViewPager 页），子 tab 切换不重建页面。
 *
 * <p>数据：历史走 {@link BiliClient#fetchHistory}（gatedGet ≥2s 门控，cursor 分页，
 * 5 分钟首屏缓存）；收藏走 {@link BiliClient#fetchFavFolders}/{@link BiliClient#fetchFavList}。
 *
 * <p>官方对齐（ibili-spec decoded 一手证据）：
 * <ul>
 *   <li>官方 off_histfav 无搜索入口：lib_activity_tab_layout（0x7f0c01d5）仅有标题
 *       tv_page_title / rv_left_tab / vp_right_page / fake_view，历史/收藏子布局
 *       （0x7f0c02b8/02ba/02bb）与登录提示（0x7f0c0365）亦无搜索气泡或药丸；</li>
 *   <li>官方历史子 tab 由 {@code GET /x/tv/history/businesses} 返回的 Business
 *       （name/business）动态生成；选中 tab 建独立 HistoryFeedFragment 并把 business
 *       传给 PlayerHistoryStorage.readFirstAsync，由服务端按 business 过滤。
 *       Business 常量：HISTORY_ALL="" / HISTORY_SERIES="series" / HISTORY_PGC="pgc" /
     *       HISTORY_UGC="archive"；课堂对应 PlayHistory 的 cheese（cardType 10）。本应用
     *       BiliClient 仅暴露 {@code /x/web-interface/history/cursor?type=archive}（首屏无
     *       business 参数），故在已拉取列表上按同一 business 码做客户端等价筛选；
     *       播放分流对连载系（series/pgc/bangumi，统一由
     *       {@link HistCardAdapter#isSerialBusiness} 判定）走 PGC/剧集路径；</li>
 *   <li>官方收藏态左 rail2 是收藏夹/系统夹列表（FavoriteFragment 把 FolderInfo 列表
 *       直接设为 TabData），不是内容分类筛选。本应用收藏仍走内容区夹列表→夹内网格，
 *       故收藏态隐藏历史分类子 tab，不保留无功能的伪装筛选；</li>
 *   <li>官方空态：历史/收藏夹列表空 = PageStateFragment.showNothing 默认
 *       "什么都还没有呢 (￣▽￣)"；夹内网格空 = nothing_show "什么都没有呢~"。
 *       共享 strings.xml 不在本轮写范围，暂以官方原文常量落地（后续建议入资源）。</li>
 * </ul>
 */
public abstract class HistFavBase extends ScaledActivityBase {

    protected static final int REQ_LOGIN = 0x1005;
    public static final String EXTRA_MODE = "extra_mode";
    public static final int MODE_HISTORY = 0;
    public static final int MODE_FAV = 1;
    protected static final long CACHE_TTL_MS = 5 * 60 * 1000L;
    private static final String TAG = "BiliTV.HistFav";

    /** 收藏条目分流动作码（纯数据，JVM 单测可断言）。 */
    static final int FAV_ACTION_VOD = 0;     // 原 VOD 路径（bvid/title）
    static final int FAV_ACTION_TOAST = 2;   // 不可播 → toast（禁止静默 return）

    /** 历史子 tab 下标（官方 off_histfav 顺序：全部/连载/影视/视频/课堂）。 */
    static final int HISTORY_TAB_ALL = 0;
    static final int HISTORY_TAB_SERIES = 1;
    static final int HISTORY_TAB_PGC = 2;
    static final int HISTORY_TAB_ARCHIVE = 3;
    static final int HISTORY_TAB_CHEESE = 4;

    /** 官方历史 Business 码（decoded Business.HISTORY_* + PlayHistory cheese）。 */
    static final String BUSINESS_SERIES = "series";
    static final String BUSINESS_PGC = "pgc";
    static final String BUSINESS_ARCHIVE = "archive";
    static final String BUSINESS_CHEESE = "cheese";

    /** 官方空态原文（PageStateFragment.showNothing 默认 / nothing_show）。 */
    static final String EMPTY_DEFAULT_OFFICIAL = "什么都还没有呢 (￣▽￣)";
    static final String EMPTY_FAV_MEDIA_OFFICIAL = "什么都没有呢~";

    // ---------------------------------------------------------------- 视图引用

    private TextView[] railTabs;   // [0]历史记录 [1]我的收藏
    private TextView[] subTabs;    // 全部/连载/影视/视频/课堂
    private ViewGroup subRail;     // 左 rail2 容器（收藏态无官方分类子 tab → 隐藏）
    private RecyclerView rvCards;  // 历史横向卡片流（官方 rv_cards）
    private FrameLayout favHost;   // 收藏内容宿主
    private View loginOverlay;
    private TextView loginNow;
    private TextView stateText;    // GM-032 同层极简空/错误文案

    private RecyclerView folderRv; // 收藏一级：夹列表
    private FavFolderAdapter folderAdapter;
    private RecyclerView mediaRv;  // 收藏二级：夹内网格
    private FavMediaAdapter mediaAdapter;

    // ---------------------------------------------------------------- 状态

    private int mode;
    private int subIndex;          // 0全部 1连载 2影视 3视频 4课堂
    private boolean lastLoginState;

    private final List<Models.HistoryItem> allHistory = new ArrayList<>();
    private HistCardAdapter histAdapter;
    private Models.HistoryCursor historyCursor;
    private boolean historyLoading;
    private long historyCachedAt;
    private boolean historyCacheValid;
    /** 历史分页跨页去重键集合（bvid / epid / oid）。 */
    private final Set<String> historySeenKeys = new HashSet<>();

    private long cachedMid;
    private long favCachedAt;
    private boolean favFoldersLoaded;
    private boolean favLoading;
    private boolean inMediaLevel;
    private long currentFolderId;
    private final List<Models.FavMedia> mediaItems = new ArrayList<>();
    private int mediaPage;
    private boolean mediaLoading;
    /** 收藏夹内加载代际：openFolder/closeFolder/switchMode 与每次 loadMediaPage 递增；
     *  回调捕获发出时的代际与 folderId，过期（seq/folderId 不一致）一律丢弃——
     *  防夹 A 在途回调污染已切换的夹 B 列表/页码/去重集（reviewer-r5a2 #1）。 */
    private int mediaLoadSeq;
    private boolean mediaHasMore;
    /** 收藏夹内分页跨页去重键集合（bvid / 标题+收藏时间）。 */
    private final Set<String> mediaSeenKeys = new HashSet<>();

    /** 入口模式：HistoryActivity→MODE_HISTORY，FavActivity→MODE_FAV；intent extra 可覆盖。 */
    protected abstract int initialMode();

    // ---------------------------------------------------------------- 生命周期

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 直接启动（不经 MainActivity）时 Prefs 未初始化 → 数据加载路径抛 IllegalStateException（MainActivity:145 同款）
        Prefs.init(this);
        setContentViewScaled(R.layout.activity_histfav);

        bindRails();
        bindContent();
        bindOverlay();
        buildFavHost();

        int extraMode = getIntent() == null ? -1 : getIntent().getIntExtra(EXTRA_MODE, -1);
        mode = extraMode >= 0 ? extraMode : initialMode();
        lastLoginState = AuthSession.isLogin();

        rvCards.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (mode != MODE_HISTORY) {
                    return;
                }
                RecyclerView.LayoutManager lm = rv.getLayoutManager();
                if (lm instanceof LinearLayoutManager
                        && histAdapter != null
                        && !historyLoading
                        && historyCursor != null) {
                    LinearLayoutManager llm = (LinearLayoutManager) lm;
                    if (llm.findLastVisibleItemPosition() >= histAdapter.getItemCount() - 2) {
                        loadHistoryPage();
                    }
                }
            }
        });

        applyMode(true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean logged = AuthSession.isLogin();
        if (logged != lastLoginState) {
            lastLoginState = logged;
            applyMode(true);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable android.content.Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_LOGIN) {
            lastLoginState = AuthSession.isLogin();
            applyMode(true);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            enterImmersive();
            // MainActivity.tryInitialFocus 同款时序：窗口获焦后补一次入场焦点
            // （onCreate 内 post 的 requestFocus 早于首次布局会被扣住）。
            ensureEntryFocus();
        }
    }

    /** 入场焦点兜底：未登录→立即登录按钮；已登录→rail1 当前 tab（官方同款）。 */
    private void ensureEntryFocus() {
        if (getCurrentFocus() != null) {
            return;
        }
        if (!AuthSession.isLogin()) {
            loginNow.post(() -> loginNow.requestFocus());
        } else {
            focusActiveRailTab();
        }
    }

    /** 与 MainActivity.enterImmersive 同款：隐藏系统栏 → 窗口 1280x720 →
     *  ScaledLayout scale=1.0（5557 Android 13 app 区 1280x648 不再 letterbox）。 */
    private void enterImmersive() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && mode == MODE_FAV && inMediaLevel) {
            closeFolder();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    // ---------------------------------------------------------------- 视图绑定

    private void bindRails() {
        ViewGroup root = findViewById(R.id.histfav_root);
        List<View> rails = collectById(root, R.id.rv_left_tab);
        if (rails.size() < 2) {
            throw new IllegalStateException("activity_histfav 需要两个 rv_left_tab rail");
        }
        railTabs = textViewsOf(rails.get(0));
        subRail = (ViewGroup) rails.get(1);
        subTabs = textViewsOf(subRail);
        for (int i = 0; i < railTabs.length; i++) {
            final int idx = i;
            railTabs[i].setOnClickListener(v -> switchMode(idx == 0 ? MODE_HISTORY : MODE_FAV));
        }
        for (int i = 0; i < subTabs.length; i++) {
            final int idx = i;
            subTabs[i].setOnClickListener(v -> selectSub(idx));
        }
    }

    private void bindContent() {
        rvCards = findViewById(R.id.rv_cards);
        rvCards.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        histAdapter = new HistCardAdapter(this::playHistory);
        makeItemsTouchFocusable(rvCards);
        rvCards.setAdapter(histAdapter);
        favHost = findViewById(R.id.fav_content_host);
        stateText = findViewById(R.id.histfav_state_text);
    }

    private void bindOverlay() {
        loginOverlay = findViewById(R.id.login_overlay);
        loginNow = findViewById(R.id.tv_history_fav_login_now);
        loginNow.setOnClickListener(v ->
                startActivityForResult(new Intent(this, LoginActivity.class), REQ_LOGIN));
    }

    /** 收藏宿主：一级夹列表 + 二级夹内网格（初始隐藏二级）。 */
    private void buildFavHost() {
        folderAdapter = new FavFolderAdapter(folder -> openFolder(folder));
        folderRv = new RecyclerView(this);
        // fix-root-dead-focus（与 fix-chat-list-focus 同口径）：RecyclerView 1.3.2
        // 构造器把 XML focusable="false" 翻回 true（javap 字节码实证，#650），代码
        // new 出的容器运行时 focusable=true 无去焦 → 登录态可达时的 latent 死焦点
        // （probe-container-focus REPORT 判定表 #2：未登录 login_overlay 接管不可达）。
        // 创建处去焦：夹列表焦点语义 = 子项持焦（keepGridFocus/keepGridFocusRestore
        // 的 rv.hasFocus() 判定覆盖子项持焦，容器去焦不影响该早退语义；数据回灌
        // 焦点被清时 first.requestFocus() 落子项路径不变）。
        folderRv.setFocusable(false);
        folderRv.setFocusableInTouchMode(false);
        folderRv.setLayoutManager(new LinearLayoutManager(this));
        folderRv.setClipToPadding(false);
        folderRv.setPadding(0, dp(8), 0, dp(8));
        folderRv.setAdapter(folderAdapter);

        mediaAdapter = new FavMediaAdapter(this::playFav);
        mediaRv = new RecyclerView(this);
        // fix-root-dead-focus：同 folderRv 口径——代码 new 容器去焦（子项持焦语义不变）。
        mediaRv.setFocusable(false);
        mediaRv.setFocusableInTouchMode(false);
        // fix-histfav-canvas：vp_right_page 以画布右缘截断后夹内网格可用宽 632px（=1024-392）。
        // 官方 4 列 × video_card_w 181px = 724px > 632px：GridLayoutManager 均分槽仅 158px，
        // 固定宽 item（@dimen/video_card_w，与主页共享不可改）槽内左对齐会相邻重叠 23px；
        // 缩卡保 4 列需程序化改 item 尺寸且破坏 16:9 封面（cover_h 固定 64dp），故列数 4→3、
        // 卡保持 1:1（3×181=543≤632，槽 210.67px、卡间/尾隙均 29.67px；SearchActivity
        // 「官方列宽以画布截断、放得下则保持」同口径）。分页阈值 count-4（>3 列）不受影响。
        mediaRv.setLayoutManager(new GridLayoutManager(this, 3));
        mediaRv.setClipToPadding(false);
        mediaRv.setPadding(0, dp(8), 0, dp(8));
        mediaRv.setAdapter(mediaAdapter);
        mediaRv.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                GridLayoutManager glm = (GridLayoutManager) rv.getLayoutManager();
                if (glm != null && !mediaLoading && mediaHasMore
                        && glm.findLastVisibleItemPosition() >= mediaAdapter.getItemCount() - 4) {
                    loadMediaPage(mediaPage + 1);
                }
            }
        });

        favHost.addView(folderRv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        favHost.addView(mediaRv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        mediaRv.setVisibility(View.GONE);
        makeItemsTouchFocusable(folderRv);
        makeItemsTouchFocusable(mediaRv);
    }

    // ---------------------------------------------------------------- 模式/子 tab

    private void switchMode(int newMode) {
        if (newMode == mode) {
            return;
        }
        mode = newMode;
        inMediaLevel = false;
        // 离开夹内层：作废在途夹内请求并复位 loading，避免旧回调污染新模式/新夹。
        mediaLoadSeq++;
        mediaLoading = false;
        mediaRv.setVisibility(View.GONE);
        folderRv.setVisibility(View.VISIBLE);
        applyMode(true);
    }

    private void selectSub(int idx) {
        if (mode != MODE_HISTORY || idx == subIndex) {
            return;
        }
        subIndex = idx;
        updateTabStates();
        if (mode == MODE_HISTORY) {
            if (AuthSession.isLogin()) {
                renderHistory(); // 按官方 business 码重过滤
            } else {
                // H-1：未登录子 tab 同样按官方 business 码过滤本地历史。
                renderLocalHistory();
            }
        }
    }

    private void updateTabStates() {
        boolean historyMode = mode == MODE_HISTORY;
        for (int i = 0; i < railTabs.length; i++) {
            railTabs[i].setSelected(i == (historyMode ? 0 : 1));
        }
        for (int i = 0; i < subTabs.length; i++) {
            subTabs[i].setSelected(historyMode && i == subIndex);
        }
    }

    private void applyMode(boolean focusContent) {
        // 官方收藏态 rail2 是收藏夹列表而非分类筛选；本应用收藏走内容区夹列表→夹内网格，
        // 因此收藏态隐藏历史分类子 tab，避免保留无功能的伪装筛选。
        if (subRail != null) {
            subRail.setVisibility(mode == MODE_HISTORY ? View.VISIBLE : View.GONE);
        }
        updateTabStates();
        boolean logged = AuthSession.isLogin();
        if (!logged) {
            loginOverlay.setVisibility(View.VISIBLE);
            if (mode == MODE_HISTORY) {
                // H-1（fix-live-follow-hist）：官方 off_histfav.xml 未登录态 =
                // 登录覆盖层 + 本地历史卡并存（卡片上带、覆盖层下缘三段式，
                // 二者不重叠）——解除原「未登录完全屏蔽历史」：未登录时下方
                // 网格展示本地观看历史（LocalHistoryStore）；本地无记录时
                // 保持空列表（覆盖层即空态视觉，不叠状态文案避免与覆盖层
                // 重叠）。收藏需登录，维持屏蔽。
                rvCards.setVisibility(View.VISIBLE);
                renderLocalHistory();
            } else {
                rvCards.setVisibility(View.GONE);
            }
            favHost.setVisibility(View.GONE);
            hideState();
            if (focusContent) {
                loginOverlay.post(() -> loginNow.requestFocus());
            }
            return;
        }
        loginOverlay.setVisibility(View.GONE);
        if (mode == MODE_HISTORY) {
            rvCards.setVisibility(View.VISIBLE);
            favHost.setVisibility(View.GONE);
            loadHistory(false);
            // 官方 off_histfav.xml 入场焦点 = rail1 当前 tab（[0,95][196,138]），
            // 不自动落焦卡片；卡片靠 DOWN/RIGHT 空间导航进入。
            if (focusContent) {
                focusActiveRailTab();
            }
        } else {
            rvCards.setVisibility(View.GONE);
            favHost.setVisibility(View.VISIBLE);
            if (inMediaLevel) {
                folderRv.setVisibility(View.GONE);
                mediaRv.setVisibility(View.VISIBLE);
                keepGridFocusRestore(mediaRv);
            } else {
                folderRv.setVisibility(View.VISIBLE);
                mediaRv.setVisibility(View.GONE);
                loadFolders(false);
                if (focusContent) {
                    focusActiveRailTab();
                } else {
                    keepGridFocus(folderRv);
                }
            }
        }
    }

    /** 入场焦点落 rail1 当前模式 tab（官方 off_histfav 状态同款）。 */
    private void focusActiveRailTab() {
        final int idx = mode == MODE_HISTORY ? 0 : 1;
        if (railTabs != null && idx >= 0 && idx < railTabs.length) {
            railTabs[idx].post(() -> tryFocusRailTab(idx, 0));
        }
    }

    private void tryFocusRailTab(int idx, int attempt) {
        boolean ok = railTabs[idx].requestFocus();
        if (!ok && attempt < 5) {
            railTabs[idx].postDelayed(() -> tryFocusRailTab(idx, attempt + 1), 300);
        }
    }

    /** 5557 等触摸模式窗口：item root 仅 focusable 时 requestFocus 返回 false
     *  （isInTouchMode 语义），attach 时补 focusableInTouchMode。 */
    private static void makeItemsTouchFocusable(final RecyclerView rv) {
        rv.addOnChildAttachStateChangeListener(new RecyclerView.OnChildAttachStateChangeListener() {
            @Override
            public void onChildViewAttachedToWindow(View view) {
                view.setFocusableInTouchMode(true);
            }

            @Override
            public void onChildViewDetachedFromWindow(View view) {
            }
        });
    }

    // ---------------------------------------------------------------- 历史数据

    private void loadHistory(boolean force) {
        if (historyLoading) {
            return;
        }
        if (!force && historyCacheValid
                && System.currentTimeMillis() - historyCachedAt < CACHE_TTL_MS
                && !allHistory.isEmpty()) {
            renderHistory();
            return;
        }
        historyCursor = null; // 首屏重置 cursor
        fetchHistoryPage(true);
    }

    private void loadHistoryPage() {
        fetchHistoryPage(false);
    }

    private void fetchHistoryPage(final boolean firstPage) {
        if (historyLoading || !AuthSession.isLogin()) {
            return;
        }
        historyLoading = true;
        hideState();
        BiliClient.fetchHistory(historyCursor, new BiliClient.Callback<Models.HistoryData>() {
            @Override
            public void onSuccess(Models.HistoryData data) {
                historyLoading = false;
                List<Models.HistoryItem> list = data == null || data.list == null
                        ? new ArrayList<Models.HistoryItem>() : data.list;
                if (firstPage) {
                    allHistory.clear();
                    historySeenKeys.clear();
                    historyCachedAt = System.currentTimeMillis();
                    historyCacheValid = true;
                }
                List<Models.HistoryItem> fresh = filterUniqueHistory(list, historySeenKeys);
                allHistory.addAll(fresh);
                historyCursor = data == null ? null : data.cursor;
                if (firstPage) {
                    renderHistory();
                } else {
                    appendHistory(fresh);
                }
            }

            @Override
            public void onError(String reason) {
                historyLoading = false;
                if (isAuthError(reason)) {
                    lastLoginState = false;
                    applyMode(false);
                } else {
                    showState(friendlyApiError(reason));
                }
            }
        });
    }

    private void renderHistory() {
        List<Models.HistoryItem> filtered = new ArrayList<>();
        for (Models.HistoryItem item : allHistory) {
            if (item == null) {
                continue;
            }
            if (matchSub(item)) {
                filtered.add(item);
            }
        }
        histAdapter.setItems(filtered);
        hideState();
        if (filtered.isEmpty() && !historyLoading) {
            showState(EMPTY_DEFAULT_OFFICIAL);
        }
    }

    /**
     * 历史翻页追加（notifyItemRangeInserted）：仅把命中当前子 tab 的新条目插入尾部，
     * 保持已有卡片焦点/滚动位置；列表仍为空时显示官方空态。
     */
    private void appendHistory(List<Models.HistoryItem> fresh) {
        List<Models.HistoryItem> matching = new ArrayList<>();
        if (fresh != null) {
            for (Models.HistoryItem item : fresh) {
                if (item != null && matchSub(item)) {
                    matching.add(item);
                }
            }
        }
        if (!matching.isEmpty()) {
            histAdapter.addItems(matching);
            hideState();
        } else if (histAdapter.getItemCount() == 0) {
            showState(EMPTY_DEFAULT_OFFICIAL);
        }
    }

    /** 历史条目跨页去重（纯逻辑，JVM 单测可断言）：bvid → epid+kid → oid；无键保留。 */
    static List<Models.HistoryItem> filterUniqueHistory(@Nullable List<Models.HistoryItem> items,
                                                        Set<String> seen) {
        List<Models.HistoryItem> out = new ArrayList<>();
        if (items == null) {
            return out;
        }
        for (Models.HistoryItem item : items) {
            if (item == null) {
                continue;
            }
            String key = null;
            if (item.history != null) {
                if (isNotEmpty(item.history.bvid)) {
                    key = "bvid:" + item.history.bvid;
                } else if (item.history.epid > 0) {
                    key = "ep:" + item.history.epid + ":" + item.kid;
                } else if (item.history.oid > 0) {
                    key = "oid:" + item.history.oid;
                }
            }
            if (key == null || seen.add(key)) {
                out.add(item);
            }
        }
        return out;
    }

    /**
     * H-1（fix-live-follow-hist）：未登录态本地观看历史（LocalHistoryStore）→
     * 子 tab 过滤后渲染。官方 off_histfav.xml 未登录 = 登录覆盖层 + 本地历史卡
     * 并存；本地无记录时保持空列表——覆盖层即空态视觉，不叠状态文案
     * （stateText 居中会与覆盖层三段式重叠）。卡片激活走既有 playHistory
     * （本地条目携带 bvid/cid/oid/title，契约与远端历史一致）。
     */
    private void renderLocalHistory() {
        List<Models.HistoryItem> filtered = new ArrayList<>();
        for (Models.HistoryItem item : LocalHistoryStore.list(this)) {
            if (item == null) {
                continue;
            }
            if (matchSub(item)) {
                filtered.add(item);
            }
        }
        histAdapter.setItems(filtered);
        hideState();
    }

    /** 子 tab 过滤（官方历史 business 码精确映射；见 {@link #matchesHistoryTab}）。 */
    private boolean matchSub(Models.HistoryItem item) {
        return matchesHistoryTab(item, subIndex);
    }

    /**
     * 历史子 tab business 匹配（纯逻辑，JVM 单测可断言）。
     *
     * <p>官方 HistorySubPagerAdapter/HistoryFeedViewModel 将每个 tab 对应的
     * Business.business 传给 PlayerHistoryStorage.readFirstAsync（服务端按该 business
     * 过滤）；本应用受 BiliClient 接口限制，在已拉取列表上使用同一 business 码做等价
     * 筛选。精确映射：全部=全部、连载=series、影视=pgc、视频=archive、课堂=cheese；
     * 不做跨业务猜测（未知 business 仅出现在「全部」）。
     */
    static boolean matchesHistoryTab(@Nullable Models.HistoryItem item, int tabIndex) {
        if (tabIndex == HISTORY_TAB_ALL) {
            return item != null;
        }
        if (item == null || item.history == null) {
            return false;
        }
        String business = item.history.business;
        if (!isNotEmpty(business)) {
            return false;
        }
        switch (tabIndex) {
            case HISTORY_TAB_SERIES:
                return BUSINESS_SERIES.equals(business);
            case HISTORY_TAB_PGC:
                return BUSINESS_PGC.equals(business);
            case HISTORY_TAB_ARCHIVE:
                return BUSINESS_ARCHIVE.equals(business);
            case HISTORY_TAB_CHEESE:
                return BUSINESS_CHEESE.equals(business);
            default:
                return false;
        }
    }

    /** 历史条目分流动作码（纯数据，JVM 单测可断言）。 */
    static final int HIST_ACTION_VOD = 0;    // 原 VOD 路径（bvid/aid/cid）
    static final int HIST_ACTION_PGC = 1;    // PGC 路径（ep_id 进 PlayerActivity PGC 分支）
    static final int HIST_ACTION_TOAST = 2;  // 不可播 → toast（禁止静默 return）

    /**
     * 历史条目分流判定（纯函数：不触碰 Android 类型，JVM 单测可断言）。
     *
     * <p>PGC/连载（business=series/pgc/bangumi，统一由
     * {@link HistCardAdapter#isSerialBusiness} 判定）→ {@link #HIST_ACTION_PGC}：播放引用是
     * {@code history.epid}（bilibili-API-collect 实测 PGC 条目 bvid 恒空，
     * epid 唯一），season_id 取条目顶层 {@code kid}（pgc 时=ssid）；epid<=0 →
     * toast（不得回退 VOD 降级路径——那正是本修复要消除的「进了播放器没有
     * 选集/VIP 处理」的不一致行为）。其余业务有 bvid → {@link #HIST_ACTION_VOD}
     * （原路径契约不变）；引用缺失/直播/专栏等 → {@link #HIST_ACTION_TOAST}。
     */
    static int historyAction(@Nullable Models.HistoryItem item) {
        if (item == null || item.history == null) {
            return HIST_ACTION_TOAST;
        }
        if (HistCardAdapter.isSerialBusiness(item.history.business)) {
            return item.history.epid > 0 ? HIST_ACTION_PGC : HIST_ACTION_TOAST;
        }
        return isNotEmpty(item.history.bvid) ? HIST_ACTION_VOD : HIST_ACTION_TOAST;
    }

    /**
     * {@link #historyAction} 为 TOAST 时的用户提示文案。契约：可播条目
     * （action != TOAST）恒返回 null——分支条件与 {@link #historyAction}
     * 一一对应（HistFavPlayDispatchTest 双向断言）。
     */
    @Nullable
    static String historyToastReason(@Nullable Models.HistoryItem item) {
        if (item == null || item.history == null) {
            return "视频信息不完整，无法播放";
        }
        String business = item.history.business;
        if (HistCardAdapter.isSerialBusiness(business)) {
            return item.history.epid > 0 ? null : "该番剧条目缺少剧集信息，无法播放";
        }
        // 与 historyAction 的 VOD 分支同条件：非连载系且有 bvid = 可播（原路径）
        if (isNotEmpty(item.history.bvid)) {
            return null;
        }
        if ("live".equals(business)) {
            return "直播条目暂不支持从历史播放";
        }
        if ("article".equals(business) || "article-list".equals(business)) {
            return "专栏条目暂不支持播放";
        }
        return "视频信息不完整，无法播放";
    }

    /**
     * 历史卡激活：PGC 条目走 PlayerActivity PGC 分支（ep_id 判据，PlayerActivity:2256），
     * VOD 条目保持原路径契约（bvid/aid(oid)/cid/title）；一切不可播情形 toast，
     * 不再静默 return（fix-hist：原守卫 bvid 空即 return 无任何反馈，而 PGC 条目
     * bvid 恒空 → 字面意义「点了没用」）。
     */
    private void playHistory(Models.HistoryItem item) {
        int action = historyAction(item);
        if (action == HIST_ACTION_TOAST) {
            String reason = historyToastReason(item);
            Log.w(TAG, "playHistory: unplayable entry, toast: " + reason
                    + " (business=" + (item == null || item.history == null
                    ? null : item.history.business) + ")");
            Toast.makeText(this, reason, Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra(PlayerActivity.EXTRA_TITLE, item.title);
        if (action == HIST_ACTION_PGC) {
            long epId = item.history.epid;
            // kid=pgc 条目目标 id=ssid（季编号）→ 选集面板数据源；缺失(<=0)不传，
            // PlayerActivity 面板空态（EXTRA_SEASON_ID 注释契约，PlayerActivity:102-103）。
            if (item.kid > 0) {
                intent.putExtra(PlayerActivity.EXTRA_SEASON_ID, item.kid);
            }
            intent.putExtra(PlayerActivity.EXTRA_EP_ID, epId);
            // 续看：真实进度原样透传（接口 progress=该集已看秒数）。PlayerActivity
            // computeResumePosition 当前对 PGC 不续播（:1941 epId>0 早退）——本 extra
            // 为预留契约（与 MainActivity.playHistoryItem 同键），值真实不伪造；
            // 播放器后续接入 PGC 续播即自动生效。
            intent.putExtra(MainActivity.EXTRA_PLAY_PROGRESS_SEC, item.progress);
            Log.i(TAG, "playHistory: pgc entry → ep_id=" + epId
                    + " season_id=" + item.kid + " progress=" + item.progress
                    + " title=" + item.title);
        } else {
            // VOD 原路径：契约不变（MainActivity.playHistoryItem 同款 extras）。
            intent.putExtra(PlayerActivity.EXTRA_BVID, item.history.bvid);
            intent.putExtra(PlayerActivity.EXTRA_AID, item.history.oid);
            intent.putExtra(PlayerActivity.EXTRA_CID, item.history.cid);
        }
        startActivity(intent);
    }

    /** JVM 单测友好：null/空串判定（不依赖 android.text.TextUtils）。 */
    private static boolean isNotEmpty(@Nullable String s) {
        return s != null && !s.isEmpty();
    }

    // ---------------------------------------------------------------- 收藏数据

    private void loadFolders(boolean force) {
        if (favLoading) {
            return;
        }
        if (!force && favFoldersLoaded
                && System.currentTimeMillis() - favCachedAt < CACHE_TTL_MS) {
            keepGridFocus(folderRv);
            return;
        }
        favLoading = true;
        hideState();
        if (cachedMid <= 0) {
            BiliClient.fetchNav(new BiliClient.Callback<Models.NavData>() {
                @Override
                public void onSuccess(Models.NavData data) {
                    cachedMid = data == null ? 0 : data.mid;
                    fetchFolders();
                }

                @Override
                public void onError(String reason) {
                    favLoading = false;
                    showState(friendlyApiError(reason));
                }
            });
        } else {
            fetchFolders();
        }
    }

    private void fetchFolders() {
        BiliClient.fetchFavFolders(cachedMid, new BiliClient.Callback<Models.FavFoldersData>() {
            @Override
            public void onSuccess(Models.FavFoldersData data) {
                favLoading = false;
                favFoldersLoaded = true;
                favCachedAt = System.currentTimeMillis();
                List<Models.FavFolder> folders = data == null || data.list == null
                        ? new ArrayList<Models.FavFolder>() : data.list;
                folderAdapter.setFolders(folders);
                keepGridFocus(folderRv);
                if (folders.isEmpty()) {
                    showState(EMPTY_DEFAULT_OFFICIAL);
                }
            }

            @Override
            public void onError(String reason) {
                favLoading = false;
                if (isAuthError(reason)) {
                    lastLoginState = false;
                    applyMode(false);
                } else {
                    showState(friendlyApiError(reason));
                }
            }
        });
    }

    private void openFolder(Models.FavFolder folder) {
        if (folder == null) {
            return;
        }
        currentFolderId = folder.id;
        inMediaLevel = true;
        folderRv.setVisibility(View.GONE);
        mediaRv.setVisibility(View.VISIBLE);
        mediaPage = 0;
        mediaHasMore = false;
        mediaItems.clear();
        mediaSeenKeys.clear();
        mediaAdapter.setItems(new ArrayList<>(mediaItems));
        // 作废上一夹的在途请求并复位 loading：否则旧夹回调会把数据写入新夹，
        // 且新夹 page1 请求会被残留的 mediaLoading 门控直接丢弃。
        mediaLoadSeq++;
        mediaLoading = false;
        loadMediaPage(1);
    }

    private void closeFolder() {
        inMediaLevel = false;
        // BACK 离开夹内层：作废在途请求并复位 loading/page，防旧回调在
        // 2 秒内重进另一夹时污染其列表，且使重进时 page1 请求能正常发出。
        mediaLoadSeq++;
        mediaLoading = false;
        mediaPage = 0;
        mediaHasMore = false;
        mediaRv.setVisibility(View.GONE);
        folderRv.setVisibility(View.VISIBLE);
        keepGridFocusRestore(folderRv);
    }

    private void loadMediaPage(final int page) {
        if (mediaLoading || !inMediaLevel) {
            return;
        }
        mediaLoading = true;
        final int seq = ++mediaLoadSeq;
        final long folderId = currentFolderId;
        try {
            BiliClient.fetchFavList(folderId, page, new BiliClient.Callback<Models.FavListData>() {
                @Override
                public void onSuccess(Models.FavListData data) {
                    if (isStaleMediaCallback(seq, mediaLoadSeq, folderId, currentFolderId)) {
                        return; // 过期回调（已关夹/已切夹）：丢弃，不复位新请求的 loading
                    }
                    mediaLoading = false;
                    mediaPage = page;
                    List<Models.FavMedia> medias = data == null || data.medias == null
                            ? new ArrayList<Models.FavMedia>() : data.medias;
                    mediaHasMore = data != null && data.has_more;
                    if (page == 1) {
                        mediaItems.clear();
                        mediaSeenKeys.clear();
                    }
                    List<Models.FavMedia> fresh = filterUniqueFavMedia(medias, mediaSeenKeys);
                    hideState();
                    if (page == 1) {
                        mediaItems.addAll(fresh);
                        mediaAdapter.setItems(new ArrayList<>(mediaItems));
                        keepGridFocusRestore(mediaRv);
                        if (fresh.isEmpty()) {
                            showState(EMPTY_FAV_MEDIA_OFFICIAL);
                        }
                    } else if (!fresh.isEmpty()) {
                        // 追加页：仅插入新尾部，不重置焦点到首项。
                        mediaItems.addAll(fresh);
                        mediaAdapter.addItems(fresh);
                    }
                }

                @Override
                public void onError(String reason) {
                    mediaLoadError(seq, folderId, reason);
                }
            });
        } catch (RuntimeException e) {
            // 同步异常（如 fetchFavList 入口抛错）：复位 loading 并走 onError 等价处理，
            // 否则 mediaLoading 永久 true、夹内分页无重试入口。
            mediaLoadError(seq, folderId,
                    e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
        }
    }

    /** 夹内加载失败处理（异步 onError 与同步异常共用）：过期回调不触碰新请求状态。 */
    private void mediaLoadError(final int seq, final long folderId, String reason) {
        if (isStaleMediaCallback(seq, mediaLoadSeq, folderId, currentFolderId)) {
            return;
        }
        mediaLoading = false;
        if (isAuthError(reason)) {
            lastLoginState = false;
            applyMode(false);
        } else {
            showState(friendlyApiError(reason));
        }
    }

    /** 夹内回调是否过期（纯逻辑，JVM 单测可断言）：代际或 folderId 任一不一致即过期。 */
    static boolean isStaleMediaCallback(int capturedSeq, int currentSeq,
                                        long capturedFolderId, long currentFolderId) {
        return capturedSeq != currentSeq || capturedFolderId != currentFolderId;
    }

    /**
     * 收藏条目去重键（纯逻辑，JVM 单测可断言）：bvid 优先；bvid 空时退化为
     * 标题+收藏时间；bvid、标题与 fav_time 全部为空（且 FavMedia 无 cid/oid
     * 等其他可用 id）时返回 null 表示无键、保留条目——与历史去重同口径，
     * 避免所有全空条目塌缩为同一 {@code "t:@0"} 键只留首条。
     */
    @Nullable
    static String favMediaKey(@Nullable Models.FavMedia media) {
        if (media == null) {
            return null;
        }
        if (isNotEmpty(media.bvid)) {
            return "bvid:" + media.bvid;
        }
        if (!isNotEmpty(media.title) && media.fav_time == 0) {
            return null;
        }
        return "t:" + (media.title == null ? "" : media.title) + "@" + media.fav_time;
    }

    /** 收藏内容跨页去重（纯逻辑，JVM 单测可断言）：键由 {@link #favMediaKey} 决定；无键保留。 */
    static List<Models.FavMedia> filterUniqueFavMedia(@Nullable List<Models.FavMedia> items,
                                                      Set<String> seen) {
        List<Models.FavMedia> out = new ArrayList<>();
        if (items == null) {
            return out;
        }
        for (Models.FavMedia media : items) {
            if (media == null) {
                continue;
            }
            String key = favMediaKey(media);
            if (key == null || seen.add(key)) {
                out.add(media);
            }
        }
        return out;
    }

    /** 收藏条目分流判定（纯函数：不触碰 Android 类型，JVM 单测可断言）。
     *
     * <p>resource/list 实测内容类型仅 2=视频稿件 / 12=音频 / 21=视频合集
     * （bilibili-API-collect fav/list.md）——无 PGC 类型，番剧不可入收藏夹夹
     * （追番为独立体系），故收藏无 PGC 分流；音频/合集无 bvid 且播放器无对应
     * 分支，与失效条目（attr!=0）一并 toast，不再静默 return。</p>
     */
    static int favAction(@Nullable Models.FavMedia media) {
        if (media == null) {
            return FAV_ACTION_TOAST;
        }
        if (media.attr != 0) {   // 9=up 主删除 / 1=其他原因删除
            return FAV_ACTION_TOAST;
        }
        return isNotEmpty(media.bvid) ? FAV_ACTION_VOD : FAV_ACTION_TOAST;
    }

    /**
     * {@link #favAction} 为 TOAST 时的用户提示文案。契约：可播条目
     * （action != TOAST）恒返回 null——分支条件与 {@link #favAction} 一一对应。
     */
    @Nullable
    static String favToastReason(@Nullable Models.FavMedia media) {
        if (media == null) {
            return "视频信息不完整，无法播放";
        }
        if (media.attr == 9) {
            return "该内容已被 UP 主删除，无法播放";
        }
        if (media.attr != 0) {
            return "该内容已失效，无法播放";
        }
        // 与 favAction 的 VOD 分支同条件：正常且有 bvid = 可播（原路径）
        if (isNotEmpty(media.bvid)) {
            return null;
        }
        if (media.type == 12) {
            return "音频内容暂不支持在电视端播放";
        }
        if (media.type == 21) {
            return "视频合集暂不支持播放";
        }
        return "视频信息不完整，无法播放";
    }

    /**
     * 收藏卡激活：可播条目走原 VOD 路径（契约不变）；一切不可播情形 toast，
     * 不再静默 return（fix-hist：原守卫 bvid 空即 return 无任何反馈）。
     */
    private void playFav(Models.FavMedia media) {
        int action = favAction(media);
        if (action == FAV_ACTION_TOAST) {
            String reason = favToastReason(media);
            Log.w(TAG, "playFav: unplayable entry, toast: " + reason
                    + " (type=" + (media == null ? -1 : media.type)
                    + " attr=" + (media == null ? -1 : media.attr) + ")");
            Toast.makeText(this, reason, Toast.LENGTH_SHORT).show();
            return;
        }
        // VOD 原路径：契约不变（bvid/title；aid 由播放器 view 接口解析）。
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra(PlayerActivity.EXTRA_BVID, media.bvid);
        intent.putExtra(PlayerActivity.EXTRA_TITLE, media.title);
        startActivity(intent);
    }

    // ---------------------------------------------------------------- 状态层/工具

    private void showState(String text) {
        if (stateText != null) {
            stateText.setText(text);
            stateText.setVisibility(View.VISIBLE);
        }
    }

    private void hideState() {
        if (stateText != null) {
            stateText.setVisibility(View.GONE);
        }
    }

    /** 焦点守卫：数据回灌后若列表失去焦点，回到首个可见子项（遥控不悬空）。
     *  notifyDataSetChanged 后 post 可能早于布局（getChildAt(0)==null），
     *  故带 200ms×10 重试（dev-fav note #87 同款坑）。
     *  焦点在 rail tab 等其它视图时不抢（入场焦点归 rail tab，官方同款）。 */
    private void keepGridFocus(final RecyclerView rv) {
        final int[] tries = {0};
        rv.post(new Runnable() {
            @Override
            public void run() {
                if (rv.hasFocus()) {
                    return;
                }
                View cur = getCurrentFocus();
                if (cur != null && !isInRecyclerView(cur, rv)) {
                    return;
                }
                View first = rv.getChildAt(0);
                if (first != null) {
                    first.requestFocus();
                    return;
                }
                if (tries[0]++ < 10) {
                    rv.postDelayed(this, 200);
                }
            }
        });
    }

    private static boolean isInRecyclerView(View v, RecyclerView rv) {
        while (v != null) {
            if (v == rv) {
                return true;
            }
            android.view.ViewParent p = v.getParent();
            v = p instanceof View ? (View) p : null;
        }
        return false;
    }

    /** 焦点回补（强制版）：列表 GONE/回灌后焦点被清或 ViewRootImpl 自动补焦
     *  抢到 rail tab 时，clearFocus 后重新落首子项；焦点已在列表内则不跳。
     *  用于 openFolder/closeFolder/媒体回灌等"列表即将持有焦点"的层级切换。 */
    private void keepGridFocusRestore(final RecyclerView rv) {
        final int[] tries = {0};
        rv.post(new Runnable() {
            @Override
            public void run() {
                if (rv.hasFocus()) {
                    return;
                }
                View cur = getCurrentFocus();
                if (cur != null) {
                    cur.clearFocus();
                }
                View first = rv.getChildAt(0);
                if (first != null) {
                    first.requestFocus();
                    return;
                }
                if (tries[0]++ < 10) {
                    rv.postDelayed(this, 200);
                }
            }
        });
    }

    private static TextView[] textViewsOf(View group) {
        ViewGroup g = (ViewGroup) group;
        TextView[] tabs = new TextView[g.getChildCount()];
        for (int i = 0; i < g.getChildCount(); i++) {
            tabs[i] = (TextView) g.getChildAt(i);
        }
        return tabs;
    }

    /** DFS 收集指定 id 的所有视图（文档序）。 */
    private static List<View> collectById(ViewGroup group, int id) {
        List<View> out = new ArrayList<>();
        collectByIdRecursive(group, id, out);
        return out;
    }

    private static void collectByIdRecursive(ViewGroup group, int id, List<View> out) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.getId() == id) {
                out.add(child);
            }
            if (child instanceof ViewGroup) {
                collectByIdRecursive((ViewGroup) child, id, out);
            }
        }
    }

    private int dp(float dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    // ---------------------------------------------------------------- 错误文案映射（历史/收藏共用）

    /** -101/-403：未登录或 Cookie 失效 → 引导重新登录。 */
    static boolean isAuthError(@Nullable String reason) {
        return reason != null && (reason.contains("-101") || reason.contains("-403"));
    }

    /** -352/-509/HTTP 412：风控/限流 → 稍后再试（BiliClient 门控已停该接口 120s）。 */
    static boolean isRiskError(@Nullable String reason) {
        return reason != null && (reason.contains("-352") || reason.contains("-509")
                || reason.contains("412"));
    }

    static String friendlyApiError(@Nullable String reason) {
        if (reason == null || reason.isEmpty()) {
            return "未知错误";
        }
        if (isAuthError(reason)) {
            return "登录已过期，请重新扫码登录";
        }
        if (isRiskError(reason)) {
            return "访问过于频繁，请稍后再试";
        }
        return reason;
    }
}
