package com.csy.bilitv;

import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * 主页：顶部 Tab（推荐/热门/搜索/我的）+ 4 列视频网格。
 * - Tab 获焦即切换内容（D-pad 左右移动，选中态粉色高亮）；
 * - 卡片焦点放大 1.08 + 白描边，OK 进入播放页；
 * - 加载/失败/空态中文提示，失败可重试；滚动到底自动翻页；
 * - 每个 Tab 的数据独立缓存，切回不重复请求。
 */
public class MainActivity extends AppCompatActivity implements VideoGridAdapter.Listener {

    private static final String TAG = "BiliTV.Main";

    private static final int MODE_RECOMMEND = 0;
    private static final int MODE_HOT = 1;
    private static final int MODE_SEARCH = 2;
    private static final int MODE_MINE = 3;

    private TextView[] tabs;
    private LinearLayout searchBar;
    private EditText keywordEdit;
    private Button searchButton;
    private RecyclerView grid;
    private LinearLayout settingsPanel;
    private LinearLayout stateView;
    private ProgressBar stateProgress;
    private TextView stateText;
    private Button retryButton;

    private VideoGridAdapter adapter;
    private int mode = MODE_RECOMMEND;
    /** 本次加载完成后是否把焦点移到第一个卡片（Tab 获焦触发的加载不抢焦点）。 */
    private boolean focusOnLoadComplete = true;

    // 推荐（rcmd）状态
    private final List<Models.VideoCard> recommendList = new ArrayList<>();
    private int recommendIdx = 1;
    private boolean recommendLoading;
    private boolean recommendDone;

    // 热门（popular）状态
    private final List<Models.VideoCard> hotList = new ArrayList<>();
    private int hotPage = 1;
    private boolean hotLoading;
    private boolean hotDone;

    // 搜索状态
    private final List<Models.VideoCard> searchList = new ArrayList<>();
    private String lastKeyword = "";
    private int searchPage = 1;
    private boolean searchLoading;
    private boolean searchDone;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Prefs.init(this);
        setContentView(R.layout.activity_main);
        enterImmersive();

        tabs = new TextView[]{
                findViewById(R.id.tab_recommend),
                findViewById(R.id.tab_hot),
                findViewById(R.id.tab_search),
                findViewById(R.id.tab_mine),
        };
        searchBar = findViewById(R.id.search_bar);
        keywordEdit = findViewById(R.id.et_keyword);
        searchButton = findViewById(R.id.btn_search);
        grid = findViewById(R.id.grid_rv);
        settingsPanel = findViewById(R.id.settings_panel);
        stateView = findViewById(R.id.state_view);
        stateProgress = findViewById(R.id.state_progress);
        stateText = findViewById(R.id.state_text);
        retryButton = findViewById(R.id.btn_retry);

