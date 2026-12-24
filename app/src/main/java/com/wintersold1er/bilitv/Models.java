package com.wintersold1er.bilitv;

import com.google.gson.JsonElement;
import com.google.gson.annotations.SerializedName;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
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

    /**
     * 官方 AutoPlayCard.live_ext（{@code @JSONField(name="live_ext")}，
     * smali/com/xiaodianshi/tv/yst/api/AutoPlayCard.smali:610-612）内嵌的
     * {@link LiveExt}（smali/com/xiaodianshi/tv/yst/api/LiveExt.smali）：
     * {@code chat_title}（:53-56）/ {@code popularity_text}（:125-128）。
     * 官方 NormalLiveActivity 经 {@code AutoPlayCard.getLiveExt()} 取用
     * （smali_classes5/.../NormalLiveActivity.smali 多处）。
     *
     * <p>⚠️ 仅属卡片（AutoPlayCard）JSON：实测 {@code area/getRoomList}
     * （live_roomlist.json / 2026-12 匿名探针）与 {@code Room/get_info}
     * （live_room_info.json、API-EXTRA.md §3.2 字段清单）均无 live_ext /
     * chat_title / popularity_text——不得把这两个字段声明挂到
     * {@link LiveRoomInfo}（get_info data）或 {@link LiveRoom}（getRoomList）
     * 上。唯一解析方 SearchActivity.mapTvCard（搜索直播卡），经 Intent
     * extras 透传给 PlayerActivity；卡片无 live_ext 时字段为 null，
     * PlayerActivity 走本地保底。</p>
     */
    public static class LiveExt {
        @SerializedName("chat_title")
        public String chat_title;
        @SerializedName("popularity_text")
        public String popularity_text;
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
        /** TV /x/tv/playurl 专有片头/片尾分段（UGC 恒 null；PGC 部分集有值）。web playurl 缺键为 null 无害。 */
        public Clip clip;
    }

    /**
     * TV playurl clip 分段点（官方 ClipPoint）：start/end 单位<b>秒</b>（qn3 seek
     * {@code end*1000}、pos/1000 对比已证实）。clip_type 1=OP 片头 / 2=ED 片尾；
     * clipType 为服务端字符串形态（"CLIP_TYPE_OP" 等），仅展示/日志用，判定以
     * clip_type 为准。tv_toast=预警提示、tv_toast_done=跳过后提示；toastText
     * 官方 qn3 从不消费（仅保留解析）。
     */
    public static class ClipPoint {
        public int start;
        public int end;
        public String toastText;
        public String clipType;
        public String tv_toast;
        public int clip_type;
        public String tv_toast_done;
    }

    /**
     * TV playurl clip 容器（官方 Clip）：{@code switch} 为<b>服务端</b>开关标志
     * （非用户偏好；用户开关为 Prefs SkipTitlesAndEndings）。{@code switch} 是
     * Java 关键字，用 {@link SerializedName} 映射；缺失时 Gson 默认 false。
     * clip_list_info 缺失时为 null，{@link ClipSkipLogic#sanitize} 归一为空列表。
     */
    public static class Clip {
        @SerializedName("switch")
        public boolean serverSwitch;
        public List<ClipPoint> clip_list_info;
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
         * 区评分：实测 /pgc/view/web/season 响应字段 rating{score:double, count:int}
         * （与 PlayerInfoClient 顶栏评分同源）；未评分季该对象为 null。
         * ⚠️ 当前无 Java 消费方（原 OGV「视频简介」浮层已按 type=56 决策整体移除）。
         * Gson 按字段名自动映射（fetchPgcSeasonDetail 直接反序列化本类），
         * BiliClient 零改动；字段保留供数据映射/后续服务端菜单接入。
         */
        public Rating rating;
        /** 封面图 URL（实测响应字段 cover；当前无 Java 消费方，保留数据映射）。 */
        public String cover;
        /** 副标题文案（实测响应字段 subtitle，如「已观看187.8万次」；当前无 Java 消费方，保留数据映射）。 */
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

        /**
         * 系列信息（实测响应字段 series{series_id, series_title, display_type}）。
         * 系列 tab 的系列名展示数据源（如「鬼灭之刃」「城市猎人」）。Gson 按字段名
         * 自动映射，BiliClient 零改动（impl-pgc-sections P0-1）。
         */
        public Series series;
        /**
         * 同系列全部季列表（实测响应字段 seasons[]，含当前季；每季带
         * season_id/season_title/cover/badge/new_ep）。系列 tab 数据源：点击某季
         * 带新 season_id 重入播放（PlayerActivity.switchToSeason）。
         */
        public List<DetailSeason> seasons;
        /**
         * 花絮分区组（实测响应字段 section[]；无花絮时该键为 null）。花絮 tab
         * 数据源：每组带 title（如「PV＆其他」）+ episodes[]（与主 episodes 同形状，
         * 含 id=ep_id/aid/cid/cover/section_type）。
         */
        public List<Section> section;

        public static class Area {
            public long id;
            public String name;
        }

        /** 系列（实测字段 series；见 PgcSeasonDetail.series）。 */
        public static class Series {
            public long series_id;
            public String series_title;
            public int display_type;
        }

        /**
         * 系列 tab 的季项（实测 seasons[] 元素）。⚠️ 与分区列表项 {@link Season}
         * 形状不同（本类 season_title/new_ep，Season 为 title/first_ep），勿复用。
         */
        public static class DetailSeason {
            public long season_id;
            public String season_title;
            public String cover;
            /** 角标：实测为字符串（"大会员"/""），经 {@link #badgeLabel()} 归一。 */
            public JsonElement badge;
            public int badge_type;
            public int season_type;
            public long media_id;
            /** 最新一话速览（index_show 如「全13话」）。 */
            public SeasonNewEp new_ep;

            public static class SeasonNewEp {
                public long id;
                public String cover;
                public String index_show;
            }

            /** 角标文案：字符串原样、对象取 label/text、无角标 ""。 */
            public String badgeLabel() {
                return BadgeText.of(badge);
            }
        }

        /**
         * 花絮分区组（实测 section[] 元素；见 PgcSeasonDetail.section）。
         * type 实测 2=花絮（官方 ANTHOLOGY_TYPE=1 / HIGHLIGHTS_TYPE=2 同惯例）。
         */
        public static class Section {
            public long id;
            public String title;
            public int type;
            public int type2;
            /** 组内集（与主 episodes[] 同形状：id=ep_id、含 aid/cid/cover/section_type）。 */
            public List<Episode> episodes;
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
        /**
         * 内容类型（bilibili-API-collect fav/list.md 实测）：2=视频稿件 / 12=音频 /
         * 21=视频合集。音频与视频合集无 bvid（id 分别为 auid/合集 id），播放器亦无
         * 对应分支——HistFavBase.playFav 按此字段给不可播条目分型 toast。
         * 字段缺失时 Gson 置 0（按未知类型兜底提示）。
         */
        public int type;
        /** 失效标记：0=正常 / 9=up 主自己删除 / 1=其他原因删除（fav/list.md 同源）。 */
        public int attr;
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
        /**
         * 剧集 epid（仅 PGC 条目有）：bilibili-API-collect history&toview 实测样例
         * {@code "history":{"oid":370908663,"epid":326789,"bvid":"","cid":199204975,
         * "business":"pgc"}} —— PGC 条目 bvid 恒空、epid 是唯一播放引用
         * （PlayerActivity PGC 分支以 epId>0 为判据）。字段缺失时 Gson 置 0，
         * 调用方须按 <=0 =「无剧集信息」处理，不得回退 VOD 路径。
         */
        public long epid;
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
        public long progress;     // 已观看秒数 → 续播点（PGC 条目亦为该集已看秒数）
        public long view_at;      // 最近观看（秒级时间戳）
        public long author_mid;
        public String author_name;
        public int is_fav;
        public int is_finish;
        /**
         * 条目目标 id（data.list[] 顶层 kid）：archive=稿件 avid / pgc=剧集 ssid /
         * live=直播间 id / article=文章 cvid / article-list=文集 rlid
         * （bilibili-API-collect 实测：样例 pgc 条目 kid=26193 与 uri
         * ".../bangumi/play/ss26193" 一致，删除接口 kid 格式为 pgc_{剧集ssid}）。
         * pgc 时即季编号 → PlayerActivity.EXTRA_SEASON_ID（选集面板数据源）；
         * 缺失时 Gson 置 0，调用方按 <=0 = 无季信息处理（面板空态）。
         */
        public long kid;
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

    // ---------------------------------------------------------------- 观看进度同步（/x/v2/history，api-probe 2026-12 实测）

    /**
     * /x/v2/history 列表条目：扁平结构（aid/bvid/cid/progress 顶层直出），
     * 与 history/cursor 端点的嵌套 history 子对象（{@link HistoryRef}）不同。
     * 进度同步只需最小字段，其余（title/cover/covers 等）不建模。
     */
    public static class HistoryV2Item {
        public long aid;
        public String bvid;
        /**
         * fix-resume-multi-p（D2）：⚠️ 多 P 视频时顶层 cid 是 P1 的 cid（api-probe
         * 2026-12 实测），不是实际观看分 P 的 cid。分 P 进度匹配须用
         * {@link #page} 的 cid；仅当 page 缺失（老结构/单 P 条目）时才回退本字段。
         */
        public long cid;
        /**
         * fix-resume-multi-p（D2）：/x/v2/history 条目的 page 子对象（按响应结构
         * 最小建模，进度匹配只用其 cid 字段）。实测语义：page.cid=最后观看分 P 的
         * cid，progress 亦归属该分 P；顶层 cid=P1。老结构单 P 条目可能无 page——
         * 调用方（{@code BiliClient.parseHistoryProgress}）回退顶层 cid。
         */
        public Page page;
        public long progress;     // 已观看秒数 → 续播点（服务端多端同步；多 P 归属 page.cid 所指分 P）
        public long duration;     // 视频总时长（秒）
        public long view_at;      // 最近观看（秒级时间戳）
    }

    // ---------------------------------------------------------------- 个人中心（MainMyFragment / fragment_main_my_ex）

    /** /x/tv/account/myinfo data（官方 AccountInfo，getter @JSONField 名核实：
     *  face/name/level/mid/guest_name/vip{due_date/label/status/type}）。
     *  AccountInfo.smali:163-164(face)、:409-423(name/vip)；
     *  VipUserInfo.smali:195-266(due_date/label/status/type)。 */
    public static class AccountInfo {
        @SerializedName("face")
        public String face;
        @SerializedName("name")
        public String userName;
        public long mid;
        public int level;
        @SerializedName("guest_name")
        public String guestName;
        @SerializedName("vip")
        public VipUserInfo vipInfo;
        public static class VipUserInfo {
            /** 秒级时间戳（VipUserInfo.smali:195-197，getter getEndTime）。 */
            @SerializedName("due_date")
            public long dueDate;
            /** VipUserInfo$VipLabel：仅 path 字段（smali:37,104-119）。 */
            public VipLabel label;
            /** 1=有效期内（VIP_STATUS_WITHIN_DATE，VipUserInfo.smali:33）。 */
            public int status;
            public int type;
            public static class VipLabel {
                public String path;
            }
        }
    }

    /** /x/tv/personal_center data（官方 PersonalCenterBean 字段子集，
     *  @JSONField 名核实：settings/tip_dialog/version/style；SettingItem:
     *  subtitle；TipDialog: switch/confirm_schema；VersionBean: has_update）。 */
    public static class PersonalCenterData {
        @SerializedName("settings")
        public List<SettingItem> settings;
        @SerializedName("tip_dialog")
        public TipDialog tipDialog;
        @SerializedName("version")
        public VersionBean version;
        public Integer style;
        public static class SettingItem {
            public String label;
            public String title;
            public String icon;
            public String uri;
            @SerializedName("subtitle")
            public String subTitle;
            public int type;
        }
        public static class TipDialog {
            @SerializedName("switch")
            public boolean dialogSwitch;
            public String image;
            @SerializedName("confirm_schema")
            public String schema;
        }
        public static class VersionBean {
            @SerializedName("has_update")
            public boolean hasUpdate;
        }
    }

    /** /x/tv/user/combine data（官方 VipUserCombineInfo 字段子集，@JSONField 名核实：
     *  coupon_info/personal_card/vip_info；PersonalCard: assert/internal_link_id/
     *  order_icon_text/pic_url/vip_icon_text/vip_jump_url；VipInfo: overdue_time/
     *  pay_channel_id/pay_type/vip_type；AssetInfo: icon_text/jump_url/pop_num；
     *  CouponInfo: coupon_num）。 */
    public static class VipCombineData {
        @SerializedName("personal_card")
        public PersonalCard personalCard;
        @SerializedName("vip_info")
        public VipInfo vipInfo;
        @SerializedName("coupon_info")
        public CouponInfo couponInfo;
        public static class PersonalCard {
            @SerializedName("assert")
            public AssetInfo assetInfo;
            @SerializedName("internal_link_id")
            public String internalLinkId;
            public String logo;
            @SerializedName("order_icon_text")
            public String orderIconText;
            @SerializedName("pic_url")
            public String picUrl;
            public String title;
            @SerializedName("vip_icon_text")
            public String vipIconText;
            @SerializedName("vip_jump_url")
            public String vipJumpUrl;
        }
        public static class VipInfo {
            public long mid;
            @SerializedName("overdue_time")
            public long overdueTime;
            @SerializedName("pay_channel_id")
            public String payChannelId;
            @SerializedName("pay_type")
            public int payType;
            public int status;
            @SerializedName("vip_type")
            public int vipType;
        }
        public static class AssetInfo {
            @SerializedName("icon_text")
            public String iconText;
            @SerializedName("jump_url")
            public String jumpUrl;
            @SerializedName("pop_num")
            public int popNum;
        }
        public static class CouponInfo {
            @SerializedName("coupon_num")
            public String couponNum;
        }
    }

    /**
     * /x/tv/personal_center/help_self data（官方 HelpFeedbackData，
     * smali_classes5/.../feedback/data/HelpFeedbackData.smali：仅 {@code tabs}）。
     * 无 access_key 时是否需登录未证实——接口照调，失败/空走空态（见
     * {@link HelpFeedbackActivity}）。 */
    public static class HelpFeedbackData {
        public List<HelpTabPage> tabs;
    }

    /**
     * 帮助 Tab（官方 HelpTabPage，smali/.../feedback/data/HelpTabPage.smali）：
     * {@code id}/{@code name}/{@code type}（构造默认 -1）/ {@code ext} /
     * {@code list: List&lt;QuestionAnswer&gt;} 无 @JSONField（字段名即 JSON 名）；
     * {@code showContactService} 经 {@code @JSONField(name="show_entry")} 映射
     * （任务口径：映射 showContactService）。type 分派见
     * {@link HelpPageLogic#kindForType}（1 反馈 / 2 H5 / 3 客服 / 其余问答）。 */
    public static class HelpTabPage {
        // 官方构造默认 ""（HelpTabPage.smali:56-62），缺字段时 Gson 走无参构造保留 ""。
        public String id = "";
        public String name = "";
        public int type = -1;
        public FeedbackExt ext;
        public List<QuestionAnswer> list;
        @SerializedName("show_entry")
        public boolean showContactService;
    }

    /**
     * 问答条目（官方 QuestionAnswer，smali/.../feedback/data/QuestionAnswer.smali）：
     * {@code title}/{@code solution} 无 @JSONField；{@code images} 经
     * {@code @JSONField(name="imgs")}、{@code jumpInfo} 经
     * {@code @JSONField(name="jump_info")} 映射。 */
    public static class QuestionAnswer {
        // 官方构造默认 ""（QuestionAnswer.smali:44-51）。
        public String title = "";
        public String solution = "";
        @SerializedName("imgs")
        public List<String> images;
        @SerializedName("jump_info")
        public FeedJumpInfo jumpInfo;
    }

    /** QuestionAnswer.jump_info（官方 FeedJumpInfo：仅 {@code jump_schema}）。 */
    public static class FeedJumpInfo {
        @SerializedName("jump_schema")
        public String jumpScheme;
    }

    // ------------------------------------------------------------ 通知中心（Phase 2，code 14）
    // 官方 YstSecondaryApiService.fetchNotifications → GET /x/tv/message/list
    // 返回 GeneralResponse<NotificationsResponse>（smali_classes5/.../
    // YstSecondaryApiService.smali:fetchNotifications）。字段映射逐一取证于
    // smali/com/xiaodianshi/tv/yst/api/notification/*.smali（fastjson
    // @JSONField name）——⚠️ 列表键是 "list"（非 notifications）、已读全量键是
    // "has_read_all" int（非 all_read 布尔）、cursor_id 为 int（非 String）。

    /** 通知分页游标（官方 Cursor.smali）：{@code cursor_id}（@JSONField）、
     *  {@code ps} / {@code type} 无注解按字段名映射。首屏 cursor_id=0。 */
    public static class NotificationCursor {
        @SerializedName("cursor_id")
        public int cursorId;
        public int ps;
        public int type;
    }

    /** 通知直播扩展（官方 LifeExt.smali）：{@code live_status}（Integer）、
     *  {@code end_toast}（String），均 @JSONField。 */
    public static class NotificationLifeExt {
        @SerializedName("live_status")
        public Integer liveStatus;
        @SerializedName("end_toast")
        public String endToast;
    }

    /** 单条通知（官方 Notification.smali）。{@code has_read}（@JSONField，
     *  官方字段名 read）/ {@code send_ts} / {@code send_ts_text} /
     *  {@code jump_url} / {@code card_type} / {@code live_ext} 均经
     *  @JSONField 映射；{@code id}/{@code title}/{@code content}/
     *  {@code cover}/{@code type} 按字段名映射。 */
    public static class Notification {
        public int id;
        public String title;
        public String content;
        public String cover;
        @SerializedName("jump_url")
        public String jumpUrl;
        @SerializedName("card_type")
        public Integer cardType;
        public int type;
        @SerializedName("has_read")
        public int hasRead;
        @SerializedName("send_ts")
        public int sendTs;
        @SerializedName("send_ts_text")
        public String sendTsText;
        @SerializedName("live_ext")
        public NotificationLifeExt liveExt;
    }

    /** 通知列表响应（官方 NotificationsResponse.smali）：{@code list}
     *  （@JSONField）→ {@link #notifications}、{@code cursor}（无注解）、
     *  {@code has_read_all}（@JSONField，int：1=可全部已读，官方 G1 据此
     *  启用「全部已读」入口，否则不启用）。 */
    public static class NotificationsResponse {
        @SerializedName("list")
        public List<Notification> notifications;
        public NotificationCursor cursor;
        @SerializedName("has_read_all")
        public int hasReadAll;
    }

    // ------------------------------------------------------------ 版本升级（Phase 2，code 1）
    // 官方 /x/tv/upgradeV2 返回 GeneralResponse<BiliUpgradeInfoV2>
    // （decoded smali/.../ui/upgrade/{BaseBiliUpgradeInfo,BiliUpgradeInfoV2}.smali）：
    // fastjson @JSONField 仅 is_force/is_push/is_gray/is_upgrade，其余字段按
    // 字段名映射；Patch：a=@JSONField("new_id")、b=@JSONField("old_id")、
    // c/d 无注解（按字段名）、e:J（long，readLong/writeLong），见
    // decoded BiliUpgradeInfoV2$Patch.smali:33-49。

    /** 升级基类：ver/build/size/url/hash/path + is_force/is_push（@JSONField）。 */
    public static class BaseBiliUpgradeInfo implements java.io.Serializable {
        private static final long serialVersionUID = 1L;
        public String ver;
        public int build;
        public long size;
        public String url;
        public String hash;
        public String path;
        @SerializedName("is_force")
        public int isForce;
        @SerializedName("is_push")
        public int isPush;
    }

    /** upgradeV2 data（官方 BiliUpgradeInfoV2）：appId/title/desc/info/mtime/patch/
     *  isTvPlatform/isChannel + is_gray/is_upgrade（@JSONField）/policy。 */
    public static class BiliUpgradeInfoV2 extends BaseBiliUpgradeInfo {
        private static final long serialVersionUID = 1L;
        public int appId;
        public String title;
        public String desc;
        public String info;
        public long mtime;
        public UpgradePatch patch;
        public boolean isTvPlatform;
        public boolean isChannel;
        @SerializedName("is_gray")
        public int isGray;
        @SerializedName("is_upgrade")
        public int isUpgrade;
        public int policy;
    }

    /** 升级补丁（官方 BiliUpgradeInfoV2$Patch.smali）：a=@JSONField("new_id")、
     *  b=@JSONField("old_id")、c/d 无注解按字段名、e 为 long。缺
     *  @SerializedName 时真实 JSON 的 new_id/old_id 恒解析为 null（reviewer-49
     *  缺陷 1），故 a/b 必须显式标注、e 必须为 long。 */
    public static class UpgradePatch implements java.io.Serializable {
        private static final long serialVersionUID = 1L;
        @SerializedName("new_id")
        public String a;
        @SerializedName("old_id")
        public String b;
        public String c;
        public String d;
        public long e;
    }

    /**
     * Tab 扩展（官方 FeedbackExt，smali/.../feedback/data/FeedbackExt.smali）：
     * {@code ext_type} / {@code feed_link} / {@code jump_url} 三字段均经
     * @JSONField 映射；H5 类型（type=2）经 {@code jumpUrl} 跳转，须先过
     * {@link H5Url#isAllowedUrl}。 */
    public static class FeedbackExt {
        // 官方构造默认 extType=-1、feed_link/jump_url=""（FeedbackExt.smali:44-55）。
        @SerializedName("ext_type")
        public int extType = -1;
        @SerializedName("feed_link")
        public String feedbackLink = "";
        @SerializedName("jump_url")
        public String jumpUrl = "";
    }

    /**
     * 短反馈引导文案（官方 FeedBackTipRes，smali FeedBackTipRes.smali）：
     * {@code type}（反馈类型键，与 FeedBackFragment 点击的 "483" 等一一对应）/
     * {@code doc}（引导文案正文，fastjson @JSONField(name="doc")）。
     * 响应为 {@code GeneralResponse&lt;List&lt;FeedBackTipRes&gt;&gt;}，见
     * {@link HelpPageLogic#parseFeedbackDocs}。 */
    public static class FeedbackDoc {
        public String type;
        public String doc;
    }

    /**
     * 反馈分类（官方 FeedBackFragment.onClick 的 reprot1..6）：
     * {@code label} 展示文案（逐字取自 smali const-string）、{@code type}
     * 匹配 {@link FeedbackDoc#type} 的键（"483"/"484"/"482"/"486"/"487"/"488"）。
     * 顺序即布局 reprot1→reprot6 顺序，定义见
     * {@link HelpPageLogic#feedbackCategories}。 */
    public static class FeedbackCategory {
        public final String label;
        public final String type;

        public FeedbackCategory(String label, String type) {
            this.label = label;
            this.type = type;
        }
    }

    // ------------------------------------------------------------ 设置页（Phase 2）

    /** 隐私设置响应（官方 PrivacySettingsResponse.smali）：
     *  {@code @JSONField("list")} → settings；{@code logoff_title} /
     *  {@code logoff_qr_code_url} 为注销账号入口（本 app 未实现注销 →
     *  仅保留字段，不消费）。 */
    public static class PrivacySettingsResponse {
        @SerializedName("list")
        public List<PrivacySettingsItem> settings;
        @SerializedName("logoff_title")
        public String logoffName;
        @SerializedName("logoff_qr_code_url")
        public String logoffQrCodeUrl;
    }

    /** 隐私设置项（官方 PrivacySettingsItem.smali：name/label/desc/radio 均
     *  无 @JSONField 注解，按字段名映射）。 */
    public static class PrivacySettingsItem {
        public String name;
        public String label;
        public String desc;
        public PrivacySettingsRadio radio;
    }

    /** 隐私单选（官方 SettingsRadio.smali：labels/selected 按字段名映射）。
     *  selected 为下标，越界时 UI 按无选中处理（见 SettingPageLogic）。 */
    public static class PrivacySettingsRadio {
        public List<String> labels;
        public int selected;
    }

    /** global_config 响应（官方 SessionRefreshData.smali：{@code feed_introduce}
     *  → {@link GlobalConfigData#feedIntroduce}；仅取高级设置说明文字所需字段）。 */
    public static class GlobalConfigData {
        @SerializedName("feed_introduce")
        public FeedIntroduce feedIntroduce;
    }

    /** feed_introduce（官方 FeedIntroduce.smali：desc 必填、close_confirm /
     *  enable_switch / switch 可空）。 */
    public static class FeedIntroduce {
        public String desc;
        public String close_confirm;
        @SerializedName("enable_switch")
        public Boolean enableSwitch;
        @SerializedName("switch")
        public Boolean switchValue;
    }

    /**
     * 稍后再看响应 data（官方 WatchLaterContent.smali：{@code cards}
     * → List&lt;AutoPlayCard&gt;、{@code page} → WatchPage，均为
     * {@code @JSONField} 名；WatchPage 裸 int 字段 num/pages/size/total
     * 无 JSONField 注解，按字段名映射）。字段缺失时 Gson 罩 null/0，
     * 调用方（WatchLaterLogic/WatchLaterActivity）一律判空处理。
     */
    public static class WatchLaterContent {
        @SerializedName("cards")
        public List<AutoPlayCard> cards;
        @SerializedName("page")
        public WatchPage page;

        public static class WatchPage {
            public int num;
            public int pages;
            public int size;
            public int total;
        }
    }

    /**
     * 稍后再看卡片（官方 AutoPlayCard.smali 子集，仅取证据充分的字段，
     * 不臆造时长/进度/集数等派生展示字段——无实测样本前不建）：
     * {@code card_id}/{@code card_type}/{@code desc}/{@code subtitle}/
     * {@code horizontal_url}/{@code vertical_url}/{@code cornermark}/
     * {@code uploader} 均为 {@code @JSONField} 名；{@code title} 来自父类
     * {@code AbstractPlayCard} 裸字段（无 JSONField，按字段名映射）。
     * 播放以 card_id（aid）为准；PGC/课堂/直播分流未证实，不建分流字段。
     */
    public static class AutoPlayCard {
        @SerializedName("card_id")
        public long cardId;
        @SerializedName("card_type")
        public int cardType;
        public String title;
        public String desc;
        public String subtitle;
        @SerializedName("horizontal_url")
        public String horizontalUrl;
        @SerializedName("vertical_url")
        public String verticalUrl;
        public Cornermark cornermark;
        public Uploader uploader;
        /** 官方 AutoPlayCard.smali:60-63 {@code auto_play}；类型未取证，用 Boolean 容 null。 */
        @SerializedName("auto_play")
        public Boolean autoPlay;
        @SerializedName("live_ext")
        public LiveExt liveExt;
        /** PGC 扩展（官方 AutoPlayCard.smali:728-731）。39 边界：只解析不消费跳转。 */
        @SerializedName("pgc_ext")
        public PgcExt pgcExt;
        /** UGC 扩展（官方 AutoPlayCard.smali:1011-1014）；42 的 live_room 在其下。 */
        @SerializedName("ugc_ext")
        public UgcExt ugcExt;
        /** 广告扩展（官方 AutoPlayCard.smali:45-48）。53 边界：只解析不消费/不上报。 */
        @SerializedName("ad_ext")
        public AdExt adExt;
        /** 购买入口（官方 AutoPlayCard.smali:835-838）。59 边界：仅字段占位，不消费/不跳转/不下单。 */
        @SerializedName("purchase_entry")
        public PurchaseEntry purchaseEntry;

        /**
         * 从 {@code ugc_ext.up_ext.live_room}（官方 UpExt.smali:42-49 的 String URL 串）
         * 提取 {@code roomId} query 参数（官方消费口径 unite/l.smali:10882-11009：
         * {@code Uri.parse(live_room).getQueryParameter("roomId")}）。
         *
         * <p>纯函数、无 Android 依赖（不用 {@code android.net.Uri}，JVM 可单测）：
         * 无 URL/无 {@code ?}/无 {@code roomId} 参数/值为空或非数字 → -1；取首个
         * {@code roomId} 参数并百分号解码后解析为 long（0/负数按数值原样返回，
         * 调用方以 {@code > 0} 判可跳转）。</p>
         */
        public static long extractRoomIdFromLiveRoom(String liveRoomUrl) {
            if (liveRoomUrl == null || liveRoomUrl.isEmpty()) {
                return -1L;
            }
            int q = liveRoomUrl.indexOf('?');
            if (q < 0 || q >= liveRoomUrl.length() - 1) {
                return -1L;
            }
            String query = liveRoomUrl.substring(q + 1);
            int frag = query.indexOf('#');
            if (frag >= 0) {
                query = query.substring(0, frag);
            }
            if (query.isEmpty()) {
                return -1L;
            }
            for (String pair : query.split("&")) {
                if (pair.isEmpty()) {
                    continue;
                }
                int eq = pair.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                if (!"roomId".equals(decodeQueryComponent(pair.substring(0, eq)))) {
                    continue;
                }
                String value = decodeQueryComponent(pair.substring(eq + 1));
                if (value.isEmpty()) {
                    return -1L;
                }
                try {
                    return Long.parseLong(value);
                } catch (NumberFormatException nfe) {
                    return -1L;
                }
            }
            return -1L;
        }

        /** query 组件百分号解码（UTF-8，'+' → 空格）；非法 % 序列原样保留该字节。 */
        private static String decodeQueryComponent(String s) {
            if (s == null || s.indexOf('%') < 0 && s.indexOf('+') < 0) {
                return s;
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(s.length());
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '%' && i + 2 < s.length()) {
                    int hi = Character.digit(s.charAt(i + 1), 16);
                    int lo = Character.digit(s.charAt(i + 2), 16);
                    if (hi >= 0 && lo >= 0) {
                        out.write((hi << 4) | lo);
                        i += 2;
                        continue;
                    }
                }
                if (c == '+') {
                    out.write(' ');
                } else {
                    byte[] utf8 = String.valueOf(c).getBytes(Charset.forName("UTF-8"));
                    out.write(utf8, 0, utf8.length);
                }
            }
            return new String(out.toByteArray(), Charset.forName("UTF-8"));
        }

        /**
         * PGC 扩展（官方 PgcExt.smali:51-76：entrance/entrance_v2/entrance_v3）。
         * 39 边界：三版入口语义/跳转分发未取证、游客无数据，只解析不消费。
         */
        public static class PgcExt {
            public Entrance entrance;
            @SerializedName("entrance_v2")
            public EntranceV2 entranceV2;
            @SerializedName("entrance_v3")
            public EntranceV3 entranceV3;
        }

        /**
         * PGC 入口（官方 Entrance.smali:33-122：buttons/img/jump_url/score/
         * sub_title/text/title）。buttons 元素结构未取证，保留原始 JSON 元素
         * 不臆造子模型；score 类型未取证，用 String（Gson 数值 token 可转 String）。
         */
        public static class Entrance {
            public List<JsonElement> buttons;
            public String img;
            @SerializedName("jump_url")
            public String jumpUrl;
            public String score;
            @SerializedName("sub_title")
            public String subTitle;
            public String text;
            public String title;
        }

        /**
         * 官方 PgcExt.entrance_v2 子结构未取证：建空模型使 Gson 可解析该键
         * （不丢弃整卡），39 边界只解析不消费，待带 key 探针取证后再补字段。
         */
        public static class EntranceV2 {
        }

        /** 同 {@link EntranceV2}：entrance_v3 子结构未取证，空模型占位解析。 */
        public static class EntranceV3 {
        }

        /** UGC 扩展（官方 UgcExt.smali:173-180：up_ext）。 */
        public static class UgcExt {
            @SerializedName("up_ext")
            public UpExt upExt;
        }

        /**
         * UP 扩展（官方 UpExt.smali:42-49）：{@code live_room} 为 String URL 串
         * （非对象），取 roomId 见 {@link #extractRoomIdFromLiveRoom(String)}。
         * 字段名与 PlayerActivity.EXTRA_LIVE_ROOM_ID 值同为 "live_room_id" 仅巧合：
         * 本字段键是 {@code live_room}、值为 URL 串；Intent extra 键是 live_room_id、
         * 值为 roomid 数值，勿混。
         */
        public static class UpExt {
            public String live_room;
        }

        /**
         * 广告扩展（官方 AdExt.smali:145-160 blue_link_ad=List&lt;LinkAd&gt;；
         * :136-139 jump_url、:103-107 ott_jump_url）。53 边界：只解析不消费/
         * 不上报（涉广告归因/点击上报）。
         */
        public static class AdExt {
            @SerializedName("blue_link_ad")
            public List<LinkAd> blueLinkAd;
            @SerializedName("jump_url")
            public String jumpUrl;
            @SerializedName("ott_jump_url")
            public String ottJumpUrl;
        }

        /**
         * 蓝链广告条目：LinkAd 内部字段未取证（官方仅证 blue_link_ad 为
         * List&lt;LinkAd&gt;），建空模型占位解析，不臆造字段；53 只解析不消费。
         */
        public static class LinkAd {
        }

        /**
         * 购买入口（官方 PurchaseEntry.smali:33-106：button_style/button_text/
         * icon/icon_focus/image_focus_url/image_url/internal_track_id/jump_type/
         * schema）。59 边界：仅字段占位，不消费、不跳转、不下单——涉付费/
         * 购入 schema 与资金链路，须独立评审后另行建消费入口。字段类型未
         * 逐项取证，统一 String（Gson 数值 token 可转 String）。
         */
        public static class PurchaseEntry {
            @SerializedName("button_style")
            public String buttonStyle;
            @SerializedName("button_text")
            public String buttonText;
            public String icon;
            @SerializedName("icon_focus")
            public String iconFocus;
            @SerializedName("image_focus_url")
            public String imageFocusUrl;
            @SerializedName("image_url")
            public String imageUrl;
            @SerializedName("internal_track_id")
            public String internalTrackId;
            @SerializedName("jump_type")
            public String jumpType;
            public String schema;
        }
    }

    /** 卡片角标（官方 Cornermark.smali，仅 {@code text} 证据充分用于展示）。 */
    public static class Cornermark {
        public String text;
    }

    /** 卡片 UP 主（官方 Uploader.smali：{@code up_name}/{@code up_mid}
     *  @JSONField 名；仅取展示与标识所需字段）。 */
    public static class Uploader {
        @SerializedName("up_name")
        public String upName;
        @SerializedName("up_mid")
        public long upMid;
    }
}
