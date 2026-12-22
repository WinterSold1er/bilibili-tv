package com.wintersold1er.bilitv;

import android.content.Context;
import android.os.AsyncTask;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/**
 * 升级包下载（官方 util/d AsyncTask 复刻子集）：GET {@code info.url}，
 * connect/read 超时 10s，保存到
 * {@code getExternalFilesDir("update")/bilibili_<build>.apk}
 * （fallback cacheDir），下载前删已有文件；完成后
 * {@code size==info.size && MD5==info.hash} 校验，失败删文件。
 * 品牌旁路（kukai/konka/TCL）、patch 增量下载延后（见 UpgradeLogic）。
 */
public class UpgradeDownloadTask extends AsyncTask<Void, Integer, UpgradeDownloadTask.Result> {

    public interface Listener {
        void onProgress(int percent);

        void onSuccess(File file);

        void onError(String message);

        /** 任务被取消（onCancelled）：恢复 action / progress / downloading UI。 */
        void onCancelled();
    }

    private static final String TAG = "UpgradeDownloadTask";

    /** 下载结果：成功带文件；失败带官方文案（md5 / 下载 / 通用错误）。 */
    public static final class Result {
        public final File file;
        public final String error;

        private Result(File file, String error) {
            this.file = file;
            this.error = error;
        }

        static Result ok(File file) {
            return new Result(file, null);
        }

        static Result fail(String error) {
            return new Result(null, error);
        }

        public boolean isSuccess() {
            return file != null;
        }
    }

    private final Context appContext;
    private final Models.BiliUpgradeInfoV2 info;
    private final Listener listener;

    public UpgradeDownloadTask(Context context, Models.BiliUpgradeInfoV2 info, Listener listener) {
        this.appContext = context == null ? null : context.getApplicationContext();
        this.info = info;
        this.listener = listener;
    }

    /** 目标文件路径（与下载保存路径同一口径，供已下载校验 / cancel 删除）。 */
    public static File resolveDownloadFile(Context context, Models.BiliUpgradeInfoV2 info) {
        File dir = null;
        if (context != null) {
            dir = context.getExternalFilesDir("update");
            if (dir == null && context.getCacheDir() != null) {
                // cache 兜底收窄到 cacheDir/update（与 file_paths.xml cache-path
                // path="update/" 对齐，不再暴露整个 cacheDir 根）。
                dir = new File(context.getCacheDir(), "update");
            }
        }
        if (dir == null) {
            return null;
        }
        return new File(dir, UpgradeLogic.downloadFileName(info));
    }

