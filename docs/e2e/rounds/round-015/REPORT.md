# Round-015 模拟器全功能 E2E 回归报告（Phase 2 新页面实测）

> 结论：**19 步全量执行完成，exit_code=0（`overall=UNVERIFIED`，仅 2 步数据态 UNVERIFIED）**。步骤 **PASS 17 / FAIL 0 / UNVERIFIED 2**；
> 断言合计 **P104 / F0 / U2**（共 106 条）；`defects.json` **0 个缺陷**（App 缺陷 0、工具/环境问题 0）。
> 本轮代码含 **Phase 2 新改动**（WebView/H5 宿主与入口、NetDiagnosis、HelpFeedback、tv_assistant 过滤、code12 门控、Mine 集成）：
> E2E 结果与 Round-014 **完全一致**——step 04/12/15/16/18 保持 PASS，step 03/07 仍为数据态 UNVERIFIED；
> E2E 之外的 Phase 2 补充实测 4 项（Mine grid code 5/11/7/15）全部进入预期 Activity 且无目标包崩溃。
> 单测 **818/0/0/0**（Phase 2 新增用例后较 round-014 的 741 增长），APK 为新构建 `dde75393cf0280d7…`。
> 本轮未修改任何应用代码、测试或 E2E 工具链，未 `git commit/push`；无 FAIL/NEW_DEFECT 可掩盖，UNVERIFIED 按工具原始结果保留。

## 1. 构建、测试与部署

| 项 | 值 |
|---|---|
| 工具链 selftest | `run_round.py --selftest` → **SELFTEST: 412/412 通过**（exit=0，2026-12-23 00:07:33）；`pngstat.py --selftest` → **SELFTEST: 12/12 通过**（exit=0） |
| 单测 | 首次 `--offline` 跑出 `testDebugUnitTest FROM-CACHE`（781ms），故追加 `--offline --no-build-cache --rerun-tasks` 新鲜重跑 → **BUILD SUCCESSFUL in 6s**（22 actionable tasks: 22 executed）；**tests=818 failures=0 errors=0 skipped=0**（59 个 XML） |
| 发布构建 | `./gradlew :app:assembleRelease` → **BUILD SUCCESSFUL in 32s**（44 actionable tasks: 19 executed, 1 from cache, 24 up-to-date；2026-12-23 00:08:00→00:08:32 CST） |
| APK | `app/build/outputs/apk/release/app-release.apk`，**7,785,557 B**，sha256 **`dde75393cf0280d7ac2c13ccb316edcc7b69ffc0e616780a78e3d16775a93168`**（与 round-014 的 `2e44112d…` 不同，符合 Phase 2 代码变更）；轮内 step 00 `build_clean` PASS（sha256=`dde75393cf0280d7…`），`evidence/app-base.apk` 留档，设备 `base.apk` sha256 与本地一致 |
| 覆盖安装 | `ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556 install -r app/build/outputs/apk/release/app-release.apk` → `Performing Streamed Install / Success`（INSTALL_EXIT=0），2026-12-23 00:09:13→00:09:14 CST（未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER） |
| 登录态保留 | `bilitv_auth.xml` 中 `name="uname"` 值为 `lsCoco`：安装前计数 1、安装后计数 1、终态计数 1（仅校验 uname 键与计数，未输出 token/SESSDATA/cookie，见 `evidence/00-pre-install-login.txt` / `00-post-install-login.txt` / `00-final-state.txt`）；`firstInstallTime=2026-12-18 04:02:31` 安装前后不变；`lastUpdateTime` 由 `2026-12-22 14:43:17`（round-014 安装）更新为 `2026-12-22 16:09:13`（设备本地时区 UTC） |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25）；`build_clean` PASS（3 dex + 0 so + resources.arsc，关键字 `INSTRUMENT|instrLog|instrument4003|FAULT-INJECT` 无命中）；通道 logcat/dropbox/media_metrics/screencap/uiautomator 全部 OK |

构建与单测原始输出摘要见 `evidence/build-and-tests.txt`。

## 2. E2E 执行命令与耗时

```bash
ANDROID_ADB_SERVER_PORT=5041 python3 tools/emulator-e2e/run_round.py \
  --serial emulator-5556 --out docs/e2e/rounds/round-015 \
  --baseline docs/e2e/rounds/round-014/summary.json \
  --known-defects docs/e2e/rounds/round-014/defects.json
```

