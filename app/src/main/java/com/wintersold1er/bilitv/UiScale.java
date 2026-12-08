package com.wintersold1er.bilitv;

import android.content.Context;
import android.content.res.Configuration;
import android.util.DisplayMetrics;

/**
 * UI 缩放基准（TV 分辨率适配）。
 *
 * <p>设计画布：1024x576 px @ 240dpi（dp = px / 1.5；资源设计空间 = 官方 1024 桶）。
 * <ul>
 *   <li>{@link #forceDesignDensity(Context)}：把 Activity base context 的
 *       densityDpi 固定为 240，使布局里的 dp/sp 尺寸与 1024x576@240 设计完全一致
 *       （无论电视真实 density 是 213/240/320）。</li>
 *   <li>{@link ScaledLayout}：把内容锁定在 1024x576px 画布内，按
 *       min(screenW/1024, screenH/576) 等比缩放并居中，黑边填充。
 *       1920x1080 电视 → 1.875x 精确铺满（等价官方 1920 桶）；
 *       1280x720@240 → 1.25x（等价官方 1280 桶）。</li>
 * </ul>
 */
public final class UiScale {

    /**
     * 设计画布宽（px）。
     *
     * 取 1024 而非 1280：res/dimens.xml 的全部数值是从 iBiliTV 官方
     * values-nodpi-1024x600/768 桶（scale=W/1920=0.5333）实测像素 ÷1.5 得来的，
     * 即资源的设计空间天然是 1024x576（= 1920x1080 桶 × 0.5333）。
     * 此前画布误标为 1280x720，导致 1920x1080 屏上 scale=1.5，
     * 所有元素只渲染出官方 1920 桶的 0.8 倍（右侧留出 (1280-1024)×1.5=384px 黑带）。
     * 改为 1024x576 后：1920x1080 → scale=min(1920/1024,1080/576)=1.875，
     * 物理输出 = 官方桶值 × (1024/1920) × 1.875 = 官方桶值 × 1.0，精确等价；
     * 1280x720 → scale=1.25，等价官方 1280x672/800 桶（W/1920=0.6667）。
     */
    public static final int DESIGN_W_PX = 1024;
    /** 设计画布高（px），与 {@link #DESIGN_W_PX} 保持 16:9。 */
    public static final int DESIGN_H_PX = 576;
    /** 设计基准 densityDpi（1024x576@240dpi）。 */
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