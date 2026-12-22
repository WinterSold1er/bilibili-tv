# Round-023 模拟器全功能 E2E 回归报告（23 步 + 新功能补充实测）

> 结论：**23 步全量执行完成，exit_code=0（`overall=UNVERIFIED`，仅 2 步数据态 UNVERIFIED）**。步骤 **PASS 21 / FAIL 0 / UNVERIFIED 2**；
> 断言合计 **P140 / F0 / U2**（共 142 条）；E2E `defects.json` **0 个缺陷**（App 缺陷 0、工具/环境问题 0，`NEW_DEFECT` 0）。
> 新增 **step22 player-lab-page PASS**（P10/0/0）；step 19/20/21 保持 PASS；step 03/07 数据态 UNVERIFIED 与 round-022 一致。
> 单测新鲜重跑 **936/0/0/0**（round-022 为 907）；APK sha256 由 `b03c16ee…` 变为 **`4a78a378…`**（+16,713 B）。
> **补充实测（E2E 之后）发现 1 个真缺陷**：HelpFeedback type1「快捷反馈」反馈展示渲染抛
> `IllegalArgumentException: column indices must be positive`（GridLayout 参数），自动选中被兜底为「加载失败，请重试」，
> **手动点选 tab 则未捕获、进程崩溃**（dropbox 新增 `data_app_crash@1797974988400`）；type1 的 6 分类/引导/双 QR 未能验证。
> WatchLater 页面直启正常（2 卡），但 Mine 容器在当前无 TV access_key 的凭据态下不渲染、入口未实测；
> HelpFeedback type3「联系客服」展示正常（设备信息 + QR）。补充明细见 `evidence/phase2c-supplement.md`。
> 本轮未修改任何应用代码、测试或 E2E 工具链，未 `git commit/push`；未改 round-022 既有文件；E2E FAIL 无可掩盖，
> UNVERIFIED 与补充缺陷按原始结果保留。

## 1. 构建、测试与部署

| 项 | 值 |
|---|---|
| 网络预检 | `ping -c 1 -W 3 api.bilibili.com` → 1 received, 0% loss（a.w.bilicdn1.com 221.15.71.67，0.198ms，05:15:12 CST）；E2E step_00 `network_reachability` PASS |
| 工具链 selftest | `run_round.py --selftest` → **SELFTEST: 459/459 通过**（exit=0）；`run_round.py --list` → **共 23 步（00–22）**；`pngstat.py --selftest` → **SELFTEST: 12/12 通过**（exit=0） |
| 单测 | `./gradlew :app:processDebugResources :app:cleanTestDebugUnitTest :app:testDebugUnitTest --offline --no-build-cache --rerun-tasks` → **BUILD SUCCESSFUL in 7s**（22 actionable tasks: 22 executed；05:15:56→05:16:03 CST）；**tests=936 failures=0 errors=0 skipped=0**（65 个 XML） |
| 发布构建 | `./gradlew :app:assembleRelease --offline` → **BUILD SUCCESSFUL in 10s**（44 actionable tasks: 19 executed, 1 from cache, 24 up-to-date；05:16:08→05:16:18 CST） |
| APK | `app/build/outputs/apk/release/app-release.apk`，**7,874,455 B**，sha256 **`4a78a378a2b08a9043da23ade72c822ff241d76acff96eaf829e7b29b1a76ce6`**；轮内 step_00 `build_clean` PASS，`evidence/app-base.apk` 留档，设备 `base.apk` sha256 与本地一致 |
| 覆盖安装 | `ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556 install -r app/build/outputs/apk/release/app-release.apk` → `Performing Streamed Install / Success`（INSTALL_EXIT=0，05:16:30→05:16:31 CST；未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER） |
| 登录态保留 | `bilitv_auth.xml` 中 `name="uname"` 值为 `lsCoco`：安装前计数 1、安装后计数 1、终态计数 1（仅校验 uname 键与计数，未输出 token/SESSDATA/cookie，见 `evidence/00-pre-install-login.txt` / `00-post-install-login.txt` / `00-final-state.txt`）；`firstInstallTime=2026-12-18 04:02:31` 安装前后不变；`lastUpdateTime` 由 `2026-12-22 20:28:20` 更新为 `2026-12-22 21:16:30`（设备本地时区 UTC） |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25）；`build_clean` PASS；通道 logcat/dropbox/media_metrics/screencap/uiautomator 全部 OK |

