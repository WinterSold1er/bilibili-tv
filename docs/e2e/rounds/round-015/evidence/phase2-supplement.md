# Phase2 supplement — round-015 (MineActivity code 5/11/7/15)

# Phase2 supplement round-015 — started 2026-12-23 00:23:57 +0800
NOTE: first driver run (00:18:25-00:23:41, /tmp/round015/phase2-console.log) had a dump() gate bug ('SUCCESS' string never appears; AOSP prints 'UI hierchary dumped to:') so no dumps were pulled and no taps issued. Driver fixed and this run is the real supplement; E2E round-015 itself was unaffected (exit 0, 17 PASS).
adb: ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556; shell id: uid=0(root) gid=0(root) groups=0(root),1004(input),1007(log),1011(adb),1015(sdcard_rw),1028(sdcard_r),1078(ext_data_rw),1079(ext_obb_rw),3001(net_bt_admin),3002(net_bt),3003(inet),3006(net_bw_stats),3009(readproc),3011(uhid),3012(readtracefs)
initial fg: mCurrentFocus=Window{92e270e u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MineActivity}
Label mapping (MinePageLogic.fallbackTitle / LABEL_TO_CODE, verified in source + round-015 dumps/04-mine-bottom.xml):
  code5 net_diagnosis -> '网络诊断'; code11 help_feedback -> '帮助与反馈'; code7 permission_info -> '权限信息' (task text said 协议&隐私保护 — actual fallback/server title is 权限信息); code15 proj_guide -> '项目指引' (task text said 扫码投屏 — actual is 项目指引)

## code=5 网络诊断 (expect .NetDiagnosisActivity)
[2026-12-23 00:23:57 +0800] start MineActivity
  am: Starting: Intent { cmp=com.wintersold1er.bilitv/.MineActivity } | Status: ok | LaunchState: WARM | Activity: com.wintersold1er.bilitv/.MineActivity | TotalTime: 66 | WaitTime: 70 | Complete
  fg after Mine start: mCurrentFocus=Window{8b997b6 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MineActivity}
  crash_before: {'logcat_crash_pkg_mentions': 0, 'dropbox_entries': 80, 'dropbox_latest': '2026-12-22 14:55:13 SYSTEM_TOMBSTONE_PROTO_WITH_HEADERS (compressed data, 54282 bytes)'}
  find '网络诊断' attempt 0: dump=docs/e2e/rounds/round-015/evidence/phase2-dumps/p2-find-网络诊断-0.xml titles=[]
  find '网络诊断' attempt 1: dump=docs/e2e/rounds/round-015/evidence/phase2-dumps/p2-find-网络诊断-1.xml titles=['设置', '切换模式', '帮助与反馈', '版本升级', '关于', '网络诊断', '播放器实验室', '权限信息', '播放器检测', '项目指引']
  found '网络诊断' at [1014,345][1117,384]
  tap target text='网络诊断' parent_id=com.wintersold1er.bilitv:id/setting_item_root bounds=[981,297][1150,432] -> center=(981, 297, 1150, 432)
  fg after tap+1s: mCurrentFocus=Window{3a434e3 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.NetDiagnosisActivity}
  fg after tap+3s: mCurrentFocus=Window{3a434e3 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.NetDiagnosisActivity}
  dump: docs/e2e/rounds/round-015/evidence/phase2-dumps/p2-5-网络诊断-after.xml err=''
    '网络诊断' id='' bounds=[575,150][705,199]
    'TV设备' id='' bounds=[353,311][435,349]
    '正常' id='com.wintersold1er.bilitv:id/diagnosis_tv_status' bounds=[369,368][419,405]
    '···' id='com.wintersold1er.bilitv:id/ellipsis_tv' bounds=[465,340][484,375]
    '路由器' id='' bounds=[514,311][589,349]
    '正常' id='com.wintersold1er.bilitv:id/diagnosis_route_status' bounds=[526,368][576,405]
    '···' id='com.wintersold1er.bilitv:id/ellipsis_route' bounds=[619,340][638,375]
    'Internet' id='' bounds=[668,313][755,348]
    '正常' id='com.wintersold1er.bilitv:id/diagnosis_net_status' bounds=[686,366][736,404]
    '···' id='com.wintersold1er.bilitv:id/ellipsis_net' bounds=[785,340][804,375]
    '服务器' id='' bounds=[843,311][918,349]
    '检测中…' id='com.wintersold1er.bilitv:id/diagnosis_server_status' bounds=[834,368][928,405]
    '正在检测网络状态...' id='com.wintersold1er.bilitv:id/check_result' bounds=[529,518][751,555]
  extra wait 5s ...
  fg after extra wait: mCurrentFocus=Window{3a434e3 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.NetDiagnosisActivity}
  late dump: docs/e2e/rounds/round-015/evidence/phase2-dumps/p2-5-网络诊断-late.xml err=''
    '网络诊断' id='' bounds=[575,150][705,199]
    'TV设备' id='' bounds=[361,311][444,349]
    '正常' id='com.wintersold1er.bilitv:id/diagnosis_tv_status' bounds=[378,368][428,405]
    '···' id='com.wintersold1er.bilitv:id/ellipsis_tv' bounds=[474,340][493,375]
    '路由器' id='' bounds=[523,311][598,349]
    '正常' id='com.wintersold1er.bilitv:id/diagnosis_route_status' bounds=[535,368][585,405]
    '···' id='com.wintersold1er.bilitv:id/ellipsis_route' bounds=[628,340][646,375]
    'Internet' id='' bounds=[676,313][764,348]
    '正常' id='com.wintersold1er.bilitv:id/diagnosis_net_status' bounds=[695,366][745,404]
    '···' id='com.wintersold1er.bilitv:id/ellipsis_net' bounds=[794,340][813,375]
    '服务器' id='' bounds=[843,311][918,349]
    '正常' id='com.wintersold1er.bilitv:id/diagnosis_server_status' bounds=[855,368][905,405]
    '网络一切正常哦~' id='com.wintersold1er.bilitv:id/check_result' bounds=[544,518][736,555]
  screenshot p2-5-网络诊断: OK 26476B
  screenshot: docs/e2e/rounds/round-015/evidence/phase2-shots/p2-5-网络诊断.png
  crash_after: {'logcat_crash_pkg_mentions': 0, 'dropbox_entries': 80, 'dropbox_latest': '2026-12-22 14:55:13 SYSTEM_TOMBSTONE_PROTO_WITH_HEADERS (compressed data, 54282 bytes)'}
  crash delta: logcat_pkg 0->0, dropbox_entries 80->80
  BACK
  fg after BACK: mCurrentFocus=Window{8b997b6 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MineActivity}