    /** 文件 MD5（小写 hex）；IO 失败返回 null。 */
    public static String computeMd5(File file) {
        if (file == null || !file.isFile()) {
            return null;
        }
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            InputStream in = new java.io.FileInputStream(file);
            try {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    md.update(buf, 0, n);
                }
            } finally {
                in.close();
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) {
                sb.append(String.format(java.util.Locale.US, "%02x", b & 0xFF));
            }
            return sb.toString();
        } catch (Exception e) {
            // fail-closed：MD5 不可得 → 上层 isDownloadValid 判非法；记录原因。
            Log.w(TAG, "computeMd5 failed for " + file.getPath() + ": " + e);
            return null;
        }
    }

    /** 从 appContext 取 strings 资源（无 context 时回落 UpgradeLogic 字面量）。 */
    private String msg(int resId, String fallback) {
        return appContext == null ? fallback : appContext.getString(resId);
    }

    /** 已下载文件是否合法：存在 + size + MD5 校验（走 UpgradeLogic）。 */
    public static boolean isFileValid(File file, Models.BiliUpgradeInfoV2 info) {
        return file != null && file.isFile()
                && UpgradeLogic.isDownloadValid(file.length(), computeMd5(file), info);
    }

    @Override
    protected Result doInBackground(Void... params) {
        if (info == null || appContext == null || !UpgradeLogic.isUpgradeUrl(info.url)) {
            Log.w(TAG, "download rejected: info=" + (info == null ? "null" : info.url)
                    + " context=" + (appContext == null ? "null" : "ok"));
            return Result.fail(msg(R.string.upgrade_error, UpgradeLogic.TOAST_ERROR));
        }
        File target = resolveDownloadFile(appContext, info);
        if (target == null) {
            Log.w(TAG, "download rejected: no target path for url=" + info.url);
            return Result.fail(msg(R.string.upgrade_error, UpgradeLogic.TOAST_ERROR));
        }
        HttpURLConnection conn = null;
        try {
            if (target.getParentFile() != null) {
                target.getParentFile().mkdirs();
            }
            if (target.exists()) {
                target.delete(); // 官方下载前删已有文件
            }
            conn = (HttpURLConnection) new URL(info.url).openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestMethod("GET");
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                Log.w(TAG, "download http " + conn.getResponseCode() + " for url=" + info.url);
                return Result.fail(msg(R.string.upgrade_download_failed,
                        UpgradeLogic.TOAST_DOWNLOAD_FAILED));
            }
            // 官方 util/d:954-963：仅 package-archive / octet-stream，读流前拦截；
            // MD5 校验仍保留为兜底。
            if (!UpgradeLogic.isAllowedContentType(conn.getContentType())) {
                Log.w(TAG, "download content-type error: " + conn.getContentType()
                        + " for url=" + info.url);
                if (target.exists()) {
                    target.delete();
                }
                return Result.fail(msg(R.string.upgrade_content_type_error,
                        UpgradeLogic.TOAST_CONTENT_TYPE_ERROR));
            }
            long total = info.size > 0 ? info.size : conn.getContentLengthLong();
            InputStream in = conn.getInputStream();
            FileOutputStream out = new FileOutputStream(target);
            try {
                byte[] buf = new byte[8192];
                long done = 0;
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (isCancelled()) {
                        // cancel(true) 不会中断阻塞读；读到下一块后检查并退出，
                        // onCancelled 负责恢复 UI（finally 关闭流、catch 删残档）。
                        Log.i(TAG, "download cancelled mid-read for url=" + info.url);
                        throw new IOException("cancelled");
                    }
                    out.write(buf, 0, n);
                    done += n;
                    if (total > 0) {
                        publishProgress((int) Math.min(100, done * 100 / total));
                    }
                }
            } finally {
                try { in.close(); } catch (IOException ignored) { }
                try { out.close(); } catch (IOException ignored) { }
            }
            if (isFileValid(target, info)) {
                return Result.ok(target);
            }
            long actualSize = target.length();
            target.delete();
            // 大小不符 → 下载失败；大小符而 MD5 不符 → md5 校验失败。
            return Result.fail(actualSize != info.size
                    ? msg(R.string.upgrade_download_failed, UpgradeLogic.TOAST_DOWNLOAD_FAILED)
                    : msg(R.string.upgrade_md5_failed, UpgradeLogic.TOAST_MD5_FAILED));
        } catch (Exception e) {
            if (target.exists()) {
                target.delete();
            }
            if (isCancelled()) {
                Log.i(TAG, "download cancelled for url=" + info.url + ": " + e);
                return Result.fail(msg(R.string.upgrade_error, UpgradeLogic.TOAST_ERROR));
            }
            Log.e(TAG, "download failed for url=" + info.url, e);
            return Result.fail(msg(R.string.upgrade_error, UpgradeLogic.TOAST_ERROR));
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    @Override
    protected void onProgressUpdate(Integer... values) {
        if (listener != null && values != null && values.length > 0) {
            listener.onProgress(values[0]);
        }
    }

    @Override
    protected void onPostExecute(Result result) {
        if (listener == null) {
            return;
        }
        if (result != null && result.isSuccess()) {
            listener.onSuccess(result.file);
        } else {
            listener.onError(result == null
                    ? msg(R.string.upgrade_error, UpgradeLogic.TOAST_ERROR) : result.error);
        }
    }

    @Override
    protected void onCancelled() {
        // 取消时 onPostExecute 不调用：通知 Activity 恢复 action 等 UI。
        if (listener != null) {
            listener.onCancelled();
        }
    }
}
