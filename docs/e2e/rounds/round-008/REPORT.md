# Round-008 模拟器全功能 E2E 回归报告

> 结论：**18 步全量执行完成，exit_code=1**。步骤 **PASS 13 / FAIL 1 / UNVERIFIED 4**；
> 断言合计 **P78 / F2 / U5**（共 85 条）；`defects.json` **2 个 NEW_DEFECT**，均在 step 17（首页 BACK 退出确认弹窗）。
> 与 Round-007 基线（14 PASS / 0 FAIL / 4 UNVERIFIED，P81/F0/U4，`defects.json=[]`，exit_code=0）相比：
> **step 17 由 PASS 回退为 FAIL**（`pixel_diff:退出弹窗出现` MEANDIFF=1.097 < 2.0；`exit_dialog` dump 未见弹窗），
> 其余差异为 step 07 新增 2 项动态区 UNVERIFIED、step 12 由 UNVERIFIED 恢复 PASS。
> 本轮未改动任何应用代码、E2E 脚本或断言；FAIL 未重试掩盖，原始产物已保留。
> 工具链 selftest 全绿；单测 608/0/0/0；Release 构建成功；保数据安装后登录态保留。

## 1. 构建、测试与部署

| 项 | 值 |
|---|---|
| 工具链 selftest | `run_round.py --selftest` → **SELFTEST: 344/344 通过**（exit=0）；`pngstat.py --selftest` → **SELFTEST: 12/12 通过**（exit=0） |
| 单测 | `./gradlew :app:processDebugResources :app:testDebugUnitTest` → **BUILD SUCCESSFUL**；`--rerun-tasks` 真实重跑 2026-12-22 18:13:39→18:13:49 CST，**tests=608 failures=0 errors=0 skipped=0**（50 个 XML，XML 时间戳新鲜） |
| 发布构建 | `./gradlew :app:assembleRelease` → **BUILD SUCCESSFUL in 51s**（44 actionable tasks: 15 executed, 1 from cache, 28 up-to-date），2026-12-22 18:13:52→18:14:43 CST |
| APK | `app/build/outputs/apk/release/app-release.apk`，7,709,521 B，sha256 `5826491064d3ff4c6d28bdb127610089018d08926d522fc5a9e9c816badd9cbf`；轮内 `evidence/00-apk-info.txt` 与设备 `base.apk` sha256 一致 |
| 覆盖安装 | `ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556 install -r app/build/outputs/apk/release/app-release.apk` → `Performing Streamed Install / Success`，2026-12-22 18:15:06 CST（未卸载、未 `pm clear`、未清数据） |
| 登录态保留 | `bilitv_auth.xml` 中 `name="uname"` 值为 `lsCoco`：安装前计数 1、安装后计数 1（仅校验 uname 键与计数，未输出 token/SESSDATA/cookie，见 `evidence/00-pre-install-login.txt` / `00-post-install-login.txt`）；`firstInstallTime=2026-12-18 04:02:31` 安装前后不变；`lastUpdateTime` 由 `2026-12-19 19:25:14` 更新为 `2026-12-22 10:15:06`（设备本地时区 UTC） |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25）；`build_clean` PASS（3 dex + 0 so + resources.arsc，关键字 `INSTRUMENT|instrLog|instrument4003|FAULT-INJECT` 无命中） |

构建与单测原始输出摘要见 `evidence/build-and-tests.txt`。

## 2. E2E 执行命令与耗时

```bash
ANDROID_ADB_SERVER_PORT=5041 python3 tools/emulator-e2e/run_round.py \
  --serial emulator-5556 --out docs/e2e/rounds/round-008 \
  --baseline docs/e2e/rounds/round-007/summary.json \
  --known-defects docs/e2e/rounds/round-007/defects.json
```

- 开始：`2026-12-22T18:16:30`；结束：`2026-12-22T18:23:58`；墙钟 **448s**；进程退出码 **1**（`overall=FAIL`）。
- 前置：设备 `adb devices` 为 `device`，`adb shell id` 为 `uid=0(root)`；运行前确认无其它 `run_round` 进程（`/tmp/emulator-e2e-emulator-5556.lock` 内 pid 1213471 已不存在，属残留锁文件）。
- `--out` 说明：`run_round.py` 拒绝已存在且非空的 `--out` 目录（防混轮）。本轮安装前后证据先暂存 `/tmp/round008/evidence-stash/`，E2E 完成后再并回 `docs/e2e/rounds/round-008/evidence/`，内容未改动。
- 通道状态：`logcat/dropbox/media_metrics/screencap/uiautomator` 全部 **OK**；`could not get idle state` 全文命中 **0** 次；全程 dropbox 目标包崩溃计数 0→0（`no_new_crash` 全部 PASS）。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`screenshots/`、`dumps/`、`evidence/`、`asserts/`、`logs/`、`REPORT.md`（本文件）、`evidence/build-and-tests.txt`、`evidence/00-pre-install-login.txt`、`evidence/00-post-install-login.txt`。

