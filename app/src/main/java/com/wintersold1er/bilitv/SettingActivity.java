package com.wintersold1er.bilitv;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.gson.JsonElement;

import java.util.ArrayList;
import java.util.List;

/**
 * 设置页（官方 SettingActivity 复刻，Phase 2）：
 * 左栏 tab（播放设置/隐私设置/高级设置/分区管理）+ 右栏内容容器。
 * extras 口径见 {@link SettingPageLogic#resolveInitialPosition}：
 * {@code bundle_position}（int 优先、string 兜底，缺失/越界 → 0）、
 * {@code tab_type}（仅 REGION_MANAGEMENT 命中覆盖）。无 extras 时
 * 容错默认 0（官方 Toast+finish，本 app 按任务要求容错）。
 *
 * <p>实现范围（证据充分且 app 可真实消费/存储）：</p>
 * <ul>
 *   <li>播放设置：在线人数显示（{@link Prefs#getOnlineDisplay()}，PlayerActivity
 *       已消费）、清晰度（{@link Prefs#getQuality()}，PlayerActivity 起播消费）、
 *       跳过片头片尾（{@link Prefs#getSkipTitlesAndEndings()}，默认 true，与
 *       播放器「更多」907 / PlayerActivity checkClipSkip 同源消费；官方布局子序
 *       清晰度 → 跳过片头片尾 → 在线人数显示）。画面比例/编码格式/开机自动
 *       播放/其余行无 app 消费点（播放器栈未接线）→ 不展示
 *       （见 {@link SettingPageLogic} gating）。</li>
 *   <li>隐私设置：GET /x/tv/setting/privacy 列表 + 点击立即提交
 *       （防重入、失败不更新本地值并 Toast）；无 access_key 照调（fallback ""）。
 *       本地 home_switch 追加（需 homeModeSwitch 配置，app 无 → 不追加）、
 *       末尾「注销账号」LogoffFragment（app 无 → 未实现）。</li>
 *   <li>高级设置：个性化推荐开关（键 {@code " individuation_setting_switch"}
 *       前导空格实证，默认 true）；关闭弹确认对话框；说明文字取
 *       global_config 的 feed_introduce.desc，失败回落本地文案 + 错误重试。</li>
 *   <li>分区管理 tab：临时复用现有 {@link RegionManageActivity}（不复制第二套
 *       实现；选中后直接打开，返回时保持原 tab/内容）。</li>
 * </ul>
 * DPAD：上下在左栏/列表内移动；左→右进入内容、右→左回左栏选中行；BACK finish。
 */
public class SettingActivity extends ScaledActivityBase {

    private static final String TAG = "BiliTV.Setting";

    private final Handler focusHandler = new Handler(Looper.getMainLooper());

    private RecyclerView leftRv;
    private FrameLayout container;
    private TabAdapter tabAdapter;
    private int selectedTab = SettingPageLogic.TAB_PLAYER;
    private boolean privacyLoaded;
    private boolean privacyLoading;
    private List<Models.PrivacySettingsItem> cachedPrivacyItems;
    private boolean advancedLoaded;
    private boolean advancedLoading;
    private String cachedAdvancedDesc;
    private boolean privacySubmitting;
    private String remoteCloseConfirm;

    /** Mine 入口：code 0 → bundle_position "0"，code 13 → "1"（官方字符串口径）。 */
    public static void open(Context context, int code) {
        String position = SettingPageLogic.bundlePositionForCode(code);
        if (position == null || context == null) {
            return;
        }
        Intent intent = new Intent(context, SettingActivity.class);
        intent.putExtra("bundle_position", position);
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 直接启动（不经 MineActivity）时 Prefs 未初始化 → 持久化路径抛异常
        Prefs.init(this);
        setContentViewScaled(R.layout.activity_setting);

        Intent intent = getIntent();
        int intExtra = intent == null ? -1 : intent.getIntExtra("bundle_position", -1);
        String stringExtra = intent == null ? null : intent.getStringExtra("bundle_position");
        String tabType = intent == null ? null : intent.getStringExtra("tab_type");
        selectedTab = SettingPageLogic.resolveInitialPosition(intExtra, stringExtra, tabType);

        leftRv = findViewById(R.id.activity_setting_recycler_view);
        container = findViewById(R.id.activity_setting_fragment_container);
        leftRv.setLayoutManager(new LinearLayoutManager(this));
        leftRv.setItemAnimator(null);
        tabAdapter = new TabAdapter();
        leftRv.setAdapter(tabAdapter);

        // 初始 tab 3 由 showPane(TAB_CATEGORY) 统一启动 RegionManageActivity。
        showPane(selectedTab);
        focusSelectedTab(0);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // focusSelectedTab 重试耗尽后（如从 RegionManageActivity 返回）：
        // 焦点缺失时恢复到选中 tab，不抢用户已有焦点。
        if (leftRv != null && getCurrentFocus() == null) {
            focusSelectedTab(0);
        }
    }

