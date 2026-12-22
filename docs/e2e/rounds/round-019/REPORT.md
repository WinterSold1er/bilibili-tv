# Round-019 模拟器全功能 E2E 回归报告（21 步 / SettingActivity + Mine 未登录态修复）

> 结论：**21 步全量执行完成，exit_code=0（`overall=UNVERIFIED`，仅 2 步数据态 UNVERIFIED）**。步骤 **PASS 19 / FAIL 0 / UNVERIFIED 2**；
> 断言合计 **P120 / F0 / U2**（共 122 条）；`defects.json` **0 个缺陷**（App 缺陷 0、工具/环境问题 0，`NEW_DEFECT` 0）。
> 本轮代码含未提交新改动：① SettingActivity（code0/13：播放设置子集、隐私设置、高级设置、分区管理 tab 复用
> RegionManageActivity）+ Privacy/Global API/Models/Prefs + Mine 集成/Manifest；② Mine 未登录态修复
> （点击 switch_account→LoginActivity、文案「立即登录/登录后解锁更多权益」、guestName 空隐藏）。
> 与 Round-018 相比：步骤判定**逐项一致**（00–18 同判，19/20 保持 PASS），断言 P120/F0/U2 不变；
> 单测 **885/0/0/0**（较 round-018 的 862 增长 +23），APK sha256 由 `c837af07…` 变为
> **`b8cbebf9…`**（新改动构建）。E2E 之外的 SettingActivity 补充实测四 tab 均可达、无崩溃：
> 播放/隐私只读核对、高级关闭确认对话框触发并选「保持现状」、分区管理进入 RegionManageActivity。
> 本轮未修改任何应用代码、测试或 E2E 工具链，未 `git commit/push`；未改 round-018 既有文件；
> 无 FAIL 可掩盖，UNVERIFIED 按工具原始结果保留。

## 1. 构建、测试与部署

| 项 | 值 |
|---|---|
| 网络预检 | `ping -c 1 -W 3 api.bilibili.com` → 1 received, 0% loss（116.163.15.200，03:12 CST）；E2E step_00 `network_reachability` PASS |
| 工具链 selftest | `run_round.py --selftest` → **SELFTEST: 429/429 通过**（exit=0）；`run_round.py --list` → **共 21 步（00–20）**；`pngstat.py --selftest` → **SELFTEST: 12/12 通过**（exit=0） |
| 单测 | `./gradlew :app:processDebugResources :app:cleanTestDebugUnitTest :app:testDebugUnitTest --offline --no-build-cache --rerun-tasks` → **BUILD SUCCESSFUL in 6s**（22 actionable tasks: 22 executed）；**tests=885 failures=0 errors=0 skipped=0**（63 个 XML）。先跑的 `--offline` 一次为 testDebugUnitTest FROM-CACHE（同为 885/0/0/0），故追加 `--no-build-cache --rerun-tasks` 新鲜重跑复核 |
| 发布构建 | `./gradlew :app:assembleRelease --offline` → **BUILD SUCCESSFUL in 10s**（44 actionable tasks: 19 executed, 1 from cache, 24 up-to-date；03:13:01→03:13:12 CST） |
| APK | `app/build/outputs/apk/release/app-release.apk`，**7,846,816 B**，sha256 **`b8cbebf9cca40c72ed13f3a04c4bcca7e009fc05d3bd3c895425314adb163413`**；轮内 step_00 `build_clean` PASS，`evidence/app-base.apk` 留档，设备 `base.apk` sha256 与本地一致 |
| 覆盖安装 | `ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556 install -r app/build/outputs/apk/release/app-release.apk` → `Performing Streamed Install / Success`（INSTALL_EXIT=0，03:13:30 CST；未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER） |
| 登录态保留 | `bilitv_auth.xml` 中 `name="uname"` 值为 `lsCoco`：安装前计数 1、安装后计数 1、终态计数 1（仅校验 uname 键与计数，未输出 token/SESSDATA/cookie，见 `evidence/00-pre-install-login.txt` / `00-post-install-login.txt` / `00-final-state.txt`）；`firstInstallTime=2026-12-18 04:02:31` 安装前后不变；`lastUpdateTime` 由 `2026-12-22 18:32:10`（round-018 安装）更新为 `2026-12-22 19:13:30`（设备本地时区 UTC） |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25）；`build_clean` PASS；通道 logcat/dropbox/media_metrics/screencap/uiautomator 全部 OK |

构建与单测原始输出摘要见 `evidence/build-and-tests.txt`。

## 2. E2E 执行命令与耗时

```bash
ANDROID_ADB_SERVER_PORT=5041 python3 tools/emulator-e2e/run_round.py \
  --serial emulator-5556 --out docs/e2e/rounds/round-019 \
  --baseline docs/e2e/rounds/round-018/summary.json \
  --known-defects docs/e2e/rounds/round-018/defects.json
```

