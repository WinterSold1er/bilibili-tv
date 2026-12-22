# UI 轻量冒烟 — HelpFeedback 分类选中视觉（round-027，E2E 后）

> 目的：确认 worker-ui-polish 的 `bg_feedback_category` 选中/焦点 selector 在真机模拟器上
> 有可见的粉色选中背景；dump 只判宽度/selected 态，**视觉以截图目视判定**。
> 全部 adb 调用带 `ANDROID_ADB_SERVER_PORT=5041`；未卸载/未清数据/未发 KEYCODE_POWER。

## 流程与结果

1. 直启 `com.wintersold1er.bilitv/.HelpFeedbackActivity` → 前台到达 HelpFeedbackActivity。
2. 点「快捷反馈」Tab（bounds `[100,144][245,184]`，中心 172,164）→ type1 面板。
3. dump（`/tmp/round027-precheck/smoke-sw-type1.xml`）：**6 分类全在场且宽 > 0**，初始选中「播放卡顿」：

   | 分类 | bounds | 宽 | 初始 selected |
   |---|---|---|---|
   | 播放卡顿 | `[100,311][478,385]` | 378 | true |
   | 音画不同步 | `[500,311][879,385]` | 379 | false |
   | 黑屏 花屏 | `[901,311][1280,385]` | 379 | false |
   | 频繁加载失败 | `[100,408][478,481]` | 378 | false |
   | 闪退、设备响应慢 | `[500,408][879,481]` | 379 | false |
   | 无法播放 | `[901,408][1280,481]` | 379 | false |

4. 点另一分类「音画不同步」（中心 689,348）→ dump（`smoke-sw-after.xml`）：
   「音画不同步」`selected=true`、「播放卡顿」`selected=false`，其余不变；
   前台仍 HelpFeedbackActivity，**无崩溃**。doc 文案随切换变化
   （切换后为音画不同步引导文案，与 E2E step24 `helpfeedback_type1_switch` 口径一致）。
5. 截图 `evidence/smoke-sw-type1-before-switch.png`（95,261 B）与
   `evidence/smoke-sw-type1-after-switch.png`（97,084 B，sha256 `099b7a92…`）不同；
   **目视检查后截图**：「音画不同步」呈粉色填充圆角背景、白字，其余分类无填充 ——
   选中视觉确认（dump 不可判，已由截图判定）。
6. BACK → 前台回 `MainActivity`（无崩溃）。

## 说明

- 首次冒烟脚本曾误点面板标题「快捷反馈」而非分类（截图未变），已用已知分类标签精确复验，
  上述切换结论以第二次脚本（`smoke_switch.py`，原始日志 `evidence/ui-polish-smoke-switch.md`）为准；
  首次脚本的 dump 亦确认 6 分类非零宽。
- 截图：`smoke-02-type1.png`（首次脚本）、`smoke-sw-type1-before-switch.png`、
  `smoke-sw-type1-after-switch.png`（切换前后）。
