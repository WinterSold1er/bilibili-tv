# TCL 真机部署与 Round-3 UI/交互验证记录（tv-verify-007）

- 时间：2026-12-20 03:40–03:55（Asia/Shanghai）
- 设备：TCL 电视 Android 9（`tcl_m7642`，1920x1080 / 240dpi），`127.0.0.1:15555`（SSH 隧道 → 192.168.15.127:5555）；`emulator-5556` 未触碰
- 设备操作串行化：全部经 `tools/tv-e2e/tvlock.sh` 包裹，只操作 `127.0.0.1:15555`
- 目标 APK：`app/build/outputs/apk/release/app-release.apk`，本地 sha256=`efa154dfc9cbddde5a04c20f432243e0511d3852014aac63f5ab392e42e72d90`（先核对一致；未重编、未改仓库源码）
- 断言汇总：`assertions.txt` → **PASS=58 FAIL=0**

## 1. 部署结果（PASS）

| 项 | 实测 | 判定 |
|---|---|---|
| 前置状态 | `127.0.0.1:15555 device`；安装前 versionCode=10010 / 0.10.0-beta，firstInstallTime=2026-12-08 19:43:54，lastUpdateTime=2026-12-20 01:32:54，旧 base.apk sha=`ece50259…4192ba`（`logs/00-preinstall.txt`） | 记录 |
| TCL 静默安装 | push `app-release.apk` → `/sdcard/Download/bilitv-r007.apk`（push_rc=0，远端 sha 与本地一致 `efa154df…e72d90`）→ `am startservice -a com.tcl.packageinstaller.service.renew.PackageInstallerService --es uri file:///sdcard/Download/bilitv-r007.apk --es packagename com.wintersold1er.bilitv --es version_code 10010`（startservice_rc=0）→ t=2s `lastUpdateTime=2026-12-20 03:40:25`（`logs/01-tcl-install.txt`） | PASS |
| 安装后版本/时间 | versionCode=10010 / versionName=0.10.0-beta；**firstInstallTime=2026-12-08 19:43:54 不变**；lastUpdateTime=2026-12-20 03:40:25 | PASS |
| 设备端 base.apk sha256 | `/data/app/com.wintersold1er.bilitv-alz8kbFsIlPnGmOUZgEJOA==/base.apk` = `efa154dfc9cbddde5a04c20f432243e0511d3852014aac63f5ab392e42e72d90`，与本地/目标完全一致（`logs/01-tcl-install.txt`、`logs/28-final-state.log`） | PASS |
| 远端临时 APK 清理 | `/sdcard/Download/bilitv-r007.apk` → `GONE`（`logs/01-tcl-install.txt`、`logs/28-final-state.log`） | PASS |
| 登录态/数据保留 | 全程未卸载/未清数据；首页用户卡 `tv_uname=lsCoco`、`tv_vip_status=年度大会员 至 2027-04-28`（`dumps/39-home-clean-final.xml`）；我的页 `vip_name=lsCoco`、`vip_tip=年度大会员 至 2027-04-28`（`dumps/27-mine.xml`） | PASS |

## 2. 逐项验证结果