## 3. 18 步结果明细

| 步 | slug | 步骤 | verdict | P/F/U | 耗时(s) | 结论/证据 |
|---|---|---|---|---|---|---|
| 00 | setup | 轮次准备 | PASS | 11/0/0 | 14 | 几何/冷启动/版本/构建洁净/logcat/dropbox/通道/网络全通过 |
| 01 | home-default | 首页默认页 | PASS | 4/0/0 | 11 | MainActivity，tab 锚点「推荐/在追」 |
| 02 | home-tab-walk | 首页 tab 遍历 | PASS | 4/0/0 | 13 | 推荐→影视→动画，pixel_diff MEANDIFF=76.158 |
| 03 | bubble-histfav-entry | 气泡「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 7 | 服务端气泡行无该气泡（数据态，与 Round-007 一致） |
| 04 | bubble-mine-overlay | 我的覆盖页 | PASS | 6/0/0 | 22 | 覆盖页顶部「直播广场」/底部「会员影视榜」命中，滚动 pixel_diff MEANDIFF=44.333 |
| 05 | histfav-page | 在追→常看→历史收藏 | PASS | 4/0/0 | 22 | HistoryActivity，历史记录/我的收藏锚点命中 |
| 06 | fav-page | 收藏页 | PASS | 8/0/0 | 32 | 收藏模式 rail 切换与内容区渲染通过 |
| 07 | search-page | 搜索页初始态 | UNVERIFIED | 5/0/2 | 13 | 静态区「综合/默认排序」PASS；动态区「猜你想搜」「热门搜索」缺失（数据驱动，不判 FAIL） |
| 08 | search-query | 搜索关键词结果 | PASS | 5/0/0 | 26 | 输入 mv 上屏，pixel_diff MEANDIFF=22.497 |
| 09 | region-manage | 分区管理页（只读） | PASS | 4/0/0 | 23 | `region_list_container/rv_region_manage` 命中，分类行 9 个 |
| 10 | live-square | 直播广场页 | PASS | 4/0/0 | 22 | LiveSquareActivity，「全部推荐」命中 |
| 11 | live-room | 直播广场→直播间播放 | PASS | 4/0/0 | 77 | 进直播流+解码证据（新增 22 条记录，解码类 2）；首帧黑帧为加载态，重试 1/2 后起播 |
| 12 | player-vod | VOD 播放（首页首卡） | PASS | 5/0/0 | 56 | 预览 tap 起播，两帧非黑（mean=79.620/79.643），VOD 形态菜单 PASS，解码记录 20 条（Round-007 的 UNVERIFIED 本轮未复现） |
| 13 | player-menu | 播放器控制条唤出 | PASS | 4/0/0 | 35 | 首轮命中菜单 rid + 清晰度 label `720P 高清` |
| 14 | player-settings-panel | 播放器设置面板 | PASS | 4/0/0 | 40 | 官方 5 行全命中（播放方式/弹幕设置/线路/全屏长按【OK】效果/更多），无「自动播放」 |
| 15 | about-page | 关于页 | UNVERIFIED | 1/0/1 | 0 | 官方 VIP 中心无「关于我们」入口——无官方 UI 入径（与 Round-007 一致） |
| 16 | legal-agreement | 用户协议页 | UNVERIFIED | 1/0/1 | 0 | 官方 VIP 中心无「用户协议」入口——无官方 UI 入径（与 Round-007 一致） |
| 17 | exit-dialog | 首页 BACK 退出弹窗 | **FAIL** | 3/2/0 | 16 | BACK 后 dump 未见弹窗；pixel_diff MEANDIFF=1.097 < 2.0（见 §4、§5） |

汇总：**步骤 PASS 13 / FAIL 1 / UNVERIFIED 4**；**断言 P78 / F2 / U5**（共 85 条）；`defects.json` 含 **2 个 NEW_DEFECT**（均 step 17）。

### 3.1 与 Round-007 基线对比

