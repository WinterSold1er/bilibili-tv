package com.wintersold1er.bilitv;

import android.content.Context;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;
import java.util.Set;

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
 * 追番/追剧 → 无 API → 官方空态（state_view「暂无…」）。</p>
 *
 * <p>B-1（fix-live-follow-hist）：预约 tab 由静态文案面板升级为官方 BookingActivity
 * 卡片列表——「全部预约」拉取 B 站公开更新时间表（{@link BookingClient}
 * /pgc/web/timeline?types=1,4，番剧+国创即将更新/待播条目），「我的预约」展示
 * 本地持久化已约项（{@link BookingStore}，登录时 anon→user 合并同步）；每卡
 * 「预约/已预约」按钮 + 徽章，遥控器聚焦与触摸点击均可切换预约态。</p>
 *
 * <p>B-2/X-1：左竖 tab 同时挂 OnFocusChangeListener（D-pad 焦点即选中）与
 * OnClickListener（触摸模式点击 requestFocus + 切换），修复 tap 不切换。</p>
 *
 * <p>缺陷 #4（audit7 FAIL-4）：预约 tab 默认 chip 改为「全部预约」——打开即
 * 请求 /pgc/web/timeline?types=1,4 展示真实卡片；「登录同步预约内容」降级为
 * 空态文案，仅当「我的预约」列表真正为空且未登录时显示；有卡片时提示行隐藏。</p>
 *
 * <p>画布映射（设计画布 1024x576@240，官方 1184x720 dump 左/上锚定 1:1、右缘裁到 1024）：
 * 官方内容区 rv_right 宽 1053（x 98..1151）→ replica 可用宽 926（x 98..1024）。
 * 固定官方 4 列，按 {@code s = 926 / 1053} 等比缩放官方网格几何：
 * pitch 258→227、卡宽 209→184、gap 49→43、入口卡 209→184（方形）、
 * 推荐卡高 227→200、封面 122→107（卡片内缩 5→4）。所有度量由
 * {@link GridMetrics#compute(int)} 统一计算，列宽×4 + 左内偏 = 926 恰好齐画布右缘，
 * 无溢出/裁剪；ScaledLayout 再按屏幕等比整体缩放，分辨率间比例一致。</p>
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
    // G5-03 预约 tab 面板（官方 BookingActivity 文案）+ B-1 预约卡片列表
    private View bookingRoot;
    /** P2-5(c)：官方 0x7f0c02b6 tv_right_action 登录钮（可聚焦；fix-booking-action-final
     *  裁决2：已登录隐藏——官方登录态文案由远端筛选配置决定、为空即隐藏）。 */
    private TextView bookingRightAction;
    private TextView bookingBody;
    private TextView bookingTabMy;
    private TextView bookingTabAll;
    private RecyclerView bookingRv;
    private BookingAdapter bookingAdapter;
    // 缺陷 #4 修复：默认「全部预约」chip——打开预约 tab 即拉公开时间表展示真实
    // 卡片；「我的预约」仅本地列表，空态提示只在列表真正为空时显示。
    private boolean bookingMyTab = false;
    private boolean bookingLoading;

    private int selectedTab = 0;

    /**
     * 在追页右侧网格几何（设计画布 px）。
     *
     * <p>官方 FollowFragment（off_tab_zz 1184x720 dump）取证常量：内容区 rv_right
     * x=98..1151（宽 1053）；4 列、首卡 x=119（内容区内左偏 21）、pitch 258
     * （卡片 209 + gap 49）；入口卡 209x209 @(119,121)/(377,121)；推荐卡 209x227
     * @(119,408)（cover 209x122）；分区标题 1017x29 @(123,368)（相对网格起始 +4）。</p>
     *
     * <p>replica 画布 1024 宽，内容区左锚 x=98 不变 → 可用宽 926（右缘齐 1024）。
     * 以 {@code s = availableWidth / 1053} 等比缩放全部网格几何（保持 4 列与官方比例），
     * 逐项四舍五入并把舍入余量并入左内偏（padStart），使
     * {@code padStart + columns * pitch == availableWidth} 恒成立、不产生右溢出；
     * 官方宽 1053 时所有字段精确还原官方取证值（单测锁定）。</p>
     */
    static final class GridMetrics {
        // ---- 官方取证基线（1184x720 dump，FollowFragment/off_tab_zz）----
        static final int OFFICIAL_CONTENT_W = 1053;   // rv_right x 98..1151
        static final int OFFICIAL_COLUMNS = 4;
        static final int OFFICIAL_PAD_START = 21;     // 首卡 x119 − 内容区 x98
        static final int OFFICIAL_PITCH = 258;        // 21 + 4×258 = 1053 恰好满铺
        static final int OFFICIAL_CARD_W = 209;
        static final int OFFICIAL_CARD_H = 227;
        static final int OFFICIAL_COVER_H = 122;
        static final int OFFICIAL_INSET = 5;          // card_bg / view_bg 内缩
        static final int OFFICIAL_GRID_PAD_TOP = 9;   // 首卡页内 y9（官方 121 − 顶栏 112）
        static final int OFFICIAL_SECTION_GAP = 38;   // 入口行底 330 → 标题 368
        static final int OFFICIAL_REC_ROW_GAP = 11;   // 标题底 397 → 推荐行 408
        static final int OFFICIAL_SECTION_INSET = 4;  // 标题 x123 − 首卡 x119
        static final int OFFICIAL_SECTION_W = 1017;

        final int columns;
        final int pitch;
        final int padStart;
        final int cardW;
        final int cardH;
        final int coverH;
        final int bgH;
        final int gap;
        final int entrySize;
        final int inset;
        final int gridPadTop;
        final int sectionGap;
        final int recRowGap;
        final int sectionInsetStart;
        final int sectionMarginEnd;
        final int gridWidth;

        private GridMetrics(int columns, int pitch, int padStart, int cardW, int cardH,
                            int coverH, int bgH, int gap, int entrySize, int inset,
                            int gridPadTop, int sectionGap, int recRowGap,
                            int sectionInsetStart, int sectionMarginEnd, int gridWidth) {
            this.columns = columns;
            this.pitch = pitch;
            this.padStart = padStart;
            this.cardW = cardW;
            this.cardH = cardH;
            this.coverH = coverH;
            this.bgH = bgH;
            this.gap = gap;
            this.entrySize = entrySize;
            this.inset = inset;
            this.gridPadTop = gridPadTop;
            this.sectionGap = sectionGap;
            this.recRowGap = recRowGap;
            this.sectionInsetStart = sectionInsetStart;
            this.sectionMarginEnd = sectionMarginEnd;
            this.gridWidth = gridWidth;
        }

        /**
         * 按可用内容区宽度计算 4 列网格几何。
         *
         * @param contentWidthPx 内容区像素宽（设计画布 px，官方 1053 / replica 926）
         */
        static GridMetrics compute(int contentWidthPx) {
            // 极端窄域防御：至少保留 4px（每列 1px），避免负宽/零宽布局参数。
            int width = Math.max(contentWidthPx, OFFICIAL_COLUMNS);
            float scale = width / (float) OFFICIAL_CONTENT_W;

            int pitch = Math.round(OFFICIAL_PITCH * scale);
            // 四舍五入可能使 4×pitch 超出内容区 1px：逐列回收保证零溢出。
            while (pitch > 1 && pitch * OFFICIAL_COLUMNS > width) {
                pitch--;
            }
            pitch = Math.max(1, pitch);
            // 左内偏吸收全部舍入余量（官方 21 的等比缩放 + 取整差），列总宽恒等于内容宽。
            int padStart = Math.max(0, width - pitch * OFFICIAL_COLUMNS);

            int cardW = Math.max(1, Math.min(pitch, Math.round(OFFICIAL_CARD_W * scale)));
            // 官方 pitch = card 209 + gap 49；gap 由缩放后 pitch 与 card 差值给出，保持恒等。
            int gap = pitch - cardW;
            int entrySize = cardW; // 官方入口卡/推荐卡同宽 209（入口为正方形）
            int cardH = Math.max(1, Math.round(OFFICIAL_CARD_H * scale));
            int coverH = Math.max(1, Math.min(cardH, Math.round(OFFICIAL_COVER_H * scale)));
            // 官方 card_bg 高 105 = 227 − 122（紧贴封面底）；取差值避免舍入后与封面重叠/露缝。
            int bgH = cardH - coverH;
            int inset = Math.max(1, Math.round(OFFICIAL_INSET * scale));
            int gridPadTop = Math.round(OFFICIAL_GRID_PAD_TOP * scale);
            int sectionGap = Math.round(OFFICIAL_SECTION_GAP * scale);
            int recRowGap = Math.round(OFFICIAL_REC_ROW_GAP * scale);
            int sectionInsetStart = Math.round(OFFICIAL_SECTION_INSET * scale);
            int gridContentW = pitch * OFFICIAL_COLUMNS;
            int sectionW = Math.round(OFFICIAL_SECTION_W * scale);
            int sectionMarginEnd = Math.max(0, gridContentW - sectionInsetStart - sectionW);
            int gridWidth = padStart + gridContentW;

            return new GridMetrics(OFFICIAL_COLUMNS, pitch, padStart, cardW, cardH,
                    coverH, bgH, gap, entrySize, inset, gridPadTop, sectionGap,
                    recRowGap, sectionInsetStart, sectionMarginEnd, gridWidth);
        }
    }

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
        // X-1：view_page_state 重试按钮补 focusableInTouchMode（触摸模式落焦）。
        retryButton.setFocusableInTouchMode(true);
        bookingRoot = findViewById(R.id.follow_booking_root);
        bookingBody = findViewById(R.id.booking_body);
        bookingTabMy = findViewById(R.id.booking_tab_my);
        bookingTabAll = findViewById(R.id.booking_tab_all);
        bookingRv = findViewById(R.id.booking_rv);
        bookingRightAction = findViewById(R.id.booking_login_sync);
        // P2-5(c)：官方右 action 为可聚焦按钮，两态文案/点击按 isLogin 绑定。
        updateBookingRightAction();
        // B-1：预约卡片横滑列表（官方 0x7f0c0150 横卡；卡片/按钮可聚焦可点击）。
        bookingRv.setLayoutManager(new LinearLayoutManager(
                context, LinearLayoutManager.HORIZONTAL, false));
        bookingAdapter = new BookingAdapter(new BookingAdapter.OnBookingToggle() {
            @Override
            public void onToggle(BookingClient.BookingItem item, int position) {
                handleBookingToggle(item, position);
            }
        });
        bookingRv.setAdapter(bookingAdapter);
        selectBookingTab(false); // 默认 chip = 全部预约（打开预约 tab 即拉时间表）
        bookingTabMy.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                // B-3/X-1：触摸模式点击显式落焦（原实现 tap 后焦点变 NONE）+ 切换列表。
                v.requestFocus();
                selectBookingTab(true);
                bookingMyTab = true;
                loadBookings();
            }
        });
        bookingTabAll.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                v.requestFocus();
                selectBookingTab(false);
                bookingMyTab = false;
                loadBookings();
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
            // B-2/X-1：触摸模式窗口点击不获焦 → 显式 requestFocus + 切换内容。
            // 与焦点路径同收敛到 selectTab，D-pad 语义不变。
            tab.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (!v.hasFocus()) {
                        v.requestFocus();
                    }
                    selectTab(index);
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
            // B-1：预约 tab → 官方预约管理面板（预约管理 + 我的预约/全部预约 chip
            // + 状态行 + 预约卡片列表）。全部预约 = 公开时间表 API；我的预约 =
            // 本地 BookingStore（登录时 anon→user 合并同步）。
            grid.setVisibility(View.GONE);
            stateView.setVisibility(View.GONE);
            bookingRoot.setVisibility(View.VISIBLE);
            // 缺陷 #4 修复：不在这里预置「登录同步预约内容」——该文案降级为
            // 空态提示，由 loadBookings/renderMyTab 按列表真实状态决定显隐。
            // P2-5(c)：进预约 tab 时刷新右 action 显隐（登录态可能已变；
            // fix-booking-action-final 裁决2：已登录隐藏）。
            updateBookingRightAction();
            loadBookings();
        } else {
            grid.setVisibility(View.GONE);
            bookingRoot.setVisibility(View.GONE);
            showState(context.getString(EMPTY_TEXT_RES[index]), false);
        }
    }

    /**
     * fix-booking-action-final 裁决2：官方 tv_right_action 登录态行为复刻。
     *
     * <p>官方已登录态按钮文案由远端筛选配置
     * （{@code ContentFilterSwitch.getFilterButtonText()}）决定，配置为空时
     * <b>隐藏</b>该钮（BookingListFragment i3() 的
     * updateTopView_branch_login_old_filter_hide 分支）。我方无该远端配置 →
     * 已登录直接 GONE，不留自造假 UI（原「同步预约内容」booking_sync 官方无
     * 此 string，已连同使用点一并删除）。</p>
     *
     * <p>未登录 = 「登录同步预约内容」（booking_login_sync，官方 strings
     * 同文案）→ 点击走 loginCallback（MainActivity doLogin，复用现有登录
     * 入口，官方语义 = 进登录墙）。</p>
     *
     * <p>焦点守护：本钮是登录入口，用户点击进登录时持有焦点；登录返回后
     * 翻 GONE——GONE 视图虽不在焦点搜索范围，但 FOCUSED 标志残留会使焦点
     * 停在不可见视图上。故隐藏前 clearFocus，再重锚到面板内可见焦点站
     * （chip 行，位于筛选说明行与列表卡之间），与 MainActivity.doLogout
     * 登录钮可见性翻转后的显式锚定同口径。</p>
     */
    private void updateBookingRightAction() {
        if (bookingRightAction == null) {
            return;
        }
        if (AuthSession.isLogin()) {
            boolean wasFocused = bookingRightAction.isFocused();
            bookingRightAction.setVisibility(View.GONE);
            bookingRightAction.setOnClickListener(null);
            if (wasFocused) {
                bookingRightAction.clearFocus();
                // 重锚延后一个消息循环执行：届时 activity resume 完成，
                // requestFocusForPlace（触摸模式感知）可靠落焦 chip。
                bookingRoot.post(new Runnable() {
                    @Override
                    public void run() {
                        requestFocusForPlace(
                                bookingTabAll != null ? bookingTabAll : bookingTabMy);
                    }
                });
            }
        } else {
            bookingRightAction.setVisibility(View.VISIBLE);
            bookingRightAction.setText(R.string.booking_login_sync);
            bookingRightAction.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (!AuthSession.isLogin() && loginCallback != null) {
                        loginCallback.run(); // 复用现有登录入口（MainActivity doLogin）
                    }
                }
            });
        }
    }

    /**
     * fix-booking-action-final 必改3：登录结果返回后刷新预约页。
     *
     * <p>调用点：MainActivity.onActivityResult 的 REQ_LOGIN 成功分支（唯一
     * 侵入点）。选该方式而非 onResume/visible 重算的理由：登录只能由本页
     * 经 doLogin→startActivityForResult 发起，登录返回的唯一反向路径就是
     * onActivityResult，回调内刷新时序精确（登录态已落库）；onResume/
     * visible 钩子会引入「每次回前台重拉」的副作用，且 PageController
     * 无生命周期回调，需新增接口方法，侵入面更大。</p>
     *
     * <p>刷新内容 = 右 action 钮显隐/文案/点击（updateBookingRightAction，
     * 登录态 → GONE）+ 预约面板按新登录态重渲染（loadBookings：我的预约切
     * user 作用域并合并 anon、空态文案按登录态判定）。</p>
     */
    public void onLoginStateChanged() {
        updateBookingRightAction();
        loadBookings();
    }

    /** 触摸模式感知 requestFocus（5557 redroid 触摸模式窗口：仅 focusable 拿不到焦；
     *  MainActivity.requestFocusForPlace / JxPage 同口径）。 */
    private static void requestFocusForPlace(View target) {
        if (target == null) {
            return;
        }
        if (target.isInTouchMode() && !target.isFocusableInTouchMode()) {
            target.setFocusableInTouchMode(true);
        }
        if (!target.requestFocus()) {
            target.requestFocusFromTouch();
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

    // ==================== B-1 预约卡片列表 ====================

    /**
     * 按当前 chip 加载预约列表。
     * 我的预约 = {@link BookingStore#list}（本地持久化；登录时 anon→user 同步）；
     * 全部预约 = {@link BookingClient#fetchUpcoming}（公开时间表，匿名可用），
     * 拉回后按本地已约集合标记 booked。请求期间 chip 被切走则改渲染我的预约，
     * 不回灌过期列表。
     *
     * <p>缺陷 #4 修复：默认 chip 为「全部预约」——打开预约 tab 立即请求真实
     * /pgc/web/timeline 并展示卡片；「登录同步预约内容」不再是常驻提示，仅作
     * 空态文案，仅当列表真正为空且处于「我的预约」且未登录时显示。</p>
     */
    private void loadBookings() {
        if (bookingMyTab) {
            renderMyTab();
            return;
        }
        if (bookingLoading) {
            return; // 全部预约请求在途：避免重复拉取
        }
        // 拉取期间不预置任何提示行（含「登录同步预约内容」），卡片到位后统一判定。
        setBookingBody("");
        bookingRv.setVisibility(View.GONE);
        bookingLoading = true;
        BookingClient.fetchUpcoming(new BiliClient.Callback<List<BookingClient.BookingItem>>() {
            @Override
            public void onSuccess(List<BookingClient.BookingItem> list) {
                bookingLoading = false;
                if (bookingMyTab) {
                    renderMyTab(); // chip 已切换：改渲染我的预约，丢弃过期回灌
                    return;
                }
                List<BookingClient.BookingItem> items =
                        list == null ? new java.util.ArrayList<BookingClient.BookingItem>() : list;
                Set<Long> booked = BookingStore.bookedIds(context);
                for (BookingClient.BookingItem it : items) {
                    it.booked = booked.contains(it.epId);
                }
                bookingAdapter.setItems(items);
                bookingRv.setVisibility(items.isEmpty() ? View.GONE : View.VISIBLE);
                // 有卡片时隐藏全部提示（含「登录同步预约内容」）；仅真正为空时显示空态。
                setBookingBody(items.isEmpty()
                        ? context.getString(R.string.booking_empty_all) : "");
            }

            @Override
            public void onError(String reason) {
                bookingLoading = false;
                if (bookingMyTab) {
                    renderMyTab(); // chip 已切换：同样改渲染我的预约
                    return;
                }
                setBookingBody(context.getString(R.string.load_failed, reason));
            }
        });
    }

    /**
     * 我的预约渲染：本地 {@link BookingStore#list}（不发网络请求）。
     * 空态提示仅在列表真正为空时显示：未登录 = 「登录同步预约内容」，
     * 已登录 = 「暂无预约内容」；有卡片时提示行隐藏。
     */
    private void renderMyTab() {
        List<BookingClient.BookingItem> mine = BookingStore.list(context);
        bookingAdapter.setItems(mine);
        bookingRv.setVisibility(mine.isEmpty() ? View.GONE : View.VISIBLE);
        if (mine.isEmpty()) {
            setBookingBody(context.getString(AuthSession.isLogin()
                    ? R.string.booking_empty_my : R.string.booking_login_sync));
        } else {
            setBookingBody("");
        }
    }

    /** 卡片/按钮激活 → BookingStore 切换预约态；我的预约 tab 重拉保持列表一致。 */
    private void handleBookingToggle(BookingClient.BookingItem item, int position) {
        if (item == null || item.epId <= 0) {
            return;
        }
        boolean nowBooked = !item.booked;
        if (nowBooked) {
            BookingStore.add(context, item);
        } else {
            BookingStore.remove(context, item.epId);
        }
        item.booked = nowBooked;
        if (bookingMyTab) {
            loadBookings();
        } else {
            bookingAdapter.notifyItemChanged(position);
        }
    }

    /** 状态行显隐控制（空文案 = GONE，避免占位空行）。 */
    private void setBookingBody(String text) {
        if (bookingBody == null) {
            return;
        }
        bookingBody.setText(text == null ? "" : text);
        bookingBody.setVisibility(TextUtils.isEmpty(text) ? View.GONE : View.VISIBLE);
    }

    // ==================== 右侧内容网格 ====================

    private void setupGrid() {
        // 官方 FollowFragment（off_tab_zz）网格：内容区 rv_right x=98..1151（宽 1053），
        // 4 列、pitch 258（卡 209 + gap 49），入口卡 209x209、推荐卡 209x227（cover 122）。
        // replica 画布 1024：内容区左锚 x=98 → 可用宽 926（右缘齐画布 1024）；
        // 保持官方 4 列，按 s=926/1053 等比缩放全部网格几何（见 GridMetrics），
        // 列宽×4 + 左内偏 = 926 恒等式保证零溢出/零裁剪；ScaledLayout 再按屏宽整体等比缩放。
        int contentStartPx = getResources()
                .getDimensionPixelSize(R.dimen.follow_content_margin_start);
        int contentWidthPx = UiScale.DESIGN_W_PX - contentStartPx;
        final GridMetrics metrics = GridMetrics.compute(contentWidthPx);
        layoutManager = new GridLayoutManager(context, metrics.columns);
        adapter = new FollowAdapter(new FollowAdapter.OnRecActivateListener() {
            @Override
            public void onRecActivate(Season season) {
                if (recCallback != null) {
                    recCallback.onActivate(season);
                }
            }
        }, myWatchCallback, loginCallback);
        layoutManager.setSpanSizeLookup(adapter.new FollowSpanSizeLookup(metrics.columns));
        grid.setLayoutManager(layoutManager);
        grid.setAdapter(adapter);
        // 尺寸/内边距/间距统一由 adapter 落到各 view type（入口卡、分区标题、推荐卡及其内部）。
        adapter.setGridMetrics(metrics);
        // grid 内左偏 + 上下内边距：官方首卡页内 y=9；网格宽 = 左内偏 + 4×pitch。
        grid.setPaddingRelative(metrics.padStart, metrics.gridPadTop, 0, 0);
        ViewGroup.LayoutParams lp = grid.getLayoutParams();
        lp.width = metrics.gridWidth;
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
            // X-1：触摸模式窗口 requestFocus 静默失败 → requestFocusFromTouch 兜底。
            if (!retryButton.requestFocus()) {
                retryButton.requestFocusFromTouch();
            }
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

    /** 官方 BACK → go2Top：追更 tab 滚回网格顶部；预约面板滚回横滑列表起点。 */
    @Override
    public void scrollToTop() {
        if (grid.getVisibility() == View.VISIBLE) {
            layoutManager.scrollToPosition(0);
        } else if (bookingRoot != null && bookingRoot.getVisibility() == View.VISIBLE
                && bookingRv != null) {
            bookingRv.scrollToPosition(0);
        }
    }

    /** focus-nav-fix：卡内容容器——追更 tab = 4 列网格；预约 tab = 预约面板
     *  （bookingRv 横滑单行卡列表）。左竖 tab 列在容器外，不计入「上方卡」判定。 */
    @Override
    public View getFeedContainer() {
        return grid.getVisibility() == View.VISIBLE ? grid : bookingRoot;
    }

    /** focus-nav-fix：在追页为 4 列网格（入口卡/推荐卡 span=1，分区标题全宽），
     *  预约面板为横滑单行卡列表——两者 LEFT/RIGHT 均由几何搜索在网格/面板内
     *  完成横移，不做单列消费（消费反而阻断网格内横移）。 */
    @Override
    public boolean isSingleColumnCardFocus(View focused) {
        return false;
    }
}
