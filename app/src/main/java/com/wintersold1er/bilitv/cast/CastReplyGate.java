package com.wintersold1er.bilitv.cast;

/**
 * 「是否允许发送 M-SEARCH 延迟应答」判定（纯函数，无 Android 依赖，JVM 可单测）。
 *
 * <p><b>缺陷背景（reviewer-24 N2）</b>：{@link DlnaCastService#handleSsdpDatagram}
 * 解析 M-SEARCH 时捕获 locationUrl，并在 MX 随机延迟窗口（上界 3s，见
 * {@link SsdpMessage#randomDelayCeilingMillis}）内经调度器排定延迟应答；若延迟
 * 窗口内发生广播状态迁移（网络回调线程 UPDATE/SUPPRESS、主线程 onDestroy），
 * 延迟任务仍会发出基于旧 LOCATION 构造的应答——控制点按该 LOCATION 拉取
 * description.xml：SUPPRESS 后地址已不可达、UPDATE 后设备身份已变、onDestroy
 * 后 HTTP 已停止。窗口 ≤3s，远大于 alive 纪元的微秒级残余窗口。
 *
 * <p><b>修复口径</b>：与 alive 门同一真相——{@code DlnaCastService.stateEpoch}
 * （volatile 广播状态纪元，UPDATE/SUPPRESS/onDestroy 迁移自增，见
 * {@link CastAliveGate}）。解析入口捕获纪元与应答 LOCATION（epochAtSchedule/
 * capturedLocation，先读 epoch 后读 locationUrl，读序不可交换——见类尾说明），
 * 延迟任务执行前经本判定复查：未销毁、lanIp 可用、纪元未变且当前 locationUrl
 * 与捕获值相同 → 才发送；否则丢弃（仅 debug 日志，见 DlnaCastService
 * handleSsdpDatagram）。正常路径（无迁移）恒放行，行为不变；MX 随机延迟分布
 * 不变；判定不引入任何锁。
 *
 * <p><b>为何 epoch 与 LOCATION 双查</b>：判定实参自左向右求值（stateEpoch 先于
 * locationUrl 读），写方为「先写 locationUrl、后 stateEpoch++」（volatile 写序）
 * ⇒ 「读到新纪元的线程必见新 LOCATION」——「新纪元+旧 LOCATION」组合不可观测，
 * 由 epoch 判定拦截；反向「旧纪元+新 LOCATION」在「判定先读 epoch 后读
 * locationUrl」的间隙内可观测（迁移恰落在两次读之间：epoch 判定误放行），须由
 * 身份复查（captured vs current，equals 值比较）拦截。双查合取两向闭合。
 *
 * <p><b>残余窗口</b>：check-then-act 仍非原子——判定通过到 socket.send 生效
 * 之间存在微秒级间隙，迁移恰在间隙内完成才可发出过期应答（与
 * {@link CastAliveGate} 残余窗口同量级）。清零需对发送路径加锁串行化或引入
 * 有序发送队列，超出最小加固范围；极端抢跑后果为控制点在 ≤3s 窗口内收到一条
 * 过期应答，由其下一次 M-SEARCH/alive 与 max-age=30 过期自愈，暴露面较修复前
 * （整个延迟窗口 ≤3s）已收窄至微秒级。
 */
public final class CastReplyGate {

    private CastReplyGate() {
    }

    /**
     * 判定是否允许本次延迟 M-SEARCH 应答发送。以下条件<b>全部</b>满足才允许
     * （合取口径，任一不满足即丢弃）：
     * <ul>
     *   <li>未销毁：destroyed=false（onDestroy 置位后服务已退出、byebye 已发
     *       或即将发出，不应再应答——过期应答会令控制点误判在线并拉取已停止
     *       的 HTTP；即使纪元尚未被复查到也先拒绝）；</li>
     *   <li>LAN IP 可用：lanIp 非 null 且非空串（与 {@link CastAliveGate#allowAliveSend}
     *       的「空串为防御口径，与 null 同义」一致；无投屏可达地址则捕获的
     *       LOCATION 不可达）；</li>
     *   <li>LOCATION 仍存在：currentLocation 非 null（SUPPRESS 已置空
     *       locationUrl / HTTP 未就绪，无有效描述可指）；</li>
     *   <li>纪元未变：epochAtSchedule == epochNow。不等即延迟窗口内发生了广播
     *       状态迁移（UPDATE/SUPPRESS/onDestroy 任一线程自增），本应答基于旧
     *       状态构造，丢弃让位于新状态的 alive/byebye。int 回绕
     *       （Integer.MAX_VALUE 溢出）不影响 != 判定，迁移仍可检出；</li>
     *   <li>LOCATION 未变：capturedLocation 与 currentLocation 相同（equals 值
     *       比较，非引用比较）。捕获「旧纪元+新 LOCATION」的撕裂读组合——
     *       epoch 判定单独覆盖不到的方向（见类注释「为何双查」）。调用方入口
     *       守卫保证 capturedLocation 非 null，此处 null 为防御口径：身份无法
     *       验证即不发送。</li>
     * </ul>
     *
     * @param epochAtSchedule M-SEARCH 解析入口捕获的 stateEpoch 快照
     * @param epochNow        本次判定时刻重读的 stateEpoch
     * @param lanIp           当前 LAN IP（findLanIp 契约：null 或合法 IPv4；
     *                        空串为防御口径，与 null 同义）
     * @param destroyed       onDestroy 是否已置位
     * @param capturedLocation 解析时捕获的 locationUrl（应答构造所用的身份；
     *                        调用方入口守卫保证非 null，null 为防御性拒绝）
     * @param currentLocation 本次判定时刻重读的 locationUrl（null = SUPPRESS
     *                        已置空 / HTTP 未就绪）
     * @return true = 允许发送本条延迟应答；false = 丢弃（调用方记 debug 日志）
     */
    public static boolean allowDelayedReply(int epochAtSchedule, int epochNow,
            String lanIp, boolean destroyed,
            String capturedLocation, String currentLocation) {
        if (destroyed) {
            return false;
        }
        if (lanIp == null || lanIp.isEmpty()) {
            return false;
        }
        if (currentLocation == null) {
            return false;
        }
        if (epochAtSchedule != epochNow) {
            return false;
        }
        return capturedLocation != null && capturedLocation.equals(currentLocation);
    }
}