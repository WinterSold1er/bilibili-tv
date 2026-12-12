package com.wintersold1er.bilitv.cast;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * {@link CastReplyGate#allowDelayedReply} 纯函数单测（reviewer-24 N2：M-SEARCH
 * 延迟应答状态复查）：正常允许 / 纪元迁移 / LOCATION 变化 / 销毁 / 无 IP /
 * LOCATION 缺失与 null 组合、值相等（非引用）口径、int 回绕防御。全部真实
 * 断言，无 mock。
 */
public class CastReplyGateTest {

    private static final String LAN_IP = "192.168.31.42";
    private static final String LOC_OLD =
            "http://192.168.31.42:9012/bilibili/description.xml";
    private static final String LOC_NEW =
            "http://10.0.0.7:9012/bilibili/description.xml";

    // ---------------------------------------------------------------- 允许路径

    @Test
    public void normalStateAllowsDelayedReply() {
        // 正常延迟应答：延迟窗口内无广播状态迁移（纪元不变、LOCATION 不变）
        assertTrue(CastReplyGate.allowDelayedReply(3, 3, LAN_IP, false,
                LOC_OLD, LOC_OLD));
        // 服务启动后首次调度（纪元尚为 0）同样允许
        assertTrue(CastReplyGate.allowDelayedReply(0, 0, LAN_IP, false,
                LOC_OLD, LOC_OLD));
        // 高纪元值（多次网络切换后）无迁移同样允许
        assertTrue(CastReplyGate.allowDelayedReply(17, 17, LAN_IP, false,
                LOC_NEW, LOC_NEW));
    }

    @Test
    public void locationComparisonIsByValueNotIdentity() {
        // 身份复查为 equals 值比较：同内容不同 String 实例（volatile 字段跨线程
        // 重读可能产生新实例）仍判定为同一 LOCATION，正常路径放行
        String sameContent = new String(LOC_OLD);
        assertTrue(CastReplyGate.allowDelayedReply(3, 3, LAN_IP, false,
                LOC_OLD, sameContent));
        assertTrue(CastReplyGate.allowDelayedReply(3, 3, LAN_IP, false,
                sameContent, LOC_OLD));
    }

    // ---------------------------------------------------------------- 纪元迁移

    @Test
    public void epochTransitionDropsReply() {
        // 延迟窗口内发生迁移（UPDATE/SUPPRESS/onDestroy 任一线程自增纪元）：
        // 应答基于旧状态构造，必须丢弃
        assertFalse(CastReplyGate.allowDelayedReply(3, 4, LAN_IP, false,
                LOC_OLD, LOC_OLD));
        // 判定不依赖迁移方向（任意不等即丢弃）
        assertFalse(CastReplyGate.allowDelayedReply(4, 3, LAN_IP, false,
                LOC_OLD, LOC_OLD));
        // 多步迁移（窗口内连续两次事件）同样检出
        assertFalse(CastReplyGate.allowDelayedReply(3, 5, LAN_IP, false,
                LOC_OLD, LOC_OLD));
    }

    @Test
    public void epochWraparoundStillDetected() {
        // int 溢出回绕（Integer.MAX_VALUE 自增 → MIN_VALUE）：!= 判定不受
        // 单调性影响，迁移仍可检出
        assertFalse(CastReplyGate.allowDelayedReply(Integer.MAX_VALUE,
                Integer.MIN_VALUE, LAN_IP, false, LOC_OLD, LOC_OLD));
        // 回绕后两次读取一致（无迁移）：允许
        assertTrue(CastReplyGate.allowDelayedReply(Integer.MIN_VALUE,
                Integer.MIN_VALUE, LAN_IP, false, LOC_OLD, LOC_OLD));
    }

    // ---------------------------------------------------------------- LOCATION 变化

    @Test
    public void locationChangeDropsReply() {
        // UPDATE 迁移（IP 更换 → LOCATION 身份已变）：即使纪元判定被撕裂读
        // 误放行（判定先读 epoch 后读 locationUrl，迁移恰落在两次读之间 →
        // 旧纪元+新 LOCATION），身份复查仍须丢弃
        assertFalse(CastReplyGate.allowDelayedReply(3, 3, LAN_IP, false,
                LOC_OLD, LOC_NEW));
        // 常规形态：纪元已变 + LOCATION 已变（双重不满足）同样丢弃
        assertFalse(CastReplyGate.allowDelayedReply(3, 4, LAN_IP, false,
                LOC_OLD, LOC_NEW));
        // 反向变化（新→旧，如网络回切）同样检出
        assertFalse(CastReplyGate.allowDelayedReply(3, 3, LAN_IP, false,
                LOC_NEW, LOC_OLD));
    }

    // ---------------------------------------------------------------- 销毁

    @Test
    public void destroyedDropsReply() {
        // onDestroy 置位：即使纪元尚未被复查到（destroyed 先行、epoch++ 的
        // 写序间隙），也不应再应答——byebye 之后的应答会令控制点误判在线
        // 并拉取已停止的 HTTP
        assertFalse(CastReplyGate.allowDelayedReply(3, 3, LAN_IP, true,
                LOC_OLD, LOC_OLD));
    }

    // ---------------------------------------------------------------- 无 IP

    @Test
    public void missingLanIpDropsReply() {
        // 无投屏可达 LAN IP：捕获的 LOCATION 不可达，丢弃
        assertFalse(CastReplyGate.allowDelayedReply(3, 3, null, false,
                LOC_OLD, LOC_OLD));
        // 空串为防御口径，与 null 同义（与 CastAliveGate 一致）
        assertFalse(CastReplyGate.allowDelayedReply(3, 3, "", false,
                LOC_OLD, LOC_OLD));
    }

    // ---------------------------------------------------------------- LOCATION 缺失 / null 组合

    @Test
    public void missingCurrentLocationDropsReply() {
        // SUPPRESS 已置空 locationUrl / HTTP 未就绪：无有效描述可指，丢弃
        assertFalse(CastReplyGate.allowDelayedReply(3, 3, LAN_IP, false,
                LOC_OLD, null));
    }

    @Test
    public void nullCapturedLocationDropsReply() {
        // 防御口径：捕获值为 null 时身份无法验证，不发送（调用方入口守卫
        // 保证正常路径不会传 null）
        assertFalse(CastReplyGate.allowDelayedReply(3, 3, LAN_IP, false,
                null, LOC_OLD));
        assertFalse(CastReplyGate.allowDelayedReply(3, 3, LAN_IP, false,
                null, null));
    }

    // ---------------------------------------------------------------- 合取组合

    @Test
    public void anyUnmetConditionAloneDrops() {
        // 判定为合取口径：任一条件不满足即丢弃，其余条件「看起来正常」不豁免
        // 纪元一致但已销毁
        assertFalse(CastReplyGate.allowDelayedReply(3, 3, LAN_IP, true,
                LOC_OLD, LOC_OLD));
        // 未销毁但当前 LOCATION 已置空
        assertFalse(CastReplyGate.allowDelayedReply(3, 3, LAN_IP, false,
                LOC_OLD, null));
        // 未销毁、LOCATION 在但无 IP
        assertFalse(CastReplyGate.allowDelayedReply(3, 3, null, false,
                LOC_OLD, LOC_OLD));
        // 纪元一致但 LOCATION 已变
        assertFalse(CastReplyGate.allowDelayedReply(3, 3, LAN_IP, false,
                LOC_OLD, LOC_NEW));
        // 多条件同时不满足（迁移 + 销毁 + 无 IP + LOCATION 变化叠加）仍丢弃
        assertFalse(CastReplyGate.allowDelayedReply(3, 4, null, true,
                LOC_OLD, LOC_NEW));
    }
}