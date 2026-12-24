package com.wintersold1er.bilitv;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;

import android.view.KeyEvent;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/**
 * TRI-04/TRI-34「更多」二级面板单测（JVM，零 Android 依赖）：
 * 官方 menu_v2_default.json type=9 button 组 v159 序
 * 906/901/902/903/907/908/910/911；本仓库落地 906/901/902/903/908/911
 * （官方相对序，901 在 906 之后第二位），907 仅 clip 可用时展示、910
 * 无能力不展示。断言行序、开关值映射、环形选行、902/903 分流
 * 与按键层序（videoInfoOpen 压制设置面板）。
 */
public class PlayerMorePanelTest {

    @Test
    public void moreRowsKeepOfficialV159RelativeOrder() {
        // 901 在 906 之后第二位（官方序 906/901/902/903/908/911，clip 不可用）
        assertEquals(901, PlayerSettingsPanel.MORE_DANMAKU);
        assertEquals(6, PlayerSettingsPanel.moreRowCount(false));
        assertArrayEquals(new int[]{
                        PlayerSettingsPanel.MORE_PROGRESS,
                        PlayerSettingsPanel.MORE_DANMAKU,
                        PlayerSettingsPanel.MORE_VIDEO_INFO,
                        PlayerSettingsPanel.MORE_FEEDBACK,
                        PlayerSettingsPanel.MORE_MIRROR,
                        PlayerSettingsPanel.MORE_ONLINE},
                PlayerSettingsPanel.moreRowIds(false));
        assertArrayEquals(new int[]{906, 901, 902, 903, 908, 911},
                PlayerSettingsPanel.moreRowIds(false));
        assertEquals(901, PlayerSettingsPanel.moreRowIds(false)[1]);
        assertArrayEquals(new int[]{
                        R.string.player_more_progress_display,
                        R.string.player_more_danmaku_switch,
                        R.string.player_more_video_info,
                        R.string.player_more_feedback,
                        R.string.player_more_mirror,
                        R.string.player_more_online_display},
                PlayerSettingsPanel.moreRowLabelRes(false));
        // clip 可用时 907 插在 903 与 908 之间（官方序 906/901/902/903/907/908/911，910 不落）
        assertEquals(7, PlayerSettingsPanel.moreRowCount(true));
        assertArrayEquals(new int[]{906, 901, 902, 903, 907, 908, 911},
                PlayerSettingsPanel.moreRowIds(true));
        assertEquals(R.string.player_more_danmaku_switch,
                PlayerSettingsPanel.moreRowLabelRes(true)[1]);
        assertEquals(R.string.player_more_skip_titles_endings,
                PlayerSettingsPanel.moreRowLabelRes(true)[4]);
        // 每次返回新数组：调用方改动不污染后续构建
        assertNotSame(PlayerSettingsPanel.moreRowIds(true), PlayerSettingsPanel.moreRowIds(true));
    }

    @Test
    public void restoreMoreSelectionKeepsRowIdAcross907InsertAndRemove() {
        // D4：907 插入后焦点 id 不变，索引随之平移（908: 4→5；901 静态第二位不参与平移）
        int[] noClip = PlayerSettingsPanel.moreRowIds(false);
        int[] withClip = PlayerSettingsPanel.moreRowIds(true);
        assertEquals(5, PlayerSettingsPanel.restoreMoreSelection(noClip, 4, withClip));
        assertEquals(4, PlayerSettingsPanel.restoreMoreSelection(withClip, 5, noClip));
        // 901 插入/移除 907 时索引不变
        assertEquals(1, PlayerSettingsPanel.restoreMoreSelection(noClip, 1, withClip));
        assertEquals(1, PlayerSettingsPanel.restoreMoreSelection(withClip, 1, noClip));
        // 首行/末行 id 保留
        assertEquals(0, PlayerSettingsPanel.restoreMoreSelection(noClip, 0, withClip));
        assertEquals(6, PlayerSettingsPanel.restoreMoreSelection(withClip, 6, withClip));
        // 选中 907 后 clip 复位：id 消失，钳制到同索引相邻行（908）
        assertEquals(4, PlayerSettingsPanel.restoreMoreSelection(withClip, 4, noClip));
        // 旧索引越界/非法或新行集为空 → 0
        assertEquals(0, PlayerSettingsPanel.restoreMoreSelection(noClip, 99, withClip));
        assertEquals(0, PlayerSettingsPanel.restoreMoreSelection(noClip, -1, withClip));
        assertEquals(0, PlayerSettingsPanel.restoreMoreSelection(noClip, 1, new int[0]));
    }

    @Test
    public void setClipAvailablePreservesFocusByRowId() throws Exception {
        // D4 接线：setClipAvailable 重建前记录 rowId、重建后按 id 定位，
        // 不得仅钳制 moreSelectedRow
        String src = readRepoFile(
                "app/src/main/java/com/wintersold1er/bilitv/PlayerSettingsPanel.java");
        int start = src.indexOf("public void setClipAvailable(");
        assertTrue(start >= 0);
        String body = src.substring(start, src.indexOf("\n    /**", start + 1));
        assertTrue("must capture old row ids/index before flipping clipAvailable",
                body.contains("int[] oldIds = currentMoreRowIds();")
                        && body.contains("int oldIndex = moreSelectedRow;"));
        assertTrue("must restore by row id, not clamp only",
                body.contains("restoreMoreSelection(oldIds, oldIndex, currentMoreRowIds())"));
    }

