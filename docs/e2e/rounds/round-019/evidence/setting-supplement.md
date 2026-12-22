# SettingActivity 补充实测 — round-019（E2E 21 步之外）

> 执行：2026-12-23 03:23→03:24 CST；`emulator-5556`，所有 adb 调用带
> `ANDROID_ADB_SERVER_PORT=5041`；shell `uid=0(root)`。
> 起点：全量 E2E 结束后前台 MainActivity；终点：BACK 回 MainActivity。
> 证据：dump 在 `evidence/setting-supplement-dumps/`（01–12），截图在
> `evidence/setting-supplement-shots/`；终态见 `evidence/00-final-state.txt`。
> 结论：**SettingActivity 四 tab 均实测可达、无崩溃；播放/隐私/高级只读核对；
> 高级「关闭」确认对话框已触发并选「保持现状」，未改持久化；分区管理 tab
> 正确进入 RegionManageActivity，BACK 返回 SettingActivity；已登录态
> `switch_account` tap 为 no-op。未卸载、未 `pm clear`、未清数据、未退出登录、
> 未发 KEYCODE_POWER(26)。**

## 1. 进入 SettingActivity（Mine → setting grid code0）

1. `am start -W -n com.wintersold1er.bilitv/.MineActivity` → `Status: ok`，前台 MineActivity；
   dump `01-mine-initial.xml`：`name=lsCoco`、`tv_level=年度大会员 至 2027-04-28`、
   `switch_account=账号管理 [152,177][361,231]`、`privacy_settings=隐私设置`、`tvNotificationCenter=通知中心`。
2. DPAD_DOWN ×6 滚动 → dump `02-mine-scrolled.xml` + 截图 `02-mine-scrolled.png`：
   setting grid（`settings_title=常用功能`）首行 `setting_title` 依次为
   **设置 / 模式切换 / 帮助与反馈 / 版本升级 / 关于我们 / 网络诊断**，
   第二行 播放实验室 / 协议&隐私保护 / 播放检测 / 扫码投屏；「设置」节点
   bounds `[187,345][238,384]`。
3. **tap「设置」节点中心 (212,364)，等 2s** → 前台 `com.wintersold1er.bilitv/.SettingActivity`
   （dump `03-after-setting-tap-title.xml`）。本次 tap 标题中心直接生效，
   未用 tap root / DPAD 聚焦兜底。
4. 左栏 `activity_setting_title=设置`，`activity_setting_recycler_view` 四个
   `setting_tab_text` 实际文案：**播放设置 `[50,141][414,216]` /
   隐私设置 `[50,229][414,304]` / 高级设置 `[50,316][414,391]` /
   分区管理 `[50,404][414,479]`**；右栏容器 `activity_setting_fragment_container [464,40][1230,645]`。

## 2. 播放设置 tab（只读，未改设置）

dump `03-after-setting-tap-title.xml` + 截图 `03-setting-play.png`：

- 标题 `setting_play_title=播放设置`。
- 行「在线人数显示」：选项 **开启 `selected=true` / 关闭 `selected=false`**（当前值：开启）。
- 行「清晰度」：360P 流畅 / 480P 标清 / **720P 高清 `selected=true`** / 1080P 蓝光 / 1080P+ 蓝光
  （当前值：720P 高清）。
- 全程只读记录，未 tap 任何选项。

## 3. 隐私设置 tab

tap 左栏「隐私设置」中心 (232,266)，等 3s → 仍 SettingActivity（dump `04-setting-privacy.xml`，
截图 `04-setting-privacy.png`）：

- 标题 `setting_privacy_title=隐私设置`；**列表成功加载，无加载中/空/错误态，无需重试**：
  - 「同步历史记录」`privacy_item_desc=开启时，小电视会同步您在本应用其他端的历史记录，并在相关页面展示`
    — 开启 `selected=true` / 关闭 `selected=false`。
  - 「展示收藏记录」`privacy_item_desc=开启时，小电视会展示您在本应用的收藏记录，并在相关页面展示`
    — 开启 `selected=true` / 关闭 `selected=false`。
