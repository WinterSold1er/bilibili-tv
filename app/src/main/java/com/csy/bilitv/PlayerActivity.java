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
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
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
import androidx.media3.exoplayer.source.MergingMediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.ui.PlayerView;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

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

        playerView.setUseController(false);

        Intent intent = getIntent();
        bvid = intent == null ? null : intent.getStringExtra(EXTRA_BVID);
        epId = intent == null ? 0L : intent.getLongExtra(EXTRA_EP_ID, 0L);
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

        if (TextUtils.isEmpty(bvid) && epId <= 0) {
            showError("缺少 bvid/ep_id 参数");
            return;
        }
        buildPlayer();
        startPlaybackFlow();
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
                showError(detail);
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                android.util.Log.i(TAG, "onIsPlayingChanged: " + isPlaying);
                if (isPlaying) {
                    hideState();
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
                if (!TextUtils.isEmpty(data.title)) {
                    titleView.setText(data.title);
                }
                requestPlaybackUrl(cid);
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

    /** 装载媒体源并起播；记录主/备地址供停滞切换。 */
    private void prepareSource(String url, @Nullable String backupUrl) {
        if (player == null || dataSourceFactory == null) {
            return;
        }
        currentUrl = url;
        fallbackUrl = backupUrl;
        stallTicks = 0;
        bufferingTicks = 0;
        lastPosition = -1;
        android.util.Log.i(TAG, "prepare url=" + url
                + (backupUrl == null ? "" : " (backup available)"));
        player.setMediaSource(new ProgressiveMediaSource.Factory(dataSourceFactory)
                .createMediaSource(MediaItem.fromUri(url)));
        player.prepare();
        player.setPlayWhenReady(true);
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
        long dur = player.getDuration();
        String durText = (dur > 0 && dur != C.TIME_UNSET) ? formatMs(dur) : "--:--";
        progressView.setText(formatMs(pos) + " / " + durText);
        detectStall(pos);
    }

    /**
     * 停滞检测（每秒 tick）：
     * 1. 播放头连续 12s 无推进（READY 渲染冻结或 BUFFERING 下载停滞均覆盖）；
     * 2. 或连续 BUFFERING 超过 15s。
     * 满足任一条件即恢复：优先切 durl 备用地址；无备用则重新拉取 playurl
     * （CDN 边缘按请求随机调度，最多 2 次）；仍失败则提示错误+重试。
     */
    private void detectStall(long pos) {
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
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                seekRelative(-SEEK_STEP_MS);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                seekRelative(SEEK_STEP_MS);
                return true;
            default:
                return super.onKeyDown(keyCode, event);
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
    }

    @Override
    protected void onNewIntent(Intent intent) {
        // singleTop 复用：换 bvid/ep_id 重新走播放流程
        super.onNewIntent(intent);
        setIntent(intent);
        String newBvid = intent == null ? null : intent.getStringExtra(EXTRA_BVID);
        long newEpId = intent == null ? 0L : intent.getLongExtra(EXTRA_EP_ID, 0L);
        boolean bvidChanged = !TextUtils.isEmpty(newBvid) && !newBvid.equals(bvid);
        boolean epChanged = newEpId > 0 && newEpId != epId;
        if (!bvidChanged && !epChanged) {
            return;
        }
        bvid = bvidChanged ? newBvid : null;
        epId = newEpId;
        String title = intent.getStringExtra(EXTRA_TITLE);
        if (!TextUtils.isEmpty(title)) {
            titleView.setText(title);
        }
        fetching = false;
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
        requestAudioFocus();
    }

    @Override
    protected void onPause() {
        // 进入后台：暂停播放并释放音频焦点，杜绝后台出声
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
}