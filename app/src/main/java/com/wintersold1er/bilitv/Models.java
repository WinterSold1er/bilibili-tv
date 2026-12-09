package com.wintersold1er.bilitv;

import com.google.gson.annotations.SerializedName;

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
        /** 首页服务端驱动角标（rcmd_reason，官方 BadgeView cornerText 语义数据源）。
         *  接口不返回 → null → 角标 GONE（严禁硬编码文案），详见 {@link RcmdReason}。 */
        @SerializedName("rcmd_reason")
        public RcmdReason rcmdReason;
    }

    /**
     * 首页 rcmd/popular 服务端驱动角标（rcmd_reason）。⚠️ web 接口实测（2026-12，
     * 匿名 + buvid3 各复测）键口径与官方 TV BadgeContent（corner_text/corner_image/…）
     * 不同，不能复用 {@link SearchBadge}，两接口分述：
     * <ul>
     *   <li>popular：data.list[].rcmd_reason = {content, corner_mark} 恒在；
     *       content=角标文案（实测 7/20 非空，如「百万播放」「6万点赞」「人气飙升」）；
     *       corner_mark 实测 0/1，与 content 是否非空无相关性，显示判定不使用。</li>
     *   <li>rcmd：data.item[].rcmd_reason = {content?, reason_type}——匿名全 null，
     *       带 buvid3 Cookie 才返回（实测 18/20 非 null、4/20 content 非空，
     *       reason_type=3）；故 BiliClient.fetchRcmd 必须携带 buvid3（同 search()）。</li>
     * </ul>
     * 两接口普通视频卡均不返回角标图片/颜色/bold → 图片角标恒 GONE，
     * bold 无数据源（绑定按缺省字重），背景色回退半透明黑。
     * ⚠️ 文案 100% 服务端驱动：接口不返回 content 就不显示，严禁客户端硬编码
     * 「会员/付费」等文案。
     */
    public static class RcmdReason {
        /** 角标文案（服务端驱动；空/null → 角标 GONE）。 */
        public String content;
        /** popular 实测 0/1（rcmd 无此键 → null）。独立标志位，显示判定不使用。 */
        @SerializedName("corner_mark")
        public Integer cornerMark;
        /** rcmd 实测原因类型编号（popular 无此键 → null）。显示判定不使用。 */
        @SerializedName("reason_type")
        public Integer reasonType;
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

    /**
     * 服务端驱动角标（FAIL#7；官方 TV 端 BadgeView/CornermarkView 语义）：封面左上角
     * 圆角小标签，文字型 = corner_text + badge_color 背景，图片型 = corner_image。
     * JSON 键为官方 BadgeContent 口径（corner_text/corner_image/badge_type/
     * badge_color/badge_color_night/bold）。⚠️ 文案 100% 服务端驱动：接口不返回
     * 就不显示，严禁客户端硬编码「会员专享/付费」等文案。
     * web search/type 实测（匿名 120+ 样例，2026-12）：无嵌套 badge 对象，逐条仅
     * 平面 corner 字符串（实测多为空）→ 搜索页解析以 corner 作 cornerText 兜底。
     */
    public static class SearchBadge {
        @SerializedName("corner_text")
        public String cornerText;
        @SerializedName("corner_image")
        public String cornerImage;
        @SerializedName("badge_type")
        public Integer badgeType;
        @SerializedName("badge_color")
        public String badgeColor;
        @SerializedName("badge_color_night")
        public String badgeColorNight;
        public Boolean bold;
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
        /** 官方角标嵌套对象（官方 TV 接口 BadgeContent 口径；web search/type 实测无此键 → null）。 */
        @SerializedName("badge")
        public SearchBadge badge;
        /** web search/type 实测平面角标字符串（服务端驱动；匿名实测多为空 → 不显示角标）。 */
        public String corner;
    }

    /** search/type 接口 data。 */
    public static class SearchData {
        public List<SearchResult> result;
        public int page;
        public int numPages;
        public int numResults;
        /** 搜索推荐词（官方 TV 接口 sug_keyword / web 接口 suggest_keyword）：
         *  搜索页「猜你想搜」列数据源（复审⑧）。 */
        @SerializedName("suggest_keyword")
        public String suggestKeyword;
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
    /**
     * pgc/season/rank/list 的 data（gaps4-p1 G-12 榜单标签数据源）：
     * 分区榜单列表，rank 为 1 起榜位；note 为服务端排名说明（非榜单名）。
     */
    public static class PgcRankData {
        public List<RankItem> list;
        public String note;
        public int season_type;

        public static class RankItem {
            public long season_id;
            public String title;
            public int rank;
            /** 封面（fix-rank-cover 实测三分区榜单全项在，形如
             *  http://i0.hdslb.com/bfs/bangumi/image/….png；消费侧经
             *  PgcAdapter.normalizeCoverUrl 归一 https 后交 Glide）。 */
            public String cover;
        }
    }

    public static class PgcSeasonDetail {
        public long season_id;
        public long media_id;
        public String season_title;
        public int status;
        /**
         * 内容类型（实测响应字段 type；与 PGC 分区 season_type 同惯例：
         * 1=番剧 2=电影 3=纪录片 4=国创 5=电视剧；2026-12-09 实测核对：电影季
         * season_id=317366 type=2、番剧季 season_id=5493 type=1）。追番项文案
         * 区分数据源：电影/电视剧→「追剧/已追剧」，其余（番剧/纪录片/国创/未知）
         * →「追番/已追番」（官方在追 tab 追番/追剧同词汇口径，见 strings_player.xml
         * 追番段；PlayerActivity.followActionWord/updateFollowLabel）。
         */
        public int type;
        /** 地区：实测为对象数组 [{id, name}]。 */
        public List<Area> areas;
        public List<String> styles;
        public List<Episode> episodes;
        /** 最新一话速览。 */
        public NewEp new_ep;
        /** 区评（一句话简介）。 */
        public String evaluate;
        public String link;
        /**
         * 区评分（OGV「视频简介」浮层 score_text 数据源）：实测 /pgc/view/web/season
         * 响应字段 rating{score:double, count:int}；未评分季该对象为 null。
         * Gson 按字段名自动映射（fetchPgcSeasonDetail 直接反序列化本类），
         * BiliClient 零改动。
         */
        public Rating rating;
        /** 封面图 URL（实测响应字段 cover；官方浮层 cover_icon 同语义）。 */
        public String cover;
        /** 副标题文案（实测响应字段 subtitle，如「已观看187.8万次」）。 */
        public String subtitle;
        /**
         * 当前登录用户的追番状态（实测响应字段 user_status；2026-12-09 匿名核对：
         * 含 follow/follow_status/login/pay/…，匿名时 login=0、follow=0）。追番
         * 开关的初始状态 + 写成功判定数据源（BiliClient.tvFollowBangumi：TV 写
         * /x/tv/follow/add|delete code=0 后重读本字段，follow 真的翻转才计成功
         * ——web 族 /pgc/web/follow/* 恒 code=0 假成功已回滚，note #499/#501）：
         * follow=1 →「已追番」，否则「追番」；字段缺失（userStatus=null，如接口
         * 异常）时调用方保持「未知」态按未追展示，不误报已追。
         * ⚠️ JSON 键为 snake_case user_status，而本字段沿用调用方（PlayerActivity）
         * 已引用的 camelCase 名 userStatus，默认 new Gson() 按字段名精确匹配映射不上
         * → 必须显式 @SerializedName("user_status")（audit #495 REJECT 项：缺此注解
         * 时该字段恒 null、followState 恒 -1，已追番永远显示「追番」）。
         */
        @SerializedName("user_status")
        public UserStatus userStatus;

        public static class Area {
            public long id;
            public String name;
        }

        /** user_status：季详情用户态（追番开关数据源；实测字段名见 PgcSeasonDetail.userStatus）。 */
        public static class UserStatus {
            /** 是否已追番：0=未追，1=已追（/x/tv/follow/add|delete 写后的目标核验态）。 */
            public int follow;
            /** 追番状态伴随字段（实测与 follow 同 0/1 语义，保留供核对）。 */
            public int follow_status;
            /** 当前登录态：0=匿名（匿名时 follow 恒 0；写后核验读到 login=0 走重登提示）。 */
            public int login;
        }

        /** 区评：实测字段 rating{score,count}（score 如 9.7；count 为评价人数）。 */
        public static class Rating {
            public double score;
            public int count;
        }

        public static class NewEp {
            public long id;
            public String title;
            public String desc;
            public int is_new;
        }
    }

    // ---------------------------------------------------------------- 收藏夹（fav-history-spec/API.md §2 实测）

    /**
     * 收藏夹条目（folder/created/list-all 的 data.list[]）。
     * 注意：id 是长 fid——内容接口 resource/list 的 media_id 必须用 id；
     * fid 是短 fid，两者不同，勿混用（API.md §2.1）。
     */
    public static class FavFolder {
        public long id;
        public long fid;
        public String title;
        public int media_count;
        public int attr;
        public long mid;
    }

    /** list-all 的 data：匿名/坏 Cookie 时 code:0 但 data:{}（list 为 null），调用方必须判空。 */
    public static class FavFoldersData {
        public List<FavFolder> list;
    }

    public static class FavUpper {
        public long mid;
        public String name;
        public String face;
    }

    /** 收藏夹内稿件（resource/list 的 data.medias[]）。 */
    public static class FavMedia {
        public String bvid;
        public String title;
        public String cover;
        public String intro;
        public int duration;      // 秒
        public long fav_time;     // 秒级时间戳
        public FavUpper upper;
    }

    /** resource/list 的 data：has_more=true 则 pn+1 继续。 */
    public static class FavListData {
        public List<FavMedia> medias;
        public boolean has_more;
    }

    // ---------------------------------------------------------------- 观看历史（fav-history-spec/API.md §3 实测）

    /** 历史条目的播放引用：bvid/cid 在 history 子对象里（list 顶层没有 bvid）。 */
    public static class HistoryRef {
        public long oid;          // archive=avid（即 aid）
        public String bvid;
        /** cid 必须 long：线上实测出现 43127736218（超 int 上限），sample 里是 int 会误导。 */
        public long cid;
        public int page;
        public String part;
        public String business;   // archive/pgc/live/article/…
    }

    /** 历史条目（history/cursor 的 data.list[]，type=archive 只出稿件）。 */
    public static class HistoryItem {
        public String title;
        public String cover;
        public long duration;     // 秒；非视频条目为 0
        public long progress;     // 已观看秒数 → 续播点
        public long view_at;      // 最近观看（秒级时间戳）
        public long author_mid;
        public String author_name;
        public int is_fav;
        public int is_finish;
        public HistoryRef history;
        public List<String> covers;  // 封面兜底（视频条目一般不用）
    }

    /** 历史游标：翻页追加 &max=&view_at=&business=；接口无 has_more，list 空即终止。 */
    public static class HistoryCursor {
        public long max;
        public long view_at;
        public String business;
        public int ps;
    }

    public static class HistoryData {
        public List<HistoryItem> list;
        public HistoryCursor cursor;
    }
}