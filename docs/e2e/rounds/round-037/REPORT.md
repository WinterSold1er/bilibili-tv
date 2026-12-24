# Round-037 模拟器全功能 E2E 回归报告（27 步：新增 step 26 `danmaku-more` 901 弹幕开关）

> 结论：**27 步全量执行完成，exit_code=1（`overall=FAIL`）**。步骤 **PASS 24 / FAIL 1 / UNVERIFIED 2**；
> 断言合计 **P164 / F1 / U6**（共 171 条）；E2E `defects.json` **1 个新缺陷** `EMU-26-danmaku-more-row`
> （step 26，`danmaku_more_row`，severity=medium，category=app，`is_new=true`，NEW_DEFECT 1）。
> step 03/07 数据态 UNVERIFIED 与 round-036 一致；**step 19–25 全部保持 PASS**；
> **新增 step 26 `danmaku-more` FAIL**：两次进入二级面板的尝试（`26-more-try1.xml` / `26-more-try2.xml`）
> dump 仍为一级面板 5 行（`['播放方式', '弹幕设置', '线路', '全屏长按【OK】效果', '更多']`），无『弹幕开关』行，
> 切换/hint/切回/BACK 四条断言因未进二级面板而 UNVERIFIED。FAIL 与 UNVERIFIED 按原始结果保留，未重试掩盖。
> 单测 **989/0/0/0**（与 round-036 一致，app 代码自 round-036 未改）；
> APK sha256 **`6c2542b5412eb12a…`**，7,886,433 B，**保数据 `install -r` 后设备 base.apk 与本地一致**，
> `firstInstallTime` 不变、`uname=lsCoco`（计数 1）。
> 本轮未修改任何应用代码、测试或 E2E 工具链，未 `git commit/push`；未碰电视。

## 1. 构建、测试与部署

| 项 | 值 |
|---|---|
| 网络预检 | `ping -c 2 api.bilibili.com` 2/2 通（0 丢包，`a.w.bilicdn1.com` 221.15.71.67）；step_00 `network_reachability` PASS；通道 logcat/dropbox/media_metrics/screencap/uiautomator 全部 OK（`summary.json` channels） |
| 工具自测 | `run_round.py --list`：**共 27 步（00–26）**，step 26 为 `播放器「更多」二级面板 901 弹幕开关（906 后第二位：行值/切换翻转/hint/切回恢复）`；`--selftest`：**520/520 通过**（`selftest_exit=0`）；`pngstat.py --selftest`：**12/12 通过**（`pngstat_exit=0`）。原始输出见 `evidence/preflight.txt`（14:00:03→14:00:18） |
| 单测 | `./gradlew :app:processDebugResources :app:cleanTestDebugUnitTest :app:testDebugUnitTest --offline --no-build-cache --rerun-tasks` → **BUILD SUCCESSFUL**（22 actionable tasks: 22 executed），**tests=989 failures=0 errors=0 skipped=0**（67 个 XML，`unit_exit=0`）；原始输出见 `evidence/build-and-tests.txt`（14:02:13→14:02:30，`git HEAD: b2d2753`，`git status` 仅 `tools/emulator-e2e/{README.md,run_round.py}` 已改 + 本轮 `?? docs/e2e/rounds/round-037/`） |
| 发布构建 | `./gradlew :app:assembleRelease --offline --no-build-cache --rerun-tasks` → **BUILD SUCCESSFUL**（44 executed，`assemble_exit=0`）；APK `app/build/outputs/apk/release/app-release.apk` **7,886,433 B**，sha256 **`6c2542b5412eb12a128829073e2ba3196fc5131078770a5ad5b9e477914d5130`**（mtime 2026-12-24 14:02:30 +0800） |
| 部署 | **保数据安装**：先写 `evidence/00-pre/pre-install-login.txt`（14:07:36，设备仍为旧 APK `c7a3651219af468f…` 7,886,429 B，`firstInstallTime=2026-12-18 04:02:31`，`uname_count=1`/`uname_value=lsCoco`），再 `ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556 install -r` → `Success`（14:07:55）；后写 `evidence/00-pre/post-install-login.txt`（14:08:13，设备 base.apk sha256 与本地一致 `6c2542b5412eb12a…`，`lastUpdateTime=2026-12-24 06:07:54` 设备时区，`firstInstallTime` 不变，`uname_count=1`/`uname_value=lsCoco`）。未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER；仅查 uname 计数/值，无凭据明文 |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25，见 `evidence/00-health.log`）；step_00 `build_clean` PASS（3 dex + 0 so + resources.arsc，sha256=`6c2542b5412eb12a…`，留档 `evidence/app-base.apk` sha256 一致）；dropbox 基线 N=3；`shell id` = `uid=0(root)`；预检时发现残留锁 `/tmp/emulator-e2e-emulator-5556.lock`（pid=2231195 已死，无 `run_round` 进程）已清理；首次以非空 `--out` 试跑被工具防混轮拒绝（rc=2），预检证据暂存 `/tmp/round-037-pre-staging/` 后以空目录重跑，跑后合并回 `evidence/` |

