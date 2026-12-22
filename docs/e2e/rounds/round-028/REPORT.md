# Round-028 模拟器全功能 E2E 回归报告（25 步：Mine Cookie 登录态数据门控回归）

> 结论：**25 步全量执行完成，exit_code=0（`overall=UNVERIFIED`，仅 2 步数据态 UNVERIFIED）**。步骤 **PASS 23 / FAIL 0 / UNVERIFIED 2**；
> 断言合计 **P150 / F0 / U2**（共 152 条）；E2E `defects.json` **0 个缺陷**（App 缺陷 0、工具/环境问题 0，`NEW_DEFECT` 0）。
> step 03/07 数据态 UNVERIFIED 与 round-027 一致；**step 19/20/21/22/23/24 全部保持 PASS**，
> Cookie 态 Mine 新增的 vip_bar / 稍后再看容器 / 新布局未击穿 step 04/19/21/24 等依赖 Mine 滚动与文案的断言。
> 本轮回归对象为 worker-mine-cookie-probe 未提交改动：MineActivity 数据门控改为统一登录态
> （Web Cookie 登录态传空 access_key + Cookie，myinfo/combine/personal_center/to_views 实测成功）、
> `MineActivity.onCreate` 补 `Prefs.init`（修冷态直启崩）；新增 1 个测试 → 自报 **944** 全绿。
> 单测新鲜重跑 **944/0/0/0**（round-027 的 943 +1，与自报一致）；APK sha256 由 round-027 的
> `883d64b4…` 变为 **`6e750a3a…`**（+111 B，含本轮源码变更）。
> E2E 后 Mine 数据实测补证：冷态直启不崩、info_bar/vip_bar/稍后再看容器在场、
> 经 Mine 入口进 WatchLaterActivity list 态（cards=2），见 §5 与
> `evidence/mine-data-supplement.md`。
> 本轮未修改任何应用代码、测试或 E2E 工具链，未 `git commit/push`；未改 round-027 既有文件；
> E2E FAIL 无可掩盖（本轮无 FAIL），UNVERIFIED 按原始结果保留。

## 1. 构建、测试与部署

| 项 | 值 |
|---|---|
| 网络预检 | `ping -c 1 -W 3 api.bilibili.com` → 1 received, 0% loss（a.w.bilicdn1.com 116.163.15.199，0.148ms，07:28 CST）；E2E step_00 `network_reachability` PASS |
| 工具链 selftest | `run_round.py --selftest` → **SELFTEST: 480/480 通过**（exit=0）；`run_round.py --list` → **共 25 步（00–24）**；`pngstat.py --selftest` → **SELFTEST: 12/12 通过**（exit=0） |
| 单测 | `./gradlew :app:processDebugResources :app:cleanTestDebugUnitTest :app:testDebugUnitTest --offline --no-build-cache --rerun-tasks` → **BUILD SUCCESSFUL in 6s**（22 actionable tasks: 22 executed；07:29:39→07:29:46 CST）；**tests=944 failures=0 errors=0 skipped=0**（65 个 XML） |
| 发布构建 | `./gradlew :app:assembleRelease` → **BUILD SUCCESSFUL in 33s**（44 actionable tasks: 3 executed, 41 up-to-date；07:29:48→07:30:22 CST） |
| APK | `app/build/outputs/apk/release/app-release.apk`，**7,874,553 B**，sha256 **`6e750a3a68c2941d16502b72068f0bcc2861c517b70f38e30117e7c446c41315`**；与 round-027 的 `883d64b4…` 不同（+111 B）：本轮含 worker-mine-cookie-probe 未提交源码变更（MineActivity 数据门控统一登录态、Prefs.init、MinePageTest +1），未逐条目比对；轮内 step_00 `build_clean` PASS（sha256=6e750a3a…），`evidence/app-base.apk` 留档，设备 `base.apk` sha256 与本地一致。安装前设备 base.apk 已为同一 sha（lastUpdateTime=2026-12-22 23:29:09 UTC），本轮仍按流程 `install -r` 并留 pre/post 证据 |
| 覆盖安装 | `ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556 install -r app/build/outputs/apk/release/app-release.apk` → `Performing Streamed Install / Success`（INSTALL_EXIT=0，07:30:37→07:30:38 CST；未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER） |
| 登录态保留 | `bilitv_auth.xml` 中 `name="uname"` 值为 `lsCoco`：安装前计数 1、安装后计数 1、补证终态计数 1（仅校验 uname 键与计数，未输出 token/SESSDATA/cookie，见 `evidence/00-pre-install-login.txt` / `00-post-install-login.txt` / `00-final-state.txt`）；`firstInstallTime=2026-12-18 04:02:31` 安装前后不变；`lastUpdateTime` 由 `2026-12-22 23:29:09` 更新为 `2026-12-22 23:30:37`（设备本地时区 UTC） |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25）；`build_clean` PASS；通道 logcat/dropbox/media_metrics/screencap/uiautomator 全部 OK；dropbox 基线 N=3（round-027 的 2 + 1 条 23:25:36 既有条目，本轮 E2E/安装之前已存在） |

