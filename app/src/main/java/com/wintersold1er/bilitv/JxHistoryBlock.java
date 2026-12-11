package com.wintersold1er.bilitv;

import android.content.Context;
import android.text.TextUtils;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;

import java.util.ArrayList;
import java.util.List;

/**
 * GM-025 精选页历史记录块（官方 off_12_jx.xml y396-539 行 1:1）。
 *
 * <p>结构：横向 RecyclerView = ① 入口卡（item_jx_hist_entry：最近一条「看至N%」
 * + 「历史记录 / 点击查看全部观看历史」）+ ② 历史视频卡 ×N（封面 + 时长角标 +
 * 标题 + 「看至N%」）。数据源 = B 站观看历史接口（BiliClient.fetchHistory，
 * type=archive，fav-history-spec/API.md §3 实测规格）。
 *
 * <p>状态机：
 * <ul>
 *   <li>未登录 → 行1 显示官方 history_login_text「登录账号同步历史记录」，
 *       CENTER → 扫码登录（onNeedLogin）；</li>
 *   <li>已登录 → 5min 缓存 TTL，经 HomeFetchGate（≥2s 串行风控闸）拉取；
 *       列表空 → 行1 显示「暂无观看历史」；</li>
 *   <li>入口卡 CENTER → 历史页（onOpenHistory）；视频卡 CENTER → 续播
 *       （onPlayHistory，携带 bvid/aid/cid/progress）。</li>
 * </ul>
 */
public class JxHistoryBlock extends FrameLayout {

    private static final String TAG = "BiliTV.JxHist";

    /** 历史卡最多展示条数（官方可见 3 条，1024 画布可容 4 条，任务书 3-4 条）。 */
    private static final int MAX_CARDS = 4;
    /** 缓存 TTL：与历史页首页缓存一致（dev-fav 验收口径）。 */
    private static final long CACHE_TTL_MS = 5 * 60 * 1000L;

    /** 跨页面重建存活的数据缓存（pages[] 缓存页面 View，但 Activity 重建需重取）。 */
    private static List<Models.HistoryItem> sCache;
    private static long sCachedAt;

    /** 块行为回调（由 MainActivity 注入：历史页/登录/续播）。 */
    public interface Callbacks {
        /** 入口卡 CENTER（已登录）→ 历史页。 */
        void onOpenHistory();

        /** 入口卡 CENTER（未登录）→ 扫码登录。 */
        void onNeedLogin();

        /** 历史视频卡 CENTER → 续播（bvid/aid/cid/progress）。 */
        void onPlayHistory(Models.HistoryItem item);
    }

    private final Callbacks callbacks;
    private final JxHistAdapter adapter = new JxHistAdapter();
    private boolean loading;

    public JxHistoryBlock(Context context, Callbacks callbacks) {
        super(context);
        this.callbacks = callbacks;
        LayoutInflater.from(context).inflate(R.layout.view_jx_hist_block, this, true);
        RecyclerView rv = findViewById(R.id.jx_hist_rv);
        rv.setLayoutManager(new LinearLayoutManager(context,
                LinearLayoutManager.HORIZONTAL, false));
        rv.setAdapter(adapter);
        // 块内数据未就绪前不抢焦点；卡片 focusable 由布局声明。
        setFocusable(false);
        setFocusableInTouchMode(false);
    }

