package com.csy.bilitv;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * 观看历史页（遥控器 TV 风格）：
 * - 网格展示历史（封面/标题/UP·时间/已看进度条），CENTER 直接播放
 *   （bvid/title/aid/cid → PlayerActivity 现有 extras 约定）；
 * - cursor 分页滚动加载（BiliClient.fetchHistory，type=archive；list 空即终止）；
 * - 未登录/登录过期（-101）→ “请先登录” + 去登录；风控 → 稍后再试 + 重试；
 * - 第一页静态缓存 5 分钟（重复进入不重复请求）；分页互斥由 FeedPage 保证；
 * - BACK/返回按钮退出。
 */
public class HistoryActivity extends ScaledActivityBase {

    private static final String TAG = "BiliTV.History";
    /** 与 MainActivity(0x1001)/PlayerActivity(0x1002)/FavActivity(0x1003) 区分。 */
    private static final int REQ_LOGIN = 0x1004;
    /** 第一页缓存有效期（API.md §0：列表缓存 5–10 min）。 */
    private static final long CACHE_TTL_MS = 5 * 60 * 1000L;

    // 第一页静态缓存（进程内 5 分钟）：list + cursor + 是否有下一页
    private static List<Models.HistoryItem> cachedFirstPage;
    private static Models.HistoryCursor cachedFirstCursor;
    private static boolean cachedFirstHasNext;
    private static long historyCachedAt;

    private static final int MODE_NONE = 0;
    private static final int MODE_LOADING = 1;
    private static final int MODE_LOGIN = 2;
    private static final int MODE_RETRY = 3;

    private FrameLayout feedHost;
    private View stateRoot;
    private ProgressBar stateProgress;
    private TextView stateText;
    private TextView stateButton;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private FeedPage<Models.HistoryItem> feedPage;
    /** 下一页游标（取上一页 data.cursor；接口无 has_more）。 */
    @Nullable
    private Models.HistoryCursor lastCursor;
    private int stateMode = MODE_NONE;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentViewScaled(R.layout.activity_history);

        feedHost = findViewById(R.id.history_feed_host);
        stateRoot = findViewById(R.id.state_action_root);
        stateProgress = findViewById(R.id.state_action_progress);
        stateText = findViewById(R.id.state_action_text);
        stateButton = findViewById(R.id.state_action_button);

        findViewById(R.id.btn_history_back).setOnClickListener(v -> finish());
        stateButton.setOnClickListener(v -> onStateAction());

