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
 * 4. TV 端扫码登录（TvAuthClient/TvAuthStore，官方 TV 客户端 passport-tv-login
 *    协议，2026-12 探测实证）：申请二维码（local_id+ts+appkey+sign）→ 每 3s 轮询
 *    （86039 未扫码 / 86038 失效自动重取 / 0 成功）→ data.access_token 即 TV
 *    access_key，存独立 prefs 文件 bilitv_tv_auth——与 Web Cookie 登录
 *    （AuthSession/bilitv_auth）并存互不覆盖；onPause/onDestroy 取消轮询不泄漏。
 * 5. Intent extras（可选，不改既有流程）：cookies=adb Cookie 注入（见上 2）；
 *    mode=tv_qr 进入页面自动定位 TV 扫码登录模式（fix-tv-login-cta：播放页
 *    「追番需要 TV 端登录」引导面板「去登录」跳转携带）。
 * 登录成功后 nav 拉取用户信息（大会员状态）缓存，setResult(RESULT_OK) 返回。
 */
public class LoginActivity extends ScaledActivityBase {

    private static final String TAG = "BiliTV.Login";
    /** adb 注入 Cookie 的 intent extra。 */
    public static final String EXTRA_COOKIES = "cookies";
    /**
     * fix-tv-login-cta：指定初始登录模式的 intent extra（可选；取值见
     * {@link #EXTRA_MODE_TV_QR}。不传时保持既有默认——QR 扫码模式入口不变）。
     */
    public static final String EXTRA_MODE = "mode";
    /**
     * {@link #EXTRA_MODE} 取值：进入页面自动定位 TV 扫码登录模式（等价点击
     * 「TV 扫码登录」模式按钮：showMode(MODE_TV_QR) + startTvQrFlow()）。
     * 播放页「追番需要 TV 端登录」引导面板「去登录」跳转携带（仅新增可选 extra
     * 处理，不改既有登录流程）。
     */
    public static final String EXTRA_MODE_TV_QR = "tv_qr";

    /** 登录模式：扫码 / Cookie 导入 / 短信验证码 / TV 端扫码。 */
    private static final int MODE_QR = 0;
    private static final int MODE_COOKIE = 1;
    private static final int MODE_SMS = 2;
    private static final int MODE_TV_QR = 3;

    /** 发送验证码成功后的重发倒计时（秒）。 */
    private static final int SMS_RESEND_COUNTDOWN_S = 60;

    private static final long QR_POLL_INTERVAL_MS = 2000L;
    private static final int QR_POLL_MAX_NET_ERRORS = 5;

    /** TV 扫码轮询间隔：官方建议 ≥3s（探测报告 §6 风险提示）。 */
    private static final long TV_QR_POLL_INTERVAL_MS = 3000L;
    private static final int TV_QR_POLL_MAX_NET_ERRORS = 5;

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
    /** TV 端扫码登录面板控件（模式按钮恒可见，作 TV 模式初始焦点宿主）。 */
    private Button modeTvQrButton;
    private LinearLayout panelTvQr;
    private ImageView tvQrImage;
    private TextView tvQrStatus;
    private Button tvQrRetry;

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

    // ---- TV 端扫码登录状态（轮询状态机 + 取消控制）----
    /** 当前二维码会话的一次性 auth_code（轮询参数；非凭据，可安全持有）。 */
    private String tvAuthCode;
    private boolean tvQrPolling;
    private int tvQrNetErrors;
    private long tvQrGeneratedAt;
    /** 二维码本地兜底过期：服务端有效期 ≥7min（探测报告 §6），取 6min 保守值。 */
    private static final long TV_QR_LOCAL_EXPIRE_MS = 6 * 60 * 1000L;
    private int tvQrAutoRefreshes;

    private final Runnable tvQrPollTask = new Runnable() {
        @Override
        public void run() {
            pollTvQrcode();
        }
    };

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
        TvAuthStore.init(this);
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
        modeTvQrButton = findViewById(R.id.btn_mode_tvqr);
        panelTvQr = findViewById(R.id.panel_tvqr);
        tvQrImage = findViewById(R.id.iv_tv_qrcode);
        tvQrStatus = findViewById(R.id.tv_tv_qr_status);
        tvQrRetry = findViewById(R.id.btn_tv_qr_retry);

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

