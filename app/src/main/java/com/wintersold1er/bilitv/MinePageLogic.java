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

    /** 服务器 settings 非空则按服务端顺序渲染；空/null → 本地 fallback 码表。 */
    public static List<Integer> resolveSettingCodes(List<Models.PersonalCenterData.SettingItem> server) {
        if (server != null && !server.isEmpty()) {
            List<Integer> out = new ArrayList<>();
            for (Models.PersonalCenterData.SettingItem it : server) {
                if (it == null) {
                    continue;
                }
                int code = codeForLabel(it.label);
                if (code >= 0 && !out.contains(code)) {
                    out.add(code);
                }
            }
            if (!out.isEmpty()) {
                return out;
            }
        }
        return new ArrayList<>(Arrays.asList(
                FALLBACK_CODES_OLD_STYLE[0], FALLBACK_CODES_OLD_STYLE[1], FALLBACK_CODES_OLD_STYLE[2],
                FALLBACK_CODES_OLD_STYLE[3], FALLBACK_CODES_OLD_STYLE[4], FALLBACK_CODES_OLD_STYLE[5],
                FALLBACK_CODES_OLD_STYLE[6], FALLBACK_CODES_OLD_STYLE[7], FALLBACK_CODES_OLD_STYLE[8],
                FALLBACK_CODES_OLD_STYLE[9]));
    }

    /** 本地 fallback 标题（仅用于服务端无 title 时；服务端 title 优先）。 */
    public static String fallbackTitle(int code) {
        switch (code) {
            case 0: return "设置";
            case 8: return "切换模式";
            case 11: return "帮助与反馈";
            case 1: return "版本升级";
            case 4: return "关于";
            case 5: return "网络诊断";
            case 6: return "播放器实验室";
            case 7: return "权限信息";
            case 12: return "播放器检测";
            case 15: return "项目指引";
            case 13: return "隐私设置";
            case 14: return "通知中心";
            case 16: return "电视助手";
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

    // ------------------------------------------------------------ 路由

    /** Phase 1 唯一真实路由：about → AboutActivity；其余为 Phase 2/3 未实现，no-op。 */
    public static boolean isImplementedCode(int code) {
        return code == 4; // about
    }

    public static String routeClassName(int code) {
        return code == 4 ? "com.wintersold1er.bilitv.AboutActivity" : null;
    }

    /** cl_my_asset 点击：仅 assertInfo.jumpUrl 非空时可跳转（Phase 1 无 Coupon 页 → no-op）。 */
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
                for (String key : new String[]{"list", "items", "followItems", "favItems", "data"}) {
                    JsonElement v = obj.get(key);
                    if (v != null && v.isJsonArray()) {
                        return v.getAsJsonArray().size();
                    }
                }
                // 非空对象但无数组：按有数据计 1（仅驱动可见性，desc 不伪造）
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