构建与单测原始输出摘要见 `evidence/build-and-tests.txt`。

## 2. E2E 执行命令与耗时

```bash
ANDROID_ADB_SERVER_PORT=5041 python3 tools/emulator-e2e/run_round.py \
  --serial emulator-5556 --out docs/e2e/rounds/round-023 \
  --baseline docs/e2e/rounds/round-022/summary.json \
  --known-defects docs/e2e/rounds/round-022/defects.json
```

- 开始：`2026-12-23T05:16:39`（summary `started_at`）；结束：`2026-12-23T05:26:51`；墙钟 **612s**；进程退出码 **0**（`overall=UNVERIFIED`，因 2 步数据态 UNVERIFIED，无 FAIL）。
- 前置：设备 `adb shell id` 为 `uid=0(root)`（无需 `adb root`）；运行前确认无其它 `run_round` 进程、设备锁文件为残留（flock 探活 LOCK_FREE）；`docs/e2e/rounds/round-023` 在安装与 E2E 启动时均不存在
  （`run_round.py` 对非空 `--out` 拒绝防混轮，安装证据先写于 `/tmp` 再恢复至 `evidence/`，时间戳为安装时实测值）。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`asserts/`、`dumps/`、`screenshots/`、`logs/`、`evidence/`。

## 3. 23 步结果

| 步 | 名称 | 判定 | 断言 P/F/U | 耗时 | 备注 |
|---|---|---|---|---|---|
| 00 | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | **PASS** | 11/0/0 | 13s | `network_reachability` PASS；build_clean PASS，sha256=4a78a378… |
| 01 | 首页默认页（推荐） | PASS | 4/0/0 | 11s | 首页 tab 锚点命中 |
| 02 | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 12s | pixel_diff 命中 |
| 03 | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6s | 气泡行（服务端数据驱动）无「历史/收藏」气泡——入口不存在≠入口坏，dump 已留档（与 round-022 一致） |
| 04 | 气泡「个人中心」→MineActivity 个人中心页 | PASS | 11/0/0 | 18s | setting grid 全渲染；activity MineActivity → BACK 回 MainActivity |
| 05 | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 21s | HistoryActivity，rail 命中 |
| 06 | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 32s | 收藏模式选中，计数可见 |
| 07 | 搜索页初始态 | UNVERIFIED | 6/0/1 | 15s | `deep_text:搜索页动态区:猜你想搜` **UNVERIFIED**（动态内容缺失，数据驱动区块不判 FAIL）；其余 6 条断言 PASS，dump 已留档 |
| 08 | 搜索关键词结果 | PASS | 5/0/0 | 26s | 关键词上屏，结果视觉变化 |
| 09 | 分区管理页（只读） | PASS | 4/0/0 | 23s | 分类行命中 |
| 10 | 直播广场页 | PASS | 4/0/0 | 9s | 直启 LiveSquareActivity |
| 11 | 直播广场→直播间播放 | PASS | 4/0/0 | 62s | `playback_screens` / `playback_metrics:直播解码会话` PASS |
| 12 | VOD 播放（首页首卡） | PASS | 5/0/0 | 60s | `playback_screens` / `playback_metrics:VOD解码会话` PASS |
| 13 | 播放器控制条唤出 | PASS | 4/0/0 | 35s | 菜单命中，VOD 形态 |
| 14 | 播放器设置面板 | PASS | 4/0/0 | 41s | 设置面板官方 5 行全命中 |
| 15 | 关于页 | PASS | 5/0/0 | 19s | 经 MineActivity setting grid 关于项进入 AboutActivity；`about_anchors` 全命中 |
| 16 | 用户协议页 | PASS | 5/0/0 | 21s | 经 About 页用户协议进入 LegalTextActivity；`legal_anchors` 全命中 |
| 17 | 首页两段 BACK（go2Top→退出确认弹窗） | PASS | 7/0/0 | 23s | 两段 BACK 全部断言 PASS |
| 18 | 登录页三模式（扫码/手机号/账号密码） | PASS | 8/0/0 | 16s | 直启 LoginActivity，只切模式不登录；三面板全 PASS；末尾 BACK 回首页 |
| 19 | 个人中心 Phase 2 四入口（网络诊断/帮助与反馈/协议&隐私保护/扫码投屏） | **PASS** | 10/0/0 | 45s | 四入口依次进入 NetDiagnosis/HelpFeedback/ScrollableWebView/WebViewActivity 并 BACK 回首页；`no_new_crash` PASS（仅页面进入级，type1 内容未深验） |
| 20 | 通知中心直启页面（code14 仅页面级） | **PASS** | 6/0/0 | 18s | 直启 NotificationCenterActivity，标题+Tab 齐备、列表容器在场、DPAD_RIGHT 切「预约提醒」选中，BACK 回首页 |
| 21 | 设置页四 tab（播放/隐私/高级/分区管理） | **PASS** | **10/0/0** | **37s** | `setting_tabs` 四 tab 齐备；`setting_play_default` 默认播放 pane；`setting_privacy_state` 隐私 pane 终态 list；`setting_advanced_dialog`（alertTitle「关闭个性化内容推荐」+「保持现状」/「关闭」）+ `setting_advanced_keep`；`setting_category_nav` 分区管理 → RegionManageActivity + `setting_category_back` BACK 回 SettingActivity；末尾 BACK 回首页 |
| 22 | **播放实验室页（code6：倍速/4K chip + 脏检查对话框 + 恢复默认）** | **PASS** | **10/0/0** | **35s** | **新增步**：`playerlab_open`「播放实验室」入口达 PlayerLabActivity；`playerlab_rows` 标题+「倍速/4K」+「恢复默认配置」齐备；`playerlab_reset_initial`/`playerlab_toggle`（倍速「开启」chip）/`playerlab_dirty_dialog`（alertTitle「提示」+「确定」/「重新设置」）/`playerlab_dismissed`/`playerlab_reset`/`playerlab_reset_back`（reset 后 BACK 直回 MineActivity）/`activity` 回 MainActivity/`no_new_crash`（0→0）全 PASS |

