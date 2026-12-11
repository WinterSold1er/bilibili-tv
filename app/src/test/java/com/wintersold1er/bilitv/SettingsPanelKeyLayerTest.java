package com.wintersold1er.bilitv;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * fix-settings-panel-key-steal（D1 层序修复）：{@link PlayerActivity#settingsPanelOwnsKeyInput}
 * 设置面板按键归属层序纯函数单测（JVM，零 Android 依赖）。
 *
 * <p>被测语义（reviewer-5 REJECT 缺陷 D1 的修复口径）：弹幕设置 overlay 打开期间设置面板
 * 视图仅置 GONE、open 旗标保留（openDanmakuSettingsOverlay），面板仍「开」——预路由 guard
 * 必须排除所有更高模态层，否则 overlay 内方向键被预路由进隐藏面板（onKeyDown dmSettingsOpen
 * 分支永不可达，overlay 方向键冻结；LEFT/RIGHT 更经 adjust()→onLineChanged→restartPlayback()
 * 无故重起播）。该纯函数是 dispatchKeyEvent 预路由与 onKeyDown settingsPanel 分支共用的
 * 唯一层序真相。
 *
 * <p>高层集合镜像 onKeyDown 分支序：ogvDetailOpen → shareOpen → watchPhoneOpen →
 * tvLoginDialogOpen → dmSettingsOpen → optionPanelOpen 均先于设置面板分支且全键吞掉；
 * 评论面板/封面预览页/直播结束页同为更高模态面。
 *
 * <p>参数位序（全部用例一致）：panelOpen, dmSettingsOpen, ogvDetailOpen, shareOpen,
 * watchPhoneOpen, tvLoginDialogOpen, optionPanelOpen, commentOpen, previewShowing,
 * liveEndedPageShowing。
 */
public class SettingsPanelKeyLayerTest {

    /** 仅面板打开、无任何更高模态：面板拥有按键权（预路由唯一 true 情形）。 */
    @Test
    public void panelAloneOwnsKeys() {
        assertTrue(PlayerActivity.settingsPanelOwnsKeyInput(
                true, false, false, false, false, false, false, false, false, false));
    }

    /** D1 主缺陷路径：面板开 + 弹幕设置 overlay 开（面板视图 GONE 但旗标保留）→ 面板不拥有。 */
    @Test
    public void dmOverlayBlocksHiddenPanel() {
        assertFalse(PlayerActivity.settingsPanelOwnsKeyInput(
                true, true /*dmSettingsOpen*/, false, false, false, false, false, false, false, false));
    }

    /** 分享面板打开：面板不拥有按键（回归相对 HEAD 的抢键）。 */
    @Test
    public void sharePanelBlocksPanel() {
        assertFalse(PlayerActivity.settingsPanelOwnsKeyInput(
                true, false, false, true /*shareOpen*/, false, false, false, false, false, false));
    }

    /** 用手机看面板打开：面板不拥有按键。 */
    @Test
    public void watchPhonePanelBlocksPanel() {
        assertFalse(PlayerActivity.settingsPanelOwnsKeyInput(
                true, false, false, false, true /*watchPhoneOpen*/, false, false, false, false, false));
    }

    /** OGV「视频简介」浮层打开：面板不拥有按键。 */
    @Test
    public void ogvDetailBlocksPanel() {
        assertFalse(PlayerActivity.settingsPanelOwnsKeyInput(
                true, false, true /*ogvDetailOpen*/, false, false, false, false, false, false, false));
    }

    /** TV 登录引导面板打开：面板不拥有按键（镜像 dispatchKeyEvent dmSettingsOpen OK 分支既有守卫）。 */
    @Test
    public void tvLoginDialogBlocksPanel() {
        assertFalse(PlayerActivity.settingsPanelOwnsKeyInput(
                true, false, false, false, false, true /*tvLoginDialogOpen*/, false, false, false, false));
    }

    /** 选项/清晰度面板打开：面板不拥有按键。 */
    @Test
    public void optionPanelBlocksPanel() {
        assertFalse(PlayerActivity.settingsPanelOwnsKeyInput(
                true, false, false, false, false, false, true /*optionPanelOpen*/, false, false, false));
    }

    /** 评论面板打开：面板不拥有按键（touch 路径可致评论与设置面板共存——toggleCommentPanel 不清面板旗标）。 */
    @Test
    public void commentPanelBlocksPanel() {
        assertFalse(PlayerActivity.settingsPanelOwnsKeyInput(
                true, false, false, false, false, false, false, true /*commentOpen*/, false, false));
    }

    /** 封面预览页展示中：面板不拥有按键。 */
    @Test
    public void previewPageBlocksPanel() {
        assertFalse(PlayerActivity.settingsPanelOwnsKeyInput(
                true, false, false, false, false, false, false, false, true /*previewShowing*/, false));
    }

    /** 直播结束页终态展示中：面板不拥有按键。 */
    @Test
    public void liveEndedPageBlocksPanel() {
        assertFalse(PlayerActivity.settingsPanelOwnsKeyInput(
                true, false, false, false, false, false, false, false, false, true /*liveEndedPageShowing*/));
    }

    /** 面板关闭：无论更高模态状态如何，永不拥有按键（panelOpen=false 一票否决）。 */
    @Test
    public void closedPanelNeverOwnsKeys() {
        assertFalse(PlayerActivity.settingsPanelOwnsKeyInput(
                false, false, false, false, false, false, false, false, false, false));
        assertFalse(PlayerActivity.settingsPanelOwnsKeyInput(
                false, true, false, false, false, false, false, false, false, false));
        assertFalse(PlayerActivity.settingsPanelOwnsKeyInput(
                false, false, false, false, false, false, false, false, false, true));
    }

    /** 多个更高模态同时打开：面板仍不拥有按键（归属唯一最高优先可见层）。 */
    @Test
    public void simultaneousHigherLayersBlockPanel() {
        assertFalse(PlayerActivity.settingsPanelOwnsKeyInput(
                true, true /*dmSettingsOpen*/, false, false, false, false, false, false, false,
                true /*liveEndedPageShowing*/));
    }

    /** 面板开 + 全部更高模态齐开：极端态下面板仍不拥有按键（防御边界）。 */
    @Test
    public void allHigherLayersOpenPanelNeverWins() {
        assertFalse(PlayerActivity.settingsPanelOwnsKeyInput(
                true, true, true, true, true, true, true, true, true, true));
    }
}