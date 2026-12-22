package com.wintersold1er.bilitv;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 通知中心（个人中心 Mine grid code 14，官方 {@code NotificationCenterActivity}
 * → {@code /notification}，Secondary.smali 注册）。
 *
 * <p>结构：左侧/顶部两 Tab「系统通知」(type=1) / 「预约提醒」(type=2) +
 * 右侧列表容器（官方 {@code rvNotificationTab} + {@code pageNoticeContainer}
 * ViewPager2 + 两 Fragment）。本实现用单一 RecyclerView + 每 Tab 独立
 * {@link NotificationCenterLogic.TabState}（列表 / 游标 / 加载 / has_read_all），
 * 切换 Tab 不互相污染；DPAD 左右切 Tab、上下滚动列表、ENTER/OK 点击条目。</p>
 *
 * <p>数据源：{@code GET /x/tv/message/list}（{@link BiliClient#fetchNotifications}，
 * access_key / cursor_id(int) / type(int)；无 access_key 仍以 "" 调用）。
 * 首屏 cursor_id=0，下一页取 {@code cursor.cursor_id}；首屏空 → 空态，
 * 后续页空 → 无更多（官方 G1 语义）。「全部已读」仅 {@code has_read_all==1}
 * 时显示（官方 G1/N1 门控），点击调 {@link BiliClient#submitReadAll}。</p>
 *
 * <p>点击条目（官方 Fragment$b$a）：{@code jump_url} 空/空白 → return（不调
 * submitReadIt 也不跳转）；非空先 {@link BiliClient#submitReadIt}（本地
 * has_read 立即置 1）再跳转：https 合法 → {@link WebViewActivity}（from=
 * "notification"）；非 https / 无宿主 scheme → 安全 no-op + 日志，不伪造
 * 深链路由。官方无删除/清空接口，本页不提供。</p>
 *
 * <p>异步守卫：每 Tab 独立代次（tabGenerations），回调比对 + isFinishing /
 * isDestroyed 丢弃过期响应；异常不吞，记日志后走错误态 + 重试。日志不打印
 * access_key / token。</p>
 */
public class NotificationCenterActivity extends ScaledActivityBase {

    private static final String TAG = "NotificationCenterActivity";
    /** WebViewActivity 启动来源标识（仅记录，不拼入 URL）。 */
    private static final String WEBVIEW_FROM = "notification";
    /** 滚动至尾部前多少项触发加载下一页。 */
    private static final int PREFETCH_THRESHOLD = 3;

    private final Handler focusHandler = new Handler(Looper.getMainLooper());

    private LinearLayout tabsContainer;
    private RecyclerView listView;
    private ProgressBar loadingBar;
    private TextView statusText;
    private TextView retryButton;
    private TextView readAllButton;

    private final NotificationCenterLogic.TabState[] tabStates =
            new NotificationCenterLogic.TabState[NotificationCenterLogic.TAB_COUNT];
    private final int[] tabGenerations = new int[NotificationCenterLogic.TAB_COUNT];
    /** 每 Tab 的「全部已读」在途标志：防连点重复提交；回调（成功/失败）后复位。 */
    private final boolean[] readAllInFlight = new boolean[NotificationCenterLogic.TAB_COUNT];
    private NotificationAdapter adapter;
    private int selectedTab = -1;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentViewScaled(R.layout.page_notification_center);
        for (int i = 0; i < tabStates.length; i++) {
            tabStates[i] = new NotificationCenterLogic.TabState(
                    NotificationCenterLogic.tabTypeForIndex(i));
        }
        tabsContainer = findViewById(R.id.notification_tabs);
        listView = findViewById(R.id.notification_list);
        loadingBar = findViewById(R.id.notification_loading);
        statusText = findViewById(R.id.notification_status);
        retryButton = findViewById(R.id.notification_retry);
        readAllButton = findViewById(R.id.notification_read_all);
        if (retryButton != null) {
            retryButton.setOnClickListener(v -> loadCurrentTab(true));
        }
        if (readAllButton != null) {
            readAllButton.setOnClickListener(v -> onReadAllClicked());
        }
        adapter = new NotificationAdapter();
        if (listView != null) {
            listView.setLayoutManager(new LinearLayoutManager(this));
            listView.setAdapter(adapter);
            listView.addOnScrollListener(new RecyclerView.OnScrollListener() {
                @Override
                public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                    if (dy <= 0) {
                        return;
                    }
                    LinearLayoutManager lm =
                            (LinearLayoutManager) recyclerView.getLayoutManager();
                    if (lm == null || selectedTab < 0) {
                        return;
                    }
                    NotificationCenterLogic.TabState state = tabStates[selectedTab];
                    if (state.loading || !state.hasMore || state.items.isEmpty()) {
                        return;
                    }
                    int lastVisible = lm.findLastVisibleItemPosition();
                    if (lastVisible >= state.items.size() - PREFETCH_THRESHOLD) {
                        loadCurrentTab(false);
                    }
                }
            });
        }
        renderTabs();
        selectTab(0);
    }

    @Override
    protected void onDestroy() {
        focusHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ---------------------------------------------------------------- Tab

    private void renderTabs() {
        if (tabsContainer == null) {
            return;
        }
        tabsContainer.removeAllViews();
        final int[] titles = {
                R.string.notification_tab_system,
                R.string.notification_tab_appointment};
        for (int i = 0; i < titles.length; i++) {
            final int index = i;
            View item = LayoutInflater.from(this)
                    .inflate(R.layout.item_notification_tab, tabsContainer, false);
            TextView title = item.findViewById(R.id.notification_tab_title);
            if (title != null) {
                title.setText(titles[i]);
            }
            item.setOnClickListener(v -> selectTab(index));
            tabsContainer.addView(item);
        }
    }

    private void selectTab(int index) {
        if (index < 0 || index >= tabStates.length) {
            return;
        }
        selectedTab = index;
        updateTabVisuals();
        updateReadAllVisibility();
        NotificationCenterLogic.TabState state = tabStates[index];
        if (state.loading) {
            showLoading();
        } else if (state.loaded) {
            refreshCurrentList();
        } else {
            loadCurrentTab(true);
        }
    }

    private void updateTabVisuals() {
        if (tabsContainer == null) {
            return;
        }
        for (int i = 0; i < tabsContainer.getChildCount(); i++) {
            View item = tabsContainer.getChildAt(i);
            TextView title = item.findViewById(R.id.notification_tab_title);
            View underline = item.findViewById(R.id.notification_tab_underline);
            boolean selected = i == selectedTab;
            if (title != null) {
                title.setTextColor(getResources().getColor(
                        selected ? R.color.white : R.color.white_70, getTheme()));
            }
            if (underline != null) {
                underline.setVisibility(selected ? View.VISIBLE : View.GONE);
            }
        }
    }

    private void updateReadAllVisibility() {
        if (readAllButton == null || selectedTab < 0) {
            return;
        }
        // 官方 G1/N1：仅 has_read_all==1 时启用「全部已读」入口。
        boolean show = tabStates[selectedTab].hasReadAll == 1;
        readAllButton.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    // ---------------------------------------------------------------- 加载

    private String accessKey() {
        return NotificationCenterLogic.accessKeyOrEmpty(TvAuthStore.accessKey());
    }

    private boolean isCurrent(int tabIndex, int generation) {
        return !isFinishing() && !isDestroyed()
                && tabIndex >= 0 && tabIndex < tabGenerations.length
                && generation == tabGenerations[tabIndex];
    }

    /**
     * 加载当前 Tab。{@code refresh=true} 时以首屏游标 0 重新拉取（重试 /
     * 首次）；false 时以 TabState.cursorId 追加下一页。
     */
    private void loadCurrentTab(boolean refresh) {
        if (selectedTab < 0) {
            return;
        }
        final int tabIndex = selectedTab;
        final NotificationCenterLogic.TabState state = tabStates[tabIndex];
        if (state.loading) {
            return;
        }
        final int generation = ++tabGenerations[tabIndex];
        final int requestedCursorId = refresh
                ? NotificationCenterLogic.INITIAL_CURSOR_ID : state.cursorId;
        state.loading = true;
        if (refresh) {
            showLoading();
        }
        BiliClient.fetchNotifications(accessKey(), requestedCursorId, state.type,
                new BiliClient.Callback<Models.NotificationsResponse>() {
                    @Override
                    public void onSuccess(Models.NotificationsResponse data) {
                        if (!isCurrent(tabIndex, generation)) {
                            return;
                        }
                        state.loading = false;
                        try {
                            if (data == null) {
                                // 与 onError 对齐：追加页 data 为空保留已有列表
                                // （仅隐藏 loading，不 showError 隐藏列表）；首屏
                                // 或列表为空才走错误态。
                                if (tabIndex == selectedTab) {
                                    if (!NotificationCenterLogic.isFirstPage(requestedCursorId)
                                            && !state.items.isEmpty()) {
                                        refreshCurrentList(false);
                                    } else {
                                        showError(getString(R.string.notification_load_failed));
                                    }
                                }
                                return;
                            }
                            state.applyPage(data, requestedCursorId);
                            if (tabIndex == selectedTab) {
                                // 仅首屏 / 刷新抢焦点；追加页只更新列表，
                                // 不把焦点与滚动拉回首项（滚动到底触发的翻页）。
                                refreshCurrentList(NotificationCenterLogic.isFirstPage(requestedCursorId));
                            }
                        } catch (RuntimeException e) {
                            Log.e(TAG, "render notifications crashed", e);
                            if (tabIndex == selectedTab) {
                                showError(getString(R.string.notification_load_failed));
                            }
                        }
                    }

                    @Override
                    public void onError(String reason) {
                        if (!isCurrent(tabIndex, generation)) {
                            return;
                        }
                        state.loading = false;
                        Log.w(TAG, "fetchNotifications type=" + state.type
                                + " failed: " + reason);
                        if (tabIndex == selectedTab) {
                            // 追加页失败保留已有列表，只记日志；首屏失败走错误态。
                            if (NotificationCenterLogic.isFirstPage(requestedCursorId)
                                    || state.items.isEmpty()) {
                                showError(reason == null || reason.isEmpty()
                                        ? getString(R.string.notification_load_failed)
                                        : reason);
                            }
                        }
                    }
                });
    }

    private void showLoading() {
        if (loadingBar != null) {
            loadingBar.setVisibility(View.VISIBLE);
        }
        if (statusText != null) {
            statusText.setVisibility(View.GONE);
        }
        if (retryButton != null) {
            retryButton.setVisibility(View.GONE);
        }
        if (listView != null) {
            listView.setVisibility(View.GONE);
        }
    }

    private void showError(String message) {
        if (loadingBar != null) {
            loadingBar.setVisibility(View.GONE);
        }
        if (listView != null) {
            listView.setVisibility(View.GONE);
        }
        if (statusText != null) {
            statusText.setText(message);
            statusText.setVisibility(View.VISIBLE);
        }
        if (retryButton != null) {
            retryButton.setVisibility(View.VISIBLE);
            retryButton.requestFocus();
        }
    }

    /** 按当前 TabState 刷新列表 / 空态 / 加载态（首屏 / 切 Tab：聚焦首项）。 */
    private void refreshCurrentList() {
        refreshCurrentList(true);
    }

    /**
     * 按当前 TabState 刷新列表 / 空态 / 加载态。
     *
     * @param focusFirst 是否聚焦首项：仅首屏 / 刷新 / 切 Tab 为 true；追加页
     *                   为 false，避免滚动到底加载下一页时焦点被拉回首项。
     */
    private void refreshCurrentList(boolean focusFirst) {
        if (selectedTab < 0) {
            return;
        }
        NotificationCenterLogic.TabState state = tabStates[selectedTab];
        updateReadAllVisibility();
        if (loadingBar != null) {
            loadingBar.setVisibility(View.GONE);
        }
        if (retryButton != null) {
            retryButton.setVisibility(View.GONE);
        }
        if (statusText != null) {
            statusText.setVisibility(View.GONE);
        }
        // 已加载状态下列表为空只能来自首屏空（追加页不清空已有项），
        // 故以首屏口径判定空态（shouldShowEmpty 的生产接线点）。
        if (NotificationCenterLogic.shouldShowEmpty(true, state.items.size())) {
            if (listView != null) {
                listView.setVisibility(View.GONE);
            }
            if (statusText != null) {
                statusText.setText(getString(R.string.notification_empty));
                statusText.setVisibility(View.VISIBLE);
            }
            return;
        }
        if (listView != null) {
            listView.setVisibility(View.VISIBLE);
        }
        adapter.setItems(state.items);
        if (focusFirst) {
            focusFirstItem();
        }
    }

    private void focusFirstItem() {
        if (listView == null || adapter.getItemCount() == 0) {
            return;
        }
        View first = listView.getChildAt(0);
        if (first != null) {
            first.requestFocus();
            first.post(first::requestFocus);
        }
    }

    // ---------------------------------------------------------------- 交互

    private void onReadAllClicked() {
        if (selectedTab < 0) {
            return;
        }
        final int tabIndex = selectedTab;
        final NotificationCenterLogic.TabState state = tabStates[tabIndex];
        if (state.hasReadAll != 1 || readAllInFlight[tabIndex]) {
            return;
        }
        readAllInFlight[tabIndex] = true;
        BiliClient.submitReadAll(accessKey(), state.type,
                new BiliClient.Callback<com.google.gson.JsonElement>() {
                    @Override
                    public void onSuccess(com.google.gson.JsonElement data) {
                        readAllInFlight[tabIndex] = false;
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        // 捕获的 TabState 恒属于 tabIndex，本地已读标记安全；
                        // 但 UI（adapter / 可见性）只刷新当前仍停留的 Tab，
                        // 避免切 Tab 后把另一 Tab 的列表写进当前界面。
                        NotificationCenterLogic.markAllReadLocally(state.items);
                        state.hasReadAll = 0;
                        if (tabIndex == selectedTab) {
                            updateReadAllVisibility();
                            adapter.setItems(state.items);
                        }
                    }

                    @Override
                    public void onError(String reason) {
                        readAllInFlight[tabIndex] = false;
                        Log.w(TAG, "submitReadAll type=" + state.type
                                + " failed: " + reason);
                    }
                });
    }

    private void onItemClicked(Models.Notification notification) {
        if (notification == null) {
            return;
        }
        // 官方：jump_url 空/空白 → return（不调 submitReadIt 也不跳转）。
        if (!NotificationCenterLogic.shouldHandleJump(notification.jumpUrl)) {
            return;
        }
        final int tabIndex = selectedTab;
        if (tabIndex >= 0) {
            NotificationCenterLogic.markReadLocally(tabStates[tabIndex].items,
                    notification.id);
            adapter.notifyDataSetChanged();
        }
        // 先报已读（官方 L1 enqueue 后再 handStrUrl；失败不阻断跳转）。
        BiliClient.submitReadIt(accessKey(), notification.id,
                new BiliClient.Callback<com.google.gson.JsonElement>() {
                    @Override
                    public void onSuccess(com.google.gson.JsonElement data) {
                        // 已读回执成功：本地状态已置位，无需额外处理。
                    }

                    @Override
                    public void onError(String reason) {
                        Log.w(TAG, "submitReadIt id=" + notification.id
                                + " failed: " + reason);
                    }
                });
        String jumpUrl = NotificationCenterLogic.resolveJumpUrl(notification.jumpUrl);
        if (jumpUrl == null) {
            // 非 https / 无宿主 scheme：安全 no-op，不伪造路由。
            Log.w(TAG, "notification jump_url not https-allowed, no-op");
            return;
        }
        WebViewActivity.open(this, jumpUrl, false, WEBVIEW_FROM);
    }

    /** 时间展示：send_ts_text 优先；缺失时 send_ts（秒）格式化；否则空。 */
    private static String displayTime(Models.Notification notification) {
        if (!TextUtils.isEmpty(notification.sendTsText)) {
            return notification.sendTsText;
        }
        if (notification.sendTs > 0) {
            return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                    .format(new Date(notification.sendTs * 1000L));
        }
        return "";
    }

    // ---------------------------------------------------------------- 适配器

    private final class NotificationAdapter extends RecyclerView.Adapter<NotificationAdapter.Holder> {

        private final java.util.List<Models.Notification> items = new java.util.ArrayList<>();

        void setItems(java.util.List<Models.Notification> list) {
            items.clear();
            if (list != null) {
                items.addAll(list);
            }
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_notification, parent, false);
            return new Holder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            final Models.Notification item = items.get(position);
            holder.title.setText(item.title == null ? "" : item.title);
            holder.title.setTextColor(getResources().getColor(
                    NotificationCenterLogic.isRead(item) ? R.color.white_70 : R.color.white,
                    getTheme()));
            holder.title.setTypeface(null,
                    NotificationCenterLogic.isRead(item)
                            ? android.graphics.Typeface.NORMAL
                            : android.graphics.Typeface.BOLD);
            holder.content.setText(item.content == null ? "" : item.content);
            holder.time.setText(displayTime(item));
            holder.unread.setVisibility(
                    NotificationCenterLogic.isRead(item) ? View.GONE : View.VISIBLE);
            if (!TextUtils.isEmpty(item.cover)) {
                holder.cover.setVisibility(View.VISIBLE);
                Glide.with(holder.cover.getContext()).load(item.cover).into(holder.cover);
            } else {
                holder.cover.setVisibility(View.GONE);
            }
            holder.root.setOnClickListener(v -> onItemClicked(item));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        final class Holder extends RecyclerView.ViewHolder {
            final View root;
            final ImageView cover;
            final TextView title;
            final TextView content;
            final TextView time;
            final TextView unread;

            Holder(@NonNull View v) {
                super(v);
                root = v;
                cover = v.findViewById(R.id.iv_notification_cover);
                title = v.findViewById(R.id.tv_notification_title);
                content = v.findViewById(R.id.tv_notification_content);
                time = v.findViewById(R.id.tv_notification_time);
                unread = v.findViewById(R.id.tv_notification_unread);
            }
        }
    }

    // ---------------------------------------------------------------- 沉浸式

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }
}