- 开始：`2026-12-23T03:13:36`（summary `started_at`）；结束：`2026-12-23T03:22:43`；墙钟 **547s**；进程退出码 **0**（`overall=UNVERIFIED`，因 2 步数据态 UNVERIFIED，无 FAIL）。
- 前置：设备 `adb shell id` 为 `uid=0(root)`（无需 `adb root`）；运行前确认无其它 `run_round` 进程；`docs/e2e/rounds/round-019` 在 E2E 启动时不存在
  （`run_round.py` 对非空 `--out` 拒绝防混轮，安装证据先写于 `/tmp` 再恢复至 `evidence/`，时间戳为安装时实测值）。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`asserts/`、`dumps/`、`screenshots/`、`logs/`、`evidence/`。

## 3. 21 步结果

| 步 | 名称 | 判定 | 断言 P/F/U | 耗时 | 备注 |
|---|---|---|---|---|---|
| 00 | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | **PASS** | 11/0/0 | 12s | `network_reachability` PASS；build_clean PASS，sha256=b8cbebf9… |
| 01 | 首页默认页（推荐） | PASS | 4/0/0 | 11s | 首页 tab 锚点命中 |
| 02 | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 12s | pixel_diff 命中 |
| 03 | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6s | 气泡行（服务端数据驱动）无「历史/收藏」气泡——入口不存在≠入口坏，dump 已留档（与 round-018 一致） |
| 04 | 气泡「个人中心」→MineActivity 个人中心页 | PASS | 11/0/0 | 18s | setting grid 全渲染；activity MineActivity → BACK 回 MainActivity |
| 05 | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 21s | HistoryActivity，rail 命中 |
| 06 | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 32s | 收藏模式选中，计数可见 |
| 07 | 搜索页初始态 | UNVERIFIED | 6/0/1 | 15s | `deep_text:搜索页动态区:猜你想搜` **UNVERIFIED**（动态内容缺失，数据驱动区块不判 FAIL）；其余 6 条 PASS，dump 已留档 |
| 08 | 搜索关键词结果 | PASS | 5/0/0 | 26s | 关键词上屏，结果视觉变化 |
| 09 | 分区管理页（只读） | PASS | 4/0/0 | 23s | 分类行命中 |
| 10 | 直播广场页 | PASS | 4/0/0 | 9s | 直启 LiveSquareActivity |
| 11 | 直播广场→直播间播放 | PASS | 4/0/0 | 62s | `playback_screens` / `playback_metrics:直播解码会话` PASS |
| 12 | VOD 播放（首页首卡） | PASS | 5/0/0 | 69s | `playback_screens` 两帧均 PASS；`playback_metrics:VOD解码会话` PASS；`content_type_vod_form` PASS |
| 13 | 播放器控制条唤出 | PASS | 4/0/0 | 35s | 菜单命中，VOD 形态 |
| 14 | 播放器设置面板 | PASS | 4/0/0 | 40s | 设置面板官方 5 行全命中 |
| 15 | 关于页 | PASS | 5/0/0 | 19s | 经 MineActivity setting grid 关于项进入 AboutActivity；`about_anchors` 全命中 |
| 16 | 用户协议页 | PASS | 5/0/0 | 21s | 经 About 页用户协议进入 LegalTextActivity；`legal_anchors` 全命中 |
| 17 | 首页两段 BACK（go2Top→退出确认弹窗） | PASS | 7/0/0 | 23s | 两段 BACK 全部断言 PASS |
| 18 | 登录页三模式（扫码/手机号/账号密码） | PASS | 8/0/0 | 16s | 直启 LoginActivity，只切模式不登录；三面板全 PASS；末尾 BACK 回首页 |
| 19 | 个人中心 Phase 2 四入口（网络诊断/帮助与反馈/协议&隐私保护/扫码投屏） | **PASS** | 10/0/0 | 45s | 四入口依次进入 NetDiagnosis/HelpFeedback/ScrollableWebView/WebViewActivity 并 BACK 回首页；`no_new_crash` PASS |
| 20 | 通知中心直启页面（code14 仅页面级） | **PASS** | 6/0/0 | 18s | 直启 NotificationCenterActivity，标题+Tab 齐备、列表容器在场、DPAD_RIGHT 切「预约提醒」选中，BACK 回首页 |

## 4. 与 Round-018 对比

