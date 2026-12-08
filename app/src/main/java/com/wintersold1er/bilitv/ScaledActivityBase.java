package com.wintersold1er.bilitv;

import android.content.Context;
import android.view.View;
import android.widget.FrameLayout;

import androidx.annotation.LayoutRes;
import androidx.appcompat.app.AppCompatActivity;

/**
 * 支持 TV 分辨率适配的 Activity 基类：
 * <ol>
 *   <li>{@link #attachBaseContext(Context)}：densityDpi 固定 240，
 *       保证 dp/sp 尺寸与 1024x576@240 设计基准一致；</li>
 *   <li>{@link #setContentViewScaled(int)}：内容包进 {@link ScaledLayout}
 *       设计画布，按 min(screenW/1024, screenH/576) 等比缩放居中。</li>
 * </ol>
 * 遥控按键/焦点导航与缩放无关（key 事件按焦点派发），无需特殊处理。
 */
public abstract class ScaledActivityBase extends AppCompatActivity {

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(UiScale.forceDesignDensity(newBase));
    }

    /** 替代 setContentView：把布局 inflation 后包进 1024x576 设计画布再设为内容视图。 */
    protected void setContentViewScaled(@LayoutRes int layoutResId) {
        View content = getLayoutInflater().inflate(layoutResId, null);
        ScaledLayout scaled = new ScaledLayout(this);
        scaled.addView(content, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(scaled);
    }
}