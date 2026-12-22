# Phase2b RETRY2 — round-016 (NotificationCenter DPAD + Player 903)

# Phase2b RETRY2 round-016 — started 2026-12-23 01:24:21 +0800
A: DPAD navigation (tap only focused tvNotificationCenter in retry1). B: 8s HOME_DATA_WAIT + focused gate (retry1 CENTER hit Search bubble).
shell id: uid=0(root) gid=0(root) groups=0(root),1004(input),1007(log),1011(adb),1015(sdcard_rw),1028(sdcard_r),1078(ext_data_rw),1079(ext_obb_rw),3001(net_bt_admin),3002(net_bt),3003(inet),3006(net_bw_stats),3009(readproc),3011(uhid),3012(readtracefs); initial fg: mCurrentFocus=Window{41d85ad u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity}

## A2 NotificationCenter via DPAD RIGHT x2 + CENTER
  crash_before: {'logcat_crash_pkg_mentions': 0, 'dropbox_entries': 82, 'dropbox_latest': '2026-12-22 16:24:53 system_app_strictmode (text, 2628 bytes)'}
  am: Starting: Intent { cmp=com.wintersold1er.bilitv/.MineActivity } | Status: ok | LaunchState: WARM | Activity: com.wintersold1er.bilitv/.MineActivity | TotalTime: 276 | WaitTime: 279 | Complete
  fg Mine: mCurrentFocus=Window{d9361b6 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MineActivity}
  init dump: docs/e2e/rounds/round-016/evidence/phase2b-dumps/pb-notif2-init.xml err='' focused=[('', 'com.wintersold1er.bilitv:id/scroll_view', '[64,0][1216,648]')]
    'lsCoco' id='com.wintersold1er.bilitv:id/name' bounds=[269,48][366,91] focused=false clickable=false
    '年度大会员 至 2027-04-28' id='com.wintersold1er.bilitv:id/tv_level' bounds=[269,101][575,140] focused=false clickable=false
    'UID' id='' bounds=[601,75][641,111] focused=false clickable=false
    'UID' id='com.wintersold1er.bilitv:id/tv_uid' bounds=[655,75][695,111] focused=false clickable=false
    '账号管理' id='com.wintersold1er.bilitv:id/switch_account' bounds=[152,177][361,231] focused=false clickable=true
    '隐私设置' id='com.wintersold1er.bilitv:id/privacy_settings' bounds=[390,177][600,231] focused=false clickable=true
    '通知中心' id='com.wintersold1er.bilitv:id/tvNotificationCenter' bounds=[629,177][771,231] focused=false clickable=true
    '我在看' id='com.wintersold1er.bilitv:id/history_title' bounds=[128,597][223,645] focused=false clickable=false
  after RIGHT x2: focused=[('', 'com.wintersold1er.bilitv:id/mine_history_root', '[853,479][1123,636]')] dump=docs/e2e/rounds/round-016/evidence/phase2b-dumps/pb-notif2-focused.xml err=''
    '账号管理' id='com.wintersold1er.bilitv:id/switch_account' bounds=[152,0][361,7] focused=false clickable=true
    '隐私设置' id='com.wintersold1er.bilitv:id/privacy_settings' bounds=[390,0][600,7] focused=false clickable=true
    '通知中心' id='com.wintersold1er.bilitv:id/tvNotificationCenter' bounds=[629,0][771,7] focused=false clickable=true
    '我在看' id='com.wintersold1er.bilitv:id/history_title' bounds=[128,374][223,421] focused=false clickable=false
    '【绝佳收音|帧享】继科国际赛场最后一舞！张继科VS上田仁 2018日公男单1/4决赛' id='com.wintersold1er.bilitv:id/mine_history_title' bounds=[128,606][313,636] focused=false clickable=true
    '你见过打削球如此费劲的马龙吗？2012匈牙利公开赛男单决赛，马龙4:3逆转朱世赫。' id='com.wintersold1er.bilitv:id/mine_history_title' bounds=[324,606][583,636] focused=false clickable=true
    'No.6 (高帧) 继科最难打的外协，七局方决胜负 2016 张继科 vs. 奥恰洛夫' id='com.wintersold1er.bilitv:id/mine_history_title' bounds=[594,606][853,636] focused=false clickable=true
    '王皓：继科，看看我这中远台对拉猛不' id='com.wintersold1er.bilitv:id/mine_history_title' bounds=[864,606][1123,636] focused=false clickable=true
    '【绝佳收音|帧享】林高远VS樊振东 2024澳门乒乓球世界杯男单1/4决赛' id='com.wintersold1er.bilitv:id/mine_history_title' bounds=[1134,606][1152,636] focused=false clickable=true
  fg after CENTER+3s: mCurrentFocus=Window{b173f38 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.PlayerActivity}
  dump: docs/e2e/rounds/round-016/evidence/phase2b-dumps/pb-notif2-after.xml err=''
    '王皓：继科，看看我这中远台对拉猛不' id='com.wintersold1er.bilitv:id/tv_preview_title' bounds=[60,470][640,510] focused=false clickable=false
    '-' id='com.wintersold1er.bilitv:id/tv_preview_desc' bounds=[60,520][640,546] focused=false clickable=false
    'UP: 梦启Mengqi' id='com.wintersold1er.bilitv:id/tv_preview_up' bounds=[60,556][194,585] focused=false clickable=false
    '播放' id='com.wintersold1er.bilitv:id/btn_preview_play' bounds=[60,605][208,645] focused=true clickable=true
  screenshot pb-notif2-after: OK 701533B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb-notif2-after.png
  RESULT A2: NotificationCenterActivity NOT reached; fg=mCurrentFocus=Window{b173f38 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.PlayerActivity}
  crash_after: {'logcat_crash_pkg_mentions': 0, 'dropbox_entries': 82, 'dropbox_latest': '2026-12-22 16:24:53 system_app_strictmode (text, 2628 bytes)'} delta logcat 0->0 dropbox 82->82
  fg after BACK cleanup: mCurrentFocus=Window{41d85ad u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity}

