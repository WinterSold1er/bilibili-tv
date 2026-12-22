package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 稍后再看 JVM 单测（零 Android）：WatchLaterLogic 解析（官方形状样例）、
 * 分页 hasMore、去重追加、封面兜底、点击决策、空态文案选择、URL 构建、
 * BiliClient 分页 URL/脱敏、源码接线（Mine 点击 / Manifest / Activity）。
 */
public class WatchLaterTest {

    private static final String OFFICIAL_SHAPE =
            "{\"code\":0,\"message\":\"\",\"data\":{"
                    + "\"cards\":["
                    + "{\"card_id\":12345,\"card_type\":1,\"title\":\"测试视频\","
                    + "\"desc\":\"UP 主简介\",\"subtitle\":\"第 1 集\","
                    + "\"horizontal_url\":\"https://i0.hdslb.com/h.jpg\","
                    + "\"vertical_url\":\"https://i0.hdslb.com/v.jpg\","
                    + "\"cornermark\":{\"text\":\"完结\"},"
                    + "\"uploader\":{\"up_name\":\"测试 UP\",\"up_mid\":42}},"
                    + "{\"card_id\":678,\"card_type\":2,\"title\":\"第二条\","
                    + "\"horizontal_url\":\"\",\"vertical_url\":\"https://i1.hdslb.com/v2.jpg\"}"
                    + "],"
                    + "\"page\":{\"num\":1,\"pages\":3,\"size\":2,\"total\":5}}}";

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

    private static Models.AutoPlayCard card(long id) {
        Models.AutoPlayCard c = new Models.AutoPlayCard();
        c.cardId = id;
        return c;
    }

    // ------------------------------------------------------------ 解析

    @Test
    public void parseOfficialShapeMapsAllEvidenceFields() {
        Models.WatchLaterContent content = WatchLaterLogic.parseResponse(OFFICIAL_SHAPE);
        assertNotNull(content);
        assertNotNull(content.cards);
        assertEquals(2, content.cards.size());

        Models.AutoPlayCard first = content.cards.get(0);
        assertEquals(12345L, first.cardId);
        assertEquals(1, first.cardType);
        assertEquals("测试视频", first.title);
        assertEquals("UP 主简介", first.desc);
        assertEquals("第 1 集", first.subtitle);
        assertEquals("https://i0.hdslb.com/h.jpg", first.horizontalUrl);
        assertEquals("https://i0.hdslb.com/v.jpg", first.verticalUrl);
        assertNotNull(first.cornermark);
        assertEquals("完结", first.cornermark.text);
        assertNotNull(first.uploader);
        assertEquals("测试 UP", first.uploader.upName);
        assertEquals(42L, first.uploader.upMid);

        // 缺失字段容错：第二条无 desc/subtitle/cornermark/uploader → null 不抛
        Models.AutoPlayCard second = content.cards.get(1);
        assertEquals(678L, second.cardId);
        assertNull(second.desc);
        assertNull(second.subtitle);
        assertNull(second.cornermark);
        assertNull(second.uploader);

        assertNotNull(content.page);
        assertEquals(1, content.page.num);
        assertEquals(3, content.page.pages);
        assertEquals(2, content.page.size);
        assertEquals(5, content.page.total);
    }

    @Test
    public void parseEmptyListIsSuccessWithEmptyCards() {
        Models.WatchLaterContent content = WatchLaterLogic.parseResponse(
                "{\"code\":0,\"message\":\"\",\"data\":{\"cards\":[],"
                        + "\"page\":{\"num\":1,\"pages\":1,\"size\":0,\"total\":0}}}");
        assertNotNull(content);
        assertNotNull(content.cards);
        assertTrue(content.cards.isEmpty());
        assertEquals(1, content.page.pages);
    }

    @Test
    public void parseCardsNullAndPageNullTolerated() {
        Models.WatchLaterContent content = WatchLaterLogic.parseResponse(
                "{\"code\":0,\"data\":{}}");
        assertNotNull(content);
        assertNull(content.cards);
        assertNull(content.page);
    }

    @Test
    public void parseNonZeroCodeReturnsNullAndKeepsMessage() {
        assertNull(WatchLaterLogic.parseResponse(
                "{\"code\":-101,\"message\":\"账号未登录\",\"data\":null}"));
        WatchLaterLogic.Parsed parsed = WatchLaterLogic.parseEnvelope(
                "{\"code\":-101,\"message\":\"账号未登录\",\"data\":null}");
        assertFalse(parsed.isSuccess());
        assertEquals(-101, parsed.code);
        assertEquals("账号未登录", parsed.message);
        assertNull(parsed.content);
    }

