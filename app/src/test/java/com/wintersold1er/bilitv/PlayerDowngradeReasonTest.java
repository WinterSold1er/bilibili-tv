package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * fix-4003 downgraded 分支文案语义纯函数单测（worker-fix-msg2；reviewer 门禁
 * 项：禁止文案撒谎）。
 *
 * <p>{@link PlayerActivity#downgradeReason} 对 downgraded（原最优轨被过滤
 * 降档）的三类成因判定胶囊文案，与 {@link PlayerActivity#rejectedPickReason}
 * 对称：
 * <ul>
 *   <li>运行时黑名单过滤（该族此前播放异常）→ HW_UNSTABLE：入黑名单只证明该族
 *       运行时真实失败过（硬解或软解侧，不证明尝试过其硬解），但本分支文案
 *       「该编码清晰度播放异常」不断言硬/软解归因，两种情形均成立；说「设备
 *       不支持该编码硬解」才撒谎——硬解可能存在，只是此前运行时翻车；</li>
 *   <li>设备静态能力无该族硬解 → NO_HW：才允许说「不支持硬解」；</li>
 *   <li>原因不可断言（编码族无法识别 / 能力 UNKNOWN 且无黑名单实证）→
 *       UNKNOWN：中性文案。</li>
 * </ul>
 *
 * <p>本测试钉死「黑名单降档被误说成不支持硬解」的回归：pickDashVideo 的
 * 运行时黑名单过滤与静态硬解过滤都会产生 downgraded=true，旧 prepareDash
 * 对二者一律显示「设备不支持该编码硬解」。
 */
public class PlayerDowngradeReasonTest {

    /** 与 PlayerActivity 私有硬解能力位定义一致（HW_CAP_AVC/HEVC/AV01、HW_CAPS_UNKNOWN）。 */
    private static final int CAP_AVC = 0x1;
    private static final int CAP_HEVC = 0x2;
    private static final int CAP_AV01 = 0x4;
    private static final int CAPS_UNKNOWN = -1;

    /** 黑名单过滤导致降档（硬解能力存在/不可断言）→ 不得说「不支持硬解」。 */
    @Test
    public void runtimeBlacklist_isHwUnstable() {
        // 硬解能力存在且该族入黑名单 → 运行时实证优先。
        assertEquals(PlayerActivity.DOWNGRADE_REASON_HW_UNSTABLE,
                PlayerActivity.downgradeReason(CAP_HEVC, CAP_AVC | CAP_HEVC, CAP_HEVC));
        // 静态扫描称该族无硬解、但黑名单里有它：入黑名单=该族运行时真实失败过
        // （本例失败在软解侧），但本分支文案「该编码清晰度播放异常」不断言
        // 硬/软解归因，仍成立 → 运行时证据优先于静态能力推断，不得落 NO_HW。
        assertEquals(PlayerActivity.DOWNGRADE_REASON_HW_UNSTABLE,
                PlayerActivity.downgradeReason(CAP_HEVC, CAP_AVC, CAP_HEVC));
    }

    /** 能力 UNKNOWN（硬解过滤未启用）时黑名单仍生效且是唯一起因 → 仍断言异常。 */
    @Test
    public void capsUnknownWithBlacklist_isHwUnstable() {
        assertEquals(PlayerActivity.DOWNGRADE_REASON_HW_UNSTABLE,
                PlayerActivity.downgradeReason(CAP_AV01, CAPS_UNKNOWN, CAP_AV01));
    }

    /** 设备静态能力无该族硬解且无黑名单 → 才允许说「不支持硬解」。 */
    @Test
    public void noHwWithoutBlacklist_isNoHw() {
        assertEquals(PlayerActivity.DOWNGRADE_REASON_NO_HW,
                PlayerActivity.downgradeReason(CAP_HEVC, CAP_AVC, 0));
        assertEquals(PlayerActivity.DOWNGRADE_REASON_NO_HW,
                PlayerActivity.downgradeReason(CAP_AV01, CAP_AVC | CAP_HEVC, CAP_AVC));
    }

    /** 编码族无法识别（capBit=0）→ 黑名单滤不掉它，原因不可断言。 */
    @Test
    public void unknownCodecFamily_isUnknown() {
        assertEquals(PlayerActivity.DOWNGRADE_REASON_UNKNOWN,
                PlayerActivity.downgradeReason(0, CAP_AVC | CAP_HEVC, CAP_AVC | CAP_HEVC));
    }

    /** 能力 UNKNOWN 且无黑名单实证 → 理论到不了 downgraded 分支（不过滤）；到达时不得断言成因。 */
    @Test
    public void capsUnknownWithoutBlacklist_isUnknown() {
        assertEquals(PlayerActivity.DOWNGRADE_REASON_UNKNOWN,
                PlayerActivity.downgradeReason(CAP_HEVC, CAPS_UNKNOWN, 0));
    }

    /** 硬解存在且稳定 → 理论到不了 downgraded 分支；到达时原因不可断言，落中性。 */
    @Test
    public void hwSupportedAndStable_isUnknown() {
        assertEquals(PlayerActivity.DOWNGRADE_REASON_UNKNOWN,
                PlayerActivity.downgradeReason(CAP_AVC, CAP_AVC | CAP_HEVC, 0));
    }
}
