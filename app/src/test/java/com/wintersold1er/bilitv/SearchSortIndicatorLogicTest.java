package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * fix-sort-indicator（reviewer-50 N7）：指示条定位纯函数 {@link SearchActivity#computeIndicatorLeft}
 * 单测（JVM，零 Android 依赖）。
 *
 * <p>被测语义：指示条中心对准选中 chip 中心，leftMargin = rowLeft + chipLeft + chipWidth/2
 * - indicatorWidth/2 - rowPaddingLeft；舍入与原 float 实现 Math.round(x)=floor(x+0.5) 一致
 * （奇/偶宽各有舍入口径），≤0 宽防御按 0，long 中间计算防溢出（超出 int 范围饱和于边界）。
 */
public class SearchSortIndicatorLogicTest {

    /** 常规居中：偶数宽 → 整数结果；rowLeft 偏移整体平移。 */
    @Test
    public void centersIndicatorOnChip() {
        // chip [100,152] 中心 126；指示条宽 12 → left = 126-6 = 120
        assertEquals(120, SearchActivity.computeIndicatorLeft(0, 0, 100, 52, 12));
        // row 自身右移 48 → 结果同步右移 48
        assertEquals(168, SearchActivity.computeIndicatorLeft(48, 0, 100, 52, 12));
    }

    /** chip 宽奇/偶舍入：奇数 → .5 分数向上舍入（floor(x+0.5) 口径），偶数 → 精确。 */
    @Test
    public void roundsOddAndEvenWidthsConsistently() {
        // 偶 chip：中心 12，指示条宽 12 → 12-6=6 精确
        assertEquals(6, SearchActivity.computeIndicatorLeft(0, 0, 0, 24, 12));
        // 奇 chip：中心 12.5 → 12.5-6=6.5 → floor(6.5+0.5)=7
        assertEquals(7, SearchActivity.computeIndicatorLeft(0, 0, 0, 25, 12));
        // 奇+奇等宽：11.5-11.5=0 精确
        assertEquals(0, SearchActivity.computeIndicatorLeft(0, 0, 0, 23, 23));
        // 负分数：10.5-11.5=-1 → floor(-1+0.5)=-1
        assertEquals(-1, SearchActivity.computeIndicatorLeft(0, 0, 0, 21, 23));
    }

    /** indicator/chip 宽 0/负防御：按 0 处理，负宽不得右偏。 */
    @Test
    public void defendsAgainstNonPositiveWidths() {
        // 指示条宽 0：指示条左缘对齐 chip 中心 125（无宽可减半）
        assertEquals(125, SearchActivity.computeIndicatorLeft(0, 0, 100, 50, 0));
        // 指示条宽负 → 按 0（若无防御会右偏 +2.5px）
        assertEquals(125, SearchActivity.computeIndicatorLeft(0, 0, 100, 50, -5));
        // chip 宽负 → 按 0：left = 100 + 0 - 12/2 = 94
        assertEquals(94, SearchActivity.computeIndicatorLeft(0, 0, 100, -3, 12));
    }

    /** rowPaddingLeft > 0：扣减宿主容器左 padding（当前布局为 0，防御口径）。 */
    @Test
    public void subtractsHostPaddingLeft() {
        // pad=0 → 150 + floor(13/2)=6 → 156
        assertEquals(156, SearchActivity.computeIndicatorLeft(100, 0, 50, 24, 12));
        // pad=20 → 整体左移 20
        assertEquals(136, SearchActivity.computeIndicatorLeft(100, 20, 50, 24, 12));
    }

    /** 大数不溢出：中间和超 int 范围而结果在 int 内 → long 防回绕；结果超 int → 饱和于边界。 */
    @Test
    public void noOverflowWithLargeValues() {
        // rowLeft+chipLeft=3e9 已超 int（naive int 加法回绕为负）；减 pad 后回到 int 范围
        assertEquals(1_500_000_045,
                SearchActivity.computeIndicatorLeft(2_000_000_000, 1_500_000_000,
                        1_000_000_000, 100, 10));
        // 真值超 int → 饱和 Integer.MAX_VALUE（naive int 算术会回绕成负数）
        assertEquals(Integer.MAX_VALUE,
                SearchActivity.computeIndicatorLeft(2_000_000_000, 0, 1_000_000_000, 100, 10));
    }

    /** 负 leftMargin（row/chip 左缘出屏）：floor 语义与 Math.round 一致。 */
    @Test
    public void supportsNegativeLeftMargin() {
        // base=-80；floor((50-12+1)/2)=19 → -61（旧式：-100+20+25-6=-61）
        assertEquals(-61, SearchActivity.computeIndicatorLeft(-100, 0, 20, 50, 12));
    }

    /** 与原 float 实现等价：像素量级取值域内逐项等于 Math.round(rowLeft+chipLeft+cw/2f-iw/2f-pad)。 */
    @Test
    public void matchesLegacyFloatFormulaOnPixelScaleValues() {
        for (int rowLeft : new int[]{0, 32, 394, -50}) {
            for (int chipLeft = 0; chipLeft <= 40; chipLeft += 7) {
                for (int cw = 0; cw <= 60; cw++) {
                    for (int iw = 0; iw <= 30; iw++) {
                        for (int pad : new int[]{0, 7}) {
                            int legacy = Math.round(
                                    (float) rowLeft + chipLeft + cw / 2f - iw / 2f - pad);
                            assertEquals("rowLeft=" + rowLeft + " chipLeft=" + chipLeft
                                            + " cw=" + cw + " iw=" + iw + " pad=" + pad,
                                    legacy,
                                    SearchActivity.computeIndicatorLeft(rowLeft, pad, chipLeft, cw, iw));
                        }
                    }
                }
            }
        }
    }
}
