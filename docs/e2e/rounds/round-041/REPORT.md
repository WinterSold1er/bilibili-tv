# Round-041 模拟器全功能 E2E 回归报告（27 步：fetchViewV2 空白口径修复复验）

> 结论：**27 步全量执行完成，exit_code=0（`overall=UNVERIFIED`）**。步骤 **PASS 25 / FAIL 0 / UNVERIFIED 2**；
> 断言合计 **P169 / F0 / U2**（共 171 条）；E2E `defects.json` **0 个新缺陷**（`defects=[]`，NEW_DEFECT 0）。
> step 03/07 数据态 UNVERIFIED 与 round-040 一致；**step 19–26 全部保持 PASS**；
> **播放正常**（step 11/12/13/14 全部 PASS）。
> 本轮验证对象为 fetchViewV2 空白双空口径修复（`isEmptyStr` → 统一 `isBlankStr` trim 判空，与
> `shouldRequestViewV2` 同口径）+ roomId 百分号解码正例，工作树未提交改动；
> 单测 **1004/0/0/0**（较 round-040 的 1002 **新增 2 条** `CardViewV2Test`：15/0/0/0，
> 原 13 条 + 空白双空同口径纯函数/源码接线 + `extractRoomIdPercentDecodedCases` 解码正例）；
> APK sha256 **`7ca1467b81f4343c…`**，7,890,126 B，**保数据 `install -r` 后设备 base.apk 与本地一致**，
> `firstInstallTime` 不变、`uname=lsCoco`（计数 1）。
> 本轮未修改任何应用代码、测试或 E2E 工具链，未 `git commit/push`；未碰电视。

## 1. 构建、测试与部署

| 项 | 值 |
|---|---|
| 网络预检 | `ping -c 3 api.bilibili.com` 3/3 通（0 丢包，`a.w.bilicdn1.com` 221.15.71.65，rtt 0.216/0.272/0.375 ms）；step_00 `network_reachability` PASS；通道 logcat/dropbox/media_metrics/screencap/uiautomator 全部 OK（`summary.json` channels） |
| 工具自测 | `run_round.py --list`：**共 27 步（00–26）**；`--selftest`：**526/526 通过**；`pngstat.py --selftest`：**12/12 通过**。原始输出见 `evidence/preflight.txt`（2026-12-24 16:28:34，`git HEAD: 9b42a5f`）。预检时无真实 `run_round.py` 进程（`ps '[r]un_round\.py'` 无命中）；设备锁 `/tmp/emulator-e2e-emulator-5556.lock` 为 round-040 残留（`pid=2504442` 已确认未运行，`flock -n` 判定 lock-free），未清除亦不影响开轮 |
| 单测 | `./gradlew :app:processDebugResources :app:cleanTestDebugUnitTest :app:testDebugUnitTest --offline --rerun-tasks` → **BUILD SUCCESSFUL**（22 actionable tasks: 22 executed，16:29:10→16:29:18，`EXIT=0`）；XML 汇总（68 个文件，mtime 16:29:18）：**tests=1004 failures=0 errors=0 skipped=0**，其中 `CardViewV2Test` 15/0/0/0；原始输出见 `evidence/build-and-tests.txt` |
| 发布构建 | `./gradlew :app:assembleRelease --offline --rerun-tasks` → **BUILD SUCCESSFUL**（44 executed，16:29:24→16:29:34，`EXIT=0`）；APK `app/build/outputs/apk/release/app-release.apk` **7,890,126 B**，sha256 **`7ca1467b81f4343c7116e8b7db18f607e3119e086de157b7608fd36e4dfbef55`**（mtime 2026-12-24 16:29:34 +0800） |
| 部署 | **保数据安装**：先写 `evidence/00-pre/pre-install-login.txt`（16:29:41，设备仍为 round-040 APK `ca3f122522989d1d…` 7,890,121 B，`firstInstallTime=2026-12-18 04:02:31`，`uname_count=1`/`uname_value=lsCoco`），再 `ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556 install -r` → `Success`（16:29:45，`install_rc=0`）；后写 `evidence/00-pre/post-install-login.txt`（16:29:45，设备 base.apk sha256 与本地一致 `7ca1467b…`，`lastUpdateTime=2026-12-24 08:29:45` 设备时区，`firstInstallTime` 不变，`uname_count=1`/`uname_value=lsCoco`）。未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER；仅查 uname 计数/值，无凭据明文 |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25，见 `evidence/00-health.log`）；step_00 `build_clean` PASS（3 dex + 0 so + resources.arsc，sha256=`7ca1467b81f4343c…`，留档 `evidence/app-base.apk` sha256 一致）；dropbox 基线 N=3；`shell id` = `uid=0(root)`；预检/安装证据先暂存 `/tmp/round-041-pre/`，`--out` 空目录开轮后合并回 `evidence/`（工具防混轮：非空 `--out` 拒绝 rc=2） |

