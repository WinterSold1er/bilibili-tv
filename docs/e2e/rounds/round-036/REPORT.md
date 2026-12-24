# Round-036 模拟器全功能 E2E 回归报告（26 步：901 弹幕开关实现后回归 + 901 补充实测）

> 结论：**26 步全量执行完成，exit_code=0（`overall=UNVERIFIED`，仅 2 步数据态 UNVERIFIED）**。步骤 **PASS 24 / FAIL 0 / UNVERIFIED 2**；
> 断言合计 **P162 / F0 / U2**（共 164 条）；E2E `defects.json` **0 个缺陷**（App 缺陷 0、工具/环境问题 0，`NEW_DEFECT` 0）。
> step 03/07 数据态 UNVERIFIED 与 round-034/035 一致；**step 19–25 全部保持 PASS**（step25 `mine-cookie-data` P12/F0/U0，25s）。
> 单测 **989/0/0/0**（round-035 为 983，+6；`build-and-tests.txt` 记录的未提交改动涉及
> `PlayerActivity` / `PlayerSettingsPanel` / `strings_player.xml` 及 `PlayerLiveMorePanelTest` / `PlayerMorePanelTest`，未逐 XML 归因 +6 的具体用例）；
> APK sha256 **`c7a3651219af468f…`**，7,886,429 B，设备安装件与本地一致（本轮未重装，见 §1）。
> **901 补充实测**：首轮 `evidence/danmaku-901/`（13:27，42s）「更多」二级面板未捕获 → UNVERIFIED（P0/F0/U1）；
> `evidence/danmaku-901-supplement-work/` 共 3 轮，前两轮未进二级面板 / 切换落空，最终一轮（13:34:08→13:35:21）
> 6 项检查全 PASS——「弹幕开关」在「更多」二级面板第 2 位、初始 `开启`，切换后行值翻 `关闭` 且
> `tv_player_hint` 实证「弹幕已关」、logcat `danmaku toggled: off`，切回后行值恢复 `开启` 且
> logcat `danmaku toggled: on`。详见 `evidence/danmaku-901-supplement.md`。
> 本轮未修改任何应用代码、测试或 E2E 工具链，未 `git commit/push`；
> UNVERIFIED 按原始结果保留，未重试掩盖。

## 1. 构建、测试与部署

| 项 | 值 |
|---|---|
| 网络预检 | step_00 `network_reachability` PASS：`api.bilibili.com ping 0 丢包`；通道 logcat/dropbox/media_metrics/screencap/uiautomator 全部 OK（`summary.json` channels） |
| 单测 | `./gradlew :app:processDebugResources :app:cleanTestDebugUnitTest :app:testDebugUnitTest --offline` → **BUILD SUCCESSFUL**，**tests=989 failures=0 errors=0 skipped=0**（67 个 XML，`unit_exit=0`，`testDebugUnitTest` FROM-CACHE）；原始输出见 `evidence/build-and-tests.txt`（13:29:05→13:29:07，`git HEAD: d76b911`） |
| 发布构建 | `./gradlew :app:assembleRelease --offline` → **BUILD SUCCESSFUL**（`assemble_exit=0`）；APK `app/build/outputs/apk/release/app-release.apk` **7,886,429 B**，sha256 **`c7a3651219af468fa88f120773c193ced27cf3d6432d9d8f0c7a8db6528d9a1e`**（mtime 2026-12-24 13:10:43 +0800） |
| 部署 | **本轮未重装**：`build-and-tests.txt` 记设备 `base.apk`（`/data/app/~~8yXnq6q8jCsfFvWwSbkZ5w==/com.wintersold1er.bilitv-1tRRX50x2EIO5mulflONEQ==/base.apk`）sha256 与本地一致（`c7a36512…`），`evidence/app-base.apk` 复核 sha256 一致；未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25，Android 14 / SDK 34，见 `evidence/00-health.log`）；step_00 `build_clean` PASS（3 dex + 0 so + resources.arsc，关键字无命中，sha256=`c7a3651219af468f…`）；dropbox 基线 N=3 |
| 登录态 | 本轮 `evidence/` 无 `00-pre/post-install-login.txt`、`00-final-state.txt`（如实记缺口）；Cookie 登录态由 step 25 实证：`tv_uid='UID 9261535'`、vip_bar 屏内且 `vip_buy_btn='立即开通'`、收藏/稍后再看容器导航 PASS；`00-health.log` 中 `firstInstallTime=2026-12-18 04:02:31`，`lastUpdateTime=2026-12-24 05:14:06`（设备时区） |

