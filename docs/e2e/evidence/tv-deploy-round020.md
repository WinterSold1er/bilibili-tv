# TCL 电视静默部署记录（Round-020 APK，仅部署零测试）

> 用户指示：「每完成一轮就推到 GitHub 一次，然后给电视安装上」。round-020 已推送（commit `f795500`）。
> 本记录为 round-020 release APK 向 TCL 电视的部署尝试证据，不含任何账号凭据与无关设备标识。
> 时间：2026-12-23 03:41（Asia/Shanghai）。结论：**BLOCKED——跳板机 weather 离线，电视不可达，未安装**。

## 1. 部署对象（本地已核对）

| 项 | 值 |
|---|---|
| 设备 | TCL 电视（预期 `ro.product.model=tcl_m7642`；本轮未连上，未取到实测值） |
| 接入方式 | SSH 跳板 `weather`（100.124.117.30）→ 隧道 `127.0.0.1:15555 → 192.168.15.127:5555`；adb serial=`127.0.0.1:15555`（默认 adb server 5037，`ANDROID_ADB_SERVER_PORT` 未设置） |
| APK | `app/build/outputs/apk/release/app-release.apk`，7,847,065 B，sha256 `1e526fc70ea0a39ca1c78ab2a58a6b5fee48b6f675384da713306e4772f01e33`（本地实测一致，与任务给定值相同） |
| 提交 | `f79550091b89c0ba814506385dbb788095ffc9b5 feat(mine): SettingActivity（code0/13）——左栏播放设置/隐私设置/高级设置/分区管理；播放设置(在线人数等)；隐私服务端列表/立即提交 {"settings":[...radio_selected...]}/重试/缓存；高级个性化推荐开关+关闭确认+global_config 描述；分区管理复用 RegionManageActivity；bundle_position 解析与集成`（本地 `git log -1` 实测一致） |
| 上轮预期设备 base.apk | `c837af07…`（round-019 目标包；本轮未取到实况） |

## 2. 通道诊断（BLOCKED 证据链）

1. 第 1 轮（03:41:01）`TV_TARGET_HOST=192.168.15.127 TV_ADB_SERIAL=127.0.0.1:15555 tools/tv-e2e/tvconnect.sh`：
   - 跳板机 `weather` ssh 不可达：`ssh: connect to host 100.124.117.30 port 22: Connection timed out`，脚本 rc=1（03:41:09 结束，跳板 fail-fast，未进入隧道/等待 device 阶段）。
   - `tailscale status`：`100.124.117.30  weather-report  windows  active; relay "sfo"; offline, last seen 4h ago, tx 312 rx 0`。
2. 快复查（03:41:13–03:41:21，单次 `ssh -o BatchMode=yes -o ConnectTimeout=8 weather true` + `tailscale status` + `adb devices`）：
   - 结果相同：`ssh: connect to host 100.124.117.30 port 22: Connection timed out`，rc=255。
   - `tailscale status` 仍为 `offline, last seen 4h ago, tx 624 rx 0`；`adb devices` 无 `127.0.0.1:15555` 条目（仅有无关的 `100.124.191.2:*` offline 条目，未触碰）。

解读：跳板机 weather 本身离线（Windows 睡眠是常见原因），隧道未建立，电视 `192.168.15.127:5555` 无法经隧道探测。
按任务红线：**不长期重试、不尝试唤醒**（不发任何按键、不 `KEYCODE_POWER(26)`、不重启、不探测前台），未 push、未调用 TCL `PackageInstallerService`、未做安装前后任何 `dumpsys` 记录；快复查一次即止。

## 3. 未执行步骤

- 安装前状态记录（`dumpsys package com.wintersold1er.bilitv` 的 version/firstInstallTime/lastUpdateTime、设备 base.apk sha256）：未执行（设备不可达；上轮预期 `c837af07…`，本轮无实况）。
- `adb push` 到 `/sdcard/Download/bilitv-r020-1e526fc7.apk` 及设备端 `sha256sum` 校验：未执行。
- TCL 静默安装与轮询核验（`am startservice -a com.tcl.packageinstaller.service.renew.PackageInstallerService --es uri "file:///sdcard/Download/bilitv-r020-1e526fc7.apk" --es packagename com.wintersold1er.bilitv --es version_code 10010`，~90s 轮询 lastUpdateTime/versionCode/Name、firstInstallTime 保持）：未执行。
- 安装后拉回 base.apk sha256 与设备侧临时文件删除：未执行（无临时文件产生）。

## 4. 清理

- 本地未产生任何临时文件（未 pull/push，未写 `/tmp` 产物）。
- 设备侧未写入任何文件。
- 未做 `git commit` / `git push`（本轮证据文件仅本地落盘，由 Lead 另派）。

## 5. 零 UI 测试声明

全程仅通道探测与诊断，零 UI 操作：无任何 UI 按键 / `am start` 业务界面 / screencap / uiautomator；
未发 POWER(26)，未重启、未卸载、未 `pm clear`；未使用 `adb install` / `pm install` /
`adb kill-server` / `ANDROID_ADB_SERVER_PORT=5041`；未触碰 emulator。
所有设备操作均经 `tools/tv-e2e/tvlock.sh` 串行包裹（本轮未及设备操作阶段，`tvconnect.sh` 按脚本说明本身不需 tvlock 包裹）。

## 6. 恢复条件

现场唤醒/开机 weather 跳板机（及电视）后，重跑
`TV_TARGET_HOST=192.168.15.127 TV_ADB_SERIAL=127.0.0.1:15555 tools/tv-e2e/tvconnect.sh`
确认 `127.0.0.1:15555 device`，再按已验证流程执行：安装前 dumpsys + base.apk sha256 → push → sha256 校验 → TCL 静默安装 → 轮询核验 → 拉回四重校验 → 清理。
上轮（round-019）设备 base.apk 预期为 `c837af07…`；若重连后已是 `1e526fc7…` 则报告已是目标包。
