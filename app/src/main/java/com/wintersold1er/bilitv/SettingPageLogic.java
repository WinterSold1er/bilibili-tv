package com.wintersold1er.bilitv;

import java.util.ArrayList;
import java.util.List;

/**
 * 设置页（官方 SettingActivity）纯逻辑（零 Android 依赖，JVM 可测）：
 * 左栏 tab 列表/顺序与初始位置解析、播放设置行 gating/取值、
 * 隐私设置过滤/点击决策/提交体、高级设置关闭确认与持久化语义。
 * SettingActivity 只做视图绑定与异步调度，判定一律走本类。
 *
 * <p>官方证据（ibili-spec decoded smali 自行核对）：</p>
 * <ul>
 *   <li>SettingActivity.continueCreate：{@code bundle_position} 先
 *       {@code getIntExtra(-1)}，缺失再 {@code getStringExtra().toIntOrNull()}，
 *       缺失/越界/异常 → 0；{@code tab_type} 按 TabType.name() 匹配，命中时
 *       优先于 bundle_position（{@code nullOr(p1, v1)}）。TabType 枚举仅
 *       REGION_MANAGEMENT / OTHER（setting/TabType.smali），故只有
 *       REGION_MANAGEMENT 有映射（→ 分区管理 tab）。</li>
 *   <li>左栏 tab（非青少年）：0 播放设置 / 1 隐私设置 / 2 高级设置 /
 *       3 分区管理；青少年「家长设置」与 AB debug.enable_player_info
 *       「播放调试」本 app 无对应状态 → 不展示。</li>
 *   <li>隐私：PrivacySettingsResponse.settings 经
 *       {@code @JSONField("list")} 映射；radio==null 或 labels 空 → 过滤；
 *       点击与当前 selected 相同 → return，否则立即提交
 *       {@code {"settings":[{"name":..,"radio_selected":..}]}}（PrivacySubmitData.selected
 *       的 {@code @JSONField("radio_selected")}）。</li>
 *   <li>高级：TvPreferenceHelper 键为 {@code " individuation_setting_switch"}
 *       （<b>前导空格</b>，TvPreferenceHelper$Companion.smali:2832/7200 实证），
 *       默认 true；关闭弹确认对话框「关闭个性化内容推荐」/「保持现状」/「关闭」。</li>
 *   <li>播放设置：在线人数显示键 {@code people_num_display}（app
 *       {@link Prefs#getOnlineDisplay()}，PlayerActivity 已消费）；清晰度复用
 *       app 既有 {@link Prefs#getQuality()}（PlayerActivity 起播消费）；跳过
 *       片头片尾键 {@code skip_titles_endings}（app
 *       {@link Prefs#getSkipTitlesAndEndings()} 默认 true，PlayerActivity
 *       checkClipSkip 与播放器「更多」907 同源消费）。官方布局
 *       （decoded res/layout/APKTOOL_RENAMED_0x7f0c0054.xml，BaseSettingFragment
 *       rv_11/rv_12/rv_people_num_display 绑定）：清晰度 → 延迟开机自动播放
 *       → <b>跳过片头片尾</b> → 音量均衡/画面比例/播放解码/编码格式 →
 *       在线人数显示；可见行按该官方子序排列（quality、skip、online）。
 *       画面比例/编码格式/开机自动播放无 app 消费点
 *       （播放器栈未接线）→ 本层仅保留 gating 语义，不展示行（不假）。</li>
 * </ul>
 */
public final class SettingPageLogic {

    private SettingPageLogic() {
    }

    // ------------------------------------------------------------ 左栏 tab

    public static final int TAB_PLAYER = 0;
    public static final int TAB_PRIVACY = 1;
    public static final int TAB_ADVANCED = 2;
    public static final int TAB_CATEGORY = 3;
    public static final int TAB_COUNT = 4;

    /** 左栏标题（官方顺序；UI 侧用 strings 资源，逻辑层常量供测试/判定）。 */
    public static final String[] TAB_TITLES = {"播放设置", "隐私设置", "高级设置", "分区管理"};