## 2. E2E 执行

- `run.log` 首行：轮次目录 `docs/e2e/rounds/round-036`；serial=`emulator-5556`；计划步骤 `['00' … '25']`（26 步）；设备锁 `/tmp/emulator-e2e-emulator-5556.lock`（独占持有中）。
- 墙钟 **679s**（`started_at=2026-12-24T13:14:16` → `finished_at=2026-12-24T13:25:35`，各步 `duration_s` 求和 661s）；进程退出码 **0**（因 2 步数据态 UNVERIFIED，无 FAIL）。
- `run.log` 尾部收尾行：`收尾前台: com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity` → `汇总: docs/e2e/rounds/round-036/summary.json / summary.tsv / defects.json / defects.md`。
- 产物：`summary.json`、`summary.tsv`（27 行含表头）、`run.log`、`results.jsonl`、`defects.json`（`defects: []`）、`defects.md`、`asserts/`、`dumps/`、`screenshots/`、`logs/`、`evidence/`。

## 3. 26 步结果

| 步 | 名称 | 判定 | 断言 P/F/U | 耗时 | 备注 |
|---|---|---|---|---|---|
| 00 | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | **PASS** | 11/0/0 | 12s | 通道全部 OK；build_clean PASS（sha256=`c7a3651219af468f…`）；dropbox 基线 N=3 |
| 01 | 首页默认页（推荐） | PASS | 4/0/0 | 10s | 首页 tab 锚点命中 |
| 02 | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 12s | pixel_diff 命中 |
| 03 | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6s | 气泡行（服务端数据驱动）无「历史/收藏」气泡——入口不存在≠入口坏，dump 已留档（与 round-034/035 一致） |
| 04 | 气泡「个人中心」→MineActivity 个人中心页 | PASS | 11/0/0 | 18s | Cookie 态 Mine 新布局下 setting grid 全渲染 |
| 05 | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 21s | HistoryActivity，rail 命中 |
| 06 | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 32s | 收藏模式选中，计数可见 |
| 07 | 搜索页初始态 | UNVERIFIED | 6/0/1 | 15s | `deep_text:搜索页动态区:猜你想搜` **UNVERIFIED**（动态内容缺失，数据驱动区块不判 FAIL）；其余 6 条 PASS，「大家都在搜」命中 |
| 08 | 搜索关键词结果 | PASS | 5/0/0 | 26s | 关键词上屏，结果视觉变化 |
| 09 | 分区管理页（只读） | PASS | 4/0/0 | 23s | 分类行命中 |
| 10 | 直播广场页 | PASS | 4/0/0 | 9s | 直启 LiveSquareActivity |
| 11 | 直播广场→直播间播放 | PASS | 4/0/0 | 63s | `playback_screens` / `playback_metrics:直播解码会话` PASS（第 1 轮重试后起播） |
| 12 | VOD 播放（首页首卡） | PASS | 5/0/0 | 61s | `playback_screens` / `playback_metrics:VOD解码会话` PASS |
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

## 4. 与 Round-035 对比

| 维度 | Round-035 | Round-036 | 变化 |
|---|---|---|---|
| 步骤 | PASS 24 / FAIL 0 / UNVERIFIED 2（26 步） | **PASS 24 / FAIL 0 / UNVERIFIED 2（26 步）** | 一致 |
| 断言 | P162 / F0 / U2（164 条） | **P162 / F0 / U2（164 条）** | 一致 |
| overall / exit_code | UNVERIFIED / 0 | **UNVERIFIED / 0** | 一致 |
| defects.json / NEW_DEFECTS | 0 个 | **0 个** | 一致 |
| 单测 | 983/0/0/0 | **989/0/0/0** | **+6**（未逐 XML 归因） |
| APK | 7,885,157 B / `948cfaa8c6b8b79b…` | **7,886,429 B / `c7a3651219af468f…`** | 不同（本轮代码变更，非构建不确定性） |
| E2E 耗时 | 680s | **679s** | -1s（自然波动） |
| dropbox data_app_crash | 3 | **3** | 基线不变；26 条 `no_new_crash` 全部 PASS（3→3） |
| 登录态 | uname=lsCoco 计数 1，firstInstallTime 不变 | **step 25 Cookie 态数据 PASS（UID 9261535）；firstInstallTime 不变（00-health.log）** | 保持（本轮无 uname 计数留档文件） |

