package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * 纯逻辑单元测试（JVM）：{@link BiliClient#parseHistoryProgress} —— /x/v2/history
 * 响应 JSON → 目标视频观看进度（秒）。不触碰网络/Android API；
 * BiliClient 静态初始化（Handler/Looper）依赖 testOptions.returnDefaultValues。
 *
 * <p>契约：-1=解析失败（非法 JSON/code!=0/data 结构缺失）；0=code==0 无记录；
 * &gt;0=命中条目 progress 秒数。
 */
public class HistoryProgressParseTest {

    private static final String BV = "BV1Xaq8BYEtk";
    private static final long OTHER_BV_CID = 34714879336L;

    private static String envelope(int code, String dataJson) {
        return "{\"code\":" + code + ",\"message\":\"0\",\"data\":" + dataJson + "}";
    }

    private static String item(long aid, String bvid, long cid, long progress,
                               long duration, long viewAt) {
        return "{\"aid\":" + aid + ",\"bvid\":\"" + bvid + "\",\"cid\":" + cid
                + ",\"progress\":" + progress + ",\"duration\":" + duration
                + ",\"view_at\":" + viewAt + ",\"device\":\"web\",\"business\":\"archive\"}";
    }

    /**
     * fix-resume-multi-p（D2）多 P 条目 fixture：顶层 cid=P1 的 cid，page.cid=实际
     * 最后观看分 P 的 cid，progress 归属 page.cid 所指分 P（/x/v2/history 实测结构）。
     */
    private static String itemWithPage(long aid, String bvid, long topCid, long pageCid,
                                       long progress, long duration, long viewAt) {
        return "{\"aid\":" + aid + ",\"bvid\":\"" + bvid + "\",\"cid\":" + topCid
                + ",\"progress\":" + progress + ",\"duration\":" + duration
                + ",\"view_at\":" + viewAt
                + ",\"page\":{\"cid\":" + pageCid + "}}";
    }

    @Test
    public void hitByBvidReturnsProgress() {
        String json = envelope(0, "[" + item(115727021442520L, BV, OTHER_BV_CID, 11, 9641, 1765000000L) + "]");
        assertEquals(11L, BiliClient.parseHistoryProgress(json, BV, OTHER_BV_CID));
    }

    @Test
    public void cidUnknownMatchesByBvidOnly() {
        // cid<=0（未知）时仅按 bvid 匹配，忽略 cid 差异
        String json = envelope(0, "[" + item(1L, BV, 999L, 42, 100, 1765000000L) + "]");
        assertEquals(42L, BiliClient.parseHistoryProgress(json, BV, 0L));
    }

    @Test
    public void cidExactMatchBeatsNewerSameBvid() {
        // 同 bvid 两条：cid=111 更近观看（view_at 大）但 cid 不符；cid=333 较旧但精确命中
        // → cid>0 时 cid 精确优先于「最近观看」
        String json = envelope(0, "["
                + item(1L, BV, 111L, 99, 100, 2000L) + ","
                + item(2L, BV, 333L, 42, 100, 1000L) + "]");
        assertEquals(42L, BiliClient.parseHistoryProgress(json, BV, 333L));
    }

    @Test
    public void cidMismatchWithoutFallbackReturnsZero() {
        // fix-resume-multi-p（D2）契约变更：cid>0 但无归属分 P（watchedCid）命中 → 返回 0。
        // 旧行为「回落同 bvid 最新条」已移除——那会把别的分 P 的进度张冠李戴成本 P 的
        String json = envelope(0, "["
                + item(1L, BV, 111L, 7, 100, 1000L) + ","
                + item(2L, BV, 222L, 55, 100, 2000L) + "]");
        assertEquals(0L, BiliClient.parseHistoryProgress(json, BV, 333L));
    }

    @Test
    public void latestViewAtWinsAmongDuplicates() {
        // 同 bvid 同 cid 多条（多端上报残留）→ 取 view_at 最大的一条
        String json = envelope(0, "["
                + item(1L, BV, 333L, 99, 100, 3000L) + ","
                + item(2L, BV, 333L, 42, 100, 1000L) + ","
                + item(3L, BV, 333L, 7, 100, 2000L) + "]");
        assertEquals(99L, BiliClient.parseHistoryProgress(json, BV, 333L));
    }

    @Test
    public void noMatchReturnsZero() {
        String json = envelope(0, "[" + item(1L, "BVotherVVVVV", 1L, 99, 100, 1000L) + "]");
        assertEquals(0L, BiliClient.parseHistoryProgress(json, BV, OTHER_BV_CID));
    }

    @Test
    public void emptyDataListReturnsZero() {
        assertEquals(0L, BiliClient.parseHistoryProgress(envelope(0, "[]"), BV, OTHER_BV_CID));
    }

    @Test
    public void malformedJsonReturnsMinusOne() {
        assertEquals(BiliClient.HISTORY_PARSE_FAILED,
                BiliClient.parseHistoryProgress("not a json{{{", BV, OTHER_BV_CID));
        assertEquals(BiliClient.HISTORY_PARSE_FAILED,
                BiliClient.parseHistoryProgress("{\"code\":0,", BV, OTHER_BV_CID));
        assertEquals(BiliClient.HISTORY_PARSE_FAILED,
                BiliClient.parseHistoryProgress(null, BV, OTHER_BV_CID));
        assertEquals(BiliClient.HISTORY_PARSE_FAILED,
                BiliClient.parseHistoryProgress("", BV, OTHER_BV_CID));
    }

    @Test
    public void codeNonZeroReturnsMinusOne() {
        // -101 未登录/登录态失效：是同步失败，不得当作「无进度」
        assertEquals(BiliClient.HISTORY_PARSE_FAILED,
                BiliClient.parseHistoryProgress(envelope(-101, "[]"), BV, OTHER_BV_CID));
        assertEquals(BiliClient.HISTORY_PARSE_FAILED,
                BiliClient.parseHistoryProgress(envelope(-412, "null"), BV, OTHER_BV_CID));
    }

    @Test
    public void missingOrEmptyBvidReturnsMinusOne() {
        String json = envelope(0, "[" + item(1L, BV, 1L, 5, 100, 1000L) + "]");
        assertEquals(BiliClient.HISTORY_PARSE_FAILED,
                BiliClient.parseHistoryProgress(json, null, 1L));
        assertEquals(BiliClient.HISTORY_PARSE_FAILED,
                BiliClient.parseHistoryProgress(json, "", 1L));
    }

    @Test
    public void missingDataStructureReturnsMinusOne() {
        // code==0 但 data 键缺失（结构异常）→ 解析失败，不得当作「无记录」
        assertEquals(BiliClient.HISTORY_PARSE_FAILED,
                BiliClient.parseHistoryProgress("{\"code\":0,\"message\":\"0\"}", BV, OTHER_BV_CID));
    }

    @Test
    public void nullItemsInListSkipped() {
        // data 数组含 null 元素（畸形响应）不得 NPE，跳过即可
        String json = envelope(0, "[null," + item(1L, BV, 1L, 8, 100, 1000L) + "]");
        assertEquals(8L, BiliClient.parseHistoryProgress(json, BV, 1L));
    }

    // ------------------------------------------------- fix-resume-multi-p（D2）：多 P 归属（page.cid）

    @Test
    public void multiPQueryOtherPartReturnsZeroNotWatchedProgress() {
        // 核心回归（reviewer-5 D2 反例）：条目顶层 cid=P1(111)、page.cid=P3(333)、
        // progress=480（480s 属于 P3）。查询 cid=P1 → 必须 0（顶层 cid 是 P1 的，
        // 旧逻辑精确命中顶层 cid 会把 480 张冠李戴给 P1）
        String json = envelope(0, "["
                + itemWithPage(1L, BV, 111L, 333L, 480, 1000, 1765000000L) + "]");
        assertEquals(0L, BiliClient.parseHistoryProgress(json, BV, 111L));
    }

    @Test
    public void multiPQueryWatchedPartReturnsProgress() {
        // 同一条目：查询 cid=P3(333)（watchedCid=page.cid 命中）→ 480
        String json = envelope(0, "["
                + itemWithPage(1L, BV, 111L, 333L, 480, 1000, 1765000000L) + "]");
        assertEquals(480L, BiliClient.parseHistoryProgress(json, BV, 333L));
    }

    @Test
    public void missingPageFallsBackToTopLevelCid() {
        // 老结构单 P（无 page 子对象）：回退顶层 cid 行为正确——查询同 cid 命中；
        // 查询异 cid → 0（D2 后无跨 P 回退）
        String json = envelope(0, "[" + item(1L, BV, 111L, 11, 9641, 1765000000L) + "]");
        assertEquals(11L, BiliClient.parseHistoryProgress(json, BV, 111L));
        assertEquals(0L, BiliClient.parseHistoryProgress(json, BV, 222L));
    }

    @Test
    public void multiPPerEntryWatchedCidResolution() {
        // 同 bvid 两条：A（view_at 较新）page.cid=333 progress=480；B（较旧）
        // page.cid=111 progress=10。归属逐条按 watchedCid 判定：查询 333 → 480（A）；
        // 查询 111 → 10（B）——顶层 cid 均=111 不得干扰 B 的归属
        String json = envelope(0, "["
                + itemWithPage(1L, BV, 111L, 333L, 480, 1000, 2000L) + ","
                + itemWithPage(2L, BV, 111L, 111L, 10, 1000, 1000L) + "]");
        assertEquals(480L, BiliClient.parseHistoryProgress(json, BV, 333L));
        assertEquals(10L, BiliClient.parseHistoryProgress(json, BV, 111L));
    }

    @Test
    public void multiPMixedPageAndLegacyEntries() {
        // 混合：A 带 page（page.cid=333 progress=480，顶层 cid=111）；B 老结构无 page
        //（顶层 cid=222 progress=7）。查询 222 → 7（B 回退归属）；查询 111 → 0
        //（A 的归属是 333，不得用顶层 cid 命中）
        String json = envelope(0, "["
                + itemWithPage(1L, BV, 111L, 333L, 480, 1000, 2000L) + ","
                + item(2L, BV, 222L, 7, 100, 1000L) + "]");
        assertEquals(7L, BiliClient.parseHistoryProgress(json, BV, 222L));
        assertEquals(0L, BiliClient.parseHistoryProgress(json, BV, 111L));
    }

    @Test
    public void multiPWatchedPartDuplicateLatestViewAtWins() {
        // 同一观看分 P（page.cid=333）多条（多端上报残留）→ 取 view_at 最大的一条
        String json = envelope(0, "["
                + itemWithPage(1L, BV, 111L, 333L, 99, 1000, 3000L) + ","
                + itemWithPage(2L, BV, 111L, 333L, 42, 1000, 1000L) + "]");
        assertEquals(99L, BiliClient.parseHistoryProgress(json, BV, 333L));
    }
}