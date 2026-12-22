# Round-027 模拟器全功能 E2E 回归报告（25 步：UI 润色小改后回归）

> 结论：**25 步全量执行完成，exit_code=0（`overall=UNVERIFIED`，仅 2 步数据态 UNVERIFIED）**。步骤 **PASS 23 / FAIL 0 / UNVERIFIED 2**；
> 断言合计 **P150 / F0 / U2**（共 152 条）；E2E `defects.json` **0 个缺陷**（App 缺陷 0、工具/环境问题 0，`NEW_DEFECT` 0）。
> step 03/07 数据态 UNVERIFIED 与 round-026 一致；**step 19/20/21/22/23/24 全部保持 PASS**。
> 本轮回归对象为 worker-ui-polish 未提交小改：① HelpFeedback 分类新增 `bg_feedback_category`
> 选中/焦点 selector（粉色选中视觉）；② WatchLaterLogic.hasMore `page.num<=0` 边界守卫；
> ③ WatchLaterActivity loading 显示 `R.string.loading`；④ MineActivity 注释；测试新增 2。
> 单测新鲜重跑 **943/0/0/0**（round-026 的 941 +2，与自报一致）；APK sha256 由 round-026 的
> `91dbb202…` 变为 **`883d64b4…`**（+849 B，含本轮源码变更）。
> E2E 后轻量冒烟确认 HelpFeedback 6 分类非零宽、切换选中态转移、截图目视粉色选中背景（见 §5）。
> 本轮未修改任何应用代码、测试或 E2E 工具链，未 `git commit/push`；未改 round-026 既有文件；
> E2E FAIL 无可掩盖（本轮无 FAIL），UNVERIFIED 按原始结果保留。

## 1. 构建、测试与部署

| 项 | 值 |
|---|---|
| 网络预检 | `ping -c 1 -W 3 api.bilibili.com` → 1 received, 0% loss（a.w.bilicdn1.com 112.83.140.12，0.170ms，07:02 CST）；E2E step_00 `network_reachability` PASS |
| 工具链 selftest | `run_round.py --selftest` → **SELFTEST: 480/480 通过**（exit=0）；`run_round.py --list` → **共 25 步（00–24）**；`pngstat.py --selftest` → **SELFTEST: 12/12 通过**（exit=0） |
| 单测 | `./gradlew :app:processDebugResources :app:cleanTestDebugUnitTest :app:testDebugUnitTest --offline --no-build-cache --rerun-tasks` → **BUILD SUCCESSFUL in 6s**（22 actionable tasks: 22 executed；07:03:34→07:03:41 CST）；**tests=943 failures=0 errors=0 skipped=0**（65 个 XML） |
| 发布构建 | `./gradlew :app:assembleRelease` → **BUILD SUCCESSFUL in 37s**（44 actionable tasks: 16 executed, 1 from cache, 27 up-to-date；07:03:43→07:04:21 CST） |
| APK | `app/build/outputs/apk/release/app-release.apk`，**7,874,442 B**，sha256 **`883d64b422a04f087da3e76f94d49d1771d205cf5e87830148ee471319cf6012`**；与 round-026 的 `91dbb202…` 不同（+849 B）：本轮含 worker-ui-polish 未提交源码变更（新增 `bg_feedback_category.xml` drawable 及 HelpFeedback/WatchLater/Mine 相关代码与测试），未逐条目比对；轮内 step_00 `build_clean` PASS（sha256=883d64b4…），`evidence/app-base.apk` 留档，设备 `base.apk` sha256 与本地一致 |
| 覆盖安装 | `ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556 install -r app/build/outputs/apk/release/app-release.apk` → `Performing Streamed Install / Success`（INSTALL_EXIT=0，07:04:37→07:04:38 CST；未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER） |
| 登录态保留 | `bilitv_auth.xml` 中 `name="uname"` 值为 `lsCoco`：安装前计数 1、安装后计数 1、终态计数 1（仅校验 uname 键与计数，未输出 token/SESSDATA/cookie，见 `evidence/00-pre-install-login.txt` / `00-post-install-login.txt` / `00-final-state.txt`）；`firstInstallTime=2026-12-18 04:02:31` 安装前后不变；`lastUpdateTime` 由 `2026-12-22 22:39:46` 更新为 `2026-12-22 23:04:37`（设备本地时区 UTC） |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25）；`build_clean` PASS；通道 logcat/dropbox/media_metrics/screencap/uiautomator 全部 OK；dropbox 基线 N=2 |

