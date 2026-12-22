package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * TRI-07 不感兴趣（34）/ TRI-06 直播举报（47）反馈面板 JVM 单测。
 *
 * <p>覆盖：入口门控（34 仅非直播 / 47 仅直播且 roomId>0）、feed 列表扁平化
 * （分组头、跳空/空白、typeId=group.id/content=String.valueOf(option.id) 映射来源）、
 * 直播原因过滤（原文保留）、提交参数派生（epType/scene/isAd 经 BiliClient helpers、
 * upid 缺省 0）、提交闸门与代际守卫、行2 末尾 47 的 XML 位置与 liveMenuRow2Items
 * 末位（35/40/41/8/51 相对序不变）。纯逻辑 + 真实源文件解析，无网络依赖。
 */
public class PlayerFeedbackPanelTest {

    @Test
    public void feedEntryVisibleOnlyForNonLive() {
        assertTrue(PlayerActivity.feedbackEntryVisible(false));
        assertFalse(PlayerActivity.feedbackEntryVisible(true));
    }

    @Test
    public void liveReportEntryVisibleOnlyForLiveWithRoomId() {
        assertTrue(PlayerActivity.liveReportEntryVisible(true, 12345L));
        assertFalse(PlayerActivity.liveReportEntryVisible(true, 0L));
        assertFalse(PlayerActivity.liveReportEntryVisible(true, -1L));
        assertFalse(PlayerActivity.liveReportEntryVisible(false, 12345L));
    }

    @Test
    public void flattenFeedFeedbackKeepsGroupAndOptionIdsAndHeaders() {
        FeedbackModels.FeedFeedbackData data = new FeedbackModels.FeedFeedbackData();
        data.list = new ArrayList<>();
        FeedbackModels.FeedFeedbackGroup g1 = new FeedbackModels.FeedFeedbackGroup();
        g1.id = 11;
        g1.type = "内容质量";
        g1.subTitle = "忽略";
        g1.content = new ArrayList<>();
        FeedbackModels.FeedFeedbackContent c1 = new FeedbackModels.FeedFeedbackContent();
        c1.id = 101;
        c1.content = "太水了";
        FeedbackModels.FeedFeedbackContent blank = new FeedbackModels.FeedFeedbackContent();
        blank.id = 102;
        blank.content = "  ";
        FeedbackModels.FeedFeedbackContent c2 = new FeedbackModels.FeedFeedbackContent();
        c2.id = 103;
        c2.content = "已看过";
        g1.content.add(c1);
        g1.content.add(blank);
        g1.content.add(c2);
        FeedbackModels.FeedFeedbackGroup g2 = new FeedbackModels.FeedFeedbackGroup();
        g2.id = 12;
        g2.type = "";
        g2.subTitle = "其他";
        g2.content = new ArrayList<>();
        FeedbackModels.FeedFeedbackContent c3 = new FeedbackModels.FeedFeedbackContent();
        c3.id = 201;
        c3.content = "不感兴趣";
        g2.content.add(c3);
        data.list.add(g1);
        data.list.add(g2);

        List<PlayerActivity.FeedbackRow> rows = PlayerActivity.flattenFeedFeedback(data);
        assertEquals(3, rows.size());
        assertEquals(11, rows.get(0).groupId);
        assertEquals(101, rows.get(0).optionId);
        assertEquals("太水了", rows.get(0).label);
        assertEquals("内容质量", rows.get(0).header);
        assertEquals(11, rows.get(1).groupId);
        assertEquals(103, rows.get(1).optionId);
        assertEquals(12, rows.get(2).groupId);
        assertEquals(201, rows.get(2).optionId);
        assertEquals("其他", rows.get(2).header);
    }

    @Test
    public void flattenFeedFeedbackEmptyAndNullSafe() {
        assertTrue(PlayerActivity.flattenFeedFeedback(null).isEmpty());
        assertTrue(PlayerActivity.flattenFeedFeedback(
                new FeedbackModels.FeedFeedbackData()).isEmpty());
        FeedbackModels.FeedFeedbackData data = new FeedbackModels.FeedFeedbackData();
        data.list = new ArrayList<>();
        FeedbackModels.FeedFeedbackGroup emptyGroup = new FeedbackModels.FeedFeedbackGroup();
        emptyGroup.id = 5;
        emptyGroup.content = null;
        data.list.add(emptyGroup);
        data.list.add(null);
        assertTrue(PlayerActivity.flattenFeedFeedback(data).isEmpty());
    }

