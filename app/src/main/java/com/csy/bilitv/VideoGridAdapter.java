package com.csy.bilitv;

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

    public VideoGridAdapter(FeedPage.ItemCallback<Models.VideoCard> callback) {
        this.callback = callback;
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
                .inflate(R.layout.item_video_card, parent, false);
        // 横向列表（首页推荐行）中 item 宽度须固定为网格列宽，match_parent 会被拉伸
        if (parent instanceof RecyclerView) {
            RecyclerView.LayoutManager lm = ((RecyclerView) parent).getLayoutManager();
            if (lm instanceof androidx.recyclerview.widget.LinearLayoutManager
                    && ((androidx.recyclerview.widget.LinearLayoutManager) lm).getOrientation()
                    == androidx.recyclerview.widget.LinearLayoutManager.HORIZONTAL) {
                android.util.DisplayMetrics dm =
                        parent.getContext().getResources().getDisplayMetrics();
                int gridPad = Math.round(dm.density * 28.8f);
                int colW = Math.round((dm.widthPixels - 2 * gridPad) / 6f);
                ViewGroup.LayoutParams lp = v.getLayoutParams();
                if (lp != null) {
                    lp.width = colW;
                    v.setLayoutParams(lp);
                }
            }
        }
        return new Holder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        final Models.VideoCard card = itemAt(position);
        Holder h = (Holder) holder;
        final View itemView = h.root;
        h.title.setText(card.title == null ? "" : card.title);

        String url = card.pic == null ? "" : card.pic.replace("http://", "https://");
        int radius = itemView.getResources().getDimensionPixelSize(R.dimen.cover_radius);
        Glide.with(itemView).load(TextUtils.isEmpty(url) ? null : url)
                .placeholder(R.drawable.ph_cover)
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
                .placeholder(R.drawable.ph_cover)
                .transform(new RoundedCorners(radius))
                .into(cover);
        applyFocusScale(itemView, itemView.findViewById(R.id.cover_frame));
    }
}