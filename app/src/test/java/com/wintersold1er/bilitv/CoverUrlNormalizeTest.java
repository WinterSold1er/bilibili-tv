package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 封面 URL 归一纯函数单测（JVM，无 Android/网络依赖）：
 * {@link PgcAdapter#normalizeCoverUrl} 与 {@link PgcAdapter#retryUrlMatches} 口径。
 * 旧内联实现（replace("http://","https://") 全文替换 + Glide…into）已全站收口到
 * 统一入口：16 类/19 处接入点（loadCover 调用点；SearchActivity:760 仅调
 * normalizeCoverUrl；BookingAdapter:96 仍内联 Glide；原 PlayerActivity OGV 简介
 * 内联 Glide 已随 OGV 浮层整体移除），含非 PGC 页面（首页行卡/会员影视榜、历史/收藏、追番、精选页、
 * 播放器预览页等；清单见 PgcAdapter.loadCover javadoc）。归一口径：
 * <ul>
 *   <li>null / 空串 / 纯空白 → null（Glide 走透明占位露容器底，不注入伪造图、
 *       不伪造 URL）；</li>
 *   <li>协议相对 //host → https://host；</li>
 *   <li>http:// 前缀 → https://（沿用官方口径统一升级：base-config 为 DLNA 投屏
 *       全局放行 cleartext、bilibili.com 域钉死 cleartext=false，封面 CDN 一律走
 *       https）；</li>
 *   <li>https 原样透传；query / 图片后缀参数原样保留；</li>
 *   <li>未知 scheme（ftp:/file:）与非匹配前缀（httpx://、大写 HTTP://、URL 中段
 *       内嵌 http 子串、无 scheme 相对路径）→ 原样透传不改写——Glide 加载失败
 *       走占位 + 一次重试（loadCover 口径），避免误伤合法内容。</li>
 *   <li>retryUrlMatches（重试 URL 守卫）：tag URL 与请求 URL 相等才允许重试；
 *       任一为 null 保守不允许——防视图复用绑定新 URL 后旧 runnable 覆盖新图。</li>
 *   <li>shouldRetry（重试重发决策，reviewer-20 N4 + reviewer-22 N4）：双 tag 守卫合成
 *       决策——retry tag 不等（视图被复用）→ 不重试；loaded tag 等于请求 URL（同 URL
 *       已成功加载，重发只会闪占位）→ 跳过；loaded tag null（本轮未成功加载）→ 照常
 *       重试；null 防御一律保守。</li>
 * </ul>
 */
public class CoverUrlNormalizeTest {

    // ------------------------------------------------------------- 空值防御

    @Test
    public void nullEmptyAndBlankReturnNull() {
        assertNull(PgcAdapter.normalizeCoverUrl(null));
        assertNull(PgcAdapter.normalizeCoverUrl(""));
        // 纯空白：trim 后为空串 → null（与空串同口径，Glide 走占位底）。
        assertNull(PgcAdapter.normalizeCoverUrl("   "));
        assertNull(PgcAdapter.normalizeCoverUrl("\t\n "));
    }

    // ------------------------------------------------------------- http → https

    @Test
    public void httpPrefixUpgradedToHttps() {
        assertEquals("https://i0.hdslb.com/bfs/archive/7a.jpg",
                PgcAdapter.normalizeCoverUrl("http://i0.hdslb.com/bfs/archive/7a.jpg"));
        // 前后空白先 trim 再归一。
        assertEquals("https://i0.hdslb.com/bfs/archive/7a.jpg",
                PgcAdapter.normalizeCoverUrl("  http://i0.hdslb.com/bfs/archive/7a.jpg  "));
    }

    // ------------------------------------------------------------- 协议相对 → https

    @Test
    public void protocolRelativeUpgradedToHttps() {
        assertEquals("https://i0.hdslb.com/bfs/archive/7a.jpg",
                PgcAdapter.normalizeCoverUrl("//i0.hdslb.com/bfs/archive/7a.jpg"));
    }

    // ------------------------------------------------------------- https 透传

    @Test
    public void httpsUnchanged() {
        String u = "https://i0.hdslb.com/bfs/archive/7a.webp@110w_140h_1q_80h.webp";
        assertEquals(u, PgcAdapter.normalizeCoverUrl(u));
    }

    // ------------------------------------------------------------- query/参数保留

    @Test
    public void queryAndImageParamsPreserved() {
        // http 前缀升级后 query 原样保留。
        assertEquals("https://i0.hdslb.com/bfs/archive/7a.jpg?param=1sy",
                PgcAdapter.normalizeCoverUrl("http://i0.hdslb.com/bfs/archive/7a.jpg?param=1sy"));
        // 协议相对 + 多参数 query 原样保留。
        assertEquals("https://i0.hdslb.com/x/a.jpg?w=100&h=100&q=80",
                PgcAdapter.normalizeCoverUrl("//i0.hdslb.com/x/a.jpg?w=100&h=100&q=80"));
    }

    // ------------------------------------------------------------- 异常 scheme 透传

    @Test
    public void unknownSchemePassesThrough() {
        // 未知 scheme 不改写：Glide 加载失败 → 占位 + 一次重试（loadCover 口径），
        // 避免把非 HTTP 资源误改成 https 造成二次错误。
        assertEquals("ftp://x.com/a.jpg", PgcAdapter.normalizeCoverUrl("ftp://x.com/a.jpg"));
        assertEquals("file:///sdcard/a.jpg",
                PgcAdapter.normalizeCoverUrl("file:///sdcard/a.jpg"));
    }

    @Test
    public void nonMatchingPrefixesPassThrough() {
        // 前缀必须完整匹配：httpx:// 不得被当作 http:// 升级。
        assertEquals("httpx://y.com/a.jpg", PgcAdapter.normalizeCoverUrl("httpx://y.com/a.jpg"));
        // 大小写敏感（服务端惯例小写 http://；大写原样透传，不改写原文）。
        assertEquals("HTTP://x.com/a.jpg", PgcAdapter.normalizeCoverUrl("HTTP://x.com/a.jpg"));
        // 无 scheme 相对路径原样透传。
        assertEquals("img/a.jpg", PgcAdapter.normalizeCoverUrl("img/a.jpg"));
    }

    @Test
    public void embeddedHttpSubstringNotRewritten() {
        // 与旧 replace("http://","https://")（全文替换）的关键差异：URL 中段内嵌
        // http 子串不得误伤——旧实现会把 query 参数里的跳转链接改坏。
        String u = "https://x.com/r?url=http://y.com/z";
        assertEquals(u, PgcAdapter.normalizeCoverUrl(u));
        // 开头 http 升级，中段内嵌部分原样保留。
        assertEquals("https://x.com/r?url=http://y.com/z",
                PgcAdapter.normalizeCoverUrl("http://x.com/r?url=http://y.com/z"));
    }

    // ------------------------------------------------------------- 幂等性

    @Test
    public void normalizationIsIdempotent() {
        // 重复归一为 no-op：loadCover 失败重试路径复用同一 URL，归一不得二次漂移。
        String[] inputs = {
                "http://i0.hdslb.com/a.jpg",
                "//i0.hdslb.com/a.jpg",
                "https://i0.hdslb.com/a.jpg",
                "ftp://x.com/a.jpg",
                "  http://i0.hdslb.com/a.jpg?x=1  ",
        };
        for (String in : inputs) {
            String once = PgcAdapter.normalizeCoverUrl(in);
            assertEquals("idempotent: " + in, once, PgcAdapter.normalizeCoverUrl(once));
        }
    }

    // ------------------------------------------------------------- 重试 URL 守卫

    @Test
    public void retryUrlMatchesSameUrlAllowed() {
        // 相同 URL：视图仍属本次请求 → 允许重试。
        assertTrue(PgcAdapter.retryUrlMatches("https://i0.hdslb.com/a.jpg",
                "https://i0.hdslb.com/a.jpg"));
        // 双空串视为同一请求身份（生产路径 normalizeCoverUrl 空→null 不进重试，
        // 该分支不可达，口径仍一致）。
        assertTrue(PgcAdapter.retryUrlMatches("", ""));
    }

    @Test
    public void retryUrlMatchesDifferentUrlRejected() {
        // 1.2s 内视图复用绑定新 URL：tag 被新 loadCoverImpl 覆写为新值，旧 runnable
        // 比对失败 → 不允许重试（防旧图覆盖新图）。
        assertFalse(PgcAdapter.retryUrlMatches("https://i0.hdslb.com/old.jpg",
                "https://i0.hdslb.com/new.jpg"));
        // 仅 query 参数不同的同路径 URL 也判不等。
        assertFalse(PgcAdapter.retryUrlMatches("https://i0.hdslb.com/a.jpg?w=100",
                "https://i0.hdslb.com/a.jpg?w=200"));
    }

    @Test
    public void retryUrlMatchesNullRejected() {
        // tag 为 null（视图未打标/被空 URL 重绑清空）→ 保守不允许。
        assertFalse(PgcAdapter.retryUrlMatches(null, "https://i0.hdslb.com/a.jpg"));
        // 请求 URL 为 null（重试路径仅存在于非 null 分支，理论不可达）→ 不允许。
        assertFalse(PgcAdapter.retryUrlMatches("https://i0.hdslb.com/a.jpg", null));
        // 双 null → 不允许（保守口径）。
        assertFalse(PgcAdapter.retryUrlMatches(null, null));
    }

    @Test
    public void retryUrlMatchesEmptyVsNonEmptyRejected() {
        // 空与非空混合 → 不允许（equals 语义的自然结果）。
        assertFalse(PgcAdapter.retryUrlMatches("", "https://i0.hdslb.com/a.jpg"));
        assertFalse(PgcAdapter.retryUrlMatches("https://i0.hdslb.com/a.jpg", ""));
    }

    // ------------------------------------------------------------- N4 重试重发决策（shouldRetry）

    /**
     * reviewer-22 N4（同 URL 重绑闪烁）：shouldRetry 合成决策。四口径——
     * <ul>
     *   <li>成功跳过：loaded tag == 重试 URL → false（不重发——图已在视图上，重发
     *       只会让透明占位闪烁盖到已成图）；</li>
     *   <li>失败重试：loaded tag null（本轮未成功加载）→ true（照常重试）；</li>
     *   <li>URL 变化不跳过：loaded tag 为不同 URL → 不触发跳过；</li>
     *   <li>null 防御：retry tag / 请求 URL null → 保守不重试。</li>
     * </ul>
     */
    @Test
    public void shouldRetrySkipsWhenSameUrlAlreadyLoaded() {
        // 成功跳过：同 URL 已成功加载（loaded tag 命中）→ 不重发。
        assertFalse(PgcAdapter.shouldRetry("https://i0.hdslb.com/a.jpg",
                "https://i0.hdslb.com/a.jpg", "https://i0.hdslb.com/a.jpg"));
    }

    @Test
    public void shouldRetryProceedsWhenNotLoadedYet() {
        // 失败重试：loaded tag null（loadCoverImpl 重绑清空 / 从未成功加载）→ 照常重试。
        assertTrue(PgcAdapter.shouldRetry("https://i0.hdslb.com/a.jpg",
                null, "https://i0.hdslb.com/a.jpg"));
    }

    @Test
    public void shouldRetryProceedsWhenLoadedUrlChanged() {
        // URL 变化不跳过：loaded tag 为不同 URL → loaded 守卫不触发跳过，重试照常。
        // （视图真被重绑到别的 URL 时，第一层 retry tag 守卫会先拦截；此处只测第二层口径。）
        assertTrue(PgcAdapter.shouldRetry("https://i0.hdslb.com/a.jpg",
                "https://i0.hdslb.com/other.jpg", "https://i0.hdslb.com/a.jpg"));
    }

    @Test
    public void shouldRetryNullDefenseConservative() {
        // null 防御：retry tag null（视图被清空/从未打标）→ 不重试。
        assertFalse(PgcAdapter.shouldRetry(null, null, "https://i0.hdslb.com/a.jpg"));
        // 请求 URL null（理论不可达，重试只存在于非 null 分支）→ 不重试。
        assertFalse(PgcAdapter.shouldRetry("https://i0.hdslb.com/a.jpg",
                "https://i0.hdslb.com/a.jpg", null));
        // 双 null → 不重试（保守口径）。
        assertFalse(PgcAdapter.shouldRetry(null, null, null));
    }

    @Test
    public void shouldRetryViewReboundBlocksOldRetry() {
        // 第一层守卫（reviewer-20 N4）：视图被复用绑定新 URL → retry tag 已被覆写为新
        // 值，旧 runnable 比对失败 → 不重试（防旧 URL 覆盖新图），即使 loaded tag 命中。
        assertFalse(PgcAdapter.shouldRetry("https://i0.hdslb.com/new.jpg",
                "https://i0.hdslb.com/a.jpg", "https://i0.hdslb.com/a.jpg"));
    }
}
