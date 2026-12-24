# Round-036 901「弹幕开关」补充实测

> 目标：UGC 播放 → 播放器菜单 → 设置一级面板 → 「更多」二级面板，捕获 901「弹幕开关」行位置与初始值，
> 切换一次（行值翻转 + hint + logcat），再切回恢复。
> 设备：仅 `emulator-5556`，`ANDROID_ADB_SERVER_PORT=5041`；未 `kill-server`、未卸载、未 `pm clear`、
> 未清数据、未退出登录、未发 `KEYCODE_POWER`。901 不在 `summary.json` 的 26 步内，本补充只写
> `docs/e2e/rounds/round-036/**`，不并入 26 步 totals。
> 证据分两批：首轮 `evidence/danmaku-901/`（`run_round.py` 901 步，13:27）；补充 `evidence/danmaku-901-supplement-work/`
> （自写 `run_901.py` 复用 `run_round.py` 的 `_enter_player_menu` / `_open_menu_and_dump`，13:30→13:35，共 3 轮）。
> 各轮结果分项记录，不合并掩盖。

## 结论（分项，不合并掩盖）

| 检查项 | 结论 | 证据 |
|---|---|---|
| 首轮 901：进入「更多」二级面板 | **UNVERIFIED** | 13:27 轮 DPAD_DOWN ×4 + CENTER 后 `901-more-before.xml` 仍是一级 5 行（播放方式/弹幕设置/线路/全屏长按【OK】效果/更多），`more_panel` UNVERIFIED（P0/F0/U1，42s） |
| 补充第 1 轮（13:30:52，49s） | **UNVERIFIED** | 一级面板 PASS，但 `901-more.xml` 仍一级行（tap 开面板后 DPAD 被焦点层抢键，未进二级） |
| 补充第 2 轮（13:32:38，78s）：二级面板行 | **PASS（行捕获）** | `901-more-try1.xml`：`['更多', '进度显示', '弹幕开关', '视频信息', '问题反馈', '镜像播放']`，`弹幕开关=开启`（位于第 3 位，含标题行） |
| 补充第 2 轮：切换翻转 / logcat / 切回 | **UNVERIFIED** | 切换后 dump 读值 `?`（`901-after-toggle.xml` 38523B）、logcat 末条 `[]`、切回读值 `?`——DPAD_DOWN ×2 + CENTER 未落到 901 行 |
| 补充第 3 轮（13:34:08→13:35:21）：进入 VOD 播放器 | **PASS** | `901-result.json` `enter_vod`：VOD 形态菜单命中 `['btn_menu_next', 'btn_menu_speed']`（attempt 1，1 轮）；`901-menu-a1.xml` |
| 补充第 3 轮：设置一级面板 | **PASS** | `settings_panel`：5 行 `['播放方式', '弹幕设置', '线路', '全屏长按【OK】效果', '更多']`；`901-settings.xml` |
| 补充第 3 轮：901 行展示 | **PASS** | `more_901_row`：`弹幕开关` 第 2 位（首行=进度显示），初始值 `开启`；全行序 `['进度显示', '弹幕开关', '视频信息', '问题反馈', '镜像播放', '在线人数显示']`；`901-more-try1.xml`（41048B） |
| 补充第 3 轮：切换翻转 | **PASS** | `toggle_flips_row`：`开启` → `关闭`；`901-after-toggle.xml`（41431B） |
| 补充第 3 轮：切换 hint | **PASS** | `901-after-toggle.xml`：`com.wintersold1er.bilitv:id/tv_player_hint` text=`弹幕已关`，bounds=`[535,315][745,404]` |
| 补充第 3 轮：切换 logcat | **PASS** | `toggle_logcat`：`12-24 05:35:08.400 2822 2822 I BiliTV.Player: danmaku toggled: off`（`901-result.json` `logcat_toggled`；`logs/901-logcat-danmaku.txt`） |
| 补充第 3 轮：切回恢复 | **PASS** | `toggle_restore`：切回后行值 `开启`；`901-after-restore.xml`（41048B，**无 hint 节点**，`after_restore_hint_dump=null`）；logcat 追加 `12-24 05:35:11.168 … danmaku toggled: on`（`logcat_toggled_all`） |
| 补充第 3 轮总判定 | **PASS（`901-result.json` `conclusion=PASS`，6/6 检查 PASS）** | `901-result.json`（started 13:34:08，finished 13:35:21，`fg_after=…/MainActivity`） |

