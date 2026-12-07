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
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * 收藏页（遥控器 TV 风格）：
 * - 第一级：收藏夹列表（标题 + 条目数，CENTER 进入夹内网格）；
 * - 第二级：夹内内容网格（FeedPage 6 列，卡片样式与主界面一致，触底分页）；
 * - BACK 逐层返回：内容网格 → 收藏夹列表 → 退出；
 * - 未登录/登录过期（-101/-403）→ “请先登录” + 去登录按钮；
 *   风控（-352/-509/412）→ “稍后再试” + 重试（BiliClient 门控已停该接口 120s）；
 * - 收藏夹列表静态缓存 5 分钟（重复进入不重复请求，遵守 ≥2s 风控约束）；
 * - 分页互斥由 FeedPage 内部 loading 标志保证。
 */
public class FavActivity extends ScaledActivityBase {

    private static final String TAG = "BiliTV.Fav";
    /** 与 MainActivity(0x1001)/PlayerActivity(0x1002) 区分的请求码。 */
    private static final int REQ_LOGIN = 0x1003;
    /** 收藏夹列表缓存有效期（API.md §0 限流建议：列表缓存 5–10 min）。 */
    private static final long CACHE_TTL_MS = 5 * 60 * 1000L;

    // 静态缓存：mid 与收藏夹列表（进程内 5 分钟）
    private static long cachedMid;
    private static List<Models.FavFolder> cachedFolders;
    private static long foldersCachedAt;

    // 状态模式
    private static final int MODE_NONE = 0;
    private static final int MODE_LOADING = 1;
    private static final int MODE_LOGIN = 2;
    private static final int MODE_RETRY = 3;

    private RecyclerView folderList;
    private FrameLayout feedHost;
    private FrameLayout body;
    private View stateRoot;
    private ProgressBar stateProgress;
    private TextView stateText;
    private TextView stateButton;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private FavFolderAdapter folderAdapter;
    private FeedPage<Models.FavMedia> feedPage;
    @Nullable
    private Models.FavFolder currentFolder;
    private boolean contentStage;
    private int stateMode = MODE_NONE;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentViewScaled(R.layout.activity_fav);

        body = findViewById(R.id.fav_body);
        folderList = findViewById(R.id.fav_folder_list);
        feedHost = findViewById(R.id.fav_feed_host);
        stateRoot = findViewById(R.id.state_action_root);
        stateProgress = findViewById(R.id.state_action_progress);
        stateText = findViewById(R.id.state_action_text);
        stateButton = findViewById(R.id.state_action_button);

        folderList.setLayoutManager(new LinearLayoutManager(this));
        folderAdapter = new FavFolderAdapter(new FavFolderAdapter.FolderCallback() {
            @Override
            public void onActivate(Models.FavFolder folder) {
                openFolder(folder);
            }
        });
        folderList.setAdapter(folderAdapter);

        findViewById(R.id.btn_fav_back).setOnClickListener(v -> handleBack());
        stateButton.setOnClickListener(v -> onStateAction());

