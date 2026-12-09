package com.wintersold1er.bilitv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.util.Log;
import android.view.View;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * 弹幕渲染视图（覆盖在 PlayerView 之上）。
 *
 * 模式映射（按任务规格）：mode 1/2/3 = 滚动（右→左）；mode 4 = 底部固定；mode 5 = 顶部固定。
 * 其它 mode（6/7/8 等）按滚动处理。
 *
 * 设计要点：
 * - 数据侧：BiliClient.loadDanmaku 返回按 progressMs 排序的有序数组，配合双指针 cursor
 *   按时间窗口取弹幕，O(1) 摊还，不做全表扫描；
 * - 时间轴：内部时钟 clockMs 由 updatePlayback(posMs, playing) 驱动——播放时按真实帧间隔
 *   推进（60fps 平滑），每秒的播放器位置校正偏差 >1.5s（seek/缓冲跳变）时硬对齐：
 *   清空在屏弹幕、双指针跳到当前位置，暂停即时冻结；
 * - 按需帧调度：帧循环仅在有工作（飞行/即将发射弹幕）时运行——暂停、关弹幕、池空
 *   无飞行、直播队列空时停转（空闲零 CPU/GPU 帧，且恢复 UI idle 态使 uiautomator
 *   dump 可用）；重启触发点=新弹幕到达（setItems→updatePlayback/appendItems/pushLive）、
 *   seek（hardSync）、恢复播放与每秒 tick（updatePlayback）、开关打开（setEnabled）、
 *   可见性变化（setPaused/onAttachedToWindow）、尺寸变化（onSizeChanged）；
 * - 位置推导无状态：滚动弹幕 x = width - (age/duration)*(width+textWidth)，
 *   顶/底弹幕居中固定 duration 后消失，无需逐帧积分速度；
 * - 对象池：MAX_ACTIVE 个 ActiveDanmaku 槽位复用，运行期零 new；同屏上限 80 条，
 *   满员时新弹幕丢弃（不阻塞、不排队）；
 * - 泳道：滚动弹幕按行分配泳道（laneFreeClock 记录每泳道最早可占用时刻，
 *   占用的最小间隔 = 弹幕自身宽度驶离时间 + 间隙），无空泳道则丢弃；
 *   顶/底各 4 条固定泳道，同样按占用时间错开；
 * - 颜色/字号/描边：color 取 DanmakuItem.color（0 时兜底白），字号按屏高缩放
 *   （fontSize * height/600，钳制 [12, height/6]），描边为半透黑 STROKE 先绘；
 * - 线程：全部方法主线程调用（PlayerActivity 已将 BiliClient 回调 post 到主线程）。
 */
public class DanmakuView extends View {

    private static final String TAG = "BiliTV.Danmaku";

    /** 同屏弹幕上限（性能约束）。 */
    private static final int MAX_ACTIVE = 80;
    /** 滚动弹幕驶屏时长。 */
    private static final long SCROLL_DURATION_MS = 8_000L;
    /** 顶部/底部固定弹幕展示时长。 */
    private static final long FIXED_DURATION_MS = 4_000L;
    /** 滚动泳道上限。 */
    private static final int MAX_SCROLL_LANES = 10;
    /** 同泳道两条弹幕的最小时间间隔（除驶离时间外）。 */
    private static final long LANE_GAP_MS = 160L;
    /** 播放器位置与内部时钟偏差超过该值 → 硬对齐（seek）。 */
    private static final long RESYNC_THRESHOLD_MS = 1_500L;
    /** 落后时钟超过该值的弹幕视为过期（缓冲跳变后不补发）。 */
    private static final long STALE_LIMIT_MS = 2_000L;
    /** 顶/底固定泳道数。 */
    private static final int FIXED_LANES = 4;

    /** 在屏弹幕槽位（对象池元素）。 */
    private static final class ActiveDanmaku {
        DanmakuItem item;
        long spawnClock;   // 出现时刻（内部时钟，ms）
        long durationMs;   // 存活时长
        float y;           // 基线 y
        float textWidth;   // 文本宽度（spawn 时测量）
        float textSize;    // 缩放后字号 px
        boolean fixed;     // true=顶部/底部固定
    }

