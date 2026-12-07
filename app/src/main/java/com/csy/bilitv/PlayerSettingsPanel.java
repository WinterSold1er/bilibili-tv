package com.csy.bilitv;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * 播放器设置面板（iBiliTV 官方右侧行式面板 1:1，player-p0 批）。
 *
 * 官方证据（states/off_setting2.xml、off_danmaku_set.xml，GAP-MATRIX GM-041/042）：
 * rv_first_menu 869,68 268x270；行 268x43、step 54（y=79/133/187/…）；
 * label@885（行左+16）14.93px；value@1040/1055；行尾 icon 16x16@1105；标题「设置」@869,48。
 * 画布 1280x720@240：面板宽 268px、右边距 48px → x=964；标题 y48、行自 y79 起。
 *
 * 两级结构：
 *  L0 主面板（6 行）：清晰度 / 倍速 / 播放方式 / 弹幕设置 / 线路 / 全屏长按【OK】效果
 *     —— 官方一级菜单行（播放方式/弹幕设置/线路/全屏长按【OK】效果）+ 本批要求（清晰度/倍速）。
 *     官方「更多」行无目标页定义（dump 无下级内容），为避免空占位行未实现（见 REPORT.md）。
 *  L1 弹幕子菜单（9 行）：开关 / 不透明度 / 字号 / 显示区域 / 速度 / 滚动 / 顶部 / 底部 / 彩色
 *     —— 迁移自原 DanmakuSettingsPanel（该类已删除），Prefs 键完全不变。
 *
 * 按键（PlayerActivity.onKeyDown 在 isOpen() 时路由，修复旧版 OK/DOWN/MENU 唤不出口碑问题）：
 *  UP/DOWN 选行 · LEFT/RIGHT 改值 · OK 确认（进弹幕子菜单/返回主面板）· BACK 逐层关闭 · MENU 关闭。
 *
 * 持久化：弹幕各项复用 Prefs（dm_opacity/dm_font_step/dm_area/dm_speed_step/dm_type_mask）；
 * 新增播放键（倍速/播放方式/线路/长按OK效果）存独立 SP「player_settings」——Prefs.java
 * 不在本批写范围（避免与并行成员冲突），弹幕设置类完全「复用 Prefs」。
 */
public class PlayerSettingsPanel extends FrameLayout {

    /** 值变更回调（PlayerActivity 实现：应用/持久化/重启播放流等）。 */
    public interface Listener {
        void onQualityChanged(int qn);
        void onSpeedChanged(float speed);
        void onPlayModeChanged(boolean autoNext);
        void onLineChanged(int line);
        void onLongPressOkChanged(int effect);
        void onDanmakuToggle(boolean enabled);
        void onDanmakuSettingsChanged();
    }

    private static final String SP_NAME = "player_settings";
    /** 清晰度循环（与 Prefs.QN_* 及 cycleQuality 既有顺序一致）。 */
    private static final int[] QUALITY_CYCLE = {
            Prefs.QN_360, Prefs.QN_480, Prefs.QN_720, Prefs.QN_1080, Prefs.QN_1080P, Prefs.QN_4K};
    private static final float[] SPEED_CYCLE = {0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f};
    /** 不透明度候选（沿用原 DanmakuSettingsPanel）。 */
    private static final int[] OPACITY_OPTIONS = {100, 80, 60, 40};

    private static final int MAIN_ROWS = 6;
    private static final int DM_ROWS = 9;

    private final Listener listener;
    private final SharedPreferences sp;

    private boolean open;
    /** 0=主面板 1=弹幕子菜单。 */
    private int level;
    private int selectedRow;

    private TextView titleView;
    private LinearLayout rowsContainer;
    private final LinearLayout[] rowViews = new LinearLayout[DM_ROWS];
    private final TextView[] rowLabels = new TextView[DM_ROWS];
    private final TextView[] rowValues = new TextView[DM_ROWS];
    private final ImageView[] rowArrows = new ImageView[DM_ROWS];

    // 当前值（打开面板时从持久化/会话加载）
    private int qualityQn;
    private float speed;
    private boolean autoNext;
    private int line;          // 0=主线路 1=备用线路
    private int longPressOk;   // 0=无 1=二倍速
    private boolean dmEnabled;
    private int opacityPercent;
    private int fontStep;      // 0小 1中 2大
    private int area;          // 0=1/4屏 1=半屏 2=全屏
    private int dmSpeedStep;   // 0慢 1适中 2快
    private int typeMask;      // 0x1滚动 0x2顶 0x4底 0x8彩色

