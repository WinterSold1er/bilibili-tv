# type1「快捷反馈」轻量复核 — round-025（E2E 23 步之后，2026-12-23 06:12–06:13 CST）

> 执行者：worker-e2e-round25。设备 `emulator-5556`，所有 adb 均带
> `ANDROID_ADB_SERVER_PORT=5041`，`shell id` = `uid=0(root)`。
> dumps/截图：`evidence/type1-dumps/`（01–04）、`evidence/type1-screenshots/`（01–03）。
> **红线遵守**：未卸载 / 未 `pm clear` / 未清数据 / 未退出登录 / 未发
> KEYCODE_POWER(26) / 未 `adb kill-server`。未泄露 token/cookie 明文（只查 uname 计数/值）。
> 本复核在全量 E2E（23 步 PASS 21 / FAIL 0 / UNVERIFIED 2，exit 0）**之后**顺序执行，
> 未改动 `summary.json` / `defects.json`。

## 0. 基线（复核前）

- E2E 结束前台 `com.wintersold1er.bilitv/.MainActivity`（run.log「收尾前台」）。
- dropbox `data_app_crash` 计数 **2**（`dumpsys dropbox --print`，rc=0）：
  `2026-12-22 21:29:48`（5568 bytes，GridLayout 崩溃，round-023 遗留）、
  `2026-12-22 21:30:09`（2422 bytes，Prefs.init 崩溃，round-023 遗留）。
  与 round-024 基线一致。

## 1. 冷启 + 「快捷反馈」tab

```
adb -s emulator-5556 shell "am force-stop com.wintersold1er.bilitv; am start -W -n com.wintersold1er.bilitv/.HelpFeedbackActivity"
→ Starting: Intent { cmp=com.wintersold1er.bilitv/.HelpFeedbackActivity }
  Status: ok / LaunchState: COLD / TotalTime: 427 / WaitTime: 429
等 3s → dump 01-initial.xml，前台 HelpFeedbackActivity
```

tap 首 tab「快捷反馈」（`help_tab_title` `[100,144][245,184]`，中心 172,164），等 2s → dump `02-after-tab.xml`：

- 8 个 tab 齐备：快捷反馈 / 会员问题 / 会员转移 / 登录问题 / 播放问题 / 投屏问题 / 其他问题 / 联系客服。
- `help_feedback_grid` `[100,311][1280,481]`；**6 个分类节点全部存在且宽 > 0**（2 行 × 3 列，focusable+clickable）：
  | 分类 | bounds | 宽 |
  |---|---|---|
  | 播放卡顿 | `[100,311][478,385]` | 378 |
  | 音画不同步 | `[500,311][879,385]` | 379 |
  | 黑屏 花屏 | `[901,311][1280,385]` | 379 |
  | 频繁加载失败 | `[100,408][478,481]` | 378 |
  | 闪退、设备响应慢 | `[500,408][879,481]` | 379 |
  | 无法播放 | `[901,408][1280,481]` | 379 |
  - 初始选中 `播放卡顿`（selected=true，其余 false）。
  - 与 round-024 修复前（6 项 bounds 宽均为 0、dump 中 grid 0 子节点）相比：**零宽缺陷已消除**。
- `help_feedback_doc` 文本（已 HTML 渲染，无 `&lt;br&gt;` / `&lt;font&gt;` 字面量）：
  > 可能由设备性能和进程占用等原因导致，您可以尝试以下方式解决：
  > 1.请至【个人中心-设置-播放设置】切换播放器，系统播放器和自研播放器都试一下
  > 2.请至【个人中心-播放实验室】切换至极速版
  - tap「快捷反馈」tab 前后 dump 内容相同（首 tab 本即初始选中态，02 与 01 大小同为 17991 B），前台无变化、无崩溃。

## 2. 分类切换：「音画不同步」

- 取 tap 前 `help_feedback_doc` 文本（§1 上述 index 0 文案）→ tap「音画不同步」中心 (689,348)，等 1s → dump `03-after-audio-sync.xml`：
  - 选中态移到「音画不同步」（selected=true；「播放卡顿」selected=false）。
  - `help_feedback_doc` **已变化**为不同文案：
    > 后台进程占用等原因可能导致此问题，可尝试以下解决方案：
    > 1.快进或快退再回到当前播放的位置
    > 2.退出播放，再打开视频
    > 3.请至【个人中心-设置-播放设置】切换播放器，系统播放器和自研播放器都试一下
    > 4.退出并重启应用
  - 前台仍 `HelpFeedbackActivity`，无崩溃。
  - **切换逻辑与 HTML 渲染均实测通过**（round-024 修复前 doc 恒为 index 0、不可切换）。

## 3. 收尾

- BACK → 前台为 Launcher（冷启直启无回退栈，非 MainActivity）；随后
  `am start -W -n com.wintersold1er.bilitv/.MainActivity` → `Status: ok` / `LaunchState: WARM` /
  `TotalTime: 217`，前台 `MainActivity`；`uname` 计数 1、值 `lsCoco`。
- dropbox `data_app_crash` 复核后计数仍为 **2**（条目同为 21:29:48 / 21:30:09，无新增）。
  终态详见 `evidence/00-final-state.txt`（06:13:23 CST）。

## 结论

**PASS**：type1「快捷反馈」6 分类非零宽（378/379 px）、可点击切换选中与 doc；
引导文案 HTML 正常渲染；冷态直启 COLD 成功；复核全程无新增崩溃（dropbox 2→2）。
round-024 修复前的零宽/不可切换残留缺陷在本轮最终代码上确认已消除。
