package com.wintersold1er.bilitv;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

/**
 * pgcstruct-p1：PGC 分区页单列行卡适配器（官方 gl_item 346x91 复刻）。
 *
 * 官方结构（off_tab_fanju 实测 bounds）：cover 145x81 @offset(5,5)；
 * 文本列 191x81 @x+150（tv_title 165 宽 1-2 行 + tv_subtitle 165x18，间距 10px）。
 * 与首页行卡（HomeRowAdapter）差异：副标 = season.subTitle（tagline），
 * 无时长角标（官方 PGC 行卡 dump 无 iv_marker 节点）。
 *
 * 焦点态（官方 PGC 页 focus=选中语义）：封面 1.05 + lv_play 显示（沿用行卡约定），
 * 并经 {@link OnRowFocusListener} 回调右侧详情区更新（官方详情跟随选中项）。
 */
public class PgcRowAdapter extends FeedAdapter<Season> {

    /** 行卡获得焦点时回调（position + 数据项），驱动右侧详情区更新。 */
    public interface OnRowFocusListener {
        void onRowFocused(int position, Season season);
    }

    private final FeedPage.ItemCallback<Season> callback;
    private OnRowFocusListener focusListener;

    public PgcRowAdapter(FeedPage.ItemCallback<Season> callback) {
        this.callback = callback;
    }

    public void setOnRowFocusListener(OnRowFocusListener listener) {
        this.focusListener = listener;
    }

    /** 翻页追加（notifyItemRangeInserted，保持现有焦点/滚动位置）。 */
    public void addItems(java.util.List<Season> list) {
        int start = items.size();
        if (list != null) {
            items.addAll(list);
        }
        notifyItemRangeInserted(start, list == null ? 0 : list.size());
    }

    static class Holder extends RecyclerView.ViewHolder {
        final View root;
        final ImageView cover;
        final ImageView playIcon;
        final TextView title;
        final TextView subtitle;

        Holder(@NonNull View v) {
            super(v);
            root = v;
            cover = v.findViewById(R.id.iv_cover);
            playIcon = v.findViewById(R.id.lv_play);
            title = v.findViewById(R.id.tv_title);
            subtitle = v.findViewById(R.id.tv_subtitle);
        }
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_pgc_row, parent, false);
        RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(
                parent.getResources().getDimensionPixelSize(R.dimen.row_card_w),
                parent.getResources().getDimensionPixelSize(R.dimen.row_card_h));
        v.setLayoutParams(lp);
        return new Holder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        Holder h = (Holder) holder;
        final Season season = itemAt(position);
        h.title.setText(season.title);
        h.subtitle.setText(season.subTitle == null ? "" : season.subTitle);

        // P3-2（fix-home-login-region）：统一封面加载入口——URL 归一化（//→https:、
        // http→https、空→null）+ 缺封面回退首话封面 + 失败 1.2s 自动重试一次，
        // 瞬态网络/CDN 抖动不再永久留占位灰底（占位底=容器自身 ph_cover_bg）。
        String url = PgcAdapter.normalizeCoverUrl(season.cover);
        if (url == null && season.first_ep != null) {
            url = PgcAdapter.normalizeCoverUrl(season.first_ep.cover);
        }
        int radius = h.itemView.getResources().getDimensionPixelSize(R.dimen.cover_radius);
        PgcAdapter.loadCover(h.itemView, h.cover, url, radius);

        // 焦点态：封面瞬时 1.05（官方无 animator）+ lv_play 显示 + 详情区联动
        h.root.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                float scale = hasFocus ? 1.05f : 1.0f;
                h.cover.setScaleX(scale);
                h.cover.setScaleY(scale);
                h.playIcon.setVisibility(hasFocus ? View.VISIBLE : View.GONE);
                if (hasFocus && focusListener != null) {
                    int pos = h.getAdapterPosition();
                    if (pos >= 0 && pos < items.size()) {
                        focusListener.onRowFocused(pos, items.get(pos));
                    }
                }
            }
        });
        h.root.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (callback != null) {
                    callback.onActivate(season);
                }
            }
        });
    }
}