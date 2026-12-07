package com.csy.bilitv;

import android.content.Context;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;

import java.util.ArrayList;
import java.util.List;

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
 * <p>不复刻（无数据源/无素材，记录于对照表）：fl_tags（服务端标签图）、iv_left_icon（榜单图标）、
 * mPlayALlButton 追剧按钮（无 follow API）、mIndexPageName 竖排提示。</p>
 */
public class PgcPartitionPage extends FrameLayout implements PageController {

    private final Context context;
    private final int seasonType;
    private final FeedPage.ItemCallback<Season> activateCallback;

    private LinearLayout entryRow;
    private RecyclerView list;
    private LinearLayoutManager layoutManager;
    private PgcRowAdapter adapter;

    private ImageView detailCover;
    private TextView scoreView;
    private View dividerType;
    private TextView typeView;
    private TextView descView;

    private View stateView;
    private View stateProgress;
    private TextView stateText;
    private View retryButton;

    private int currentSort = BiliClient.PGC_SORT_RECOMMEND;
    private int selectedEntry = 0;
    private int currentPage = 0;
    private boolean loading = false;
    private boolean hasNext = false;
    private final List<Season> accumulated = new ArrayList<>();

    public PgcPartitionPage(Context context, int seasonType,
                            FeedPage.ItemCallback<Season> activateCallback) {
        super(context);
        this.context = context;
        this.seasonType = seasonType;
        this.activateCallback = activateCallback;
        LayoutInflater.from(context).inflate(R.layout.view_pgc_page, this, true);

        entryRow = findViewById(R.id.pgc_entry_row);
        list = findViewById(R.id.pgc_list);
        detailCover = findViewById(R.id.pgc_detail_cover);
        scoreView = findViewById(R.id.tv_score);
        dividerType = findViewById(R.id.divider_pgc_type);
        typeView = findViewById(R.id.tv_pgc_type);
        descView = findViewById(R.id.tv_desc);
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
    }

    private void maybeLoadMore() {
        if (loading || !hasNext) {
            return;
        }
        int last = layoutManager.findLastVisibleItemPosition();
        if (last >= adapter.getItemCount() - 1 && adapter.getItemCount() > 0) {
            loadPage(currentPage + 1);
        }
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
        if (loading) {
            return;
        }
        loading = true;
        // 与 FeedPage.fetch 一致：仅空列表时显示全屏加载态（刷新保留旧数据静默替换）
        if (adapter.getItemCount() == 0) {
            showLoading();
        }
        final int requestPage = page;
        HomeFetchGate.run(new Runnable() {
            @Override
            public void run() {
                BiliClient.fetchPgcSeasonList(seasonType, currentSort, page,
                        new BiliClient.Callback<Models.PgcSeasonListData>() {
                            @Override
                            public void onSuccess(Models.PgcSeasonListData data) {
                                loading = false;
                                if (data == null || data.list == null || data.list.isEmpty()) {
                                    if (requestPage == 1) {
                                        accumulated.clear();
                                        adapter.setItems(accumulated);
                                        hasNext = false;
                                        showEmpty(context.getString(R.string.empty));
                                    }
                                    return;
                                }
                                hasNext = data.has_next == 1;
                                currentPage = requestPage;
                                if (requestPage == 1) {
                                    accumulated.clear();
                                    accumulated.addAll(data.list);
                                    adapter.setItems(accumulated);
                                    hideState();
                                    // 官方默认详情 = 首项（焦点未落入列表时信息栏非空）
                                    updateDetail(accumulated.get(0));
                                } else {
                                    accumulated.addAll(data.list);
                                    adapter.addItems(data.list);
                                }
                            }

                            @Override
                            public void onError(String reason) {
                                loading = false;
                                if (adapter.getItemCount() == 0) {
                                    showState(context.getString(R.string.load_failed, reason), true);
                                }
                                // 翻页失败：保留已有列表，不弹全局错误（滚动到底静默停更）
                            }
                        });
            }
        });
    }

    // ==================== 右侧详情区 ====================

    private void updateDetail(Season season) {
        if (season == null) {
            return;
        }
        String url = season.cover == null ? "" : season.cover.replace("http://", "https://");
        int radius = getResources().getDimensionPixelSize(R.dimen.cover_radius);
        Glide.with(context).load(TextUtils.isEmpty(url) ? null : url)
                .placeholder(android.R.color.transparent)
                .transform(new RoundedCorners(radius))
                .into(detailCover);

        // 行1：评分 + 分隔线 + 类型（官方 tvScore「9.6分」/ tvPgcType「已完结 | 全10集」；
        // 官方含分区名前缀（如「医疗」），列表接口无 area 字段 → 省略，记录对照表）
        double score = season.scoreValue();
        if (score > 0) {
            scoreView.setVisibility(View.VISIBLE);
            scoreView.setText(context.getString(R.string.pgc_detail_score_fmt, season.score));
            dividerType.setVisibility(View.VISIBLE);
        } else {
            scoreView.setVisibility(View.GONE);
            dividerType.setVisibility(View.GONE);
        }
        String status = season.is_finish == 1
                ? context.getString(R.string.pgc_detail_status_finish)
                : context.getString(R.string.pgc_detail_status_ongoing);
        String indexShow = season.index_show == null ? "" : season.index_show.trim();
        typeView.setText(indexShow.isEmpty()
                ? status
                : context.getString(R.string.pgc_detail_type_fmt, status, indexShow));

        // 行2：简介（官方 tvDescV2 为榜单文案服务端下发；replica 用 season.subTitle tagline）
        descView.setText(season.subTitle == null ? "" : season.subTitle);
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
            retryButton.requestFocus();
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
        return layoutManager.findFirstVisibleItemPosition() <= 0;
    }
}