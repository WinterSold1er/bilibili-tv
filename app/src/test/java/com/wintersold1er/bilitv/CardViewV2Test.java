package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * gated card/view_v2 数据层单测（task-18，仅单测验证，电视不可用）：
 * 门控纯函数、38 参官方顺序拼装、AutoPlayCard 四 ext 解析、roomId 提取边界、
 * envelope code!=0 → onError 口径、fetchViewV2/PlayerActivity 源码级接线断言。
 * 网络层不在单测范围（fetchViewV2 的 HTTP 发送经 TvAuthStore/Android Handler，
 * JVM 环境 returnDefaultValues 下不投递回调，故门控以纯函数 + 源码顺序断言验证）。
 */
public class CardViewV2Test {

    private static final Gson GSON = new Gson();

    // ---------------------------------------------------------------- 门控

    @Test
    public void gateAllowsOnlyValidKeyAndNotBothEmpty() {
        assertTrue(BiliClient.shouldRequestViewV2(true, "KEY", "1", "123456"));
        // 无 key / 空白 key / 过期（tvValid=false）→ 不发
        assertFalse(BiliClient.shouldRequestViewV2(false, "KEY", "1", "123456"));
        assertFalse(BiliClient.shouldRequestViewV2(true, null, "1", "123456"));
        assertFalse(BiliClient.shouldRequestViewV2(true, "  ", "1", "123456"));
        assertFalse(BiliClient.shouldRequestViewV2(true, "", "1", "123456"));
        // card_type/object_id 双空 → 不发（官方唯一守卫口径）
        assertFalse(BiliClient.shouldRequestViewV2(true, "KEY", "", ""));
        assertFalse(BiliClient.shouldRequestViewV2(true, "KEY", null, null));
        assertFalse(BiliClient.shouldRequestViewV2(true, "KEY", " ", " "));
        // 单边非空 → 放行（拼装时另一边传 ""，由服务端判）
        assertTrue(BiliClient.shouldRequestViewV2(true, "KEY", "1", ""));
        assertTrue(BiliClient.shouldRequestViewV2(true, "KEY", "", "123456"));
    }

    @Test
    public void blankDoubleEmptyUsesSameTrimGateInShouldRequestAndFetch() throws Exception {
        // 空白（非空字符串、trim 后空）双空：纯函数口径应与 fetchViewV2 的
        // isBlankStr 双空门控一致，均不发请求（旧 isEmptyStr 口径会漏判 " " / "  "）。
        assertFalse(BiliClient.shouldRequestViewV2(true, "KEY", " ", "  "));
        assertFalse(BiliClient.shouldRequestViewV2(true, "KEY", "  ", " "));
        assertFalse(BiliClient.shouldRequestViewV2(true, "KEY", "\t", " "));
        assertFalse(BiliClient.shouldRequestViewV2(true, "KEY", " ", "\n"));
        // 单边空白、另一边非空 → 仍放行（只双空才拦）
        assertTrue(BiliClient.shouldRequestViewV2(true, "KEY", " ", "123456"));
        assertTrue(BiliClient.shouldRequestViewV2(true, "KEY", "1", "  "));
        // 源码接线：fetchViewV2 的双空门控必须在 HTTP 发送前、走 postError，
        // 且与 shouldRequestViewV2 同用 isBlankStr（trim 后判空）。
        String src = readRepoFile("app/src/main/java/com/wintersold1er/bilitv/BiliClient.java");
        int start = src.indexOf("public static void fetchViewV2");
        assertTrue(start >= 0);
        String method = src.substring(start, src.indexOf("static Map<String, String> buildViewV2Params", start));
        int dualBlank = method.indexOf("isBlankStr(cardType) && isBlankStr(objectId)");
        int http = method.indexOf("HTTP.newCall");
        assertTrue("fetchViewV2 must use isBlankStr dual-blank gate", dualBlank >= 0);
        assertFalse("fetchViewV2 must not use isEmptyStr dual-empty gate",
                method.contains("isEmptyStr(cardType) && isEmptyStr(objectId)"));
        assertTrue("dual-blank gate must precede HTTP send", dualBlank >= 0 && dualBlank < http);
        assertTrue("dual-blank gate must postError, not send",
                method.substring(dualBlank, http).contains("postError(cb,"));
        int should = src.indexOf("static boolean shouldRequestViewV2");
        assertTrue(should >= 0);
        String gateFn = src.substring(should, src.indexOf("private static boolean isBlankStr", should));
        assertTrue("shouldRequestViewV2 must use same isBlankStr dual-blank gate",
                gateFn.contains("isBlankStr(cardType) && isBlankStr(objectId)"));
    }

