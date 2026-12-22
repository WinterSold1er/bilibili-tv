# TCL 真机部署与大屏全流程验证记录（tv-verify-006）

- 时间：2026-12-20 01:32–01:55（Asia/Shanghai）
- 设备：TCL 电视 Android 9（user build，ro.debuggable=0），1920x1080 / 240dpi，`127.0.0.1:15555`（SSH 隧道 → 192.168.15.127:5555）
- 设备操作串行化：全部经 `tools/tv-e2e/tvlock.sh` 包裹
- 目标 APK：`app/build/outputs/apk/release/app-release.apk`，sha256 `ece50259e6a59cd84ed5497fc73438841b8c6802dab0689c4427908a664192ba`（本地复核一致，未重编）

## 1. 部署结果（PASS）

| 项 | 实测 | 判定 |
|---|---|---|
| 前置 adb 状态 | `127.0.0.1:15555 device`，隧道 15555 可达 | PASS |
| 安装前版本 | versionCode=10010 / versionName=0.10.0-beta，firstInstallTime=2026-12-08 19:43:54，lastUpdateTime=2026-12-17 20:40:33 | 记录（`00-preinstall.txt`） |
| `adb install -r` | 被 TCL 系统 pm 禁用：`Get install_switch_flag: 0 / install apk has be disabled from pm by system default!`（rc=1） | 改走历史实证路径（`01-install.txt`） |
| TCL 静默安装 | push `/sdcard/Download/bilitv-r006.apk`（sha 一致）→ `am startservice com.tcl.packageinstaller.service.renew.PackageInstallerService`（version_code=10010）→ t=4s lastUpdateTime 变更 | PASS（`02-tcl-install.txt`） |
| 安装后版本/时间 | versionCode=10010 / 0.10.0-beta；firstInstallTime=2026-12-08 19:43:54（不变）；lastUpdateTime=2026-12-20 01:32:54 | PASS |
| 设备端 base.apk sha256 | 新路径 `/data/app/com.wintersold1er.bilitv-ypVJl6rjI-52VuXatCk_LQ==/base.apk` = `ece50259…4192ba`，与目标完全一致；远端临时 APK 已删除 | PASS |
| 登录态/数据保留 | 未卸载、未清数据；安装后我的页 dump：`vip_name=lsCoco`、`vip_tip=年度大会员 至 2027-04-28`、`login=开通超级大会员` | PASS |

## 2. 大屏全流程验证

