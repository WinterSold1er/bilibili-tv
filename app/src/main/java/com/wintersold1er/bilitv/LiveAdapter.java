package com.wintersold1er.bilitv;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.Locale;

/**
 * 直播房间卡适配器：封面 + 标题覆盖 + UP主/在线人数。
 * 在线人数格式化：≥1万 显示 "x.x万"。
 */
public class LiveAdapter extends FeedAdapter<LiveRoom> {

    private final FeedPage.ItemCallback<LiveRoom> callback;

    public LiveAdapter(FeedPage.ItemCallback<LiveRoom> callback) {
        this.callback = callback;
    }

    static class Holder extends RecyclerView.ViewHolder {
        final View root;
        final View coverFrame;
        final ImageView cover;
        final TextView title;
        final TextView uname;
        final TextView online;

        Holder(@NonNull View v) {
            super(v);
            root = v;
            coverFrame = v.findViewById(R.id.cover_frame);
            cover = v.findViewById(R.id.iv_cover);
            title = v.findViewById(R.id.tv_title);
            uname = v.findViewById(R.id.tv_uname);
            online = v.findViewById(R.id.tv_online);
        }
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_live_card, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        final LiveRoom room = itemAt(position);
        Holder h = (Holder) holder;
        final View itemView = h.root;
        h.title.setText(room.title == null ? "" : room.title);
        h.uname.setText(room.uname == null ? "" : room.uname);

        boolean live = room.live_status == null || room.live_status == 1;
        if (live) {
            h.online.setText(itemView.getResources()
                    .getString(R.string.live_online_fmt, fmtOnline(room.online)));
            h.online.setTextColor(androidx.core.content.ContextCompat.getColor(
                    itemView.getContext(), R.color.pink));
        } else {
            h.online.setText(R.string.live_offline);
            h.online.setTextColor(androidx.core.content.ContextCompat.getColor(
                    itemView.getContext(), R.color.grey_50));
        }

        // 封面统一入口（与 PgcAdapter P3-2 同口径）：归一 + 透明 placeholder +
        // 圆角 + 失败 1.2s 重试一次，行为与旧内联实现一致（视觉不变）。
        String url = PgcAdapter.normalizeCoverUrl(room.cover);
        int radius = itemView.getResources().getDimensionPixelSize(R.dimen.cover_radius);
        PgcAdapter.loadCover(itemView, h.cover, url, radius);

        VideoGridAdapter.applyFocusScale(itemView, h.coverFrame);
        itemView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (callback != null) {
                    callback.onActivate(room);
                }
            }
        });
    }

    static String fmtOnline(long online) {
        if (online >= 10000) {
            return String.format(Locale.CHINA, "%.1f万", online / 10000.0);
        }
        return String.valueOf(online);
    }
}
