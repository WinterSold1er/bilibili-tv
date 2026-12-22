# Round-008 step17 FAIL 补充诊断：工具断言过时（非 App 缺陷）

> 诊断日期：2026-12-22。结论：**App 行为与官方一致，无回归；round-008 step17 的 2 个
> NEW_DEFECT 是 `tools/emulator-e2e/run_round.py` 的 `step_17` 仍使用旧 BACK 假设所致，
> 应修工具、由 round-009 用新工具验证。** 本文件为补充诊断，round-008 原始产物
> （`REPORT.md` / `summary.json` / `defects.json` / `dumps/` / `screenshots/`）保留不改写。

## 1. 现象（round-008 原始记录，未改写）

- step17 FAIL（3 PASS / 2 FAIL / 0 UNVERIFIED）：
  - `pixel_diff:退出弹窗出现` FAIL：`MEANDIFF=1.097 < 2.0`
    （`{'meandiff': 1.097, 'maxdiff': 226, 'changedfrac': 0.0085}`），
    `screenshots/17-exit-dialog-before.png` → `screenshots/17-exit-dialog.png`。
  - `exit_dialog` FAIL：`dumps/17-dialog.xml`（41630 B）未见 `exit_cancel`/`exit_confirm`
    id 与「取消/确定」文案，dump 为首页内容。
  - 同步 PASS：`screen_not_blank`、`activity`（MainActivity）、`no_new_crash`（dropbox 0→0）。
- 与 round-007 对比：step17 由 PASS 回退为 FAIL（round-007：14 PASS / 0 FAIL，P81/F0/U4，
  `defects.json=[]`；round-008：13 PASS / 1 FAIL，P78/F2/U5，2 个 NEW_DEFECT 均在 step 17）。
- `dumps/17-dialog.xml` 复核（本诊断只读）：`focused="true"` 节点为
  `com.wintersold1er.bilitv:id/tab_item`（bounds `[449,79][541,125]`），无任何 `exit_*` id；
  `dumps/01-home.xml` 的 focused 节点为 `row_card_root`（`[54,140][486,254]`）。
  即「一次 BACK 后焦点已落顶栏 tab 行、无弹窗」——正是官方 go2Top 的落点形态，
  不是「弹窗没出来」的随机失败。

## 2. 根因：App 落地官方 BACK 两段语义，工具 step17 假设未跟进

### 2.1 App 侧（当前工作树）

- `app/src/main/java/com/wintersold1er/bilitv/MainActivity.java`：
  `decideBackAction(overlayOpen, tabRowHidden, focusInTopChrome)`：
  覆盖页 → `CLOSE_OVERLAY`；tab 行隐藏 → `RESTORE_TAB_ROW`；
  **内容区持焦（`focusInTopChrome` 为假）→ `GO_TOP`（列表回顶 + 焦点收回 tab 行）**；
  **顶栏持焦 → `EXIT`**（退出确认弹窗）。
- `isFocusInTopChrome()`：焦点在 `tabScroll`（tab 行）或 `bubbleList`（气泡行）容器内，
  对应官方 `MainFragment.f2()` 的标题栏持焦判定。
- `handleBackKeyExit()`：顶栏持焦 BACK 才创建并 `show()` `ExitConfirmDialog`
  （焦点默认「取消」安全侧；取消/BACK 仅关闭弹窗不退出）。

### 2.2 官方证据（decoded smali）

- `MainActivity.smali:3886-3940`（`dispatchKeyEvent`，`:cond_24`）：先
  `TvToastHelper.cancel()`；取 `MainFragment H`，`f2()` 为假（焦点不在顶栏）且当前
  page fragment（`IMainPagerFragment`）非空 → 调用 `go2Top()` 并 `return`（消费按键，
  不再下沉 `onBackPressed`）。
- `MainActivity.smali:8394-8425`（`onBackPressed`）：500 ms 去抖
  （`cmp-long` 对 `0x1f4`），顶栏持焦路径才进入退出确认流程。
- 官方默认焦点在内容首卡（与 round-007/008 截图及 `01-home.xml` dump 的
  `focused=row_card_root` 一致）——冷启动后焦点天然不在顶栏。

### 2.3 工具侧（缺陷所在）

- round-007 之后（官方 BACK 语义对齐落地前）`step_17` 的假设成立：冷启动后按一次
  BACK 必出退出弹窗，故 round-007 及更早 PASS 反映的是旧 App 行为，**不能作为当前期望**。
- 对齐落地后，冷启动默认焦点在内容区，第一次 BACK 只做 go2Top；旧 `step_17`
  （`run_round.py` 原 :4017-4043）仍按一次 BACK 断言弹窗，于是必然：
  pixel_diff 只剩焦点回顶的微小变化（MEANDIFF=1.097 < 2.0）+ dump 无弹窗。
