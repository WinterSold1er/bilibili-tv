# PlayerLab 轻量复核 — round-022（2026-12-23 CST，emulator-5556，PORT=5041）

> 全量 E2E 22 步之后顺序执行（04:38:26→04:38:4x CST），未修改 app 源码；交互为真实
> tap/keyevent + uiautomator dump。产物：dump 在 `playerlab-dumps/`（01–04）。
> 本轮仅复核 round-021 的最终小修（删除 `onChipSelected` 残留意外的
> `notifyDataSetChanged` 分支与空 rows 回退，死代码清理，单测仍 907）；
> 完整交互实测见 `docs/e2e/rounds/round-021/evidence/playerlab-supplement.md`。
> 结论：**进入态齐备、未改动 BACK 直接回 MineActivity（无脏检查对话框）、回 MainActivity**。

## 1. 进入 PlayerLabActivity

- 起点：E2E 结束后前台 `MainActivity`（`topResumedActivity=…/.MainActivity t642`）。
- `am start -W -n com.wintersold1er.bilitv/.MineActivity` → 前台 `MineActivity`（01-mine-top.xml）。
- DPAD_DOWN 滚动 3 次后 setting grid 出现 code6 行「播放实验室」
  （`setting_title`，bounds=[147,492][277,530]，02-mine-scroll-3.xml，与 round-021 位置一致）。
- tap 该行中心 **(212,511)**，等待 2s → 前台断言：
  `topResumedActivity=…/.PlayerLabActivity`（03-playerlab-entry.xml）。

## 2. 进入态核对（03-playerlab-entry.xml）

| 元素 | 实测 |
|---|---|
| 标题 `player_lab_title` | 「播放实验室」×1 |
| 行 1 `player_lab_item_label` | 「倍速」 |
| 行 2 `player_lab_item_label` | 「4K」 |
| `reset_setting` | 「恢复默认配置」×1 |
| prefs（进入前后） | `lab_speed=-1`、`lab_4k=-1`、`lab_interaction=0`（进入后未变） |

## 3. BACK 直接返回 MineActivity（未改动）

- key BACK(4) → 前台 `MineActivity`（04-back-to-mine.xml），**无 AlertDialog**
  （`alertTitle` 不在场、「提示」计数 0）；dump 与进入前 02-mine-scroll-3.xml
  同为 16803 字节，滚动状态未变。
- 再 key BACK(4) → 前台 `MainActivity`。
- `uname_count=1`、`uname_value=lsCoco`（仅查 uname 键）；logcat crash 目标包计数 0、
  dropbox `system_app_crash` 目标包计数 0。
- 本复核全程未卸载、未 `pm clear`、未清数据、未发 KEYCODE_POWER(26)。
