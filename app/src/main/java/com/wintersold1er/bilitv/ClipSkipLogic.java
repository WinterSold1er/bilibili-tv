package com.wintersold1er.bilitv;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 907「跳过片头片尾」纯逻辑（无 Android 依赖，JVM 单测覆盖）。
 *
 * <p>对齐官方 OgvSkipService（qn3）口径：start/end 单位<b>秒</b>，进度
 * {@code posSec = positionMs / 1000}；{@code [start-5, start)} 预警弹
 * {@code tv_toast} 一次；{@code [start, end)} seek 到 {@code end*1000} 并
 * 一次性消费；跳过后 done 提示用 {@code tv_toast_done}，ED 且时长已知且
 * {@code end >= durationSec} 时抑制（镜像 qn3 S()）；{@code toastText}
 * 从不消费。OP {@code start==0} 时官方以初位置 {@code end*1000} 起播
 * （setSkipHeader），本实现仅在无恢复意图时在 prepare 前应用，否则依赖 tick。
 *
 * <p>生效条件四者齐备：用户偏好开 && clip!=null && 服务端
 * {@code serverSwitch} && sanitize 后列表非空。UGC clip 恒 null、switch=false
 * 或列表空/null 一律无操作。
 */
public final class ClipSkipLogic {

    /** 官方 ClipPoint.CLIP_TYPE_OP（片头）。 */
    public static final int CLIP_TYPE_OP = 1;
    /** 官方 ClipPoint.CLIP_TYPE_END（片尾）。 */
    public static final int CLIP_TYPE_ED = 2;
    /** 预警窗提前秒数：{@code start-5 <= posSec < start}。 */
    public static final int WARN_BEFORE_SEC = 5;

    private ClipSkipLogic() {
    }

    /**
     * 净化分段列表：丢弃 null 点、start<0、end<=start、未知 clip_type（仅
     * 1=OP / 2=ED）；按 (clip_type, start, end) 去重（保留首次出现）并按
     * start、end、clip_type 升序排序。返回新列表，输入不被修改；null 输入
     * 返回空列表（调用方据此判定无可用分段，不掩盖上层 clip 缺失——clip
     * 本身的 null 判定在 {@link #isAvailable}）。
     */
    public static List<Models.ClipPoint> sanitize(List<Models.ClipPoint> input) {
        List<Models.ClipPoint> out = new ArrayList<>();
        if (input == null) {
            return out;
        }
        Set<String> seen = new HashSet<>();
        for (Models.ClipPoint p : input) {
            if (p == null || p.start < 0 || p.end <= p.start) {
                continue;
            }
            if (p.clip_type != CLIP_TYPE_OP && p.clip_type != CLIP_TYPE_ED) {
                continue;
            }
            String key = p.clip_type + "|" + p.start + "|" + p.end;
            if (!seen.add(key)) {
                continue;
            }
            out.add(p);
        }
        Collections.sort(out, new Comparator<Models.ClipPoint>() {
            @Override
            public int compare(Models.ClipPoint a, Models.ClipPoint b) {
                if (a.start != b.start) {
                    return a.start < b.start ? -1 : 1;
                }
                if (a.end != b.end) {
                    return a.end < b.end ? -1 : 1;
                }
                return a.clip_type < b.clip_type ? -1 : (a.clip_type > b.clip_type ? 1 : 0);
            }
        });
        return out;
    }

    /** 菜单行可见性 / clip 可用性：clip 非空、服务端开关开、净化后非空（不含用户偏好）。 */
    public static boolean isAvailable(Models.Clip clip) {
        return clip != null && clip.serverSwitch
                && !sanitize(clip.clip_list_info).isEmpty();
    }

    /** 生效条件：用户偏好开且 clip 可用。 */
    public static boolean isEffective(boolean prefEnabled, Models.Clip clip) {
        return prefEnabled && isAvailable(clip);
    }

    /** 内存缓存键：同一 type|object_id|cid 共享一次 clip 拉取结果。 */
    public static String cacheKey(int type, long objectId, long cid) {
        return type + "|" + objectId + "|" + cid;
    }

    /**
     * 恢复 seek 待消费期间是否暂缓 clip 判定（D5）：两类恢复来源任一未消费即
     * 暂缓——① {@code pendingRestoreSeekMs>0}：prepare 时长未知、恢复位置待
     * READY 落地；② 初始续播未消费：{@code resumePositionMs>0 && !resumeSeekApplied}
     * （时长未知时续播点待 1Hz tick / READY 重试消费，pos 仍在 0）。此时 tick
     * 不得消费分段（seek 或预警）抢占恢复 seek；两来源均消费/清零后 tick 恢复
     * 判定。暂缓不重置 Tracker：已消费/已预警状态保留，恢复落入区间后仍由
     * tick 跳过一次。{@code resumeSeekApplied} 必须参与判据：多条消费路径只置
     * 标志而不清零 {@code resumePositionMs}，仅看毫秒值会永久暂缓。
     */
    public static boolean shouldDeferClipCheck(long pendingRestoreSeekMs,
                                               long resumePositionMs,
                                               boolean resumeSeekApplied) {
        return pendingRestoreSeekMs > 0
                || (resumePositionMs > 0 && !resumeSeekApplied);
    }

