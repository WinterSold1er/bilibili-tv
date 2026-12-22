# 轻量补充核验 — round-020（E2E 21 步之后）

> 执行：2026-12-23 03:36→03:37 CST；`emulator-5556`，所有 adb 调用带
> `ANDROID_ADB_SERVER_PORT=5041`；shell `uid=0(root)`。
> 起点：全量 E2E 结束后前台 MainActivity；终点：BACK 回 MainActivity。
> 证据：dump 在 `evidence/smoke-supplement-dumps/`（01–06），截图在
> `evidence/smoke-supplement-shots/`；终态见 `evidence/00-final-state.txt`（03:37:45 CST）。
> 结论：**Mine →「设置」直进 SettingActivity，前台断言通过；左栏四 tab 齐备；
> 切「隐私设置」等 3s 列表已加载（2 项，无加载中/空/错误态）；BACK 回 Mine；
> 已登录态 `switch_account` tap 仍 no-op（仍 MineActivity、未跳 LoginActivity）；
> logcat crash / dropbox 目标包计数均为 0。** 未卸载、未 `pm clear`、未清数据、
> 未退出登录、未发 KEYCODE_POWER(26)。
>
> 本轮为轻量补充核验：SettingActivity 完整四 tab 实测（播放只读、隐私、高级关闭确认
> 对话框、分区管理进入 RegionManageActivity）已在 round-019 完成，见
> `../round-019/evidence/setting-supplement.md`；本轮代码仅登录态谓词
> （`MinePageLogic.isLoggedIn(AuthSession.isLogin(), TvAuthStore.isValid())`）
> 与 `applyAccountInfo` 复位 `switch_account` + 测试差异，故本轮只复核进入路径、
> 左栏四 tab、隐私加载与已登录 `switch_account` no-op，不重复完整四 tab 流程。

## 1. 进入 SettingActivity（Mine → setting grid「设置」）

1. `am start -W -n com.wintersold1er.bilitv/.MineActivity` → `Status: ok`，前台 MineActivity；
   dump `01-mine-initial.xml`：`name=lsCoco`、`tv_level=年度大会员 至 2027-04-28`、
   `switch_account=账号管理 [152,177][361,231]`、`privacy_settings=隐私设置`。
2. DPAD_DOWN ×6 滚动 → dump `02-mine-scrolled.xml`：`settings_title=常用功能` 首行
   `setting_title` 依次为 **设置 / 模式切换 / 帮助与反馈 / 版本升级 / 关于我们 / 网络诊断**；
   「设置」节点 bounds `[187,345][238,384]`，中心 (212,364)。
3. **tap「设置」节点中心 (212,364)，等 2s** → 前台断言通过：
   `mCurrentFocus=…/com.wintersold1er.bilitv/.SettingActivity`（dump `03-setting-play.xml`，
   截图 `03-setting-play.png`）。
4. 左栏 `activity_setting_title=设置`，`setting_tab_text` 四个 tab 实际文案：
   **播放设置 `[50,141][414,216]` / 隐私设置 `[50,229][414,304]` /
   高级设置 `[50,316][414,391]` / 分区管理 `[50,404][414,479]`** 齐备。
   默认播放设置 pane：`setting_play_title=播放设置`；在线人数显示 **开启 `selected=true`**；
   清晰度 **720P 高清 `selected=true`**（只读记录，未改选项）。

## 2. 隐私设置 tab（等 3s）

tap 左栏「隐私设置」中心 (232,266)，等 3s → 仍 SettingActivity（dump
`04-setting-privacy.xml`，截图 `04-setting-privacy.png`）：

- 标题 `setting_privacy_title=隐私设置`；**列表成功加载，无加载中/空/错误态，无需重试**：
  - 「同步历史记录」`privacy_item_desc=开启时，小电视会同步您在本应用其他端的历史记录，并在相关页面展示`
    — 开启 `selected=true` / 关闭 `selected=false`。
  - 「展示收藏记录」`privacy_item_desc=开启时，小电视会展示您在本应用的收藏记录，并在相关页面展示`
    — 开启 `selected=true` / 关闭 `selected=false`。
- 无崩溃；只读记录，未改任何开关。

## 3. BACK 回 Mine 与已登录态 switch_account no-op

- BACK（KEYCODE_BACK）等 2s → 前台 `MineActivity`（dump `05-back-to-mine.xml`，仍为滚动态）；
  DPAD_UP ×6 回顶部（dump `05b-mine-top.xml`：`name=lsCoco`，
  `switch_account=账号管理 [152,177][361,231]`）。
- **tap `switch_account` 中心 (256,204)，等 2s** → 前台仍
  `com.wintersold1er.bilitv/.MineActivity`（dump `06-after-switch-account.xml` +
  截图 `06-after-switch-account.png`），**未跳 LoginActivity，已登录态 no-op 属实**；
  未触发退出/登出。

## 4. 终态与崩溃核对

- BACK → `MainActivity`（`00-final-state.txt` 03:37:45 CST：`uname_count=1` /
  `uname_value=lsCoco`；`firstInstallTime=2026-12-18 04:02:31` 不变；
  `lastUpdateTime=2026-12-22 19:27:37`；versionName=`0.10.0-beta`，versionCode=`10010`；
  设备 base.apk sha256 与本地一致 `1e526fc70ea0…`）。
- 崩溃核对：补充核验前 `logcat -b crash` 目标包计数 0、`dumpsys dropbox --print`
  目标包计数 0；补充核验后复核均为 0。E2E 21 条 `no_new_crash` 全部 PASS（见 REPORT.md §3）。
