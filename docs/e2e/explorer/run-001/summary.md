# 真机模型驱动穷尽探索器 — 首轮运行报告

- 生成时间：2026-12-20T19:19:42+08:00
- 设备：`127.0.0.1:15555`（仅目标 TCL 电视；所有设备操作经 `tools/tv-e2e/tvlock.sh` 持锁）
- 被测包：`com.wintersold1er.bilitv`（最新 APK MainActivity 首页 / 登录态保留）
- 运行目录：`docs/e2e/explorer/run-001`
- 起止：2026-12-20T19:01:44+08:00 → 2026-12-20T19:14:11+08:00（耗时 746.7s）
- 停止原因：`scenarios_completed`

## 1. 工具与观测通道

- 探索器：`tools/tv-e2e/explorer/explorer.py`（`state.py` / `engine.py` / `scenarios.py` / `report.py`）
- 状态采集：`dumpsys window`（mCurrentFocus/mFocusedApp）+ `dumpsys activity activities`（mResumedActivity）+ `dumpsys activity top` View Hierarchy（解析 class/rid/flags/bounds/ScaledLayout 坐标换算/focus 标记）+ `uiautomator dump`（文本/焦点/scrollable/弹窗节点）。
- 播放器（PlayerActivity）跳过 uiautomator，仅用 View Hierarchy（规避 exoplayer Surface 失明 / 不 idle）。
- 所有设备操作由 Python 入口自动经 `tools/tv-e2e/tvlock.sh` 重执行自身，整轮持有 `/tmp/tv-device.lock`。

## 2. 状态图规模与覆盖统计

| 指标 | 数值 |
|---|---|
| 唯一状态数（签名去重） | 100 |
| 边总数 | 155 |
| 非阻断转移边 | 151 |
| 发生状态变化的边 | 135 |
| 被安全策略拒绝的 CENTER 边 | 4 |
| 实际发送按键数（含批量） | 151 |
| 预算 | actions≤230 / states≤180 / 1100s |
| 异常条目 | 9 |
| 发现/证据条目 | 38 |

### 访问过的 Activity / 窗口（状态数）

- `MainActivity`: 90
- `SearchActivity`: 5
- `RegionManageActivity`: 4
- `PlayerActivity`: 1

### 按键分布（含批量 key）

`DOWN`×70, `RIGHT`×23, `UP`×16, `LEFT`×16, `BACK`×14, `CENTER`×8, `UPx22`×5, `MENU`×1, `LONG_CENTER`×1, `UPx6`×1

### 场景执行摘要

- **bounded_model_dfs**: {"actions_used": 7, "end_sid": "s0004", "nav_failures": 2, "new_states": ["s0002", "s0003"], "scenario": "bounded_model_dfs", "stop_reason": "max_new_states(4)"}
- **channel_page**: {"end_sid": "s0087", "open_sid": "s0066", "scenario": "channel_page", "tab_selected": true}
- **follow_page**: {"end_sid": "s0056", "open_sid": "s0050", "scenario": "follow_page", "tab_selected": true}
- **home_focus_scroll**: {"end_sid": "s0025", "scenario": "home_focus_scroll"}
- **long_tail_probes**: {"scenario": "long_tail_probes"}
- **player_safe**: {"end_sid": "s0029", "scenario": "player_safe"}
- **profile_overlay**: {"center_blocked": true, "end_sid": "s0040", "open_sid": "s0032", "overlay_detected": true, "scenario": "profile_overlay"}
- **region_manage**: {"activity": "RegionManageActivity", "center_blocked": true, "end_sid": "s0099", "open_sid": "s0095", "region_tab_focused": true, "scenario": "region_manage"}
- **search_page**: {"activity": "SearchActivity", "end_sid": "s0047", "open_sid": "s0042", "scenario": "search_page"}

## 3. 异常 / 发现清单

