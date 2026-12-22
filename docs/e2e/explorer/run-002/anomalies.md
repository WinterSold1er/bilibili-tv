# 异常与关键发现清单

## A. 异常（anomalies.jsonl）

### A001 FOCUS_SCROLL_RECENTER (suspect)

- 场景：round2_cross_pages；按键：DOWN；状态：s0069 → s0070
- 描述：DOWN kept focus on same item '提一台一年亏300W限量超跑？我居然没有丝毫悔意！' while scrolling viewport dx=0.0 dy=-182.0
- 复现键序列：`DOWN RIGHT RIGHT RIGHT RIGHT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN`
- 复核：复核：同项滚动词最近居中（真实滚动体验观测）。
- 证据文件：`artifacts/s0069.top.txt`, `artifacts/s0069.window.txt`, `artifacts/s0069.activities.txt`, `artifacts/s0069.ui.xml`, `artifacts/s0070.top.txt`, `artifacts/s0070.window.txt`, `artifacts/s0070.activities.txt`, `artifacts/s0070.ui.xml`

### A002 FOCUS_SCROLL_RECENTER (suspect)

- 场景：round2_cross_pages；按键：DOWN；状态：s0071 → s0072
- 描述：DOWN kept focus on same item '91公里直达通麦！距离拉萨还有XXX公里？' while scrolling viewport dx=0.0 dy=-182.0
- 复现键序列：`DOWN RIGHT RIGHT RIGHT RIGHT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN`
- 复核：复核：同项滚动词最近居中（真实滚动体验观测）。
- 证据文件：`artifacts/s0071.top.txt`, `artifacts/s0071.window.txt`, `artifacts/s0071.activities.txt`, `artifacts/s0071.ui.xml`, `artifacts/s0072.top.txt`, `artifacts/s0072.window.txt`, `artifacts/s0072.activities.txt`, `artifacts/s0072.ui.xml`

## B. BACK 行为（findings: BACK_BEHAVIOR）

### F002 MainActivity / 推荐 feed（Round-2 深层滚动后） / round2_deep_scroll → `scroll_or_focus_changed`

- 说明：可见标题变化：before[:2]=['对数学家邓煜的3小时访谈：你会是最后的“纯人类”菲尔兹奖得主吗？我想恐怕是的', '理论最强 油泼面 13元'] after[:2]=['摩托大战摸鞋哥，巴黎没有判摸鞋哥的发球？', '学青会半决赛轻取黄油']
- 状态：s0055 → s0056
- 复现键序列：`UPx22 DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN ...(+16)`

### F006 频道页（ChannelPage，MainActivity 内 tab） / round2_deep_scroll → `scroll_or_focus_changed`

- 说明：可见标题变化：before[:2]=['外国美女说现在男人不像男人？!【国际尬聊】', '漫威：德拉克斯总是一本正经的搞笑！'] after[:2]=['街头采访，深更半夜在黄浦江边游荡的人是干嘛的？', '【21世纪】现象级妖单']
- 状态：s0073 → s0074
- 复现键序列：`DOWN RIGHT RIGHT RIGHT RIGHT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN BACK`

### F008 在追页（FollowPage，MainActivity 内 tab） / round2_deep_scroll → `scroll_or_focus_changed`

- 说明：可见标题变化：before[:2]=['紫罗兰永恒花园', '辉夜大小姐想让我告白 剧场版'] after[:2]=['我的常看', '鬼灭之刃 柱训练篇']
- 状态：s0086 → s0080
- 复现键序列：`DOWN RIGHT RIGHT RIGHT RIGHT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN BACK LEFT LEFT LEFT LEFT LEFT LEFT LEFT DOWN DOWN DOWN DOWN DOWN DOWN BACK`

## C. 滚动到底证据（findings: SCROLL_END_EVIDENCE）

