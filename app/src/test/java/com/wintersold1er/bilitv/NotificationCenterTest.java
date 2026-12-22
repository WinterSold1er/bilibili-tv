package com.wintersold1er.bilitv;

import static org.junit.Assert.assertArrayEquals;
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
import java.util.List;

/**
 * 通知中心（code 14）JVM 单测：
 * Tab→type 映射、分页游标 / 空态判定、官方 JSON 字段解析（list / has_read_all /
 * cursor_id / has_read / jump_url / live_ext）、jump_url 判定、已读本地状态、
 * BiliClient URL 构建与脱敏、Mine/Manifest/活动接线源码断言。
 */
public class NotificationCenterTest {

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

    private static String segment(String src, String start, String end) {
        int s = src.indexOf(start);
        if (s < 0) {
            return "";
        }
        int e = end == null ? src.length() : src.indexOf(end, s + start.length());
        return e < 0 ? src.substring(s) : src.substring(s, e);
    }

    private static Models.Notification note(int id, int hasRead) {
        Models.Notification n = new Models.Notification();
        n.id = id;
        n.hasRead = hasRead;
        return n;
    }

    private static Models.NotificationsResponse response(String json) {
        Models.NotificationsResponse r = NotificationCenterLogic.parseNotificationsResponse(json);
        assertNotNull("response must parse: " + json, r);
        return r;
    }

    private static final String SAMPLE =
            "{\"code\":0,\"message\":\"0\",\"data\":{"
                    + "\"list\":["
                    + "{\"id\":101,\"title\":\"系统维护\",\"content\":\"今晚维护\","
                    + "\"cover\":\"https://example.com/c.jpg\","
                    + "\"jump_url\":\"https://example.com/notice\","
                    + "\"card_type\":2,\"type\":1,\"has_read\":0,\"send_ts\":1735000000,"
                    + "\"send_ts_text\":\"今天 12:00\","
                    + "\"live_ext\":{\"live_status\":1,\"end_toast\":\"已结束\"}},"
                    + "{\"id\":102,\"title\":\"预约\",\"content\":\"开播提醒\","
                    + "\"jump_url\":\"\",\"type\":2,\"has_read\":1,\"send_ts\":1734990000}"
                    + "],"
                    + "\"cursor\":{\"cursor_id\":42,\"ps\":20,\"type\":1},"
                    + "\"has_read_all\":1}}";

    // ------------------------------------------------------------ Tab / type

    @Test
    public void tabTypeMappingMatchesOfficialFragments() {
        assertEquals(1, NotificationCenterLogic.tabTypeForIndex(0));
        assertEquals(2, NotificationCenterLogic.tabTypeForIndex(1));
        assertEquals(-1, NotificationCenterLogic.tabTypeForIndex(2));
        assertEquals(-1, NotificationCenterLogic.tabTypeForIndex(-1));
        assertEquals(0, NotificationCenterLogic.tabIndexForType(1));
        assertEquals(1, NotificationCenterLogic.tabIndexForType(2));
        assertEquals(-1, NotificationCenterLogic.tabIndexForType(3));
        assertEquals(-1, NotificationCenterLogic.tabIndexForType(0));
        assertTrue(NotificationCenterLogic.isValidType(1));
        assertTrue(NotificationCenterLogic.isValidType(2));
        assertFalse(NotificationCenterLogic.isValidType(0));
        assertEquals(0, NotificationCenterLogic.INITIAL_CURSOR_ID);
        assertEquals(2, NotificationCenterLogic.TAB_COUNT);
        assertEquals("", NotificationCenterLogic.accessKeyOrEmpty(null));
        assertEquals("abc", NotificationCenterLogic.accessKeyOrEmpty("abc"));
    }

    // ------------------------------------------------------------ 解析

