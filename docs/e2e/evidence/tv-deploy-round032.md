# TV 部署 round-032 — BLOCKED（跳板机离线，未安装）

- 时间：2026-12-23 09:12–09:13 CST
- 执行者：worker-tv-deploy32
- 目标提交：`0ac52f2`（round-032 / Round 13）
- 结论：**BLOCKED** — 未执行任何安装与设备操作。

## 目标包（本地已核对）

| 项 | 值 |
| --- | --- |
| 本地 APK | `app/build/outputs/apk/release/app-release.apk` |
| 大小 | 7,875,339 B |
| sha256 | `d46f10d96b80166cbf8c212674c7658cc94f82b34a193bbb4a018483396acd7e` |
| 版本 | versionCode 10010，包名 `com.wintersold1er.bilitv` |
| 目标通道 | ssh 跳板 `weather` → `127.0.0.1:15555` → 电视 `192.168.15.127:5555`；serial `127.0.0.1:15555`（默认 adb server 5037） |

本地 APK 大小与 sha256 与任务给定值一致。

## 连接尝试（仅一轮 tvconnect，内部含脚本自带的跳板检查 fail-fast）

命令：

```bash
TV_TARGET_HOST=192.168.15.127 TV_ADB_SERIAL=127.0.0.1:15555 tools/tv-e2e/tvconnect.sh
```

实际输出（节选）：

```
[tvconnect] 检查跳板机 weather (HostName=100.124.117.30) ssh 可达性...
[tvconnect][诊断] 跳板机 weather 不可达。证据链：
[tvconnect][诊断]   1) ssh 输出: ssh: connect to host 100.124.117.30 port 22: Connection timed out
[tvconnect][诊断]   2) tailscale status 中该节点：
       100.124.117.30  weather-report        8v9bw7s969@     windows  active; relay "sfo"; offline, last seen 9h ago, tx 312 rx 0
[tvconnect][诊断]   3) 本机到 192.168.15.127 无直连路由，且 clash-meta TUN 对该网段的
       ping/TCP 应答均为本地伪造（README「通道恢复」有 tcpdump 实证），
       不能作为电视可达的依据。
[tvconnect][诊断] 结论：需现场唤醒/开机 weather 跳板机（Windows 睡眠是常见原因）。
RC=1
```

## 未执行事项

按任务红线，跳板 ssh 超时 / tailscale offline 后直接 BLOCKED，不长期重试、不尝试唤醒：

- 未运行 `tvlock.sh` 包裹的任何设备命令；
- 未执行安装前 `dumpsys package`、设备端 `base.apk` sha256；
- 未 push `/sdcard/Download/bilitv-r032-d46f10d9.apk`、未调用 TCL `PackageInstallerService`；
- 未做任何 UI 操作（无按键 / `am start` 业务界面 / screencap / uiautomator / POWER / 重启 / 卸载 / `pm clear`）；
- 未碰 emulator，未 `adb kill-server`，未使用 5041 端口。

## 恢复条件

现场唤醒/开机 `weather` 跳板机（Windows，Tailscale `offline, last seen 9h ago`）后，重跑：

```bash
TV_TARGET_HOST=192.168.15.127 TV_ADB_SERIAL=127.0.0.1:15555 tools/tv-e2e/tvconnect.sh
```

通道恢复后按 round-032 流程继续：安装前 dumpsys + 设备 base.apk sha256 → push + 设备端校验 → TCL 服务安装 → 轮询 ~90s 验证 → 拉回 base.apk sha256 == `d46f10d9…` → 清理设备暂存。

## 备注

- 本文件未 git commit / push（按任务要求）。
- 上一轮设备状态参考：任务预期为 `6640d5aa` 或更早；本轮未到达设备，未能核实。
