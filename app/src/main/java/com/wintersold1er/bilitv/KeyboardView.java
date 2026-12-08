package com.wintersold1er.bilitv;

import android.content.Context;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * P0⑧ 搜索页自定义键盘（GM-036：官方 off_search.xml 6x6 字母数字键盘精确复刻）。
 *
 * <p>官方规格（1184x720 窗口 dump → 复刻画布 1280x720@240，px 直用，dp=px/1.5）：
 * <ul>
 *   <li>键 {@code text_view} 34x34px → 22.67x22.67dp；</li>
 *   <li>x 坐标 51/94/136/179/221/264（步进 42.5px）、y 坐标 221/264/307/350/393/436（步进 43px）；</li>
 *   <li>布局：row1 A-F / row2 G-L / row3 M-R / row4 S-X / row5 Y Z 1-4 / row6 5-0。</li>
 * </ul>
 *
 * <p>遥控：键可聚焦，D-pad 按几何位置寻焦（规则网格 → 方向键即网格导航），
 * OK/DPAD_CENTER 触发 {@link Listener#onChar(char)}。硬件键盘字符输入由
 * SearchActivity dispatchKeyEvent 接管（与本视图互不干扰）。
 */
public class KeyboardView extends FrameLayout {

    /** 键盘事件回调（字母/数字键）。清空/退格由 SearchActivity 的功能键直接处理。 */
    public interface Listener {
        void onChar(char c);
    }

    /** 官方键位布局（off_search.xml text_view 实测）。 */
    private static final String[] ROWS = {
            "ABCDEF", "GHIJKL", "MNOPQR", "STUVWX", "YZ1234", "567890",
    };
    /** 键 x 坐标（px）：官方 text_view 实测 51/94/136/179/222/264（cell 48 起、混合步进 42/43，键内偏 +3）。 */
    private static final int[] KEY_X_PX = {51, 94, 136, 179, 222, 264};
    /** 键 y 坐标（px）：起 221，步进 43。键尺寸 34x34px。 */
    private static final int[] KEY_Y_PX = {221, 264, 307, 350, 393, 436};

    private Listener listener;

    public KeyboardView(Context context) {
        super(context);
        buildKeys();
    }

    public KeyboardView(Context context, AttributeSet attrs) {
        super(context, attrs);
        buildKeys();
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    /** 首个键（A）：供 Activity 初始聚焦。 */
    public TextView firstKey() {
        return (TextView) getChildAt(0);
    }

    private void buildKeys() {
        for (int r = 0; r < ROWS.length; r++) {
            String row = ROWS[r];
            for (int c = 0; c < row.length(); c++) {
                final char ch = row.charAt(c);
                TextView key = new TextView(getContext());
                key.setId(R.id.text_view); // 与官方 resource-id 同名，便于 dump 对照
                key.setText(String.valueOf(ch));
                key.setGravity(Gravity.CENTER);
                key.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                key.setTextColor(getResources().getColorStateList(R.color.histfav_tab_text));
                key.setBackgroundResource(R.drawable.bg_key);
                key.setFocusable(true);
                key.setFocusableInTouchMode(true); // 5557 触摸模式窗口：focusable 不足以获焦
                key.setOnClickListener(v -> {
                    if (listener != null) {
                        listener.onChar(ch);
                    }
                });
                // LayoutParams 单位为 px：画布密度强制 240（UiScale），直接用官方 px 值
                // 保证 dump bounds 与官方逐项一致（键 34x34、x 起 51 步进 42.5、y 起 221 步进 43）。
                LayoutParams lp = new LayoutParams(34, 34);
                lp.leftMargin = KEY_X_PX[c];
                lp.topMargin = KEY_Y_PX[r];
                addView(key, lp);
            }
        }
    }
}