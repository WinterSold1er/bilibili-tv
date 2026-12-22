# Round-020 模拟器全功能 E2E 回归报告（最终验收：Mine 登录态谓词小修）

> 结论：**21 步全量执行完成，exit_code=0（`overall=UNVERIFIED`，仅 2 步数据态 UNVERIFIED）**。步骤 **PASS 19 / FAIL 0 / UNVERIFIED 2**；
> 断言合计 **P120 / F0 / U2**（共 122 条）；`defects.json` **0 个缺陷**（App 缺陷 0、工具/环境问题 0，`NEW_DEFECT` 0）。
> 本轮用最终代码重跑作为最终验收：Mine 登录态统一谓词
> `MinePageLogic.isLoggedIn(AuthSession.isLogin(), TvAuthStore.isValid())` + `applyAccountInfo`
> 复位 `switch_account` + 测试（reviewer-56 APPROVE），在此之前为 SettingActivity / 隐私 /
> 高级 / 播放设置 / 分区管理 + 未登录态修复。单测新鲜重跑 **887/0/0/0**（较 round-019 的 885 增长 +2），
> APK sha256 由 `b8cbebf9…` 变为 **`1e526fc7…`**（最终小修构建）。E2E 之外的轻量补充核验通过：
> Mine →「设置」直进 SettingActivity（四 tab 齐备）、隐私设置 2 项已加载、已登录态
> `switch_account` tap 仍 no-op。SettingActivity 完整四 tab 实测引用 round-019
> （本轮代码仅登录态谓词/测试差异）。本轮未修改任何应用代码、测试或 E2E 工具链，未 `git commit/push`；
> 未改 round-019 既有文件；无 FAIL 可掩盖，UNVERIFIED 按工具原始结果保留。

## 1. 构建、测试与部署

| 项 | 值 |
|---|---|
| 网络预检 | `ping -c 1 -W 3 api.bilibili.com` → 1 received, 0% loss（a.w.bilicdn1.com 221.15.71.65，03:26 CST）；E2E step_00 `network_reachability` PASS |
| 工具链 selftest | `run_round.py --selftest` → **SELFTEST: 429/429 通过**（exit=0）；`run_round.py --list` → **共 21 步（00–20）**；`pngstat.py --selftest` → **SELFTEST: 12/12 通过**（exit=0） |
| 单测 | `./gradlew :app:processDebugResources :app:cleanTestDebugUnitTest :app:testDebugUnitTest --offline --no-build-cache --rerun-tasks` → **BUILD SUCCESSFUL in 6s**（22 actionable tasks: 22 executed；03:27:13→03:27:20 CST）；**tests=887 failures=0 errors=0 skipped=0**（63 个 XML） |
| 发布构建 | `./gradlew :app:assembleRelease --offline` → **BUILD SUCCESSFUL in 6s**（44 actionable tasks: 8 executed, 36 up-to-date；03:27:23→03:27:30 CST） |
| APK | `app/build/outputs/apk/release/app-release.apk`，**7,847,065 B**，sha256 **`1e526fc70ea0a39ca1c78ab2a58a6b5fee48b6f675384da713306e4772f01e33`**；轮内 step_00 `build_clean` PASS，`evidence/app-base.apk` 留档，设备 `base.apk` sha256 与本地一致 |
| 覆盖安装 | `ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556 install -r app/build/outputs/apk/release/app-release.apk` → `Performing Streamed Install / Success`（INSTALL_EXIT=0，03:27:37 CST；未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER） |
| 登录态保留 | `bilitv_auth.xml` 中 `name="uname"` 值为 `lsCoco`：安装前计数 1、安装后计数 1、终态计数 1（仅校验 uname 键与计数，未输出 token/SESSDATA/cookie，见 `evidence/00-pre-install-login.txt` / `00-post-install-login.txt` / `00-final-state.txt`）；`firstInstallTime=2026-12-18 04:02:31` 安装前后不变；`lastUpdateTime` 由 `2026-12-22 19:13:30`（round-019 安装）更新为 `2026-12-22 19:27:37`（设备本地时区 UTC） |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25）；`build_clean` PASS；通道 logcat/dropbox/media_metrics/screencap/uiautomator 全部 OK |

构建与单测原始输出摘要见 `evidence/build-and-tests.txt`。

## 2. E2E 执行命令与耗时

```bash
ANDROID_ADB_SERVER_PORT=5041 python3 tools/emulator-e2e/run_round.py \
  --serial emulator-5556 --out docs/e2e/rounds/round-020 \
  --baseline docs/e2e/rounds/round-019/summary.json \
  --known-defects docs/e2e/rounds/round-019/defects.json
```

