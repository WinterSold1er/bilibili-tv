package com.wintersold1er.bilitv;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Intent;
import android.os.Bundle;
import android.text.Html;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * P0⑧ 搜索页（GM-036/037 + GM-032 状态层；复审⑧右半结构补齐）。
 *
 * <p>官方 off_search.xml 复刻（画布 1024x576，dp=px/1.5，官方 px 1:1）：
 * 左列 = 模式 tabs（系统搜索/手机搜索 128x37 @48/176,48）+ 搜索框（放大镜 15x15 +
 * search_text 217x26 + 下划线）+ 清空/退格功能键（search_top_btn 85x32）+
 * 6x6 自定义键盘（{@link KeyboardView}，键 text_view 34x34，x 起 51 步进 42.5、y 起 221 步进 43）。
 * 中列 = 猜你想搜/热门搜索（官方 hot_words_view [352,592]，词条 42px 行、可聚焦可点 →
 * 填入搜索框并搜索）。右列 = 结果区（官方 [592,1184] 以画布右缘 1024 截断）：
 * 综合/视频 tabs + 排序 chips（默认排序/新发布/播放多 → web order=totalrank/pubdate/click）
 * + 2 列结果网格。
 *
 * <p>接口口径：web 搜索接口无官方 TV 专用接口的 all_tv/tv_ugc 类型，综合/视频两 tab 均
 * 以 search_type=video 查询（BiliClient.search 注释）；排序为 web 标准 order 参数（真实生效）。
 * 猜你想搜 = 输入联想 s.search.bilibili.com/main/suggest（5min 缓存，fix-search2 P2）；
 * 热门搜索 = search/square 接口（5min 缓存，不可用按空态）。
 *
 * <p>输入：屏幕键盘 OK 键追加字符；硬件键盘字符/退格/回车由 {@link #dispatchKeyEvent}
 * 接管（官方键盘无搜索键 → ENTER/IME 触发搜索）。搜索请求经 {@link HomeFetchGate}
 * ≥2s 门控（BiliClient.search 本身不带门控）。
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
    /** 排序指示条列内左缘（官方 title_view 19x3 @717,106 起、随选中 chip 中心移动；列起点 592）。 */
    private static final float[] SORT_INDICATOR_DP = {83.67f, 131f, 173.67f};

    private EditText keywordEdit;
    private KeyboardView keyboard;
    private RecyclerView results;
    private VideoGridAdapter adapter;
    private TextView stateText;
    private TextView loadingBar;
    private ObjectAnimator loadingAnim;

    // ---- 复审⑧ 右半结构视图（模式 tabs / 结果 tabs / 排序 chips / 猜你想搜列） ----
    private TextView systemTab;
    private TextView phoneTab;
    private View systemIndicator;
    private View phoneIndicator;
    private TextView tabOverall;
    private TextView tabVideo;
    private TextView filterLabel;
    private TextView[] sortChips;
    private View sortIndicator;
    private RecyclerView suggestRv;
    private SuggestAdapter suggestAdapter;
    private final List<String> guessWords = new ArrayList<>();
    private final List<String> hotWords = new ArrayList<>();

    // ---- fix-search2 P2：输入联想（猜你想搜）+ 缓存 ----
    /** 联想防抖：停止输入 600ms 后发起（HomeFetchGate 再按 ≥2s 全局串行）。 */
    private static final long SUGGEST_DEBOUNCE_MS = 600L;
    /** 联想/热搜缓存 TTL：5 分钟（任务口径 5-10min）。仅主线程访问。 */
    private static final long CACHE_TTL_MS = 5 * 60 * 1000L;
    /** 猜你想搜最多展示条数（与热门搜索同口径）。 */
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

    private final StringBuilder keyword = new StringBuilder();
    private final List<Models.VideoCard> cards = new ArrayList<>();
    private int page;
    private int numPages;
    private boolean searching;
    private boolean hasMore;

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
        keyboard = findViewById(R.id.keyboard_view);
        results = findViewById(R.id.search_results);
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

        // 复审⑧ 猜你想搜/热门搜索列（官方 hot_words_view）
        suggestRv = findViewById(R.id.hot_words_view);
        suggestAdapter = new SuggestAdapter();
        suggestRv.setLayoutManager(new LinearLayoutManager(this));
        suggestRv.setAdapter(suggestAdapter);
        suggestAdapter.setOnSuggestClickListener(this::onSuggestClick);
        rebuildSuggestRows();
        fetchTrending(); // G-10 热门搜索：门控请求 trending 接口；不可用/空 → 仅保留列头（说明行隐藏，不常驻文案）

        // G-11：搜索结果卡样式（216px 满宽/cover 126px，两列右缘贴边/右边距 0）。
        adapter = new VideoGridAdapter(this::playVideo, true);
        results.setLayoutManager(new GridLayoutManager(this, GRID_SPAN));
        results.setAdapter(adapter);
        results.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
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

    /** 绑定模式 tabs（系统/手机搜索）、结果 tabs（综合/视频）、排序 chips 与指示条。 */
    private void bindSearchTabs() {
        systemTab = findViewById(R.id.search_system_tab);
        phoneTab = findViewById(R.id.search_phone_tab);
        systemIndicator = findViewById(R.id.search_system_tab_indicator);
        phoneIndicator = findViewById(R.id.search_phone_tab_indicator);
        tabOverall = findViewById(R.id.search_tab_overall);
        tabVideo = findViewById(R.id.search_tab_video);
        filterLabel = findViewById(R.id.search_filter_label);
        sortChips = new TextView[]{
                findViewById(R.id.search_sort_default),
                findViewById(R.id.search_sort_new),
                findViewById(R.id.search_sort_play)};
        sortIndicator = findViewById(R.id.search_sort_indicator);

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
            showState(getString(R.string.search_phone_hint));
        } else {
            hideState();
        }
    }

    /** 结果 tab：0=综合 / 1=视频。web 搜索接口无官方 all_tv/tv_ugc 类型（TV 专用接口），
     *  两 tab 均以 search_type=video 查询（BiliClient.search 注释），切换即按当前排序重查。 */
    private void selectResultTab(int idx) {
        currentTab = idx;
        applyResultTabState();
        if (!TextUtils.isEmpty(keyword.toString().trim())) {
            doSearch();
        }
    }

    private void applyResultTabState() {
        tabOverall.setSelected(currentTab == 0);
        tabVideo.setSelected(currentTab == 1);
        filterLabel.setText(currentTab == 0 ? R.string.search_tab_overall : R.string.search_tab_video);
    }

    /** 排序 chip：默认排序/新发布/播放多 → order=totalrank/pubdate/click，重查第一页。 */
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
            doSearch();
        }
    }

    /** 排序指示条随选中 chip 中心移动（官方 title_view @717,106 口径）。 */
    private void moveSortIndicator(int idx) {
        android.widget.FrameLayout.LayoutParams lp =
                (android.widget.FrameLayout.LayoutParams) sortIndicator.getLayoutParams();
        lp.leftMargin = Math.round(SORT_INDICATOR_DP[idx] * getResources().getDisplayMetrics().density);
        sortIndicator.setLayoutParams(lp);
    }

    /** 猜你想搜词条点击：填入搜索框并搜索（官方词条行行为）。 */
    private void onSuggestClick(String word) {
        if (TextUtils.isEmpty(word)) {
            return;
        }
        keyword.setLength(0);
        keyword.append(word);
        keywordEdit.setText(keyword.toString());
        doSearch();
    }

    /** 重建猜你想搜/热门搜索列：guessWords 来自搜索结果 suggest_keyword；
     *  hotWords 来自 trending 接口（失败/不可用 → 空态提示，复审⑧授权）。 */
    /**
     * G-10：猜你想搜/热门搜索列重建。词条来自 suggest_keyword（搜索结果）/
     * trending 接口（{@link #fetchTrending}）；接口不可用/空时**只保留列头，
     * 不展示常驻说明文案**（审计 REMAINING-GAPS2 G-10：隐藏说明行）。
     * 词条行经 {@link SuggestAdapter.Row#item} 保持可聚焦可点。
     */
    private void rebuildSuggestRows() {
        List<SuggestAdapter.Row> rows = new ArrayList<>();
        // G5-05：猜你想搜初始为空（官方初始推荐为内部 API 驱动，无公开等价
        // 接口：空 term 联想返回空、square 仅 trending）——无数据时隐藏列头，
        // 避免「标题下为空」的空态残留；搜索后拿到 suggest_keyword 再展示。
        if (!guessWords.isEmpty()) {
            rows.add(SuggestAdapter.Row.header(getString(R.string.search_guess_title)));
            for (String w : guessWords) {
                rows.add(SuggestAdapter.Row.item(w));
            }
        }
        rows.add(SuggestAdapter.Row.header(getString(R.string.search_hot_title)));
        for (String w : hotWords) {
            rows.add(SuggestAdapter.Row.item(w));
        }
        suggestAdapter.setRows(rows);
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
                String[] arr = capWords(words, SUGGEST_MAX_WORDS);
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

    private void setHotWords(String[] words) {
        hotWords.clear();
        if (words != null) {
            for (String w : words) {
                if (hotWords.size() >= SUGGEST_MAX_WORDS) {
                    break;
                }
                hotWords.add(w);
            }
        }
        rebuildSuggestRows();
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

    private void appendChar(char c) {
        if (keyword.length() >= MAX_KEYWORD_LEN) {
            return;
        }
        keyword.append(c);
        keywordEdit.setText(keyword.toString());
        scheduleSuggestFetch();
    }

    private void backspace() {
        if (keyword.length() == 0) {
            return;
        }
        keyword.deleteCharAt(keyword.length() - 1);
        keywordEdit.setText(keyword.toString());
        scheduleSuggestFetch();
    }

    private void clearKeyword() {
        keyword.setLength(0);
        keywordEdit.setText("");
        // 清空不拉联想：取消待决防抖并清猜你想搜列（热门搜索列保留）。
        if (pendingSuggest != null) {
            suggestHandler.removeCallbacks(pendingSuggest);
            pendingSuggest = null;
        }
        guessWords.clear();
        rebuildSuggestRows();
    }

    /** 硬件键盘接管：字符输入/退格/回车搜索（屏幕键盘无搜索键，官方亦然）。 */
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
                appendChar(Character.toUpperCase(c));
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    // ---------------------------------------------------------------- 搜索

    private void doSearch() {
        String kw = keyword.toString().trim();
        if (TextUtils.isEmpty(kw)) {
            showState(getString(R.string.search_input_hint));
            return;
        }
        page = 0;
        numPages = 0;
        hasMore = false;
        cards.clear();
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
        // BiliClient.search 无门控 → HomeFetchGate.run 包裹（全局 ≥2s 串行槽）；
        // 排序随 currentOrder（复审⑧：默认排序/新发布/播放多 → totalrank/pubdate/click）。
        HomeFetchGate.run(() -> BiliClient.search(kw, nextPage, currentOrder,
                new BiliClient.Callback<Models.SearchData>() {
                    @Override
                    public void onSuccess(Models.SearchData data) {
                        searching = false;
                        showLoading(false);
                        page = data == null || data.page <= 0 ? nextPage : data.page;
                        numPages = data == null ? 0 : data.numPages;
                        hasMore = numPages > 0 && page < numPages;
                        List<Models.SearchResult> rs = data == null || data.result == null
                                ? new ArrayList<Models.SearchResult>() : data.result;
                        if (nextPage == 1) {
                            cards.clear();
                        }
                        cards.addAll(convertSearch(rs));
                        adapter.setItems(new ArrayList<>(cards));
                        if (cards.isEmpty()) {
                            showState(getString(R.string.search_state_empty));
                        }
                        // 复审⑧ 猜你想搜：搜索结果 suggest_keyword（真实推荐词）
                        updateGuessSection(data == null ? null : data.suggestKeyword);
                    }

                    @Override
                    public void onError(String reason) {
                        searching = false;
                        showLoading(false);
                        // 已有结果在屏：分页失败不覆盖结果区（错误文案仅在全空时提示，
                        // 避免"加载失败"叠在卡片上）。
                        if (cards.isEmpty()) {
                            showState(getString(R.string.search_state_error));
                        }
                    }
                }));
    }

    /** 搜索结果 → VideoCard（标题去 <em> 标签与 HTML 实体；与 MainActivity 搜索同构）。 */
    private List<Models.VideoCard> convertSearch(List<Models.SearchResult> results) {
        List<Models.VideoCard> out = new ArrayList<>();
        if (results == null) {
            return out;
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
            c.owner.name = r.author == null ? "" : r.author;
            c.stat = new Models.Stat();
            c.stat.view = r.play;
            out.add(c);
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
        if (card == null || TextUtils.isEmpty(card.bvid)) {
            return;
        }
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra(PlayerActivity.EXTRA_BVID, card.bvid);
        intent.putExtra(PlayerActivity.EXTRA_TITLE, card.title);
        startActivity(intent);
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