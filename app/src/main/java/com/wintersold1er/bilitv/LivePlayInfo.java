package com.wintersold1er.bilitv;

import java.util.List;

/**
 * 直播播放地址（由 getRoomPlayInfo 深层 JSON 拼装而成）。
 *
 * URL 构造规则（实测，最大坑点）：
 *   完整 URL = url_info[].host + codec[].base_url + url_info[].extra
 *   - base_url 挂在 codec 对象上（不在 url_info 上），以 "?" 结尾，已含路径；
 *   - url_info[] 有 2 个条目 = 2 个 CDN host，互为 fallback（第一个失败切第二个）；
 *   - extra 内 expires 约 12h 有效，播放中断/超时需重新拉取。
 * 协议：protocol_name "http_stream"=FLV（TV 端推荐）、"http_hls"=HLS；
 * 清晰度 current_qn：250=原画、400=蓝光 1080P（弱网降级用）。
 * Raw* 嵌套类对应响应 JSON 结构，仅供客户端解析使用。
 */
public class LivePlayInfo {

    /** 主 CDN 播放地址（host + base_url + extra）。 */
    public String url;
    /** 备用 CDN 地址（url_info 第二个条目；无备用时为 null）。 */
    public String backupUrl;
    /** "flv"（http_stream）或 "hls"（http_hls）。 */
    public String format;
    /** current_qn：250=原画 400=蓝光 1080P。 */
    public int qn;
    /** "avc" / "hevc"。 */
    public String codec;

    // ---------------------------------------------------------------- getRoomPlayInfo 原始 JSON 结构

    public static class RawPlayInfo {
        public RawPlayurlInfo playurl_info;
    }

    public static class RawPlayurlInfo {
        public RawPlayurl playurl;
    }

    public static class RawPlayurl {
        public List<RawStream> stream;
    }

    public static class RawStream {
        /** "http_stream"（FLV）/ "http_hls"。 */
        public String protocol_name;
        public List<RawFormat> format;
    }

    public static class RawFormat {
        /** "flv" / "ts" / "fmp4"。 */
        public String format_name;
        public List<RawCodec> codec;
    }

    public static class RawCodec {
        /** "avc" / "hevc"。 */
        public String codec_name;
        public int current_qn;
        public List<Integer> accept_qn;
        /** ⚠️ 在 codec 对象上（不在 url_info 上），以 "?" 结尾。 */
        public String base_url;
        public List<RawUrlInfo> url_info;
    }

    public static class RawUrlInfo {
        public String host;
        /** 签名查询串：expires=...&sign=...&qn=...。 */
        public String extra;
        public long stream_ttl;
    }

    // ---------------------------------------------------------------- 选流逻辑（纯 Java，便于 host 端验证）

    /**
     * 从 getRoomPlayInfo 深层 JSON 选取最优播放地址；无可用流返回 null。
     * 评分：协议（FLV http_stream > 其余）> 编码（avc > hevc）> 清晰度（原画 250 优先，
     * 其次蓝光 400+）。http_stream（FLV）项即 TV 端可直接播放的协议。
     */
    public static LivePlayInfo pick(RawPlayInfo raw) {
        if (raw == null || raw.playurl_info == null || raw.playurl_info.playurl == null) {
            return null;
        }
        java.util.List<RawStream> streams = raw.playurl_info.playurl.stream;
        if (streams == null) {
            return null;
        }
        LivePlayInfo best = null;
        int bestScore = -1;
        for (RawStream stream : streams) {
            if (stream == null || stream.format == null) {
                continue;
            }
            boolean isFlv = "http_stream".equals(stream.protocol_name);
            int protocolScore = isFlv ? 4 : 2;
            String format = isFlv ? "flv" : "hls";
            for (RawFormat f : stream.format) {
                if (f == null || f.codec == null) {
                    continue;
                }
                for (RawCodec c : f.codec) {
                    if (c == null || c.base_url == null || c.base_url.isEmpty()
                            || c.url_info == null || c.url_info.isEmpty()) {
                        continue;
                    }
                    int codecScore = "avc".equals(c.codec_name) ? 2 : 1;
                    int qnScore = c.current_qn == 250 ? 4 : (c.current_qn >= 400 ? 3 : 1);
                    int score = protocolScore * 100 + codecScore * 10 + qnScore;
                    if (score <= bestScore) {
                        continue;
                    }
                    String url = buildUrl(c.url_info.get(0), c.base_url);
                    if (url == null) {
                        continue;
                    }
                    LivePlayInfo info = new LivePlayInfo();
                    info.url = url;
                    // url_info 第二条目为备用 CDN（主 host 失败时切换）
                    info.backupUrl = c.url_info.size() > 1
                            ? buildUrl(c.url_info.get(1), c.base_url) : null;
                    info.format = format;
                    info.qn = c.current_qn;
                    info.codec = c.codec_name;
                    best = info;
                    bestScore = score;
                }
            }
        }
        return best;
    }

    /** 拼直播 URL：host + base_url（以 "?" 结尾）+ extra（签名查询串）。 */
    private static String buildUrl(RawUrlInfo ui, String baseUrl) {
        if (ui == null || ui.host == null || ui.host.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder(ui.host);
        if (baseUrl != null) {
            sb.append(baseUrl);
        }
        if (ui.extra != null) {
            sb.append(ui.extra);
        }
        return sb.toString();
    }
}