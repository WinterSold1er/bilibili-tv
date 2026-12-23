# Round-029 模拟器全功能 E2E 回归报告（26 步：新增 step25 Mine Cookie 数据）

> 结论：**26 步全量执行完成，exit_code=0（`overall=UNVERIFIED`，仅 2 步数据态 UNVERIFIED）**。步骤 **PASS 24 / FAIL 0 / UNVERIFIED 2**；
> 断言合计 **P158 / F0 / U2**（共 160 条）；E2E `defects.json` **0 个缺陷**（App 缺陷 0、工具/环境问题 0，`NEW_DEFECT` 0）。
> step 03/07 数据态 UNVERIFIED 与 round-028 一致；**step 19/20/21/22/23/24 全部保持 PASS**；
> **新增 step25 `mine-cookie-data` PASS（P8/F0/U0，20s）**：info_bar（UID 9261535）、vip_bar、
> `container_watch_later` 屏内可见 → 点击进 WatchLaterActivity list 态 → BACK 回 Mine，
> 版本副文案 `tv_prompt='已是最新版本'`，`no_new_crash` PASS。
> 本轮回归对象为未提交改动：E2E 工具新增 step25 `mine-cookie-data`（26 步，selftest 489/489）、
> `MinePageTest` 语句补强（944 测试不变，仅测试代码）；app 生产代码自 round-028 未改。
> 单测新鲜重跑 **944/0/0/0**（与 round-028 一致）；APK sha256 由 round-028 的
> `6e750a3a…` 变为 **`6640d5aa…`**（+3 B，构建元数据层面差异）。
> 本轮未修改任何应用代码、测试或 E2E 工具链，未 `git commit/push`；未改 round-028 既有文件；
> E2E FAIL 无可掩盖（本轮无 FAIL），UNVERIFIED 按原始结果保留，未重试掩盖。

## 1. 构建、测试与部署

| 项 | 值 |
|---|---|
| 网络预检 | `ping -c 1 -W 3 api.bilibili.com` → 1 received, 0% loss（a.w.bilicdn1.com 221.15.71.67，0.209ms，07:56 CST）；E2E step_00 `network_reachability` PASS |
| 工具链 selftest | `run_round.py --selftest` → **SELFTEST: 489/489 通过**（exit=0）；`run_round.py --list` → **共 26 步（00–25）**；`pngstat.py --selftest` → **SELFTEST: 12/12 通过**（exit=0） |
| 单测 | `./gradlew :app:processDebugResources :app:cleanTestDebugUnitTest :app:testDebugUnitTest --offline --no-build-cache --rerun-tasks` → **BUILD SUCCESSFUL in 6s**（22 actionable tasks: 22 executed；07:57:14→07:57:21 CST）；**tests=944 failures=0 errors=0 skipped=0**（65 个 XML） |
| 发布构建 | `./gradlew :app:assembleRelease --offline` → **BUILD SUCCESSFUL in 1s**（44 actionable tasks: 4 executed, 1 from cache, 39 up-to-date；07:57:31→07:57:32 CST） |
| APK | `app/build/outputs/apk/release/app-release.apk`，**7,874,556 B**，sha256 **`6640d5aa2641aceddf13c7f4352c5e6a44411836eeee241b34fcaecd82d86142`**；与 round-028 的 `6e750a3a…`（7,874,553 B）不同（+3 B）：app 生产代码自 round-028 未改，差异属构建元数据层面，未逐条目比对；轮内 step_00 `build_clean` PASS（sha256=6640d5aa…），`evidence/app-base.apk` 留档，设备 `base.apk` sha256 与本地一致 |
| 覆盖安装 | `ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556 install -r app/build/outputs/apk/release/app-release.apk` → `Performing Streamed Install / Success`（INSTALL_EXIT=0，07:57:50 CST；未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER） |
| 登录态保留 | `bilitv_auth.xml` 中 `name="uname"` 值为 `lsCoco`：安装前计数 1、安装后计数 1、E2E 后终态计数 1（仅校验 uname 键与计数，未输出 token/SESSDATA/cookie，见 `evidence/00-pre-install-login.txt` / `00-post-install-login.txt` / `00-final-state.txt`）；`firstInstallTime=2026-12-18 04:02:31` 安装前后不变；`lastUpdateTime` 由 `2026-12-22 23:30:37` 更新为 `2026-12-22 23:57:50`（设备本地时区 UTC） |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25）；`build_clean` PASS；通道 logcat/dropbox/media_metrics/screencap/uiautomator 全部 OK；dropbox 基线 N=3 |

