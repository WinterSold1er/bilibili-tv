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

    // ------------------------------------------------------------ 弹幕开关记忆 / 底部防挡（官方 5205 / 5206）

    /**
     * 官方 5205「记忆弹幕开关状态」（键名同官方 {@code danmaku_switch_save}，
     * DanmakuSettingView$b.smali:365/401、PlayerKVOService / videodirector/d.smali:3474）。
     * 默认 false：官方无远程配置 {@code ott_danmaku_default_switch_save} 时
     * DanmakuSettingView$b 以 {@code v6==1} 判定失败，缺省值传 false。
     */
    public static boolean getDanmakuSwitchSave() {
        return prefs().getBoolean("danmaku_switch_save", false);
    }

    public static void setDanmakuSwitchSave(boolean save) {
        prefs().edit().putBoolean("danmaku_switch_save", save).apply();
    }

    /**
     * 上次弹幕开关状态（键名同官方 {@code danmaku_switch}，默认 true：
     * videodirector/d.smali:3474 恢复时 {@code getBoolean("danmaku_switch", 1)}）。
     * 仅当 {@link #getDanmakuSwitchSave()} 为 true 时被写入与读取。
     */
    public static boolean getDanmakuSwitchPersisted() {
        return prefs().getBoolean("danmaku_switch", true);
    }

    public static void setDanmakuSwitchPersisted(boolean enabled) {
        prefs().edit().putBoolean("danmaku_switch", enabled).apply();
    }

    /**
     * 进入播放页时的弹幕初始开关（纯逻辑，单测覆盖）：
     * 开记忆 → 恢复上次持久化状态；关记忆 → 恒默认开启（官方恢复路径取
     * {@code danmaku_switch} 缺省 true，且不以历史会话状态为准）。
     */
    public static boolean resolveInitialDanmakuEnabled(boolean remember, boolean persisted) {
        return remember ? persisted : true;
    }

    /**
     * 官方 5206「底部字幕区域防挡」（键名同官方 {@code danmaku_bottom_blank}，
     * DanmakuSettingView$b.smali:571/578、DanmakuProxyService a.smali:1734）。
     * 默认 true：官方读取缺省值 {@code v6=1}。开启时滚动弹幕显示域按官方
     * {@code transformDanmakuDomain}（1.00→0.85）留底部空白，防挡字幕/控制条。
     */
    public static boolean getDanmakuBottomBlank() {
        return prefs().getBoolean("danmaku_bottom_blank", true);
    }

    public static void setDanmakuBottomBlank(boolean on) {
        prefs().edit().putBoolean("danmaku_bottom_blank", on).apply();
    }

    /**
     * 滚动弹幕有效显示域比例（纯逻辑，DanmakuView 与单测同源）：
     * 基础区域 0=1/4 1=半屏 2=全屏；开启 5206 时按官方 transformDanmakuDomain
     * 映射 1.00→0.85（仅全屏受影响，1/4 与半屏本就锚定上半屏、底部已空）。
     * {@code bottomBlank} 关时原样返回基础比例。
     */
    public static float effectiveDanmakuAreaFraction(int displayArea, boolean bottomBlank) {
        float base = displayArea == 0 ? 0.25f : (displayArea == 1 ? 0.5f : 1.0f);
        if (bottomBlank && base > 0.85f) {
            return 0.85f;
        }
        return base;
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

    // ------------------------------------------------------------ 播放器「更多」二级面板（官方 type=9）

    /**
     * 官方 906「进度显示」（menu_v2_default.json type=9 button 组）：进度条行
     * （player_progress_row）与分段计时（player_time_group）显隐，默认开。
     * 直播形态官方无进度行——直播由 applyLiveInfoBlockUi 恒收口，本开关仅
     * VOD/PGC 生效（偏好仍持久化，切回 VOD 即恢复）。
     */
    public static boolean getProgressDisplay() {
        return prefs().getBoolean("progress_display", true);
    }

    public static void setProgressDisplay(boolean show) {
        prefs().edit().putBoolean("progress_display", show).apply();
    }

    /**
     * 官方 911「在线人数显示」（键名同官方 TvPreferenceHelper 的
     * {@code people_num_display}）：顶栏在线人数行（tv_player_online）与直播
     * 信息块人气行（tvLiveHot）显隐，默认开。数据源复用既有拉取路径
     * （scheduleVodOnlineFetch / updateLiveOnline），仅门控显隐不新增请求。
     */
    public static boolean getOnlineDisplay() {
        return prefs().getBoolean("people_num_display", true);
    }

    public static void setOnlineDisplay(boolean show) {
        prefs().edit().putBoolean("people_num_display", show).apply();
    }

    /**
     * 官方 908「镜像播放」：渲染层水平翻转（PlayerView scaleX=-1），默认关。
     * TextureView/SurfaceView 均走 View 变换层翻转，无独立镜像解码路径。
     */
    public static boolean getMirrorPlayback() {
        return prefs().getBoolean("mirror_playback", false);
    }

    public static void setMirrorPlayback(boolean on) {
        prefs().edit().putBoolean("mirror_playback", on).apply();
    }

    /**
     * 官方 907「跳过片头片尾」（type=9 二级面板，官方键
     * {@code SkipTitlesAndEndings} 默认 true）：用户偏好开关，与服务端
     * {@code clip.switch} 标志独立——两者同时开启且 clip 列表非空才生效
     * （见 {@link ClipSkipLogic}）。本应用键名沿用 snake_case 惯例
     * （其余播放器开关均为 snake_case），默认开。
     */
    public static boolean getSkipTitlesAndEndings() {
        return prefs().getBoolean("skip_titles_endings", true);
    }

    public static void setSkipTitlesAndEndings(boolean on) {
        prefs().edit().putBoolean("skip_titles_endings", on).apply();
    }

    /**
     * 高级设置「个性化推荐」开关（官方 TvPreferenceHelper 键
     * {@code " individuation_setting_switch"}——<b>前导空格实证</b>，
     * TvPreferenceHelper$Companion.smali:2832/7200），默认 true。
     * 关闭经 SettingActivity 确认对话框后持久化 false；开启直接持久化。
     */
    public static boolean getIndividuationSettingSwitch() {
        return prefs().getBoolean(" individuation_setting_switch", true);
    }

    public static void setIndividuationSettingSwitch(boolean on) {
        prefs().edit().putBoolean(" individuation_setting_switch", on).apply();
    }

    // ------------------------------------------------------------ 播放实验室（官方 PlayerLabFragment 旧版）

    /**
     * 播放实验室倍速（键名同官方 {@code lab_speed}，默认 -1=自动；
     * 1=开启 / 0=关闭；点击仅写 pref，不发请求）。见 {@link PlayerLabLogic}。
     */
    public static int getLabSpeed() {
        return prefs().getInt(PlayerLabLogic.KEY_LAB_SPEED, PlayerLabLogic.DEFAULT_SPEED);
    }

    public static void setLabSpeed(int value) {
        prefs().edit().putInt(PlayerLabLogic.KEY_LAB_SPEED, value).apply();
    }

    /**
     * 播放实验室 4K（键名同官方 {@code lab_4k}，默认 -1=自动；
     * 1=开启 / 0=关闭；点击仅写 pref，不发请求）。
     */
    public static int getLab4K() {
        return prefs().getInt(PlayerLabLogic.KEY_LAB_4K, PlayerLabLogic.DEFAULT_4K);
    }

    public static void setLab4K(int value) {
        prefs().edit().putInt(PlayerLabLogic.KEY_LAB_4K, value).apply();
    }

    /**
     * 播放实验室交互项（键名同官方 {@code lab_interaction}，默认 0）。
     * 本 app 无 {@code danmakuDynamicOpen} 远程开关 → 不展示远程项，
     * 本键仅保留为本地存储键，reset 时置 0。
     */
    public static int getLabInteraction() {
        return prefs().getInt(PlayerLabLogic.KEY_LAB_INTERACTION,
                PlayerLabLogic.DEFAULT_INTERACTION);
    }

    public static void setLabInteraction(int value) {
        prefs().edit().putInt(PlayerLabLogic.KEY_LAB_INTERACTION, value).apply();
    }

    /** 分区管理：清除全部自定义（恢复默认配置）。 */
    public static void clearRegionCustom() {
        prefs().edit()
                .remove("region_order_json")
                .remove("region_disabled_json")
                .apply();
    }
}
