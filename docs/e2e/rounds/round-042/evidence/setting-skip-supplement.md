# Setting skip 行补充实测 — round-042

> 结论：**PASS**。直启 `SettingActivity` 播放设置 pane，dump 确认三行顺序
> **清晰度 → 跳过片头片尾 → 在线人数显示**；skip 行初始 **开启**（`selected=true`），
> tap「关闭」后翻转为 **关闭**（`selected=true`），tap「开启」后切回恢复 **开启**；
> 全程前台保持 `SettingActivity`、无新崩溃（dropbox 仍基线 3 条），恢复后
> `bilitv_prefs.xml: <boolean name="skip_titles_endings" value="true" />`。
> 补充实测于 E2E 27 步之后单独执行（E2E 的 step21 `setting_play_default` 只断言
> 「清晰度 + 在线人数显示」两行，**未含 skip 行**，故 step21 PASS 不覆盖新行——本实测补齐）。

## 环境

- `ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556`；`shell id` = `uid=0(root)`。
- APK：`12e12db44013159f18714161f0b912bc1e68fb7a20758bf6ee8e0c62d7c96917`（7,890,634 B，保数据 `install -r`）。
- 未卸载、未 `pm clear`、未发 KEYCODE_POWER；仅用 `emulator-5556`，未碰电视。

## 操作与结果

| 阶段 | 操作 | dump / 截图 | 结果 |
|---|---|---|---|
| 1 初始 | `am start -W -n com.wintersold1er.bilitv/.SettingActivity`（WARM，73ms）→ uiautomator dump + screencap | `dumps/01-initial.xml` / `screenshots/01-initial.png` | 前台 `SettingActivity`；`setting_play_title=播放设置`；三行 bounds（y 序）：`清晰度 [464,221][531,255]` → `跳过片头片尾 [464,381][599,415]` → `在线人数显示 [464,541][599,575]`；skip 行 `开启 [464,434][549,501] selected=true`、`关闭 [564,434][649,501] selected=false`；在线人数 `开启 selected=true` |
| 2 切换 | `input tap 606 467`（skip 行「关闭」chip 中心）→ dump + screencap | `dumps/02-after-toggle-off.xml` / `screenshots/02-after-toggle-off.png` | skip 行翻转：`开启 selected=false`、`关闭 selected=true`；三行顺序不变；前台仍 `SettingActivity` |
| 3 恢复 | `input tap 506 467`（skip 行「开启」chip 中心）→ dump + screencap | `dumps/03-restored.xml` / `screenshots/03-restored.png` | skip 行切回：`开启 selected=true`、`关闭 selected=false`，与初始一致；`bilitv_prefs.xml` 中 `skip_titles_endings=true` |

## 终态核对（恢复后）

- `topResumedActivity=...SettingActivity`（切换全程）；随后发一次 BACK（4）回 `MainActivity`。
- `dumpsys dropbox --print data_app_crash`：仍为基线 3 条（2026-12-22 21:29:48 / 21:30:09 / 23:25:36），**无新崩溃**。
- `uname_count=1`、`uname_value=lsCoco`（仅查计数/值，无凭据明文）。

## 备注

- skip 行 chip 为程序化 `TextView`（无 `resource-id`），以 `text + bounds + selected` 判据定位，与 `SettingActivity.rebuildPlayRows` 的 `ROW_SKIP_TITLES_ENDINGS` 分支一致（读/写 `Prefs.getSkipTitlesAndEndings()`，默认 true）。
- 本补充实测不修改任何源码/测试/工具链；产物仅在 `docs/e2e/rounds/round-042/evidence/setting-skip-supplement/**`。
