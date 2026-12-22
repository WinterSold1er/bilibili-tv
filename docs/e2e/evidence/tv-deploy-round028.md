# TCL 电视静默部署记录（Round-028 APK，仅部署零测试）

> 用户指示：「每轮推送后给电视安装」。round-028 已推送（commit `ecd8afe`）。
> 本记录为 round-028 release APK 向 TCL 电视的部署尝试证据，不含任何账号凭据与无关设备标识。
> 时间：2026-12-23 07:45（Asia/Shanghai）。结论：**BLOCKED——跳板机 weather 离线，电视不可达，未安装**。

## 1. 部署对象（本地已核对）

| 项 | 值 |
|---|---|
| 设备 | TCL 电视（预期 `ro.product.model=tcl_m7642`；本轮未连上，未取到实测值） |
| 接入方式 | SSH 跳板 `weather`（100.124.117.30）→ 隧道 `127.0.0.1:15555 → 192.168.15.127:5555`；adb serial=`127.0.0.1:15555`（默认 adb server 5037，不用 5041，不 `adb kill-server`） |
| APK | `app/build/outputs/apk/release/app-release.apk`，7,874,553 B，sha256 `6e750a3a68c2941d16502b72068f0bcc2861c517b70f38e30117e7c446c41315`（本地实测一致，与任务给定值相同） |
| 提交 | `ecd8afe5c6c9a1f6ef155356907f28309cdbec3b fix(mine): Web Cookie 登录态数据加载——loadData 门控改统一登录谓词（Cookie 态空 access_key、TV 态真 key、未登录不调），myinfo/combine/personal_center/to_views 实测 code=0 成功，vip_bar/稍后再看容器/版本副文案可见；MineActivity.onCreate 补 Prefs.init 修冷启崩溃`（本地 `git log -1` 实测一致） |
| 上轮预期设备 base.apk | `883d64b4…`（round-027 目标）或更早（round-027 本轮亦 BLOCKED 未安装）；本轮未取到实况 |

## 2. 通道诊断（BLOCKED 证据链）

1. 2026-12-23 07:45:58 起运行 `TV_TARGET_HOST=192.168.15.127 TV_ADB_SERIAL=127.0.0.1:15555 tools/tv-e2e/tvlock.sh env TV_TARGET_HOST=192.168.15.127 TV_ADB_SERIAL=127.0.0.1:15555 tools/tv-e2e/tvconnect.sh`（默认 `TV_CONNECT_TIMEOUT=45`，脚本内置两轮等待逻辑；经 `tvlock.sh` 串行包裹）：
   - 跳板机 `weather` ssh 不可达：`ssh: connect to host 100.124.117.30 port 22: Connection timed out`，脚本 rc=1（跳板 fail-fast，未进入隧道/等待 device 阶段；`[tvlock] 命令结束（rc=1），释放设备锁`）。
   - `tailscale status`：`100.124.117.30  weather-report  8v9bw7s969@  windows  active; relay "sfo"; offline, last seen 8h ago, tx 312 rx 0`。
   - 随后的本地 `adb devices` 仅列出空表（`List of devices attached` 后无设备），无 `127.0.0.1:15555` 条目；`ss -ltn 'sport = :15555'` 无监听行，无隧道进程（仅命中本次探测命令自身的命令行）。
   - 本地 APK 核对：`ls -l` 7,874,553 B，`sha256sum` 为 `6e750a3a68c2941d16502b72068f0bcc2861c517b70f38e30117e7c446c41315`，与任务给定值一致。

解读：跳板机 weather 本身离线（Windows 睡眠是常见原因），隧道未建立，电视 `192.168.15.127:5555` 无法经隧道探测。
按任务红线：**不长期重试、不尝试唤醒**（不发任何按键、不 `KEYCODE_POWER(26)`、不重启、不探测前台），未 push、未调用 TCL `PackageInstallerService`、未做安装前后任何 `dumpsys` 记录。

## 3. 未执行步骤

- 安装前状态记录（`dumpsys package com.wintersold1er.bilitv` 的 version/firstInstallTime/lastUpdateTime、设备 base.apk sha256）：未执行（设备不可达；上轮预期 `883d64b4…` 或更早，本轮无实况）。
- `adb push` 到 `/sdcard/Download/bilitv-r028-6e750a3a.apk` 及设备端 `sha256sum` 校验：未执行。
- TCL 静默安装与轮询核验（`am startservice -a com.tcl.packageinstaller.service.renew.PackageInstallerService --es uri "file:///sdcard/Download/bilitv-r028-6e750a3a.apk" --es packagename com.wintersold1er.bilitv --es version_code 10010`，~90s 轮询 lastUpdateTime/versionCode/Name、firstInstallTime 保持）：未执行。
- 安装后拉回 base.apk sha256 与设备侧临时文件删除：未执行（无临时文件产生）。

## 4. 清理

- 本地未产生任何临时文件（未 pull/push，未写 `/tmp` 产物）。
- 设备侧未写入任何文件。
- 未做 `git commit` / `git push`（本轮证据文件仅本地落盘）。

## 5. 零 UI 测试声明

全程仅通道探测与诊断，零 UI 操作：无任何 UI 按键 / `am start` 业务界面 / screencap / uiautomator；
未发 POWER(26)，未重启、未卸载、未 `pm clear`；未使用 `adb install` / `pm install` /
`adb kill-server` / `ANDROID_ADB_SERVER_PORT=5041`；未触碰 emulator。
设备操作均经 `tools/tv-e2e/tvlock.sh` 串行包裹（本轮 `tvconnect.sh` 经 tvlock 执行后 rc=1，未及设备操作阶段）。

## 6. 恢复条件

现场唤醒/开机 weather 跳板机（及电视）后，重跑
`TV_TARGET_HOST=192.168.15.127 TV_ADB_SERIAL=127.0.0.1:15555 tools/tv-e2e/tvconnect.sh`
确认 `127.0.0.1:15555 device`，再按已验证流程执行：安装前 dumpsys + base.apk sha256 → push → sha256 校验 → TCL 静默安装 → 轮询核验 → 拉回四重校验 → 清理。
若重连后设备 base.apk 已是 `6e750a3a…` 则报告已是目标包。
