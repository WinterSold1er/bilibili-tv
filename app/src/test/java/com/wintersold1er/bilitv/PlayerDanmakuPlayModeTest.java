package com.wintersold1er.bilitv;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;

import org.junit.Test;

/**
 * TRI-02/03/08 纯逻辑单测（JVM，零 Android 依赖）：
 * 5205 记忆开关恢复、5206 底部防挡显示域、播放方式 25 三态与播完分流。
 * 官方证据：menu_v2_default.json 52 组（5205/5201/5202/5203/5204/5206）
 * 与 25 组（2501/2503）；DanmakuSettingView$b.smali danmaku_switch_save
 * 缺省 false / danmaku_bottom_blank 缺省 true；PlayerKVOService
 * transformDanmakuDomain 1.00→0.85。
 */
public class PlayerDanmakuPlayModeTest {

    @Test
    public void rememberOnRestoresPersistedState() {
        assertEquals(false, Prefs.resolveInitialDanmakuEnabled(true, false));
        assertEquals(true, Prefs.resolveInitialDanmakuEnabled(true, true));
    }

    @Test
    public void rememberOffAlwaysDefaultsOn() {
        // 关记忆：无论上次持久化状态如何，进入播放器恒默认开启
        assertEquals(true, Prefs.resolveInitialDanmakuEnabled(false, false));
        assertEquals(true, Prefs.resolveInitialDanmakuEnabled(false, true));
    }

    @Test
    public void bottomBlankNarrowsOnlyFullScreenDomain() {
        // 官方 transformDanmakuDomain：1.00→0.85（5206 开启）
        assertEquals(0.85f, Prefs.effectiveDanmakuAreaFraction(2, true), 0.0001f);
        assertEquals(1.0f, Prefs.effectiveDanmakuAreaFraction(2, false), 0.0001f);
        // 半屏/1/4 屏本就顶部锚定，底部已空：5206 不再二次收窄
        assertEquals(0.5f, Prefs.effectiveDanmakuAreaFraction(1, true), 0.0001f);
        assertEquals(0.25f, Prefs.effectiveDanmakuAreaFraction(0, true), 0.0001f);
        assertEquals(0.5f, Prefs.effectiveDanmakuAreaFraction(1, false), 0.0001f);
        assertEquals(0.25f, Prefs.effectiveDanmakuAreaFraction(0, false), 0.0001f);
    }

    @Test
    public void danmakuOverlayFirstGroupRemembersBeforeMasterSwitch() {
        // 官方 menu_v2_default.json 52 组首项即 5205（记忆弹幕开关状态），
        // 总开关次之；openDanmakuSettingsOverlay 以 dmFocusedIndex=0 打开，
        // 故首项同时是默认焦点与首行 OK 目标。initDanmakuSettingsOverlay
        // 按下标消费同一 dmOverlayGroupSettingIds()，此处断言即覆盖真实构建序。
        int[][] groups = PlayerActivity.dmOverlayGroupSettingIds();
        assertArrayEquals(new int[]{PlayerActivity.DM_SET_REMEMBER,
                        PlayerActivity.DM_SET_SWITCH},
                groups[0]);
    }

    @Test
    public void danmakuOverlayGroupOrderMatchesOfficial52() {
        // 全组序：52 组 5205→总开关 / 5201 速度×3 / 5202 字号×3 / 5203 不透明度×4
        // / 5204 显示区域×3 / 5206 底部防挡；类型屏蔽组置于 52 组之后。
        int[][] expected = {
                {PlayerActivity.DM_SET_REMEMBER, PlayerActivity.DM_SET_SWITCH},
                {PlayerActivity.DM_SET_SPEED, PlayerActivity.DM_SET_SPEED,
                        PlayerActivity.DM_SET_SPEED},
                {PlayerActivity.DM_SET_FONT, PlayerActivity.DM_SET_FONT,
                        PlayerActivity.DM_SET_FONT},
                {PlayerActivity.DM_SET_OPACITY, PlayerActivity.DM_SET_OPACITY,
                        PlayerActivity.DM_SET_OPACITY, PlayerActivity.DM_SET_OPACITY},
                {PlayerActivity.DM_SET_AREA, PlayerActivity.DM_SET_AREA,
                        PlayerActivity.DM_SET_AREA},
                {PlayerActivity.DM_SET_BOTTOM_BLANK},
                {PlayerActivity.DM_SET_TYPE_SCROLL, PlayerActivity.DM_SET_TYPE_TOP,
                        PlayerActivity.DM_SET_TYPE_BOTTOM, PlayerActivity.DM_SET_TYPE_COLOR},
        };
        int[][] actual = PlayerActivity.dmOverlayGroupSettingIds();
        assertEquals(expected.length, actual.length);
        for (int i = 0; i < expected.length; i++) {
            assertArrayEquals("group " + i, expected[i], actual[i]);
        }
        // 扁平序中 5205 唯一且先于总开关、先于全部后续组（焦点序 = 扁平序）
        int first = actual[0][0];
        int flatRemember = -1;
        int flatSwitch = -1;
        int flatIndex = 0;
        for (int[] group : actual) {
            for (int id : group) {
                if (id == PlayerActivity.DM_SET_REMEMBER) {
                    flatRemember = flatIndex;
                }
                if (id == PlayerActivity.DM_SET_SWITCH) {
                    flatSwitch = flatIndex;
                }
                flatIndex++;
            }
        }
        assertEquals(0, flatRemember);
        assertEquals(1, flatSwitch);
        assertEquals(PlayerActivity.DM_SET_REMEMBER, first);
        // 每次返回新数组：调用方改动不污染后续构建
        int[][] again = PlayerActivity.dmOverlayGroupSettingIds();
        assertNotSame(actual, again);
        assertNotSame(actual[0], again[0]);
    }

