package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * fix-4003 rejected 分支文案语义纯函数单测（worker-fix-msg；reviewer 门禁项：
 * 禁止文案撒谎）。
 *
 * <p>{@link PlayerActivity#rejectedPickReason} 对 rejected（候选轨全被过滤）的
 * 成因判定胶囊文案，判定序=运行时实证优先（与 {@link PlayerActivity#downgradeReason}
 * 同序，先于能力 UNKNOWN 守卫）：
 * <ul>
 *   <li>该族已入黑名单（运行时真实失败过——硬解或软解侧，入黑名单不证明尝试过
 *       其硬解）：设备能力声明有该族硬解 → HW_UNSTABLE（「硬解此前播放异常」
 *       成立）；无硬解声明/能力 UNKNOWN → RUNTIME_FAILED（只说「此前播放异常」，
 *       「硬解异常」撒谎）；两态均不得落 SW_DECODING——该族运行时已失败过，
 *       重 prepare 同族是无效循环（decoderFallbackDashCallback 据此改走降档）；</li>
 *   <li>未入黑名单、无该族硬解且平台实证存在该族软解组件 → SW_DECODING：只有
 *       该情形才允许说「已切换软解播放」（media3 逐个回退到软解组件，真实走软解）；</li>
 *   <li>原因不可断言 → UNKNOWN：中性文案。</li>
 * </ul>
 *
 * <p>本测试钉死两条「文案撒谎回归」：旧 prepareDash 对一切 rejected 显示
 * 「设备不支持该编码硬解，已使用软解播放」——无软解组件实证也宣称软解；黑名单
 * 场景硬解明明存在却说「不支持」。以及 worker-fix-player 修正的错误前提：
 * 「入黑名单=尝试过其硬解」不成立（无硬解声明的设备软解翻车同样入黑名单），
 * HW_UNSTABLE 的「硬解」断言必须以设备能力声明为前提。
 */
public class PlayerRejectedReasonTest {

    /** 与 PlayerActivity 私有硬解能力位定义一致（HW_CAP_AVC/HEVC/AV01、HW_CAPS_UNKNOWN）。 */
    private static final int CAP_AVC = 0x1;
    private static final int CAP_HEVC = 0x2;
    private static final int CAP_AV01 = 0x4;
    private static final int CAPS_UNKNOWN = -1;

    /** 无硬解 + 该族软解组件实证 + 未入黑名单 → 唯一允许断言软解的情形（三个编码族各一）。 */
    @Test
    public void noHwWithSwEvidence_isSwDecoding() {
        assertEquals(PlayerActivity.REJECTED_REASON_SW_DECODING,
                PlayerActivity.rejectedPickReason(CAP_HEVC, CAP_AVC, CAP_HEVC, 0));
        assertEquals(PlayerActivity.REJECTED_REASON_SW_DECODING,
                PlayerActivity.rejectedPickReason(CAP_AVC, CAP_HEVC | CAP_AV01, CAP_AVC, 0));
        assertEquals(PlayerActivity.REJECTED_REASON_SW_DECODING,
                PlayerActivity.rejectedPickReason(CAP_AV01, CAP_AVC | CAP_HEVC, CAP_AV01, 0));
    }

    /** 无硬解且无软解实证 → 不得宣称软解（旧实现在此撒谎「已使用软解播放」）。 */
    @Test
    public void noHwWithoutSwEvidence_isUnknown() {
        // 扫描成功但该族无软解组件（swCaps=0 是有效结论，非 UNKNOWN）。
        assertEquals(PlayerActivity.REJECTED_REASON_UNKNOWN,
                PlayerActivity.rejectedPickReason(CAP_HEVC, CAP_AVC, 0, 0));
        // 软解扫描失败（UNKNOWN）→ 按无实证处理。
        assertEquals(PlayerActivity.REJECTED_REASON_UNKNOWN,
                PlayerActivity.rejectedPickReason(CAP_HEVC, CAP_AVC, CAPS_UNKNOWN, 0));
        // 有其它族软解组件但该族没有 → 无实证。
        assertEquals(PlayerActivity.REJECTED_REASON_UNKNOWN,
                PlayerActivity.rejectedPickReason(CAP_AV01, CAP_AVC, CAP_AVC, 0));
    }

    /** 硬解存在（能力声明）且该族运行时实证不稳定（黑名单）→「硬解此前播放异常」成立。 */
    @Test
    public void hwExistsButRuntimeUnstable_isHwUnstable() {
        // AVC 硬解存在且软解组件也有，但 AVC 已入黑名单 → 运行时实证优先，
        // 不得落 SW_DECODING（重 prepare 同族仍由 media3 选硬解，「切软解」不成立）。
        assertEquals(PlayerActivity.REJECTED_REASON_HW_UNSTABLE,
                PlayerActivity.rejectedPickReason(CAP_AVC, CAP_AVC | CAP_HEVC, CAP_AVC, CAP_AVC));
    }

    /**
     * 该族已入黑名单但硬解归因不成立 → RUNTIME_FAILED（只说「此前播放异常」）。
     * 入黑名单只证明该族运行时真实失败过，不证明尝试过其硬解——无硬解声明的设备
     * 上失败发生在软解侧，说「硬解此前播放异常」撒谎；该族运行时已失败过，
     * 说「已切换软解播放」同样是无效循环的误导（调用方据此改走降档）。
     */
    @Test
    public void runtimeFailedWithoutHwClaim_isRuntimeFailed() {
        // 静态扫描称该族无硬解、软解组件存在、但黑名单里有它：此前失败在软解侧。
        assertEquals(PlayerActivity.REJECTED_REASON_RUNTIME_FAILED,
                PlayerActivity.rejectedPickReason(CAP_HEVC, CAP_AVC, CAP_HEVC, CAP_HEVC));
        // 能力 UNKNOWN + 黑名单：运行时实证优先于 UNKNOWN 守卫（与 downgradeReason
        // 同判定序）；归因不可断言硬解，只说「此前播放异常」。
        assertEquals(PlayerActivity.REJECTED_REASON_RUNTIME_FAILED,
                PlayerActivity.rejectedPickReason(CAP_HEVC, CAPS_UNKNOWN, CAP_HEVC, CAP_HEVC));
        // 黑名单优先于「无硬解且无软解实证」：实证失败在前，成因判定不依赖软解存在性。
        assertEquals(PlayerActivity.REJECTED_REASON_RUNTIME_FAILED,
                PlayerActivity.rejectedPickReason(CAP_AV01, CAP_AVC, CAP_AVC, CAP_AV01));
    }

    /** 硬解存在且稳定 → 理论到不了 rejected 分支；到达时原因不可断言，落中性。 */
    @Test
    public void hwSupportedAndStable_isUnknown() {
        assertEquals(PlayerActivity.REJECTED_REASON_UNKNOWN,
                PlayerActivity.rejectedPickReason(CAP_AVC, CAP_AVC, 0, 0));
    }

    /** 编码族无法识别（capBit=0）→ 黑名单滤不掉它，原因不可断言。 */
    @Test
    public void unknownCodecFamily_isUnknown() {
        assertEquals(PlayerActivity.REJECTED_REASON_UNKNOWN,
                PlayerActivity.rejectedPickReason(0, CAP_AVC | CAP_HEVC, CAP_AVC, CAP_AVC));
    }

    /** 硬解能力 UNKNOWN（扫描失败）且未入黑名单 → 静态能力不可断言，落中性。 */
    @Test
    public void hwCapsUnknown_isUnknown() {
        assertEquals(PlayerActivity.REJECTED_REASON_UNKNOWN,
                PlayerActivity.rejectedPickReason(CAP_HEVC, CAPS_UNKNOWN, CAP_HEVC, 0));
    }
}
