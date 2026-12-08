package com.wintersold1er.bilitv;

import android.content.Context;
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
import java.util.Locale;

/**
 * fix-home P0：官方单列行卡（gl_item 346x91）。
 *
 * <p>布局规格（off_h3/off_03_home_back 实测）：封面 145x81 @offset(5,5) + 右上
 * iv_marker 54x21；文本列 191x81 @x=193（tv_title 165 宽 maxLines=2 行高 22.5 +
 * tv_source 165x18 @title底+4）。行距 5（pitch 96）。焦点态：白描边
 * （bg_card_focus selector）+ 封面瞬时 1.05（官方 VideoVH$b 无动画）+ 副标替换为
 * 「按ok键，全屏播放」并显示 lv_play 11x11。</p>
 *
 * <p>数据源与网格卡一致（BiliClient rcmd/popular 的 Models.VideoCard），仅布局不同；
 * 副标 = UP 名 · 播放量，封面角标 = 时长。</p>
 *
 * <p>两种使用方式：①推荐 tab = FeedPage 行卡模式（RecyclerView 垂直滚动）；
 * ②首页组合页行卡 feed = 手动 LinearLayout（RecyclerView wrap_content 嵌
 * ScrollView 会塌缩，故首页用手动 feed，绑定逻辑共用 {@link #bindRowView}）。</p>
 */
public class HomeRowAdapter extends FeedAdapter<Models.VideoCard> {

    private final Context context;
    private final FeedPage.ItemCallback<Models.VideoCard> callback;

    public HomeRowAdapter(Context context, FeedPage.ItemCallback<Models.VideoCard> callback) {
        this.context = context;
        this.callback = callback;
    }

    /**
     * pgcstruct-p1：翻页追加（notifyItemRangeInserted，保持现有焦点/滚动位置）。
     * 频道页右侧单列使用；setItems 整体回灌语义不变。
     */
    public void addItems(List<Models.VideoCard> list) {
        int start = items.size();
        if (list != null) {
            items.addAll(list);
        }
        notifyItemRangeInserted(start, list == null ? 0 : list.size());
    }

    static class Holder extends RecyclerView.ViewHolder {
        Holder(@NonNull View v) {
            super(v);
        }
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_home_row, parent, false);
        // 行卡固定 346x91 + 行距 5（pitch 96）；宽度以布局参数为准，避免 RecyclerView
        // 测量差异导致 346 宽断言失败。
        v.setLayoutParams(new RecyclerView.LayoutParams(
                v.getResources().getDimensionPixelSize(R.dimen.row_card_w),
                v.getResources().getDimensionPixelSize(R.dimen.row_card_h)));
        ((ViewGroup.MarginLayoutParams) v.getLayoutParams()).bottomMargin =
                v.getResources().getDimensionPixelSize(R.dimen.row_gap);
        return new Holder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        bindRowView(holder.itemView, itemAt(position), context, callback);
    }

    /**
     * 绑定一行卡视图（RecyclerView adapter 与首页组合页手动 feed 共用）。
     * row 须为 item_home_row  inflate 出的根 LinearLayout（346x91）。
     */
    public static void bindRowView(View row, final Models.VideoCard card, Context context,
                                   final FeedPage.ItemCallback<Models.VideoCard> callback) {
        // fix-coldstart-focus：行卡双开 focusable+focusableInTouchMode（官方 topLayer
        // 变体口径，见 FeedPage.focusFirstItem javadoc）——触摸模式窗口（emulator
        // uiMode 非 television）下 requestFocus 对仅 focusable 的视图静默失败；
        // RecyclerView 行卡与首页手动 feed 共用本方法，一处覆盖两路径。
        // 仅卡片视图补设（非全局）；非触摸模式该标志不起作用，真机行为不变。
        row.setFocusableInTouchMode(true);
        final ImageView cover = row.findViewById(R.id.iv_cover);
        final TextView marker = row.findViewById(R.id.iv_marker);
        final TextView title = row.findViewById(R.id.tv_title);
        final View playIcon = row.findViewById(R.id.lv_play);
        final TextView source = row.findViewById(R.id.tv_source);

        title.setText(card.title == null ? "" : card.title);

        // 封面右上时长角标（官方 iv_marker 54x21 为服务端图；本地=时长占位）
        if (card.duration > 0) {
            marker.setVisibility(View.VISIBLE);
            marker.setText(formatDuration(card.duration));
        } else {
            marker.setVisibility(View.GONE);
        }

        // 副标 = UP 名 · 播放量（官方 tv_source 165x18）
        source.setText(formatSource(card, context));
        source.setTag(card);

        String url = card.pic == null ? "" : card.pic.replace("http://", "https://");
        int radius = context.getResources().getDimensionPixelSize(R.dimen.cover_radius);
        Glide.with(context).load(TextUtils.isEmpty(url) ? null : url)
                .placeholder(android.R.color.transparent)
                .transform(new RoundedCorners(radius))
                .into(cover);

        // 焦点态：封面瞬时 1.05（官方无 animator）+ 副标替换提示文案 + lv_play 显示
        row.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                float scale = hasFocus ? 1.05f : 1.0f;
                cover.setScaleX(scale);
                cover.setScaleY(scale);
                playIcon.setVisibility(hasFocus ? View.VISIBLE : View.GONE);
                Models.VideoCard tagged = source.getTag() instanceof Models.VideoCard
                        ? (Models.VideoCard) source.getTag() : card;
                source.setText(hasFocus
                        ? context.getString(R.string.row_focus_hint)
                        : formatSource(tagged, context));
            }
        });
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (callback != null) {
                    callback.onActivate(card);
                }
            }
        });
    }

    /** 副标：UP 名 · N播放（≥1万 → x.x万；无 UP 名时仅播放量；都缺失时留空）。 */
    static String formatSource(Models.VideoCard card, Context context) {
        StringBuilder sb = new StringBuilder();
        if (card.owner != null && !TextUtils.isEmpty(card.owner.name)) {
            sb.append(card.owner.name);
        }
        if (card.stat != null && card.stat.view > 0) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            long view = card.stat.view;
            String num;
            if (view >= 10_000) {
                double wan = view / 10_000.0;
                num = (wan >= 100
                        ? String.valueOf((long) wan)
                        : String.format(Locale.CHINA, "%.1f", wan))
                        + context.getString(R.string.row_wan_suffix);
            } else {
                num = String.valueOf(view);
            }
            sb.append(context.getString(R.string.row_view_fmt, num));
        }
        return sb.toString();
    }

    /** 时长角标：mm:ss / h:mm:ss。 */
    static String formatDuration(long seconds) {
        long h = seconds / 3600;
        long m = (seconds % 3600) / 60;
        long s = seconds % 60;
        if (h > 0) {
            return String.format(Locale.CHINA, "%d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.CHINA, "%02d:%02d", m, s);
    }
}