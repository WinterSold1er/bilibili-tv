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
    public String title;
    public String long_title;
    /** 角标：空串=免费；对象形状取 label（如"会员"）。 */
    public JsonElement badge;
    /** 时长，单位毫秒（实测 2938060 ≈ 49 分钟）。 */
    public long duration;
    public int status;
    /** 发布时间 unix 秒。 */
    public long pub_time;

    public String badgeLabel() {
        return BadgeText.of(badge);
    }

    /** 是否付费/会员集（badge 非空）。 */
    public boolean isPaid() {
        return !badgeLabel().isEmpty();
    }
}