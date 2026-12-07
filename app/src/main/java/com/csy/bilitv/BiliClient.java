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
        return new Request.Builder()
                .url(url)
                .header("User-Agent", UA)
                .header("Referer", REFERER)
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
        Request.Builder builder = base(url);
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
}