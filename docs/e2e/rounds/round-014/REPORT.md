# Round-014 模拟器全功能 E2E 回归报告（最终验收）

> 结论：**19 步全量执行完成，exit_code=0（`overall=UNVERIFIED`，仅 2 步数据态 UNVERIFIED）**。步骤 **PASS 17 / FAIL 0 / UNVERIFIED 2**；
> 断言合计 **P104 / F0 / U2**（共 106 条）；`defects.json` **0 个缺陷**（App 缺陷 0、工具/环境问题 0）。
> 本轮为**最终验收重跑**：round-013 后 app 源码未再改动，仅 E2E 工具按 reviewer-28 做了安全整改（selftest 409→412）。
> 结果与 Round-013 **完全一致**——step 04/12/15/16/18 保持 PASS，step 03/07 仍为数据态 UNVERIFIED；
> 单测 741/0/0/0、APK 大小/sha256 与 round-013 相同（`2e44112d4be90124…`）。
> 本轮未修改任何应用代码、测试或 E2E 工具链，未 `git commit/push`；无 FAIL/NEW_DEFECT 可掩盖，UNVERIFIED 按工具原始结果保留。

## 1. 构建、测试与部署

| 项 | 值 |
|---|---|
| 工具链 selftest | `run_round.py --selftest` → **SELFTEST: 412/412 通过**（exit=0，2026-12-22 22:42:34→22:42:46 CST）；`pngstat.py --selftest` → **SELFTEST: 12/12 通过**（exit=0） |
| 单测 | `./gradlew :app:processDebugResources :app:cleanTestDebugUnitTest :app:testDebugUnitTest --offline --no-build-cache --rerun-tasks` → **BUILD SUCCESSFUL in 5s**（22 actionable tasks: 22 executed，实跑非 FROM-CACHE）；**tests=741 failures=0 errors=0 skipped=0**（56 个 XML），与 round-013 一致 |
| 发布构建 | `./gradlew :app:assembleRelease --offline` → **BUILD SUCCESSFUL in 956ms**（44 actionable tasks: 1 executed, 43 up-to-date；APK up-to-date 复用，mtime 2026-12-22 22:30:11），2026-12-22 22:43:00→22:43:01 CST |
| APK | `app/build/outputs/apk/release/app-release.apk`，7,749,210 B，sha256 `2e44112d4be9012415554d749652de3fd077c3d2580d48de6bc0ce41fd816c80`；**与 round-013 完全一致**（同大小、同 sha256），符合预期：app 源码自 round-013 后未再改动；轮内 step 00 `build_clean` PASS（sha256=`2e44112d4be90124…`），`evidence/app-base.apk` 留档，设备 `base.apk` sha256 与本地一致 |
| 覆盖安装 | `ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556 install -r app/build/outputs/apk/release/app-release.apk` → `Performing Streamed Install / Success`（INSTALL_EXIT=0），2026-12-22 22:43:16→22:43:17 CST（未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER） |
| 登录态保留 | `bilitv_auth.xml` 中 `name="uname"` 值为 `lsCoco`：安装前计数 1、安装后计数 1、终态计数 1（仅校验 uname 键与计数，未输出 token/SESSDATA/cookie，见 `evidence/00-pre-install-login.txt` / `00-post-install-login.txt` / `00-final-state.txt`）；`firstInstallTime=2026-12-18 04:02:31` 安装前后不变；`lastUpdateTime` 由 `2026-12-22 14:31:56`（round-013 安装）更新为 `2026-12-22 14:43:17`（设备本地时区 UTC） |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25）；`build_clean` PASS（3 dex + 0 so + resources.arsc，关键字 `INSTRUMENT|instrLog|instrument4003|FAULT-INJECT` 无命中） |

构建与单测原始输出摘要见 `evidence/build-and-tests.txt`。

## 2. E2E 执行命令与耗时

```bash
ANDROID_ADB_SERVER_PORT=5041 python3 tools/emulator-e2e/run_round.py \
  --serial emulator-5556 --out docs/e2e/rounds/round-014 \
  --baseline docs/e2e/rounds/round-013/summary.json \
  --known-defects docs/e2e/rounds/round-013/defects.json
```

