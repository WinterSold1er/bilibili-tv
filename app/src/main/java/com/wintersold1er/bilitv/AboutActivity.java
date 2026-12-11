package com.wintersold1er.bilitv;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

/**
 * 关于页（官方 AboutActivity / activity_about=0x7f0c001c 独立全屏 Activity 惯例，
 * 结构与尺寸复刻，reviewer-8 核实）：标题「关于我们」25.6px→17.07sp、logo 位
 * （文字占位——官方 logo 素材不得使用，版权风险）、正文 14.93px→9.95sp +
 * lineSpacingExtra 5.33px→3.55dp + 左右 margin 160px→106.67dp、4 个信息/协议
 * 按钮 128x42.67px→85.33x28.44dp + 14.93px→9.95sp、版本号行。
 *
 * <p>官方口径约束：官方文案主体含「广东南方新媒体/哔哩哔哩」等主体性表述，
 * 本应用非其产品，禁止原样搬运（冒用主体 + 版权风险）→ 正文自撰（≤120 字，
 * 首屏含「非官方第三方客户端，与哔哩哔哩官方无关」声明，见 strings.xml
 * about_body）。</p>
 *
 * <p>入口：账号页「常用设置」→ 关于我们（MainActivity.buildMinePage 接线）。
 * 4 钮：用户协议/隐私政策/未成年人保护 → {@link LegalTextActivity}；
 * 第 4 钮「检查更新」——本客户端未接入在线更新服务，仅 Toast 告知，
 * 不伪造「已是最新版本」（与资产/权益说明对话框同「不造数据」口径）。
 * D-pad 初始焦点落首钮（显式 requestFocus + post 兜底，同 LiveSquareActivity/
 * ExitConfirmDialog 口径）；BACK 退出回账号页（默认 finish）。</p>
 */
public class AboutActivity extends ScaledActivityBase {

    /** 初始焦点重试 Handler：复用单一实例（避免每次重试新建，reviewer-12 风格项）。 */
    private final Handler focusHandler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentViewScaled(R.layout.page_about);

        // 版本号行：BuildConfig.VERSION_NAME（build.gradle buildConfig=true）。
        TextView version = findViewById(R.id.about_version);
        if (version != null) {
            version.setText(getString(R.string.about_version_fmt, BuildConfig.VERSION_NAME));
        }

        findViewById(R.id.btn_about_agreement).setOnClickListener(v ->
                LegalTextActivity.open(this,
                        R.string.legal_agreement_title, R.string.legal_agreement_body));
        findViewById(R.id.btn_about_privacy).setOnClickListener(v ->
                LegalTextActivity.open(this,
                        R.string.legal_privacy_title, R.string.legal_privacy_body));
        findViewById(R.id.btn_about_minor).setOnClickListener(v ->
                LegalTextActivity.open(this,
                        R.string.legal_minor_title, R.string.legal_minor_body));
        findViewById(R.id.btn_about_update).setOnClickListener(v ->
                Toast.makeText(this, R.string.about_update_toast, Toast.LENGTH_SHORT).show());

        // 初始焦点落首钮（不依赖默认焦点搜索）。5556 实测 onCreate 单次
        // requestFocus 不生效（窗口焦点未就绪）→ 同 LiveSquareActivity.
        // focusFirstGroupItem 口径：postDelayed 重试至多 5 次 + requestFocusFromTouch
        // 兜底，杜绝开页 FOCUSED: NONE。
        final View first = findViewById(R.id.btn_about_agreement);
        if (first != null) {
            if (!first.requestFocus()) {
                scheduleEntryFocusRetry(first, 0);
            }
        }
    }

    /** 初始焦点重试（至多 5 次、间隔 100ms；requestFocusFromTouch 兜底）。 */
    private void scheduleEntryFocusRetry(final View target, final int attempt) {
        if (attempt >= 5) {
            return;
        }
        focusHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (target.requestFocus()) {
                    return;
                }
                if (target.requestFocusFromTouch()) {
                    return;
                }
                scheduleEntryFocusRetry(target, attempt + 1);
            }
        }, 100);
    }

    @Override
    protected void onDestroy() {
        // 清理未执行的焦点重试回调，避免 Activity 销毁后 Handler 仍持有引用。
        focusHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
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
