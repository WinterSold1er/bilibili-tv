# tv-verify-008 真机验证汇总（worker-tv-verify6d 续做）

- 设备：TCL `127.0.0.1:15555`，全部经 `tools/tv-e2e/tvlock.sh` 串行
- APK：`d6b01999…`（`logs/00-apk-sha.txt`，versionName 0.10.0-beta）
- 方法：禁止 `read_image`；截图用本机 `/usr/bin/tesseract`（chi_sim+eng）OCR；界面结构用
  `dumpsys activity top` + `tools/tv-e2e/tvhier.py`（播放中 uiautomator dump 失明，已知通道限制）
- 续做前半段（worker-tv-verify6c，19:34 前）证据见本目录 `logs/dumps/shots` 00–12 号文件。

## 逐项结论

| # | 项 | 结论 | 证据 |
|---|---|---|---|
| 1 | TRI-01：首页内容区 UP×3 ≤500ms 弹「按【返回键】回到顶部」 | **PASS** | 见下 §1 |
| 2 | 首页深层滚动后单 BACK 回顶（非退出弹窗） | **PASS** | `dumps/30-back-deep-pre.xml` → `30-back-post.xml`；`logs/30-back-run.log` |
| 3 | 播放器进入：首页首卡 OK→预览页→OK 起播 | **PASS** | `dumps/41-after-ok1.xml`（`preview_cover`/`btn_preview_play` focused）；`42-playing` resumed=PlayerActivity |
| 4 | 暂停/唤菜单 | **PASS** | CENTER 暂停+唤菜单；`dumps/44-menu-top.txt` bottom_bar=V、focus=seekBar；`tvhier row2-right-count=3` |
| 5 | 设置面板 5 行结构 | **PASS**（结构） | `tvhier panel-settings rc=0`（`48-settings-top.txt`、`49b-settings-top.txt`）：面板 V，5 个行容器 y=6/60/114/168/222（步进 54）、textviews=11。行文案未能直读（dump 失明/截图黑/ top 无文字），行序身份以 `PlayerSettingsPanel.java:46-74` 代码确认——此分项记 **UNVERIFIED（文案直读）** |
| 6 | 弹幕 overlay 分组顺序 + 5205 首项默认焦点 | **PASS** | `dumps/52-dm-overlay-top.txt`：20 行分 2/3/3/4/3/1/4 组，与 `dmOverlayGroupSettingIds()`（`PlayerActivity.java:447`）一致；行 0 勾选图 I（未勾选）、名称宽 112px（8 字「记忆弹幕开关状态」）；行 1 勾选图 V、宽 56px（「开启弹幕」）；焦点锚定 `dm_settings_overlay` 根（`.F`），打开时 `dmFocusedIndex=0`（代码） |
| 7 | 5206 存在且默认 true，翻转后翻回 | **PASS** | 行 15（单行组）勾选 V→OK→I→OK→V；`55-dm-5206-restored` 20 行状态与初始 `52-dm-overlay` **逐行 IDENTICAL** |
| 8 | 5205 不改保持默认 false | **PASS** | 全程未按行 0 的 OK；行 0 勾选图始终 I（52/53/54/55） |
| 9 | 「播放方式」行循环出「单集循环」并切回原值 | **UNVERIFIED**（真机直读） | 面板行 0 连续 RIGHT×3（完整三态周期，理论上回到原值）已执行（`50-playmode-m0..m3-top.txt`，面板始终 V）；但行值文案无任何可用通道直读：uiautomator 播放中 `could not get idle state`、screencap HWC 全黑（mean=0.00）、`dumpsys activity top` 不含 TextView 文本、release 包 `run-as` 被拒。单集循环中间态未被直接观察到，故不记 PASS。代码三态序 `自动连播→单集循环→单集` 见 `PlayerSettingsPanel.java:235` |
| 10 | 「更多」为第 5 行 | **PASS**（位置） | 5 行容器中第 5 个 y=222–265（`56/57-panel-*-top.txt`，panel-settings rc=0）；DOWN×3 从弹幕设置行（row 1）到 row 4 后面板保持打开 |
| 11 | 退出播放器回首页 | **PASS** | BACK×3：面板关（58, panel rc=1）→ PlayerActivity → MainActivity；`59-home-return.xml` 首卡焦点，无退出/确定文案 |
| 12 | 收尾：MainActivity 首页 + Awake + 登录态 + dropbox | **PASS**（dropbox 通道内） | `67-final-home.xml` resumed=MainActivity、`mWakefulness=Awake`；个人中心 `vip_name='lsCoco'`（`66-mine.log`）；`tvcrash.sh` dropbox 0 条（与基线一致；logcat/tombstone 通道固件阻断，结论仅限 dropbox） |

