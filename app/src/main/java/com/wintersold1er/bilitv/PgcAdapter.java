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
     *  http:// → https://（沿用官方口径统一升级 https：network_security_config.xml
     *  base-config 为 DLNA 投屏全局放行 cleartext、bilibili.com 域钉死
     *  cleartext=false，封面 CDN 一律走 https）；空串/null → null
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
     *  url=null 直接占位；加载失败 1.2s 后自动重试一次（守卫：视图已脱离窗口、
     *  tag 比对发现视图已被复用绑定新 URL、同 URL 已成功加载——详见 shouldRetry，
     *  均放弃），重试仍失败保留占位底（官方占位口径），绝不注入伪造封面。
     *  全站接入点（16 类/19 处，loadCover 调用点，含非 PGC 页面）：PGC 系
     *  PgcAdapter/PgcRowAdapter/PgcRankRowAdapter/PgcPartitionPage；首页与排行
     *  RankAdapter/HomeRowAdapter/VideoGridAdapter/MainActivity（会员影视榜卡位）；
     *  直播 LiveSquareAdapter；历史收藏 HistoryAdapter/HistCardAdapter/
     *  FavMediaAdapter/JxHistoryBlock；追番 FollowAdapter；精选页 JxPage（banner/行卡）；
     *  播放器 PlayerActivity（CTS 卡/预览页封面）。LiveAdapter 为已标注死代码，不计。
     *  SearchActivity:760 仅调 normalizeCoverUrl；BookingAdapter:96 仍内联 Glide；
     *  原 PlayerActivity OGV 简介内联 Glide 已随 OGV 浮层整体移除（决策见
     *  PlayerActivity.wireMenuControls「type=56 OGV 浮层移除决策」注释）。 */
    public static void loadCover(View anchor, ImageView target,
                                 @androidx.annotation.Nullable String url, int radiusPx) {
        loadCoverImpl(anchor, target, url, radiusPx, true);
    }

    private static void loadCoverImpl(final View anchor, final ImageView target,
                                      @androidx.annotation.Nullable final String url,
                                      final int radiusPx, final boolean allowRetry) {
        // 重试 URL 守卫（reviewer-20 N4）：给目标 View 记录本次请求 URL。1.2s 延迟
        // 重试前经 retryUrlMatches 比对 tag——若期间视图被复用绑定新 URL，新一次
        // loadCoverImpl 已覆写 tag，旧 runnable 比对失败即放弃，旧 URL 不覆盖新图。
        // 每次绑定都覆写 tag（含 null 清空），绑定处无需手工清理。
        target.setTag(R.id.cover_retry_url_tag, url);
        // reviewer-22 N4：每次重绑清空"已加载 URL"记录——该记录只反映本次请求轮的
        // 成功（onResourceReady 写入），防止上一轮的旧成功记录误跳过本轮重试。
        target.setTag(R.id.cover_loaded_url_tag, null);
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
                                    // 守卫（全过才重发）：仍附着窗口；retry tag 比对——
                                    // 视图未被复用绑定新 URL（reviewer-20 N4）；loaded tag
                                    // 跳过——同 URL 已成功加载，重发只会闪占位（reviewer-22 N4）。
                                    if (target.isAttachedToWindow() && shouldRetry(
                                            (String) target.getTag(R.id.cover_retry_url_tag),
                                            (String) target.getTag(R.id.cover_loaded_url_tag),
                                            url)) {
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
                            // 参数名 readyTarget：避免遮蔽外层 target ImageView（需向其写回 tag）。
                            com.bumptech.glide.request.target.Target<android.graphics.drawable.Drawable> readyTarget,
                            com.bumptech.glide.load.DataSource dataSource,
                            boolean isFirstResource) {
                        // reviewer-22 N4：写入已成功加载的 URL（第二 tag，loadCoverImpl 每次
                        // 重绑清空）——重试 runnable 重发前经 shouldRetry 比对：同 URL 已加载
                        // 则跳过重发，防透明占位闪烁盖到已成图。
                        target.setTag(R.id.cover_loaded_url_tag, url);
                        return false;
                    }
                } : null)
                .into(target);
    }

    /**
     * 重试 URL 守卫纯函数（reviewer-20 N4，JVM 可测）：1.2s 延迟重试前比对目标
     * View tag 记录的 URL 与本次重试请求的 URL，一致才允许重试。视图在等待期间
     * 被复用绑定新 URL 时，tag 已被新 loadCoverImpl 覆写为新值，旧 runnable 比对
     * 失败即放弃，旧 URL 不覆盖新图。
     * 口径：任一为 null 不允许重试（保守——宁可留占位底也不覆盖新绑定）；
     * 否则字符串相等才允许。
     */
    static boolean retryUrlMatches(@androidx.annotation.Nullable String taggedUrl,
                                   @androidx.annotation.Nullable String requestedUrl) {
        return taggedUrl != null && taggedUrl.equals(requestedUrl);
    }

    /**
     * 重试重发决策纯函数（reviewer-20 N4 + reviewer-22 N4，JVM 可测）：1.2s 延迟重试
     * 触发后决定是否重发请求。双 tag 守卫：
     * <ol>
     *   <li>retry tag 守卫（cover_retry_url_tag）：视图在等待期间被复用绑定新 URL →
     *       tag 已被覆写为新值，比对失败 → 不重试（防旧 URL 覆盖新图，reviewer-20 N4）；</li>
     *   <li>loaded tag 跳过（cover_loaded_url_tag）：本视图已成功加载过同一 URL（onResourceReady
     *       写入）→ 图已在视图上，重试多余且重发只会让透明占位闪烁盖到已成图 → 跳过
     *       （reviewer-22 N4）。</li>
     * </ol>
     * 口径：null 防御一律保守——retry tag null / 请求 URL null / 比对不等 → 不重试；
     * loaded tag null（本轮未成功加载）→ 不触发跳过，照常重试。
     */
    static boolean shouldRetry(@androidx.annotation.Nullable String retryTagUrl,
                               @androidx.annotation.Nullable String loadedTagUrl,
                               @androidx.annotation.Nullable String retryUrl) {
        if (!retryUrlMatches(retryTagUrl, retryUrl)) {
            return false;
        }
        return !retryUrlMatches(loadedTagUrl, retryUrl);
    }
}