    public PlayerSettingsPanel(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        this.sp = context.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE);
        setFocusable(false);
        setClickable(false);
        setBackgroundResource(R.drawable.player_bg_settings_panel);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, 0, 0, px(8));
        LayoutParams rootLp = new LayoutParams(px(268), LayoutParams.WRAP_CONTENT);
        addView(root, rootLp);

        titleView = new TextView(context);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.95f); // 官方 14.93px
        titleView.setTextColor(0xFFFFFFFF);
        titleView.setPadding(px(8), px(8), 0, 0);
        root.addView(titleView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        rowsContainer = new LinearLayout(context);
        rowsContainer.setOrientation(LinearLayout.VERTICAL);
        rowsContainer.setPadding(0, px(6), 0, 0); // 官方标题底(y70)与首行(y79)间距 9px≈6dp
        root.addView(rowsContainer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    // ---------------------------------------------------------------- 开关

    public boolean isOpen() {
        return open;
    }

    /**
     * 打开面板：加载持久化值 → 主面板 → 显示并选中首行。
     *
     * <p>integration 修复：dmEnabled 以播放器当前弹幕开关状态初始化——旧实现
     * 字段默认 false 且从不与 PlayerActivity.danmakuEnabled 同步，导致弹幕实际
     * 开启时 L1「弹幕开关」行恒显「关」（状态显示与实际相反）。</p>
     */
    public void open(boolean danmakuOn) {
        loadValues();
        dmEnabled = danmakuOn;
        level = 0;
        open = true;
        setVisibility(VISIBLE);
        rebuildRows();
        android.util.Log.i("PlayerSettings", "settings panel open");
    }

    /** 关闭面板。 */
    public void close() {
        if (!open) {
            return;
        }
        open = false;
        setVisibility(GONE);
        android.util.Log.i("PlayerSettings", "settings panel close");
    }

    private void loadValues() {
        qualityQn = Prefs.getQuality();
        speed = getPlaybackSpeed(getContext());
        autoNext = getAutoNext(getContext());
        line = getLineIndex(getContext());
        longPressOk = getLongPressOkEffect(getContext());
        opacityPercent = Prefs.getDanmakuOpacity();
        fontStep = clamp(Prefs.getDanmakuFontStep(), 2);
        area = clamp(Prefs.getDanmakuDisplayArea(), 2);
        dmSpeedStep = clamp(Prefs.getDanmakuSpeedStep(), 2);
        typeMask = Prefs.getDanmakuTypeMask();
        selectedRow = 0;
    }

    // ---------------------------------------------------------------- 按键路由

    /**
     * 按键路由（PlayerActivity 在面板打开时调用）。返回 true 表示已消费。
     * UP/DOWN=选行；LEFT/RIGHT=调整；OK=确认（进子菜单/返回主面板）；
     * BACK=逐层关闭（子菜单→主面板→关）；MENU=关闭。
     */
    public boolean onPanelKeyDown(int keyCode) {
        if (!open) {
            return false;
        }
        int rows = level == 0 ? MAIN_ROWS : DM_ROWS;
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP:
                selectedRow = (selectedRow + rows - 1) % rows;
                refreshRows();
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                selectedRow = (selectedRow + 1) % rows;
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
                onConfirm();
                return true;
            case KeyEvent.KEYCODE_BACK:
                if (level == 1) {
                    level = 0;
                    selectedRow = 0;
                    rebuildRows();
                } else {
                    close();
                }
                return true;
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_ESCAPE:
                close();
                return true;
            default:
                return false;
        }
    }

    /** OK：主面板「弹幕设置」行→子菜单；子菜单任意行→返回主面板。 */
    private void onConfirm() {
        if (level == 0) {
            if (selectedRow == 3) { // 弹幕设置
                level = 1;
                selectedRow = 0;
                rebuildRows();
            }
            // 其余行值已在 LEFT/RIGHT 即时生效，OK 无附加动作
        } else {
            level = 0;
            selectedRow = 3;
            rebuildRows();
        }
    }

    /** 左右调整当前行值并即时应用/持久化。 */
    private void adjust(int direction) {
        Context ctx = getContext();
        if (level == 0) {
            switch (selectedRow) {
                case 0: { // 清晰度
                    int idx = indexOf(QUALITY_CYCLE, qualityQn);
                    qualityQn = QUALITY_CYCLE[(idx + direction + QUALITY_CYCLE.length) % QUALITY_CYCLE.length];
                    Prefs.setQuality(qualityQn);
                    if (listener != null) {
                        listener.onQualityChanged(qualityQn);
                    }
                    break;
                }
                case 1: { // 倍速
                    int idx = indexOfFloat(SPEED_CYCLE, speed);
                    speed = SPEED_CYCLE[(idx + direction + SPEED_CYCLE.length) % SPEED_CYCLE.length];
                    setPlaybackSpeed(ctx, speed);
                    if (listener != null) {
                        listener.onSpeedChanged(speed);
                    }
                    break;
                }
                case 2: { // 播放方式
                    autoNext = !autoNext;
                    setAutoNext(ctx, autoNext);
                    if (listener != null) {
                        listener.onPlayModeChanged(autoNext);
                    }
                    break;
                }
                case 3: // 弹幕设置：左右无值可调（OK 进入子菜单）
                    break;
                case 4: { // 线路
                    line = (line + direction + 2) % 2;
                    setLineIndex(ctx, line);
                    if (listener != null) {
                        listener.onLineChanged(line);
                    }
                    break;
                }
                case 5: { // 全屏长按【OK】效果
                    longPressOk = (longPressOk + direction + 2) % 2;
                    setLongPressOkEffect(ctx, longPressOk);
                    if (listener != null) {
                        listener.onLongPressOkChanged(longPressOk);
                    }
                    break;
                }
                default:
                    break;
            }
        } else {
            switch (selectedRow) {
                case 0: // 弹幕开关：左关右开
                    dmEnabled = direction > 0;
                    if (listener != null) {
                        listener.onDanmakuToggle(dmEnabled);
                    }
                    break;
                case 1: { // 不透明度
                    int idx = indexOfInt(OPACITY_OPTIONS, opacityPercent);
                    opacityPercent = OPACITY_OPTIONS[(idx + direction + OPACITY_OPTIONS.length) % OPACITY_OPTIONS.length];
                    Prefs.setDanmakuOpacity(opacityPercent);
                    notifyDanmakuChanged();
                    break;
                }
                case 2: // 字号
                    fontStep = clampStep(fontStep + direction, 2);
                    Prefs.setDanmakuFontStep(fontStep);
                    notifyDanmakuChanged();
                    break;
                case 3: // 显示区域
                    area = clampStep(area + direction, 2);
                    Prefs.setDanmakuDisplayArea(area);
                    notifyDanmakuChanged();
                    break;
                case 4: // 速度
                    dmSpeedStep = clampStep(dmSpeedStep + direction, 2);
                    Prefs.setDanmakuSpeedStep(dmSpeedStep);
                    notifyDanmakuChanged();
                    break;
                case 5: // 滚动弹幕
                    typeMask = setBit(typeMask, 0x1, direction > 0);
                    Prefs.setDanmakuTypeMask(typeMask);
                    notifyDanmakuChanged();
                    break;
                case 6: // 顶部弹幕
                    typeMask = setBit(typeMask, 0x2, direction > 0);
                    Prefs.setDanmakuTypeMask(typeMask);
                    notifyDanmakuChanged();
                    break;
                case 7: // 底部弹幕
                    typeMask = setBit(typeMask, 0x4, direction > 0);
                    Prefs.setDanmakuTypeMask(typeMask);
                    notifyDanmakuChanged();
                    break;
                case 8: // 彩色弹幕
                    typeMask = setBit(typeMask, 0x8, direction > 0);
                    Prefs.setDanmakuTypeMask(typeMask);
                    notifyDanmakuChanged();
                    break;
                default:
                    break;
            }
        }
        refreshRows();
    }

    private void notifyDanmakuChanged() {
        if (listener != null) {
            listener.onDanmakuSettingsChanged();
        }
    }

    // ---------------------------------------------------------------- 行构建/刷新

    private void rebuildRows() {
        Context ctx = getContext();
        rowsContainer.removeAllViews();
        java.util.Arrays.fill(rowViews, null);
        java.util.Arrays.fill(rowLabels, null);
        java.util.Arrays.fill(rowValues, null);
        java.util.Arrays.fill(rowArrows, null);

        titleView.setText(level == 0
                ? ctx.getString(R.string.player_settings_title)
                : ctx.getString(R.string.player_menu_danmaku_settings));

        String[] labels;
        if (level == 0) {
            labels = new String[]{
                    ctx.getString(R.string.player_menu_quality),
                    ctx.getString(R.string.player_speed_label),
                    ctx.getString(R.string.player_play_mode),
                    ctx.getString(R.string.player_menu_danmaku_settings),
                    ctx.getString(R.string.player_line),
                    ctx.getString(R.string.player_longpress_ok)};
        } else {
            labels = new String[]{
                    ctx.getString(R.string.player_dm_switch),
                    ctx.getString(R.string.player_dm_opacity),
                    ctx.getString(R.string.player_dm_font),
                    ctx.getString(R.string.player_dm_area),
                    ctx.getString(R.string.player_dm_speed),
                    ctx.getString(R.string.player_dm_type_scroll),
                    ctx.getString(R.string.player_dm_type_top),
                    ctx.getString(R.string.player_dm_type_bottom),
                    ctx.getString(R.string.player_dm_type_color)};
        }

        int rows = level == 0 ? MAIN_ROWS : DM_ROWS;
        for (int i = 0; i < rows; i++) {
            LinearLayout row = buildRow(ctx, labels[i]);
            rowViews[i] = row;
            rowLabels[i] = (TextView) row.getChildAt(0);
            rowValues[i] = (TextView) row.getChildAt(1);
            rowArrows[i] = (ImageView) row.getChildAt(2);
            rowsContainer.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, px(43)));
            if (i < rows - 1) {
                // 行距 11px（官方 step54 = 43 行高 + 11 间距）：用 marginEnd 无效（纵向），改用占位 view
                View gap = new View(ctx);
                gap.setLayoutParams(new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, px(11)));
                rowsContainer.addView(gap);
            }
        }
        refreshRows();
    }

    private LinearLayout buildRow(Context ctx, String label) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(px(16), 0, px(10), 0); // 官方 label@行左+16；行尾 icon 16x16@236
        row.setFocusable(false);

        TextView tv = new TextView(ctx);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.95f); // 官方 14.93px
        tv.setText(label);
        row.addView(tv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView value = new TextView(ctx);
        value.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.95f);
        value.setGravity(Gravity.END);
        row.addView(value, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        ImageView arrow = new ImageView(ctx);
        arrow.setImageResource(R.drawable.ic_player_arrow);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(px(16), px(16));
        alp.leftMargin = px(8);
        row.addView(arrow, alp);
        return row;
    }

    private void refreshRows() {
        Context ctx = getContext();
        String[] values;
        if (level == 0) {
            values = new String[]{
                    Prefs.qualityLabel(qualityQn),
                    speedLabel(speed),
                    autoNext ? ctx.getString(R.string.player_play_mode_auto)
                            : ctx.getString(R.string.player_play_mode_single),
                    "",
                    line == 0 ? ctx.getString(R.string.player_line_main)
                            : ctx.getString(R.string.player_line_backup),
                    longPressOk == 1 ? ctx.getString(R.string.player_longpress_2x)
                            : ctx.getString(R.string.player_longpress_none)};
        } else {
            values = new String[]{
                    dmEnabled ? ctx.getString(R.string.player_switch_on)
                            : ctx.getString(R.string.player_switch_off),
                    opacityPercent + "%",
                    smallMidLarge(ctx, fontStep),
                    areaLabel(ctx, area),
                    speedLabelMid(ctx, dmSpeedStep),
                    onOff(ctx, (typeMask & 0x1) != 0),
                    onOff(ctx, (typeMask & 0x2) != 0),
                    onOff(ctx, (typeMask & 0x4) != 0),
                    onOff(ctx, (typeMask & 0x8) != 0)};
        }
        int rows = level == 0 ? MAIN_ROWS : DM_ROWS;
        for (int i = 0; i < rows; i++) {
            if (rowViews[i] == null) {
                continue;
            }
            boolean sel = i == selectedRow;
            rowValues[i].setText(values[i]);
            int ink = sel ? 0xFFFFFFFF : 0x99FFFFFF;
            rowLabels[i].setTextColor(ink);
            rowValues[i].setTextColor(ink);
            rowArrows[i].setAlpha(sel ? 1f : 0.6f);
            rowViews[i].setBackground(sel ? rowFocusBg() : null);
        }
    }

    private GradientDrawable rowFocusBg;

    private GradientDrawable rowFocusBg() {
        if (rowFocusBg == null) {
            rowFocusBg = new GradientDrawable();
            rowFocusBg.setColor(0x33FFFFFF);
            rowFocusBg.setCornerRadius(px(4));
        }
        return rowFocusBg;
    }

    // ---------------------------------------------------------------- 值文案

    /** 倍速文案（0.75/1.25 保留两位小数）；PlayerActivity 菜单项复用。 */
    static String speedLabel(float v) {
        if (v == 0.75f || v == 1.25f) {
            return String.format(Locale.US, "%.2fx", v);
        }
        return String.format(Locale.US, "%.1fx", v);
    }

    private static String smallMidLarge(Context ctx, int step) {
        return step == 0 ? ctx.getString(R.string.player_dm_font_small)
                : step == 2 ? ctx.getString(R.string.player_dm_font_big)
                : ctx.getString(R.string.player_dm_font_mid);
    }

    private static String areaLabel(Context ctx, int area) {
        return area == 0 ? ctx.getString(R.string.player_dm_area_quarter)
                : area == 1 ? ctx.getString(R.string.player_dm_area_half)
                : ctx.getString(R.string.player_dm_area_full);
    }

    private static String speedLabelMid(Context ctx, int step) {
        return step == 0 ? ctx.getString(R.string.player_dm_speed_slow)
                : step == 2 ? ctx.getString(R.string.player_dm_speed_fast)
                : ctx.getString(R.string.player_dm_speed_mid);
    }

    private static String onOff(Context ctx, boolean on) {
        return on ? ctx.getString(R.string.player_switch_on) : ctx.getString(R.string.player_switch_off);
    }

    // ---------------------------------------------------------------- 工具

    /** 官方画布 px → 实际 px（Activity density 固定 240，dp=px/1.5 渲染 1:1）。 */
    private int px(float designPx) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, designPx / 1.5f,
                getResources().getDisplayMetrics()));
    }

    private static int clamp(int v, int max) {
        return Math.max(0, Math.min(max, v));
    }

    private static int clampStep(int v, int max) {
        return Math.max(0, Math.min(max, v));
    }

    private static int setBit(int mask, int bit, boolean on) {
        return on ? (mask | bit) : (mask & ~bit);
    }

    private static int indexOf(int[] arr, int v) {
        for (int i = 0; i < arr.length; i++) {
            if (arr[i] == v) {
                return i;
            }
        }
        return 0;
    }

    private static int indexOfInt(int[] arr, int v) {
        return indexOf(arr, v);
    }

    private static int indexOfFloat(float[] arr, float v) {
        for (int i = 0; i < arr.length; i++) {
            if (Math.abs(arr[i] - v) < 0.001f) {
                return i;
            }
        }
        return 2; // 默认 1.0x
    }

    // ---------------------------------------------------------------- 持久化（新增播放键，独立 SP）

    public static float getPlaybackSpeed(Context c) {
        return c.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
                .getFloat("playback_speed", 1.0f);
    }

    public static void setPlaybackSpeed(Context c, float v) {
        c.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
                .edit().putFloat("playback_speed", v).apply();
    }

    public static boolean getAutoNext(Context c) {
        return c.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
                .getBoolean("auto_next", true);
    }

    public static void setAutoNext(Context c, boolean v) {
        c.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean("auto_next", v).apply();
    }

    /** 0=主线路 1=备用线路。 */
    public static int getLineIndex(Context c) {
        return c.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
                .getInt("line_index", 0);
    }

    public static void setLineIndex(Context c, int v) {
        c.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
                .edit().putInt("line_index", v).apply();
    }

    /** 0=无 1=二倍速。 */
    public static int getLongPressOkEffect(Context c) {
        return c.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
                .getInt("longpress_ok_effect", 0);
    }

    public static void setLongPressOkEffect(Context c, int v) {
        c.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
                .edit().putInt("longpress_ok_effect", v).apply();
    }
}