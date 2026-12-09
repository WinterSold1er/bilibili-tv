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
 * fix-live-follow-hist L-5：直播广场直播卡适配器（item_live_card.xml）。
 *
 * <p>与 {@link LiveAdapter}（首页/通用直播卡，不在本批写范围）的差异 = 官方
 * LiveSquare 卡片角标打磨：封面左上「LIVE」角标（pink 底，live_status=1 时显示）
 * + 右上分区角标（parent_name，接口返回时显示）；底部渐变遮罩 + 标题叠层 +
 * 主播名/人气值 + 焦点白描边（bg_card_focus）沿用官方卡片视觉。
 * 其余绑定（Glide 圆角封面、http→https、focus scale、CENTER 激活）与
 * LiveAdapter 同契约。</p>
 */
public class LiveSquareAdapter extends FeedAdapter<LiveRoom> {

    private final FeedPage.ItemCallback<LiveRoom> callback;

    public LiveSquareAdapter(FeedPage.ItemCallback<LiveRoom> callback) {
        this.callback = callback;
    }

    static class Holder extends RecyclerView.ViewHolder {
        final View root;
        final View coverFrame;
        final ImageView cover;
        final TextView title;
        final TextView uname;
        final TextView online;
        final TextView liveBadge;
        final TextView areaBadge;

        Holder(@NonNull View v) {
            super(v);
            root = v;
            coverFrame = v.findViewById(R.id.cover_frame);
            cover = v.findViewById(R.id.iv_cover);
            title = v.findViewById(R.id.tv_title);
            uname = v.findViewById(R.id.tv_uname);
            online = v.findViewById(R.id.tv_online);
            liveBadge = v.findViewById(R.id.tv_live_badge);
            areaBadge = v.findViewById(R.id.tv_area_badge);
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

        // L-5：LIVE 角标——live_status 缺失视为直播中（与 LiveAdapter 在线判定同口径）。
        boolean live = room.live_status == null || room.live_status == 1;
        if (live) {
            // P2-3：人气 pill（封面左下）——官方 0x7f0c01e4 tvLeftBottomLabelText
            // 纯人气数（如 2.3w）无「在线」前缀；#eeeeee = 我方 white_text。
            h.online.setText(LiveAdapter.fmtOnline(room.online));
            h.online.setTextColor(androidx.core.content.ContextCompat.getColor(
                    itemView.getContext(), R.color.white_text));
        } else {
            h.online.setText(R.string.live_offline);
            h.online.setTextColor(androidx.core.content.ContextCompat.getColor(
                    itemView.getContext(), R.color.grey_50));
        }
        h.liveBadge.setVisibility(live ? View.VISIBLE : View.GONE);

        // L-5：分区角标——parent_name 优先（一级分区），缺失退二级分区名。
        String area = !TextUtils.isEmpty(room.parent_name) ? room.parent_name
                : (!TextUtils.isEmpty(room.area_v2_name) ? room.area_v2_name
                : room.area_name);
        if (!TextUtils.isEmpty(area)) {
            h.areaBadge.setText(area);
            h.areaBadge.setVisibility(View.VISIBLE);
        } else {
            h.areaBadge.setVisibility(View.GONE);
        }

        String url = room.cover == null ? "" : room.cover.replace("http://", "https://");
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
                    callback.onActivate(room);
                }
            }
        });
    }
}