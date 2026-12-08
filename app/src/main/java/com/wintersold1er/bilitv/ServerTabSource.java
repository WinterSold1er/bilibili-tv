package com.wintersold1er.bilitv;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.google.gson.Gson;

import java.util.ArrayList;
import java.util.List;

/**
 * R-05 服务端驱动 Tab/CategoryMeta + 气泡 TopBar 数据层。
 *
 * <p>职责（tvapi-recon/API.md 勘察 + fix-tabdata 任务规格）：
 * <ol>
 *   <li><b>抓取</b>：{@link BiliClient#fetchTvRegions} / {@link BiliClient#fetchTopBarCombine}
 *       （官方 TV UA，匿名可用）。调用方负责经 {@link HomeFetchGate}（≥2s 串行）调度，
 *       本类不重试（失败回退静态数据，避免放大请求量触发风控）。</li>
 *   <li><b>缓存</b>：原始响应 JSON + 时间戳存 SharedPreferences（{@code tv_server_tabs}），
 *       TTL 10 分钟；命中缓存零网络请求。</li>
 *   <li><b>映射</b>：服务端 region/list 条目 → 按官方 14 项骨架校对
 *       （{@link #reconcileToOfficial}：数量/顺序/命名恒官方当前 14 项，同名图片
 *       tab 以服务端图增强）。失败/超时/无网络 → 调用方回退 {@link HomeTabs#load}
 *       静态 14 tab + 静态气泡（接口不可用时的官方行为一致）。</li>
 * </ol>
 * 风控预算：每冷启动每接口 ≤1 请求（缓存命中 0），HomeFetchGate 保证两接口 ≥2s 间隔。</p>
 */
public final class ServerTabSource {

    private static final String TAG = "BiliTV.ServerTabs";

    /** 缓存 TTL：10 分钟（任务规格）。 */
    public static final long CACHE_TTL_MS = 10 * 60 * 1000L;

    private static final String SP_FILE = "tv_server_tabs";
    private static final String K_TABS_JSON = "tabs_json";
    private static final String K_TABS_AT = "tabs_at";
    private static final String K_TOPBAR_JSON = "topbar_json";
    private static final String K_TOPBAR_AT = "topbar_at";

    private static final Gson GSON = new Gson();

    private ServerTabSource() {
    }

    // ---------------------------------------------------------------- 缓存

    private static SharedPreferences sp(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(SP_FILE, Context.MODE_PRIVATE);
    }

    private static void writeCache(Context context, String keyJson, String keyAt, Object value) {
        try {
            sp(context).edit()
                    .putString(keyJson, GSON.toJson(value))
                    .putLong(keyAt, System.currentTimeMillis())
                    .apply();
        } catch (RuntimeException e) {
            Log.w(TAG, "cache write failed", e);
        }
    }

    /**
     * 读取新鲜的 region/list 缓存（10min TTL 内）；无缓存/过期/损坏 → null
     * （调用方回退静态 tab 并可发起抓取）。
     */
    public static List<TvTabModels.RegionTab> cachedRegionTabs(Context context) {
        try {
            SharedPreferences prefs = sp(context);
            long at = prefs.getLong(K_TABS_AT, 0L);
            if (at <= 0 || System.currentTimeMillis() - at > CACHE_TTL_MS) {
                return null;
            }
            String json = prefs.getString(K_TABS_JSON, null);
            if (json == null || json.isEmpty()) {
                return null;
            }
            java.lang.reflect.Type type = new com.google.gson.reflect.TypeToken
                    <List<TvTabModels.RegionTab>>() {
            }.getType();
            return GSON.fromJson(json, type);
        } catch (RuntimeException e) {
            Log.w(TAG, "region cache read failed", e);
            return null;
        }
    }

    public static void cacheRegionTabs(Context context, List<TvTabModels.RegionTab> tabs) {
        writeCache(context, K_TABS_JSON, K_TABS_AT, tabs);
    }

    /** 读取新鲜的 topbar/combine 缓存；无/过期/损坏 → null（回退静态气泡）。 */
    public static TvTabModels.TopBarData cachedTopBar(Context context) {
        try {
            SharedPreferences prefs = sp(context);
            long at = prefs.getLong(K_TOPBAR_AT, 0L);
            if (at <= 0 || System.currentTimeMillis() - at > CACHE_TTL_MS) {
                return null;
            }
            String json = prefs.getString(K_TOPBAR_JSON, null);
            if (json == null || json.isEmpty()) {
                return null;
            }
            return GSON.fromJson(json, TvTabModels.TopBarData.class);
        } catch (RuntimeException e) {
            Log.w(TAG, "topbar cache read failed", e);
            return null;
        }
    }

    public static void cacheTopBar(Context context, TvTabModels.TopBarData data) {
        writeCache(context, K_TOPBAR_JSON, K_TOPBAR_AT, data);
    }

    // ---------------------------------------------------------------- 抓取

