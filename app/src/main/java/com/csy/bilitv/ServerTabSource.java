package com.csy.bilitv;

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
 *   <li><b>映射</b>：官方 CategoryMeta → 复刻 {@link CategoryMeta}（页面路由/图片宽度，
 *       见 {@link #mapTabs}）。失败/超时/无网络 → 调用方回退 {@link HomeTabs#load}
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
                    List<CategoryMeta> mapped = mapTabs(data);
                    if (mapped.isEmpty()) {
                        if (cb != null) {
                            cb.onError("region/list data 为空");
                        }
                        return;
                    }
                    cacheRegionTabs(context, data);
                    Log.i(TAG, "region/list ok: " + mapped.size() + " tabs");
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
     * 官方 CategoryMeta（服务端顺序，含追加 tab/图片 tab）→ 复刻 CategoryMeta。
     *
     * <p>图片 tab 判定：image/image_selected_v2/image_focus_v2 任一非空 → TYPE_IMAGE
     * （官方图片 tab 焦点搜索跳过 → focusable=false）；宽度按官方 image_size
     * （imageType）映射：1 → img_tab_w_home(78px 档)、其他 → img_tab_w_promo(96px 档)
     * ——官方 smali 未暴露 image_size→宽度换算，取真机实测两档官方宽度（fix-home2）
     * 按规格值升序对应。</p>
     *
     * <p>页面路由（复刻无官方全部落地页，取最近似现有页）：名称优先
     * （番剧/国创/纪录片/电视剧/电影 → PGC 对应 seasonType；影视 → 网格页；
     * 会员/type=15 → 推广位页），其次 PGC 分区 region_tid，最后通用单列 feed
     * （保证冷启动 defaultSelectedIndex 可命中 PAGE_RCMD）。</p>
     */
    public static List<CategoryMeta> mapTabs(List<TvTabModels.RegionTab> serverTabs) {
        List<CategoryMeta> tabs = new ArrayList<CategoryMeta>();
        if (serverTabs == null) {
            return tabs;
        }
        for (int i = 0; i < serverTabs.size(); i++) {
            TvTabModels.RegionTab t = serverTabs.get(i);
            if (t == null) {
                continue;
            }
            String name = t.name == null ? "" : t.name.trim();
            if (name.isEmpty()) {
                continue; // 无名项不渲染（官方 item 亦无文案可绘）
            }
            int[] route = routeTab(t, name);
            String image = t.image == null ? "" : t.image;
            String imageFocused = t.imageFocusV2 == null ? "" : t.imageFocusV2;
            if (imageFocused.isEmpty() && t.imageSelectedV2 != null) {
                imageFocused = t.imageSelectedV2;
            }
            boolean hasImage = !image.isEmpty() || !imageFocused.isEmpty();
            if (hasImage) {
                int widthRes = t.imageSize == 1 ? R.dimen.img_tab_w_home
                        : R.dimen.img_tab_w_promo;
                // 图片 tab 点击 → 选中自身页（targetTab=自身索引；官方图片 tab
                // 点击进入对应页语义）
                tabs.add(CategoryMeta.imageServer(name, image, imageFocused,
                        widthRes, route[0], route[1], i));
            } else {
                tabs.add(CategoryMeta.text(name, route[0], route[1]));
            }
        }
        return tabs;
    }

    /** 页面路由：{page, pgcType}（见 {@link #mapTabs} 注释）。 */
    static int[] routeTab(TvTabModels.RegionTab t, String name) {
        // 1) 名称映射（官方分区语义 → 复刻现有页）
        if ("番剧".equals(name)) {
            return new int[]{HomeTabs.PAGE_PGC, BiliClient.PGC_SEASON_ANIME};
        }
        if ("国创".equals(name)) {
            return new int[]{HomeTabs.PAGE_PGC, BiliClient.PGC_SEASON_CHINESE_ANIME};
        }
        if ("纪录片".equals(name)) {
            return new int[]{HomeTabs.PAGE_PGC, BiliClient.PGC_SEASON_DOCUMENTARY};
        }
        if ("电视剧".equals(name)) {
            return new int[]{HomeTabs.PAGE_PGC, BiliClient.PGC_SEASON_TELEPLAY};
        }
        if ("电影".equals(name)) {
            return new int[]{HomeTabs.PAGE_PGC, BiliClient.PGC_SEASON_MOVIE};
        }
        if ("影视".equals(name)) {
            return new int[]{HomeTabs.PAGE_POPULAR, 0};
        }
        // 2) 会员（type=15 或名称）→ 推广位页（复刻无 VIP 落地页）
        if (t.type == 15 || "会员".equals(name)) {
            return new int[]{HomeTabs.PAGE_PROMO, 0};
        }
        // 3) PGC 分区 tid 兜底（region_type=1）
        if (t.regionType == 1) {
            switch (t.regionTid) {
                case 1:
                    return new int[]{HomeTabs.PAGE_PGC, BiliClient.PGC_SEASON_ANIME};
                case 2:
                    return new int[]{HomeTabs.PAGE_PGC, BiliClient.PGC_SEASON_MOVIE};
                case 3:
                    return new int[]{HomeTabs.PAGE_PGC, BiliClient.PGC_SEASON_DOCUMENTARY};
                case 4:
                    return new int[]{HomeTabs.PAGE_PGC, BiliClient.PGC_SEASON_CHINESE_ANIME};
                case 5:
                    return new int[]{HomeTabs.PAGE_PGC, BiliClient.PGC_SEASON_TELEPLAY};
                default:
                    break;
            }
        }
        // 4) 通用单列 feed 兜底（综艺/音乐/游戏/知识/生活/时尚/电竞/美食…）
        return new int[]{HomeTabs.PAGE_RCMD, 0};
    }
}