构建与单测原始输出摘要见 `evidence/build-and-tests.txt`。

## 2. E2E 执行命令与耗时

```bash
ANDROID_ADB_SERVER_PORT=5041 python3 tools/emulator-e2e/run_round.py \
  --serial emulator-5556 --out docs/e2e/rounds/round-028 \
  --baseline docs/e2e/rounds/round-027/summary.json \
  --known-defects docs/e2e/rounds/round-027/defects.json
```

- 开始：`2026-12-23T07:30:45`（summary `started_at`）；结束：`2026-12-23T07:41:31`；墙钟 **646s**；进程退出码 **0**（`overall=UNVERIFIED`，因 2 步数据态 UNVERIFIED，无 FAIL）。
- 前置：设备 `adb shell id` 为 `uid=0(root)`（无需 `adb root`）；运行前确认无其它 `run_round` 进程；`docs/e2e/rounds/round-028` 在安装与 E2E 启动时均不存在
  （`run_round.py` 对非空 `--out` 拒绝防混轮，安装证据先写于 `/tmp/round028-precheck/` 再归档至 `evidence/`，时间戳为安装时实测值）。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`asserts/`、`dumps/`、`screenshots/`、`logs/`、`evidence/`。

## 3. 25 步结果

| 步 | 名称 | 判定 | 断言 P/F/U | 耗时 | 备注 |
|---|---|---|---|---|---|
| 00 | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | **PASS** | 11/0/0 | 13s | `network_reachability` PASS；`crash_baseline` N=3；build_clean PASS，sha256=6e750a3a… |
| 01 | 首页默认页（推荐） | PASS | 4/0/0 | 11s | 首页 tab 锚点命中 |
| 02 | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 12s | pixel_diff 命中 |
| 03 | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6s | 气泡行（服务端数据驱动）无「历史/收藏」气泡——入口不存在≠入口坏，dump 已留档（与 round-027 一致） |
| 04 | 气泡「个人中心」→MineActivity 个人中心页 | PASS | 11/0/0 | 18s | Cookie 态 Mine 新布局（vip_bar / 稍后再看容器）下 setting grid 全渲染；activity MineActivity → BACK 回 MainActivity |
| 05 | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 21s | HistoryActivity，rail 命中 |
| 06 | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 32s | 收藏模式选中，计数可见 |
| 07 | 搜索页初始态 | UNVERIFIED | 6/0/1 | 15s | `deep_text:搜索页动态区:猜你想搜` **UNVERIFIED**（动态内容缺失，数据驱动区块不判 FAIL）；其余 6 条断言 PASS，dump 已留档（`大家都在搜` 命中） |
| 08 | 搜索关键词结果 | PASS | 5/0/0 | 26s | 关键词上屏，结果视觉变化 |
| 09 | 分区管理页（只读） | PASS | 4/0/0 | 23s | 分类行命中 |
| 10 | 直播广场页 | PASS | 4/0/0 | 9s | 直启 LiveSquareActivity |
| 11 | 直播广场→直播间播放 | PASS | 4/0/0 | 62s | `playback_screens` / `playback_metrics:直播解码会话` PASS |
| 12 | VOD 播放（首页首卡） | PASS | 5/0/0 | 60s | `playback_screens` / `playback_metrics:VOD解码会话` PASS |
| 13 | 播放器控制条唤出 | PASS | 4/0/0 | 35s | 菜单命中，VOD 形态 |
| 14 | 播放器设置面板 | PASS | 4/0/0 | 37s | 设置面板官方 5 行全命中 |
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

## 4. 与 Round-027 对比

