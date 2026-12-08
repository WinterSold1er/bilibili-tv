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
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.common.BitMatrix;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 登录页（横屏深色，D-pad 可操作）：
 * 1. 扫码登录：passport 二维码接口生成 qrcode_key/url → ZXing 本地生成位图 →
 *    每 2s 轮询（86101 未扫码 / 86090 已扫码 / 86038 过期 / 0 成功），
 *    成功时从响应 Set-Cookie 头提取登录凭据；
 * 2. Cookie 导入：多行输入框粘贴 Cookie → 解析保存 → nav 校验 isLogin；
 *    也支持 adb 注入：am start -n com.wintersold1er.bilitv/.LoginActivity --es cookies "SESSDATA=...; ..."
 * 3. 验证码登录（SmsAuthClient，App 端实证协议）：区号+手机号 → 发送验证码
 *    （60s 倒计时防轰炸）→ 输入验证码 → 登录（必须回传 captcha_key）→
 *    解析 cookie_info 凭据 → 持久化 → nav 校验，成功后与扫码/Cookie 登录同路收尾。
 * 登录成功后 nav 拉取用户信息（大会员状态）缓存，setResult(RESULT_OK) 返回。
 */
public class LoginActivity extends ScaledActivityBase {

    private static final String TAG = "BiliTV.Login";
    /** adb 注入 Cookie 的 intent extra。 */
    public static final String EXTRA_COOKIES = "cookies";

    /** 登录模式：扫码 / Cookie 导入 / 短信验证码。 */
    private static final int MODE_QR = 0;
    private static final int MODE_COOKIE = 1;
    private static final int MODE_SMS = 2;

    /** 发送验证码成功后的重发倒计时（秒）。 */
    private static final int SMS_RESEND_COUNTDOWN_S = 60;

    private static final long QR_POLL_INTERVAL_MS = 2000L;
    private static final int QR_POLL_MAX_NET_ERRORS = 5;

    private LinearLayout panelQr;
    private LinearLayout panelCookie;
    private LinearLayout panelSms;
    private ImageView qrImage;
    private TextView qrStatus;
    private Button qrRetry;
    private EditText cookieEdit;
    private TextView cookieStatus;
    private Button cookieLoginBtn;
    /** 验证码登录面板控件。 */
    private EditText smsCidEdit;
    private EditText smsPhoneEdit;
    private Button smsSendBtn;
    private EditText smsCodeEdit;
    private Button smsLoginBtn;
    private TextView smsStatus;
    /** 发送接口返回的 captcha_key：登录必须回传（缺失 → -400）。 */
    private String smsCaptchaKey;
    /** 发送中防重复点击；倒计时期间按钮禁用。 */
    private boolean smsSending;
    private int smsCountdown;
    private final Runnable smsCountdownTask = new Runnable() {
        @Override
        public void run() {
            smsCountdown--;
            if (smsCountdown <= 0) {
                smsSendBtn.setEnabled(true);
                smsSendBtn.setText(R.string.login_sms_send);
                return;
            }
            smsSendBtn.setText(smsCountdown + "s 后重发");
            handler.postDelayed(this, 1000L);
        }
    };
    /** P2-A：QR 模式初始焦点宿主（模式切换按钮，恒可见）；activity_login.xml
     *  非本任务写范围 → 触摸模式聚焦标志运行时补（ensureTouchFocusable）。 */
    private Button modeQrButton;
    private Button modeSmsButton;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private String qrcodeKey;
    private boolean qrPolling;
    private int qrNetErrors;
    private long qrGeneratedAt;
    /** 二维码本地兜底过期时间：接口若未返回 86038，超过该时间也提示刷新。 */
    private static final long QR_LOCAL_EXPIRE_MS = 5 * 60 * 1000L;
    /** 过期自动刷新的连续上限：防止异常情况下无限重取刷爆接口；手动点“刷新”后重置。 */
    private static final int QR_MAX_AUTO_REFRESH = 2;
    private int qrAutoRefreshes;

