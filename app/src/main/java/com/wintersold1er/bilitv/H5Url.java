package com.wintersold1er.bilitv;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * H5（WebView）入口纯逻辑：URL 安全校验、query 追加、vip_bar 派生 URL。
 * 零 Android 依赖（仅 {@link Models} 数据类），JVM 可测。
 *
 * <p>官方对齐（ibili-spec decoded，reviewer-30 调研）：</p>
 * <ul>
 *   <li>{@code permission_info}（code 7）→ ScrollableWebViewActivity；无 uri 时
 *       硬编码兜底 {@link #PERMISSION_INFO_FALLBACK_URL}；</li>
 *   <li>{@code proj_guide}（code 15）→ WebViewActivity；无 uri 时取
 *       ConfigManager {@code webview.scan_cast_url}，本 app 无该远程配置，
 *       直接兜底 {@link #PROJ_GUIDE_FALLBACK_URL}；</li>
 *   <li>{@code privilege_button} → personalCard.vipJumpUrl 非空才跳转；</li>
 *   <li>{@code capital_btn} / {@code cl_my_asset} → AssetInfo.jumpUrl 非空时
 *       追加 {@code option=26} 与 {@code spmid_from=ott-platform.ott-me.0.0.pv}
 *       再跳转，空则 /coupon（本 app 无该页 → 安全 no-op，见 MineActivity）；</li>
 *   <li>官方 WebView 宿主 extras：{@code url} / {@code autoFocus} / {@code from}。
 *       {@code trace_id} / {@code theme} 追加未证实 → 本类不臆造。</li>
 * </ul>
 *
 * <p>安全口径：仅允许 {@code https://} 且 host 非空。{@code http://} /
 * {@code javascript:} / {@code file:} / 空 / 无 host / 解析异常一律拒绝，
 * 进入 WebViewActivity 前统一用 {@link #isAllowedUrl(String)} 校验。</p>
 */
public final class H5Url {

    private H5Url() {
    }

    /** WebViewActivity / ScrollableWebViewActivity extras 名（官方符号名）。 */
    public static final String EXTRA_URL = "url";
    public static final String EXTRA_AUTO_FOCUS = "autoFocus";
    public static final String EXTRA_FROM = "from";

    /** permission_info（code 7）无 uri 时的硬编码兜底（官方 ScrollableWebViewActivity 调用点）。 */
    public static final String PERMISSION_INFO_FALLBACK_URL =
            "https://www.snm0516.aisee.tv/blackboard/tv/activity-upTFdsm9tL.html";

    /** proj_guide（code 15）无 uri 且无远程配置 webview.scan_cast_url 时的兜底。 */
    public static final String PROJ_GUIDE_FALLBACK_URL =
            "https://www.bilibili.com/blackboard/tv/activity-Zogxj2QQMw.html";

    /** proj_guide 启动 WebViewActivity 时的 {@code from}（官方 proj_guide 路由实证）。 */
    public static final String PROJ_GUIDE_FROM =
            "ott-platform.account.common-functions.scan-cast-entry.click";

    /** capital 跳转追加参数（官方 capital_btn / cl_my_asset 语义）。 */
    public static final String CAPITAL_OPTION_KEY = "option";
    public static final String CAPITAL_OPTION_VALUE = "26";
    public static final String CAPITAL_SPMID_FROM_KEY = "spmid_from";
    public static final String CAPITAL_SPMID_FROM_VALUE = "ott-platform.ott-me.0.0.pv";

    /**
     * 仅允许 https + host 非空。null / 空白 / 含空白字符 / scheme 非 https /
     * host 缺失 / URI 解析异常 → false。大小写不敏感地识别 scheme。
     */
    public static boolean isAllowedUrl(String url) {
        if (url == null || url.trim().isEmpty()) {
            return false;
        }
        String trimmed = url.trim();
        for (int i = 0; i < trimmed.length(); i++) {
            if (Character.isWhitespace(trimmed.charAt(i))) {
                return false;
            }
        }
        try {
            URI uri = new URI(trimmed);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            return scheme != null && "https".equalsIgnoreCase(scheme)
                    && host != null && !host.isEmpty();
        } catch (URISyntaxException e) {
            return false;
        }
    }

    /**
     * 向 URL 追加 query 参数，保留已有 query 与顺序。
     *
     * <p>规则：无 query 时用 {@code ?} 分隔，有 query 时用 {@code &}；
     * 已存在的键（按键名精确匹配，不区分大小写处理）不重复添加，保留原值；
     * 追加顺序按 {@code params} 的迭代顺序（调用方用 {@link LinkedHashMap}
     * 保证有序）；键值以 UTF-8 URL 编码；fragment（{@code #...}）保留在末尾。
     * {@code params} 为 null/空或 url 为 null 时原样返回；键为空或值为 null
     * 的条目跳过（空字符串值追加为 {@code key=}）。</p>
     */
    public static String appendQuery(String url, Map<String, String> params) {
        if (url == null || params == null || params.isEmpty()) {
            return url;
        }
        String fragment = "";
        String base = url;
        int hash = base.indexOf('#');
        if (hash >= 0) {
            fragment = base.substring(hash);
            base = base.substring(0, hash);
        }
        java.util.Set<String> existingKeys = new java.util.HashSet<>();
        int q = base.indexOf('?');
        if (q >= 0 && q + 1 < base.length()) {
            for (String pair : base.substring(q + 1).split("&")) {
                if (pair.isEmpty()) {
                    continue;
                }
                int eq = pair.indexOf('=');
                existingKeys.add(eq >= 0 ? pair.substring(0, eq) : pair);
            }
        }
        // 先收集待追加片段：全部被跳过（重复键/空键/null 值）时原样返回，
        // 不在原 URL 上留下孤立的 '?' 或 '&'。
        java.util.List<String> additions = new java.util.ArrayList<>();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (e.getKey() == null || e.getKey().isEmpty() || e.getValue() == null) {
                continue;
            }
            if (existingKeys.contains(e.getKey())) {
                continue; // 重复键不叠加，保留已有值。
            }
            additions.add(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8)
                    + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8));
            existingKeys.add(e.getKey());
        }
        if (additions.isEmpty()) {
            return url;
        }
        StringBuilder sb = new StringBuilder(base);
        if (q < 0) {
            sb.append('?');
        } else if (q + 1 < base.length() && !base.endsWith("&")) {
            sb.append('&');
        }
        // query 为空（以 ? 结尾）或以 & 结尾时直接拼接，不多放分隔符。
        sb.append(String.join("&", additions));
        sb.append(fragment);
        return sb.toString();
    }

    /** permission_info：uri 合法则用之，否则硬编码兜底。 */
    public static String resolvePermissionInfoUrl(String uri) {
        return isAllowedUrl(uri) ? uri : PERMISSION_INFO_FALLBACK_URL;
    }

    /** proj_guide：uri 合法则用之，否则兜底（本 app 无远程 scan_cast_url 配置）。 */
    public static String resolveProjGuideUrl(String uri) {
        return isAllowedUrl(uri) ? uri : PROJ_GUIDE_FALLBACK_URL;
    }

    /**
     * privilege_button 跳转 URL：personalCard.vipJumpUrl 合法时原样返回，
     * 否则 null（调用方维持安全 no-op，不假跳）。
     */
    public static String privilegeUrl(Models.VipCombineData combine) {
        if (combine == null || combine.personalCard == null) {
            return null;
        }
        String url = combine.personalCard.vipJumpUrl;
        return isAllowedUrl(url) ? url : null;
    }

    /**
     * capital_btn / cl_my_asset 跳转 URL：AssetInfo.jumpUrl 合法时追加
     * {@code option=26} 与 {@code spmid_from=ott-platform.ott-me.0.0.pv}
     * （追加顺序即此顺序；已有同名键则不重复添加）；空/非法 → null，
     * 调用方维持安全 no-op（/coupon 页未实现，不假跳）。
     */
    public static String capitalUrl(Models.VipCombineData combine) {
        if (combine == null || combine.personalCard == null
                || combine.personalCard.assetInfo == null) {
            return null;
        }
        String jumpUrl = combine.personalCard.assetInfo.jumpUrl;
        if (!isAllowedUrl(jumpUrl)) {
            return null;
        }
        Map<String, String> params = new LinkedHashMap<>();
        params.put(CAPITAL_OPTION_KEY, CAPITAL_OPTION_VALUE);
        params.put(CAPITAL_SPMID_FROM_KEY, CAPITAL_SPMID_FROM_VALUE);
        return appendQuery(jumpUrl, params);
    }
}
