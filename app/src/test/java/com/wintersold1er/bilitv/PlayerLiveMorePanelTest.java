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
 * {@code MoreMenuData$b.V()} 903 仅 BLRouter 跳官方内嵌 {@code /faq}
 * （requestCode 0x3040）——本 app 无 FAQ 页，故 903 阻塞不展示假入口。
 * 本面板与 VOD/PGC type=9「更多」（PlayerSettingsPanel 906/902/908/911）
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
    public void liveMorePanelContainsOnly901DanmakuSwitch() {
        assertEquals(1, PlayerActivity.liveMoreRowCount());
        assertArrayEquals(new int[]{901}, PlayerActivity.liveMoreRowIds());
        // 903 阻塞（官方仅 /faq 路由，无 FAQ 页）/ VOD 专属 906/902/908/911
        // 均不得混入直播子面板
        List<Integer> ids = new ArrayList<>();
        for (int id : PlayerActivity.liveMoreRowIds()) {
            ids.add(id);
        }
        assertFalse(ids.contains(903));
        assertFalse(ids.contains(906));
        assertFalse(ids.contains(902));
        assertFalse(ids.contains(908));
        assertFalse(ids.contains(911));
        assertArrayEquals(new int[]{R.string.player_live_more_danmaku_switch},
                PlayerActivity.liveMoreRowLabelRes());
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
        // 单行（当前仅 901）：UP/DOWN 恒停首行
        assertEquals(0, PlayerActivity.liveMoreNextSelection(0, KeyEvent.KEYCODE_DPAD_DOWN, 1));
        assertEquals(0, PlayerActivity.liveMoreNextSelection(0, KeyEvent.KEYCODE_DPAD_UP, 1));
        // 扩容预留（903 解阻塞后）：count=3 环形
        assertEquals(1, PlayerActivity.liveMoreNextSelection(0, KeyEvent.KEYCODE_DPAD_DOWN, 3));
        assertEquals(0, PlayerActivity.liveMoreNextSelection(2, KeyEvent.KEYCODE_DPAD_DOWN, 3));
        assertEquals(2, PlayerActivity.liveMoreNextSelection(0, KeyEvent.KEYCODE_DPAD_UP, 3));
        assertEquals(1, PlayerActivity.liveMoreNextSelection(1, KeyEvent.KEYCODE_DPAD_LEFT, 3));
        assertEquals(1, PlayerActivity.liveMoreNextSelection(1, KeyEvent.KEYCODE_DPAD_CENTER, 3));
        // count<=0 守卫：原样返回
        assertEquals(2, PlayerActivity.liveMoreNextSelection(2, KeyEvent.KEYCODE_DPAD_DOWN, 0));
    }

    @Test
    public void vodMorePanelUnchangedByLivePanel() {
        // VOD/PGC type=9 面板构成与官方相对序零变化（互斥独立）
        assertArrayEquals(new int[]{906, 902, 908, 911},
                PlayerSettingsPanel.moreRowIds());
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
    public void liveMoreKeyBranchClosesToMoreButtonAndSwitchesOnOk() throws Exception {
        String java = playerActivitySource();
        int onKeyDown = java.indexOf("public boolean onKeyDown");
        int branch = java.indexOf("if (liveMorePanelOpen)", onKeyDown);
        assertTrue("onKeyDown liveMore branch missing", branch >= 0);
        String block = java.substring(branch, branch + 2200);
        assertTrue("OK/left/right must toggle 901", block.contains("toggleLiveMoreDanmaku();"));
        assertTrue("UP/DOWN must use liveMoreNextSelection",
                block.contains("liveMoreNextSelection("));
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
    public void liveMoreToggleOnlyOnFirstDownRepeatGuarded() throws Exception {
        String java = playerActivitySource();
        int onKeyDown = java.indexOf("public boolean onKeyDown");
        int branch = java.indexOf("if (liveMorePanelOpen)", onKeyDown);
        assertTrue("onKeyDown liveMore branch missing", branch >= 0);
        String block = java.substring(branch,
                java.indexOf("// TRI-04/34", branch));
        // LEFT/RIGHT/OK 切换 901 仅首次 DOWN（repeatCount==0）；自动重复不得再翻转
        int leftCase = block.indexOf("case KeyEvent.KEYCODE_DPAD_LEFT:");
        int backCase = block.indexOf("case KeyEvent.KEYCODE_BACK:", leftCase);
        String toggleCase = block.substring(leftCase, backCase);
        assertTrue("901 toggle must be guarded by repeatCount==0",
                toggleCase.contains("event.getRepeatCount() == 0")
                        && toggleCase.indexOf("event.getRepeatCount() == 0")
                                < toggleCase.indexOf("toggleLiveMoreDanmaku();"));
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
    public void liveMoreRowIdsDeclarationContainsNo903() throws Exception {
        String java = playerActivitySource();
        int start = java.indexOf("static int[] liveMoreRowIds()");
        assertTrue("liveMoreRowIds missing", start >= 0);
        // 回退到方法前 javadoc，阻塞理由在注释里
        int docStart = java.lastIndexOf("/**", start);
        String decl = java.substring(docStart, java.indexOf("static int liveMoreRowCount", start));
        // 仅看 return 语句（javadoc 注释里提 903 是阻塞登记，不算入面板）
        String ret = decl.substring(decl.indexOf("return new int"));
        assertTrue(ret.contains("new int[]{901}"));
        assertFalse("903 must stay blocked (no /faq page), not in row ids",
                ret.contains("903"));
        // 阻塞理由必须留在代码注释里（/faq 路由证据）
        assertTrue("903 block reason must cite /faq route",
                decl.contains("/faq"));
    }
}