    /** tab_type 枚举名（官方 TabType.name()）→ tab；未命中返回 -1（不覆盖 bundle_position）。 */
    public static int tabForTabType(String tabType) {
        if ("REGION_MANAGEMENT".equals(tabType)) {
            return TAB_CATEGORY;
        }
        return -1; // OTHER / null / 未知：官方 areEqual 仅命中时覆盖，否则保留 bundle_position
    }

    public static boolean isValidTab(int position) {
        return position >= 0 && position < TAB_COUNT;
    }

    public static String tabTitle(int position) {
        return isValidTab(position) ? TAB_TITLES[position] : "";
    }

    /**
     * 初始位置解析（官方 continueCreate 口径）：tab_type 命中优先；
     * 否则 intExtra != -1 用之，缺失再解析 stringExtra；缺失/非法/越界 → 0。
     */
    public static int resolveInitialPosition(int intExtra, String stringExtra, String tabType) {
        int byTabType = tabForTabType(tabType);
        if (byTabType >= 0) {
            return byTabType;
        }
        int parsed;
        if (intExtra != -1) {
            parsed = intExtra;
        } else if (stringExtra != null) {
            try {
                // 官方 toIntOrNull 不 trim：" 1"/"1 " 解析失败 → 0。
                parsed = Integer.parseInt(stringExtra);
            } catch (NumberFormatException e) {
                parsed = -1;
            }
        } else {
            parsed = -1;
        }
        return isValidTab(parsed) ? parsed : 0;
    }

    /** 仅 int extra 的便捷重载（无 tab_type）。 */
    public static int resolveInitialPosition(int intExtra) {
        return resolveInitialPosition(intExtra, null, null);
    }

    /** 仅 string extra 的便捷重载（无 tab_type）。 */
    public static int resolveInitialPosition(String stringExtra) {
        return resolveInitialPosition(-1, stringExtra, null);
    }

    /** Mine code → bundle_position 字符串（官方 SettingAdapter 以字符串下发）：
     *  code 0（setting）→ "0" 播放设置；code 13（privacy_settings）→ "1" 隐私设置；
     *  其余 → null（不打开 SettingActivity）。 */
    public static String bundlePositionForCode(int code) {
        if (code == 0) {
            return "0";
        }
        if (code == 13) {
            return "1";
        }
        return null;
    }

    /** 分区管理 tab：临时复用现有 RegionManageActivity（不复制第二套实现）。 */
    public static boolean isCategoryTab(int position) {
        return position == TAB_CATEGORY;
    }

    public static boolean shouldLaunchRegionManage(int position) {
        return position == TAB_CATEGORY;
    }

    // ------------------------------------------------------------ 播放设置行

    public static final String ROW_ONLINE_DISPLAY = "online_display";
    public static final String ROW_QUALITY = "quality";
    /** 跳过片头片尾行 id，与 Prefs 键 {@code skip_titles_endings} 对齐。 */
    public static final String ROW_SKIP_TITLES_ENDINGS = "skip_titles_endings";
    /** Prefs 键（与播放器「更多」907 / PlayerActivity 消费同源，勿另建键）。 */
    public static final String SKIP_TITLES_ENDINGS_KEY = "skip_titles_endings";
    /** 官方 SkipTitlesAndEndings 默认 true（Prefs.getSkipTitlesAndEndings 缺省）。 */
    public static final boolean SKIP_TITLES_ENDINGS_DEFAULT = true;
    /** 仅展示（有 app 消费点）的行 id，顺序即 UI 顺序：官方布局子序
     *  清晰度（rv_11）→ 跳过片头片尾（rv_12）→ 在线人数显示
     *  （rv_people_num_display，位于画面比例/解码/编码之后）。 */
    public static final String[] VISIBLE_PLAY_ROWS =
            {ROW_QUALITY, ROW_SKIP_TITLES_ENDINGS, ROW_ONLINE_DISPLAY};

