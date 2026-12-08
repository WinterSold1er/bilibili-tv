package com.wintersold1er.bilitv;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * fix-live-follow-hist B-1：「我的预约」本地持久化（SharedPreferences JSON 数组）。
 *
 * <p>作用域：未登录 = anon，已登录 = user。已登录首次读取时自动把 anon 期
 * 预约合并入 user 作用域（按 epId 去重）并清空 anon —— 即任务要求的
 * 「本地持久化并在已登录时同步」（本地作用域同步）。</p>
 *
 * <p>远端说明（审查透明）：B 站无公开「我的预约列表」API——候选端点
 * /pgc/web/reserve/list、/pgc/reservation/list 等 2026-12 实测均 404（HTML），
 * BiliClient 又不在本批写范围，故预约以本地持久化 + {@link BookingClient}
 * 时间表富化呈现；后续拿到可用远端接口时仅需扩展本类（list/add/remove 契约不变）。</p>
 */
public final class BookingStore {

    private static final String FILE = "bilitv_booking";
    private static final String KEY_ANON = "bookings_anon";
    private static final String KEY_USER = "bookings_user";
    /** 本地预约上限（防 prefs 无限膨胀）。 */
    private static final int MAX_ITEMS = 100;

    private static final Gson GSON = new Gson();

    private BookingStore() {
    }

    private static SharedPreferences sp(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    private static String scopeKey() {
        return AuthSession.isLogin() ? KEY_USER : KEY_ANON;
    }

    /**
     * 当前作用域预约列表（新预约在前）。已登录时先执行 anon→user 合并同步。
     */
    public static List<BookingClient.BookingItem> list(Context context) {
        SharedPreferences sp = sp(context);
        List<BookingClient.BookingItem> out = read(sp, scopeKey());
        if (AuthSession.isLogin()) {
            List<BookingClient.BookingItem> anon = read(sp, KEY_ANON);
            if (!anon.isEmpty()) {
                Set<Long> seen = new HashSet<>();
                for (BookingClient.BookingItem it : out) {
                    seen.add(it.epId);
                }
                for (BookingClient.BookingItem it : anon) {
                    if (it != null && it.epId > 0 && seen.add(it.epId)) {
                        out.add(it);
                    }
                }
                write(sp, KEY_USER, out);
                sp.edit().remove(KEY_ANON).apply();
            }
        }
        for (BookingClient.BookingItem it : out) {
            it.booked = true; // 存储项即已预约
        }
        return out;
    }

    /** 已预约 epId 集合（「全部预约」列表标记 booked 用，避免逐卡读 prefs）。 */
    public static Set<Long> bookedIds(Context context) {
        Set<Long> out = new HashSet<>();
        for (BookingClient.BookingItem it : list(context)) {
            out.add(it.epId);
        }
        return out;
    }

    public static boolean contains(Context context, long epId) {
        for (BookingClient.BookingItem it : list(context)) {
            if (it.epId == epId) {
                return true;
            }
        }
        return false;
    }

    /** 新增预约（同 epId 去重；新项置顶；超上限截断旧项）。 */
    public static void add(Context context, BookingClient.BookingItem item) {
        if (item == null || item.epId <= 0) {
            return;
        }
        SharedPreferences sp = sp(context);
        List<BookingClient.BookingItem> out = read(sp, scopeKey());
        for (BookingClient.BookingItem it : out) {
            if (it.epId == item.epId) {
                return; // 已预约
            }
        }
        item.booked = true;
        out.add(0, item);
        if (out.size() > MAX_ITEMS) {
            out = out.subList(0, MAX_ITEMS);
        }
        write(sp, scopeKey(), out);
    }

    /** 取消预约。 */
    public static void remove(Context context, long epId) {
        SharedPreferences sp = sp(context);
        List<BookingClient.BookingItem> out = read(sp, scopeKey());
        boolean removed = false;
        for (int i = out.size() - 1; i >= 0; i--) {
            if (out.get(i).epId == epId) {
                out.remove(i);
                removed = true;
            }
        }
        if (removed) {
            write(sp, scopeKey(), out);
        }
    }

    // ---------------------------------------------------------------- 持久化

    private static List<BookingClient.BookingItem> read(SharedPreferences sp, String key) {
        String json = sp.getString(key, null);
        if (TextUtils.isEmpty(json)) {
            return new ArrayList<>();
        }
        try {
            BookingClient.BookingItem[] arr =
                    GSON.fromJson(json, BookingClient.BookingItem[].class);
            List<BookingClient.BookingItem> out = new ArrayList<>();
            if (arr != null) {
                for (BookingClient.BookingItem it : arr) {
                    if (it != null && it.epId > 0) {
                        out.add(it);
                    }
                }
            }
            return out;
        } catch (JsonSyntaxException e) {
            // 损坏数据不吞故障：清空该键待下次写入（读路径不得崩溃）
            sp.edit().remove(key).apply();
            return new ArrayList<>();
        }
    }

    private static void write(SharedPreferences sp, String key,
                              List<BookingClient.BookingItem> items) {
        sp.edit().putString(key, GSON.toJson(items)).apply();
    }
}