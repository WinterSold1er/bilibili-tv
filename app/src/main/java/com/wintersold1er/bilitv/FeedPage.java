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
        setLayoutParams(new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        grid = new RecyclerView(context);
        grid.setId(View.generateViewId());
        if (rowCardMode) {
            // 官方单列行卡：左缩进 27px（rv_list x=27），单列垂直滚动，行卡 346x91。
            grid.setLayoutManager(new LinearLayoutManager(context));
            int indent = dp(context, 18f);   // 27px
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
        items.clear();
        page = 1;
        done = false;
        adapter.setItems(items);
        fetch(1);
    }

    private void fetch(int p) {
        if (loading) {
            return;
        }
        loading = true;
        page = p;
        if (items.isEmpty()) {
            showLoading();
        }
        loader.fetch(p, new PageCallback<T>() {
            @Override
            public void onResult(List<T> result, boolean hasNext) {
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
            }

            @Override
            public void onError(String reason) {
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
        if (last >= adapter.getItemCount() - 1) {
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

    public void focusFirstItem() {
        grid.scrollToPosition(0);
        grid.post(new Runnable() {
            @Override
            public void run() {
                if (adapter.getItemCount() == 0) {
                    return;
                }
                RecyclerView.LayoutManager lm = grid.getLayoutManager();
                View first = lm == null ? null : lm.findViewByPosition(0);
                if (first != null) {
                    first.requestFocus();
                }
            }
        });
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
            retryButton.requestFocus();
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

    private static int dp(Context context, float value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, context.getResources().getDisplayMetrics()));
    }
}