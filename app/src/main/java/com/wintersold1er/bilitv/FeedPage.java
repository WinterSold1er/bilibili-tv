package com.wintersold1er.bilitv;

import android.content.Context;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.ConcatAdapter;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 通用内容页：6 列网格 + 加载/失败/空态 + 触底翻页。
 * 数据加载完全由 {@link Loader} 注入（rcmd/popular/PGC/直播/搜索各自实现），
 * 本页只负责状态机与焦点容器，不含任何业务分支。
 */
public class FeedPage<T> extends FrameLayout implements PageController {

    /**
     * TRI-26 预取裕量：官方 LoadMoreHelper.loadMore() 在
     * {@code position >= lastPagePosition - prePosition} 时提前 safeLoadData()，
     * prePosition=2（decoded smali_classes5 dynamicview/LoadMoreHelper.smali:269-320；
     * 本地 decoded 不存在，以 BACKLOG TRI-26 取证为准）。触底判定提前 2 个位置，
     * 使接近底部即开始加载而非末位才加载；loading/done/刷新/空列表门控不变。
     */
    static final int PREFETCH_MARGIN = 2;

    /** 适配器回调：卡片被 CENTER/点击激活。 */
    public interface ItemCallback<T> {
        void onActivate(T item);
    }

    /** 单页数据回调。 */
    public interface PageCallback<T> {
        /** @param hasNext 是否还有下一页 */
        void onResult(List<T> items, boolean hasNext);

        void onError(String reason);
    }

    /** 分页加载器：page 从 1 起。 */
    public interface Loader<T> {
        void fetch(int page, PageCallback<T> cb);
    }

    /** 适配器工厂：由页面注入具体适配器（视频/PGC/直播）。 */
    public interface AdapterFactory<T> {
        FeedAdapter<T> create(ItemCallback<T> callback);
    }

    /** 去重键提取器（null 键表示不参与去重，保留该项）。 */
    public interface KeyExtractor<T> {
        @Nullable
        String keyOf(@Nullable T item);
    }

    private final RecyclerView grid;
    /** fix-home P0：单列行卡模式（推荐 tab）。focus-nav-fix：横向焦点兜底判定用。 */
    private final boolean rowCardMode;
    private final View stateView;
    private final ProgressBar stateProgress;
    private final TextView stateText;
    private final Button retryButton;

    private final Loader<T> loader;
    private final FeedAdapter<T> adapter;

    private final List<T> items = new ArrayList<>();
    /** 跨页去重键集合（按 defaultItemKey / 注入的 KeyExtractor）。 */
    private final Set<String> seenKeys = new HashSet<>();
    @Nullable
    private KeyExtractor<T> keyExtractor;
    private int page = 1;
    private boolean loading;
    private boolean done;
    private String emptyText;

    /**
     * GM-027：网格 header（影视页「热门排行榜」section，MainActivity 经
     * {@link #setHeaderView} 挂载）。null=无 header——无 header 的页面（推荐/
     * 直播/搜索等）不重建适配器、不设 span lookup，行为与改动前完全一致。
     */
    @Nullable
    private View headerView;

    /**
     * fix-live-follow-hist：数据代际。start()/reload() 递增；异步回调携带发出时
     * 的代际，回灌时代际不一致即丢弃——直播广场切换分区（reload）时在途旧分区
     * 回调不得串入新分区列表。首页现有 start() 单飞流不受影响（无并发 reload）。
     *
     * <p>fix-home-tab-refresh：{@link #refreshOnReclick()} 同样递增代际——
     * 静默刷新在途时的旧分页追加回调一律丢弃，防旧数据串入。</p>
     */
    private int fetchGen;

    /**
     * fix-home-tab-refresh：静默刷新在途去重标志。连点当前 Tab 时仅首个点击
     * 发出刷新请求（风控另由 HomeFetchGate ≥2s 串行保证，双闸防请求放大）。
     *
     * <p>复位归属：仅当前代际的刷新回调（过 fetchGen 守卫后）或 {@link #start()}
     * 可清此标志——过期回调不得触碰，否则会把新一次刷新的标志提前清掉，破坏
     * 连点去重与 fetch() 分页门控。</p>
     */
    private boolean refreshInFlight;

    /**
     * fix-coldstart-focus：首屏数据到达监听（MainActivity 注入——冷启动默认 tab
     * 推荐的内容晚到时再收敛一次初始焦点，杜绝焦点永停空 RecyclerView 死容器）。
     * 仅在 fetch() 第 1 页回调过 fetchGen 代际守卫、且首卡布局完成（或确认无项）后
     * 触发；refreshOnReclick 静默刷新不触发（不破坏滚动位置与焦点的既定语义）。
     */
    private Runnable onFirstScreenDataListener;

    public void setOnFirstScreenDataListener(Runnable listener) {
        this.onFirstScreenDataListener = listener;
    }

    /** 注入自定义去重键提取器；null = 使用 {@link #defaultItemKey(Object)}。 */
    public void setKeyExtractor(@Nullable KeyExtractor<T> extractor) {
        this.keyExtractor = extractor;
    }

