package com.wintersold1er.bilitv;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;

/**
 * 个人中心 Phase 1 纯逻辑（零 Android 依赖，JVM 可测）：
 * SettingAdapter label→code（官方 smali 核实）、personal_center fallback、
 * vip_bar gating、容器可见性、setting 点击路由、容器接口非空解析。
 * MineActivity 只做视图绑定与异步调度，判定一律走本类。
 */
public final class MinePageLogic {

    private MinePageLogic() {
    }

    /** 官方 SettingAdapter label→code（smali_classes5/.../SettingAdapter.smali 核实）。 */
    public static final Map<String, Integer> LABEL_TO_CODE = buildLabelMap();

    private static Map<String, Integer> buildLabelMap() {
        Map<String, Integer> m = new LinkedHashMap<>();
        m.put("privacy_settings", 13);
        m.put("notification_center", 14);
        m.put("setting", 0);
        m.put("change_mode", 8);
        m.put("help_feedback", 11);
        m.put("upgrade", 1);
        m.put("about", 4);
        m.put("net_diagnosis", 5);
        m.put("player_lab", 6);
        m.put("permission_info", 7);
        m.put("player_check", 12);
        m.put("proj_guide", 15);
        m.put("tv_assistant", 16);
        return Collections.unmodifiableMap(m);
    }

    /** 未知/空 label → -1（不渲染为可点项，不假路由）。 */
    public static int codeForLabel(String label) {
        if (label == null) {
            return -1;
        }
        Integer c = LABEL_TO_CODE.get(label);
        return c == null ? -1 : c;
    }

    /** 官方 fallback：服务器无 settings 时的旧样式列表（MainMyFragment smali 核实）。 */
    public static final int[] FALLBACK_CODES_OLD_STYLE = {0, 8, 11, 1, 4, 5, 6, 7, 12, 15};

    /** personal_new_style_182 默认 false → 旧样式 fallback。 */
    public static boolean isNewStyleDefault() {
        return false;
    }

    /** tv_assistant（code 16）是否展示：恒 false。官方 TvAssistantSupport.isSupported()
     *  为五重 AND（enable_tv_assistant 配置 + ITvAssistantMainInit 路由 + MossBroadcast
     *  bizEnabled + LongConn 非禁止 + 低配桩 c() 恒 false），当前 app 无 tribe/Moss/
     *  longconn/ITvAssistant* 模块且无该配置，必然 false；官方 SettingAdapter 在
     *  setData 阶段即跳过 code 16 不渲染，故本层统一过滤（见 resolveSettingCodes）。 */
    public static boolean shouldShowTvAssistant() {
        return false;
    }

    /** 服务器 settings 非空则按服务端顺序渲染（tv_assistant 不支持时剔除 code 16）；
     *  空/null → 本地 fallback 码表（同样经 tv_assistant 过滤，当前 fallback 不含 16）。 */
    public static List<Integer> resolveSettingCodes(List<Models.PersonalCenterData.SettingItem> server) {
        if (server != null && !server.isEmpty()) {
            List<Integer> out = new ArrayList<>();
            for (Models.PersonalCenterData.SettingItem it : server) {
                if (it == null) {
                    continue;
                }
                int code = codeForLabel(it.label);
                if (code >= 0 && !out.contains(code)
                        && (code != 16 || shouldShowTvAssistant())) {
                    out.add(code);
                }
            }
            if (!out.isEmpty()) {
                return out;
            }
        }
        List<Integer> fallback = new ArrayList<>(Arrays.asList(
                FALLBACK_CODES_OLD_STYLE[0], FALLBACK_CODES_OLD_STYLE[1], FALLBACK_CODES_OLD_STYLE[2],
                FALLBACK_CODES_OLD_STYLE[3], FALLBACK_CODES_OLD_STYLE[4], FALLBACK_CODES_OLD_STYLE[5],
                FALLBACK_CODES_OLD_STYLE[6], FALLBACK_CODES_OLD_STYLE[7], FALLBACK_CODES_OLD_STYLE[8],
                FALLBACK_CODES_OLD_STYLE[9]));
        if (!shouldShowTvAssistant()) {
            fallback.remove(Integer.valueOf(16));
        }
        return fallback;
    }

