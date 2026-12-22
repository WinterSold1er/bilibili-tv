# Phase2b supplement — round-016 (NotificationCenter code14 + Player 903 问题反馈)

# Phase2b supplement round-016 — started 2026-12-23 01:21:25 +0800
NOTE: runs only after full 19-step E2E (exit 1, step00 network_reachability FAIL) finished; device lock free. No source/test/tool changes.
adb: ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556; shell id: uid=0(root) gid=0(root) groups=0(root),1004(input),1007(log),1011(adb),1015(sdcard_rw),1028(sdcard_r),1078(ext_data_rw),1079(ext_obb_rw),3001(net_bt_admin),3002(net_bt),3003(inet),3006(net_bw_stats),3009(readproc),3011(uhid),3012(readtracefs)
initial fg: mCurrentFocus=Window{9cc6870 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity}
Label source: MinePageLogic.fallbackTitle(14)='通知中心', LABEL_TO_CODE notification_center=14; strings_notification: notification_title='通知中心', tabs '系统通知'/'预约提醒', empty '暂无通知', failed '加载失败，请重试', retry '重试'.
903 source: PlayerSettingsPanel MORE_ROW_IDS=[906,902,903,908,911], labels player_more_feedback='问题反馈'; main rows 0..4 with 更多=4; PlayerActivity.openHelpFeedback() pauseForFeedback() then startActivityForResult(HelpFeedbackActivity, REQ_FEEDBACK).

