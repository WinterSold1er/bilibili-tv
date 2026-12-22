package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.Test;

/**
 * 同内容重 prepare 保位（停滞自愈 / 解码降级 / 手动切档）单测：
 * <ul>
 *   <li>纯逻辑：{@link PlayerActivity#resolveRestoreSeekMs} 全边界；</li>
 *   <li>状态机：泛化后 {@link PlayerActivity.LineSwitchIntent} 的 cid 快照、
 *       单次消费、代际失效与旧 {@code arm(pos)/consume()} 兼容；</li>
 *   <li>接线：arm/消费/失效点存在且互斥（与纯逻辑测试互补，非唯一证据）。</li>
 * </ul>
 */
public class PlayerReprepareRestoreTest {

    private static final long DURATION = 600_000L; // 10 分钟

    @Test
    public void resolveRestoreSeekMsRejectsNonPositiveSaved() {
        assertEquals(-1L, PlayerActivity.resolveRestoreSeekMs(0L, DURATION, true));
        assertEquals(-1L, PlayerActivity.resolveRestoreSeekMs(-1L, DURATION, true));
        assertEquals(-1L, PlayerActivity.resolveRestoreSeekMs(-60_000L, DURATION, true));
    }

    @Test
    public void resolveRestoreSeekMsRejectsUnknownDuration() {
        // media3 C.TIME_UNSET = Long.MIN_VALUE；0 / 负值同为未知。
        assertEquals(-1L, PlayerActivity.resolveRestoreSeekMs(60_000L,
                Long.MIN_VALUE, true));
        assertEquals(-1L, PlayerActivity.resolveRestoreSeekMs(60_000L, 0L, true));
        assertEquals(-1L, PlayerActivity.resolveRestoreSeekMs(60_000L, -1L, true));
    }

    @Test
    public void resolveRestoreSeekMsRejectsBeyondDurationAndTailGuard() {
        assertEquals(-1L, PlayerActivity.resolveRestoreSeekMs(DURATION, DURATION, true));
        assertEquals(-1L, PlayerActivity.resolveRestoreSeekMs(DURATION + 1, DURATION, true));
        // 距结尾 < 10s：不恢复（与初始续播尾部口径一致）。
        assertEquals(-1L, PlayerActivity.resolveRestoreSeekMs(DURATION - 9_999L, DURATION, true));
        assertEquals(-1L, PlayerActivity.resolveRestoreSeekMs(DURATION - 1L, DURATION, true));
        // 短视频（<=10s）无有效恢复区间。
        assertEquals(-1L, PlayerActivity.resolveRestoreSeekMs(1_000L, 5_000L, true));
    }

    @Test
    public void resolveRestoreSeekMsAcceptsExactlyTenSecondsAndBeyond() {
        assertEquals(DURATION - 10_000L,
                PlayerActivity.resolveRestoreSeekMs(DURATION - 10_000L, DURATION, true));
        assertEquals(DURATION - 10_001L,
                PlayerActivity.resolveRestoreSeekMs(DURATION - 10_001L, DURATION, true));
        assertEquals(60_000L, PlayerActivity.resolveRestoreSeekMs(60_000L, DURATION, true));
    }

    @Test
    public void resolveRestoreSeekMsRejectsCidMismatch() {
        assertEquals(-1L, PlayerActivity.resolveRestoreSeekMs(60_000L, DURATION, false));
        assertEquals(-1L, PlayerActivity.resolveRestoreSeekMs(60_000L, DURATION, false));
        // 匹配时正常返回（对照组，避免 cidMatch 恒真误判）。
        assertEquals(60_000L, PlayerActivity.resolveRestoreSeekMs(60_000L, DURATION, true));
    }

    @Test
    public void intentArmWithCidConsumesSnapshotExactlyOnce() {
        PlayerActivity.LineSwitchIntent intent = new PlayerActivity.LineSwitchIntent();
        assertNull(intent.consumeSnapshot()); // 未 arm
        intent.arm(4242L, 180_000L);
        assertTrue(intent.isArmed());
        PlayerActivity.LineSwitchIntent.Snapshot snap = intent.consumeSnapshot();
        assertNotNull(snap);
        assertEquals(4242L, snap.cid);
        assertEquals(180_000L, snap.position);
        assertNull(intent.consumeSnapshot()); // 第二次恒 null：不重复 seek
        assertFalse(intent.isArmed());
    }

