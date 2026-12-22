# Round-017 模拟器全功能 E2E 回归报告（903 / 通知中心补充实测）

> 结论：**19 步全量执行完成，exit_code=0（`overall=UNVERIFIED`，仅 2 步数据态 UNVERIFIED）**。步骤 **PASS 17 / FAIL 0 / UNVERIFIED 2**；
> 断言合计 **P104 / F0 / U2**（共 106 条）；`defects.json` **0 个缺陷**（App 缺陷 0、工具/环境问题 0，`NEW_DEFECT` 0）。
> 本轮代码含未提交新改动：播放器 903「问题反馈」入口 + 通知中心 `NotificationCenterActivity`（code14 集成）+ 审查整改。
> 与 Round-015 **完全一致**（PASS 17 / FAIL 0 / UNVERIFIED 2，断言 P104/F0/U2）；与 Round-016 相比，step_00 `network_reachability`
> 由环境瞬断 FAIL 恢复为 PASS，0 个 NEW_DEFECT。单测 **843/0/0/0**（较 round-015 的 818 增长 +25），APK sha256 与 round-016 一致
> `bf3ba76082249000…`（源码自 round-016 起未变）。
> E2E 之外的 Phase 2b 补充实测：通知中心直启两 Tab 均可达（系统通知 3 条 / 预约提醒空态「暂无通知」）；播放器 903 经「更多」二级面板
> 成功进入 `HelpFeedbackActivity`（导航按键不稳定已如实记录，入口本身已验证）。本轮未修改任何应用代码、测试或 E2E 工具链，未 `git commit/push`；
> 未改 round-016 既有文件；无 FAIL 可掩盖，UNVERIFIED 按工具原始结果保留。

## 1. 构建、测试与部署

| 项 | 值 |
|---|---|
| 网络预检 | step_00 判据复现：`ping -c 1 -W 3 api.bilibili.com` → 1 received, 0% loss（01:28:09 CST）；E2E step_00 `network_reachability` PASS |
| 工具链 selftest | `run_round.py --selftest` → **SELFTEST: 412/412 通过**（exit=0，01:28:25）；`pngstat.py --selftest` → **SELFTEST: 12/12 通过**（exit=0） |
| 单测 | `./gradlew :app:processDebugResources :app:cleanTestDebugUnitTest :app:testDebugUnitTest --offline --no-build-cache --rerun-tasks` → **BUILD SUCCESSFUL in 7s**（22 actionable tasks: 22 executed）；**tests=843 failures=0 errors=0 skipped=0**（60 个 XML） |
| 发布构建 | `./gradlew :app:assembleRelease` → **BUILD SUCCESSFUL in 35s**（44 actionable tasks: 3 executed, 41 up-to-date；01:28:37→01:29:13 CST） |
| APK | `app/build/outputs/apk/release/app-release.apk`，**7,801,235 B**，sha256 **`bf3ba76082249000c64432e1d6ea992e9f995fd3d9487a6585d329558228032a`**（与 round-016 一致）；轮内 step_00 `build_clean` PASS，`evidence/app-base.apk` 留档，设备 `base.apk` sha256 与本地一致 |
| 覆盖安装 | `ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556 install -r app/build/outputs/apk/release/app-release.apk` → `Performing Streamed Install / Success`（INSTALL_EXIT=0，01:29:31 CST；未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER） |
| 登录态保留 | `bilitv_auth.xml` 中 `name="uname"` 值为 `lsCoco`：安装前计数 1、安装后计数 1、终态计数 1（仅校验 uname 键与计数，未输出 token/SESSDATA/cookie，见 `evidence/00-pre-install-login.txt` / `00-post-install-login.txt` / `00-final-state.txt`）；`firstInstallTime=2026-12-18 04:02:31` 安装前后不变；`lastUpdateTime` 由 `2026-12-22 17:10:39`（round-016 安装）更新为 `2026-12-22 17:29:31`（设备本地时区 UTC） |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25）；`build_clean` PASS（3 dex + 0 so + resources.arsc）；通道 logcat/dropbox/media_metrics/screencap/uiautomator 全部 OK |

构建与单测原始输出摘要见 `evidence/build-and-tests.txt`。

