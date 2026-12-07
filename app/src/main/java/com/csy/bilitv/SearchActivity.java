package com.csy.bilitv;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Intent;
import android.os.Bundle;
import android.text.Html;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * P0⑧ 搜索页（GM-036/037 + GM-032 状态层）。
 *
 * <p>官方 off_search.xml 复刻：左列 = 搜索框（放大镜 15x15 + search_text 217x26 +
 * 下划线）+ 清空/退格功能键（search_top_btn 85x32）+ 6x6 自定义键盘（{@link KeyboardView}，
 * 键 text_view 34x34，x 起 51 步进 42.5、y 起 221 步进 43）。右侧为结果网格区。
 *
 * <p>输入：屏幕键盘 OK 键追加字符；硬件键盘字符/退格/回车由 {@link #dispatchKeyEvent}
 * 接管（官方键盘无搜索键 → ENTER/IME 触发搜索）。搜索请求经 {@link HomeFetchGate}
 * ≥2s 门控（BiliClient.search 本身不带门控）。
 *
 * <p>GM-032 状态层：加载 = 官方 #loading 5x26 @589,397 竖条闪烁；空/错误沿用同层
 * 极简文案（禁大块占位）。
 */
public class SearchActivity extends ScaledActivityBase {

    private static final int MAX_KEYWORD_LEN = 32;
    private static final int GRID_SPAN = 4;

    private EditText keywordEdit;
    private KeyboardView keyboard;
    private RecyclerView results;
    private VideoGridAdapter adapter;
    private TextView stateText;
    private TextView loadingBar;
    private ObjectAnimator loadingAnim;

    private final StringBuilder keyword = new StringBuilder();
    private final List<Models.VideoCard> cards = new ArrayList<>();
    private int page;
    private int numPages;
    private boolean searching;
    private boolean hasMore;

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            // 与 MainActivity.enterImmersive 同款：隐藏系统栏 → 窗口 1280x720 →
            // ScaledLayout scale=1.0（5557 Android 13 app 区 1280x648 不再 letterbox）。
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            // 入场焦点兜底：键盘首键（官方 off_search 状态=键盘键持焦）；
            // onCreate 内 post 早于首次布局，requestFocus 会被扣住（MainActivity 同款时序）。
            if (getCurrentFocus() == null && keyboard != null) {
                View first = keyboard.firstKey();
                if (first != null) {
                    first.requestFocus();
                }
            }
        }
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentViewScaled(R.layout.activity_search);

        keywordEdit = findViewById(R.id.search_text);
        keyboard = findViewById(R.id.keyboard_view);
        results = findViewById(R.id.search_results);
        // 5557 触摸模式窗口：item root 仅 focusable 拿不到焦，attach 时补 focusableInTouchMode。
        results.addOnChildAttachStateChangeListener(new RecyclerView.OnChildAttachStateChangeListener() {
            @Override
            public void onChildViewAttachedToWindow(View view) {
                view.setFocusableInTouchMode(true);
            }

            @Override
            public void onChildViewDetachedFromWindow(View view) {
            }
        });
        stateText = findViewById(R.id.search_state_text);
        loadingBar = findViewById(R.id.loading);

        keyboard.setListener(c -> appendChar(c));
        bindTopButtons();

        adapter = new VideoGridAdapter(this::playVideo);
        results.setLayoutManager(new GridLayoutManager(this, GRID_SPAN));
        results.setAdapter(adapter);
        results.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                RecyclerView.LayoutManager lm = rv.getLayoutManager();
                if (lm instanceof GridLayoutManager && !searching && hasMore) {
                    GridLayoutManager glm = (GridLayoutManager) lm;
                    if (glm.findLastVisibleItemPosition() >= adapter.getItemCount() - GRID_SPAN) {
                        doSearchPage(page + 1);
                    }
                }
            }
        });

        // 初始焦点：首键 A（遥控即输即用）
        keyboard.post(() -> {
            View first = keyboard.firstKey();
            if (first != null) {
                first.requestFocus();
            }
        });
    }

    /** 清空/退格功能键：布局中两个 search_top_btn（第一个清空、第二个退格）。 */
    private void bindTopButtons() {
        List<View> btns = new ArrayList<>();
        collectById((android.view.ViewGroup) findViewById(android.R.id.content),
                R.id.search_top_btn, btns);
        if (btns.size() >= 1) {
            btns.get(0).setOnClickListener(v -> clearKeyword());
        }
        if (btns.size() >= 2) {
            btns.get(1).setOnClickListener(v -> backspace());
        }
    }

    // ---------------------------------------------------------------- 输入

    private void appendChar(char c) {
        if (keyword.length() >= MAX_KEYWORD_LEN) {
            return;
        }
        keyword.append(c);
        keywordEdit.setText(keyword.toString());
    }

    private void backspace() {
        if (keyword.length() == 0) {
            return;
        }
        keyword.deleteCharAt(keyword.length() - 1);
        keywordEdit.setText(keyword.toString());
    }

    private void clearKeyword() {
        keyword.setLength(0);
        keywordEdit.setText("");
    }

    /** 硬件键盘接管：字符输入/退格/回车搜索（屏幕键盘无搜索键，官方亦然）。 */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            int code = event.getKeyCode();
            if (code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                doSearch();
                return true;
            }
            if (code == KeyEvent.KEYCODE_DEL) {
                backspace();
                return true;
            }
            char c = (char) event.getUnicodeChar();
            if (Character.isLetterOrDigit(c)) {
                appendChar(Character.toUpperCase(c));
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    // ---------------------------------------------------------------- 搜索

    private void doSearch() {
        String kw = keyword.toString().trim();
        if (TextUtils.isEmpty(kw)) {
            showState(getString(R.string.search_input_hint));
            return;
        }
        page = 0;
        numPages = 0;
        hasMore = false;
        cards.clear();
        adapter.setItems(new ArrayList<>(cards));
        doSearchPage(1);
    }

    private void doSearchPage(final int nextPage) {
        if (searching) {
            return;
        }
        final String kw = keyword.toString().trim();
        if (TextUtils.isEmpty(kw)) {
            return;
        }
        searching = true;
        hideState();
        showLoading(true);
        // BiliClient.search 无门控 → HomeFetchGate.run 包裹（全局 ≥2s 串行槽）
        HomeFetchGate.run(() -> BiliClient.search(kw, nextPage,
                new BiliClient.Callback<Models.SearchData>() {
                    @Override
                    public void onSuccess(Models.SearchData data) {
                        searching = false;
                        showLoading(false);
                        page = data == null || data.page <= 0 ? nextPage : data.page;
                        numPages = data == null ? 0 : data.numPages;
                        hasMore = numPages > 0 && page < numPages;
                        List<Models.SearchResult> rs = data == null || data.result == null
                                ? new ArrayList<Models.SearchResult>() : data.result;
                        if (nextPage == 1) {
                            cards.clear();
                        }
                        cards.addAll(convertSearch(rs));
                        adapter.setItems(new ArrayList<>(cards));
                        if (cards.isEmpty()) {
                            showState(getString(R.string.search_state_empty));
                        }
                    }

                    @Override
                    public void onError(String reason) {
                        searching = false;
                        showLoading(false);
                        // 已有结果在屏：分页失败不覆盖结果区（错误文案仅在全空时提示，
                        // 避免"加载失败"叠在卡片上）。
                        if (cards.isEmpty()) {
                            showState(getString(R.string.search_state_error));
                        }
                    }
                }));
    }

    /** 搜索结果 → VideoCard（标题去 <em> 标签与 HTML 实体；与 MainActivity 搜索同构）。 */
    private List<Models.VideoCard> convertSearch(List<Models.SearchResult> results) {
        List<Models.VideoCard> out = new ArrayList<>();
        if (results == null) {
            return out;
        }
        for (Models.SearchResult r : results) {
            if (r == null || !"video".equals(r.type) || TextUtils.isEmpty(r.bvid)) {
                continue;
            }
            Models.VideoCard c = new Models.VideoCard();
            c.bvid = r.bvid;
            c.cid = 0; // 搜索接口不带 cid，播放前走 view 接口
            c.pic = r.pic;
            c.title = TextUtils.isEmpty(r.title) ? ""
                    : Html.fromHtml(r.title).toString().trim();
            c.duration = parseClock(r.duration);
            c.owner = new Models.Owner();
            c.owner.name = r.author == null ? "" : r.author;
            c.stat = new Models.Stat();
            c.stat.view = r.play;
            out.add(c);
        }
        return out;
    }

    /** "12:34" / "1:02:33" → 秒；解析失败返回 0。 */
    private static long parseClock(@Nullable String clock) {
        if (TextUtils.isEmpty(clock)) {
            return 0;
        }
        String[] parts = clock.split(":");
        long sec = 0;
        try {
            for (String p : parts) {
                sec = sec * 60 + Long.parseLong(p.trim());
            }
        } catch (NumberFormatException e) {
            return 0;
        }
        return sec;
    }

    private void playVideo(@Nullable Models.VideoCard card) {
        if (card == null || TextUtils.isEmpty(card.bvid)) {
            return;
        }
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra(PlayerActivity.EXTRA_BVID, card.bvid);
        intent.putExtra(PlayerActivity.EXTRA_TITLE, card.title);
        startActivity(intent);
    }

    // ---------------------------------------------------------------- GM-032 状态层

    /** 加载态：官方 #loading 5x26 @589,397 竖条闪烁（alpha 动画）。 */
    private void showLoading(boolean show) {
        if (show) {
            loadingBar.setVisibility(View.VISIBLE);
            if (loadingAnim == null) {
                loadingAnim = ObjectAnimator.ofFloat(loadingBar, View.ALPHA, 1f, 0.2f);
                loadingAnim.setDuration(500);
                loadingAnim.setRepeatMode(ValueAnimator.REVERSE);
                loadingAnim.setRepeatCount(ValueAnimator.INFINITE);
                loadingAnim.setInterpolator(new LinearInterpolator());
            }
            loadingAnim.start();
        } else {
            loadingBar.setVisibility(View.GONE);
            if (loadingAnim != null) {
                loadingAnim.cancel();
            }
        }
    }

    private void showState(String text) {
        stateText.setText(text);
        stateText.setVisibility(View.VISIBLE);
    }

    private void hideState() {
        stateText.setVisibility(View.GONE);
    }

    private static void collectById(android.view.ViewGroup group, int id, List<View> out) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.getId() == id) {
                out.add(child);
            }
            if (child instanceof android.view.ViewGroup) {
                collectById((android.view.ViewGroup) child, id, out);
            }
        }
    }
}