| ID | 类型 | 级别 | 场景 | 按键 | 状态 | 说明 | 复现键序列 |
|---|---|---|---|---|---|---|---|
| A001 | FOCUS_DIRECTION_REVERSAL | suspect | channel_page | DOWN | s0073→s0074 | DOWN moved focus opposite direction dx=0.0 dy=-182.0 (row_card_root -> row_card_root) | `UPx22 DOWN RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT DOWN LEFT RIGHT DOWN DOWN DOWN DOWN DOWN` |
| A002 | FOCUS_DIRECTION_REVERSAL | suspect | channel_page | DOWN | s0075→s0076 | DOWN moved focus opposite direction dx=0.0 dy=-182.0 (row_card_root -> row_card_root) | `UPx22 DOWN RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT DOWN LEFT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN DOWN` |
| A003 | FOCUS_DIRECTION_REVERSAL | suspect | channel_page | DOWN | s0077→s0078 | DOWN moved focus opposite direction dx=0.0 dy=-182.0 (row_card_root -> row_card_root) | `UPx22 DOWN RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT DOWN LEFT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN` |
| A004 | FOCUS_DIRECTION_REVERSAL | suspect | channel_page | DOWN | s0079→s0080 | DOWN moved focus opposite direction dx=0.0 dy=-182.0 (row_card_root -> row_card_root) | `UPx22 DOWN RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT DOWN LEFT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN` |
| A005 | FOCUS_DIRECTION_REVERSAL | suspect | channel_page | DOWN | s0081→s0082 | DOWN moved focus opposite direction dx=0.0 dy=-182.0 (row_card_root -> row_card_root) | `UPx22 DOWN RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT DOWN LEFT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN` |
| A006 | FOCUS_DIRECTION_REVERSAL | suspect | channel_page | DOWN | s0083→s0084 | DOWN moved focus opposite direction dx=0.0 dy=-182.0 (row_card_root -> row_card_root) | `UPx22 DOWN RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT DOWN LEFT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN` |
| A007 | FOCUS_DIRECTION_REVERSAL | suspect | channel_page | DOWN | s0085→s0086 | DOWN moved focus opposite direction dx=0.0 dy=-182.0 (row_card_root -> row_card_root) | `UPx22 DOWN RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT DOWN LEFT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN` |
| A008 | FOCUS_LARGE_JUMP | info | region_manage | DOWN | s0088→s0089 | DOWN moved focus 1033px vertically (bubble_server -> tab_item) | `UPx22 DOWN` |
| A009 | FOCUS_DIRECTION_REVERSAL | suspect | region_manage | RIGHT | s0091→s0092 | RIGHT moved focus opposite direction dx=-513.5 dy=0.0 (tab_item -> tab_item) | `UPx22 DOWN RIGHT RIGHT RIGHT` |

### 异常复核（triage）

- **A001 FOCUS_DIRECTION_REVERSAL**：复核：同一焦点项（label 相同：雨骑107公里，只为在4100米海拔吃上一顿大闸蟹！）被容器滚动重定位，并非焦点换到其它项；实际表现为列表逐行滚动时 DOWN 需先滚动居中再换下一项（频道行卡列表可见，两步/行节奏）。归类：真实观测到的滚动重定位体验，不是错误焦点跳转。
- **A002 FOCUS_DIRECTION_REVERSAL**：复核：同一焦点项（label 相同：爆笑喜剧！一己之力拿下一群好莱坞明星，恶搞讽刺又黑色幽默，全程高能让人笑不停！）被容器滚动重定位，并非焦点换到其它项；实际表现为列表逐行滚动时 DOWN 需先滚动居中再换下一项（频道行卡列表可见，两步/行节奏）。归类：真实观测到的滚动重定位体验，不是错误焦点跳转。
- **A003 FOCUS_DIRECTION_REVERSAL**：复核：同一焦点项（label 相同：影之刃零上线第1天全店被叶师傅暴打！竟然还有记者来采访？）被容器滚动重定位，并非焦点换到其它项；实际表现为列表逐行滚动时 DOWN 需先滚动居中再换下一项（频道行卡列表可见，两步/行节奏）。归类：真实观测到的滚动重定位体验，不是错误焦点跳转。
- **A004 FOCUS_DIRECTION_REVERSAL**：复核：同一焦点项（label 相同：兔 狲 ：撸 我 一 下 试 试 ！）被容器滚动重定位，并非焦点换到其它项；实际表现为列表逐行滚动时 DOWN 需先滚动居中再换下一项（频道行卡列表可见，两步/行节奏）。归类：真实观测到的滚动重定位体验，不是错误焦点跳转。
- **A005 FOCUS_DIRECTION_REVERSAL**：复核：同一焦点项（label 相同：同时交分手费和复合费，能赚一百亿但亏几百亿，带英一心向欧盟，又要大出血）被容器滚动重定位，并非焦点换到其它项；实际表现为列表逐行滚动时 DOWN 需先滚动居中再换下一项（频道行卡列表可见，两步/行节奏）。归类：真实观测到的滚动重定位体验，不是错误焦点跳转。
- **A006 FOCUS_DIRECTION_REVERSAL**：复核：同一焦点项（label 相同：这就是传说中的熊孩子吧！）被容器滚动重定位，并非焦点换到其它项；实际表现为列表逐行滚动时 DOWN 需先滚动居中再换下一项（频道行卡列表可见，两步/行节奏）。归类：真实观测到的滚动重定位体验，不是错误焦点跳转。
- **A007 FOCUS_DIRECTION_REVERSAL**：复核：同一焦点项（label 相同：王皓生涯倒数第二战，佛系打卡上班，被对手高球吸短激发斗志）被容器滚动重定位，并非焦点换到其它项；实际表现为列表逐行滚动时 DOWN 需先滚动居中再换下一项（频道行卡列表可见，两步/行节奏）。归类：真实观测到的滚动重定位体验，不是错误焦点跳转。
- **A008 FOCUS_LARGE_JUMP**：复核：气泡行 DOWN 按 D5 语义回到当前选中 tab（'频道'），因选中 tab 位于行右侧产生水平跨度，垂直位移仅 87px；启发式对角线距离误报，非缺陷。
- **A009 FOCUS_DIRECTION_REVERSAL**：复核：tab 行横向自动滚动（focus 从 '国创' 逻辑向右移到 '电影'，行滚后屏幕 x 回移），启发式几何误报，非缺陷。

