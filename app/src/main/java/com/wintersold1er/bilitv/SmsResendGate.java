package com.wintersold1er.bilitv;

/**
 * 短信重发倒计时 gate（纯逻辑，时间由调用方注入，便于单测）：
 * 官方 PhoneNumberView 发码后 60s 倒计时内禁止重发。本类只管
 * “是否允许重发 + 剩余毫秒”，UI 倒计时文本由 Activity 刷新。
 */
public final class SmsResendGate {

    private final long intervalMs;
    private long lastSentAt; // 0 = 从未发送

    public SmsResendGate(long intervalMs) {
        if (intervalMs <= 0L) {
            throw new IllegalArgumentException("倒计时间隔无效");
        }
        this.intervalMs = intervalMs;
    }

    /** 记录一次成功发码（调用方仅在服务端返回 captcha_key 后调用）。 */
    public void recordSent(long now) {
        lastSentAt = now;
    }

    public boolean canSend(long now) {
        return remainingMs(now) <= 0L;
    }

    public long remainingMs(long now) {
        if (lastSentAt <= 0L) {
            return 0L;
        }
        return Math.max(0L, intervalMs - (now - lastSentAt));
    }

    public boolean isCoolingDown(long now) {
        return remainingMs(now) > 0L;
    }

    /** 倒计时显示秒数（向下取整：60000→60、59500→59、999→0、≤0→0）。 */
    public static int countdownSeconds(long remainingMs) {
        return remainingMs <= 0L ? 0 : (int) (remainingMs / 1000L);
    }

    public void reset() {
        lastSentAt = 0L;
    }
}
