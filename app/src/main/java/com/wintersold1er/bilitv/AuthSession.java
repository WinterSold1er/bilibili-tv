package com.wintersold1er.bilitv;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import androidx.annotation.Nullable;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 登录态管理（Cookie 导入 + 二维码登录共用）：
 * - Cookie 持久化到 SharedPreferences（SESSDATA/bili_jct/DedeUserID/buvid3/sid 及原始串），
 *   重启后自动恢复；登出即清空；
 * - 保存 nav 返回的用户信息缓存（uname/face/vipStatus/vipType/vipDueDate），
 *   “我的”页免等待即可显示，进入页面后再异步刷新；
 * - 所有值只存本机私有 prefs，不写入日志、不提交仓库。
 */
public final class AuthSession {

    private static final String FILE = "bilitv_auth";

    private static SharedPreferences sPrefs;

    private AuthSession() {
    }

    public static void init(Context context) {
        if (sPrefs == null && context != null) {
            sPrefs = context.getApplicationContext()
                    .getSharedPreferences(FILE, Context.MODE_PRIVATE);
        }
    }

    private static SharedPreferences prefs() {
        if (sPrefs == null) {
            throw new IllegalStateException("AuthSession.init(Context) 未调用");
        }
        return sPrefs;
    }

    // ---------------------------------------------------------------- Cookie

    /** 是否已登录（以 SESSDATA 存在为准；init 前视为未登录）。 */
    public static boolean isLogin() {
        return sPrefs != null && !TextUtils.isEmpty(sPrefs.getString("sessdata", null));
    }

    /**
     * 解析并保存 Cookie 串。
     * 兼容 "k=v; k=v" 单行、多行粘贴、Netscape cookie.txt（# 注释行忽略）。
     *
     * @return 解析出的键值对（保持出现顺序）；输入为空返回空 Map
     */
    public static Map<String, String> parseCookieString(String raw) {
        Map<String, String> out = new LinkedHashMap<>();
        if (isEmpty(raw)) {
            return out;
        }
        // 统一换行后按 ; 或换行切分，逐段取第一个 = 前后为 key/value
        String normalized = raw.replace('\r', ' ').replace('\n', ';');
        for (String seg : normalized.split(";")) {
            String s = seg.trim();
            if (s.isEmpty() || s.startsWith("#")) {
                continue;
            }
            int eq = s.indexOf('=');
            if (eq <= 0 || eq == s.length() - 1) {
                continue; // 无 = 或空 value 的段丢弃
            }
            String key = s.substring(0, eq).trim();
            String value = s.substring(eq + 1).trim();
            if (!key.isEmpty() && !value.isEmpty()) {
                out.put(key, value);
            }
        }
        return out;
    }

    /**
     * Set-Cookie 响应头列表 → "k=v; k=v" Cookie 串：每个头只取 name=value 部分，
     * 丢弃 Path/Domain/Expires 等属性。扫码登录成功时 B 站通过 Set-Cookie 头
     * 下发 SESSDATA/bili_jct/DedeUserID（及 buvid3/sid 等）。
     * 纯函数，不触碰 Android API，便于单元测试。
     *
     * @return 含 SESSDATA 时返回 Cookie 串；列表为空/不含 SESSDATA 返回 null
     */
    @Nullable
    public static String cookieFromSetCookieHeaders(@Nullable List<String> headers) {
        if (headers == null || headers.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        boolean hasSessdata = false;
        for (String h : headers) {
            if (isEmpty(h)) {
                continue;
            }
            int semi = h.indexOf(';');
            String pair = (semi >= 0 ? h.substring(0, semi) : h).trim();
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue; // 无 = 的段（畸形头）丢弃
            }
            String key = pair.substring(0, eq).trim();
            if ("SESSDATA".equals(key)) {
                hasSessdata = true;
            }
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append(pair);
        }
        return hasSessdata ? sb.toString() : null;
    }

    private static boolean isEmpty(String s) {
        return s == null || s.isEmpty();
    }

    /**
     * 保存登录 Cookie：解析后持久化关键项 + 原始串。
     * 至少需要 SESSDATA 与 DedeUserID 才算有效登录凭据。
     *
     * @return true 表示保存成功（凭据齐全）
     */
    public static boolean saveCookieString(String raw) {
        Map<String, String> kv = parseCookieString(raw);
        if (kv.isEmpty()) {
            return false;
        }
        String sessdata = kv.get("SESSDATA");
        String dedeId = kv.get("DedeUserID");
        if (TextUtils.isEmpty(sessdata) || TextUtils.isEmpty(dedeId)) {
            return false; // 缺少关键凭据，视为无效 Cookie
        }
        SharedPreferences sp = prefs();
        SharedPreferences.Editor ed = sp.edit();
        ed.putString("sessdata", sessdata);
        ed.putString("bili_jct", nv(kv, "bili_jct"));
        ed.putString("dede_user_id", dedeId);
        ed.putString("sid", nv(kv, "sid"));
        String buvid3 = kv.get("buvid3");
        if (!TextUtils.isEmpty(buvid3)) {
            ed.putString("buvid3", buvid3);
        }
        ed.putString("raw_cookie", raw.trim());
        ed.apply();
        return true;
    }