构建与单测原始输出摘要见 `evidence/build-and-tests.txt`。

## 2. E2E 执行命令与耗时

```bash
ANDROID_ADB_SERVER_PORT=5041 python3 tools/emulator-e2e/run_round.py \
  --serial emulator-5556 --out docs/e2e/rounds/round-029 \
  --baseline docs/e2e/rounds/round-028/summary.json \
  --known-defects docs/e2e/rounds/round-028/defects.json
```

- 开始：`2026-12-23T07:57:58`（summary `started_at`）；结束：`2026-12-23T08:09:14`；墙钟 **676s**；进程退出码 **0**（`overall=UNVERIFIED`，因 2 步数据态 UNVERIFIED，无 FAIL）。
- 前置：设备 `adb shell id` 为 `uid=0(root)`（无需 `adb root`）；运行前确认无其它 `run_round` 进程；`docs/e2e/rounds/round-029` 在安装与 E2E 启动时均不存在
  （`run_round.py` 对非空 `--out` 拒绝防混轮，安装证据先写于 `/tmp/round029-precheck/` 再归档至 `evidence/`，时间戳为安装时实测值）。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`asserts/`、`dumps/`、`screenshots/`、`logs/`、`evidence/`。

## 3. 26 步结果

| 步 | 名称 | 判定 | 断言 P/F/U | 耗时 | 备注 |
|---|---|---|---|---|---|
| 00 | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | **PASS** | 11/0/0 | 12s | `network_reachability` PASS；`crash_baseline` N=3；build_clean PASS，sha256=6640d5aa… |
| 01 | 首页默认页（推荐） | PASS | 4/0/0 | 11s | 首页 tab 锚点命中 |
| 02 | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 12s | pixel_diff 命中 |
| 03 | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6s | 气泡行（服务端数据驱动）无「历史/收藏」气泡——入口不存在≠入口坏，dump 已留档（与 round-028 一致） |
| 04 | 气泡「个人中心」→MineActivity 个人中心页 | PASS | 11/0/0 | 18s | Cookie 态 Mine 新布局下 setting grid 全渲染；activity MineActivity → BACK 回 MainActivity |
| 05 | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 21s | HistoryActivity，rail 命中 |
| 06 | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 32s | 收藏模式选中，计数可见 |
| 07 | 搜索页初始态 | UNVERIFIED | 6/0/1 | 15s | `deep_text:搜索页动态区:猜你想搜` **UNVERIFIED**（动态内容缺失，数据驱动区块不判 FAIL）；其余 6 条断言 PASS，dump 已留档（`大家都在搜` 命中） |
| 08 | 搜索关键词结果 | PASS | 5/0/0 | 26s | 关键词上屏，结果视觉变化 |
| 09 | 分区管理页（只读） | PASS | 4/0/0 | 23s | 分类行命中 |
| 10 | 直播广场页 | PASS | 4/0/0 | 9s | 直启 LiveSquareActivity |
| 11 | 直播广场→直播间播放 | PASS | 4/0/0 | 63s | `playback_screens` / `playback_metrics:直播解码会话` PASS |
| 12 | VOD 播放（首页首卡） | PASS | 5/0/0 | 64s | `playback_screens` / `playback_metrics:VOD解码会话` PASS |
| 13 | 播放器控制条唤出 | PASS | 4/0/0 | 35s | 菜单命中，VOD 形态 |
| 14 | 播放器设置面板 | PASS | 4/0/0 | 40s | 设置面板官方 5 行全命中 |
| 15 | 关于页 | PASS | 5/0/0 | 19s | 经 MineActivity setting grid 关于项进入 AboutActivity；`about_anchors` 全命中 |
| 16 | 用户协议页 | PASS | 5/0/0 | 21s | 经 About 页用户协议进入 LegalTextActivity；`legal_anchors` 全命中 |
| 17 | 首页两段 BACK（go2Top→退出确认弹窗） | PASS | 7/0/0 | 23s | 两段 BACK 全部断言 PASS |
| 18 | 登录页三模式（扫码/手机号/账号密码） | PASS | 8/0/0 | 16s | 直启 LoginActivity，只切模式不登录；三面板全 PASS；末尾 BACK 回首页 |
| 19 | 个人中心 Phase 2 四入口（网络诊断/帮助与反馈/协议&隐私保护/扫码投屏） | **PASS** | 10/0/0 | 45s | 四入口依次进入 NetDiagnosis/HelpFeedback/ScrollableWebView/WebViewActivity 并 BACK 回首页；`no_new_crash` PASS |
| 20 | 通知中心直启页面（code14 仅页面级） | **PASS** | 6/0/0 | 18s | 直启 NotificationCenterActivity，标题+Tab 齐备、列表容器在场、DPAD_RIGHT 切「预约提醒」选中，BACK 回首页 |
| 21 | 设置页四 tab（播放/隐私/高级/分区管理） | **PASS** | **10/0/0** | **37s** | `setting_tabs` 四 tab 齐备；`setting_play_default` 默认播放 pane；`setting_privacy_state` 隐私 pane 终态 list；`setting_advanced_dialog` + `setting_advanced_keep`；`setting_category_nav` 分区管理 → RegionManageActivity + `setting_category_back` BACK 回 SettingActivity；末尾 BACK 回首页 |
| 22 | **播放实验室页（code6：倍速/4K chip + 脏检查对话框 + 恢复默认）** | **PASS** | **10/0/0** | **35s** | `playerlab_open`/`playerlab_rows`/`playerlab_reset_initial`/`playerlab_toggle`/`playerlab_dirty_dialog`/`playerlab_dismissed`/`playerlab_reset`/`playerlab_reset_back`/`activity` 回 MainActivity/`no_new_crash`（3→3）全 PASS |
| 23 | **稍后再看页直启（WatchLaterActivity：标题 + 列表/空/错误终态）** | **PASS** | **4/0/0** | **6s** | `watchlater_open` 前台 WatchLaterActivity + `watch_later_title`「稍后再看」在场；`watchlater_state` 终态 kind=list：`card_root` + `tv_title` 在场；`watchlater_back` BACK 后 ≤3s 回 MainActivity；`no_new_crash`（3→3）PASS |
| 24 | **帮助与反馈 type1 快捷反馈 6 分类 + type3 联系客服面板** | **PASS** | **6/0/0** | **31s** | `helpfeedback_open` 经「帮助与反馈」入口达 HelpFeedbackActivity；`helpfeedback_tabs` 轮询命中 `help_tab_title`；`helpfeedback_type1` 6 分类全在场且宽>0、初始 doc 在场；`helpfeedback_type1_switch` 切「音画不同步」后 doc 已变化；`helpfeedback_type3`「扫码反馈问题」+ `help_kefu_qr` + 设备信息 4 行齐备（首屏折叠，swipe 上滚 1 次后屏内可见）；`no_new_crash`（3→3）PASS。截图 `screenshots/24-help-type1*.png`、`24-help-type3.png`，dump `24-help-*.xml` 已留档 |
| 25 | **Mine Cookie 登录态数据（info_bar/vip_bar/稍后再看容器→WatchLaterActivity）** | **PASS** | **8/0/0** | **20s** | `mine_cookie_info` info_bar 屏内 + `tv_uid='UID 9261535'`；`mine_cookie_vip` vip_bar 完全屏内（`vip_buy_btn_present=True`）；`mine_cookie_watchlater_container` bounds=(152, 366, 471, 551) 完全屏内；tap 后 ≤5s 达 WatchLaterActivity；`mine_cookie_watchlater_state` 终态 kind=list：`card_root` + `tv_title` 在场；BACK ≤3s 回 MineActivity；下滚复 dump `mine_cookie_upgrade_prompt` `tv_prompt='已是最新版本'`；`no_new_crash`（3→3）PASS。截图 `screenshots/25-mine-cookie-data.png`、`25-watchlater-from-mine.png`，dump `25-mine-cookie-poll.xml`、`25-watchlater-state.xml`、`25-mine-upgrade-scrolled.xml` 已留档 |

