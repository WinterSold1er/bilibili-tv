package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.reflect.TypeToken;

import org.junit.Test;

import java.io.File;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 设置页 Phase 2 单测（JVM）：
 * SettingPageLogic 全分支（初始位置/tab_type、code 映射、播放行 gating/取值、
 * 隐私过滤/点击决策/提交体、高级关闭确认）；Models 官方 JSON 形状解析
 * （PrivacySettingsResponse.list、radio、global_config feed_introduce）；
 * BiliClient URL 构造与脱敏；Mine/Manifest/SettingActivity 源码接线断言。
 */
public class SettingPageTest {

    private static final Gson GSON = new Gson();
    private static final Type PRIVACY_ENVELOPE = new TypeToken<Models.Envelope<Models.PrivacySettingsResponse>>() {
    }.getType();
    private static final Type GLOBAL_CONFIG_ENVELOPE =
            new TypeToken<Models.Envelope<Models.GlobalConfigData>>() {
            }.getType();

    private static File repoFile(String repoRelativePath) {
        File dir = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        File[] candidates = {
                new File(dir, repoRelativePath),
                new File(dir, "app/" + repoRelativePath),
                new File(new File(dir, ".."), repoRelativePath),
                new File(new File(dir, ".."), "app/" + repoRelativePath),
        };
        for (File f : candidates) {
            if (f.exists()) {
                return f;
            }
        }
        return candidates[0];
    }

    private static String readRepo(String path) throws Exception {
        return new String(Files.readAllBytes(repoFile(path).toPath()), StandardCharsets.UTF_8);
    }

    private static Models.PrivacySettingsItem item(String name, String label, String desc,
                                                   List<String> labels, int selected) {
        Models.PrivacySettingsItem item = new Models.PrivacySettingsItem();
        item.name = name;
        item.label = label;
        item.desc = desc;
        if (labels != null) {
            Models.PrivacySettingsRadio radio = new Models.PrivacySettingsRadio();
            radio.labels = labels;
            radio.selected = selected;
            item.radio = radio;
        }
        return item;
    }

    // ------------------------------------------------------------ tab / 初始位置

    @Test
    public void tabOrderAndTitlesMatchOfficial() {
        assertEquals(4, SettingPageLogic.TAB_COUNT);
        assertEquals("播放设置", SettingPageLogic.tabTitle(0));
        assertEquals("隐私设置", SettingPageLogic.tabTitle(1));
        assertEquals("高级设置", SettingPageLogic.tabTitle(2));
        assertEquals("分区管理", SettingPageLogic.tabTitle(3));
        assertEquals("", SettingPageLogic.tabTitle(-1));
        assertEquals("", SettingPageLogic.tabTitle(4));
        assertTrue(SettingPageLogic.isValidTab(0));
        assertTrue(SettingPageLogic.isValidTab(3));
        assertFalse(SettingPageLogic.isValidTab(-1));
        assertFalse(SettingPageLogic.isValidTab(4));
    }

    @Test
    public void resolveInitialPositionPrefersIntExtraThenString() {
        assertEquals(1, SettingPageLogic.resolveInitialPosition(1, "3", null));
        assertEquals(2, SettingPageLogic.resolveInitialPosition(-1, "2", null));
        assertEquals(0, SettingPageLogic.resolveInitialPosition(-1, null, null));
        assertEquals(0, SettingPageLogic.resolveInitialPosition(-1, "", null));
        assertEquals(0, SettingPageLogic.resolveInitialPosition(-1, "abc", null));
        assertEquals(0, SettingPageLogic.resolveInitialPosition(-1, "99", null));
        assertEquals(0, SettingPageLogic.resolveInitialPosition(-1, "-1", null));
        assertEquals(0, SettingPageLogic.resolveInitialPosition(99, null, null));
        assertEquals(0, SettingPageLogic.resolveInitialPosition(-5, null, null));
        // 官方 toIntOrNull 不 trim：带空格的字符串解析失败 → 0。
        assertEquals(0, SettingPageLogic.resolveInitialPosition(-1, " 3 ", null));
        assertEquals(0, SettingPageLogic.resolveInitialPosition(-1, " 1", null));
        assertEquals(0, SettingPageLogic.resolveInitialPosition(-1, "1 ", null));
    }

