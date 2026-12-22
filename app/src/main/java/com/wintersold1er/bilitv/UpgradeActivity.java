package com.wintersold1er.bilitv;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.AsyncTask;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.text.TextUtils;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

/**
 * 版本升级弹窗（官方 UpgradeActivity / activity_upgrade_dialog 0x7f0c0062，
 * ids dialog/title/message/progress/downloading/action/ensure/cancel）。
 *
 * <p>入口：MineActivity code 1 检查通过 → {@link #open} 带 {@code upgrade_info}
 * （Serializable，不复刻官方 null-key Parcelable 怪癖）。无 info → finish。
 * {@code isForce==1 || isUpgrade==0} 隐藏 cancel；{@code isUpgrade==0} 时
 * ensure 文案「知道啦～」并 finish；{@code isUpgrade==1}：已下载且校验通过
 * → 直接安装；否则下载（{@link UpgradeDownloadTask}）后 FileProvider 安装，
 * SDK≥26 且无未知来源权限 → 先弹系统设置（requestCode 0x2766），返回后重试。
 * BACK：is_force==1 且未开始下载 → finish（回 Mine）。</p>
 *
 * <p>延后（注释登记，不做）：品牌旁路 kukai/konka/TCL 市场跳转、自动检查
 * a.d、patch 增量、is_upgrade==2 特殊语义、is_push/policy 分支。</p>
 *
 * <p><b>有意简化（reviewer-49 缺陷 6，选 (b)）</b>：本弹窗对
 * {@code isUpgrade==1} 与 {@code !=1} 均在弹窗内下载（ensure 触发），
 * 与官方 {@code a$d} 不同——官方 isUpgrade==1 不弹窗、后台下载后直接
 * 安装。登记原因见 {@link UpgradeLogic} 类注释：MineActivity 无后台下载
 * 任务托管层。文案取 {@code strings_upgrade.xml} 资源，不用硬编码。</p>
 */
public class UpgradeActivity extends ScaledActivityBase {

    private static final String TAG = "UpgradeActivity";
    /** Intent extra：升级信息（Serializable）。 */
    public static final String EXTRA_UPGRADE_INFO = "upgrade_info";
    /** 未知来源权限设置 requestCode（官方 0x2766）。 */
    private static final int REQUEST_INSTALL_PERMISSION = 0x2766;

    private Models.BiliUpgradeInfoV2 info;
    private ProgressBar progress;
    private TextView downloading;
    private View action;
    private TextView ensure;
    private TextView cancel;
    private UpgradeDownloadTask downloadTask;
    private java.io.File downloadedFile;
    private boolean downloadStarted;
    private boolean pendingInstallAfterPermission;

    public static void open(Context context, Models.BiliUpgradeInfoV2 info) {
        if (context == null || info == null) {
            return;
        }
        Intent intent = new Intent(context, UpgradeActivity.class);
        intent.putExtra(EXTRA_UPGRADE_INFO, info);
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Object extra = getIntent() == null ? null
                : getIntent().getSerializableExtra(EXTRA_UPGRADE_INFO);
        if (!(extra instanceof Models.BiliUpgradeInfoV2)) {
            finish();
            return;
        }
        info = (Models.BiliUpgradeInfoV2) extra;
        setContentViewScaled(R.layout.activity_upgrade_dialog);

        TextView title = findViewById(R.id.title);
        TextView message = findViewById(R.id.message);
        progress = findViewById(R.id.progress);
        downloading = findViewById(R.id.downloading);
        action = findViewById(R.id.action);
        ensure = findViewById(R.id.ensure);
        cancel = findViewById(R.id.cancel);

        if (title != null) {
            title.setText(!TextUtils.isEmpty(info.title) ? info.title
                    : getString(R.string.upgrade_title));
        }
        if (message != null) {
            message.setText(!TextUtils.isEmpty(info.desc) ? info.desc
                    : (!TextUtils.isEmpty(info.info) ? info.info : ""));
        }
        if (cancel != null) {
            cancel.setVisibility(UpgradeLogic.isCancelHidden(info) ? View.GONE : View.VISIBLE);
        }
        if (ensure != null) {
            // isUpgrade==0 →「知道啦～」与 UpgradeLogic.ensureLabel 同语义，取资源。
            ensure.setText(info.isUpgrade == 0
                    ? R.string.upgrade_cancel : R.string.upgrade_ensure);
            ensure.setOnClickListener(v -> onEnsure());
        }
        if (cancel != null) {
            cancel.setOnClickListener(v -> {
                java.io.File f = UpgradeDownloadTask.resolveDownloadFile(this, info);
                if (f != null && f.exists()) {
                    f.delete(); // 官方 cancel 删除已下载文件
                }
                finish();
            });
        }
        if (ensure != null && ensure.requestFocus()) {
            // 初始焦点落 ensure（DPAD 首操作即可确认/下载）
        }
    }