    @Test
    public void parsesOfficialJsonFieldNames() {
        Models.NotificationsResponse r = response(SAMPLE);
        assertEquals(2, r.notifications.size());
        Models.Notification first = r.notifications.get(0);
        assertEquals(101, first.id);
        assertEquals("系统维护", first.title);
        assertEquals("今晚维护", first.content);
        assertEquals("https://example.com/c.jpg", first.cover);
        assertEquals("https://example.com/notice", first.jumpUrl);
        assertEquals(Integer.valueOf(2), first.cardType);
        assertEquals(1, first.type);
        assertEquals(0, first.hasRead);
        assertEquals(1735000000, first.sendTs);
        assertEquals("今天 12:00", first.sendTsText);
        assertNotNull(first.liveExt);
        assertEquals(Integer.valueOf(1), first.liveExt.liveStatus);
        assertEquals("已结束", first.liveExt.endToast);
        Models.Notification second = r.notifications.get(1);
        assertEquals("", second.jumpUrl);
        assertEquals(1, second.hasRead);
        assertNull(second.cover);
        assertNull(second.cardType);
        assertNull(second.liveExt);
        assertEquals(1, r.hasReadAll);
        assertNotNull(r.cursor);
        assertEquals(42, r.cursor.cursorId);
        assertEquals(20, r.cursor.ps);
        assertEquals(1, r.cursor.type);
    }

    @Test
    public void parseRejectsInvalidEnvelopes() {
        assertNull(NotificationCenterLogic.parseNotificationsResponse(null));
        assertNull(NotificationCenterLogic.parseNotificationsResponse(""));
        assertNull(NotificationCenterLogic.parseNotificationsResponse("   "));
        assertNull(NotificationCenterLogic.parseNotificationsResponse("not json"));
        assertNull(NotificationCenterLogic.parseNotificationsResponse("[1,2]"));
        assertNull(NotificationCenterLogic.parseNotificationsResponse("{\"code\":-101,\"data\":null}"));
        assertNull(NotificationCenterLogic.parseNotificationsResponse("{\"code\":0}"));
        assertNull(NotificationCenterLogic.parseNotificationsResponse("{\"code\":0,\"data\":null}"));
        assertNull(NotificationCenterLogic.parseNotificationsResponse("{\"code\":0,\"data\":\"x\"}"));
        // 裸 data 对象形态可解析。
        Models.NotificationsResponse bare = NotificationCenterLogic.parseNotificationsResponse(
                "{\"list\":[],\"has_read_all\":0}");
        assertNotNull(bare);
        assertTrue(bare.notifications.isEmpty());
        assertEquals(0, bare.hasReadAll);
    }

    @Test
    public void parseNonNumericCodeReturnsNullWithoutThrowing() {
        // 回归 reviewer-40#3：code.getAsInt() 对布尔 / 字符串 code 抛
        // IllegalStateException / NumberFormatException，违反不抛异常契约。
        String validData = "\"data\":{\"list\":[],\"has_read_all\":0}";
        assertNull(NotificationCenterLogic.parseNotificationsResponse(
                "{\"code\":true," + validData + "}"));
        assertNull(NotificationCenterLogic.parseNotificationsResponse(
                "{\"code\":false," + validData + "}"));
        assertNull(NotificationCenterLogic.parseNotificationsResponse(
                "{\"code\":\"abc\"," + validData + "}"));
        assertNull(NotificationCenterLogic.parseNotificationsResponse(
                "{\"code\":\"0\"," + validData + "}"));
        assertNull(NotificationCenterLogic.parseNotificationsResponse(
                "{\"code\":[0]," + validData + "}"));
        assertNull(NotificationCenterLogic.parseNotificationsResponse(
                "{\"code\":{}," + validData + "}"));
        // 非整数形态数字 code：getAsInt() 会截断（0.5 / -0.5 -> 0），
        // 不得被当作合法 code==0 解析 data；1.5 同理。
        assertNull(NotificationCenterLogic.parseNotificationsResponse(
                "{\"code\":0.5," + validData + "}"));
        assertNull(NotificationCenterLogic.parseNotificationsResponse(
                "{\"code\":-0.5," + validData + "}"));
        assertNull(NotificationCenterLogic.parseNotificationsResponse(
                "{\"code\":1.5," + validData + "}"));
        assertNull(NotificationCenterLogic.parseNotificationsResponse(
                "{\"code\":99999999999999999999," + validData + "}"));
        // 合法整数零形态仍可解析（0.0 / 0e0 数值上为整数 0）。
        assertNotNull(NotificationCenterLogic.parseNotificationsResponse(
                "{\"code\":0," + validData + "}"));
        assertNotNull(NotificationCenterLogic.parseNotificationsResponse(
                "{\"code\":0.0," + validData + "}"));
        assertNotNull(NotificationCenterLogic.parseNotificationsResponse(
                "{\"code\":0e0," + validData + "}"));
        // 整数但非零拒绝：1 / 1e0 / 1.0 / 1e2 均为整数形态，值不为 0。
        assertNull(NotificationCenterLogic.parseNotificationsResponse(
                "{\"code\":1," + validData + "}"));
        assertNull(NotificationCenterLogic.parseNotificationsResponse(
                "{\"code\":1e0," + validData + "}"));
        assertNull(NotificationCenterLogic.parseNotificationsResponse(
                "{\"code\":1.0," + validData + "}"));
        assertNull(NotificationCenterLogic.parseNotificationsResponse(
                "{\"code\":1e2," + validData + "}"));
        assertNull(NotificationCenterLogic.parseNotificationsResponse(
                "{\"code\":null," + validData + "}"));
    }

