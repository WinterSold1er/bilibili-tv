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

import java.util.Calendar;

/**
 * fix-live-follow-hist B-1：预约卡片列表适配器（item_booking_card.xml，
 * 官方 BookingActivity 横卡 0x7f0c0150 复刻）。
 *
 * <p>每卡：封面 96.67x54.4dp（官方 145x81.6px）+ 标题 + 副标题（pub_index ·
 * date pub_time，即官方 tv_state/tv_update_time 语义映射）+「预约/已预约」
 * 按钮 61.87x21.33dp（官方 92.8x32px，focusable+clickable）+ 封面左上
 * 「已预约」徽章（官方 0x7f0c02f8 tv_card_status 34x15px 量级）。</p>
 *
 * <p>交互：卡片与按钮均 focusable+focusableInTouchMode+clickable（X-1/B-3）；
 * 激活（D-pad CENTER / 触摸点击）→ {@link OnBookingToggle} 由 FollowPage
 * 执行 BookingStore 切换并回灌列表。预约态视觉：未约 = pink 药丸「预约」；
 * 已约 = 深底药丸「已预约」+ 徽章。</p>
 */
public class BookingAdapter extends FeedAdapter<BookingClient.BookingItem> {

    /** 预约切换回调（主线程；position 为回调时列表位置）。 */
    public interface OnBookingToggle {
        void onToggle(BookingClient.BookingItem item, int position);
    }

    private final OnBookingToggle toggleListener;

    public BookingAdapter(OnBookingToggle toggleListener) {
        this.toggleListener = toggleListener;
    }

    static class Holder extends RecyclerView.ViewHolder {
        final View root;
        final ImageView cover;
        final TextView title;
        final TextView sub;
        final TextView action;
        final TextView badge;

        Holder(@NonNull View v) {
            super(v);
            root = v;
            cover = v.findViewById(R.id.iv_booking_cover);
            title = v.findViewById(R.id.tv_booking_title);
            sub = v.findViewById(R.id.tv_booking_sub);
            action = v.findViewById(R.id.btn_booking_action);
            badge = v.findViewById(R.id.tv_booking_badge);
        }
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_booking_card, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        final BookingClient.BookingItem item = itemAt(position);
        Holder h = (Holder) holder;
        final View itemView = h.root;

        h.title.setText(item.title == null ? "" : item.title);

        // 副标题 = pub_index · date pubTime（官方 tv_state/tv_update_time 语义：
        // 集数 + 更新时间；pub_ts 为今日 → 「今日更新」前缀）。
        String timePart = buildTimeLabel(itemView.getContext(), item);
        String indexPart = TextUtils.isEmpty(item.pubIndex) ? "" : item.pubIndex;
        String sub;
        if (!TextUtils.isEmpty(indexPart) && !TextUtils.isEmpty(timePart)) {
            sub = itemView.getContext()
                    .getString(R.string.booking_sub_fmt, indexPart, timePart);
        } else {
            sub = !TextUtils.isEmpty(indexPart) ? indexPart : timePart;
        }
        h.sub.setText(sub);

        bindActionState(h, item);

        String url = item.cover == null ? "" : item.cover; // BookingClient 已 https 化
        int radius = itemView.getResources().getDimensionPixelSize(R.dimen.cover_radius);
        Glide.with(itemView).load(TextUtils.isEmpty(url) ? null : url)
                .placeholder(android.R.color.transparent)
                .transform(new RoundedCorners(radius))
                .into(h.cover);

        View.OnClickListener activate = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (toggleListener != null) {
                    int pos = holder.getAdapterPosition();
                    if (pos >= 0 && pos < getItemCount()) {
                        toggleListener.onToggle(itemAt(pos), pos);
                    }
                }
            }
        };
        itemView.setOnClickListener(activate);
        h.action.setOnClickListener(activate);
    }

    /** 预约态视觉：未约 = pink 药丸「预约」白字；已约 = 深底药丸「已预约」+ 徽章。 */
    private void bindActionState(Holder h, BookingClient.BookingItem item) {
        if (item.booked) {
            h.action.setText(R.string.booking_btn_reserved);
            h.action.setBackgroundResource(R.drawable.bg_duration);
            h.action.setTextColor(androidx.core.content.ContextCompat.getColor(
                    h.action.getContext(), R.color.white_70));
            h.badge.setVisibility(View.VISIBLE);
        } else {
            h.action.setText(R.string.booking_btn_reserve);
            h.action.setBackgroundResource(R.drawable.bg_pink_pill);
            h.action.setTextColor(androidx.core.content.ContextCompat.getColor(
                    h.action.getContext(), R.color.white));
            h.badge.setVisibility(View.GONE);
        }
    }

    /** date pubTime（pub_ts 为今日 → 「今日 HH:mm」，否则「MM-dd HH:mm」）。 */
    private static String buildTimeLabel(android.content.Context ctx,
                                         BookingClient.BookingItem item) {
        StringBuilder sb = new StringBuilder();
        Calendar pub = Calendar.getInstance();
        pub.setTimeInMillis(item.pubTs * 1000L);
        Calendar today = Calendar.getInstance();
        boolean isToday = item.pubTs > 0
                && pub.get(Calendar.YEAR) == today.get(Calendar.YEAR)
                && pub.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR);
        if (isToday) {
            sb.append(ctx.getString(R.string.booking_state_today));
        } else if (!TextUtils.isEmpty(item.date)) {
            sb.append(item.date);
        }
        if (!TextUtils.isEmpty(item.pubTime)) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(item.pubTime);
        }
        return sb.toString();
    }
}