构建与单测原始输出摘要见 `evidence/build-and-tests.txt`。

## 2. E2E 执行命令与耗时

```bash
ANDROID_ADB_SERVER_PORT=5041 python3 tools/emulator-e2e/run_round.py \
  --serial emulator-5556 --out docs/e2e/rounds/round-027 \
  --baseline docs/e2e/rounds/round-026/summary.json \
  --known-defects docs/e2e/rounds/round-026/defects.json
```

- 开始：`2026-12-23T07:04:42`（summary `started_at`）；结束：`2026-12-23T07:15:19`；墙钟 **637s**；进程退出码 **0**（`overall=UNVERIFIED`，因 2 步数据态 UNVERIFIED，无 FAIL）。
- 前置：设备 `adb shell id` 为 `uid=0(root)`（无需 `adb root`）；运行前确认无其它 `run_round` 进程；`docs/e2e/rounds/round-027` 在安装与 E2E 启动时均不存在
  （`run_round.py` 对非空 `--out` 拒绝防混轮，安装证据先写于 `/tmp/round027-precheck/` 再归档至 `evidence/`，时间戳为安装时实测值）。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`asserts/`、`dumps/`、`screenshots/`、`logs/`、`evidence/`。

## 3. 25 步结果

| 步 | 名称 | 判定 | 断言 P/F/U | 耗时 | 备注 |
|---|---|---|---|---|---|
| 00 | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | **PASS** | 11/0/0 | 12s | `network_reachability` PASS；`crash_baseline` N=2；build_clean PASS，sha256=883d64b4… |
| 01 | 首页默认页（推荐） | PASS | 4/0/0 | 10s | 首页 tab 锚点命中 |
| 02 | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 12s | pixel_diff 命中 |
| 03 | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6s | 气泡行（服务端数据驱动）无「历史/收藏」气泡——入口不存在≠入口坏，dump 已留档（与 round-026 一致） |
| 04 | 气泡「个人中心」→MineActivity 个人中心页 | PASS | 11/0/0 | 18s | setting grid 全渲染；activity MineActivity → BACK 回 MainActivity |
| 05 | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 21s | HistoryActivity，rail 命中 |
| 06 | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 32s | 收藏模式选中，计数可见 |
| 07 | 搜索页初始态 | UNVERIFIED | 6/0/1 | 15s | `deep_text:搜索页动态区:猜你想搜` **UNVERIFIED**（动态内容缺失，数据驱动区块不判 FAIL）；其余 6 条断言 PASS，dump 已留档（`大家都在搜` 命中） |
| 08 | 搜索关键词结果 | PASS | 5/0/0 | 26s | 关键词上屏，结果视觉变化 |
| 09 | 分区管理页（只读） | PASS | 4/0/0 | 23s | 分类行命中 |
| 10 | 直播广场页 | PASS | 4/0/0 | 9s | 直启 LiveSquareActivity |
| 11 | 直播广场→直播间播放 | PASS | 4/0/0 | 53s | `playback_screens` / `playback_metrics:直播解码会话` PASS |
| 12 | VOD 播放（首页首卡） | PASS | 5/0/0 | 59s | `playback_screens` / `playback_metrics:VOD解码会话` PASS |
| 13 | 播放器控制条唤出 | PASS | 4/0/0 | 32s | 菜单命中，VOD 形态 |
| 14 | 播放器设置面板 | PASS | 4/0/0 | 41s | 设置面板官方 5 行全命中 |
| 15 | 关于页 | PASS | 5/0/0 | 19s | 经 MineActivity setting grid 关于项进入 AboutActivity；`about_anchors` 全命中 |
| 16 | 用户协议页 | PASS | 5/0/0 | 21s | 经 About 页用户协议进入 LegalTextActivity；`legal_anchors` 全命中 |
| 17 | 首页两段 BACK（go2Top→退出确认弹窗） | PASS | 7/0/0 | 23s | 两段 BACK 全部断言 PASS |
| 18 | 登录页三模式（扫码/手机号/账号密码） | PASS | 8/0/0 | 16s | 直启 LoginActivity，只切模式不登录；三面板全 PASS；末尾 BACK 回首页 |
| 19 | 个人中心 Phase 2 四入口（网络诊断/帮助与反馈/协议&隐私保护/扫码投屏） | **PASS** | 10/0/0 | 45s | 四入口依次进入 NetDiagnosis/HelpFeedback/ScrollableWebView/WebViewActivity 并 BACK 回首页；`no_new_crash` PASS |
| 20 | 通知中心直启页面（code14 仅页面级） | **PASS** | 6/0/0 | 18s | 直启 NotificationCenterActivity，标题+Tab 齐备、列表容器在场、DPAD_RIGHT 切「预约提醒」选中，BACK 回首页 |
| 21 | 设置页四 tab（播放/隐私/高级/分区管理） | **PASS** | **10/0/0** | **37s** | `setting_tabs` 四 tab 齐备；`setting_play_default` 默认播放 pane；`setting_privacy_state` 隐私 pane 终态 list；`setting_advanced_dialog` + `setting_advanced_keep`；`setting_category_nav` 分区管理 → RegionManageActivity + `setting_category_back` BACK 回 SettingActivity；末尾 BACK 回首页 |
| 22 | **播放实验室页（code6：倍速/4K chip + 脏检查对话框 + 恢复默认）** | **PASS** | **10/0/0** | **35s** | `playerlab_open`/`playerlab_rows`/`playerlab_reset_initial`/`playerlab_toggle`/`playerlab_dirty_dialog`/`playerlab_dismissed`/`playerlab_reset`/`playerlab_reset_back`/`activity` 回 MainActivity/`no_new_crash`（2→2）全 PASS |
| 23 | **稍后再看页直启（WatchLaterActivity：标题 + 列表/空/错误终态）** | **PASS** | **4/0/0** | **6s** | `watchlater_open` 前台 WatchLaterActivity + `watch_later_title`「稍后再看」在场；`watchlater_state` 终态 kind=list：`card_root` + `tv_title` 在场；`watchlater_back` BACK 后 ≤3s 回 MainActivity；`no_new_crash`（2→2）PASS |
| 24 | **帮助与反馈 type1 快捷反馈 6 分类 + type3 联系客服面板** | **PASS** | **6/0/0** | **31s** | `helpfeedback_open` 经「帮助与反馈」入口达 HelpFeedbackActivity；`helpfeedback_tabs` 轮询命中 `help_tab_title`；`helpfeedback_type1` 6 分类全在场且宽>0、初始 doc 在场；`helpfeedback_type1_switch` 切「音画不同步」后 doc 已变化；`helpfeedback_type3`「扫码反馈问题」+ `help_kefu_qr` + 设备信息 4 行齐备（首屏折叠，swipe 上滚 1 次后屏内可见）；`no_new_crash`（2→2）PASS。截图 `screenshots/24-help-type1*.png`、`24-help-type3.png`，dump `24-help-*.xml` 已留档 |