    @Test
    public void feedbackShownBut907And910NotShown() {
        // 903 问题反馈已落地（HelpFeedbackActivity）；clip 不可用时 907
        // 不展示假入口，910 音量均衡无能力始终不展示
        List<Integer> ids = new java.util.ArrayList<>();
        for (int id : PlayerSettingsPanel.moreRowIds(false)) {
            ids.add(id);
        }
        assertTrue(ids.contains(901));
        assertTrue(ids.contains(903));
        assertFalse(ids.contains(907));
        assertFalse(ids.contains(910));
        // 官方 v159 相对序：906 < 901 < 902 < 903 < 908 < 911
        assertTrue(ids.indexOf(906) < ids.indexOf(901));
        assertTrue(ids.indexOf(901) < ids.indexOf(902));
        assertTrue(ids.indexOf(902) < ids.indexOf(903));
        assertTrue(ids.indexOf(903) < ids.indexOf(908));
        assertTrue(ids.indexOf(908) < ids.indexOf(911));
        List<Integer> withClip = new java.util.ArrayList<>();
        for (int id : PlayerSettingsPanel.moreRowIds(true)) {
            withClip.add(id);
        }
        assertTrue(withClip.contains(907));
        assertFalse(withClip.contains(910));
        assertTrue(withClip.indexOf(903) < withClip.indexOf(907));
        assertTrue(withClip.indexOf(907) < withClip.indexOf(908));
    }

    @Test
    public void moreRowValueResMapsSwitchesAndNonSwitchRowsEmpty() {
        int on = R.string.player_menu_dm_state_on;
        int off = R.string.player_menu_dm_state_off;
        // 行序 [906, 901, 902, 903, 908, 911]：902/903 无值 0（index 2/3）；
        // 901 复用 player_menu_dm_state_on/off，缺省（3 参）默认开
        assertArrayEquals(new int[]{on, on, 0, 0, off, on},
                PlayerSettingsPanel.moreRowValueRes(true, true, false));
        assertArrayEquals(new int[]{off, on, 0, 0, on, off},
                PlayerSettingsPanel.moreRowValueRes(false, false, true));
        assertArrayEquals(new int[]{off, on, 0, 0, off, off},
                PlayerSettingsPanel.moreRowValueRes(false, false, false));
        assertArrayEquals(new int[]{on, on, 0, 0, on, on},
                PlayerSettingsPanel.moreRowValueRes(true, true, true));
        // 六参显式：(progress, online, mirror, skip, danmaku, clipAvailable)
        // 901 关 → 第二位 off；其余槽按各自入参
        assertArrayEquals(new int[]{on, off, 0, 0, off, on},
                PlayerSettingsPanel.moreRowValueRes(true, true, false, true, false, false));
        assertArrayEquals(new int[]{off, on, 0, 0, on, off},
                PlayerSettingsPanel.moreRowValueRes(false, false, true, false, true, false));
        // 五参兼容版弹幕默认开
        assertArrayEquals(new int[]{on, on, 0, 0, off, on},
                PlayerSettingsPanel.moreRowValueRes(true, true, false, true, false));
        // clip 可用时 907（index 4）按 skipOn 显示开启/关闭
        assertArrayEquals(new int[]{on, on, 0, 0, off, off, on},
                PlayerSettingsPanel.moreRowValueRes(true, true, false, false, true, true));
        assertArrayEquals(new int[]{off, off, 0, 0, on, on, off},
                PlayerSettingsPanel.moreRowValueRes(false, false, true, true, false, true));
    }

    @Test
    public void moreSelectionWrapsWithinSixRows() {
        // clip 不可用 6 行（906/901/902/903/908/911）；clip 可用 7 行同环形
        assertEquals(1, PlayerSettingsPanel.nextMoreSelection(0, KeyEvent.KEYCODE_DPAD_DOWN, 6));
        assertEquals(0, PlayerSettingsPanel.nextMoreSelection(5, KeyEvent.KEYCODE_DPAD_DOWN, 6));
        assertEquals(5, PlayerSettingsPanel.nextMoreSelection(0, KeyEvent.KEYCODE_DPAD_UP, 6));
        assertEquals(0, PlayerSettingsPanel.nextMoreSelection(1, KeyEvent.KEYCODE_DPAD_UP, 6));
        assertEquals(2, PlayerSettingsPanel.nextMoreSelection(2, KeyEvent.KEYCODE_DPAD_LEFT, 6));
        assertEquals(2, PlayerSettingsPanel.nextMoreSelection(2, KeyEvent.KEYCODE_DPAD_CENTER, 6));
        assertEquals(0, PlayerSettingsPanel.nextMoreSelection(6, KeyEvent.KEYCODE_DPAD_DOWN, 7));
        assertEquals(6, PlayerSettingsPanel.nextMoreSelection(0, KeyEvent.KEYCODE_DPAD_UP, 7));
    }