## A. NotificationCenter (Mine code14, fallback label '通知中心' / label notification_center)
[2026-12-23 01:21:25 +0800] start MineActivity
  am: Starting: Intent { cmp=com.wintersold1er.bilitv/.MineActivity } | Status: ok | LaunchState: WARM | Activity: com.wintersold1er.bilitv/.MineActivity | TotalTime: 245 | WaitTime: 249 | Complete
  fg after Mine start: mCurrentFocus=Window{378956 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MineActivity}
  crash_before: {'logcat_crash_pkg_mentions': 0, 'dropbox_entries': 82, 'dropbox_latest': '2026-12-22 16:24:53 system_app_strictmode (text, 2628 bytes)'}
  grid find '通知中心' attempt 0: dump=docs/e2e/rounds/round-016/evidence/phase2b-dumps/pb-notif-find-0.xml err='' setting_titles=[] hit=False
  grid find '通知中心' attempt 1: dump=docs/e2e/rounds/round-016/evidence/phase2b-dumps/pb-notif-find-1.xml err='' setting_titles=[] hit=False
  grid find '通知中心' attempt 2: dump=docs/e2e/rounds/round-016/evidence/phase2b-dumps/pb-notif-find-2.xml err='' setting_titles=['设置', '切换模式', '帮助与反馈', '版本升级', '关于', '网络诊断'] hit=False
  grid find '通知中心' attempt 3: dump=docs/e2e/rounds/round-016/evidence/phase2b-dumps/pb-notif-find-3.xml err='' setting_titles=['设置', '切换模式', '帮助与反馈', '版本升级', '关于', '网络诊断', '播放器实验室', '权限信息', '播放器检测', '项目指引'] hit=False
  grid find '通知中心' attempt 4: dump=docs/e2e/rounds/round-016/evidence/phase2b-dumps/pb-notif-find-4.xml err='' setting_titles=['设置', '切换模式', '帮助与反馈', '版本升级', '关于', '网络诊断', '播放器实验室', '权限信息', '播放器检测', '项目指引'] hit=False
  grid find '通知中心' attempt 5: dump=docs/e2e/rounds/round-016/evidence/phase2b-dumps/pb-notif-find-5.xml err='' setting_titles=['设置', '切换模式', '帮助与反馈', '版本升级', '关于', '网络诊断', '播放器实验室', '权限信息', '播放器检测', '项目指引'] hit=False
  grid find '通知中心' attempt 6: dump=docs/e2e/rounds/round-016/evidence/phase2b-dumps/pb-notif-find-6.xml err='' setting_titles=['设置', '切换模式', '帮助与反馈', '版本升级', '关于', '网络诊断', '播放器实验室', '权限信息', '播放器检测', '项目指引'] hit=False
  grid '通知中心' NOT FOUND after 6 scrolls; fallback to top tvNotificationCenter button (MineActivity account header)
  fallback dump: docs/e2e/rounds/round-016/evidence/phase2b-dumps/pb-notif-top-fallback.xml err=''
    '【绝佳收音|帧享】继科国际赛场最后一舞！张继科VS上田仁 2018日公男单1/4决赛' id='com.wintersold1er.bilitv:id/mine_history_title' bounds=[169,161][427,190] focused=false clickable=true
    '你见过打削球如此费劲的马龙吗？2012匈牙利公开赛男单决赛，马龙4:3逆转朱世赫。' id='com.wintersold1er.bilitv:id/mine_history_title' bounds=[439,161][697,190] focused=false clickable=true
    'No.6 (高帧) 继科最难打的外协，七局方决胜负 2016 张继科 vs. 奥恰洛夫' id='com.wintersold1er.bilitv:id/mine_history_title' bounds=[709,161][967,190] focused=false clickable=true
    '王皓：继科，看看我这中远台对拉猛不' id='com.wintersold1er.bilitv:id/mine_history_title' bounds=[979,161][1152,190] focused=false clickable=true
    '常用功能' id='com.wintersold1er.bilitv:id/settings_title' bounds=[128,225][254,272] focused=false clickable=false
    '设置' id='com.wintersold1er.bilitv:id/setting_title' bounds=[187,345][238,384] focused=false clickable=true
    '切换模式' id='com.wintersold1er.bilitv:id/setting_title' bounds=[332,345][435,384] focused=false clickable=true
    '帮助与反馈' id='com.wintersold1er.bilitv:id/setting_title' bounds=[488,345][618,384] focused=false clickable=true
    '版本升级' id='com.wintersold1er.bilitv:id/setting_title' bounds=[673,345][776,384] focused=false clickable=true
    '关于' id='com.wintersold1er.bilitv:id/setting_title' bounds=[870,345][921,384] focused=false clickable=true
    '网络诊断' id='com.wintersold1er.bilitv:id/setting_title' bounds=[1014,345][1117,384] focused=false clickable=true
    '播放器实验室' id='com.wintersold1er.bilitv:id/setting_title' bounds=[135,492][290,530] focused=false clickable=true
    '权限信息' id='com.wintersold1er.bilitv:id/setting_title' bounds=[332,492][435,530] focused=false clickable=true
    '播放器检测' id='com.wintersold1er.bilitv:id/setting_title' bounds=[488,492][618,530] focused=false clickable=true
    '项目指引' id='com.wintersold1er.bilitv:id/setting_title' bounds=[673,492][776,530] focused=false clickable=true
  RESULT notification: tvNotificationCenter also NOT FOUND; no tap issued
  screenshot pb-notif-notfound: OK 273427B

## B. Player 903 问题反馈 (VOD settings panel -> 更多 -> 问题反馈)
  crash_before: {'logcat_crash_pkg_mentions': 0, 'dropbox_entries': 82, 'dropbox_latest': '2026-12-22 16:24:53 system_app_strictmode (text, 2628 bytes)'}
[2026-12-23 01:21:53 +0800] force-stop + cold start MainActivity (E2E cold-start style)
  am: Starting: Intent { cmp=com.wintersold1er.bilitv/.MainActivity } | Status: ok | LaunchState: COLD | Activity: com.wintersold1er.bilitv/.MainActivity | TotalTime: 746 | WaitTime: 748 | Complete
  fg Main: mCurrentFocus=Window{4cd87a7 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity}
  PlayerActivity reached=True fg=mCurrentFocus=Window{4a6b367 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.PlayerActivity}
  preview-check dump: docs/e2e/rounds/round-016/evidence/phase2b-dumps/pb903-preview-check.xml err=''
    '“有人欢喜有人忧”而你王皓叔叔最喜欢打的就是你的相持技术' id='com.wintersold1er.bilitv:id/tv_preview_title' bounds=[60,471][640,546] focused=false clickable=false
    'UP: 罡风运动说' id='com.wintersold1er.bilitv:id/tv_preview_up' bounds=[60,556][188,585] focused=false clickable=false
    '播放' id='com.wintersold1er.bilitv:id/btn_preview_play' bounds=[60,605][208,645] focused=true clickable=true
  preview anchors present; tap btn_preview_play center (step14 pattern)
  tap btn_preview_play bounds=(60, 605, 208, 645) -> (134,625)
  preview NOT confirmed dismissed after 10s poll
  RESULT 903: preview start unconfirmed; no blind menu keys
  screenshot pb903-preview-fail: OK 42161B