## 5. 缺陷与 UNVERIFIED 说明

- **E2E 26 步：FAIL 0，NEW_DEFECT 0。** `defects.json` 为空数组（`defects: []`），`defects.md` 无 App 缺陷、无工具/环境问题。
  26 条 `no_new_crash` 全部 PASS（dropbox 3→3）。
- **UNVERIFIED（2 步，数据态，非缺陷）**：
  - step 03：当前气泡行（服务端数据驱动）无「历史/收藏」气泡，`bubble_histfav_entry` UNVERIFIED（「入口不存在≠入口坏」），dump 已留档。
  - step 07：动态区「猜你想搜」缺失（数据驱动区块，接口/数据态可能不含），`deep_text:搜索页动态区:猜你想搜` UNVERIFIED；其余 6 条断言 PASS，「大家都在搜」命中，dump 与截图已留档。
- 未重试掩盖任何 FAIL/UNVERIFIED；E2E 内置重试/补拍均按工具判据执行，原始产物保留在 `screenshots/`、`dumps/`、`asserts/`。

## 6. 901 补充实测摘要

详见 `evidence/danmaku-901-supplement.md`。901 不在 `summary.json` 的 26 步内，分两批留档，结论不合并掩盖：

- **首轮 `evidence/danmaku-901/`（13:27:07→13:27:49，42s）：UNVERIFIED**（P0/F0/U1）。
  UGC 播放已起播（`state=READY playWhenReady=True isPlaying=True`），菜单→一级设置面板 5 行在场，
  但 DPAD_DOWN ×4 + CENTER 后 `901-more-before.xml` 仍是一级 5 行（`more_panel` UNVERIFIED），未进入二级「更多」面板。
- **补充 `evidence/danmaku-901-supplement-work/`（`run_901.py`，13:30→13:35，共 3 轮）**：
  第 1 轮（49s）未进二级面板（`901-more.xml` 仍一级行）；第 2 轮（78s）已捕获二级面板
  （`['更多', '进度显示', '弹幕开关', '视频信息', '问题反馈', '镜像播放']`，`弹幕开关=开启`），
  但切换后 dump 值读为 `?`、logcat 空 → UNVERIFIED；**第 3 轮（13:34:08→13:35:21，`901-result.json` `conclusion=PASS`，6/6 检查 PASS）**：
  VOD 菜单命中 `btn_menu_next/btn_menu_speed` → 一级面板 5 行 → 二级面板
  `['进度显示', '弹幕开关', '视频信息', '问题反馈', '镜像播放', '在线人数显示']`，`弹幕开关` 第 2 位、初始 `开启`
  （`901-more-try1.xml`）；切换后行值 `关闭`（`901-after-toggle.xml`）、`tv_player_hint='弹幕已关'`
  bounds=`[535,315][745,404]`、logcat `danmaku toggled: off`（12-24 05:35:08.400）；
  切回后行值恢复 `开启`（`901-after-restore.xml`，该 dump 无 hint 节点），logcat
  `danmaku toggled: on`（05:35:11.168）。
  注意：`danmaku-901-supplement-work/results.jsonl` 三轮均为 `UNVERIFIED / P0/F0/U0 / assertions=[]`
  （`run_901.py` 把检查写进 `901-result.json`，未回填 `results.jsonl`；`asserts/*.tsv` 为 0 字节），
  故以 `901-result.json` + 三个 dump + logcat 原文为准，不以 `results.jsonl` 的空断言宣称。
  **901 结论：最终一轮实证 PASS（行展示 + 切换翻转 + hint + 切回恢复）；首轮与前两轮的未捕获/落空如实保留。**

## 7. 设备终态

- E2E 终态（`run.log` 13:25:35）：前台 `com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity`；dropbox 仍为基线 3 条，26 条 `no_new_crash` 全部 PASS（3→3）。本轮 `evidence/` 无 `00-final-state.txt`（如实记缺口）。
- 901 补充终态：`901-result.json` `fg_after=com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity`；最终一轮以 4×BACK + `901-exitdlg.xml` dump 收尾。
- 本轮未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER，未 `adb kill-server`；901 实测仅用 `emulator-5556`（`ANDROID_ADB_SERVER_PORT=5041`）。