    @Test
    public void intentInvalidateAdvancesGenerationAndBlocksConsume() {
        PlayerActivity.LineSwitchIntent intent = new PlayerActivity.LineSwitchIntent();
        intent.arm(4242L, 180_000L);
        int genAfterArm = intent.generation();
        intent.invalidate();
        assertTrue(intent.generation() > genAfterArm);
        assertNull(intent.consumeSnapshot());
        assertEquals(-1L, intent.consume());
        // 失效后可重新 arm（下一次触发独立）。
        intent.arm(4242L, 90_000L);
        PlayerActivity.LineSwitchIntent.Snapshot snap = intent.consumeSnapshot();
        assertNotNull(snap);
        assertEquals(90_000L, snap.position);
    }

    @Test
    public void intentLegacyArmConsumeStillWorks() {
        // 线路既有单测口径：arm(pos) + consume() 单次、负位置钳制 0。
        PlayerActivity.LineSwitchIntent intent = new PlayerActivity.LineSwitchIntent();
        intent.arm(-50L);
        assertEquals(0L, intent.consume());
        assertEquals(-1L, intent.consume());
        intent.arm(600_000L);
        assertEquals(600_000L, intent.consume());
    }

    @Test
    public void intentArmClampsNegativePositionWithCid() {
        PlayerActivity.LineSwitchIntent intent = new PlayerActivity.LineSwitchIntent();
        intent.arm(7L, -10L);
        PlayerActivity.LineSwitchIntent.Snapshot snap = intent.consumeSnapshot();
        assertNotNull(snap);
        assertEquals(7L, snap.cid);
        assertEquals(0L, snap.position);
    }

    // ---- 接线断言（辅助证据）：arm 点、统一消费点与失效收口存在 ----