- 开始：`2026-12-22T22:43:22`（summary `started_at`）；结束：`2026-12-22T22:51:19`；墙钟 **477s**；进程退出码 **0**（`overall=UNVERIFIED`，因 2 步数据态 UNVERIFIED，无 FAIL）。
- 前置：设备 `adb shell id` 为 `uid=0(root)`（无需 `adb root`）；运行前确认无其它 `run_round` 进程（`/tmp/emulator-e2e-emulator-5556.lock` 内 pid 3931494 已不存在，属残留锁文件）；`docs/e2e/rounds/round-014` 预检时不存在。
- `--out` 说明：`run_round.py` 拒绝已存在且非空的 `--out` 目录（防混轮）。本轮安装前后证据先暂存 `/tmp/round014-evidence/`，E2E 完成后再并回 `docs/e2e/rounds/round-014/evidence/`，内容未改动。
- 通道状态：`logcat/dropbox/media_metrics/screencap/uiautomator` 全部 **OK**（step 00）；全程 dropbox 目标包崩溃计数 0→0（18 条 `no_new_crash` 全部 PASS）。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`asserts/`、`dumps/`、`screenshots/`、`logs/`、`evidence/`。

## 3. 19 步结果

| 步 | 名称 | 判定 | 断言 P/F/U | 耗时 | 备注 |
|---|---|---|---|---|---|
| 00 | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | PASS | 11/0/0 | 13s | build_clean PASS，sha256=2e44112d… |
| 01 | 首页默认页（推荐） | PASS | 4/0/0 | 10s | 首页 tab 锚点命中 |
| 02 | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 12s | pixel_diff 命中（MEANDIFF=44.601） |
| 03 | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6s | 气泡行（服务端数据驱动）无「历史/收藏」气泡——入口不存在≠入口坏，dump 已留档（与 round-013 一致） |
| 04 | 气泡「个人中心」→MineActivity 个人中心页 | **PASS** | 11/0/0 | 18s | 滚动后 `mine_anchor:settings_title`「常用功能」/`setting_rv`/`setting_grid` 全 PASS；`mine_scroll:grid_visible` PASS（MEANDIFF=30.353）；`mine_no_legacy` PASS；activity MineActivity → BACK 回 MainActivity |
| 05 | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 21s | HistoryActivity，rail 命中 |
| 06 | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 32s | 收藏模式选中，计数可见 |
| 07 | 搜索页初始态 | UNVERIFIED | 6/0/1 | 15s | `deep_text:搜索页动态区:大家都在搜` **PASS**；`猜你想搜` 仍 UNVERIFIED（动态内容缺失，数据驱动区块不判 FAIL）；静态区 / 软键盘区域 PASS；dump `dumps/07-search.xml`、截图 `screenshots/07-search-page.png` 已留档 |
| 08 | 搜索关键词结果 | PASS | 5/0/0 | 26s | 关键词上屏，结果视觉变化 |
| 09 | 分区管理页（只读） | PASS | 4/0/0 | 23s | 分类行命中 |
| 10 | 直播广场页 | PASS | 4/0/0 | 9s | 直启 LiveSquareActivity，`deep_text`「全部推荐」命中（保持） |
| 11 | 直播广场→直播间播放 | PASS | 4/0/0 | 62s | `playback_screens` 工具内置重试后起播非黑（retry PASS，mean=7.851 stddev=33.694；首帧/第 2 帧近黑属加载态，原始产物保留）；`playback_metrics:直播解码会话` PASS（新增 22 条，解码类 2 / 播放会话类 19，codecs `OMX.google.h264.decoder`/`aac.decoder`）（保持） |
| 12 | VOD 播放（首页首卡） | **PASS** | 5/0/0 | 61s | `playback_screens` 两帧均 PASS（`12-player-vod.png` mean=118.444 stddev=52.073；`12-player-vod-2.png` mean=34.679 stddev=43.968）；`playback_metrics:VOD解码会话` PASS（新增 20 条，解码类 2 / 播放会话类 17，codecs `OMX.google.h264.decoder`/`aac.decoder`）；`content_type_vod_form` PASS |
| 13 | 播放器控制条唤出 | PASS | 4/0/0 | 36s | 菜单命中，VOD 形态 |
| 14 | 播放器设置面板 | PASS | 4/0/0 | 41s | 设置面板官方 5 行全命中 |
| 15 | 关于页 | **PASS** | 5/0/0 | 19s | 经 MineActivity setting grid 关于项进入 AboutActivity；`about_anchors` 全命中（`about_title`「关于我们」/`about_body`/`btn_about_agreement`「用户协议」/`about_version`）；BACK 回 MineActivity |
| 16 | 用户协议页 | **PASS** | 5/0/0 | 21s | 先经 MineActivity 进入 AboutActivity，再经 About 页用户协议进入 LegalTextActivity；`legal_anchors` 全命中（`legal_title`「用户协议」/`legal_scroll`/`legal_body`） |
| 17 | 首页两段 BACK（go2Top→退出确认弹窗） | **PASS** | 7/0/0 | 23s | **两段 BACK 全部断言 PASS**（保持）：`back_precondition`（起始焦点 row_card_root）→ 第 1 次 BACK `back_go_top_official` PASS → 第 2 次 BACK 退出弹窗 `exit_dialog` PASS，`pixel_diff:退出弹窗出现` MEANDIFF=30.708 ≥ 2.0 |
| 18 | 登录页三模式（扫码/手机号/账号密码） | **PASS** | 8/0/0 | 16s | 直启 LoginActivity，只切模式不登录；`deep_text:login_modes` 三项全命中；`login_panel:qr/sms/account` 各面板可见/隐藏 id 全 PASS；末尾 BACK 回首页（MainActivity）（保持） |

