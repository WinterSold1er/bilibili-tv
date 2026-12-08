package com.wintersold1er.bilitv;

import com.google.gson.JsonElement;

/**
 * PGC 分区列表项（pgc/season/index/result 的 data.list[] 元素）。
 * season_type 实测含义：1=番剧 2=电影 3=纪录片 4=国创 5=电视剧（6 无效，7=特殊活动）。
 * 该接口 data 无 page 键，翻页用 has_next + total。
 */
public class Season {

    public long season_id;
    public long media_id;
    public String title;
    public String cover;
    /**
     * 角标：列表项实测为字符串（如"大会员"/"限定"）；
     * 用 JsonElement 保留形状，展示文案统一走 {@link #badgeLabel()}。
     */
    public JsonElement badge;
    public int badge_type;
    /**
     * 角标信息（gaps4-p1 G-12）：官方 fl_tags 标签 chips 的数据源
     * （列表接口实测含 badge_info {bg_color, text}，如出品/大会员）。
     */
    public BadgeInfo badge_info;

    public static class BadgeInfo {
        public String bg_color;
        public String text;
    }
    /** 首话信息（ep_id + 封面）。 */
    public FirstEp first_ep;
    /** 如"更新至第X话"/"全13话"。 */
    public String index_show;
    /** 1=已完结。 */
    public int is_finish;
    public String link;
    /** 排序值：实测为字符串（常为 ""），用 String 兼容数字/字符串两种形态。 */
    public String order;
    /** 评分：实测为字符串（如 "9.7"），展示用 {@link #scoreValue()}。 */
    public String score;
    public int season_status;
    public int season_type;
    public String subTitle;

    public static class FirstEp {
        public long ep_id;
        public String cover;
    }

    /** 评分数值：无法解析（空串/非数字）时返回 0。 */
    public double scoreValue() {
        if (score == null || score.trim().isEmpty()) {
            return 0;
        }
        try {
            return Double.parseDouble(score.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** 角标文案：字符串形状原样返回；对象形状取 label/text；无角标返回 ""。 */
    public String badgeLabel() {
        return BadgeText.of(badge);
    }
}