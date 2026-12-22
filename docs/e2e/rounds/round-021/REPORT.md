# Round-021 模拟器全功能 E2E 回归报告（新增 step21 setting-pages + PlayerLabActivity）

> 结论：**22 步全量执行完成，exit_code=0（`overall=UNVERIFIED`，仅 2 步数据态 UNVERIFIED）**。步骤 **PASS 20 / FAIL 0 / UNVERIFIED 2**；
> 断言合计 **P130 / F0 / U2**（共 132 条）；`defects.json` **0 个缺陷**（App 缺陷 0、工具/环境问题 0，`NEW_DEFECT` 0）。
> 新增 **step21 setting-pages PASS（P10/F0/U0）**：四 tab 齐备、默认播放 pane、隐私终态 list、
> 高级关闭确认对话框 + 保持现状、分区管理跳转并返回。**PlayerLab（play_lab code6）补充实测全部与预期一致**
> （进入/默认自动/tap 切开启/BACK 脏检查/重新设置留页/恢复默认/BACK 直回 MineActivity，见 §6）。
> 单测新鲜重跑 **907/0/0/0**（较 round-020 的 887 增长 +20），APK sha256 由 `1e526fc7…` 变为 **`64a6abb6…`**。
> 本轮未修改任何应用代码、测试或 E2E 工具链，未 `git commit/push`；未改 round-020 既有文件；无 FAIL 可掩盖，
> UNVERIFIED 按工具原始结果保留。

## 1. 构建、测试与部署

| 项 | 值 |
|---|---|
| 网络预检 | `ping -c 1 -W 3 api.bilibili.com` → 1 received, 0% loss（a.w.bilicdn1.com 112.83.140.14，04:12:41 CST）；E2E step_00 `network_reachability` PASS |
| 工具链 selftest | `run_round.py --selftest` → **SELFTEST: 443/443 通过**（exit=0）；`run_round.py --list` → **共 22 步（00–21）**；`pngstat.py --selftest` → **SELFTEST: 12/12 通过**（exit=0） |
| 单测 | `./gradlew :app:processDebugResources :app:cleanTestDebugUnitTest :app:testDebugUnitTest --offline --no-build-cache --rerun-tasks` → **BUILD SUCCESSFUL in 7s**（22 actionable tasks: 22 executed；04:13:14→04:13:21 CST）；**tests=907 failures=0 errors=0 skipped=0**（64 个 XML） |
| 发布构建 | `./gradlew :app:assembleRelease --offline` → **BUILD SUCCESSFUL in 10s**（44 actionable tasks: 19 executed, 1 from cache, 24 up-to-date；04:13:24→04:13:35 CST） |
| APK | `app/build/outputs/apk/release/app-release.apk`，**7,857,671 B**，sha256 **`64a6abb64df86444085e98819cd6cc995157a686ce643ee2a53d85820cf8d634`**；轮内 step_00 `build_clean` PASS，`evidence/app-base.apk` 留档，设备 `base.apk` sha256 与本地一致 |
| 覆盖安装 | `ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556 install -r app/build/outputs/apk/release/app-release.apk` → `Performing Streamed Install / Success`（INSTALL_EXIT=0，04:13:55→04:13:56 CST；未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER） |
| 登录态保留 | `bilitv_auth.xml` 中 `name="uname"` 值为 `lsCoco`：安装前计数 1、安装后计数 1、终态计数 1（仅校验 uname 键与计数，未输出 token/SESSDATA/cookie，见 `evidence/00-pre-install-login.txt` / `00-post-install-login.txt` / `00-final-state.txt`）；`firstInstallTime=2026-12-18 04:02:31` 安装前后不变；`lastUpdateTime` 由 `2026-12-22 19:27:37`（round-020 安装）更新为 `2026-12-22 20:13:56`（设备本地时区 UTC） |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25）；`build_clean` PASS；通道 logcat/dropbox/media_metrics/screencap/uiautomator 全部 OK |

构建与单测原始输出摘要见 `evidence/build-and-tests.txt`。

## 2. E2E 执行命令与耗时

```bash
ANDROID_ADB_SERVER_PORT=5041 python3 tools/emulator-e2e/run_round.py \
  --serial emulator-5556 --out docs/e2e/rounds/round-021 \
  --baseline docs/e2e/rounds/round-020/summary.json \
  --known-defects docs/e2e/rounds/round-020/defects.json
```

- 开始：`2026-12-23T04:14:00`（summary `started_at`）；结束：`2026-12-23T04:23:32`；墙钟 **572s**；进程退出码 **0**（`overall=UNVERIFIED`，因 2 步数据态 UNVERIFIED，无 FAIL）。
- 前置：设备 `adb shell id` 为 `uid=0(root)`（无需 `adb root`）；运行前确认无其它 `run_round` 进程；`docs/e2e/rounds/round-021` 在 E2E 启动时不存在
  （`run_round.py` 对非空 `--out` 拒绝防混轮，安装证据先写于 `/tmp` 再恢复至 `evidence/`，时间戳为安装时实测值）。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`asserts/`、`dumps/`、`screenshots/`、`logs/`、`evidence/`。