    private final List<DanmakuItem> items = new ArrayList<>();
    private int cursor;                 // 双指针：下一条待处理弹幕下标
    private long clockMs = -1L;         // 内部时间轴（-1=未同步）
    /** updatePlayback/hardSync 同步到的最近一次播放器位置（ms，-1=未同步）；
     *  空闲停帧后唤醒时软对齐内部时钟用，防止停帧期间的新弹幕迟到发射。 */
    private long lastPosMs = -1L;
    private boolean playing;
    private boolean danmakuEnabled = true;
    private boolean viewPaused;
    private long lastFrameUptimeMs;
    private boolean loopScheduled;
    private int spawnedTotal;           // 验收/日志用：累计发射数

    // ---------------------------------------------------------------- 直播模式（墙上时钟）

    /** 直播模式：时钟由 SystemClock.uptimeMillis 驱动，不依赖播放器位置/暂停。 */
    private boolean liveMode;
    /** 直播弹幕到达队列：pushLive 追加、帧循环按到达序消费；上限防无界增长。 */
    private final java.util.ArrayDeque<DanmakuItem> liveQueue = new java.util.ArrayDeque<>();
    private static final int LIVE_QUEUE_MAX = 300;
    /** 队列满丢弃计数（日志/验收用）。 */
    private int liveDroppedQueue;

    // ---------------------------------------------------------------- 弹幕设置（遥控设置面板）

    /** 不透明度百分比（40/60/80/100，默认 100 醒目）。 */
    private int opacityPercent = 100;
    /** 字号缩放（0.8 小 / 1.0 中 / 1.3 大）。 */
    private float fontScalePercent = 1.0f;
    /** 显示区域：0=1/4 屏 1=半屏 2=全屏（滚动弹幕顶部锚定、底部弹幕锚定区域下缘）。 */
    private int displayArea = 1;
    /** 滚动驶屏时长倍率（慢 1.3 / 适中 1.0 / 快 0.75）。 */
    private float speedFactor = 1.0f;
    /** 类型屏蔽位掩码：bit0=滚动 bit1=顶部 bit2=底部 bit3=彩色（0=屏蔽；与 Prefs 一致）。 */
    private int typeMask = 0xF;

    private final ActiveDanmaku[] pool = new ActiveDanmaku[MAX_ACTIVE];
    private int activeCount;            // pool[0..activeCount) 有效（紧凑数组，释放时交换收尾）
    private final long[] laneFreeClock = new long[MAX_SCROLL_LANES];
    /** 统计：发射被丢弃次数（泳道全忙/同屏满员/未完成布局），对应「超限丢弃」策略。 */
    private int droppedSpawns;
    /** 节流：上次重叠统计日志的 uptime（ms）。 */
    private long lastOverlapLogUptimeMs;
    private final long[] topLaneFree = new long[FIXED_LANES];
    private final long[] bottomLaneFree = new long[FIXED_LANES];

    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public DanmakuView(Context context) {
        this(context, null);
    }

