package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * P1-4 搜索页官方对齐纯逻辑单测（JVM）：
 * - 官方 TV 搜索/推荐词/联想/助手二维码 URL 参数（SearchApiService / SearchParamsMapV2 口径）；
 * - suggest 响应解析（tag 元数据 item_type/item_id/sug_from、historys、search_trace）
 *   与失败走 onError（禁止包装成成功空列表）；
 * - 点击来源 keyword_from 映射与 sug_index 默认 -1；
 * - 官方 AutoPlayUtils 卡型全量分类（OGV=2/5、UGC=1/6、PUGV=3、Live=4/15、
 *   Serial=17/18、IntentUgc=11、IntentUpInnerUgc=13）与 Cornermark 字段（cover 非 link_square）；
 * - rec_words order 区块（historys/hot_guess/hotwords/hot_uppers/rank + search_trace）；
 * - 手机二维码面板绑定/未绑定、scan_guide.tip、ttl 过期、expired/load_failed 文案解析。
 */
public class SearchOfficialAlignmentTest {

    @Test
    public void tvSearchUrlMatchesOfficialParams() {
        String url = BiliClient.tvSearchUrl("猫 犬", 2, "tv_ugc", "pubtime",
                "suggest", "猫", 3, "trace-abc", "64", "123456", "20", "sugf",
                "SECRET_KEY");
        assertTrue(url.startsWith(BiliClient.BASE + "/x/tv/search/v2?"));
        assertTrue(url.contains("keyword=" + BiliClient.enc("猫 犬")));
        assertTrue(url.contains("&page=2&"));
        assertTrue(url.contains("&category=0&"));
        assertTrue(url.contains("&search_type=tv_ugc&"));
        // 官方 SearchParamsMapV2 order 固定 totalrank，排序走 ugc_order（default/pubtime/view）
        assertTrue(url.contains("&order=totalrank&"));
        assertTrue(url.contains("&search_trace=trace-abc&"));
        assertTrue(url.contains("&access_key=SECRET_KEY&"));
        assertTrue(url.contains("&sug_index=3&"));
        assertTrue(url.contains("&term=" + BiliClient.enc("猫") + "&"));
        assertTrue(url.contains("&keyword_from=suggest&"));
        assertTrue(url.contains("&item_type=64&"));
        assertTrue(url.contains("&pagesize=20&"));
        assertTrue(url.contains("&item_id=123456&"));
        assertTrue(url.contains("&ugc_order=pubtime&"));
        assertTrue(url.contains("&sug_from=sugf"));
        assertFalse(url.contains("search_type=video"));
        assertFalse(url.contains("order=pubdate"));
    }

    @Test
    public void tvSearchUrlNormalizesDefaultsAndBounds() {
        String url = BiliClient.tvSearchUrl("x", 0, "", "", "", null, -1,
                "", "", "", "", "", null);
        assertTrue(url.contains("&page=1&"));
        assertTrue(url.contains("&search_type=all_tv&"));
        assertTrue(url.contains("&ugc_order=default"));
        assertTrue(url.contains("&keyword_from=default&"));
        // 官方 SearchParamsMapV2 sug_index 原样透传（默认 -1，不钳制为 0）
        assertTrue(url.contains("&sug_index=-1&"));
        assertTrue(url.contains("&search_trace=&"));
        assertFalse(url.contains("item_type="));
        assertFalse(url.contains("item_id="));
        assertFalse(url.contains("pagesize="));
        assertFalse(url.contains("sug_from="));

        // keyword_from != suggest 时不补 sug_from（即使调用方传入）
        String hot = BiliClient.tvSearchUrl("x", 1, "all_tv", "default",
                "hotword", "", 0, "t", "", "", "", "sugf", "");
        assertTrue(hot.contains("&keyword_from=hotword&"));
        assertFalse(hot.contains("sug_from="));
    }

    @Test
    public void logRedactionHidesAccessKey() {
        String redacted = BiliClient.redactAccessKey(
                "https://api.bilibili.com/x/tv/search/v2?keyword=a&access_key=TOPSECRET&ugc_order=view");
        assertFalse(redacted.contains("TOPSECRET"));
        assertTrue(redacted.contains("access_key=***"));
        assertTrue(redacted.contains("keyword=a"));
    }

