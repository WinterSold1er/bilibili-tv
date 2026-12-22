# Round-012 模拟器全功能 E2E 回归报告

> 结论：**19 步全量执行完成，exit_code=1（`overall=FAIL`）**。步骤 **PASS 13 / FAIL 2 / UNVERIFIED 4**；
> 断言合计 **P93 / F4 / U4**（共 101 条）；`defects.json` **4 个 NEW_DEFECT**（App 缺陷 4、工具/环境问题 0）。
> 与 Round-011 基线（18 步，PASS 14 / FAIL 0 / UNVERIFIED 4，P83/F0/U4，`defects.json` 0 个缺陷，exit_code=0）相比：
> 新增 **step 18 登录页三模式 PASS**；但 **step 04 由 PASS 退化为 FAIL**（MineActivity 顶部 dump 锚点 3 条 FAIL）、
> **step 12 由 PASS 退化为 FAIL**（`playback_screens` 首帧 uniform）；step 10 直启 LiveSquare PASS、step 11 直播间 PASS、
> step 17 两段 BACK 全 PASS 保持；step 15/16 改写后仍 UNVERIFIED（现经 MineActivity 下滚 tap「关于」5s 内未达目标页，
> 与 round-011「无官方 UI 导航路径、0s 未执行」不同）；step 07 动态区维持 UNVERIFIED（「大家都在搜」PASS、「猜你想搜」缺失）。
> 本轮验证对象为工作树中**未提交**的新改动（个人中心页重建 + 登录三模式 + `BiliClient` tv_brand 修复 + E2E 工具改写为 19 步，见 §8），
> 未修改任何应用代码、测试或 E2E 工具链，未 `git commit/push`；FAIL/NEW_DEFECT/UNVERIFIED 均未重试掩盖，原始产物已保留。

## 1. 构建、测试与部署

| 项 | 值 |
|---|---|
| 工具链 selftest | `run_round.py --selftest` → **SELFTEST: 388/388 通过**（exit=0，2026-12-22 21:55:14→21:55:27 CST）；`pngstat.py --selftest` → **SELFTEST: 12/12 通过**（exit=0） |
| 单测 | `./gradlew :app:processDebugResources :app:cleanTestDebugUnitTest :app:testDebugUnitTest --offline` → **BUILD SUCCESSFUL**；首次 21:56:20→21:56:21 为 `:app:testDebugUnitTest FROM-CACHE`（tests=738），追加 `--no-build-cache --rerun-tasks` 真实重跑 21:56:50→21:56:58（22 actionable tasks: 22 executed），**tests=738 failures=0 errors=0 skipped=0**（56 个 XML） |
| 发布构建 | `./gradlew :app:assembleRelease` → **BUILD SUCCESSFUL in 35s**（44 actionable tasks: 19 executed, 1 from cache, 24 up-to-date），2026-12-22 21:57:07→21:57:42 CST |
| APK | `app/build/outputs/apk/release/app-release.apk`，7,748,917 B，sha256 `86bdc108e64aba8cbb42093472ea142931c5d454583d0a9cfa5458ec282bbdec`（mtime 2026-12-22 21:57:17 +0800）；**与 round-011 不同**（7,715,142 B / `bdc2f7ea…`），因本轮含未提交新改动已重打包；轮内 step 00 `build_clean` PASS（sha256=`86bdc108e64aba8c…`），`evidence/app-base.apk` 留档，设备 `base.apk` sha256 与本地一致 |
| 覆盖安装 | `ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556 install -r app/build/outputs/apk/release/app-release.apk` → `Performing Streamed Install / Success`（INSTALL_EXIT=0），2026-12-22 21:58:23→21:58:41 CST（未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER） |
| 登录态保留 | `bilitv_auth.xml` 中 `name="uname"` 值为 `lsCoco`：安装前计数 1、安装后计数 1（仅校验 uname 键与计数，未输出 token/SESSDATA/cookie，见 `evidence/00-pre-install-login.txt` / `00-post-install-login.txt`）；`firstInstallTime=2026-12-18 04:02:31` 安装前后不变；`lastUpdateTime` 由 `2026-12-22 12:03:30` 更新为 `2026-12-22 13:58:24`（设备本地时区 UTC） |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25）；`build_clean` PASS（3 dex + 0 so + resources.arsc，关键字 `INSTRUMENT|instrLog|instrument4003|FAULT-INJECT` 无命中） |

