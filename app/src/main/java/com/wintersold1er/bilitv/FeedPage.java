package com.wintersold1er.bilitv;

import android.content.Context;
import android.util.TypedValue;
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
import java.util.List;

/**
 * 通用内容页：6 列网格 + 加载/失败/空态 + 触底翻页。
 * 数据加载完全由 {@link Loader} 注入（rcmd/popular/PGC/直播/搜索各自实现），
 * 本页只负责状态机与焦点容器，不含任何业务分支。
 */
public class FeedPage<T> extends FrameLayout implements PageController {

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
     */
    static boolean shouldLoadMore(int lastVisiblePosition, int headerCount, int itemCount) {
        return lastVisiblePosition >= headerCount + itemCount - 1;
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
                    items.addAll(result);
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
        page = p;
        final int gen = fetchGen;
        if (items.isEmpty()) {
            showLoading();
        }
        loader.fetch(p, new PageCallback<T>() {
            @Override
            public void onResult(List<T> result, boolean hasNext) {
                if (gen != fetchGen) {
                    return; // 过期回调（start/reload 后到达）：丢弃，防串页
                }
                loading = false;
                done = !hasNext;
                if (result != null) {
                    items.addAll(result);
                }
                adapter.setItems(items);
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
            }

            @Override
            public void onError(String reason) {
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
        });
    }

    private void maybeLoadMore() {
        if (loading || done || adapter.getItemCount() == 0) {
            return;
        }
        RecyclerView.LayoutManager lm = grid.getLayoutManager();
        if (!(lm instanceof GridLayoutManager)) {
            return;
        }
        int last = ((GridLayoutManager) lm).findLastVisibleItemPosition();
        // GM-027：有 header 时数据区位置整体 +1 偏移（header 占 position 0）；
        // 无 header 时 headerCount=0，与原式一致。
        if (shouldLoadMore(last, headerView != null ? 1 : 0, adapter.getItemCount())) {
            fetch(page + 1);
        }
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