    @Test
    public void recommendAndSuggestAndAssistantUrlsMatchOfficialEndpoints() {
        String rec = BiliClient.tvRecommendUrl("猫,狗", "AK", "7", "q", "sq", 0, "hq");
        assertTrue(rec.startsWith(BiliClient.BASE + "/x/tv/search/rec_words?"));
        assertTrue(rec.contains("history_items=" + BiliClient.enc("猫,狗")));
        assertTrue(rec.contains("&access_key=AK&"));
        assertTrue(rec.contains("&search_trace=7&"));
        assertTrue(rec.contains("&query_type=0&"));
        assertTrue(rec.contains("&hint_query=hq"));

        String sug = BiliClient.tvSuggestUrl("bili", "9", "猫", "AK");
        assertTrue(sug.startsWith(BiliClient.BASE + "/x/tv/suggest?"));
        assertTrue(sug.contains("term=bili"));
        assertTrue(sug.contains("&search_trace=9&"));
        assertTrue(sug.contains("&access_key=AK&"));
        assertTrue(sug.contains("&history_items=" + BiliClient.enc("猫")));

        String qr = BiliClient.tvAssistantQrUrl("AK");
        assertTrue(qr.startsWith(BiliClient.BASE + "/x/tv/assistant/qrcode?"));
        assertTrue(qr.contains("access_key=AK"));
    }

    @Test
    public void suggestParserReadsOfficialMetadataHistoryAndTrace() {
        String json = "{\"code\":0,\"search_trace\":\"TR-1\",\"result\":{"
                + "\"tag\":["
                + "{\"spid\":1,\"ref\":2,\"name\":\"猫 编程\",\"value\":\"猫 编程\","
                + "\"item_type\":\"64\",\"item_id\":\"123\",\"sug_from\":\"hot\",\"type\":\"upper\"},"
                + "{\"spid\":2,\"ref\":3,\"name\":\"猫猫\",\"value\":\"cat\","
                + "\"item_type\":\"4\",\"item_id\":\"99\",\"sug_from\":\"manual\",\"type\":\"video\"}"
                + "],\"historys\":{\"title\":\"搜索历史\",\"show_size\":2,"
                + "\"list\":[\"猫\",\"狗\",{\"name\":\"鱼\"}]}}}";
        BiliClient.TvSuggestResult r = BiliClient.parseTvSuggest(json);
        assertEquals("TR-1", r.searchTrace);
        assertEquals(2, r.items.size());
        BiliClient.TvSuggestItem first = r.items.get(0);
        assertEquals("猫 编程", first.word());
        assertEquals("64", first.itemType);
        assertEquals("123", first.itemId);
        assertEquals("hot", first.sugFrom);
        assertEquals("UP主", first.typeString);
        assertEquals("1", first.spid);
        assertEquals("2", first.ref);
        assertEquals("猫猫", r.items.get(1).word());
        assertEquals("4", r.items.get(1).itemType);
        assertEquals("99", r.items.get(1).itemId);
        assertEquals("manual", r.items.get(1).sugFrom);
        assertEquals("搜索历史", r.historyTitle);
        assertEquals(2, r.historyShowSize);
        assertEquals(Arrays.asList("猫", "狗", "鱼"), r.historyList);
    }

    @Test
    public void suggestParseFailureGoesToOnErrorNotSuccess() {
        final int[] errors = {0};
        final int[] successes = {0};
        final String[] reason = {""};
        BiliClient.Callback<BiliClient.TvSuggestResult> cb =
                new BiliClient.Callback<BiliClient.TvSuggestResult>() {
                    @Override
                    public void onSuccess(BiliClient.TvSuggestResult data) {
                        successes[0]++;
                    }

                    @Override
                    public void onError(String r) {
                        errors[0]++;
                        reason[0] = r;
                    }
                };
        BiliClient.handleTvSuggestResponse("坏 json {", cb);
        assertEquals(1, errors[0]);
        assertEquals(0, successes[0]);
        assertFalse(reason[0].isEmpty());

        BiliClient.handleTvSuggestResponse("{\"code\":-412}", cb);
        assertEquals(2, errors[0]);
        assertEquals(0, successes[0]);

        BiliClient.handleTvSuggestResponse(
                "{\"code\":0,\"result\":{\"tag\":[]},\"search_trace\":\"T\"}", cb);
        assertEquals(2, errors[0]);
        assertEquals(1, successes[0]);
    }

