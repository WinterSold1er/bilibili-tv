package com.wintersold1er.bilitv;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 播放实验室（官方 PlayerLabActivity / PlayerLabFragment 旧版）纯逻辑
 * （零 Android 依赖，JVM 可测）。PlayerLabActivity 只做视图绑定与
 * 持久化调度，映射/重置/脏判定一律走本类。
 *
 * <p>官方证据（ibili-spec decoded smali / strings 自行核对）：</p>
 * <ul>
 *   <li>本地项选项恒为 自动(-1) / 开启(1) / 关闭(0)（倍速 {@code setting_speed}
 *       与 4K {@code setting_4k} 同三值）；prefs 键 {@code lab_speed} /
 *       {@code lab_4k} 默认 -1（TvPreferenceHelper$Companion）；点击只写 pref，
 *       不发请求。选中映射 stored 1→index 1、0→index 2、其余（-1 及未知值）
 *       →index 0。</li>
 *   <li>4K 行 gating 仅 {@code !TopSpeedOnline}；本 app 无 TopSpeed → 显示。</li>
 *   <li>版本切换 {@code top_speed} 仅 {@code SuperSpeedOpened} 时出现；本 app
 *       无该能力 → 不展示/跳过（见 {@link #shouldShowTopSpeed}）。</li>
 *   <li>远程项仅 {@code danmakuDynamicOpen} 为真时经
 *       {@code GET /x/tv/setting/player} 追加；本 app 无该开关 → 不做。
 *       {@code lab_interaction} 仍作为本地存储键保留（默认 0），reset 置 0。</li>
 *   <li>「恢复默认配置」无确认：{@code setLabSpeed(-1) / setLab4K(-1) /
 *       setInteraction(0)} 后刷新（官方 TopSpeed reset 本 app 跳过）。</li>
 *   <li>BACK 脏检查：进入时快照 lab_speed/lab_4k/lab_interaction，退出时与
 *       当前值不同 → 对话框（{@code lab_warning_title}「提示」/
 *       {@code lab_warning_messge} / {@code lab_warning_confirm}「确定」/
 *       {@code lab_warning_cancel}「重新设置」）；未改动直接 finish。</li>
 * </ul>
 */
public final class PlayerLabLogic {

    private PlayerLabLogic() {
    }

    // ------------------------------------------------------------ prefs 键 / 取值

    /** 官方 prefs 键名（TvPreferenceHelper）。 */
    public static final String KEY_LAB_SPEED = "lab_speed";
    public static final String KEY_LAB_4K = "lab_4k";
    public static final String KEY_LAB_INTERACTION = "lab_interaction";

    /** 三值选项的存储值。 */
    public static final int VALUE_AUTO = -1;
    public static final int VALUE_ON = 1;
    public static final int VALUE_OFF = 0;

    /** 选项下标：自动 / 开启 / 关闭。 */
    public static final int INDEX_AUTO = 0;
    public static final int INDEX_ON = 1;
    public static final int INDEX_OFF = 2;
    public static final int OPTION_COUNT = 3;

    /** 默认值（亦为 reset 值）。 */
    public static final int DEFAULT_SPEED = VALUE_AUTO;
    public static final int DEFAULT_4K = VALUE_AUTO;
    public static final int DEFAULT_INTERACTION = 0;

    // 选项文案唯一真相为 strings 资源（player_lab_option_auto / setting_on /
    // setting_off），UI 经 Activity.optionLabels() 读取；逻辑层不保留中文常量副本，
    // 避免与资源双份真相漂移。（原逻辑层中文常量已删除。）

    // ------------------------------------------------------------ 值 <-> 下标

    /** 存储值 → 选中下标：1→1（开启），0→2（关闭），其余（含 -1/未知）→0（自动）。 */
    public static int indexForStored(int stored) {
        if (stored == VALUE_ON) {
            return INDEX_ON;
        }
        if (stored == VALUE_OFF) {
            return INDEX_OFF;
        }
        return INDEX_AUTO;
    }

    /** 选中下标 → 存储值：0→-1（自动），1→1（开启），2→0（关闭）；越界 → 自动。 */
    public static int storedForIndex(int index) {
        switch (index) {
            case INDEX_ON:
                return VALUE_ON;
            case INDEX_OFF:
                return VALUE_OFF;
            case INDEX_AUTO:
            default:
                return VALUE_AUTO;
        }
    }

    /** 下标是否合法（0..2）。 */
    public static boolean isValidIndex(int index) {
        return index >= INDEX_AUTO && index < OPTION_COUNT;
    }

    // ------------------------------------------------------------ 行模型

    /** 本 app 实际展示的本地行（TopSpeed / 远程项按 gating 跳过）。 */
    public enum RowKind {
        /** 倍速（setting_speed）。 */
        SPEED,
        /** 4K（setting_4k）。 */
        FOUR_K
    }

    /** 默认行集（{@code rowsFor(false)} 的结果：倍速、4K，与官方 Adapter 构造顺序一致）。 */
    public static final List<RowKind> VISIBLE_ROWS = Collections.unmodifiableList(
            Arrays.asList(RowKind.SPEED, RowKind.FOUR_K));

    /** 行数（仅本地项；TopSpeed/远程项 gating 为假时不计）。 */
    public static int rowCount() {
        return VISIBLE_ROWS.size();
    }

    /** 按下标取行；越界返回 null。 */
    public static RowKind rowAt(int index) {
        return index >= 0 && index < VISIBLE_ROWS.size() ? VISIBLE_ROWS.get(index) : null;
    }

    /**
     * 按 4K gating 构建可见行（Activity 唯一行集入口）：倍速恒显；
     * 4K 仅 {@code !topSpeedOnline} 时追加。TopSpeed 版本切换行与远程交互项
     * 不以 RowKind 表达（本 app 无 SuperSpeedOpened / danmakuDynamicOpen，
     * 见 {@link #shouldShowTopSpeed} / {@link #shouldFetchRemoteInteraction}），
     * 故不在此返回。返回不可变副本，调用方可安全持有。
     */
    public static List<RowKind> rowsFor(boolean topSpeedOnline) {
        List<RowKind> rows = new java.util.ArrayList<>();
        rows.add(RowKind.SPEED);
        if (shouldShow4k(topSpeedOnline)) {
            rows.add(RowKind.FOUR_K);
        }
        return Collections.unmodifiableList(rows);
    }

    /** 4K 行 gating（官方：仅 {@code !TopSpeedOnline}）。 */
    public static boolean shouldShow4k(boolean topSpeedOnline) {
        return !topSpeedOnline;
    }

    /** 版本切换行 gating（官方：仅 {@code SuperSpeedOpened}；本 app 无能力 → 恒假）。 */
    public static boolean shouldShowTopSpeed(boolean superSpeedOpened) {
        return superSpeedOpened;
    }

    /** 远程交互项 gating（官方：仅 {@code danmakuDynamicOpen}；本 app 无开关 → 恒假）。 */
    public static boolean shouldFetchRemoteInteraction(boolean danmakuDynamicOpen) {
        return danmakuDynamicOpen;
    }

    // ------------------------------------------------------------ 重置

    /** 恢复默认配置的取值：{lab_speed, lab_4k, lab_interaction} = {-1, -1, 0}。 */
    public static int[] resetValues() {
        return new int[]{DEFAULT_SPEED, DEFAULT_4K, DEFAULT_INTERACTION};
    }

    public static int resetSpeed() {
        return DEFAULT_SPEED;
    }

    public static int reset4k() {
        return DEFAULT_4K;
    }

    public static int resetInteraction() {
        return DEFAULT_INTERACTION;
    }

    // ------------------------------------------------------------ 脏检查快照

    /** 进入页面时捕获的 prefs 快照（lab_speed / lab_4k / lab_interaction）。 */
    public static final class Snapshot {
        public final int speed;
        public final int fourK;
        public final int interaction;

        public Snapshot(int speed, int fourK, int interaction) {
            this.speed = speed;
            this.fourK = fourK;
            this.interaction = interaction;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Snapshot)) {
                return false;
            }
            Snapshot other = (Snapshot) o;
            return speed == other.speed && fourK == other.fourK
                    && interaction == other.interaction;
        }

        @Override
        public int hashCode() {
            int h = speed;
            h = 31 * h + fourK;
            h = 31 * h + interaction;
            return h;
        }

        @Override
        public String toString() {
            return "Snapshot{speed=" + speed + ", fourK=" + fourK
                    + ", interaction=" + interaction + "}";
        }
    }

    public static Snapshot snapshot(int speed, int fourK, int interaction) {
        return new Snapshot(speed, fourK, interaction);
    }

    /** 进入快照与当前值任一不同 → 脏（需 BACK 对话框）；任一为 null → 视为未改动。 */
    public static boolean isDirty(Snapshot before, Snapshot current) {
        if (before == null || current == null) {
            return false;
        }
        return !before.equals(current);
    }

    /** 同 {@link #isDirty(Snapshot, Snapshot)} 的六参形式（便于测试直接喂值）。 */
    public static boolean isDirty(int beforeSpeed, int before4k, int beforeInteraction,
                                  int currentSpeed, int current4k, int currentInteraction) {
        return isDirty(snapshot(beforeSpeed, before4k, beforeInteraction),
                snapshot(currentSpeed, current4k, currentInteraction));
    }
}