        adapter = new VideoGridAdapter(this);
        grid.setLayoutManager(new GridLayoutManager(this, 4));
        grid.setAdapter(adapter);
        grid.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (dy <= 0) {
                    return;
                }
                RecyclerView.LayoutManager lm = rv.getLayoutManager();
                if (lm instanceof GridLayoutManager
                        && ((GridLayoutManager) lm).findLastVisibleItemPosition()
                        >= adapter.getCount() - 1) {
                    onReachedEnd();
                }
            }
        });

        bindTabs();
        bindSearch();
        bindSettings();
        retryButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                reloadCurrentMode();
            }
        });

        selectTab(MODE_RECOMMEND, false);
    }

    // ---------------------------------------------------------------- Tab

    private void bindTabs() {
        for (int i = 0; i < tabs.length; i++) {
            final int target = i;
            tabs[i].setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectTab(target, false);
                }
            });
            tabs[i].setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    // 焦点即选中：D-pad 移到哪个 Tab 就切换哪个
                    if (hasFocus) {
                        selectTab(target, true);
                    }
                }
            });
        }
    }

    private boolean tabsInitialized;

    /**
     * @param fromFocus true=Tab 因获焦切换（不把焦点抢回内容区）；
     *                  false=初始化/点击（加载完成后焦点落到第一个卡片）。
     */
    private void selectTab(int target, boolean fromFocus) {
        if (tabsInitialized && mode == target) {
            // 搜索 Tab 已聚焦时再按 OK：进入输入框（获焦驱动的重入不抢焦点）
            if (!fromFocus && target == MODE_SEARCH) {
                keywordEdit.requestFocus();
            }
            return; // 同一 Tab 重复获焦/点击不重复处理
        }
        tabsInitialized = true;
        mode = target;
        boolean isSearch = target == MODE_SEARCH;
        boolean isMine = target == MODE_MINE;
        searchBar.setVisibility(isSearch ? View.VISIBLE : View.GONE);
        settingsPanel.setVisibility(isMine ? View.VISIBLE : View.GONE);
        grid.setVisibility(isMine ? View.GONE : View.VISIBLE);

        if (isSearch) {
            // 网格是跨 Tab 共享的：切到搜索 Tab 时绑定搜索列表，避免残留上一个 Tab 的内容
            adapter.setItems(searchList);
            if (searchList.isEmpty()) {
                showState(TextUtils.isEmpty(lastKeyword)
                                ? getString(R.string.search_prompt)
                                : getString(R.string.search_empty), false);
            } else {
                hideState();
            }
            // 焦点经方向键移到搜索 Tab 时不抢占焦点到输入框（否则无法继续右移到"我的"），
            // 按 OK 键显式激活时才进入输入框
            if (!fromFocus) {
                keywordEdit.requestFocus();
            }
            return;
        }
        if (isMine) {
            hideState();
            return;
        }
        List<Models.VideoCard> cached = currentList();
        if (cached.isEmpty()) {
            focusOnLoadComplete = !fromFocus;
            loadCurrentPage(false);
        } else {
            adapter.setItems(cached);
            hideState();
            if (!fromFocus) {
                focusFirstCard();
            }
        }
    }

    private List<Models.VideoCard> currentList() {
        switch (mode) {
            case MODE_HOT:
                return hotList;
            case MODE_SEARCH:
                return searchList;
            default:
                return recommendList;
        }
    }

    private void reloadCurrentMode() {
        focusOnLoadComplete = true;
        List<Models.VideoCard> list = currentList();
        list.clear();
        if (mode == MODE_RECOMMEND) {
            recommendIdx = 1;
            recommendDone = false;
        } else if (mode == MODE_HOT) {
            hotPage = 1;
            hotDone = false;
        } else if (mode == MODE_SEARCH) {
            searchPage = 1;
            searchDone = false;
            if (TextUtils.isEmpty(lastKeyword)) {
                showState(getString(R.string.search_empty), false);
                return;
            }
        }
        adapter.setItems(list);
        loadCurrentPage(false);
    }

    // ---------------------------------------------------------------- 加载

    private void loadCurrentPage(boolean append) {
        if (mode == MODE_RECOMMEND) {
            if (recommendLoading || recommendDone) {
                return;
            }
            recommendLoading = true;
            if (!append) {
                showLoading();
            }
            final int idx = recommendIdx;
            BiliClient.fetchRcmd(idx, new BiliClient.Callback<Models.RcmdData>() {
                @Override
                public void onSuccess(Models.RcmdData data) {
                    recommendLoading = false;
                    onListLoaded(MODE_RECOMMEND, data == null ? null : data.item, append);
                }

                @Override
                public void onError(String reason) {
                    recommendLoading = false;
                    onListError(MODE_RECOMMEND, reason, append);
                }
            });
        } else if (mode == MODE_HOT) {
            if (hotLoading || hotDone) {
                return;
            }
            hotLoading = true;
            if (!append) {
                showLoading();
            }
            final int pn = hotPage;
            BiliClient.fetchPopular(pn, new BiliClient.Callback<Models.PopularData>() {
                @Override
                public void onSuccess(Models.PopularData data) {
                    hotLoading = false;
                    onListLoaded(MODE_HOT, data == null ? null : data.list, append);
                }

                @Override
                public void onError(String reason) {
                    hotLoading = false;
                    onListError(MODE_HOT, reason, append);
                }
            });
        } else if (mode == MODE_SEARCH) {
            if (searchLoading || searchDone || TextUtils.isEmpty(lastKeyword)) {
                return;
            }
            searchLoading = true;
            if (!append) {
                showLoading();
            }
            final int page = searchPage;
            BiliClient.search(lastKeyword, page, new BiliClient.Callback<Models.SearchData>() {
                @Override
                public void onSuccess(Models.SearchData data) {
                    searchLoading = false;
                    onSearchLoaded(data, append);
                }

                @Override
                public void onError(String reason) {
                    searchLoading = false;
                    onListError(MODE_SEARCH, reason, append);
                }
            });
        }
    }

    private void onListLoaded(int loadedMode, @Nullable List<Models.VideoCard> cards,
                              boolean append) {
        if (loadedMode != mode) {
            return; // 用户已切走，丢弃过期响应
        }
        List<Models.VideoCard> target = currentList();
        if (cards == null || cards.isEmpty()) {
            if (!append) {
                showState(mode == MODE_SEARCH ? getString(R.string.search_empty)
                        : getString(R.string.empty), false);
            }
            markDone();
            return;
        }
        if (append) {
            adapter.addItems(cards);
            target.addAll(cards);
        } else {
            target.clear();
            target.addAll(cards);
            adapter.setItems(target);
            hideState();
            if (focusOnLoadComplete) {
                focusOnLoadComplete = false;
                focusFirstCard();
            }
        }
        advancePage();
    }

    private void onSearchLoaded(Models.SearchData data, boolean append) {
        if (mode != MODE_SEARCH) {
            return;
        }
        List<Models.VideoCard> cards = convertSearch(data == null ? null : data.result);
        if (data != null && data.numPages > 0 && searchPage >= data.numPages) {
            searchDone = true;
        }
        onListLoaded(MODE_SEARCH, cards, append);
    }

    /** 搜索结果为空/全非视频时的兜底提示。 */
    private List<Models.VideoCard> convertSearch(@Nullable List<Models.SearchResult> results) {
        List<Models.VideoCard> cards = new ArrayList<>();
        if (results == null) {
            return cards;
        }
        for (Models.SearchResult r : results) {
            if (r == null || !"video".equals(r.type) || TextUtils.isEmpty(r.bvid)) {
                continue;
            }
            Models.VideoCard c = new Models.VideoCard();
            c.bvid = r.bvid;
            c.cid = 0; // 搜索接口不带 cid，播放前走 view 接口
            c.pic = r.pic;
            // 搜索标题含 <em class="keyword"> 标签与 HTML 实体（&quot; 等），统一解码去标签
            c.title = TextUtils.isEmpty(r.title) ? ""
                    : android.text.Html.fromHtml(r.title).toString().trim();
            c.duration = parseClock(r.duration);
            c.owner = new Models.Owner();
            c.owner.name = r.author == null ? "未知UP主" : r.author;
            c.stat = new Models.Stat();
            c.stat.view = r.play;
            cards.add(c);
        }
        return cards;
    }

    /** "12:34" / "1:02:33" → 秒；解析失败返回 0（不显示时长）。 */
    private static long parseClock(@Nullable String clock) {
        if (TextUtils.isEmpty(clock)) {
            return 0;
        }
        String[] parts = clock.split(":");
        long seconds = 0;
        for (String p : parts) {
            try {
                seconds = seconds * 60 + Long.parseLong(p.trim());
            } catch (NumberFormatException e) {
                return 0;
            }
        }
        return seconds;
    }

    private void onListError(int errMode, String reason, boolean append) {
        if (errMode != mode) {
            return;
        }
        android.util.Log.w(TAG, "load failed: " + reason);
        if (append) {
            Toast.makeText(this, getString(R.string.load_more_failed, reason),
                    Toast.LENGTH_SHORT).show();
        } else {
            showState(getString(R.string.load_failed, reason), true);
        }
    }

    private void markDone() {
        if (mode == MODE_RECOMMEND) {
            recommendDone = true;
        } else if (mode == MODE_HOT) {
            hotDone = true;
        } else if (mode == MODE_SEARCH) {
            searchDone = true;
        }
    }

    private void advancePage() {
        if (mode == MODE_RECOMMEND) {
            recommendIdx++;
        } else if (mode == MODE_HOT) {
            hotPage++;
        } else if (mode == MODE_SEARCH) {
            searchPage++;
        }
    }

    @Override
    public void onReachedEnd() {
        boolean loading;
        boolean done;
        if (mode == MODE_HOT) {
            loading = hotLoading;
            done = hotDone;
        } else if (mode == MODE_SEARCH) {
            loading = searchLoading;
            done = searchDone;
        } else {
            loading = recommendLoading;
            done = recommendDone;
        }
        if (!loading && !done) {
            loadCurrentPage(true);
        }
    }

    // ---------------------------------------------------------------- 搜索

    private void bindSearch() {
        searchButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                doSearch();
            }
        });
        keywordEdit.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEARCH
                        || actionId == EditorInfo.IME_ACTION_DONE
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                    doSearch();
                    return true;
                }
                return false;
            }
        });
    }

    private void doSearch() {
        focusOnLoadComplete = true;
        String kw = keywordEdit.getText() == null ? "" : keywordEdit.getText().toString().trim();
        if (TextUtils.isEmpty(kw)) {
            Toast.makeText(this, "请输入搜索关键词", Toast.LENGTH_SHORT).show();
            return;
        }
        lastKeyword = kw;
        searchPage = 1;
        searchDone = false;
        searchList.clear();
        adapter.setItems(searchList);
        loadCurrentPage(false);
    }

    // ---------------------------------------------------------------- 设置（我的）

    private void bindSettings() {
        TextView versionText = findViewById(R.id.tv_version);
        versionText.setText("BiliTV " + BuildConfig.VERSION_NAME
                + " (build " + BuildConfig.VERSION_CODE + ")");

        RadioGroup qualityGroup = findViewById(R.id.rg_quality);
        int current = Prefs.getQuality();
        if (current == Prefs.QN_360) {
            qualityGroup.check(R.id.rb_q360);
        } else if (current == Prefs.QN_480) {
            qualityGroup.check(R.id.rb_q480);
        } else {
            qualityGroup.check(R.id.rb_q720);
        }
        qualityGroup.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                int qn;
                if (checkedId == R.id.rb_q360) {
                    qn = Prefs.QN_360;
                } else if (checkedId == R.id.rb_q480) {
                    qn = Prefs.QN_480;
                } else {
                    qn = Prefs.QN_720;
                }
                Prefs.setQuality(qn);
                Toast.makeText(MainActivity.this,
                        "清晰度已切换为 " + Prefs.qualityLabel(qn), Toast.LENGTH_SHORT).show();
            }
        });
    }

    // ---------------------------------------------------------------- 状态层

    private void showLoading() {
        stateView.setVisibility(View.VISIBLE);
        stateProgress.setVisibility(View.VISIBLE);
        stateText.setText(R.string.loading);
        retryButton.setVisibility(View.GONE);
    }

    private void showState(String text, boolean withRetry) {
        stateView.setVisibility(View.VISIBLE);
        stateProgress.setVisibility(View.GONE);
        stateText.setText(text);
        retryButton.setVisibility(withRetry ? View.VISIBLE : View.GONE);
        if (withRetry) {
            retryButton.requestFocus();
        }
    }

    private void hideState() {
        stateView.setVisibility(View.GONE);
    }

    private void focusFirstCard() {
        grid.scrollToPosition(0);
        grid.post(new Runnable() {
            @Override
            public void run() {
                if (adapter.getCount() == 0) {
                    return;
                }
                RecyclerView.LayoutManager lm = grid.getLayoutManager();
                View first = lm == null ? null : lm.findViewByPosition(0);
                if (first != null) {
                    first.requestFocus();
                }
            }
        });
    }

    // ---------------------------------------------------------------- 交互

    @Override
    public void onCardActivated(Models.VideoCard card) {
        if (card == null || TextUtils.isEmpty(card.bvid)) {
            Toast.makeText(this, "视频信息不完整，无法播放", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra(PlayerActivity.EXTRA_BVID, card.bvid);
        intent.putExtra(PlayerActivity.EXTRA_TITLE, card.title);
        startActivity(intent);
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