    private void onEnsure() {
        if (info == null) {
            finish();
            return;
        }
        if (info.isUpgrade == 0) {
            finish();
            return;
        }
        java.io.File existing = UpgradeDownloadTask.resolveDownloadFile(this, info);
        if (UpgradeDownloadTask.isFileValid(existing, info)) {
            installApk(existing);
            return;
        }
        startDownload();
    }

    private void startDownload() {
        if (info == null) {
            finish();
            return;
        }
        // PENDING 也拦截：仅拦 RUNNING 时 PENDING 任务未入线程池仍可双开。
        if (downloadTask != null && (downloadTask.getStatus() == AsyncTask.Status.PENDING
                || downloadTask.getStatus() == AsyncTask.Status.RUNNING)) {
            return;
        }
        if (!UpgradeLogic.isUpgradeUrl(info.url)) {
            Log.w(TAG, "download rejected: bad upgrade url=" + info.url);
            Toast.makeText(this, R.string.upgrade_error, Toast.LENGTH_SHORT).show();
            return;
        }
        downloadStarted = true;
        if (action != null) {
            action.setVisibility(View.GONE);
        }
        if (progress != null) {
            progress.setVisibility(View.VISIBLE);
            progress.setProgress(0);
        }
        if (downloading != null) {
            downloading.setVisibility(View.VISIBLE);
        }
        Toast.makeText(this, R.string.upgrade_prepare_download, Toast.LENGTH_SHORT).show();
        downloadTask = new UpgradeDownloadTask(this, info, new UpgradeDownloadTask.Listener() {
            @Override
            public void onProgress(int percent) {
                if (progress != null) {
                    progress.setProgress(percent);
                }
            }

            @Override
            public void onSuccess(java.io.File file) {
                downloadedFile = file;
                installApk(file);
            }

            @Override
            public void onError(String message) {
                Log.w(TAG, "download failed: " + message);
                restoreActionUi();
                Toast.makeText(UpgradeActivity.this, message, Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onCancelled() {
                Log.i(TAG, "download cancelled, restoring action UI");
                restoreActionUi();
            }
        });
        downloadTask.execute();
    }

    /** 下载失败/取消后恢复：隐藏进度与 downloading、显示 action 以便重试。 */
    private void restoreActionUi() {
        if (progress != null) {
            progress.setVisibility(View.GONE);
        }
        if (downloading != null) {
            downloading.setVisibility(View.GONE);
        }
        if (action != null) {
            action.setVisibility(View.VISIBLE);
        }
    }

    private void installApk(java.io.File file) {
        if (file == null || !file.exists()) {
            Toast.makeText(this, R.string.upgrade_download_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        downloadedFile = file;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !getPackageManager().canRequestPackageInstalls()) {
            pendingInstallAfterPermission = true;
            try {
                Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName()));
                startActivityForResult(intent, REQUEST_INSTALL_PERMISSION);
            } catch (Exception e) {
                Log.e(TAG, "failed to open unknown-sources settings for " + file, e);
                pendingInstallAfterPermission = false;
                Toast.makeText(this, R.string.upgrade_error, Toast.LENGTH_SHORT).show();
            }
            return;
        }
        doInstall(file);
    }

    private void doInstall(java.io.File file) {
        // 官方 g0:1003-1035 捕获 Exception：getUriForFile 非法路径
        // IllegalArgumentException、startActivity ActivityNotFound /
        // SecurityException 不得崩溃，记录 + fail-closed 通用文案，保留文件重试。
        try {
            Uri uri = FileProvider.getUriForFile(this,
                    getPackageName() + ".fileprovider", file);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            Log.e(TAG, "install failed for " + file, e);
            Toast.makeText(this, R.string.upgrade_error, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_INSTALL_PERMISSION && pendingInstallAfterPermission) {
            pendingInstallAfterPermission = false;
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O
                    || getPackageManager().canRequestPackageInstalls()) {
                if (downloadedFile != null && downloadedFile.exists()) {
                    doInstall(downloadedFile);
                }
            } else {
                // 拒绝/未授予：不静默清零——保留已下载文件，恢复 action 并提示重试。
                Log.w(TAG, "install permission denied after settings, file retained: "
                        + downloadedFile);
                restoreActionUi();
                Toast.makeText(this, R.string.upgrade_install_permission_denied,
                        Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    public void onBackPressed() {
        // is_force==1 且未开始下载：直接 finish 回 Mine（官方回 Main 同义回栈）。
        if (info != null && info.isForce == 1 && !downloadStarted) {
            finish();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (downloadTask != null && (downloadTask.getStatus() == AsyncTask.Status.PENDING
                || downloadTask.getStatus() == AsyncTask.Status.RUNNING)) {
            downloadTask.cancel(true);
        }
        super.onDestroy();
    }
}
