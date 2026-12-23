# TCL 电视静默部署记录（Round-030 APK，仅部署零测试）

> 用户指示：「每轮推送后给电视安装」。round-030 已推送（commit `5bde845`）。
> 本记录为 round-030 release APK 向 TCL 电视的部署尝试证据，不含任何账号凭据与无关设备标识。
> 时间：2026-12-23 08:26（Asia/Shanghai）。结论：**BLOCKED——跳板机 weather 离线，电视不可达，未安装**。

## 1. 部署对象（本地已核对）

| 项 | 值 |
|---|---|
| 设备 | TCL 电视（预期 `ro.product.model=tcl_m7642`；本轮未连上，未取到实测值） |
| 接入方式 | SSH 跳板 `weather`（100.124.117.30）→ 隧道 `127.0.0.1:15555 → 192.168.15.127:5555`；adb serial=`127.0.0.1:15555`（默认 adb server 5037，不用 5041，不 `adb kill-server`） |
| APK | `app/build/outputs/apk/release/app-release.apk`，7,874,556 B，sha256 `6640d5aa2641aceddf13c7f4352c5e6a44411836eeee241b34fcaecd82d86142`（本地实测一致，与任务给定值相同） |
| 提交 | `5bde845153b79d048cb8f3508fec69121e2039f8 test(mine/e2e): Round 12 — MinePageTest 门控补强 + step25 mine-cookie-data + round-029/030 验收`（本地 `git log -1` 实测一致） |
| 上轮预期设备 base.apk | `6e750a3a…`（round-028/029 目标）或更早；本轮未取到实况 |

## 2. 通道诊断（BLOCKED 证据链）

1. 2026-12-23 08:26 起运行 `TV_TARGET_HOST=192.168.15.127 TV_ADB_SERIAL=127.0.0.1:15555 tools/tv-e2e/tvconnect.sh`（脚本内置两轮 45s 等待 device 逻辑；`tvconnect.sh` 本身不执行设备操作、无需 tvlock 包裹，脚本注释有明示）：
   - 跳板机 `weather` ssh 不可达：`ssh: connect to host 100.124.117.30 port 22: Connection timed out`，脚本 rc=1（跳板 fail-fast，未进入隧道/等待 device 阶段）。
   - `tailscale status`：`100.124.117.30  weather-report  8v9bw7s969@  windows  active; relay "sfo"; offline, last seen 8h ago, tx 312 rx 0`。
   - 随后的本地 `adb devices` 仅列出空表（`List of devices attached` 后无设备），无 `127.0.0.1:15555` 条目；`ss -ltn 'sport = :15555'` 无监听行，无隧道建立。
   - 本地 APK 核对：`ls -l` 7,874,556 B，`sha256sum` 为 `6640d5aa2641aceddf13c7f4352c5e6a44411836eeee241b34fcaecd82d86142`，与任务给定值一致。

解读：跳板机 weather 本身离线（Windows 睡眠是常见原因），隧道未建立，电视 `192.168.15.127:5555` 无法经隧道探测。
按任务红线：**不长期重试、不尝试唤醒**（不发任何按键、不 `KEYCODE_POWER(26)`、不重启、不探测前台），未 push、未调用 TCL `PackageInstallerService`、未做安装前后任何 `dumpsys` 记录。

## 3. 未执行步骤

- 安装前状态记录（`dumpsys package com.wintersold1er.bilitv` 的 version/firstInstallTime/lastUpdateTime、设备 base.apk sha256）：未执行（设备不可达；上轮预期 `6e750a3a…` 或更早，本轮无实况）。
- `adb push` 到 `/sdcard/Download/bilitv-r030-6640d5aa.apk` 及设备端 `sha256sum` 校验：未执行。
- TCL 静默安装与轮询核验（`am startservice -a com.tcl.packageinstaller.service.renew.PackageInstallerService --es uri "file:///sdcard/Download/bilitv-r030-6640d5aa.apk" --es packagename com.wintersold1er.bilitv --es version_code 10010`，~90s 轮询 lastUpdateTime/versionCode/Name、firstInstallTime 保持）：未执行。
- 安装后拉回 base.apk sha256 与设备侧临时文件删除：未执行（无临时文件产生）。

## 4. 清理

- 本地未产生任何临时文件（未 pull/push，未写 `/tmp` 产物）。
- 设备侧未写入任何文件。
- 未做 `git commit` / `git push`（本轮证据文件仅本地落盘）。

## 5. 零 UI 测试声明

全程仅通道探测与诊断，零 UI 操作：无任何 UI 按键 / `am start` 业务界面 / screencap / uiautomator；
未发 POWER(26)，未重启、未卸载、未 `pm clear`；未使用 `adb install` / `pm install` /
`adb kill-server` / `ANDROID_ADB_SERVER_PORT=5041`；未触碰 emulator。
本轮仅运行 `tvconnect.sh`（无设备操作），未进入经 `tools/tv-e2e/tvlock.sh` 包裹的设备操作阶段。

## 6. 恢复条件

现场唤醒/开机 weather 跳板机（及电视）后，重跑
`TV_TARGET_HOST=192.168.15.127 TV_ADB_SERIAL=127.0.0.1:15555 tools/tv-e2e/tvconnect.sh`
确认 `127.0.0.1:15555 device`，再经 `tvlock.sh` 包裹执行：安装前 dumpsys + base.apk sha256 → push → sha256 校验 → TCL 静默安装 → 轮询核验 → 拉回四重校验 → 清理。
若重连后设备 base.apk 已是 `6640d5aa…` 则报告已是目标包。