    public DanmakuView(Context context, AttributeSet attrs) {
        super(context, attrs);
        for (int i = 0; i < MAX_ACTIVE; i++) {
            pool[i] = new ActiveDanmaku();
        }
        textPaint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);
        // P3-12：描边由 0xB3（70%）提升到 0xE6（90%）黑——亮色画面下弹幕更清晰
        // （与官方 ctrlbar.png 描边观感对齐）。
        strokePaint.setColor(0xE6000000);
        applyDanmakuFont(context);
    }

    /**
     * 弹幕字体：镜像官方 DanmakuFactory 的加载模式（tv.danmaku.danmaku.c：
     * Typeface.createFromAsset(assets, "fonts/danmaku.ttf")，失败时记录
     * "failed to load font danmaku.ttf" 并回退系统默认字体）。
     * 官方 yst-1.9.0 包内该文件为 0 字节占位（真字体由 ChronosFontModManager
     * 运行时下载 SourceHanSansCN），此处内置官方 7.75.0 包内的同名真字体
     * （SimHei 子集）；加载失败保持默认字体，行为与官方一致。
     */
    private void applyDanmakuFont(Context context) {
        try {
            Typeface font = Typeface.createFromAsset(context.getAssets(), "fonts/danmaku.ttf");
            if (font != null) {
                textPaint.setTypeface(font);
                strokePaint.setTypeface(font);
            }
        } catch (Exception e) {
            Log.w(TAG, "failed to load font danmaku.ttf, fallback to default", e);
        }
    }

    // ---------------------------------------------------------------- 外部接口（主线程）

    /** 设置弹幕数据（有序数组，内部再排序兜底）。传 null 清空。 */
    public void setItems(List<DanmakuItem> list) {
        items.clear();
        if (list != null) {
            for (DanmakuItem it : list) {
                if (it != null && it.text != null && !it.text.isEmpty()) {
                    items.add(it);
                }
            }
            java.util.Collections.sort(items, new Comparator<DanmakuItem>() {
                @Override
                public int compare(DanmakuItem a, DanmakuItem b) {
                    return Long.compare(a.progressMs, b.progressMs);
                }
            });
        }
        cursor = 0;
        clockMs = -1L; // 强制下次 updatePlayback 硬对齐
        releaseAll();
        resetLanes();
        invalidate();
        Log.i(TAG, "setItems: " + items.size());
    }

    /**
     * 追加一批弹幕（seg.so 渐进加载）：不清屏、不重置泳道/时钟，
     * 在屏弹幕继续行驶，新批次从当前时间轴起按需发射。
     * 批次按段序（progress 升序）到达；乱序批次兜底重排。
     */
    public void appendItems(List<DanmakuItem> batch) {
        if (batch == null || batch.isEmpty()) {
            return;
        }
        long prevLast = items.isEmpty()
                ? Long.MIN_VALUE : items.get(items.size() - 1).progressMs;
        int added = 0;
        for (DanmakuItem it : batch) {
            if (it != null && it.text != null && !it.text.isEmpty()) {
                items.add(it);
                added++;
            }
        }
        if (added == 0) {
            return;
        }
        if (batch.get(0).progressMs < prevLast) {
            // 乱序批次：重排兜底（cursor 不回退，已处理项不会重发）
            java.util.Collections.sort(items, new Comparator<DanmakuItem>() {
                @Override
                public int compare(DanmakuItem a, DanmakuItem b) {
                    return Long.compare(a.progressMs, b.progressMs);
                }
            });
        }
        Log.i(TAG, "appendItems: +" + added + ", total=" + items.size());
        wakeFromIdle(); // 新弹幕到达：按需唤醒（空闲停帧时先软对齐时钟再重启循环）
    }

    /** 弹幕开关。关闭时清屏并停发；重新打开从当前时间轴继续（过期弹幕不补发）。 */
    public void setEnabled(boolean enabled) {
        danmakuEnabled = enabled;
        if (!enabled) {
            releaseAll();
            invalidate();
        } else {
            lastFrameUptimeMs = 0;
            scheduleFrameIfActive(); // 开关打开：有工作才重启循环（暂停态不空转，等恢复播放 tick 唤醒）
        }
    }

    public boolean isDanmakuEnabled() {
        return danmakuEnabled;
    }

    // ---------------------------------------------------------------- 直播模式 API

    /**
     * 直播模式开关。true：内部时钟改用墙上时钟（uptimeMillis），pushLive 到达即飞行，
     * 不依赖播放器位置/暂停；false：回到播放器驱动（VOD 时间轴，等 updatePlayback 对齐）。
     * 切换即清空队列与在屏弹幕，避免旧模式残留。
     */
    public void setLiveMode(boolean live) {
        if (liveMode == live) {
            return;
        }
        liveMode = live;
        liveQueue.clear();
        liveDroppedQueue = 0;
        releaseAll();
        resetLanes();
        if (live) {
            clockMs = SystemClock.uptimeMillis();
            lastFrameUptimeMs = 0;
            Log.i(TAG, "live mode on (wall clock)");
            scheduleFrameIfActive(); // 队列已清空：pushLive 到达前循环不空转
        } else {
            clockMs = -1L; // 等待下次 updatePlayback 硬对齐
            Log.i(TAG, "live mode off (player clock)");
        }
        invalidate();
    }

    public boolean isLiveMode() {
        return liveMode;
    }

    /**
     * 推入一条直播弹幕（DANMU_MSG 回调，调用方须保证主线程）。
     * 队列满（300）时丢最旧让位，保证弹幕高峰期内存与延迟有界。
     */
    public void pushLive(DanmakuItem it) {
        if (!liveMode || it == null || it.text == null || it.text.isEmpty()) {
            return;
        }
        while (liveQueue.size() >= LIVE_QUEUE_MAX) {
            liveQueue.pollFirst();
            liveDroppedQueue++;
        }
        liveQueue.addLast(it);
        wakeFromIdle(); // 新弹幕到达：按需唤醒（loopShouldRun 覆盖 enabled/可见/队列非空判定）
    }

    /** 直播队列长度（日志/验收用）。 */
    public int getLiveQueueSize() {
        return liveQueue.size();
    }

    // ---------------------------------------------------------------- 弹幕设置 API

    /** 不透明度百分比（40/60/80/100）；下一帧即生效。 */
    public void setOpacityPercent(int percent) {
        int v = Math.max(10, Math.min(100, percent));
        if (opacityPercent == v) {
            return;
        }
        opacityPercent = v;
        Log.i(TAG, "settings: opacity=" + v + "%");
        invalidate();
    }

    /** 字号缩放（0.8 小 / 1.0 中 / 1.3 大）。 */
    public void setFontScalePercent(float scale) {
        float v = Math.max(0.5f, Math.min(2.0f, scale));
        if (fontScalePercent == v) {
            return;
        }
        fontScalePercent = v;
        Log.i(TAG, "settings: fontScale=" + v);
        invalidate();
    }

    /** 显示区域：0=1/4 屏 1=半屏 2=全屏。新发射弹幕按新区域排布泳道。 */
    public void setDisplayArea(int area) {
        int v = Math.max(0, Math.min(2, area));
        if (displayArea == v) {
            return;
        }
        displayArea = v;
        Log.i(TAG, "settings: displayArea=" + v);
        invalidate();
    }

    /** 滚动速度倍率（慢 1.3 / 适中 1.0 / 快 0.75）：驶屏时长 = SCROLL_DURATION × 倍率。 */
    public void setSpeedFactor(float factor) {
        float v = Math.max(0.4f, Math.min(3.0f, factor));
        if (speedFactor == v) {
            return;
        }
        speedFactor = v;
        Log.i(TAG, "settings: speedFactor=" + v);
        invalidate();
    }

    /** 类型屏蔽位掩码：bit0=滚动 bit1=顶部 bit2=底部 bit3=彩色（0=屏蔽）。默认 0xF 全显示。 */
    public void setTypeMask(int mask) {
        int v = mask & 0xF;
        if (typeMask == v) {
            return;
        }
        typeMask = v;
        Log.i(TAG, "settings: typeMask=0x" + Integer.toHexString(v));
        invalidate();
    }

    /**
     * 播放状态同步（建议每秒由播放器 tick 调用）。
     * 播放时内部时钟按帧推进；位置偏差过大（seek/跳变）时硬对齐。
     */
    public void updatePlayback(long posMs, boolean isPlaying) {
        if (liveMode) {
            return; // 直播弹幕由墙上时钟驱动，忽略播放器位置/暂停
        }
        if (posMs < 0) {
            return;
        }
        lastPosMs = posMs; // 记录播放器位置：空闲停帧后软对齐的基准
        if (!danmakuEnabled) {
            // 关闭态仍跟随时间轴，避免重新打开时补发海量过期弹幕
            clockMs = posMs;
            playing = false;
            return;
        }
        if (clockMs < 0 || Math.abs(posMs - clockMs) > RESYNC_THRESHOLD_MS) {
            hardSync(posMs);
        }
        boolean wasPlaying = playing;
        playing = isPlaying;
        if (playing && !wasPlaying) {
            lastFrameUptimeMs = 0; // 恢复播放时重置帧间隔基准，避免跳变
        }
        wakeFromIdle(); // 恢复播放/状态变化：按需唤醒（暂停态拒绝重启=零帧）
    }

    /** 立即对齐到指定位置（seek 后调用，不等下一 tick）。 */
    public void hardSync(long posMs) {
        releaseAll();
        resetLanes();
        clockMs = posMs;
        cursor = upperBound(posMs);
        lastFrameUptimeMs = 0;
        lastPosMs = posMs; // hardSync 即对齐基准：防止 wakeFromIdle 把时钟对齐回旧位置
        invalidate();
        wakeFromIdle(); // seek 后若有即将发射弹幕且播放中，重启循环
    }

    /** Activity 暂停/恢复：暂停时帧循环自停；恢复时按需重启（有工作才转，暂停态不空转）。 */
    public void setPaused(boolean paused) {
        viewPaused = paused;
        if (!paused) {
            lastFrameUptimeMs = 0;
            scheduleFrameIfActive();
        }
    }

    /** 释放（onDestroy）：停循环、清数据。 */
    public void shutdown() {
        viewPaused = true;
        liveQueue.clear();
        releaseAll();
        items.clear();
        invalidate();
    }

    public int getSpawnedTotal() {
        return spawnedTotal;
    }

    // ---------------------------------------------------------------- 帧循环

    private final Runnable frameRunnable = new Runnable() {
        @Override
        public void run() {
            loopScheduled = false;
            if (!isAttachedToWindow() || viewPaused) {
                return;
            }
            long now = SystemClock.uptimeMillis();
            long dt = lastFrameUptimeMs == 0 ? 0 : now - lastFrameUptimeMs;
            lastFrameUptimeMs = now;
            if (dt < 0) {
                dt = 0;
            }
            if (dt > 200) {
                dt = 200; // 后台/卡顿后防跳变
            }
            boolean changed = false;
            if (liveMode) {
                // 直播模式：墙上时钟推进，与播放器位置/暂停无关；按到达序消费队列
                clockMs = SystemClock.uptimeMillis();
                if (danmakuEnabled) {
                    changed = spawnLiveDue();
                }
                changed |= expireActive();
            } else if (danmakuEnabled && playing && clockMs >= 0) {
                clockMs += dt;
                changed = spawnDue();
                changed |= expireActive();
            }
            if (changed || activeCount > 0) {
                invalidate();
            }
            // 按需调度：仅在有工作（飞行/即将发射弹幕）时续帧；暂停、关弹幕、
            // 池空无飞行时停止自调度——空闲零帧，避免恒定 60Hz 重绘
            // （同时恢复 UI idle 态，uiautomator dump 可用）。
            if (loopShouldRun()) {
                scheduleFrame();
            }
        }
    };

    /** 原始调度入口（底层）：只负责防重复 post；是否该调度由调用方决定。 */
    private void scheduleFrame() {
        if (!loopScheduled && isAttachedToWindow() && !viewPaused) {
            loopScheduled = true;
            postOnAnimation(frameRunnable);
        }
    }

    /**
     * 帧循环活性判定：此刻是否需要循环持续运行。false → frameRunnable 本帧后
     * 停止自调度，且 scheduleFrameIfActive 拒绝调度——二者共同实现「按需调度」。
     *
     * 停转条件（任一即停）：
     * - 未 attach / Activity 暂停（viewPaused）/ 弹幕开关关；
     * - 直播：队列空且无在屏飞行项（积压消费与过期清理已完成）；
     * - VOD：暂停（画面冻结无需重绘，即便有在屏弹幕）；
     *   播放中但池空且无即将发射项（cursor 已到表尾）。
     * 续转条件：VOD 播放中有在屏或即将发射的弹幕；直播有积压或在屏飞行。
     */
    private boolean loopShouldRun() {
        if (!isAttachedToWindow() || viewPaused || !danmakuEnabled) {
            return false;
        }
        if (liveMode) {
            return !liveQueue.isEmpty() || activeCount > 0;
        }
        if (!playing) {
            return false; // 暂停：画面冻结，无需重绘（在屏弹幕原地保留）
        }
        if (activeCount > 0) {
            return true; // 在屏弹幕需要动画与过期清理
        }
        // 即将发射的弹幕（时钟未同步=尚未 hardSync，不空转，等 tick 对齐后唤醒）
        return clockMs >= 0 && cursor < items.size();
    }

    /** 按需调度：loopShouldRun() 为真才调度；否则让循环保持停转。 */
    private void scheduleFrameIfActive() {
        if (loopShouldRun()) {
            scheduleFrame();
        }
    }

    /**
     * 按需唤醒（新弹幕到达 / seek / 状态变化）。若循环正因「空闲停帧」停转且处于
     * VOD 播放态，先把内部时钟软对齐到最近一次播放器位置，补齐停帧期间的空窗——
     * 停转条件保证此刻池空（activeCount==0），对齐不产生视觉跳变；防止 clockMs
     * 停帧期间冻结，导致唤醒后新弹幕迟到发射、或偏差累积误触 hardSync（>1.5s）。
     */
    private void wakeFromIdle() {
        if (!loopScheduled && !liveMode && danmakuEnabled && playing
                && clockMs >= 0 && activeCount == 0
                && lastPosMs > clockMs && lastPosMs - clockMs < RESYNC_THRESHOLD_MS) {
            clockMs = lastPosMs; // 软对齐：池空，无视觉跳变
        }
        scheduleFrameIfActive();
    }

    /** 发射时钟到达且未过期的弹幕；返回是否有状态变化。 */
    private boolean spawnDue() {
        boolean changed = false;
        while (cursor < items.size()) {
            DanmakuItem it = items.get(cursor);
            if (it.progressMs > clockMs) {
                break;
            }
            cursor++;
            if (clockMs - it.progressMs > STALE_LIMIT_MS) {
                continue; // 过期弹幕（缓冲跳变）不补发
            }
            if (activeCount >= MAX_ACTIVE) {
                droppedSpawns++; // 同屏满员：丢弃，保持流畅
                continue;
            }
            if (spawn(it)) {
                changed = true;
            } else {
                droppedSpawns++; // 泳道全忙等：丢弃（不延后重发，防同刻追尾）
            }
        }
        return changed;
    }

    /**
     * 直播模式：消费到达队列。每帧限额 20 条防弹幕高峰长尾卡主线程；
     * 同屏满员/泳道全忙按「超限丢弃」策略，与 VOD 路径一致。
     */
    private boolean spawnLiveDue() {
        boolean changed = false;
        int budget = 20;
        while (budget-- > 0 && !liveQueue.isEmpty()) {
            DanmakuItem it = liveQueue.pollFirst();
            if (it == null) {
                continue;
            }
            if (activeCount >= MAX_ACTIVE) {
                droppedSpawns++; // 同屏满员：丢弃，保持流畅
                continue;
            }
            if (spawn(it)) {
                changed = true;
            } else {
                droppedSpawns++; // 泳道全忙/类型屏蔽等：丢弃
            }
        }
        if (!liveQueue.isEmpty()) {
            scheduleFrame(); // 仍有积压：下一帧继续消费
        }
        return changed;
    }

    private boolean spawn(DanmakuItem it) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return false;
        }
        float scale = h / 600f;
        float size = it.fontSize * scale * fontScalePercent;
        if (size < 12f) {
            size = 12f;
        }
        float maxsize = h / 6f;
        if (size > maxsize) {
            size = maxsize;
        }
        textPaint.setTextSize(size);
        float tw = textPaint.measureText(it.text);

        // 先定泳道（忙则直接丢弃，不占用对象池槽位），再取槽位
        boolean fixed = it.mode == 4 || it.mode == 5; // 4=底部 5=顶部（B 站语义）
        // 类型屏蔽（设置面板）：bit0=滚动 bit1=顶部 bit2=底部 bit3=彩色
        if (fixed) {
            if (it.mode == 5 && (typeMask & 0x2) == 0) {
                return false; // 顶部弹幕被屏蔽
            }
            if (it.mode == 4 && (typeMask & 0x4) == 0) {
                return false; // 底部弹幕被屏蔽
            }
        } else if ((typeMask & 0x1) == 0) {
            return false; // 滚动弹幕被屏蔽
        }
        // B 站默认白色为 16777215（0x00FFFFFF，无 alpha 位）：只比较 RGB 低 24 位，
        // 避免把无 alpha 的白色误判为彩色（否则「屏蔽彩色」会连默认白弹幕一起挡掉）。
        boolean colored = it.color != 0 && (it.color & 0xFFFFFF) != 0xFFFFFF;
        if (colored && (typeMask & 0x8) == 0) {
            return false; // 彩色弹幕被屏蔽
        }
        // 显示区域（顶部锚定）：滚动泳道分布与底部弹幕锚点均限制在区域内
        float areaFrac = displayArea == 0 ? 0.25f : (displayArea == 1 ? 0.5f : 1.0f);
        float areaH = h * areaFrac;
        long duration;
        float y;
        if (fixed) {
            duration = FIXED_DURATION_MS;
            long[] lanes = it.mode == 5 ? topLaneFree : bottomLaneFree;
            int lane = -1;
            for (int i = 0; i < FIXED_LANES; i++) {
                if (lanes[i] <= clockMs) {
                    lane = i;
                    break;
                }
            }
            if (lane < 0) {
                return false; // 固定泳道全忙：丢弃
            }
            // 固定弹幕占满整个展示时长（+间隙）才释放泳道；
            // 提前释放会让同轨下一条与其重叠。
            lanes[lane] = clockMs + FIXED_DURATION_MS + LANE_GAP_MS;
            float band = size * 1.35f;
            y = it.mode == 5
                    ? band * lane + size
                    : areaH - band * lane - size * 0.55f;
        } else {
            duration = (long) (SCROLL_DURATION_MS * speedFactor);
            int laneCount = Math.max(3, Math.min(MAX_SCROLL_LANES,
                    (int) (areaH / (size * 1.4f))));
            int lane = -1;
            for (int i = 0; i < laneCount; i++) {
                if (laneFreeClock[i] <= clockMs) {
                    lane = i;
                    break;
                }
            }
            if (lane < 0) {
                return false; // 无空泳道：丢弃
            }
            // 轨道独占：滚动弹幕驶屏时长 = SCROLL_DURATION × 速度倍率（与文本宽度无关），
            // 上一条完全驶离前本条不得进入同轨——否则更快（更宽）的本条会追尾重叠。
            // 占轨 = 完整驶屏时长 + 最小间隙；同刻多余弹幕走「超限丢弃」策略。
            long occupy = duration + LANE_GAP_MS;
            laneFreeClock[lane] = clockMs + occupy;
            y = lane * (size * 1.4f) + size;
        }

        ActiveDanmaku a = acquireSlot();
        if (a == null) {
            return false;
        }
        a.item = it;
        a.textSize = size;
        a.textWidth = tw;
        a.spawnClock = clockMs;
        a.durationMs = duration;
        a.fixed = fixed;
        a.y = y;
        spawnedTotal++;
        if (spawnedTotal % 50 == 0) {
            Log.i(TAG, "spawned total=" + spawnedTotal + ", active=" + activeCount);
        }
        return true;
    }

    /** 取一个空闲槽位（不变量：pool[0..activeCount) 全部在用，[activeCount..MAX) 为 null）。 */
    private ActiveDanmaku acquireSlot() {
        if (activeCount < MAX_ACTIVE) {
            return pool[activeCount++];
        }
        return null;
    }

    /** 清理过期在屏弹幕（紧凑数组：与末位交换）。返回是否有变化。 */
    private boolean expireActive() {
        boolean changed = false;
        for (int i = 0; i < activeCount; i++) {
            ActiveDanmaku a = pool[i];
            if (a.item == null) {
                continue;
            }
            if (clockMs - a.spawnClock >= a.durationMs) {
                releaseSlot(i);
                changed = true;
                i--; // 交换过来的元素重查
            }
        }
        return changed;
    }

    private void releaseSlot(int i) {
        pool[i].item = null;
        int last = activeCount - 1;
        if (i != last) {
            ActiveDanmaku tmp = pool[i];
            pool[i] = pool[last];
            pool[last] = tmp;
        }
        pool[last].item = null;
        activeCount--;
    }

    private void releaseAll() {
        for (int i = 0; i < activeCount; i++) {
            pool[i].item = null;
        }
        activeCount = 0;
    }

    private void resetLanes() {
        Arrays.fill(laneFreeClock, 0);
        Arrays.fill(topLaneFree, 0);
        Arrays.fill(bottomLaneFree, 0);
    }

    /** 第一个 progressMs > pos 的下标（双指针硬对齐用）。 */
    private int upperBound(long posMs) {
        int lo = 0;
        int hi = items.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (items.get(mid).progressMs <= posMs) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    // ---------------------------------------------------------------- 绘制

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!danmakuEnabled || activeCount == 0 || clockMs < 0) {
            return;
        }
        int w = getWidth();
        for (int i = 0; i < activeCount; i++) {
            ActiveDanmaku a = pool[i];
            if (a.item == null) {
                continue;
            }
            long age = clockMs - a.spawnClock;
            if (age < 0) {
                age = 0;
            }
            if (age >= a.durationMs) {
                continue; // 待帧循环清理
            }
            float x;
            if (a.fixed) {
                x = (w - a.textWidth) / 2f;
            } else {
                x = w - (age / (float) a.durationMs) * (w + a.textWidth);
            }
            if (x + a.textWidth < 0 || x > w) {
                continue;
            }
            int color = a.item.color;
            if (color == 0) {
                color = Color.WHITE;
            }
            if ((color >>> 24) == 0) {
                color |= 0xFF000000; // 无 alpha 位的 RGB：视为不透明，避免 setColor 后全透明
            }
            // 不透明度设置：文字按百分比；描边按同比例缩放（P3-12：基准 0xE6 描边观感）。
            // 注意 setAlpha 必须在 setColor 之后（setColor 会重置 alpha 通道）。
            textPaint.setColor(color);
            textPaint.setAlpha((opacityPercent * 255) / 100);
            strokePaint.setColor(0xE6000000);
            strokePaint.setAlpha((int) (0xE6 * opacityPercent / 100f));
            strokePaint.setTextSize(a.textSize);
            // P3-12：描边宽度微调 Math.max(2.0f, size/10)（原 1.5/12），亮色画面更清晰。
            strokePaint.setStrokeWidth(Math.max(2.0f, a.textSize / 10f));
            textPaint.setTextSize(a.textSize);
            textPaint.setColor(color);
            canvas.drawText(a.item.text, x, a.y, strokePaint);
            canvas.drawText(a.item.text, x, a.y, textPaint);
        }
        // 重叠统计（验证「同刻每条滚动弹幕独占轨道」）：每 5s 节流输出一次。
        long nowUptime = android.os.SystemClock.uptimeMillis();
        if (nowUptime - lastOverlapLogUptimeMs >= 5_000L) {
            lastOverlapLogUptimeMs = nowUptime;
            Log.i(TAG, "overlap-check: active=" + activeCount
                    + ", sameLaneOverlapPairs=" + countSameLaneOverlapPairs(w)
                    + ", droppedSpawns=" + droppedSpawns);
        }
    }

    /**
     * 统计在屏滚动弹幕中「同泳道且 x 区间相交」的对数。
     * 正常应为 0：同刻弹幕各自占轨，超限者已在 spawn 阶段丢弃。
     */
    private int countSameLaneOverlapPairs(int w) {
        int pairs = 0;
        for (int i = 0; i < activeCount; i++) {
            ActiveDanmaku a = pool[i];
            if (a.item == null || a.fixed) {
                continue;
            }
            long age = clockMs - a.spawnClock;
            if (age < 0 || age >= a.durationMs) {
                continue;
            }
            float xa = w - (age / (float) a.durationMs) * (w + a.textWidth);
            if (xa + a.textWidth < 0 || xa > w) {
                continue; // 已驶出屏幕
            }
            for (int j = i + 1; j < activeCount; j++) {
                ActiveDanmaku b = pool[j];
                if (b.item == null || b.fixed || Math.abs(b.y - a.y) > 0.5f) {
                    continue; // 不同泳道（y 由泳道号唯一决定）
                }
                long ageB = clockMs - b.spawnClock;
                float xb = w - (ageB / (float) b.durationMs) * (w + b.textWidth);
                if (xa + a.textWidth > xb && xb + b.textWidth > xa) {
                    pairs++; // 同轨 x 区间相交 = 重叠
                }
            }
        }
        return pairs;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        // 尺寸变化：泳道几何/发射测量基准改变（布局完成后 spawn 才能拿到 w/h>0），按需唤醒。
        wakeFromIdle();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        lastFrameUptimeMs = 0;
        scheduleFrameIfActive();
    }

    @Override
    protected void onDetachedFromWindow() {
        loopScheduled = false;
        super.onDetachedFromWindow();
    }
}