- 无崩溃；只读记录，未改任何开关。

## 4. 高级设置 tab（触发关闭确认并取消）

tap 左栏「高级设置」中心 (232,353)，等 3s → 仍 SettingActivity（dump `05-setting-advanced.xml`，
截图 `05-setting-advanced.png`）：

- 标题 `setting_advanced_title=高级设置`；`setting_advanced_desc` 为**服务端下发的完整说明文本**
  （非本地回落占位），实测开头：
  「1.个性化内容推荐功能\n个性化内容推荐是指我们基于收集的信息，向您进行定制化内容的展现，如向您展现或推荐相关程度更高的视频内容、线下活动、信息流等。\n2.我不喜欢推荐的内容怎么办？……」
  并含第 3 节「关闭个性化内容推荐的效果是什么？……」（全文见 dump `05-setting-advanced.xml`）。
- 行 `setting_advanced_label=个性化推荐`：**开启 `selected=true` / 关闭 `selected=false`**（当前：开启）；
  无独立错误态。
- tap「关闭」中心 (606,439) → 弹出确认对话框（dump `06-setting-advanced-close-dialog.xml`，
  截图 `06-setting-advanced-close-dialog.png`）：
  - `android:id/alertTitle=关闭个性化内容推荐`
  - `android:id/message=关闭个性化内容推荐后，我们会基于内容热度等非个性化因素向你展示内容，你可能会看到你不感兴趣甚至不喜欢的内容，你的使用体验可能会受到影响。`
    （与本地回落文案措辞不同，实测以服务端下发为准。）
  - `android:id/button2=关闭 [797,418][893,490]`；`android:id/button1=保持现状 [893,418][1013,490]`。
- **tap「保持现状」(953,454)** → 对话框关闭，回到高级设置 pane，dump
  `07-setting-advanced-after-keep.xml` 仍 **开启 `selected=true`**——未改持久化；无崩溃。

## 5. 分区管理 tab

tap 左栏「分区管理」中心 (232,441)，等 2s → **前台进入
`com.wintersold1er.bilitv/.RegionManageActivity`**（dump `08-setting-region.xml`，
截图 `08-setting-region.png`），列表在场（可见前 9 行，均为「已启用」）：
1 在追 / 2 精选 / 3 推荐 / 4 影视 / 5 动画 / 6 TV专享 / 7 蓝色星球3 / 8 频道 / 9 番剧
（`tv_region_order/tv_region_name/tv_region_state`）。

- BACK → 返回 `SettingActivity`（dump `09-back-to-setting.xml`，右栏仍为上次的高级设置 pane，
  左栏四 tab 在场）；无崩溃。

## 6. 收尾与已登录态 switch_account 顺带核对

- BACK → MineActivity（dump `10-back-to-mine.xml`）；DPAD_UP ×6 回顶部
  （dump `11-mine-top.xml`：`name=lsCoco`，`switch_account=账号管理 [152,177][361,231]`，
  `focused=true`）。
- **tap `switch_account` 中心 (256,204)，等 2s** → 前台仍 MineActivity
  （dump `12-after-switch-account.xml` + 截图 `12-after-switch-account.png`），
  **未跳 LoginActivity，已登录态 no-op 属实**；未触发退出/登出。
- BACK → MainActivity（`00-final-state.txt`：2026-12-23 03:24:50 CST，前台
  `com.wintersold1er.bilitv/.MainActivity`，`uname_count=1 / uname_value=lsCoco`，
  `firstInstallTime=2026-12-18 04:02:31` 不变，`lastUpdateTime=2026-12-22 19:13:30`，
  设备 base.apk sha256 与本地一致 `b8cbebf9…`）。
- 崩溃核对：补充实测前后 `logcat -b crash` 目标包计数 0；`dumpsys dropbox --print`
  目标包计数 0（补充实测后复核均为 0）；E2E 21 条 `no_new_crash` 全部 PASS（0→0）。
