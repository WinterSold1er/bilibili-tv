package com.wintersold1er.bilitv;

/**
 * pgcstruct-p1：内容页统一生命周期接口。
 *
 * <p>MainActivity 的 feedPages 原类型为 {@code FeedPage<?>[]}，仅覆盖 FeedPage 系
 * 页面；分区页（PGC 入口行+行卡+右侧详情）、在追页（左竖 tab）、频道页（左 chips）
 * 为独立组件，不是 FeedPage 子类。抽出本接口后 MainActivity 以最小改动同时持有
 * 两类页面（selectTab 启动、isCurrentPageAtTop 顶部判断走同一入口）。</p>
 */
public interface PageController {

    /** 选中 tab 时触发：重置并加载第 1 页（幂等，重复调用安全）。 */
    void start();

    /** 内容是否位于顶部（焦点在内容区按 UP 时决定是否回 tab 行）。 */
    boolean isAtTop();
}