## code=11 帮助与反馈 (expect .HelpFeedbackActivity)
[2026-12-23 00:24:22 +0800] start MineActivity
  am: Starting: Intent { cmp=com.wintersold1er.bilitv/.MineActivity } | Status: ok | LaunchState: WARM | Activity: com.wintersold1er.bilitv/.MineActivity | TotalTime: 57 | WaitTime: 61 | Complete
  fg after Mine start: mCurrentFocus=Window{af611ea u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MineActivity}
  crash_before: {'logcat_crash_pkg_mentions': 0, 'dropbox_entries': 80, 'dropbox_latest': '2026-12-22 14:55:13 SYSTEM_TOMBSTONE_PROTO_WITH_HEADERS (compressed data, 54282 bytes)'}
  find '帮助与反馈' attempt 0: dump=docs/e2e/rounds/round-015/evidence/phase2-dumps/p2-find-帮助与反馈-0.xml titles=[]
  find '帮助与反馈' attempt 1: dump=docs/e2e/rounds/round-015/evidence/phase2-dumps/p2-find-帮助与反馈-1.xml titles=['设置', '切换模式', '帮助与反馈', '版本升级', '关于', '网络诊断', '播放器实验室', '权限信息', '播放器检测', '项目指引']
  found '帮助与反馈' at [488,345][618,384]
  tap target text='帮助与反馈' parent_id=com.wintersold1er.bilitv:id/setting_item_root bounds=[469,297][638,432] -> center=(469, 297, 638, 432)
  fg after tap+1s: mCurrentFocus=Window{2bbda47 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.HelpFeedbackActivity}
  fg after tap+3s: mCurrentFocus=Window{2bbda47 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.HelpFeedbackActivity}
  dump: docs/e2e/rounds/round-015/evidence/phase2-dumps/p2-11-帮助与反馈-after.xml err=''
    '帮助与反馈' id='com.wintersold1er.bilitv:id/help_title' bounds=[100,55][263,104]
    '快捷反馈' id='com.wintersold1er.bilitv:id/help_tab_title' bounds=[100,144][245,184]
    '会员问题' id='com.wintersold1er.bilitv:id/help_tab_title' bounds=[265,144][410,184]
    '会员转移' id='com.wintersold1er.bilitv:id/help_tab_title' bounds=[430,144][575,184]
    '登录问题' id='com.wintersold1er.bilitv:id/help_tab_title' bounds=[595,144][740,184]
    '播放问题' id='com.wintersold1er.bilitv:id/help_tab_title' bounds=[760,144][905,184]
    '投屏问题' id='com.wintersold1er.bilitv:id/help_tab_title' bounds=[925,144][1070,184]
    '其他问题' id='com.wintersold1er.bilitv:id/help_tab_title' bounds=[1090,144][1235,184]
    '联系客服' id='com.wintersold1er.bilitv:id/help_tab_title' bounds=[1255,145][1260,183]
    '意见反馈入口尚未接入，敬请期待' id='' bounds=[100,225][438,284]
  screenshot p2-11-帮助与反馈: OK 35792B
  screenshot: docs/e2e/rounds/round-015/evidence/phase2-shots/p2-11-帮助与反馈.png
  crash_after: {'logcat_crash_pkg_mentions': 0, 'dropbox_entries': 80, 'dropbox_latest': '2026-12-22 14:55:13 SYSTEM_TOMBSTONE_PROTO_WITH_HEADERS (compressed data, 54282 bytes)'}
  crash delta: logcat_pkg 0->0, dropbox_entries 80->80
  BACK
  fg after BACK: mCurrentFocus=Window{af611ea u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MineActivity}

