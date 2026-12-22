# Round-011 模拟器全功能 E2E 回归报告

> 结论：**18 步全量执行完成，exit_code=0（`overall=UNVERIFIED`）**。步骤 **PASS 14 / FAIL 0 / UNVERIFIED 4**；
> 断言合计 **P83 / F0 / U4**（共 87 条）；`defects.json` **0 个缺陷**（App 缺陷 0、工具/环境问题 0）。
> 与 Round-010 基线（13 PASS / 0 FAIL / 5 UNVERIFIED，P82/F0/U5，`defects.json` 0 个缺陷，exit_code=0）相比：
> **step 11 由 UNVERIFIED（P3/U1）改善为 PASS（P4/F0/U0）**——直播间 `playback_screens` 在工具内重试后起播画面非黑（mean=71.593）、
> `playback_metrics:直播解码会话` PASS（新增 22 条，解码类 2 / 播放会话类 19）；其余判定一致。
> step 07 维持 UNVERIFIED（P6/U1）：`deep_text:搜索页动态区:大家都在搜` **PASS**，
> `deep_text:搜索页动态区:猜你想搜` 仍 UNVERIFIED（`hot_guess` 数据当前为空，数据态属实，不判 FAIL）；
> step 17 两段 BACK 全部断言 PASS（`back_precondition` / `back_go_top_official` / `exit_dialog` / `pixel_diff:退出弹窗出现` MEANDIFF=32.519）；
> step 11/12/13/14 播放/菜单/设置回归无 FAIL。
> 本轮验证对象为工作树中**未提交**的新改动（线路(14)直播+VOD 多线路实现 + 重 prepare 保位修复，见 §8），
> 未修改任何应用代码、测试或 E2E 工具链；UNVERIFIED 未重试掩盖，原始产物已保留。

## 1. 构建、测试与部署

| 项 | 值 |
|---|---|
| 工具链 selftest | `run_round.py --selftest` → **SELFTEST: 379/379 通过**（exit=0，2026-12-22 20:02:10→20:02:23 CST）；`pngstat.py --selftest` → **SELFTEST: 12/12 通过**（exit=0） |
| 单测 | `./gradlew :app:processDebugResources :app:testDebugUnitTest --offline` → **BUILD SUCCESSFUL**；首次 20:02:26→20:02:27 为 UP-TO-DATE，追加 `:app:cleanTestDebugUnitTest :app:testDebugUnitTest --offline --no-build-cache` 真实重跑 20:02:29→20:02:32 CST，**tests=655 failures=0 errors=0 skipped=0**（52 个 XML） |
| 发布构建 | `./gradlew :app:assembleRelease` → **BUILD SUCCESSFUL in 38s**（44 actionable tasks: 16 executed, 1 from cache, 27 up-to-date），2026-12-22 20:02:35→20:03:14 CST |
| APK | `app/build/outputs/apk/release/app-release.apk`，7,715,142 B，sha256 `bdc2f7eae1ed090451a9a73c0ea81885ecb9feeb91f94d93bfac0d14d3752d01`（mtime 2026-12-22 20:02:45 +0800）；**与 round-010 不同**（7,709,582 B / `945872d6…`），因本轮含未提交新改动已重打包；轮内 step 00 `build_clean` PASS，`evidence/app-base.apk` 留档，设备 `base.apk` sha256 与本地一致 |
| 覆盖安装 | `ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556 install -r app/build/outputs/apk/release/app-release.apk` → `Performing Streamed Install / Success`，2026-12-22 20:03:30 CST（未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER） |
| 登录态保留 | `bilitv_auth.xml` 中 `name="uname"` 值为 `lsCoco`：安装前计数 1、安装后计数 1（仅校验 uname 键与计数，未输出 token/SESSDATA/cookie，见 `evidence/00-pre-install-login.txt` / `00-post-install-login.txt`）；`firstInstallTime=2026-12-18 04:02:31` 安装前后不变；`lastUpdateTime` 由 `2026-12-22 10:57:00` 更新为 `2026-12-22 12:03:30`（设备本地时区 UTC） |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25）；`build_clean` PASS（3 dex + 0 so + resources.arsc，关键字 `INSTRUMENT|instrLog|instrument4003|FAULT-INJECT` 无命中） |