## 2. E2E 执行命令与耗时

```bash
ANDROID_ADB_SERVER_PORT=5041 python3 tools/emulator-e2e/run_round.py \
  --serial emulator-5556 --out docs/e2e/rounds/round-017 \
  --baseline docs/e2e/rounds/round-015/summary.json \
  --known-defects docs/e2e/rounds/round-015/defects.json
```

- 开始：`2026-12-23T01:29:39`（summary `started_at`）；结束：`2026-12-23T01:37:41`；墙钟 **482s**；进程退出码 **0**（`overall=UNVERIFIED`，因 2 步数据态 UNVERIFIED，无 FAIL）。
- 前置：设备 `adb shell id` 为 `uid=0(root)`（无需 `adb root`）；运行前确认无其它 `run_round` 进程（`/tmp/emulator-e2e-emulator-5556.lock` 内 pid 4118154 已不存在，属 round-016 残留锁文件）；`docs/e2e/rounds/round-017` 预检时不存在。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`asserts/`、`dumps/`、`screenshots/`、`logs/`、`evidence/`。

## 3. 19 步结果

| 步 | 名称 | 判定 | 断言 P/F/U | 耗时 | 备注 |
|---|---|---|---|---|---|
| 00 | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | **PASS** | 11/0/0 | 14s | `network_reachability` PASS（api.bilibili.com ping 0 丢包）；build_clean PASS，sha256=bf3ba760… |
| 01 | 首页默认页（推荐） | PASS | 4/0/0 | 11s | 首页 tab 锚点命中 |
| 02 | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 12s | pixel_diff 命中 |
| 03 | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6s | 气泡行（服务端数据驱动）无「历史/收藏」气泡——入口不存在≠入口坏，dump 已留档（与 round-015 一致） |
| 04 | 气泡「个人中心」→MineActivity 个人中心页 | PASS | 11/0/0 | 18s | setting grid 全渲染；activity MineActivity → BACK 回 MainActivity |
| 05 | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 22s | HistoryActivity，rail 命中 |
| 06 | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 32s | 收藏模式选中，计数可见 |
| 07 | 搜索页初始态 | UNVERIFIED | 6/0/1 | 15s | `deep_text:搜索页动态区:猜你想搜` **UNVERIFIED**（动态内容缺失，数据驱动区块不判 FAIL）；其余 6 条 PASS，dump 已留档 |
| 08 | 搜索关键词结果 | PASS | 5/0/0 | 26s | 关键词上屏，结果视觉变化 |
| 09 | 分区管理页（只读） | PASS | 4/0/0 | 23s | 分类行命中 |
| 10 | 直播广场页 | PASS | 4/0/0 | 9s | 直启 LiveSquareActivity |
| 11 | 直播广场→直播间播放 | PASS | 4/0/0 | 63s | `playback_screens` / `playback_metrics:直播解码会话` PASS |
| 12 | VOD 播放（首页首卡） | PASS | 5/0/0 | 60s | `playback_screens` 两帧均 PASS；`playback_metrics:VOD解码会话` PASS；`content_type_vod_form` PASS |
| 13 | 播放器控制条唤出 | PASS | 4/0/0 | 36s | 菜单命中，VOD 形态 |
| 14 | 播放器设置面板 | PASS | 4/0/0 | 44s | 设置面板官方 5 行全命中 |
| 15 | 关于页 | PASS | 5/0/0 | 19s | 经 MineActivity setting grid 关于项进入 AboutActivity；`about_anchors` 全命中 |
| 16 | 用户协议页 | PASS | 5/0/0 | 21s | 经 About 页用户协议进入 LegalTextActivity；`legal_anchors` 全命中 |
| 17 | 首页两段 BACK（go2Top→退出确认弹窗） | PASS | 7/0/0 | 23s | 两段 BACK 全部断言 PASS |
| 18 | 登录页三模式（扫码/手机号/账号密码） | PASS | 8/0/0 | 16s | 直启 LoginActivity，只切模式不登录；三面板全 PASS；末尾 BACK 回首页 |

## 4. 与 Round-015 对比