### 安全策略拦截记录（非异常，属安全边界生效）

- [F009] CENTER_BLOCKED: CENTER blocked on exit_cancel: exit confirm dialog: OK would quit app (only BACK/cancel allowed)
- [F018] CENTER_BLOCKED: CENTER blocked on exit_confirm: exit confirm dialog: OK would quit app (only BACK/cancel allowed)
- [F019] EXIT_DIALOG_CENTER_GUARD: 退出弹窗上 OK 被策略拒绝（未发送）
- [F021] CENTER_BLOCKED: CENTER blocked on rank_card_root: read-only overlay (mine_scroll) visible
- [F035] CENTER_BLOCKED: CENTER blocked on region_row: default policy: non-MainActivity center disabled (RegionManageActivity)

## 4. 用户举例行为实证

### 4.1 视频列表滚动到底：加载更多 / 无限加载 / 加载状态 / 重复 / 卡死

#### 首页推荐 feed

- 复现序列：`DOWN DOWN UP UP UP LEFT LEFT RIGHT RIGHT DOWN DOWN LEFT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN`
- 执行步数：19 / 请求 30；终止原因：`focus_state_unchanged_x2`
- 焦点在底部是否卡住（连续状态不变）：`True`
- 滚动过程是否出现加载态（state_progress / 加载中 / 缓冲）：`False`（状态：[]）
- 起始可见标题数=5；曾见唯一标题数=18；滚动期间新标题数=13
- 起始标题：听说你打球很抽象嘛，我看还是不如那位和我同姓的老油条吧 2024 马龙VS莫雷高德 / 邱党苦战七局惜败门科，止步男单32强 / 完整回放 / 【试衣间40连杀核弹】FPS史上最伟大的地图设计！
- 结束标题：X教授曾说X战警能吊打整个复联，那么事实真像他说的那样吗？ / 哪些歌手离开了唱片公司，审美就像一坨答辩？#4 李荣浩&单依纯篇 / 到假美国了？这不中国县城吗？探秘全美最大华人区！ / 67宿舍校园跑没跑完，这下惨了
- 底部 post-wait 状态：s0025, s0025
- 单帧同屏重复标题（修正口径）=0（注：原始 findings 的 duplicates_in_traces 为初版跨帧持续可见累计，非重复项；工具已修正）
- 证据状态：start=`s0006` end=`s0025`；摘要 finding=`F007`

#### ChannelPage