    @Test
    public void fetchViewV2ChecksGateBeforeAnyHttpCall() throws Exception {
        String src = readRepoFile("app/src/main/java/com/wintersold1er/bilitv/BiliClient.java");
        int start = src.indexOf("public static void fetchViewV2");
        assertTrue(start >= 0);
        String method = src.substring(start, src.indexOf("static Map<String, String> buildViewV2Params", start));
        int gate = method.indexOf("TvAuthStore.isValid()");
        int dualEmpty = method.indexOf("isBlankStr(cardType) && isBlankStr(objectId)");
        assertFalse("dual-empty gate must use trim-aware isBlankStr, not isEmptyStr",
                method.contains("isEmptyStr(cardType) && isEmptyStr(objectId)"));
        int http = method.indexOf("HTTP.newCall");
        assertTrue("auth gate must exist", gate >= 0);
        assertTrue("dual-empty gate must exist", dualEmpty >= 0);
        assertTrue("HTTP send must exist", http >= 0);
        assertTrue("auth gate must precede HTTP send", gate < http);
        assertTrue("dual-empty gate must precede HTTP send", dualEmpty < http);
        assertTrue("gated failure must postError, not throw silently",
                method.substring(gate, http).contains("postError(cb,"));
        assertTrue("must hit official endpoint",
                method.contains("\"/x/tv/card/view_v2\""));
        assertTrue("must use TV UA + Buvid template like fetchTvFollowList",
                method.contains("TV_UA") && method.contains("TvAuthStore.localId()")
                        && method.contains("Buvid"));
        assertTrue("must sign with TV APPSEC via signParams",
                method.contains("TvAuthClient.signParams(params, TvAuthClient.APPSEC)"));
        assertTrue("must parse as Envelope<AutoPlayCard> so code!=0 goes to onError",
                method.contains("Models.Envelope<Models.AutoPlayCard>"));
        assertFalse("view_type must be hard-coded \"1\" in builder, not \"2\" probe value",
                method.contains("view_type\", \"2\""));
    }

    // ---------------------------------------------------------------- 参数拼装

    @Test
    public void buildViewV2ParamsKeepsOfficial38ParamOrder() {
        Map<String, String> p = BiliClient.buildViewV2Params(
                "1", "123456", "KEY", 1700000000L, 34, "Android", "TV", "master");
        List<String> expected38 = Arrays.asList(
                "view_type", "card_type", "object_id", "access_key", "from_spmid",
                "auto_play", "search_trace", "keyword", "term", "keyword_from",
                "sug_from", "buvid", "extra", "video_id", "progress", "is_ad",
                "serial_aid", "fourk", "eightk", "up_mid", "play_style",
                "mobileVersion", "come_from_outside", "stay", "proj_new",
                "mobi_access_key", "proj_code", "device_id", "device_name",
                "separate", "goods_cid", "need_recommend", "entry_scene",
                "playlist_play_type", "playlist_group_id", "playlist_page_num",
                "playlist_page_direction", "playlist_id");
        List<String> keys = new java.util.ArrayList<String>(p.keySet());
        assertEquals("first 38 keys must be exactly the official order",
                expected38, keys.subList(0, 38));
        assertEquals("1", p.get("view_type"));
        assertEquals("1", p.get("card_type"));
        assertEquals("123456", p.get("object_id"));
        assertEquals("KEY", p.get("access_key"));
        // 公共参数在 38 参之后、ts 属公共参数层
        assertTrue("common params must follow the 38",
                keys.indexOf("platform") > 37 && keys.indexOf("ts") > keys.indexOf("platform"));
        assertEquals("android", p.get("platform"));
        assertEquals("android_tv_yst", p.get("mobi_app"));
        assertEquals(TvAuthClient.APPKEY, p.get("appkey"));
        assertEquals("109000", p.get("build"));
        assertEquals("master", p.get("channel"));
        assertEquals("34", p.get("sys_ver"));
        assertEquals("Android", p.get("brand"));
        assertEquals("TV", p.get("model"));
        assertEquals("0", p.get("uid"));
        assertEquals("master", p.get("tv_brand"));
        assertEquals("1700000000", p.get("ts"));
        assertFalse("sign is added by caller, not by builder", p.containsKey("sign"));
        // 无 oid/bvid/ep_id/cid/login_guide_type 于 38 参内
        for (String forbidden : Arrays.asList("oid", "bvid", "ep_id", "cid", "login_guide_type")) {
            assertFalse("forbidden param: " + forbidden, p.containsKey(forbidden));
        }
    }

