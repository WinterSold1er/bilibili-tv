package com.wintersold1er.bilitv;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 播放实验室 PlayerLabLogic + 接线单测（JVM 真实断言）：
 * 值&lt;-&gt;下标映射（含边界）、reset 值、脏判定、行模型 gating、
 * 以及 MinePageLogic code 6 / MineActivity case 6 / Manifest /
 * PlayerLabActivity BACK 对话框与「点击只写 prefs」源码接线。
 */
public class PlayerLabTest {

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
        int i = src.indexOf(start);
        if (i < 0) {
            return "";
        }
        int j = src.indexOf(end, i + start.length());
        return j < 0 ? src.substring(i) : src.substring(i, j);
    }

    // ------------------------------------------------------------ 映射

    @Test
    public void indexForStoredMapsOnOffAndElseToAuto() {
        assertEquals(PlayerLabLogic.INDEX_ON, PlayerLabLogic.indexForStored(1));
        assertEquals(PlayerLabLogic.INDEX_OFF, PlayerLabLogic.indexForStored(0));
        assertEquals(PlayerLabLogic.INDEX_AUTO, PlayerLabLogic.indexForStored(-1));
        // 其余/未知存储值一律落自动（官方「其余→index0」）。
        assertEquals(PlayerLabLogic.INDEX_AUTO, PlayerLabLogic.indexForStored(2));
        assertEquals(PlayerLabLogic.INDEX_AUTO, PlayerLabLogic.indexForStored(-2));
        assertEquals(PlayerLabLogic.INDEX_AUTO, PlayerLabLogic.indexForStored(99));
        assertEquals(PlayerLabLogic.INDEX_AUTO, PlayerLabLogic.indexForStored(Integer.MIN_VALUE));
    }

    @Test
    public void storedForIndexMapsAutoOnOff() {
        assertEquals(-1, PlayerLabLogic.storedForIndex(0));
        assertEquals(1, PlayerLabLogic.storedForIndex(1));
        assertEquals(0, PlayerLabLogic.storedForIndex(2));
        // 越界 → 自动（不产生非法存储值）。
        assertEquals(-1, PlayerLabLogic.storedForIndex(-1));
        assertEquals(-1, PlayerLabLogic.storedForIndex(3));
        assertEquals(-1, PlayerLabLogic.storedForIndex(Integer.MAX_VALUE));
    }

    @Test
    public void mappingRoundTripsForAllOptions() {
        for (int index = 0; index < PlayerLabLogic.OPTION_COUNT; index++) {
            assertEquals("round-trip index " + index, index,
                    PlayerLabLogic.indexForStored(PlayerLabLogic.storedForIndex(index)));
        }
        for (int stored : new int[]{-1, 1, 0}) {
            assertEquals("round-trip stored " + stored, stored,
                    PlayerLabLogic.storedForIndex(PlayerLabLogic.indexForStored(stored)));
        }
    }

    @Test
    public void constantsAndOptionLabels() {
        assertEquals("lab_speed", PlayerLabLogic.KEY_LAB_SPEED);
        assertEquals("lab_4k", PlayerLabLogic.KEY_LAB_4K);
        assertEquals("lab_interaction", PlayerLabLogic.KEY_LAB_INTERACTION);
        assertEquals(-1, PlayerLabLogic.VALUE_AUTO);
        assertEquals(1, PlayerLabLogic.VALUE_ON);
        assertEquals(0, PlayerLabLogic.VALUE_OFF);
        assertEquals(3, PlayerLabLogic.OPTION_COUNT);
        assertTrue(PlayerLabLogic.isValidIndex(0));
        assertTrue(PlayerLabLogic.isValidIndex(2));
        assertFalse(PlayerLabLogic.isValidIndex(-1));
        assertFalse(PlayerLabLogic.isValidIndex(3));
    }

    @Test
    public void optionLabelsHaveSingleTruthInStringResources() throws Exception {
        // 逻辑层不再保留 OPTION_LABELS 中文副本：自动/开启/关闭只在资源中定义，
        // Activity.optionLabels() 唯一经资源读取。
        String logic = readRepo("app/src/main/java/com/wintersold1er/bilitv/PlayerLabLogic.java");
        assertFalse("Logic must not duplicate option labels",
                logic.contains("OPTION_LABELS") || logic.contains("optionLabel("));
        String activity = readRepo("app/src/main/java/com/wintersold1er/bilitv/PlayerLabActivity.java");
        assertTrue(activity.contains("R.string.player_lab_option_auto"));
        assertTrue(activity.contains("R.string.setting_on"));
        assertTrue(activity.contains("R.string.setting_off"));
        assertTrue(readRepo("app/src/main/res/values/strings_player_lab.xml")
                .contains("name=\"player_lab_option_auto\">自动"));
        String setting = readRepo("app/src/main/res/values/strings_setting.xml");
        assertTrue(setting.contains("name=\"setting_on\">开启"));
        assertTrue(setting.contains("name=\"setting_off\">关闭"));
    }

    // ------------------------------------------------------------ 重置

    @Test
    public void resetValuesAreAutoAutoInteractionZero() {
        assertArrayEquals(new int[]{-1, -1, 0}, PlayerLabLogic.resetValues());
        assertEquals(-1, PlayerLabLogic.resetSpeed());
        assertEquals(-1, PlayerLabLogic.reset4k());
        assertEquals(0, PlayerLabLogic.resetInteraction());
        assertEquals(PlayerLabLogic.DEFAULT_SPEED, PlayerLabLogic.resetSpeed());
        assertEquals(PlayerLabLogic.DEFAULT_4K, PlayerLabLogic.reset4k());
        assertEquals(PlayerLabLogic.DEFAULT_INTERACTION, PlayerLabLogic.resetInteraction());
    }

    // ------------------------------------------------------------ 脏判定

    @Test
    public void isDirtyDetectsAnyFieldChange() {
        assertFalse(PlayerLabLogic.isDirty(-1, -1, 0, -1, -1, 0));
        assertTrue(PlayerLabLogic.isDirty(-1, -1, 0, 1, -1, 0));   // 倍速改
        assertTrue(PlayerLabLogic.isDirty(-1, -1, 0, -1, 0, 0));   // 4K 改
        assertTrue(PlayerLabLogic.isDirty(-1, -1, 0, -1, -1, 1));  // interaction 改
        assertTrue(PlayerLabLogic.isDirty(1, 1, 2, 0, 0, 1));      // 全部改
        assertFalse(PlayerLabLogic.isDirty(1, 0, 3, 1, 0, 3));
    }

    @Test
    public void isDirtySnapshotOverloadAndNullSafety() {
        PlayerLabLogic.Snapshot before = PlayerLabLogic.snapshot(-1, -1, 0);
        assertFalse(PlayerLabLogic.isDirty(before, PlayerLabLogic.snapshot(-1, -1, 0)));
        assertTrue(PlayerLabLogic.isDirty(before, PlayerLabLogic.snapshot(-1, -1, 1)));
        assertFalse(PlayerLabLogic.isDirty(null, PlayerLabLogic.snapshot(1, 1, 1)));
        assertFalse(PlayerLabLogic.isDirty(before, null));
        assertFalse(PlayerLabLogic.isDirty(null, null));
        assertEquals(before, PlayerLabLogic.snapshot(-1, -1, 0));
        assertFalse(before.equals(PlayerLabLogic.snapshot(0, -1, 0)));
    }

    // ------------------------------------------------------------ 行模型 / gating

    @Test
    public void visibleRowsAreOnlySpeedAnd4k() {
        assertEquals(2, PlayerLabLogic.rowCount());
        assertEquals(PlayerLabLogic.RowKind.SPEED, PlayerLabLogic.rowAt(0));
        assertEquals(PlayerLabLogic.RowKind.FOUR_K, PlayerLabLogic.rowAt(1));
        assertNull(PlayerLabLogic.rowAt(2));
        assertNull(PlayerLabLogic.rowAt(-1));
    }

    @Test
    public void gatingSkipsTopSpeedAndRemoteWhenCapabilitiesAbsent() {
        // app 无 TopSpeedOnline → 4K 显示；TopSpeed 在线时隐藏。
        assertTrue(PlayerLabLogic.shouldShow4k(false));
        assertFalse(PlayerLabLogic.shouldShow4k(true));
        // app 无 SuperSpeedOpened / danmakuDynamicOpen → 版本切换与远程项不出现。
        assertFalse(PlayerLabLogic.shouldShowTopSpeed(false));
        assertTrue(PlayerLabLogic.shouldShowTopSpeed(true));
        assertFalse(PlayerLabLogic.shouldFetchRemoteInteraction(false));
        assertTrue(PlayerLabLogic.shouldFetchRemoteInteraction(true));
    }

    @Test
    public void rowsForBuildsVisibleRowsFrom4kGating() throws Exception {
        // rowsFor 是 Activity 行集唯一入口：无 TopSpeedOnline 含 4K，在线时只剩倍速。
        assertEquals(java.util.Arrays.asList(PlayerLabLogic.RowKind.SPEED,
                        PlayerLabLogic.RowKind.FOUR_K),
                PlayerLabLogic.rowsFor(false));
        assertEquals(java.util.Collections.singletonList(PlayerLabLogic.RowKind.SPEED),
                PlayerLabLogic.rowsFor(true));
        // rowsFor(false) 与默认 VISIBLE_ROWS / rowCount / rowAt 一致。
        assertEquals(PlayerLabLogic.VISIBLE_ROWS, PlayerLabLogic.rowsFor(false));
        assertEquals(PlayerLabLogic.rowCount(), PlayerLabLogic.rowsFor(false).size());
        assertEquals(PlayerLabLogic.rowAt(1), PlayerLabLogic.rowsFor(false).get(1));
        // 返回不可变副本：改动应被拒绝，防调用方污染共享行集。
        try {
            PlayerLabLogic.rowsFor(false).add(PlayerLabLogic.RowKind.SPEED);
            org.junit.Assert.fail("rowsFor result must be unmodifiable");
        } catch (UnsupportedOperationException expected) {
            // expected
        }
        // Activity 经 rowsFor 构建 adapter 行集，不再直取静态 VISIBLE_ROWS。
        String activity = readRepo("app/src/main/java/com/wintersold1er/bilitv/PlayerLabActivity.java");
        assertTrue(activity.contains("PlayerLabLogic.rowsFor(false)"));
        assertTrue(activity.contains("new LabAdapter(visibleRows)"));
    }

    // ------------------------------------------------------------ 路由接线

    @Test
    public void code6IsImplementedAndRoutesToPlayerLabActivity() {
        assertTrue(MinePageLogic.isImplementedCode(6));
        assertEquals("com.wintersold1er.bilitv.PlayerLabActivity",
                MinePageLogic.routeClassName(6));
        // 其余未实现 code 保持 no-op。
        assertFalse(MinePageLogic.isImplementedCode(8));
        assertFalse(MinePageLogic.isImplementedCode(16));
        assertNull(MinePageLogic.routeClassName(8));
        assertNull(MinePageLogic.routeClassName(16));
    }

    @Test
    public void mineActivityCase6StartsPlayerLabActivity() throws Exception {
        String src = readRepo("app/src/main/java/com/wintersold1er/bilitv/MineActivity.java");
        String case6 = segment(src, "case 6:", "case 7:");
        assertFalse("case 6 block missing", case6.isEmpty());
        assertTrue("case 6 must start PlayerLabActivity",
                case6.contains("new Intent(this, PlayerLabActivity.class)"));
    }

    @Test
    public void manifestRegistersPlayerLabActivityFullscreenLandscape() throws Exception {
        String manifest = readRepo("app/src/main/AndroidManifest.xml");
        assertTrue(manifest.contains("android:name=\".PlayerLabActivity\""));
        String block = segment(manifest, "android:name=\".PlayerLabActivity\"", "</activity>");
        assertFalse("PlayerLabActivity block missing", block.isEmpty());
        assertTrue("must be exported=false", block.contains("android:exported=\"false\""));
        assertTrue("must be landscape", block.contains("android:screenOrientation=\"landscape\""));
        assertTrue("must use Fullscreen theme",
                block.contains("android:theme=\"@style/Theme.BiliTV.Fullscreen\""));
        assertTrue("must declare configChanges", block.contains("android:configChanges="));
    }

    // ------------------------------------------------------------ Activity 接线

    @Test
    public void playerLabActivityWritesPrefsOnlyAndHasBackDirtyDialog() throws Exception {
        String src = readRepo("app/src/main/java/com/wintersold1er/bilitv/PlayerLabActivity.java");
        // 选中即时生效仅写 prefs：三键 setter 均出现且无任何网络/提交调用。
        assertTrue(src.contains("Prefs.setLabSpeed("));
        assertTrue(src.contains("Prefs.setLab4K("));
        assertTrue(src.contains("Prefs.setLabInteraction("));
        assertFalse("chip click must not issue network requests",
                src.contains("BiliClient.") || src.contains("HttpURLConnection")
                        || src.contains("fetchPlayerLab") || src.contains("submit"));
        // 恢复默认无确认：三键 reset 值直接写。
        assertTrue(src.contains("PlayerLabLogic.resetSpeed()"));
        assertTrue(src.contains("PlayerLabLogic.reset4k()"));
        // BACK 脏检查对话框：官方文案 id + 正/负按钮行为。
        assertTrue(src.contains("KEYCODE_BACK"));
        assertTrue(src.contains("PlayerLabLogic.isDirty("));
        assertTrue(src.contains("R.string.lab_warning_title"));
        assertTrue(src.contains("R.string.lab_warning_messge"));
        assertTrue(src.contains("R.string.lab_warning_confirm"));
        assertTrue(src.contains("R.string.lab_warning_cancel"));
        assertTrue(src.contains("setPositiveButton"));
        assertTrue(src.contains("setNegativeButton"));
        // 快照进入时捕获，chips 映射走 Logic。
        assertTrue(src.contains("PlayerLabLogic.snapshot("));
        assertTrue(src.contains("PlayerLabLogic.indexForStored("));
        assertTrue(src.contains("PlayerLabLogic.storedForIndex("));
    }

    @Test
    public void chipsAreBuiltOnceAndUpdatedInPlacePreservingFocus() throws Exception {
        String src = readRepo("app/src/main/java/com/wintersold1er/bilitv/PlayerLabActivity.java");
        String bind = segment(src, "public void onBindViewHolder", "@Override\n        public int getItemCount");
        assertFalse("bind must not rebuild chips (removeAllViews detaches focused chip)",
                bind.contains("removeAllViews"));
        assertFalse("bind must not rebuild chips via addChip loop",
                bind.contains("addChip("));
        assertTrue("bind must build chips once", bind.contains("buildChipsOnce(holder)"));
        assertTrue("rebind must update chips in place", bind.contains("updateChip("));
        String builder = segment(src, "private void buildChipsOnce", "/** 原地更新已建 chip");
        assertTrue("build once guard by existing child count",
                builder.contains("getChildCount() >= PlayerLabLogic.OPTION_COUNT"));
        assertTrue("click dispatch must read holder's current boundKind (recycled holder)",
                builder.contains("holder.boundKind"));
        String updater = segment(src, "private void updateChip", "/** 取已布局行");
        assertTrue("in-place update drives selector via setSelected",
                updater.contains("chip.setSelected(selected)"));
        assertTrue("in-place update syncs text color",
                updater.contains("setTextColor("));
        // onChipSelected 只刷新本行并恢复同行同 index 焦点（原缺陷：全量 notify
        // + 重建 → 持焦 chip 被移出层级后焦点清除且无恢复）。
        String select = segment(src, "private void onChipSelected", "private int storedFor");
        assertTrue("chip select must refresh only its row", select.contains("notifyItemChanged(position)"));
        assertTrue("chip select must restore focus to same row/index",
                select.contains("restoreChipFocus(position, index"));
        // position < 0 防御路径也不得全量刷新：onChipSelected 整段无此调用。
        assertFalse("chip select must not use notifyDataSetChanged (incl. position<0 path)",
                select.contains("notifyDataSetChanged"));
        // 全文件守卫：无全量刷新 / 无 chips 重建残留。
        assertFalse("PlayerLabActivity must not use notifyDataSetChanged anywhere",
                src.contains("notifyDataSetChanged"));
        assertFalse("PlayerLabActivity must not rebuild chips (removeAllViews) anywhere",
                src.contains("removeAllViews"));
        // LabAdapter 不得回退静态 VISIBLE_ROWS：行集唯一入口是 rowsFor(...)。
        assertFalse("LabAdapter must not fall back to static VISIBLE_ROWS; rowsFor is sole entry",
                src.contains("VISIBLE_ROWS"));
        // reset 逐行增量刷新，不再全量 notifyDataSetChanged 重建。
        String reset = segment(src, "private void resetToDefaults", "/** chip 切换");
        assertFalse("reset must not use notifyDataSetChanged",
                reset.contains("notifyDataSetChanged"));
        assertTrue("reset must refresh rows incrementally", reset.contains("notifyItemChanged(i)"));
    }

    @Test
    public void focusRetryExhaustionFallsBackInsteadOfDroppingSilently() throws Exception {
        String src = readRepo("app/src/main/java/com/wintersold1er/bilitv/PlayerLabActivity.java");
        String first = segment(src, "private void focusFirstChip", "/** 焦点兜底");
        assertTrue("focusFirstChip exhaustion must fall back",
                first.contains("attempt >= 5") && first.contains("focusFallback()"));
        String restore = segment(src, "private void restoreChipFocus", "/** 初始焦点");
        assertTrue("restoreChipFocus exhaustion must fall back",
                restore.contains("attempt >= 5") && restore.contains("focusFallback()"));
        String fallback = segment(src, "private void focusFallback", "private int dp");
        assertTrue("fallback must focus reset_setting first",
                fallback.contains("R.id.reset_setting"));
        assertTrue("fallback must try list focus before decor",
                fallback.indexOf("R.id.reset_setting") < fallback.indexOf("listRv.requestFocus"));
        // 共享 findChip 按 position+chipIndex 定位，首行首 chip 与恢复共用。
        assertTrue(src.contains("private View findChip(int position, int chipIndex)"));
        assertTrue(first.contains("findChip(0, 0)"));
        assertTrue(restore.contains("findChip(position, chipIndex)"));
    }

    @Test
    public void prefsExposeLabKeysWithOfficialDefaults() throws Exception {
        String src = readRepo("app/src/main/java/com/wintersold1er/bilitv/Prefs.java");
        // 键名经 PlayerLabLogic 常量（= 官方 lab_speed/lab_4k/lab_interaction），
        // 默认值经 DEFAULT_* 常量（-1/-1/0），见 constantsAndOptionLabels。
        assertTrue(src.contains("PlayerLabLogic.KEY_LAB_SPEED"));
        assertTrue(src.contains("PlayerLabLogic.KEY_LAB_4K"));
        assertTrue(src.contains("PlayerLabLogic.KEY_LAB_INTERACTION"));
        assertTrue(src.contains("PlayerLabLogic.DEFAULT_SPEED"));
        assertTrue(src.contains("PlayerLabLogic.DEFAULT_4K"));
        assertTrue(src.contains("PlayerLabLogic.DEFAULT_INTERACTION"));
        assertTrue(src.contains("getLabSpeed"));
        assertTrue(src.contains("setLabSpeed"));
        assertTrue(src.contains("getLab4K"));
        assertTrue(src.contains("setLab4K"));
        assertTrue(src.contains("getLabInteraction"));
        assertTrue(src.contains("setLabInteraction"));
    }

    @Test
    public void playerLabStringsUseDecodedOfficialWording() throws Exception {
        String strings = readRepo("app/src/main/res/values/strings_player_lab.xml");
        assertTrue(strings.contains("name=\"setting_player_lab\""));
        assertTrue(strings.contains("播放实验室"));
        assertTrue(strings.contains("name=\"setting_player_lab_info\""));
        assertTrue(strings.contains("name=\"setting_speed\""));
        assertTrue(strings.contains("倍速"));
        assertTrue(strings.contains("name=\"setting_4k\""));
        assertTrue(strings.contains("name=\"setting_reverse_default\""));
        assertTrue(strings.contains("恢复默认配置"));
        assertTrue(strings.contains("name=\"lab_warning_title\""));
        assertTrue(strings.contains("提示"));
        assertTrue(strings.contains("name=\"lab_warning_messge\""));
        assertTrue(strings.contains("name=\"lab_warning_confirm\""));
        assertTrue(strings.contains("确定"));
        assertTrue(strings.contains("name=\"lab_warning_cancel\""));
        assertTrue(strings.contains("重新设置"));
    }

    @Test
    public void playerLabLayoutsUseOfficialSemanticIds() throws Exception {
        String layout = readRepo("app/src/main/res/layout/activity_player_lab.xml");
        assertTrue(layout.contains("@+id/player_lab_title"));
        assertTrue(layout.contains("@+id/player_lab_info"));
        assertTrue(layout.contains("@+id/player_lab_container"));
        assertTrue(layout.contains("@+id/setting_container"));
        assertTrue(layout.contains("@+id/reset_setting"));
        String item = readRepo("app/src/main/res/layout/item_player_lab_setting.xml");
        assertTrue(item.contains("@+id/player_lab_item_label"));
        assertTrue(item.contains("@+id/player_lab_item_chips"));
    }
}
