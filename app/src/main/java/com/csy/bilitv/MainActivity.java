package com.csy.bilitv;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Html;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewStub;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioGroup;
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

    private static final String[] TAB_TITLES = {
            "首页", "推荐", "影视", "动画", "番剧", "国创", "电影", "纪录片", "电视剧",
            "直播", "搜索", "我的"};

    private static final int KIND_HOME = 0;
    private static final int KIND_RCMD = 1;
    private static final int KIND_POPULAR = 2;
    private static final int KIND_PGC = 3;
    private static final int KIND_LIVE = 4;
    private static final int KIND_SEARCH = 5;
    private static final int KIND_MINE = 6;

    private static final int[] TAB_KINDS = {
            KIND_HOME, KIND_RCMD, KIND_POPULAR,
            KIND_PGC, KIND_PGC, KIND_PGC, KIND_PGC, KIND_PGC, KIND_PGC,
            KIND_LIVE, KIND_SEARCH, KIND_MINE};

    /** PGC 分区类型：动画/番剧=season_type 1（BiliTV PGC 分类学下二者同源，见 REPORT）。 */
    private static final int[] TAB_PGC_TYPES = {
            0, 0, 0,
            BiliClient.PGC_SEASON_ANIME, BiliClient.PGC_SEASON_ANIME,
            BiliClient.PGC_SEASON_CHINESE_ANIME, BiliClient.PGC_SEASON_MOVIE,
            BiliClient.PGC_SEASON_DOCUMENTARY, BiliClient.PGC_SEASON_TELEPLAY,
            0, 0, 0};

    private static final int TAB_SEARCH = 10;
    private static final int TAB_LIVE = 9;
    private static final int TAB_MINE = 11;

    private static final int REQ_LOGIN = 0x1001;

    // ---------------------------------------------------------------- 视图

    private android.widget.FrameLayout contentRoot;
    private View tabScroll;
    private LinearLayout tabRow;
    private LinearLayout bubbleList;
    private TextView tvTime;

    private View[] tabViews = new View[TAB_TITLES.length];
    private int selectedTab = -1;

    /** 每个 tab 的内容页（懒加载缓存）。 */
    private final View[] pages = new View[TAB_TITLES.length];
    /** feed 类页面（懒加载缓存，按 tab 索引）。 */
    private final FeedPage<?>[] feedPages = new FeedPage<?>[TAB_TITLES.length];
    private final boolean[] tabStarted = new boolean[TAB_TITLES.length];

    // 首页
    private ScrollView homeScroll;
    private View homeStateView;
    private ProgressBar homeStateProgress;
    private TextView homeStateText;
    private Button homeRetryButton;
    private boolean homeLoaded;
    private boolean homeLoading;
    private RankAdapter rankAdapter;
    /** 气泡行视图（搜索/账号/直播）：遥控 UP 进入与行内遍历用。 */
    private final List<View> bubbleViews = new ArrayList<>();
    private final List<Models.VideoCard> homeCards = new ArrayList<>();
    private View[] homeSmallCards = new View[6];
    private View homeBigCard;
    private ImageView homeLoginAvatar;
    private TextView homeLoginUname;
    private TextView homeLoginVip;
    private Button homeLoginButton;
    private Button homeLogoutButton;

    // 搜索
    private KeywordEditText keywordEdit;
    private FeedPage<Models.VideoCard> searchFeed;
    private String lastKeyword = "";

    // 我的
    private ScrollView mineScroll;
    private ImageView mineAvatar;
    private TextView mineUname;
    private TextView mineVipStatus;
    private Button mineLoginButton;
    private Button mineLogoutButton;
    private RadioGroup qualityGroup;
    private boolean navRefreshing;

    private final Handler clockHandler = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat clockFormat =
            new SimpleDateFormat("HH:mm", Locale.CHINA);

    // ---------------------------------------------------------------- 生命周期

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Prefs.init(this);
        AuthSession.init(this);
        setContentViewScaled(R.layout.activity_main);

        contentRoot = findViewById(R.id.content_root);
        tabScroll = findViewById(R.id.tab_scroll);
        tabRow = findViewById(R.id.tab_row);
        bubbleList = findViewById(R.id.bubble_list);
        tvTime = findViewById(R.id.tv_time);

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

        buildBubbles();
        buildTabs();
        selectTab(0);

        // 初始焦点落在第一个 tab（首页），焦点即选中
        tabScroll.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (tabViews.length > 0) {
                    tabViews[0].requestFocus();
                }
            }
        }, 100);
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateTime();
        clockHandler.postDelayed(clockTick, 10_000);
        // 回到前台刷新登录态（可能刚登录/登出返回）
        refreshAccountAreas();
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
        addBubble(getString(R.string.bubble_search), new Runnable() {
            @Override
            public void run() {
                selectTab(TAB_SEARCH);
                if (keywordEdit != null) {
                    keywordEdit.requestFocus();
                }
            }
        });
        addBubble(getString(R.string.bubble_account), new Runnable() {
            @Override
            public void run() {
                selectTab(TAB_MINE);
            }
        });
        addBubble(getString(R.string.bubble_live), new Runnable() {
            @Override
            public void run() {
                selectTab(TAB_LIVE);
            }
        });
        // 官方 TV 端同样有历史/收藏入口：新增两个气泡（同款 item_bubble 样式，
        // LEFT/RIGHT 遍历自动纳入 bubbleViews，CENTER 打开对应页面）
        addBubble(getString(R.string.bubble_history), new Runnable() {
            @Override
            public void run() {
                startActivity(new Intent(MainActivity.this, HistoryActivity.class));
            }
        });
        addBubble(getString(R.string.bubble_fav), new Runnable() {
            @Override
            public void run() {
                startActivity(new Intent(MainActivity.this, FavActivity.class));
            }
        });
        // 气泡行内 LEFT/RIGHT 遍历由 onKeyDown 按 bubbleViews 索引处理
        // （不用 setId+nextFocusId 连线，避免覆盖 item_bubble 的 @id/bubble 资源名）
    }

    private void addBubble(String text, final Runnable action) {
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
        bubble.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                action.run();
                // 搜索气泡会 requestFocus 到内容区输入框：焦点离开 tab/气泡区后
                // 无焦点监听触发，需手动同步 tab 行显隐
                tabScroll.post(MainActivity.this::syncTabRowVisibility);
            }
        });
        // 气泡仅焦点高亮，CENTER/点击才触发跳转（避免 UP 到气泡行即误跳转）
    }

    // ---------------------------------------------------------------- 顶栏：Tab 行

    private void buildTabs() {
        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < TAB_TITLES.length; i++) {
            final int index = i;
            View tab = inflater.inflate(R.layout.item_tab, tabRow, false);
            TextView title = tab.findViewById(R.id.tab_title);
            title.setText(TAB_TITLES[i]);
            tab.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectTab(index);
                }
            });
            // iBiliTV MainTitleRecyclerAdapter：焦点即选中切页
            tab.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    if (hasFocus) {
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

        // ---- fix-batch1：图片 tab（官方 0x7f0c012f + vsImageTitleView inflate 机制）----
        // 官方图片 tab 为服务端下发 banner（实测 189-285@1184，不可聚焦，焦点搜索跳过）；
        // 本批占位 = ph_cover（服务端图片未接）。点击行为与官方无数据态一致：无服务端
        // 链接则无动作（不设 OnClickListener）。位置：「首页」之后（官方在「在追」后，
        // 本工程无「在追」tab）。不可聚焦 → LEFT/RIGHT 焦点导航自动跳过，不影响遥控导航。
        View imageTab = inflater.inflate(R.layout.item_tab, tabRow, false);
        imageTab.findViewById(R.id.tab_title).setVisibility(View.GONE);
        imageTab.findViewById(R.id.tab_underline).setVisibility(View.GONE);
        imageTab.findViewById(R.id.tab_sep).setVisibility(View.GONE);
        imageTab.findViewById(R.id.tab_update_badge).setVisibility(View.GONE);
        imageTab.setFocusable(false);
        imageTab.setFocusableInTouchMode(false);
        imageTab.setClickable(false);
        tabRow.addView(imageTab, 1);
        // ViewStub  inflate 后以 ViewStub LayoutParams 接管尺寸：
        // 宽 138.67px(92.44dp, 官方宽参数 0x7f07026f)、高 37.33px(24.89dp)
        ViewStub vsImageTitle = imageTab.findViewById(R.id.vs_image_title_view);
        vsImageTitle.inflate();

        // ---- fix-batch1：「有更新」角标占位数据 ----
        // 官方 follow_update_tex 默认 gone，显隐由追更接口按 tab 驱动（后续接入）；
        // 本批在「推荐」(index 1) 展示占位，验证角标视觉规格（34.13x14.93px 等）。
        if (tabViews.length > 1 && tabViews[1] != null) {
            View badge = tabViews[1].findViewById(R.id.tab_update_badge);
            if (badge != null) {
                badge.setVisibility(View.VISIBLE);
            }
        }

        // ---- fix-batch1：分区管理 tab（官方 0x7f0c03c8，tab 行末尾=官方位置）----
        // 可聚焦入口（selector 三态样式按官方：底 #26eeeeee/#eeeeee、图标 focused 染黑、
        // 文字 #b3ffffff/#212121）。官方点击打开分区管理页（setting_custom_tab），该页面
        // 不在本批范围：点击给出明确提示（不做假跳转、不留空处理器）。
        // 分区管理非内容 tab：聚焦不切页（不触发 selectTab）。
        View regionTab = inflater.inflate(R.layout.item_region_tab, tabRow, false);
        regionTab.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Toast.makeText(MainActivity.this,
                        getString(R.string.region_manage_pending),
                        Toast.LENGTH_SHORT).show();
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

    /** tab 三态视觉（SPEC §1.4 保守复刻）：选中=白字+粉下划线；焦点=加粗；默认=white_70。 */
    private void updateTabVisuals() {
        for (int i = 0; i < tabViews.length; i++) {
            View tab = tabViews[i];
            if (tab == null) {
                continue;
            }
            TextView title = tab.findViewById(R.id.tab_title);
            View underline = tab.findViewById(R.id.tab_underline);
            boolean selected = i == selectedTab;
            boolean focused = tab.hasFocus();
            if (selected) {
                title.setTextColor(androidx.core.content.ContextCompat.getColor(
                        this, R.color.white));
                title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
                underline.setVisibility(View.VISIBLE);
            } else {
                title.setTextColor(androidx.core.content.ContextCompat.getColor(
                        this, R.color.white_70));
                title.setTypeface(android.graphics.Typeface.DEFAULT);
                underline.setVisibility(View.GONE);
            }
            // 焦点加粗（含选中+焦点）
            if (focused && !selected) {
                title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            }
        }
    }

    private void selectTab(int index) {
        if (index < 0 || index >= TAB_TITLES.length) {
            return;
        }
        selectedTab = index;
        updateTabVisuals();

        View page = getOrCreatePage(index);
        if (contentRoot.getChildAt(0) != page) {
            contentRoot.removeAllViews();
            contentRoot.addView(page);
        }

        int kind = TAB_KINDS[index];
        if (kind == KIND_HOME) {
            loadHomeIfNeeded(false);
        } else if (kind == KIND_SEARCH) {
            if (!tabStarted[index]) {
                tabStarted[index] = true;
                if (searchFeed != null) {
                    searchFeed.showEmpty(getString(R.string.search_first));
                }
            }
        } else if (kind == KIND_MINE) {
            refreshMine();
        } else if (!tabStarted[index]) {
            tabStarted[index] = true;
            FeedPage<?> feed = feedPages[index];
            if (feed != null) {
                feed.start();
            }
        }
        scrollTabIntoView(index);
    }

    private void scrollTabIntoView(int index) {
        final View tab = tabViews[index];
        if (tab == null || !(tabScroll instanceof android.widget.HorizontalScrollView)) {
            return;
        }
        tabScroll.post(new Runnable() {
            @Override
            public void run() {
                int target = Math.max(0, tab.getLeft() - getResources()
                        .getDimensionPixelSize(R.dimen.tab_scroll_pad_l));
                ((android.widget.HorizontalScrollView) tabScroll)
                        .smoothScrollTo(target, 0);
            }
        });
    }

    /** tab 行显隐（iBiliTV：焦点进内容区 tab 行消失，UP 恢复；气泡行始终可见）。 */
    private void syncTabRowVisibility() {
        if (tabScroll.hasFocus()) {
            if (tabScroll.getVisibility() != View.VISIBLE) {
                tabScroll.setVisibility(View.VISIBLE);
            }
        } else if (contentRoot.hasFocus()) {
            tabScroll.setVisibility(View.GONE);
        }
    }

    private void restoreTabFocus() {
        tabScroll.setVisibility(View.VISIBLE);
        if (selectedTab >= 0 && selectedTab < tabViews.length) {
            tabViews[selectedTab].requestFocus();
            scrollTabIntoView(selectedTab);
        }
        syncTabRowVisibility();
    }

    /** 当前内容页是否位于顶部（决定 UP 键是否回 tab 行）。 */
    private boolean isCurrentPageAtTop() {
        int kind = TAB_KINDS[selectedTab];
        if (kind == KIND_HOME) {
            return homeScroll == null || homeScroll.getScrollY() == 0;
        }
        if (kind == KIND_MINE) {
            return mineScroll == null || mineScroll.getScrollY() == 0;
        }
        if (kind == KIND_SEARCH) {
            return (keywordEdit != null && keywordEdit.hasFocus())
                    || (searchFeed != null && searchFeed.isAtTop());
        }
        FeedPage<?> feed = feedPages[selectedTab];
        return feed == null || feed.isAtTop();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            // 焦点在 tab 行 → 进入气泡行（官方气泡行位于 tab 行上方；默认焦点搜索
            // 无法到达气泡（审查 §5.4），此处手动聚焦水平方向最近的气泡）
            if (isFocusInTabRow() && focusNearestBubble()) {
                tabScroll.post(this::syncTabRowVisibility);
                return true;
            }
            // 焦点在内容区（含 root 兜底焦点）且内容位于顶部 → 回 tab 行
            boolean inContent = contentRoot.hasFocus()
                    || (findViewById(R.id.root) != null && findViewById(R.id.root).hasFocus());
            if (inContent && isCurrentPageAtTop()) {
                restoreTabFocus();
                return true;
            }
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            // 焦点在气泡行 → 直接回到当前内容页第一个可聚焦卡片
            if (isFocusInBubbleRow() && focusFirstContentCard()) {
                // 焦点离开 tab/气泡区进入内容：tabScroll 与 contentRoot 的焦点监听
                // 都不会触发（焦点未经过它们自身），需手动同步 tab 行显隐
                tabScroll.post(this::syncTabRowVisibility);
                return true;
            }
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            // 焦点在气泡行 → 按 bubbleViews 顺序在搜索/账号/直播间遍历（两端不绕回）
            if (isFocusInBubbleRow() && focusSiblingBubble(keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                return true;
            }
        } else if (keyCode == KeyEvent.KEYCODE_BACK) {
            // tab 行隐藏时 BACK 先恢复 tab 行，再按退出
            if (tabScroll.getVisibility() == View.GONE) {
                restoreTabFocus();
                return true;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    /** 当前焦点是否位于 tab 行。 */
    private boolean isFocusInTabRow() {
        View focused = getCurrentFocus();
        return focused != null && isViewInContainer(focused, tabScroll);
    }

    /** 当前焦点是否位于气泡行。 */
    private boolean isFocusInBubbleRow() {
        View focused = getCurrentFocus();
        return focused != null && isViewInContainer(focused, bubbleList);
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
        return best != null && best.requestFocus();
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
        return bubbleViews.get(next).requestFocus();
    }

    /** 气泡行 DOWN：聚焦当前内容页第一个可聚焦的可见视图。 */
    private boolean focusFirstContentCard() {
        if (selectedTab < 0 || selectedTab >= pages.length || pages[selectedTab] == null) {
            return false;
        }
        View target = findFirstFocusable(pages[selectedTab]);
        return target != null && target.requestFocus();
    }

    /** 先序查找第一个可聚焦的可见视图：自身可聚焦即返回（不深入其子控件，
     *  与默认焦点搜索「DOWN 落到卡片根而非卡内按钮」的行为一致）。 */
    private static View findFirstFocusable(View root) {
        if (root == null || root.getVisibility() != View.VISIBLE) {
            return null;
        }
        if (root.isFocusable()) {
            return root;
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
        return null;
    }

    // ---------------------------------------------------------------- 页面工厂

    private View getOrCreatePage(int index) {
        if (pages[index] != null) {
            return pages[index];
        }
        int kind = TAB_KINDS[index];
        View page;
        switch (kind) {
            case KIND_HOME:
                page = buildHomePage();
                break;
            case KIND_SEARCH:
                page = buildSearchPage();
                break;
            case KIND_MINE:
                page = buildMinePage();
                break;
            default:
                page = buildFeedPage(index);
                break;
        }
        pages[index] = page;
        return page;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private View buildFeedPage(int index) {
        final int kind = TAB_KINDS[index];
        final int tab = index;
        FeedPage<?> feed;
        if (kind == KIND_RCMD) {
            feed = new FeedPage<Models.VideoCard>(this,
                    (page, cb) -> BiliClient.fetchRcmd(page,
                            new BiliClient.Callback<Models.RcmdData>() {
                                @Override
                                public void onSuccess(Models.RcmdData data) {
                                    List<Models.VideoCard> items = data == null
                                            ? null : data.item;
                                    cb.onResult(items, items != null && !items.isEmpty());
                                }

                                @Override
                                public void onError(String reason) {
                                    cb.onError(reason);
                                }
                            }),
                    cb -> new VideoGridAdapter(card -> playVideo(card)),
                    card -> playVideo(card));
        } else if (kind == KIND_POPULAR) {
            feed = new FeedPage<Models.VideoCard>(this,
                    (page, cb) -> BiliClient.fetchPopular(page,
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
                            }),
                    cb -> new VideoGridAdapter(card -> playVideo(card)),
                    card -> playVideo(card));
        } else if (kind == KIND_PGC) {
            final int seasonType = TAB_PGC_TYPES[tab];
            feed = new FeedPage<Season>(this,
                    (page, cb) -> BiliClient.fetchPgcSeasonList(seasonType, page,
                            new BiliClient.Callback<Models.PgcSeasonListData>() {
                                @Override
                                public void onSuccess(Models.PgcSeasonListData data) {
                                    List<Season> items = data == null ? null : data.list;
                                    boolean hasNext = data != null && data.has_next == 1;
                                    cb.onResult(items, hasNext);
                                }

                                @Override
                                public void onError(String reason) {
                                    cb.onError(reason);
                                }
                            }),
                    cb -> new PgcAdapter(season -> playPgc(season)),
                    season -> playPgc(season));
        } else {
            // KIND_LIVE
            feed = new FeedPage<LiveRoom>(this,
                    (page, cb) -> BiliClient.fetchLiveRooms(0, page,
                            new BiliClient.Callback<List<LiveRoom>>() {
                                @Override
                                public void onSuccess(List<LiveRoom> data) {
                                    boolean hasNext = data != null && data.size() >= 20;
                                    cb.onResult(data, hasNext);
                                }

                                @Override
                                public void onError(String reason) {
                                    cb.onError(reason);
                                }
                            }),
                    cb -> new LiveAdapter(room -> playLive(room)),
                    room -> playLive(room));
        }
        feedPages[index] = feed;
        return feed;
    }

    // ---------------------------------------------------------------- 首页（马赛克）

    private View buildHomePage() {
        android.widget.FrameLayout wrapper = new android.widget.FrameLayout(this);
        LayoutInflater inflater = LayoutInflater.from(this);

        homeScroll = new ScrollView(this);
        homeScroll.setId(View.generateViewId());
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

        // 区块标题：官方「会员影视榜奉上~精彩一键直达」(48,561)-(432,588)，
        // 列 padding 43.2 + marginStart 4.8 对齐官方 x=48
        TextView sectionTitle = new TextView(this);
        sectionTitle.setText(R.string.home_section_title);
        sectionTitle.setTextColor(androidx.core.content.ContextCompat.getColor(
                this, R.color.white));
        sectionTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                getResources().getDimension(R.dimen.section_title));
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = 24;
        titleLp.setMarginStart(getResources().getDimensionPixelSize(R.dimen.card_pad));
        column.addView(sectionTitle, titleLp);

        // 排行行：官方 sub_content 横滑（43,602)-(1024,720)，每卡 = 序号区 92x111 +
        // 竖版封面 125x111 + 角标 37x21，卡 pitch 238；数据源 popular 热门接口（rank=序）。
        rankAdapter = new RankAdapter(card -> playVideo(card));
        RecyclerView rankRow = new RecyclerView(this);
        rankRow.setId(View.generateViewId());
        rankRow.setLayoutManager(new LinearLayoutManager(
                this, LinearLayoutManager.HORIZONTAL, false));
        rankRow.setClipToPadding(false);
        // 官方首卡 x=48：列 padding 43.2 + 行 padding 4.8
        int rankPad = getResources().getDimensionPixelSize(R.dimen.card_pad);
        rankRow.setPadding(rankPad, 0, rankPad, 0);
        int rankRowH = getResources().getDimensionPixelSize(R.dimen.rank_card_h);
        LinearLayout.LayoutParams popLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, rankRowH);
        // 官方标题底 588 → 卡顶 604，间距 16px
        popLp.topMargin = dp(10.67f);
        rankRow.setAdapter(rankAdapter);
        column.addView(rankRow, popLp);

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
        homeLoginButton.setOnClickListener(v -> doLogin());
        homeLogoutButton.setOnClickListener(v -> doLogout());
        card.setOnClickListener(v -> {
            if (!AuthSession.isLogin()) {
                doLogin();
            }
        });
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

        BiliClient.fetchRcmd(1, new BiliClient.Callback<Models.RcmdData>() {
            @Override
            public void onSuccess(Models.RcmdData data) {
                homeLoading = false;
                homeLoaded = true;
                bindHomeMosaic(data == null ? null : data.item);
                homeStateView.setVisibility(View.GONE);
            }

            @Override
            public void onError(String reason) {
                homeLoading = false;
                homeStateView.setVisibility(View.VISIBLE);
                homeStateProgress.setVisibility(View.GONE);
                homeStateText.setText(getString(R.string.load_failed,
                        reason == null ? "未知错误" : reason));
                homeRetryButton.setVisibility(View.VISIBLE);
                homeRetryButton.requestFocus();
            }
        });
        BiliClient.fetchPopular(1, new BiliClient.Callback<Models.PopularData>() {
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
        });
    }

    /** 马赛克绑定：items[0]=大卡，[1..2]=右列小卡，[3..6]=第二行小卡。
     *  rcmd 流可能混入无 bvid 的特殊卡（广告/OGV/直播位），过滤后只保留可播视频卡，
     *  避免大卡等槽位绑定到不可播条目（点击无响应）。 */
    private void bindHomeMosaic(@Nullable List<Models.VideoCard> items) {
        homeCards.clear();
        if (items != null) {
            for (Models.VideoCard c : items) {
                if (c != null && !TextUtils.isEmpty(c.bvid)) {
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
    }

    private void onHomeCardActivated(int index) {
        if (index >= homeCards.size()) {
            Toast.makeText(this, "视频信息不完整，无法播放", Toast.LENGTH_SHORT).show();
            return;
        }
        playVideo(homeCards.get(index));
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

    private View buildMinePage() {
        View page = LayoutInflater.from(this).inflate(R.layout.page_mine, null);
        mineScroll = page.findViewById(R.id.mine_scroll);
        mineAvatar = page.findViewById(R.id.iv_avatar);
        mineUname = page.findViewById(R.id.tv_uname);
        mineVipStatus = page.findViewById(R.id.tv_vip_status);
        mineLoginButton = page.findViewById(R.id.btn_login);
        mineLogoutButton = page.findViewById(R.id.btn_logout);

        mineLoginButton.setOnClickListener(v -> doLogin());
        mineLogoutButton.setOnClickListener(v -> doLogout());

        TextView versionText = page.findViewById(R.id.tv_version);
        versionText.setText("BiliTV " + BuildConfig.VERSION_NAME
                + " (build " + BuildConfig.VERSION_CODE + ")");

        qualityGroup = page.findViewById(R.id.rg_quality);
        qualityGroup.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                int qn = qnOfRadio(checkedId);
                if (qn <= 0) {
                    return;
                }
                if (qn >= Prefs.QN_VIP_MIN && !AuthSession.isVip()) {
                    Toast.makeText(MainActivity.this,
                            "1080P 及以上为大会员清晰度，请先登录大会员账号",
                            Toast.LENGTH_SHORT).show();
                    checkQualityRadio(Prefs.getQuality());
                    return;
                }
                Prefs.setQuality(qn);
                Toast.makeText(MainActivity.this,
                        "清晰度已切换为 " + Prefs.qualityLabel(qn),
                        Toast.LENGTH_SHORT).show();
            }
        });
        return page;
    }

    private void refreshMine() {
        refreshAccountAreas();
        applyQualityOptions();
        refreshNavIfLogin();
    }

    // ---------------------------------------------------------------- 账号

    private void doLogin() {
        startActivityForResult(new Intent(this, LoginActivity.class), REQ_LOGIN);
    }

    private void doLogout() {
        AuthSession.clear();
        clampQualityToVip();
        refreshAccountAreas();
        applyQualityOptions();
        // 焦点原在登出按钮，其变 GONE 后显式锚回登录按钮，避免焦点跳走
        if (mineLoginButton != null && mineLoginButton.getVisibility() == View.VISIBLE) {
            mineLoginButton.requestFocus();
        }
        if (homeLoginButton != null && homeLoginButton.getVisibility() == View.VISIBLE) {
            homeLoginButton.requestFocus();
        }
        Toast.makeText(this, "已退出登录", Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_LOGIN && resultCode == RESULT_OK) {
            refreshAccountAreas();
            applyQualityOptions();
            refreshNavIfLogin();
            if (mineLogoutButton != null && mineLogoutButton.getVisibility() == View.VISIBLE) {
                mineLogoutButton.requestFocus();
            }
        }
    }

    /** 按登录态渲染所有账号区（我的页 + 首页用户卡）。 */
    private void refreshAccountAreas() {
        applyAccountTo(mineAvatar, mineUname, mineVipStatus, mineLoginButton, mineLogoutButton);
        applyAccountTo(homeLoginAvatar, homeLoginUname, homeLoginVip,
                homeLoginButton, homeLogoutButton);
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
                    applyQualityOptions();
                } else {
                    // nav 正常返回但 isLogin=false：SESSDATA 已过期，降级为未登录
                    AuthSession.clear();
                    refreshAccountAreas();
                    applyQualityOptions();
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

    // ---------------------------------------------------------------- 清晰度设置

    private static int qnOfRadio(int checkedId) {
        if (checkedId == R.id.rb_q360) {
            return Prefs.QN_360;
        }
        if (checkedId == R.id.rb_q480) {
            return Prefs.QN_480;
        }
        if (checkedId == R.id.rb_q720) {
            return Prefs.QN_720;
        }
        if (checkedId == R.id.rb_q1080) {
            return Prefs.QN_1080;
        }
        if (checkedId == R.id.rb_q1080p) {
            return Prefs.QN_1080P;
        }
        if (checkedId == R.id.rb_q4k) {
            return Prefs.QN_4K;
        }
        return -1;
    }

    private void checkQualityRadio(int qn) {
        if (qualityGroup == null) {
            return;
        }
        int id;
        if (qn == Prefs.QN_360) {
            id = R.id.rb_q360;
        } else if (qn == Prefs.QN_480) {
            id = R.id.rb_q480;
        } else if (qn == Prefs.QN_1080) {
            id = R.id.rb_q1080;
        } else if (qn == Prefs.QN_1080P) {
            id = R.id.rb_q1080p;
        } else if (qn == Prefs.QN_4K) {
            id = R.id.rb_q4k;
        } else {
            id = R.id.rb_q720;
        }
        qualityGroup.check(id);
    }

    /** 按登录态过滤清晰度选项；非大会员钳回 720。 */
    private void applyQualityOptions() {
        if (qualityGroup == null) {
            return;
        }
        boolean vip = AuthSession.isVip();
        int vipVis = vip ? View.VISIBLE : View.GONE;
        qualityGroup.findViewById(R.id.rb_q1080).setVisibility(vipVis);
        qualityGroup.findViewById(R.id.rb_q1080p).setVisibility(vipVis);
        qualityGroup.findViewById(R.id.rb_q4k).setVisibility(vipVis);
        clampQualityToVip();
        checkQualityRadio(Prefs.getQuality());
    }

    private void clampQualityToVip() {
        if (!AuthSession.isVip() && Prefs.getQuality() >= Prefs.QN_VIP_MIN) {
            Prefs.setQuality(Prefs.QN_720);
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