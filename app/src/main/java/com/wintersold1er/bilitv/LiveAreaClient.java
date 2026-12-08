package com.wintersold1er.bilitv;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.google.gson.Gson;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * fix-live-follow-hist L-2：直播广场分区组客户端（B 站公开分区列表 API，匿名可用）。
 *
 * <p>GET {@code https://api.live.bilibili.com/xlive/web-interface/v1/index/getWebAreaList?source_id=2}
 * （2026-12 实测）：响应 {@code {code:0, message:"OK", data:{data:[{id, name, list:[子分区]}]}}}
 * —— 业务分区组在 {@code data.data}（嵌套一层），本客户端只取顶层组 {@code {id, name}}。</p>
 *
 * <p>首项「全部推荐」不在接口返回中，由调用方（LiveSquareActivity）前置
 * {@link Group}(id=0)——对应 {@link BiliClient#fetchLiveRooms} parent_area_id=0 全房间口径。</p>
 *
 * <p>降级策略（审查要求：不得吞故障也不得空手而归）：网络/解析失败时返回内置
 * 兜底分区组（id/name 取自同一接口的实测快照），保证左侧 rail 恒可用；
 * {@code fromFallback=true} 供调用方感知。BiliClient 不在本批写范围，故独立
 * OkHttpClient（超时/UA/Referer 与 BiliClient 同款，常量复用其公开字段）。</p>
 */
public final class LiveAreaClient {

    private static final String TAG = "BiliTV.LiveArea";

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .build();
    private static final Gson GSON = new Gson();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private LiveAreaClient() {
    }

    /** 分区组（顶层）：id 即 parent_area_id，直接喂给 BiliClient.fetchLiveRooms。 */
    public static class Group {
        public final long id;
        public final String name;

        public Group(long id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    /** 主线程回调。@param fromFallback true=接口失败已降级为内置兜底组。 */
    public interface GroupsCallback {
        void onResult(List<Group> groups, boolean fromFallback);
    }

    // ---------------------------------------------------------------- Gson 响应模型

    private static class AreaResp {
        int code;
        String message;
        AreaData data;
    }

    private static class AreaData {
        List<AreaGroup> data;
    }

    private static class AreaGroup {
        long id;
        String name;
    }

    /**
     * 拉取分区组（异步，主线程回调）。任何失败都降级为内置兜底组，
     * 不向调用方抛错（兜底本身即错误处理，fromFallback 标记）。
     */
    public static void fetchGroups(final GroupsCallback cb) {
        if (cb == null) {
            return;
        }
        String url = BiliClient.LIVE_BASE
                + "/xlive/web-interface/v1/index/getWebAreaList?source_id=2";
        Request request = new Request.Builder()
                .url(url)
                .header("User-Agent", BiliClient.UA)
                .header("Referer", BiliClient.LIVE_REFERER)
                .header("Accept", "application/json, text/plain, */*")
                .get()
                .build();
        HTTP.newCall(request).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                Log.w(TAG, "area list request failed, use fallback", e);
                deliverFallback(cb);
            }

            @Override
            public void onResponse(Call call, Response response) {
                try {
                    ResponseBody body = response.body();
                    String text = body == null ? "" : body.string();
                    if (!response.isSuccessful()) {
                        Log.w(TAG, "area list HTTP " + response.code() + ", use fallback");
                        deliverFallback(cb);
                        return;
                    }
                    AreaResp resp = GSON.fromJson(text, AreaResp.class);
                    if (resp == null || resp.code != 0 || resp.data == null
                            || resp.data.data == null || resp.data.data.isEmpty()) {
                        Log.w(TAG, "area list bad payload (code="
                                + (resp == null ? "null" : resp.code) + "), use fallback");
                        deliverFallback(cb);
                        return;
                    }
                    final List<Group> groups = new ArrayList<>();
                    for (AreaGroup g : resp.data.data) {
                        if (g != null && g.name != null && !g.name.isEmpty()) {
                            groups.add(new Group(g.id, g.name));
                        }
                    }
                    if (groups.isEmpty()) {
                        deliverFallback(cb);
                        return;
                    }
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            cb.onResult(groups, false);
                        }
                    });
                } catch (IOException ie) {
                    // 响应体读取失败（连接中断等）：降级兜底，不得击穿 OkHttp 线程
                    Log.w(TAG, "area list body read failed, use fallback", ie);
                    deliverFallback(cb);
                } catch (RuntimeException re) {
                    // 解析链路异常不得击穿 OkHttp 线程：降级兜底
                    Log.w(TAG, "area list parse crashed, use fallback", re);
                    deliverFallback(cb);
                } finally {
                    response.close();
                }
            }
        });
    }

    private static void deliverFallback(final GroupsCallback cb) {
        final List<Group> groups = fallbackGroups();
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                cb.onResult(groups, true);
            }
        });
    }

    /**
     * 内置兜底分区组：id/name 为 getWebAreaList 实测快照（2026-12：
     * 2 网游 / 3 手游 / 6 单机游戏 / 9 虚拟主播 / 1 娱乐 / 10 生活 / 11 知识）。
     * 「全部推荐」(id=0) 不在此列——由调用方统一前置。
     */
    private static List<Group> fallbackGroups() {
        List<Group> out = new ArrayList<>();
        out.add(new Group(2, "网游"));
        out.add(new Group(3, "手游"));
        out.add(new Group(6, "单机游戏"));
        out.add(new Group(9, "虚拟主播"));
        out.add(new Group(1, "娱乐"));
        out.add(new Group(10, "生活"));
        out.add(new Group(11, "知识"));
        return out;
    }
}