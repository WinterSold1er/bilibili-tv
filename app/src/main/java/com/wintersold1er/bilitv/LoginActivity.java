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
import android.widget.EditText;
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
import java.util.UUID;

/**
 * 登录页（横屏深色，D-pad 可操作）——官方 TV 端单页三模式（LoginDialog 对齐）：
 * 左侧模式列表（扫码登录 / 手机号验证 / 账号密码登录，LoginAdapter 顺序），
 * 模式项获得焦点即切右侧面板（QRView / PhoneNumberView / AccountView，
 * 默认 QR visible、另两 GONE）；右侧面板容器为 cl_function_container。
 * <p>
 * 扫码：passport-tv-login/qrcode/auth_code + poll（保留既有 TvAuthClient
 * 流程与 TvQrStateMachine 状态机）。短信：/key 加密手机号 → sms/send
 * （cid=86、60s 倒计时）→ 6 位码 login/sms。账号：/key 加密用户名/密码
 * （hash+明文 RSA）→ login。成功统一 TvAuthStore.saveTvCredential
 * （access_key/refresh_token/mid/expires_at）+ setResult(RESULT_OK) + finish，
 * 不写 Web AuthSession Cookie。
 * <p>
 * 架构差异：官方为 BaseHalfScreenActivity Dialog + 自研键盘；本页为
 * Activity + 系统 EditText，模式列表用 LinearLayout 代替 RecyclerView。
 * 异常处理：网络/业务失败以中文提示落状态文本，不吞异常、不假成功；
 * onPause/onDestroy 取消轮询与倒计时，请求代次丢弃在途回调；日志脱敏
 * （不打印手机号/密码/验证码/token 明文）。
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
    private View panelQr;
    private View panelSms;
    private View panelAccount;
    private TextView modeQr;
    private TextView modeSms;
    private TextView modeAccount;
    private ImageView qrImage;
    private TextView qrStatus;
    private TextView qrCountdown;
    private TextView qrRetry;
    private EditText etSmsPhone;
    private TextView btnSmsSendCode;
    private EditText etSmsCode;
    private TextView btnSmsLogin;
    private TextView tvSmsStatus;
    private EditText etAccountUsername;
    private EditText etAccountPassword;
    private TextView btnAccountLogin;
    private TextView tvAccountStatus;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final LoginModeStateMachine modeState = new LoginModeStateMachine();
    private final SmsResendGate smsGate = new SmsResendGate(PassportCrypto.RESEND_INTERVAL_MS);
    private final TvQrStateMachine qrState = new TvQrStateMachine(
            TV_QR_POLL_INTERVAL_MS, TV_QR_LOCAL_EXPIRE_MS,
            TV_QR_POLL_MAX_NET_ERRORS, TV_QR_MAX_AUTO_REFRESH);
    /** 请求代次：每次开始新流程/取消时自增，异步回调按代次丢弃过期结果。 */
    private int requestGeneration;
    private boolean paused;
    /** 本次登录会话 id（短信/账号请求共用，官方 login_session_id）。 */
    private String loginSessionId;
    /** 短信/账号在途状态（切模式 reset、onPause resetForPause 保留会话，见 LoginBusyState）。 */
    private final LoginBusyState busyState = new LoginBusyState();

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

    private final Runnable smsCountdownTask = new Runnable() {
        @Override
        public void run() {
            refreshSmsCountdown();
        }
    };

    /** 刷新短信重发倒计时文案（onPause 已停任务，onResume 恢复显示）。 */
    private void refreshSmsCountdown() {
        if (isFinishing() || isDestroyed() || paused) {
            return;
        }
        long remaining = smsGate.remainingMs(System.currentTimeMillis());
        if (remaining > 0L) {
            btnSmsSendCode.setText(getString(R.string.login_sms_send_code_countdown,
                    SmsResendGate.countdownSeconds(remaining)));
            handler.postDelayed(smsCountdownTask, COUNTDOWN_TICK_MS);
        } else {
            btnSmsSendCode.setText(R.string.login_sms_send_code);
        }
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Prefs.init(this);
        TvAuthStore.init(this);
        setContentViewScaled(R.layout.activity_login);
        enterImmersive();
        loginSessionId = UUID.randomUUID().toString().replace("-", "");

        rootView = findViewById(R.id.login_root);
        panelQr = findViewById(R.id.panel_qr);
        panelSms = findViewById(R.id.panel_sms);
        panelAccount = findViewById(R.id.panel_account);
        modeQr = findViewById(R.id.btn_mode_qr);
        modeSms = findViewById(R.id.btn_mode_sms);
        modeAccount = findViewById(R.id.btn_mode_account);
        qrImage = findViewById(R.id.iv_tv_qrcode);
        qrStatus = findViewById(R.id.tv_tv_qr_status);
        qrCountdown = findViewById(R.id.tv_tv_qr_countdown);
        qrRetry = findViewById(R.id.btn_tv_qr_retry);
        etSmsPhone = findViewById(R.id.et_sms_phone);
        btnSmsSendCode = findViewById(R.id.btn_sms_send_code);
        etSmsCode = findViewById(R.id.et_sms_code);
        btnSmsLogin = findViewById(R.id.btn_sms_login);
        tvSmsStatus = findViewById(R.id.tv_sms_status);
        etAccountUsername = findViewById(R.id.et_account_username);
        etAccountPassword = findViewById(R.id.et_account_password);
        btnAccountLogin = findViewById(R.id.btn_account_login);
        tvAccountStatus = findViewById(R.id.tv_account_status);

        rootView.getViewTreeObserver().addOnGlobalLayoutListener(
                new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override
                    public void onGlobalLayout() {
                        int avail = rootView.getHeight();
                        if (avail <= 0) {
                            return;
                        }
                        rootView.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                        fitQrImage(qrImage, avail);
                    }
                });

        bindModeFocus(modeQr, LoginModeStateMachine.Mode.QR);
        bindModeFocus(modeSms, LoginModeStateMachine.Mode.SMS);
        bindModeFocus(modeAccount, LoginModeStateMachine.Mode.ACCOUNT);
        applyModeVisibility(modeState.visibilityFor(LoginModeStateMachine.Mode.QR));

        qrRetry.setOnClickListener(v -> startTvQrFlow(true));
        btnSmsSendCode.setOnClickListener(v -> sendSmsCode());
        btnSmsLogin.setOnClickListener(v -> loginWithSms());
        btnAccountLogin.setOnClickListener(v -> loginWithAccount());

        ensureTouchFocusable(qrRetry);
        ensureTouchFocusable(modeQr);
        ensureTouchFocusable(modeSms);
        ensureTouchFocusable(modeAccount);
        if (!modeQr.requestFocus()) {
            modeQr.post(() -> modeQr.requestFocus());
        }
        startTvQrFlow(true);
    }

    // ---------------------------------------------------------------- 模式切换

    /** 官方 OnFocusChangeListener 语义：仅 hasFocus=true 时切面板。 */
    private void bindModeFocus(final View item, final LoginModeStateMachine.Mode mode) {
        item.setOnFocusChangeListener((v, hasFocus) -> {
            if (!hasFocus) {
                return;
            }
            selectMode(mode);
        });
    }

    private void selectMode(LoginModeStateMachine.Mode mode) {
        if (mode == modeState.current() && panelVisible(mode)) {
            return;
        }
        LoginModeStateMachine.Visibility vis = modeState.onFocusGained(mode);
        applyModeVisibility(vis);
        // 切模式统一复位在途 busy 与短信会话缓存：代次自增使在途回调过期丢弃，
        // 避免发码/登录中切走后 busy 永久锁死、旧 captcha_key/tel_encrypt 串号。
        busyState.reset();
        if (mode == LoginModeStateMachine.Mode.QR) {
            if (!qrState.isPollActive() && qrState.state() != TvQrStateMachine.STATE_LOADING) {
                startTvQrFlow(true);
            }
        } else {
            cancelTvQrSession();
        }
    }

    private boolean panelVisible(LoginModeStateMachine.Mode mode) {
        View p = mode == LoginModeStateMachine.Mode.QR ? panelQr
                : mode == LoginModeStateMachine.Mode.SMS ? panelSms : panelAccount;
        return p != null && p.getVisibility() == View.VISIBLE;
    }

    private void applyModeVisibility(LoginModeStateMachine.Visibility vis) {
        panelQr.setVisibility(vis.qr ? View.VISIBLE : View.GONE);
        panelSms.setVisibility(vis.sms ? View.VISIBLE : View.GONE);
        panelAccount.setVisibility(vis.account ? View.VISIBLE : View.GONE);
    }

    // ---------------------------------------------------------------- TV 端扫码登录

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

        final String localId = TvAuthStore.localId();
        TvAuthClient.requestQrCode(localId, new BiliClient.Callback<TvAuthClient.TvQrCode>() {
            @Override
            public void onSuccess(TvAuthClient.TvQrCode data) {
                if (isFinishing() || isDestroyed() || gen != requestGeneration) {
                    return;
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
                            return;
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

    /** 短信/账号成功统一收尾（与扫码同一字段映射与收尾）；错误按当前模式落面板。 */
    private void handlePassportLoginSuccess(PassportCrypto.AccessToken token,
                                            boolean accountMode) {
        if (token == null || TextUtils.isEmpty(token.accessToken)) {
            showSmsOrAccountError("登录成功但未返回 access_token，请重试", accountMode);
            return;
        }
        long expiresAt = token.expiresAtMillis(System.currentTimeMillis());
        if (!TvAuthStore.saveTvCredential(token.accessToken, token.refreshToken,
                token.mid, expiresAt)) {
            showSmsOrAccountError("TV 凭据保存失败，请重试", accountMode);
            return;
        }
        Log.i(TAG, "tv passport login success: mid=" + token.mid
                + " expiresAt=" + (expiresAt > 0 ? expiresAt : "unknown"));
        Toast.makeText(this, R.string.login_tvqr_status_success, Toast.LENGTH_SHORT).show();
        setResult(RESULT_OK, new Intent());
        finish();
    }

    // ---------------------------------------------------------------- 短信模式

    private void sendSmsCode() {
        if (busyState.isSmsBusy()) {
            return;
        }
        String phone = etSmsPhone.getText() == null
                ? "" : etSmsPhone.getText().toString().trim();
        if (!PassportCrypto.isValidPhone(phone)) {
            tvSmsStatus.setText("请输入正确的手机号（11 位）");
            return;
        }
        // 换号先于冷却判断：与发码缓存手机号不同则作废旧会话并释放
        // 旧号码的 60s 冷却，避免新号码被上一号码冷却连带拦截；
        // 同一手机号仍受 smsGate 冷却约束。
        if (!busyState.smsPhoneMatches(phone)) {
            busyState.reset();
            smsGate.reset();
        }
        if (!smsGate.canSend(System.currentTimeMillis())) {
            tvSmsStatus.setText("请稍后再获取验证码");
            return;
        }
        tvSmsStatus.setText(R.string.login_sms_sending);
        final int gen = busyState.beginSms();
        TvSmsClient.sendCode(phone, TvAuthStore.did16(), loginSessionId,
                TvAuthStore.deviceTouristId(),
                new BiliClient.Callback<PassportCrypto.SmsSendResult>() {
                    @Override
                    public void onSuccess(PassportCrypto.SmsSendResult result) {
                        if (isFinishing() || isDestroyed()
                                || !busyState.finishSms(gen)) {
                            return;
                        }
                        // tel_encrypt 不再嵌套取 key：loginWithCode 在为空时
                        // 重新拉 key 加密，避免旧回调覆盖/静默置 null。
                        busyState.recordSmsSession(gen, result.captchaKey, phone, null);
                        long now = System.currentTimeMillis();
                        smsGate.recordSent(now);
                        tvSmsStatus.setText(R.string.login_sms_code_sent);
                        handler.removeCallbacks(smsCountdownTask);
                        handler.postDelayed(smsCountdownTask, COUNTDOWN_TICK_MS);
                    }

                    @Override
                    public void onError(String reason) {
                        if (isFinishing() || isDestroyed()
                                || !busyState.finishSms(gen)) {
                            return;
                        }
                        tvSmsStatus.setText(reason);
                    }
                });
    }

    private void loginWithSms() {
        if (busyState.isSmsBusy()) {
            return;
        }
        String phone = etSmsPhone.getText() == null
                ? "" : etSmsPhone.getText().toString().trim();
        if (!PassportCrypto.isValidPhone(phone)) {
            tvSmsStatus.setText("请输入正确的手机号（11 位）");
            return;
        }
        String code = etSmsCode.getText() == null
                ? "" : etSmsCode.getText().toString().trim();
        if (!PassportCrypto.isValidSmsCode(code)) {
            tvSmsStatus.setText("请输入 6 位验证码");
            return;
        }
        if (TextUtils.isEmpty(busyState.smsCaptchaKey())) {
            tvSmsStatus.setText("请先获取验证码");
            return;
        }
        if (!busyState.smsPhoneMatches(phone)) {
            // 旧手机号的会话缓存作废并释放重发冷却：新手机号可立即发码，
            // 不被上一号码的 60s 冷却连带拦截。
            busyState.reset();
            smsGate.reset();
            tvSmsStatus.setText("手机号已变更，请重新获取验证码");
            return;
        }
        tvSmsStatus.setText(R.string.login_sms_logging_in);
        final int gen = busyState.beginSms();
        TvSmsClient.loginWithCode(phone, busyState.smsTelEncrypt(), code,
                busyState.smsCaptchaKey(), TvAuthStore.did16(), loginSessionId,
                TvAuthStore.deviceTouristId(),
                new BiliClient.Callback<PassportCrypto.AccessToken>() {
                    @Override
                    public void onSuccess(PassportCrypto.AccessToken token) {
                        if (isFinishing() || isDestroyed()
                                || !busyState.finishSms(gen)) {
                            return;
                        }
                        handlePassportLoginSuccess(token, false);
                    }

                    @Override
                    public void onError(String reason) {
                        if (isFinishing() || isDestroyed()
                                || !busyState.finishSms(gen)) {
                            return;
                        }
                        tvSmsStatus.setText(reason);
                    }
                });
    }

    // ---------------------------------------------------------------- 账号密码模式

    private void loginWithAccount() {
        if (busyState.isAccountBusy()) {
            return;
        }
        String username = etAccountUsername.getText() == null
                ? "" : etAccountUsername.getText().toString().trim();
        String password = etAccountPassword.getText() == null
                ? "" : etAccountPassword.getText().toString();
        if (!PassportCrypto.isValidAccountInput(username, password)) {
            tvAccountStatus.setText("请输入账号和密码");
            return;
        }
        tvAccountStatus.setText(R.string.login_account_logging_in);
        final int gen = busyState.beginAccount();
        TvAccountClient.login(username, password, TvAuthStore.did16(),
                loginSessionId, TvAuthStore.deviceTouristId(),
                new BiliClient.Callback<PassportCrypto.AccessToken>() {
                    @Override
                    public void onSuccess(PassportCrypto.AccessToken token) {
                        if (isFinishing() || isDestroyed()
                                || !busyState.finishAccount(gen)) {
                            return;
                        }
                        handlePassportLoginSuccess(token, true);
                    }

                    @Override
                    public void onError(String reason) {
                        if (isFinishing() || isDestroyed()
                                || !busyState.finishAccount(gen)) {
                            return;
                        }
                        tvAccountStatus.setText(reason);
                    }
                });
    }

    private void showSmsOrAccountError(String message, boolean accountMode) {
        if (accountMode) {
            tvAccountStatus.setText(message);
        } else {
            tvSmsStatus.setText(message);
        }
    }

    private void cancelTvQrSession() {
        requestGeneration++;
        qrState.cancel();
        handler.removeCallbacks(pollTask);
        stopCountdownTicker();
    }

    // ---------------------------------------------------------------- 纯逻辑：TV 扫码状态机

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
            if (modeState.current() == LoginModeStateMachine.Mode.QR) {
                startTvQrFlow(true);
            } else if (modeState.current() == LoginModeStateMachine.Mode.SMS) {
                refreshSmsCountdown();
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        paused = true;
        handler.removeCallbacks(smsCountdownTask);
        // 保留短信会话缓存（resetForPause）：与 SmsResendGate 冷却期一致，
        // 暂停回来已有 captcha_key 仍可登录，不被迫等满 60s 重发。
        busyState.resetForPause();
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
