package com.wintersold1er.bilitv;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.provider.Settings;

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
    private static Context sAppContext;

    private TvAuthStore() {
    }

    public static void init(Context context) {
        if (sPrefs == null && context != null) {
            sAppContext = context.getApplicationContext();
            sPrefs = sAppContext.getSharedPreferences(FILE, Context.MODE_PRIVATE);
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

    /**
     * 短信/账号登录 device_tourist_id：官方 BiliPassportApi.j() 仅返回
     * {@code BiliConfig.touristId}，为空则 {@code ""}（decoded 无 md5 派生）。
     * 本应用无 touristId 来源，故返回 {@code ""}（不编造派生值）。
     */
    public static String deviceTouristId() {
        return "";
    }

    /**
     * 设备 DID 近似（HwIdHelper.getDid 的本地近似，未证实点）：
     * 官方优先级 EnvironmentManager.getDid（原生）→ a()：getHwID2
     * （Wi-Fi MAC 小写 hex + "|" + bdaddr）长度 ≥4 取之，否则
     * {@code ANDROID_ID + "@" + Build.MODEL（去空白）}，再经 encode() 混淆。
     * 本应用无原生 getDid/bdaddr/encode()，近似为：有效 Wi-Fi MAC（非
     * 02:00:00:00:00:00 占位）优先，否则 ANDROID_ID@MODEL；结果持久化复用。
     * 纯 md5 后 16 位截取见 {@link PassportCrypto#deriveDid16}（官方口径）。
     */
    public static String deviceDid() {
        if (sPrefs != null) {
            String stored = sPrefs.getString("tv_device_did", null);
            if (!isBlank(stored)) {
                return stored;
            }
        }
        String did = null;
        if (sAppContext != null) {
            try {
                WifiManager wm = (WifiManager) sAppContext
                        .getSystemService(Context.WIFI_SERVICE);
                if (wm != null && wm.getWifiState() == WifiManager.WIFI_STATE_ENABLED) {
                    String mac = wm.getConnectionInfo().getMacAddress();
                    if (!isBlank(mac) && !"02:00:00:00:00:00".equalsIgnoreCase(mac)
                            && mac.replaceAll("[^0-9A-Fa-f]", "").length() >= 4) {
                        did = mac.replaceAll("[^0-9A-Fa-f]", "")
                                .toLowerCase(Locale.US);
                    }
                }
            } catch (RuntimeException re) {
                // Wi-Fi MAC 不可用（如权限/状态）：落 ANDROID_ID 兜底
            }
            if (isBlank(did)) {
                try {
                    String androidId = Settings.Secure.getString(
                            sAppContext.getContentResolver(), Settings.Secure.ANDROID_ID);
                    String model = Build.MODEL == null ? "" : Build.MODEL.replaceAll("\\s+", "");
                    if (!isBlank(androidId) || !model.isEmpty()) {
                        did = androidId + "@" + model;
                    }
                } catch (RuntimeException re) {
                    // 无 Context 权限等：返回空串，did16() 随之为空
                }
            }
        }
        if (!isBlank(did) && sPrefs != null) {
            sPrefs.edit().putString("tv_device_did", did).apply();
        }
        return did == null ? "" : did;
    }

    /** did16（token 字段）：官方口径 md5(设备 DID) 后 16 位。 */
    public static String did16() {
        return PassportCrypto.deriveDid16(deviceDid());
    }

    /**
     * 设备总内存 MiB 串（公共参数 memory）：官方 MemUtil.getMemoryInfo
     * 为 {@code totalMem / 0x100000}（MiB 整数），异常时返回 0；无
     * Context / 服务不可用 / totalMem ≤ 0 时同样返回 "0"。
     */
    public static String deviceMemory() {
        if (sAppContext == null) {
            return "0";
        }
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) sAppContext
                    .getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) {
                return "0";
            }
            android.app.ActivityManager.MemoryInfo info =
                    new android.app.ActivityManager.MemoryInfo();
            am.getMemoryInfo(info);
            return memoryMiB(info.totalMem);
        } catch (RuntimeException re) {
            return "0";
        }
    }

    /** totalMem 字节 → MiB 整数串（除以 1048576）；≤0 返回 "0"。纯逻辑可测。 */
    static String memoryMiB(long totalMem) {
        return totalMem > 0L ? String.valueOf(totalMem / 1048576L) : "0";
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