    /**
     * clip 拉取门闩（单内容实例，resetClipState 时复位）：以<b>内容键</b>
     * {@code type|object_id|cid} 判陈旧，而非 playUrlGen——降档/回退自增
     * playUrlGen 不得误杀在途 clip 回调。
     *
     * <p>per-key 状态 + 每拉取唯一 token：不同键互不阻塞（cid 修正 X→Y 时 X
     * 在途或已终结，Y 仍可发起）。{@link #begin} 返回该拉取的唯一 token；
     * {@link #complete}/{@link #fail} 仅当 token 与当前记录一致（且仍在途）
     * 时生效——切档 {@link #resetAll}/{@link #reset(String)} 或新 {@code begin}
     * 覆盖旧记录后，旧拉取的迟到回调 token 已失效，不会清掉新拉取的在途态
     * 或被误判终结。某键在途时重复发起被拒绝；终结（complete：成功/无 clip/
     * 缺失）后同键不再重拉（缓存命中由调用方直接 apply）；非终结失败（fail：
     * 网络/HTTP/code）清在途但不置已终结，允许 cid 晚到回填或回退时重试。
     * token 一次性：终结/失败后即失效，重复 complete/fail 同 token 均拒绝。
     */
    public static final class ClipFetchGate {

        /** 单键状态：当前在途拉取的 token（终结/失败后为 null）与终结标记。 */
        private static final class State {
            String token;
            boolean inFlight;
            boolean done;
        }

        private final Map<String, State> states = new HashMap<>();

        /** 清除全部键状态（切内容/切集/切季：resetClipState 复位）。旧 token 全部失效。 */
        public synchronized void resetAll() {
            states.clear();
        }

        /** {@link #resetAll()} 的兼容别名（语义：全部键复位）。 */
        public synchronized void reset() {
            resetAll();
        }

        /** 清除单个键状态（该键旧 token 失效，可重新 begin）；其它键不受影响。 */
        public synchronized void reset(String key) {
            if (key == null || key.isEmpty()) {
                return;
            }
            states.remove(key);
        }

        /**
         * 尝试发起 key 的拉取：仅当该键无在途且未终结时，登记新记录并返回
         * 该拉取的唯一 token；该键已在途/已终结（或 key 无效）返回 {@code null}。
         * 新 begin 覆盖该键旧记录（失败残留态），旧 token 从此失效。
         */
        public synchronized String begin(String key) {
            if (key == null || key.isEmpty()) {
                return null;
            }
            State existing = states.get(key);
            if (existing != null && (existing.inFlight || existing.done)) {
                return null;
            }
            String token = UUID.randomUUID().toString();
            State fresh = new State();
            fresh.token = token;
            fresh.inFlight = true;
            states.put(key, fresh);
            return token;
        }

        /** 缓存命中直接落地时记为该键已终结（后续同键不重拉网络）；覆盖在途记录并使旧 token 失效。 */
        public synchronized void markCached(String key) {
            if (key == null || key.isEmpty()) {
                return;
            }
            State terminal = new State();
            terminal.done = true;
            states.put(key, terminal);
        }

        /** 终结回调（成功含无 clip / clip missing）：仅 token 与当前在途记录一致时置已终结。 */
        public synchronized boolean complete(String key, String token) {
            State state = currentInFlight(key, token);
            if (state == null) {
                return false;
            }
            state.inFlight = false;
            state.done = true;
            state.token = null;
            return true;
        }

        /** 非终结失败（网络/HTTP/code/非法参数）：仅 token 与当前在途记录一致时清在途但不置已终结。 */
        public synchronized boolean fail(String key, String token) {
            State state = currentInFlight(key, token);
            if (state == null) {
                return false;
            }
            state.inFlight = false;
            state.token = null;
            return true;
        }

        public synchronized boolean isInFlight(String key) {
            State state = key == null ? null : states.get(key);
            return state != null && state.inFlight;
        }

        public synchronized boolean isDone(String key) {
            State state = key == null ? null : states.get(key);
            return state != null && state.done;
        }

        /** token 匹配且仍在途的当前记录；键/token 无效或已终结/已失败时返回 null。 */
        private State currentInFlight(String key, String token) {
            if (key == null || key.isEmpty() || token == null || token.isEmpty()) {
                return null;
            }
            State state = states.get(key);
            if (state == null || !state.inFlight || !token.equals(state.token)) {
                return null;
            }
            return state;
        }
    }

