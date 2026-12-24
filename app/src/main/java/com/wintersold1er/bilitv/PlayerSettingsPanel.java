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
 *  主面板（5 行，G-07 对齐官方 off_setting2 rv_first_menu）：
 *     播放方式 / 弹幕设置 / 线路 / 全屏长按【OK】效果 / 更多
 *     —— 清晰度/倍速官方在底栏 unite_menu_layout 五键菜单直接可调，面板不再重复；
 *     「更多」行 OK → 打开官方 type=9「更多」二级面板（TRI-04/TRI-34，见下）。
 *
 *  「更多」二级面板（官方 menu_v2_default.json type=9 button 组，v159 序
 *  906 进度显示 / 901 弹幕开关 / 902 视频信息 / 903 问题反馈 / 907 跳过片头片尾 /
 *  908 镜像播放 / 910 音量均衡 / 911 在线人数显示；非 v159 页序略有差异，
 *  取 v159 序为唯一口径）：
 *  本仓库展示有真实数据/渲染能力落地的 6 项（907 仅 clip 可用时展示），
 *  保持官方相对序：
 *     906 进度显示（开关 → PlayerActivity.applyProgressDisplay，Prefs 持久化）
 *     901 弹幕开关（第二位；开关 → Listener.onMoreDanmakuChanged →
 *         PlayerActivity.setDanmakuEnabled，行值 player_menu_dm_state_on/off，
 *         当前态由 Activity 在 open 前 setDanmakuVisible 同步，不读 Prefs 缺省）
 *     902 视频信息（OK → Listener.onOpenVideoInfo，复用顶栏真实字段浮层）
 *     903 问题反馈（OK → Listener.onOpenFeedback：暂停播放后开
 *         HelpFeedbackActivity，官方 MoreMenuData$b.V() 跳 /faq 后暂停）
 *     908 镜像播放（开关 → PlayerView scaleX 翻转，Prefs 持久化）
 *     911 在线人数显示（开关 → 顶栏/直播人气行显隐，Prefs 持久化）
 *  缺口登记（不展示、不造假入口）：910 音量均衡——ExoPlayer 栈无均衡器
 *  能力（官方 49 组 490/491/492 同缺）；907 跳过片头片尾仅 clip 可用时
 *  展示（见 setClipAvailable）。BACK 返回主面板
 *  并回焦「更多」行（selectedRow=4）；MENU/ESCAPE 直接关闭整面板。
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
 *  「更多」二级面板 906/908/911 复用 Prefs（progress_display/mirror_playback/
 *  people_num_display，官方 911 键名同源）；901 弹幕开关不落盘于面板，
 *  由 Activity setDanmakuEnabled 按 5205 记忆收口；弹幕各项复用 Prefs
 *  （dm_opacity/dm_font_step/dm_area/dm_speed_step/dm_type_mask，由 overlay
 *  直接读写，本面板不再触碰）。
 */
public class PlayerSettingsPanel extends FrameLayout {

    /**
     * 官方 25 播放方式三态（menu_v2_default.json：2501 自动连播 / 2503 单集循环；
     * 第三态「单集」=播完停住，对应官方 getModeResId mode 1 播完暂停口径）。
     * 循环序：自动连播 → 单集循环 → 单集 → 自动连播（LEFT 反向）。
     *
     * <p>缺口登记（未实现，不臆造）：官方 {@code PlayerUtils.getModeResId}
     * mode 4 = 列表循环（{@code next_loop}）本实现未实现——三态步进
     * （{@link #nextPlayMode(int, int)}）、行值（{@link #rowValueRes(int, int, int)}）
     * 与播完分流（{@link #endedAction(int, boolean)}）均只覆盖上述三态，
     * mode 4 不进入循环、不映射任何 MODE_*、播完不按列表循环处理。
     */
    public static final int MODE_AUTO = 0;    // 2501 自动连播：播完切下一集
    public static final int MODE_LOOP = 1;    // 2503 单集循环：播完 seek(0) 重播本集
    public static final int MODE_SINGLE = 2;  // 单集：播完停住