| # | 检查项 | 结果 | 关键证据 |
|---|---|---|---|
| 1 | 冷启动 MainActivity；首页 tab/气泡/内容正常 | PASS | `logs/01-launch.log`、`dumps/01-home.xml`：前台 `MainActivity`；tabs 首页/在追/精选/推荐/影视/动画/TV专享/频道/番剧/国创；气泡仅服务端 `搜索/个人中心/购买超大`（无硬编码「直播」）；5 张内容卡 |
| 2 | 首页按键焦点移动正常 | PASS | DPAD_DOWN 焦点 [81,210→729,381] → [81,390→729,561]（第二卡），DPAD_UP 回 [81,210→729,381]（`dumps/02-home-focus-down.xml`、`03-home-focus-up.xml`） |
| 3 | 「我的」页官方 VIP 卡元素存在 | PASS | `dumps/04-mine.xml`：`vip_name=lsCoco`、`vip_tip=年度大会员 至 2027-04-28`、`login=开通超级大会员`、`vip_header_coupon_bt=我的资产`、`vip_header_privilege_bt=权益中心`、`live_square_entry=直播广场` |
| 4 | 「我的」页无 退出登录/常用功能/投屏/DLNA/关于我们/用户协议/隐私政策 | PASS | `dumps/04-mine.xml`（首屏）+ `dumps/05-mine-scrolled.xml`（下滚 12 次后）文本与 resource-id 均无命中；`assertions.txt` |
| 5 | 分区管理页：无页标题 `tv_page_title`，列表分类行正常，D-Pad 焦点落列表项 | PASS | `logs/10-region.log`、`dumps/10-region.xml`：`RegionManageActivity`；无 `tv_page_title`；`region_manage_root/region_list_container/rv_region_manage` 在档；9 行分类（在追/精选/推荐/影视/动画/TV专享/蓝色星球3/频道/番剧）；焦点在 `region_row` 首行（tv_region_order=1, tv_region_name=在追） |
| 6 | 关于页仅 3 个官方按钮，无「检查更新」 | PASS（产物级） | 真机 user build 且 `AboutActivity exported=false`、官方 UI 入口已剥离，shell `am start` 被 `SecurityException: not exported from uid 10076` 拒绝（`logs/11-about-launch.log`，无合法 UI 入径）。以真机已安装 base.apk（sha 与目标一致）资源核验：`page_about` 仅 3 个 clickable/focusable TextView：`btn_about_agreement`(用户协议)/`btn_about_privacy`(隐私政策)/`btn_about_minor`(未成年人保护)；无 `btn_about_update` / `about_update_*` / 「检查更新」资源（`logs/11-about-layout-apk.txt`） |
| 7 | VOD：停驻官方封面预览页（`btn_preview_play` 在场） | PASS | 推荐首卡 CENTER → `PlayerActivity`；`dumps/15-vod-preview.xml`：`preview_cover`、`tv_preview_title="【现场音\|帧享】马龙VS唐鹏 2015苏州WTTC男单八强"`、`tv_preview_desc`、`tv_preview_up`、`btn_preview_play`(focused=true)；截图 `shots/15-vod-preview.png`（mean=75.47 正常帧） |
| 8 | VOD：按 OK 起播 | PASS | `logs/16-17-vod-playback.log`：预览页 OK 后 `PlayerActivity` 在前台；`dumps/16-vod-playback.xml` 无预览层、仅播放器 Surface（0 文案）；随后 hidden 态 DPAD_CENTER 暂停 → `dumps/17-vod-menu.xml` 出现 `iv_pause_center='已暂停'`；播放中 screencap 黑屏为已知 HWC 限制（`FRAME_BLACK`，如实记录，不判界面异常） |
| 9 | VOD：唤出底栏，菜单项正常 | PASS | `logs/18-player-menu-top.txt`：`dumpsys activity top` View Hierarchy 显示 `bottom_bar` VISIBLE，`btn_menu_next/quality/speed/settings` VISIBLE；`tvhier.py row2-right-count`=3；随后 DOWN×2+RIGHT×3+CENTER 命中 `btn_menu_settings` |
| 10 | VOD：设置面板精确 5 行（播放方式/弹幕设置/线路/全屏长按【OK】效果/更多）且无「自动播放」 | PASS | `logs/19b-settings-panel-top.txt`：`PlayerSettingsPanel` VISIBLE bounds 708,40-976,342；`tvhier.py panel-settings`=rows 5 行（5 个行 LinearLayout y=6/60/114/168/222 + 4 gap）、TextView=11（1 标题+5 label+5 value）、ImageView=5；行 label 宽度 56/56/28/131/28 匹配 5 个官方文案长度。已安装 APK 资源核验 5 行文案：`player_play_mode=播放方式`、`player_menu_danmaku_settings=弹幕设置`、`player_line=线路`、`player_longpress_ok=全屏长按【OK】效果`、`player_settings_more=更多`，资源表中无「自动播放」/`auto_play` 字符串。说明：真机 PlayerActivity 每秒进度刷新持续产生无障碍事件，uiautomator dump 报 `could not get idle state`（`logs/19-settings-panel-retry.log`；`logs/19d-uiautomator-events.txt` 实测 1Hz CONTENT_CHANGED），故采用项目既有 `dumpsys activity top` View Hierarchy 通道（`tools/tv-e2e/tvhier.py` 设计口径）+ 已安装 APK 资源交叉取证 |
| 11 | 直播：从我的页 VIP 卡「直播广场」进入直播间，播放正常 | PASS | `logs/21-mine-live.log`（tap `live_square_entry`）→ `logs/22-livesquare.log`（`LiveSquareActivity`；`live_square_title=直播广场`、`全部推荐` 分组、≥5 直播卡）→ 首卡聚焦 CENTER → `PlayerActivity`；`logs/23-live-play-top.txt`：`live_info_block/tvLiveTitle/tvLiveArea/tvLiveHot` VISIBLE（直播信息加载成功，标题「我  吃  好  了」/人气），`loading_scrim/center_state/iv_pause_center` 均非可见（无加载/错误、未暂停=播放中）；`dumps/25-home-final.xml` 可见实时聊天列持续更新（直播流活跃） |
| 12 | 直播：唤出底栏无 `btn_menu_settings`/`btn_icon_settings`/`btn_icon_comment`/`btn_icon_chatlist` | PASS | `logs/24-live-menu-top.txt`（hidden 态 DPAD_DOWN 唤出底栏后即抓）：`bottom_bar` VISIBLE；`btn_menu_settings`=GONE、`btn_icon_settings`=GONE（0,0-0,0）；`btn_icon_comment`/`btn_icon_chatlist` 在整棵 View Hierarchy 中不存在（已从布局移除）；可见项仅 `btn_menu_danmaku/btn_menu_quality/btn_menu_live_booking/btn_menu_watch_phone/btn_menu_live_square` 及 `btn_icon_danmaku/btn_icon_quality`，与官方直播底栏一致 |
| 13 | 崩溃检查（logcat/dropbox 无新增） | PASS（dropbox 口径，logcat 通道固件阻断） | `logs/32-crash-health.log`：`tvcrash.sh` → dropbox AVAILABLE 共 1 条（唯一一条为 2026-12-17 20:34:47 `com.douyu.xl.douyutv`，与本次无关），目标包 `com.wintersold1er.bilitv` 条目 0；tombstones 无 root 不可读；logcat 阳性对照失败（`persist.sys.logd.level=S`，固件阻断），如实记录不伪装为「无崩溃」；`tvhealth.sh` 返回 UNKNOWN(rc=2) 同因 |
| 14 | 收尾：退出播放器回到 MainActivity，登录态保留 | PASS | `logs/25-exit-live.log`、`logs/28-exit-live-quick.log`、`logs/29-double-back-single-shell.log`、`logs/30-home-final.log`、`logs/31-home-clean-final.log`：终态 `mResumedActivity=com.wintersold1er.bilitv/.MainActivity`、`mCurrentFocus=MainActivity`；我的覆盖页已关闭回到首页（`dumps/31-home-clean-final.xml`）；登录态在 `04-mine.xml` 已证（lsCoco / 年度大会员 至 2027-04-28），全程未卸载/清数据；动画缩放设置已还原（window/transition=1，animator=null） |

