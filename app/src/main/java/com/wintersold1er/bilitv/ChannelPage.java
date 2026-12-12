package com.wintersold1er.bilitv;

import android.content.Context;
import android.view.KeyEvent;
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
 *   <li>右侧单列 mCardListRv (147,115,535,720) dump 来源（147..535），与官方资源
 *       wrap_content 口径冲突，按 dump 宽 388px 实施：行卡 346x92 @x=168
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
        return best != null && best.requestFocus();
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