    // ---------------------------------------------------------------- tab 选择

    private void selectTab(int position) {
        if (!SettingPageLogic.isValidTab(position)) {
            return;
        }
        if (SettingPageLogic.shouldLaunchRegionManage(position)) {
            // 先于同 tab 守卫：重复点选 3 也启动 RegionManageActivity。
            selectedTab = position;
            tabAdapter.notifyDataSetChanged();
            startActivity(new Intent(this, RegionManageActivity.class));
            return;
        }
        if (position == selectedTab && container.getChildCount() > 0) {
            return;
        }
        selectedTab = position;
        tabAdapter.notifyDataSetChanged();
        showPane(position);
        focusSelectedTab(0);
    }

    private void showPane(int tab) {
        container.removeAllViews();
        switch (tab) {
            case SettingPageLogic.TAB_PRIVACY:
                showPrivacyPane();
                break;
            case SettingPageLogic.TAB_ADVANCED:
                showAdvancedPane();
                break;
            case SettingPageLogic.TAB_CATEGORY:
                // 分区管理无内嵌 pane：启动既有 RegionManageActivity（不复制
                // 第二套实现），容器回落播放 pane 占位；selectedTab 保持 3。
                startActivity(new Intent(this, RegionManageActivity.class));
                showPlayPane();
                break;
            case SettingPageLogic.TAB_PLAYER:
            default:
                showPlayPane();
                break;
        }
    }

