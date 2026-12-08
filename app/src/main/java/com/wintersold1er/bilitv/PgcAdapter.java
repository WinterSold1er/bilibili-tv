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
 * PGC 分区卡片适配器（番剧/电影/纪录片/国创/电视剧）：
 * 封面同推荐卡规格 + 左上更新角标（index_show，pink 底）+ 标题覆盖。
 */
public class PgcAdapter extends FeedAdapter<Season> {

    private final FeedPage.ItemCallback<Season> callback;

    public PgcAdapter(FeedPage.ItemCallback<Season> callback) {
        this.callback = callback;
    }

    static class Holder extends RecyclerView.ViewHolder {
        final View root;
        final View coverFrame;
        final ImageView cover;
        final TextView title;
        final TextView badge;

        Holder(@NonNull View v) {
            super(v);
            root = v;
            coverFrame = v.findViewById(R.id.cover_frame);
            cover = v.findViewById(R.id.iv_cover);
            title = v.findViewById(R.id.tv_title);
            badge = v.findViewById(R.id.tv_badge);
        }
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_pgc_card, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        final Season season = itemAt(position);
        Holder h = (Holder) holder;
        final View itemView = h.root;
        h.title.setText(season.title == null ? "" : season.title);

        String indexShow = season.index_show == null ? "" : season.index_show.trim();
        if (TextUtils.isEmpty(indexShow)) {
            h.badge.setVisibility(View.GONE);
        } else {
            h.badge.setVisibility(View.VISIBLE);
            h.badge.setText(indexShow);
        }

        // P3-2（replica-audit6 G3-xx）：封面 URL 归一化 + 缺字段回退首话封面 +
        // 失败自动重试一次（瞬态网络/CDN 抖动不再永久留占位灰底+图标）。
        String url = normalizeCoverUrl(season.cover);
        if (url == null && season.first_ep != null) {
            url = normalizeCoverUrl(season.first_ep.cover);
        }
        int radius = itemView.getResources().getDimensionPixelSize(R.dimen.cover_radius);
        loadCover(itemView, h.cover, url, radius);

        VideoGridAdapter.applyFocusScale(itemView, h.coverFrame);
        itemView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (callback != null) {
                    callback.onActivate(season);
                }
            }
        });
    }

    // ---------------------------------------------------------------- P3-2 封面加载

    /** 重试间隔：瞬态网络/CDN 抖动一次重试窗口。 */
    private static final long COVER_RETRY_DELAY_MS = 1200L;

    /** P3-2：封面 URL 归一化——trim 空白；协议相对 //host → https://host；
     *  http:// → https://（TV 端 cleartext 默认禁）；空串/null → null
     *  （Glide 走占位底，不注入伪造图）。 */
    @androidx.annotation.Nullable
    public static String normalizeCoverUrl(@androidx.annotation.Nullable String raw) {
        if (raw == null) {
            return null;
        }
        String url = raw.trim();
        if (url.isEmpty()) {
            return null;
        }
        if (url.startsWith("//")) {
            return "https:" + url;
        }
        if (url.startsWith("http://")) {
            return "https://" + url.substring("http://".length());
        }
        return url;
    }

    /** P3-2：统一封面加载入口——placeholder 透明（露出容器自身占位底）、圆角；
     *  url=null 直接占位；加载失败 1.2s 后自动重试一次（视图已脱离窗口则放弃），
     *  重试仍失败保留占位底（官方占位口径），绝不注入伪造封面。
     *  供 PGC 各适配器/页复用（PgcRowAdapter 等接入点见任务报告）。 */
    public static void loadCover(View anchor, ImageView target,
                                 @androidx.annotation.Nullable String url, int radiusPx) {
        loadCoverImpl(anchor, target, url, radiusPx, true);
    }

    private static void loadCoverImpl(final View anchor, final ImageView target,
                                      @androidx.annotation.Nullable final String url,
                                      final int radiusPx, final boolean allowRetry) {
        if (url == null) {
            Glide.with(anchor).load("")
                    .placeholder(android.R.color.transparent)
                    .transform(new RoundedCorners(radiusPx))
                    .into(target);
            return;
        }
        Glide.with(anchor).load(url)
                .placeholder(android.R.color.transparent)
                .transform(new RoundedCorners(radiusPx))
                .listener(allowRetry ? new com.bumptech.glide.request.RequestListener<android.graphics.drawable.Drawable>() {
                    @Override
                    public boolean onLoadFailed(
                            @androidx.annotation.Nullable com.bumptech.glide.load.engine.GlideException e,
                            Object model,
                            com.bumptech.glide.request.target.Target<android.graphics.drawable.Drawable> failedTarget,
                            boolean isFirstResource) {
                        if (isFirstResource) {
                            // Glide 4.16 Target 接口无 getView()：直接使用捕获的
                            // target ImageView（仍附着窗口才重试，防已回收视图泄漏）
                            target.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    if (target.isAttachedToWindow()) {
                                        loadCoverImpl(anchor, target, url,
                                                radiusPx, false);
                                    }
                                }
                            }, COVER_RETRY_DELAY_MS);
                        }
                        return false;
                    }

                    @Override
                    public boolean onResourceReady(
                            android.graphics.drawable.Drawable resource, Object model,
                            com.bumptech.glide.request.target.Target<android.graphics.drawable.Drawable> target,
                            com.bumptech.glide.load.DataSource dataSource,
                            boolean isFirstResource) {
                        return false;
                    }
                } : null)
                .into(target);
    }
}