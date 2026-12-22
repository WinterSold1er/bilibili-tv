package com.wintersold1er.bilitv;

import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;


import java.util.ArrayList;
import java.util.List;

/**
 * pgcstruct-p1：在追页右侧内容网格适配器。
 *
 * <p>view type（官方 off_tab_zz 实测结构）：</p>
 * <ul>
 *   <li>TYPE_MYWATCH：「我的常看」入口卡 209x209 @(119,121) → HistoryActivity。</li>
 *   <li>TYPE_LOGIN：登录引导卡 209x209 @(377,121)（仅未登录）→ LoginActivity。</li>
 *   <li>TYPE_SECTION：分区标题 1017x29「你可能想添加的更新提醒」@(123,368)，
 *       spanSize=列数（{@link FollowSpanSizeLookup}）。</li>
 *   <li>TYPE_REC：更新推荐卡 209x227（cover 209x122 + card_bg 199x105：
 *       title 181x22 / subtitle 181x16 / info 18px），数据源 = 番剧索引接口
 *       （官方更新提醒推荐无公开拉取 API，用现有 season index 接口等价映射）。</li>
 * </ul>
 *
 * <p>以上为官方 1184 画布取证几何；replica 1024 画布（内容区宽 926）下由
 * {@link FollowPage.GridMetrics} 等比缩放后经 {@link #setGridMetrics} 下发：
 * 入口卡 184x184、推荐卡 184x200（cover 184x107 + card_bg 176x93）、内缩 4、
 * 列距 43、行距/标题间距同步缩放，保持官方比例且不溢出/裁剪。</p>
 */