    @Test
    public void nullListAndCursorAreSafe() {
        Models.NotificationsResponse r = response("{\"code\":0,\"data\":{}}");
        assertNull(r.notifications);
        assertNull(r.cursor);
        assertEquals(0, r.hasReadAll);
        assertTrue(NotificationCenterLogic.safeList(r).isEmpty());
        assertTrue(NotificationCenterLogic.safeList(null).isEmpty());
        assertEquals(0, NotificationCenterLogic.nextCursorId(r));
        assertEquals(0, NotificationCenterLogic.nextCursorId(null));
        assertFalse(NotificationCenterLogic.hasMore(r, 0));
        assertFalse(NotificationCenterLogic.hasMore(null, 0));
    }

    // ------------------------------------------------------------ 分页 / 空态

    @Test
    public void paginationAndEmptyRules() {
        Models.NotificationsResponse page1 = response(SAMPLE);
        assertEquals(42, NotificationCenterLogic.nextCursorId(page1));
        assertTrue(NotificationCenterLogic.hasMore(page1, 0));
        // 游标回相同值 → 无更多（防无限翻页）。
        assertFalse(NotificationCenterLogic.hasMore(page1, 42));
        // 空列表 → 无更多，即使 cursor 非 0。
        Models.NotificationsResponse empty = response(
                "{\"code\":0,\"data\":{\"list\":[],\"cursor\":{\"cursor_id\":7},"
                        + "\"has_read_all\":0}}");
        assertFalse(NotificationCenterLogic.hasMore(empty, 0));
        // cursor_id==0 → 无更多。
        Models.NotificationsResponse zeroCursor = response(
                "{\"code\":0,\"data\":{\"list\":[{\"id\":1}],"
                        + "\"cursor\":{\"cursor_id\":0}}}");
        assertFalse(NotificationCenterLogic.hasMore(zeroCursor, 0));
        assertTrue(NotificationCenterLogic.isFirstPage(0));
        assertFalse(NotificationCenterLogic.isFirstPage(42));
        assertTrue(NotificationCenterLogic.shouldShowEmpty(true, 0));
        assertFalse(NotificationCenterLogic.shouldShowEmpty(true, 1));
        assertFalse(NotificationCenterLogic.shouldShowEmpty(false, 0));
    }

    @Test
    public void negativeCursorHasNoNextPage() {
        // 回归 reviewer-40#5：负 cursor_id 无合法下一页语义，hasMore 收紧为
        // 严格 > 0，nextCursorId 钳制为 0，不以负值发起下一页请求。
        Models.NotificationsResponse negative = response(
                "{\"code\":0,\"data\":{\"list\":[{\"id\":1}],"
                        + "\"cursor\":{\"cursor_id\":-1},\"has_read_all\":0}}");
        assertFalse(NotificationCenterLogic.hasMore(negative, 0));
        assertEquals(0, NotificationCenterLogic.nextCursorId(negative));
        NotificationCenterLogic.TabState state =
                new NotificationCenterLogic.TabState(NotificationCenterLogic.TYPE_SYSTEM);
        assertTrue(state.applyPage(negative, 0));
        assertFalse(state.hasMore);
        assertEquals(0, state.cursorId);
    }

