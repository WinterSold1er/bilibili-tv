package com.wintersold1er.bilitv;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.util.Log;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 弹幕字形位图缓存（DanmakuView 的 onDraw 性能支撑）。
 *
 * <p>背景：DanmakuView.onDraw 每帧对在屏每条弹幕做两次 canvas.drawText
 * （半透黑 STROKE 描边 + 填充色），且每条都改同一 Paint 的色/字号/描边宽——
 * 每帧 80×2 次 CJK 文本栅格化 + Paint 状态翻动是弹幕帧时间的主体成本
 * （真机/模拟器实测 ON vs OFF 单帧成本差见交付报告）。
 *
 * <p>做法：把「文本 + 字号桶 + 颜色 + 不透明度」唯一确定的一条弹幕
 * （描边与填充一次烘进同一张位图）预渲染成 ARGB_8888 Bitmap，
 * onDraw 退化为逐条 drawBitmap（纯位图 blit，无文本栅格化、无 Paint 翻动）。
 *
 * <p>上限与淘汰（防 4K 电视字号放大后位图爆内存）：
 * <ul>
 *   <li>条目数封顶 {@link #MAX_ENTRIES}；</li>
 *   <li>总像素封顶 {@link #MAX_TOTAL_PIXELS}（超限按 LRU 顺序淘汰最旧条目）；</li>
 *   <li>单条位图尺寸超限 / 创建失败 → 返回 null，调用方降级回逐帧 drawText
 *       （不吞异常：首次失败记日志，之后仅计数）；</li>
 *   <li>淘汰只丢引用、<b>不 recycle</b>：被淘汰位图可能仍被在屏 ActiveDanmaku
 *       引用，recycle 会导致「Canvas: trying to use a recycled bitmap」崩溃。</li>
 * </ul>
 *
 * <p>key 由调用方构造（文本 + 字号桶 + 颜色 + 不透明度百分比）；
 * 不透明度/字号缩放变化时调用方负责 {@link #clear()}（不透明度烘进位图）。
 *
 * <p>线程：与 DanmakuView 一致，全部主线程调用。
 */
final class DanmakuGlyphCache<K> {

    private static final String TAG = "BiliTV.Danmaku";

    /** 缓存条目数上限（弹幕文本重复率高，少量热条目即可覆盖高峰同屏 80 条）。 */
    static final int MAX_ENTRIES = 64;
    /**
     * 总像素上限（ARGB_8888 = 4 字节/像素 → 16MB 封顶）。与 4K 全倍率烘焙的
     * 自洽性：4K（3.75×）典型 10 字弹幕位图 ≈940×140≈13 万 px，泳道排他后
     * 典型同屏 ≤18 条 ≈240 万 px，预算尚余 ~160 万 px 给 LRU 周转；被淘汰
     * 位图只丢引用不 recycle（可能仍被在屏项引用），峰值由「在屏引用 +
     * 缓存内预算」双重有界（实测峰值见交付报告）。
     */
    static final long MAX_TOTAL_PIXELS = 4_000_000L;
    /**
     * 单条位图宽/高上限：受 GPU 纹理尺寸上限约束，取 4096（P2-B）。
     * 不少电视 SoC 的 GL_MAX_TEXTURE_SIZE = 4096：超限位图 HWUI 可能分片/
     * 降采样/上传失败，表现为弹幕缺笔画、错位或不显示。4K（bakeScale 3.75）
     * 下 ≈50 个中文字（×3.75≈4500px 宽）即超 4096，触发降级 drawText
     * （正确性优先：不截断文本、不缩小字号冒充）。判定纯函数见
     * {@link #glyphFitsLimit(int, int, int)}。
     */
    static final int MAX_GLYPH_DIM = 4096;

    /** accessOrder=true 的 LinkedHashMap 即 LRU：get 命中自动移到表尾，表头最旧。 */
    private final LinkedHashMap<K, Bitmap> lru =
            new LinkedHashMap<>(16, 0.75f, true);
    private long totalPixels;
    /** 降级计数与首败日志节流（不吞异常但防刷屏）。 */
    private int fallbackCount;
    private boolean firstFailureLogged;

    /**
     * 取（或烘）一条弹幕位图。
     *
     * @param key      唯一键（文本+字号桶+颜色+不透明度）
     * @param widthPx  位图宽（含描边 padding，已乘超采样倍率）
     * @param heightPx 位图高（含描边 padding，已乘超采样倍率）
     * @param baker    在给定 Canvas 上绘制（坐标/ Paint 由调用方的烘焙 Paint 决定）
     * @return 位图；尺寸超限或创建失败返回 null（调用方降级 drawText）
     */
    Bitmap get(K key, int widthPx, int heightPx, Baker baker) {
        if (!glyphFitsLimit(widthPx, heightPx, MAX_GLYPH_DIM)) {
            countFallback("dim " + widthPx + "x" + heightPx);
            return null;
        }
        Bitmap hit = lru.get(key);
        if (hit != null) {
            return hit;
        }
        Bitmap bmp;
        try {
            bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888);
        } catch (Throwable t) { // OOM / 尺寸非法：降级而非崩溃
            countFallback("createBitmap: " + t);
            return null;
        }
        try {
            baker.bake(new Canvas(bmp));
        } catch (Throwable t) {
            countFallback("bake: " + t);
            return null;
        }
        lru.put(key, bmp);
        totalPixels += (long) widthPx * heightPx;
        while (lru.size() > MAX_ENTRIES || totalPixels > MAX_TOTAL_PIXELS) {
            Iterator<Map.Entry<K, Bitmap>> it = lru.entrySet().iterator();
            if (!it.hasNext()) {
                break;
            }
            Map.Entry<K, Bitmap> oldest = it.next();
            it.remove();
            totalPixels -= (long) oldest.getValue().getWidth() * oldest.getValue().getHeight();
        }
        return bmp;
    }

    /**
     * 纯函数：烘焙尺寸是否可烘（P2-B，GPU 纹理上限判定）。
     * 任一维 ≤0（未测量/非法）或任一维 &gt; maxDim → 不可烘，调用方降级
     * drawText。与 {@link #get} 的前置校验同源；抽出供单测覆盖边界
     * （正好等于上限可烘、超 1px 不可烘、极端长文本、高度超限）。
     */
    static boolean glyphFitsLimit(int gw, int gh, int maxDim) {
        return gw > 0 && gh > 0 && gw <= maxDim && gh <= maxDim;
    }

    /** 清空缓存（不透明度/字号缩放变化、视图销毁时调用；只丢引用不 recycle）。 */
    void clear() {
        lru.clear();
        totalPixels = 0;
    }

    /** 缓存条目数（日志/验收用）。 */
    int size() {
        return lru.size();
    }

    /** 降级回 drawText 的累计次数（日志/验收用）。 */
    int fallbackCount() {
        return fallbackCount;
    }

    private void countFallback(String why) {
        fallbackCount++;
        if (!firstFailureLogged) {
            firstFailureLogged = true;
            Log.w(TAG, "glyph cache fallback to drawText, first cause: " + why);
        }
    }

    /** 烘焙回调：在位图 Canvas 上画好一条弹幕（描边+填充）。 */
    interface Baker {
        void bake(Canvas canvas);
    }
}