package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 在追页 4 列网格几何单测（JVM，零 Android 依赖）。
 *
 * <p>官方 FollowFragment（off_tab_zz 1184x720 dump）：内容区 rv_right 宽 1053
 * （x 98..1151），4 列、pitch 258、卡 209（gap 49）、推荐卡高 227、封面 122、
 * 内缩 5；replica 设计画布 1024 → 内容区可用宽 926（x 98..1024），
 * 以 s=926/1053 等比缩放官方几何，保持 4 列且总宽不溢出。</p>
 */
public class FollowGridLayoutTest {

    /** 官方 1053 宽输入必须精确还原官方取证几何（证明公式出自官方基线而非对 926 硬编码）。 */
    @Test
    public void officialContentWidthReproducesOfficialGeometry() {
        FollowPage.GridMetrics m = FollowPage.GridMetrics.compute(1053);
        assertEquals(4, m.columns);
        assertEquals(258, m.pitch);
        assertEquals(21, m.padStart);      // 首卡 x119 − 内容区 x98
        assertEquals(209, m.cardW);
        assertEquals(49, m.gap);           // pitch 258 = 209 + 49
        assertEquals(209, m.entrySize);    // 入口卡同宽（方形）
        assertEquals(227, m.cardH);
        assertEquals(122, m.coverH);
        assertEquals(105, m.bgH);          // card_bg 高 = 227 − 122
        assertEquals(5, m.inset);
        assertEquals(9, m.gridPadTop);     // 首卡页内 y9
        assertEquals(38, m.sectionGap);
        assertEquals(11, m.recRowGap);
        assertEquals(4, m.sectionInsetStart);
        assertEquals(11, m.sectionMarginEnd); // 右缘 11（1151 − 1140）
        assertEquals(1053, m.gridWidth);
    }

    /** replica 926 宽（1024 画布 − 内容区左锚 98）：4 列等比缩放且零溢出。 */
    @Test
    public void replicaWidthFitsFourColumnsExactly() {
        FollowPage.GridMetrics m = FollowPage.GridMetrics.compute(926);
        assertEquals(4, m.columns);
        assertEquals(227, m.pitch);
        assertEquals(18, m.padStart);      // 926 − 4×227（官方 21 等比缩放 18.47 的取整）
        assertEquals(184, m.cardW);
        assertEquals(43, m.gap);           // 227 − 184，官方 49 等比缩放 43.09
        assertEquals(184, m.entrySize);
        assertEquals(200, m.cardH);
        assertEquals(107, m.coverH);
        assertEquals(93, m.bgH);
        assertEquals(4, m.inset);
        assertEquals(8, m.gridPadTop);
        assertEquals(33, m.sectionGap);
        assertEquals(10, m.recRowGap);
        assertEquals(4, m.sectionInsetStart);
        assertEquals(10, m.sectionMarginEnd);

        // 无溢出：左内偏 + 4×pitch == 内容宽；末卡右缘 ≤ 网格右缘；封面+卡底文本区不与卡高冲突。
        assertEquals(926, m.gridWidth);
        assertEquals(m.gridWidth, m.padStart + m.columns * m.pitch);
        assertEquals(m.pitch, m.cardW + m.gap);
        assertEquals(m.cardH, m.coverH + m.bgH);
        int lastCardRight = m.padStart + (m.columns - 1) * m.pitch + m.cardW;
        assertTrue("末卡右缘超出内容区: " + lastCardRight + " > " + m.gridWidth,
                lastCardRight <= m.gridWidth);
        assertTrue("分区标题右缘超出内容区",
                m.sectionInsetStart + m.pitch * m.columns - m.sectionMarginEnd <= m.gridWidth);
    }

    /** 多种可用宽度下比例与官方一致，且不溢出、卡片不宽于列。 */
    @Test
    public void proportionsStayOfficialAcrossWidths() {
        int[] widths = {800, 926, 1053, 1184};
        float officialPitchPerCard = 258f / 209f;
        float officialCardAspect = 227f / 209f;
        float officialCoverRatio = 122f / 227f;
        float officialGapShare = 49f / 258f;

        for (int width : widths) {
            FollowPage.GridMetrics m = FollowPage.GridMetrics.compute(width);
            assertEquals("columns@" + width, 4, m.columns);
            assertEquals("gridWidth@" + width, width, m.gridWidth);
            assertEquals("sum@" + width, width, m.padStart + m.columns * m.pitch);
            assertTrue("padStart@" + width, m.padStart >= 0);
            assertTrue("cardW≤pitch@" + width, m.cardW <= m.pitch && m.cardW >= 1);
            assertTrue("gap≥0@" + width, m.gap >= 0);
            assertTrue("cover≤cardH@" + width, m.coverH <= m.cardH && m.cardH >= 1);
            assertTrue("bgH≥0@" + width, m.bgH >= 0);
            assertEquals("bg+cover=cardH@" + width, m.cardH, m.coverH + m.bgH);
            assertTrue("no overflow@" + width,
                    m.padStart + (m.columns - 1) * m.pitch + m.cardW <= m.gridWidth);

            float pitchPerCard = m.pitch / (float) m.cardW;
            float cardAspect = m.cardH / (float) m.cardW;
            float coverRatio = m.coverH / (float) m.cardH;
            float gapShare = m.gap / (float) m.pitch;
            assertEquals("pitch/card ratio@" + width, officialPitchPerCard,
                    pitchPerCard, 0.01f);
            assertEquals("card aspect@" + width, officialCardAspect, cardAspect, 0.02f);
            assertEquals("cover ratio@" + width, officialCoverRatio, coverRatio, 0.01f);
            assertEquals("gap share@" + width, officialGapShare, gapShare, 0.01f);
        }
    }

    /** 窄域防御：极小可用宽也不产生负数/零宽布局参数，且保持 4 列恒等式。 */
    @Test
    public void narrowWidthsNeverProduceInvalidSizes() {
        int[] widths = {4, 10, 200};
        for (int width : widths) {
            FollowPage.GridMetrics m = FollowPage.GridMetrics.compute(width);
            assertEquals(4, m.columns);
            assertEquals(width, m.gridWidth);
            assertEquals(width, m.padStart + m.columns * m.pitch);
            assertTrue(m.pitch >= 1 && m.cardW >= 1 && m.cardH >= 1 && m.coverH >= 1);
            assertTrue(m.gap >= 0 && m.bgH >= 0 && m.inset >= 1);
            assertTrue(m.gridPadTop >= 0 && m.sectionGap >= 0 && m.recRowGap >= 0);
            assertTrue(m.sectionMarginEnd >= 0);
        }
    }
}