- 断言汇总：`assertions.txt` → PASS=18 FAIL=0（另：关于页为 APK 产物级核验，见上表 #6）
- 真机环境限制说明：
  1. `adb install -r` 被 TCL pm 禁用，安装经系统 PackageInstallerService 静默服务，与历史真机部署记录一致。
  2. 本机 logcat 写入→读取路径被固件阻断，崩溃结论仅覆盖 dropbox 通道（实测目标包 0 条）。
  3. PlayerActivity 内每秒进度刷新导致 uiautomator 无法进入 idle，播放器菜单/设置面板使用 `dumpsys activity top` View Hierarchy 通道取证（`tools/tv-e2e/tvhier.py` 即为此通道设计），并结合已安装 APK 资源表确认精确文案。
  4. 退出直播播放器需在 3s 窗口内连按两次 BACK：单条 `adb shell "input keyevent 4; sleep 0.3; input keyevent 4"` 可稳定退出；跨多次 adb 往返会超出 3s 窗口（已实测记录）。

## 3. 文件索引

- 日志：`logs/`（00-preinstall、01/02 安装、01-31 各步骤、32 崩溃体检、33 终态）
- UI dump：`dumps/`（01/02/03 首页、04/05 我的、10 分区管理、12-19 VOD、21/22/25/26 直播相关、30/31 终态）
- 截图：`shots/`（01 首页、04 我的、10 分区管理、15 VOD 预览、16/19 播放中黑屏留证、22 直播广场）
- 断言表：`assertions.txt`
- 终态：`MainActivity` 前台；`firstInstallTime=2026-12-08 19:43:54`，`lastUpdateTime=2026-12-20 01:32:54`；包 `com.wintersold1er.bilitv` versionCode 10010 / 0.10.0-beta，base.apk sha256 与目标一致。
