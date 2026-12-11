package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import androidx.media3.common.C;
import androidx.media3.common.Player;

import org.junit.Test;

/**
 * 断点续播纯逻辑单元测试（JVM）：续播点选取（{@link PlayerActivity#resolveResumeProgressSec}）、
 * seek 目标判定（{@link PlayerActivity#resolveResumeSeekMs}）、时长三级取值
 * （{@link PlayerActivity#resolveResumeDurationMs}）与时长未知重试判定
 * （{@link PlayerActivity#shouldGiveUpResumeSeek}，fix-resume-retry）、IDLE 不消费
 * 判定（{@link PlayerActivity#shouldDeferResumeSeekWhileIdle}）与历史回写防御
 * （{@link PlayerActivity#shouldDeferRecordForPendingResume} /
 * {@link PlayerActivity#shouldDeferRecordForSmallRestart}，fix-resume-armed）。均为
 * PlayerActivity 包级静态纯函数，不触碰 Android API / SharedPreferences；media3 常量
 * （{@code C.TIME_UNSET} / {@code Player.STATE_*}）为编译期常量，JVM 内联安全。
 *
 * 边界口径（fix-resume-playback 需求）：
 * - extra 优先、本地历史回退；&lt;5s 视为未看不续播；
 * - seek 目标钳制 [0, duration-10s]；续播点距结尾不足 10s → 不 seek（从头播）；
 * - 时长未知（&lt;=0，含 media3 C.TIME_UNSET=Long.MIN_VALUE+1，javap 实测）/时长过短（<=10s）→ 不 seek。
 *
 * fix-resume-retry 口径（真机间歇性续播失败修复）：
 * - 时长三级取值：player.getDuration → view 接口 videoDurationSec*1000 → 0（皆未知）；
 * - 时长未知不消费续播点：评估次数 &lt; {@link PlayerActivity#RESUME_SEEK_MAX_ATTEMPTS}
 *   可重试（1Hz tick），达上限才放弃本轮。
 *
 * fix-resume-armed 口径（真机根因 D：预览期 1Hz tick 白白消费续播点）：
 * - STATE_IDLE 一律不消费续播点（不消费、不计 attempt）；
 * - 续播点未消费 / 刚起播显著小于既有进度 → 历史回写保留旧值，防小值污染。
 */
public class ResumePlaybackLogicTest {

    // ---------------------------------------------------------------- 续播点选取

    @Test
    public void progressPrefersIntentExtra() {
        // extra 提供有效进度时优先于本地历史（本地值不参与）
        assertEquals(120L, PlayerActivity.resolveResumeProgressSec(120L, 300L));
        // extra 大于本地值同样取 extra
        assertEquals(600L, PlayerActivity.resolveResumeProgressSec(600L, 30L));
    }

    @Test
    public void progressFallsBackToLocalWhenExtraMissing() {
        // extra 缺失（0）/负值（非法数字串经 longExtra 归 0）→ 回退本地历史进度
        assertEquals(300L, PlayerActivity.resolveResumeProgressSec(0L, 300L));
        assertEquals(45L, PlayerActivity.resolveResumeProgressSec(-1L, 45L));
    }

    @Test
    public void progressBelowFiveSecondsNotResumable() {
        // <5s 视为未看：两源各自低于阈值均不续播
        assertEquals(0L, PlayerActivity.resolveResumeProgressSec(4L, 0L));
        assertEquals(0L, PlayerActivity.resolveResumeProgressSec(0L, 4L));
        assertEquals(0L, PlayerActivity.resolveResumeProgressSec(0L, 0L));
    }

    @Test
    public void progressFiveSecondBoundaryIsResumable() {
        // =5s 边界采纳（>=阈值）
        assertEquals(5L, PlayerActivity.resolveResumeProgressSec(5L, 0L));
        assertEquals(5L, PlayerActivity.resolveResumeProgressSec(0L, 5L));
    }

    // ---------------------------------------------------------------- seek 目标判定

    @Test
    public void seekTargetWithinDurationReturnedAsIs() {
        // 常规：10min 视频续播点 60s → seek 60s（未触及尾部保护）
        assertEquals(60_000L, PlayerActivity.resolveResumeSeekMs(60_000L, 600_000L));
        // 续播点小于 limit（duration-10s=590s）→ 原样返回
        assertEquals(580_000L, PlayerActivity.resolveResumeSeekMs(580_000L, 600_000L));
    }

