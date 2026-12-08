package com.wintersold1er.bilitv;

import android.util.Log;

import org.json.JSONObject;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import java.util.TreeMap;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * B 站 WBI 签名（getDanmuInfo 等接口必需）。纯 Java，无第三方依赖。
 *
 * <p>流程（与实测规格 live-ws-spec/SPEC.md §1.2 一致）：
 * <ol>
 *   <li>匿名 GET https://api.bilibili.com/x/web-interface/nav →
 *       data.wbi_img.img_url / sub_url 各取文件名（去扩展名）拼接为 raw_key（64 字符）；</li>
 *   <li>用固定混淆表 {@link #MIXIN_KEY_ENC_TAB} 重排 raw_key，取前 32 字符 = mixin_key；</li>
 *   <li>业务参数 + wts（秒级时间戳）按 key 字典序排序 urlencode，
 *       w_rid = md5(query + mixin_key)（32 位小写十六进制）。</li>
 * </ol>
 *
 * <p>nav 结果缓存约 10 分钟（缓存命中不再发请求）。所有方法均应在后台线程调用
 * （nav 拉取为同步 HTTP）；mixinKey 缓存带锁，可安全并发。
 */
public final class WbiSigner {

    public static final String TAG = "BiliTV.LiveDanmaku";

    private static final String NAV_URL = "https://api.bilibili.com/x/web-interface/nav";
    /** 与实测脚本 ws_verify.py 一致的混淆表（64 个下标）。 */
    private static final int[] MIXIN_KEY_ENC_TAB = {
            46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35, 27, 43, 5,
            49, 33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13, 37, 48, 7, 16, 24, 55,
            40, 61, 26, 17, 0, 1, 60, 51, 30, 4, 22, 25, 54, 21, 56, 59, 6, 63, 57,
            62, 11, 36, 20, 34, 44, 52,
    };
    private static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    /** nav 缓存 TTL：约 10 分钟。 */
    private static final long CACHE_TTL_MS = 10L * 60L * 1000L;

    private static String cachedMixinKey;
    private static long cachedAtMs;
    /** nav 请求计数（风控记录用；仅统计实际发出的请求）。 */
    private static int navRequestCount;

    /**
     * 匿名设备标识 buvid3（32 位 hex UUID + "infoc"，真实 B 站客户端必带）。
     * 实测：缺失 buvid3 时 OkHttp（非浏览器 TLS 指纹）请求 getDanmuInfo 返回 -352；
     * 带上 buvid3 后 code=0（2026-12-07 主机对照实验）。进程级生成；
     * 后续可考虑持久化到 Prefs 提升设备标识稳定性（Prefs 属他人写范围，暂不动）。
     */
    private static final String BUVID3 =
            java.util.UUID.randomUUID().toString().replace("-", "") + "infoc";

    /** Cookie 头值：buvid3=<id>（nav / getDanmuInfo / WS 握手统一携带）。 */
    public static String buvid3Cookie() {
        return "buvid3=" + BUVID3;
    }

    /** 最近一次 B 站 API 请求时间戳（nav / getDanmuInfo 共享串行闸门）。 */
    private static long lastApiMs;

    /**
     * 串行 + ≥minMs 间隔闸门：阻塞调用线程（仅限后台线程，禁止主线程）直到
     * 可以发出 B 站 HTTP 请求，并刷新时间戳。风控纪律：所有 B 站请求串行、
     * 间隔 ≥minMs（nav 与 getDanmuInfo 共享同一闸门）。
     */
    public static synchronized void awaitApiSlot(long minMs) {
        long wait = lastApiMs + minMs - System.currentTimeMillis();
        if (wait > 0) {
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        lastApiMs = System.currentTimeMillis();
    }

    private WbiSigner() {
    }

    /**
     * 取 mixin_key（缓存 10 分钟）。同步网络调用，后台线程执行。
     * 匿名 nav 返回 code=-101 属正常（wbi_img 仍有效），仅 data/wbi_img 缺失才失败。
     *
     * @throws IOException 网络失败或响应缺少 wbi_img
     */
    public static synchronized String mixinKey(OkHttpClient http) throws IOException {
        long now = System.currentTimeMillis();
        if (cachedMixinKey != null && now - cachedAtMs < CACHE_TTL_MS) {
            return cachedMixinKey;
        }
        Request req = new Request.Builder()
                .url(NAV_URL)
                .header("User-Agent", UA)
                .header("Referer", "https://live.bilibili.com/")
                .header("Cookie", buvid3Cookie())
                .build();
        awaitApiSlot(2_000L); // nav 与 getDanmuInfo 共享串行闸门（≥2s，风控纪律）
        navRequestCount++;
        Log.i(TAG, "nav request #" + navRequestCount + " (WBI key)");
        try (Response resp = http.newCall(req).execute()) {
            ResponseBody body = resp.body();
            String text = body == null ? "" : body.string();
            JSONObject root = new JSONObject(text);
            // 注意：匿名访问 nav 实测返回 code=-101（账号未登录），但 data.wbi_img 有效
            // （与 ws_verify.py 一致：不检查 code，只取 wbi_img）。仅当 data/wbi_img 缺失才算失败。
            int code = root.optInt("code", -1);
            JSONObject data = root.optJSONObject("data");
            JSONObject wbi = data == null ? null : data.optJSONObject("wbi_img");
            if (wbi == null) {
                throw new IOException("nav code=" + code + " without wbi_img: "
                        + root.optString("message"));
            }
            String raw = fileNameOf(wbi.getString("img_url")) + fileNameOf(wbi.getString("sub_url"));
            if (raw.length() < 64) {
                throw new IOException("wbi img/sub url unexpected: len=" + raw.length());
            }
            StringBuilder sb = new StringBuilder(64);
            for (int i : MIXIN_KEY_ENC_TAB) {
                sb.append(raw.charAt(i));
            }
            cachedMixinKey = sb.substring(0, 32);
            cachedAtMs = System.currentTimeMillis();
            Log.i(TAG, "WBI mixin key cached (ttl=10min)");
            return cachedMixinKey;
        } catch (org.json.JSONException e) {
            throw new IOException("nav response parse failed: " + e.getMessage(), e);
        }
    }

    /**
     * 对业务参数签名：加入 wts，按 key 字典序排序 urlencode，w_rid = md5(query + mixinKey)。
     *
     * @return 完整查询串（含 wts 与 w_rid），可直接拼到 URL。
     */
    public static String signParams(Map<String, String> params, String mixinKey)
            throws NoSuchAlgorithmException, java.io.UnsupportedEncodingException {
        TreeMap<String, String> sorted = new TreeMap<>(params);
        sorted.put("wts", String.valueOf(System.currentTimeMillis() / 1000L));
        StringBuilder query = new StringBuilder();
        for (Map.Entry<String, String> e : sorted.entrySet()) {
            if (query.length() > 0) {
                query.append('&');
            }
            query.append(encode(e.getKey())).append('=').append(encode(e.getValue()));
        }
        // w_rid = md5(不含 w_rid 的排序查询串 + mixinKey)；最终查询串按字典序含 w_rid
        // （与 ws_verify.py 已验证格式一致：id & room_id & w_rid & wts）。
        String rid = md5HexLower(query.toString() + mixinKey);
        sorted.put("w_rid", rid);
        StringBuilder full = new StringBuilder();
        for (Map.Entry<String, String> e : sorted.entrySet()) {
            if (full.length() > 0) {
                full.append('&');
            }
            full.append(encode(e.getKey())).append('=').append(encode(e.getValue()));
        }
        return full.toString();
    }

    /** 32 位小写十六进制 MD5。 */
    public static String md5HexLower(String s) throws NoSuchAlgorithmException {
        MessageDigest md = MessageDigest.getInstance("MD5");
        byte[] digest = md.digest(s.getBytes(java.nio.charset.Charset.forName("UTF-8")));
        StringBuilder sb = new StringBuilder(32);
        for (byte b : digest) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    /** 使缓存的 mixin_key 失效（如下次请求疑似风控时强制重取）。 */
    public static synchronized void invalidateCache() {
        cachedMixinKey = null;
        cachedAtMs = 0;
    }

    /** nav 实际请求次数（风控记录用）。 */
    public static synchronized int navRequestCount() {
        return navRequestCount;
    }

    private static String encode(String v) throws java.io.UnsupportedEncodingException {
        return java.net.URLEncoder.encode(v, "UTF-8");
    }

    /** 取 URL 文件名（去扩展名）：…/abc.png → abc。 */
    private static String fileNameOf(String url) {
        String name = url;
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        int dot = name.indexOf('.');
        if (dot > 0) {
            name = name.substring(0, dot);
        }
        return name;
    }
}