| # | 检查项 | 结果 | 关键证据 |
|---|---|---|---|
| 1 | 冷启动首页：无「查看详情」假入口；首页 tab/气泡/焦点移动正常 | PASS | `logs/02-launch.log`：`tvlaunch.sh --cold` 后前台 `MainActivity`。`dumps/01-home.xml` 全树 grep `ambient_jump_text`/`查看详情` 命中 0（所有 dump 均 0 命中）；气泡仅服务端 `搜索/个人中心/购买超大`；tab 行 首页/在追/精选/推荐/影视/动画/TV专享/频道/番剧/国创；5 张内容卡；焦点首卡 `[81,210][729,381]`。`logs/04-home-focus.log`+`dumps/02-home-focus-down.xml`：DPAD_DOWN → `[81,390][729,561]`（第二卡）；`dumps/03-home-focus-up.xml`：DPAD_UP → 回 `[81,210][729,381]`。另显式切回「首页」组合页 `dumps/39-home-clean-final.xml` 同样无 `查看详情`，用户卡登录态 lsCoco 在档。注：冷启动默认选中「推荐」子 tab 与 006 一致（006 `01-home.xml` 亦为 selected=推荐）。 |
| 2 | 在追页（追更网格）：官方 4 列布局、无溢出/裁剪 | PASS | `logs/05-follow.log`+`dumps/04-follow.xml`：进入在追页后左侧 4 tab `追更/追番/追剧/预约`（焦点落 `追更 [0,600][204,681]`）。右侧网格封面 x 起点 `[218,643,1069,1494]` → **4 列**；卡宽均 345px（设计 184×1.875=345），pitch 425px；入口卡 `[218,225][563,570]` 345×345，推荐卡 4×345×375 `[218,701][563,1076]` 等；分区标题 `[225,632][1901,683]`；全部节点在屏内/右缘 ≤1901，无溢出、无裁剪。焦点导航 `logs/06-follow-focus.log`：`dumps/05` RIGHT 由追更→入口卡 `[218,225][563,570]`；`dumps/06` DOWN→推荐卡行首 `[218,701][563,1076]`；`dumps/07` RIGHT→第二列 `[643,701][988,1076]`。 |
| 3 | 频道页：chips 来自官方接口动态加载；选中不同 chip 触发右侧切换；行卡几何 346×92×1.875=172.5px；无遮挡；D-Pad 焦点正常 | PASS | `logs/07-channel.log`+`dumps/10-channel.xml`：初始加载显示 chips `搞笑/游戏/影视集锦/科技数码/音乐/明星娱乐/三农/播客`（首项与官方分组一致），chip 高 90px、垂直 pitch 111px（设计 48/59×1.875=90/110.6）。行卡 `row_card_root` 5 张中 4 张完整可见，尺寸 **649×173 / 649×172**（346×92 设计：346×1.875=648.75、92×1.875=172.5），第 5 张被列表视口滚动裁底（高 116，属正常可滚动列表）；封面 272×153/154（145×82×1.875=271.9×153.75）；文本区 `tv_title/tv_source` x=863..1172（封面右缘 838 之后、卡右缘 1206 内），无重叠遮挡。`logs/09-channel-chips.log`+`dumps/15-channel-chips-scrolled.xml`：chips 列滚动后出现新项 `播客/体育运动/知识/美妆穿搭/Vlog/动物星球/家庭生活/美食` 且切换时出现 `加载中…`；`logs/10-channel-switch.log`+`dumps/16` 右侧内容已切换为美食频道（首项「长宁区，上海人的碳水天堂」vs 搞笑频道首项「街头采访，上海年轻人还想结婚生娃吗？」）。滚动至底部 `dumps/17` 出现 `动画漫画/汽车/手工绘画/资讯/舞蹈`，三屏去重累计 **20 个 chips**，前 11 项与官方接口列表一致（搞笑…美妆穿搭）。焦点：`logs/08-channel-focus.log` tab→DOWN 落内容首行卡 `[557,236][1206,409]`；`dumps/14` 行卡 LEFT 回到 chips 列 `[0,456][364,546]`；`dumps/18` 从 chip RIGHT 进入内容列表 `[557,908][1206,1080]`；`dumps/19` BACK 触发系统退出确认弹窗「确定退出云视听小电视?」（官方语义），`dumps/20` 选「取消」后回到频道页 `channel_page_root` 在档。 |
| 4 | VOD 播放器行1菜单：仅 5 项且顺序 弹幕→点赞→收藏→投币→分享（无三连/视频简介固定项）；设置面板官方 5 行回归 | PASS | `logs/13-vod-preview-play.log`+`dumps/23-vod-preview.xml`：预报页 `btn_preview_play` focused、`tv_preview_title` 在场；OK 后进入 `PlayerActivity` 播放。播放中 uiautomator 受 1Hz 进度刷新限制，使用 `dumpsys activity top` View Hierarchy 通道（`logs/14-vod-menu.log`+`logs/24-player-menu-top.txt`）：`bottom_bar` VISIBLE，`player_menu_row` 直接可见子项按 x 顺序 **5 项**：`btn_menu_danmaku`[0,0-94,38]（弹幕开关，label `tv_menu_dm_label` 资源为 开启/关闭 态）→ `btn_menu_like`[110,0-184,38]（`player_menu_like`=点赞）→ `btn_menu_fav`[200,0-274,38]（`player_menu_fav`=收藏）→ `btn_menu_coin`[290,0-364,38]（`player_menu_coin`=投币）→ `btn_menu_share`[380,0-454,38]（`player_menu_share`=分享）。整棵视图树与 APK 资源表均无 `btn_menu_detail`/`btn_menu_triple`/OGV 节点（`三连`/`视频简介` 固定项不存在）；行2 可见 `btn_menu_next/quality/speed/settings`。设置面板回归 `logs/15-settings-panel.log`+`logs/25-settings-panel-top.txt`：菜单内 DOWN×2+RIGHT×3+CENTER 命中 `btn_menu_settings` 打开 `PlayerSettingsPanel` VISIBLE bounds `708,40-976,342`；面板含 **5 行 LinearLayout**（y 6-49 / 60-103 / 114-157 / 168-211 / 222-265，行间 4 个分隔 View）+ 1 标题 + 5 行 label/value 共 11 TextView + 5 ImageView；行 label 宽 56/56/28/131/28 对应官方文案「播放方式/弹幕设置/线路/全屏长按【OK】效果/更多」；已安装 APK 资源复核 5 文案一致，`player_auto_play` 等不存在。说明：`tvhier.py panel-settings` 输出 `rows=7 textviews=11 rc=0`（7=2 个容器 LinearLayout+5 个行 LinearLayout；≥5 判据通过）。 |
| 5 | 回归：我的页 / 分区管理页 / 直播入口 | PASS | 我的页：`logs/17-mine.log`+`dumps/27-mine.xml`：`vip_name=lsCoco`、`vip_tip=年度大会员 至 2027-04-28`、`login=开通超级大会员`、`我的资产/权益中心/直播广场` 在档；全树无「退出登录/常用功能/投屏/DLNA/关于我们/用户协议/隐私政策」。分区管理：`logs/18-region-nav.log`+`logs/19-region.log`+`dumps/30-region.xml`：`RegionManageActivity` 前台，全树无 `tv_page_title`/「分区管理」标题（无标题纯列表），9 行分类（在追/精选/推荐/影视/动画/TV专享/蓝色星球3/频道/番剧）均「已启用」，焦点落首行 `[83,15][1838,128]`。直播：`logs/23-livesquare.log`+`dumps/34-livesquare.xml`：从我的页 VIP 卡「直播广场」进入 `LiveSquareActivity`（`live_square_title=直播广场`、分组列表、6 张直播卡，首卡 focused）；CENTER 进入直播间 `PlayerActivity`（`logs/24-live-menu.log`+`logs/24-live-play-top.txt`：`live_info_block/tvLiveTitle` VISIBLE，`loading_scrim/center_state/iv_pause_center` 均 GONE=播放中）；`logs/25-live-menu-top.txt`：DPAD_DOWN 唤出底栏后，`btn_icon_settings`/`btn_menu_settings` 均 **G (0,0-0,0)**，整树不存在 `btn_icon_comment`/`btn_icon_chatlist`；底栏可见且非零 bounds 的按钮仅 `btn_icon_danmaku/btn_icon_quality/btn_menu_danmaku/btn_menu_quality/btn_menu_watch_phone/btn_menu_live_booking/btn_menu_live_square`（官方直播项）。 |
| 6 | 崩溃检查：dropbox 无目标包新增 | PASS（dropbox 口径） | `logs/27-final-home-crash.log`：`tvcrash.sh` → `[dropbox] AVAILABLE: 1 条，目标包条目: 0 条`；唯一 1 条为 2026-12-17 20:34:47 `com.douyu.xl.douyutv` 旧记录（安装前 `logs/00-preinstall.txt` 亦为 1 条同记录，无新增）；tombstones 无 root 不可读；logcat 阳性对照失败（固件 `persist.sys.logd.level=S` 阻断），如实记录不伪装为绝对无崩溃。 |
| 7 | 收尾回 MainActivity，保留登录态 | PASS | `logs/28-final-state.log`：`mResumedActivity=com.wintersold1er.bilitv/.MainActivity`、`mCurrentFocus=MainActivity`；`dumps/39-home-clean-final.xml`（首页 tab 组合页）：用户卡 `lsCoco` / `年度大会员 至 2027-04-28`；`shots/08-home-final.png` 正常帧（mean=54.55, stdev=64.68）。安装状态：versionCode=10010 / 0.10.0-beta，firstInstallTime=2026-12-08 19:43:54，lastUpdateTime=2026-12-20 03:40:25，base.apk sha=`efa154df…e72d90`，远端临时 APK GONE。 |