    @Test
    public void seekSkippedNearTail() {
        long duration = 600_000L;
        long limit = duration - PlayerActivity.RESUME_TAIL_GUARD_MS; // 590s
        // 续播点恰达 limit（距结尾 10s）→ 不 seek（从头播）
        assertEquals(PlayerActivity.RESUME_SEEK_SKIP,
                PlayerActivity.resolveResumeSeekMs(limit, duration));
        // 续播点超过 limit（比 limit 更靠后）→ 不 seek
        assertEquals(PlayerActivity.RESUME_SEEK_SKIP,
                PlayerActivity.resolveResumeSeekMs(limit + 1, duration));
        // 续播点在视频末尾之后（脏数据）→ 不 seek
        assertEquals(PlayerActivity.RESUME_SEEK_SKIP,
                PlayerActivity.resolveResumeSeekMs(duration + 60_000L, duration));
    }

    @Test
    public void seekSkippedWhenDurationUnknown() {
        // duration=0（尚未解析）/C.TIME_UNSET（javap 实测 = Long.MIN_VALUE+1，
        // 用真实常量锁定边界）→ 不 seek
        assertEquals(PlayerActivity.RESUME_SEEK_SKIP,
                PlayerActivity.resolveResumeSeekMs(60_000L, 0L));
        assertEquals(PlayerActivity.RESUME_SEEK_SKIP,
                PlayerActivity.resolveResumeSeekMs(60_000L, C.TIME_UNSET));
        assertEquals(PlayerActivity.RESUME_SEEK_SKIP,
                PlayerActivity.resolveResumeSeekMs(60_000L, -5_000L));
    }

    @Test
    public void seekSkippedWhenDurationTooShort() {
        // 时长 <=10s：无有效续播区间（limit<=0）→ 不 seek
        assertEquals(PlayerActivity.RESUME_SEEK_SKIP,
                PlayerActivity.resolveResumeSeekMs(3_000L, 10_000L));
        assertEquals(PlayerActivity.RESUME_SEEK_SKIP,
                PlayerActivity.resolveResumeSeekMs(3_000L, 8_000L));
    }

    @Test
    public void seekSkippedWhenResumePositionInvalid() {
        // 续播点 <=0（无续播/脏数据）→ 不 seek（与时长取值无关）
        assertEquals(PlayerActivity.RESUME_SEEK_SKIP,
                PlayerActivity.resolveResumeSeekMs(0L, 600_000L));
        assertEquals(PlayerActivity.RESUME_SEEK_SKIP,
                PlayerActivity.resolveResumeSeekMs(-1_000L, 600_000L));
        assertEquals(PlayerActivity.RESUME_SEEK_SKIP,
                PlayerActivity.resolveResumeSeekMs(Long.MIN_VALUE, 600_000L));
    }

    // ---------------------------------------------------------------- 时长三级取值与重试上限（fix-resume-retry）

    @Test
    public void durationPrefersPlayerWhenValid() {
        // player 时长有效（>0 且 != TIME_UNSET）→ 原样采用，view 接口值不参与
        assertEquals(600_000L, PlayerActivity.resolveResumeDurationMs(600_000L, 9_999L));
        assertEquals(1L, PlayerActivity.resolveResumeDurationMs(1L, 0L));
    }

    @Test
    public void durationFallsBackToVideoDurationSecWhenPlayerUnknown() {
        // player 时长 0 / C.TIME_UNSET（javap 实测 = Long.MIN_VALUE+1）/负值
        // （DASH 首个 READY 常态）→ 回退 view 接口时长（秒）*1000（view 响应先于
        // prepare 到达）
        assertEquals(9_641_000L, PlayerActivity.resolveResumeDurationMs(0L, 9_641L));
        assertEquals(9_641_000L, PlayerActivity.resolveResumeDurationMs(C.TIME_UNSET, 9_641L));
        assertEquals(9_641_000L, PlayerActivity.resolveResumeDurationMs(-5L, 9_641L));
    }

    @Test
    public void durationUnknownWhenBothSourcesMissing() {
        // 两源皆未知 → 0（消费方按 attempt 计数决定重试或放弃）
        assertEquals(0L, PlayerActivity.resolveResumeDurationMs(0L, 0L));
        assertEquals(0L, PlayerActivity.resolveResumeDurationMs(C.TIME_UNSET, 0L));
        assertEquals(0L, PlayerActivity.resolveResumeDurationMs(0L, -1L));
        assertEquals(0L, PlayerActivity.resolveResumeDurationMs(C.TIME_UNSET, Long.MIN_VALUE));
    }