| 维度 | Round-027 | Round-028 | 变化 |
|---|---|---|---|
| 步骤 | PASS 23 / FAIL 0 / UNVERIFIED 2（25 步） | **PASS 23 / FAIL 0 / UNVERIFIED 2（25 步）** | 一致 |
| 断言 | P150 / F0 / U2（152 条） | **P150 / F0 / U2（152 条）** | 一致 |
| overall / exit_code | UNVERIFIED / 0 | **UNVERIFIED / 0** | 一致 |
| defects.json / NEW_DEFECTS（E2E 25 步） | 0 个 | **0 个** | 一致 |
| 工具 selftest | run_round 480/480、pngstat 12/12 | **run_round 480/480、pngstat 12/12** | 一致 |
| 单测 | 943/0/0/0 | **944/0/0/0** | **+1**（worker-mine-cookie-probe 新增 MinePageTest，与自报一致） |
| step 00 | PASS（11/0/0，13s） | **PASS（11/0/0，13s）** | build_clean 新 sha256=6e750a3a…；dropbox 基线 2→3（既有 23:25:36 条目） |
| step 03 / 07 | UNVERIFIED（数据态） | UNVERIFIED（数据态） | 一致 |
| step 04 | PASS（P11） | **PASS（P11）** | Cookie 态 Mine 新布局下保持 |
| step 19 / 20 / 21 / 22 | PASS（P10 / P6 / P10 / P10） | **PASS（P10 / P6 / P10 / P10）** | 保持 |
| step 23 watch-later-page | PASS（P4/F0/U0，6s） | **PASS（P4/F0/U0，6s）** | 保持；补证另验证 Mine 入口链路（cards=2） |
| step 24 help-feedback-panels | PASS（P6/F0/U0，31s） | **PASS（P6/F0/U0，31s）** | 保持 |
| APK | 7,874,442 B / `883d64b422a0…` | **7,874,553 B / `6e750a3a68c2…`** | **+111 B**（本轮未提交源码变更，未逐条目比对） |
| E2E 耗时 | 637s | **646s** | +9s |
| dropbox data_app_crash | 2（21:29:48 / 21:30:09） | **3（+23:25:36 既有条目）** | 基线 +1（本轮前已存在）；E2E+补证全程无新增（3→3） |
| Mine 数据门控 | access_key 门控，Cookie 态数据不进 | **统一登录态（空 access_key + Cookie），冷启实测 info_bar / vip_bar / 稍后再看容器在场** | 本轮新增验证（§5） |

## 5. 缺陷与 UNVERIFIED 说明、Mine 数据补证

- **E2E 25 步：FAIL 0，NEW_DEFECT 0。** `defects.json` 为空数组（`defects: []`），`defects.md` 无 App 缺陷、无工具/环境问题。
  25 条 `no_new_crash` 全部 PASS（dropbox 3→3）。
- **UNVERIFIED（2 步，数据态，非缺陷）**：
  - step 03：当前气泡行（服务端数据驱动）无「历史/收藏」气泡，`bubble_histfav_entry` UNVERIFIED（「入口不存在≠入口坏」），dump 已留档。
  - step 07：动态区「猜你想搜」缺失（数据驱动区块，接口/数据态可能不含），`deep_text:搜索页动态区:猜你想搜` UNVERIFIED；其余 6 条断言 PASS，「大家都在搜」命中，dump 与截图已留档。
- 未重试掩盖任何 FAIL/UNVERIFIED；E2E 内置重试/补拍均按工具判据执行，原始产物保留在 `screenshots/`、`dumps/`、`asserts/`。
- **Mine 数据实测补证（E2E 后，`evidence/mine-data-supplement.md`，dumps/截图于 `evidence/mine-supplement/`）**：
  冷态直启 MineActivity（`force-stop` → `am start -W`，COLD，372ms）→ 等 5s 前台稳定，**不崩**
  （`Prefs.init` 修复回归通过）；滚回顶部 dump 实测 `info_bar`（`name`=lsCoco、`tv_level`=Lv.6、
  `tv_uid`=UID 9261535）、`vip_bar`（截图「超级大会员」、`tv_vip_deadline`「开通会员立享丰富权益」、
  `vip_buy_btn`「立即开通」、`privilege_button`「权益中心」）、`container_watch_later`「稍后再看」容器在场，
  收藏（`container_favorite_v2`）/ 热门（`container_hot`）/ 资产（`cl_my_asset`）容器 **0 次**（按预期隐藏），
  版本升级副文案 `tv_prompt`「已是最新版本」。点「稍后再看」容器 → `WatchLaterActivity`，
  list 态 `card_root` ×2（logcat `page 1 ok: cards=2, total=2, hasMore=false`）；BACK 回 Mine。
  logcat 无 `FATAL EXCEPTION`；回 MainActivity，uname=lsCoco，dropbox 仍 3 条无新增。

## 6. 设备终态

- 2026-12-23 07:43:04 CST（见 `evidence/00-final-state.txt`）：前台 `com.wintersold1er.bilitv/.MainActivity`；`uid=0(root)`。
- `uname` 计数 1、值 `lsCoco`；`firstInstallTime=2026-12-18 04:02:31` 不变；`lastUpdateTime=2026-12-22 23:30:37`；versionName=`0.10.0-beta`，versionCode=`10010`；设备 `base.apk` sha256 与本地一致（`6e750a3a…`）。
- E2E 全程 25 条 `no_new_crash` 全部 PASS（dropbox 3→3）；Mine 补证后仍 3 条。
- 本轮未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER(26)，未 `adb kill-server`。
