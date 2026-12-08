package com.wintersold1er.bilitv;

import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/**
 * 视频卡片适配器（iBiliTV 推荐卡 0x7f0c02e4 复刻）：
 * 封面 fitXY + 底部渐变 + 标题覆盖；焦点 = 白描边（bg_card_focus）
 * + 封面瞬时放大 1.05（无动画，VideoVH$b 复刻）。
 *
 * <p>S-4（fix-search-ui）searchStyle=true 时改用 item_search_result_card（官方
 * off_search.xml 结果卡 1:1 结构）：cover + 右下时长角标 tv_duration + 封面下
 * tv_title（2 行）/ tv_subtitle（播放数）/ tv_info（发布/更新日期）。发布日期不在
 * Models.SearchResult 映射内（写范围禁改 Models/BiliClient），由 SearchActivity
 * 原始解析后经 {@link #setSearchInfo} 按 bvid 注入；首页卡（item_video_card）
 * 无这些控件，绑定分支以 searchStyle 守卫，不受影响。
 */
public class VideoGridAdapter extends FeedAdapter<Models.VideoCard> {

    private final FeedPage.ItemCallback<Models.VideoCard> callback;

    /** G-11：搜索结果卡样式（216px 满宽/cover 88dp/右缘贴边）；false = 首页卡（181px）。 */
    private final boolean searchStyle;

    /** S-4 tv_info 数据源：bvid（或 PGC 榜单 "cid:"+seasonId）→ 已格式化日期文案。 */
    private final HashMap<String, String> searchInfoByBvid = new HashMap<>();

    /** FAIL#7 角标数据源：bvid → 服务端驱动角标（SearchActivity.convertSearch 注入；
     *  无条目 = 接口未返回角标 → 卡片角标 GONE，严禁硬编码文案）。 */
    private final HashMap<String, Models.SearchBadge> searchBadgeByBvid = new HashMap<>();

    /** FAIL#7 badge_color 缺失/非法时的角标背景回退色（半透明黑）。 */
    private static final int BADGE_COLOR_FALLBACK = 0x99000000;

    public VideoGridAdapter(FeedPage.ItemCallback<Models.VideoCard> callback) {
        this(callback, false);
    }

    public VideoGridAdapter(FeedPage.ItemCallback<Models.VideoCard> callback, boolean searchStyle) {
        this.callback = callback;
        this.searchStyle = searchStyle;
    }

    /** S-4：注入搜索卡 tv_info 文案（发布日期等；key 与绑定侧一致：bvid 或 "cid:"+seasonId）。 */
    public void setSearchInfo(String key, @Nullable String infoText) {
        if (TextUtils.isEmpty(key)) {
            return;
        }
        if (infoText == null) {
            searchInfoByBvid.remove(key);
        } else {
            searchInfoByBvid.put(key, infoText);
        }
    }

    /** S-4：清空 tv_info 注入（每次整页替换结果前调用，防跨页残留）。
     *  FAIL#7：角标注入同生命周期，一并清空。 */
    public void clearSearchInfo() {
        searchInfoByBvid.clear();
        searchBadgeByBvid.clear();
    }

    /** FAIL#7：注入搜索卡服务端驱动角标（key 与绑定侧一致：bvid；badge=null 移除条目）。 */
    public void setSearchBadge(String key, @Nullable Models.SearchBadge badge) {
        if (TextUtils.isEmpty(key)) {
            return;
        }
        if (badge == null) {
            searchBadgeByBvid.remove(key);
        } else {
            searchBadgeByBvid.put(key, badge);
        }
    }

    static class Holder extends RecyclerView.ViewHolder {
        final View root;
        final View coverFrame;
        final ImageView cover;
        final TextView title;
        /** S-4 搜索卡专用（首页卡 item_video_card 无这些 id → null，绑定处判空）。 */
        final TextView duration;
        final TextView subtitle;
        final TextView info;
        /** FAIL#7 搜索卡专用服务端驱动角标（首页卡无这些 id → null，绑定处判空）。 */
        final TextView badge;
        final ImageView badgeImage;
        /** home-badge 首页网格卡专用服务端驱动角标（item_video_card 的
         *  tv_card_badge/iv_card_badge；搜索卡 item_search_result_card 无这些 id → null）。 */
        final TextView tvCardBadge;
        final ImageView ivCardBadge;

