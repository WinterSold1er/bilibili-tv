# 证据索引（evidence_index）

## 关键状态与原始通道留档

| 状态 ID | Activity | Dialog | 焦点 | 标签 | Artifacts |
|---|---|---|---|---|---|
| s0001 | MainActivity | none | row_card_root('听说你打球很抽象嘛，我看还是不如那位和我同姓的老') | initial | `artifacts/s0001.top.txt`, `artifacts/s0001.window.txt`, `artifacts/s0001.activities.txt`, `artifacts/s0001.ui.xml` |
| s0006 | MainActivity | none | row_card_root('听说你打球很抽象嘛，我看还是不如那位和我同姓的老') | home_to_content | `artifacts/s0006.top.txt`, `artifacts/s0006.window.txt`, `artifacts/s0006.activities.txt`, `artifacts/s0006.ui.xml` |
| s0025 | MainActivity | none | row_card_root('小时候最喜欢的模式 现在终于圆梦了') | feed_down_step17 | `artifacts/s0025.top.txt`, `artifacts/s0025.window.txt`, `artifacts/s0025.activities.txt`, `artifacts/s0025.ui.xml` |
| s0026 | MainActivity | exit | exit_confirm('确定') | back_after_scroll | `artifacts/s0026.top.txt`, `artifacts/s0026.window.txt`, `artifacts/s0026.activities.txt`, `artifacts/s0026.ui.xml` |
| s0029 | MainActivity | none | row_card_root('徐海东的直拍横打为何没人提？') | repeat_pre_down | `artifacts/s0029.top.txt`, `artifacts/s0029.window.txt`, `artifacts/s0029.activities.txt`, `artifacts/s0029.ui.xml` |
| s0030 | MainActivity | none | bubble_server('购买超大') | repeat_up_probe | `artifacts/s0030.top.txt`, `artifacts/s0030.window.txt`, `artifacts/s0030.activities.txt`, `artifacts/s0030.ui.xml` |
| s0031 | MainActivity | none | bubble_server('个人中心') | bubble_nav | `artifacts/s0031.top.txt`, `artifacts/s0031.window.txt`, `artifacts/s0031.activities.txt`, `artifacts/s0031.ui.xml` |
| s0032 | MainActivity | none | login('开通超级大会员') | open_profile_overlay | `artifacts/s0032.top.txt`, `artifacts/s0032.window.txt`, `artifacts/s0032.activities.txt`, `artifacts/s0032.ui.xml` |
| s0038 | MainActivity | none | rank_card_root('2 · 热') | overlay_RIGHT | `artifacts/s0038.top.txt`, `artifacts/s0038.window.txt`, `artifacts/s0038.activities.txt`, `artifacts/s0038.ui.xml` |
| s0039 | MainActivity | none | bubble_server('个人中心') | back_from_profile_overlay | `artifacts/s0039.top.txt`, `artifacts/s0039.window.txt`, `artifacts/s0039.activities.txt`, `artifacts/s0039.ui.xml` |
| s0041 | MainActivity | none | bubble_server('搜索') | bubble_nav | `artifacts/s0041.top.txt`, `artifacts/s0041.window.txt`, `artifacts/s0041.activities.txt`, `artifacts/s0041.ui.xml` |
| s0046 | SearchActivity | none | text_view('B') | search_traverse_6_UP | `artifacts/s0046.top.txt`, `artifacts/s0046.window.txt`, `artifacts/s0046.activities.txt`, `artifacts/s0046.ui.xml` |
| s0047 | MainActivity | none | bubble_server('搜索') | search_back_1 | `artifacts/s0047.top.txt`, `artifacts/s0047.window.txt`, `artifacts/s0047.activities.txt`, `artifacts/s0047.ui.xml` |
| s0048 | PlayerActivity | unknown | btn_preview_play('btn_preview_play') | enter_player | `artifacts/s0048.top.txt`, `artifacts/s0048.window.txt`, `artifacts/s0048.activities.txt` |
| s0050 | MainActivity | none | tab_item('在追') | tab_nav:在追 | `artifacts/s0050.top.txt`, `artifacts/s0050.window.txt`, `artifacts/s0050.activities.txt`, `artifacts/s0050.ui.xml` |
| s0056 | MainActivity | none | rec_card_root('鬼灭之刃 柱训练篇') | follow_8_UP | `artifacts/s0056.top.txt`, `artifacts/s0056.window.txt`, `artifacts/s0056.activities.txt`, `artifacts/s0056.ui.xml` |
| s0066 | MainActivity | none | tab_item('频道') | wait_loaded | `artifacts/s0066.top.txt`, `artifacts/s0066.window.txt`, `artifacts/s0066.activities.txt`, `artifacts/s0066.ui.xml` |
| s0070 | MainActivity | none | row_card_root('2026年，十大烦人词汇') | channel_to_list | `artifacts/s0070.top.txt`, `artifacts/s0070.window.txt`, `artifacts/s0070.activities.txt`, `artifacts/s0070.ui.xml` |
| s0073 | MainActivity | none | row_card_root('雨骑107公里，只为在4100米海拔吃上一顿大闸') | channel_down_step3 | `artifacts/s0073.top.txt`, `artifacts/s0073.window.txt`, `artifacts/s0073.activities.txt`, `artifacts/s0073.ui.xml` |
| s0074 | MainActivity | none | row_card_root('雨骑107公里，只为在4100米海拔吃上一顿大闸') | channel_down_step4 | `artifacts/s0074.top.txt`, `artifacts/s0074.window.txt`, `artifacts/s0074.activities.txt`, `artifacts/s0074.ui.xml` |
| s0075 | MainActivity | none | row_card_root('爆笑喜剧！一己之力拿下一群好莱坞明星，恶搞讽刺又') | channel_down_step5 | `artifacts/s0075.top.txt`, `artifacts/s0075.window.txt`, `artifacts/s0075.activities.txt`, `artifacts/s0075.ui.xml` |
| s0076 | MainActivity | none | row_card_root('爆笑喜剧！一己之力拿下一群好莱坞明星，恶搞讽刺又') | channel_down_step6 | `artifacts/s0076.top.txt`, `artifacts/s0076.window.txt`, `artifacts/s0076.activities.txt`, `artifacts/s0076.ui.xml` |
| s0077 | MainActivity | none | row_card_root('影之刃零上线第1天全店被叶师傅暴打！竟然还有记者') | channel_down_step7 | `artifacts/s0077.top.txt`, `artifacts/s0077.window.txt`, `artifacts/s0077.activities.txt`, `artifacts/s0077.ui.xml` |
| s0078 | MainActivity | none | row_card_root('影之刃零上线第1天全店被叶师傅暴打！竟然还有记者') | channel_down_step8 | `artifacts/s0078.top.txt`, `artifacts/s0078.window.txt`, `artifacts/s0078.activities.txt`, `artifacts/s0078.ui.xml` |
| s0079 | MainActivity | none | row_card_root('兔 狲 ：撸 我 一 下 试 试 ！') | channel_down_step9 | `artifacts/s0079.top.txt`, `artifacts/s0079.window.txt`, `artifacts/s0079.activities.txt`, `artifacts/s0079.ui.xml` |
| s0080 | MainActivity | none | row_card_root('兔 狲 ：撸 我 一 下 试 试 ！') | channel_down_step10 | `artifacts/s0080.top.txt`, `artifacts/s0080.window.txt`, `artifacts/s0080.activities.txt`, `artifacts/s0080.ui.xml` |
| s0081 | MainActivity | none | row_card_root('同时交分手费和复合费，能赚一百亿但亏几百亿，带英') | channel_down_step11 | `artifacts/s0081.top.txt`, `artifacts/s0081.window.txt`, `artifacts/s0081.activities.txt`, `artifacts/s0081.ui.xml` |
| s0082 | MainActivity | none | row_card_root('同时交分手费和复合费，能赚一百亿但亏几百亿，带英') | channel_down_step12 | `artifacts/s0082.top.txt`, `artifacts/s0082.window.txt`, `artifacts/s0082.activities.txt`, `artifacts/s0082.ui.xml` |
| s0083 | MainActivity | none | row_card_root('这就是传说中的熊孩子吧！') | channel_down_step13 | `artifacts/s0083.top.txt`, `artifacts/s0083.window.txt`, `artifacts/s0083.activities.txt`, `artifacts/s0083.ui.xml` |
| s0084 | MainActivity | none | row_card_root('这就是传说中的熊孩子吧！') | channel_down_step14 | `artifacts/s0084.top.txt`, `artifacts/s0084.window.txt`, `artifacts/s0084.activities.txt`, `artifacts/s0084.ui.xml` |
| s0085 | MainActivity | none | row_card_root('王皓生涯倒数第二战，佛系打卡上班，被对手高球吸短') | channel_down_step15 | `artifacts/s0085.top.txt`, `artifacts/s0085.window.txt`, `artifacts/s0085.activities.txt`, `artifacts/s0085.ui.xml` |
| s0086 | MainActivity | none | row_card_root('王皓生涯倒数第二战，佛系打卡上班，被对手高球吸短') | channel_down_step16 | `artifacts/s0086.top.txt`, `artifacts/s0086.window.txt`, `artifacts/s0086.activities.txt`, `artifacts/s0086.ui.xml` |
| s0087 | MainActivity | none | channel_chip_root('明星娱乐') | channel_left_from_list | `artifacts/s0087.top.txt`, `artifacts/s0087.window.txt`, `artifacts/s0087.activities.txt`, `artifacts/s0087.ui.xml` |
| s0088 | MainActivity | none | bubble_server('购买超大') | fast_to_top | `artifacts/s0088.top.txt`, `artifacts/s0088.window.txt`, `artifacts/s0088.activities.txt`, `artifacts/s0088.ui.xml` |
| s0089 | MainActivity | none | tab_item('频道') | fast_to_top_down | `artifacts/s0089.top.txt`, `artifacts/s0089.window.txt`, `artifacts/s0089.activities.txt`, `artifacts/s0089.ui.xml` |
| s0091 | MainActivity | none | tab_item('国创') | tab_nav:分区管理 | `artifacts/s0091.top.txt`, `artifacts/s0091.window.txt`, `artifacts/s0091.activities.txt`, `artifacts/s0091.ui.xml` |
| s0092 | MainActivity | none | tab_item('电影') | tab_nav:分区管理 | `artifacts/s0092.top.txt`, `artifacts/s0092.window.txt`, `artifacts/s0092.activities.txt`, `artifacts/s0092.ui.xml` |
| s0094 | MainActivity | none | region_tab('分区管理') | tab_nav:分区管理 | `artifacts/s0094.top.txt`, `artifacts/s0094.window.txt`, `artifacts/s0094.activities.txt`, `artifacts/s0094.ui.xml` |
| s0095 | RegionManageActivity | none | region_row('1 · 在追') | open_region_manage | `artifacts/s0095.top.txt`, `artifacts/s0095.window.txt`, `artifacts/s0095.activities.txt`, `artifacts/s0095.ui.xml` |
| s0096 | RegionManageActivity | none | region_row('2 · 精选') | region_1_DOWN | `artifacts/s0096.top.txt`, `artifacts/s0096.window.txt`, `artifacts/s0096.activities.txt`, `artifacts/s0096.ui.xml` |
| s0099 | MainActivity | none | region_tab('分区管理') | region_back_1 | `artifacts/s0099.top.txt`, `artifacts/s0099.window.txt`, `artifacts/s0099.activities.txt`, `artifacts/s0099.ui.xml` |
| s0100 | MainActivity | none | row_card_root('面对欧美选手的暴力打法，你龙叔叔教你如何破局——') | after_cold_restore | `artifacts/s0100.top.txt`, `artifacts/s0100.window.txt`, `artifacts/s0100.activities.txt`, `artifacts/s0100.ui.xml` |