    @Test
    public void buildViewV2ParamsDefaultsUnprovenParamsAndNullsSafely() {
        Map<String, String> p = BiliClient.buildViewV2Params(
                null, null, null, 1L, 34, null, null, null);
        assertEquals("", p.get("card_type"));
        assertEquals("", p.get("object_id"));
        assertEquals("", p.get("access_key"));
        assertEquals("", p.get("search_trace"));
        assertEquals("", p.get("keyword"));
        assertEquals("", p.get("brand"));
        assertEquals("", p.get("model"));
        assertEquals("", p.get("tv_brand"));
        // 数值/布尔型未证实参传 "0"
        for (String k : Arrays.asList("progress", "is_ad", "up_mid", "play_style",
                "come_from_outside", "stay", "proj_new", "separate", "entry_scene",
                "playlist_play_type", "playlist_group_id", "playlist_page_num",
                "playlist_page_direction", "playlist_id")) {
            assertEquals(k + " must default to \"0\"", "0", p.get(k));
        }
    }

    @Test
    public void buildViewV2ParamsSignatureIsDeterministic32Hex() {
        Map<String, String> p = BiliClient.buildViewV2Params(
                "17", "28000", "KEY", 1700000000L, 34, "Android", "TV", "master");
        String sign = TvAuthClient.signParams(p, TvAuthClient.APPSEC);
        assertEquals(32, sign.length());
        assertEquals(sign.toLowerCase(java.util.Locale.US), sign);
        Map<String, String> p2 = BiliClient.buildViewV2Params(
                "17", "28000", "KEY", 1700000000L, 34, "Android", "TV", "master");
        assertEquals(sign, TvAuthClient.signParams(p2, TvAuthClient.APPSEC));
        // 换 access_key 签名必变（非硬编码）
        Map<String, String> p3 = BiliClient.buildViewV2Params(
                "17", "28000", "OTHER", 1700000000L, 34, "Android", "TV", "master");
        assertFalse(sign.equals(TvAuthClient.signParams(p3, TvAuthClient.APPSEC)));
    }

    // ---------------------------------------------------------------- 四 ext 解析

