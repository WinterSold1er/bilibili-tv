package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.reflect.TypeToken;

import org.junit.Test;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 官方 TV 反馈数据层纯逻辑单测（JVM，不触网/不依赖 Android 运行环境）：
 * URL/表单构造（含 null 省略、特殊字符编码）、官方派生口径 f0/g0/m0、
 * 生产 {@link BiliClient#parseEnvelopeResponse} 实际解析路径（成功/字段缺失/
 * 坏 JSON/错误码/data=null，含 JsonCallback 的 allowNullData=true 写端点口径）
 * 与 {@link BiliClient#validateTvFeedFeedbackArgs} 提交守卫、FeedbackModels
 * 字段映射。
 */
public class FeedbackDataTest {

    private static final Type FEED_LIST_TYPE =
            new TypeToken<Models.Envelope<FeedbackModels.FeedFeedbackData>>() {
            }.getType();
    private static final Type LIVE_LIST_TYPE =
            new TypeToken<Models.Envelope<FeedbackModels.LiveFeedbackData>>() {
            }.getType();
    private static final Type ADD_TYPE =
            new TypeToken<Models.Envelope<JsonElement>>() {
            }.getType();

    private static BiliClient.EnvelopeParseResult<FeedbackModels.FeedFeedbackData> parseFeed(
            String json) {
        return BiliClient.parseEnvelopeResponse(json, FEED_LIST_TYPE);
    }

    private static BiliClient.EnvelopeParseResult<FeedbackModels.LiveFeedbackData> parseLive(
            String json) {
        return BiliClient.parseEnvelopeResponse(json, LIVE_LIST_TYPE);
    }

    // ---- feed list URL ----

    @Test
    public void feedListUrl_ugcAidOnly_omitsNullSidEpid() {
        String url = BiliClient.buildTvFeedFeedbackListUrl("AK123", 42L, null, null, null);
        assertEquals("https://api.bilibili.com/x/tv/feed/feedback/list"
                + "?access_key=AK123&aid=42", url);
    }

    @Test
    public void feedListUrl_pgcAllParams_inOfficialOrder() {
        String url = BiliClient.buildTvFeedFeedbackListUrl("AK", 1L, 2L, 3L, "pgc");
        assertEquals("https://api.bilibili.com/x/tv/feed/feedback/list"
                + "?access_key=AK&aid=1&sid=2&epid=3&business=pgc", url);
    }

    @Test
    public void feedListUrl_nullAccessKeyOmitted_andSpecialCharsEncoded() {
        String url = BiliClient.buildTvFeedFeedbackListUrl(null, null, 9L, null, "a&b=c d");
        assertEquals("https://api.bilibili.com/x/tv/feed/feedback/list"
                + "?sid=9&business=a%26b%3Dc+d", url);
    }

    @Test
    public void feedListUrl_allNull_keepsBarePath() {
        assertEquals("https://api.bilibili.com/x/tv/feed/feedback/list?",
                BiliClient.buildTvFeedFeedbackListUrl(null, null, null, null, null));
    }

    // ---- feed submit form ----

    @Test
    public void feedForm_officialFieldOrderAndStringifiedValues() {
        Map<String, String> form = BiliClient.buildTvFeedFeedbackForm(
                11L, 22L, 33L, 44L, 1, 55L, "AK", 66, "77", 2, "from", "spm", 0);
        assertEquals(Arrays.asList("aid", "cid", "sid", "epid", "ep_type", "upid",
                "access_key", "type_id", "content", "scene", "from_spmid", "spmid",
                "is_ad"), new ArrayList<String>(form.keySet()));
        assertEquals("11", form.get("aid"));
        assertEquals("22", form.get("cid"));
        assertEquals("33", form.get("sid"));
        assertEquals("44", form.get("epid"));
        assertEquals("1", form.get("ep_type"));
        assertEquals("55", form.get("upid"));
        assertEquals("AK", form.get("access_key"));
        assertEquals("66", form.get("type_id"));
        assertEquals("77", form.get("content"));
        assertEquals("2", form.get("scene"));
        assertEquals("from", form.get("from_spmid"));
        assertEquals("spm", form.get("spmid"));
        assertEquals("0", form.get("is_ad"));
    }

    @Test
    public void feedForm_nullStringsBecomeEmpty() {
        Map<String, String> form = BiliClient.buildTvFeedFeedbackForm(
                0L, 0L, 0L, 0L, 2, 0L, null, 0, null, 3, null, null, 0);
        assertEquals("", form.get("access_key"));
        assertEquals("", form.get("content"));
        assertEquals("", form.get("from_spmid"));
        assertEquals("", form.get("spmid"));
        assertEquals("0", form.get("aid"));
    }

    // ---- official derivations f0/g0/m0 ----

    @Test
    public void deriveEpType_matchesF0() {
        assertEquals(1, BiliClient.deriveFeedEpType(9));
        assertEquals(3, BiliClient.deriveFeedEpType(7));
        assertEquals(2, BiliClient.deriveFeedEpType(1));
        assertEquals(2, BiliClient.deriveFeedEpType(0));
        assertEquals(2, BiliClient.deriveFeedEpType(5));
        assertEquals(2, BiliClient.deriveFeedEpType(null));
    }

    @Test
    public void deriveScene_matchesG0() {
        assertEquals(1, BiliClient.deriveFeedScene("ott-platform.ott-recommend.0.0"));
        assertEquals(2, BiliClient.deriveFeedScene("ott-platform.ott-recommend.1.2"));
        assertEquals(4, BiliClient.deriveFeedScene("ott-platform.ott-update-recommand"));
        assertEquals(3, BiliClient.deriveFeedScene("ott-platform.other"));
        assertEquals(3, BiliClient.deriveFeedScene(""));
        assertEquals(3, BiliClient.deriveFeedScene(null));
    }

    @Test
    public void deriveIsAd_matchesM0() {
        assertEquals(1, BiliClient.deriveFeedIsAd(true));
        assertEquals(0, BiliClient.deriveFeedIsAd(false));
    }

    // ---- live list URL / submit form ----

    @Test
    public void liveListUrl_officialOrder_andNullUpMidEmpty() {
        assertEquals("https://api.bilibili.com/x/tv/live/feedback/list"
                        + "?access_key=AK&room_id=123&up_mid=456",
                BiliClient.buildTvLiveFeedbackListUrl("AK", 123L, "456"));
        assertEquals("https://api.bilibili.com/x/tv/live/feedback/list"
                        + "?access_key=&room_id=1&up_mid=",
                BiliClient.buildTvLiveFeedbackListUrl(null, 1L, null));
    }

    @Test
    public void liveListUrl_upMidSpecialCharsEncoded() {
        String url = BiliClient.buildTvLiveFeedbackListUrl("A K", 7L, "x&y");
        assertTrue(url.contains("access_key=A+K"));
        assertTrue(url.contains("up_mid=x%26y"));
    }

    @Test
    public void liveForm_officialFieldOrder_reasonVerbatim() {
        Map<String, String> form = BiliClient.buildTvLiveFeedbackForm("AK", 9L, "88", "涉黄涉暴");
        assertEquals(Arrays.asList("access_key", "room_id", "up_mid", "reason"),
                new ArrayList<String>(form.keySet()));
        assertEquals("9", form.get("room_id"));
        assertEquals("88", form.get("up_mid"));
        assertEquals("涉黄涉暴", form.get("reason"));
        assertEquals("", BiliClient.buildTvLiveFeedbackForm(null, 1L, null, null).get("reason"));
    }

    // ---- response parsing via production path ----

    @Test
    public void parseFeedList_successMapsSerializedNames() {
        String json = "{\"code\":0,\"message\":\"0\",\"data\":{\"list\":["
                + "{\"id\":66,\"type\":\"内容\",\"sub_title\":\"副标题\",\"content\":["
                + "{\"id\":77,\"content\":\"广告\"},{\"id\":78,\"content\":\"不感兴趣\"}]},"
                + "{\"id\":67,\"type\":\"其他\",\"content\":null}],"
                + "\"teenager_mode_entry\":{\"button_text\":\"青少年模式\",\"show\":true,"
                + "\"title\":\"青少年\",\"jump_schema\":\"yst://teen\","
                + "\"infos\":[{\"icon\":\"i.png\",\"text\":\"开启\"}]},"
                + "\"kid_blacklist_entry\":{\"aid\":1}}}";
        BiliClient.EnvelopeParseResult<FeedbackModels.FeedFeedbackData> r = parseFeed(json);
        assertTrue("error=" + r.error, r.isSuccess());
        assertNotNull(r.data);
        assertEquals(2, r.data.list.size());
        FeedbackModels.FeedFeedbackGroup g = r.data.list.get(0);
        assertEquals(66, g.id);
        assertEquals("内容", g.type);
        assertEquals("副标题", g.subTitle);
        assertEquals(2, g.content.size());
        assertEquals(77, g.content.get(0).id);
        assertEquals("广告", g.content.get(0).content);
        assertNull(r.data.list.get(1).content);
        assertNotNull(r.data.teenEntry);
        assertEquals("青少年模式", r.data.teenEntry.buttonText);
        assertTrue(r.data.teenEntry.show);
        assertEquals(1, r.data.teenEntry.infos.size());
        assertEquals("开启", r.data.teenEntry.infos.get(0).text);
        assertNotNull(r.data.kidBlacklistEntry);
        assertEquals(1, r.data.kidBlacklistEntry.getAsJsonObject().get("aid").getAsInt());
    }

    @Test
    public void parseFeedList_missingFields_stillSuccessWithNulls() {
        BiliClient.EnvelopeParseResult<FeedbackModels.FeedFeedbackData> r =
                parseFeed("{\"code\":0,\"message\":\"0\",\"data\":{}}");
        assertTrue("error=" + r.error, r.isSuccess());
        assertNotNull(r.data);
        assertNull(r.data.list);
        assertNull(r.data.teenEntry);
        assertNull(r.data.kidBlacklistEntry);
    }

    @Test
    public void parseFeedList_errorCode_badJson_nullData_nullText() {
        BiliClient.EnvelopeParseResult<FeedbackModels.FeedFeedbackData> err =
                parseFeed("{\"code\":-101,\"message\":\"账号未登录\",\"data\":null}");
        assertFalse(err.isSuccess());
        assertNull(err.data);
        assertTrue(err.error.contains("-101"));
        assertTrue(err.error.contains("账号未登录"));

        assertFalse(parseFeed("{not json").isSuccess());
        assertTrue(parseFeed("{not json").error.contains("解析失败"));

        BiliClient.EnvelopeParseResult<FeedbackModels.FeedFeedbackData> noData =
                parseFeed("{\"code\":0,\"message\":\"0\"}");
        assertFalse(noData.isSuccess());
        assertTrue(noData.error.contains("数据为空"));

        assertFalse(parseFeed(null).isSuccess());
    }

    @Test
    public void parseLiveList_successMapsContents() {
        String json = "{\"code\":0,\"message\":\"0\",\"data\":{\"title\":\"举报\","
                + "\"sub_title\":\"请选择举报原因\","
                + "\"contents\":[\"涉黄\",\"涉暴\",\"其他\"]}}";
        BiliClient.EnvelopeParseResult<FeedbackModels.LiveFeedbackData> r = parseLive(json);
        assertTrue("error=" + r.error, r.isSuccess());
        assertEquals("举报", r.data.title);
        assertEquals("请选择举报原因", r.data.subTitle);
        assertEquals(Arrays.asList("涉黄", "涉暴", "其他"), r.data.contents);
    }

    @Test
    public void parseLiveList_missingContents_nullAndErrorCode() {
        BiliClient.EnvelopeParseResult<FeedbackModels.LiveFeedbackData> r =
                parseLive("{\"code\":0,\"message\":\"0\",\"data\":{\"title\":\"举报\"}}");
        assertTrue("error=" + r.error, r.isSuccess());
        assertNull(r.data.contents);
        assertNull(r.data.subTitle);
        assertEquals("举报", r.data.title);

        BiliClient.EnvelopeParseResult<FeedbackModels.LiveFeedbackData> err =
                parseLive("{\"code\":-400,\"message\":\"bad request\",\"data\":null}");
        assertFalse(err.isSuccess());
        assertTrue(err.error.contains("-400"));
    }

    @Test
    public void parseAdd_successWithAndWithoutData() {
        BiliClient.EnvelopeParseResult<JsonElement> withData =
                BiliClient.parseEnvelopeResponse("{\"code\":0,\"message\":\"0\",\"data\":{}}",
                        ADD_TYPE);
        assertTrue("error=" + withData.error, withData.isSuccess());
        assertNotNull(withData.data);

        // 生产 postTvForm 经 JsonCallback(allowNullData=true) 走三参重载：
        // code==0 且无 data 字段 / data:null 亦成功，回调收 null 数据。
        BiliClient.EnvelopeParseResult<JsonElement> missingData =
                BiliClient.parseEnvelopeResponse("{\"code\":0,\"message\":\"0\"}",
                        ADD_TYPE, true);
        assertTrue("error=" + missingData.error, missingData.isSuccess());
        assertNull(missingData.data);

        BiliClient.EnvelopeParseResult<JsonElement> nullData =
                BiliClient.parseEnvelopeResponse("{\"code\":0,\"message\":\"0\",\"data\":null}",
                        ADD_TYPE, true);
        assertTrue("error=" + nullData.error, nullData.isSuccess());
        // Gson 对显式 data:null 反序列化为 JsonNull（非 Java null），与缺失字段
        // 的 Java null 区分；两者在 allowNullData=true 下均判成功。
        assertNotNull(nullData.data);
        assertTrue(nullData.data.isJsonNull());

        // 同一无 data 响应在 getTv/get() 口径（allowNullData=false）仍报错，
        // 证明开关真实区分两类端点而非一刀切放行。
        BiliClient.EnvelopeParseResult<JsonElement> strict =
                BiliClient.parseEnvelopeResponse("{\"code\":0,\"message\":\"0\"}",
                        ADD_TYPE, false);
        assertFalse(strict.isSuccess());
        assertTrue(strict.error.contains("数据为空"));

        // allowNullData=true 不豁免错误码与坏 JSON。
        BiliClient.EnvelopeParseResult<JsonElement> errCode =
                BiliClient.parseEnvelopeResponse(
                        "{\"code\":-101,\"message\":\"账号未登录\"}", ADD_TYPE, true);
        assertFalse(errCode.isSuccess());
        assertTrue(errCode.error.contains("-101"));
        BiliClient.EnvelopeParseResult<JsonElement> badJson =
                BiliClient.parseEnvelopeResponse("garbage", ADD_TYPE, true);
        assertFalse(badJson.isSuccess());
        assertTrue(badJson.error.contains("解析失败"));

        // PgcEnvelope（result 键）归一后无 result 时同样按 allowNullData 判定。
        Type pgcAddType = new TypeToken<Models.PgcEnvelope<JsonElement>>() {
        }.getType();
        BiliClient.EnvelopeParseResult<JsonElement> pgcOk =
                BiliClient.parseEnvelopeResponse("{\"code\":0,\"message\":\"0\"}",
                        pgcAddType, true);
        assertTrue("error=" + pgcOk.error, pgcOk.isSuccess());
        assertNull(pgcOk.data);
        assertFalse(BiliClient.parseEnvelopeResponse("{\"code\":0,\"message\":\"0\"}",
                pgcAddType, false).isSuccess());
    }

    @Test
    public void validateTvFeedFeedbackArgs_rejectsBadTypeIdAndBlankContent() {
        // submitTvFeedFeedback 在取凭据/发请求前调用本助手：非法输入直接
        // onError，不下发 content="" 的请求（与 submitTvLiveFeedback 对称）。
        assertEquals("缺少反馈类型", BiliClient.validateTvFeedFeedbackArgs(0, "77"));
        assertEquals("缺少反馈类型", BiliClient.validateTvFeedFeedbackArgs(-3, "77"));
        assertEquals("缺少反馈内容", BiliClient.validateTvFeedFeedbackArgs(66, null));
        assertEquals("缺少反馈内容", BiliClient.validateTvFeedFeedbackArgs(66, ""));
        assertEquals("缺少反馈内容", BiliClient.validateTvFeedFeedbackArgs(66, "   "));
        // typeId 优先于 content 判定（先判分组再判选项）。
        assertEquals("缺少反馈类型", BiliClient.validateTvFeedFeedbackArgs(0, null));
        assertNull(BiliClient.validateTvFeedFeedbackArgs(66, "77"));
        // 仅按 trim 判空：带空白的非空选项 id 原样放行（不改写 content）。
        assertNull(BiliClient.validateTvFeedFeedbackArgs(66, " 77 "));
    }

    @Test
    public void redactAccessKey_masksFeedbackUrls() {
        String url = BiliClient.buildTvFeedFeedbackListUrl("SECRET-KEY", 1L, null, null, null);
        assertTrue(url.contains("SECRET-KEY"));
        assertFalse(BiliClient.redactAccessKey(url).contains("SECRET-KEY"));
        assertTrue(BiliClient.redactAccessKey(url).contains("access_key=***"));
        String live = BiliClient.buildTvLiveFeedbackListUrl("SECRET-KEY", 1L, "2");
        assertFalse(BiliClient.redactAccessKey(live).contains("SECRET-KEY"));
        // get() 通道 URL（access_key 在中间参数）脱敏且保留后续参数。
        String midQuery = "https://api.bilibili.com/x/tv/search/v2?keyword=x"
                + "&access_key=SECRET-KEY&sug_index=1";
        String redacted = BiliClient.redactAccessKey(midQuery);
        assertFalse(redacted.contains("SECRET-KEY"));
        assertTrue(redacted.contains("access_key=***"));
        assertTrue(redacted.contains("&sug_index=1"));
    }

    @Test
    public void models_typeDefaultMatchesOfficialEmptyStringInit() {
        // 官方 FeedBack/LiveFeedBackRes 构造器默认 type/title 为 ""；Gson 缺失时
        // 字段初始化器同样保留 ""（而非 null），UI 可直接展示。
        FeedbackModels.FeedFeedbackGroup g = new FeedbackModels.FeedFeedbackGroup();
        assertEquals("", g.type);
        assertEquals("", new FeedbackModels.LiveFeedbackData().title);
        List<FeedbackModels.FeedFeedbackGroup> groups =
                new ArrayList<FeedbackModels.FeedFeedbackGroup>();
        groups.add(g);
        assertEquals(1, groups.size());
    }
}
