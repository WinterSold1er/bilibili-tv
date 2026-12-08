package com.wintersold1er.bilitv;

import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 观看历史卡片适配器：item_history_card（封面/标题同款 + UP·时间 + 观看进度条）。
 * progress>0 且 is_finish==0 → 底部粉色进度条（续播点，API.md §3.2）。
 * 焦点样式与主页一致：白描边 bg_card_focus + 封面 1.05 缩放。
 */
public class HistoryAdapter extends FeedAdapter<Models.HistoryItem> {

    private static final SimpleDateFormat TIME_FMT =
            new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA);

    private final FeedPage.ItemCallback<Models.HistoryItem> callback;

    public HistoryAdapter(FeedPage.ItemCallback<Models.HistoryItem> callback) {
        this.callback = callback;
    }

    static class Holder extends RecyclerView.ViewHolder {
        final View root;
        final View coverFrame;
        final ImageView cover;
        final TextView title;
        final TextView meta;
        final ProgressBar progress;

        Holder(@NonNull View v) {
            super(v);
            root = v;
            coverFrame = v.findViewById(R.id.cover_frame);
            cover = v.findViewById(R.id.iv_cover);
            title = v.findViewById(R.id.tv_title);
            meta = v.findViewById(R.id.tv_meta);
            progress = v.findViewById(R.id.tv_progress);
        }
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_history_card, parent, false);
        return new Holder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        final Models.HistoryItem item = itemAt(position);
        Holder h = (Holder) holder;
        final View itemView = h.root;
        h.title.setText(item.title == null ? "" : item.title);

        // 元信息行：UP · 最近观看时间
        StringBuilder meta = new StringBuilder();
        if (!TextUtils.isEmpty(item.author_name)) {
            meta.append(item.author_name);
        }
        if (item.view_at > 0) {
            if (meta.length() > 0) {
                meta.append(" · ");
            }
            meta.append(TIME_FMT.format(new Date(item.view_at * 1000L)));
        }
        if (item.progress > 0 && item.is_finish == 0 && item.duration > 0) {
            if (meta.length() > 0) {
                meta.append(" · ");
            }
            meta.append(itemView.getContext().getString(R.string.history_watched_fmt,
                    FavMediaAdapter.formatDuration(item.progress)));
        }
        h.meta.setText(meta.toString());
        h.meta.setVisibility(meta.length() == 0 ? View.GONE : View.VISIBLE);

        // 续播进度条：progress/duration，看完或无进度隐藏
        boolean showProgress = item.progress > 0 && item.is_finish == 0
                && item.duration > 0;
        h.progress.setVisibility(showProgress ? View.VISIBLE : View.GONE);
        if (showProgress) {
            h.progress.setMax((int) Math.min(item.duration, Integer.MAX_VALUE));
            h.progress.setProgress((int) Math.min(item.progress, Integer.MAX_VALUE));
        }

        // 封面：顶层 cover 为空时用 covers[] 兜底（API.md §3.2）
        String url = item.cover;
        if (TextUtils.isEmpty(url) && item.covers != null && !item.covers.isEmpty()) {
            url = item.covers.get(0);
        }
        url = url == null ? "" : url.replace("http://", "https://");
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
                    callback.onActivate(item);
                }
            }
        });
    }
}