    @Test
    public void videoInfoRowsKeepFieldOrderAndSkipEmpty() {
        String[] labels = {"标题", "UP 主", "集数", "评分", "在线人数", "时长", "视频 ID", "分 P ID", "BV 号"};
        List<String[]> rows = PlayerActivity.buildVideoInfoRows(labels,
                "测试视频", "UP甲", "全12集", "9.5分", "300+人正在看", "46:32",
                123456L, 789L, "BV1xx");
        assertEquals(9, rows.size());
        assertArrayEquals(new String[]{"标题", "测试视频"}, rows.get(0));
        assertArrayEquals(new String[]{"UP 主", "UP甲"}, rows.get(1));
        assertArrayEquals(new String[]{"在线人数", "300+人正在看"}, rows.get(4));
        assertArrayEquals(new String[]{"时长", "46:32"}, rows.get(5));
        assertArrayEquals(new String[]{"视频 ID", "123456"}, rows.get(6));
        assertArrayEquals(new String[]{"分 P ID", "789"}, rows.get(7));
        assertArrayEquals(new String[]{"BV 号", "BV1xx"}, rows.get(8));
    }

    @Test
    public void videoInfoRowsSkipEmptyAndNonPositiveIds() {
        String[] labels = {"标题", "UP 主", "集数", "评分", "在线人数", "时长", "视频 ID", "分 P ID", "BV 号"};
        // 仅标题与 cid 有值：空文本与 aid<=0/bvid 空均跳过，序保持
        List<String[]> rows = PlayerActivity.buildVideoInfoRows(labels,
                "仅标题", "", "", "", "", "", -1L, 42L, "");
        assertEquals(2, rows.size());
        assertArrayEquals(new String[]{"标题", "仅标题"}, rows.get(0));
        assertArrayEquals(new String[]{"分 P ID", "42"}, rows.get(1));
        // 全空 → 空列表（不造假行）
        assertTrue(PlayerActivity.buildVideoInfoRows(labels, "", "", "", "", "", "", 0L, 0L, "").isEmpty());
    }

    @Test
    public void videoInfoOpenSuppressesSettingsPanelKeyOwnership() {
        // 902 浮层打开时设置面板仍 open，但按键归浮层（BACK 关浮层、其余吞掉）
        assertFalse(PlayerActivity.settingsPanelOwnsKeyInput(true, false, false, false,
                false, false, false, false, false, true));
        assertTrue(PlayerActivity.settingsPanelOwnsKeyInput(true, false, false, false,
                false, false, false, false, false, false));
        // 旧 9 参签名兼容：videoInfoOpen 缺省 false
        assertTrue(PlayerActivity.settingsPanelOwnsKeyInput(true, false, false, false,
                false, false, false, false, false));
        assertFalse(PlayerActivity.settingsPanelOwnsKeyInput(true, true, false, false,
                false, false, false, false, false));
    }

    @Test
    public void mainPanelStillFiveRowsWithMoreLast() {
        // TRI-34 改造不破坏主面板 5 行结构：更多仍为末行
        assertEquals(5, PlayerSettingsPanel.mainRowCount());
        assertEquals(R.string.player_settings_more,
                PlayerSettingsPanel.mainRowLabelRes()[4]);
    }

    // ------------------------------------------------ reviewer-r7a 整改回归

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

    @Test
    public void menuCloseOnlyMenuNeedsSwallowUp() {
        // 仅 MENU 关浮层需要吞 ACTION_UP；BACK/ESCAPE 无 MENU-UP 路由
        assertTrue(PlayerActivity.menuCloseNeedsSwallowUp(KeyEvent.KEYCODE_MENU));
        assertFalse(PlayerActivity.menuCloseNeedsSwallowUp(KeyEvent.KEYCODE_BACK));
        assertFalse(PlayerActivity.menuCloseNeedsSwallowUp(KeyEvent.KEYCODE_ESCAPE));
        assertFalse(PlayerActivity.menuCloseNeedsSwallowUp(KeyEvent.KEYCODE_DPAD_CENTER));
    }

    @Test
    public void menuClosingVideoInfoSwallowsUpBeforeHandleMenuKey() throws Exception {
        String java = playerActivitySource();
        int blockStart = java.indexOf("if (videoInfoOpen)");
        assertTrue("videoInfoOpen key branch missing", blockStart >= 0);
        String block = java.substring(blockStart,
                java.indexOf("// 设置面板打开", blockStart));
        assertTrue("MENU close must set swallow flag via pure predicate",
                block.contains("menuCloseNeedsSwallowUp(keyCode)")
                        && block.contains("menuKeySwallowUp = true"));
        int upStart = java.indexOf("public boolean onKeyUp");
        String up = java.substring(upStart, upStart + 700);
        assertTrue("onKeyUp must consume swallow before handleMenuKey",
                up.indexOf("if (menuKeySwallowUp)") >= 0
                        && up.indexOf("if (menuKeySwallowUp)")
                                < up.indexOf("handleMenuKey(event)"));
    }

    @Test
    public void progressDisplayLiveKeepsTimeGroupVisibleRegardlessOfPref() {
        // 直播恒 {进度行 GONE, 计时组 VISIBLE}，906 开关不影响「● 直播」计时组
        assertArrayEquals(new int[]{0, 1},
                PlayerActivity.progressDisplayVisibility(true, true));
        assertArrayEquals(new int[]{0, 1},
                PlayerActivity.progressDisplayVisibility(true, false));
        // VOD/PGC：两行同开关
        assertArrayEquals(new int[]{1, 1},
                PlayerActivity.progressDisplayVisibility(false, true));
        assertArrayEquals(new int[]{0, 0},
                PlayerActivity.progressDisplayVisibility(false, false));
    }