## 3. 22 步结果

| 步 | 名称 | 判定 | 断言 P/F/U | 耗时 | 备注 |
|---|---|---|---|---|---|
| 00 | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | **PASS** | 11/0/0 | 13s | `network_reachability` PASS；build_clean PASS，sha256=64a6abb6… |
| 01 | 首页默认页（推荐） | PASS | 4/0/0 | 11s | 首页 tab 锚点命中 |
| 02 | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 12s | pixel_diff 命中 |
| 03 | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6s | 气泡行（服务端数据驱动）无「历史/收藏」气泡——入口不存在≠入口坏，dump 已留档（与 round-020 一致） |
| 04 | 气泡「个人中心」→MineActivity 个人中心页 | PASS | 11/0/0 | 18s | setting grid 全渲染；activity MineActivity → BACK 回 MainActivity |
| 05 | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 21s | HistoryActivity，rail 命中 |
| 06 | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 32s | 收藏模式选中，计数可见 |
| 07 | 搜索页初始态 | UNVERIFIED | 6/0/1 | 16s | `deep_text:搜索页动态区:猜你想搜` **UNVERIFIED**（动态内容缺失，数据驱动区块不判 FAIL）；其余 6 条断言 PASS，dump 已留档 |
| 08 | 搜索关键词结果 | PASS | 5/0/0 | 27s | 关键词上屏，结果视觉变化 |
| 09 | 分区管理页（只读） | PASS | 4/0/0 | 23s | 分类行命中 |
| 10 | 直播广场页 | PASS | 4/0/0 | 9s | 直启 LiveSquareActivity |
| 11 | 直播广场→直播间播放 | PASS | 4/0/0 | 53s | `playback_screens` / `playback_metrics:直播解码会话` PASS |
| 12 | VOD 播放（首页首卡） | PASS | 5/0/0 | 63s | `playback_screens` 首帧瞬态空帧补拍 1 轮恢复 PASS；`playback_metrics:VOD解码会话` PASS |
| 13 | 播放器控制条唤出 | PASS | 4/0/0 | 34s | 菜单命中，VOD 形态 |
| 14 | 播放器设置面板 | PASS | 4/0/0 | 43s | 设置面板官方 5 行全命中 |
| 15 | 关于页 | PASS | 5/0/0 | 19s | 经 MineActivity setting grid 关于项进入 AboutActivity；`about_anchors` 全命中 |
| 16 | 用户协议页 | PASS | 5/0/0 | 21s | 经 About 页用户协议进入 LegalTextActivity；`legal_anchors` 全命中 |
| 17 | 首页两段 BACK（go2Top→退出确认弹窗） | PASS | 7/0/0 | 23s | 两段 BACK 全部断言 PASS |
| 18 | 登录页三模式（扫码/手机号/账号密码） | PASS | 8/0/0 | 16s | 直启 LoginActivity，只切模式不登录；三面板全 PASS；末尾 BACK 回首页 |
| 19 | 个人中心 Phase 2 四入口（网络诊断/帮助与反馈/协议&隐私保护/扫码投屏） | **PASS** | 10/0/0 | 45s | 四入口依次进入 NetDiagnosis/HelpFeedback/ScrollableWebView/WebViewActivity 并 BACK 回首页；`no_new_crash` PASS |
| 20 | 通知中心直启页面（code14 仅页面级） | **PASS** | 6/0/0 | 18s | 直启 NotificationCenterActivity，标题+Tab 齐备、列表容器在场、DPAD_RIGHT 切「预约提醒」选中，BACK 回首页 |
| 21 | **设置页四 tab（播放/隐私/高级/分区管理）** | **PASS** | **10/0/0** | **37s** | **新增**：`setting_tabs` 四 tab 齐备；`setting_play_default` 默认播放 pane（清晰度+在线人数显示）；`setting_privacy_state` 隐私 pane 终态 list（同步历史记录/展示收藏记录）；`setting_advanced_label` + `setting_advanced_dialog`（alertTitle「关闭个性化内容推荐」+「保持现状」/「关闭」）+ `setting_advanced_keep`（保持现状后对话框消失且「开启」chip selected=true）；`setting_category_nav` 分区管理 → RegionManageActivity + `setting_category_back` BACK 回 SettingActivity；末尾 BACK 回首页 |

## 4. 与 Round-020 对比

