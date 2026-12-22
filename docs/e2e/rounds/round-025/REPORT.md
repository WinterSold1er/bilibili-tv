# Round-025 模拟器全功能 E2E 回归报告（最终验收：23 步 + HelpFeedback type1 修复复核）

> 结论：**23 步全量执行完成，exit_code=0（`overall=UNVERIFIED`，仅 2 步数据态 UNVERIFIED）**。步骤 **PASS 21 / FAIL 0 / UNVERIFIED 2**；
> 断言合计 **P140 / F0 / U2**（共 142 条）；E2E `defects.json` **0 个缺陷**（App 缺陷 0、工具/环境问题 0，`NEW_DEFECT` 0）。
> step 19/20/21/22 保持 PASS；step 03/07 数据态 UNVERIFIED 与 round-024 一致。
> 单测新鲜重跑 **941/0/0/0**（与 round-024 自报一致）；APK sha256 由 round-024 的 `fdf2d6d9…`
> 变为 **`e0b6a337…`**（−109 B）。
> **type1 轻量复核（E2E 之后）**：HelpFeedback type1「快捷反馈」**6 分类全部非零宽（378/379 px）、
> 可点击切换选中与 doc、HTML 正常渲染**——round-024 残留的零宽/不可切换缺陷**已消除**；
> 冷启 COLD 成功、dropbox 2→2 无新增崩溃，收尾回 MainActivity、`uname=lsCoco`。
> 详见 `evidence/type1-recheck.md`。
> 本轮未修改任何应用代码、测试或 E2E 工具链，未 `git commit/push`；未改 round-024 既有文件；
> E2E FAIL 无可掩盖，UNVERIFIED 按原始结果保留。

## 1. 构建、测试与部署

| 项 | 值 |
|---|---|
| 网络预检 | `ping -c 1 -W 3 api.bilibili.com` → 1 received, 0% loss（a.w.bilicdn1.com 112.83.140.11，0.240ms，06:00:12 CST）；E2E step_00 `network_reachability` PASS |
| 工具链 selftest | `run_round.py --selftest` → **SELFTEST: 459/459 通过**（exit=0，06:00:30 起）；`run_round.py --list` → **共 23 步（00–22）**；`pngstat.py --selftest` → **SELFTEST: 12/12 通过**（exit=0） |
| 单测 | `./gradlew :app:processDebugResources :app:cleanTestDebugUnitTest :app:testDebugUnitTest --offline --no-build-cache --rerun-tasks` → **BUILD SUCCESSFUL in 6s**（22 actionable tasks: 22 executed；06:00:57→06:01:04 CST）；**tests=941 failures=0 errors=0 skipped=0**（65 个 XML）。首次 `--offline` 单跑为 `testDebugUnitTest FROM-CACHE`，已以无缓存重跑复核 |
| 发布构建 | `./gradlew :app:assembleRelease` → **BUILD SUCCESSFUL in 34s**（44 actionable tasks: 3 executed, 41 up-to-date；06:01:12→06:01:47 CST） |
| APK | `app/build/outputs/apk/release/app-release.apk`，**7,873,586 B**，sha256 **`e0b6a33739152cad3f0ae158496dfcc7964ff5a251981c101368d349ce5c1a77`**；轮内 step_00 `build_clean` PASS，`evidence/app-base.apk` 留档，设备 `base.apk` sha256 与本地一致 |
| 覆盖安装 | `ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556 install -r app/build/outputs/apk/release/app-release.apk` → `Performing Streamed Install / Success`（INSTALL_EXIT=0，06:02:03→06:02:04 CST；未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER） |
| 登录态保留 | `bilitv_auth.xml` 中 `name="uname"` 值为 `lsCoco`：安装前计数 1、安装后计数 1、终态计数 1（仅校验 uname 键与计数，未输出 token/SESSDATA/cookie，见 `evidence/00-pre-install-login.txt` / `00-post-install-login.txt` / `00-final-state.txt`）；`firstInstallTime=2026-12-18 04:02:31` 安装前后不变；`lastUpdateTime` 由 `2026-12-22 21:56:46` 更新为 `2026-12-22 22:02:03`（设备本地时区 UTC） |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25）；`build_clean` PASS；通道 logcat/dropbox/media_metrics/screencap/uiautomator 全部 OK；dropbox 基线 N=2 |