    private static final String CARD_JSON = "{"
            + "\"card_id\":123456,\"card_type\":1,\"title\":\"t\",\"desc\":\"d\","
            + "\"auto_play\":true,"
            + "\"pgc_ext\":{\"entrance\":{\"title\":\"入口\",\"text\":\"看\",\"sub_title\":\"副\","
            + "\"img\":\"http://x/img.png\",\"jump_url\":\"https://www.bilibili.com/video/BV1\","
            + "\"score\":\"9.0\",\"buttons\":[{\"text\":\"b1\"}]},"
            + "\"entrance_v2\":{\"title\":\"v2\"},\"entrance_v3\":{}},"
            + "\"ugc_ext\":{\"up_ext\":{\"live_room\":\"https://live.bilibili.com/123?roomId=456&from=card\"}},"
            + "\"ad_ext\":{\"blue_link_ad\":[{\"title\":\"ad1\"},{\"title\":\"ad2\"}],"
            + "\"jump_url\":\"https://ad.example/1\",\"ott_jump_url\":\"https://ad.example/ott\"},"
            + "\"purchase_entry\":{\"button_text\":\"购买\",\"button_style\":\"1\",\"icon\":\"i.png\","
            + "\"icon_focus\":\"i2.png\",\"image_url\":\"img.png\",\"image_focus_url\":\"img2.png\","
            + "\"internal_track_id\":\"trk1\",\"jump_type\":\"1\",\"schema\":\"bilibili://pay\"},"
            + "\"live_ext\":{\"chat_title\":\"聊天\",\"popularity_text\":\"1.2万\"}"
            + "}";

    @Test
    public void parsesAllFourExtensions() {
        Models.AutoPlayCard card = GSON.fromJson(CARD_JSON, Models.AutoPlayCard.class);
        assertEquals(123456L, card.cardId);
        assertEquals(Boolean.TRUE, card.autoPlay);
        assertNotNull(card.liveExt);
        assertEquals("聊天", card.liveExt.chat_title);
        assertEquals("1.2万", card.liveExt.popularity_text);

        assertNotNull(card.pgcExt);
        assertNotNull(card.pgcExt.entrance);
        assertEquals("入口", card.pgcExt.entrance.title);
        assertEquals("https://www.bilibili.com/video/BV1", card.pgcExt.entrance.jumpUrl);
        assertEquals("9.0", card.pgcExt.entrance.score);
        assertEquals("副", card.pgcExt.entrance.subTitle);
        assertEquals(1, card.pgcExt.entrance.buttons.size());
        assertNotNull(card.pgcExt.entranceV2);
        assertNotNull(card.pgcExt.entranceV3);

        assertNotNull(card.ugcExt);
        assertNotNull(card.ugcExt.upExt);
        // live_room 是 String URL 串，不是对象
        assertEquals("https://live.bilibili.com/123?roomId=456&from=card",
                card.ugcExt.upExt.live_room);
        assertEquals(456L, Models.AutoPlayCard.extractRoomIdFromLiveRoom(card.ugcExt.upExt.live_room));

        assertNotNull(card.adExt);
        assertEquals(2, card.adExt.blueLinkAd.size());
        assertEquals("https://ad.example/1", card.adExt.jumpUrl);
        assertEquals("https://ad.example/ott", card.adExt.ottJumpUrl);

        assertNotNull(card.purchaseEntry);
        assertEquals("购买", card.purchaseEntry.buttonText);
        assertEquals("bilibili://pay", card.purchaseEntry.schema);
        assertEquals("trk1", card.purchaseEntry.internalTrackId);
    }

    @Test
    public void parsesCardWithoutExtensionsAsNullNotCrash() {
        Models.AutoPlayCard card = GSON.fromJson(
                "{\"card_id\":1,\"card_type\":2,\"title\":\"x\"}", Models.AutoPlayCard.class);
        assertEquals(1L, card.cardId);
        assertNull(card.pgcExt);
        assertNull(card.ugcExt);
        assertNull(card.adExt);
        assertNull(card.purchaseEntry);
        assertNull(card.liveExt);
        assertNull(card.autoPlay);
        assertNull(card.ugcExt == null ? null : card.ugcExt.upExt);
    }

    @Test
    public void parsesEmptyBlueLinkAdList() {
        Models.AutoPlayCard card = GSON.fromJson(
                "{\"ad_ext\":{\"blue_link_ad\":[]}}", Models.AutoPlayCard.class);
        assertNotNull(card.adExt);
        assertNotNull(card.adExt.blueLinkAd);
        assertEquals(0, card.adExt.blueLinkAd.size());
    }

