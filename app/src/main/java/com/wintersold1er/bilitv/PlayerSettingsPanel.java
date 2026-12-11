package com.wintersold1er.bilitv;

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
 * 结构（P2 重构：弹幕子页迁出为官方形态全屏 overlay）：
 *  主面板（6 行，G-07 对齐官方 off_setting2 rv_first_menu + feat-autoplay 增行）：
 *     播放方式 / 弹幕设置 / 线路 / 全屏长按【OK】效果 / 自动播放 / 更多
 *     —— 清晰度/倍速官方在底栏 unite_menu_layout 五键菜单直接可调，面板不再重复；
 *     官方「更多」行 dump 无子页定义，此处按官方复刻行项（label+arrow），OK 无附加动作。
 *     「自动播放」为官方无、按用户需求新增的行（默认开；关=进播放器准备首帧不自动
 *     起播），存 Prefs "autoplay"（非本类独立 SP），LEFT/RIGHT 切换即时持久化。
 *
 *  「弹幕设置」行 OK → {@link Listener#onOpenDanmakuSettings()}：由 PlayerActivity 打开
 *  官方形态全屏 overlay（左侧 334.93dp #141414 面板 + 分组 + 勾选标记，
 *  dialog_danmaku_settings.xml）。原 level-1 九行弹幕子菜单（开关/不透明度/字号/区域/速度/
 *  滚动/顶部/底部/彩色）已移除——其全部能力由 overlay 等价承载（Prefs 键不变），
 *  避免同能力双入口与死代码。
 *
 *  按键（PlayerActivity.onKeyDown 在 isOpen() 时路由，修复旧版 OK/DOWN/MENU 唤不出口碑问题）：
 *  UP/DOWN 选行 · LEFT/RIGHT 改值 · OK 确认（弹幕设置行→开 overlay / 其余无附加动作）·
 *  BACK 关闭 · MENU 关闭。overlay 打开期间按键由 PlayerActivity dmSettingsOpen 分支接管
 *  （模态吞键），关闭后回到本面板「弹幕设置」行（selectedRow=1）。
 *
 *  持久化：播放键（倍速/播放方式/线路/长按OK效果）存独立 SP「player_settings」；
 *  弹幕各项复用 Prefs（dm_opacity/dm_font_step/dm_area/dm_speed_step/dm_type_mask，
 *  由 overlay 直接读写，本面板不再触碰）。
 */
public class PlayerSettingsPanel extends FrameLayout {

    /** 值变更回调（PlayerActivity 实现：应用/持久化/重启播放流等）。 */
    public interface Listener {
        void onPlayModeChanged(boolean autoNext);
        void onLineChanged(int line);
        void onLongPressOkChanged(int effect);
        /** 「弹幕设置」行 OK：打开官方形态弹幕设置 overlay（PlayerActivity 接管）。 */
        void onOpenDanmakuSettings();
        /** feat-autoplay：「自动播放」行 LEFT/RIGHT 切换（已持久化 Prefs，即时提示）。 */
        void onAutoplayChanged(boolean on);
    }

    private static final String SP_NAME = "player_settings";

    /**
     * G-07：官方 off_setting2 一级菜单 5 行（播放方式/弹幕设置/线路/全屏长按/更多）。
     * feat-autoplay：+1 行「自动播放」（插在「更多」前保持官方尾行形态）= 6 行。
     * 官方无此行——本复刻按用户需求新增（默认开；关=进播放器不自动起播）。
     */
    private static final int MAIN_ROWS = 6;

    /** feat-autoplay：「自动播放」行索引（G-07 行序 + 新行插入位）。 */
    private static final int ROW_AUTOPLAY = 4;

    private final Listener listener;
    private final SharedPreferences sp;

    private boolean open;
    private int selectedRow;

    private TextView titleView;
    private LinearLayout rowsContainer;
    private final LinearLayout[] rowViews = new LinearLayout[MAIN_ROWS];
    private final TextView[] rowLabels = new TextView[MAIN_ROWS];
    private final TextView[] rowValues = new TextView[MAIN_ROWS];
    private final ImageView[] rowArrows = new ImageView[MAIN_ROWS];

    // 当前值（打开面板时从持久化加载）
    private boolean autoNext;
    private int line;          // 0=主线路 1=备用线路
    private int longPressOk;   // 0=一键三连 1=二倍速
    private boolean autoplay;  // feat-autoplay：自动播放（Prefs "autoplay"，默认开）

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

    /** 打开面板：加载持久化值 → 显示并选中首行。 */
    public void open() {
        loadValues();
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
        selectedRow = 0;
        setVisibility(GONE);
        android.util.Log.i("PlayerSettings", "settings panel close");
    }

    /**
     * 弹幕设置 overlay 关闭后回退焦点：选中「弹幕设置」行（index 1，与既有 level-1
     * 返回主面板落回来源行的约定一致）并刷新高亮。仅设置选中态——overlay 打开期间
     * 面板保持 open（仅视图 GONE），关闭时由 PlayerActivity 恢复 VISIBLE 并调本方法。
     */
    public void focusDanmakuSettingsRow() {
        if (!open) {
            return;
        }
        selectedRow = 1;
        refreshRows();
    }

    // ---------------------------------------------------------------- 持久化加载

    private void loadValues() {
        autoNext = getAutoNext(getContext());
        line = getLineIndex(getContext());
        longPressOk = getLongPressOkEffect(getContext());
        autoplay = Prefs.getAutoplay(); // feat-autoplay：存 Prefs（bilitv_prefs "autoplay"）
        selectedRow = 0;
    }

    // ---------------------------------------------------------------- 按键路由

    /**
     * 按键路由（PlayerActivity 在面板打开时调用）。返回 true 表示已消费。
     * UP/DOWN=选行；LEFT/RIGHT=调整；OK=确认（弹幕设置行→开 overlay）；BACK/MENU=关闭。
     */
    public boolean onPanelKeyDown(int keyCode) {
        if (!open) {
            return false;
        }
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP:
                selectedRow = (selectedRow + MAIN_ROWS - 1) % MAIN_ROWS;
                refreshRows();
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                selectedRow = (selectedRow + 1) % MAIN_ROWS;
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
                close();
                return true;
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_ESCAPE:
                close();
                return true;
            default:
                return false;
        }
    }

    /** OK：「弹幕设置」行→请求打开弹幕设置 overlay；其余行值已在 LEFT/RIGHT 即时生效，无附加动作。 */
    private void onConfirm() {
        // G-07 行序：播放方式0/弹幕设置1/线路2/全屏长按3/自动播放4(feat-autoplay)/更多5
        if (selectedRow == 1) {
            if (listener != null) {
                listener.onOpenDanmakuSettings();
            }
        }
    }

    /** 左右调整当前行值并即时应用/持久化（弹幕项已迁出至 overlay，此处仅播放键）。 */
    private void adjust(int direction) {
        Context ctx = getContext();
        switch (selectedRow) {
            case 0: { // 播放方式
                autoNext = !autoNext;
                setAutoNext(ctx, autoNext);
                if (listener != null) {
                    listener.onPlayModeChanged(autoNext);
                }
                break;
            }
            case 1: // 弹幕设置：无值可调（OK 打开 overlay）
                break;
            case 2: { // 线路
                line = (line + direction + 2) % 2;
                setLineIndex(ctx, line);
                if (listener != null) {
                    listener.onLineChanged(line);
                }
                break;
            }
            case 3: { // 全屏长按【OK】效果
                longPressOk = (longPressOk + direction + 2) % 2;
                setLongPressOkEffect(ctx, longPressOk);
                if (listener != null) {
                    listener.onLongPressOkChanged(longPressOk);
                }
                break;
            }
            case ROW_AUTOPLAY: { // feat-autoplay：自动播放 开/关（布尔行，左右同效切换）
                autoplay = !autoplay;
                Prefs.setAutoplay(autoplay); // 即时持久化——下次进播放器即生效，无需重启
                if (listener != null) {
                    listener.onAutoplayChanged(autoplay);
                }
                break;
            }
            case 5: // 更多：官方 dump 无子页定义，无值可调（OK 亦无附加动作）
                break;
            default:
                break;
        }
        refreshRows();
    }

    // ---------------------------------------------------------------- 行构建/刷新

    private void rebuildRows() {
        Context ctx = getContext();
        rowsContainer.removeAllViews();
        java.util.Arrays.fill(rowViews, null);
        java.util.Arrays.fill(rowLabels, null);
        java.util.Arrays.fill(rowValues, null);
        java.util.Arrays.fill(rowArrows, null);

        titleView.setText(ctx.getString(R.string.player_settings_title));

        // G-07：官方 off_setting2 行序 播放方式→弹幕设置→线路→全屏长按【OK】效果→更多；
        // feat-autoplay：「自动播放」插在「更多」前（官方尾行形态保持）
        String[] labels = new String[]{
                ctx.getString(R.string.player_play_mode),
                ctx.getString(R.string.player_menu_danmaku_settings),
                ctx.getString(R.string.player_line),
                ctx.getString(R.string.player_longpress_ok),
                ctx.getString(R.string.player_autoplay),
                ctx.getString(R.string.player_settings_more)};

        for (int i = 0; i < MAIN_ROWS; i++) {
            LinearLayout row = buildRow(ctx, labels[i]);
            rowViews[i] = row;
            rowLabels[i] = (TextView) row.getChildAt(0);
            rowValues[i] = (TextView) row.getChildAt(1);
            rowArrows[i] = (ImageView) row.getChildAt(2);
            rowsContainer.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, px(43)));
            if (i < MAIN_ROWS - 1) {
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
        row.setPadding(px(16), 0, px(16), 0); // 官方 label@行左+16；行尾 icon 16x16@236 → 距行右 16（off_setting2 实测）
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
        // G-07 官方空态：弹幕设置/更多行无值（仅行尾 icon）；全屏长按默认二倍速；
        // feat-autoplay：自动播放行显式当前值（开/关，复用官方 player_switch_on/off 文案）
        String[] values = new String[]{
                autoNext ? ctx.getString(R.string.player_play_mode_auto)
                        : ctx.getString(R.string.player_play_mode_single),
                "",
                line == 0 ? ctx.getString(R.string.player_line_main)
                        : ctx.getString(R.string.player_line_backup),
                longPressOk == 1 ? ctx.getString(R.string.player_longpress_2x)
                        : ctx.getString(R.string.player_fix_longpress_ok_triple),
                autoplay ? ctx.getString(R.string.player_switch_on)
                        : ctx.getString(R.string.player_switch_off),
                ""};
        for (int i = 0; i < MAIN_ROWS; i++) {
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

    // ---------------------------------------------------------------- 工具

    /** 官方画布 px → 实际 px（Activity density 固定 240，dp=px/1.5 渲染 1:1）。 */
    private int px(float designPx) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, designPx / 1.5f,
                getResources().getDisplayMetrics()));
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

    /** 0=一键三连（FAIL#8：原显示「无」，实际长按触发一键三连）1=二倍速；默认 1（G-07：官方 off_setting2 该行默认值「二倍速」）。存储值仍为 0/1，无迁移。 */
    public static int getLongPressOkEffect(Context c) {
        return c.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
                .getInt("longpress_ok_effect", 1);
    }

    public static void setLongPressOkEffect(Context c, int v) {
        c.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
                .edit().putInt("longpress_ok_effect", v).apply();
    }
}