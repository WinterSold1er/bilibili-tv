# Round-013 模拟器全功能 E2E 回归报告

> 结论：**19 步全量执行完成，exit_code=0（`overall=UNVERIFIED`，仅 2 步数据态 UNVERIFIED）**。步骤 **PASS 17 / FAIL 0 / UNVERIFIED 2**；
> 断言合计 **P104 / F0 / U2**（共 106 条）；`defects.json` **0 个缺陷**（App 缺陷 0、工具/环境问题 0）。
> 与 Round-012 基线（19 步，PASS 13 / FAIL 2 / UNVERIFIED 4，P93/F4/U4，`defects.json` 4 个 NEW_DEFECT，exit_code=1）相比：
> **round-012 的全部 4 个 FAIL/NEW_DEFECT 均消除**——step 04 由 FAIL（P9/F3/U0，顶部 dump 锚点 3 条）修复为 **PASS（P11/F0/U0）**，
> step 12 由 FAIL（`playback_screens` 首帧 uniform）修复为 **PASS（P5/F0/U0，两帧均非黑）**，
> step 15/16 由 UNVERIFIED（tap 关于 5s 内未达目标页）修复为 **PASS**（经 MineActivity setting grid 关于项 → AboutActivity；
> 经 About 页用户协议 → LegalTextActivity）；step 10/11、17、18 保持 PASS。
> 剩余 2 个 UNVERIFIED 均为数据态（step 03 气泡行无历史/收藏、step 07「猜你想搜」缺失），与 round-012 一致，不判 FAIL。
> 本轮验证对象为工作树中**未提交**的整改（个人中心重建、Mine 点击转发修复、BiliClient tv_brand、登录三模式、E2E 工具 19 步整改，见 §8），
> 未修改任何应用代码、测试或 E2E 工具链，未 `git commit/push`；无 FAIL/NEW_DEFECT 可掩盖，UNVERIFIED 按工具原始结果保留。

## 1. 构建、测试与部署

| 项 | 值 |
|---|---|
| 工具链 selftest | `run_round.py --selftest` → **SELFTEST: 409/409 通过**（exit=0，2026-12-22 22:29:32→22:29:45 CST）；`pngstat.py --selftest` → **SELFTEST: 12/12 通过**（exit=0） |
| 单测 | `./gradlew :app:processDebugResources :app:cleanTestDebugUnitTest :app:testDebugUnitTest --offline --no-build-cache --rerun-tasks` → **BUILD SUCCESSFUL in 6s**（22 actionable tasks: 22 executed，实跑非 FROM-CACHE）；**tests=741 failures=0 errors=0 skipped=0**（56 个 XML），相对 round-012（738）新增 3 条 |
| 发布构建 | `./gradlew :app:assembleRelease --offline` → **BUILD SUCCESSFUL in 7s**（44 actionable tasks: 15 executed, 1 from cache, 28 up-to-date），2026-12-22 22:30:04→22:30:11 CST |
| APK | `app/build/outputs/apk/release/app-release.apk`，7,749,210 B，sha256 `2e44112d4be9012415554d749652de3fd077c3d2580d48de6bc0ce41fd816c80`（mtime 2026-12-22 22:30）；**与 round-012 不同**（7,748,917 B / `86bdc108e64a…`），因本轮整改已重打包；轮内 step 00 `build_clean` PASS（sha256=`2e44112d4be90124…`），`evidence/app-base.apk` 留档，设备 `base.apk` sha256 与本地一致 |
| 覆盖安装 | `ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556 install -r app/build/outputs/apk/release/app-release.apk` → `Performing Streamed Install / Success`（INSTALL_EXIT=0），2026-12-22 22:31:56 CST（未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER） |
| 登录态保留 | `bilitv_auth.xml` 中 `name="uname"` 值为 `lsCoco`：安装前计数 1、安装后计数 1（仅校验 uname 键与计数，未输出 token/SESSDATA/cookie，见 `evidence/00-pre-install-login.txt` / `00-post-install-login.txt`）；`firstInstallTime=2026-12-18 04:02:31` 安装前后不变；`lastUpdateTime` 由 `2026-12-22 13:58:24` 更新为 `2026-12-22 14:31:56`（设备本地时区 UTC） |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25）；`build_clean` PASS（3 dex + 0 so + resources.arsc，关键字 `INSTRUMENT|instrLog|instrument4003|FAULT-INJECT` 无命中） |

构建与单测原始输出摘要见 `evidence/build-and-tests.txt`。

## 2. E2E 执行命令与耗时

