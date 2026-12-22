# Round-018 模拟器全功能 E2E 回归报告（21 步 / 文案修正 + 版本升级 code1 + step19/20）

> 结论：**21 步全量执行完成，exit_code=0（`overall=UNVERIFIED`，仅 2 步数据态 UNVERIFIED）**。步骤 **PASS 19 / FAIL 0 / UNVERIFIED 2**；
> 断言合计 **P120 / F0 / U2**（共 122 条）；`defects.json` **0 个缺陷**（App 缺陷 0、工具/环境问题 0，`NEW_DEFECT` 0）。
> 本轮代码含未提交新改动：① MinePageLogic 官方 fallback 文案修正（code4 关于我们 / 6 播放实验室 /
> 7 协议&隐私保护 / 8 模式切换 / 12 播放检测 / 15 扫码投屏 / 16 TV 助手）；② 版本升级 code1
> （副文案 tv_prompt「有新版本 / 已是最新版本」+ 点击 Toast「检查中」→ `GET upgradeV2` →
> Toast 最新 / UpgradeActivity 弹窗下载安装 + FileProvider）；③ E2E 工具新增 step19
> （Mine Phase 2 四入口）与 step20（通知中心直启），现 21 步。
> 与 Round-017 相比：步骤 19→21（新增 step19/20 首次自动化均 PASS），断言 P104/F0/U2→**P120/F0/U2**；
> step00–18 判定与 Round-017 完全一致（03/07 数据态 UNVERIFIED）。单测 **862/0/0/0**（较 round-017 的 843 增长 +19），
> APK sha256 由 `bf3ba7608224…` 变为 **`c837af07195c…`**（新改动构建）。
> E2E 之外的版本升级补充实测：tap「版本升级」真实发出 `GET /x/tv/upgradeV2`，服务端返回空数据 →
> fail-closed 留在 MineActivity、无 UpgradeActivity、无崩溃；tv_prompt 本次因无 server version
> 数据为 GONE 未在 dump 中出现（数据态，如实记录）。本轮未修改任何应用代码、测试或 E2E 工具链，
> 未 `git commit/push`；未改 round-017 既有文件；无 FAIL 可掩盖，UNVERIFIED 按工具原始结果保留。

## 1. 构建、测试与部署

| 项 | 值 |
|---|---|
| 网络预检 | `ping -c 1 -W 3 api.bilibili.com` → 1 received, 0% loss（116.163.15.200，02:30 CST）；`www.bilibili.com` 亦 1 received；E2E step_00 `network_reachability` PASS |
| 工具链 selftest | `run_round.py --selftest` → **SELFTEST: 429/429 通过**（exit=0，02:30:56）；`run_round.py --list` → **共 21 步（00–20）**；`pngstat.py --selftest` → **SELFTEST: 12/12 通过**（exit=0） |
| 单测 | `./gradlew :app:processDebugResources :app:cleanTestDebugUnitTest :app:testDebugUnitTest --offline --no-build-cache --rerun-tasks` → **BUILD SUCCESSFUL in 6s**（22 actionable tasks: 22 executed）；**tests=862 failures=0 errors=0 skipped=0**（62 个 XML） |
| 发布构建 | `./gradlew :app:assembleRelease` → **BUILD SUCCESSFUL in 39s**（44 actionable tasks: 19 executed, 1 from cache, 24 up-to-date；02:31:20→02:31:59 CST） |
| APK | `app/build/outputs/apk/release/app-release.apk`，**7,818,048 B**，sha256 **`c837af07195cc2c09f8367f11c8955d25eb45eeb6eee1844dfcf8d0be29c274c`**；轮内 step_00 `build_clean` PASS，`evidence/app-base.apk` 留档，设备 `base.apk` sha256 与本地一致 |
| 覆盖安装 | `ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556 install -r app/build/outputs/apk/release/app-release.apk` → `Performing Streamed Install / Success`（INSTALL_EXIT=0，02:32:09 CST；未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER） |
| 登录态保留 | `bilitv_auth.xml` 中 `name="uname"` 值为 `lsCoco`：安装前计数 1、安装后计数 1、终态计数 1（仅校验 uname 键与计数，未输出 token/SESSDATA/cookie，见 `evidence/00-pre-install-login.txt` / `00-post-install-login.txt` / `00-final-state.txt`）；`firstInstallTime=2026-12-18 04:02:31` 安装前后不变；`lastUpdateTime` 由 `2026-12-22 17:29:31`（round-017 安装）更新为 `2026-12-22 18:32:10`（设备本地时区 UTC） |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25）；`build_clean` PASS；通道 logcat/dropbox/media_metrics/screencap/uiautomator 全部 OK |

