package com.wintersold1er.bilitv;

import android.content.Context;
import android.graphics.Color;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

/**
 * 设计画布容器：把唯一子 View 锁定在 {@link UiScale#DESIGN_W_PX} x
 * {@link UiScale#DESIGN_H_PX} px（1024x576，即官方 1024 桶的设计空间）内测量，再按
 * min(screenW/1024, screenH/576) 等比缩放、居中绘制，其余区域由父容器黑底填充。
 *
 * <ul>
 *   <li>1920x1080（TCL 55T7G）→ scale=1.875，画布精确铺满全屏，
 *       物理输出等价官方 1920x1080 桶（tab 70px / 字 40px / 顶栏 210px）。</li>
 *   <li>1280x720@240（5558 回归基准）→ scale=1.25，等价官方 1280 桶。</li>
 * </ul>
 *
 * <p>缩放用 View 变换（scaleX/scaleY + translation，pivot 保持默认中心）实现：
 * 绘制与触摸命中都跟随变换，而 DPAD 遥控按键事件按焦点派发、与 scale 无关，
 * 因此焦点导航/遥控操作不受缩放影响。
 */
public class ScaledLayout extends FrameLayout {

    public ScaledLayout(Context context) {
        super(context);
        init();
    }

    public ScaledLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public ScaledLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        // 黑边填充色（画布外区域）
        setBackgroundColor(Color.BLACK);
        // 子 View 放大后绘制范围超出其布局边界，必须关掉裁剪，
        // 否则放大时只能看到未缩放的画布区域。
        setClipChildren(false);
        setClipToPadding(false);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        // 自身填满窗口（setContentView 的 match_parent）
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = MeasureSpec.getSize(heightMeasureSpec);
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) {
                continue;
            }
            // 直接按画布 EXACTLY 规格测量（含 margin 扣除）。
            // 不用 measureChildWithMargins：实测在 redroid A11/A14 上，子 View
            // 直接 measure 得到正确画布尺寸后，紧接着的 measureChildWithMargins
            // 会把测量结果改回异常旧值（0xN），宽度坍缩为 0、整页黑屏；
            // 疑似框架重复测量保护与 measure 期间 requestLayout 的交互问题。
            ViewGroup.MarginLayoutParams mlp = child.getLayoutParams()
                    instanceof ViewGroup.MarginLayoutParams
                    ? (ViewGroup.MarginLayoutParams) child.getLayoutParams() : null;
            int hPadding = getPaddingLeft() + getPaddingRight()
                    + (mlp != null ? mlp.leftMargin + mlp.rightMargin : 0);
            int vPadding = getPaddingTop() + getPaddingBottom()
                    + (mlp != null ? mlp.topMargin + mlp.bottomMargin : 0);
            int cw = Math.max(0, UiScale.DESIGN_W_PX - hPadding);
            int chh = Math.max(0, UiScale.DESIGN_H_PX - vPadding);
            child.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(chh, MeasureSpec.EXACTLY));
        }
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        applyScale(w, h);
    }

    /** 按当前窗口尺寸重算 scale 与居中偏移；pivot 默认中心，缩放绕画布中心。 */
    private void applyScale(int w, int h) {
        if (w <= 0 || h <= 0) {
            return;
        }
        float scale = Math.min(w / (float) UiScale.DESIGN_W_PX,
                h / (float) UiScale.DESIGN_H_PX);
        // 子 View 位于 (0,0)、尺寸 DESIGN_W_PX x DESIGN_H_PX，绕中心缩放后
        // 中心不动，平移把中心挪到窗口中心即可。
        float tx = w / 2f - UiScale.DESIGN_W_PX / 2f;
        float ty = h / 2f - UiScale.DESIGN_H_PX / 2f;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getScaleX() != scale || child.getScaleY() != scale
                    || child.getTranslationX() != tx || child.getTranslationY() != ty) {
                child.setScaleX(scale);
                child.setScaleY(scale);
                child.setTranslationX(tx);
                child.setTranslationY(ty);
            }
        }
    }
}