    @Test
    public void parseMalformedAndBlankReturnNullWithoutThrowing() {
        assertNull(WatchLaterLogic.parseResponse(null));
        assertNull(WatchLaterLogic.parseResponse(""));
        assertNull(WatchLaterLogic.parseResponse("   "));
        assertNull(WatchLaterLogic.parseResponse("{not json"));
        assertNull(WatchLaterLogic.parseResponse("[1,2,3]"));
        assertNull(WatchLaterLogic.parseResponse("{\"code\":0}")); // data 缺失
        assertNull(WatchLaterLogic.parseResponse("{\"code\":0,\"data\":null}"));
        assertFalse(WatchLaterLogic.parseEnvelope("{bad").isSuccess());
    }

    // ------------------------------------------------------------ 分页

    private static Models.WatchLaterContent.WatchPage page(int num, int pages,
                                                           int total) {
        Models.WatchLaterContent.WatchPage p = new Models.WatchLaterContent.WatchPage();
        p.num = num;
        p.pages = pages;
        p.total = total;
        return p;
    }

    @Test
    public void hasMoreUsesPagesWhenPresent() {
        List<Models.AutoPlayCard> cards = Arrays.asList(card(1), card(2));
        assertTrue(WatchLaterLogic.hasMore(cards, page(1, 3, 5), 100));
        assertTrue(WatchLaterLogic.hasMore(cards, page(2, 3, 5), 100));
        assertFalse(WatchLaterLogic.hasMore(cards, page(3, 3, 5), 100));
        assertFalse(WatchLaterLogic.hasMore(cards, page(1, 1, 1), 100));
    }

