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

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;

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
    // G5-04：推荐卡尺寸（设计 px；FollowPage.setupGrid 按 4 列/内容区宽计算，
    // 内容区不足时缩卡不减列；<=0 表示未设置，沿用布局默认 209x227）
    private int recCardW = 0;
    private int recCardH = 0;
    private int recCoverH = 0;

    public void setRecCardSize(int cardW, int cardH, int coverH) {
        recCardW = cardW;
        recCardH = cardH;
        recCoverH = coverH;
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
                holder.itemView.setOnClickListener(clickListener(myWatchListener));
                break;
            case TYPE_LOGIN:
                holder.itemView.setOnClickListener(clickListener(loginListener));
                break;
            case TYPE_SECTION:
                break; // 静态标题
            default: {
                RecHolder h = (RecHolder) holder;
                h.applyCardSize(recCardW, recCardH, recCoverH);
                int recIndex = position - (sectionIndex + 1);
                if (recIndex >= 0 && recIndex < recs.size()) {
                    h.bind(recs.get(recIndex), recListener);
                }
                break;
            }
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
        final ImageView cover;
        final TextView marker;
        final TextView title;
        final TextView subtitle;
        final TextView info;

        RecHolder(@NonNull View v) {
            super(v);
            cover = v.findViewById(R.id.iv_cover);
            marker = v.findViewById(R.id.iv_marker);
            title = v.findViewById(R.id.tv_title);
            subtitle = v.findViewById(R.id.tv_subtitle);
            info = v.findViewById(R.id.tv_info);
        }

        /** G5-04：按计算尺寸缩卡（4 列固定；w<=0 沿用布局默认）。 */
        void applyCardSize(int w, int h, int coverH) {
            if (w <= 0 || h <= 0) {
                return;
            }
            ViewGroup.LayoutParams lp = itemView.getLayoutParams();
            if (lp.width != w || lp.height != h) {
                lp.width = w;
                lp.height = h;
                itemView.setLayoutParams(lp);
            }
            if (cover != null && coverH > 0 && cover.getLayoutParams() != null
                    && cover.getLayoutParams().height != coverH) {
                cover.getLayoutParams().height = coverH;
                cover.requestLayout();
            }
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
            String url = season.cover == null ? "" : season.cover.replace("http://", "https://");
            int radius = itemView.getResources().getDimensionPixelSize(R.dimen.cover_radius);
            Glide.with(itemView).load(TextUtils.isEmpty(url) ? null : url)
                    .placeholder(android.R.color.transparent)
                    .transform(new RoundedCorners(radius))
                    .into(cover);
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