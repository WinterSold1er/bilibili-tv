# 异常与关键发现清单

## A. 异常（anomalies.jsonl）

### A001 FOCUS_DIRECTION_REVERSAL (suspect)

- 场景：channel_page；按键：DOWN；状态：s0073 → s0074
- 描述：DOWN moved focus opposite direction dx=0.0 dy=-182.0 (row_card_root -> row_card_root)
- 复现键序列：`UPx22 DOWN RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT DOWN LEFT RIGHT DOWN DOWN DOWN DOWN DOWN`
- 复核：复核：同一焦点项（label 相同：雨骑107公里，只为在4100米海拔吃上一顿大闸蟹！）被容器滚动重定位，并非焦点换到其它项；实际表现为列表逐行滚动时 DOWN 需先滚动居中再换下一项（频道行卡列表可见，两步/行节奏）。归类：真实观测到的滚动重定位体验，不是错误焦点跳转。
- 证据文件：`artifacts/s0073.top.txt`, `artifacts/s0073.window.txt`, `artifacts/s0073.activities.txt`, `artifacts/s0073.ui.xml`, `artifacts/s0074.top.txt`, `artifacts/s0074.window.txt`, `artifacts/s0074.activities.txt`, `artifacts/s0074.ui.xml`

### A002 FOCUS_DIRECTION_REVERSAL (suspect)

- 场景：channel_page；按键：DOWN；状态：s0075 → s0076
- 描述：DOWN moved focus opposite direction dx=0.0 dy=-182.0 (row_card_root -> row_card_root)
- 复现键序列：`UPx22 DOWN RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT DOWN LEFT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN DOWN`
- 复核：复核：同一焦点项（label 相同：爆笑喜剧！一己之力拿下一群好莱坞明星，恶搞讽刺又黑色幽默，全程高能让人笑不停！）被容器滚动重定位，并非焦点换到其它项；实际表现为列表逐行滚动时 DOWN 需先滚动居中再换下一项（频道行卡列表可见，两步/行节奏）。归类：真实观测到的滚动重定位体验，不是错误焦点跳转。
- 证据文件：`artifacts/s0075.top.txt`, `artifacts/s0075.window.txt`, `artifacts/s0075.activities.txt`, `artifacts/s0075.ui.xml`, `artifacts/s0076.top.txt`, `artifacts/s0076.window.txt`, `artifacts/s0076.activities.txt`, `artifacts/s0076.ui.xml`

### A003 FOCUS_DIRECTION_REVERSAL (suspect)

- 场景：channel_page；按键：DOWN；状态：s0077 → s0078
- 描述：DOWN moved focus opposite direction dx=0.0 dy=-182.0 (row_card_root -> row_card_root)
- 复现键序列：`UPx22 DOWN RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT DOWN LEFT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN`
- 复核：复核：同一焦点项（label 相同：影之刃零上线第1天全店被叶师傅暴打！竟然还有记者来采访？）被容器滚动重定位，并非焦点换到其它项；实际表现为列表逐行滚动时 DOWN 需先滚动居中再换下一项（频道行卡列表可见，两步/行节奏）。归类：真实观测到的滚动重定位体验，不是错误焦点跳转。
- 证据文件：`artifacts/s0077.top.txt`, `artifacts/s0077.window.txt`, `artifacts/s0077.activities.txt`, `artifacts/s0077.ui.xml`, `artifacts/s0078.top.txt`, `artifacts/s0078.window.txt`, `artifacts/s0078.activities.txt`, `artifacts/s0078.ui.xml`

### A004 FOCUS_DIRECTION_REVERSAL (suspect)

- 场景：channel_page；按键：DOWN；状态：s0079 → s0080
- 描述：DOWN moved focus opposite direction dx=0.0 dy=-182.0 (row_card_root -> row_card_root)
- 复现键序列：`UPx22 DOWN RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT DOWN LEFT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN`
- 复核：复核：同一焦点项（label 相同：兔 狲 ：撸 我 一 下 试 试 ！）被容器滚动重定位，并非焦点换到其它项；实际表现为列表逐行滚动时 DOWN 需先滚动居中再换下一项（频道行卡列表可见，两步/行节奏）。归类：真实观测到的滚动重定位体验，不是错误焦点跳转。
- 证据文件：`artifacts/s0079.top.txt`, `artifacts/s0079.window.txt`, `artifacts/s0079.activities.txt`, `artifacts/s0079.ui.xml`, `artifacts/s0080.top.txt`, `artifacts/s0080.window.txt`, `artifacts/s0080.activities.txt`, `artifacts/s0080.ui.xml`

