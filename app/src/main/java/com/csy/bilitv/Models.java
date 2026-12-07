package com.csy.bilitv;

import java.util.List;

/**
 * Gson 数据模型：对应 B 站公开 API 响应结构（勘察见 api-recon/API.md）。
 * 字段名与接口 JSON 一致，直接反序列化。
 */
public final class Models {

    private Models() {
    }

    /** 通用响应信封：code==0 为成功，否则 message 为原因。 */
    public static class Envelope<T> {
        public int code;
        public String message;
        public T data;
    }

    public static class Owner {
        public long mid;
        public String name;
    }

    public static class Stat {
        public long view;
        public long danmaku;
    }

    /** popular / rcmd 列表卡片（两接口卡片字段同构，rcmd 额外自带 cid）。 */
    public static class VideoCard {
        public String bvid;
        public long cid;
        public String pic;
        public String title;
        public long duration; // 秒
        public Owner owner;
        public Stat stat;
    }

    /** popular（热门）接口 data。 */
    public static class PopularData {
        public List<VideoCard> list;
    }

    /** rcmd（推荐）接口 data：卡片在 item 字段。 */
    public static class RcmdData {
        public List<VideoCard> item;
    }

    public static class Page {
        public int page;
        public long cid;
        public String part;
        public long duration;
    }

    /** view（详情）接口 data：cid 优先取顶层，缺失时取 pages[0].cid。 */
    public static class ViewData {
        public String bvid;
        public String title;
        public String desc;
        public String pic;
        public Owner owner;
        public long cid;
        public long duration; // 秒（整片；分段视频也可用 pages[0].duration 兜底）
        public List<Page> pages;
    }

    public static class Durl {
        public long size;
        public long len;
        public String url;
        public List<String> backup_url;
    }

    /** playurl 接口 data：匿名 fnval=1 走 durl（≤720P MP4 混流）；会员 fnval=4048 走 dash。 */
    public static class PlayurlData {
        public List<Durl> durl;
        public int quality;
        public List<Integer> accept_quality;
        public Dash dash;
        /** pgc（会员专享）接口专用：1=仅试看。 */
        public int is_preview;
    }

    // ---------------------------------------------------------------- DASH（fnval=4048）

    /**
     * DASH 视频/音频轨。注意：playurl 实际响应字段为 snake_case
     * （base_url/backup_url/codecid/codecs），backup_url 是数组；
     * 同响应里还有 camelCase 重复键（baseUrl 等），取值用 snake_case 即可。
     */
    public static class DashVideo {
        public int id;          // 对应 qn：16/32/64/80/112/116/120
        public int codecid;     // 7=avc1(H.264) 12/13=HEVC 16=AV1
        public String codecs;   // 如 "avc1.640033" / "hvc1.*" / "av01.*"
        public String base_url;
        public List<String> backup_url;
        public long bandwidth;
    }

    public static class DashAudio {
        public int id;          // 30216(~66k)/30232(~103k)/30280(~169k)
        public int codecid;
        public String codecs;   // 如 "mp4a.40.2"(AAC)
        public String base_url;
        public List<String> backup_url;
        public long bandwidth;
    }

    public static class Dash {
        public List<DashVideo> video;
        public List<DashAudio> audio;
    }

    // ---------------------------------------------------------------- 登录 / nav

    /** nav 接口 data：isLogin/uname/face/vipStatus/vipType/vipDueDate(毫秒)。 */
    public static class NavData {
        public boolean isLogin;
        public long mid;
        public String uname;
        public String face;
        public int vipStatus;
        public int vipType;
        public long vipDueDate;
    }

    /** 二维码生成 data：url（扫码页）+ qrcode_key。 */
    public static class QrCode {
        public String url;
        public String qrcode_key;
    }

    /** 二维码轮询 data：code 86101未扫码/86090已扫码待确认/86038已失效/0成功。 */
    public static class QrPollData {
        public int code;
        public String message;
        public String url;
        public String refresh_token;
    }

    /** 二维码轮询结果（含成功时的 Set-Cookie 头，登录凭据在其中）。 */
    public static class QrPollResult {
        public int code;
        public String message;
        public java.util.List<String> setCookies;
    }

    // ---------------------------------------------------------------- pgc（会员专享）

    /** pgc/player/web/playurl 响应信封：业务数据在 result 字段（非 data）。 */
    public static class PgcEnvelope<T> {
        public int code;
        public String message;
        public T result;
    }

    /** search/type 单条结果：title 含 &lt;em class="keyword"&gt; 标签，展示前需去标签。 */
    public static class SearchResult {
        public String type; // "video" 等
        public String bvid;
        public String title;
        public String author;
        public String pic;
        public long play;
        public String duration; // "12:34" 或 "1:02:33"
    }

    /** search/type 接口 data。 */
    public static class SearchData {
        public List<SearchResult> result;
        public int page;
        public int numPages;
        public int numResults;
    }

    // ---------------------------------------------------------------- 评论（/x/v2/reply）

    /** /x/v2/reply 与 /x/v2/reply/reply 的 data：page 分页信息 + replies 评论数组。 */
    public static class CommentData {
        public CommentPageInfo page;
        public List<CommentItem> replies;
        /** UP 主置顶评论（可能为 null）。 */
        public CommentItem upper;
        /** 热门评论（可能为 null）。 */
        public CommentItem top;
    }

    public static class CommentPageInfo {
        /** 当前页码（从 1 起）。 */
        public int num;
        public int size;
        /** 总评论数。 */
        public long count;
        public long acount;
    }

    /**
     * 评论分页结果（客户端组装，非接口直接返回）。
     * hasMore = num*size < count；匿名态实测首页仅 3 条且 pn≥2 为空，
     * 完整分页需登录 Cookie（BiliClient 已自动携带）。
     */
    public static class CommentPage {
        public final List<CommentItem> items;
        public final int page;
        public final boolean hasMore;
        /** 总评论数（接口 page.count；无 page 信息时为 0）。 */
        public final long total;

        public CommentPage(List<CommentItem> items, int page, boolean hasMore, long total) {
            this.items = items == null ? java.util.Collections.<CommentItem>emptyList() : items;
            this.page = page;
            this.hasMore = hasMore;
            this.total = total;
        }
    }

    // ---------------------------------------------------------------- PGC（番剧/电影/纪录片/国创/电视剧）

    /**
     * pgc/season/index/result 的 data。
     * ⚠️ 无 page 键：翻页用 has_next + total（season_type：1=番剧 2=电影 3=纪录片 4=国创 5=电视剧）。
     */
    public static class PgcSeasonListData {
        /** 是否有下一页：实测为数字 0/1（非布尔）。 */
        public int has_next;
        public List<Season> list;
        public int num;
        public int size;
        public long total;
    }

    /**
     * pgc/view/web/season 的 result（⚠️ 业务数据在 result 键，data 为空）。
     * episodes[].cid 供弹幕 seg.so；episodes[].id（ep_id）供 fetchPgcPlayUrl。
     */
    public static class PgcSeasonDetail {
        public long season_id;
        public long media_id;
        public String season_title;
        public int status;
        /** 地区：实测为对象数组 [{id, name}]。 */
        public List<Area> areas;
        public List<String> styles;
        public List<Episode> episodes;
        /** 最新一话速览。 */
        public NewEp new_ep;
        /** 区评（一句话简介）。 */
        public String evaluate;
        public String link;

        public static class Area {
            public long id;
            public String name;
        }

        public static class NewEp {
            public long id;
            public String title;
            public String desc;
            public int is_new;
        }
    }
}