    @Test
    public void envelopeCodeNonZeroIsErrorViaParseEnvelopeResponse() {
        BiliClient.EnvelopeParseResult<Models.AutoPlayCard> bad = BiliClient.parseEnvelopeResponse(
                "{\"code\":76346,\"message\":\"no\",\"data\":null}",
                new TypeToken<Models.Envelope<Models.AutoPlayCard>>() {
                }.getType());
        assertFalse(bad.isSuccess());
        assertNull(bad.data);
        assertTrue(bad.error.contains("code=76346"));

        BiliClient.EnvelopeParseResult<Models.AutoPlayCard> ok = BiliClient.parseEnvelopeResponse(
                "{\"code\":0,\"message\":\"success\",\"data\":" + CARD_JSON + "}",
                new TypeToken<Models.Envelope<Models.AutoPlayCard>>() {
                }.getType());
        assertTrue(ok.isSuccess());
        assertNotNull(ok.data);
        assertNotNull(ok.data.ugcExt);
        assertEquals(456L, Models.AutoPlayCard.extractRoomIdFromLiveRoom(
                ok.data.ugcExt.upExt.live_room));
    }

    // ---------------------------------------------------------------- roomId 提取

    @Test
    public void extractRoomIdNormalCases() {
        assertEquals(456L, Models.AutoPlayCard.extractRoomIdFromLiveRoom(
                "https://live.bilibili.com/123?roomId=456&from=card"));
        assertEquals(456L, Models.AutoPlayCard.extractRoomIdFromLiveRoom(
                "https://live.bilibili.com/?from=card&roomId=456"));
        assertEquals(123L, Models.AutoPlayCard.extractRoomIdFromLiveRoom(
                "https://live.bilibili.com/123?roomId=123#frag"));
        assertEquals(1L, Models.AutoPlayCard.extractRoomIdFromLiveRoom("?roomId=1"));
        assertEquals(99L, Models.AutoPlayCard.extractRoomIdFromLiveRoom(
                "?roomId=99&roomId=100")); // 首个命中
        assertEquals(0L, Models.AutoPlayCard.extractRoomIdFromLiveRoom("?roomId=0"));
    }

    @Test
    public void extractRoomIdPercentDecodedCases() {
        // roomId 值百分号编码：%34%35%36 = "456"，解码后解析
        assertEquals(456L, Models.AutoPlayCard.extractRoomIdFromLiveRoom(
                "https://live.bilibili.com/123?roomId=%34%35%36"));
        // 带其它参数（前/后）时仍命中解码后的 roomId
        assertEquals(456L, Models.AutoPlayCard.extractRoomIdFromLiveRoom(
                "https://live.bilibili.com/123?from=card&roomId=%34%35%36&extra=1"));
        assertEquals(456L, Models.AutoPlayCard.extractRoomIdFromLiveRoom(
                "https://live.bilibili.com/123?from=card&extra=1&roomId=%34%35%36"));
        // 混合明文与编码：%34 + "56" = "456"
        assertEquals(456L, Models.AutoPlayCard.extractRoomIdFromLiveRoom(
                "?roomId=%3456"));
        // 键名百分号编码：%72oomId = "roomId"
        assertEquals(456L, Models.AutoPlayCard.extractRoomIdFromLiveRoom(
                "?%72oomId=456&from=card"));
        // 解码后非数字仍为 -1（不抛、不误解析）
        assertEquals(-1L, Models.AutoPlayCard.extractRoomIdFromLiveRoom(
                "?roomId=%61%62%63")); // "abc"
    }