    private void focusSelectedTab(int attempt) {
        if (attempt >= 5 || isFinishing() || isDestroyed()) {
            return;
        }
        focusHandler.postDelayed(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            RecyclerView.LayoutManager lm = leftRv.getLayoutManager();
            View row = lm != null ? lm.findViewByPosition(selectedTab) : null;
            if (row != null && row.requestFocus()) {
                return;
            }
            focusSelectedTab(attempt + 1);
        }, 100);
    }

    // ---------------------------------------------------------------- 播放设置

    private void showPlayPane() {
        View pane = getLayoutInflater().inflate(R.layout.setting_pane_play, container, false);
        container.addView(pane);
        rebuildPlayRows((LinearLayout) pane.findViewById(R.id.setting_play_rows));
    }

    /** 按 VISIBLE_PLAY_ROWS 实时读 Prefs 重建行（切换后立即刷新选中态）。 */
    private void rebuildPlayRows(LinearLayout rowsRoot) {
        rowsRoot.removeAllViews();
        for (String rowId : SettingPageLogic.VISIBLE_PLAY_ROWS) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            ((LinearLayout.LayoutParams) row.getLayoutParams()).bottomMargin = dp(21);

            TextView title = new TextView(this);
            title.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            ((LinearLayout.LayoutParams) title.getLayoutParams()).bottomMargin = dp(10);
            if (SettingPageLogic.ROW_QUALITY.equals(rowId)) {
                title.setText(R.string.setting_quality);
            } else if (SettingPageLogic.ROW_SKIP_TITLES_ENDINGS.equals(rowId)) {
                // 文案与播放器 907 行同源（strings_player.xml，官方文案）。
                title.setText(R.string.player_more_skip_titles_endings);
            } else {
                title.setText(R.string.setting_online_display);
            }
            title.setTextColor(getResources().getColor(R.color.white));
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            row.addView(title);

            LinearLayout chips = new LinearLayout(this);
            chips.setOrientation(LinearLayout.HORIZONTAL);
            chips.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            row.addView(chips);

            if (SettingPageLogic.ROW_ONLINE_DISPLAY.equals(rowId)) {
                int current = SettingPageLogic.onlineDisplayIndex(Prefs.getOnlineDisplay());
                addChip(chips, getString(R.string.setting_on), current == 0, () -> {
                    Prefs.setOnlineDisplay(SettingPageLogic.onlineDisplayFromIndex(0));
                    rebuildPlayRows(rowsRoot);
                });
                addChip(chips, getString(R.string.setting_off), current == 1, () -> {
                    Prefs.setOnlineDisplay(SettingPageLogic.onlineDisplayFromIndex(1));
                    rebuildPlayRows(rowsRoot);
                });
            } else if (SettingPageLogic.ROW_SKIP_TITLES_ENDINGS.equals(rowId)) {
                // 与播放器「更多」907 同源：读/写 Prefs skip_titles_endings，
                // 切换后 PlayerActivity checkClipSkip 自然按新值生效。
                int current = SettingPageLogic.skipTitlesEndingsIndex(
                        Prefs.getSkipTitlesAndEndings());
                addChip(chips, getString(R.string.setting_on), current == 0, () -> {
                    Prefs.setSkipTitlesAndEndings(
                            SettingPageLogic.skipTitlesEndingsFromIndex(0));
                    rebuildPlayRows(rowsRoot);
                });
                addChip(chips, getString(R.string.setting_off), current == 1, () -> {
                    Prefs.setSkipTitlesAndEndings(
                            SettingPageLogic.skipTitlesEndingsFromIndex(1));
                    rebuildPlayRows(rowsRoot);
                });
            } else {
                int current = SettingPageLogic.qualityIndexForQn(Prefs.getQuality());
                for (int i = 0; i < SettingPageLogic.QUALITY_OPTIONS.length; i++) {
                    final int index = i;
                    addChip(chips, SettingPageLogic.qualityLabelForIndex(i), index == current, () -> {
                        Prefs.setQuality(SettingPageLogic.qnForQualityIndex(index));
                        rebuildPlayRows(rowsRoot);
                    });
                }
            }
            rowsRoot.addView(row);
        }
    }

    // ---------------------------------------------------------------- 隐私设置

    private void showPrivacyPane() {
        View pane = getLayoutInflater().inflate(R.layout.setting_pane_privacy, container, false);
        container.addView(pane);
        RecyclerView rv = pane.findViewById(R.id.setting_privacy_rv);
        rv.setLayoutManager(new LinearLayoutManager(this));
        rv.setItemAnimator(null);
        PrivacyAdapter adapter = new PrivacyAdapter();
        rv.setAdapter(adapter);
        TextView retry = pane.findViewById(R.id.setting_privacy_retry);
        retry.setOnClickListener(v -> {
            privacyLoaded = false;
            privacyLoading = false;
            fetchPrivacy(pane);
        });
        if (cachedPrivacyItems != null) {
            // 二次进入：用已加载缓存重绘（selected 已在提交成功时更新），不重复请求。
            adapter.setItems(cachedPrivacyItems);
            setPrivacyStatus(pane, cachedPrivacyItems.isEmpty()
                    ? R.string.setting_empty : 0);
        } else if (!privacyLoaded && !privacyLoading) {
            fetchPrivacy(pane);
        }
    }

    private void fetchPrivacy(View pane) {
        privacyLoading = true;
        privacyLoaded = true;
        setPrivacyStatus(pane, R.string.setting_loading);
        findViewByIdSafe(pane, R.id.setting_privacy_retry).setVisibility(View.GONE);
        BiliClient.fetchPrivacySettings(accessKeyOrEmpty(), new BiliClient.Callback<Models.PrivacySettingsResponse>() {
            @Override
            public void onSuccess(Models.PrivacySettingsResponse data) {
                privacyLoading = false;
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                List<Models.PrivacySettingsItem> items = SettingPageLogic.filterPrivacyItems(
                        data == null ? null : data.settings);
                cachedPrivacyItems = new ArrayList<>(items);
                PrivacyAdapter adapter = currentPrivacyAdapter(pane);
                if (adapter == null) {
                    return;
                }
                adapter.setItems(items);
                if (items.isEmpty()) {
                    setPrivacyStatus(pane, R.string.setting_empty);
                } else {
                    setPrivacyStatus(pane, 0);
                }
            }

            @Override
            public void onError(String reason) {
                privacyLoading = false;
                privacyLoaded = false;
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                // 错误不静默：显示原因 + 重试钮（无 access_key/接口失败均可重试）。
                setPrivacyStatus(pane, reason);
                findViewByIdSafe(pane, R.id.setting_privacy_retry).setVisibility(View.VISIBLE);
            }
        });
    }

    private void onPrivacyChipClicked(View pane, Models.PrivacySettingsItem item, int targetIndex) {
        SettingPageLogic.PrivacyClick decision =
                SettingPageLogic.privacyClickDecision(item, targetIndex);
        if (decision != SettingPageLogic.PrivacyClick.SUBMIT || privacySubmitting) {
            return; // 同值 return / 越界忽略 / 提交中防重入
        }
        privacySubmitting = true;
        String body = SettingPageLogic.buildPrivacySubmitBody(item.name, targetIndex);
        if (body == null) {
            // 空 name：不发送非法请求。
            privacySubmitting = false;
            Toast.makeText(SettingActivity.this, R.string.setting_submit_failed,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        BiliClient.submitPrivacySettings(body, accessKeyOrEmpty(), "", new BiliClient.Callback<JsonElement>() {
            @Override
            public void onSuccess(JsonElement data) {
                privacySubmitting = false;
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                item.radio.selected = targetIndex; // 成功后才更新本地 selected
                PrivacyAdapter adapter = currentPrivacyAdapter(pane);
                if (adapter != null) {
                    adapter.refreshItem(item);
                }
                Toast.makeText(SettingActivity.this, R.string.setting_submit_success,
                        Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onError(String reason) {
                privacySubmitting = false;
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                // 失败恢复原值：本地 selected 未被改动；显式提示，不静默。
                Toast.makeText(SettingActivity.this,
                        getString(R.string.setting_submit_failed) + "：" + reason,
                        Toast.LENGTH_SHORT).show();
            }
        });
    }

    private PrivacyAdapter currentPrivacyAdapter(View pane) {
        RecyclerView rv = findViewByIdSafe(pane, R.id.setting_privacy_rv);
        return rv == null ? null : (rv.getAdapter() instanceof PrivacyAdapter
                ? (PrivacyAdapter) rv.getAdapter() : null);
    }

    private void setPrivacyStatus(View pane, int stringRes) {
        TextView status = findViewByIdSafe(pane, R.id.setting_privacy_status);
        if (status != null) {
            status.setText(stringRes == 0 ? "" : getString(stringRes));
            status.setVisibility(stringRes == 0 ? View.GONE : View.VISIBLE);
        }
    }

    private void setPrivacyStatus(View pane, String text) {
        TextView status = findViewByIdSafe(pane, R.id.setting_privacy_status);
        if (status != null) {
            status.setText(text == null ? "" : text);
            status.setVisibility(text == null || text.isEmpty() ? View.GONE : View.VISIBLE);
        }
    }

    // ---------------------------------------------------------------- 高级设置

    private void showAdvancedPane() {
        View pane = getLayoutInflater().inflate(R.layout.setting_pane_advanced, container, false);
        container.addView(pane);
        TextView desc = pane.findViewById(R.id.setting_advanced_desc);
        // 二次进入：先用缓存 desc 重绘（fetch 中也保留），避免回落本地文案。
        desc.setText(cachedAdvancedDesc != null
                ? cachedAdvancedDesc : getString(R.string.setting_individuation_desc));
        rebuildAdvancedChips(pane);
        pane.findViewById(R.id.setting_advanced_retry).setOnClickListener(v -> {
            advancedLoaded = false;
            advancedLoading = false;
            fetchGlobalConfig(pane);
        });
        if (cachedAdvancedDesc == null && !advancedLoaded && !advancedLoading) {
            fetchGlobalConfig(pane);
        }
    }

    private void rebuildAdvancedChips(View pane) {
        LinearLayout chips = pane.findViewById(R.id.setting_advanced_chips);
        chips.removeAllViews();
        boolean current = Prefs.getIndividuationSettingSwitch();
        int currentIndex = SettingPageLogic.advancedSwitchIndex(current);
        addChip(chips, getString(R.string.setting_on), currentIndex == 0,
                () -> onAdvancedSwitchClicked(pane, 0));
        addChip(chips, getString(R.string.setting_off), currentIndex == 1,
                () -> onAdvancedSwitchClicked(pane, 1));
    }

    private void onAdvancedSwitchClicked(View pane, int targetIndex) {
        boolean current = Prefs.getIndividuationSettingSwitch();
        if (SettingPageLogic.advancedSwitchIndex(current) == targetIndex) {
            return;
        }
        if (SettingPageLogic.shouldConfirmClose(current, targetIndex)) {
            new AlertDialog.Builder(this)
                    .setTitle(R.string.setting_close_individuation_title)
                    .setMessage(remoteCloseConfirm != null && !remoteCloseConfirm.trim().isEmpty()
                            ? remoteCloseConfirm : getString(R.string.setting_close_individuation_body))
                    .setPositiveButton(R.string.setting_keep_current, (d, w) ->
                            d.dismiss()) // 保持现状：不持久化
                    .setNegativeButton(R.string.setting_close_action, (d, w) -> {
                        Prefs.setIndividuationSettingSwitch(false);
                        rebuildAdvancedChips(pane);
                    })
                    .setCancelable(true)
                    .show();
            return;
        }
        Prefs.setIndividuationSettingSwitch(SettingPageLogic.advancedSwitchFromIndex(targetIndex));
        rebuildAdvancedChips(pane);
    }

    private void fetchGlobalConfig(View pane) {
        advancedLoading = true;
        advancedLoaded = true;
        BiliClient.fetchGlobalConfig(accessKeyOrEmpty(), new BiliClient.Callback<Models.GlobalConfigData>() {
            @Override
            public void onSuccess(Models.GlobalConfigData data) {
                advancedLoading = false;
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                Models.FeedIntroduce introduce = data == null ? null : data.feedIntroduce;
                cachedAdvancedDesc = SettingPageLogic.resolveAdvancedDesc(
                        introduce == null ? null : introduce.desc,
                        getString(R.string.setting_individuation_desc));
                TextView desc = findViewByIdSafe(pane, R.id.setting_advanced_desc);
                if (desc != null) {
                    desc.setText(cachedAdvancedDesc);
                }
                if (introduce != null) {
                    remoteCloseConfirm = introduce.close_confirm;
                }
                findViewByIdSafe(pane, R.id.setting_advanced_error).setVisibility(View.GONE);
                findViewByIdSafe(pane, R.id.setting_advanced_retry).setVisibility(View.GONE);
            }

            @Override
            public void onError(String reason) {
                advancedLoading = false;
                advancedLoaded = false;
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                TextView error = findViewByIdSafe(pane, R.id.setting_advanced_error);
                if (error != null) {
                    error.setText(getString(R.string.setting_load_failed) + "：" + reason);
                    error.setVisibility(View.VISIBLE);
                }
                findViewByIdSafe(pane, R.id.setting_advanced_retry).setVisibility(View.VISIBLE);
            }
        });
    }

    // ---------------------------------------------------------------- 公共工具

    private void addChip(ViewGroup parent, String label, boolean selected, Runnable onClick) {
        TextView chip = new TextView(this);
        chip.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
        ((LinearLayout.LayoutParams) chip.getLayoutParams()).setMarginEnd(dp(8));
        chip.setGravity(android.view.Gravity.CENTER);
        chip.setPadding(dp(12), 0, dp(12), 0);
        chip.setBackgroundResource(R.drawable.bg_setting_chip);
        chip.setText(label);
        chip.setSelected(selected);
        chip.setTextColor(getResources().getColor(selected ? R.color.white : R.color.white_text_70));
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        chip.setFocusable(true);
        chip.setClickable(true);
        chip.setOnClickListener(v -> {
            if (onClick != null) {
                onClick.run();
            }
        });
        parent.addView(chip);
    }

    private String accessKeyOrEmpty() {
        try {
            String key = TvAuthStore.accessKey();
            return key == null ? "" : key;
        } catch (RuntimeException re) {
            return "";
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static <T extends View> T findViewByIdSafe(View root, int id) {
        return root == null ? null : root.findViewById(id);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_BACK:
                finish();
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (leftRv != null && leftRv.hasFocus()) {
                    return focusFirstInRight() || super.onKeyDown(keyCode, event);
                }
                return super.onKeyDown(keyCode, event);
            case KeyEvent.KEYCODE_DPAD_LEFT: {
                View focus = getCurrentFocus();
                if (focus != null && container != null && isDescendantOf(container, focus)) {
                    RecyclerView.LayoutManager lm = leftRv.getLayoutManager();
                    View row = lm != null ? lm.findViewByPosition(selectedTab) : null;
                    if (row != null && row.requestFocus()) {
                        return true;
                    }
                }
                return super.onKeyDown(keyCode, event);
            }
            default:
                return super.onKeyDown(keyCode, event);
        }
    }

    private boolean isDescendantOf(View ancestor, View view) {
        ViewGroup parent = (ViewGroup) view.getParent();
        while (parent != null) {
            if (parent == ancestor) {
                return true;
            }
            Object p = parent.getParent();
            parent = p instanceof ViewGroup ? (ViewGroup) p : null;
        }
        return false;
    }

    private boolean focusFirstInRight() {
        View target = firstFocusable(container);
        return target != null && target.requestFocus();
    }

    private View firstFocusable(View view) {
        if (view == null || !view.isShown()) {
            return null;
        }
        if (view.isFocusable() && view.isEnabled()) {
            return view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = firstFocusable(group.getChildAt(i));
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @Override
    protected void onDestroy() {
        focusHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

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

    // ---------------------------------------------------------------- 左栏适配器

    private final class TabAdapter extends RecyclerView.Adapter<TabAdapter.TabViewHolder> {

        @NonNull
        @Override
        public TabViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new TabViewHolder(getLayoutInflater().inflate(R.layout.item_setting_tab, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull TabViewHolder holder, int position) {
            int[] titles = {R.string.setting_tab_play, R.string.setting_tab_privacy,
                    R.string.setting_tab_advanced, R.string.setting_tab_category};
            holder.text.setText(getString(titles[position]));
            boolean selected = position == selectedTab;
            holder.text.setTextColor(getResources().getColor(selected ? R.color.pink : R.color.white_text_70));
            holder.text.setTypeface(null, selected ? android.graphics.Typeface.BOLD
                    : android.graphics.Typeface.NORMAL);
            holder.text.setOnClickListener(v -> selectTab(position));
        }

        @Override
        public int getItemCount() {
            return SettingPageLogic.TAB_COUNT;
        }

        final class TabViewHolder extends RecyclerView.ViewHolder {
            final TextView text;

            TabViewHolder(@NonNull View itemView) {
                super(itemView);
                text = itemView.findViewById(R.id.setting_tab_text);
            }
        }
    }

    // ---------------------------------------------------------------- 隐私适配器

    private final class PrivacyAdapter extends RecyclerView.Adapter<PrivacyAdapter.PrivacyViewHolder> {
        private List<Models.PrivacySettingsItem> items = new java.util.ArrayList<>();

        void setItems(List<Models.PrivacySettingsItem> newItems) {
            items = newItems == null ? new java.util.ArrayList<>() : new ArrayList<>(newItems);
            notifyDataSetChanged();
        }

        void refreshItem(Models.PrivacySettingsItem item) {
            int index = items.indexOf(item);
            if (index >= 0) {
                notifyItemChanged(index);
            }
        }

        @NonNull
        @Override
        public PrivacyViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new PrivacyViewHolder(
                    getLayoutInflater().inflate(R.layout.item_privacy_setting, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull PrivacyViewHolder holder, int position) {
            Models.PrivacySettingsItem item = items.get(position);
            holder.label.setText(item.label == null ? "" : item.label);
            holder.desc.setText(item.desc == null ? "" : item.desc);
            holder.desc.setVisibility(item.desc == null || item.desc.isEmpty()
                    ? View.GONE : View.VISIBLE);
            holder.chips.removeAllViews();
            if (item.radio != null && item.radio.labels != null) {
                for (int i = 0; i < item.radio.labels.size(); i++) {
                    final int index = i;
                    addChip(holder.chips, item.radio.labels.get(i),
                            index == item.radio.selected, () ->
                                    onPrivacyChipClicked(findPaneRoot(holder.itemView), item, index));
                }
            }
        }

        /** 从行视图向上找到容器（activity_setting_fragment_container）的直接子视图（pane 根）。 */
        private View findPaneRoot(View view) {
            View current = view;
            while (current.getParent() instanceof ViewGroup && current.getParent() != container) {
                current = (View) current.getParent();
            }
            return current;
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        final class PrivacyViewHolder extends RecyclerView.ViewHolder {
            final TextView label;
            final TextView desc;
            final LinearLayout chips;

            PrivacyViewHolder(@NonNull View itemView) {
                super(itemView);
                label = itemView.findViewById(R.id.privacy_item_label);
                desc = itemView.findViewById(R.id.privacy_item_desc);
                chips = itemView.findViewById(R.id.privacy_item_chips);
            }
        }
    }
}
