package com.wintersold1er.bilitv;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;

import android.view.KeyEvent;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * TRI-33 直播「更多」(46) 入口 + 直播专用子面板单测（JVM，零 Android 依赖，
 * 断言走纯逻辑 + 真实 layout XML / PlayerActivity.java 解析）。
 *
 * <p>官方证据（decoded）：{@code menu_v2_default.json} common_live group[2]
 * 46 → button {@code [{901 弹幕开关}, {903 问题反馈}]}；common_live_v2
 * 首组 46 位于 51 之后、无 JSON button 子组。smali：
 * {@code MoreMenuData$b.Y()} 901 仅翻转弹幕可见性（无网络）；
 * {@code MoreMenuData$b.V()} 903 经 BLRouter 跳官方内嵌 {@code /faq}
 * （requestCode 0x3040）后暂停播放——本 app 已有 HelpFeedbackActivity，
 * 903 落地为暂停后 startActivityForResult。
 * 本面板与 VOD/PGC type=9「更多」（PlayerSettingsPanel 906/901/902/903/908/911）
 * 互斥独立，901 复用 {@code toggleDanmaku()} 与 35 同一状态/文案。
 */
public class PlayerLiveMorePanelTest {

    // ---------------------------------------------------------- 纯逻辑

    @Test
    public void liveMoreEntryVisibleOnlyInLive() {
        assertTrue(PlayerActivity.liveMoreEntryVisible(true));
        assertFalse(PlayerActivity.liveMoreEntryVisible(false));
    }

    @Test
    public void liveMorePanelContains901Then903InOfficialOrder() {
        assertEquals(2, PlayerActivity.liveMoreRowCount());
        assertArrayEquals(new int[]{901, 903}, PlayerActivity.liveMoreRowIds());
        // VOD 专属 906/902/908/911 均不得混入直播子面板
        List<Integer> ids = new ArrayList<>();
        for (int id : PlayerActivity.liveMoreRowIds()) {
            ids.add(id);
        }
        assertTrue(ids.contains(903));
        assertFalse(ids.contains(906));
        assertFalse(ids.contains(902));
        assertFalse(ids.contains(908));
        assertFalse(ids.contains(911));
        assertArrayEquals(new int[]{R.string.player_live_more_danmaku_switch,
                        R.string.player_live_more_feedback},
                PlayerActivity.liveMoreRowLabelRes());
        // 按下标取行 id + 903 分流谓词（越界钳制）
        assertEquals(901, PlayerActivity.liveMoreRowIdAt(0));
        assertEquals(903, PlayerActivity.liveMoreRowIdAt(1));
        assertEquals(903, PlayerActivity.liveMoreRowIdAt(99));
        assertEquals(901, PlayerActivity.liveMoreRowIdAt(-1));
        assertTrue(PlayerActivity.liveMoreRowIsFeedback(903));
        assertFalse(PlayerActivity.liveMoreRowIsFeedback(901));
        assertFalse(PlayerActivity.liveMoreRowIsFeedback(902));
        // 每次返回新数组：调用方改动不污染后续构成
        assertNotSame(PlayerActivity.liveMoreRowIds(), PlayerActivity.liveMoreRowIds());
    }

    @Test
    public void liveMoreDanmakuValueShares35LabelSemantics() {
        // 901 行值与 35 弹幕标签同源 player_menu_dm_state_on/off
        assertEquals(R.string.player_menu_dm_state_on,
                PlayerActivity.liveMoreDanmakuValueRes(true));
        assertEquals(R.string.player_menu_dm_state_off,
                PlayerActivity.liveMoreDanmakuValueRes(false));
    }

    @Test
    public void canOpenLiveMoreRequiresLiveAndReadyOverlay() {
        assertTrue(PlayerActivity.canOpenLiveMore(true, true));
        assertFalse(PlayerActivity.canOpenLiveMore(true, false));
        assertFalse(PlayerActivity.canOpenLiveMore(false, true));
        assertFalse(PlayerActivity.canOpenLiveMore(false, false));
    }

