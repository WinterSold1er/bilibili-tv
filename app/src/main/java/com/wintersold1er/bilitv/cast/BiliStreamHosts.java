package com.wintersold1er.bilitv.cast;

import java.util.Locale;

/**
 * B 站流媒体域判定——纯函数，无 Android 依赖，JVM 可单测。
 *
 * <p>用途：投屏推来的 URL 可能是 B 站 CDN 直链（有时效签名，CDN 无浏览器
 * UA/Referer 会 403，见 PlayerActivity buildPlayer 注释），也可能是任意
 * 公网直链（测试流/第三方）。仅 B 站域注入 B 站 UA/Referer/Cookie，
 * 其它 URL 保持无 B 站头（避免给第三方 CDN 发错误 Referer）。
 *
 * <p>域清单依据：BiliClient 播放链路实际触达域（playurl 返回的
 * url_info[].host：upos/svl/... bilivideo.com 系；直播 CDN；接口域
 * bilibili.com/biliapi.net）+ 官方 TV 端取证口径。后缀匹配（含子域）。
 */
public final class BiliStreamHosts {

    /** B 站及流媒体 CDN 域（后缀匹配，含子域；全部小写）。 */
    private static final String[] BILI_DOMAINS = {
            "bilibili.com",
            "bilivideo.com",
            "hdslb.com",
            "acgvideo.com",
            "biligame.com",
            "bilibili.cn",
            "biliapi.net",
            "biliapi.com",
            "bilivideo.cn",
    };

    private BiliStreamHosts() {
    }

    /**
     * URL 是否指向 B 站域。宽容解析（不依赖 java.net.URI 的严格语法）：
     * 取 "://" 后到下一个 '/' 的主机段，去 userinfo、去端口、小写后
     * 做后缀匹配。非法/空 → false。
     */
    public static boolean isBiliHost(String url) {
        String host = extractHost(url);
        if (host == null || host.isEmpty()) {
            return false;
        }
        host = host.toLowerCase(Locale.ROOT);
        for (String domain : BILI_DOMAINS) {
            if (host.equals(domain) || host.endsWith("." + domain)) {
                return true;
            }
        }
        return false;
    }

    /** 宽容提取主机名：无协议头的 "host/path" 形式也接受。失败 → null。 */
    static String extractHost(String url) {
        if (url == null) {
            return null;
        }
        String s = url.trim();
        if (s.isEmpty()) {
            return null;
        }
        int schemeEnd = s.indexOf("://");
        String afterScheme = schemeEnd >= 0 ? s.substring(schemeEnd + 3) : s;
        // 主机段截止于第一个 '/' '?' '#'
        int end = afterScheme.length();
        for (int i = 0; i < afterScheme.length(); i++) {
            char c = afterScheme.charAt(i);
            if (c == '/' || c == '?' || c == '#') {
                end = i;
                break;
            }
        }
        String hostPort = afterScheme.substring(0, end);
        if (hostPort.isEmpty()) {
            return null;
        }
        // 去 userinfo（user:pass@host）
        int at = hostPort.lastIndexOf('@');
        if (at >= 0) {
            hostPort = hostPort.substring(at + 1);
        }
        // 去端口（IPv6 字面量 [..]:port 除外——投屏 URL 实际不会出现）
        int colon = hostPort.indexOf(':');
        if (colon >= 0) {
            hostPort = hostPort.substring(0, colon);
        }
        return hostPort;
    }
}