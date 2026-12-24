# Round-038 模拟器全功能 E2E 回归报告（27 步：step 26 `danmaku-more` D-pad 导航修复复验）

> 结论：**27 步全量执行完成，exit_code=0（`overall=UNVERIFIED`）**。步骤 **PASS 24 / FAIL 0 / UNVERIFIED 3**；
> 断言合计 **P168 / F0 / U3**（共 171 条）；E2E `defects.json` **0 个新缺陷**（`defects=[]`，NEW_DEFECT 0）。
> step 03/07 数据态 UNVERIFIED 与 round-037 一致；**step 19–25 全部保持 PASS**；
> **step 26 `danmaku-more` 导航修复已生效：二级面板已进入、901 行/切换翻转/切回恢复/BACK 全部 PASS**，
> 但整步判定为 **UNVERIFIED（P6/F0/U1）**——唯一未验证断言是 `danmaku_more_hint`（切换后 dump 无 `tv_player_hint`，
> hint 仅 1600ms 淡出、dump 时序敏感，行值已翻转），**不是 FAIL**，按原始结果保留，未重试掩盖。
> 单测 **989/0/0/0**（与 round-036/037 一致，app 代码自 round-036 未改）；
> APK sha256 **`9001603d369bfd71…`**，7,886,433 B，**保数据 `install -r` 后设备 base.apk 与本地一致**，
> `firstInstallTime` 不变、`uname=lsCoco`（计数 1）。
> 本轮未修改任何应用代码、测试或 E2E 工具链，未 `git commit/push`；未碰电视。

## 1. 构建、测试与部署

| 项 | 值 |
|---|---|
| 网络预检 | `ping -c 2 api.bilibili.com` 2/2 通（0 丢包，`a.w.bilicdn1.com` 221.15.71.65）；step_00 `network_reachability` PASS；通道 logcat/dropbox/media_metrics/screencap/uiautomator 全部 OK（`summary.json` channels） |
| 工具自测 | `run_round.py --list`：**共 27 步（00–26）**，step 26 为 `播放器「更多」二级面板 901 弹幕开关（906 后第二位：行值/切换翻转/hint/切回恢复）`；`--selftest`：**524/524 通过**（`selftest_exit=0`）；`pngstat.py --selftest`：**12/12 通过**（`pngstat_exit=0`）。原始输出见 `evidence/preflight.txt`（15:08:04 起，`git HEAD: b2d2753`，预检时无 `run_round` 进程） |
| 单测 | `./gradlew :app:processDebugResources :app:cleanTestDebugUnitTest :app:testDebugUnitTest --offline --no-build-cache --rerun-tasks` → **BUILD SUCCESSFUL**（22 actionable tasks: 22 executed），**tests=989 failures=0 errors=0 skipped=0**（67 个 XML，`unit_exit=0`）；原始输出见 `evidence/build-and-tests.txt`（15:08:31 结束） |
| 发布构建 | `./gradlew :app:assembleRelease --offline --no-build-cache --rerun-tasks` → **BUILD SUCCESSFUL**（44 executed，`assemble_exit=0`）；APK `app/build/outputs/apk/release/app-release.apk` **7,886,433 B**，sha256 **`9001603d369bfd715a56de99cb2d616aa14eadc071761f29b86559adab4ec408`**（mtime 2026-12-24 15:08:45 +0800） |
| 部署 | **保数据安装**：先写 `evidence/00-pre/pre-install-login.txt`（15:08:52，设备仍为 round-037 APK `6c2542b5412eb12a…` 7,886,433 B，`firstInstallTime=2026-12-18 04:02:31`，`uname_count=1`/`uname_value=lsCoco`），再 `ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556 install -r` → `Success`（15:08:57，`install_exit=0`）；后写 `evidence/00-pre/post-install-login.txt`（15:08:59，设备 base.apk sha256 与本地一致 `9001603d…`，`lastUpdateTime=2026-12-24 07:08:56` 设备时区，`firstInstallTime` 不变，`uname_count=1`/`uname_value=lsCoco`）。未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER；仅查 uname 计数/值，无凭据明文 |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25，见 `evidence/00-health.log`）；step_00 `build_clean` PASS（3 dex + 0 so + resources.arsc，sha256=`9001603d369bfd71…`，留档 `evidence/app-base.apk` sha256 一致）；dropbox 基线 N=3；`shell id` = `uid=0(root)`；首次以非空 `--out` 试跑被工具防混轮拒绝（rc=2），预检证据暂存 `/tmp/round-038-pre-staging/` 后以空目录重跑，跑后合并回 `evidence/` |