## 2. E2E 执行

- `run.log` 首行：轮次目录 `docs/e2e/rounds/round-041`；serial=`emulator-5556`；计划步骤 `['00' … '26']`（27 步）；设备锁 `/tmp/emulator-e2e-emulator-5556.lock`（独占持有中）。
- 墙钟 **736s**（`started_at=2026-12-24T16:29:54` → `finished_at=2026-12-24T16:42:10`，各步 `duration_s` 求和 717s；`evidence/e2e-invocation.txt`：`E2E_START_EPOCH=1798100994 E2E_END_EPOCH=1798101730 E2E_EXIT=0`）；进程退出码 **0**。
- stdout 收尾行：`SUMMARY round=round-041 steps=27 PASS=25 FAIL=0 UNVERIFIED=2 overall=UNVERIFIED exit_code=0`；`run.log` 尾部：`收尾前台: com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity` → `汇总: docs/e2e/rounds/round-041/summary.json / summary.tsv / defects.json / defects.md`。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`（0 个缺陷）、`defects.md`、`asserts/`、`dumps/`、`screenshots/`、`logs/`、`evidence/`。

## 3. 27 步结果

| 步 | 名称 | 判定 | 断言 P/F/U | 耗时 | 备注 |
|---|---|---|---|---|---|
| 00 | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | PASS | 11/0/0 | 13s | 通道全部 OK；build_clean PASS（sha256=`7ca1467b81f4343c…`）；dropbox 基线 N=3；network_reachability PASS |
| 01 | 首页默认页（推荐） | PASS | 4/0/0 | 11s | 首页 tab 锚点命中 |
| 02 | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 12s | pixel_diff 命中 |
| 03 | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6s | 气泡行（服务端数据驱动）无「历史/收藏」气泡——入口不存在≠入口坏，dump 已留档（与 round-040 一致） |
| 04 | 气泡「个人中心」→MineActivity 个人中心页 | PASS | 11/0/0 | 18s | Cookie 态 Mine 新布局下 setting grid 全渲染 |
| 05 | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 21s | HistoryActivity，rail 命中 |
| 06 | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 32s | 收藏模式选中，计数可见 |
| 07 | 搜索页初始态 | UNVERIFIED | 6/0/1 | 15s | `deep_text:搜索页动态区:猜你想搜` **UNVERIFIED**（动态内容缺失，数据驱动区块不判 FAIL）；其余 6 条 PASS，「大家都在搜」命中 |
| 08 | 搜索关键词结果 | PASS | 5/0/0 | 26s | 关键词上屏，结果视觉变化 |
| 09 | 分区管理页（只读） | PASS | 4/0/0 | 23s | 分类行 9 个命中 |
| 10 | 直播广场页 | PASS | 4/0/0 | 9s | 直启 LiveSquareActivity |
| 11 | 直播广场→直播间播放 | PASS | 4/0/0 | 53s | `playback_screens` / `playback_metrics:直播解码会话` PASS（新增播放证据 20 条） |
| 12 | VOD 播放（首页首卡） | PASS | 5/0/0 | 61s | `playback_screens` / `playback_metrics:VOD解码会话` PASS（新增播放证据 22 条） |
| 13 | 播放器控制条唤出 | PASS | 4/0/0 | 35s | 菜单命中，VOD 形态 |
| 14 | 播放器设置面板 | PASS | 4/0/0 | 40s | 设置面板官方 5 行全命中 |
| 15 | 关于页 | PASS | 5/0/0 | 19s | 经 MineActivity setting grid 关于项进入 AboutActivity |
| 16 | 用户协议页 | PASS | 5/0/0 | 21s | 经 About 页用户协议进入 LegalTextActivity |
| 17 | 首页两段 BACK（go2Top→退出确认弹窗） | PASS | 7/0/0 | 23s | 两段 BACK 全部断言 PASS |
| 18 | 登录页三模式（扫码/手机号/账号密码） | PASS | 8/0/0 | 16s | 直启 LoginActivity，只切模式不登录；三面板全 PASS |
| 19 | 个人中心 Phase 2 四入口（网络诊断/帮助与反馈/协议&隐私保护/扫码投屏） | **PASS** | 10/0/0 | 45s | 四入口依次进入并 BACK 回首页；网络诊断终态「网络一切正常哦~」；`no_new_crash` PASS |
| 20 | 通知中心直启页面（code14 仅页面级） | **PASS** | 6/0/0 | 18s | 直启 NotificationCenterActivity，标题+Tab 齐备、DPAD_RIGHT 切「预约提醒」选中 |
| 21 | 设置页四 tab（播放/隐私/高级/分区管理） | **PASS** | **10/0/0** | **37s** | 四 tab 齐备；播放/隐私/高级对话框/分区管理导航全 PASS |
| 22 | **播放实验室页（code6：倍速/4K chip + 脏检查对话框 + 恢复默认）** | **PASS** | **10/0/0** | **35s** | 全部断言 PASS |
| 23 | **稍后再看页直启（WatchLaterActivity：标题 + 列表/空/错误终态）** | **PASS** | **4/0/0** | **6s** | 终态 kind=error：`retry_button` + `state_text='加载失败：响应解析失败'`，终态断言 PASS；BACK ≤3s 回首页 |
| 24 | **帮助与反馈 type1 快捷反馈 6 分类 + type3 联系客服面板** | **PASS** | **6/0/0** | **31s** | 6 分类全在场、切分类 doc 变化；type3「扫码反馈问题」+ `help_kefu_qr` + 设备信息齐备 |
| 25 | **Mine Cookie 登录态数据（info_bar/vip_bar/收藏容器→FavActivity/稍后再看容器→WatchLaterActivity）** | **PASS** | **12/0/0** | **25s** | `tv_uid='UID 9261535'`；vip_bar 屏内且 `vip_buy_btn='立即开通'`；收藏容器 bounds=(128, 366, 448, 551) → FavActivity（`tv_page_title=历史/收藏` + `tv_folder_title='默认收藏夹'`），BACK ≤3s 回 Mine；稍后再看容器 bounds=(471, 366, 791, 551) → WatchLaterActivity 终态 kind=error（`retry_button` + `state_text='加载失败：响应解析失败'`，终态断言 PASS）；升级提示 `tv_prompt='已是最新版本'` |
| 26 | **播放器「更多」二级面板 901 弹幕开关（906 后第二位：行值/切换翻转/hint/切回恢复）** | **PASS** | **7/0/0** | **66s** | `danmaku_more_row`/`danmaku_more_toggle`（'开启'→'关闭'）/`danmaku_more_hint`（`tv_player_hint='弹幕已关'`）/`danmaku_more_restore`（'开启'）/`danmaku_more_back`/`activity`/`no_new_crash` 全部 PASS |

## 4. 与 Round-040 对比

| 维度 | Round-040 | Round-041 | 变化 |
|---|---|---|---|
| 步骤 | PASS 25 / FAIL 0 / UNVERIFIED 2（27 步） | **PASS 25 / FAIL 0 / UNVERIFIED 2（27 步）** | 不变 |
| 断言 | P169 / F0 / U2（171 条） | **P169 / F0 / U2（171 条）** | 不变 |
| overall / exit_code | UNVERIFIED / 0 | **UNVERIFIED / 0** | 不变（剩余 UNVERIFIED 均为 step 03/07 数据态） |
| defects.json / NEW_DEFECTS | 0 个 | **0 个** | 不变 |
| 单测 | 1002/0/0/0（`CardViewV2Test` 13） | **1004/0/0/0（`CardViewV2Test` 15）** | **+2**（fetchViewV2 空白口径 `isBlankStr` 统一：空白双空同口径纯函数/源码接线断言；roomId 百分号解码正例 `extractRoomIdPercentDecodedCases`；工作树未提交改动） |
| 工具自测 | 526/526；pngstat 12/12 | **526/526；pngstat 12/12** | 不变 |
| APK | 7,890,121 B / `ca3f122522989d1d…` | **7,890,126 B / `7ca1467b81f4343c…`** | 大小 +5 B、不同 sha256（空白口径修复重建，本轮已保数据重装并与设备核对一致） |
| E2E 耗时 | 752s（墙钟）/ 736s（各步求和） | **736s（墙钟）/ 717s（各步求和）** | 基本持平（略快 16s） |
| dropbox data_app_crash | 3 | **3** | 基线不变；27 条 `no_new_crash` 全部 PASS（3→3） |
| 登录态 | uname=lsCoco 计数 1，firstInstallTime 不变 | **uname=lsCoco 计数 1（安装前后及终态各核对），firstInstallTime=2026-12-18 04:02:31 不变** | 保持 |
| fetchViewV2 空白口径 | `isEmptyStr` 双空门控（纯空白 `" "` 会误发请求） | **`isBlankStr`（trim 后判空）与 `shouldRequestViewV2` 同口径**：空白双空仍 `postError "缺少 card_type/object_id"` 不发 HTTP；单测新增正例/接线断言全绿；E2E 27 步无回归、播放正常（step 11–14 PASS） | 修复复验通过 |
| roomId 解码 | — | **新增正例**：`roomId=%34%35%36→456`（带前后参数）、混合 `%3456`、键 `%72oomId`、解码后 `abc→-1`；`CardViewV2Test` 15/0/0/0 | 新增 |
| step 19–26 | 全部 PASS | **全部 PASS** | 无回归 |

## 5. 缺陷与 UNVERIFIED 说明

- **E2E 27 步：FAIL 0，NEW_DEFECT 0。** `defects.json` 为空数组，`defects.md` 记 App 缺陷 0 / 工具环境问题 0。
- **UNVERIFIED（2 步，数据态，非另行判 FAIL）**：
  - step 03：当前气泡行（服务端数据驱动）无「历史/收藏」气泡，`bubble_histfav_entry` UNVERIFIED（「入口不存在≠入口坏」），dump 已留档。
  - step 07：动态区「猜你想搜」缺失（数据驱动区块，接口/数据态可能不含），`deep_text:搜索页动态区:猜你想搜` UNVERIFIED；其余 6 条断言 PASS，「大家都在搜」命中，dump 与截图已留档。
- 未重试掩盖任何 FAIL/UNVERIFIED；E2E 内置重试/补拍均按工具判据执行，原始产物保留在 `screenshots/`、`dumps/`、`asserts/`、`logs/`。

## 6. 设备终态

- E2E 终态（`run.log` 16:42:10）：前台 `com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity`；dropbox 仍为基线 3 条，27 条 `no_new_crash` 全部 PASS（3→3）。
- 终态复核（16:42:24，`evidence/00-final-state.txt`）：前台 `mCurrentFocus=Window{c165439 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity}`；`uname` 计数 1、值 `lsCoco`；`dumpsys dropbox --print data_app_crash` 条目仍为 3（全部 2026-12-22：21:29:48 / 21:30:09 / 23:25:36，无新增）；设备 base.apk sha256 `7ca1467b…` 与本地及 `evidence/app-base.apk` 一致。
- 本轮未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER，未 `adb kill-server`；仅用 `emulator-5556`（`ANDROID_ADB_SERVER_PORT=5041`），未碰电视。
