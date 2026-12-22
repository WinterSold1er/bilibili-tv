package com.wintersold1er.bilitv;

import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/**
 * 播放实验室（官方 {@code /player_lab} → PlayerLabActivity，Phase 2 code 6）：
 * 默认旧版 PlayerLabFragment 精简复刻（dynamic.a.h() 默认 false，无动态版）。
 *
 * <p>实现范围（reviewer-57 取证 + 本 app 能力）：</p>
 * <ul>
 *   <li>本地项仅倍速（{@code lab_speed}）与 4K（{@code lab_4k}），选项恒为
 *       自动(-1) / 开启(1) / 关闭(0)；点击只写 prefs，不发请求。映射走
 *       {@link PlayerLabLogic#indexForStored} / {@link PlayerLabLogic#storedForIndex}。</li>
 *   <li>版本切换 {@code top_speed} 仅 SuperSpeedOpened —— 本 app 无该能力，
 *       不展示（{@link PlayerLabLogic#shouldShowTopSpeed}）。</li>
 *   <li>远程项仅 danmakuDynamicOpen —— 本 app 无该开关，不拉取、不展示
 *       （{@link PlayerLabLogic#shouldFetchRemoteInteraction}）；
 *       {@code lab_interaction} 仍保留为本地存储键（默认 0，reset 置 0）。</li>
 *   <li>「恢复默认配置」无确认：直接写 reset 值并刷新列表（官方 TopSpeed
 *       reset 本 app 跳过）。</li>
 *   <li>BACK 脏检查：进入时快照三键，退出时与当前值不同 → 对话框
 *       （lab_warning_title / lab_warning_messge）；正向「确定」→ finish，
 *       负向「重新设置」→ 仅关闭对话框留在页内；未改动直接 finish。</li>
 * </ul>
 * 横屏全屏（ScaledActivityBase）；DPAD OK / tap 切换 chip；初始焦点落首行首 chip。
 */
public class PlayerLabActivity extends ScaledActivityBase {

    private static final String TAG = "BiliTV.PlayerLab";

    private final Handler focusHandler = new Handler(Looper.getMainLooper());

    private RecyclerView listRv;
    private LabAdapter adapter;
    private java.util.List<PlayerLabLogic.RowKind> visibleRows;
    private PlayerLabLogic.Snapshot entrySnapshot;
    private AlertDialog dirtyDialog;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 直接启动（不经 MineActivity）时 Prefs 未初始化 → 持久化路径抛异常
        Prefs.init(this);
        setContentViewScaled(R.layout.activity_player_lab);

        // 进入快照（BACK 脏检查基准）：官方 z1/J1 比对的 g/h/i/j。
        entrySnapshot = PlayerLabLogic.snapshot(
                Prefs.getLabSpeed(), Prefs.getLab4K(), Prefs.getLabInteraction());

        listRv = findViewById(R.id.setting_container);
        listRv.setLayoutManager(new LinearLayoutManager(this));
        listRv.setItemAnimator(null);
        // 行集唯一入口：本 app 无 TopSpeedOnline → rowsFor(false) 含 4K；
        // TopSpeed 版本切换（shouldShowTopSpeed(false)）与远程交互
        // （shouldFetchRemoteInteraction(false)）本 app 无能力，不建行。
        visibleRows = PlayerLabLogic.rowsFor(false);
        adapter = new LabAdapter(visibleRows);
        listRv.setAdapter(adapter);