    /** 已知模型类型的默认去重键：VideoCard=bvid/cid、Season=season_id、LiveRoom=roomid。 */
    @Nullable
    static String defaultItemKey(@Nullable Object item) {
        if (item instanceof Models.VideoCard) {
            Models.VideoCard c = (Models.VideoCard) item;
            if (c.bvid != null && !c.bvid.trim().isEmpty()) {
                return "bvid:" + c.bvid.trim();
            }
            return c.cid > 0 ? "cid:" + c.cid : null;
        }
        if (item instanceof Season) {
            long id = ((Season) item).season_id;
            return id > 0 ? "season:" + id : null;
        }
        if (item instanceof LiveRoom) {
            long id = ((LiveRoom) item).roomid;
            return id > 0 ? "room:" + id : null;
        }
        return null;
    }

    /**
     * 过滤跨页重复项（纯逻辑，JVM 单测可断言）：按 key 去重并登记 seenKeys；
     * key 为空/null 的项不去重、原样保留。入参 null 视为空列表。
     */
    static <T> List<T> filterNewItems(@Nullable List<T> incoming, Set<String> seenKeys,
                                      @Nullable KeyExtractor<T> extractor) {
        List<T> out = new ArrayList<>();
        if (incoming == null) {
            return out;
        }
        for (T item : incoming) {
            if (item == null) {
                continue;
            }
            String key = extractor != null ? extractor.keyOf(item) : defaultItemKey(item);
            if (key == null || key.isEmpty()) {
                out.add(item);
                continue;
            }
            if (seenKeys.add(key)) {
                out.add(item);
            }
        }
        return out;
    }

    public FeedPage(Context context, Loader<T> loader, AdapterFactory<T> adapterFactory,
                    ItemCallback<T> activateCallback) {
        this(context, loader, adapterFactory, activateCallback, false);
    }

    /**
     * fix-home P0：rowCardMode=true 时切换为官方单列行卡模式（推荐 tab：rv_list
     * x=27 单列 346x91 垂直滚动），false 保持 6 列网格（影视/分类等现有数据源）。
     */
    public FeedPage(Context context, Loader<T> loader, AdapterFactory<T> adapterFactory,
                    ItemCallback<T> activateCallback, boolean rowCardMode) {
        super(context);
        this.loader = loader;
        this.rowCardMode = rowCardMode;
        setLayoutParams(new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        grid = new RecyclerView(context);
        grid.setId(View.generateViewId());
        if (rowCardMode) {
            // 官方单列行卡：rv_list x=27 + 列表内边距 16 → 行卡 x=43（off_h3 实测），单列垂直滚动，行卡 346x91。
            grid.setLayoutManager(new LinearLayoutManager(context));
            int indent = dp(context, 28.67f);   // 43px（与 dimen/feed_indent 同口径）
            grid.setPadding(indent, 0, indent, dp(context, 16f));
            grid.setClipToPadding(false);
        } else {
            grid.setLayoutManager(new GridLayoutManager(context, 6));
            int pad = dp(context, 28.8f);   // 网格起始 x=43.2px（SPEC §2.2）
            // 官方 main_initial：6 列封面 170.67x96（16:9）、列 pitch 190px（卡组 180.27 + 间隙 ~9）。
            // GridLayoutManager 列距 = (内容宽)/6，故左 padding 固定 43.2、右 padding 按屏宽反推，
            // 使 6 列 pitch 恰为 190px；窄屏放不下时退回对称 padding。
            int pitch = dp(context, 126.67f);   // 190px
            // 网格在 ScaledLayout 设计画布（1280px）内，右 padding 按画布宽反推，
            // 不能用物理屏宽（电视 1920px 会导致 6 列 pitch 远超设计 190px）。
            int right = UiScale.DESIGN_W_PX - pad - pitch * 6;
            if (right < pad) {
                right = pad;
            }
            int bottom = dp(context, 16f);
            grid.setPadding(pad, 0, right, bottom);
            grid.setClipToPadding(false);
        }
        addView(grid, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        adapter = adapterFactory.create(activateCallback);
        grid.setAdapter(adapter);

        LayoutInflater.from(context).inflate(R.layout.view_page_state, this, true);
        stateView = findViewById(R.id.state_view);
        stateProgress = findViewById(R.id.state_progress);
        stateText = findViewById(R.id.state_text);
        retryButton = findViewById(R.id.retry_button);
        // X-1：触摸模式窗口（5559 实测 isInTouchMode=true）中 requestFocus 对
        // 仅 focusable 的视图静默失败 → 重试按钮统一补 focusableInTouchMode。
        retryButton.setFocusableInTouchMode(true);
        retryButton.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                start();
            }
        });

