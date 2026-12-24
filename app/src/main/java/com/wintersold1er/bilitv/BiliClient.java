package com.wintersold1er.bilitv;

import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import com.google.gson.annotations.SerializedName;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.lang.reflect.Type;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Call;
import okhttp3.FormBody;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * B 站公开 API 客户端（勘察结论见 api-recon/API.md）。
 * - 所有请求异步执行（OkHttp enqueue），回调保证切回主线程；
 * - UA 必填（CDN 播放地址无 UA 会 403），Referer 建议带；
 * - 登录后 JSON 与字节流（seg.so/list.so）请求统一携带登录 Cookie；
 * - code!=0 / HTTP 非 2xx / 解析失败一律走 onError，携带中文原因；
 * - 回调内未捕获的 RuntimeException 兜底转 onError，不让异常击穿线程导致崩溃。
 */
public final class BiliClient {

    private static final String TAG = "BiliTV.Api";

    public static final String BASE = "https://api.bilibili.com";
    /** passport 域名：二维码登录接口。 */
    public static final String PASSPORT = "https://passport.bilibili.com";
    /** 直播 API 域名（房间列表/房间信息/播放地址均完全匿名可用）。 */
    public static final String LIVE_BASE = "https://api.live.bilibili.com";
    /** 直播接口 Referer（勘察文档建议直播端点统一带 live.bilibili.com）。 */
    public static final String LIVE_REFERER = "https://live.bilibili.com/";

    /** Chrome UA：CDN 播放必须携带，否则 403。 */
    public static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    public static final String REFERER = "https://www.bilibili.com/";

    /**
     * 官方 TV 客户端公共参数 build 值（云视听小电视 v1.9.0 的 versionCode=109000，
     * ibili-spec/decoded/apktool.yml:10 实证；官方拦截器公共参数 build=
     * BiliConfig.getBiliVersionCode()，DefaultRequestInterceptor.smali:145-152）。
     * TV 族端点按官方客户端口径携带——协议常量，非本应用版本号。
     */
    public static final String TV_CLIENT_BUILD = "109000";

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .build();
    private static final Gson GSON = new Gson();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private BiliClient() {
    }

    /** 主线程回调；onError 的 reason 可直接展示给用户。 */
    public interface Callback<T> {
        void onSuccess(T data);

        void onError(String reason);
    }

    private static Request.Builder base(String url) {
        return base(url, REFERER);
    }

    private static Request.Builder base(String url, String referer) {
        return new Request.Builder()
                .url(url)
                .header("User-Agent", UA)
                .header("Referer", referer)
                .header("Accept", "application/json, text/plain, */*");
    }

    /**
     * 异步 GET 并解析 Envelope&lt;T&gt;。
     *
     * @param envelopeType Envelope&lt;T&gt; 的完整 TypeToken 类型
     * @param cookie       可选 Cookie（搜索接口需要 buvid3）
     */
    @SuppressWarnings("unchecked")
    private static <T> void get(String url, Type envelopeType, String cookie,
                                final Callback<T> cb) {
        get(url, envelopeType, cookie, REFERER, cb);
    }

    @SuppressWarnings("unchecked")
    private static <T> void get(String url, Type envelopeType, String cookie, String referer,
                                final Callback<T> cb) {
        Request.Builder builder = base(url, referer);
        // 登录后所有 API 自动携带登录 Cookie（SESSDATA 等，含 buvid3）；
        // 未登录时沿用调用方传入的 Cookie（如搜索的 buvid3）。
        String authCookie = AuthSession.getCookieHeader();
        String effective = authCookie != null ? authCookie : cookie;
        if (effective != null && !effective.isEmpty()) {
            builder.header("Cookie", effective);
        }
        Request request = builder.get().build();
        // get() 通道 URL 亦可带 access_key 查询参数（如 TV 搜索/反馈列表），日志一律脱敏。
        Log.d(TAG, "GET " + redactAccessKey(url));
        // FAIL#8 三连改造：响应处理抽为 JsonCallback（逻辑逐行不变），GET/POST 共用。
        HTTP.newCall(request).enqueue(new JsonCallback<T>(url, envelopeType, cb));
    }

    /**
     * 统一 JSON 响应回调：Envelope/PgcEnvelope 解析 + code!=0/HTTP 非 2xx/解析失败走
     * onError（中文原因）+ 成功切主线程 + RuntimeException 兜底。GET 与表单 POST 共用，
     * 保证两条通道错误语义一致（不静默吞错）。
     *
     * <p>allowNullData（fix-round21-D1）区分两类端点的 data 语义，不一刀切：
     * <ul>
     *   <li>false（默认，GET 读端点经 get() 恒用此值）：code==0 且 data 非空才成功——
     *       播放地址/季详情/收藏夹列表等无 data 无法继续，data 为空报「接口数据为空」；</li>
     *   <li>true（互动类单项写端点经 postForm/postTvForm 传入）：code==0 即成功——like/
     *       like_cancel/coin/add/收藏 deal 服务端成功时常无 data 字段（2026-12-09
     *       实测 like_cancel code=0 无 data），回调收 null 数据，由调用方按
     *       「成功无数据」处理，不得再误报失败（否则菜单标签与服务器状态 desync）。</li>
     * </ul>
     * <p>本类日志中的 url 一律经 {@link #redactAccessKey} 脱敏：get() 通道 URL
     * 可带 access_key 查询参数，postTvForm 的 url 虽无查询串亦同口径处理。
     */
    private static class JsonCallback<T> implements okhttp3.Callback {
        private final String url;
        private final Type envelopeType;
        private final Callback<T> cb;
        private final boolean allowNullData;

        JsonCallback(String url, Type envelopeType, Callback<T> cb) {
            this(url, envelopeType, cb, false);
        }

        JsonCallback(String url, Type envelopeType, Callback<T> cb, boolean allowNullData) {
            this.url = url;
            this.envelopeType = envelopeType;
            this.cb = cb;
            this.allowNullData = allowNullData;
        }

        @Override
        public void onFailure(Call call, IOException e) {
            try {
                Log.w(TAG, "request failed: " + redactAccessKey(url), e);
                String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                postError(cb, "网络请求失败：" + detail);
            } catch (RuntimeException re) {
                Log.e(TAG, "onFailure handling crashed: " + redactAccessKey(url), re);
                postError(cb, "网络请求处理异常：" + safeMsg(re));
            }
        }

