# PlayerLab 补充实测 — round-021（2026-12-23 CST，emulator-5556，PORT=5041）

> 在全量 E2E 22 步之后顺序执行，未修改 app 源码；交互全部为真实 tap/keyevent + uiautomator dump。
> 产物：dump 在 `playerlab-dumps/`（01–08）、截图在 `playerlab-shots/`（03–08）。
> 结论：**全部与预期一致**——进入、默认自动、tap 切「开启」、BACK 脏检查对话框、
> 「重新设置」仅关框留页、恢复默认配置回「自动」、BACK 直接回 MineActivity。

## 1. 进入 PlayerLabActivity

- 起点：E2E 结束后前台 `MainActivity`（`topResumedActivity=…/.MainActivity t635`）。
- `am start -W -n com.wintersold1er.bilitv/.MineActivity` → 前台 `MineActivity`（01-mine-top.xml）。
- DPAD_DOWN 滚动 3 次后 setting grid（「常用功能」下）出现 code6 行「播放实验室」
  （`setting_title`，bounds=[147,492][277,530]，02-mine-scroll-3.xml；后续滚动位置不再变化）。
- tap 该行中心 **(212,511)** → 前台断言：`topResumedActivity=…/.PlayerLabActivity`（03-playerlab-entry.xml / 截图）。

## 2. 进入态核对（03-playerlab-entry.xml）

| 元素 | 实测 |
|---|---|
| 标题 `player_lab_title` | 「播放实验室」bounds=[50,53][213,101] |
| 说明 `player_lab_info` | 「小电视致力打造便捷、极致、有趣的观看体验。\n为保证观看的流畅，部分能力已为你默认关闭。你可以依据设备实际表现对以下功能进行自定义更改。」 |
| 行 1 `player_lab_item_label` | 「倍速」；chips：自动 `selected=true focused=true`、开启、关闭 |
| 行 2 `player_lab_item_label` | 「4K」；chips：自动 `selected=true`、开启、关闭 |
| `reset_setting` | 「恢复默认配置」bounds=[50,553][223,620] |
| prefs（进入前） | `bilitv_prefs.xml` 无 `lab_speed`/`lab_4k`/`lab_interaction` 键（默认值态） |

## 3. 倍速「自动」→「开启」（tap chip）

- tap 倍速行「开启」chip 中心 **(192,320)**（bounds=[150,286][235,354]）→ **tap 生效，无需 DPAD 兜底**。
- 04-after-speed-on.xml：倍速行「开启」`selected=true focused=true`、「自动」`selected=false`；
  4K 行仍「自动」`selected=true`；前台仍 PlayerLabActivity。
- prefs：`<int name="lab_speed" value="1" />`（仅写本地 prefs，与预期一致）。

## 4. BACK 脏检查对话框（05-dirty-dialog.xml）

- key BACK(4) → 前台仍 PlayerLabActivity；AlertDialog 在场：
  `alertTitle`「提示」bounds=[284,267][995,311]；
  message「部分不支持或存在风险的功能可能在播控中无法显示或者造成卡顿/闪屏/音画不同步的后果,您可以返回该页面恢复默认选项.」；
  `button2`「重新设置」bounds=[797,401][917,473]；`button1`「确定」bounds=[917,401][1013,473]。

## 5. 「重新设置」仅关对话框（06-after-resetting.xml）

- tap「重新设置」中心 **(857,437)** → 对话框消失，前台仍 PlayerLabActivity；
  倍速行「开启」`selected=true`（选中未被改动）；prefs `lab_speed=1` 保持。

## 6. 「恢复默认配置」（07-after-reset.xml）

- tap `reset_setting` 中心 **(136,586)** → 无确认框直接重置：
  倍速「自动」`selected=true`、4K「自动」`selected=true`；
  prefs：`lab_speed=-1`、`lab_4k=-1`、`lab_interaction=0`（与预期 reset 值一致）。

## 7. BACK 直接返回 MineActivity

- key BACK(4) → 前台 `MineActivity`（08-back-to-mine.xml），**未弹脏检查对话框**；
  Mine 滚动位置与进入时快照一致（scroll-3 状态：「播放实验室」仍在 bounds=[147,492][277,530]）。

## 8. 终态

- MineActivity 再按 BACK(4) → 前台 `MainActivity`。
- `uname_count=1`、`uname_value=lsCoco`（仅查 uname 键）；prefs lab 三键保持 -1/-1/0；
- `logcat -b crash` 目标包 0 行；dropbox 目标包计数 0（E2E 22 条 `no_new_crash` 全部 PASS 的延续）。
- 本补充全程未卸载、未 `pm clear`、未清数据、未点确定退出、未发 KEYCODE_POWER(26)。