### A005 FOCUS_DIRECTION_REVERSAL (suspect)

- 场景：channel_page；按键：DOWN；状态：s0081 → s0082
- 描述：DOWN moved focus opposite direction dx=0.0 dy=-182.0 (row_card_root -> row_card_root)
- 复现键序列：`UPx22 DOWN RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT DOWN LEFT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN`
- 复核：复核：同一焦点项（label 相同：同时交分手费和复合费，能赚一百亿但亏几百亿，带英一心向欧盟，又要大出血）被容器滚动重定位，并非焦点换到其它项；实际表现为列表逐行滚动时 DOWN 需先滚动居中再换下一项（频道行卡列表可见，两步/行节奏）。归类：真实观测到的滚动重定位体验，不是错误焦点跳转。
- 证据文件：`artifacts/s0081.top.txt`, `artifacts/s0081.window.txt`, `artifacts/s0081.activities.txt`, `artifacts/s0081.ui.xml`, `artifacts/s0082.top.txt`, `artifacts/s0082.window.txt`, `artifacts/s0082.activities.txt`, `artifacts/s0082.ui.xml`

### A006 FOCUS_DIRECTION_REVERSAL (suspect)

- 场景：channel_page；按键：DOWN；状态：s0083 → s0084
- 描述：DOWN moved focus opposite direction dx=0.0 dy=-182.0 (row_card_root -> row_card_root)
- 复现键序列：`UPx22 DOWN RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT DOWN LEFT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN`
- 复核：复核：同一焦点项（label 相同：这就是传说中的熊孩子吧！）被容器滚动重定位，并非焦点换到其它项；实际表现为列表逐行滚动时 DOWN 需先滚动居中再换下一项（频道行卡列表可见，两步/行节奏）。归类：真实观测到的滚动重定位体验，不是错误焦点跳转。
- 证据文件：`artifacts/s0083.top.txt`, `artifacts/s0083.window.txt`, `artifacts/s0083.activities.txt`, `artifacts/s0083.ui.xml`, `artifacts/s0084.top.txt`, `artifacts/s0084.window.txt`, `artifacts/s0084.activities.txt`, `artifacts/s0084.ui.xml`

### A007 FOCUS_DIRECTION_REVERSAL (suspect)

- 场景：channel_page；按键：DOWN；状态：s0085 → s0086
- 描述：DOWN moved focus opposite direction dx=0.0 dy=-182.0 (row_card_root -> row_card_root)
- 复现键序列：`UPx22 DOWN RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT DOWN LEFT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN`
- 复核：复核：同一焦点项（label 相同：王皓生涯倒数第二战，佛系打卡上班，被对手高球吸短激发斗志）被容器滚动重定位，并非焦点换到其它项；实际表现为列表逐行滚动时 DOWN 需先滚动居中再换下一项（频道行卡列表可见，两步/行节奏）。归类：真实观测到的滚动重定位体验，不是错误焦点跳转。
- 证据文件：`artifacts/s0085.top.txt`, `artifacts/s0085.window.txt`, `artifacts/s0085.activities.txt`, `artifacts/s0085.ui.xml`, `artifacts/s0086.top.txt`, `artifacts/s0086.window.txt`, `artifacts/s0086.activities.txt`, `artifacts/s0086.ui.xml`

### A008 FOCUS_LARGE_JUMP (info)

- 场景：region_manage；按键：DOWN；状态：s0088 → s0089
- 描述：DOWN moved focus 1033px vertically (bubble_server -> tab_item)
- 复现键序列：`UPx22 DOWN`
- 复核：复核：气泡行 DOWN 按 D5 语义回到当前选中 tab（'频道'），因选中 tab 位于行右侧产生水平跨度，垂直位移仅 87px；启发式对角线距离误报，非缺陷。
- 证据文件：`artifacts/s0088.top.txt`, `artifacts/s0088.window.txt`, `artifacts/s0088.activities.txt`, `artifacts/s0088.ui.xml`, `artifacts/s0089.top.txt`, `artifacts/s0089.window.txt`, `artifacts/s0089.activities.txt`, `artifacts/s0089.ui.xml`

