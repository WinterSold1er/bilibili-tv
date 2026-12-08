package com.wintersold1er.bilitv;

import android.content.Context;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.animation.AlphaAnimation;
import android.view.animation.Animation;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 直播实时弹幕列表覆盖层：画面右下区域展示最近 N 条弹幕，
 * 半透明深色底、白字 + 彩色用户名（颜色取弹幕 info[0][3]），新消息追加、
 * 超出上限移除最旧条目。不抢焦点、不拦截遥控器按键（TV 适配）。
 *
 * <p>仅在直播模式且弹幕开启时可见；由 PlayerActivity 控制显隐与清理。
 */
public class LiveDanmakuOverlay extends LinearLayout {

    /** 最多保留的弹幕条数（8~10 条区间，保证 720p 下不遮挡画面主体）。 */
    private static final int MAX_ITEMS = 9;
    private static final int MAX_TEXT_LEN = 60;

    private final Handler main = new Handler(Looper.getMainLooper());

    public LiveDanmakuOverlay(Context context) {
        this(context, null);
    }

    public LiveDanmakuOverlay(Context context, AttributeSet attrs) {
        super(context, attrs);
        setOrientation(VERTICAL);
        setFocusable(false);
        setFocusableInTouchMode(false);
        setClickable(false);
        setLongClickable(false);
        // 半透明深色圆角底（与代码内边距一致，XML 不再重复设置背景）
        setBackgroundResource(R.drawable.player_live_danmaku_bg);
        int pad = dp(10);
        setPadding(pad, pad, pad, pad);
        setGravity(Gravity.BOTTOM);
    }

    /**
     * 追加一条弹幕（非主线程调用自动转投主线程）。
     *
     * @param text  弹幕文本（info[1]）
     * @param user  用户名（info[2][1]）
     * @param color 弹幕颜色（十进制 RGB，info[0][3]），用于用户名着色
     */
    public void addDanmaku(final String text, final String user, final int color) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(() -> addDanmaku(text, user, color));
            return;
        }
        if (getVisibility() != VISIBLE || text == null || text.isEmpty()) {
            return; // 隐藏状态下不堆积
        }
        TextView row = new TextView(getContext());
        row.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        row.setMaxLines(1);
        row.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.setPadding(0, dp(2), 0, dp(2));

        String shown = text.length() > MAX_TEXT_LEN
                ? text.substring(0, MAX_TEXT_LEN) + "…" : text;
        String shownUser = (user == null || user.isEmpty()) ? "游客" : user;
        SpannableStringBuilder sb = new SpannableStringBuilder();
        int userStart = sb.length();
        sb.append(shownUser).append("：");
        sb.append(shown);
        sb.setSpan(new ForegroundColorSpan(color == 0 ? Color.WHITE : color),
                userStart, userStart + shownUser.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        row.setText(sb);
        row.setTextColor(Color.WHITE);

        addView(row);
        // 淡入
        AlphaAnimation anim = new AlphaAnimation(0f, 1f);
        anim.setDuration(250);
        row.startAnimation(anim);
        // 超出上限移除最旧
        while (getChildCount() > MAX_ITEMS) {
            removeViewAt(0);
        }
    }

    /** 清空（切房间/退出直播）。 */
    public void clear() {
        removeAllViews();
    }

    private int dp(float value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }
}