    @Test
    public void hasMoreFallsBackToTotalAndFullPage() {
        List<Models.AutoPlayCard> full = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            full.add(card(i + 1));
        }
        List<Models.AutoPlayCard> shortList = Arrays.asList(card(1), card(2));
        // 无 pages（0）但有 total：num*ps < total
        assertTrue(WatchLaterLogic.hasMore(full, page(1, 0, 250), 100));
        assertFalse(WatchLaterLogic.hasMore(full, page(3, 0, 250), 100));
        // 无 page：满页才可能有下一页
        assertTrue(WatchLaterLogic.hasMore(full, null, 100));
        assertFalse(WatchLaterLogic.hasMore(shortList, null, 100));
        assertFalse(WatchLaterLogic.hasMore(shortList, page(1, 0, 0), 100));
    }

    @Test
    public void hasMoreNonPositiveNumTreatedAsFirstScreen() {
        // 畸形 num<=0 不得走 0<pages 判 true 多拉一页：无可用 total 时
        // 按首屏满页口径（cards.size()>=ps），有 total 时按首屏 1*ps<total。
        List<Models.AutoPlayCard> full = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            full.add(card(i + 1));
        }
        List<Models.AutoPlayCard> shortList = Arrays.asList(card(1), card(2));
        assertFalse(WatchLaterLogic.hasMore(shortList, page(0, 3, 0), 100));
        assertFalse(WatchLaterLogic.hasMore(shortList, page(-1, 3, 0), 100));
        assertTrue(WatchLaterLogic.hasMore(full, page(0, 3, 0), 100));
        assertTrue(WatchLaterLogic.hasMore(full, page(0, 0, 250), 100));
        assertFalse(WatchLaterLogic.hasMore(full, page(0, 0, 100), 100));
        assertTrue(WatchLaterLogic.hasMore(shortList, page(0, 3, 250), 100));
    }

    @Test
    public void hasMoreEmptyCardsIsFalse() {
        assertFalse(WatchLaterLogic.hasMore(null, page(1, 5, 10), 100));
        assertFalse(WatchLaterLogic.hasMore(new ArrayList<>(), page(1, 5, 10), 100));
    }

    // ------------------------------------------------------------ 去重

    @Test
    public void dedupeAppendKeepsOrderAndDropsDuplicates() {
        List<Models.AutoPlayCard> existing = Arrays.asList(card(1), card(2), card(3));
        List<Models.AutoPlayCard> next = Arrays.asList(card(3), card(4), card(2), card(5));
        List<Models.AutoPlayCard> merged = WatchLaterLogic.dedupeAppend(existing, next);
        assertEquals(Arrays.asList(1L, 2L, 3L, 4L, 5L),
                Arrays.asList(merged.get(0).cardId, merged.get(1).cardId,
                        merged.get(2).cardId, merged.get(3).cardId, merged.get(4).cardId));
        // 不修改入参
        assertEquals(3, existing.size());
        assertEquals(4, next.size());
    }

    @Test
    public void dedupeAppendNullInputsAndNonPositiveIdsKept() {
        assertTrue(WatchLaterLogic.dedupeAppend(null, null).isEmpty());
        List<Models.AutoPlayCard> merged =
                WatchLaterLogic.dedupeAppend(null, Arrays.asList(card(0), card(0), card(-1)));
        assertEquals(3, merged.size()); // card_id<=0 不参与去重
        List<Models.AutoPlayCard> fromEmpty =
                WatchLaterLogic.dedupeAppend(new ArrayList<>(), Arrays.asList(card(9), card(9)));
        assertEquals(1, fromEmpty.size());
    }

    // ------------------------------------------------------------ 封面/点击/空态

    @Test
    public void coverPrefersHorizontalThenVertical() {
        Models.AutoPlayCard both = card(1);
        both.horizontalUrl = "https://h";
        both.verticalUrl = "https://v";
        assertEquals("https://h", WatchLaterLogic.coverUrl(both));

        Models.AutoPlayCard verticalOnly = card(2);
        verticalOnly.horizontalUrl = "";
        verticalOnly.verticalUrl = "https://v";
        assertEquals("https://v", WatchLaterLogic.coverUrl(verticalOnly));

        Models.AutoPlayCard blankHorizontal = card(3);
        blankHorizontal.horizontalUrl = "  ";
        blankHorizontal.verticalUrl = "https://v2";
        assertEquals("https://v2", WatchLaterLogic.coverUrl(blankHorizontal));

        assertNull(WatchLaterLogic.coverUrl(card(4)));
        assertNull(WatchLaterLogic.coverUrl(null));
    }

    @Test
    public void clickDecisionPlayOnlyForPositiveCardId() {
        assertEquals(WatchLaterLogic.ClickAction.PLAY,
                WatchLaterLogic.clickAction(card(123)));
        assertEquals(WatchLaterLogic.ClickAction.TOAST_UNPLAYABLE,
                WatchLaterLogic.clickAction(card(0)));
        assertEquals(WatchLaterLogic.ClickAction.TOAST_UNPLAYABLE,
                WatchLaterLogic.clickAction(card(-8)));
        assertEquals(WatchLaterLogic.ClickAction.TOAST_UNPLAYABLE,
                WatchLaterLogic.clickAction(null));
    }

    @Test
    public void emptyKeyAndAccessKeyRules() {
        assertEquals("no_watch_later_data", WatchLaterLogic.emptyKey(true));
        assertEquals("not_login_watch_later", WatchLaterLogic.emptyKey(false));
        assertEquals("KEY", WatchLaterLogic.accessKeyForRequest(true, "KEY"));
        assertEquals("", WatchLaterLogic.accessKeyForRequest(true, null));
        assertEquals("", WatchLaterLogic.accessKeyForRequest(false, "KEY")); // Cookie ≠ access_key
    }

    @Test
    public void subtitleAndMetaUseEvidenceFieldsOnly() {
        Models.WatchLaterContent content = WatchLaterLogic.parseResponse(OFFICIAL_SHAPE);
        assertEquals("第 1 集", WatchLaterLogic.subtitleText(content.cards.get(0)));
        assertEquals("完结 · 测试 UP", WatchLaterLogic.metaText(content.cards.get(0)));
        assertEquals("", WatchLaterLogic.subtitleText(content.cards.get(1)));
        assertEquals("", WatchLaterLogic.metaText(content.cards.get(1)));
        assertEquals("", WatchLaterLogic.metaText(null));
    }

    // ------------------------------------------------------------ URL

    @Test
    public void buildUrlClampsAndDefaults() {
        String url = WatchLaterLogic.buildUrl("https://api.bilibili.com", "K", 0, 0, null);
        assertEquals("https://api.bilibili.com/x/tv/to_views?access_key=K&pn=1&ps=100"
                + "&login_guide_type=0", url);
        String nullKey = WatchLaterLogic.buildUrl("https://api.bilibili.com", null, 2, 100, "1");
        assertTrue(nullKey.contains("access_key=&pn=2&ps=100&login_guide_type=1"));
        assertTrue(WatchLaterLogic.buildUrl("https://api.bilibili.com", "a b&c", 1, 100, "0")
                .contains("access_key=a+b%26c"));
    }

    @Test
    public void biliClientPagedUrlUsesOfficialPageSize100() {
        String url = BiliClient.watchLaterUrl("KEY1", 2, 100);
        assertTrue(url.contains("/x/tv/to_views"));
        assertTrue(url.contains("access_key=KEY1"));
        assertTrue(url.contains("&pn=2&ps=100&login_guide_type=0"));
        // 旧二参版 ps=50 保留
        assertTrue(BiliClient.watchLaterUrl("KEY1", 1).contains("&ps=50&login_guide_type=0"));
        assertTrue(BiliClient.watchLaterUrl(null, 1).endsWith("access_key=&pn=1&ps=50&login_guide_type=0"));
        // 脱敏：access_key 不进日志原文
        String redacted = BiliClient.redactAccessKey(url);
        assertTrue(redacted.contains("access_key=***"));
        assertFalse(redacted.contains("KEY1"));
    }

    // ------------------------------------------------------------ 源码接线

    @Test
    public void mineClickRoutesLoginWhenLoggedOutAndWatchLaterWhenLoggedIn()
            throws Exception {
        String mine = readRepo("app/src/main/java/com/wintersold1er/bilitv/MineActivity.java");
        int start = mine.indexOf("if (containerWatchLater != null)");
        assertTrue(start >= 0);
        int end = mine.indexOf("if (containerHot != null)", start);
        String block = mine.substring(start, end > 0 ? end : Math.min(mine.length(), start + 1200));
        assertTrue(block.contains("MinePageLogic.isLoggedIn(AuthSession.isLogin(), TvAuthStore.isValid())"));
        assertTrue(block.contains("new Intent(this, LoginActivity.class)"));
        assertTrue(block.contains("new Intent(this, WatchLaterActivity.class)"));
        assertFalse(block.contains("Phase 2 not implemented"));
    }

    @Test
    public void manifestRegistersWatchLaterActivity() throws Exception {
        String manifest = readRepo("app/src/main/AndroidManifest.xml");
        int start = manifest.indexOf("android:name=\".WatchLaterActivity\"");
        assertTrue("WatchLaterActivity 未注册", start >= 0);
        String block = manifest.substring(start, manifest.indexOf("</activity>", start));
        assertTrue(block.contains("android:exported=\"false\""));
        assertTrue(block.contains("android:screenOrientation=\"landscape\""));
        assertTrue(block.contains("android:theme=\"@style/Theme.BiliTV.Fullscreen\""));
        assertTrue(block.contains("configChanges=\"keyboard|keyboardHidden|navigation|orientation|screenSize|uiMode|smallestScreenSize|screenLayout|density\""));
    }

    @Test
    public void activityWiresPlayerExtraPaginationAndOfficialEmptyStrings()
            throws Exception {
        String act = readRepo("app/src/main/java/com/wintersold1er/bilitv/WatchLaterActivity.java");
        assertTrue(act.contains("extends ScaledActivityBase"));
        assertTrue(act.contains("PlayerActivity.EXTRA_AID"));
        assertTrue(act.contains("BiliClient.fetchWatchLaterPaged"));
        assertTrue(act.contains("WatchLaterLogic.PAGE_SIZE_DEFAULT"));
        assertTrue(act.contains("WatchLaterLogic.dedupeAppend"));
        assertTrue(act.contains("WatchLaterLogic.hasMore"));
        assertTrue(act.contains("WatchLaterLogic.coverUrl"));
        assertTrue(act.contains("R.string.no_watch_later_data"));
        assertTrue(act.contains("R.string.not_login_watch_later"));
        assertTrue(act.contains("R.string.watch_later_unplayable"));
        assertTrue(act.contains("new GridLayoutManager(this, SPAN_COUNT)"));
        // loading 态 showState 不传文案时须显示加载文案而非保留旧文案。
        int ssStart = act.indexOf("private void showState(");
        int ssEnd = act.indexOf("private void hideState()", ssStart);
        assertTrue(ssStart >= 0 && ssEnd > ssStart);
        assertTrue(act.substring(ssStart, ssEnd).contains("R.string.loading"));

        String strings = readRepo("app/src/main/res/values/strings_watch_later.xml");
        assertTrue(strings.contains("<string name=\"watch_later_title\">稍后再看</string>"));
        assertTrue(strings.contains("<string name=\"no_watch_later_data\">什么都没有哦~可在手机上添加</string>"));
        assertTrue(strings.contains("<string name=\"not_login_watch_later\">登录后查看你的稍后再看内容</string>"));
    }
}