        grid.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                maybeLoadMore();
            }
        });
        // TRI-27：官方 LoadMoreHelper.dispatchKeyEvent() 在 ACTION_DOWN 且
        // keyCode==DPAD_DOWN(0x14) 时直接 loadMore()（按键直达，不依赖滚动事件）。
        // 仅挂在内容 grid 上：焦点不在 grid 内时监听不触发，顶栏/tab 行不受影响；
        // 恒返回 false 不消费按键，焦点 DOWN 移动保持默认行为。
        grid.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (event.getAction() == KeyEvent.ACTION_DOWN
                        && keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    onDpadDownLoadMore();
                }
                return false;
            }
        });
    }

    /** 重置并加载第 1 页。 */
    public void start() {
        fetchGen++;
        // fix-home-tab-refresh：全量重载优先于在途静默刷新（其回调随后被代际守卫丢弃）
        refreshInFlight = false;
        // 显式重载语义：在途旧请求的回调已被代际守卫丢弃，loading 复位保证
        // 新第 1 页请求立即发出（原 loading 门控会让 start-while-loading 空转）。
        loading = false;
        items.clear();
        seenKeys.clear();
        page = 1;
        done = false;
        adapter.setItems(items);
        fetch(1);
    }

    /**
     * fix-live-follow-hist：显式重载（直播广场切换分区调用）。与 {@link #start()}
     * 同语义——代际守卫丢弃在途旧分区回调，立即按新数据源拉第 1 页。
     */
    public void reload() {
        start();
    }

    /**
     * GM-027：挂载/卸载网格 header（影视页「热门排行榜」section）。
     *
     * <p>实现：ConcatAdapter(header 单项适配器, 数据适配器) +
     * GridLayoutManager.setSpanSizeLookup——header 占满 6 列（position 0），
     * 数据项各占 1 列（{@link #gridSpanSize}）。header 不参与分页/状态机/
     * 空态（那些是数据适配器语义），仅占网格 position 0；滚动触底翻页判定
     * 经 {@link #shouldLoadMore} 补偿整体位置偏移。</p>
     *
     * <p>headerView == null（卸载/从未挂载）：恢复纯数据适配器并复位 span
     * lookup——推荐/直播/搜索等页行为与改动前完全一致。</p>
     */
    public void setHeaderView(@Nullable View header) {
        if (header == headerView) {
            return;
        }
        headerView = header;
        RecyclerView.LayoutManager lm = grid.getLayoutManager();
        if (headerView == null) {
            grid.setAdapter(adapter);
            if (lm instanceof GridLayoutManager) {
                // 复位为默认 lookup（每位置 1 列 = 未挂载 header 时的原始行为）。
                // 不可传 null：androidx 在下一次 layout 调用 getSpanSize，null 会
                // NPE（当前无卸载调用方，防御性复位）。recyclerview 1.3.2 的
                // SpanSizeLookup 基类为抽象，DefaultSpanSizeLookup 是其具体默认实现
                // （getSpanSize 恒 1，GridLayoutManager 构造时缺省即它）。
                ((GridLayoutManager) lm).setSpanSizeLookup(
                        new GridLayoutManager.DefaultSpanSizeLookup());
            }
            return;
        }
        grid.setAdapter(new ConcatAdapter(new HeaderViewAdapter(headerView), adapter));
        if (lm instanceof GridLayoutManager) {
            ((GridLayoutManager) lm).setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
                @Override
                public int getSpanSize(int position) {
                    // GM-027：网格恒 6 列（构造器 GridLayoutManager(context, 6)）。
                    return gridSpanSize(position, 1);
                }
            });
        }
    }

    /**
     * GM-027 纯函数（可单测）：header span 判定——header 之前的位置占满 6 列，
     * 数据位置各占 1 列；headerCount=0（无 header）时所有位置返回 1。
     */
    static int gridSpanSize(int position, int headerCount) {
        return position < headerCount ? 6 : 1;
    }

    /**
     * GM-027 纯函数（可单测）：滚动触底翻页判定——有 header 时数据区位置整体
     * +headerCount 偏移（header 占 position 0），数据末位 = headerCount +
     * itemCount - 1；无 header（headerCount=0）与原式 last >= itemCount-1 一致。
     * <p>TRI-26：提前 {@link #PREFETCH_MARGIN}（官方 prePosition=2）个位置触发：
     * {@code last >= headerCount + itemCount - 1 - PREFETCH_MARGIN}。itemCount<=0
     * 或 lastVisible 为 NO_POSITION(-1) 时不触发，避免空列表/无可见项首屏误触发；
     * 短列表（itemCount<=PREFETCH_MARGIN+1）阈值自然落在首项附近，与官方
     * prePosition 语义一致（滚动监听仅在真实位移时触发，loading 门控防重复）。</p>
     */
    static boolean shouldLoadMore(int lastVisiblePosition, int headerCount, int itemCount) {
        if (itemCount <= 0 || lastVisiblePosition < 0) {
            return false;
        }
        return lastVisiblePosition >= headerCount + itemCount - 1 - PREFETCH_MARGIN;
    }

    /**
     * fix-home-tab-refresh：重复点击当前 Tab 的内容刷新（显式点击语义）。
     *
     * <p>官方 TV 端重复点击当前 Tab 不刷新；用户期望「点当前 Tab 应刷新该页内容」。
     * 二者以「不破坏滚动位置的静默刷新」调和：显式点击重拉第 1 页，但不清空列表、
     * 不显示加载态、不重置滚动位置与焦点——误触不产生跳顶/焦点丢失体验。</p>
     *
     * <p>两级语义：</p>
     * <ul>
     *   <li>列表为空（空态/上次加载失败）→ 全量重载 {@link #start()}（加载态/失败
     *       重试按钮同语义）；加载中/刷新在途则不重复发请求（当前结果即最新数据，
     *       防连点请求放大）；</li>
     *   <li>列表非空 → 后台重拉第 1 页：成功原位替换（滚动锚点还原、分页游标复位）；
     *       失败/返回空（风控/数据异常）保留旧内容仅轻提示——瞬时异常不清空用户
     *       正在浏览的列表，也不用空态掩盖底层故障。</li>
     * </ul>
     *
     * <p>并发正确性：复用 {@link #fetchGen} 代际守卫——静默刷新递增代际，在途旧
     * 回调（含分页追加）到达即丢弃，防旧数据串入；{@link #refreshInFlight} 对
     * 在途刷新去重；请求经注入 Loader 内的 HomeFetchGate 串行（≥2s）。</p>
     *
     * <p>回调内字段复位顺序（fix-feed-refresh-flag）：与 {@link #fetch(int)} 回调
     * 一致——先过代际守卫、后动状态位（refreshInFlight/loading/items/page/done）。
     * 过期回调若先行清 refreshInFlight，会把期间新发起的一次刷新的标志提前清掉，
     * 导致连点去重失效、fetch() 分页门控放开而与刷新并发（竞态）。</p>
     */
    public void refreshOnReclick() {
        if (items.isEmpty()) {
            if (loading || refreshInFlight) {
                // 加载/刷新在途：不重复发请求，等待当前结果
                return;
            }
            // 空态/上次失败：全量重载（含加载态，失败可重试）
            start();
            return;
        }
        if (refreshInFlight) {
            // 静默刷新在途：连点去重
            return;
        }
        refreshInFlight = true;
        // 递增代际：作废在途旧回调（含分页追加），防旧数据串入新列表
        fetchGen++;
        final int gen = fetchGen;
        final int[] anchor = captureScrollAnchor();
        // 绕过 fetch() 的 loading 门控：分页在途不阻塞显式刷新；
        // 时序正确性由代际守卫保证（旧分页回调到达即丢弃）
        try {
            loader.fetch(1, new PageCallback<T>() {
                @Override
                public void onResult(List<T> result, boolean hasNext) {
                    // 代际守卫先行（与 fetch() 回调同序）：过期回调不得触碰本次
                    // 刷新的任何状态——等待期间发生 start()/reload() 或新一次刷新时，
                    // 在此清 refreshInFlight 会让过期回调污染新刷新的在途去重与
                    // fetch() 分页门控（并发刷新/分页竞态）。
                    if (gen != fetchGen) {
                        return; // 过期回调（期间发生 start/reload/新刷新）：丢弃
                    }
                    refreshInFlight = false;
                    loading = false;
                    if (result == null || result.isEmpty()) {
                        // 刷新返回空（风控/数据异常）：按失败处置——保留旧内容，
                        // 轻提示，不清空列表
                        Toast.makeText(getContext(),
                                getResources().getString(R.string.load_failed,
                                        getResources().getString(R.string.empty)),
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    // 成功：原位替换（第 1 页语义）——先清后写，防 addAll 追加旧列表产生重复
                    items.clear();
                    seenKeys.clear();
                    items.addAll(filterNewItems(result, seenKeys, keyExtractor));
                    page = 1; // 分页游标复位：后续翻页自第 2 页续接
                    done = !hasNext;
                    adapter.setItems(items);
                    hideState();
                    // 静默刷新不破坏滚动位置：还原锚点（新列表缩短时由
                    // LinearLayoutManager 钳制到末屏，不回跳顶部）
                    restoreScrollAnchor(anchor);
                }

                @Override
                public void onError(String reason) {
                    // 同 onResult：守卫先行，过期回调不清新一次刷新的 refreshInFlight
                    if (gen != fetchGen) {
                        return;
                    }
                    refreshInFlight = false;
                    loading = false;
                    // 静默刷新失败：保留旧内容（不清空列表、不弹错误态），仅轻提示
                    Toast.makeText(getContext(),
                            getResources().getString(R.string.load_more_failed,
                                    reason == null ? "未知错误" : reason),
                            Toast.LENGTH_SHORT).show();
                }
            });
        } catch (RuntimeException e) {
            // 同步异常防御：loader 在调度请求前抛出 → 回调永不到达，在此复位标志，
            // 防 refreshInFlight 卡死 true（静默刷新与 fetch() 分页门控被永久锁死）；
            // 复位后原样上抛，不吞异常。
            refreshInFlight = false;
            throw e;
        }
    }

    /**
     * fix-home-tab-refresh：捕获滚动锚点（首个可见 item 位置 + 其顶边到列表顶边
     * 距离），供静默刷新原位替换后还原滚动位置。无可见项时返回 null（还原退化为
     * no-op）。
     */
    private int[] captureScrollAnchor() {
        RecyclerView.LayoutManager lm = grid.getLayoutManager();
        if (!(lm instanceof LinearLayoutManager)) {
            return null;
        }
        LinearLayoutManager lmm = (LinearLayoutManager) lm;
        int pos = lmm.findFirstVisibleItemPosition();
        if (pos == RecyclerView.NO_POSITION) {
            return null;
        }
        View first = lm.findViewByPosition(pos);
        return new int[]{pos, first == null ? 0 : first.getTop()};
    }

    /**
     * fix-home-tab-refresh：静默刷新后还原滚动锚点。新列表缩短时位置钳制到末项
     * （scrollToPositionWithOffset 语义），不回跳顶部。
     */
    private void restoreScrollAnchor(int[] anchor) {
        if (anchor == null || items.isEmpty()) {
            return;
        }
        RecyclerView.LayoutManager lm = grid.getLayoutManager();
        if (!(lm instanceof LinearLayoutManager)) {
            return;
        }
        int pos = Math.min(anchor[0], items.size() - 1);
        ((LinearLayoutManager) lm).scrollToPositionWithOffset(pos, anchor[1]);
    }

    private void fetch(int p) {
        if (loading) {
            return;
        }
        // fix-home-tab-refresh：静默刷新在途时不发起新的分页拉取——刷新将以第 1 页
        // 数据整体替换列表，若此间并发分页请求（与刷新回调同代际），刷新替换后其
        // 追加会把旧分页数据拼进新列表（page 游标失配，下次翻页重复条目）。刷新
        // 完成后滚动事件会重新触发 maybeLoadMore，不丢翻页能力。
        if (refreshInFlight) {
            return;
        }
        loading = true;
        final int gen = fetchGen;
        final int requestedPage = p;
        final int focusPos = focusedAdapterPosition();
        if (items.isEmpty()) {
            showLoading();
        }
        try {
            loader.fetch(p, new PageCallback<T>() {
            @Override
            public void onResult(List<T> result, boolean hasNext) {
                if (gen != fetchGen) {
                    return; // 过期回调（start/reload 后到达）：丢弃，防串页
                }
                loading = false;
                done = !hasNext;
                if (requestedPage <= 1) {
                    // 第 1 页：整表替换（首次加载/重载），去重键集合同步重置。
                    items.clear();
                    seenKeys.clear();
                    List<T> fresh = filterNewItems(result, seenKeys, keyExtractor);
                    items.addAll(fresh);
                    page = 1;
                    adapter.setItems(items);
                } else {
                    // 追加翻页：按去重键过滤重复项，仅插入新尾部保持焦点/滚动位置。
                    List<T> fresh = filterNewItems(result, seenKeys, keyExtractor);
                    if (!fresh.isEmpty()) {
                        items.addAll(fresh);
                        adapter.addItems(fresh);
                    }
                    // 游标仅在成功响应后推进：失败时 page 不变，下次触底重试同一页。
                    page = requestedPage;
                }
                if (items.isEmpty()) {
                    showState(emptyText != null ? emptyText
                            : getResources().getString(R.string.empty), false);
                } else {
                    hideState();
                }
                // fix-coldstart-focus：首屏（第 1 页）数据到达——代际守卫已通过，
                // 待首卡布局完成后通知监听再收敛初始焦点（分页 p>1 不通知）。
                if (p == 1) {
                    notifyFirstScreenReady(gen);
                }
                restoreFocusAfterAppend(requestedPage, focusPos);
            }

            @Override
            public void onError(String reason) {
                handleFetchError(gen, reason);
            }
            });
        } catch (RuntimeException e) {
            // loader.fetch 同步抛错（HomeFetchGate delay<=0 时同步执行 Runnable，
            // 异常会直接冒泡到 MainActivity.selectTab 并使 loading 永久 true）：
            // 复位 loading 并走与 onError 等价的状态/提示，page 不推进可重试同页。
            handleFetchError(gen, e.getMessage() != null ? e.getMessage()
                    : e.getClass().getSimpleName());
        }
    }

    /** fetch 失败处理（异步 onError 与同步异常共用）：过期代际丢弃，page 不推进。 */
    private void handleFetchError(final int gen, String reason) {
        if (gen != fetchGen) {
            return; // 过期回调：丢弃
        }
        loading = false;
        String msg = reason == null ? "未知错误" : reason;
        if (items.isEmpty()) {
            showState(getResources().getString(R.string.load_failed, msg), true);
        } else {
            // 追加失败：保留已有内容，提示后可再次触底重试
            Toast.makeText(getContext(),
                    getResources().getString(R.string.load_more_failed, msg),
                    Toast.LENGTH_SHORT).show();
            done = false;
        }
    }

    private void maybeLoadMore() {
        RecyclerView.LayoutManager lm = grid.getLayoutManager();
        // GridLayoutManager 是 LinearLayoutManager 子类：此处同时覆盖 6 列网格与
        // 推荐 tab 单列行卡（LinearLayoutManager）——旧实现只认 GridLayoutManager，
        // 导致推荐 tab 永远停在 page 1（无无限加载）。
        if (!(lm instanceof LinearLayoutManager)) {
            return;
        }
        int last = ((LinearLayoutManager) lm).findLastVisibleItemPosition();
        // GM-027：有 header 时数据区位置整体 +1 偏移（header 占 position 0）；
        // 无 header 时 headerCount=0，与原式一致。TRI-26 预取裕量见 shouldLoadMore。
        if (shouldTriggerLoadMore(loading, done, refreshInFlight,
                adapter.getItemCount(), last, headerView != null ? 1 : 0)) {
            fetch(page + 1);
        }
    }

    /**
     * 触底翻页门控（纯逻辑，JVM 单测可断言）：loading/done/静默刷新在途/空结果
     * 任一成立均不拉下一页；否则复用 {@link #shouldLoadMore} 的 header 偏移判定。
     * TRI-26 预取裕量由 shouldLoadMore 统一处理，门控顺序不变。
     */
    static boolean shouldTriggerLoadMore(boolean loading, boolean done, boolean refreshing,
                                         int itemCount, int lastVisiblePosition,
                                         int headerCount) {
        if (loading || done || refreshing || itemCount <= 0) {
            return false;
        }
        return shouldLoadMore(lastVisiblePosition, headerCount, itemCount);
    }

    /**
     * TRI-27 DPAD_DOWN 直达加载判定（纯逻辑，JVM 单测可断言）：仅当焦点在
     * 内容列表内（focusedPosition>=0）且满足以下任一条件时才直达加载：
     * <ol>
     *   <li>持焦项已进入预取窗口（距数据末位 ≤ PREFETCH_MARGIN）；或</li>
     *   <li>列表已无法继续下滚（{@code canScrollDown==false}，已到底：滚动
     *       度量 offset+extent 已达 range，见 {@link #canScrollDownFromMetrics}）
     *       且末可见项已进入预取窗口（官方按键直达在末位无位移场景的等价语义）。</li>
     * </ol>
     * 空列表/无焦点/NO_POSITION 不触发；header 偏移与 shouldLoadMore 一致。
     * 门控（loading/done/刷新）由随后的 maybeLoadMore() 二次校验，防重复请求。
     */
    static boolean shouldLoadMoreOnDpadDown(boolean canScrollDown, int focusedPosition,
                                            int lastVisiblePosition, int headerCount,
                                            int itemCount) {
        if (itemCount <= 0 || focusedPosition < 0 || lastVisiblePosition < 0) {
            return false;
        }
        int threshold = headerCount + itemCount - 1 - PREFETCH_MARGIN;
        if (focusedPosition >= threshold) {
            return true;
        }
        return !canScrollDown && lastVisiblePosition >= threshold;
    }

    /**
     * TRI-27：DPAD_DOWN 按键直达加载。仅由 grid 的 OnKeyListener 调用
     * （焦点必在内容列表内），判定通过后复用 maybeLoadMore() 的
     * loading/done/刷新门控与预取判定；翻页失败时 page 不推进且
     * loading/done 复位，故视口已到底时下一次 DOWN 经第二分支可重试同页。
     * 按键本身不消费，焦点移动不受影响。
     */
    private void onDpadDownLoadMore() {
        RecyclerView.LayoutManager lm = grid.getLayoutManager();
        if (!(lm instanceof LinearLayoutManager)) {
            return;
        }
        LinearLayoutManager layout = (LinearLayoutManager) lm;
        int focused = focusedAdapterPosition();
        // recyclerview 1.3.2 的 LayoutManager 只有无参 canScrollVertically
        // （垂直方向能力开关，垂直 LM 恒 true），不能区分已到底；故按滚动
        // 度量判定向下余量：已到底时为 false，第二分支才可达。
        boolean canScrollDown = canScrollDownFromMetrics(
                grid.computeVerticalScrollOffset(),
                grid.computeVerticalScrollExtent(),
                grid.computeVerticalScrollRange());
        if (!shouldLoadMoreOnDpadDown(canScrollDown,
                focused, layout.findLastVisibleItemPosition(),
                headerView != null ? 1 : 0, adapter.getItemCount())) {
            return;
        }
        maybeLoadMore();
    }

    /** 是否还有向下滚动余量（纯逻辑）：offset+extent 尚未到达 range。 */
    static boolean canScrollDownFromMetrics(int scrollOffset, int scrollExtent,
                                            int scrollRange) {
        return scrollOffset + scrollExtent < scrollRange;
    }

    /** 当前焦点是否位于 grid 子项内（返回其 adapter position；否则 NO_POSITION）。 */
    private int focusedAdapterPosition() {
        if (grid.findFocus() == null) {
            return RecyclerView.NO_POSITION;
        }
        View child = grid.getFocusedChild();
        if (child == null) {
            return RecyclerView.NO_POSITION;
        }
        return grid.getChildAdapterPosition(child);
    }

    /**
     * 官方 LoadMoreHelper 焦点保持语义：翻页响应到达后若 RecyclerView 不再持有
     * 焦点，把焦点恢复到请求前的持焦项（同位置），避免追加数据后焦点悬空/跳顶。
     */
    private void restoreFocusAfterAppend(int requestedPage, final int focusPos) {
        if (requestedPage <= 1 || focusPos == RecyclerView.NO_POSITION) {
            return;
        }
        grid.post(new Runnable() {
            @Override
            public void run() {
                // 仅 grid 内无焦点不足以判定焦点丢失：用户在 ≥2s 门控+网络窗口内
                // 主动 UP 到顶栏 tab/气泡行时 grid.findFocus() 同样为 null，
                // 抢回会窃取用户焦点。须确认全局当前焦点确实为 null 才恢复。
                if (!shouldRestoreGridFocus(grid.findFocus() != null,
                        hasGlobalFocus())) {
                    return;
                }
                RecyclerView.LayoutManager lm = grid.getLayoutManager();
                View target = lm == null ? null : lm.findViewByPosition(focusPos);
                if (target == null) {
                    return;
                }
                target.setFocusableInTouchMode(true);
                if (!target.requestFocus()) {
                    target.requestFocusFromTouch();
                }
            }
        });
    }

    /** 是否应把焦点恢复到 grid 持焦项（纯逻辑，JVM 单测可断言）：
     *  仅当 grid 内无焦点 <b>且</b> 全局无焦点时恢复——任一处有焦点都不抢。 */
    static boolean shouldRestoreGridFocus(boolean gridHasFocus, boolean globalHasFocus) {
        return !gridHasFocus && !globalHasFocus;
    }

    /** 全局当前焦点是否存在：Activity.currentFocus 优先（覆盖 tab/气泡等
     *  grid 外视图），回退到根视图 findFocus（非 Activity 上下文）。 */
    private boolean hasGlobalFocus() {
        Context ctx = getContext();
        if (ctx instanceof android.app.Activity) {
            if (((android.app.Activity) ctx).getCurrentFocus() != null) {
                return true;
            }
        }
        View root = getRootView();
        return root != null && root.findFocus() != null;
    }

    /** 内容是否位于顶部（UP 键回 Tab 行的判定）。 */
    public boolean isAtTop() {
        RecyclerView.LayoutManager lm = grid.getLayoutManager();
        if (lm instanceof androidx.recyclerview.widget.LinearLayoutManager) {
            return ((androidx.recyclerview.widget.LinearLayoutManager) lm)
                    .findFirstVisibleItemPosition() <= 0;
        }
        return true;
    }

    /** 官方 BACK → go2Top：列表回到 position 0（焦点回收由 MainActivity 负责）。 */
    @Override
    public void scrollToTop() {
        grid.scrollToPosition(0);
    }

    /** focus-nav-fix：卡内容容器 = feed 网格（单列行卡与 6 列网格同口径）。 */
    @Override
    public View getFeedContainer() {
        return grid;
    }

    /**
     * focus-nav-fix：单列行卡模式（推荐 tab）下，持焦视图位于 feed 容器内即无横向
     * 邻卡——LEFT/RIGHT 消费保持焦点（integrator10 单列 feed 规则），不再放行几何
     * 搜索抛焦点。6 列网格模式返回 false（横移由几何搜索在网格内完成）。
     */
    @Override
    public boolean isSingleColumnCardFocus(View focused) {
        if (!rowCardMode || focused == null) {
            return false;
        }
        View cur = focused;
        while (cur != null) {
            if (cur == grid) {
                return true;
            }
            if (!(cur.getParent() instanceof View)) {
                break;
            }
            cur = (View) cur.getParent();
        }
        return false;
    }

    /**
     * 焦点落到第一张卡（L-1/X-1 修复）。
     *
     * <p>触摸模式窗口（5559 实测 isInTouchMode=true）中 {@code requestFocus()}
     * 对仅 focusable 的视图静默失败 → 官方 topLayer 变体即
     * focusable+focusableInTouchMode 双开。此处三层兜底：
     * ① item 视图补 focusableInTouchMode（LiveSquareAdapter 的卡片 XML 已带，
     *  程序补设覆盖动态构建场景）；② requestFocus 失败退 requestFocusFromTouch；
     * ③ 布局未完成（findViewByPosition==null）时 200ms×10 重试。</p>
     */
    public void focusFirstItem() {
        grid.scrollToPosition(0);
        // GM-027：有 header 时焦点先落 header 内首个可聚焦视图（影视页 =
        // 热门排行榜首 tab）；无 header 走原路径（首卡）。
        if (headerView != null) {
            focusHeaderFirstItemRetry(0);
            return;
        }
        focusFirstItemRetry(0);
    }

    /**
     * GM-027：header 内首个可聚焦视图获焦（pre-order 搜索，不假设 header 内部
     * 结构——影视页 = 热门排行榜首 tab）。有界重试与 {@link #focusFirstItemRetry}
     * 同模式（布局未完成时 200ms×10）。
     */
    private void focusHeaderFirstItemRetry(final int attempt) {
        grid.post(new Runnable() {
            @Override
            public void run() {
                View header = headerView;
                View first = header == null ? null : findFirstFocusableIn(header);
                if (first != null && (first.isLaidOut() || first.getWidth() > 0)) {
                    // X-1 模式：补 focusableInTouchMode + requestFocusFromTouch
                    // 兜底（触摸模式窗口 requestFocus 静默失败，同 focusFirstItemRetry）。
                    first.setFocusableInTouchMode(true);
                    if (!first.requestFocus()) {
                        first.requestFocusFromTouch();
                    }
                    return;
                }
                if (header != null && attempt < 10) {
                    grid.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            focusHeaderFirstItemRetry(attempt + 1);
                        }
                    }, 200);
                }
            }
        });
    }

    /** GM-027：pre-order 首个可聚焦可见视图（无则 null）。 */
    @Nullable
    private static View findFirstFocusableIn(@Nullable View root) {
        if (root == null || root.getVisibility() != View.VISIBLE) {
            return null;
        }
        if (root.isFocusable()) {
            return root;
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findFirstFocusableIn(group.getChildAt(i));
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private void focusFirstItemRetry(final int attempt) {
        grid.post(new Runnable() {
            @Override
            public void run() {
                if (adapter.getItemCount() == 0) {
                    return;
                }
                RecyclerView.LayoutManager lm = grid.getLayoutManager();
                View first = lm == null ? null : lm.findViewByPosition(0);
                if (first == null) {
                    // 布局未完成：延迟重试（上限 10 次 × 200ms）。
                    if (attempt < 10) {
                        grid.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                focusFirstItemRetry(attempt + 1);
                            }
                        }, 200);
                    }
                    return;
                }
                first.setFocusableInTouchMode(true);
                if (!first.requestFocus()) {
                    first.requestFocusFromTouch();
                }
            }
        });
    }

    /**
     * fix-coldstart-focus：首屏数据就绪通知——首卡布局完成后执行监听（MainActivity
     * 据此再收敛初始焦点到首卡），确保监听触发时 RecyclerView 已完成首卡布局
     * （否则调用方 findFirstFocusableCard 仍无子视图可落）。布局未完成时经
     * 200ms×10 有界重试（与 {@link #focusFirstItemRetry} 同模式）；等待期间发生
     * start()/reload()（代际变更）即丢弃——新一代回调会重新通知。列表为空（空态）
     * 无需等待布局，立即通知（调用方按自身口径落 tab 行占位）。
     */
    private void notifyFirstScreenReady(int gen) {
        final Runnable listener = onFirstScreenDataListener;
        if (listener == null) {
            return;
        }
        grid.post(new Runnable() {
            @Override
            public void run() {
                notifyFirstScreenReadyRetry(listener, gen, 0);
            }
        });
    }

    private void notifyFirstScreenReadyRetry(Runnable listener, int gen, int attempt) {
        if (gen != fetchGen) {
            return; // 过期代际（等待期间 start/reload）：丢弃，新代际回调重新通知
        }
        if (adapter.getItemCount() > 0) {
            RecyclerView.LayoutManager lm = grid.getLayoutManager();
            View first = lm == null ? null : lm.findViewByPosition(0);
            if (first == null) {
                // 布局未完成：延迟重试（上限 10 次 × 200ms；超限照常通知，
                // 调用方无卡可落时自行回退 tab 行占位——焦点落点始终确定）。
                if (attempt < 10) {
                    grid.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            notifyFirstScreenReadyRetry(listener, gen, attempt + 1);
                        }
                    }, 200);
                    return;
                }
            }
        }
        listener.run();
    }

    public void showLoading() {
        stateView.setVisibility(View.VISIBLE);
        stateProgress.setVisibility(View.VISIBLE);
        stateText.setText(R.string.loading);
        retryButton.setVisibility(View.GONE);
    }

    public void showState(String text, boolean withRetry) {
        stateView.setVisibility(View.VISIBLE);
        stateProgress.setVisibility(View.GONE);
        stateText.setText(text);
        retryButton.setVisibility(withRetry ? View.VISIBLE : View.GONE);
        if (withRetry) {
            // X-1：触摸模式窗口 requestFocus 静默失败 → requestFocusFromTouch 兜底。
            if (!retryButton.requestFocus()) {
                retryButton.requestFocusFromTouch();
            }
        }
    }

    public void showEmpty(String text) {
        showState(text, false);
    }

    public void setEmptyText(String text) {
        emptyText = text;
    }

    public void hideState() {
        stateView.setVisibility(View.GONE);
    }

    public RecyclerView getGrid() {
        return grid;
    }

    /**
     * GM-027：网格 header 单项适配器（固定 1 个外部 View；挂载/卸载由
     * {@link FeedPage#setHeaderView} 管理，本适配器只负责占位 position 0）。
     */
    private static class HeaderViewAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private final View header;

        HeaderViewAdapter(View header) {
            this.header = header;
        }

        @Override
        public int getItemCount() {
            return 1;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            // 外部单例 View 复用：若 RecyclerView 回收后重建请求，先从旧父
            // 摘除（防 IllegalStateException: view already has a parent）。
            if (header.getParent() instanceof ViewGroup) {
                ((ViewGroup) header.getParent()).removeView(header);
            }
            return new RecyclerView.ViewHolder(header) {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            // header 为静态单例，无绑定逻辑。
        }
    }

    private static int dp(Context context, float value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, context.getResources().getDisplayMetrics()));
    }
}
