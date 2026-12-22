package com.wintersold1er.bilitv;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.Html;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.animation.LinearInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * P0⑧ 搜索页（官方对齐：off_search / SearchActivity / SearchDefaultFragment /
 * SearchResultHostFragment 解码实证）。
 *
 * <p>官方行为口径（decoded 证据）：
 * <ul>
 *   <li>模式 tab：SearchActivity.smali:1453 M0 给 search_system_tab /
 *       search_phone_tab 设 OnFocusChangeListener → 焦点进入即 o1(tab) + y1(phone)；
 *       y1(true) 隐藏键盘组件（visibility=4）并显示 search_phone_panel（0x7f0c01ba：
 *       TvAssistantQrView + 标题/副标题/核心绑定行）。手机面板由
 *       SearchPhoneSearchPanel.kt（ui/search/f.smali）渲染：标题 = 绑定扫码/未绑定扫码
 *       （搜索二维码来自 POST /x/tv/assistant/qrcode source=2），二维码 schema 本地 ZXing
 *       渲染（TvAssistantQrView.k → TvUtilsKt.getQrCodeBitmap），失败态取服务端
 *       qr_panel.state_views（二维码加载失败/按【OK】键重试）。</li>
 *   <li>结果区：SearchResultHostFragment.K3 默认 search_type=all_tv、order=default，
 *       请求 SearchApiService.search → GET /x/tv/search/v2（SearchParamsMapV2：
 *       keyword/page/category=0/search_type/order=totalrank/search_trace/access_key/
 *       sug_index/term/keyword_from/ugc_order）。tab 列表来自响应 tab_info
 *       （实测：all_tv=综合/tv_pgc=影视/tv_ugc=视频）；排序标签固定
 *       默认排序=default / 新发布=pubtime / 播放多=view（SearchResultChildFragment
 *       <init> 三条 l65；repo/d x() 写 ugc_order）。结果模块 result_v2[]，
 *       pageinfo 分页。</li>
 *   <li>默认中列：SearchDefaultFragment/defaults/e 由 GET /x/tv/search/rec_words
 *       的 order（historys/hot_guess/hotwords/hot_uppers/rank）决定区块顺序；
 *       搜索历史存储官方为 SearchRecentSuggestions（authority
 *       com.xiaodianshi.tv.yst.provider.TvSearchSuggestionProvider，SearchActivity.u1
 *       saveRecentQuery，HistoryQueryImpl 读取并取前 20 条以 "," 拼 history_items）。
 *       本地用 SharedPreferences 等价持久化（上限 20、最新在前），请求 rec_words/suggest
 *       时同口径携带 history_items。</li>
 *   <li>输入联想：SearchApiService.suggest → GET /x/tv/suggest（result.tag[].value），
 *       携带 term/search_trace/access_key/history_items。</li>
 *   <li>关键词长度：官方 0x7f0c018b search_text android:maxLength="20"。</li>
 * </ul>
 *
 * <p>状态层：加载 = 官方 #loading 竖条闪烁；空/错误沿用极简文案；手机搜索不再显示
 * 自拟「暂未开放」提示（已按官方面板替换）。
 */
public class SearchActivity extends ScaledActivityBase {

    /** 官方 0x7f0c018b search_text android:maxLength="20"。 */
    private static final int MAX_KEYWORD_LEN = 20;
    private static final int GRID_SPAN = 2; // 复审⑧：结果区 [592,1024] 2 列（官方 2 列卡口径）

    /** 排序 chips → 官方 TV 搜索 ugc_order 参数（SearchResultChildFragment 默认排序/
     *  新发布/播放多 = default/pubtime/view；SearchParamsMapV2 原样送 ugc_order）。 */
    private static final String[] SORT_ORDERS = {"default", "pubtime", "view"};

    private static final String DEFAULT_SEARCH_TYPE = "all_tv";
    private static final String HISTORY_PREFS = "bilitv_search_history";
    private static final String HISTORY_KEY = "items";
    private static final int HISTORY_MAX = 20;
    /** 热门搜索上限（rec_words hotwords 实测 ≤10）。 */
    private static final int HOT_MAX_WORDS = 10;

    /** TV 助手绑定态（镜像官方 tvassistant.b.o()：登录 + 绑定 peer 的 mobileMid 与当前账号
     *  mid 一致）。本应用暂未接入 TV 助手绑定流程（无写入方）→ 默认为未绑定；
     *  读取与判定逻辑已按官方实现，供绑定态数据可得时直接生效。 */
    private static final String TV_ASSISTANT_BIND_PREFS = "bilitv_tv_assistant_bind";
    private static final String PREF_BOUND_MOBILE_MID = "bound_mobile_mid";
    /** 官方 QrView r(int)：ttl<=0 时回退 300 秒。 */
    static final int DEFAULT_QR_TTL_SECONDS = 300;

    private EditText keywordEdit;
    /** fix-search-back-ime v2：BACK 二段式状态机（记录「上次键盘收起由 BACK 触发」，见 {@link ImeBackGate}）。 */
    private final ImeBackGate imeBackGate = new ImeBackGate();
    private KeyboardView keyboard;
    private RecyclerView results;
    private VideoGridAdapter adapter;
    private TextView stateText;
    private TextView loadingBar;
    private ObjectAnimator loadingAnim;

    // ---- 复审⑧ 右半结构视图（模式 tabs / 结果 tabs / 排序 chips / 中列三分区） ----
    private TextView systemTab;
    private TextView phoneTab;
    private View systemIndicator;
    private View phoneIndicator;
    private LinearLayout resultTabLayout;
    /** 结果 tabs 槽位（按官方 tab_info 全量动态创建，不再固定 3 个 TextView）。 */
    private final List<TextView> resultTabViews = new ArrayList<>();
    private TextView filterLabel;
    /** 过滤行（label + 排序 chips 的容器）；指示条动态定位的坐标基准（fix-sort-indicator）。 */
    private LinearLayout filterRow;
    private TextView[] sortChips;
    private View sortIndicator;
    private RecyclerView suggestRv;
    private MiddleAdapter middleAdapter;
    /** 猜你想搜词条（输入联想 / rec_words hot_guess）。 */
    private final List<String> guessWords = new ArrayList<>();
    /** rec_words hot_guess 初始词条（清空输入后恢复）。 */
    private final List<String> initialGuessWords = new ArrayList<>();
    /** 热门搜索词条（rec_words hotwords，≤10）。 */
    private final List<String> trendingAll = new ArrayList<>();
    /** 搜索历史（本地持久化，最新在前，≤20；官方 HistoryQueryImpl 同口径）。 */
    private final List<String> historyWords = new ArrayList<>();
    /** rec_words 返回的区块顺序（historys/hot_guess/hotwords/hot_uppers/rank）。 */
    private final List<String> sectionOrder = new ArrayList<>();
    /** rec_words 响应 historys.title/list（接口有数据时优先于本地历史展示）。 */
    private String recHistoryTitle = "";
    private final List<String> recHistoryWords = new ArrayList<>();
    /** rec_words 响应 hot_uppers 区块（不丢弃；空则隐藏）。 */
    private final List<String> hotUpperWords = new ArrayList<>();
    /** rec_words 响应 rank 区块（title + 分类 list；不丢弃；空则隐藏）。 */
    private String rankTitle = "";
    private final List<String> rankCategories = new ArrayList<>();
    /** 猜你想搜来源：rec_words hot_guess → SOURCE_GUESS；/x/tv/suggest → SOURCE_SUGGEST。 */
    private int guessSource = MiddleAdapter.SOURCE_GUESS;
    /** /x/tv/suggest 响应 historys（输入联想时官方一并展示）。 */
    private String suggestHistoryTitle = "";
    private final List<String> suggestHistoryWords = new ArrayList<>();
    /** 结果 tab 列表（官方 SearchResultHostFragment.D 来自响应 tab_info）。 */
    static final class ResultTab {
        final String title;
        final String searchType;

        ResultTab(String title, String searchType) {
            this.title = title == null ? "" : title;
            this.searchType = searchType == null ? "" : searchType;
        }
    }

    private final List<ResultTab> resultTabs = new ArrayList<>();
    private int currentTab;
    private String currentSearchType = DEFAULT_SEARCH_TYPE;
    private String currentTabTitle = "";
    /** 官方 SearchTraceHelper.getTrace()：String，首次为空串，由 search/suggest/rec_words
     *  响应顶层/热点 search_trace 刷新（SearchParamsMapV2 原样下发）。 */
    private String searchTrace = "";
    private int searchSeq;
    /** 本次搜索来源：default/suggest/history（SearchParamsMapV2 keyword_from）。 */
    private String pendingKeywordFrom = "default";
    private String pendingTerm = "";
    /** 官方 SearchActivity.w1 默认 sug_index=-1；点击联想项时传该项 adapter position。 */
    private int pendingSugIndex = -1;
    /** /x/tv/suggest 响应元数据（官方 SearchCache：sugFromMap/itemTypeMap/itemIdMap）。 */
    private final Map<String, String> sugFromByWord = new HashMap<>();
    private final Map<String, String> sugItemTypeByWord = new HashMap<>();
    private final Map<String, String> sugItemIdByWord = new HashMap<>();
    /** 直播搜索结果卡（card_type 4/15）：按 cid=room_id 标记以走直播播放入口。 */
    private final java.util.Set<Long> liveRoomIds = new java.util.HashSet<>();
    /** 直播搜索结果卡 AutoPlayCard.live_ext：room_id → LiveExt（playVideo 透传）。 */
    private final Map<Long, Models.LiveExt> liveExtByRoomId = new HashMap<>();
    /** 搜索模块 PGC 卡片：season_id → 首集 ep_id（官方 AutoPlayCard.auto_play 提供）。 */
    private final Map<Long, Long> pgcEpIds = new HashMap<>();

    // ---- 手机搜索面板（官方 SearchPhoneSearchPanel / 0x7f0c01ba） ----
    private View searchInputPanel;
    private View phonePanel;
    private ImageView phoneQrImage;
    private ImageView phoneQrCaptionIcon;
    private ImageView phoneBoundAvatar;
    private TextView phoneTitle;
    private TextView phoneSubtitle;
    private TextView phoneBoundPrefix;
    private TextView phoneBoundName;
    private TextView phoneQrCaptionPrefix;
    private TextView phoneQrCaptionSuffix;
    private TextView phoneQrErrorText;
    private TextView phoneQrRetryText;
    private ImageView phoneQrErrorIcon;
    private TextView phoneQrCaptionTip;
    private View phoneBoundRow;
    private View phoneQrErrorMask;
    private boolean phoneMode;
    private boolean phoneQrLoading;
    private boolean phoneQrFailed;
    private boolean phoneQrRequested;
    private String guessTitle;
    /** 最近一次二维码响应（TTL 过期态取 state_views "expired" 文案用）。 */
    private JsonObject lastPhoneQrData;
    private final Handler phoneQrHandler = new Handler(Looper.getMainLooper());
    private Runnable phoneQrExpireRunnable;
    private int phoneQrTtlSeconds = DEFAULT_QR_TTL_SECONDS;

    // ---- fix-search2 P2：输入联想（猜你想搜）+ 缓存 ----
    /** 联想防抖：停止输入 600ms 后发起（HomeFetchGate 再按 ≥2s 全局串行）。 */
    private static final long SUGGEST_DEBOUNCE_MS = 600L;
    /** 联想/热搜缓存 TTL：5 分钟（任务口径 5-10min）。仅主线程访问。 */
    private static final long CACHE_TTL_MS = 5 * 60 * 1000L;
    /** 猜你想搜最多展示条数（联想结果上限）。 */
    private static final int SUGGEST_MAX_WORDS = 8;
    /** term 级联想缓存 LRU 上限（防无限增长）。 */
    private static final int SUGGEST_CACHE_MAX = 16;
    /** 联想接口请求计数（风控预算证据，仅日志）。 */
    private static int suggestRequests;
    private final android.os.Handler suggestHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable pendingSuggest;
    private int currentSort;    // 0=默认排序
    private String currentOrder = SORT_ORDERS[0];