| 维度 | Round-018 | Round-019 | 变化 |
|---|---|---|---|
| 步骤 | PASS 19 / FAIL 0 / UNVERIFIED 2（21 步） | **PASS 19 / FAIL 0 / UNVERIFIED 2（21 步）** | 逐项一致 |
| 断言 | P120 / F0 / U2（122 条） | **P120 / F0 / U2（122 条）** | 不变 |
| overall / exit_code | UNVERIFIED / 0 | **UNVERIFIED / 0** | 一致 |
| defects.json / NEW_DEFECTS | 0 个 | **0 个** | 一致 |
| 工具 selftest | run_round 429/429、pngstat 12/12 | **run_round 429/429、pngstat 12/12** | 一致（工具未改） |
| 单测 | 862/0/0/0 | **885/0/0/0** | +23（SettingActivity / Mine 未登录态修复新增用例） |
| step 00 | PASS（11/0/0，12s） | **PASS（11/0/0，12s）** | build_clean 新 sha256=b8cbebf9… |
| step 03 / 07 | UNVERIFIED（数据态） | UNVERIFIED（数据态） | 一致 |
| step 04 MineActivity | PASS（P11/F0/U0） | **PASS（P11/F0/U0）** | 保持；SettingActivity 入口在补充实测中另行核对 |
| step 19 / 20 | PASS（P10 / P6） | **PASS（P10 / P6）** | 保持 |
| APK | 7,818,048 B / `c837af07195c…` | **7,846,816 B / `b8cbebf9cca4…`** | 新构建（SettingActivity + Mine 修复） |
| E2E 耗时 | 546s | **547s** | +1s（噪声级） |
| 新增核查 | — | **SettingActivity 补充实测** | 四 tab 实测可达、无崩溃（见 §6） |

## 5. 缺陷与 UNVERIFIED 说明

- **FAIL：0。NEW_DEFECT：0。** `defects.json` 为空数组，`defects.md` 无 App 缺陷、无工具/环境问题。
- **UNVERIFIED（2 步，数据态，非缺陷）**：
  - step 03：当前气泡行（服务端数据驱动）无「历史/收藏」气泡，`bubble_histfav_entry` UNVERIFIED（「入口不存在≠入口坏」），dump 已留档。
  - step 07：动态区「猜你想搜」全部缺失（数据驱动区块，接口/数据态可能不含），`deep_text:搜索页动态区:猜你想搜` UNVERIFIED；其余 6 条断言 PASS，dump 与截图已留档。
- 未重试掩盖任何 FAIL/UNVERIFIED；E2E 内置重试/补拍均按工具判据执行，原始产物保留在 `screenshots/`、`dumps/`、`asserts/`。

## 6. SettingActivity 补充实测（E2E 21 步之外，2026-12-23 03:23→03:24 CST）

明细见 `evidence/setting-supplement.md`，dump 在 `evidence/setting-supplement-dumps/`（01–12）、
截图在 `evidence/setting-supplement-shots/`。

- 进入：MineActivity 下滚至 setting grid 后 **tap「设置」节点中心 (212,364)，等 2s 直进
  `SettingActivity`**（tap 标题中心直接生效，未用 root/DPAD 兜底）；左栏四 tab 实际文案
  **播放设置 / 隐私设置 / 高级设置 / 分区管理** 齐备。
- **播放设置（只读）**：在线人数显示 **开启 `selected=true`**；清晰度 **720P 高清 `selected=true`**
  （另有 360P 流畅 / 480P 标清 / 1080P 蓝光 / 1080P+ 蓝光）；未改任何选项。
- **隐私设置**：列表成功加载，无加载中/空/错误态（无需重试）——「同步历史记录」「展示收藏记录」
  均 **开启 `selected=true`**，说明文案在场；无崩溃，只读未改。
- **高级设置**：`setting_advanced_desc` 为服务端下发的完整说明文本（非本地回落占位）；
  「个性化推荐」**开启 `selected=true`**。tap「关闭」弹出确认对话框：
  `alertTitle=关闭个性化内容推荐`，message 为服务端措辞（与本地回落不同），
  按钮 `button1=保持现状` / `button2=关闭`；**选「保持现状」后仍为开启**，未改持久化；无崩溃。
- **分区管理**：tap 后前台进入 **`RegionManageActivity`**（前 9 行：1 在追 / 2 精选 / 3 推荐 /
  4 影视 / 5 动画 / 6 TV专享 / 7 蓝色星球3 / 8 频道 / 9 番剧，均「已启用」）；BACK 返回
  SettingActivity，无崩溃。
- **已登录态 switch_account**：tap 中心后前台仍 MineActivity、未跳 LoginActivity，no-op 属实
  （未触发退出/登出；未登录态跳转路径需登出后验证，本轮按红线不登出，未臆造）。

## 7. 设备终态

- 2026-12-23 03:24:50 CST（见 `evidence/00-final-state.txt`）：前台 `com.wintersold1er.bilitv/.MainActivity`；`uid=0(root)`。
- `uname_count=1`、`uname_value=lsCoco`；`firstInstallTime=2026-12-18 04:02:31` 不变；`lastUpdateTime=2026-12-22 19:13:30`；versionName=`0.10.0-beta`，versionCode=`10010`；设备 `base.apk` sha256 与本地一致（`b8cbebf9cca4…`）。
- E2E 全程 21 条 `no_new_crash` 全部 PASS（0→0）；补充实测后 `logcat -b crash` / dropbox 目标包计数均为 0。
- 本轮未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER(26)，未 `adb kill-server`。
