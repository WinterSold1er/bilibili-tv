package com.wintersold1er.bilitv;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

/**
 * 登录页（横屏深色，D-pad 可操作）——仅保留哔哩哔哩官方 TV 端扫码登录：
 * 进入页面自动申请二维码（passport-tv-login/qrcode/auth_code，
 * local_id+ts+appkey+sign）→ 本地 ZXing 渲染居中二维码 → 每 3s 轮询
 * poll（86039 未扫码继续 / 86038 已失效 / 0 成功返回 data.access_token）。
 * 成功后 access_key 存独立 prefs（TvAuthStore/bilitv_tv_auth），
 * setResult(RESULT_OK) 并关闭页面。
 *
 * 异常处理：
 * - 网络连续失败达到阈值、签名错误（-3）、参数错误（-400）等终态提示并转为手动刷新；
 * - 二维码本地有效期倒计时归零时自动刷新（上限后转手动），手动刷新重置自动计数；
 * - onPause/onDestroy 取消轮询与倒计时，请求代次序号丢弃在途异步回调。
 */
public class LoginActivity extends ScaledActivityBase {

    private static final String TAG = "BiliTV.Login";

    /** TV 扫码轮询间隔：官方建议 ≥3s。 */
    static final long TV_QR_POLL_INTERVAL_MS = 3000L;
    /** 连续网络失败阈值：达到后停止轮询并提示手动刷新。 */
    static final int TV_QR_POLL_MAX_NET_ERRORS = 5;
    /** 二维码本地兜底有效期：服务端有效期 ≥7min，取 6min 保守值。 */
    static final long TV_QR_LOCAL_EXPIRE_MS = 6 * 60 * 1000L;
    /** 过期自动刷新连续上限：防止异常情况下无限重取刷爆接口；手动刷新重置。 */
    static final int TV_QR_MAX_AUTO_REFRESH = 2;
    /** 二维码位图边长（px）。 */
    private static final int QR_BITMAP_SIZE_PX = 640;
    /** 有效期倒计时刷新间隔。 */
    private static final long COUNTDOWN_TICK_MS = 1000L;

    private LinearLayout rootView;
    private ImageView qrImage;
    private TextView qrStatus;
    private TextView qrCountdown;
    private TextView qrRetry;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final TvQrStateMachine qrState = new TvQrStateMachine(
            TV_QR_POLL_INTERVAL_MS, TV_QR_LOCAL_EXPIRE_MS,
            TV_QR_POLL_MAX_NET_ERRORS, TV_QR_MAX_AUTO_REFRESH);
    /** 请求代次：每次开始新流程/取消时自增，异步回调按代次丢弃过期结果。 */
    private int requestGeneration;
    private boolean paused;

    private final Runnable pollTask = new Runnable() {
        @Override
        public void run() {
            pollTvQrcode();
        }
    };

