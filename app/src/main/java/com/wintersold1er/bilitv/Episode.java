package com.wintersold1er.bilitv;

import com.google.gson.JsonElement;

/**
 * PGC 剧集（pgc/view/web/season 的 result.episodes[] 元素）。
 * 用途：{@link #id}（ep_id）→ BiliClient.fetchPgcPlayUrl 取播放地址；
 * {@link #cid} → 弹幕 seg.so（loadDanmaku）；badge 实测可能为空串（免费）
 * 或 {"label":"会员"} 对象，统一走 {@link #badgeLabel()}。
 */
public class Episode {

    /** ep_id（playurl 用）。 */
    public long id;
    /** 视频 cid（弹幕 seg.so 用）。 */
    public long cid;
    /**
     * 视频 aid（弹幕 seg.so 用，与 cid 配对）。实测主 episodes[] 与 section 集
     * 均含此字段（impl-pgc-sections P1-3：PGC 弹幕此前从不加载——scheduleDanmakuLoad
     * 首行 epId>0 直接 return 且无 aid 来源；补齐本字段后 PGC 路径以 aid+cid 正常
     * 加载弹幕，切集/切季随新集重载）。Gson 按字段名自动映射，BiliClient 零改动。
     */
    public long aid;
    public String title;
    public String long_title;
    /** 角标：空串=免费；对象形状取 label（如"会员"）。 */
    public JsonElement badge;
    /** 时长，单位毫秒（实测 2938060 ≈ 49 分钟）。 */
    public long duration;
    public int status;
    /** 发布时间 unix 秒。 */
    public long pub_time;
    /**
     * 分区类型（实测字段 section_type）：0=正片；2=花絮（官方 BangumiUniformEpisode
     * ANTHOLOGY_TYPE=1 / HIGHLIGHTS_TYPE=2 同惯例）。花絮 tab 的 section 集据此分组。
     */
    public int section_type;
    /** 本集封面（实测字段 cover；花絮/系列项封面展示用，Glide 消费前 http→https 归一）。 */
    public String cover;

    public String badgeLabel() {
        return BadgeText.of(badge);
    }

    /** 是否付费/会员集（badge 非空）。 */
    public boolean isPaid() {
        return !badgeLabel().isEmpty();
    }
}