## 2. E2E 执行

- `run.log` 首行：轮次目录 `docs/e2e/rounds/round-037`；serial=`emulator-5556`；计划步骤 `['00' … '26']`（27 步）；设备锁 `/tmp/emulator-e2e-emulator-5556.lock`（独占持有中）。
- 墙钟 **729s**（`started_at=2026-12-24T14:11:24` → `finished_at=2026-12-24T14:23:33`，各步 `duration_s` 求和 710s）；进程退出码 **1**（step 26 FAIL）。
- `run.log` 尾部收尾行：`收尾前台: com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity` → `SUMMARY round=round-037 steps=27 PASS=24 FAIL=1 UNVERIFIED=2 overall=FAIL exit_code=1` → `NEW_DEFECTS n=1` / `NEW_DEFECT id=EMU-26-danmaku-more-row step=26 assert=danmaku_more_row severity=medium category=app`。
- 产物：`summary.json`、`summary.tsv`（28 行含表头）、`run.log`、`results.jsonl`、`defects.json`（1 个缺陷）、`defects.md`、`asserts/`、`dumps/`、`screenshots/`、`logs/`、`evidence/`。

## 3. 27 步结果

| 步 | 名称 | 判定 | 断言 P/F/U | 耗时 | 备注 |
|---|---|---|---|---|---|
| 00 | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | PASS | 11/0/0 | 12s | 通道全部 OK；build_clean PASS（sha256=`6c2542b5412eb12a…`）；dropbox 基线 N=3 |
| 01 | 首页默认页（推荐） | PASS | 4/0/0 | 10s | 首页 tab 锚点命中 |
| 02 | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 12s | pixel_diff 命中 |
| 03 | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6s | 气泡行（服务端数据驱动）无「历史/收藏」气泡——入口不存在≠入口坏，dump 已留档（与 round-034/035/036 一致） |
| 04 | 气泡「个人中心」→MineActivity 个人中心页 | PASS | 11/0/0 | 18s | Cookie 态 Mine 新布局下 setting grid 全渲染 |
| 05 | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 21s | HistoryActivity，rail 命中 |
| 06 | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 32s | 收藏模式选中，计数可见 |
| 07 | 搜索页初始态 | UNVERIFIED | 6/0/1 | 15s | `deep_text:搜索页动态区:猜你想搜` **UNVERIFIED**（动态内容缺失，数据驱动区块不判 FAIL）；其余 6 条 PASS，「大家都在搜」命中 |
| 08 | 搜索关键词结果 | PASS | 5/0/0 | 26s | 关键词上屏，结果视觉变化 |
| 09 | 分区管理页（只读） | PASS | 4/0/0 | 23s | 分类行 9 个命中 |
| 10 | 直播广场页 | PASS | 4/0/0 | 9s | 直启 LiveSquareActivity |
| 11 | 直播广场→直播间播放 | PASS | 4/0/0 | 64s | `playback_screens` / `playback_metrics:直播解码会话` PASS（第 1 轮重试后起播） |
| 12 | VOD 播放（首页首卡） | PASS | 5/0/0 | 58s | `playback_screens` / `playback_metrics:VOD解码会话` PASS |
| 13 | 播放器控制条唤出 | PASS | 4/0/0 | 35s | 菜单命中，VOD 形态 |
| 14 | 播放器设置面板 | PASS | 4/0/0 | 40s | 设置面板官方 5 行全命中 |
| 15 | 关于页 | PASS | 5/0/0 | 19s | 经 MineActivity setting grid 关于项进入 AboutActivity |
| 16 | 用户协议页 | PASS | 5/0/0 | 21s | 经 About 页用户协议进入 LegalTextActivity |
| 17 | 首页两段 BACK（go2Top→退出确认弹窗） | PASS | 7/0/0 | 23s | 两段 BACK 全部断言 PASS |
| 18 | 登录页三模式（扫码/手机号/账号密码） | PASS | 8/0/0 | 16s | 直启 LoginActivity，只切模式不登录；三面板全 PASS |
| 19 | 个人中心 Phase 2 四入口（网络诊断/帮助与反馈/协议&隐私保护/扫码投屏） | **PASS** | 10/0/0 | 47s | 四入口依次进入并 BACK 回首页；`no_new_crash` PASS |
| 20 | 通知中心直启页面（code14 仅页面级） | **PASS** | 6/0/0 | 18s | 直启 NotificationCenterActivity，标题+Tab 齐备、DPAD_RIGHT 切「预约提醒」选中 |
| 21 | 设置页四 tab（播放/隐私/高级/分区管理） | **PASS** | **10/0/0** | **37s** | 四 tab 齐备；播放/隐私/高级对话框/分区管理导航全 PASS |
| 22 | **播放实验室页（code6：倍速/4K chip + 脏检查对话框 + 恢复默认）** | **PASS** | **10/0/0** | **35s** | 全部断言 PASS |
| 23 | **稍后再看页直启（WatchLaterActivity：标题 + 列表/空/错误终态）** | **PASS** | **4/0/0** | **6s** | 终态 kind=list：`card_root` + `tv_title` 在场；BACK ≤3s 回首页 |
| 24 | **帮助与反馈 type1 快捷反馈 6 分类 + type3 联系客服面板** | **PASS** | **6/0/0** | **31s** | 6 分类全在场、切分类 doc 变化；type3「扫码反馈问题」+ `help_kefu_qr` + 设备信息齐备 |
| 25 | **Mine Cookie 登录态数据（info_bar/vip_bar/收藏容器→FavActivity/稍后再看容器→WatchLaterActivity）** | **PASS** | **12/0/0** | **25s** | `tv_uid='UID 9261535'`；vip_bar 屏内且 `vip_buy_btn='立即开通'`；收藏容器 bounds=(128, 366, 448, 551) → FavActivity（`tv_page_title=历史/收藏` + `tv_folder_title='默认收藏夹'`），BACK ≤3s 回 Mine；稍后再看容器 bounds=(471, 366, 791, 551) → WatchLaterActivity 终态 kind=list；升级提示 `tv_prompt='已是最新版本'` |
| 26 | **播放器「更多」二级面板 901 弹幕开关（906 后第二位：行值/切换翻转/hint/切回恢复）** | **FAIL** | **2/1/4** | **51s** | `activity` / `no_new_crash` PASS；`danmaku_more_row` **FAIL**——两轮 dump 均停留在**一级面板**（`['播放方式', '弹幕设置', '线路', '全屏长按【OK】效果', '更多']`），无『弹幕开关』行；`danmaku_more_toggle` / `danmaku_more_hint` / `danmaku_more_restore` / `danmaku_more_back` 均 UNVERIFIED（切换未执行）。详见 §5 |

