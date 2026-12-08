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

import java.util.List;

/**
 * 收藏夹内容卡片适配器：复用主界面 item_video_card（封面/标题同款样式），
 * 数据源为 Models.FavMedia（resource/list 的 medias[]）。
 * 焦点 = 白描边（bg_card_focus）+ 封面 1.05 缩放（VideoGridAdapter.applyFocusScale 同款）。
 * UP 名与时长叠加显示在标题下方（收藏夹网格需要比主页卡片更多信息）。
 */
public class FavMediaAdapter extends FeedAdapter<Models.FavMedia> {

    private final FeedPage.ItemCallback<Models.FavMedia> callback;

    public FavMediaAdapter(FeedPage.ItemCallback<Models.FavMedia> callback) {
        this.callback = callback;
    }

    static class Holder extends RecyclerView.ViewHolder {
        final View root;
        final View coverFrame;
        final ImageView cover;
        final TextView title;
        final TextView meta;

        Holder(@NonNull View v) {
            super(v);
            root = v;
            coverFrame = v.findViewById(R.id.cover_frame);
            cover = v.findViewById(R.id.iv_cover);
            title = v.findViewById(R.id.tv_title);
            meta = v.findViewById(R.id.tv_meta);
        }
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_fav_card, parent, false);
        return new Holder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        final Models.FavMedia media = itemAt(position);
        Holder h = (Holder) holder;
        final View itemView = h.root;
        h.title.setText(media.title == null ? "" : media.title);

        String up = media.upper == null || TextUtils.isEmpty(media.upper.name)
                ? "" : media.upper.name;
        String duration = formatDuration(media.duration);
        StringBuilder meta = new StringBuilder();
        if (!up.isEmpty()) {
            meta.append(up);
        }
        if (!duration.isEmpty()) {
            if (meta.length() > 0) {
                meta.append(" · ");
            }
            meta.append(duration);
        }
        h.meta.setText(meta.toString());
        h.meta.setVisibility(meta.length() == 0 ? View.GONE : View.VISIBLE);

        String url = media.cover == null ? "" : media.cover.replace("http://", "https://");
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
                    callback.onActivate(media);
                }
            }
        });
    }

    static String formatDuration(long seconds) {
        if (seconds <= 0) {
            return "";
        }
        long m = seconds / 60;
        long s = seconds % 60;
        return m + ":" + (s < 10 ? "0" : "") + s;
    }
}