    @Test
    public void liveInfoBlockUiForcesPlayerTimeGroupVisibleInLive() throws Exception {
        String java = playerActivitySource();
        int liveStart = java.indexOf("// 直播：VOD 控件泄漏收口");
        assertTrue("live branch missing", liveStart >= 0);
        String live = java.substring(liveStart,
                java.indexOf("syncLiveInfoBlockVisibility();", liveStart));
        assertTrue(live.contains("setMenuButtonVisible(playerProgressRow, false)"));
        assertTrue("live branch must force time group VISIBLE (906-off VOD->live leak)",
                live.contains("setMenuButtonVisible(playerTimeGroup, true)"));
        int progressStart = java.indexOf("private void applyProgressDisplay()");
        String progress = java.substring(progressStart,
                java.indexOf("static int[] progressDisplayVisibility", progressStart));
        assertTrue("applyProgressDisplay must delegate to pure visibility function",
                progress.contains("progressDisplayVisibility(isLive, Prefs.getProgressDisplay())"));
    }

    @Test
    public void onlineRowVisibleRequiresShowAndNonEmptyText() {
        assertTrue(PlayerActivity.onlineRowVisible(true, "300+人正在看"));
        assertFalse(PlayerActivity.onlineRowVisible(false, "300+人正在看"));
        assertFalse(PlayerActivity.onlineRowVisible(true, ""));
        assertFalse(PlayerActivity.onlineRowVisible(true, null));
    }

    @Test
    public void contentSwitchClearsOnlineTextBeforeHiding() throws Exception {
        String java = playerActivitySource();
        // 锚定在切内容入口 onNewIntent 内：裸 indexOf 会先命中字段声明
        // `private long vodOnlineFetchedCid = -1;`，误判复位缺失
        int newIntentStart = java.indexOf("protected void onNewIntent(Intent intent)");
        assertTrue("onNewIntent (content switch entry) missing", newIntentStart >= 0);
        int resetStart = java.indexOf("vodOnlineFetchedCid = -1;", newIntentStart);
        assertTrue("online reset missing in onNewIntent", resetStart >= 0);
        String reset = java.substring(resetStart, resetStart + 320);
        assertTrue("reset must clear tvPlayerOnline text (stale-text revival)",
                reset.indexOf("tvPlayerOnline.setText(\"\")") >= 0
                        && reset.indexOf("tvPlayerOnline.setText(\"\")")
                                < reset.indexOf("tvPlayerOnline.setVisibility(View.GONE)"));
        int applyStart = java.indexOf("private void applyOnlineDisplay()");
        String apply = java.substring(applyStart,
                java.indexOf("static boolean onlineRowVisible", applyStart));
        assertTrue(apply.contains("onlineRowVisible(show, tvPlayerOnline.getText())")
                && apply.contains("onlineRowVisible(show, tvLiveHot.getText())"));
    }

    @Test
    public void episodeSwitchClearsOnlineTextBeforeRestartPlayback() throws Exception {
        String java = playerActivitySource();
        // 锚定在 switchToEpisode 方法内：裸 indexOf 会先命中字段声明
        // `private long vodOnlineFetchedCid = -1;` 或 onNewIntent 的复位点，
        // 误判切集分支已复位。先切出 switchToEpisode 方法体（至下一方法
        // switchToPgcEpisode 为界），再在其内部按 cidChanged → 复位 → 重播的
        // 顺序定位。
        int switchStart = java.indexOf("private void switchToEpisode(int index)");
        assertTrue("switchToEpisode missing", switchStart >= 0);
        int nextMethodStart = java.indexOf("private void switchToPgcEpisode(int index)", switchStart);
        assertTrue("switchToPgcEpisode boundary missing after switchToEpisode",
                nextMethodStart > switchStart);
        String method = java.substring(switchStart, nextMethodStart);
        int cidChangedStart = method.indexOf("boolean cidChanged = page.cid != currentCid;");
        assertTrue("cidChanged gate missing in switchToEpisode", cidChangedStart >= 0);
        int resetStart = method.indexOf("vodOnlineFetchedCid = -1;", cidChangedStart);
        assertTrue("vodOnlineFetchedCid reset missing in switchToEpisode cidChanged branch",
                resetStart > cidChangedStart);
        int guardStart = method.indexOf("if (tvPlayerOnline != null)", resetStart);
        assertTrue("tvPlayerOnline null guard missing in switchToEpisode cidChanged branch",
                guardStart > resetStart);
        int clearStart = method.indexOf("tvPlayerOnline.setText(\"\")", guardStart);
        assertTrue("tvPlayerOnline text clear missing in switchToEpisode cidChanged branch",
                clearStart > guardStart);
        int goneStart = method.indexOf("tvPlayerOnline.setVisibility(View.GONE)", clearStart);
        assertTrue("tvPlayerOnline must be hidden after clearing text (stale-text revival)",
                goneStart > clearStart);
        int restartStart = method.indexOf("restartPlayback();", goneStart);
        assertTrue("clear/GONE must precede restartPlayback() in switchToEpisode",
                restartStart > goneStart);
    }