## 4. 与 Round-036 对比

| 维度 | Round-036 | Round-037 | 变化 |
|---|---|---|---|
| 步骤 | PASS 24 / FAIL 0 / UNVERIFIED 2（26 步） | **PASS 24 / FAIL 1 / UNVERIFIED 2（27 步）** | **+1 步（新增 step 26），FAIL 0→1** |
| 断言 | P162 / F0 / U2（164 条） | **P164 / F1 / U6（171 条）** | **+7 条断言**（step 26：P2/F1/U4）；P+2、F+1、U+4 |
| overall / exit_code | UNVERIFIED / 0 | **FAIL / 1** | **恶化**（新增 step 26 FAIL） |
| defects.json / NEW_DEFECTS | 0 个 | **1 个** | **新增 `EMU-26-danmaku-more-row`** |
| 单测 | 989/0/0/0 | **989/0/0/0** | 一致（app 代码自 round-036 未改；本轮 `--no-build-cache --rerun-tasks` 22 executed 新鲜重跑） |
| APK | 7,886,429 B / `c7a3651219af468f…` | **7,886,433 B / `6c2542b5412eb12a…`** | 不同（+4 B；本轮重建，本轮已保数据重装并与设备核对一致） |
| E2E 耗时 | 679s | **729s** | +50s（含新增 step 26 的 51s；其余步骤时长基本持平） |
| dropbox data_app_crash | 3 | **3** | 基线不变；27 条 `no_new_crash` 全部 PASS（3→3） |
| 登录态 | uname=lsCoco 计数 1，firstInstallTime 不变 | **uname=lsCoco 计数 1（安装前后各核对一次），firstInstallTime=2026-12-18 04:02:31 不变** | 保持 |