    /** 值变更回调（PlayerActivity 实现：应用/持久化/重启播放流等）。 */
    public interface Listener {
        void onPlayModeChanged(boolean autoNext);
        /** 播放方式三态变更（TRI-08；onPlayModeChanged 同步以 boolean 兼容旧提示路径）。 */
        default void onPlayModeSelected(int mode) {
            onPlayModeChanged(mode == MODE_AUTO);
        }
        void onLineChanged(int line);
        void onLongPressOkChanged(int effect);
        /** 「弹幕设置」行 OK：打开官方形态弹幕设置 overlay（PlayerActivity 接管）。 */
        void onOpenDanmakuSettings();
        /** 「更多」二级面板 906：进度显示开关变更（PlayerActivity 即时应用显隐）。 */
        default void onMoreProgressChanged(boolean show) {
        }
        /** 「更多」二级面板 901：弹幕开关变更（on 为翻转后的目标态，
         *  PlayerActivity 调 setDanmakuEnabled(on)；面板不写 Prefs，5205
         *  记忆持久化由 setDanmakuEnabled 收口）。 */
        default void onMoreDanmakuChanged(boolean on) {
        }
        /** 「更多」二级面板 911：在线人数显示开关变更（PlayerActivity 即时应用显隐）。 */
        default void onMoreOnlineChanged(boolean show) {
        }
        /** 「更多」二级面板 908：镜像播放开关变更（PlayerActivity 即时翻转渲染层）。 */
        default void onMoreMirrorChanged(boolean on) {
        }
        /** 「更多」二级面板 902：打开视频信息浮层（PlayerActivity 复用真实字段）。 */
        default void onOpenVideoInfo() {
        }
        /** 「更多」二级面板 903：暂停播放后打开问题反馈页（PlayerActivity
         *  startActivity HelpFeedbackActivity，官方 /faq + 随后暂停语义）。 */
        default void onOpenFeedback() {
        }
        /** 「更多」行 OK、进二级面板 rebuildRows 前同步当前值：Activity 以其
         *  运行时 danmakuEnabled 回填 901 态（overlay 期间总开关已翻转
         *  Activity 态而面板 danmakuOn 陈旧，进「更多」前须同步，否则
         *  refreshRows 渲染陈旧值、首次切换无响应）。幂等。 */
        default void onBeforeOpenMore() {
        }
    }

    private static final String SP_NAME = "player_settings";

    /** G-07：官方 off_setting2 一级菜单 5 行（播放方式/弹幕设置/线路/全屏长按/更多）。 */
    private static final int MAIN_ROWS = 5;

    /** 官方一级菜单行序（G-07）：播放方式/弹幕设置/线路/全屏长按【OK】效果/更多。 */
    private static final int[] ROW_LABEL_RES = new int[]{
            R.string.player_play_mode,
            R.string.player_menu_danmaku_settings,
            R.string.player_line,
            R.string.player_longpress_ok,
            R.string.player_settings_more};

    // 「更多」二级面板（官方 type=9 button 组 v159 序 906/901/902/903/907/908/910/911）：
    // 落地 906/901/902/903/908/911 + 907（仅 clip 可用时展示，见 setClipAvailable）；
    // 910 音量均衡无能力不展示。907 门控镜像官方：仅 currentClip 非空且服务端
    // switch 开且 clip_list_info 非空时展示（ClipSkipLogic.isAvailable）。
    /** 官方 906 进度显示。 */
    static final int MORE_PROGRESS = 906;
    /** 官方 901 弹幕开关（906 之后第二位；仅翻转 isDanmakuVisible，无服务端调用）。 */
    static final int MORE_DANMAKU = 901;
    /** 官方 902 视频信息。 */
    static final int MORE_VIDEO_INFO = 902;
    /** 官方 903 问题反馈。 */
    static final int MORE_FEEDBACK = 903;
    /** 官方 907 跳过片头片尾（clip 可用时插在 903 与 908 之间）。 */
    static final int MORE_SKIP = 907;
    /** 官方 908 镜像播放。 */
    static final int MORE_MIRROR = 908;
    /** 官方 911 在线人数显示。 */
    static final int MORE_ONLINE = 911;

    /** 全部落地行 id（官方相对序，含 907；901 在 906 之后第二位）；实际展示经 clipAvailable 过滤。 */
    private static final int[] ALL_MORE_ROW_IDS = new int[]{
            MORE_PROGRESS, MORE_DANMAKU, MORE_VIDEO_INFO, MORE_FEEDBACK, MORE_SKIP, MORE_MIRROR, MORE_ONLINE};

    /** 全部落地行 label 资源 ID（与 ALL_MORE_ROW_IDS 同序）。 */
    private static final int[] ALL_MORE_ROW_LABEL_RES = new int[]{
            R.string.player_more_progress_display,
            R.string.player_more_danmaku_switch,
            R.string.player_more_video_info,
            R.string.player_more_feedback,
            R.string.player_more_skip_titles_endings,
            R.string.player_more_mirror,
            R.string.player_more_online_display};

    private final Listener listener;
    private final SharedPreferences sp;

    private boolean open;
    private int selectedRow;
    /** 「更多」二级面板是否打开（主面板与二级面板共用 rowsContainer 重建行）。 */
    private boolean moreOpen;
    private int moreSelectedRow;

    private TextView titleView;
    private LinearLayout rowsContainer;
    private final LinearLayout[] rowViews = new LinearLayout[Math.max(MAIN_ROWS, ALL_MORE_ROW_IDS.length)];
    private final TextView[] rowLabels = new TextView[Math.max(MAIN_ROWS, ALL_MORE_ROW_IDS.length)];
    private final TextView[] rowValues = new TextView[Math.max(MAIN_ROWS, ALL_MORE_ROW_IDS.length)];
    private final ImageView[] rowArrows = new ImageView[Math.max(MAIN_ROWS, ALL_MORE_ROW_IDS.length)];

