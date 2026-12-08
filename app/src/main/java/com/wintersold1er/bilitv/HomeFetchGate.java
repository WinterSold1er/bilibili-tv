package com.wintersold1er.bilitv;

import android.os.Handler;
import android.os.Looper;

/**
 * fix-home P0：首页流 B 站请求风控闸。
 *
 * <p>批次验收要求 B 站请求间隔 ≥2s、总量 ≤10 次。BiliClient 自身仅限收藏/历史/
 * 评论分页走 gatedGet 串行（≥2s），首页推荐/热门/行卡等 feed 接口无限速且
 * BiliClient 不在本批 write scope，故以新增 Home 相关类承载：首页流全部请求经
 * 此闸串行，最小间隔 2s（排队不丢弃），冷启动 rcmd+popular 自动拉开 2s。</p>
 */
public final class HomeFetchGate {

    /** 官方风控要求的最小请求间隔。 */
    private static final long MIN_INTERVAL_MS = 2000L;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** 下一个可发出请求的时间戳（毫秒）；预约制：并发调度也保持串行间隔。 */
    private static long nextSlotMs;

    private HomeFetchGate() {
    }

    /**
     * 入队一次 B 站请求：距上一请求不足 2s 时延迟到空位发出（串行、不丢弃）。
     * 回调线程与 BiliClient 一致（主线程投递）。
     */
    public static void run(Runnable fetch) {
        if (fetch == null) {
            return;
        }
        long now = System.currentTimeMillis();
        long slot = Math.max(now, nextSlotMs);
        nextSlotMs = slot + MIN_INTERVAL_MS;
        long delay = slot - now;
        if (delay <= 0) {
            fetch.run();
        } else {
            MAIN.postDelayed(fetch, delay);
        }
    }
}