构建与单测原始输出摘要见 `evidence/build-and-tests.txt`。

## 2. E2E 执行命令与耗时

```bash
ANDROID_ADB_SERVER_PORT=5041 python3 tools/emulator-e2e/run_round.py \
  --serial emulator-5556 --out docs/e2e/rounds/round-011 \
  --baseline docs/e2e/rounds/round-010/summary.json \
  --known-defects docs/e2e/rounds/round-010/defects.json
```

- 开始：`2026-12-22T20:03:39`；结束：`2026-12-22T20:11:06`；墙钟 **447s**；进程退出码 **0**（`overall=UNVERIFIED`，因 4 个步骤 UNVERIFIED、无 FAIL）。
- 前置：设备 `adb shell id` 为 `uid=0(root)`（无需 `adb root`）；运行前确认无其它 `run_round` 进程（`/tmp/emulator-e2e-emulator-5556.lock` 内 pid 3640271 已不存在，属残留锁文件）；`docs/e2e/rounds/round-011` 预检时不存在。
- `--out` 说明：`run_round.py` 拒绝已存在且非空的 `--out` 目录（防混轮）。本轮安装前后证据先暂存 `/tmp/round011-evidence/`，E2E 完成后再并回 `docs/e2e/rounds/round-011/evidence/`，内容未改动。
- 通道状态：`logcat/dropbox/media_metrics/screencap/uiautomator` 全部 **OK**（step 00）；全程 dropbox 目标包崩溃计数 0→0（`no_new_crash` 全部 PASS）。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`asserts/`、`dumps/`、`screenshots/`、`logs/`、`evidence/`。

## 3. 18 步结果

| 步 | 名称 | 判定 | 断言 P/F/U | 耗时 | 备注 |
|---|---|---|---|---|---|
| 00 | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | PASS | 11/0/0 | 12s | build_clean PASS，sha256=bdc2f7ea… |
| 01 | 首页默认页（推荐） | PASS | 4/0/0 | 10s | 首页 tab 锚点命中 |
| 02 | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 12s | pixel_diff=31.142 |
| 03 | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6s | 气泡行（服务端数据驱动）无「历史/收藏」气泡——入口不存在≠入口坏，dump 已留档 |
| 04 | 气泡「个人中心」→我的覆盖页 | PASS | 6/0/0 | 22s | 顶部 VIP 卡 / 底部会员影视榜命中 |
| 05 | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 21s | HistoryActivity，rail 命中 |
| 06 | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 32s | 收藏模式选中，计数可见 |
| 07 | 搜索页初始态 | UNVERIFIED | 6/0/1 | 15s | `deep_text:搜索页动态区:大家都在搜` **PASS**；`猜你想搜` 仍 UNVERIFIED（`hot_guess` 数据为空）；静态区 / 软键盘区域 PASS；dump `dumps/07-search.xml`、截图 `screenshots/07-search-page.png` 已留档 |
| 08 | 搜索关键词结果 | PASS | 5/0/0 | 27s | 关键词上屏，结果视觉变化 |
| 09 | 分区管理页（只读） | PASS | 4/0/0 | 23s | 分类行命中 |
| 10 | 直播广场页 | PASS | 4/0/0 | 22s | 「全部推荐」命中 |
| 11 | 直播广场→直播间播放 | **PASS** | 4/0/0 | 76s | **由 round-010 UNVERIFIED 改善为 PASS**：`playback_screens` 首帧非黑 mean=81.852、第二帧近黑（mean=0.212）、工具内重试后起播画面非黑 mean=71.593；`playback_metrics:直播解码会话` PASS（新增 22 条，解码类 2 / 播放会话类 19，codecs `OMX.google.h264.decoder`/`aac.decoder`） |
| 12 | VOD 播放（首页首卡） | PASS | 5/0/0 | 59s | 播放画面非黑（mean≈79.1 / 41.8），VOD 形态菜单，解码证据 20 条 |
| 13 | 播放器控制条唤出 | PASS | 4/0/0 | 34s | 菜单命中，清晰度 label='720P 高清'，VOD 形态 |
| 14 | 播放器设置面板 | PASS | 4/0/0 | 40s | 设置面板官方 5 行全命中（含「线路」行） |
| 15 | 关于页 | UNVERIFIED | 1/0/1 | 0s | 官方 VIP 中心页无「关于我们」入口，AboutActivity 无官方 UI 导航路径（与 round-010 相同） |
| 16 | 用户协议页 | UNVERIFIED | 1/0/1 | 0s | 官方 VIP 中心页无「用户协议」入口，LegalTextActivity 无官方 UI 导航路径（与 round-010 相同） |
| 17 | 首页两段 BACK（go2Top→退出确认弹窗） | **PASS** | 7/0/0 | 23s | **两段 BACK 全部断言 PASS**：`back_precondition`（起始焦点 row_card_root）→ 第 1 次 BACK `back_go_top_official` PASS（无弹窗 + 焦点落顶栏 tab_item）→ 第 2 次 BACK 退出弹窗 `exit_dialog` PASS（双 id 判据 + 取消/确定文案），`pixel_diff:退出弹窗出现` MEANDIFF=32.519 ≥ 2.0 |