```bash
ANDROID_ADB_SERVER_PORT=5041 python3 tools/emulator-e2e/run_round.py \
  --serial emulator-5556 --out docs/e2e/rounds/round-013 \
  --baseline docs/e2e/rounds/round-012/summary.json \
  --known-defects docs/e2e/rounds/round-012/defects.json
```

- 开始：`2026-12-22T22:32:05`；结束：`2026-12-22T22:40:04`；墙钟 **479s**；进程退出码 **0**（`overall=UNVERIFIED`，因 2 步数据态 UNVERIFIED，无 FAIL）。
- 前置：设备 `adb shell id` 为 `uid=0(root)`（无需 `adb root`）；运行前确认无其它 `run_round` 进程（`/tmp/emulator-e2e-emulator-5556.lock` 内 pid 3881008 已不存在，属残留锁文件）；`docs/e2e/rounds/round-013` 预检时不存在。
- `--out` 说明：`run_round.py` 拒绝已存在且非空的 `--out` 目录（防混轮）。本轮安装前后证据先暂存 `/tmp/round013-evidence/`，E2E 完成后再并回 `docs/e2e/rounds/round-013/evidence/`，内容未改动。
- 通道状态：`logcat/dropbox/media_metrics/screencap/uiautomator` 全部 **OK**（step 00）；全程 dropbox 目标包崩溃计数 0→0（18 条 `no_new_crash` 全部 PASS）。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`asserts/`、`dumps/`、`screenshots/`、`logs/`、`evidence/`。

## 3. 19 步结果

| 步 | 名称 | 判定 | 断言 P/F/U | 耗时 | 备注 |
|---|---|---|---|---|---|
| 00 | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | PASS | 11/0/0 | 13s | build_clean PASS，sha256=2e44112d… |
| 01 | 首页默认页（推荐） | PASS | 4/0/0 | 11s | 首页 tab 锚点命中 |
| 02 | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 12s | pixel_diff 命中 |
| 03 | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6s | 气泡行（服务端数据驱动）无「历史/收藏」气泡——入口不存在≠入口坏，dump 已留档（与 round-012 一致） |
| 04 | 气泡「个人中心」→MineActivity 个人中心页 | **PASS** | 11/0/0 | 18s | **round-012 FAIL 修复**：顶部+下滚后 `mine_anchor:settings_title`「常用功能」/`setting_rv`/`setting_grid` 全 PASS；`mine_scroll:grid_visible` PASS（MEANDIFF=33.82）；`mine_no_legacy` PASS（顶部+滚动 dump 均无旧覆盖页 rid）；activity MineActivity → BACK 回 MainActivity |
| 05 | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 21s | HistoryActivity，rail 命中 |
| 06 | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 32s | 收藏模式选中，计数可见 |
| 07 | 搜索页初始态 | UNVERIFIED | 6/0/1 | 15s | `deep_text:搜索页动态区:大家都在搜` **PASS**；`猜你想搜` 仍 UNVERIFIED（动态内容缺失，数据驱动区块不判 FAIL）；静态区 / 软键盘区域 PASS；dump `dumps/07-search.xml`、截图 `screenshots/07-search-page.png` 已留档 |
| 08 | 搜索关键词结果 | PASS | 5/0/0 | 27s | 关键词上屏，结果视觉变化 |
| 09 | 分区管理页（只读） | PASS | 4/0/0 | 23s | 分类行命中 |
| 10 | 直播广场页 | PASS | 4/0/0 | 9s | 直启 LiveSquareActivity，`deep_text`「全部推荐」命中（保持） |
| 11 | 直播广场→直播间播放 | PASS | 4/0/0 | 64s | `playback_screens` 工具内置重试后起播非黑（retry PASS）；`playback_metrics:直播解码会话` PASS（新增 22 条，解码类 2 / 播放会话类 19，codecs `OMX.google.h264.decoder`/`aac.decoder`）（保持） |
| 12 | VOD 播放（首页首卡） | **PASS** | 5/0/0 | 62s | **round-012 FAIL 修复**：`playback_screens` 两帧均 PASS（`12-player-vod.png` mean=138.994 stddev=64.974；`12-player-vod-2.png` mean=57.292 stddev=68.304）；`playback_metrics:VOD解码会话` PASS（新增 20 条，解码类 2 / 播放会话类 17，codecs `OMX.google.h264.decoder`/`aac.decoder`）；`content_type_vod_form` PASS |
| 13 | 播放器控制条唤出 | PASS | 4/0/0 | 35s | 菜单命中，VOD 形态 |
| 14 | 播放器设置面板 | PASS | 4/0/0 | 40s | 设置面板官方 5 行全命中 |
| 15 | 关于页 | **PASS** | 5/0/0 | 19s | **round-012 UNVERIFIED 修复**：经 MineActivity setting grid 关于项进入 AboutActivity；`about_anchors` 全命中（`about_title`「关于我们」/`about_body`/`btn_about_agreement`「用户协议」/`about_version`）；BACK 回 MineActivity |
| 16 | 用户协议页 | **PASS** | 5/0/0 | 21s | **round-012 UNVERIFIED 修复**：先经 MineActivity 进入 AboutActivity，再经 About 页用户协议进入 LegalTextActivity；`legal_anchors` 全命中（`legal_title`「用户协议」/`legal_scroll`/`legal_body`） |
| 17 | 首页两段 BACK（go2Top→退出确认弹窗） | **PASS** | 7/0/0 | 23s | **两段 BACK 全部断言 PASS**（保持）：`back_precondition`（起始焦点 row_card_root）→ 第 1 次 BACK `back_go_top_official` PASS → 第 2 次 BACK 退出弹窗 `exit_dialog` PASS，`pixel_diff:退出弹窗出现` MEANDIFF=20.0 ≥ 2.0 |
| 18 | 登录页三模式（扫码/手机号/账号密码） | **PASS** | 8/0/0 | 16s | 直启 LoginActivity，只切模式不登录；`deep_text:login_modes` 三项全命中；`login_panel:qr/sms/account` 各面板可见/隐藏 id 全 PASS；末尾 BACK 回首页（MainActivity）（保持） |

