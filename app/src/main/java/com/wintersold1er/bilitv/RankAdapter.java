package com.wintersold1er.bilitv;

import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;

/**
 * 首页「会员影视榜」排行卡适配器（iBiliTV main_left6 sub_content 复刻）：
 * 序号区 92x111 + 竖版封面 125x111 + 右上角标 37x21，卡 pitch 238px（item 宽 222 + marginEnd 16）。
 * 数据源为 popular 热门接口（rank = position + 1）；前三名序号粉色（官方序号图素材的本地简化）。
 * 焦点视觉与 {@link VideoGridAdapter} 一致：白描边 + 封面 1.05 瞬时放大。
 */
public class RankAdapter extends FeedAdapter<Models.VideoCard> {

    private final FeedPage.ItemCallback<Models.VideoCard> callback;

    public RankAdapter(FeedPage.ItemCallback<Models.VideoCard> callback) {
        this.callback = callback;
    }

    static class Holder extends RecyclerView.ViewHolder {
        final View root;
        final TextView rankNum;
        final View coverFrame;
        final ImageView cover;

        Holder(@NonNull View v) {
            super(v);
            root = v;
            rankNum = v.findViewById(R.id.tv_rank_num);
            coverFrame = v.findViewById(R.id.cv_card_container);
            cover = v.findViewById(R.id.iv_rank_card_cover);
        }
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_rank_card, parent, false);
        return new Holder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        final Models.VideoCard card = itemAt(position);
        Holder h = (Holder) holder;
        final View itemView = h.root;

        int rank = position + 1;
        h.rankNum.setText(String.valueOf(rank));
        int numColor = rank <= 3
                ? ContextCompat.getColor(itemView.getContext(), R.color.pink)
                : ContextCompat.getColor(itemView.getContext(), R.color.white);
        h.rankNum.setTextColor(numColor);

        String url = (card == null || card.pic == null) ? "" : card.pic.replace("http://", "https://");
        int radius = itemView.getResources().getDimensionPixelSize(R.dimen.cover_radius);
        Glide.with(itemView).load(TextUtils.isEmpty(url) ? null : url)
                .placeholder(android.R.color.transparent)
                .transform(new RoundedCorners(radius))
                .into(h.cover);

        VideoGridAdapter.applyFocusScale(itemView, h.coverFrame);
        itemView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (callback != null && card != null) {
                    callback.onActivate(card);
                }
            }
        });
    }
}