        if (!AuthSession.isLogin()) {
            showState(getString(R.string.history_login_hint), getString(R.string.go_login),
                    MODE_LOGIN);
        } else {
            buildFeed();
            feedPage.start();
            keepGridFocus(feedPage, findViewById(R.id.btn_history_back));
        }
    }

    private void buildFeed() {
        if (feedPage != null) {
            return;
        }
        feedPage = new FeedPage<Models.HistoryItem>(this,
                new FeedPage.Loader<Models.HistoryItem>() {
                    @Override
                    public void fetch(int page,
                                      final FeedPage.PageCallback<Models.HistoryItem> cb) {
                        // 第一页：5 分钟缓存命中则不请求（风控约束）
                        if (page <= 1 && cachedFirstPage != null
                                && System.currentTimeMillis() - historyCachedAt < CACHE_TTL_MS) {
                            lastCursor = cachedFirstCursor;
                            cb.onResult(cachedFirstPage, cachedFirstHasNext);
                            return;
                        }
                        Models.HistoryCursor cursor = page <= 1 ? null : lastCursor;
                        if (page > 1 && lastCursor == null) {
                            cb.onError("分页状态丢失，请返回重试");
                            return;
                        }
                        BiliClient.fetchHistory(cursor,
                                new BiliClient.Callback<Models.HistoryData>() {
                                    @Override
                                    public void onSuccess(Models.HistoryData data) {
                                        List<Models.HistoryItem> list = data == null
                                                || data.list == null
                                                ? new ArrayList<Models.HistoryItem>()
                                                : data.list;
                                        lastCursor = data == null ? null : data.cursor;
                                        // 无 has_more 字段：list 非空即可能还有下一页，
                                        // 空 list 终止（API.md §3.1）
                                        boolean hasNext = !list.isEmpty();
                                        if (page <= 1) {
                                            cachedFirstPage = list;
                                            cachedFirstCursor = lastCursor;
                                            cachedFirstHasNext = hasNext;
                                            historyCachedAt = System.currentTimeMillis();
                                        }
                                        cb.onResult(list, hasNext);
                                    }

                                    @Override
                                    public void onError(String reason) {
                                        if (FavActivity.isAuthError(reason)) {
                                            showState(getString(R.string.login_expired),
                                                    getString(R.string.go_login), MODE_LOGIN);
                                        } else if (FavActivity.isRiskError(reason)) {
                                            showState(getString(R.string.rate_limited),
                                                    getString(R.string.retry), MODE_RETRY);
                                        }
                                        cb.onError(FavActivity.friendlyApiError(reason));
                                    }
                                });
                    }
                },
                cb -> new HistoryAdapter(cb),
                this::playHistory);
        feedPage.setEmptyText(getString(R.string.history_empty));
        feedHost.addView(feedPage, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
    }

    // ---------------------------------------------------------------- 状态覆盖层

    private void showState(String text, @Nullable String buttonLabel, int mode) {
        stateMode = mode;
        stateRoot.setVisibility(android.view.View.VISIBLE);
        stateProgress.setVisibility(mode == MODE_LOADING ? android.view.View.VISIBLE
                : android.view.View.GONE);
        stateText.setText(text);
        if (buttonLabel != null) {
            stateButton.setVisibility(android.view.View.VISIBLE);
            stateButton.setText(buttonLabel);
        } else {
            stateButton.setVisibility(android.view.View.GONE);
        }
        // 覆盖层不透明盖住下层网格；阻断下层焦点避免焦点漏到被盖住的重试按钮
        feedHost.setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        if (mode != MODE_LOADING) {
            // post：onCreate 阶段直接 requestFocus 会被首次布局夺走（实测落回返回按钮）
            final boolean withButton = buttonLabel != null;
            stateRoot.post(new Runnable() {
                @Override
                public void run() {
                    if (withButton) {
                        stateButton.requestFocus();
                    } else {
                        stateRoot.requestFocus();
                    }
                }
            });
        }
    }

    private void hideState() {
        stateMode = MODE_NONE;
        stateRoot.setVisibility(android.view.View.GONE);
        feedHost.setDescendantFocusability(android.view.ViewGroup.FOCUS_BEFORE_DESCENDANTS);
    }

    private void onStateAction() {
        if (stateMode == MODE_LOGIN) {
            startActivityForResult(new Intent(this, LoginActivity.class), REQ_LOGIN);
        } else if (stateMode == MODE_RETRY) {
            hideState();
            if (feedPage == null) {
                buildFeed();
            }
            feedPage.start();
            keepGridFocus(feedPage, findViewById(R.id.btn_history_back));
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_LOGIN) {
            if (AuthSession.isLogin()) {
                hideState();
                buildFeed();
                feedPage.start();
                keepGridFocus(feedPage, findViewById(R.id.btn_history_back));
            } else {
                showState(getString(R.string.history_login_hint),
                        getString(R.string.go_login), MODE_LOGIN);
            }
        }
    }

    // ---------------------------------------------------------------- 播放入口

    private void playHistory(@Nullable Models.HistoryItem item) {
        if (item == null || item.history == null
                || TextUtils.isEmpty(item.history.bvid)) {
            Toast.makeText(this, R.string.incomplete_video, Toast.LENGTH_SHORT).show();
            return;
        }
        // 沿用现有播放契约：bvid/title + aid(oid)/cid（PlayerActivity 可选 extras）
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra(PlayerActivity.EXTRA_BVID, item.history.bvid);
        intent.putExtra(PlayerActivity.EXTRA_TITLE, item.title);
        intent.putExtra(PlayerActivity.EXTRA_AID, item.history.oid);
        intent.putExtra(PlayerActivity.EXTRA_CID, item.history.cid);
        startActivity(intent);
    }

    /**
     * 焦点守护：首页加载完成后把焦点送进网格；分页追加引发 notifyDataSetChanged
     * 导致焦点丢失（落回返回按钮/无人聚焦）时再送回（12s 窗口，用户已操作网格则不抢）。
     */
    private void keepGridFocus(final FeedPage<?> feed, final View fallback) {
        final long end = System.currentTimeMillis() + 12_000L;
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (isFinishing() || isDestroyed()
                        || System.currentTimeMillis() > end) {
                    return;
                }
                RecyclerView grid = feed.getGrid();
                boolean gridReady = grid != null && grid.getAdapter() != null
                        && grid.getAdapter().getItemCount() > 0
                        && grid.getChildCount() > 0;
                View focused = getCurrentFocus();
                boolean overlayShown = stateRoot.getVisibility() == android.view.View.VISIBLE;
                boolean hostVisible = feedHost.getVisibility() == android.view.View.VISIBLE;
                if (hostVisible && !overlayShown && gridReady && !grid.hasFocus()
                        && (focused == null || focused == fallback)) {
                    feed.focusFirstItem();
                }
                handler.postDelayed(this, 500);
            }
        }, 400);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            finish();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}