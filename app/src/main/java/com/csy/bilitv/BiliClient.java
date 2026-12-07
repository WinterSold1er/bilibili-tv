package com.csy.bilitv;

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
import java.util.List;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * B 站公开 API 客户端（匿名链路，勘察结论见 api-recon/API.md）。
 * - 所有请求异步执行（OkHttp enqueue），回调保证切回主线程；
 * - UA 必填（CDN 播放地址无 UA 会 403），Referer 建议带；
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
        HTTP.newCall(request).enqueue(new okhttp3.Callback() {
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
                    Models.Envelope<T> env =
                            (Models.Envelope<T>) GSON.fromJson(text, envelopeType);
                    if (env == null) {
                        postError(cb, "响应解析为空");
                    } else if (env.code != 0) {
                        postError(cb, "接口返回 code=" + env.code
                                + (env.message == null || env.message.isEmpty() ? "" : " " + env.message));
                    } else if (env.data == null) {
                        postError(cb, "接口数据为空");
                    } else {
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
        });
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

    /** 推荐流：data.item[]，fresh_idx 从 1 起递增翻页。 */
    public static void fetchRcmd(int freshIdx, Callback<Models.RcmdData> cb) {
        get(BASE + "/x/web-interface/index/top/feed/rcmd?ps=20&fresh_idx=" + freshIdx
                        + "&fresh_type=4&feed_version=V8",
                new TypeToken<Models.Envelope<Models.RcmdData>>() {
                }.getType(), null, cb);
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

    /** 搜索：需 buvid3 Cookie（无则 412 风控）。 */
    public static void search(String keyword, int page, Callback<Models.SearchData> cb) {
        String encoded;
        try {
            encoded = URLEncoder.encode(keyword, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            cb.onError("关键词编码失败");
            return;
        }
        get(BASE + "/x/web-interface/search/type?search_type=video&keyword=" + encoded
                        + "&page=" + page,
                new TypeToken<Models.Envelope<Models.SearchData>>() {
                }.getType(), "buvid3=" + Prefs.buvid3(), cb);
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
        Request request = base(url, referer).get().build();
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

    /**
     * 加载视频弹幕（seg.so protobuf，TV 端推荐）：每段覆盖 6 分钟，最多取前
     * maxSegments 段（3 段≈18 分钟），合并后按 progress（出现时间）升序。
     * 单段失败（含内部重试 1 次）跳过该段继续；全部段失败才报错。
     * 匿名完全可用，无需 Cookie/WBI。
     *
     * @param aid         视频 aid（pid 参数）
     * @param cid         视频 cid（oid 参数）
     * @param maxSegments 最多加载的段数（≤0 按 1 处理）
     */
    public static void loadDanmaku(long aid, long cid, int maxSegments,
                                   final Callback<List<DanmakuItem>> cb) {
        if (cb == null) {
            return;
        }
        final int segments = Math.max(1, maxSegments);
        fetchDanmakuSegment(aid, cid, 1, segments, new ArrayList<DanmakuItem>(),
                new int[]{0}, cb);
    }

    private static void fetchDanmakuSegment(long aid, long cid, int index, int total,
                                            final List<DanmakuItem> acc, final int[] stats,
                                            final Callback<List<DanmakuItem>> cb) {
        if (index > total) {
            if (stats[0] == 0) {
                postError(cb, "弹幕加载失败");
                return;
            }
            Collections.sort(acc, new Comparator<DanmakuItem>() {
                @Override
                public int compare(DanmakuItem a, DanmakuItem b) {
                    return Long.compare(a.progressMs, b.progressMs);
                }
            });
            postSuccess(cb, acc);
            return;
        }
        String url = BASE + "/x/v2/dm/web/seg.so?type=1&oid=" + cid + "&pid=" + aid
                + "&segment_index=" + index;
        getBytes(url, REFERER, new Callback<byte[]>() {
            @Override
            public void onSuccess(byte[] data) {
                stats[0]++;
                try {
                    acc.addAll(DanmakuParser.parseSegSo(data));
                } catch (RuntimeException re) {
                    // 解析器内部已做截断保护，此处仅兜底：坏段跳过不影响其它段
                    Log.w(TAG, "danmaku segment " + index + " parse skipped", re);
                }
                fetchDanmakuSegment(aid, cid, index + 1, total, acc, stats, cb);
            }

            @Override
            public void onError(String reason) {
                Log.w(TAG, "danmaku segment " + index + " failed: " + reason);
                fetchDanmakuSegment(aid, cid, index + 1, total, acc, stats, cb);
            }
        });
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
        if (cb == null) {
            return;
        }
        final int pn = Math.max(1, page);
        String url = BASE + "/x/v2/reply?type=1&oid=" + aid + "&sort=2&pn=" + pn + "&ps=20";
        getWithRetry(url, new TypeToken<Models.Envelope<Models.CommentData>>() {
        }.getType(), null, REFERER, new Callback<Models.CommentData>() {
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
        getWithRetry(url, new TypeToken<Models.Envelope<Models.CommentData>>() {
        }.getType(), null, REFERER, new Callback<Models.CommentData>() {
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
     */
    public static void fetchPgcSeasonList(int seasonType, int page,
                                          Callback<Models.PgcSeasonListData> cb) {
        if (cb == null) {
            return;
        }
        int pn = Math.max(1, page);
        String url = BASE + "/pgc/season/index/result?season_type=" + seasonType
                + "&st=1&sort=0&page=" + pn + "&pagesize=20&type=1&area=-1&year=-1&style=-1";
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
}