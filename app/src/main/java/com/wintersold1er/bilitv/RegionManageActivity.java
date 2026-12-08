package com.wintersold1er.bilitv;

import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;
import java.util.Set;

/**
 * regionpage-p1：分区管理页——官方「分区管理」真实页复刻（G5-01/P2）。
 *
 * <p>官方解码取证（ibili-spec/decoded）：tab 行右端 setting_custom_tab「分区管理」
 * 入口打开真实设置页 {@code ui/settingsecondary/category/HomeCategorySettingsFragment}
 * （页面布局 ystui_fragment_settings_home_category_management 0x7f0c03c0 =
 * rvCategoryManage 垂直分区列表；操作口径 ystui_click_ok_to_adjust_and_back_to_save
 * 「点击【OK键】进入调整状态，按返回保存并退出状态」；恢复项 setting_reverse_default
 * 「恢复默认配置」；相关字符串 ystui_region_custom「分区自定义」/ystui_default_home_region
 * 「默认首页分区」）。</p>
 *
 * <p>本复刻：列表 = 首页 tab 行文字 tab（图片 tab 为官方锚点位不参与，见
 * {@link RegionStore}）；正常态 UP/DOWN 移焦点、OK 进调整态；调整态 UP/DOWN 移动
 * 分区（重排）、OK 启停、RIGHT 置顶、返回保存并退出调整态；「恢复默认配置」清空
 * 自定义。每次变更经 {@link RegionStore} 即时持久化；MainActivity 返回后
 * onResume 按持久化结果刷新 tab 行（{@code applyManagedTabs}）。</p>
 */