    @Test
    public void suggestMetadataFlowsIntoSubsequentSearchUrl() {
        String json = "{\"code\":0,\"search_trace\":\"TR-2\",\"result\":{"
                + "\"tag\":[{\"name\":\"猫 编程\",\"value\":\"猫 编程\","
                + "\"item_type\":\"64\",\"item_id\":\"123\",\"sug_from\":\"hot\"},"
                + "{\"name\":\"猫猫\",\"value\":\"cat\",\"item_type\":\"4\","
                + "\"item_id\":\"99\",\"sug_from\":\"manual\"}]}}";
        BiliClient.TvSuggestResult parsed = BiliClient.parseTvSuggest(json);
        java.util.Map<String, String> itemTypeMap = new java.util.HashMap<>();
        java.util.Map<String, String> itemIdMap = new java.util.HashMap<>();
        java.util.Map<String, String> sugFromMap = new java.util.HashMap<>();
        List<String> words = SearchActivity.collectSuggestMetadata(
                parsed, "猫", itemTypeMap, itemIdMap, sugFromMap);
        assertEquals(Arrays.asList("猫 编程", "猫猫"), words);
        assertEquals("64", itemTypeMap.get("猫 编程"));
        assertEquals("123", itemIdMap.get("猫 编程"));
        assertEquals("hot", sugFromMap.get("猫 编程"));

        String suggestSearch = BiliClient.tvSearchUrl("猫 编程", 1, "all_tv", "default",
                SearchActivity.keywordFromForSource(SearchActivity.MiddleAdapter.SOURCE_SUGGEST),
                "猫", 0, parsed.searchTrace,
                itemTypeMap.get("猫 编程"), itemIdMap.get("猫 编程"), "", 
                sugFromMap.get("猫 编程"), "AK");
        assertTrue(suggestSearch.contains("&keyword_from=suggest&"));
        assertTrue(suggestSearch.contains("&item_type=64&"));
        assertTrue(suggestSearch.contains("&item_id=123&"));
        assertTrue(suggestSearch.contains("&sug_from=hot"));
        assertTrue(suggestSearch.contains("&search_trace=TR-2&"));
        assertTrue(suggestSearch.contains("&sug_index=0&"));
    }

    @Test
    public void keywordFromMappingMatchesOfficialClickSources() {
        assertEquals("hotword", SearchActivity.keywordFromForSource(
                SearchActivity.MiddleAdapter.SOURCE_HOT));
        assertEquals("hot_guess", SearchActivity.keywordFromForSource(
                SearchActivity.MiddleAdapter.SOURCE_GUESS));
        assertEquals("history", SearchActivity.keywordFromForSource(
                SearchActivity.MiddleAdapter.SOURCE_HISTORY));
        assertEquals("suggest", SearchActivity.keywordFromForSource(
                SearchActivity.MiddleAdapter.SOURCE_SUGGEST));
    }

    @Test
    public void cardTypeClassificationMatchesOfficialAutoPlayUtils() {
        assertEquals("ugc", SearchActivity.classifyTvCardType(1, 0));
        assertEquals("ugc", SearchActivity.classifyTvCardType(6, 0));
        assertEquals("ugc", SearchActivity.classifyTvCardType(11, 0));
        assertEquals("ugc", SearchActivity.classifyTvCardType(13, 0));
        assertEquals("ogv", SearchActivity.classifyTvCardType(2, 0));
        assertEquals("ogv", SearchActivity.classifyTvCardType(5, 0));
        assertEquals("pugv", SearchActivity.classifyTvCardType(3, 0));
        assertEquals("live", SearchActivity.classifyTvCardType(4, 0));
        assertEquals("live", SearchActivity.classifyTvCardType(15, 0));
        assertEquals("serial", SearchActivity.classifyTvCardType(17, 0));
        assertEquals("serial", SearchActivity.classifyTvCardType(18, 0));
        assertEquals("unsupported", SearchActivity.classifyTvCardType(10, 0));
        assertEquals("unsupported", SearchActivity.classifyTvCardType(14, 0));
        // card_type 缺失时按官方 module_type（2=影视 / 3=视频）回落
        assertEquals("ogv", SearchActivity.classifyTvCardType(0, 2));
        assertEquals("ugc", SearchActivity.classifyTvCardType(0, 3));
        assertTrue(SearchActivity.isOgvCardType(5));
        assertTrue(SearchActivity.isUgcCardType(6));
        assertTrue(SearchActivity.isPugvCardType(3));
        assertTrue(SearchActivity.isLiveCardType(15));
        assertTrue(SearchActivity.isSerialCardType(17));
        assertTrue(SearchActivity.isIntentUgcCardType(11));
    }

