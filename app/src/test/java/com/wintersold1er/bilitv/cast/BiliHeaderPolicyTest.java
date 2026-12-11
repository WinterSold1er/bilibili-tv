package com.wintersold1er.bilitv.cast;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * {@link BiliHeaderHttpDataSourceFactory} 头注入纯函数单测（fix-pgc-cdn）。
 *
 * <p>覆盖「某 URL 是否应注入浏览器头/Cookie」判定矩阵：B 站域（含子域/大小写）、
 * B 站合作 CDN（edge.mountaintoys.cn，bughunt-3 403 根因场景）、任意第三方域、
 * http/https 协议、无 host 畸形输入、近似域负例（防后缀匹配绕过）。
 * 判定真值表：
 * <ul>
 *   <li>injectsBrowserHeaders：trusted 恒 true（播放链路无条件注入——合作 CDN
 *       无头 403）；untrusted 仅 B 站域 true（外部来源域条件注入）。</li>
 *   <li>injectsCookie：仅 B 站域 true（隐私最小化，两信任级同口径；第三方
 *       CDN——含合作 CDN——绝不发凭据）。</li>
 * </ul>
 */
public class BiliHeaderPolicyTest {

    // ---------------------------------------------------------------- B 站域：两模式均注入头+Cookie

    @Test
    public void biliHosts_injectHeadersAndCookie_inBothModes() {
        String[] biliUrls = {
                "https://www.bilibili.com/x",
                "http://api.bilibili.com/x/web-interface/view",
                "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/v.m4s",
                "https://live.bilibili.com/hls/x.m3u8",
                "https://i0.hdslb.com/bfs/archive/x.jpg",
                "https://mcdn.acgvideo.com/x.flv",
                "https://api.biliapi.net/x",
                // bughunt-3 场景对照：B 站自有 CDN（DASH id=64 之外的常见轨域）
                "https://wsz-mcdn.bilivideo.com/upgcxcode/x/1.m4s",
        };
        for (String url : biliUrls) {
            assertTrue("trusted B站域应注入头: " + url,
                    BiliHeaderHttpDataSourceFactory.injectsBrowserHeaders(url, true));
            assertTrue("untrusted B站域应注入头: " + url,
                    BiliHeaderHttpDataSourceFactory.injectsBrowserHeaders(url, false));
            assertTrue("B站域应注入Cookie: " + url,
                    BiliHeaderHttpDataSourceFactory.injectsCookie(url));
        }
    }

    @Test
    public void biliHosts_subdomainAndCaseInsensitive() {
        assertTrue(BiliHeaderHttpDataSourceFactory.injectsBrowserHeaders(
                "https://deep.sub.bilibili.com/x.m4s", false));
        assertTrue(BiliHeaderHttpDataSourceFactory.injectsCookie(
                "https://deep.sub.bilibili.com/x.m4s"));
        assertTrue("大小写不敏感（CDN 调度域名大小写混用）",
                BiliHeaderHttpDataSourceFactory.injectsBrowserHeaders(
                        "https://WWW.BILIVIDEO.COM/x.mp4", false));
        assertTrue(BiliHeaderHttpDataSourceFactory.injectsCookie(
                "https://UpOS-SZ.BILIVIDEO.com/x"));
    }

    // ---------------------------------------------------------------- 合作 CDN：trusted 注入头（修复点）、恒不注入 Cookie

    @Test
    public void partnerCdn_trustedInjectsHeaders_untrustedClears_neverCookie() {
        // bughunt-3 实测域：DASH id=64 base_url 在 https://b-*.edge.mountaintoys.cn:4483
        String partnerUrl = "https://b-1.edge.mountaintoys.cn:4483/live_x33/upgcxcode/v.m4s";
        // 修复核心：播放链路（trusted）无条件注入 UA/Referer——合作 CDN 无头 403
        assertTrue("trusted 合作 CDN 必须注入浏览器头（403 修复）",
                BiliHeaderHttpDataSourceFactory.injectsBrowserHeaders(partnerUrl, true));
        // 外部来源（投屏直链）维持现行为：非 B 站域不注入（清头）
        assertFalse("untrusted 合作 CDN 不注入头（现行为保持）",
                BiliHeaderHttpDataSourceFactory.injectsBrowserHeaders(partnerUrl, false));
        // 隐私最小化：Cookie 绝不发往第三方 CDN（含合作 CDN）
        assertFalse("合作 CDN 不注入 Cookie",
                BiliHeaderHttpDataSourceFactory.injectsCookie(partnerUrl));
        // 端口/子域变体同判定
        assertTrue(BiliHeaderHttpDataSourceFactory.injectsBrowserHeaders(
                "https://b-99.edge.mountaintoys.cn:4483/x.m4s", true));
        assertFalse(BiliHeaderHttpDataSourceFactory.injectsCookie(
                "https://edge.mountaintoys.cn/x.m4s"));
    }

