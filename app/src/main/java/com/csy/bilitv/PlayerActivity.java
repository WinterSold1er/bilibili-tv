package com.csy.bilitv;

import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.source.MergingMediaSource;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.ui.PlayerView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.json.JSONObject;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 播放页：view 接口拿 cid → playurl 取流 → ExoPlayer 播放。
 * - 清晰度路由：≤720P 走 durl（fnval=1，MP4 混流）；大会员 1080P/1080P+/4K
 *   走 DASH（fnval=4048，音视频分离，MergingMediaSource 合并）；
 *   DASH 失败自动回退 durl 720P 并提示；非大会员选高清晰度钳回 720P 并提示；
 * - 会员专享（pgc ep_id）：/pgc/player/web/playurl；-403/-404 或 is_preview=1
 *   显示“该内容需要大会员”并可跳登录页；
 * - HttpDataSource 注入 UA/Referer（CDN 无 UA 会 403），登录后附 Cookie；
 * - 控件极简：标题、实际清晰度、进度时间（1s 刷新）、加载 spinner、错误 + 重试；
 * - D-pad：OK 播放/暂停，左右 ±10s，BACK 返回并释放；
 * - 音频焦点：前台持有 GAIN 焦点，失去焦点暂停、获得时恢复（仅当之前是播放态）；
 *   进入后台（HOME/锁屏）暂停播放并释放焦点，回前台不自动续播；
 * - onDestroy 释放 ExoPlayer 与音频焦点，避免泄漏/后台出声/重复释放。
 */
public class PlayerActivity extends AppCompatActivity {

    public static final String EXTRA_BVID = "bvid";
    public static final String EXTRA_TITLE = "title";
    /** 会员专享内容（番剧/课程等）：传 ep_id 走 pgc 播放接口。 */
    public static final String EXTRA_EP_ID = "ep_id";
    /** “去登录”跳 LoginActivity 的请求码（与 MainActivity 的 0x1001 区分）。 */
    private static final int REQ_LOGIN = 0x1002;

    // ---------------------------------------------------------------- 播放增强 extras/常量

    /** 内容类型："video"（默认）/"live"/"pgc"。 */
    public static final String EXTRA_TYPE = "type";
    /** 直播房间号：dev-ui 契约用 live_room_id；兼容 room_id 与 type=live。 */
    public static final String EXTRA_LIVE_ROOM_ID = "live_room_id";
    public static final String EXTRA_ROOM_ID = "room_id";
    /** 视频 aid（可选；未提供时从 bvid 经 view 接口解析，弹幕/评论需要）。 */
    public static final String EXTRA_AID = "aid";
    /** 视频 cid（可选；播放流程仍以 fetchView 结果为准）。 */
    public static final String EXTRA_CID = "cid";

    private static final String TYPE_LIVE = "live";
    /** MENU 长按阈值（ms）：短按=弹幕开关，长按=底部控制条。 */
    private static final long MENU_LONG_PRESS_MS = 500L;
    /** 顶/底叠层无操作淡出延迟（ms）。 */
    private static final long OVERLAY_HIDE_DELAY_MS = 3_000L;
    /** 弹幕加载段数上限：seg.so 每段 6 分钟，20 段覆盖前 2 小时（安全上限）。 */
    private static final int DANMAKU_MAX_SEGMENTS = 20;
    /** seg.so 单段覆盖时长（秒）：段数按视频时长计算，避免越界段请求。 */
    private static final long DANMAKU_SEG_SEC = 360L;

    /**
     * long extra 读取：优先 getLongExtra；`am start --ei` 只支持 int32，
     * 64 位 aid/cid 经 shell 测试时用 --es 传字符串，这里回退解析。
     */
    private static long longExtra(@Nullable Intent intent, String key) {
        if (intent == null) {
            return 0L;
        }
        long v = intent.getLongExtra(key, 0L);
        if (v != 0L) {
            return v;
        }
        String s = intent.getStringExtra(key);
        if (s != null) {
            try {
                return Long.parseLong(s.trim());
            } catch (NumberFormatException ignored) {
                // 非法数字串按未提供处理
            }
        }
        return 0L;
    }

    private static final String TAG = "BiliTV.Player";
    private static final long SEEK_STEP_MS = 10_000L;

    private PlayerView playerView;
    private ExoPlayer player;
    private DefaultHttpDataSource.Factory dataSourceFactory;
    private TextView titleView;
    private TextView qualityView;
    private TextView progressView;
    private View centerState;
    private ProgressBar playerProgress;
    private TextView stateText;
    private Button retryButton;
    private Button vipLoginButton;

    // ---------------------------------------------------------------- 播放增强控件

    private DanmakuView danmakuView;
    private CommentPanel commentPanel;
    private View menuBar;
    private Button menuDanmakuButton;
    private Button menuCommentsButton;
    private Button menuQualityButton;
    private TextView hintView;
    private TextView liveBadge;

    // ---------------------------------------------------------------- 直播实时弹幕（WS）

    /** 直播弹幕列表覆盖层（右下角，最近 N 条）。 */
    private LiveDanmakuOverlay liveDanmakuOverlay;
    /** 直播弹幕 WS 客户端（一次会话一个实例；close 后不复用）。 */
    private LiveDanmakuClient liveDanmakuClient;
    /** 直播弹幕是否应处于运行态（切房间/退出时清除；onPause 关闭连接但保留标记）。 */
    private boolean liveDanmakuWanted;
    /** 本次会话是否已提示过弹幕错误（避免重连期间刷屏）。 */
    private boolean liveDanmakuErrorShown;
    private View topBar;
    private View bottomBar;

    /** 弹幕开关（MENU 短按切换；默认开，会话内记忆）。 */
    private boolean danmakuEnabled = true;
    private boolean menuVisible;
    private boolean menuLongPressFired;
    /** 控制条可见时 MENU DOWN 直接关菜单并吞掉对应 UP，避免 UP 误触发短按逻辑 */
    private boolean menuKeySwallowUp;

    /** 直播弹幕列表（聊天列表）开关：默认关，控制条「弹幕列表」项切换。 */
    private boolean liveChatListEnabled;
    /** 弹幕设置面板（遥控：↑↓ 选行 / ←→ 调整 / OK·BACK 关闭）。 */
    private DanmakuSettingsPanel danmakuSettingsPanel;
    private Button menuDmSettingsButton;
    private Button menuChatlistButton;
    private final Runnable menuLongPressRunnable = new Runnable() {
        @Override
        public void run() {
            if (!menuLongPressFired) {
                menuLongPressFired = true;
                toggleMenu();
            }
        }
    };

    // 直播状态
    private boolean isLive;
    private long roomId;
    /** FLV 已尝试过播放（media3 无 FLV 提取器，失败后自动降级 HLS）。 */
    private boolean liveFlvAttempted;
    /** FLV 备用 CDN 已尝试（主 CDN 失败先换备用 CDN，再失败才降级 HLS）。 */
    private boolean liveFlvBackupTried;
    private boolean liveHlsAttempted;

    /** 视频时长（秒，view 接口）：决定弹幕 seg.so 段数，避免越界请求。 */
    private long videoDurationSec;
    /** 渐进加载已收到的弹幕段合计（仅统计/日志）。 */
    private final List<DanmakuItem> danmakuAccum = new ArrayList<>();

    // aid 解析（ViewData 无 aid 字段；弹幕/评论需要 aid，intent 未传时经 view 接口解析）
    private boolean aidResolving;
    private long resolvedAid = -1;
    private final List<BiliClient.Callback<Long>> aidWaiters = new ArrayList<>();
    private OkHttpClient auxHttp; // 辅助请求（aid 解析 / 直播 HLS 地址）

