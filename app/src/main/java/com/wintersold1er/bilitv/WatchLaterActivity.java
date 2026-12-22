package com.wintersold1er.bilitv;

import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * 「稍后再看」页（Phase 2，MineActivity container_watch_later 入口）。
 *
 * <p>官方对齐（ibili-spec/decoded，reviewer-63 取证 #1562）：官方经
 * {@code /favorite}（FavoriteActivity 左 rail 哨兵 fid=-8 + showWatchLater）
 * 展示；本应用无 FavoriteActivity，按任务裁决新建独立单列表/网格页
 * （不改 HistFavBase 硬塞第三 mode）。数据 {@code GET /x/tv/to_views}
 * （{@link BiliClient#fetchWatchLaterPaged}，pn 起 1、ps=100），
 * 4 列网格（官方 SmallCardItemBinder）、封面 horizontal_url 优先 /
 * vertical_url 兜底（{@link WatchLaterLogic#coverUrl}）、空态按登录态
 * 取官方 {@code no_watch_later_data}/{@code not_login_watch_later}。</p>
 *
 * <p>登录态统一谓词 {@link MinePageLogic#isLoggedIn}；请求 access_key 仅
 * TvAuthStore 有效时取其值（Web Cookie ≠ access_key，见
 * {@link WatchLaterLogic#accessKeyForRequest}）。点击：card_id&gt;0 →
 * {@link PlayerActivity}（EXTRA_AID）；card_id≤0 → Toast 不可播
 * （禁止静默）。PGC/课堂/直播分流未证实 → 只做 aid 通路。</p>
 *
 * <p>分页：滚动预取 + 末卡聚焦触底加载下一页；loading 防重入；代次守卫
 * 丢弃过期回调；首屏 loading/空/错误+重试；追加失败保留已有列表并
 * Toast + 日志（不崩）；BACK 默认返回。</p>
 */
public class WatchLaterActivity extends ScaledActivityBase {

    private static final String TAG = "BiliTV.WatchLater";

    /** 官方 SmallCardItemBinder 4 列。 */
    private static final int SPAN_COUNT = 4;

    /** 滚动预取裕量：剩余可见位置 ≤2 时提前拉下一页（与 FeedPage 同口径）。 */
    private static final int PREFETCH_MARGIN = 2;

    private RecyclerView grid;
    private WatchLaterAdapter adapter;
    private View stateView;
    private ProgressBar stateProgress;
    private TextView stateText;
    private Button retryButton;

    private final List<Models.AutoPlayCard> items = new ArrayList<>();
    private int nextPage = WatchLaterLogic.FIRST_PAGE;
    private boolean loading;
    private boolean hasMore;
    /** 代次守卫：每次（重）载递增，回调携带发出时代次，过期即丢弃。 */
    private int generation;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentViewScaled(R.layout.activity_watch_later);

        grid = findViewById(R.id.watch_later_grid);
        grid.setLayoutManager(new GridLayoutManager(this, SPAN_COUNT));
        adapter = new WatchLaterAdapter();
        grid.setAdapter(adapter);
        grid.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                maybeLoadMore();
            }
        });

        stateView = findViewById(R.id.state_view);
        stateProgress = findViewById(R.id.state_progress);
        stateText = findViewById(R.id.state_text);
        retryButton = findViewById(R.id.retry_button);
        retryButton.setFocusableInTouchMode(true);
        retryButton.setOnClickListener(v -> loadFirstPage());

        loadFirstPage();
    }

    private boolean isLoggedIn() {
        return MinePageLogic.isLoggedIn(AuthSession.isLogin(), TvAuthStore.isValid());
    }

    private String requestAccessKey() {
        return WatchLaterLogic.accessKeyForRequest(TvAuthStore.isValid(), TvAuthStore.accessKey());
    }

    private void loadFirstPage() {
        generation++;
        items.clear();
        adapter.setItems(items);
        nextPage = WatchLaterLogic.FIRST_PAGE;
        hasMore = true;
        loading = false;
        fetchPage(WatchLaterLogic.FIRST_PAGE);
    }

    private void fetchPage(final int pn) {
        if (loading) {
            return; // 防重入
        }
        loading = true;
        final int gen = generation;
        if (items.isEmpty()) {
            showState(stateText, true, null, false);
        }
        BiliClient.fetchWatchLaterPaged(requestAccessKey(), pn,
                WatchLaterLogic.PAGE_SIZE_DEFAULT, new BiliClient.Callback<Models.WatchLaterContent>() {
                    @Override
                    public void onSuccess(Models.WatchLaterContent content) {
                        if (gen != generation || isFinishing() || isDestroyed()) {
                            return; // 过期/已退出回调丢弃
                        }
                        loading = false;
                        List<Models.AutoPlayCard> cards = content == null ? null : content.cards;
                        Models.WatchLaterContent.WatchPage page =
                                content == null ? null : content.page;
                        if (pn <= WatchLaterLogic.FIRST_PAGE) {
                            items.clear();
                            items.addAll(WatchLaterLogic.dedupeAppend(null, cards));
                            adapter.setItems(items);
                        } else {
                            List<Models.AutoPlayCard> merged =
                                    WatchLaterLogic.dedupeAppend(items, cards);
                            int before = items.size();
                            items.clear();
                            items.addAll(merged);
                            if (items.size() > before) {
                                adapter.notifyItemRangeInserted(before, items.size() - before);
                            } else {
                                adapter.notifyDataSetChanged();
                            }
                        }
                        hasMore = WatchLaterLogic.hasMore(cards, page,
                                WatchLaterLogic.PAGE_SIZE_DEFAULT);
                        if (hasMore) {
                            nextPage = pn + 1;
                        }
                        if (items.isEmpty()) {
                            showEmpty();
                        } else {
                            hideState();
                            focusFirstItem();
                        }
                        Log.i(TAG, "page " + pn + " ok: cards="
                                + (cards == null ? 0 : cards.size())
                                + ", total=" + items.size() + ", hasMore=" + hasMore);
                    }

                    @Override
                    public void onError(String reason) {
                        if (gen != generation || isFinishing() || isDestroyed()) {
                            return;
                        }
                        loading = false;
                        String msg = reason == null ? "未知错误" : reason;
                        if (items.isEmpty()) {
                            showState(stateText, false, getString(R.string.load_failed, msg), true);
                        } else {
                            // 追加失败：保留已有列表，提示 + 日志，不崩、不清列表。
                            Toast.makeText(WatchLaterActivity.this,
                                    getString(R.string.load_more_failed, msg),
                                    Toast.LENGTH_SHORT).show();
                            Log.w(TAG, "append page " + pn + " failed: " + msg);
                        }
                    }
                });
    }

    private void maybeLoadMore() {
        if (loading || !hasMore) {
            return;
        }
        RecyclerView.LayoutManager lm = grid.getLayoutManager();
        if (!(lm instanceof LinearLayoutManager)) {
            return;
        }
        int last = ((LinearLayoutManager) lm).findLastVisibleItemPosition();
        if (adapter.getItemCount() > 0 && last >= adapter.getItemCount() - 1 - PREFETCH_MARGIN) {
            fetchPage(nextPage);
        }
    }

    /** 末卡获得焦点即触底加载（滚动事件不触发的遥控路径兜底）。 */
    private void onItemFocused(int position) {
        if (position >= 0 && position >= adapter.getItemCount() - 1) {
            maybeLoadMore();
        }
    }

    private void showEmpty() {
        int resId = WatchLaterLogic.EMPTY_KEY_LOGGED_IN.equals(WatchLaterLogic.emptyKey(isLoggedIn()))
                ? R.string.no_watch_later_data : R.string.not_login_watch_later;
        showState(stateText, false, getString(resId), false);
    }

    private void showState(TextView text, boolean showProgress, @Nullable String message,
                           boolean withRetry) {
        stateView.setVisibility(View.VISIBLE);
        stateProgress.setVisibility(showProgress ? View.VISIBLE : View.GONE);
        if (message != null) {
            text.setText(message);
        } else if (showProgress) {
            // loading 不传文案时不保留上一态（空/错误）旧文案。
            text.setText(R.string.loading);
        } else {
            text.setText("");
        }
        retryButton.setVisibility(withRetry ? View.VISIBLE : View.GONE);
        if (withRetry) {
            if (!retryButton.requestFocus()) {
                retryButton.requestFocusFromTouch();
            }
        }
    }

    private void hideState() {
        stateView.setVisibility(View.GONE);
    }

    private void focusFirstItem() {
        View first = grid.findViewHolderForAdapterPosition(0) == null
                ? null : grid.getChildAt(0);
        if (first != null && !first.requestFocus()) {
            first.requestFocusFromTouch();
        }
    }

    private void onCardActivated(Models.AutoPlayCard card) {
        if (WatchLaterLogic.clickAction(card) == WatchLaterLogic.ClickAction.PLAY) {
            Intent intent = new Intent(this, PlayerActivity.class);
            intent.putExtra(PlayerActivity.EXTRA_AID, card.cardId);
            startActivity(intent);
        } else {
            Toast.makeText(this, R.string.watch_later_unplayable, Toast.LENGTH_SHORT).show();
        }
    }

    /** 4 列卡片适配器：item_watch_later_card，封面走 PgcAdapter.loadCover 统一入口。 */
    private final class WatchLaterAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

        class Holder extends RecyclerView.ViewHolder {
            final View root;
            final View coverFrame;
            final ImageView cover;
            final TextView title;
            final TextView meta;
            final TextView subtitle;

            Holder(@NonNull View v) {
                super(v);
                root = v;
                coverFrame = v.findViewById(R.id.cover_frame);
                cover = v.findViewById(R.id.iv_cover);
                title = v.findViewById(R.id.tv_title);
                meta = v.findViewById(R.id.tv_meta);
                subtitle = v.findViewById(R.id.tv_subtitle);
            }
        }

        void setItems(List<Models.AutoPlayCard> list) {
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = getLayoutInflater().inflate(R.layout.item_watch_later_card, parent, false);
            return new Holder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            final Models.AutoPlayCard card = items.get(position);
            Holder h = (Holder) holder;
            h.title.setText(card.title == null ? "" : card.title);
            String meta = WatchLaterLogic.metaText(card);
            h.meta.setText(meta);
            h.meta.setVisibility(meta.isEmpty() ? View.GONE : View.VISIBLE);
            String sub = WatchLaterLogic.subtitleText(card);
            h.subtitle.setText(sub);
            h.subtitle.setVisibility(sub.isEmpty() ? View.GONE : View.VISIBLE);
            int radius = h.root.getResources().getDimensionPixelSize(R.dimen.cover_radius);
            PgcAdapter.loadCover(h.root, h.cover,
                    PgcAdapter.normalizeCoverUrl(WatchLaterLogic.coverUrl(card)), radius);
            VideoGridAdapter.applyFocusScale(h.root, h.coverFrame);
            h.root.setOnClickListener(v -> onCardActivated(card));
            h.root.setOnFocusChangeListener((v, hasFocus) -> {
                if (hasFocus) {
                    onItemFocused(h.getBindingAdapterPosition());
                }
            });
        }

        @Override
        public int getItemCount() {
            return items.size();
        }
    }
}
