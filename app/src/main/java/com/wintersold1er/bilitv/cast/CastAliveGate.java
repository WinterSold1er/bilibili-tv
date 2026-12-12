package com.wintersold1er.bilitv.cast;

/**
 * 「是否允许发送 ssdp:alive」判定（纯函数，无 Android 依赖，JVM 可单测）。
 *
 * <p><b>缺陷背景（reviewer-23 N1）</b>：15s alive 调度线程（bilitv-cast-sched）、
 * 网络回调线程（UPDATE 重播 / SUPPRESS byebye 突发）与 onDestroy（主线程）并发。
 * onDestroy 的 stopScheduler 用 cancel(false)+shutdownNow 不等待在途 alive 任务，
 * SUPPRESS byebye 突发又在另一线程——极端窗口内一条在途 alive 可能晚于 byebye
 * 发出，令控制点短暂误判在线（max-age=30 过期可自愈，但违背 UPnP DA 1.1
 * §1.3.2 下线声明语义：byebye 之后不应再有 alive）。
 *
 * <p><b>修复口径</b>：DlnaCastService 维护 volatile stateEpoch（广播状态纪元）：
 * 每次广播状态迁移自增——UPDATE/SUPPRESS（网络回调线程，ipLock 内 locationUrl
 * 更新后自增）与 onDestroy（主线程，随 destroyed 置位一并自增）。sendAliveNotify
 * 入口捕获纪元（epochAtStart），每包发送前经本判定复查：epochNow != epochAtStart
 * 即发送期间发生了状态迁移，该 alive 基于旧状态构造，立即放弃（仅 debug 日志），
 * 令 byebye 之后的新状态公告（UPDATE 重播）或下线声明（byebye）不被过期 alive
 * 抢跑。
 *
 * <p><b>残余窗口</b>：判定通过到 socket.send 生效之间存在微秒级 check-then-act
 * 间隙（并发迁移 + byebye 发出 + 本包发送恰在间隙内完成才可抢跑）。清零需对
 * 发送路径加锁串行化 alive/byebye（网络回调线程将被突发时长阻塞 ~120ms+）或
 * 引入有序发送队列，均超出最小加固范围。
 *
 * <p><b>残余窗口后果（reviewer-24 N1）</b>：其一为「byebye 之后的 alive 抢跑」
 * （控制点短暂误判在线）；其二为「基于旧 LOCATION 的 alive 晚于 UPDATE 重播
 * 到达」——判定实参自左向右求值（epoch 读先于 locationUrl 读），迁移（locationUrl
 * 写毕、epoch++ 未执行）恰落在两次读之间的间隙时，旧纪元判定误放行，而 alive
 * 报文按入口捕获的旧 loc 构造，控制点短暂重新缓存旧 LOCATION，由其下一轮 15s
 * alive 或 max-age=30 过期自愈。M-SEARCH 延迟应答侧的同类后果（旧 LOCATION
 * 应答晚于状态迁移，窗口 ≤3s）已由 {@link CastReplyGate} 身份复查闭合
 * （reviewer-24 N2，见 DlnaCastService.handleSsdpDatagram）。极端情形下控制点
 * 仍按 max-age=30 过期自愈，语义与加固前一致（详见 DlnaCastService.sendAliveNotify
 * 注释）。
 */
public final class CastAliveGate {

    private CastAliveGate() {
    }

    /**
     * 判定是否允许本次 alive 发送。以下四条<b>全部</b>满足才允许（合取口径，
     * 任一不满足即放弃）：
     * <ul>
     *   <li>未销毁：destroyed=false（onDestroy 置位后服务已退出，不应再发任何
     *       公告——即使纪元尚未被复查到）；</li>
     *   <li>LOCATION 可用：locationUrlNull=false（无 LOCATION 则无公告可发，
     *       SUPPRESS 置空 locationUrl / HTTP 未就绪两种来源）；</li>
     *   <li>LAN IP 可用：lanIp 非 null 且非空串（与 {@link CastNetworkChange}
     *       的「空串为防御口径，与 null 同义」一致；无投屏可达地址绝不广播，
     *       127.0.0.1 占位对控制点不可达。正常路径 locationUrl 非 null 蕴含
     *       lanIp 可用，此项为 ipLock 写序间隙的防御性复查）；</li>
     *   <li>纪元未变：epochAtStart == epochNow。不等即发送期间发生了广播状态
     *       迁移（UPDATE/SUPPRESS/onDestroy 任一线程自增），本次 alive 基于
     *       旧状态构造，放弃发送让位于新状态的重播或下线声明。int 回绕
     *       （Integer.MAX_VALUE 溢出）不影响 != 判定，迁移仍可检出。</li>
     * </ul>
     *
     * @param epochAtStart 发送路径入口捕获的 stateEpoch 快照
     * @param epochNow     本次判定时刻重读的 stateEpoch
     * @param lanIp        当前 LAN IP（findLanIp 契约：null 或合法 IPv4；空串
     *                     为防御口径，与 null 同义）
     * @param destroyed    onDestroy 是否已置位
     * @param locationUrlNull 当前 locationUrl 是否为 null（无 LOCATION）
     * @return true = 允许发送本包 alive；false = 放弃（调用方记 debug 日志）
     */
    public static boolean allowAliveSend(int epochAtStart, int epochNow,
            String lanIp, boolean destroyed, boolean locationUrlNull) {
        if (destroyed) {
            return false;
        }
        if (locationUrlNull) {
            return false;
        }
        if (lanIp == null || lanIp.isEmpty()) {
            return false;
        }
        return epochAtStart == epochNow;
    }
}