    @Test
    public void mapTvCardHandlesOfficialCardTypesAndCornermark() {
        // card_type 5（OGV）：官方 AutoPlayUtils.isOGV → PGC season + 首集 ep + Cornermark
        String ogv = "{\"card_type\":5,\"card_id\":888,\"title\":\"测试剧集\","
                + "\"horizontal_url\":\"http://cover\",\"subtitle2\":\"9.6分\","
                + "\"auto_play\":{\"cid_list\":[{\"video_id\":777,\"publish_time\":1700000000}]},"
                + "\"cornermark\":{\"text\":\"会员\",\"cover\":\"http://badge\","
                + "\"link\":\"bilibili://badge\",\"bg_color\":\"#FF6699\","
                + "\"bold\":true,\"text_color\":\"#FFFFFF\"}}";
        SearchActivity.TvCardMapped ogvMap = SearchActivity.mapTvCard(
                JsonParser.parseString(ogv).getAsJsonObject(), 2);
        assertNotNull(ogvMap);
        assertEquals("ogv", ogvMap.kind);
        assertEquals("cid:888", ogvMap.key);
        assertEquals(888L, ogvMap.card.cid);
        assertEquals("", ogvMap.card.bvid);
        assertEquals("9.6分", ogvMap.searchInfo);
        assertEquals(888L, ogvMap.pgcSeasonId);
        assertEquals(777L, ogvMap.pgcEpId);
        assertNotNull(ogvMap.badge);
        assertEquals("会员", ogvMap.badge.cornerText);
        assertEquals("http://badge", ogvMap.badge.cornerImage);
        assertEquals("#FF6699", ogvMap.badge.badgeColor);
        assertEquals("#FFFFFF", ogvMap.badge.textColor);
        assertEquals("bilibili://badge", ogvMap.badge.link);
        assertEquals(Boolean.TRUE, ogvMap.badge.bold);
        // 旧实现不存在的 link_square 不再映射角标图
        SearchActivity.SearchBadgeExt old = SearchActivity.parseTvCornermark(
                JsonParser.parseString("{\"text\":\"x\",\"link_square\":\"old\"}")
                        .getAsJsonObject());
        assertNotNull(old);
        assertEquals("", old.cornerImage);

        // card_type 6（UGC）+ card_type 4（Live）+ card_type 17（Serial）
        String ugc = "{\"card_type\":6,\"card_id\":170001,\"title\":\"视频六\","
                + "\"horizontal_url\":\"http://u\","
                + "\"ugc_ext\":{\"duration\":120,\"archive_view\":\"1.2万+\"},"
                + "\"uploader\":{\"up_name\":\"UP主\"},\"labels\":[{\"text\":\"投稿\"}]}";
        SearchActivity.TvCardMapped ugcMap = SearchActivity.mapTvCard(
                JsonParser.parseString(ugc).getAsJsonObject(), 3);
        assertNotNull(ugcMap);
        assertEquals("ugc", ugcMap.kind);
        assertEquals("BV17x411w7KC", ugcMap.card.bvid);
        assertEquals(120L, ugcMap.card.duration);
        assertEquals(12000L, ugcMap.card.stat.view);
        assertEquals("UP主", ugcMap.card.owner.name);
        assertEquals("投稿", ugcMap.searchInfo);

        String live = "{\"card_type\":4,\"card_id\":100,\"title\":\"直播\","
                + "\"horizontal_url\":\"http://l\",\"subtitle2\":\"人气\"}";
        SearchActivity.TvCardMapped liveMap = SearchActivity.mapTvCard(
                JsonParser.parseString(live).getAsJsonObject(), 0);
        assertNotNull(liveMap);
        assertEquals("live", liveMap.kind);
        assertEquals(100L, liveMap.card.cid);
        assertEquals(100L, liveMap.liveRoomId);
        assertEquals("人气", liveMap.searchInfo);

        String serial = "{\"card_type\":17,\"card_id\":555,\"title\":\"合集\","
                + "\"horizontal_url\":\"http://s\","
                + "\"serial_ext\":{\"serial_title\":\"连载中\"},"
                + "\"auto_play\":{\"cid_list\":[{\"video_id\":556}]}}";
        SearchActivity.TvCardMapped serialMap = SearchActivity.mapTvCard(
                JsonParser.parseString(serial).getAsJsonObject(), 0);
        assertNotNull(serialMap);
        assertEquals("serial", serialMap.kind);
        assertEquals(555L, serialMap.card.cid);
        assertEquals(556L, serialMap.pgcEpId);
        assertEquals("连载中", serialMap.searchInfo);

        // 广告卡（card_type 14）不伪装成视频卡
        assertNull(SearchActivity.mapTvCard(
                JsonParser.parseString("{\"card_type\":14,\"card_id\":1,\"title\":\"ad\"}")
                        .getAsJsonObject(), 0));
    }

