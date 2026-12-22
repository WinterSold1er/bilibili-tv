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

import java.util.Calendar;
import java.util.Date;

/**
 * P0⑧ 历史卡适配器（item_hist_card.xml，官方 off_histfav.xml 横向卡）：
 * 封面 180x106 + 续播进度条 + 标题（171x22/2行45）+ 副标题（看到第X集/UP主名，171x16）
 * + 相对时间（"5分钟前"，wrap x18）。CENTER 由宿主 Activity 触发播放。
 */
public class HistCardAdapter extends FeedAdapter<Models.HistoryItem> {

    public interface Callback {
        void onActivate(Models.HistoryItem item);
    }

    private final Callback callback;

    public HistCardAdapter(Callback callback) {
        this.callback = callback;
    }

    static class Holder extends RecyclerView.ViewHolder {
        final ImageView cover;
        final ProgressBar progress;
        final TextView title;
        final TextView subtitle;
        final TextView info;

        Holder(@NonNull View v) {
            super(v);
            cover = v.findViewById(R.id.iv_cover);
            progress = v.findViewById(R.id.pb_history);
            title = v.findViewById(R.id.tv_title);
            subtitle = v.findViewById(R.id.tv_subtitle);
            info = v.findViewById(R.id.tv_info);
        }
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_hist_card, parent, false);
        return new Holder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        final Models.HistoryItem item = itemAt(position);
        Holder h = (Holder) holder;
        final View itemView = h.itemView;

        h.title.setText(item.title == null ? "" : item.title);

        // 副标题：连载/番剧（pgc 系）显示"看到第X集  "（官方文案带尾随两空格），
        // 其余（UGC 等）显示 UP 主名——与官方 dump 两形态一致。
        String business = item.history == null ? null : item.history.business;
        int page = item.history == null ? 0 : item.history.page;
        if (isSerialBusiness(business) && page > 0) {
            h.subtitle.setText(itemView.getContext()
                    .getString(R.string.histfav_seen_fmt, String.valueOf(page)));
        } else if (!TextUtils.isEmpty(item.author_name)) {
            h.subtitle.setText(item.author_name);
        } else if (item.progress > 0) {
            h.subtitle.setText(FavMediaAdapter.formatDuration(item.progress));
        } else {
            h.subtitle.setText("");
        }

        // 时间行：官方"5分钟前/8分钟前"相对时间；超 7 天退化为"M月d日"。
        h.info.setText(formatRelativeTime(itemView.getContext(), item.view_at));

        // 续播进度条：0<progress<duration 且未看完才显示（官方 pb_history 170x3 封面底）。
        boolean showProgress = item.progress > 0 && item.is_finish == 0
                && item.duration > 0 && item.progress < item.duration;
        h.progress.setVisibility(showProgress ? View.VISIBLE : View.GONE);
        if (showProgress) {
            h.progress.setMax((int) Math.min(item.duration, Integer.MAX_VALUE));
            h.progress.setProgress((int) Math.min(item.progress, Integer.MAX_VALUE));
        }

        // 封面统一入口（与 FavMediaAdapter/HistoryAdapter/VideoGridAdapter 同口径）：
        // normalizeCoverUrl 归一（API 返回 http://i0.hdslb.com，沿用官方口径统一升级
        // https）+ loadCover（透明占位露 ImageView 自身 ph_cover 圆角占位底——与加载后
        // RoundedCorners 切角同 2.85dp 圆角，reviewer-22 N3，防切角露直角底色 + 失败
        // 1.2s 重试）。
        int radius = itemView.getResources().getDimensionPixelSize(R.dimen.cover_radius);
        PgcAdapter.loadCover(itemView, h.cover,
                PgcAdapter.normalizeCoverUrl(item.cover), radius);

        itemView.setOnClickListener(v -> {
            if (callback != null) {
                callback.onActivate(item);
            }
        });
    }

    /**
     * 连载/番剧系 business（副标题"看到第X集"与历史点击播放分流共用判定）。
     *
     * <p>官方 decoded Business 常量：HISTORY_SERIES="series"、HISTORY_PGC="pgc"
     * （历史页 HistoryJumpKt.goto 以 PlayHistory.isSeries()=business=="series" 走
     * jumpToSerial）；history/cursor 实测 PGC 条目 business="pgc"、旧数据/兼容路径
     * 可能为 "bangumi" 别名——三者同属连载系，统一在此判定，确保「连载」(series)
     * 与「影视」(pgc) tab 命中的条目播放分流一致（series/pgc 条目 epid&gt;0 走
     * PGC/剧集播放而非 TOAST）。
     */
    static boolean isSerialBusiness(String business) {
        return "series".equals(business)
                || "pgc".equals(business)
                || "bangumi".equals(business);
    }

    /** 官方相对时间："N分钟前/N小时前/N天前"；≥7 天 → "M月d日"。 */
    static String formatRelativeTime(android.content.Context ctx, long viewAtSec) {
        if (viewAtSec <= 0) {
            return "";
        }
        long diffSec = System.currentTimeMillis() / 1000L - viewAtSec;
        if (diffSec < 0) {
            diffSec = 0;
        }
        if (diffSec < 60) {
            return ctx.getString(R.string.histfav_time_min_fmt, "1");
        }
        long minutes = diffSec / 60;
        if (minutes < 60) {
            return ctx.getString(R.string.histfav_time_min_fmt, String.valueOf(minutes));
        }
        long hours = minutes / 60;
        if (hours < 24) {
            return ctx.getString(R.string.histfav_time_hour_fmt, String.valueOf(hours));
        }
        long days = hours / 24;
        if (days < 7) {
            return ctx.getString(R.string.histfav_time_day_fmt, String.valueOf(days));
        }
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(viewAtSec * 1000L);
        return (cal.get(Calendar.MONTH) + 1) + "月" + cal.get(Calendar.DAY_OF_MONTH) + "日";
    }
}