## 4. 与 Round-010 对比

| 维度 | Round-010 | Round-011 | 变化 |
|---|---|---|---|
| 步骤 | PASS 13 / FAIL 0 / UNVERIFIED 5 | PASS 14 / FAIL 0 / UNVERIFIED 4 | step 11 改善为 PASS |
| 断言 | P82 / F0 / U5 | P83 / F0 / U4 | step 11 +1 PASS、-1 UNVERIFIED |
| overall / exit_code | UNVERIFIED / 0 | UNVERIFIED / 0 | 一致 |
| defects.json / NEW_DEFECTS | 0 个缺陷 | 0 个缺陷 | 一致 |
| step 07 动态区 | 「大家都在搜」PASS、「猜你想搜」UNVERIFIED（P6/U1） | 「大家都在搜」PASS、「猜你想搜」UNVERIFIED（P6/U1） | 一致，「猜你想搜」仍因 `hot_guess` 数据为空属数据态 |
| step 17 两段 BACK | 全部 PASS（MEANDIFF=49.871） | 全部 PASS（MEANDIFF=32.519） | 持续通过 |
| step 11 | UNVERIFIED（黑帧 + dump 通道不可用，P3/U1） | **PASS**（工具内重试后起播非黑，P4/F0/U0） | **改善** |
| step 12/13/14 | 全部 PASS | 全部 PASS | 线路(14)多线路改动未引入播放/菜单/设置回归 |
| 单测 | 617/0/0/0 | **655/0/0/0** | +38（新增 PlayerLiveVodLineTest / PlayerReprepareRestoreTest 等） |
| 工具链 selftest | 379/379、12/12 | 379/379、12/12 | 一致 |
| APK | 7,709,582 B，sha256 `945872d6…` | 7,715,142 B，sha256 `bdc2f7ea…` | 不同（本轮未提交新改动已重打包） |
| 墙钟 | 465s | 447s | -18s |

## 5. 缺陷与 UNVERIFIED 说明

- **FAIL：0**。无新增 FAIL；`defects.json` / `defects.md` 为空（App 缺陷 0、工具/环境问题 0）；`NEW_DEFECTS` 均为 0。
- **UNVERIFIED：4 步 / 4 条断言**，均未重试掩盖：
  - step 03：服务端数据驱动气泡行无「历史/收藏」气泡（入口不存在≠入口坏）。
  - step 07：仅「猜你想搜」缺失——`hot_guess` 数据当前为空，数据驱动区块不判 FAIL；「大家都在搜」已命中。
  - step 15 / 16：官方 VIP 中心页无对应入口，AboutActivity / LegalTextActivity 当前无官方 UI 导航路径，未执行页面断言。