    @Test
    public void recommendParserKeepsAllSectionsAndTrace() {
        String json = "{\"order\":\"historys,hot_guess,hotwords,hot_uppers,rank\","
                + "\"historys\":{\"title\":\"历史标题\",\"list\":[\"h1\",\"h2\"]},"
                + "\"hot_guess\":{\"title\":\"猜\",\"list\":[\"g1\",\"g2\"]},"
                + "\"hotwords\":{\"list\":[\"w1\"],\"search_trace\":\"TR-9\"},"
                + "\"hot_uppers\":{\"list\":[{\"title\":\"up1\"},{\"uname\":\"up2\"}]},"
                + "\"rank\":{\"title\":\"榜单X\",\"list\":[{\"category\":1,\"title\":\"榜A\"},"
                + "{\"category\":2,\"title\":\"榜B\"}]}}";
        JsonObject data = JsonParser.parseString(json).getAsJsonObject();
        SearchActivity.ParsedRecommend p = SearchActivity.parseRecommendData(data);
        assertEquals(Arrays.asList("historys", "hot_guess", "hotwords", "hot_uppers", "rank"),
                p.order);
        assertEquals("历史标题", p.historyTitle);
        assertEquals(Arrays.asList("h1", "h2"), p.historyList);
        assertEquals("猜", p.guessTitle);
        assertEquals(Arrays.asList("g1", "g2"), p.guessList);
        assertEquals(Arrays.asList("w1"), p.hotwords);
        assertEquals(Arrays.asList("up1", "up2"), p.hotUppers);
        assertEquals("榜单X", p.rankTitle);
        assertEquals(Arrays.asList("榜A", "榜B"), p.rankCategories);
        assertEquals("TR-9", p.trace);
    }

    @Test
    public void recommendParserToleratesRankJsonNullRealShape() {
        // 真实 rec_words 形态（2026-12 实测）：order 为数组、rank=null。
        // 旧实现 data.getAsJsonObject("rank") 在 JsonNull 上抛 ClassCastException，
        // 导致整个 rec_words 解析失败、默认页动态区全空。
        String json = "{\"order\":[\"historys\",\"hot_guess\",\"hotwords\",\"rank\"],"
                + "\"historys\":{\"title\":\"搜索历史\",\"list\":[\"h1\",\"h2\"],\"show_size\":2},"
                + "\"hot_guess\":{\"title\":\"猜你想搜\",\"list\":[\"g1\",\"g2\"],\"show_size\":2},"
                + "\"hotwords\":{\"title\":\"热门搜索\",\"list\":[\"w1\",\"w2\"],"
                + "\"search_trace\":\"TR-RANKNULL\",\"show_size\":2},"
                + "\"hot_uppers\":{\"title\":\"热门UP主\",\"list\":[{\"title\":\"up1\"}],"
                + "\"show_size\":1},"
                + "\"rank\":null}";
        SearchActivity.ParsedRecommend p = SearchActivity.parseRecommendData(
                JsonParser.parseString(json).getAsJsonObject());
        assertEquals(Arrays.asList("historys", "hot_guess", "hotwords", "rank"), p.order);
        assertEquals("搜索历史", p.historyTitle);
        assertEquals(Arrays.asList("h1", "h2"), p.historyList);
        assertEquals("猜你想搜", p.guessTitle);
        assertEquals(Arrays.asList("g1", "g2"), p.guessList);
        assertEquals(Arrays.asList("w1", "w2"), p.hotwords);
        assertEquals(Arrays.asList("up1"), p.hotUppers);
        assertEquals("", p.rankTitle);
        assertTrue(p.rankCategories.isEmpty());
        assertEquals("TR-RANKNULL", p.trace);
    }