构建与单测原始输出摘要见 `evidence/build-and-tests.txt`。

## 2. E2E 执行命令与耗时

```bash
ANDROID_ADB_SERVER_PORT=5041 python3 tools/emulator-e2e/run_round.py \
  --serial emulator-5556 --out docs/e2e/rounds/round-012 \
  --baseline docs/e2e/rounds/round-011/summary.json \
  --known-defects docs/e2e/rounds/round-011/defects.json
```

- 开始：`2026-12-22T21:59:09`；结束：`2026-12-22T22:07:12`；墙钟 **483s**；进程退出码 **1**（`overall=FAIL`，因 2 个步骤 FAIL、4 个 NEW_DEFECT）。
- 前置：设备 `adb shell id` 为 `uid=0(root)`（无需 `adb root`）；运行前确认无其它 `run_round` 进程（`/tmp/emulator-e2e-emulator-5556.lock` 内 pid 3750156 已不存在，属残留锁文件）；`docs/e2e/rounds/round-012` 预检时不存在。
- `--out` 说明：`run_round.py` 拒绝已存在且非空的 `--out` 目录（防混轮）。本轮安装前后证据先暂存 `/tmp/round012-evidence/`，E2E 完成后再并回 `docs/e2e/rounds/round-012/evidence/`，内容未改动。
- 通道状态：`logcat/dropbox/media_metrics/screencap/uiautomator` 全部 **OK**（step 00）；全程 dropbox 目标包崩溃计数 0→0（18 条 `no_new_crash` 全部 PASS）。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`asserts/`、`dumps/`、`screenshots/`、`logs/`、`evidence/`。

## 3. 19 步结果