## code=7 权限信息 (expect .ScrollableWebViewActivity)
[2026-12-23 00:24:37 +0800] start MineActivity
  am: Starting: Intent { cmp=com.wintersold1er.bilitv/.MineActivity } | Status: ok | LaunchState: WARM | Activity: com.wintersold1er.bilitv/.MineActivity | TotalTime: 81 | WaitTime: 85 | Complete
  fg after Mine start: mCurrentFocus=Window{1c731c7 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MineActivity}
  crash_before: {'logcat_crash_pkg_mentions': 0, 'dropbox_entries': 80, 'dropbox_latest': '2026-12-22 14:55:13 SYSTEM_TOMBSTONE_PROTO_WITH_HEADERS (compressed data, 54282 bytes)'}
  find '权限信息' attempt 0: dump=docs/e2e/rounds/round-015/evidence/phase2-dumps/p2-find-权限信息-0.xml titles=[]
  find '权限信息' attempt 1: dump=docs/e2e/rounds/round-015/evidence/phase2-dumps/p2-find-权限信息-1.xml titles=['设置', '切换模式', '帮助与反馈', '版本升级', '关于', '网络诊断', '播放器实验室', '权限信息', '播放器检测', '项目指引']
  found '权限信息' at [332,494][435,532]
  tap target text='权限信息' parent_id=com.wintersold1er.bilitv:id/setting_item_root bounds=[299,446][468,581] -> center=(299, 446, 468, 581)
  fg after tap+1s: mCurrentFocus=Window{ffbf21 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.ScrollableWebViewActivity}
  fg after tap+3s: mCurrentFocus=Window{ffbf21 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.ScrollableWebViewActivity}
  dump: docs/e2e/rounds/round-015/evidence/phase2-dumps/p2-7-权限信息-after.xml err=''
  screenshot p2-7-权限信息: OK 85033B
  screenshot: docs/e2e/rounds/round-015/evidence/phase2-shots/p2-7-权限信息.png
  crash_after: {'logcat_crash_pkg_mentions': 0, 'dropbox_entries': 81, 'dropbox_latest': '2026-12-22 16:24:46 system_app_strictmode (text, 2529 bytes)'}
  crash delta: logcat_pkg 0->0, dropbox_entries 80->81
  BACK
  fg after BACK: mCurrentFocus=Window{1c731c7 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MineActivity}

