package com.wintersold1er.bilitv;

/**
 * 登录三模式切换纯状态机（官方语义，无 Android 依赖）：
 * 官方 LoginAdapter 构造 3 项（QR/SMS/ACCOUNT），
 * OnFocusChangeListener 仅 hasFocus=true 时调 LoginDialog 切面板 visible/gone，
 * 默认 QR 面板 visible、另两 GONE。本类只判定“选中模式 → 各面板可见性”，
 * Activity 负责把判定落到 View.setVisibility。
 */
public final class LoginModeStateMachine {

    public enum Mode {
        QR, SMS, ACCOUNT
    }

    /** 面板可见性判定结果（true=visible，false=gone）。 */
    public static final class Visibility {
        public final boolean qr;
        public final boolean sms;
        public final boolean account;

        Visibility(boolean qr, boolean sms, boolean account) {
            this.qr = qr;
            this.sms = sms;
            this.account = account;
        }

        public boolean isVisible(Mode m) {
            switch (m) {
                case QR: return qr;
                case SMS: return sms;
                case ACCOUNT: return account;
                default: return false;
            }
        }
    }

    private Mode current = Mode.QR;

    public Mode current() {
        return current;
    }

    /** 焦点获得（hasFocus=true）时切换；失焦不切换（官方语义）。 */
    public Visibility onFocusGained(Mode mode) {
        if (mode == null) {
            return visibilityFor(current);
        }
        current = mode;
        return visibilityFor(current);
    }

    /** 程序化选中（初始焦点等），语义同 onFocusGained。 */
    public Visibility select(Mode mode) {
        return onFocusGained(mode);
    }

    public Visibility visibilityFor(Mode mode) {
        switch (mode) {
            case SMS: return new Visibility(false, true, false);
            case ACCOUNT: return new Visibility(false, false, true);
            case QR:
            default: return new Visibility(true, false, false);
        }
    }
}
