package com.csy.bilitv;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.UUID;

/**
 * SharedPreferences 封装：默认清晰度（qn）、搜索风控所需 buvid3 Cookie。
 * 须在任意 Prefs 调用前 init(Context)。
 */
public final class Prefs {

    /** B 站 playurl 的 qn 取值。 */
    public static final int QN_360 = 16;
    public static final int QN_480 = 32;
    public static final int QN_720 = 64;
    /** 大会员清晰度：1080P / 1080P+（高码率）/ 4K。 */
    public static final int QN_1080 = 80;
    public static final int QN_1080P = 112;
    public static final int QN_4K = 120;

    /** 大会员专享的最低 qn：低于此值匿名即可播放。 */
    public static final int QN_VIP_MIN = QN_1080;

    private static final String FILE = "bilitv_prefs";

    private static SharedPreferences sPrefs;

    private Prefs() {
    }

    public static void init(Context context) {
        if (sPrefs == null && context != null) {
            sPrefs = context.getApplicationContext()
                    .getSharedPreferences(FILE, Context.MODE_PRIVATE);
        }
    }

    private static SharedPreferences prefs() {
        if (sPrefs == null) {
            throw new IllegalStateException("Prefs.init(Context) 未调用");
        }
        return sPrefs;
    }

    public static int getQuality() {
        return prefs().getInt("quality", QN_720);
    }

    public static void setQuality(int qn) {
        prefs().edit().putInt("quality", qn).apply();
    }

    public static String qualityLabel(int qn) {
        if (qn == QN_360) {
            return "360P";
        }
        if (qn == QN_480) {
            return "480P";
        }
        if (qn == QN_1080) {
            return "1080P";
        }
        if (qn == QN_1080P) {
            return "1080P+";
        }
        if (qn == QN_4K) {
            return "4K";
        }
        return "720P";
    }

    /** 搜索接口风控要求 buvid3 Cookie：随机 UUID（去横线），持久化复用。 */
    public static String buvid3() {
        SharedPreferences sp = prefs();
        String value = sp.getString("buvid3", null);
        if (value == null || value.isEmpty()) {
            value = UUID.randomUUID().toString().replace("-", "");
            sp.edit().putString("buvid3", value).apply();
        }
        return value;
    }
}