    // ---------------------------------------------------------------- 任意第三方：trusted 注入头、不注入 Cookie；untrusted 清头

    @Test
    public void thirdPartyHosts_policy() {
        String[] thirdPartyUrls = {
                "https://example.com/video.mp4",
                "http://example.com/video.mp4",
                "http://192.168.1.1/stream.mp4",
                "https://cdn.random-test-host.org/a/b.m4s",
        };
        for (String url : thirdPartyUrls) {
            assertTrue("trusted 第三方注入浏览器头: " + url,
                    BiliHeaderHttpDataSourceFactory.injectsBrowserHeaders(url, true));
            assertFalse("untrusted 第三方不注入头: " + url,
                    BiliHeaderHttpDataSourceFactory.injectsBrowserHeaders(url, false));
            assertFalse("第三方绝不注入 Cookie: " + url,
                    BiliHeaderHttpDataSourceFactory.injectsCookie(url));
        }
    }

    // ---------------------------------------------------------------- 协议无关：http/https 同判定

    @Test
    public void schemeAgnostic() {
        assertTrue(BiliHeaderHttpDataSourceFactory.injectsBrowserHeaders(
                "http://upos-sz-mirrorcos.bilivideo.com/x.mp4", false));
        assertTrue(BiliHeaderHttpDataSourceFactory.injectsCookie(
                "http://upos-sz-mirrorcos.bilivideo.com/x.mp4"));
        assertTrue(BiliHeaderHttpDataSourceFactory.injectsBrowserHeaders(
                "https://b-1.edge.mountaintoys.cn:4483/x", true));
        assertTrue(BiliHeaderHttpDataSourceFactory.injectsBrowserHeaders(
                "http://b-1.edge.mountaintoys.cn:4483/x", true));
    }

    // ---------------------------------------------------------------- 无 host / 畸形输入：按非 B 站域处理

    @Test
    public void missingOrMalformedHost() {
        String[] badUrls = {
                null,
                "",
                "   ",
                "not a url",
                "://x",
                "/",
                "https:///path-only",
        };
        for (String url : badUrls) {
            // trusted 播放源：无 host 也注入头（播放链路语义；open() 无 URL 上下文
            // 时同走此分支——播放链路必带浏览器头）
            assertTrue("trusted 畸形 URL 仍注入头: " + url,
                    BiliHeaderHttpDataSourceFactory.injectsBrowserHeaders(url, true));
            // untrusted：非 B 站域 → 不注入（open() 走清头分支，现行为）
            assertFalse("untrusted 畸形 URL 不注入头: " + url,
                    BiliHeaderHttpDataSourceFactory.injectsBrowserHeaders(url, false));
            // Cookie：非 B 站域 → 不注入
            assertFalse("畸形 URL 不注入 Cookie: " + url,
                    BiliHeaderHttpDataSourceFactory.injectsCookie(url));
        }
    }

    // ---------------------------------------------------------------- 近似域负例：后缀匹配不被绕过

    @Test
    public void nearMissDomains_notTreatedAsBili() {
        String[] nearMiss = {
                "https://notbilibili.com/x.mp4",
                "https://bilibili.com.evil.example.com/x.mp4",
                "https://evil-bilibili.com/x.mp4",
                "https://mountaintoys.cn.evil.example.com/x.m4s",
        };
        for (String url : nearMiss) {
            assertFalse("近似域不得判为 B 站域: " + url,
                    BiliHeaderHttpDataSourceFactory.injectsCookie(url));
            assertFalse("untrusted 近似域不注入头: " + url,
                    BiliHeaderHttpDataSourceFactory.injectsBrowserHeaders(url, false));
            // trusted 仍注入头（播放链路无条件），但 Cookie 判定与域无关恒 false
            assertTrue(BiliHeaderHttpDataSourceFactory.injectsBrowserHeaders(url, true));
        }
    }

    // ---------------------------------------------------------------- userinfo/端口宽容解析下的判定一致性

    @Test
    public void userinfoAndPortStripping() {
        // B 站域带端口/userinfo 仍判 B 站（extractHost 去端口/userinfo）
        assertTrue(BiliHeaderHttpDataSourceFactory.injectsBrowserHeaders(
                "https://user:pass@upos.bilivideo.com:8080/x.mp4", false));
        assertTrue(BiliHeaderHttpDataSourceFactory.injectsCookie(
                "https://upos.bilivideo.com:443/x.mp4"));
        // 第三方带端口：trusted 注入、Cookie 不注入
        assertTrue(BiliHeaderHttpDataSourceFactory.injectsBrowserHeaders(
                "https://b-1.edge.mountaintoys.cn:4483/x", true));
        assertFalse(BiliHeaderHttpDataSourceFactory.injectsCookie(
                "https://user:pass@mountaintoys.cn:4483/x"));
    }
}