> 归档口径注意：`danmaku-901-supplement-work/results.jsonl` 三行均为 `UNVERIFIED / P0/F0/U0 / assertions=[]`，
> `asserts/901-danmaku-901-supplement.asserts.tsv` 为 0 字节——`run_901.py` 的检查结果写在
> `901-result.json`（`checks[]`），未回填 `results.jsonl`。本结论以 `901-result.json` + 三个 dump
> （`901-more-try1` / `901-after-toggle` / `901-after-restore`）+ logcat 原文为准，
> 不以 `results.jsonl` 的空断言宣称。补充 `run.log` 13:35:21 尾行仍记 `◀ [901] UNVERIFIED（73s，断言 P0/F0/U0）`
> ——与 `901-result.json` 的 `conclusion=PASS` 并存，如实保留，读者应以 `901-result.json` 的 6 项检查为准。

## 首轮实测（evidence/danmaku-901/，13:27）

- 冷启动 → 封面预览页（`901-preview-check.xml`，锚点 `preview_overlay` 等）→ tap `btn_preview_play`（134,625）起播 →
  `901-preview-wait1.xml` 确认播放界面锚点 `root_player/player_view`。
- 菜单前状态（logcat 当前进程）：`state=READY playWhenReady=True isPlaying=True menu=None`；
  DPAD_CENTER 暂停 + showMenu，`901-menu.xml`（29932B）捕获控制条菜单。
- tap 设置入口（569,636）→ `901-settings-primary.xml`（39321B）一级面板 5 行在场；
  DPAD_DOWN ×4 + CENTER 后 `901-more-before.xml`（39320B）仍为一级 5 行
  （`播放方式=单集播放`、`弹幕设置`、`线路=主线路`、`全屏长按【OK】效果=一键三连`、`更多`），
  无「弹幕开关」行 → `more_panel` UNVERIFIED（`results.jsonl` / `asserts/901-danmaku-901.asserts.tsv` / `run.log` 13:27:49）。
- 结论：首轮未进入二级面板，901 行未捕获；播放本身正常。未作 PASS 宣称。

## 补充实测过程（evidence/danmaku-901-supplement-work/，run_901.py）

导航修正（相对首轮）：tap 开一级面板后 DPAD 被焦点层抢键，故改为纯 D-pad 焦点漫游——
从菜单焦点 DPAD_DOWN 到 `player_seek_bar` → `btn_menu_danmaku` → `btn_menu_next`，
再 DPAD_RIGHT 到 `btn_menu_quality` → `btn_menu_speed` → `btn_menu_settings` 后 CENTER 开一级面板
（`901-focus-down*.xml` / `901-focus-right*.xml` 留档）；一级面板 DPAD_DOWN ×4 + CENTER 进二级；
二级面板 DPAD_DOWN ×1（落「弹幕开关」第 2 行）+ CENTER 切换，再 CENTER 切回。

### 第 3 轮决定性证据（dump 原文核对）

- `901-more-try1.xml`（x≥880 的行文本节点）：
  `进度显示=开启`（top=108）、**`弹幕开关=开启`**（top=175，label `[905,175][975,203]`，值 `[975,175][1170,203]`）、
  `视频信息`（top=243）、`问题反馈`（top=310）、`镜像播放=关闭`（top=378）、`在线人数显示=开启`（top=445）。
- `901-after-toggle.xml`：`弹幕开关=关闭`（值节点 `[975,175][1170,203]`，其余行不变）；
  `tv_player_hint` text=`弹幕已关`，bounds=`[535,315][745,404]`。
- `901-after-restore.xml`：`弹幕开关=开启`（值节点 `[975,175][1170,203]`）；无 `tv_player_hint` 节点。
- logcat（`901-result.json`）：`danmaku toggled: off`（05:35:08.400）→ `danmaku toggled: on`（05:35:11.168）。
- 截图：`screenshots/901-after-toggle.png`、`901-after-restore.png`、`901-menu-a1-shot.png`。

## 证据文件

- 首轮：`evidence/danmaku-901/{results.jsonl,run.log,logs/901-danmaku-901.log,asserts/901-danmaku-901.asserts.tsv}`，
  `dumps/901-{menu,settings-primary,more-before,preview-check,preview-wait1}.xml`，
  `screenshots/901-{menu-shot,settings-primary,more-before}.png`。
- 补充：第 3 轮决定性证据 `evidence/danmaku-901-supplement-work/901-result.json`、
  `dumps/901-{menu-a1,settings,more-try1,after-toggle,after-restore}.xml`、
  `screenshots/901-{menu-a1-shot,after-toggle,after-restore}.png`、
  `logs/901-logcat-danmaku.txt`；第 1/2 轮原始 `run.log`（13:30–13:34 全部轮次）保留，未删。
  注：同名 dump 跨轮覆盖（如 `901-more-try1.xml` 第 2 轮 41037B → 第 3 轮 41048B），
  现存文件为第 3 轮版本；第 2 轮行序以 `run.log` 13:33:38 的 `901 more rows` 日志为准。
