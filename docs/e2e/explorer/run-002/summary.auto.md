# 真机模型驱动穷尽探索器 — 首轮运行报告

- 生成时间：2026-12-20T20:03:51+08:00
- 设备：`127.0.0.1:15555`（仅目标 TCL 电视；所有设备操作经 `tools/tv-e2e/tvlock.sh` 持锁）
- 被测包：`com.wintersold1er.bilitv`（最新 APK MainActivity 首页 / 登录态保留）
- 运行目录：`docs/e2e/explorer/run-002`
- 起止：2026-12-20T19:56:14+08:00 → 2026-12-20T20:03:51+08:00（耗时 456.9s）
- 停止原因：`scenarios_completed`

## 1. 工具与观测通道

- 探索器：`tools/tv-e2e/explorer/explorer.py`（`state.py` / `engine.py` / `scenarios.py` / `report.py`）
- 状态采集：`dumpsys window`（mCurrentFocus/mFocusedApp）+ `dumpsys activity activities`（mResumedActivity）+ `dumpsys activity top` View Hierarchy（解析 class/rid/flags/bounds/ScaledLayout 坐标换算/focus 标记）+ `uiautomator dump`（文本/焦点/scrollable/弹窗节点）。
- 播放器（PlayerActivity）跳过 uiautomator，仅用 View Hierarchy（规避 exoplayer Surface 失明 / 不 idle）。
- 所有设备操作由 Python 入口自动经 `tools/tv-e2e/tvlock.sh` 重执行自身，整轮持有 `/tmp/tv-device.lock`。

## 2. 状态图规模与覆盖统计

| 指标 | 数值 |
|---|---|
| 唯一状态数（签名去重） | 87 |
| 边总数 | 91 |
| 非阻断转移边 | 91 |
| 发生状态变化的边 | 91 |
| 被安全策略拒绝的 CENTER 边 | 0 |
| 实际发送按键数（含批量） | 91 |
| 预算 | actions≤300 / states≤240 / 1000s |
| 异常条目 | 2 |
| 发现/证据条目 | 10 |

### 访问过的 Activity / 窗口（状态数）

- `MainActivity`: 87

### 按键分布（含批量 key）

`DOWN`×70, `BACK`×7, `LEFT`×7, `RIGHT`×5, `UPx22`×1, `UP`×1

### 场景执行摘要

- **round2_feed_pagination**: {"scenario": "round2_feed_pagination", "stop_reason": "target_unique_reached_54", "steps_executed": 52, "loading_seen": false, "stuck_at_boundary": false, "end_sid": "s0002"}
- **round2_cross_pages**: {"scenario": "round2_cross_pages", "end_sid": "s0080"}

## 3. 异常 / 发现清单

| ID | 类型 | 级别 | 场景 | 按键 | 状态 | 说明 | 复现键序列 |
|---|---|---|---|---|---|---|---|
| A001 | FOCUS_SCROLL_RECENTER | suspect | round2_cross_pages | DOWN | s0069→s0070 | DOWN kept focus on same item '提一台一年亏300W限量超跑？我居然没有丝毫悔意！' while scrolling viewport dx=0.0 dy=-182.0 | `DOWN RIGHT RIGHT RIGHT RIGHT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN` |
| A002 | FOCUS_SCROLL_RECENTER | suspect | round2_cross_pages | DOWN | s0071→s0072 | DOWN kept focus on same item '91公里直达通麦！距离拉萨还有XXX公里？' while scrolling viewport dx=0.0 dy=-182.0 | `DOWN RIGHT RIGHT RIGHT RIGHT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN` |

### 异常复核（triage）

- **A001 FOCUS_SCROLL_RECENTER**：复核：同项滚动词最近居中（真实滚动体验观测）。
- **A002 FOCUS_SCROLL_RECENTER**：复核：同项滚动词最近居中（真实滚动体验观测）。

### 安全策略拦截记录（非异常，属安全边界生效）

- 无

## 4. 用户举例行为实证

### 4.1 视频列表滚动到底：加载更多 / 无限加载 / 加载状态 / 重复 / 卡死

- 本轮未执行滚动到底测试（场景被跳过或预算耗尽）。

### 4.2 深层滚动/各页面按 BACK 的实际行为矩阵