    // 当前值（打开面板时从持久化加载）
    private int playMode = MODE_AUTO; // 官方 25：0=自动连播 1=单集循环 2=单集
    private int line;          // 0=主线路 1..N-1=备用线路（N=lineCount）
    /** 当前内容线路总数（PlayerActivity 在 open() 前 setLineCount 回填；缺省 2 保旧二值行为；0=未知哨兵）。 */
    private int lineCount = 2;
    private int longPressOk;   // 0=一键三连 1=二倍速
    // 「更多」二级面板当前值（打开二级面板时从 Prefs 加载）
    private boolean progressShow = true;  // 官方 906，默认开
    private boolean onlineShow = true;    // 官方 911，默认开
    private boolean mirrorOn;             // 官方 908，默认关
    private boolean skipOn = true;        // 官方 907，默认开（Prefs skip_titles_endings）
    /** 官方 901 弹幕开关当前态（Activity 经 setDanmakuVisible 同步；未知/初始默认开，
     *  loadValues 不以 Prefs 缺省覆盖——弹幕态以 Activity 运行时状态为准）。 */
    private boolean danmakuOn = true;
    /** 当前内容 clip 是否可用（PlayerActivity 经 setClipAvailable 回填；907 行显隐门控）。 */
    private boolean clipAvailable;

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
     * 回填当前内容线路总数。&lt;=0 = 线路数未知（直播未取流）：置 0 哨兵且
     * <b>不钳制、不改 line</b>——持久化 line_index 保持原值，步进在 adjust
     * 处禁用（不落盘、不回调）。&gt;0 时按 wrap 归一当前 line 并刷新行值。
     */
    public void setLineCount(int count) {
        if (count <= 0) {
            lineCount = 0;
            return;
        }
        lineCount = count;
        line = loadLineValue(line, lineCount);
        if (open) {
            refreshRows();
        }
    }

    public int getLineCount() {
        return lineCount;
    }

    /**
     * 回填 901 弹幕开关当前态（PlayerActivity 在 open() 前调用，传入其
     * 运行时 danmakuEnabled；loadValues 不读 Prefs 缺省覆盖本值）。未同步
     * 时 danmakuOn 保持初始默认开。
     */
    public void setDanmakuVisible(boolean visible) {
        danmakuOn = visible;
    }

    /** 901 弹幕开关当前态（单测/诊断用）。 */
    public boolean isDanmakuOn() {
        return danmakuOn;
    }

    /**
     * 回填当前内容 clip 可用性（PlayerActivity clip 拉取落地/复位时调用）：
     * 仅二级面板打开时行集变化，须重建行（907 插拔改变行数与索引）；主面板
     * 打开或关闭时仅记录，打开二级面板时按最新门控构建。重建前记录当前选中
     * rowId，重建后按 id 重新定位；id 已消失（如选中 907 后 clip 复位）则
     * 钳制到相邻行（见 {@link #restoreMoreSelection}）。
     */
    public void setClipAvailable(boolean available) {
        if (clipAvailable == available) {
            return;
        }
        int[] oldIds = currentMoreRowIds();
        int oldIndex = moreSelectedRow;
        clipAvailable = available;
        if (open && moreOpen) {
            moreSelectedRow = restoreMoreSelection(oldIds, oldIndex, currentMoreRowIds());
            rebuildRows();
        }
    }

    /**
     * 907 插拔重建后焦点定位（纯逻辑）：新行集仍含旧选中 rowId 时落到该 id
     * 的新索引（907 插入/移除只平移索引，不得把焦点错位到另一行）；id 已消失
     * 时钳制到相邻行——优先同索引行（id 消失后顺位顶替的相邻行），越界取末行；
     * 旧索引非法或新行集为空时落 0。
     */
    static int restoreMoreSelection(int[] oldIds, int oldIndex, int[] newIds) {
        if (newIds == null || newIds.length == 0
                || oldIds == null || oldIndex < 0 || oldIndex >= oldIds.length) {
            return 0;
        }
        int id = oldIds[oldIndex];
        for (int i = 0; i < newIds.length; i++) {
            if (newIds[i] == id) {
                return i;
            }
        }
        return Math.min(oldIndex, newIds.length - 1);
    }

    /** 当前实际展示的「更多」行 id（clipAvailable=false 时排除 907）。 */
    private int[] currentMoreRowIds() {
        return moreRowIds(clipAvailable);
    }

    private int[] currentMoreRowLabelRes() {
        return moreRowLabelRes(clipAvailable);
    }

