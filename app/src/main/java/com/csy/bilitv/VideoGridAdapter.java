package com.csy.bilitv;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 视频网格卡片适配器：封面（Glide，http 图自动 https 化）+ 标题两行 + UP主/播放量。
 * 焦点态：放大 1.08 + 抬起阴影（背景描边由 bg_card selector 提供）。
 */
public class VideoGridAdapter extends RecyclerView.Adapter<VideoGridAdapter.Holder> {

    public interface Listener {
        /** 卡片被激活（OK/点击/enter）。 */
        void onCardActivated(Models.VideoCard card);

        /** 滚动到底部，触发翻页。 */
        void onReachedEnd();
    }

    private final List<Models.VideoCard> items = new ArrayList<>();
    private final Listener listener;

    public VideoGridAdapter(Listener listener) {
        this.listener = listener;
    }

    public void setItems(List<Models.VideoCard> list) {
        items.clear();
        if (list != null) {
            items.addAll(list);
        }
        notifyDataSetChanged();
    }

    public void addItems(List<Models.VideoCard> list) {
        if (list == null || list.isEmpty()) {
            return;
        }
        int start = items.size();
        items.addAll(list);
        notifyItemRangeInserted(start, list.size());
    }

    public int getCount() {
        return items.size();
    }

    static class Holder extends RecyclerView.ViewHolder {
        final View root;
        final ImageView cover;
        final TextView duration;
        final TextView title;
        final TextView meta;

        Holder(@NonNull View v) {
            super(v);
            root = v;
            cover = v.findViewById(R.id.iv_cover);
            duration = v.findViewById(R.id.tv_duration);
            title = v.findViewById(R.id.tv_title);
            meta = v.findViewById(R.id.tv_meta);
        }
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_video, parent, false);
        v.setFocusable(true);
        v.setFocusableInTouchMode(true);
        final Holder holder = new Holder(v);
        v.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int pos = holder.getBindingAdapterPosition();
                if (pos >= 0 && pos < items.size()) {
                    listener.onCardActivated(items.get(pos));
                }
            }
        });
        v.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                float scale = hasFocus ? 1.08f : 1.0f;
                v.setScaleX(scale);
                v.setScaleY(scale);
                v.setElevation(hasFocus ? dip(v, 8) : 0f);
            }
        });
        return holder;
    }

    private static float dip(View v, float dp) {
        return dp * v.getResources().getDisplayMetrics().density;
    }

    @Override
    public void onBindViewHolder(@NonNull Holder h, int position) {
        Models.VideoCard c = items.get(position);
        if (c == null) {
            return;
        }
        String pic = c.pic == null ? "" : c.pic.replaceFirst("^http://", "https://");
        Glide.with(h.cover)
                .load(pic)
                .placeholder(R.drawable.ph_cover)
                .centerCrop()
                .into(h.cover);

        h.title.setText(c.title == null ? "" : c.title);

        String ownerName = (c.owner != null && c.owner.name != null) ? c.owner.name : "未知UP主";
        long views = c.stat != null ? c.stat.view : 0;
        h.meta.setText(ownerName + " · " + formatViews(views) + "播放");

        if (c.duration > 0) {
            h.duration.setVisibility(View.VISIBLE);
            h.duration.setText(formatDuration(c.duration));
        } else {
            h.duration.setVisibility(View.GONE);
        }

        // 滚动到底触发翻页（前几项不触发，避免首屏加载即连发请求）
        if (position >= 5 && position == getItemCount() - 1) {
            listener.onReachedEnd();
        }
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static String formatDuration(long seconds) {
        long h = seconds / 3600;
        long m = (seconds % 3600) / 60;
        long s = seconds % 60;
        if (h > 0) {
            return String.format(Locale.CHINA, "%d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.CHINA, "%d:%02d", m, s);
    }

    static String formatViews(long views) {
        if (views >= 10000) {
            return String.format(Locale.CHINA, "%.1f万", views / 10000.0);
        }
        return String.valueOf(views);
    }
}