## 4. 与 Round-022 对比

| 维度 | Round-022 | Round-023 | 变化 |
|---|---|---|---|
| 步骤 | PASS 20 / FAIL 0 / UNVERIFIED 2（22 步） | **PASS 21 / FAIL 0 / UNVERIFIED 2（23 步）** | **+1 步（step22 player-lab-page PASS）** |
| 断言 | P130 / F0 / U2（132 条） | **P140 / F0 / U2（142 条）** | **+10（step22）** |
| overall / exit_code | UNVERIFIED / 0 | **UNVERIFIED / 0** | 一致 |
| defects.json / NEW_DEFECTS（E2E 23 步） | 0 个 | **0 个** | 一致（补充实测缺陷另见 §5/§6） |
| 工具 selftest | run_round 443/443、pngstat 12/12 | **run_round 459/459、pngstat 12/12** | +16（新步断言） |
| 单测 | 907/0/0/0 | **936/0/0/0** | **+29** |
| step 00 | PASS（11/0/0，13s） | **PASS（11/0/0，13s）** | build_clean 新 sha256=4a78a378… |
| step 03 / 07 | UNVERIFIED（数据态） | UNVERIFIED（数据态） | 一致 |
| step 19 / 20 / 21 | PASS（P10 / P6 / P10） | **PASS（P10 / P6 / P10）** | 保持 |
| step 22 | — | **PASS（P10/0/0，35s）** | **新增** |
| APK | 7,857,742 B / `b03c16ee18af…` | **7,874,455 B / `4a78a378a2b0…`** | **+16,713 B** |
| E2E 耗时 | 578s | **612s** | +34s（新增 step22 35s） |

## 5. 缺陷与 UNVERIFIED 说明

- **E2E 23 步：FAIL 0，NEW_DEFECT 0。** `defects.json` 为空数组，`defects.md` 无 App 缺陷、无工具/环境问题。
  23 条 `no_new_crash` 全部 PASS（E2E 期间 dropbox 0→0）。
