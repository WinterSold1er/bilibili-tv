package com.wintersold1er.bilitv;

import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;

import com.google.gson.Gson;

import java.io.IOException;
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
 * fix-live-follow-hist B-1：预约数据客户端（B 站公开番剧/国创更新时间表）。
 *
 * <p>GET {@code https://api.bilibili.com/pgc/web/timeline?types=1,4}（2026-12 实测，
 * 匿名可用）：响应 {@code {code:0, message:"success", result:[...]}} —— 业务数据在
 * {@code result} 键（PgcEnvelope 口径，非 data）。types：1=番剧 4=国创，单请求合并。</p>
 *
 * <p>result[] 为按天分组：{@code {date:"12-5", date_ts, day_of_week, episodes:[...]}}；
 * episodes[] 字段（实测）：{@code episode_id}（预约身份，BookingStore 去重键）、
 * {@code season_id}、{@code title}、{@code cover}/{@code ep_cover}（封面，ep_cover
 * 优先）、{@code pub_index}（第X话）、{@code pub_time}（HH:mm）、{@code pub_ts}
 * （发布秒级时间戳，排序键）、{@code published}。</p>
 *
 * <p>官方横卡（0x7f0c0150）的 tv_state/tv_update_time 语义映射：副标题 =
 * pub_index · date pub_time（即将更新的集数与时间）；状态由 pub_ts 是否今日
 * 推导（今日 → 「今日更新」，否则「即将更新」），见 {@link BookingAdapter}。</p>
 *
 * <p>BiliClient 不在本批写范围 → 独立 OkHttpClient（超时/UA/Referer 与
 * BiliClient 同款，常量复用其公开字段），回调主线程投递、异常兜底不击穿。</p>
 */
public final class BookingClient {

    private static final String TAG = "BiliTV.Booking";

    /** types=1 番剧 + types=4 国创（合并单请求，实测 code=0）。 */
    private static final String TIMELINE_URL =
            BiliClient.BASE + "/pgc/web/timeline?types=1,4";

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .build();
    private static final Gson GSON = new Gson();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private BookingClient() {
    }

    /** 预约条目（timeline episode → 官方 BookingItem 语义映射）。 */
    public static class BookingItem {
        /** episode_id：预约身份（BookingStore 去重/切换键）。 */
        public long epId;
        public long seasonId;
        public String title;
        /** ep_cover 优先，cover 兜底（已 http→https）。 */
        public String cover;
        /** 第X话（pub_index）。 */
        public String pubIndex;
        /** HH:mm（pub_time）。 */
        public String pubTime;
        /** 时间表所属日 MM-dd（timeline date）。 */
        public String date;
        /** 发布秒级时间戳（排序键）。 */
        public long pubTs;
        /** 运行态：用户是否已预约（BookingStore 填充，非接口字段）。 */
        public boolean booked;
    }

    // ---------------------------------------------------------------- Gson 响应模型

    private static class TimelineResp {
        int code;
        String message;
        List<TimelineDay> result;
    }

    private static class TimelineDay {
        String date;
        long date_ts;
        List<TimelineEp> episodes;
    }

    private static class TimelineEp {
        long episode_id;
        long season_id;
        String title;
        String cover;
        String ep_cover;
        String pub_index;
        String pub_time;
        long pub_ts;
    }

    /**
     * 拉取即将更新/待播条目（异步，主线程回调）。合并番剧+国创，按 pubTs 升序。
     */
    public static void fetchUpcoming(final BiliClient.Callback<List<BookingItem>> cb) {
        if (cb == null) {
            return;
        }
        Request request = new Request.Builder()
                .url(TIMELINE_URL)
                .header("User-Agent", BiliClient.UA)
                .header("Referer", BiliClient.REFERER)
                .header("Accept", "application/json, text/plain, */*")
                .get()
                .build();
        HTTP.newCall(request).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                Log.w(TAG, "timeline request failed", e);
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
                    TimelineResp resp = GSON.fromJson(text, TimelineResp.class);
                    if (resp == null) {
                        postError(cb, "响应解析为空");
                        return;
                    }
                    if (resp.code != 0) {
                        postError(cb, "接口返回 code=" + resp.code
                                + (TextUtils.isEmpty(resp.message) ? "" : " " + resp.message));
                        return;
                    }
                    final List<BookingItem> items = parse(resp.result);
                    // 成功路径日志（audit 以 logcat BiliTV.Booking 取证 timeline 是否触发）
                    Log.i(TAG, "timeline ok: days="
                            + (resp.result == null ? 0 : resp.result.size())
                            + " items=" + items.size());
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            cb.onSuccess(items);
                        }
                    });
                } catch (IOException ie) {
                    // 响应体读取失败（连接中断等）：显式报错，不得击穿 OkHttp 线程
                    Log.w(TAG, "timeline body read failed", ie);
                    postError(cb, "响应读取失败："
                            + (ie.getMessage() == null ? ie.getClass().getSimpleName() : ie.getMessage()));
                } catch (RuntimeException re) {
                    Log.w(TAG, "timeline parse crashed", re);
                    postError(cb, "响应解析失败");
                } finally {
                    response.close();
                }
            }
        });
    }

    private static List<BookingItem> parse(List<TimelineDay> days) {
        List<BookingItem> out = new ArrayList<>();
        if (days == null) {
            return out;
        }
        for (TimelineDay day : days) {
            if (day == null || day.episodes == null) {
                continue;
            }
            for (TimelineEp ep : day.episodes) {
                if (ep == null || ep.episode_id <= 0) {
                    continue;
                }
                BookingItem item = new BookingItem();
                item.epId = ep.episode_id;
                item.seasonId = ep.season_id;
                item.title = ep.title == null ? "" : ep.title;
                String cover = !TextUtils.isEmpty(ep.ep_cover) ? ep.ep_cover : ep.cover;
                item.cover = cover == null ? "" : cover.replace("http://", "https://");
                item.pubIndex = ep.pub_index == null ? "" : ep.pub_index;
                item.pubTime = ep.pub_time == null ? "" : ep.pub_time;
                item.date = day.date == null ? "" : day.date;
                item.pubTs = ep.pub_ts;
                out.add(item);
            }
        }
        Collections.sort(out, new Comparator<BookingItem>() {
            @Override
            public int compare(BookingItem a, BookingItem b) {
                return Long.compare(a.pubTs, b.pubTs);
            }
        });
        return out;
    }

    private static void postError(final BiliClient.Callback<List<BookingItem>> cb,
                                 final String reason) {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                cb.onError(reason);
            }
        });
    }
}