| 步 | 名称 | 判定 | 断言 P/F/U | 耗时 | 备注 |
|---|---|---|---|---|---|
| 00 | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | PASS | 11/0/0 | 13s | build_clean PASS，sha256=86bdc108… |
| 01 | 首页默认页（推荐） | PASS | 4/0/0 | 11s | 首页 tab 锚点命中 |
| 02 | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 12s | pixel_diff 命中 |
| 03 | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6s | 气泡行（服务端数据驱动）无「历史/收藏」气泡——入口不存在≠入口坏，dump 已留档 |
| 04 | 气泡「个人中心」→MineActivity 个人中心页 | **FAIL** | 9/3/0 | 18s | **由 round-011 PASS 退化**：`mine_anchor:settings_title` / `setting_rv` / `setting_grid` 在 `04-mine-top.xml`（下滚前顶部 dump）未见而 FAIL；`activity` 已达 MineActivity、`mine_no_legacy` PASS、`mine_scroll:grid_visible` PASS（下滚后 `04-mine-bottom.xml` 含 `settings_title`「常用功能」/`setting_rv`/`setting_item_root`，MEANDIFF=30.803）。判定按工具原始结果保留，不改判 |
| 05 | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 21s | HistoryActivity，rail 命中 |
| 06 | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 32s | 收藏模式选中，计数可见 |
| 07 | 搜索页初始态 | UNVERIFIED | 6/0/1 | 15s | `deep_text:搜索页动态区:大家都在搜` **PASS**；`猜你想搜` 仍 UNVERIFIED（动态内容缺失，数据驱动区块不判 FAIL）；静态区 / 软键盘区域 PASS；dump `dumps/07-search.xml`、截图 `screenshots/07-search-page.png` 已留档 |
| 08 | 搜索关键词结果 | PASS | 5/0/0 | 26s | 关键词上屏，结果视觉变化 |
| 09 | 分区管理页（只读） | PASS | 4/0/0 | 23s | 分类行命中 |
| 10 | 直播广场页 | PASS | 4/0/0 | 9s | 直启 LiveSquareActivity，`deep_text`「全部推荐」命中 |
| 11 | 直播广场→直播间播放 | PASS | 4/0/0 | 63s | `playback_screens` 第 1 轮重试后起播非黑（retry mean=48.984）；`playback_metrics:直播解码会话` PASS（新增 22 条，解码类 2 / 播放会话类 19，codecs `OMX.google.h264.decoder`/`aac.decoder`） |
| 12 | VOD 播放（首页首卡） | **FAIL** | 4/1/0 | 62s | **由 round-011 PASS 退化**：`playback_screens` FAIL——`12-player-vod.png` uniform（mean=79.014 stddev=0.255 reason=uniform(std<1)），工具判「确认播放态（dump 无加载标记）且检出黑帧——真黑屏候选」；`12-player-vod-2.png` PASS（mean=94.464 stddev=67.274）、`playback_metrics:VOD解码会话` PASS（20 条）同在。判定按工具原始结果保留，不重试掩盖 |
| 13 | 播放器控制条唤出 | PASS | 4/0/0 | 36s | 菜单命中，VOD 形态 |
| 14 | 播放器设置面板 | PASS | 4/0/0 | 41s | 设置面板命中 |
| 15 | 关于页 | UNVERIFIED | 1/0/1 | 19s | **改写后**：经 MineActivity 下滚 tap 895,364（dump 命中 `setting_item_root`「关于」[811,297][980,432]），5s 内未达 AboutActivity，fg 仍 `MineActivity`（`nav_about_entry` UNVERIFIED；round-011 为 0s 无入口未执行） |
| 16 | 用户协议页 | UNVERIFIED | 1/0/1 | 25s | **改写后**：同 tap 895,364（「关于」项），5s 内未达 LegalTextActivity，fg 仍 `MineActivity`；assert_id 仍为 `nav_about_entry`；下滚 dump 的 10 项网格（设置/切换模式/帮助与反馈/版本升级/关于/网络诊断/播放器实验室/权限信息/播放器检测/项目指引）中无「用户协议」项 |
| 17 | 首页两段 BACK（go2Top→退出确认弹窗） | **PASS** | 7/0/0 | 23s | **两段 BACK 全部断言 PASS**：`back_precondition`（起始焦点 row_card_root）→ 第 1 次 BACK `back_go_top_official` PASS（无弹窗 + 焦点落顶栏 tab_item）→ 第 2 次 BACK 退出弹窗 `exit_dialog` PASS，`pixel_diff:退出弹窗出现` MEANDIFF=17.688 ≥ 2.0 |
| 18 | 登录页三模式（扫码/手机号/账号密码） | **PASS** | 8/0/0 | 16s | **新增步骤**：直启 LoginActivity，只切模式不登录；`deep_text:login_modes` 三项全命中；`login_panel:qr/sms/account` 各面板可见/隐藏 id 全 PASS；末尾 BACK 回首页（MainActivity） |

## 4. 与 Round-011 对比

| 维度 | Round-011 | Round-012 | 变化 |
|---|---|---|---|
| 步骤 | PASS 14 / FAIL 0 / UNVERIFIED 4（18 步） | PASS 13 / FAIL 2 / UNVERIFIED 4（19 步） | step 04、step 12 退化为 FAIL；新增 step 18 PASS |
| 断言 | P83 / F0 / U4 | P93 / F4 / U4 | +10 PASS、+4 FAIL；101 条（新增 step 18 的 8 条 + 改写步骤增量） |
| overall / exit_code | UNVERIFIED / 0 | **FAIL / 1** | 退化（FAIL 出现） |
| defects.json / NEW_DEFECTS | 0 个缺陷 | **4 个**（step 04 ×3 medium、step 12 ×1 high） | 新增 |
| step 04 MineActivity | PASS（P6/F0/U0，旧覆盖页） | **FAIL（P9/F3/U0）** | 改写为 MineActivity 锚点断言；顶部 dump 未见设置区锚点，下滚 dump 含锚点 |
| step 10 / 11 直启页面测试 | PASS（22s / 76s） | PASS（9s / 63s） | 持续通过 |
| step 12 VOD | PASS（P5/F0/U0） | **FAIL（P4/F1/U0）** | `playback_screens` 首帧 uniform 判 FAIL；第二帧与解码证据 PASS |
| step 15 / 16 | UNVERIFIED（P1/U1，0s，无入口） | UNVERIFIED（P1/U1，19s / 25s） | 改写为经 MineActivity tap，仍未达目标页 |
| step 07 动态区 | 「大家都在搜」PASS、「猜你想搜」UNVERIFIED（P6/U1） | 「大家都在搜」PASS、「猜你想搜」UNVERIFIED（P6/U1） | 一致，数据态 |
| step 17 两段 BACK | 全部 PASS（MEANDIFF=32.519） | 全部 PASS（MEANDIFF=17.688） | 持续通过 |
| step 18 登录三模式 | 不存在 | **PASS（P8/F0/U0）** | 新增 |
| 单测 | 655/0/0/0 | **738/0/0/0** | +83（新增 LoginModesTest / LoginReviewer21FixTest / MinePageTest / PassportCryptoTest 等） |
| 工具链 selftest | 379/379、12/12 | **388/388、12/12** | +9（19 步改写） |
| APK | 7,715,142 B，sha256 `bdc2f7ea…` | 7,748,917 B，sha256 `86bdc108…` | 不同（本轮未提交新改动已重打包） |
| 墙钟 | 447s | 483s | +36s |