构建与单测原始输出摘要见 `evidence/build-and-tests.txt`。

## 2. E2E 执行命令与耗时

```bash
ANDROID_ADB_SERVER_PORT=5041 python3 tools/emulator-e2e/run_round.py \
  --serial emulator-5556 --out docs/e2e/rounds/round-018 \
  --baseline docs/e2e/rounds/round-017/summary.json \
  --known-defects docs/e2e/rounds/round-017/defects.json
```

- 开始：`2026-12-23T02:32:26`（summary `started_at`）；结束：`2026-12-23T02:41:32`；墙钟 **546s**；进程退出码 **0**（`overall=UNVERIFIED`，因 2 步数据态 UNVERIFIED，无 FAIL）。
- 前置：设备 `adb shell id` 为 `uid=0(root)`（无需 `adb root`）；运行前确认无其它 `run_round` 进程；`docs/e2e/rounds/round-018` 在 E2E 启动时不存在
  （`run_round.py` 对非空 `--out` 拒绝防混轮，安装证据先写于 `/tmp` 再恢复至 `evidence/`，时间戳为安装时实测值）。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`asserts/`、`dumps/`、`screenshots/`、`logs/`、`evidence/`。

## 3. 21 步结果

| 步 | 名称 | 判定 | 断言 P/F/U | 耗时 | 备注 |
|---|---|---|---|---|---|
| 00 | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | **PASS** | 11/0/0 | 12s | `network_reachability` PASS；build_clean PASS，sha256=c837af07… |
| 01 | 首页默认页（推荐） | PASS | 4/0/0 | 10s | 首页 tab 锚点命中 |
| 02 | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 12s | pixel_diff 命中 |
| 03 | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6s | 气泡行（服务端数据驱动）无「历史/收藏」气泡——入口不存在≠入口坏，dump 已留档（与 round-017 一致） |
| 04 | 气泡「个人中心」→MineActivity 个人中心页 | PASS | 11/0/0 | 18s | setting grid 全渲染；activity MineActivity → BACK 回 MainActivity |
| 05 | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 21s | HistoryActivity，rail 命中 |
| 06 | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 32s | 收藏模式选中，计数可见 |
| 07 | 搜索页初始态 | UNVERIFIED | 6/0/1 | 15s | `deep_text:搜索页动态区:猜你想搜` **UNVERIFIED**（动态内容缺失，数据驱动区块不判 FAIL）；其余 6 条 PASS，dump 已留档 |
| 08 | 搜索关键词结果 | PASS | 5/0/0 | 26s | 关键词上屏，结果视觉变化 |
| 09 | 分区管理页（只读） | PASS | 4/0/0 | 23s | 分类行命中 |
| 10 | 直播广场页 | PASS | 4/0/0 | 9s | 直启 LiveSquareActivity |
| 11 | 直播广场→直播间播放 | PASS | 4/0/0 | 62s | `playback_screens` / `playback_metrics:直播解码会话` PASS |
| 12 | VOD 播放（首页首卡） | PASS | 5/0/0 | 59s | `playback_screens` 两帧均 PASS；`playback_metrics:VOD解码会话` PASS；`content_type_vod_form` PASS |
| 13 | 播放器控制条唤出 | PASS | 4/0/0 | 36s | 菜单命中，VOD 形态 |
| 14 | 播放器设置面板 | PASS | 4/0/0 | 41s | 设置面板官方 5 行全命中 |
| 15 | 关于页 | PASS | 5/0/0 | 19s | 经 MineActivity setting grid 关于项进入 AboutActivity；`about_anchors` 全命中 |
| 16 | 用户协议页 | PASS | 5/0/0 | 21s | 经 About 页用户协议进入 LegalTextActivity；`legal_anchors` 全命中 |
| 17 | 首页两段 BACK（go2Top→退出确认弹窗） | PASS | 7/0/0 | 23s | 两段 BACK 全部断言 PASS |
| 18 | 登录页三模式（扫码/手机号/账号密码） | PASS | 8/0/0 | 16s | 直启 LoginActivity，只切模式不登录；三面板全 PASS；末尾 BACK 回首页 |
| 19 | 个人中心 Phase 2 四入口（网络诊断/帮助与反馈/协议&隐私保护/扫码投屏） | **PASS** | 10/0/0 | 52s | **首次自动化**：四入口依次进入 NetDiagnosis/HelpFeedback/ScrollableWebView/WebViewActivity 并 BACK 回首页；`no_new_crash` PASS |
| 20 | 通知中心直启页面（code14 仅页面级） | **PASS** | 6/0/0 | 18s | **首次自动化**：直启 NotificationCenterActivity，标题+Tab 齐备、列表容器在场、DPAD_RIGHT 切「预约提醒」选中，BACK 回首页 |

