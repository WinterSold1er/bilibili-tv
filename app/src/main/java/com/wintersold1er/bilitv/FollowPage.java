package com.wintersold1er.bilitv;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;

/**
 * pgcstruct-p1：在追页（左竖 tab + 右侧内容）。
 *
 * <p>官方结构（FollowFragment，off_tab_zz 实测 bounds，页面内 y = 官方 y − 112）：</p>
 * <ul>
 *   <li>左竖 tab rv_left (0,320,128,532)：追更/追番/追剧/预约，item 109x43，pitch 53。</li>
 *   <li>右侧内容 rv_right (98,110,1151,720) 可滚动网格：
 *       入口卡 209x209 @(119,121)/(377,121)（我的常看/登录引导，未登录时）；
 *       分区标题 1017x29 @(123,368)「你可能想添加的更新提醒」；
 *       推荐卡 209x227 @(119,408)…，pitch 258（gap 49）。</li>
 * </ul>
 *
 * <p>焦点语义：tab 焦点即选中切内容（与 replica 顶 tab/PGC 入口行一致）。
 * 官方 tab 焦点态视觉无 dump 证据 → replica 统一白描边+白字约定。</p>
 *
 * <p>数据映射（官方更新提醒无公开拉取 API，任务允许「可用现有接口，不可用时按官方空态」）：
 * 我的常看 → HistoryActivity（现有历史）；登录卡 → LoginActivity（现有登录链路）；
 * 推荐卡 → 番剧索引接口（现有 {@code fetchPgcSeasonList}，等价「更新提醒」语义）；
 * 追番/追剧/预约 → 无 API → 官方空态（state_view「暂无…」）。</p>
 *
 * <p>画布差异：内容区官方 1053 宽 → replica 926（1184→1024 压缩），
 * 按官方 pitch 258 自适应列数：1024 画布 → 3 列（官方 4 列）；卡片尺寸 1:1。</p>
 */
public class FollowPage extends FrameLayout implements PageController {

    private static final int[] TAB_LABEL_RES = {
            R.string.follow_tab_update, R.string.follow_tab_anime,
            R.string.follow_tab_drama, R.string.follow_tab_reserve
    };
    private static final int[] EMPTY_TEXT_RES = {
            0, R.string.follow_empty_anime, R.string.follow_empty_drama, 0
    };

    private final Context context;
    private final FeedPage.ItemCallback<Season> recCallback;
    private final Runnable myWatchCallback;
    private final Runnable loginCallback;

    private LinearLayout tabCol;
    private RecyclerView grid;
    private GridLayoutManager layoutManager;
    private FollowAdapter adapter;

    private View stateView;
    private View stateProgress;
    private TextView stateText;
    private View retryButton;
    // G5-03 预约 tab 面板（官方 BookingActivity 文案）
    private View bookingRoot;
    private TextView bookingBody;
    private TextView bookingTabMy;
    private TextView bookingTabAll;

    private int selectedTab = 0;