    @Test
    public void videoInfoOpenGuardedByLiveAndOverlayReady() {
        assertFalse(PlayerActivity.canOpenVideoInfo(true, true));
        assertFalse(PlayerActivity.canOpenVideoInfo(true, false));
        assertFalse(PlayerActivity.canOpenVideoInfo(false, false));
        assertTrue(PlayerActivity.canOpenVideoInfo(false, true));
        // 祖先 GONE（topBar 直播恒 GONE）时不读陈旧文本
        assertEquals("300+人正在看",
                PlayerActivity.textIfShown(true, "300+人正在看"));
        assertEquals("", PlayerActivity.textIfShown(false, "300+人正在看"));
        assertEquals("", PlayerActivity.textIfShown(true, ""));
        assertEquals("", PlayerActivity.textIfShown(true, null));
    }

    @Test
    public void textIfVisibleUsesShownAncestorCheck() throws Exception {
        String java = playerActivitySource();
        int helperStart = java.indexOf("private static String textIfVisible");
        String helper = java.substring(helperStart, helperStart + 400);
        assertTrue("textIfVisible must use isShown() (ancestor chain), not self visibility",
                helper.contains("tv.isShown()")
                        && helper.contains("textIfShown("));
        int openStart = java.indexOf("private void openVideoInfo()");
        String open = java.substring(openStart, openStart + 400);
        assertTrue("openVideoInfo must guard via canOpenVideoInfo(isLive, ...)",
                open.contains("canOpenVideoInfo(isLive,"));
    }

    @Test
    public void moreToggleStateFlipsOnlyTargetSlotAndIsInvolutive() {
        // 五元组 {progress, mirror, online, skip, danmaku}：906 只翻进度槽；
        // 901 只翻弹幕槽；908 只翻镜像槽；911 只翻在线槽；907 只翻 skip 槽；其余原样
        assertArrayEquals(new boolean[]{false, true, false, true, true},
                PlayerSettingsPanel.toggleMoreState(906, true, true, false, true, true));
        assertArrayEquals(new boolean[]{true, true, false, true, false},
                PlayerSettingsPanel.toggleMoreState(901, true, true, false, true, true));
        assertArrayEquals(new boolean[]{true, true, false, true, true},
                PlayerSettingsPanel.toggleMoreState(901, true, true, false, true, false));
        assertArrayEquals(new boolean[]{true, false, false, true, true},
                PlayerSettingsPanel.toggleMoreState(908, true, true, false, true, true));
        assertArrayEquals(new boolean[]{true, true, true, true, true},
                PlayerSettingsPanel.toggleMoreState(911, true, true, false, true, true));
        assertArrayEquals(new boolean[]{true, true, false, false, true},
                PlayerSettingsPanel.toggleMoreState(907, true, true, false, true, true));
        // 902 视频信息 / 903 问题反馈无开关：原样（LEFT/RIGHT 亦不写盘）
        assertArrayEquals(new boolean[]{true, true, false, true, true},
                PlayerSettingsPanel.toggleMoreState(902, true, true, false, true, true));
        assertArrayEquals(new boolean[]{true, true, false, true, false},
                PlayerSettingsPanel.toggleMoreState(903, true, true, false, true, false));
        // 未知行原样
        assertArrayEquals(new boolean[]{true, true, false, true, false},
                PlayerSettingsPanel.toggleMoreState(999, true, true, false, true, false));
        // 四参兼容版弹幕默认开（不翻动时原样 true）
        assertArrayEquals(new boolean[]{true, true, false, true, true},
                PlayerSettingsPanel.toggleMoreState(902, true, true, false, true));
        // 二次切换复原（持久化往返一致）
        boolean[] once = PlayerSettingsPanel.toggleMoreState(907, true, false, true, true, false);
        assertArrayEquals(new boolean[]{true, false, true, true, false},
                PlayerSettingsPanel.toggleMoreState(907, once[0], once[1], once[2], once[3], once[4]));
        boolean[] dmOnce = PlayerSettingsPanel.toggleMoreState(901, true, false, true, true, true);
        assertArrayEquals(new boolean[]{true, false, true, true, false},
                dmOnce);
        assertArrayEquals(new boolean[]{true, false, true, true, true},
                PlayerSettingsPanel.toggleMoreState(901, dmOnce[0], dmOnce[1], dmOnce[2], dmOnce[3], dmOnce[4]));
    }

