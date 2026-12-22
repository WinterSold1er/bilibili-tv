package com.wintersold1er.bilitv;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.Nullable;

/**
 * 网络诊断页（个人中心 code 5 {@code net_diagnosis}，官方
 * {@code NetDiagnosisActivity} 布局 {@code activity_net_diagnosis} 的独立重建；
 * 集成接线 / Manifest 由后续集成成员做，本类未挂入口）。
 *
 * <p>启动后在后台线程跑 {@link NetDiagnosisLogic}（网关 ping → Internet →
 * 服务器 ping，首段失败短路），回调经主线程 Handler 逐段刷新
 * {@code diagnosis_tv}/{@code diagnosis_route}/{@code diagnosis_net}/
 * {@code diagnosis_server} 的 DETECTING → SUCCESS/ERROR 状态，终局把
 * {@code check_result} 换成对应文案。{@link #onDestroy()} 后回调一律丢弃，
 * 不再触碰视图。仅本地网络，权限 INTERNET / ACCESS_NETWORK_STATE 应用已有。</p>
 */
public class NetDiagnosisActivity extends ScaledActivityBase {

    /** 主线程回调：单实例复用，销毁时统一清回调。 */
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    /** 销毁后禁止回 UI（volatile：后台诊断线程与主线程共享）。 */
    private volatile boolean destroyed;
    /** 后台诊断线程：销毁时中断，逻辑层睡眠 / 进程等待响应中断。 */
    private volatile Thread diagnosisThread;

    // 段状态文案视图，索引与 NetDiagnosisLogic.Segment.ordinal() 一致
    private TextView[] statusViews;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentViewScaled(R.layout.page_net_diagnosis);

        statusViews = new TextView[]{
                findViewById(R.id.diagnosis_tv_status),
                findViewById(R.id.diagnosis_route_status),
                findViewById(R.id.diagnosis_net_status),
                findViewById(R.id.diagnosis_server_status)
        };
        TextView result = findViewById(R.id.check_result);
        if (result != null) {
            result.setText(R.string.diagnosis_checking);
        }

        startDiagnosis();
    }

    private void startDiagnosis() {
        // 服务器域名与官方 hf3.l0() 同口径：release → api.snm0516.aisee.tv，
        // debug → api.bilibili.com。
        String serverHost = BuildConfig.DEBUG ? "api.bilibili.com" : "api.snm0516.aisee.tv";
        NetDiagnosisLogic logic = new NetDiagnosisLogic(
                new NetDiagnosisLogic.ProcessPingRunner(),
                new NetDiagnosisLogic.ProcessGatewayRunner(),
                new ConnectivityNetworkChecker(getApplicationContext()),
                serverHost,
                NetDiagnosisLogic.INTERNET_DELAY_MS,
                new NetDiagnosisLogic.Listener() {
                    @Override
                    public void onSegmentUpdated(final NetDiagnosisLogic.Segment segment,
                                                 final NetDiagnosisLogic.SegmentStatus status) {
                        postToMain(() -> updateSegment(segment, status));
                    }

                    @Override
                    public void onFinished(final NetDiagnosisLogic.DiagnosisResult diagnosisResult) {
                        postToMain(() -> showResult(diagnosisResult));
                    }
                });
        Thread worker = new Thread(logic::run, "net-diagnosis");
        worker.setDaemon(true);
        diagnosisThread = worker;
        worker.start();
    }

    private void postToMain(Runnable action) {
        if (!destroyed) {
            mainHandler.post(action);
        }
    }

    private void updateSegment(NetDiagnosisLogic.Segment segment,
                               NetDiagnosisLogic.SegmentStatus status) {
        if (destroyed || statusViews == null) {
            return;
        }
        TextView view = statusViews[segment.ordinal()];
        if (view == null) {
            return;
        }
        switch (status) {
            case DETECTING:
                view.setText(R.string.diagnosis_status_detecting);
                break;
            case SUCCESS:
                view.setText(R.string.diagnosis_status_ok);
                break;
            case ERROR:
                view.setText(R.string.diagnosis_status_error);
                break;
            case PENDING:
            default:
                view.setText(R.string.diagnosis_status_pending);
                break;
        }
    }

    private void showResult(NetDiagnosisLogic.DiagnosisResult diagnosisResult) {
        if (destroyed) {
            return;
        }
        TextView result = findViewById(R.id.check_result);
        if (result == null) {
            return;
        }
        switch (diagnosisResult.result()) {
            case ALL_OK:
                result.setText(R.string.diagnosis_eve_ok);
                break;
            case ROUTE_UNREACHABLE:
                result.setText(R.string.diagnosis_route_unreachable);
                break;
            case NET_UNREACHABLE:
                result.setText(R.string.diagnosis_net_unreachable);
                break;
            case SERVER_UNREACHABLE:
                result.setText(R.string.diagnosis_server_unreachable);
                break;
            case CHECKING:
            default:
                result.setText(R.string.diagnosis_checking);
                break;
        }
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        if (diagnosisThread != null) {
            diagnosisThread.interrupt();
        }
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    /**
     * {@code ConnectivityManager.getAllNetworks()} 任一网络 CONNECTED（对齐官方 hf3.f0()）。
     * 官方 f0() 的 {@code SDK_INT < 21} 分支用 {@code getNetworkInfo(1)}（WIFI）；
     * 本应用 minSdk 21，该分支不可达，已删除死代码。
     */
    static final class ConnectivityNetworkChecker implements NetDiagnosisLogic.NetworkChecker {
        private final Context context;

        ConnectivityNetworkChecker(Context context) {
            this.context = context.getApplicationContext();
        }

        @Override
        public boolean hasConnectedNetwork() {
            try {
                ConnectivityManager manager = (ConnectivityManager)
                        context.getSystemService(Context.CONNECTIVITY_SERVICE);
                if (manager == null) {
                    return false;
                }
                Network[] networks = manager.getAllNetworks();
                if (networks != null) {
                    for (Network network : networks) {
                        NetworkInfo info = manager.getNetworkInfo(network);
                        if (info != null && info.getState() == NetworkInfo.State.CONNECTED) {
                            return true;
                        }
                    }
                }
                return false;
            } catch (RuntimeException e) {
                // 权限 / 系统服务异常：逻辑层按未联网收敛，不崩。
                return false;
            }
        }
    }

    // ---------------------------------------------------------------- 沉浸式

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            // 同 AboutActivity 口径：隐藏系统栏（IMMERSIVE_STICKY）。
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }
}
