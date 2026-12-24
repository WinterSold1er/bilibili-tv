# Round-042 模拟器全功能 E2E 回归报告（27 步：SettingActivity 跳过片头片尾行实测）

> 结论：**27 步全量执行完成，exit_code=0（`overall=UNVERIFIED`）**。步骤 **PASS 24 / FAIL 0 / UNVERIFIED 3**；
> 断言合计 **P168 / F0 / U3**（共 171 条）；E2E `defects.json` **0 个新缺陷**（`defects=[]`，NEW_DEFECT 0）。
> step 03/07 数据态 UNVERIFIED 与 round-041 一致；**step 26 新增 UNVERIFIED**：
> `danmaku_more_hint` 切换后 1600ms 窗口内 6 次 dump 均无 `tv_player_hint`（hint 时序敏感，行值已翻转 PASS，
> 见 §5）。step 19–25 保持 PASS；**step 21 PASS 但其 `setting_play_default` 只断言「清晰度 + 在线人数显示」两行，
> 未含新 skip 行**——新行由 §3 补充实测单独验证（**PASS**：顺序 quality→skip→online、开启→关闭→开启恢复）。
> **播放正常**（step 11/12/13/14 全部 PASS）。
> 本轮验证对象为 SettingActivity 播放设置新增「跳过片头片尾」行（官方子序 quality→skip→online_display，
> 复用 Prefs `skip_titles_endings` 默认 true，与播放器 907 同源），工作树未提交改动；
> 单测 **1007/0/0/0**（较 round-041 的 1004 **新增 3 条** `SettingPageTest`：24/0/0/0）；
> APK sha256 **`12e12db44013159f…`**，7,890,634 B，**保数据 `install -r` 后设备 base.apk 与本地一致**，
> `firstInstallTime` 不变、`uname=lsCoco`（计数 1）。
> 本轮未修改任何应用代码、测试或 E2E 工具链，未 `git commit/push`；未碰电视。

## 1. 构建、测试与部署

| 项 | 值 |
|---|---|
| 网络预检 | `ping -c 3 api.bilibili.com` 3/3 通（0 丢包，`a.w.bilicdn1.com` 112.83.140.12，rtt 0.135/0.365/0.524 ms）；step_00 `network_reachability` PASS；通道 logcat/dropbox/media_metrics/screencap/uiautomator 全部 OK（`summary.json` channels） |
| 工具自测 | `run_round.py --list`：**共 27 步（00–26）**；`--selftest`：**526/526 通过**；`pngstat.py --selftest`：**12/12 通过**。原始输出见 `evidence/preflight.txt`（2026-12-24 16:55:57，`git HEAD: 009af2f`，工作树 3 个 M 文件）。预检时无真实 `run_round.py` 进程（`ps '[r]un_round\.py'` 无命中）；设备锁 `/tmp/emulator-e2e-emulator-5556.lock` 为 round-041 残留（`pid=2542966` 已确认未运行），未清除亦不影响开轮 |
| 单测 | `./gradlew :app:processDebugResources :app:cleanTestDebugUnitTest :app:testDebugUnitTest --offline --rerun-tasks` → **BUILD SUCCESSFUL**（22 actionable tasks: 22 executed，16:56:27→16:56:34，`EXIT=0`）；XML 汇总（68 个文件，mtime 16:56:34）：**tests=1007 failures=0 errors=0 skipped=0**，其中 `SettingPageTest` 24/0/0/0；原始输出见 `evidence/build-and-tests.txt` |
| 发布构建 | `./gradlew :app:assembleRelease --offline --rerun-tasks` → **BUILD SUCCESSFUL**（44 executed，16:56:47，`EXIT=0`）；APK `app/build/outputs/apk/release/app-release.apk` **7,890,634 B**，sha256 **`12e12db44013159f18714161f0b912bc1e68fb7a20758bf6ee8e0c62d7c96917`**（mtime 2026-12-24 16:56:47 +0800） |
| 部署 | **保数据安装**：先写 `evidence/00-pre/pre-install-login.txt`（16:56:57，设备仍为 round-041 APK `7ca1467b…` 7,890,126 B，`firstInstallTime=2026-12-18 04:02:31`，`uname_count=1`/`uname_value=lsCoco`），再 `ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556 install -r` → `Success`（16:56:58，`install_rc=0`）；后写 `evidence/00-pre/post-install-login.txt`（16:56:58，设备 base.apk sha256 与本地一致 `12e12db4…`，`lastUpdateTime=2026-12-24 08:56:58` 设备时区，`firstInstallTime` 不变，`uname_count=1`/`uname_value=lsCoco`）。未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER；仅查 uname 计数/值，无凭据明文 |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25，见 `evidence/00-health.log`）；step_00 `build_clean` PASS（3 dex + 0 so + resources.arsc，sha256=`12e12db44013159f…`，留档 `evidence/app-base.apk` sha256 一致）；dropbox 基线 N=3；`shell id` = `uid=0(root)`；预检/安装证据先暂存 `/tmp/round-042-pre/`，`--out` 空目录开轮后合并回 `evidence/`（工具防混轮：非空 `--out` 拒绝 rc=2） |

