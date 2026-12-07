package com.csy.bilitv;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 弹幕设置面板（TV 遥控风格，深色）。
 *
 * 行模型（上下选择、左右调整）：
 *  0 不透明度（100/80/60/40%）
 *  1 字号（小/中/大 → 0.8/1.0/1.3 缩放）
 *  2 显示区域（1/4 屏/半屏/全屏）
 *  3 速度（慢/适中/快 → 1.3/1.0/0.75 时长倍率）
 *  4-7 类型屏蔽：滚动/顶部/底部/彩色（显示/屏蔽，位掩码 bit0..bit3）
 *
 * 每次调整立即作用于 DanmakuView 并回调 Listener 持久化（Prefs）。
 * 按键由 PlayerActivity 路由（面板本身不抢焦点）：OPEN 时 UP/DOWN/LEFT/RIGHT/OK/BACK/MENU 均消费。
 */
public class DanmakuSettingsPanel extends LinearLayout {

    private static final String TAG = "BiliTV.Danmaku";

    /** 设置持久化回调（主线程）。 */
    public interface Listener {
        /** 任一行调整后回调：携带全部当前值，由宿主写 Prefs。 */
        void onDanmakuSettingsPersist(int opacity, int fontStep, int area,
                                      int speedStep, int typeMask);

        /** 面板关闭（OK/BACK/MENU）后回调：宿主可提示/刷新。 */
        void onDanmakuSettingsClosed();
    }

    /** 不透明度候选（百分比）。 */
    private static final int[] OPACITY_OPTIONS = {100, 80, 60, 40};
    /** 字号缩放候选。 */
    private static final float[] FONT_SCALES = {0.8f, 1.0f, 1.3f};
    /** 速度时长倍率候选。 */
    private static final float[] SPEED_FACTORS = {1.3f, 1.0f, 0.75f};

    private final DanmakuView danmakuView;
    private final Listener listener;

    // 当前设置值
    private int opacityPercent = 100;
    private int fontStep = 1;      // 0 小 / 1 中 / 2 大
    private int area = 1;          // 0=1/4 1=半屏 2=全屏
    private int speedStep = 1;     // 0 慢 / 1 适中 / 2 快
    private int typeMask = 0xF;    // bit0 滚动 bit1 顶部 bit2 底部 bit3 彩色

    private int selectedRow;       // 当前选中行（0..7）
    private boolean open;
    private final TextView[] rowViews = new TextView[8];

    public DanmakuSettingsPanel(Context context, DanmakuView view, Listener listener) {
        super(context);
        this.danmakuView = view;
        this.listener = listener;
        setOrientation(VERTICAL);
        setPadding(dp(20), dp(14), dp(20), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF2141418);          // 深色半透明底（与 iBiliTV 控制条风格一致）
        bg.setCornerRadius(dp(12));
        bg.setStroke(Math.max(1, dp(1)), 0x40FFFFFF);
        setBackground(bg);
        setElevation(dp(8));

        TextView title = new TextView(context);
        title.setText(R.string.player_dm_settings_title);
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        title.setPadding(0, 0, 0, dp(8));
        addView(title);

        for (int i = 0; i < 8; i++) {
            TextView row = new TextView(context);
            row.setTextColor(0xCCFFFFFF);
            row.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            row.setPadding(dp(6), dp(5), dp(6), dp(5));
            rowViews[i] = row;
            addView(row);
        }

        TextView hint = new TextView(context);
        hint.setText(R.string.player_dm_settings_hint);
        hint.setTextColor(0x88FFFFFF);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        hint.setPadding(0, dp(8), 0, 0);
        addView(hint);

        loadFromPrefs();
        refreshRows();
    }

    /** 从 Prefs 载入当前设置（打开面板前调用）。 */
    public void loadFromPrefs() {
        opacityPercent = Prefs.getDanmakuOpacity();
        fontStep = Prefs.getDanmakuFontStep();
        area = Prefs.getDanmakuDisplayArea();
        speedStep = Prefs.getDanmakuSpeedStep();
        typeMask = Prefs.getDanmakuTypeMask();
        selectedRow = 0;
        applyToView();
        refreshRows();
    }

    public boolean isOpen() {
        return open;
    }

    /** 打开面板：重载 Prefs → 应用到视图 → 显示并选中首行。 */
    public void open() {
        loadFromPrefs();
        open = true;
        setVisibility(VISIBLE);
        Log.i(TAG, "settings panel open");
    }

    /** 关闭面板。 */
    public void close() {
        if (!open) {
            return;
        }
        open = false;
        setVisibility(GONE);
        Log.i(TAG, "settings panel close");
        if (listener != null) {
            listener.onDanmakuSettingsClosed();
        }
    }