    /**
     * OP {@code start==0} 初位置门控：仅当生效且无恢复意图时返回
     * {@code end*1000}（第一个 start==0 的 OP 分段），否则 -1（依赖 tick
     * 兜底——恢复落入 OP 区间时 tick 随后跳过，不抢恢复 seek）。
     */
    public static long initialSeekMs(Models.Clip clip, boolean prefEnabled,
                                     boolean hasRestoreIntent) {
        if (hasRestoreIntent || !isEffective(prefEnabled, clip)) {
            return -1L;
        }
        for (Models.ClipPoint p : sanitize(clip.clip_list_info)) {
            if (p.clip_type == CLIP_TYPE_OP && p.start == 0) {
                return (long) p.end * 1000L;
            }
        }
        return -1L;
    }

    /** ED done 提示抑制：ED 且时长已知且 end 已达/超出片长时抑制（镜像 qn3 S()）。 */
    public static boolean shouldSuppressDoneToast(Models.ClipPoint point,
                                                  boolean durationKnown, long durationSec) {
        return point != null && point.clip_type == CLIP_TYPE_ED
                && durationKnown && point.end >= durationSec;
    }

    /**
     * 跳过后 done 提示文案：被抑制或 tv_toast_done 为空/null 时返回 null
     * （不弹）；toastText 从不作为提示来源。
     */
    public static String doneToastText(Models.ClipPoint point, boolean durationKnown,
                                       long durationSec) {
        if (point == null || shouldSuppressDoneToast(point, durationKnown, durationSec)) {
            return null;
        }
        return point.tv_toast_done == null || point.tv_toast_done.isEmpty()
                ? null : point.tv_toast_done;
    }

    /** 单次 tick 判定结果：无动作 / 预警 / 跳过（seek + 可选 done 提示）。 */
    public static final class TickResult {
        public enum Kind {NONE, WARN, SEEK}

        public final Kind kind;
        /** SEEK 时的目标毫秒位置（end*1000）；其它为 -1。 */
        public final long seekToMs;
        /** WARN 时为 tv_toast；SEEK 时为 tv_toast_done（抑制/空为 null）；其它为 null。 */
        public final String toastText;
        /** 命中的分段；NONE 为 null。 */
        public final Models.ClipPoint point;

        private TickResult(Kind kind, long seekToMs, String toastText,
                           Models.ClipPoint point) {
            this.kind = kind;
            this.seekToMs = seekToMs;
            this.toastText = toastText;
            this.point = point;
        }

        static TickResult none() {
            return new TickResult(Kind.NONE, -1L, null, null);
        }

        static TickResult warn(Models.ClipPoint point) {
            return new TickResult(Kind.WARN, -1L,
                    point.tv_toast == null || point.tv_toast.isEmpty() ? null : point.tv_toast,
                    point);
        }

        static TickResult seek(Models.ClipPoint point, boolean durationKnown, long durationSec) {
            return new TickResult(Kind.SEEK, (long) point.end * 1000L,
                    doneToastText(point, durationKnown, durationSec), point);
        }
    }

    /**
     * 单内容 clip 状态机（每内容/切集/切季新建）：持有净化后分段，
     * 预警与跳过各自按分段索引一次性消费。偏好在每次 tick 传入（用户
     * 切换开关立即生效，不需重建）；偏好关时 tick 不消费任何分段。
     */
    public static final class Tracker {
        private final boolean serverSwitch;
        private final List<Models.ClipPoint> points;
        private final Set<Integer> warned = new HashSet<>();
        private final Set<Integer> consumed = new HashSet<>();

        public Tracker(Models.Clip clip) {
            this.serverSwitch = clip != null && clip.serverSwitch;
            this.points = clip == null ? new ArrayList<Models.ClipPoint>()
                    : sanitize(clip.clip_list_info);
        }

        public List<Models.ClipPoint> points() {
            return new ArrayList<>(points);
        }

        public boolean isAvailable() {
            return serverSwitch && !points.isEmpty();
        }

        /**
         * 1Hz tick 判定。顺序：先查已消费跳过分段，再查未消费分段的
         * 区间命中（seek 优先于同分段预警——pos 已达 start 不再预警），
         * 再查预警窗。偏好关 / 无分段 / posSec<0 返回 NONE 且不消费。
         */
        public TickResult tick(long posSec, boolean prefEnabled, boolean durationKnown,
                               long durationSec) {
            if (!prefEnabled || !serverSwitch || points.isEmpty() || posSec < 0) {
                return TickResult.none();
            }
            for (int i = 0; i < points.size(); i++) {
                if (consumed.contains(i)) {
                    continue;
                }
                Models.ClipPoint p = points.get(i);
                if (posSec >= p.start && posSec < p.end) {
                    consumed.add(i);
                    return TickResult.seek(p, durationKnown, durationSec);
                }
            }
            for (int i = 0; i < points.size(); i++) {
                if (consumed.contains(i) || warned.contains(i)) {
                    continue;
                }
                Models.ClipPoint p = points.get(i);
                if (posSec >= (long) p.start - WARN_BEFORE_SEC && posSec < p.start) {
                    warned.add(i);
                    // tv_toast 为空时官方不弹，但仍记为已预警（一次）
                    return p.tv_toast == null || p.tv_toast.isEmpty()
                            ? TickResult.none() : TickResult.warn(p);
                }
            }
            return TickResult.none();
        }
    }
}