    @Test
    public void recommendParserToleratesEachSectionBeingJsonNull() {
        String[][] cases = {
                {"\"historys\":null", "\"hot_guess\":{\"title\":\"猜\",\"list\":[\"g1\"]},"
                        + "\"hotwords\":{\"list\":[\"w1\"],\"search_trace\":\"T1\"},"
                        + "\"hot_uppers\":{\"list\":[{\"title\":\"up1\"}]},"
                        + "\"rank\":{\"title\":\"R\",\"list\":[{\"title\":\"榜A\"}]}"},
                {"\"hotwords\":null", "\"historys\":{\"title\":\"H\",\"list\":[\"h1\"]},"
                        + "\"hot_guess\":{\"title\":\"猜\",\"list\":[\"g1\"]},"
                        + "\"hot_uppers\":{\"list\":[{\"title\":\"up1\"}]},"
                        + "\"rank\":{\"title\":\"R\",\"list\":[{\"title\":\"榜A\"}]}"},
                {"\"hot_guess\":null", "\"historys\":{\"title\":\"H\",\"list\":[\"h1\"]},"
                        + "\"hotwords\":{\"list\":[\"w1\"],\"search_trace\":\"T2\"},"
                        + "\"hot_uppers\":{\"list\":[{\"title\":\"up1\"}]},"
                        + "\"rank\":{\"title\":\"R\",\"list\":[{\"title\":\"榜A\"}]}"},
                {"\"hot_uppers\":null", "\"historys\":{\"title\":\"H\",\"list\":[\"h1\"]},"
                        + "\"hot_guess\":{\"title\":\"猜\",\"list\":[\"g1\"]},"
                        + "\"hotwords\":{\"list\":[\"w1\"],\"search_trace\":\"T3\"},"
                        + "\"rank\":{\"title\":\"R\",\"list\":[{\"title\":\"榜A\"}]}"},
        };
        for (String[] c : cases) {
            String json = "{\"order\":[\"historys\",\"hot_guess\",\"hotwords\","
                    + "\"hot_uppers\",\"rank\"]," + c[0] + "," + c[1] + "}";
            SearchActivity.ParsedRecommend p = SearchActivity.parseRecommendData(
                    JsonParser.parseString(json).getAsJsonObject());
            // null 区块为空，其余区块与 order 均正确解析（不抛异常）
            assertEquals(Arrays.asList("historys", "hot_guess", "hotwords",
                    "hot_uppers", "rank"), p.order);
            assertEquals(c[0].contains("historys") ? "" : "H", p.historyTitle);
            assertEquals(c[0].contains("historys") ? 0 : 1, p.historyList.size());
            assertEquals(c[0].contains("hot_guess") ? "" : "猜", p.guessTitle);
            assertEquals(c[0].contains("hot_guess") ? 0 : 1, p.guessList.size());
            assertEquals(c[0].contains("hotwords") ? 0 : 1, p.hotwords.size());
            assertEquals(c[0].contains("hot_uppers") ? 0 : 1, p.hotUppers.size());
            assertEquals("R", p.rankTitle);
            assertEquals(Arrays.asList("榜A"), p.rankCategories);
        }
        // 全部区块 null 时仍返回空结果而非抛异常
        SearchActivity.ParsedRecommend empty = SearchActivity.parseRecommendData(
                JsonParser.parseString("{\"order\":[\"historys\",\"rank\"],"
                        + "\"historys\":null,\"hot_guess\":null,\"hotwords\":null,"
                        + "\"hot_uppers\":null,\"rank\":null}").getAsJsonObject());
        assertEquals(Arrays.asList("historys", "rank"), empty.order);
        assertTrue(empty.historyList.isEmpty() && empty.guessList.isEmpty()
                && empty.hotwords.isEmpty() && empty.hotUppers.isEmpty()
                && empty.rankCategories.isEmpty());
    }

    @Test
    public void recommendParserToleratesHotUpperExtraAndUploaderJsonNull() {
        String json = "{\"order\":[\"hot_uppers\"],\"hot_uppers\":{\"list\":["
                + "{\"extra\":null,\"uploader\":null},"
                + "{\"extra\":null,\"uploader\":{\"up_name\":\"fromUploader\"}},"
                + "{\"extra\":{\"name\":\"fromExtra\"},\"uploader\":null},"
                + "{\"extra\":{\"name\":\"extraWins\"},\"uploader\":{\"up_name\":\"lost\"}}"
                + "]}}";
        SearchActivity.ParsedRecommend p = SearchActivity.parseRecommendData(
                JsonParser.parseString(json).getAsJsonObject());
        // extra/uploader 均为 null 的元素跳过；extra null 时回落 uploader；
        // extra 命中时优先于 uploader。
        assertEquals(Arrays.asList("fromUploader", "fromExtra", "extraWins"), p.hotUppers);
    }

    @Test
    public void mapTvCardAndPagesForTolerateJsonNullExtensions() {
        // 搜索卡扩展字段为 JsonNull（auto_play/ugc_ext/uploader/cornermark）：
        // 旧 getAsJsonObject("...") 抛 ClassCastException，childObject 归一 null。
        String ugc = "{\"card_type\":6,\"card_id\":170001,\"title\":\"视频六\","
                + "\"horizontal_url\":\"http://u\",\"auto_play\":null,"
                + "\"ugc_ext\":null,\"uploader\":null,\"cornermark\":null}";
        SearchActivity.TvCardMapped m = SearchActivity.mapTvCard(
                JsonParser.parseString(ugc).getAsJsonObject(), 3);
        assertNotNull(m);
        assertEquals("BV17x411w7KC", m.card.bvid);
        assertEquals(0L, m.card.duration);
        assertEquals("", m.card.owner.name);
        assertNull(m.badge);
        assertEquals(0, SearchActivity.pagesFor(
                JsonParser.parseString("{\"tvugc\":null}").getAsJsonObject(), "all_tv"));
        // QR 面板 qr_panel/scan_desc 为 JsonNull 时回退缺省文案
        SearchActivity.PhoneQrViewState s = SearchActivity.resolvePhoneQrViewState(
                JsonParser.parseString("{\"qr_panel\":null,\"scan_desc\":null}")
                        .getAsJsonObject(),
                false, "", "", "B", "U", "S", "P");
        assertEquals("U", s.title);
        assertEquals("S", s.subtitle);
        assertFalse(s.showCaptionTip);
    }