| 页面 | 上下文 | 结果分类 | 说明 | 前后状态 | 复现序列 |
|---|---|---|---|---|---|
| MainActivity / 推荐 feed（Round-2 深层滚动后） | round2_deep_scroll | `scroll_or_focus_changed` | 可见标题变化：before[:2]=['对数学家邓煜的3小时访谈：你会是最后的“纯人类”菲尔兹奖得主吗？我想恐怕是的', '理论最强 油泼面 13元'] after[:2]=['摩托大战摸鞋哥，巴黎没有判摸鞋哥的发球？', '学青会半决赛轻取黄油'] | s0055→s0056 | `UPx22 DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN ...(+16)` |
| 频道页（ChannelPage，MainActivity 内 tab） | round2_deep_scroll | `scroll_or_focus_changed` | 可见标题变化：before[:2]=['外国美女说现在男人不像男人？!【国际尬聊】', '漫威：德拉克斯总是一本正经的搞笑！'] after[:2]=['街头采访，深更半夜在黄浦江边游荡的人是干嘛的？', '【21世纪】现象级妖单'] | s0073→s0074 | `DOWN RIGHT RIGHT RIGHT RIGHT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN BACK` |
| 在追页（FollowPage，MainActivity 内 tab） | round2_deep_scroll | `scroll_or_focus_changed` | 可见标题变化：before[:2]=['紫罗兰永恒花园', '辉夜大小姐想让我告白 剧场版'] after[:2]=['我的常看', '鬼灭之刃 柱训练篇'] | s0086→s0080 | `DOWN RIGHT RIGHT RIGHT RIGHT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN BACK LEFT LEFT LEFT LEFT LEFT LEFT LEFT DOWN DOWN DOWN DOWN DOWN DOWN BACK` |

**行为解读**：`exit_dialog_opened` 表示 BACK 没有回到列表顶部/上层 tab，而是直接弹应用退出确认弹窗（默认焦点在“确定”，策略已禁止 OK）；`overlay_closed` 表示覆盖页内 BACK 关闭覆盖页返回内容页；`activity_changed:*` 表示页面 Activity 被 finish/跳转；具体是否回顶/保留滚动位置见 `BACK_DIALOG_BEHAVIOR`。

**本轮实证结论**：

- `scroll_or_focus_changed`（3 次）：MainActivity / 推荐 feed（Round-2 深层滚动后）[round2_deep_scroll]；频道页（ChannelPage，MainActivity 内 tab）[round2_deep_scroll]；在追页（FollowPage，MainActivity 内 tab）[round2_deep_scroll]

## 5. 各页面探索发现摘要

## 6. 安全性、恢复与崩溃检查

- 结束恢复：`tvlaunch.sh --cold`；最终前台 Activity=`MainActivity`，dialog=`none`，focus=`row_card_root('其实蝴蝶相当有性价比')`
- 恢复后是否为干净 MainActivity 首页：`True`
- CENTER 安全拦截：0 次（退出弹窗/我的覆盖页/搜索页/分区管理页/非安全目标）
- dropbox 目标包崩溃：baseline=0 条，final=0 条，新增=0 条
- 红线遵守：未退出登录、未清数据/卸载、未支付/开通、未发弹幕/评论/点赞/投币；退出弹窗/我的覆盖页/搜索页/分区管理页 CENTER 均被策略阻断。

## 7. 预算与限制

- 预算使用：actions=91/300，states=87/240，elapsed=456.8s/1000s，停止原因=`scenarios_completed`。
- View Hierarchy 无文本且看不到独立 Dialog 窗口；非播放页均以 uiautomator 文本/弹窗节点补齐；播放器仅 View Hierarchy。
- safety 策略下多数 CENTER 场景被禁止（避免账号/支付/分区持久化改动），因此状态图覆盖的是安全可执行转移集合。
- 状态签名对 `tv_time` 等易变文本脱敏；数据刷新/网络加载可能引入短时加载态状态。

## 8. 证据索引

- 状态图流：`state_graph.jsonl`（state/edge JSONL，边含 from/key/to/blocked/changed/sig）
- 状态快照：`states/<sid>.json`（完整解析节点/签名要素）
- 异常：`anomalies.jsonl` + `anomalies.md`
- 发现：`findings.jsonl`；滚动 trace：`scroll_traces.jsonl`
- 原始通道留档：`artifacts/<sid>.{top.txt,window.txt,activities.txt,ui.xml}`（关键状态/异常/证据状态）
- 证据索引：`evidence_index.md` / `evidence_index.jsonl`
- 运行日志：`run.log`；dropbox 基线/终态：`dropbox_baseline.json` / `dropbox_final.json`