    @Test
    public void tabStateAppendsPagesAndResets() {
        NotificationCenterLogic.TabState state =
                new NotificationCenterLogic.TabState(NotificationCenterLogic.TYPE_SYSTEM);
        assertEquals(1, state.type);
        assertEquals(0, state.cursorId);
        assertTrue(state.hasMore);
        assertFalse(state.loaded);
        assertTrue(state.applyPage(response(SAMPLE), 0));
        assertEquals(2, state.items.size());
        assertEquals(42, state.cursorId);
        assertTrue(state.hasMore);
        assertTrue(state.loaded);
        assertEquals(1, state.hasReadAll);
        // 第二页追加，不清空首屏。
        Models.NotificationsResponse page2 = response(
                "{\"code\":0,\"data\":{\"list\":[{\"id\":201,\"title\":\"新\"}],"
                        + "\"cursor\":{\"cursor_id\":0},\"has_read_all\":0}}");
        assertTrue(state.applyPage(page2, 42));
        assertEquals(3, state.items.size());
        assertEquals(201, state.items.get(2).id);
        assertFalse(state.hasMore);
        assertEquals(0, state.hasReadAll);
        // 首屏刷新清空。
        assertTrue(state.applyPage(response(SAMPLE), 0));
        assertEquals(2, state.items.size());
        assertFalse(state.applyPage(null, 0));
        assertEquals(2, state.items.size());
        state.reset();
        assertTrue(state.items.isEmpty());
        assertEquals(0, state.cursorId);
        assertFalse(state.loaded);
    }

    // ------------------------------------------------------------ jump_url

    @Test
    public void jumpUrlDecisionBlankReturnsHttpsOnly() {
        assertFalse(NotificationCenterLogic.shouldHandleJump(null));
        assertFalse(NotificationCenterLogic.shouldHandleJump(""));
        assertFalse(NotificationCenterLogic.shouldHandleJump("   "));
        assertTrue(NotificationCenterLogic.shouldHandleJump("https://example.com/x"));
        assertTrue(NotificationCenterLogic.shouldHandleJump("http://example.com/x"));
        assertNull(NotificationCenterLogic.resolveJumpUrl(null));
        assertNull(NotificationCenterLogic.resolveJumpUrl(""));
        assertNull(NotificationCenterLogic.resolveJumpUrl("  "));
        assertNull(NotificationCenterLogic.resolveJumpUrl("http://example.com/x"));
        assertNull(NotificationCenterLogic.resolveJumpUrl("bilibili://bangumi/1"));
        assertNull(NotificationCenterLogic.resolveJumpUrl("javascript:alert(1)"));
        assertNull(NotificationCenterLogic.resolveJumpUrl("https:///no-host"));
        assertEquals("https://example.com/x",
                NotificationCenterLogic.resolveJumpUrl("  https://example.com/x  "));
    }

    // ------------------------------------------------------------ 已读本地状态

    @Test
    public void markReadLocallyUpdatesOnlyMatchingId() {
        List<Models.Notification> items = new ArrayList<>();
        items.add(note(1, 0));
        items.add(note(2, 0));
        items.add(note(3, 1));
        assertTrue(NotificationCenterLogic.markReadLocally(items, 2));
        assertEquals(0, items.get(0).hasRead);
        assertEquals(1, items.get(1).hasRead);
        assertEquals(1, items.get(2).hasRead);
        assertFalse(NotificationCenterLogic.markReadLocally(items, 99));
        assertFalse(NotificationCenterLogic.markReadLocally(null, 1));
        assertTrue(NotificationCenterLogic.isRead(items.get(1)));
        assertFalse(NotificationCenterLogic.isRead(items.get(0)));
        assertFalse(NotificationCenterLogic.isRead(null));
        assertEquals(1, NotificationCenterLogic.markAllReadLocally(items));
        assertEquals(1, items.get(0).hasRead);
        assertEquals(0, NotificationCenterLogic.markAllReadLocally(items));
        assertEquals(0, NotificationCenterLogic.markAllReadLocally(null));
    }