    private static String nv(Map<String, String> kv, String key) {
        String v = kv.get(key);
        return v == null ? "" : v;
    }

    /** 登出：清空全部登录凭据与用户信息缓存。 */
    public static void clear() {
        prefs().edit().clear().apply();
    }

    /**
     * 构造请求用 Cookie 头（登录后所有 API/播放请求自动携带）。
     * 未登录返回 null；缺 buvid3 时回退 {@link Prefs#buvid3()} 拼入（EMU-08-pixel-diff）。
     */
    public static String getCookieHeader() {
        if (!isLogin()) {
            return null;
        }
        SharedPreferences sp = prefs();
        StringBuilder sb = new StringBuilder();
        appendCookie(sb, sp.getString("sessdata", null), "SESSDATA");
        appendCookie(sb, sp.getString("bili_jct", null), "bili_jct");
        appendCookie(sb, sp.getString("dede_user_id", null), "DedeUserID");
        appendCookie(sb, sp.getString("buvid3", null), "buvid3");
        appendCookie(sb, sp.getString("sid", null), "sid");
        String s = sb.toString();
        if (s.isEmpty()) {
            return null;
        }
        // EMU-08-pixel-diff 修复：auth prefs 的 buvid3 键仅在粘贴原始 cookie 含 buvid3 时
        // 写入（登录态通常缺失），而 B 站 search/type 对缺 buvid3 的登录请求概率性风控
        // （HTTP 412）。缺失时回退 bilitv_prefs.xml（Prefs.buvid3()，持久化复用，与未登录
        // 搜索同源）；appendBuvid3Fallback 在头已含 buvid3= 时不重复追加、无可用值不伪造。
        String buvid3 = sp.getString("buvid3", null);
        return appendBuvid3Fallback(s, !isEmpty(buvid3) ? buvid3 : Prefs.buvid3());
    }

    private static void appendCookie(StringBuilder sb, String value, String key) {
        if (TextUtils.isEmpty(value)) {
            return;
        }
        if (sb.length() > 0) {
            sb.append("; ");
        }
        sb.append(key).append('=').append(value);
    }

    /**
     * 纯函数：Cookie 头缺 buvid3 时追加回退 buvid3（EMU-08-pixel-diff 修复核心）。
     * 背景：B 站 search/type 对缺 buvid3 的登录请求概率性风控（HTTP 412 "request was
     * banned"，实测无 buvid3 ≈60% 封禁、带 buvid3 0/11 全 200）。规则：
     * <ul>
     *   <li>头为空 / 无可用回退值（null、空、纯空白）/ 头已含 "buvid3=" 段 → 原样返回
     *       （不伪造、不重复追加、不产出空值 "buvid3="）；</li>
     *   <li>否则末尾追加 "; buvid3=&lt;值&gt;"（尾部多余分号先规整，避免 "; ;"）。
     *       buvid3 为字母数字值，不做 URL 编码、不打印其值。</li>
     * </ul>
     */
    @Nullable
    static String appendBuvid3Fallback(@Nullable String cookieHeader, @Nullable String fallbackBuvid3) {
        if (isEmpty(cookieHeader)) {
            return cookieHeader; // 无头可合并（未登录/空）→ 保持原样
        }
        String fb = fallbackBuvid3 == null ? null : fallbackBuvid3.trim();
        if (fb == null || fb.isEmpty()) {
            return cookieHeader; // 无可用 buvid3 → 不伪造、不出空值
        }
        if (containsCookieKey(cookieHeader, "buvid3")) {
            return cookieHeader; // 已有 buvid3 → 不重复追加、不覆盖
        }
        String base = cookieHeader.trim();
        while (base.endsWith(";")) {
            base = base.substring(0, base.length() - 1).trim();
        }
        if (base.isEmpty()) {
            return cookieHeader; // 仅分号/空白，无真实内容 → 保持原样
        }
        return base + "; buvid3=" + fb;
    }