    public FollowPage(Context context,
                      FeedPage.ItemCallback<Season> recCallback,
                      Runnable myWatchCallback,
                      Runnable loginCallback) {
        super(context);
        this.context = context;
        this.recCallback = recCallback;
        this.myWatchCallback = myWatchCallback;
        this.loginCallback = loginCallback;
        LayoutInflater.from(context).inflate(R.layout.view_follow_page, this, true);

        tabCol = findViewById(R.id.follow_tab_col);
        grid = findViewById(R.id.follow_grid);
        stateView = findViewById(R.id.state_view);
        stateProgress = findViewById(R.id.state_progress);
        stateText = findViewById(R.id.state_text);
        retryButton = findViewById(R.id.retry_button);
        bookingRoot = findViewById(R.id.follow_booking_root);
        bookingBody = findViewById(R.id.booking_body);
        bookingTabMy = findViewById(R.id.booking_tab_my);
        bookingTabAll = findViewById(R.id.booking_tab_all);
        selectBookingTab(true);
        bookingTabMy.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                selectBookingTab(true);
            }
        });
        bookingTabAll.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                selectBookingTab(false);
            }
        });

        buildTabs();
        setupGrid();
        retryButton.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                selectTab(selectedTab);
                loadRecs();
            }
        });
    }

    // ==================== 左竖 tab ====================

    private void buildTabs() {
        int gap = getResources().getDimensionPixelSize(R.dimen.follow_tab_gap);
        for (int i = 0; i < TAB_LABEL_RES.length; i++) {
            final int index = i;
            View tab = LayoutInflater.from(context)
                    .inflate(R.layout.item_follow_tab, tabCol, false);
            ((TextView) tab.findViewById(R.id.tv_tab_name))
                    .setText(context.getString(TAB_LABEL_RES[i]));
            LinearLayout.LayoutParams lp =
                    (LinearLayout.LayoutParams) tab.getLayoutParams();
            if (lp == null) {
                lp = new LinearLayout.LayoutParams(
                        getResources().getDimensionPixelSize(R.dimen.follow_tab_w),
                        getResources().getDimensionPixelSize(R.dimen.follow_tab_h));
            }
            if (i > 0) {
                lp.topMargin = gap;
            }
            tab.setLayoutParams(lp);
            // 焦点即选中切内容（官方 rv_left 为独立焦点组，replica 同语义）
            tab.setOnFocusChangeListener(new OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    if (hasFocus) {
                        selectTab(index);
                    }
                }
            });
            tab.setSelected(i == 0);
            tabCol.addView(tab);
        }
    }

    private void selectTab(int index) {
        selectedTab = index;
        for (int i = 0; i < tabCol.getChildCount(); i++) {
            tabCol.getChildAt(i).setSelected(i == index);
        }
        if (index == 0) {
            grid.setVisibility(View.VISIBLE);
            stateView.setVisibility(View.GONE);
            bookingRoot.setVisibility(View.GONE);
        } else if (index == 3) {
            // G5-03：预约 tab → 官方预约管理面板（预约管理 + 我的预约/全部预约
            // + 未登录「登录同步预约内容」）；预约无公开 API，登录态列表为空。
            grid.setVisibility(View.GONE);
            stateView.setVisibility(View.GONE);
            bookingRoot.setVisibility(View.VISIBLE);
            bookingBody.setText(AuthSession.isLogin()
                    ? "" : context.getString(R.string.booking_login_sync));
        } else {
            grid.setVisibility(View.GONE);
            bookingRoot.setVisibility(View.GONE);
            showState(context.getString(EMPTY_TEXT_RES[index]), false);
        }
    }

    /** G5-03：预约面板 chip 选中态（我的预约/全部预约）。 */
    private void selectBookingTab(boolean my) {
        if (bookingTabMy != null) {
            bookingTabMy.setSelected(my);
        }
        if (bookingTabAll != null) {
            bookingTabAll.setSelected(!my);
        }
    }

    // ==================== 右侧内容网格 ====================

    private void setupGrid() {
        // G5-04：推荐卡固定官方 4 列（off_tab_zz 4 列，卡 209x227
        // @119/377/635/892，pitch 258）。我方内容区 926 < 官方 1053，
        // 按 REMAINING-GAPS4 §6：内容区宽不足时缩卡而非减列。
        int cardPx = getResources().getDimensionPixelSize(R.dimen.follow_entry_card_wh); // 209 设计 px
        int gapPx = getResources().getDimensionPixelSize(R.dimen.follow_card_pitch_gap);  // 49 设计 px
        int cardHp = getResources().getDimensionPixelSize(R.dimen.follow_rec_card_h);     // 227 设计 px
        int coverHp = getResources().getDimensionPixelSize(R.dimen.follow_rec_cover_h);   // 122 设计 px
        int contentWidth = UiScale.DESIGN_W_PX - 98; // 官方内容区 x=98 起
        int padStart = getResources().getDimensionPixelSize(R.dimen.follow_grid_pad_start);
        int columns = 4;
        int pitchCap = (contentWidth - padStart) / columns; // pitch 上限
        int cardMax = pitchCap - gapPx;
        if (cardPx > cardMax) { // 缩卡（高度/封面同比缩放）
            float k = cardMax / (float) cardPx;
            cardPx = cardMax;
            cardHp = Math.round(cardHp * k);
            coverHp = Math.round(coverHp * k);
        }
        int pitch = cardPx + gapPx;
        layoutManager = new GridLayoutManager(context, columns);
        adapter = new FollowAdapter(new FollowAdapter.OnRecActivateListener() {
            @Override
            public void onRecActivate(Season season) {
                if (recCallback != null) {
                    recCallback.onActivate(season);
                }
            }
        }, myWatchCallback, loginCallback);
        layoutManager.setSpanSizeLookup(adapter.new FollowSpanSizeLookup(columns));
        grid.setLayoutManager(layoutManager);
        grid.setAdapter(adapter);
        // 网格宽 = 列数 × pitch + 内左偏（4 列固定，G5-04）；右侧留空与官方
        // dump 同构（官方 1101 右亦为空区）
        adapter.setRecCardSize(cardPx, cardHp, coverHp);
        ViewGroup.LayoutParams lp = grid.getLayoutParams();
        lp.width = columns * pitch + padStart;
        grid.setLayoutParams(lp);
        // 骨架立即可见（入口卡/标题不依赖网络）
        adapter.setRecs(null, !AuthSession.isLogin());
    }

    // ==================== 数据加载 ====================

    /** 与 {@link FeedPage#start()} 同契约：每次 tab 选中即重载第 1 页。 */
    @Override
    public void start() {
        selectTab(0);
        loadRecs();
    }

    private void loadRecs() {
        HomeFetchGate.run(new Runnable() {
            @Override
            public void run() {
                BiliClient.fetchPgcSeasonList(BiliClient.PGC_SEASON_ANIME,
                        BiliClient.PGC_SORT_RECOMMEND, 1,
                        new BiliClient.Callback<Models.PgcSeasonListData>() {
                            @Override
                            public void onSuccess(Models.PgcSeasonListData data) {
                                List<Season> list = data == null ? null : data.list;
                                adapter.setRecs(list, !AuthSession.isLogin());
                                if (list == null || list.isEmpty()) {
                                    // 推荐拉取失败/为空：保留骨架（入口卡+标题），不弹全局错误
                                    if (stateView.getVisibility() == View.VISIBLE
                                            && selectedTab == 0) {
                                        stateView.setVisibility(View.GONE);
                                    }
                                }
                            }

                            @Override
                            public void onError(String reason) {
                                // 无网络/风控失败：骨架保留；追更 tab 显示可重试错误态
                                if (selectedTab == 0) {
                                    showState(context.getString(R.string.load_failed, reason), true);
                                }
                            }
                        });
            }
        });
    }

    // ==================== 状态视图 ====================

    private void showState(String text, boolean withRetry) {
        stateView.setVisibility(View.VISIBLE);
        stateProgress.setVisibility(View.GONE);
        stateText.setText(text);
        retryButton.setVisibility(withRetry ? View.VISIBLE : View.GONE);
        if (withRetry) {
            retryButton.requestFocus();
        }
    }

    // ==================== PageController ====================

    @Override
    public boolean isAtTop() {
        if (grid.getVisibility() != View.VISIBLE) {
            return true; // 空态 tab 无滚动内容
        }
        return layoutManager.findFirstVisibleItemPosition() <= 0;
    }
}