## 4. 与 Round-013 对比

| 维度 | Round-013 | Round-014 | 变化 |
|---|---|---|---|
| 步骤 | PASS 17 / FAIL 0 / UNVERIFIED 2（19 步） | **PASS 17 / FAIL 0 / UNVERIFIED 2（19 步）** | 完全一致 |
| 断言 | P104 / F0 / U2（106 条） | **P104 / F0 / U2（106 条）** | 完全一致 |
| overall / exit_code | UNVERIFIED / 0 | **UNVERIFIED / 0** | 一致 |
| defects.json / NEW_DEFECTS | 0 个 | **0 个** | 一致 |
| 工具 selftest | run_round 409/409、pngstat 12/12 | **run_round 412/412**、pngstat 12/12 | run_round 新增 3 个用例（reviewer-28 安全整改），全部通过 |
| 单测 | 741/0/0/0 | **741/0/0/0** | 一致（app 源码未改） |
| step 04 MineActivity | PASS（P11/F0/U0，18s） | **PASS（P11/F0/U0，18s）** | 保持 |
| step 12 VOD | PASS（P5/F0/U0，62s） | **PASS（P5/F0/U0，61s）** | 保持，两帧均非黑 |
| step 15 / 16 | PASS（P5/F0/U0，19s / 21s） | **PASS（P5/F0/U0，19s / 21s）** | 保持 |
| step 17 两段 BACK | 全部 PASS（MEANDIFF=20.0） | 全部 PASS（MEANDIFF=30.708） | 保持 |
| step 18 登录三模式 | PASS（P8/F0/U0） | PASS（P8/F0/U0） | 保持 |
| step 07 动态区 | 「大家都在搜」PASS、「猜你想搜」UNVERIFIED（P6/U1） | 「大家都在搜」PASS、「猜你想搜」UNVERIFIED（P6/U1） | 一致，数据态 |
| step 03 气泡入口 | UNVERIFIED（P1/U1） | UNVERIFIED（P1/U1） | 一致，数据态 |
| APK | 7,749,210 B / `2e44112d4be9…` | **7,749,210 B / `2e44112d4be9…`** | 完全一致（app 源码未改） |
| E2E 耗时 | 479s | **477s** | — |

