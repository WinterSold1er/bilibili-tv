package com.wintersold1er.bilitv;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;

import java.util.ArrayList;
import java.util.List;

/**
 * fix-live-follow-hist H-1：本地观看历史存储（官方 off_histfav.xml 未登录态
 * 本地历史卡数据源——未登录时历史页 = 登录覆盖层 + 本地历史卡并存）。
 *
 * <p>存储：SharedPreferences JSON 数组（独立文件 bilitv_local_history，
 * 不依赖 Prefs.init 时序），上限 {@value #MAX_ENTRIES} 条，同 bvid+cid
 * 去重（多 P 视频各 P 独立成卡，与官方历史口径一致），新记录置顶。</p>
 *
 * <p>播放集成（后续播放器接入点）：{@link #record} 静态方法供 PlayerActivity
 * 在播放退出/进度变化时调用——本批写范围禁改 PlayerActivity，故仅提供契约：
 * <pre>
 *   LocalHistoryStore.Entry e = new LocalHistoryStore.Entry();
 *   e.bvid = ...; e.title = ...; e.cid = ...; e.aid = ...;
 *   e.page = ...; e.business = "archive"/"pgc"; e.progress = 秒; e.duration = 秒;
 *   LocalHistoryStore.record(context, e);
 * </pre>
 * {@link HistFavBase} 未登录态经 {@link #list} 读取并转 {@link Models.HistoryItem}
 * 直接喂 {@link HistCardAdapter}（封面/标题/看到第X集/相对时间/续播进度条全兼容）。</p>
 */
public final class LocalHistoryStore {

    private static final String FILE = "bilitv_local_history";
    private static final String KEY_ITEMS = "local_history";
    /** 本地上限：50 条（TV 历史横滑列表量级，防 prefs 膨胀）。 */
    private static final int MAX_ENTRIES = 50;

    private static final Gson GSON = new Gson();

    private LocalHistoryStore() {
    }

    /** 本地观看记录（Gson 可序列化；字段与 Models.HistoryItem 对齐）。 */
    public static class Entry {
        public String bvid;
        public String title;
        public String cover;
        public long cid;
        public long aid;
        public int page;
        /** archive/pgc/live/…（决定子 tab 过滤与「看到第X集」副标题）。 */
        public String business;
        /** 最近观看（秒级时间戳）。 */
        public long viewAt;
        /** 已观看秒数（续播点）。 */
        public long progress;
        /** 视频总时长（秒）。 */
        public long duration;
        public String authorName;
    }