public class FollowAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    public static final int TYPE_MYWATCH = 0;
    public static final int TYPE_LOGIN = 1;
    public static final int TYPE_SECTION = 2;
    public static final int TYPE_REC = 3;

    /** 推荐卡激活（播放）回调。 */
    public interface OnRecActivateListener {
        void onRecActivate(Season season);
    }

    private final OnRecActivateListener recListener;
    private final Runnable myWatchListener;
    private final Runnable loginListener;
    private final List<Season> recs = new ArrayList<>();
    private boolean showLogin = false;
    private int sectionIndex = -1;
    // 网格几何（FollowPage.setupGrid 按官方 4 列/pitch 258 与 1024 画布可用宽等比计算；
    // null 表示未设置，沿用各 item 布局的官方基线尺寸）
    private FollowPage.GridMetrics gridMetrics;

    public void setGridMetrics(FollowPage.GridMetrics metrics) {
        gridMetrics = metrics;
    }

    public FollowAdapter(OnRecActivateListener recListener,
                         Runnable myWatchListener,
                         Runnable loginListener) {
        this.recListener = recListener;
        this.myWatchListener = myWatchListener;
        this.loginListener = loginListener;
    }

    /**
     * 重建条目：[我的常看] [+登录卡(未登录)] [分区标题] [推荐卡...]。
     * 官方顺序实测：入口行(y121) → 标题(y368) → 推荐(y408)。
     */
    public void setRecs(List<Season> list, boolean loginVisible) {
        recs.clear();
        if (list != null) {
            recs.addAll(list);
        }
        showLogin = loginVisible;
        sectionIndex = showLogin ? 2 : 1;
        notifyDataSetChanged();
    }

    @Override
    public int getItemCount() {
        return 1 + (showLogin ? 1 : 0) + 1 + recs.size();
    }

    @Override
    public int getItemViewType(int position) {
        if (position == 0) {
            return TYPE_MYWATCH;
        }
        if (showLogin && position == 1) {
            return TYPE_LOGIN;
        }
        if (position == sectionIndex) {
            return TYPE_SECTION;
        }
        return TYPE_REC;
    }

    /** 分区标题横跨整行（官方 1017 宽 → replica 列数满 span）。
     *  非静态内部类：需访问适配器 getItemViewType/showLogin 状态。 */
    public class FollowSpanSizeLookup extends GridLayoutManager.SpanSizeLookup {
        private final int spanCount;

        public FollowSpanSizeLookup(int spanCount) {
            this.spanCount = spanCount;
        }

        @Override
        public int getSpanSize(int position) {
            return getItemViewType(position) == TYPE_SECTION ? spanCount : 1;
        }
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        switch (viewType) {
            case TYPE_MYWATCH:
                return new StaticHolder(inflater.inflate(R.layout.item_follow_mywatch, parent, false));
            case TYPE_LOGIN:
                return new StaticHolder(inflater.inflate(R.layout.item_follow_login, parent, false));
            case TYPE_SECTION:
                return new StaticHolder(inflater.inflate(R.layout.item_follow_section, parent, false));
            default:
                return new RecHolder(inflater.inflate(R.layout.item_follow_rec, parent, false));
        }
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        switch (getItemViewType(position)) {
            case TYPE_MYWATCH:
                applyEntryMetrics(holder.itemView);
                holder.itemView.setOnClickListener(clickListener(myWatchListener));
                break;
            case TYPE_LOGIN:
                applyEntryMetrics(holder.itemView);
                holder.itemView.setOnClickListener(clickListener(loginListener));
                break;
            case TYPE_SECTION:
                applySectionMetrics(holder.itemView);
                break; // 静态标题
            default: {
                RecHolder h = (RecHolder) holder;
                h.applyCardMetrics(gridMetrics);
                int recIndex = position - (sectionIndex + 1);
                if (recIndex >= 0 && recIndex < recs.size()) {
                    h.bind(recs.get(recIndex), recListener);
                }
                break;
            }
        }
    }

    /** 入口卡（我的常看/登录卡）：官方 209x209，按网格几何等比缩放为 cardW 方形 + 内缩 inset。 */
    private void applyEntryMetrics(View itemView) {
        FollowPage.GridMetrics m = gridMetrics;
        if (m == null || itemView == null) {
            return;
        }
        setExactSize(itemView, m.entrySize, m.entrySize);
        View bg = itemView.findViewById(R.id.view_bg);
        if (bg != null) {
            setAllMargins(bg, m.inset);
        }
    }

    /** 分区标题：官方 1017 宽 @(123,368)（相对网格起始内缩 4），行距/宽度随网格等比缩放。 */
    private void applySectionMetrics(View itemView) {
        FollowPage.GridMetrics m = gridMetrics;
        if (m == null || itemView == null) {
            return;
        }
        ViewGroup.LayoutParams lp = itemView.getLayoutParams();
        if (lp instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
            if (mlp.topMargin != m.sectionGap
                    || mlp.getMarginStart() != m.sectionInsetStart
                    || mlp.getMarginEnd() != m.sectionMarginEnd) {
                mlp.topMargin = m.sectionGap;
                mlp.setMarginStart(m.sectionInsetStart);
                mlp.setMarginEnd(m.sectionMarginEnd);
                itemView.setLayoutParams(mlp);
            }
        }
    }

    private static void setExactSize(View v, int w, int h) {
        if (v == null) {
            return;
        }
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp != null && (lp.width != w || lp.height != h)) {
            lp.width = w;
            lp.height = h;
            v.setLayoutParams(lp);
        }
    }

    private static void setExactHeight(View v, int h) {
        if (v == null) {
            return;
        }
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp != null && lp.height != h) {
            lp.height = h;
            v.setLayoutParams(lp);
        }
    }

    private static void setAllMargins(View v, int margin) {
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (!(lp instanceof ViewGroup.MarginLayoutParams)) {
            return;
        }
        ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
        if (mlp.leftMargin != margin || mlp.topMargin != margin
                || mlp.rightMargin != margin || mlp.bottomMargin != margin) {
            mlp.setMargins(margin, margin, margin, margin);
            v.setLayoutParams(mlp);
        }
    }

    private static void setStartEndMargins(View v, int start, int end) {
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (!(lp instanceof ViewGroup.MarginLayoutParams)) {
            return;
        }
        ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
        if (mlp.getMarginStart() != start || mlp.getMarginEnd() != end) {
            mlp.setMarginStart(start);
            mlp.setMarginEnd(end);
            v.setLayoutParams(mlp);
        }
    }

    private static void setTopMargin(View v, int top) {
        if (v == null) {
            return;
        }
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (!(lp instanceof ViewGroup.MarginLayoutParams)) {
            return;
        }
        ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
        if (mlp.topMargin != top) {
            mlp.topMargin = top;
            v.setLayoutParams(mlp);
        }
    }

    private static void setTopEndMargins(View v, int top, int end) {
        if (v == null) {
            return;
        }
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (!(lp instanceof ViewGroup.MarginLayoutParams)) {
            return;
        }
        ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
        if (mlp.topMargin != top || mlp.getMarginEnd() != end) {
            mlp.topMargin = top;
            mlp.setMarginEnd(end);
            v.setLayoutParams(mlp);
        }
    }

    private View.OnClickListener clickListener(final Runnable action) {
        return new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (action != null) {
                    action.run();
                }
            }
        };
    }

    static class StaticHolder extends RecyclerView.ViewHolder {
        StaticHolder(@NonNull View v) {
            super(v);
        }
    }

    static class RecHolder extends RecyclerView.ViewHolder {
        final View cardBg;
        final ImageView cover;
        final TextView marker;
        final TextView title;
        final TextView subtitle;
        final TextView info;

        RecHolder(@NonNull View v) {
            super(v);
            cardBg = v.findViewById(R.id.card_bg);
            cover = v.findViewById(R.id.iv_cover);
            marker = v.findViewById(R.id.iv_marker);
            title = v.findViewById(R.id.tv_title);
            subtitle = v.findViewById(R.id.tv_subtitle);
            info = v.findViewById(R.id.tv_info);
        }

        /** 按网格几何等比缩放推荐卡与内部结构（官方 209x227 / cover 122 / bg 105 / inset 5）。 */
        void applyCardMetrics(FollowPage.GridMetrics m) {
            if (m == null) {
                return;
            }
            setExactSize(itemView, m.cardW, m.cardH);
            setTopMargin(itemView, m.recRowGap);
            setExactHeight(cover, m.coverH);
            if (cardBg != null) {
                setExactHeight(cardBg, m.bgH);
                setStartEndMargins(cardBg, m.inset, m.inset);
                int bottom = cardBg.getPaddingBottom();
                cardBg.setPaddingRelative(m.inset, m.inset, m.inset, bottom);
            }
            setTopEndMargins(marker, m.inset, m.inset);
            setTopMargin(subtitle, m.inset);
            setTopMargin(info, m.inset);
        }

        void bind(final Season season, OnRecActivateListener listener) {
            title.setText(season.title);
            subtitle.setText(season.subTitle == null ? "" : season.subTitle);
            // info：官方「全26集/上映日期」系；replica = index_show，缺失时回退完结状态
            String indexShow = season.index_show == null ? "" : season.index_show.trim();
            if (!indexShow.isEmpty()) {
                info.setVisibility(View.VISIBLE);
                info.setText(indexShow);
            } else if (season.is_finish == 1) {
                info.setVisibility(View.VISIBLE);
                info.setText(R.string.pgc_detail_status_finish);
            } else {
                info.setVisibility(View.GONE);
            }
            String badge = season.badgeLabel();
            if (!TextUtils.isEmpty(badge)) {
                marker.setVisibility(View.VISIBLE);
                marker.setText(badge);
            } else {
                marker.setVisibility(View.GONE);
            }
            // 封面统一入口（P3-2 同口径）：normalizeCoverUrl 归一 + loadCover（透明
            // 占位露容器 ph_cover_bg 底 + 圆角 + 失败 1.2s 重试）。
            int radius = itemView.getResources().getDimensionPixelSize(R.dimen.cover_radius);
            PgcAdapter.loadCover(itemView, cover,
                    PgcAdapter.normalizeCoverUrl(season.cover), radius);
            itemView.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (listener != null) {
                        listener.onRecActivate(season);
                    }
                }
            });
        }
    }
}