    /** 打开面板：加载持久化值 → 显示并选中首行（恒从主面板打开）。 */
    public void open() {
        loadValues();
        moreOpen = false;
        moreSelectedRow = 0;
        open = true;
        setVisibility(VISIBLE);
        rebuildRows();
        android.util.Log.i("PlayerSettings", "settings panel open");
    }

    /** 关闭面板（主面板与「更多」二级面板共用：BACK 在二级面板先逐层回主面板）。 */
    public void close() {
        if (!open) {
            return;
        }
        open = false;
        moreOpen = false;
        moreSelectedRow = 0;
        selectedRow = 0;
        setVisibility(GONE);
        android.util.Log.i("PlayerSettings", "settings panel close");
    }

    /** 「更多」二级面板是否打开（单测/PlayerActivity 诊断用）。 */
    public boolean isMoreOpen() {
        return open && moreOpen;
    }

    /**
     * 903 问题反馈返回后重开设置面板并回焦「更多」行（主面板 selectedRow=4，
     * 与二级面板 BACK 逐层返回回焦「更多」行的口径一致）：open() 重置到
     * 首行后仅把选中态抬到「更多」行并重建行高亮。控制条保持可见（设置
     * 面板为控制条子层，BACK 逐层关闭语义不变）。
     */
    public void restoreAtMoreRow() {
        open();
        selectedRow = 4;
        rebuildRows();
        android.util.Log.i("PlayerSettings", "settings panel restored at more row (903 return)");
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
        playMode = getPlayMode(getContext());
        // 线路数未知（lineCount<=0）时原样保留持久化值——打开面板不得把
        // 未取流前的持久化 line_index 钳成 0（reviewer-11 #4）。
        line = loadLineValue(getLineIndex(getContext()), lineCount);
        longPressOk = getLongPressOkEffect(getContext());
        progressShow = Prefs.getProgressDisplay();
        onlineShow = Prefs.getOnlineDisplay();
        mirrorOn = Prefs.getMirrorPlayback();
        skipOn = Prefs.getSkipTitlesAndEndings();
        // 901 弹幕态不从 Prefs 读：以 Activity 经 setDanmakuVisible 同步的
        // 运行时态为准（未同步时保持默认开），避免 Prefs 缺省掩盖真实状态。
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
        if (moreOpen) {
            return onMoreKeyDown(keyCode);
        }
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP:
                selectedRow = moveSelection(selectedRow, keyCode);
                refreshRows();
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                selectedRow = moveSelection(selectedRow, keyCode);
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

    /** OK：「弹幕设置」行→请求打开弹幕设置 overlay；「更多」行→打开二级面板；其余行值已在 LEFT/RIGHT 即时生效。 */
    private void onConfirm() {
        // G-07 行序：播放方式0/弹幕设置1/线路2/全屏长按3/更多4
        if (selectedRow == 1) {
            if (listener != null) {
                listener.onOpenDanmakuSettings();
            }
        } else if (selectedRow == 4) {
            // TRI-34：打开官方 type=9「更多」二级面板，首行（906）默认焦点。
            // 进二级面板前先同步 901 弹幕态：弹幕设置 overlay 期间总开关
            // 已翻转 Activity.danmakuEnabled 而本面板 danmakuOn 陈旧，
            // rebuildRows/refreshRows 须渲染同步后的当前态（D1 修复）。
            if (listener != null) {
                listener.onBeforeOpenMore();
            }
            moreOpen = true;
            moreSelectedRow = 0;
            rebuildRows();
        }
    }

    /** 「更多」二级面板按键：UP/DOWN 环形选行；LEFT/RIGHT 与 OK 均切换开关（902 OK 开浮层）；BACK 回主面板并回焦「更多」行。 */
    private boolean onMoreKeyDown(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP:
                moreSelectedRow = nextMoreSelection(moreSelectedRow, keyCode,
                        currentMoreRowIds().length);
                refreshRows();
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                moreSelectedRow = nextMoreSelection(moreSelectedRow, keyCode,
                        currentMoreRowIds().length);
                refreshRows();
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                toggleMoreRow(-1);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                toggleMoreRow(1);
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                confirmMoreRow();
                return true;
            case KeyEvent.KEYCODE_BACK:
                // 逐层返回：回主面板并回焦「更多」行（TRI-34 焦点链）。
                moreOpen = false;
                selectedRow = 4;
                rebuildRows();
                return true;
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_ESCAPE:
                close();
                return true;
            default:
                return false;
        }
    }

