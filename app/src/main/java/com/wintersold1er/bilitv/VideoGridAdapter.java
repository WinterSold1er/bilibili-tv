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
 * 视频卡片适配器（iBiliTV 推荐卡 0x7f0c02e4 复刻）：
 * 封面 fitXY + 底部渐变 + 标题覆盖；焦点 = 白描边（bg_card_focus）
 * + 封面瞬时放大 1.05（无动画，VideoVH$b 复刻）。
 */
public class VideoGridAdapter extends FeedAdapter<Models.VideoCard> {

    private final FeedPage.ItemCallback<Models.VideoCard> callback;

    /** G-11：搜索结果卡样式（216px 满宽/cover 126px/右缘贴边）；false = 首页卡（181px）。 */
    private final boolean searchStyle;

    public VideoGridAdapter(FeedPage.ItemCallback<Models.VideoCard> callback) {
        this(callback, false);
    }

    public VideoGridAdapter(FeedPage.ItemCallback<Models.VideoCard> callback, boolean searchStyle) {
        this.callback = callback;
        this.searchStyle = searchStyle;
    }

    static class Holder extends RecyclerView.ViewHolder {
        final View root;
        final View coverFrame;
        final ImageView cover;
        final TextView title;

        Holder(@NonNull View v) {
            super(v);
            root = v;
            coverFrame = v.findViewById(R.id.cover_frame);
            cover = v.findViewById(R.id.iv_cover);
            title = v.findViewById(R.id.tv_title);
        }
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(searchStyle ? R.layout.item_search_result_card : R.layout.item_video_card,
                        parent, false);
        // item 宽度由布局决定：首页卡 181px（item_video_card video_card_w，6 列 pitch 190
        // 由 FeedPage 网格 padding 保证）；G-11 搜索卡 216px（item_search_result_card
        // search_card_w，GridLayoutManager 2 列满宽 432px → 右缘贴边/右边距 0）。
        return new Holder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        final Models.VideoCard card = itemAt(position);
        Holder h = (Holder) holder;
        final View itemView = h.root;
        h.title.setText(card.title == null ? "" : card.title);

        // 封面归一：协议相对 URL（//i0.hdslb.com/...）补 https:；http:// 升 https://
        // （app 禁 cleartext；不归一则 Glide 当本地文件路径 ENOENT）。
        String url = card.pic == null ? "" : card.pic;
        if (url.startsWith("//")) {
            url = "https:" + url;
        } else {
            url = url.replace("http://", "https://");
        }
        int radius = itemView.getResources().getDimensionPixelSize(R.dimen.cover_radius);
        Glide.with(itemView).load(TextUtils.isEmpty(url) ? null : url)
                .placeholder(android.R.color.transparent)
                .transform(new RoundedCorners(radius))
                .into(h.cover);

        applyFocusScale(itemView, h.coverFrame);
        itemView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (callback != null) {
                    callback.onActivate(card);
                }
            }
        });
    }

    /** iBiliTV VideoVH$b：获得焦点封面瞬时 1.05、失去焦点瞬时 1.0，无 animator。 */
    static void applyFocusScale(View itemView, final View cover) {
        itemView.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                float scale = hasFocus ? 1.05f : 1.0f;
                cover.setScaleX(scale);
                cover.setScaleY(scale);
            }
        });
    }

    /** 供首页马赛克等手动布局复用：绑定单张卡数据。 */
    public static void bindCover(View itemView, ImageView cover, String pic,
                                 TextView title, String titleText, String picUrl) {
        title.setText(titleText == null ? "" : titleText);
        String url = picUrl == null ? "" : picUrl.replace("http://", "https://");
        int radius = itemView.getResources().getDimensionPixelSize(R.dimen.cover_radius);
        Glide.with(itemView).load(TextUtils.isEmpty(url) ? null : url)
                .placeholder(android.R.color.transparent)
                .transform(new RoundedCorners(radius))
                .into(cover);
        applyFocusScale(itemView, itemView.findViewById(R.id.cover_frame));
    }
}