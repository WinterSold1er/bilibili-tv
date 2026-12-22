# TCL 电视静默部署记录（Round-010 APK，仅部署零测试）

> 用户指示：「给电视安装上」。本记录为 round-010 release APK 向 TCL 电视的部署证据，
> 不含任何账号凭据与无关设备标识。
> 时间：2026-12-22 19:18–19:19（Asia/Shanghai）。结论：**部署成功**。

## 1. 部署对象

| 项 | 值 |
|---|---|
| 设备 | TCL 电视（`ro.product.model=tcl_m7642`，`wm size: 1920x1080`，density 240） |
| 接入方式 | SSH 跳板 `weather`（100.124.117.30）→ 隧道 `127.0.0.1:15555 → 192.168.15.127:5555`；adb serial=`127.0.0.1:15555`（默认 adb server 5037） |
| APK | `app/build/outputs/apk/release/app-release.apk`，7,709,582 B，sha256 `945872d68992cad9d3973ab79b568349a811d13821e95ab9780df5f50f9ab8c0`（构建于 18:37） |

通道恢复：`TV_TARGET_HOST=192.168.15.127 TV_ADB_SERIAL=127.0.0.1:15555 tools/tv-e2e/tvconnect.sh` 一次成功，`127.0.0.1:15555 device`。所有设备操作均经 `tools/tv-e2e/tvlock.sh` 串行包裹。

## 2. 安装前状态

- 已装 `com.wintersold1er.bilitv`：versionCode=10010 / versionName=0.10.0-beta；
  `firstInstallTime=2026-12-08 19:43:54`；`lastUpdateTime=2026-12-21 18:23:56`；
  codePath=`/data/app/com.wintersold1er.bilitv-gxgVK6ARsiVmpnbV5BmNqA==`。
- 安装前 base.apk 拉回 `/tmp`：7,680,768 B，sha256
  `d6b019990d2eabd84f6531b1f676e201877b4bc378b97dd90a88ef998c2111d5` ≠ 目标 → 确需更新。

## 3. 静默安装步骤（历史真机实证方法，无 adb install / pm install）

```bash
adb push app/build/outputs/apk/release/app-release.apk /sdcard/Download/bilitv-r010-945872d6.apk
adb shell sha256sum /sdcard/Download/bilitv-r010-945872d6.apk   # = 945872d6…ab8c0 ✓
adb shell am startservice \
  -a com.tcl.packageinstaller.service.renew.PackageInstallerService \
  --es uri "file:///sdcard/Download/bilitv-r010-945872d6.apk" \
  --es packagename com.wintersold1er.bilitv \
  --es version_code 10010   # 触发于 2026-12-22 19:18:45
```

## 4. 安装后核验（全部通过）

轮询 `dumpsys package` 约 20s（第 4 次）后 `lastUpdateTime` 更新：

| 项 | 安装前 | 安装后 | 结果 |
|---|---|---|---|
| lastUpdateTime | `2026-12-21 18:23:56` | **`2026-12-22 19:19:00`** | ✓ 已更新 |
| versionCode / versionName | `10010` / `0.10.0-beta` | `10010` / `0.10.0-beta` | ✓ |
| firstInstallTime | `2026-12-08 19:43:54` | `2026-12-08 19:43:54` | ✓ 保持（未卸载） |
| codePath | `…bilitv-gxgVK6ARsiVmpnbV5BmNqA==` | `…bilitv-C5BhiHDo02rWhYYEVdpt3A==` | ✓ 新安装目录 |
| minSdk / targetSdk | 21 / 34 | 21 / 34 | ✓ |

sha256 四重一致（目标值 `945872d68992cad9d3973ab79b568349a811d13821e95ab9780df5f50f9ab8c0`）：

1. 本地 `app-release.apk` ✓
2. 设备端暂存 `/sdcard/Download/bilitv-r010-945872d6.apk`（安装前）✓
3. 安装后拉回新 `base.apk`（7,709,582 B）✓
4. 安装前 base.apk 为旧值 `d6b01999…`（证明确已替换）

## 5. 清理

- 设备端 `/sdcard/Download/bilitv-r010-945872d6.apk` 已删除（`ls` 确认 No such file）。
- 本地临时文件 `/tmp/pre-base.apk`、`/tmp/post-base.apk`、`/tmp/*-dumpsys.txt` 已删除。
- 电视保持原前台不动（全程未发任何 UI 操作）。

## 6. 零 UI 测试声明

全程仅部署、零 UI 测试：无任何 UI 按键 / `am start` 业务界面 / screencap / uiautomator；
未发 POWER(26)，未重启、未卸载、未 `pm clear`；未使用 `adb install` / `pm install` /
`adb kill-server`；未触碰 emulator-5554 / emulator-5556。安装仅经 TCL 系统安装服务，
核验仅经 `dumpsys package` 元数据与 sha256 比对。