    private final Runnable qrPollTask = new Runnable() {
        @Override
        public void run() {
            pollQrcode();
        }
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Prefs.init(this);
        AuthSession.init(this);
        setContentViewScaled(R.layout.activity_login);
        // R-16：登录页沉浸（与 MainActivity 同款 flags：隐藏状态栏+三键导航+immersive sticky）
        enterImmersive();

        panelQr = findViewById(R.id.panel_qr);
        panelCookie = findViewById(R.id.panel_cookie);
        panelSms = findViewById(R.id.panel_sms);
        qrImage = findViewById(R.id.iv_qrcode);
        qrStatus = findViewById(R.id.tv_qr_status);
        qrRetry = findViewById(R.id.btn_qr_retry);
        cookieEdit = findViewById(R.id.et_cookie);
        cookieStatus = findViewById(R.id.tv_cookie_status);
        cookieLoginBtn = findViewById(R.id.btn_cookie_login);
        smsCidEdit = findViewById(R.id.et_sms_cid);
        smsPhoneEdit = findViewById(R.id.et_sms_phone);
        smsSendBtn = findViewById(R.id.btn_sms_send);
        smsCodeEdit = findViewById(R.id.et_sms_code);
        smsLoginBtn = findViewById(R.id.btn_sms_login);
        smsStatus = findViewById(R.id.tv_sms_status);

        // fix-auth G3-02：二维码按可用高度约束——300dp（画布 450px）超出 panel_qr
        // 可用高度，1080p 下白框越过屏幕底部被裁切（位图下缘丢失）。首次有效布局后
        // 收敛为 min(原始边长, panel 实测可用高, ≤55% 设计画布高)——官方 qr.png 白框
        // ≈55% 画布高且四周留白完整。保持正方形；静区随位图等比缩放，
        // 生成/轮询逻辑不变。画布未定尺寸（高=0）时等待下一次布局再收敛。
        panelQr.getViewTreeObserver().addOnGlobalLayoutListener(
                new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override
                    public void onGlobalLayout() {
                        int avail = panelQr.getHeight();
                        if (avail <= 0) {
                            return; // ScaledLayout 画布尚未定尺寸，等下一次布局
                        }
                        panelQr.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                        fitQrToPanel(avail);
                    }
                });

