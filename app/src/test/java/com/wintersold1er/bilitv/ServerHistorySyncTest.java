package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * fix-resume-server-history 纯逻辑单元测试（JVM）：服务端观看历史同步的三个包级静态
 * 纯函数（{@link PlayerActivity}，不触碰 Android API）：
 * <ul>
 * <li>{@link PlayerActivity#serverHistorySyncApplicable}——读+报适用范围闸门
 *     （仅 VOD UGC：非直播、非 PGC、bvid 非空，与 computeResumePosition 同口径）；</li>
 * <li>{@link PlayerActivity#mergeServerResumeProgressMs}——三方合并取大者
 *     （服务端进度与 Intent/本地续播点；晚到响应不得拽回已前进的播放头）；</li>
 * <li>{@link PlayerActivity#shouldReportHistoryProgress}——上报秒数去重
 *     （同一秒数不重复上报；未前进不上报）。</li>
 * </ul>
 *
 * 边界口径（需求）：
 * - 直播/PGC/无 bvid 不读不报；
 * - serverSec&lt;=0（服务端无记录/异常）保持原续播点；播放头已越过服务端进度不并入；
 * - posSec&lt;=0 或等于最近已上报秒数 → 不上报。
 */
public class ServerHistorySyncTest {

    // ---------------------------------------------------------------- 适用闸门

    @Test
    public void vodUgcIsApplicable() {
        assertTrue(PlayerActivity.serverHistorySyncApplicable(false, 0L, true));
    }

    @Test
    public void liveIsNotApplicable() {
        assertFalse(PlayerActivity.serverHistorySyncApplicable(true, 0L, true));
        // 直播即使误带 ep_id/bvid 也不适用（直播优先判定）
        assertFalse(PlayerActivity.serverHistorySyncApplicable(true, 7L, true));
    }

    @Test
    public void pgcIsNotApplicable() {
        assertFalse(PlayerActivity.serverHistorySyncApplicable(false, 1L, true));
        assertFalse(PlayerActivity.serverHistorySyncApplicable(false, Long.MAX_VALUE, true));
    }

    @Test
    public void missingBvidIsNotApplicable() {
        assertFalse(PlayerActivity.serverHistorySyncApplicable(false, 0L, false));
    }

    // ---------------------------------------------------------------- 三方合并取大者

    @Test
    public void noServerRecordKeepsCurrentPoint() {
        // 服务端无记录（0）/异常（负值）：保持既有续播点
        assertEquals(48_000L, PlayerActivity.mergeServerResumeProgressMs(48_000L, 0L, 0L));
        assertEquals(48_000L, PlayerActivity.mergeServerResumeProgressMs(48_000L, -5L, 0L));
        // 无既有续播点 + 无服务端记录 → 仍无续播点
        assertEquals(0L, PlayerActivity.mergeServerResumeProgressMs(0L, 0L, 0L));
    }

    @Test
    public void serverProgressUpgradesResumePoint() {
        // 服务端进度大于既有（Intent/本地）续播点 → 升级
        assertEquals(300_000L, PlayerActivity.mergeServerResumeProgressMs(48_000L, 300L, 0L));
        // 无既有续播点（本地/extra 皆无）+ 服务端有记录 → 服务端值生效（多端同步主场景）
        assertEquals(120_000L, PlayerActivity.mergeServerResumeProgressMs(0L, 120L, 0L));
        // 播放头未起播（预览页，position=0）不阻挡合并
        assertEquals(90_000L, PlayerActivity.mergeServerResumeProgressMs(0L, 90L, 10_000L));
    }

    @Test
    public void smallerServerProgressKeepsCurrentPoint() {
        // 服务端进度小于既有续播点 → 保持既有（max 语义，不降级）
        assertEquals(300_000L, PlayerActivity.mergeServerResumeProgressMs(300_000L, 48L, 0L));
        assertEquals(300_000L, PlayerActivity.mergeServerResumeProgressMs(300_000L, 300L, 0L));
    }

    @Test
    public void lateResponseDoesNotDragBackAdvancedPlayhead() {
        // 播放头已越过服务端进度（快进/自然播放超过后晚到的响应）→ 不产生续播点，
        // 迟到的服务端进度不得把已前进的位置拽回
        assertEquals(0L, PlayerActivity.mergeServerResumeProgressMs(0L, 100L, 400_000L));
        // 已有续播点同样保持（不因晚到响应重置/升级）
        assertEquals(48_000L, PlayerActivity.mergeServerResumeProgressMs(48_000L, 100L, 400_000L));
        // 播放头恰等于服务端进度：允许合并（seek 到同一位置为无害 no-op）
        assertEquals(400_000L, PlayerActivity.mergeServerResumeProgressMs(0L, 400L, 400_000L));
    }

    // ---------------------------------------------------------------- 上报秒数去重

    @Test
    public void nonPositivePositionNeverReports() {
        assertFalse(PlayerActivity.shouldReportHistoryProgress(0L, 0L));
        assertFalse(PlayerActivity.shouldReportHistoryProgress(-1L, 0L));
        assertFalse(PlayerActivity.shouldReportHistoryProgress(-1L, 120L));
    }

    @Test
    public void sameSecondIsDeduped() {
        // 与最近已上报秒数相同 → 重复（暂停期间位置冻结的周期 tick 命中去重）
        assertFalse(PlayerActivity.shouldReportHistoryProgress(120L, 120L));
        assertFalse(PlayerActivity.shouldReportHistoryProgress(5L, 5L));
    }

    @Test
    public void advancedOrFirstPositionReports() {
        // 首次上报（最近上报=0）且位置前进 → 上报
        assertTrue(PlayerActivity.shouldReportHistoryProgress(30L, 0L));
        // 位置前进（新秒数）→ 上报
        assertTrue(PlayerActivity.shouldReportHistoryProgress(150L, 120L));
        // 快进/快退到不同秒数（含回退）→ 上报（服务端需跟随用户最新位置）
        assertTrue(PlayerActivity.shouldReportHistoryProgress(60L, 300L));
    }
}