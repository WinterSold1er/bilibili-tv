# Round-043 模拟器全功能 E2E 回归报告（27 步：step 21 skip 三行顺序断言 + step 26 hint logcat 兜底复验）

> 结论：**27 步全量执行完成，exit_code=0（`overall=UNVERIFIED`）**。步骤 **PASS 25 / FAIL 0 / UNVERIFIED 2**；
> 断言合计 **P169 / F0 / U2**（共 171 条）；E2E `defects.json` **0 个新缺陷**（`defects=[]`，NEW_DEFECT 0）。
> **本轮重点两项均已收口**：step 21 `setting_play_default` 现按 bounds top 升序断言三行
> **清晰度 → 跳过片头片尾 → 在线人数显示**（含新 skip 行）并 PASS（round-042 仅断言两行）；
> step 26 `danmaku_more_hint` **PASS**——dump 轮询捕获 `tv_player_hint='弹幕已关'` 与翻转方向一致
> （round-042 为 UNVERIFIED；工具新增的 dump 耗尽后 logcat `danmaku toggled` 兜底已随 selftest 541/541 覆盖，
> 本轮 dump 命中未触发兜底，见 §3 step 26 注）。step 19–26 全部保持 PASS。
> step 03/07 数据态 UNVERIFIED 与 round-042 一致。**播放正常**（step 11/12/13/14 全部 PASS）。
> 本轮验证对象为 E2E 工具改进（step 21 三行顺序断言、step 26 hint logcat 兜底，reviewer-020-2 APPROVE）；
> **app 代码自 round-042 未改**（工作树仅 `tools/emulator-e2e/{run_round.py,README.md}` 未提交改动，`git HEAD=dfa21f9`）；
> 单测 **1007/0/0/0**；APK sha256 **`79b150609c23d457…`**（7,890,639 B），**保数据 `install -r` 后设备 base.apk 与本地一致**，
> `firstInstallTime` 不变、`uname=lsCoco`（计数 1）。
> 本轮未修改任何应用代码或测试，未 `git commit/push`；除 `tools/emulator-e2e/README.md` 自测计数 540→541（唯一例外，实测 541/541）
> 外未改工具文件；未碰电视。

## 1. 构建、测试与部署

| 项 | 值 |
|---|---|
| 网络预检 | `ping -c 3 api.bilibili.com` 3/3 通（0 丢包，`a.w.bilicdn1.com` 221.15.71.64，rtt 0.181/0.247/0.363 ms，17:32:34）；step_00 `network_reachability` PASS；通道 logcat/dropbox/media_metrics/screencap/uiautomator 全部 OK（`summary.json` channels） |
| 工具自测 | `run_round.py --list`：**共 27 步（00–26）**；`--selftest`：**541/541 通过**（exit 0）；`pngstat.py --selftest`：**12/12 通过**（exit 0）。原始输出见 `evidence/preflight.txt`（另存 `/tmp/round043-selftest.log`、`--list`/`pngstat` 日志）。预检时无真实 `run_round.py` 进程（`pgrep -af run_round.py` 仅命中检查自身的 `bash -c`）；设备锁 `/tmp/emulator-e2e-emulator-5556.lock` 为 round-042 残留（`pid=2579647` 已确认未运行），未清除亦不影响开轮 |
| 单测 | `./gradlew :app:processDebugResources :app:cleanTestDebugUnitTest :app:testDebugUnitTest --offline --rerun-tasks` → **BUILD SUCCESSFUL**（7s，17:32:45→17:32:53，`unit_rc=0`）；XML 汇总（68 个文件）：**tests=1007 failures=0 errors=0 skipped=0**；原始输出见 `evidence/build-and-tests.txt` |
| 发布构建 | `./gradlew :app:assembleRelease --offline --rerun-tasks` → **BUILD SUCCESSFUL**（10s，44 actionable tasks: 44 executed，`assemble_rc=0`）；APK `app/build/outputs/apk/release/app-release.apk` **7,890,639 B**，sha256 **`79b150609c23d4578ee187ad6d31f1d4ecbdeb7ac277a9678067894b5e51be06`**（mtime 2026-12-24 17:33 +0800） |
| 部署 | **保数据安装**：先写 `evidence/00-pre/pre-install-login.txt`（17:33:10，设备仍为 round-042 APK `12e12db4…` 7,890,634 B，`firstInstallTime=2026-12-18 04:02:31`，`uname_count=1`/`uname_value=lsCoco`），再 `ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556 install -r` → `Success`（17:33:10→17:33:11，`install_rc=0`）；后写 `evidence/00-pre/post-install-login.txt`（17:33:11，设备 base.apk sha256 与本地一致 `79b15060…`，`lastUpdateTime=2026-12-24 09:33:10` 设备时区，`firstInstallTime` 不变，`uname_count=1`/`uname_value=lsCoco`）。未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER；仅查 uname 计数/值，无凭据明文 |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25，见 `evidence/00-health.log`）；step_00 `build_clean` PASS（3 dex + 0 so + resources.arsc，sha256=`79b150609c23d457…`，留档 `evidence/app-base.apk` sha256 一致）；dropbox 基线 N=3；`shell id` = `uid=0(root)`；预检/安装证据先暂存 `/tmp/round-043-pre/`，`--out` 空目录开轮后合并回 `evidence/`（工具防混轮：非空 `--out` 拒绝 rc=2） |

