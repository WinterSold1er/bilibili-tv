package com.csy.bilitv;

import android.content.Context;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * pgcstruct-p1：频道页（左 chips 列 + 右侧单列行卡）。
 *
 * <p>官方结构（UGCChannelFragment，off_tab_pd 实测 bounds，页面内 y = 官方 y − 112）：</p>
 * <ul>
 *   <li>左 chips 列 mGroupRv (0,120,162,720)：chip 157x48，pitch 59（gap 11），
 *       首个 y=125 → 页面 y 13。11 chips 总高 649 > 页高 → 官方可滚动（RecyclerView）。</li>
 *   <li>右侧单列 mCardListRv (147,115,535,720) 388 固定宽：行卡 346x92 @x=168
 *       （list padding 21）；535 右为空白区（官方同构，replica 保留）。</li>
 * </ul>
 *
 * <p>数据映射：官方频道内容按 CategoryManager 服务端分区下发，无可用拉取 API →
 * chips 承载结构/焦点/选中态 1:1（官方 dump 实证 11 频道名，静态 UI 数据），
 * 选中不过滤内容；右侧列表 = popular feed（现有接口，与替换前的占位同源）。</p>
 *
 * <p>行卡复用 {@link HomeRowAdapter} + item_home_row（346x91）；官方频道行卡 346x92，
 * 高度差 1px（官方 dump 尾卡 87 为截断态，完整卡 92）——记录于对照表。</p>
 */
public class ChannelPage extends FrameLayout implements PageController {

    private static final int[] CHIP_LABEL_RES = {
            R.string.channel_chip_comedy, R.string.channel_chip_game, R.string.channel_chip_clip,
            R.string.channel_chip_tech, R.string.channel_chip_music, R.string.channel_chip_star,
            R.string.channel_chip_farm, R.string.channel_chip_podcast, R.string.channel_chip_sport,
            R.string.channel_chip_knowledge, R.string.channel_chip_beauty
    };

    private final Context context;
    private final FeedPage.ItemCallback<Models.VideoCard> activateCallback;

    private RecyclerView chipRv;
    private RecyclerView list;
    private LinearLayoutManager listLayout;
    private ChannelChipAdapter chipAdapter;
    private HomeRowAdapter rowAdapter;

    private View stateView;
    private View stateProgress;
    private TextView stateText;
    private View retryButton;

    private boolean loading = false;
    private boolean hasNext = false;
    private final List<Models.VideoCard> accumulated = new ArrayList<>();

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
                loadPage(1);
            }
        });
    }

    // ==================== 左 chips 列 ====================

    private void setupChips() {
        String[] chips = new String[CHIP_LABEL_RES.length];
        for (int i = 0; i < CHIP_LABEL_RES.length; i++) {
            chips[i] = context.getString(CHIP_LABEL_RES[i]);
        }
        chipAdapter = new ChannelChipAdapter(chips, new ChannelChipAdapter.OnChipSelectListener() {
            @Override
            public void onChipSelected(int position, String name) {
                // 官方频道切换内容按服务端分区下发，无可用 API → 选中仅视觉（见类 javadoc）
            }
        });
        chipRv.setLayoutManager(new LinearLayoutManager(context));
        chipRv.setAdapter(chipAdapter);
        // chip 间距 11px（官方 pitch 59 = 48+11）
        int gap = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP,
                7.33f, context.getResources().getDisplayMetrics()));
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
        rowAdapter = new HomeRowAdapter(context, activateCallback);
        list.setAdapter(rowAdapter);
        // 行距与首页行卡一致（row_gap 5px；官方频道行卡 pitch 无 dump 证据）
        int gap = getResources().getDimensionPixelSize(R.dimen.row_gap);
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
        int last = listLayout.findLastVisibleItemPosition();
        if (last >= rowAdapter.getItemCount() - 1 && rowAdapter.getItemCount() > 0) {
            loadPage(accumulated.size() / 20 + 1);
        }
    }

    // ==================== 数据加载 ====================

    /** 与 {@link FeedPage#start()} 同契约：每次 tab 选中即重载第 1 页。 */
    @Override
    public void start() {
        loadPage(1);
    }

    private void loadPage(final int page) {
        if (loading) {
            return;
        }
        loading = true;
        if (rowAdapter.getItemCount() == 0) {
            showLoading();
        }
        final int requestPage = page;
        HomeFetchGate.run(new Runnable() {
            @Override
            public void run() {
                BiliClient.fetchPopular(page, new BiliClient.Callback<Models.PopularData>() {
                    @Override
                    public void onSuccess(Models.PopularData data) {
                        loading = false;
                        List<Models.VideoCard> items = data == null ? null : data.list;
                        // 与替换前占位一致：popular 接口无 has_next，size>=20 视为有下一页
                        hasNext = items != null && items.size() >= 20;
                        if (items == null || items.isEmpty()) {
                            if (requestPage == 1) {
                                accumulated.clear();
                                rowAdapter.setItems(accumulated);
                                showEmpty(context.getString(R.string.empty));
                            }
                            return;
                        }
                        if (requestPage == 1) {
                            accumulated.clear();
                            accumulated.addAll(items);
                            rowAdapter.setItems(accumulated);
                        } else {
                            accumulated.addAll(items);
                            rowAdapter.addItems(items);
                        }
                        hideState();
                    }

                    @Override
                    public void onError(String reason) {
                        loading = false;
                        if (rowAdapter.getItemCount() == 0) {
                            showState(context.getString(R.string.load_failed, reason), true);
                        }
                    }
                });
            }
        });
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
        return listLayout.findFirstVisibleItemPosition() <= 0;
    }
}