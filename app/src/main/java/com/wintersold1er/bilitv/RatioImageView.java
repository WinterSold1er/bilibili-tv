package com.wintersold1er.bilitv;

import android.content.Context;
import android.util.AttributeSet;

import androidx.appcompat.widget.AppCompatImageView;

/**
 * 固定宽高比的 ImageView：高度 = 宽度 * 9 / 16（16:9 封面）。
 * 在 measure 阶段强制尺寸，避免 Glide 加载前占位高度不确定导致的布局跳动。
 */
public class RatioImageView extends AppCompatImageView {

    private final float ratioHeightWidth;

    public RatioImageView(Context context, AttributeSet attrs) {
        super(context, attrs);
        this.ratioHeightWidth = 9f / 16f;
    }

    public RatioImageView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        this.ratioHeightWidth = 9f / 16f;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int height = Math.round(width * ratioHeightWidth);
        super.onMeasure(
                MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
    }
}