### A009 FOCUS_DIRECTION_REVERSAL (suspect)

- 场景：region_manage；按键：RIGHT；状态：s0091 → s0092
- 描述：RIGHT moved focus opposite direction dx=-513.5 dy=0.0 (tab_item -> tab_item)
- 复现键序列：`UPx22 DOWN RIGHT RIGHT RIGHT`
- 复核：复核：tab 行横向自动滚动（focus 从 '国创' 逻辑向右移到 '电影'，行滚后屏幕 x 回移），启发式几何误报，非缺陷。
- 证据文件：`artifacts/s0091.top.txt`, `artifacts/s0091.window.txt`, `artifacts/s0091.activities.txt`, `artifacts/s0091.ui.xml`, `artifacts/s0092.top.txt`, `artifacts/s0092.window.txt`, `artifacts/s0092.activities.txt`, `artifacts/s0092.ui.xml`

## B. BACK 行为（findings: BACK_BEHAVIOR）

### F008 MainActivity / 推荐 feed（滚动到底后） / deep_scroll → `exit_dialog_opened`

- 说明：ExitConfirmDialog 弹出，默认焦点=exit_confirm('确定')（绝不能按 OK）
- 状态：s0025 → s0026
- 复现键序列：`DOWN DOWN UP UP UP LEFT LEFT RIGHT RIGHT DOWN DOWN LEFT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN BACK`

### F017 MainActivity 首页 / clean_home_back → `exit_dialog_opened`

- 说明：ExitConfirmDialog 弹出，默认焦点=exit_confirm('确定')（绝不能按 OK）
- 状态：s0030 → s0026
- 复现键序列：`UPx22 DOWN DOWN DOWN DOWN UP LEFT RIGHT UP UP DOWN MENU UPx22 DOWN LONG_CENTER DOWN UPx6 BACK`

### F022 我的覆盖页（个人中心） / deep_overlay_scroll → `overlay_closed`

- 说明：我的覆盖页关闭，焦点=bubble_server('个人中心')
- 状态：s0038 → s0039
- 复现键序列：`LEFT CENTER DOWN DOWN DOWN DOWN DOWN DOWN DOWN LEFT RIGHT BACK`

### F023 MainActivity（覆盖页关闭后） / clean_home_back → `exit_dialog_opened`

- 说明：ExitConfirmDialog 弹出，默认焦点=exit_confirm('确定')（绝不能按 OK）
- 状态：s0039 → s0026
- 复现键序列：`LEFT CENTER DOWN DOWN DOWN DOWN DOWN DOWN DOWN LEFT RIGHT BACK BACK`

### F025 搜索页 SearchActivity / back_step_1 → `activity_changed:SearchActivity->MainActivity`

- 说明：activity SearchActivity -> MainActivity
- 状态：s0046 → s0047
- 复现键序列：`LEFT CENTER DOWN DOWN UP LEFT RIGHT UP BACK`

### F027 播放器 PlayerActivity / first_back → `activity_changed:PlayerActivity->MainActivity`

- 说明：activity PlayerActivity -> MainActivity
- 状态：s0048 → s0029
- 复现键序列：`DOWN DOWN CENTER BACK`

### F030 在追页（FollowPage，MainActivity 内 tab） / focus_in_follow → `exit_dialog_opened`

- 说明：ExitConfirmDialog 弹出，默认焦点=exit_confirm('确定')（绝不能按 OK）
- 状态：s0056 → s0026
- 复现键序列：`UPx22 DOWN LEFT LEFT DOWN DOWN RIGHT RIGHT LEFT LEFT DOWN UP BACK`

### F033 频道页（ChannelPage，MainActivity 内 tab） / deep_scroll → `exit_dialog_opened`

- 说明：ExitConfirmDialog 弹出，默认焦点=exit_confirm('确定')（绝不能按 OK）
- 状态：s0087 → s0026
- 复现键序列：`UPx22 DOWN RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT DOWN LEFT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN LEFT BACK`