- 开始：`2026-12-23T00:09:28`（summary `started_at`）；结束：`2026-12-23T00:17:23`；墙钟 **475s**；进程退出码 **0**（`overall=UNVERIFIED`，因 2 步数据态 UNVERIFIED，无 FAIL）。
- 前置：设备 `adb shell id` 为 `uid=0(root)`（无需 `adb root`）；运行前确认无其它 `run_round` 进程（`/tmp/emulator-e2e-emulator-5556.lock` 内 pid 3950323 已不存在，属残留锁文件）；`docs/e2e/rounds/round-015` 预检时不存在。首次尝试因本机无 `/usr/bin/time`（exit 127，E2E 未启动）改用 date 计时重跑。
- `--out` 说明：`run_round.py` 拒绝已存在且非空的 `--out` 目录。本轮安装前后证据先暂存 `/tmp/round015-evidence/`，E2E 完成后再并回 `docs/e2e/rounds/round-015/evidence/`，内容未改动。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`asserts/`、`dumps/`、`screenshots/`、`logs/`、`evidence/`。

## 3. 19 步结果

| 步 | 名称 | 判定 | 断言 P/F/U | 耗时 | 备注 |
|---|---|---|---|---|---|
| 00 | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | PASS | 11/0/0 | 12s | build_clean PASS，sha256=dde75393… |
| 01 | 首页默认页（推荐） | PASS | 4/0/0 | 11s | 首页 tab 锚点命中 |
| 02 | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 12s | pixel_diff 命中 |
| 03 | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6s | 气泡行（服务端数据驱动）无「历史/收藏」气泡——入口不存在≠入口坏，dump 已留档（与 round-014 一致） |
| 04 | 气泡「个人中心」→MineActivity 个人中心页 | **PASS** | 11/0/0 | 18s | setting grid 全 10 项渲染（含 Phase 2 新增项）；activity MineActivity → BACK 回 MainActivity |
| 05 | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 21s | HistoryActivity，rail 命中 |
| 06 | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 32s | 收藏模式选中，计数可见 |
| 07 | 搜索页初始态 | UNVERIFIED | 6/0/1 | 15s | `deep_text:搜索页动态区:猜你想搜` **UNVERIFIED**（动态内容缺失，数据驱动区块不判 FAIL）；其余 6 条 PASS，dump `dumps/07-search.xml` 已留档 |
| 08 | 搜索关键词结果 | PASS | 5/0/0 | 26s | 关键词上屏，结果视觉变化 |
| 09 | 分区管理页（只读） | PASS | 4/0/0 | 23s | 分类行命中 |
| 10 | 直播广场页 | PASS | 4/0/0 | 10s | 直启 LiveSquareActivity |
| 11 | 直播广场→直播间播放 | PASS | 4/0/0 | 63s | `playback_screens` / `playback_metrics:直播解码会话` PASS |
| 12 | VOD 播放（首页首卡） | **PASS** | 5/0/0 | 59s | `playback_screens` 两帧均 PASS；`playback_metrics:VOD解码会话` PASS；`content_type_vod_form` PASS |
| 13 | 播放器控制条唤出 | PASS | 4/0/0 | 34s | 菜单命中，VOD 形态 |
| 14 | 播放器设置面板 | PASS | 4/0/0 | 40s | 设置面板官方 5 行全命中 |
| 15 | 关于页 | **PASS** | 5/0/0 | 19s | 经 MineActivity setting grid 关于项进入 AboutActivity；`about_anchors` 全命中 |
| 16 | 用户协议页 | **PASS** | 5/0/0 | 21s | 经 About 页用户协议进入 LegalTextActivity；`legal_anchors` 全命中 |
| 17 | 首页两段 BACK（go2Top→退出确认弹窗） | **PASS** | 7/0/0 | 23s | 两段 BACK 全部断言 PASS |
| 18 | 登录页三模式（扫码/手机号/账号密码） | **PASS** | 8/0/0 | 16s | 直启 LoginActivity，只切模式不登录；三面板全 PASS；末尾 BACK 回首页 |

## 4. 与 Round-014 对比