## 5. 缺陷与 UNVERIFIED 说明

- **FAIL：0。NEW_DEFECT：0。** `defects.json` 为空数组，`defects.md` 无 App 缺陷、无工具/环境问题。用最终版工具（selftest 412/412）复跑，round-013 的全部 PASS 均复现，未出现回归。
- **UNVERIFIED（2 步，数据态，非缺陷）**：
  - step 03：当前气泡行（服务端数据驱动）无「历史/收藏」气泡，入口不存在≠入口坏；`bubble_histfav_entry` UNVERIFIED、`no_new_crash` PASS，dump 已留档。
  - step 07：动态区「猜你想搜」全部缺失（数据驱动区块，接口/数据态可能不含），`deep_text:搜索页动态区:猜你想搜` UNVERIFIED；「大家都在搜」PASS，其余 6 条断言 PASS，dump 与截图已留档。
- 未重试掩盖任何 FAIL/UNVERIFIED；step 11 的补拍/重试仅按工具内置判据逻辑执行，原始产物（首帧、第 2 帧与重试帧）均保留在 `screenshots/`、`dumps/`、`asserts/`。

## 6. 设备终态

- 2026-12-22 22:51:38 CST（见 `evidence/00-final-state.txt`）：前台 `com.wintersold1er.bilitv/.MainActivity`；`uid=0(root)`。
- `uname_count=1`、`uname_value=lsCoco`；`firstInstallTime=2026-12-18 04:02:31` 不变；`lastUpdateTime=2026-12-22 14:43:17`；versionName=`0.10.0-beta`，versionCode=`10010`；设备 `base.apk` sha256 与本地一致（`2e44112d4be90124…`）。
- dropbox 最新条目 `2026-12-22 12:55:13 system_server_strictmode`（UTC），早于本轮 E2E 开始 `2026-12-22T22:43:22` CST（14:43 UTC），与轮内基线 `evidence/00-dropbox-list.txt` 一致；全程 18 条 `no_new_crash` 全 PASS（0→0），未见本轮新增目标包崩溃。
- 本轮未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER(26)，未 `adb kill-server`。

## 7. 证据清单

- `summary.json` / `summary.tsv` / `results.jsonl` / `run.log`：19 步判定、断言与原始日志（`SUMMARY steps=19 PASS=17 FAIL=0 UNVERIFIED=2 overall=UNVERIFIED exit_code=0`）。
- `defects.json` / `defects.md`：0 缺陷。
- `asserts/`：每步断言 TSV；`dumps/`：每步 uiautomator dump；`screenshots/`：每步截图（含 step 12 两帧、step 11 重试帧、step 04 顶部/下滚）。
- `evidence/00-pre-install-login.txt` / `00-post-install-login.txt` / `00-final-state.txt`：安装前后与终态的 uname 计数/值、version、firstInstallTime/lastUpdateTime、本地与设备 base.apk sha256（无凭据明文）。
- `evidence/build-and-tests.txt`：selftest（412/412、12/12）、单测（741/0/0/0）、Release 构建与 APK sha256、保数据安装与 E2E 汇总。
- `evidence/00-apk-info.txt`、`evidence/app-base.apk`：轮内 APK 留档与 `build_clean` 扫描结果；`evidence/00-dropbox-list.txt`、`00-health.log`、`00-logcat-probe.txt`、`00-screen-probe.png`：轮内通道基线。

## 8. 本轮说明

- 本轮**未修改任何源码、测试或工具链文件**，未 `git commit/push`；工作树状态与 round-013 一致（HEAD 仍为 `7bb7d29`，含未提交的 MineActivity / 登录三模式 / E2E 工具改动）。
- 唯一变化是 E2E 工具按 reviewer-28 安全整改后的 selftest 用例 409→412；app 源码未再改动，故 APK sha256 与 round-013 相同。
- 验证方式：工具 selftest / 全量单测新鲜重跑 / Release 构建 / 保数据安装 / 全量 E2E（以 round-013 summary 与 defects 为基线）并留档。