        ensureLoggedIn();
    }

    // ---------------------------------------------------------------- 登录态

    private void ensureLoggedIn() {
        if (!AuthSession.isLogin()) {
            showState(getString(R.string.fav_login_hint), getString(R.string.go_login),
                    MODE_LOGIN);
            return;
        }
        loadFolders();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_LOGIN) {
            // 无论结果如何都重查登录态：登录成功 → 重新加载；仍无效 → 回到登录提示
            ensureLoggedIn();
        }
    }

    private void onStateAction() {
        if (stateMode == MODE_LOGIN) {
            startActivityForResult(new Intent(this, LoginActivity.class), REQ_LOGIN);
        } else if (stateMode == MODE_RETRY) {
            if (contentStage && feedPage != null) {
                hideState();
                feedPage.start();
                keepGridFocus(feedPage, findViewById(R.id.btn_fav_back));
            } else {
                loadFolders();
            }
        }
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
        // 覆盖层不透明盖住下层内容；阻断下层焦点避免焦点漏到被盖住的重试按钮
        blockFocusBelow(true);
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
        blockFocusBelow(false);
    }

    private void blockFocusBelow(boolean block) {
        int mode = block ? android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
                : android.view.ViewGroup.FOCUS_BEFORE_DESCENDANTS;
        folderList.setDescendantFocusability(mode);
        feedHost.setDescendantFocusability(mode);
    }

    // ---------------------------------------------------------------- 收藏夹列表

    private void loadFolders() {
        // 5 分钟缓存：重复进入不重复请求（风控约束）
        if (cachedFolders != null && System.currentTimeMillis() - foldersCachedAt < CACHE_TTL_MS) {
            renderFolders(cachedFolders);
            return;
        }
        showState(getString(R.string.loading), null, MODE_LOADING);
        loadMid(new BiliClient.Callback<Long>() {
            @Override
            public void onSuccess(Long mid) {
                BiliClient.fetchFavFolders(mid, new BiliClient.Callback<Models.FavFoldersData>() {
                    @Override
                    public void onSuccess(Models.FavFoldersData data) {
                        List<Models.FavFolder> list = data == null || data.list == null
                                ? new ArrayList<Models.FavFolder>() : data.list;
                        cachedFolders = list;
                        foldersCachedAt = System.currentTimeMillis();
                        if (list.isEmpty()) {
                            showState(getString(R.string.fav_empty_folders), null, MODE_NONE);
                        } else {
                            renderFolders(list);
                        }
                    }

                    @Override
                    public void onError(String reason) {
                        handleLoadError(reason, getString(R.string.fav_load_failed_fmt));
                    }
                });
            }

            @Override
            public void onError(String reason) {
                handleLoadError(reason, getString(R.string.fav_load_failed_fmt));
            }
        });
    }

    /** nav 取 mid（进程内缓存，避免重复请求）。 */
    private void loadMid(final BiliClient.Callback<Long> cb) {
        if (cachedMid > 0) {
            cb.onSuccess(cachedMid);
            return;
        }
        BiliClient.fetchNav(new BiliClient.Callback<Models.NavData>() {
            @Override
            public void onSuccess(Models.NavData data) {
                if (data != null && data.isLogin && data.mid > 0) {
                    cachedMid = data.mid;
                    cb.onSuccess(data.mid);
                } else {
                    cb.onError(getString(R.string.login_expired));
                }
            }

            @Override
            public void onError(String reason) {
                cb.onError(reason);
            }
        });
    }

    private void handleLoadError(String reason, String failedFmt) {
        if (isAuthError(reason)) {
            showState(getString(R.string.login_expired), getString(R.string.go_login),
                    MODE_LOGIN);
        } else if (isRiskError(reason)) {
            showState(getString(R.string.rate_limited), getString(R.string.retry), MODE_RETRY);
        } else {
            showState(String.format(failedFmt, reason == null ? "未知错误" : reason),
                    getString(R.string.retry), MODE_RETRY);
        }
    }

    private void renderFolders(List<Models.FavFolder> list) {
        contentStage = false;
        currentFolder = null;
        feedHost.setVisibility(android.view.View.GONE);
        folderList.setVisibility(android.view.View.VISIBLE);
        hideState();
        folderAdapter.setFolders(list);
        folderList.post(new Runnable() {
            @Override
            public void run() {
                if (folderAdapter.getItemCount() > 0) {
                    android.view.View first = folderList.getChildAt(0);
                    if (first != null) {
                        first.requestFocus();
                    }
                }
            }
        });
    }

    // ---------------------------------------------------------------- 夹内内容网格

    private void openFolder(Models.FavFolder folder) {
        if (folder == null) {
            return;
        }
        currentFolder = folder;
        contentStage = true;
        folderList.setVisibility(android.view.View.GONE);
        feedHost.setVisibility(android.view.View.VISIBLE);
        if (feedPage == null) {
            feedPage = new FeedPage<Models.FavMedia>(this,
                    new FeedPage.Loader<Models.FavMedia>() {
                        @Override
                        public void fetch(final int page,
                                          final FeedPage.PageCallback<Models.FavMedia> cb) {
                            if (currentFolder == null) {
                                cb.onError("收藏夹状态异常");
                                return;
                            }
                            BiliClient.fetchFavList(currentFolder.id, page,
                                    new BiliClient.Callback<Models.FavListData>() {
                                        @Override
                                        public void onSuccess(Models.FavListData data) {
                                            List<Models.FavMedia> medias = data == null
                                                    || data.medias == null
                                                    ? new ArrayList<Models.FavMedia>()
                                                    : data.medias;
                                            boolean hasMore = data != null && data.has_more;
                                            cb.onResult(medias, hasMore);
                                        }

                                        @Override
                                        public void onError(String reason) {
                                            if (isAuthError(reason)) {
                                                // 登录过期：覆盖层“去登录”；FeedPage 自身状态被盖住
                                                showState(getString(R.string.login_expired),
                                                        getString(R.string.go_login), MODE_LOGIN);
                                            }
                                            cb.onError(friendlyApiError(reason));
                                        }
                                    });
                        }
                    },
                    cb -> new FavMediaAdapter(cb),
                    this::playFavMedia);
            feedPage.setEmptyText(getString(R.string.fav_empty_folder));
            feedHost.addView(feedPage, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
        }
        feedPage.start();
        keepGridFocus(feedPage, findViewById(R.id.btn_fav_back));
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

    private void playFavMedia(@Nullable Models.FavMedia media) {
        if (media == null || TextUtils.isEmpty(media.bvid)) {
            Toast.makeText(this, R.string.incomplete_video, Toast.LENGTH_SHORT).show();
            return;
        }
        // 沿用现有播放契约：bvid/title（aid/cid 可选，PlayerActivity 经 view 接口解析）
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra(PlayerActivity.EXTRA_BVID, media.bvid);
        intent.putExtra(PlayerActivity.EXTRA_TITLE, media.title);
        startActivity(intent);
    }

    // ---------------------------------------------------------------- 返回键：逐层

    private void handleBack() {
        if (contentStage) {
            contentStage = false;
            feedHost.setVisibility(android.view.View.GONE);
            if (cachedFolders != null
                    && System.currentTimeMillis() - foldersCachedAt < CACHE_TTL_MS) {
                renderFolders(cachedFolders);
            } else {
                loadFolders();
            }
        } else {
            finish();
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            handleBack();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ---------------------------------------------------------------- 错误文案映射（收藏/历史共用）

    /** -101/-403：未登录或 Cookie 失效 → 引导重新登录。 */
    static boolean isAuthError(@Nullable String reason) {
        return reason != null && (reason.contains("-101") || reason.contains("-403"));
    }

    /** -352/-509/HTTP 412：风控/限流 → 稍后再试（BiliClient 门控已停该接口 120s）。 */
    static boolean isRiskError(@Nullable String reason) {
        return reason != null && (reason.contains("-352") || reason.contains("-509")
                || reason.contains("412"));
    }

    static String friendlyApiError(@Nullable String reason) {
        if (reason == null || reason.isEmpty()) {
            return "未知错误";
        }
        if (isAuthError(reason)) {
            return "登录已过期，请重新扫码登录";
        }
        if (isRiskError(reason)) {
            return "访问过于频繁，请稍后再试";
        }
        return reason;
    }
}