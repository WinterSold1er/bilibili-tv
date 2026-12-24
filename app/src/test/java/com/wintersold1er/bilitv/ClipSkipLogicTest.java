package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.Gson;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 907 ClipSkipLogic 单测（JVM 纯逻辑）：sanitize、生效条件、OP/ED 区间 seek
 * 与一次消费、预警窗一次、done toast 抑制、start==0 初位置门控、Gson 解析。
 * start/end 单位秒。
 */
public class ClipSkipLogicTest {

    private static Models.ClipPoint point(int type, int start, int end) {
        Models.ClipPoint p = new Models.ClipPoint();
        p.clip_type = type;
        p.start = start;
        p.end = end;
        p.tv_toast = "即将跳过";
        p.tv_toast_done = "已跳过";
        p.toastText = "即将跳过片头";
        return p;
    }

    private static Models.Clip clip(boolean serverSwitch, Models.ClipPoint... points) {
        Models.Clip c = new Models.Clip();
        c.serverSwitch = serverSwitch;
        c.clip_list_info = new ArrayList<>(Arrays.asList(points));
        return c;
    }

    @Test
    public void sanitizeDropsInvalidAndUnknownTypesAndSortsDedupes() {
        List<Models.ClipPoint> in = new ArrayList<>(Arrays.asList(
                point(2, 1000, 1100),
                point(1, 458, 549),
                point(1, 458, 549),          // 重复
                point(3, 10, 20),            // 未知类型
                point(0, 10, 20),            // 未知类型
                point(1, -1, 20),            // 负 start
                point(1, 20, 20),            // end<=start
                point(1, 30, 20),            // end<start
                null));
        List<Models.ClipPoint> out = ClipSkipLogic.sanitize(in);
        assertEquals(2, out.size());
        assertEquals(458, out.get(0).start);
        assertEquals(1000, out.get(1).start);
        // 输入不被修改
        assertEquals(9, in.size());
        assertTrue(ClipSkipLogic.sanitize(null).isEmpty());
        assertTrue(ClipSkipLogic.sanitize(new ArrayList<Models.ClipPoint>()).isEmpty());
    }

    @Test
    public void gsonParsingSwitchMissingDefaultsFalseAndListMissingNull() {
        Gson gson = new Gson();
        Models.Clip c = gson.fromJson("{}", Models.Clip.class);
        assertNotNull(c);
        assertFalse(c.serverSwitch);
        assertNull(c.clip_list_info);
        assertFalse(ClipSkipLogic.isAvailable(c));

        Models.Clip c2 = gson.fromJson(
                "{\"switch\":true,\"clip_list_info\":["
                        + "{\"start\":458,\"end\":549,\"clip_type\":1,"
                        + "\"clipType\":\"CLIP_TYPE_OP\",\"toastText\":\"即将跳过片头\","
                        + "\"tv_toast\":\"即将跳过\",\"tv_toast_done\":\"已跳过\"}]}",
                Models.Clip.class);
        assertTrue(c2.serverSwitch);
        assertEquals(1, c2.clip_list_info.size());
        assertEquals(458, c2.clip_list_info.get(0).start);
        assertEquals(549, c2.clip_list_info.get(0).end);
        assertEquals(1, c2.clip_list_info.get(0).clip_type);
        assertEquals("CLIP_TYPE_OP", c2.clip_list_info.get(0).clipType);
        assertEquals("即将跳过", c2.clip_list_info.get(0).tv_toast);
        assertEquals("已跳过", c2.clip_list_info.get(0).tv_toast_done);
        assertTrue(ClipSkipLogic.isAvailable(c2));

        Models.PlayurlData data = gson.fromJson(
                "{\"quality\":80,\"clip\":{\"switch\":false}}", Models.PlayurlData.class);
        assertNotNull(data.clip);
        assertFalse(data.clip.serverSwitch);
        // 无 clip 键 → null
        assertNull(gson.fromJson("{\"quality\":80}", Models.PlayurlData.class).clip);
    }

