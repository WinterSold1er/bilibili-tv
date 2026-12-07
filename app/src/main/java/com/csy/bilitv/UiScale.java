package com.csy.bilitv;

import android.content.Context;
import android.content.res.Configuration;
import android.util.DisplayMetrics;

/**
 * UI 缩放基准（TV 分辨率适配）。
 *
 * <p>设计画布：1280x720 px @ 240dpi（dp = px / 1.5，SPEC 基准）。
 * <ul>
 *   <li>{@link #forceDesignDensity(Context)}：把 Activity base context 的
 *       densityDpi 固定为 240，使布局里的 dp/sp 尺寸与 1280x720@240 设计完全一致
 *       （无论电视真实 density 是 213/240/320）。</li>
 *   <li>{@link ScaledLayout}：把内容锁定在 1280x720px 画布内，按
 *       min(screenW/1280, screenH/720) 等比缩放并居中，黑边填充。
 *       1920x1080 电视 → 1.5x 精确铺满；1280x720@240 → scale=1.0 原样。</li>
 * </ul>
 */
public final class UiScale {

    /** 设计画布宽（px）。 */
    public static final int DESIGN_W_PX = 1280;
    /** 设计画布高（px）。 */
    public static final int DESIGN_H_PX = 720;
    /** 设计基准 densityDpi（1280x720@240dpi）。 */
    public static final int DESIGN_DPI = 240;

    private UiScale() {
    }

    /**
     * 返回 densityDpi 固定为 {@link #DESIGN_DPI} 的新 Context（供
     * Activity.attachBaseContext 使用）。同时按新 density 重算 dp 派生字段
     * （screenWidthDp/screenHeightDp/smallestScreenWidthDp），保持 Configuration 自洽。
     */
    public static Context forceDesignDensity(Context base) {
        Configuration config = new Configuration(base.getResources().getConfiguration());
        DisplayMetrics dm = base.getResources().getDisplayMetrics();
        config.densityDpi = DESIGN_DPI;
        float density = DESIGN_DPI / 160f;
        if (dm.widthPixels > 0 && dm.heightPixels > 0) {
            config.screenWidthDp = (int) (dm.widthPixels / density);
            config.screenHeightDp = (int) (dm.heightPixels / density);
            config.smallestScreenWidthDp =
                    Math.min(config.screenWidthDp, config.screenHeightDp);
        }
        return base.createConfigurationContext(config);
    }
}