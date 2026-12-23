# Round-032 模拟器全功能 E2E 回归报告（26 步：reviewer-81 整改后最终代码验收）

> 结论：**26 步全量执行完成，exit_code=0（`overall=UNVERIFIED`，仅 2 步数据态 UNVERIFIED）**。步骤 **PASS 24 / FAIL 0 / UNVERIFIED 2**；
> 断言合计 **P158 / F0 / U2**（共 160 条）；E2E `defects.json` **0 个缺陷**（App 缺陷 0、工具/环境问题 0，`NEW_DEFECT` 0）。
> step 03/07 数据态 UNVERIFIED 与 round-031 一致；**step 19/20/21/22/23/24 全部保持 PASS**；
> **step25 `mine-cookie-data` PASS（P8/F0/U0，20s）**：`container_watch_later`
> bounds `(471, 366, 791, 551)` 完全屏内，`vip_buy_btn='立即开通'` 非空、升级提示下滚 **2 次**（≤12 次上限）命中 `tv_prompt='已是最新版本'`。
> 本轮为 worker-mine-fav-container-fix 按 reviewer-80 整改、reviewer-81 APPROVE 后的最终代码重跑：
> 单测新鲜重跑 **949/0/0/0**（+2，round-031 为 947）；APK sha256
> **`d46f10d96b80166c…`**（7,875,339 B，与 round-031 的 `c8c8eabe…` 不同，源代码已变）；
> E2E 后收藏容器轻量复核：`container_favorite_v2` 可见 `[128,366][448,551]`、
> logcat `folders=9 totalMedia=95 visible=true`，点击进 FavActivity（9 个夹）、BACK 回 Mine 仍可见。
> 本轮未修改任何应用代码、测试或 E2E 工具链，未 `git commit/push`；未改 round-031 既有文件；
> E2E FAIL 无可掩盖（本轮无 FAIL），UNVERIFIED 按原始结果保留，未重试掩盖。

## 1. 构建、测试与部署

| 项 | 值 |
|---|---|
| 网络预检 | `ping -c 1 -W 3 api.bilibili.com` → 1 received, 0% loss（a.w.bilicdn1.com 112.83.140.13，0.204ms，08:56 CST）；E2E step_00 `network_reachability` PASS |
| 工具链 selftest | `run_round.py --selftest` → **SELFTEST: 492/492 通过**（exit=0）；`run_round.py --list` → **共 26 步（00–25）**；`pngstat.py --selftest` → **SELFTEST: 12/12 通过**（exit=0） |
| 单测 | `./gradlew :app:processDebugResources :app:cleanTestDebugUnitTest :app:testDebugUnitTest --offline --no-build-cache --rerun-tasks` → **BUILD SUCCESSFUL in 6s**（22 actionable tasks: 22 executed；08:57:06→08:57:13 CST）；**tests=949 failures=0 errors=0 skipped=0**（65 个 XML） |
| 发布构建 | `./gradlew :app:assembleRelease` → **BUILD SUCCESSFUL in 36s**（44 actionable tasks: 8 executed, 36 up-to-date；08:57:14→08:57:51 CST） |
| APK | `app/build/outputs/apk/release/app-release.apk`，**7,875,339 B**，sha256 **`d46f10d96b80166cbf8c212674c7658cc94f82b34a193bbb4a018483396acd7e`**；与 round-031 的 `c8c8eabe…` **不同**（reviewer-80 整改：MineActivity/MinePageLogic/AuthSession + MinePageTest）；轮内 step_00 `build_clean` PASS（sha256=d46f10d96b80166c…），`evidence/app-base.apk` 留档，设备 `base.apk` sha256 与本地一致 |
| 覆盖安装 | `ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556 install -r app/build/outputs/apk/release/app-release.apk` → `Performing Streamed Install / Success`（INSTALL_EXIT=0，08:58:10 CST；未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER） |
| 登录态保留 | `bilitv_auth.xml` 中 `name="uname"` 值为 `lsCoco`：安装前计数 1、安装后计数 1、E2E 后终态计数 1（仅校验 uname 键与计数，未输出 token/SESSDATA/cookie，见 `evidence/00-pre-install-login.txt` / `00-post-install-login.txt` / `00-final-state.txt`）；`firstInstallTime=2026-12-18 04:02:31` 安装前后不变；`lastUpdateTime` 由 `2026-12-23 00:42:41` 更新为 `2026-12-23 00:58:10`（设备本地时区 UTC） |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25）；`build_clean` PASS；通道 logcat/dropbox/media_metrics/screencap/uiautomator 全部 OK；dropbox 基线 N=3 |

构建与单测原始输出摘要见 `evidence/build-and-tests.txt`。

## 2. E2E 执行命令与耗时

```bash
ANDROID_ADB_SERVER_PORT=5041 python3 tools/emulator-e2e/run_round.py \
  --serial emulator-5556 --out docs/e2e/rounds/round-032 \
  --baseline docs/e2e/rounds/round-031/summary.json \
  --known-defects docs/e2e/rounds/round-031/defects.json
```

