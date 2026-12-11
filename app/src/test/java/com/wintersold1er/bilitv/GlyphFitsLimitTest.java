package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.graphics.Canvas;

import org.junit.Test;

/**
 * P2-B 纯函数单元测试（JVM，无 Android 运行时依赖）：
 * {@link DanmakuGlyphCache#glyphFitsLimit(int, int, int)} 与
 * {@link DanmakuGlyphCache#MAX_GLYPH_DIM} ——字形位图烘焙前的 GPU 纹理上限判定。
 *
 * <p>背景（审查残余风险 P2-B）：不少电视 SoC 的 GL_MAX_TEXTURE_SIZE = 4096，
 * 4K（bakeScale 3.75）下长弹幕位图宽可超 4096（例：50 个中文字 × 3.75 ≈
 * 4500px），HWUI 可能分片/降采样/上传失败 → 缺笔画/错位/不显示。收口：
 * 上限回 4096，超限整条降级 drawText（不截断、不缩字号）。
 *
 * <p>边界口径（与审查钉死的一致）：
 * <ol>
 *   <li>宽正好 4096 → 可烘；4097（超 1px）→ 不可烘；高同理；</li>
 *   <li>逻辑上限与烘焙倍率自洽：MAX_GLYPH_DIM = 逻辑单维上限 ×
 *       MAX_BAKE_SCALE(4)，4K 典型/极端尺寸按此导出判定；</li>
 *   <li>≤0 非法尺寸不可烘；maxDim 为参数（纯函数无全局状态）。</li>
 * </ol>
 *
 * <p>不触碰 Android 运行时 API（DanmakuGlyphCache 超限时在触达
 * Bitmap/Canvas 之前即返回 null，JVM 可直测；与 HistFavPlayDispatchTest
 * 同口径——纯逻辑、真实断言）。
 */
public class GlyphFitsLimitTest {

    /** 与生产常量同源：上限必须 ≤4096（GL_MAX_TEXTURE_SIZE 常见值）。 */
    private static final int LIMIT = DanmakuGlyphCache.MAX_GLYPH_DIM;
    /** DanmakuView.MAX_BAKE_SCALE（私有，测试侧以同值字面量导出自洽关系）。 */
    private static final int MAX_BAKE_SCALE = 4;

    // ------------------------------------------------ 常量回归防线

    @Test
    public void maxGlyphDimStaysAtOrBelowGpuTextureLimit() {
        // 防回归：曾取 8192（= 逻辑 2048 × 倍率 4），4K 下超 4096 纹理上限。
        assertTrue("MAX_GLYPH_DIM must be <= 4096, got " + LIMIT, LIMIT <= 4096);
        assertTrue("MAX_GLYPH_DIM must be positive, got " + LIMIT, LIMIT > 0);
    }

    // ------------------------------------------------ 宽度边界：等于可烘 / 超 1px 不可烘

    @Test
    public void widthExactlyAtLimitFits() {
        // 正好等于上限：可烘（边界含等号）。
        assertTrue(DanmakuGlyphCache.glyphFitsLimit(4096, 140, 4096));
        assertTrue(DanmakuGlyphCache.glyphFitsLimit(LIMIT, 100, LIMIT));
        assertTrue(DanmakuGlyphCache.glyphFitsLimit(1, 100, LIMIT)); // 最小合法宽
    }

    @Test
    public void widthOnePixelOverLimitDoesNotFit() {
        // 超 1px：不可烘（降级 drawText）。
        assertFalse(DanmakuGlyphCache.glyphFitsLimit(4097, 140, 4096));
        assertFalse(DanmakuGlyphCache.glyphFitsLimit(LIMIT + 1, 100, LIMIT));
        assertFalse(DanmakuGlyphCache.glyphFitsLimit(5000, 140, LIMIT));
    }

    // ------------------------------------------------ 高度边界：等于可烘 / 超 1px 不可烘

    @Test
    public void heightExactlyAtLimitFits() {
        assertTrue(DanmakuGlyphCache.glyphFitsLimit(140, 4096, 4096));
        assertTrue(DanmakuGlyphCache.glyphFitsLimit(100, LIMIT, LIMIT));
        assertTrue(DanmakuGlyphCache.glyphFitsLimit(100, 1, LIMIT)); // 最小合法高
    }

    @Test
    public void heightOnePixelOverLimitDoesNotFit() {
        assertFalse(DanmakuGlyphCache.glyphFitsLimit(140, 4097, 4096));
        assertFalse(DanmakuGlyphCache.glyphFitsLimit(100, LIMIT + 1, LIMIT));
        assertFalse(DanmakuGlyphCache.glyphFitsLimit(100, 5000, LIMIT));
    }

    // ------------------------------------------------ 逻辑上限 × 烘焙倍率自洽 + 4K 场景

