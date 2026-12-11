package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/**
 * 封面 URL 归一纯函数单测（JVM，无 Android/网络依赖）：
 * {@link PgcAdapter#normalizeCoverUrl} —— 4 处旧内联实现（RankAdapter 排行卡 /
 * LiveAdapter 直播卡 / VideoGridAdapter.bindCover 马赛克 / PlayerActivity.bindCtsCard
 * CTS 卡）接入统一入口后的归一口径：
 * <ul>
 *   <li>null / 空串 / 纯空白 → null（Glide 走透明占位露容器底，不注入伪造图、
 *       不伪造 URL）；</li>
 *   <li>协议相对 //host → https://host；</li>
 *   <li>http:// 前缀 → https://（TV 端 cleartext 默认禁）；</li>
 *   <li>https 原样透传；query / 图片后缀参数原样保留；</li>
 *   <li>未知 scheme（ftp:/file:）与非匹配前缀（httpx://、大写 HTTP://、URL 中段
 *       内嵌 http 子串、无 scheme 相对路径）→ 原样透传不改写——Glide 加载失败
 *       走占位 + 一次重试（loadCover 口径），避免误伤合法内容。</li>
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
}