构建与单测原始输出摘要见 `evidence/build-and-tests.txt`。

## 2. E2E 执行命令与耗时

```bash
ANDROID_ADB_SERVER_PORT=5041 python3 tools/emulator-e2e/run_round.py \
  --serial emulator-5556 --out docs/e2e/rounds/round-025 \
  --baseline docs/e2e/rounds/round-024/summary.json \
  --known-defects docs/e2e/rounds/round-024/defects.json
```

- 开始：`2026-12-23T06:02:10`（summary `started_at`）；结束：`2026-12-23T06:12:25`；墙钟 **615s**；进程退出码 **0**（`overall=UNVERIFIED`，因 2 步数据态 UNVERIFIED，无 FAIL）。
- 前置：设备 `adb shell id` 为 `uid=0(root)`（无需 `adb root`）；运行前确认无其它 `run_round` 进程；`docs/e2e/rounds/round-025` 在安装与 E2E 启动时均不存在
  （`run_round.py` 对非空 `--out` 拒绝防混轮，安装证据先写于 `/tmp/round025-precheck/` 再恢复至 `evidence/`，时间戳为安装时实测值）。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`asserts/`、`dumps/`、`screenshots/`、`logs/`、`evidence/`。

## 3. 23 步结果

| 步 | 名称 | 判定 | 断言 P/F/U | 耗时 | 备注 |
|---|---|---|---|---|---|
| 00 | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | **PASS** | 11/0/0 | 12s | `network_reachability` PASS；`crash_baseline` N=2；build_clean PASS，sha256=e0b6a337… |
| 01 | 首页默认页（推荐） | PASS | 4/0/0 | 10s | 首页 tab 锚点命中 |
| 02 | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 12s | pixel_diff 命中 |
| 03 | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6s | 气泡行（服务端数据驱动）无「历史/收藏」气泡——入口不存在≠入口坏，dump 已留档（与 round-024 一致） |
| 04 | 气泡「个人中心」→MineActivity 个人中心页 | PASS | 11/0/0 | 18s | setting grid 全渲染；activity MineActivity → BACK 回 MainActivity |
| 05 | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 21s | HistoryActivity，rail 命中 |
| 06 | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 32s | 收藏模式选中，计数可见 |
| 07 | 搜索页初始态 | UNVERIFIED | 6/0/1 | 15s | `deep_text:搜索页动态区:猜你想搜` **UNVERIFIED**（动态内容缺失，数据驱动区块不判 FAIL）；其余 6 条断言 PASS，dump 已留档（`大家都在搜` 命中） |
| 08 | 搜索关键词结果 | PASS | 5/0/0 | 26s | 关键词上屏，结果视觉变化 |
| 09 | 分区管理页（只读） | PASS | 4/0/0 | 23s | 分类行 9 个命中 |
| 10 | 直播广场页 | PASS | 4/0/0 | 9s | 直启 LiveSquareActivity |
| 11 | 直播广场→直播间播放 | PASS | 4/0/0 | 62s | `playback_screens` / `playback_metrics:直播解码会话` PASS |
| 12 | VOD 播放（首页首卡） | PASS | 5/0/0 | 59s | `playback_screens` / `playback_metrics:VOD解码会话` PASS |
| 13 | 播放器控制条唤出 | PASS | 4/0/0 | 34s | 菜单命中，VOD 形态 |
| 14 | 播放器设置面板 | PASS | 4/0/0 | 41s | 设置面板官方 5 行全命中 |
| 15 | 关于页 | PASS | 5/0/0 | 19s | 经 MineActivity setting grid 关于项进入 AboutActivity；`about_anchors` 全命中 |
| 16 | 用户协议页 | PASS | 5/0/0 | 21s | 经 About 页用户协议进入 LegalTextActivity；`legal_anchors` 全命中 |
| 17 | 首页两段 BACK（go2Top→退出确认弹窗） | PASS | 7/0/0 | 23s | 两段 BACK 全部断言 PASS |
| 18 | 登录页三模式（扫码/手机号/账号密码） | PASS | 8/0/0 | 16s | 直启 LoginActivity，只切模式不登录；三面板全 PASS；末尾 BACK 回首页 |
| 19 | 个人中心 Phase 2 四入口（网络诊断/帮助与反馈/协议&隐私保护/扫码投屏） | **PASS** | 10/0/0 | 50s | 四入口依次进入 NetDiagnosis/HelpFeedback/ScrollableWebView/WebViewActivity 并 BACK 回首页；`no_new_crash` PASS（仅页面进入级，type1 内容见 §6 轻量复核） |
| 20 | 通知中心直启页面（code14 仅页面级） | **PASS** | 6/0/0 | 18s | 直启 NotificationCenterActivity，标题+Tab 齐备、列表容器在场、DPAD_RIGHT 切「预约提醒」选中，BACK 回首页 |
| 21 | 设置页四 tab（播放/隐私/高级/分区管理） | **PASS** | **10/0/0** | **37s** | `setting_tabs` 四 tab 齐备；`setting_play_default` 默认播放 pane；`setting_privacy_state` 隐私 pane 终态 list；`setting_advanced_dialog`（alertTitle「关闭个性化内容推荐」+「保持现状」/「关闭」）+ `setting_advanced_keep`；`setting_category_nav` 分区管理 → RegionManageActivity + `setting_category_back` BACK 回 SettingActivity；末尾 BACK 回首页 |
| 22 | **播放实验室页（code6：倍速/4K chip + 脏检查对话框 + 恢复默认）** | **PASS** | **10/0/0** | **35s** | `playerlab_open`「播放实验室」入口达 PlayerLabActivity；`playerlab_rows` 标题+「倍速/4K」+「恢复默认配置」齐备；`playerlab_reset_initial`/`playerlab_toggle`（倍速「开启」chip）/`playerlab_dirty_dialog`（alertTitle「提示」+「确定」/「重新设置」）/`playerlab_dismissed`/`playerlab_reset`/`playerlab_reset_back`（reset 后 BACK 直回 MineActivity）/`activity` 回 MainActivity/`no_new_crash`（2→2）全 PASS |