    /** 开机自动播放行 gating：官方 TvUtils.getEnablePlaySwitch /
     *  feed_cfg_auto_play_switch 默认 false → 默认隐藏。 */
    public static boolean shouldShowAutoplayRow(boolean enablePlaySwitch) {
        return enablePlaySwitch;
    }

    /** 行是否展示：在线人数/清晰度/跳过片头片尾恒展示（均有 Prefs 消费点）；
     *  autoplay 仅 gating 开启时；ratio/codec 等无消费点行恒不展示。 */
    public static boolean shouldShowPlayRow(String rowId, boolean autoplayEnabled) {
        if (ROW_ONLINE_DISPLAY.equals(rowId) || ROW_QUALITY.equals(rowId)
                || ROW_SKIP_TITLES_ENDINGS.equals(rowId)) {
            return true;
        }
        return "autoplay".equals(rowId) && autoplayEnabled;
    }

    /** 跳过片头片尾开关下标：0=开启（默认 true）/1=关闭。 */
    public static int skipTitlesEndingsIndex(boolean on) {
        return on ? 0 : 1;
    }

    /** 0→true、1→false；非法值回落默认开启（与 Prefs 默认 true 一致）。 */
    public static boolean skipTitlesEndingsFromIndex(int index) {
        return index != 1;
    }

    /** 点击切换：翻转当前开关态（chip 点击写同一 Prefs 键后重建行）。 */
    public static boolean skipTitlesEndingsToggled(boolean current) {
        return !current;
    }

    /** 在线人数显示：0=开启（默认 true）/1=关闭。 */
    public static int onlineDisplayIndex(boolean on) {
        return on ? 0 : 1;
    }

    /** 0→true、1→false；非法值回落默认开启（与 Prefs 默认 true 一致）。 */
    public static boolean onlineDisplayFromIndex(int index) {
        return index != 1;
    }

    /** 清晰度档位（复用 Prefs.QN_* 取值与 PlayerActivity 消费路径）。 */
    public static final int[] QUALITY_OPTIONS = {16, 32, 64, 80, 112, 120};
    /** 与 Prefs.qualityLabelDesc 同文案：分辨率 + 等级名（4K 无后缀）。 */
    public static final String[] QUALITY_LABELS =
            {"360P 流畅", "480P 标清", "720P 高清", "1080P 蓝光", "1080P+ 蓝光", "4K"};

    /** qn → 档位下标；未知 qn 回落默认 720P（下标 2）。 */
    public static int qualityIndexForQn(int qn) {
        for (int i = 0; i < QUALITY_OPTIONS.length; i++) {
            if (QUALITY_OPTIONS[i] == qn) {
                return i;
            }
        }
        return 2;
    }

    /** 档位下标 → qn；越界回落默认 720P。 */
    public static int qnForQualityIndex(int index) {
        return (index >= 0 && index < QUALITY_OPTIONS.length) ? QUALITY_OPTIONS[index] : 64;
    }

    public static String qualityLabelForIndex(int index) {
        return (index >= 0 && index < QUALITY_LABELS.length) ? QUALITY_LABELS[index] : QUALITY_LABELS[2];
    }

    // ------------------------------------------------------------ 隐私设置

    /** 隐私项是否可见：非空、radio 非空、labels 非空（官方过滤口径）。 */
    public static boolean isPrivacyItemVisible(Models.PrivacySettingsItem item) {
        return item != null && item.radio != null
                && item.radio.labels != null && !item.radio.labels.isEmpty();
    }

    /** 过滤后列表（保持服务端顺序；null 输入 → 空列表，不伪造数据）。 */
    public static List<Models.PrivacySettingsItem> filterPrivacyItems(
            List<Models.PrivacySettingsItem> items) {
        List<Models.PrivacySettingsItem> out = new ArrayList<>();
        if (items == null) {
            return out;
        }
        for (Models.PrivacySettingsItem item : items) {
            if (isPrivacyItemVisible(item)) {
                out.add(item);
            }
        }
        return out;
    }