- 开始：`2026-12-23T03:27:42`（summary `started_at`）；结束：`2026-12-23T03:36:41`；墙钟 **539s**；进程退出码 **0**（`overall=UNVERIFIED`，因 2 步数据态 UNVERIFIED，无 FAIL）。
- 前置：设备 `adb shell id` 为 `uid=0(root)`（无需 `adb root`）；运行前确认无其它 `run_round` 进程；`docs/e2e/rounds/round-020` 在 E2E 启动时不存在
  （`run_round.py` 对非空 `--out` 拒绝防混轮，安装证据先写于 `/tmp` 再恢复至 `evidence/`，时间戳为安装时实测值）。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`asserts/`、`dumps/`、`screenshots/`、`logs/`、`evidence/`。

## 3. 21 步结果

| 步 | 名称 | 判定 | 断言 P/F/U | 耗时 | 备注 |
|---|---|---|---|---|---|
| 00 | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | **PASS** | 11/0/0 | 12s | `network_reachability` PASS；build_clean PASS，sha256=1e526fc7… |
| 01 | 首页默认页（推荐） | PASS | 4/0/0 | 11s | 首页 tab 锚点命中 |
| 02 | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 12s | pixel_diff 命中 |
| 03 | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6s | 气泡行（服务端数据驱动）无「历史/收藏」气泡——入口不存在≠入口坏，dump 已留档（与 round-019 一致） |
| 04 | 气泡「个人中心」→MineActivity 个人中心页 | PASS | 11/0/0 | 18s | setting grid 全渲染；activity MineActivity → BACK 回 MainActivity |
| 05 | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 21s | HistoryActivity，rail 命中 |
| 06 | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 32s | 收藏模式选中，计数可见 |
| 07 | 搜索页初始态 | UNVERIFIED | 6/0/1 | 15s | `deep_text:搜索页动态区:猜你想搜` **UNVERIFIED**（动态内容缺失，数据驱动区块不判 FAIL）；其余 6 条 PASS，dump 已留档 |
| 08 | 搜索关键词结果 | PASS | 5/0/0 | 26s | 关键词上屏，结果视觉变化 |
| 09 | 分区管理页（只读） | PASS | 4/0/0 | 23s | 分类行命中 |
| 10 | 直播广场页 | PASS | 4/0/0 | 9s | 直启 LiveSquareActivity |
| 11 | 直播广场→直播间播放 | PASS | 4/0/0 | 62s | `playback_screens` / `playback_metrics:直播解码会话` PASS |
| 12 | VOD 播放（首页首卡） | PASS | 5/0/0 | 61s | `playback_screens` 两帧均 PASS；`playback_metrics:VOD解码会话` PASS；`content_type_vod_form` PASS |
| 13 | 播放器控制条唤出 | PASS | 4/0/0 | 35s | 菜单命中，VOD 形态 |
| 14 | 播放器设置面板 | PASS | 4/0/0 | 40s | 设置面板官方 5 行全命中 |
| 15 | 关于页 | PASS | 5/0/0 | 19s | 经 MineActivity setting grid 关于项进入 AboutActivity；`about_anchors` 全命中 |
| 16 | 用户协议页 | PASS | 5/0/0 | 21s | 经 About 页用户协议进入 LegalTextActivity；`legal_anchors` 全命中 |
| 17 | 首页两段 BACK（go2Top→退出确认弹窗） | PASS | 7/0/0 | 23s | 两段 BACK 全部断言 PASS |
| 18 | 登录页三模式（扫码/手机号/账号密码） | PASS | 8/0/0 | 16s | 直启 LoginActivity，只切模式不登录；三面板全 PASS；末尾 BACK 回首页 |
| 19 | 个人中心 Phase 2 四入口（网络诊断/帮助与反馈/协议&隐私保护/扫码投屏） | **PASS** | 10/0/0 | 45s | 四入口依次进入 NetDiagnosis/HelpFeedback/ScrollableWebView/WebViewActivity 并 BACK 回首页；`no_new_crash` PASS |
| 20 | 通知中心直启页面（code14 仅页面级） | **PASS** | 6/0/0 | 18s | 直启 NotificationCenterActivity，标题+Tab 齐备、列表容器在场、DPAD_RIGHT 切「预约提醒」选中，BACK 回首页 |

## 4. 与 Round-019 对比