## 3. 真机环境限制说明

1. TCL 固件 pm 禁用 `adb install`（历史实证），本轮沿用系统 `PackageInstallerService` 静默服务路径，与 006/历史部署记录一致；安装后 base.apk sha、firstInstallTime、登录态均核对。
2. 本机 logcat 写入→读取路径被固件阻断（`persist.sys.logd.level='S'`），崩溃结论仅覆盖可用的 dropbox 通道（实测目标包 0 条，安装前后 dropbox 条目数不变）。
3. PlayerActivity 播放中每秒进度刷新导致 uiautomator 无法进入 idle，播放器底栏菜单/设置面板采用项目既有的 `dumpsys activity top` View Hierarchy 通道（`tools/tv-e2e/tvhier.py` 即为此通道设计）取证，并与已安装 APK 资源表交叉核对文案。
4. 退出直播播放器采用 3s 窗口内单条 shell 双击 BACK（`input keyevent 4; sleep 0.3; input keyevent 4`）回到 LiveSquareActivity，再 BACK 回 MainActivity。

## 4. 文件索引

- 断言表：`assertions.txt`（PASS=58 FAIL=0）
- 安装/终态日志：`logs/00-preinstall.txt`、`logs/01-tcl-install.txt`、`logs/28-final-state.log`
- 各步骤日志：`logs/02-launch.log`、`03-home-dump.log`、`03-home-screen.log`、`04-home-focus.log`、`05-follow.log`、`06-follow-focus.log`、`07-channel.log`、`08-channel-focus.log`、`09-channel-chips.log`、`10-channel-switch.log`、`11-channel-back.log`、`12-home-tuijian.log`、`13-vod-preview-play.log`、`14-vod-menu.log`、`15-settings-panel.log`、`16-exit-vod.log`、`17-mine.log`、`18-region-nav.log`、`19-region.log`、`20-live.log`、`21-live-probe.log`、`22-exit-then-mine.log`、`23-livesquare.log`、`24-live-menu.log`、`25-exit-live.log`、`26-after-live-back.log`、`27-final-home-crash.log`、`28-restore-home.log`
- 视图树原始件：`logs/24-player-menu-top.txt`、`logs/25-live-menu-top.txt`、`logs/24-live-play-top.txt`、`logs/25-settings-panel-top.txt`
- UI dump：`dumps/01-home.xml`、`02-home-focus-down.xml`、`03-home-focus-up.xml`、`04-follow.xml`、`05~07-follow-focus-*.xml`、`10-channel.xml`、`11~20-channel-*.xml`、`21-home-tuijian.xml`、`22-home-card-focus.xml`、`23-vod-preview.xml`、`26-home-after-vod.xml`、`27-mine.xml`、`28~30-*`、`31~36-*`、`37-home-final.xml`、`38-tabrow-left.xml`、`39-home-clean-final.xml`
- 截图：`shots/01-home.png`、`02-follow.png`、`03-channel.png`、`04-vod-preview.png`、`05-mine.png`、`06-region.png`、`07-livesquare.png`、`08-home-final.png`