        @Override
        public void onResponse(Call call, Response response) {
            try {
                ResponseBody body = response.body();
                String text = body == null ? "" : body.string();
                if (!response.isSuccessful()) {
                    postError(cb, "HTTP " + response.code());
                    return;
                }
                // 信封解析与 code/data 校验抽为生产共用函数（与 getTv 同源，见
                // parseEnvelopeResponse(text, type, allowNullData)）；allowNullData
                // 语义见本类 javadoc：仅写端点 code==0 即成功，data 可为 null。
                EnvelopeParseResult<T> result =
                        parseEnvelopeResponse(text, envelopeType, allowNullData);
                if (!result.isSuccess()) {
                    Log.w(TAG, "response rejected: " + redactAccessKey(url)
                            + " -> " + result.error);
                    postError(cb, result.error);
                    return;
                }
                // data 可能为 null：allowNullData=true 的写端点（like/like_cancel/
                // coin/add/收藏 deal/postTvForm 反馈提交）成功时常无 data 字段——
                // code==0 即成功，回调收 null 数据，调用方按「成功无数据」处理
                // （回调内自行判空，不得误报失败）。
                final T data = result.data;
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            cb.onSuccess(data);
                        } catch (RuntimeException re) {
                            // 业务回调自身异常也兜底，避免击穿主线程
                            Log.e(TAG, "onSuccess callback crashed", re);
                            postError(cb, "数据处理异常：" + safeMsg(re));
                        }
                    }
                });
            } catch (IOException e) {
                Log.w(TAG, "read body failed: " + redactAccessKey(url), e);
                postError(cb, "响应读取失败：" + e.getMessage());
            } catch (RuntimeException re) {
                // 兜底：解析/处理链路中未捕获的 RuntimeException 不得击穿 OkHttp 线程
                Log.e(TAG, "response handling crashed: " + redactAccessKey(url), re);
                postError(cb, "响应处理异常：" + safeMsg(re));
            } finally {
                response.close();
            }
        }
    }

    /**
     * 异步表单 POST（登录态自动携带 AuthSession Cookie；一键三连等写接口用）。
     * 响应处理与 get() 完全一致（JsonCallback）：code!=0 / HTTP 非 2xx / 解析失败
     * 一律 onError 携带中文原因，不静默吞掉；成功/失败均切主线程。
     *
     * @param allowNullData data 语义开关（fix-round21-D1，两类端点区分，不一刀切）：
     *        true = 互动类单项写端点（like/like_cancel/coin/add/收藏 deal）——服务端
     *        成功时常无 data 字段（2026-12-09 实测 like_cancel code=0 无 data），
     *        code==0 即成功，回调可收 null 数据（调用方按「成功无数据」处理）；
     *        false = 必须有 data 才能继续的端点（一键三连：TripleData 的
     *        like/coin/fav/repeat_toast 子状态是调用方判定结果的唯一数据源）——
     *        data 为空仍报「接口数据为空」。
     *        GET 读端点（播放地址/季详情/收藏夹列表等）一律走 get()，恒要求 data
     *        非空，不经过本方法、不受此参数影响。
     */
    private static <T> void postForm(String url, Map<String, String> fields,
                                     Type envelopeType, boolean allowNullData,
                                     final Callback<T> cb) {
        FormBody.Builder fb = new FormBody.Builder();
        if (fields != null) {
            for (Map.Entry<String, String> e : fields.entrySet()) {
                fb.add(e.getKey(), e.getValue() == null ? "" : e.getValue());
            }
        }
        Request.Builder builder = base(url);
        // 写接口必须带登录 Cookie（SESSDATA 鉴权）；未登录时 oneKeyTripleConnect 已拦截，
        // 此处兜底：无 Cookie 仍发出会被服务端 -101 拒绝并如实走 onError。
        String authCookie = AuthSession.getCookieHeader();
        if (authCookie != null && !authCookie.isEmpty()) {
            builder.header("Cookie", authCookie);
        }
        Request request = builder.post(fb.build()).build();
        Log.d(TAG, "POST " + url);
        HTTP.newCall(request).enqueue(new JsonCallback<T>(url, envelopeType, cb, allowNullData));
    }

    private static <T> void postError(final Callback<T> cb, final String reason) {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                cb.onError(reason);
            }
        });
    }

    /** 兜底提示用异常信息：无 message 时退化为异常类名。 */
    private static String safeMsg(Throwable t) {
        String m = t.getMessage();
        return m == null || m.isEmpty() ? t.getClass().getSimpleName() : m;
    }

    /**
     * 响应信封解析结果：{@link #error} 非空表示失败（中文原因），否则 {@link #data}
     * 为已校验的业务数据。供所有响应解析（含 getTv 生产路径）与 JVM 单测共用。
     */
    static final class EnvelopeParseResult<T> {
        final T data;
        final String error;

        private EnvelopeParseResult(T data, String error) {
            this.data = data;
            this.error = error;
        }

        boolean isSuccess() {
            return error == null;
        }
    }

    /**
     * 生产共用响应信封解析（getTv 实际调用路径）：Gson 反序列化 Envelope/PgcEnvelope，
     * 校验 code==0 且 data!=null；非法 JSON / code!=0 / data 缺失均返回中文错误原因，
     * 不吞异常也不返回假数据。
     */
    @SuppressWarnings("unchecked")
    static <T> EnvelopeParseResult<T> parseEnvelopeResponse(String text, Type envelopeType) {
        return parseEnvelopeResponse(text, envelopeType, false);
    }

    /**
     * 同上，带 data 语义开关（JsonCallback 实际调用路径）：allowNullData=true 时
     * code==0 即成功、data 可为 null（写端点经 postForm/postTvForm 传入）；false
     * 时 data 缺失仍报「接口数据为空」（getTv/get() 读端点口径）。
     */
    @SuppressWarnings("unchecked")
    static <T> EnvelopeParseResult<T> parseEnvelopeResponse(String text, Type envelopeType,
                                                            boolean allowNullData) {
        if (text == null) {
            return new EnvelopeParseResult<T>(null, "响应解析为空");
        }
        Object parsed;
        try {
            parsed = GSON.fromJson(text, envelopeType);
        } catch (JsonSyntaxException e) {
            Log.w(TAG, "json parse failed", e);
            return new EnvelopeParseResult<T>(null, "响应解析失败");
        } catch (RuntimeException re) {
            Log.e(TAG, "response parse crashed", re);
            return new EnvelopeParseResult<T>(null, "响应处理异常：" + safeMsg(re));
        }
        // gaps4-p1：PgcEnvelope（result 键）与 Envelope（data 键）非继承关系，
        // 直接强转 Envelope 会对 fetchPgcSeasonDetail 等必 CCE；统一归一为 Envelope。
        Models.Envelope<T> env;
        if (parsed instanceof Models.PgcEnvelope) {
            Models.PgcEnvelope<T> pe = (Models.PgcEnvelope<T>) parsed;
            env = new Models.Envelope<>();
            env.code = pe.code;
            env.message = pe.message;
            env.data = pe.result;
        } else {
            env = (Models.Envelope<T>) parsed;
        }
        if (env == null) {
            return new EnvelopeParseResult<T>(null, "响应解析为空");
        }
        if (env.code != 0) {
            return new EnvelopeParseResult<T>(null, "接口返回 code=" + env.code
                    + (env.message == null || env.message.isEmpty() ? "" : " " + env.message));
        }
        if (env.data == null && !allowNullData) {
            return new EnvelopeParseResult<T>(null, "接口数据为空");
        }
        return new EnvelopeParseResult<T>(env.data, null);
    }

    /** 热门列表：data.list[]，分页 pn 从 1 起。 */
    public static void fetchPopular(int pn, Callback<Models.PopularData> cb) {
        get(BASE + "/x/web-interface/popular?ps=20&pn=" + pn,
                new TypeToken<Models.Envelope<Models.PopularData>>() {
                }.getType(), null, cb);
    }

    /** 推荐流：data.item[]，fresh_idx 从 1 起递增翻页。
     *  home-badge 实测（2026-12）：匿名时卡片 rcmd_reason（角标文案数据源）全 null，
     *  携带 buvid3 Cookie 才返回（18/20 非 null）→ 与 search() 同口径必带 buvid3。 */
    public static void fetchRcmd(int freshIdx, Callback<Models.RcmdData> cb) {
        get(BASE + "/x/web-interface/index/top/feed/rcmd?ps=20&fresh_idx=" + freshIdx
                        + "&fresh_type=4&feed_version=V8",
                new TypeToken<Models.Envelope<Models.RcmdData>>() {
                }.getType(), "buvid3=" + Prefs.buvid3(), cb);
    }

    /** 视频详情：cid 取 data.cid，缺失时取 data.pages[0].cid。 */
    public static void fetchView(String bvid, Callback<Models.ViewData> cb) {
        get(BASE + "/x/web-interface/view?bvid=" + bvid,
                new TypeToken<Models.Envelope<Models.ViewData>>() {
                }.getType(), null, cb);
    }

    /** 播放地址：匿名 durl（720P MP4 混流）。qn 取 16/32/64。 */
    public static void fetchPlayUrl(String bvid, long cid, int qn,
                                    Callback<Models.PlayurlData> cb) {
        get(BASE + "/x/player/playurl?bvid=" + bvid + "&cid=" + cid + "&qn=" + qn
                        + "&fnval=1&fnver=0&platform=html5&high_quality=1",
                new TypeToken<Models.Envelope<Models.PlayurlData>>() {
                }.getType(), null, cb);
    }

    /** 搜索：需 buvid3 Cookie（无则 412 风控）。默认综合排序。 */
    public static void search(String keyword, int page, Callback<Models.SearchData> cb) {
        search(keyword, page, "totalrank", cb);
    }

    /**
     * 搜索（带排序）。order 为 web 搜索标准参数：totalrank=综合（默认）/ pubdate=新发布 /
     * click=播放多。官方 TV 专用接口的 default/pubtime/view 语义与此一一对应
     * （web 接口无 all_tv/tv_ugc 类型，综合/视频两个 tab 均以 search_type=video 查询，
     * 见 SearchActivity 注释）。
     */
    public static void search(String keyword, int page, String order, Callback<Models.SearchData> cb) {
        String encoded;
        try {
            encoded = URLEncoder.encode(keyword, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            cb.onError("关键词编码失败");
            return;
        }
        get(BASE + "/x/web-interface/search/type?search_type=video&keyword=" + encoded
                        + "&page=" + page + "&order=" + order,
                new TypeToken<Models.Envelope<Models.SearchData>>() {
                }.getType(), "buvid3=" + Prefs.buvid3(), cb);
    }

    /**
     * 热搜榜（搜索页「热门搜索」列）。fix-search2 P2：原 /x/web-interface/search/trending/search
     * 实测 404，改用 /x/web-interface/search/square?limit=10（实测 code=0，词条在
     * data.trending.list[]，兼容 data.list[]；字段名防御性提取 show_name/keyword/word/title/name）。
     * 该接口受风控影响可能不可用（412/解析失败）→ cb.onError，由调用方按空态处理。
     */
    /**
     * 官方 TV 搜索 URL（SearchApiService$SearchParamsMapV2 1:1）：
     * GET /x/tv/search/v2。
     * <ul>
     *   <li>固定 category=0、order=totalrank；排序走 ugc_order（default/pubtime/view）；</li>
     *   <li>search_trace 为官方 BiliTvSearchResult.trace / SearchTraceHelper.getTrace()
     *       的 String 值（首次为空串），非数值；</li>
     *   <li>sug_index 原样透传（官方默认 -1，不钳到 0）；</li>
     *   <li>item_type / pagesize / item_id 仅在非空时下发（官方 SearchParamsMapV2
     *       TextUtils.isEmpty 分支；item_type/item_id 来自 SearchCache 的 suggest
     *       响应缓存，pagesize 官方默认不传）；</li>
     *   <li>keyword_from == "suggest" 时补 sug_from（官方 sugFromMap[keyword]）。</li>
     * </ul>
     * 注意 access_key 不入日志（redactAccessKey）。
     */
    static String tvSearchUrl(String keyword, int page, String searchType, String order,
                              String keywordFrom, String term, int sugIndex,
                              String searchTrace, String itemType, String itemId,
                              String pagesize, String sugFrom, String accessKey) {
        String type = isEmptyStr(searchType) ? "all_tv" : searchType;
        String ugcOrder = isEmptyStr(order) ? "default" : order;
        String from = isEmptyStr(keywordFrom) ? "default" : keywordFrom;
        StringBuilder sb = new StringBuilder(BASE).append("/x/tv/search/v2");
        sb.append("?keyword=").append(enc(keyword == null ? "" : keyword));
        sb.append("&page=").append(Math.max(1, page));
        sb.append("&category=0");
        sb.append("&search_type=").append(enc(type));
        sb.append("&order=totalrank");
        sb.append("&search_trace=").append(enc(searchTrace == null ? "" : searchTrace));
        sb.append("&access_key=").append(enc(accessKey == null ? "" : accessKey));
        sb.append("&sug_index=").append(sugIndex);
        sb.append("&term=").append(enc(term == null ? "" : term));
        sb.append("&keyword_from=").append(enc(from));
        if (!isEmptyStr(itemType)) {
            sb.append("&item_type=").append(enc(itemType));
        }
        if (!isEmptyStr(pagesize)) {
            sb.append("&pagesize=").append(enc(pagesize));
        }
        if (!isEmptyStr(itemId)) {
            sb.append("&item_id=").append(enc(itemId));
        }
        sb.append("&ugc_order=").append(enc(ugcOrder));
        if ("suggest".equals(from)) {
            sb.append("&sug_from=").append(enc(sugFrom == null ? "" : sugFrom));
        }
        return sb.toString();
    }

    /** 官方 TV 搜索默认页推荐词接口（SearchApiService.getRecommendData 1:1）：
     *  GET /x/tv/search/rec_words。返回 historys/hot_guess/hotwords/hot_uppers/rank + order；
     *  search_trace 官方为 String（SearchTraceHelper.getTrace() 首值 ""）。 */
    static String tvRecommendUrl(String historyItems, String accessKey, String searchTrace,
                                 String query, String searchQuery, int queryType,
                                 String hintQuery) {
        return BASE + "/x/tv/search/rec_words"
                + "?history_items=" + enc(historyItems == null ? "" : historyItems)
                + "&access_key=" + enc(accessKey == null ? "" : accessKey)
                + "&search_trace=" + enc(searchTrace == null ? "" : searchTrace)
                + "&query=" + enc(query == null ? "" : query)
                + "&search_query=" + enc(searchQuery == null ? "" : searchQuery)
                + "&query_type=" + queryType
                + "&hint_query=" + enc(hintQuery == null ? "" : hintQuery);
    }

    /** 官方 TV 联想接口（SearchApiService.suggest 1:1）：
     *  GET /x/tv/suggest?term&search_trace&access_key&history_items；
     *  search_trace 为 String（SearchTraceHelper.getTrace() 首值 ""）。 */
    static String tvSuggestUrl(String term, String searchTrace, String historyItems,
                               String accessKey) {
        return BASE + "/x/tv/suggest"
                + "?term=" + enc(term == null ? "" : term)
                + "&search_trace=" + enc(searchTrace == null ? "" : searchTrace)
                + "&access_key=" + enc(accessKey == null ? "" : accessKey)
                + "&history_items=" + enc(historyItems == null ? "" : historyItems);
    }

    /** 官方 TV 助手扫码二维码（TvAssistantApiService.createQrCode 1:1）：
     *  POST /x/tv/assistant/qrcode（form: source=2）+ access_key 查询参数。 */
    static String tvAssistantQrUrl(String accessKey) {
        return BASE + "/x/tv/assistant/qrcode?access_key="
                + enc(accessKey == null ? "" : accessKey);
    }

    // ---------------------------------------------------------------- 个人中心（MainMyFragment）

    /** /x/tv/personal_center（官方 BiliApiApiService.getPersonalCenter，access_key 查询）。 */
    static String personalCenterUrl(String accessKey) {
        return BASE + "/x/tv/personal_center?access_key="
                + enc(accessKey == null ? "" : accessKey);
    }

    /** /x/tv/account/myinfo（官方 TvAccountService.getAccountInfo）。 */
    static String myInfoUrl(String accessKey) {
        return BASE + "/x/tv/account/myinfo?access_key="
                + enc(accessKey == null ? "" : accessKey);
    }

    /** /x/tv/user/combine（官方 VipUserCombineInfo 数据源）。 */
    static String combineUrl(String accessKey) {
        return BASE + "/x/tv/user/combine?access_key="
                + enc(accessKey == null ? "" : accessKey);
    }

    /** login_guide_type 官方来源：ContentFilterSwitch.getSwitchFilter() 读
     *  SharedPreferences(content_filter/switch_flag)，默认 "0"（smali:217-251）。
     *  本应用无该偏好存储 → 按官方默认 "0"（未证实用户改过的值）。 */
    static final String LOGIN_GUIDE_TYPE_DEFAULT = "0";

    /** /x/tv/cheese/fav/list（官方 personal/b.smali B() QueryMap：
     *  access_key + appkey(BiliConfig.getAccessKey()，TV appkey 口径同
     *  TvAuthClient.APPKEY) + ps=4 + login_guide_type；官方无 pn）。 */
    static String cheeseFavListUrl(String accessKey) {
        return BASE + "/x/tv/cheese/fav/list?access_key="
                + enc(accessKey == null ? "" : accessKey)
                + "&appkey=" + enc(TvAuthClient.APPKEY)
                + "&ps=4&login_guide_type=" + LOGIN_GUIDE_TYPE_DEFAULT;
    }

    /** /x/tv/to_views（官方 personal/b.smali J0() → getWatchLater：
     *  access_key + pn=1 + ps=50(0x32) + login_guide_type）。 */
    static String watchLaterUrl(String accessKey, int pn) {
        return watchLaterUrl(accessKey, pn, 50);
    }

    /** /x/tv/to_views 分页版：参数/钳制/编码统一走 {@link WatchLaterLogic#buildUrl}
     *  （官方 WatchLaterFragment.P1 用 ps=0x64=100，分页入口传 100；
     *  旧二参版 ps=50 保留兼容 MinePageTest 与历史调用）。 */
    static String watchLaterUrl(String accessKey, int pn, int ps) {
        return WatchLaterLogic.buildUrl(BASE, accessKey, pn, ps, LOGIN_GUIDE_TYPE_DEFAULT);
    }

    /** /x/tv/follow（官方 personal/b.smali L()/a1() → getBangumiFollow：
     *  access_key + follow_type + pn=1 + ps=50(0x32) + login_guide_type
     *  + input_scene=0）。 */
    static String followUrl(String accessKey, int followType, int pn) {
        return BASE + "/x/tv/follow?access_key="
                + enc(accessKey == null ? "" : accessKey)
                + "&follow_type=" + followType + "&pn=" + Math.max(1, pn)
                + "&ps=50&login_guide_type=" + LOGIN_GUIDE_TYPE_DEFAULT
                + "&input_scene=0";
    }

    public static void fetchPersonalCenter(String accessKey,
                                           Callback<Models.PersonalCenterData> cb) {
        get(personalCenterUrl(accessKey),
                new TypeToken<Models.Envelope<Models.PersonalCenterData>>() {
                }.getType(), null, cb);
    }

    public static void fetchMyInfo(String accessKey, Callback<Models.AccountInfo> cb) {
        get(myInfoUrl(accessKey),
                new TypeToken<Models.Envelope<Models.AccountInfo>>() {
                }.getType(), null, cb);
    }

    public static void fetchCombine(String accessKey, Callback<Models.VipCombineData> cb) {
        get(combineUrl(accessKey),
                new TypeToken<Models.Envelope<Models.VipCombineData>>() {
                }.getType(), null, cb);
    }

    /** 三大容器回原始文本：字段结构未逐一证实，MinePageLogic 只判定非空。 */
    public static void fetchCheeseFavList(String accessKey, final Callback<String> cb) {
        getRaw(cheeseFavListUrl(accessKey), cb);
    }

    public static void fetchWatchLater(String accessKey, final Callback<String> cb) {
        getRaw(watchLaterUrl(accessKey, 1), cb);
    }

    /**
     * 稍后再看分页（官方 WatchLaterFragment.P1：pn 起 1、ps=0x64=100、
     * access_key 空则照传、login_guide_type=ContentFilterSwitch 默认 "0"）。
     * 走 getRaw 通道（Cookie 携带 + access_key 日志脱敏），响应由
     * {@link WatchLaterLogic#parseEnvelope} 解析：非零 code / 畸形 /
     * data 缺失一律 onError（保留服务端 message），不静默返空。
     */
    public static void fetchWatchLaterPaged(String accessKey, int pn, int ps,
                                            final Callback<Models.WatchLaterContent> cb) {
        getRaw(watchLaterUrl(accessKey, pn, ps), new Callback<String>() {
            @Override
            public void onSuccess(String raw) {
                WatchLaterLogic.Parsed parsed = WatchLaterLogic.parseEnvelope(raw);
                if (parsed.isSuccess()) {
                    cb.onSuccess(parsed.content);
                } else {
                    cb.onError(parsed.message == null ? "稍后再看数据解析失败" : parsed.message);
                }
            }

            @Override
            public void onError(String reason) {
                cb.onError(reason);
            }
        });
    }

    public static void fetchFollow(String accessKey, int followType, final Callback<String> cb) {
        getRaw(followUrl(accessKey, followType, 1), cb);
    }

    // ------------------------------------------------------------ 版本升级（Phase 2，code 1）

    /** GET /x/tv/upgradeV2 URL：参数/顺序/缺省策略见 {@link UpgradeLogic}。
     *  无 access_key、无签名；channel 简化为 {@link PassportCrypto#CHANNEL}。 */
    static String upgradeV2Url(String model, int sdkInt, String channel,
                               String sysver, String brand) {
        return UpgradeLogic.buildUpgradeV2Url(PassportCrypto.MOBI_APP, model, sdkInt,
                channel, sysver, brand);
    }

    /** 检查升级（官方 b.l）：Build 值 + PassportCrypto 渠道口径，经 getRaw 统一
     *  通道取原始文本后由 {@link UpgradeLogic#parseUpgradeInfo} 解析——
     *  null/空/code!=0/畸形统一 onError，MineActivity 按「已经是最新版本」
     *  处理（与官方 null/错误最终 Toast 口径一致）。日志经 redactAccessKey
     *  脱敏（本 URL 无 access_key，同口径防御）。 */
    public static void fetchUpgradeV2(final Callback<Models.BiliUpgradeInfoV2> cb) {
        if (cb == null) {
            return;
        }
        String url = upgradeV2Url(
                Build.MODEL, Build.VERSION.SDK_INT, PassportCrypto.CHANNEL,
                Build.VERSION.RELEASE, Build.BRAND);
        getRaw(url, new Callback<String>() {
            @Override
            public void onSuccess(String text) {
                Models.BiliUpgradeInfoV2 info = UpgradeLogic.parseUpgradeInfo(text);
                if (info == null) {
                    cb.onError("接口数据为空");
                } else {
                    cb.onSuccess(info);
                }
            }

            @Override
            public void onError(String reason) {
                cb.onError(reason);
            }
        });
    }

    // ------------------------------------------------------------ 通知中心（Phase 2，code 14）

    /** GET /x/tv/message/list（官方 YstSecondaryApiService.fetchNotifications：
     *  @Query access_key / cursor_id（int）/ type（int），参数顺序同官方）。
     *  无 access_key 时官方仍传 ""（SystemNotificationFragment.smali:6-8：
     *  accessKey 为 null → ""），本方法同口径。 */
    static String notificationListUrl(String accessKey, int cursorId, int type) {
        return BASE + "/x/tv/message/list?access_key="
                + enc(accessKey == null ? "" : accessKey)
                + "&cursor_id=" + cursorId
                + "&type=" + type;
    }

    public static void fetchNotifications(String accessKey, int cursorId, int type,
                                          Callback<Models.NotificationsResponse> cb) {
        if (cb == null) {
            return;
        }
        // 生产解析走 NotificationCenterLogic.parseNotificationsResponse（与 JVM
        // 单测同一路径，不再经 Envelope<T> 分流）：非数字 / 非 0 code、data
        // 缺失或非对象统一返回 null → onError，不抛异常、不以假数据填充。
        getRaw(notificationListUrl(accessKey, cursorId, type),
                new Callback<String>() {
                    @Override
                    public void onSuccess(String text) {
                        Models.NotificationsResponse parsed =
                                NotificationCenterLogic.parseNotificationsResponse(text);
                        if (parsed == null) {
                            cb.onError("接口数据为空");
                        } else {
                            cb.onSuccess(parsed);
                        }
                    }

                    @Override
                    public void onError(String reason) {
                        cb.onError(reason);
                    }
                });
    }

    /** POST /x/tv/message/read/one（官方 submitReadIt：@Field access_key /
     *  id（int），@FormUrlEncoded）。成功响应无 data（GeneralResponse<Void>），
     *  allowNullData=true，code==0 即成功。 */
    public static void submitReadIt(String accessKey, int id,
                                    Callback<com.google.gson.JsonElement> cb) {
        if (cb == null) {
            return;
        }
        Map<String, String> fields = new HashMap<String, String>();
        fields.put("access_key", accessKey == null ? "" : accessKey);
        fields.put("id", String.valueOf(id));
        postForm(BASE + "/x/tv/message/read/one", fields,
                new TypeToken<Models.Envelope<com.google.gson.JsonElement>>() {
                }.getType(), true, cb);
    }

    /** POST /x/tv/message/read/all（官方 submitReadAll：@Field access_key /
     *  type（int），@FormUrlEncoded）。成功响应无 data，allowNullData=true。 */
    public static void submitReadAll(String accessKey, int type,
                                     Callback<com.google.gson.JsonElement> cb) {
        if (cb == null) {
            return;
        }
        Map<String, String> fields = new HashMap<String, String>();
        fields.put("access_key", accessKey == null ? "" : accessKey);
        fields.put("type", String.valueOf(type));
        postForm(BASE + "/x/tv/message/read/all", fields,
                new TypeToken<Models.Envelope<com.google.gson.JsonElement>>() {
                }.getType(), true, cb);
    }

    /** /x/tv/personal_center/help_self（官方 YstUIApiServices.getHelpSelf，
     *  GET 无 @Query 参数；返回 Envelope&lt;HelpFeedbackData&gt; 原始文本，
     *  解析由 {@link HelpPageLogic#resolveTabs} 负责）。 */
    static String helpSelfUrl() {
        return BASE + "/x/tv/personal_center/help_self";
    }

    /**
     * 帮助与反馈 Tab 数据：无参数 GET，原始文本回调（Envelope 结构由调用方
     * 解析）。无 access_key 时是否需登录未证实——照调，走 {@link #getRaw}
     * 统一通道（Cookie 鉴权、日志脱敏、非 2xx/IO 失败走 onError），不静默返空。
     */
    public static void fetchHelpTabAndContent(final Callback<String> cb) {
        if (cb == null) {
            return;
        }
        getRaw(helpSelfUrl(), cb);
    }

    /** /x/tv/short_feedback_docs（官方 YstUIApiServices.shortFeedbackDoc，
     *  GET 无 @Query 参数；返回 GeneralResponse&lt;List&lt;FeedBackTipRes&gt;&gt;
     *  原始文本，解析由 {@link HelpPageLogic#parseFeedbackDocs} 负责）。 */
    static String shortFeedbackDocsUrl() {
        return BASE + "/x/tv/short_feedback_docs";
    }

    /**
     * 短反馈引导文案：无参数 GET，原始文本回调（Envelope 结构由调用方
     * tolerant 解析）。走 {@link #getRaw} 统一通道（Cookie 鉴权、日志
     * 脱敏、非 2xx/IO 失败走 onError），失败不静默返空。
     */
    public static void fetchShortFeedbackDocs(final Callback<String> cb) {
        if (cb == null) {
            return;
        }
        getRaw(shortFeedbackDocsUrl(), cb);
    }

    static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            return s;
        }
    }

    private static boolean isEmptyStr(String s) {
        return s == null || s.isEmpty();
    }

    /** 日志脱敏：access_key / guest_access_key 均等同账号凭据，绝不写入 logcat。 */
    static String redactAccessKey(String url) {
        if (url == null) {
            return "";
        }
        return url.replaceAll("([?&](?:access_key|guest_access_key)=)[^&]*", "$1***");
    }

    /** 官方 TV 搜索：GET /x/tv/search/v2，回原始响应文本（SearchActivity 解析
     *  tab_info/result_v2/pageinfo/search_trace；非 web search/type）。 */
    public static void fetchTvSearch(String keyword, int page, String searchType, String order,
                                     String keywordFrom, String term, int sugIndex,
                                     String searchTrace, String itemType, String itemId,
                                     String pagesize, String sugFrom, String accessKey,
                                     final Callback<String> cb) {
        getRaw(tvSearchUrl(keyword, page, searchType, order, keywordFrom, term, sugIndex,
                searchTrace, itemType, itemId, pagesize, sugFrom, accessKey), cb);
    }

    /** 官方 TV 默认页推荐词（rec_words）：回原始响应文本。 */
    public static void fetchTvRecommendWords(String historyItems, String accessKey,
                                             String searchTrace, String query,
                                             String searchQuery, int queryType,
                                             String hintQuery, final Callback<String> cb) {
        getRaw(tvRecommendUrl(historyItems, accessKey, searchTrace, query,
                searchQuery, queryType, hintQuery), cb);
    }

    /** 官方 /x/tv/suggest 单条联想（SuggestParser: result.tag[]）。 */
    public static final class TvSuggestItem {
        public String name = "";
        public String value = "";
        public String itemType = "";
        public String itemId = "";
        public String sugFrom = "";
        public String type = "";
        public String typeString = "";
        public String spid = "";
        public String ref = "";

        /** 展示/检索词：优先官方 name（SuggestParser 解析字段；缓存键亦为 name），
         *  缺失时回退 value。 */
        public String word() {
            String w = !isEmptyStr(name) ? name : value;
            return w == null ? "" : w.trim();
        }
    }

    /** 官方 /x/tv/suggest 响应（SuggestParser + result.historys + search_trace）。 */
    public static final class TvSuggestResult {
        public final List<TvSuggestItem> items = new ArrayList<>();
        public String historyTitle = "";
        public int historyShowSize = -1;
        public final List<String> historyList = new ArrayList<>();
        public String searchTrace = "";
    }

    /**
     * 解析官方 /x/tv/suggest 响应（纯函数，可单测）：
     * result.tag[]（spid/ref/name/value/item_type/item_id/sug_from/type/upper）、
     * result.historys（title/show_size/list）、顶层 search_trace。
     * code!=0 / 非法 JSON 抛 RuntimeException（调用方转 onError，不得包装成空成功）。
     */
    static TvSuggestResult parseTvSuggest(String text) {
        if (isEmptyStr(text)) {
            throw new RuntimeException("suggest 响应为空");
        }
        JsonObject root = JsonParser.parseString(text).getAsJsonObject();
        JsonElement codeEl = root.get("code");
        if (codeEl == null || !codeEl.isJsonPrimitive()) {
            throw new RuntimeException("suggest 响应缺少 code");
        }
        int code = codeEl.getAsInt();
        if (code != 0) {
            throw new RuntimeException("suggest 接口 code=" + code);
        }
        TvSuggestResult out = new TvSuggestResult();
        JsonElement resultEl = root.get("result");
        if (resultEl != null && resultEl.isJsonObject()) {
            JsonObject result = resultEl.getAsJsonObject();
            JsonElement tagEl = result.get("tag");
            if (tagEl != null && tagEl.isJsonArray()) {
                for (JsonElement it : tagEl.getAsJsonArray()) {
                    if (it == null || !it.isJsonObject()) {
                        continue;
                    }
                    JsonObject o = it.getAsJsonObject();
                    TvSuggestItem item = new TvSuggestItem();
                    item.name = optStr(o, "name");
                    item.value = optStr(o, "value");
                    item.itemType = optStr(o, "item_type");
                    item.itemId = optStr(o, "item_id");
                    item.sugFrom = optStr(o, "sug_from");
                    item.type = optStr(o, "type");
                    item.typeString = "upper".equals(item.type) ? "UP主" : "";
                    item.spid = optStr(o, "spid");
                    item.ref = optStr(o, "ref");
                    if (!item.word().isEmpty()) {
                        out.items.add(item);
                    }
                }
            }
            JsonElement histEl = result.get("historys");
            if (histEl != null && histEl.isJsonObject()) {
                JsonObject hist = histEl.getAsJsonObject();
                out.historyTitle = optStr(hist, "title");
                out.historyShowSize = (int) optLong(hist, "show_size", -1L);
                JsonElement listEl = hist.get("list");
                if (listEl != null && listEl.isJsonArray()) {
                    for (JsonElement el : listEl.getAsJsonArray()) {
                        String w = extractSuggestHistoryWord(el);
                        if (!w.isEmpty()) {
                            out.historyList.add(w);
                        }
                    }
                }
            }
        }
        JsonElement traceEl = root.get("search_trace");
        if (traceEl != null && traceEl.isJsonPrimitive()) {
            String t = traceEl.getAsString();
            out.searchTrace = t == null ? "" : t;
        }
        return out;
    }

    /**
     * 响应处理入口（解析失败/业务失败均走 onError，禁止再包装成 onSuccess 空列表）；
     * 抽为包内静态方法便于 JVM 单测验证失败语义。
     */
    static void handleTvSuggestResponse(String text, final Callback<TvSuggestResult> cb) {
        TvSuggestResult result;
        try {
            result = parseTvSuggest(text);
        } catch (RuntimeException e) {
            Log.w(TAG, "tv suggest parse failed", e);
            cb.onError("联想响应解析失败");
            return;
        }
        cb.onSuccess(result);
    }

    private static String optStr(JsonObject o, String key) {
        if (o == null) {
            return "";
        }
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonPrimitive()) {
            return "";
        }
        String s = e.getAsString();
        return s == null ? "" : s.trim();
    }

    private static long optLong(JsonObject o, String key, long def) {
        if (o == null) {
            return def;
        }
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonPrimitive()) {
            return def;
        }
        try {
            return e.getAsLong();
        } catch (RuntimeException ex) {
            return def;
        }
    }

    private static String extractSuggestHistoryWord(JsonElement el) {
        if (el == null) {
            return "";
        }
        if (el.isJsonPrimitive()) {
            String s = el.getAsString();
            return s == null ? "" : s.trim();
        }
        if (!el.isJsonObject()) {
            return "";
        }
        JsonObject o = el.getAsJsonObject();
        for (String k : new String[]{"name", "value", "keyword", "word", "title"}) {
            String s = optStr(o, k);
            if (!s.isEmpty()) {
                return s;
            }
        }
        return "";
    }

    /** 官方 TV 输入联想：解析 result.tag[] 元数据（item_type/item_id/sug_from）、
     *  historys 与 search_trace；解析失败走 onError。 */
    public static void fetchTvSuggest(String term, String searchTrace, String historyItems,
                                      String accessKey,
                                      final Callback<TvSuggestResult> cb) {
        getRaw(tvSuggestUrl(term, searchTrace, historyItems, accessKey),
                new Callback<String>() {
                    @Override
                    public void onSuccess(String text) {
                        handleTvSuggestResponse(text, cb);
                    }

                    @Override
                    public void onError(String reason) {
                        cb.onError(reason);
                    }
                });
    }

    /** 官方 TV 助手二维码：POST /x/tv/assistant/qrcode（source=2）。
     *  返回原始响应文本（即使业务 code=-400，data.qr_panel 仍带状态文案/引导）。 */
    public static void fetchTvAssistantQr(final String accessKey,
                                          final Callback<String> cb) {
        String url = tvAssistantQrUrl(accessKey);
        Map<String, String> fields = new HashMap<>();
        fields.put("source", "2");
        postRaw(url, fields, cb);
    }

    public static void fetchSearchTrending(final Callback<java.util.List<String>> cb) {
        get(BASE + "/x/web-interface/search/square?limit=10",
                new TypeToken<Models.Envelope<com.google.gson.JsonElement>>() {
                }.getType(), "buvid3=" + Prefs.buvid3(), new Callback<com.google.gson.JsonElement>() {
                    @Override
                    public void onSuccess(com.google.gson.JsonElement data) {
                        java.util.List<String> words = new java.util.ArrayList<>();
                        try {
                            if (data != null && data.isJsonObject()) {
                                com.google.gson.JsonObject root = data.getAsJsonObject();
                                com.google.gson.JsonElement list = root.get("list");
                                // square 接口词条在 data.trending.list[]；兼容旧 data.list[] 结构。
                                com.google.gson.JsonElement trending = root.get("trending");
                                if ((list == null || !list.isJsonArray())
                                        && trending != null && trending.isJsonObject()) {
                                    list = trending.getAsJsonObject().get("list");
                                }
                                if (list != null && list.isJsonArray()) {
                                    for (com.google.gson.JsonElement it : list.getAsJsonArray()) {
                                        if (!it.isJsonObject()) {
                                            continue;
                                        }
                                        com.google.gson.JsonObject o = it.getAsJsonObject();
                                        String[] keys = {"show_name", "word", "title", "keyword", "name"};
                                        for (String k : keys) {
                                            com.google.gson.JsonElement v = o.get(k);
                                            if (v != null && v.isJsonPrimitive() && v.getAsString().trim().length() > 0) {
                                                words.add(v.getAsString().trim());
                                                break;
                                            }
                                        }
                                    }
                                }
                            }
                        } catch (RuntimeException e) {
                            Log.w(TAG, "trending parse failed", e);
                        }
                        cb.onSuccess(words);
                    }

                    @Override
                    public void onError(String reason) {
                        cb.onError(reason);
                    }
                });
    }

    /** 联想接口域名（fix-search2：s.search.bilibili.com 联想服务，独立于 api.bilibili.com）。 */
    private static final String SUGGEST_BASE = "https://s.search.bilibili.com";

    /**
     * 「猜你想搜」输入联想（fix-search2 P2）。s.search.bilibili.com/main/suggest?term=&main_ver=v1
     * （实测 code=0，result.tag[].value 为词条；name 字段带 <em> 高亮 HTML 不采用）。
     * 响应为顶层 code+result 结构（非标准 Envelope），走 {@link #getRaw} 自行解析。
     * 风控/不可用 → cb.onError，由调用方保持现状或按空态处理。
     */
    public static void fetchSearchSuggest(final String term, final Callback<java.util.List<String>> cb) {
        fetchTvSuggest(term, "", "", "", new Callback<TvSuggestResult>() {
            @Override
            public void onSuccess(TvSuggestResult data) {
                List<String> words = new ArrayList<>();
                if (data != null) {
                    Set<String> seen = new HashSet<>();
                    for (TvSuggestItem item : data.items) {
                        if (item == null) {
                            continue;
                        }
                        String w = item.word();
                        if (!w.isEmpty() && seen.add(w) && words.size() < 8) {
                            words.add(w);
                        }
                    }
                }
                cb.onSuccess(words);
            }

            @Override
            public void onError(String reason) {
                cb.onError(reason);
            }
        });
    }

    /**
     * 原始文本 GET（联想等非 Envelope 结构接口专用）：直接回响应体文本；
     * HTTP 非 2xx / IO 失败 / 回调异常一律 postError（与 {@link #get} 同口径）。
     * 鉴权同 {@link #get}：携带 AuthSession Cookie 头（登录后 SESSDATA 等），
     * 不再仅靠 access_key 查询参数；失败记录日志后 postError，不静默返空。
     */
    private static void getRaw(String url, final Callback<String> cb) {
        Request.Builder builder = base(url);
        String authCookie = AuthSession.getCookieHeader();
        if (authCookie != null && !authCookie.isEmpty()) {
            builder.header("Cookie", authCookie);
        }
        Request request = builder.get().build();
        Log.d(TAG, "GET " + redactAccessKey(url));
        HTTP.newCall(request).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                Log.w(TAG, "request failed: " + redactAccessKey(url), e);
                String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                postError(cb, "网络请求失败：" + detail);
            }

            @Override
            public void onResponse(Call call, Response response) {
                try {
                    ResponseBody body = response.body();
                    String text = body == null ? "" : body.string();
                    if (!response.isSuccessful()) {
                        Log.w(TAG, "HTTP " + response.code() + " " + redactAccessKey(url));
                        postError(cb, "HTTP " + response.code());
                        return;
                    }
                    final String t = text;
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                cb.onSuccess(t);
                            } catch (RuntimeException re) {
                                Log.e(TAG, "onSuccess callback crashed", re);
                                postError(cb, "数据处理异常：" + safeMsg(re));
                            }
                        }
                    });
                } catch (IOException e) {
                    postError(cb, "响应读取失败：" + safeMsg(e));
                }
            }
        });
    }

    /** 原始文本表单 POST（业务 code!=0 仍需读取 data 的场景，如 TV 助手二维码）。 */
    private static void postRaw(String url, Map<String, String> fields,
                                final Callback<String> cb) {
        FormBody.Builder fb = new FormBody.Builder();
        if (fields != null) {
            for (Map.Entry<String, String> e : fields.entrySet()) {
                fb.add(e.getKey(), e.getValue() == null ? "" : e.getValue());
            }
        }
        Request request = base(url).post(fb.build()).build();
        Log.d(TAG, "POST " + redactAccessKey(url));
        HTTP.newCall(request).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                postError(cb, "网络请求失败：" + detail);
            }

            @Override
            public void onResponse(Call call, Response response) {
                try {
                    ResponseBody body = response.body();
                    String text = body == null ? "" : body.string();
                    if (!response.isSuccessful()) {
                        postError(cb, "HTTP " + response.code());
                        return;
                    }
                    final String t = text;
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                cb.onSuccess(t);
                            } catch (RuntimeException re) {
                                Log.e(TAG, "onSuccess callback crashed", re);
                                postError(cb, "数据处理异常：" + safeMsg(re));
                            }
                        }
                    });
                } catch (IOException e) {
                    postError(cb, "响应读取失败：" + safeMsg(e));
                }
            }
        });
    }

    // ---------------------------------------------------------------- 登录 / 大会员

    /** nav：登录态 + 用户信息（uname/face/vipStatus/vipType/vipDueDate）。登录后自动带 Cookie。 */
    public static void fetchNav(Callback<Models.NavData> cb) {
        get(BASE + "/x/web-interface/nav",
                new TypeToken<Models.Envelope<Models.NavData>>() {
                }.getType(), null, cb);
    }

    /** 二维码登录：生成 qrcode_key + 扫码页 url（无需登录态）。 */
    public static void qrcodeGenerate(Callback<Models.QrCode> cb) {
        get(PASSPORT + "/x/passport-login/web/qrcode/generate",
                new TypeToken<Models.Envelope<Models.QrCode>>() {
                }.getType(), null, cb);
    }

    /**
     * 二维码登录：轮询扫码状态。
     * data.code：86101 未扫码 / 86090 已扫码待确认 / 86038 二维码已失效 / 0 登录成功。
     * 成功时登录 Cookie 在响应的 Set-Cookie 头中，一并带回。
     */
    public static void qrcodePoll(final String qrcodeKey,
                                  final Callback<Models.QrPollResult> cb) {
        String url = PASSPORT + "/x/passport-login/web/qrcode/poll?qrcode_key=" + qrcodeKey;
        Request request = base(url).get().build();
        Log.d(TAG, "GET " + url);
        HTTP.newCall(request).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                try {
                    Log.w(TAG, "qrcode poll failed: " + url, e);
                    String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    postError(cb, "网络请求失败：" + detail);
                } catch (RuntimeException re) {
                    postError(cb, "轮询处理异常：" + safeMsg(re));
                }
            }

            @Override
            public void onResponse(Call call, Response response) {
                try {
                    ResponseBody body = response.body();
                    String text = body == null ? "" : body.string();
                    if (!response.isSuccessful()) {
                        postError(cb, "HTTP " + response.code());
                        return;
                    }
                    Models.Envelope<Models.QrPollData> env = GSON.fromJson(text,
                            new TypeToken<Models.Envelope<Models.QrPollData>>() {
                            }.getType());
                    final Models.QrPollResult result = new Models.QrPollResult();
                    result.setCookies = response.headers("Set-Cookie");
                    if (env == null || env.data == null) {
                        result.code = -1;
                        result.message = "轮询响应解析失败";
                    } else {
                        result.code = env.data.code;
                        result.message = env.data.message;
                    }
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                cb.onSuccess(result);
                            } catch (RuntimeException re) {
                                Log.e(TAG, "qrcode poll callback crashed", re);
                                postError(cb, "轮询数据处理异常：" + safeMsg(re));
                            }
                        }
                    });
                } catch (JsonSyntaxException e) {
                    Log.w(TAG, "qrcode poll json parse failed: " + url, e);
                    postError(cb, "轮询响应解析失败");
                } catch (IOException e) {
                    Log.w(TAG, "qrcode poll read body failed: " + url, e);
                    postError(cb, "响应读取失败：" + e.getMessage());
                } catch (RuntimeException re) {
                    Log.e(TAG, "qrcode poll response handling crashed: " + url, re);
                    postError(cb, "轮询响应处理异常：" + safeMsg(re));
                } finally {
                    response.close();
                }
            }
        });
    }

    /**
     * 播放地址（DASH）：qn 取 80/112/120，fnval=4048 + platform=pc。
     * 登录大会员才有 1080P+/4K；匿名会被钳到 480P（勘察结论 4c）。
     */
    public static void fetchPlayUrlDash(String bvid, long cid, int qn,
                                        Callback<Models.PlayurlData> cb) {
        get(BASE + "/x/player/playurl?bvid=" + bvid + "&cid=" + cid + "&qn=" + qn
                        + "&fnval=4048&fnver=0&platform=pc&high_quality=1"
                        + (qn >= Prefs.QN_4K ? "&fourk=1" : ""),
                new TypeToken<Models.Envelope<Models.PlayurlData>>() {
                }.getType(), null, cb);
    }

    /**
     * pgc（会员专享/番剧）播放地址：响应业务数据在 result 字段（非 data）。
     * 匿名/非会员高清晰度会 is_preview=1（仅试看）或返回 -403/-404。
     */
    public static void fetchPgcPlayUrl(long epId, int qn,
                                       final Callback<Models.PlayurlData> cb) {
        String url = BASE + "/pgc/player/web/playurl?ep_id=" + epId + "&qn=" + qn
                + "&fnval=4048&fnver=0&platform=pc&high_quality=1"
                + (qn >= Prefs.QN_4K ? "&fourk=1" : "");
        Request.Builder builder = base(url);
        // pgc 会员专享判定依赖登录 Cookie：不带会被当匿名，只给试看流
        String authCookie = AuthSession.getCookieHeader();
        if (authCookie != null) {
            builder.header("Cookie", authCookie);
        }
        Request request = builder.get().build();
        Log.d(TAG, "GET " + url + " (cookie=" + (authCookie != null ? "yes" : "no") + ")");
        HTTP.newCall(request).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                try {
                    Log.w(TAG, "pgc playurl failed: " + url, e);
                    String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    postError(cb, "网络请求失败：" + detail);
                } catch (RuntimeException re) {
                    postError(cb, "请求处理异常：" + safeMsg(re));
                }
            }

            @Override
            public void onResponse(Call call, Response response) {
                try {
                    ResponseBody body = response.body();
                    String text = body == null ? "" : body.string();
                    if (!response.isSuccessful()) {
                        postError(cb, "HTTP " + response.code());
                        return;
                    }
                    Models.PgcEnvelope<Models.PlayurlData> env = GSON.fromJson(text,
                            new TypeToken<Models.PgcEnvelope<Models.PlayurlData>>() {
                            }.getType());
                    if (env == null) {
                        postError(cb, "响应解析为空");
                        return;
                    }
                    if (env.code != 0) {
                        // 带上 code 便于上层识别 -403/-404（会员专享限制）
                        postError(cb, "code=" + env.code
                                + (env.message == null || env.message.isEmpty() ? "" : " " + env.message));
                        return;
                    }
                    if (env.result == null) {
                        postError(cb, "pgc 数据为空");
                        return;
                    }
                    final Models.PlayurlData data = env.result;
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                cb.onSuccess(data);
                            } catch (RuntimeException re) {
                                Log.e(TAG, "pgc playurl callback crashed", re);
                                postError(cb, "数据处理异常：" + safeMsg(re));
                            }
                        }
                    });
                } catch (JsonSyntaxException e) {
                    Log.w(TAG, "pgc playurl json parse failed: " + url, e);
                    postError(cb, "响应解析失败");
                } catch (IOException e) {
                    Log.w(TAG, "pgc playurl read body failed: " + url, e);
                    postError(cb, "响应读取失败：" + e.getMessage());
                } catch (RuntimeException re) {
                    Log.e(TAG, "pgc playurl response handling crashed: " + url, re);
                    postError(cb, "响应处理异常：" + safeMsg(re));
                } finally {
                    response.close();
                }
            }
        });
    }

    // ---------------------------------------------------------------- TV playurl clip（907 跳过片头片尾）

    /**
     * TV 播放地址仅取 clip 分段（907）：{@code GET https://api.bilibili.com/x/tv/playurl}，
     * 与现有 web playurl 流请求并行，失败不影响播放。公共参数 + 业务参数
     * 拼装见 {@link #buildTvPlayUrlClipParams}（纯函数可单测）；签名复用
     * {@link TvAuthClient#signParams}（TreeMap 字典序 + RFC 3986 + appsec MD5）。
     * access_key 仅在 TV 凭据有效（{@link TvAuthStore#isValid}）且非空时带，
     * 游客态亦可用。响应 {@code data.clip == null}（UGC 恒 null）走
     * {@code onError("clip missing: ...")}，与网络/HTTP/code/解析失败的
     * onError 区分日志；调用方一律静默不设 clip、不影响播放。
     *
     * @param type     playurl_type：1=UGC（objectId=aid）/ 2=PGC（objectId=ep_id）
     * @param objectId type 1=aid、type 2=ep_id
     * @param cid      分 P cid
     * @param ogvAid   type 2=avid；type 1 传空串
     * @param seasonId type 2 时的季编号（&gt;0 才下发 season_id）
     */
    public static void fetchTvPlayUrlClip(int type, long objectId, long cid,
                                          String ogvAid, long seasonId,
                                          final Callback<Models.PlayurlData> cb) {
        if (cb == null) {
            return;
        }
        if ((type != 1 && type != 2) || objectId <= 0 || cid <= 0) {
            // 与真实缺失（"clip missing:"，响应合法但 data.clip 为空）区分前缀：
            // 非法参数是调用方错误，走 PlayerActivity 的 Log.w 路径而非 Log.i 缺失。
            postError(cb, "clip invalid params: 参数无效（type=" + type
                    + ", object_id=" + objectId + ", cid=" + cid + "）");
            return;
        }
        String accessKey = null;
        try {
            if (TvAuthStore.isValid()) {
                String key = TvAuthStore.accessKey();
                if (key != null && !key.trim().isEmpty()) {
                    accessKey = key;
                }
            }
        } catch (RuntimeException re) {
            Log.w(TAG, "tv playurl clip: TvAuthStore 读取失败，游客态请求", re);
        }
        Map<String, String> params = buildTvPlayUrlClipParams(type, objectId, cid,
                ogvAid, seasonId, accessKey,
                System.currentTimeMillis() / 1000L, Build.VERSION.SDK_INT);
        String url;
        try {
            params.put("sign", TvAuthClient.signParams(params, TvAuthClient.APPSEC));
            url = tvPlayUrlClipUrl(params);
        } catch (RuntimeException re) {
            Log.e(TAG, "tv playurl clip: 签名失败", re);
            postError(cb, "clip 请求签名失败：" + safeMsg(re));
            return;
        }
        Request request = new Request.Builder()
                .url(url)
                .header("User-Agent", TV_UA)
                .header("Accept", "application/json, text/plain, */*")
                .get()
                .build();
        HTTP.newCall(request).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                Log.w(TAG, "tv playurl clip failed (network, playback unaffected)", e);
                String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                postError(cb, "网络请求失败：" + detail);
            }

            @Override
            public void onResponse(Call call, Response response) {
                try {
                    ResponseBody body = response.body();
                    String text = body == null ? "" : body.string();
                    if (!response.isSuccessful()) {
                        Log.w(TAG, "tv playurl clip HTTP " + response.code()
                                + " (playback unaffected)");
                        postError(cb, "HTTP " + response.code());
                        return;
                    }
                    Models.Envelope<Models.PlayurlData> env = GSON.fromJson(text,
                            new TypeToken<Models.Envelope<Models.PlayurlData>>() {
                            }.getType());
                    if (env == null) {
                        postError(cb, "响应解析为空");
                        return;
                    }
                    if (env.code != 0) {
                        Log.w(TAG, "tv playurl clip code=" + env.code
                                + " (playback unaffected)");
                        postError(cb, "code=" + env.code
                                + (env.message == null || env.message.isEmpty()
                                ? "" : " " + env.message));
                        return;
                    }
                    if (env.data == null || env.data.clip == null) {
                        // 响应合法但无 clip 分段（UGC 恒 null）：与网络失败区分，
                        // 调用方静默不设 clip，不视为成功也不阻断播放。
                        Log.i(TAG, "tv playurl clip missing: data.clip null"
                                + " (type=" + type + ", object_id=" + objectId + ")");
                        postError(cb, "clip missing: data.clip 为空");
                        return;
                    }
                    final Models.PlayurlData data = env.data;
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                cb.onSuccess(data);
                            } catch (RuntimeException re) {
                                Log.e(TAG, "tv playurl clip callback crashed", re);
                                postError(cb, "数据处理异常：" + safeMsg(re));
                            }
                        }
                    });
                } catch (JsonSyntaxException e) {
                    Log.w(TAG, "tv playurl clip json parse failed", e);
                    postError(cb, "响应解析失败");
                } catch (IOException e) {
                    Log.w(TAG, "tv playurl clip read body failed", e);
                    postError(cb, "响应读取失败：" + e.getMessage());
                } catch (RuntimeException re) {
                    Log.e(TAG, "tv playurl clip response handling crashed", re);
                    postError(cb, "响应处理异常：" + safeMsg(re));
                } finally {
                    response.close();
                }
            }
        });
    }

    /**
     * TV playurl clip 参数拼装（纯逻辑，JVM 单测）：官方 TV 拦截器公共参数
     * （platform/mobi_app/appkey/build/channel/sys_ver/brand/model/uid/
     * tv_brand）+ ts（秒级，缺失 -400）+ 业务参数。brand/model 无空格
     * （含空格签名 -3，探针实证）；season_id 仅 type 2 且 &gt;0 时下发；
     * access_key 仅非空时下发（调用方已按 TvAuthStore.isValid 门控）。
     * 返回可变 Map，不含 sign（调用方签名后经 {@link #tvPlayUrlClipUrl} 拼 URL）。
     */
    static Map<String, String> buildTvPlayUrlClipParams(int type, long objectId, long cid,
                                                        String ogvAid, long seasonId,
                                                        String accessKey, long tsSeconds,
                                                        int sysVer) {
        Map<String, String> params = new HashMap<String, String>();
        params.put("platform", "android");
        params.put("mobi_app", "android_tv_yst");
        params.put("appkey", TvAuthClient.APPKEY);
        params.put("build", TV_CLIENT_BUILD);
        params.put("channel", "master");
        params.put("sys_ver", String.valueOf(sysVer));
        params.put("brand", "Android");
        params.put("model", "TV");
        params.put("uid", "0");
        params.put("tv_brand", "master");
        params.put("ts", String.valueOf(tsSeconds));
        params.put("playurl_type", String.valueOf(type));
        params.put("object_id", String.valueOf(objectId));
        params.put("cid", String.valueOf(cid));
        params.put("ogv_aid", ogvAid == null ? "" : ogvAid);
        if (type == 2 && seasonId > 0) {
            params.put("season_id", String.valueOf(seasonId));
        }
        params.put("fnver", "0");
        params.put("fnval", "4048");
        params.put("qn", "80");
        params.put("force_host", "0");
        params.put("from_outside", "0");
        params.put("drm_tech_type", "0");
        params.put("source_type", "0");
        params.put("play_model", "0");
        params.put("is_switch_qn", "1");
        params.put("disable_ad", "0");
        params.put("ad_type", "0");
        params.put("is_portrait", "0");
        params.put("play_scene", "0");
        params.put("resource_from", "bilibili");
        if (accessKey != null && !accessKey.trim().isEmpty()) {
            params.put("access_key", accessKey);
        }
        return params;
    }

    /** 已签名参数拼 TV playurl URL（{@link #BASE} https + 字典序 + RFC 3986
     *  值编码，与签名口径一致；access_key 等敏感参数不得走明文 http）。 */
    static String tvPlayUrlClipUrl(Map<String, String> signedParams) {
        java.util.TreeMap<String, String> sorted =
                new java.util.TreeMap<String, String>(signedParams);
        StringBuilder sb = new StringBuilder(BASE + "/x/tv/playurl?");
        boolean first = true;
        for (Map.Entry<String, String> e : sorted.entrySet()) {
            if (!first) {
                sb.append('&');
            }
            first = false;
            sb.append(TvAuthClient.rfc3986Encode(e.getKey()))
                    .append('=').append(TvAuthClient.rfc3986Encode(e.getValue()));
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- 通用辅助（新增端点专用）

    /** 主线程回调 onSuccess（业务回调异常兜底转 onError）。 */
    private static <T> void postSuccess(final Callback<T> cb, final T data) {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                deliverSuccess(cb, data);
            }
        });
    }

    private static <T> void deliverSuccess(final Callback<T> cb, final T data) {
        try {
            cb.onSuccess(data);
        } catch (RuntimeException re) {
            Log.e(TAG, "callback crashed", re);
            deliverError(cb, "数据处理异常：" + safeMsg(re));
        }
    }

    private static <T> void deliverError(final Callback<T> cb, final String reason) {
        try {
            cb.onError(reason);
        } catch (RuntimeException re) {
            Log.e(TAG, "error callback crashed", re);
        }
    }

    /**
     * JSON GET 并解析 Envelope/PgcEnvelope，失败立即重试 1 次（仅新增端点使用；
     * 既有 get() 行为保持不变）。回调均在主线程。
     */
    private static <T> void getWithRetry(final String url, final Type envelopeType,
                                         final String cookie, final String referer,
                                         final Callback<T> cb) {
        if (cb == null) {
            return;
        }
        get(url, envelopeType, cookie, referer, new Callback<T>() {
            @Override
            public void onSuccess(T data) {
                deliverSuccess(cb, data);
            }

            @Override
            public void onError(String reason) {
                Log.w(TAG, "request failed, retry once: " + redactAccessKey(url)
                        + " (" + reason + ")");
                get(url, envelopeType, cookie, referer, new Callback<T>() {
                    @Override
                    public void onSuccess(T data) {
                        deliverSuccess(cb, data);
                    }

                    @Override
                    public void onError(String finalReason) {
                        deliverError(cb, finalReason);
                    }
                });
            }
        });
    }

    /**
     * 异步 GET 返回原始字节（弹幕 seg.so protobuf / list.so deflate 等非 JSON 端点）。
     * 失败（网络异常/HTTP 非 2xx/读取失败）自动重试 1 次；回调在主线程。
     */
    private static void getBytes(String url, String referer, Callback<byte[]> cb) {
        if (cb == null) {
            return;
        }
        fetchBytes(url, referer, cb, 1);
    }

    private static void fetchBytes(final String url, String referer, final Callback<byte[]> cb,
                                  final int retriesLeft) {
        Request.Builder builder = base(url, referer);
        // 登录态附 Cookie（与 get() 一致）：seg.so/list.so 匿名只返回热评子集，
        // 带登录 Cookie 才返回全量弹幕。
        String cookie = AuthSession.getCookieHeader();
        if (cookie != null && !cookie.isEmpty()) {
            builder.header("Cookie", cookie);
        }
        Request request = builder.get().build();
        Log.d(TAG, "GET " + url);
        HTTP.newCall(request).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                Log.w(TAG, "byte request failed: " + url, e);
                if (retriesLeft > 0) {
                    fetchBytes(url, referer, cb, retriesLeft - 1);
                } else {
                    postError(cb, "网络请求失败：" + detail);
                }
            }

            @Override
            public void onResponse(Call call, Response response) {
                try {
                    if (!response.isSuccessful()) {
                        final int code = response.code();
                        if (code == 304) {
                            // 304 = 该段无弹幕（seg.so 对越界/空段返回 304）：
                            // 视为空成功，不重试、不报错。
                            Log.i(TAG, "byte request 304 (empty): " + url);
                            postSuccess(cb, new byte[0]);
                            return;
                        }
                        Log.w(TAG, "byte request http " + code + ": " + url);
                        if (retriesLeft > 0) {
                            fetchBytes(url, referer, cb, retriesLeft - 1);
                        } else {
                            postError(cb, "HTTP " + code);
                        }
                        return;
                    }
                    ResponseBody body = response.body();
                    final byte[] bytes = body == null ? new byte[0] : body.bytes();
                    postSuccess(cb, bytes);
                } catch (IOException e) {
                    Log.w(TAG, "byte read failed: " + url, e);
                    if (retriesLeft > 0) {
                        fetchBytes(url, referer, cb, retriesLeft - 1);
                    } else {
                        postError(cb, "响应读取失败：" + e.getMessage());
                    }
                } catch (RuntimeException re) {
                    Log.e(TAG, "byte response handling crashed: " + url, re);
                    postError(cb, "响应处理异常：" + safeMsg(re));
                } finally {
                    response.close();
                }
            }
        });
    }

    // ---------------------------------------------------------------- 弹幕（seg.so / list.so）

    /** 渐进回调：每成功一段 seg.so 后在主线程回调该段弹幕（已按时间升序，可能为空）。 */
    public interface DanmakuBatchListener {
        void onBatch(List<DanmakuItem> batch);
    }

    private static final Comparator<DanmakuItem> PROGRESS_CMP = new Comparator<DanmakuItem>() {
        @Override
        public int compare(DanmakuItem a, DanmakuItem b) {
            return Long.compare(a.progressMs, b.progressMs);
        }
    };

    /**
     * 加载视频弹幕（seg.so protobuf），无渐进回调；段数由调用方按视频时长给出。
     */
    public static void loadDanmaku(long aid, long cid, int maxSegments,
                                   final Callback<List<DanmakuItem>> cb) {
        loadDanmaku(aid, cid, maxSegments, null, cb);
    }

    /**
     * 加载视频弹幕（seg.so protobuf，TV 端推荐）：每段覆盖 6 分钟，按视频时长
     * 计算出的 maxSegments 段请求；合并后按 progress（出现时间）升序。
     * - 每成功一段通过 onBatch 渐进回调（主线程），调用方可先显示首段；
     * - 单段失败（含内部重试 1 次）跳过该段继续，并记录失败段数；
     * - 304（该段无弹幕）视为空成功，不重试；
     * - 存在失败段时全部完成后降级一次 list.so 合并（按 id/内容去重）；
     * - 全部段失败才报错（调用方可再降级）。
     * 请求统一携带登录 Cookie（fetchBytes），登录态返回全量弹幕。
     *
     * @param aid         视频 aid（pid 参数）
     * @param cid         视频 cid（oid 参数）
     * @param maxSegments 需要加载的段数（≤0 按 1 处理）
     * @param onBatch     渐进回调（可为 null）
     */
    public static void loadDanmaku(long aid, long cid, int maxSegments,
                                   final DanmakuBatchListener onBatch,
                                   final Callback<List<DanmakuItem>> cb) {
        if (cb == null) {
            return;
        }
        final int segments = Math.max(1, maxSegments);
        fetchDanmakuSegment(aid, cid, 1, segments, new ArrayList<DanmakuItem>(),
                new int[]{0, 0}, onBatch, cb);
    }

    /** stats：[0]=成功段数（含 304 空段），[1]=失败段数。 */
    private static void fetchDanmakuSegment(long aid, long cid, int index, int total,
                                            final List<DanmakuItem> acc, final int[] stats,
                                            final DanmakuBatchListener onBatch,
                                            final Callback<List<DanmakuItem>> cb) {
        if (index > total) {
            finishDanmaku(cid, acc, stats, cb);
            return;
        }
        String url = BASE + "/x/v2/dm/web/seg.so?type=1&oid=" + cid + "&pid=" + aid
                + "&segment_index=" + index;
        getBytes(url, REFERER, new Callback<byte[]>() {
            @Override
            public void onSuccess(byte[] data) {
                stats[0]++;
                List<DanmakuItem> batch = new ArrayList<>();
                try {
                    batch.addAll(DanmakuParser.parseSegSo(data));
                } catch (RuntimeException re) {
                    // 解析器内部已做截断保护，此处仅兜底：坏段跳过不影响其它段
                    Log.w(TAG, "danmaku segment " + index + " parse skipped", re);
                }
                if (!batch.isEmpty()) {
                    Collections.sort(batch, PROGRESS_CMP);
                    acc.addAll(batch);
                    if (onBatch != null) {
                        final List<DanmakuItem> copy = batch;
                        MAIN.post(new Runnable() {
                            @Override
                            public void run() {
                                onBatch.onBatch(copy);
                            }
                        });
                    }
                }
                fetchDanmakuSegment(aid, cid, index + 1, total, acc, stats, onBatch, cb);
            }

            @Override
            public void onError(String reason) {
                stats[1]++;
                Log.w(TAG, "danmaku segment " + index + " failed: " + reason);
                fetchDanmakuSegment(aid, cid, index + 1, total, acc, stats, onBatch, cb);
            }
        });
    }

    /** 全部段请求完成：无成功段→报错；有失败段→降级 list.so 合并；否则直接返回。 */
    private static void finishDanmaku(long cid, final List<DanmakuItem> acc,
                                      final int[] stats, final Callback<List<DanmakuItem>> cb) {
        if (stats[0] == 0) {
            postError(cb, "弹幕加载失败");
            return;
        }
        if (stats[1] == 0) {
            Collections.sort(acc, PROGRESS_CMP);
            Log.i(TAG, "danmaku seg done: segments=" + stats[0] + ", items=" + acc.size());
            postSuccess(cb, acc);
            return;
        }
        Log.w(TAG, "danmaku partial: ok=" + stats[0] + ", failed=" + stats[1]
                + ", falling back to list.so merge");
        loadDanmakuLegacy(cid, new Callback<List<DanmakuItem>>() {
            @Override
            public void onSuccess(List<DanmakuItem> legacy) {
                mergeDanmaku(acc, legacy, cb);
            }

            @Override
            public void onError(String reason) {
                Log.w(TAG, "danmaku legacy merge failed: " + reason + "; keep seg partial");
                if (acc.isEmpty()) {
                    postError(cb, "弹幕加载失败");
                } else {
                    Collections.sort(acc, PROGRESS_CMP);
                    postSuccess(cb, acc);
                }
            }
        });
    }

    /** seg 已取部分 + list.so 降级结果合并：按 id（无 id 按时间+文本）去重后升序。 */
    private static void mergeDanmaku(List<DanmakuItem> segAcc, List<DanmakuItem> legacy,
                                     Callback<List<DanmakuItem>> cb) {
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (DanmakuItem it : segAcc) {
            seen.add(dedupeKey(it));
        }
        List<DanmakuItem> merged = new ArrayList<>(segAcc);
        int dup = 0;
        if (legacy != null) {
            for (DanmakuItem it : legacy) {
                if (it == null) {
                    continue;
                }
                if (seen.add(dedupeKey(it))) {
                    merged.add(it);
                } else {
                    dup++;
                }
            }
        }
        Collections.sort(merged, PROGRESS_CMP);
        Log.i(TAG, "danmaku merge: seg=" + segAcc.size()
                + (legacy == null ? 0 : legacy.size()) + ", dup=" + dup
                + ", merged=" + merged.size());
        postSuccess(cb, merged);
    }

    private static String dedupeKey(DanmakuItem it) {
        return it.id > 0 ? "id" + it.id : "tx" + it.progressMs + "|" + it.text;
    }

    /**
     * 弹幕备选通道：list.so（全片一次取，raw deflate XML；上限约 1500~1800 条，
     * 按热度排序而非时间序）。适合短视频一次性缓存或 seg.so 不可用时降级。
     */
    public static void loadDanmakuLegacy(long cid, final Callback<List<DanmakuItem>> cb) {
        if (cb == null) {
            return;
        }
        String url = BASE + "/x/v1/dm/list.so?oid=" + cid;
        getBytes(url, REFERER, new Callback<byte[]>() {
            @Override
            public void onSuccess(byte[] data) {
                try {
                    deliverSuccess(cb, DanmakuParser.parseListSo(data));
                } catch (IOException e) {
                    Log.w(TAG, "danmaku xml inflate failed", e);
                    deliverError(cb, "弹幕解析失败");
                } catch (RuntimeException re) {
                    deliverError(cb, "弹幕解析异常：" + safeMsg(re));
                }
            }

            @Override
            public void onError(String reason) {
                deliverError(cb, "弹幕加载失败：" + reason);
            }
        });
    }

    // ---------------------------------------------------------------- 评论（/x/v2/reply）

    /**
     * 主评论：/x/v2/reply（sort=2 热度；ps 上限 20；pn 从 1 起；sort=0 已弃用返回空）。
     * 匿名仅首页少量热评且无法翻页；完整分页需登录 Cookie（自动携带）。
     */
    public static void fetchComments(long aid, int page, Callback<Models.CommentPage> cb) {
        fetchComments(aid, page, cb, null);
    }

    /**
     * 主评论 + 热评/UP 置顶 rpid 回传（P2-8 评论面板角标）。
     * /x/v2/reply 的 data.top=热门评论、data.upper=UP 主置顶评论；命中者经
     * hotRpidsCb 异步回传 rpid 列表（无热评数据时不回调，调用方保持无角标）。
     */
    public static void fetchComments(long aid, int page, Callback<Models.CommentPage> cb,
                                     final Callback<java.util.List<Long>> hotRpidsCb) {
        if (cb == null) {
            return;
        }
        final int pn = Math.max(1, page);
        String url = BASE + "/x/v2/reply?type=1&oid=" + aid + "&sort=2&pn=" + pn + "&ps=20";
        // 接入与收藏/历史同一风控闸门：同接口串行且间隔 ≥2s（链式分页排队延迟发出、不丢弃）；
        // 命中风控/权限错误码该接口停用 120s；失败重试由 UI 重试按钮承担（与 gatedGet 语义一致）。
        gatedGet("reply", url,
                new TypeToken<Models.Envelope<Models.CommentData>>() {
                }.getType(), new Callback<Models.CommentData>() {
                    @Override
                    public void onSuccess(Models.CommentData data) {
                        deliverSuccess(cb, toCommentPage(data, pn));
                        if (hotRpidsCb != null && data != null) {
                            List<Long> hot = new ArrayList<Long>();
                            if (data.top != null) {
                                hot.add(data.top.rpid);
                            }
                            if (data.upper != null) {
                                hot.add(data.upper.rpid);
                            }
                            if (!hot.isEmpty()) {
                                deliverSuccess(hotRpidsCb, hot);
                            }
                        }
                    }

                    @Override
                    public void onError(String reason) {
                        deliverError(cb, reason);
                        if (hotRpidsCb != null) {
                            deliverError(hotRpidsCb, reason);
                        }
                    }
                });
    }

    /**
     * 楼中楼（子评论）：/x/v2/reply/reply，root=主评论 rpid，pn 从 1 起，ps 建议 ≤20。
     * 匿名可用。items 内 parent/root 指向主评论。
     */
    public static void fetchCommentReplies(long aid, long rootRpid, int page,
                                           Callback<Models.CommentPage> cb) {
        if (cb == null) {
            return;
        }
        final int pn = Math.max(1, page);
        String url = BASE + "/x/v2/reply/reply?type=1&oid=" + aid + "&root=" + rootRpid
                + "&pn=" + pn + "&ps=10";
        // 同主评论：接入风控闸门（≥2s 串行），键与主评论分开避免楼中楼挤占主评论节奏。
        gatedGet("reply/reply", url,
                new TypeToken<Models.Envelope<Models.CommentData>>() {
                }.getType(), new Callback<Models.CommentData>() {
                    @Override
                    public void onSuccess(Models.CommentData data) {
                        deliverSuccess(cb, toCommentPage(data, pn));
                    }

                    @Override
                    public void onError(String reason) {
                        deliverError(cb, reason);
                    }
                });
    }

    /** CommentData → CommentPage：hasMore = num*size < count（匿名翻页失效时首页即 hasMore=false 的假象，登录态为准）。 */
    private static Models.CommentPage toCommentPage(Models.CommentData data, int page) {
        List<CommentItem> items = data != null && data.replies != null
                ? data.replies : new ArrayList<CommentItem>();
        boolean hasMore = false;
        long total = 0;
        if (data != null && data.page != null) {
            total = data.page.count;
            hasMore = (long) data.page.num * data.page.size < total;
        }
        return new Models.CommentPage(items, page, hasMore, total);
    }

    // ---------------------------------------------------------------- VOD 在线人数（/x/player/online/total）

    /**
     * VOD 在线人数（P2-6，官方播放器 sub_title「300+人正在看」数据源）。
     * GET /x/player/online/total?bvid=...&cid=...：data.total 为格式化字符串
     * （如「9.4万+」/「239」，全终端总计），缺失时回退 data.count（web 端实时）。
     * 回调返回可直接展示的格式化字符串；code!=0/无数据/空串走 onError，
     * 调用方按官方空态优雅隐藏（不弹错误）。
     */
    public static void fetchOnlineTotal(String bvid, long cid, Callback<String> cb) {
        if (cb == null) {
            return;
        }
        if (bvid == null || bvid.trim().isEmpty() || cid <= 0) {
            deliverError(cb, "缺少 bvid/cid");
            return;
        }
        String url = BASE + "/x/player/online/total?bvid=" + bvid + "&cid=" + cid;
        get(url, new TypeToken<Models.Envelope<com.google.gson.JsonElement>>() {
        }.getType(), null, new Callback<com.google.gson.JsonElement>() {
            @Override
            public void onSuccess(com.google.gson.JsonElement data) {
                String total = null;
                if (data != null && data.isJsonObject()) {
                    com.google.gson.JsonObject o = data.getAsJsonObject();
                    com.google.gson.JsonElement t = o.get("total");
                    if (t != null && t.isJsonPrimitive()) {
                        total = t.getAsString().trim();
                    }
                    if (total == null || total.isEmpty()) {
                        com.google.gson.JsonElement c = o.get("count");
                        if (c != null && c.isJsonPrimitive()) {
                            total = c.getAsString().trim();
                        }
                    }
                }
                if (total == null || total.isEmpty() || "0".equals(total)) {
                    // 无在线数据/0 人：官方空态，调用方隐藏该行
                    deliverError(cb, "无在线人数数据");
                } else {
                    deliverSuccess(cb, total);
                }
            }

            @Override
            public void onError(String reason) {
                deliverError(cb, reason);
            }
        });
    }

    // ---------------------------------------------------------------- 直播

    /**
     * 直播房间列表：area/getRoomList（完全匿名；data 直接是数组，每页 20 条）。
     * parentAreaId：一级分区（0=全部，其余见 room/v1/area/getList）；按在线人气排序。
     * ⚠️ 旧端点 xlive/web-interface/v1/second/getList 已风控（-352），勿用。
     * 卡片元素经 {@link LiveRoom} Gson 映射；实测响应无 live_ext
     * （chat_title / popularity_text 仅属搜索 AutoPlayCard.live_ext，
     * 见 {@link Models.LiveExt}）。
     */
    public static void fetchLiveRooms(int parentAreaId, int page, Callback<List<LiveRoom>> cb) {
        if (cb == null) {
            return;
        }
        int pn = Math.max(1, page);
        String url = LIVE_BASE + "/room/v1/area/getRoomList?parent_area_id=" + parentAreaId
                + "&area_id=0&cate_id=0&small_cate_id=0&tag_id=0&sort_type=online&page=" + pn;
        getWithRetry(url, new TypeToken<Models.Envelope<List<LiveRoom>>>() {
        }.getType(), null, LIVE_REFERER, cb);
    }

    /**
     * 直播房间信息：Room/get_info（roomId 也接受短号 short_id；完全匿名）。
     * data 经 Gson 直接映射 {@link LiveRoomInfo}（仅既有房间字段：online 等）。
     * ⚠️ chat_title / popularity_text 不在此接口（官方仅 AutoPlayCard.live_ext
     * 内 LiveExt，见 {@link Models.LiveExt}）；仅 SearchActivity 搜索直播卡
     * 经 Intent extras 透传，缺省由 PlayerActivity 走本地保底。
     */
    public static void fetchLiveRoomInfo(long roomId, Callback<LiveRoomInfo> cb) {
        if (cb == null) {
            return;
        }
        String url = LIVE_BASE + "/room/v1/Room/get_info?room_id=" + roomId;
        getWithRetry(url, new TypeToken<Models.Envelope<LiveRoomInfo>>() {
        }.getType(), null, LIVE_REFERER, cb);
    }

    /**
     * 直播播放地址：getRoomPlayInfo（完全匿名）。
     * URL = url_info[].host + codec[].base_url + url_info[].extra（base_url 在 codec 上、以 "?" 结尾）。
     * 选取策略：FLV(http_stream) 优先于 HLS；同协议 avc 优先；原画(qn=250) 优先于蓝光(400)。
     * URL 有效期约 12h（extra.expires）；播放中断/重连时重新拉取。
     */
    public static void fetchLivePlayInfo(long roomId, final Callback<LivePlayInfo> cb) {
        if (cb == null) {
            return;
        }
        String url = LIVE_BASE + "/xlive/web-room/v2/index/getRoomPlayInfo?room_id=" + roomId
                + "&protocol=0,1&format=0,1,2&codec=0,1&qn=10000&platform=web&ptype=8";
        getWithRetry(url, new TypeToken<Models.Envelope<LivePlayInfo.RawPlayInfo>>() {
        }.getType(), null, LIVE_REFERER, new Callback<LivePlayInfo.RawPlayInfo>() {
            @Override
            public void onSuccess(LivePlayInfo.RawPlayInfo raw) {
                LivePlayInfo info = LivePlayInfo.pick(raw);
                if (info == null) {
                    deliverError(cb, "无可用直播播放地址（房间可能未开播）");
                } else {
                    deliverSuccess(cb, info);
                }
            }

            @Override
            public void onError(String reason) {
                deliverError(cb, reason);
            }
        });
    }

    // ---------------------------------------------------------------- PGC（番剧/电影/纪录片/国创/电视剧）

    /** PGC 分区 season_type（实测）：1=番剧 2=电影 3=纪录片 4=国创 5=电视剧。 */
    public static final int PGC_SEASON_ANIME = 1;
    public static final int PGC_SEASON_MOVIE = 2;
    public static final int PGC_SEASON_DOCUMENTARY = 3;
    public static final int PGC_SEASON_CHINESE_ANIME = 4;
    public static final int PGC_SEASON_TELEPLAY = 5;

    /**
     * PGC 分区列表：pgc/season/index/result（匿名；data 无 page 键，
     * 翻页用 has_next + total）。seasonType 用 PGC_SEASON_* 常量。
     * 默认排序（sort=0，综合/推荐序列）。
     */
    public static void fetchPgcSeasonList(int seasonType, int page,
                                          Callback<Models.PgcSeasonListData> cb) {
        fetchPgcSeasonList(seasonType, PGC_SORT_RECOMMEND, page, cb);
    }

    /**
     * 入口行排序：推荐=0（综合序列，实测带评分的头部内容）；热播=1。
     * 官方「推荐/热播」入口 label 由服务端 IndexLabel 配置下发（smali
     * IndexFragment 从 Label.sort 取值），web API 无对应配置接口；sort=1 实测
     * 返回与 sort=0 不同的列表（新上架序列），作为「热播」入口的数据源近似。
     */
    public static final int PGC_SORT_RECOMMEND = 0;
    public static final int PGC_SORT_POPULAR = 1;

    /** PGC 分区列表（指定入口排序 sort）。 */
    public static void fetchPgcSeasonList(int seasonType, int sort, int page,
                                          Callback<Models.PgcSeasonListData> cb) {
        if (cb == null) {
            return;
        }
        int pn = Math.max(1, page);
        String url = BASE + "/pgc/season/index/result?season_type=" + seasonType
                + "&st=1&sort=" + sort + "&page=" + pn + "&pagesize=20&type=1&area=-1&year=-1&style=-1";
        getWithRetry(url, new TypeToken<Models.Envelope<Models.PgcSeasonListData>>() {
        }.getType(), null, REFERER, cb);
    }

    /**
     * PGC 详情/剧集列表：pgc/view/web/season（⚠️ 业务数据在 result 键，非 data）。
     * episodes[].cid → loadDanmaku 取弹幕；episodes[].id（ep_id）→ fetchPgcPlayUrl 取播放地址
     * （登录大会员才有 1080P+/4K，会员集匿名仅 durl 试看）。
     */
    public static void fetchPgcSeasonDetail(long seasonId,
                                            Callback<Models.PgcSeasonDetail> cb) {
        if (cb == null) {
            return;
        }
        String url = BASE + "/pgc/view/web/season?season_id=" + seasonId;
        getWithRetry(url, new TypeToken<Models.PgcEnvelope<Models.PgcSeasonDetail>>() {
        }.getType(), null, REFERER, cb);
    }

    /**
     * gaps4-p1 G-12：PGC 分区榜单（官方右侧详情 tv_desc_content 榜单标签数据源，
     * off_tab_fanju 实测「热门纪录片榜第7名」位序）。实测 data.list[] 含
     * season_id/rank（1 起）；note 为服务端排名说明文案（非榜单名）。
     */
    public static void fetchPgcRankList(int seasonType, Callback<Models.PgcRankData> cb) {
        if (cb == null) {
            return;
        }
        String url = BASE + "/pgc/season/rank/list?season_type=" + seasonType;
        getWithRetry(url, new TypeToken<Models.Envelope<Models.PgcRankData>>() {
        }.getType(), null, REFERER, cb);
    }

    // ---------------------------------------------------------------- 收藏夹 / 观看历史（风控门控）

    /** 同一接口最小请求间隔（风控硬约束：≥2s、串行；API.md §0 限流建议）。 */
    private static final long FAV_MIN_INTERVAL_MS = 2_000L;
    /** 命中 412/-352/-509/-101/-403 后，该接口停用 ≥120s（用户风控硬约束）。 */
    private static final long FAV_BLOCK_MS = 120_000L;

    private static final Object RATE_LOCK = new Object();
    private static final Map<String, Long> RATE_NEXT_ALLOWED = new HashMap<>();
    private static final Map<String, Long> RATE_BLOCKED_UNTIL = new HashMap<>();

    /**
     * 风控/权限错误码识别：reason 为 get() 生成的文本
     * （业务码 “接口返回 code=-403 …” 或 HTTP 状态 “HTTP 412”）。
     */
    private static boolean isBlockedReason(String reason) {
        if (reason == null) {
            return false;
        }
        return reason.contains("HTTP 412")
                || reason.contains("-352")
                || reason.contains("-509")
                || reason.contains("-101")
                || reason.contains("-403");
    }

    /**
     * 风控安全 GET（收藏/历史/评论分页专用）：
     * - 同一接口串行且间隔 ≥2s：不足时经主线程 Handler 延迟发出（排队不丢弃）；
     * - 命中 412/-352/-509/-101/-403：该接口停用 120s 并记录日志，期间请求直接报错不发出；
     * - 不自动重试（“单接口最多试 2 次”由 UI 重试按钮承担第二次）；
     * - onError 保留原始 reason，由调用方区分“去登录”（-101/-403）与“稍后再试”（风控）。
     */
    private static <T> void gatedGet(final String endpointKey, final String url,
                                     final Type envelopeType, final Callback<T> cb) {
        if (cb == null) {
            return;
        }
        final Callback<T> wrapped = new Callback<T>() {
            @Override
            public void onSuccess(T data) {
                deliverSuccess(cb, data);
            }

            @Override
            public void onError(String reason) {
                if (isBlockedReason(reason)) {
                    synchronized (RATE_LOCK) {
                        RATE_BLOCKED_UNTIL.put(endpointKey,
                                System.currentTimeMillis() + FAV_BLOCK_MS);
                    }
                    Log.w(TAG, "risk-control/auth hit, endpoint paused "
                            + (FAV_BLOCK_MS / 1000) + "s: " + endpointKey + " (" + reason + ")");
                }
                deliverError(cb, reason);
            }
        };
        synchronized (RATE_LOCK) {
            long now = System.currentTimeMillis();
            Long blockedUntil = RATE_BLOCKED_UNTIL.get(endpointKey);
            if (blockedUntil != null && now < blockedUntil) {
                Log.w(TAG, "endpoint paused by risk-control, skip request: " + endpointKey);
                postError(wrapped, "访问过于频繁，服务器保护中，请稍后再试");
                return;
            }
            Long nextAllowed = RATE_NEXT_ALLOWED.get(endpointKey);
            long startAt = nextAllowed == null ? now : Math.max(now, nextAllowed);
            RATE_NEXT_ALLOWED.put(endpointKey, startAt + FAV_MIN_INTERVAL_MS);
            long delay = startAt - now;
            if (delay <= 0) {
                doGatedGet(endpointKey, url, envelopeType, wrapped);
            } else {
                Log.d(TAG, "rate gate: delay " + delay + "ms for " + endpointKey);
                MAIN.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        doGatedGet(endpointKey, url, envelopeType, wrapped);
                    }
                }, delay);
            }
        }
    }

    private static <T> void doGatedGet(String endpointKey, String url,
                                       Type envelopeType, Callback<T> cb) {
        Log.d(TAG, "gated GET [" + endpointKey + "] " + url);
        // get() 登录态自动携带 AuthSession Cookie（SESSDATA 等），未登录则不带。
        get(url, envelopeType, null, REFERER, cb);
    }

    /**
     * 收藏夹列表（无需 WBI）：GET /x/v3/fav/folder/created/list-all?up_mid=&web_location=333.1387。
     * 匿名/坏 Cookie 时 code:0 但 data:{}（无 list 字段）→ 归一化为空列表，不算错误。
     * 注意：返回的 FavFolder.id 是长 fid，内容接口 media_id 必须用它（勿用 fid）。
     */
    public static void fetchFavFolders(final long mid,
                                       final Callback<Models.FavFoldersData> cb) {
        if (cb == null) {
            return;
        }
        String url = BASE + "/x/v3/fav/folder/created/list-all?up_mid=" + mid
                + "&web_location=333.1387";
        gatedGet("fav/folders", url,
                new TypeToken<Models.Envelope<Models.FavFoldersData>>() {
                }.getType(), new Callback<Models.FavFoldersData>() {
                    @Override
                    public void onSuccess(Models.FavFoldersData data) {
                        if (data != null && data.list == null) {
                            // 匿名/坏 Cookie：data:{} → 空列表（API.md §2.1 失败/降级）
                            data.list = new ArrayList<>();
                        }
                        deliverSuccess(cb, data);
                    }

                    @Override
                    public void onError(String reason) {
                        deliverError(cb, reason);
                    }
                });
    }

    /**
     * 收藏夹内容（分页）：GET /x/v3/fav/resource/list?media_id=&pn=&ps=20&platform=web&order=mtime&type=0&tid=0。
     * media_id 用 FavFolder.id（长 fid）；data.has_more=true 则 pn+1 继续。
     * 匿名/坏 Cookie → code:-403“访问权限不足”。
     */
    public static void fetchFavList(long folderId, int pn, Callback<Models.FavListData> cb) {
        if (cb == null) {
            return;
        }
        String url = BASE + "/x/v3/fav/resource/list?media_id=" + folderId
                + "&pn=" + pn + "&ps=20&platform=web&order=mtime&type=0&tid=0";
        gatedGet("fav/list", url,
                new TypeToken<Models.Envelope<Models.FavListData>>() {
                }.getType(), cb);
    }

    // ---------------------------------------------------------------- 一键三连（FAIL#8）

    /** 未登录触发三连的统一提示（官方 triple_connect_logout_toast 文案）。 */
    public static final String TRIPLE_NEED_LOGIN = "登录后才能一键三连哦";

    /**
     * 一键三连结果（官方 /x/tv/thumbup/like/triple 响应 data 字段）。
     * like/coin/fav 为三个子动作的最终状态（幂等语义：true=已处于该状态，
     * 无论本次新做还是之前已做）；repeat_toast 非空表示「已经三连」的服务端文案
     * （实测「已经完成三连」）；coin_stat 为投币统计（如 "(1/1)"）。
     */
    public static class TripleData {
        public boolean like;
        public boolean coin;
        public boolean fav;
        public int multiply;
        public String repeat_toast;
        public String coin_stat;
    }

    /**
     * 一键三连（官方单请求端点，非三个独立请求）：
     * POST /x/tv/thumbup/like/triple（官方 TV 端 oneKeyTripleConnect 对应端点，
     * BiliApiApiService.smali:3883；2026-12-08 实测 web Cookie(SESSDATA)+csrf(bili_jct)
     * 可直接调用，单请求完成点赞+投币+收藏，自动加入默认收藏夹）。
     * - 未登录（无 Cookie 或缺 bili_jct）：不发请求，直接 onError(TRIPLE_NEED_LOGIN)；
     * - 服务端 code!=0（-101 未登录/登录态失效、-111 csrf 失败、-509 风控等）：
     *   onError 映射为中文原因，其余 code 透传原始原因，不静默吞掉；
     * - code=0：onSuccess(TripleData)；repeat_toast 非空=已经三连（调用方直接展示）。
     *
     * @param aid 视频 aid（PlayerActivity.ensureAid 解析；bvid 不能替代）
     */
    public static void oneKeyTripleConnect(final long aid, final Callback<TripleData> cb) {
        if (cb == null) {
            return;
        }
        if (!AuthSession.isLogin()) {
            postError(cb, TRIPLE_NEED_LOGIN);
            return;
        }
        String csrf = cookieValue(AuthSession.getCookieHeader(), "bili_jct");
        if (csrf == null || csrf.isEmpty()) {
            postError(cb, "登录信息不完整（缺少 bili_jct），请重新登录");
            return;
        }
        Map<String, String> fields = new HashMap<String, String>();
        fields.put("aid", String.valueOf(aid));
        fields.put("csrf", csrf);
        // fix-round21-D1：三连保持 allowNullData=false——TripleData 的 like/coin/fav/
        // repeat_toast 子状态是调用方（PlayerActivity.tripleCallback）拼「点赞成功/失败、
        // 投币…、收藏…」结果的唯一数据源，data 为空无法判定三连结果，不放宽。
        postForm(BASE + "/x/tv/thumbup/like/triple", fields,
                new TypeToken<Models.Envelope<TripleData>>() {
                }.getType(), false, new Callback<TripleData>() {
                    @Override
                    public void onSuccess(TripleData data) {
                        deliverSuccess(cb, data);
                    }

                    @Override
                    public void onError(String reason) {
                        deliverError(cb, friendlyTripleError(reason));
                    }
                });
    }

    /** 从 "k=v; k=v" Cookie 串提取单个值；缺失返回 null（bili_jct→csrf 用）。 */
    private static String cookieValue(String cookie, String key) {
        if (cookie == null || key == null) {
            return null;
        }
        for (String part : cookie.split(";")) {
            String p = part.trim();
            if (p.startsWith(key + "=")) {
                return p.substring(key.length() + 1);
            }
        }
        return null;
    }

    /**
     * 一键三连错误原因映射：常见 code 转用户可读中文；其余透传原始 reason
     * （格式 "接口返回 code=N message" / "HTTP N" / "网络请求失败：…"），不静默吞掉。
     * 实测：无效 csrf 在本端点返回 -101（与未登录同码），故 -101 统一提示登录。
     */
    private static String friendlyTripleError(String reason) {
        if (reason == null || reason.isEmpty()) {
            return "一键三连失败，请稍后再试";
        }
        if (reason.contains("code=-101")) {
            return TRIPLE_NEED_LOGIN;
        }
        if (reason.contains("code=-111")) {
            return "登录状态校验失败（csrf），请重新登录后再试";
        }
        if (reason.contains("code=-509")) {
            return "操作过于频繁，请稍后再试";
        }
        if (reason.startsWith("接口返回 code=")) {
            return "一键三连失败：" + reason.substring("接口返回 code=".length());
        }
        return "一键三连失败：" + reason;
    }

    // ---------------------------------------------------------------- 点赞/投币/收藏（官方底栏两行菜单行1，audit-player-menu-parity P1）
    // 2026-12-09 web Cookie(SESSDATA)+csrf(bili_jct) 实测（测试视频 aid=117744364232217，
    // 测后已撤销点赞/收藏；投币按任务授权消耗 1 枚，硬币不可退）：
    // - /x/tv/thumbup/like        code=0 ✅（upper_id 可选；缺省也 code=0，官方端恒带）
    // - /x/tv/thumbup/like_cancel code=0 ✅ 但 upper_id 必填——缺省返回 76150「稿件不存在」
    // - /x/tv/coin/add            code=0 ✅ 需 upper_id+coin_num+av_type（缺省 -400）；
    //   钱包为 0 时返回 34005「超过投币上限啦~」（官方文案，如实透传给调用方展示）
    // - /x/tv/favorites/act       ❌ -400（action/otype/fid/resource_from/appkey 各组合均 -400，
    //   该端点需 app 签名/access_key，与 feed 家族同口径；Cookie 鉴权不可用）→
    //   收藏改用 web 现行等价端点 /medialist/gateway/coll/resource/deal（实测 code=0，
    //   加/删均可，需显式收藏夹 id）
    // - /x/tv/pgc/coin            code=0 ✅（UGC aid 亦可用：had_coin=已投枚数，
    //   coin_msg_buttom=官方钱包文案「还可投N枚硬币」）
    // 状态读取（免额外逆向）：GET /x/web-interface/archive/relation?aid= code=0，
    //   data={attention,favorite,season_fav,like,dislike,coin} 一次拿全点赞/收藏/已投币数。
    //
    // fix-round21-D1（2026-12-09）：like_cancel/coin/add 等端点实测「成功响应（code=0）
    // 无 data 字段」，旧 JsonCallback 把 code==0&&data==null 一律误判「接口数据为空」
    // 报错 → 取消点赞等成功后 UI 仍显示失败（菜单标签与服务器状态 desync）。修复：
    // postForm 增加 allowNullData 开关（JsonCallback 同名字段），本段端点分类——
    //   允许空 data（code==0 即成功，回调收 null，调用方按「成功无数据」处理）：
    //     /x/tv/thumbup/like、/x/tv/thumbup/like_cancel、/x/tv/coin/add、
    //     /medialist/gateway/coll/resource/deal（收藏 web 端点）；
    //   必须有 data（data 为空仍报「接口数据为空」）：
    //     /x/tv/thumbup/like/triple（TripleData 子状态为结果判定唯一数据源）；
    //   GET 读端点（播放地址/季详情/收藏夹列表等）不受影响：一律经 get()，
    //   JsonCallback 恒 allowNullData=false，data 为空仍报错。

    /** 用户对该视频的互动状态（/x/web-interface/archive/relation data；2026-12-09 实测）。 */
    public static class RelationData {
        public boolean attention;
        public boolean favorite;
        public boolean season_fav;
        public boolean like;
        public boolean dislike;
        /** 当前登录用户对该视频已投硬币枚数。 */
        public int coin;
    }

    /**
     * 投币状态（/x/tv/pgc/coin data；官方 PGC 投币状态端点，2026-12-09 实测 UGC aid 同样返回）。
     * coin_msg_buttom 为官方钱包文案（如「还可投1枚硬币」），had_coin 为本视频已投枚数。
     */
    public static class PgcCoinData {
        public boolean has_add_coin;
        public String coin_msg_buttom;
        public int had_coin;
    }

    /** 互动状态查询（relation）：失败由调用方静默保持默认态（状态刷新属静默增强，不打扰）。 */
    public static void fetchRelation(long aid, Callback<RelationData> cb) {
        get(BASE + "/x/web-interface/archive/relation?aid=" + aid,
                new TypeToken<Models.Envelope<RelationData>>() {
                }.getType(), null, cb);
    }

    /** 投币状态查询（pgc/coin）：含官方钱包余额文案，供投币后刷新展示。 */
    public static void fetchPgcCoin(long aid, Callback<PgcCoinData> cb) {
        get(BASE + "/x/tv/pgc/coin?aid=" + aid,
                new TypeToken<Models.Envelope<PgcCoinData>>() {
                }.getType(), null, cb);
    }

    /**
     * 互动类写端点公共登录+csrf 校验：通过返回 csrf；失败已 postError（未登录不发请求，
     * 与 oneKeyTripleConnect 同口径）。@param action 用于提示文案的动作名（点赞/投币/收藏）。
     */
    private static String interactCsrfGuard(Callback<?> cb, String action) {
        if (!AuthSession.isLogin()) {
            postError(cb, "登录后才能" + action + "哦");
            return null;
        }
        String csrf = cookieValue(AuthSession.getCookieHeader(), "bili_jct");
        if (csrf == null || csrf.isEmpty()) {
            postError(cb, "登录信息不完整（缺少 bili_jct），请重新登录");
            return null;
        }
        return csrf;
    }

    /** 互动类端点错误包装：服务端官方文案（如 34005「超过投币上限啦~」）优先透传。 */
    private static <T> Callback<T> interactWrap(final Callback<T> cb, final String action) {
        return new Callback<T>() {
            @Override
            public void onSuccess(T data) {
                deliverSuccess(cb, data);
            }

            @Override
            public void onError(String reason) {
                deliverError(cb, friendlyInteractError(reason, action));
            }
        };
    }

    /**
     * 互动类错误映射：-101/-111/-509 公共码转中文；「接口返回 code=N message」取
     * message 部分拼「<动作>失败：<官方文案>」（官方文案优先，2026-12-09 实测 34005
     * 即「超过投币上限啦~」）；其余透传原始 reason，不静默吞掉。
     */
    private static String friendlyInteractError(String reason, String action) {
        if (reason == null || reason.isEmpty()) {
            return action + "失败，请稍后再试";
        }
        if (reason.contains("code=-101")) {
            return "登录状态已失效，请重新登录后再试";
        }
        if (reason.contains("code=-111")) {
            return "登录状态校验失败（csrf），请重新登录后再试";
        }
        if (reason.contains("code=-509")) {
            return "操作过于频繁，请稍后再试";
        }
        if (reason.startsWith("接口返回 code=")) {
            String rest = reason.substring("接口返回 code=".length());
            int sp = rest.indexOf(' ');
            String msg = (sp > 0 && sp < rest.length() - 1) ? rest.substring(sp + 1) : rest;
            return action + "失败：" + msg;
        }
        return action + "失败：" + reason;
    }

    /**
     * 点赞：POST /x/tv/thumbup/like（官方 TV 端点；2026-12-09 实测 Cookie+csrf 直调
     * code=0，web Chrome UA 与 BiliTV UA 均可）。upper_id=UP主 mid：官方端恒带，
     * 实测缺省亦 code=0，此处 >0 时附带。data.hit_maximum=是否达点赞上限。
     */
    public static void likeVideo(final long aid, final long upperMid,
                                 final Callback<com.google.gson.JsonElement> cb) {
        if (cb == null) {
            return;
        }
        String csrf = interactCsrfGuard(cb, "点赞");
        if (csrf == null) {
            return;
        }
        Map<String, String> fields = new HashMap<String, String>();
        fields.put("aid", String.valueOf(aid));
        if (upperMid > 0) {
            fields.put("upper_id", String.valueOf(upperMid));
        }
        fields.put("csrf", csrf);
        // fix-round21-D1：allowNullData=true——写端点 code==0 即成功（成功响应可无 data），
        // 见 postForm javadoc；回调按「成功无数据」处理，不再误报「接口数据为空」。
        postForm(BASE + "/x/tv/thumbup/like", fields,
                new TypeToken<Models.Envelope<com.google.gson.JsonElement>>() {
                }.getType(), true, interactWrap(cb, "点赞"));
    }

    /**
     * 取消点赞：POST /x/tv/thumbup/like_cancel。2026-12-09 实测：upper_id 必填——
     * 缺省返回 76150「稿件不存在」（带 upper_id 后 code=0）。
     */
    public static void cancelLike(final long aid, final long upperMid,
                                  final Callback<com.google.gson.JsonElement> cb) {
        if (cb == null) {
            return;
        }
        String csrf = interactCsrfGuard(cb, "点赞");
        if (csrf == null) {
            return;
        }
        if (upperMid <= 0) {
            postError(cb, "获取视频信息失败（缺少 UP 主信息），取消点赞未完成");
            return;
        }
        Map<String, String> fields = new HashMap<String, String>();
        fields.put("aid", String.valueOf(aid));
        fields.put("upper_id", String.valueOf(upperMid));
        fields.put("csrf", csrf);
        // fix-round21-D1：allowNullData=true——2026-12-09 实测成功响应（code=0）无 data
        // 字段，旧逻辑误判「接口数据为空」→ UI 显示取消失败但服务器已取消（desync）。
        postForm(BASE + "/x/tv/thumbup/like_cancel", fields,
                new TypeToken<Models.Envelope<com.google.gson.JsonElement>>() {
                }.getType(), true, interactWrap(cb, "点赞"));
    }

    /**
     * 投 1 枚硬币：POST /x/tv/coin/add（官方 TV 端点；2026-12-09 实测 code=0）。
     * upper_id/coin_num/av_type 必填（缺省 -400；av_type=1=UGC 视频）。
     * 硬币不可退；钱包不足/达上限时服务端返回官方文案（实测余额 0 → 34005
     * 「超过投币上限啦~」），经 friendlyInteractError 透传展示。
     */
    public static void addCoin(final long aid, final long upperMid,
                               final Callback<com.google.gson.JsonElement> cb) {
        if (cb == null) {
            return;
        }
        String csrf = interactCsrfGuard(cb, "投币");
        if (csrf == null) {
            return;
        }
        if (upperMid <= 0) {
            postError(cb, "获取视频信息失败（缺少 UP 主信息），投币未完成");
            return;
        }
        Map<String, String> fields = new HashMap<String, String>();
        fields.put("aid", String.valueOf(aid));
        fields.put("upper_id", String.valueOf(upperMid));
        fields.put("coin_num", "1");
        fields.put("av_type", "1");
        fields.put("csrf", csrf);
        // fix-round21-D1：allowNullData=true——写端点 code==0 即成功（成功响应可无 data），
        // 见 postForm javadoc；回调按「成功无数据」处理，不再误报「接口数据为空」。
        postForm(BASE + "/x/tv/coin/add", fields,
                new TypeToken<Models.Envelope<com.google.gson.JsonElement>>() {
                }.getType(), true, interactWrap(cb, "投币"));
    }

    /**
     * 收藏/取消收藏：POST /medialist/gateway/coll/resource/deal（web 现行等价端点；
     * 2026-12-09 实测 Cookie+csrf code=0，加/删均可）。官方 /x/tv/favorites/act
     * 实测 Cookie 鉴权恒 -400（需 app 签名/access_key），故不用。
     * rid=视频 aid；type=2 固定；add_media_ids/del_media_ids=收藏夹 id（mlid，
     * 即 FavFolder.id，勿用 FavFolder.fid——见 fetchFavFolders 注释）。
     */
    public static void favVideoAct(final long aid, final long folderId, final boolean add,
                                   final Callback<com.google.gson.JsonElement> cb) {
        if (cb == null) {
            return;
        }
        String csrf = interactCsrfGuard(cb, "收藏");
        if (csrf == null) {
            return;
        }
        if (folderId <= 0) {
            postError(cb, "未找到可用的收藏夹");
            return;
        }
        Map<String, String> fields = new HashMap<String, String>();
        fields.put("rid", String.valueOf(aid));
        fields.put("type", "2");
        fields.put(add ? "add_media_ids" : "del_media_ids", String.valueOf(folderId));
        fields.put("csrf", csrf);
        // fix-round21-D1：allowNullData=true——写端点 code==0 即成功（成功响应可无 data），
        // 见 postForm javadoc；回调按「成功无数据」处理，不再误报「接口数据为空」。
        postForm(BASE + "/medialist/gateway/coll/resource/deal", fields,
                new TypeToken<Models.Envelope<com.google.gson.JsonElement>>() {
                }.getType(), true, interactWrap(cb, "收藏"));
    }

    /**
     * 追番/取消追番（官方菜单项 50/48，PGC 季追更开关；impl-follow-tv-auth 重做版，
     * fix-tv-follow-101 补齐官方拦截器口径，fix-follow-criterion 修正成功判据）。
     * 端点与参数依据（官方 APK smali com/xiaodianshi/tv/yst/api/BiliApiApiService）：
     * favorite(access_key, sid) → @FormUrlEncoded @POST("/x/tv/follow/add")
     * @Field("access_key")+@Field("sid")；unfavorite → @POST("/x/tv/follow/delete")
     * 同参数。但官方客户端的 OkHttp 拦截器 DefaultRequestInterceptor 会在发送前
     * ① 加 TV UA/Buvid 头、② 把公共参数（platform/mobi_app/appkey/build/channel/
     * sys_ver/brand/model/uid/tv_brand）与 form 字段合并后 LibBili.signQuery 整体
     * 加签替换 body——只发 {access_key, sid} 时服务端不认 access_key（-101，
     * note #707 实测），故本方法按拦截器口径补参（详见方法内注释与逐条 smali 出处）。
     * access_key = TV 扫码登录凭据（TvAuthStore，passport-tv-login poll 的
     * access_token，note #695）；sid = season_id。
     *
     * 成功判据（fix-follow-criterion——「写成功但 UI 报失败」bug 的修复点；
     * 为什么不用 web user_status，实测结论，勿回退）：
     * TV 族写端点（/x/tv/follow/add|delete）与 web 会话状态不同步——note #499
     * 实测：TV add 真写入 TV 追番系统（进入 /x/tv/follow 列表），但 web
     * /pgc/view/web/season 的 user_status.follow 恒 0；note #715（tv-follow-probe2）
     * 实测：add 返回 code=0 后重读 web user_status.follow 仍 0 → 旧实现以 web
     * user_status.follow 为写后判据（verifyFollowEffect），写真成功时也必走
     * 「未翻转」分支误报「追番失败：服务器状态未变为已追番」——判据错配，非功能坏。
     * web user_status 因此只作进播放页「追番/已追番」的初始化来源
     * （PlayerActivity.schedulePgcEpisodeFetch），不再当写后判据。
     * 新判据（详见 verifyFollowEffect）：① 首选——TV 侧可读判据 GET /x/tv/follow
     * 查列表判断目标 sid 是否在列（确认即最强成功证据）；② 兜底——列表读不到
     * （端点不可用/参数不通/code!=0/解析失败）或无法确认时，以写 code=0 为成功，
     * 中性文案（如「已追番」），不声称服务端状态已确认。
     * 铁律：code=0 时绝不报失败（写失败 code!=0 仍如实报错）。
     *
     * 与已回滚 web 版（/pgc/web/follow/add|del）的本质区别：web 族写端点恒
     * code=0 假成功（对从未追过的季也返回 code=0，服务端状态不变，note #499/#501
     * 实测）；TV 族端点 Web Cookie 鉴权恒 -101（note #491），必须走 access_key →
     * 本方法不复用 postForm（其必带登录 Cookie）：不带 Cookie 的表单 POST 与官方
     * TV 客户端口径一致（官方仅 access_key 鉴权；附带过期 web Cookie 反而可能令
     * 服务端走 Cookie 路径 -101）。
     * 前置守卫（不发请求直接 onError）：未 web 登录（追番菜单状态源缺失）/
     * season_id 缺失/TV 凭据缺失或过期（提示先去登录页 TV 扫码）。
     *
     * @param seasonId 季编号（PlayerActivity.EXTRA_SEASON_ID；必填，<=0 报错不发）
     * @param follow   true=追番（add），false=取消追番（delete）
     * @param cb       成功回调 Callback&lt;String&gt; 收判据决定的轻提示文案
     *                 （TV 列表确认 →「追番成功」；兜底 code=0 → 中性「已追番」/
     *                 「已取消追番」，不声称服务端状态已确认），由 PlayerActivity
     *                 消费展示；失败 onError 携带中文原因（写失败透传服务端文案）
     */
    public static void tvFollowBangumi(final long seasonId, final boolean follow,
                                       final Callback<String> cb) {
        if (cb == null) {
            return;
        }
        final String action = follow ? "追番" : "取消追番";
        // web 登录守卫：追番菜单的初始状态来自 web user_status（PlayerActivity
        // 初始化），未 web 登录则状态源缺失 → 不发请求。注意：本守卫与写后判据
        // 无关——判据已不读 web 状态（TV 写与 web user_status 不同步，见 verifyFollowEffect）
        if (!AuthSession.isLogin()) {
            postError(cb, "登录后才能" + action + "哦");
            return;
        }
        if (seasonId <= 0) {
            postError(cb, "缺少季编号（season_id），" + action + "未完成");
            return;
        }
        // TV 凭据守卫（本次重做核心）：/x/tv/follow/* 需 TV OAuth access_key。
        // 未 TV 扫码登录/凭据过期：不发请求，明确提示去登录页完成 TV 扫码登录
        // （TvAuthStore.isValid/accessKey 未 init 时安全返回 false/null，不抛异常）。
        String accessKey = TvAuthStore.accessKey();
        if (!TvAuthStore.isValid() || accessKey == null || accessKey.trim().isEmpty()) {
            postError(cb, "需要先在登录页完成 TV 扫码登录");
            return;
        }
        // ---- 官方 TV 客户端请求口径补齐（fix-tv-follow-101；smali 取证 2026-12-09）----
        // 官方拦截器 com/bilibili/okretro/interceptor/DefaultRequestInterceptor 对
        // 所有请求生效（smali_classes4/.../DefaultRequestInterceptor.smali）：
        // ① addHeader（:667-739）：User-Agent=BiliConfig.getAppDefaultUA()
        //    （"Mozilla/5.0 BiliTV/1.9.0"）、Buvid=Buvid.get()（设备标识，有则带）、
        //    Display-ID/Device-ID（有则带）；官方请求无 Referer、无 Cookie；
        // ② POST FormBody 走 addCommonParamToBody（:349-577）：form 字段与公共参数
        //    （addCommonParam :100-347：platform=android、mobi_app、appkey、build、
        //    channel、sys_ver、brand、model、uid、tv_brand 等）合并后交
        //    LibBili.signQuery（md5(字典序 k=v&… + appsec)，:560-563）整体加签，
        //    加签串（含 sign）替换整个 body（:565-575）。
        // 即官方 /x/tv/follow/add 实际请求 = {access_key, sid} + 公共参数 + sign。
        // 本应用此前只发 {access_key, sid}（UA 还是 Chrome web 口径）——服务端
        // 不认该 access_key（-101）的候选根因即缺 appkey/sign 作用域参数。
        // appkey 用签发本 access_key 的同款 TV appkey（TvAuthClient.APPKEY=
        // 4409e2ce8ffd12b8；libbili.so 内 "android_tv"/"4409e2ce8ffd12b8" 字符串
        // 实证 LibBili.getAppKey("android_tv_yst")→a("android_tv") 的映射）。
        String url = BASE + (follow ? "/x/tv/follow/add" : "/x/tv/follow/delete");
        Map<String, String> tvParams = new HashMap<String, String>();
        tvParams.put("access_key", accessKey);
        tvParams.put("sid", String.valueOf(seasonId));
        tvParams.put("platform", "android");         // interceptor:111-113 固定常量
        tvParams.put("mobi_app", "android_tv_yst");  // BiliConfig.getMobiApp()（Delegate:423-428）
        tvParams.put("appkey", TvAuthClient.APPKEY);
        tvParams.put("build", TV_CLIENT_BUILD);      // 官方 TV v1.9.0 versionCode（apktool.yml:10）
        tvParams.put("channel", "master");           // BiliConfig.getChannel()（note #695 实证）
        tvParams.put("sys_ver", String.valueOf(Build.VERSION.SDK_INT)); // interceptor:165-170
        String brand = Build.BRAND == null ? "" : Build.BRAND;
        tvParams.put("brand", brand);                // interceptor:172-176（Build.BRAND）
        tvParams.put("model", Build.MODEL == null ? "" : Build.MODEL); // interceptor:181-185
        tvParams.put("uid", "0");                    // BiliConfig.getBrandUid() 常量（Delegate:155-160）
        tvParams.put("tv_brand", PassportCrypto.resolveTvBrand(brand)); // BiliConfig.getBrand()：skyworth/coocaa→kukai，否则 channel=master
        // 官方 addCommonParam 的其余设备/特性参数（memory、mode_switch、build_sn、
        // statistics、guest_* 等）依赖官方 App 的 Foundation/BiliConfig 运行时，
        // 本应用无法忠实生成，暂不携带；若补参后仍 -101 再按候选清单逐项排查。
        tvParams.put("sign", TvAuthClient.signParams(tvParams, TvAuthClient.APPSEC));
        FormBody.Builder fb = new FormBody.Builder();
        for (Map.Entry<String, String> e : tvParams.entrySet()) {
            fb.add(e.getKey(), e.getValue());
        }
        // 头部对齐官方 addHeader：TV UA + Buvid（用扫码会话同一 local_id——buvid
        // 格式，若服务端按 local_id/buvid 绑定校验 access_key 则口径一致）；
        // 不带 Referer/Cookie（官方 TV 客户端两者皆无）。
        Request.Builder rb = new Request.Builder()
                .url(url)
                .header("User-Agent", TV_UA)
                .header("Accept", "application/json, text/plain, */*");
        try {
            String buvid = TvAuthStore.localId();
            if (buvid != null && !buvid.trim().isEmpty()) {
                rb.header("Buvid", buvid);
            }
        } catch (RuntimeException re) {
            // TvAuthStore 未 init 等：缺 Buvid 头不阻断请求（头部尽力而为）
        }
        Request request = rb.post(fb.build()).build();
        Log.d(TAG, "POST " + url);
        // allowNullData=true——写端点 code==0 即进入核验（成功响应可无 data 字段）
        HTTP.newCall(request).enqueue(new JsonCallback<com.google.gson.JsonElement>(url,
                new TypeToken<Models.Envelope<com.google.gson.JsonElement>>() {
                }.getType(), new Callback<com.google.gson.JsonElement>() {
                    @Override
                    public void onSuccess(com.google.gson.JsonElement data) {
                        // fix-follow-criterion：写 code=0 即成功基准（旧判据「重读 web
                        // user_status.follow 真翻转才计成功」必然误报——TV 族写与 web
                        // 状态不同步，note #499/#715 实测，详见 verifyFollowEffect）。
                        // verifyFollowEffect：首选 TV 列表判据确认，读不到/不确认即
                        // 兜底 code=0 成功；code=0 时绝不报失败。
                        verifyFollowEffect(seasonId, follow, cb);
                    }

                    @Override
                    public void onError(String reason) {
                        deliverError(cb, friendlyInteractError(reason, action));
                    }
                }, true));
    }

    /**
     * 追番写后核验（fix-follow-criterion：判据修正——「写成功但 UI 报失败」的修复点）。
     *
     * 为什么不再用 web user_status.follow 当写后判据（实测结论，勿回退）：
     * TV 族写端点（/x/tv/follow/add|delete）与 web 会话状态不同步——note #499 实测：
     * TV add 真写入 TV 追番系统（进入 /x/tv/follow 列表），但 web /pgc/view/web/season
     * 的 user_status.follow 恒 0（25+ 条 TV 列表项全部 follow=0）；note #715
     * （tv-follow-probe2）实测：add 返回 code=0 后重读 web user_status.follow 仍 0。
     * 旧实现以 web user_status.follow 翻转与否为判据，写真成功时也必走「未翻转」
     * 分支误报「追番失败：服务器状态未变为已追番」——判据错配，非功能坏。
     * web user_status 只保留为进播放页时的初始化来源
     * （PlayerActivity.schedulePgcEpisodeFetch），不再当写后判据。
     *
     * 新判据（优先级）：
     * 1. 首选——TV 侧可读判据：fetchTvFollowList（GET /x/tv/follow，与写端点同一套
     *    TV 参数/头部，access_key 鉴权）查询列表，判断目标 sid 是否在追番列表——
     *    确认即最强成功证据，文案「追番成功」；
     * 2. 兜底——列表读不到（端点不可用/参数不通/code!=0（如探测提及的 -400 组合）/
     *    解析失败）或无法确认（不在列/分页未覆盖）：以写 code=0 为成功，中性文案
     *    （「已追番」），不声称服务端状态已确认。
     * 铁律：写 code=0 时绝不报失败（旧 web 判据 bug 的修复点；写失败 code!=0
     * 仍在 tvFollowBangumi 的 onError 如实报错，不走本方法）。
     *
     * 取消方向（target=false）不查列表：「不在列表」因分页/可见滞后不构成确定证据，
     * 「仍在列表」同样不得报失败（同一铁律）——code=0 即成功，文案「已取消追番」
     * （Lead 指令：delete 方向以 code=0 为准，web 读不做硬判据）。
     *
     * @param cb Callback&lt;String&gt;：成功收判据决定的轻提示文案；失败语义见 tvFollowBangumi
     */
    private static void verifyFollowEffect(final long seasonId, final boolean target,
                                           final Callback<String> cb) {
        if (!target) {
            // 取消方向：code=0 即成功（不查列表的理由见方法注释）
            deliverSuccess(cb, "已取消追番");
            return;
        }
        // 追番方向：首选 TV 列表判据（尽力而为——只升级确认度，绝不因读不到而降级为失败）
        fetchTvFollowList(seasonId, new Callback<Boolean>() {
            @Override
            public void onSuccess(Boolean inList) {
                // TRUE=TV 列表确认追番已生效；FALSE=列表可读但未见目标（分页/可见
                // 滞后/字段口径差异）——同样兜底，绝不报失败（铁律）
                deliverSuccess(cb, Boolean.TRUE.equals(inList) ? "追番成功" : "已追番");
            }

            @Override
            public void onError(String reason) {
                // 列表读不到（端点不可用/参数不通/-400 等）：兜底——code=0 即成功，
                // 中性文案、不声称服务端状态已确认、绝不报失败（铁律，见方法注释）
                Log.i(TAG, "follow list unverifiable, fallback to code=0 success: " + reason);
                deliverSuccess(cb, "已追番");
            }
        });
    }

    /**
     * TV 追番列表读取（首选判据数据源）：GET /x/tv/follow，与写端点同一套 TV 参数/
     * 头部（access_key + 公共参数 + sign，TV UA + Buvid，不带 Cookie/Referer——官方
     * TV 客户端口径，见 tvFollowBangumi 的拦截器取证注释）。
     * smali 依据：BiliApiApiService ~:1369 @GET("/x/tv/follow") @Query
     * follow_type/pn/ps/login_guide_type/input_scene；note #499 §3 实测：
     * access_key+pn+ps 可用、返回 data.data[]（追番列表）——探测提及的 -400/-101
     * 是 Web Cookie 版组合，与本路径（access_key 鉴权、无 Cookie）无关。
     * 回调 Boolean：TRUE=目标 sid 确定在列表；FALSE=列表可读但未见目标。
     * 任何失败（网络/code!=0/结构无法解析）走 onError——调用方按兜底设计以
     * code=0 判成功，「列表读不到」绝不作为写失败。
     * 注意：本端点在本沙箱无实测条件（TV access_key 无任何可用副本，note #715 §5），
     * 参数口径沿上述实测记录；响应结构防御性解析（locateSeasonInFollowList），
     * 结构不符按「读不到」处理走兜底——不赌端点可用性。
     */
    private static void fetchTvFollowList(final long seasonId, final Callback<Boolean> cb) {
        String accessKey = TvAuthStore.accessKey();
        if (accessKey == null || accessKey.trim().isEmpty()) {
            postError(cb, "TV 凭据缺失，无法读取追番列表");
            return;
        }
        // 与 tvFollowBangumi 写请求同一套 TV 公共参数（官方拦截器口径，逐项出处见彼处注释）
        Map<String, String> tvParams = new HashMap<String, String>();
        tvParams.put("access_key", accessKey);
        tvParams.put("pn", "1");   // 列表页码（smali @Query pn）
        tvParams.put("ps", "50");  // 页大小：单页放宽，覆盖常规追番数量
        tvParams.put("platform", "android");
        tvParams.put("mobi_app", "android_tv_yst");
        tvParams.put("appkey", TvAuthClient.APPKEY);
        tvParams.put("build", TV_CLIENT_BUILD);
        tvParams.put("channel", "master");
        tvParams.put("sys_ver", String.valueOf(Build.VERSION.SDK_INT));
        String brand = Build.BRAND == null ? "" : Build.BRAND;
        tvParams.put("brand", brand);
        tvParams.put("model", Build.MODEL == null ? "" : Build.MODEL);
        tvParams.put("uid", "0");
        tvParams.put("tv_brand", PassportCrypto.resolveTvBrand(brand)); // BiliConfig.getBrand() 口径
        tvParams.put("sign", TvAuthClient.signParams(tvParams, TvAuthClient.APPSEC));
        okhttp3.HttpUrl parsed = okhttp3.HttpUrl.parse(BASE + "/x/tv/follow");
        if (parsed == null) {
            postError(cb, "追番列表地址非法");
            return;
        }
        okhttp3.HttpUrl.Builder ub = parsed.newBuilder();
        for (Map.Entry<String, String> e : tvParams.entrySet()) {
            ub.addQueryParameter(e.getKey(), e.getValue()); // HttpUrl 负责 query 编码
        }
        Request.Builder rb = new Request.Builder()
                .url(ub.build())
                .header("User-Agent", TV_UA)
                .header("Accept", "application/json, text/plain, */*");
        try {
            String buvid = TvAuthStore.localId();
            if (buvid != null && !buvid.trim().isEmpty()) {
                rb.header("Buvid", buvid);
            }
        } catch (RuntimeException re) {
            // TvAuthStore 未 init 等：缺 Buvid 头不阻断请求（头部尽力而为，与写请求同）
        }
        Request request = rb.get().build();
        Log.d(TAG, "GET " + BASE + "/x/tv/follow (TV 追番列表核验)");
        // GET 读口径（allowNullData=false）：code==0 且 data 非空才成功；data 空/
        // code!=0/网络失败一律 onError → 调用方兜底 code=0 判据（绝不报失败）
        HTTP.newCall(request).enqueue(new JsonCallback<com.google.gson.JsonElement>(
                BASE + "/x/tv/follow",
                new TypeToken<Models.Envelope<com.google.gson.JsonElement>>() {
                }.getType(), new Callback<com.google.gson.JsonElement>() {
                    @Override
                    public void onSuccess(com.google.gson.JsonElement data) {
                        deliverSuccess(cb, locateSeasonInFollowList(data, seasonId));
                    }

                    @Override
                    public void onError(String reason) {
                        postError(cb, "追番列表读取失败："
                                + (reason == null || reason.isEmpty() ? "未知错误" : reason));
                    }
                }));
    }

    /**
     * TV 卡片结束页数据（官方 VideoPlayApiService.requestView：
     * {@code @GET "/x/tv/card/view_v2"}，decoded VideoPlayApiService.smali:135-378，
     * 38 个 Query 参按 smali 顺序拼装，见 {@link #buildViewV2Params}）。
     *
     * <p><b>gated 门控（与 tvFollowBangumi:2724 同口径）</b>：仅
     * {@link TvAuthStore#isValid()} 且 access_key 非空才发请求；否则
     * {@code postError} 不发 HTTP。游客探针实测 view_type=1 恒 76346、
     * view_type=2 无四 ext——无 key 时不请求、不显示。另 card_type 与
     * object_id 双空时不发请求（官方 DetailApiModel 唯一守卫口径）。
     * view_type 恒 "1"（官方三处调用均硬编码 "1"；"2" 仅游客探针有据、
     * 无官方 smali 调用证据，不用）。</p>
     *
     * <p>公共参数 + TV 签名模板同 {@link #fetchTvFollowList}：官方拦截器公共参数
     * （platform/mobi_app/appkey/build/channel/sys_ver/brand/model/uid/tv_brand
     * + ts）经 {@link TvAuthClient#signParams}（TV APPSEC）加签，TV UA +
     * Buvid 头，不带 Cookie/Referer。envelope code!=0 经 JsonCallback →
     * {@link #parseEnvelopeResponse} 走 onError。</p>
     *
     * <p><b>未验证风险</b>：带 TV access_key 时 view_type=1 是否下发四 ext、
     * object_id 取值（aid/ep_id）均未带 key 实测——调用方按 UGC aid 口径
     * 传入，未证实参数在拼装函数中传 ""/默认值并注明，勿按游客推断写死。</p>
     *
     * @param cardType  调用方传入的卡片类型（如 UGC "1"）
     * @param objectId  调用方传入的卡片对象 id（如 UGC aid）
     * @param cb        成功收 {@link Models.AutoPlayCard}；失败 onError 携带中文原因
     */
    public static void fetchViewV2(String cardType, String objectId,
                                   final Callback<Models.AutoPlayCard> cb) {
        if (cb == null) {
            return;
        }
        // ---- gated 门控：未 TV 扫码登录/凭据过期/空 key → 不发请求（同 tvFollowBangumi）----
        String accessKey = null;
        boolean tvValid = false;
        try {
            tvValid = TvAuthStore.isValid();
            accessKey = TvAuthStore.accessKey();
        } catch (RuntimeException re) {
            // TvAuthStore 未 init 等：按无凭据处理，不发请求
            Log.w(TAG, "card/view_v2: TvAuthStore 读取失败，按无凭据处理", re);
        }
        if (!tvValid || accessKey == null || accessKey.trim().isEmpty()) {
            postError(cb, "需要先在登录页完成 TV 扫码登录");
            return;
        }
        if (isBlankStr(cardType) && isBlankStr(objectId)) {
            postError(cb, "缺少 card_type/object_id，无法请求卡片");
            return;
        }
        String brand = Build.BRAND == null ? "" : Build.BRAND;
        Map<String, String> params = buildViewV2Params(cardType, objectId, accessKey,
                System.currentTimeMillis() / 1000L, Build.VERSION.SDK_INT,
                brand, Build.MODEL == null ? "" : Build.MODEL,
                PassportCrypto.resolveTvBrand(brand));
        try {
            params.put("sign", TvAuthClient.signParams(params, TvAuthClient.APPSEC));
        } catch (RuntimeException re) {
            Log.e(TAG, "card/view_v2: 签名失败", re);
            postError(cb, "卡片请求签名失败：" + safeMsg(re));
            return;
        }
        okhttp3.HttpUrl parsed = okhttp3.HttpUrl.parse(BASE + "/x/tv/card/view_v2");
        if (parsed == null) {
            postError(cb, "卡片地址非法");
            return;
        }
        okhttp3.HttpUrl.Builder ub = parsed.newBuilder();
        // LinkedHashMap 迭代序 = 官方 38 参顺序 + 公共参数 + sign（见 buildViewV2Params）
        for (Map.Entry<String, String> e : params.entrySet()) {
            ub.addQueryParameter(e.getKey(), e.getValue()); // HttpUrl 负责 query 编码
        }
        Request.Builder rb = new Request.Builder()
                .url(ub.build())
                .header("User-Agent", TV_UA)
                .header("Accept", "application/json, text/plain, */*");
        try {
            String buvid = TvAuthStore.localId();
            if (buvid != null && !buvid.trim().isEmpty()) {
                rb.header("Buvid", buvid);
            }
        } catch (RuntimeException re) {
            // TvAuthStore 未 init 等：缺 Buvid 头不阻断请求（头部尽力而为，与 fetchTvFollowList 同）
        }
        Request request = rb.get().build();
        Log.d(TAG, "GET " + BASE + "/x/tv/card/view_v2 (TV 卡片，gated)");
        HTTP.newCall(request).enqueue(new JsonCallback<Models.AutoPlayCard>(
                BASE + "/x/tv/card/view_v2",
                new TypeToken<Models.Envelope<Models.AutoPlayCard>>() {
                }.getType(), cb));
    }

    /**
     * card/view_v2 参数拼装（纯逻辑，JVM 单测）：官方 38 个 Query 参按
     * VideoPlayApiService.requestView smali 顺序（view_type、card_type、
     * object_id、access_key、from_spmid、auto_play、search_trace、keyword、
     * term、keyword_from、sug_from、buvid、extra、video_id、progress、
     * is_ad、serial_aid、fourk、eightk、up_mid、play_style、mobileVersion、
     * come_from_outside、stay、proj_new、mobi_access_key、proj_code、
     * device_id、device_name、separate、goods_cid、need_recommend、
     * entry_scene、playlist_play_type、playlist_group_id、
     * playlist_page_num、playlist_page_direction、playlist_id）先行，
     * 随后接拦截器公共参数（platform/mobi_app/appkey/build/channel/
     * sys_ver/brand/model/uid/tv_brand/ts）。返回 LinkedHashMap 保序，
     * 不含 sign（调用方签名后追加）。
     *
     * <p>未证实的可空参（本应用无对应数据源）：字符串型传 ""，数值/布尔型
     * 传 "0"（含 progress/is_ad/up_mid/play_style/come_from_outside/stay/
     * proj_new/separate/entry_scene/playlist_*）——带 key 下发口径未实测，
     * 勿按游客探针推断改写。无 oid/bvid/ep_id/cid/login_guide_type/ts 于
     * 38 参内（ts 属公共参数层，已在公共段）。</p>
     */
    static Map<String, String> buildViewV2Params(String cardType, String objectId,
                                                 String accessKey, long tsSeconds,
                                                 int sysVer, String brand,
                                                 String model, String tvBrand) {
        Map<String, String> params = new LinkedHashMap<String, String>();
        params.put("view_type", "1");
        params.put("card_type", cardType == null ? "" : cardType);
        params.put("object_id", objectId == null ? "" : objectId);
        params.put("access_key", accessKey == null ? "" : accessKey);
        params.put("from_spmid", "");
        params.put("auto_play", "");
        params.put("search_trace", "");
        params.put("keyword", "");
        params.put("term", "");
        params.put("keyword_from", "");
        params.put("sug_from", "");
        params.put("buvid", "");
        params.put("extra", "");
        params.put("video_id", "");
        params.put("progress", "0");
        params.put("is_ad", "0");
        params.put("serial_aid", "");
        params.put("fourk", "");
        params.put("eightk", "");
        params.put("up_mid", "0");
        params.put("play_style", "0");
        params.put("mobileVersion", "");
        params.put("come_from_outside", "0");
        params.put("stay", "0");
        params.put("proj_new", "0");
        params.put("mobi_access_key", "");
        params.put("proj_code", "");
        params.put("device_id", "");
        params.put("device_name", "");
        params.put("separate", "0");
        params.put("goods_cid", "");
        params.put("need_recommend", "");
        params.put("entry_scene", "0");
        params.put("playlist_play_type", "0");
        params.put("playlist_group_id", "0");
        params.put("playlist_page_num", "0");
        params.put("playlist_page_direction", "0");
        params.put("playlist_id", "0");
        // 拦截器公共参数（fetchTvFollowList 同口径；ts 属公共参数层）
        params.put("platform", "android");
        params.put("mobi_app", "android_tv_yst");
        params.put("appkey", TvAuthClient.APPKEY);
        params.put("build", TV_CLIENT_BUILD);
        params.put("channel", "master");
        params.put("sys_ver", String.valueOf(sysVer));
        params.put("brand", brand == null ? "" : brand);
        params.put("model", model == null ? "" : model);
        params.put("uid", "0");
        params.put("tv_brand", tvBrand == null ? "" : tvBrand);
        params.put("ts", String.valueOf(tsSeconds));
        return params;
    }

    /**
     * fetchViewV2 门控判定（纯逻辑，JVM 单测）：仅 TV 凭据有效且 key 非空
     * 且非 card_type/object_id 双空时才发请求。fetchViewV2 以区分文案的
     * 两段检查（先鉴权后双空）实现同一判定；本函数为测试用单一口径。
     */
    static boolean shouldRequestViewV2(boolean tvValid, String accessKey,
                                       String cardType, String objectId) {
        // 与 fetchViewV2 两段检查同口径：key 含空白也算缺失（trim），
        // card_type/object_id 双空（trim 后均空）不发
        return tvValid && accessKey != null && !accessKey.trim().isEmpty()
                && !(isBlankStr(cardType) && isBlankStr(objectId));
    }

    private static boolean isBlankStr(String s) {
        return s == null || s.trim().isEmpty();
    }

    /**
     * 在追番列表 JSON 中防御性定位目标 sid（本端点响应结构在本沙箱不可实测，
     * 兼容多种常见结构；均不符返回 null=「结构不可识别」，按列表读不到走兜底）：
     * 数组位置：data 本身为数组，或 data.data / data.list / data.items / data.seasons；
     * 条目 ID 字段：season_id / sid / id（顶层；另兼容 season/season_info 嵌套对象，
     * 仅下探一层防病理 JSON 深递归）。
     *
     * @return TRUE=确定找到目标；FALSE=列表可读但未见目标（含空列表）；
     *         null=结构不可识别（列表读不到，调用方兜底）
     */
    private static Boolean locateSeasonInFollowList(com.google.gson.JsonElement data,
                                                    final long seasonId) {
        com.google.gson.JsonArray arr = null;
        if (data != null && data.isJsonArray()) {
            arr = data.getAsJsonArray();
        } else if (data != null && data.isJsonObject()) {
            com.google.gson.JsonObject obj = data.getAsJsonObject();
            String[] keys = {"data", "list", "items", "seasons"};
            for (String key : keys) {
                com.google.gson.JsonElement v = obj.get(key);
                if (v != null && v.isJsonArray()) {
                    arr = v.getAsJsonArray();
                    break;
                }
            }
        }
        if (arr == null) {
            return null; // 结构不可识别 → 调用方兜底
        }
        String target = String.valueOf(seasonId);
        for (com.google.gson.JsonElement item : arr) {
            if (item != null && item.isJsonObject()
                    && itemMatchesSeason(item.getAsJsonObject(), target, 0)) {
                return Boolean.TRUE;
            }
        }
        return Boolean.FALSE; // 列表可读但未见目标（含空列表）
    }

    /** 单个追番条目命中目标 sid：顶层 season_id/sid/id，或 season/season_info 嵌套对象下探一层。 */
    private static boolean itemMatchesSeason(com.google.gson.JsonObject item,
                                             String target, int depth) {
        String[] keys = {"season_id", "sid", "id"};
        for (String key : keys) {
            com.google.gson.JsonElement v = item.get(key);
            if (v != null && v.isJsonPrimitive() && target.equals(v.getAsString())) {
                return true;
            }
        }
        if (depth < 1) { // 嵌套仅下探一层：防病理 JSON 深递归
            String[] nest = {"season", "season_info"};
            for (String key : nest) {
                com.google.gson.JsonElement v = item.get(key);
                if (v != null && v.isJsonObject()
                        && itemMatchesSeason(v.getAsJsonObject(), target, depth + 1)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * impl-live-booking：直播间「开播提醒」（官方 common_live_v2 菜单项 type=40 +
     * 结束页 liveNotification 钮）。
     *
     * 官方语义（decoded smali 取证 2026-12-09，note #747）：官方 TV 的「开播提醒」
     * 不是独立预约 API，而是关注/取关主播——菜单项 40 点击 → bl/d20 L0 通用兜底 →
     * video/unite/decoupling/d.smali type 0x28(40) 分支（:8483）→ N1(needFollow, card)
     * （:1697）：未关注 → POST /x/tv/upper/follow；已关注 → POST /x/tv/upper/unfollow
     * （BiliApiApiService :4952/:5031，FormUrlEncoded @Field：access_key、fid=up_mid、
     * src=402、spmid、aid=0、from_spmid、action_id、track_id、entity、entity_id +
     * 公共参数 + sign）。官方回调文案：成功「已添加开播提醒～下次开播提醒你～」/
     * 取消「已取消开播提醒～」/失败「添加开播提醒失败，请稍后再试～」；未登录时
     * 服务端可回 guest_window（登录引导）。结束页钮（unite/live/a.smali H :476）
     * 同端点同语义（src=402，埋点 component_name=开播提醒）。
     *
     * 状态来源与局限（勿回退）：官方初始状态来自播放器视图接口（/x/tv/card/view_v2
     * → AutoPlayCard.uploader.has_follow）——重接口且带播放统计等副作用，此处不复用；
     * TV 族无「关注 UP 主状态查询」端点（BiliApiApiService 仅 follow/unfollow/videos），
     * web 房间详情 room/v1/Room/get_info 实测 2026-12-09 亦无 has_follow 字段
     * （仅 attention=关注度计数）→ 本应用无服务端初始状态源：PlayerActivity 用本地
     * 状态（默认未预约，写 code=0 后本地翻转，换内容复位）。已知局限：用户若已在
     * 官方 App/web 关注过主播，本应用初始仍显示「开播提醒」，首次点击发关注——
     * 服务端幂等性未知，返回 code!=0 时如实报错，不虚报成功。
     *
     * 成功判据（与 tvFollowBangumi 同铁律）：无状态查询端点 → 写 code=0 即成功，
     * 文案取官方 toast 口径（中性，不声称服务端已确认）；code=0 时绝不报失败；
     * 写失败 code!=0 如实报错（friendlyInteractError 映射）。
     *
     * 请求口径：完全复用 b68da17 验证过的 TV 请求构造（逐项出处见 tvFollowBangumi
     * 注释）——UA=BiliTV/1.9.0 + Buvid 头、无 Referer/Cookie；form = 业务参数 +
     * TV 公共参数 + sign。官方追踪字段（spmid/aid/from_spmid/action_id/track_id/
     * entity/entity_id）本应用无播放器上报管线，不携带（与 tvFollowBangumi 公共
     * 参数注释同处理；若服务端因缺字段报错按候选清单逐项排查）。
     *
     * 前置守卫（不发请求直接 onError）：未 web 登录 / upMid 缺失 / TV 凭据缺失或过期。
     *
     * @param upMid 主播 uid（LiveRoomInfo.uid；必填，<=0 报错不发）
     * @param book  true=添加开播提醒（关注），false=取消（取关）
     * @param cb    成功 Callback&lt;String&gt; 收官方口径提示文案；失败 onError 携带中文原因
     */
    public static void tvLiveBooking(final long upMid, final boolean book,
                                     final Callback<String> cb) {
        if (cb == null) {
            return;
        }
        final String action = book ? "添加开播提醒" : "取消开播提醒";
        // web 登录守卫（与 tvFollowBangumi 同口径；PlayerActivity 侧另有同判据门控双保险）
        if (!AuthSession.isLogin()) {
            postError(cb, "登录后才能预约哦");
            return;
        }
        if (upMid <= 0) {
            postError(cb, "缺少主播编号（uid），" + action + "未完成");
            return;
        }
        // TV 凭据守卫（/x/tv/upper/* 需 TV OAuth access_key；未 init 安全返回 false/null）
        String accessKey = TvAuthStore.accessKey();
        if (!TvAuthStore.isValid() || accessKey == null || accessKey.trim().isEmpty()) {
            postError(cb, "需要先在登录页完成 TV 扫码登录");
            return;
        }
        // ---- 请求构造：与 tvFollowBangumi 同一套已验证 TV 口径（fix-tv-follow-101；
        // 官方拦截器 DefaultRequestInterceptor 出处见彼处注释）----
        String url = BASE + (book ? "/x/tv/upper/follow" : "/x/tv/upper/unfollow");
        Map<String, String> tvParams = new HashMap<String, String>();
        tvParams.put("access_key", accessKey);
        tvParams.put("fid", String.valueOf(upMid));
        // src=402：官方 N1 const/16 0x192——「开播提醒」来源标识（decoupling/d.smali）
        tvParams.put("src", "402");
        tvParams.put("platform", "android");         // interceptor:111-113 固定常量
        tvParams.put("mobi_app", "android_tv_yst");  // BiliConfig.getMobiApp()
        tvParams.put("appkey", TvAuthClient.APPKEY);
        tvParams.put("build", TV_CLIENT_BUILD);      // 官方 TV v1.9.0 versionCode
        tvParams.put("channel", "master");           // BiliConfig.getChannel()
        tvParams.put("sys_ver", String.valueOf(Build.VERSION.SDK_INT)); // interceptor:165-170
        String brand = Build.BRAND == null ? "" : Build.BRAND;
        tvParams.put("brand", brand);                // interceptor:172-176（Build.BRAND）
        tvParams.put("model", Build.MODEL == null ? "" : Build.MODEL); // interceptor:181-185
        tvParams.put("uid", "0");                    // BiliConfig.getBrandUid() 常量
        tvParams.put("tv_brand", PassportCrypto.resolveTvBrand(brand)); // BiliConfig.getBrand()：skyworth/coocaa→kukai，否则 channel=master
        tvParams.put("sign", TvAuthClient.signParams(tvParams, TvAuthClient.APPSEC));
        FormBody.Builder fb = new FormBody.Builder();
        for (Map.Entry<String, String> e : tvParams.entrySet()) {
            fb.add(e.getKey(), e.getValue());
        }
        // 头部对齐官方 addHeader：TV UA + Buvid；不带 Referer/Cookie（官方 TV 客户端两者皆无）
        Request.Builder rb = new Request.Builder()
                .url(url)
                .header("User-Agent", TV_UA)
                .header("Accept", "application/json, text/plain, */*");
        try {
            String buvid = TvAuthStore.localId();
            if (buvid != null && !buvid.trim().isEmpty()) {
                rb.header("Buvid", buvid);
            }
        } catch (RuntimeException re) {
            // TvAuthStore 未 init 等：缺 Buvid 头不阻断请求（头部尽力而为）
        }
        Request request = rb.post(fb.build()).build();
        Log.d(TAG, "POST " + url);
        // allowNullData=true——写端点 code==0 即成功（成功响应可无 data 字段）
        HTTP.newCall(request).enqueue(new JsonCallback<com.google.gson.JsonElement>(url,
                new TypeToken<Models.Envelope<com.google.gson.JsonElement>>() {
                }.getType(), new Callback<com.google.gson.JsonElement>() {
                    @Override
                    public void onSuccess(com.google.gson.JsonElement data) {
                        // 无状态查询端点 → 写 code=0 即成功（方法注释）；文案 = 官方
                        // toast 口径（中性，不声称服务端已确认）。
                        deliverSuccess(cb, book
                                ? "已添加开播提醒～下次开播提醒你～"
                                : "已取消开播提醒～");
                    }

                    @Override
                    public void onError(String reason) {
                        deliverError(cb, friendlyInteractError(reason, action));
                    }
                }, true));
    }

    /**
     * 默认收藏夹 id（deal 端点需显式收藏夹）：先找名为「默认收藏夹」的夹，
     * 未找到取列表首个（list-all 按创建序，默认收藏夹恒为首个）。
     * 未登录/无收藏夹/缺 DedeUserID 时 onError（调用方提示，不发 deal 请求）。
     */
    public static void fetchDefaultFavFolderId(final Callback<Long> cb) {
        if (cb == null) {
            return;
        }
        if (!AuthSession.isLogin()) {
            postError(cb, "登录后才能收藏哦");
            return;
        }
        String midStr = cookieValue(AuthSession.getCookieHeader(), "DedeUserID");
        long mid = 0;
        if (midStr != null) {
            try {
                mid = Long.parseLong(midStr.trim());
            } catch (NumberFormatException ignored) {
                // 非法 DedeUserID 按缺失处理
            }
        }
        if (mid <= 0) {
            postError(cb, "登录信息不完整（缺少 DedeUserID），请重新登录");
            return;
        }
        fetchFavFolders(mid, new Callback<Models.FavFoldersData>() {
            @Override
            public void onSuccess(Models.FavFoldersData data) {
                if (data == null || data.list == null || data.list.isEmpty()) {
                    deliverError(cb, "未找到可用的收藏夹");
                    return;
                }
                long defId = -1;
                for (Models.FavFolder f : data.list) {
                    if (f != null && "默认收藏夹".equals(f.title)) {
                        defId = f.id;
                        break;
                    }
                }
                if (defId <= 0) {
                    // fix-interact-state-reset：回落「列表首个」须与上方循环同口径判
                    // null——list.get(0) 可能为 null（上方循环已判 f != null），直接
                    // 取 .id 会 NPE。取首个非空夹；全空则报既有错误。
                    Models.FavFolder first = null;
                    for (Models.FavFolder f : data.list) {
                        if (f != null) {
                            first = f;
                            break;
                        }
                    }
                    if (first == null) {
                        deliverError(cb, "未找到可用的收藏夹");
                        return;
                    }
                    defId = first.id;
                }
                deliverSuccess(cb, defId);
            }

            @Override
            public void onError(String reason) {
                deliverError(cb, "获取收藏夹列表失败："
                        + (reason == null || reason.isEmpty() ? "未知错误" : reason));
            }
        });
    }

    /**
     * 观看历史（cursor 分页）：GET /x/web-interface/history/cursor?ps=20&type=archive。
     * type 必须 archive（video/web 为非法枚举，实测 -400）；翻页传上一页 data.cursor
     * （max/view_at/business 追加到 query）；接口无 has_more，list 为空即到头。
     * 匿名/坏 Cookie → code:-101“账号未登录”。
     *
     * @param cursor null 表示第一页
     */
    public static void fetchHistory(Models.HistoryCursor cursor, Callback<Models.HistoryData> cb) {
        if (cb == null) {
            return;
        }
        StringBuilder url = new StringBuilder(BASE)
                .append("/x/web-interface/history/cursor?ps=20&type=archive");
        if (cursor != null) {
            url.append("&max=").append(cursor.max)
                    .append("&view_at=").append(cursor.view_at);
            if (cursor.business != null && !cursor.business.isEmpty()) {
                url.append("&business=").append(cursor.business);
            }
        }
        gatedGet("history", url.toString(),
                new TypeToken<Models.Envelope<Models.HistoryData>>() {
                }.getType(), cb);
    }

    // ---------------------------------------------------------------- 观看进度同步（服务端多端同步，api-probe 2026-12 实测）
    // B 站观看进度由服务端跨端同步（目标视频 BV1Xaq8BYEtk 在服务端历史中 progress=11s 实证）：
    // - 读：GET /x/v2/history?ps=30&max=0&view_at=0&business=，带登录 Cookie（SESSDATA）即可，
    //   无需 wbi 签名；data[] 扁平（aid/bvid/cid/progress/duration/view_at），progress 单位秒；
    //   未登录 code=-101。
    // - 报：POST /x/v2/history/report（form：aid/cid/progress/csrf=<cookie 里的 bili_jct>），
    //   第三方 TV 客户端与 Web 端共用此端点；成功以 code=0 为准。
    // 节流与合并策略由调用方（播放器）负责：上报约 30s 一次、暂停/退出补报；
    // 与本地 LocalHistoryStore 按 max(progress) 合并。本类只做单次请求，不自动重试。

    /** {@link #parseHistoryProgress} 的「解析失败」返回值（区别于 0=无记录）。 */
    static final long HISTORY_PARSE_FAILED = -1L;

    /**
     * 解析 /x/v2/history 响应 JSON → 目标视频的已观看秒数。包级静态纯函数
     * （不触碰 Android/网络，Gson 解析在本线程完成），{@link #fetchHistoryProgress}
     * 与 JVM 单测共用同一实现。
     *
     * <p>匹配规则（fix-resume-multi-p D2）：bvid 相同；条目归属分 P 取
     * {@code watchedCid = page != null ? page.cid : cid}——多 P 条目顶层 cid 是
     * P1 的 cid，实际最后观看分 P 的 cid 在 page.cid（progress 归属该分 P）；
     * page 缺失（老结构/单 P）回退顶层 cid。cid&gt;0 时<b>只接受</b> watchedCid
     * 与目标 cid 一致的条目，多条命中取 view_at 最大；<b>不再</b>回退「同 bvid
     * 最新条」——那会把别的分 P 的进度张冠李戴成本 P 的。cid&lt;=0（调用方仅在
     * 分 P 未知时使用）取同 bvid view_at 最大一条，其进度归属该条 watchedCid
     * （cid 未知时无更精确口径，接受近似）。
     *
     * @param json 历史接口原始响应 JSON（null/空按失败处理）
     * @param bvid 目标视频 bvid（null/空按失败处理）
     * @param cid  目标分 P cid；&lt;=0 表示未知，仅按 bvid 匹配
     * @return -1 = 解析失败（JSON 非法 / code!=0 含 -101 登录态失效 / data 结构缺失，
     *         调用方应按同步失败降级，不得当作「无进度」）；
     *         0 = code==0 但无目标分 P 观看记录（服务端无进度）；
     *         &gt;0 = 命中条目的已观看秒数。
     */
    static long parseHistoryProgress(String json, String bvid, long cid) {
        if (json == null || json.isEmpty() || bvid == null || bvid.isEmpty()) {
            return HISTORY_PARSE_FAILED;
        }
        Models.Envelope<List<Models.HistoryV2Item>> env;
        try {
            env = GSON.fromJson(json,
                    new TypeToken<Models.Envelope<List<Models.HistoryV2Item>>>() {
                    }.getType());
        } catch (JsonSyntaxException e) {
            return HISTORY_PARSE_FAILED;
        }
        if (env == null || env.code != 0 || env.data == null) {
            return HISTORY_PARSE_FAILED;
        }
        long hitProgress = -1L;
        long hitViewAt = Long.MIN_VALUE;
        for (Models.HistoryV2Item item : env.data) {
            if (item == null || !bvid.equals(item.bvid)) {
                continue;
            }
            // fix-resume-multi-p（D2）：条目进度归属最后观看分 P——page.cid 优先，
            // page 缺失（老结构/单 P）回退顶层 cid
            long watchedCid = item.page != null ? item.page.cid : item.cid;
            // 严格 > ：view_at 并列时保留列表靠前（服务端按最近观看降序）的一条
            if (cid <= 0) {
                // 分 P 未知：取同 bvid view_at 最大一条（进度归属其 watchedCid，接受近似）
                if (item.view_at > hitViewAt) {
                    hitViewAt = item.view_at;
                    hitProgress = item.progress;
                }
            } else if (watchedCid == cid && item.view_at > hitViewAt) {
                // cid>0：只接受 watchedCid==cid 的条目（不跨 P 回退）
                if (item.view_at > hitViewAt) {
                    hitViewAt = item.view_at;
                    hitProgress = item.progress;
                }
            }
        }
        // 返回契约不变：-1=解析失败（上面已返回）；0=无记录（cid>0 无目标分 P 命中 /
        // 同 bvid 无条目）；>0=命中条目进度秒数
        return hitProgress >= 0 ? hitProgress : 0L;
    }

    /**
     * 读取目标视频的服务端观看进度（秒）：GET /x/v2/history 列表，经
     * {@link #parseHistoryProgress} 匹配 bvid（cid&gt;0 时只接受归属分 P 精确命中，
     * 不跨 P 回退——fix-resume-multi-p D2）。
     *
     * <p>线程模型：网络与 JSON 解析在 OkHttp 线程，回调一律切主线程（与既有端点一致）。
     * <p>失败降级（静默、单次请求不重试）：缺 bvid / 未登录 / 网络失败 / HTTP 非 2xx /
     * 解析失败（含 code=-101 登录态失效）一律走 {@link Callback#onError}（既有 error
     * 回调约定，中文原因），不吞异常；调用方 onError 时应回落本地进度、不阻塞播放。
     * 服务端无该视频记录 → {@link Callback#onSuccess} 0L。
     *
     * @param bvid 目标视频 bvid
     * @param cid  分 P cid（未知传 0，仅按 bvid 匹配）
     */
    public static void fetchHistoryProgress(String bvid, final long cid,
                                            final Callback<Long> cb) {
        if (cb == null) {
            return;
        }
        if (bvid == null || bvid.isEmpty()) {
            postError(cb, "缺少 bvid，无法同步观看进度");
            return;
        }
        if (!AuthSession.isLogin()) {
            postError(cb, "登录后才能同步观看进度");
            return;
        }
        String url = BASE + "/x/v2/history?ps=30&max=0&view_at=0&business=";
        Request.Builder builder = base(url);
        // 历史接口只需登录 Cookie（SESSDATA），无 wbi 签名要求（api-probe 实测）
        String authCookie = AuthSession.getCookieHeader();
        if (authCookie != null && !authCookie.isEmpty()) {
            builder.header("Cookie", authCookie);
        }
        Request request = builder.get().build();
        Log.d(TAG, "GET(history/progress) " + url + " bvid=" + bvid + " cid=" + cid);
        HTTP.newCall(request).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                try {
                    Log.w(TAG, "history progress fetch failed: " + url, e);
                    String detail = e.getMessage() == null
                            ? e.getClass().getSimpleName() : e.getMessage();
                    postError(cb, "网络请求失败：" + detail);
                } catch (RuntimeException re) {
                    Log.e(TAG, "onFailure handling crashed: " + url, re);
                    postError(cb, "网络请求处理异常：" + safeMsg(re));
                }
            }

            @Override
            public void onResponse(Call call, Response response) {
                try {
                    ResponseBody body = response.body();
                    String text = body == null ? "" : body.string();
                    if (!response.isSuccessful()) {
                        postError(cb, "HTTP " + response.code());
                        return;
                    }
                    // 解析（纯函数，含 code 校验）在 OkHttp 线程完成：
                    // -1=失败（非法 JSON/code!=0/结构缺失），0=无记录，>0=秒数
                    long progress = parseHistoryProgress(text, bvid, cid);
                    if (progress == HISTORY_PARSE_FAILED) {
                        // 截断响应头部入日志便于排查（code/message 在前 160 字符内；
                        // 历史 JSON 不含凭据），回调只给可感知失败，不吞异常
                        Log.w(TAG, "history progress parse failed: bvid=" + bvid
                                + " respHead=" + text.substring(0, Math.min(text.length(), 160)));
                        postError(cb, "同步观看进度失败，请稍后再试");
                    } else {
                        postSuccess(cb, progress);
                    }
                } catch (IOException e) {
                    Log.w(TAG, "history progress read body failed: " + url, e);
                    postError(cb, "响应读取失败：" + e.getMessage());
                } catch (RuntimeException re) {
                    // 兜底：解析链路未捕获的 RuntimeException 不得击穿 OkHttp 线程
                    Log.e(TAG, "history progress response handling crashed: " + url, re);
                    postError(cb, "响应处理异常：" + safeMsg(re));
                } finally {
                    response.close();
                }
            }
        });
    }

    /**
     * 上报观看进度到服务端（秒）：POST /x/v2/history/report（form：aid/cid/progress/
     * csrf），第三方 TV 客户端与 Web 端共用端点，成功以 code=0 为准。csrf 取登录
     * Cookie 的 bili_jct（{@link AuthSession#getCookieValue}）。
     *
     * <p>失败降级（静默增强，调用方不得弹错）：参数非法（aid&lt;=0 / cid&lt;=0 /
     * progressSec&lt;0）/ 未登录 / 缺 csrf / 网络失败 / code!=0 一律记录日志 +
     * 主线程回调 {@code false}（可感知的失败结果），不抛异常、不自动重试；
     * 成功回调 {@code true}。节流节奏（约 30s 一次、暂停/退出补报）由调用方负责。
     *
     * @param aid         视频 aid（bvid 不能替代；&lt;=0 视为无效直接 false）
     * @param cid         分 P cid（&lt;=0 视为无效直接 false）
     * @param progressSec 已观看秒数（&lt;0 视为无效直接 false）
     */
    public static void reportHistoryProgress(long aid, long cid, long progressSec,
                                             final Callback<Boolean> cb) {
        if (cb == null) {
            return;
        }
        if (aid <= 0 || cid <= 0 || progressSec < 0) {
            Log.w(TAG, "history report skipped: invalid params aid=" + aid
                    + " cid=" + cid + " progress=" + progressSec);
            postSuccess(cb, Boolean.FALSE);
            return;
        }
        if (!AuthSession.isLogin()) {
            Log.i(TAG, "history report skipped: not logged in");
            postSuccess(cb, Boolean.FALSE);
            return;
        }
        String csrf = AuthSession.getCookieValue("bili_jct");
        if (csrf == null || csrf.isEmpty()) {
            Log.w(TAG, "history report skipped: missing bili_jct (csrf)");
            postSuccess(cb, Boolean.FALSE);
            return;
        }
        Map<String, String> fields = new HashMap<String, String>();
        fields.put("aid", String.valueOf(aid));
        fields.put("cid", String.valueOf(cid));
        fields.put("progress", String.valueOf(progressSec));
        fields.put("csrf", csrf);
        // allowNullData=true：report 端点 code=0 即成功（成功响应通常无 data）。
        // 失败（网络/HTTP/code!=0）经 JsonCallback onError 统一包装为 false + 日志，
        // 不以错误打断播放器（进度同步是静默增强）。
        postForm(BASE + "/x/v2/history/report", fields,
                new TypeToken<Models.Envelope<com.google.gson.JsonElement>>() {
                }.getType(), true, new Callback<com.google.gson.JsonElement>() {
                    @Override
                    public void onSuccess(com.google.gson.JsonElement data) {
                        deliverSuccess(cb, Boolean.TRUE);
                    }

                    @Override
                    public void onError(String reason) {
                        Log.w(TAG, "history report failed: aid=" + aid + " cid=" + cid
                                + " progress=" + progressSec + " (" + reason + ")");
                        deliverSuccess(cb, Boolean.FALSE);
                    }
                });
    }

    // ---------------------------------------------------------------- R-05 服务端驱动
    // Tab/CategoryMeta + 气泡 TopBar（tvapi-recon/API.md 2026-12-08 匿名实测）：
    // 两接口无强制签名校验，匿名直连可用；官方 UA `Mozilla/5.0 BiliTV/1.9.0` +
    // Referer + buvid3 Cookie。调用方须经 HomeFetchGate（≥2s 串行）+ 10min 缓存
    // （ServerTabSource）控风控；失败由调用方回退静态数据（不重试放大请求量）。

    /**
     * 官方电视端 UA（smali 常量，勘察报告 §0 实测）。fix-tv-follow-101 补充取证：
     * 官方拦截器 DefaultRequestInterceptor.addHeader 用它设 User-Agent
     * （smali_classes4/com/bilibili/okretro/interceptor/DefaultRequestInterceptor.smali:718-721，
     * 值来自 BiliConfig.getAppDefaultUA() → Delegate 实现
     * smali/com/xiaodianshi/tv/yst/startup/StartupTaskHelper$attachBaseContext$1.smali:81-86）。
     * /x/tv/follow/* 等 TV 族端点必须用本 UA（web Chrome UA 口径已被 -101 实测排除）。
     */
    private static final String TV_UA = "Mozilla/5.0 BiliTV/1.9.0";

    private static Request.Builder baseTv(String url) {
        return new Request.Builder()
                .url(url)
                .header("User-Agent", TV_UA)
                .header("Referer", REFERER)
                .header("Accept", "application/json, text/plain, */*");
    }

    /**
     * TV 端点 GET（官方 UA 变体）：语义与 {@link #get} 一致（Envelope 解析、
     * 主线程回调、异常兜底），仅 User-Agent 换成 {@link #TV_UA}。既有 get() 不变。
     */
    @SuppressWarnings("unchecked")
    private static <T> void getTv(String url, Type envelopeType, String cookie,
                                  final Callback<T> cb) {
        if (cb == null) {
            return;
        }
        Request.Builder builder = baseTv(url);
        String authCookie = AuthSession.getCookieHeader();
        String effective = authCookie != null ? authCookie : cookie;
        if (effective != null && !effective.isEmpty()) {
            builder.header("Cookie", effective);
        }
        Request request = builder.get().build();
        // access_key 等同凭据：getTv 日志一律脱敏（反馈列表等带 access_key 的
        // TV 端点走此通道；既有 access_key= 空参调用不受影响）。
        Log.d(TAG, "GET(tv) " + redactAccessKey(url));
        HTTP.newCall(request).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                try {
                    Log.w(TAG, "tv request failed: " + redactAccessKey(url), e);
                    String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    postError(cb, "网络请求失败：" + detail);
                } catch (RuntimeException re) {
                    Log.e(TAG, "onFailure handling crashed: " + redactAccessKey(url), re);
                    postError(cb, "网络请求处理异常：" + safeMsg(re));
                }
            }

            @Override
            public void onResponse(Call call, Response response) {
                try {
                    ResponseBody body = response.body();
                    String text = body == null ? "" : body.string();
                    if (!response.isSuccessful()) {
                        postError(cb, "HTTP " + response.code());
                        return;
                    }
                    // 与 get()/JsonCallback 同口径的响应信封校验；抽出为生产共用解析函数，
                    // JVM 单测直接覆盖实际生产路径（含错误码/坏 JSON/data=null）。
                    EnvelopeParseResult<T> result = parseEnvelopeResponse(text, envelopeType);
                    if (!result.isSuccess()) {
                        Log.w(TAG, "tv response rejected: " + redactAccessKey(url)
                                + " -> " + result.error);
                        postError(cb, result.error);
                    } else {
                        postSuccess(cb, result.data);
                    }
                } catch (IOException e) {
                    Log.w(TAG, "read body failed: " + redactAccessKey(url), e);
                    postError(cb, "响应读取失败：" + e.getMessage());
                } catch (RuntimeException re) {
                    Log.e(TAG, "response handling crashed: " + redactAccessKey(url), re);
                    postError(cb, "响应处理异常：" + safeMsg(re));
                } finally {
                    response.close();
                }
            }
        });
    }

    /**
     * Tab 配置（R-05 核心）：GET /x/tv/region/list —— 官方 CategoryMeta tab 列表
     * （匿名可用；参数 access_key/buvid_smart 可选，实测无参可返 17 tab）。
     * data[] 顺序 = 官方渲染顺序（含追加 tab/图片 tab）。回调主线程。
     */
    public static void fetchTvRegions(Callback<List<TvTabModels.RegionTab>> cb) {
        if (cb == null) {
            return;
        }
        String url = BASE + "/x/tv/region/list?access_key=";
        getTv(url, new TypeToken<Models.Envelope<List<TvTabModels.RegionTab>>>() {
        }.getType(), "buvid3=" + Prefs.buvid3(), cb);
    }

    /**
     * TopBar/气泡（R-05）：GET /x/tv/topbar/combine —— items（搜索 101/个人中心
     * 103/营销位 4 yst://uri/红点/lottie）+ bubble{text,duration,frequency}
     * （匿名可用；guest/transfer_bubble 需登录 -101，不在本接口消费）。回调主线程。
     */
    public static void fetchTopBarCombine(Callback<TvTabModels.TopBarData> cb) {
        if (cb == null) {
            return;
        }
        String url = BASE + "/x/tv/topbar/combine?access_key=";
        getTv(url, new TypeToken<Models.Envelope<TvTabModels.TopBarData>>() {
        }.getType(), "buvid3=" + Prefs.buvid3(), cb);
    }

    // ---------------------------------------------------------------- 频道页（官方 UGCSquareApiService）
    // 官方依据（ibili-spec decoded smali）：
    // - smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/ugc/api/UGCSquareApiService.smali
    //   getUGCSquareGroups → GET /x/tv/channel/v2/list（access_key/page_id/ab_value/pn/
    //     channel_id/ps/pos/channel_name/second_channel_id/region_arg/from_spmid；ps 默认 40）
    //   getUGCSquareCardList → GET /x/tv/channel/v2/content（access_key/channel_id/aid/pn/
    //     ps/pos/first_channel_name/first_channel_id/from_spmid；ps 默认 10）
    // - UGCChannelFragment（smali/com/.../ugc/UGCChannelFragment.smali）：
    //   loadData → reqGroupList(realId, abValue, pn=1, channelId=null, regionArg)；
    //   onGroupItemFocused(id, group) → reqCardList(channelId=group.id, displayId=1,
    //     aid=null, tabPos=position+1, tabName=group.title, ...) 并重置卡片列表；
    //   renderCardList 按 UGCSquareCardListRsp.items（AutoPlayCard[]）渲染。
    // 2026-12-20 匿名实测（TV UA + Referer，access_key=）：
    // - list 返回 channel_list 20 项（前 11 项与官方 dump 一致：搞笑 242/游戏 241/
    //   影视集锦 239/科技数码 238/音乐 232/明星娱乐 236/三农 244/播客 446/
    //   体育运动 237/知识 248/美妆穿搭 235；总数 total=21）；
    // - content 返回 items[]（card_type=1，card_id=aid，auto_play.cid_list[].video_id=cid，
    //   ugc_ext.meta_common_ugc_info.short_link_v2 含 BV 号），has_more/offset 翻页。
    // 字段来源：AutoPlayCard / ugc_ext.meta_common_ugc_info / auto_play（实测响应结构）。

    /** /x/tv/channel/v2/list 的 channel_list 项（GroupItem）。 */
    public static class ChannelGroup {
        /** 频道 id（服务端数值，Gson 转字符串；content 接口 channel_id 即此值）。 */
        public String id;
        public String title;
        public String cover;
        @SerializedName("color_img")
        public String colorImg;
        public long aid;
        public int type;
    }

    /** /x/tv/channel/v2/list 的 data（UGCSquareGroupRsp）。 */
    public static class ChannelGroupData {
        @SerializedName("channel_list")
        public List<ChannelGroup> channelList;
        public int pn;
        public int ps;
        public long total;
    }

    /** /x/tv/channel/v2/content 的单个卡片（AutoPlayCard，仅取频道行卡所需字段）。 */
    public static class ChannelCard {
        @SerializedName("card_type")
        public int cardType;
        @SerializedName("card_id")
        public long cardId;
        public String title;
        /** 部分卡片可能直带 bvid（当前实测无此键，保留直读）。 */
        public String bvid;
        @SerializedName("horizontal_url")
        public String horizontalUrl;
        @SerializedName("ugc_ext")
        public ChannelUgcExt ugcExt;
        @SerializedName("auto_play")
        public ChannelAutoPlay autoPlay;
        public ChannelUploader uploader;
    }

    public static class ChannelUgcExt {
        public long duration;
        @SerializedName("archive_view_int")
        public long archiveViewInt;
        @SerializedName("meta_common_ugc_info")
        public ChannelMetaInfo metaCommonUgcInfo;
    }

    public static class ChannelMetaInfo {
        /** 部分卡片可能直带 bvid（当前实测无此键，保留直读）。 */
        public String bvid;
        public String pic;
        public String title;
        public long cid;
        public long duration;
        @SerializedName("short_link_v2")
        public String shortLinkV2;
        public Models.Owner owner;
        public Models.Stat stat;
    }

    public static class ChannelAutoPlay {
        @SerializedName("cid_list")
        public List<ChannelCid> cidList;
    }

    public static class ChannelCid {
        @SerializedName("video_id")
        public long videoId;
        public long duration;
    }

    public static class ChannelUploader {
        @SerializedName("up_name")
        public String upName;
        @SerializedName("up_mid")
        public long upMid;
    }

    /** /x/tv/channel/v2/content 的 data（UGCSquareCardListRsp + has_more/offset）。 */
    public static class ChannelContentData {
        public List<ChannelCard> items;
        @SerializedName("has_more")
        public boolean hasMore;
        public int offset;
    }

    /**
     * 频道行卡模型（Models.VideoCard 不可改时的频道专用子类）：保留服务端 card_id
     * （aid），与 bvid 一起作为分页去重唯一键（{@link #channelCardKeys}）。
     */
    public static class ChannelVideoCard extends Models.VideoCard {
        public long cardId;
    }

    /** 频道页一次内容请求的结果：已映射的 VideoCard 列表 + 服务端 has_more。 */
    public static class ChannelFeedPage {
        public final List<Models.VideoCard> items;
        public final boolean hasMore;

        public ChannelFeedPage(List<Models.VideoCard> items, boolean hasMore) {
            this.items = items == null ? new ArrayList<Models.VideoCard>() : items;
            this.hasMore = hasMore;
        }
    }

    private static final Pattern BV_PATTERN = Pattern.compile("BV[0-9A-Za-z]{10}");

    /**
     * 频道分组接口 URL（官方 getUGCSquareGroups 默认口径）：
     * access_key= 匿名可用；page_id/ab_value=0；pn=1；ps=40；pos=0；region_arg 空；
     * channel_id/channel_name/second_channel_id 为 null（Retrofit 省略，不发）。
     */
    static String buildChannelGroupsUrl() {
        return BASE + "/x/tv/channel/v2/list?access_key=&page_id=0&ab_value=0"
                + "&pn=1&ps=40&pos=0&region_arg=&from_spmid=";
    }

    /**
     * 频道内容接口 URL（官方 getUGCSquareCardList 默认口径）：
     * channel_id=频道 id；pn=页码（从 1 起）；ps=10（官方默认）；pos=分组位置+1；
     * aid/first_channel_name 为空（Retrofit null 查询参数省略，实测空串可）；
     * first_channel_id=0（UGCChannelFragment 初始/翻页均传默认 0）。
     */
    static String buildChannelContentUrl(String channelId, int pos, int page) {
        String encodedId;
        try {
            encodedId = URLEncoder.encode(channelId == null ? "" : channelId.trim(), "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            encodedId = channelId == null ? "" : channelId.trim();
        }
        return BASE + "/x/tv/channel/v2/content?access_key="
                + "&channel_id=" + encodedId
                + "&pn=" + Math.max(1, page)
                + "&ps=10"
                + "&pos=" + Math.max(1, pos)
                + "&first_channel_name=&first_channel_id=0&from_spmid=";
    }

    /** ChannelGroupData → 有效分组列表（id/title 缺失项丢弃；null 数据返回空列表）。 */
    static List<ChannelGroup> mapChannelGroups(ChannelGroupData data) {
        List<ChannelGroup> out = new ArrayList<ChannelGroup>();
        if (data == null || data.channelList == null) {
            return out;
        }
        for (ChannelGroup g : data.channelList) {
            if (g == null) {
                continue;
            }
            String id = g.id == null ? "" : g.id.trim();
            String title = g.title == null ? "" : g.title.trim();
            if (id.isEmpty() || title.isEmpty()) {
                continue;
            }
            g.id = id;
            g.title = title;
            out.add(g);
        }
        return out;
    }

    /**
     * ChannelContentData → 频道行卡 VideoCard 列表（只保留映射后非空的卡片，单页内
     * 按 cardId/bvid 去重）+ has_more。
     */
    static ChannelFeedPage mapChannelContent(ChannelContentData data) {
        List<Models.VideoCard> items = new ArrayList<Models.VideoCard>();
        if (data != null && data.items != null) {
            Set<String> seen = new HashSet<String>();
            for (ChannelCard card : data.items) {
                Models.VideoCard v = toChannelVideoCard(card);
                if (v == null) {
                    continue;
                }
                Set<String> keys = channelCardKeys(v);
                boolean duplicate = false;
                for (String key : keys) {
                    if (seen.contains(key)) {
                        duplicate = true;
                        break;
                    }
                }
                if (duplicate) {
                    continue;
                }
                seen.addAll(keys);
                items.add(v);
            }
        }
        return new ChannelFeedPage(items, data != null && data.hasMore);
    }

    /**
     * 卡片去重唯一键集合：同时保留 cardId 与 bvid（任一命中已见键即视为重复）；
     * 两者皆缺时退化 cid / title+pic，空卡返回空集合（由调用方按不可识别处理）。
     */
    static Set<String> channelCardKeys(Models.VideoCard card) {
        Set<String> keys = new HashSet<String>();
        if (card == null) {
            return keys;
        }
        if (card instanceof ChannelVideoCard) {
            long cardId = ((ChannelVideoCard) card).cardId;
            if (cardId > 0) {
                keys.add("card:" + cardId);
            }
        }
        if (card.bvid != null && !card.bvid.trim().isEmpty()) {
            keys.add("bvid:" + card.bvid.trim());
        }
        if (keys.isEmpty() && card.cid > 0) {
            keys.add("cid:" + card.cid);
        }
        if (keys.isEmpty()) {
            String title = card.title == null ? "" : card.title.trim();
            String pic = card.pic == null ? "" : card.pic.trim();
            if (!title.isEmpty() || !pic.isEmpty()) {
                keys.add("tp:" + title + "\u0000" + pic);
            }
        }
        return keys;
    }

    /**
     * 按唯一键（cardId/bvid，退化 cid / title+pic）过滤列表：保留首次出现的卡片并
     * 把新键写入 {@code seenKeys}；跨页追加用同一集合即可过滤分页重叠重复卡片。
     */
    static List<Models.VideoCard> filterUniqueChannelCards(List<Models.VideoCard> items,
                                                          Set<String> seenKeys) {
        List<Models.VideoCard> out = new ArrayList<Models.VideoCard>();
        if (items == null) {
            return out;
        }
        Set<String> seen = seenKeys == null ? new HashSet<String>() : seenKeys;
        for (Models.VideoCard card : items) {
            if (card == null) {
                continue;
            }
            Set<String> keys = channelCardKeys(card);
            boolean duplicate = false;
            for (String key : keys) {
                if (seen.contains(key)) {
                    duplicate = true;
                    break;
                }
            }
            if (duplicate) {
                continue;
            }
            seen.addAll(keys);
            out.add(card);
        }
        return out;
    }

    /**
     * AutoPlayCard → Models.VideoCard（首页行卡同构模型，HomeRowAdapter 直接复用）。
     * 字段优先级（实测响应）：title=card.title；pic=horizontal_url / meta.pic；
     * duration=ugc_ext.duration / cid_list[0].duration / meta.duration；
     * owner=uploader.up_name+up_mid / meta.owner；stat.view=ugc_ext.archive_view_int /
     * meta.stat.view；cid=auto_play.cid_list[0].video_id / meta.cid；
     * bvid 从 card.bvid / meta.bvid / meta.short_link_v2（形如 https://b23.tv/BV…) 提取。
     * 标题/封面/bvid 全缺失的脏项返回 null（调用方跳过，不渲染空白卡）。
     */
    static Models.VideoCard toChannelVideoCard(ChannelCard card) {
        if (card == null) {
            return null;
        }
        ChannelMetaInfo meta = card.ugcExt == null ? null : card.ugcExt.metaCommonUgcInfo;
        String title = firstNonEmpty(card.title, meta == null ? null : meta.title);
        String bvid = extractChannelBvid(card, meta);
        String pic = firstNonEmpty(card.horizontalUrl, meta == null ? null : meta.pic);
        if (title.isEmpty() && pic.isEmpty() && bvid == null) {
            return null;
        }
        ChannelVideoCard v = new ChannelVideoCard();
        v.cardId = card.cardId;
        v.bvid = bvid;
        v.title = title;
        v.pic = pic;

        ChannelCid firstCid = null;
        if (card.autoPlay != null && card.autoPlay.cidList != null) {
            for (ChannelCid c : card.autoPlay.cidList) {
                if (c != null) {
                    firstCid = c;
                    break;
                }
            }
        }
        long cid = firstCid != null && firstCid.videoId > 0
                ? firstCid.videoId : (meta == null ? 0 : meta.cid);
        v.cid = cid;

        long duration = card.ugcExt != null && card.ugcExt.duration > 0
                ? card.ugcExt.duration
                : (firstCid != null && firstCid.duration > 0
                ? firstCid.duration : (meta == null ? 0 : meta.duration));
        v.duration = Math.max(0, duration);

        String ownerName = firstNonEmpty(
                card.uploader == null ? null : card.uploader.upName,
                meta == null || meta.owner == null ? null : meta.owner.name);
        long ownerMid = card.uploader != null && card.uploader.upMid > 0
                ? card.uploader.upMid
                : (meta == null || meta.owner == null ? 0 : meta.owner.mid);
        if (!ownerName.isEmpty() || ownerMid > 0) {
            Models.Owner owner = new Models.Owner();
            owner.name = ownerName;
            owner.mid = ownerMid;
            v.owner = owner;
        }

        long view = card.ugcExt != null && card.ugcExt.archiveViewInt > 0
                ? card.ugcExt.archiveViewInt
                : (meta == null || meta.stat == null ? 0 : meta.stat.view);
        if (view > 0) {
            Models.Stat stat = new Models.Stat();
            stat.view = view;
            v.stat = stat;
        }
        return v;
    }

    /**
     * 提取频道卡片 bvid：优先直读 bvid 字段，再取 short_link_v2 中的 BV 号
     * （官方 AutoPlayCard 实测短链 https://b23.tv/BV…；格式 BV+10 位 Base58 字符）。
     */
    static String extractChannelBvid(ChannelCard card, ChannelMetaInfo meta) {
        String[] candidates = {
                card == null ? null : card.bvid,
                meta == null ? null : meta.bvid,
                meta == null ? null : meta.shortLinkV2
        };
        for (String s : candidates) {
            if (s == null || s.isEmpty()) {
                continue;
            }
            Matcher m = BV_PATTERN.matcher(s);
            if (m.find()) {
                return m.group();
            }
        }
        return null;
    }

    private static String firstNonEmpty(String a, String b) {
        if (a != null && !a.trim().isEmpty()) {
            return a.trim();
        }
        if (b != null && !b.trim().isEmpty()) {
            return b.trim();
        }
        return "";
    }

    /**
     * 频道分组列表（左 chips 官方数据源）：GET /x/tv/channel/v2/list。
     * 匿名可用（access_key=），TV UA + Referer；经 HomeFetchGate 调度由调用方负责。
     */
    public static void fetchChannelGroups(final Callback<List<ChannelGroup>> cb) {
        if (cb == null) {
            return;
        }
        getTv(buildChannelGroupsUrl(),
                new TypeToken<Models.Envelope<ChannelGroupData>>() {
                }.getType(), "buvid3=" + Prefs.buvid3(),
                new Callback<ChannelGroupData>() {
                    @Override
                    public void onSuccess(ChannelGroupData data) {
                        deliverSuccess(cb, mapChannelGroups(data));
                    }

                    @Override
                    public void onError(String reason) {
                        deliverError(cb, reason);
                    }
                });
    }

    /**
     * 频道内容列表（右侧单列行卡官方数据源）：GET /x/tv/channel/v2/content。
     * 匿名可用；pos 传 0 起分组位置（内部 +1 对齐官方 tabPos）；pn 从 1 起；ps=10。
     * 成功回调映射后的 VideoCard 列表 + has_more；失败走 onError（中文原因）。
     */
    public static void fetchChannelContent(String channelId, int position, int page,
                                           final Callback<ChannelFeedPage> cb) {
        if (cb == null) {
            return;
        }
        String id = channelId == null ? "" : channelId.trim();
        if (id.isEmpty()) {
            postError(cb, "缺少频道编号");
            return;
        }
        String url = buildChannelContentUrl(id, position + 1, page);
        getTv(url, new TypeToken<Models.Envelope<ChannelContentData>>() {
        }.getType(), "buvid3=" + Prefs.buvid3(),
                new Callback<ChannelContentData>() {
                    @Override
                    public void onSuccess(ChannelContentData data) {
                        deliverSuccess(cb, mapChannelContent(data));
                    }

                    @Override
                    public void onError(String reason) {
                        deliverError(cb, reason);
                    }
                });
    }

    // ---------------------------------------------------------------- 官方反馈
    // TRI-07 不感兴趣（34）/ TRI-06 直播举报（47）数据层（纯数据层，不含 UI）。
    // 官方取证（ibili-spec/decoded smali，2026-12-21 逐行核）：
    // - BiliApiApiService.feedbackList：GET /x/tv/feed/feedback/list，
    //   Query（均 @Nullable，Retrofit null 省略）：access_key/aid/sid/epid/business
    //   → GeneralResponse<FeedBackRes>。
    // - BiliApiApiService.feedback：POST /x/tv/feed/feedback/add（FormUrlEncoded），
    //   Field 顺序：aid/cid/sid/epid/ep_type/upid/access_key/type_id/content/
    //   scene/from_spmid/spmid/is_ad → GeneralResponse<JSONObject>。
    // - BiliApiApiService.liveFeedbackList：GET /x/tv/live/feedback/list，
    //   Query：access_key/room_id(J)/up_mid(String) → GeneralResponse<LiveFeedBackRes>。
    // - BiliApiApiService.liveFeedback：POST /x/tv/live/feedback/add（FormUrlEncoded），
    //   Field 顺序：access_key/room_id(J)/up_mid(String)/reason → GeneralResponse<JSONObject>。
    // 调用方口径（NegativeFeedbackService.b0 / LiveFeedbackService.F、W）：
    // - 提交时 type_id = 选中分组 FeedBack.id；content = String.valueOf(选中 Content.id)；
    //   live reason = 选中 contents[] 元素原文（item tag 的 String）。
    // - feed 派生：ep_type = f0（raw epType 9→1、7→3、其余含 1/null→2）；
    //   scene = g0（spmid=="ott-platform.ott-recommend.0.0"→1；以
    //   "ott-platform.ott-recommend" 开头→2；=="ott-platform.ott-update-recommand"→4；
    //   其余→3）；is_ad = m0（params.isAd() ? 1 : 0）；upid = j0（AutoPlayCard
    //   uploader.upMid，缺省 0）；sid 由 seasonId String 转 long，失败/缺省 0；
    //   from_spmid/spmid 缺省 ""。live up_mid = PlayableParams.getUpId()（String）。
    // 未证实（不臆造）：官方拦截器对反馈端点的公共参数/加签口径（tvFollow 探针
    // 结论仅针对 /x/tv/follow/*，未对 feedback/* 实测）——本层只发官方 Field，
    // 请求头走 baseTv 统一口径（TV UA + Referer + Accept，不显式加 Cookie），
    // 官方 addHeader 对 feedback/* 的取证尚未做；若实测 -101 再按 tvFollow
    // 补参/加签路径单独核；feedbackList 的 business 取值来源
    // （KidBlacklistContent.getBusiness()）与 PGC 路径 ep_type 原始值未证实，
    // 调用方须显式传入，不得猜。青少年/儿童黑名单分支数据仅保留，不消费。
    // access_key 取自 TvAuthStore（TV 扫码登录凭据，与 tvFollow 同源）；无有效
    // 凭据时不发请求并 onError 提示先 TV 扫码登录。提交成功判据：code==0
    // （allowNullData=true，成功响应可无 data），回调收 JsonElement（可能 null）。

    /**
     * TV 反馈端点表单 POST：请求头由 baseTv 统一给出（TV UA + Referer + Accept，
     * 不显式加 Cookie——不带 AuthSession 登录 Cookie，access_key 走表单字段）；
     * 仅打端点路径日志（经 redactAccessKey，当前 url 无查询串），body 含
     * access_key 绝不打。
     */
    private static <T> void postTvForm(String url, Map<String, String> fields,
                                       Type envelopeType, final Callback<T> cb) {
        FormBody.Builder fb = new FormBody.Builder();
        if (fields != null) {
            for (Map.Entry<String, String> e : fields.entrySet()) {
                fb.add(e.getKey(), e.getValue() == null ? "" : e.getValue());
            }
        }
        Request request = baseTv(url).post(fb.build()).build();
        Log.d(TAG, "POST(tv) " + redactAccessKey(url));
        HTTP.newCall(request).enqueue(new JsonCallback<T>(url, envelopeType, cb, true));
    }

    /** 有效 TV access_key；无/过期凭据返回 null（调用方据此不发请求）。 */
    private static String feedbackAccessKey() {
        try {
            if (!TvAuthStore.isValid()) {
                return null;
            }
            String key = TvAuthStore.accessKey();
            return key == null || key.trim().isEmpty() ? null : key;
        } catch (RuntimeException re) {
            Log.w(TAG, "TvAuthStore accessKey unavailable", re);
            return null;
        }
    }

    /**
     * {@code GET /x/tv/feed/feedback/list} URL（官方 feedbackList 顺序）：
     * aid/sid/epid/business/access_key 任一为 null 时省略该参数（Retrofit
     * {@code @Nullable} 查询参数口径）；数值参数以 long 原样下发。
     */
    static String buildTvFeedFeedbackListUrl(String accessKey, Long aid, Long sid,
                                             Long epid, String business) {
        StringBuilder sb = new StringBuilder(BASE).append("/x/tv/feed/feedback/list?");
        boolean first = true;
        if (accessKey != null) {
            sb.append("access_key=").append(enc(accessKey));
            first = false;
        }
        if (aid != null) {
            sb.append(first ? "" : "&").append("aid=").append(aid.longValue());
            first = false;
        }
        if (sid != null) {
            sb.append(first ? "" : "&").append("sid=").append(sid.longValue());
            first = false;
        }
        if (epid != null) {
            sb.append(first ? "" : "&").append("epid=").append(epid.longValue());
            first = false;
        }
        if (business != null) {
            sb.append(first ? "" : "&").append("business=").append(enc(business));
        }
        return sb.toString();
    }

    /**
     * {@code POST /x/tv/feed/feedback/add} 表单字段（官方 feedback Field 顺序）：
     * aid/cid/sid/epid 为 long 原样；content 为已字符串化的选中 Content.id
     * （官方 {@code String.valueOf(Content.getId())}）；from_spmid/spmid/
     * access_key/content 为 null 时下发空串（官方 b0 缺省 "" 口径）。
     */
    static Map<String, String> buildTvFeedFeedbackForm(long aid, long cid, long sid,
                                                       long epid, int epType, long upid,
                                                       String accessKey, int typeId,
                                                       String content, int scene,
                                                       String fromSpmid, String spmid,
                                                       int isAd) {
        Map<String, String> fields = new LinkedHashMap<String, String>();
        fields.put("aid", String.valueOf(aid));
        fields.put("cid", String.valueOf(cid));
        fields.put("sid", String.valueOf(sid));
        fields.put("epid", String.valueOf(epid));
        fields.put("ep_type", String.valueOf(epType));
        fields.put("upid", String.valueOf(upid));
        fields.put("access_key", accessKey == null ? "" : accessKey);
        fields.put("type_id", String.valueOf(typeId));
        fields.put("content", content == null ? "" : content);
        fields.put("scene", String.valueOf(scene));
        fields.put("from_spmid", fromSpmid == null ? "" : fromSpmid);
        fields.put("spmid", spmid == null ? "" : spmid);
        fields.put("is_ad", String.valueOf(isAd));
        return fields;
    }

    /** 官方 f0：原始 epType 9→1、7→3、其余（含 1/null）→2。 */
    static int deriveFeedEpType(Integer rawEpType) {
        if (rawEpType != null) {
            if (rawEpType.intValue() == 9) {
                return 1;
            }
            if (rawEpType.intValue() == 7) {
                return 3;
            }
        }
        return 2;
    }

    /** 官方 g0：按 spmid 派生 scene（判别顺序与 smali 一致，先精确后前缀）。 */
    static int deriveFeedScene(String spmid) {
        if ("ott-platform.ott-recommend.0.0".equals(spmid)) {
            return 1;
        }
        if (spmid != null && spmid.startsWith("ott-platform.ott-recommend")) {
            return 2;
        }
        if ("ott-platform.ott-update-recommand".equals(spmid)) {
            return 4;
        }
        return 3;
    }

    /** 官方 m0：is_ad = isAd ? 1 : 0。 */
    static int deriveFeedIsAd(boolean isAd) {
        return isAd ? 1 : 0;
    }

    /**
     * {@code GET /x/tv/live/feedback/list} URL（官方 liveFeedbackList 顺序）：
     * upMid 为 null 时下发空串（官方 W() 缺省 "" 口径）。
     */
    static String buildTvLiveFeedbackListUrl(String accessKey, long roomId, String upMid) {
        return BASE + "/x/tv/live/feedback/list?access_key="
                + enc(accessKey == null ? "" : accessKey)
                + "&room_id=" + roomId
                + "&up_mid=" + enc(upMid == null ? "" : upMid);
    }

    /**
     * {@code POST /x/tv/live/feedback/add} 表单字段（官方 liveFeedback Field 顺序）：
     * reason 为选中 contents[] 元素原文；access_key/up_mid/reason 为 null 时下发空串。
     */
    static Map<String, String> buildTvLiveFeedbackForm(String accessKey, long roomId,
                                                       String upMid, String reason) {
        Map<String, String> fields = new LinkedHashMap<String, String>();
        fields.put("access_key", accessKey == null ? "" : accessKey);
        fields.put("room_id", String.valueOf(roomId));
        fields.put("up_mid", upMid == null ? "" : upMid);
        fields.put("reason", reason == null ? "" : reason);
        return fields;
    }

    /**
     * 不感兴趣反馈原因列表：GET /x/tv/feed/feedback/list。
     * aid/sid/epid 任一可空（UGC 传 aid、PGC 传 sid/epid）；business 调用方
     * 显式传入（取值未证实，不得猜）。成功回调主线程收
     * {@link FeedbackModels.FeedFeedbackData}（list 缺失时字段为 null，UI 按空态
     * 处理）；无 TV 凭据不发请求并 onError。
     */
    public static void fetchTvFeedFeedbackList(Long aid, Long sid, Long epid,
                                               String business,
                                               final Callback<FeedbackModels.FeedFeedbackData> cb) {
        if (cb == null) {
            return;
        }
        String accessKey = feedbackAccessKey();
        if (accessKey == null) {
            postError(cb, "需要先在登录页完成 TV 扫码登录");
            return;
        }
        getTv(buildTvFeedFeedbackListUrl(accessKey, aid, sid, epid, business),
                new TypeToken<Models.Envelope<FeedbackModels.FeedFeedbackData>>() {
                }.getType(), "buvid3=" + Prefs.buvid3(), cb);
    }

    /**
     * 提交不感兴趣反馈参数校验（纯函数，与 {@link #submitTvLiveFeedback} 的
     * roomId/reason 守卫对称）：typeId 须为选中分组 id（&gt;0）、content 须为
     * 选中选项 id 的非空字符串；非法返回中文 onError 原因，合法返回 null。
     */
    static String validateTvFeedFeedbackArgs(int typeId, String content) {
        if (typeId <= 0) {
            return "缺少反馈类型";
        }
        if (content == null || content.trim().isEmpty()) {
            return "缺少反馈内容";
        }
        return null;
    }

    /**
     * 提交不感兴趣反馈：POST /x/tv/feed/feedback/add（表单字段见
     * {@link #buildTvFeedFeedbackForm}）。epType/scene/isAd 须为已派生值
     * （UI 侧用 {@link #deriveFeedEpType}/{@link #deriveFeedScene}/
     * {@link #deriveFeedIsAd} 从播放参数派生）；typeId=选中分组 id，
     * content=String.valueOf(选中选项 id)。typeId&lt;=0 或 content 空时不发
     * 请求并 onError（与 live 口径对称）；code==0 即成功（回调收 JsonElement，
     * 可能为 null）；失败 onError 携带中文原因。
     */
    public static void submitTvFeedFeedback(final long aid, final long cid, final long sid,
                                            final long epid, final int epType,
                                            final long upid, final int typeId,
                                            final String content, final int scene,
                                            final String fromSpmid, final String spmid,
                                            final int isAd, final Callback<JsonElement> cb) {
        if (cb == null) {
            return;
        }
        String invalid = validateTvFeedFeedbackArgs(typeId, content);
        if (invalid != null) {
            postError(cb, invalid);
            return;
        }
        String accessKey = feedbackAccessKey();
        if (accessKey == null) {
            postError(cb, "需要先在登录页完成 TV 扫码登录");
            return;
        }
        postTvForm(BASE + "/x/tv/feed/feedback/add",
                buildTvFeedFeedbackForm(aid, cid, sid, epid, epType, upid, accessKey,
                        typeId, content, scene, fromSpmid, spmid, isAd),
                new TypeToken<Models.Envelope<JsonElement>>() {
                }.getType(), cb);
    }

    /**
     * 直播举报原因列表：GET /x/tv/live/feedback/list（仅直播，roomId 必填）。
     * upMid 为主播 mid 的 String（官方 getUpId()）；成功回调主线程收
     * {@link FeedbackModels.LiveFeedbackData}；roomId&lt;=0 或无 TV 凭据不发请求。
     */
    public static void fetchTvLiveFeedbackList(long roomId, String upMid,
                                               final Callback<FeedbackModels.LiveFeedbackData> cb) {
        if (cb == null) {
            return;
        }
        if (roomId <= 0) {
            postError(cb, "缺少直播间编号");
            return;
        }
        String accessKey = feedbackAccessKey();
        if (accessKey == null) {
            postError(cb, "需要先在登录页完成 TV 扫码登录");
            return;
        }
        getTv(buildTvLiveFeedbackListUrl(accessKey, roomId, upMid),
                new TypeToken<Models.Envelope<FeedbackModels.LiveFeedbackData>>() {
                }.getType(), "buvid3=" + Prefs.buvid3(), cb);
    }

    /**
     * 提交直播举报：POST /x/tv/live/feedback/add。reason 为列表 contents[]
     * 中选中项的原文（不传 id）；code==0 即成功（回调收 JsonElement，可能为
     * null）；roomId&lt;=0、reason 空或无 TV 凭据时不发请求并 onError。
     */
    public static void submitTvLiveFeedback(final long roomId, final String upMid,
                                            final String reason, final Callback<JsonElement> cb) {
        if (cb == null) {
            return;
        }
        if (roomId <= 0) {
            postError(cb, "缺少直播间编号");
            return;
        }
        if (reason == null || reason.trim().isEmpty()) {
            postError(cb, "缺少举报原因");
            return;
        }
        String accessKey = feedbackAccessKey();
        if (accessKey == null) {
            postError(cb, "需要先在登录页完成 TV 扫码登录");
            return;
        }
        postTvForm(BASE + "/x/tv/live/feedback/add",
                buildTvLiveFeedbackForm(accessKey, roomId, upMid, reason),
                new TypeToken<Models.Envelope<JsonElement>>() {
                }.getType(), cb);
    }

    // ---------------------------------------------------------------- 设置页（Phase 2）

    /** {@code GET /x/tv/setting/privacy} URL（官方 YstSecondaryApiService
     *  requirePrivacySettings，{@code @Nullable} access_key）：null → 空串下发
     *  （官方无 access_key 时照调）。 */
    static String privacySettingsUrl(String accessKey) {
        return BASE + "/x/tv/setting/privacy?access_key=" + enc(accessKey == null ? "" : accessKey);
    }

    /** 隐私设置列表：GET /x/tv/setting/privacy。无 access_key 也照调
     *  （调用方以 TvAuthStore.accessKey() fallback ""）；data 缺失走 onError。 */
    public static void fetchPrivacySettings(String accessKey,
                                            final Callback<Models.PrivacySettingsResponse> cb) {
        if (cb == null) {
            return;
        }
        getTv(privacySettingsUrl(accessKey),
                new TypeToken<Models.Envelope<Models.PrivacySettingsResponse>>() {
                }.getType(), "buvid3=" + Prefs.buvid3(), cb);
    }

    /** {@code POST /x/tv/setting/privacy_submit} URL（官方 submitPrivacySettings
     *  查询参数顺序：access_key / guest_access_key / appkey）。guest_access_key
     *  本 app 无来源 → 调用方传 "" 并注明；appkey 用 TV 登录同款
     *  {@link TvAuthClient#APPKEY}。 */
    static String privacySubmitUrl(String accessKey, String guestAccessKey) {
        return BASE + "/x/tv/setting/privacy_submit?access_key="
                + enc(accessKey == null ? "" : accessKey)
                + "&guest_access_key=" + enc(guestAccessKey == null ? "" : guestAccessKey)
                + "&appkey=" + enc(TvAuthClient.APPKEY);
    }

    /** TV JSON POST：Content-Type/Accept application/json；响应与表单 POST
     *  同口径（JsonCallback，allowNullData=true：code==0 即成功，data 可缺）。
     *  日志仅打脱敏 URL，body 绝不打。 */
    private static <T> void postTvJson(String url, String jsonBody, Type envelopeType,
                                       final Callback<T> cb) {
        MediaType jsonType = MediaType.parse("application/json; charset=utf-8");
        RequestBody body = RequestBody.create(jsonType, jsonBody == null ? "" : jsonBody);
        Request request = baseTv(url)
                .header("Accept", "application/json")
                .post(body)
                .build();
        Log.d(TAG, "POST(tv,json) " + redactAccessKey(url));
        HTTP.newCall(request).enqueue(new JsonCallback<T>(url, envelopeType, cb, true));
    }

    /** 提交单项隐私设置：POST /x/tv/setting/privacy_submit，JSON body 由
     *  {@link SettingPageLogic#buildPrivacySubmitBody} 生成（立即提交，非批量）。
     *  body 为空/null → 不发请求并 onError（buildPrivacySubmitBody 空 name
     *  返回 null）。成功判据 code==0（回调收 JsonElement，
     *  可能为 null）。 */
    public static void submitPrivacySettings(String body, String accessKey,
                                             String guestAccessKey, final Callback<JsonElement> cb) {
        if (cb == null) {
            return;
        }
        if (body == null || body.trim().isEmpty()) {
            postError(cb, "缺少隐私设置数据");
            return;
        }
        postTvJson(privacySubmitUrl(accessKey, guestAccessKey), body,
                new TypeToken<Models.Envelope<JsonElement>>() {
                }.getType(), cb);
    }

    /** {@code GET /x/tv/global_config} URL（官方 getGlobalConfig，access_key
     *  {@code @NotNull}；调用方以 TvAuthStore.accessKey() fallback ""）。 */
    static String globalConfigUrl(String accessKey) {
        return BASE + "/x/tv/global_config?access_key=" + enc(accessKey == null ? "" : accessKey);
    }

    /** 全局配置：GET /x/tv/global_config（高级设置说明文字 feed_introduce.desc）。
     *  data 缺失走 onError。 */
    public static void fetchGlobalConfig(String accessKey,
                                         final Callback<Models.GlobalConfigData> cb) {
        if (cb == null) {
            return;
        }
        getTv(globalConfigUrl(accessKey),
                new TypeToken<Models.Envelope<Models.GlobalConfigData>>() {
                }.getType(), "buvid3=" + Prefs.buvid3(), cb);
    }
}