    @Test
    public void liveFeedbackRowsKeepVerbatimReasonsAndSkipBlank() {
        FeedbackModels.LiveFeedbackData data = new FeedbackModels.LiveFeedbackData();
        data.title = "举报";
        data.subTitle = "请选择原因";
        data.contents = Arrays.asList("谩骂攻击", "", "  ", null, "色情低俗");
        List<PlayerActivity.FeedbackRow> rows = PlayerActivity.liveFeedbackRows(data);
        assertEquals(2, rows.size());
        assertEquals("谩骂攻击", rows.get(0).label);
        assertEquals("色情低俗", rows.get(1).label);
        assertEquals(-1, rows.get(0).groupId);
        assertTrue(PlayerActivity.liveFeedbackRows(null).isEmpty());
        assertTrue(PlayerActivity.liveFeedbackRows(
                new FeedbackModels.LiveFeedbackData()).isEmpty());
    }

    @Test
    public void submitParamsDeriveOfficialValuesAndDefaultUpid() {
        PlayerActivity.FeedFeedbackSubmitParams p = PlayerActivity
                .buildFeedFeedbackSubmitParams(1001L, 2002L, 3003L, 4004L, -1L,
                        11, 101, null, "", false);
        assertEquals(1001L, p.aid);
        assertEquals(2002L, p.cid);
        assertEquals(3003L, p.sid);
        assertEquals(4004L, p.epid);
        assertEquals(2, p.epType); // rawEpType null -> deriveFeedEpType -> 2
        assertEquals(0L, p.upid); // 缺省 0
        assertEquals(11, p.typeId);
        assertEquals("101", p.content);
        assertEquals(3, p.scene); // 空 spmid -> deriveFeedScene -> 3
        assertEquals("", p.spmid);
        assertEquals("", p.fromSpmid);
        assertEquals(0, p.isAd);
    }

    @Test
    public void submitParamsDeriveFromSpmidAndRawEpType() {
        PlayerActivity.FeedFeedbackSubmitParams p = PlayerActivity
                .buildFeedFeedbackSubmitParams(1L, 2L, 0L, 0L, 999L,
                        7, 42, Integer.valueOf(9), "ott-platform.ott-recommend.0.0", true);
        assertEquals(1, p.epType); // 9 -> 1
        assertEquals(1, p.scene); // 精确 ott-recommend.0.0 -> 1
        assertEquals(1, p.isAd);
        assertEquals(999L, p.upid);
        assertEquals("42", p.content);
    }

    @Test
    public void submitGateAndGenerationGuard() {
        assertTrue(PlayerActivity.canSubmitFeedback(true, false));
        assertFalse(PlayerActivity.canSubmitFeedback(true, true));
        assertFalse(PlayerActivity.canSubmitFeedback(false, false));
        assertTrue(PlayerActivity.isCurrentFeedbackGeneration(3, 3));
        assertFalse(PlayerActivity.isCurrentFeedbackGeneration(3, 4));
    }