    // 叠层淡出
    private final Runnable overlayHideRunnable = new Runnable() {
        @Override
        public void run() {
            hideOverlay();
        }
    };
    private final Runnable hintHideRunnable = new Runnable() {
        @Override
        public void run() {
            if (hintView != null) {
                hintView.animate().alpha(0f).setDuration(250).withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (hintView != null) {
                            hintView.setVisibility(View.GONE);
                        }
                    }
                }).start();
            }
        }
    };

    // 音频焦点：前台持有 GAIN 焦点；失去焦点暂停，重新获得时恢复（仅当失去前处于播放态）
    @Nullable
    private AudioManager audioManager;
    @Nullable
    private AudioFocusRequest audioFocusRequest; // API 26+；API 24/25 走旧 API
    private boolean hasAudioFocus;
    private boolean resumeOnFocusGain;
    private final AudioManager.OnAudioFocusChangeListener audioFocusListener =
            new AudioManager.OnAudioFocusChangeListener() {
                @Override
                public void onAudioFocusChange(int focusChange) {
                    handleAudioFocusChange(focusChange);
                }
            };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private String bvid;
    /** >0 表示会员专享内容（pgc），走 /pgc/player/web/playurl。 */
    private long epId;
    /** 本次请求的目标清晰度（用于 DASH 选流与回退提示）。 */
    private int requestedQn;
    private boolean fetching;

    // CDN 停滞检测：主地址长时间无进度/持续缓冲时切备用地址
    @Nullable
    private String currentUrl;
    @Nullable
    private String fallbackUrl;
    private int stallTicks;
    private int bufferingTicks;
    private int stallRetries;
    private long currentCid;
    private long lastPosition = -1;
    private static final int STALL_TICKS_THRESHOLD = 12;
    private static final int BUFFERING_TICKS_THRESHOLD = 15;

    private final Runnable progressTick = new Runnable() {
        @Override
        public void run() {
            updateProgress();
            handler.postDelayed(this, 1000L);
        }
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Prefs.init(this);
        AuthSession.init(this);
        setContentView(R.layout.activity_player);
        enterImmersive();

        playerView = findViewById(R.id.player_view);
        titleView = findViewById(R.id.tv_player_title);
        qualityView = findViewById(R.id.tv_quality);
        progressView = findViewById(R.id.tv_progress);
        centerState = findViewById(R.id.center_state);
        playerProgress = findViewById(R.id.player_progress);
        stateText = findViewById(R.id.tv_player_state);
        retryButton = findViewById(R.id.btn_player_retry);
        vipLoginButton = findViewById(R.id.btn_vip_login);

        // 播放增强控件：弹幕/评论面板/控制条/提示/直播标识/叠层
        danmakuView = findViewById(R.id.danmaku_view);
        commentPanel = findViewById(R.id.comment_panel);
        menuBar = findViewById(R.id.player_menu);
        menuDanmakuButton = findViewById(R.id.btn_menu_danmaku);
        menuCommentsButton = findViewById(R.id.btn_menu_comments);
        menuQualityButton = findViewById(R.id.btn_menu_quality);
        hintView = findViewById(R.id.tv_player_hint);
        liveBadge = findViewById(R.id.tv_live_badge);
        liveDanmakuOverlay = findViewById(R.id.live_danmaku_overlay);
        topBar = findViewById(R.id.top_bar);
        bottomBar = findViewById(R.id.bottom_bar);
        // 评论面板宽度 = 屏宽一半（px，与 density 无关；1280x720 → 640px）
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        if (screenWidth > 0 && commentPanel != null && commentPanel.getLayoutParams() != null) {
            commentPanel.getLayoutParams().width = screenWidth / 2;
        }
        menuDanmakuButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleDanmaku();
            }
        });
        menuCommentsButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleCommentPanel();
            }
        });
        menuQualityButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cycleQuality();
            }
        });
        updateMenuDanmakuLabel();

        // 弹幕设置面板入口 + 直播弹幕列表开关（控制条新增项）
        menuDmSettingsButton = findViewById(R.id.btn_menu_dm_settings);
        menuChatlistButton = findViewById(R.id.btn_menu_chatlist);
        if (menuDmSettingsButton != null) {
            menuDmSettingsButton.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openDanmakuSettings();
                }
            });
        }
        if (menuChatlistButton != null) {
            menuChatlistButton.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    toggleChatList();
                }
            });
        }
        // 弹幕设置面板：程序化挂到根容器居中（深色 TV 风格），默认隐藏
        if (danmakuView != null) {
            FrameLayout root = findViewById(R.id.root_player);
            if (root != null) {
                danmakuSettingsPanel = new DanmakuSettingsPanel(
                        this, danmakuView, dmSettingsListener);
                root.addView(danmakuSettingsPanel, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.CENTER));
                danmakuSettingsPanel.setVisibility(View.GONE);
            }
        }
        // Prefs 弹幕设置 → DanmakuView（VOD/直播通用；播放页启动即生效）
        applyDanmakuSettings();

        playerView.setUseController(false);

        Intent intent = getIntent();
        bvid = intent == null ? null : intent.getStringExtra(EXTRA_BVID);
        epId = longExtra(intent, EXTRA_EP_ID);
        // 直播入口：dev-ui 契约 live_room_id（>0 即直播）；兼容 room_id / type=live
        String type = intent == null ? null : intent.getStringExtra(EXTRA_TYPE);
        long liveRoomId = longExtra(intent, EXTRA_LIVE_ROOM_ID);
        if (liveRoomId <= 0) {
            liveRoomId = longExtra(intent, EXTRA_ROOM_ID);
        }
        isLive = TYPE_LIVE.equals(type) || liveRoomId > 0;
        roomId = liveRoomId;
        // 直播飞行弹幕：DanmakuView 切墙上时钟模式（默认展示）；
        // 聊天列表（LiveDanmakuOverlay）默认关，由控制条「弹幕列表」开关控制。
        if (danmakuView != null) {
            danmakuView.setLiveMode(isLive);
        }
        if (liveDanmakuOverlay != null) {
            liveDanmakuOverlay.setVisibility(View.GONE);
        }
        if (menuChatlistButton != null) {
            menuChatlistButton.setVisibility(isLive ? View.VISIBLE : View.GONE);
        }
        updateChatlistLabel();
        long aidExtra = longExtra(intent, EXTRA_AID);
        if (aidExtra > 0) {
            resolvedAid = aidExtra;
        }
        String title = intent == null ? null : intent.getStringExtra(EXTRA_TITLE);
        if (!TextUtils.isEmpty(title)) {
            titleView.setText(title);
        }
        qualityView.setText(Prefs.qualityLabel(effectiveQuality()));

        retryButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startPlaybackFlow();
            }
        });
        vipLoginButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivityForResult(
                        new Intent(PlayerActivity.this, LoginActivity.class), REQ_LOGIN);
            }
        });

        if (isLive) {
            if (roomId <= 0) {
                showError(getString(R.string.player_missing_room));
                return;
            }
            liveBadge.setVisibility(View.VISIBLE);
        } else if (TextUtils.isEmpty(bvid) && epId <= 0) {
            showError("缺少 bvid/ep_id 参数");
            return;
        }
        buildPlayer();
        startPlaybackFlow();
        scheduleOverlayHide();
    }

    // ---------------------------------------------------------------- 播放器

    private void buildPlayer() {
        // CDN 流地址必须带 UA/Referer；登录后附 Cookie（部分会员流校验）
        Map<String, String> props = new HashMap<>();
        props.put("Referer", BiliClient.REFERER);
        String cookie = AuthSession.getCookieHeader();
        if (cookie != null) {
            props.put("Cookie", cookie);
        }
        dataSourceFactory = new DefaultHttpDataSource.Factory()
                .setUserAgent(BiliClient.UA)
                .setDefaultRequestProperties(props)
                .setConnectTimeoutMs(10_000)
                .setReadTimeoutMs(15_000);

        player = new ExoPlayer.Builder(this).build();
        playerView.setPlayer(player);
        player.addListener(new Player.Listener() {
            @Override
            public void onPlayerError(@NonNull PlaybackException error) {
                String detail = "错误码 " + error.errorCode + "(" + error.getErrorCodeName() + ")"
                        + (error.getMessage() == null ? "" : "：" + error.getMessage());
                android.util.Log.w(TAG, "player error: " + detail, error);
                if (isLive && liveFlvAttempted && !liveHlsAttempted) {
                    if (!liveFlvBackupTried && fallbackUrl != null) {
                        // FLV 主 CDN 失败：先换备用 CDN（多 CDN fallback），仍失败才降级 HLS
                        liveFlvBackupTried = true;
                        android.util.Log.i(TAG, "live FLV primary CDN failed, "
                                + "trying backup CDN");
                        showLoading(getString(R.string.player_live_addr_loading));
                        prepareSource(fallbackUrl, null);
                        return;
                    }
                    // media3 无 FLV 提取器：FLV 播放失败自动降级 HLS（getRoomPlayInfo protocol=1）
                    liveHlsAttempted = true;
                    android.util.Log.i(TAG, "live FLV playback failed, falling back to HLS");
                    showLoading(getString(R.string.player_live_addr_loading));
                    fetchLiveHlsUrl();
                    return;
                }
                showError(detail);
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                android.util.Log.i(TAG, "onIsPlayingChanged: " + isPlaying);
                if (isPlaying) {
                    hideState();
                    showOverlay();
                    scheduleOverlayHide();
                }
            }

            @Override
            public void onPlaybackStateChanged(int playbackState) {
                String name;
                switch (playbackState) {
                    case Player.STATE_IDLE: name = "IDLE"; break;
                    case Player.STATE_BUFFERING: name = "BUFFERING"; break;
                    case Player.STATE_READY: name = "READY"; break;
                    case Player.STATE_ENDED: name = "ENDED"; break;
                    default: name = String.valueOf(playbackState);
                }
                android.util.Log.i(TAG, "onPlaybackStateChanged: " + name
                        + ", playWhenReady=" + player.getPlayWhenReady()
                        + ", buffered=" + player.getBufferedPosition()
                        + ", duration=" + player.getDuration());
            }
        });
        handler.post(progressTick);
    }

    /**
     * 播放入口：普通视频 bvid → view → cid → 清晰度路由；
     * 会员专享 ep_id → pgc 播放接口。
     */
    private void startPlaybackFlow() {
        if (fetching) {
            return;
        }
        if (isLive) {
            startLiveFlow();
            return;
        }
        if (epId > 0) {
            startPgcFlow();
            return;
        }
        if (TextUtils.isEmpty(bvid)) {
            return;
        }
        stallRetries = 0;
        fetching = true;
        showLoading(getString(R.string.player_loading));

        BiliClient.fetchView(bvid, new BiliClient.Callback<Models.ViewData>() {
            @Override
            public void onSuccess(Models.ViewData data) {
                long cid = data.cid;
                if (cid <= 0 && data.pages != null && !data.pages.isEmpty()) {
                    cid = data.pages.get(0).cid;
                }
                if (cid <= 0) {
                    fetching = false;
                    showError("未获取到 cid（视频可能已失效）");
                    return;
                }
                currentCid = cid;
                videoDurationSec = data.duration > 0 ? data.duration
                        : (data.pages != null && !data.pages.isEmpty()
                                ? data.pages.get(0).duration : 0);
                if (!TextUtils.isEmpty(data.title)) {
                    titleView.setText(data.title);
                }
                requestPlaybackUrl(cid);
                scheduleDanmakuLoad(cid);
            }

            @Override
            public void onError(String reason) {
                fetching = false;
                showError("获取视频信息失败：" + reason);
            }
        });
    }

    /** 会员专享内容（pgc）播放流程。 */
    private void startPgcFlow() {
        if (epId <= 0) {
            return;
        }
        stallRetries = 0;
        fetching = true;
        showLoading(getString(R.string.player_loading));
        requestPgcPlaybackUrl();
    }

    /**
     * 普通视频清晰度路由：
     * ≥1080P 且大会员 → DASH（fnval=4048）合并音视频；否则 durl。
     * DASH 失败回退 durl 720P 并提示。
     */
    private void requestPlaybackUrl(long cid) {
        int qn = effectiveQuality();
        requestedQn = qn;
        if (qn >= Prefs.QN_VIP_MIN) {
            BiliClient.fetchPlayUrlDash(bvid, cid, qn, new BiliClient.Callback<Models.PlayurlData>() {
                @Override
                public void onSuccess(Models.PlayurlData playData) {
                    fetching = false;
                    if (playData != null && pickDashVideo(playData.dash) != null
                            && pickDashAudio(playData.dash) != null) {
                        prepareDash(playData);
                    } else {
                        fallbackToDurl(cid, "该清晰度未返回 DASH 流");
                    }
                }

                @Override
                public void onError(String reason) {
                    fetching = false;
                    if (isVipRequiredReason(reason)) {
                        showVipRequired("该内容需要大会员，请登录大会员账号后观看");
                        return;
                    }
                    fallbackToDurl(cid, reason);
                }
            });
        } else {
            BiliClient.fetchPlayUrl(bvid, cid, qn, durlCallback(cid, false));
        }
    }

    /** durl 路径回调（≤720P 或 DASH 回退）。 */
    private BiliClient.Callback<Models.PlayurlData> durlCallback(final long cid,
                                                                 final boolean isFallback) {
        return new BiliClient.Callback<Models.PlayurlData>() {
            @Override
            public void onSuccess(Models.PlayurlData playData) {
                fetching = false;
                String url = firstPlayableUrl(playData);
                if (url == null) {
                    showError(isFallback
                            ? "未获取到播放地址（回退 durl 仍为空）"
                            : "未获取到播放地址（durl 为空，可能需要登录）");
                    return;
                }
                hideState();
                if (player == null) {
                    buildPlayer();
                }
                int actual = playData.quality > 0 ? playData.quality : requestedQn;
                qualityView.setText(Prefs.qualityLabel(actual));
                prepareSource(url, backupUrlOf(playData, url));
            }

            @Override
            public void onError(String reason) {
                fetching = false;
                if (isVipRequiredReason(reason)) {
                    showVipRequired("该内容需要大会员，请登录大会员账号后观看");
                    return;
                }
                showError("获取播放地址失败：" + reason);
            }
        };
    }

    /** pgc 播放地址请求（会员专享）：DASH 优先，无 DASH 用 durl；试看/受限提示跳登录。 */
    private void requestPgcPlaybackUrl() {
        int qn = effectiveQuality();
        requestedQn = qn;
        BiliClient.fetchPgcPlayUrl(epId, qn, new BiliClient.Callback<Models.PlayurlData>() {
            @Override
            public void onSuccess(Models.PlayurlData data) {
                fetching = false;
                if (data.is_preview == 1) {
                    showVipRequired("该内容为大会员专享，当前仅可试看。请登录大会员账号后观看");
                    return;
                }
                if (data.dash != null && pickDashVideo(data.dash) != null
                        && pickDashAudio(data.dash) != null) {
                    prepareDash(data);
                    return;
                }
                String url = firstPlayableUrl(data);
                if (url == null) {
                    // DASH/durl 均为空：降清晰度再试一次（720 以下 pgc 给 mp4 durl）
                    if (qn > Prefs.QN_720) {
                        Toast.makeText(PlayerActivity.this,
                                "高清晰度流不可用，已回退 720P", Toast.LENGTH_SHORT).show();
                        requestedQn = Prefs.QN_720;
                        BiliClient.fetchPgcPlayUrl(epId, Prefs.QN_720,
                                pgcDurlCallback());
                    } else {
                        showError("未获取到播放地址（pgc 返回为空）");
                    }
                    return;
                }
                hideState();
                if (player == null) {
                    buildPlayer();
                }
                int actual = data.quality > 0 ? data.quality : requestedQn;
                qualityView.setText(Prefs.qualityLabel(actual));
                prepareSource(url, backupUrlOf(data, url));
            }

            @Override
            public void onError(String reason) {
                fetching = false;
                if (isVipRequiredReason(reason)) {
                    showVipRequired("该内容需要大会员，请登录大会员账号后观看");
                    return;
                }
                showError("获取播放地址失败：" + reason);
            }
        });
    }

    /** pgc 降清晰度回退时的 durl 回调。 */
    private BiliClient.Callback<Models.PlayurlData> pgcDurlCallback() {
        return new BiliClient.Callback<Models.PlayurlData>() {
            @Override
            public void onSuccess(Models.PlayurlData data) {
                fetching = false;
                String url = firstPlayableUrl(data);
                if (url == null) {
                    showError("未获取到播放地址（pgc 回退后仍为空）");
                    return;
                }
                if (data.is_preview == 1) {
                    showVipRequired("该内容为大会员专享，当前仅可试看。请登录大会员账号后观看");
                    return;
                }
                hideState();
                if (player == null) {
                    buildPlayer();
                }
                int actual = data.quality > 0 ? data.quality : requestedQn;
                qualityView.setText(Prefs.qualityLabel(actual));
                prepareSource(url, backupUrlOf(data, url));
            }

            @Override
            public void onError(String reason) {
                fetching = false;
                if (isVipRequiredReason(reason)) {
                    showVipRequired("该内容需要大会员，请登录大会员账号后观看");
                    return;
                }
                showError("获取播放地址失败：" + reason);
            }
        };
    }

    /** DASH 失败回退 durl 720P（普通视频）。 */
    private void fallbackToDurl(long cid, String why) {
        android.util.Log.w(TAG, "DASH fallback to durl: " + why);
        Toast.makeText(this, "高清晰度加载失败（" + why + "），已回退 720P",
                Toast.LENGTH_SHORT).show();
        requestedQn = Prefs.QN_720;
        BiliClient.fetchPlayUrl(bvid, cid, Prefs.QN_720, durlCallback(cid, true));
    }

    /**
     * 实际生效清晰度：非大会员把 1080P+ 钳回 720 并提示
     * （设置页选项已隐藏，此处防御持久化残留/旧值）。
     */
    private int effectiveQuality() {
        int qn = Prefs.getQuality();
        if (qn >= Prefs.QN_VIP_MIN && !AuthSession.isVip()) {
            Toast.makeText(this, "1080P 及以上为大会员清晰度，已按 720P 播放",
                    Toast.LENGTH_SHORT).show();
            return Prefs.QN_720;
        }
        return qn;
    }

    /** playurl 错误原因是否指向会员/登录限制（-403/-404）。 */
    private static boolean isVipRequiredReason(String reason) {
        return reason != null && (reason.contains("code=-403") || reason.contains("code=-404"));
    }

    /** 会员受限提示：显示“该内容需要大会员”+ 去登录按钮。 */
    private void showVipRequired(String message) {
        android.util.Log.w(TAG, "vip required: " + message);
        centerState.setVisibility(View.VISIBLE);
        playerProgress.setVisibility(View.GONE);
        stateText.setVisibility(View.VISIBLE);
        stateText.setText(message);
        retryButton.setVisibility(View.GONE);
        vipLoginButton.setVisibility(View.VISIBLE);
        vipLoginButton.requestFocus();
        // singleTop 复用时底栏可能残留上一视频的进度，重置避免误导
        progressView.setText("--:-- / --:--");
        if (player != null) {
            player.pause();
        }
    }

    // ---------------------------------------------------------------- DASH 选流

    /**
     * DASH 合并播放：视频轨 + 音频轨 → MergingMediaSource。
     * 选流规则：视频取不高于请求清晰度的最高档，同档优先 avc1（codecId=7，
     * TV 硬解兼容最好，hvc1/av01 部分设备不支持）；音频取码率最高。
     */
    private void prepareDash(Models.PlayurlData data) {
        if (player == null || dataSourceFactory == null || data == null) {
            return;
        }
        Models.DashVideo v = pickDashVideo(data.dash);
        Models.DashAudio a = pickDashAudio(data.dash);
        if (v == null || a == null) {
            // 理论上调用前已检查，双保险：回退 durl
            if (epId <= 0 && currentCid > 0) {
                fallbackToDurl(currentCid, "DASH 选流失败");
            } else {
                showError("DASH 流解析失败");
            }
            return;
        }
        stallTicks = 0;
        bufferingTicks = 0;
        lastPosition = -1;
        currentUrl = v.base_url;
        fallbackUrl = null; // DASH 无备用切换，停滞时走重新拉取
        android.util.Log.i(TAG, "prepare DASH requestedQn=" + requestedQn
                + " actual=" + data.quality + " video(id=" + v.id + ",codecid=" + v.codecid
                + ",codecs=" + v.codecs + ") audio(id=" + a.id + ",codecs=" + a.codecs + ")");
        ProgressiveMediaSource videoSource =
                new ProgressiveMediaSource.Factory(dataSourceFactory)
                        .createMediaSource(MediaItem.fromUri(v.base_url));
        ProgressiveMediaSource audioSource =
                new ProgressiveMediaSource.Factory(dataSourceFactory)
                        .createMediaSource(MediaItem.fromUri(a.base_url));
        player.setMediaSource(new MergingMediaSource(videoSource, audioSource));
        player.prepare();
        player.setPlayWhenReady(true);
        int actual = data.quality > 0 ? data.quality : requestedQn;
        qualityView.setText(Prefs.qualityLabel(actual));
        hideState();
    }

    /** 选视频轨：不高于请求清晰度的最高档；同档优先 avc1，再比码率。 */
    @Nullable
    private Models.DashVideo pickDashVideo(@Nullable Models.Dash dash) {
        if (dash == null || dash.video == null || dash.video.isEmpty()) {
            return null;
        }
        Models.DashVideo best = null;
        for (Models.DashVideo v : dash.video) {
            if (v == null || TextUtils.isEmpty(v.base_url)) {
                continue;
            }
            if (v.id > requestedQn) {
                continue; // 不超请求清晰度
            }
            if (best == null || betterVideo(v, best)) {
                best = v;
            }
        }
        return best;
    }

    private static boolean betterVideo(Models.DashVideo a, Models.DashVideo b) {
        if (a.id != b.id) {
            return a.id > b.id;
        }
        // 同清晰度优先 H.264/avc1：TV/低端设备硬解兼容最好（hvc1/av01 部分不支持）
        boolean aAvc = isAvc1(a);
        boolean bAvc = isAvc1(b);
        if (aAvc != bAvc) {
            return aAvc;
        }
        return a.bandwidth >= b.bandwidth;
    }

    private static boolean isAvc1(Models.DashVideo v) {
        return (v.codecs != null && v.codecs.startsWith("avc1")) || v.codecid == 7;
    }

    /** 选音频轨：码率最高者（30280 > 30232 > 30216）。 */
    @Nullable
    private static Models.DashAudio pickDashAudio(@Nullable Models.Dash dash) {
        if (dash == null || dash.audio == null || dash.audio.isEmpty()) {
            return null;
        }
        Models.DashAudio best = null;
        for (Models.DashAudio a : dash.audio) {
            if (a == null || TextUtils.isEmpty(a.base_url)) {
                continue;
            }
            if (best == null || a.bandwidth > best.bandwidth) {
                best = a;
            }
        }
        return best;
    }

    @Nullable
    private static String firstPlayableUrl(Models.PlayurlData data) {
        if (data == null || data.durl == null || data.durl.isEmpty()) {
            return null;
        }
        Models.Durl d = data.durl.get(0);
        if (d != null && !TextUtils.isEmpty(d.url)) {
            return d.url;
        }
        if (d != null && d.backup_url != null && !d.backup_url.isEmpty()
                && !TextUtils.isEmpty(d.backup_url.get(0))) {
            return d.backup_url.get(0);
        }
        return null;
    }

    /** durl 的备用地址（与主地址不同才返回，用于 CDN 停滞时切换）。 */
    @Nullable
    private static String backupUrlOf(Models.PlayurlData data, String mainUrl) {
        if (data == null || data.durl == null || data.durl.isEmpty()) {
            return null;
        }
        Models.Durl d = data.durl.get(0);
        if (d == null || d.backup_url == null) {
            return null;
        }
        for (String u : d.backup_url) {
            if (!TextUtils.isEmpty(u) && !u.equals(mainUrl)) {
                return u;
            }
        }
        return null;
    }

    /** 装载媒体源并起播；记录主/备地址供停滞切换。HLS（.m3u8）走 HlsMediaSource。 */
    private void prepareSource(String url, @Nullable String backupUrl) {
        if (player == null || dataSourceFactory == null) {
            return;
        }
        currentUrl = url;
        fallbackUrl = backupUrl;
        stallTicks = 0;
        bufferingTicks = 0;
        lastPosition = -1;
        boolean hls = isHlsUrl(url);
        android.util.Log.i(TAG, "prepare url=" + (hls ? "(HLS) " : "") + url
                + (backupUrl == null ? "" : " (backup available)"));
        MediaSource source;
        if (hls) {
            source = new HlsMediaSource.Factory(dataSourceFactory)
                    .createMediaSource(MediaItem.fromUri(url));
        } else {
            source = new ProgressiveMediaSource.Factory(dataSourceFactory)
                    .createMediaSource(MediaItem.fromUri(url));
        }
        player.setMediaSource(source);
        player.prepare();
        player.setPlayWhenReady(true);
    }

    /** 直播 HLS 地址判定：B 站直播 HLS 流均为 .m3u8（可带查询参数）。 */
    private static boolean isHlsUrl(@Nullable String url) {
        if (url == null) {
            return false;
        }
        String lower = url.toLowerCase(Locale.ROOT);
        return lower.contains(".m3u8");
    }

    // ---------------------------------------------------------------- 状态展示

    private void showLoading(String text) {
        centerState.setVisibility(View.VISIBLE);
        playerProgress.setVisibility(View.VISIBLE);
        stateText.setVisibility(View.GONE);
        retryButton.setVisibility(View.GONE);
        vipLoginButton.setVisibility(View.GONE);
        if (player != null) {
            player.pause();
        }
    }

    private void showError(String message) {
        android.util.Log.w(TAG, "player error: " + message);
        centerState.setVisibility(View.VISIBLE);
        playerProgress.setVisibility(View.GONE);
        stateText.setVisibility(View.VISIBLE);
        stateText.setText(getString(R.string.player_error, message));
        retryButton.setVisibility(View.VISIBLE);
        retryButton.requestFocus();
        vipLoginButton.setVisibility(View.GONE);
        if (player != null) {
            player.pause();
        }
    }

    private void hideState() {
        centerState.setVisibility(View.GONE);
    }

    private void updateProgress() {
        if (player == null) {
            return;
        }
        long pos = player.getCurrentPosition();
        if (isLive) {
            // 直播无固定时长：显示直播状态标识
            progressView.setText("● " + getString(R.string.player_live_status));
        } else {
            long dur = player.getDuration();
            String durText = (dur > 0 && dur != C.TIME_UNSET) ? formatMs(dur) : "--:--";
            progressView.setText(formatMs(pos) + " / " + durText);
            detectStall(pos);
        }
        if (!isLive && danmakuView != null) {
            danmakuView.updatePlayback(pos, player.isPlaying());
        }
    }

    /**
     * 停滞检测（每秒 tick）：
     * 1. 播放头连续 12s 无推进（READY 渲染冻结或 BUFFERING 下载停滞均覆盖）；
     * 2. 或连续 BUFFERING 超过 15s。
     * 满足任一条件即恢复：优先切 durl 备用地址；无备用则重新拉取 playurl
     * （CDN 边缘按请求随机调度，最多 2 次）；仍失败则提示错误+重试。
     */
    private void detectStall(long pos) {
        if (isLive) {
            return; // 直播流无固定时长/CDN 调度不同，停滞重取逻辑不适用
        }
        if (player == null || currentUrl == null) {
            return;
        }
        int state = player.getPlaybackState();
        if (state == Player.STATE_IDLE || state == Player.STATE_ENDED
                || !player.getPlayWhenReady()) {
            bufferingTicks = 0;
            return;
        }
        if (state == Player.STATE_BUFFERING) {
            bufferingTicks++;
        } else {
            bufferingTicks = 0;
        }
        // 位置连续 12s 不动即判定停滞：本环境实测部分编码/CDN 节点会让
        // 播放头在 READY（缓冲充足但渲染管线冻结）和 BUFFERING 两种状态下卡死
        boolean frozen = (pos == lastPosition);
        lastPosition = pos;
        if (frozen) {
            stallTicks++;
        } else {
            stallTicks = 0;
        }
        if (bufferingTicks >= BUFFERING_TICKS_THRESHOLD || stallTicks >= STALL_TICKS_THRESHOLD) {
            if (fallbackUrl != null) {
                android.util.Log.w(TAG, "playback stalled (bufferingTicks=" + bufferingTicks
                        + ", stallTicks=" + stallTicks + ") on " + currentUrl
                        + ", switching to backup url");
                String backup = fallbackUrl;
                prepareSource(backup, null);
            } else if (stallRetries < 2) {
                // MP4 playurl 常无 backup_url；CDN 边缘调度按请求随机，重新拉取
                // playurl 有机会换到健康节点（本环境实测部分边缘节点会停滞）
                stallRetries++;
                android.util.Log.w(TAG, "playback stalled, no backup; refetch playurl (attempt "
                        + stallRetries + ")");
                showLoading(getString(R.string.player_loading));
                refetchPlayUrl();
            } else {
                android.util.Log.w(TAG, "playback stalled, retries exhausted");
                player.pause();
                showError("播放持续卡顿，请重试");
            }
        }
    }

    /** 停滞恢复：重新拉取 playurl（新请求可能调度到健康的 CDN 边缘）。 */
    /** 停滞自愈重拉：按当前模式（pgc / 普通视频）走同一清晰度路由。 */
    private void refetchPlayUrl() {
        if (fetching) {
            return;
        }
        if (epId > 0) {
            requestPgcPlaybackUrl();
            return;
        }
        if (TextUtils.isEmpty(bvid) || currentCid <= 0) {
            showError("获取播放地址失败：缺少视频信息");
            return;
        }
        requestPlaybackUrl(currentCid);
    }

    static String formatMs(long ms) {
        long totalSeconds = ms / 1000;
        long h = totalSeconds / 3600;
        long m = (totalSeconds % 3600) / 60;
        long s = totalSeconds % 60;
        if (h > 0) {
            return String.format(Locale.CHINA, "%d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.CHINA, "%02d:%02d", m, s);
    }

    // ---------------------------------------------------------------- 按键

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        // 弹幕设置面板打开：按键全部路由给面板（↑↓ 选行 / ←→ 调整 / OK·BACK·MENU 关闭）
        if (danmakuSettingsPanel != null && danmakuSettingsPanel.isOpen()) {
            if (danmakuSettingsPanel.onPanelKeyDown(keyCode)) {
                if (keyCode == KeyEvent.KEYCODE_MENU) {
                    // 面板用 MENU 关闭时吞掉对应 UP，防止 onKeyUp 误触短按弹幕开关
                    menuKeySwallowUp = true;
                }
                return true;
            }
            return super.onKeyDown(keyCode, event);
        }
        // 评论面板打开：BACK 关闭面板；其余按键交给面板 RecyclerView 焦点导航
        if (commentPanel != null && commentPanel.isOpen()) {
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                commentPanel.close();
                return true;
            }
            return super.onKeyDown(keyCode, event);
        }
        // 控制条可见：BACK 关闭；LEFT/RIGHT 在条目间移动焦点；CENTER 由焦点按钮消费（点击）
        if (menuVisible) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_BACK:
                    hideMenu();
                    return true;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    focusMenuButton(-1);
                    return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    focusMenuButton(1);
                    return true;
                case KeyEvent.KEYCODE_MENU:
                    // 控制条可见时 MENU 直接关闭（不走长按计时）
                    hideMenu();
                    menuKeySwallowUp = true;
                    return true;
                default:
                    return super.onKeyDown(keyCode, event);
            }
        }
        if (player == null) {
            return super.onKeyDown(keyCode, event);
        }
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                // 焦点在重试按钮上时由按钮消费，不会走到这里
                if (player.isPlaying()) {
                    player.pause();
                } else {
                    long dur = player.getDuration();
                    if (dur > 0 && dur != C.TIME_UNSET
                            && player.getCurrentPosition() >= dur - 500) {
                        player.seekTo(0); // 播完后按 OK 从头再播
                    }
                    player.play();
                }
                showOverlay();
                scheduleOverlayHide();
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                seekRelative(-SEEK_STEP_MS);
                showOverlay();
                scheduleOverlayHide();
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                seekRelative(SEEK_STEP_MS);
                showOverlay();
                scheduleOverlayHide();
                return true;
            case KeyEvent.KEYCODE_MENU:
                // 短按 = 弹幕开/关（屏幕提示）；长按 = 底部控制条
                handleMenuKey(event);
                return true;
            default:
                return super.onKeyDown(keyCode, event);
        }
    }

    /** MENU 的 ACTION_UP 系统派发到 onKeyUp（不经 onKeyDown），在此路由以完成短按/长按判定 */
    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            if (menuKeySwallowUp) {
                menuKeySwallowUp = false;
                return true;
            }
            if (commentPanel != null && commentPanel.isOpen()) {
                return super.onKeyUp(keyCode, event);
            }
            handleMenuKey(event);
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    /**
     * MENU 键：短按触发 onShortPress（弹幕开关/关菜单），长按（≥500ms）触发控制条。
     * DOWN(repeat=0) 起计时；UP 取消计时，未达阈值按短按处理。
     */
    private void handleMenuKey(KeyEvent event) {
        final int action = event.getAction();
        if (action == KeyEvent.ACTION_DOWN) {
            if (event.isLongPress()) {
                // 系统已判定长按（FLAG_LONG_PRESS：input --longpress / 遥控器按住超过系统阈值）
                handler.removeCallbacks(menuLongPressRunnable);
                if (!menuLongPressFired) {
                    menuLongPressFired = true;
                    toggleMenu();
                }
            } else if (event.getRepeatCount() == 0) {
                // 兜底：对不发送 FLAG_LONG_PRESS 的遥控器做计时长按检测
                menuLongPressFired = false;
                handler.postDelayed(menuLongPressRunnable, MENU_LONG_PRESS_MS);
            }
        } else if (action == KeyEvent.ACTION_UP) {
            handler.removeCallbacks(menuLongPressRunnable);
            if (menuLongPressFired) {
                return; // 长按已处理
            }
            if (menuVisible) {
                hideMenu();
            } else {
                toggleDanmaku();
            }
        }
    }

    /** 相对当前位置 seek，结果夹在 [0, duration]；未装载媒体（IDLE）时不响应。 */
    private void seekRelative(long deltaMs) {
        if (player == null || player.getPlaybackState() == Player.STATE_IDLE) {
            return;
        }
        long target = player.getCurrentPosition() + deltaMs;
        if (target < 0) {
            target = 0;
        }
        long dur = player.getDuration();
        if (dur > 0 && dur != C.TIME_UNSET && target > dur) {
            target = dur;
        }
        player.seekTo(target);
        if (danmakuView != null) {
            danmakuView.hardSync(target); // seek 后弹幕立即对齐（不等下一秒 tick）
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        // singleTop 复用：换 bvid/ep_id/live_room_id 重新走播放流程
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent == null) {
            return;
        }
        String newType = intent.getStringExtra(EXTRA_TYPE);
        String newBvid = intent.getStringExtra(EXTRA_BVID);
        long newEpId = longExtra(intent, EXTRA_EP_ID);
        long newLiveRoomId = longExtra(intent, EXTRA_LIVE_ROOM_ID);
        if (newLiveRoomId <= 0) {
            newLiveRoomId = longExtra(intent, EXTRA_ROOM_ID);
        }
        boolean newIsLive = TYPE_LIVE.equals(newType) || newLiveRoomId > 0;
        boolean changed = newIsLive != isLive
                || (newIsLive && newLiveRoomId != roomId)
                || (!newIsLive && !TextUtils.isEmpty(newBvid) && !newBvid.equals(bvid))
                || (newEpId > 0 && newEpId != epId);
        if (!changed) {
            return;
        }
        android.util.Log.i(TAG, "onNewIntent: live=" + newIsLive + ", room=" + newLiveRoomId
                + ", bvid=" + newBvid + ", ep=" + newEpId);
        isLive = newIsLive;
        roomId = newLiveRoomId;
        bvid = newBvid;
        epId = newEpId;
        long aidExtra = longExtra(intent, EXTRA_AID);
        resolvedAid = aidExtra > 0 ? aidExtra : -1;
        aidWaiters.clear();
        aidResolving = false;
        liveFlvAttempted = false;
        liveFlvBackupTried = false;
        liveHlsAttempted = false;
        videoDurationSec = 0;
        danmakuAccum.clear();
        fetching = false;
        if (commentPanel != null && commentPanel.isOpen()) {
            commentPanel.close();
        }
        if (danmakuView != null) {
            danmakuView.setItems(null);
        }
        if (liveBadge != null) {
            liveBadge.setVisibility(isLive ? View.VISIBLE : View.GONE);
        }
        // 切房间/切内容：关闭旧直播弹幕 WS（间隔纪律由 client 内部保证），清理列表
        stopLiveDanmaku();
        // 直播 ⇄ VOD 切换：DanmakuView 在墙上时钟（直播）与播放器时钟（VOD）间切换
        if (danmakuView != null) {
            danmakuView.setLiveMode(isLive);
        }
        if (liveDanmakuOverlay != null) {
            liveDanmakuOverlay.setVisibility(View.GONE); // 聊天列表默认关，控制条再开启
        }
        if (menuChatlistButton != null) {
            menuChatlistButton.setVisibility(isLive ? View.VISIBLE : View.GONE);
        }
        updateChatlistLabel();
        String title = intent.getStringExtra(EXTRA_TITLE);
        if (!TextUtils.isEmpty(title)) {
            titleView.setText(title);
        }
        startPlaybackFlow();
    }

    /** “去登录”登录成功返回：重建播放器（数据源带上 Cookie）并续播。 */
    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_LOGIN || resultCode != RESULT_OK) {
            return;
        }
        android.util.Log.i(TAG, "login ok via vip prompt: rebuilding player with cookie");
        if (player != null) {
            if (playerView != null) {
                playerView.setPlayer(null);
            }
            player.release();
            player = null;
        }
        buildPlayer();
        startPlaybackFlow();
    }

    // ---------------------------------------------------------------- 生命周期与音频焦点

    @Override
    protected void onResume() {
        super.onResume();
        if (danmakuView != null) {
            danmakuView.setPaused(false);
        }
        // 直播弹幕：回前台恢复连接（onPause 已关闭；token 有缓存不会重复打接口）
        if (isLive && liveDanmakuWanted && danmakuEnabled) {
            startLiveDanmaku();
        }
        requestAudioFocus();
    }

    @Override
    protected void onPause() {
        // 进入后台：暂停播放并释放音频焦点，杜绝后台出声；弹幕同步停帧
        if (danmakuView != null) {
            danmakuView.setPaused(true);
        }
        // 直播弹幕 WS：退到后台即断开（不重连，省电/防风控）；回前台由 onResume 恢复
        closeLiveDanmakuConnection();
        pauseForLifecycle("onPause");
        abandonAudioFocus();
        super.onPause();
    }

    @Override
    protected void onStop() {
        // 兜底：确保进入后台时已暂停（onPause 已处理，双保险）。
        // 回到前台不自动续播，由用户按 OK 恢复，避免自动重播循环
        pauseForLifecycle("onStop");
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        abandonAudioFocus();
        // 直播弹幕：退出页面关闭 WS + 取消心跳 + 打印请求统计（风控记录）
        if (liveDanmakuClient != null) {
            android.util.Log.i(TAG, "live danmaku final stats: "
                    + liveDanmakuClient.statsLine());
        }
        stopLiveDanmaku();
        if (danmakuView != null) {
            danmakuView.shutdown();
        }
        if (commentPanel != null) {
            commentPanel.shutdown();
        }
        if (player != null) {
            if (playerView != null) {
                playerView.setPlayer(null);
            }
            player.release();
            player = null;
        }
        super.onDestroy();
    }

    /** 进入后台时暂停；仅在确实处于播放/待播态时调用并记录日志。 */
    private void pauseForLifecycle(String reason) {
        if (player == null) {
            return;
        }
        if (player.isPlaying() || player.getPlayWhenReady()) {
            android.util.Log.i(TAG, reason + ": pausing playback (background)");
            player.pause();
        }
    }

    /** API 26+ 用 AudioFocusRequest，API 24/25 用旧版 requestAudioFocus。 */
    @SuppressWarnings("deprecation")
    private void requestAudioFocus() {
        if (audioManager == null) {
            audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        }
        if (audioManager == null) {
            android.util.Log.w(TAG, "audioManager unavailable, skip focus request");
            return;
        }
        int result;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (audioFocusRequest == null) {
                audioFocusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                                .build())
                        .setOnAudioFocusChangeListener(audioFocusListener)
                        .build();
            }
            result = audioManager.requestAudioFocus(audioFocusRequest);
        } else {
            result = audioManager.requestAudioFocus(audioFocusListener,
                    AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
        }
        hasAudioFocus = (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED);
        android.util.Log.i(TAG, "requestAudioFocus result=" + result
                + " (granted=" + hasAudioFocus + ")");
    }

    /** 释放音频焦点；重复调用安全（幂等），BACK/HOME/销毁路径不会重复释放。 */
    @SuppressWarnings("deprecation")
    private void abandonAudioFocus() {
        resumeOnFocusGain = false;
        if (audioManager == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (audioFocusRequest != null) {
                audioManager.abandonAudioFocusRequest(audioFocusRequest);
            }
        } else if (hasAudioFocus) {
            audioManager.abandonAudioFocus(audioFocusListener);
        }
        hasAudioFocus = false;
    }

    private void handleAudioFocusChange(int focusChange) {
        if (player == null) {
            return;
        }
        switch (focusChange) {
            case AudioManager.AUDIOFOCUS_LOSS:
                // 永久失去：暂停，之后不再自动恢复
                resumeOnFocusGain = false;
                pauseForFocus("AUDIOFOCUS_LOSS");
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                // 临时失去：记住播放态，焦点回来时恢复
                resumeOnFocusGain = player.isPlaying() || player.getPlayWhenReady();
                pauseForFocus("AUDIOFOCUS_LOSS_TRANSIENT");
                break;
            case AudioManager.AUDIOFOCUS_GAIN:
                if (resumeOnFocusGain) {
                    resumeOnFocusGain = false;
                    if (player.getPlaybackState() != Player.STATE_ENDED) {
                        player.play();
                        android.util.Log.i(TAG, "audio focus regained: resumed playback");
                    }
                }
                break;
            default:
                // AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK 等：不降音不暂停，保持原状
                android.util.Log.i(TAG, "audio focus change ignored: " + focusChange);
                break;
        }
    }

    private void pauseForFocus(String reason) {
        if (player != null && (player.isPlaying() || player.getPlayWhenReady())) {
            player.pause();
            android.util.Log.i(TAG, "paused by audio focus: " + reason);
        }
    }

    private void enterImmersive() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            enterImmersive();
        }
    }

    // ---------------------------------------------------------------- 弹幕

    /** 视频流拿到 cid 后安排弹幕加载（直播/PGC 跳过；直播弹幕 WS 不要求）。 */
    private void scheduleDanmakuLoad(final long cid) {
        if (isLive || epId > 0 || cid <= 0) {
            return;
        }
        ensureAid(new BiliClient.Callback<Long>() {
            @Override
            public void onSuccess(final Long aid) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        loadDanmakuSegments(aid == null ? -1L : aid, cid);
                    }
                });
            }

            @Override
            public void onError(final String reason) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        android.util.Log.w(TAG, "aid resolve failed: " + reason);
                        showHint(getString(R.string.player_danmaku_load_failed));
                    }
                });
            }
        });
    }

    /**
     * seg.so 加载：段数按视频时长计算（ceil(duration/360s)，上限 DANMAKU_MAX_SEGMENTS），
     * 只请求有效段；首段完成即渐进显示；部分段失败由 BiliClient 内部降级 list.so 合并；
     * 全部失败/空结果再降级 list.so。
     */
    private void loadDanmakuSegments(final long aid, final long cid) {
        if (aid <= 0) {
            showHint(getString(R.string.player_danmaku_load_failed));
            return;
        }
        int segments = DANMAKU_MAX_SEGMENTS;
        if (videoDurationSec > 0) {
            long need = (videoDurationSec + DANMAKU_SEG_SEC - 1) / DANMAKU_SEG_SEC;
            segments = (int) Math.max(1L, Math.min((long) DANMAKU_MAX_SEGMENTS, need));
        }
        danmakuAccum.clear();
        android.util.Log.i(TAG, "danmaku load: duration=" + videoDurationSec
                + "s, segments=" + segments);
        BiliClient.loadDanmaku(aid, cid, segments,
                new BiliClient.DanmakuBatchListener() {
                    @Override
                    public void onBatch(final List<DanmakuItem> batch) {
                        // BiliClient 保证主线程回调
                        danmakuAccum.addAll(batch);
                        if (danmakuView != null) {
                            danmakuView.appendItems(batch);
                        }
                        android.util.Log.i(TAG, "danmaku partial: +" + batch.size()
                                + ", total=" + danmakuAccum.size());
                    }
                },
                new BiliClient.Callback<List<DanmakuItem>>() {
            @Override
            public void onSuccess(final List<DanmakuItem> list) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (list != null && !list.isEmpty()) {
                            applyDanmaku(list, "seg");
                        } else {
                            android.util.Log.i(TAG, "seg.so empty, trying list.so");
                            loadDanmakuLegacyFallback(cid);
                        }
                    }
                });
            }

            @Override
            public void onError(final String reason) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        android.util.Log.w(TAG, "danmaku seg.so failed: " + reason);
                        showHint(getString(R.string.player_danmaku_load_failed));
                        loadDanmakuLegacyFallback(cid);
                    }
                });
            }
        });
    }

    private void loadDanmakuLegacyFallback(final long cid) {
        BiliClient.loadDanmakuLegacy(cid, new BiliClient.Callback<List<DanmakuItem>>() {
            @Override
            public void onSuccess(final List<DanmakuItem> list) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (list != null && !list.isEmpty()) {
                            applyDanmaku(list, "legacy");
                        } else {
                            showHint(getString(R.string.player_danmaku_empty));
                        }
                    }
                });
            }

            @Override
            public void onError(final String reason) {
                android.util.Log.w(TAG, "danmaku legacy failed: " + reason);
            }
        });
    }

    private void applyDanmaku(List<DanmakuItem> list, String channel) {
        if (danmakuView == null) {
            return;
        }
        danmakuView.setItems(list);
        if (player != null) {
            danmakuView.updatePlayback(player.getCurrentPosition(), player.isPlaying());
        }
        android.util.Log.i(TAG, "danmaku applied (" + channel + "): " + list.size() + " items");
    }

    /**
     * 确保 aid 可用（弹幕/评论依赖）。intent 带 aid 直接用；否则解析
     * /x/web-interface/view?bvid= 的 data.aid（ViewData 无 aid 字段，BiliClient 不在本任务改动范围）。
     * 结果缓存并通知所有等待者；回调统一切主线程。
     */
    private void ensureAid(final BiliClient.Callback<Long> cb) {
        if (resolvedAid > 0) {
            cb.onSuccess(resolvedAid);
            return;
        }
        aidWaiters.add(cb);
        if (aidResolving) {
            return;
        }
        if (TextUtils.isEmpty(bvid)) {
            notifyAidWaiters("缺少 bvid");
            return;
        }
        aidResolving = true;
        final String target = bvid;
        new Thread(new Runnable() {
            @Override
            public void run() {
                long aid = -1;
                String err = null;
                Request req = new Request.Builder()
                        .url("https://api.bilibili.com/x/web-interface/view?bvid=" + target)
                        .header("User-Agent", BiliClient.UA)
                        .header("Referer", BiliClient.REFERER)
                        .get().build();
                Response resp = null;
                try {
                    resp = auxHttp().newCall(req).execute();
                    if (!resp.isSuccessful() || resp.body() == null) {
                        err = "HTTP " + resp.code();
                    } else {
                        JSONObject root = new JSONObject(resp.body().string());
                        JSONObject data = root.optJSONObject("data");
                        aid = data == null ? -1 : data.optLong("aid", -1);
                        if (aid <= 0) {
                            err = "响应无 aid";
                        }
                    }
                } catch (Exception e) {
                    err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                } finally {
                    if (resp != null) {
                        resp.close();
                    }
                }
                final long fAid = aid;
                final String fErr = err;
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        aidResolving = false;
                        if (fAid > 0) {
                            resolvedAid = fAid;
                            android.util.Log.i(TAG, "aid resolved: " + fAid);
                            List<BiliClient.Callback<Long>> waiters =
                                    new ArrayList<>(aidWaiters);
                            aidWaiters.clear();
                            for (BiliClient.Callback<Long> w : waiters) {
                                w.onSuccess(fAid);
                            }
                        } else {
                            notifyAidWaiters(fErr == null ? "解析失败" : fErr);
                        }
                    }
                });
            }
        }, "aid-resolve").start();
    }

    private void notifyAidWaiters(String reason) {
        List<BiliClient.Callback<Long>> waiters = new ArrayList<>(aidWaiters);
        aidWaiters.clear();
        for (BiliClient.Callback<Long> w : waiters) {
            w.onError(reason == null ? "失败" : reason);
        }
        android.util.Log.w(TAG, "aid resolve failed: " + reason);
    }

    private synchronized OkHttpClient auxHttp() {
        if (auxHttp == null) {
            auxHttp = new OkHttpClient.Builder()
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(15, TimeUnit.SECONDS)
                    .build();
        }
        return auxHttp;
    }

    // ---------------------------------------------------------------- 弹幕开关 / 控制条 / 提示

    private void toggleDanmaku() {
        danmakuEnabled = !danmakuEnabled;
        if (danmakuView != null) {
            // VOD：滚动飞行弹幕开/关；直播：飞行弹幕开/关（墙上时钟模式同样受此开关控制）
            danmakuView.setEnabled(danmakuEnabled);
        }
        // 直播模式：聊天列表独立由「弹幕列表」开关控制（默认关），此处只同步可见性
        if (isLive && liveDanmakuOverlay != null) {
            liveDanmakuOverlay.setVisibility(danmakuEnabled && liveChatListEnabled
                    ? View.VISIBLE : View.GONE);
            if (!danmakuEnabled) {
                liveDanmakuOverlay.clear();
            } else if (liveChatListEnabled && liveDanmakuWanted) {
                startLiveDanmaku(); // 关闭期间可能已断连，重新拉起
            }
        }
        showHint(getString(danmakuEnabled ? R.string.player_hint_danmaku_on
                : R.string.player_hint_danmaku_off));
        updateMenuDanmakuLabel();
        android.util.Log.i(TAG, "danmaku toggled: " + (danmakuEnabled ? "on" : "off")
                + (isLive ? " (live)" : ""));
    }

    // ---------------------------------------------------------------- 弹幕设置面板 / 聊天列表

    /** 设置面板持久化回调：写 Prefs（重启播放页生效）+ 日志。 */
    private final DanmakuSettingsPanel.Listener dmSettingsListener =
            new DanmakuSettingsPanel.Listener() {
                @Override
                public void onDanmakuSettingsPersist(int opacity, int fontStep, int area,
                                                     int speedStep, int typeMask) {
                    Prefs.setDanmakuOpacity(opacity);
                    Prefs.setDanmakuFontStep(fontStep);
                    Prefs.setDanmakuDisplayArea(area);
                    Prefs.setDanmakuSpeedStep(speedStep);
                    Prefs.setDanmakuTypeMask(typeMask);
                    android.util.Log.i(TAG, "danmaku settings persisted: opacity=" + opacity
                            + ", fontStep=" + fontStep + ", area=" + area
                            + ", speedStep=" + speedStep + ", typeMask=0x"
                            + Integer.toHexString(typeMask));
                }

                @Override
                public void onDanmakuSettingsClosed() {
                    showHint(getString(R.string.player_hint_dm_settings_applied));
                }
            };

    /** Prefs 弹幕设置 → DanmakuView（onCreate/onNewIntent 调用；播放页启动即生效）。 */
    private void applyDanmakuSettings() {
        if (danmakuView == null) {
            return;
        }
        float[] fontScales = {0.8f, 1.0f, 1.3f};   // 小/中/大
        float[] speedFactors = {1.3f, 1.0f, 0.75f}; // 慢/适中/快
        int fontStep = Math.max(0, Math.min(2, Prefs.getDanmakuFontStep()));
        int speedStep = Math.max(0, Math.min(2, Prefs.getDanmakuSpeedStep()));
        danmakuView.setOpacityPercent(Prefs.getDanmakuOpacity());
        danmakuView.setFontScalePercent(fontScales[fontStep]);
        danmakuView.setDisplayArea(Prefs.getDanmakuDisplayArea());
        danmakuView.setSpeedFactor(speedFactors[speedStep]);
        danmakuView.setTypeMask(Prefs.getDanmakuTypeMask());
        android.util.Log.i(TAG, "danmaku settings applied: opacity="
                + Prefs.getDanmakuOpacity() + ", fontStep=" + fontStep
                + ", area=" + Prefs.getDanmakuDisplayArea()
                + ", speedStep=" + speedStep + ", typeMask=0x"
                + Integer.toHexString(Prefs.getDanmakuTypeMask()));
    }

    /** 控制条「弹幕设置」：收起控制条并打开设置面板。 */
    private void openDanmakuSettings() {
        if (danmakuSettingsPanel == null) {
            return;
        }
        if (menuVisible) {
            hideMenu();
        }
        danmakuSettingsPanel.open();
        android.util.Log.i(TAG, "danmaku settings panel opened");
    }

    /** 直播「弹幕列表」开关（默认关）：开=右下聊天列表可见并拉起 WS。 */
    private void toggleChatList() {
        if (!isLive) {
            return;
        }
        liveChatListEnabled = !liveChatListEnabled;
        if (liveDanmakuOverlay != null) {
            liveDanmakuOverlay.setVisibility(liveChatListEnabled && danmakuEnabled
                    ? View.VISIBLE : View.GONE);
            if (!liveChatListEnabled) {
                liveDanmakuOverlay.clear();
            }
        }
        if (liveChatListEnabled && liveDanmakuWanted && danmakuEnabled) {
            startLiveDanmaku(); // 关闭期间可能已断连，重新拉起
        }
        updateChatlistLabel();
        showHint(getString(liveChatListEnabled ? R.string.player_hint_chatlist_on
                : R.string.player_hint_chatlist_off));
        android.util.Log.i(TAG, "chat list toggled: "
                + (liveChatListEnabled ? "on" : "off"));
    }

    private void updateChatlistLabel() {
        if (menuChatlistButton != null) {
            menuChatlistButton.setText(liveChatListEnabled
                    ? R.string.player_menu_chatlist_on : R.string.player_menu_chatlist_off);
        }
    }

    private void updateMenuDanmakuLabel() {
        if (menuDanmakuButton != null) {
            menuDanmakuButton.setText(danmakuEnabled
                    ? R.string.player_menu_danmaku_on : R.string.player_menu_danmaku_off);
        }
    }

    // ---------------------------------------------------------------- 直播实时弹幕（WS）

    /**
     * 拉起直播弹幕：WBI → getDanmuInfo → WS（client 内部处理鉴权/心跳/重连/风控）。
     * 仅直播模式调用；已在连接中则幂等跳过。与 VOD 弹幕互斥：直播不加载 seg.so。
     */
    private void startLiveDanmaku() {
        if (!isLive || roomId <= 0) {
            return;
        }
        if (liveDanmakuClient != null && liveDanmakuClient.isActive()) {
            return; // 已在连接/已连接
        }
        liveDanmakuWanted = true;
        liveDanmakuErrorShown = false;
        if (liveDanmakuOverlay != null && danmakuEnabled && liveChatListEnabled) {
            liveDanmakuOverlay.setVisibility(View.VISIBLE);
        }
        LiveDanmakuClient client = new LiveDanmakuClient(new LiveDanmakuClient.Callback() {
            @Override
            public void onConnected() {
                liveDanmakuErrorShown = false;
                android.util.Log.i(TAG, "live danmaku connected room=" + roomId);
            }

            @Override
            public void onDanmaku(String text, String user, int color, long tsMs) {
                // 兼容回落路径：默认只喂聊天列表（飞行弹幕走 onDanmakuEx）
                if (liveDanmakuOverlay != null && liveChatListEnabled && danmakuEnabled) {
                    liveDanmakuOverlay.addDanmaku(text, user, color);
                }
            }

            @Override
            public void onDanmakuEx(String text, String user, int color, long tsMs,
                                    int mode, int fontSize) {
                // 飞行弹幕（直播默认形态）：墙上时钟模式推入 DanmakuView
                if (danmakuView != null && danmakuView.isLiveMode() && danmakuEnabled) {
                    DanmakuItem item = new DanmakuItem();
                    item.text = text;
                    item.color = color;
                    item.mode = mode;
                    item.fontSize = fontSize > 0 ? fontSize : 25;
                    item.progressMs = tsMs;
                    danmakuView.pushLive(item);
                }
                // 聊天列表（可选，默认关）：右下列表
                if (liveDanmakuOverlay != null && liveChatListEnabled && danmakuEnabled) {
                    liveDanmakuOverlay.addDanmaku(text, user, color);
                }
            }

            @Override
            public void onError(String message, boolean willRetry) {
                android.util.Log.w(TAG, "live danmaku error: " + message
                        + " willRetry=" + willRetry);
                if (liveDanmakuErrorShown) {
                    return; // 重连期间只提示一次，避免刷屏
                }
                liveDanmakuErrorShown = true;
                if (danmakuEnabled) {
                    showHint(getString(R.string.player_live_danmaku_error, message));
                }
            }

            @Override
            public void onClosed() {
                android.util.Log.i(TAG, "live danmaku closed room=" + roomId);
            }
        });
        liveDanmakuClient = client;
        client.start(roomId);
    }

    /** 仅关闭 WS 连接（onPause 路径）：保留 wanted 标记，onResume 可恢复。 */
    private void closeLiveDanmakuConnection() {
        if (liveDanmakuClient != null) {
            android.util.Log.i(TAG, "close live danmaku (background): "
                    + liveDanmakuClient.statsLine());
            liveDanmakuClient.close();
            liveDanmakuClient = null;
        }
    }

    /** 停止直播弹幕（切房间/退出/转 VOD）：关 WS + 清列表 + 清标记。 */
    private void stopLiveDanmaku() {
        if (liveDanmakuClient != null) {
            liveDanmakuClient.close();
            liveDanmakuClient = null;
        }
        liveDanmakuWanted = false;
        if (liveDanmakuOverlay != null) {
            liveDanmakuOverlay.clear();
        }
    }

    private void toggleMenu() {
        if (menuVisible) {
            hideMenu();
        } else {
            showMenu();
        }
    }

    private void showMenu() {
        menuVisible = true;
        updateMenuDanmakuLabel();
        updateChatlistLabel();
        menuBar.setVisibility(View.VISIBLE);
        showOverlay();
        menuDanmakuButton.requestFocus();
        android.util.Log.i(TAG, "menu shown");
    }

    private void hideMenu() {
        menuVisible = false;
        menuBar.setVisibility(View.GONE);
        menuBar.clearFocus();
        scheduleOverlayHide();
        android.util.Log.i(TAG, "menu hidden");
    }

    /** 控制条条目间焦点移动（LEFT/RIGHT；CENTER 由焦点按钮自身消费；跳过隐藏项）。 */
    private void focusMenuButton(int direction) {
        Button[] buttons = {menuDanmakuButton, menuCommentsButton, menuQualityButton,
                menuDmSettingsButton, menuChatlistButton};
        View focused = getCurrentFocus();
        int idx = -1;
        for (int i = 0; i < buttons.length; i++) {
            if (buttons[i] == focused) {
                idx = i;
            }
        }
        int next = idx < 0 ? 0 : (idx + direction + buttons.length) % buttons.length;
        // 跳过 GONE 项（如「弹幕列表」仅直播可见），最多绕行一圈
        for (int guard = 0; guard < buttons.length; guard++) {
            if (buttons[next] != null
                    && buttons[next].getVisibility() == View.VISIBLE) {
                buttons[next].requestFocus();
                return;
            }
            next = (next + direction + buttons.length) % buttons.length;
        }
    }

    private void toggleCommentPanel() {
        if (commentPanel == null) {
            return;
        }
        if (commentPanel.isOpen()) {
            commentPanel.close();
            return;
        }
        hideMenu();
        ensureAid(new BiliClient.Callback<Long>() {
            @Override
            public void onSuccess(final Long aid) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (aid == null || aid <= 0) {
                            showHint(getString(R.string.player_comments_need_aid));
                            return;
                        }
                        if (commentPanel != null) {
                            commentPanel.open(aid);
                        }
                    }
                });
            }

            @Override
            public void onError(final String reason) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        android.util.Log.w(TAG, "open comments failed, aid: " + reason);
                        showHint(getString(R.string.player_comments_need_aid));
                    }
                });
            }
        });
    }

    /** 清晰度循环切换：360→480→720→1080→1080P+→4K→360；切换后重取播放地址。 */
    private void cycleQuality() {
        if (isLive) {
            showHint(getString(R.string.player_quality_live));
            return;
        }
        int cur = Prefs.getQuality();
        int next;
        if (cur == Prefs.QN_360) {
            next = Prefs.QN_480;
        } else if (cur == Prefs.QN_480) {
            next = Prefs.QN_720;
        } else if (cur == Prefs.QN_720) {
            next = Prefs.QN_1080;
        } else if (cur == Prefs.QN_1080) {
            next = Prefs.QN_1080P;
        } else if (cur == Prefs.QN_1080P) {
            next = Prefs.QN_4K;
        } else {
            next = Prefs.QN_360;
        }
        Prefs.setQuality(next);
        qualityView.setText(Prefs.qualityLabel(next));
        showHint(getString(R.string.player_quality_changed, Prefs.qualityLabel(next)));
        android.util.Log.i(TAG, "quality cycled: " + cur + " -> " + next);
        fetching = false;
        startPlaybackFlow();
    }

    /** 居中提示（1.6s 后自动淡出）。 */
    private void showHint(String text) {
        if (hintView == null) {
            return;
        }
        handler.removeCallbacks(hintHideRunnable);
        hintView.setText(text);
        hintView.setAlpha(1f);
        hintView.setVisibility(View.VISIBLE);
        handler.postDelayed(hintHideRunnable, 1600);
    }

    // ---------------------------------------------------------------- 叠层淡出（3s 无操作）

    private void showOverlay() {
        handler.removeCallbacks(overlayHideRunnable);
        if (topBar != null) {
            topBar.setAlpha(1f);
        }
        if (bottomBar != null) {
            bottomBar.setAlpha(1f);
        }
    }

    private void scheduleOverlayHide() {
        // 菜单/评论面板打开时不隐藏叠层
        if (menuVisible || (commentPanel != null && commentPanel.isOpen())) {
            return;
        }
        handler.removeCallbacks(overlayHideRunnable);
        handler.postDelayed(overlayHideRunnable, OVERLAY_HIDE_DELAY_MS);
    }

    private void hideOverlay() {
        if (menuVisible || (commentPanel != null && commentPanel.isOpen())) {
            return;
        }
        if (topBar != null) {
            topBar.animate().alpha(0f).setDuration(300).start();
        }
        if (bottomBar != null) {
            bottomBar.animate().alpha(0f).setDuration(300).start();
        }
    }

    // ---------------------------------------------------------------- 直播

    private void startLiveFlow() {
        if (roomId <= 0) {
            showError(getString(R.string.player_missing_room));
            return;
        }
        fetching = true;
        showLoading(getString(R.string.player_loading));
        liveBadge.setVisibility(View.VISIBLE);
        android.util.Log.i(TAG, "live flow: room=" + roomId);
        BiliClient.fetchLiveRoomInfo(roomId, new BiliClient.Callback<LiveRoomInfo>() {
            @Override
            public void onSuccess(final LiveRoomInfo info) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        fetching = false;
                        if (info == null) {
                            showError(getString(R.string.player_live_info_failed, "空响应"));
                            return;
                        }
                        if (!TextUtils.isEmpty(info.title)) {
                            titleView.setText(info.title);
                        }
                        if (info.online > 0) {
                            qualityView.setText(info.online + " 人气");
                        }
                        if (!info.isLive()) {
                            android.util.Log.i(TAG, "room " + roomId + " not live, status="
                                    + info.live_status);
                            showError(getString(R.string.player_live_not_started));
                            return;
                        }
                        fetchLiveStream();
                    }
                });
            }

            @Override
            public void onError(final String reason) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        fetching = false;
                        android.util.Log.w(TAG, "live room info failed: " + reason);
                        showError(getString(R.string.player_live_info_failed,
                                reason == null ? "网络异常" : reason));
                    }
                });
            }
        });
    }

    /** 拉直播流地址：BiliClient 内部 FLV 优先；FLV 播放失败时 onPlayerError 降级 HLS。 */
    private void fetchLiveStream() {
        showLoading(getString(R.string.player_live_addr_loading));
        BiliClient.fetchLivePlayInfo(roomId, new BiliClient.Callback<LivePlayInfo>() {
            @Override
            public void onSuccess(final LivePlayInfo info) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (info == null || TextUtils.isEmpty(info.url)) {
                            showError(getString(R.string.player_live_no_stream));
                            return;
                        }
                        hideState();
                        liveFlvAttempted = "flv".equals(info.format);
                        // 直播流地址就绪：拉起实时弹幕 WS（与 VOD seg.so 弹幕互斥，直播不加载）
                        startLiveDanmaku();
                        android.util.Log.i(TAG, "live stream: format=" + info.format
                                + ", qn=" + info.qn + ", codec=" + info.codec);
                        if (BuildConfig.DEBUG && getIntent() != null
                                && getIntent().getBooleanExtra("debug_skip_flv", false)) {
                            // 调试参数（仅 debug 构建生效）：跳过 FLV 主路径，
                            // 直接执行 HLS 回退链路，验证回退真实可播。
                            android.util.Log.i(TAG, "debug_skip_flv: "
                                    + "skipping FLV primary, exercising HLS fallback");
                            liveFlvAttempted = true;
                            fetchLiveHlsUrl();
                            return;
                        }
                        prepareSource(info.url, info.backupUrl);
                    }
                });
            }

            @Override
            public void onError(final String reason) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        fetching = false;
                        android.util.Log.w(TAG, "live playinfo failed: " + reason);
                        showError(getString(R.string.player_live_addr_failed,
                                reason == null ? "网络异常" : reason));
                    }
                });
            }
        });
    }

    /**
     * HLS 降级地址：直连 getRoomPlayInfo（protocol=1 仅 HLS）。
     * URL = url_info[0].host + codec[].base_url + url_info[0].extra（与 BiliClient 同规则）。
     */
    private void fetchLiveHlsUrl() {
        final long target = roomId;
        new Thread(new Runnable() {
            @Override
            public void run() {
                String url = null;
                String err = null;
                Request req = new Request.Builder()
                        .url("https://api.live.bilibili.com/xlive/web-room/v2/index/getRoomPlayInfo"
                                + "?room_id=" + target + "&protocol=1&format=1,2&codec=0,1"
                                + "&qn=10000&platform=web&ptype=8")
                        .header("User-Agent", BiliClient.UA)
                        .header("Referer", BiliClient.LIVE_REFERER)
                        .get().build();
                Response resp = null;
                try {
                    resp = auxHttp().newCall(req).execute();
                    if (!resp.isSuccessful() || resp.body() == null) {
                        err = "HTTP " + resp.code();
                    } else {
                        url = parseHlsUrl(new JSONObject(resp.body().string()));
                        if (url == null) {
                            err = "响应中未找到 HLS 地址（playurl 解析为空）";
                        }
                    }
                } catch (Exception e) {
                    err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                } finally {
                    if (resp != null) {
                        resp.close();
                    }
                }
                final String fUrl = url;
                final String fErr = err;
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        fetching = false;
                        if (!TextUtils.isEmpty(fUrl)) {
                            android.util.Log.i(TAG, "live HLS fallback url ok");
                            showHint(getString(R.string.player_live_hls_fallback));
                            hideState();
                            prepareSource(fUrl, null);
                        } else {
                            android.util.Log.w(TAG, "live HLS fallback failed: " + fErr);
                            showError(getString(R.string.player_live_addr_failed,
                                    fErr == null ? "HLS 不可用" : fErr));
                        }
                    }
                });
            }
        }, "live-hls").start();
    }

    /** 从 getRoomPlayInfo JSON 提取 HLS 地址：http_hls → ts 优先 → avc 优先。 */
    private static String parseHlsUrl(JSONObject root) throws Exception {
        JSONObject data = root.optJSONObject("data");
        JSONObject playurlInfo = data == null ? null : data.optJSONObject("playurl_info");
        JSONObject playurl = playurlInfo == null ? null : playurlInfo.optJSONObject("playurl");
        if (playurl == null) {
            return null;
        }
        org.json.JSONArray streams = playurl.optJSONArray("stream");
        if (streams == null) {
            return null;
        }
        JSONObject targetCodec = null;
        for (int i = 0; i < streams.length() && targetCodec == null; i++) {
            JSONObject stream = streams.optJSONObject(i);
            if (stream == null || !"http_hls".equals(stream.optString("protocol_name"))) {
                continue;
            }
            org.json.JSONArray formats = stream.optJSONArray("format");
            if (formats == null) {
                continue;
            }
            for (int j = 0; j < formats.length(); j++) {
                JSONObject format = formats.optJSONObject(j);
                if (format == null || !"ts".equals(format.optString("format_name"))) {
                    continue;
                }
                org.json.JSONArray codecs = format.optJSONArray("codec");
                if (codecs == null) {
                    continue;
                }
                for (int k = 0; k < codecs.length(); k++) {
                    JSONObject codec = codecs.optJSONObject(k);
                    if (codec == null || TextUtils.isEmpty(codec.optString("base_url"))) {
                        continue;
                    }
                    if ("avc".equals(codec.optString("codec_name")) || targetCodec == null) {
                        targetCodec = codec;
                    }
                    if ("avc".equals(codec.optString("codec_name"))) {
                        break;
                    }
                }
            }
        }
        if (targetCodec == null) {
            return null;
        }
        // url_info 挂在 codec 对象上（host + extra 拼出完整带签名 CDN 地址）
        org.json.JSONArray urlInfos = targetCodec.optJSONArray("url_info");
        String host = null;
        String extra = "";
        if (urlInfos != null) {
            for (int i = 0; i < urlInfos.length(); i++) {
                JSONObject ui = urlInfos.optJSONObject(i);
                if (ui != null && !TextUtils.isEmpty(ui.optString("host"))) {
                    host = ui.optString("host");
                    extra = ui.optString("extra");
                    break;
                }
            }
        }
        if (TextUtils.isEmpty(host)) {
            return null;
        }
        return host + targetCodec.optString("base_url") + extra;
    }
}