    /** 二级面板 OK：902 视频信息→浮层；903 问题反馈→外部反馈页（暂停后跳转）；
     *  开关行→切换（与 LEFT/RIGHT 同源）。903/902 无开关：LEFT/RIGHT 经
     *  toggleMoreState 默认原样返回，不写盘不回调。 */
    private void confirmMoreRow() {
        int[] rowIds = currentMoreRowIds();
        if (moreSelectedRow < 0 || moreSelectedRow >= rowIds.length) {
            return;
        }
        int id = rowIds[moreSelectedRow];
        if (id == MORE_VIDEO_INFO) {
            if (listener != null) {
                listener.onOpenVideoInfo();
            }
            return;
        }
        if (id == MORE_FEEDBACK) {
            if (listener != null) {
                listener.onOpenFeedback();
            }
            return;
        }
        toggleMoreRow(1);
    }

    /** 切换当前二级面板行（方向不影响布尔开关：LEFT/RIGHT 均翻转，与主面板 LEFT 反向语义区分——官方 button 为开关型）。
     *  持久化与回调只针对实际翻转的槽位（906→Prefs.setProgressDisplay、
     *  908→setMirrorPlayback、911→setOnlineDisplay、907→setSkipTitlesAndEndings、
     *  901→Listener.onMoreDanmakuChanged（不写 Prefs，Activity 的
     *  setDanmakuEnabled 收口 5205 记忆）），902/903 无开关不写不回调。 */
    private void toggleMoreRow(int direction) {
        int[] rowIds = currentMoreRowIds();
        if (moreSelectedRow < 0 || moreSelectedRow >= rowIds.length) {
            return;
        }
        boolean[] next = toggleMoreState(rowIds[moreSelectedRow],
                progressShow, mirrorOn, onlineShow, skipOn, danmakuOn);
        if (next[0] != progressShow) {
            progressShow = next[0];
            Prefs.setProgressDisplay(progressShow);
            if (listener != null) {
                listener.onMoreProgressChanged(progressShow);
            }
        }
        if (next[1] != mirrorOn) {
            mirrorOn = next[1];
            Prefs.setMirrorPlayback(mirrorOn);
            if (listener != null) {
                listener.onMoreMirrorChanged(mirrorOn);
            }
        }
        if (next[2] != onlineShow) {
            onlineShow = next[2];
            Prefs.setOnlineDisplay(onlineShow);
            if (listener != null) {
                listener.onMoreOnlineChanged(onlineShow);
            }
        }
        if (next[3] != skipOn) {
            skipOn = next[3];
            Prefs.setSkipTitlesAndEndings(skipOn);
        }
        if (next[4] != danmakuOn) {
            danmakuOn = next[4];
            if (listener != null) {
                listener.onMoreDanmakuChanged(danmakuOn);
            }
        }
        refreshRows();
    }

    /** 纯逻辑（JVM 单测）：「更多」切换状态转移，返回 {progressShow, mirrorOn,
     *  onlineShow, skipOn} 新四元组——仅命中行翻转、其余原样；902 视频信息与 903
     *  问题反馈无开关原样返回。901 弹幕槽默认开（与 danmakuOn 初始值一致）。
     *  toggleMoreRow 据变化槽位写 Prefs 并回调，loadValues 打开时从 Prefs
     *  读回前四槽位，901 槽由 Activity 同步。 */
    static boolean[] toggleMoreState(int rowId, boolean progressShow, boolean mirrorOn,
                                     boolean onlineShow, boolean skipOn) {
        return toggleMoreState(rowId, progressShow, mirrorOn, onlineShow, skipOn, true);
    }

    /** 五槽位版（901 弹幕槽）：仅命中行翻转、其余原样；902/903 及未知行原样。 */
    static boolean[] toggleMoreState(int rowId, boolean progressShow, boolean mirrorOn,
                                     boolean onlineShow, boolean skipOn, boolean danmakuOn) {
        switch (rowId) {
            case MORE_PROGRESS:
                return new boolean[]{!progressShow, mirrorOn, onlineShow, skipOn, danmakuOn};
            case MORE_DANMAKU:
                return new boolean[]{progressShow, mirrorOn, onlineShow, skipOn, !danmakuOn};
            case MORE_MIRROR:
                return new boolean[]{progressShow, !mirrorOn, onlineShow, skipOn, danmakuOn};
            case MORE_ONLINE:
                return new boolean[]{progressShow, mirrorOn, !onlineShow, skipOn, danmakuOn};
            case MORE_SKIP:
                return new boolean[]{progressShow, mirrorOn, onlineShow, !skipOn, danmakuOn};
            default: // 902 视频信息 / 903 问题反馈（及未知行）：无开关状态
                return new boolean[]{progressShow, mirrorOn, onlineShow, skipOn, danmakuOn};
        }
    }