    @Test
    public void resolveInitialPositionTabTypeOverridesBundlePosition() {
        // 官方 TabType 仅 REGION_MANAGEMENT / OTHER；命中时优先于 bundle_position。
        assertEquals(3, SettingPageLogic.tabForTabType("REGION_MANAGEMENT"));
        assertEquals(-1, SettingPageLogic.tabForTabType("OTHER"));
        assertEquals(-1, SettingPageLogic.tabForTabType(null));
        assertEquals(-1, SettingPageLogic.tabForTabType("PRIVACY"));
        assertEquals(3, SettingPageLogic.resolveInitialPosition(0, null, "REGION_MANAGEMENT"));
        assertEquals(0, SettingPageLogic.resolveInitialPosition(0, null, "OTHER"));
        assertEquals(1, SettingPageLogic.resolveInitialPosition(-1, "1", "OTHER"));
    }

    @Test
    public void bundlePositionForCodeMapsMineCodes() {
        assertEquals("0", SettingPageLogic.bundlePositionForCode(0));
        assertEquals("1", SettingPageLogic.bundlePositionForCode(13));
        assertNull(SettingPageLogic.bundlePositionForCode(1));
        assertNull(SettingPageLogic.bundlePositionForCode(14));
        assertNull(SettingPageLogic.bundlePositionForCode(-1));
    }

    @Test
    public void categoryTabLaunchesRegionManage() {
        assertTrue(SettingPageLogic.isCategoryTab(3));
        assertTrue(SettingPageLogic.shouldLaunchRegionManage(3));
        assertFalse(SettingPageLogic.shouldLaunchRegionManage(0));
        assertFalse(SettingPageLogic.shouldLaunchRegionManage(1));
    }

    // ------------------------------------------------------------ 播放设置行

    @Test
    public void visiblePlayRowsOnlyHaveConsumers() {
        // 官方布局子序（decoded res/layout/APKTOOL_RENAMED_0x7f0c0054.xml）：
        // 清晰度(rv_11) → 跳过片头片尾(rv_12) → 在线人数显示(rv_people_num_display)。
        assertEquals(Arrays.asList("quality", "skip_titles_endings", "online_display"),
                Arrays.asList(SettingPageLogic.VISIBLE_PLAY_ROWS));
        assertTrue(SettingPageLogic.shouldShowPlayRow("online_display", false));
        assertTrue(SettingPageLogic.shouldShowPlayRow("quality", false));
        assertTrue(SettingPageLogic.shouldShowPlayRow("skip_titles_endings", false));
        assertTrue(SettingPageLogic.shouldShowPlayRow("skip_titles_endings", true));
        // autoplay 默认 gating false → 隐藏；开启后才展示。
        assertFalse(SettingPageLogic.shouldShowPlayRow("autoplay", false));
        assertTrue(SettingPageLogic.shouldShowPlayRow("autoplay", true));
        assertFalse(SettingPageLogic.shouldShowAutoplayRow(false));
        assertTrue(SettingPageLogic.shouldShowAutoplayRow(true));
        // 无 app 消费点的行恒不展示（不假）；未知/null 行也不展示。
        assertFalse(SettingPageLogic.shouldShowPlayRow("video_ratio", true));
        assertFalse(SettingPageLogic.shouldShowPlayRow("codec_format", true));
        assertFalse(SettingPageLogic.shouldShowPlayRow("unknown_row", true));
        assertFalse(SettingPageLogic.shouldShowPlayRow(null, true));
    }