    private static String readPlayerActivity() throws Exception {
        File dir = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        for (int depth = 0; depth < 10 && dir != null; depth++, dir = dir.getParentFile()) {
            File candidate = new File(dir,
                    "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
            if (candidate.isFile()) {
                return new String(Files.readAllBytes(candidate.toPath()),
                        StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError("PlayerActivity.java not found from "
                + System.getProperty("user.dir"));
    }

    @Test
    public void wiringArmsOnStallDecoderAndManualRestart() throws Exception {
        String src = readPlayerActivity();
        // 停滞：备用线 prepare 前与 refetch 前各 arm 一次（取 tick 位置）。
        assertTrue(src.contains("armReprepareRestore(pos); // 备用线 prepare 前保存当前播放头"));
        assertTrue(src.contains("armReprepareRestore(pos); // refetch 前保存播放头"));
        // 解码降级：预算内派发前 arm（4003 与 1004 共用同一入口）。
        assertTrue(src.contains("armReprepareRestore();\n        Format failedFormat"));
        // 手动切档：restartPlayback 同 cid / 同集分支 arm，线路分支不重复 arm。
        assertTrue(src.contains("armReprepareRestore(); // 手动切档：同 cid 保位"));
        assertTrue(src.contains("armReprepareRestore(); // 手动切档：同集保位"));
    }

    @Test
    public void wiringConsumesOnceInBothPrepareMethodsAndDefersOnReady() throws Exception {
        String src = readPlayerActivity();
        assertEquals(2, countOccurrences(src, "consumeRestoreSeekAfterPrepare();"));
        assertTrue(src.contains("applyReprepareRestoreSeekIfNeeded();\n"
                + "                    applyResumeSeekIfNeeded();"));
        // prepare early-return 均作废防悬挂。
        assertTrue(src.contains("invalidateRestoreIntents(); // early-return：无 prepare 可消费"));
    }

    @Test
    public void wiringInvalidatesOnEpisodeSwitchNewIntentAndError() throws Exception {
        String src = readPlayerActivity();
        assertEquals(3, countOccurrences(src, "restartSuppressRestoreArm = true;"));
        assertTrue(src.contains("private void showError(String message) {\n"
                + "        // 所有错误页终态：线路切换意图作废"));
        assertTrue(src.contains("invalidateRestoreIntents();\n        lineSwitchRestartPending = false;"));
    }

    // ---- reviewer-13 整改：立即 seek 清 stash / cid 回退 / 切季收口 / 互斥 ----

    /** 截取签名所在顶层方法体（至下一个 4 空格缩进的 private 方法），断言按序而非仅含。 */
    private static String extractMethod(String src, String signature) {
        int start = src.indexOf(signature);
        assertTrue("method not found: " + signature, start >= 0);
        int end = src.indexOf("\n    private ", start + signature.length());
        assertTrue("method end not found for: " + signature, end > start);
        return src.substring(start, end);
    }

    @Test
    public void consumeImmediateSeekClearsStashAndSuppressesResume() throws Exception {
        String method = extractMethod(readPlayerActivity(),
                "private void consumeRestoreSeekAfterPrepare() {");
        int clearMs = method.indexOf("pendingRestoreSeekMs = -1L;");
        int clearCid = method.indexOf("pendingRestoreCid = -1L;");
        int seek = method.indexOf("player.seekTo(target);");
        int resumeSuppress = method.indexOf("resumeSeekApplied = true;");
        int stash = method.indexOf("pendingRestoreSeekMs = snap.position;");
        assertTrue("clear of pendingRestoreSeekMs must precede immediate seek",
                clearMs >= 0 && seek > clearMs);
        assertTrue("clear of pendingRestoreCid must precede immediate seek",
                clearCid >= 0 && seek > clearCid);
        assertTrue("immediate seek must suppress initial resume (resumeSeekApplied)",
                resumeSuppress > seek && resumeSuppress < method.indexOf("return;", seek));
        assertTrue("READY stash must only be written after the immediate-seek branch",
                stash > seek);
        assertTrue("unknown-duration stash must be gated on duration <= 0",
                Pattern.compile("if \\(duration <= 0\\) \\{\\s*pendingRestoreSeekMs = snap\\.position;",
                        Pattern.DOTALL).matcher(method).find());
        // 线路消费时另一意图失效：从线路消费后不得残留 reprepare arm。
        assertTrue("line consumption must invalidate the reprepare intent",
                method.indexOf("pendingReprepareRestore.invalidate();") >= 0
                        && method.indexOf("pendingReprepareRestore.invalidate();") < seek);
        // READY 兜底在 stash 已清（<=0）时惰性返回：清 stash + 守卫 ⇒ 不二次 seek。
        String ready = extractMethod(readPlayerActivity(),
                "private void applyReprepareRestoreSeekIfNeeded() {");
        assertTrue("READY fallback must bail out when stash was cleared",
                Pattern.compile("if \\(pendingRestoreSeekMs <= 0 \\|\\| player == null\\) \\{\\s*return;",
                        Pattern.DOTALL).matcher(ready).find());
        // 状态机对照：清 stash 的前提是意图单次消费——第二次消费恒 null。
        PlayerActivity.LineSwitchIntent line = new PlayerActivity.LineSwitchIntent();
        line.arm(4242L, 180_000L);
        assertNotNull(line.consumeSnapshot());
        assertNull(line.consumeSnapshot());
    }

    @Test
    public void consumeFallsBackToReprepareWhenLineCidMismatches() throws Exception {
        String method = extractMethod(readPlayerActivity(),
                "private void consumeRestoreSeekAfterPrepare() {");
        // 线路 cid 不匹配时不得直接 return：必须先尝试重 prepare 意图。
        assertFalse("line cid mismatch must not return before trying reprepare intent",
                Pattern.compile("pendingLineSwitch\\.consumeSnapshot\\(\\);\\s*"
                        + "if \\(snap == null \\|\\| !restoreIdentityMatches\\(snap\\.cid\\)\\) \\{\\s*return;",
                        Pattern.DOTALL).matcher(method).find());
        assertTrue("fallback to reprepare intent on line null/mismatch",
                Pattern.compile("if \\(!fromLine \\|\\| !restoreIdentityMatches\\(snap\\.cid\\)\\) \\{\\s*"
                        + "//[^\\n]*\\n\\s*//[^\\n]*\\n\\s*snap = pendingReprepareRestore\\.consumeSnapshot\\(\\);",
                        Pattern.DOTALL).matcher(method).find());
        // 回退后仍有最终 cid 守卫（不匹配的 reprepare 意图同样不 seek）。
        assertTrue("final cid guard must remain after fallback",
                Pattern.compile("snap = pendingReprepareRestore\\.consumeSnapshot\\(\\);[\\s\\S]*?"
                        + "if \\(snap == null \\|\\| !restoreIdentityMatches\\(snap\\.cid\\)\\) \\{\\s*return;",
                        Pattern.DOTALL).matcher(method).find());
        // 状态机对照：先消费并丢弃错 cid 线路快照，再消费同 cid 重 prepare 快照。
        PlayerActivity.LineSwitchIntent line = new PlayerActivity.LineSwitchIntent();
        PlayerActivity.LineSwitchIntent reprepare = new PlayerActivity.LineSwitchIntent();
        line.arm(9999L, 120_000L);
        reprepare.arm(4242L, 180_000L);
        PlayerActivity.LineSwitchIntent.Snapshot lineSnap = line.consumeSnapshot();
        assertNotNull(lineSnap);
        assertEquals(9999L, lineSnap.cid);
        PlayerActivity.LineSwitchIntent.Snapshot fallback = reprepare.consumeSnapshot();
        assertNotNull(fallback);
        assertEquals(4242L, fallback.cid);
        assertEquals(180_000L, fallback.position);
    }

    @Test
    public void switchToSeasonInvalidatesIntentsAndResetsLineFlag() throws Exception {
        String method = extractMethod(readPlayerActivity(),
                "private void switchToSeason(final long newSeasonId) {");
        int sameSeason = method.indexOf("if (newSeasonId == seasonId)");
        int firstInvalidate = method.indexOf("invalidateRestoreIntents();");
        int firstReset = method.indexOf("lineSwitchRestartPending = false;");
        int fetch = method.indexOf("BiliClient.fetchPgcSeasonDetail(newSeasonId");
        int startPgc = method.indexOf("startPgcFlow();");
        assertTrue("same-season no-op must not wipe a live restore intent",
                sameSeason >= 0 && firstInvalidate > sameSeason);
        assertTrue("switchToSeason entry must invalidate before fetching new season",
                firstInvalidate >= 0 && firstInvalidate < fetch);
        assertTrue("switchToSeason entry must reset lineSwitchRestartPending before fetch",
                firstReset >= 0 && firstReset < fetch);
        // 首集落地前第二收口：invalidate 与复位各出现两次，且第二次在 startPgcFlow 之前。
        assertEquals(2, countOccurrences(method, "invalidateRestoreIntents();"));
        assertEquals(2, countOccurrences(method, "lineSwitchRestartPending = false;"));
        int secondInvalidate = method.indexOf("invalidateRestoreIntents();", firstInvalidate + 1);
        int secondReset = method.indexOf("lineSwitchRestartPending = false;", firstReset + 1);
        assertTrue("first-episode landing must invalidate before startPgcFlow",
                secondInvalidate > firstInvalidate && secondInvalidate < startPgc);
        assertTrue("first-episode landing must reset line flag before startPgcFlow",
                secondReset > firstReset && secondReset < startPgc);
    }

    @Test
    public void lineAndReprepareIntentsAreMutuallyExclusive() throws Exception {
        String handle = extractMethod(readPlayerActivity(),
                "private void handleLineChanged(int line) {");
        int invalidate = handle.indexOf("invalidateRestoreIntents();", handle.indexOf("showHint"));
        int arm = handle.indexOf("pendingLineSwitch.arm(");
        int mark = handle.indexOf("lineSwitchRestartPending = true;");
        assertTrue("VOD handleLineChanged must invalidate reprepare/stash before arming line",
                invalidate >= 0 && arm > invalidate && mark > arm);
        String restart = extractMethod(readPlayerActivity(),
                "private void restartPlayback() {");
        // 线路分支：保留线路意图（不 invalidate 线路），仅作废重 prepare + READY 暂存。
        Matcher elseMatcher = Pattern.compile(
                "if \\(!fromLineSwitch\\) \\{\\s*invalidateRestoreIntents\\(\\);\\s*\\} else \\{([\\s\\S]*?)\\n        \\}",
                Pattern.DOTALL).matcher(restart);
        assertTrue("restartPlayback must have a line-switch else branch", elseMatcher.find());
        String elseBody = elseMatcher.group(1);
        assertTrue("line branch must invalidate reprepare intent",
                elseBody.contains("pendingReprepareRestore.invalidate();"));
        assertTrue("line branch must clear READY stash",
                elseBody.contains("pendingRestoreSeekMs = -1L;")
                        && elseBody.contains("pendingRestoreCid = -1L;"));
        assertFalse("line branch must not invalidate the line intent it preserves",
                elseBody.contains("pendingLineSwitch.invalidate();"));
        // 状态机对照：reprepare 被 invalidate 后仅线路意图可消费。
        PlayerActivity.LineSwitchIntent reprepare = new PlayerActivity.LineSwitchIntent();
        PlayerActivity.LineSwitchIntent line = new PlayerActivity.LineSwitchIntent();
        reprepare.arm(4242L, 90_000L);
        reprepare.invalidate();
        line.arm(4242L, 180_000L);
        assertNull(reprepare.consumeSnapshot());
        PlayerActivity.LineSwitchIntent.Snapshot snap = line.consumeSnapshot();
        assertNotNull(snap);
        assertEquals(180_000L, snap.position);
    }

    private static int countOccurrences(String haystack, String needle) {
        int count = 0;
        int idx = 0;
        while ((idx = haystack.indexOf(needle, idx)) >= 0) {
            count++;
            idx += needle.length();
        }
        return count;
    }
}
