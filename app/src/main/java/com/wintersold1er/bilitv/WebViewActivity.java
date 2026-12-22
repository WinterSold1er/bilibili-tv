package com.wintersold1er.bilitv;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ProgressBar;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

/**
 * H5 WebView 宿主（官方 {@code WebViewActivity} → {@code KFCWebFragmentV2} /
 * {@code BiliWebView} 的复刻）。
 *
 * <p>入口 extras（官方实证）：{@code url}（空/非法 → finish，不崩）、
 * {@code autoFocus}（boolean，默认 false；true 时加载后 requestFocus）、
 * {@code from}（来源标识，仅记录不拼入 URL——官方消费点在混淆层未证实）。
 * {@code trace_id} / {@code theme} 追加未证实 → 不臆造。</p>
 *
 * <p>BACK（官方：先 {@code HybridWebViewV2.onBackPressed()}——未证实，
 * 本复刻无该层——再 {@code canGoBack()} → goBack，否则 finish）：</p>
 *
 * <p>安全：仅允许 {@link H5Url#isAllowedUrl} 的 https URL；进入前统一校验，
 * 加载中亦拦截非 https 的跳转（{@code shouldOverrideUrlLoading}）。</p>
 *
 * <p>刻意不用 {@link ScaledActivityBase}：WebView 需要真实设备视口，
 * 1024×576 设计画布缩放会扭曲网页布局与 JS 视口判定。</p>
 *
 * <p>WebView 设置为合理最小集：官方布局/WebView 配置（JS/DOM/UA/错误页/
 * 标题栏等）在混淆层未证实，故仅开启 JavaScript 与 DOM storage 并注释，
 * 不臆造 UA 覆写、标题栏等。</p>
 */
public class WebViewActivity extends AppCompatActivity {

    private static final String TAG = "WebViewActivity";

    private WebView webView;
    private ProgressBar progressBar;
    private View errorView;
    private String currentUrl;
    private boolean autoFocus;

    /** 启动 H5 宿主；url 由调用方保证（入口处再经 isAllowedUrl 兜底）。 */
    public static void open(Context context, String url) {
        open(context, url, false, null);
    }

    public static void open(Context context, String url, boolean autoFocus, String from) {
        Intent intent = new Intent(context, WebViewActivity.class);
        intent.putExtra(H5Url.EXTRA_URL, url);
        intent.putExtra(H5Url.EXTRA_AUTO_FOCUS, autoFocus);
        if (from != null) {
            intent.putExtra(H5Url.EXTRA_FROM, from);
        }
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent intent = getIntent();
        String url = intent == null ? null : intent.getStringExtra(H5Url.EXTRA_URL);
        autoFocus = intent != null && intent.getBooleanExtra(H5Url.EXTRA_AUTO_FOCUS, false);
        String from = intent == null ? null : intent.getStringExtra(H5Url.EXTRA_FROM);
        if (from != null) {
            Log.i(TAG, "from=" + from);
        }
        if (!H5Url.isAllowedUrl(url)) {
            // 官方：url 空 → finish；本复刻扩展为非法 URL 亦 finish（不崩、不加载）。
            Log.w(TAG, "invalid or empty url, finish");
            finish();
            return;
        }
        currentUrl = url;
        setContentView(R.layout.activity_web);
        webView = findViewById(R.id.web_view);
        progressBar = findViewById(R.id.web_progress);
        errorView = findViewById(R.id.web_error);
        if (webView == null) {
            finish();
            return;
        }
        webView.getSettings().setJavaScriptEnabled(true);
        webView.getSettings().setDomStorageEnabled(true);
        webView.setFocusable(true);
        webView.setFocusableInTouchMode(true);
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String startedUrl, android.graphics.Bitmap favicon) {
                currentUrl = startedUrl;
                showLoading();
            }

            @Override
            public void onPageFinished(WebView view, String finishedUrl) {
                hideLoading();
                if (autoFocus) {
                    webView.requestFocus();
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (request != null && !H5Url.isAllowedUrl(request.getUrl().toString())) {
                    Log.w(TAG, "block non-https navigation: " + request.getUrl());
                    return true; // 拦截：不加载非 https 目标
                }
                return false; // 交给 WebView 自行加载
            }

            @Override
            @Deprecated
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                if (!H5Url.isAllowedUrl(url)) {
                    Log.w(TAG, "block non-https navigation: " + url);
                    return true;
                }
                return false;
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                                        WebResourceError error) {
                if (request != null && request.isForMainFrame()) {
                    showError();
                }
            }

            @Override
            @Deprecated
            public void onReceivedError(WebView view, int errorCode, String description,
                                        String failingUrl) {
                showError();
            }
        });
        View retry = findViewById(R.id.web_retry);
        if (retry != null) {
            retry.setOnClickListener(v -> {
                if (webView != null && H5Url.isAllowedUrl(currentUrl)) {
                    hideError();
                    webView.loadUrl(currentUrl);
                }
            });
        }
        webView.loadUrl(url);
        if (autoFocus) {
            // 窗口焦点未就绪时立即 requestFocus 可能丢失，post 到下一帧再取。
            webView.post(() -> {
                if (webView != null) {
                    webView.requestFocus();
                }
            });
        }
    }

    private void showLoading() {
        if (progressBar != null) {
            progressBar.setVisibility(View.VISIBLE);
        }
        if (errorView != null) {
            errorView.setVisibility(View.GONE);
        }
    }

    private void hideLoading() {
        if (progressBar != null) {
            progressBar.setVisibility(View.GONE);
        }
    }

    private void showError() {
        hideLoading();
        if (errorView != null) {
            errorView.setVisibility(View.VISIBLE);
            View retry = findViewById(R.id.web_retry);
            if (retry != null) {
                retry.requestFocus();
            }
        }
    }

    private void hideError() {
        if (errorView != null) {
            errorView.setVisibility(View.GONE);
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK
                && event.getAction() == KeyEvent.ACTION_DOWN
                && webView != null && webView.canGoBack()) {
            webView.goBack();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            finish();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (webView != null) {
            webView.onPause();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) {
            webView.onResume();
        }
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.stopLoading();
            ViewGroup parent = (ViewGroup) webView.getParent();
            if (parent != null) {
                parent.removeView(webView);
            }
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