        modeQrButton = findViewById(R.id.btn_mode_qr);
        Button modeQr = modeQrButton;
        Button modeCookie = findViewById(R.id.btn_mode_cookie);
        modeSmsButton = findViewById(R.id.btn_mode_sms);
        modeQr.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showMode(MODE_QR);
            }
        });
        modeCookie.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showMode(MODE_COOKIE);
            }
        });
        modeSmsButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showMode(MODE_SMS);
            }
        });
        qrRetry.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                qrAutoRefreshes = 0; // 手动刷新重置自动刷新计数
                startQrFlow();
            }
        });
        cookieLoginBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                doCookieLogin(cookieEdit.getText().toString());
            }
        });
        smsSendBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                doSendSmsCode();
            }
        });
        smsLoginBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                doSmsLogin();
            }
        });

        // adb 注入：--es cookies "SESSDATA=...; bili_jct=...; DedeUserID=..."
        String injected = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_COOKIES);
        if (!TextUtils.isEmpty(injected)) {
            showMode(MODE_COOKIE);
            cookieEdit.setText(injected.trim());
            doCookieLogin(injected);
        } else {
            showMode(MODE_QR);
            startQrFlow();
        }
    }

    /** 三模式切换：面板显隐 + 初始焦点落位（遥控/触摸均可聚焦）。 */
    private void showMode(int mode) {
        panelQr.setVisibility(mode == MODE_QR ? View.VISIBLE : View.GONE);
        panelCookie.setVisibility(mode == MODE_COOKIE ? View.VISIBLE : View.GONE);
        panelSms.setVisibility(mode == MODE_SMS ? View.VISIBLE : View.GONE);
        if (mode == MODE_COOKIE) {
            ensureTouchFocusable(cookieLoginBtn);
            cookieLoginBtn.requestFocus();
        } else if (mode == MODE_SMS) {
            ensureTouchFocusable(smsPhoneEdit);
            if (!smsPhoneEdit.requestFocus()) {
                smsPhoneEdit.post(new Runnable() {
                    @Override
                    public void run() {
                        smsPhoneEdit.requestFocus();
                    }
                });
            }
        } else {
            // P2-A（replica-audit6 G3-xx）：QR 模式旧实现无初始焦点——遥控进入登录页
            // focused NONE、首按方向键悬空。qrRetry 生成完成前 GONE 不可作初始焦点，
            // 落恒可见的模式切换按钮（QR 模式主交互钮）；onCreate 阶段未布局 →
            // requestFocus 失败时 post 到首布局后重试。
            ensureTouchFocusable(modeQrButton);
            ensureTouchFocusable(qrRetry);
            if (!modeQrButton.requestFocus()) {
                modeQrButton.post(new Runnable() {
                    @Override
                    public void run() {
                        modeQrButton.requestFocus();
                    }
                });
            }
        }
    }

    /** P2-A：TV 遥控初始焦点兜底——触摸模式容器内 focusable 但未设
     *  focusableInTouchMode 的视图 requestFocus 恒 false（MainActivity
     *  requestFocusForPlace 同根因，5557 实证）；布局文件非本任务写范围，
     *  聚焦标志运行时补。TV 应用无触摸焦点交互场景，无副作用。 */
    private static void ensureTouchFocusable(View v) {
        v.setFocusable(true);
        v.setFocusableInTouchMode(true);
    }

    /** P2-A：刷新按钮显隐统一入口——置 VISIBLE 后若焦点悬空（初始焦点请求
     *  失败/焦点丢失）落焦到刷新按钮，避免遥控首按悬空。 */
    private void showQrRetry() {
        qrRetry.setVisibility(View.VISIBLE);
        if (getCurrentFocus() == null) {
            ensureTouchFocusable(qrRetry);
            qrRetry.requestFocus();
        }
    }

    // ---------------------------------------------------------------- 扫码登录

    private void startQrFlow() {
        qrRetry.setVisibility(View.GONE);
        qrStatus.setText("正在生成二维码…");
        qrPolling = false;
        handler.removeCallbacks(qrPollTask);
        BiliClient.qrcodeGenerate(new BiliClient.Callback<Models.QrCode>() {
            @Override
            public void onSuccess(Models.QrCode data) {
                if (data == null || TextUtils.isEmpty(data.qrcode_key)
                        || TextUtils.isEmpty(data.url)) {
                    qrStatus.setText("二维码生成失败，请点击刷新重试");
                    showQrRetry();
                    return;
                }
                qrcodeKey = data.qrcode_key;
                qrGeneratedAt = System.currentTimeMillis();
                qrNetErrors = 0;
                Bitmap bmp = makeQrBitmap(data.url, 640);
                if (bmp == null) {
                    qrStatus.setText("二维码渲染失败，请点击刷新重试");
                    showQrRetry();
                    return;
                }
                qrImage.setImageBitmap(bmp);
                qrStatus.setText("请使用哔哩哔哩 App 扫码");
                showQrRetry(); // 允许随时手动刷新
                qrPolling = true;
                handler.postDelayed(qrPollTask, QR_POLL_INTERVAL_MS);
            }

            @Override
            public void onError(String reason) {
                Log.w(TAG, "qrcode generate failed: " + reason);
                qrStatus.setText("二维码生成失败：" + reason);
                showQrRetry();
            }
        });
    }

    private void pollQrcode() {
        if (!qrPolling || TextUtils.isEmpty(qrcodeKey)) {
            return;
        }
        if (System.currentTimeMillis() - qrGeneratedAt > QR_LOCAL_EXPIRE_MS) {
            qrPolling = false;
            autoRefreshQr("二维码已过期");
            return;
        }
        BiliClient.qrcodePoll(qrcodeKey, new BiliClient.Callback<Models.QrPollResult>() {
            @Override
            public void onSuccess(Models.QrPollResult result) {
                qrNetErrors = 0;
                Log.d(TAG, "qrcode poll code=" + result.code
                        + " msg=" + safe(result.message));
                if (!qrPolling) {
                    return;
                }
                switch (result.code) {
                    case 0: // 登录成功：凭据在 Set-Cookie 头
                        qrPolling = false;
                        handleQrLoginSuccess(result.setCookies);
                        break;
                    case 86101:
                        qrStatus.setText("请使用哔哩哔哩 App 扫码");
                        scheduleNextPoll();
                        break;
                    case 86090:
                        qrStatus.setText("已扫码，请在手机上确认登录");
                        scheduleNextPoll();
                        break;
                    case 86038:
                        qrPolling = false;
                        autoRefreshQr("二维码已过期");
                        break;
                    default:
                        qrStatus.setText("扫码状态异常（" + result.code + " "
                                + safe(result.message) + "），请点击刷新重试");
                        showQrRetry();
                        break;
                }
            }

            @Override
            public void onError(String reason) {
                // 网络抖动不立即判死，连续多次失败才提示刷新
                qrNetErrors++;
                Log.w(TAG, "qrcode poll error (" + qrNetErrors + "): " + reason);
                if (qrNetErrors >= QR_POLL_MAX_NET_ERRORS) {
                    qrPolling = false;
                    qrStatus.setText("网络异常，轮询失败：" + reason + "，请点击刷新重试");
                    showQrRetry();
                } else {
                    scheduleNextPoll();
                }
            }
        });
    }

    private void scheduleNextPoll() {
        handler.removeCallbacks(qrPollTask);
        handler.postDelayed(qrPollTask, QR_POLL_INTERVAL_MS);
    }

    /** 二维码过期：自动重新生成并提示用户；达上限后改为手动刷新，避免无限循环刷接口。 */
    private void autoRefreshQr(String reason) {
        if (qrAutoRefreshes < QR_MAX_AUTO_REFRESH) {
            qrAutoRefreshes++;
            qrStatus.setText(reason + "，正在自动刷新…");
            Toast.makeText(this, reason + "，已自动刷新二维码", Toast.LENGTH_SHORT).show();
            startQrFlow();
        } else {
            qrStatus.setText(reason + "，请点击刷新重试");
            showQrRetry();
        }
    }

    /** 扫码成功：从 Set-Cookie 头提取凭据 → 持久化 → nav 校验。 */
    private void handleQrLoginSuccess(List<String> setCookies) {
        String cookie = AuthSession.cookieFromSetCookieHeaders(setCookies);
        Log.i(TAG, "qrcode login success, cookies parsed: "
                + (cookie == null ? "EMPTY" : cookie.length() + " chars"));
        if (cookie == null) {
            qrStatus.setText("登录成功但未获取到 Cookie，请刷新重试");
            showQrRetry();
            return;
        }
        // 必须先持久化凭据：nav 校验走 AuthSession.getCookieHeader()，
        // 不保存会导致 isLogin=false、永远提示“Cookie 无效或已过期”。
        if (!AuthSession.saveCookieString(cookie)) {
            qrStatus.setText("登录凭据保存失败，请刷新重试");
            showQrRetry();
            return;
        }
        qrStatus.setText("登录成功，正在校验账号…");
        verifyAndFinish(cookie, "扫码登录");
    }

    // ---------------------------------------------------------------- Cookie 导入

    private void doCookieLogin(String raw) {
        cookieLoginBtn.setEnabled(false);
        cookieStatus.setText("正在校验 Cookie…");
        if (!AuthSession.saveCookieString(raw)) {
            cookieLoginBtn.setEnabled(true);
            cookieStatus.setText("Cookie 无效：需包含 SESSDATA、bili_jct、DedeUserID");
            Toast.makeText(this, "Cookie 无效或缺少关键凭据", Toast.LENGTH_SHORT).show();
            return;
        }
        verifyAndFinish(raw, "Cookie 导入");
    }

    // ---------------------------------------------------------------- 验证码登录

    /**
     * 发送验证码：防重复点击（发送中禁用按钮）；成功后保存 captcha_key
     * 并启动 60s 重发倒计时。手机号/验证码等敏感值只进请求，不进日志。
     */
    private void doSendSmsCode() {
        if (smsSending) {
            return;
        }
        String cid = smsCidEdit.getText().toString().trim();
        String tel = smsPhoneEdit.getText().toString().trim();
        if (cid.isEmpty()) {
            cid = "86";
        }
        if (tel.isEmpty()) {
            smsStatus.setText("请输入手机号");
            smsPhoneEdit.requestFocus();
            return;
        }
        smsSending = true;
        smsSendBtn.setEnabled(false);
        smsStatus.setText("正在发送验证码…");
        SmsAuthClient.sendSmsCode(cid, tel, new BiliClient.Callback<String>() {
            @Override
            public void onSuccess(String captchaKey) {
                smsSending = false;
                smsCaptchaKey = captchaKey;
                smsStatus.setText("验证码已发送至手机，5 分钟内有效");
                startSmsCountdown();
            }

            @Override
            public void onError(String reason) {
                smsSending = false;
                smsSendBtn.setEnabled(true);
                smsSendBtn.setText(R.string.login_sms_send);
                smsStatus.setText(reason);
                Log.w(TAG, "send sms code failed: " + reason);
            }
        });
    }

    /** 60s 重发倒计时：期间按钮禁用并显示剩余秒数，归零后恢复。 */
    private void startSmsCountdown() {
        smsCountdown = SMS_RESEND_COUNTDOWN_S;
        smsSendBtn.setEnabled(false);
        smsSendBtn.setText(smsCountdown + "s 后重发");
        handler.removeCallbacks(smsCountdownTask);
        handler.postDelayed(smsCountdownTask, 1000L);
    }

    /**
     * 验证码登录：必须已持有发送接口返回的 captcha_key（缺失 → 引导重新发送）；
     * 成功后持久化凭据并走与扫码/Cookie 登录完全一致的 nav 校验收尾。
     */
    private void doSmsLogin() {
        String cid = smsCidEdit.getText().toString().trim();
        String tel = smsPhoneEdit.getText().toString().trim();
        String code = smsCodeEdit.getText().toString().trim();
        if (TextUtils.isEmpty(smsCaptchaKey)) {
            smsStatus.setText("请先获取验证码");
            return;
        }
        if (cid.isEmpty() || tel.isEmpty() || code.isEmpty()) {
            smsStatus.setText("请输入完整手机号与验证码");
            return;
        }
        smsLoginBtn.setEnabled(false);
        smsStatus.setText("正在登录…");
        SmsAuthClient.loginWithSms(cid, tel, code, smsCaptchaKey,
                new BiliClient.Callback<String>() {
                    @Override
                    public void onSuccess(String cookie) {
                        // 必须先持久化凭据：nav 校验走 AuthSession.getCookieHeader()
                        if (!AuthSession.saveCookieString(cookie)) {
                            smsLoginBtn.setEnabled(true);
                            smsStatus.setText("登录凭据保存失败，请重试");
                            return;
                        }
                        smsStatus.setText("登录成功，正在校验账号…");
                        verifyAndFinish(cookie, "验证码登录");
                    }

                    @Override
                    public void onError(String reason) {
                        smsLoginBtn.setEnabled(true);
                        smsStatus.setText(reason);
                        Log.w(TAG, "sms login failed: " + reason);
                    }
                });
    }

    // ---------------------------------------------------------------- 公共：nav 校验 + 收尾

    /** 用已保存的 Cookie 调 nav：isLogin=true 才缓存用户信息并返回成功。 */
    private void verifyAndFinish(String rawCookie, String from) {
        BiliClient.fetchNav(new BiliClient.Callback<Models.NavData>() {
            @Override
            public void onSuccess(Models.NavData data) {
                if (data == null || !data.isLogin) {
                    onVerifyFailed("Cookie 无效或已过期，请重新获取");
                    return;
                }
                AuthSession.saveNavInfo(data.uname, data.face, data.vipStatus,
                        data.vipType, data.vipDueDate);
                Log.i(TAG, from + " success: uname=" + data.uname
                        + " vipStatus=" + data.vipStatus + " vipType=" + data.vipType);
                Toast.makeText(LoginActivity.this,
                        "登录成功：" + safe(data.uname), Toast.LENGTH_SHORT).show();
                setResult(RESULT_OK, new Intent());
                finish();
            }

            @Override
            public void onError(String reason) {
                Log.w(TAG, from + " nav verify failed: " + reason);
                onVerifyFailed("登录校验失败：" + reason);
            }
        });
    }

    private void onVerifyFailed(String message) {
        // 校验失败说明 Cookie 无效/过期：清掉刚保存的凭据，避免留下半登录态
        AuthSession.clear();
        cookieLoginBtn.setEnabled(true);
        smsLoginBtn.setEnabled(true);
        cookieStatus.setText(message);
        qrStatus.setText(message);
        smsStatus.setText(message);
        showQrRetry();
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    // ---------------------------------------------------------------- 工具

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    /** ZXing 本地生成二维码位图（黑底白块反转：白底黑码更适合扫码）。 */
    @Nullable
    /** fix-auth G3-02：二维码方形边长收敛——min(当前 300dp 边长, panel 可用高,
     *  ≤55% 设计画布高)。官方 qr.png 白框 ≈55% 画布高、底部留白完整；55% 亦满足
     *  「≤60% 屏高」审计建议。白底+8dp padding 与位图 MARGIN=4 静区不变。 */
    private void fitQrToPanel(int availPx) {
        if (qrImage == null) {
            return;
        }
        int maxByDesign = (int) (UiScale.DESIGN_H_PX * 0.55f);
        android.view.ViewGroup.LayoutParams lp = qrImage.getLayoutParams();
        int cur = lp.height;
        int side = Math.min(cur, Math.min(availPx, maxByDesign));
        if (side > 0 && side != cur) {
            lp.width = side;
            lp.height = side;
            qrImage.setLayoutParams(lp);
        }
    }

    private static Bitmap makeQrBitmap(String content, int sizePx) {
        try {
            Map<com.google.zxing.EncodeHintType, Object> hints =
                    new EnumMap<>(com.google.zxing.EncodeHintType.class);
            hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
            // QR 规范静区至少 4 个模块；纠错等级 M（15% 冗余，扫码鲁棒性/密度平衡）
            hints.put(EncodeHintType.MARGIN, 4);
            hints.put(EncodeHintType.ERROR_CORRECTION,
                    com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M);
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
        } catch (WriterException e) {
            Log.w(TAG, "qr bitmap failed", e);
            return null;
        }
    }

    @Override
    protected void onDestroy() {
        qrPolling = false;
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