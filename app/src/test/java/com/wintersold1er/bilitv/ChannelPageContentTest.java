package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.google.gson.reflect.TypeToken;

import org.junit.Test;

import java.lang.reflect.Type;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 频道页官方接口纯逻辑单测（JVM，不触网/不依赖 Android 运行环境）：
 * <ul>
 *   <li>{@link BiliClient#parseEnvelopeResponse}——生产 getTv 实际调用的响应信封
 *       解析（与 {@link BiliClient#mapChannelGroups}/{@link BiliClient#mapChannelContent}
 *       组合覆盖 fetchChannelGroups/fetchChannelContent 生产路径；错误码/坏 JSON/
 *       data=null 边界）；</li>
 *   <li>{@link BiliClient#mapChannelContent} / {@link BiliClient#toChannelVideoCard}——
 *       AutoPlayCard→VideoCard 映射（含 card_id 保留、字段兜底、脏项跳过、页内去重）；</li>
 *   <li>{@link BiliClient#filterUniqueChannelCards}——跨页 cardId/bvid 去重；</li>
 *   <li>{@link BiliClient#extractChannelBvid}——short_link_v2/direct bvid 提取边界；</li>
 *   <li>官方参数 URL 构造与行卡 346x92（封面 145x82 / 文本列 190x82）设计 px →
 *       dp → ScaledLayout 物理 px 换算（density 固定 1.5；5558 scale=1.25）。</li>
 * </ul>
 */
public class ChannelPageContentTest {

    private static final Type GROUP_ENVELOPE_TYPE =
            new TypeToken<Models.Envelope<BiliClient.ChannelGroupData>>() {
            }.getType();
    private static final Type CONTENT_ENVELOPE_TYPE =
            new TypeToken<Models.Envelope<BiliClient.ChannelContentData>>() {
            }.getType();

    private static String envelope(int code, String dataJson) {
        return "{\"code\":" + code + ",\"message\":\"OK\",\"ttl\":1,\"data\":" + dataJson + "}";
    }

    private static String card(long cardId, long cid, long duration, long view,
                               String shortLink, String title, String cover,
                               String upName, long upMid) {
        return "{"
                + "\"card_type\":1,"
                + "\"card_id\":" + cardId + ","
                + "\"title\":\"" + title + "\","
                + "\"horizontal_url\":\"" + cover + "\","
                + "\"uploader\":{\"up_name\":\"" + upName + "\",\"up_mid\":" + upMid + "},"
                + "\"auto_play\":{\"cid_list\":[{\"video_id\":" + cid
                + ",\"duration\":" + duration + "}]},"
                + "\"ugc_ext\":{\"duration\":" + duration
                + ",\"archive_view_int\":" + view
                + ",\"meta_common_ugc_info\":{\"cid\":" + cid
                + ",\"short_link_v2\":\"" + shortLink + "\","
                + "\"owner\":{\"mid\":" + upMid + ",\"name\":\"" + upName + "\"},"
                + "\"stat\":{\"view\":" + view + ",\"danmaku\":0}}}"
                + "}";
    }

    private static String cardWithoutBvid(long cardId, String title, String cover) {
        return "{\"card_type\":1,\"card_id\":" + cardId + ",\"title\":\"" + title
                + "\",\"horizontal_url\":\"" + cover + "\"}";
    }

    private static Models.VideoCard cidOnlyCard(long cid, String title) {
        Models.VideoCard card = new Models.VideoCard();
        card.cid = cid;
        card.title = title;
        card.pic = "https://i/" + cid + ".jpg";
        return card;
    }

    private static Models.VideoCard titlePicCard(String title, String pic) {
        Models.VideoCard card = new Models.VideoCard();
        card.title = title;
        card.pic = pic;
        return card;
    }

    private static BiliClient.EnvelopeParseResult<BiliClient.ChannelGroupData>
    parseGroupsResponse(String json) {
        return BiliClient.parseEnvelopeResponse(json, GROUP_ENVELOPE_TYPE);
    }

    private static BiliClient.EnvelopeParseResult<BiliClient.ChannelContentData>
    parseContentResponse(String json) {
        return BiliClient.parseEnvelopeResponse(json, CONTENT_ENVELOPE_TYPE);
    }

    private static List<Models.VideoCard> contentItems(String json) {
        BiliClient.EnvelopeParseResult<BiliClient.ChannelContentData> parsed =
                parseContentResponse(json);
        assertTrue(parsed.isSuccess());
        assertNotNull(parsed.data);
        return BiliClient.mapChannelContent(parsed.data).items;
    }

    private static void assertParseFailure(String json, String expectedError) {
        BiliClient.EnvelopeParseResult<?> groups = parseGroupsResponse(json);
        assertFalse(groups.isSuccess());
        assertNull(groups.data);
        assertEquals(expectedError, groups.error);

        BiliClient.EnvelopeParseResult<?> content = parseContentResponse(json);
        assertFalse(content.isSuccess());
        assertNull(content.data);
        assertEquals(expectedError, content.error);
    }

    // ---------------------------------------------------------------- 分组列表解析

    private static final String GROUPS_DATA = "{\"channel_list\":["
            + "{\"id\":242,\"title\":\"搞笑\",\"cover\":\"\",\"color_img\":\"\",\"aid\":0,\"type\":0},"
            + "{\"id\":241,\"title\": \" 游戏 \",\"cover\":\"c\",\"color_img\":\"ci\",\"aid\":1,\"type\":0},"
            + "{\"id\":\"\",\"title\":\"无效id\"},"
            + "{\"id\":999,\"title\":\"\"},"
            + "null"
            + "],\"pn\":1,\"ps\":40,\"total\":21}";

    @Test
    public void groupsProductionParseReadsNumericIdsAndFiltersInvalidItems() {
        BiliClient.EnvelopeParseResult<BiliClient.ChannelGroupData> parsed =
                parseGroupsResponse(envelope(0, GROUPS_DATA));
        assertTrue(parsed.isSuccess());
        assertNull(parsed.error);
        assertNotNull(parsed.data);

        List<BiliClient.ChannelGroup> groups = BiliClient.mapChannelGroups(parsed.data);
        assertNotNull(groups);
        assertEquals(2, groups.size());
        assertEquals("242", groups.get(0).id);
        assertEquals("搞笑", groups.get(0).title);
        assertEquals("241", groups.get(1).id);
        assertEquals("游戏", groups.get(1).title);
        assertEquals("c", groups.get(1).cover);
        assertEquals("ci", groups.get(1).colorImg);
    }

    @Test
    public void groupsNullChannelListIsSuccessWithEmptyList() {
        BiliClient.EnvelopeParseResult<BiliClient.ChannelGroupData> parsed =
                parseGroupsResponse(envelope(0,
                        "{\"channel_list\":null,\"pn\":2,\"ps\":40,\"total\":21}"));
        assertTrue(parsed.isSuccess());
        assertNotNull(parsed.data);
        List<BiliClient.ChannelGroup> groups = BiliClient.mapChannelGroups(parsed.data);
        assertNotNull(groups);
        assertTrue(groups.isEmpty());
    }

    @Test
    public void productionEnvelopeParserRejectsErrorCodeMalformedAndNullData() {
        assertParseFailure(null, "响应解析为空");
        assertParseFailure("", "响应解析为空");
        assertParseFailure("not a json{{{", "响应解析失败");
        assertParseFailure("{\"code\":-404,\"message\":\"-404\",\"data\":null}",
                "接口返回 code=-404 -404");
        assertParseFailure("{\"code\":0,\"data\":null}", "接口数据为空");
        assertParseFailure("{\"code\":0}", "接口数据为空");
    }

    @Test
    public void productionEnvelopeParserRejectsMismatchedDataShape() {
        // 分组接口收到数组 data（结构不匹配）：Gson 抛 JsonSyntaxException → 生产错误原因
        BiliClient.EnvelopeParseResult<BiliClient.ChannelGroupData> parsed =
                parseGroupsResponse(envelope(0, "[]"));
        assertFalse(parsed.isSuccess());
        assertNull(parsed.data);
        assertEquals("响应解析失败", parsed.error);
    }

    // ---------------------------------------------------------------- 频道内容解析/映射

    @Test
    public void contentProductionParseMapsAutoPlayCardToVideoCardAndPreservesCardId() {
        String data = "{\"items\":["
                + card(117796021211288L, 44504321710L, 3046, 33028,
                "https://b23.tv/BV143mDz9E32", "标题A", "https://i1.hdslb.com/a.jpg",
                "龙岛孤宝", 3493259159152564L)
                + "],\"has_more\":true,\"offset\":10}";
        BiliClient.EnvelopeParseResult<BiliClient.ChannelContentData> parsed =
                parseContentResponse(envelope(0, data));
        assertTrue(parsed.isSuccess());
        assertNotNull(parsed.data);
        BiliClient.ChannelFeedPage page = BiliClient.mapChannelContent(parsed.data);
        assertNotNull(page);
        assertTrue(page.hasMore);
        assertEquals(1, page.items.size());
        Models.VideoCard v = page.items.get(0);
        assertTrue(v instanceof BiliClient.ChannelVideoCard);
        assertEquals(117796021211288L, ((BiliClient.ChannelVideoCard) v).cardId);
        assertEquals("BV143mDz9E32", v.bvid);
        assertEquals(44504321710L, v.cid);
        assertEquals("标题A", v.title);
        assertEquals("https://i1.hdslb.com/a.jpg", v.pic);
        assertEquals(3046L, v.duration);
        assertEquals("龙岛孤宝", v.owner.name);
        assertEquals(3493259159152564L, v.owner.mid);
        assertEquals(33028L, v.stat.view);
    }

    @Test
    public void contentProductionParseFallsBackToNestedFieldsAndMetaBvid() {
        String json = "{\"items\":[{"
                + "\"card_type\":1,\"card_id\":42,\"title\":\"\",\"horizontal_url\":\"\","
                + "\"uploader\":{\"up_name\":\"\",\"up_mid\":0},"
                + "\"auto_play\":{\"cid_list\":[{\"video_id\":555,\"duration\":88}]},"
                + "\"ugc_ext\":{\"duration\":0,\"archive_view_int\":0,"
                + "\"meta_common_ugc_info\":{\"bvid\":\"BV1a2b3c4d5e\","
                + "\"pic\":\"https://i0/meta.jpg\",\"title\":\"折叠标题\","
                + "\"cid\":444,\"duration\":77,"
                + "\"owner\":{\"mid\":7,\"name\":\"UP\"},"
                + "\"stat\":{\"view\":123,\"danmaku\":1}}}"
                + "}],\"has_more\":false}";
        List<Models.VideoCard> items = contentItems(envelope(0, json));
        assertEquals(1, items.size());
        Models.VideoCard v = items.get(0);
        assertEquals(42L, ((BiliClient.ChannelVideoCard) v).cardId);
        assertEquals("BV1a2b3c4d5e", v.bvid);
        assertEquals("折叠标题", v.title);
        assertEquals("https://i0/meta.jpg", v.pic);
        assertEquals(555L, v.cid);
        assertEquals(88L, v.duration);
        assertEquals("UP", v.owner.name);
        assertEquals(7L, v.owner.mid);
        assertEquals(123L, v.stat.view);
    }

    @Test
    public void contentParseDropsEmptyCardsButKeepsCardWithoutBvid() {
        String json = "{\"items\":[{},"
                + cardWithoutBvid(1L, "无bvid卡", "https://i/x.jpg")
                + "],\"has_more\":true}";
        List<Models.VideoCard> items = contentItems(envelope(0, json));
        assertEquals(1, items.size());
        Models.VideoCard v = items.get(0);
        assertEquals(1L, ((BiliClient.ChannelVideoCard) v).cardId);
        assertEquals("无bvid卡", v.title);
        assertEquals("https://i/x.jpg", v.pic);
        assertNull(v.bvid);
        assertNull(v.owner);
        assertNull(v.stat);
    }

    @Test
    public void contentParseEmptyItemsYieldsEmptyPage() {
        BiliClient.EnvelopeParseResult<BiliClient.ChannelContentData> parsed =
                parseContentResponse(envelope(0, "{\"items\":[],\"has_more\":false}"));
        assertTrue(parsed.isSuccess());
        BiliClient.ChannelFeedPage page = BiliClient.mapChannelContent(parsed.data);
        assertNotNull(page);
        assertTrue(page.items.isEmpty());
        assertFalse(page.hasMore);
    }

    @Test
    public void contentProductionParseDeduplicatesRepeatedCardsWithinPage() {
        String json = "{\"items\":["
                + card(100L, 10L, 60, 100, "https://b23.tv/BV1aaaaaaaaa",
                "同bvid", "https://i/a.jpg", "UP", 1L) + ","
                // 同 bvid（不同 card_id）：仍按 bvid 去重
                + card(101L, 11L, 60, 100, "https://b23.tv/BV1aaaaaaaaa",
                "同bvid-重复", "https://i/a.jpg", "UP", 1L) + ","
                + cardWithoutBvid(777L, "无bvid卡", "https://i/x.jpg") + ","
                + cardWithoutBvid(777L, "无bvid卡-重复", "https://i/x.jpg")
                + "],\"has_more\":true}";
        List<Models.VideoCard> items = contentItems(envelope(0, json));
        assertEquals(2, items.size());
        assertEquals("同bvid", items.get(0).title);
        assertEquals(100L, ((BiliClient.ChannelVideoCard) items.get(0)).cardId);
        assertEquals("无bvid卡", items.get(1).title);
        assertEquals(777L, ((BiliClient.ChannelVideoCard) items.get(1)).cardId);
    }

    @Test
    public void crossPageDedupFiltersOverlappingCardIdsAndBvids() {
        String page1Json = "{\"items\":["
                + card(100L, 10L, 60, 100, "https://b23.tv/BV1aaaaaaaaa",
                "标题A", "https://i/a.jpg", "UP", 1L) + ","
                + card(200L, 20L, 70, 200, "https://b23.tv/BV1bbbbbbbbb",
                "标题B", "https://i/b.jpg", "UP", 1L)
                + "],\"has_more\":true}";
        // 第二页重叠：A 同 bvid+cardId；B 同 cardId 但无 bvid（cardId 键命中）
        String page2Json = "{\"items\":["
                + card(100L, 10L, 60, 100, "https://b23.tv/BV1aaaaaaaaa",
                "标题A-重复", "https://i/a.jpg", "UP", 1L) + ","
                + cardWithoutBvid(200L, "标题B-重复", "https://i/b.jpg") + ","
                + card(300L, 30L, 80, 300, "https://b23.tv/BV1ccccccccc",
                "标题C", "https://i/c.jpg", "UP", 1L)
                + "],\"has_more\":false}";

        List<Models.VideoCard> page1 = contentItems(envelope(0, page1Json));
        List<Models.VideoCard> page2 = contentItems(envelope(0, page2Json));
        assertEquals(2, page1.size());
        assertEquals(3, page2.size()); // 页内键不同（A 有 bvid / B 无 bvid）均保留

        Set<String> seen = new HashSet<>();
        List<Models.VideoCard> first = BiliClient.filterUniqueChannelCards(page1, seen);
        assertEquals(2, first.size());
        List<Models.VideoCard> second = BiliClient.filterUniqueChannelCards(page2, seen);
        assertEquals(1, second.size());
        assertEquals("标题C", second.get(0).title);
        assertEquals(300L, ((BiliClient.ChannelVideoCard) second.get(0)).cardId);
    }

    @Test
    public void channelCardKeysFallsBackToCidThenTitlePic() {
        // null / 空卡 / 全空白字段：无可用退化键
        assertTrue(BiliClient.channelCardKeys(null).isEmpty());
        assertTrue(BiliClient.channelCardKeys(new Models.VideoCard()).isEmpty());
        Models.VideoCard blank = new Models.VideoCard();
        blank.bvid = "   ";
        blank.title = "   ";
        blank.pic = "  ";
        assertTrue(BiliClient.channelCardKeys(blank).isEmpty());

        // cid-only 退化键：空白 bvid 不计，且 cid 命中后不再生成 title+pic 键
        Models.VideoCard cidOnly = new Models.VideoCard();
        cidOnly.bvid = "   ";
        cidOnly.cid = 44504321710L;
        cidOnly.title = "标题";
        cidOnly.pic = "https://i/x.jpg";
        Set<String> cidKeys = BiliClient.channelCardKeys(cidOnly);
        assertEquals(Collections.singleton("cid:44504321710"), cidKeys);

        // 无 cid/bvid 时退化 title+pic（两端 trim 归一）
        Models.VideoCard tp = new Models.VideoCard();
        tp.title = " 标题A ";
        tp.pic = " https://i/a.jpg ";
        assertEquals(Collections.singleton("tp:标题A\u0000https://i/a.jpg"),
                BiliClient.channelCardKeys(tp));

        // 单边缺失：仅 pic / 仅 title 各自形成退化键
        assertEquals(Collections.singleton("tp:\u0000https://i/p.jpg"),
                BiliClient.channelCardKeys(titlePicCard(null, " https://i/p.jpg ")));
        assertEquals(Collections.singleton("tp:仅标题\u0000"),
                BiliClient.channelCardKeys(titlePicCard(" 仅标题 ", null)));

        // ChannelVideoCard.cardId=0 不产 card 键 → 继续退化 cid
        BiliClient.ChannelVideoCard zeroCardId = new BiliClient.ChannelVideoCard();
        zeroCardId.cardId = 0L;
        zeroCardId.cid = 88L;
        assertEquals(Collections.singleton("cid:88"),
                BiliClient.channelCardKeys(zeroCardId));

        // 优先级：cardId / bvid 命中时不追加 cid/tp 退化键
        BiliClient.ChannelVideoCard full = new BiliClient.ChannelVideoCard();
        full.cardId = 7L;
        full.bvid = " BV1aaaaaaaaa ";
        full.cid = 99L;
        full.title = "标题";
        full.pic = "https://i/x.jpg";
        Set<String> fullKeys = BiliClient.channelCardKeys(full);
        assertEquals(2, fullKeys.size());
        assertTrue(fullKeys.contains("card:7"));
        assertTrue(fullKeys.contains("bvid:BV1aaaaaaaaa"));
    }

    @Test
    public void filterUniqueChannelCardsDeduplicatesCidOnlyFallbackKeysAndPreservesOrder() {
        Models.VideoCard a = cidOnlyCard(101L, "CID-A");
        Models.VideoCard b = cidOnlyCard(102L, "CID-B");
        Models.VideoCard dupA = cidOnlyCard(101L, "CID-A-重复");
        Models.VideoCard c = cidOnlyCard(103L, "CID-C");

        Set<String> seen = new HashSet<>();
        List<Models.VideoCard> first = BiliClient.filterUniqueChannelCards(
                Arrays.asList(a, null, b, dupA, c), seen);
        assertEquals(3, first.size());
        assertSame(a, first.get(0));
        assertSame(b, first.get(1));
        assertSame(c, first.get(2));
        assertEquals(new HashSet<>(Arrays.asList("cid:101", "cid:102", "cid:103")),
                seen);

        // 跨页：同 cid 重复卡片被过滤，新 cid 保留且顺序不变
        Models.VideoCard dupB = cidOnlyCard(102L, "CID-B-重复");
        Models.VideoCard d = cidOnlyCard(104L, "CID-D");
        List<Models.VideoCard> second = BiliClient.filterUniqueChannelCards(
                Arrays.asList(dupB, d), seen);
        assertEquals(1, second.size());
        assertSame(d, second.get(0));
        assertTrue(seen.contains("cid:104"));
    }

    @Test
    public void filterUniqueChannelCardsDeduplicatesTitlePicFallbackKeysAndPreservesOrder() {
        Models.VideoCard a = titlePicCard("标题A", "https://i/a.jpg");
        Models.VideoCard b = titlePicCard("标题B", "https://i/b.jpg");
        // 空白差异经 trim 归一化为同键 → 重复被丢弃
        Models.VideoCard dupA = titlePicCard(" 标题A ", " https://i/a.jpg ");
        // 同标题不同 pic：键不同 → 保留
        Models.VideoCard sameTitleOtherPic = titlePicCard("标题A", "https://i/a2.jpg");
        // 仅 pic / 仅 title 退化键各自独立；null 与空串 title 归一为同键去重
        Models.VideoCard picOnly = titlePicCard(null, "https://i/p.jpg");
        Models.VideoCard picOnlyDup = titlePicCard("", "https://i/p.jpg");
        Models.VideoCard titleOnly = titlePicCard("仅标题", null);

        Set<String> seen = new HashSet<>();
        List<Models.VideoCard> out = BiliClient.filterUniqueChannelCards(
                Arrays.asList(a, b, dupA, sameTitleOtherPic, picOnly, picOnlyDup,
                        titleOnly, null), seen);
        assertEquals(5, out.size());
        assertSame(a, out.get(0));
        assertSame(b, out.get(1));
        assertSame(sameTitleOtherPic, out.get(2));
        assertSame(picOnly, out.get(3));
        assertSame(titleOnly, out.get(4));
        assertEquals(5, seen.size());
        assertTrue(seen.contains("tp:标题A\u0000https://i/a.jpg"));
        assertTrue(seen.contains("tp:标题B\u0000https://i/b.jpg"));
        assertTrue(seen.contains("tp:标题A\u0000https://i/a2.jpg"));
        assertTrue(seen.contains("tp:\u0000https://i/p.jpg"));
        assertTrue(seen.contains("tp:仅标题\u0000"));
    }

    @Test
    public void contentProductionEnvelopeRejectsErrorCodeMalformedAndNullData() {
        assertParseFailure(null, "响应解析为空");
        assertParseFailure("not a json{{{", "响应解析失败");
        assertParseFailure("{\"code\":-404,\"message\":\"-404\",\"data\":null}",
                "接口返回 code=-404 -404");
        assertParseFailure("{\"code\":0,\"data\":null}", "接口数据为空");
    }

    // ---------------------------------------------------------------- bvid 提取边界

    @Test
    public void extractBvidPrefersDirectFieldThenShortLink() {
        BiliClient.ChannelCard direct = new BiliClient.ChannelCard();
        direct.bvid = "BV1PoHg6hEoq";
        BiliClient.ChannelMetaInfo meta = new BiliClient.ChannelMetaInfo();
        meta.shortLinkV2 = "https://b23.tv/BV143mDz9E32";
        assertEquals("BV1PoHg6hEoq", BiliClient.extractChannelBvid(direct, meta));

        BiliClient.ChannelCard onlyLink = new BiliClient.ChannelCard();
        assertEquals("BV143mDz9E32", BiliClient.extractChannelBvid(onlyLink, meta));

        // short_link_v2 带共享参数/前后缀：按 BV+10 位正则提取
        BiliClient.ChannelMetaInfo withQuery = new BiliClient.ChannelMetaInfo();
        withQuery.shortLinkV2 = "https://b23.tv/BV1XvCczJEXM?share_source=copy&t=1";
        assertEquals("BV1XvCczJEXM", BiliClient.extractChannelBvid(null, withQuery));
    }

    @Test
    public void extractBvidReturnsNullForMissingOrInvalidBv() {
        BiliClient.ChannelMetaInfo tooShort = new BiliClient.ChannelMetaInfo();
        tooShort.shortLinkV2 = "https://b23.tv/BV123";
        assertNull(BiliClient.extractChannelBvid(null, tooShort));
        assertNull(BiliClient.extractChannelBvid(new BiliClient.ChannelCard(), null));
        assertNull(BiliClient.extractChannelBvid(null, new BiliClient.ChannelMetaInfo()));
    }

    // ---------------------------------------------------------------- URL 参数与行卡尺寸

    @Test
    public void channelUrlBuildersMatchOfficialParams() {
        String groups = BiliClient.buildChannelGroupsUrl();
        assertTrue(groups.startsWith(BiliClient.BASE + "/x/tv/channel/v2/list?"));
        assertTrue(groups.contains("access_key="));
        assertTrue(groups.contains("&page_id=0&"));
        assertTrue(groups.contains("&ab_value=0&"));
        assertTrue(groups.contains("&pn=1&"));
        assertTrue(groups.contains("&ps=40&"));
        assertTrue(groups.contains("&pos=0&"));
        assertTrue(groups.contains("&region_arg=&"));

        String content = BiliClient.buildChannelContentUrl("242", 1, 1);
        assertTrue(content.startsWith(BiliClient.BASE + "/x/tv/channel/v2/content?"));
        assertTrue(content.contains("&channel_id=242&"));
        assertTrue(content.contains("&pn=1&"));
        assertTrue(content.contains("&ps=10&"));
        assertTrue(content.contains("&pos=1&"));
        assertTrue(content.contains("&first_channel_name=&"));
        assertTrue(content.contains("&first_channel_id=0&"));
        assertFalse(content.contains("aid="));

        // 非法 page/pos 下限钳制到 1；channelId URL 编码
        String clamped = BiliClient.buildChannelContentUrl("242", 0, 0);
        assertTrue(clamped.contains("&pn=1&"));
        assertTrue(clamped.contains("&pos=1&"));
        String encoded = BiliClient.buildChannelContentUrl("a b", 2, 2);
        assertTrue(encoded.contains("channel_id=a+b") || encoded.contains("channel_id=a%20b"));
        assertTrue(encoded.contains("&pn=2&"));
        assertTrue(encoded.contains("&pos=2&"));
    }

    @Test
    public void channelRowHeightCalibratesToOfficial92DesignPxWithScaledLayoutScale() {
        // 设计基线：UiScale.DESIGN_DPI=240 → density 固定 1.5（ScaledActivityBase 强制），
        // 设计 px÷1.5=dp；1.5 density 下 View 尺寸 px 与 1024x576 设计画布 px 1:1。
        assertEquals(240, UiScale.DESIGN_DPI);
        float designDensity = UiScale.DESIGN_DPI / 160f;
        assertEquals(1.5f, designDensity, 0.0001f);
        assertEquals(92, ChannelPage.channelRowHeightPx(designDensity));
        assertEquals(346, ChannelPage.channelRowWidthPx(designDensity));
        // dp 口径：92 设计 px ÷1.5 = 61.33dp。
        assertEquals(61.33f, 92f / 1.5f, 0.01f);

        // 5558（1280x720@240）ScaledLayout scale = min(1280/1024, 720/576) = 1.25，
        // 物理高度 = 92 画布 px ×1.25 = 115px（不是 density=1.875 的 115px 假口径）。
        float scale5558 = Math.min(1280f / UiScale.DESIGN_W_PX, 720f / UiScale.DESIGN_H_PX);
        assertEquals(1.25f, scale5558, 0.0001f);
        assertEquals(115, Math.round(92 * scale5558));

        // 1920x1080（TCL 55T7G）scale = min(1920/1024, 1080/576) = 1.875。
        float scale1080 = Math.min(1920f / UiScale.DESIGN_W_PX, 1080f / UiScale.DESIGN_H_PX);
        assertEquals(1.875f, scale1080, 0.0001f);
        assertEquals(173, Math.round(92 * scale1080));
    }

    @Test
    public void channelRowInnerGeometryMatchesOfficial82CoverAnd190TextColumn() {
        float designDensity = UiScale.DESIGN_DPI / 160f;
        assertEquals(82, ChannelPage.channelCoverHeightPx(designDensity));
        assertEquals(145, ChannelPage.channelCoverWidthPx(designDensity));
        assertEquals(190, ChannelPage.channelTextWidthPx(designDensity));
        assertEquals(82, ChannelPage.channelTextHeightPx(designDensity));
        // dp 口径：封面 145x82 / 文本列 190x82 设计 px ÷1.5。
        assertEquals(96.67f, 145f / 1.5f, 0.01f);
        assertEquals(54.67f, 82f / 1.5f, 0.01f);
        assertEquals(126.67f, 190f / 1.5f, 0.01f);
    }
}