    private final Runnable countdownTask = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed() || !qrState.isPollActive()) {
                return;
            }
            long now = System.currentTimeMillis();
            TvQrStateMachine.Step expiry = qrState.checkExpiry(now);
            if (expiry.action != TvQrStateMachine.ACT_NONE) {
                applyStep(expiry, requestGeneration);
                return;
            }
            updateCountdown(requestGeneration);
            handler.postDelayed(this, COUNTDOWN_TICK_MS);
        }
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Prefs.init(this);
        TvAuthStore.init(this);
        setContentViewScaled(R.layout.activity_login);
        // R-16：登录页沉浸（与 MainActivity 同款 flags：隐藏状态栏+三键导航+immersive sticky）
        enterImmersive();

        rootView = findViewById(R.id.login_root);
        qrImage = findViewById(R.id.iv_tv_qrcode);
        qrStatus = findViewById(R.id.tv_tv_qr_status);
        qrCountdown = findViewById(R.id.tv_tv_qr_countdown);
        qrRetry = findViewById(R.id.btn_tv_qr_retry);

        // 二维码按可用高度约束：1024x576 画布下避免大尺寸二维码越过屏幕底部裁切；
        // 首次有效布局后收敛为 min(原始边长, 根布局可用高, ≤55% 设计画布高)，保持正方形。
        rootView.getViewTreeObserver().addOnGlobalLayoutListener(
                new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override
                    public void onGlobalLayout() {
                        int avail = rootView.getHeight();
                        if (avail <= 0) {
                            return; // ScaledLayout 画布尚未定尺寸，等下一次布局
                        }
                        rootView.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                        fitQrImage(qrImage, avail);
                    }
                });

        qrRetry.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startTvQrFlow(true); // 手动刷新重置自动刷新计数
            }
        });

        ensureTouchFocusable(qrRetry);
        if (!qrRetry.requestFocus()) {
            qrRetry.post(new Runnable() {
                @Override
                public void run() {
                    qrRetry.requestFocus();
                }
            });
        }

        startTvQrFlow(true);
    }

    // ---------------------------------------------------------------- TV 端扫码登录

    /**
     * TV 扫码登录流程入口：申请二维码 → 渲染 → 起轮询（≥3s）。
     * local_id 由 {@link TvAuthStore#localId()} 持久化保证稳定（申请/轮询同会话）。
     *
     * @param manual true=用户手动刷新/首次进入（重置自动刷新计数）；
     *               false=二维码过期自动重取（保留自动刷新计数用于上限保护）
     */
    private void startTvQrFlow(boolean manual) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        handler.removeCallbacks(pollTask);
        stopCountdownTicker();
        final int gen = ++requestGeneration;
        qrState.beginRequest(manual);
        qrStatus.setText(R.string.login_tvqr_status_loading);
        qrCountdown.setText("");
        qrImage.setImageBitmap(null);

        ensureTouchFocusable(qrRetry);
        if (getCurrentFocus() == null) {
            if (!qrRetry.requestFocus()) {
                qrRetry.post(new Runnable() {
                    @Override
                    public void run() {
                        qrRetry.requestFocus();
                    }
                });
            }
        }

        final String localId = TvAuthStore.localId();
        TvAuthClient.requestQrCode(localId, new BiliClient.Callback<TvAuthClient.TvQrCode>() {
            @Override
            public void onSuccess(TvAuthClient.TvQrCode data) {
                if (isFinishing() || isDestroyed() || gen != requestGeneration) {
                    return; // 页面已退出/已开始新流程：丢弃过期回调
                }
                if (qrState.state() != TvQrStateMachine.STATE_LOADING) {
                    return;
                }
                TvQrStateMachine.Step step = qrState.onQrLoaded(data, System.currentTimeMillis());
                if (step.action == TvQrStateMachine.ACT_POLL) {
                    Bitmap bmp = makeQrBitmap(data.url, QR_BITMAP_SIZE_PX);
                    if (bmp == null) {
                        step = qrState.onQrRenderFailed();
                    } else {
                        qrImage.setImageBitmap(bmp);
                    }
                }
                applyStep(step, gen);
            }

            @Override
            public void onError(String reason) {
                if (isFinishing() || isDestroyed() || gen != requestGeneration) {
                    return;
                }
                applyStep(qrState.onQrLoadError(reason), gen);
            }
        });
    }

    /** 轮询二维码状态（间隔 ≥3s，自续 postDelayed；每步状态由纯状态机判定）。 */
    private void pollTvQrcode() {
        if (isFinishing() || isDestroyed() || !qrState.isPollActive()) {
            return;
        }
        final int gen = requestGeneration;
        TvQrStateMachine.Step expiry = qrState.checkExpiry(System.currentTimeMillis());
        if (expiry.action != TvQrStateMachine.ACT_NONE) {
            applyStep(expiry, gen);
            return;
        }
        final String authCode = qrState.authCode();
        TvAuthClient.pollQrCode(TvAuthStore.localId(), authCode,
                new BiliClient.Callback<TvAuthClient.TvPollResult>() {
                    @Override
                    public void onSuccess(TvAuthClient.TvPollResult result) {
                        if (isFinishing() || isDestroyed() || gen != requestGeneration) {
                            return; // 已取消（离开页面/开始新流程）或异步迟到：丢弃
                        }
                        TvQrStateMachine.Step step =
                                qrState.onPollResult(result, System.currentTimeMillis());
                        if (step.action == TvQrStateMachine.ACT_SUCCESS) {
                            handleTvLoginSuccess(result);
                        } else {
                            applyStep(step, gen);
                        }
                    }

                    @Override
                    public void onError(String reason) {
                        if (isFinishing() || isDestroyed() || gen != requestGeneration) {
                            return;
                        }
                        applyStep(qrState.onPollError(reason, System.currentTimeMillis()), gen);
                    }
                });
    }

    /** 应用状态机步骤到 UI / 定时器（代次不符或页面销毁时忽略）。 */
    private void applyStep(TvQrStateMachine.Step step, int gen) {
        if (step == null || step.action == TvQrStateMachine.ACT_NONE) {
            return;
        }
        if (gen != requestGeneration || isFinishing() || isDestroyed()) {
            return;
        }
        switch (step.action) {
            case TvQrStateMachine.ACT_POLL:
                qrStatus.setText(step.status);
                handler.removeCallbacks(pollTask);
                handler.postDelayed(pollTask, step.delayMs);
                startCountdownTicker(gen);
                break;
            case TvQrStateMachine.ACT_REFRESH:
                qrStatus.setText(step.status);
                qrCountdown.setText("");
                Toast.makeText(this, "二维码已过期，已自动刷新", Toast.LENGTH_SHORT).show();
                startTvQrFlow(false);
                break;
            case TvQrStateMachine.ACT_FAIL:
                qrStatus.setText(step.status);
                qrCountdown.setText("");
                handler.removeCallbacks(pollTask);
                stopCountdownTicker();
                if (getCurrentFocus() == null) {
                    ensureTouchFocusable(qrRetry);
                    qrRetry.requestFocus();
                }
                break;
            default:
                break;
        }
    }

    private void startCountdownTicker(final int gen) {
        handler.removeCallbacks(countdownTask);
        updateCountdown(gen);
        handler.postDelayed(countdownTask, COUNTDOWN_TICK_MS);
    }

    private void stopCountdownTicker() {
        handler.removeCallbacks(countdownTask);
    }

    private void updateCountdown(int gen) {
        if (gen != requestGeneration) {
            return;
        }
        long remaining = qrState.remainingMs(System.currentTimeMillis());
        if (remaining <= 0L) {
            qrCountdown.setText(R.string.login_tvqr_expired);
        } else {
            qrCountdown.setText(getString(R.string.login_tvqr_countdown,
                    TvQrStateMachine.formatDuration(remaining)));
        }
    }

    /**
     * TV 登录成功：access_key（= access_token）+ 过期时间存 TvAuthStore
     * （独立 prefs 文件 bilitv_tv_auth）——绝不触碰 Web Cookie 存储。
     * access_key 不进日志、不进 UI。
     */
    private void handleTvLoginSuccess(TvAuthClient.TvPollResult result) {
        handler.removeCallbacks(pollTask);
        stopCountdownTicker();
        if (result == null || TextUtils.isEmpty(result.accessToken)) {
            applyStep(qrState.onStorageFailed("登录成功但未返回 access_key，请刷新重试"),
                    requestGeneration);
            return;
        }
        long expiresAt = result.expiresIn > 0
                ? System.currentTimeMillis() + result.expiresIn * 1000L : 0L;
        if (!TvAuthStore.saveTvCredential(result.accessToken, result.refreshToken,
                result.mid, expiresAt)) {
            applyStep(qrState.onStorageFailed("TV 凭据保存失败，请刷新重试"),
                    requestGeneration);
            return;
        }
        qrStatus.setText(R.string.login_tvqr_status_success);
        qrCountdown.setText("");
        Log.i(TAG, "tv qr login success: mid=" + result.mid
                + " expiresAt=" + (expiresAt > 0 ? expiresAt : "unknown"));
        Toast.makeText(this, R.string.login_tvqr_status_success, Toast.LENGTH_SHORT).show();
        setResult(RESULT_OK, new Intent());
        finish();
    }

    /** 取消当前 TV 扫码轮询/倒计时并使在途异步回调失效（离页/销毁/新流程）。 */
    private void cancelTvQrSession() {
        requestGeneration++;
        qrState.cancel();
        handler.removeCallbacks(pollTask);
        stopCountdownTicker();
    }

    // ---------------------------------------------------------------- 纯逻辑：TV 扫码状态机

    /**
     * TV 扫码登录状态机（无 Android API 依赖，JVM 单测可直接验证）：
     * - {@link #STATE_LOADING} --申请成功--> {@link #STATE_WAITING}
     * - WAITING --86039--> WAITING（继续轮询）
     * - WAITING --86038/本地超时--> 自动刷新（≤maxAutoRefreshes）或 ERROR（手动刷新）
     * - WAITING --0 + access_token--> SUCCESS；0 缺 access_token 按失败处理
     * - WAITING ---3/-400/其他业务码/网络失败达阈值--> ERROR（停止轮询，等手动刷新）
     */
    static final class TvQrStateMachine {

        static final int STATE_IDLE = 0;
        static final int STATE_LOADING = 1;
        static final int STATE_WAITING = 2;
        static final int STATE_ERROR = 3;
        static final int STATE_SUCCESS = 4;

        static final int ACT_NONE = 0;
        static final int ACT_POLL = 1;
        static final int ACT_REFRESH = 2;
        static final int ACT_SUCCESS = 3;
        static final int ACT_FAIL = 4;

        static final class Step {
            final int action;
            final String status;
            final long delayMs;

            Step(int action, String status, long delayMs) {
                this.action = action;
                this.status = status;
                this.delayMs = delayMs;
            }
        }

        private static final Step NONE = new Step(ACT_NONE, "", 0L);

        private final long pollIntervalMs;
        private final long localExpireMs;
        private final int maxNetErrors;
        private final int maxAutoRefreshes;

        private int state = STATE_IDLE;
        private int netErrors;
        private int autoRefreshes;
        private long generatedAt;
        private String authCode;

        TvQrStateMachine(long pollIntervalMs, long localExpireMs,
                         int maxNetErrors, int maxAutoRefreshes) {
            if (pollIntervalMs <= 0L || localExpireMs <= 0L
                    || maxNetErrors <= 0 || maxAutoRefreshes < 0) {
                throw new IllegalArgumentException("登录状态机参数无效");
            }
            this.pollIntervalMs = pollIntervalMs;
            this.localExpireMs = localExpireMs;
            this.maxNetErrors = maxNetErrors;
            this.maxAutoRefreshes = maxAutoRefreshes;
        }

        int state() {
            return state;
        }

        int netErrors() {
            return netErrors;
        }

        int autoRefreshes() {
            return autoRefreshes;
        }

        String authCode() {
            return authCode;
        }

        boolean isPollActive() {
            return state == STATE_WAITING && !isBlank(authCode);
        }

        /** 开始申请二维码；manual=true 重置自动刷新计数。 */
        void beginRequest(boolean manual) {
            if (manual) {
                autoRefreshes = 0;
            }
            authCode = null;
            generatedAt = 0L;
            netErrors = 0;
            state = STATE_LOADING;
        }

        /** 二维码申请响应到达：校验成功字段后进入轮询等待态。 */
        Step onQrLoaded(TvAuthClient.TvQrCode data, long now) {
            if (state != STATE_LOADING) {
                return NONE; // 已取消/过期回调
            }
            if (data == null || isBlank(data.authCode) || isBlank(data.url)) {
                state = STATE_ERROR;
                return new Step(ACT_FAIL, "二维码生成失败，请点击刷新重试", 0L);
            }
            authCode = data.authCode;
            generatedAt = now;
            netErrors = 0;
            state = STATE_WAITING;
            return new Step(ACT_POLL, "请使用哔哩哔哩手机客户端扫码登录", pollIntervalMs);
        }

        /** 二维码申请失败（网络/HTTP/业务错误）。 */
        Step onQrLoadError(String reason) {
            if (state != STATE_LOADING) {
                return NONE;
            }
            authCode = null;
            state = STATE_ERROR;
            return new Step(ACT_FAIL, "二维码生成失败：" + safe(reason), 0L);
        }

        /** 二维码位图渲染失败（ZXing 异常）。 */
        Step onQrRenderFailed() {
            authCode = null;
            state = STATE_ERROR;
            return new Step(ACT_FAIL, "二维码渲染失败，请点击刷新重试", 0L);
        }

        /** 轮询响应状态码判定（86039/86038/0/-3/其他业务码）。 */
        Step onPollResult(TvAuthClient.TvPollResult result, long now) {
            if (state != STATE_WAITING || isBlank(authCode)) {
                return NONE;
            }
            if (isExpired(now)) {
                return expire();
            }
            if (result == null) {
                return onPollError("响应解析失败", now);
            }
            switch (result.code) {
                case TvAuthClient.POLL_OK: // 0：成功，凭据在 data.access_token
                    if (isBlank(result.accessToken)) {
                        authCode = null;
                        state = STATE_ERROR;
                        return new Step(ACT_FAIL,
                                "登录成功但未返回 access_key，请刷新重试", 0L);
                    }
                    state = STATE_SUCCESS;
                    return new Step(ACT_SUCCESS, "登录成功", 0L);
                case TvAuthClient.POLL_NOT_SCANNED: // 86039：未扫码，继续等
                    netErrors = 0;
                    return new Step(ACT_POLL, "请使用哔哩哔哩手机客户端扫码登录",
                            pollIntervalMs);
                case TvAuthClient.POLL_EXPIRED: // 86038：已失效
                    return expire();
                case TvAuthClient.CODE_SIGN_ERROR: // -3：签名错误，确定性失败
                    authCode = null;
                    state = STATE_ERROR;
                    return new Step(ACT_FAIL, "签名校验失败（-3），请点击刷新重试", 0L);
                default: {
                    String terminal = TvAuthClient.pollTerminalFailure(result);
                    authCode = null;
                    state = STATE_ERROR;
                    if (terminal != null) {
                        return new Step(ACT_FAIL, terminal, 0L);
                    }
                    return new Step(ACT_FAIL, "扫码状态异常（" + result.code + " "
                            + safe(result.message) + "），请点击刷新重试", 0L);
                }
            }
        }

        /** 轮询网络错误：连续失败达阈值才终止，否则继续（成功响应会清零计数）。 */
        Step onPollError(String reason, long now) {
            if (state != STATE_WAITING || isBlank(authCode)) {
                return NONE;
            }
            if (isExpired(now)) {
                return expire();
            }
            netErrors++;
            if (netErrors >= maxNetErrors) {
                authCode = null;
                state = STATE_ERROR;
                return new Step(ACT_FAIL, "网络异常，轮询失败：" + safe(reason)
                        + "，请点击刷新重试", 0L);
            }
            return new Step(ACT_POLL, "网络异常，正在重试…", pollIntervalMs);
        }

        /** 有效期检查（倒计时 tick / 轮询前调用）：到期按过期处理。 */
        Step checkExpiry(long now) {
            if (state != STATE_WAITING || isBlank(authCode)) {
                return NONE;
            }
            if (!isExpired(now)) {
                return NONE;
            }
            return expire();
        }

        /** 凭据保存失败（写 prefs 失败或成功响应缺 access_key）。 */
        Step onStorageFailed(String message) {
            authCode = null;
            state = STATE_ERROR;
            return new Step(ACT_FAIL,
                    isBlank(message) ? "TV 凭据保存失败，请刷新重试" : message, 0L);
        }

        /** 取消会话（离页/销毁）：清状态与凭据码，后续迟到回调均为 NONE。 */
        void cancel() {
            authCode = null;
            generatedAt = 0L;
            netErrors = 0;
            state = STATE_IDLE;
        }

        /** 二维码剩余有效期（毫秒）；非等待态返回 0。 */
        long remainingMs(long now) {
            if (state != STATE_WAITING || generatedAt <= 0L) {
                return 0L;
            }
            long elapsed = now - generatedAt;
            if (elapsed <= 0L) {
                return localExpireMs;
            }
            return Math.max(0L, localExpireMs - elapsed);
        }

        private boolean isExpired(long now) {
            return generatedAt > 0L && now - generatedAt >= localExpireMs;
        }

        private Step expire() {
            if (autoRefreshes < maxAutoRefreshes) {
                autoRefreshes++;
                authCode = null;
                state = STATE_LOADING;
                return new Step(ACT_REFRESH, "二维码已过期，正在自动刷新…", 0L);
            }
            authCode = null;
            state = STATE_ERROR;
            return new Step(ACT_FAIL, "二维码已过期，请点击刷新重试", 0L);
        }

        /** 倒计时显示格式 mm:ss（向下取整；负数按 00:00）。 */
        static String formatDuration(long ms) {
            long totalSec = Math.max(0L, ms / 1000L);
            return String.format(Locale.US, "%02d:%02d", totalSec / 60L, totalSec % 60L);
        }

        private static boolean isBlank(String s) {
            return s == null || s.trim().isEmpty();
        }

        private static String safe(String s) {
            return s == null ? "" : s;
        }
    }

    // ---------------------------------------------------------------- 工具

    /** 二维码方形边长收敛：min(当前边长, 可用高, ≤55% 设计画布高)；白框+静区完整。 */
    private void fitQrImage(ImageView img, int availPx) {
        if (img == null) {
            return;
        }
        int maxByDesign = (int) (UiScale.DESIGN_H_PX * 0.55f);
        android.view.ViewGroup.LayoutParams lp = img.getLayoutParams();
        int cur = lp.height;
        int side = Math.min(cur, Math.min(availPx, maxByDesign));
        if (side > 0 && side != cur) {
            lp.width = side;
            lp.height = side;
            img.setLayoutParams(lp);
        }
    }

    /** TV 遥控初始焦点兜底：触摸模式容器内需 focusableInTouchMode 才能 requestFocus。 */
    private static void ensureTouchFocusable(View v) {
        v.setFocusable(true);
        v.setFocusableInTouchMode(true);
    }

    private static Bitmap makeQrBitmap(String content, int sizePx) {
        try {
            Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
            hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
            // QR 规范静区至少 4 个模块；纠错等级 M（15% 冗余，扫码鲁棒性/密度平衡）
            hints.put(EncodeHintType.MARGIN, 4);
            hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
            BitMatrix matrix = new QRCodeWriter().encode(
                    content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints);
            int w = matrix.getWidth();
            int h = matrix.getHeight();
            int[] pixels = new int[w * h];
            for (int y = 0; y < h; y++) {
                int offset = y * w;
                for (int x = 0; x < w; x++) {
                    pixels[offset + x] = matrix.get(x, y) ? Color.BLACK : Color.WHITE;
                }
            }
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            bmp.setPixels(pixels, 0, w, 0, 0, w, h);
            return bmp;
        } catch (WriterException | RuntimeException e) {
            Log.w(TAG, "qr bitmap failed", e);
            return null;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (paused) {
            paused = false;
            // 从后台返回登录页：重新申请二维码并开始轮询（停止期间旧码已取消）
            startTvQrFlow(true);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        paused = true;
        cancelTvQrSession();
    }

    @Override
    protected void onDestroy() {
        cancelTvQrSession();
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            enterImmersive();
        }
    }

    /** R-16：与 MainActivity.enterImmersive 同款 flags（状态栏+导航栏沉浸）。 */
    private void enterImmersive() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }
}