    private static SharedPreferences sp(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /**
     * 记录一次观看（播放器接入点）。bvid 为空视为无效记录（无播放引用）。
     * 同 bvid+cid 覆盖更新时间并置顶；超上限截断最旧。
     */
    public static void record(Context context, Entry entry) {
        if (context == null || entry == null || TextUtils.isEmpty(entry.bvid)) {
            return;
        }
        SharedPreferences sp = sp(context);
        List<Entry> out = read(sp);
        String key = dedupKey(entry);
        for (int i = out.size() - 1; i >= 0; i--) {
            if (key.equals(dedupKey(out.get(i)))) {
                out.remove(i);
            }
        }
        if (entry.viewAt <= 0) {
            entry.viewAt = System.currentTimeMillis() / 1000L;
        }
        if (TextUtils.isEmpty(entry.business)) {
            entry.business = "archive";
        }
        out.add(0, entry);
        if (out.size() > MAX_ENTRIES) {
            out = out.subList(0, MAX_ENTRIES);
        }
        write(sp, out);
    }

    /** 便捷重载：播放器只需基础播放引用 + 进度。cover/authorName 可传 null。 */
    public static void record(Context context, String bvid, String title, String cover,
                              long cid, long aid, int page, String business,
                              long progressSec, long durationSec, String authorName) {
        Entry e = new Entry();
        e.bvid = bvid;
        e.title = title;
        e.cover = cover;
        e.cid = cid;
        e.aid = aid;
        e.page = page;
        e.business = business;
        e.progress = progressSec;
        e.duration = durationSec;
        e.authorName = authorName;
        record(context, e);
    }

    /**
     * 断点续播查询（fix-resume-playback）：取指定 bvid 的最新一条观看记录，
     * 供 PlayerActivity 进入播放页时确定续播点（extra 缺失时的本地回退源）。
     *
     * <p>匹配口径（列表新→旧，与 {@link #list} 同序）：
     * <ul>
     * <li>cid &gt; 0：优先取 bvid+cid 精确匹配的最新一条（多 P 视频各 P 独立
     *     成条，续播点须按 P 精确）；无精确匹配时回退同 bvid 最新一条（任意
     *     cid）——同一视频的近似续播点优于不续播；</li>
     * <li>cid &lt;= 0：取同 bvid 最新一条。</li>
     * </ul>
     * 无匹配返回 null。复用 {@link #record} 同一 SharedPreferences 存储与
     * {@link #read} 读路径，不另起存储、不改条目格式。</p>
     */
    @Nullable
    public static Entry find(Context context, String bvid, long cid) {
        if (context == null || TextUtils.isEmpty(bvid)) {
            return null;
        }
        Entry latestSameBvid = null;
        for (Entry e : read(sp(context))) {
            if (e == null || !bvid.equals(e.bvid)) {
                continue;
            }
            if (latestSameBvid == null) {
                latestSameBvid = e; // 新→旧序：首个同 bvid 命中即最新
            }
            if (cid > 0 && e.cid == cid) {
                return e; // bvid+cid 精确匹配（新→旧扫描，命中即最新）
            }
        }
        return latestSameBvid;
    }

    /**
     * 本地历史 → {@link Models.HistoryItem} 列表（新→旧），供 HistFavBase
     * 未登录态直接渲染（子 tab 过滤复用 matchSub 的 business 启发式）。
     */
    public static List<Models.HistoryItem> list(Context context) {
        List<Models.HistoryItem> out = new ArrayList<>();
        if (context == null) {
            return out;
        }
        for (Entry e : read(sp(context))) {
            if (e == null || TextUtils.isEmpty(e.bvid)) {
                continue;
            }
            Models.HistoryItem item = new Models.HistoryItem();
            item.title = e.title;
            item.cover = e.cover;
            item.duration = e.duration;
            item.progress = e.progress;
            item.view_at = e.viewAt;
            item.author_name = e.authorName;
            item.is_fav = 0;
            item.is_finish = 0;
            Models.HistoryRef ref = new Models.HistoryRef();
            ref.bvid = e.bvid;
            ref.cid = e.cid;
            ref.oid = e.aid;
            ref.page = e.page;
            ref.business = TextUtils.isEmpty(e.business) ? "archive" : e.business;
            item.history = ref;
            out.add(item);
        }
        return out;
    }

    /** 清空本地历史（登出/调试用）。 */
    public static void clear(Context context) {
        if (context == null) {
            return;
        }
        sp(context).edit().remove(KEY_ITEMS).apply();
    }

    // ---------------------------------------------------------------- 持久化

    private static String dedupKey(Entry e) {
        return e.bvid + "#" + e.cid;
    }

    private static List<Entry> read(SharedPreferences sp) {
        String json = sp.getString(KEY_ITEMS, null);
        if (TextUtils.isEmpty(json)) {
            return new ArrayList<>();
        }
        try {
            Entry[] arr = GSON.fromJson(json, Entry[].class);
            List<Entry> out = new ArrayList<>();
            if (arr != null) {
                for (Entry e : arr) {
                    if (e != null && !TextUtils.isEmpty(e.bvid)) {
                        out.add(e);
                    }
                }
            }
            return out;
        } catch (JsonSyntaxException e) {
            // 损坏数据不吞故障：清空该键待下次写入（读路径不得崩溃）
            sp.edit().remove(KEY_ITEMS).apply();
            return new ArrayList<>();
        }
    }

    private static void write(SharedPreferences sp, List<Entry> items) {
        sp.edit().putString(KEY_ITEMS, GSON.toJson(items)).apply();
    }
}