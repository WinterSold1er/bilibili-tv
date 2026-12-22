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
 * TRI-29（线路 14 一级 tab）/ TRI-30（弹幕 toast 官方文案）/ TRI-13（播放列表 33）
 * JVM 单测：
 * <ul>
 *   <li>纯逻辑：{@link PlayerSettingsPanel#nextLineIndex} 二值翻转（非法值先钳制）、
 *       {@link PlayerActivity#playlistEntryVisible} 队列 &lt;2 / 直播门控；</li>
 *   <li>真实资源：player_strings.xml 的弹幕切换提示 = 官方 checked_toast /
 *       unchecked_toast（弹幕已开 / 弹幕已关），且 PlayerActivity 仍经
 *       player_hint_danmaku_on/off 出提示；</li>
 *   <li>行2 布局：末尾 = 设置 → 线路 → 播放列表，nextFocus 闭环，播放列表默认 gone；</li>
 *   <li>接线同源：menuRow2Items 末尾含 btnMenuLine/btnMenuPlaylist；直播数组不含；
 *       MENU_LINE 经 nextLineIndex + setLineIndex + handleLineChanged；设置面板
 *       onLineChanged 委托同一 handleLineChanged；播放列表复用队列芯片与切集路径。</li>
 * </ul>
 */
public class PlayerLinePlaylistMenuTest {

    private static String readRepoFile(String repoRelativePath) throws Exception {
        return new String(Files.readAllBytes(
                locateRepoFile(repoRelativePath).toPath()), StandardCharsets.UTF_8);
    }

    private static Document parseXml(String repoRelativePath) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(false);
        return factory.newDocumentBuilder().parse(locateRepoFile(repoRelativePath));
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

    private static String stringValue(Document doc, String name) {
        NodeList all = doc.getElementsByTagName("string");
        for (int i = 0; i < all.getLength(); i++) {
            Element el = (Element) all.item(i);
            if (name.equals(el.getAttribute("name"))) {
                return el.getTextContent();
            }
        }
        return null;
    }

    // ---- TRI-29 纯逻辑：线路二值翻转 ----

    @Test
    public void nextLineIndexFlipsMainAndBackup() {
        assertEquals(1, PlayerSettingsPanel.nextLineIndex(0));
        assertEquals(0, PlayerSettingsPanel.nextLineIndex(1));
        // 双重翻转回到原值（底栏 OK 连点 / 设置面板行 LEFT-RIGHT 同源行为）。
        assertEquals(0, PlayerSettingsPanel.nextLineIndex(PlayerSettingsPanel.nextLineIndex(0)));
        assertEquals(1, PlayerSettingsPanel.nextLineIndex(PlayerSettingsPanel.nextLineIndex(1)));
    }

    @Test
    public void nextLineIndexClampsOutOfRangeBeforeFlipping() {
        // 非法/脏值先钳制为 0（主线路），再翻转 → 1；不得产生 2+ 线路索引。
        assertEquals(1, PlayerSettingsPanel.nextLineIndex(-1));
        assertEquals(1, PlayerSettingsPanel.nextLineIndex(99));
        assertEquals(1, PlayerSettingsPanel.nextLineIndex(2));
    }

    @Test
    public void clampLineIndexKeepsOnlyBackupAsOne() {
        assertEquals(0, PlayerSettingsPanel.clampLineIndex(0));
        assertEquals(1, PlayerSettingsPanel.clampLineIndex(1));
        assertEquals(0, PlayerSettingsPanel.clampLineIndex(-5));
        assertEquals(0, PlayerSettingsPanel.clampLineIndex(7));
    }

    // ---- TRI-13 纯逻辑：播放列表门控 ----

    @Test
    public void playlistEntryVisibleRequiresNonLiveQueueOfAtLeastTwo() {
        assertTrue("VOD queue of 2 shows playlist",
                PlayerActivity.playlistEntryVisible(false, 2));
        assertTrue("PGC queue of 12 shows playlist",
                PlayerActivity.playlistEntryVisible(false, 12));
        assertFalse("single-part queue hides playlist",
                PlayerActivity.playlistEntryVisible(false, 1));
        assertFalse("empty queue hides playlist",
                PlayerActivity.playlistEntryVisible(false, 0));
        assertFalse("negative queue size hides playlist",
                PlayerActivity.playlistEntryVisible(false, -3));
        assertFalse("live never shows playlist (no queue)",
                PlayerActivity.playlistEntryVisible(true, 12));
    }

    // ---- TRI-30：官方 toast 文案 ----

    @Test
    public void danmakuToggleToastUsesOfficialCheckedUncheckedText() throws Exception {
        Document strings = parseXml("app/src/main/res/values/player_strings.xml");
        assertEquals("弹幕已开", stringValue(strings, "player_hint_danmaku_on"));
        assertEquals("弹幕已关", stringValue(strings, "player_hint_danmaku_off"));

        String java = readRepoFile(
                "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
        assertTrue("setDanmakuEnabled must toast via official hint strings",
                java.contains("R.string.player_hint_danmaku_on")
                        && java.contains("R.string.player_hint_danmaku_off"));
    }

    // ---- TRI-29/13 布局：行2 末尾线路 → 播放列表 ----

    @Test
    public void row2EndsWithLineThenPlaylistInClosedFocusLoop() throws Exception {
        Document doc = parseXml("app/src/main/res/layout/activity_player.xml");
        Element row2 = findById(doc, "player_menu_row2");
        assertNotNull("layout missing player_menu_row2", row2);
        List<String> ids = directChildIds(row2);
        // TRI-06：行2 最末追加直播举报（47），播放列表不再是末项。
        assertEquals(Arrays.asList("btn_menu_settings", "btn_menu_line",
                        "btn_menu_playlist", "btn_menu_report"),
                ids.subList(ids.size() - 4, ids.size()));

        // 末尾四项 nextFocus 闭环：设置 → 线路 → 播放列表 → 举报 → 下一集（首项），逆向同理。
        assertEquals("btn_menu_line", refName(findById(doc, "btn_menu_settings")
                .getAttribute("android:nextFocusRight")));
        assertEquals("btn_menu_playlist", refName(findById(doc, "btn_menu_line")
                .getAttribute("android:nextFocusRight")));
        assertEquals("btn_menu_report", refName(findById(doc, "btn_menu_playlist")
                .getAttribute("android:nextFocusRight")));
        assertEquals("btn_menu_next", refName(findById(doc, "btn_menu_report")
                .getAttribute("android:nextFocusRight")));
        assertEquals("btn_menu_line", refName(findById(doc, "btn_menu_playlist")
                .getAttribute("android:nextFocusLeft")));
        assertEquals("btn_menu_settings", refName(findById(doc, "btn_menu_line")
                .getAttribute("android:nextFocusLeft")));
        assertEquals("btn_menu_playlist", refName(findById(doc, "btn_menu_report")
                .getAttribute("android:nextFocusLeft")));

        // 播放列表默认 gone（队列门控刷新前不误显）；线路默认可见（VOD 形态）。
        assertEquals("gone", findById(doc, "btn_menu_playlist")
                .getAttribute("android:visibility"));
        assertFalse("line must not default to gone",
                "gone".equals(findById(doc, "btn_menu_line")
                        .getAttribute("android:visibility")));
        assertEquals("true", findById(doc, "btn_menu_line")
                .getAttribute("android:focusable"));
        assertEquals("true", findById(doc, "btn_menu_playlist")
                .getAttribute("android:focusable"));

        // 行2 间距：非末项均 layout_marginEnd=10.67dp（与行2 其它项一致），
        // 末项播放列表无尾 marginEnd。settings 缺此项会与线路贴死。
        assertEquals("10.67dp", findById(doc, "btn_menu_settings")
                .getAttribute("android:layout_marginEnd"));
        assertEquals("10.67dp", findById(doc, "btn_menu_line")
                .getAttribute("android:layout_marginEnd"));
        assertEquals("", findById(doc, "btn_menu_playlist")
                .getAttribute("android:layout_marginEnd"));
    }

    // ---- 接线同源 ----

    @Test
    public void row2ArrayEndsWithLineAndPlaylistButLiveArrayExcludesThem() throws Exception {
        String java = readRepoFile(
                "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");

        Matcher m = Pattern.compile(
                "menuRow2Items\\s*=\\s*new\\s+View\\s*\\[\\]\\s*\\{([^}]*)\\}")
                .matcher(java);
        assertTrue("menuRow2Items initializer not found", m.find());
        List<String> fields = new ArrayList<>();
        Matcher fm = Pattern.compile("\\bbtnMenu[A-Za-z0-9_]+\\b").matcher(m.group(1));
        while (fm.find()) {
            fields.add(fm.group());
        }
        assertEquals(Arrays.asList("btnMenuSettings", "btnMenuLine", "btnMenuPlaylist"),
                fields.subList(fields.size() - 3, fields.size()));

        Matcher live = Pattern.compile(
                "liveMenuRow2Items\\s*=\\s*new\\s+View\\s*\\[\\]\\s*\\{([^}]*)\\}")
                .matcher(java);
        assertTrue("liveMenuRow2Items initializer not found", live.find());
        // 线路(14) 已接直播：入 liveMenuRow2Items 且在举报(47) 之前（官方 list[3] 在 list[4] 前）。
        assertTrue("live single-row must include line (type 14)",
                live.group(1).contains("btnMenuLine"));
        assertTrue("live line must precede report",
                live.group(1).indexOf("btnMenuLine") < live.group(1).indexOf("btnMenuReport"));
        assertFalse("live single-row must not include playlist (no live queue)",
                live.group(1).contains("btnMenuPlaylist"));
    }

    @Test
    public void lineEntrySharesSettingsPanelPersistenceAndEffectPath() throws Exception {
        String java = readRepoFile(
                "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
        // 底栏入口：读当前值 → nextLineIndex(cur,count,1) wrap → setLineIndex 持久化 → handleLineChanged 生效。
        assertTrue("MENU_LINE must toggle through shared line model",
                Pattern.compile("private void handleLineToggle\\(\\) \\{.*?nextLineIndex\\s*\\(\\s*"
                        + "PlayerSettingsPanel\\.getLineIndex\\(this\\), count, 1\\).*?"
                        + "setLineIndex\\(this, next\\);.*?handleLineChanged\\(next\\);",
                        Pattern.DOTALL).matcher(java).find());
        // 设置面板回调委托同一收口（提示 + VOD 重取地址只此一处）。
        assertTrue("settings onLineChanged must delegate to handleLineChanged",
                Pattern.compile("public void onLineChanged\\(int line\\) \\{\\s*"
                        + "handleLineChanged\\(line\\);", Pattern.DOTALL).matcher(java).find());
        // 直播线路按 lineUrls 非空可见、VOD 按候选数 >=2（lineEntryVisible 纯函数）。
        assertTrue("line visibility must go through refreshLineEntryVisibility",
                java.contains("refreshLineEntryVisibility();")
                        && java.contains("static boolean lineEntryVisible(boolean isLive, int lineCount)"));
    }

    @Test
    public void playlistReusesQueueChipsAndExistingSwitchPaths() throws Exception {
        String java = readRepoFile(
                "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
        assertTrue("openPlaylist must build PGC chips from pgcEpisodes",
                Pattern.compile("private void openPlaylist\\(\\) \\{.*?buildPgcEpisodeChips\\(\\)",
                        Pattern.DOTALL).matcher(java).find());
        assertTrue("openPlaylist must build UGC chips from episodePages",
                Pattern.compile("private void openPlaylist\\(\\) \\{.*?buildEpisodeChips\\(\\)",
                        Pattern.DOTALL).matcher(java).find());
        assertTrue("openPlaylist must gate on playlistEntryVisible",
                java.contains("if (!playlistEntryVisible(isLive, currentQueueSize()))"));
        assertTrue("playlist title uses official-style count string",
                java.contains("R.string.player_panel_title_playlist_count"));
        assertTrue("BACK collapse must route playlist to closePlaylist",
                Pattern.compile("private void collapseEpisodePanel\\(int tab\\) \\{.*?}"
                        + "\\s*(?://[^\\n]*\\n\\s*)*if \\(playlistOpen\\) \\{\\s*"
                        + "closePlaylist\\(\\);",
                        Pattern.DOTALL).matcher(java).find());
        // 芯片点击仍走既有切集路径（buildPgcEpisodeChips/buildEpisodeChips 内绑定）。
        assertTrue("PGC chips switch via switchToPgcEpisode",
                java.contains("switchToPgcEpisode(index)"));
        assertTrue("UGC chips switch via switchToEpisode",
                java.contains("switchToEpisode(index)"));
    }

    @Test
    public void playlistStringsPresent() throws Exception {
        Document strings = parseXml("app/src/main/res/values/strings_player.xml");
        assertEquals("播放列表", stringValue(strings, "player_menu_playlist"));
        assertEquals("播放列表（%1$d）",
                stringValue(strings, "player_panel_title_playlist_count"));
    }

    // ---- N 线路纯逻辑（clamp/next 按 size） ----

    @Test
    public void clampLineIndexWithSizeBounds() {
        assertEquals(0, PlayerSettingsPanel.clampLineIndex(-3, 5));
        assertEquals(2, PlayerSettingsPanel.clampLineIndex(2, 5));
        assertEquals(4, PlayerSettingsPanel.clampLineIndex(99, 5));
        assertEquals(0, PlayerSettingsPanel.clampLineIndex(3, 1));
        assertEquals(0, PlayerSettingsPanel.clampLineIndex(3, 0));
    }

    @Test
    public void nextLineIndexWithSizeWrapsForwardAndBackward() {
        assertEquals(1, PlayerSettingsPanel.nextLineIndex(0, 5, 1));
        assertEquals(0, PlayerSettingsPanel.nextLineIndex(4, 5, 1));
        assertEquals(4, PlayerSettingsPanel.nextLineIndex(0, 5, -1));
        assertEquals(3, PlayerSettingsPanel.nextLineIndex(4, 5, -1));
        assertEquals(2, PlayerSettingsPanel.nextLineIndex(2, 5, 0));
        assertEquals(1, PlayerSettingsPanel.nextLineIndex(0, 5)); // forward overload
        assertEquals(0, PlayerSettingsPanel.nextLineIndex(0, 1, 1));
        assertEquals(0, PlayerSettingsPanel.nextLineIndex(7, 0, 1));
    }

    // ---- reviewer-11 整改接线：意图失效 / 直播复位 / 音频选线 / 未知线路数 ----

    @Test
    public void lineSwitchIntentInvalidatedOnAllNonLinePaths() throws Exception {
        String java = readRepoFile(
                "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
        // 统一失效收口：invalidateRestoreIntents 同时作废线路意图与重 prepare
        // 保位意图（同内容重 prepare 保位修复泛化后，所有原 pendingLineSwitch
        // 失效点经此收口，语义不变且不漏新意图）。
        assertTrue("invalidateRestoreIntents must invalidate line-switch intent",
                Pattern.compile("private void invalidateRestoreIntents\\(\\) \\{.*?pendingLineSwitch\\.invalidate\\(\\)",
                        Pattern.DOTALL).matcher(java).find());
        assertTrue("invalidateRestoreIntents must invalidate reprepare intent",
                Pattern.compile("private void invalidateRestoreIntents\\(\\) \\{.*?pendingReprepareRestore\\.invalidate\\(\\)",
                        Pattern.DOTALL).matcher(java).find());
        // 错误页与会员受限终态集中失效（覆盖 sel==null / url==null / onError showError）。
        assertTrue("showError must invalidate restore intents",
                Pattern.compile("private void showError\\(String message\\) \\{.*?invalidateRestoreIntents\\(\\)",
                        Pattern.DOTALL).matcher(java).find());
        assertTrue("showVipRequired must invalidate restore intents",
                Pattern.compile("private void showVipRequired\\(String message\\) \\{.*?invalidateRestoreIntents\\(\\)",
                        Pattern.DOTALL).matcher(java).find());
        // 非线路 restart 失效；线路 restart 保留 arm（lineSwitchRestartPending 标记）。
        assertTrue("restartPlayback must invalidate unless from line switch",
                Pattern.compile("private void restartPlayback\\(\\) \\{.*?lineSwitchRestartPending.*?invalidateRestoreIntents\\(\\)",
                        Pattern.DOTALL).matcher(java).find());
        assertTrue("handleLineChanged(VOD) must arm + mark line-switch restart",
                Pattern.compile("private void handleLineChanged\\(int line\\) \\{.*?pendingLineSwitch\\.arm\\(.+?lineSwitchRestartPending = true;",
                        Pattern.DOTALL).matcher(java).find());
        // 切集 / 切清晰度 / 错误重试显式失效。
        assertTrue("switchToEpisode must invalidate",
                Pattern.compile("private void switchToEpisode\\(int index\\) \\{.*?invalidateRestoreIntents\\(\\)",
                        Pattern.DOTALL).matcher(java).find());
        assertTrue("switchToPgcEpisode must invalidate",
                Pattern.compile("private void switchToPgcEpisode\\(int index\\) \\{.*?invalidateRestoreIntents\\(\\)",
                        Pattern.DOTALL).matcher(java).find());
        assertTrue("applyQualityOption must invalidate",
                Pattern.compile("private void applyQualityOption\\(int qn\\) \\{.*?invalidateRestoreIntents\\(\\)",
                        Pattern.DOTALL).matcher(java).find());
        assertTrue("enterPlayback must invalidate",
                Pattern.compile("private void enterPlayback\\(\\) \\{.*?invalidateRestoreIntents\\(\\)",
                        Pattern.DOTALL).matcher(java).find());
        // 消费点统一单次消费（prepareDash / prepareSource 经
        // consumeRestoreSeekAfterPrepare 读线路意图优先、再读重 prepare 意图）。
        assertTrue("prepareDash must consume restore intents once",
                Pattern.compile("private void prepareDash\\(Models\\.PlayurlData data, DashPickResult pick\\) \\{.*?consumeRestoreSeekAfterPrepare\\(\\)",
                        Pattern.DOTALL).matcher(java).find());
        assertTrue("prepareSource must consume restore intents once",
                Pattern.compile("private void prepareSource\\(String url.*?consumeRestoreSeekAfterPrepare\\(\\)",
                        Pattern.DOTALL).matcher(java).find());
        assertTrue("unified consume must read line intent first",
                Pattern.compile("private void consumeRestoreSeekAfterPrepare\\(\\) \\{.*?pendingLineSwitch\\.consumeSnapshot\\(\\)",
                        Pattern.DOTALL).matcher(java).find());
        assertFalse("legacy pendingLineSwitchPosition field must be gone",
                java.contains("pendingLineSwitchPosition"));
    }

    @Test
    public void vodLineSwitchInvalidatesReprepareIntentBeforeArming() throws Exception {
        String java = readRepoFile(
                "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
        // reviewer-13：detectStall 已 arm 的 reprepare 意图与新线路意图不得
        // 同时 armed——VOD handleLineChanged 在 arm 线路意图前统一失效
        // （invalidateRestoreIntents 同时作废 reprepare + READY 暂存）。
        assertTrue("VOD handleLineChanged must invalidate before arming line intent",
                Pattern.compile("private void handleLineChanged\\(int line\\) \\{.*?showHint\\(getString\\(R\\.string\\.player_hint_line_switched, lineDisplayName\\(line\\)\\)\\);[\\s\\S]*?invalidateRestoreIntents\\(\\);[\\s\\S]*?pendingLineSwitch\\.arm\\(",
                        Pattern.DOTALL).matcher(java).find());
        // restartPlayback 线路分支同样作废 reprepare（第二道互斥收口）。
        assertTrue("restartPlayback line branch must invalidate reprepare intent",
                Pattern.compile("private void restartPlayback\\(\\) \\{.*?\\} else \\{.*?pendingReprepareRestore\\.invalidate\\(\\);",
                        Pattern.DOTALL).matcher(java).find());
    }

    @Test
    public void liveLineSwitchAndFetchResetFailoverFlagsAndUseWrap() throws Exception {
        String java = readRepoFile(
                "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
        // 切线：复位 FLV/HLS 标志后 prepareSource 新线（不 seek、不重取）。
        assertTrue("handleLineChanged(live) must reset failover flags before prepareSource",
                Pattern.compile("private void handleLineChanged\\(int line\\) \\{.*?resetLiveFailoverForNewLine\\(\".*?\"\\.equals\\(currentLivePlayInfo\\.format\\)\\);\\s*prepareSource\\(",
                        Pattern.DOTALL).matcher(java).find());
        // 取流：wrap 归一（不 clamp）+ 复位标志。
        assertTrue("fetchLiveStream must wrap-normalize live line",
                Pattern.compile("private void fetchLiveStream\\(\\) \\{.*?LivePlayInfo\\.wrapLineIndex\\(\\s*PlayerSettingsPanel\\.getLineIndex",
                        Pattern.DOTALL).matcher(java).find());
        assertTrue("fetchLiveStream must reset failover flags",
                Pattern.compile("private void fetchLiveStream\\(\\) \\{.*?resetLiveFailoverForNewLine\\(\"flv\"\\.equals\\(info\\.format\\)\\)",
                        Pattern.DOTALL).matcher(java).find());
        assertFalse("fetchLiveStream must not clamp live line",
                Pattern.compile("private void fetchLiveStream\\(\\) \\{.*?clampLineIndex",
                        Pattern.DOTALL).matcher(java).find());
        // 复位 helper 三标志全置（backupTried / hlsAttempted 清 false）。
        assertTrue("resetLiveFailoverForNewLine must clear both tried flags",
                Pattern.compile("private void resetLiveFailoverForNewLine\\(boolean isFlv\\) \\{.*?liveFlvBackupTried = false;.*?liveHlsAttempted = false;",
                        Pattern.DOTALL).matcher(java).find());
    }

    @Test
    public void prepareDashSelectsAudioBySameLineIndex() throws Exception {
        String java = readRepoFile(
                "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
        assertTrue("prepareDash must select audio via selectDashAudioUrl(a, dashLine)",
                Pattern.compile("private void prepareDash\\(Models\\.PlayurlData data, DashPickResult pick\\) \\{.*?selectDashAudioUrl\\(a, dashLine\\)",
                        Pattern.DOTALL).matcher(java).find());
        assertTrue("audio source must use selectedAudioUrl, not a.base_url",
                java.contains("MediaItem.fromUri(selectedAudioUrl)"));
        assertTrue("dashAudioLineCandidates must build from base_url + backup_url",
                Pattern.compile("static java\\.util\\.List<String> dashAudioLineCandidates.*?buildLineCandidates\\(a\\.base_url, a\\.backup_url\\)",
                        Pattern.DOTALL).matcher(java).find());
    }

    @Test
    public void settingsPanelUnknownLineCountDoesNotClampOrStep() throws Exception {
        String panel = readRepoFile(
                "app/src/main/java/com/wintersold1er/bilitv/PlayerSettingsPanel.java");
        assertTrue("setLineCount(<=0) must store unknown sentinel without touching line",
                Pattern.compile("public void setLineCount\\(int count\\) \\{.*?if \\(count <= 0\\) \\{\\s*lineCount = 0;\\s*return;",
                        Pattern.DOTALL).matcher(panel).find());
        assertTrue("adjust line row must guard on lineRowSteppable",
                Pattern.compile("case 2: \\{.*?if \\(!lineRowSteppable\\(lineCount\\)\\)",
                        Pattern.DOTALL).matcher(panel).find());
        String java = readRepoFile(
                "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
        // 未取流直播传 0 哨兵，不再传 1 假装单线。
        assertTrue("openSettingsPanel must pass 0 for unfetched live",
                Pattern.compile("settingsPanel\\.setLineCount\\(isLive\\s*\\? \\(currentLivePlayInfo != null.*?\\? currentLivePlayInfo\\.lineUrls\\.size\\(\\) : 0\\)",
                        Pattern.DOTALL).matcher(java).find());
    }
}
