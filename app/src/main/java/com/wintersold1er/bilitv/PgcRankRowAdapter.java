package com.wintersold1er.bilitv;

import android.content.Context;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;

import java.util.ArrayList;
import java.util.List;

/**
 * GM-027：影视页「热门排行榜」横向排行卡行适配器。
 *
 * <p>数据源 {@link BiliClient#fetchPgcRankList}（/pgc/season/rank/list，gaps4-p1 G-12
 * 实测 data.list[] 含 season_id/rank，rank 为 1 起榜单位序）→
 * {@link Models.PgcRankData.RankItem}。</p>
 *
 * <p>卡布局复用 {@code item_rank_card.xml}（GM-027 lead 指令——首页「会员影视榜」
 * 排行卡复刻：序号区 92x111 + 封面 125x111 + 角标 37x21）。官方影视页排行卡
 * 0x7f0c02c2 为横版封面 217x122.67 + 内容条 80px 结构，与该布局不同；按 lead 指令
 * 复用并在 {@link #onCreateViewHolder} 覆写 LayoutParams 为官方卡行尺寸：
 * 卡宽 227.2px（0x7f070327 → 151.33dp）、卡间距 10px（dump 实测
 * rv_membership_top_chart 卡组 pitch 237 = 227 + 10 → 6.67dp）。不改共享布局文件。</p>
 *
 * <p>序号配色沿用首页排行卡约定：前三名 pink，其余 white。封面 https 归一
 * （{@link PgcAdapter#normalizeCoverUrl}，与 PgcAdapter/首页卡同口径）后 Glide。
 * 焦点视觉与 {@link VideoGridAdapter} 一致（applyFocusScale）。点击回调 →
 * {@link PopularRankSectionView} 解 season 详情（fetchPgcSeasonDetail）后 playPgc。</p>
 */
public class PgcRankRowAdapter extends RecyclerView.Adapter<PgcRankRowAdapter.Holder> {

    /** 卡点击回调（RankItem → section 解首集后播放）。 */
    public interface OnRankClick {
        void onRankClick(Models.PgcRankData.RankItem item);
    }

    private final List<Models.PgcRankData.RankItem> items = new ArrayList<>();
    @Nullable
    private final OnRankClick callback;

    public PgcRankRowAdapter(@Nullable OnRankClick callback) {
        this.callback = callback;
    }

    /** 整体替换（与 FeedAdapter.setItems 同约定；null 视为空列表）。 */
    public void setItems(@Nullable List<Models.PgcRankData.RankItem> list) {
        items.clear();
        if (list != null) {
            items.addAll(list);
        }
        notifyDataSetChanged();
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
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_rank_card, parent, false);
        // GM-027 官方卡行尺寸覆写（不改 item_rank_card.xml 共享布局）：
        // 卡宽 227.2px（官方 0x7f070327）；间距 10px（dump 实测卡 pitch 237-227）。
        // dp 口径：官方 px ÷1.5（设计画布 1024@240dpi），ScaledLayout 运行时 ×1.25。
        RecyclerView.LayoutParams lp = (RecyclerView.LayoutParams) v.getLayoutParams();
        lp.width = dp(parent.getContext(), 151.33f);
        // XML 原 marginEnd=rank_gap(16px) → 官方间距 10px 覆写（setMarginEnd：
        // LTR 下即右缘间距；与 PlayerActivity/MainActivity 既有 setMarginStart 同口径）。
        lp.setMarginEnd(dp(parent.getContext(), 6.67f));
        v.setLayoutParams(lp);
        return new Holder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        final Models.PgcRankData.RankItem item = items.get(position);
        final View itemView = holder.root;

        // 序号：服务端 rank（1 起榜单位序，Models.PgcRankData.RankItem）；
        // 缺失（<=0）兜底 position+1（与首页 RankAdapter 同兜底口径）。
        int rank = item != null && item.rank > 0 ? item.rank : position + 1;
        holder.rankNum.setText(String.valueOf(rank));
        int numColor = rank <= 3
                ? ContextCompat.getColor(itemView.getContext(), R.color.pink)
                : ContextCompat.getColor(itemView.getContext(), R.color.white);
        holder.rankNum.setTextColor(numColor);

        // 封面：https 归一（PgcAdapter.normalizeCoverUrl，http→https / //→https:）后 Glide。
        String url = item == null ? null : PgcAdapter.normalizeCoverUrl(item.cover);
        int radius = itemView.getResources().getDimensionPixelSize(R.dimen.cover_radius);
        Glide.with(itemView).load(TextUtils.isEmpty(url) ? null : url)
                .placeholder(android.R.color.transparent)
                .transform(new RoundedCorners(radius))
                .into(holder.cover);

        VideoGridAdapter.applyFocusScale(itemView, holder.coverFrame);
        itemView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (callback != null && item != null) {
                    callback.onRankClick(item);
                }
            }
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    private static int dp(Context context, float value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, context.getResources().getDisplayMetrics()));
    }
}