## code=15 项目指引 (expect .WebViewActivity)
[2026-12-23 00:24:53 +0800] start MineActivity
  am: Starting: Intent { cmp=com.wintersold1er.bilitv/.MineActivity } | Status: ok | LaunchState: WARM | Activity: com.wintersold1er.bilitv/.MineActivity | TotalTime: 127 | WaitTime: 130 | Complete
  fg after Mine start: mCurrentFocus=Window{9263d1 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MineActivity}
  crash_before: {'logcat_crash_pkg_mentions': 0, 'dropbox_entries': 82, 'dropbox_latest': '2026-12-22 16:24:53 system_app_strictmode (text, 2628 bytes)'}
  find '项目指引' attempt 0: dump=docs/e2e/rounds/round-015/evidence/phase2-dumps/p2-find-项目指引-0.xml titles=[]
  find '项目指引' attempt 1: dump=docs/e2e/rounds/round-015/evidence/phase2-dumps/p2-find-项目指引-1.xml titles=['设置', '切换模式', '帮助与反馈', '版本升级', '关于', '网络诊断', '播放器实验室', '权限信息', '播放器检测', '项目指引']
  found '项目指引' at [673,492][776,530]
  tap target text='项目指引' parent_id=com.wintersold1er.bilitv:id/setting_item_root bounds=[640,443][809,578] -> center=(640, 443, 809, 578)
  fg after tap+1s: mCurrentFocus=Window{ea0f8b7 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.WebViewActivity}
  fg after tap+3s: mCurrentFocus=Window{ea0f8b7 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.WebViewActivity}
  dump: docs/e2e/rounds/round-015/evidence/phase2-dumps/p2-15-项目指引-after.xml err=''
    '扫码投屏页' id='' bounds=[0,0][1280,648]
    'image_179974.png@90q' id='' bounds=[0,0][0,0]
    '请更新哔哩哔哩App至最新版使用该功能' id='' bounds=[0,0][0,0]
  screenshot p2-15-项目指引: OK 149651B
  screenshot: docs/e2e/rounds/round-015/evidence/phase2-shots/p2-15-项目指引.png
  crash_after: {'logcat_crash_pkg_mentions': 0, 'dropbox_entries': 82, 'dropbox_latest': '2026-12-22 16:24:53 system_app_strictmode (text, 2628 bytes)'}
  crash delta: logcat_pkg 0->0, dropbox_entries 82->82
  BACK
  fg after BACK: mCurrentFocus=Window{9263d1 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MineActivity}