## 5. 缺陷与 UNVERIFIED 说明

- **FAIL：2 步 / 4 条断言**，均未重试掩盖，原始产物已保留：
  - `EMU-04-mine-anchor-settings-title`（step 04，medium，`mine_anchor:settings_title`，预期 `settings_title=常用功能`，实际 missing）：锚点检查取 `dumps/04-mine-top.xml`（下滚前顶部 dump，9,437B，未含设置区）；下滚后 `dumps/04-mine-bottom.xml` 实际含 `settings_title`「常用功能」/`setting_rv`/`setting_item_root`（10 项），`mine_scroll:grid_visible` PASS。判定保留工具原始 FAIL，是否属锚点取 dump 时机问题待 Lead/实现方裁定，本轮不改判、不重试。
  - `EMU-04-mine-anchor-setting-rv`（step 04，medium，`mine_anchor:setting_rv`，预期 `setting_rv`，实际 missing）：同上（顶部 dump 未见、下滚 dump 含）。
  - `EMU-04-mine-anchor-setting-grid`（step 04，medium，`mine_anchor:setting_grid`，预期 `≥1 setting_item_root`，实际 missing）：同上（顶部 dump 未见、下滚 dump 含 10 个 `setting_item_root`）。
  - `EMU-12-playback-screens`（step 12，high，`playback_screens`，预期任一帧非黑）：`screenshots/12-player-vod.png` uniform（mean=79.014 stddev=0.255）判 FAIL，`screenshots/12-player-vod-2.png` PASS（mean=94.464 stddev=67.274）；工具判据为「确认播放态（dump 无加载标记）且检出黑帧——真黑屏候选」。`playback_metrics:VOD解码会话` 同步 PASS（20 条），`content_type_vod_form` PASS。判定保留工具原始 FAIL，不作黑屏定性之外的推断。
- **UNVERIFIED：4 步 / 4 条断言**：
  - step 03：服务端数据驱动气泡行无「历史/收藏」气泡（入口不存在≠入口坏）。
  - step 07：仅「猜你想搜」缺失——动态内容全部缺失，数据驱动区块不判 FAIL；「大家都在搜」已命中。
  - step 15：经 MineActivity 下滚 tap「关于」后 5s 内未达 AboutActivity（fg 仍 MineActivity），页面断言未执行。
  - step 16：同 tap，未达 LegalTextActivity（fg 仍 MineActivity）；下滚 dump 网格 10 项中无「用户协议」项，页面断言未执行。
- step 11 的 `playback_screens` 在工具内重试后判 PASS（如实记录工具内重试事实）；step 12 无同类重试后转 PASS，首帧 FAIL 保留。

## 6. 设备终态

- E2E 收尾前台：`com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity`（run.log 收尾行，22:07:12）。
- 轮后复查（2026-12-22 22:08:34 CST，`evidence/00-final-state.txt`）：`topResumedActivity` 为 `MainActivity`；`uname_count=1`、`uname_value=lsCoco` 仍在；`firstInstallTime=2026-12-18 04:02:31` 不变，`lastUpdateTime=2026-12-22 13:58:24`。
- dropbox：全程 `no_new_crash` 全部 PASS（0→0）；轮后复查最新 dropbox 文件为 2026-12-22 12:55 UTC（早于本轮开始 21:59:09 CST / 13:59 UTC），未见本轮新增目标包崩溃。
- 未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER(26)；全程 `ANDROID_ADB_SERVER_PORT=5041`，未执行 `adb kill-server`。