    @Test
    public void liveMoreSelectionWraps() {
        // 两行（901/903）：DOWN 0->1->0，UP 0->1->0 环形
        assertEquals(1, PlayerActivity.liveMoreNextSelection(0, KeyEvent.KEYCODE_DPAD_DOWN, 2));
        assertEquals(0, PlayerActivity.liveMoreNextSelection(1, KeyEvent.KEYCODE_DPAD_DOWN, 2));
        assertEquals(1, PlayerActivity.liveMoreNextSelection(0, KeyEvent.KEYCODE_DPAD_UP, 2));
        assertEquals(0, PlayerActivity.liveMoreNextSelection(1, KeyEvent.KEYCODE_DPAD_UP, 2));
        assertEquals(0, PlayerActivity.liveMoreNextSelection(0, KeyEvent.KEYCODE_DPAD_DOWN, 1));
        assertEquals(0, PlayerActivity.liveMoreNextSelection(0, KeyEvent.KEYCODE_DPAD_UP, 1));
        // count=3 环形（通用纯逻辑）
        assertEquals(1, PlayerActivity.liveMoreNextSelection(0, KeyEvent.KEYCODE_DPAD_DOWN, 3));
        assertEquals(0, PlayerActivity.liveMoreNextSelection(2, KeyEvent.KEYCODE_DPAD_DOWN, 3));
        assertEquals(2, PlayerActivity.liveMoreNextSelection(0, KeyEvent.KEYCODE_DPAD_UP, 3));
        assertEquals(1, PlayerActivity.liveMoreNextSelection(1, KeyEvent.KEYCODE_DPAD_LEFT, 3));
        assertEquals(1, PlayerActivity.liveMoreNextSelection(1, KeyEvent.KEYCODE_DPAD_CENTER, 3));
        // count<=0 守卫：原样返回
        assertEquals(2, PlayerActivity.liveMoreNextSelection(2, KeyEvent.KEYCODE_DPAD_DOWN, 0));
    }

    @Test
    public void vodMorePanelContains903InOfficialOrder() {
        // VOD/PGC type=9 面板含 903（906/901/902/903/908/911，官方 v159 相对序；
        // 901 弹幕开关在 906 之后第二位）
        assertArrayEquals(new int[]{906, 901, 902, 903, 908, 911},
                PlayerSettingsPanel.moreRowIds());
        assertEquals(901, PlayerSettingsPanel.moreRowIds()[1]);
    }

    @Test
    public void shouldPauseForExternalOnlyWhenPlayingOrPlayWhenReady() {
        assertTrue(PlayerActivity.shouldPauseForExternal(true, false));
        assertTrue(PlayerActivity.shouldPauseForExternal(false, true));
        assertTrue(PlayerActivity.shouldPauseForExternal(true, true));
        assertFalse(PlayerActivity.shouldPauseForExternal(false, false));
    }

    // ---------------------------------------------------------- 源码 / XML 解析

    private static String readRepoFile(String repoRelativePath) throws Exception {
        return new String(Files.readAllBytes(
                locateRepoFile(repoRelativePath).toPath()), StandardCharsets.UTF_8);
    }

    private static File locateRepoFile(String repoRelativePath) {
        File dir = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        for (int depth = 0; depth < 10 && dir != null; depth++, dir = dir.getParentFile()) {
            File candidate = new File(dir, repoRelativePath);
            if (candidate.isFile()) {
                return candidate;
            }
        }
        throw new AssertionError("Cannot locate repo file '" + repoRelativePath
                + "' from cwd=" + System.getProperty("user.dir"));
    }

    private static String playerActivitySource() throws Exception {
        return readRepoFile("app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
    }

    private static Document parsePlayerLayout() throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(false);
        return factory.newDocumentBuilder()
                .parse(locateRepoFile("app/src/main/res/layout/activity_player.xml"));
    }

    private static String idName(Element e) {
        String raw = e.getAttribute("android:id");
        if (raw.startsWith("@+id/")) {
            return raw.substring("@+id/".length());
        }
        if (raw.startsWith("@id/")) {
            return raw.substring("@id/".length());
        }
        return raw;
    }