- 工具收尾阶段（step 17 之后）日志「检测到残留退出弹窗——tap「取消」关闭」两次
  与此一致：第二段 BACK（收尾守卫/后续步骤的按键）已把弹窗唤起，说明弹窗链路本身
  是通的，只是 step17 的按键次数/焦点前置与官方语义脱节。

## 3. 手动探针复现（2026-12-22，emulator-5556，当前工作树 608 测试版 APK，只读+按键探针）

1. `am force-stop` + `am start -W` MainActivity → 6 s 后 dump：
   `focused=com.wintersold1er.bilitv:id/row_card_root`（内容区）。
2. 按 1 次 BACK → 2 s 后 dump：`focused=com.wintersold1er.bilitv:id/tab_item`，无 exit ids
   —— go2Top 生效（回顶 + 焦点收至顶栏），无退出弹窗。
3. 再按 1 次 BACK → dump 命中 `exit_cancel`/`exit_confirm` 与「取消/确定」文案。
4. 再按 BACK → 弹窗关闭，回 MainActivity。

探针结果与官方 smali 语义逐条吻合：**App 无回归**。

## 4. 修复（本轮仅修工具，不改 App 源码/测试）

- `tools/emulator-e2e/run_round.py` `step_17` 重写为官方两段语义：
  冷启动 + `HOME_WAIT+1` → `before` 截图 → `17-pre` dump 判起始焦点与无弹窗残留
  （残留/dump 不可用 → 三项成对 UNVERIFIED 中止，不发 BACK）；
  内容区持焦 → 首 BACK → `17-after-go2top` dump 断言 `back_go_top_official`
  （无退出弹窗 + focused 落顶栏 `tab_item`/`region_tab`/`bubble`/`bubble_server`/
  `bubble_marketing`——仅 `isFocusInTopChrome()` 的 `tabScroll`/`bubbleList` 容器内
  focusable 根；`tab_title`/`bubble_text` 为非 focusable 子 TextView，
  `follow_tab_root` 为 FollowPage 内容区左竖 tab，均不属顶栏；
  首 BACK 已弹窗或焦点未落顶栏 → FAIL，dump 不可用 → go2Top/exit_dialog 成对
  UNVERIFIED 且不盲发第二 BACK，仅保留 no_new_crash）
  → 拍 `17-go2top` 基准 → 第二 BACK（不发 OK/CENTER）走弹窗段
  （`_shot_assert` + activity + `pixel_diff` 基准 vs 弹窗 ≥2.0 + `no_new_crash` +
  `17-dialog` dump 双 id/文案 + BACK 关闭）；
  顶栏持焦 → 首 BACK 直接走弹窗段（不记 go2Top 断言）。
- `tools/emulator-e2e/README.md` 步骤表与断言判据同步为两段语义。
- 自测：`--selftest` 由 344/344 增至 357/357（新增 step17 内容区/顶栏直达/
  go2Top 未生效 FAIL/起始 dump 不可用 UNVERIFIED 共 13 条，FakeDev + 逐次亮度递增
  截图替身，断言 BACK 次数与无 OK/ENTER）。
  reviewer-7 整改后：顶栏集合修正为真实可聚焦根（补 `bubble`/`bubble_marketing`、
  删 `tab_title`/`bubble_text`/`follow_tab_root`）、`focused_rid` 跳过空 rid 的
  focused 节点、起始残留弹窗与 `17-after-go2top` dump 不可用成对 UNVERIFIED 且
  不发/不盲发 BACK；`--selftest` 增至 371/371（新增 14 条判据/分支用例，含
  bubble_marketing 直达、follow_tab_root 内容区、首 BACK 已弹窗 FAIL）。

## 5. 结论与后续

- **结论：round-008 step17 FAIL = 工具 `step_17` 断言过时，非 App 缺陷；App BACK 行为
  与官方一致。** 原 `defects.json` 中 `EMU-17-pixel-diff-` / `EMU-17-exit-dialog`
  两条记录按历史事实保留，但其根因归类应理解为工具问题。
- **待验证**：修复后的 `step_17` 尚未在真机/模拟器上跑过完整轮次；
  round-009 需用新 APK + 新工具重跑 step17（或全量轮次）确认 PASS 后方可关闭。
- 未决风险：起始焦点落在顶栏的时序态（数据/时序波动）已由顶栏直达路径覆盖；
  go2Top 落点由 `restoreTabFocus`（`MainActivity.java:1434-1453`）只对
  `tabViews`（`tab_item` 根）requestFocus，**不会落气泡行**——判据集合含全部
  顶栏可聚焦根（`bubble`/`bubble_server`/`bubble_marketing`）仅为起始焦点在
  气泡行时不误走内容区分支；若 `17-after-go2top` dump 出现新 id，round-009
  需据实据补判据。
