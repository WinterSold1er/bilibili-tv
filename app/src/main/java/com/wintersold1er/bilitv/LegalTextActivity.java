package com.wintersold1er.bilitv;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

/**
 * 协议/隐私页（官方 UserAgreementActivity / UserPrivacyActivity / 儿童模式族
 * 独立全屏 Activity 惯例；结构复刻官方 0x7f0c0063，reviewer-8 核实）：
 * 标题 25.6px→17.07sp、ScrollView 左右 margin 160px→106.67dp、正文
 * 17.07px→11.38sp + lineSpacingExtra（官方正文 19.2/17.07px 两级字号；
 * 本页正文单级排版，段落以换行分隔）。
 *
 * <p>标题与正文经 Intent extra 传入（{@link #open}）：用户协议/隐私政策/
 * 未成年人保护三篇摘要自撰（strings.xml）——官方文案主体含「广东南方
 * 新媒体/哔哩哔哩」主体性表述，禁止原样搬运（冒用主体 + 版权风险）；
 * 不加外链/官方 H5 URL。</p>
 *
 * <p>D-pad：UP/DOWN 逐行、PAGE_UP/PAGE_DOWN 逐屏滚动正文——本页无其它
 * 可聚焦控件，在 dispatchKeyEvent 层消费（同 LiveSquareActivity 末卡 DOWN
 * 钳制的按键派发口径）。BACK 退出回账号页（默认 finish；「我的」覆盖页
 * 保留在 MainActivity 窗口内，恢复后仍在）。</p>
 */
public class LegalTextActivity extends ScaledActivityBase {

    /** Intent extra：页面标题（字符串）。 */
    public static final String EXTRA_TITLE = "extra_title";
    /** Intent extra：正文（字符串）。 */
    public static final String EXTRA_BODY = "extra_body";

    private ScrollView scroll;
    private TextView bodyText;

    /** 入口：打开指定协议页（标题/正文取字符串资源）。 */
    public static void open(Context context, int titleResId, int bodyResId) {
        Intent intent = new Intent(context, LegalTextActivity.class);
        intent.putExtra(EXTRA_TITLE, context.getString(titleResId));
        intent.putExtra(EXTRA_BODY, context.getString(bodyResId));
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentViewScaled(R.layout.page_legal);

        TextView title = findViewById(R.id.legal_title);
        scroll = findViewById(R.id.legal_scroll);
        bodyText = findViewById(R.id.legal_body);

        Intent intent = getIntent();
        String titleText = intent == null ? null : intent.getStringExtra(EXTRA_TITLE);
        String body = intent == null ? null : intent.getStringExtra(EXTRA_BODY);
        // extra 缺失（异常拉起）→ 兜底文案，不崩溃不留白。
        if (title != null) {
            title.setText(TextUtils.isEmpty(titleText)
                    ? getString(R.string.legal_default_title) : titleText);
        }
        if (bodyText != null) {
            bodyText.setText(TextUtils.isEmpty(body)
                    ? getString(R.string.legal_default_body) : body);
        }
    }

    /**
     * D-pad 滚动：UP/DOWN 逐行、PAGE_UP/PAGE_DOWN 逐屏。仅在正文超出视口
     * （子视图高 > 视口高；ScrollView 未公开 scrollRange API，以子视图高判定）
     * 时消费——内容不足一屏时放行（无副作用）。
     */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (event.getAction() == KeyEvent.ACTION_DOWN && scroll != null) {
            View content = scroll.getChildAt(0);
            boolean scrollable = content != null && content.getHeight() > scroll.getHeight();
            if (scrollable) {
                switch (code) {
                    case KeyEvent.KEYCODE_DPAD_DOWN:
                        scroll.scrollBy(0, scrollStep());
                        return true;
                    case KeyEvent.KEYCODE_DPAD_UP:
                        scroll.scrollBy(0, -scrollStep());
                        return true;
                    case KeyEvent.KEYCODE_PAGE_DOWN:
                        scroll.scrollBy(0, scroll.getHeight());
                        return true;
                    case KeyEvent.KEYCODE_PAGE_UP:
                        scroll.scrollBy(0, -scroll.getHeight());
                        return true;
                    default:
                        break;
                }
            }
        }
        return super.dispatchKeyEvent(event);
    }

    /** 单行滚动步长：正文行高；行高不可得（未布局）时兜底 12dp。 */
    private int scrollStep() {
        int line = bodyText != null ? bodyText.getLineHeight() : 0;
        int fallback = Math.round(12f * getResources().getDisplayMetrics().density);
        return Math.max(line, fallback);
    }

    // ---------------------------------------------------------------- 沉浸式

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            // 同 LiveSquareActivity/HistFavBase 口径：隐藏系统栏（IMMERSIVE_STICKY）。
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }
}