    /**
     * 按键路由（PlayerActivity 在面板打开时调用）。返回 true 表示已消费。
     * UP/DOWN=选行；LEFT/RIGHT=调整；OK=关闭；BACK/MENU=关闭。
     */
    public boolean onPanelKeyDown(int keyCode) {
        if (!open) {
            return false;
        }
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP:
                selectedRow = (selectedRow + 7) % 8;
                refreshRows();
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                selectedRow = (selectedRow + 1) % 8;
                refreshRows();
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                adjust(-1);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                adjust(1);
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_ESCAPE:
                close();
                return true;
            default:
                return false;
        }
    }

    /** 左右调整当前行。 */
    private void adjust(int direction) {
        switch (selectedRow) {
            case 0: { // 不透明度
                int idx = indexOfOpacity(opacityPercent);
                idx = (idx + direction + OPACITY_OPTIONS.length) % OPACITY_OPTIONS.length;
                opacityPercent = OPACITY_OPTIONS[idx];
                break;
            }
            case 1: // 字号
                fontStep = clampStep(fontStep + direction, 3);
                break;
            case 2: // 显示区域
                area = clampStep(area + direction, 3);
                break;
            case 3: // 速度
                speedStep = clampStep(speedStep + direction, 3);
                break;
            case 4:
                typeMask = toggleBit(typeMask, 0x1, direction);
                break;
            case 5:
                typeMask = toggleBit(typeMask, 0x2, direction);
                break;
            case 6:
                typeMask = toggleBit(typeMask, 0x4, direction);
                break;
            case 7:
                typeMask = toggleBit(typeMask, 0x8, direction);
                break;
            default:
                return;
        }
        applyToView();
        refreshRows();
        persist();
    }

    private static int clampStep(int v, int max) {
        return Math.max(0, Math.min(max - 1, v));
    }

    /** 类型开关行：RIGHT=显示（置位） LEFT=屏蔽（清位）；同向重复按切换处理。 */
    private static int toggleBit(int mask, int bit, int direction) {
        boolean on = (mask & bit) != 0;
        if ((direction > 0 && !on) || (direction < 0 && on)) {
            return mask ^ bit; // 朝"显示"方向且当前关 → 打开；朝"屏蔽"方向且当前开 → 关闭
        }
        return mask; // 已是目标状态：不重复切换
    }

    private int indexOfOpacity(int value) {
        for (int i = 0; i < OPACITY_OPTIONS.length; i++) {
            if (OPACITY_OPTIONS[i] == value) {
                return i;
            }
        }
        return 0;
    }

    /** 应用到 DanmakuView（立即生效）。 */
    private void applyToView() {
        if (danmakuView == null) {
            return;
        }
        danmakuView.setOpacityPercent(opacityPercent);
        danmakuView.setFontScalePercent(FONT_SCALES[clampStep(fontStep, 3)]);
        danmakuView.setDisplayArea(area);
        danmakuView.setSpeedFactor(SPEED_FACTORS[clampStep(speedStep, 3)]);
        danmakuView.setTypeMask(typeMask);
    }

    private void persist() {
        if (listener != null) {
            listener.onDanmakuSettingsPersist(opacityPercent, fontStep, area,
                    speedStep, typeMask);
        }
    }

    /** 重绘 8 行文本：选中行高亮 + ▶ 前缀。 */
    private void refreshRows() {
        Context ctx = getContext();
        String[] labels = new String[]{
                ctx.getString(R.string.player_dm_opacity) + ": " + opacityPercent + "%",
                ctx.getString(R.string.player_dm_font) + ": " + smallMidLarge(ctx, fontStep),
                ctx.getString(R.string.player_dm_area) + ": " + areaLabel(ctx, area),
                ctx.getString(R.string.player_dm_speed) + ": " + speedLabel(ctx, speedStep),
                ctx.getString(R.string.player_dm_type_scroll)
                        + ": " + onOff(ctx, (typeMask & 0x1) != 0),
                ctx.getString(R.string.player_dm_type_top)
                        + ": " + onOff(ctx, (typeMask & 0x2) != 0),
                ctx.getString(R.string.player_dm_type_bottom)
                        + ": " + onOff(ctx, (typeMask & 0x4) != 0),
                ctx.getString(R.string.player_dm_type_color)
                        + ": " + onOff(ctx, (typeMask & 0x8) != 0),
        };
        for (int i = 0; i < 8; i++) {
            boolean sel = i == selectedRow;
            rowViews[i].setText((sel ? "▶ " : "    ") + labels[i]);
            rowViews[i].setTextColor(sel ? 0xFF4FC3F7 : 0xCCFFFFFF);
            rowViews[i].setBackgroundColor(sel ? 0x334FC3F7 : 0x00000000);
        }
    }

    private static String smallMidLarge(Context ctx, int step) {
        int s = clampStep(step, 3);
        return s == 0 ? ctx.getString(R.string.player_dm_font_small)
                : s == 2 ? ctx.getString(R.string.player_dm_font_big)
                : ctx.getString(R.string.player_dm_font_mid);
    }

    private static String areaLabel(Context ctx, int area) {
        int a = Math.max(0, Math.min(2, area));
        return a == 0 ? ctx.getString(R.string.player_dm_area_quarter)
                : a == 2 ? ctx.getString(R.string.player_dm_area_full)
                : ctx.getString(R.string.player_dm_area_half);
    }

    private static String speedLabel(Context ctx, int step) {
        int s = clampStep(step, 3);
        return s == 0 ? ctx.getString(R.string.player_dm_speed_slow)
                : s == 2 ? ctx.getString(R.string.player_dm_speed_fast)
                : ctx.getString(R.string.player_dm_speed_mid);
    }

    private static String onOff(Context ctx, boolean on) {
        return on ? ctx.getString(R.string.player_dm_on)
                : ctx.getString(R.string.player_dm_off);
    }

    private int dp(float value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }
}