    @Test
    public void moreTogglePersistsEachSlotToItsOwnPrefKey() throws Exception {
        String java = readRepoFile(
                "app/src/main/java/com/wintersold1er/bilitv/PlayerSettingsPanel.java");
        int start = java.indexOf("private void toggleMoreRow");
        String body = java.substring(start,
                java.indexOf("static boolean[] toggleMoreState", start));
        assertTrue("906 toggle must persist progress_display",
                body.contains("Prefs.setProgressDisplay(progressShow)"));
        assertTrue("908 toggle must persist mirror_playback",
                body.contains("Prefs.setMirrorPlayback(mirrorOn)"));
        assertTrue("911 toggle must persist people_num_display",
                body.contains("Prefs.setOnlineDisplay(onlineShow)"));
        assertTrue("907 toggle must persist skip_titles_endings",
                body.contains("Prefs.setSkipTitlesAndEndings(skipOn)"));
        assertTrue("901 toggle must callback with flipped danmaku state",
                body.contains("listener.onMoreDanmakuChanged(danmakuOn)"));
        assertFalse("901 must not write danmaku Prefs from the panel (Activity owns 5205 memory)",
                body.contains("Prefs.setDanmaku"));
        assertTrue("toggle must delegate to pure five-slot toggleMoreState",
                body.contains("toggleMoreState(rowIds[moreSelectedRow]")
                        && body.contains("skipOn, danmakuOn)"));
        // 打开时从同一四槽位读回；901 弹幕态不读 Prefs（Activity 同步）
        assertTrue(java.contains("progressShow = Prefs.getProgressDisplay()")
                && java.contains("onlineShow = Prefs.getOnlineDisplay()")
                && java.contains("mirrorOn = Prefs.getMirrorPlayback()")
                && java.contains("skipOn = Prefs.getSkipTitlesAndEndings()"));
    }

    @Test
    public void mirrorScaleXFlipsRenderLayerForSurfaceAndTextureViews() {
        assertEquals(-1f, PlayerActivity.mirrorScaleX(true), 0f);
        assertEquals(1f, PlayerActivity.mirrorScaleX(false), 0f);
    }

    @Test
    public void mirrorAppliedAfterSurfaceViewDecision() throws Exception {
        String java = playerActivitySource();
        int surface = java.indexOf("applySurfaceViewFor4K();");
        int mirror = java.indexOf("applyMirrorPlayback();");
        assertTrue("SurfaceView decision must precede mirror flip so the new playerView flips too",
                surface >= 0 && mirror > surface);
        int applyStart = java.indexOf("private void applyMirrorPlayback()");
        String apply = java.substring(applyStart, applyStart + 500);
        assertTrue(apply.contains("playerView.setScaleX(mirrorScaleX(Prefs.getMirrorPlayback()))"));
    }

    @Test
    public void deadMoreHintStringsRemoved() throws Exception {
        String xml = readRepoFile("app/src/main/res/values/strings_player.xml");
        assertFalse("unused player_more_hint_* must be deleted",
                xml.contains("player_more_hint"));
        // 落地五项 label 仍在
        assertTrue(xml.contains("player_more_progress_display"));
        assertTrue(xml.contains("player_more_video_info"));
        assertTrue(xml.contains("player_more_feedback"));
        assertTrue(xml.contains("player_more_mirror"));
        assertTrue(xml.contains("player_more_online_display"));
        assertTrue(xml.contains("player_more_danmaku_switch"));
        assertTrue(xml.contains("弹幕开关"));
    }

    @Test
    public void confirmMoreRowDispatches903ToFeedbackBeforeToggle() throws Exception {
        String java = readRepoFile(
                "app/src/main/java/com/wintersold1er/bilitv/PlayerSettingsPanel.java");
        int start = java.indexOf("private void confirmMoreRow()");
        assertTrue("confirmMoreRow missing", start >= 0);
        String body = java.substring(start, java.indexOf("private void toggleMoreRow", start));
        assertTrue(body.contains("MORE_FEEDBACK"));
        assertTrue(body.contains("listener.onOpenFeedback();"));
        assertTrue(body.indexOf("MORE_FEEDBACK") < body.indexOf("toggleMoreRow(1)"));
        assertTrue(body.indexOf("MORE_VIDEO_INFO") < body.indexOf("MORE_FEEDBACK"));
        // Listener 默认回调存在（未覆盖的调用方不崩）
        assertTrue(java.contains("default void onOpenFeedback()"));
        // 903 分支必须 return 收口（reviewer-39 #4：不得落入 toggleMoreRow(1)），
        // 且回调/return 都在 toggleMoreRow 之前。
        int feedbackIf = body.indexOf("if (id == MORE_FEEDBACK)");
        String feedbackSegment = body.substring(feedbackIf,
                body.indexOf("toggleMoreRow(1)", feedbackIf));
        assertTrue("903 branch must call feedback listener",
                feedbackSegment.contains("listener.onOpenFeedback();"));
        assertTrue("903 branch must return before toggleMoreRow(1)",
                feedbackSegment.contains("return;"));
        assertFalse("903 branch must not toggle any switch state",
                feedbackSegment.contains("toggleMoreRow"));
        // PlayerActivity 回调收面板后走暂停+跳转的同一入口
        String activity = playerActivitySource();
        int listener = activity.indexOf("public void onOpenFeedback()");
        String listenerBody = activity.substring(listener, listener + 900);
        assertTrue(listenerBody.contains("settingsPanel.close();"));
        assertTrue(listenerBody.contains("openHelpFeedback();"));
        assertTrue("settings 903 must mark settings source for return focus",
                listenerBody.indexOf("feedbackLaunchFromSettings = true;")
                        < listenerBody.indexOf("openHelpFeedback();"));
        // 返回恢复：设置面板重开并回焦「更多」行（selectedRow=4）
        int restore = java.indexOf("public void restoreAtMoreRow()");
        assertTrue("restoreAtMoreRow missing", restore >= 0);
        String restoreBody = java.substring(restore,
                java.indexOf("public void focusDanmakuSettingsRow", restore));
        assertTrue("restore must reopen then select more row then rebuild",
                restoreBody.indexOf("open();") >= 0
                        && restoreBody.indexOf("open();")
                                < restoreBody.indexOf("selectedRow = 4;")
                        && restoreBody.indexOf("selectedRow = 4;")
                                < restoreBody.indexOf("rebuildRows();"));
    }