### F037 分区管理页 RegionManageActivity / back_step_1 → `activity_changed:RegionManageActivity->MainActivity`

- 说明：activity RegionManageActivity -> MainActivity
- 状态：s0096 → s0099
- 复现键序列：`UPx22 DOWN RIGHT RIGHT RIGHT RIGHT RIGHT CENTER DOWN DOWN DOWN UP UP LEFT RIGHT BACK`

## C. 滚动到底证据（findings: SCROLL_END_EVIDENCE）

### F007 首页推荐 feed

- steps=19 stop=focus_state_unchanged_x2 stuck=True loading_seen=False new_titles=13 duplicates=['13德国公开赛东哥大战太极宗师老萨，吴指导本来想让东哥见见世面，结果却让欧洲人见了世面。', '67宿舍校园跑没跑完，这下惨了', 'S1Mon时隔639天重返VCT！5CM两局狂轰九杀上演救世主神威', 'X教授曾说X战警能吊打整个复联，那么事实真像他说的那样吗？', '[中字]官方英文流看FPX五人切刀追杀MrFaliN+图三连追9分翻盘FUT | 上海大师赛', '“早期幼头轻取幼果子吃 是什么让果子哥现在这么强啦？ ”', '【东施效颦】那些模仿别人热歌结果Flop的欧美女歌手 笑死人了', '【戍卫合集】"甩枪+戍卫 最像外挂的一集"', '【试衣间40连杀核弹】FPS史上最伟大的地图设计！', '上海omakase卷王！？￥698/人、饭桶来都能吃撑？', '到假美国了？这不中国县城吗？探秘全美最大华人区！', '听说你打球很抽象嘛，我看还是不如那位和我同姓的老油条吧 2024 马龙VS莫雷高德', '哪些歌手离开了唱片公司，审美就像一坨答辩？#4 李荣浩&单依纯篇', '完整回放', '小时候最喜欢的模式 现在终于圆梦了', '湖南魔性男子，出门必带高音喇叭，循环播放我被脑控了，不要把我当成神经病', '藏獒:腿疼里没法 这比赛还让我打成21分的了', '邱党苦战七局惜败门科，止步男单32强']
- 复现键序列：`DOWN DOWN UP UP UP LEFT LEFT RIGHT RIGHT DOWN DOWN LEFT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN`
- 结束标题：X教授曾说X战警能吊打整个复联，那么事实真像他说的那样吗？ / 哪些歌手离开了唱片公司，审美就像一坨答辩？#4 李荣浩&单依纯篇 / 到假美国了？这不中国县城吗？探秘全美最大华人区！ / 67宿舍校园跑没跑完，这下惨了 / 小时候最喜欢的模式 现在终于圆梦了

### F032 ChannelPage

- steps=16 stop=steps_exhausted stuck=False loading_seen=False new_titles=7 duplicates=['2026年，十大烦人词汇', '兔 狲 ：撸 我 一 下 试 试 ！', '同时交分手费和复合费，能赚一百亿但亏几百亿，带英一心向欧盟，又要大出血', '外国人来上海旅游都去哪里玩？', '影之刃零上线第1天全店被叶师傅暴打！竟然还有记者来采访？', '烂穿地心！全剧透纯喷《复联5》！删掉70%的人毫无影响，拍了个什么玩意？', '爆笑喜剧！一己之力拿下一群好莱坞明星，恶搞讽刺又黑色幽默，全程高能让人笑不停！', '王皓生涯倒数第二战，佛系打卡上班，被对手高球吸短激发斗志', '这就是传说中的熊孩子吧！', '雨骑107公里，只为在4100米海拔吃上一顿大闸蟹！', '韩国小哥在中国差点误入朝鲜！这里像极了韩国，却又处处超出他的认知！']
- 复现键序列：`UPx22 DOWN RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT RIGHT DOWN LEFT RIGHT DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN DOWN`
- 结束标题：兔 狲 ：撸 我 一 下 试 试 ！ / 同时交分手费和复合费，能赚一百亿但亏几百亿，带英一心向欧盟，又要大出血 / 这就是传说中的熊孩子吧！ / 王皓生涯倒数第二战，佛系打卡上班，被对手高球吸短激发斗志 / 比赛规则很简单 不要掉下去...十个颜色 💪那是韧性的挑战💪