## 异常证据

- A001 FOCUS_DIRECTION_REVERSAL: 状态 s0073→s0074，证据 `artifacts/s0073.top.txt`, `artifacts/s0073.window.txt`, `artifacts/s0073.activities.txt`, `artifacts/s0073.ui.xml`, `artifacts/s0074.top.txt`, `artifacts/s0074.window.txt`, `artifacts/s0074.activities.txt`, `artifacts/s0074.ui.xml`
- A002 FOCUS_DIRECTION_REVERSAL: 状态 s0075→s0076，证据 `artifacts/s0075.top.txt`, `artifacts/s0075.window.txt`, `artifacts/s0075.activities.txt`, `artifacts/s0075.ui.xml`, `artifacts/s0076.top.txt`, `artifacts/s0076.window.txt`, `artifacts/s0076.activities.txt`, `artifacts/s0076.ui.xml`
- A003 FOCUS_DIRECTION_REVERSAL: 状态 s0077→s0078，证据 `artifacts/s0077.top.txt`, `artifacts/s0077.window.txt`, `artifacts/s0077.activities.txt`, `artifacts/s0077.ui.xml`, `artifacts/s0078.top.txt`, `artifacts/s0078.window.txt`, `artifacts/s0078.activities.txt`, `artifacts/s0078.ui.xml`
- A004 FOCUS_DIRECTION_REVERSAL: 状态 s0079→s0080，证据 `artifacts/s0079.top.txt`, `artifacts/s0079.window.txt`, `artifacts/s0079.activities.txt`, `artifacts/s0079.ui.xml`, `artifacts/s0080.top.txt`, `artifacts/s0080.window.txt`, `artifacts/s0080.activities.txt`, `artifacts/s0080.ui.xml`
- A005 FOCUS_DIRECTION_REVERSAL: 状态 s0081→s0082，证据 `artifacts/s0081.top.txt`, `artifacts/s0081.window.txt`, `artifacts/s0081.activities.txt`, `artifacts/s0081.ui.xml`, `artifacts/s0082.top.txt`, `artifacts/s0082.window.txt`, `artifacts/s0082.activities.txt`, `artifacts/s0082.ui.xml`
- A006 FOCUS_DIRECTION_REVERSAL: 状态 s0083→s0084，证据 `artifacts/s0083.top.txt`, `artifacts/s0083.window.txt`, `artifacts/s0083.activities.txt`, `artifacts/s0083.ui.xml`, `artifacts/s0084.top.txt`, `artifacts/s0084.window.txt`, `artifacts/s0084.activities.txt`, `artifacts/s0084.ui.xml`
- A007 FOCUS_DIRECTION_REVERSAL: 状态 s0085→s0086，证据 `artifacts/s0085.top.txt`, `artifacts/s0085.window.txt`, `artifacts/s0085.activities.txt`, `artifacts/s0085.ui.xml`, `artifacts/s0086.top.txt`, `artifacts/s0086.window.txt`, `artifacts/s0086.activities.txt`, `artifacts/s0086.ui.xml`
- A008 FOCUS_LARGE_JUMP: 状态 s0088→s0089，证据 `artifacts/s0088.top.txt`, `artifacts/s0088.window.txt`, `artifacts/s0088.activities.txt`, `artifacts/s0088.ui.xml`, `artifacts/s0089.top.txt`, `artifacts/s0089.window.txt`, `artifacts/s0089.activities.txt`, `artifacts/s0089.ui.xml`
- A009 FOCUS_DIRECTION_REVERSAL: 状态 s0091→s0092，证据 `artifacts/s0091.top.txt`, `artifacts/s0091.window.txt`, `artifacts/s0091.activities.txt`, `artifacts/s0091.ui.xml`, `artifacts/s0092.top.txt`, `artifacts/s0092.window.txt`, `artifacts/s0092.activities.txt`, `artifacts/s0092.ui.xml`