    @Test
    public void effectivenessRequiresPrefServerSwitchAndNonEmpty() {
        Models.Clip ok = clip(true, point(1, 10, 20));
        assertTrue(ClipSkipLogic.isEffective(true, ok));
        assertFalse(ClipSkipLogic.isEffective(false, ok));
        assertFalse(ClipSkipLogic.isEffective(true, clip(false, point(1, 10, 20))));
        assertFalse(ClipSkipLogic.isEffective(true, null));
        assertFalse(ClipSkipLogic.isEffective(true, clip(true)));
        Models.Clip nullList = new Models.Clip();
        nullList.serverSwitch = true;
        assertFalse(ClipSkipLogic.isEffective(true, nullList));
        // 列表全非法 → sanitize 空 → 不生效
        assertFalse(ClipSkipLogic.isEffective(true, clip(true, point(3, 10, 20))));
    }

    @Test
    public void opSeekAtStartBoundaryAndConsumedOnce() {
        ClipSkipLogic.Tracker t = new ClipSkipLogic.Tracker(clip(true, point(1, 458, 549)));
        ClipSkipLogic.TickResult r = t.tick(458, true, true, 2000);
        assertEquals(ClipSkipLogic.TickResult.Kind.SEEK, r.kind);
        assertEquals(549000L, r.seekToMs);
        assertEquals("已跳过", r.toastText);
        // 一次性消费：同区间再次 tick 不再 seek
        assertEquals(ClipSkipLogic.TickResult.Kind.NONE,
                t.tick(460, true, true, 2000).kind);
        assertEquals(ClipSkipLogic.TickResult.Kind.NONE,
                t.tick(548, true, true, 2000).kind);
    }

    @Test
    public void jumpIntoIntervalSeeksAndBeforeIntervalWarnsOnce() {
        ClipSkipLogic.Tracker t = new ClipSkipLogic.Tracker(clip(true, point(1, 458, 549)));
        // 跳变落区间（pos 直接 >=start）仍 seek
        assertEquals(ClipSkipLogic.TickResult.Kind.SEEK, t.tick(500, true, false, 0).kind);

        ClipSkipLogic.Tracker t2 = new ClipSkipLogic.Tracker(clip(true, point(1, 458, 549)));
        // [453,458) 预警窗：首 tick 弹 tv_toast，次 tick 不再弹
        ClipSkipLogic.TickResult w = t2.tick(453, true, false, 0);
        assertEquals(ClipSkipLogic.TickResult.Kind.WARN, w.kind);
        assertEquals("即将跳过", w.toastText);
        assertEquals(ClipSkipLogic.TickResult.Kind.NONE, t2.tick(454, true, false, 0).kind);
        assertEquals(ClipSkipLogic.TickResult.Kind.NONE, t2.tick(457, true, false, 0).kind);
        // 窗口外不预警
        assertEquals(ClipSkipLogic.TickResult.Kind.NONE, t2.tick(452, true, false, 0).kind);
        // 预警不消费 seek：到达 start 仍跳过
        assertEquals(ClipSkipLogic.TickResult.Kind.SEEK, t2.tick(458, true, false, 0).kind);
    }

    @Test
    public void edSeekAndDoneToastSuppressionWhenEndReachesDuration() {
        ClipSkipLogic.Tracker t = new ClipSkipLogic.Tracker(clip(true, point(2, 1000, 1100)));
        ClipSkipLogic.TickResult r = t.tick(1005, true, true, 1100);
        assertEquals(ClipSkipLogic.TickResult.Kind.SEEK, r.kind);
        assertEquals(1100000L, r.seekToMs);
        // ED 且 end>=durationSec → done toast 抑制
        assertNull(r.toastText);

        ClipSkipLogic.Tracker t2 = new ClipSkipLogic.Tracker(clip(true, point(2, 1000, 1100)));
        // end < duration → done toast 保留
        assertEquals("已跳过", t2.tick(1005, true, true, 1200).toastText);

        ClipSkipLogic.Tracker t3 = new ClipSkipLogic.Tracker(clip(true, point(2, 1000, 1100)));
        // 时长未知 → 不抑制
        assertEquals("已跳过", t3.tick(1005, true, false, 0).toastText);

        // OP end>=duration 不抑制（仅 ED）
        ClipSkipLogic.Tracker t4 = new ClipSkipLogic.Tracker(clip(true, point(1, 0, 30)));
        assertEquals("已跳过", t4.tick(10, true, true, 30).toastText);
    }