| 维度 | Round-019 | Round-020 | 变化 |
|---|---|---|---|
| 步骤 | PASS 19 / FAIL 0 / UNVERIFIED 2（21 步） | **PASS 19 / FAIL 0 / UNVERIFIED 2（21 步）** | 逐项一致 |
| 断言 | P120 / F0 / U2（122 条） | **P120 / F0 / U2（122 条）** | 不变 |
| overall / exit_code | UNVERIFIED / 0 | **UNVERIFIED / 0** | 一致 |
| defects.json / NEW_DEFECTS | 0 个 | **0 个** | 一致 |
| 工具 selftest | run_round 429/429、pngstat 12/12 | **run_round 429/429、pngstat 12/12** | 一致（工具未改） |
| 单测 | 885/0/0/0 | **887/0/0/0** | +2（Mine 登录态谓词小修新增用例） |
| step 00 | PASS（11/0/0，12s） | **PASS（11/0/0，12s）** | build_clean 新 sha256=1e526fc7… |
| step 03 / 07 | UNVERIFIED（数据态） | UNVERIFIED（数据态） | 一致 |
| step 04 MineActivity | PASS（P11/F0/U0） | **PASS（P11/F0/U0）** | 保持 |
| step 19 / 20 | PASS（P10 / P6） | **PASS（P10 / P6）** | 保持 |
| APK | 7,846,816 B / `b8cbebf9cca4…` | **7,847,065 B / `1e526fc70ea0…`** | 最终登录态谓词小修构建 |
| E2E 耗时 | 547s | **539s** | -8s（噪声级） |
| 新增核查 | SettingActivity 完整补充实测 | **轻量补充核验** | 进入路径/四 tab/隐私加载/已登录 switch_account no-op 复核；完整四 tab 引用 round-019 |

## 5. 缺陷与 UNVERIFIED 说明

- **FAIL：0。NEW_DEFECT：0。** `defects.json` 为空数组，`defects.md` 无 App 缺陷、无工具/环境问题。
- **UNVERIFIED（2 步，数据态，非缺陷）**：
  - step 03：当前气泡行（服务端数据驱动）无「历史/收藏」气泡，`bubble_histfav_entry` UNVERIFIED（「入口不存在≠入口坏」），dump 已留档。
  - step 07：动态区「猜你想搜」全部缺失（数据驱动区块，接口/数据态可能不含），`deep_text:搜索页动态区:猜你想搜` UNVERIFIED；其余 6 条断言 PASS，dump 与截图已留档。
- 未重试掩盖任何 FAIL/UNVERIFIED；E2E 内置重试/补拍均按工具判据执行，原始产物保留在 `screenshots/`、`dumps/`、`asserts/`。

## 6. 轻量补充核验（E2E 21 步之后，2026-12-23 03:36→03:37 CST）

明细见 `evidence/smoke-supplement.md`，dump 在 `evidence/smoke-supplement-dumps/`（01–06）、
截图在 `evidence/smoke-supplement-shots/`（03/04/06）。

- 进入：MineActivity 下滚至 setting grid 后 **tap「设置」节点中心 (212,364)，等 2s，前台断言通过**
  `SettingActivity`；左栏四 tab 实际文案 **播放设置 / 隐私设置 / 高级设置 / 分区管理** 齐备。
  播放设置默认 pane 只读核对：在线人数显示 **开启 `selected=true`**；清晰度 **720P 高清 `selected=true`**。
- **隐私设置**：tap 左栏「隐私设置」中心 (232,266) 等 3s 仍 SettingActivity，列表成功加载，
  无加载中/空/错误态——「同步历史记录」「展示收藏记录」均 **开启 `selected=true`**，说明文案在场；
  无崩溃，只读未改。
- **已登录态 switch_account**：BACK 回 Mine → DPAD_UP ×6 回顶部 → tap「账号管理」中心 (256,204)
  等 2s，前台仍 MineActivity、未跳 LoginActivity，no-op 属实（未触发退出/登出）。
- 终态：BACK 回 `MainActivity`，`uname_count=1 / uname_value=lsCoco`；补充前后
  `logcat -b crash` / dropbox 目标包计数均为 0；E2E 21 条 `no_new_crash` 全部 PASS（0→0）。
- SettingActivity 完整补充实测（播放/隐私/高级关闭确认对话框/分区管理进入
  RegionManageActivity）已在 round-019 完成，见 `../round-019/evidence/setting-supplement.md`；
  本轮代码仅登录态谓词/测试差异，故本轮只做上述轻量复核，不重复完整四 tab 流程。

## 7. 设备终态

- 2026-12-23 03:37:45 CST（见 `evidence/00-final-state.txt`）：前台 `com.wintersold1er.bilitv/.MainActivity`；`uid=0(root)`。
- `uname_count=1`、`uname_value=lsCoco`；`firstInstallTime=2026-12-18 04:02:31` 不变；`lastUpdateTime=2026-12-22 19:27:37`；versionName=`0.10.0-beta`，versionCode=`10010`；设备 `base.apk` sha256 与本地一致（`1e526fc70ea0…`）。
- E2E 全程 21 条 `no_new_crash` 全部 PASS（0→0）；补充核验后 `logcat -b crash` / dropbox 目标包计数均为 0。
- 本轮未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER(26)，未 `adb kill-server`。