    @Test
    public void phoneQrStateResolvesBoundAndUnbound() {
        String json = "{\"schema\":\"schema-x\",\"ttl\":120,"
                + "\"qr_panel\":{\"scan_guide\":{\"prefix_text\":\"请使用\","
                + "\"suffix_text\":\"扫码\",\"icon_url\":\"icon\",\"tip\":\"提示\"},"
                + "\"state_views\":[{\"state\":\"expired\",\"title\":\"码过期了\","
                + "\"description\":\"再扫一次\"},{\"state\":\"load_failed\","
                + "\"title\":\"失败哦\",\"description\":\"点一下\"}]},"
                + "\"scan_desc\":{\"bound\":{\"title\":\"绑定了\",\"subtitle\":\"忽略\","
                + "\"account_label\":\"账号：\"},\"unbound\":{\"title\":\"未绑定\","
                + "\"subtitle\":\"马上绑\"}}}";
        JsonObject data = JsonParser.parseString(json).getAsJsonObject();

        SearchActivity.PhoneQrViewState bound = SearchActivity.resolvePhoneQrViewState(
                data, true, "tvuser", "http://a", "B", "U", "S", "P");
        assertTrue(bound.bound);
        assertEquals("绑定了", bound.title);
        assertFalse(bound.showSubtitle);
        assertTrue(bound.showBoundRow);
        assertEquals("账号：", bound.boundPrefix);
        assertEquals("tvuser", bound.boundName);
        assertEquals("http://a", bound.boundAvatar);
        assertEquals("请使用", bound.captionPrefix);
        assertEquals("扫码", bound.captionSuffix);
        assertEquals("icon", bound.captionIcon);
        assertEquals("提示", bound.captionTip);
        assertTrue(bound.showCaptionTip);
        assertEquals("schema-x", bound.schema);
        assertEquals(120, bound.ttlSeconds);

        SearchActivity.PhoneQrViewState unbound = SearchActivity.resolvePhoneQrViewState(
                data, false, "tvuser", "http://a", "B", "U", "S", "P");
        assertFalse(unbound.bound);
        assertEquals("未绑定", unbound.title);
        assertEquals("马上绑", unbound.subtitle);
        assertTrue(unbound.showSubtitle);
        assertFalse(unbound.showBoundRow);

        // 服务端无 scan_desc：绑定态/未绑定态分别回退官方缺省文案
        SearchActivity.PhoneQrViewState fallbackBound = SearchActivity.resolvePhoneQrViewState(
                null, true, "", "", "B", "U", "S", "P");
        assertEquals("B", fallbackBound.title);
        assertEquals("P", fallbackBound.boundPrefix);
        SearchActivity.PhoneQrViewState fallbackUnbound = SearchActivity.resolvePhoneQrViewState(
                null, false, "", "", "B", "U", "S", "P");
        assertEquals("U", fallbackUnbound.title);
        assertEquals("S", fallbackUnbound.subtitle);
        assertEquals(SearchActivity.DEFAULT_QR_TTL_SECONDS, fallbackUnbound.ttlSeconds);
    }

    @Test
    public void qrErrorStateAndTtlAndBoundPredicate() {
        String json = "{\"qr_panel\":{\"state_views\":["
                + "{\"state\":\"expired\",\"title\":\"码过期了\",\"description\":\"再扫一次\"},"
                + "{\"state\":\"load_failed\",\"title\":\"失败哦\",\"description\":\"点一下\"}]}}";
        JsonObject data = JsonParser.parseString(json).getAsJsonObject();
        SearchActivity.QrErrorState expired = SearchActivity.resolveQrErrorState(
                data, true, "二维码已失效", "二维码加载失败", "按【OK】键重试");
        assertTrue(expired.expired);
        assertEquals("码过期了", expired.title);
        assertEquals("再扫一次", expired.desc);
        SearchActivity.QrErrorState failed = SearchActivity.resolveQrErrorState(
                data, false, "二维码已失效", "二维码加载失败", "按【OK】键重试");
        assertFalse(failed.expired);
        assertEquals("失败哦", failed.title);
        assertEquals("点一下", failed.desc);
        SearchActivity.QrErrorState fallbackExpired = SearchActivity.resolveQrErrorState(
                null, true, "二维码已失效", "二维码加载失败", "按【OK】键重试");
        assertEquals("二维码已失效", fallbackExpired.title);
        assertEquals("按【OK】键重试", fallbackExpired.desc);
        assertEquals("二维码加载失败", SearchActivity.resolveQrErrorState(
                null, false, "二维码已失效", "二维码加载失败", "按【OK】键重试").title);

        assertEquals(300, SearchActivity.resolveQrTtlSeconds(0));
        assertEquals(300, SearchActivity.resolveQrTtlSeconds(-5));
        assertEquals(120, SearchActivity.resolveQrTtlSeconds(120));

        assertTrue(SearchActivity.isTvAssistantBoundState(true, 10L, 10L));
        assertFalse(SearchActivity.isTvAssistantBoundState(false, 10L, 10L));
        assertFalse(SearchActivity.isTvAssistantBoundState(true, 10L, 11L));
        assertFalse(SearchActivity.isTvAssistantBoundState(true, 0L, 0L));
    }