## 2. E2E 执行

- `run.log` 首行：轮次目录 `docs/e2e/rounds/round-042`；serial=`emulator-5556`；计划步骤 `['00' … '26']`（27 步）；设备锁 `/tmp/emulator-e2e-emulator-5556.lock`（独占持有中）。
- 墙钟 **762s**（`started_at=2026-12-24T16:57:03` → `finished_at=2026-12-24T17:09:45`，各步 `duration_s` 求和 742s；`evidence/e2e-invocation.txt`：`E2E_START_EPOCH=1798102623 E2E_END_EPOCH=1798103385 E2E_EXIT=0`）；进程退出码 **0**。
- stdout 收尾行：`SUMMARY round=round-042 steps=27 PASS=24 FAIL=0 UNVERIFIED=3 overall=UNVERIFIED exit_code=0`；`run.log` 尾部：`收尾前台: com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity` → `汇总: docs/e2e/rounds/round-042/summary.json / summary.tsv / defects.json / defects.md`。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`（0 个缺陷）、`defects.md`、`asserts/`、`dumps/`、`screenshots/`、`logs/`、`evidence/`。

## 3. 27 步结果

| 步 | 名称 | 判定 | 断言 P/F/U | 耗时 | 备注 |
|---|---|---|---|---|---|
| 00 | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | PASS | 11/0/0 | 12s | 通道全部 OK；build_clean PASS（sha256=`12e12db44013159f…`）；dropbox 基线 N=3；network_reachability PASS |
| 01 | 首页默认页（推荐） | PASS | 4/0/0 | 10s | 首页 tab 锚点命中 |
| 02 | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 12s | pixel_diff 命中 |
| 03 | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6s | 气泡行（服务端数据驱动）无「历史/收藏」气泡——入口不存在≠入口坏，dump 已留档（与 round-041 一致） |
| 04 | 气泡「个人中心」→MineActivity 个人中心页 | PASS | 11/0/0 | 18s | Cookie 态 Mine 新布局下 setting grid 全渲染 |
| 05 | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 21s | HistoryActivity，rail 命中 |
| 06 | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 32s | 收藏模式选中，计数可见 |
| 07 | 搜索页初始态 | UNVERIFIED | 6/0/1 | 15s | `deep_text:搜索页动态区:猜你想搜` **UNVERIFIED**（动态内容缺失，数据驱动区块不判 FAIL）；其余 6 条 PASS，「大家都在搜」命中 |
| 08 | 搜索关键词结果 | PASS | 5/0/0 | 26s | 关键词上屏，结果视觉变化 |
| 09 | 分区管理页（只读） | PASS | 4/0/0 | 23s | 分类行 9 个命中 |
| 10 | 直播广场页 | PASS | 4/0/0 | 9s | 直启 LiveSquareActivity |
| 11 | 直播广场→直播间播放 | PASS | 4/0/0 | 64s | `playback_screens` / `playback_metrics:直播解码会话` PASS |
| 12 | VOD 播放（首页首卡） | PASS | 5/0/0 | 60s | `playback_screens` / `playback_metrics:VOD解码会话` PASS |
| 13 | 播放器控制条唤出 | PASS | 4/0/0 | 34s | 菜单命中，VOD 形态 |
| 14 | 播放器设置面板 | PASS | 4/0/0 | 41s | 设置面板官方 5 行全命中 |
| 15 | 关于页 | PASS | 5/0/0 | 19s | 经 MineActivity setting grid 关于项进入 AboutActivity |
| 16 | 用户协议页 | PASS | 5/0/0 | 21s | 经 About 页用户协议进入 LegalTextActivity |
| 17 | 首页两段 BACK（go2Top→退出确认弹窗） | PASS | 7/0/0 | 23s | 两段 BACK 全部断言 PASS |
| 18 | 登录页三模式（扫码/手机号/账号密码） | PASS | 8/0/0 | 16s | 直启 LoginActivity，只切模式不登录；三面板全 PASS |
| 19 | 个人中心 Phase 2 四入口（网络诊断/帮助与反馈/协议&隐私保护/扫码投屏） | **PASS** | 10/0/0 | 45s | 四入口依次进入并 BACK 回首页；网络诊断终态「网络一切正常哦~」；`no_new_crash` PASS |
| 20 | 通知中心直启页面（code14 仅页面级） | **PASS** | 6/0/0 | 18s | 直启 NotificationCenterActivity，标题+Tab 齐备、DPAD_RIGHT 切「预约提醒」选中 |
| 21 | 设置页四 tab（播放/隐私/高级/分区管理） | **PASS** | **10/0/0** | **37s** | 四 tab 齐备；`setting_play_default` 仅断言「清晰度 + 在线人数显示」两行，**未含新 skip 行**（PASS 不覆盖新行，见 §3.1 补充实测）；其余段全 PASS |
| 22 | **播放实验室页（code6：倍速/4K chip + 脏检查对话框 + 恢复默认）** | **PASS** | **10/0/0** | **35s** | 全部断言 PASS |
| 23 | **稍后再看页直启（WatchLaterActivity：标题 + 列表/空/错误终态）** | **PASS** | **4/0/0** | **6s** | 终态 kind=error：`retry_button` + `state_text='加载失败：响应解析失败'`，终态断言 PASS；BACK ≤3s 回首页 |
| 24 | **帮助与反馈 type1 快捷反馈 6 分类 + type3 联系客服面板** | **PASS** | **6/0/0** | **31s** | 6 分类全在场、切分类 doc 变化；type3「扫码反馈问题」+ `help_kefu_qr` + 设备信息齐备 |
| 25 | **Mine Cookie 登录态数据（info_bar/vip_bar/收藏容器→FavActivity/稍后再看容器→WatchLaterActivity）** | **PASS** | **12/0/0** | **25s** | `tv_uid='UID 9261535'`；vip_bar 屏内且 `vip_buy_btn='立即开通'`；收藏容器 → FavActivity，稍后再看容器 → WatchLaterActivity 终态 kind=error（终态断言 PASS）；升级提示 `tv_prompt='已是最新版本'` |
| 26 | **播放器「更多」二级面板 901 弹幕开关（906 后第二位：行值/切换翻转/hint/切回恢复）** | **UNVERIFIED** | **6/0/1** | **83s** | `danmaku_more_row`/`danmaku_more_toggle`（'开启'→'关闭'）/`danmaku_more_restore`（'开启'）/`danmaku_more_back`/`activity`/`no_new_crash` 全部 PASS；仅 `danmaku_more_hint` UNVERIFIED（切换后 1600ms 窗口内 6 次 dump 均无 `tv_player_hint`，hint 时序敏感，行值已翻转=True；round-041 同步曾 PASS，属本轮时序波动，非 FAIL/非新缺陷） |

### 3.1 Setting skip 行补充实测（E2E 之后单独执行）

- 结论 **PASS**。直启 `SettingActivity`（WARM）→ dump 确认三行顺序 **清晰度 `[464,221][531,255]` → 跳过片头片尾 `[464,381][599,415]` → 在线人数显示 `[464,541][599,575]`**；skip 行初始 `开启 selected=true`。
- `input tap 606 467`（skip「关闭」chip）→ 翻转为 `关闭 selected=true`；`input tap 506 467`（skip「开启」chip）→ 切回 `开启 selected=true`，与初始一致；恢复后 `bilitv_prefs.xml: <boolean name="skip_titles_endings" value="true" />`。
- 全程前台保持 `SettingActivity`，无新崩溃（dropbox 仍 3 条）；BACK 回 `MainActivity`；`uname_count=1/lsCoco`。
- 产物：`evidence/setting-skip-supplement.md` + `evidence/setting-skip-supplement/dumps/{01-initial,02-after-toggle-off,03-restored}.xml` + `screenshots/*.png`。

## 4. 与 Round-041 对比

| 维度 | Round-041 | Round-042 | 变化 |
|---|---|---|---|
| 步骤 | PASS 25 / FAIL 0 / UNVERIFIED 2（27 步） | **PASS 24 / FAIL 0 / UNVERIFIED 3（27 步）** | step 26 `danmaku_more_hint` 本轮 UNVERIFIED（1600ms hint 时序未捕获），其余 26 步判定与 round-041 一致 |
| 断言 | P169 / F0 / U2（171 条） | **P168 / F0 / U3（171 条）** | -1 P / +1 U（仅 step26 hint） |
| overall / exit_code | UNVERIFIED / 0 | **UNVERIFIED / 0** | 不变 |
| defects.json / NEW_DEFECTS | 0 个 | **0 个** | 不变 |
| 单测 | 1004/0/0/0（`CardViewV2Test` 15） | **1007/0/0/0（`SettingPageTest` 24）** | **+3**（SettingActivity 跳过片头片尾行；工作树未提交改动） |
| 工具自测 | 526/526；pngstat 12/12 | **526/526；pngstat 12/12** | 不变 |
| APK | 7,890,126 B / `7ca1467b81f4343c…` | **7,890,634 B / `12e12db44013159f…`** | 大小 +508 B、不同 sha256（Setting skip 行重建，本轮已保数据重装并与设备核对一致） |
| E2E 耗时 | 736s（墙钟）/ 717s（各步求和） | **762s（墙钟）/ 742s（各步求和）** | +26s（step 26 本轮 83s vs round-041 66s，hint 轮询多） |
| dropbox data_app_crash | 3 | **3** | 基线不变；27 条 `no_new_crash` 全部 PASS（3→3） |
| 登录态 | uname=lsCoco 计数 1，firstInstallTime 不变 | **uname=lsCoco 计数 1（安装前后及终态各核对），firstInstallTime=2026-12-18 04:02:31 不变** | 保持 |
| Setting skip 行 | 无此行（step21 只查两行） | **行已在场且顺序 quality→skip→online；开启→关闭→开启恢复实测 PASS（§3.1）** | 新增功能复验通过 |
| step 19–26 | 全部 PASS | **19–25 PASS；26 UNVERIFIED（仅 hint 时序，行值/切换/切回/无崩溃 PASS）** | step 26 本轮波动，如实记录，未重试掩盖 |

## 5. 缺陷与 UNVERIFIED 说明

- **E2E 27 步：FAIL 0，NEW_DEFECT 0。** `defects.json` 为空数组，`defects.md` 记 App 缺陷 0 / 工具环境问题 0。
- **UNVERIFIED（3 步）**：
  - step 03：当前气泡行（服务端数据驱动）无「历史/收藏」气泡，`bubble_histfav_entry` UNVERIFIED（「入口不存在≠入口坏」），dump 已留档。
  - step 07：动态区「猜你想搜」缺失（数据驱动区块，接口/数据态可能不含），`deep_text:搜索页动态区:猜你想搜` UNVERIFIED；其余 6 条断言 PASS，「大家都在搜」命中，dump 与截图已留档。
  - step 26：`danmaku_more_hint` UNVERIFIED——切换后 1600ms 窗口内 6 次 dump 均无 `tv_player_hint`（hint 仅 1600ms 淡出，dump 时序敏感）；行值已翻转=True，`danmaku_more_toggle`/`danmaku_more_restore` 均 PASS。未重试掩盖，按工具判据如实保留。
- 未重试掩盖任何 FAIL/UNVERIFIED；E2E 内置重试/补拍均按工具判据执行，原始产物保留在 `screenshots/`、`dumps/`、`asserts/`、`logs/`。

## 6. 设备终态

- E2E 终态（`run.log` 17:09:45）：前台 `com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity`；dropbox 仍为基线 3 条，27 条 `no_new_crash` 全部 PASS（3→3）。
- 终态复核（17:09:52，`evidence/00-final-state.txt`）：前台 `topResumedActivity=...MainActivity`；`uname` 计数 1、值 `lsCoco`；`dumpsys dropbox --print data_app_crash` 条目仍为 3（全部 2026-12-22：21:29:48 / 21:30:09 / 23:25:36，无新增）；设备 base.apk sha256 `12e12db4…` 与本地及 `evidence/app-base.apk` 一致。
- 补充实测终态（17:10）：skip 行已切回开启、`skip_titles_endings=true`，BACK 回 `MainActivity`，dropbox 仍 3 条，`uname_count=1/lsCoco`。
- 本轮未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER，未 `adb kill-server`；仅用 `emulator-5556`（`ANDROID_ADB_SERVER_PORT=5041`），未碰电视。