| 维度 | Round-014 | Round-015 | 变化 |
|---|---|---|---|
| 步骤 | PASS 17 / FAIL 0 / UNVERIFIED 2（19 步） | **PASS 17 / FAIL 0 / UNVERIFIED 2（19 步）** | 完全一致 |
| 断言 | P104 / F0 / U2（106 条） | **P104 / F0 / U2（106 条）** | 完全一致 |
| overall / exit_code | UNVERIFIED / 0 | **UNVERIFIED / 0** | 一致 |
| defects.json / NEW_DEFECTS | 0 个 | **0 个** | 一致 |
| 工具 selftest | run_round 412/412、pngstat 12/12 | **run_round 412/412**、pngstat 12/12 | 一致 |
| 单测 | 741/0/0/0 | **818/0/0/0** | +77（Phase 2 新增用例：H5Url / HelpFeedback / NetDiagnosis 等） |
| step 04 MineActivity | PASS（P11/F0/U0，18s） | **PASS（P11/F0/U0，18s）** | 保持；grid 现含 Phase 2 项（网络诊断/帮助与反馈/权限信息/项目指引） |
| step 12 VOD | PASS（P5/F0/U0，61s） | **PASS（P5/F0/U0，59s）** | 保持 |
| step 15 / 16 | PASS（P5/F0/U0，19s / 21s） | **PASS（P5/F0/U0，19s / 21s）** | 保持 |
| step 17 两段 BACK | 全部 PASS | 全部 PASS | 保持 |
| step 18 登录三模式 | PASS（P8/F0/U0） | PASS（P8/F0/U0） | 保持 |
| step 03 / 07 | UNVERIFIED（数据态） | UNVERIFIED（数据态） | 一致 |
| APK | 7,749,210 B / `2e44112d4be9…` | **7,785,557 B / `dde75393cf02…`** | 新构建（Phase 2 代码） |
| E2E 耗时 | 477s | **475s** | — |

## 5. 缺陷与 UNVERIFIED 说明

- **FAIL：0。NEW_DEFECT：0。** `defects.json` 为空数组，`defects.md` 无 App 缺陷、无工具/环境问题。Phase 2 代码下的 19 步全部复现 round-014 判定，未出现回归。
- **UNVERIFIED（2 步，数据态，非缺陷）**：
  - step 03：当前气泡行（服务端数据驱动）无「历史/收藏」气泡，`bubble_histfav_entry` UNVERIFIED（「入口不存在≠入口坏」），dump 已留档。
  - step 07：动态区「猜你想搜」全部缺失（数据驱动区块，接口/数据态可能不含），`deep_text:搜索页动态区:猜你想搜` UNVERIFIED；其余 6 条断言 PASS，dump 与截图已留档。
- 未重试掩盖任何 FAIL/UNVERIFIED；E2E 内置重试/补拍均按工具判据执行，原始产物保留在 `screenshots/`、`dumps/`、`asserts/`。

## 6. Phase 2 补充实测（E2E 19 步之外，2026-12-23 00:23:57→00:25:21 CST）

驱动脚本 `/tmp/phase2_supplement.py`（仅写本轮 evidence 与 /tmp）；明细见 `evidence/phase2-supplement.md`，
dump 在 `evidence/phase2-dumps/`、截图在 `evidence/phase2-shots/`。直启 `MineActivity` 后 DPAD_DOWN + swipe 滚动到 setting grid，
按 `setting_title` 文案 tap 其父 `setting_item_root` 中心。文案以 `MinePageLogic.fallbackTitle` 与 round-015 `dumps/04-mine-bottom.xml` 实测为准：
code7 实际文案是 **「权限信息」**（非任务描述的「协议&隐私保护」）、code15 实际文案是 **「项目指引」**（内容为投屏指引，非任务描述的「扫码投屏」入口名）。

