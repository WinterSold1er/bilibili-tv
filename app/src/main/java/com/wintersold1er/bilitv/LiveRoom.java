package com.wintersold1er.bilitv;

/**
 * 直播房间列表项（api.live.bilibili.com/room/v1/area/getRoomList data[] 元素）。
 * ⚠️ 字段名是 roomid（不是 room_id！），与房间详情接口 LiveRoomInfo 不同。
 * data 直接是数组（不是 {list:[...]}），每页 20 条。
 */
public class LiveRoom {

    /** 房间号。 */
    public long roomid;
    public long uid;
    public String uname;
    public String face;
    /** 房间封面。 */
    public String cover;
    public String user_cover;
    public String title;
    public String area_name;
    public String area_v2_name;
    public String parent_name;
    /** 在线人气。 */
    public long online;
    public String link;
    /** 1=直播中；该字段可能不返回（实测部分响应缺失）。 */
    public Integer live_status;
    // ⚠️ 无 live_ext：官方 AutoPlayCard.live_ext（chat_title / popularity_text）
    // 仅属搜索结果卡片 JSON（SearchActivity.mapTvCard 解析并经 Intent extras
    // 透传），area/getRoomList 实测响应无此键——不得挂到本 DTO 上。
}