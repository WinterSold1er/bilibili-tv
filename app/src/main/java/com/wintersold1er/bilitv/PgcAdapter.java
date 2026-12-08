package com.wintersold1er.bilitv;

import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;

/**
 * PGC 分区卡片适配器（番剧/电影/纪录片/国创/电视剧）：
 * 封面同推荐卡规格 + 左上更新角标（index_show，pink 底）+ 标题覆盖。
 */
public class PgcAdapter extends FeedAdapter<Season> {

    private final FeedPage.ItemCallback<Season> callback;

    public PgcAdapter(FeedPage.ItemCallback<Season> callback) {
        this.callback = callback;
    }

    static class Holder extends RecyclerView.ViewHolder {
        final View root;
        final View coverFrame;
        final ImageView cover;
        final TextView title;
        final TextView badge;

        Holder(@NonNull View v) {
            super(v);
            root = v;
            coverFrame = v.findViewById(R.id.cover_frame);
            cover = v.findViewById(R.id.iv_cover);
            title = v.findViewById(R.id.tv_title);
            badge = v.findViewById(R.id.tv_badge);
        }
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_pgc_card, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        final Season season = itemAt(position);
        Holder h = (Holder) holder;
        final View itemView = h.root;
        h.title.setText(season.title == null ? "" : season.title);

        String indexShow = season.index_show == null ? "" : season.index_show.trim();
        if (TextUtils.isEmpty(indexShow)) {
            h.badge.setVisibility(View.GONE);
        } else {
            h.badge.setVisibility(View.VISIBLE);
            h.badge.setText(indexShow);
        }

        String url = season.cover == null ? "" : season.cover.replace("http://", "https://");
        int radius = itemView.getResources().getDimensionPixelSize(R.dimen.cover_radius);
        Glide.with(itemView).load(TextUtils.isEmpty(url) ? null : url)
                .placeholder(android.R.color.transparent)
                .transform(new RoundedCorners(radius))
                .into(h.cover);

        VideoGridAdapter.applyFocusScale(itemView, h.coverFrame);
        itemView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (callback != null) {
                    callback.onActivate(season);
                }
            }
        });
    }
}