## 4. 与 Round-017 对比

| 维度 | Round-017 | Round-018 | 变化 |
|---|---|---|---|
| 步骤 | PASS 17 / FAIL 0 / UNVERIFIED 2（19 步） | **PASS 19 / FAIL 0 / UNVERIFIED 2（21 步）** | +2 步（19/20 首次自动化均 PASS） |
| 断言 | P104 / F0 / U2（106 条） | **P120 / F0 / U2（122 条）** | +16（step19 P10 + step20 P6） |
| overall / exit_code | UNVERIFIED / 0 | **UNVERIFIED / 0** | 一致 |
| defects.json / NEW_DEFECTS | 0 个 | **0 个** | 一致 |
| 工具 selftest | run_round 429（基线为 412）、pngstat 12/12 | **run_round 429/429、pngstat 12/12** | 一致（429 已含 step19/20） |
| 单测 | 843/0/0/0 | **862/0/0/0** | +19（文案修正 / 版本升级 / step19-20 新增用例） |
| step 00 | PASS（11/0/0，14s） | **PASS（11/0/0，12s）** | build_clean 新 sha256=c837af07… |
| step 03 / 07 | UNVERIFIED（数据态） | UNVERIFIED（数据态） | 一致 |
| step 04 MineActivity | PASS（P11/F0/U0） | **PASS（P11/F0/U0）** | 保持；文案修正在 step19/20 与补充实测中另行核对 |
| APK | 7,801,235 B / `bf3ba7608224…` | **7,818,048 B / `c837af07195c…`** | 新构建（文案修正 + 版本升级 + step19/20 改动） |
| E2E 耗时 | 482s | **546s** | +64s（新增 2 步） |

## 5. 缺陷与 UNVERIFIED 说明

- **FAIL：0。NEW_DEFECT：0。** `defects.json` 为空数组，`defects.md` 无 App 缺陷、无工具/环境问题。
- **UNVERIFIED（2 步，数据态，非缺陷）**：
  - step 03：当前气泡行（服务端数据驱动）无「历史/收藏」气泡，`bubble_histfav_entry` UNVERIFIED（「入口不存在≠入口坏」），dump 已留档。
  - step 07：动态区「猜你想搜」全部缺失（数据驱动区块，接口/数据态可能不含），`deep_text:搜索页动态区:猜你想搜` UNVERIFIED；其余 6 条断言 PASS，dump 与截图已留档。
- 未重试掩盖任何 FAIL/UNVERIFIED；E2E 内置重试/补拍均按工具判据执行，原始产物保留在 `screenshots/`、`dumps/`、`asserts/`。

## 6. 版本升级补充实测（E2E 21 步之外，2026-12-23 02:42→02:44 CST）

明细见 `evidence/upgrade-supplement.md`，dump 在 `evidence/upgrade-dumps/`、截图在 `evidence/upgrade-shots/`、脱敏 logcat 在 `evidence/upgrade-logcat.txt`。

- `am start -W -n com.wintersold1er.bilitv/.MineActivity` → `Status: ok`；下滚后 setting grid 在场，
  「版本升级」行 `setting_title` 在场（父容器 bounds `[640,297][809,432]`）；grid 文案与 fallback 修正口径一致
  （设置 / 模式切换 / 帮助与反馈 / 版本升级 / 关于我们 / 网络诊断 / 播放实验室 / 协议&隐私保护 / 播放检测 / 扫码投屏）。