        Holder(@NonNull View v) {
            super(v);
            root = v;
            coverFrame = v.findViewById(R.id.cover_frame);
            cover = v.findViewById(R.id.iv_cover);
            title = v.findViewById(R.id.tv_title);
            duration = v.findViewById(R.id.tv_duration);
            subtitle = v.findViewById(R.id.tv_subtitle);
            info = v.findViewById(R.id.tv_info);
            badge = v.findViewById(R.id.tv_search_badge);
            badgeImage = v.findViewById(R.id.iv_search_badge);
            tvCardBadge = v.findViewById(R.id.tv_card_badge);
            ivCardBadge = v.findViewById(R.id.iv_card_badge);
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

        // S-4 搜索卡官方结构：时长角标 + 播放数副标 + 发布日期信息行（首页卡控件为 null，跳过）。
        if (searchStyle) {
            bindSearchMeta(h, card, itemView);
        } else {
            // home-badge：首页网格卡服务端驱动角标（rcmd_reason 数据源）；搜索卡角标
            // 走 bindSearchBadge，两套互斥（bindHomeBadge 内另有 searchStyle 守卫）。
            bindHomeBadge(h, card);
        }

        // fix-rank-cover：封面归一/加载复用 PgcAdapter 统一入口，不再内联造轮子——
        // normalizeCoverUrl（trim；// → https:；http → https；空/null → null）+
        // loadCover（placeholder 透明露出容器 ph_cover_bg 占位底、圆角、失败 1.2s 重试一次）。
        // 旧内联实现 replace("http://",…) 会误伤 URL 内嵌 http 子串且无重试。
        String url = PgcAdapter.normalizeCoverUrl(card.pic);
        int radius = itemView.getResources().getDimensionPixelSize(R.dimen.cover_radius);
        PgcAdapter.loadCover(itemView, h.cover, url, radius);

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

    /** S-4：搜索卡封面下三段信息绑定（官方 tv_duration/tv_subtitle/tv_info）。 */
    private void bindSearchMeta(Holder h, Models.VideoCard card, View itemView) {
        // 时长角标：官方 tv_duration 封面右下角；无时长（直播/坏数据）隐藏角标。
        if (h.duration != null) {
            if (card.duration > 0) {
                h.duration.setVisibility(View.VISIBLE);
                h.duration.setText(HomeRowAdapter.formatDuration(card.duration));
            } else {
                h.duration.setVisibility(View.GONE);
            }
        }
        // 副标 = 播放数（官方 tv_subtitle；字级口径同 HomeRowAdapter：≥1万 → x.x万）。
        if (h.subtitle != null) {
            h.subtitle.setText(formatViews(card.stat == null ? 0 : card.stat.view, itemView));
        }
        // 信息行 = 发布/更新日期（官方 tv_info；SearchActivity 原始解析注入，缺数据留空行）。
        if (h.info != null) {
            String key = TextUtils.isEmpty(card.bvid) ? "cid:" + card.cid : card.bvid;
            String info = searchInfoByBvid.get(key);
            h.info.setText(info == null ? "" : info);
        }
        // FAIL#7 服务端驱动角标（封面左上角；接口不返回 → GONE，严禁硬编码文案）。
        bindSearchBadge(h, card);
    }

    /**
     * FAIL#7 角标绑定（官方 BadgeView/CornermarkView 语义）：
     * 有 cornerText 才显示文字角标（badge_color 背景 + bold），否则 GONE；
     * 有 cornerImage 且无 cornerText 时 Glide 加载图片角标（文字优先，避免左上角叠层）；
     * 两者皆无 → 全 GONE（降级 = 不显示，与官方「接口不返回就不显示」一致）。
     */
    private void bindSearchBadge(Holder h, Models.VideoCard card) {
        String key = TextUtils.isEmpty(card.bvid) ? "cid:" + card.cid : card.bvid;
        Models.SearchBadge badge = searchBadgeByBvid.get(key);
        boolean hasText = badge != null && !TextUtils.isEmpty(badge.cornerText);
        boolean hasImage = badge != null && !TextUtils.isEmpty(badge.cornerImage);
        if (h.badge != null) {
            if (hasText) {
                h.badge.setVisibility(View.VISIBLE);
                h.badge.setText(badge.cornerText);
                h.badge.setTypeface(badge.bold != null && badge.bold
                        ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                float density = h.root.getResources().getDisplayMetrics().density;
                h.badge.setBackground(makeBadgeBackground(parseBadgeColor(badge.badgeColor), density));
            } else {
                h.badge.setVisibility(View.GONE);
                h.badge.setText("");
            }
        }
        if (h.badgeImage != null) {
            if (hasImage && !hasText) {
                h.badgeImage.setVisibility(View.VISIBLE);
                String url = PgcAdapter.normalizeCoverUrl(badge.cornerImage);
                Glide.with(h.root.getContext()).load(TextUtils.isEmpty(url) ? null : url)
                        .placeholder(android.R.color.transparent)
                        .into(h.badgeImage);
            } else {
                h.badgeImage.setVisibility(View.GONE);
                Glide.with(h.root.getContext()).clear(h.badgeImage);
            }
        }
    }

    /**
     * home-badge 首页网格卡服务端驱动角标（官方 BadgeView cornerText 语义；
     * item_video_card 的 tv_card_badge/iv_card_badge，默认 GONE）。
     *
     * <p>数据源 = {@link Models.VideoCard#rcmdReason}（rcmd_reason 实测 2026-12：
     * popular 恒 {content, corner_mark}；rcmd 带 buvid3 才返回 {content?, reason_type}；
     * content = 角标文案，100% 服务端驱动，严禁硬编码）。corner_mark 仅标志位
     * （实测与 content 无相关性），不参与显示判定。</p>
     *
     * <p>降级：content 空/null → 文字角标 GONE；两接口普通视频卡实测无角标图片/
     * 颜色/bold → 图片角标恒 GONE（防御保留）、文字按缺省字重、背景回退半透明黑
     * （与 {@link #BADGE_COLOR_FALLBACK} 同口径，2dp 圆角 GradientDrawable 代码构建）；
     * 无数据时与改动前逐像素一致。</p>
     *
     * <p>⚠️ 仅首页卡（onBindViewHolder 的 !searchStyle 分支）调用；searchStyle=true
     * 直接 return——搜索卡角标走 {@link #bindSearchBadge}，两套互斥，rcmd 角标
     * 不得污染搜索结果卡。</p>
     */
    private void bindHomeBadge(Holder h, Models.VideoCard card) {
        if (searchStyle) {
            // 守卫：搜索卡禁入首页角标分支（与 bindSearchBadge 互斥）。
            return;
        }
        Models.RcmdReason reason = card == null ? null : card.rcmdReason;
        boolean hasText = reason != null && !TextUtils.isEmpty(reason.content);
        if (h.tvCardBadge != null) {
            if (hasText) {
                h.tvCardBadge.setVisibility(View.VISIBLE);
                h.tvCardBadge.setText(reason.content);
                // 两接口不返回 bold → 缺省字重（每次绑定重置，防回收视图残留）。
                h.tvCardBadge.setTypeface(Typeface.DEFAULT);
                float density = h.root.getResources().getDisplayMetrics().density;
                // 服务端不返回角标颜色 → 半透明黑回退（背景代码构建，无 drawable 资源）。
                h.tvCardBadge.setBackground(makeBadgeBackground(BADGE_COLOR_FALLBACK, density));
            } else {
                h.tvCardBadge.setVisibility(View.GONE);
                h.tvCardBadge.setText("");
            }
        }
        // 图片角标：两接口普通视频卡实测无角标图片字段 → 恒 GONE（防御保留；
        // Glide.clear 防回收视图图片残留）。
        if (h.ivCardBadge != null) {
            h.ivCardBadge.setVisibility(View.GONE);
            Glide.with(h.root.getContext()).clear(h.ivCardBadge);
        }
    }

    /** badge_color 解析：支持 #RRGGBB/#AARRGGBB（Color.parseColor 口径）；空/非法回退半透明黑。 */
    private static int parseBadgeColor(@Nullable String raw) {
        if (TextUtils.isEmpty(raw)) {
            return BADGE_COLOR_FALLBACK;
        }
        try {
            return Color.parseColor(raw.trim());
        } catch (IllegalArgumentException e) {
            return BADGE_COLOR_FALLBACK;
        }
    }

    /** 角标背景：2dp 圆角实色（官方角标圆角口径；颜色运行时来自 badge_color）。 */
    private static GradientDrawable makeBadgeBackground(int color, float density) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(2f * density);
        bg.setColor(color);
        return bg;
    }

    /** 播放数文案：≥1万 → x.x万（复用 row_wan_suffix/row_view_fmt 既有口径）；0 → 空串。 */
    private static String formatViews(long view, View itemView) {
        if (view <= 0) {
            return "";
        }
        String num;
        if (view >= 10_000) {
            double wan = view / 10_000.0;
            num = (wan >= 100
                    ? String.valueOf((long) wan)
                    : String.format(Locale.CHINA, "%.1f", wan))
                    + itemView.getContext().getString(R.string.row_wan_suffix);
        } else {
            num = String.valueOf(view);
        }
        return itemView.getContext().getString(R.string.row_view_fmt, num);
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