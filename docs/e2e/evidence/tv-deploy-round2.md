# TCL 电视静默部署记录（Round-2 APK，仅部署零测试）

> 用户指示（2026-12-17 20:20）：「我开电视了，你每完成一个版本都推到电视。但是别在
> 电视进行测试。」本记录为 Round-2 release APK 向 TCL 电视的部署证据提炼
> （原始证据 `/tmp/tv-deploy-round2/DEPLOY_EVIDENCE_retry.md`，含 CERT.RSA 比对，
> 不入库；已脱敏，不含任何凭据与无关内网设备标识）。
> 时间：2026-12-17 20:37–20:41（Asia/Shanghai）。结论：**部署成功**。

## 1. 部署对象

| 项 | 值 |
|---|---|
| 设备 | TCL 电视（`product:tcl_m7642 model:tcl_m7642`，经 adb 确认目标） |
| 接入方式 | SSH 隧道 `127.0.0.1:15555 → <电视局域网 IP>:5555`（跳板转发） |
| 电视 IP 变化 | `192.168.15.126`（旧，已失效）→ **`192.168.15.127`**（新，只读探测确认后重建隧道） |
| APK | `app/build/outputs/apk/release/app-release.apk`，sha256 `8b126cbf8608051a5317fe007d8d6a09b3688b4137c7160124140d2d8fcaeb94`，7,682,868 B（本地复核一致） |

## 2. 失败根因与处置（首次尝试）

- 旧隧道指向电视旧 IP `192.168.15.126`，`adb connect 127.0.0.1:15555` 持续 offline；
  轮询 + disconnect/reconnect 一轮后仍 offline。
- 跳板侧**只读**诊断：旧 IP ping/TCP 5555 均不通、ARP 表无旧 IP 条目；对候选新 IP
  `192.168.15.127` 单 IP 定向探测（非扫全网）ping 2/2 通且 TCP 5555 可达 → 确认电视
  已换 IP。
- 处置：终止旧隧道，重建 `ssh -f -N -L 15555:192.168.15.127:5555 <跳板>`；
  `adb connect 127.0.0.1:15555` 5s 内转 `device`。未使用 `adb install` / `pm install` /
  `adb kill-server`；未触碰 emulator-5554 / emulator-5556；未修改路由器。

## 3. 安装前状态

- 已装 `com.wintersold1er.bilitv`，versionCode=10010 / versionName=0.10.0-beta（旧构建）；
  `lastUpdateTime=2026-12-15 19:04:30`；旧 base.apk 拉回 sha256
  `a98b5a0f0e69c0903afb80048135039d5b5629daaeaebd25d7f171cd24901008`（7,681,235 B）≠
  目标 → 确需重装。

## 4. 静默安装步骤（历史真机实证方法）

```bash
# 1) 推送 APK 并设备端校验完整性
adb push app-release.apk /sdcard/Download/bilitv-r2.apk
adb shell sha256sum /sdcard/Download/bilitv-r2.apk   # = 8b126cbf…caeb94 ✓

# 2) 经电视系统 PackageInstaller 服务静默安装（非 adb install）
adb shell am startservice \
  -a com.tcl.packageinstaller.service.renew.PackageInstallerService \
  --es uri "file:///sdcard/Download/bilitv-r2.apk" \
  --es packagename com.wintersold1er.bilitv \
  --es version_code 10010

# 3) 轮询 dumpsys package 确认 lastUpdateTime 变化（t=6s 即变）
```

## 5. 安装后核验（全部通过）

| 项 | 值 | 结果 |
|---|---|---|
| lastUpdateTime | `2026-12-15 19:04:30` → **`2026-12-17 20:40:33`** | ✓ 已更新 |
| versionCode / versionName | `10010` / `0.10.0-beta`（dumpsys 与 badging 一致） | ✓ |
| minSdk / targetSdk | 21 / 34 | ✓ |
| 拉回 base.apk sha256 | `8b126cbf8608051a5317fe007d8d6a09b3688b4137c7160124140d2d8fcaeb94`（7,682,868 B），与本地目标 APK **完全一致** | ✓ |
| 签名 | CERT.RSA SHA-256 `639e4d9d…88eb5c` = BiliTV 已知发布签名；与本地 APK 证书字节一致 | ✓ |
| apksigner verify | `Verifies`；v1=true，v2=true，signers=1（v3/v4 未启用属该 release 配置常态；META-INF 条目 WARNING 为 AGP 常态，非签名失败） | ✓ |
| badging | `package: name='com.wintersold1er.bilitv' versionCode='10010' versionName='0.10.0-beta'`；launchable `.MainActivity` | ✓ |
| 清理 | 设备端 `/sdcard/Download/bilitv-r2.apk` 已删除；本地临时拉取件已删除，仅留 CERT.RSA 证据（/tmp） | ✓ |

## 6. 零测试声明与遗留状态

- **全程零 UI 操作、零电视测试**：无 am start（业务界面）/ input 按键 / screencap /
  uiautomator / dumpsys activity 前台轮询 / POWER / 重启；安装仅经系统安装服务与
  `dumpsys package` 元数据核验。
- 隧道 `127.0.0.1:15555` 保持监听供后续版本复用；`adb` 中该地址处于 device 在线状态；
  emulator-5554 / emulator-5556 未被本次部署的任何命令触及。