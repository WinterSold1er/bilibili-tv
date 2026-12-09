package com.wintersold1er.bilitv;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Locale;

/**
 * TV 端登录凭据存储（扫码登录拿到的 access_key 等）：
 * - 独立 prefs 文件 "bilitv_tv_auth"，与 Web Cookie 登录（AuthSession 的
 *   "bilitv_auth"）及通用 Prefs（"bilitv_prefs"）完全隔离——
 *   TV 登录不读不写不覆盖 Web 凭据，两套登录态并存；
 * - 字段：access_key（= poll 成功的 access_token）、refresh_token、mid、
 *   expires_at（过期毫秒时间戳；0 = 服务端未返回 expires_in，视为未过期）、
 *   tv_local_id（扫码会话标识，持久化保证稳定）；
 * - local_id 优先复用 App 既有 buvid3（"XX" + 大写 32 hex），无则按
 *   buvid 格式合成并持久化（同一台设备始终同一个，轮询会话才对得上）；
 * - 安全：access_key 等同账号凭据——绝不打日志、绝不进 UI，
 *   只存本机私有 prefs（与 Cookie 同等待遇）。
 * 须在任意 TvAuthStore 调用前 init(Context)。
 */
public final class TvAuthStore {

    /** 独立文件：与 Web 凭据（bilitv_auth）、通用 Prefs（bilitv_prefs）隔离。 */
    private static final String FILE = "bilitv_tv_auth";

    private static SharedPreferences sPrefs;

    private TvAuthStore() {
    }

    public static void init(Context context) {
        if (sPrefs == null && context != null) {
            sPrefs = context.getApplicationContext()
                    .getSharedPreferences(FILE, Context.MODE_PRIVATE);
        }
    }

    private static SharedPreferences prefs() {
        if (sPrefs == null) {
            throw new IllegalStateException("TvAuthStore.init(Context) 未调用");
        }
        return sPrefs;
    }

    // ---------------------------------------------------------------- 凭据

    /**
     * 保存 TV 登录凭据（poll code=0 的响应字段）。
     *
     * @param accessKey  TV access_key（= access_token；为空视为无效凭据）
     * @param refreshToken 续期 token（可 null）
     * @param mid        用户 mid（无则 0）
     * @param expiresAt  过期毫秒时间戳；服务端未返回 expires_in 时传 0（视为未过期）
     * @return true 表示已保存
     */
    public static boolean saveTvCredential(String accessKey, String refreshToken,
                                           long mid, long expiresAt) {
        if (isBlank(accessKey)) {
            return false;
        }
        prefs().edit()
                .putString("access_key", accessKey)
                .putString("refresh_token", refreshToken == null ? "" : refreshToken)
                .putLong("mid", mid)
                .putLong("expires_at", expiresAt)
                .apply();
        return true;
    }

    /** 是否已有有效 TV 凭据：access_key 非空且未过期（expires_at=0 视为未过期）。 */
    public static boolean isValid() {
        if (sPrefs == null) {
            return false;
        }
        String key = sPrefs.getString("access_key", null);
        if (isBlank(key)) {
            return false;
        }
        long expiresAt = sPrefs.getLong("expires_at", 0L);
        return expiresAt <= 0L || System.currentTimeMillis() < expiresAt;
    }

    /** access_key（未登录/已清返回 null）。调用方勿写日志。 */
    public static String accessKey() {
        return sPrefs == null ? null : sPrefs.getString("access_key", null);
    }

    /** 续期 token（无则 null）。 */
    public static String refreshToken() {
        return sPrefs == null ? null : sPrefs.getString("refresh_token", null);
    }

    /** 用户 mid（无则 0）。 */
    public static long mid() {
        return sPrefs == null ? 0L : sPrefs.getLong("mid", 0L);
    }

    /** 过期毫秒时间戳（0 = 未返回 expires_in）。 */
    public static long expiresAt() {
        return sPrefs == null ? 0L : sPrefs.getLong("expires_at", 0L);
    }

    /** 清空 TV 凭据（不影响 Web Cookie 登录——不同 prefs 文件）。 */
    public static void clear() {
        if (sPrefs == null) {
            return;
        }
        sPrefs.edit()
                .remove("access_key")
                .remove("refresh_token")
                .remove("mid")
                .remove("expires_at")
                .apply();
    }

    // ---------------------------------------------------------------- local_id（扫码会话标识）

    /**
     * 扫码登录 local_id（buvid 格式）：首次生成后持久化，之后恒定复用——
     * 申请二维码与轮询必须同一个 local_id，会话才对得上。
     * 优先复用 App 既有 buvid3（{@link Prefs#buvid3()}，"XX" + 大写 32 hex）；
     * Prefs 未初始化或无 buvid3 时按探测实证公式合成（{@link TvAuthClient#generateLocalId()}）。
     */
    public static String localId() {
        SharedPreferences sp = prefs();
        String stored = sp.getString("tv_local_id", null);
        if (!isBlank(stored)) {
            return stored;
        }
        String id;
        String buvid3 = null;
        try {
            buvid3 = Prefs.buvid3();
        } catch (RuntimeException re) {
            // Prefs 未初始化：不阻断 TV 登录，走本地合成分支
        }
        if (!isBlank(buvid3)) {
            id = "XX" + buvid3.toUpperCase(Locale.US); // 复用 buvid3：XX + 32 位大写 hex
        } else {
            id = TvAuthClient.generateLocalId();       // buvid 格式 md5 合成
        }
        sp.edit().putString("tv_local_id", id).apply();
        return id;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}