        // TV 扫码面板同款高度收敛（fix-auth G3-02 同根因）：panel_tvqr 初始 GONE，
        // 首次可见布局后按实测可用高收敛二维码边长。
        panelTvQr.getViewTreeObserver().addOnGlobalLayoutListener(
                new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override
                    public void onGlobalLayout() {
                        int avail = panelTvQr.getHeight();
                        if (avail <= 0) {
                            return; // 尚未布局，等下一次
                        }
                        panelTvQr.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                        fitQrImage(tvQrImage, avail);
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
        modeTvQrButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showMode(MODE_TV_QR);
                startTvQrFlow();
            }
        });
        tvQrRetry.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tvQrAutoRefreshes = 0; // 手动刷新重置自动刷新计数
                startTvQrFlow();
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
        String modeExtra = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_MODE);
        if (!TextUtils.isEmpty(injected)) {
            showMode(MODE_COOKIE);
            cookieEdit.setText(injected.trim());
            doCookieLogin(injected);
        } else if (EXTRA_MODE_TV_QR.equals(modeExtra)) {
            // fix-tv-login-cta：可选 extra mode=tv_qr——进入页面自动定位 TV 扫码登录
            // 模式（等价点击「TV 扫码登录」模式按钮：showMode + startTvQrFlow 起轮询）。
            // 优先于默认 QR 模式、让位于 Cookie 注入（adb 注入语义不变）；既有流程不变。
            showMode(MODE_TV_QR);
            startTvQrFlow();
        } else {
            showMode(MODE_QR);
            startQrFlow();
        }
    }

    /** 四模式切换：面板显隐 + 初始焦点落位（遥控/触摸均可聚焦）。 */
    private void showMode(int mode) {
        panelQr.setVisibility(mode == MODE_QR ? View.VISIBLE : View.GONE);
        panelCookie.setVisibility(mode == MODE_COOKIE ? View.VISIBLE : View.GONE);
        panelSms.setVisibility(mode == MODE_SMS ? View.VISIBLE : View.GONE);
        panelTvQr.setVisibility(mode == MODE_TV_QR ? View.VISIBLE : View.GONE);
        if (mode != MODE_TV_QR) {
            // 切离 TV 模式立即停轮询（Web QR 轮询维持既有行为，不在本任务改动）
            cancelTvQrPolling();
        }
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
        } else if (mode == MODE_TV_QR) {
            // 与 QR 模式同款焦点兜底：落恒可见的模式按钮，防遥控首按悬空
            ensureTouchFocusable(modeTvQrButton);
            if (!modeTvQrButton.requestFocus()) {
                modeTvQrButton.post(new Runnable() {
                    @Override
                    public void run() {
                        modeTvQrButton.requestFocus();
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

    /** TV 扫码面板刷新按钮显隐（与 showQrRetry 同款焦点兜底）。 */
    private void showTvQrRetry() {
        tvQrRetry.setVisibility(View.VISIBLE);
        if (getCurrentFocus() == null) {
            ensureTouchFocusable(tvQrRetry);
            tvQrRetry.requestFocus();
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

    // ---------------------------------------------------------------- TV 端扫码登录

    /**
     * TV 扫码登录流程入口：申请二维码 → 渲染 → 起轮询（≥3s）。
     * 已有有效 TV 凭据时不重复申请，直接提示并可手动重新扫码。
     * local_id 由 {@link TvAuthStore#localId()} 持久化保证稳定（申请/轮询同会话）。
     */
    private void startTvQrFlow() {
        tvQrRetry.setVisibility(View.GONE);
        tvQrPolling = false;
        handler.removeCallbacks(tvQrPollTask);
        if (TvAuthStore.isValid()) {
            tvQrStatus.setText("TV 端已登录（凭据有效），可重新扫码更换凭据");
            showTvQrRetry();
            return;
        }
        tvQrStatus.setText("正在生成二维码…");
        final String localId = TvAuthStore.localId();
        TvAuthClient.requestQrCode(localId, new BiliClient.Callback<TvAuthClient.TvQrCode>() {
            @Override
            public void onSuccess(TvAuthClient.TvQrCode data) {
                if (isFinishing() || isDestroyed()) {
                    return; // 页面已退出：不更新 UI、不起轮询
                }
                if (panelTvQr.getVisibility() != View.VISIBLE) {
                    return; // 请求在途时已切离 TV 模式：丢弃，不起轮询
                }
                if (data == null || TextUtils.isEmpty(data.authCode)
                        || TextUtils.isEmpty(data.url)) {
                    tvQrStatus.setText("二维码生成失败，请点击刷新重试");
                    showTvQrRetry();
                    return;
                }
                tvAuthCode = data.authCode;
                tvQrGeneratedAt = System.currentTimeMillis();
                tvQrNetErrors = 0;
                // 复用现有 Web 扫码的 ZXing 渲染（白底黑码 + MARGIN=4 静区 + 纠错 M）
                Bitmap bmp = makeQrBitmap(data.url, 640);
                if (bmp == null) {
                    tvQrStatus.setText("二维码渲染失败，请点击刷新重试");
                    showTvQrRetry();
                    return;
                }
                tvQrImage.setImageBitmap(bmp);
                tvQrStatus.setText("请使用哔哩哔哩 App 扫码（TV 登录）");
                showTvQrRetry(); // 允许随时手动刷新
                tvQrPolling = true;
                handler.postDelayed(tvQrPollTask, TV_QR_POLL_INTERVAL_MS);
            }

            @Override
            public void onError(String reason) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                Log.w(TAG, "tv qrcode generate failed: " + reason);
                tvQrStatus.setText("二维码生成失败：" + reason);
                showTvQrRetry();
            }
        });
    }

    /**
     * TV 轮询状态机（间隔 ≥3s，自续 postDelayed）：
     * 86039 未扫码 → 继续；86038 已失效 → 自动重取二维码（上限后转手动）；
     * 0 → 保存 access_key 收尾；-3 → 签名错误（明确日志，停止轮询）；
     * 网络错误 → 连续多次才判死，否则继续；其他业务码 → 提示刷新。
     */
    private void pollTvQrcode() {
        if (!tvQrPolling || TextUtils.isEmpty(tvAuthCode)) {
            return;
        }
        if (System.currentTimeMillis() - tvQrGeneratedAt > TV_QR_LOCAL_EXPIRE_MS) {
            tvQrPolling = false;
            autoRefreshTvQr("二维码已过期");
            return;
        }
        TvAuthClient.pollQrCode(TvAuthStore.localId(), tvAuthCode,
                new BiliClient.Callback<TvAuthClient.TvPollResult>() {
            @Override
            public void onSuccess(TvAuthClient.TvPollResult result) {
                if (isFinishing() || isDestroyed() || !tvQrPolling) {
                    return; // 已取消（离开页面/切模式）或异步迟到：丢弃
                }
                tvQrNetErrors = 0;
                // 日志只打 code，绝不打响应体（成功响应含 access_key）
                switch (result.code) {
                    case TvAuthClient.POLL_OK: // 0：成功，凭据在 data.access_token
                        tvQrPolling = false;
                        handleTvLoginSuccess(result);
                        break;
                    case TvAuthClient.POLL_NOT_SCANNED: // 86039：未扫码，继续等
                        tvQrStatus.setText("请使用哔哩哔哩 App 扫码（TV 登录）");
                        scheduleNextTvPoll();
                        break;
                    case TvAuthClient.POLL_EXPIRED: // 86038：已失效，重新申请
                        tvQrPolling = false;
                        autoRefreshTvQr("二维码已过期");
                        break;
                    case TvAuthClient.CODE_SIGN_ERROR: // -3：签名错误，确定性失败
                        tvQrPolling = false;
                        Log.w(TAG, "tv qr login sign error (-3): 签名校验失败");
                        tvQrStatus.setText("签名校验失败（-3），请点击刷新重试");
                        showTvQrRetry();
                        break;
                    default: {
                        String fail = TvAuthClient.pollTerminalFailure(result);
                        if (fail != null) {
                            tvQrPolling = false;
                            tvQrStatus.setText(fail);
                            showTvQrRetry();
                        } else {
                            tvQrStatus.setText("扫码状态异常（" + result.code + " "
                                    + safe(result.message) + "），请点击刷新重试");
                            showTvQrRetry();
                        }
                        break;
                    }
                }
            }

            @Override
            public void onError(String reason) {
                if (isFinishing() || isDestroyed() || !tvQrPolling) {
                    return;
                }
                // 网络抖动不立即判死，连续多次失败才提示刷新
                tvQrNetErrors++;
                Log.w(TAG, "tv qrcode poll error (" + tvQrNetErrors + "): " + reason);
                if (tvQrNetErrors >= TV_QR_POLL_MAX_NET_ERRORS) {
                    tvQrPolling = false;
                    tvQrStatus.setText("网络异常，轮询失败：" + reason + "，请点击刷新重试");
                    showTvQrRetry();
                } else {
                    scheduleNextTvPoll();
                }
            }
        });
    }

    private void scheduleNextTvPoll() {
        handler.removeCallbacks(tvQrPollTask);
        handler.postDelayed(tvQrPollTask, TV_QR_POLL_INTERVAL_MS);
    }

    /** TV 二维码过期：自动重新生成并提示；达上限后转手动刷新，避免刷爆接口。 */
    private void autoRefreshTvQr(String reason) {
        if (tvQrAutoRefreshes < QR_MAX_AUTO_REFRESH) {
            tvQrAutoRefreshes++;
            tvQrStatus.setText(reason + "，正在自动刷新…");
            Toast.makeText(this, reason + "，已自动刷新二维码", Toast.LENGTH_SHORT).show();
            startTvQrFlow();
        } else {
            tvQrStatus.setText(reason + "，请点击刷新重试");
            showTvQrRetry();
        }
    }

    /**
     * TV 登录成功：access_key（= access_token）+ 过期时间存 TvAuthStore
     * （独立 prefs 文件 bilitv_tv_auth）——绝不触碰 AuthSession 的 Web Cookie，
     * 两套登录态并存互不覆盖。access_key 不进日志、不进 UI。
     */
    private void handleTvLoginSuccess(TvAuthClient.TvPollResult result) {
        if (TextUtils.isEmpty(result.accessToken)) {
            tvQrStatus.setText("登录成功但未返回 access_key，请刷新重试");
            showTvQrRetry();
            return;
        }
        long expiresAt = result.expiresIn > 0
                ? System.currentTimeMillis() + result.expiresIn * 1000L : 0L;
        if (!TvAuthStore.saveTvCredential(result.accessToken, result.refreshToken,
                result.mid, expiresAt)) {
            tvQrStatus.setText("TV 凭据保存失败，请刷新重试");
            showTvQrRetry();
            return;
        }
        tvQrStatus.setText("TV 登录成功");
        Log.i(TAG, "tv qr login success: mid=" + result.mid
                + " expiresAt=" + (expiresAt > 0 ? expiresAt : "unknown"));
        Toast.makeText(this, "TV 登录成功", Toast.LENGTH_SHORT).show();
        setResult(RESULT_OK, new Intent());
        finish();
    }

    /** 取消 TV 轮询（离开页面/切模式/销毁）：清标志 + 移除待执行任务 + 弃用会话码。 */
    private void cancelTvQrPolling() {
        tvQrPolling = false;
        tvAuthCode = null;
        handler.removeCallbacks(tvQrPollTask);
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
        fitQrImage(qrImage, availPx);
    }

    /** fix-auth G3-02 收敛逻辑本体：Web 扫码与 TV 扫码两个二维码共用。 */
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
        cancelTvQrPolling(); // TV 轮询随页面销毁必停（不泄漏）
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    protected void onPause() {
        // 离开页面即取消 TV 轮询（Web QR 轮询维持既有行为，不在本任务改动）；
        // 回来的用户可通过「刷新二维码」重新开始
        cancelTvQrPolling();
        super.onPause();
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