| 维度 | Round-020 | Round-021 | 变化 |
|---|---|---|---|
| 步骤 | PASS 19 / FAIL 0 / UNVERIFIED 2（21 步） | **PASS 20 / FAIL 0 / UNVERIFIED 2（22 步）** | **+1 步 step21 setting-pages PASS** |
| 断言 | P120 / F0 / U2（122 条） | **P130 / F0 / U2（132 条）** | +10（step21 新增断言全部 PASS） |
| overall / exit_code | UNVERIFIED / 0 | **UNVERIFIED / 0** | 一致 |
| defects.json / NEW_DEFECTS | 0 个 | **0 个** | 一致 |
| 工具 selftest | run_round 429/429、pngstat 12/12 | **run_round 443/443、pngstat 12/12** | +14（step21 断言用例） |
| 单测 | 887/0/0/0 | **907/0/0/0** | +20（PlayerLab 等新增用例） |
| step 00 | PASS（11/0/0，12s） | **PASS（11/0/0，13s）** | build_clean 新 sha256=64a6abb6… |
| step 03 / 07 | UNVERIFIED（数据态） | UNVERIFIED（数据态） | 一致 |
| step 19 / 20 | PASS（P10 / P6） | **PASS（P10 / P6）** | 保持 |
| 新增 step 21 | — | **PASS（P10/F0/U0，37s）** | 四 tab/默认播放/隐私终态/高级确认框/分区跳转全 PASS |
| PlayerLab（code6） | 未实现 | **实现 + 补充实测全通过** | 进入/默认自动/tap 开启/BACK 脏检查/重新设置留页/恢复默认/BACK 直回 Mine |
| APK | 7,847,065 B / `1e526fc70ea0…` | **7,857,671 B / `64a6abb64df8…`** | PlayerLab 实现构建 |
| E2E 耗时 | 539s | **572s** | +33s（step21 新增 37s，噪声级） |

## 5. 缺陷与 UNVERIFIED 说明

- **FAIL：0。NEW_DEFECT：0。** `defects.json` 为空数组，`defects.md` 无 App 缺陷、无工具/环境问题。
- **UNVERIFIED（2 步，数据态，非缺陷）**：
  - step 03：当前气泡行（服务端数据驱动）无「历史/收藏」气泡，`bubble_histfav_entry` UNVERIFIED（「入口不存在≠入口坏」），dump 已留档。
  - step 07：动态区「猜你想搜」全部缺失（数据驱动区块，接口/数据态可能不含），`deep_text:搜索页动态区:猜你想搜` UNVERIFIED；其余 6 条断言 PASS，dump 与截图已留档。
- step 12 `playback_screens` 首帧瞬态空帧经工具内置补拍 1 轮恢复 PASS（playing 态单帧 uniform/黑，补拍后非黑），非 FAIL、非重试掩盖。
- 未重试掩盖任何 FAIL/UNVERIFIED；E2E 内置重试/补拍均按工具判据执行，原始产物保留在 `screenshots/`、`dumps/`、`asserts/`。

## 6. PlayerLab 补充实测（E2E 22 步之后，2026-12-23 04:24→04:25 CST）

明细见 `evidence/playerlab-supplement.md`，dump 在 `evidence/playerlab-dumps/`（01–08）、
截图在 `evidence/playerlab-shots/`（03–08）。全部与预期一致：

- **进入**：MineActivity DPAD_DOWN 滚动 3 次后 setting grid 出现 code6 行「播放实验室」（bounds=[147,492][277,530]），
  tap 中心 (212,511) → 前台 `PlayerLabActivity`；标题「播放实验室」+ 说明文案在场；
  倍速行「自动」`selected=true focused=true`、4K 行「自动」`selected=true`、「恢复默认配置」在场；进入前 prefs 无 lab 键。
- **切换**：tap 倍速「开启」chip 中心 (192,320) → **tap 生效**（无需 DPAD 兜底），「开启」`selected=true`，prefs `lab_speed=1`。
- **BACK 脏检查**：BACK → 仍在 PlayerLabActivity，AlertDialog「提示」+「重新设置」/「确定」在场。
- **重新设置**：tap「重新设置」→ 对话框消失、仍在 PlayerLabActivity、倍速仍「开启」（prefs 保持 `lab_speed=1`）。
- **恢复默认**：tap「恢复默认配置」→ 两行回到「自动」，prefs `lab_speed=-1`/`lab_4k=-1`/`lab_interaction=0`。
- **BACK 直回**：再 BACK → 直接回 MineActivity（与进入快照一致，未弹框）；Mine 再 BACK → `MainActivity`；
  `uname_count=1 / uname_value=lsCoco`；`logcat -b crash` / dropbox 目标包计数均为 0。

## 7. 设备终态

- 2026-12-23 04:25 CST（见 `evidence/00-final-state.txt`）：前台 `com.wintersold1er.bilitv/.MainActivity`；`uid=0(root)`。
- `uname_count=1`、`uname_value=lsCoco`；`firstInstallTime=2026-12-18 04:02:31` 不变；`lastUpdateTime=2026-12-22 20:13:56`；versionName=`0.10.0-beta`，versionCode=`10010`；设备 `base.apk` sha256 与本地一致（`64a6abb6…`）。
- E2E 全程 22 条 `no_new_crash` 全部 PASS（0→0）；PlayerLab 补充实测后 `logcat -b crash` / dropbox 目标包计数均为 0。
- 本轮未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER(26)，未 `adb kill-server`。
