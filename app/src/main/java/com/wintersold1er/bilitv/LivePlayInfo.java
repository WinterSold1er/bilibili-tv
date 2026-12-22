package com.wintersold1er.bilitv;

import java.util.List;

/**
 * 直播播放地址（由 getRoomPlayInfo 深层 JSON 拼装而成）。
 *
 * URL 构造规则（实测，最大坑点）：
 *   完整 URL = url_info[].host + codec[].base_url + url_info[].extra
 *   - base_url 挂在 codec 对象上（不在 url_info 上），以 "?" 结尾，已含路径；
 *   - url_info[] 每条 = 1 个 CDN host 线路（实测每 codec 2 条；全部保留为 lineUrls，
 *     第一个失败切下一个，官方直播线路下标切换同语义）；
 *   - extra 内 expires 约 12h 有效，播放中断/超时需重新拉取。
 * 协议：protocol_name "http_stream"=FLV（TV 端推荐）、"http_hls"=HLS；
 * 清晰度 current_qn：250=原画、400=蓝光 1080P（弱网降级用）。
 * Raw* 嵌套类对应响应 JSON 结构，仅供客户端解析使用。
 */
public class LivePlayInfo {

    /** 主 CDN 播放地址（host + base_url + extra）。兼容旧用法：恒为 {@link #lineUrls} 首条。 */
    public String url;
    /** 备用 CDN 地址（url_info 第二个条目；无备用时为 null）。兼容旧用法：恒为 {@link #lineUrls} 第 2 条。 */
    public String backupUrl;
    /**
     * 选中 codec 的全部 url_info 线路（按响应顺序、过滤 buildUrl 为 null 的条目）。
     * 官方对齐近似：官方 TV 直播线路来自 live_stream_v2 的 flv/ts/fmp4 数组
     * （每项 url/order/line_name），切换取列表下标对应 mUrl；app 侧数据源是
     * getRoomPlayInfo 的 url_info 数组（实测每 codec 2 条 host+extra），故把
     * 全部 url_info 视作线路列表，顺序与官方下标语义一致（0=主、其余=备用）。
     * 官方 n06.s() 按 cdn 参数去重；app 侧 url_info 互为不同 host，保留全部
     * （pick 评分选 codec 不变）。
     */
    public java.util.List<String> lineUrls = new java.util.ArrayList<>();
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
                    // 保留选中 codec 的全部 url_info 线路（顺序保留、过滤无效条目）。
                    java.util.List<String> lines = new java.util.ArrayList<>();
                    for (RawUrlInfo ui : c.url_info) {
                        String built = buildUrl(ui, c.base_url);
                        if (built != null) {
                            lines.add(built);
                        }
                    }
                    if (lines.isEmpty()) {
                        continue;
                    }
                    LivePlayInfo info = new LivePlayInfo();
                    info.lineUrls = lines;
                    info.url = lines.get(0);
                    // url_info 第二条目为备用 CDN（主 host 失败时切换）
                    info.backupUrl = lines.size() > 1 ? lines.get(1) : null;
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

    /**
     * 官方线路命名（LineMenuData$a.f()：mName 非空用 mName，否则 index 0 →「主线路」、
     * &gt;0 →「备用线路」+index（1-based）。app 侧 url_info 无 line_name 字段，
     * 恒走官方硬编码命名分支。
     */
    public static String lineName(int index) {
        return index <= 0 ? "主线路" : "备用线路" + index;
    }

    /** size 条线路的名称数组（与 {@link #lineName(int)} 同源；size&lt;=0 返回空数组）。 */
    public static String[] lineNames(int size) {
        if (size <= 0) {
            return new String[0];
        }
        String[] names = new String[size];
        for (int i = 0; i < size; i++) {
            names[i] = lineName(i);
        }
        return names;
    }

    /** 本实例线路名称数组（按 {@link #lineUrls} 条数）。 */
    public String[] lineNames() {
        return lineNames(lineUrls == null ? 0 : lineUrls.size());
    }

    /**
     * 官方 LineMenuData.m() 选线归一：index&lt;0 → 0，&gt;=size → %size。
     * size&lt;=0 返回 -1（无效，无可用线路）。
     */
    public static int wrapLineIndex(int index, int size) {
        if (size <= 0) {
            return -1;
        }
        if (index < 0) {
            return 0;
        }
        return index % size;
    }

    /** 按 wrap 归一后的下标取线路 URL；无线路/越界返回 null。 */
    public static String lineUrlAt(java.util.List<String> lines, int index) {
        if (lines == null || lines.isEmpty()) {
            return null;
        }
        int idx = wrapLineIndex(index, lines.size());
        return idx < 0 ? null : lines.get(idx);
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