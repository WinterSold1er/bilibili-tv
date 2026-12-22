# 证据索引（evidence_index）

## 关键状态与原始通道留档

| 状态 ID | Activity | Dialog | 焦点 | 标签 | Artifacts |
|---|---|---|---|---|---|
| s0001 | MainActivity | none | row_card_root('摩托大战摸鞋哥，巴黎没有判摸鞋哥的发球？') | initial | `artifacts/s0001.top.txt`, `artifacts/s0001.window.txt`, `artifacts/s0001.activities.txt`, `artifacts/s0001.ui.xml` |
| s0055 | MainActivity | none | row_card_root('【26北京大满贯】周启豪4:2击败张禹珍，晋级四') | r2_feed_down_52 | `artifacts/s0055.top.txt`, `artifacts/s0055.window.txt`, `artifacts/s0055.activities.txt`, `artifacts/s0055.ui.xml` |
| s0056 | MainActivity | none | tab_item('推荐') | r2_back_deep_feed | `artifacts/s0056.top.txt`, `artifacts/s0056.window.txt`, `artifacts/s0056.activities.txt`, `artifacts/s0056.ui.xml` |
| s0057 | MainActivity | exit | exit_confirm('确定') | r2_back_top_tab_row | `artifacts/s0057.top.txt`, `artifacts/s0057.window.txt`, `artifacts/s0057.activities.txt`, `artifacts/s0057.ui.xml` |
| s0058 | MainActivity | none | bubble_server('购买超大') | r2_try_bubble_row | `artifacts/s0058.top.txt`, `artifacts/s0058.window.txt`, `artifacts/s0058.activities.txt`, `artifacts/s0058.ui.xml` |
| s0069 | MainActivity | none | row_card_root('提一台一年亏300W限量超跑？我居然没有丝毫悔意') | r2_channel_down_4 | `artifacts/s0069.top.txt`, `artifacts/s0069.window.txt`, `artifacts/s0069.activities.txt`, `artifacts/s0069.ui.xml` |
| s0070 | MainActivity | none | row_card_root('提一台一年亏300W限量超跑？我居然没有丝毫悔意') | r2_channel_down_5 | `artifacts/s0070.top.txt`, `artifacts/s0070.window.txt`, `artifacts/s0070.activities.txt`, `artifacts/s0070.ui.xml` |
| s0071 | MainActivity | none | row_card_root('91公里直达通麦！距离拉萨还有XXX公里？') | r2_channel_down_6 | `artifacts/s0071.top.txt`, `artifacts/s0071.window.txt`, `artifacts/s0071.activities.txt`, `artifacts/s0071.ui.xml` |
| s0072 | MainActivity | none | row_card_root('91公里直达通麦！距离拉萨还有XXX公里？') | r2_channel_down_7 | `artifacts/s0072.top.txt`, `artifacts/s0072.window.txt`, `artifacts/s0072.activities.txt`, `artifacts/s0072.ui.xml` |
| s0073 | MainActivity | none | row_card_root('请不要耗时60天乱剪动物世界') | r2_channel_down_8 | `artifacts/s0073.top.txt`, `artifacts/s0073.window.txt`, `artifacts/s0073.activities.txt`, `artifacts/s0073.ui.xml` |
| s0074 | MainActivity | none | tab_item('频道') | r2_channel_back_deep | `artifacts/s0074.top.txt`, `artifacts/s0074.window.txt`, `artifacts/s0074.activities.txt`, `artifacts/s0074.ui.xml` |
| s0080 | MainActivity | none | tab_item('在追') | tab_nav:在追 | `artifacts/s0080.top.txt`, `artifacts/s0080.window.txt`, `artifacts/s0080.activities.txt`, `artifacts/s0080.ui.xml` |
| s0086 | MainActivity | none | rec_card_root('冰菓') | r2_follow_down_5 | `artifacts/s0086.top.txt`, `artifacts/s0086.window.txt`, `artifacts/s0086.activities.txt`, `artifacts/s0086.ui.xml` |
| s0087 | MainActivity | none | row_card_root('其实蝴蝶相当有性价比') | after_cold_restore | `artifacts/s0087.top.txt`, `artifacts/s0087.window.txt`, `artifacts/s0087.activities.txt`, `artifacts/s0087.ui.xml` |

## 异常证据

- A001 FOCUS_SCROLL_RECENTER: 状态 s0069→s0070，证据 `artifacts/s0069.top.txt`, `artifacts/s0069.window.txt`, `artifacts/s0069.activities.txt`, `artifacts/s0069.ui.xml`, `artifacts/s0070.top.txt`, `artifacts/s0070.window.txt`, `artifacts/s0070.activities.txt`, `artifacts/s0070.ui.xml`
- A002 FOCUS_SCROLL_RECENTER: 状态 s0071→s0072，证据 `artifacts/s0071.top.txt`, `artifacts/s0071.window.txt`, `artifacts/s0071.activities.txt`, `artifacts/s0071.ui.xml`, `artifacts/s0072.top.txt`, `artifacts/s0072.window.txt`, `artifacts/s0072.activities.txt`, `artifacts/s0072.ui.xml`

## 发现证据

