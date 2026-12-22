# Phase2b RETRY — round-016 (NotificationCenter + Player 903)

# Phase2b RETRY round-016 — started 2026-12-23 01:23:15 +0800
Reason: first run (phase2b-supplement.md) navigation mistakes, not app verdicts: A tvNotificationCenter was in attempt0 dump but driver searched only setting_title then scrolled it away; B preview was dismissed (player_view, no preview anchors) but driver required bottom_bar.
shell id: uid=0(root) gid=0(root) groups=0(root),1004(input),1007(log),1011(adb),1015(sdcard_rw),1028(sdcard_r),1078(ext_data_rw),1079(ext_obb_rw),3001(net_bt_admin),3002(net_bt),3003(inet),3006(net_bw_stats),3009(readproc),3011(uhid),3012(readtracefs); initial fg: mCurrentFocus=Window{4cd87a7 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity}

## A-RETRY NotificationCenter via top tvNotificationCenter (first dump, no scroll)
  crash_before: {'logcat_crash_pkg_mentions': 0, 'dropbox_entries': 82, 'dropbox_latest': '2026-12-22 16:24:53 system_app_strictmode (text, 2628 bytes)'}
  am: Starting: Intent { cmp=com.wintersold1er.bilitv/.MineActivity } | Status: ok | LaunchState: WARM | Activity: com.wintersold1er.bilitv/.MineActivity | TotalTime: 146 | WaitTime: 150 | Complete
  fg Mine: mCurrentFocus=Window{266acd2 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MineActivity}
  first dump: docs/e2e/rounds/round-016/evidence/phase2b-dumps/pb-notif-retry-0.xml err='' setting_titles=[]
    'lsCoco' id='com.wintersold1er.bilitv:id/name' bounds=[269,48][366,91] focused=false clickable=false
    '年度大会员 至 2027-04-28' id='com.wintersold1er.bilitv:id/tv_level' bounds=[269,101][575,140] focused=false clickable=false
    'UID' id='' bounds=[601,75][641,111] focused=false clickable=false
    'UID' id='com.wintersold1er.bilitv:id/tv_uid' bounds=[655,75][695,111] focused=false clickable=false
    '账号管理' id='com.wintersold1er.bilitv:id/switch_account' bounds=[152,177][361,231] focused=true clickable=true
    '隐私设置' id='com.wintersold1er.bilitv:id/privacy_settings' bounds=[390,177][600,231] focused=false clickable=true
    '通知中心' id='com.wintersold1er.bilitv:id/tvNotificationCenter' bounds=[629,177][771,231] focused=false clickable=true
    '我在看' id='com.wintersold1er.bilitv:id/history_title' bounds=[128,597][223,645] focused=false clickable=false
  tap tvNotificationCenter bounds=(629, 177, 771, 231) -> (700,204)
  fg after tap+1s: mCurrentFocus=Window{266acd2 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MineActivity}
  fg after tap+3s: mCurrentFocus=Window{266acd2 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MineActivity}
  dump: docs/e2e/rounds/round-016/evidence/phase2b-dumps/pb-notif-retry-after.xml err=''
    'lsCoco' id='com.wintersold1er.bilitv:id/name' bounds=[269,48][366,91] focused=false clickable=false
    '年度大会员 至 2027-04-28' id='com.wintersold1er.bilitv:id/tv_level' bounds=[269,101][575,140] focused=false clickable=false
    'UID' id='' bounds=[601,75][641,111] focused=false clickable=false
    'UID' id='com.wintersold1er.bilitv:id/tv_uid' bounds=[655,75][695,111] focused=false clickable=false
    '账号管理' id='com.wintersold1er.bilitv:id/switch_account' bounds=[152,177][361,231] focused=false clickable=true
    '隐私设置' id='com.wintersold1er.bilitv:id/privacy_settings' bounds=[390,177][600,231] focused=false clickable=true
    '通知中心' id='com.wintersold1er.bilitv:id/tvNotificationCenter' bounds=[629,177][771,231] focused=true clickable=true
    '我在看' id='com.wintersold1er.bilitv:id/history_title' bounds=[128,597][223,645] focused=false clickable=false
  screenshot pb-notif-retry-after: OK 43329B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb-notif-retry-after.png
  after DPAD_RIGHT(22): fg=mCurrentFocus=Window{266acd2 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MineActivity}
  dump: docs/e2e/rounds/round-016/evidence/phase2b-dumps/pb-notif-retry-tab-dpad_right.xml err=''
    '账号管理' id='com.wintersold1er.bilitv:id/switch_account' bounds=[152,0][361,7] focused=false clickable=true
    '隐私设置' id='com.wintersold1er.bilitv:id/privacy_settings' bounds=[390,0][600,7] focused=false clickable=true
    '通知中心' id='com.wintersold1er.bilitv:id/tvNotificationCenter' bounds=[629,0][771,7] focused=false clickable=true
    '我在看' id='com.wintersold1er.bilitv:id/history_title' bounds=[128,374][223,421] focused=false clickable=false
    '“有人欢喜有人忧”而你王皓叔叔最喜欢打的就是你的相持技术' id='com.wintersold1er.bilitv:id/mine_history_title' bounds=[169,606][427,636] focused=false clickable=true
    '【绝佳收音|帧享】继科国际赛场最后一舞！张继科VS上田仁 2018日公男单1/4决赛' id='com.wintersold1er.bilitv:id/mine_history_title' bounds=[439,606][697,636] focused=false clickable=true
    '你见过打削球如此费劲的马龙吗？2012匈牙利公开赛男单决赛，马龙4:3逆转朱世赫。' id='com.wintersold1er.bilitv:id/mine_history_title' bounds=[709,606][967,636] focused=false clickable=true
    'No.6 (高帧) 继科最难打的外协，七局方决胜负 2016 张继科 vs. 奥恰洛夫' id='com.wintersold1er.bilitv:id/mine_history_title' bounds=[979,606][1152,636] focused=false clickable=true
  screenshot pb-notif-retry-tab-dpad_right: OK 272400B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb-notif-retry-tab-dpad_right.png
  after DPAD_LEFT(21): fg=mCurrentFocus=Window{266acd2 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MineActivity}
  dump: docs/e2e/rounds/round-016/evidence/phase2b-dumps/pb-notif-retry-tab-dpad_left.xml err=''
    '账号管理' id='com.wintersold1er.bilitv:id/switch_account' bounds=[152,0][361,7] focused=false clickable=true
    '隐私设置' id='com.wintersold1er.bilitv:id/privacy_settings' bounds=[390,0][600,7] focused=false clickable=true
    '通知中心' id='com.wintersold1er.bilitv:id/tvNotificationCenter' bounds=[629,0][771,7] focused=false clickable=true
    '我在看' id='com.wintersold1er.bilitv:id/history_title' bounds=[128,374][223,421] focused=false clickable=false
    '“有人欢喜有人忧”而你王皓叔叔最喜欢打的就是你的相持技术' id='com.wintersold1er.bilitv:id/mine_history_title' bounds=[169,606][427,636] focused=false clickable=true
    '【绝佳收音|帧享】继科国际赛场最后一舞！张继科VS上田仁 2018日公男单1/4决赛' id='com.wintersold1er.bilitv:id/mine_history_title' bounds=[439,606][697,636] focused=false clickable=true
    '你见过打削球如此费劲的马龙吗？2012匈牙利公开赛男单决赛，马龙4:3逆转朱世赫。' id='com.wintersold1er.bilitv:id/mine_history_title' bounds=[709,606][967,636] focused=false clickable=true
    'No.6 (高帧) 继科最难打的外协，七局方决胜负 2016 张继科 vs. 奥恰洛夫' id='com.wintersold1er.bilitv:id/mine_history_title' bounds=[979,606][1152,636] focused=false clickable=true
  screenshot pb-notif-retry-tab-dpad_left: OK 273340B
  screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb-notif-retry-tab-dpad_left.png
  crash_after: {'logcat_crash_pkg_mentions': 0, 'dropbox_entries': 82, 'dropbox_latest': '2026-12-22 16:24:53 system_app_strictmode (text, 2628 bytes)'} delta logcat 0->0 dropbox 82->82
  fg after BACK: mCurrentFocus=Window{4cd87a7 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity}