    /** 当前选中选项文案；selected 越界/无 radio → ""。 */
    public static String selectedLabel(Models.PrivacySettingsItem item) {
        if (!isPrivacyItemVisible(item)) {
            return "";
        }
        int selected = item.radio.selected;
        return (selected >= 0 && selected < item.radio.labels.size())
                ? item.radio.labels.get(selected) : "";
    }

    /** 隐私点击决策：IGNORE（无有效项/目标越界）/ NOOP（与当前 selected 相同，
     *  官方 return）/ SUBMIT（立即提交，非批量保存）。 */
    public enum PrivacyClick {IGNORE, NOOP, SUBMIT}

    public static PrivacyClick privacyClickDecision(Models.PrivacySettingsItem item, int targetIndex) {
        if (!isPrivacyItemVisible(item)) {
            return PrivacyClick.IGNORE;
        }
        if (targetIndex < 0 || targetIndex >= item.radio.labels.size()) {
            return PrivacyClick.IGNORE;
        }
        return targetIndex == item.radio.selected ? PrivacyClick.NOOP : PrivacyClick.SUBMIT;
    }

    /** 提交体：官方 PrivacySubmitRequest.toJSONString 的 JSON 串：
     *  {@code {"settings":[{"name":..,"radio_selected":..}]}}（外层 settings
     *  包裹，内层 PrivacySubmitData.name + selected 的
     *  {@code @JSONField("radio_selected")}）。
     *  name 为空/null → null（调用方不发送非法请求）。 */
    public static String buildPrivacySubmitBody(String name, int selected) {
        if (name == null || name.trim().isEmpty()) {
            return null;
        }
        return "{\"settings\":[{\"name\":" + jsonString(name)
                + ",\"radio_selected\":" + selected + "}]}";
    }

    /** 本地追加「开机默认家庭模式」home_switch 的 gating：
     *  仅 BiliConfig.homeModeSwitch==true 时追加；app 无该配置来源 → 默认 false。 */
    public static boolean shouldAppendHomeSwitch(boolean homeModeSwitch) {
        return homeModeSwitch;
    }

    public static boolean isHomeSwitchName(String name) {
        return "home_switch".equals(name);
    }

    private static String jsonString(String value) {
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        return sb.append('"').toString();
    }

    // ------------------------------------------------------------ 高级设置

    /** 个性化推荐持久化键：官方 TvPreferenceHelper 前导空格实证（勿 trim）。 */
    public static final String INDIVIDUATION_KEY = " individuation_setting_switch";
    public static final boolean INDIVIDUATION_DEFAULT = true;

    /** 开关下标：0=开启 / 1=关闭。 */
    public static int advancedSwitchIndex(boolean on) {
        return on ? 0 : 1;
    }

    /** 0→true、1→false；非法值回落默认开启。 */
    public static boolean advancedSwitchFromIndex(int index) {
        return index != 1;
    }

    /** 是否需关闭确认：仅「当前开启 → 目标关闭」时弹对话框；其余直接持久化。 */
    public static boolean shouldConfirmClose(boolean currentlyOn, int targetIndex) {
        return currentlyOn && targetIndex == 1;
    }

    /** 确认对话框动作：KEEP_CURRENT（「保持现状」取消，不持久化）/
     *  CLOSE（「关闭」持久化 false）。 */
    public enum AdvancedDialogAction {KEEP_CURRENT, CLOSE}

    public static boolean shouldPersistClose(AdvancedDialogAction action) {
        return action == AdvancedDialogAction.CLOSE;
    }

    /** global_config 的 feed_introduce.desc 优先；空/null 回落本地文案。 */
    public static String resolveAdvancedDesc(String remoteDesc, String localFallback) {
        return (remoteDesc != null && !remoteDesc.trim().isEmpty())
                ? remoteDesc : localFallback;
    }
}
