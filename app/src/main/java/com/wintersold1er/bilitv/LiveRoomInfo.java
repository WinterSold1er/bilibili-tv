package com.wintersold1er.bilitv;

/**
 * 直播房间详情（api.live.bilibili.com/room/v1/Room/get_info 的 data）。
 * ⚠️ 字段名是 room_id（与列表项 LiveRoom.roomid 不同）；room_id 也接受短号 short_id。
 * 实测 data 无 uname/face/cover 键（头像是主播侧数据，封面用 user_cover/keyframe）；
 * live_time 是格式化时间字符串（如 "2026-12-07 10:45:28"），tags 是逗号分隔字符串。
 */
public class LiveRoomInfo {

    public long room_id;
    public long uid;
    public String title;
    /** 在线人气。 */
    public long online;
    /** 关注度。 */
    public long attention;
    /** 1=直播中 0=未开播 2=轮播。 */
    public int live_status;
    public String area_name;
    public String parent_area_name;
    public long short_id;
    public String description;
    /** 开播时间（格式化字符串，实测非 unix 秒）。 */
    public String live_time;
    public String user_cover;
    public String keyframe;
    /** 分区标签：逗号分隔字符串（如 "舞蹈,二次元,COS"）。 */
    public String tags;
    public int pk_status;

    public boolean isLive() {
        return live_status == 1;
    }
}