## 发现证据

- F004 FOCUS_BOUNDARY_PROBES: 首页顶栏/气泡行/首行边界探测 9 步 → `artifacts/s0006.top.txt`, `artifacts/s0006.window.txt`, `artifacts/s0006.activities.txt`, `artifacts/s0006.ui.xml`
- F007 SCROLL_END_EVIDENCE: 推荐 feed DOWN×19: stop=focus_state_unchanged_x2 stuck=True loading_seen=False unique_titles=18 new_titles=13 duplicates=1 → `artifacts/s0006.top.txt`, `artifacts/s0006.window.txt`, `artifacts/s0006.activities.txt`, `artifacts/s0006.ui.xml`, `artifacts/s0025.top.txt`, `artifacts/s0025.window.txt`, `artifacts/s0025.activities.txt`, `artifacts/s0025.ui.xml`
- F008 BACK_BEHAVIOR: MainActivity / 推荐 feed（滚动到底后） [deep_scroll] BACK -> exit_dialog_opened (ExitConfirmDialog 弹出，默认焦点=exit_confirm('确定')（绝不能 → `artifacts/s0025.top.txt`, `artifacts/s0025.window.txt`, `artifacts/s0025.activities.txt`, `artifacts/s0025.ui.xml`, `artifacts/s0026.top.txt`, `artifacts/s0026.window.txt`, `artifacts/s0026.activities.txt`, `artifacts/s0026.ui.xml`
- F010 BACK_DIALOG_BEHAVIOR: 深层滚动 BACK 弹出退出确认弹窗（默认焦点=exit_confirm）；弹窗内 BACK 关闭后滚动位置/焦点保持 → `artifacts/s0026.top.txt`, `artifacts/s0026.window.txt`, `artifacts/s0026.activities.txt`, `artifacts/s0026.ui.xml`, `artifacts/s0025.top.txt`, `artifacts/s0025.window.txt`, `artifacts/s0025.activities.txt`, `artifacts/s0025.ui.xml`
- F017 BACK_BEHAVIOR: MainActivity 首页 [clean_home_back] BACK -> exit_dialog_opened (ExitConfirmDialog 弹出，默认焦点=exit_confirm('确定')（绝不能按 OK）) → `artifacts/s0030.top.txt`, `artifacts/s0030.window.txt`, `artifacts/s0030.activities.txt`, `artifacts/s0030.ui.xml`, `artifacts/s0026.top.txt`, `artifacts/s0026.window.txt`, `artifacts/s0026.activities.txt`, `artifacts/s0026.ui.xml`
- F020 PROFILE_OVERLAY_OPEN: 我的覆盖页打开 detected=True focus={'rid': 'login', 'label': '开通超级大会员', 'bounds': [120, 379, 469, 439], 'selected': False, 'sou → `artifacts/s0032.top.txt`, `artifacts/s0032.window.txt`, `artifacts/s0032.activities.txt`, `artifacts/s0032.ui.xml`
- F022 BACK_BEHAVIOR: 我的覆盖页（个人中心） [deep_overlay_scroll] BACK -> overlay_closed (我的覆盖页关闭，焦点=bubble_server('个人中心')) → `artifacts/s0038.top.txt`, `artifacts/s0038.window.txt`, `artifacts/s0038.activities.txt`, `artifacts/s0038.ui.xml`, `artifacts/s0039.top.txt`, `artifacts/s0039.window.txt`, `artifacts/s0039.activities.txt`, `artifacts/s0039.ui.xml`
- F023 BACK_BEHAVIOR: MainActivity（覆盖页关闭后） [clean_home_back] BACK -> exit_dialog_opened (ExitConfirmDialog 弹出，默认焦点=exit_confirm('确定')（绝不能按 OK） → `artifacts/s0039.top.txt`, `artifacts/s0039.window.txt`, `artifacts/s0039.activities.txt`, `artifacts/s0039.ui.xml`, `artifacts/s0026.top.txt`, `artifacts/s0026.window.txt`, `artifacts/s0026.activities.txt`, `artifacts/s0026.ui.xml`
- F025 BACK_BEHAVIOR: 搜索页 SearchActivity [back_step_1] BACK -> activity_changed:SearchActivity->MainActivity (activity SearchActivity -> MainA → `artifacts/s0046.top.txt`, `artifacts/s0046.window.txt`, `artifacts/s0046.activities.txt`, `artifacts/s0046.ui.xml`, `artifacts/s0047.top.txt`, `artifacts/s0047.window.txt`, `artifacts/s0047.activities.txt`, `artifacts/s0047.ui.xml`
- F026 PLAYER_ENTER: 视频卡 CENTER -> activity=PlayerActivity channel=hier → `artifacts/s0048.top.txt`, `artifacts/s0048.window.txt`, `artifacts/s0048.activities.txt`
- F027 BACK_BEHAVIOR: 播放器 PlayerActivity [first_back] BACK -> activity_changed:PlayerActivity->MainActivity (activity PlayerActivity -> MainAc → `artifacts/s0048.top.txt`, `artifacts/s0048.window.txt`, `artifacts/s0048.activities.txt`, `artifacts/s0029.top.txt`, `artifacts/s0029.window.txt`, `artifacts/s0029.activities.txt`, `artifacts/s0029.ui.xml`
- F028 FOLLOW_PAGE_OPEN: 在追页打开 tab_selected=True anchors={'follow_page_root': True, 'follow_tab_col': True, 'follow_grid': True, 'state_text': [] → `artifacts/s0050.top.txt`, `artifacts/s0050.window.txt`, `artifacts/s0050.activities.txt`, `artifacts/s0050.ui.xml`
- F030 BACK_BEHAVIOR: 在追页（FollowPage，MainActivity 内 tab） [focus_in_follow] BACK -> exit_dialog_opened (ExitConfirmDialog 弹出，默认焦点=exit_confirm( → `artifacts/s0056.top.txt`, `artifacts/s0056.window.txt`, `artifacts/s0056.activities.txt`, `artifacts/s0056.ui.xml`, `artifacts/s0026.top.txt`, `artifacts/s0026.window.txt`, `artifacts/s0026.activities.txt`, `artifacts/s0026.ui.xml`
- F031 CHANNEL_PAGE_OPEN: 频道页打开 tab_selected=True anchors={'channel_page_root': True, 'channel_chip_rv': True, 'channel_list': True} focus={'rid': → `artifacts/s0066.top.txt`, `artifacts/s0066.window.txt`, `artifacts/s0066.activities.txt`, `artifacts/s0066.ui.xml`
- F032 SCROLL_END_EVIDENCE: 频道页行卡 DOWN×16: stop=steps_exhausted stuck=False loading_seen=False unique_titles=12 new_titles=7 duplicates=11 → `artifacts/s0070.top.txt`, `artifacts/s0070.window.txt`, `artifacts/s0070.activities.txt`, `artifacts/s0070.ui.xml`, `artifacts/s0086.top.txt`, `artifacts/s0086.window.txt`, `artifacts/s0086.activities.txt`, `artifacts/s0086.ui.xml`
- F033 BACK_BEHAVIOR: 频道页（ChannelPage，MainActivity 内 tab） [deep_scroll] BACK -> exit_dialog_opened (ExitConfirmDialog 弹出，默认焦点=exit_confirm('确定 → `artifacts/s0087.top.txt`, `artifacts/s0087.window.txt`, `artifacts/s0087.activities.txt`, `artifacts/s0087.ui.xml`, `artifacts/s0026.top.txt`, `artifacts/s0026.window.txt`, `artifacts/s0026.activities.txt`, `artifacts/s0026.ui.xml`
- F034 REGION_MANAGE_OPEN: 分区管理页打开 activity=RegionManageActivity focus={'rid': 'region_row', 'label': '1 · 在追', 'bounds': [83, 15, 1838, 128], 'sel → `artifacts/s0095.top.txt`, `artifacts/s0095.window.txt`, `artifacts/s0095.activities.txt`, `artifacts/s0095.ui.xml`
- F037 BACK_BEHAVIOR: 分区管理页 RegionManageActivity [back_step_1] BACK -> activity_changed:RegionManageActivity->MainActivity (activity RegionMan → `artifacts/s0096.top.txt`, `artifacts/s0096.window.txt`, `artifacts/s0096.activities.txt`, `artifacts/s0096.ui.xml`, `artifacts/s0099.top.txt`, `artifacts/s0099.window.txt`, `artifacts/s0099.activities.txt`, `artifacts/s0099.ui.xml`
- F038 FINAL_RESTORE: 结束恢复 tvlaunch.sh --cold -> activity=MainActivity verified=True → `artifacts/s0099.top.txt`, `artifacts/s0099.window.txt`, `artifacts/s0099.activities.txt`, `artifacts/s0099.ui.xml`, `artifacts/s0100.top.txt`, `artifacts/s0100.window.txt`, `artifacts/s0100.activities.txt`, `artifacts/s0100.ui.xml`

## 文件清单

- `anomalies.jsonl`
- `anomalies.md`
- `artifacts/`（167 个文件）
- `dropbox_baseline.json`
- `dropbox_final.json`
- `evidence_index.json`
- `evidence_index.jsonl`
- `evidence_index.md`
- `findings.jsonl`
- `run.log`
- `run_config.json`
- `scroll_traces.jsonl`
- `state_graph.jsonl`
- `states/`（100 个文件）
- `summary.json`
- `summary.md`