## 4. 与 Round-012 对比

| 维度 | Round-012 | Round-013 | 变化 |
|---|---|---|---|
| 步骤 | PASS 13 / FAIL 2 / UNVERIFIED 4（19 步） | **PASS 17 / FAIL 0 / UNVERIFIED 2（19 步）** | step 04、12 修复为 PASS；step 15、16 修复为 PASS；UNVERIFIED 仅剩数据态 03、07 |
| 断言 | P93 / F4 / U4（101 条） | **P104 / F0 / U2（106 条）** | +11 PASS、−4 FAIL、−2 UNVERIFIED |
| overall / exit_code | FAIL / 1 | **UNVERIFIED / 0** | 改善（无 FAIL） |
| defects.json / NEW_DEFECTS | 4 个（step 04 ×3 medium、step 12 ×1 high） | **0 个** | 全部消除 |
| 工具 selftest | run_round 388/388、pngstat 12/12 | **run_round 409/409**、pngstat 12/12 | run_round 新增 21 个用例，全部通过 |
| 单测 | 738/0/0/0 | **741/0/0/0** | 新增 3 条，0 failures |
| step 04 MineActivity | FAIL（P9/F3/U0） | **PASS（P11/F0/U0）** | 滚动后锚点判据生效，`mine_no_legacy` PASS |
| step 12 VOD | FAIL（P4/F1/U0） | **PASS（P5/F0/U0）** | 两帧均非黑，解码证据 20 条 |
| step 15 / 16 | UNVERIFIED（P1/U1，19s / 25s） | **PASS（P5/F0/U0，19s / 21s）** | Mine 点击转发修复后导航打通 |
| step 10 / 11 直启页面测试 | PASS（9s / 63s） | PASS（9s / 64s） | 持续通过 |
| step 17 两段 BACK | 全部 PASS（MEANDIFF=17.688） | 全部 PASS（MEANDIFF=20.0） | 持续通过 |
| step 18 登录三模式 | PASS（P8/F0/U0） | PASS（P8/F0/U0） | 持续通过 |
| step 07 动态区 | 「大家都在搜」PASS、「猜你想搜」UNVERIFIED（P6/U1） | 「大家都在搜」PASS、「猜你想搜」UNVERIFIED（P6/U1） | 一致，数据态 |
| step 03 气泡入口 | UNVERIFIED（P1/U1） | UNVERIFIED（P1/U1） | 一致，数据态 |
| APK | 7,748,917 B / `86bdc108e64a…` | **7,749,210 B / `2e44112d4be9…`** | 整改后重打包 |

## 5. 缺陷与 UNVERIFIED 说明

- **FAIL：0。NEW_DEFECT：0。** `defects.json` 为空数组，`defects.md` 无 App 缺陷、无工具/环境问题。round-012 的
  `EMU-04-mine-anchor-settings-title` / `EMU-04-mine-anchor-setting-rv` / `EMU-04-mine-anchor-setting-grid` /
  `EMU-12-playback-screens` 在本轮对应断言全部 PASS，未复现。