| 指标 | Round-007 | Round-008 | 差异 |
|---|---|---|---|
| 步骤 PASS/FAIL/UNVERIFIED | 14 / 0 / 4 | 13 / 1 / 4 | step 17 PASS→FAIL；step 12 UNVERIFIED→PASS |
| 断言 P/F/U | 81 / 0 / 4 | 78 / 2 / 5 | step 17 新增 F2；step 07 新增 U2；step 12 U1→P（净 P−3/F+2/U+1） |
| 总断言数 | 85 | 85 | 0 |
| 退出码 / defects | 0 / `[]` | 1 / 2 个 NEW_DEFECT | 2 个新缺陷（step 17） |
| step 00/01/02/04/05/06/08/09/10/11/13/14 | 全 PASS | 全 PASS | 一致 |
| step 03/15/16 | UNVERIFIED（数据/设计态） | UNVERIFIED（数据/设计态） | 原因完全一致 |

## 4. 关键步骤实测证据

### 4.1 step 17 FAIL（NEW_DEFECT ×2）

- `pixel_diff:退出弹窗出现` FAIL：`MEANDIFF=1.097 < 2.0`（`{'meandiff': 1.097, 'maxdiff': 226, 'changedfrac': 0.0085}`），证据 `screenshots/17-exit-dialog-before.png` → `screenshots/17-exit-dialog.png`。
- `exit_dialog` FAIL：BACK 后 `dumps/17-dialog.xml`（41630B）未见 `exit_cancel`/`exit_confirm` id 与「取消/确定」文案（实测 dump 为首页内容，含「BiliTV · 学习项目」等首页文本）；`asserts/17-exit-dialog.asserts.tsv` 同口径记录。
- 同步 PASS：`screen_not_blank`（mean=63.728 stddev=36.390）、`activity`（MainActivity）、`no_new_crash`（dropbox 0→0）。
- 工具收尾阶段（step 17 之后）日志记录「检测到残留退出弹窗——tap「取消」关闭」两次、第 2 轮复验「弹窗已关闭」，收尾前台为 `MainActivity`。本报告不据此推断根因：step 17 的 dump/截图证据本身未见弹窗，FAIL 按原始断言保留，未重试。

### 4.2 step 07 UNVERIFIED（动态区数据态）

- PASS：`screen_not_blank`、`activity`（SearchActivity）、软键盘区域 `stddev=23.945 >= 1.5`、`deep_text:搜索页静态区`（综合/默认排序）、`no_new_crash`。
- UNVERIFIED：`deep_text:搜索页动态区:猜你想搜`、`deep_text:搜索页动态区:热门搜索`——动态内容全部缺失，工具按「数据驱动区块，接口/数据态可能不含，不判 FAIL」处理，dump 已留档 `dumps/07-search.xml`。Round-007 同步 PASS（7/0/0），本轮为数据态波动，未判 FAIL。

### 4.3 step 12 恢复 PASS

- 预览页锚点命中 → tap `btn_preview_play` 中心 `(134,625)`（triggers=1, polls=1）起播确认；两帧 `12-player-vod.png`/`-2` 非黑（mean=79.620/79.643）；`content_type_vod_form` VOD 形态菜单首轮确认；`playback_metrics:VOD解码会话` 新增 20 条记录（解码类 2/播放会话类 17/其它 1，`OMX.google.aac.decoderx2`、`OMX.google.h264.decoder…`）。Round-007 的 `content_type_vod_form` UNVERIFIED 本轮未复现。

### 4.4 step 11 直播播放（PASS）

- 直播卡片 tap 后重试一次进入 `PlayerActivity`；首帧黑帧判定为加载态，1/2 轮重试后起播画面非黑（`11-live-room.png` mean=80.821）；`playback_metrics:直播解码会话` 新增 22 条记录（解码类 2/播放会话类 19/其它 1）；无新崩溃。

### 4.5 step 14 设置面板（PASS，无回退）

- 预览起播 → 菜单首轮命中 → tap `btn_menu_settings` 中心 `(569,636)` → `14-panel.xml`（40065B）官方 5 行全命中：播放方式/弹幕设置/线路/全屏长按【OK】效果/更多，无已移除行「自动播放」。

## 5. 缺陷与未验证项

- **App 缺陷（2，均为 NEW）**：
  - `EMU-17-pixel-diff-`（medium，step 17）：`pixel_diff:退出弹窗出现`，预期 `>=2.0`，实际 `meandiff=1.097`。
  - `EMU-17-exit-dialog`（medium，step 17）：`exit_dialog`，预期 `exit_cancel+exit_confirm` 或 取消/确定 文案，实际 dump 未见。
  - 详见 `defects.json` / `defects.md`。本轮未修改代码，未重试掩盖。
