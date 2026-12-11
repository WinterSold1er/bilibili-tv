package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * fix-qpanel-touch-focus：{@link PlayerActivity#optionWrapIndex} 清晰度/倍速面板
 * 行环绕索引纯函数单测（JVM，零 Android 依赖）。
 *
 * <p>被测语义（emulator-5556 复现缺陷修复）：面板行 UP/DOWN 环形移动——有锚点按
 * 方向环绕（末行 DOWN 回首行、首行 UP 回末行）；无锚点（idx<0，历史缺陷态：touch
 * 路径开焦失败致焦点悬空）DOWN 取首行、UP 取末行；行数非正返回 -1（调用方守卫）。
 * 面板行序=360P/480P/720P/1080P/1080P+/4K（count=6）。
 */
public class OptionPanelFocusWrapTest {

    private static final int ROWS = 6; // 清晰度面板行数（qns 数组）

    /** 有锚点按方向移动：UP 上移一行、DOWN 下移一行。 */
    @Test
    public void anchoredMovesOneRowPerDirection() {
        assertEquals(1, PlayerActivity.optionWrapIndex(2, -1, ROWS)); // 720P UP → 480P
        assertEquals(3, PlayerActivity.optionWrapIndex(2, 1, ROWS));  // 720P DOWN → 1080P
    }

    /** 末行 DOWN 环绕回首行；首行 UP 环绕回末行（既有行循环语义）。 */
    @Test
    public void anchoredWrapsAtBoundaries() {
        assertEquals(0, PlayerActivity.optionWrapIndex(ROWS - 1, 1, ROWS)); // 4K DOWN → 360P
        assertEquals(ROWS - 1, PlayerActivity.optionWrapIndex(0, -1, ROWS)); // 360P UP → 4K
    }

    /** 无锚点（焦点悬空历史态）：DOWN 取首行、UP 取末行。 */
    @Test
    public void noAnchorFallsBackToFirstOrLastRow() {
        assertEquals(0, PlayerActivity.optionWrapIndex(-1, 1, ROWS));
        assertEquals(ROWS - 1, PlayerActivity.optionWrapIndex(-1, -1, ROWS));
    }

    /** 行数守卫：count<=0 返回 -1，调用方不取子视图。 */
    @Test
    public void nonPositiveCountReturnsNegativeOne() {
        assertEquals(-1, PlayerActivity.optionWrapIndex(0, 1, 0));
        assertEquals(-1, PlayerActivity.optionWrapIndex(-1, -1, -3));
    }

    /** 单行面板：任意方向保持自身（不越界）。 */
    @Test
    public void singleRowStaysPut() {
        assertEquals(0, PlayerActivity.optionWrapIndex(0, 1, 1));
        assertEquals(0, PlayerActivity.optionWrapIndex(0, -1, 1));
    }

    /** 倍速面板同函数：行数不同（5 档）环绕口径一致。 */
    @Test
    public void speedPanelSameWrapSemantics() {
        assertEquals(0, PlayerActivity.optionWrapIndex(4, 1, 5));
        assertEquals(4, PlayerActivity.optionWrapIndex(0, -1, 5));
    }
}