- 开始：`2026-12-23T08:58:19`（summary `started_at`）；结束：`2026-12-23T09:09:28`；墙钟 **669s**；进程退出码 **0**（`overall=UNVERIFIED`，因 2 步数据态 UNVERIFIED，无 FAIL）。
- 前置：设备 `adb shell id` 为 `uid=0(root)`（无需 `adb root`）；运行前确认无其它 `run_round` 进程
  （设备锁残留 pid=528090 已不存在，属已结束的 round-031，flock 锁无存活持有者）；`docs/e2e/rounds/round-032` 在安装与 E2E 启动时均不存在
  （`run_round.py` 对非空 `--out` 拒绝防混轮，安装证据先写于 `/tmp/round032-precheck/` 再以 `cp -p` 归档至 `evidence/`，时间戳为安装时实测值）。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`asserts/`、`dumps/`、`screenshots/`、`logs/`、`evidence/`。

## 3. 26 步结果

| 步 | 名称 | 判定 | 断言 P/F/U | 耗时 | 备注 |
|---|---|---|---|---|---|
| 00 | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | **PASS** | 11/0/0 | 12s | `network_reachability` PASS；`crash_baseline` N=3；build_clean PASS，sha256=d46f10d9… |
| 01 | 首页默认页（推荐） | PASS | 4/0/0 | 10s | 首页 tab 锚点命中 |
| 02 | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 12s | pixel_diff 命中 |
| 03 | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6s | 气泡行（服务端数据驱动）无「历史/收藏」气泡——入口不存在≠入口坏，dump 已留档（与 round-031 一致） |
| 04 | 气泡「个人中心」→MineActivity 个人中心页 | PASS | 11/0/0 | 18s | Cookie 态 Mine 新布局下 setting grid 全渲染；activity MineActivity → BACK 回 MainActivity |
| 05 | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 21s | HistoryActivity，rail 命中 |
| 06 | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 32s | 收藏模式选中，计数可见 |
| 07 | 搜索页初始态 | UNVERIFIED | 6/0/1 | 15s | `deep_text:搜索页动态区:猜你想搜` **UNVERIFIED**（动态内容缺失，数据驱动区块不判 FAIL）；其余 6 条断言 PASS，dump 已留档（`大家都在搜` 命中） |
| 08 | 搜索关键词结果 | PASS | 5/0/0 | 26s | 关键词上屏，结果视觉变化 |
| 09 | 分区管理页（只读） | PASS | 4/0/0 | 23s | 分类行命中 |
| 10 | 直播广场页 | PASS | 4/0/0 | 9s | 直启 LiveSquareActivity |
| 11 | 直播广场→直播间播放 | PASS | 4/0/0 | 62s | `playback_screens` / `playback_metrics:直播解码会话` PASS |
| 12 | VOD 播放（首页首卡） | PASS | 5/0/0 | 60s | `playback_screens` / `playback_metrics:VOD解码会话` PASS |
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
| 25 | **Mine Cookie 登录态数据（info_bar/vip_bar/稍后再看容器→WatchLaterActivity）** | **PASS** | **8/0/0** | **20s** | `mine_cookie_info` info_bar 屏内 + `tv_uid='UID 9261535'`；`mine_cookie_vip` vip_bar 完全屏内 **且 `vip_buy_btn='立即开通'` 非空**；`mine_cookie_watchlater_container` bounds=(471, 366, 791, 551) 完全屏内；tap 后 ≤5s 达 WatchLaterActivity；`mine_cookie_watchlater_state` 终态 kind=list：`card_root` + `tv_title` 在场；BACK ≤3s 回 MineActivity；下滚 **2 次**（`25-mine-upgrade-scrolled-2.xml`，≤12 次）复 dump `mine_cookie_upgrade_prompt` `tv_prompt='已是最新版本'`；`no_new_crash`（3→3）PASS。截图 `screenshots/25-mine-cookie-data.png`、`25-watchlater-from-mine.png`，dump `25-mine-cookie-poll.xml`、`25-watchlater-state.xml`、`25-mine-upgrade-scrolled-*.xml` 已留档 |

## 4. 与 Round-031 对比