- **tv_prompt 副文案：三次 dump 均无 `tv_prompt` 节点**（`grep -c tv_prompt` = 0，GONE 不进 dump）；
  源码口径为仅 `bindSettingsFromServer` 由 `data.version` 绑定、无 version 时 GONE。本次未观察到
  「已是最新版本」/「有新版本」文本，如实记录，不臆造；颜色/加粗不可判。
- tap 行中心（724,364）后等待 5s：发出
  `GET https://api.bilibili.com/x/tv/upgradeV2?mobi_app=android_tv_yst&model=redroid14_x86_64&sdkint=34&channel=master&seed=50&sysver=14&brand=redroid`，
  返回空数据 → `W MineActivity: upgrade check failed: 接口数据为空`；前台仍 MineActivity、
  **未出现 UpgradeActivity**、无弹窗、无崩溃。Toast（「检查中」/「已经是最新版本」）5s 后已消失，
  dump/截图/logcat 均无 Toast 文本证据，如实写明，不臆造。
- 未实际下载/安装任何更新包（未触发 UpgradeActivity，符合任务要求）。BACK 回 MainActivity，
  `uname_count=1` / `uname_value=lsCoco`，`logcat -b crash` 与 `dumpsys dropbox` 目标包计数均为 0。

## 7. 设备终态

- 2026-12-23 02:44:21 CST（见 `evidence/00-final-state.txt`）：前台 `com.wintersold1er.bilitv/.MainActivity`；`uid=0(root)`。
- `uname_count=1`、`uname_value=lsCoco`；`firstInstallTime=2026-12-18 04:02:31` 不变；`lastUpdateTime=2026-12-22 18:32:10`；versionName=`0.10.0-beta`，versionCode=`10010`；设备 `base.apk` sha256 与本地一致（`c837af07195c…`）。
- E2E 全程 21 条 `no_new_crash` 全部 PASS（0→0）；补充实测后 `logcat -b crash` / dropbox 目标包计数均为 0。
- 本轮未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER(26)，未 `adb kill-server`。

## 8. 证据清单

- `summary.json` / `summary.tsv` / `results.jsonl` / `run.log`：21 步判定、断言与原始日志（`SUMMARY steps=21 PASS=19 FAIL=0 UNVERIFIED=2 overall=UNVERIFIED exit_code=0`）。
- `defects.json` / `defects.md`：0 缺陷。
- `asserts/`：每步断言 TSV；`dumps/`：每步 uiautomator dump；`screenshots/`：每步截图。
- `evidence/00-pre-install-login.txt` / `00-post-install-login.txt` / `00-final-state.txt`：安装前后与终态的 uname 计数/值、version、firstInstallTime/lastUpdateTime、本地与设备 base.apk sha256（无凭据明文）。
- `evidence/build-and-tests.txt`：selftest（429/429、12/12）、单测（862/0/0/0）、Release 构建与 APK sha256、保数据安装与 E2E 汇总。
- `evidence/upgrade-supplement.md` + `upgrade-dumps/` + `upgrade-shots/` + `upgrade-logcat.txt`：版本升级补充实测的 dump、截图、脱敏 logcat 与结果。
- `evidence/00-apk-info.txt`、`evidence/app-base.apk`：轮内 APK 留档与 `build_clean` 扫描结果；`evidence/00-dropbox-list.txt`、`00-health.log`、`00-logcat-probe.txt`、`00-screen-probe.png`：轮内通道基线。

## 9. 本轮说明

- 本轮**未修改任何源码、测试或工具链文件**，未 `git commit/push`；工作树含文案修正 / 版本升级 code1 /
  E2E step19/20 未提交改动（本轮即为对其的验证）；未改 `docs/e2e/rounds/round-017/**`。
- 验证方式：网络预检（step_00 判据复现）/ 工具 selftest / 全量单测新鲜重跑（`--no-build-cache --rerun-tasks`）/
  Release 构建 / 保数据安装 / 全量 E2E（以 round-017 summary 与 defects 为基线）/ 版本升级补充实测，全部留档。