    @Test
    public void reportIsLastRow2ChildAndLastLiveMenuItem() throws Exception {
        Document doc = parsePlayerLayout();
        Element row2 = findById(doc, "player_menu_row2");
        assertNotNull("layout missing player_menu_row2", row2);
        List<String> ids = directChildIds(row2);
        assertEquals("btn_menu_report must be last row2 child", "btn_menu_report",
                ids.get(ids.size() - 1));
        // 官方直播行0 序 35/40/41/8/51 的相对序在 row2 中保持
        int iDm = ids.indexOf("btn_menu_danmaku"); // 弹幕运行时迁入行2，非 XML 子节点
        assertTrue("danmaku is moved at runtime, not an XML row2 child", iDm < 0);
        int booking = ids.indexOf("btn_menu_live_booking");
        int square = ids.indexOf("btn_menu_live_square");
        int quality = ids.indexOf("btn_menu_quality");
        int phone = ids.indexOf("btn_menu_watch_phone");
        assertTrue(booking >= 0 && square > booking && quality > square && phone > quality);

        String java = readRepoFile("app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
        Matcher m = Pattern.compile(
                "liveMenuRow2Items\\s*=\\s*new\\s+View\\s*\\[\\]\\s*\\{([^}]*)\\}",
                Pattern.DOTALL).matcher(java);
        assertTrue("liveMenuRow2Items initializer not found", m.find());
        List<String> fields = new ArrayList<>();
        Matcher fm = Pattern.compile("\\bbtnMenu[A-Za-z0-9_]+\\b").matcher(m.group(1));
        while (fm.find()) {
            fields.add(fm.group());
        }
        assertEquals("btnMenuReport must be last liveMenuRow2Items",
                "btnMenuReport", fields.get(fields.size() - 1));
        int bookingF = fields.indexOf("btnMenuLiveBooking");
        int squareF = fields.indexOf("btnMenuLiveSquare");
        int qualityF = fields.indexOf("btnMenuQuality");
        int phoneF = fields.indexOf("btnMenuWatchPhone");
        assertTrue(bookingF >= 0 && squareF > bookingF && qualityF > squareF
                && phoneF > qualityF);
    }

    @Test
    public void feedbackPanelOverlayExistsInLayout() throws Exception {
        Document doc = parsePlayerLayout();
        assertNotNull(findById(doc, "feedback_panel_overlay"));
        assertNotNull(findById(doc, "feedback_panel_list"));
        assertNotNull(findById(doc, "tv_feedback_panel_title"));
        assertNotNull(findById(doc, "tv_feedback_panel_status"));
        assertNotNull(findById(doc, "btn_feedback_retry"));
    }

    @Test
    public void feedSnapshotCapturesOpenTimeValues() {
        long aid = 1001L;
        long cid = 2002L;
        PlayerActivity.FeedFeedbackSnapshot snap = PlayerActivity
                .captureFeedFeedbackSnapshot(aid, cid, 3003L, 4004L, 999L);
        // 模拟切集后可变字段变化：快照不得随之改变（提交/拉取以打开时为准）。
        aid = 5555L;
        cid = 6666L;
        assertEquals(1001L, snap.aid);
        assertEquals(2002L, snap.cid);
        assertEquals(3003L, snap.sid);
        assertEquals(4004L, snap.epid);
        assertEquals(999L, snap.upid);
    }

    @Test
    public void feedFeedbackTypeIdValidRejectsNonPositive() {
        assertFalse(PlayerActivity.feedFeedbackTypeIdValid(0));
        assertFalse(PlayerActivity.feedFeedbackTypeIdValid(-1));
        assertTrue(PlayerActivity.feedFeedbackTypeIdValid(1));
        assertTrue(PlayerActivity.feedFeedbackTypeIdValid(11));
        // groupId<=0 经 build 派生后 typeId<=0，提交分支必须拦截不发请求。
        assertFalse(PlayerActivity.feedFeedbackTypeIdValid(PlayerActivity
                .buildFeedFeedbackSubmitParams(1L, 2L, 0L, 0L, 0L, 0, 101, null, "", false)
                .typeId));
        assertFalse(PlayerActivity.feedFeedbackTypeIdValid(PlayerActivity
                .buildFeedFeedbackSubmitParams(1L, 2L, 0L, 0L, 0L, -3, 101, null, "", false)
                .typeId));
    }

    @Test
    public void liveFeedbackTitleSubtitleRenderingHelpers() {
        assertEquals("举报标题",
                PlayerActivity.liveFeedbackPanelTitle("  举报标题  ", "回退标题"));
        assertEquals("回退标题",
                PlayerActivity.liveFeedbackPanelTitle("  ", "回退标题"));
        assertEquals("回退标题",
                PlayerActivity.liveFeedbackPanelTitle(null, "回退标题"));
        assertEquals("", PlayerActivity.liveFeedbackPanelTitle("", null));
        assertEquals("副标题", PlayerActivity.liveFeedbackPanelSubtitle("  副标题 "));
        assertEquals("", PlayerActivity.liveFeedbackPanelSubtitle(null));
        assertEquals("", PlayerActivity.liveFeedbackPanelSubtitle("  "));
    }

    @Test
    public void feedSubmitAndFetchUseOpenTimeSnapshot() throws Exception {
        String java = readRepoFile("app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
        String openBody = methodBody(java, "private void openFeedFeedbackPanel()");
        assertTrue("open must capture snapshot before opening skeleton",
                openBody.indexOf("captureFeedFeedbackSnapshot(") >= 0
                        && openBody.indexOf("captureFeedFeedbackSnapshot(")
                        < openBody.indexOf("openFeedbackPanelSkeleton("));
        String submitBody = methodBody(java, "private void submitFeedFeedback(FeedbackRow row)");
        assertTrue(submitBody.contains("feedbackFeedSnapshot"));
        assertTrue(submitBody.contains("snapshot.aid"));
        assertTrue(submitBody.contains("snapshot.cid"));
        assertTrue(submitBody.contains("snapshot.sid"));
        assertTrue(submitBody.contains("snapshot.epid"));
        assertFalse("submit must not re-read live aid",
                submitBody.contains("currentFeedbackAid()"));
        assertFalse("submit must not re-read live cid",
                submitBody.contains("currentFeedbackCid()"));
        assertTrue("typeId<=0 guard must precede submit call",
                submitBody.indexOf("feedFeedbackTypeIdValid(p.typeId)") >= 0
                        && submitBody.indexOf("feedFeedbackTypeIdValid(p.typeId)")
                        < submitBody.indexOf("submitTvFeedFeedback("));
        String loadBody = methodBody(java, "private void loadFeedFeedback()");
        assertTrue(loadBody.contains("snapshot.aid"));
        assertFalse("fetch must not re-read live aid",
                loadBody.contains("currentFeedbackAid()"));
    }

    @Test
    public void liveFeedbackSuccessRendersTitleAndSubtitle() throws Exception {
        String java = readRepoFile("app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
        String loadBody = methodBody(java, "private void loadLiveFeedback()");
        assertTrue(loadBody.contains("liveFeedbackPanelTitle("));
        assertTrue(loadBody.contains("liveFeedbackPanelSubtitle("));
        assertTrue(loadBody.contains("tvFeedbackPanelTitle.setText("));
        assertTrue(loadBody.contains("tvFeedbackPanelSubtitle.setText("));
        assertTrue(loadBody.contains("data.title"));
        assertTrue(loadBody.contains("data.subTitle"));
    }

    @Test
    public void silentCloseInvalidatesGenerationWithoutRevivingMenu() throws Exception {
        String java = readRepoFile("app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
        String body = methodBody(java, "private void closeFeedbackPanelSilently()");
        assertTrue(body.contains("feedbackGen++"));
        assertTrue(body.contains("feedbackPanelOpen = false"));
        assertTrue(body.contains("feedbackSubmitting = false"));
        assertTrue(body.contains("feedbackKind = 0"));
        assertTrue(body.contains("feedbackFeedSnapshot = null"));
        assertTrue(body.contains("View.GONE"));
        assertTrue(body.contains("removeAllViews()"));
        assertTrue(body.contains("clearActivityFocus()"));
        assertFalse("silent close must not revive the menu",
                body.contains("showMenu()"));
        assertFalse("silent close must not steal focus",
                body.contains("requestFocus("));
    }

    @Test
    public void liveEndedPageSilentlyClosesFeedbackBeforeShowing() throws Exception {
        String java = readRepoFile("app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
        String body = methodBody(java, "private void showLiveEndedPage()");
        assertTrue("live end page must silently close feedback",
                body.contains("closeFeedbackPanelSilently()"));
        assertTrue("silent close must precede end-page visibility",
                body.indexOf("closeFeedbackPanelSilently()")
                        < body.indexOf("liveEndPage.setVisibility(View.VISIBLE)"));
    }

    @Test
    public void autoAdvanceAndEpisodeSwitchesSilentlyCloseFeedback() throws Exception {
        String java = readRepoFile("app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
        String endedBody = methodBody(java, "private void handleVodEndedByPlayMode()");
        assertTrue(endedBody.contains("closeFeedbackPanelSilently()"));
        assertTrue("auto-advance guard must run before play-mode dispatch",
                endedBody.indexOf("closeFeedbackPanelSilently()")
                        < endedBody.indexOf("endedAction("));
        String[] switchSigs = {
                "private void switchToEpisode(int index)",
                "private void switchToPgcEpisode(int index)",
                "private void switchToPgcEpisodeDirect(Episode ep)"};
        for (String sig : switchSigs) {
            String body = methodBody(java, sig);
            assertTrue(sig + " must silently close feedback",
                    body.contains("closeFeedbackPanelSilently()"));
            assertTrue(sig + " silent close must precede restartPlayback()",
                    body.indexOf("closeFeedbackPanelSilently()")
                            < body.indexOf("restartPlayback()"));
        }
    }

    @Test
    public void reportButtonHasFocusTint() throws Exception {
        String java = readRepoFile("app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
        String body = methodBody(java, "private void wireMenuControls()");
        // TRI-33：46 更多与 47 举报同为仅直播数组项，一并补 tint（聚焦文字转白）
        assertTrue("btnMenuReport/btnMenuMore must be focus-tinted like other menu items",
                body.contains("focusTint(new View[]{btnMenuReport, btnMenuMore})"));
    }

    @Test
    public void staleMissing34CommentsRemoved() throws Exception {
        String java = readRepoFile("app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
        String xml = readRepoFile("app/src/main/res/layout/activity_player.xml");
        String strings = readRepoFile("app/src/main/res/values/strings_player.xml");
        assertFalse(java.contains("因无 BiliClient 写端点暂缺"));
        assertFalse(xml.contains("因无写端点暂缺"));
        assertFalse(xml.contains("暂缺该槽"));
        assertFalse(xml.contains("47 举报无实现"));
        assertFalse(strings.contains("因无 BiliClient\n         写端点暂缺"));
        assertFalse(strings.contains("因无写端点暂缺"));
    }

    /** 提取方法体（从签名后的第一个 '{' 按大括号配平取到匹配 '}'），供源结构断言。 */
    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue("method not found: " + signature, start >= 0);
        int brace = source.indexOf('{', start);
        assertTrue("method body not found: " + signature, brace >= 0);
        int depth = 0;
        boolean inString = false;
        for (int i = brace; i < source.length(); i++) {
            char c = source.charAt(i);
            if (inString) {
                if (c == '\\') {
                    i++; // 跳过转义字符
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (c == '"') {
                inString = true;
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return source.substring(brace + 1, i);
                }
            }
        }
        throw new AssertionError("unbalanced braces in method: " + signature);
    }

    private static String readRepoFile(String repoRelativePath) throws Exception {
        return new String(Files.readAllBytes(
                locateRepoFile(repoRelativePath).toPath()), StandardCharsets.UTF_8);
    }

    private static Document parsePlayerLayout() throws Exception {
        File file = locateRepoFile("app/src/main/res/layout/activity_player.xml");
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(false);
        return factory.newDocumentBuilder().parse(file);
    }

    private static File locateRepoFile(String repoRelativePath) {
        File dir = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        for (int depth = 0; depth < 10 && dir != null; depth++, dir = dir.getParentFile()) {
            File candidate = new File(dir, repoRelativePath);
            if (candidate.isFile()) {
                return candidate;
            }
        }
        throw new AssertionError("Cannot locate repo file '" + repoRelativePath + "'");
    }

    private static String idName(Element e) {
        String raw = e.getAttribute("android:id");
        if (raw == null) {
            return "";
        }
        if (raw.startsWith("@+id/")) {
            return raw.substring("@+id/".length());
        }
        if (raw.startsWith("@id/")) {
            return raw.substring("@id/".length());
        }
        return raw;
    }

    private static Element findById(Document doc, String id) {
        NodeList all = doc.getElementsByTagName("*");
        for (int i = 0; i < all.getLength(); i++) {
            Node n = all.item(i);
            if (n instanceof Element && id.equals(idName((Element) n))) {
                return (Element) n;
            }
        }
        return null;
    }

    private static List<String> directChildIds(Element parent) {
        List<String> ids = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element) {
                String id = idName((Element) n);
                if (!id.isEmpty()) {
                    ids.add(id);
                }
            }
        }
        return ids;
    }
}
