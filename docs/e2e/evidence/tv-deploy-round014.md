# TCL 电视静默部署记录（Round-014 APK，仅部署零测试）

> 用户指示：「每完成一轮就推到 GitHub 一次，然后给电视安装上」。round-014 已推送（commit 647040c）。
> 本记录为 round-014 release APK 向 TCL 电视的部署尝试证据，不含任何账号凭据与无关设备标识。
> 时间：2026-12-22 23:08–23:10（Asia/Shanghai）。结论：**BLOCKED——电视不可达，未安装**。

## 1. 部署对象（本地已核对）

| 项 | 值 |
|---|---|
| 设备 | TCL 电视（预期 `ro.product.model=tcl_m7642`，`wm size` 预期 `1920x1080`；本轮未连上，未取到实测值） |
| 接入方式 | SSH 跳板 `weather`（100.124.117.30）→ 隧道 `127.0.0.1:15555 → 192.168.15.127:5555`；adb serial=`127.0.0.1:15555`（默认 adb server 5037） |
| APK | `app/build/outputs/apk/release/app-release.apk`，7,749,210 B，sha256 `2e44112d4be9012415554d749652de3fd077c3d2580d48de6bc0ce41fd816c80`（本地实测一致） |

## 2. 通道诊断（BLOCKED 证据链）

1. 初始 `adb devices` 中无 `127.0.0.1:15555` 条目；经 `tvlock.sh adb -s 127.0.0.1:15555 shell getprop ro.product.model` 探测返回 `device '127.0.0.1:15555' not found`（rc=1）。
2. 执行 `TV_TARGET_HOST=192.168.15.127 TV_ADB_SERIAL=127.0.0.1:15555 tools/tv-e2e/tvconnect.sh`：
   - 跳板机 `weather` ssh 可达（复查两次均通过）；
   - 隧道已建立，本地端口 15555 监听中（重建后 pid 3977751）；
   - `adb connect 127.0.0.1:15555` 后两次各等待 45s，serial 状态始终为 `offline`，最终诊断 rc=1。
3. 隧道重建后再次等待 10s 经 `tvlock.sh` 探测：`adb: device offline`；`adb devices` 显示 `127.0.0.1:15555  offline`。

解读：跳板与隧道正常，但电视 `192.168.15.127:5555` 无 adb 应答，电视极可能处于待机/关机/断网状态。
按任务红线：**不尝试唤醒**（不发任何按键、不 `KEYCODE_POWER(26)`、不重启、不探测前台），未 push、未调用 TCL `PackageInstallerService`、未做安装前后任何 `dumpsys` 记录。

## 3. 未执行步骤

- 安装前状态记录（`getprop` / `wm size` / `dumpsys package com.wintersold1er.bilitv` / 安装前 base.apk sha256）：未执行（设备 offline）。
- `adb push` 到 `/sdcard/Download/bilitv-r014-2e44112d.apk` 及设备端 `sha256sum` 校验：未执行。
- TCL 静默安装与轮询核验：未执行。
- 安装后拉回 base.apk 四重校验与设备侧临时文件删除：未执行（无临时文件产生）。

## 4. 清理

- 本地未产生任何临时文件（未 pull/push，未写 `/tmp` 产物）。
- 设备侧未写入任何文件。
- 未做 `git commit` / `git push`（由 Lead 另派）。

## 5. 零 UI 测试声明

全程仅通道探测与诊断，零 UI 操作：无任何 UI 按键 / `am start` 业务界面 / screencap / uiautomator；
未发 POWER(26)，未重启、未卸载、未 `pm clear`；未使用 `adb install` / `pm install` /
`adb kill-server` / `ANDROID_ADB_SERVER_PORT=5041`；未触碰 emulator-5554 / emulator-5556。
所有设备探测均经 `tools/tv-e2e/tvlock.sh` 串行包裹。

## 6. 恢复条件

现场用物理遥控器/机身按键唤醒电视后，重跑
`TV_TARGET_HOST=192.168.15.127 TV_ADB_SERIAL=127.0.0.1:15555 tools/tv-e2e/tvconnect.sh`
确认 `127.0.0.1:15555 device`，再按 round-011 成功流程执行 push → sha256 校验 → TCL 静默安装 → 轮询核验 → 拉回四重校验 → 清理。

## 7. 重试记录（2026-12-22 23:20–23:22，Asia/Shanghai）

结论：**仍 BLOCKED——电视不可达，未安装**（原 §1–§6 记录保留不变）。

1. 本地 APK 复核一致：`app/build/outputs/apk/release/app-release.apk`，7,749,210 B，sha256 `2e44112d4be9012415554d749652de3fd077c3d2580d48de6bc0ce41fd816c80`；`ANDROID_ADB_SERVER_PORT` 未设置（非 5041）。
2. 执行 `TV_TARGET_HOST=192.168.15.127 TV_ADB_SERIAL=127.0.0.1:15555 tools/tv-e2e/tvconnect.sh`：
   - 跳板机 `weather` ssh 可达（复查通过）；隧道端口 15555 监听（首轮复用 pid 3977751，45s 未恢复后强制重建为 pid 3990093）。
   - 两轮各等待 45s，`127.0.0.1:15555` 状态始终为 `offline`，脚本最终诊断 rc=1；重试后 `adb devices` 仍显示 `127.0.0.1:15555 offline`。
3. 按红线未尝试唤醒、未做任何 UI 操作：未 push、未调用 TCL `PackageInstallerService`、未执行安装前/后 `dumpsys` 或 base.apk 校验，未产生设备侧临时文件；未 `git commit` / `git push`。
