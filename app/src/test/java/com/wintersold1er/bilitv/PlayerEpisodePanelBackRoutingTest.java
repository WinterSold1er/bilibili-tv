package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * fix-player-nav P3a：选集面板 BACK 路由纯函数单测（JVM，零 Android 依赖）。
 *
 * <p>被测语义（emulator-5556 复现缺陷修复）：控制条可见时选集面板真实展示（无论焦点
 * 在面板内还是外，如焦点停在 tab 行），BACK 的首要职责是关面板吞键（控制条保持可见、
 * 不喂「再次按返回键退出播放」提示）；面板不展示时 BACK 才收控制条+喂退出流程。
 * 两个纯判定自 PlayerActivity 抽取：
 * <ul>
 *   <li>{@link PlayerActivity#episodePanelActuallyShown}：可见链门控
 *       （菜单可见 && 面板实例存在 && 面板 isShown）；</li>
 *   <li>{@link PlayerActivity#episodeCollapseTargetTab}：关面板后焦点回退的目标 tab
 *       （panelContentTab 哨兵 -1 退 selectedTab）。</li>
 * </ul>
 */
public class PlayerEpisodePanelBackRoutingTest {

    /** 面板真实展示：三条件同时成立才阻塞控制条 BACK（优先关面板）。 */
    @Test
    public void shownWhenMenuVisibleAndPanelExistsAndShown() {
        assertTrue(PlayerActivity.episodePanelActuallyShown(true, true, true));
    }

    /** 面板 GONE（已收起/未展开）：不阻塞——BACK 走收控制条+退出流程。 */
    @Test
    public void notShownWhenPanelGone() {
        assertFalse(PlayerActivity.episodePanelActuallyShown(true, true, false));
        assertFalse(PlayerActivity.episodePanelActuallyShown(true, false, false));
    }

    /** 可见链门控：菜单被 hideMenu 收起时面板自身 VISIBLE 不算展示（BACK 另有路由）。 */
    @Test
    public void notShownWhenMenuHidden() {
        assertFalse(PlayerActivity.episodePanelActuallyShown(false, true, true));
        assertFalse(PlayerActivity.episodePanelActuallyShown(false, false, false));
    }

    /** panelContentTab 有值时直接作为回退目标（0 选集/1 系列/2 花絮）。 */
    @Test
    public void collapseTargetUsesPanelContentTab() {
        assertEquals(0, PlayerActivity.episodeCollapseTargetTab(0, 2));
        assertEquals(1, PlayerActivity.episodeCollapseTargetTab(1, 0));
        assertEquals(2, PlayerActivity.episodeCollapseTargetTab(2, 1));
    }

    /** panelContentTab==-1 哨兵（未展开过面板内容）退 selectedTab。 */
    @Test
    public void collapseTargetFallsBackToSelectedTabOnSentinel() {
        assertEquals(3, PlayerActivity.episodeCollapseTargetTab(-1, 3));
        assertEquals(0, PlayerActivity.episodeCollapseTargetTab(-1, 0));
    }
}