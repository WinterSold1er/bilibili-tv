package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import org.junit.Test;

import java.io.File;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * 个人中心 Phase 1 单测（JVM）：
 * SettingAdapter label→code 与 fallback；personal_center/myinfo/combine JSON 解析
 * （含 null/缺字段/空 settings）；vip_bar gating；容器可见性；about 路由；
 * URL 构造与 access_key 脱敏；旧 overlay 已移除的源码断言。
 */
public class MinePageTest {

    private static final Gson GSON = new Gson();

    private static File repoFile(String repoRelativePath) {
        File dir = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        File[] candidates = {
                new File(dir, repoRelativePath),
                new File(dir, "app/" + repoRelativePath),
                // gradle test user.dir 为 app/ 模块目录时：app/<path> → ../<path>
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

    private static Models.PersonalCenterData.SettingItem item(String label, String title) {
        Models.PersonalCenterData.SettingItem it = new Models.PersonalCenterData.SettingItem();
        it.label = label;
        it.title = title;
        return it;
    }

    // ------------------------------------------------------------ label→code

    @Test
    public void labelToCodeMatchesOfficialSettingAdapter() {
        assertEquals(13, MinePageLogic.codeForLabel("privacy_settings"));
        assertEquals(14, MinePageLogic.codeForLabel("notification_center"));
        assertEquals(0, MinePageLogic.codeForLabel("setting"));
        assertEquals(8, MinePageLogic.codeForLabel("change_mode"));
        assertEquals(11, MinePageLogic.codeForLabel("help_feedback"));
        assertEquals(1, MinePageLogic.codeForLabel("upgrade"));
        assertEquals(4, MinePageLogic.codeForLabel("about"));
        assertEquals(5, MinePageLogic.codeForLabel("net_diagnosis"));
        assertEquals(6, MinePageLogic.codeForLabel("player_lab"));
        assertEquals(7, MinePageLogic.codeForLabel("permission_info"));
        assertEquals(12, MinePageLogic.codeForLabel("player_check"));
        assertEquals(15, MinePageLogic.codeForLabel("proj_guide"));
        assertEquals(16, MinePageLogic.codeForLabel("tv_assistant"));
        assertEquals(-1, MinePageLogic.codeForLabel("unknown_label"));
        assertEquals(-1, MinePageLogic.codeForLabel(null));
        assertEquals(-1, MinePageLogic.codeForLabel(""));
    }

    @Test
    public void fallbackOldStyleArrayIsOfficialOrder() {
        assertArrayEquals(new int[]{0, 8, 11, 1, 4, 5, 6, 7, 12, 15},
                MinePageLogic.FALLBACK_CODES_OLD_STYLE);
        assertFalse(MinePageLogic.isNewStyleDefault());
        assertEquals(Arrays.asList(0, 8, 11, 1, 4, 5, 6, 7, 12, 15),
                MinePageLogic.resolveSettingCodes(null));
        assertEquals(Arrays.asList(0, 8, 11, 1, 4, 5, 6, 7, 12, 15),
                MinePageLogic.resolveSettingCodes(new ArrayList<>()));
    }

    @Test
    public void serverSettingsPreferredAndDeduped() {
        List<Models.PersonalCenterData.SettingItem> server = new ArrayList<>();
        server.add(item("about", "关于我们"));
        server.add(item("setting", "设置"));
        server.add(item("about", "重复"));
        server.add(item("bogus", "未知"));
        server.add(null);
        assertEquals(Arrays.asList(4, 0), MinePageLogic.resolveSettingCodes(server));
        // 全部未知 label → 回落本地 fallback，不渲染空列表
        List<Models.PersonalCenterData.SettingItem> bogus = new ArrayList<>();
        bogus.add(item("bogus", "x"));
        assertEquals(10, MinePageLogic.resolveSettingCodes(bogus).size());
    }

    @Test
    public void fallbackTitleAndLabelRoundTrip() {
        // 逐项锚定官方文案（decoded SettingAdapter packed-switch base 4 +
        // res/values/strings.xml / smali 字面量核实）：code 4/6/7/8/12/15/16
        // 分别取 setting_about / setting_player_lab / setting_permission
        // (& 为半角) / setting_mode_change / setting_help_playercheck /
        // "\u626b\u7801\u6295\u5c4f" / tv_assistant_entry_title；
        // 其余 0/1/5/11/13/14 保持已核对文案。防回退至旧臆造词。
        assertEquals("设置", MinePageLogic.fallbackTitle(0));
        assertEquals("版本升级", MinePageLogic.fallbackTitle(1));
        assertEquals("关于我们", MinePageLogic.fallbackTitle(4));
        assertEquals("网络诊断", MinePageLogic.fallbackTitle(5));
        assertEquals("播放实验室", MinePageLogic.fallbackTitle(6));
        assertEquals("协议&隐私保护", MinePageLogic.fallbackTitle(7));
        assertEquals("模式切换", MinePageLogic.fallbackTitle(8));
        assertEquals("帮助与反馈", MinePageLogic.fallbackTitle(11));
        assertEquals("播放检测", MinePageLogic.fallbackTitle(12));
        assertEquals("隐私设置", MinePageLogic.fallbackTitle(13));
        assertEquals("通知中心", MinePageLogic.fallbackTitle(14));
        assertEquals("扫码投屏", MinePageLogic.fallbackTitle(15));
        assertEquals("TV 助手", MinePageLogic.fallbackTitle(16));
        for (int code : MinePageLogic.FALLBACK_CODES_OLD_STYLE) {
            assertFalse(MinePageLogic.fallbackTitle(code).isEmpty());
            assertEquals(code, MinePageLogic.codeForLabel(MinePageLogic.labelForCode(code)));
        }
        assertEquals("", MinePageLogic.fallbackTitle(999));
        assertEquals("", MinePageLogic.fallbackTitle(9));
        assertEquals("", MinePageLogic.fallbackTitle(10));
        assertEquals("", MinePageLogic.labelForCode(999));
    }

    // ------------------------------------------------------------ JSON 解析

    @Test
    public void personalCenterParsesSettingsAndVersion() {
        // 官方真实 JSON 名（PersonalCenterBean @JSONField 核实）：
        // settings/tip_dialog/version；SettingItem.subtitle；
        // TipDialog switch/confirm_schema；VersionBean has_update。
        String json = "{\"code\":0,\"message\":\"0\",\"ttl\":1,\"data\":{"
                + "\"settings\":[{\"label\":\"about\",\"title\":\"关于\",\"icon\":\"\",\"uri\":\"\",\"type\":0,\"subtitle\":\"子\"},"
                + "{\"label\":\"setting\",\"title\":\"设置\"}],"
                + "\"version\":{\"has_update\":true},"
                + "\"tip_dialog\":{\"switch\":true,\"image\":\"\",\"confirm_schema\":\"\"}}}";
        Type t = new TypeToken<Models.Envelope<Models.PersonalCenterData>>() {
        }.getType();
        BiliClient.EnvelopeParseResult<Models.PersonalCenterData> r =
                BiliClient.parseEnvelopeResponse(json, t);
        assertTrue(r.isSuccess());
        assertEquals(2, r.data.settings.size());
        assertEquals("about", r.data.settings.get(0).label);
        assertEquals("子", r.data.settings.get(0).subTitle);
        assertTrue(r.data.version.hasUpdate);
        assertTrue(r.data.tipDialog.dialogSwitch);
    }

    @Test
    public void personalCenterMissingSettingsFallsBack() {
        String json = "{\"code\":0,\"data\":{\"version\":{\"has_update\":false}}}";
        Type t = new TypeToken<Models.Envelope<Models.PersonalCenterData>>() {
        }.getType();
        BiliClient.EnvelopeParseResult<Models.PersonalCenterData> r =
                BiliClient.parseEnvelopeResponse(json, t);
        assertTrue(r.isSuccess());
        assertNull(r.data.settings);
        assertEquals(10, MinePageLogic.resolveSettingCodes(r.data.settings).size());
    }

    @Test
    public void personalCenterOldCamelCaseNamesMustNotParse() {
        // 反掩盖断言：旧臆造名 settingItems/versionBean/hasUpdate 不应被解析。
        String json = "{\"code\":0,\"data\":{\"settingItems\":[{\"label\":\"about\"}],"
                + "\"versionBean\":{\"hasUpdate\":true}}}";
        Type t = new TypeToken<Models.Envelope<Models.PersonalCenterData>>() {
        }.getType();
        BiliClient.EnvelopeParseResult<Models.PersonalCenterData> r =
                BiliClient.parseEnvelopeResponse(json, t);
        assertTrue(r.isSuccess());
        assertNull(r.data.settings);
        assertNull(r.data.version);
    }

    @Test
    public void personalCenterNullDataIsErrorNotFake() {
        Type t = new TypeToken<Models.Envelope<Models.PersonalCenterData>>() {
        }.getType();
        BiliClient.EnvelopeParseResult<Models.PersonalCenterData> r =
                BiliClient.parseEnvelopeResponse("{\"code\":0,\"data\":null}", t);
        assertFalse(r.isSuccess());
        BiliClient.EnvelopeParseResult<Models.PersonalCenterData> r2 =
                BiliClient.parseEnvelopeResponse("{\"code\":-101,\"message\":\"no login\"}", t);
        assertFalse(r2.isSuccess());
    }

    @Test
    public void myInfoParsesFaceUserLevelVip() {
        // 官方真实 JSON 名（AccountInfo getter @JSONField 核实）：
        // name/vip{due_date/label/status/type}。
        String json = "{\"code\":0,\"data\":{\"face\":\"https://i0.hdslb.com/a.png\","
                + "\"name\":\"测试用户\",\"mid\":12345,\"level\":4,"
                + "\"guest_name\":\"\",\"vip\":{\"due_date\":1893456000,\"status\":1,\"type\":2,"
                + "\"label\":{\"path\":\"https://i0.hdslb.com/label.png\"}}}}";
        Type t = new TypeToken<Models.Envelope<Models.AccountInfo>>() {
        }.getType();
        BiliClient.EnvelopeParseResult<Models.AccountInfo> r =
                BiliClient.parseEnvelopeResponse(json, t);
        assertTrue(r.isSuccess());
        assertEquals("测试用户", r.data.userName);
        assertEquals("https://i0.hdslb.com/a.png", r.data.face);
        assertEquals(12345L, r.data.mid);
        assertEquals(4, r.data.level);
        assertEquals(1893456000L, r.data.vipInfo.dueDate);
        assertEquals(1, r.data.vipInfo.status);
        assertEquals(2, r.data.vipInfo.type);
        assertEquals("https://i0.hdslb.com/label.png", r.data.vipInfo.label.path);
    }

    @Test
    public void myInfoOldNamesMustNotParse() {
        // 反掩盖断言：user_name/vip_info/end_time/vip_status 不应被解析。
        String json = "{\"code\":0,\"data\":{\"user_name\":\"访客\",\"mid\":1,"
                + "\"vip_info\":{\"end_time\":1893456000,\"vip_status\":1}}}";
        Type t = new TypeToken<Models.Envelope<Models.AccountInfo>>() {
        }.getType();
        BiliClient.EnvelopeParseResult<Models.AccountInfo> r =
                BiliClient.parseEnvelopeResponse(json, t);
        assertTrue(r.isSuccess());
        assertNull(r.data.userName);
        assertNull(r.data.vipInfo);
    }

    @Test
    public void myInfoMissingVipInfoStaysNull() {
        String json = "{\"code\":0,\"data\":{\"name\":\"访客\",\"mid\":1}}";
        Type t = new TypeToken<Models.Envelope<Models.AccountInfo>>() {
        }.getType();
        BiliClient.EnvelopeParseResult<Models.AccountInfo> r =
                BiliClient.parseEnvelopeResponse(json, t);
        assertTrue(r.isSuccess());
        assertNull(r.data.vipInfo);
        assertNull(r.data.face);
    }

    @Test
    public void combineParsesPersonalCardAssetAndVipInfo() {
        // 官方真实 JSON 名（VipUserCombineInfo @JSONField 核实）：
        // personal_card/vip_info/coupon_info；assert/icon_text/jump_url/pop_num；
        // vip_icon_text/vip_jump_url/order_icon_text；overdue_time/pay_type/vip_type。
        String json = "{\"code\":0,\"data\":{\"personal_card\":{"
                + "\"vip_icon_text\":\"权益中心\",\"vip_jump_url\":\"https://example.com/vip\","
                + "\"order_icon_text\":\"订购信息\",\"internal_link_id\":\"vip\","
                + "\"assert\":{\"icon_text\":\"我的资产\",\"jump_url\":\"https://example.com/asset\",\"pop_num\":2}},"
                + "\"vip_info\":{\"mid\":1,\"overdue_time\":1893456000,\"vip_type\":2,\"status\":1},"
                + "\"coupon_info\":{\"coupon_num\":\"3\"}}}";
        Type t = new TypeToken<Models.Envelope<Models.VipCombineData>>() {
        }.getType();
        BiliClient.EnvelopeParseResult<Models.VipCombineData> r =
                BiliClient.parseEnvelopeResponse(json, t);
        assertTrue(r.isSuccess());
        assertEquals("权益中心", r.data.personalCard.vipIconText);
        assertEquals("https://example.com/vip", r.data.personalCard.vipJumpUrl);
        assertEquals("vip", r.data.personalCard.internalLinkId);
        assertNotNull(r.data.personalCard.assetInfo);
        assertEquals("我的资产", r.data.personalCard.assetInfo.iconText);
        assertEquals("https://example.com/asset", r.data.personalCard.assetInfo.jumpUrl);
        assertEquals(2, r.data.personalCard.assetInfo.popNum);
        assertEquals(1893456000L, r.data.vipInfo.overdueTime);
        assertEquals("3", r.data.couponInfo.couponNum);
    }

    @Test
    public void combineOldCamelCaseNamesMustNotParse() {
        // 反掩盖断言：assertInfo/jumpurl/personalCard 不应被解析。
        String json = "{\"code\":0,\"data\":{\"personalCard\":{"
                + "\"assertInfo\":{\"jumpurl\":\"https://example.com/asset\"}}}}";
        Type t = new TypeToken<Models.Envelope<Models.VipCombineData>>() {
        }.getType();
        BiliClient.EnvelopeParseResult<Models.VipCombineData> r =
                BiliClient.parseEnvelopeResponse(json, t);
        assertTrue(r.isSuccess());
        assertNull(r.data.personalCard);
    }

    // ------------------------------------------------------------ vip_bar gating

    private Models.VipCombineData combineWithAsset(boolean withAsset) {
        Models.VipCombineData d = new Models.VipCombineData();
        d.personalCard = new Models.VipCombineData.PersonalCard();
        d.personalCard.vipIconText = "权益中心";
        d.personalCard.orderIconText = "订购信息";
        if (withAsset) {
            d.personalCard.assetInfo = new Models.VipCombineData.AssetInfo();
            d.personalCard.assetInfo.jumpUrl = "https://example.com/asset";
        }
        return d;
    }

    @Test
    public void vipBarGating() {
        assertFalse(MinePageLogic.shouldShowVipBar(true, null));
        assertFalse(MinePageLogic.shouldShowVipBar(false, combineWithAsset(true)));
        assertTrue(MinePageLogic.shouldShowVipBar(true, combineWithAsset(true)));
        // assertInfo null → capital_btn GONE；非空 → VISIBLE
        assertFalse(MinePageLogic.shouldShowCapitalBtn(combineWithAsset(false)));
        assertTrue(MinePageLogic.shouldShowCapitalBtn(combineWithAsset(true)));
        assertFalse(MinePageLogic.shouldShowCapitalBtn(null));
        assertTrue(MinePageLogic.shouldShowCouponBtn(combineWithAsset(true)));
        Models.VipCombineData noOrder = combineWithAsset(true);
        noOrder.personalCard.orderIconText = "";
        assertFalse(MinePageLogic.shouldShowCouponBtn(noOrder));
    }

    @Test
    public void vipTextsAndCouponBadge() {
        assertEquals("开通会员立享丰富权益", MinePageLogic.vipDeadlineText(null));
        Models.VipCombineData d = combineWithAsset(true);
        d.vipInfo = new Models.VipCombineData.VipInfo();
        d.vipInfo.overdueTime = 1893456000L;
        // status 默认 0（非 status==1）：即使 overdue_time>0 也不得套日期
        // （官方 ax3:644-646 仅 status==1 格式化，其余走 cond_20 兜底）。
        assertEquals("开通会员立享丰富权益", MinePageLogic.vipDeadlineText(d));
        assertFalse(MinePageLogic.vipDeadlineText(d).contains("2030"));
        assertFalse(MinePageLogic.vipDeadlineText(d).contains("1893456000"));
        // status==1 正例：固定默认 Locale/时区后断言日期，不依赖运行机默认时区/locale。
        Locale prevLocale = Locale.getDefault();
        TimeZone prevTz = TimeZone.getDefault();
        try {
            Locale.setDefault(Locale.CHINA);
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
            d.vipInfo.status = 1;
            // 1893456000 = 2030-01-01 00:00 UTC = 08:00 Asia/Shanghai，同日。
            // 官方：秒级 overdue_time → yyyy-MM-dd + "%s到期"，绝不输出原始时间戳。
            assertEquals("2030-01-01到期", MinePageLogic.vipDeadlineText(d));
            assertFalse(MinePageLogic.vipDeadlineText(d).contains("1893456000"));
            // status!=1（已过期等）且 overdue_time>0 → 兜底文案，不含日期。
            d.vipInfo.status = 2;
            assertEquals("开通会员立享丰富权益", MinePageLogic.vipDeadlineText(d));
            assertFalse(MinePageLogic.vipDeadlineText(d).contains("2030"));
            // status==1 但 overdue_time<=0 → 兜底文案（官方 overdueTime==0 跳过格式化）。
            d.vipInfo.status = 1;
            d.vipInfo.overdueTime = 0;
            assertEquals("开通会员立享丰富权益", MinePageLogic.vipDeadlineText(d));
        } finally {
            Locale.setDefault(prevLocale);
            TimeZone.setDefault(prevTz);
        }
        // vip_buy_btn 官方文案：无卡 → ""（不臆造）；status==1 → 立即续费，否则立即开通。
        assertEquals("", MinePageLogic.vipBuyText(null));
        d.vipInfo.status = 0;
        assertEquals("立即开通", MinePageLogic.vipBuyText(d));
        d.vipInfo.status = 1;
        assertEquals("立即续费", MinePageLogic.vipBuyText(d));
        // vipIconText 官方归 privilege_button（ax3:432-478）。
        assertEquals("权益中心", MinePageLogic.privilegeText(d));
        assertEquals("", MinePageLogic.privilegeText(null));
        d.couponInfo = new Models.VipCombineData.CouponInfo();
        d.couponInfo.couponNum = "0";
        assertFalse(MinePageLogic.shouldShowCouponBadge(d));
        d.couponInfo.couponNum = "3";
        assertTrue(MinePageLogic.shouldShowCouponBadge(d));
        assertTrue(MinePageLogic.assetJumpAvailable(d));
        assertFalse(MinePageLogic.assetJumpAvailable(combineWithAsset(false)));
    }

    @Test
    public void vipDeadlineRequiresStatusOne() {
        Locale prevLocale = Locale.getDefault();
        TimeZone prevTz = TimeZone.getDefault();
        try {
            Locale.setDefault(Locale.CHINA);
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
            Models.VipCombineData d = combineWithAsset(true);
            d.vipInfo = new Models.VipCombineData.VipInfo();
            d.vipInfo.overdueTime = 1893456000L;
            // status==1 → 日期（1893456000 = 2030-01-01 08:00 Asia/Shanghai）。
            d.vipInfo.status = 1;
            assertEquals("2030-01-01到期", MinePageLogic.vipDeadlineText(d));
            // status!=1（0/2/已过期）且 overdue_time>0 → 兜底文案，不含日期/时间戳。
            for (int status : new int[]{0, 2, -1}) {
                d.vipInfo.status = status;
                assertEquals("开通会员立享丰富权益", MinePageLogic.vipDeadlineText(d));
                assertFalse(MinePageLogic.vipDeadlineText(d).contains("2030"));
                assertFalse(MinePageLogic.vipDeadlineText(d).contains("1893456000"));
            }
        } finally {
            Locale.setDefault(prevLocale);
            TimeZone.setDefault(prevTz);
        }
    }

    // ------------------------------------------------------------ 容器

    @Test
    public void containerVisibilityFromCount() {
        assertFalse(MinePageLogic.containerVisible(0));
        assertTrue(MinePageLogic.containerVisible(1));
        assertFalse(MinePageLogic.historyVisible(0));
        assertTrue(MinePageLogic.historyVisible(2));
    }

    @Test
    public void countContainerItemsEmptyNullAndError() {
        assertEquals(0, MinePageLogic.countContainerItems(null));
        assertEquals(0, MinePageLogic.countContainerItems(""));
        assertEquals(0, MinePageLogic.countContainerItems("{\"code\":0,\"data\":[]}"));
        assertEquals(0, MinePageLogic.countContainerItems("{\"code\":-101,\"data\":[1]}"));
        assertEquals(0, MinePageLogic.countContainerItems("not json"));
        assertEquals(2, MinePageLogic.countContainerItems("{\"code\":0,\"data\":[{},{}]}"));
        assertEquals(3, MinePageLogic.countContainerItems(
                "{\"code\":0,\"data\":{\"list\":[{},{},{}]}}"));
        assertEquals(0, MinePageLogic.countContainerItems("{\"code\":0,\"data\":null}"));
    }

    @Test
    public void countContainerItemsCountsMDataList() {
        assertEquals(4, MinePageLogic.countContainerItems(
                "{\"code\":0,\"data\":{\"mDataList\":[{},{},{},{}]}}"));
        assertEquals(0, MinePageLogic.countContainerItems(
                "{\"code\":0,\"data\":{\"mDataList\":[]}}"));
        assertEquals(0, MinePageLogic.countContainerItems(
                "{\"code\":0,\"data\":{\"mDataList\":null}}"));
        assertEquals(0, MinePageLogic.countContainerItems(
                "{\"code\":-400,\"data\":{\"mDataList\":[{}]}}"));
        // mDataList 仅在无其它数组键时才生效：已有键优先序不变
        assertEquals(2, MinePageLogic.countContainerItems(
                "{\"code\":0,\"data\":{\"list\":[{},{}],\"mDataList\":[{},{},{}]}}"));
        // 非数组识别键值 → 0（不得落入非空对象兜底误显示）
        assertEquals(0, MinePageLogic.countContainerItems(
                "{\"code\":0,\"data\":{\"mDataList\":{}}}"));
        assertEquals(0, MinePageLogic.countContainerItems(
                "{\"code\":0,\"data\":{\"mDataList\":\"x\"}}"));
        // 不可用键（null/非数组）跳过继续查后续识别键
        assertEquals(3, MinePageLogic.countContainerItems(
                "{\"code\":0,\"data\":{\"list\":null,\"mDataList\":[{},{},{}]}}"));
        assertEquals(2, MinePageLogic.countContainerItems(
                "{\"code\":0,\"data\":{\"list\":\"x\",\"mDataList\":[{},{}]}}"));
        assertEquals(0, MinePageLogic.countContainerItems(
                "{\"code\":0,\"data\":{\"list\":null}}"));
        // 无任何识别键的非空对象仍按有数据计 1
        assertEquals(1, MinePageLogic.countContainerItems(
                "{\"code\":0,\"data\":{\"other\":1}}"));
    }

    private static Models.FavFolder folder(int mediaCount) {
        Models.FavFolder f = new Models.FavFolder();
        f.media_count = mediaCount;
        return f;
    }

    @Test
    public void favoriteContainerGatedOnTotalMediaCount() {
        assertFalse(MinePageLogic.hasFavoriteForContainer((List<Models.FavFolder>) null));
        assertFalse(MinePageLogic.hasFavoriteForContainer(new ArrayList<Models.FavFolder>()));
        // 仅空收藏夹（media_count 全 0）→ 隐藏
        assertFalse(MinePageLogic.hasFavoriteForContainer(
                Arrays.asList(folder(0), folder(0))));
        // 负数脏数据不计入
        assertFalse(MinePageLogic.hasFavoriteForContainer(Arrays.asList(folder(-5))));
        assertEquals(0L, MinePageLogic.totalFavMediaCount(Arrays.asList(folder(-5), null)));
        assertEquals(0L, MinePageLogic.totalFavMediaCount(null));
        // 任一夹有媒体 → 显示；总数为 Σ 正值
        assertTrue(MinePageLogic.hasFavoriteForContainer(Arrays.asList(folder(0), folder(3))));
        assertEquals(7L, MinePageLogic.totalFavMediaCount(
                Arrays.asList(folder(2), folder(0), folder(5), null)));
        assertEquals(7L, MinePageLogic.totalFavMediaCount(
                Arrays.asList(folder(2), folder(-1), folder(5))));
        // FavFoldersData 形式：null / list null → false；有媒体 → true
        assertFalse(MinePageLogic.hasFavoriteForContainer((Models.FavFoldersData) null));
        Models.FavFoldersData empty = new Models.FavFoldersData();
        assertFalse(MinePageLogic.hasFavoriteForContainer(empty));
        Models.FavFoldersData withFav = new Models.FavFoldersData();
        withFav.list = Arrays.asList(folder(1));
        assertTrue(MinePageLogic.hasFavoriteForContainer(withFav));
    }

    @Test
    public void extractContainerDescOnlyWhenPresent() {
        assertNull(MinePageLogic.extractContainerDesc(null));
        assertNull(MinePageLogic.extractContainerDesc("{\"code\":0,\"data\":{\"list\":[{}]}}"));
        assertEquals("共 12 条", MinePageLogic.extractContainerDesc(
                "{\"code\":0,\"data\":{\"remindMsg\":\"共 12 条\"}}"));
    }

    // ------------------------------------------------------------ 路由

    @Test
    public void implementedCodesRouteToActivities() {
        // Phase 1/2a + Phase 2：setting(0) / upgrade(1) / about(4) /
        // net_diagnosis(5) / player_lab(6) / permission_info(7) /
        // help_feedback(11) / player_check(12) / privacy_settings(13) /
        // notification_center(14) / proj_guide(15) 已实现，其余仍为
        // Phase 2/3 未实现 no-op。code 12 经
        // uri 优先路径打开 WebViewActivity（仅合法 https），无有效 uri 时
        // MineActivity no-op；code 1 检查升级后开 UpgradeActivity
        // （UpgradeLogic 状态机）；code 0/13 → SettingActivity
        // （bundle_position 字符串 "0"/"1"，见 SettingPageLogic）。
        for (int code : new int[]{0, 1, 4, 5, 6, 7, 11, 12, 13, 14, 15}) {
            assertTrue("code " + code + " must be implemented",
                    MinePageLogic.isImplementedCode(code));
        }
        assertEquals("com.wintersold1er.bilitv.SettingActivity",
                MinePageLogic.routeClassName(0));
        assertEquals("com.wintersold1er.bilitv.SettingActivity",
                MinePageLogic.routeClassName(13));
        assertEquals("com.wintersold1er.bilitv.UpgradeActivity",
                MinePageLogic.routeClassName(1));
        assertEquals("com.wintersold1er.bilitv.AboutActivity",
                MinePageLogic.routeClassName(4));
        assertEquals("com.wintersold1er.bilitv.NetDiagnosisActivity",
                MinePageLogic.routeClassName(5));
        assertEquals("com.wintersold1er.bilitv.PlayerLabActivity",
                MinePageLogic.routeClassName(6));
        assertEquals("com.wintersold1er.bilitv.ScrollableWebViewActivity",
                MinePageLogic.routeClassName(7));
        assertEquals("com.wintersold1er.bilitv.HelpFeedbackActivity",
                MinePageLogic.routeClassName(11));
        assertEquals("com.wintersold1er.bilitv.WebViewActivity",
                MinePageLogic.routeClassName(12));
        assertEquals("com.wintersold1er.bilitv.NotificationCenterActivity",
                MinePageLogic.routeClassName(14));
        assertEquals("com.wintersold1er.bilitv.WebViewActivity",
                MinePageLogic.routeClassName(15));
        for (int code : new int[]{8, 16, -1, 999}) {
            assertFalse("code " + code + " must stay Phase 2/3 no-op",
                    MinePageLogic.isImplementedCode(code));
            assertNull(MinePageLogic.routeClassName(code));
        }
    }

    @Test
    public void tvAssistantFilteredFromServerSettingsAndFallbackUnchanged() {
        // 官方 TvAssistantSupport.isSupported() 当前必 false（无 tribe/Moss/
        // longconn 模块）→ setData 阶段跳过 code 16，本层恒过滤。
        assertFalse(MinePageLogic.shouldShowTvAssistant());
        List<Models.PersonalCenterData.SettingItem> server = new ArrayList<>();
        server.add(item("tv_assistant", "电视助手"));
        server.add(item("about", "关于"));
        server.add(item("net_diagnosis", "网络诊断"));
        server.add(item("tv_assistant", "重复电视助手"));
        server.add(item("help_feedback", "帮助与反馈"));
        // 剔除 16、保持服务端顺序与去重，其余 label 正常保留。
        assertEquals(Arrays.asList(4, 5, 11), MinePageLogic.resolveSettingCodes(server));
        // 仅 tv_assistant → 过滤后为空，回落本地 fallback（不渲染空列表）。
        List<Models.PersonalCenterData.SettingItem> onlyTvAssistant = new ArrayList<>();
        onlyTvAssistant.add(item("tv_assistant", "电视助手"));
        assertEquals(Arrays.asList(0, 8, 11, 1, 4, 5, 6, 7, 12, 15),
                MinePageLogic.resolveSettingCodes(onlyTvAssistant));
        // fallback 列表本身不含 16 且行为不变。
        assertFalse(Arrays.asList(MinePageLogic.resolveSettingCodes(null)).contains(16));
        assertEquals(Arrays.asList(0, 8, 11, 1, 4, 5, 6, 7, 12, 15),
                MinePageLogic.resolveSettingCodes(null));
    }

    @Test
    public void playerCheckJumpsOnlyOnUriOrEnableLabTrue() {
        // 官方 SettingAdapter code 12：uri 非空优先跳转，否则仅
        // player.enable_lab == Boolean.TRUE 才跳；不新增检测页面。
        // shouldJumpPlayerCheck 只判「有意跳转」，是否真开 WebView 还须
        // resolvePlayerCheckUrl 的 https 闸门（见下个测试）。
        assertTrue(MinePageLogic.shouldJumpPlayerCheck("https://example.com/check", Boolean.FALSE));
        assertTrue(MinePageLogic.shouldJumpPlayerCheck("https://example.com/check", null));
        assertTrue(MinePageLogic.shouldJumpPlayerCheck(null, Boolean.TRUE));
        assertTrue(MinePageLogic.shouldJumpPlayerCheck("", Boolean.TRUE));
        assertFalse(MinePageLogic.shouldJumpPlayerCheck(null, Boolean.FALSE));
        assertFalse(MinePageLogic.shouldJumpPlayerCheck("", Boolean.FALSE));
        assertFalse(MinePageLogic.shouldJumpPlayerCheck("  ", null));
        assertFalse(MinePageLogic.shouldJumpPlayerCheck(null, null));
        // code 12 已接线（uri 优先 → WebViewActivity），与 MineActivity switch 一致。
        assertTrue(MinePageLogic.isImplementedCode(12));
        assertEquals("com.wintersold1er.bilitv.WebViewActivity",
                MinePageLogic.routeClassName(12));
    }

    @Test
    public void playerCheckResolvesOnlyValidHttpsUri() {
        // 真实接线路径（MineActivity case 12 → resolvePlayerCheckUrl →
        // WebViewActivity.open）：合法 https → URL；其余 → null 即 no-op。
        assertEquals("https://example.com/check",
                MinePageLogic.resolvePlayerCheckUrl("https://example.com/check", Boolean.FALSE));
        assertEquals("https://example.com/check",
                MinePageLogic.resolvePlayerCheckUrl("  https://example.com/check  ", null));
        assertEquals("https://example.com/check",
                MinePageLogic.resolvePlayerCheckUrl("https://example.com/check", Boolean.TRUE));
        // 非 https uri：shouldJumpPlayerCheck 为真，但 https 闸门拦截 → no-op。
        assertNull(MinePageLogic.resolvePlayerCheckUrl("http://example.com/check", Boolean.FALSE));
        assertNull(MinePageLogic.resolvePlayerCheckUrl("javascript:alert(1)", Boolean.FALSE));
        assertNull(MinePageLogic.resolvePlayerCheckUrl("http://example.com/check", Boolean.TRUE));
        assertNull(MinePageLogic.resolvePlayerCheckUrl("bilibili://check", Boolean.TRUE));
        // 无 uri：enable_lab 非 TRUE（生产常量 FALSE）→ no-op；即便 TRUE 也无 URL 可开。
        assertNull(MinePageLogic.resolvePlayerCheckUrl(null, Boolean.FALSE));
        assertNull(MinePageLogic.resolvePlayerCheckUrl("", Boolean.FALSE));
        assertNull(MinePageLogic.resolvePlayerCheckUrl(null, Boolean.TRUE));
        assertNull(MinePageLogic.resolvePlayerCheckUrl("  ", null));
    }

    @Test
    public void playerCheckWiredInMineActivitySwitch() throws Exception {
        String src = readRepo("app/src/main/java/com/wintersold1er/bilitv/MineActivity.java");
        // case 12 不得被 isImplementedCode 提前 return 挡掉：必须在 switch 内，
        // 经 resolvePlayerCheckUrl(uri, PLAYER_CHECK_ENABLE_LAB) 判定后才 open。
        String code12 = segment(src, "case 12:", "default:");
        assertTrue("case 12 must resolve through MinePageLogic",
                code12.contains("MinePageLogic.resolvePlayerCheckUrl(")
                        && code12.contains("uri, PLAYER_CHECK_ENABLE_LAB"));
        assertTrue("case 12 must open WebViewActivity only with a resolved url",
                code12.contains("if (playerCheckUrl != null)")
                        && code12.contains("WebViewActivity.open(this, playerCheckUrl)"));
        // 本 app 无 AB 配置来源：enable_lab 恒 FALSE（官方默认非 TRUE 无动作）。
        assertTrue(src.contains("PLAYER_CHECK_ENABLE_LAB = Boolean.FALSE"));
    }

    @Test
    public void netDiagnosisAndHelpFeedbackWiredInMineActivityAndManifest() throws Exception {
        String src = readRepo("app/src/main/java/com/wintersold1er/bilitv/MineActivity.java");
        assertTrue("code 5 must start NetDiagnosisActivity",
                src.contains("case 5:") && src.contains("new Intent(this, NetDiagnosisActivity.class)"));
        assertTrue("code 11 must start HelpFeedbackActivity",
                src.contains("case 11:") && src.contains("new Intent(this, HelpFeedbackActivity.class)"));
        String manifest = readRepo("app/src/main/AndroidManifest.xml");
        for (String cls : new String[]{".NetDiagnosisActivity", ".HelpFeedbackActivity"}) {
            assertTrue("manifest missing " + cls, manifest.contains("android:name=\"" + cls + "\""));
            String block = segment(manifest, "android:name=\"" + cls + "\"", "</activity>");
            assertTrue(cls + " must be exported=false", block.contains("android:exported=\"false\""));
            assertTrue(cls + " must be landscape", block.contains("android:screenOrientation=\"landscape\""));
            assertTrue(cls + " must use Fullscreen theme",
                    block.contains("android:theme=\"@style/Theme.BiliTV.Fullscreen\""));
            assertTrue(cls + " must declare configChanges",
                    block.contains("android:configChanges=\"keyboard|keyboardHidden|navigation"
                            + "|orientation|screenSize|uiMode|smallestScreenSize|screenLayout|density\""));
        }
    }

    @Test
    public void notificationCenterWiredInMineActivityAndManifest() throws Exception {
        String src = readRepo("app/src/main/java/com/wintersold1er/bilitv/MineActivity.java");
        assertTrue("code 14 must start NotificationCenterActivity",
                src.contains("case 14:")
                        && src.contains("new Intent(this, NotificationCenterActivity.class)"));
        String manifest = readRepo("app/src/main/AndroidManifest.xml");
        assertTrue(manifest.contains("android:name=\".NotificationCenterActivity\""));
        String block = segment(manifest, "android:name=\".NotificationCenterActivity\"",
                "</activity>");
        assertTrue(block.contains("android:exported=\"false\""));
        assertTrue(block.contains("android:screenOrientation=\"landscape\""));
        assertTrue(block.contains("android:theme=\"@style/Theme.BiliTV.Fullscreen\""));
        assertTrue(block.contains("android:configChanges=\"keyboard|keyboardHidden|navigation"
                + "|orientation|screenSize|uiMode|smallestScreenSize|screenLayout|density\""));
    }

    @Test
    public void mineActivityH5RoutingWired() throws Exception {
        String src = readRepo("app/src/main/java/com/wintersold1er/bilitv/MineActivity.java");
        // code 7 → Scrollable（autoFocus 由 Scrollable.open 固定），
        // code 15 → WebViewActivity（带 PROJ_GUIDE_FROM）。
        assertTrue("code 7 must open ScrollableWebViewActivity",
                src.contains("ScrollableWebViewActivity.open(this, H5Url.resolvePermissionInfoUrl(uri))"));
        assertTrue("code 15 must open WebViewActivity with from",
                src.contains("WebViewActivity.open(this, H5Url.resolveProjGuideUrl(uri),")
                        && src.contains("H5Url.PROJ_GUIDE_FROM"));
        // privilege / capital 均经 H5Url 派生判定，非空才启动。
        assertTrue("privilege must gate on privilegeUrl",
                src.contains("H5Url.privilegeUrl(combineData)"));
        assertTrue("capital must gate on capitalUrl",
                src.contains("H5Url.capitalUrl(combineData)"));
        assertTrue("capital_btn and cl_my_asset share openCapitalUrl",
                src.contains("capitalBtn.setOnClickListener(v -> openCapitalUrl())")
                        && src.contains("bindForwardingClick(clMyAsset, v -> openCapitalUrl())"));
        // coupon_button 保持 no-op，不得启动 WebView。
        String couponSegment = segment(src, "if (couponButton != null) {",
                "if (containerFavorite != null) {");
        assertTrue("coupon_button must stay a logged no-op",
                couponSegment.contains("Log.i(TAG"));
        assertFalse("coupon_button must not open WebView",
                couponSegment.contains("WebViewActivity"));
        // setting 回调透传 uri。
        assertTrue("setting adapter must forward row.uri",
                src.contains("onClick.accept(row.code, row.uri)"));
    }

    @Test
    public void webViewActivitiesRegisteredAndGuarded() throws Exception {
        String manifest = readRepo("app/src/main/AndroidManifest.xml");
        for (String cls : new String[]{".WebViewActivity", ".ScrollableWebViewActivity"}) {
            assertTrue("manifest missing " + cls, manifest.contains("android:name=\"" + cls + "\""));
        }
        String web = readRepo("app/src/main/java/com/wintersold1er/bilitv/WebViewActivity.java");
        assertTrue("invalid url must finish", web.contains("if (!H5Url.isAllowedUrl(url))"));
        assertTrue("JS/DOM must be enabled",
                web.contains("setJavaScriptEnabled(true)") && web.contains("setDomStorageEnabled(true)"));
        assertTrue("BACK must goBack when possible",
                web.contains("webView.canGoBack()") && web.contains("webView.goBack()"));
        assertTrue("onDestroy must destroy WebView", web.contains("webView.destroy()"));
        assertTrue("onReceivedError must show error state",
                web.contains("onReceivedError") && web.contains("showError()"));
        String scrollable = readRepo(
                "app/src/main/java/com/wintersold1er/bilitv/ScrollableWebViewActivity.java");
        assertTrue("scrollable must extend WebViewActivity",
                scrollable.contains("extends WebViewActivity"));
        assertTrue("scrollable launcher must force autoFocus=true",
                scrollable.contains("H5Url.EXTRA_AUTO_FOCUS, true"));
        String layout = readRepo("app/src/main/res/layout/activity_web.xml");
        for (String id : new String[]{"container", "web_view", "web_progress", "web_error", "web_retry"}) {
            assertTrue("activity_web.xml missing @" + id, layout.contains("@+id/" + id));
        }
    }

    // ------------------------------------------------------------ URL / 脱敏

    @Test
    public void personalCenterUrlsCarryAccessKey() {
        assertTrue(BiliClient.personalCenterUrl("KEY1")
                .startsWith(BiliClient.BASE + "/x/tv/personal_center?access_key=KEY1"));
        assertTrue(BiliClient.myInfoUrl("KEY1")
                .startsWith(BiliClient.BASE + "/x/tv/account/myinfo?access_key=KEY1"));
        assertTrue(BiliClient.combineUrl("KEY1")
                .startsWith(BiliClient.BASE + "/x/tv/user/combine?access_key=KEY1"));
        // 官方 personal/b.smali B()：appkey+ps=4+login_guide_type，无 pn。
        String cheese = BiliClient.cheeseFavListUrl("KEY1");
        assertTrue(cheese.contains("&appkey=" + TvAuthClient.APPKEY));
        assertTrue(cheese.contains("&ps=4"));
        assertTrue(cheese.contains("&login_guide_type=0"));
        assertFalse(cheese.contains("pn="));
        // J0()：pn+ps=50+login_guide_type。
        String later = BiliClient.watchLaterUrl("KEY1", 2);
        assertTrue(later.contains("/x/tv/to_views"));
        assertTrue(later.contains("&ps=50&login_guide_type=0"));
        // L()/a1()：follow_type+pn+ps=50+login_guide_type+input_scene=0。
        String follow = BiliClient.followUrl("KEY1", 2, 1);
        assertTrue(follow.contains("follow_type=2"));
        assertTrue(follow.contains("&ps=50&login_guide_type=0"));
        assertTrue(follow.contains("&input_scene=0"));
        // 空 key 不抛异常（未登录路径）
        assertTrue(BiliClient.personalCenterUrl(null).endsWith("access_key="));
    }

    @Test
    public void tvBrandMatchesBiliConfigGetBrand() {
        // BiliConfig.getBrand()：BRAND 含 skyworth/coocaa（大小写不敏感）
        // → "kukai"，否则 channel（master）。
        assertEquals("kukai", PassportCrypto.resolveTvBrand("skyworth"));
        assertEquals("kukai", PassportCrypto.resolveTvBrand("SKYWORTH"));
        assertEquals("kukai", PassportCrypto.resolveTvBrand("coocaa"));
        assertEquals("kukai", PassportCrypto.resolveTvBrand("CoocaaTV"));
        assertEquals("master", PassportCrypto.resolveTvBrand("Hisense"));
        assertEquals("master", PassportCrypto.resolveTvBrand(null));
        assertEquals("master", PassportCrypto.resolveTvBrand(""));
    }

    @Test
    public void mineActivityLifecycleAndFocusGuards() throws Exception {
        String src = readRepo("app/src/main/java/com/wintersold1er/bilitv/MineActivity.java");
        assertTrue("generation guard missing", src.contains("isStale(generation)"));
        assertTrue("onDestroy cleanup missing", src.contains("removeCallbacksAndMessages(null)"));
        assertTrue("bounded focus retry missing", src.contains("scheduleFocusAttempt"));
        assertTrue("decoration dedup missing", src.contains("settingDecorationAdded"));
        // follow(2) 死请求已删：cl_my_asset gating 由 combine assertInfo 决定。
        assertFalse("fetchFollow(2) dead request must be removed",
                src.contains("fetchFollow(accessKey, 2"));
        assertFalse("privilege/vip_buy fabricated fallback must be gone",
                src.contains("开通超级大会员"));
    }

    @Test
    public void switchAccountLoggedOutOpensLoginLoggedInStaysNoOp() throws Exception {
        String src = readRepo("app/src/main/java/com/wintersold1er/bilitv/MineActivity.java");
        String click = segment(src, "View switchAccount = findViewById(R.id.switch_account);",
                "View privacy = findViewById(R.id.privacy_settings);");
        // 未登录：统一谓词 MinePageLogic.isLoggedIn(AuthSession.isLogin(),
        // TvAuthStore.isValid()) 为 false 时点击打开 LoginActivity
        // （官方 loginOrSwitchAccount → openSignInManager → /login）。
        // 仅认 AuthSession 会把 TV-only 登录用户（LoginActivity 只写
        // TvAuthStore）误判未登录并反复打开登录页，故断言 OR 接线：
        // 两个登录源都必须传入，单独 AuthSession.isLogin() 不再允许。
        assertTrue("switch_account click must use unified isLoggedIn predicate",
                click.contains("if (!MinePageLogic.isLoggedIn("));
        assertTrue("unified predicate must cover web Cookie state",
                click.contains("AuthSession.isLogin()"));
        assertTrue("unified predicate must cover TV state (TV-only logged-in)",
                click.contains("TvAuthStore.isValid()"));
        assertFalse("switch_account click must not use bare AuthSession.isLogin() alone",
                click.contains("if (!AuthSession.isLogin())"));
        assertTrue("unlogged switch_account must start LoginActivity",
                click.contains("startActivity(new Intent(this, LoginActivity.class))"));
        // 已登录 else 分支保持安全 no-op，不得启动 LoginActivity。
        int elseIdx = click.indexOf("} else {");
        assertTrue("switch_account click must have a logged-in else branch", elseIdx > 0);
        assertTrue("LoginActivity start must be inside the unlogged branch",
                click.indexOf("LoginActivity.class") < elseIdx);
        assertFalse("logged-in branch must not start LoginActivity",
                click.substring(elseIdx).contains("LoginActivity"));
        assertTrue("logged-in branch must stay a logged no-op",
                click.substring(elseIdx).contains("Log.i(TAG"));
        assertFalse("switch_account must no longer be an unconditional Phase 2 no-op",
                click.contains("Phase 2 not implemented"));
        String manifest = readRepo("app/src/main/AndroidManifest.xml");
        assertTrue("LoginActivity must be registered", manifest.contains(".LoginActivity"));
    }

    @Test
    public void isLoggedInTruthTable() {
        // 统一登录判定真值表：仅双未登录为 false；Web Cookie 态、TV 态、
        // 双登录态均 true（TV-only 态即 LoginActivity 正常登录后的出厂态）。
        assertFalse("web=false, tv=false must be logged out",
                MinePageLogic.isLoggedIn(false, false));
        assertTrue("web=true, tv=false must be logged in",
                MinePageLogic.isLoggedIn(true, false));
        assertTrue("web=false, tv=true (TV-only) must be logged in",
                MinePageLogic.isLoggedIn(false, true));
        assertTrue("web=true, tv=true must be logged in",
                MinePageLogic.isLoggedIn(true, true));
    }

    @Test
    public void mineLoginPredicateUnifiedAtAllSitesAndApplyAccountInfoResetsSwitchAccount()
            throws Exception {
        String src = readRepo("app/src/main/java/com/wintersold1er/bilitv/MineActivity.java");
        // MineActivity 内登录判定全部走统一谓词，无裸 AuthSession.isLogin()
        // 残留——唯一例外是收藏容器 Cookie/TV-only 分流（需要区分登录
        // 通道而非仅登录与否），且仅出现一次。
        assertFalse("MineActivity must not gate on bare !AuthSession.isLogin()",
                src.contains("if (!AuthSession.isLogin())")
                        || src.contains("shouldShowVipBar(AuthSession.isLogin()"));
        assertEquals("only the favorite-container Cookie/TV branch may use bare AuthSession.isLogin()",
                1, countOccurrences(src, "if (AuthSession.isLogin()) {"));
        assertTrue("fallback must use unified isLoggedIn predicate",
                src.contains("if (MinePageLogic.isLoggedIn("));
        String vipBar = segment(src, "private void applyVipBar()",
                "private void applyContainer");
        assertTrue("applyVipBar must pass unified login predicate to shouldShowVipBar",
                vipBar.contains("MinePageLogic.shouldShowVipBar(")
                        && vipBar.contains(
                                "MinePageLogic.isLoggedIn(AuthSession.isLogin(), TvAuthStore.isValid())"));
        // applyAccountInfo（loadData myinfo 成功路径）补齐登录态复位：
        // switch_account 文案复位为「账号管理」，logoutTip 隐藏。
        String accountInfo = segment(src, "private void applyAccountInfo",
                "private void showInfoBar()");
        assertTrue("applyAccountInfo must reset switch_account to personal_switch_account",
                accountInfo.contains("switchAccount.setText(R.string.personal_switch_account)"));
        assertTrue("applyAccountInfo must hide logoutTip",
                accountInfo.contains("logoutTip.setVisibility(View.GONE);"));
        assertFalse("applyAccountInfo must not keep logged-out login text",
                accountInfo.contains("mine_login_now"));
        // fallback 已登录分支亦用统一谓词（TV-only 时也走账号管理文案）。
        String fallback = segment(src, "private void applyLocalAccountFallback()",
                "private void applyAccountInfo");
        assertTrue("fallback logged-in branch must use unified predicate",
                fallback.contains("if (MinePageLogic.isLoggedIn("));
        assertFalse("fallback must not gate on bare AuthSession.isLogin()",
                fallback.contains("if (AuthSession.isLogin())"));
    }

    @Test
    public void loadDataGatesOnUnifiedLoginWithEmptyAccessKeyForCookieState()
            throws Exception {
        // Web Cookie 登录态（AuthSession 有 sessdata、TvAuthStore 无 access_key）
        // 实测（emulator-5556，uname=lsCoco）：空 access_key + Cookie 调
        // myinfo/combine/personal_center/to_views 均成功（UID/Lv/vip_bar/
        // 稍后再看容器可见），故 loadData 门控为统一登录谓词而非 hasKey；
        // 无登录仍不调。cheese/fav 与 follow 无可见数据时容器自动隐藏，
        // 保留统一门控不影响未登录/失败降级。
        String src = readRepo("app/src/main/java/com/wintersold1er/bilitv/MineActivity.java");
        String load = segment(src, "private void loadData()",
                "private void applyLocalAccountFallback()");
        assertTrue("loadData must gate on unified isLoggedIn predicate",
                load.contains("boolean loggedIn = MinePageLogic.isLoggedIn(")
                        && load.contains("AuthSession.isLogin(), TvAuthStore.isValid())"));
        assertTrue("Web Cookie state must pass empty access_key, not skip the call",
                load.contains("String accessKey = TvAuthStore.isValid()"
                        + " ? TvAuthStore.accessKey() : \"\";"));
        assertFalse("loadData must not gate on non-empty access_key (hasKey)",
                load.contains("hasKey"));
        // 逐个断言：6 个 fetch 调用必须全部位于 if (loggedIn) 与其 } else {
        // 之间——仅夹定首/尾不够，中间任一 fetch 移出 if 块也须失败；
        // 且 else 分支（未登录）不得调用任何数据接口。
        int ifLoggedInIdx = load.indexOf("if (loggedIn) {");
        assertTrue("loadData must have an if (loggedIn) gate", ifLoggedInIdx >= 0);
        // loggedIn 的 else 是 loadData 中最后一个 } else {（favMid>0 兜底
        // fetchNav 的内层 else 在其之前，首个 } else { 会误命中内层）。
        int elseIdx = load.lastIndexOf("} else {");
        assertTrue("loadData loggedIn gate must have a } else { branch", elseIdx > ifLoggedInIdx);
        String[] fetchCalls = {
                "BiliClient.fetchMyInfo(accessKey",
                "BiliClient.fetchCombine(accessKey",
                "BiliClient.fetchPersonalCenter(accessKey",
                "BiliClient.fetchFavFolders(",
                "BiliClient.fetchCheeseFavList(accessKey",
                "BiliClient.fetchWatchLater(accessKey",
                "BiliClient.fetchFollow(accessKey, 1"};
        // 收藏容器按登录态分流：Cookie 态走 fetchFavFolders，TV-only
        // 态保留改动前的 fetchCheeseFavList（Cookie 通道在 TV-only 恒空）。
        int cookieBranchIdx = load.indexOf("if (AuthSession.isLogin()) {");
        int cheeseIdx = load.indexOf("BiliClient.fetchCheeseFavList(accessKey");
        assertTrue("favorite container must branch on AuthSession.isLogin()",
                cookieBranchIdx >= 0);
        assertTrue("TV-only branch must retain fetchCheeseFavList", cheeseIdx >= 0);
        assertTrue("fetchFavFolders (Cookie branch) must precede TV-only cheese branch",
                load.indexOf("BiliClient.fetchFavFolders(favMid, favFoldersCallback)")
                        < cheeseIdx);
        assertTrue("cheese branch must be the else after the Cookie branch",
                load.contains("} else {\n                // TV-only"));
        String cheeseSeg = segment(load, "BiliClient.fetchCheeseFavList(accessKey",
                "BiliClient.fetchWatchLater");
        assertTrue("TV-only cheese must gate via applyContainer (countContainerItems>0)",
                cheeseSeg.contains("applyContainer(containerFavorite, favoriteDesc, text)"));
        assertTrue("TV-only cheese onSuccess/onError must both check isStale",
                countOccurrences(cheeseSeg, "if (isStale(generation)) return;") >= 2);
        assertTrue("TV-only cheese onError must hide container and favoriteDesc",
                cheeseSeg.contains("setContainerVisible(containerFavorite, false)")
                        && cheeseSeg.contains("favoriteDesc.setVisibility(View.GONE);"));
        // up_mid 优先级：仅 TvAuthStore.isValid() 时取 TvAuthStore.mid()，
        // 否则回落 AuthSession.mid()，再缺失才 fetchNav 兜底。
        assertTrue("TvAuthStore.mid() must be guarded by isValid()",
                load.contains("long favMid = TvAuthStore.isValid() ? TvAuthStore.mid() : 0;"));
        assertTrue("favMid must fall back to AuthSession.mid()",
                load.contains("favMid = AuthSession.mid();"));
        int navIdx = load.indexOf("BiliClient.fetchNav(new BiliClient.Callback");
        assertTrue("fetchNav fallback must be called from loadData", navIdx >= 0);
        assertTrue("fetchNav fallback must be inside if (loggedIn) before } else {",
                ifLoggedInIdx < navIdx && navIdx < elseIdx);
        String navSeg = segment(load, "BiliClient.fetchNav(new BiliClient.Callback",
                "BiliClient.fetchCheeseFavList(accessKey");
        assertTrue("fetchNav.onSuccess must fetch folders with data.mid",
                navSeg.contains("BiliClient.fetchFavFolders(data.mid, favFoldersCallback);"));
        assertTrue("fetchNav nested callbacks must both check isStale",
                countOccurrences(navSeg, "if (isStale(generation)) return;") >= 2);
        assertTrue("fetchNav no-mid branch must hide container and favoriteDesc",
                navSeg.contains("nav returned no mid")
                        && navSeg.contains("favoriteDesc.setVisibility(View.GONE);"));
        String navErr = navSeg.substring(navSeg.indexOf("public void onError(String reason)"));
        assertTrue("fetchNav.onError must check isStale, hide container and favoriteDesc",
                navErr.contains("if (isStale(generation)) return;")
                        && navErr.contains("setContainerVisible(containerFavorite, false)")
                        && navErr.contains("favoriteDesc.setVisibility(View.GONE);"));
        String favSeg = segment(load,
                "final BiliClient.Callback<Models.FavFoldersData> favFoldersCallback",
                "long favMid =");
        String favErr = favSeg.substring(favSeg.indexOf("public void onError(String reason)"));
        assertTrue("favFolders.onError must check isStale, hide container and favoriteDesc",
                favErr.contains("if (isStale(generation)) return;")
                        && favErr.contains("setContainerVisible(containerFavorite, false)")
                        && favErr.contains("favoriteDesc.setVisibility(View.GONE);"));
        assertTrue("favFolders.onSuccess must hide favoriteDesc (no desc source)",
                favSeg.contains("favoriteDesc.setVisibility(View.GONE);"));
        // 收藏容器判定与点击路由：Σmedia_count>0 才显示，点击进 FavActivity MODE_FAV。
        assertTrue("favorite container must gate on hasFavoriteForContainer",
                load.contains("MinePageLogic.hasFavoriteForContainer(data)"));
        assertTrue("favorite container click must open FavActivity MODE_FAV",
                src.contains("new Intent(this, FavActivity.class)")
                        && src.contains("intent.putExtra(HistFavBase.EXTRA_MODE, HistFavBase.MODE_FAV)"));
        for (String fetchCall : fetchCalls) {
            int fetchIdx = load.indexOf(fetchCall);
            assertTrue(fetchCall + " must be called from loadData", fetchIdx >= 0);
            assertTrue(fetchCall + " must be inside if (loggedIn) before } else {",
                    ifLoggedInIdx < fetchIdx && fetchIdx < elseIdx);
            assertFalse(fetchCall + " must not be called from the logged-out else branch",
                    load.substring(elseIdx).contains(fetchCall));
        }
        // 冷态直启：super.onCreate 之后先 Prefs.init（getCookieHeader →
        // Prefs.buvid3 兜底），再 loadData。
        String onCreate = segment(src, "protected void onCreate",
                "protected void onDestroy()");
        int superOnCreateIdx = onCreate.indexOf("super.onCreate(savedInstanceState);");
        int prefsInitIdx = onCreate.indexOf("Prefs.init(this)");
        int loadDataIdx = onCreate.indexOf("loadData();");
        assertTrue("onCreate must call super.onCreate", superOnCreateIdx >= 0);
        assertTrue("onCreate must init Prefs after super.onCreate",
                prefsInitIdx > superOnCreateIdx);
        assertTrue("onCreate must init Prefs before loadData (cold-start crash)",
                prefsInitIdx >= 0 && prefsInitIdx < loadDataIdx);
    }

    @Test
    public void mineLoggedOutTextsAlignWithOfficialAndGuestNameHiddenWhenEmpty()
            throws Exception {
        String src = readRepo("app/src/main/java/com/wintersold1er/bilitv/MineActivity.java");
        String fallback = segment(src, "private void applyLocalAccountFallback()",
                "private void applyAccountInfo");
        // 未登录文案：switch_account=LOGIN_TEXT「立即登录」、
        // logout_tip=LOGOUT_NAME「登录后解锁更多权益」。
        assertTrue("unlogged switch_account must use mine_login_now",
                fallback.contains("switchAccount.setText(R.string.mine_login_now)"));
        assertTrue("unlogged logout_tip must use mine_logout_tip",
                fallback.contains("logoutTip.setText(R.string.mine_logout_tip)"));
        // 已登录 switch_account=SWITCH_TEXT「账号管理」（personal_switch_account）。
        assertTrue("logged-in switch_account must use personal_switch_account (账号管理)",
                fallback.contains("switchAccount.setText(R.string.personal_switch_account)"));
        // guestName：未登录兜底隐藏，不得以「未登录」兜底显示。
        assertFalse("fallback must not use removed mine_not_logged_in",
                fallback.contains("mine_not_logged_in"));
        assertFalse("fallback must not use removed mine_login_action",
                fallback.contains("mine_login_action"));
        assertTrue("unlogged guestName must be hidden",
                fallback.contains("guestName.setVisibility(View.GONE);"));
        // applyAccountInfo：guestName 仅取 info.guestName；为空则 GONE。
        String accountInfo = segment(src, "private void applyAccountInfo",
                "private void showInfoBar()");
        assertTrue("applyAccountInfo must use server info.guestName",
                accountInfo.contains("guestName.setText(info.guestName)"));
        assertTrue("empty info.guestName must hide guest_name",
                accountInfo.contains("guestName.setVisibility(View.GONE);"));
        assertFalse("applyAccountInfo must not fabricate 未登录/游客 fallback",
                accountInfo.contains("未登录") || accountInfo.contains("游客"));
        // strings 权威值。
        String strings = readRepo("app/src/main/res/values/strings.xml");
        assertTrue(strings.contains(
                "<string name=\"mine_login_now\">立即登录</string>"));
        assertTrue(strings.contains(
                "<string name=\"mine_logout_tip\">登录后解锁更多权益</string>"));
        assertTrue(strings.contains(
                "<string name=\"personal_switch_account\">账号管理</string>"));
        assertFalse("removed fallback strings must stay deleted",
                strings.contains("mine_not_logged_in") || strings.contains("mine_login_action"));
    }

    @Test
    public void authSessionMidIsZeroBeforeInit() {
        // 未 init（JVM 单测无 SharedPreferences）→ 0，MineActivity 走 fetchNav 兜底。
        assertEquals(0L, AuthSession.mid());
    }

    @Test
    public void authSessionParseMidBoundaries() {
        assertEquals(0L, AuthSession.parseMid(null));
        assertEquals(0L, AuthSession.parseMid(""));
        assertEquals(0L, AuthSession.parseMid("   "));
        assertEquals(123L, AuthSession.parseMid("123"));
        assertEquals(123L, AuthSession.parseMid(" 123 "));
        assertEquals(0L, AuthSession.parseMid("abc"));
        assertEquals(0L, AuthSession.parseMid("12a"));
        assertEquals(0L, AuthSession.parseMid("-5"));
        assertEquals(0L, AuthSession.parseMid("0"));
        assertEquals(Long.MAX_VALUE, AuthSession.parseMid("9223372036854775807"));
        assertEquals(0L, AuthSession.parseMid("9223372036854775808")); // 溢出
        assertEquals(0L, AuthSession.parseMid("99999999999999999999")); // 溢出
    }

    @Test
    public void authSessionMidDelegatesToParseMid() throws Exception {
        String src = readRepo("app/src/main/java/com/wintersold1er/bilitv/AuthSession.java");
        assertTrue("AuthSession.mid() must delegate to parseMid",
                src.contains("return parseMid(sPrefs.getString(\"dede_user_id\", null));"));
        assertTrue("AuthSession must expose pure parseMid(String)",
                src.contains("public static long parseMid(String raw)"));
    }

    @Test
    public void accessKeyRedactedInUrls() {
        String redacted = BiliClient.redactAccessKey(
                BiliClient.personalCenterUrl("SECRET-KEY"));
        assertFalse(redacted.contains("SECRET-KEY"));
        assertTrue(redacted.contains("access_key=***"));
    }

    // ------------------------------------------------------------ 旧 overlay 移除断言

    @Test
    public void legacyMineOverlayRemovedFromMainActivity() throws Exception {
        String main = readRepo("app/src/main/java/com/wintersold1er/bilitv/MainActivity.java");
        for (String banned : new String[]{
                "showMineOverlay", "buildMinePage", "convergeMineOverlayFocus",
                "refreshMine", "applyAccountPage", "showAcctNoticeDialog",
                "minePageView", "mineScroll", "mineVip", "page_account",
                "live_square_entry", "R.id.vip_header", "R.id.sub_content"}) {
            assertFalse("MainActivity must not reference " + banned, main.contains(banned));
        }
        assertTrue(main.contains("MineActivity.class"));
    }

    @Test
    public void mineActivityWiredInManifestAndLayout() throws Exception {
        String manifest = readRepo("app/src/main/AndroidManifest.xml");
        assertTrue(manifest.contains(".MineActivity"));
        String layout = readRepo("app/src/main/res/layout/activity_mine.xml");
        for (String id : new String[]{"scroll_view", "vip_bar",
                "container_favorite_v2", "container_watch_later", "container_hot",
                "cl_my_asset", "history_title", "history_rv", "settings_title", "setting_rv"}) {
            assertTrue("activity_mine.xml missing @" + id, layout.contains("@+id/" + id));
        }
        // 官方 vip_bar_title 是图片（0x7f0c00eb:12 SimpleDraweeView），非文本。
        assertFalse("vip_bar_title must not hardcode fabricated text",
                layout.contains("超级大会员"));
        assertTrue("vip_bar_title must be an ImageView with drawable",
                layout.contains("<ImageView") && layout.contains("@drawable/vip_bar_title"));
        String account = readRepo("app/src/main/res/layout/view_person_center_account.xml");
        for (String id : new String[]{"info_bar", "img_avatar", "name", "logout_tip",
                "tv_level", "tv_uid", "guest_name", "switch_account",
                "privacy_settings", "tvNotificationCenter"}) {
            assertTrue("view_person_center_account.xml missing @" + id,
                    account.contains("@+id/" + id));
        }
        // info 钮 nextFocusDown 不得指向初态 GONE 的容器行。
        assertFalse("info buttons must not nextFocusDown to GONE container",
                account.contains("nextFocusDown=\"@id/container_favorite_v2\""));
        File pageAccount = repoFile("app/src/main/res/layout/page_account.xml");
        assertFalse("page_account.xml must be deleted", pageAccount.exists());
    }

    // ------------------------------------------------------------ 子视图吞点击回归

    private static int countOccurrences(String src, String needle) {
        int count = 0;
        int idx = 0;
        while ((idx = src.indexOf(needle, idx)) >= 0) {
            count++;
            idx += needle.length();
        }
        return count;
    }

    private static String segment(String src, String start, String end) {
        int s = src.indexOf(start);
        assertTrue("segment start missing: " + start, s >= 0);
        int e = end == null ? src.length() : src.indexOf(end, s + start.length());
        assertTrue("segment end missing after " + start + ": " + end, e > s);
        return src.substring(s, e);
    }

    /** 某 @+id 视图的 opening tag（属性全在起始标签内）。 */
    private static String openingTag(String xml, String id) {
        String marker = "@+id/" + id;
        int s = xml.indexOf(marker);
        assertTrue("layout missing @" + marker, s >= 0);
        int e = xml.indexOf('>', s);
        assertTrue("unterminated opening tag for @" + marker, e > s);
        return xml.substring(s, e);
    }

    private static void assertNonInteractiveChild(String tag, String id) {
        assertTrue(id + " child must not consume touch: " + tag,
                tag.contains("android:clickable=\"false\""));
        assertTrue(id + " child must not steal DPAD focus: " + tag,
                tag.contains("android:focusable=\"false\""));
        assertTrue(id + " child must not steal touch-mode focus: " + tag,
                tag.contains("android:focusableInTouchMode=\"false\""));
        assertTrue(id + " child must not long-click: " + tag,
                tag.contains("android:longClickable=\"false\""));
    }

    private static void assertFocusableRoot(String tag, String id) {
        assertTrue(id + " root must stay clickable for tap: " + tag,
                tag.contains("android:clickable=\"true\""));
        assertTrue(id + " root must stay focusable for DPAD: " + tag,
                tag.contains("android:focusable=\"true\""));
        assertTrue(id + " root must stay focusable in touch mode: " + tag,
                tag.contains("android:focusableInTouchMode=\"true\""));
    }

    @Test
    public void settingAndHistoryAdaptersForwardChildClicks() throws Exception {
        String src = readRepo("app/src/main/java/com/wintersold1er/bilitv/MineActivity.java");
        String helper = segment(src, "private static void bindForwardingClick",
                "private void loadData()");
        assertTrue("helper must bind root", helper.contains("root.setOnClickListener(listener)"));
        assertTrue("helper must recurse into descendants",
                helper.contains("forwardClickToDescendants(root, listener)"));
        assertTrue("helper must bind every descendant",
                helper.contains("child.setOnClickListener(listener)"));
        assertTrue("helper must keep descendants out of DPAD focus",
                helper.contains("child.setFocusable(false)")
                        && helper.contains("child.setFocusableInTouchMode(false)")
                        && helper.contains("child.setLongClickable(false)"));
        assertTrue("helper must recurse, not only direct children",
                helper.contains("forwardClickToDescendants(child, listener)"));
        assertTrue("helper must null-guard", helper.contains("root == null || listener == null"));

        String setting = segment(src, "private static final class SettingAdapter",
                "private static final class HistoryAdapter");
        assertTrue("setting adapter must forward title taps with the row code and uri",
                setting.contains("bindForwardingClick(holder.root, v -> onClick.accept(row.code, row.uri))"));
        assertFalse("setting adapter must not rely on root-only listener (title swallows tap)",
                setting.contains("holder.root.setOnClickListener"));

        String history = segment(src, "private static final class HistoryAdapter", null);
        assertTrue("history adapter must forward cover/title taps with the item",
                history.contains("bindForwardingClick(holder.root, v -> onClick.accept(item))"));
        assertFalse("history adapter must not rely on root-only listener (cover/title swallow tap)",
                history.contains("holder.root.setOnClickListener"));
    }

    @Test
    public void mineContainersForwardChildClicksViaHelper() throws Exception {
        String src = readRepo("app/src/main/java/com/wintersold1er/bilitv/MineActivity.java");
        for (String container : new String[]{"containerFavorite", "containerWatchLater",
                "containerHot", "clMyAsset"}) {
            assertTrue(container + " must forward child clicks",
                    src.contains("bindForwardingClick(" + container + ","));
            assertFalse(container + " must not rely on root-only listener",
                    src.contains(container + ".setOnClickListener"));
        }
    }

    @Test
    public void childViewsInMineLayoutsAreNonInteractive() throws Exception {
        String setting = readRepo("app/src/main/res/layout/item_setting.xml");
        assertFocusableRoot(openingTag(setting, "setting_item_root"), "setting_item_root");
        assertNonInteractiveChild(openingTag(setting, "setting_title"), "setting_title");

        String history = readRepo("app/src/main/res/layout/item_mine_history.xml");
        assertFocusableRoot(openingTag(history, "mine_history_root"), "mine_history_root");
        assertNonInteractiveChild(openingTag(history, "mine_history_cover"), "mine_history_cover");
        assertNonInteractiveChild(openingTag(history, "mine_history_title"), "mine_history_title");

        String mine = readRepo("app/src/main/res/layout/activity_mine.xml");
        for (String root : new String[]{"container_favorite_v2", "container_watch_later",
                "container_hot", "cl_my_asset"}) {
            assertFocusableRoot(openingTag(mine, root), root);
        }
        for (String child : new String[]{"favorite_title_v2", "favorite_description_v2",
                "watch_later_title", "watch_later_description", "hot_title", "hot_login",
                "hot_description", "tv_my_asset", "tvCouponCount", "ts_my_asset_desc"}) {
            assertNonInteractiveChild(openingTag(mine, child), child);
        }
    }

    private static void assertArrayEquals(int[] expected, int[] actual) {
        assertEquals(Arrays.toString(expected), Arrays.toString(actual));
    }
}
