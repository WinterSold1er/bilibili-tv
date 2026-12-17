package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

/**
 * fix-4003 降级会话状态机与派发收口单测（reviewer 门禁项：预算复位 /
 * stepDown false 收口）。
 *
 * <p>覆盖：
 * <ul>
 *   <li>{@link PlayerActivity.DecoderFallbackSession}：预算准入边界（消耗到
 *       {@link PlayerActivity#MAX_DECODER_FALLBACK_ACTIONS} 即耗尽）、黑名单登记
 *       语义（已知族累积登记 / capBit=0 未知族消耗预算但不登记）、复位语义
 *       （新播放意图入口 reset 清零预算与黑名单——重试/切季/切档不继承旧会话
 *       耗尽的预算与失败编码黑名单）；</li>
 *   <li>{@link PlayerActivity#closeDecoderFallbackDispatch}：stepDownDecoderFallback
 *       返回 false（无更低档）必须执行错误页收口（loading 遮罩由 showError 收起、
 *       重试按钮可见）；true（已派发新请求）不得收口。契约执行点被全部降级重拉
 *       回调派发处共用，本测试钉死「false 被忽略时 loading 悬挂」的回归。</li>
 * </ul>
 */
public class PlayerDecoderFallbackSessionTest {

    /** 预算准入：耗尽前放行，消耗满上限即耗尽（入口检查据此落错误页）。 */
    @Test
    public void budget_admitsUntilCapThenExhausted() {
        PlayerActivity.DecoderFallbackSession session = new PlayerActivity.DecoderFallbackSession();
        assertFalse(session.budgetExhausted());
        for (int i = 1; i < PlayerActivity.MAX_DECODER_FALLBACK_ACTIONS; i++) {
            session.consumeFailure(0x1);
            assertFalse("第 " + i + " 次失败后预算不应耗尽", session.budgetExhausted());
        }
        session.consumeFailure(0x1); // 第 MAX 次消耗
        assertTrue(session.budgetExhausted());
        // 超限消耗（防御：入口被 budgetExhausted 拦截，状态本身不得溢出失效）。
        session.consumeFailure(0x1);
        assertTrue(session.budgetExhausted());
    }

    /** 黑名单登记：已知编码族按位累积；isUnstable 按族判定。 */
    @Test
    public void consumeFailure_registersKnownFamiliesAccumulating() {
        PlayerActivity.DecoderFallbackSession session = new PlayerActivity.DecoderFallbackSession();
        session.consumeFailure(0x2); // HEVC 运行时失败
        assertTrue(session.isUnstable(0x2));
        assertFalse(session.isUnstable(0x1)); // 未失败族不受牵连
        session.consumeFailure(0x1); // AVC 再失败：累积登记
        assertTrue(session.isUnstable(0x1));
        assertTrue(session.isUnstable(0x2));
        assertEquals(0x2 | 0x1, session.unstableCodecBits);
    }

    /** 未知族（capBit=0）：照常消耗预算，但不入黑名单（bit 0 过滤不掉任何轨）。 */
    @Test
    public void consumeFailure_unknownFamilyConsumesBudgetWithoutBlacklisting() {
        PlayerActivity.DecoderFallbackSession session = new PlayerActivity.DecoderFallbackSession();
        session.consumeFailure(0);
        assertEquals(1, session.actionsUsed);
        assertEquals(0, session.unstableCodecBits);
        assertFalse(session.isUnstable(0)); // capBit=0 恒 false：未知族不入黑名单口径
    }

    /** 复位语义：新播放意图（重试/切季/切档/新内容）清零预算与黑名单，给予新机会。 */
    @Test
    public void reset_clearsBudgetAndBlacklist() {
        PlayerActivity.DecoderFallbackSession session = new PlayerActivity.DecoderFallbackSession();
        for (int i = 0; i < PlayerActivity.MAX_DECODER_FALLBACK_ACTIONS; i++) {
            session.consumeFailure(0x2);
        }
        assertTrue(session.budgetExhausted());
        assertTrue(session.isUnstable(0x2));
        session.reset();
        assertFalse(session.budgetExhausted());
        assertFalse(session.isUnstable(0x2));
        assertEquals(0, session.actionsUsed);
        assertEquals(0, session.unstableCodecBits);
    }

    /** 收口契约：stepDown false（无更低档）必须执行错误页收口，恰一次。 */
    @Test
    public void closeDecoderFallbackDispatch_falseRunsErrorPage() {
        List<String> actions = new ArrayList<>();
        PlayerActivity.closeDecoderFallbackDispatch(false, () -> actions.add("error-page"));
        assertEquals(1, actions.size());
    }

    /** 收口契约：stepDown true（已派发新请求）不得收口，等重拉回调续链。 */
    @Test
    public void closeDecoderFallbackDispatch_trueKeepsDispatchedChain() {
        List<String> actions = new ArrayList<>();
        PlayerActivity.closeDecoderFallbackDispatch(true, () -> actions.add("error-page"));
        assertTrue(actions.isEmpty());
    }
}
