package com.wintersold1er.bilitv;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 播放器顶栏信息行局部数据源（GM-043 配套；不改 BiliClient 接口签名）。
 *
 * <p>官方顶栏 sub_title（off_player_ui.xml dump：全84集 | 9.9分 | 300+人正在看）
 * 的集数/评分来自 {@code /pgc/view/web/season}——实测该端点同时接受
 * season_id 与 ep_id 参数（ep_id=731100 → code=0），返回
 * {@code result.rating.score}（区评，如 9.7）与 {@code result.episodes[]}。
 *
 * <p>本客户端只提取这两个字段（org.json 局部解析），不与 Models.PgcSeasonDetail
 * 耦合；失败/无数据时不回调数值，调用方按官方空态处理（对应段隐藏）。
 * 播放器主流程不受影响：信息行是纯展示增强。
 */
final class PlayerInfoClient {

    private static final String TAG = "PlayerInfoClient";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build();

    /** 主线程回调；score&lt;=0 / episodeCount&lt;=0 表示该字段无数据（调用方显空态）。 */
    interface Callback {
        void onSeasonInfo(double score, int episodeCount);
    }

    private PlayerInfoClient() {
    }

    /**
     * 按 ep_id 拉赛季信息（pgc/view/web/season?ep_id=）。
     * 失败静默：信息行显官方空态（隐藏），不打断播放、不弹错误。
     */
    static void fetchSeasonInfoByEp(final long epId, final Callback cb) {
        String url = BiliClient.BASE + "/pgc/view/web/season?ep_id=" + epId;
        Request.Builder builder = new Request.Builder()
                .url(url)
                .header("User-Agent", BiliClient.UA)
                .header("Referer", BiliClient.REFERER)
                .header("Accept", "application/json, text/plain, */*");
        // 会员内容赛季信息与 playurl 同样依赖登录 Cookie（匿名亦可拿 rating/episodes）
        String authCookie = AuthSession.getCookieHeader();
        if (authCookie != null) {
            builder.header("Cookie", authCookie);
        }
        HTTP.newCall(builder.get().build()).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                Log.w(TAG, "season info failed: ep=" + epId, e);
            }

            @Override
            public void onResponse(Call call, Response response) {
                try {
                    ResponseBody body = response.body();
                    String text = body == null ? "" : body.string();
                    if (!response.isSuccessful()) {
                        Log.w(TAG, "season info http " + response.code() + " ep=" + epId);
                        return;
                    }
                    JSONObject root = new JSONObject(text);
                    if (root.optInt("code", -1) != 0) {
                        Log.w(TAG, "season info code=" + root.optInt("code") + " ep=" + epId);
                        return;
                    }
                    JSONObject result = root.optJSONObject("result");
                    if (result == null) {
                        return;
                    }
                    double score = 0;
                    JSONObject rating = result.optJSONObject("rating");
                    if (rating != null) {
                        score = rating.optDouble("score", 0);
                    }
                    int epCount = 0;
                    JSONArray episodes = result.optJSONArray("episodes");
                    if (episodes != null) {
                        epCount = episodes.length();
                    }
                    postResult(cb, score, epCount);
                } catch (Exception e) {
                    // JSONException（解析失败）等一律静默：信息行显官方空态
                    Log.w(TAG, "season info parse failed: ep=" + epId, e);
                } finally {
                    response.close();
                }
            }
        });
    }

    private static void postResult(final Callback cb,
                                   final double score, final int epCount) {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                cb.onSeasonInfo(score, epCount);
            }
        });
    }
}