## 4. 与 Round-026 对比

| 维度 | Round-026 | Round-027 | 变化 |
|---|---|---|---|
| 步骤 | PASS 23 / FAIL 0 / UNVERIFIED 2（25 步） | **PASS 23 / FAIL 0 / UNVERIFIED 2（25 步）** | 一致 |
| 断言 | P150 / F0 / U2（152 条） | **P150 / F0 / U2（152 条）** | 一致 |
| overall / exit_code | UNVERIFIED / 0 | **UNVERIFIED / 0** | 一致 |
| defects.json / NEW_DEFECTS（E2E 25 步） | 0 个 | **0 个** | 一致 |
| 工具 selftest | run_round 480/480、pngstat 12/12 | **run_round 480/480、pngstat 12/12** | 一致 |
| 单测 | 941/0/0/0 | **943/0/0/0** | **+2**（worker-ui-polish 新增测试，与自报一致） |
| step 00 | PASS（11/0/0，13s） | **PASS（11/0/0，12s）** | build_clean 新 sha256=883d64b4… |
| step 03 / 07 | UNVERIFIED（数据态） | UNVERIFIED（数据态） | 一致 |
| step 19 / 20 / 21 / 22 | PASS（P10 / P6 / P10 / P10） | **PASS（P10 / P6 / P10 / P10）** | 保持 |
| step 23 watch-later-page | PASS（P4/F0/U0，6s） | **PASS（P4/F0/U0，6s）** | 保持（WatchLater 小改回归通过） |
| step 24 help-feedback-panels | PASS（P6/F0/U0，31s） | **PASS（P6/F0/U0，31s）** | 保持（HelpFeedback selector 小改回归通过） |
| APK | 7,873,593 B / `91dbb202515c…` | **7,874,442 B / `883d64b422a0…`** | **+849 B**（本轮未提交源码变更，未逐条目比对） |
| E2E 耗时 | 649s | **637s** | −12s |
| dropbox data_app_crash | 2（21:29:48 / 21:30:09） | **2（同两条，无新增）** | 保持 |