## 4. 与 Round-028 对比

| 维度 | Round-028 | Round-029 | 变化 |
|---|---|---|---|
| 步骤 | PASS 23 / FAIL 0 / UNVERIFIED 2（25 步） | **PASS 24 / FAIL 0 / UNVERIFIED 2（26 步）** | **+1 步（step25 PASS）** |
| 断言 | P150 / F0 / U2（152 条） | **P158 / F0 / U2（160 条）** | **+8（step25 新增 8 条全 PASS）** |
| overall / exit_code | UNVERIFIED / 0 | **UNVERIFIED / 0** | 一致 |
| defects.json / NEW_DEFECTS | 0 个 | **0 个** | 一致 |
| 工具 selftest | run_round 480/480、pngstat 12/12 | **run_round 489/489、pngstat 12/12** | **+9（step25 判据自测）** |
| 单测 | 944/0/0/0 | **944/0/0/0** | 一致（测试数不变，仅 MinePageTest 语句补强） |
| step 00 | PASS（11/0/0，13s） | **PASS（11/0/0，12s）** | build_clean 新 sha256=6640d5aa…；dropbox 基线仍 N=3 |
| step 03 / 07 | UNVERIFIED（数据态） | UNVERIFIED（数据态） | 一致 |
| step 04 | PASS（P11） | **PASS（P11）** | 保持 |
| step 19 / 20 / 21 / 22 | PASS（P10 / P6 / P10 / P10） | **PASS（P10 / P6 / P10 / P10）** | 保持 |
| step 23 watch-later-page | PASS（P4/F0/U0，6s） | **PASS（P4/F0/U0，6s）** | 保持 |
| step 24 help-feedback-panels | PASS（P6/F0/U0，31s） | **PASS（P6/F0/U0，31s）** | 保持 |
| step 25 mine-cookie-data | —（不存在） | **PASS（P8/F0/U0，20s）** | **新增，首跑 PASS** |
| APK | 7,874,553 B / `6e750a3a68c2…` | **7,874,556 B / `6640d5aa2641…`** | **+3 B**（生产代码未改，构建元数据层面） |
| E2E 耗时 | 646s | **676s** | +30s（新增 step25 20s + 各步自然波动） |
| dropbox data_app_crash | 3 | **3** | 基线不变；E2E 全程 26 条 no_new_crash PASS（3→3） |