        View reset = findViewById(R.id.reset_setting);
        if (reset != null) {
            reset.setOnClickListener(v -> resetToDefaults());
        }
        focusFirstChip(0);
    }

    /** 「恢复默认配置」：无确认，直接写 reset 值并刷新（官方 B1() 口径）。 */
    private void resetToDefaults() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        Prefs.setLabSpeed(PlayerLabLogic.resetSpeed());
        Prefs.setLab4K(PlayerLabLogic.reset4k());
        Prefs.setLabInteraction(PlayerLabLogic.resetInteraction());
        // 逐行增量刷新（bind 原地更新 chip，不重建视图）→ 持焦 chip 视图身份
        // 不变、焦点不丢；无焦时兜底回首行首 chip。
        if (adapter != null && visibleRows != null) {
            for (int i = 0; i < visibleRows.size(); i++) {
                adapter.notifyItemChanged(i);
            }
        }
        focusHandler.post(() -> {
            if (!isFinishing() && !isDestroyed() && listRv != null
                    && listRv.findFocus() == null) {
                focusFirstChip(0);
            }
        });
    }

    /** chip 切换：仅写 prefs 并刷新本行选中态（不发任何请求）。 */
    private void onChipSelected(PlayerLabLogic.RowKind kind, int index) {
        if (isFinishing() || isDestroyed() || !PlayerLabLogic.isValidIndex(index)) {
            return;
        }
        int stored = PlayerLabLogic.storedForIndex(index);
        if (kind == PlayerLabLogic.RowKind.SPEED) {
            Prefs.setLabSpeed(stored);
        } else if (kind == PlayerLabLogic.RowKind.FOUR_K) {
            Prefs.setLab4K(stored);
        }
        // 只刷新本行且 bind 原地更新 chip（不重建 chips）→ 刚选中的
        // chip 视图不 detach、焦点保留；再 post 恢复同行同 index 焦点作双保险。
        // position < 0 表示该 kind 不在当前可见行集（prefs 已写、无行可刷），
        // 直接忽略，绝不全量刷新（全量重绑会 detach 持焦 chip）。
        int position = visibleRows != null ? visibleRows.indexOf(kind) : -1;
        if (adapter != null && position >= 0) {
            adapter.notifyItemChanged(position);
            restoreChipFocus(position, index, 0);
        }
    }

    private int storedFor(PlayerLabLogic.RowKind kind) {
        return kind == PlayerLabLogic.RowKind.SPEED ? Prefs.getLabSpeed() : Prefs.getLab4K();
    }

    private int labelResFor(PlayerLabLogic.RowKind kind) {
        return kind == PlayerLabLogic.RowKind.SPEED ? R.string.setting_speed : R.string.setting_4k;
    }

    private String[] optionLabels() {
        return new String[]{
                getString(R.string.player_lab_option_auto),
                getString(R.string.setting_on),
                getString(R.string.setting_off)};
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            handleBack();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    /** BACK：脏 → 对话框；否则直接 finish。已弹对话框时不重复弹。 */
    private void handleBack() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        if (dirtyDialog != null && dirtyDialog.isShowing()) {
            return;
        }
        PlayerLabLogic.Snapshot current = PlayerLabLogic.snapshot(
                Prefs.getLabSpeed(), Prefs.getLab4K(), Prefs.getLabInteraction());
        if (!PlayerLabLogic.isDirty(entrySnapshot, current)) {
            finish();
            return;
        }
        dirtyDialog = new AlertDialog.Builder(this)
                .setTitle(R.string.lab_warning_title)
                .setMessage(R.string.lab_warning_messge)
                .setPositiveButton(R.string.lab_warning_confirm, (dialog, which) -> {
                    // 「确定」：选中值已即时写 prefs（TopSpeed reset 本 app 跳过）→ 退出。
                    dirtyDialog = null;
                    finish();
                })
                .setNegativeButton(R.string.lab_warning_cancel, (dialog, which) -> {
                    // 「重新设置」：仅关闭对话框，留在页内继续调整。
                    dirtyDialog = null;
                })
                .setCancelable(false)
                .show();
    }

    /**
     * 每个 ViewHolder 只建一次 chip（官方 e14.onItemClick 原地 setSelected
     * 口径）：点击监听读取 holder 当前 {@code boundKind}，holder 被回收复用
     * 到另一行时仍分发到当前行，不绑定建行时的 kind。后续 rebind 只调
     * {@link #updateChip} 原地改选中态/文字色，chip 视图身份不变 → DPAD
     * 焦点不随 notify 丢失。
     */
    private void buildChipsOnce(LabAdapter.LabViewHolder holder) {
        if (holder.chips.getChildCount() >= PlayerLabLogic.OPTION_COUNT) {
            return;
        }
        for (int i = 0; i < PlayerLabLogic.OPTION_COUNT; i++) {
            final int index = i;
            TextView chip = new TextView(this);
            chip.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
            ((LinearLayout.LayoutParams) chip.getLayoutParams()).setMarginEnd(dp(8));
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(12), 0, dp(12), 0);
            chip.setBackgroundResource(R.drawable.bg_setting_chip);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            chip.setFocusable(true);
            chip.setClickable(true);
            chip.setOnClickListener(v -> {
                PlayerLabLogic.RowKind kind = holder.boundKind;
                if (kind != null) {
                    onChipSelected(kind, index);
                }
            });
            holder.chips.addView(chip);
        }
    }

    /** 原地更新已建 chip：选中态（驱动 bg_setting_chip selector）+ 文字色 + 文案。 */
    private void updateChip(TextView chip, String label, boolean selected) {
        chip.setText(label);
        chip.setSelected(selected);
        chip.setTextColor(getResources().getColor(selected ? R.color.white : R.color.white_text_70));
    }

    /** 取已布局行 {@code position} 的第 {@code chipIndex} 个 chip；未布局返回 null。 */
    private View findChip(int position, int chipIndex) {
        if (listRv == null) {
            return null;
        }
        RecyclerView.LayoutManager lm = listRv.getLayoutManager();
        View row = lm != null ? lm.findViewByPosition(position) : null;
        View chips = row != null ? row.findViewById(R.id.player_lab_item_chips) : null;
        if (chips instanceof ViewGroup && ((ViewGroup) chips).getChildCount() > chipIndex
                && chipIndex >= 0) {
            return ((ViewGroup) chips).getChildAt(chipIndex);
        }
        return null;
    }

    /** 选中后恢复同行同 index chip 焦点（至多 5 次重试，耗尽走兜底）。 */
    private void restoreChipFocus(int position, int chipIndex, int attempt) {
        if (isFinishing() || isDestroyed() || listRv == null) {
            return;
        }
        if (attempt >= 5) {
            focusFallback();
            return;
        }
        focusHandler.postDelayed(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            View chip = findChip(position, chipIndex);
            if (chip != null && (chip.requestFocus() || chip.requestFocusFromTouch())) {
                return;
            }
            restoreChipFocus(position, chipIndex, attempt + 1);
        }, 100);
    }

    /** 初始焦点落首行首 chip（至多 5 次重试；耗尽不再静默放弃，走兜底）。 */
    private void focusFirstChip(int attempt) {
        if (isFinishing() || isDestroyed() || listRv == null) {
            return;
        }
        if (attempt >= 5) {
            focusFallback();
            return;
        }
        focusHandler.postDelayed(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            View first = findChip(0, 0);
            if (first != null && (first.requestFocus() || first.requestFocusFromTouch())) {
                return;
            }
            focusFirstChip(attempt + 1);
        }, 100);
    }

    /** 焦点兜底：优先「恢复默认配置」按钮，其次列表本身，保证页面有有效焦点。 */
    private void focusFallback() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        View reset = findViewById(R.id.reset_setting);
        if (reset != null && (reset.requestFocus() || reset.requestFocusFromTouch())) {
            return;
        }
        if (listRv != null && (listRv.requestFocus() || listRv.requestFocusFromTouch())) {
            return;
        }
        View decor = getWindow() != null ? getWindow().getDecorView() : null;
        if (decor != null) {
            decor.requestFocus();
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onDestroy() {
        if (dirtyDialog != null) {
            dirtyDialog.dismiss();
            dirtyDialog = null;
        }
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

    // ---------------------------------------------------------------- 列表适配器

    private final class LabAdapter extends RecyclerView.Adapter<LabAdapter.LabViewHolder> {

        private final java.util.List<PlayerLabLogic.RowKind> rows;

        LabAdapter(java.util.List<PlayerLabLogic.RowKind> rows) {
            // 行集唯一入口是 PlayerLabLogic.rowsFor(...)（调用方传入）；
            // null 仅作空表防御（getItemCount/onBind 已安全处理），不回退静态行集。
            this.rows = rows != null ? rows : java.util.Collections.emptyList();
        }

        @NonNull
        @Override
        public LabViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new LabViewHolder(
                    getLayoutInflater().inflate(R.layout.item_player_lab_setting, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull LabViewHolder holder, int position) {
            if (position < 0 || position >= rows.size()) {
                return;
            }
            PlayerLabLogic.RowKind kind = rows.get(position);
            holder.boundKind = kind;
            holder.label.setText(getString(labelResFor(kind)));
            int selectedIndex = PlayerLabLogic.indexForStored(storedFor(kind));
            String[] labels = optionLabels();
            // 只建一次；rebind 原地更新选中态/文案，不清空重建 chips
            // （重建会 detach 持焦 chip → 焦点清除且无恢复）。
            buildChipsOnce(holder);
            for (int i = 0; i < PlayerLabLogic.OPTION_COUNT && i < holder.chips.getChildCount(); i++) {
                updateChip((TextView) holder.chips.getChildAt(i), labels[i], i == selectedIndex);
            }
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }

        final class LabViewHolder extends RecyclerView.ViewHolder {
            final TextView label;
            final LinearLayout chips;
            /** 当前绑定行（点击监听按此分发，回收复用时随 bind 更新）。 */
            PlayerLabLogic.RowKind boundKind;

            LabViewHolder(@NonNull View itemView) {
                super(itemView);
                label = itemView.findViewById(R.id.player_lab_item_label);
                chips = itemView.findViewById(R.id.player_lab_item_chips);
            }
        }
    }
}