- 复现序列：`UPx22 DOWN RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT DOWN LEFT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN`
- 执行步数：16 / 请求 16；终止原因：`steps_exhausted`
- 焦点在底部是否卡住（连续状态不变）：`False`
- 滚动过程是否出现加载态（state_progress / 加载中 / 缓冲）：`False`（状态：[]）
- 起始可见标题数=5；曾见唯一标题数=12；滚动期间新标题数=7
- 起始标题：烂穿地心！全剧透纯喷《复联5》！删掉70%的人毫无影响，拍了个什么玩意？ / 2026年，十大烦人词汇 / 外国人来上海旅游都去哪里玩？ / 韩国小哥在中国差点误入朝鲜！这里像极了韩国，却又处处超出他的认知！
- 结束标题：兔 狲 ：撸 我 一 下 试 试 ！ / 同时交分手费和复合费，能赚一百亿但亏几百亿，带英一心向欧盟，又要大出血 / 这就是传说中的熊孩子吧！ / 王皓生涯倒数第二战，佛系打卡上班，被对手高球吸短激发斗志
- 底部 post-wait 状态：s0086, s0086
- 单帧同屏重复标题（修正口径）=0（注：原始 findings 的 duplicates_in_traces 为初版跨帧持续可见累计，非重复项；工具已修正）
- 证据状态：start=`s0070` end=`s0086`；摘要 finding=`F032`

**实证结论（按 SCROLL_END_EVIDENCE 逐条判读）**：

- **首页推荐 feed**：焦点连续状态不变触底（focus_state_unchanged_x2），全程无加载态、无新标题追加、单帧无重复标题 → **到底后未触发加载更多，不是无限列表，也未出现加载指示/重复/卡死**（最终焦点 小时候最喜欢的模式 现在终于圆梦了，边界 [81, 864, 729, 1035]）。
- **ChannelPage**：16 步内未触底（steps_exhausted），无法对「到底是否加载更多」下结论；已观测 loading_seen=False、单帧重复标题=0、新标题 7 个（焦点/滚动持续变化）。

### 4.2 深层滚动/各页面按 BACK 的实际行为矩阵

| 页面 | 上下文 | 结果分类 | 说明 | 前后状态 | 复现序列 |
|---|---|---|---|---|---|
| MainActivity / 推荐 feed（滚动到底后） | deep_scroll | `exit_dialog_opened` | ExitConfirmDialog 弹出，默认焦点=exit_confirm('确定')（绝不能按 OK） | s0025→s0026 | `DOWN DOWN UP UP UP LEFT LEFT RIGHT RIGHT DOWN DOWN LEFT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN BACK` |
| MainActivity 首页 | clean_home_back | `exit_dialog_opened` | ExitConfirmDialog 弹出，默认焦点=exit_confirm('确定')（绝不能按 OK） | s0030→s0026 | `UPx22 DOWN DOWN DOWN DOWN UP LEFT RIGHT UP UP DOWN MENU UPx22 DOWN LONG_CENTER DOWN UPx6 BACK` |
| 我的覆盖页（个人中心） | deep_overlay_scroll | `overlay_closed` | 我的覆盖页关闭，焦点=bubble_server('个人中心') | s0038→s0039 | `LEFT CENTER DOWN DOWN DOWN DOWN DOWN DOWN DOWN LEFT RIGHT BACK` |
| MainActivity（覆盖页关闭后） | clean_home_back | `exit_dialog_opened` | ExitConfirmDialog 弹出，默认焦点=exit_confirm('确定')（绝不能按 OK） | s0039→s0026 | `LEFT CENTER DOWN DOWN DOWN DOWN DOWN DOWN DOWN LEFT RIGHT BACK BACK` |
| 搜索页 SearchActivity | back_step_1 | `activity_changed:SearchActivity->MainActivity` | activity SearchActivity -> MainActivity | s0046→s0047 | `LEFT CENTER DOWN DOWN UP LEFT RIGHT UP BACK` |
| 播放器 PlayerActivity | first_back | `activity_changed:PlayerActivity->MainActivity` | activity PlayerActivity -> MainActivity | s0048→s0029 | `DOWN DOWN CENTER BACK` |
| 在追页（FollowPage，MainActivity 内 tab） | focus_in_follow | `exit_dialog_opened` | ExitConfirmDialog 弹出，默认焦点=exit_confirm('确定')（绝不能按 OK） | s0056→s0026 | `UPx22 DOWN LEFT LEFT DOWN DOWN RIGHT RIGHT LEFT LEFT DOWN UP BACK` |
| 频道页（ChannelPage，MainActivity 内 tab） | deep_scroll | `exit_dialog_opened` | ExitConfirmDialog 弹出，默认焦点=exit_confirm('确定')（绝不能按 OK） | s0087→s0026 | `UPx22 DOWN RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT DOWN LEFT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN LEFT BACK` |
| 分区管理页 RegionManageActivity | back_step_1 | `activity_changed:RegionManageActivity->MainActivity` | activity RegionManageActivity -> MainActivity | s0096→s0099 | `UPx22 DOWN RIGHT RIGHT RIGHT RIGHT RIGHT CENTER DOWN DOWN DOWN UP UP LEFT RIGHT BACK` |