    // ------------------------------------------------------------ BiliClient URL

    @Test
    public void notificationListUrlMatchesOfficialParams() {
        String url = BiliClient.notificationListUrl("AK123", 42, 1);
        assertEquals("https://api.bilibili.com/x/tv/message/list?access_key=AK123"
                + "&cursor_id=42&type=1", url);
        // 无 access_key：官方仍传 ""（null → 空值）。
        assertEquals("https://api.bilibili.com/x/tv/message/list?access_key="
                + "&cursor_id=0&type=2", BiliClient.notificationListUrl(null, 0, 2));
        assertEquals("https://api.bilibili.com/x/tv/message/list?access_key="
                + "&cursor_id=0&type=2", BiliClient.notificationListUrl("", 0, 2));
        // 脱敏：日志不得出现真实 access_key。
        assertTrue(BiliClient.redactAccessKey(url).contains("access_key=***"));
        assertFalse(BiliClient.redactAccessKey(url).contains("AK123"));
    }

    @Test
    public void biliClientDeclaresNotificationEndpoints() throws Exception {
        String src = readRepo("app/src/main/java/com/wintersold1er/bilitv/BiliClient.java");
        assertTrue(src.contains("public static void fetchNotifications(String accessKey, int cursorId, int type,"));
        assertTrue(src.contains("/x/tv/message/list"));
        assertTrue(src.contains("public static void submitReadIt(String accessKey, int id,"));
        assertTrue(src.contains("/x/tv/message/read/one"));
        assertTrue(src.contains("public static void submitReadAll(String accessKey, int type,"));
        assertTrue(src.contains("/x/tv/message/read/all"));
        // 无删除/清空接口：官方不存在，不臆造。
        assertFalse(src.contains("/x/tv/message/delete"));
        assertFalse(src.contains("/x/tv/message/clear"));
        // 回归 reviewer-40#4：不仅断言端点签名/路径，还断言 form 字段名与
        // allowNullData=true（改字段名 / 改 false 必须变红）。
        String readOne = segment(src, "public static void submitReadIt",
                "public static void submitReadAll");
        assertTrue(readOne.contains("fields.put(\"access_key\""));
        assertTrue(readOne.contains("fields.put(\"id\", String.valueOf(id))"));
        assertTrue(readOne.contains("BASE + \"/x/tv/message/read/one\""));
        assertTrue(readOne.contains(", true, cb)"));
        String readAll = segment(src, "public static void submitReadAll",
                "static String helpSelfUrl()");
        assertTrue(readAll.contains("fields.put(\"access_key\""));
        assertTrue(readAll.contains("fields.put(\"type\", String.valueOf(type))"));
        assertTrue(readAll.contains("BASE + \"/x/tv/message/read/all\""));
        assertTrue(readAll.contains(", true, cb)"));
        // 列表生产路径经 NotificationCenterLogic 解析（测试与生产同源）。
        String fetch = segment(src, "public static void fetchNotifications",
                "public static void submitReadIt");
        assertTrue(fetch.contains("getRaw(notificationListUrl("));
        assertTrue(fetch.contains("NotificationCenterLogic.parseNotificationsResponse(text)"));
    }

    // ------------------------------------------------------------ 接线

    @Test
    public void code14ImplementedAndRouted() {
        assertTrue(MinePageLogic.isImplementedCode(14));
        assertEquals("com.wintersold1er.bilitv.NotificationCenterActivity",
                MinePageLogic.routeClassName(14));
        assertEquals(14, MinePageLogic.codeForLabel("notification_center"));
    }

    @Test
    public void mineActivityCase14StartsNotificationCenter() throws Exception {
        String src = readRepo("app/src/main/java/com/wintersold1er/bilitv/MineActivity.java");
        String code14 = segment(src, "case 14:", "case 15:");
        assertTrue("case 14 must start NotificationCenterActivity",
                code14.contains("new Intent(this, NotificationCenterActivity.class)"));
    }