## B-RETRY Player 903 (started = preview anchors gone + player_view present)
  crash_before: {'logcat_crash_pkg_mentions': 0, 'dropbox_entries': 82, 'dropbox_latest': '2026-12-22 16:24:53 system_app_strictmode (text, 2628 bytes)'}
  am: Starting: Intent { cmp=com.wintersold1er.bilitv/.MainActivity } | Status: ok | LaunchState: COLD | Activity: com.wintersold1er.bilitv/.MainActivity | TotalTime: 641 | WaitTime: 647 | Complete
  PlayerActivity reached=False fg=mCurrentFocus=Window{e7ea8 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.SearchActivity}
  RESULT B-RETRY: not started; abort
  screenshot pb903-retry-preview-fail: OK 88826B

## Return to MainActivity
  fg check: mCurrentFocus=Window{e7ea8 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.SearchActivity}
  BACK
  fg check: mCurrentFocus=Window{41d85ad u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity}
  fg final: mCurrentFocus=Window{41d85ad u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity}
  final dump: docs/e2e/rounds/round-016/evidence/phase2b-dumps/pb-retry-final-main.xml err=''
    '04:19' id='com.wintersold1er.bilitv:id/iv_marker' bounds=[174,153][241,179] focused=false clickable=false
    '松岛辉空会不会是下一个大满贯？' id='com.wintersold1er.bilitv:id/tv_title' bounds=[258,156][464,210] focused=false clickable=false
    '按【OK】键，全屏播放' id='com.wintersold1er.bilitv:id/tv_source' bounds=[271,215][478,238] focused=false clickable=false
    '05:38' id='com.wintersold1er.bilitv:id/iv_marker' bounds=[174,273][241,299] focused=false clickable=false
    'THANK YOU Smoggy' id='com.wintersold1er.bilitv:id/tv_title' bounds=[258,290][464,316] focused=false clickable=false
    'EDG电子竞技俱乐部 · 193万播放' id='com.wintersold1er.bilitv:id/tv_source' bounds=[258,321][464,343] focused=false clickable=false
    '19:42' id='com.wintersold1er.bilitv:id/iv_marker' bounds=[174,393][241,419] focused=false clickable=false
    '弹丸论破，但是真人版' id='com.wintersold1er.bilitv:id/tv_title' bounds=[258,409][464,438] focused=false clickable=false
    '哦呼w · 361万播放' id='com.wintersold1er.bilitv:id/tv_source' bounds=[258,443][464,465] focused=false clickable=false
    '01:02' id='com.wintersold1er.bilitv:id/iv_marker' bounds=[174,513][241,539] focused=false clickable=false
    '家里人？根本没有那种东西' id='com.wintersold1er.bilitv:id/tv_title' bounds=[258,516][464,570] focused=false clickable=false
    '東雪蓮Official · 29.9万播放' id='com.wintersold1er.bilitv:id/tv_source' bounds=[258,575][464,598] focused=false clickable=false
    '23:55' id='com.wintersold1er.bilitv:id/iv_marker' bounds=[174,633][241,659] focused=false clickable=false
    '风雪夜独自回黑龙江荒野据点，室内炉火正暖饱餐饮酒，听着外面大雪安静度过慢慢长夜' id='com.wintersold1er.bilitv:id/tv_title' bounds=[258,636][464,690] focused=false clickable=false
    '漠生铁铁 · 142万播放' id='com.wintersold1er.bilitv:id/tv_source' bounds=[258,695][464,718] focused=false clickable=false
    '搜索' id='com.wintersold1er.bilitv:id/bubble_text' bounds=[100,29][138,58] focused=false clickable=false
    '个人中心' id='com.wintersold1er.bilitv:id/bubble_text' bounds=[205,29][280,58] focused=false clickable=false
    '购买超大' id='com.wintersold1er.bilitv:id/bubble_text' bounds=[348,29][423,58] focused=false clickable=false
    '在追' id='com.wintersold1er.bilitv:id/tab_title' bounds=[144,81][236,121] focused=false clickable=false
    '精选' id='com.wintersold1er.bilitv:id/tab_title' bounds=[356,81][449,121] focused=false clickable=false
  screenshot pb-retry-final-main: OK 740428B
  final screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb-retry-final-main.png
  uname_count=1
  uname_value=<string name="uname">lsCoco</string>
  final crash: {'logcat_crash_pkg_mentions': 0, 'dropbox_entries': 82, 'dropbox_latest': '2026-12-22 16:24:53 system_app_strictmode (text, 2628 bytes)'}
# Phase2b RETRY finished 2026-12-23 01:23:54 +0800
