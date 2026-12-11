package com.wintersold1er.bilitv;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * fix-search-back-ime v2：{@link SearchActivity.ImeBackGate} BACK 二段式判定纯逻辑单测（JVM）。
 *
 * <p>被测语义（emulator-5554 复验缺陷修复）：IME 展开时首 BACK 仅收键盘并记录「收起由 BACK
 * 触发」；次 BACK 即使 isAcceptingText/isActive 残留 true（v1 根因：hideSoftInputFromWindow 后
 * IME 输入连接未同步 finish，wrapper mActive=true 持续）也必须退出页面，不得被永久吞；重新
 * 唤出键盘（onKeyboardReShown）后二段式恢复；IME 未展开时 BACK 直接退出。
 *
 * <p>ImeBackGate 为 SearchActivity 包级静态嵌套纯逻辑（零 Android 依赖），onBackPress 入参
 * imeExpanded 即 Activity 侧 isImeExpandedNow() 的解析结果（API 30+ insets 精确判定 / 低 API
 * 连接态回退）。本测试直接驱动状态机并断言返回值与标记位，覆盖缺陷全序列。
 */
public class SearchImeBackGateTest {

    /** 首 BACK（IME 展开）：吞掉（仅收键盘）并记录「收起由 BACK 触发」。 */
    @Test
    public void firstBackWithImeExpandedConsumesAndRecordsDismissal() {
        SearchActivity.ImeBackGate gate = new SearchActivity.ImeBackGate();
        assertFalse(gate.isDismissedByBack()); // 初始未记录
        assertTrue(gate.onBackPress(true));    // IME 展开 → 吞掉（首段：收键盘不退出）
        assertTrue(gate.isDismissedByBack());  // 标记「本次收起由 BACK 触发」
    }

    /**
     * 次 BACK：即使可见性信号残留 true（v1 根因序列——isAcceptingText/isActive 在
     * hideSoftInputFromWindow 后持续为 true），也必须退出页面，不得被永久吞。
     */
    @Test
    public void secondBackExitsEvenWhenImeStateIsResidual() {
        SearchActivity.ImeBackGate gate = new SearchActivity.ImeBackGate();
        assertTrue(gate.onBackPress(true));   // 首 BACK：收键盘 + 置标记
        // 键盘已收起，但残留信号仍报「展开」（低 API 连接态回退无法区分；v1 在此永久吞掉）。
        assertFalse(gate.onBackPress(true));  // v2：dismissedByBack 优先 → 退出，残留不参与判定
        assertFalse(gate.isDismissedByBack());
        // 退出即清标记（页面已 finish，现实中无后续 BACK）：若再收到 BACK 视为新周期，
        // 关键保证是「次 BACK」本身绝不被残留吞掉——上面 assertFalse 即该保证的断言点。
    }

    /** 次 BACK（API 30+ insets 已更新：IME 确实未展开）→ 退出。 */
    @Test
    public void secondBackExitsWhenImeNoLongerExpanded() {
        SearchActivity.ImeBackGate gate = new SearchActivity.ImeBackGate();
        assertTrue(gate.onBackPress(true));    // 首 BACK：收键盘 + 置标记
        assertFalse(gate.onBackPress(false));  // insets 精确：未展开 → 退出
        assertFalse(gate.isDismissedByBack());
    }

    /** 重新唤出键盘后再次适用二段式：首 BACK 又只收键盘，次 BACK 又退出。 */
    @Test
    public void reShownKeyboardRestoresTwoStageSemantics() {
        SearchActivity.ImeBackGate gate = new SearchActivity.ImeBackGate();
        assertTrue(gate.onBackPress(true));    // 首 BACK：收键盘 + 置标记
        gate.onKeyboardReShown();              // 用户重新唤出键盘（系统键盘按钮 / 输入框重新获焦）
        assertFalse(gate.isDismissedByBack()); // 标记被清除 → 二段式恢复
        assertTrue(gate.onBackPress(true));    // 再次首 BACK：只收键盘
        assertFalse(gate.onBackPress(true));   // 再次次 BACK：退出（残留不吞）
    }

    /** IME 从未展开：BACK 直接退出，且不置标记（不影响后续键盘周期）。 */
    @Test
    public void backExitsDirectlyWhenImeNeverShown() {
        SearchActivity.ImeBackGate gate = new SearchActivity.ImeBackGate();
        assertFalse(gate.onBackPress(false));  // 未展开 → 直接退出
        assertFalse(gate.isDismissedByBack()); // 不置标记
    }

    /** 标记退出路径后状态机回到干净初始态：新一轮键盘周期仍能完整二段式。 */
    @Test
    public void gateReturnsToCleanStateAfterExit() {
        SearchActivity.ImeBackGate gate = new SearchActivity.ImeBackGate();
        assertTrue(gate.onBackPress(true));    // 首 BACK：收键盘
        assertFalse(gate.onBackPress(true));   // 次 BACK：退出（清标记）
        assertFalse(gate.isDismissedByBack());
        gate.onKeyboardReShown();              // 新一轮：键盘重新唤出
        assertTrue(gate.onBackPress(true));    // 首 BACK 仍只收键盘
    }
}