    @Test
    public void disabledPrefOrServerSwitchOrEmptyDoesNothing() {
        ClipSkipLogic.Tracker off = new ClipSkipLogic.Tracker(clip(true, point(1, 10, 20)));
        assertEquals(ClipSkipLogic.TickResult.Kind.NONE, off.tick(15, false, true, 100).kind);
        assertEquals(ClipSkipLogic.TickResult.Kind.NONE, off.tick(7, false, true, 100).kind);
        // 偏好关时不消费：重新开后仍可 seek
        assertEquals(ClipSkipLogic.TickResult.Kind.SEEK, off.tick(15, true, true, 100).kind);

        ClipSkipLogic.Tracker serverOff = new ClipSkipLogic.Tracker(clip(false, point(1, 10, 20)));
        assertEquals(ClipSkipLogic.TickResult.Kind.NONE, serverOff.tick(15, true, true, 100).kind);
        assertEquals(ClipSkipLogic.TickResult.Kind.NONE, serverOff.tick(7, true, true, 100).kind);

        ClipSkipLogic.Tracker empty = new ClipSkipLogic.Tracker(null);
        assertEquals(ClipSkipLogic.TickResult.Kind.NONE, empty.tick(15, true, true, 100).kind);
        ClipSkipLogic.Tracker invalid = new ClipSkipLogic.Tracker(clip(true, point(9, 10, 20)));
        assertEquals(ClipSkipLogic.TickResult.Kind.NONE, invalid.tick(15, true, true, 100).kind);
    }

    @Test
    public void initialSeekOnlyForOpStartZeroWithoutRestoreIntent() {
        Models.Clip c = clip(true, point(1, 0, 30), point(2, 1000, 1100));
        assertEquals(30000L, ClipSkipLogic.initialSeekMs(c, true, false));
        // 有恢复意图 → 让位于恢复 seek，依赖 tick
        assertEquals(-1L, ClipSkipLogic.initialSeekMs(c, true, true));
        // 偏好关 / switch 关 / 无 start==0 OP → -1
        assertEquals(-1L, ClipSkipLogic.initialSeekMs(c, false, false));
        assertEquals(-1L, ClipSkipLogic.initialSeekMs(clip(false, point(1, 0, 30)), true, false));
        assertEquals(-1L, ClipSkipLogic.initialSeekMs(clip(true, point(1, 10, 30)), true, false));
        assertEquals(-1L, ClipSkipLogic.initialSeekMs(clip(true, point(2, 0, 30)), true, false));
        assertEquals(-1L, ClipSkipLogic.initialSeekMs(null, true, false));
    }

    @Test
    public void cacheKeyDistinguishesTypeObjectAndCid() {
        assertEquals("1|123|456", ClipSkipLogic.cacheKey(1, 123, 456));
        assertEquals("2|789|456", ClipSkipLogic.cacheKey(2, 789, 456));
        assertFalse(ClipSkipLogic.cacheKey(1, 123, 456)
                .equals(ClipSkipLogic.cacheKey(2, 123, 456)));
    }

    @Test
    public void warnLowerBoundAllowsNegativeWindowStartForEarlyClip() {
        // D6：start=3 时预警窗下界 start-5=-2，pos=0 仍在窗内须预警（不得截断为 0）
        ClipSkipLogic.Tracker t = new ClipSkipLogic.Tracker(clip(true, point(1, 3, 20)));
        ClipSkipLogic.TickResult r = t.tick(0, true, false, 0);
        assertEquals(ClipSkipLogic.TickResult.Kind.WARN, r.kind);
        assertEquals("即将跳过", r.toastText);
        assertEquals(ClipSkipLogic.TickResult.Kind.NONE, t.tick(1, true, false, 0).kind);
        // pos<0 不预警（tick 守卫）
        ClipSkipLogic.Tracker t2 = new ClipSkipLogic.Tracker(clip(true, point(1, 3, 20)));
        assertEquals(ClipSkipLogic.TickResult.Kind.NONE, t2.tick(-1, true, false, 0).kind);
    }