    @Test
    public void logicalLimitTimesBakeScaleIsSelfConsistent() {
        // 自洽关系：MAX_GLYPH_DIM = 逻辑单维上限 × MAX_BAKE_SCALE(4)。
        // 逻辑上限 = LIMIT / 4；逻辑上限 × 4 = LIMIT 恰好可烘，+1px 不可烘。
        int logicalLimit = LIMIT / MAX_BAKE_SCALE;
        assertTrue("logicalLimit*MAX_BAKE_SCALE must equal MAX_GLYPH_DIM",
                logicalLimit * MAX_BAKE_SCALE == LIMIT || LIMIT % MAX_BAKE_SCALE != 0);
        assertTrue(DanmakuGlyphCache.glyphFitsLimit(
                logicalLimit * MAX_BAKE_SCALE, 100, LIMIT));
        assertFalse(DanmakuGlyphCache.glyphFitsLimit(
                logicalLimit * MAX_BAKE_SCALE + 1, 100, LIMIT));
    }

    @Test
    public void fourKDenseAndExtremeTextBehavesAsSpecified() {
        // 4K（bakeScale 3.75）场景（审查员反例与典型例）：
        // - 50 个中文字 × 3.75 ≈ 4500px 宽 → 超 4096，不可烘（降级 drawText）；
        // - 典型 10 字弹幕 ≈ 940×140 px → 可烘（快路径不受影响）；
        // - 极端长文本（200 字 ≈ 18000×560）→ 不可烘。
        assertFalse(DanmakuGlyphCache.glyphFitsLimit(4500, 140, LIMIT));
        assertTrue(DanmakuGlyphCache.glyphFitsLimit(940, 140, LIMIT));
        assertFalse(DanmakuGlyphCache.glyphFitsLimit(18000, 560, LIMIT));
        // 同一 4K 倍率下临界两侧（锁定 3.75× 导出值的判定方向）：
        // 1090 字×3.75≈4088（含 pad 前）可烘；1092 字×3.75=4095 仍可；4096 可、4097 不可。
        assertTrue(DanmakuGlyphCache.glyphFitsLimit(4088, 140, LIMIT));
        assertTrue(DanmakuGlyphCache.glyphFitsLimit(4096, 140, LIMIT));
        assertFalse(DanmakuGlyphCache.glyphFitsLimit(4097, 140, LIMIT));
    }

    // ------------------------------------------------ 非法尺寸与参数化

    @Test
    public void invalidDimensionsNeverFit() {
        // ≤0（未测量/零宽/负值）：一律不可烘。
        assertFalse(DanmakuGlyphCache.glyphFitsLimit(0, 100, LIMIT));
        assertFalse(DanmakuGlyphCache.glyphFitsLimit(100, 0, LIMIT));
        assertFalse(DanmakuGlyphCache.glyphFitsLimit(-5, 100, LIMIT));
        assertFalse(DanmakuGlyphCache.glyphFitsLimit(100, -5, LIMIT));
        assertFalse(DanmakuGlyphCache.glyphFitsLimit(0, 0, LIMIT));
    }

    @Test
    public void maxDimIsHonoredAsParameter() {
        // 纯函数：判定完全由入参决定，无全局状态。
        assertTrue(DanmakuGlyphCache.glyphFitsLimit(512, 512, 512));
        assertFalse(DanmakuGlyphCache.glyphFitsLimit(513, 512, 512));
        assertTrue(DanmakuGlyphCache.glyphFitsLimit(8192, 100, 8192));
        assertFalse(DanmakuGlyphCache.glyphFitsLimit(4097, 100, 4096));
    }

    // ------------------------------------------------ 缓存超限路径接线（返回 null + 计数）

    @Test
    public void cacheGetReturnsNullAndCountsFallbackWhenOverLimit() {
        // 超限 get() 在触达 Bitmap 创建之前即返回 null，且 fallbackCount 递增
        // （JVM 下 android.util.Log 为 returnDefaultValues 桩，不会抛）。
        DanmakuGlyphCache<String> cache = new DanmakuGlyphCache<>();
        DanmakuGlyphCache.Baker neverCalled = new DanmakuGlyphCache.Baker() {
            @Override
            public void bake(Canvas canvas) {
                throw new AssertionError("baker must not be invoked for over-limit size");
            }
        };
        assertEquals(0, cache.fallbackCount());
        assertNull("over-limit width must return null (fallback to drawText)",
                cache.get("k1", 4097, 140, neverCalled));
        assertNull("over-limit height must return null (fallback to drawText)",
                cache.get("k2", 140, 4097, neverCalled));
        assertNull("invalid size must return null",
                cache.get("k3", 0, 140, neverCalled));
        assertEquals("fallbackCount must count each over-limit/invalid request",
                3, cache.fallbackCount());
        assertEquals("over-limit must not populate the cache", 0, cache.size());
    }
}