package com.wintersold1er.bilitv.cast;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * {@link BiliStreamHosts} 纯函数单测：B 站域后缀匹配（含子域）、宽容主机提取
 * （userinfo/端口/无协议头）、非 B 站域/畸形输入拒绝。
 */
public class BiliStreamHostsTest {

    // ---------------------------------------------------------------- B 站域命中

    @Test
    public void biliHosts_matched() {
        assertTrue(BiliStreamHosts.isBiliHost("https://www.bilibili.com/x"));
        assertTrue(BiliStreamHosts.isBiliHost("http://api.bilibili.com/x/web-interface/view"));
        assertTrue("CDN 子域", BiliStreamHosts.isBiliHost(
                "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/v.mp4"));
        assertTrue(BiliStreamHosts.isBiliHost("https://live.bilibili.com/hls/x.m3u8"));
        assertTrue(BiliStreamHosts.isBiliHost("https://i0.hdslb.com/bfs/archive/x.jpg"));
        assertTrue(BiliStreamHosts.isBiliHost("https://mcdn.acgvideo.com/x.flv"));
        assertTrue(BiliStreamHosts.isBiliHost("https://api.biliapi.net/x"));
    }

    @Test
    public void biliHosts_caseInsensitive() {
        assertTrue(BiliStreamHosts.isBiliHost("https://WWW.BILIVIDEO.COM/x.mp4"));
        assertTrue(BiliStreamHosts.isBiliHost("https://UpOS-SZ.BILIVIDEO.com/x"));
    }

    // ---------------------------------------------------------------- 非 B 站域拒绝

    @Test
    public void nonBiliHosts_rejected() {
        assertFalse(BiliStreamHosts.isBiliHost("https://example.com/video.mp4"));
        assertFalse(BiliStreamHosts.isBiliHost("http://192.168.1.1/stream.mp4"));
        assertFalse("后缀伪装域（非子域）",
                BiliStreamHosts.isBiliHost("https://notbilibili.com/x"));
        assertFalse("bilibili.com 作为前缀的其它域",
                BiliStreamHosts.isBiliHost("https://bilibili.com.evil.net/x"));
        assertFalse(BiliStreamHosts.isBiliHost("file:///sdcard/x.mp4"));
    }

    @Test
    public void nullAndEmpty_rejected() {
        assertFalse(BiliStreamHosts.isBiliHost(null));
        assertFalse(BiliStreamHosts.isBiliHost(""));
        assertFalse(BiliStreamHosts.isBiliHost("   "));
        assertFalse(BiliStreamHosts.isBiliHost("https://"));
        assertFalse(BiliStreamHosts.isBiliHost("://x"));
    }

    // ---------------------------------------------------------------- 宽容主机提取

    @Test
    public void extractHost_userinfoAndPort() {
        assertEquals2("user:pass@host.com:8080", "host.com");
        assertEquals2("https://upos-sz-mirrorcos.bilivideo.com:443/x.mp4",
                "upos-sz-mirrorcos.bilivideo.com");
        assertEquals2("http://10.0.0.1:8080/live.m3u8", "10.0.0.1");
    }

    @Test
    public void extractHost_noScheme() {
        // 无协议头 "host/path" 形式（部分控制点传裸地址）
        assertEquals2("www.bilibili.com/x", "www.bilibili.com");
        assertTrue(BiliStreamHosts.isBiliHost("upos-sz.bilivideo.com/x.mp4"));
    }

    @Test
    public void extractHost_queryFragmentCut() {
        assertEquals2("https://a.bilibili.com/x?y=1#z", "a.bilibili.com");
        assertEquals2("http://h:80/p?q", "h");
    }

    @Test
    public void extractHost_invalid() {
        assertNull(BiliStreamHosts.extractHost(null));
        assertNull(BiliStreamHosts.extractHost(""));
        assertNull(BiliStreamHosts.extractHost("https://"));
        assertNull(BiliStreamHosts.extractHost("   "));
    }

    private static void assertEquals2(String input, String expectedHost) {
        org.junit.Assert.assertEquals("extractHost(" + input + ")",
                expectedHost, BiliStreamHosts.extractHost(input));
    }
}