## 5. 缺陷与 UNVERIFIED 说明

- **E2E 27 步：FAIL 1，NEW_DEFECT 1。** `defects.json` 仅含 `EMU-26-danmaku-more-row`（medium/app），其余步骤无缺陷。
- **step 26 FAIL 原文**（`asserts/26-danmaku-more.asserts.tsv` / `run.log` 14:23:27 / `summary.json`）：
  - `danmaku_more_row FAIL`：`二级面板 dump 可用但无『弹幕开关』行（行序=['播放方式', '弹幕设置', '线路', '全屏长按【OK】效果', '更多']；docs/e2e/rounds/round-037/dumps/26-more-try2.xml）——901 已实测存在，二级面板未进或 901 行缺失`；expected=`二级面板第二位『弹幕开关』`，actual=`labels=播放方式|弹幕设置|线路|全屏长按【OK】效果|更多`。
  - 过程：起播（预览 tap 起播确认）→ 菜单唤出（第 1 轮）→ tap 设置项进入一级面板（`26-panel.xml`）→ DPAD_DOWN×4 + CENTER 首发后仍为一级面板（`26-more-try1.xml`，39,436B）→ 重发整组 DOWN×4 + CENTER 后仍为一级面板（`26-more-try2.xml`，39,436B）→ 判 FAIL，四条后续断言 `danmaku_more_toggle` / `danmaku_more_hint` / `danmaku_more_restore` / `danmaku_more_back` 均 UNVERIFIED（`二级面板无 901 行，切换未执行`）；随后 4×BACK 收尾。
  - 证据：`screenshots/26-menu-shot.png`、`dumps/26-more-try1.xml`、`dumps/26-more-try2.xml`、`dumps/26-panel.xml`、`dumps/26-menu.xml`、`dumps/26-preview-check.xml`、`dumps/26-preview-wait1.xml`、`dumps/26-exitdlg.xml`、`asserts/26-danmaku-more.asserts.tsv`（已全部保留，未重试、未改动）。
  - 注：round-036 的 901 补充实测（`danmaku-901-supplement-work/` 最终一轮）曾以 6/6 检查实证二级面板第 2 位『弹幕开关』可达；本轮 step 26 按工具内置口径两轮均未进入二级面板，**以本轮原始 FAIL 产物为准，不以 round-036 补充实测覆盖**。判定是二级面板未进还是 901 行缺失，需后续按 `26-more-try2.xml` 逐节点核查（本轮只执行验证、不改源码/工具链）。
- **UNVERIFIED（2 步 + step 26 的 4 条断言，数据态/未进入，非另行判 FAIL）**：
  - step 03：当前气泡行（服务端数据驱动）无「历史/收藏」气泡，`bubble_histfav_entry` UNVERIFIED（「入口不存在≠入口坏」），dump 已留档。
  - step 07：动态区「猜你想搜」缺失（数据驱动区块，接口/数据态可能不含），`deep_text:搜索页动态区:猜你想搜` UNVERIFIED；其余 6 条断言 PASS，「大家都在搜」命中，dump 与截图已留档。
  - step 26：`danmaku_more_toggle` / `danmaku_more_hint` / `danmaku_more_restore` / `danmaku_more_back` 因二级面板无 901 行、切换未执行而 UNVERIFIED，随 FAIL 原样保留。
- 未重试掩盖任何 FAIL/UNVERIFIED；E2E 内置重试/补拍均按工具判据执行，原始产物保留在 `screenshots/`、`dumps/`、`asserts/`、`logs/`。

## 6. 设备终态

- E2E 终态（`run.log` 14:23:33）：前台 `com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity`；dropbox 仍为基线 3 条，27 条 `no_new_crash` 全部 PASS（3→3）。
- 终态复核（14:28:44，`evidence/00-final-state.txt`）：前台 `mCurrentFocus=Window{ad6bdb0 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity}`；`uname` 计数 1、值 `lsCoco`；`dumpsys dropbox --print data_app_crash` 条目仍为 3（全部 2026-12-22：21:29:48 / 21:30:09 / 23:25:36，无新增）。
- 本轮未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER，未 `adb kill-server`；仅用 `emulator-5556`（`ANDROID_ADB_SERVER_PORT=5041`），未碰电视。