    @Test
    public void historyItemsJoinCapsAtTwentyAndSkipsBlanks() {
        List<String> items = new ArrayList<>();
        items.add(" 猫 ");
        items.add("");
        items.add(null);
        items.add("狗");
        for (int i = 1; i <= 25; i++) {
            items.add("w" + i);
        }
        String joined = SearchActivity.historyItemsParam(items);
        String[] parts = joined.split(",");
        assertEquals(20, parts.length);
        assertEquals("猫", parts[0]);
        assertEquals("狗", parts[1]);
        assertEquals("w18", parts[19]);
        assertEquals("", SearchActivity.historyItemsParam(null));
        assertEquals("", SearchActivity.historyItemsParam(Arrays.asList("", "  ")));
    }

    @Test
    public void aidToBvidMatchesKnownVectors() {
        // 以 x/tv/search/v2 返回的 card_id=600753191 实测对应 BV1wB4y1p7BQ
        assertEquals("BV1wB4y1p7BQ", SearchActivity.aidToBvid(600753191L));
        assertEquals("BV17x411w7KC", SearchActivity.aidToBvid(170001L));
        assertEquals("", SearchActivity.aidToBvid(0L));
    }

    @Test
    public void parseArchiveViewHandlesSuffixes() {
        assertEquals(4000L, SearchActivity.parseArchiveView("4000+"));
        assertEquals(12000L, SearchActivity.parseArchiveView("1.2万+"));
        assertEquals(200000000L, SearchActivity.parseArchiveView("2亿"));
        assertEquals(0L, SearchActivity.parseArchiveView(""));
        assertEquals(0L, SearchActivity.parseArchiveView(null));
    }

    @Test
    public void pagesForMapsOfficialPageInfoKeys() {
        String json = "{\"tvugc\":{\"pages\":50},\"tvpgc\":{\"pages\":5},"
                + "\"tvlive\":{\"pages\":2}}";
        com.google.gson.JsonObject pi = JsonParser.parseString(json).getAsJsonObject();
        assertEquals(50, SearchActivity.pagesFor(pi, "all_tv"));
        assertEquals(50, SearchActivity.pagesFor(pi, "tv_ugc"));
        assertEquals(5, SearchActivity.pagesFor(pi, "tv_pgc"));
        assertEquals(2, SearchActivity.pagesFor(pi, "tv_live"));
        assertEquals(0, SearchActivity.pagesFor(null, "all_tv"));
    }

    @Test
    public void parseTabInfoReadsOfficialResponseTabs() {
        String json = "[{\"search_type\":\"all_tv\",\"name\":\"综合\"},"
                + "{\"search_type\":\"tv_pgc\",\"name\":\"影视\"},"
                + "{\"search_type\":\"tv_ugc\",\"name\":\"视频\"},"
                + "{\"search_type\":\"tv_live\",\"name\":\"直播\"},"
                + "{\"search_type\":\"tv_user\",\"name\":\"UP主\"}]";
        List<SearchActivity.ResultTab> tabs = SearchActivity.parseTabInfo(
                JsonParser.parseString(json));
        assertEquals(5, tabs.size());
        assertEquals("all_tv", tabs.get(0).searchType);
        assertEquals("综合", tabs.get(0).title);
        assertEquals("tv_pgc", tabs.get(1).searchType);
        assertEquals("影视", tabs.get(1).title);
        assertEquals("tv_ugc", tabs.get(2).searchType);
        assertEquals("视频", tabs.get(2).title);
        assertEquals("tv_live", tabs.get(3).searchType);
        assertEquals("直播", tabs.get(3).title);
        assertEquals("tv_user", tabs.get(4).searchType);
        assertEquals("UP主", tabs.get(4).title);
        assertTrue(SearchActivity.parseTabInfo(null).isEmpty());
    }
}