    @Test
    public void emptyTvToastStillCountsAsWarnedOnce() {
        // D6：tv_toast 为空时官方不弹但仍记为已预警一次——窗内重复 tick 不再判定，
        // 且预警不消费 seek（到达 start 仍跳过）
        Models.ClipPoint p = point(1, 458, 549);
        p.tv_toast = "";
        ClipSkipLogic.Tracker t = new ClipSkipLogic.Tracker(clip(true, p));
        assertEquals(ClipSkipLogic.TickResult.Kind.NONE, t.tick(455, true, false, 0).kind);
        assertEquals(ClipSkipLogic.TickResult.Kind.NONE, t.tick(456, true, false, 0).kind);
        assertEquals(ClipSkipLogic.TickResult.Kind.SEEK, t.tick(458, true, false, 0).kind);

        Models.ClipPoint pNull = point(1, 458, 549);
        pNull.tv_toast = null;
        ClipSkipLogic.Tracker t2 = new ClipSkipLogic.Tracker(clip(true, pNull));
        assertEquals(ClipSkipLogic.TickResult.Kind.NONE, t2.tick(455, true, false, 0).kind);
        assertEquals(ClipSkipLogic.TickResult.Kind.SEEK, t2.tick(458, true, false, 0).kind);
    }

    @Test
    public void prefOffToOnRecoversWarnAndSeek() {
        // D6：偏好关时 tick 不消费预警/跳过；重新开后预警可恢复、seek 可恢复
        ClipSkipLogic.Tracker t = new ClipSkipLogic.Tracker(clip(true, point(1, 458, 549)));
        assertEquals(ClipSkipLogic.TickResult.Kind.NONE, t.tick(455, false, false, 0).kind);
        assertEquals(ClipSkipLogic.TickResult.Kind.NONE, t.tick(458, false, false, 0).kind);
        ClipSkipLogic.TickResult w = t.tick(455, true, false, 0);
        assertEquals(ClipSkipLogic.TickResult.Kind.WARN, w.kind);
        assertEquals("即将跳过", w.toastText);
        assertEquals(ClipSkipLogic.TickResult.Kind.SEEK, t.tick(458, true, false, 0).kind);
    }

    @Test
    public void deferClipCheckCoversPendingRestoreAndUnconsumedResume() {
        // D5 来源一：pendingRestoreSeekMs>0（待 READY 落地）暂缓；<=0 不暂缓
        assertTrue(ClipSkipLogic.shouldDeferClipCheck(60_000L, 0L, false));
        assertTrue(ClipSkipLogic.shouldDeferClipCheck(1L, 0L, true));
        assertFalse(ClipSkipLogic.shouldDeferClipCheck(0L, 0L, false));
        assertFalse(ClipSkipLogic.shouldDeferClipCheck(-1L, 0L, false));
        // D5 来源二：初始续播未消费（resumePositionMs>0 && !resumeSeekApplied）暂缓，
        // 时长未知时 pos 仍在 0 不得消费 OP；已消费（标志置位，毫秒值或残留）不暂缓
        assertTrue(ClipSkipLogic.shouldDeferClipCheck(0L, 120_000L, false));
        assertTrue(ClipSkipLogic.shouldDeferClipCheck(0L, 1L, false));
        assertFalse(ClipSkipLogic.shouldDeferClipCheck(0L, 120_000L, true));
        assertFalse(ClipSkipLogic.shouldDeferClipCheck(0L, 0L, false));
        assertFalse(ClipSkipLogic.shouldDeferClipCheck(-1L, 0L, true));
        // 两来源任一未消费即暂缓；均消费/清零才恢复
        assertTrue(ClipSkipLogic.shouldDeferClipCheck(60_000L, 120_000L, true));
        assertFalse(ClipSkipLogic.shouldDeferClipCheck(0L, 120_000L, true));
    }