    /** 本地 fallback 标题（仅用于服务端无 title 时；服务端 title 优先）。 */
    public static String fallbackTitle(int code) {
        switch (code) {
            case 0: return "设置";
            case 8: return "模式切换";
            case 11: return "帮助与反馈";
            case 1: return "版本升级";
            case 4: return "关于我们";
            case 5: return "网络诊断";
            case 6: return "播放实验室";
            case 7: return "协议&隐私保护";
            case 12: return "播放检测";
            case 15: return "扫码投屏";
            case 13: return "隐私设置";
            case 14: return "通知中心";
            case 16: return "TV 助手";
            default: return "";
        }
    }

    /** code → label（fallback 构建用）。 */
    public static String labelForCode(int code) {
        for (Map.Entry<String, Integer> e : LABEL_TO_CODE.entrySet()) {
            if (e.getValue() == code) {
                return e.getKey();
            }
        }
        return "";
    }

    // ------------------------------------------------------------ 登录判定

    /** 统一登录判定：Web Cookie 态（{@code AuthSession.isLogin()}，bilitv_auth
     *  prefs 的 sessdata）或 TV 态（{@code TvAuthStore.isValid()}，bilitv_tv_auth
     *  的 access_key）任一成立即已登录。LoginActivity 登录成功只写
     *  TvAuthStore、不写 AuthSession，故仅认 AuthSession 会把 TV 登录用户
     *  误判未登录（出厂 app 中恒 false）；Mine 数据路径（loadData）亦以
     *  此谓词决定是否拉 myinfo/combine 等，Web Cookie 态以空 access_key
     *  照传（Cookie 鉴权，服务端判定）。 */
    public static boolean isLoggedIn(boolean webLogin, boolean tvValid) {
        return webLogin || tvValid;
    }

    // ------------------------------------------------------------ vip_bar gating

    /** vip_bar 可见：已登录且 combine 有 personalCard（无数据不伪造）。 */
    public static boolean shouldShowVipBar(boolean loggedIn, Models.VipCombineData combine) {
        return loggedIn && combine != null && combine.personalCard != null;
    }

    /** capital_btn（我的资产）：仅 assertInfo 非空时 VISIBLE（官方布局默认 gone）。 */
    public static boolean shouldShowCapitalBtn(Models.VipCombineData combine) {
        return combine != null && combine.personalCard != null
                && combine.personalCard.assetInfo != null;
    }

    /** coupon_button（订购信息）：仅 orderIconText 非空时显示（布局默认 VISIBLE，
     *  无数据时 MineActivity 按本判定隐藏，避免无文案死钮）。 */
    public static boolean shouldShowCouponBtn(Models.VipCombineData combine) {
        return combine != null && combine.personalCard != null
                && combine.personalCard.orderIconText != null
                && !combine.personalCard.orderIconText.isEmpty();
    }

    /** vip_buy_btn 文案（官方 MainMyFragment 经 ax3:522-551）：isTvVip 时
     *  「立即续费」，否则「立即开通」；无 personalCard → ""（不臆造兜底文案，
     *  调用方仅在非空时 setText）。isTvVip 无 TvVipInfo 来源时以 combine
     *  vipInfo.status==1（VIP_STATUS_WITHIN_DATE）近似。 */
    public static String vipBuyText(Models.VipCombineData combine) {
        if (combine == null || combine.personalCard == null) {
            return "";
        }
        return combine.vipInfo != null && combine.vipInfo.status == 1
                ? "立即续费" : "立即开通";
    }

    /** privilege_button 文案（官方 ax3:432-478）：personalCard.vipIconText
     *  非空时用之，否则 ""（保留布局 @string/vip_privilege 默认）。 */
    public static String privilegeText(Models.VipCombineData combine) {
        if (combine != null && combine.personalCard != null
                && combine.personalCard.vipIconText != null
                && !combine.personalCard.vipIconText.isEmpty()) {
            return combine.personalCard.vipIconText;
        }
        return "";
    }

