package com.wintersold1er.bilitv;

import android.content.Context;
import android.util.AttributeSet;
import android.view.KeyEvent;

import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatEditText;

/**
 * 搜索输入框：TV 遥控器场景下，EditText 默认会吞掉 DPAD_UP/DOWN（光标移动），
 * 导致焦点困在输入框里无法回到 Tab/网格。这里让上下方向键不消费、
 * 冒泡给父容器做焦点搜索；左右键保留给光标在关键词内移动。
 */
public class KeywordEditText extends AppCompatEditText {

    public KeywordEditText(Context context) {
        super(context);
    }

    public KeywordEditText(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    public KeywordEditText(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            // 不消费 → ViewRootImpl 对未处理的方向键执行焦点搜索
            return false;
        }
        return super.onKeyDown(keyCode, event);
    }
}