## §1 TRI-01 详细（本轮关键突破）

- 串行注入必然超窗（前半段实测）：单次 `input` 主机侧 704ms、设备侧 ~680ms；
  `input keyevent 19 19 19` 839ms；三段分号 2052–2295ms（`logs/11*.txt`、`04-up3.log`）。
  故 03-up2 / 04-up3 截图无 Toast 是必然的；本轮 OCR 复核（`logs/ocr/03-up2.txt`、
  `04-up3.txt`）确认无「返回键/回到顶部」文字，**不能作为反例**。
- 更快注入：单条 `adb shell` 内并行 `input keyevent 19 & input keyevent 19 & input keyevent 19; wait`
  （wall 793ms / 748ms，含进程收尾；首末按压间隔由 Toast 触发反证 ≤500ms）——两次复现：
  - `dumps/20-up3-parallel-windows.txt`、`21-up3-parallel-windows.txt`：`dumpsys window`
    出现 `Window #2 Window{… u0 Toast}`，`package=com.wintersold1er.bilitv`，`mHoldScreenWindow=Toast`
  - OCR：`shots/20-up3-parallel.png` 底部「按【返回键】回到顶部」；`21-up3-parallel.png` 同
  - 焦点：`row_card [81,864][729,1035]` → `[81,324][729,495]`（恰上移 3 行）
- 结论：TRI-01 真机 **PASS**（并行注入路径），无需再记 UNVERIFIED。

## §2 播放器导航关键事实（供复现）

- 菜单隐藏态 DOWN → showMenu，焦点落 `player_seek_bar`；UP → 图标行首项 `btn_icon_next`；
  RIGHT×4 → `btn_icon_settings`，OK 开面板（`47-focus-*-top.txt`、`48-settings-top.txt`）。
  **不要**用 DOWN×2+RIGHT×3 从 seekBar 起步：实测落到 `btn_menu_coin`（见 §3 偏差）。
- 播放中 uiautomator dump 一律 `ERROR: could not get idle state`（49/49b/49c 三次），
  screencap 全黑（46/49）；面板/overlay 文案只能靠 top 几何 + 勾选图可见性 + 名称宽度推断
  （14px=1 字、28px=2 字、56px=4 字、112px=8 字），已在各行核对一致。

## §3 偏差披露（必须向 Lead 如实报告）

1. **误按投币一次**：`45-settings-run.log` 期间按 DOWN×2+RIGHT×3+OK 意图开设置，
   实际焦点落在 `btn_menu_coin` 并按了 OK。`PlayerActivity.requestCoinAdd()` 无确认弹窗、
   直接请求 `/x/tv/coin/add`（余额/上限/UP 主信息任一失败会提示失败文案；提示为瞬时
   hint、top 无文字、dump 失明，**结果不可观测**，无法确认是否成功投币，也不可退）。
   本轮其后未再触碰点赞/收藏/投币/分享等互动项。报告如实记录，不掩饰。
2. 30-back 首次 `dumpsys window` 重定向误写在主机侧（`/sdcard/…` 未生成），已用正确
   引号重抓 `30-back-post-windows.txt`（mCurrentFocus=MainActivity，无 Dialog/Toast 窗口）。
3. 播放方式中间态「单集循环」未直读（见 §9 UNVERIFIED），3×RIGHT 完整周期已执行。

## 最终状态

- MainActivity 首页、Awake/ON、登录态 `lsCoco` 保留；5205/5206 均恢复默认；
  播放方式经完整三态周期回到原值（按构造，见 §9 限制）。
- dropbox 无新增崩溃（0 条，基线一致）。
- 写范围仅 `docs/e2e/tv-verify-008/**`；未改 app 源码或 tools。