    /** tv_vip_deadline：仅 status==1（VIP_STATUS_WITHIN_DATE）且
     *  overdue_time>0 时格式化（官方 ax3:644-678：overdueTime==0 跳过，
     *  status!=1 走 cond_20 ServerClock 到期判定/默认文案，绝不套日期）；
     *  ×1000 后 TimeUtils.formatYearMonthDay → yyyy-MM-dd（Locale.getDefault()
     *  + 系统默认时区），再套官方 strings status_vip_time_expire="%s到期"；
     *  其余（status!=1/overdue_time<=0/无数据）→ 布局默认
     *  「开通会员立享丰富权益」（fragment_main_my_ex.xml:13 实证）。
     *  绝不输出原始时间戳数字。 */
    public static String vipDeadlineText(Models.VipCombineData combine) {
        if (combine != null && combine.vipInfo != null
                && combine.vipInfo.status == 1 && combine.vipInfo.overdueTime > 0) {
            String date = new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
                    .format(new Date(combine.vipInfo.overdueTime * 1000L));
            return date + "到期";
        }
        return "开通会员立享丰富权益";
    }

    /** coupon_bage：couponInfo.couponNum 非空且不为 "0" 时显示。 */
    public static boolean shouldShowCouponBadge(Models.VipCombineData combine) {
        return combine != null && combine.couponInfo != null
                && combine.couponInfo.couponNum != null
                && !combine.couponInfo.couponNum.isEmpty()
                && !"0".equals(combine.couponInfo.couponNum);
    }

    // ------------------------------------------------------------ 容器可见性

    /** 三大容器/资产卡：解析到非空内容才 VISIBLE，空/null → GONE（官方行为）。 */
    public static boolean containerVisible(int itemCount) {
        return itemCount > 0;
    }

    /** history_rv：有本地历史才显示标题+列表。 */
    public static boolean historyVisible(int historyCount) {
        return historyCount > 0;
    }

    /**
     * 收藏容器（container_favorite_v2）门控数据源：普通收藏夹
     * （{@code /x/v3/fav/folder/created/list-all}，Cookie 鉴权）所有
     * {@code media_count} 之和。null/空列表/空条目按 0 计，负数不计入
     * （防脏数据把总数抬正）。
     */
    public static long totalFavMediaCount(List<Models.FavFolder> folders) {
        if (folders == null) {
            return 0L;
        }
        long sum = 0L;
        for (Models.FavFolder folder : folders) {
            if (folder != null && folder.media_count > 0) {
                sum += folder.media_count;
            }
        }
        return sum;
    }

    /**
     * 收藏容器是否显示：有收藏夹且总收藏数 &gt; 0。仅有空收藏夹
     * （media_count 全为 0/缺失）时隐藏——与 FavActivity 可达性无关，
     * 点击仍进 FavActivity（MODE_FAV）。
     */
    public static boolean hasFavoriteForContainer(List<Models.FavFolder> folders) {
        return folders != null && !folders.isEmpty() && totalFavMediaCount(folders) > 0L;
    }

    /** {@link FavFoldersData} 形式的同口径判定（null data / null list → false）。 */
    public static boolean hasFavoriteForContainer(Models.FavFoldersData data) {
        return data != null && hasFavoriteForContainer(data.list);
    }

    // ------------------------------------------------------------ 路由