| code | 入口文案 | 期望 Activity | 实测结果 |
|---|---|---|---|
| 5 | 网络诊断 | `.NetDiagnosisActivity` | **进入**；TV设备/路由器/Internet/服务器四项均「正常」，`check_result` 由「正在检测网络状态...」变为「网络一切正常哦~」；无崩溃 |
| 11 | 帮助与反馈 | `.HelpFeedbackActivity` | **进入**；标题 `help_title`「帮助与反馈」+ 7 个 tab（快捷反馈/会员问题/会员转移/登录问题/播放问题/投屏问题/其他问题/联系客服）；首 tab 显示安全占位「意见反馈入口尚未接入，敬请期待」；无崩溃 |
| 7 | 权限信息 | `.ScrollableWebViewActivity` | **进入**；WebView 加载权限说明页（截图视觉核对：左侧「用户协议/权限使用说明（选中）/共享信息清单/个人信息收集」，右侧「云视听小电视应用权限申请与使用情况说明」，2022-05-11）；dump 无文本属 WebView 内容不进 uiautomator 的预期现象；无崩溃 |
| 15 | 项目指引 | `.WebViewActivity` | **进入**；WebView 加载投屏指引（dump「扫码投屏页」，截图「点击移动端视频播放页右上角的【投屏按钮】」）；无崩溃 |

崩溃核查：四项前后 `logcat -d -b crash` 均无目标包提及；dropbox 条目 80→82，仅新增 2 条 `system_app_strictmode`（2026-12-22 16:24:46 / 16:24:53 UTC），非崩溃；`logcat -d -b crash` 无 FATAL/AndroidRuntime。
注：补充实测驱动首跑（00:18:25→00:23:41）因 dump 成功判据误写（AOSP 实际输出 `UI hierchary dumped to:` 而非 `SUCCESS`）未 pull dump、未发 tap；修正判据后重跑为本节真实结果（E2E 本身不受影响）。回 Main 时 5 次 BACK 依次退出 5 个叠起的 MineActivity 实例后以 force-stop + 冷启动回到 MainActivity（E2E 冷启动同款）。

## 7. 设备终态

- 2026-12-23 00:26:02 CST（见 `evidence/00-final-state.txt`）：前台 `com.wintersold1er.bilitv/.MainActivity`；`uid=0(root)`。
- `uname_count=1`、`uname_value=lsCoco`；`firstInstallTime=2026-12-18 04:02:31` 不变；`lastUpdateTime=2026-12-22 16:09:13`；versionName=`0.10.0-beta`，versionCode=`10010`；设备 `base.apk` sha256 与本地一致（`dde75393cf0280d7…`）。
- dropbox 最新条目 `2026-12-22 16:24:53 system_app_strictmode`（UTC），为补充实测期间新增的 strictmode 记录，非目标包崩溃；E2E 全程 18 条 `no_new_crash` 全部 PASS（0→0）。
- 本轮未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER(26)，未 `adb kill-server`。

## 8. 证据清单

- `summary.json` / `summary.tsv` / `results.jsonl` / `run.log`：19 步判定、断言与原始日志（`SUMMARY steps=19 PASS=17 FAIL=0 UNVERIFIED=2 overall=UNVERIFIED exit_code=0`）。
- `defects.json` / `defects.md`：0 缺陷。
- `asserts/`：每步断言 TSV；`dumps/`：每步 uiautomator dump；`screenshots/`：每步截图。
- `evidence/00-pre-install-login.txt` / `00-post-install-login.txt` / `00-final-state.txt`：安装前后与终态的 uname 计数/值、version、firstInstallTime/lastUpdateTime、本地与设备 base.apk sha256（无凭据明文）。
- `evidence/build-and-tests.txt`：selftest（412/412、12/12）、单测（818/0/0/0）、Release 构建与 APK sha256、保数据安装与 E2E 汇总。
- `evidence/phase2-supplement.md` + `phase2-dumps/` + `phase2-shots/`：Phase 2 补充实测四项的 dump、activity、截图与崩溃核查。
- `evidence/00-apk-info.txt`、`evidence/app-base.apk`：轮内 APK 留档与 `build_clean` 扫描结果；`evidence/00-dropbox-list.txt`、`00-health.log`、`00-logcat-probe.txt`、`00-screen-probe.png`：轮内通道基线。

## 9. 本轮说明

- 本轮**未修改任何源码、测试或工具链文件**，未 `git commit/push`；工作树含 Phase 2 未提交改动（本轮即为对其的验证）。
- 验证方式：工具 selftest / 全量单测新鲜重跑（`--no-build-cache --rerun-tasks`）/ Release 构建 / 保数据安装 / 全量 E2E（以 round-014 summary 与 defects 为基线）/ Phase 2 新页面补充实测，全部留档。