    // ---------------------------------------------------------- 901 弹幕开关

    @Test
    public void moreDanmakuRowIsSecondSlotWithSwitchLabel() {
        // 官方序第二位：906 之后、902 之前；label 为新增 player_more_danmaku_switch
        assertEquals(901, PlayerSettingsPanel.moreRowIds(false)[1]);
        assertEquals(901, PlayerSettingsPanel.moreRowIds(true)[1]);
        assertEquals(R.string.player_more_danmaku_switch,
                PlayerSettingsPanel.moreRowLabelRes(false)[1]);
        assertEquals(R.string.player_more_danmaku_switch,
                PlayerSettingsPanel.moreRowLabelRes(true)[1]);
        assertTrue("901 row value must reuse dm_state on/off",
                PlayerSettingsPanel.moreRowValueRes(true, true, false, true, false, false)[1]
                        == R.string.player_menu_dm_state_off);
        assertTrue("901 row value must reuse dm_state on/off",
                PlayerSettingsPanel.moreRowValueRes(true, true, false, true, true, false)[1]
                        == R.string.player_menu_dm_state_on);
    }

    @Test
    public void loadValuesSyncsDanmakuFromActivityNotPrefsDefault() throws Exception {
        String java = readRepoFile(
                "app/src/main/java/com/wintersold1er/bilitv/PlayerSettingsPanel.java");
        int start = java.indexOf("private void loadValues()");
        String body = java.substring(start, java.indexOf("    // ---------------------------------------------------------------- 按键路由", start));
        // loadValues 不以 Prefs 缺省覆盖弹幕态（开/关均以 Activity 同步为准）
        assertFalse("loadValues must not assign danmakuOn", body.contains("danmakuOn ="));
        assertFalse("loadValues must not read danmaku Prefs",
                body.contains("getDanmaku") || body.contains("danmaku_switch"));
        // 初始默认开（未知/未同步边界）
        assertTrue(java.contains("private boolean danmakuOn = true;"));
        assertTrue(java.contains("public void setDanmakuVisible(boolean visible)"));
        assertTrue(java.contains("public boolean isDanmakuOn()"));
        // Activity 在 open() 前同步运行时态（打开设置面板入口）
        String activity = playerActivitySource();
        int sync = activity.indexOf("settingsPanel.setDanmakuVisible(danmakuEnabled);");
        assertTrue("Activity must sync danmaku state before open", sync >= 0);
        int open = activity.indexOf("settingsPanel.open();", sync);
        assertTrue("sync must precede settingsPanel.open()", open > sync);
        // 反馈返回重开亦同步
        int restoreSync = activity.indexOf("settingsPanel.setDanmakuVisible(danmakuEnabled);",
                activity.indexOf("private void restoreFeedbackReturnFocus()"));
        assertTrue(restoreSync >= 0);
        assertTrue(restoreSync < activity.indexOf("settingsPanel.restoreAtMoreRow();", restoreSync));
    }

    @Test
    public void activityWiringOnMoreDanmakuChangedTogglesViaSetDanmakuEnabled() throws Exception {
        String java = readRepoFile(
                "app/src/main/java/com/wintersold1er/bilitv/PlayerSettingsPanel.java");
        // Listener 默认回调存在
        assertTrue(java.contains("default void onMoreDanmakuChanged(boolean on)"));
        String activity = playerActivitySource();
        int start = activity.indexOf("public void onMoreDanmakuChanged(boolean on)");
        assertTrue("Activity must override onMoreDanmakuChanged", start >= 0);
        String body = activity.substring(start, start + 400);
        assertTrue("901 callback must apply flipped state via setDanmakuEnabled",
                body.contains("setDanmakuEnabled(on);"));
        // 不得走 toggleDanmaku() 双翻转路径（面板已翻转，on 即目标态）
        assertFalse(body.contains("toggleDanmaku()"));
    }