- **UNVERIFIED（4 步 / 5 条断言）**：
  - step 03：服务端气泡行无「历史/收藏」气泡（数据态）。
  - step 07：动态区「猜你想搜」「热门搜索」缺失（数据态）。
  - step 15/16：官方 VIP 中心无「关于我们」「用户协议」入口，无官方 UI 导航路径（设计态，页面断言未执行）。
- **工具/环境问题（0）**：通道全 OK，无 `could not get idle state`；step 17 的 FAIL 为断言级证据缺失，按 app 缺陷记录（不归入工具问题）。

## 6. 设备终态与证据清单

- 设备终态（2026-12-22 18:24:24 CST 复核）：`adb shell id` = `uid=0(root)`；前台 `mCurrentFocus = com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity`；进程存活（pidof 有返回）；`dumpsys package` versionName=`0.10.0-beta` versionCode=`10010`，`firstInstallTime=2026-12-18 04:02:31`（未变），`lastUpdateTime=2026-12-22 10:15:06`；`bilitv_auth.xml` 中 `uname_count=1`、`uname_value=lsCoco`（登录态保留，未卸载、未清数据、未点退出登录、未发 KEYCODE_POWER）；`dumpsys dropbox --print` 可读（全量 61 条，目标包本轮增量 0→0）。
- 证据清单（`docs/e2e/rounds/round-008/`）：`REPORT.md`、`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`screenshots/`（含 `17-exit-dialog*.png`）、`dumps/`（含 `17-dialog.xml`）、`asserts/`（含 `17-exit-dialog.asserts.tsv`）、`logs/`、`evidence/`（`00-apk-info.txt`、`00-dropbox-list.txt`、`00-health.log`、`00-logcat-probe.txt`、`00-screen-probe.png`、`11-*`、`12-*`、`app-base.apk`、`build-and-tests.txt`、`00-pre-install-login.txt`、`00-post-install-login.txt`）。
- 构建/安装原始日志（/tmp）：`selftest.log`、`unit-test*.log`、`release-build.log`、`install.log`、`e2e.log`。

## 补充诊断（2026-12-22）—— step 17 FAIL 根因：工具断言过时，非 App 缺陷

> 本节为执行后补充诊断，**不改写上文任何原始数据/断言**（P78/F2/U5、step 17 的
> `pixel_diff` MEANDIFF=1.097 与 `exit_dialog` FAIL 记录、2 个 NEW_DEFECT 均保留）。

- **结论**：step 17 FAIL 的根因是工具 `tools/emulator-e2e/run_round.py` 的 `step_17`
  仍用旧假设「冷启动后按一次 BACK 必出退出弹窗」；App 已落地官方 BACK 两段语义——
  内容区持焦 BACK → go2Top（回顶 + 焦点收至顶栏 tab 行）并消费，顶栏持焦 BACK →
  ExitConfirmDialog。官方证据见 decoded `MainActivity.smali:3886-3940`
  （`dispatchKeyEvent :cond_24`：`MainFragment.f2()` 为假 → `go2Top()` 并 return）
  与 `:8394-8425`（`onBackPressed` 500 ms 去抖）。
- **复核证据**：本轮 `dumps/17-dialog.xml` 的 focused 节点为 `tab_item` 且无 exit ids，
  即一次 BACK 已完成 go2Top；2026-12-22 emulator-5556 手动探针（冷启动
  `row_card_root` → 1×BACK → `tab_item` 无弹窗 → 2×BACK → 命中 `exit_cancel`/
  `exit_confirm` +「取消/确定」→ BACK 关闭）与官方语义逐条吻合，**App 无回归**。
  round-007 及更早的 step 17 PASS 是 BACK 语义对齐落地前的旧行为，不能作为当前期望。
- **修复与待验证**：`step_17` 已按官方两段语义重写（内容区首 BACK 断言
  `back_go_top_official`、第二 BACK 验弹窗；顶栏直达则一次 BACK 验弹窗），
  selftest 344/344 → 357/357；完整证据链见
  [`DIAGNOSIS-step17.md`](DIAGNOSIS-step17.md)。reviewer-7 整改后顶栏判据集合
  修正为 `tab_item`/`region_tab`/`bubble`/`bubble_server`/`bubble_marketing`
  （仅 `tabScroll`/`bubbleList` 容器内 focusable 根，删 `tab_title`/`bubble_text`/
  `follow_tab_root`），残留弹窗与 `17-after-go2top` dump 不可用成对 UNVERIFIED
  且不盲发 BACK，selftest 增至 371/371。修复后尚未跑过真实轮次——
  round-009 需用新 APK + 新工具重跑 step 17 确认。