## 7. 证据清单

- `evidence/build-and-tests.txt`：自测 / 单测 / Release 构建 / 安装原始输出摘要与计数。
- `evidence/00-pre-install-login.txt`、`evidence/00-post-install-login.txt`：安装前后 version / firstInstallTime / lastUpdateTime、本地与设备 base.apk sha256、uname 键与计数（无凭据）。
- `evidence/00-final-state.txt`：轮后前台 / uname / version / dropbox 最新条目复查。
- `evidence/00-apk-info.txt`、`evidence/00-dropbox-list.txt`、`evidence/00-health.log`、`evidence/00-logcat-probe.txt`、`evidence/00-screen-probe.png`：step 00 通道基线。
- `evidence/11-metrics*.txt`、`evidence/12-metrics*.txt`、`evidence/11-live-slice.log`、`evidence/12-player-slice.log`、`evidence/app-base.apk`：播放证据与构建洁净留档。
- `summary.json` / `summary.tsv`：19 步与断言全量统计；`defects.json` / `defects.md`：4 个 NEW_DEFECT。
- `dumps/`、`screenshots/`、`asserts/`、`logs/`、`run.log`、`results.jsonl`：逐步原始产物（含 step 04 `dumps/04-mine-top.xml` / `dumps/04-mine-bottom.xml`、step 12 `screenshots/12-player-vod.png` / `12-player-vod-2.png`、step 15/16 `dumps/15-mine-scrolled.xml` / `16-mine-scrolled.xml`、step 17 `dumps/17-after-go2top.xml` / `dumps/17-dialog.xml`、step 18 `dumps/18-login-qr.xml` / `18-login-sms.xml` / `18-login-account.xml`）。

## 8. 本轮新改动摘要（工作树未提交，HEAD 仍为 7bb7d29）

验证对象为未提交改动（`git diff --stat`：23 个已跟踪文件 +1873/-1386，另有未跟踪新增），未 `git commit/push`：

- **个人中心页重建**：新增 `MineActivity`（官方 MainMyActivity 形态独立 Activity），删除 `MainActivity` 内旧覆盖页 `page_account.xml` 等旧资源；`MineActivity` 数据含 personal_center 设置 fallback 10 项（`setting_rv` 网格）、`info_bar` / `scroll_view` 等锚点，下滚 dump 可见 10 项（设置/切换模式/帮助与反馈/版本升级/关于/网络诊断/播放器实验室/权限信息/播放器检测/项目指引）。
- **登录三模式**：`LoginActivity` 改为扫码（QR）/ 手机号验证（SMS）/ 账号密码（ACCOUNT）三模式，新增 `LoginModeStateMachine` 纯状态机判定面板可见性（默认 QR visible、另两 GONE）；step 18 直启验证三面板切换全部 PASS。
- **`BiliClient` tv_brand 修复**与 `TvAuthClient` / `TvAuthStore` 等登录相关改动（本轮按任务说明验证，E2E 未直接断言 tv_brand 请求参数）。
- **测试**：新增 `LoginModesTest`、`LoginReviewer21FixTest`、`MinePageTest`、`PassportCryptoTest`，修改 `TvAuthSignTest`；单测 655→738，全部通过。
- **E2E 工具改写**：`tools/emulator-e2e/run_round.py` 扩至 19 步——step 04 改写为 MineActivity 锚点、step 10/11 直启 LiveSquare/直播间页面测试、step 15/16 改写为经 MineActivity 导航、新增 step 18 登录三模式；selftest 379→388。
- E2E 回归：step 10/11 播放、step 13/14 菜单/设置、step 17 两段 BACK、step 18 三模式全部 PASS；但 step 04 锚点（顶部 dump）与 step 12 首帧 uniform 出现 FAIL（见 §5），step 15/16 仍 UNVERIFIED——未发现之外的崩溃（全程 `no_new_crash` PASS）。