## B2 Player 903 (8s wait + focused gate)
  crash_before: {'logcat_crash_pkg_mentions': 0, 'dropbox_entries': 82, 'dropbox_latest': '2026-12-22 16:24:53 system_app_strictmode (text, 2628 bytes)'}
  am: Starting: Intent { cmp=com.wintersold1er.bilitv/.MainActivity } | Status: ok | LaunchState: COLD | Activity: com.wintersold1er.bilitv/.MainActivity | TotalTime: 591 | WaitTime: 593 | Complete
  fg after 8s: mCurrentFocus=Window{5fa59e4 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity}
  home dump: docs/e2e/rounds/round-016/evidence/phase2b-dumps/pb9032-home-focused.xml err='' focused=[('', 'com.wintersold1er.bilitv:id/row_card_root', '[54,140][486,254]')]
    '04:57' id='com.wintersold1er.bilitv:id/iv_marker' bounds=[174,153][241,179] focused=false clickable=false
    '马龙即将走上巅峰，臻至化境。老萨也即使末期生涯，仍在不断征战！两位技术全面选手交锋颇为精彩！' id='com.wintersold1er.bilitv:id/tv_title' bounds=[258,156][464,210] focused=false clickable=false
    '按【OK】键，全屏播放' id='com.wintersold1er.bilitv:id/tv_source' bounds=[271,215][478,238] focused=false clickable=false
    '00:48' id='com.wintersold1er.bilitv:id/iv_marker' bounds=[174,273][241,299] focused=false clickable=false
    '奶芙解释叫nephh的原因是因为一个朋友！自己的英文名是Marcus！【nephh】' id='com.wintersold1er.bilitv:id/tv_title' bounds=[258,276][464,330] focused=false clickable=false
    '雪山上的香蕉树 · 4.5万播放' id='com.wintersold1er.bilitv:id/tv_source' bounds=[258,335][464,358] focused=false clickable=false
    '04:15' id='com.wintersold1er.bilitv:id/iv_marker' bounds=[174,393][241,419] focused=false clickable=false
    '【西城男孩】My Love 中英字幕（MV 真4K 星光修复2.6 HDCD音轨 Hi-Res重制）' id='com.wintersold1er.bilitv:id/tv_title' bounds=[258,396][464,450] focused=false clickable=false
    'david_-young · 626播放' id='com.wintersold1er.bilitv:id/tv_source' bounds=[258,455][464,478] focused=false clickable=false
    '01:34' id='com.wintersold1er.bilitv:id/iv_marker' bounds=[174,513][241,539] focused=false clickable=false
    'boboka不吃魔棒莲花，森哥：X哥评价一下？XXS：想秀别人装高手，你得有那个能力好吧' id='com.wintersold1er.bilitv:id/tv_title' bounds=[258,516][464,570] focused=false clickable=false
    '新天下会外宣 · 3.5万播放' id='com.wintersold1er.bilitv:id/tv_source' bounds=[258,575][464,598] focused=false clickable=false
    '03:36' id='com.wintersold1er.bilitv:id/iv_marker' bounds=[174,633][241,659] focused=false clickable=false
    '【泥面人】夜店魅力时刻【CUT】' id='com.wintersold1er.bilitv:id/tv_title' bounds=[258,636][464,690] focused=false clickable=false
    '黒黒噠煋 · 2.0万播放' id='com.wintersold1er.bilitv:id/tv_source' bounds=[258,695][464,718] focused=false clickable=false
    '搜索' id='com.wintersold1er.bilitv:id/bubble_text' bounds=[100,29][138,58] focused=false clickable=false
    '个人中心' id='com.wintersold1er.bilitv:id/bubble_text' bounds=[205,29][280,58] focused=false clickable=false
    '购买超大' id='com.wintersold1er.bilitv:id/bubble_text' bounds=[348,29][423,58] focused=false clickable=false
    '在追' id='com.wintersold1er.bilitv:id/tab_title' bounds=[144,81][236,121] focused=false clickable=false
    '精选' id='com.wintersold1er.bilitv:id/tab_title' bounds=[356,81][449,121] focused=false clickable=false
    '推荐' id='com.wintersold1er.bilitv:id/tab_title' bounds=[449,81][541,121] focused=false clickable=false
    '影视' id='com.wintersold1er.bilitv:id/tab_title' bounds=[541,81][634,121] focused=false clickable=false
    '动画' id='com.wintersold1er.bilitv:id/tab_title' bounds=[634,81][726,121] focused=false clickable=false
    'TV专享' id='com.wintersold1er.bilitv:id/tab_title' bounds=[726,81][853,121] focused=false clickable=false
    '蓝色星球3' id='com.wintersold1er.bilitv:id/tab_title' bounds=[853,81][1013,121] focused=false clickable=false
    '频道' id='com.wintersold1er.bilitv:id/tab_title' bounds=[1013,81][1105,121] focused=false clickable=false
    '番剧' id='com.wintersold1er.bilitv:id/tab_title' bounds=[1105,81][1198,121] focused=false clickable=false
    '国创' id='com.wintersold1er.bilitv:id/tab_title' bounds=[1198,81][1280,121] focused=false clickable=false
    '17:24' id='com.wintersold1er.bilitv:id/tv_time' bounds=[1045,24][1081,46] focused=false clickable=false
    'BiliTV · 学习项目' id='com.wintersold1er.bilitv:id/tv_publish_no' bounds=[1139,50][1220,64] focused=false clickable=false
  PlayerActivity reached=True fg=mCurrentFocus=Window{b200e28 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.PlayerActivity}
  preview-check: docs/e2e/rounds/round-016/evidence/phase2b-dumps/pb9032-preview-check.xml err=''
    '马龙即将走上巅峰，臻至化境。老萨也即使末期生涯，仍在不断征战！两位技术全面选手交锋颇为精彩！' id='com.wintersold1er.bilitv:id/tv_preview_title' bounds=[60,471][640,546] focused=false clickable=false
    'UP: 景象甚璟' id='com.wintersold1er.bilitv:id/tv_preview_up' bounds=[60,556][169,585] focused=false clickable=false
    '播放' id='com.wintersold1er.bilitv:id/btn_preview_play' bounds=[60,605][208,645] focused=true clickable=true
  tap btn_preview_play bounds=(60, 605, 208, 645) -> (134,625)
  started wait1: player_view present, preview gone
  menu: docs/e2e/rounds/round-016/evidence/phase2b-dumps/pb9032-menu.xml err=''
    '开启' id='com.wintersold1er.bilitv:id/tv_menu_dm_label' bounds=[113,554][150,583] focused=false clickable=false
    '点赞' id='com.wintersold1er.bilitv:id/tv_menu_like_label' bounds=[225,554][263,583] focused=false clickable=false
    '不感兴趣' id='com.wintersold1er.bilitv:id/tv_menu_disliked_label' bounds=[338,554][413,583] focused=false clickable=false
    '收藏' id='com.wintersold1er.bilitv:id/tv_menu_fav_label' bounds=[488,554][525,583] focused=false clickable=false
    '投币' id='com.wintersold1er.bilitv:id/tv_menu_coin_label' bounds=[600,554][638,583] focused=false clickable=false
    '分享' id='' bounds=[713,554][750,583] focused=false clickable=false
    '下一集' id='' bounds=[88,621][144,650] focused=false clickable=false
    '720P 高清' id='com.wintersold1er.bilitv:id/tv_menu_quality_label' bounds=[219,621][303,650] focused=false clickable=false
    '倍速 1.25x' id='com.wintersold1er.bilitv:id/tv_menu_speed_label' bounds=[378,621][463,650] focused=false clickable=false
    '设置' id='' bounds=[564,621][601,650] focused=false clickable=false
    '00:06' id='com.wintersold1er.bilitv:id/tv_time_current' bounds=[1096,623][1151,649] focused=false clickable=false
    '/04:56' id='com.wintersold1er.bilitv:id/tv_time_total' bounds=[1156,623][1220,649] focused=false clickable=false
    '选集' id='com.wintersold1er.bilitv:id/tv_tab_episodes' bounds=[48,686][85,715] focused=false clickable=false
    '系列' id='com.wintersold1er.bilitv:id/tv_tab_series' bounds=[124,688][161,716] focused=false clickable=false
    '花絮' id='com.wintersold1er.bilitv:id/tv_tab_extras' bounds=[200,689][238,718] focused=false clickable=false
    '按' id='' bounds=[584,675][603,704] focused=false clickable=false
    '键选集' id='' bounds=[639,675][695,704] focused=false clickable=false
    '马龙即将走上巅峰，臻至化境。老萨也即使末期生涯，仍在不断征战！两位技术全面选手交锋颇为精彩！' id='com.wintersold1er.bilitv:id/tv_player_title' bounds=[48,29][628,66] focused=false clickable=false
    '1人正在看' id='com.wintersold1er.bilitv:id/tv_player_online' bounds=[48,66][133,95] focused=false clickable=false
    '景象甚璟' id='com.wintersold1er.bilitv:id/tv_player_up' bounds=[146,66][221,95] focused=false clickable=false
  tap btn_menu_settings bounds=(510, 613, 629, 660) -> (569,636)
  panel-main: docs/e2e/rounds/round-016/evidence/phase2b-dumps/pb9032-panel-main.xml err=''
    '开启' id='com.wintersold1er.bilitv:id/tv_menu_dm_label' bounds=[113,554][150,583] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '点赞' id='com.wintersold1er.bilitv:id/tv_menu_like_label' bounds=[225,554][263,583] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '不感兴趣' id='com.wintersold1er.bilitv:id/tv_menu_disliked_label' bounds=[338,554][413,583] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '收藏' id='com.wintersold1er.bilitv:id/tv_menu_fav_label' bounds=[488,554][525,583] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '投币' id='com.wintersold1er.bilitv:id/tv_menu_coin_label' bounds=[600,554][638,583] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '分享' id='' bounds=[713,554][750,583] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '下一集' id='' bounds=[88,621][144,650] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '720P 高清' id='com.wintersold1er.bilitv:id/tv_menu_quality_label' bounds=[219,621][303,650] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '倍速 1.25x' id='com.wintersold1er.bilitv:id/tv_menu_speed_label' bounds=[378,621][463,650] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '设置' id='' bounds=[564,621][601,650] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '00:06' id='com.wintersold1er.bilitv:id/tv_time_current' bounds=[1096,623][1151,649] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '/04:56' id='com.wintersold1er.bilitv:id/tv_time_total' bounds=[1156,623][1220,649] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '选集' id='com.wintersold1er.bilitv:id/tv_tab_episodes' bounds=[48,686][85,715] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '系列' id='com.wintersold1er.bilitv:id/tv_tab_series' bounds=[124,688][161,716] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '花絮' id='com.wintersold1er.bilitv:id/tv_tab_extras' bounds=[200,689][238,718] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '按' id='' bounds=[584,675][603,704] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '键选集' id='' bounds=[639,675][695,704] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '马龙即将走上巅峰，臻至化境。老萨也即使末期生涯，仍在不断征战！两位技术全面选手交锋颇为精彩！' id='com.wintersold1er.bilitv:id/tv_player_title' bounds=[48,29][628,66] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '1人正在看' id='com.wintersold1er.bilitv:id/tv_player_online' bounds=[48,66][133,95] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '景象甚璟' id='com.wintersold1er.bilitv:id/tv_player_up' bounds=[146,66][221,95] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '设置' id='' bounds=[885,50][930,88] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '播放方式' id='' bounds=[905,108][975,135] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '单集播放' id='' bounds=[975,108][1170,135] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '弹幕设置' id='' bounds=[905,175][975,203] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '线路' id='' bounds=[905,243][940,270] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '主线路' id='' bounds=[940,243][1170,270] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '全屏长按【OK】效果' id='' bounds=[905,310][1069,338] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '二倍速' id='' bounds=[1069,310][1170,338] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
    '更多' id='' bounds=[905,378][940,405] focused=false clickable=false
  screenshot pb9032-panel-main: OK 325987B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-panel-main.png
  DPAD_DOWN x4 -> expect 更多 row4
  dump: docs/e2e/rounds/round-016/evidence/phase2b-dumps/pb9032-panel-more-selected.xml err=''
    '开启' id='com.wintersold1er.bilitv:id/tv_menu_dm_label' bounds=[113,554][150,583] focused=false clickable=false
    '点赞' id='com.wintersold1er.bilitv:id/tv_menu_like_label' bounds=[225,554][263,583] focused=false clickable=false
    '不感兴趣' id='com.wintersold1er.bilitv:id/tv_menu_disliked_label' bounds=[338,554][413,583] focused=false clickable=false
    '收藏' id='com.wintersold1er.bilitv:id/tv_menu_fav_label' bounds=[488,554][525,583] focused=false clickable=false
    '投币' id='com.wintersold1er.bilitv:id/tv_menu_coin_label' bounds=[600,554][638,583] focused=false clickable=false
    '分享' id='' bounds=[713,554][750,583] focused=false clickable=false
    '下一集' id='' bounds=[88,621][144,650] focused=false clickable=false
    '720P 高清' id='com.wintersold1er.bilitv:id/tv_menu_quality_label' bounds=[219,621][303,650] focused=false clickable=false
    '倍速 1.25x' id='com.wintersold1er.bilitv:id/tv_menu_speed_label' bounds=[378,621][463,650] focused=false clickable=false
    '设置' id='' bounds=[564,621][601,650] focused=false clickable=false
    '00:06' id='com.wintersold1er.bilitv:id/tv_time_current' bounds=[1096,623][1151,649] focused=false clickable=false
    '/04:56' id='com.wintersold1er.bilitv:id/tv_time_total' bounds=[1156,623][1220,649] focused=false clickable=false
    '选集' id='com.wintersold1er.bilitv:id/tv_tab_episodes' bounds=[48,686][85,715] focused=false clickable=false
    '系列' id='com.wintersold1er.bilitv:id/tv_tab_series' bounds=[124,688][161,716] focused=false clickable=false
    '花絮' id='com.wintersold1er.bilitv:id/tv_tab_extras' bounds=[200,689][238,718] focused=false clickable=false
    '按' id='' bounds=[584,675][603,704] focused=false clickable=false
    '键选集' id='' bounds=[639,675][695,704] focused=false clickable=false
    '马龙即将走上巅峰，臻至化境。老萨也即使末期生涯，仍在不断征战！两位技术全面选手交锋颇为精彩！' id='com.wintersold1er.bilitv:id/tv_player_title' bounds=[48,29][628,66] focused=false clickable=false
    '1人正在看' id='com.wintersold1er.bilitv:id/tv_player_online' bounds=[48,66][133,95] focused=false clickable=false
    '景象甚璟' id='com.wintersold1er.bilitv:id/tv_player_up' bounds=[146,66][221,95] focused=false clickable=false
    '设置' id='' bounds=[885,50][930,88] focused=false clickable=false
    '播放方式' id='' bounds=[905,108][975,135] focused=false clickable=false
    '单集播放' id='' bounds=[975,108][1170,135] focused=false clickable=false
    '弹幕设置' id='' bounds=[905,175][975,203] focused=false clickable=false
    '线路' id='' bounds=[905,243][940,270] focused=false clickable=false
    '主线路' id='' bounds=[940,243][1170,270] focused=false clickable=false
    '全屏长按【OK】效果' id='' bounds=[905,310][1069,338] focused=false clickable=false
    '二倍速' id='' bounds=[1069,310][1170,338] focused=false clickable=false
    '更多' id='' bounds=[905,378][940,405] focused=false clickable=false
  more-panel: docs/e2e/rounds/round-016/evidence/phase2b-dumps/pb9032-more-panel.xml err=''
    '开启' id='com.wintersold1er.bilitv:id/tv_menu_dm_label' bounds=[113,554][150,583] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '点赞' id='com.wintersold1er.bilitv:id/tv_menu_like_label' bounds=[225,554][263,583] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '不感兴趣' id='com.wintersold1er.bilitv:id/tv_menu_disliked_label' bounds=[338,554][413,583] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '收藏' id='com.wintersold1er.bilitv:id/tv_menu_fav_label' bounds=[488,554][525,583] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '投币' id='com.wintersold1er.bilitv:id/tv_menu_coin_label' bounds=[600,554][638,583] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '分享' id='' bounds=[713,554][750,583] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '下一集' id='' bounds=[88,621][144,650] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '720P 高清' id='com.wintersold1er.bilitv:id/tv_menu_quality_label' bounds=[219,621][303,650] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '倍速 1.25x' id='com.wintersold1er.bilitv:id/tv_menu_speed_label' bounds=[378,621][463,650] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '设置' id='' bounds=[564,621][601,650] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '00:06' id='com.wintersold1er.bilitv:id/tv_time_current' bounds=[1096,623][1151,649] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '/04:56' id='com.wintersold1er.bilitv:id/tv_time_total' bounds=[1156,623][1220,649] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '选集' id='com.wintersold1er.bilitv:id/tv_tab_episodes' bounds=[48,686][85,715] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '系列' id='com.wintersold1er.bilitv:id/tv_tab_series' bounds=[124,688][161,716] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '花絮' id='com.wintersold1er.bilitv:id/tv_tab_extras' bounds=[200,689][238,718] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '按' id='' bounds=[584,675][603,704] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '键选集' id='' bounds=[639,675][695,704] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '马龙即将走上巅峰，臻至化境。老萨也即使末期生涯，仍在不断征战！两位技术全面选手交锋颇为精彩！' id='com.wintersold1er.bilitv:id/tv_player_title' bounds=[48,29][628,66] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '1人正在看' id='com.wintersold1er.bilitv:id/tv_player_online' bounds=[48,66][133,95] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '景象甚璟' id='com.wintersold1er.bilitv:id/tv_player_up' bounds=[146,66][221,95] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '设置' id='' bounds=[885,50][930,88] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '播放方式' id='' bounds=[905,108][975,135] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '单集播放' id='' bounds=[975,108][1170,135] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '弹幕设置' id='' bounds=[905,175][975,203] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '线路' id='' bounds=[905,243][940,270] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '主线路' id='' bounds=[940,243][1170,270] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '全屏长按【OK】效果' id='' bounds=[905,310][1069,338] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '二倍速' id='' bounds=[1069,310][1170,338] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
    '更多' id='' bounds=[905,378][940,405] focused=false clickable=false
  screenshot pb9032-more-panel: OK 326494B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb9032-more-panel.png
  RESULT B2: '问题反馈' missing; abort
  crash_after: {'logcat_crash_pkg_mentions': 0, 'dropbox_entries': 87, 'dropbox_latest': '2026-12-22 17:25:16 SYSTEM_TOMBSTONE_PROTO_WITH_HEADERS (compressed data, 54579 bytes)'} delta logcat 0->0 dropbox 82->87