| 维度 | Round-015 | Round-017 | 变化 |
|---|---|---|---|
| 步骤 | PASS 17 / FAIL 0 / UNVERIFIED 2（19 步） | **PASS 17 / FAIL 0 / UNVERIFIED 2（19 步）** | 完全一致 |
| 断言 | P104 / F0 / U2（106 条） | **P104 / F0 / U2（106 条）** | 完全一致 |
| overall / exit_code | UNVERIFIED / 0 | **UNVERIFIED / 0** | 一致 |
| defects.json / NEW_DEFECTS | 0 个 | **0 个** | 一致 |
| 工具 selftest | run_round 412/412、pngstat 12/12 | **run_round 412/412、pngstat 12/12** | 一致 |
| 单测 | 818/0/0/0 | **843/0/0/0** | +25（903 / 通知中心及审查整改新增用例） |
| step 00 | PASS（11/0/0，12s） | **PASS（11/0/0，14s）** | `network_reachability` PASS（round-016 的环境瞬断 FAIL 已恢复） |
| step 12 VOD / 13 / 14 | PASS（P5/P4/P4） | **PASS（P5/P4/P4）** | 保持；903 在 step_14 的 5 行面板中未覆盖「更多」二级面板，见 §6 补充实测 |
| step 04 MineActivity | PASS（P11/F0/U0，18s） | **PASS（P11/F0/U0，18s）** | 保持；fallback 无 code 14，网格不显示「通知中心」（官方旧样式，见 §6） |
| step 03 / 07 | UNVERIFIED（数据态） | UNVERIFIED（数据态） | 一致 |
| APK | 7,785,557 B / `dde75393cf02…` | **7,801,235 B / `bf3ba7608224…`** | 新构建（Phase 2 之后的代码；与 round-016 一致） |
| E2E 耗时 | 475s | **482s** | — |

## 5. 缺陷与 UNVERIFIED 说明

- **FAIL：0。NEW_DEFECT：0。** `defects.json` 为空数组，`defects.md` 无 App 缺陷、无工具/环境问题。903 / 通知中心改动下的 19 步全部复现 round-015 判定，未出现回归。
- **UNVERIFIED（2 步，数据态，非缺陷）**：
  - step 03：当前气泡行（服务端数据驱动）无「历史/收藏」气泡，`bubble_histfav_entry` UNVERIFIED（「入口不存在≠入口坏」），dump 已留档。
  - step 07：动态区「猜你想搜」全部缺失（数据驱动区块，接口/数据态可能不含），`deep_text:搜索页动态区:猜你想搜` UNVERIFIED；其余 6 条断言 PASS，dump 与截图已留档。
- 未重试掩盖任何 FAIL/UNVERIFIED；E2E 内置重试/补拍均按工具判据执行，原始产物保留在 `screenshots/`、`dumps/`、`asserts/`。

## 6. Phase 2b 补充实测（E2E 19 步之外，2026-12-23 01:37→01:42 CST）

明细见 `evidence/phase2b-supplement.md`，dump 在 `evidence/phase2b-dumps/`、截图在 `evidence/phase2b-shots/`。

### a) 通知中心（直启页面本体）

未从 Mine 网格进入的原因：官方旧样式 fallback 列表 `[0,8,11,1,4,5,6,7,12,15]` **不含 code 14**，无服务器 settings 的 fallback 状态下 Mine 网格不会出现「通知中心」——官方口径（reviewer-31 / round-016 已确认），不是缺陷；有服务端 settings 时列表含 14 才显示。

- `am start -W -n com.wintersold1er.bilitv/.NotificationCenterActivity` → `Status: ok`，前台断言通过；标题「通知中心」、Tab「系统通知」「预约提醒」、列表 3 条真实数据（超级大会员服务过期通知 / 到期提醒，带「未读」与日期）。
- DPAD 右移焦到「预约提醒」Tab、DPAD 下落到首条列表项；补做 OK 切换 →「预约提醒」空态 `notification_status`「暂无通知」（0 条 `notification_item_root`）。两 Tab 均可达。
- BACK 回 MainActivity；`logcat -b crash` 无目标包提及（仅旧系统 bluetooth SIGABRT），终态 dropbox 目标包计数 0。

