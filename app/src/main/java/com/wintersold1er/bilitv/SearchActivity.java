package com.wintersold1er.bilitv;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.Html;
import android.text.TextUtils;
import android.text.TextWatcher;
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
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.gson.Gson;
import com.google.gson.annotations.SerializedName;

import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * P0⑧ 搜索页（GM-036/037 + GM-032 状态层；复审⑧右半结构补齐；fix-search-ui 1:1 差距修复）。
 *
 * <p>官方 off_search.xml 复刻（画布 1024x576，dp=px/1.5，官方 px 1:1）：
 * 左列 = 模式 tabs（系统搜索/手机搜索 128x37 @48/176,48）+ 搜索框（放大镜 15x15 +
 * search_text 217x26 + 下划线）+ 清空/退格功能键（search_top_btn 85x32）+
 * 6x6 自定义键盘（{@link KeyboardView}，键 text_view 34x34，x 起 51 步进 42.5、y 起 221 步进 43）
 * + S-3 系统键盘功能键（官方 bottom_text 256x43 @48,494 → 点击聚焦输入框并唤起软键盘）。
 * 中列 = S-5 三分区（官方 hot_words_view [352,592]）：猜你想搜（3 条+查看全部）→
 * 热门搜索（3 条+查看全部）→ 榜单（总榜/番剧榜/国创榜/电影榜/电视剧榜/纪录片榜 6 条）。
 * 右列 = 结果区（官方 [592,1184] 以画布右缘 1024 截断）：S-1 综合/视频 tabs
 * （title_tv 42x32、间隙 32、tab_layout 全宽 560）+ 排序 chips（默认排序/新发布/播放多 →
 * web order=totalrank/pubdate/click）+ 2 列结果网格（S-4 官方卡结构：cover+时长角标+
 * 标题/播放数/发布日期）。
 *
 * <p>接口口径：web 搜索接口无官方 TV 专用接口的 all_tv/tv_ugc 类型，综合/视频两 tab 均
 * 以 search_type=video 查询（BiliClient.search 注释）；排序为 web 标准 order 参数（真实生效）。
 * S-4 发布日期：官方结果卡 tv_info 需 pubdate，web search/type 响应逐条含 pubdate 但
 * Models.SearchResult 未映射（本任务写范围禁改 Models/BiliClient）→ 搜索页自带同口径
 * 原始请求（{@link #fetchSearchPage}，同 endpoint/UA/Referer/Cookie/HomeFetchGate 门控）。
 * 猜你想搜 = 输入联想 s.search.bilibili.com/main/suggest（5min 缓存）；初始无公开个性化
 * 推荐接口（空 term 联想实测返回空）→ 按任务口径从热词补充不同词条（{@link #refillGuessFromTrending}）。
 * 热门搜索 = search/square 接口（5min 缓存，不可用按空态）。
 * 榜单（S-5）= 真实接口：总榜 → {@link BiliClient#fetchPopular}；PGC 榜 →
 * {@link BiliClient#fetchPgcRankList}（season_type 1=番剧 2=电影 3=纪录片 4=国创 5=电视剧），
 * 榜单卡播放经 season 详情首集 ep_id 走 PlayerActivity pgc 分支。
 *
 * <p>输入：屏幕键盘 OK 键追加字符；硬件键盘字符/退格/回车由 {@link #dispatchKeyEvent}
 * 接管（官方键盘无搜索键 → ENTER/IME 触发搜索）。搜索请求经 {@link HomeFetchGate}
 * ≥2s 门控。
 *
 * <p>GM-032 状态层：加载 = 官方 #loading 5x26 @589,397 竖条闪烁；空/错误/手机搜索提示沿用同层
 * 极简文案（禁大块占位）。
 */
public class SearchActivity extends ScaledActivityBase {

    private static final int MAX_KEYWORD_LEN = 32;
    private static final int GRID_SPAN = 2; // 复审⑧：结果区 [592,1024] 2 列（官方 2 列卡口径）

    /** 排序 chips → web search order 参数（官方 TV 接口 default/pubtime/view 同语义映射：
     *  默认排序=totalrank / 新发布=pubdate / 播放多=click）。 */
    private static final String[] SORT_ORDERS = {"totalrank", "pubdate", "click"};

    // ---- S-5 中列三分区 + 榜单 ----
    /** 结果区内容模式：搜索 / 总榜（popular）/ PGC 榜单（pgc/season/rank/list）。 */
    private static final int MODE_SEARCH = 0;
    private static final int MODE_RANK_POPULAR = 1;
    private static final int MODE_RANK_PGC = 2;
    /** 榜单入口键（与中列 RANK 行一一对应）。 */
    private static final int RANK_OVERALL = 0;
    private static final int RANK_ANIME = 1;
    private static final int RANK_GUOCHUANG = 2;
    private static final int RANK_MOVIE = 3;
    private static final int RANK_TV = 4;
    private static final int RANK_DOC = 5;
    /** S-5 官方口径：猜你想搜/热门搜索折叠态各 3 条 + 「查看全部」展开。 */
    private static final int GUESS_COLLAPSED = 3;
    private static final int HOT_COLLAPSED = 3;
    /** 热门搜索上限（square 接口 limit=10）。 */
    private static final int HOT_MAX_WORDS = 10;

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
    private TextView tabOverall;
    private TextView tabVideo;
    private TextView filterLabel;
    /** 过滤行（label + 排序 chips 的容器）；指示条动态定位的坐标基准（fix-sort-indicator）。 */
    private LinearLayout filterRow;
    private TextView[] sortChips;
    private View sortIndicator;
    private RecyclerView suggestRv;
    private MiddleAdapter middleAdapter;
    private final List<String> guessWords = new ArrayList<>();
    /** S-5 热门搜索全量词条（square 接口，≤10；折叠态显示前 3 条）。 */
    private final List<String> trendingAll = new ArrayList<>();
    private boolean guessExpanded;
    private boolean hotExpanded;
    /** S-5 结果区内容模式（榜单态点击结果 tabs/排序 chips 退回搜索态）。 */
    private int contentMode = MODE_SEARCH;

    // ---- fix-search2 P2：输入联想（猜你想搜）+ 缓存 ----
    /** 联想防抖：停止输入 600ms 后发起（HomeFetchGate 再按 ≥2s 全局串行）。 */
    private static final long SUGGEST_DEBOUNCE_MS = 600L;
    /** 联想/热搜缓存 TTL：5 分钟（任务口径 5-10min）。仅主线程访问。 */
    private static final long CACHE_TTL_MS = 5 * 60 * 1000L;
    /** 猜你想搜最多展示条数（联想口径；榜单回退补充同口径截断）。 */
    private static final int SUGGEST_MAX_WORDS = 6;
    /** term 级联想缓存 LRU 上限（防无限增长）。 */
    private static final int SUGGEST_CACHE_MAX = 16;
    /** 联想接口请求计数（风控预算证据，仅日志）。 */
    private static int suggestRequests;
    private final android.os.Handler suggestHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable pendingSuggest;
    private int currentTab = 1; // 默认=视频（与官方 off_search.xml dump 状态一致：label 视频 + 排序 chips）
    private int currentSort;    // 0=默认排序
    private String currentOrder = SORT_ORDERS[0];

    // ---- S-4 原始搜索解析（pubdate；写范围禁改 Models/BiliClient → 搜索页自带同口径请求） ----
    private static final OkHttpClient SEARCH_HTTP = new OkHttpClient.Builder()
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .build();
    private static final Gson SEARCH_GSON = new Gson();
    private static final android.os.Handler MAIN_HANDLER =
            new android.os.Handler(android.os.Looper.getMainLooper());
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
        // （MainActivity:145 同款）；复审⑧ trending 在 onCreate 即拉取，必须先 init。
        Prefs.init(this);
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

        // S-5 中列三分区（官方 hot_words_view）：猜你想搜/热门搜索/榜单（写范围限制
        // 不可改 SuggestAdapter.java → 本类内嵌 MiddleAdapter 取代其承载 ACTION/RANK 行型）。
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
            public void onWordClick(String word) {
                onSuggestClick(word);
            }

            @Override
            public void onActionClick(int section) {
                if (section == MiddleAdapter.SEC_GUESS) {
                    guessExpanded = !guessExpanded;
                } else {
                    hotExpanded = !hotExpanded;
                }
                rebuildSuggestRows();
            }

            @Override
            public void onRankClick(int rankKey) {
                openRanking(rankKey);
            }
        });
        rebuildSuggestRows();
        fetchTrending(); // 热门搜索：门控请求 square 接口；不可用/空 → 仅保留列头（说明行隐藏，不常驻文案）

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
                // S-5：仅搜索态分页；榜单态（popular/pgc 榜单）单页口径，不翻页（防风控超请）。
                RecyclerView.LayoutManager lm = rv.getLayoutManager();
                if (lm instanceof GridLayoutManager && !searching && hasMore
                        && contentMode == MODE_SEARCH) {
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

    /** 绑定模式 tabs（系统/手机搜索）、结果 tabs（综合/视频）、排序 chips 与指示条。 */
    private void bindSearchTabs() {
        systemTab = findViewById(R.id.search_system_tab);
        phoneTab = findViewById(R.id.search_phone_tab);
        systemIndicator = findViewById(R.id.search_system_tab_indicator);
        phoneIndicator = findViewById(R.id.search_phone_tab_indicator);
        tabOverall = findViewById(R.id.search_tab_overall);
        tabVideo = findViewById(R.id.search_tab_video);
        filterLabel = findViewById(R.id.search_filter_label);
        filterRow = findViewById(R.id.search_filter_row);
        sortChips = new TextView[]{
                findViewById(R.id.search_sort_default),
                findViewById(R.id.search_sort_new),
                findViewById(R.id.search_sort_play)};
        sortIndicator = findViewById(R.id.search_sort_indicator);
        // fix-sort-indicator（reviewer-47 N1）：label（综合/视频/榜单名 2-4 字）wrap_content
        // 变长会重排 chips → row 重排（首次 layout / label 变化）后按选中 chip 实际几何
        // 重定位指示条；窗口变化仅画布缩放、不改列内几何，无需重算；moveSortIndicator
        // 内含未布局防御，无 NPE。
        filterRow.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, orr, ob) ->
                moveSortIndicator(currentSort));

        systemTab.setOnClickListener(v -> selectModeTab(0));
        phoneTab.setOnClickListener(v -> selectModeTab(1));
        tabOverall.setOnClickListener(v -> selectResultTab(0));
        tabVideo.setOnClickListener(v -> selectResultTab(1));
        for (int i = 0; i < sortChips.length; i++) {
            final int idx = i;
            sortChips[i].setOnClickListener(v -> selectSort(idx));
        }
        // 初始状态与布局口径一致：系统搜索 + 视频 tab + 默认排序（selected 态代码置位）
        selectModeTab(0);
        applyResultTabState();
        for (int i = 0; i < sortChips.length; i++) {
            sortChips[i].setSelected(i == currentSort);
        }
        moveSortIndicator(currentSort);
    }

    /** 模式 tab：0=系统搜索（键盘输入，默认）；1=手机搜索（官方行为无法从 dump 判定，
     *  选中时以 GM-032 状态层明示本复刻范围，键盘保持可用，不造假数据/假流程）。 */
    private void selectModeTab(int idx) {
        systemTab.setSelected(idx == 0);
        phoneTab.setSelected(idx == 1);
        systemIndicator.setVisibility(idx == 0 ? View.VISIBLE : View.GONE);
        phoneIndicator.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
        if (idx == 1) {
            // S-5：有结果在屏时状态文案不叠卡（同款叠字缺陷类）；仅空结果区提示手机搜索范围。
            if (cards.isEmpty()) {
                showState(getString(R.string.search_phone_hint));
            } else {
                hideState();
            }
        } else {
            hideState();
        }
    }

    /** 结果 tab：0=综合 / 1=视频。web 搜索接口无官方 all_tv/tv_ugc 类型（TV 专用接口），
     *  两 tab 均以 search_type=video 查询（BiliClient.search 注释），切换即按当前排序重查。
     *  S-5：榜单态点击 → 先退回搜索态恢复结果区。 */
    private void selectResultTab(int idx) {
        currentTab = idx;
        boolean wasRank = exitRankModeIfNeeded();
        applyResultTabState();
        if (wasRank) {
            return; // 结果区已由 exitRankModeIfNeeded 恢复（有词重查 / 无词清空）
        }
        if (!TextUtils.isEmpty(keyword.toString().trim())) {
            doSearch();
        }
    }

    /** S-5：榜单态下点击结果 tabs/排序 chips → 退回搜索模式并恢复结果区
     *  （有关键词重查、无关键词清空榜单结果）。返回是否曾处榜单态。 */
    private boolean exitRankModeIfNeeded() {
        if (contentMode == MODE_SEARCH) {
            return false;
        }
        contentMode = MODE_SEARCH;
        hasMore = false;
        adapter.clearSearchInfo();
        if (!TextUtils.isEmpty(keyword.toString().trim())) {
            doSearch();
        } else {
            // S-5：无关键词退出榜单态 = 切回空输入态 → 清空结果并显示输入提示（不叠卡）。
            cards.clear();
            adapter.clearSearchInfo();
            adapter.setItems(new ArrayList<>(cards));
            showState(getString(R.string.search_input_hint));
        }
        return true;
    }

    private void applyResultTabState() {
        tabOverall.setSelected(currentTab == 0);
        tabVideo.setSelected(currentTab == 1);
        filterLabel.setText(currentTab == 0 ? R.string.search_tab_overall : R.string.search_tab_video);
    }

    /** 排序 chip：默认排序/新发布/播放多 → order=totalrank/pubdate/click，重查第一页。
     *  S-5：榜单态点击 → 先退回搜索态（同 chip 重击亦可退出榜单态）。 */
    private void selectSort(int idx) {
        if (idx < 0 || idx >= SORT_ORDERS.length
                || (idx == currentSort && contentMode == MODE_SEARCH)) {
            return;
        }
        currentSort = idx;
        currentOrder = SORT_ORDERS[idx];
        for (int i = 0; i < sortChips.length; i++) {
            sortChips[i].setSelected(i == idx);
        }
        moveSortIndicator(idx);
        if (exitRankModeIfNeeded()) {
            return; // 结果区已恢复
        }
        if (!TextUtils.isEmpty(keyword.toString().trim())) {
            doSearch();
        }
    }

    /** 排序指示条随选中 chip 中心移动（官方 title_view @717,106 口径）。
     *  fix-sort-indicator（reviewer-47 N1）：过滤 label（综合/视频/榜单名 2-4 字）为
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

    /** 猜你想搜词条点击：填入搜索框并搜索（官方词条行行为）。 */
    private void onSuggestClick(String word) {
        if (TextUtils.isEmpty(word)) {
            return;
        }
        keyword.setLength(0);
        keyword.append(word);
        setKeywordText(keyword.toString());
        pendingSubmitFocus = true; // focus-nav-fix D8：结果到达后焦点送进结果网格
        doSearch();
    }

    /**
     * S-5 中列三分区重建（官方 off_search.xml hot_words_view 顺序与条数）：
     * ① 猜你想搜（3 条 + 查看全部；初始=热词回退补充，输入后=真实联想）
     * ② 热门搜索（3 条 + 查看全部；square 接口全量 ≤10 条）
     * ③ 榜单（总榜/番剧榜/国创榜/电影榜/电视剧榜/纪录片榜 6 条入口）。
     * 无数据分区只隐藏不常驻占位文案（G-10 口径）；榜单入口恒显（入口非数据，点击加载真实榜单）。
     * 全部条目行 focusable + focusableInTouchMode（MiddleAdapter 绑定侧置位）。
     */
    private void rebuildSuggestRows() {
        List<MiddleAdapter.Row> rows = new ArrayList<>();
        // ① 猜你想搜
        if (!guessWords.isEmpty()) {
            rows.add(MiddleAdapter.Row.header(getString(R.string.search_guess_title)));
            int show = (guessExpanded || guessWords.size() <= GUESS_COLLAPSED)
                    ? guessWords.size() : GUESS_COLLAPSED;
            for (int i = 0; i < show; i++) {
                rows.add(MiddleAdapter.Row.item(guessWords.get(i)));
            }
            if (guessWords.size() > GUESS_COLLAPSED) {
                rows.add(MiddleAdapter.Row.action(
                        guessExpanded ? getString(R.string.search_view_collapse)
                                : getString(R.string.search_view_all),
                        MiddleAdapter.SEC_GUESS));
            }
        }
        // ② 热门搜索（trendingAll 全量；折叠态前 3 条）
        if (!trendingAll.isEmpty()) {
            rows.add(MiddleAdapter.Row.header(getString(R.string.search_hot_title)));
            int show = (hotExpanded || trendingAll.size() <= HOT_COLLAPSED)
                    ? trendingAll.size() : HOT_COLLAPSED;
            for (int i = 0; i < show; i++) {
                rows.add(MiddleAdapter.Row.item(trendingAll.get(i)));
            }
            if (trendingAll.size() > HOT_COLLAPSED) {
                rows.add(MiddleAdapter.Row.action(
                        hotExpanded ? getString(R.string.search_view_collapse)
                                : getString(R.string.search_view_all),
                        MiddleAdapter.SEC_HOT));
            }
        }
        // ③ 榜单（6 入口；点击在结果区加载对应真实榜单）
        rows.add(MiddleAdapter.Row.header(getString(R.string.search_rank_title)));
        rows.add(MiddleAdapter.Row.rank(getString(R.string.search_rank_overall), RANK_OVERALL));
        rows.add(MiddleAdapter.Row.rank(getString(R.string.search_rank_anime), RANK_ANIME));
        rows.add(MiddleAdapter.Row.rank(getString(R.string.search_rank_guochuang), RANK_GUOCHUANG));
        rows.add(MiddleAdapter.Row.rank(getString(R.string.search_rank_movie), RANK_MOVIE));
        rows.add(MiddleAdapter.Row.rank(getString(R.string.search_rank_tv), RANK_TV));
        rows.add(MiddleAdapter.Row.rank(getString(R.string.search_rank_doc), RANK_DOC));
        middleAdapter.setRows(rows);
    }

    /** 榜单入口键 → pgc season_type（BiliClient 口径：1=番剧 2=电影 3=纪录片 4=国创 5=电视剧）。 */
    private static int pgcSeasonTypeFor(int rankKey) {
        switch (rankKey) {
            case RANK_ANIME:
                return BiliClient.PGC_SEASON_ANIME;
            case RANK_MOVIE:
                return BiliClient.PGC_SEASON_MOVIE;
            case RANK_DOC:
                return BiliClient.PGC_SEASON_DOCUMENTARY;
            case RANK_GUOCHUANG:
                return BiliClient.PGC_SEASON_CHINESE_ANIME;
            case RANK_TV:
                return BiliClient.PGC_SEASON_TELEPLAY;
            default:
                return BiliClient.PGC_SEASON_ANIME;
        }
    }

    /**
     * S-5 榜单入口点击 → 结果区加载对应真实榜单（全部走既有 BiliClient 公开接口，无假数据）：
     * 总榜 = popular 接口（UGC 视频卡，bvid 播放链路现成）；
     * PGC 榜 = pgc/season/rank/list（RankItem：season_id/rank/title；cid 承载 season_id，
     * 播放经 season 详情首集 ep_id 走 PlayerActivity pgc 分支，见 {@link #playPgcSeason}）。
     */
    private void openRanking(int rankKey) {
        contentMode = rankKey == RANK_OVERALL ? MODE_RANK_POPULAR : MODE_RANK_PGC;
        searching = false;
        hasMore = false;
        page = 0;
        numPages = 0;
        cards.clear();
        adapter.clearSearchInfo();
        adapter.setItems(new ArrayList<>(cards));
        hideState();
        showLoading(true);
        if (rankKey == RANK_OVERALL) {
            filterLabel.setText(R.string.search_rank_overall);
            final String rankLabel = getString(R.string.search_rank_overall);
            HomeFetchGate.run(() -> BiliClient.fetchPopular(1, new BiliClient.Callback<Models.PopularData>() {
                @Override
                public void onSuccess(Models.PopularData data) {
                    if (contentMode != MODE_RANK_POPULAR) {
                        return; // 加载期间用户已切走（tab/排序/再点榜单）→ 丢弃过期结果
                    }
                    showLoading(false);
                    // S-5：榜单数据到屏时明确隐藏空态/输入提示视图，防状态文案叠卡。
                    hideState();
                    List<Models.VideoCard> list = data == null ? null : data.list;
                    if (list == null || list.isEmpty()) {
                        showState(getString(R.string.search_state_empty));
                        return;
                    }
                    cards.clear();
                    cards.addAll(list);
                    // S-4：popular 接口无 pubdate → tv_info 显示榜单名（真实入口信息，不造假）。
                    for (Models.VideoCard c : cards) {
                        if (c != null && !TextUtils.isEmpty(c.bvid)) {
                            adapter.setSearchInfo(c.bvid, rankLabel);
                        }
                    }
                    adapter.setItems(new ArrayList<>(cards));
                }

                @Override
                public void onError(String reason) {
                    if (contentMode != MODE_RANK_POPULAR) {
                        return;
                    }
                    showLoading(false);
                    android.util.Log.w("SearchActivity", "popular rank unavailable: " + reason);
                    showState(getString(R.string.search_state_error));
                }
            }));
            return;
        }
        final int seasonType = pgcSeasonTypeFor(rankKey);
        final String rankLabel = getString(rankLabelRes(rankKey));
        filterLabel.setText(rankLabelRes(rankKey));
        HomeFetchGate.run(() -> BiliClient.fetchPgcRankList(seasonType,
                new BiliClient.Callback<Models.PgcRankData>() {
            @Override
            public void onSuccess(Models.PgcRankData data) {
                if (contentMode != MODE_RANK_PGC) {
                    return; // 过期结果丢弃（同上）
                }
                showLoading(false);
                // S-5：榜单数据到屏时明确隐藏空态/输入提示视图，防状态文案叠卡。
                hideState();
                List<Models.PgcRankData.RankItem> list = data == null ? null : data.list;
                if (list == null || list.isEmpty()) {
                    showState(getString(R.string.search_state_empty));
                    return;
                }
                cards.clear();
                for (Models.PgcRankData.RankItem it : list) {
                    if (it == null || it.season_id <= 0) {
                        continue;
                    }
                    Models.VideoCard c = new Models.VideoCard();
                    c.bvid = "";          // PGC 季非 UGC 视频 → 播放走 ep_id 分支（playPgcSeason）
                    c.cid = it.season_id; // 榜单态 cid 承载 season_id（仅 MODE_RANK_PGC 读取）
                    // fix-rank-cover：pgc/season/rank/list 实测全项带 cover
                    // （http://…bangumi/image/….png）。归一化（// → https:、http → https）
                    // 后交 adapter 加载真实封面；字段真缺时 null → 占位底（官方口径）。
                    c.pic = PgcAdapter.normalizeCoverUrl(it.cover);
                    c.title = String.format(Locale.CHINA, "%d. %s",
                            it.rank, it.title == null ? "" : it.title);
                    c.duration = 0;
                    c.owner = new Models.Owner();
                    c.stat = new Models.Stat();
                    cards.add(c);
                    // S-4：pgc rank/list 无 pubdate → tv_info 显示榜单名（真实入口信息，不造假）。
                    adapter.setSearchInfo("cid:" + it.season_id, rankLabel);
                }
                adapter.setItems(new ArrayList<>(cards));
                if (cards.isEmpty()) {
                    showState(getString(R.string.search_state_empty));
                }
            }

            @Override
            public void onError(String reason) {
                if (contentMode != MODE_RANK_PGC) {
                    return;
                }
                showLoading(false);
                android.util.Log.w("SearchActivity", "pgc rank unavailable: " + reason);
                showState(getString(R.string.search_state_error));
            }
        }));
    }

    /** 榜单入口键 → 过滤行标签文案资源（与中列入口名一致）。 */
    private static int rankLabelRes(int rankKey) {
        switch (rankKey) {
            case RANK_ANIME:
                return R.string.search_rank_anime;
            case RANK_GUOCHUANG:
                return R.string.search_rank_guochuang;
            case RANK_MOVIE:
                return R.string.search_rank_movie;
            case RANK_TV:
                return R.string.search_rank_tv;
            case RANK_DOC:
                return R.string.search_rank_doc;
            default:
                return R.string.search_rank_overall;
        }
    }

    /** 搜索成功 → 更新猜你想搜（web 接口 suggest_keyword 单推荐词；与当前词相同则不重复展示）。 */
    private void updateGuessSection(@Nullable String suggestKeyword) {
        guessWords.clear();
        String kw = keyword.toString().trim();
        if (!TextUtils.isEmpty(suggestKeyword) && !suggestKeyword.trim().equals(kw)) {
            guessWords.add(suggestKeyword.trim());
        }
        rebuildSuggestRows();
    }

    /**
     * 热门搜索：search/square 接口门控拉取（fix-search2：原 trending 接口 404 已换）；
     * 最多展示 6 条；5min 内重进页面直接用缓存不重请；失败按空态（仅列头）。
     */
    private static class CachedWords {
        final String[] words;
        final long at;

        CachedWords(String[] words) {
            this.words = words;
            this.at = System.currentTimeMillis();
        }

        boolean fresh() {
            return System.currentTimeMillis() - at < CACHE_TTL_MS;
        }
    }

    /** term → 联想词条缓存（LRU，主线程访问）。 */
    private static final java.util.LinkedHashMap<String, CachedWords> SUGGEST_CACHE =
            new java.util.LinkedHashMap<String, CachedWords>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<String, CachedWords> eldest) {
                    return size() > SUGGEST_CACHE_MAX;
                }
            };
    private static CachedWords trendingCache;

    /** 热门搜索：square 接口门控拉取；缓存命中免请求；失败按空态（仅列头）。 */
    private void fetchTrending() {
        CachedWords cached = trendingCache;
        if (cached != null && cached.fresh()) {
            setHotWords(cached.words);
            return;
        }
        HomeFetchGate.run(() -> BiliClient.fetchSearchTrending(new BiliClient.Callback<List<String>>() {
            @Override
            public void onSuccess(List<String> words) {
                String[] arr = capWords(words, HOT_MAX_WORDS);
                trendingCache = new CachedWords(arr);
                setHotWords(arr);
            }

            @Override
            public void onError(String reason) {
                android.util.Log.w("SearchActivity", "trending unavailable: " + reason);
                // G-10：接口不可用 → 热门搜索仅保留列头，说明行隐藏（不常驻文案）。
                rebuildSuggestRows();
            }
        }));
    }

    /** 词条截断+去空+trim → 数组（缓存载体）。 */
    private static String[] capWords(List<String> words, int max) {
        java.util.List<String> out = new ArrayList<>();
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

    /** S-5 热门搜索词条落位：全量入 trendingAll（≤10；折叠态显示前 3 条由
     *  {@link #rebuildSuggestRows} 切片）；并触发猜你想搜初始回退补充。 */
    private void setHotWords(String[] words) {
        trendingAll.clear();
        if (words != null) {
            for (String w : words) {
                if (trendingAll.size() >= HOT_MAX_WORDS) {
                    break;
                }
                if (!TextUtils.isEmpty(w)) {
                    trendingAll.add(w.trim());
                }
            }
        }
        refillGuessFromTrending();
        rebuildSuggestRows();
    }

    /**
     * S-2 猜你想搜初始数据：官方初始推荐为内部个性化接口，公开侧无等价物
     * （空 term 联想实测 code=3 返回空、square 仅 trending）→ 按任务口径从
     * 热词补充**不同词条**：跳过热门搜索已展示的折叠 3 条，取其后至多 6 条。
     * 仅在无输入且猜你想搜尚空时补充；输入后由真实联想接管（{@link #setGuessWords}）。
     */
    private void refillGuessFromTrending() {
        if (!TextUtils.isEmpty(keyword.toString().trim())) {
            return; // 有输入 → 联想链路负责，不用热词冒充
        }
        if (!guessWords.isEmpty()) {
            return;
        }
        if (trendingAll.size() <= HOT_COLLAPSED) {
            return; // 热词不足 → 无「不同词条」可补，分区隐藏（不造假数据）
        }
        for (int i = HOT_COLLAPSED;
                i < trendingAll.size() && guessWords.size() < SUGGEST_MAX_WORDS; i++) {
            guessWords.add(trendingAll.get(i));
        }
    }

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
            refillGuessFromTrending(); // S-2：输入清空 → 回到初始态（热词回退补充）
            rebuildSuggestRows();
            return;
        }
        CachedWords cached = SUGGEST_CACHE.get(kw);
        if (cached != null && cached.fresh()) {
            setGuessWords(cached.words, kw);
            return;
        }
        HomeFetchGate.run(new Runnable() {
            @Override
            public void run() {
                suggestRequests++;
                final int reqNo = suggestRequests;
                BiliClient.fetchSearchSuggest(kw, new BiliClient.Callback<List<String>>() {
                    @Override
                    public void onSuccess(List<String> words) {
                        String[] arr = capWords(words, SUGGEST_MAX_WORDS);
                        SUGGEST_CACHE.put(kw, new CachedWords(arr));
                        setGuessWords(arr, kw);
                        android.util.Log.i("SearchActivity",
                                "suggest ok kw=" + kw + " n=" + arr.length + " req#" + reqNo);
                    }

                    @Override
                    public void onError(String reason) {
                        // 风控/接口不可用：保持现有词条（含此前搜索 suggest_keyword），不弹错误文案。
                        android.util.Log.w("SearchActivity",
                                "suggest unavailable kw=" + kw + ": " + reason + " req#" + reqNo);
                    }
                });
            }
        });
    }

    /** 联想词条 → 猜你想搜列（排除与当前输入相同的词；空列仅余列头=官方空态）。 */
    private void setGuessWords(String[] words, String kw) {
        guessWords.clear();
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
        refillGuessFromTrending(); // S-2：清空后恢复初始态（猜你想搜由热词回退补充）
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
        // S-5：任何搜索触发都退回搜索态（榜单态下点词条/回车 → 恢复搜索结果区）。
        contentMode = MODE_SEARCH;
        applyResultTabState();
        String kw = keyword.toString().trim();
        if (TextUtils.isEmpty(kw)) {
            // S-5 缺陷修复（C4_rank_retry 叠字）：stateText 以 layout_gravity=center 叠在结果
            // RecyclerView 上方，空输入态必须先清空结果区（榜单/搜索旧卡），否则提示文案叠卡。
            cards.clear();
            adapter.clearSearchInfo();
            adapter.setItems(new ArrayList<>(cards));
            showState(getString(R.string.search_input_hint));
            return;
        }
        page = 0;
        numPages = 0;
        hasMore = false;
        cards.clear();
        adapter.clearSearchInfo();
        adapter.setItems(new ArrayList<>(cards));
        doSearchPage(1);
    }

    private void doSearchPage(final int nextPage) {
        if (searching) {
            return;
        }
        final String kw = keyword.toString().trim();
        if (TextUtils.isEmpty(kw)) {
            return;
        }
        searching = true;
        hideState();
        showLoading(true);
        // S-4：原始解析请求（含 pubdate；写范围禁改 Models/BiliClient → 搜索页自带同口径请求，
        // 仍经 HomeFetchGate ≥2s 全局串行门控）；排序随 currentOrder
        // （复审⑧：默认排序/新发布/播放多 → totalrank/pubdate/click）。
        HomeFetchGate.run(() -> fetchSearchPage(kw, nextPage, currentOrder,
                new BiliClient.Callback<RawSearchPage>() {
                    @Override
                    public void onSuccess(RawSearchPage parsed) {
                        searching = false;
                        showLoading(false);
                        RawSearchPage.RawData data = parsed == null ? null : parsed.data;
                        page = data == null || data.page <= 0 ? nextPage : data.page;
                        numPages = data == null ? 0 : data.numPages;
                        hasMore = numPages > 0 && page < numPages;
                        if (nextPage == 1) {
                            cards.clear();
                        }
                        cards.addAll(convertSearch(data == null ? null : data.result));
                        adapter.setItems(new ArrayList<>(cards));
                        if (cards.isEmpty()) {
                            showState(getString(R.string.search_state_empty));
                        }
                        // 复审⑧ 猜你想搜：搜索结果 suggest_keyword（真实推荐词）
                        updateGuessSection(data == null ? null : data.suggestKeyword);
                        // focus-nav-fix D8：联想词提交 → 结果到达后焦点送进结果网格
                        // （仅首页；分页不动焦点）。
                        if (nextPage == 1 && pendingSubmitFocus) {
                            pendingSubmitFocus = false;
                            scheduleSubmitFocusIntoResults();
                        }
                    }

                    @Override
                    public void onError(String reason) {
                        // EMU-08-pixel-diff 可观测性：失败原因此前被静默丢弃，412/风控在
                        // logcat 无痕迹。仅记录 reason（HTTP 码/接口 code/错误类别文案），
                        // 不含 Cookie 或任何凭据值；错误 UI 行为不变。
                        android.util.Log.w("SearchActivity", "search page failed: " + reason);
                        searching = false;
                        showLoading(false);
                        pendingSubmitFocus = false; // focus-nav-fix D8：失败清陈旧标志
                        // 已有结果在屏：分页失败不覆盖结果区（错误文案仅在全空时提示，
                        // 避免"加载失败"叠在卡片上）。
                        if (cards.isEmpty()) {
                            showState(getString(R.string.search_state_error));
                        }
                    }
                }));
    }

    // ---------------------------------------------------------------- S-4 原始搜索解析（pubdate）

    /**
     * 原始搜索响应（search/type 信封；仅搜索页消费字段）。S-4 官方结果卡 tv_info 需
     * 发布日期：web search/type 逐条含 pubdate（unix 秒，实测确认），但 Models.SearchResult
     * 未映射该字段，且本任务写范围禁改 Models/BiliClient → 搜索页自带同口径请求
     * （同 endpoint/UA/Referer/Cookie/门控），Gson 解析本私有结构后注入结果卡。
     */
    private static class RawSearchPage {
        int code;
        String message;
        RawData data;

        static class RawData {
            int page;
            int numPages;

            @SerializedName("suggest_keyword")
            String suggestKeyword;
            List<RawResult> result;
        }

        static class RawResult {
            String type;
            String bvid;
            String title;
            String author;
            String pic;
            long play;
            String duration;
            long pubdate;
            /** FAIL#7 角标：官方嵌套 badge 对象（BadgeContent 口径；web 接口实测无此键 → null）。 */
            Models.SearchBadge badge;
            /** FAIL#7 角标：web search/type 实测平面 corner 字符串（服务端驱动，多为空）。 */
            String corner;
        }
    }

    /** 原始搜索 GET（与 BiliClient.search 同口径：UA/Referer/Cookie 一致，主线程回调）。 */
    private void fetchSearchPage(final String kw, final int nextPage, final String order,
                                 final BiliClient.Callback<RawSearchPage> cb) {
        String url;
        try {
            url = BiliClient.BASE + "/x/web-interface/search/type?search_type=video&keyword="
                    + URLEncoder.encode(kw, "UTF-8")
                    + "&page=" + nextPage + "&order=" + order;
        } catch (java.io.UnsupportedEncodingException e) {
            MAIN_HANDLER.post(() -> cb.onError("关键词编码失败"));
            return;
        }
        Request.Builder builder = new Request.Builder()
                .url(url)
                .header("User-Agent", BiliClient.UA)
                .header("Referer", BiliClient.REFERER)
                .header("Accept", "application/json, text/plain, */*");
        // 登录态沿用 BiliClient 同款：AuthSession Cookie 优先，未登录带 buvid3。
        String authCookie = AuthSession.getCookieHeader();
        String cookie = authCookie != null ? authCookie : "buvid3=" + Prefs.buvid3();
        if (cookie != null && !cookie.isEmpty()) {
            builder.header("Cookie", cookie);
        }
        // fix-search-ime 可观测性：请求实际发起处打 GET 日志（仅 URL；Cookie 在 header
        // 不入 URL，无敏感值外泄）——避免再以「logcat 没有 GET」误判搜索链路坏了。
        android.util.Log.d("SearchActivity", "GET " + url);
        SEARCH_HTTP.newCall(builder.get().build()).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, java.io.IOException e) {
                String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                android.util.Log.w("SearchActivity", "search request failed", e);
                MAIN_HANDLER.post(() -> cb.onError("网络请求失败：" + detail));
            }

            @Override
            public void onResponse(Call call, Response response) {
                try {
                    ResponseBody body = response.body();
                    String text = body == null ? "" : body.string();
                    if (!response.isSuccessful()) {
                        MAIN_HANDLER.post(() -> cb.onError("HTTP " + response.code()));
                        return;
                    }
                    RawSearchPage parsed = SEARCH_GSON.fromJson(text, RawSearchPage.class);
                    if (parsed == null) {
                        MAIN_HANDLER.post(() -> cb.onError("响应解析为空"));
                    } else if (parsed.code != 0) {
                        MAIN_HANDLER.post(() -> cb.onError("接口返回 code=" + parsed.code
                                + (parsed.message == null || parsed.message.isEmpty()
                                ? "" : " " + parsed.message)));
                    } else if (parsed.data == null) {
                        MAIN_HANDLER.post(() -> cb.onError("接口数据为空"));
                    } else {
                        MAIN_HANDLER.post(() -> cb.onSuccess(parsed));
                    }
                } catch (com.google.gson.JsonSyntaxException e) {
                    android.util.Log.w("SearchActivity", "search json parse failed", e);
                    MAIN_HANDLER.post(() -> cb.onError("响应解析失败"));
                } catch (java.io.IOException e) {
                    android.util.Log.w("SearchActivity", "search read body failed", e);
                    MAIN_HANDLER.post(() -> cb.onError("响应读取失败"));
                } catch (RuntimeException re) {
                    // 兜底：解析/处理链路异常不得击穿 OkHttp 线程（BiliClient.get 同款防御）。
                    android.util.Log.e("SearchActivity", "search response handling crashed", re);
                    MAIN_HANDLER.post(() -> cb.onError("响应处理异常"));
                } finally {
                    response.close();
                }
            }
        });
    }

    /** 原始搜索结果 → VideoCard（标题去 <em> 标签与 HTML 实体；pubdate 注入 tv_info）。 */
    private List<Models.VideoCard> convertSearch(List<RawSearchPage.RawResult> results) {
        List<Models.VideoCard> out = new ArrayList<>();
        if (results == null) {
            return out;
        }
        for (RawSearchPage.RawResult r : results) {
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
            c.owner.name = r.author == null ? "" : r.author;
            c.stat = new Models.Stat();
            c.stat.view = r.play;
            out.add(c);
            // S-4 tv_info 发布日期（官方 off_search.xml tv_info [640,328]）；无 pubdate 留空行。
            if (r.pubdate > 0) {
                adapter.setSearchInfo(r.bvid,
                        DATE_FMT.format(new java.util.Date(r.pubdate * 1000L)));
            }
            // FAIL#7 服务端驱动角标（官方 BadgeView/CornermarkView 语义）：官方嵌套 badge
            // 对象优先；缺失时以 web search/type 实测平面 corner 字符串作 cornerText 兜底
            // （两者均为接口返回值，接口不返回 → 不注入 → 卡片角标 GONE，严禁硬编码文案）。
            Models.SearchBadge badge = r.badge;
            if ((badge == null || TextUtils.isEmpty(badge.cornerText))
                    && !TextUtils.isEmpty(r.corner)) {
                badge = new Models.SearchBadge();
                badge.cornerText = r.corner;
            }
            if (badge != null
                    && (!TextUtils.isEmpty(badge.cornerText) || !TextUtils.isEmpty(badge.cornerImage))) {
                adapter.setSearchBadge(r.bvid, badge);
            }
        }
        return out;
    }

    /** "12:34" / "1:02:33" → 秒；解析失败返回 0。 */
    private static long parseClock(@Nullable String clock) {
        if (TextUtils.isEmpty(clock)) {
            return 0;
        }
        String[] parts = clock.split(":");
        long sec = 0;
        try {
            for (String p : parts) {
                sec = sec * 60 + Long.parseLong(p.trim());
            }
        } catch (NumberFormatException e) {
            return 0;
        }
        return sec;
    }

    private void playVideo(@Nullable Models.VideoCard card) {
        if (card == null) {
            return;
        }
        // S-5 榜单态：PGC 榜卡（bvid 空、cid 承载 season_id）→ season 详情首集 ep_id 播放。
        if (contentMode == MODE_RANK_PGC) {
            playPgcSeason(card);
            return;
        }
        if (TextUtils.isEmpty(card.bvid)) {
            return;
        }
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra(PlayerActivity.EXTRA_BVID, card.bvid);
        intent.putExtra(PlayerActivity.EXTRA_TITLE, card.title);
        startActivity(intent);
    }

    /**
     * S-5 PGC 榜单卡播放：season_id（card.cid，仅榜单态读取）→ season 详情取首集 ep_id →
     * PlayerActivity pgc 播放分支（EXTRA_EP_ID）。无可用剧集按 GM-032 状态层提示。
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
                    showState(getString(R.string.search_state_error));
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
     * fix-search-ui 中列适配器（官方 off_search.xml hot_words_view 三分区）。
     *
     * <p>写范围限制（SuggestAdapter.java 禁改）→ 本类内嵌于 SearchActivity 取代其承载
     * 新行型；复用既有 item_search_suggest_header / item_search_suggest 行布局
     * （行高 42px=28dp 口径不变）。行型：
     * <ul>
     *   <li>HEADER 分区头（猜你想搜/热门搜索/榜单，不可聚焦）；</li>
     *   <li>ITEM 词条（可聚焦可点 → 填入搜索框并搜索）；</li>
     *   <li>ACTION 「查看全部/收起」（可聚焦可点 → 展开/折叠该分区）；</li>
     *   <li>RANK 榜单入口（可聚焦可点 → 结果区加载对应真实榜单）。</li>
     * </ul>
     * 除 HEADER 外所有行 focusable=true + focusableInTouchMode=true（遥控可达）。
     */
    static class MiddleAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        static final int T_HEADER = 0;
        static final int T_ITEM = 1;
        static final int T_ACTION = 2;
        static final int T_RANK = 3;

        /** ACTION 行所属分区（切换展开态用）。 */
        static final int SEC_GUESS = 0;
        static final int SEC_HOT = 1;

        /** 行数据：type + 文案 + 是否可聚焦 + 分区/榜单键。 */
        static class Row {
            final int type;
            final String text;
            final boolean focusable;
            final int section;
            final int rankKey;

            private Row(int type, String text, boolean focusable, int section, int rankKey) {
                this.type = type;
                this.text = text;
                this.focusable = focusable;
                this.section = section;
                this.rankKey = rankKey;
            }

            static Row header(String text) {
                return new Row(T_HEADER, text, false, -1, -1);
            }

            static Row item(String text) {
                return new Row(T_ITEM, text, true, -1, -1);
            }

            static Row action(String text, int section) {
                return new Row(T_ACTION, text, true, section, -1);
            }

            static Row rank(String text, int rankKey) {
                return new Row(T_RANK, text, true, -1, rankKey);
            }
        }

        /** 行点击回调（主线程）。 */
        interface Listener {
            void onWordClick(String word);

            void onActionClick(int section);

            void onRankClick(int rankKey);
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
                ((HeaderHolder) holder).title.setText(row.text);
            } else if (holder instanceof TextHolder) {
                final TextHolder h = (TextHolder) holder;
                h.text.setText(row.text);
                // 遥控可达性：ITEM/ACTION/RANK 一律可聚焦（含触摸模式窗口）。
                h.itemView.setFocusable(row.focusable);
                h.itemView.setFocusableInTouchMode(row.focusable);
                if (row.focusable && listener != null) {
                    h.itemView.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            if (row.type == T_ITEM) {
                                listener.onWordClick(row.text);
                            } else if (row.type == T_ACTION) {
                                listener.onActionClick(row.section);
                            } else if (row.type == T_RANK) {
                                listener.onRankClick(row.rankKey);
                            }
                        }
                    });
                } else {
                    h.itemView.setOnClickListener(null);
                }
            }
        }

        static class HeaderHolder extends RecyclerView.ViewHolder {
            final TextView title;

            HeaderHolder(@NonNull View v) {
                super(v);
                title = v.findViewById(R.id.suggest_header_text);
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
     * （updateGuessSection → rebuildSuggestRows → notifyDataSetChanged）会回收持焦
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
            first = tabVideo != null ? tabVideo : systemTab;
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
