package com.wintersold1er.bilitv;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 清晰度面板按源过滤纯函数 {@link PlayerActivity#qualityListFor(List, int)} 单测
 * （JVM，零 Android 依赖；android.util.Log 由 returnDefaultValues=true 兜底）。
 *
 * <p>被测语义（缺陷修复：面板对所有视频常显 6 档 {16,32,64,80,112,120}）：
 * accept 非空→仅展示源支持的已知档（低→高）；accept null/empty→退回全 6 档；
 * currentQn 不在 accept→按低→高补入当前档（避免面板无选中项）；
 * accept 中未知值（如 116=1080P60，不在面板 6 档全集）忽略。
 */
public class QualityListFilterTest {

    /** 面板 6 档全集（低→高）：16=360P 32=480P 64=720P 80=1080P 112=1080P+ 120=4K。 */
    private static final int[] ALL_SIX = {16, 32, 64, 80, 112, 120};

    private static List<Integer> accept(int... qns) {
        List<Integer> list = new ArrayList<Integer>();
        for (int qn : qns) {
            list.add(qn);
        }
        return list;
    }

    private static boolean contains(int[] arr, int v) {
        for (int x : arr) {
            if (x == v) {
                return true;
            }
        }
        return false;
    }

    /** accept={16,32,64,80}（1080P 封顶源）：不得出现 1080P+/4K 行。 */
    @Test
    public void capsAt1080WhenSourceLacksHigher() {
        int[] out = PlayerActivity.qualityListFor(accept(16, 32, 64, 80), 64);
        assertArrayEquals(new int[]{16, 32, 64, 80}, out);
        assertFalse("1080P+ 不得出现", contains(out, 112));
        assertFalse("4K 不得出现", contains(out, 120));
    }

    /** accept 含 120：4K 行应出现。 */
    @Test
    public void includes4kWhenAccepted() {
        int[] out = PlayerActivity.qualityListFor(accept(16, 32, 64, 80, 112, 120), 80);
        assertArrayEquals(ALL_SIX, out);
        assertTrue("4K 应出现", contains(out, 120));
    }

    /** accept 含 112 无 120：有 1080P+ 无 4K。 */
    @Test
    public void includes1080pPlusButNot4k() {
        int[] out = PlayerActivity.qualityListFor(accept(16, 32, 64, 80, 112), 112);
        assertArrayEquals(new int[]{16, 32, 64, 80, 112}, out);
        assertTrue("1080P+ 应出现", contains(out, 112));
        assertFalse("4K 不得出现", contains(out, 120));
    }

    /** accept null/empty（源能力未知）：退回全 6 档。 */
    @Test
    public void fallbackToAllWhenUnknown() {
        assertArrayEquals(ALL_SIX, PlayerActivity.qualityListFor(null, 64));
        assertArrayEquals(ALL_SIX,
                PlayerActivity.qualityListFor(Collections.<Integer>emptyList(), 64));
    }

    /** currentQn 不在 accept：补入当前档且保持低→高顺序，避免面板无选中项。 */
    @Test
    public void insertsCurrentQualityWhenNotAccepted() {
        // 当前 1080P、源仅到 720P：80 补到末尾
        int[] tail = PlayerActivity.qualityListFor(accept(16, 32, 64), 80);
        assertArrayEquals(new int[]{16, 32, 64, 80}, tail);
        // 当前 480P、源 {16,64}：32 按序插入中间
        int[] mid = PlayerActivity.qualityListFor(accept(16, 64), 32);
        assertArrayEquals(new int[]{16, 32, 64}, mid);
    }

    /** accept 含未知值忽略（116=1080P60 不在面板 6 档全集，不得产生新行）。 */
    @Test
    public void ignoresUnknownQualityValues() {
        int[] out = PlayerActivity.qualityListFor(accept(16, 32, 64, 80, 116), 64);
        assertArrayEquals(new int[]{16, 32, 64, 80}, out);
        assertFalse("未知值不得产生行", contains(out, 116));
    }

    /** 防御：accept 只含未知值（无任何已知档）→ 视为未知退回全集，面板不可为空。 */
    @Test
    public void fallbackWhenOnlyUnknownValues() {
        assertArrayEquals(ALL_SIX, PlayerActivity.qualityListFor(accept(116), 0));
    }

    /** accept 乱序输入：输出仍归一为低→高顺序。 */
    @Test
    public void normalizesOrderLowToHigh() {
        int[] out = PlayerActivity.qualityListFor(accept(120, 16, 80, 32), 16);
        assertArrayEquals(new int[]{16, 32, 80, 120}, out);
    }
}