public class RegionManageActivity extends ScaledActivityBase
        implements RegionManageAdapter.OnRowFocusListener {

    /** 首帧布局重试上限（50ms/次）：布局未完成前焦点请求悬空防护。 */
    private static final int FOCUS_RETRY_MAX = 20;

    private boolean adjustMode = false;
    private RegionManageAdapter adapter;
    private TextView tvMode;
    private TextView btnRestore;
    private RecyclerView rv;
    private View emptyView;
    private List<CategoryMeta> baseTabs;
    private int focusRetries = 0;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 直接启动（不经 MainActivity）时 Prefs 未初始化 → 持久化路径抛 IllegalStateException
        Prefs.init(this);
        setContentViewScaled(R.layout.activity_region_manage);

        baseTabs = HomeTabs.load(this);
        List<CategoryMeta> items = RegionStore.orderedTextTabs(this, baseTabs);
        Set<String> disabled = RegionStore.loadDisabled(this);
        adapter = new RegionManageAdapter(items, disabled, this);

        rv = findViewById(R.id.rv_region_manage);
        rv.setLayoutManager(new LinearLayoutManager(this));
        // 调整态移动/置顶后焦点跟随：关动画避免 move 动画与焦点请求竞态
        rv.setItemAnimator(null);
        rv.setAdapter(adapter);
        // P2-B：行回收复用（move/toggle/pin 全量 rebind）后新行无视觉状态 →
        // 子视图 attach 时补 apply（与焦点/模式变化三触发点覆盖全部可见行）
        rv.addOnChildAttachStateChangeListener(new RecyclerView.OnChildAttachStateChangeListener() {
            @Override
            public void onChildViewAttachedToWindow(@NonNull View view) {
                applyRowVisuals();
            }

            @Override
            public void onChildViewDetachedFromWindow(@NonNull View view) {
                // 脱离窗口无需处理（重 attach 时重新 apply）
            }
        });

        tvMode = findViewById(R.id.tv_region_mode);
        btnRestore = findViewById(R.id.btn_region_restore);
        btnRestore.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                restoreDefault();
            }
        });
        emptyView = findViewById(R.id.tv_region_empty);

        updateEmptyState();
        updateMode();
        rv.post(focusFirstRow);
    }

    // ---------------------------------------------------------------- 模式与视觉

    private void enterAdjustMode() {
        adjustMode = true;
        updateMode();
    }

    /** 官方口径：按返回保存并退出状态（变更已即时持久化，此处幂等再存）。 */
    private void exitAdjustMode() {
        adjustMode = false;
        persist();
        updateMode();
    }

    /** 恢复默认配置（官方 setting_reverse_default）：清空顺序/启停自定义。 */
    private void restoreDefault() {
        RegionStore.clear(this);
        adapter.clearDisabled();
        adapter.setItems(RegionStore.orderedTextTabs(this, baseTabs));
        adjustMode = false;
        updateEmptyState();
        updateMode();
        focusRetries = 0;
        rv.post(focusFirstRow);
    }

    private void updateMode() {
        if (adjustMode) {
            tvMode.setText(R.string.region_mode_adjusting);
            tvMode.setTextColor(getResources().getColor(R.color.histfav_tab_active));
        } else {
            tvMode.setText(R.string.region_mode_normal);
            tvMode.setTextColor(getResources().getColor(R.color.grey_50));
        }
        // P2-B：模式切换同步行视觉（调整态徽标/边框高亮、停用灰化标签）
        applyRowVisuals();
    }

    /** P2-B（replica-audit6 G3-xx）：分区行视觉状态统一 apply——
     *  调整态：聚焦行显示操作徽标（↑↓ 移动 / → 置顶）+ 粉描边+白填充高亮，
     *  非聚焦行白 12% 细描边（bg_region_row_adjust）；正常态恢复 bg_search_row_focus。
     *  停用行：整体灰化（alpha 0.45）+「已停用」标签；启用行正常态。
     *  适配器（RegionManageAdapter）非本任务写范围 → 由 Activity 遍历 RecyclerView
     *  可见子视图 apply；触发点 = 模式变化 / 焦点变化 / 子视图 attach（回收复用）。 */
    private void applyRowVisuals() {
        if (rv == null || adapter == null) {
            return;
        }
        Set<String> disabled = adapter.disabledNames();
        for (int i = 0; i < rv.getChildCount(); i++) {
            View row = rv.getChildAt(i);
            if (row == null) {
                continue;
            }
            TextView name = row.findViewById(R.id.tv_region_name);
            TextView badge = row.findViewById(R.id.tv_region_adjust_badge);
            TextView tag = row.findViewById(R.id.tv_region_disabled_tag);
            boolean off = name != null && disabled.contains(name.getText().toString());
            row.setAlpha(off ? 0.45f : 1.0f);
            if (tag != null) {
                tag.setVisibility(off ? View.VISIBLE : View.GONE);
            }
            if (badge != null) {
                badge.setVisibility(adjustMode && row.hasFocus()
                        ? View.VISIBLE : View.GONE);
            }
            row.setBackgroundResource(adjustMode
                    ? R.drawable.bg_region_row_adjust
                    : R.drawable.bg_search_row_focus);
        }
    }

    private void updateEmptyState() {
        boolean empty = adapter.getItemCount() == 0;
        rv.setVisibility(empty ? View.GONE : View.VISIBLE);
        emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
    }

    // ---------------------------------------------------------------- 调整态操作

    private void persist() {
        RegionStore.save(this, adapter.orderNames(), adapter.disabledNames());
    }

    /** 移动分区（调整态 UP/DOWN）：重排 + 持久化 + 焦点跟随新位置。 */
    private void moveRow(int from, int to) {
        adapter.move(from, to);
        persist();
        followFocus(to, 0);
    }

    /** 焦点跟随：全量 rebind 后布局尚未完成，postDelayed 重试直到 findViewByPosition 命中。
     *  （同步 post 会跑在 RecyclerView 应用 move 之前，拿到错位视图。） */
    private void followFocus(final int position, final int tries) {
        rv.postDelayed(new Runnable() {
            @Override
            public void run() {
                RecyclerView.LayoutManager lm = rv.getLayoutManager();
                View v = lm != null ? lm.findViewByPosition(position) : null;
                if (v != null && v.requestFocus()) {
                    return;
                }
                if (tries < 10) {
                    followFocus(position, tries + 1);
                }
            }
        }, 60);
    }

    private final Runnable focusFirstRow = new Runnable() {
        @Override
        public void run() {
            if (adapter.getItemCount() == 0) {
                btnRestore.requestFocus();
                return;
            }
            RecyclerView.LayoutManager lm = rv.getLayoutManager();
            View first = lm != null ? lm.findViewByPosition(0) : null;
            if (first != null) {
                first.requestFocus();
                return;
            }
            // 首帧未布局 → 有界重试（空列表已在上方走按钮焦点分支）
            if (focusRetries++ < FOCUS_RETRY_MAX) {
                rv.postDelayed(this, 50);
            }
        }
    };

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // 首帧焦点兜底：窗口获焦仍无焦点视图 → 重新请求（行优先、按钮兜底）
        if (hasFocus && getCurrentFocus() == null) {
            focusRetries = 0;
            rv.post(focusFirstRow);
        }
    }

    // ---------------------------------------------------------------- 焦点回调

    @Override
    public void onRowFocused(int position) {
        // 行焦点位置：调整态按键派发依据（rv.hasFocus() 双保险）
        // P2-B：焦点落行 → 同步行视觉（调整态徽标/边框高亮跟随聚焦行）
        applyRowVisuals();
    }

    @Override
    public void onRowLostFocus() {
        // 焦点移向底部按钮等：调整态按键不再作用于行（rv.hasFocus() 拦截）
        // P2-B：焦点离行 → 同步行视觉（徽标收起）
        applyRowVisuals();
    }

    // ---------------------------------------------------------------- 遥控按键

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        // 焦点在「恢复默认配置」按钮 → 交还默认派发（OK 触发点击、方向键焦点搜索）
        if (getCurrentFocus() == btnRestore) {
            return super.onKeyDown(keyCode, event);
        }
        boolean rowFocused = rv.hasFocus() && adapter.getFocusedPosition() >= 0;
        switch (keyCode) {
            case KeyEvent.KEYCODE_BACK:
                // 官方：调整态按返回保存并退出状态；正常态返回退出页面
                if (adjustMode) {
                    exitAdjustMode();
                } else {
                    finish();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (!adjustMode) {
                    if (rowFocused) {
                        enterAdjustMode();
                        return true;
                    }
                    return super.onKeyDown(keyCode, event);
                }
                if (rowFocused) {
                    int pos = adapter.getFocusedPosition();
                    adapter.toggle(pos);
                    persist();
                    followFocus(pos, 0);
                    return true;
                }
                return super.onKeyDown(keyCode, event);
            case KeyEvent.KEYCODE_DPAD_UP:
                if (adjustMode && rowFocused && adapter.getFocusedPosition() > 0) {
                    moveRow(adapter.getFocusedPosition(), adapter.getFocusedPosition() - 1);
                    return true;
                }
                return super.onKeyDown(keyCode, event);
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (adjustMode && rowFocused
                        && adapter.getFocusedPosition() < adapter.getItemCount() - 1) {
                    moveRow(adapter.getFocusedPosition(), adapter.getFocusedPosition() + 1);
                    return true;
                }
                return super.onKeyDown(keyCode, event);
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                // 调整态置顶：聚焦行移至列表首位（焦点跟随首位行）
                if (adjustMode && rowFocused && adapter.getFocusedPosition() > 0) {
                    adapter.pinToTop(adapter.getFocusedPosition());
                    persist();
                    followFocus(0, 0);
                    return true;
                }
                return super.onKeyDown(keyCode, event);
            default:
                return super.onKeyDown(keyCode, event);
        }
    }
}