    /**
     * 刷新：未登录直接渲染登录态（零请求）；已登录走 5min TTL 缓存 +
     * HomeFetchGate 串行风控拉取。重复调用幂等。
     */
    public void refresh(boolean force) {
        if (!AuthSession.isLogin()) {
            renderLoginState();
            return;
        }
        long now = System.currentTimeMillis();
        if (!force && sCache != null && now - sCachedAt < CACHE_TTL_MS) {
            adapter.notifyDataSetChanged();
            return;
        }
        if (loading) {
            return;
        }
        loading = true;
        HomeFetchGate.run(new Runnable() {
            @Override
            public void run() {
                BiliClient.fetchHistory(null, new BiliClient.Callback<Models.HistoryData>() {
                    @Override
                    public void onSuccess(Models.HistoryData data) {
                        loading = false;
                        if (data != null && data.list != null) {
                            sCache = new ArrayList<>(data.list);
                            sCachedAt = System.currentTimeMillis();
                        } else if (sCache == null) {
                            sCache = new ArrayList<Models.HistoryItem>();
                            sCachedAt = System.currentTimeMillis();
                        }
                        adapter.notifyDataSetChanged();
                    }

                    @Override
                    public void onError(String reason) {
                        loading = false;
                        Log.w(TAG, "history fetch failed: " + reason);
                        // 失败不弹层（精选页主内容区另有状态机）：有缓存渲染缓存，
                        // 无缓存按空态渲染（入口卡「暂无观看历史」）。
                        if (sCache == null) {
                            sCache = new ArrayList<Models.HistoryItem>();
                        }
                        adapter.notifyDataSetChanged();
                    }
                });
            }
        });
    }

    /** 未登录态：清缓存渲染（避免残留他人数据）。 */
    private void renderLoginState() {
        if (sCache != null) {
            sCache = null;
            sCachedAt = 0;
        }
        adapter.notifyDataSetChanged();
    }

    /**
     * focus-nav-fix：块内是否存在历史卡横向邻卡（入口卡右侧还有可横移目标）。
     * 入口卡恒在（itemCount = 1 + min(历史数, MAX_CARDS)）；未登录/空历史时
     * itemCount==1 → 入口卡无邻卡 → JxPage 据此消费 LEFT/RIGHT 防焦点抛出。
     */
    boolean hasHorizontalNeighbor() {
        return adapter.getItemCount() > 1;
    }

    private List<Models.HistoryItem> items() {
        return sCache == null ? new ArrayList<Models.HistoryItem>() : sCache;
    }

    /** 「看至N%」：progress/duration 百分比；无进度/已看完返回 -1（隐藏）。 */
    static int progressPercent(Models.HistoryItem item) {
        if (item == null || item.progress <= 0 || item.is_finish != 0
                || item.duration <= 0) {
            return -1;
        }
        int pct = (int) (item.progress * 100 / item.duration);
        return pct <= 0 ? 1 : Math.min(pct, 99);
    }

    // ---------------------------------------------------------------- 适配器

    private static final int TYPE_ENTRY = 0;
    private static final int TYPE_CARD = 1;

    private final class JxHistAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

        @Override
        public int getItemCount() {
            // 入口卡恒在；卡片最多 MAX_CARDS。
            List<Models.HistoryItem> list = items();
            return 1 + Math.min(list.size(), MAX_CARDS);
        }

