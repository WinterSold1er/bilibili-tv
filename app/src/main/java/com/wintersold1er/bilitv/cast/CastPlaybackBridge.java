package com.wintersold1er.bilitv.cast;

import androidx.annotation.Nullable;

/**
 * 投屏播放桥接：DlnaCastService（控制点指令源）↔ PlayerActivity（直链播放态）
 * 的单例通道。服务侧经 {@link #getController()} 取当前直链播放控制器，
 * 1Hz 低频轮询位置/时长/状态（GetPositionInfo/GetTransportInfo 数据源），
 * 指令（Play/Pause/Stop/Seek）直达控制器。
 *
 * <p>生命周期契约：PlayerActivity 仅在「URL 直链播放模式」attach，
 * onDestroy/切出直链模式必 detach（服务侧持 Activity 引用，漏 detach
 * = 泄漏 + 对已销毁播放器的指令）。attach 互斥：后 attach 者顶替前者
 * （singleTop 复用场景：新投屏 URL 顶掉旧内容）。
 */
public final class CastPlaybackBridge {

    /**
     * 播放器控制器接口：PlayerActivity 直链模式实现，委托 ExoPlayer。
     * 全部方法由服务侧单线程（轮询/指令处理）或主线程调用，实现方自行
     * 保证线程安全（PlayerActivity 侧经 handler post 到主线程）。
     */
    public interface Controller {
        /** 恢复播放（Play）。 */
        void castPlay();

        /** 暂停（Pause）。 */
        void castPause();

        /** 停止（Stop）。 */
        void castStop();

        /** 跳转（Seek，毫秒）。 */
        void castSeek(long positionMs);

        /** 当前播放位置（毫秒）；未就绪 → 0。 */
        long castPositionMs();

        /** 当前媒体时长（毫秒）；未知/TIME_UNSET → 0。 */
        long castDurationMs();

        /**
         * 播放器状态映射：{@link DlnaProtocol#STATE_PLAYING} /
         * {@link DlnaProtocol#STATE_PAUSED_PLAYBACK} /
         * {@link DlnaProtocol#STATE_TRANSITIONING} / {@link DlnaProtocol#STATE_STOPPED}。
         */
        String castTransportState();

        /**
         * 播放器当前内容的直链 URL；非直链模式（或尚未进入）→ null。
         * 服务侧 avPlay 据此判定：目标 URI 与播放器当前内容一致 → 指令直达
         * （resume/replay）；不一致（Set 换了新直链）或无控制器 → 走 Intent
         * 投递（onNewIntent 判变切内容），避免「Set 新 URL + Play 仍播旧内容」。
         */
        @Nullable
        String castCurrentUri();
    }

    private static volatile CastPlaybackBridge sInstance;

    private Controller controller;

    private CastPlaybackBridge() {
    }

    public static CastPlaybackBridge get() {
        if (sInstance == null) {
            synchronized (CastPlaybackBridge.class) {
                if (sInstance == null) {
                    sInstance = new CastPlaybackBridge();
                }
            }
        }
        return sInstance;
    }

    /** 注册控制器（互斥顶替）；null 忽略。 */
    public synchronized void attach(Controller c) {
        if (c != null) {
            controller = c;
        }
    }

    /** 注销：仅当当前注册者恰为给定实例时清除（防旧实例 onDestroy 误删新实例）。 */
    public synchronized void detach(Controller c) {
        if (c != null && controller == c) {
            controller = null;
        }
    }

    /** 当前控制器；无 → null。 */
    public synchronized Controller getController() {
        return controller;
    }
}