- **UNVERIFIED（2 步，数据态，非缺陷）**：
  - step 03：当前气泡行（服务端数据驱动）无「历史/收藏」气泡，`bubble_histfav_entry` UNVERIFIED（「入口不存在≠入口坏」），dump 已留档。
  - step 07：动态区「猜你想搜」全部缺失（数据驱动区块，接口/数据态可能不含），`deep_text:搜索页动态区:猜你想搜` UNVERIFIED；其余 6 条断言 PASS，dump 与截图已留档。
- **补充实测缺陷（E2E 之后，1 个真缺陷）**：HelpFeedback type1 反馈展示崩溃——
  `HelpFeedbackActivity.renderFeedback`（:365）GridLayout 参数
  `IllegalArgumentException: column indices must be positive`。自动选中被 onSuccess catch 兜底为「加载失败，请重试」
  （重试一次仍复现）；手动点选 tab 未捕获 → **FATAL EXCEPTION 进程崩溃**（05:29:48，dropbox
  `data_app_crash@1797974988400`）。step 19 只验 HelpFeedback 页面进入级，故未暴露。本轮未修源码（验证执行红线），
  证据见 `evidence/phase2c-supplement.md` §2.1 与 dumps/截图。
- 未重试掩盖任何 FAIL/UNVERIFIED；E2E 内置重试/补拍均按工具判据执行，原始产物保留在 `screenshots/`、`dumps/`、`asserts/`。

## 6. 新功能补充实测（E2E 之后，2026-12-23 05:27–05:31 CST）

明细见 `evidence/phase2c-supplement.md`，dumps/截图在 `evidence/phase2c-dumps/`（01–17）。

- **稍后再看 — 入口未验证（凭据态）**：MineActivity 滚动+等待后 `container_watch_later` 节点不存在；
  设备 `bilitv_tv_auth.xml` 仅有 `tv_local_id` 键、无 `access_key` → `MineActivity.loadData()` 的 `hasKey=false`
  分支从不请求 `fetchWatchLater`，容器行保持 GONE（收藏/最近常看同）。Mine→tap 跳转未发生，不判 PASS。
- **稍后再看 — 页面 PASS**：直启 `WatchLaterActivity`，标题「稍后再看」+ grid **2 卡**，
  logcat `page 1 ok: cards=2, total=2, hasMore=false`，状态覆盖层隐藏（非 loading/空/错误）；BACK 回 Mine，无崩溃。
- **帮助与反馈 — tabs**：正常路径进入后渲染 **8 个 tab**：快捷反馈 / 会员问题 / 会员转移 / 登录问题 /
  播放问题 / 投屏问题 / 其他问题 / 联系客服（末 tab 父容器仅露 5px，文字裁切）。
- **帮助与反馈 type1「快捷反馈」— FAIL（缺陷）**：见 §5；6 分类/引导文案/双 QR 未能验证。
- **帮助与反馈 type3「联系客服」— PASS**：tap 末 tab 后 `help_kefu_title`「联系客服」+
  `help_kefu_device_info`（设备型号 redroid14_x86_64 / 设备ID XX14EA3F… / MID：- / 当前版本 0.10.0-beta）
  + `help_kefu_qr` ImageView `[100,486][400,645]` 在场；「扫码反馈问题」/客服链接节点在屏外（y=645）。
  QA tab 对照（会员问题）5 个问题正常渲染。
- **收尾**：BACK 逐级 HelpFeedback → Mine → Main；`uname=lsCoco`；无新增崩溃除 §5/补充 §2.3
  所记 2 个 dropbox 崩溃文件（type1 真缺陷 1 个 + 冷态直启 HelpFeedback 的 `Prefs.init` 手法性崩溃 1 个）。

## 7. 设备终态

- 2026-12-23 05:31:26 CST（见 `evidence/00-final-state.txt`）：前台 `com.wintersold1er.bilitv/.MainActivity`；`uid=0(root)`。
- `uname_count=1`、`uname_value=lsCoco`；`firstInstallTime=2026-12-18 04:02:31` 不变；`lastUpdateTime=2026-12-22 21:16:30`；versionName=`0.10.0-beta`，versionCode=`10010`；设备 `base.apk` sha256 与本地一致（`4a78a378…`）。
- E2E 全程 23 条 `no_new_crash` 全部 PASS（0→0）；补充实测期间新增 dropbox 崩溃 2 个（见 §6，均已留档堆栈）。
- 本轮未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER(26)，未 `adb kill-server`。