    // ---- 官方 TV 搜索响应解析（SearchActivity 私有 Gson） ----
    private static final Gson SEARCH_GSON = new Gson();
    /** 官方 tv_info 发布日期格式（yyyy-MM-dd；AuthSession 同款口径）。 */
    private static final SimpleDateFormat DATE_FMT =
            new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA);

    private final StringBuilder keyword = new StringBuilder();
    /** fix-search-ime 重入守卫：程序化 setText 期间置位，抑制 TextWatcher 反向同步
     *  （调用方已自行更新 keyword），防止同一字符被写入 keyword 两次。 */
    private boolean syncingKeywordEdit = false;
    private final List<Models.VideoCard> cards = new ArrayList<>();
    private int page;
    private int numPages;
    private boolean searching;
    private boolean hasMore;
    /** 搜索结果跨页去重键集合（bvid / cid，随新搜索清空）。 */
    private final Set<String> seenResultKeys = new HashSet<>();
    // focus-nav-fix D8：联想词提交（onSuggestClick）置位 → 搜索结果到达后把焦点送进
    // 结果网格（猜你想搜重建会回收持焦词条，焦点悬空/落回模式 tab）。
    private boolean pendingSubmitFocus;

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            // 与 MainActivity.enterImmersive 同款：隐藏系统栏 → 窗口 1280x720 →
            // ScaledLayout scale=1.0（5557 Android 13 app 区 1280x648 不再 letterbox）。
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            // 入场焦点兜底：键盘首键（官方 off_search 状态=键盘键持焦）；
            // onCreate 内 post 早于首次布局，requestFocus 会被扣住（MainActivity 同款时序）。
            if (getCurrentFocus() == null && keyboard != null) {
                View first = keyboard.firstKey();
                if (first != null) {
                    first.requestFocus();
                }
            }
        }
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 直接启动（不经 MainActivity）时 Prefs 未初始化 → BiliClient/Prefs 抛 IllegalStateException
        // （MainActivity:145 同款）；TV 凭据/搜索默认页在 onCreate 即用，必须先 init。
        Prefs.init(this);
        TvAuthStore.init(this);
        AuthSession.init(this);
        setContentViewScaled(R.layout.activity_search);

        keywordEdit = findViewById(R.id.search_text);

        // fix-search-ime ① IME 同步：真实软键盘输入走 editor 通道（commitText），原本绕过
        // keyword → doSearch 读到空/旧值只出兜底提示。这里以输入框为单一文本真源反向同步
        // 进 keyword；程序化 setText（自绘键盘/退格/清空/联想词）走 setKeywordText 守卫
        // 抑制反向同步 → 字符不会双重追加。空文本 → keyword 正确清空。
        keywordEdit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (syncingKeywordEdit) {
                    return; // 程序化写入路径已自行更新 keyword → 跳过，防双写
                }
                keyword.setLength(0);
                keyword.append(s);
                scheduleSuggestFetch(); // 与自绘键盘 append/backspace 同口径（防抖联想）
            }
        });

        // fix-search-ime ② 软键盘「搜索」键 / ENTER 提交：原本无 OnEditorActionListener，
        // 软键盘按「搜索」（imeOptions=actionSearch）不触发 doSearch。MainActivity:2174 同款口径。
        keywordEdit.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEARCH
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                    doSearch();
                    return true;
                }
                return false;
            }
        });

        // fix-search-back-ime v2：输入框重新获得焦点 → 键盘可能被重新唤出（如系统按焦点自动
        // 显示），清除「上次收起由 BACK 触发」标记，恢复二段式语义（与 showSystemKeyboard 显式清除配套）。
        keywordEdit.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                if (hasFocus) {
                    imeBackGate.onKeyboardReShown();
                }
            }
        });

        keyboard = findViewById(R.id.keyboard_view);
        results = findViewById(R.id.search_results);
        // P2-⑨：结果区容器不得成为焦点落点。RecyclerView 默认可持焦（1.3.2 构造器
        // setFocusableInTouchMode(true)；实测 focused=RecyclerView@0x1），几何寻焦会落到
        // 容器自身（其顶缘 73.33dp 比首卡 ~80.67dp 更贴近过滤行），容器持焦后 DOWN 在全高
        // rect 内无严格下方候选 → 被吞 → 「DOWN×6 原地不动」。显式关闭两个焦点位：DOWN
        // 直接落首个结果卡；容器只负责滚动（scroll-to-focus 由 requestChildFocus →
        // requestChildOnScreen 驱动，与容器焦点位无关，RecyclerView 1.3.2 字节码实证）。
        results.setFocusable(false);
        results.setFocusableInTouchMode(false);
        // 5557 触摸模式窗口：item root 仅 focusable 拿不到焦，attach 时补 focusableInTouchMode。
        results.addOnChildAttachStateChangeListener(new RecyclerView.OnChildAttachStateChangeListener() {
            @Override
            public void onChildViewAttachedToWindow(View view) {
                view.setFocusableInTouchMode(true);
            }

            @Override
            public void onChildViewDetachedFromWindow(View view) {
            }
        });
        stateText = findViewById(R.id.search_state_text);
        loadingBar = findViewById(R.id.loading);

        keyboard.setListener(c -> appendChar(c));
        bindTopButtons();
        bindSearchTabs();

        // S-3 系统键盘功能键（官方 bottom_text）：聚焦搜索框并唤起系统软键盘。
        TextView sysKbBtn = findViewById(R.id.search_syskb_btn);
        if (sysKbBtn != null) {
            sysKbBtn.setOnClickListener(v -> showSystemKeyboard());
        }

        // 中列（官方 hot_words_view）：搜索历史/猜你想搜/热门搜索（rec_words 驱动）。
        suggestRv = findViewById(R.id.hot_words_view);
        // P2-⑨ 同口径：中列容器同样不得成为焦点落点（行控件可聚焦，几何寻焦直接落
        // 行；容器持焦 = 吞 DOWN，与结果区同一缺陷类）。
        suggestRv.setFocusable(false);
        suggestRv.setFocusableInTouchMode(false);
        middleAdapter = new MiddleAdapter();
        suggestRv.setLayoutManager(new LinearLayoutManager(this));
        suggestRv.setAdapter(middleAdapter);
        middleAdapter.setListener(new MiddleAdapter.Listener() {
            @Override
            public void onWordClick(String word, int source, int sugIndex) {
                onSuggestClick(word, source, sugIndex);
            }

            @Override
            public void onClearHistory() {
                clearSearchHistory();
            }
        });
        loadSearchHistory();
        initDefaultResultTabs();
        rebuildSuggestRows();
        // 默认页数据：官方 /x/tv/search/rec_words（order 驱动区块 + hotwords/hot_guess）。
        fetchDefaultRecommend();

        // G-11：搜索结果卡样式（216px 满宽/cover 126px，两列右缘贴边/右边距 0）。
        adapter = new VideoGridAdapter(this::playVideo, true);
        results.setLayoutManager(new GridLayoutManager(this, GRID_SPAN));
        results.setAdapter(adapter);
        // P2-⑨：结果区整体替换（setItems → notifyDataSetChanged）后，RecyclerView 焦点
        // 恢复（mPreserveFocusAfterLayout）只在同位置有可聚焦新视图时保焦——列表变空/
        // 缩短（空态/错误态/分页截断）时原焦点结果卡随旧视图 detach → 焦点悬空（NONE）。
        // onChanged 覆盖全部 setItems 路径（搜索/分页/榜单/退出榜单/清空）；pre-draw
        // 在布局后检查（恢复/detach 已完成），仅在焦点确实悬空时收敛，不抢有效焦点。
        adapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
            @Override
            public void onChanged() {
                scheduleResultsFocusGuard();
            }
        });
        results.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                // 结果区滚动分页（官方 pageinfo.pages 驱动；单次搜索内翻页）。
                RecyclerView.LayoutManager lm = rv.getLayoutManager();
                if (lm instanceof GridLayoutManager && !searching && hasMore) {
                    GridLayoutManager glm = (GridLayoutManager) lm;
                    if (glm.findLastVisibleItemPosition() >= adapter.getItemCount() - GRID_SPAN) {
                        doSearchPage(page + 1);
                    }
                }
            }
        });

        // 初始焦点：首键 A（遥控即输即用）
        keyboard.post(() -> {
            View first = keyboard.firstKey();
            if (first != null) {
                first.requestFocus();
            }
        });
    }

    /** 清空/退格功能键：布局中两个 search_top_btn（第一个清空、第二个退格）。 */
    private void bindTopButtons() {
        List<View> btns = new ArrayList<>();
        collectById((android.view.ViewGroup) findViewById(android.R.id.content),
                R.id.search_top_btn, btns);
        if (btns.size() >= 1) {
            btns.get(0).setOnClickListener(v -> clearKeyword());
        }
        if (btns.size() >= 2) {
            btns.get(1).setOnClickListener(v -> backspace());
        }
    }

    // ---------------------------------------------------------------- 复审⑧ 右半结构

    /** 绑定模式 tabs（系统/手机搜索）、结果 tabs（API tab_info 动态）、排序 chips 与指示条。 */
    private void bindSearchTabs() {
        systemTab = findViewById(R.id.search_system_tab);
        phoneTab = findViewById(R.id.search_phone_tab);
        systemIndicator = findViewById(R.id.search_system_tab_indicator);
        phoneIndicator = findViewById(R.id.search_phone_tab_indicator);
        resultTabLayout = findViewById(R.id.search_tab_layout);
        filterLabel = findViewById(R.id.search_filter_label);
        filterRow = findViewById(R.id.search_filter_row);
        sortChips = new TextView[]{
                findViewById(R.id.search_sort_default),
                findViewById(R.id.search_sort_new),
                findViewById(R.id.search_sort_play)};
        sortIndicator = findViewById(R.id.search_sort_indicator);
        // 手机搜索面板（官方 0x7f0c01ba / SearchPhoneSearchPanel.kt）
        searchInputPanel = findViewById(R.id.search_input_panel);
        phonePanel = findViewById(R.id.search_phone_panel);
        phoneQrImage = findViewById(R.id.search_phone_qr_image);
        phoneQrCaptionIcon = findViewById(R.id.search_phone_qr_caption_icon);
        phoneBoundAvatar = findViewById(R.id.search_phone_bound_avatar);
        phoneTitle = findViewById(R.id.search_phone_title);
        phoneSubtitle = findViewById(R.id.search_phone_subtitle);
        phoneBoundPrefix = findViewById(R.id.search_phone_bound_prefix);
        phoneBoundName = findViewById(R.id.search_phone_bound_name);
        phoneQrCaptionPrefix = findViewById(R.id.search_phone_qr_caption_prefix);
        phoneQrCaptionSuffix = findViewById(R.id.search_phone_qr_caption_suffix);
        phoneQrErrorText = findViewById(R.id.tv_assistant_qr_error_text);
        phoneQrRetryText = findViewById(R.id.tv_assistant_qr_retry_text);
        phoneQrErrorIcon = findViewById(R.id.tv_assistant_qr_error_icon);
        phoneQrCaptionTip = findViewById(R.id.tv_assistant_qr_caption_second);
        phoneBoundRow = findViewById(R.id.search_phone_bound_row);
        phoneQrErrorMask = findViewById(R.id.tv_assistant_qr_error_mask);
        if (phoneQrErrorMask != null) {
            // 官方 widget_tv_assistant_qr：error_mask clickable；SearchPhoneSearchPanel
            // f.smali:12 显式 setFocusable(false)（面板 blocksDescendants，重试焦点回模式 tab）。
            phoneQrErrorMask.setClickable(true);
            phoneQrErrorMask.setFocusable(false);
            phoneQrErrorMask.setOnClickListener(v -> fetchPhoneQr(true));
        }
        // fix-sort-indicator（reviewer-47 N1）：label（综合/视频/榜单名 2-4 字）wrap_content
        // 变长会重排 chips → row 重排（首次 layout / label 变化）后按选中 chip 实际几何
        // 重定位指示条；窗口变化仅画布缩放、不改列内几何，无需重算；moveSortIndicator
        // 内含未布局防御，无 NPE。
        filterRow.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, orr, ob) ->
                moveSortIndicator(currentSort));

        systemTab.setOnClickListener(v -> selectModeTab(0));
        phoneTab.setOnClickListener(v -> {
            if (phoneMode && phoneQrFailed) {
                fetchPhoneQr(true);
            } else {
                selectModeTab(1);
            }
        });
        // 官方 M0：两模式 tab 的 OnFocusChangeListener 直接切模式（焦点进入即生效）。
        systemTab.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) {
                selectModeTab(0);
            }
        });
        phoneTab.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) {
                selectModeTab(1);
            }
        });
        for (int i = 0; i < sortChips.length; i++) {
            final int idx = i;
            sortChips[i].setOnClickListener(v -> selectSort(idx));
        }
        initDefaultResultTabs();
        // 初始状态：系统搜索 + 综合(all_tv) + 默认排序（官方 K3 默认 all_tv/default）
        selectModeTab(0);
        applyResultTabState();
        for (int i = 0; i < sortChips.length; i++) {
            sortChips[i].setSelected(i == currentSort);
        }
        moveSortIndicator(currentSort);
    }

    /** 官方结果 tab 初始值（响应 tab_info 到达前）：综合(all_tv)/视频(tv_ugc)。 */
    private void initDefaultResultTabs() {
        if (!resultTabs.isEmpty()) {
            return;
        }
        resultTabs.add(new ResultTab(getString(R.string.search_tab_overall), DEFAULT_SEARCH_TYPE));
        resultTabs.add(new ResultTab(getString(R.string.search_tab_video), "tv_ugc"));
        currentTab = 0;
        currentSearchType = DEFAULT_SEARCH_TYPE;
        currentTabTitle = resultTabs.get(0).title;
    }

    /** 模式 tab：0=系统搜索；1=手机搜索。
     *  官方 SearchActivity.y1：手机模式隐藏键盘组件（visibility=4 INVISIBLE）并显示
     *  search_phone_panel；面板不持焦（descendantFocusability=blocksDescendants），
     *  焦点保持在模式 tab。不再显示自拟「暂未开放」状态文案。 */
    private void selectModeTab(int idx) {
        boolean wantPhone = idx == 1;
        phoneMode = wantPhone;
        systemTab.setSelected(idx == 0);
        phoneTab.setSelected(idx == 1);
        systemIndicator.setVisibility(idx == 0 ? View.VISIBLE : View.GONE);
        phoneIndicator.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
        if (wantPhone) {
            if (searchInputPanel != null) {
                searchInputPanel.setVisibility(View.INVISIBLE);
            }
            if (phonePanel != null) {
                phonePanel.setVisibility(View.VISIBLE);
            }
            // 面板 blocksDescendants → 焦点从键盘组件迁回 phoneTab（面板本身不可聚焦）。
            View focused = getCurrentFocus();
            if (focused != null && !isViewInside(focused, phoneTab)
                    && !isViewInside(focused, systemTab) && phoneTab != null) {
                requestFocusForPlace(phoneTab);
            }
            fetchPhoneQr(false);
        } else {
            if (phonePanel != null) {
                phonePanel.setVisibility(View.GONE);
            }
            if (searchInputPanel != null) {
                searchInputPanel.setVisibility(View.VISIBLE);
            }
        }
    }

    /** 结果 tab：search_type 取自官方响应 tab_info（all_tv/tv_pgc/tv_ugc…），
     *  切换即按当前排序/新 search_type 重查（官方 SearchResultChildFragment 同口径）。 */
    private void selectResultTab(int idx) {
        if (idx < 0 || idx >= resultTabs.size()) {
            return;
        }
        ResultTab tab = resultTabs.get(idx);
        if (idx == currentTab && tab.searchType.equals(currentSearchType)) {
            return;
        }
        currentTab = idx;
        currentSearchType = tab.searchType;
        currentTabTitle = tab.title;
        applyResultTabState();
        if (!TextUtils.isEmpty(keyword.toString().trim())) {
            doSearchInternal(false);
        }
    }

    private void applyResultTabState() {
        ensureResultTabViews();
        for (int i = 0; i < resultTabViews.size(); i++) {
            TextView v = resultTabViews.get(i);
            if (v == null) {
                continue;
            }
            if (i < resultTabs.size()) {
                ResultTab tab = resultTabs.get(i);
                v.setVisibility(View.VISIBLE);
                v.setText(tab.title);
                v.setSelected(tab.searchType.equals(currentSearchType));
            } else {
                v.setVisibility(View.GONE);
                v.setSelected(false);
            }
        }
        String label = currentTabTitle;
        if (TextUtils.isEmpty(label) && currentTab >= 0 && currentTab < resultTabs.size()) {
            label = resultTabs.get(currentTab).title;
        }
        filterLabel.setText(label);
    }

    /** 官方 tab_info 全量动态槽位：按当前 resultTabs 数量增删 TextView（wrap_content，
     *  首个 marginLeft 10.67dp / 后续 21.33dp、top 6dp、height 21.33dp，14.22sp，
     *  focusable+focusableInTouchMode，与活动布局原固定槽位同口径）。 */
    private void ensureResultTabViews() {
        if (resultTabLayout == null) {
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        while (resultTabViews.size() < resultTabs.size()) {
            final int idx = resultTabViews.size();
            TextView tv = new TextView(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                    Math.round(21.33f * density));
            lp.leftMargin = Math.round((idx == 0 ? 10.67f : 21.33f) * density);
            lp.topMargin = Math.round(6f * density);
            tv.setLayoutParams(lp);
            tv.setGravity(android.view.Gravity.CENTER);
            tv.setFocusable(true);
            tv.setFocusableInTouchMode(true);
            tv.setSingleLine(true);
            tv.setTextColor(getResources().getColorStateList(R.color.search_tab_text));
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.22f);
            tv.setOnClickListener(v -> selectResultTab(idx));
            resultTabLayout.addView(tv);
            resultTabViews.add(tv);
        }
        while (resultTabViews.size() > resultTabs.size()) {
            TextView removed = resultTabViews.remove(resultTabViews.size() - 1);
            resultTabLayout.removeView(removed);
        }
    }

    /** 排序 chip：默认排序/新发布/播放多 → 官方 ugc_order=default/pubtime/view，重查第一页。 */
    private void selectSort(int idx) {
        if (idx < 0 || idx >= SORT_ORDERS.length || idx == currentSort) {
            return;
        }
        currentSort = idx;
        currentOrder = SORT_ORDERS[idx];
        for (int i = 0; i < sortChips.length; i++) {
            sortChips[i].setSelected(i == idx);
        }
        moveSortIndicator(idx);
        if (!TextUtils.isEmpty(keyword.toString().trim())) {
            doSearchInternal(false);
        }
    }

    /** 排序指示条随选中 chip 中心移动（官方 title_view @717,106 口径）。
     *  fix-sort-indicator（reviewer-47 N1）：过滤 label（当前 tab 名）为
     *  wrap_content，榜单态变长（最多 +2 字 ≈25.6dp）整体右移 chips，原常量坐标
     *  SORT_INDICATOR_DP（仅对 2 字 label 基线成立，保留即死代码）已删除 →
     *  动态取选中 chip 实际几何（纯函数 {@link #computeIndicatorLeft}）：
     *  leftMargin = row.left + chip.left + chip.width/2 - indicator.width/2 - 父 paddingLeft
     *  （row 与 indicator 同属结果区 FrameLayout，同一坐标空间；父容器 padding 当前为 0，
     *  防御性扣减以备未来；外层 ScaledLayout 等比缩放不影响列内相对几何）。
     *  未布局（宽 0）时 post 到布局完成后重算；filterRow 的 layout 监听保证
     *  label 变长重排后跟随；窗口变化仅画布缩放、不改列内几何，无需重算
     *  （见 {@link #bindSearchTabs}）。 */
    private void moveSortIndicator(int idx) {
        if (idx < 0 || idx >= sortChips.length || sortChips[idx] == null || sortIndicator == null) {
            return;
        }
        final TextView chip = sortChips[idx];
        if (chip.isLaidOut() && chip.getWidth() > 0) {
            applySortIndicatorPosition(chip);
        } else {
            // 初始化早于首次 measure/layout → 排到下一帧重算；若届时仍未布局，
            // filterRow 首次 layout 监听亦会触发定位，双保险。
            chip.post(() -> {
                if (chip.isLaidOut() && chip.getWidth() > 0) {
                    applySortIndicatorPosition(chip);
                }
            });
        }
    }

    /** 按 chip 实际几何定位指示条：指示条中心对准 chip 中心，仅改 leftMargin。
     *  定位计算抽为纯函数 {@link #computeIndicatorLeft}（reviewer-50 N7，零 Android
     *  依赖可单测）；本方法仅做视图侧防御（LayoutParams 类型 / 首帧宽度回退 / 父 padding）。 */
    private void applySortIndicatorPosition(View chip) {
        if (filterRow == null || sortIndicator == null) {
            return;
        }
        // N3：leftMargin 仅对 FrameLayout.LayoutParams 有意义；类型不符/为 null 时跳过
        // 并记日志（防御未来布局结构变化，避免 ClassCastException）。
        android.view.ViewGroup.LayoutParams rawLp = sortIndicator.getLayoutParams();
        if (!(rawLp instanceof android.widget.FrameLayout.LayoutParams)) {
            android.util.Log.w("SearchActivity", "sort indicator layout params unexpected: "
                    + (rawLp == null ? "null" : rawLp.getClass().getName()));
            return;
        }
        // N2：leftMargin 相对父容器内容区 → 扣减父容器 paddingLeft（当前为 0，防御性扣减）。
        android.view.ViewGroup parent = (android.view.ViewGroup) sortIndicator.getParent();
        int parentPaddingLeft = parent != null ? parent.getPaddingLeft() : 0;
        // N1：首帧指示条可能尚未 layout（getWidth()=0 而测量宽已就绪）→ 回退测量宽，
        // 避免按 0 宽扣减导致指示条右偏半宽。
        int indicatorWidth = sortIndicator.getWidth() > 0
                ? sortIndicator.getWidth() : sortIndicator.getMeasuredWidth();
        int leftMargin = computeIndicatorLeft(filterRow.getLeft(), parentPaddingLeft,
                chip.getLeft(), chip.getWidth(), indicatorWidth);
        android.widget.FrameLayout.LayoutParams lp = (android.widget.FrameLayout.LayoutParams) rawLp;
        if (lp.leftMargin != leftMargin) {
            lp.leftMargin = leftMargin;
            sortIndicator.setLayoutParams(lp);
        }
    }

    /** 指示条定位纯计算（reviewer-50 N7，零 Android 依赖）：指示条中心对准选中 chip
     *  中心，返回指示条 leftMargin（相对父容器内容区）。
     *
     *  <p>公式：leftMargin = rowLeft + chipLeft + chipWidth/2 - indicatorWidth/2
     *  - rowPaddingLeft。舍入与原 float 实现 Math.round(x)=floor(x+0.5) 一致：
     *  chipWidth/indicatorWidth 奇数产生 .5 分数向上舍入，偶数精确；≤0 宽防御按 0。
     *
     *  @param rowLeft        过滤行在结果区内的左缘（filterRow.getLeft()，已含父容器 padding 偏移）
     *  @param rowPaddingLeft 行/指示条宿主容器（结果区 FrameLayout）左 padding（当前 0，防御扣减）
     *  @param chipLeft       选中 chip 在行内的左缘（chip.getLeft()）
     *  @param chipWidth      选中 chip 宽（chip.getWidth()，≤0 按 0）
     *  @param indicatorWidth 指示条宽（未布局回退测量宽；≤0 按 0，避免负宽右偏）
     *  @return leftMargin；long 中间计算防溢出，超出 int 范围时饱和于边界。
     */
    static int computeIndicatorLeft(int rowLeft, int rowPaddingLeft, int chipLeft,
                                    int chipWidth, int indicatorWidth) {
        int cw = Math.max(chipWidth, 0);
        int iw = Math.max(indicatorWidth, 0);
        // floor(base + (cw - iw)/2 + 0.5) = base + floor((cw - iw + 1)/2)，
        // base = rowLeft + chipLeft - rowPaddingLeft（与 Math.round 的 floor(x+0.5) 同口径）。
        long base = (long) rowLeft + chipLeft - rowPaddingLeft;
        long result = base + Math.floorDiv(cw - iw + 1, 2);
        return (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, result));
    }

    // ---------------------------------------------------------------- 默认页（rec_words）/ 历史 / 手机搜索

    /** 官方 SearchDefaultFragment.V1/V1 keyWordFrom 映射（3710-3726）：
     *  hotwords→"hotword"、hot_guess→"hot_guess"、history→"history"；
     *  另按 repo/d.smali reportType=SUGGEST_SEARCH_TYPE 补 suggest→"suggest"。 */
    static String keywordFromForSource(int source) {
        switch (source) {
            case MiddleAdapter.SOURCE_HOT:
                return "hotword";
            case MiddleAdapter.SOURCE_HISTORY:
                return "history";
            case MiddleAdapter.SOURCE_SUGGEST:
                return "suggest";
            case MiddleAdapter.SOURCE_GUESS:
            case MiddleAdapter.SOURCE_HOT_UPPER:
            case MiddleAdapter.SOURCE_RANK:
            default:
                return "hot_guess";
        }
    }

    /** 收集 /x/tv/suggest 响应元数据到官方 SearchCache 等价映射（sugFromMap/itemTypeMap/
     *  itemIdMap，key=展示词），返回可展示的联想词列表（排除当前输入词、去重）。
     *  纯函数：可单测元数据→后续搜索参数链路。 */
    static List<String> collectSuggestMetadata(BiliClient.TvSuggestResult result,
                                               String typedKeyword,
                                               Map<String, String> itemTypeMap,
                                               Map<String, String> itemIdMap,
                                               Map<String, String> sugFromMap) {
        List<String> words = new ArrayList<>();
        if (result == null) {
            return words;
        }
        String typed = typedKeyword == null ? "" : typedKeyword;
        for (BiliClient.TvSuggestItem item : result.items) {
            if (item == null) {
                continue;
            }
            String w = item.word();
            if (w == null || w.trim().isEmpty()) {
                continue;
            }
            if (itemTypeMap != null && item.itemType != null && !item.itemType.isEmpty()) {
                itemTypeMap.put(w, item.itemType);
            }
            if (itemIdMap != null && item.itemId != null && !item.itemId.isEmpty()) {
                itemIdMap.put(w, item.itemId);
            }
            if (sugFromMap != null && item.sugFrom != null && !item.sugFrom.isEmpty()) {
                sugFromMap.put(w, item.sugFrom);
            }
            if (!w.equals(typed) && !words.contains(w)) {
                words.add(w);
            }
        }
        return words;
    }

    /** 词条点击（官方 SearchDefaultFragment.V1 点击项 → 填入并搜索）。
     *  sug_index 取官方点击项真实位置（SearchDefaultFragment.E2 传 adapter position；
     *  非词条提交默认 -1，官方 SearchActivity.w1 默认 p5=-1）。 */
    private void onSuggestClick(String word, int source, int sugIndex) {
        if (TextUtils.isEmpty(word)) {
            return;
        }
        String typed = keyword.toString().trim();
        pendingKeywordFrom = keywordFromForSource(source);
        pendingTerm = (source == MiddleAdapter.SOURCE_GUESS
                || source == MiddleAdapter.SOURCE_SUGGEST) ? typed : "";
        pendingSugIndex = sugIndex;
        keyword.setLength(0);
        keyword.append(word);
        setKeywordText(keyword.toString());
        pendingSubmitFocus = true; // focus-nav-fix D8：结果到达后焦点送进结果网格
        doSearchInternal(true);
    }

    /** 中列重建：区块顺序按 rec_words.order（historys/hot_guess/hotwords…）。
     *  官方无「查看全部/收起」自造行，也无静态榜单入口；无数据区块隐藏。 */
    private void rebuildSuggestRows() {
        List<MiddleAdapter.Row> rows = new ArrayList<>();
        List<String> order = sectionOrder.isEmpty()
                ? java.util.Arrays.asList("historys", "hot_guess", "hotwords",
                "hot_uppers", "rank")
                : sectionOrder;
        for (String sec : order) {
            if (sec == null) {
                continue;
            }
            if (sec.contains("historys")) {
                boolean hasSuggestHistory = !TextUtils.isEmpty(keyword.toString().trim())
                        && !suggestHistoryWords.isEmpty();
                List<String> hist = hasSuggestHistory ? suggestHistoryWords
                        : (!recHistoryWords.isEmpty() ? recHistoryWords : historyWords);
                if (!hist.isEmpty()) {
                    String title = hasSuggestHistory && !TextUtils.isEmpty(suggestHistoryTitle)
                            ? suggestHistoryTitle
                            : (!recHistoryWords.isEmpty() && !TextUtils.isEmpty(recHistoryTitle)
                            ? recHistoryTitle : getString(R.string.title_search_history));
                    rows.add(MiddleAdapter.Row.header(title, !hasSuggestHistory));
                    for (String w : hist) {
                        rows.add(MiddleAdapter.Row.item(w, MiddleAdapter.SOURCE_HISTORY,
                                rows.size()));
                    }
                }
            } else if (sec.contains("hot_guess") || sec.contains("guess")) {
                if (!guessWords.isEmpty()) {
                    rows.add(MiddleAdapter.Row.header(
                            TextUtils.isEmpty(guessTitle)
                                    ? getString(R.string.search_guess_title) : guessTitle, false));
                    for (String w : guessWords) {
                        rows.add(MiddleAdapter.Row.item(w, guessSource, rows.size()));
                    }
                }
            } else if (sec.contains("hotwords")) {
                if (!trendingAll.isEmpty()) {
                    // 官方 defaults/e.l 用本地 title_hot_search（大家都在搜），不采用
                    // 服务端 hotwords.title（响应里为「热门搜索」）。
                    rows.add(MiddleAdapter.Row.header(
                            getString(R.string.title_hot_search), false));
                    for (String w : trendingAll) {
                        rows.add(MiddleAdapter.Row.item(w, MiddleAdapter.SOURCE_HOT,
                                rows.size()));
                    }
                }
            } else if (sec.contains("hot_uppers") || sec.contains("hot_upper")) {
                if (!hotUpperWords.isEmpty()) {
                    rows.add(MiddleAdapter.Row.header(
                            getString(R.string.title_hot_search_up), false));
                    for (String w : hotUpperWords) {
                        rows.add(MiddleAdapter.Row.item(w, MiddleAdapter.SOURCE_HOT_UPPER,
                                rows.size()));
                    }
                }
            } else if (sec.contains("rank")) {
                if (!rankCategories.isEmpty()) {
                    String title = TextUtils.isEmpty(rankTitle)
                            ? getString(R.string.search_rank_title) : rankTitle;
                    rows.add(MiddleAdapter.Row.header(title, false));
                    for (String w : rankCategories) {
                        rows.add(MiddleAdapter.Row.item(w, MiddleAdapter.SOURCE_RANK,
                                rows.size()));
                    }
                }
            }
        }
        middleAdapter.setRows(rows);
    }

    /** 默认页 rec_words（SearchApiService.getRecommendData）：history_items 携带本地前 20 条；
     *  响应 order 决定区块顺序，hotwords/hot_guess 提供真实推荐词；错误按空态（仅保留本地历史）。 */
    private void fetchDefaultRecommend() {
        final String history = historyItemsParam(historyWords);
        HomeFetchGate.run(() -> BiliClient.fetchTvRecommendWords(
                history, accessKeyOrEmpty(), searchTrace, "", "", 0, "",
                new BiliClient.Callback<String>() {
                    @Override
                    public void onSuccess(String text) {
                        try {
                            JsonObject root = JsonParser.parseString(text).getAsJsonObject();
                            JsonElement code = root.get("code");
                            if (code == null || code.getAsInt() != 0) {
                                Log.w("SearchActivity", "rec_words code="
                                        + (code == null ? "null" : code.getAsInt()));
                                rebuildSuggestRows();
                                return;
                            }
                            JsonObject data = childObject(root, "data");
                            if (data == null) {
                                rebuildSuggestRows();
                                return;
                            }
                            applyRecommendData(data);
                        } catch (RuntimeException e) {
                            Log.w("SearchActivity", "rec_words parse failed", e);
                            rebuildSuggestRows();
                        }
                    }

                    @Override
                    public void onError(String reason) {
                        Log.w("SearchActivity", "rec_words unavailable: " + reason);
                        rebuildSuggestRows();
                    }
                }));
    }

    /** rec_words 响应解析结果（官方 BiliRecommendResult：order + historys/hot_guess/
     *  hotwords/hot_uppers/rank + hot_guess/hotwords.search_trace）。 */
    static final class ParsedRecommend {
        final List<String> order = new ArrayList<>();
        String historyTitle = "";
        final List<String> historyList = new ArrayList<>();
        String guessTitle = "";
        final List<String> guessList = new ArrayList<>();
        final List<String> hotwords = new ArrayList<>();
        final List<String> hotUppers = new ArrayList<>();
        String rankTitle = "";
        final List<String> rankCategories = new ArrayList<>();
        String trace = "";
    }

    /** 纯函数解析 rec_words data（不丢失服务端区块数据；空区块由 rebuild 隐藏）。 */
    static ParsedRecommend parseRecommendData(JsonObject data) {
        ParsedRecommend out = new ParsedRecommend();
        if (data == null) {
            return out;
        }
        JsonElement orderEl = data.get("order");
        if (orderEl != null) {
            if (orderEl.isJsonArray()) {
                for (JsonElement el : orderEl.getAsJsonArray()) {
                    if (el != null && el.isJsonPrimitive()) {
                        out.order.add(el.getAsString());
                    }
                }
            } else if (orderEl.isJsonPrimitive()) {
                for (String s : orderEl.getAsString().split(",")) {
                    if (!s.trim().isEmpty()) {
                        out.order.add(s.trim());
                    }
                }
            }
        }
        JsonObject history = childObject(data, "historys");
        if (history != null) {
            out.historyTitle = str(history, "title");
            JsonElement list = history.get("list");
            if (list != null && list.isJsonArray()) {
                for (JsonElement el : list.getAsJsonArray()) {
                    String w = extractKeyword(el);
                    if (w != null && !w.isEmpty()) {
                        out.historyList.add(w);
                    }
                }
            }
        }
        JsonObject hot = childObject(data, "hotwords");
        if (hot != null) {
            JsonElement list = hot.get("list");
            if (list != null && list.isJsonArray()) {
                for (JsonElement el : list.getAsJsonArray()) {
                    String w = extractKeyword(el);
                    if (w != null && !w.isEmpty()) {
                        out.hotwords.add(w);
                    }
                }
            }
            String t = str(hot, "search_trace");
            if (t != null && !t.isEmpty()) {
                out.trace = t;
            }
        }
        JsonObject guess = childObject(data, "hot_guess");
        if (guess != null) {
            if (guess.has("title") && guess.get("title").isJsonPrimitive()) {
                out.guessTitle = guess.get("title").getAsString();
            }
            JsonElement list = guess.get("list");
            if (list != null && list.isJsonArray()) {
                for (JsonElement el : list.getAsJsonArray()) {
                    String w = extractKeyword(el);
                    if (w != null && !w.isEmpty()) {
                        out.guessList.add(w);
                    }
                }
            }
            if (out.trace == null || out.trace.isEmpty()) {
                String t = str(guess, "search_trace");
                if (t != null && !t.isEmpty()) {
                    out.trace = t;
                }
            }
        }
        JsonObject uppers = childObject(data, "hot_uppers");
        if (uppers != null) {
            JsonElement list = uppers.get("list");
            if (list != null && list.isJsonArray()) {
                for (JsonElement el : list.getAsJsonArray()) {
                    String w = extractUpperName(el);
                    if (w != null && !w.isEmpty()) {
                        out.hotUppers.add(w);
                    }
                }
            }
        }
        JsonObject rank = childObject(data, "rank");
        if (rank != null) {
            out.rankTitle = str(rank, "title");
            JsonElement list = rank.get("list");
            if (list != null && list.isJsonArray()) {
                for (JsonElement el : list.getAsJsonArray()) {
                    String w = extractRankCategory(el);
                    if (w != null && !w.isEmpty()) {
                        out.rankCategories.add(w);
                    }
                }
            }
        }
        if (out.trace == null || out.trace.isEmpty()) {
            out.trace = str(data, "search_trace");
        }
        return out;
    }

    private static String extractUpperName(JsonElement el) {
        if (el == null) {
            return "";
        }
        if (el.isJsonPrimitive()) {
            String s = el.getAsString();
            return s == null ? "" : s.trim();
        }
        if (!el.isJsonObject()) {
            return "";
        }
        JsonObject o = el.getAsJsonObject();
        String w = extractKeyword(o);
        if (!w.isEmpty()) {
            return w;
        }
        for (String k : new String[]{"uname", "up_name", "upper_name"}) {
            w = str(o, k);
            if (!w.isEmpty()) {
                return w;
            }
        }
        JsonObject extras = childObject(o, "extra");
        if (extras != null) {
            w = extractKeyword(extras);
            if (!w.isEmpty()) {
                return w;
            }
        }
        JsonObject uploader = childObject(o, "uploader");
        if (uploader != null) {
            w = str(uploader, "up_name");
            if (!w.isEmpty()) {
                return w;
            }
        }
        return "";
    }

    private static String extractRankCategory(JsonElement el) {
        if (el == null) {
            return "";
        }
        if (el.isJsonPrimitive()) {
            String s = el.getAsString();
            return s == null ? "" : s.trim();
        }
        if (!el.isJsonObject()) {
            return "";
        }
        String t = str(el.getAsJsonObject(), "title");
        if (!t.isEmpty()) {
            return t;
        }
        return extractKeyword(el);
    }

    private void applyRecommendData(JsonObject data) {
        ParsedRecommend p = parseRecommendData(data);
        sectionOrder.clear();
        sectionOrder.addAll(p.order);
        recHistoryTitle = p.historyTitle == null ? "" : p.historyTitle;
        recHistoryWords.clear();
        recHistoryWords.addAll(p.historyList);
        guessTitle = p.guessTitle;
        initialGuessWords.clear();
        for (String w : p.guessList) {
            if (initialGuessWords.size() >= SUGGEST_MAX_WORDS) {
                break;
            }
            initialGuessWords.add(w);
        }
        trendingAll.clear();
        for (String w : p.hotwords) {
            if (trendingAll.size() >= HOT_MAX_WORDS) {
                break;
            }
            trendingAll.add(w);
        }
        hotUpperWords.clear();
        hotUpperWords.addAll(p.hotUppers);
        rankTitle = p.rankTitle;
        rankCategories.clear();
        rankCategories.addAll(p.rankCategories);
        if (!TextUtils.isEmpty(p.trace)) {
            searchTrace = p.trace;
        }
        if (TextUtils.isEmpty(keyword.toString().trim())) {
            guessWords.clear();
            guessWords.addAll(initialGuessWords);
            guessSource = MiddleAdapter.SOURCE_GUESS;
        }
        rebuildSuggestRows();
    }

    private static String extractKeyword(JsonElement el) {
        if (el == null) {
            return "";
        }
        if (el.isJsonPrimitive()) {
            String s = el.getAsString();
            return s == null ? "" : s.trim();
        }
        if (!el.isJsonObject()) {
            return "";
        }
        JsonObject o = el.getAsJsonObject();
        for (String k : new String[]{"mKeyword", "keyword", "word", "value", "name", "title"}) {
            JsonElement v = o.get(k);
            if (v != null && v.isJsonPrimitive()) {
                String s = v.getAsString();
                if (s != null && !s.trim().isEmpty()) {
                    return s.trim();
                }
            }
        }
        return "";
    }

    // ---- 搜索历史（官方 SearchRecentSuggestions 本地持久化等价：上限 20、最新在前） ----

    /** 官方 HistoryQueryImpl：前 20 条以 "," 拼接为 history_items（纯函数，可单测）。 */
    static String historyItemsParam(List<String> items) {
        if (items == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (String s : items) {
            if (n >= HISTORY_MAX) {
                break;
            }
            if (s == null || s.trim().isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(s.trim());
            n++;
        }
        return sb.toString();
    }

    private void loadSearchHistory() {
        historyWords.clear();
        try {
            String json = getSharedPreferences(HISTORY_PREFS, MODE_PRIVATE)
                    .getString(HISTORY_KEY, "");
            if (!TextUtils.isEmpty(json)) {
                List<String> list = SEARCH_GSON.fromJson(json,
                        new TypeToken<List<String>>() { }.getType());
                if (list != null) {
                    for (String s : list) {
                        if (historyWords.size() >= HISTORY_MAX) {
                            break;
                        }
                        if (!TextUtils.isEmpty(s) && !s.trim().isEmpty()) {
                            historyWords.add(s.trim());
                        }
                    }
                }
            }
        } catch (RuntimeException e) {
            Log.w("SearchActivity", "load search history failed", e);
        }
    }

    private void saveSearchHistory(String kw) {
        if (TextUtils.isEmpty(kw)) {
            return;
        }
        String q = kw.trim();
        if (q.isEmpty()) {
            return;
        }
        historyWords.remove(q);
        historyWords.add(0, q);
        while (historyWords.size() > HISTORY_MAX) {
            historyWords.remove(historyWords.size() - 1);
        }
        try {
            getSharedPreferences(HISTORY_PREFS, MODE_PRIVATE).edit()
                    .putString(HISTORY_KEY, SEARCH_GSON.toJson(historyWords)).apply();
        } catch (RuntimeException e) {
            Log.w("SearchActivity", "save search history failed", e);
        }
        rebuildSuggestRows();
    }

    private void clearSearchHistory() {
        historyWords.clear();
        recHistoryTitle = "";
        recHistoryWords.clear();
        suggestHistoryTitle = "";
        suggestHistoryWords.clear();
        try {
            getSharedPreferences(HISTORY_PREFS, MODE_PRIVATE).edit()
                    .remove(HISTORY_KEY).apply();
        } catch (RuntimeException e) {
            Log.w("SearchActivity", "clear search history failed", e);
        }
        rebuildSuggestRows();
        fetchDefaultRecommend();
    }

    // ---- 手机搜索面板（官方 SearchPhoneSearchPanel.kt / SearchActivity.y1 / f.smali） ----

    private static String accessKeyOrEmpty() {
        String k = TvAuthStore.accessKey();
        return k == null ? "" : k;
    }

    /** 拉取官方 TV 助手二维码（POST /x/tv/assistant/qrcode source=2）；force=OK 重试。 */
    private void fetchPhoneQr(boolean force) {
        if (!phoneMode && !force) {
            return;
        }
        if (phoneQrLoading) {
            return;
        }
        if (!force && phoneQrRequested) {
            return;
        }
        phoneQrRequested = true;
        phoneQrLoading = true;
        cancelPhoneQrExpiry();
        if (phoneQrErrorMask != null) {
            // 官方 TvAssistantQrView.j() → h()：重新加载先隐藏错误蒙层。
            phoneQrErrorMask.setVisibility(View.GONE);
        }
        // 官方 f.d()：无 scan_desc 时用本地缺省标题/副标题（按绑定态选官方缺省）。
        boolean boundNow = isTvAssistantBound();
        if (phoneTitle != null && TextUtils.isEmpty(phoneTitle.getText())) {
            phoneTitle.setText(boundNow ? R.string.search_phone_bound_title
                    : R.string.search_phone_unbound_title);
        }
        if (phoneSubtitle != null && TextUtils.isEmpty(phoneSubtitle.getText())) {
            phoneSubtitle.setText(R.string.search_phone_unbound_subtitle);
        }
        BiliClient.fetchTvAssistantQr(accessKeyOrEmpty(), new BiliClient.Callback<String>() {
            @Override
            public void onSuccess(String text) {
                phoneQrLoading = false;
                try {
                    JsonObject root = JsonParser.parseString(text).getAsJsonObject();
                    JsonObject data = childObject(root, "data");
                    if (data == null) {
                        showDefaultPhoneQrError();
                        return;
                    }
                    applyPhoneQrData(data);
                } catch (RuntimeException e) {
                    Log.w("SearchActivity", "assistant qr parse failed", e);
                    showDefaultPhoneQrError();
                }
            }

            @Override
            public void onError(String reason) {
                phoneQrLoading = false;
                Log.w("SearchActivity", "assistant qr unavailable: " + reason);
                showDefaultPhoneQrError();
            }
        });
    }

    /** 官方 f.d()(SearchPhoneSearchPanel)：解析 qr_panel.scan_guide / scan_desc +
     *  绑定态（tvassistant.b.o()）决定标题、副标题、绑定账号行与引导文案。 */
    static final class PhoneQrViewState {
        boolean bound;
        String title = "";
        String subtitle = "";
        boolean showSubtitle;
        boolean showBoundRow;
        String boundPrefix = "";
        String boundName = "";
        String boundAvatar = "";
        String captionPrefix = "";
        String captionSuffix = "";
        String captionIcon = "";
        String captionTip = "";
        boolean showCaptionTip;
        String schema = "";
        int ttlSeconds = DEFAULT_QR_TTL_SECONDS;
    }

    static PhoneQrViewState resolvePhoneQrViewState(JsonObject data, boolean bound,
                                                     String accountName, String accountAvatar,
                                                     String defaultBoundTitle,
                                                     String defaultUnboundTitle,
                                                     String defaultUnboundSubtitle,
                                                     String defaultBoundPrefix) {
        PhoneQrViewState s = new PhoneQrViewState();
        s.bound = bound;
        JsonObject qrPanel = childObject(data, "qr_panel");
        JsonObject guide = childObject(qrPanel, "scan_guide");
        if (guide != null) {
            s.captionPrefix = str(guide, "prefix_text");
            s.captionSuffix = str(guide, "suffix_text");
            s.captionIcon = str(guide, "icon_url");
            s.captionTip = str(guide, "tip");
        }
        s.showCaptionTip = !s.captionTip.isEmpty();
        s.schema = data == null ? "" : str(data, "schema");
        s.ttlSeconds = resolveQrTtlSeconds((int) jlong(data, "ttl", 0L));
        JsonObject scanDesc = childObject(data, "scan_desc");
        if (bound) {
            JsonObject bd = childObject(scanDesc, "bound");
            String title = bd == null ? "" : str(bd, "title");
            s.title = title.isEmpty() ? defaultBoundTitle : title;
            s.subtitle = "";
            s.showSubtitle = false;
            s.showBoundRow = true;
            String prefix = bd == null ? "" : str(bd, "account_label");
            s.boundPrefix = prefix.isEmpty() ? defaultBoundPrefix : prefix;
            s.boundName = accountName == null ? "" : accountName;
            s.boundAvatar = accountAvatar == null ? "" : accountAvatar;
        } else {
            JsonObject ub = childObject(scanDesc, "unbound");
            String title = ub == null ? "" : str(ub, "title");
            String subtitle = ub == null ? "" : str(ub, "subtitle");
            s.title = title.isEmpty() ? defaultUnboundTitle : title;
            s.subtitle = subtitle.isEmpty() ? defaultUnboundSubtitle : subtitle;
            s.showSubtitle = true;
            s.showBoundRow = false;
            s.boundPrefix = "";
            s.boundName = "";
            s.boundAvatar = "";
        }
        return s;
    }

    /** 官方 QrView.r(int)：ttl 秒数，<=0 回退 300 秒。 */
    static int resolveQrTtlSeconds(int ttl) {
        return ttl > 0 ? ttl : DEFAULT_QR_TTL_SECONDS;
    }

    /** 官方 tvassistant.b.o()：已登录（mid>0）且绑定 peer 的 mobileMid == 当前账号 mid。 */
    static boolean isTvAssistantBoundState(boolean loggedIn, long accountMid,
                                           long boundPeerMobileMid) {
        return loggedIn && accountMid > 0 && boundPeerMobileMid == accountMid;
    }

    private long currentAccountMid() {
        String v = AuthSession.getCookieValue("DedeUserID");
        if (TextUtils.isEmpty(v)) {
            return 0L;
        }
        try {
            return Long.parseLong(v.trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private boolean isTvAssistantBound() {
        long mid = currentAccountMid();
        boolean loggedIn = AuthSession.isLogin() && mid > 0;
        long boundMid = 0L;
        try {
            SharedPreferences sp = getSharedPreferences(TV_ASSISTANT_BIND_PREFS, MODE_PRIVATE);
            boundMid = sp.getLong(PREF_BOUND_MOBILE_MID, 0L);
        } catch (RuntimeException e) {
            Log.w("SearchActivity", "read tv assistant bind state failed", e);
        }
        return isTvAssistantBoundState(loggedIn, mid, boundMid);
    }

    static final class QrErrorState {
        boolean expired;
        String title = "";
        String desc = "";
    }

    /** 官方 TvAssistantQrView.s(b)：按 state_views 匹配 state("expired"/"load_failed")
     *  取 title/description；无匹配项回退官方缺省文案。 */
    static QrErrorState resolveQrErrorState(JsonObject data, boolean expired,
                                            String defaultExpiredTitle,
                                            String defaultLoadFailedTitle,
                                            String defaultRetry) {
        QrErrorState out = new QrErrorState();
        out.expired = expired;
        String want = expired ? "expired" : "load_failed";
        JsonObject matched = null;
        JsonObject qrPanel = childObject(data, "qr_panel");
        JsonElement sv = qrPanel == null ? null : qrPanel.get("state_views");
        if (sv != null && sv.isJsonArray()) {
            for (JsonElement el : sv.getAsJsonArray()) {
                if (el == null || !el.isJsonObject()) {
                    continue;
                }
                JsonObject o = el.getAsJsonObject();
                if (want.equals(str(o, "state"))) {
                    matched = o;
                    break;
                }
            }
        }
        if (matched != null) {
            out.title = str(matched, "title");
            out.desc = str(matched, "description");
        } else {
            out.title = expired ? defaultExpiredTitle : defaultLoadFailedTitle;
            out.desc = defaultRetry;
        }
        return out;
    }

    private void showDefaultPhoneQrError() {
        showPhoneQrError(getString(R.string.tv_assistant_qr_load_failed_tips),
                getString(R.string.tv_assistant_qr_retry_tips));
    }

    private void applyPhoneQrData(JsonObject data) {
        boolean bound = isTvAssistantBound();
        String accountName = AuthSession.uname();
        String accountAvatar = AuthSession.face();
        PhoneQrViewState s = resolvePhoneQrViewState(data, bound, accountName, accountAvatar,
                getString(R.string.search_phone_bound_title),
                getString(R.string.search_phone_unbound_title),
                getString(R.string.search_phone_unbound_subtitle),
                getString(R.string.search_phone_bound_prefix));
        cancelPhoneQrExpiry();
        lastPhoneQrData = data;
        if (phoneQrCaptionPrefix != null) {
            phoneQrCaptionPrefix.setText(s.captionPrefix);
        }
        if (phoneQrCaptionSuffix != null) {
            phoneQrCaptionSuffix.setText(s.captionSuffix);
        }
        if (phoneQrCaptionTip != null) {
            if (s.showCaptionTip) {
                phoneQrCaptionTip.setText(s.captionTip);
                phoneQrCaptionTip.setVisibility(View.VISIBLE);
            } else {
                phoneQrCaptionTip.setText("");
                phoneQrCaptionTip.setVisibility(View.GONE);
            }
        }
        if (phoneQrCaptionIcon != null) {
            if (!s.captionIcon.isEmpty()) {
                Glide.with(this).load(s.captionIcon).into(phoneQrCaptionIcon);
                phoneQrCaptionIcon.setVisibility(View.VISIBLE);
            } else {
                phoneQrCaptionIcon.setVisibility(View.GONE);
            }
        }
        if (phoneTitle != null) {
            phoneTitle.setText(s.title);
        }
        if (phoneSubtitle != null) {
            if (s.showSubtitle) {
                phoneSubtitle.setText(s.subtitle);
                phoneSubtitle.setVisibility(View.VISIBLE);
            } else {
                phoneSubtitle.setText("");
                phoneSubtitle.setVisibility(View.GONE);
            }
        }
        if (phoneBoundRow != null) {
            phoneBoundRow.setVisibility(s.showBoundRow ? View.VISIBLE : View.GONE);
        }
        if (phoneBoundPrefix != null) {
            phoneBoundPrefix.setText(s.boundPrefix);
        }
        if (phoneBoundName != null) {
            phoneBoundName.setText(s.boundName);
        }
        if (phoneBoundAvatar != null) {
            if (s.showBoundRow && !TextUtils.isEmpty(s.boundAvatar)) {
                Glide.with(this).load(s.boundAvatar).into(phoneBoundAvatar);
            } else {
                phoneBoundAvatar.setImageDrawable(null);
            }
        }
        if (!s.schema.isEmpty()) {
            Bitmap bmp = makeQrBitmap(s.schema, 512);
            if (bmp != null && phoneQrImage != null) {
                phoneQrImage.setImageBitmap(bmp);
                if (phoneQrErrorMask != null) {
                    phoneQrErrorMask.setVisibility(View.GONE);
                }
                phoneQrFailed = false;
                schedulePhoneQrExpiry(s.ttlSeconds);
                return;
            }
        }
        showPhoneQrErrorFor(data, false);
    }

    private void showPhoneQrError(String title, String desc) {
        showPhoneQrError(title, desc, false);
    }

    private void showPhoneQrError(String title, String desc, boolean expired) {
        phoneQrFailed = true;
        if (phoneQrErrorMask != null) {
            phoneQrErrorMask.setVisibility(View.VISIBLE);
        }
        if (phoneQrErrorIcon != null) {
            phoneQrErrorIcon.setVisibility(View.VISIBLE);
        }
        if (phoneQrErrorText != null) {
            phoneQrErrorText.setText(title);
        }
        if (phoneQrRetryText != null) {
            phoneQrRetryText.setText(desc);
        }
        // 官方 QrView.s()：错误态可见且宿主可见时把焦点交给错误视图；本端面板
        // blocksDescendants + f.smali setFocusable(false) → 焦点落模式 tab（OK 重试）。
        if (phoneMode && phoneTab != null) {
            View focused = getCurrentFocus();
            if (focused == null || !isViewInside(focused, phoneTab)) {
                requestFocusForPlace(phoneTab);
            }
        }
    }

    private void showPhoneQrErrorFor(JsonObject data, boolean expired) {
        QrErrorState es = resolveQrErrorState(data, expired,
                getString(R.string.tv_assistant_qr_error_tips),
                getString(R.string.tv_assistant_qr_load_failed_tips),
                getString(R.string.tv_assistant_qr_retry_tips));
        showPhoneQrError(es.title, es.desc, expired);
    }

    /** 官方 QrView.r(int)：二维码加载成功后按 ttl 秒（<=0 回退 300s）触发过期态。 */
    private void schedulePhoneQrExpiry(int ttlSeconds) {
        cancelPhoneQrExpiry();
        phoneQrTtlSeconds = resolveQrTtlSeconds(ttlSeconds);
        phoneQrExpireRunnable = new Runnable() {
            @Override
            public void run() {
                phoneQrExpireRunnable = null;
                showPhoneQrErrorFor(lastPhoneQrData, true);
            }
        };
        phoneQrHandler.postDelayed(phoneQrExpireRunnable, phoneQrTtlSeconds * 1000L);
    }

    private void cancelPhoneQrExpiry() {
        if (phoneQrExpireRunnable != null) {
            phoneQrHandler.removeCallbacks(phoneQrExpireRunnable);
            phoneQrExpireRunnable = null;
        }
    }

    @Override
    protected void onDestroy() {
        cancelPhoneQrExpiry();
        if (suggestHandler != null) {
            suggestHandler.removeCallbacksAndMessages(null);
        }
        super.onDestroy();
    }

    /** 官方 TvAssistantQrView.k → TvUtilsKt.getQrCodeBitmap（本地 ZXing 渲染 schema）。 */
    private static Bitmap makeQrBitmap(String content, int sizePx) {
        if (TextUtils.isEmpty(content) || sizePx <= 0) {
            return null;
        }
        try {
            Map<com.google.zxing.EncodeHintType, Object> hints = new HashMap<>();
            hints.put(com.google.zxing.EncodeHintType.CHARACTER_SET, "UTF-8");
            hints.put(com.google.zxing.EncodeHintType.ERROR_CORRECTION,
                    ErrorCorrectionLevel.M);
            hints.put(com.google.zxing.EncodeHintType.MARGIN, 1);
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
        } catch (Exception e) {
            Log.w("SearchActivity", "qr bitmap render failed", e);
            return null;
        }
    }

    /** 词条截断+去空+trim → 数组（缓存载体）。 */
    private static String[] capWords(List<String> words, int max) {
        List<String> out = new ArrayList<>();
        if (words != null) {
            for (String w : words) {
                if (out.size() >= max) {
                    break;
                }
                if (!TextUtils.isEmpty(w)) {
                    out.add(w.trim());
                }
            }
        }
        return out.toArray(new String[0]);
    }

    /** 词条缓存（5min TTL，主线程访问）。 */
    private static class CachedWords {
        final String[] words;
        final long at;
        final String historyTitle;
        final String[] historyWords;

        CachedWords(String[] words, String historyTitle, String[] historyWords) {
            this.words = words;
            this.at = System.currentTimeMillis();
            this.historyTitle = historyTitle == null ? "" : historyTitle;
            this.historyWords = historyWords == null ? new String[0] : historyWords;
        }

        boolean fresh() {
            return System.currentTimeMillis() - at < CACHE_TTL_MS;
        }
    }

    private static final java.util.LinkedHashMap<String, CachedWords> SUGGEST_CACHE =
            new java.util.LinkedHashMap<String, CachedWords>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<String, CachedWords> eldest) {
                    return size() > SUGGEST_CACHE_MAX;
                }
            };

    // ---------------------------------------------------------------- fix-search2 输入联想

    /**
     * 输入变化（追加/退格）→ 防抖触发「猜你想搜」联想拉取。
     * 清空输入不拉取（直接清列）；词条点击填入不经此路径（避免重复请求）。
     */
    private void scheduleSuggestFetch() {
        if (pendingSuggest != null) {
            suggestHandler.removeCallbacks(pendingSuggest);
        }
        pendingSuggest = new Runnable() {
            @Override
            public void run() {
                pendingSuggest = null;
                fetchSuggestForKeyword(keyword.toString().trim());
            }
        };
        suggestHandler.postDelayed(pendingSuggest, SUGGEST_DEBOUNCE_MS);
    }

    /** 「猜你想搜」：缓存命中直接展示；否则门控请求；失败保持现有词条（不弹错误文案）。 */
    private void fetchSuggestForKeyword(final String kw) {
        if (TextUtils.isEmpty(kw)) {
            guessWords.clear();
            guessWords.addAll(initialGuessWords); // rec_words hot_guess 初始态
            guessSource = MiddleAdapter.SOURCE_GUESS;
            suggestHistoryTitle = "";
            suggestHistoryWords.clear();
            rebuildSuggestRows();
            return;
        }
        CachedWords cached = SUGGEST_CACHE.get(kw);
        if (cached != null && cached.fresh()) {
            suggestHistoryTitle = cached.historyTitle;
            suggestHistoryWords.clear();
            suggestHistoryWords.addAll(java.util.Arrays.asList(cached.historyWords));
            setGuessWords(cached.words, kw, MiddleAdapter.SOURCE_SUGGEST);
            return;
        }
        HomeFetchGate.run(new Runnable() {
            @Override
            public void run() {
                suggestRequests++;
                final int reqNo = suggestRequests;
                BiliClient.fetchTvSuggest(kw, searchTrace, historyItemsParam(historyWords),
                        accessKeyOrEmpty(), new BiliClient.Callback<BiliClient.TvSuggestResult>() {
                    @Override
                    public void onSuccess(BiliClient.TvSuggestResult result) {
                        if (result == null) {
                            return;
                        }
                        if (!TextUtils.isEmpty(result.searchTrace)) {
                            searchTrace = result.searchTrace;
                        }
                        List<String> words = collectSuggestMetadata(result, kw,
                                sugItemTypeByWord, sugItemIdByWord, sugFromByWord);
                        suggestHistoryTitle = result.historyTitle == null
                                ? "" : result.historyTitle;
                        suggestHistoryWords.clear();
                        suggestHistoryWords.addAll(result.historyList);
                        String[] arr = capWords(words, SUGGEST_MAX_WORDS);
                        SUGGEST_CACHE.put(kw, new CachedWords(arr, result.historyTitle,
                                result.historyList.toArray(new String[0])));
                        setGuessWords(arr, kw, MiddleAdapter.SOURCE_SUGGEST);
                        android.util.Log.i("SearchActivity",
                                "suggest ok kw=" + kw + " n=" + arr.length + " req#" + reqNo);
                    }

                    @Override
                    public void onError(String reason) {
                        // 风控/接口不可用：保持现有词条（含此前搜索 suggest_keyword），不弹错误文案。
                        // BiliClient.fetchTvSuggest 对坏 JSON/code!=0 已统一走 onError（不伪装成功）。
                        android.util.Log.w("SearchActivity",
                                "suggest unavailable kw=" + kw + ": " + reason + " req#" + reqNo);
                    }
                });
            }
        });
    }

    /** 联想词条 → 猜你想搜列（排除与当前输入相同的词；空列仅余列头=官方空态）。 */
    private void setGuessWords(String[] words, String kw, int source) {
        guessWords.clear();
        guessSource = source;
        if (words != null) {
            for (String w : words) {
                if (guessWords.size() >= SUGGEST_MAX_WORDS) {
                    break;
                }
                if (!TextUtils.isEmpty(w) && !w.trim().equals(kw)) {
                    guessWords.add(w.trim());
                }
            }
        }
        rebuildSuggestRows();
    }

    // ---------------------------------------------------------------- 输入

    /**
     * fix-search-ime：程序化写输入框的唯一入口（自绘键盘 appendChar/backspace、清空
     * clearKeyword、联想词 onSuggestClick）。setText 期间置重入守卫，令 TextWatcher 的
     * afterTextChanged 跳过反向同步——keyword 已由调用方更新，守卫确保同一字符不会被
     * 二次写入（字符不重复的自证点）。
     */
    private void setKeywordText(String text) {
        syncingKeywordEdit = true;
        try {
            keywordEdit.setText(text);
        } finally {
            syncingKeywordEdit = false;
        }
    }

    private void appendChar(char c) {
        if (keyword.length() >= MAX_KEYWORD_LEN) {
            return;
        }
        keyword.append(c);
        setKeywordText(keyword.toString());
        scheduleSuggestFetch();
    }

    private void backspace() {
        if (keyword.length() == 0) {
            return;
        }
        keyword.deleteCharAt(keyword.length() - 1);
        setKeywordText(keyword.toString());
        scheduleSuggestFetch();
    }

    private void clearKeyword() {
        keyword.setLength(0);
        setKeywordText("");
        // 清空不拉联想：取消待决防抖并清猜你想搜列（热门搜索列保留）。
        if (pendingSuggest != null) {
            suggestHandler.removeCallbacks(pendingSuggest);
            pendingSuggest = null;
        }
        guessWords.clear();
        guessWords.addAll(initialGuessWords);
        guessSource = MiddleAdapter.SOURCE_GUESS;
        suggestHistoryTitle = "";
        suggestHistoryWords.clear();
        rebuildSuggestRows();
    }

    /** 硬件键盘接管：字符输入/退格/回车搜索（屏幕键盘无搜索键，官方亦然）。
     *  fix-search-uppercase：字符按原始大小写追加，不再强制大写——BV 号大小写敏感
     *  （BV1xx...），全大写 BV 号必然搜不到结果。 */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            int code = event.getKeyCode();
            if (code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                doSearch();
                return true;
            }
            if (code == KeyEvent.KEYCODE_DEL) {
                backspace();
                return true;
            }
            char c = (char) event.getUnicodeChar();
            if (Character.isLetterOrDigit(c)) {
                // fix-search-uppercase：原样保留 getUnicodeChar 的大小写（Shift 组合键仍可打出大写）。
                // 旧实现 Character.toUpperCase(c) 是为对齐自绘键盘的全大写视觉，但 BV 号大小写
                // 敏感 → 大写 BV 号搜索必败；中英关键词搜索对大小写不敏感，原样追加行为不变。
                // 显示与请求同源（keyword 单一真源），输入框所见即所搜。
                appendChar(c);
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    // ---------------------------------------------------------------- 搜索

    private void doSearch() {
        pendingKeywordFrom = "default";
        pendingTerm = "";
        pendingSugIndex = -1;
        doSearchInternal(true);
    }

    /** 搜索入口（recordHistory=true：提交新搜索时写本地历史，官方 SearchActivity.u1）。 */
    private void doSearchInternal(boolean recordHistory) {
        applyResultTabState();
        String kw = keyword.toString().trim();
        if (TextUtils.isEmpty(kw)) {
            // 空输入态：清空结果区后再显示输入提示（避免提示叠卡）。
            cards.clear();
            adapter.clearSearchInfo();
            adapter.setItems(new ArrayList<>(cards));
            showState(getString(R.string.search_none_word));
            return;
        }
        if (recordHistory) {
            saveSearchHistory(kw);
        }
        page = 0;
        numPages = 0;
        hasMore = false;
        searchSeq++;
        searching = false;
        cards.clear();
        seenResultKeys.clear();
        liveRoomIds.clear();
        liveExtByRoomId.clear();
        adapter.clearSearchInfo();
        pgcEpIds.clear();
        adapter.setItems(new ArrayList<>(cards));
        doSearchPage(1);
    }

    private void doSearchPage(final int nextPage) {
        final String kw = keyword.toString().trim();
        if (TextUtils.isEmpty(kw) || searching) {
            return;
        }
        searching = true;
        final int seq = ++searchSeq;
        final String requestedType = currentSearchType;
        final String order = currentOrder;
        final String keywordFrom = pendingKeywordFrom;
        final String term = pendingTerm;
        final int sugIndex = pendingSugIndex;
        hideState();
        showLoading(true);
        // 官方 TV 搜索（/x/tv/search/v2）：经 HomeFetchGate ≥2s 全局串行门控。
        HomeFetchGate.run(() -> fetchSearchPage(kw, nextPage, order, requestedType,
                keywordFrom, term, sugIndex, new BiliClient.Callback<JsonObject>() {
                    @Override
                    public void onSuccess(JsonObject data) {
                        if (seq != searchSeq) {
                            return; // 过期响应（用户已切 tab/排序/再搜）丢弃
                        }
                        searching = false;
                        showLoading(false);
                        applySearchData(data, nextPage, requestedType);
                        // focus-nav-fix D8：联想词提交 → 结果到达后焦点送进结果网格
                        // （仅首页；分页不动焦点）。
                        if (nextPage == 1 && pendingSubmitFocus) {
                            pendingSubmitFocus = false;
                            scheduleSubmitFocusIntoResults();
                        }
                    }

                    @Override
                    public void onError(String reason) {
                        if (seq != searchSeq) {
                            return;
                        }
                        android.util.Log.w("SearchActivity", "search page failed: " + reason);
                        searching = false;
                        showLoading(false);
                        pendingSubmitFocus = false;
                        if (cards.isEmpty()) {
                            showState(getString(R.string.loading_error));
                        } else if (nextPage > 1) {
                            // 翻页失败：保留已有结果并提示；page/hasMore 不推进 → 再次触底重试同页。
                            Toast.makeText(SearchActivity.this,
                                    getString(R.string.load_more_failed,
                                            reason == null || reason.trim().isEmpty()
                                                    ? getString(R.string.unknown_error) : reason),
                                    Toast.LENGTH_SHORT).show();
                        }
                    }
                }));
    }

    /** 官方 TV 搜索响应解析/落屏：tab_info 更新结果 tabs，result_v2 展平为卡片，
     *  pageinfo 计算分页，search_trace 作为下次请求追踪串。 */
    private void applySearchData(JsonObject data, int nextPage, String requestedType) {
        if (data == null) {
            return;
        }
        JsonElement traceEl = data.get("search_trace");
        if (traceEl != null && traceEl.isJsonPrimitive()) {
            String t = traceEl.getAsString();
            if (!TextUtils.isEmpty(t)) {
                searchTrace = t;
            }
        }
        applyTabsFromApi(data);
        if (nextPage == 1) {
            cards.clear();
            seenResultKeys.clear();
        }
        List<Models.VideoCard> converted = convertTvSearch(data);
        List<Models.VideoCard> fresh = new ArrayList<>();
        for (Models.VideoCard card : converted) {
            if (card == null) {
                continue;
            }
            String key = FeedPage.defaultItemKey(card);
            if (key == null || key.isEmpty() || seenResultKeys.add(key)) {
                fresh.add(card);
            }
        }
        if (nextPage == 1) {
            cards.addAll(fresh);
            adapter.setItems(new ArrayList<>(cards));
        } else if (!fresh.isEmpty()) {
            cards.addAll(fresh);
            adapter.addItems(fresh);
        }
        if (cards.isEmpty()) {
            showState(getString(R.string.search_result_noting));
        } else {
            hideState();
        }
        page = nextPage;
        numPages = pagesFor(childObject(data, "pageinfo"), requestedType);
        hasMore = numPages > page;
    }

    private void applyTabsFromApi(JsonObject data) {
        List<ResultTab> parsed = parseTabInfo(data.get("tab_info"));
        if (parsed.isEmpty()) {
            return;
        }
        resultTabs.clear();
        resultTabs.addAll(parsed);
        int idx = -1;
        for (int i = 0; i < resultTabs.size(); i++) {
            if (resultTabs.get(i).searchType.equals(currentSearchType)) {
                idx = i;
                break;
            }
        }
        if (idx < 0) {
            idx = 0;
            currentSearchType = resultTabs.get(0).searchType;
        }
        currentTab = idx;
        currentTabTitle = resultTabs.get(idx).title;
        applyResultTabState();
    }

    /** 官方响应 tab_info（[{search_type, name}]）→ ResultTab 列表（纯函数，可单测）。 */
    static List<ResultTab> parseTabInfo(JsonElement tabsEl) {
        List<ResultTab> parsed = new ArrayList<>();
        if (tabsEl == null || !tabsEl.isJsonArray()) {
            return parsed;
        }
        for (JsonElement el : tabsEl.getAsJsonArray()) {
            if (el == null || !el.isJsonObject()) {
                continue;
            }
            JsonObject o = el.getAsJsonObject();
            String type = str(o, "search_type");
            String title = str(o, "name");
            if (!TextUtils.isEmpty(type) && !TextUtils.isEmpty(title)) {
                parsed.add(new ResultTab(title, type));
            }
        }
        return parsed;
    }

    private void fetchSearchPage(final String kw, final int nextPage, final String order,
                                 final String searchType, final String keywordFrom,
                                 final String term, final int sugIndex,
                                 final BiliClient.Callback<JsonObject> cb) {
        String itemType = sugItemTypeByWord.get(kw);
        String itemId = sugItemIdByWord.get(kw);
        String sugFrom = "suggest".equals(keywordFrom) ? sugFromByWord.get(kw) : "";
        BiliClient.fetchTvSearch(kw, nextPage, searchType, order, keywordFrom, term,
                sugIndex, searchTrace, itemType, itemId, "", sugFrom,
                accessKeyOrEmpty(), new BiliClient.Callback<String>() {
                    @Override
                    public void onSuccess(String text) {
                        try {
                            JsonObject root = JsonParser.parseString(text).getAsJsonObject();
                            JsonElement code = root.get("code");
                            if (code == null || code.getAsInt() != 0) {
                                cb.onError("接口返回 code="
                                        + (code == null ? "null" : code.getAsInt()));
                                return;
                            }
                            JsonObject data = childObject(root, "data");
                            if (data == null) {
                                cb.onError("接口数据为空");
                                return;
                            }
                            cb.onSuccess(data);
                        } catch (RuntimeException e) {
                            Log.w("SearchActivity", "tv search parse failed", e);
                            cb.onError("响应解析失败");
                        }
                    }

                    @Override
                    public void onError(String reason) {
                        cb.onError(reason);
                    }
                });
    }

    /** 官方 result_v2[] 模块（module_type 2=影视/3=视频…）展平为现有 2 列卡片适配器。 */
    private List<Models.VideoCard> convertTvSearch(JsonObject data) {
        List<Models.VideoCard> out = new ArrayList<>();
        JsonElement modules = data.get("result_v2");
        if (modules == null || !modules.isJsonArray()) {
            return out;
        }
        for (JsonElement modEl : modules.getAsJsonArray()) {
            if (modEl == null || !modEl.isJsonObject()) {
                continue;
            }
            JsonObject mod = modEl.getAsJsonObject();
            int moduleType = (int) jlong(mod, "module_type", 0);
            JsonElement list = mod.get("list");
            if (list == null || !list.isJsonArray()) {
                continue;
            }
            for (JsonElement itEl : list.getAsJsonArray()) {
                if (itEl == null || !itEl.isJsonObject()) {
                    continue;
                }
                Models.VideoCard card = convertTvCard(itEl.getAsJsonObject(), moduleType);
                if (card != null) {
                    out.add(card);
                }
            }
        }
        return out;
    }

    // ---- 官方 AutoPlayUtils 全量卡型判定（smali_classes5/.../util/AutoPlayUtils.smali） ----

    static boolean isUgcCardType(int t) {
        return t == 1 || t == 6;
    }

    static boolean isOgvCardType(int t) {
        return t == 2 || t == 5;
    }

    static boolean isPugvCardType(int t) {
        return t == 3;
    }

    static boolean isLiveCardType(int t) {
        return t == 4 || t == 15;
    }

    static boolean isSerialCardType(int t) {
        return t == 17 || t == 18;
    }

    static boolean isIntentUgcCardType(int t) {
        return t == 11;
    }

    static boolean isIntentUpInnerUgcCardType(int t) {
        return t == 13;
    }

    /** 官方 AutoPlayUtils + SearchViewModel/searchType 分类：
     *  OGV=2/5、UGC=1/6、PUGV=3、Live=4/15、Serial=17/18、IntentUgc=11、
     *  IntentUpInnerUgc=13（其余广告/入口卡等不伪装成视频卡）。 */
    static String classifyTvCardType(int cardType, int moduleType) {
        int t = cardType;
        if (t == 0) {
            if (moduleType == 2) {
                t = 2; // module_type 2=影视(OGV)
            } else if (moduleType == 3 || moduleType == 4) {
                t = 1; // module_type 3=视频(UGC) / 4=UP主
            }
        }
        if (isOgvCardType(t)) {
            return "ogv";
        }
        if (isPugvCardType(t)) {
            return "pugv";
        }
        if (isLiveCardType(t)) {
            return "live";
        }
        if (isSerialCardType(t)) {
            return "serial";
        }
        if (isUgcCardType(t) || isIntentUgcCardType(t) || isIntentUpInnerUgcCardType(t)) {
            return "ugc";
        }
        return "unsupported";
    }

    /** 官方 Cornermark 字段（smali/.../api/Cornermark.smali）：text/cover/link/
     *  bg_color/border_color/bold/text_color/style；旧实现的 link_square 不存在。 */
    static final class SearchBadgeExt extends Models.SearchBadge {
        String textColor;
        String link;
        String borderColor;
        Integer style;
    }

    static SearchBadgeExt parseTvCornermark(JsonObject cm) {
        if (cm == null) {
            return null;
        }
        SearchBadgeExt b = new SearchBadgeExt();
        b.cornerText = str(cm, "text");
        b.cornerImage = str(cm, "cover");
        b.badgeColor = str(cm, "bg_color");
        b.textColor = str(cm, "text_color");
        b.link = str(cm, "link");
        b.borderColor = str(cm, "border_color");
        JsonElement bold = cm.get("bold");
        if (bold != null && bold.isJsonPrimitive()) {
            try {
                b.bold = bold.getAsBoolean();
            } catch (RuntimeException e) {
                // bold 非布尔时留空（缺省字重）
                Log.w("SearchActivity", "cornermark bold parse failed", e);
            }
        }
        JsonElement style = cm.get("style");
        if (style != null && style.isJsonPrimitive()) {
            try {
                b.style = style.getAsInt();
            } catch (RuntimeException e) {
                // style 非数值时留空
                Log.w("SearchActivity", "cornermark style parse failed", e);
            }
        }
        return b;
    }

    /** 单卡解析结果（纯数据；实例 convertTvCard 负责注入 adapter/缓存）。 */
    static final class TvCardMapped {
        Models.VideoCard card;
        String kind = "";
        String key = "";
        String searchInfo = "";
        SearchBadgeExt badge;
        long pgcSeasonId;
        long pgcEpId;
        long liveRoomId;
        /** 直播卡 AutoPlayCard.live_ext（仅 live 且卡片带 live_ext 时非 null）。 */
        Models.LiveExt liveExt;
    }

    /** 官方 AutoPlayCard 搜索项解析（纯函数，可单测）：OGV(2/5)+PUGV(3)+Serial(17/18)
     *  → PGC/剧集卡（card_id=season/serial，auto_play.cid_list[0].video_id=首集 ep）；
     *  UGC(1/6)/IntentUgc(11)/IntentUpInnerUgc(13) → aid→bvid 视频卡；
     *  Live(4/15) → 直播房卡（cid=room_id，由 playVideo 路由直播播放）。
     *  角标按官方 Cornermark 字段（cover/link/text/bg_color/bold/text_color）。 */
    static TvCardMapped mapTvCard(JsonObject item, int moduleType) {
        if (item == null) {
            return null;
        }
        int cardType = (int) jlong(item, "card_type", 0);
        String kind = classifyTvCardType(cardType, moduleType);
        if ("unsupported".equals(kind)) {
            return null;
        }
        String title = cleanTitle(str(item, "title"));
        if (title == null || title.isEmpty()) {
            return null;
        }
        String cover = str(item, "horizontal_url");
        if (cover == null || cover.isEmpty()) {
            cover = str(item, "vertical_url");
        }
        TvCardMapped out = new TvCardMapped();
        out.kind = kind;
        Models.VideoCard c = new Models.VideoCard();
        c.title = title;
        c.pic = cover;
        c.owner = new Models.Owner();
        c.stat = new Models.Stat();
        out.card = c;
        JsonObject auto = childObject(item, "auto_play");
        JsonObject firstCid = firstCidItem(auto);
        if ("ogv".equals(kind) || "pugv".equals(kind) || "serial".equals(kind)) {
            long seasonId = jlong(item, "card_id", 0);
            if (seasonId <= 0) {
                return null;
            }
            c.bvid = "";
            c.cid = seasonId;
            c.duration = 0;
            out.key = "cid:" + seasonId;
            String info = str(item, "subtitle2");
            if ((info == null || info.isEmpty()) && "serial".equals(kind)) {
                JsonObject serialExt = childObject(item, "serial_ext");
                if (serialExt != null) {
                    info = str(serialExt, "serial_title");
                }
            }
            if (info == null || info.isEmpty()) {
                info = firstLabelText(item);
            }
            out.searchInfo = info;
            long epId = jlong(firstCid, "video_id", 0);
            if (epId > 0) {
                out.pgcSeasonId = seasonId;
                out.pgcEpId = epId;
            }
        } else if ("live".equals(kind)) {
            long roomId = jlong(item, "card_id", 0);
            if (roomId <= 0) {
                return null;
            }
            c.bvid = "";
            c.cid = roomId;
            c.duration = 0;
            out.key = "cid:" + roomId;
            out.liveRoomId = roomId;
            JsonObject liveExt = childObject(item, "live_ext");
            if (liveExt != null) {
                // 官方 AutoPlayCard.live_ext（LiveExt.smali:53-56/125-128）：
                // 保留两字段供 playVideo 透传；缺失键归一 null（空值过滤见
                // liveExtrasFor）。str() 对缺失键返回 ""，此处显式转 null。
                Models.LiveExt ext = new Models.LiveExt();
                String chatTitle = str(liveExt, "chat_title");
                ext.chat_title = chatTitle.trim().isEmpty() ? null : chatTitle;
                String popularity = str(liveExt, "popularity_text");
                ext.popularity_text = popularity.trim().isEmpty() ? null : popularity;
                out.liveExt = ext;
            }
            String info = str(item, "subtitle2");
            if (info == null || info.isEmpty()) {
                info = firstLabelText(item);
            }
            if ((info == null || info.isEmpty()) && liveExt != null) {
                info = str(liveExt, "popularity_text");
            }
            out.searchInfo = info;
        } else {
            long aid = jlong(item, "card_id", 0);
            String bvid = aidToBvid(aid);
            if (bvid == null || bvid.isEmpty()) {
                bvid = str(item, "bvid");
            }
            if (bvid == null || bvid.isEmpty()) {
                return null;
            }
            c.bvid = bvid;
            c.cid = 0;
            out.key = bvid;
            JsonObject ugcExt = childObject(item, "ugc_ext");
            c.duration = jlong(ugcExt, "duration", 0);
            c.stat.view = parseArchiveView(str(ugcExt, "archive_view"));
            JsonObject uploader = childObject(item, "uploader");
            c.owner.name = str(uploader, "up_name");
            String info;
            long publishTime = jlong(firstCid, "publish_time", 0);
            if (publishTime > 0) {
                info = DATE_FMT.format(new java.util.Date(publishTime * 1000L));
            } else {
                info = firstLabelText(item);
            }
            out.searchInfo = info;
        }
        SearchBadgeExt badge = parseTvCornermark(childObject(item, "cornermark"));
        if (badge != null && ((badge.cornerText != null && !badge.cornerText.isEmpty())
                || (badge.cornerImage != null && !badge.cornerImage.isEmpty()))) {
            out.badge = badge;
        }
        return out;
    }

    /** 官方 AutoPlayCard 搜索项 → Models.VideoCard（应用缓存：PGC ep 映射/搜索信息/角标）。 */
    private Models.VideoCard convertTvCard(JsonObject item, int moduleType) {
        TvCardMapped m = mapTvCard(item, moduleType);
        if (m == null) {
            return null;
        }
        if (m.pgcSeasonId > 0 && m.pgcEpId > 0) {
            pgcEpIds.put(m.pgcSeasonId, m.pgcEpId);
        }
        if (m.liveRoomId > 0) {
            liveRoomIds.add(m.liveRoomId);
            if (m.liveExt != null) {
                liveExtByRoomId.put(m.liveRoomId, m.liveExt);
            }
        }
        if (!TextUtils.isEmpty(m.key)) {
            adapter.setSearchInfo(m.key, m.searchInfo);
            if (m.badge != null) {
                adapter.setSearchBadge(m.key, m.badge);
            }
        }
        return m.card;
    }

    /**
     * 纯函数（JVM 单测）：搜索直播卡 AutoPlayCard.live_ext → PlayerActivity
     * Intent extras。仅非空/非空白字段入 map（键与 PlayerActivity
     * EXTRA_LIVE_CHAT_TITLE / EXTRA_LIVE_POPULARITY_TEXT 常量一致），
     * null / 全空 → 空 map（调用方不 putExtra，PlayerActivity 走本地保底）。
     */
    static java.util.Map<String, String> liveExtrasFor(Models.LiveExt ext) {
        java.util.Map<String, String> extras = new java.util.LinkedHashMap<>();
        if (ext == null) {
            return extras;
        }
        if (ext.chat_title != null && !ext.chat_title.trim().isEmpty()) {
            extras.put(PlayerActivity.EXTRA_LIVE_CHAT_TITLE, ext.chat_title);
        }
        if (ext.popularity_text != null && !ext.popularity_text.trim().isEmpty()) {
            extras.put(PlayerActivity.EXTRA_LIVE_POPULARITY_TEXT, ext.popularity_text);
        }
        return extras;
    }

    private static JsonObject firstCidItem(JsonObject autoPlay) {
        if (autoPlay == null) {
            return null;
        }
        JsonElement list = autoPlay.get("cid_list");
        if (list == null || !list.isJsonArray()) {
            return null;
        }
        for (JsonElement el : list.getAsJsonArray()) {
            if (el != null && el.isJsonObject()) {
                return el.getAsJsonObject();
            }
        }
        return null;
    }

    private static String firstLabelText(JsonObject item) {
        if (item == null) {
            return "";
        }
        JsonElement labels = item.get("labels");
        if (labels == null || !labels.isJsonArray()) {
            return "";
        }
        for (JsonElement el : labels.getAsJsonArray()) {
            if (el != null && el.isJsonObject()) {
                String t = str(el.getAsJsonObject(), "text");
                if (!t.isEmpty()) {
                    return t;
                }
            }
        }
        return "";
    }

    private static String cleanTitle(String title) {
        if (title == null || title.isEmpty()) {
            return "";
        }
        String cleaned = title;
        try {
            CharSequence cs = Html.fromHtml(title);
            if (cs != null) {
                cleaned = cs.toString();
            }
        } catch (RuntimeException e) {
            // JVM 单测（android.jar stub）或无 Html 环境回退原文
            Log.w("SearchActivity", "html title clean fallback", e);
        }
        return cleaned == null ? "" : cleaned.trim();
    }

    /**
     * null-safe 子对象读取：键缺失、值为 JsonNull 或非对象时返回 null。
     * 直接调用 {@code o.getAsJsonObject(key)} 在值为 JsonNull 时会抛
     * ClassCastException（JsonNull cannot be cast to JsonObject），
     * 导致整段响应解析失败；str()/jlong() 已有 isJsonPrimitive 守卫不受影响。
     */
    private static JsonObject childObject(JsonObject o, String key) {
        if (o == null) {
            return null;
        }
        JsonElement e = o.get(key);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : null;
    }

    private static String str(JsonObject o, String key) {
        if (o == null) {
            return "";
        }
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonPrimitive()) {
            return "";
        }
        String s = e.getAsString();
        return s == null ? "" : s;
    }

    private static long jlong(JsonObject o, String key, long def) {
        if (o == null) {
            return def;
        }
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonPrimitive()) {
            return def;
        }
        try {
            return e.getAsLong();
        } catch (RuntimeException ex) {
            try {
                return (long) Double.parseDouble(e.getAsString());
            } catch (RuntimeException ignored) {
                return def;
            }
        }
    }

    /** 官方 pageinfo 分页：all_tv/tv_ugc 取 tvugc.pages、tv_pgc 取 tvpgc.pages 等。 */
    static int pagesFor(JsonObject pageinfo, String searchType) {
        if (pageinfo == null) {
            return 0;
        }
        String key;
        if ("all_tv".equals(searchType) || "tv_ugc".equals(searchType)) {
            key = "tvugc";
        } else if ("tv_pgc".equals(searchType)) {
            key = "tvpgc";
        } else if ("tv_live".equals(searchType)) {
            key = "tvlive";
        } else if ("tv_user".equals(searchType)) {
            key = "tvuser";
        } else if ("tv_class".equals(searchType)) {
            key = "tvclass";
        } else if ("tv_charging".equals(searchType)) {
            key = "tvcharging";
        } else {
            key = "tvugc";
        }
        JsonObject o = childObject(pageinfo, key);
        return (int) Math.max(0, jlong(o, "pages", 0));
    }

    /** 官方 ugc_ext.archive_view（"4000+" / "1.2万+"）→ 数值（供现有播放数格式化）。 */
    static long parseArchiveView(String s) {
        if (s == null || s.trim().isEmpty()) {
            return 0;
        }
        String t = s.trim().replace(",", "");
        double mult = 1;
        if (t.contains("亿")) {
            mult = 100000000d;
        } else if (t.contains("万")) {
            mult = 10000d;
        }
        int end = 0;
        while (end < t.length()) {
            char ch = t.charAt(end);
            if ((ch >= '0' && ch <= '9') || ch == '.') {
                end++;
            } else {
                break;
            }
        }
        if (end == 0) {
            return 0;
        }
        try {
            return (long) (Double.parseDouble(t.substring(0, end)) * mult);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** 官方 av2bv（aid → bvid），与 B 站现行 BV 号算法一致。 */
    static String aidToBvid(long aid) {
        if (aid <= 0) {
            return "";
        }
        final String table = "FcwAPNKTMug3GV5Lj7EJnHpWsx4tb8haYeviqBz6rkCy12mUSDQX9RdoZf";
        char[] bytes = "BV1000000000".toCharArray();
        int bvIndex = bytes.length - 1;
        long tmp = ((1L << 51) | aid) ^ 23442827791579L;
        while (tmp > 0) {
            bytes[bvIndex] = table.charAt((int) (tmp % 58));
            tmp /= 58;
            bvIndex--;
        }
        char t = bytes[3];
        bytes[3] = bytes[9];
        bytes[9] = t;
        t = bytes[4];
        bytes[4] = bytes[7];
        bytes[7] = t;
        return new String(bytes);
    }

    private void playVideo(@Nullable Models.VideoCard card) {
        if (card == null) {
            return;
        }
        if (TextUtils.isEmpty(card.bvid) && liveRoomIds.contains(card.cid)) {
            // 官方 AutoPlayUtils.isLive（card_type 4/15）：直播搜索结果卡走直播播放。
            // 透传该卡 AutoPlayCard.live_ext（chat_title / popularity_text）；
            // 无 live_ext 时不发，PlayerActivity 走本地保底。
            Intent intent = new Intent(this, PlayerActivity.class);
            intent.putExtra(PlayerActivity.EXTRA_TYPE, "live");
            intent.putExtra(PlayerActivity.EXTRA_LIVE_ROOM_ID, card.cid);
            intent.putExtra(PlayerActivity.EXTRA_TITLE, card.title);
            for (Map.Entry<String, String> e : liveExtrasFor(
                    liveExtByRoomId.get(card.cid)).entrySet()) {
                intent.putExtra(e.getKey(), e.getValue());
            }
            startActivity(intent);
            return;
        }
        if (TextUtils.isEmpty(card.bvid)) {
            // 官方 TV 搜索结果 PGC 卡：card.cid = season_id，auto_play.cid_list 给首集 video_id（ep_id）。
            Long epId = pgcEpIds.get(card.cid);
            if (epId != null && epId > 0) {
                Intent intent = new Intent(this, PlayerActivity.class);
                intent.putExtra(PlayerActivity.EXTRA_EP_ID, epId);
                intent.putExtra(PlayerActivity.EXTRA_SEASON_ID, card.cid);
                intent.putExtra(PlayerActivity.EXTRA_TITLE, card.title);
                startActivity(intent);
                return;
            }
            // 接口未给 ep_id 时回落 season 详情首集（真实接口，不伪造）。
            if (card.cid > 0) {
                playPgcSeason(card);
            }
            return;
        }
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra(PlayerActivity.EXTRA_BVID, card.bvid);
        intent.putExtra(PlayerActivity.EXTRA_TITLE, card.title);
        startActivity(intent);
    }

    /**
     * 搜索结果 PGC 卡回落播放：season_id（card.cid）→ season 详情取首集 ep_id →
     * PlayerActivity pgc 播放分支（EXTRA_EP_ID）。无可用剧集按状态层提示。
     */
    private void playPgcSeason(final Models.VideoCard card) {
        final long seasonId = card.cid;
        final String title = card.title;
        if (seasonId <= 0) {
            showState(getString(R.string.search_rank_no_ep));
            return;
        }
        showLoading(true);
        HomeFetchGate.run(() -> BiliClient.fetchPgcSeasonDetail(seasonId,
                new BiliClient.Callback<Models.PgcSeasonDetail>() {
            @Override
            public void onSuccess(Models.PgcSeasonDetail data) {
                showLoading(false);
                List<Episode> eps = data == null ? null : data.episodes;
                if (eps == null || eps.isEmpty() || eps.get(0) == null || eps.get(0).id <= 0) {
                    // 榜单结果在屏时不叠状态文案（同款守卫）；仅空结果区提示无可用剧集。
                    android.util.Log.w("SearchActivity",
                            "pgc season has no playable episode: " + seasonId);
                    if (cards.isEmpty()) {
                        showState(getString(R.string.search_rank_no_ep));
                    }
                    return;
                }
                Intent intent = new Intent(SearchActivity.this, PlayerActivity.class);
                intent.putExtra(PlayerActivity.EXTRA_EP_ID, eps.get(0).id);
                // GM-059：PGC 季编号透传（seasonId=card.cid，long）→ 选集面板数据源。
                intent.putExtra(PlayerActivity.EXTRA_SEASON_ID, seasonId);
                intent.putExtra(PlayerActivity.EXTRA_TITLE, title);
                startActivity(intent);
            }

            @Override
            public void onError(String reason) {
                showLoading(false);
                android.util.Log.w("SearchActivity", "season detail failed: " + reason);
                // 榜单结果在屏时错误文案不叠卡（与 doSearchPage onError 同款守卫）。
                if (cards.isEmpty()) {
                    showState(getString(R.string.loading_error));
                }
            }
        }));
    }

    // ---------------------------------------------------------------- S-3 系统键盘

    /**
     * S-3 「系统键盘」功能键（官方 off_search.xml bottom_text）：聚焦搜索输入框并唤起
     * 系统软键盘。输入框平时 focusable=false（TV 遥控语义：输入由屏幕键盘 OK 键驱动、
     * 硬件键盘由 dispatchKeyEvent 接管），本键点击时临时解除焦点限制供软键盘输入；
     * 硬件键盘字符仍由 dispatchKeyEvent 接管，两路输入互不冲突。
     */
    private void showSystemKeyboard() {
        // fix-search-back-ime v2：重新唤出键盘 → 清除「上次收起由 BACK 触发」标记，恢复二段式语义。
        imeBackGate.onKeyboardReShown();
        keywordEdit.setFocusable(true);
        keywordEdit.setFocusableInTouchMode(true);
        keywordEdit.requestFocus();
        InputMethodManager imm =
                (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(keywordEdit, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    /**
     * fix-search-back-ime v2：软键盘（IME）展开时 BACK 二段式——首 BACK 仅收起系统软键盘、
     * 不退出页面；次 BACK 必须退出（即使 isAcceptingText/isActive 残留 true）；键盘未展开时
     * BACK 直接走默认退出；重新唤出键盘后二段式恢复。
     *
     * <p>v1 根因（emulator-5554 复验 FAIL）：v1 以 isAcceptingText()/isActive(输入框) 代理
     * 「键盘显示中」，但两者只反映输入连接状态、不反映 IME 窗口可见性——hideSoftInputFromWindow
     * 后 IME 输入连接未同步 finish（dumpsys input_method：wrapper mActive=true 持续），守卫
     * 永久命中、次 BACK 被吞不退出。v2 两处修正：
     * <ul>
     *   <li>{@link #isImeExpandedNow()}：API 30+ 以 WindowInsets isVisible(Type.ime()) 精确
     *       判定 IME 真实可见性（独立于输入连接、收起后无残留，Android 11/13 行为一致）；
     *       低 API 回退连接态；</li>
     *   <li>{@link ImeBackGate}：记录「本次键盘收起由 BACK 触发」，次 BACK 不被任何残留信号
     *       吞掉；键盘重新唤出（showSystemKeyboard / 输入框重新获焦）时清除标记恢复二段式。</li>
     * </ul>
     * 自绘 {@link KeyboardView} 为页面常驻组件、非 IME，不参与本守卫。不用 OnBackInvokedDispatcher
     * （manifest 未启用 predictive back，onBackPressed 即系统返回路径，MainActivity:1802 同款兜底口径）。
     */
    @Override
    public void onBackPressed() {
        boolean imeExpanded = isImeExpandedNow();
        if (imeBackGate.onBackPress(imeExpanded)) {
            // 首段：本次 BACK 仅收起软键盘（gate 已记录「由 BACK 收起」，次 BACK 必退出）。
            InputMethodManager imm =
                    (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(keywordEdit.getWindowToken(), 0);
            }
            return;
        }
        super.onBackPressed();
    }

    /**
     * IME 是否真实展开。API 30+ 以 WindowInsets.isVisible(Type.ime()) 精确判定——反映 IME
     * 窗口真实可见性、独立于输入连接状态，hideSoftInputFromWindow 后无残留（Android 11/13
     * 行为一致、非弃用 API）；低 API 无 insets 通道，回退连接态（isAcceptingText 全 API /
     * API 23+ isActive(输入框)）；insets 未就绪（null）同样回退连接态。低 API 的残留误报
     * 由 {@link ImeBackGate} 在 onBackPressed 中纠正（次 BACK 必退出）。
     */
    private boolean isImeExpandedNow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsets insets = getWindow().getDecorView().getRootWindowInsets();
            if (insets != null) {
                return insets.isVisible(WindowInsets.Type.ime());
            }
        }
        InputMethodManager imm =
                (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm == null) {
            return false;
        }
        return imm.isAcceptingText()
                || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                        && imm.isActive(keywordEdit));
    }

    /**
     * fix-search-back-ime v2：BACK 二段式判定纯逻辑（JVM 单测可测、零 Android 依赖，
     * 见 SearchImeBackGateTest）。
     *
     * <p>根因（emulator-5554 复验）：v1 守卫以 isAcceptingText()/isActive() 代理「键盘显示
     * 中」，hideSoftInputFromWindow 后 IME 输入连接未同步 finish（wrapper mActive=true 持续），
     * 残留永久命中 → 次 BACK 被吞。v2：记录「上次键盘收起由 BACK 触发」后置位，次 BACK 直接
     * 退出、不再有任何信号参与吞判；重新唤出键盘时 onKeyboardReShown 清标记恢复二段式。
     */
    static final class ImeBackGate {

        /** 上次键盘收起由 BACK 触发。 */
        private boolean dismissedByBack;

        /** 键盘重新唤出（系统键盘按钮 / 输入框重新获焦）→ 清标记，恢复二段式语义。 */
        void onKeyboardReShown() {
            dismissedByBack = false;
        }

        /**
         * BACK 判定。
         *
         * @param imeExpanded 此刻 IME 是否真实展开（API 30+ insets 精确判定；低 API 连接态
         *                    回退——该入参可能因残留为 true，但 dismissedByBack 置位时不再参与判定）
         * @return true = 本次 BACK 仅收起键盘（吞掉，首段）；false = 退出页面（次段 / 未展开键盘）
         */
        boolean onBackPress(boolean imeExpanded) {
            if (dismissedByBack) {
                // 上次 BACK 已收起键盘：残留连接态 / insets 滞后不得再次吞掉。
                dismissedByBack = false;
                return false;
            }
            if (imeExpanded) {
                dismissedByBack = true;
                return true;
            }
            return false;
        }

        /** 标记只读（单测 / 诊断用）。 */
        boolean isDismissedByBack() {
            return dismissedByBack;
        }
    }

    // ---------------------------------------------------------------- GM-032 状态层

    /** 加载态：官方 #loading 5x26 @589,397 竖条闪烁（alpha 动画）。 */
    private void showLoading(boolean show) {
        if (show) {
            loadingBar.setVisibility(View.VISIBLE);
            if (loadingAnim == null) {
                loadingAnim = ObjectAnimator.ofFloat(loadingBar, View.ALPHA, 1f, 0.2f);
                loadingAnim.setDuration(500);
                loadingAnim.setRepeatMode(ValueAnimator.REVERSE);
                loadingAnim.setRepeatCount(ValueAnimator.INFINITE);
                loadingAnim.setInterpolator(new LinearInterpolator());
            }
            loadingAnim.start();
        } else {
            loadingBar.setVisibility(View.GONE);
            if (loadingAnim != null) {
                loadingAnim.cancel();
            }
        }
    }

    private void showState(String text) {
        stateText.setText(text);
        stateText.setVisibility(View.VISIBLE);
    }

    private void hideState() {
        stateText.setVisibility(View.GONE);
    }

    // ---------------------------------------------------------------- S-5 中列三分区适配器

    /**
     * 中列适配器（官方 hot_words_view / SearchDefaultFragment 默认列表）：
     * 行型仅 HEADER（列头，可带清空历史按钮）与 ITEM（词条，来源 reportType：
     * SOURCE_HISTORY=3 / SOURCE_GUESS=2 / SOURCE_HOT=1）；复用既有
     * item_search_suggest_header / item_search_suggest 行布局。
     * 除 HEADER 外所有词条行 focusable=true + focusableInTouchMode=true（遥控可达）。
     */
    static class MiddleAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        static final int T_HEADER = 0;
        static final int T_ITEM = 1;
        static final int SOURCE_HOT = 0;
        static final int SOURCE_GUESS = 1;
        static final int SOURCE_HISTORY = 2;
        static final int SOURCE_SUGGEST = 3;
        static final int SOURCE_HOT_UPPER = 4;
        static final int SOURCE_RANK = 5;

        /** 行数据：分区头（可带清空历史按钮）或词条（带来源 reportType）。 */
        static class Row {
            final int type;
            final String text;
            final boolean focusable;
            final int source;
            final boolean showClear;
            final int sugIndex;

            private Row(int type, String text, boolean focusable, int source,
                        boolean showClear, int sugIndex) {
                this.type = type;
                this.text = text;
                this.focusable = focusable;
                this.source = source;
                this.showClear = showClear;
                this.sugIndex = sugIndex;
            }

            static Row header(String text, boolean showClear) {
                return new Row(T_HEADER, text, false, -1, showClear, -1);
            }

            static Row item(String text, int source, int sugIndex) {
                return new Row(T_ITEM, text, true, source, false, sugIndex);
            }
        }

        interface Listener {
            void onWordClick(String word, int source, int sugIndex);

            void onClearHistory();
        }

        private final List<Row> rows = new ArrayList<>();
        private Listener listener;

        void setListener(Listener l) {
            this.listener = l;
        }

        /** 全量替换行集（保持引用稳定，配合 notifyDataSetChanged）。 */
        void setRows(List<Row> newRows) {
            rows.clear();
            if (newRows != null) {
                rows.addAll(newRows);
            }
            notifyDataSetChanged();
        }

        @Override
        public int getItemViewType(int position) {
            return rows.get(position).type;
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LayoutInflater inflater = LayoutInflater.from(parent.getContext());
            if (viewType == T_HEADER) {
                return new HeaderHolder(
                        inflater.inflate(R.layout.item_search_suggest_header, parent, false));
            }
            return new TextHolder(inflater.inflate(R.layout.item_search_suggest, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            final Row row = rows.get(position);
            if (holder instanceof HeaderHolder) {
                final HeaderHolder h = (HeaderHolder) holder;
                h.title.setText(row.text);
                // 官方 0x7f0c029f：仅搜索历史（viewType=2）列头显示 clear_history_btn，
                // 文本 keyboard_clear=清空（本应用已有同值资源 search_top_clear）。
                h.clearText.setText(R.string.search_top_clear);
                h.clearBtn.setVisibility(row.showClear ? View.VISIBLE : View.INVISIBLE);
                h.clearBtn.setFocusable(row.showClear);
                h.clearBtn.setFocusableInTouchMode(row.showClear);
                if (row.showClear && listener != null) {
                    h.clearBtn.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            listener.onClearHistory();
                        }
                    });
                } else {
                    h.clearBtn.setOnClickListener(null);
                }
            } else if (holder instanceof TextHolder) {
                final TextHolder h = (TextHolder) holder;
                h.text.setText(row.text);
                h.itemView.setFocusable(row.focusable);
                h.itemView.setFocusableInTouchMode(row.focusable);
                if (row.focusable && listener != null) {
                    h.itemView.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            listener.onWordClick(row.text, row.source, row.sugIndex);
                        }
                    });
                } else {
                    h.itemView.setOnClickListener(null);
                }
            }
        }

        static class HeaderHolder extends RecyclerView.ViewHolder {
            final TextView title;
            final View clearBtn;
            final TextView clearText;

            HeaderHolder(@NonNull View v) {
                super(v);
                title = v.findViewById(R.id.suggest_header_text);
                clearBtn = v.findViewById(R.id.clear_history_btn);
                clearText = v.findViewById(R.id.clear_history_text);
            }
        }

        static class TextHolder extends RecyclerView.ViewHolder {
            final TextView text;

            TextHolder(@NonNull View v) {
                super(v);
                text = v.findViewById(R.id.suggest_text);
            }
        }
    }

    // ---------------------------------------------------------- P2-⑨ 结果区焦点守卫
    // 根因（C4 实测 DOWN×6 原地不动）：结果区 RecyclerView 默认可持焦，几何寻焦落到
    // 容器自身后 DOWN 被吞（全高 rect 内无严格下方候选）。修复 = 容器去焦（onCreate）
    // + 悬空焦点收敛（本组方法）：结果区整体替换后原焦点卡随旧视图 detach，RecyclerView
    // 焦点恢复只在同位置有可聚焦新视图时保焦；列表变空/缩短时焦点悬空（NONE）→ 收敛，
    // 保证空态/加载态/错误态下 DOWN/UP/OK 可用：不吞键、不悬空。

    /**
     * focus-nav-fix D8：联想词提交搜索成功后把焦点送进结果网格。猜你想搜重建
     * （rebuildSuggestRows → notifyDataSetChanged）会回收持焦
     * 词条视图 → 焦点悬空或落回左上「系统搜索」模式 tab（实测 D8）。一次性 pre-draw
     * （布局后，RecyclerView 焦点恢复与旧视图 detach 均已完成）：当前焦点已在结果区
     * （用户已自行移动）→ 不抢；否则送首个结果卡。空态无卡可送 → 交由既有悬空守卫
     * （{@link #restoreResultsFocusIfDangling}）收敛到 tabs。
     */
    private void scheduleSubmitFocusIntoResults() {
        if (cards.isEmpty()) {
            return; // 空态：不注册，避免与悬空守卫双收敛
        }
        results.getViewTreeObserver().addOnPreDrawListener(
                new ViewTreeObserver.OnPreDrawListener() {
                    @Override
                    public boolean onPreDraw() {
                        results.getViewTreeObserver().removeOnPreDrawListener(this);
                        View focused = getCurrentFocus();
                        if (focused != null && isViewInside(focused, results)) {
                            return true; // 焦点已在结果区（用户已移动）→ 不抢
                        }
                        View first = firstFocusable(results);
                        if (first != null) {
                            requestFocusForPlace(first);
                        }
                        return true;
                    }
                });
    }

    /** view 是否位于 container 内（含自身；父链上 walk，MainActivity.isViewInContainer 同口径）。 */
    private static boolean isViewInside(View view, View container) {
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

    /** P2-⑨：结果区替换后焦点补位调度——pre-draw 在布局后检查（RecyclerView 焦点恢复
     *  与旧视图 detach 均已完成）；一次性监听，防重复收敛。 */
    private void scheduleResultsFocusGuard() {
        results.getViewTreeObserver().addOnPreDrawListener(
                new ViewTreeObserver.OnPreDrawListener() {
                    @Override
                    public boolean onPreDraw() {
                        results.getViewTreeObserver().removeOnPreDrawListener(this);
                        restoreResultsFocusIfDangling();
                        return true;
                    }
                });
    }

    /** P2-⑨：仅当焦点确实悬空（N/A）时收敛——不抢有效焦点（键盘/中列/chips/tabs/
     *  新卡均在列 → no-op，保键盘↔中列↔结果区互通）。收敛目标：首个结果卡 → 结果
     *  tabs（空/错误态始终存在的有效控件）。 */
    private void restoreResultsFocusIfDangling() {
        if (isValidFocusTarget(getCurrentFocus())) {
            return;
        }
        View first = firstFocusable(results);
        if (first == null) {
            first = !resultTabViews.isEmpty() && resultTabViews.get(0) != null
                    ? resultTabViews.get(0) : systemTab;
        }
        requestFocusForPlace(first);
    }

    /** P2-⑨：焦点节点有效性（MainActivity.isValidFocus 同口径）：null/未挂载/不可见/
     *  不可聚焦/滚动容器自身 → 无效（悬空，需收敛）；其余有效。 */
    private boolean isValidFocusTarget(@Nullable View focused) {
        if (focused == null || !focused.isAttachedToWindow() || !focused.isShown()
                || !focused.isFocusable()) {
            return false;
        }
        return !(focused instanceof RecyclerView);
    }

    /** 深度优先找首个「可见 + 可聚焦 + 可点击 + 非滚动容器」的具体控件（焦点补位用；
     *  MainActivity.findFirstFocusableCard 同严格口径：滚动容器持焦 = 死焦点，只递归
     *  其子视图；卡片根 focusable+clickable，OK 必有实际动作）。 */
    private static View firstFocusable(View v) {
        if (v == null || v.getVisibility() != View.VISIBLE) {
            return null;
        }
        if (v instanceof RecyclerView || v instanceof android.widget.ScrollView
                || v instanceof android.widget.HorizontalScrollView) {
            if (v instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) v;
                for (int i = 0; i < group.getChildCount(); i++) {
                    View r = firstFocusable(group.getChildAt(i));
                    if (r != null) {
                        return r;
                    }
                }
            }
            return null;
        }
        if (v.isFocusable() && v.isClickable()) {
            return v;
        }
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) {
                View r = firstFocusable(group.getChildAt(i));
                if (r != null) {
                    return r;
                }
            }
        }
        return null;
    }

    /** 触摸模式感知 requestFocus（5557 redroid 触摸模式窗口：仅 focusable 拿不到焦；
     *  MainActivity.requestFocusForPlace 同口径）。 */
    private static void requestFocusForPlace(View target) {
        if (target == null) {
            return;
        }
        if (target.isInTouchMode() && !target.isFocusableInTouchMode()) {
            target.setFocusableInTouchMode(true);
        }
        if (!target.requestFocus()) {
            target.requestFocusFromTouch();
        }
    }

    private static void collectById(android.view.ViewGroup group, int id, List<View> out) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.getId() == id) {
                out.add(child);
            }
            if (child instanceof android.view.ViewGroup) {
                collectById((android.view.ViewGroup) child, id, out);
            }
        }
    }
}