## 4. 与 Round-024 对比

| 维度 | Round-024 | Round-025 | 变化 |
|---|---|---|---|
| 步骤 | PASS 21 / FAIL 0 / UNVERIFIED 2（23 步） | **PASS 21 / FAIL 0 / UNVERIFIED 2（23 步）** | 一致 |
| 断言 | P140 / F0 / U2（142 条） | **P140 / F0 / U2（142 条）** | 一致 |
| overall / exit_code | UNVERIFIED / 0 | **UNVERIFIED / 0** | 一致 |
| defects.json / NEW_DEFECTS（E2E 23 步） | 0 个 | **0 个** | 一致 |
| 工具 selftest | run_round 459/459、pngstat 12/12 | **run_round 459/459、pngstat 12/12** | 一致 |
| 单测 | 940/0/0/0 | **941/0/0/0** | **+1** |
| step 00 | PASS（11/0/0，12s） | **PASS（11/0/0，12s）** | build_clean 新 sha256=e0b6a337… |
| step 03 / 07 | UNVERIFIED（数据态） | UNVERIFIED（数据态） | 一致 |
| step 19 / 20 / 21 / 22 | PASS（P10 / P6 / P10 / P10） | **PASS（P10 / P6 / P10 / P10）** | 保持 |
| APK | 7,873,695 B / `fdf2d6d97ade…` | **7,873,586 B / `e0b6a3373915…`** | **−109 B** |
| E2E 耗时 | 618s | **615s** | −3s |
| HelpFeedback type1（复核） | 不崩但 6 分类零宽、不可切换、HTML 直显（残留缺陷） | **6 分类非零宽 378/379 px、可切换、HTML 渲染正常** | **修复确认 ✓** |
| 冷态直启 HelpFeedback | PASS（COLD，无 Prefs.init 崩溃） | **PASS**（COLD，TotalTime=427） | 保持 |
| dropbox data_app_crash | 2（21:29:48 / 21:30:09） | **2（同两条，无新增）** | 保持 |