| 维度 | Round-031 | Round-032 | 变化 |
|---|---|---|---|
| 步骤 | PASS 24 / FAIL 0 / UNVERIFIED 2（26 步） | **PASS 24 / FAIL 0 / UNVERIFIED 2（26 步）** | 一致 |
| 断言 | P158 / F0 / U2（160 条） | **P158 / F0 / U2（160 条）** | 一致 |
| overall / exit_code | UNVERIFIED / 0 | **UNVERIFIED / 0** | 一致 |
| defects.json / NEW_DEFECTS | 0 个 | **0 个** | 一致 |
| 工具 selftest | run_round 492/492、pngstat 12/12 | **run_round 492/492、pngstat 12/12** | 一致（工具未改） |
| 单测 | 947/0/0/0 | **949/0/0/0** | **+2（reviewer-80 整改：`authSessionParseMidBoundaries`、`authSessionMidDelegatesToParseMid`）** |
| step 00 | PASS（11/0/0，12s） | **PASS（11/0/0，12s）** | build_clean 新 sha256=d46f10d9…；dropbox 基线仍 N=3 |
| step 03 / 07 | UNVERIFIED（数据态） | UNVERIFIED（数据态） | 一致 |
| step 19 / 20 / 21 / 22 / 23 / 24 | PASS（P10 / P6 / P10 / P10 / P4 / P6） | **PASS（P10 / P6 / P10 / P10 / P4 / P6）** | 保持 |
| step 25 mine-cookie-data | PASS（P8/F0/U0，19s，`container_watch_later` bounds=(471, 366, 791, 551)） | **PASS（P8/F0/U0，20s，`container_watch_later` bounds=(471, 366, 791, 551)）** | 一致（收藏容器位已占，稍后再看容器仍完全屏内；`vip_buy_btn='立即开通'` 非空；升级提示下滚 2 次命中） |
| APK | 7,875,290 B / `c8c8eabec6ed2546…` | **7,875,339 B / `d46f10d96b80166c…`** | **不同（reviewer-80 整改源代码改动）** |
| E2E 耗时 | 695s | **669s** | -26s（自然波动） |
| dropbox data_app_crash | 3 | **3** | 基线不变；E2E 全程 26 条 no_new_crash PASS（3→3） |
| 收藏容器 | 补充实测 PASS：`folders=9 totalMedia=95 visible=true`，`[128,366][448,551]` 可见，点击进 FavActivity，BACK 后仍可见 | **轻量复核 PASS：`folders=9 totalMedia=95 visible=true`，`[128,366][448,551]` 可见，9 个夹，点击进 FavActivity，BACK 后仍可见** | **最终代码一致，见 §5** |

## 5. 缺陷与 UNVERIFIED 说明

- **E2E 26 步：FAIL 0，NEW_DEFECT 0。** `defects.json` 为空数组（`defects: []`），`defects.md` 无 App 缺陷、无工具/环境问题。
  26 条 `no_new_crash` 全部 PASS（dropbox 3→3）。
- **UNVERIFIED（2 步，数据态，非缺陷）**：
  - step 03：当前气泡行（服务端数据驱动）无「历史/收藏」气泡，`bubble_histfav_entry` UNVERIFIED（「入口不存在≠入口坏」），dump 已留档。
  - step 07：动态区「猜你想搜」缺失（数据驱动区块，接口/数据态可能不含），`deep_text:搜索页动态区:猜你想搜` UNVERIFIED；其余 6 条断言 PASS，「大家都在搜」命中，dump 与截图已留档。
- 未重试掩盖任何 FAIL/UNVERIFIED；E2E 内置重试/补拍均按工具判据执行，原始产物保留在 `screenshots/`、`dumps/`、`asserts/`。
- **收藏容器轻量复核**（E2E 结束后顺序执行，详见 `evidence/fav-container-recheck.md`）：
  MineActivity 直启（COLD，TotalTime=447ms）等 5s 后 `container_favorite_v2` 可见 `[128,366][448,551]`（「我的收藏」）、
  `container_watch_later` 可见 `[471,366][791,551]`、`container_hot` 不在 dump（隐藏）；
  logcat `MineActivity: favorite container: folders=9 totalMedia=95 visible=true`。
  点收藏容器中心 (288,458) → 前台 FavActivity，夹列表可见（默认收藏夹「72 个内容」等 9 个夹，与 `folders=9` 一致）；
  BACK ≤2s 回 MineActivity，收藏容器仍可见（同 bounds）；再回 MainActivity；
  `uname_count=1 / uname_value=lsCoco`；dropbox 仍 3 条无新增；本段 logcat FATAL EXCEPTION=0。
  证据：`dumps/fav-recheck-{mine,fav,mine-back}.xml`、`screenshots/fav-recheck-{mine,fav,mine-back}.png`。

## 6. 设备终态

- 2026-12-23 09:10:15 CST（见 `evidence/00-final-state.txt`）：前台 `com.wintersold1er.bilitv/.MainActivity`；`uid=0(root)`。
- `uname_count=1`、`uname_value=lsCoco`；`firstInstallTime=2026-12-18 04:02:31` 不变；`lastUpdateTime=2026-12-23 00:58:10`；versionName=`0.10.0-beta`，versionCode=`10010`；设备 `base.apk` sha256 与本地一致（`d46f10d96b80166c…`）。
- E2E 全程 26 条 `no_new_crash` 全部 PASS（dropbox 3→3，终态文件列表与基线相同）。
- 收藏容器轻量复核终态亦为 `MainActivity`，`uname=lsCoco`，dropbox 仍 3 条无新增。
- 本轮未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER(26)，未 `adb kill-server`。