    @Test
    public void manifestRegistersNotificationCenter() throws Exception {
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
    public void activityUsesOfficialFlowGuards() throws Exception {
        String src = readRepo(
                "app/src/main/java/com/wintersold1er/bilitv/NotificationCenterActivity.java");
        assertTrue(src.contains("extends ScaledActivityBase"));
        assertTrue(src.contains("BiliClient.fetchNotifications("));
        assertTrue(src.contains("BiliClient.submitReadIt("));
        assertTrue(src.contains("BiliClient.submitReadAll("));
        assertTrue(src.contains("WebViewActivity.open(this, jumpUrl, false, WEBVIEW_FROM)"));
        assertTrue(src.contains("isFinishing()") && src.contains("isDestroyed()"));
        assertTrue(src.contains("tabGenerations"));
        // access_key 不入日志。
        assertFalse(src.contains("Log.d(TAG, \"access_key"));
        assertFalse(src.contains("Log.i(TAG, \"access_key"));
        // 回归 reviewer-40#1/#2/#5：全部已读回调捕获 tabIndex + 在途防重入，
        // UI 刷新仅当前 Tab；追加页不抢焦点；data==null 追加页保留列表。
        String readAll = segment(src, "private void onReadAllClicked()",
                "private void onItemClicked");
        assertTrue(readAll.contains("final int tabIndex = selectedTab;"));
        assertTrue(readAll.contains("readAllInFlight[tabIndex]"));
        assertTrue(readAll.contains("if (tabIndex == selectedTab) {"));
        assertTrue(readAll.contains("updateReadAllVisibility();"));
        assertTrue(readAll.contains("adapter.setItems(state.items);"));
        String load = segment(src, "private void loadCurrentTab(boolean refresh)",
                "private void showLoading()");
        assertTrue(load.contains("refreshCurrentList(NotificationCenterLogic.isFirstPage(requestedCursorId))"));
        assertTrue(load.contains("refreshCurrentList(false)"));
        assertTrue(src.contains("private void refreshCurrentList(boolean focusFirst)"));
        assertTrue(src.contains("if (focusFirst) {"));
        assertTrue(src.contains("NotificationCenterLogic.shouldShowEmpty(true, state.items.size())"));
        // 布局与字符串资源存在：repoFile() 在无候选命中时兜底返回
        // candidates[0]（非 null），assertNotNull 恒真无判别力，须
        // 对每个候选布局直接断言 Files.exists。
        assertTrue("layout missing: page_notification_center.xml",
                Files.exists(repoFile(
                        "app/src/main/res/layout/page_notification_center.xml").toPath()));
        assertTrue("layout missing: item_notification.xml",
                Files.exists(repoFile(
                        "app/src/main/res/layout/item_notification.xml").toPath()));
        assertTrue("strings missing: strings_notification.xml",
                Files.exists(repoFile(
                        "app/src/main/res/values/strings_notification.xml").toPath()));
        String layout = readRepo("app/src/main/res/layout/page_notification_center.xml");
        assertTrue(layout.contains("@+id/notification_tabs"));
        assertTrue(layout.contains("@+id/notification_list"));
    }

    @Test
    public void modelsDeclareOfficialNotificationFields() throws Exception {
        String src = readRepo("app/src/main/java/com/wintersold1er/bilitv/Models.java");
        for (String needle : new String[]{
                "class Notification {", "class NotificationsResponse {",
                "class NotificationCursor {", "class NotificationLifeExt {",
                "@SerializedName(\"list\")", "@SerializedName(\"has_read_all\")",
                "@SerializedName(\"cursor_id\")", "@SerializedName(\"jump_url\")",
                "@SerializedName(\"has_read\")", "@SerializedName(\"send_ts\")",
                "@SerializedName(\"send_ts_text\")", "@SerializedName(\"live_ext\")",
                "@SerializedName(\"card_type\")", "@SerializedName(\"live_status\")",
                "@SerializedName(\"end_toast\")"}) {
            assertTrue("Models missing " + needle, src.contains(needle));
        }
        assertArrayEquals(new int[]{1, 2},
                new int[]{NotificationCenterLogic.TYPE_SYSTEM,
                        NotificationCenterLogic.TYPE_APPOINTMENT});
    }
}