## Return to MainActivity
  fg check: mCurrentFocus=Window{4a6b367 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.PlayerActivity}
  BACK
  fg check: mCurrentFocus=Window{4a6b367 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.PlayerActivity}
  BACK
  fg check: mCurrentFocus=Window{4cd87a7 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity}
  fg final: mCurrentFocus=Window{4cd87a7 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity}
  final dump: docs/e2e/rounds/round-016/evidence/phase2b-dumps/pb-final-main.xml err=''
    '01:47' id='com.wintersold1er.bilitv:id/iv_marker' bounds=[174,153][241,179] focused=false clickable=false
    '“有人欢喜有人忧”而你王皓叔叔最喜欢打的就是你的相持技术' id='com.wintersold1er.bilitv:id/tv_title' bounds=[258,156][464,210] focused=false clickable=false
    '按【OK】键，全屏播放' id='com.wintersold1er.bilitv:id/tv_source' bounds=[271,215][478,238] focused=false clickable=false
    '02:45' id='com.wintersold1er.bilitv:id/iv_marker' bounds=[174,273][241,299] focused=false clickable=false
    '【无畏契约/valorant】掠影3.0/掠夺印象3.0 蝴蝶刀全炫彩实机演示' id='com.wintersold1er.bilitv:id/tv_title' bounds=[258,276][464,330] focused=false clickable=false
    '葉无归 · 1192播放' id='com.wintersold1er.bilitv:id/tv_source' bounds=[258,335][464,358] focused=false clickable=false
    '17:12' id='com.wintersold1er.bilitv:id/iv_marker' bounds=[174,393][241,419] focused=false clickable=false
    '【席琳回归驻唱3个八度音域】Celine Dion 席琳迪翁 Live in Paris 2026 VocalRange & Analysis C#3-C6' id='com.wintersold1er.bilitv:id/tv_title' bounds=[258,396][464,450] focused=false clickable=false
    'BelineneyForever · 848播放' id='com.wintersold1er.bilitv:id/tv_source' bounds=[258,455][464,478] focused=false clickable=false
    '17:54' id='com.wintersold1er.bilitv:id/iv_marker' bounds=[174,513][241,539] focused=false clickable=false
    '《复联5》无剧透点评！哈哈！' id='com.wintersold1er.bilitv:id/tv_title' bounds=[258,516][464,570] focused=false clickable=false
    'BuriedAlien · 317万播放' id='com.wintersold1er.bilitv:id/tv_source' bounds=[258,575][464,598] focused=false clickable=false
    '00:22' id='com.wintersold1er.bilitv:id/iv_marker' bounds=[174,633][241,659] focused=false clickable=false
    '《Patient Zero》Spotify全球日榜推移-Taylor Swift' id='com.wintersold1er.bilitv:id/tv_title' bounds=[258,636][464,690] focused=false clickable=false
    '只会心疼大郎 · 3971播放' id='com.wintersold1er.bilitv:id/tv_source' bounds=[258,695][464,718] focused=false clickable=false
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
  screenshot pb-final-main: OK 857357B
  final screenshot: docs/e2e/rounds/round-016/evidence/phase2b-shots/pb-final-main.png
  uname_count=1
  uname_value=lsCoco
  final crash_counts: {'logcat_crash_pkg_mentions': 0, 'dropbox_entries': 82, 'dropbox_latest': '2026-12-22 16:24:53 system_app_strictmode (text, 2628 bytes)'}
# Phase2b supplement finished 2026-12-23 01:22:41 +0800
