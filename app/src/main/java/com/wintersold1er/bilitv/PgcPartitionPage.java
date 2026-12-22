package com.wintersold1er.bilitv;

import android.content.Context;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * pgcstruct-p1：PGC 分区页（动画/TV专享/番剧/国创/电影/纪录片 6 tab 统一结构）。
 *
 * <p>官方结构（IndexFragment，off_tab_fanju/off_cov1 实测 bounds，页面内 y = 官方 y − 112）：</p>
 * <ul>
 *   <li>入口行 mRecommendTabRv (32,117,378,149)：推荐/热播 两个 cl_tab_item（66x32）。
 *       官方 label 由服务端 IndexLabel 下发（sort 值不透明），dump 实证文案「推荐/热播」；
 *       sort 映射采用实测近似：推荐=0、热播=1（见 {@link BiliClient#PGC_SORT_POPULAR} javadoc）。</li>
 *   <li>单列行卡 mPlayListRv (27,163,405,720) 378 宽：gl_item 346x91，pitch 94。</li>
 *   <li>右侧详情：预览位 mMainPlayerContainerFl (562,118,1184,469) 622x351（replica 以封面图
 *       替代官方播放器容器）；信息栏 mPlayInfoContainerLl (424,630,1184,720)：
 *       行1 tvScore+dividerPgcType+tvPgcType（y630..652），行2 tvDescV2（y664..688）。
 *       官方 760 宽 → replica 压缩 600（画布 1184→1024）。</li>
 * </ul>
 *
 * <p>焦点语义（与官方/replica 顶 tab 一致）：入口行焦点即选中，切换重载列表 sort；
 * 行卡焦点即选中，联动右侧详情区（官方详情跟随选中项）。CENTER 播放走 activateCallback。</p>
 *
 * <p>gaps4-p1 G-12/G-16 补右侧详情缺项：tvPgcType 分类前缀（season detail styles，
 * 「医疗 已完结 | 全10集」式）、tv_desc_content 榜单标签（pgc/season/rank/list 实测位序；
 * 榜单名服务端配置不可得，replica 用「热门{分区名}榜」实测近似）、fl_tags chips
 * （badge_info{bg_color,text} 渲染官方同几何 chip）、iv_right_icon 右侧箭头、
 * mIndexPageName 竖排提示（信息态，官方点击跳全量索引页 replica 无该页）、
 * dividerPgcType 改官方不可见间隔（G-16，非短下划线）。</p>
 *
 * <p>仍不复刻（无数据源/无素材，记录于对照表）：iv_left_icon（榜单图标服务端图）、
 * mPlayALlButton 追剧按钮（无 follow API）。</p>
 */
public class PgcPartitionPage extends FrameLayout implements PageController {

    /**
     * TRI-26 预取裕量：官方 LoadMoreHelper.loadMore() 在
     * {@code position >= lastPagePosition - prePosition} 时提前触发，prePosition=2
     * （BACKLOG TRI-26 取证，本地 decoded 不存在）。与 FeedPage 同值。
     */
    static final int PREFETCH_MARGIN = 2;

    private final Context context;
    private final int seasonType;
    /** gaps4-p1 G-12：分区展示名（榜单标签/竖排提示文案用，MainActivity tab title 传入）。 */
    private final String categoryLabel;
    private final FeedPage.ItemCallback<Season> activateCallback;

    /** gaps4-p1 G-12：榜单缓存（每分区一次；null=未取，失败保持空态隐藏榜单标签）。 */
    private List<Models.PgcRankData.RankItem> rankCache;
    private boolean rankFetching;
    /** gaps4-p1 G-12：详情缓存（styles 分类前缀 + evaluate 简介）。 */
    private final java.util.Map<Long, Models.PgcSeasonDetail> detailCache = new java.util.HashMap<>();
    private final java.util.Set<Long> detailInFlight = new java.util.HashSet<>();
    private Season currentSeason;

    private LinearLayout entryRow;
    private RecyclerView list;
    private LinearLayoutManager layoutManager;
    private PgcRowAdapter adapter;

    private ImageView detailCover;
    private TextView scoreView;
    private View dividerType;
    private TextView typeView;
    private LinearLayout tagsRow;
    private View descRow;
    private TextView descContent;
    private ImageView descArrow;
    private TextView indexHint;

    private View stateView;
    private View stateProgress;
    private TextView stateText;
    private View retryButton;

    private int currentSort = BiliClient.PGC_SORT_RECOMMEND;
    private int selectedEntry = 0;
    private int currentPage = 0;
    private boolean loading = false;
    private boolean hasNext = false;
    /** 请求代号：start()/切排序/重试的第 1 页重载会使在途旧回调过期（丢弃）。 */
    private int loadSeq = 0;
    private final List<Season> accumulated = new ArrayList<>();
    /** 跨页去重集合（season_id；<=0 的条目不去重）。 */
    private final Set<Long> seenSeasonIds = new HashSet<>();

    public PgcPartitionPage(Context context, int seasonType, String categoryLabel,
                            FeedPage.ItemCallback<Season> activateCallback) {
        super(context);
        this.context = context;
        this.seasonType = seasonType;
        this.categoryLabel = categoryLabel == null ? "" : categoryLabel;
        this.activateCallback = activateCallback;
        LayoutInflater.from(context).inflate(R.layout.view_pgc_page, this, true);

        entryRow = findViewById(R.id.pgc_entry_row);
        list = findViewById(R.id.pgc_list);
        detailCover = findViewById(R.id.pgc_detail_cover);
        scoreView = findViewById(R.id.tv_score);
        dividerType = findViewById(R.id.divider_pgc_type);
        typeView = findViewById(R.id.tv_pgc_type);
        tagsRow = findViewById(R.id.fl_tags);
        descRow = findViewById(R.id.pgc_desc_row);
        descContent = findViewById(R.id.tv_desc_content);
        descArrow = findViewById(R.id.iv_desc_arrow);
        indexHint = findViewById(R.id.m_index_page_name);
        stateView = findViewById(R.id.state_view);
        stateProgress = findViewById(R.id.state_progress);
        stateText = findViewById(R.id.state_text);
        retryButton = findViewById(R.id.retry_button);

        buildEntryRow();
        setupList();
        retryButton.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                loadPage(1);
            }
        });
    }

    // ==================== 入口行（推荐/热播） ====================

    private void buildEntryRow() {
        String[] labels = {
                context.getString(R.string.pgc_entry_recommend),
                context.getString(R.string.pgc_entry_popular)
        };
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            View item = LayoutInflater.from(context)
                    .inflate(R.layout.item_pgc_entry, entryRow, false);
            ((TextView) item.findViewById(R.id.tab_title)).setText(labels[i]);
            // 焦点即选中（与 replica 顶 tab「焦点即选中切页」约定一致）
            item.setOnFocusChangeListener(new OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    if (hasFocus) {
                        selectEntry(index);
                    }
                }
            });
            entryRow.addView(item);
        }
        updateEntryVisuals();
    }

    private void selectEntry(int index) {
        if (index == selectedEntry) {
            return; // 同一入口重复聚焦不重载
        }
        selectedEntry = index;
        currentSort = index == 0 ? BiliClient.PGC_SORT_RECOMMEND : BiliClient.PGC_SORT_POPULAR;
        updateEntryVisuals();
        loadPage(1);
    }

    /** 选中项下划线可见（官方：选中项 view_header_tab_item_line_selected 显示；
     *  聚焦时背景 selector 转透明，由白 pill 接管——drawable 层实现，无需代码干预）。 */
    private void updateEntryVisuals() {
        for (int i = 0; i < entryRow.getChildCount(); i++) {
            View line = entryRow.getChildAt(i)
                    .findViewById(R.id.view_header_tab_item_line_selected);
            if (line != null) {
                line.setVisibility(i == selectedEntry ? View.VISIBLE : View.GONE);
            }
        }
    }

    // ==================== 列表 ====================

    private void setupList() {
        layoutManager = new LinearLayoutManager(context);
        list.setLayoutManager(layoutManager);
        adapter = new PgcRowAdapter(activateCallback);
        adapter.setOnRowFocusListener(new PgcRowAdapter.OnRowFocusListener() {
            @Override
            public void onRowFocused(int position, Season season) {
                updateDetail(season);
            }
        });
        list.setAdapter(adapter);
        // 行距 3px（官方 pitch 94 = 91+3）
        int gap = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP,
                2f, context.getResources().getDisplayMetrics()));
        list.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override
            public void getItemOffsets(@NonNull android.graphics.Rect outRect,
                                       @NonNull View view,
                                       @NonNull RecyclerView parent,
                                       @NonNull RecyclerView.State state) {
                outRect.set(0, 0, 0, gap);
            }
        });
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                maybeLoadMore();
            }
        });
        // TRI-27：DPAD_DOWN 按键直达加载（官方 dispatchKeyEvent ACTION_DOWN
        // DPAD_DOWN 直接 loadMore）。仅挂在内容 list 上：焦点在入口行（推荐/热播）
        // 时不触发；恒返回 false 不消费按键，焦点移动保持默认行为。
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

    private void maybeLoadMore() {
        if (loading || !hasNext) {
            return;
        }
        int last = layoutManager.findLastVisibleItemPosition();
        // TRI-26：预取裕量（官方 prePosition=2），门控不变。
        if (shouldTriggerLoadMore(loading, hasNext, adapter.getItemCount(), last)) {
            loadPage(currentPage + 1);
        }
    }

    /**
     * TRI-26 纯函数（可单测）：预取触底判定——
     * {@code lastVisible >= itemCount - 1 - PREFETCH_MARGIN}（官方 prePosition=2）。
     * 空列表/NO_POSITION 不触发。
     */
    static boolean shouldLoadMore(int lastVisiblePosition, int itemCount) {
        if (itemCount <= 0 || lastVisiblePosition < 0) {
            return false;
        }
        return lastVisiblePosition >= itemCount - 1 - PREFETCH_MARGIN;
    }

    /**
     * TRI-26 触底翻页门控（纯逻辑，JVM 单测可断言）：loading/无下一页/空列表
     * 任一成立均不拉下一页；否则复用 {@link #shouldLoadMore}。失败后 loading
     * 复位且 currentPage 不推进，门控随之放开可重试同页。
     */
    static boolean shouldTriggerLoadMore(boolean loading, boolean hasNext,
                                         int itemCount, int lastVisiblePosition) {
        if (loading || !hasNext || itemCount <= 0) {
            return false;
        }
        return shouldLoadMore(lastVisiblePosition, itemCount);
    }

    /**
     * TRI-27 DPAD_DOWN 直达加载判定（纯逻辑）：焦点在内容列表内（focused>=0）
     * 且持焦项进入预取窗口，或列表已无法下滚（{@code canScrollDown==false}，
     * 已到底：滚动度量 offset+extent 已达 range，见
     * {@link #canScrollDownFromMetrics}）且末可见项进入预取窗口。
     * 门控（loading/hasNext）由 maybeLoadMore() 二次校验。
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
                layoutManager.findLastVisibleItemPosition(), adapter.getItemCount())) {
            return;
        }
        maybeLoadMore();
    }

    /** 是否还有向下滚动余量（纯逻辑）：offset+extent 尚未到达 range。 */
    static boolean canScrollDownFromMetrics(int scrollOffset, int scrollExtent,
                                            int scrollRange) {
        return scrollOffset + scrollExtent < scrollRange;
    }

    // ==================== 数据加载（HomeFetchGate ≥2s 串行风控） ====================

    /**
     * 与 {@link FeedPage#start()} 同契约：每次 tab 选中即重置并加载第 1 页
     * （MainActivity selectTab 每次切 tab 都调用；风控由 HomeFetchGate 串行保证）。
     * 入口行选中态（推荐/热播）跨 tab 切换保留。
     */
    @Override
    public void start() {
        loadPage(1);
    }

    private void loadPage(final int page) {
        // 翻页在途去重；第 1 页（切排序/重试/重选 tab）允许发起新请求并作废旧在途回调。
        if (page > 1 && loading) {
            return;
        }
        loading = true;
        final int seq = ++loadSeq;
        // 与 FeedPage.fetch 一致：仅空列表时显示全屏加载态（刷新保留旧数据静默替换）
        if (adapter.getItemCount() == 0) {
            showLoading();
        }
        final int requestPage = page;
        try {
            HomeFetchGate.run(new Runnable() {
            @Override
            public void run() {
                try {
                BiliClient.fetchPgcSeasonList(seasonType, currentSort, page,
                        new BiliClient.Callback<Models.PgcSeasonListData>() {
                            @Override
                            public void onSuccess(Models.PgcSeasonListData data) {
                                if (seq != loadSeq) {
                                    return; // 过期响应（切排序/重载后到达）：丢弃
                                }
                                loading = false;
                                if (data == null || data.list == null || data.list.isEmpty()) {
                                    if (requestPage == 1) {
                                        accumulated.clear();
                                        seenSeasonIds.clear();
                                        adapter.setItems(accumulated);
                                        hasNext = false;
                                        currentPage = 0;
                                        showEmpty(context.getString(R.string.empty));
                                    } else {
                                        // 末页返回空：停止继续翻页（与官方 totalPage 边界一致）。
                                        hasNext = false;
                                    }
                                    return;
                                }
                                hasNext = data.has_next == 1;
                                currentPage = requestPage;
                                if (requestPage == 1) {
                                    accumulated.clear();
                                    seenSeasonIds.clear();
                                    List<Season> fresh = filterUniqueSeasons(data.list, seenSeasonIds);
                                    accumulated.addAll(fresh);
                                    adapter.setItems(accumulated);
                                    hideState();
                                    // 官方默认详情 = 首项（焦点未落入列表时信息栏非空）
                                    if (!accumulated.isEmpty()) {
                                        updateDetail(accumulated.get(0));
                                    }
                                    updateIndexHint(accumulated.size());
                                    requestRankList();
                                } else {
                                    // 跨页按 season_id 去重；仅插入新尾部（保持焦点/滚动位置）。
                                    List<Season> fresh = filterUniqueSeasons(data.list, seenSeasonIds);
                                    if (!fresh.isEmpty()) {
                                        accumulated.addAll(fresh);
                                        adapter.addItems(fresh);
                                    }
                                }
                            }

                            @Override
                            public void onError(String reason) {
                                handleLoadError(seq, requestPage, reason);
                            }
                        });
                } catch (RuntimeException e) {
                    // fetchPgcSeasonList 同步抛错（延迟投递时亦须捕获，否则主线程崩溃）：
                    // 与 onError 等价复位 loading 并提示，currentPage 不推进可重试同页。
                    handleLoadError(seq, requestPage, e.getMessage() != null
                            ? e.getMessage() : e.getClass().getSimpleName());
                }
            }
            });
        } catch (RuntimeException e) {
            // HomeFetchGate delay<=0 时同步执行 Runnable：同步异常冒泡至 selectTab
            // 且 loading 永久 true——在此兜底复位（Runnable 内已捕获时本分支不触发）。
            handleLoadError(seq, requestPage, e.getMessage() != null
                    ? e.getMessage() : e.getClass().getSimpleName());
        }
    }

    /** PGC 加载失败处理（异步 onError 与同步异常共用）：过期 seq 丢弃，currentPage 不推进。 */
    private void handleLoadError(final int seq, final int requestPage, String reason) {
        if (seq != loadSeq) {
            return; // 过期失败回调：不得复位新请求的 loading
        }
        loading = false;
        String msg = reason == null || reason.trim().isEmpty()
                ? context.getString(R.string.unknown_error) : reason;
        if (adapter.getItemCount() == 0) {
            showState(context.getString(R.string.load_failed, msg), true);
        } else if (requestPage > 1) {
            // 翻页失败：保留已有列表并提示，currentPage 不推进 → 再次触底重试同一页。
            Toast.makeText(context,
                    context.getString(R.string.load_more_failed, msg),
                    Toast.LENGTH_SHORT).show();
        } else {
            // 静默刷新失败：保留旧列表，仅轻提示。
            Toast.makeText(context,
                    context.getString(R.string.load_failed, msg),
                    Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * 跨页去重（纯逻辑，JVM 单测可断言）：按 season_id 去重并登记 seen；
     * season_id<=0 的脏项不去重、原样保留（交由适配器/播放入口处理）。
     */
    static List<Season> filterUniqueSeasons(@Nullable List<Season> items, Set<Long> seen) {
        List<Season> out = new ArrayList<>();
        if (items == null) {
            return out;
        }
        for (Season s : items) {
            if (s == null) {
                continue;
            }
            if (s.season_id <= 0) {
                out.add(s);
                continue;
            }
            if (seen.add(s.season_id)) {
                out.add(s);
            }
        }
        return out;
    }

    // ==================== 右侧详情区 ====================

    private void updateDetail(Season season) {
        if (season == null) {
            return;
        }
        // P3-2（fix-home-login-region）：详情封面走统一加载入口——URL 归一化 +
        // 缺封面回退首话封面 + 失败 1.2s 自动重试一次（与 PgcRowAdapter 同口径）。
        String url = PgcAdapter.normalizeCoverUrl(season.cover);
        if (url == null && season.first_ep != null) {
            url = PgcAdapter.normalizeCoverUrl(season.first_ep.cover);
        }
        int radius = getResources().getDimensionPixelSize(R.dimen.cover_radius);
        PgcAdapter.loadCover(detailCover, detailCover, url, radius);

        currentSeason = season;

        // 行1：评分 + 分隔线 + 类型（官方 tvScore「9.6分」/ tvPgcType「医疗 已完结 | 全10集」）。
        // G-12 分类前缀 = season detail styles（「医疗」类 genre 标签）；详情异步到达后回填。
        double score = season.scoreValue();
        if (score > 0) {
            scoreView.setVisibility(View.VISIBLE);
            scoreView.setText(context.getString(R.string.pgc_detail_score_fmt, season.score));
        } else {
            scoreView.setVisibility(View.GONE);
        }
        String status = season.is_finish == 1
                ? context.getString(R.string.pgc_detail_status_finish)
                : context.getString(R.string.pgc_detail_status_ongoing);
        String indexShow = season.index_show == null ? "" : season.index_show.trim();
        String baseType = indexShow.isEmpty()
                ? status
                : context.getString(R.string.pgc_detail_type_fmt, status, indexShow);
        String prefix = stylePrefix(detailCache.get(season.season_id));
        typeView.setText(prefix.isEmpty()
                ? baseType
                : context.getString(R.string.pgc_detail_type_prefix_fmt, prefix, baseType));
        // G-16：divider 显隐跟随官方 smali——类型文案非空才显示；官方为不可见间隔（无底色）。
        dividerType.setVisibility(TextUtils.isEmpty(typeView.getText())
                ? View.GONE : View.VISIBLE);
        buildChips(season);
        updateDescRow(season);
        requestDetailFor(season);
    }

    /** G-12：styles 分类前缀（官方 tvPgcType 前缀「医疗」；多样式按官方占位「热血/战斗/科幻」以 / 连接）。 */
    private static String stylePrefix(Models.PgcSeasonDetail detail) {
        if (detail == null || detail.styles == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String s : detail.styles) {
            if (s == null || s.trim().isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('/');
            }
            sb.append(s.trim());
        }
        return sb.toString();
    }

    /** G-12：行2 desc（官方 tvDescV2 条目：榜单标签优先，其次 evaluate 简介，最后 subTitle）。 */
    private void updateDescRow(Season season) {
        String text = "";
        boolean ranked = false;
        Models.PgcRankData.RankItem rankItem = findRank(season.season_id);
        if (rankItem != null && rankItem.rank > 0) {
            text = context.getString(R.string.pgc_detail_rank_fmt, categoryLabel, rankItem.rank);
            ranked = true;
        } else {
            Models.PgcSeasonDetail detail = detailCache.get(season.season_id);
            if (detail != null && !TextUtils.isEmpty(detail.evaluate)) {
                text = detail.evaluate;
            } else if (season.subTitle != null) {
                text = season.subTitle;
            }
        }
        descContent.setText(text);
        descRow.setVisibility(TextUtils.isEmpty(text) ? View.GONE : View.VISIBLE);
        descArrow.setVisibility(ranked ? View.VISIBLE : View.GONE);
    }

    private Models.PgcRankData.RankItem findRank(long seasonId) {
        if (rankCache == null) {
            return null;
        }
        for (Models.PgcRankData.RankItem it : rankCache) {
            if (it != null && it.season_id == seasonId) {
                return it;
            }
        }
        return null;
    }

    /** G-12：榜单列表每分区取一次（HomeFetchGate ≥2s 串行闸；失败保持空态=榜单标签隐藏）。 */
    private void requestRankList() {
        if (rankCache != null || rankFetching) {
            return;
        }
        rankFetching = true;
        HomeFetchGate.run(() -> BiliClient.fetchPgcRankList(seasonType,
                new BiliClient.Callback<Models.PgcRankData>() {
                    @Override
                    public void onSuccess(Models.PgcRankData data) {
                        rankFetching = false;
                        rankCache = data == null || data.list == null
                                ? new ArrayList<>() : data.list;
                        if (currentSeason != null) {
                            updateDetail(currentSeason);
                        }
                    }

                    @Override
                    public void onError(String reason) {
                        rankFetching = false;
                    }
                }));
    }

    /** G-12：season 详情（styles 前缀 + evaluate）按 season_id 缓存去重，同样过风控闸。 */
    private void requestDetailFor(Season season) {
        if (season == null || season.season_id <= 0
                || detailCache.containsKey(season.season_id)
                || detailInFlight.contains(season.season_id)) {
            return;
        }
        detailInFlight.add(season.season_id);
        final long sid = season.season_id;
        HomeFetchGate.run(() -> BiliClient.fetchPgcSeasonDetail(sid,
                new BiliClient.Callback<Models.PgcSeasonDetail>() {
                    @Override
                    public void onSuccess(Models.PgcSeasonDetail data) {
                        detailInFlight.remove(sid);
                        if (data != null) {
                            detailCache.put(sid, data);
                        }
                        if (currentSeason != null && currentSeason.season_id == sid) {
                            updateDetail(currentSeason);
                        }
                    }

                    @Override
                    public void onError(String reason) {
                        detailInFlight.remove(sid);
                    }
                }));
    }

    /** G-12：fl_tags chips（官方服务端标签图；replica 以 badge_info{bg_color,text} 同几何 chip 渲染）。 */
    private void buildChips(Season season) {
        tagsRow.removeAllViews();
        Season.BadgeInfo info = season == null ? null : season.badge_info;
        int color = info == null || info.bg_color == null ? -1 : parseColor(info.bg_color);
        if (info == null || TextUtils.isEmpty(info.text) || color == -1) {
            tagsRow.setVisibility(View.GONE);
            return;
        }
        tagsRow.setVisibility(View.VISIBLE);
        TextView chip = new TextView(context);
        chip.setText(info.text);
        chip.setTextColor(0xFFFFFFFF);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8f);
        chip.setGravity(android.view.Gravity.CENTER);
        int pad = getResources().getDimensionPixelSize(R.dimen.pgc_chip_pad_h);
        chip.setPadding(pad, 0, pad, 0);
        chip.setHeight(getResources().getDimensionPixelSize(R.dimen.pgc_chip_h));
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(getResources().getDisplayMetrics().density * 2f);
        chip.setBackground(bg);
        tagsRow.addView(chip);
    }

    private static int parseColor(String spec) {
        try {
            return android.graphics.Color.parseColor(spec);
        } catch (IllegalArgumentException e) {
            return -1;
        }
    }

    /** G-12：mIndexPageName 竖排提示（列表非空时显示「查看全部{分区名}」）。 */
    private void updateIndexHint(int itemCount) {
        if (indexHint == null) {
            return;
        }
        if (itemCount > 0) {
            indexHint.setText(context.getString(
                    R.string.pgc_index_view_all_fmt, categoryLabel));
            indexHint.setVisibility(View.VISIBLE);
        } else {
            indexHint.setVisibility(View.GONE);
        }
    }

    // ==================== 状态视图 ====================

    private void showLoading() {
        stateView.setVisibility(View.VISIBLE);
        stateProgress.setVisibility(View.VISIBLE);
        stateText.setText(R.string.loading);
        retryButton.setVisibility(View.GONE);
        // p3b-p1 G3-09：官方加载态=纯黑底+粉圆弧 spinner（official/tab1.png）；
        // 灰底卡（pgc_detail_cover ph_cover #313131）加载期隐藏，避免灰卡观感。
        detailCover.setVisibility(View.GONE);
    }

    private void showState(String text, boolean withRetry) {
        stateView.setVisibility(View.VISIBLE);
        stateProgress.setVisibility(View.GONE);
        stateText.setText(text);
        retryButton.setVisibility(withRetry ? View.VISIBLE : View.GONE);
        detailCover.setVisibility(View.GONE);
        if (withRetry) {
            retryButton.requestFocus();
        }
    }

    private void showEmpty(String text) {
        showState(text, false);
    }

    private void hideState() {
        stateView.setVisibility(View.GONE);
        // G3-09：数据到达后恢复详情封面位（Glide 加载封面，占位为官方封面容器）
        detailCover.setVisibility(View.VISIBLE);
    }

    // ==================== PageController ====================

    @Override
    public boolean isAtTop() {
        return layoutManager.findFirstVisibleItemPosition() <= 0;
    }

    /** 官方 BACK → go2Top：PGC 行卡列表回到 position 0（焦点回收由 MainActivity 负责）。 */
    @Override
    public void scrollToTop() {
        layoutManager.scrollToPosition(0);
    }

    /** focus-nav-fix：卡内容容器 = 单列行卡列表（入口行 entryRow 与右侧详情区
     *  在容器外，不计入「上方卡」判定；入口行/详情区焦点的 UP 保持旧拦截语义）。 */
    @Override
    public View getFeedContainer() {
        return list;
    }

    /** focus-nav-fix：行卡列表为单列（346x91）——持焦视图在 list 内即无横向邻卡，
     *  LEFT/RIGHT 消费保持焦点（与 MainActivity id 白名单 pgc_row_root 同口径的
     *  容器版兜底：行卡子视图持焦等 id 白名单漏判情形同样覆盖）。入口行 item
     *  （cl_tab_item）不在 list 内 → 横移仍走几何搜索（入口行双 item 横排）。 */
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