## 2. E2E 执行

- `run.log` 首行：轮次目录 `docs/e2e/rounds/round-043`；serial=`emulator-5556`；计划步骤 `['00' … '26']`（27 步）；设备锁 `/tmp/emulator-e2e-emulator-5556.lock`（独占持有中）。
- 墙钟 **751s**（`started_at=2026-12-24T17:33:27` → `finished_at=2026-12-24T17:45:58`，各步 `duration_s` 求和 737s；`evidence/e2e-invocation.txt`：`E2E_START_EPOCH=1798104807 E2E_END_EPOCH=1798105559 E2E_EXIT=0`）；进程退出码 **0**。
- stdout 收尾行：`SUMMARY round=round-043 steps=27 PASS=25 FAIL=0 UNVERIFIED=2 overall=UNVERIFIED exit_code=0`；`run.log` 尾部：`收尾前台: com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity` → `汇总: docs/e2e/rounds/round-043/summary.json / summary.tsv / defects.json / defects.md`。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`（0 个缺陷）、`defects.md`、`asserts/`、`dumps/`、`screenshots/`、`logs/`、`evidence/`。

## 3. 27 步结果

| 步 | 名称 | 判定 | 断言 P/F/U | 耗时 | 备注 |
|---|---|---|---|---|---|
| 00 | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | PASS | 11/0/0 | 13s | 通道全部 OK；build_clean PASS（sha256=`79b150609c23d457…`）；dropbox 基线 N=3；network_reachability PASS |
| 01 | 首页默认页（推荐） | PASS | 4/0/0 | 11s | 首页 tab 锚点命中 |
| 02 | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 12s | pixel_diff 命中 |
| 03 | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6s | 气泡行（服务端数据驱动）无「历史/收藏」气泡——入口不存在≠入口坏，dump 已留档（与 round-042 一致） |
| 04 | 气泡「个人中心」→MineActivity 个人中心页 | PASS | 11/0/0 | 18s | Cookie 态 Mine 新布局下 setting grid 全渲染 |
| 05 | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 21s | HistoryActivity，rail 命中 |
| 06 | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 32s | 收藏模式选中，计数可见 |
| 07 | 搜索页初始态 | UNVERIFIED | 6/0/1 | 16s | `deep_text:搜索页动态区:猜你想搜` **UNVERIFIED**（动态内容缺失，数据驱动区块不判 FAIL）；其余 6 条 PASS，「大家都在搜」命中 |
| 08 | 搜索关键词结果 | PASS | 5/0/0 | 27s | 关键词上屏，结果视觉变化 |
| 09 | 分区管理页（只读） | PASS | 4/0/0 | 23s | 分类行 9 个命中 |
| 10 | 直播广场页 | PASS | 4/0/0 | 9s | 直启 LiveSquareActivity |
| 11 | 直播广场→直播间播放 | PASS | 4/0/0 | 63s | `playback_screens` / `playback_metrics:直播解码会话` PASS |
| 12 | VOD 播放（首页首卡） | PASS | 5/0/0 | 59s | `playback_screens` / `playback_metrics:VOD解码会话` PASS |
| 13 | 播放器控制条唤出 | PASS | 4/0/0 | 34s | 菜单命中，VOD 形态 |
| 14 | 播放器设置面板 | PASS | 4/0/0 | 43s | 设置面板官方 5 行全命中 |
| 15 | 关于页 | PASS | 5/0/0 | 19s | 经 MineActivity setting grid 关于项进入 AboutActivity |
| 16 | 用户协议页 | PASS | 5/0/0 | 22s | 经 About 页用户协议进入 LegalTextActivity |
| 17 | 首页两段 BACK（go2Top→退出确认弹窗） | PASS | 7/0/0 | 23s | 两段 BACK 全部断言 PASS |
| 18 | 登录页三模式（扫码/手机号/账号密码） | PASS | 8/0/0 | 16s | 直启 LoginActivity，只切模式不登录；三面板全 PASS |
| 19 | 个人中心 Phase 2 四入口（网络诊断/帮助与反馈/协议&隐私保护/扫码投屏） | **PASS** | **10/0/0** | **50s** | 四入口依次进入并 BACK 回首页；网络诊断/帮助与反馈标题/WebView 两项全 PASS；`no_new_crash` PASS |
| 20 | 通知中心直启页面（code14 仅页面级） | **PASS** | **6/0/0** | **18s** | 直启 NotificationCenterActivity，锚点+终态+Tab 切换齐备 |
| 21 | 设置页四 tab（播放/隐私/高级/分区管理） | **PASS** | **10/0/0** | **37s** | 四 tab 齐备；**`setting_play_default` PASS：默认播放 pane 在场且三行按 bounds top 升序齐备（清晰度 → 跳过片头片尾 → 在线人数显示）——含新 skip 行断言**（round-042 仅断言「清晰度 + 在线人数显示」两行）；隐私/高级/分区管理段全 PASS |
| 22 | 播放实验室页（code6：倍速/4K chip + 脏检查对话框 + 恢复默认） | **PASS** | **10/0/0** | **35s** | 全部断言 PASS |
| 23 | 稍后再看页直启（WatchLaterActivity：标题 + 列表/空/错误终态） | **PASS** | **4/0/0** | **6s** | 终态断言 PASS；BACK 回首页 |
| 24 | 帮助与反馈 type1 快捷反馈 6 分类 + type3 联系客服面板 | **PASS** | **6/0/0** | **31s** | 6 分类全在场、切分类 doc 变化；type3 面板齐备 |
| 25 | Mine Cookie 登录态数据（info_bar/vip_bar/收藏容器→FavActivity/稍后再看容器→WatchLaterActivity） | **PASS** | **12/0/0** | **26s** | 登录态数据与两容器跳转全 PASS |
| 26 | 播放器「更多」二级面板 901 弹幕开关（906 后第二位：行值/切换翻转/hint/切回恢复） | **PASS** | **7/0/0** | **67s** | 901 第 2 位、初始「开启」；`danmaku_more_toggle`「开启」→「关闭」PASS；**`danmaku_more_hint` PASS：`tv_player_hint='弹幕已关'` 与翻转方向一致**（dump 轮询命中，本轮未走 logcat 兜底；切换前 `logcat -c` + `danmaku toggled` 兜底路径已在 selftest 541/541 中覆盖，含轮询耗尽/反向/负例夹具）；`danmaku_more_restore` 切回「开启」PASS；`no_new_crash` PASS |

## 4. 与 Round-042 对比

| 维度 | Round-042 | Round-043 | 变化 |
|---|---|---|---|
| 步骤 | PASS 24 / FAIL 0 / UNVERIFIED 3（27 步） | **PASS 25 / FAIL 0 / UNVERIFIED 2（27 步）** | **step 26 由 UNVERIFIED 转 PASS**；其余 26 步判定与 round-042 一致（step 03/07 仍 UNVERIFIED） |
| 断言 | P168 / F0 / U3（171 条） | **P169 / F0 / U2（171 条）** | +1 P / -1 U（仅 step26 hint） |
| overall / exit_code | UNVERIFIED / 0 | **UNVERIFIED / 0** | 不变（overall 由 step 03/07 决定） |
| defects.json / NEW_DEFECTS | 0 个 | **0 个** | 不变 |
| 单测 | 1007/0/0/0 | **1007/0/0/0** | 不变（app 代码未改） |
| 工具自测 | 526/526；pngstat 12/12 | **541/541；pngstat 12/12** | **+15**（step 21 三行顺序断言 + step 26 hint logcat 兜底夹具；README 计数 540→541 已修正） |
| APK | 7,890,634 B / `12e12db44013159f…` | **7,890,639 B / `79b150609c23d457…`** | 大小 +5 B、sha256 不同（app 源码未改；本轮新鲜 `assembleRelease --rerun-tasks` 重建，已保数据重装并与设备核对一致，step_00 `build_clean` PASS） |
| E2E 耗时 | 762s（墙钟）/ 742s（各步求和） | **751s（墙钟）/ 737s（各步求和）** | -11s / -5s（step 26 本轮 67s vs round-042 83s，hint 轮询命中更快） |
| dropbox data_app_crash | 3 | **3** | 基线不变；27 条 `no_new_crash` 全部 PASS（3→3） |
| 登录态 | uname=lsCoco 计数 1，firstInstallTime 不变 | **uname=lsCoco 计数 1（安装前后及终态各核对），firstInstallTime=2026-12-18 04:02:31 不变** | 保持 |
| step 21 skip 断言 | `setting_play_default` 只断言两行，未含 skip 行 | **三行 bounds top 升序断言（清晰度 → 跳过片头片尾 → 在线人数显示）PASS** | **工具改进实测收口** |
| step 26 hint | `danmaku_more_hint` UNVERIFIED（1600ms 窗口 6 次 dump 全无 hint） | **`danmaku_more_hint` PASS（`tv_player_hint='弹幕已关'`，与「开启」→「关闭」翻转一致）** | **本轮 dump 命中；logcat 兜底已随自测覆盖** |
| step 19–26 | 19–25 PASS；26 UNVERIFIED（仅 hint 时序） | **19–26 全部 PASS** | step 26 收口 |

## 5. 缺陷与 UNVERIFIED 说明

- **E2E 27 步：FAIL 0，NEW_DEFECT 0。** `defects.json` 为空数组，`defects.md` 记 App 缺陷 0 / 工具环境问题 0。
- **UNVERIFIED（2 步）**：
  - step 03：当前气泡行（服务端数据驱动）无「历史/收藏」气泡，`bubble_histfav_entry` UNVERIFIED（「入口不存在≠入口坏」），dump 已留档。
  - step 07：动态区「猜你想搜」缺失（数据驱动区块，接口/数据态可能不含），`deep_text:搜索页动态区:猜你想搜` UNVERIFIED；其余 6 条断言 PASS，「大家都在搜」命中，dump 与截图已留档。
- step 26 hint 本轮 PASS（dump 路径）；新增的 logcat 兜底路径在 `--selftest` 中以夹具覆盖（轮询耗尽→`danmaku toggled` 方向判据、反向路径、负例均在 541/541 内），本轮真实设备 dump 已命中 hint，故兜底未被真实触发——如实区分，未夸大。
- 未重试掩盖任何 FAIL/UNVERIFIED；E2E 内置重试/补拍均按工具判据执行，原始产物保留在 `screenshots/`、`dumps/`、`asserts/`、`logs/`。

## 6. 设备终态

- E2E 终态（`run.log` 17:45:58）：前台 `com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity`；dropbox 仍为基线 3 条，27 条 `no_new_crash` 全部 PASS（3→3）。
- 终态复核（17:46:34，`evidence/00-final-state.txt`）：前台 `topResumedActivity=...MainActivity`；`uname` 计数 1、值 `lsCoco`；`dumpsys dropbox --print data_app_crash` 条目仍为 3（全部 2026-12-22：21:29:48 / 21:30:09 / 23:25:36，无新增）；设备 base.apk sha256 `79b15060…` 与本地一致；`firstInstallTime=2026-12-18 04:02:31` 不变，`lastUpdateTime=2026-12-24 09:33:10`（设备时区）。
- 本轮未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER，未 `adb kill-server`；仅用 `emulator-5556`（`ANDROID_ADB_SERVER_PORT=5041`），未碰电视。
- 唯一例外改动：`tools/emulator-e2e/README.md` 自测计数 `540/540` → `541/541`（2 处，与实测一致）；其余工作树改动（`run_round.py` 等）为本轮之前既有未提交改动，本轮未动。未 `git commit/push`。