        @Override
        public int getItemViewType(int position) {
            return position == 0 ? TYPE_ENTRY : TYPE_CARD;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent,
                int viewType) {
            int layout = viewType == TYPE_ENTRY
                    ? R.layout.item_jx_hist_entry : R.layout.item_jx_hist_card;
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(layout, parent, false);
            // 官方卡间距（off_12_jx dump ×1.0 画布）：入口 llRoot x43..270，卡1 x285
            // （入口→卡1 间距 15px）；卡 218x123，pitch 237 = 218+19（卡→卡间距 19px）。
            RecyclerView.LayoutParams lp = (RecyclerView.LayoutParams) v.getLayoutParams();
            if (lp != null) {
                //noinspection deprecation（LTR TV 布局，rightMargin 等价 marginEnd）
                lp.rightMargin = parent.getResources().getDimensionPixelSize(
                        viewType == TYPE_ENTRY ? R.dimen.jx_hist_entry_gap
                                : R.dimen.jx_hist_card_gap);
                v.setLayoutParams(lp);
            }
            return viewType == TYPE_ENTRY ? new EntryHolder(v) : new CardHolder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder,
                int position) {
            if (holder instanceof EntryHolder) {
                bindEntry((EntryHolder) holder);
            } else if (holder instanceof CardHolder) {
                bindCard((CardHolder) holder, position - 1);
            }
        }
    }

    private static final class EntryHolder extends RecyclerView.ViewHolder {
        final View root;
        final View itemRow;
        final TextView itemTitle;
        final TextView itemProgress;

        EntryHolder(@NonNull View v) {
            super(v);
            root = v;
            itemRow = v.findViewById(R.id.jx_hist_item_row);
            itemTitle = v.findViewById(R.id.tv_jx_hist_item_title);
            itemProgress = v.findViewById(R.id.tv_jx_hist_item_progress);
        }
    }

    private static final class CardHolder extends RecyclerView.ViewHolder {
        final View root;
        final View coverFrame;
        final ImageView cover;
        final TextView title;
        final TextView progress;
        final TextView duration;

        CardHolder(@NonNull View v) {
            super(v);
            root = v;
            coverFrame = v.findViewById(R.id.jx_hist_cover_frame);
            cover = v.findViewById(R.id.iv_jx_hist_cover);
            title = v.findViewById(R.id.tv_jx_hist_card_title);
            progress = v.findViewById(R.id.tv_jx_hist_card_progress);
            duration = v.findViewById(R.id.tv_jx_hist_duration);
        }
    }

    private void bindEntry(EntryHolder h) {
        Context ctx = h.root.getContext();
        boolean login = AuthSession.isLogin();
        List<Models.HistoryItem> list = items();
        Models.HistoryItem latest = list.isEmpty() ? null : list.get(0);

        if (!login) {
            // 官方 history_login_text：登录账号同步历史记录
            h.itemTitle.setText(R.string.jx_hist_login_hint);
            h.itemProgress.setVisibility(View.GONE);
        } else if (latest == null) {
            h.itemTitle.setText(R.string.history_empty);
            h.itemProgress.setVisibility(View.GONE);
        } else {
            h.itemTitle.setText(TextUtils.isEmpty(latest.title) ? "" : latest.title);
            int pct = progressPercent(latest);
            if (pct >= 0) {
                h.itemProgress.setText(ctx.getString(
                        R.string.jx_hist_progress_fmt, pct));
                h.itemProgress.setVisibility(View.VISIBLE);
            } else {
                h.itemProgress.setVisibility(View.GONE);
            }
        }
        h.root.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (callbacks == null) {
                    return;
                }
                if (AuthSession.isLogin()) {
                    callbacks.onOpenHistory();
                } else {
                    callbacks.onNeedLogin();
                }
            }
        });
    }

    private void bindCard(CardHolder h, int index) {
        List<Models.HistoryItem> list = items();
        if (index >= list.size()) {
            return;
        }
        final Models.HistoryItem item = list.get(index);
        h.title.setText(TextUtils.isEmpty(item.title) ? "" : item.title);

        // 时长角标：官方 tvCardVideoDuration（m:ss，9.6px）；无时长隐藏
        String dur = FavMediaAdapter.formatDuration(item.duration);
        h.duration.setText(TextUtils.isEmpty(dur) ? "" : dur);
        h.duration.setVisibility(TextUtils.isEmpty(dur) ? View.GONE : View.VISIBLE);

        // 「看至N%」进度文案（任务书要求；官方 tvItemSubtitle 同款样式）
        int pct = progressPercent(item);
        if (pct >= 0) {
            h.progress.setText(h.root.getContext().getString(
                    R.string.jx_hist_progress_fmt, pct));
            h.progress.setVisibility(View.VISIBLE);
        } else {
            h.progress.setVisibility(View.GONE);
        }

        // 封面：顶层 cover 为空用 covers[] 兜底（API.md §3.2），与历史页一致
        String url = item.cover;
        if (TextUtils.isEmpty(url) && item.covers != null && !item.covers.isEmpty()) {
            url = item.covers.get(0);
        }
        url = url == null ? "" : url.replace("http://", "https://");
        int radius = h.root.getResources().getDimensionPixelSize(R.dimen.cover_radius);
        Glide.with(h.root).load(TextUtils.isEmpty(url) ? null : url)
                .placeholder(android.R.color.transparent)
                .transform(new RoundedCorners(radius))
                .into(h.cover);

        VideoGridAdapter.applyFocusScale(h.root, h.coverFrame);
        h.root.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (callbacks != null) {
                    callbacks.onPlayHistory(item);
                }
            }
        });
    }
}