    @Test
    public void clipFetchGateDedupesInFlightAndTerminalButAllowsRetryAfterFail() {
        // D1：同键在途不重复发起；终结（complete：缺失/无 clip）后不重拉；
        // token 一次性：终结后重复 complete/fail 同 token 均拒绝
        ClipSkipLogic.ClipFetchGate g = new ClipSkipLogic.ClipFetchGate();
        String key = ClipSkipLogic.cacheKey(2, 276902L, 12345L);
        String token = g.begin(key);
        assertNotNull(token);
        assertTrue(g.isInFlight(key));
        assertFalse(g.isDone(key));
        assertNull("in-flight duplicate must be rejected", g.begin(key));
        assertTrue(g.complete(key, token));
        assertTrue(g.isDone(key));
        assertFalse(g.isInFlight(key));
        assertNull("terminal key must not refetch", g.begin(key));
        assertFalse("used token must not complete twice", g.complete(key, token));
        assertFalse("used token must not fail after terminal", g.fail(key, token));
        assertNull("invalid key must not begin", g.begin(null));
        assertNull("empty key must not begin", g.begin(""));
        assertFalse(g.complete(null, token));
        assertFalse(g.fail("", token));

        // 非终结失败：清在途但允许重试（cid 回填/回退兜底），每次 begin 新 token
        ClipSkipLogic.ClipFetchGate g2 = new ClipSkipLogic.ClipFetchGate();
        String t1 = g2.begin(key);
        assertNotNull(t1);
        assertTrue(g2.fail(key, t1));
        assertFalse(g2.isInFlight(key));
        assertFalse(g2.isDone(key));
        String t2 = g2.begin(key);
        assertNotNull("after transient fail, retry must be allowed", t2);
        assertFalse("new begin must issue a fresh token", t1.equals(t2));
        assertTrue(g2.fail(key, t2));
        assertNotNull(g2.begin(key));

        // 缓存命中记终结：同键不重拉；覆盖在途记录使旧 token 失效
        ClipSkipLogic.ClipFetchGate g3 = new ClipSkipLogic.ClipFetchGate();
        g3.markCached(key);
        assertTrue(g3.isDone(key));
        assertNull(g3.begin(key));
        ClipSkipLogic.ClipFetchGate g4 = new ClipSkipLogic.ClipFetchGate();
        String stale = g4.begin(key);
        g4.markCached(key);
        assertFalse("markCached must invalidate the in-flight token",
                g4.complete(key, stale));
        assertNull(g4.begin(key));
    }

    @Test
    public void clipFetchGateDifferentKeysDoNotBlockEachOther() {
        // per-key：X 在途不挡 Y；X 终结不挡 Y 在途/后续拉取；新键 Z 亦可发起
        ClipSkipLogic.ClipFetchGate g = new ClipSkipLogic.ClipFetchGate();
        String keyX = ClipSkipLogic.cacheKey(2, 276902L, 111L);
        String keyY = ClipSkipLogic.cacheKey(2, 276902L, 222L);
        String keyZ = ClipSkipLogic.cacheKey(1, 276902L, 111L);
        String tokenX = g.begin(keyX);
        assertNotNull(tokenX);
        String tokenY = g.begin(keyY);
        assertNotNull("key Y must begin while key X is in flight", tokenY);
        assertFalse("each fetch must get a distinct token", tokenX.equals(tokenY));
        assertTrue(g.isInFlight(keyX));
        assertTrue(g.isInFlight(keyY));
        assertNull(g.begin(keyX));
        assertNull(g.begin(keyY));
        // X 终结后 Y 仍在途且可终结；X 不可重拉，Z 不受 X/Y 状态影响
        assertTrue(g.complete(keyX, tokenX));
        assertTrue(g.isDone(keyX));
        assertTrue("X terminal must not clear Y in-flight", g.isInFlight(keyY));
        assertFalse(g.isDone(keyY));
        assertNull(g.begin(keyX));
        assertTrue(g.complete(keyY, tokenY));
        assertNotNull("new key must begin after X/Y terminal", g.begin(keyZ));
        // 终结态单键 reset 只放行该键，其它键终结态保留
        g.reset(keyX);
        assertFalse(g.isDone(keyX));
        assertNotNull("reset(key) must allow that key to refetch", g.begin(keyX));
        assertTrue("reset(key) must not clear other keys", g.isDone(keyY));
    }

