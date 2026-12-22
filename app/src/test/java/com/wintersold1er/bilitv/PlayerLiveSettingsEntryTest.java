package com.wintersold1er.bilitv;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 底栏「设置」入口形态门控单测（JVM，零 Android 依赖）：
 * 官方直播底栏 common_live_v2 无「设置」入口，直播形态下菜单行 btn_menu_settings
 * 与图标行 btn_icon_settings 必须同步隐藏；VOD/PGC 恢复显示。
 */
public class PlayerLiveSettingsEntryTest {

    @Test
    public void liveContentHidesSettingsEntry() {
        assertFalse(PlayerActivity.settingsEntryVisible(true));
    }

    @Test
    public void vodContentShowsSettingsEntry() {
        assertTrue(PlayerActivity.settingsEntryVisible(false));
    }
}