    @Test
    public void unknownDurationRetriesUntilAttemptCap() {
        // 时长未知：评估次数 < 上限 → false（不消费续播点，下次可重试）；
        // 达上限（3）→ true（放弃本轮，消费标志）。防无限等待与迟到跳回。
        assertFalse(PlayerActivity.shouldGiveUpResumeSeek(1));
        assertFalse(PlayerActivity.shouldGiveUpResumeSeek(2));
        assertTrue(PlayerActivity.shouldGiveUpResumeSeek(PlayerActivity.RESUME_SEEK_MAX_ATTEMPTS));
        // 超上限同样放弃（语义幂等：消费方在达上限即消费标志，不再进入）
        assertTrue(PlayerActivity.shouldGiveUpResumeSeek(PlayerActivity.RESUME_SEEK_MAX_ATTEMPTS + 1));
        // 上限常量口径（与 applyResumeSeekIfNeeded 日志/真机验证窗口一致）
        assertEquals(3, PlayerActivity.RESUME_SEEK_MAX_ATTEMPTS);
    }

    // ---------------------------------------------------------------- fix-resume-armed（真机根因 D）

    @Test
    public void idleStateDefersResumeSeek() {
        // 真机根因 D：封面预览页阶段（STATE_IDLE）seekTo 会被 setMediaSource 静默
        // 丢弃——一律不得消费续播点（主闸门为 resumeSeekArmed，此为双保险判定）
        assertTrue(PlayerActivity.shouldDeferResumeSeekWhileIdle(Player.STATE_IDLE));
        // prepare 下发后的状态（含 BUFFERING/READY/ENDED）不在此拦截
        assertFalse(PlayerActivity.shouldDeferResumeSeekWhileIdle(Player.STATE_BUFFERING));
        assertFalse(PlayerActivity.shouldDeferResumeSeekWhileIdle(Player.STATE_READY));
        assertFalse(PlayerActivity.shouldDeferResumeSeekWhileIdle(Player.STATE_ENDED));
    }

    @Test
    public void pendingResumeDefersHistoryOverwrite() {
        // M2 防御③：续播点尚未消费（真正 seek 未发生，播放器可能仍停在 0 附近）
        // → 不得用当前小 position 覆盖既有进度
        assertTrue(PlayerActivity.shouldDeferRecordForPendingResume(48_000L, false));
        // 已消费（seek 成功或按规则放弃）→ 正常记录不受影响
        assertFalse(PlayerActivity.shouldDeferRecordForPendingResume(48_000L, true));
        // 无续播点（从头播/直播/PGC）→ 不拦
        assertFalse(PlayerActivity.shouldDeferRecordForPendingResume(0L, false));
        assertFalse(PlayerActivity.shouldDeferRecordForPendingResume(-1L, false));
    }

    @Test
    public void smallRestartKeepsExistingProgress() {
        // M2 防御④：刚起播（<RESUME_MIN_PROGRESS_SEC=5s）且显著小于既有进度
        // （既有 48s、本次 2s）→ 保留旧值，防小值污染
        assertTrue(PlayerActivity.shouldDeferRecordForSmallRestart(2L, 48L));
        assertTrue(PlayerActivity.shouldDeferRecordForSmallRestart(4L, 48L));
        // >=5s：真实新观看，正常记录（即使小于旧进度——用户确实在重看）
        assertFalse(PlayerActivity.shouldDeferRecordForSmallRestart(5L, 48L));
        assertFalse(PlayerActivity.shouldDeferRecordForSmallRestart(60L, 48L));
        // 无既有记录（0）→ 无旧值可保护，正常记录
        assertFalse(PlayerActivity.shouldDeferRecordForSmallRestart(2L, 0L));
        // posSec<=0 由防御②处理（保留旧值），本函数对非正值返回 false
        assertFalse(PlayerActivity.shouldDeferRecordForSmallRestart(0L, 48L));
        assertFalse(PlayerActivity.shouldDeferRecordForSmallRestart(-3L, 48L));
    }

    // ---------------------------------------------------------------- 跨分 P 归属校验（D6）

    @Test
    public void crossPartLocalHistoryClearsResumePoint() {
        // 看 P3 后从搜索/收藏/首页打开同视频（只传 bvid）：find 回退「同 bvid 最新条」
        // 命中 P3 条目（cid=P3），而 view 的 data.cid 是 P1 → 归属 != 当前分 P，清续播点
        assertTrue(PlayerActivity.shouldClearResumeForCrossPart(303L, 101L));
    }

    @Test
    public void samePartLocalHistoryKeepsResumePoint() {
        // 归属 cid 与当前分 P 一致（精确命中/单 P 同 cid）→ 保留续播点
        assertFalse(PlayerActivity.shouldClearResumeForCrossPart(303L, 303L));
    }

    @Test
    public void unknownLocalCidKeepsResumePoint() {
        // 归属 cid<=0（非本地回退/无条目/legacy 条目无 cid）：无从校验 → 不拦
        assertFalse(PlayerActivity.shouldClearResumeForCrossPart(0L, 101L));
        assertFalse(PlayerActivity.shouldClearResumeForCrossPart(-1L, 101L));
    }
}