## 5. 缺陷与 UNVERIFIED 说明

- **E2E 26 步：FAIL 0，NEW_DEFECT 0。** `defects.json` 为空数组（`defects: []`），`defects.md` 无 App 缺陷、无工具/环境问题。
  26 条 `no_new_crash` 全部 PASS（dropbox 3→3）。
- **UNVERIFIED（2 步，数据态，非缺陷）**：
  - step 03：当前气泡行（服务端数据驱动）无「历史/收藏」气泡，`bubble_histfav_entry` UNVERIFIED（「入口不存在≠入口坏」），dump 已留档。
  - step 07：动态区「猜你想搜」缺失（数据驱动区块，接口/数据态可能不含），`deep_text:搜索页动态区:猜你想搜` UNVERIFIED；其余 6 条断言 PASS，「大家都在搜」命中，dump 与截图已留档。
- 未重试掩盖任何 FAIL/UNVERIFIED；E2E 内置重试/补拍均按工具判据执行，原始产物保留在 `screenshots/`、`dumps/`、`asserts/`。
- **新增 step25 实测**：Cookie 登录态下 Mine 首屏 `info_bar`（`tv_uid='UID 9261535'`）、`vip_bar`
  （`vip_buy_btn`/`privilege_button` 结构在场）与 `container_watch_later`（bounds=(152, 366, 471, 551)）
  均屏内可见；点击容器 ≤5s 进入 `WatchLaterActivity`，终态 kind=list（`card_root` + `tv_title`）；
  BACK ≤3s 回 MineActivity；下滚后版本副文案 `tv_prompt='已是最新版本'`。与 round-028 的
  Mine 数据补证（`evidence/mine-data-supplement.md`）结论一致，本轮已固化为自动判据。

## 6. 设备终态

- 2026-12-23 08:09:33 CST（见 `evidence/00-final-state.txt`）：前台 `com.wintersold1er.bilitv/.MainActivity`；`uid=0(root)`。
- `uname` 计数 1、值 `lsCoco`；`firstInstallTime=2026-12-18 04:02:31` 不变；`lastUpdateTime=2026-12-22 23:57:50`；versionName=`0.10.0-beta`，versionCode=`10010`；设备 `base.apk` sha256 与本地一致（`6640d5aa…`）。
- E2E 全程 26 条 `no_new_crash` 全部 PASS（dropbox 3→3）。
- 本轮未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER(26)，未 `adb kill-server`。
