# type1「快捷反馈」零宽 + HTML 直显修复验证 — round-024 follow-up（2026-12-23）

> 执行者：worker-help-display-fix2。设备 `emulator-5556`，所有 adb 带
> `ANDROID_ADB_SERVER_PORT=5041`，`shell id` = `uid=0(root)`。
> **红线遵守**：未卸载 / 未 `pm clear` / 未清数据 / 未退出登录 / 未发
> KEYCODE_POWER(26) / 未 `adb kill-server`（`am force-stop` 仅用于冷启复测，
> 不清数据）。未泄露 token/cookie 明文（只查 uname 计数/值）。
> dump/截图：`evidence/type1-fix-dumps/`（01-initial、02-after-tap-audio-sync）。

## 1. 根因

1. **6 分类零宽**：`HelpFeedbackActivity.renderFeedback` 用
   `GridLayout.LayoutParams(GridLayout.spec(col, 1, 1f), GridLayout.spec(row, 1))`
   + `params.width = 0`。`help_feedback_pane.xml` 的 GridLayout 本身为
   `match_parent`，但列权重 spec 在该布局下未分配宽度，实测
   （phase2c-recheck §1.1 `dumpsys activity top`）6 项 bounds 宽均为 0：
   `6,6-6,194` / `6,206-6,446` / `6,458-6,615` / `18,6-18,194` /
   `18,206-18,446` / `18,458-18,615`，呈 2 列 × 3 行堆叠，uiautomator
   dump 中 `help_feedback_grid` 无子节点、截图空白、不可点击。
2. **HTML 转义直显**：`showFeedbackDoc` 用 `doc.setText(raw)`。
   phase2c-dumps/08 实测 `help_feedback_doc` 原文含 `&lt;br&gt;` 与
   `&lt;font color="#FFFFFF"&gt;` —— `short_feedback_docs` 返回 HTML，
   `HelpPageLogic.parseFeedbackDocs` 不剥离标签。decoded
   `FeedBackFragment.smali` 不在 workspace（仅 `docs/alignment/` 引用），
   故按任务口径用 `HtmlCompat.fromHtml(..., FROM_HTML_MODE_LEGACY)` 渲染。

## 2. 修复（仅目标文件）

- `app/src/main/res/layout/help_feedback_pane.xml`：`GridLayout`
  （`columnCount=3`）→ `LinearLayout`（`id=help_feedback_grid`，
  `match_parent` / `wrap_content` / `orientation=vertical`）。
- `app/src/main/java/com/wintersold1er/bilitv/HelpFeedbackActivity.java`：
  `renderFeedback` 按 `HelpPageLogic.feedbackGridCell(index, FEEDBACK_GRID_COLUMNS)`
  动态建 2 行 `horizontal LinearLayout`，子项
  `LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)`（col>0 加 12dp 左间距，
  row>0 加 12dp 顶间距），保留 focusable/clickable/选中高亮/点击切换；
  `showFeedbackDoc` 改 `HtmlCompat.fromHtml(text, HtmlCompat.FROM_HTML_MODE_LEGACY)`，
  空 doc 仍走 `help_feedback_doc_empty`。
- `app/src/main/java/com/wintersold1er/bilitv/HelpPageLogic.java`：
  `feedbackGridCell` 语义不变（`{row, column}` 行优先），仅更新注释
  （弃用 GridLayout 列权重 spec）。
- `app/src/test/java/com/wintersold1er/bilitv/HelpFeedbackTest.java`：
  `renderFeedback_gridParamsNeverNegative` → `renderFeedback_rowsUseLinearLayoutWeight`
  （断言无 GridLayout.LayoutParams/spec、行布局 weight=1f、焦点/点击接线）；
  新增 `showFeedbackDoc_rendersHtmlNotRawEscapedText`（HtmlCompat 渲染 +
  解析层保留原始 `<br>/<font>`）；`feedbackGridCell` 测试补「恰 2 行 × 3 项」；
  `layoutsAndStrings` 改断言容器为 vertical LinearLayout 且无 GridLayout/columnCount。

## 3. 构建与单测（真实输出）

```
./gradlew :app:processDebugResources :app:assembleRelease --offline
BUILD SUCCESSFUL in 7s

./gradlew :app:testDebugUnitTest --offline
BUILD SUCCESSFUL
TOTAL tests=941 skipped=0 failures=0 errors=0   （旧 940 + 新增 1）
HelpFeedbackTest 单独：37 tests，全部通过
```

## 4. 安装（保数据）

| 时点 | uname | firstInstallTime | lastUpdateTime |
|---|---|---|---|
| 安装前 | `lsCoco`（count=1） | 2026-12-18 04:02:31 | 2026-12-22 21:38:09 |
| `adb -s emulator-5556 install -r app/build/outputs/apk/release/app-release.apk` → Success | — | — | — |
| 安装后 | `lsCoco`（count=1） | **2026-12-18 04:02:31（不变）** | 2026-12-22 21:56:46 |

dropbox `data_app_crash` 基线：2 条（2026-12-22 21:29:48 GridLayout 崩溃、
21:30:09 Prefs.init 崩溃，均为 round-023 遗留）。

## 5. 实测

1. 冷启：`am start -W -n com.wintersold1er.bilitv/.HelpFeedbackActivity`
   → `Status: ok`、`LaunchState: COLD`、`TotalTime: 424`，等 3s dump
   （`01-initial.xml`）：`help_feedback_grid` `[100,311][1280,481]`，
   **6 分类全部非零宽**（宽 378/379px、高 74px，focusable+clickable）：
   - 播放卡顿 `[100,311][478,385]` selected=true
   - 音画不同步 `[500,311][879,385]`
   - 黑屏 花屏 `[901,311][1280,385]`
   - 频繁加载失败 `[100,408][478,481]`
   - 闪退、设备响应慢 `[500,408][879,481]`
   - 无法播放 `[901,408][1280,481]`
   - doc 已解析 HTML（无 `<br>`/`<font>` 字面量，换行分行）：
     「可能由设备性能和进程占用等原因导致，您可以尝试以下方式解决：\n1.请至【个人中心-设置-播放设置】切换播放器…\n2.请至【个人中心-播放实验室】切换至极速版」
2. tap「音画不同步」中心 (689,348)，等 2s dump（`02-after-tap-audio-sync.xml`）：
   选中态移到「音画不同步」（selected=true，其余 false），doc 刷新为不同文案：
   「后台进程占用等原因可能导致此问题，可尝试以下解决方案：\n1.快进或快退再回到当前播放的位置\n2.退出播放，再打开视频\n3.请至【个人中心-设置-播放设置】切换播放器…\n4.退出并重启应用」——
   **切换逻辑与 HTML 渲染均实测通过**（对比 round-024 时 doc 恒为 index 0）。
3. BACK → Launcher；dropbox `data_app_crash` 仍仅 2 条旧记录（21:29:48 /
   21:30:09），logcat crash 缓冲最后目标包条目仍为 21:30:09 —— **无新增崩溃**。
   （注：uiautomator dump 的 `focused` 字段在本机对分类恒报 false，
   但 tap 切换与 selected 变化实测有效；DPAD 序列因初始焦点在 tab 行、
   需先 DOWN 至分类行，tap 路径已完整验证切换，不再追加 DPAD 轮次。）

## 6. 结论

**PASS**：6 分类非零宽、可点击切换选中与 doc；引导文案 HTML 正常渲染；
全量单测 941/941；安装保数据（uname=lsCoco、firstInstallTime 不变）；
无新增崩溃。未 commit/push。