    @Test
    public void overlayToggleThenEnterMoreSyncsDanmakuStateBeforeRebuild() throws Exception {
        // D1 回归：overlay 总开关翻转 Activity.danmakuEnabled 后，面板
        // danmakuOn 陈旧；进「更多」须先同步再 rebuildRows，否则
        // refreshRows 渲染陈旧值、首次切换把陈旧 true 翻为 false
        // 调 setDanmakuEnabled(false) 无效（行看似无响应）。
        String panel = readRepoFile(
                "app/src/main/java/com/wintersold1er/bilitv/PlayerSettingsPanel.java");
        int confirm = panel.indexOf("private void onConfirm()");
        assertTrue("onConfirm missing", confirm >= 0);
        String onConfirm = panel.substring(confirm,
                panel.indexOf("\n    /**", confirm));
        int syncCall = onConfirm.indexOf("listener.onBeforeOpenMore()");
        assertTrue("onConfirm must sync danmaku state before entering more",
                syncCall >= 0);
        assertTrue("sync must precede moreOpen = true",
                syncCall < onConfirm.indexOf("moreOpen = true"));
        assertTrue("sync must precede rebuildRows()",
                syncCall < onConfirm.indexOf("rebuildRows()"));
        assertTrue("Listener must declare onBeforeOpenMore sync hook",
                panel.contains("default void onBeforeOpenMore()"));

        String activity = playerActivitySource();
        int override = activity.indexOf("public void onBeforeOpenMore()");
        assertTrue("Activity must override onBeforeOpenMore", override >= 0);
        String hook = activity.substring(override, override + 500);
        assertTrue("onBeforeOpenMore must sync runtime danmakuEnabled",
                hook.contains("settingsPanel.setDanmakuVisible(danmakuEnabled);"));

        // 双保险：closeDanmakuSettingsOverlay 关闭时同步，且在回焦之前。
        int close = activity.indexOf("private void closeDanmakuSettingsOverlay()");
        assertTrue("closeDanmakuSettingsOverlay missing", close >= 0);
        String closeBody = activity.substring(close,
                activity.indexOf("\n    /**", close));
        int closeSync = closeBody.indexOf("settingsPanel.setDanmakuVisible(danmakuEnabled);");
        assertTrue("closeDanmakuSettingsOverlay must sync danmaku state",
                closeSync >= 0);
        assertTrue("close sync must precede focusDanmakuSettingsRow()",
                closeSync < closeBody.indexOf("settingsPanel.focusDanmakuSettingsRow()"));

        // 前提：overlay 总开关确以 setDanmakuEnabled(!danmakuEnabled) 翻转。
        int switchBlock = activity.indexOf("if (settingId == DM_SET_SWITCH)");
        assertTrue("DM_SET_SWITCH branch missing", switchBlock >= 0);
        assertTrue("DM_SET_SWITCH must flip via setDanmakuEnabled",
                activity.substring(switchBlock, switchBlock + 200)
                        .contains("setDanmakuEnabled(!danmakuEnabled)"));

        // 纯逻辑佐证：陈旧 true 时切换得 false（与 Activity 已关态相同=无响应）；
        // 同步为 false 后切换得 true（目标态正确翻转）。
        assertFalse(PlayerSettingsPanel.toggleMoreState(PlayerSettingsPanel.MORE_DANMAKU,
                true, false, true, true, true)[4]);
        assertTrue(PlayerSettingsPanel.toggleMoreState(PlayerSettingsPanel.MORE_DANMAKU,
                true, false, true, true, false)[4]);
    }

    @Test
    public void danmakuSyncHooksAreIdempotentAndPreserve907AndFiveSlots() throws Exception {
        String panel = readRepoFile(
                "app/src/main/java/com/wintersold1er/bilitv/PlayerSettingsPanel.java");
        // setDanmakuVisible 仅赋值（幂等，不翻转、不回调、不写盘）。
        int sync = panel.indexOf("public void setDanmakuVisible(boolean visible)");
        String body = panel.substring(sync, panel.indexOf("\n    }", sync) + 6);
        assertTrue(body.contains("danmakuOn = visible;"));
        assertFalse(body.contains("listener"));
        assertFalse(body.contains("Prefs."));
        // 同步钩子不得触碰 907 门控：进「更多」/关闭同步不重建行集。
        String activity = playerActivitySource();
        int hook = activity.indexOf("public void onBeforeOpenMore()");
        String hookBody = activity.substring(hook,
                activity.indexOf("\n                }", hook) + 18);
        // 只查代码行（注释提及 rebuildRows 不算调用）
        String hookCode = hookBody.replaceAll("(?m)^\\s*//.*$", "");
        assertFalse(hookCode.contains("clipAvailable"));
        assertFalse(hookCode.contains("rebuildRows"));
        assertTrue(hookCode.contains("settingsPanel.setDanmakuVisible(danmakuEnabled);"));
        // 901 五槽位语义不变：仅命中行翻转、其余原样（含 907 槽）。
        assertArrayEquals(new boolean[]{true, false, true, true, false},
                PlayerSettingsPanel.toggleMoreState(PlayerSettingsPanel.MORE_DANMAKU,
                        true, false, true, true, true));
        assertArrayEquals(new boolean[]{true, false, true, false, false},
                PlayerSettingsPanel.toggleMoreState(PlayerSettingsPanel.MORE_SKIP,
                        true, false, true, true, false));
    }

    @Test
    public void clipAvailableInsertionDoesNotDisturbDanmakuSecondSlot() {
        // 907 动态插拔只在 903/908 之间；901 恒为第二位、906 恒首位
        assertArrayEquals(new int[]{906, 901, 902, 903, 908, 911},
                PlayerSettingsPanel.moreRowIds(false));
        assertArrayEquals(new int[]{906, 901, 902, 903, 907, 908, 911},
                PlayerSettingsPanel.moreRowIds(true));
        // 选中 901 时 907 插拔焦点 id 保留（索引不变）
        assertEquals(1, PlayerSettingsPanel.restoreMoreSelection(
                PlayerSettingsPanel.moreRowIds(false), 1,
                PlayerSettingsPanel.moreRowIds(true)));
        assertEquals(1, PlayerSettingsPanel.restoreMoreSelection(
                PlayerSettingsPanel.moreRowIds(true), 1,
                PlayerSettingsPanel.moreRowIds(false)));
    }
}