    /**
     * 纯函数：Cookie 头是否已含 "key=" 段（'=' 锚定前缀匹配、大小写敏感，与
     * {@link #cookieValueFromString} 同口径；防 buvid3_token 之类前缀串扰）。
     */
    static boolean containsCookieKey(@Nullable String cookieHeader, String key) {
        if (isEmpty(cookieHeader) || isEmpty(key)) {
            return false;
        }
        String prefix = key + "=";
        for (String part : cookieHeader.split(";")) {
            if (part.trim().startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 按名取单个 Cookie 值（如 "bili_jct"/"SESSDATA"，观看进度上报的 csrf 用）：
     * 先查持久化的原始 Cookie 串（服务端下发名精确匹配），未命中再按名映射到
     * 分项存储（大小写不敏感）。未 init/未登录/取不到一律返回 null；
     * 任何路径都不打印 Cookie 值。
     */
    @Nullable
    public static String getCookieValue(String name) {
        if (isEmpty(name) || sPrefs == null) {
            return null;
        }
        String v = cookieValueFromString(sPrefs.getString("raw_cookie", null), name);
        if (v != null) {
            return v;
        }
        String key = prefKeyForCookieName(name);
        if (key == null) {
            return null;
        }
        String val = sPrefs.getString(key, null);
        return isEmpty(val) ? null : val;
    }

    /**
     * 纯函数：从 "k=v; k=v" Cookie 串提取单个值（按 ; 切分、去空白、"name=" 前缀
     * 精确匹配，'=' 锚定防前缀串扰）。缺失/空值/非法输入返回 null；
     * 不打印任何 Cookie 值。便于 JVM 单测。
     */
    @Nullable
    static String cookieValueFromString(@Nullable String rawCookie, String name) {
        if (isEmpty(rawCookie) || isEmpty(name)) {
            return null;
        }
        for (String part : rawCookie.split(";")) {
            String p = part.trim();
            if (p.startsWith(name + "=")) {
                String v = p.substring(name.length() + 1);
                return isEmpty(v) ? null : v;
            }
        }
        return null;
    }

    /** Cookie 名 → 分项存储 key 映射（存储 key 为小写；未知名返回 null）。 */
    private static String prefKeyForCookieName(String name) {
        if ("SESSDATA".equalsIgnoreCase(name)) {
            return "sessdata";
        }
        if ("bili_jct".equalsIgnoreCase(name)) {
            return "bili_jct";
        }
        if ("DedeUserID".equalsIgnoreCase(name) || "dede_user_id".equalsIgnoreCase(name)) {
            return "dede_user_id";
        }
        if ("buvid3".equalsIgnoreCase(name)) {
            return "buvid3";
        }
        if ("sid".equalsIgnoreCase(name)) {
            return "sid";
        }
        return null;
    }

    // ---------------------------------------------------------------- nav 用户信息缓存

    public static void saveNavInfo(String uname, String face, int vipStatus,
                                  int vipType, long vipDueDate) {
        SharedPreferences sp = prefs();
        sp.edit()
                .putString("uname", uname == null ? "" : uname)
                .putString("face", face == null ? "" : face)
                .putInt("vip_status", vipStatus)
                .putInt("vip_type", vipType)
                .putLong("vip_due_date", vipDueDate)
                .apply();
    }

    /**
     * Web Cookie 态用户 mid：saveCookieString 时保存的 DedeUserID（收藏夹
     * list-all 的 up_mid 用）。未 init/未保存/非数字 → 0（调用方走 fetchNav
     * 兜底）。仅返回用户 id，不返回任何 Cookie/token 值。
     */
    public static long mid() {
        if (sPrefs == null) {
            return 0L;
        }
        return parseMid(sPrefs.getString("dede_user_id", null));
    }

    /**
     * dede_user_id 字符串 → long 的纯解析（可单测，无 SharedPreferences 依赖）：
     * null/空/空白、非数字、负数、溢出 → 0；两侧空白容忍（" 123 " → 123）。
     * mid 语义上须为非负，负值按无效处理而非原样返回。
     */
    public static long parseMid(String raw) {
        if (raw == null) {
            return 0L;
        }
        String id = raw.trim();
        if (id.isEmpty()) {
            return 0L;
        }
        try {
            long value = Long.parseLong(id);
            return value < 0L ? 0L : value;
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    public static String uname() {
        return sPrefs == null ? "" : sPrefs.getString("uname", "");
    }

    public static String face() {
        return sPrefs == null ? "" : sPrefs.getString("face", "");
    }

    /** 是否大会员：vipStatus==1 且 vipType 为月度(1)/年度(2)会员。 */
    public static boolean isVip() {
        if (sPrefs == null) {
            return false;
        }
        int vipStatus = sPrefs.getInt("vip_status", 0);
        int vipType = sPrefs.getInt("vip_type", 0);
        return vipStatus == 1 && (vipType == 1 || vipType == 2);
    }

    /** 大会员状态文案：如“年度大会员 至 2027-04-28”/“大会员 至 …”/“非大会员”。 */
    public static String vipLabel() {
        if (!isVip()) {
            return "非大会员";
        }
        SharedPreferences sp = prefs();
        int vipType = sp.getInt("vip_type", 0);
        long due = sp.getLong("vip_due_date", 0L);
        String base = vipType == 2 ? "年度大会员" : "大会员";
        if (due <= 0) {
            return base;
        }
        // B 站按北京时间展示会员到期日（vipDueDate 为当日 0 点北京时间）
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA);
        sdf.setTimeZone(java.util.TimeZone.getTimeZone("Asia/Shanghai"));
        return base + " 至 " + sdf.format(new Date(due));
    }
}