- F001 ROUND2_FEED_PAGINATION: 推荐 feed DOWN×52: stop=target_unique_reached_54 stuck=False unique_titles=54 (baseline=18) new_events=44 frame_dups=0 loa → `artifacts/s0001.top.txt`, `artifacts/s0001.window.txt`, `artifacts/s0001.activities.txt`, `artifacts/s0001.ui.xml`, `artifacts/s0055.top.txt`, `artifacts/s0055.window.txt`, `artifacts/s0055.activities.txt`, `artifacts/s0055.ui.xml`
- F002 BACK_BEHAVIOR: MainActivity / 推荐 feed（Round-2 深层滚动后） [round2_deep_scroll] BACK -> scroll_or_focus_changed (可见标题变化：before[:2]=['对数学家邓煜的3 → `artifacts/s0055.top.txt`, `artifacts/s0055.window.txt`, `artifacts/s0055.activities.txt`, `artifacts/s0055.ui.xml`, `artifacts/s0056.top.txt`, `artifacts/s0056.window.txt`, `artifacts/s0056.activities.txt`, `artifacts/s0056.ui.xml`
- F003 ROUND2_BACK_TO_TOP: 深层 feed BACK -> outcome=scroll_or_focus_changed dialog=none focus=tab_item:推荐 titles_prefix_match=5 -> PASS → `artifacts/s0055.top.txt`, `artifacts/s0055.window.txt`, `artifacts/s0055.activities.txt`, `artifacts/s0055.ui.xml`, `artifacts/s0056.top.txt`, `artifacts/s0056.window.txt`, `artifacts/s0056.activities.txt`, `artifacts/s0056.ui.xml`
- F004 ROUND2_TOP_TAB_BACK_DIALOG: 顶栏 tab BACK -> exit_dialog=True 默认焦点=exit_confirm；BACK 关闭=True 位置保持=True -> PASS → `artifacts/s0056.top.txt`, `artifacts/s0056.window.txt`, `artifacts/s0056.activities.txt`, `artifacts/s0056.ui.xml`, `artifacts/s0057.top.txt`, `artifacts/s0057.window.txt`, `artifacts/s0057.activities.txt`, `artifacts/s0057.ui.xml`, `artifacts/s0056.top.txt`, `artifacts/s0056.window.txt`, `artifacts/s0056.activities.txt`, `artifacts/s0056.ui.xml`
- F005 ROUND2_BUBBLE_BACK_DIALOG: 气泡行 BACK -> exit_dialog=True 默认焦点=exit_confirm；关闭=True 位置保持=True → `artifacts/s0058.top.txt`, `artifacts/s0058.window.txt`, `artifacts/s0058.activities.txt`, `artifacts/s0058.ui.xml`, `artifacts/s0057.top.txt`, `artifacts/s0057.window.txt`, `artifacts/s0057.activities.txt`, `artifacts/s0057.ui.xml`
- F006 BACK_BEHAVIOR: 频道页（ChannelPage，MainActivity 内 tab） [round2_deep_scroll] BACK -> scroll_or_focus_changed (可见标题变化：before[:2]=['外国美女说现在男人不 → `artifacts/s0073.top.txt`, `artifacts/s0073.window.txt`, `artifacts/s0073.activities.txt`, `artifacts/s0073.ui.xml`, `artifacts/s0074.top.txt`, `artifacts/s0074.window.txt`, `artifacts/s0074.activities.txt`, `artifacts/s0074.ui.xml`
- F007 ROUND2_CROSS_PAGE_BACK_TOP: 频道页（ChannelPage，MainActivity 内 tab） 深层 BACK -> outcome=scroll_or_focus_changed dialog=none focus=tab_item prefix_match=5 → `artifacts/s0073.top.txt`, `artifacts/s0073.window.txt`, `artifacts/s0073.activities.txt`, `artifacts/s0073.ui.xml`, `artifacts/s0074.top.txt`, `artifacts/s0074.window.txt`, `artifacts/s0074.activities.txt`, `artifacts/s0074.ui.xml`
- F008 BACK_BEHAVIOR: 在追页（FollowPage，MainActivity 内 tab） [round2_deep_scroll] BACK -> scroll_or_focus_changed (可见标题变化：before[:2]=['紫罗兰永恒花园', ' → `artifacts/s0086.top.txt`, `artifacts/s0086.window.txt`, `artifacts/s0086.activities.txt`, `artifacts/s0086.ui.xml`, `artifacts/s0080.top.txt`, `artifacts/s0080.window.txt`, `artifacts/s0080.activities.txt`, `artifacts/s0080.ui.xml`
- F009 ROUND2_CROSS_PAGE_BACK_TOP: 在追页（FollowPage，MainActivity 内 tab） 深层 BACK -> outcome=scroll_or_focus_changed dialog=none focus=tab_item prefix_match=5  → `artifacts/s0086.top.txt`, `artifacts/s0086.window.txt`, `artifacts/s0086.activities.txt`, `artifacts/s0086.ui.xml`, `artifacts/s0080.top.txt`, `artifacts/s0080.window.txt`, `artifacts/s0080.activities.txt`, `artifacts/s0080.ui.xml`
- F010 FINAL_RESTORE: 结束恢复 tvlaunch.sh --cold -> activity=MainActivity verified=True → `artifacts/s0080.top.txt`, `artifacts/s0080.window.txt`, `artifacts/s0080.activities.txt`, `artifacts/s0080.ui.xml`, `artifacts/s0087.top.txt`, `artifacts/s0087.window.txt`, `artifacts/s0087.activities.txt`, `artifacts/s0087.ui.xml`

## 文件清单

- `anomalies.jsonl`
- `anomalies.md`
- `artifacts/`（56 个文件）
- `dropbox_baseline.json`
- `dropbox_final.json`
- `evidence_index.jsonl`
- `findings.jsonl`
- `round2_cross_pages.json`
- `round2_feed_pagination.json`
- `run.log`
- `run_config.json`
- `screens`
- `scroll_traces.jsonl`
- `state_graph.jsonl`
- `states/`（87 个文件）
- `summary.json`
- `summary.md`

