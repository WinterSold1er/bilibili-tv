# 电视连通性探测 — 2026-12-24

- 探测人/成员：worker-tv-check（task-3）
- 探测时间：2026-12-24 09:51:58 +0800 CST（第二轮复核时 `date` 输出；两轮在同一分钟级窗口内连续执行）
- 目标：TCL 电视，`TV_TARGET_HOST=192.168.15.127`，`TV_ADB_SERIAL=127.0.0.1:15555`（经 weather 跳板机 SSH 隧道）
- 红线执行：零 UI 操作——未发任何按键、未 `am start`、未 `screencap`、未 `uiautomator dump`、未 POWER/重启/卸载/`pm clear`；未触碰 emulator（5041）；未泄露凭据。通道未建立，未进入任何设备只读操作（`dumpsys`/`sha256sum` 均未执行，无需 `tvlock.sh` 包裹）。

## 用户指示收尾（后续指示，覆盖下文恢复条件）

用户新指示：现在电视用不了，全部在虚拟机（`emulator-5556`）复现。立即停止一切 TV 通道操作（不再运行 `tvconnect`、不再等待 `device`、不做任何电视只读操作）。

**最终结论：BLOCKED（用户指示：电视不可用，改在虚拟机复现）**

本节为最终收尾结论。下方两轮探测记录保留为历史实测证据；收到用户指示后未再做任何 TV 连接尝试。后续工作改在 `emulator-5556` 复现，不再按「恢复条件」重跑 `tvconnect.sh`。

## 结论（探测阶段）

**BLOCKED（不可达）**

跳板机 `weather`（Tailscale `100.124.117.30`）离线约 9 小时，SSH 连接超时，隧道无法建立，`adb devices` 为空，未到达电视。按任务要求不长期重试、不尝试唤醒，直接判定 BLOCKED。

电视当前包版本与 `base.apk` sha256 **未能核实**（通道未建立，无只读 `dumpsys package com.wintersold1er.bilitv` 数据）。

## 连接尝试 1（原文）

命令：

```bash
TV_TARGET_HOST=192.168.15.127 TV_ADB_SERIAL=127.0.0.1:15555 tools/tv-e2e/tvconnect.sh
```

退出码：`1`

```text
[tvconnect] 检查跳板机 weather (HostName=100.124.117.30) ssh 可达性...
[tvconnect][诊断] 跳板机 weather 不可达。证据链：
[tvconnect][诊断]   1) ssh 输出: ssh: connect to host 100.124.117.30 port 22: Connection timed out
[tvconnect][诊断]   2) tailscale status 中该节点：
       100.124.117.30  weather-report        8v9bw7s969@     windows  active; relay "lax"; offline, last seen 9h ago, tx 312 rx 0
[tvconnect][诊断]   3) 本机到 192.168.15.127 无直连路由，且 clash-meta TUN 对该网段的
[tvconnect][诊断]      ping/TCP 应答均为本地伪造（README「通道恢复」有 tcpdump 实证），
[tvconnect][诊断]      不能作为电视可达的依据。
[tvconnect][诊断] 结论：需现场唤醒/开机 weather 跳板机（Windows 睡眠是常见原因）。
[tvconnect][诊断]       恢复后重跑: tools/tv-e2e/tvconnect.sh
```

## 连接尝试 2（原文，`--rebuild-tunnel` 复核）

命令：

```bash
TV_TARGET_HOST=192.168.15.127 TV_ADB_SERIAL=127.0.0.1:15555 tools/tv-e2e/tvconnect.sh --rebuild-tunnel
```

退出码：`1`

```text
[tvconnect] 检查跳板机 weather (HostName=100.124.117.30) ssh 可达性...
[tvconnect][诊断] 跳板机 weather 不可达。证据链：
[tvconnect][诊断]   1) ssh 输出: ssh: connect to host 100.124.117.30 port 22: Connection timed out
[tvconnect][诊断]   2) tailscale status 中该节点：
       100.124.117.30  weather-report        8v9bw7s969@     windows  active; relay "lax"; offline, last seen 9h ago, tx 780 rx 0
[tvconnect][诊断]   3) 本机到 192.168.15.127 无直连路由，且 clash-meta TUN 对该网段的
[tvconnect][诊断]      ping/TCP 应答均为本地伪造（README「通道恢复」有 tcpdump 实证），
[tvconnect][诊断]      不能作为电视可达的依据。
[tvconnect][诊断] 结论：需现场唤醒/开机 weather 跳板机（Windows 睡眠是常见原因）。
[tvconnect][诊断]       恢复后重跑: tools/tv-e2e/tvconnect.sh
```

两轮均在脚本「步骤 1：跳板机可达性（fail fast）」退出，未进入隧道建立与 `device` 等待阶段（因此未消耗 45s 等待轮次）；符合「最多两轮、不长期重试」上限。

## Tailscale / SSH 状态（第二轮后复核原文）

`tailscale status`：

```text
Warning: client version "1.106.6" != tailscaled server version "1.102.4"
100.92.178.83   qianting-superserver  8v9bw7s969@     linux    -
100.69.52.101   13                    8v9bw7s969@     android  offline, last seen 28d ago
100.79.219.49   beijing-laptop        tagged-devices  windows  -
100.102.202.56  clawa8                8v9bw7s969@     linux    offline, last seen 4d ago
100.112.48.74   edogawaconan          8v9bw7s969@     linux    -
100.91.43.108   gpu-5090-major        tagged-devices  windows  active; direct 58.30.9.150:8483, tx 7045965496 rx 7283114644
100.107.54.0    gpu-5090-minor        tagged-devices  windows  active; direct 58.30.9.150:8533, tx 7670866168 rx 9883175436
100.124.191.2   oneplus-pjz110        8v9bw7s969@     android  active; direct 220.196.193.82:18608, tx 5278900 rx 11609904
100.124.117.30  weather-report        8v9bw7s969@     windows  active; relay "lax"; offline, last seen 9h ago, tx 780 rx 0
```

`ssh -G weather`（仅 hostname/user/port，无密钥信息）：

```text
user Koko
hostname 100.124.117.30
port 22
```

独立 SSH 复核：

```text
$ timeout 10 ssh -o BatchMode=yes -o ConnectTimeout=8 weather true
ssh: connect to host 100.124.117.30 port 22: Connection timed out
ssh_rc:255
```

本机 `adb devices`：

```text
List of devices attached
```

（空表，无任何 serial。）

## 未执行项

- 只读 `dumpsys package com.wintersold1er.bilitv`（versionName/versionCode/firstInstallTime/lastUpdateTime）：未执行——无 `device`。
- 设备 `base.apk` sha256：未执行——无 `device`，未拉取文件。
- 任何 UI / 唤醒 / 重启操作：未执行（红线）。

## 恢复条件（已被用户指示覆盖作废）

> ⚠ 已作废：用户指示电视不可用、全部改在虚拟机（`emulator-5556`）复现，停止一切 TV 通道操作。以下探测阶段记录的恢复条件不再执行。

探测阶段记录：需现场唤醒/开机 weather 跳板机（Windows 睡眠是常见原因，见 `tvconnect.sh` 诊断），待 `tailscale status` 显示 `weather-report` 在线且 SSH 可达后重跑：

```bash
TV_TARGET_HOST=192.168.15.127 TV_ADB_SERIAL=127.0.0.1:15555 tools/tv-e2e/tvconnect.sh
```