    @Test
    public void skipTitlesEndingsIndexRoundTripsWithDefaultOn() {
        assertEquals("skip_titles_endings", SettingPageLogic.ROW_SKIP_TITLES_ENDINGS);
        assertEquals("skip_titles_endings", SettingPageLogic.SKIP_TITLES_ENDINGS_KEY);
        assertTrue(SettingPageLogic.SKIP_TITLES_ENDINGS_DEFAULT);
        assertEquals(0, SettingPageLogic.skipTitlesEndingsIndex(true));
        assertEquals(1, SettingPageLogic.skipTitlesEndingsIndex(false));
        assertTrue(SettingPageLogic.skipTitlesEndingsFromIndex(0));
        assertFalse(SettingPageLogic.skipTitlesEndingsFromIndex(1));
        // 缺省/非法下标回落默认开启（与 Prefs 默认 true 一致）。
        assertTrue(SettingPageLogic.skipTitlesEndingsFromIndex(99));
        assertTrue(SettingPageLogic.skipTitlesEndingsFromIndex(-1));
    }

    @Test
    public void skipTitlesEndingsToggleFlipsAndDoubleToggleRestores() {
        assertFalse(SettingPageLogic.skipTitlesEndingsToggled(true));
        assertTrue(SettingPageLogic.skipTitlesEndingsToggled(false));
        // 两次翻转复原；chip 点击语义：下标取反后经 fromIndex 落盘值翻转。
        assertTrue(SettingPageLogic.skipTitlesEndingsToggled(
                SettingPageLogic.skipTitlesEndingsToggled(true)));
        assertFalse(SettingPageLogic.skipTitlesEndingsToggled(
                SettingPageLogic.skipTitlesEndingsToggled(false)));
        assertFalse(SettingPageLogic.skipTitlesEndingsFromIndex(
                1 - SettingPageLogic.skipTitlesEndingsIndex(true)));
        assertTrue(SettingPageLogic.skipTitlesEndingsFromIndex(
                1 - SettingPageLogic.skipTitlesEndingsIndex(false)));
    }