    /** 左右调整当前行值并即时应用/持久化（弹幕项已迁出至 overlay，此处仅播放键）。 */
    private void adjust(int direction) {
        Context ctx = getContext();
        switch (selectedRow) {
            case 0: { // 播放方式（官方 25 三态：自动连播/单集循环/单集；LEFT 反向）
                playMode = nextPlayMode(playMode, direction);
                setPlayMode(ctx, playMode);
                if (listener != null) {
                    listener.onPlayModeSelected(playMode);
                }
                break;
            }
            case 1: // 弹幕设置：无值可调（OK 打开 overlay）
                break;
            case 2: { // 线路（N 线路按方向步进 wrap，与底栏「线路」一级入口同源）
                // 线路数未知（直播未取流，lineCount<=0）：禁用步进，不落盘不回调。
                if (!lineRowSteppable(lineCount)) {
                    break;
                }
                line = nextLineIndex(line, lineCount, direction);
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
            case 4: // 更多：无值可调（OK 打开官方 type=9 二级面板，TRI-34）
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

        int[] labelRes = moreOpen ? currentMoreRowLabelRes() : ROW_LABEL_RES;
        int count = moreOpen ? currentMoreRowIds().length : MAIN_ROWS;
        titleView.setText(ctx.getString(
                moreOpen ? R.string.player_settings_more : R.string.player_settings_title));

        for (int i = 0; i < count; i++) {
            LinearLayout row = buildRow(ctx, ctx.getString(labelRes[i]));
            rowViews[i] = row;
            rowLabels[i] = (TextView) row.getChildAt(0);
            rowValues[i] = (TextView) row.getChildAt(1);
            rowArrows[i] = (ImageView) row.getChildAt(2);
            rowsContainer.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, px(43)));
            if (i < count - 1) {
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
        if (moreOpen) {
            int[] rowIds = currentMoreRowIds();
            int[] valueRes = moreRowValueRes(progressShow, onlineShow, mirrorOn, skipOn, danmakuOn, clipAvailable);
            for (int i = 0; i < rowIds.length; i++) {
                if (rowViews[i] == null) {
                    continue;
                }
                boolean sel = i == moreSelectedRow;
                rowValues[i].setText(valueRes[i] == 0 ? "" : ctx.getString(valueRes[i]));
                int ink = sel ? 0xFFFFFFFF : 0x99FFFFFF;
                rowLabels[i].setTextColor(ink);
                rowValues[i].setTextColor(ink);
                rowArrows[i].setAlpha(sel ? 1f : 0.6f);
                rowViews[i].setBackground(sel ? rowFocusBg() : null);
            }
            return;
        }
        // G-07 官方空态：弹幕设置/更多行无值（仅行尾 icon）；全屏长按默认二倍速
        int[] valueRes = rowValueRes(playMode, line, longPressOk);
        String[] values = new String[MAIN_ROWS];
        for (int i = 0; i < MAIN_ROWS; i++) {
            values[i] = valueRes[i] == 0 ? "" : ctx.getString(valueRes[i]);
        }
        // 线路行（index 2）按官方命名：0 主线路、i 备用线路+i（1-based）；
        // 备用线路带序号须走格式化资源（rowValueRes 仅二值资源，故此处覆盖）。
        if (MAIN_ROWS > 2) {
            values[2] = lineValueText(ctx, line);
        }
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

    /** 一级菜单行数（供单测校验官方 5 行结构）。 */
    static int mainRowCount() {
        return MAIN_ROWS;
    }

    /** 一级菜单各行 label 资源 ID（行序 = 官方 off_setting2）。 */
    static int[] mainRowLabelRes() {
        return ROW_LABEL_RES.clone();
    }

    /** 「更多」二级面板行数（clipAvailable=false 时 6 项，true 时含 907 共 7 项）。 */
    static int moreRowCount(boolean clipAvailable) {
        return moreRowIds(clipAvailable).length;
    }

    /** 无门控行数（=clipAvailable=false，兼容旧调用）。 */
    static int moreRowCount() {
        return moreRowCount(false);
    }

    /** 「更多」二级面板行 id（官方 type=9 v159 相对序 906/901/902/903/907/908/911，
     *  910 不落；clipAvailable=false 时排除 907）。 */
    static int[] moreRowIds(boolean clipAvailable) {
        if (clipAvailable) {
            return ALL_MORE_ROW_IDS.clone();
        }
        int[] out = new int[ALL_MORE_ROW_IDS.length - 1];
        int j = 0;
        for (int id : ALL_MORE_ROW_IDS) {
            if (id != MORE_SKIP) {
                out[j++] = id;
            }
        }
        return out;
    }

    /** 无门控行 id（=clipAvailable=false，兼容旧调用）。 */
    static int[] moreRowIds() {
        return moreRowIds(false);
    }

    /** 「更多」二级面板各行 label 资源 ID（与 moreRowIds(clipAvailable) 同序）。 */
    static int[] moreRowLabelRes(boolean clipAvailable) {
        if (clipAvailable) {
            return ALL_MORE_ROW_LABEL_RES.clone();
        }
        int[] out = new int[ALL_MORE_ROW_LABEL_RES.length - 1];
        int j = 0;
        for (int i = 0; i < ALL_MORE_ROW_LABEL_RES.length; i++) {
            if (ALL_MORE_ROW_IDS[i] != MORE_SKIP) {
                out[j++] = ALL_MORE_ROW_LABEL_RES[i];
            }
        }
        return out;
    }

    /** 无门控 label 资源 ID（=clipAvailable=false，兼容旧调用）。 */
    static int[] moreRowLabelRes() {
        return moreRowLabelRes(false);
    }

    /** 二级面板行值：开关行 → 开启/关闭（901 复用 player_menu_dm_state_on/off）；
     *  902/903 无值 0；与 refreshRows 同源。缺省 skipOn/弹幕默认开、clip 不可用。 */
    static int[] moreRowValueRes(boolean progressShow, boolean onlineShow, boolean mirrorOn) {
        return moreRowValueRes(progressShow, onlineShow, mirrorOn, true, true, false);
    }

    /** 五参兼容版（弹幕默认开）。 */
    static int[] moreRowValueRes(boolean progressShow, boolean onlineShow,
                                 boolean mirrorOn, boolean skipOn, boolean clipAvailable) {
        return moreRowValueRes(progressShow, onlineShow, mirrorOn, skipOn, true, clipAvailable);
    }

    static int[] moreRowValueRes(boolean progressShow, boolean onlineShow,
                                 boolean mirrorOn, boolean skipOn, boolean danmakuOn,
                                 boolean clipAvailable) {
        int on = R.string.player_menu_dm_state_on;
        int off = R.string.player_menu_dm_state_off;
        int[] ids = moreRowIds(clipAvailable);
        int[] out = new int[ids.length];
        for (int i = 0; i < ids.length; i++) {
            switch (ids[i]) {
                case MORE_PROGRESS:
                    out[i] = progressShow ? on : off;
                    break;
                case MORE_DANMAKU:
                    out[i] = danmakuOn ? on : off;
                    break;
                case MORE_MIRROR:
                    out[i] = mirrorOn ? on : off;
                    break;
                case MORE_ONLINE:
                    out[i] = onlineShow ? on : off;
                    break;
                case MORE_SKIP:
                    out[i] = skipOn ? on : off;
                    break;
                default:
                    out[i] = 0;
                    break;
            }
        }
        return out;
    }

    /** 二级面板 UP/DOWN 环形选行（count 行）；其它键不变。与 onMoreKeyDown 同源。 */
    static int nextMoreSelection(int current, int keyCode, int count) {
        if (count <= 0) {
            return current;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            return (current + count - 1) % count;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            return (current + 1) % count;
        }
        return current;
    }

    /** 一级菜单各行 value 资源 ID（0=官方空态无值）；与 refreshRows 同源。 */
    static int[] rowValueRes(boolean autoNext, int line, int longPressOk) {
        return rowValueRes(autoNext ? MODE_AUTO : MODE_SINGLE, line, longPressOk);
    }

    /** 三态版行值（官方 25：自动连播 / 单集循环 / 单集）。 */
    static int[] rowValueRes(int playMode, int line, int longPressOk) {
        int modeRes;
        switch (playMode) {
            case MODE_LOOP:
                modeRes = R.string.player_play_mode_loop;
                break;
            case MODE_SINGLE:
                modeRes = R.string.player_play_mode_single;
                break;
            default: // MODE_AUTO 及非法值钳制为自动连播
                modeRes = R.string.player_play_mode_auto;
                break;
        }
        return new int[]{
                modeRes,
                0,
                line == 0 ? R.string.player_line_main : R.string.player_line_backup,
                longPressOk == 1 ? R.string.player_longpress_2x
                        : R.string.player_fix_longpress_ok_triple,
                0};
    }

    /** 播放方式三态步进（纯逻辑，单测覆盖）：direction>0 前进，<0 后退，非法 mode 先钳制。 */
    static int nextPlayMode(int current, int direction) {
        int c = clampPlayMode(current);
        if (direction > 0) {
            return (c + 1) % 3;
        }
        if (direction < 0) {
            return (c + 2) % 3;
        }
        return c;
    }

    static int clampPlayMode(int mode) {
        return mode >= MODE_AUTO && mode <= MODE_SINGLE ? mode : MODE_AUTO;
    }

    /** 旧二值口径钳制（兼容）：仅 1=备用线路，其余归 0。N 线路请用 {@link #clampLineIndex(int, int)}。 */
    static int clampLineIndex(int v) {
        return v == 1 ? 1 : 0;
    }

    /** N 线路钳制（纯逻辑，单测覆盖）：size&lt;=0 → 0；v&lt;0 → 0；v&gt;=size → size-1。 */
    static int clampLineIndex(int v, int size) {
        if (size <= 0) {
            return 0;
        }
        if (v < 0) {
            return 0;
        }
        return Math.min(v, size - 1);
    }

    /**
     * 旧二值翻转（兼容）：主线路(0)↔备用线路(1)，非法值先按旧口径钳制。
     * N 线路请用 {@link #nextLineIndex(int, int, int)}。
     */
    static int nextLineIndex(int current) {
        return clampLineIndex(current) == 0 ? 1 : 0;
    }

    /** N 线路前进一格（wrap，纯逻辑）：先钳制再 +1 % size；size&lt;=0 → 0。 */
    static int nextLineIndex(int current, int size) {
        return nextLineIndex(current, size, 1);
    }

    /**
     * 打开面板时加载持久化线路值（纯逻辑，单测覆盖）：线路数已知时按官方
     * m() wrap 归一（持久化 4、size 3 → 1，与取流/切换同口径）；未知
     * （size&lt;=0）时原样返回，不钳制不清值。
     */
    static int loadLineValue(int persisted, int lineCount) {
        if (lineCount <= 0) {
            return persisted;
        }
        int wrapped = LivePlayInfo.wrapLineIndex(persisted, lineCount);
        return wrapped < 0 ? 0 : wrapped;
    }

    /** 线路行是否可步进（纯逻辑，单测覆盖）：线路数未知（&lt;=0）时禁用。 */
    static boolean lineRowSteppable(int lineCount) {
        return lineCount > 0;
    }

    /**
     * N 线路按方向步进（wrap，纯逻辑，单测覆盖）：direction&gt;0 前进、&lt;0 后退、
     * ==0 不动；当前值先按 size wrap 归一（官方 m() %size，脏值 4/size 3 先
     * 落 1 再步进，与取流归一同口径）。
     * 底栏一级「线路」与设置面板线路行 LEFT/RIGHT 均经此后 {@link #setLineIndex}
     * 持久化、再回调 {@link Listener#onLineChanged}——双入口同源。
     */
    static int nextLineIndex(int current, int size, int direction) {
        if (size <= 0) {
            return 0;
        }
        int c = loadLineValue(current, size);
        if (direction > 0) {
            return (c + 1) % size;
        }
        if (direction < 0) {
            return (c + size - 1) % size;
        }
        return c;
    }

    /** 线路行值文案（官方命名：0 主线路、i 备用线路+i；越界钳制到 0）。 */
    static String lineValueText(Context ctx, int line) {
        if (line <= 0) {
            return ctx.getString(R.string.player_line_main);
        }
        return ctx.getString(R.string.player_line_backup_n, line);
    }

    /**
     * 播完动作（纯逻辑，PlayerActivity STATE_ENDED 同源，单测覆盖）：
     * 自动连播且有下一集 → NEXT；自动连播无下一集 / 单集 → STOP；
     * 单集循环 → LOOP（seek(0) 重播本集，与有无下一集无关）。
     */
    static int endedAction(int playMode, boolean hasNext) {
        switch (clampPlayMode(playMode)) {
            case MODE_LOOP:
                return ENDED_LOOP;
            case MODE_AUTO:
                return hasNext ? ENDED_NEXT : ENDED_STOP;
            default: // MODE_SINGLE
                return ENDED_STOP;
        }
    }

    static final int ENDED_NEXT = 0;
    static final int ENDED_LOOP = 1;
    static final int ENDED_STOP = 2;

    /** UP/DOWN 行选择移动（5 行环形）；与 onPanelKeyDown 同源。 */
    static int moveSelection(int current, int keyCode) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            return (current + MAIN_ROWS - 1) % MAIN_ROWS;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            return (current + 1) % MAIN_ROWS;
        }
        return current;
    }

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

    /**
     * 播放方式三态持久化（键 {@code play_mode}）。无该键时迁移既有二值键
     * {@code auto_next}（缺省 true）：true→自动连播、false→单集（单集循环无
     * 二值对应，迁移不臆造）。写入时同步回写 {@code auto_next}（仅自动连播为
     * true）保持旧键口径一致。
     */
    public static int getPlayMode(Context c) {
        SharedPreferences prefs = c.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE);
        if (prefs.contains("play_mode")) {
            return clampPlayMode(prefs.getInt("play_mode", MODE_AUTO));
        }
        return prefs.getBoolean("auto_next", true) ? MODE_AUTO : MODE_SINGLE;
    }

    public static void setPlayMode(Context c, int mode) {
        int v = clampPlayMode(mode);
        c.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE).edit()
                .putInt("play_mode", v)
                .putBoolean("auto_next", v == MODE_AUTO)
                .apply();
    }

    /** 旧二值口径：仅自动连播为 true（单集循环/单集均 false）；委托三态。 */
    public static boolean getAutoNext(Context c) {
        return getPlayMode(c) == MODE_AUTO;
    }

    /** 旧二值写入：true→自动连播、false→单集（不产生单集循环）。 */
    public static void setAutoNext(Context c, boolean v) {
        setPlayMode(c, v ? MODE_AUTO : MODE_SINGLE);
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
