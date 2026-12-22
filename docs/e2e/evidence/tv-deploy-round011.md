# TCL 电视静默部署记录（Round-011 APK，仅部署零测试）

> 用户指示：「每完成一轮就推到 GitHub 一次，然后给电视安装上」。round-011 已推送（commit 16721d0）。
> 本记录为 round-011 release APK 向 TCL 电视的部署证据，不含任何账号凭据与无关设备标识。
> 时间：2026-12-22 20:16–20:17（Asia/Shanghai）。结论：**部署成功**。

## 1. 部署对象

| 项 | 值 |
|---|---|
| 设备 | TCL 电视（`ro.product.model=tcl_m7642`，`wm size: 1920x1080`） |
| 接入方式 | SSH 跳板 `weather`（100.124.117.30）→ 隧道 `127.0.0.1:15555 → 192.168.15.127:5555`；adb serial=`127.0.0.1:15555`（默认 adb server 5037） |
| APK | `app/build/outputs/apk/release/app-release.apk`，7,715,142 B，sha256 `bdc2f7eae1ed090451a9a73c0ea81885ecb9feeb91f94d93bfac0d14d3752d01`（构建于 20:02） |

通道确认：`tvlock.sh adb -s 127.0.0.1:15555 shell getprop ro.product.model` → `tcl_m7642`，`wm size` → `1920x1080`（隧道已在、无需 tvconnect.sh 恢复）。所有设备操作均经 `tools/tv-e2e/tvlock.sh` 串行包裹。

## 2. 安装前状态

- 已装 `com.wintersold1er.bilitv`：versionCode=10010 / versionName=0.10.0-beta；
  `firstInstallTime=2026-12-08 19:43:54`；`lastUpdateTime=2026-12-22 19:19:00`（round-010）；
  codePath=`/data/app/com.wintersold1er.bilitv-C5BhiHDo02rWhYYEVdpt3A==`。
- 安装前 base.apk 拉回 `/tmp`：7,709,582 B，sha256
  `945872d68992cad9d3973ab79b568349a811d13821e95ab9780df5f50f9ab8c0`（与 round-010 包一致）→ 确需更新。

## 3. 静默安装步骤（历史真机实证方法，无 adb install / pm install）

```bash
adb push app/build/outputs/apk/release/app-release.apk /sdcard/Download/bilitv-r011-bdc2f7ea.apk
adb shell sha256sum /sdcard/Download/bilitv-r011-bdc2f7ea.apk   # = bdc2f7ea…752d01 ✓
adb shell am startservice \
  -a com.tcl.packageinstaller.service.renew.PackageInstallerService \
  --es uri "file:///sdcard/Download/bilitv-r011-bdc2f7ea.apk" \
  --es packagename com.wintersold1er.bilitv \
  --es version_code 10010   # 触发于 2026-12-22 20:16:30
```

## 4. 安装后核验（全部通过）

轮询 `dumpsys package` 第 2 次（约 25s）后 `lastUpdateTime` 更新：

| 项 | 安装前 | 安装后 | 结果 |
|---|---|---|---|
| lastUpdateTime | `2026-12-22 19:19:00` | **`2026-12-22 20:16:34`** | ✓ 已更新 |
| versionCode / versionName | `10010` / `0.10.0-beta` | `10010` / `0.10.0-beta` | ✓ |
| firstInstallTime | `2026-12-08 19:43:54` | `2026-12-08 19:43:54` | ✓ 保持（未卸载） |
| codePath | `…bilitv-C5BhiHDo02rWhYYEVdpt3A==` | `…bilitv-JVqNIbFDx4Zc2E0p33ARuA==` | ✓ 新安装目录 |
| minSdk / targetSdk | 21 / 34 | 21 / 34 | ✓ |

sha256 四重一致（目标值 `bdc2f7eae1ed090451a9a73c0ea81885ecb9feeb91f94d93bfac0d14d3752d01`）：

1. 本地 `app-release.apk` ✓
2. 设备端暂存 `/sdcard/Download/bilitv-r011-bdc2f7ea.apk`（安装前）✓
3. 安装后拉回新 `base.apk`（7,715,142 B）✓
4. 安装前 base.apk 为旧值 `945872d6…ab8c0`（证明确已替换）

## 5. 清理

- 设备端 `/sdcard/Download/bilitv-r011-bdc2f7ea.apk` 已删除（`ls` 确认 No such file，rc=1）。
- 本地临时文件 `/tmp/r011-pre-base.apk`、`/tmp/r011-post-base.apk`、`/tmp/r011-*-dumpsys.txt`、`/tmp/r011-poll-*.txt` 已删除。
- 电视保持原前台不动（全程未发任何 UI 操作）。

## 6. 零 UI 测试声明

全程仅部署、零 UI 测试：无任何 UI 按键 / `am start` 业务界面 / screencap / uiautomator；
未发 POWER(26)，未重启、未卸载、未 `pm clear`；未使用 `adb install` / `pm install` /
`adb kill-server` / `ANDROID_ADB_SERVER_PORT=5041`；未触碰 emulator-5554 / emulator-5556。
安装仅经 TCL 系统安装服务，核验仅经 `dumpsys package` 元数据与 sha256 比对。