    @Test
    public void extractRoomIdBoundaryAndInvalidCases() {
        assertEquals(-1L, Models.AutoPlayCard.extractRoomIdFromLiveRoom(null));
        assertEquals(-1L, Models.AutoPlayCard.extractRoomIdFromLiveRoom(""));
        assertEquals(-1L, Models.AutoPlayCard.extractRoomIdFromLiveRoom(
                "https://live.bilibili.com/123")); // 无 ?
        assertEquals(-1L, Models.AutoPlayCard.extractRoomIdFromLiveRoom("?"));
        assertEquals(-1L, Models.AutoPlayCard.extractRoomIdFromLiveRoom(
                "https://live.bilibili.com/?from=card")); // 无 roomId
        assertEquals(-1L, Models.AutoPlayCard.extractRoomIdFromLiveRoom("?roomid=456")); // 大小写敏感
        assertEquals(-1L, Models.AutoPlayCard.extractRoomIdFromLiveRoom("?roomId=")); // 空值
        assertEquals(-1L, Models.AutoPlayCard.extractRoomIdFromLiveRoom("?roomId=abc")); // 非数字
        assertEquals(-1L, Models.AutoPlayCard.extractRoomIdFromLiveRoom("?roomId=12a3"));
        assertEquals(-1L, Models.AutoPlayCard.extractRoomIdFromLiveRoom("?roomId")); // 无 =
        assertEquals(-1L, Models.AutoPlayCard.extractRoomIdFromLiveRoom(
                "https://live.bilibili.com/123?from=roomId%3D456")); // 嵌在其它值里不算
    }

    // ---------------------------------------------------------------- PlayerActivity 接线

    @Test
    public void playerActivityFetchesViewV2OnlyOnReadyWithGenerationGuard() throws Exception {
        String src = readRepoFile("app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
        int ready = src.indexOf("public void onPlaybackStateChanged(int playbackState)");
        assertTrue(ready >= 0);
        String readyBranch = src.substring(ready, ready + 6000);
        assertTrue("STATE_READY must trigger view_v2 fetch",
                readyBranch.contains("maybeFetchViewV2ForReady()"));

        int start = src.indexOf("private void maybeFetchViewV2ForReady()");
        assertTrue(start >= 0);
        String method = src.substring(start, src.indexOf("private void openLiveFromEndPage", start));
        assertTrue(method.contains("BiliClient.fetchViewV2(cardType, objectId"));
        assertTrue("must capture generation before fetch", method.contains("final long gen = viewV2Gen"));
        assertTrue("callback must discard stale generation",
                method.contains("if (gen != viewV2Gen || isFinishing() || isDestroyed())"));
        assertTrue("must dedupe per generation+identity",
                method.contains("viewV2IssuedKey"));
        assertTrue("must only route roomId > 0", method.contains("if (roomId > 0)"));
        assertTrue("must route via existing openLiveFromEndPage",
                method.contains("openLiveFromEndPage(room)"));
        assertTrue("must extract roomId via pure function",
                method.contains("extractRoomIdFromLiveRoom"));
        assertTrue("must store parsed card", method.contains("lastViewV2Card = data"));
        // 39/53/59 不消费：方法内不得出现 entrance/blueLinkAd/purchaseEntry 的消费引用
        assertFalse(method.contains("blueLinkAd"));
        assertFalse(method.contains("purchaseEntry"));
        assertFalse(method.contains("pgcExt"));
        assertFalse(method.contains("entrance"));
        // PGC/直播不拉
        assertTrue(method.contains("if (isLive || epId > 0"));
    }

    @Test
    public void playerActivityBumpsViewV2GenerationOnContentChangeAndEpisodeSwitch()
            throws Exception {
        String src = readRepoFile("app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
        assertTrue("onNewIntent reset must bump viewV2Gen",
                src.contains("viewV2Gen++"));
        assertTrue("cutting a part must bump viewV2Gen",
                src.indexOf("viewV2Gen++", src.indexOf("viewV2Gen++") + 1) > 0);
    }

    // ---------------------------------------------------------------- helpers

    private static String readRepoFile(String repoRelativePath) throws Exception {
        java.io.File dir = new java.io.File(
                System.getProperty("user.dir", ".")).getAbsoluteFile();
        for (int depth = 0; depth < 10 && dir != null; depth++, dir = dir.getParentFile()) {
            java.io.File candidate = new java.io.File(dir, repoRelativePath);
            if (candidate.isFile()) {
                return new String(java.nio.file.Files.readAllBytes(candidate.toPath()),
                        java.nio.charset.StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError("Cannot locate repo file '" + repoRelativePath + "'");
    }
}
