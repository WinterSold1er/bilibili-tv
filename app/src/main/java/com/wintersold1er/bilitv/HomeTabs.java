package com.wintersold1er.bilitv;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/**
 * fix-home P0 / fix-tabstart P1：tab 行数据源（官方 iBiliTV MainTitleRecyclerAdapter
 * + CategoryMeta 服务端下发）。
 *
 * <p>官方 tab 数量/文案/图片全部服务端 CategoryMeta 下发；服务端接口不可用时保持
 * 官方实测顺序。<b>官方当前态（2026-12-08 真机 5555 官方 iBiliTV uiautomator dump
 * 取证，1184x720）14 项</b>：
 * 位0 图片tab「首页」78x37@37,70 / 位1 在追 / 位2 图片tab「蓝色星球3」banner
 * 96x37@189,70（GM-014/016 推广位＝图片 tab，非文字牧神记）/ 位3 精选 / 位4 推荐
 * （冷启动选中，red_line@383,104）/ 位5 影视 / 位6 动画 / 位7 TV专享 / 位8 蓝色星球3
 * （动态推广文字 tab）/ 位9 频道 / 位10 番剧 / 位11 国创 / 位12 电影 / 位13 纪录片。
 * 官方 tab 行右端无分区管理入口（REMAINING-GAPS R-20）。</p>
 *
 * <p>图片 tab：显示 banner 图（CategoryMeta.imageRes 本地默认；服务端 image/
 * imageFocused URL 语义字段保留）、不可聚焦（官方焦点搜索跳过：从首页图片 tab
 * 按 RIGHT 直接到「在追」）、点击进入对应页（targetTab）。宽度官方实测：
 * 位0 78px / 位2 96px（dimens img_tab_w_home/img_tab_w_promo，fix-home2）。</p>
 *
 * <p>12 个文字 tab 文案可被资源 {@code R.array.home_tab_titles} 按序覆盖
 * （服务端下发前的覆盖通道），资源缺失/数量不符回退官方默认顺序。</p>
 */
public final class HomeTabs {

    // ---- 内容页类型（MainActivity 页面工厂分发用；与官方 ViewPager 各页对应） ----
    /** 首页：马赛克推荐头 + 排行行 + 单列行卡组合（官方第 1 图片 tab 页）。 */
    public static final int PAGE_HOME = 0;
    /** 在追：官方追更页（P1 GM-026）；P0 以 rcmd feed 占位，保留数据源。 */
    public static final int PAGE_FOLLOW = 1;
    /** 精选：官方分区 sections（P1 GM-027/028）；P0 以 popular feed 占位。 */
    public static final int PAGE_JX = 2;
    /** 推荐：官方单列行卡 feed（346x91 垂直滚动）；冷启动默认选中页。 */
    public static final int PAGE_RCMD = 3;
    /** 热门/影视：6 列网格 feed（现有数据源）。 */
    public static final int PAGE_POPULAR = 4;
    /** PGC 分类：番剧/国创/电影/纪录片/动画/TV专享（seasonType 参数化）。 */
    public static final int PAGE_PGC = 5;
    /** 动态推广位（官方「蓝色星球3」槽位）：P0 以 rcmd feed 占位。 */
    public static final int PAGE_PROMO = 6;
    /** 频道：官方 chip 行（P1 GM-028）；P0 以 popular feed 占位。 */
    public static final int PAGE_CHANNEL = 7;

    /** 12 个文字 tab 默认顺序 = 官方 2026-12-08 实测（资源缺失/数量不符时兜底）。 */
    private static final String[] DEFAULT_TITLES = {
            "在追", "精选", "推荐", "影视", "动画", "TV专享",
            "蓝色星球3", "频道", "番剧", "国创", "电影", "纪录片"};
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

    /** 推广位文字 tab（蓝色星球3）在最终列表中的索引：0图片 + 在追 + 1图片 → 3+(6-1)=8。 */
    private static final int PROMO_TAB_INDEX = 8;

    private HomeTabs() {
    }

    /**
     * 加载官方当前态 14 项 CategoryMeta：图片 tab 固定位 0（首页）/2（推广位
     * 「蓝色星球3」banner），12 个文字 tab 文案取资源 {@code home_tab_titles}
     * （可被覆盖），资源缺失或数量不符回退官方默认顺序。
     */
    public static List<CategoryMeta> load(Context context) {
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
        List<CategoryMeta> tabs = new ArrayList<>(14);
        // 位 0：首页图片 tab（banner 图、不可聚焦；点击 → 首页组合页）
        tabs.add(CategoryMeta.image("首页",
                R.drawable.img_tab_home_banner, PAGE_HOME, 0));
        // 位 1：在追（文字）
        tabs.add(CategoryMeta.text(titles[0], DEFAULT_PAGES[0], DEFAULT_PGC_TYPES[0]));
        // 位 2：推广位图片 tab「蓝色星球3」banner（不可聚焦；点击 → 动态推广文字 tab）
        tabs.add(CategoryMeta.image("蓝色星球3", R.drawable.img_tab_promo_blueplanet,
                PAGE_PROMO, PROMO_TAB_INDEX));
        // 位 3..13：其余文字 tab
        for (int i = 1; i < titles.length; i++) {
            tabs.add(CategoryMeta.text(titles[i], DEFAULT_PAGES[i], DEFAULT_PGC_TYPES[i]));
        }
        return tabs;
    }

    /** 冷启动默认选中 tab 索引 = 推荐（官方 red_line@383,104 停在推荐，GM 复审⑦）。 */
    public static int defaultSelectedIndex(List<CategoryMeta> tabs) {
        for (int i = 0; i < tabs.size(); i++) {
            if (tabs.get(i).page == PAGE_RCMD) {
                return i;
            }
        }
        return 0;
    }
}