    /** 已实现路由：about(4) → AboutActivity；net_diagnosis(5) → NetDiagnosisActivity；
     *  permission_info(7) → ScrollableWebViewActivity；help_feedback(11) → HelpFeedbackActivity；
     *  player_check(12) → WebViewActivity（仅设置行带合法 https uri 时打开，
     *  见 {@link #resolvePlayerCheckUrl}，否则 MineActivity 安全 no-op）；
     *  proj_guide(15) → WebViewActivity；
     *  notification_center(14) → NotificationCenterActivity；
     *  upgrade(1) → 检查升级后 UpgradeActivity（见 {@link UpgradeLogic}）；
     *  setting(0) / privacy_settings(13) → SettingActivity（见
     *  {@link SettingPageLogic#bundlePositionForCode}，bundle_position
     *  字符串 "0"/"1"）；
     *  player_lab(6) → PlayerLabActivity（仅本地项 + 重置 + BACK 脏检查，
     *  见 {@link PlayerLabLogic}；官方 uri 优先路径本 app 暂略）；
     *  其余为 Phase 2/3 未实现，no-op。 */
    public static boolean isImplementedCode(int code) {
        return code == 0 || code == 1 || code == 4 || code == 5 || code == 6 || code == 7
                || code == 11 || code == 12 || code == 13 || code == 14 || code == 15;
    }

    /** code → 目标 Activity 类名（与 {@link #isImplementedCode} 同集）；
     *  code 12 的 WebViewActivity 仅在 uri 合法 https 时实际启动；
     *  code 1 为检查后弹窗，route 仅表示已实现目标页。 */
    public static String routeClassName(int code) {
        switch (code) {
            case 0:
            case 13:
                return "com.wintersold1er.bilitv.SettingActivity";
            case 1:
                return "com.wintersold1er.bilitv.UpgradeActivity";
            case 4:
                return "com.wintersold1er.bilitv.AboutActivity";
            case 5:
                return "com.wintersold1er.bilitv.NetDiagnosisActivity";
            case 6:
                return "com.wintersold1er.bilitv.PlayerLabActivity";
            case 7:
                return "com.wintersold1er.bilitv.ScrollableWebViewActivity";
            case 11:
                return "com.wintersold1er.bilitv.HelpFeedbackActivity";
            case 12:
                return "com.wintersold1er.bilitv.WebViewActivity";
            case 14:
                return "com.wintersold1er.bilitv.NotificationCenterActivity";
            case 15:
                return "com.wintersold1er.bilitv.WebViewActivity";
            default:
                return null;
        }
    }

    /** player_check（code 12）点击是否跳转（官方 SettingAdapter pswitch_4 语义）：
     *  uri 非空优先真；否则仅 AB 配置 {@code player.enable_lab} 为 Boolean.TRUE 时真，
     *  其余（FALSE/null/缺失）为 false → 调用方安全 no-op，不新增检测页面。
     *  注意：本判定只看「有意跳转」，是否真打开 WebView 还须过
     *  {@link #resolvePlayerCheckUrl} 的 https 闸门（非 https uri 不打开）。 */
    public static boolean shouldJumpPlayerCheck(String uri, Boolean enableLab) {
        if (uri != null && !uri.trim().isEmpty()) {
            return true;
        }
        return Boolean.TRUE.equals(enableLab);
    }

    /** player_check（code 12）实际打开的 WebView URL：先过
     *  {@link #shouldJumpPlayerCheck}（uri 优先 / enable_lab），再过
     *  {@link H5Url#isAllowedUrl}（仅 https + host 非空）。合法返回修剪后
     *  uri；无 uri、非 https 或 enable_lab 非 TRUE 时返回 null → 调用方
     *  安全 no-op。enable_lab 本 app 无 AB 配置来源，调用方传
     *  {@code Boolean.FALSE} 常量（官方默认非 TRUE 时点击无动作），
     *  故实际跳转只来自合法 https 的 uri。 */
    public static String resolvePlayerCheckUrl(String uri, Boolean enableLab) {
        if (!shouldJumpPlayerCheck(uri, enableLab) || !H5Url.isAllowedUrl(uri)) {
            return null;
        }
        return uri.trim();
    }

    /** cl_my_asset / capital_btn 点击：仅 assertInfo.jumpUrl 非空时可能跳转；
     *  实际跳转 URL 由 {@link H5Url#capitalUrl} 校验 https 并追加 option/spmid_from
     *  后决定（空/非法 → null → 安全 no-op，/coupon 页未实现）。 */
    public static boolean assetJumpAvailable(Models.VipCombineData combine) {
        return combine != null && combine.personalCard != null
                && combine.personalCard.assetInfo != null
                && combine.personalCard.assetInfo.jumpUrl != null
                && !combine.personalCard.assetInfo.jumpUrl.isEmpty();
    }