    /**
     * 抓取 tab 配置并映射为复刻 CategoryMeta 列表；成功即写缓存。
     * 必须在 {@link HomeFetchGate#run} 内调用（≥2s 串行风控）。失败 → onError
     * （调用方保持当前/静态 tab，不回退缓存以外的数据）。
     */
    public static void fetchTabs(final Context context,
                                 final BiliClient.Callback<List<CategoryMeta>> cb) {
        BiliClient.fetchTvRegions(new BiliClient.Callback<List<TvTabModels.RegionTab>>() {
            @Override
            public void onSuccess(List<TvTabModels.RegionTab> data) {
                try {
                    // integration12 最终行为：服务端条目按官方 14 项骨架校对
                    // （reconcileToOfficial，恒官方顺序）；校对结果为空 → 视为不可用，回退本地。
                    List<CategoryMeta> mapped = reconcileToOfficial(context, data);
                    if (mapped.isEmpty()) {
                        if (cb != null) {
                            cb.onError("region/list 校对结果为空");
                        }
                        return;
                    }
                    cacheRegionTabs(context, data);
                    Log.i(TAG, "region/list ok: " + mapped.size()
                            + " tabs (reconciled to official skeleton)");
                    if (cb != null) {
                        cb.onSuccess(mapped);
                    }
                } catch (RuntimeException e) {
                    Log.w(TAG, "region/list map failed", e);
                    if (cb != null) {
                        cb.onError("tab 映射失败：" + e.getMessage());
                    }
                }
            }

            @Override
            public void onError(String reason) {
                Log.w(TAG, "region/list failed: " + reason);
                if (cb != null) {
                    cb.onError(reason);
                }
            }
        });
    }

    /** 抓取 TopBar/气泡并写缓存；失败 → onError（调用方保持静态气泡）。 */
    public static void fetchTopBar(final Context context,
                                   final BiliClient.Callback<TvTabModels.TopBarData> cb) {
        BiliClient.fetchTopBarCombine(new BiliClient.Callback<TvTabModels.TopBarData>() {
            @Override
            public void onSuccess(TvTabModels.TopBarData data) {
                if (data == null) {
                    if (cb != null) {
                        cb.onError("topbar/combine data 为空");
                    }
                    return;
                }
                cacheTopBar(context, data);
                int items = data.items == null ? 0 : data.items.size();
                Log.i(TAG, "topbar/combine ok: " + items + " items");
                if (cb != null) {
                    cb.onSuccess(data);
                }
            }

            @Override
            public void onError(String reason) {
                Log.w(TAG, "topbar/combine failed: " + reason);
                if (cb != null) {
                    cb.onError(reason);
                }
            }
        });
    }

    // ---------------------------------------------------------------- 映射

    /**
     * 服务端 region/list 条目 → 官方 tab 行校对（integration12 最终行为）。
     *
     * <p>实测（2026-12-08）：/x/tv/region/list 返回 17 项频道类条目（会员/番剧/
     * 纪录片/电视剧/…/美食，会员重复两项），与官方 tab 行当前 14 项（首页图/在追/
     * 蓝色星球3图推广/精选/推荐/影视/动画/TV专享/蓝色星球3/频道/番剧/国创/电影/
     * 纪录片）不一致：缺 7 项、多 12 项频道、会员重复。直接渲染服务端列表 →
     * 17 项错位，且首页/精选页不可达（fix-gaps1 COMPARISON.md 实证）。</p>
     *
     * <p>校对语义：官方本地 14 项骨架（{@link HomeTabs#load}）恒为准——数量/顺序/
     * 命名/路由不变；服务端条目仅做「同名增强」：图片 tab 命中且服务端有
     * image/image_focus_v2 → 用服务端图（焦点图取 image_focus_v2，缺省回退
     * image_selected_v2；路由/宽度保持本地官方语义，宽度按 image_size 映射：
     * 1 → img_tab_w_home、其他 → img_tab_w_promo）；文字 tab 保持文字形态
     * （官方文字 tab 无图）。同名重复条目（会员×2）取首条。结果恒官方 14 项序。</p>
     *
     * <p>服务端空/不可用 → 返回官方骨架（调用方据此渲染，等价纯本地兜底）。</p>
     */
    public static List<CategoryMeta> reconcileToOfficial(Context context,
                                                         List<TvTabModels.RegionTab> serverTabs) {
        List<CategoryMeta> official = HomeTabs.load(context);
        if (official.isEmpty() || serverTabs == null || serverTabs.isEmpty()) {
            return official;
        }
        java.util.Map<String, TvTabModels.RegionTab> byName =
                new java.util.HashMap<String, TvTabModels.RegionTab>();
        for (TvTabModels.RegionTab t : serverTabs) {
            if (t != null && t.name != null && !t.name.trim().isEmpty()) {
                byName.put(t.name.trim(), t);
            }
        }
        List<CategoryMeta> out = new ArrayList<CategoryMeta>(official.size());
        for (CategoryMeta tab : official) {
            TvTabModels.RegionTab match = byName.remove(tab.name);
            if (match == null || !tab.isImage()) {
                out.add(tab); // 无同名条目，或文字 tab（官方文字形态）→ 保持本地
                continue;
            }
            String image = match.image == null ? "" : match.image.trim();
            String imageFocused = match.imageFocusV2 == null ? "" : match.imageFocusV2.trim();
            if (imageFocused.isEmpty() && match.imageSelectedV2 != null) {
                imageFocused = match.imageSelectedV2.trim();
            }
            if (image.isEmpty() && imageFocused.isEmpty()) {
                out.add(tab); // 服务端条目无图 → 保持本地默认图（imageRes）
                continue;
            }
            int widthRes = match.imageSize == 1 ? R.dimen.img_tab_w_home
                    : R.dimen.img_tab_w_promo;
            out.add(CategoryMeta.imageServer(tab.name, image, imageFocused,
                    widthRes, tab.page, tab.pgcType, tab.targetTab));
        }
        return out;
    }
}
