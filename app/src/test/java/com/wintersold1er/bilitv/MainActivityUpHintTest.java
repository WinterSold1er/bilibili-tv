package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * TRI-01：{@link MainActivity.UpHintTracker} 连按 UP 计数纯逻辑单测（JVM）。
 *
 * <p>官方口径：W=3、X=0x1f4（500ms）；dispatchKeyEvent 中 DPAD_UP ACTION_DOWN
 * （repeatCount==0）计数，达 W 时提示并重置。窗口判定为「相邻间隔 &gt; 500ms 重置为 1」——
 * elapsed == 500ms 仍累计（边界）。门控只有 ViewPager（内容区）持焦 + needShowBackTip()，
 * 无首行排除；门控不满足的 UP 不 reset、不消费，计数跨不合格按保留。</p>
 */
public class MainActivityUpHintTest {

    @Test
    public void threeUpsWithinWindowTriggers() {
        MainActivity.UpHintTracker tracker = new MainActivity.UpHintTracker();
        assertFalse(tracker.onUpPress(1_000L));
        assertEquals(1, tracker.count());
        assertFalse(tracker.onUpPress(1_200L));
        assertEquals(2, tracker.count());
        assertTrue(tracker.onUpPress(1_400L)); // 第三次，间隔均 < 500ms
    }

    @Test
    public void elapsedExactly500StillAccumulates() {
        MainActivity.UpHintTracker tracker = new MainActivity.UpHintTracker();
        assertFalse(tracker.onUpPress(1_000L));
        assertFalse(tracker.onUpPress(1_500L)); // elapsed == 500ms：边界内，累计为 2
        assertEquals(2, tracker.count());
        assertTrue(tracker.onUpPress(2_000L)); // 再 +500ms：累计为 3 → 触发
    }

    @Test
    public void elapsedOver500ResetsToOne() {
        MainActivity.UpHintTracker tracker = new MainActivity.UpHintTracker();
        assertFalse(tracker.onUpPress(1_000L));
        assertFalse(tracker.onUpPress(1_200L));
        assertEquals(2, tracker.count());
        assertFalse(tracker.onUpPress(1_701L)); // elapsed = 501ms > 500ms → 重置为 1
        assertEquals(1, tracker.count());
        assertFalse(tracker.onUpPress(1_800L));
        assertTrue(tracker.onUpPress(1_900L)); // 重置后的新一轮 3 次
    }

    @Test
    public void countClearedAfterTrigger() {
        MainActivity.UpHintTracker tracker = new MainActivity.UpHintTracker();
        assertFalse(tracker.onUpPress(1_000L));
        assertFalse(tracker.onUpPress(1_100L));
        assertTrue(tracker.onUpPress(1_200L));
        assertEquals(0, tracker.count()); // 触发后清零
        assertEquals(0L, tracker.lastUpAt()); // 触发后最近时刻一并清零
        // 清零后立即再按算新一轮，不会因残留计数立即再次触发。
        assertFalse(tracker.onUpPress(1_250L));
        assertEquals(1, tracker.count());
        assertFalse(tracker.onUpPress(1_300L));
        assertTrue(tracker.onUpPress(1_350L));
    }

    @Test
    public void twoUpsOnlyDoNotTrigger() {
        MainActivity.UpHintTracker tracker = new MainActivity.UpHintTracker();
        assertFalse(tracker.onUpPress(0L));
        assertFalse(tracker.onUpPress(499L));
        assertEquals(2, tracker.count());
    }

    @Test
    public void manualResetClearsStreak() {
        MainActivity.UpHintTracker tracker = new MainActivity.UpHintTracker();
        assertFalse(tracker.onUpPress(1_000L));
        assertFalse(tracker.onUpPress(1_100L));
        assertEquals(1_100L, tracker.lastUpAt());
        tracker.reset();
        assertEquals(0, tracker.count());
        assertEquals(0L, tracker.lastUpAt()); // reset 同步清最近时刻
        assertFalse(tracker.onUpPress(900L)); // 早于旧 lastUpAt 的新一轮首按（负 elapsed 不误判）
        assertEquals(1, tracker.count());
        assertEquals(900L, tracker.lastUpAt());
        assertFalse(tracker.onUpPress(1_000L));
        assertTrue(tracker.onUpPress(1_100L));
    }

    @Test
    public void negativeElapsedResetsToOne() {
        MainActivity.UpHintTracker tracker = new MainActivity.UpHintTracker();
        assertFalse(tracker.onUpPress(1_000L));
        assertFalse(tracker.onUpPress(1_100L));
        assertEquals(2, tracker.count());
        assertFalse(tracker.onUpPress(500L)); // 时基回退：elapsed = -600 → 新一轮首按
        assertEquals(1, tracker.count());
        assertEquals(500L, tracker.lastUpAt());
        assertFalse(tracker.onUpPress(600L));
        assertTrue(tracker.onUpPress(700L)); // 回退后的新一轮 3 次
    }