    // ------------------------------------------------------------ 容器接口解析

    /** 容器接口统一判定：code==0 且 data 非空数组/非空对象时返回条目数，否则 0。
     *  字段结构未逐一证实 → 只判定「有数据」，不假造标题/封面。 */
    public static int countContainerItems(String rawJson) {
        if (rawJson == null || rawJson.trim().isEmpty()) {
            return 0;
        }
        try {
            JsonObject root = JsonParser.parseString(rawJson).getAsJsonObject();
            JsonElement code = root.get("code");
            if (code != null && code.isJsonPrimitive() && code.getAsInt() != 0) {
                return 0;
            }
            JsonElement data = root.get("data");
            if (data == null || data.isJsonNull()) {
                return 0;
            }
            if (data.isJsonArray()) {
                return data.getAsJsonArray().size();
            }
            if (data.isJsonObject()) {
                JsonObject obj = data.getAsJsonObject();
                boolean sawRecognizedKey = false;
                for (String key : new String[]{"list", "items", "followItems", "favItems", "data", "mDataList"}) {
                    JsonElement v = obj.get(key);
                    if (v == null) {
                        continue; // 键不存在：查下一个识别键
                    }
                    sawRecognizedKey = true;
                    if (v.isJsonNull() || !v.isJsonArray()) {
                        // 识别键不可用（null/非数组）：跳过它继续查后续键，
                        // 如 {"list":null,"mDataList":[...]} 仍取 mDataList；
                        // 全部识别键都不可用时由下方 sawRecognizedKey 判 0，
                        // 不得落入非空对象兜底而误显示空容器。
                        continue;
                    }
                    return v.getAsJsonArray().size();
                }
                if (sawRecognizedKey) {
                    return 0;
                }
                // 非空对象但无任何识别键：按有数据计 1（仅驱动可见性，desc 不伪造）
                return obj.entrySet().isEmpty() ? 0 : 1;
            }
        } catch (JsonSyntaxException | IllegalStateException e) {
            return 0;
        }
        return 0;
    }

    /** 容器 desc：仅当 data 中有非空 title/remindMsg 时返回，否则 null（不伪造）。 */
    public static String extractContainerDesc(String rawJson) {
        if (rawJson == null) {
            return null;
        }
        try {
            JsonObject root = JsonParser.parseString(rawJson).getAsJsonObject();
            JsonElement data = root.get("data");
            if (data != null && data.isJsonObject()) {
                JsonObject obj = data.getAsJsonObject();
                for (String key : new String[]{"remindMsg", "title", "desc", "description"}) {
                    JsonElement v = obj.get(key);
                    if (v != null && v.isJsonPrimitive() && !v.getAsString().trim().isEmpty()) {
                        return v.getAsString();
                    }
                }
            }
        } catch (JsonSyntaxException | IllegalStateException e) {
            // 保持 null：解析失败不伪造描述
        }
        return null;
    }

    /** 从容器 JSON 中取第一个数组（供 MineActivity 仅统计用，字段不证实不解码）。 */
    public static JsonArray firstArray(String rawJson) {
        if (rawJson == null) {
            return null;
        }
        try {
            JsonObject root = JsonParser.parseString(rawJson).getAsJsonObject();
            JsonElement data = root.get("data");
            if (data != null && data.isJsonArray()) {
                return data.getAsJsonArray();
            }
            if (data != null && data.isJsonObject()) {
                for (java.util.Map.Entry<String, JsonElement> e : data.getAsJsonObject().entrySet()) {
                    JsonElement v = e.getValue();
                    if (v != null && v.isJsonArray()) {
                        return v.getAsJsonArray();
                    }
                }
            }
        } catch (JsonSyntaxException | IllegalStateException e) {
            return null;
        }
        return null;
    }
}
