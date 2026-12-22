package com.wintersold1er.bilitv;

import android.view.View;

import androidx.annotation.Nullable;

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

    /**
     * 回到列表顶部（官方 MainActivity BACK → IMainPagerFragment.go2Top() 语义：
     * 非标题栏持焦时按 BACK 先把当前列表滚回 position 0，由 MainActivity 同步把
     * 焦点收回 tab 行；再按 BACK 才走退出/返回上层）。
     */
    void scrollToTop();

    /**
     * focus-nav-fix（UP 越级跳顶栏）：页面「卡内容容器」——MainActivity
     * isFocusInFirstRow 判定「持焦视图上方是否还有卡」时的枚举范围（卡片行 =
     * 容器子树内的 focusable 视图按纵向位置分组）。无卡容器语义的页面返回
     * null（判定退化为旧拦截语义：顶格即回 tab 行）。
     *
     * <p>注意：侧栏/状态层等容器外焦点不计入「上方卡」，其 UP 行为保持旧语义
     * （覆盖页护栏：minePage 等不受本接口影响）。</p>
     */
    @Nullable
    View getFeedContainer();

    /**
     * focus-nav-fix（横向抛焦点）：持焦视图 {@code focused} 是否为「无横向邻卡」
     * 的单列卡——是则 MainActivity.handleDirectionKey 的 LEFT/RIGHT 消费按键保持
     * 焦点（integrator10 单列 feed 规则），不再放行几何搜索把焦点抛出页外。
     *
     * <p>网格页（在追 4 列/影视 6 列）恒返回 false：横移由几何搜索在网格内完成。
     * 有横向邻卡的特殊行（精选页双图行、历史块入口↔历史卡）同样返回 false，
     * 保留块内横移。</p>
     */
    boolean isSingleColumnCardFocus(@Nullable View focused);
}
