package com.wintersold1er.bilitv;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.TextView;

/**
 * G-08 退出确认弹窗（官方 APKTOOL_RENAMED_0x7f0c00b0 同构）：居中黑色圆角面板 +
 * 标题「确定退出云视听小电视?」（官方 lib_exit_app 同文）+ 「取消/确定」两枚焦点按钮
 * （官方 exit_cancel/exit_sure，170.67x48 设计 px）。
 *
 * <p>官方语义：首页按 BACK 退出应用时弹此确认；焦点默认「取消」（安全侧），
 * D-pad 左右切换，OK 触发，BACK/取消仅关闭弹窗——确认才退出。</p>
 *
 * <p>接线说明：首页 MainActivity 的 BACK 退出分支不在本批写范围（Lead 约束），
 * 本组件作为公开退出确认入口提供：{@code ExitConfirmDialog.show(activity, exitAction)}。
 * 播放页按官方 double_back_exit_play 走「首 BACK 提示、窗口内再 BACK 退出播放」
 * （见 PlayerActivity），不弹此窗。</p>
 */
public final class ExitConfirmDialog extends Dialog {

    /** 确认回调（确认后才执行退出动作）。 */
    private final Runnable onConfirm;

    public ExitConfirmDialog(Context context, Runnable onConfirm) {
        super(context);
        this.onConfirm = onConfirm;
    }

    /** 展示退出确认弹窗；onConfirm 仅在用户按「确定」后回调。 */
    public static void show(Context context, Runnable onConfirm) {
        new ExitConfirmDialog(context, onConfirm).show();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setContentView(R.layout.dialog_exit_confirm);
        // Dialog 是独立窗口、不经过 ScaledLayout：按 UiScale 同公式（min(W/1024,H/576)）
        // 对根节点做 View 变换缩放，使弹窗与画布内容同比例（pivot 中心，触摸命中跟随）。
        Window win = getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowManager.LayoutParams lp = win.getAttributes();
            // 窗口必须全屏：根节点 MatchParent + 中心 pivot 缩放才不会裁切放大后的面板
            lp.width = WindowManager.LayoutParams.MATCH_PARENT;
            lp.height = WindowManager.LayoutParams.MATCH_PARENT;
            // P3-4：显式窗口居中（与根节点 layout_gravity=center 双保险，
            // 避免个别 ROM 上浮动窗口默认 gravity 造成水平偏移）
            lp.gravity = android.view.Gravity.CENTER;
            lp.dimAmount = 0.6f;
            win.setAttributes(lp);
            win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        View root = findViewById(R.id.exit_dialog_root);
        View panel = findViewById(R.id.exit_dialog_panel);
        if (root != null && panel != null) {
            // P3-4 水平居中修复：旧实现对全屏 root 做 pivot=中心 的缩放，实测在部分
            // 1280 屏上弹窗偏右（x=503..905，中心 704≠640）。改为对面板自身缩放、
            // pivot=面板自身中心：面板由 layout_gravity=center 居中，绕自身中心缩放
            // 不移动视觉中心 → 任何窗口/画布尺寸下都严格水平居中。
            root.post(() -> {
                int w = root.getWidth();
                int h = root.getHeight();
                if (w > 0 && h > 0) {
                    float scale = Math.min(w / (float) UiScale.DESIGN_W_PX,
                            h / (float) UiScale.DESIGN_H_PX);
                    if (scale > 0) {
                        panel.setPivotX(panel.getWidth() / 2f);
                        panel.setPivotY(panel.getHeight() / 2f);
                        panel.setScaleX(scale);
                        panel.setScaleY(scale);
                    }
                }
            });
        }
        TextView cancel = findViewById(R.id.exit_cancel);
        TextView confirm = findViewById(R.id.exit_confirm);
        if (cancel != null) {
            cancel.setOnClickListener(v -> dismiss());
        }
        if (confirm != null) {
            confirm.setOnClickListener(v -> {
                dismiss();
                if (onConfirm != null) {
                    onConfirm.run();
                }
            });
        }
        // 焦点默认「取消」（安全侧）；左右 D-pad 在取消/确定间切换（焦点搜索）
        if (cancel != null) {
            cancel.requestFocus();
        } else if (confirm != null) {
            confirm.requestFocus();
        }
    }
}