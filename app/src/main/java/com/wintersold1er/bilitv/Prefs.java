package com.wintersold1er.bilitv;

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

    /**
     * 官方底栏清晰度文案 = 分辨率 + 空格 + 等级名（G5-07）。
     * 证据：官方 off_player_ui.xml「480P 标清」；等级名映射官方
     * smali_classes5/com/xiaodianshi/tv/yst/thirdparty/a.smali：
     * 360P→流畅 / 480P→标清 / 720P→高清 / 1080P→蓝光 / 4K→4K（无后缀）。
     * 顶右分辨率角标已随 GM-057 移除；{@link #qualityLabel} 纯分辨率现用于
     * 源封顶提示（qualitySourceCappedHint「该视频最高支持 720P」）与 DASH 轨
     * 日志标签（dashTrackResLabel），并作为 {@link #qualityLabelDesc}（底栏/
     * 清晰度面板「480P 标清」）的分辨率前缀。
     */
    public static String qualityLabelDesc(int qn) {
        String res = qualityLabel(qn);
        if (qn == QN_4K) {
            return res; // 官方 4K 无等级名后缀
        }
        String name;
        if (qn == QN_360) {
            name = "流畅";
        } else if (qn == QN_480) {
            name = "标清";
        } else if (qn == QN_1080 || qn == QN_1080P) {
            name = "蓝光";
        } else {
            name = "高清";
        }
        return res + " " + name;
    }

    // ------------------------------------------------------------ 播放（持久化）

    /**
     * feat-autoplay：自动播放开关（默认开）。开=点视频直进播放器并立即起播；
     * 关=直进播放器但只准备首帧、暂停在续播点/0:00（用户按 OK 起播）。
     * 读取点：PlayerActivity.startPlaybackFlow 落地路径（UGC landInPlayer / PGC 入口闸门）。
     */
    public static boolean getAutoplay() {
        return prefs().getBoolean("autoplay", true);
    }

    public static void setAutoplay(boolean on) {
        prefs().edit().putBoolean("autoplay", on).apply();
    }

    // ------------------------------------------------------------ 投屏（DLNA）

    /**
     * DLNA 投屏接收（「云视听小电视」MediaRenderer）开关，默认开。
     * 开=MainActivity 生命周期内运行 DlnaCastService（SSDP 发现 + 控制面）；
     * 关=停止服务并从局域网消失。读取点：MainActivity onCreate/onDestroy、
     * 「我的」页开关行、DlnaCastService.onStartCommand（被拉起时复查）。
     */
    public static boolean getDlnaCastEnabled() {
        return prefs().getBoolean("dlna_cast_enabled", true);
    }

    public static void setDlnaCastEnabled(boolean on) {
        prefs().edit().putBoolean("dlna_cast_enabled", on).apply();
    }

    // ------------------------------------------------------------ 弹幕设置（持久化）

    /** 不透明度百分比：100/80/60/40（默认 100，醒目）。 */
    public static int getDanmakuOpacity() {
        return prefs().getInt("dm_opacity", 100);
    }

    public static void setDanmakuOpacity(int percent) {
        prefs().edit().putInt("dm_opacity", percent).apply();
    }

    /** 字号档位：0=小 1=中 2=大（默认中）。 */
    public static int getDanmakuFontStep() {
        return prefs().getInt("dm_font_step", 1);
    }

    public static void setDanmakuFontStep(int step) {
        prefs().edit().putInt("dm_font_step", step).apply();
    }

    /** 显示区域：0=1/4 屏 1=半屏 2=全屏（默认半屏，上半屏锚定）。 */
    public static int getDanmakuDisplayArea() {
        return prefs().getInt("dm_area", 1);
    }

    public static void setDanmakuDisplayArea(int area) {
        prefs().edit().putInt("dm_area", area).apply();
    }

    /** 速度档位：0=慢 1=适中 2=快（默认适中）。 */
    public static int getDanmakuSpeedStep() {
        return prefs().getInt("dm_speed_step", 1);
    }

    public static void setDanmakuSpeedStep(int step) {
        prefs().edit().putInt("dm_speed_step", step).apply();
    }

    /**
     * 类型屏蔽位掩码：bit0=滚动 bit1=顶部 bit2=底部 bit3=彩色（默认全开 0xF）。
     * 位为 0 表示屏蔽该类型。
     */
    public static int getDanmakuTypeMask() {
        return prefs().getInt("dm_type_mask", 0xF);
    }

    public static void setDanmakuTypeMask(int mask) {
        prefs().edit().putInt("dm_type_mask", mask & 0xF).apply();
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

    // ---- regionpage-p1：分区管理自定义（顺序/启停；JSON 数组，键为 tab 名） ----

    /** 分区管理：用户自定义顺序（tab 名 JSON 数组；空串=未自定义）。 */
    public static String getRegionOrderJson() {
        return prefs().getString("region_order_json", "");
    }

    public static void setRegionOrderJson(String json) {
        prefs().edit().putString("region_order_json", json == null ? "" : json).apply();
    }

    /** 分区管理：停用 tab 名（JSON 数组；空串=无停用）。 */
    public static String getRegionDisabledJson() {
        return prefs().getString("region_disabled_json", "");
    }

    public static void setRegionDisabledJson(String json) {
        prefs().edit().putString("region_disabled_json", json == null ? "" : json).apply();
    }

    /** 分区管理：清除全部自定义（恢复默认配置）。 */
    public static void clearRegionCustom() {
        prefs().edit()
                .remove("region_order_json")
                .remove("region_disabled_json")
                .apply();
    }
}