## Return to MainActivity
  fg check: mCurrentFocus=Window{9263d1 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MineActivity}
  BACK (leave Mine/other)
  fg check: mCurrentFocus=Window{1c731c7 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MineActivity}
  BACK (leave Mine/other)
  fg check: mCurrentFocus=Window{af611ea u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MineActivity}
  BACK (leave Mine/other)
  fg check: mCurrentFocus=Window{8b997b6 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MineActivity}
  BACK (leave Mine/other)
  fg check: mCurrentFocus=Window{92e270e u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MineActivity}
  BACK (leave Mine/other)
  BACK x5 still not MainActivity; fallback force-stop + am start -W (E2E cold-start style)
  am: Starting: Intent { cmp=com.wintersold1er.bilitv/.MainActivity } | Status: ok | LaunchState: COLD | Activity: com.wintersold1er.bilitv/.MainActivity | TotalTime: 611 | WaitTime: 612 | Complete
  fg final: mCurrentFocus=Window{f7f371c u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity}
  final dump: docs/e2e/rounds/round-015/evidence/phase2-dumps/p2-final-main.xml err=''
    '03:09' id='com.wintersold1er.bilitv:id/iv_marker' bounds=[174,153][241,179]
    '挑战网红小马龙' id='com.wintersold1er.bilitv:id/tv_title' bounds=[258,169][464,198]
    '按【OK】键，全屏播放' id='com.wintersold1er.bilitv:id/tv_source' bounds=[271,203][478,225]
    '14:15' id='com.wintersold1er.bilitv:id/iv_marker' bounds=[174,273][241,299]
    '莫斯科直通赛，命运的开始' id='com.wintersold1er.bilitv:id/tv_title' bounds=[258,276][464,330]
    'dlad梵高 · 1.4万播放' id='com.wintersold1er.bilitv:id/tv_source' bounds=[258,335][464,358]
    '07:16' id='com.wintersold1er.bilitv:id/iv_marker' bounds=[174,393][241,419]
    'WC！国民闺女关晓彤也栽了！被曝身背近两千万的债务！吴京让女孩不要进娱乐圈！向太更是直言导演会要求陪玩陪睡！怪不得鹿晗会两年没跟京圈格格互动！' id='com.wintersold1er.bilitv:id/tv_title' bounds=[258,396][464,450]
    '吴嘻嘻和李哈哈 · 2.0万播放' id='com.wintersold1er.bilitv:id/tv_source' bounds=[258,455][464,478]
    '29:09' id='com.wintersold1er.bilitv:id/iv_marker' bounds=[174,513][241,539]
    '【中英字幕】Taylor Swift如何在她的事业最低谷获得年度最佳专辑提名（一个小草莓的观点）' id='com.wintersold1er.bilitv:id/tv_title' bounds=[258,516][464,570]
    'peter_gua · 3434播放' id='com.wintersold1er.bilitv:id/tv_source' bounds=[258,575][464,598]
    '01:21' id='com.wintersold1er.bilitv:id/iv_marker' bounds=[174,633][241,659]
    '如何急停才能比别人更快开枪？这期视频我来告诉你' id='com.wintersold1er.bilitv:id/tv_title' bounds=[258,636][464,690]
    'YUHUIdai4ki · 4522播放' id='com.wintersold1er.bilitv:id/tv_source' bounds=[258,695][464,718]
    '搜索' id='com.wintersold1er.bilitv:id/bubble_text' bounds=[100,29][138,58]
    '个人中心' id='com.wintersold1er.bilitv:id/bubble_text' bounds=[205,29][280,58]
    '购买超大' id='com.wintersold1er.bilitv:id/bubble_text' bounds=[348,29][423,58]
    '在追' id='com.wintersold1er.bilitv:id/tab_title' bounds=[144,81][236,121]
    '精选' id='com.wintersold1er.bilitv:id/tab_title' bounds=[356,81][449,121]
    '推荐' id='com.wintersold1er.bilitv:id/tab_title' bounds=[449,81][541,121]
    '影视' id='com.wintersold1er.bilitv:id/tab_title' bounds=[541,81][634,121]
    '动画' id='com.wintersold1er.bilitv:id/tab_title' bounds=[634,81][726,121]
    'TV专享' id='com.wintersold1er.bilitv:id/tab_title' bounds=[726,81][853,121]
    '蓝色星球3' id='com.wintersold1er.bilitv:id/tab_title' bounds=[853,81][1013,121]
  screenshot p2-final-main: OK 844210B
  final screenshot: docs/e2e/rounds/round-015/evidence/phase2-shots/p2-final-main.png
  uname_count=1
  uname_value=lsCoco
  final crash_counts: {'logcat_crash_pkg_mentions': 0, 'dropbox_entries': 82, 'dropbox_latest': '2026-12-22 16:24:53 system_app_strictmode (text, 2628 bytes)'}
# Phase2 supplement finished 2026-12-23 00:25:21 +0800

## 复核补充（2026-12-23 00:26 CST，人工读图 + logcat/dropbox 复查）

- code7 截图 `phase2-shots/p2-7-权限信息.png` 视觉核对：WebView 已加载——左侧导航「用户协议 / 权限使用说明（选中）/ 共享信息清单 / 个人信息收集」，右侧正文「云视听小电视应用权限申请与使用情况说明」，更新日期：2022-05-11 / 生效日期：2022-05-11。非错误页、非空白。dump 文本为空属 WebView 内容不进 uiautomator 的预期现象。
- code15 截图 `phase2-shots/p2-15-项目指引.png` 视觉核对：WebView 已加载投屏指引（「点击移动端视频播放页右上角的【投屏按钮】」+ 手机播放页示意图），与 dump 的「扫码投屏页」一致；非错误页。
- 崩溃复查：`logcat -d -b crash | grep -i bilitv` 无命中；`logcat -d -b crash` 无 FATAL/AndroidRuntime；dropbox 在补充实测窗口内仅新增 2 条 `system_app_strictmode`（2026-12-22 16:24:46 / 16:24:53 UTC），非崩溃条目。终态前台 `MainActivity`，uname_count=1 / uname_value=lsCoco。