## Return to MainActivity
  fg check: mCurrentFocus=Window{b200e28 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.PlayerActivity}
  BACK
  fg check: mCurrentFocus=Window{5fa59e4 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity}
  fg final: mCurrentFocus=Window{5fa59e4 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity}
  final dump: docs/e2e/rounds/round-016/evidence/phase2b-dumps/pb2-final-main.xml err=''
    '04:57' id='com.wintersold1er.bilitv:id/iv_marker' bounds=[174,153][241,179] focused=false clickable=false
    '马龙即将走上巅峰，臻至化境。老萨也即使末期生涯，仍在不断征战！两位技术全面选手交锋颇为精彩！' id='com.wintersold1er.bilitv:id/tv_title' bounds=[258,156][464,210] focused=false clickable=false
    '按【OK】键，全屏播放' id='com.wintersold1er.bilitv:id/tv_source' bounds=[271,215][478,238] focused=false clickable=false
    '00:48' id='com.wintersold1er.bilitv:id/iv_marker' bounds=[174,273][241,299] focused=false clickable=false
    '奶芙解释叫nephh的原因是因为一个朋友！自己的英文名是Marcus！【nephh】' id='com.wintersold1er.bilitv:id/tv_title' bounds=[258,276][464,330] focused=false clickable=false
    '雪山上的香蕉树 · 4.5万播放' id='com.wintersold1er.bilitv:id/tv_source' bounds=[258,335][464,358] focused=false clickable=false
    '04:15' id='com.wintersold1er.bilitv:id/iv_marker' bounds=[174,393][241,419] focused=false clickable=false
    '【西城男孩】My Love 中英字幕（MV 真4K 星光修复2.6 HDCD音轨 Hi-Res重制）' id='com.wintersold1er.bilitv:id/tv_title' bounds=[258,396][464,450] focused=false clickable=false
    'david_-young · 626播放' id='com.wintersold1er.bilitv:id/tv_source' bounds=[258,455][464,478] focused=false clickable=false
    '01:34' id='com.wintersold1er.bilitv:id/iv_marker' bounds=[174,513][241,539] focused=false clickable=false
    'boboka不吃魔棒莲花，森哥：X哥评价一下？XXS：想秀别人装高手，你得有那个能力好吧' id='com.wintersold1er.bilitv:id/tv_title' bounds=[258,516][464,570] focused=false clickable=false
    '新天下会外宣 · 3.5万播放' id='com.wintersold1er.bilitv:id/tv_source' bounds=[258,575][464,598] focused=false clickable=false
    '03:36' id='com.wintersold1er.bilitv:id/iv_marker' bounds=[174,633][241,659] focused=false clickable=false
    '【泥面人】夜店魅力时刻【CUT】' id='com.wintersold1er.bilitv:id/tv_title' bounds=[258,636][464,690] focused=false clickable=false
    '黒黒噠煋 · 2.0万播放' id='com.wintersold1er.bilitv:id/tv_source' bounds=[258,695][464,718] focused=false clickable=false
    '搜索' id='com.wintersold1er.bilitv:id/bubble_text' bounds=[100,29][138,58] focused=false clickable=false
    '个人中心' id='com.wintersold1er.bilitv:id/bubble_text' bounds=[205,29][280,58] focused=false clickable=false
    '购买超大' id='com.wintersold1er.bilitv:id/bubble_text' bounds=[348,29][423,58] focused=false clickable=false
    '在追' id='com.wintersold1er.bilitv:id/tab_title' bounds=[144,81][236,121] focused=false clickable=false
    '精选' id='com.wintersold1er.bilitv:id/tab_title' bounds=[356,81][449,121] focused=false clickable=false
  screenshot pb2-final-main: OK 707023B
  final screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb2-final-main.png
  uname_count=1
  uname_value=<string name="uname">lsCoco</string>
  final crash: {'logcat_crash_pkg_mentions': 0, 'dropbox_entries': 87, 'dropbox_latest': '2026-12-22 17:25:16 SYSTEM_TOMBSTONE_PROTO_WITH_HEADERS (compressed data, 54579 bytes)'}
# Phase2b RETRY2 finished 2026-12-23 01:25:39 +0800
