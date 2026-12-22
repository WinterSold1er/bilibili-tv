package com.wintersold1er.bilitv;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * pgcstruct-p1：频道页（左 chips 列 + 右侧单列行卡）。
 *
 * <p>官方结构（UGCChannelFragment，off_tab_pd 实测 bounds，页面内 y = 官方 y − 112）：</p>
 * <ul>
 *   <li>左 chips 列 mGroupRv (0,120,162,720)：chip 157x48，pitch 59（gap 11），
 *       首个 y=125 → 页面 y 13。chips 总高超过页高 → 官方可滚动（RecyclerView）。</li>
 *   <li>右侧单列 mCardListRv (147,115,535,720) dump 来源（147..535），与官方资源
 *       wrap_content 口径冲突，按 dump 宽 388px 实施：行卡 346x92 @x=168
 *       （list padding 21）；535 右为空白区（官方同构，replica 保留）。</li>
 * </ul>
 *
 * <p>数据映射（官方 UGCSquareApiService，2026-12-20 匿名实测可用）：
 * 左 chips = GET /x/tv/channel/v2/list（channel_list[].id/title；实测返回 20 项，
 * 前 11 项与官方 dump 一致）；选中频道 = GET /x/tv/channel/v2/content
 * （channel_id=分组 id、pn 页码、ps=10、pos=分组位置+1；响应 items[] AutoPlayCard →
 * {@link BiliClient.ChannelFeedPage} 映射为 Models.VideoCard、has_more 控制翻页）。
 * 旧 popular 占位与「静态 chips / 选中不过滤内容」假交互已移除。</p>
 *
 * <p>行卡 346x92：官方卡布局 ysttab_ugc_square_card_item_v2（padding 4.8×2 + 封面
 * 145.07 + 内容区 190.4 = 345.07≈346；高 padding 4.8×2 + 81.6 = 91.2≈92）与
 * off_tab_pd dump 346x92 一致。频道专用行卡 item_channel_row.xml 复刻结构（根
 * 346x92、封面 145x82、文本列 190x82），复用 {@link HomeRowAdapter#bindRowView}
 * 的焦点/点击绑定；{@link ChannelRowAdapter} 按 240dpi 设计基线（density=1.5，
 * dp=设计 px÷1.5）精确覆写根高/封面高/文本列宽高，ScaledLayout 负责设备端等比
 * 缩放（5558 1280x720 → scale=1.25 → 92px×1.25=115 物理 px）。</p>
 *
 * <p>焦点/状态：焦点即选中（chips 焦点切换触发按分组 id 重载内容）；行卡 LEFT
 * 移回最近 chip（见 {@link #dispatchKeyEvent}）；加载/空态/错误态走 view_page_state，
 * 重试按失败阶段（分组列表或当前频道内容）重发；快速切频道以请求代号丢弃过期回调，
 * 400ms 防抖（官方 getUGCSquareCardList postDelayed 0x190）避免滚动焦点放大请求。</p>
 */
public class ChannelPage extends FrameLayout implements PageController {

    /** 官方切分组后拉取卡片延迟（UGCChannelFragment getUGCSquareCardList 0x190=400ms）。 */
    private static final long CHANNEL_SWITCH_DELAY_MS = 400L;

    /**
     * TRI-26 预取裕量：官方 LoadMoreHelper.loadMore() 在
     * {@code position >= lastPagePosition - prePosition} 时提前触发，prePosition=2
     * （BACKLOG TRI-26 取证，本地 decoded 不存在）。与 FeedPage.PREFETCH_MARGIN 同值。
     */
    static final int PREFETCH_MARGIN = 2;

    /** 官方频道行卡 346x92 设计 px（off_tab_pd dump / ysttab_ugc_square_card_item_v2）。 */
    static final float CHANNEL_ROW_WIDTH_DESIGN_PX = 346f;
    static final float CHANNEL_ROW_HEIGHT_DESIGN_PX = 92f;
    /** 官方频道行卡内层：封面 145x82、文本列 190x82（设计画布 px）。 */
    static final float CHANNEL_COVER_WIDTH_DESIGN_PX = 145f;
    static final float CHANNEL_COVER_HEIGHT_DESIGN_PX = 82f;
    static final float CHANNEL_TEXT_WIDTH_DESIGN_PX = 190f;
    static final float CHANNEL_TEXT_HEIGHT_DESIGN_PX = 82f;
    /** replica 统一 dp 口径：设计 px ÷1.5（240dpi 设计基准 density=1.5）。 */
    static final float DESIGN_DPI_DENSITY = 1.5f;

    private final Context context;
    private final FeedPage.ItemCallback<Models.VideoCard> activateCallback;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<BiliClient.ChannelGroup> channels = new ArrayList<>();
    private final List<Models.VideoCard> accumulated = new ArrayList<>();
    /** 跨页去重键集合（cardId/bvid 等，按 {@link BiliClient#channelCardKeys}）。 */
    private final Set<String> seenCardKeys = new HashSet<>();

    private RecyclerView chipRv;
    private LinearLayoutManager chipLayout;
    private RecyclerView list;
    private LinearLayoutManager listLayout;
    private ChannelChipAdapter chipAdapter;
    private ChannelRowAdapter rowAdapter;

    private View stateView;
    private View stateProgress;
    private TextView stateText;
    private View retryButton;

    private boolean loadingGroups = false;
    private boolean loadingContent = false;
    private boolean hasMore = false;
    private int currentPage = 0;
    private int selectedChannelPosition = 0;
    /** 内容请求代号：切分组/刷新/重试自增，过期回调一律丢弃。 */
    private int contentSeq = 0;
    /** 分组列表请求代号：detach/重载自增，过期回调一律丢弃。 */
    private int groupsSeq = 0;
    private Runnable pendingContentLoad;
    private Runnable pendingFocusPost;
    /** 翻页失败原因（非空 = 底部错误/重试 footer 可见，禁止触底自动重发）。 */
    private String loadMoreError;
    /** 视图已 detach：阻止任何回调更新视图/焦点/继续预约 HomeFetchGate。 */
    private boolean detached = false;
    /** detach 时打断在途加载 → 重新 attach 后自动恢复当前页加载。 */
    private boolean resumeOnAttach = false;

    public ChannelPage(Context context, FeedPage.ItemCallback<Models.VideoCard> activateCallback) {
        super(context);
        this.context = context;
        this.activateCallback = activateCallback;
        LayoutInflater.from(context).inflate(R.layout.view_channel_page, this, true);

        chipRv = findViewById(R.id.channel_chip_rv);
        list = findViewById(R.id.channel_list);
        stateView = findViewById(R.id.state_view);
        stateProgress = findViewById(R.id.state_progress);
        stateText = findViewById(R.id.state_text);
        retryButton = findViewById(R.id.retry_button);

        setupChips();
        setupList();
        retryButton.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                onRetry();
            }
        });
    }

    /**
     * 设计画布 px → View 尺寸 px（设计 px ÷1.5 得 dp，再按 density 折算；ScaledActivityBase
     * 固定 density=1.5，因此 1.5 时画布 px 与设计 px 1:1）。
     */
    static int designPxToViewPx(float designPx, float density) {
        return Math.round(designPx / DESIGN_DPI_DENSITY * density);
    }

    static int channelRowHeightPx(float density) {
        return designPxToViewPx(CHANNEL_ROW_HEIGHT_DESIGN_PX, density);
    }

    static int channelRowWidthPx(float density) {
        return designPxToViewPx(CHANNEL_ROW_WIDTH_DESIGN_PX, density);
    }

    static int channelCoverWidthPx(float density) {
        return designPxToViewPx(CHANNEL_COVER_WIDTH_DESIGN_PX, density);
    }

    static int channelCoverHeightPx(float density) {
        return designPxToViewPx(CHANNEL_COVER_HEIGHT_DESIGN_PX, density);
    }

    static int channelTextWidthPx(float density) {
        return designPxToViewPx(CHANNEL_TEXT_WIDTH_DESIGN_PX, density);
    }

    static int channelTextHeightPx(float density) {
        return designPxToViewPx(CHANNEL_TEXT_HEIGHT_DESIGN_PX, density);
    }

    /**
     * G-13 焦点入口：MainActivity.handleDirectionKey 对单列行卡消费 LEFT/RIGHT
     * （integrator10 单列 feed 规则，首页语义）——频道页左侧存在 chips 列，行卡上
     * LEFT 不应被消费。View 层级 dispatch 先于 Activity onKeyDown 兜底 → 在此拦截
     * LEFT：把焦点移到垂直方向最近的 chip（焦点即选中约定随 onFocusChange 生效）。
     * chip 上 RIGHT 不命中单列规则 → 默认焦点搜索回到行卡，列间双向可达。
     */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && event.getKeyCode() == KeyEvent.KEYCODE_DPAD_LEFT) {
            View focused = findFocus();
            if (focused != null && focused != chipRv && !isChip(focused)
                    && focusNearestChip(focused)) {
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private static boolean isChip(View v) {
        return v.getId() == R.id.channel_chip_root
                || (v.getParent() instanceof View
                && ((View) v.getParent()).getId() == R.id.channel_chip_root);
    }

    /** 把焦点移到与 {@code anchor} 垂直中心最近的可见 chip；成功返回 true。 */
    private boolean focusNearestChip(View anchor) {
        if (chipRv == null || anchor == null) {
            return false;
        }
        android.graphics.Rect ab = new android.graphics.Rect();
        anchor.getGlobalVisibleRect(ab);
        int anchorCy = ab.centerY();
        View best = null;
        int bestDist = Integer.MAX_VALUE;
        for (int i = 0; i < chipRv.getChildCount(); i++) {
            View child = chipRv.getChildAt(i);
            if (child == null || child.getVisibility() != View.VISIBLE) {
                continue;
            }
            android.graphics.Rect r = new android.graphics.Rect();
            if (!child.getGlobalVisibleRect(r)) {
                continue;
            }
            int dist = Math.abs(r.centerY() - anchorCy);
            if (dist < bestDist) {
                bestDist = dist;
                best = child;
            }
        }
        // fix-focus：触摸模式窗口（emulator uiMode 非 television）下裸 requestFocus 对
        // 仅 focusable 的 chip 静默失败 → 走本类 requestFocusForPlace 兜底。
        return best != null && requestFocusForPlace(best);
    }

    // ==================== 左 chips 列 ====================

    private void setupChips() {
        chipAdapter = new ChannelChipAdapter(new ChannelChipAdapter.OnChipSelectListener() {
            @Override
            public void onChipSelected(int position, BiliClient.ChannelGroup group) {
                if (position < 0 || position >= channels.size()) {
                    return;
                }
                selectedChannelPosition = position;
                loadChannelPage(position, 1, true);
            }
        });
        chipLayout = new LinearLayoutManager(context);
        chipRv.setLayoutManager(chipLayout);
        chipRv.setAdapter(chipAdapter);
        // chip 间距 11px→7.33dp（官方 dump pitch 59 = chip 48 + gap 11；资源同值
        // 11px，两口径一致；r19 起读 dimen 单源不硬编码——reviewer-31 B1 垂直口径统一）
        int gap = getResources().getDimensionPixelSize(R.dimen.channel_chip_gap);
        chipRv.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override
            public void getItemOffsets(@NonNull android.graphics.Rect outRect,
                                       @NonNull View view,
                                       @NonNull RecyclerView parent,
                                       @NonNull RecyclerView.State state) {
                outRect.set(0, 0, 0, gap);
            }
        });
    }

    // ==================== 右侧行卡列表 ====================

    private void setupList() {
        listLayout = new LinearLayoutManager(context);
        list.setLayoutManager(listLayout);
        // 官方频道行卡 346x92：专用 item_channel_row.xml（封面 145x82 / 文本列 190x82），
        // 由 ChannelRowAdapter 按 240dpi 设计基线精确覆写内层/根尺寸（不改共享布局/dimens）。
        rowAdapter = new ChannelRowAdapter(context, activateCallback, new Runnable() {
            @Override
            public void run() {
                retryLoadMore();
            }
        });
        list.setAdapter(rowAdapter);
        // 行距与首页行卡一致（row_gap 5px；官方频道行卡 pitch 无 dump 证据）：
        // 唯一间隙来源为 ChannelRowAdapter 行/footer 的 LayoutParams.bottomMargin
        //（与 HomeRowAdapter 同口径），此处不得再叠 ItemDecoration，否则 pitch 双计为
        // 92 + 5 + 5 = 102px。
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                maybeLoadMore();
            }
        });
        // TRI-27：DPAD_DOWN 按键直达加载（官方 dispatchKeyEvent ACTION_DOWN
        // DPAD_DOWN 直接 loadMore）。仅挂在内容 list 上：焦点在左 chips 列或
        // 顶栏时不触发；恒返回 false 不消费按键，焦点移动保持默认行为。
        list.setOnKeyListener(new View.OnKeyListener() {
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

    /**
     * 频道行卡适配器：override onCreateViewHolder 改为 inflate 频道专用
     * item_channel_row.xml（346x92、封面 145x82、文本列 190x82），内层尺寸按
     * designPxToViewPx 精确覆写；绑定继承 HomeRowAdapter.bindRowView 不破坏焦点/点击。
     * 列表尾部承载翻页失败 footer（可聚焦可点击重试），由 ChannelPage 控制显示。
     */
    private static final class ChannelRowAdapter extends HomeRowAdapter {
        private static final int TYPE_ROW = 0;
        private static final int TYPE_FOOTER = 1;

        private final Context context;
        private final Runnable loadMoreRetry;
        private String footerError;

        ChannelRowAdapter(Context context, FeedPage.ItemCallback<Models.VideoCard> callback,
                          Runnable loadMoreRetry) {
            super(context, callback);
            this.context = context;
            this.loadMoreRetry = loadMoreRetry;
        }

        @Override
        public int getItemCount() {
            return super.getItemCount() + (footerError != null ? 1 : 0);
        }

        @Override
        public int getItemViewType(int position) {
            if (footerError != null && position == super.getItemCount()) {
                return TYPE_FOOTER;
            }
            return TYPE_ROW;
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            if (footerError != null && position == super.getItemCount()) {
                TextView footer = (TextView) holder.itemView;
                footer.setText(context.getString(R.string.load_more_failed, footerError)
                        + " · " + context.getString(R.string.retry));
                footer.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (loadMoreRetry != null) {
                            loadMoreRetry.run();
                        }
                    }
                });
                return;
            }
            super.onBindViewHolder(holder, position);
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            if (viewType == TYPE_FOOTER) {
                return createFooterViewHolder(parent);
            }
            View row = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_channel_row, parent, false);
            float density = parent.getResources().getDisplayMetrics().density;
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(
                    channelRowWidthPx(density),
                    channelRowHeightPx(density));
            lp.bottomMargin = parent.getResources().getDimensionPixelSize(R.dimen.row_gap);
            row.setLayoutParams(lp);
            // 精确覆写内层尺寸：封面 145x82、文本列 190x82（设计画布 px）。
            View cover = row.findViewById(R.id.row_cover_frame);
            if (cover != null) {
                ViewGroup.LayoutParams clp = cover.getLayoutParams();
                clp.width = channelCoverWidthPx(density);
                clp.height = channelCoverHeightPx(density);
                cover.setLayoutParams(clp);
            }
            View textCol = row.findViewById(R.id.row_text_col);
            if (textCol != null) {
                ViewGroup.LayoutParams tlp = textCol.getLayoutParams();
                tlp.width = channelTextWidthPx(density);
                tlp.height = channelTextHeightPx(density);
                textCol.setLayoutParams(tlp);
            }
            return new RecyclerView.ViewHolder(row) {
            };
        }

        /** 翻页失败 footer 文本（null = 隐藏）。 */
        void setFooterError(String error) {
            boolean had = footerError != null;
            boolean has = error != null;
            if (had && has && footerError.equals(error)) {
                return;
            }
            if (!had && !has) {
                return;
            }
            int footerPos = super.getItemCount();
            footerError = error;
            if (has && !had) {
                notifyItemInserted(footerPos);
            } else if (!has) {
                notifyItemRemoved(footerPos);
            } else {
                notifyItemChanged(footerPos);
            }
        }

        private RecyclerView.ViewHolder createFooterViewHolder(ViewGroup parent) {
            Context ctx = parent.getContext();
            TextView footer = new TextView(ctx);
            // footer 与频道行卡同用 346x92 几何口径（非首页 row_card_h 91px）。
            float density = parent.getResources().getDisplayMetrics().density;
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(
                    channelRowWidthPx(density),
                    channelRowHeightPx(density));
            lp.bottomMargin = parent.getResources().getDimensionPixelSize(R.dimen.row_gap);
            footer.setLayoutParams(lp);
            footer.setBackgroundResource(R.drawable.bg_card_focus);
            footer.setGravity(Gravity.CENTER);
            footer.setFocusable(true);
            footer.setFocusableInTouchMode(true);
            footer.setClickable(true);
            footer.setTextColor(ContextCompat.getColor(ctx, R.color.white));
            footer.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                    parent.getResources().getDimension(R.dimen.card_title));
            int pad = parent.getResources().getDimensionPixelSize(R.dimen.channel_list_pad_h);
            footer.setPadding(pad, 0, pad, 0);
            return new RecyclerView.ViewHolder(footer) {
            };
        }
    }

    private void maybeLoadMore() {
        // 翻页失败后 footer 展示错误/重试入口；此处门控防止滚底反复请求同一页。
        if (loadingContent || !hasMore || loadMoreError != null || channels.isEmpty()) {
            return;
        }
        int last = listLayout.findLastVisibleItemPosition();
        // TRI-26：预取裕量（error footer 存在时已由 loadMoreError 门控拦截，
        // 故此处 getItemCount() 即数据项数，无 footer 偏移问题）。
        if (shouldTriggerLoadMore(loadingContent, hasMore, loadMoreError != null,
                !channels.isEmpty(), rowAdapter.getItemCount(), last)) {
            loadChannelPage(selectedChannelPosition, currentPage + 1, false);
        }
    }

    /**
     * TRI-26 纯函数（可单测）：预取触底判定——
     * {@code lastVisible >= itemCount - 1 - PREFETCH_MARGIN}（官方 prePosition=2）。
     * 空列表/NO_POSITION 不触发；短列表阈值自然落在首项附近（官方同语义）。
     */
    static boolean shouldLoadMore(int lastVisiblePosition, int itemCount) {
        if (itemCount <= 0 || lastVisiblePosition < 0) {
            return false;
        }
        return lastVisiblePosition >= itemCount - 1 - PREFETCH_MARGIN;
    }

    /**
     * TRI-26 触底翻页门控（纯逻辑，JVM 单测可断言）：loading/无更多/翻页错误
     * footer/无频道任一成立均不拉下一页；否则复用 {@link #shouldLoadMore}。
     * 失败后 loadMoreError 经 footer 重试清除，门控随之放开可重试同页。
     */
    static boolean shouldTriggerLoadMore(boolean loading, boolean hasMore,
                                         boolean hasLoadMoreError, boolean hasChannels,
                                         int itemCount, int lastVisiblePosition) {
        if (loading || !hasMore || hasLoadMoreError || !hasChannels || itemCount <= 0) {
            return false;
        }
        return shouldLoadMore(lastVisiblePosition, itemCount);
    }

    /**
     * TRI-27 DPAD_DOWN 直达加载判定（纯逻辑）：焦点在内容列表内（focused>=0）
     * 且持焦项进入预取窗口，或列表已无法下滚（{@code canScrollDown==false}，
     * 已到底：滚动度量 offset+extent 已达 range，见
     * {@link #canScrollDownFromMetrics}）且末可见项进入预取窗口。
     * 门控（loading/hasMore/error）由 maybeLoadMore() 二次校验。
     */
    static boolean shouldLoadMoreOnDpadDown(boolean canScrollDown, int focusedPosition,
                                            int lastVisiblePosition, int itemCount) {
        if (itemCount <= 0 || focusedPosition < 0 || lastVisiblePosition < 0) {
            return false;
        }
        int threshold = itemCount - 1 - PREFETCH_MARGIN;
        if (focusedPosition >= threshold) {
            return true;
        }
        return !canScrollDown && lastVisiblePosition >= threshold;
    }

    /** TRI-27：DPAD_DOWN 按键直达加载，仅由 list 的 OnKeyListener 调用。
     * recyclerview 1.3.2 的 LayoutManager 只有无参 canScrollVertically
     * （垂直方向能力开关，垂直 LM 恒 true），不能区分已到底；故按滚动
     * 度量判定向下余量：已到底时为 false，第二分支才可达。 */
    private void onDpadDownLoadMore() {
        View focusedChild = list.getFocusedChild();
        int focused = focusedChild == null
                ? RecyclerView.NO_POSITION
                : list.getChildAdapterPosition(focusedChild);
        boolean canScrollDown = canScrollDownFromMetrics(
                list.computeVerticalScrollOffset(),
                list.computeVerticalScrollExtent(),
                list.computeVerticalScrollRange());
        if (!shouldLoadMoreOnDpadDown(canScrollDown, focused,
                listLayout.findLastVisibleItemPosition(), rowAdapter.getItemCount())) {
            return;
        }
        maybeLoadMore();
    }

    /** 是否还有向下滚动余量（纯逻辑）：offset+extent 尚未到达 range。 */
    static boolean canScrollDownFromMetrics(int scrollOffset, int scrollExtent,
                                            int scrollRange) {
        return scrollOffset + scrollExtent < scrollRange;
    }

    // ==================== 数据加载 ====================

    /** 与 {@link FeedPage#start()} 同契约：每次 tab 选中重载当前频道第 1 页。 */
    @Override
    public void start() {
        if (channels.isEmpty()) {
            loadChannelGroups();
        } else {
            int position = Math.min(Math.max(selectedChannelPosition, 0), channels.size() - 1);
            // 静默刷新当前频道第 1 页：保留旧列表直到新结果到达（MainActivity 同口径注释）。
            loadChannelPage(position, 1, false);
        }
    }

    /** 拉取左 chips 官方分组列表（/x/tv/channel/v2/list）。 */
    private void loadChannelGroups() {
        if (detached) {
            resumeOnAttach = true;
            return;
        }
        if (loadingGroups) {
            return;
        }
        loadingGroups = true;
        final int gen = ++groupsSeq;
        cancelPendingContentLoad();
        contentSeq++;
        loadingContent = false;
        clearLoadMoreError();
        showLoading();
        HomeFetchGate.run(new Runnable() {
            @Override
            public void run() {
                if (detached || gen != groupsSeq) {
                    return;
                }
                BiliClient.fetchChannelGroups(new BiliClient.Callback<List<BiliClient.ChannelGroup>>() {
                    @Override
                    public void onSuccess(List<BiliClient.ChannelGroup> groups) {
                        if (detached || gen != groupsSeq) {
                            return;
                        }
                        loadingGroups = false;
                        if (groups == null || groups.isEmpty()) {
                            channels.clear();
                            chipAdapter.setItems(null);
                            accumulated.clear();
                            seenCardKeys.clear();
                            rowAdapter.setItems(accumulated);
                            hasMore = false;
                            currentPage = 0;
                            showEmpty(context.getString(R.string.empty));
                            return;
                        }
                        channels.clear();
                        channels.addAll(groups);
                        chipAdapter.setItems(channels);
                        // 官方 getTargetChannelIndex：无外部 channelId 入参时恒选 0。
                        selectedChannelPosition = 0;
                        chipAdapter.setSelected(selectedChannelPosition);
                        focusSelectedChipIfVacant();
                        loadChannelPage(selectedChannelPosition, 1, true);
                    }

                    @Override
                    public void onError(String reason) {
                        if (detached || gen != groupsSeq) {
                            return;
                        }
                        loadingGroups = false;
                        if (channels.isEmpty()) {
                            showState(context.getString(R.string.load_failed, reason), true);
                        }
                    }
                });
            }
        });
    }

    /**
     * 拉取指定分组的频道内容第 page 页（/x/tv/channel/v2/content）。
     * reset=true（切频道/重试）：立即清空旧频道卡片并显示加载态；
     * reset=false（tab 重选静默刷新）：保留旧卡片直到成功替换。
     * 成功率/失败回调均以 contentSeq 丢弃过期结果（快速切频道/翻页竞态）。
     */
    private void loadChannelPage(final int position, final int page, final boolean reset) {
        if (detached) {
            resumeOnAttach = true;
            return;
        }
        if (position < 0 || position >= channels.size()) {
            return;
        }
        final BiliClient.ChannelGroup group = channels.get(position);
        if (group == null || group.id == null || group.id.trim().isEmpty()) {
            return;
        }
        final int seq = ++contentSeq;
        cancelPendingContentLoad();
        loadingContent = true;
        clearLoadMoreError();
        if (page == 1) {
            if (reset) {
                hasMore = false;
                currentPage = 0;
                accumulated.clear();
                seenCardKeys.clear();
                rowAdapter.setItems(accumulated);
                listLayout.scrollToPosition(0);
            } else if (rowAdapter.getItemCount() == 0) {
                hasMore = false;
                currentPage = 0;
            }
            if (rowAdapter.getItemCount() == 0) {
                showLoading();
            }
        }
        final Runnable request = new Runnable() {
            @Override
            public void run() {
                if (pendingContentLoad == this) {
                    pendingContentLoad = null;
                }
                if (detached || seq != contentSeq) {
                    return;
                }
                HomeFetchGate.run(new Runnable() {
                    @Override
                    public void run() {
                        if (detached || seq != contentSeq) {
                            return;
                        }
                        BiliClient.fetchChannelContent(group.id, position, page,
                                new BiliClient.Callback<BiliClient.ChannelFeedPage>() {
                                    @Override
                                    public void onSuccess(BiliClient.ChannelFeedPage data) {
                                        if (detached || seq != contentSeq) {
                                            return;
                                        }
                                        loadingContent = false;
                                        applyChannelContent(page, data);
                                    }

                                    @Override
                                    public void onError(String reason) {
                                        if (detached || seq != contentSeq) {
                                            return;
                                        }
                                        loadingContent = false;
                                        handleContentError(page, reason);
                                    }
                                });
                    }
                });
            }
        };
        if (page == 1) {
            // 官方 getUGCSquareCardList 延迟 400ms 再请求（防快速滚焦点放大请求）。
            pendingContentLoad = request;
            handler.postDelayed(request, CHANNEL_SWITCH_DELAY_MS);
        } else {
            request.run();
        }
    }

    private void applyChannelContent(int page, BiliClient.ChannelFeedPage data) {
        if (detached) {
            return;
        }
        List<Models.VideoCard> items = data == null ? null : data.items;
        boolean more = data != null && data.hasMore;
        if (items == null || items.isEmpty()) {
            if (page == 1) {
                accumulated.clear();
                seenCardKeys.clear();
                rowAdapter.setItems(accumulated);
                hasMore = false;
                currentPage = 0;
                showEmpty(context.getString(R.string.empty));
            } else {
                hasMore = false;
            }
            clearLoadMoreError();
            focusSelectedChipIfVacant();
            return;
        }
        if (page == 1) {
            accumulated.clear();
            seenCardKeys.clear();
            List<Models.VideoCard> unique =
                    BiliClient.filterUniqueChannelCards(items, seenCardKeys);
            accumulated.addAll(unique);
            rowAdapter.setItems(accumulated);
            currentPage = 1;
        } else {
            // 分页重叠去重：仅追加首次出现的 cardId/bvid（见 BiliClient.channelCardKeys）。
            List<Models.VideoCard> fresh =
                    BiliClient.filterUniqueChannelCards(items, seenCardKeys);
            if (!fresh.isEmpty()) {
                accumulated.addAll(fresh);
                rowAdapter.addItems(fresh);
            }
            currentPage = page;
        }
        hasMore = more;
        clearLoadMoreError();
        hideState();
        focusSelectedChipIfVacant();
    }

    /**
     * 内容请求失败：page>1 且列表非空 → 显示可聚焦 footer 错误/重试入口并保留
     * hasMore 语义（maybeLoadMore 由 loadMoreError 门控，杜绝滚底无限重发 page2）；
     * 列表为空 → 整页失败态 + 重试按钮；page==1 静默刷新失败且旧列表仍在 → Toast
     * 轻提示并保留旧内容（与 FeedPage 静默刷新失败同口径，不静默吞错）。
     */
    private void handleContentError(int page, String reason) {
        if (detached) {
            return;
        }
        String msg = reason == null || reason.trim().isEmpty()
                ? context.getString(R.string.unknown_error) : reason.trim();
        if (rowAdapter.getItemCount() == 0) {
            hasMore = false;
            loadMoreError = null;
            rowAdapter.setFooterError(null);
            showState(context.getString(R.string.load_failed, msg), true);
        } else if (page > 1) {
            hasMore = false;
            loadMoreError = msg;
            rowAdapter.setFooterError(msg);
            if (rowAdapter.getItemCount() > 0) {
                list.scrollToPosition(rowAdapter.getItemCount() - 1);
            }
        } else {
            // page==1 静默刷新失败：保留旧列表，不覆盖当前内容，仅轻提示。
            Toast.makeText(context,
                    context.getString(R.string.load_failed, msg), Toast.LENGTH_SHORT).show();
        }
    }

    /** footer 重试：清除错误态并重新请求失败页（currentPage+1）。 */
    private void retryLoadMore() {
        if (detached || loadingContent || channels.isEmpty()) {
            return;
        }
        int position = Math.min(Math.max(selectedChannelPosition, 0), channels.size() - 1);
        int nextPage = currentPage > 0 ? currentPage + 1 : 1;
        loadChannelPage(position, nextPage, false);
    }

    private void clearLoadMoreError() {
        loadMoreError = null;
        if (rowAdapter != null) {
            rowAdapter.setFooterError(null);
        }
    }

    private void onRetry() {
        if (channels.isEmpty()) {
            loadChannelGroups();
        } else {
            int position = Math.min(Math.max(selectedChannelPosition, 0), channels.size() - 1);
            loadChannelPage(position, 1, true);
        }
    }

    private void cancelPendingContentLoad() {
        if (pendingContentLoad != null) {
            handler.removeCallbacks(pendingContentLoad);
            pendingContentLoad = null;
        }
    }

    private void cancelPendingFocus() {
        if (pendingFocusPost != null) {
            handler.removeCallbacks(pendingFocusPost);
            pendingFocusPost = null;
        }
    }

    // ==================== 生命周期 ====================

    /**
     * MainActivity.swapContentPage removeAllViews 会 detach 本页：移除 Handler 回调
     * （400ms 防抖与焦点 post）、递增请求代号使在途/排队回调失效、清除 loading 标志，
     * 阻止任何 detached 视图更新与 HomeFetchGate 槽位继续被占用；若打断在途加载则
     * 标记 resumeOnAttach，重新 attach 后恢复当前页加载。
     */
    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        boolean hadPendingWork = loadingGroups || loadingContent || pendingContentLoad != null;
        detached = true;
        cancelPendingContentLoad();
        cancelPendingFocus();
        handler.removeCallbacksAndMessages(null);
        groupsSeq++;
        contentSeq++;
        loadingGroups = false;
        loadingContent = false;
        if (hadPendingWork) {
            resumeOnAttach = true;
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        boolean wasDetached = detached;
        detached = false;
        if (wasDetached && resumeOnAttach) {
            resumeOnAttach = false;
            start();
        }
    }

    // ==================== 焦点补位 ====================

    /**
     * 数据到达后若窗口焦点悬空（null/root/滚动容器自身/已隐藏状态层）→ 补到当前
     * 选中 chip；焦点已在 tab 行或本页卡片/其他有效控件时不抢占（JxPage 同口径）。
     */
    private void focusSelectedChipIfVacant() {
        if (detached) {
            return;
        }
        cancelPendingFocus();
        final Runnable focusPost = new Runnable() {
            @Override
            public void run() {
                if (pendingFocusPost == this) {
                    pendingFocusPost = null;
                }
                if (detached || !isAttachedToWindow()) {
                    return;
                }
                if (!isShown() || chipAdapter.getItemCount() == 0) {
                    return;
                }
                if (!isFocusVacant(getRootView().findFocus())) {
                    return;
                }
                View target = chipLayout.findViewByPosition(
                        Math.max(0, selectedChannelPosition));
                if (target == null) {
                    target = chipRv.getChildAt(0);
                }
                requestFocusForPlace(target);
            }
        };
        pendingFocusPost = focusPost;
        handler.post(focusPost);
    }

    private boolean isFocusVacant(View focused) {
        if (focused == null || !focused.isAttachedToWindow() || !focused.isShown()
                || !focused.isFocusable()) {
            return true;
        }
        if (focused == getRootView() || focused == chipRv || focused == list) {
            return true;
        }
        return focused instanceof RecyclerView;
    }

    private static boolean requestFocusForPlace(View target) {
        if (target == null) {
            return false;
        }
        if (target.isInTouchMode() && !target.isFocusableInTouchMode()) {
            target.setFocusableInTouchMode(true);
        }
        if (target.requestFocus()) {
            return true;
        }
        return target.requestFocusFromTouch();
    }

    // ==================== 状态视图 ====================

    private void showLoading() {
        stateView.setVisibility(View.VISIBLE);
        stateProgress.setVisibility(View.VISIBLE);
        stateText.setText(R.string.loading);
        retryButton.setVisibility(View.GONE);
    }

    private void showState(String text, boolean withRetry) {
        stateView.setVisibility(View.VISIBLE);
        stateProgress.setVisibility(View.GONE);
        stateText.setText(text);
        retryButton.setVisibility(withRetry ? View.VISIBLE : View.GONE);
        if (withRetry) {
            requestFocusForPlace(retryButton);
        }
    }

    private void showEmpty(String text) {
        showState(text, false);
    }

    private void hideState() {
        stateView.setVisibility(View.GONE);
    }

    // ==================== PageController ====================

    @Override
    public boolean isAtTop() {
        return listLayout.findFirstVisibleItemPosition() <= 0;
    }

    /** 官方 BACK → go2Top：内容列表回到顶部（焦点回收由 MainActivity 负责）。 */
    @Override
    public void scrollToTop() {
        listLayout.scrollToPosition(0);
    }

    /** focus-nav-fix：卡内容容器 = 右侧单列行卡列表（左 chips 列在容器外，
     *  不计入「上方卡」判定；chips 上的 UP 保持旧拦截语义）。 */
    @Override
    public View getFeedContainer() {
        return list;
    }

    /**
     * focus-nav-fix：右侧列表为单列行卡（346x92）——持焦视图在 list 内即无横向
     * 邻卡，LEFT/RIGHT 消费保持焦点。LEFT 正常由本页 dispatchKeyEvent 先行拦截
     * 移到 chips（G-13）；本判定兜底 chips 落位失败情形 + 覆盖 RIGHT（防几何搜索
     * 把焦点抛到气泡/tab 行）。chips 自身不在 list 内 → RIGHT 仍走几何搜索回
     * 行卡（G-13 注释语义不变）。
     */
    @Override
    public boolean isSingleColumnCardFocus(View focused) {
        if (focused == null) {
            return false;
        }
        View cur = focused;
        while (cur != null) {
            if (cur == list) {
                return true;
            }
            if (!(cur.getParent() instanceof View)) {
                break;
            }
            cur = (View) cur.getParent();
        }
        return false;
    }
}
