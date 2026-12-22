package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Test;

/**
 * TRI-22 双按 BACK 退出窗口单测（JVM 纯逻辑，零 Android 依赖）。
 *
 * <p>官方证据：{@code smali_classes6/bl/t91.smali:2450}（ExitToastService
 * .onBackPressed）二次 BACK 判定 {@code |now - i| < 0x1388}（= 5000ms），
 * toast 自动消失亦 {@code 0x1388}（:2291）。app 沿用「窗口内二按直接
 * finish」语义，仅对齐窗口时长。{@link PlayerActivity#shouldExitOnBack}
 * 的 {@code <=} 边界由本组测试锚定：恰好 5000ms 退出、5001ms 只提示重置。
 * 若窗口常量回退到 3000ms，4999/5000 断言立即失败（双向锚定常量=5000）。
 */
public class PlayerExitBackWindowTest {

    @Test
    public void withinWindowExits() {
        assertTrue(PlayerActivity.shouldExitOnBack(1_500L, 1_000L)); // 500ms 后
        assertTrue(PlayerActivity.shouldExitOnBack(5_999L, 1_000L)); // 4999ms 后
        assertTrue(PlayerActivity.shouldExitOnBack(6_000L, 1_000L)); // 恰好 5000ms 边界点：<= 退出
    }

    @Test
    public void beyondWindowOnlyHintsAndResets() {
        assertFalse(PlayerActivity.shouldExitOnBack(6_001L, 1_000L)); // 5001ms 后：窗口外
        assertFalse(PlayerActivity.shouldExitOnBack(11_000L, 1_000L)); // 10000ms 后
    }

    @Test
    public void firstPressNeverExits() {
        // 哨兵 -1L（字段初值，从未提示）：无论 now 多小/多大都只提示不退出——
        // 尤其开机后 now<=5000 时旧初值 0 的 now-0<=5000 会误判为窗口内二按。
        assertFalse(PlayerActivity.shouldExitOnBack(0L, -1L));
        assertFalse(PlayerActivity.shouldExitOnBack(1_000L, -1L));
        assertFalse(PlayerActivity.shouldExitOnBack(5_000L, -1L));
        assertFalse(PlayerActivity.shouldExitOnBack(10_000L, -1L));
        // lastHintAt=0 是合法时间戳（非哨兵）：now=0 时距提示 0ms 属窗口内。
        // 区分哨兵与合法 0：首按写 now 后窗口内二按退出（同一时间戳链）
        assertTrue(PlayerActivity.shouldExitOnBack(10_500L, 10_000L));
        assertTrue(PlayerActivity.shouldExitOnBack(15_000L, 10_000L)); // 恰好 5000ms
        assertFalse(PlayerActivity.shouldExitOnBack(15_001L, 10_000L)); // 5001ms
        // 窗口外再按仅提示并重置：以新提示时刻为基准，窗口内二按退出
        assertTrue(PlayerActivity.shouldExitOnBack(20_001L, 15_001L)); // 恰好 5000ms
        assertFalse(PlayerActivity.shouldExitOnBack(20_002L, 15_001L)); // 5001ms
    }

    @Test
    public void firstPressAtEarlyUptimeOnlyHints() {
        // 反例回归：开机后 1s/5s 首按（now<=窗口）必须只提示；旧逻辑
        // shouldExitOnBack(1000, 0)==true 会直接 finish 无提示。
        assertFalse(PlayerActivity.shouldExitOnBack(1_000L, -1L));
        assertFalse(PlayerActivity.shouldExitOnBack(5_000L, -1L));
        // 首按提示后写 lastHintAt=1000：窗口内（6000 恰好 5000ms）二按退出，
        // 窗口外（6001）仅提示并重置为 6001。
        assertTrue(PlayerActivity.shouldExitOnBack(6_000L, 1_000L));
        assertFalse(PlayerActivity.shouldExitOnBack(6_001L, 1_000L));
        assertTrue(PlayerActivity.shouldExitOnBack(11_001L, 6_001L));
    }

    @Test
    public void windowConstantIsOfficial5000ms() {
        assertEquals(5_000L, PlayerActivity.EXIT_BACK_HINT_WINDOW_MS);
        // 边界点与常量自洽（lastHintAt=0 为合法提示时刻）：window 毫秒差退出，window+1 不退出
        assertTrue(PlayerActivity.shouldExitOnBack(
                PlayerActivity.EXIT_BACK_HINT_WINDOW_MS, 0L));
        assertFalse(PlayerActivity.shouldExitOnBack(
                PlayerActivity.EXIT_BACK_HINT_WINDOW_MS + 1, 0L));
        // 哨兵与常量无关：即使差值恰为窗口，从未提示也只提示
        assertFalse(PlayerActivity.shouldExitOnBack(
                PlayerActivity.EXIT_BACK_HINT_WINDOW_MS, -1L));
    }

    @Test
    public void sentinelWiringFieldInitAndGuard() throws Exception {
        File dir = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        File file = null;
        for (int depth = 0; depth < 10 && dir != null; depth++, dir = dir.getParentFile()) {
            File candidate = new File(dir,
                    "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
            if (candidate.isFile()) {
                file = candidate;
                break;
            }
        }
        assertTrue("PlayerActivity.java not found from " + System.getProperty("user.dir"), file != null);
        String java = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        // 字段初值必须是哨兵 -1L（否则纯函数哨兵分支永不命中、首按仍误退出）
        assertTrue("lastExitBackHintAt must init to -1L sentinel",
                java.contains("private long lastExitBackHintAt = -1L;"));
        int fn = java.indexOf("static boolean shouldExitOnBack");
        assertTrue("shouldExitOnBack missing", fn >= 0);
        String body = java.substring(fn, java.indexOf("\n    }", fn));
        assertTrue("shouldExitOnBack must reject unshown-hint sentinel",
                body.contains("lastHintAt < 0L") && body.contains("return false;"));
    }
}