    private static String refName(String raw) {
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

    @Test
    public void moreButtonSitsAfterWatchPhoneInLiveRow2() throws Exception {
        Document doc = parsePlayerLayout();
        Element row2 = findById(doc, "player_menu_row2");
        assertNotNull("layout missing player_menu_row2", row2);
        List<String> ids = directChildIds(row2);
        int watchPhone = ids.indexOf("btn_menu_watch_phone");
        int more = ids.indexOf("btn_menu_more");
        int speed = ids.indexOf("btn_menu_speed");
        assertTrue("btn_menu_more missing from row2", more >= 0);
        // 官方 common_live_v2 相对位：51 用手机看 → 46 更多 →（后置组）
        assertEquals(watchPhone + 1, more);
        assertEquals(more + 1, speed);

        Element moreEl = findById(doc, "btn_menu_more");
        assertEquals("true", moreEl.getAttribute("android:focusable"));
        assertEquals("gone", moreEl.getAttribute("android:visibility"));
        assertEquals("btn_menu_watch_phone", refName(moreEl.getAttribute("android:nextFocusLeft")));
        assertEquals("btn_menu_speed", refName(moreEl.getAttribute("android:nextFocusRight")));
        Element watchPhoneEl = findById(doc, "btn_menu_watch_phone");
        assertEquals("btn_menu_more", refName(watchPhoneEl.getAttribute("android:nextFocusRight")));
        Element speedEl = findById(doc, "btn_menu_speed");
        assertEquals("btn_menu_more", refName(speedEl.getAttribute("android:nextFocusLeft")));
        assertEquals("@string/player_menu_more",
                moreEl.getElementsByTagName("TextView").item(0)
                        .getAttributes().getNamedItem("android:text").getNodeValue());
    }

    @Test
    public void liveMoreOverlayExistsAndHiddenByDefault() throws Exception {
        Document doc = parsePlayerLayout();
        Element overlay = findById(doc, "live_more_panel_overlay");
        assertNotNull("layout missing live_more_panel_overlay", overlay);
        assertEquals("gone", overlay.getAttribute("android:visibility"));
        assertNotNull(findById(doc, "live_more_panel_list"));
        assertNotNull(findById(doc, "tv_live_more_panel_title"));
    }

    @Test
    public void moreButtonOnlyInLiveArrayNotVodArray() throws Exception {
        String java = playerActivitySource();
        int liveStart = java.indexOf("liveMenuRow2Items = new View[]");
        assertTrue("liveMenuRow2Items initializer missing", liveStart >= 0);
        String liveInit = java.substring(liveStart, java.indexOf("};", liveStart));
        assertTrue("live array must include btnMenuMore", liveInit.contains("btnMenuMore"));
        assertTrue("46 must follow 51 in live array",
                liveInit.indexOf("btnMenuWatchPhone") < liveInit.indexOf("btnMenuMore")
                        && liveInit.indexOf("btnMenuMore") < liveInit.indexOf("btnMenuSpeed"));
        int vodStart = java.indexOf("menuRow2Items = new View[]");
        assertTrue("menuRow2Items initializer missing", vodStart >= 0);
        String vodInit = java.substring(vodStart, java.indexOf("};", vodStart));
        assertFalse("VOD/PGC menuRow2Items must not include live-only 46",
                vodInit.contains("btnMenuMore"));
        // 门控：仅直播可见
        int visStart = java.indexOf("private void applyMenuVisibilityForContent()");
        String vis = java.substring(visStart, java.indexOf("private void applyLiveInfoBlockUi", visStart));
        assertTrue("46 gate missing", vis.contains(
                "setMenuButtonVisible(btnMenuMore, liveMoreEntryVisible(isLive))"));
    }

    @Test
    public void liveMorePanelWiringAndSharedDanmakuToggle() throws Exception {
        String java = playerActivitySource();
        // 接线：btnMenuMore → MENU_LIVE_MORE → openLiveMorePanel
        assertTrue(java.contains("setClick(btnMenuMore, MENU_LIVE_MORE, \"btn_menu_more\")"));
        int openStart = java.indexOf("private void openLiveMorePanel()");
        assertTrue("openLiveMorePanel missing", openStart >= 0);
        String open = java.substring(openStart, java.indexOf("private View buildLiveMoreDanmakuRow", openStart));
        assertTrue("open must guard via canOpenLiveMore(isLive, ...)",
                open.contains("canOpenLiveMore(isLive,"));
        assertTrue("open must hide menu before marking open",
                open.indexOf("hideMenu()") >= 0
                        && open.indexOf("hideMenu()") < open.indexOf("liveMorePanelOpen = true"));
        assertTrue("open must build 901 row then 903 row in official order",
                open.indexOf("buildLiveMoreDanmakuRow()") >= 0
                        && open.indexOf("buildLiveMoreDanmakuRow()")
                                < open.indexOf("buildLiveMoreFeedbackRow()")
                        && open.indexOf("buildLiveMoreFeedbackRow()")
                                < open.indexOf("liveMorePanelOverlay.setVisibility(View.VISIBLE)"));
        // 901 与 35 同一 toggleDanmaku() 状态/toast
        int toggleStart = java.indexOf("private void toggleLiveMoreDanmaku()");
        String toggle = java.substring(toggleStart,
                java.indexOf("private void refreshLiveMoreDanmakuValue", toggleStart));
        assertTrue("901 must reuse toggleDanmaku()", toggle.contains("toggleDanmaku();"));
        assertTrue("901 toggle must refresh row value", toggle.contains("refreshLiveMoreDanmakuValue();"));
        int listenerStart = java.indexOf("private final View.OnClickListener MENU_DANMAKU");
        String listener = java.substring(listenerStart,
                java.indexOf("private final View.OnClickListener MENU_QUALITY", listenerStart));
        assertTrue("35 must use the same toggleDanmaku()", listener.contains("toggleDanmaku();"));
        // 行值刷新走与 35 标签同源的 liveMoreDanmakuValueRes(danmakuEnabled)
        int refreshStart = java.indexOf("private void refreshLiveMoreDanmakuValue()");
        String refresh = java.substring(refreshStart, refreshStart + 320);
        assertTrue(refresh.contains("liveMoreDanmakuValueRes(danmakuEnabled)"));
    }

    @Test
    public void liveMoreKeyBranchClosesToMoreButtonAndDispatchesOnOk() throws Exception {
        String java = playerActivitySource();
        int onKeyDown = java.indexOf("public boolean onKeyDown");
        int branch = java.indexOf("if (liveMorePanelOpen)", onKeyDown);
        assertTrue("onKeyDown liveMore branch missing", branch >= 0);
        String block = java.substring(branch, java.indexOf("// TRI-04/34", branch));
        // ←→/OK 按选中行分流（901 切换 / 903 跳转），不再无条件切弹幕
        assertTrue("OK/left/right must dispatch via handleLiveMoreConfirm",
                block.contains("handleLiveMoreConfirm();"));
        assertTrue("UP/DOWN must use liveMoreNextSelection and move focus",
                block.contains("liveMoreNextSelection(") && block.contains("focusLiveMoreRow();"));
        assertTrue("BACK must close panel", block.contains("closeLiveMorePanel();"));
        // 关闭先 showMenu() 再回焦来源「更多」按钮
        int closeStart = java.indexOf("private void closeLiveMorePanel()");
        String close = java.substring(closeStart,
                java.indexOf("private void closeLiveMorePanelSilently", closeStart));
        assertTrue("close must showMenu then restore focus",
                close.indexOf("showMenu();") >= 0
                        && close.indexOf("showMenu();") < close.indexOf("requestFocus()"));
        assertTrue("close must fall back to showMenu default focus when source unusable",
                close.contains("returnTarget != null && returnTarget.isShown()"));
    }

    @Test
    public void liveMorePanelClosedOnContentSwitchLiveEndAndDestroy() throws Exception {
        String java = playerActivitySource();
        int newIntent = java.indexOf("protected void onNewIntent(Intent intent)");
        String after = java.substring(newIntent, newIntent + 16000);
        assertTrue("onNewIntent must close live more panel",
                after.contains("closeLiveMorePanelSilently();"));
        int endStart = java.indexOf("private void showLiveEndedPage()");
        String end = java.substring(endStart, endStart + 4000);
        assertTrue("live end page must close live more panel",
                end.contains("closeLiveMorePanelSilently();"));
        int destroy = java.indexOf("protected void onDestroy()");
        String destroyBody = java.substring(destroy, destroy + 1500);
        assertTrue("onDestroy must reset liveMorePanelOpen",
                destroyBody.contains("liveMorePanelOpen = false;"));
    }

    @Test
    public void liveMoreStringsDeclared() throws Exception {
        String xml = readRepoFile("app/src/main/res/values/player_strings.xml");
        assertTrue(xml.contains("player_menu_more"));
        assertTrue(xml.contains("player_live_more_danmaku_switch"));
        assertTrue(xml.contains("player_live_more_feedback"));
        assertTrue(xml.contains("问题反馈"));
    }

    @Test
    public void feedbackRowPausesThenOpensHelpFeedback() throws Exception {
        String java = playerActivitySource();
        // 选中行分流：903 收口面板后开反馈页，901 切弹幕
        int confirm = java.indexOf("private void handleLiveMoreConfirm()");
        assertTrue("handleLiveMoreConfirm missing", confirm >= 0);
        String dispatch = java.substring(confirm,
                java.indexOf("private void focusLiveMoreRow", confirm));
        assertTrue(dispatch.contains("liveMoreRowIsFeedback(liveMoreRowIdAt(liveMoreSelectedRow))"));
        assertTrue(dispatch.indexOf("closeLiveMorePanelSilently();")
                < dispatch.indexOf("openHelpFeedback();"));
        assertTrue(dispatch.contains("toggleLiveMoreDanmaku();"));
        // 暂停先于跳转；暂停置 userPaused + player.pause()（返回不误继续）
        int open = java.indexOf("private void openHelpFeedback()");
        String openBody = java.substring(open,
                java.indexOf("private void restoreFeedbackReturnFocus", open));
        assertTrue("openHelpFeedback must arm feedbackLaunchPending before jumping",
                openBody.indexOf("feedbackLaunchPending = true;")
                        < openBody.indexOf("startActivityForResult"));
        assertTrue(openBody.indexOf("pauseForFeedback();")
                < openBody.indexOf("startActivityForResult"));
        assertTrue(openBody.contains("new Intent(this, HelpFeedbackActivity.class), REQ_FEEDBACK)"));
        int pause = java.indexOf("private void pauseForFeedback()");
        String pauseBody = java.substring(pause, open);
        assertTrue(pauseBody.contains("shouldPauseForExternal(player.isPlaying(), player.getPlayWhenReady())"));
        assertTrue(pauseBody.contains("userPaused = true;"));
        assertTrue(pauseBody.contains("player.pause();"));
        assertTrue(java.contains("private static final int REQ_FEEDBACK = 0x3040;"));
        // 903 行用官方文案资源
        int row = java.indexOf("private View buildLiveMoreFeedbackRow()");
        assertTrue(java.substring(row, row + 1200).contains("R.string.player_live_more_feedback"));
        // VOD/PGC 入口：设置面板回调先收面板再走同一 openHelpFeedback
        int listener = java.indexOf("public void onOpenFeedback()");
        String listenerBody = java.substring(listener, listener + 900);
        assertTrue("settings 903 must mark settings source before jumping",
                listenerBody.indexOf("feedbackLaunchFromSettings = true;")
                        < listenerBody.indexOf("openHelpFeedback();"));
        assertTrue(listenerBody.contains("settingsPanel.close();"));
        assertTrue(listenerBody.indexOf("settingsPanel.close();")
                < listenerBody.indexOf("openHelpFeedback();"));
    }

    @Test
    public void feedbackLaunchFailureResetsPendingAndRestoresFocus() throws Exception {
        // reviewer-41 阻断：startActivityForResult 裸调抛 ActivityNotFoundException/
        // SecurityException 时 feedbackLaunchPending 永不清除 → dispatchKeyEvent/
        // onKeyUp 永久吞 OK。启动必须包 try/catch，catch 内复位 pending 并恢复焦点。
        String java = playerActivitySource();
        int open = java.indexOf("private void openHelpFeedback()");
        assertTrue("openHelpFeedback missing", open >= 0);
        String openBody = java.substring(open,
                java.indexOf("private void restoreFeedbackReturnFocus", open));
        int tryIdx = openBody.indexOf("try");
        int startIdx = openBody.indexOf("startActivityForResult");
        int catchIdx = openBody.indexOf("catch", startIdx);
        assertTrue("startActivityForResult must be wrapped in try",
                tryIdx >= 0 && tryIdx < startIdx);
        assertTrue("startActivityForResult must have a catch",
                catchIdx > startIdx);
        String catchHeader = openBody.substring(catchIdx,
                openBody.indexOf(')', catchIdx) + 1);
        assertTrue("catch must cover ActivityNotFoundException",
                catchHeader.contains("ActivityNotFoundException"));
        assertTrue("catch must cover SecurityException",
                catchHeader.contains("SecurityException"));
        String catchBody = openBody.substring(catchIdx);
        assertTrue("catch must clear feedbackLaunchPending",
                catchBody.contains("feedbackLaunchPending = false;"));
        assertTrue("catch must restore return focus",
                catchBody.contains("restoreFeedbackReturnFocus();"));
        assertTrue("focus restore (pending-gated) must precede explicit clear",
                catchBody.indexOf("restoreFeedbackReturnFocus();")
                        < catchBody.indexOf("feedbackLaunchPending = false;"));
        assertTrue("catch must log, not swallow silently",
                catchBody.contains("Log.e") && catchBody.contains(", e)"));
    }

    @Test
    public void onKeyUpOkGuardIncludesLiveMorePanelBeforeHandleOkKey() throws Exception {
        String java = playerActivitySource();
        // 完整 onKeyUp 方法体（非仅 onKeyDown 片段）：OK-UP 守卫须含 liveMorePanelOpen，
        // 且守卫在 handleOkKey(event)（→ togglePlayPause()+showMenu()）之前返回系统。
        int start = java.indexOf("public boolean onKeyUp");
        assertTrue("onKeyUp missing", start >= 0);
        int end = java.indexOf("private long okLongPressThresholdMs", start);
        assertTrue("onKeyUp end delimiter missing", end > start);
        String onKeyUp = java.substring(start, end);
        assertTrue("onKeyUp OK guard must include liveMorePanelOpen",
                onKeyUp.contains("liveMorePanelOpen"));
        assertTrue("liveMorePanelOpen guard must precede handleOkKey ACTION_UP",
                onKeyUp.indexOf("liveMorePanelOpen") < onKeyUp.indexOf("handleOkKey(event)"));
        assertTrue("guarded OK-UP must return super.onKeyUp",
                onKeyUp.contains("return super.onKeyUp(keyCode, event);"));
        // DOWN 侧同口径：isOkRoutedToActivity 对 liveMorePanelOpen 返回 false，
        // dispatchKeyEvent 的 OK 路由与 settings 预路由均不抢 46 面板键。
        int routed = java.indexOf("private boolean isOkRoutedToActivity()");
        String routedBody = java.substring(routed,
                java.indexOf("public boolean onKeyDown", routed));
        assertTrue("isOkRoutedToActivity must reject liveMorePanelOpen",
                routedBody.contains("if (liveMorePanelOpen)") && routedBody.contains("return false;"));
        assertTrue("settings pre-route must exclude liveMorePanelOpen",
                java.contains("!feedbackPanelOpen && !liveMorePanelOpen && settingsPanelOwnsKeyInput"));
    }

    @Test
    public void dispatchKeyEventSwallowsOkWhileFeedbackLaunchPending() throws Exception {
        // reviewer-39 #1：真实 UP 走 dispatchKeyEvent 预路由，不经 onKeyUp。
        // 守卫必须在 dispatchKeyEvent 内、先于 isOkRoutedToActivity()->handleOkKey，
        // 仅吞 DPAD_CENTER/ENTER；其它键仍派发 super。
        String java = playerActivitySource();
        int start = java.indexOf("public boolean dispatchKeyEvent");
        assertTrue("dispatchKeyEvent missing", start >= 0);
        String dispatch = java.substring(start,
                java.indexOf("private boolean isOkRoutedToActivity", start));
        int guard = dispatch.indexOf("feedbackLaunchPending");
        assertTrue("dispatchKeyEvent must guard on feedbackLaunchPending", guard >= 0);
        assertTrue("pending guard must precede handleOkKey route",
                guard < dispatch.indexOf("handleOkKey(event)"));
        String guardBody = dispatch.substring(guard,
                dispatch.indexOf("return true;", guard) + "return true;".length());
        assertTrue("guard must only swallow OK keys",
                guardBody.contains("KEYCODE_DPAD_CENTER") && guardBody.contains("KEYCODE_ENTER"));
        assertFalse("guard must not swallow BACK (normal return)",
                guardBody.contains("KEYCODE_BACK"));
        // isOkRoutedToActivity 同口径兜底（DOWN 侧）
        String routed = java.substring(java.indexOf("private boolean isOkRoutedToActivity()"),
                java.indexOf("public boolean onKeyDown", start));
        assertTrue("isOkRoutedToActivity must reject pending feedback launch",
                routed.indexOf("if (feedbackLaunchPending)") >= 0
                        && routed.indexOf("if (feedbackLaunchPending)")
                                < routed.indexOf("if (shareOpen)"));
        // onKeyUp 亦含 pending 守卫（双层，DOWN 已吞时 UP 再兜底）
        String onKeyUp = java.substring(java.indexOf("public boolean onKeyUp"),
                java.indexOf("private long okLongPressThresholdMs",
                        java.indexOf("public boolean onKeyUp")));
        assertTrue("onKeyUp OK guard must include feedbackLaunchPending",
                onKeyUp.indexOf("feedbackLaunchPending")
                        < onKeyUp.indexOf("handleOkKey(event)"));
    }

    @Test
    public void feedbackReturnRestoresFocusByLaunchSource() throws Exception {
        // reviewer-39 #2：REQ_FEEDBACK 返回必须恢复焦点（非直接 return），
        // 直播 showMenu+回焦捕获的「更多」按钮，设置重开面板回焦「更多」行；
        // onResume 兜底消费同一 pending 标志。
        String java = playerActivitySource();
        int result = java.indexOf("protected void onActivityResult");
        String resultBody = java.substring(result,
                java.indexOf("protected void onResume", result));
        int feedbackBranch = resultBody.indexOf("requestCode == REQ_FEEDBACK");
        assertTrue("onActivityResult must branch on REQ_FEEDBACK", feedbackBranch >= 0);
        assertTrue("REQ_FEEDBACK branch must precede REQ_LOGIN handling",
                feedbackBranch < resultBody.indexOf("requestCode != REQ_LOGIN"));
        String feedbackSegment = resultBody.substring(feedbackBranch,
                resultBody.indexOf("requestCode != REQ_LOGIN", feedbackBranch));
        assertTrue("REQ_FEEDBACK branch must restore focus",
                feedbackSegment.contains("restoreFeedbackReturnFocus();"));
        int restore = java.indexOf("private void restoreFeedbackReturnFocus()");
        String restoreBody = java.substring(restore,
                java.indexOf("private void closeLiveMorePanel()", restore));
        assertTrue("restore must be pending-gated (idempotent)",
                restoreBody.contains("if (!feedbackLaunchPending)")
                        && restoreBody.contains("feedbackLaunchPending = false;"));
        assertTrue("settings source must reopen settings panel at more row",
                restoreBody.contains("settingsPanel.restoreAtMoreRow()"));
        assertTrue("live source must showMenu then focus captured source",
                restoreBody.indexOf("showMenu();")
                        < restoreBody.indexOf("placeMenuDefaultFocus(target)"));
        assertTrue("live focus placement must check isShown",
                restoreBody.contains("target != null && target.isShown()"));
        int resume = java.indexOf("protected void onResume()");
        String resumeBody = java.substring(resume, java.indexOf("protected void onPause", resume));
        assertTrue("onResume must consume pending feedback launch as fallback",
                resumeBody.indexOf("feedbackLaunchPending")
                        < resumeBody.indexOf("restoreFeedbackReturnFocus()"));
        // 直播捕获必须在静默收口（置空 liveMoreReturnFocus）之前
        int launch = java.indexOf("private void launchFeedbackFromLiveMore()");
        String launchBody = java.substring(launch,
                java.indexOf("private void focusLiveMoreRow", launch));
        assertTrue("launch must capture return focus before silent close",
                launchBody.indexOf("feedbackLaunchReturnFocus = liveMoreReturnFocus")
                        < launchBody.indexOf("closeLiveMorePanelSilently();")
                        && launchBody.indexOf("closeLiveMorePanelSilently();")
                                < launchBody.indexOf("openHelpFeedback();"));
    }

    @Test
    public void feedbackTouchRowLaunchesDirectlyWithoutSelectedRow() throws Exception {
        // reviewer-39 #3：903 行触摸必须直达反馈启动口，不经按
        // liveMoreSelectedRow 分流的 handleLiveMoreConfirm（默认 0 时误切弹幕）。
        String java = playerActivitySource();
        int row = java.indexOf("private View buildLiveMoreFeedbackRow()");
        String rowBody = java.substring(row, java.indexOf("private void handleLiveMoreConfirm", row));
        int click = rowBody.indexOf("setOnClickListener");
        assertTrue("903 row must have a click listener", click >= 0);
        // 仅取 onClick 方法体（注释提及分流名不算调用）
        int onClick = rowBody.indexOf("public void onClick", click);
        String clickBody = rowBody.substring(onClick,
                rowBody.indexOf("});", onClick) + 2);
        assertTrue("touch click must launch feedback directly",
                clickBody.contains("launchFeedbackFromLiveMore();"));
        assertFalse("touch click must not dispatch via selected row",
                clickBody.contains("handleLiveMoreConfirm()"));
        // 键盘分流仍走同一启动口；启动口本身不得依赖选中行（防双路径漂移）
        String launchBody = java.substring(java.indexOf("private void launchFeedbackFromLiveMore()"),
                java.indexOf("private void focusLiveMoreRow",
                        java.indexOf("private void launchFeedbackFromLiveMore()")));
        assertFalse("launch helper must not depend on selected row",
                launchBody.contains("liveMoreSelectedRow")
                        || launchBody.contains("liveMoreRowIsFeedback"));
        String confirmBody = java.substring(java.indexOf("private void handleLiveMoreConfirm()"),
                java.indexOf("private void launchFeedbackFromLiveMore()"));
        assertTrue("keyboard 903 dispatch must use the same launch helper",
                confirmBody.contains("launchFeedbackFromLiveMore();"));
    }

    @Test
    public void liveMoreToggleOnlyOnFirstDownRepeatGuarded() throws Exception {
        String java = playerActivitySource();
        int onKeyDown = java.indexOf("public boolean onKeyDown");
        int branch = java.indexOf("if (liveMorePanelOpen)", onKeyDown);
        assertTrue("onKeyDown liveMore branch missing", branch >= 0);
        String block = java.substring(branch,
                java.indexOf("// TRI-04/34", branch));
        // LEFT/RIGHT/OK 激活仅首次 DOWN（repeatCount==0）；自动重复不得再翻转/跳转
        int leftCase = block.indexOf("case KeyEvent.KEYCODE_DPAD_LEFT:");
        int backCase = block.indexOf("case KeyEvent.KEYCODE_BACK:", leftCase);
        String toggleCase = block.substring(leftCase, backCase);
        assertTrue("confirm must be guarded by repeatCount==0",
                toggleCase.contains("event.getRepeatCount() == 0")
                        && toggleCase.indexOf("event.getRepeatCount() == 0")
                                < toggleCase.indexOf("handleLiveMoreConfirm();"));
        // UP/DOWN 行内移动保留自动重复：该段不得出现 repeat 守卫
        String upDownCase = block.substring(0, leftCase);
        assertFalse("UP/DOWN navigation must keep auto-repeat",
                upDownCase.contains("getRepeatCount"));
        assertTrue(upDownCase.contains("liveMoreNextSelection("));
    }

    @Test
    public void liveMenuRowLayoutCommentIncludes46OfficialOrder() throws Exception {
        String java = playerActivitySource();
        int start = java.indexOf("private void applyLiveMenuRowLayout()");
        assertTrue("applyLiveMenuRowLayout missing", start >= 0);
        String method = java.substring(start,
                java.indexOf("private void applyMenuVisibilityForContent", start));
        int xmlOrder = method.indexOf("// 行2 XML 序");
        int visibleOrder = method.indexOf("// 弹幕插在", xmlOrder);
        assertTrue("row2 XML-order comment missing", xmlOrder >= 0 && visibleOrder > xmlOrder);
        String comment = method.substring(xmlOrder, method.indexOf("int nextSlot", visibleOrder));
        assertTrue("XML-order comment must place btnMenuMore after btnMenuWatchPhone",
                comment.indexOf("btnMenuWatchPhone") >= 0
                        && comment.indexOf("btnMenuWatchPhone") < comment.indexOf("btnMenuMore")
                        && comment.indexOf("btnMenuMore") < comment.indexOf("btnMenuSpeed"));
        assertTrue("visible-order comment must include 46 after 51 and before 47",
                comment.indexOf("用手机看(51)") < comment.indexOf("更多(46)")
                        && comment.indexOf("更多(46)") < comment.indexOf("举报(47)"));
    }

    @Test
    public void liveMoreRowIdsDeclarationContains901Then903() throws Exception {
        String java = playerActivitySource();
        assertTrue(java.contains("static final int LIVE_MORE_DANMAKU = 901;"));
        assertTrue(java.contains("static final int LIVE_MORE_FEEDBACK = 903;"));
        int start = java.indexOf("static int[] liveMoreRowIds()");
        assertTrue("liveMoreRowIds missing", start >= 0);
        String decl = java.substring(start, java.indexOf("static int liveMoreRowIdAt", start));
        String ret = decl.substring(decl.indexOf("return new int"));
        assertTrue("liveMoreRowIds must be 901 then 903",
                ret.indexOf("LIVE_MORE_DANMAKU") >= 0
                        && ret.indexOf("LIVE_MORE_DANMAKU") < ret.indexOf("LIVE_MORE_FEEDBACK"));
        assertTrue("label resources must include 903 feedback in same order",
                java.substring(java.indexOf("static int[] liveMoreRowLabelRes()"),
                        java.indexOf("static boolean shouldPauseForExternal"))
                        .indexOf("player_live_more_danmaku_switch")
                        < java.substring(java.indexOf("static int[] liveMoreRowLabelRes()"),
                        java.indexOf("static boolean shouldPauseForExternal"))
                        .indexOf("player_live_more_feedback"));
    }
}