    @Test
    public void playModeCyclesForwardAndBackward() {
        assertEquals(PlayerSettingsPanel.MODE_LOOP,
                PlayerSettingsPanel.nextPlayMode(PlayerSettingsPanel.MODE_AUTO, 1));
        assertEquals(PlayerSettingsPanel.MODE_SINGLE,
                PlayerSettingsPanel.nextPlayMode(PlayerSettingsPanel.MODE_LOOP, 1));
        assertEquals(PlayerSettingsPanel.MODE_AUTO,
                PlayerSettingsPanel.nextPlayMode(PlayerSettingsPanel.MODE_SINGLE, 1));
        assertEquals(PlayerSettingsPanel.MODE_SINGLE,
                PlayerSettingsPanel.nextPlayMode(PlayerSettingsPanel.MODE_AUTO, -1));
        assertEquals(PlayerSettingsPanel.MODE_LOOP,
                PlayerSettingsPanel.nextPlayMode(PlayerSettingsPanel.MODE_SINGLE, -1));
        // 非法 mode 先钳制为自动连播再步进
        assertEquals(PlayerSettingsPanel.MODE_LOOP,
                PlayerSettingsPanel.nextPlayMode(99, 1));
        assertEquals(PlayerSettingsPanel.MODE_AUTO,
                PlayerSettingsPanel.nextPlayMode(-1, 0));
    }

    @Test
    public void endedActionMatrix() {
        assertEquals(PlayerSettingsPanel.ENDED_NEXT,
                PlayerSettingsPanel.endedAction(PlayerSettingsPanel.MODE_AUTO, true));
        assertEquals(PlayerSettingsPanel.ENDED_STOP,
                PlayerSettingsPanel.endedAction(PlayerSettingsPanel.MODE_AUTO, false));
        // 单集循环：有无下一集均重播本集
        assertEquals(PlayerSettingsPanel.ENDED_LOOP,
                PlayerSettingsPanel.endedAction(PlayerSettingsPanel.MODE_LOOP, true));
        assertEquals(PlayerSettingsPanel.ENDED_LOOP,
                PlayerSettingsPanel.endedAction(PlayerSettingsPanel.MODE_LOOP, false));
        assertEquals(PlayerSettingsPanel.ENDED_STOP,
                PlayerSettingsPanel.endedAction(PlayerSettingsPanel.MODE_SINGLE, true));
        assertEquals(PlayerSettingsPanel.ENDED_STOP,
                PlayerSettingsPanel.endedAction(PlayerSettingsPanel.MODE_SINGLE, false));
    }

    @Test
    public void rowValueResShowsThreePlayModes() {
        assertEquals(R.string.player_play_mode_auto,
                PlayerSettingsPanel.rowValueRes(PlayerSettingsPanel.MODE_AUTO, 0, 1)[0]);
        assertEquals(R.string.player_play_mode_loop,
                PlayerSettingsPanel.rowValueRes(PlayerSettingsPanel.MODE_LOOP, 0, 1)[0]);
        assertEquals(R.string.player_play_mode_single,
                PlayerSettingsPanel.rowValueRes(PlayerSettingsPanel.MODE_SINGLE, 0, 1)[0]);
        // 旧 boolean 重载保持兼容：true=自动连播、false=单集
        assertEquals(R.string.player_play_mode_auto,
                PlayerSettingsPanel.rowValueRes(true, 0, 1)[0]);
        assertEquals(R.string.player_play_mode_single,
                PlayerSettingsPanel.rowValueRes(false, 0, 1)[0]);
    }
}