## 2. E2E 执行

- `run.log` 首行：轮次目录 `docs/e2e/rounds/round-038`；serial=`emulator-5556`；计划步骤 `['00' … '26']`（27 步）；设备锁 `/tmp/emulator-e2e-emulator-5556.lock`（独占持有中）。
- 墙钟 **749s**（`started_at=2026-12-24T15:09:10` → `finished_at=2026-12-24T15:21:38`，各步 `duration_s` 求和 729s）；进程退出码 **0**。
- `run.log` 尾部收尾行：`收尾前台: com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity` → `SUMMARY round=round-038 steps=27 PASS=24 FAIL=0 UNVERIFIED=3 overall=UNVERIFIED exit_code=0`。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`（0 个缺陷）、`defects.md`、`asserts/`、`dumps/`、`screenshots/`、`logs/`、`evidence/`。

## 3. 27 步结果

| 步 | 名称 | 判定 | 断言 P/F/U | 耗时 | 备注 |
|---|---|---|---|---|---|
| 00 | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | PASS | 11/0/0 | 13s | 通道全部 OK；build_clean PASS（sha256=`9001603d369bfd71…`）；dropbox 基线 N=3 |
| 01 | 首页默认页（推荐） | PASS | 4/0/0 | 10s | 首页 tab 锚点命中 |
| 02 | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 13s | pixel_diff 命中 |
| 03 | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6s | 气泡行（服务端数据驱动）无「历史/收藏」气泡——入口不存在≠入口坏，dump 已留档（与 round-034/035/036/037 一致） |
| 04 | 气泡「个人中心」→MineActivity 个人中心页 | PASS | 11/0/0 | 18s | Cookie 态 Mine 新布局下 setting grid 全渲染 |
| 05 | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 21s | HistoryActivity，rail 命中 |
| 06 | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 32s | 收藏模式选中，计数可见 |
| 07 | 搜索页初始态 | UNVERIFIED | 6/0/1 | 15s | `deep_text:搜索页动态区:猜你想搜` **UNVERIFIED**（动态内容缺失，数据驱动区块不判 FAIL）；其余 6 条 PASS，「大家都在搜」命中 |
| 08 | 搜索关键词结果 | PASS | 5/0/0 | 26s | 关键词上屏，结果视觉变化 |
| 09 | 分区管理页（只读） | PASS | 4/0/0 | 23s | 分类行 9 个命中 |
| 10 | 直播广场页 | PASS | 4/0/0 | 9s | 直启 LiveSquareActivity |
| 11 | 直播广场→直播间播放 | PASS | 4/0/0 | 63s | `playback_screens` / `playback_metrics:直播解码会话` PASS（第 1 轮重试后起播） |
| 12 | VOD 播放（首页首卡） | PASS | 5/0/0 | 57s | `playback_screens` / `playback_metrics:VOD解码会话` PASS |
| 13 | 播放器控制条唤出 | PASS | 4/0/0 | 34s | 菜单命中，VOD 形态 |
| 14 | 播放器设置面板 | PASS | 4/0/0 | 43s | 设置面板官方 5 行全命中 |
| 15 | 关于页 | PASS | 5/0/0 | 19s | 经 MineActivity setting grid 关于项进入 AboutActivity |
| 16 | 用户协议页 | PASS | 5/0/0 | 21s | 经 About 页用户协议进入 LegalTextActivity |
| 17 | 首页两段 BACK（go2Top→退出确认弹窗） | PASS | 7/0/0 | 23s | 两段 BACK 全部断言 PASS |
| 18 | 登录页三模式（扫码/手机号/账号密码） | PASS | 8/0/0 | 16s | 直启 LoginActivity，只切模式不登录；三面板全 PASS |
| 19 | 个人中心 Phase 2 四入口（网络诊断/帮助与反馈/协议&隐私保护/扫码投屏） | **PASS** | 10/0/0 | 45s | 四入口依次进入并 BACK 回首页；`no_new_crash` PASS |
| 20 | 通知中心直启页面（code14 仅页面级） | **PASS** | 6/0/0 | 18s | 直启 NotificationCenterActivity，标题+Tab 齐备、DPAD_RIGHT 切「预约提醒」选中 |
| 21 | 设置页四 tab（播放/隐私/高级/分区管理） | **PASS** | **10/0/0** | **37s** | 四 tab 齐备；播放/隐私/高级对话框/分区管理导航全 PASS |
| 22 | **播放实验室页（code6：倍速/4K chip + 脏检查对话框 + 恢复默认）** | **PASS** | **10/0/0** | **35s** | 全部断言 PASS |
| 23 | **稍后再看页直启（WatchLaterActivity：标题 + 列表/空/错误终态）** | **PASS** | **4/0/0** | **6s** | 终态 kind=list：`card_root` + `tv_title` 在场；BACK ≤3s 回首页 |
| 24 | **帮助与反馈 type1 快捷反馈 6 分类 + type3 联系客服面板** | **PASS** | **6/0/0** | **31s** | 6 分类全在场、切分类 doc 变化；type3「扫码反馈问题」+ `help_kefu_qr` + 设备信息齐备 |
| 25 | **Mine Cookie 登录态数据（info_bar/vip_bar/收藏容器→FavActivity/稍后再看容器→WatchLaterActivity）** | **PASS** | **12/0/0** | **25s** | `tv_uid='UID 9261535'`；vip_bar 屏内且 `vip_buy_btn='立即开通'`；收藏容器 bounds=(128, 366, 448, 551) → FavActivity（`tv_page_title=历史/收藏` + `tv_folder_title='默认收藏夹'`），BACK ≤3s 回 Mine；稍后再看容器 bounds=(471, 366, 791, 551) → WatchLaterActivity 终态 kind=list；升级提示 `tv_prompt='已是最新版本'` |
| 26 | **播放器「更多」二级面板 901 弹幕开关（906 后第二位：行值/切换翻转/hint/切回恢复）** | **UNVERIFIED** | **6/0/1** | **70s** | D-pad 导航修复生效：DOWN 落 ROW2 → RIGHT 落 `btn_menu_settings` → CENTER 进一级面板，再 DOWN×4 + CENTER 进二级面板；`danmaku_more_row`/`danmaku_more_toggle`（'开启'→'关闭'）/`danmaku_more_restore`/`danmaku_more_back`/`activity`/`no_new_crash` 全部 PASS；仅 `danmaku_more_hint` UNVERIFIED（dump 无 `tv_player_hint`，1600ms 淡出时序敏感）。详见 §5 |

## 4. 与 Round-037 对比

| 维度 | Round-037 | Round-038 | 变化 |
|---|---|---|---|
| 步骤 | PASS 24 / FAIL 1 / UNVERIFIED 2（27 步） | **PASS 24 / FAIL 0 / UNVERIFIED 3（27 步）** | **FAIL 1→0**；step 26 由 FAIL 改为 UNVERIFIED（二级面板已进，仅 hint 时序未验证） |
| 断言 | P164 / F1 / U6（171 条） | **P168 / F0 / U3（171 条）** | **P+4、F−1、U−3**（step 26：P2/F1/U4 → P6/F0/U1） |
| overall / exit_code | FAIL / 1 | **UNVERIFIED / 0** | **改善**（退出码 1→0，无 FAIL） |
| defects.json / NEW_DEFECTS | 1 个 `EMU-26-danmaku-more-row` | **0 个** | **缺陷消除** |
| 单测 | 989/0/0/0 | **989/0/0/0** | 一致（app 代码自 round-036 未改；本轮 `--no-build-cache --rerun-tasks` 22 executed 新鲜重跑） |
| APK | 7,886,433 B / `6c2542b5412eb12a…` | **7,886,433 B / `9001603d369bfd71…`** | 同大小、不同 sha256（本轮重建，本轮已保数据重装并与设备核对一致） |
| E2E 耗时 | 729s（墙钟 729s） | **749s（墙钟）/ 729s（各步求和）** | 基本持平（step 26：51s→70s，含 D-pad 焦点逐键 dump） |
| dropbox data_app_crash | 3 | **3** | 基线不变；27 条 `no_new_crash` 全部 PASS（3→3） |
| 登录态 | uname=lsCoco 计数 1，firstInstallTime 不变 | **uname=lsCoco 计数 1（安装前后及终态各核对），firstInstallTime=2026-12-18 04:02:31 不变** | 保持 |

## 5. 缺陷与 UNVERIFIED 说明

- **E2E 27 步：FAIL 0，NEW_DEFECT 0。** `defects.json` 为空数组，`defects.md` 记 App 缺陷 0 / 工具环境问题 0。round-037 的 `EMU-26-danmaku-more-row` 本轮不再出现。
- **step 26 导航修复复验（D-pad 导航：DOWN 落 ROW2 → RIGHT 落 `btn_menu_settings` → CENTER）**：
  - 过程（`run.log` 15:20:58→15:21:35）：菜单唤出后 DPAD_DOWN×3 焦点依次落 `player_seek_bar` → `btn_menu_danmaku` → `btn_menu_next`，DPAD_RIGHT×3 焦点依次落 `btn_menu_quality` → `btn_menu_speed` → `btn_menu_settings`，CENTER 进一级面板（`26-panel.xml`）；再 DPAD_DOWN×4 + CENTER 进二级面板（`26-more-try1.xml`，40,994B）。
  - 断言原文（`asserts/26-danmaku-more.asserts.tsv` / `summary.json`）：
    - `danmaku_more_row PASS`：`901『弹幕开关』位于第 2 位（首行=进度显示），初始值='开启'，全行序=['进度显示', '弹幕开关', '视频信息', '问题反馈', '镜像播放', '在线人数显示']（唤出轮次 1；docs/e2e/rounds/round-038/dumps/26-more-try1.xml）`
    - `danmaku_more_toggle PASS`：`切换后 901 行值 '开启' -> '关闭'（dump docs/e2e/rounds/round-038/dumps/26-after-toggle.xml）`
    - `danmaku_more_restore PASS`：`切回后 901 行值 '开启'（恢复为初始 '开启'；dump docs/e2e/rounds/round-038/dumps/26-after-restore.xml）`
    - `danmaku_more_hint UNVERIFIED`：`切换后 dump 无 tv_player_hint（hint 仅 1600ms 淡出，dump 时序敏感；行值已翻转=True；dump docs/e2e/rounds/round-038/dumps/26-after-toggle.xml 已留档）`
    - `danmaku_more_back PASS`：`四发 BACK 后 ≤3s 回 MainActivity`
  - 证据：`dumps/26-more-try1.xml`、`dumps/26-after-toggle.xml`、`dumps/26-after-restore.xml`、`dumps/26-panel.xml`、`dumps/26-menu.xml`、`dumps/26-preview-check.xml`、`dumps/26-preview-wait1.xml`、`screenshots/26-danmaku-more.png`、`screenshots/26-after-toggle.png`、`screenshots/26-after-restore.png`、`asserts/26-danmaku-more.asserts.tsv`（已全部保留，未重试、未改动）。
  - 说明：任务期望 step 26 为 PASS；实际为 **UNVERIFIED**（仅 hint 一条时序未验证），如实保留。导航问题本身已修复验证通过（二级面板进入 + 行值 + 切换翻转 + 切回恢复），剩余 hint 属于 dump 时序问题，非 FAIL。
- **UNVERIFIED（3 步，数据态/时序，非另行判 FAIL）**：
  - step 03：当前气泡行（服务端数据驱动）无「历史/收藏」气泡，`bubble_histfav_entry` UNVERIFIED（「入口不存在≠入口坏」），dump 已留档。
  - step 07：动态区「猜你想搜」缺失（数据驱动区块，接口/数据态可能不含），`deep_text:搜索页动态区:猜你想搜` UNVERIFIED；其余 6 条断言 PASS，「大家都在搜」命中，dump 与截图已留档。
  - step 26：`danmaku_more_hint` 因 hint 1600ms 淡出、dump 时序未捕获 `tv_player_hint` 而 UNVERIFIED，行值翻转已实证，随结果原样保留。
- 未重试掩盖任何 FAIL/UNVERIFIED；E2E 内置重试/补拍均按工具判据执行，原始产物保留在 `screenshots/`、`dumps/`、`asserts/`、`logs/`。

## 6. 设备终态

- E2E 终态（`run.log` 15:21:38）：前台 `com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity`；dropbox 仍为基线 3 条，27 条 `no_new_crash` 全部 PASS（3→3）。
- 终态复核（15:21:48，`evidence/00-final-state.txt`）：前台 `mCurrentFocus=Window{899704c u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity}`；`uname` 计数 1、值 `lsCoco`；`dumpsys dropbox --print data_app_crash` 条目仍为 3（全部 2026-12-22：21:29:48 / 21:30:09 / 23:25:36，无新增）；设备 base.apk sha256 `9001603d…` 与本地一致。
- 本轮未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER，未 `adb kill-server`；仅用 `emulator-5556`（`ANDROID_ADB_SERVER_PORT=5041`），未碰电视。