### b) 播放器 903「问题反馈」

按 run_round.py step_12/13/14 导航（冷启动首卡 CENTER → 预览起播 → 隐藏态 CENTER 暂停唤菜单 → tap `btn_menu_settings`）进入设置面板（5 行全在），进入「更多」二级面板后确认行序含「问题反馈」，DPAD_DOWN×2 + DPAD_CENTER → **前台 `HelpFeedbackActivity`**：标题「帮助与反馈」，7 个 Tab（快捷反馈/会员问题/会员转移/登录问题/播放问题/投屏问题/其他问题/联系客服），首 Tab「意见反馈入口尚未接入，敬请期待」。
如实记录：导航不稳定——第 1 次尝试 DPAD_DOWN×4 未打开二级面板，第 3 次尝试 UP 环绕未生效、随后 DPAD_DOWN×4 + CENTER 才打开二级面板；入口本身已验证可达，`PlayerSettings: settings panel close` 与 903 收面板一致，无崩溃。dump/截图：`b3-more-panel-retry.xml`、`b3-feedback.xml` / `.png`。

### c) 终态

BACK → PlayerActivity 后 `force-stop` + 冷启动 `MainActivity`；`uname_count=1` / `uname_value=lsCoco`；`logcat -b crash` 与 `dumpsys dropbox` 目标包计数均为 **0**（见 `evidence/00-final-state.txt`）。

## 7. 设备终态

- 2026-12-23 01:42:30 CST（见 `evidence/00-final-state.txt`）：前台 `com.wintersold1er.bilitv/.MainActivity`；`uid=0(root)`。
- `uname_count=1`、`uname_value=lsCoco`；`firstInstallTime=2026-12-18 04:02:31` 不变；`lastUpdateTime=2026-12-22 17:29:31`；versionName=`0.10.0-beta`，versionCode=`10010`；设备 `base.apk` sha256 与本地一致（`bf3ba7608224…`）。
- E2E 全程 18 条 `no_new_crash` 全部 PASS（0→0）；补充实测后 `logcat -b crash` / dropbox 目标包计数均为 0。
- 本轮未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER(26)，未 `adb kill-server`。

## 8. 证据清单

- `summary.json` / `summary.tsv` / `results.jsonl` / `run.log`：19 步判定、断言与原始日志（`SUMMARY steps=19 PASS=17 FAIL=0 UNVERIFIED=2 overall=UNVERIFIED exit_code=0`）。
- `defects.json` / `defects.md`：0 缺陷。
- `asserts/`：每步断言 TSV；`dumps/`：每步 uiautomator dump；`screenshots/`：每步截图。
- `evidence/00-pre-install-login.txt` / `00-post-install-login.txt` / `00-final-state.txt`：安装前后与终态的 uname 计数/值、version、firstInstallTime/lastUpdateTime、本地与设备 base.apk sha256（无凭据明文）。
- `evidence/build-and-tests.txt`：selftest（412/412、12/12）、单测（843/0/0/0）、Release 构建与 APK sha256、保数据安装与 E2E 汇总。
- `evidence/phase2b-supplement.md` + `phase2b-dumps/` + `phase2b-shots/`：通知中心直启与播放器 903 补充实测的 dump、activity、截图与崩溃核查。
- `evidence/00-apk-info.txt`、`evidence/app-base.apk`：轮内 APK 留档与 `build_clean` 扫描结果；`evidence/00-dropbox-list.txt`、`00-health.log`、`00-logcat-probe.txt`、`00-screen-probe.png`：轮内通道基线。

## 9. 本轮说明

- 本轮**未修改任何源码、测试或工具链文件**，未 `git commit/push`；工作树含 903 / 通知中心未提交改动（本轮即为对其的验证）；未改 `docs/e2e/rounds/round-016/**`。
- 验证方式：网络预检（step_00 判据复现）/ 工具 selftest / 全量单测新鲜重跑（`--no-build-cache --rerun-tasks`）/ Release 构建 / 保数据安装 / 全量 E2E（以 round-015 summary 与 defects 为基线）/ 通知中心与播放器 903 补充实测，全部留档。