    @Test
    public void clipFetchGateStaleFailAfterResetDoesNotClearNewFetch() {
        // 切档复位后同键重新 begin：旧拉取迟到 fail 必须被 token 判据丢弃，
        // 不清新拉取的在途态；新拉取 success 的 complete 随即生效
        ClipSkipLogic.ClipFetchGate g = new ClipSkipLogic.ClipFetchGate();
        String key = ClipSkipLogic.cacheKey(2, 276902L, 12345L);
        String oldToken = g.begin(key);
        assertNotNull(oldToken);
        g.resetAll(); // resetClipState 复位
        String newToken = g.begin(key);
        assertNotNull(newToken);
        assertFalse("new begin after reset must issue a fresh token",
                oldToken.equals(newToken));
        assertFalse("stale fail must be discarded", g.fail(key, oldToken));
        assertTrue("stale fail must not clear the new fetch", g.isInFlight(key));
        assertFalse(g.isDone(key));
        assertTrue("new fetch complete must take effect", g.complete(key, newToken));
        assertTrue(g.isDone(key));

        // 单键 reset 同口径：reset(key) 后旧 fail 丢弃、新 complete 生效
        ClipSkipLogic.ClipFetchGate g2 = new ClipSkipLogic.ClipFetchGate();
        String old2 = g2.begin(key);
        g2.reset(key);
        String new2 = g2.begin(key);
        assertNotNull(new2);
        assertFalse(g2.fail(key, old2));
        assertTrue(g2.isInFlight(key));
        assertTrue(g2.complete(key, new2));
    }

    @Test
    public void clipFetchGateStaleSuccessTokenAfterResetIsDiscarded() {
        // 复位/重拉后旧拉取迟到 success：旧 token complete 被丢弃，不误判终结、
        // 不清新拉取在途态；仅当前 token 的 complete 生效
        ClipSkipLogic.ClipFetchGate g = new ClipSkipLogic.ClipFetchGate();
        String key = ClipSkipLogic.cacheKey(2, 276902L, 12345L);
        String oldToken = g.begin(key);
        g.resetAll();
        String newToken = g.begin(key);
        assertNotNull(newToken);
        assertFalse("stale success must be discarded", g.complete(key, oldToken));
        assertFalse("stale success must not mark the key terminal", g.isDone(key));
        assertTrue("stale success must not clear the new fetch", g.isInFlight(key));
        assertTrue(g.complete(key, newToken));
        assertTrue(g.isDone(key));

        // 无重拉时复位后旧 token 同样失效（无记录可匹配）
        ClipSkipLogic.ClipFetchGate g2 = new ClipSkipLogic.ClipFetchGate();
        String only = g2.begin(key);
        g2.resetAll();
        assertFalse(g2.complete(key, only));
        assertFalse(g2.fail(key, only));
        assertFalse(g2.isInFlight(key));
        assertNotNull("after resetAll the key must be fetchable again", g2.begin(key));
    }

    @Test
    public void doneToastUsesTvToastDoneNeverToastText() {
        Models.ClipPoint p = point(1, 10, 20);
        p.tv_toast_done = null;
        assertNull(ClipSkipLogic.doneToastText(p, true, 100));
        p.tv_toast_done = "";
        assertNull(ClipSkipLogic.doneToastText(p, true, 100));
        // toastText 非空也不得作为 done 提示来源
        assertNull(ClipSkipLogic.doneToastText(p, true, 100));
    }

    // ------------------------------------------------ D1/D2/D5 接线断言（源码级）