    @Test
    public void skipRowSharesPrefsKeyWithPlayer907AndDefaultsTrue() throws Exception {
        // 读/写同源：Prefs 键 skip_titles_endings 默认 true，SettingActivity
        // 与 PlayerSettingsPanel 907 共用同一 get/set 方法，播放器侧
        // PlayerActivity checkClipSkip 消费同一键。
        String prefs = readRepo("app/src/main/java/com/wintersold1er/bilitv/Prefs.java");
        assertTrue(prefs.contains("public static boolean getSkipTitlesAndEndings()"));
        assertTrue(prefs.contains("return prefs().getBoolean(\"skip_titles_endings\", true);"));
        assertTrue(prefs.contains("public static void setSkipTitlesAndEndings(boolean on)"));
        assertTrue(prefs.contains("prefs().edit().putBoolean(\"skip_titles_endings\", on).apply();"));
        String panel = readRepo(
                "app/src/main/java/com/wintersold1er/bilitv/PlayerSettingsPanel.java");
        assertTrue(panel.contains("skipOn = Prefs.getSkipTitlesAndEndings()"));
        assertTrue(panel.contains("Prefs.setSkipTitlesAndEndings(skipOn)"));
        String player = readRepo(
                "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
        assertTrue(player.contains("Prefs.getSkipTitlesAndEndings()"));
        String activity = readRepo(
                "app/src/main/java/com/wintersold1er/bilitv/SettingActivity.java");
        assertTrue(activity.contains("SettingPageLogic.ROW_SKIP_TITLES_ENDINGS"));
        assertTrue(activity.contains("Prefs.getSkipTitlesAndEndings()"));
        assertTrue(activity.contains("Prefs.setSkipTitlesAndEndings("));
        assertTrue(activity.contains("skipTitlesEndingsIndex"));
        assertTrue(activity.contains("skipTitlesEndingsFromIndex"));
        assertTrue(activity.contains("R.string.player_more_skip_titles_endings"));
        // 未初始化边界：Prefs.prefs() 在 sPrefs==null 时抛 IllegalStateException，
        // SettingActivity.onCreate 须先 Prefs.init(this) 再 showPane 读 Prefs。
        assertTrue(prefs.contains("throw new IllegalStateException(\"Prefs.init(Context) 未调用\")"));
        int initIdx = activity.indexOf("Prefs.init(this)");
        int paneIdx = activity.indexOf("showPane(selectedTab);");
        assertTrue(initIdx >= 0 && paneIdx > initIdx);
    }

    @Test
    public void onlineDisplayIndexRoundTripsWithDefaultOn() {
        assertEquals(0, SettingPageLogic.onlineDisplayIndex(true));
        assertEquals(1, SettingPageLogic.onlineDisplayIndex(false));
        assertTrue(SettingPageLogic.onlineDisplayFromIndex(0));
        assertFalse(SettingPageLogic.onlineDisplayFromIndex(1));
        assertTrue(SettingPageLogic.onlineDisplayFromIndex(99)); // 非法回落默认开启
    }

    @Test
    public void qualityIndexMappingFallsBackTo720p() {
        assertEquals(0, SettingPageLogic.qualityIndexForQn(16));
        assertEquals(2, SettingPageLogic.qualityIndexForQn(64));
        assertEquals(5, SettingPageLogic.qualityIndexForQn(120));
        assertEquals(2, SettingPageLogic.qualityIndexForQn(999));
        assertEquals(112, SettingPageLogic.qnForQualityIndex(4));
        assertEquals(64, SettingPageLogic.qnForQualityIndex(-1));
        assertEquals(64, SettingPageLogic.qnForQualityIndex(99));
        assertEquals("720P 高清", SettingPageLogic.qualityLabelForIndex(2));
        assertEquals("4K", SettingPageLogic.qualityLabelForIndex(5));
        assertEquals("720P 高清", SettingPageLogic.qualityLabelForIndex(99));
    }

    // ------------------------------------------------------------ 隐私设置

    @Test
    public void privacyItemsFilterNullRadioAndEmptyLabels() {
        Models.PrivacySettingsItem good = item("a", "A", "d", Arrays.asList("开启", "关闭"), 0);
        Models.PrivacySettingsItem noRadio = item("b", "B", "d", null, 0);
        Models.PrivacySettingsItem emptyLabels = item("c", "C", "d", new ArrayList<>(), 0);
        Models.PrivacySettingsItem nullLabels = item("d", "D", "d", null, 0);
        nullLabels.radio = new Models.PrivacySettingsRadio(); // labels 保持 null
        List<Models.PrivacySettingsItem> filtered = SettingPageLogic.filterPrivacyItems(
                Arrays.asList(good, noRadio, emptyLabels, nullLabels, null));
        assertEquals(1, filtered.size());
        assertEquals("a", filtered.get(0).name);
        assertTrue(SettingPageLogic.filterPrivacyItems(null).isEmpty());
        assertTrue(SettingPageLogic.filterPrivacyItems(new ArrayList<>()).isEmpty());
        assertFalse(SettingPageLogic.isPrivacyItemVisible(null));
        assertTrue(SettingPageLogic.isPrivacyItemVisible(good));
    }

    @Test
    public void privacyClickDecisionSameValueReturnsAndOutOfRangeIgnored() {
        Models.PrivacySettingsItem it = item("personalized", "个性化", "d",
                Arrays.asList("开启", "关闭"), 1);
        assertEquals(SettingPageLogic.PrivacyClick.NOOP,
                SettingPageLogic.privacyClickDecision(it, 1));
        assertEquals(SettingPageLogic.PrivacyClick.SUBMIT,
                SettingPageLogic.privacyClickDecision(it, 0));
        assertEquals(SettingPageLogic.PrivacyClick.IGNORE,
                SettingPageLogic.privacyClickDecision(it, 2));
        assertEquals(SettingPageLogic.PrivacyClick.IGNORE,
                SettingPageLogic.privacyClickDecision(it, -1));
        assertEquals(SettingPageLogic.PrivacyClick.IGNORE,
                SettingPageLogic.privacyClickDecision(null, 0));
        assertEquals("关闭", SettingPageLogic.selectedLabel(it));
        Models.PrivacySettingsItem outOfRange = item("x", "X", "", Arrays.asList("a"), 5);
        assertEquals("", SettingPageLogic.selectedLabel(outOfRange));
    }

    @Test
    public void privacySubmitBodyUsesRadioSelectedField() {
        // 官方 PrivacySubmitRequest.toJSONString：{"settings":[...]} 包裹，
        // 内层 name + @JSONField("radio_selected")。
        assertEquals("{\"settings\":[{\"name\":\"personalized\",\"radio_selected\":1}]}",
                SettingPageLogic.buildPrivacySubmitBody("personalized", 1));
        assertEquals("{\"settings\":[{\"name\":\"a\\\"b\\\\c\",\"radio_selected\":0}]}",
                SettingPageLogic.buildPrivacySubmitBody("a\"b\\c", 0));
        // 空 name → null：调用方不发送非法请求。
        assertNull(SettingPageLogic.buildPrivacySubmitBody(null, 0));
        assertNull(SettingPageLogic.buildPrivacySubmitBody("  ", 0));
        assertNull(SettingPageLogic.buildPrivacySubmitBody("", 0));
        // home_switch 仅 homeModeSwitch 配置开启时追加；app 无配置 → 默认不追加。
        assertFalse(SettingPageLogic.shouldAppendHomeSwitch(false));
        assertTrue(SettingPageLogic.shouldAppendHomeSwitch(true));
        assertTrue(SettingPageLogic.isHomeSwitchName("home_switch"));
        assertFalse(SettingPageLogic.isHomeSwitchName("other"));
    }

    @Test
    public void privacyResponseParsesOfficialJsonShape() {
        String json = "{\"code\":0,\"message\":\"0\",\"data\":{\"list\":["
                + "{\"name\":\"personalized\",\"label\":\"个性化推荐\",\"desc\":\"根据偏好推荐\","
                + "\"radio\":{\"labels\":[\"开启\",\"关闭\"],\"selected\":0}},"
                + "{\"name\":\"empty\",\"label\":\"空选项\",\"desc\":\"\",\"radio\":null}],"
                + "\"logoff_title\":\"注销账号\",\"logoff_qr_code_url\":\"https://example.com/qr\"}}";
        BiliClient.EnvelopeParseResult<Models.PrivacySettingsResponse> result =
                BiliClient.parseEnvelopeResponse(json, PRIVACY_ENVELOPE);
        assertTrue(result.isSuccess());
        assertEquals(2, result.data.settings.size());
        Models.PrivacySettingsItem first = result.data.settings.get(0);
        assertEquals("personalized", first.name);
        assertEquals("个性化推荐", first.label);
        assertEquals(Arrays.asList("开启", "关闭"), first.radio.labels);
        assertEquals(0, first.radio.selected);
        assertEquals("注销账号", result.data.logoffName);
        // radio==null 项经过滤丢弃。
        assertEquals(1, SettingPageLogic.filterPrivacyItems(result.data.settings).size());

        String noData = "{\"code\":0,\"message\":\"0\"}";
        assertFalse(BiliClient.parseEnvelopeResponse(noData, PRIVACY_ENVELOPE).isSuccess());
        String badCode = "{\"code\":-101,\"message\":\"账号未登录\",\"data\":null}";
        assertFalse(BiliClient.parseEnvelopeResponse(badCode, PRIVACY_ENVELOPE).isSuccess());
    }

    // ------------------------------------------------------------ 高级设置

    @Test
    public void individuationKeyHasLeadingSpaceAndDefaultsOn() {
        assertEquals(" individuation_setting_switch", SettingPageLogic.INDIVIDUATION_KEY);
        assertTrue(SettingPageLogic.INDIVIDUATION_DEFAULT);
        assertEquals(0, SettingPageLogic.advancedSwitchIndex(true));
        assertEquals(1, SettingPageLogic.advancedSwitchIndex(false));
        assertTrue(SettingPageLogic.advancedSwitchFromIndex(0));
        assertFalse(SettingPageLogic.advancedSwitchFromIndex(1));
        assertTrue(SettingPageLogic.advancedSwitchFromIndex(99));
    }

    @Test
    public void advancedCloseRequiresConfirmationOnlyWhenTurningOff() {
        assertTrue(SettingPageLogic.shouldConfirmClose(true, 1));
        assertFalse(SettingPageLogic.shouldConfirmClose(true, 0));
        assertFalse(SettingPageLogic.shouldConfirmClose(false, 1));
        assertFalse(SettingPageLogic.shouldConfirmClose(false, 0));
        assertFalse(SettingPageLogic.shouldPersistClose(SettingPageLogic.AdvancedDialogAction.KEEP_CURRENT));
        assertTrue(SettingPageLogic.shouldPersistClose(SettingPageLogic.AdvancedDialogAction.CLOSE));
    }

    @Test
    public void advancedDescPrefersRemoteAndGlobalConfigParses() {
        assertEquals("远程说明", SettingPageLogic.resolveAdvancedDesc("远程说明", "本地"));
        assertEquals("本地", SettingPageLogic.resolveAdvancedDesc("", "本地"));
        assertEquals("本地", SettingPageLogic.resolveAdvancedDesc(null, "本地"));
        String json = "{\"code\":0,\"data\":{\"feed_introduce\":{"
                + "\"desc\":\"个性化说明\",\"close_confirm\":\"确定关闭？\","
                + "\"enable_switch\":true,\"switch\":true}}}";
        BiliClient.EnvelopeParseResult<Models.GlobalConfigData> result =
                BiliClient.parseEnvelopeResponse(json, GLOBAL_CONFIG_ENVELOPE);
        assertTrue(result.isSuccess());
        assertEquals("个性化说明", result.data.feedIntroduce.desc);
        assertEquals("确定关闭？", result.data.feedIntroduce.close_confirm);
        assertEquals(Boolean.TRUE, result.data.feedIntroduce.enableSwitch);
        assertEquals(Boolean.TRUE, result.data.feedIntroduce.switchValue);
    }

    // ------------------------------------------------------------ BiliClient URL

    @Test
    public void privacyUrlsFollowOfficialParameterOrder() {
        assertEquals("https://api.bilibili.com/x/tv/setting/privacy?access_key=AK1",
                BiliClient.privacySettingsUrl("AK1"));
        assertEquals("https://api.bilibili.com/x/tv/setting/privacy?access_key=",
                BiliClient.privacySettingsUrl(null));
        String submit = BiliClient.privacySubmitUrl("AK1", "GUEST1");
        assertTrue(submit.startsWith("https://api.bilibili.com/x/tv/setting/privacy_submit?"
                + "access_key=AK1&guest_access_key=GUEST1&appkey="));
        assertTrue(submit.contains("&appkey=" + TvAuthClient.APPKEY));
        String emptyGuest = BiliClient.privacySubmitUrl("AK1", null);
        assertTrue(emptyGuest.contains("guest_access_key=&appkey="));
        assertEquals("https://api.bilibili.com/x/tv/global_config?access_key=AK1",
                BiliClient.globalConfigUrl("AK1"));
        // 脱敏：access_key 不得出现在日志口径 URL 中。
        assertFalse(BiliClient.redactAccessKey(submit).contains("AK1"));
        assertFalse(BiliClient.redactAccessKey(submit).contains("GUEST1"));
        assertTrue(BiliClient.redactAccessKey(submit).contains("guest_access_key=***"));
    }

    @Test
    public void redactAccessKeyCoversGuestAccessKey() {
        String redacted = BiliClient.redactAccessKey(
                "https://api.bilibili.com/x/tv/setting/privacy_submit"
                        + "?access_key=AK_SECRET&guest_access_key=GUEST_SECRET&appkey=K");
        assertFalse(redacted.contains("AK_SECRET"));
        assertFalse(redacted.contains("GUEST_SECRET"));
        assertTrue(redacted.contains("access_key=***"));
        assertTrue(redacted.contains("guest_access_key=***"));
        assertTrue(redacted.contains("appkey=K"));
    }

    // ------------------------------------------------------------ 源码接线

    @Test
    public void mineAndManifestWireSettingActivity() throws Exception {
        String mine = readRepo("app/src/main/java/com/wintersold1er/bilitv/MineActivity.java");
        assertTrue(mine.contains("case 0:"));
        assertTrue(mine.contains("case 13:"));
        assertTrue(mine.contains("SettingActivity.open(this, code)"));
        String manifest = readRepo("app/src/main/AndroidManifest.xml");
        assertTrue(manifest.contains("android:name=\".SettingActivity\""));
        assertTrue(manifest.contains("android:exported=\"false\""));
        String logic = readRepo("app/src/main/java/com/wintersold1er/bilitv/MinePageLogic.java");
        assertTrue(logic.contains("code == 0"));
        assertTrue(logic.contains("code == 13"));
        assertTrue(logic.contains("SettingActivity"));
        String activity = readRepo("app/src/main/java/com/wintersold1er/bilitv/SettingActivity.java");
        assertTrue(activity.contains("extends ScaledActivityBase"));
        assertTrue(activity.contains("bundle_position"));
        assertTrue(activity.contains("RegionManageActivity"));
        assertTrue(activity.contains("fetchPrivacySettings"));
        assertTrue(activity.contains("submitPrivacySettings"));
        assertTrue(activity.contains("fetchGlobalConfig"));
        assertTrue(activity.contains("getIndividuationSettingSwitch"));
    }

    @Test
    public void submitBodyIsValidJsonObjectWithSettingsArray() {
        JsonElement parsed = new Gson().fromJson(
                SettingPageLogic.buildPrivacySubmitBody("home_switch", 1), JsonElement.class);
        assertTrue(parsed.isJsonObject());
        assertTrue(parsed.getAsJsonObject().get("settings").isJsonArray());
        JsonElement first = parsed.getAsJsonObject().getAsJsonArray("settings").get(0);
        assertEquals(1, first.getAsJsonObject()
                .get("radio_selected").getAsInt());
        assertEquals("home_switch", first.getAsJsonObject()
                .get("name").getAsString());
    }

    @Test
    public void paneReentryUsesCacheAndCategoryTabLaunches() throws Exception {
        String activity = readRepo("app/src/main/java/com/wintersold1er/bilitv/SettingActivity.java");
        // 隐私：缓存命中重绘、不重复 fetch；fetch 成功缓存、失败重置 loaded。
        assertTrue(activity.contains("cachedPrivacyItems"));
        assertTrue(activity.contains("if (cachedPrivacyItems != null)"));
        assertTrue(activity.contains("cachedPrivacyItems = new ArrayList<>(items);"));
        assertTrue(activity.contains("private boolean privacyLoading;"));
        // 高级：缓存 desc 重绘、fetch 成功缓存、失败重置 loaded。
        assertTrue(activity.contains("cachedAdvancedDesc"));
        assertTrue(activity.contains("cachedAdvancedDesc = SettingPageLogic.resolveAdvancedDesc("));
        assertTrue(activity.contains("private boolean advancedLoading;"));
        // tab 3：showPane 处理 TAB_CATEGORY 并启动 RegionManageActivity
        // （初始 onCreate 经 showPane 生效）；selectTab 的启动在同 tab
        // 守卫之前，重复点选 3 也生效。
        assertTrue(activity.contains("case SettingPageLogic.TAB_CATEGORY:"));
        int launchIdx = activity.indexOf("if (SettingPageLogic.shouldLaunchRegionManage(position))");
        int guardIdx = activity.indexOf("if (position == selectedTab");
        assertTrue(launchIdx >= 0 && guardIdx > launchIdx);
        assertTrue(activity.contains("showPane(selectedTab);"));
        // onResume：焦点缺失时恢复聚焦（有界重试，focusSelectedTab attempt>=5）。
        assertTrue(activity.contains("protected void onResume()"));
        assertTrue(activity.contains("getCurrentFocus() == null"));
        assertTrue(activity.contains("attempt >= 5"));
    }

    @Test
    public void stringsFallbackCopyIsMarkedUnverifiedPlaceholder() throws Exception {
        String strings = readRepo("app/src/main/res/values/strings_setting.xml");
        assertTrue(strings.contains("自撰占位（未证实）"));
        assertTrue(strings.contains("name=\"setting_individuation_desc\""));
        assertTrue(strings.contains("name=\"setting_close_individuation_body\""));
    }
}