- **UNVERIFIED（2 步，数据态，非缺陷）**：
  - step 03：当前气泡行（服务端数据驱动）无「历史/收藏」气泡，入口不存在≠入口坏；`bubble_histfav_entry` UNVERIFIED、`no_new_crash` PASS，dump 已留档。
  - step 07：动态区「猜你想搜」全部缺失（数据驱动区块，接口/数据态可能不含），`deep_text:搜索页动态区:猜你想搜` UNVERIFIED；「大家都在搜」PASS，其余 6 条断言 PASS，dump 与截图已留档。
- 未重试掩盖任何 FAIL/UNVERIFIED；step 11/12 的补拍/重试仅按工具内置判据逻辑执行，原始产物（首帧与重试帧）均保留在 `screenshots/`、`dumps/`、`asserts/`。

## 6. 设备终态

- 2026-12-22 22:40:15 CST（见 `evidence/00-final-state.txt`）：前台 `com.wintersold1er.bilitv/.MainActivity`；`uid=0(root)`。
- `uname_count=1`、`uname_value=lsCoco`；`firstInstallTime=2026-12-18 04:02:31` 不变；`lastUpdateTime=2026-12-22 14:31:56`；versionName=`0.10.0-beta`，versionCode=`10010`。
- dropbox 最新条目 `2026-12-22 12:55:13 system_server_strictmode`（UTC），早于本轮 E2E 开始 `2026-12-22T22:32:05` CST（14:32 UTC），与轮内基线 `evidence/00-dropbox-list.txt` 一致；全程 18 条 `no_new_crash` 全 PASS（0→0），未见本轮新增目标包崩溃。
- 本轮未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER(26)，未 `adb kill-server`。

## 7. 证据清单

- `summary.json` / `summary.tsv` / `results.jsonl` / `run.log`：19 步判定、断言与原始日志（`SUMMARY steps=19 PASS=17 FAIL=0 UNVERIFIED=2 overall=UNVERIFIED exit_code=0`）。
- `defects.json` / `defects.md`：0 缺陷。
- `asserts/`：每步断言 TSV；`dumps/`：每步 uiautomator dump；`screenshots/`：每步截图（含 step 12 两帧、step 04 顶部/下滚）。
- `evidence/00-pre-install-login.txt` / `00-post-install-login.txt`：安装前后 uname 计数/值、version、firstInstallTime/lastUpdateTime、本地与设备 base.apk sha256（无凭据明文）。
- `evidence/00-final-state.txt`：终态前台、uname、安装时间、dropbox 最新条目。
- `evidence/build-and-tests.txt`：selftest（409/409、12/12）、单测（741/0/0/0）、Release 构建与 APK sha256、保数据安装与 E2E 汇总。
- `evidence/00-apk-info.txt`、`evidence/app-base.apk`：轮内 APK 留档与 `build_clean` 扫描结果；`evidence/00-dropbox-list.txt`、`00-health.log`、`00-logcat-probe.txt`、`00-screen-probe.png`：轮内通道基线。

## 8. 本轮新改动摘要（工作树未提交，HEAD 仍为 7bb7d29）

- 个人中心重建：新增 `MineActivity` / `MinePageLogic` / `activity_mine.xml` / `item_setting.xml` 等，`MainActivity` 气泡「个人中心」转发至 MineActivity；step 04 滚动后设置区锚点与 `mine_no_legacy` 判定据此恢复。
- Mine 点击转发修复：setting grid（含「关于」）点击可达 AboutActivity；step 15/16 导航链（Mine → About → LegalText）打通。
- 登录三模式：新增 `LoginModeStateMachine` / `LoginBusyState` 等，`LoginActivity` 扫码/手机号/账号密码三面板；step 18 持续 PASS。
- `BiliClient` tv_brand 修复；`TvAuth*` / `Tv*Client` / `PassportCrypto` 等 TV 登录相关改动；单测新增 `LoginModesTest` / `MinePageTest` / `PassportCryptoTest` 等（738 → 741）。
- E2E 工具整改：`tools/emulator-e2e/run_round.py` 19 步判据更新（step 04 滚动后锚点、step 12 补拍两帧、step 15/16 经 Mine 导航、step 17/18 判据），selftest 388 → **409** 用例。
- 验证方式：本轮仅运行 selftest / 单测 / Release 构建 / 保数据安装 / 全量 E2E 并留档，未修改任何源码、测试或工具链文件，未 `git commit/push`。
