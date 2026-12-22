package com.wintersold1er.bilitv;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import android.view.KeyEvent;

import org.junit.Test;

/**
 * 播放器设置面板官方 5 行结构单测（JVM，零 Android 依赖）：
 * 官方 off_setting2 一级菜单仅 5 行（播放方式 / 弹幕设置 / 线路 / 全屏长按【OK】效果 / 更多），
 * 行索引与顺序固定；UP/DOWN 在 5 行内环形移动。
 */
public class SettingsPanelRowsTest {

    @Test
    public void officialFiveRowsInOfficialOrder() {
        assertEquals(5, PlayerSettingsPanel.mainRowCount());
        assertArrayEquals(new int[]{
                R.string.player_play_mode,
                R.string.player_menu_danmaku_settings,
                R.string.player_line,
                R.string.player_longpress_ok,
                R.string.player_settings_more}, PlayerSettingsPanel.mainRowLabelRes());
    }

    @Test
    public void rowFourIsMoreAndEmptyValueRowsHaveNoText() {
        int[] labels = PlayerSettingsPanel.mainRowLabelRes();
        assertEquals(R.string.player_settings_more, labels[4]);
        int[] values = PlayerSettingsPanel.rowValueRes(true, 0, 1);
        assertEquals(5, values.length);
        assertEquals(0, values[1]); // 弹幕设置：无值（仅行尾 icon）
        assertEquals(0, values[4]); // 更多：无值（仅行尾 icon）
    }

    @Test
    public void rowValueResMapsPlayModeLineAndLongPress() {
        int[] autoMain2x = PlayerSettingsPanel.rowValueRes(true, 0, 1);
        assertEquals(R.string.player_play_mode_auto, autoMain2x[0]);
        assertEquals(R.string.player_line_main, autoMain2x[2]);
        assertEquals(R.string.player_longpress_2x, autoMain2x[3]);

        int[] singleBackupTriple = PlayerSettingsPanel.rowValueRes(false, 1, 0);
        assertEquals(R.string.player_play_mode_single, singleBackupTriple[0]);
        assertEquals(R.string.player_line_backup, singleBackupTriple[2]);
        assertEquals(R.string.player_fix_longpress_ok_triple, singleBackupTriple[3]);
    }

    @Test
    public void downWrapsAcrossFiveRows() {
        assertEquals(1, PlayerSettingsPanel.moveSelection(0, KeyEvent.KEYCODE_DPAD_DOWN));
        assertEquals(2, PlayerSettingsPanel.moveSelection(1, KeyEvent.KEYCODE_DPAD_DOWN));
        assertEquals(3, PlayerSettingsPanel.moveSelection(2, KeyEvent.KEYCODE_DPAD_DOWN));
        assertEquals(4, PlayerSettingsPanel.moveSelection(3, KeyEvent.KEYCODE_DPAD_DOWN));
        assertEquals(0, PlayerSettingsPanel.moveSelection(4, KeyEvent.KEYCODE_DPAD_DOWN));
    }

    @Test
    public void upWrapsAcrossFiveRows() {
        assertEquals(4, PlayerSettingsPanel.moveSelection(0, KeyEvent.KEYCODE_DPAD_UP));
        assertEquals(0, PlayerSettingsPanel.moveSelection(1, KeyEvent.KEYCODE_DPAD_UP));
        assertEquals(1, PlayerSettingsPanel.moveSelection(2, KeyEvent.KEYCODE_DPAD_UP));
        assertEquals(2, PlayerSettingsPanel.moveSelection(3, KeyEvent.KEYCODE_DPAD_UP));
        assertEquals(3, PlayerSettingsPanel.moveSelection(4, KeyEvent.KEYCODE_DPAD_UP));
    }

    @Test
    public void otherKeysLeaveSelectionUnchanged() {
        assertEquals(2, PlayerSettingsPanel.moveSelection(2, KeyEvent.KEYCODE_DPAD_LEFT));
        assertEquals(2, PlayerSettingsPanel.moveSelection(2, KeyEvent.KEYCODE_DPAD_RIGHT));
        assertEquals(2, PlayerSettingsPanel.moveSelection(2, KeyEvent.KEYCODE_DPAD_CENTER));
    }
}
