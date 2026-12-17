package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * fix-4003 清晰度档阶梯纯函数单测（reviewer 门禁必修项）。
 *
 * <p>{@link PlayerActivity#nextLowerQuality} 必须返回「严格低于请求档的最高档」。
 * 本测试专门抓住历史方向错误回归：旧实现（qn &lt;= ladder[i] 取 i+1）在 ≤1080P 档
 * 会返回同档甚至更高档——对 112/80/64/32/16 全部返回 112（不降反升/同档重试），
 * 降级阶梯失效。下面每一档都断言显式的严格更低期望值，并对任意档断言
 * next &lt; qn（或 0=无可降），任何方向反转都会直接失败。
 *
 * <p>档位常量（Prefs）：QN_4K=120、QN_1080P=112、QN_1080=80、QN_720=64、
 * QN_480=32、QN_360=16；阶梯高→低：120→112→80→64→32→16→（无更低档=0）。
 */
public class PlayerQualityLadderTest {

    /** 每一档都返回严格更低的下一档（显式期望值，逐档钉死）。 */
    @Test
    public void nextLowerQuality_walksFullLadderStrictlyLower() {
        assertEquals(Prefs.QN_1080P, PlayerActivity.nextLowerQuality(Prefs.QN_4K));   // 120→112
        assertEquals(Prefs.QN_1080, PlayerActivity.nextLowerQuality(Prefs.QN_1080P)); // 112→80
        assertEquals(Prefs.QN_720, PlayerActivity.nextLowerQuality(Prefs.QN_1080));    // 80→64
        assertEquals(Prefs.QN_480, PlayerActivity.nextLowerQuality(Prefs.QN_720));     // 64→32
        assertEquals(Prefs.QN_360, PlayerActivity.nextLowerQuality(Prefs.QN_480));     // 32→16
    }

    /** 边界档（最低档 360P）返回 0=无可降，绝不回绕到最高档。 */
    @Test
    public void nextLowerQuality_lowestTierReturnsZeroNotWrapAround() {
        assertEquals(0, PlayerActivity.nextLowerQuality(Prefs.QN_360));
    }

    /**
     * 方向不变量：任意档的请求，返回值必须是 0（无可降）或严格低于请求档。
     * 抓住「不降反升/同档重试」回归（旧实现 80→112、64→112 等全部在此暴露）。
     */
    @Test
    public void nextLowerQuality_neverReturnsSameOrHigherTier() {
        int[] requests = {Prefs.QN_4K, Prefs.QN_1080P, Prefs.QN_1080, Prefs.QN_720,
                Prefs.QN_480, Prefs.QN_360};
        for (int qn : requests) {
            int next = PlayerActivity.nextLowerQuality(qn);
            assertTrue("nextLowerQuality(" + qn + ")=" + next
                            + " 必须为 0 或严格低于请求档",
                    next == 0 || next < qn);
        }
    }

    /** 阶梯外请求档：取严格低于它的最高档（如历史 1080P60=116、超规格 200）。 */
    @Test
    public void nextLowerQuality_offLadderPicksHighestStrictlyLower() {
        assertEquals(Prefs.QN_1080P, PlayerActivity.nextLowerQuality(116));
        assertEquals(Prefs.QN_1080P, PlayerActivity.nextLowerQuality(115));
        assertEquals(Prefs.QN_4K, PlayerActivity.nextLowerQuality(125));
        assertEquals(Prefs.QN_4K, PlayerActivity.nextLowerQuality(200));
    }

    /** 非正数/阶梯之下：无可降返回 0（防负值索引与回绕）。 */
    @Test
    public void nextLowerQuality_guardsNonPositiveAndBelowLadder() {
        assertEquals(0, PlayerActivity.nextLowerQuality(0));
        assertEquals(0, PlayerActivity.nextLowerQuality(-1));
        assertEquals(0, PlayerActivity.nextLowerQuality(1));  // 低于最低档 16：无更低档
        assertEquals(0, PlayerActivity.nextLowerQuality(15));
    }
}