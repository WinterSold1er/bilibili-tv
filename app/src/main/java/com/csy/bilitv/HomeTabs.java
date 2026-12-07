package com.csy.bilitv;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/**
 * fix-home P0：tab 行数据模型（官方 iBiliTV MainTitleRecyclerAdapter + CategoryMeta）。
 *
 * <p>官方 tab 数量/文案/图片全部服务端下发（CategoryMeta）；服务端接口不可用时
 * 保持官方实测顺序（2026-12-07 真机 14 项：图片tab(首页)/在追/图片tab(推广)/精选/
 * 推荐/影视/动画/TV专享/牧神记(动态推广)/频道/番剧/国创/电影/纪录片）。</p>
 *
 * <p>默认数据写入资源 {@code R.array.home_tab_titles}（12 个文字 tab 按序可覆盖），
 * 代码内 DEFAULT_TITLES 兜底。图片 tab（首页/推广位）固定位 0/2：fix-home2 宽度改
 * 官方真机实测 78px（位0）/96px（位2，off_* states iv_title bounds；原 138.67px
 * ViewStub 宽参数弃用）、不可聚焦（官方焦点搜索跳过，RIGHT 从首页图片 tab 直接到
 * 「在追」）、点击进入对应页。</p>
 */
public final class HomeTabs {

    /** 文字 tab（0x7f0c012f item_main_title）。 */
    public static final int TYPE_TEXT = 0;
    /** 图片 tab（ScalableImageView iv_title，服务端 banner；不可聚焦）。 */
    public static final int TYPE_IMAGE = 1;

    // ---- 内容页类型（MainActivity 页面工厂分发用；与官方 ViewPager 各页对应） ----
    /** 首页：马赛克推荐头 + 排行行 + 单列行卡组合（官方第 1 图片 tab 页）。 */
    public static final int PAGE_HOME = 0;
    /** 在追：官方追更页（P1 GM-026）；P0 以 rcmd feed 占位，保留数据源。 */
    public static final int PAGE_FOLLOW = 1;
    /** 精选：官方分区 sections（P1 GM-027/028）；P0 以 popular feed 占位。 */
    public static final int PAGE_JX = 2;
    /** 推荐：官方单列行卡 feed（346x91 垂直滚动，P0 核心）。 */
    public static final int PAGE_RCMD = 3;
    /** 热门/影视：6 列网格 feed（现有数据源）。 */
    public static final int PAGE_POPULAR = 4;
    /** PGC 分类：番剧/国创/电影/纪录片/动画/TV专享（seasonType 参数化）。 */
    public static final int PAGE_PGC = 5;
    /** 动态推广位（官方「蓝色星球3」槽位）：P0 以 rcmd feed 占位。 */
    public static final int PAGE_PROMO = 6;
    /** 频道：官方 chip 行（P1 GM-028）；P0 以 popular feed 占位。 */
    public static final int PAGE_CHANNEL = 7;

    /** 单个 tab 定义。 */
    public static final class Tab {
        public final int type;
        public final String title;
        /** 内容页类型（TYPE_IMAGE 时仅作点击兜底）。 */
        public final int page;
        /** PAGE_PGC 的 seasonType（BiliClient.PGC_SEASON_*）。 */
        public final int pgcType;
        /** TYPE_IMAGE 点击跳转的目标 tab 索引；-1 = 无跳转。 */
        public final int targetTab;

        Tab(int type, String title, int page, int pgcType, int targetTab) {
            this.type = type;
            this.title = title;
            this.page = page;
            this.pgcType = pgcType;
            this.targetTab = targetTab;
        }

        public boolean isImage() {
            return type == TYPE_IMAGE;
        }

        /** 图片 tab 不可聚焦（官方焦点搜索跳过）；文字 tab 可聚焦且焦点即选中。 */
        public boolean isFocusable() {
            return !isImage();
        }
    }

    /** 12 个文字 tab 默认顺序 = 官方 2026-12-07 实测（资源缺失/数量不符时兜底）。 */
    private static final String[] DEFAULT_TITLES = {
            "在追", "精选", "推荐", "影视", "动画", "TV专享",
            "牧神记", "频道", "番剧", "国创", "电影", "纪录片"};
    private static final int[] DEFAULT_PAGES = {
            PAGE_FOLLOW, PAGE_JX, PAGE_RCMD, PAGE_POPULAR,
            PAGE_PGC, PAGE_PGC, PAGE_PROMO, PAGE_CHANNEL,
            PAGE_PGC, PAGE_PGC, PAGE_PGC, PAGE_PGC};
    private static final int[] DEFAULT_PGC_TYPES = {
            0, 0, 0, 0,
            BiliClient.PGC_SEASON_ANIME, BiliClient.PGC_SEASON_MOVIE,
            0, 0,
            BiliClient.PGC_SEASON_ANIME, BiliClient.PGC_SEASON_CHINESE_ANIME,
            BiliClient.PGC_SEASON_MOVIE, BiliClient.PGC_SEASON_DOCUMENTARY};

    /** 推广位文字 tab（牧神记）在最终列表中的索引：0图片 + 在追 + 1图片 → 3+(6-1)=8。 */
    private static final int PROMO_TAB_INDEX = 8;

    private HomeTabs() {
    }

    /**
     * 加载 14 项 tab：图片 tab 固定位 0（首页）/2（推广位），12 个文字 tab 文案
     * 取资源 {@code home_tab_titles}（可被覆盖），资源缺失或数量不符回退官方默认顺序。
     */
    public static List<Tab> load(Context context) {
        String[] titles = DEFAULT_TITLES;
        if (context != null) {
            try {
                String[] res = context.getResources().getStringArray(R.array.home_tab_titles);
                if (res != null && res.length == DEFAULT_TITLES.length) {
                    titles = res;
                }
            } catch (Exception ignored) {
                // 资源不可用 → 官方默认顺序兜底（服务端接口不可用时的官方行为一致）
            }
        }
        List<Tab> tabs = new ArrayList<>(14);
        // 位 0：首页图片 tab（不可聚焦；点击 → 首页组合页）
        tabs.add(new Tab(TYPE_IMAGE, "", PAGE_HOME, 0, 0));
        // 位 1：在追（文字）
        tabs.add(new Tab(TYPE_TEXT, titles[0], DEFAULT_PAGES[0], DEFAULT_PGC_TYPES[0], -1));
        // 位 2：推广位图片 tab（不可聚焦；点击 → 动态推广文字 tab）
        tabs.add(new Tab(TYPE_IMAGE, "", PAGE_PROMO, 0, PROMO_TAB_INDEX));
        // 位 3..13：其余文字 tab
        for (int i = 1; i < titles.length; i++) {
            tabs.add(new Tab(TYPE_TEXT, titles[i], DEFAULT_PAGES[i], DEFAULT_PGC_TYPES[i], -1));
        }
        return tabs;
    }
}