- step 11 曾在 round-010 为 UNVERIFIED（黑帧 + dump 通道不可用）；本轮 `playback_screens` 在工具内重试后得到非黑起播帧并判 PASS，`playback_metrics` 解码证据同样 PASS——如实记录工具内重试事实，不作人工重试掩盖。

## 6. 设备终态

- E2E 收尾前台：`com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity`（run.log 收尾行）。
- 轮后复查：`topResumedActivity` 均为 `MainActivity`；`uname_count=1`、`uname_value=lsCoco` 仍在；`firstInstallTime=2026-12-18 04:02:31` 不变，`lastUpdateTime=2026-12-22 12:03:30`。
- dropbox：全程 `no_new_crash` 全部 PASS（0→0）；轮后复查最新 dropbox 条目为 2026-12-22 11:25:12（设备 UTC，早于本轮开始 20:03:39 CST / 12:03 UTC），未见本轮新增目标包崩溃。
- 未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER(26)；全程 `ANDROID_ADB_SERVER_PORT=5041`，未执行 `adb kill-server`。

## 7. 证据清单

- `evidence/build-and-tests.txt`：自测 / 单测 / Release 构建 / 安装原始输出摘要与计数。
- `evidence/00-pre-install-login.txt`、`evidence/00-post-install-login.txt`：安装前后 version / firstInstallTime / lastUpdateTime、本地与设备 base.apk sha256、uname 键与计数（无凭据）。
- `evidence/00-apk-info.txt`、`evidence/00-dropbox-list.txt`、`evidence/00-health.log`、`evidence/00-logcat-probe.txt`、`evidence/00-screen-probe.png`：step 00 通道基线。
- `evidence/11-metrics*.txt`、`evidence/12-metrics*.txt`、`evidence/11-live-slice.log`、`evidence/12-player-slice.log`、`evidence/app-base.apk`：播放证据与构建洁净留档。
- `summary.json` / `summary.tsv`：18 步与断言全量统计；`defects.json` / `defects.md`：0 缺陷。
- `dumps/`、`screenshots/`、`asserts/`、`logs/`、`run.log`、`results.jsonl`：逐步原始产物（含 step 07 `dumps/07-search.xml`、step 11 播放截图与 metrics、step 17 `dumps/17-after-go2top.xml` / `dumps/17-dialog.xml`）。

## 8. 本轮新改动摘要（工作树未提交，HEAD 仍为 d395c2a）

验证对象为未提交改动（`git diff --stat`：7 个已跟踪文件 +1004/-83，新增 2 个测试文件），未 `git commit/push`：

- **线路(14)多线路**：`PlayerActivity` 底栏行 2 末尾一级「线路」（官方 type=14）——直播 `liveLineList` 非空可见（单线亦显示）、VOD/PGC 线路数 ≥2 可见；OK 按 N 线路 wrap 步进，与设置面板线路行同源（`PlayerSettingsPanel.nextLineIndex` / `setLineIndex` / `handleLineChanged`）；直播复用最近一次成功解析的 `LivePlayInfo` 的 lineUrls 不重取 URL，VOD/DASH 候选去重、主线路优先后备，音频选择跟随线路索引。
- **重 prepare 保位**：线路切换与同内容重 prepare（停滞自愈 / 解码降级 / 手动切档重启）共用 `LineSwitchIntent` 状态机（cid + 位置 + 代际、单次消费），重 prepare 保位优先于初始续播；切集 / 切清晰度 / 取流失败 / 错误页时作废意图；时长未知时待 READY 兜底 seek。
- **测试**：新增 `PlayerLiveVodLineTest`（直播/VOD 线路候选、wrap、保位、意图单次消费与作废、DASH 音频跟随等）与 `PlayerReprepareRestoreTest`（恢复 seek 守卫、cid 校验、代际作废、arm/消费接线）；单测 617→655，全部通过。
- E2E 回归：step 11/12/13/14 播放、菜单、设置全部 PASS（含 step 14 设置面板 5 行全命中），未发现线路(14)/保位改动引入的回归。