## 5. 缺陷与 UNVERIFIED 说明、轻量冒烟

- **E2E 25 步：FAIL 0，NEW_DEFECT 0。** `defects.json` 为空数组（`defects: []`），`defects.md` 无 App 缺陷、无工具/环境问题。
  25 条 `no_new_crash` 全部 PASS（dropbox 目标包崩溃 2→2）。
- **UNVERIFIED（2 步，数据态，非缺陷）**：
  - step 03：当前气泡行（服务端数据驱动）无「历史/收藏」气泡，`bubble_histfav_entry` UNVERIFIED（「入口不存在≠入口坏」），dump 已留档。
  - step 07：动态区「猜你想搜」缺失（数据驱动区块，接口/数据态可能不含），`deep_text:搜索页动态区:猜你想搜` UNVERIFIED；其余 6 条断言 PASS，「大家都在搜」命中，dump 与截图已留档。
- 未重试掩盖任何 FAIL/UNVERIFIED；E2E 内置重试/补拍均按工具判据执行，原始产物保留在 `screenshots/`、`dumps/`、`asserts/`。
- **轻量冒烟（E2E 后，`evidence/ui-polish-smoke.md`）**：直启 HelpFeedbackActivity → 点「快捷反馈」
  → dump 6 分类全在场且宽 378–379（初始「播放卡顿」`selected=true`）→ 点「音画不同步」后
  `selected` 转移、无崩溃 → 截图 `smoke-sw-type1-after-switch.png` 目视确认选中项粉色填充背景，
  doc 文案随切换变化 → BACK 回 MainActivity。首次脚本误点面板标题已精确复验，结论以复验为准。

## 6. 设备终态

- 2026-12-23 07:15:27 CST（见 `evidence/00-final-state.txt`）：前台 `com.wintersold1er.bilitv/.MainActivity`；`uid=0(root)`。
- `uname_count=1`、`uname_value=lsCoco`；`firstInstallTime=2026-12-18 04:02:31` 不变；`lastUpdateTime=2026-12-22 23:04:37`；versionName=`0.10.0-beta`，versionCode=`10010`；设备 `base.apk` sha256 与本地一致（`883d64b4…`）。
- E2E 全程 25 条 `no_new_crash` 全部 PASS（2→2）。
- 本轮未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER(26)，未 `adb kill-server`。