**行为解读**：`exit_dialog_opened` 表示 BACK 没有回到列表顶部/上层 tab，而是直接弹应用退出确认弹窗（默认焦点在“确定”，策略已禁止 OK）；`overlay_closed` 表示覆盖页内 BACK 关闭覆盖页返回内容页；`activity_changed:*` 表示页面 Activity 被 finish/跳转；具体是否回顶/保留滚动位置见 `BACK_DIALOG_BEHAVIOR`。

**本轮实证结论**：

- `activity_changed:PlayerActivity->MainActivity`（1 次）：播放器 PlayerActivity[first_back] 单次 BACK 直接 finish 回到 MainActivity（SearchActivity / RegionManageActivity 常规态 / PlayerActivity 封面预览页均如此）。
- `activity_changed:RegionManageActivity->MainActivity`（1 次）：分区管理页 RegionManageActivity[back_step_1] 单次 BACK 直接 finish 回到 MainActivity（SearchActivity / RegionManageActivity 常规态 / PlayerActivity 封面预览页均如此）。
- `activity_changed:SearchActivity->MainActivity`（1 次）：搜索页 SearchActivity[back_step_1] 单次 BACK 直接 finish 回到 MainActivity（SearchActivity / RegionManageActivity 常规态 / PlayerActivity 封面预览页均如此）。
- `exit_dialog_opened`（5 次）：在 MainActivity 内页（推荐 feed 深层滚动 / 干净首页 / 在追 tab / 频道 tab 深层滚动 / 覆盖页关闭后）按 BACK，**不回到顶部、不退回上层 tab、不滚回原焦点**，而是直接弹退出确认弹窗（默认焦点 exit_confirm=确定）；弹窗内 BACK 关闭后焦点与滚动位置保持原样（见上节验证 position_preserved=True）。
- `overlay_closed`（1 次）：我的覆盖页内（滚动后）按 BACK 关闭覆盖页，返回 MainActivity 内容页并把焦点还给顶栏「个人中心」气泡。

#### 退出弹窗关闭后的位置保持验证

- 弹窗默认焦点：`exit_confirm`（`确定`）；CENTER 被拒绝：`True`（exit confirm dialog: OK would quit app (only BACK/cancel allowed)）
- 弹窗内 LEFT/RIGHT 切换后焦点：LEFT→exit_confirm，RIGHT→exit_cancel
- BACK 关闭弹窗后，深层滚动焦点/可见标题与滚前是否一致：`True`（关闭后焦点=row_card_root）

## 5. 各页面探索发现摘要

### FOCUS_BOUNDARY_PROBES（1 条）

- [F004] UP→tab_item；UP→bubble_server；UP→bubble_server(no-change)；LEFT→bubble_server；LEFT→bubble_server；RIGHT→bubble_server；RIGHT→bubble_server；DOWN→tab_item；DOWN→row_card_root（证据：artifacts/s0006.top.txt, artifacts/s0006.window.txt, artifacts/s0006.activities.txt, artifacts/s0006.ui.xml）

### BOUNDARY_CONSUMED（2 条）

- [F005] 单列行卡 LEFT -> 焦点保持
- [F006] 单列行卡 RIGHT -> 焦点保持

### PROFILE_OVERLAY_OPEN（1 条）

- [F020] 我的覆盖页打开 detected=True focus={'rid': 'login', 'label': '开通超级大会员', 'bounds': [120, 379, 469, 439], 'selected': False, 'source': 'ui'}（证据：artifacts/s0032.top.txt, artifacts/s0032.window.txt, artifacts/s0032.activities.txt, artifacts/s0032.ui.xml）

