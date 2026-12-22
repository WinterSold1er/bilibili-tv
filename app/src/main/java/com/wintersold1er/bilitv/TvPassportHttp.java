package com.wintersold1er.bilitv;

import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.IOException;
import java.util.Map;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * TV passport 签名表单请求底座（仅 TvSmsClient / TvAccountClient 使用）。
 * 官方 BiliPassportApi 经 LoginParamsInterceptor → DefaultRequestInterceptor
 * 注入公共参数（addCommonParam + LoginParamHelper）后 LibBili.signQuery 加签；
 * GET /key 经同一 f() 签名进 query。POST 与 GET 均在此合并
 * {@link PassportCrypto#buildCommonParams} 并以 {@link PassportCrypto#signedParams}
 * 加 appkey/sign（signParams 字典序 + RFC 3986 编码 + appsec MD5，与官方 SignedQuery.b() 一致，QR 已实证；
 * native signQuery 内部细节未解码，须真机验证）。
 * 回调统一切主线程；日志只打端点与 HTTP 码，绝不打 body/响应（可能含 token）。
 */
final class TvPassportHttp {

    private static final String TAG = "BiliTV.TvPassport";
    private static final MediaType FORM =
            MediaType.parse("application/x-www-form-urlencoded");
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .build();
    private static Handler MAIN;

    private TvPassportHttp() {
    }

    private static synchronized Handler main() {
        if (MAIN == null) {
            MAIN = new Handler(Looper.getMainLooper());
        }
        return MAIN;
    }

    static void postForm(String url, String label, Map<String, String> params,
                         final BiliClient.Callback<String> cb) {
        if (params == null || params.isEmpty()) {
            postError(cb, "请求参数为空");
            return;
        }
        String body;
        try {
            body = PassportCrypto.encodeSignedQuery(
                    PassportCrypto.signedParams(params, collectCommonParams()));
        } catch (RuntimeException re) {
            postError(cb, "签名失败：" + safeMsg(re));
            return;
        }
        if (body.isEmpty()) {
            postError(cb, "请求参数为空");
            return;
        }
        Log.d(TAG, "POST tv-passport " + label);
        Request request = new Request.Builder()
                .url(url)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json, text/plain, */*")
                .post(RequestBody.create(FORM, body))
                .build();
        dispatch(request, label, cb);
    }

    /** GET + 公共参数签名 query（官方 addCommonParamToUrl：合并后 signQuery 替换 query）。 */
    static void getJson(String url, String label, final BiliClient.Callback<String> cb) {
        String signed;
        try {
            signed = PassportCrypto.signedQueryString(collectCommonParams());
        } catch (RuntimeException re) {
            postError(cb, "签名失败：" + safeMsg(re));
            return;
        }
        Log.d(TAG, "GET tv-passport " + label);
        Request request = new Request.Builder()
                .url(url + signed)
                .header("Accept", "application/json, text/plain, */*")
                .build();
        dispatch(request, label, cb);
    }

    /**
     * 从现有上下文/设备采集官方公共参数真值；取不到的留空串由
     * {@link PassportCrypto#buildCommonParams} 按官方 fallback 处理。
     * TvAuthStore 未 init 时 localId/did 采集失败不阻断请求（空串兜底）。
     */
    private static Map<String, String> collectCommonParams() {
        PassportCrypto.DeviceInfo dev = new PassportCrypto.DeviceInfo();
        dev.brand = Build.BRAND;
        dev.model = Build.MODEL;
        dev.deviceName = Build.DEVICE;
        dev.release = Build.VERSION.RELEASE;
        dev.manufacturer = Build.MANUFACTURER;
        dev.sysVer = String.valueOf(Build.VERSION.SDK_INT);
        try {
            dev.localId = TvAuthStore.localId();
        } catch (RuntimeException re) {
            dev.localId = "";
        }
        try {
            dev.did = TvAuthStore.deviceDid();
        } catch (RuntimeException re) {
            dev.did = "";
        }
        dev.buildSn = collectBuildSn();
        try {
            dev.memory = TvAuthStore.deviceMemory();
        } catch (RuntimeException re) {
            dev.memory = "";
        }
        // networkstate/fingerprint/local_fingerprint：官方依赖 ConnectivityMonitor
        // 与原生 bl/jk，无本地来源 → 空串 fallback
        return PassportCrypto.buildCommonParams(dev);
    }

    /**
     * 设备 SN（官方 build_sn）：优先 Build.SERIAL（API 26+，可能抛
     * SecurityException / 返回 "unknown"），否则反射读系统属性
     * ro.serialno；任一不可读均返回 ""（明确取不到，不编造）。
     */
    private static String collectBuildSn() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                String serial = Build.SERIAL;
                if (serial != null && !serial.isEmpty()
                        && !"unknown".equalsIgnoreCase(serial)) {
                    return serial;
                }
            } catch (RuntimeException re) {
                // 无权限等：落 ro.serialno
            }
        }
        try {
            Class<?> props = Class.forName("android.os.SystemProperties");
            Object value = props.getMethod("get", String.class)
                    .invoke(null, "ro.serialno");
            if (value instanceof String && !((String) value).isEmpty()) {
                return (String) value;
            }
        } catch (ReflectiveOperationException | RuntimeException re) {
            // 隐藏 API 不可用：取不到
        }
        return "";
    }

    private static void dispatch(final Request request, final String label,
                                 final BiliClient.Callback<String> cb) {
        HTTP.newCall(request).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                postError(cb, "网络请求失败：" + safeMsg(e));
            }

            @Override
            public void onResponse(Call call, Response response) {
                try {
                    ResponseBody rb = response.body();
                    String text = rb == null ? "" : rb.string();
                    if (!response.isSuccessful()) {
                        Log.w(TAG, "tv-passport " + label + " HTTP " + response.code());
                        postError(cb, "HTTP " + response.code());
                        return;
                    }
                    if (text.isEmpty()) {
                        postError(cb, "服务器返回空响应");
                        return;
                    }
                    postSuccess(cb, text);
                } catch (IOException e) {
                    postError(cb, "响应读取失败：" + safeMsg(e));
                } catch (RuntimeException re) {
                    Log.e(TAG, "response handling crashed", re);
                    postError(cb, "响应处理异常");
                } finally {
                    response.close();
                }
            }
        });
    }

    private static void postSuccess(final BiliClient.Callback<?> cb, final Object data) {
        main().post(() -> {
            try {
                @SuppressWarnings("unchecked")
                BiliClient.Callback<Object> c = (BiliClient.Callback<Object>) cb;
                c.onSuccess(data);
            } catch (RuntimeException re) {
                Log.e(TAG, "callback crashed", re);
            }
        });
    }

    private static void postError(final BiliClient.Callback<?> cb, final String reason) {
        main().post(() -> {
            try {
                cb.onError(reason);
            } catch (RuntimeException re) {
                Log.e(TAG, "error callback crashed", re);
            }
        });
    }

    private static String safeMsg(Throwable t) {
        String m = t.getMessage();
        return m == null || m.isEmpty() ? t.getClass().getSimpleName() : m;
    }
}