## 5. 缺陷与 UNVERIFIED 说明

- **E2E 23 步：FAIL 0，NEW_DEFECT 0。** `defects.json` 为空数组，`defects.md` 无 App 缺陷、无工具/环境问题。
  23 条 `no_new_crash` 全部 PASS（dropbox 目标包崩溃 2→2）。
- **UNVERIFIED（2 步，数据态，非缺陷）**：
  - step 03：当前气泡行（服务端数据驱动）无「历史/收藏」气泡，`bubble_histfav_entry` UNVERIFIED（「入口不存在≠入口坏」），dump 已留档。
  - step 07：动态区「猜你想搜」缺失（数据驱动区块，接口/数据态可能不含），`deep_text:搜索页动态区:猜你想搜` UNVERIFIED；其余 6 条断言 PASS，「大家都在搜」命中，dump 与截图已留档。
- 未重试掩盖任何 FAIL/UNVERIFIED；E2E 内置重试/补拍均按工具判据执行，原始产物保留在 `screenshots/`、`dumps/`、`asserts/`。
- 本轮无补充残留缺陷：round-024 的 type1 零宽/不可切换残留缺陷经 §6 轻量复核确认已消除。

## 6. type1 轻量复核（E2E 之后，2026-12-23 06:12–06:13 CST）

明细见 `evidence/type1-recheck.md`，dumps/截图在 `evidence/type1-dumps/`（01–04）与
`evidence/type1-screenshots/`（01–03）。

- **冷启**：`am start -W -n com.wintersold1er.bilitv/.HelpFeedbackActivity` → `Status: ok`、
  `LaunchState: COLD`、`TotalTime: 427`；等 3s dump（`01-initial.xml`）前台 HelpFeedbackActivity。
- **tap「快捷反馈」tab**（中心 172,164）等 2s → dump `02-after-tab.xml`：
  8 个 tab 齐备；`help_feedback_grid` `[100,311][1280,481]`，**6 分类全部非零宽、focusable+clickable**——
  播放卡顿 `[100,311][478,385]`（宽 378，selected=true）、音画不同步 `[500,311][879,385]`（379）、
  黑屏 花屏 `[901,311][1280,385]`（379）、频繁加载失败 `[100,408][478,481]`（378）、
  闪退、设备响应慢 `[500,408][879,481]`（379）、无法播放 `[901,408][1280,481]`（379）；
  `help_feedback_doc` 为 index 0 文案，已 HTML 渲染（无 `&lt;br&gt;`/`&lt;font&gt;` 字面量）。
- **tap「音画不同步」**（689,348）等 1s → dump `03-after-audio-sync.xml`：
  选中态迁移至「音画不同步」，doc **切换**为「后台进程占用等原因可能导致此问题…」4 条解决方案文案；
  前台仍 HelpFeedbackActivity，无崩溃。
- **收尾**：BACK → Launcher（冷启无回退栈）；`am start -W` 回 MainActivity（WARM，TotalTime=217）；
  `uname` 计数 1、值 `lsCoco`；dropbox `data_app_crash` 复核前后均为 **2**（21:29:48 / 21:30:09，无新增）。

## 7. 设备终态

- 2026-12-23 06:13:23 CST（见 `evidence/00-final-state.txt`）：前台 `com.wintersold1er.bilitv/.MainActivity`；`uid=0(root)`。
- `uname_count=1`、`uname_value=lsCoco`；`firstInstallTime=2026-12-18 04:02:31` 不变；`lastUpdateTime=2026-12-22 22:02:03`；versionName=`0.10.0-beta`，versionCode=`10010`；设备 `base.apk` sha256 与本地一致（`e0b6a337…`）。
- E2E 全程 23 条 `no_new_crash` 全部 PASS（2→2）；type1 复核期间 dropbox 无新增崩溃（2→2）。
- 本轮未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER(26)，未 `adb kill-server`。