    private static String playerActivitySource() throws Exception {
        java.io.File dir = new java.io.File(
                System.getProperty("user.dir", ".")).getAbsoluteFile();
        for (int depth = 0; depth < 10 && dir != null; depth++, dir = dir.getParentFile()) {
            java.io.File candidate = new java.io.File(dir,
                    "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
            if (candidate.isFile()) {
                return new String(java.nio.file.Files.readAllBytes(candidate.toPath()),
                        java.nio.charset.StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError("Cannot locate PlayerActivity.java");
    }

    private static String methodBody(String src, String signature) {
        int start = src.indexOf(signature);
        assertTrue("method missing: " + signature, start >= 0);
        int end = src.indexOf("\n    /**", start + 1);
        assertTrue("method end missing: " + signature, end > start);
        return src.substring(start, end);
    }

    @Test
    public void pgcCidBackfillTriggersClipFetch() throws Exception {
        // D1：schedulePgcEpisodeFetch 回填 currentCid 两处（主列表/花絮）均补拉 clip，
        // 而非仅 requestPgcPlaybackUrl 的 cid 就绪分支
        String src = playerActivitySource();
        String fetch = methodBody(src, "private void schedulePgcEpisodeFetch()");
        int backfillCount = countOccurrences(fetch, "maybeFetchPgcClipBackfill()");
        assertEquals("both currentCid backfill sites must trigger clip backfill",
                2, backfillCount);
        String backfill = methodBody(src, "private void maybeFetchPgcClipBackfill()");
        assertTrue(backfill.contains("fetchClipForPlayback(2, epId, currentCid"));
    }

    @Test
    public void clipStalenessUsesContentKeyNotPlayUrlGen() throws Exception {
        // D2：fetchClipForPlayback 不再以 gen != playUrlGen 丢弃 clip 回调，
        // 改用 ClipFetchGate 内容键；降档/回退自增 playUrlGen 不误杀在途回调
        String src = playerActivitySource();
        String fetch = methodBody(src, "private void fetchClipForPlayback(");
        assertTrue(fetch.contains("clipFetchGate"));
        assertFalse("clip callback must not be dropped by playUrlGen",
                fetch.contains("gen != playUrlGen"));
        assertFalse(fetch.contains("final long gen = playUrlGen"));
        // 回退兜底重拉接线：fallbackToDurl / pgc 降档 / stepDown 均调用 refetch
        assertTrue(methodBody(src, "private void fallbackToDurl(")
                .contains("refetchClipAfterFallback(cid)"));
        assertTrue(src.contains("refetchClipAfterFallback(currentCid)"));
    }

    @Test
    public void checkClipSkipDefersWhileRestoreSeekPending() throws Exception {
        // D5：恢复 seek 未消费期间（pendingRestoreSeekMs>0 或初始续播
        // resumePositionMs 未消费）checkClipSkip 暂缓（seek 与预警均不消费）
        String src = playerActivitySource();
        String body = methodBody(src, "private void checkClipSkip()");
        assertTrue("checkClipSkip must defer on both pending-restore and "
                        + "unconsumed-resume sources",
                body.contains("shouldDeferClipCheck(pendingRestoreSeekMs,\n"
                        + "                resumePositionMs, resumeSeekApplied)"));
    }

    @Test
    public void clipFetchCallbacksUseBeginTokenPerKeyGate() throws Exception {
        // per-key token：回调携带 begin 返回的 token 判据终结/失败；无 token 的
        // 旧键判据与全局 activeKey 已移除；回填/回退入口经同一 fetchClipForPlayback
        String src = playerActivitySource();
        String fetch = methodBody(src, "private void fetchClipForPlayback(");
        assertTrue(fetch.contains("final String token = clipFetchGate.begin(key)"));
        assertTrue(fetch.contains("clipFetchGate.complete(key, token)"));
        assertTrue(fetch.contains("clipFetchGate.fail(key, token)"));
        assertFalse("callbacks must not use the key-only gate",
                fetch.contains("clipFetchGate.complete(key)"));
        assertFalse("callbacks must not use the key-only gate",
                fetch.contains("clipFetchGate.fail(key)"));
        assertFalse("gate must not expose a global active key",
                fetch.contains("activeKey()"));
        String backfill = methodBody(src, "private void maybeFetchPgcClipBackfill()");
        assertTrue(backfill.contains("fetchClipForPlayback(2, epId, currentCid"));
        String refetch = methodBody(src, "private void refetchClipAfterFallback(");
        assertTrue(refetch.contains("fetchClipForPlayback(2, epId, cid"));
        assertTrue(refetch.contains("fetchClipForPlayback(1, resolvedAid, cid"));
    }

    @Test
    public void startDirectUrlFlowResetsClipState() throws Exception {
        // 直链入口与其它新内容入口一致复位 clip 状态：旧 clip 不带入直链播放
        String src = playerActivitySource();
        String body = methodBody(src, "private void startDirectUrlFlow()");
        assertTrue("startDirectUrlFlow must reset clip state like other entries",
                body.contains("resetClipState()"));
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
