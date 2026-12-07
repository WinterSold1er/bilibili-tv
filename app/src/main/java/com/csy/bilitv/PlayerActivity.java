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
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.ui.PlayerView;

import java.util.Collections;
import java.util.Locale;

/**
 * 播放页：view 接口拿 cid → playurl 拿 durl[0].url → ExoPlayer 播放。
 * - HttpDataSource 注入 UA/Referer（CDN 无 UA 会 403）；
 * - 控件极简：标题、进度时间（1s 刷新）、加载 spinner、错误码 + 原因 + 重试；
 * - D-pad：OK 播放/暂停，左右 ±10s，BACK 返回并释放；
 * - 音频焦点：前台持有 GAIN 焦点，失去焦点暂停、获得时恢复（仅当之前是播放态）；
 *   进入后台（HOME/锁屏）暂停播放并释放焦点，回前台不自动续播；
 * - onDestroy 释放 ExoPlayer 与音频焦点，避免泄漏/后台出声/重复释放。
 */
public class PlayerActivity extends AppCompatActivity {

    public static final String EXTRA_BVID = "bvid";
    public static final String EXTRA_TITLE = "title";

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

        playerView.setUseController(false);

        bvid = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_BVID);
        String title = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_TITLE);
        if (!TextUtils.isEmpty(title)) {
            titleView.setText(title);
        }
        qualityView.setText(Prefs.qualityLabel(Prefs.getQuality()));

        retryButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startPlaybackFlow();
            }
        });

        if (TextUtils.isEmpty(bvid)) {
            showError("缺少 bvid 参数");
            return;
        }
        buildPlayer();
        startPlaybackFlow();
    }

    // ---------------------------------------------------------------- 播放器

    private void buildPlayer() {
        dataSourceFactory = new DefaultHttpDataSource.Factory()
                .setUserAgent(BiliClient.UA)
                .setDefaultRequestProperties(
                        Collections.singletonMap("Referer", BiliClient.REFERER))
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

    /** view → cid → playurl → durl[0].url → prepare。 */
    private void startPlaybackFlow() {
        if (fetching || TextUtils.isEmpty(bvid)) {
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
                BiliClient.fetchPlayUrl(bvid, cid, Prefs.getQuality(),
                        new BiliClient.Callback<Models.PlayurlData>() {
                            @Override
                            public void onSuccess(Models.PlayurlData playData) {
                                fetching = false;
                                String url = firstPlayableUrl(playData);
                                if (url == null) {
                                    showError("未获取到播放地址（durl 为空，可能需要登录）");
                                    return;
                                }
                                hideState();
                                if (player == null) {
                                    buildPlayer();
                                }
                                prepareSource(url, backupUrlOf(playData, url));
                            }

                            @Override
                            public void onError(String reason) {
                                fetching = false;
                                showError("获取播放地址失败：" + reason);
                            }
                        });
            }

            @Override
            public void onError(String reason) {
                fetching = false;
                showError("获取视频信息失败：" + reason);
            }
        });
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
    private void refetchPlayUrl() {
        if (TextUtils.isEmpty(bvid) || currentCid <= 0) {
            showError("获取播放地址失败：缺少视频信息");
            return;
        }
        BiliClient.fetchPlayUrl(bvid, currentCid, Prefs.getQuality(),
                new BiliClient.Callback<Models.PlayurlData>() {
                    @Override
                    public void onSuccess(Models.PlayurlData data) {
                        String url = firstPlayableUrl(data);
                        if (url == null) {
                            showError("获取播放地址失败：durl 为空");
                            return;
                        }
                        prepareSource(url, backupUrlOf(data, url));
                    }

                    @Override
                    public void onError(String reason) {
                        showError("获取播放地址失败：" + reason);
                    }
                });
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
        // singleTop 复用：换 bvid 重新走播放流程
        super.onNewIntent(intent);
        setIntent(intent);
        String newBvid = intent == null ? null : intent.getStringExtra(EXTRA_BVID);
        if (TextUtils.isEmpty(newBvid) || newBvid.equals(bvid)) {
            return;
        }
        bvid = newBvid;
        String title = intent.getStringExtra(EXTRA_TITLE);
        if (!TextUtils.isEmpty(title)) {
            titleView.setText(title);
        }
        fetching = false;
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