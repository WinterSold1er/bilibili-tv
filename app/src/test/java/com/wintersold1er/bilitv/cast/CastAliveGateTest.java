package com.wintersold1er.bilitv.cast;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * {@link CastAliveGate#allowAliveSend} 纯函数单测（reviewer-23 N1：alive/byebye
 * 跨线程次序窗口加固）：正常允许 / 纪元迁移 / 销毁 / 无 IP / 无 LOCATION 五类
 * 判定口径与合取组合、int 回绕防御。全部真实断言，无 mock。
 */
public class CastAliveGateTest {

    private static final String LAN_IP = "192.168.31.42";

    // ---------------------------------------------------------------- 允许路径

    @Test
    public void normalStateAllowsSend() {
        // 正常周期 alive：发送全程无广播状态迁移（纪元不变）
        assertTrue(CastAliveGate.allowAliveSend(3, 3, LAN_IP, false, false));
        // 服务启动首播（纪元尚为 0）同样允许
        assertTrue(CastAliveGate.allowAliveSend(0, 0, LAN_IP, false, false));
        // 高纪元值（多次网络切换后）无迁移同样允许
        assertTrue(CastAliveGate.allowAliveSend(17, 17, LAN_IP, false, false));
    }

    // ---------------------------------------------------------------- 纪元迁移

    @Test
    public void epochTransitionAbandonsSend() {
        // 发送期间发生迁移（UPDATE/SUPPRESS/onDestroy 任一线程自增纪元）：
        // 本次 alive 基于旧状态构造，必须放弃——不得晚于 byebye 发出
        assertFalse(CastAliveGate.allowAliveSend(3, 4, LAN_IP, false, false));
        // 判定不依赖迁移方向（任意不等即放弃）
        assertFalse(CastAliveGate.allowAliveSend(4, 3, LAN_IP, false, false));
        // 多步迁移（发送期间连续两次事件）同样检出
        assertFalse(CastAliveGate.allowAliveSend(3, 5, LAN_IP, false, false));
    }

    @Test
    public void epochWraparoundStillDetected() {
        // int 溢出回绕（Integer.MAX_VALUE 自增 → MIN_VALUE）：!= 判定不受
        // 单调性影响，迁移仍可检出
        assertFalse(CastAliveGate.allowAliveSend(Integer.MAX_VALUE, Integer.MIN_VALUE,
                LAN_IP, false, false));
        // 回绕后两次读取一致（无迁移）：允许
        assertTrue(CastAliveGate.allowAliveSend(Integer.MIN_VALUE, Integer.MIN_VALUE,
                LAN_IP, false, false));
    }

    // ---------------------------------------------------------------- 销毁

    @Test
    public void destroyedAbandonsSend() {
        // onDestroy 置位：即使纪元尚未被复查到（两字段写序间隙），也不应再发
        // 任何公告——byebye 之后的 alive 会令控制点误判在线
        assertFalse(CastAliveGate.allowAliveSend(3, 3, LAN_IP, true, false));
    }

    // ---------------------------------------------------------------- 无 IP

    @Test
    public void missingLanIpAbandonsSend() {
        // 无投屏可达 LAN IP：绝不广播（127.0.0.1 占位对控制点不可达）
        assertFalse(CastAliveGate.allowAliveSend(3, 3, null, false, false));
        // 空串为防御口径，与 null 同义（与 CastNetworkChange.isUsable 一致）
        assertFalse(CastAliveGate.allowAliveSend(3, 3, "", false, false));
    }

    // ---------------------------------------------------------------- 无 LOCATION

    @Test
    public void missingLocationAbandonsSend() {
        // 无 LOCATION（SUPPRESS 已置空 locationUrl / HTTP 未就绪）：无公告可发
        assertFalse(CastAliveGate.allowAliveSend(3, 3, LAN_IP, false, true));
    }

    // ---------------------------------------------------------------- 合取组合

    @Test
    public void anyUnmetConditionAloneAbandons() {
        // 判定为合取口径：任一条件不满足即放弃，其余条件「看起来正常」不豁免
        // 纪元一致但已销毁
        assertFalse(CastAliveGate.allowAliveSend(3, 3, LAN_IP, true, false));
        // 未销毁但无 LOCATION
        assertFalse(CastAliveGate.allowAliveSend(3, 3, LAN_IP, false, true));
        // 未销毁、有 LOCATION 但无 IP
        assertFalse(CastAliveGate.allowAliveSend(3, 3, null, false, false));
        // 多条件同时不满足（迁移 + 销毁 + 无 LOCATION 叠加）仍放弃
        assertFalse(CastAliveGate.allowAliveSend(3, 4, LAN_IP, true, true));
    }
}