    @Test
    public void constantsMatchOfficialEvidence() {
        assertEquals(3, MainActivity.UpHintTracker.THRESHOLD); // 官方 W
        assertEquals(500L, MainActivity.UpHintTracker.WINDOW_MS); // 官方 X = 0x1f4
    }

    @Test
    public void shouldCountInContentRegardlessOfRow() {
        // 内容区持焦（任意行，含首行）→ 计数：官方无首行排除。
        assertTrue(MainActivity.shouldCountUpHint(false, false, false, true));
        // 气泡行 / tab 行 / 非内容区 / 覆盖页 → 不计数。
        assertFalse(MainActivity.shouldCountUpHint(false, true, false, true));
        assertFalse(MainActivity.shouldCountUpHint(false, false, true, true));
        assertFalse(MainActivity.shouldCountUpHint(false, false, false, false));
        assertFalse(MainActivity.shouldCountUpHint(true, false, false, true));
    }

    @Test
    public void thirdPressOnFirstRowTriggers() {
        // 反例回归：焦点第 3 行 → UP → 第 2 行 → UP → 首行 → UP（第 3 按落首行）。
        // 官方门控只看内容区持焦，三按均合格，达 W=3 提示；旧 !firstRow 排除会 reset 漏触发。
        MainActivity.UpHintTracker tracker = new MainActivity.UpHintTracker();
        assertTrue(MainActivity.shouldCountUpHint(false, false, false, true)); // 第 3 行
        assertFalse(MainActivity.recordUpHintPress(tracker, true, 0, 1_000L));
        assertTrue(MainActivity.shouldCountUpHint(false, false, false, true)); // 第 2 行
        assertFalse(MainActivity.recordUpHintPress(tracker, true, 0, 1_200L));
        assertEquals(2, tracker.count());
        assertTrue(MainActivity.shouldCountUpHint(false, false, false, true)); // 首行第 3 按：仍合格
        assertTrue(MainActivity.recordUpHintPress(tracker, true, 0, 1_400L));
        assertEquals(0, tracker.count());
    }

    @Test
    public void ineligiblePressPreservesCountAndTimestamp() {
        MainActivity.UpHintTracker tracker = new MainActivity.UpHintTracker();
        assertFalse(MainActivity.recordUpHintPress(tracker, true, 0, 1_000L));
        assertFalse(MainActivity.recordUpHintPress(tracker, true, 0, 1_100L));
        assertEquals(2, tracker.count());
        // 不合格 UP（门控不满足）：不计数、不 reset、不更新时刻。
        assertFalse(MainActivity.recordUpHintPress(tracker, false, 0, 1_300L));
        assertEquals(2, tracker.count());
        assertEquals(1_100L, tracker.lastUpAt());
        // 下一合格按仍按旧时刻算窗口（elapsed=300），达 3 触发。
        assertTrue(MainActivity.recordUpHintPress(tracker, true, 0, 1_400L));
    }

    @Test
    public void ineligiblePressAfterWindowDoesNotRefreshTimestamp() {
        MainActivity.UpHintTracker tracker = new MainActivity.UpHintTracker();
        assertFalse(MainActivity.recordUpHintPress(tracker, true, 0, 1_000L));
        assertFalse(MainActivity.recordUpHintPress(tracker, true, 0, 1_100L));
        // 不合格按即使远超窗口也不刷新时刻、不清零。
        assertFalse(MainActivity.recordUpHintPress(tracker, false, 0, 10_000L));
        assertEquals(2, tracker.count());
        assertEquals(1_100L, tracker.lastUpAt());
        // 合格按距上次合格按 elapsed > 500 → 重置为 1（而非误触发）。
        assertFalse(MainActivity.recordUpHintPress(tracker, true, 0, 10_100L));
        assertEquals(1, tracker.count());
    }

    @Test
    public void repeatedPressesDoNotCount() {
        // 长按 UP：初按 repeatCount==0 计 1，自动重复 repeatCount>0 一律不计。
        MainActivity.UpHintTracker tracker = new MainActivity.UpHintTracker();
        assertFalse(MainActivity.recordUpHintPress(tracker, true, 0, 1_000L));
        assertEquals(1, tracker.count());
        assertFalse(MainActivity.recordUpHintPress(tracker, true, 1, 1_050L));
        assertFalse(MainActivity.recordUpHintPress(tracker, true, 2, 1_100L));
        assertFalse(MainActivity.recordUpHintPress(tracker, true, 10, 1_150L));
        assertEquals(1, tracker.count());
        assertEquals(1_000L, tracker.lastUpAt());
        // 两次独立初按才累计到 3 触发。
        assertFalse(MainActivity.recordUpHintPress(tracker, true, 0, 1_200L));
        assertTrue(MainActivity.recordUpHintPress(tracker, true, 0, 1_300L));
    }

    @Test
    public void recordUpHintPressNullTrackerIsSafe() {
        assertFalse(MainActivity.recordUpHintPress(null, true, 0, 1_000L));
    }
}