### SEARCH_FOCUS_TRAVERSAL（1 条）

- [F024] DOWN→text_view；DOWN→text_view；UP→text_view；LEFT→text_view；RIGHT→text_view；UP→text_view

### FOLLOW_PAGE_OPEN（1 条）

- [F028] 在追页打开 tab_selected=True anchors={'follow_page_root': True, 'follow_tab_col': True, 'follow_grid': True, 'state_text': []}（证据：artifacts/s0050.top.txt, artifacts/s0050.window.txt, artifacts/s0050.activities.txt, artifacts/s0050.ui.xml）

### FOLLOW_FOCUS_TRAVERSAL（1 条）

- [F029] DOWN→follow_entry_root；DOWN→rec_card_root；RIGHT→rec_card_root；RIGHT→rec_card_root；LEFT→rec_card_root；LEFT→rec_card_root；DOWN→rec_card_root；UP→rec_card_root

### CHANNEL_PAGE_OPEN（1 条）

- [F031] 频道页打开 tab_selected=True anchors={'channel_page_root': True, 'channel_chip_rv': True, 'channel_list': True} focus={'rid': 'tab_item', 'label': '频道', 'bounds': [1517, 118, 1656, 188], 'selected': True, 'source': 'ui'}（证据：artifacts/s0066.top.txt, artifacts/s0066.window.txt, artifacts/s0066.activities.txt, artifacts/s0066.ui.xml）

### REGION_MANAGE_OPEN（1 条）

- [F034] 分区管理页打开 activity=RegionManageActivity focus={'rid': 'region_row', 'label': '1 · 在追', 'bounds': [83, 15, 1838, 128], 'selected': False, 'source': 'ui'}（证据：artifacts/s0095.top.txt, artifacts/s0095.window.txt, artifacts/s0095.activities.txt, artifacts/s0095.ui.xml）

### REGION_FOCUS_TRAVERSAL（1 条）

- [F036] DOWN→region_row；DOWN→region_row；DOWN→region_row；UP→region_row；UP→region_row；LEFT→region_row；RIGHT→region_row

### PLAYER_ENTER（1 条）

- [F026] 视频卡 CENTER -> activity=PlayerActivity channel=hier（证据：artifacts/s0048.top.txt, artifacts/s0048.window.txt, artifacts/s0048.activities.txt）

### MENU_KEY_PROBE（1 条）

- [F014] MENU 键在首页 feed 上无可见状态变化

### LONG_PRESS_OK（1 条）

- [F015] 长按 OK 于 tab 行：状态变化

### SHORT_KEY_COMBO（3 条）

- [F011] steps=DOWN→row_card_root；DOWN→row_card_root；UP→row_card_root
- [F012] steps=LEFT→row_card_root(no-change)；RIGHT→row_card_root(no-change)
- [F013] steps=UP→row_card_root；UP→tab_item；DOWN→row_card_root

### REPEAT_KEY_PROBE（1 条）

- [F016] 重复 UP×6 -> bubble_server

### MODEL_EXPLORE_SUMMARY（1 条）

- [F003] bounded model exploration finished

### NAVIGATION_FAILED（2 条）

- [F001] cannot return to s0003 to test LEFT
- [F002] cannot return to s0003 to test RIGHT

## 6. 安全性、恢复与崩溃检查

- 结束恢复：`tvlaunch.sh --cold`；最终前台 Activity=`MainActivity`，dialog=`none`，focus=`row_card_root('面对欧美选手的暴力打法，你龙叔叔教你如何破局——')`
- 恢复后是否为干净 MainActivity 首页：`True`
- CENTER 安全拦截：4 次（退出弹窗/我的覆盖页/搜索页/分区管理页/非安全目标）
- dropbox 目标包崩溃：baseline=0 条，final=0 条，新增=0 条
- 红线遵守：未退出登录、未清数据/卸载、未支付/开通、未发弹幕/评论/点赞/投币；退出弹窗/我的覆盖页/搜索页/分区管理页 CENTER 均被策略阻断。

## 7. 预算与限制

- 预算使用：actions=151/230，states=100/180，elapsed=746.7s/1100s，停止原因=`scenarios_completed`。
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

