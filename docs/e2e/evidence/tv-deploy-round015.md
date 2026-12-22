# TCL 电视静默部署记录（Round-015 APK，仅部署零测试）

> 用户指示：「每完成一轮就推到 GitHub 一次，然后给电视安装上」。round-015 已推送（commit a8b5fb7）。
> 本记录为 round-015 release APK 向 TCL 电视的部署尝试证据，不含任何账号凭据与无关设备标识。
> 时间：2026-12-23 00:33–00:34（Asia/Shanghai）。结论：**BLOCKED——跳板机 weather 离线，电视不可达，未安装**。

## 1. 部署对象（本地已核对）

| 项 | 值 |
|---|---|
| 设备 | TCL 电视（预期 `ro.product.model=tcl_m7642`；本轮未连上，未取到实测值） |
| 接入方式 | SSH 跳板 `weather`（100.124.117.30）→ 隧道 `127.0.0.1:15555 → 192.168.15.127:5555`；adb serial=`127.0.0.1:15555`（默认 adb server 5037） |
| APK | `app/build/outputs/apk/release/app-release.apk`，7,785,557 B，sha256 `dde75393cf0280d7ac2c13ccb316edcc7b69ffc0e616780a78e3d16775a93168`（本地实测一致） |

## 2. 通道诊断（BLOCKED 证据链，两轮）

1. 第 1 轮（00:33:53）`TV_TARGET_HOST=192.168.15.127 TV_ADB_SERIAL=127.0.0.1:15555 tools/tv-e2e/tvconnect.sh`：
   - 跳板机 `weather` ssh 不可达：`ssh: connect to host 100.124.117.30 port 22: Connection timed out`，脚本 rc=1。
   - `tailscale status`：`100.124.117.30  weather-report  windows  active; relay "sfo"; offline, last seen 1h ago, tx 312 rx 0`。
   - `adb devices -l`：无 `127.0.0.1:15555` 条目（仅有无关 offline 条目）。
2. 第 2 轮（00:34:04）`TV_TARGET_HOST=192.168.15.127 TV_ADB_SERIAL=127.0.0.1:15555 tools/tv-e2e/tvconnect.sh --rebuild-tunnel`：
   - 结果相同：ssh 连接超时，脚本 rc=1；`tailscale status` 仍为 `offline, last seen 1h ago`；`adb devices -l` 仍无 `127.0.0.1:15555` 条目。

解读：跳板机 weather 本身离线（Windows 睡眠是常见原因），隧道未建立，电视 `192.168.15.127:5555` 无法经隧道探测。
按任务红线：**不尝试唤醒**（不发任何按键、不 `KEYCODE_POWER(26)`、不重启、不探测前台），未 push、未调用 TCL `PackageInstallerService`、未做安装前后任何 `dumpsys` 记录；未长期重试（两轮即止）。

## 3. 未执行步骤

- 安装前状态记录（`dumpsys package com.wintersold1er.bilitv` 的 version/firstInstallTime/lastUpdateTime、设备 base.apk sha256）：未执行（设备不可达）。
- `adb push` 到 `/sdcard/Download/bilitv-r015-dde75393.apk` 及设备端 `sha256sum` 校验：未执行。
- TCL 静默安装与轮询核验（`am startservice -a com.tcl.packageinstaller.service.renew.PackageInstallerService --es uri "file:///sdcard/Download/bilitv-r015-dde75393.apk" --es packagename com.wintersold1er.bilitv --es version_code 10010`）：未执行。
- 安装后拉回 base.apk sha256 与设备侧临时文件删除：未执行（无临时文件产生）。

## 4. 清理

- 本地未产生任何临时文件（未 pull/push，未写 `/tmp` 产物）。
- 设备侧未写入任何文件。
- 未做 `git commit` / `git push`（本轮证据文件仅本地落盘，由 Lead 另派）。

## 5. 零 UI 测试声明

全程仅通道探测与诊断，零 UI 操作：无任何 UI 按键 / `am start` 业务界面 / screencap / uiautomator；
未发 POWER(26)，未重启、未卸载、未 `pm clear`；未使用 `adb install` / `pm install` /
`adb kill-server` / `ANDROID_ADB_SERVER_PORT=5041`；未触碰 emulator。
所有设备操作均经 `tools/tv-e2e/tvlock.sh` 串行包裹（本轮未及设备操作阶段）。

## 6. 恢复条件

现场唤醒/开机 weather 跳板机（及电视）后，重跑
`TV_TARGET_HOST=192.168.15.127 TV_ADB_SERIAL=127.0.0.1:15555 tools/tv-e2e/tvconnect.sh`
确认 `127.0.0.1:15555 device`，再按 round-011 成功流程执行：安装前 dumpsys + base.apk sha256 → push → sha256 校验 → TCL 静默安装 → 轮询核验 → 拉回四重校验 → 清理。
上轮（round-014）设备 base.apk 预期为 `2e44112d`；若重连后已是 `dde75393…` 则报告已是目标包。
