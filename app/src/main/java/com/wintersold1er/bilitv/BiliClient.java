package com.wintersold1er.bilitv;

import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.lang.reflect.Type;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import okhttp3.Call;
import okhttp3.FormBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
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
        Log.d(TAG, "GET " + url);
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
     *   <li>true（互动类单项写端点经 postForm 传入）：code==0 即成功——like/
     *       like_cancel/coin/add/收藏 deal 服务端成功时常无 data 字段（2026-12-09
     *       实测 like_cancel code=0 无 data），回调收 null 数据，由调用方按
     *       「成功无数据」处理，不得再误报失败（否则菜单标签与服务器状态 desync）。</li>
     * </ul>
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
                Log.w(TAG, "request failed: " + url, e);
                String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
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
                // gaps4-p1：PgcEnvelope（result 键）与 Envelope（data 键）非继承关系，
                // 直接强转 Envelope 会对 fetchPgcSeasonDetail 等必 CCE；统一归一为 Envelope。
                Object parsed = GSON.fromJson(text, envelopeType);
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
                    postError(cb, "响应解析为空");
                } else if (env.code != 0) {
                    postError(cb, "接口返回 code=" + env.code
                            + (env.message == null || env.message.isEmpty() ? "" : " " + env.message));
                } else if (env.data == null && !allowNullData) {
                    // fix-round21-D1：仅「必须有 data 才能继续」的端点在此报错（GET 读端点
                    // 经 get() 恒 allowNullData=false：播放地址/季详情/收藏夹列表等）。
                    // 互动类单项写端点（allowNullData=true）code==0 即成功，走下方成功分支。
                    postError(cb, "接口数据为空");
                } else {
                    // data 可能为 null：allowNullData=true 的写端点（like/like_cancel/
                    // coin/add/收藏 deal）成功时常无 data 字段——code==0 即成功，回调收
                    // null 数据，调用方按「成功无数据」处理（回调内自行判空，不得误报失败）。
                    final T data = env.data;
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
                }
            } catch (JsonSyntaxException e) {
                Log.w(TAG, "json parse failed: " + url, e);
                postError(cb, "响应解析失败");
            } catch (IOException e) {
                Log.w(TAG, "read body failed: " + url, e);
                postError(cb, "响应读取失败：" + e.getMessage());
            } catch (RuntimeException re) {
                // 兜底：解析/处理链路中未捕获的 RuntimeException 不得击穿 OkHttp 线程
                Log.e(TAG, "response handling crashed: " + url, re);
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
        String encoded;
        try {
            encoded = URLEncoder.encode(term, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            cb.onError("关键词编码失败");
            return;
        }
        getRaw(SUGGEST_BASE + "/main/suggest?term=" + encoded + "&main_ver=v1&highlight=",
                new Callback<String>() {
                    @Override
                    public void onSuccess(String text) {
                        java.util.List<String> words = new java.util.ArrayList<>();
                        try {
                            com.google.gson.JsonObject root =
                                    com.google.gson.JsonParser.parseString(text).getAsJsonObject();
                            com.google.gson.JsonElement code = root.get("code");
                            if (code == null || code.getAsInt() != 0) {
                                postError(cb, "suggest 接口 code="
                                        + (code == null ? "null" : String.valueOf(code.getAsInt())));
                                return;
                            }
                            com.google.gson.JsonElement result = root.get("result");
                            com.google.gson.JsonElement tag = result == null || !result.isJsonObject()
                                    ? null : result.getAsJsonObject().get("tag");
                            if (tag != null && tag.isJsonArray()) {
                                java.util.Set<String> seen = new java.util.HashSet<>();
                                for (com.google.gson.JsonElement it : tag.getAsJsonArray()) {
                                    if (!it.isJsonObject() || words.size() >= 8) {
                                        continue;
                                    }
                                    com.google.gson.JsonObject o = it.getAsJsonObject();
                                    for (String k : new String[]{"value", "term"}) {
                                        com.google.gson.JsonElement v = o.get(k);
                                        if (v != null && v.isJsonPrimitive()) {
                                            String w = v.getAsString().trim();
                                            if (!w.isEmpty() && seen.add(w)) {
                                                words.add(w);
                                            }
                                            break;
                                        }
                                    }
                                }
                            }
                        } catch (RuntimeException e) {
                            Log.w(TAG, "suggest parse failed", e);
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
     */
    private static void getRaw(String url, final Callback<String> cb) {
        Request request = base(url).get().build();
        Log.d(TAG, "GET " + url);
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
                Log.w(TAG, "request failed, retry once: " + url + " (" + reason + ")");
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

    /** 直播房间信息：Room/get_info（roomId 也接受短号 short_id；完全匿名）。 */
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
        tvParams.put("tv_brand", brand);             // interceptor:213-217（getBrand()=Build.BRAND）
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
        tvParams.put("tv_brand", brand);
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
        tvParams.put("tv_brand", brand);             // interceptor:213-217（getBrand()=Build.BRAND）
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
        Log.d(TAG, "GET(tv) " + url);
        HTTP.newCall(request).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                try {
                    Log.w(TAG, "tv request failed: " + url, e);
                    String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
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
                    // gaps4-p1：PgcEnvelope（result 键）与 Envelope（data 键）非继承关系，
                    // 直接强转 Envelope 会对 fetchPgcSeasonDetail 等必 CCE；统一归一为 Envelope。
                    Object parsed = GSON.fromJson(text, envelopeType);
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
                        postError(cb, "响应解析为空");
                    } else if (env.code != 0) {
                        postError(cb, "接口返回 code=" + env.code
                                + (env.message == null || env.message.isEmpty() ? "" : " " + env.message));
                    } else if (env.data == null) {
                        postError(cb, "接口数据为空");
                    } else {
                        postSuccess(cb, env.data);
                    }
                } catch (JsonSyntaxException e) {
                    Log.w(TAG, "json parse failed: " + url, e);
                    postError(cb, "响应解析失败");
                } catch (IOException e) {
                    Log.w(TAG, "read body failed: " + url, e);
                    postError(cb, "响应读取失败：" + e.getMessage());
                } catch (RuntimeException re) {
                    Log.e(TAG, "response handling crashed: " + url, re);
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
}