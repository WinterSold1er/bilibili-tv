# Phase 2/3 待办清单（个人中心 + 其它未实现目标）

> 建立：2026-12-22（`647040c` 收口）。来源：个人中心 Phase 1 规格
> worker-mine-page-p1 / reviewer-19（vectr #1412/#1416/#1418/#1420/#1421）、
> `docs/alignment/RESOLUTION.md` §1.1 / §2 / §4、TRI 34 项阻塞表。
> 2026-12-23 更新：Phase 2 首批已落地（commit `a8b5fb7`，父 `ae77171`），
> `MinePageLogic.isImplementedCode={4,5,7,11,12,15}`；已完成 / 部分完成项
> 见 §1–§3 标注与 §7 验证状态。Phase 2b 已落地（commit `16f0abf`，父
> `31ed8e6`）：通知中心 code 14 与播放器 903，`isImplementedCode` 更新为
> `{4,5,7,11,12,14,15}`；验证状态见 §7.1。Round 5 已落地（commit `df8e86e`，父
> `8842274`）：官方 fallback 文案修正 + 版本升级 code 1，`isImplementedCode`
> 更新为 `{1,4,5,7,11,12,14,15}`；验证状态见 §7.2。Round 6 已落地（commit
> `f795500`，父 `be0bd92`）：设置页 `SettingActivity`（code 0 / 13）与 Mine
> 未登录态统一登录谓词，`isImplementedCode` 更新为
> `{0,1,4,5,7,11,12,13,14,15}`；验证状态见 §7.3。Round 7 已落地（commit
> `97b70e8`，父 `ede5b45`）：播放实验室 `PlayerLabActivity`（code 6，仅本地项）
> 与 E2E 工具 22 步（step21 `setting-pages`），`isImplementedCode` 更新为
> `{0,1,4,5,6,7,11,12,13,14,15}`；验证状态见 §7.4。Round 8 已落地（commit
> `a737a86`，父 `9cea277`）：稍后再看 `WatchLaterActivity`、HelpFeedback
> type1/3 展示版（无提交）与 E2E 工具 23 步（step22 `player-lab-page`）；
> `isImplementedCode` 不变；验证状态见 §7.5。剩余 Phase 2/3 项仍为**点击安全
> no-op**，不做假入口、不展示无证据 UI。
> Round 11 已落地（commit `ecd8afe`，父 `df1eebf`）：Mine Web Cookie 数据
> 门控统一登录谓词（Cookie 态空 `access_key` + Cookie、TV 态真 key、未登录
> 不调）+ `MineActivity.onCreate` 补 `Prefs.init` 修冷启崩，reviewer-76
> APPROVE；验证轮 round-028，见 §7.8。Round 9 已落地（commit `13f161c`，父 `db2f94b`）：E2E 工具 25 步
> （step23 `watch-later-page` / step24 `help-feedback-panels`）与
> reviewer-70 TRI 阻塞项复查（TRI-06 已实现；其余阻塞项共同根因
> web playurl 无 `AutoPlayCard`/`clip`，下一步 P1 TV playurl 探针）；
> `isImplementedCode` 不变；验证状态见 §7.6。
> Round 12 已落地（commit `5bde845`，父 `09aa39f`）：`MinePageTest` 门控
> 补强 + E2E 工具 26 步（step25 `mine-cookie-data`），reviewer-77 REJECT →
> fix → reviewer-78 APPROVE，selftest 492/492；验证轮 round-029/030，
> 见 §7.9。
> 优先级：P0 = 阻塞后续验收 / 需数据前置；P1 = 目标页可独立实现；
> P2 = 依赖 H5 / access_key / 端点实测，解锁条件满足后排期。
> 每项实现后须：单测覆盖 → reviewer APPROVE → E2E 轮次复验（26 步，round-029 起；round-026~028 为 25 步，round-023~025 为 23 步，round-021~022 为 22 步，round-018~020 为 21 步），
> 不直接改写 `BACKLOG.md` / `triage.jsonl` 生成物。

## 1. 个人中心 Phase 2：setting grid 目标页（12 项）

fallback 10 项与服务端 `personal_center` 同口径（label→code，`MinePageLogic`）。
`about`=4 已实现（Phase 1）；2026-12-23 首批已实现 5、7、11（部分）、12
（uri 门控）、15，code 16 已过滤（不展示）；Phase 2b 已实现 14（通知中心）；
Round 5 已实现 1（版本升级，副文案 + 检查 + 弹窗下载安装）并修正 fallback
文案（4 关于我们 / 6 播放实验室 / 7 协议&隐私保护 / 8 模式切换 / 12
播放检测 / 15 扫码投屏 / 16 TV 助手）；Round 6 已实现 0 / 13（设置页
`SettingActivity`，子范围见下表：播放子集 / 隐私 / 高级 / 分区复用）；
Round 7 已实现 6（播放实验室 `PlayerLabActivity`，仅本地项，见下表）；
Round 8 已实现 code 11 的 type1/3 展示版（见下表，提交仍未做）与容器
`container_watch_later` 的 `WatchLaterActivity`（§2）；Round 11 Cookie 态
容器可见性与 Mine → `WatchLaterActivity` 链路已实测（§2 / §7.8）。
其余（8）仍 no-op。

| code | 目标 | 优先级 | 所需页面 / 数据 | 前置条件 |
|---|---|---|---|---|
| 0 | `setting_activity` 设置 | P1 | 设置页 Activity（官方 SettingsAdapter 结构待取证） | **已完成（Round 6，`f795500`）**：`SettingActivity`（`activity_setting` 左栏 + 右容器）四 tab——播放设置（仅在线人数显示 `people_num_display` / 清晰度 `Prefs.getQuality()` 两行有消费点，其余比例 / 编码 / 跳过片头片尾 / 自动播放 / 音量均衡 / 解码等无消费点不展示，`SettingPageLogic` gating 单测覆盖）、高级设置（个性化推荐 `Prefs` 键 `" individuation_setting_switch"` 前导空格默认 true，关闭确认对话框，`GET /x/tv/global_config` 的 `feedIntroduce.desc` 说明，失败回落本地文案 + 重试）、分区管理（临时复用 `RegionManageActivity`，返回后选中状态保持）；`bundle_position` int 优先 / string 兜底、缺失 / 越界 → 0；Mine code 0 → pos 0。**未实现子项**：播放设置其余行、青少年「家长设置」与 AB debug「播放调试」不展示。审查 reviewer-53 REJECT → fix → reviewer-54 APPROVE；round-019 补充实测四 tab 可达、无崩溃 |
| 13 | `privacy_settings` 隐私设置 | P1 | 隐私设置页 | **已完成（Round 6，`f795500`）**：`SettingActivity` 隐私 tab（Mine code 13 / info_bar privacy → `bundle_position` 1）；`GET /x/tv/setting/privacy?access_key`（`TvAuthStore` key / 空串 fallback），`radio==null` / labels 空过滤；点击不同项立即提交 `POST /x/tv/setting/privacy_submit?access_key&guest_access_key&appkey`，body 官方形状 `{"settings":[{"name":...,"radio_selected":...}]}`；同值 no-op、防重入、成功才更新 `selected`、失败不改本地 + Toast；加载 / 空 / 错误 + 重试、缓存二次进入不重复请求。**未实现子项**：本地 `home_switch` 追加（需 `homeModeSwitch` 配置，app 无）、末尾「注销账号」LogoffFragment（app 无）。审查 reviewer-53 REJECT → fix → reviewer-54 APPROVE；round-019 补充实测加载成功（同步历史记录 / 展示收藏记录均开启）、round-020 轻量核验 2 项加载 |
| 14 | `notification_center` 通知中心 | P1 | 通知中心页 | **已完成（Phase 2b，`16f0abf`）**：`NotificationCenterActivity` 双 Tab（系统通知 type=1 / 预约提醒 type=2），`GET /x/tv/message/list`（list / has_read_all / cursor int）、`POST /x/tv/message/read/one`、`/read/all`；分页 / 空 / 错误 / 重试；点击先 `readIt` + https → WebView，非 https / 空 jump_url no-op；Round 5 后 `isImplementedCode={1,4,5,7,11,12,14,15}`。**不支持 fallback 显示**：官方 fallback `[0,8,11,1,4,5,6,7,12,15]` 不含 14，旧样式 fallback 不显示通知中心，服务端 settings 含 14 才显示（官方口径；round-016 补充实测从 Mine 网格确认无此项，round-017 直启页面本体实测） |
| 8 | `change_mode` 切换模式 | P2 | 模式切换页 / 逻辑 | **不派工，待 `access_key`（reviewer-57/63 结论）**：无 `access_key` 时官方模式切换均为服务端 POST / 扫码；现态只空壳半屏 → 失败关闭（no-op）；保持 no-op，等 `access_key`。注意 model==5 强制 `mid_model=0`、仅 `mid_model==5` 才 switch_mode；`TeenagerHalfScreenActivity` 读 `/x/tv/modes`；mode 3 分支未证实；与登录 `mode_switch` 未实现相关 |
| 11 | `help_feedback` 帮助与反馈 | P1 | FAQ / 反馈页（与 TRI-18 的 903 同源） | **部分完成（2026-12-23）**：`HelpFeedbackActivity` / `HelpPageLogic` + `BiliClient.fetchHelpTabAndContent`（GET `/x/tv/personal_center/help_self`），QA 展开 / `show_entry` 客服条 Toast 降级 / jump https 跳 WebView / WebView tab type2；FEEDBACK / KEFU 与提交端点延后，仍未证实。Phase 2b 补齐播放器 903 入口：点击暂停（`userPaused`）+ `startActivityForResult(HelpFeedbackActivity, 0x3040)` 打开官方 `/faq` 页（TRI-18 已实现），返回焦点恢复 + `feedbackLaunchPending` 吞键守卫；提交端点仍未证实。**Round 8 展示版已完成（`a737a86`，无提交）**：type1「快捷反馈」6 分类（483/484/482/486/487/488）+ `short_feedback_docs` 首条 type 匹配 doc 经 `HtmlCompat` 渲染 + 双 QR（`sl7TuSshsP.png` / `IZxSBvcSK4.png`）；type3「联系客服」标题 → QR → 设备信息（缺值「-」，编码格式无来源不显示）→「扫码反馈问题」+ `feed_link`（https 可点跳），客服 QR 默认 `service.bilibili.com…robotFlag=32` ZXing 生成。**修复**：GridLayout 权重零宽 → 2 行 × 3 列 `LinearLayout` weight 均分（`feedbackGridCell` 保留）、`HtmlCompat.fromHtml`、`Prefs.init` 于 onCreate、`feedbackDocForType` 首条匹配即定、kefu 顺序 + 两 pane `ScrollView`。审查 reviewer-67 → fix → reviewer-68 → fix2 → reviewer-69 APPROVE；round-023 崩溃、round-024 零宽 / HTML 直显、round-025 复核通过（6 分类 378/379 px、切换 doc 更新、HTML 正常、dropbox 2→2）。**提交端点仍未证实，不可做** |
| 1 | `upgrade` 版本升级 | P1 | 升级检查 / 提示页 | **已完成（Round 5，`df8e86e`）**：列表 `tv_prompt` 副文案（hasUpdate →「有新版本」#e9653a 加粗，否则「已是最新版本」#66eeeeee；`bindSettingsFromServer` 保留 `version.hasUpdate`；**无 server `version` 数据时 `tv_prompt` GONE**，round-018 补充实测未观察到副文案）；点击 Toast「检查中」+ 防重入 → `GET https://api.bilibili.com/x/tv/upgradeV2`（mobi_app / model / sdkint / channel=master / seed=50 / sysver / brand；`fawkes_app_key` 未证实不发送）→ `BiliUpgradeInfoV2`（含 Patch `new_id` / `old_id`）；null / 错误 → Toast「已经是最新版本」，`isChannel` 无动作，否则开 `UpgradeActivity`；弹窗 `activity_upgrade_dialog`（`is_force` / `is_upgrade==0`、ensure / cancel / back）+ AsyncTask 下载（10s 超时、Content-Type 校验、externalFilesDir/cacheDir、size + MD5 校验、失败删除、进度、取消）+ FileProvider 安装（SDK ≥ 26 未知来源权限 0x2766、`REQUEST_INSTALL_PACKAGES`）。**有意简化**：`isUpgrade==1` 与 `!=1` 均弹窗内下载（官方 `a$d` 为 `isUpgrade==1` 后台 `util/d` 下载），已在 `UpgradeLogic` / `UpgradeActivity` / `MineActivity` 注释登记；**延后**：品牌旁路 kukai / konka / TCL、自动检查 `a.d`、`patch` / `is_push` / `is_gray` / `policy` 语义。审查 reviewer-49 REJECT → fix → reviewer-51 APPROVE；round-018 补充实测 tap → upgradeV2 空数据 → fail-closed 留 MineActivity、无弹窗、无崩溃 | 延后项见上；无数据时副文案不显示属数据态，非缺陷 |
| 5 | `net_diagnosis` 网络诊断 | P1 | 诊断页（本地网络 / 播放指标） | **已完成（2026-12-23）**：`NetDiagnosisActivity` / `NetDiagnosisLogic` / `PingRunner` / `NetworkChecker`；TV 段恒 SUCCESS、仅 ROUTE ERROR + 短路；IPv4 / IPv6 网关；`diagnosis_internet` 键；`NetDiagnosisTest` 34 |
| 6 | `player_lab` 播放器实验室 | P1 | 实验开关页（本地项） | **已完成（Round 7，`97b70e8`，仅本地项）**：`PlayerLabActivity` / `PlayerLabLogic`——stored 1→index1 开启、0→index2 关闭、其它→index0 自动，reset `{-1,-1,0}`，`isDirty` 快照，`rowsFor` gating（倍速恒显 + 4K）；`Prefs` `lab_speed` / `lab_4k` / `lab_interaction` 默认 `-1` / `-1` / `0`；布局 `activity_player_lab` + `item_player_lab_setting` + `strings_player_lab`（含 `lab_warning_*` 官方原拼写 `messge`）；倍速 / 4K 三 chip 自动 / 开启 / 关闭选中即写 prefs（不发网络请求）、原地更新保持焦点（`buildChipsOnce` / `updateChip` / `restoreChipFocus` / `focusFallback`）；恢复默认配置无确认写 reset 并刷新；BACK 脏检查对话框（提示 / 确定 / 重新设置）；Mine case 6 + Manifest。**延后**：top_speed 版本切换（无 SuperSpeedOpened）、远程 `GET /x/tv/setting/player` 追加项（无 danmakuDynamicOpen；`lab_interaction` 仅本地键）、官方 TopSpeed reset、SettingAdapter uri 优先。审查 reviewer-59 REJECT → fix → reviewer-61 REJECT → fix2 → reviewer-62 APPROVE；round-021 补充实测全通过、round-022 smoke 复核无对话框（见 §7.4） | 远程 / TopSpeed 延后项见上；`isImplementedCode` 现含 6 |
| 7 | `permission_info` 权限信息 | P1 | 权限信息 webview 页 | **已完成（2026-12-23）**：`ScrollableWebViewActivity` + 官方兜底 URL；WebView 宿主见 §3 |
| 12 | `player_check` 播放器检测 | P1 | 检测页 | **已完成（门控，2026-12-23）**：`shouldJumpPlayerCheck` / `resolvePlayerCheckUrl`，仅 uri 合法 https → WebView，否则 no-op；`enableLab=false` 常量注释无 AB 来源。完整检测页仍待补 |
| 15 | `proj_guide` 项目指引 | P1 | 指引 webview 页 | **已完成（2026-12-23）**：`WebViewActivity` + 官方兜底 URL + `from`；WebView 宿主见 §3 |
| 16 | `tv_assistant` 电视助手 | P2 | 助手页 / 路由 | **已过滤（2026-12-23）**：`shouldShowTvAssistant()=false` + `resolveSettingCodes` 过滤 code 16，不展示；官方形态未取证，页本身未实现 |

## 2. 个人中心 Phase 2/3：资产 / 权益 / 账号（H5 与 access_key 依赖）

| 项 | 优先级 | 所需数据 / 页面 | 前置条件 |
|---|---|---|---|
| `switch_account` 账号切换 | P2 | 账号管理页 / 多账号存储 | **部分完成（Round 6，`f795500`）**：未登录「立即登录」点击 → `LoginActivity`；未登录 `logoutTip`「登录后解锁更多权益」；`guestName` 仅服务端非空显示、空则 GONE；统一登录谓词 `MinePageLogic.isLoggedIn(AuthSession.isLogin(), TvAuthStore.isValid())`（`switch_account` 点击 / `applyLocalAccountFallback` / `applyVipBar` / `shouldShowVipBar`），`applyAccountInfo` 复位文案；已登录「账号管理」点击 no-op。**仍未实现**：已登录账号管理页 / 多账号存储（TV `access_key` 登录态实测；当前 `TvAuthStore` 单账号口径）。审查 reviewer-55 REJECT → fix → reviewer-56 APPROVE；round-019/020 补充实测已登录 tap no-op。reviewer-57 结论：**不建议实现**（删除当前账号 = 退出登录红线，无多账号凭据库；仅只读展示可选） |
| vip_bar 四钮：vip_buy（开通）/ privilege（权益）/ capital（资产）/ coupon（优惠券） | P2 | H5 通用路由（`combine` 的 `vip_jump_url` / `jumpurl`） | **部分完成（2026-12-23）**：WebView / H5 宿主已具备（`H5Url.privilegeUrl` / `capitalUrl`）；privilege / capital 经 URL 判定非空才开 WebView，否则 no-op。vip_buy / coupon 仍未实现；Round 11 Cookie 态空 key 调 `combine` 已 code=0、`vip_bar` 出现（超级大会员 / 立即开通 / 权益中心），但 URL 数据仍需 TV `access_key` + combine 响应实测 |
| Mine Cookie 数据 E2E 自动化（step25 `mine-cookie-data`） | P1 | E2E 工具 26 步 step25（屏内门控） | **已完成（Round 12，`5bde845`）**：有界轮询 ≤6s 等 `info_bar` 屏内 + `tv_uid` 匹配 `UID\s*\d+` + `vip_bar` 屏内且 `vip_buy_btn` 文案非空（立即开通 / 立即续费，reviewer-77 整改防 INVISIBLE 假 PASS）+ `container_watch_later` 屏内；容器 tap → `WatchLaterActivity` 复用 `_watchlater_state` → BACK 回 Mine → 升级提示 `tv_prompt` DOWN ≤12 次滚动 → 清理回 Main；round-029/030 两轮 PASS（P8），round-030 `vip_buy_btn='立即开通'`、`tv_uid='UID 9261535'`、kind=list、下滚 2 次命中「已是最新版本」；selftest 492/492。TV `access_key` 态仍待实测 |
| `cl_my_asset` → `/coupon` | P2 | 优惠券页 / H5 | **部分完成（2026-12-23）**：`cl_my_asset` 经 URL 判定非空才开 WebView，否则 no-op（不再无条件 no-op）；`/coupon` 优惠券页 / 数据仍需 TV `access_key` 实测 `AssetInfo.jump_url`；round-028 补证 Cookie 态 `cl_my_asset` 0 次（隐藏） |
| container_watch_later 点击（稍后再看列表） | P1 | 稍后再看列表页（极简页） | **已完成（Round 8，`a737a86`；容器可见性 Round 11 Cookie 态已实测，见文末）**：`WatchLaterActivity` + `WatchLaterLogic`（`buildUrl` pn≥1 / ps=100 / guide `"0"`；`/x/tv/to_views` → `WatchLaterContent{cards,page}`；`hasMore` 偏离官方 `ceil(total/32)`；`dedupeAppend` / `coverUrl` horizontal 优先 / `clickAction` card_id>0 → PLAY / `emptyKey` / `accessKeyForRequest` 无有效 key 照调空串）+ `BiliClient.watchLaterUrl` 三参 + `fetchWatchLaterPaged`；4 列网格复用 `item_fav_card`、触底分页防重入、首屏 loading/空/错 + 重试、追加失败保留列表 + Toast、点击 `EXTRA_AID` 或 Toast。Mine 点击统一谓词未登录 → `LoginActivity`、已登录 → `WatchLaterActivity`。审查 reviewer-66 APPROVE；round-023 直启 `cards=2`、round-024 `cards=0`（数据态）。**未做**：时长 / 进度 / 集数派生字段、PGC / 课堂 / 直播分流、删除长按。**容器可见性（Round 11 更新：部分达成，Cookie 态可用）**：门控改统一登录谓词后，Cookie 态空 key 调 `to_views` code=0、容器可见，Mine 点容器 → `WatchLaterActivity` list 态 `cards=2 total=2 hasMore=false` 已实测（round-028 `mine-data-supplement.md`）；未登录不请求、TV 态带真 key；旧「仅 `access_key` 才请求、Cookie 态 GONE」口径已作废 |
| `container_favorite_v2` 收藏容器（我的收藏） | P1 | 收藏夹 API / cheese fav | **已完成（Round 13，`0ac52f2`）**：Cookie 态（`AuthSession.isLogin()`）`fetchFavFolders`（`up_mid` 优先 `TvAuthStore.isValid() ? TvAuthStore.mid() : 0` → `AuthSession.mid()`（`parseMid` 纯函数解析 `dede_user_id`）→ `fetchNav` 兜底）+ `hasFavoriteForContainer`（Σ`media_count`>0）显示「我的收藏」，点击 `FavActivity` `MODE_FAV`；失败 / 无收藏隐藏 + `favoriteDesc` GONE；TV-only 保留 `fetchCheeseFavList(accessKey)` + `applyContainer` 门控。`countContainerItems` 支持 `mDataList`、跳过 null / 非数组键、全不可用→0、无识别键非空对象→1。reviewer-79 调查（vectr #1626）：`cheese/fav/list` 课堂收藏专用、普通收藏走 `/x/v3/fav/folder/created/list-all`（Cookie）；reviewer-80 REJECT → fix → reviewer-81 APPROVE；round-031/032 实测 folders=9 totalMedia=95 visible=true、点 → FavActivity 9 夹 → BACK 仍可见（见 §7.10） |
| container_hot 点击（最近常看 / 热门容器） | P1 | 容器列表页 | reviewer-57 结论：**目标 URI 未证实，不派**；Round 11 Cookie 态 `follow(follow_type=1)` 实测 **-400**（容器隐藏），follow(1) / follow(2) 语义仍需 TV `access_key` 态实测确认；Round 13 仍待 `access_key`（round-031/032 实测 `container_hot` 不在 dump，隐藏如现状） |
| `his_favo_guide_model`（历史 / 收藏引导模型） | P2 | 引导条 UI / 数据模型 | decoded 取证引导触发条件未证实 |
| myinfo / combine 实测 | P0 | 真实响应样本（脱敏） | **部分完成（Round 11，Cookie 态）**：空 key + Cookie 实测 myinfo code=0（UID 9261535 / Lv.6）、combine code=0（`vip_bar` 出现），见 `docs/e2e/evidence/mine-cookie-auth-probe.md`；TV `access_key` 态仍待实测；Models 字段名（`name`/`vip`/`due_date` 等已按 decoded 修正，Cookie 态已验证） |
| `personal_center` 服务端 `settings` 实测 | P0 | 真实响应样本 | **已完成（Round 11，Cookie 态）**：空 key + Cookie 实测 code=0，settings 服务端绑定（版本升级副文案「已是最新版本」；10 项 title 与 fallback 一致）；未登录态仍回落 fallback 10 项；TV `access_key` 态仍待实测 |

## 3. 基础设施前置

| 项 | 优先级 | 说明 |
|---|---|---|
| WebView / H5 宿主 | P0 | **已完成（2026-12-23）**：`WebViewActivity` / `ScrollableWebViewActivity`（extras `url` / `autoFocus` / `from`，BACK `canGoBack→goBack` 否则 `finish`，JS / DOM storage 最小集，`activity_web.xml`）+ `H5Url`（https-only 校验 / `appendQuery` / 官方常量）；已接 code 7 / 15 / privilege / capital / `cl_my_asset`。资产 / 权益 / 优惠券 H5 仍依赖 URL 数据（`access_key` 实测） |
| TV `access_key` 登录态取证通道 | P0 | 扫码登录写入 `bilitv_tv_auth` 的实测流程；注意不改模拟器 Web Cookie 登录态测试前提（`uname=lsCoco`） |
| 登录三模式未证实项 | P1 | native `signQuery` 逐行取证；deviceDid 近似改实证；`top_speed` / `teenager_mode`（现降级 `"0"`）实测；手机号 / 账号密码真机短信验证 |

## 4. TRI 阻塞项（非个人中心，解锁条件不变）

> reviewer-70 复查（2026-12-23，vectr #1581）更新：type 常量为十六进制
> （15=`0xf`、42=`0x2a`、39=`0x27`、47=`0x2f`、53=`0x35`、54=`0x36`、
> 59=`0x3b`）。TRI-06（47）已实现，从阻塞表移除；其余项补最新链路与
> 数据源结论。**共同根因**：官方 39/42/53/59 依赖当前视频 `AutoPlayCard`
> （TV playurl 下发），本仓播放器只用 web playurl（`/x/player/playurl`、
> `/pgc/player/web/playurl`、`/x/web-interface/view`），从不取 `AutoPlayCard`。
> **reviewer-73 纠正（2026-12-23，vectr #1594，见
> `docs/alignment/RESOLUTION.md` §1.9）**：`AutoPlayCard` **不是**
> `/x/tv/playurl` 响应字段；39/42/53/59 与 907 分属两条独立链路——
> 39/42/53/59 来自 `GET /x/tv/card/view_v2`（`VideoPlayApiService`，
> `GeneralResponse<AutoPlayCard>`；官方 `BiliAccount.getAccessKey()`
> 直传、无 null 守卫，Web Cookie 恒 -101），无 TV `access_key` 时
> 服务端行为未证实 → **阻塞**；907 来自 `GET /x/tv/playurl` 的
> `data.clip{switch,clip_list_info[]}`（`PlayUrlServiceApi`，仅
> `TvAuthStore` 有 `access_key` 时携带，公共参数 + `LibBili.signQuery`），
> 游客态探针已证实 PGC 下发。**907 已关闭（2026-12-24，`2e68f2e` +
> `6205982`，见 §7.11）**：`fetchTvPlayUrlClip` + `ClipSkipLogic` +
> `Prefs skip_titles_endings` + 907 动态行，round-035 回归 + 复现验证
> PASS。**下一步 P1 探针**：`fetchTvCardView`（必带 `access_key`，
> 无则 `onError`；优先级 42 → 39 → 53 → 59）；907 的原
> `fetchTvPlayUrlMeta` 游客态 `data.clip` 探针已被 `fetchTvPlayUrlClip`
> 取代；15/12/05/59 维持阻塞（59 涉资金不做假入口）。

| ID | 标题 | 解锁条件 |
|---|---|---|
| TRI-05 | 音量均衡(49) 子面板 | ExoPlayer 栈无 loudnorm 等价 DSP；需能力评估 |
| TRI-06 | 举报(47) | **已实现（reviewer-70 复查）**：`BiliClient.buildTvLiveFeedbackListUrl` / `fetchTvLiveFeedbackList` / `submitTvLiveFeedback`（`/x/tv/live/feedback/list`、`/x/tv/live/feedback/add`）+ `PlayerActivity.openLiveFeedbackPanel`；`FeedbackDataTest` / `PlayerFeedbackPanelTest`；需 `access_key` |
| TRI-09 | 「视频同款」(53=`0x35`) | `AutoPlayCard.ad_ext.blue_link_ad`（`LinkAd`），数据源为 `GET /x/tv/card/view_v2`（**不是** playurl 字段）；无 TV `access_key` 时阻塞。**数据层已实现（2026-12-24，`4387249`，见 §7.13）：`ad_ext` 解析（`LinkAd` 空模型占位）仅解析、不消费 / 不上报；入口仍缺席** |
| TRI-10 | 「去看原片」(39=`0x27`) | `AutoPlayCard.pgc_ext` 的 `entrance` / `entrance_v2` / `entrance_v3`（`buttons[].schema` / `jump_url`）→ Router `handStrUrl` 深链；数据源为 `GET /x/tv/card/view_v2`（**不是** playurl 字段）；无 TV `access_key` 时阻塞。**数据层已实现（2026-12-24，`4387249`，见 §7.13）：`pgc_ext` 仅解析存 `lastViewV2Card`、不消费跳转；入口仍缺席** |
| TRI-11 | 「正在直播」(42=`0x2a`) | `AutoPlayCard.ugc_ext.up_ext.live_room` 含 `roomId`，数据源为 `GET /x/tv/card/view_v2`（**不是** playurl 字段）；无 TV `access_key` 时阻塞。**数据层已实现（2026-12-24，`4387249`，见 §7.13）：`extractRoomIdFromLiveRoom` + `roomId>0` → `openLiveFromEndPage` 直播路由；待带 TV key 实测下发** |
| TRI-12 | 「听视频」(54=`0x36`) | 仅儿童模式 `BlockScreenListen` 遮罩；维持阻塞 |
| TRI-14 | 「多视角切换」(15=`0xf`) | `RelatedLiveMenuData` 用 `PlayerDataSource` 多路列表，本仓直播单格式；维持阻塞 |
| TRI-15 | 「为TA充电」(59=`0x3b`) | `AutoPlayCard.purchase_entry`（`button_style` / `jump_type` / `schema` 等）→ `cashier_desk` 原生收银台（非 WebView）；数据源为 `GET /x/tv/card/view_v2`，无 TV `access_key` 时阻塞；涉资金不做假入口，维持阻塞 |
| TRI-16 | 「跳过片头片尾」(907) | **已关闭（2026-12-24，`2e68f2e` + `6205982`，见 §7.11）**：`BiliClient.fetchTvPlayUrlClip`（`https` / `ts` 签名，type=1 UGC / type=2 PGC）解析 `data.clip{switch,clip_list_info[]}` → `ClipPoint`；`ClipSkipLogic` 纯逻辑（预警窗 `[start-5, start)` / seek 到 `end*1000` / done toast）；`Prefs` `skip_titles_endings`（默认 true）；`PlayerSettingsPanel` 907 动态行（仅 `clipAvailable`，PGC 行序 906/902/903/907/908/911）；`ClipFetchGate` per-key token 保位 / 代际 / 回退。reviewer-907 REJECT → fix → reviewer-907-2 REJECT（Gate 全局单键）→ fix2 → reviewer-907-3 APPROVE；单测 983/0/0/0；round-035 26 步 PASS 24 / FAIL 0 / UNVERIFIED 2、APK `948cfaa8…`；复现验证 `clip-907-verify.md`：907 行展示 / 458→549 seek / 开关关闭不再跳 / 恢复开启 PASS，UGC 行缺席 dump UNVERIFIED（门控由代码 + 探针 + clip 日志 0 行佐证） |
| TRI-18 | 「问题反馈」(903) | **已完成（Phase 2b）**：播放器 903 打开官方 `/faq` 页（`HelpFeedbackActivity`，与 §1 help_feedback 同源）；直播 46 更多面板 901→903、VOD/PGC「更多」行序 906→902→903→908→911；仅反馈提交端点 / 表单字段仍未证实（FEEDBACK / KEFU 延后） |

## 5. 部署待办

- round-014 APK（`2e44112d…`）未入电视：部署尝试 BLOCKED（电视
  `192.168.15.127:5555` offline，`docs/e2e/evidence/tv-deploy-round014.md`）。
  待物理唤醒电视后重跑 `tools/tv-e2e/tvconnect.sh` → push → sha256 校验 →
  TCL 静默安装 → 轮询核验 → 拉回四重校验；电视当前仍为 round-011 APK。
  round-014 另有一次重试（2026-12-22 23:20–23:22，§7）：两轮各等待 45s
  仍 `offline`，结论仍 BLOCKED、未安装。
- round-015 APK（`dde75393…`，7,785,557 B）部署亦 BLOCKED（2026-12-23
  00:33–00:34，`docs/e2e/evidence/tv-deploy-round015.md`：两轮 `tvconnect.sh`
  均因跳板机 `weather` ssh 超时 / `tailscale` offline 未建隧道，未安装）；
  电视当前仍为 round-011 APK。
- round-017 APK（`bf3ba760…`，7,801,235 B）TV 部署记录
  `docs/e2e/evidence/tv-deploy-round017.md`（2026-12-23 01:45–01:46，两轮
  `tvconnect.sh` 均因跳板机 `weather` ssh 超时 / `tailscale` offline 未建隧道，
  **BLOCKED**、未安装）；电视当前仍为 round-011 APK。
- round-018 APK（`c837af07…`，7,818,048 B）TV 部署记录
  `docs/e2e/evidence/tv-deploy-round018.md`（2026-12-23 02:47–02:48，
  跳板机 `weather` 离线，**BLOCKED**、未安装，只读引用）；round-014/015/017
  均 BLOCKED，电视当前仍为 round-011 APK。
- round-020 APK（`1e526fc7…`，7,847,065 B）TV 部署记录
  `docs/e2e/evidence/tv-deploy-round020.md`（2026-12-23 03:41，
  跳板机 `weather` 离线，**BLOCKED**、未安装，只读引用）；电视当前仍为
  round-011 APK。
- round-021 APK（`64a6abb6…`，7,857,671 B）无 TV 部署记录；round-022
  APK（`b03c16ee…`，7,857,742 B）TV 部署记录
  `docs/e2e/evidence/tv-deploy-round022.md`（2026-12-23 04:42，
  跳板机 `weather` 离线，**BLOCKED**、未安装，只读引用）；电视当前仍为
  round-011 APK。
- round-023 APK（`4a78a378…`，7,874,455 B）与 round-024 APK
  （`fdf2d6d9…`，7,873,695 B）无 TV 部署记录；round-025 APK
  （`e0b6a337…`，7,873,586 B）部署由另一成员尝试
  （`docs/e2e/evidence/tv-deploy-round025.md` 可能刚生成，只读引用、
  本节未修改；文件不存在时不虚构结论）；电视当前仍为 round-011 APK。
- round-026 APK（`91dbb202…`，7,873,593 B）TV 部署记录
  `docs/e2e/evidence/tv-deploy-round026.md`（2026-12-23 06:54，
  跳板机 `weather` 离线，**BLOCKED**、未安装，只读引用）；电视当前仍为
  round-011 APK。
- round-027 APK（`883d64b4…`，7,874,442 B）TV 部署记录
  `docs/e2e/evidence/tv-deploy-round027.md`（2026-12-23 07:19，
  跳板机 `weather` 离线，**BLOCKED**、未安装，只读引用）；电视当前仍为
  round-011 APK。
- round-028 APK（`6e750a3a…`，7,874,553 B）TV 部署由另一成员尝试
  （`docs/e2e/evidence/tv-deploy-round028.md`，2026-12-23 07:45，
  跳板机 `weather` 离线，BLOCKED、未安装，只读引用、本节未修改）；电视当前仍为
  round-011 APK。
- round-029 APK（`6640d5aa…`，7,874,556 B）无 TV 部署记录；round-030
  APK（同 sha256 `6640d5aa…`，7,874,556 B，与 round-029 完全一致）TV
  部署由另一成员尝试（`docs/e2e/evidence/tv-deploy-round030.md`，2026-12-23 08:26，
  跳板机 `weather` 离线，**BLOCKED**、未安装，只读引用、本节未修改）；
  电视当前仍为 round-011 APK。
- round-031 APK（`c8c8eabe…`，7,875,290 B）无 TV 部署记录；round-032
  APK（`d46f10d9…`，7,875,339 B）TV 部署由另一成员尝试
  （`docs/e2e/evidence/tv-deploy-round032.md`，2026-12-23 09:12–09:13，
  **BLOCKED**：跳板机 `weather` 离线，未安装，只读引用、本节未修改）；
  电视当前仍为 round-011 APK。
- TV 播放保位修复用户复测待定（round-011 已装电视）。

## 6. 派工建议

1. P0 先行：`access_key` 取证通道（解锁 §2 大部分与 §1 剩余项的数据实测；
   WebView 宿主已完成）。
2. P1 可并行：§1 中剩余本地可实现的播放器检测完整页（code 12 目前仅
   uri 门控）。通知中心 code 14、播放器 903、版本升级 code 1、设置页
   code 0 / 13、播放实验室 code 6、WatchLater 与 HelpFeedback type1/3
   展示版已分别随 Phase 2b / Round 5 / Round 6 / Round 7 / Round 8
   完成。help_feedback FEEDBACK / KEFU 提交端点不可做（端点未证实）。
3. P2 待数据 / 不派：vip_buy / coupon 与 `cl_my_asset` → `/coupon` 数据、
   `his_favo_guide_model` / 登录 `signQuery` 与短信真机验证；版本升级延后项
   （品牌旁路 / 自动检查 / `patch` / `is_push` / `is_gray` / `policy` 语义）；
   设置页未实现子项（播放其余行、隐私 `home_switch` / 注销账号）；播放实验室
   远程 / TopSpeed 延后项；已登录 `switch_account` 账号管理**不建议实现**
   （reviewer-57：退出登录红线、无多账号凭据库）；change_mode（code 8）
   **不派工待 `access_key`**（reviewer-57/63：官方切换为服务端 POST / 扫码）；
   container_hot 目标 URI 未证实**不派**（Round 11 Cookie 态 follow -400；Round 13 仍待 `access_key`）；
   收藏容器 `container_favorite_v2` 已随 Round 13 完成（Cookie 收藏夹 API 门控
   + TV-only cheese，见 §2 / §7.10）；
   WatchLater 容器可见性已在 Cookie 态实测，TV `access_key` 态仍待实测。
4. 每轮结束：E2E 26 步回归（round-029~032；round-026~028 为 25 步，round-023~025 为 23 步）+ 单测全绿 + reviewer APPROVE 后方可关闭对应条目。

## 7. 验证状态（2026-12-23，Phase 2 首批）

- 代码：commit `a8b5fb7`（父 `ae77171`）；`isImplementedCode={4,5,7,11,12,15}`，
  code 16 已过滤；WebView 宿主 + H5Url、NetDiagnosis、HelpFeedback、code 12
  uri 门控、Mine 集成清单见 `docs/alignment/RESOLUTION.md` §1.2。
- 审查：reviewer-33（WebView）APPROVE；reviewer-34（NetDiag）REJECT →
  整改 → reviewer-36 APPROVE；reviewer-35（HelpFeedback）REJECT → 整改 →
  reviewer-37 REJECT → 整改 → reviewer-38 APPROVE。
- 单测：**818/0/0/0**（含 `NetDiagnosisTest` 34、`HelpFeedbackTest` 22、
  `MinePageTest` 36）；工具 selftest `run_round.py` **412/412**、
  `pngstat.py` 12/12。
- E2E round-015：19 步 **PASS 17 / FAIL 0 / UNVERIFIED 2**（step03 / step07
  数据态），断言 P104 / F0 / U2，`defects.json` 0 个缺陷；APK 7,785,557 B，
  sha256 `dde75393cf0280d7ac2c13ccb316edcc7b69ffc0e616780a78e3d16775a93168`。
  Phase 2 补充实测（`docs/e2e/rounds/round-015/evidence/phase2-supplement.md`，
  `phase2-dumps/`、`phase2-shots/`）：code 5 网络诊断四段「正常」→「网络一切
  正常哦~」、code 11 帮助与反馈 7 tabs 首 tab 安全占位、code 7 权限信息 →
  `ScrollableWebViewActivity` 加载、code 15 项目指引 → `WebViewActivity`
  加载，均无崩溃；实际官方文案 code7=「权限信息」、code15=「项目指引」。
- 部署：round-014 两次尝试 BLOCKED；round-015 部署亦 BLOCKED（2026-12-23
  00:33–00:34，跳板机 `weather` 离线，两轮未安装，见 §5）；电视当前仍为
  round-011 APK。

## 7.1 验证状态（2026-12-23，Phase 2b）

- 代码：commit `16f0abf`（父 `31ed8e6`）；`isImplementedCode={4,5,7,11,12,14,15}`，
  code 16 仍过滤；播放器 903（直播 46 更多 901→903、VOD/PGC 更多行序
  906→902→903→908→911，暂停 + `startActivityForResult(HelpFeedbackActivity, 0x3040)`）
  与 `NotificationCenterActivity`（code 14）清单见
  `docs/alignment/RESOLUTION.md` §1.3。
- 审查：reviewer-39 / 41（play 903）REJECT → 整改 → reviewer-41 REJECT
  （启动异常）→ fix2 → reviewer-43 APPROVE；reviewer-40 / 42 / 44（通知）
  REJECT → fix → reviewer-42 REJECT（code 小数）→ fix2 → reviewer-44 APPROVE。
- 单测：**843/0/0/0**（60 个 XML；较 round-015 的 818 增长 +25）。
- E2E round-016：19 步 **PASS 16 / FAIL 1 / UNVERIFIED 2**（断言 P103/F1/U2，
  exit 1），唯一 FAIL 为 step00 `network_reachability` 环境瞬断
  （`EMU-00-network-reachability`）；无完整 REPORT.md，留档 summary/defects/
  asserts/dumps 与部分 `evidence/phase2b-supplement*.md`。
- E2E round-017：19 步 **PASS 17 / FAIL 0 / UNVERIFIED 2**（step03 / step07
  数据态），断言 P104 / F0 / U2，`defects.json=[]`，exit 0；APK 7,801,235 B，
  sha256 `bf3ba76082249000c64432e1d6ea992e9f995fd3d9487a6585d329558228032a`。
  Phase 2b 补充实测（`docs/e2e/rounds/round-017/evidence/phase2b-supplement.md`）：
  通知中心直启两 Tab 均可达（系统通知 3 条真实数据 / 预约提醒空态「暂无通知」，
  未从 Mine 网格进入因官方 fallback 不含 14）；903 经 VOD 设置面板 → 更多 →
  问题反馈第 3 次尝试成功到达 `HelpFeedbackActivity`，按键导航不稳如实记录。
- 部署：round-017 TV 部署 **BLOCKED**（2026-12-23 01:45–01:46，见 §5）；电视当前仍为 round-011 APK。

## 7.2 验证状态（2026-12-23，Round 5）

- 代码：commit `df8e86e`（父 `8842274`）；官方 fallback 文案修正
  （code 4 关于我们 / 6 播放实验室 / 7 协议&隐私保护 / 8 模式切换 / 12
  播放检测 / 15 扫码投屏 / 16 TV 助手）+ 版本升级 code 1（副文案
  `tv_prompt` + `GET /x/tv/upgradeV2` 检查 + `UpgradeActivity` 弹窗
  下载安装），`isImplementedCode={1,4,5,7,11,12,14,15}`，code 16 仍过滤；
  有意简化与延后项见 §1 code 1 行与 `RESOLUTION.md` §1.4。
- 审查：文案修正 reviewer-49 复核；版本升级 reviewer-49 REJECT → fix →
  reviewer-51 APPROVE；E2E step19/20 reviewer-48 REJECT → 整改 →
  reviewer-50 APPROVE。
- 单测：**862/0/0/0**（62 个 XML；较 Phase 2b 的 843 增长 +19）。
  工具 selftest `run_round.py` **429/429**、`pngstat.py` 12/12。
- E2E round-018（21 步，2026-12-23 02:32–02:41，546s）：**PASS 19 /
  FAIL 0 / UNVERIFIED 2**（step03 / step07 数据态），断言 P120 / F0 / U2，
  `defects.json=[]`，exit 0；step19 `mine-phase2-pages` PASS（P10）、
  step20 `notification-center-direct` PASS（P6）；APK 7,818,048 B，
  sha256 `c837af07195cc2c09f8367f11c8955d25eb45eeb6eee1844dfcf8d0be29c274c`。
  升级补充实测（`docs/e2e/rounds/round-018/evidence/upgrade-supplement.md`）：
  「版本升级」行在场、无 server `version` 数据时 `tv_prompt` GONE；
  tap 发出 `GET upgradeV2` 返回空 → 日志「接口数据为空」→ 前台仍
  `MineActivity`、无 `UpgradeActivity`、无崩溃；Toast 未捕获如实记录。
- 部署：round-018 TV 部署 **BLOCKED**（2026-12-23 02:47–02:48，跳板机
  `weather` 离线，未安装，见 §5）；round-014/015/017 均 BLOCKED，电视当前
  仍为 round-011 APK。

## 7.3 验证状态（2026-12-23，Round 6）

- 代码：commit `f795500`（父 `be0bd92`）；`SettingActivity`（code 0 / 13，
  左栏四 tab：播放设置子集 / 隐私服务端列表 + 立即提交 / 高级个性化推荐
  + `global_config` / 分区管理复用 `RegionManageActivity`）与 Mine 未登录
  态统一登录谓词，`isImplementedCode={0,1,4,5,7,11,12,13,14,15}`；
  code 16 仍过滤。清单见 `docs/alignment/RESOLUTION.md` §1.5。
- 审查：Setting 页 reviewer-46 规格 → worker-setting-page → reviewer-53
  **REJECT**（提交体形状、pane 重入缓存、tab3 初始、guest 脱敏、低项）→
  worker-setting-page-fix → reviewer-54 **APPROVE**；Mine 未登录态
  worker-mine-login-state → reviewer-55 **REJECT**（`AuthSession.isLogin()`
  生产恒 false 误判）→ worker-mine-login-state-fix → reviewer-56
  **APPROVE**。reviewer-52 其它结论：直播菜单 type=41 官方存在且 app 一致
  无需改；营销气泡落点 `MineActivity` 系无 `VipActivity` 的代理（P3 保持）。
- 单测：round-019 **885/0/0/0**（63 个 XML；较 Round 5 的 862 增长 +23，
  Setting 修复版、未含最终登录谓词修复）→ round-020 **887/0/0/0**
  （63 个 XML；+2）。工具 selftest `run_round.py` **429/429**、
  `pngstat.py` 12/12。
- E2E round-019（21 步，2026-12-23 03:13–03:22，547s）：**PASS 19 /
  FAIL 0 / UNVERIFIED 2**（step03 / step07 数据态），断言 P120 / F0 / U2
  （122 条），`defects.json=[]`，exit 0；APK 7,846,816 B，sha256
  `b8cbebf9cca40c72ed13f3a04c4bcca7e009fc05d3bd3c895425314adb163413`。
  Setting 补充实测（`docs/e2e/rounds/round-019/evidence/setting-supplement.md`）：
  Mine tap「设置」→ `SettingActivity` 四 tab；播放设置清晰度 720P、
  在线人数开启只读；隐私加载成功（同步历史记录 / 展示收藏记录均开启）；
  高级个性化推荐开启 + 服务端说明文字，点关闭弹出确认框选「保持现状」；
  分区管理 → `RegionManageActivity` → BACK 返回；已登录 `switch_account`
  tap no-op；无崩溃。
- E2E round-020（最终验收，21 步，2026-12-23 03:27–03:36，539s）：
  **PASS 19 / FAIL 0 / UNVERIFIED 2**，断言 P120 / F0 / U2，`defects.json=[]`，
  exit 0；APK 7,847,065 B，sha256
  `1e526fc70ea0a39ca1c78ab2a58a6b5fee48b6f675384da713306e4772f01e33`。
  轻量补充核验（`docs/e2e/rounds/round-020/evidence/smoke-supplement.md`）：
  `SettingActivity` 四 tab、隐私加载 2 项、已登录 `switch_account` no-op、
  无崩溃；完整四 tab 实测引用 round-019。
- 部署：round-020 TV 部署 **BLOCKED**（2026-12-23 03:41，跳板机
  `weather` 离线，未安装，见 `docs/e2e/evidence/tv-deploy-round020.md`，
  只读引用）；round-014/015/017/018 均 BLOCKED，
  电视当前仍为 round-011 APK。剩余：mode（code 8）、`player_check` 完整页、
  HelpFeedback type1/3（FEEDBACK / KEFU）提交端点、
  myinfo / combine 实测、vip / coupon、已登录 `switch_account` 账号管理页、
  watch_later / hot 点击、`his_favo_guide_model`。

## 7.4 验证状态（2026-12-23，Round 7）

- 代码：commit `97b70e8`（父 `ede5b45`）；`PlayerLabActivity`（code 6，仅
  本地项：倍速 / 4K 三 chip 自动-开启-关闭写 `lab_speed` / `lab_4k` /
  `lab_interaction` prefs、reset `{-1,-1,0}`、BACK 脏检查对话框、原地更新
  保持焦点）+ E2E 工具 22 步（step21 `setting-pages`），`isImplementedCode`
  更新为 `{0,1,4,5,6,7,11,12,13,14,15}`；code 16 仍过滤。清单见
  `docs/alignment/RESOLUTION.md` §1.6。
- 审查：reviewer-57 规格 → reviewer-59 **REJECT**（焦点丢失 / 次要）→
  worker-playerlab-fix → reviewer-61 **REJECT**（残留 else
  `notifyDataSetChanged`）→ worker-playerlab-fix2 → reviewer-62 **APPROVE**；
  step21 reviewer-58 **REJECT**（负例 dump 队列错位等）→ worker-harness-014-fix
  → reviewer-60 **APPROVE**。reviewer-57 剩余建议见 §1 code 8 行、§2
  `switch_account` / watch_later / hot 行。
- 单测：**907/0/0/0**（64 个 XML；较 Round 6 的 887 增长 +20）。工具
  selftest `run_round.py` **443/443**（较 429 增长 +14，含修正）、
  `pngstat.py` 12/12。
- E2E round-021（22 步，2026-12-23 04:14–04:23）：**PASS 20 / FAIL 0 /
  UNVERIFIED 2**（step03 / step07 数据态），断言 P130 / F0 / U2（132 条），
  `defects.json=[]`，exit 0；step21 `setting-pages` PASS（P10）；APK
  7,857,671 B，sha256
  `64a6abb64df86444085e98819cd6cc995157a686ce643ee2a53d85820cf8d634`。
  PlayerLab 补充实测（`docs/e2e/rounds/round-021/evidence/playerlab-supplement.md`）：
  Mine tap 播放实验室→倍速 / 4K 自动→tap 开启→BACK 弹提示 / 确定 /
  重新设置→重新设置仅关框保留开启→恢复默认配置回自动→BACK 直接回 Mine
  无对话框；prefs 回到 `-1` / `-1` / `0`。
- E2E round-022（最终验收，22 步，2026-12-23 04:28–04:38）：**PASS 20 /
  FAIL 0 / UNVERIFIED 2**，断言 P130 / F0 / U2，`defects.json=[]`，
  exit 0；907 单测（64 XML）；APK 7,857,742 B，sha256
  `b03c16ee18af2bea884ec5d5bd794af01d25671763b211760dfea059434dc885`。
  轻量 smoke（`docs/e2e/rounds/round-022/evidence/smoke-supplement.md`）：
  Mine→播放实验室→标题 / 行齐备、prefs 未变、BACK 直接回 Mine（无对话框）
  →Main。
- 部署：round-021 无 TV 部署记录；round-022 TV 部署 **BLOCKED**
  （2026-12-23 04:42，跳板机 `weather` 离线，未安装，见
  `docs/e2e/evidence/tv-deploy-round022.md`，只读引用）；
  round-014/015/017/018/020 均 BLOCKED，电视当前仍为 round-011 APK。
  剩余：mode（code 8）、`player_check` 完整页、HelpFeedback type1/3
  提交端点、myinfo / combine 实测、vip / coupon、已登录 `switch_account`
  账号管理页（不建议实现）、watch_later 极简页 / hot 点击（未证实不派）、
  `his_favo_guide_model`、播放实验室远程 / TopSpeed 延后项。

## 7.5 验证状态（2026-12-23，Round 8）

- 代码：commit `a737a86`（父 `9cea277`）；`WatchLaterActivity` /
  `WatchLaterLogic`（`/x/tv/to_views` 分页 ps=100、4 列网格、触底分页
  防重入、首屏 loading/空/错 + 重试、点击 `EXTRA_AID` 或 Toast）与
  HelpFeedback type1/3 展示版（无提交；6 分类 + `short_feedback_docs`
  首条匹配 + `HtmlCompat` + 双 QR；type3 标题 → QR → 设备信息 →
  「扫码反馈问题」+ `feed_link`）；E2E 工具扩至 23 步（step22
  `player-lab-page`）。`isImplementedCode` 不变（容器点击 + code 11
  展示补齐，非新 setting code）。清单见 `docs/alignment/RESOLUTION.md` §1.7。
- 审查：WatchLater reviewer-66 **APPROVE**；HelpFeedback reviewer-67
  APPROVE（小项）→ worker-help-display-fix → reviewer-68 APPROVE →
  round-024 实测零宽 / HTML 直显 → worker-help-display-fix2 →
  reviewer-69 **APPROVE**；step22 reviewer-64 **REJECT**（假 PASS /
  轮询等）→ worker-harness-015-fix → reviewer-65 **APPROVE**。
  reviewer-57/63 结论：change_mode 不实现待 `access_key`、AccountManager
  不建议、HelpFeedback 展示版无提交、container_hot 未证实不派。
- 单测：round-023 **936/0/0/0** → round-024 **940/0/0/0** → round-025
  **941/0/0/0**（均 65 个 XML；type1-fix-verify 中间态已记 941，与
  round-025 新鲜重跑一致）。工具 selftest `run_round.py` **459/459**
  （较 443 增长 +16）、`pngstat.py` 12/12。
- E2E round-023（23 步，2026-12-23 05:16–05:26）：**PASS 21 / FAIL 0 /
  UNVERIFIED 2**（step03 / step07 数据态），断言 P140 / F0 / U2，
  `defects.json=[]`，exit 0；APK 7,874,455 B，sha256
  `4a78a378a2b08a9043da23ade72c822ff241d76acff96eaf829e7b29b1a76ce6`。
  补充实测（`evidence/phase2c-supplement.md`）：WatchLater 直启
  `cards=2`；Mine 容器无 `access_key` 不渲染；type1 `GridLayout.spec(-1)`
  渲染崩溃 + 手动点选进程崩溃、冷态直启 `Prefs.init` 崩溃（E2E 23 步
  期间 dropbox 增量 0，补充实测新增 2 条遗留）。
- E2E round-024（23 步，2026-12-23 05:38–05:48）：**PASS 21 / FAIL 0 /
  UNVERIFIED 2**，断言 P140 / F0 / U2，`defects.json=[]`，exit 0；
  APK 7,873,695 B，sha256
  `fdf2d6d97ade5cd97b6647e09362efab3701d5c8e83f32a8a05439584a8e45bc`。
  补充复测（`evidence/phase2c-recheck.md`）：崩溃已修、冷态直启 PASS、
  type3 PASS；type1 6 分类仍零宽不可切换、doc HTML 直显（残留缺陷）；
  WatchLater 直启 `cards=0`（数据态）。fix2 验证（`evidence/type1-fix-verify.md`）：
  6 分类非零宽（378/379 px）、tap「音画不同步」doc 更新、HTML 正常、
  941/941、无新增崩溃。
- E2E round-025（最终验收，23 步，2026-12-23 06:02–06:12）：**PASS 21 /
  FAIL 0 / UNVERIFIED 2**，断言 P140 / F0 / U2，`defects.json=[]`，
  exit 0；APK 7,873,586 B，sha256
  `e0b6a33739152cad3f0ae158496dfcc7964ff5a251981c101368d349ce5c1a77`。
  type1 轻量复核（`evidence/type1-recheck.md`）：6 分类非零宽
  （378/379 px）、切换「音画不同步」doc 更新、HTML 正常、冷启 COLD
  成功、dropbox 2→2 无新增崩溃。
- 部署：round-023 / round-024 无 TV 部署记录；round-025 部署由另一
  成员尝试（`docs/e2e/evidence/tv-deploy-round025.md` 可能刚生成，
  只读引用、本节未修改；文件不存在时不虚构结论）；round-022 亦
  BLOCKED，电视当前仍为 round-011 APK。
  剩余：change_mode（code 8，待 `access_key`）、WatchLater 容器可见性
  （待 `access_key` 数据）、help 提交（不可做）、已登录 `switch_account`
  账号管理（不建议实现）、vip / coupon 与 `cl_my_asset` → `/coupon`、
  myinfo / combine 实测、`his_favo_guide_model`、`container_hot`
  （未证实不派）、播放器检测完整页（code 12 仅 uri 门控）。

## 7.6 验证状态（2026-12-23，Round 9）

- 代码：commit `13f161c`（父 `db2f94b`）；仅 E2E 工具改动
  （`tools/emulator-e2e/run_round.py`：新增 step23 `watch-later-page`、
  step24 `help-feedback-panels`），app 代码 / 单测未改；
  `isImplementedCode` 不变。清单见 `docs/alignment/RESOLUTION.md` §1.8。
- 审查：step23/24 reviewer-71 **REJECT**（type3 无滚动假 FAIL、
  type1 doc 异步假 PASS、`_kefu_missing` 无屏内判据等）→
  worker-harness-016-fix → reviewer-72 **APPROVE**；reviewer-70
  TRI 阻塞项复查（vectr #1581）：type 常量十六进制纠正、TRI-06
  已实现、其余阻塞项最新链路与共同根因（web playurl 无
  `AutoPlayCard`/`clip`）、下一步 P1 TV playurl / `AutoPlayCard` 探针。
- 单测：**941/0/0/0**（65 个 XML，与 round-025 一致，新鲜重跑）。
  工具 selftest `run_round.py` **480/480**（原 459 + 21）、
  `pngstat.py` 12/12；`--list` 共 25 步（00–24）。
- E2E round-026（25 步，2026-12-23 06:39–06:50，649s）：**PASS 23 /
  FAIL 0 / UNVERIFIED 2**（step03 / step07 数据态），断言 P150 / F0 /
  U2（152 条），`defects.json=[]`，exit 0；step23 `watch-later-page`
  PASS（4/0/0，kind=list）；step24 `help-feedback-panels` PASS
  （6/0/0：6 分类宽 > 0、切「音画不同步」doc 变化、type3 滚动 1 次
  后设备信息 4 行可见）；dropbox 2→2 无新崩溃。APK 7,873,593 B，
  sha256 `91dbb202515cd4a7dcec41af7e1932624e750136131ed0de6f438fd5b1766ddc`；
  与 round-025 `e0b6a337…` 的差异仅 `META-INF/version-control-info.textproto`
  git revision（`9cea277` → `db2f94b`），dex / 资源不变。
- 部署：round-026 TV 部署 **BLOCKED**（2026-12-23 06:54，跳板机
  `weather` 离线，未安装，见 `docs/e2e/evidence/tv-deploy-round026.md`，
  只读引用）；电视当前仍为 round-011 APK。
  剩余：TRI-05/09/10/11/12/14/15/16 阻塞（P1 TV playurl /
  `AutoPlayCard` 探针解锁 39/42/53/59/907，15/12/05/59 维持阻塞）；
  change_mode（code 8，待 `access_key`）、WatchLater 容器可见性
  （待 `access_key` 数据）、help 提交（不可做）、已登录
  `switch_account` 账号管理（不建议实现）、vip / coupon 与
  `cl_my_asset` → `/coupon`、myinfo / combine 实测、
  `his_favo_guide_model`、`container_hot`（未证实不派）、播放器检测
  完整页（code 12 仅 uri 门控）。

## 7.7 验证状态（2026-12-23，Round 10）

- 代码：commit `7721f9a`（父 `2ab3408`）；reviewer 次要项收口
  （worker-ui-polish）：HelpFeedback 分类新增
  `res/drawable/bg_feedback_category.xml` selector（selected / focused
  粉色填充 + 描边，替换 `bg_acct_btn`）；`WatchLaterLogic.hasMore`
  加 `page.num<=0` 边界守卫（退回 total / 满页口径）；`WatchLaterActivity`
  loading 显示 `R.string.loading`；`MineActivity` 注释更新。新增 2 测试
  （`HelpFeedbackTest` / `WatchLaterTest`）。审查：reviewer-75
  **APPROVE**。清单见 `docs/alignment/RESOLUTION.md` §1.9。
- reviewer-73 TV playurl / `AutoPlayCard` 取证（vectr #1594）：纠正
  §4「TV playurl 下发 `AutoPlayCard`」口径——39/42/53/59 来自独立链路
  `GET /x/tv/card/view_v2` 的 `AutoPlayCard`（`pgc_ext` /
  `ugc_ext.up_ext.live_room` / `ad_ext.blue_link_ad` /
  `purchase_entry`），无 TV `access_key` 时阻塞（TV 族 Web Cookie
  恒 -101）；907 来自 `GET /x/tv/playurl` 的 `data.clip`，待游客态
  探针判定。下一步 P1：`fetchTvCardView`（必带 `access_key`）与
  `fetchTvPlayUrlMeta` 游客态 `data.clip` 探针；优先级 42 → 907 →
  39 → 53 → 59。
- 单测：**943/0/0/0**（65 个 XML，round-026 的 941 + 2，新鲜重跑）。
  工具 selftest `run_round.py` **480/480**、`pngstat.py` 12/12；
  `--list` 共 25 步（00–24）。
- E2E round-027（25 步，2026-12-23 07:04:42→07:15:19，637s）：
  **PASS 23 / FAIL 0 / UNVERIFIED 2**（step03 / step07 数据态），
  断言 P150 / F0 / U2（152 条），`defects.json=[]`，exit 0；
  step19/20/21/22/23/24 全部保持 PASS；dropbox 2→2 无新崩溃。
  APK 7,874,442 B，sha256
  `883d64b422a04f087da3e76f94d49d1771d205cf5e87830148ee471319cf6012`；
  与 round-026 `91dbb202…` 不同（+849 B，含本轮源码变更）。
  轻量冒烟（`rounds/round-027/evidence/ui-polish-smoke.md`）：HelpFeedback
  「快捷反馈」6 分类宽 378–379 px、初始「播放卡顿」`selected=true`、
  点「音画不同步」`selected` 转移、截图目视粉色选中背景、无崩溃。
- 部署：round-027 TV 部署 **BLOCKED**（2026-12-23 07:19，跳板机
  `weather` 离线，未安装，见 `docs/e2e/evidence/tv-deploy-round027.md`，
  只读引用）；电视当前仍为 round-011 APK。
  剩余：TRI-05/09/10/11/12/14/15/16 阻塞（两个 P1 探针：`fetchTvCardView`
  解锁 39/42/53/59、游客态 `fetchTvPlayUrlMeta` 解锁 907；15/12/05
  维持阻塞、59 涉资金不做假入口）；change_mode（code 8，待
  `access_key`）、WatchLater 容器可见性（待 `access_key` 数据）、help
  提交（不可做）、已登录 `switch_account` 账号管理（不建议实现）、vip /
  coupon 与 `cl_my_asset` → `/coupon`、myinfo / combine 实测、
  `his_favo_guide_model`、`container_hot`（未证实不派）、播放器检测
  完整页（code 12 仅 uri 门控）。

## 7.8 验证状态（2026-12-23，Round 11）

- 代码：commit `ecd8afe`（父 `df1eebf`）；Mine Cookie 数据门控统一登录
  谓词（`MineActivity.loadData`：`loggedIn = MinePageLogic.isLoggedIn(
  AuthSession.isLogin(), TvAuthStore.isValid())`；`accessKey` TV 有效取
  真 key、否则 `""`；6 个 fetch 全部在 `if (loggedIn)` 内，未登录不调、
  Cookie 态空 key + `AuthSession` Cookie；回调 `isStale` 守卫；
  `applyVipBar` 已用统一谓词）+ `MineActivity.onCreate` 首行补
  `Prefs.init(this)` 修冷启崩。`isImplementedCode` 不变。清单见
  `docs/alignment/RESOLUTION.md` §1.10。
- 审查：worker-mine-cookie-probe → reviewer-76 **APPROVE**。
- 6 接口实测（模拟器 Web Cookie，uname=lsCoco，无 `access_key`，空 key
  调用，`docs/e2e/evidence/mine-cookie-auth-probe.md`）：myinfo code=0
  （UID 9261535 / Lv.6）；combine code=0（`vip_bar` 出现）；personal_center
  code=0（服务端绑定，版本升级副文案「已是最新版本」，10 项 title 与
  fallback 一致）；to_views code=0（稍后再看容器可见）；cheese
  code=0 data 空（收藏容器隐藏，该账号无 cheese 收藏）；follow
  (follow_type=1) **-400**（最近常看容器隐藏）。`TEMP-PROBE` 实读后已
  撤除，撤除后最终构建复验 6 个 GET 全部发出、无 rejected / FATAL。
- 单测：**944/0/0/0**（65 个 XML；round-027 的 943 + 1 新增
  `MinePageTest.loadDataGatesOnUnifiedLoginWithEmptyAccessKeyForCookieState`）。
  工具 selftest `run_round.py` **480/480**、`pngstat.py` 12/12。
- E2E round-028（25 步，2026-12-23 07:30:45→07:41:31，646s）：
  **PASS 23 / FAIL 0 / UNVERIFIED 2**（step03 / step07 数据态），断言
  P150 / F0 / U2（152 条），`defects.json=[]`，exit 0；step04 / 19 /
  20 / 21 / 22 / 23 / 24 全部保持 PASS；APK 7,874,553 B，sha256
  `6e750a3a68c2941d16502b72068f0bcc2861c517b70f38e30117e7c446c41315`
  （与 round-027 `883d64b4…` +111 B）；dropbox 基线 3（含 23:25:36
  既有条目）全程 3→3 无新增。Mine 数据补证
  （`rounds/round-028/evidence/mine-data-supplement.md`）：冷态直启
  MineActivity COLD 372ms 不崩；`info_bar` lsCoco / Lv.6 / UID 9261535；
  `vip_bar` 三元素；仅 `container_watch_later` 在场（收藏 / 热门 / 资产
  0）；点稍后再看 → `WatchLaterActivity` list 态 `cards=2 total=2
  hasMore=false`；BACK 回 Mine；logcat 无 `FATAL EXCEPTION`。
- 部署：round-028 TV 部署 **BLOCKED**（2026-12-23 07:45，跳板机
  `weather` 离线，未安装，见 `docs/e2e/evidence/tv-deploy-round028.md`，
  只读引用、本节未修改）；round-027
  亦 BLOCKED，电视当前仍为 round-011 APK。
  剩余：TRI-05/09/10/11/12/14/15/16 阻塞（两个 P1 探针见 §7.7）；
  change_mode（code 8，待 `access_key`）；follow Cookie 态 -400 与 cheese
  空数据（TV `access_key` 态仍待实测）；help 提交（不可做）；已登录
  `switch_account` 账号管理（不建议实现）；vip / coupon 与
  `cl_my_asset` → `/coupon`；`his_favo_guide_model`；`container_hot`
  （未证实不派）；播放器检测完整页（code 12 仅 uri 门控）。

## 7.9 验证状态（2026-12-23，Round 12）

- 代码：commit `5bde845`（父 `09aa39f`）；`MinePageTest` 门控补强
  （6 个 fetch 逐个断言位于 `if (loggedIn)` 内、else 不含；
  `super.onCreate < Prefs.init < loadData` 顺序）+ E2E 工具扩至 **26
  步**（step25 `mine-cookie-data`：有界轮询 ≤6s 等 `info_bar` 屏内 +
  `tv_uid` 匹配 `UID\s*\d+`（裸 UID→FAIL）+ `vip_bar` 屏内 + `container_watch_later`
  屏内；容器中心 tap → `WatchLaterActivity` 复用 `_watchlater_state`
  终态 → BACK 回 Mine → 升级提示 `tv_prompt` DOWN 逐发滚动 ≤12 次 →
  清理回 Main；全程屏内门控、禁盲 CENTER）。`isImplementedCode`
  不变；app 生产代码自 round-028 未改。清单见
  `docs/alignment/RESOLUTION.md` §1.11。
- 审查：step25 reviewer-77 **REJECT**（`vip_bar` INVISIBLE 假 PASS
  致命、滚动 6 次不足、末次 dump 失败用旧 root、README 漂移）→
  worker-harness-017-fix 整改（vip 判据改为 `vip_bar` 屏内且
  `vip_buy_btn` 文案非空——立即开通 / 立即续费；滚动 ≤12；末次 dump
  重 dump）→ reviewer-78 **APPROVE**。
- 单测：**944/0/0/0**（65 个 XML；仅 `MinePageTest` 语句补强，测试数
  不变）。工具 selftest `run_round.py` **492/492**（原 489 + 3）、
  `pngstat.py` 12/12。
- E2E round-029（26 步，2026-12-23 07:57:58→08:09:14，676s）：
  **PASS 24 / FAIL 0 / UNVERIFIED 2**（step03 / step07 数据态），断言
  P158 / F0 / U2（160 条），`defects.json=[]`，exit 0；APK 7,874,556 B，
  sha256 `6640d5aa2641aceddf13c7f4352c5e6a44411836eeee241b34fcaecd82d86142`
  （与 round-028 `6e750a3a…` +3 B，生产代码未改）；selftest 489/489
  （旧版工具）；step25 PASS（P8/F0/U0，20s）：`tv_uid='UID 9261535'`、
  `vip_buy_btn` 在场、watch later kind=list、升级提示「已是最新版本」；
  dropbox 3→3 无新增。
- E2E round-030（26 步，2026-12-23 08:12:18→08:23:35）：**最终验收**
  （最终工具 selftest 492/492），同款 APK 与 round-029 **完全一致**
  `6640d5aa…`；**PASS 24 / FAIL 0 / UNVERIFIED 2**，断言 P158 / F0 /
  U2，`defects.json=[]`，exit 0；step25 PASS（P8）：新判据
  `vip_buy_btn='立即开通'` 非空、`tv_uid='UID 9261535'`、kind=list、
  升级提示下滚 2 次命中「已是最新版本」；dropbox 3→3 无新增。
- 部署：round-029 无 TV 部署记录；round-030 部署由另一成员尝试
  （`docs/e2e/evidence/tv-deploy-round030.md`，2026-12-23 08:26，
  跳板机 `weather` 离线，**BLOCKED**、未安装，只读引用、本节未修改）；电视当前仍为
  round-011 APK。剩余：TRI-05/09/10/11/12/14/15/16 阻塞（两个 P1
  探针见 §7.7）；change_mode（code 8，待 `access_key`）；follow Cookie
  态 -400 与 cheese 空数据（TV `access_key` 态仍待实测）；help 提交
  （不可做）；已登录 `switch_account` 账号管理（不建议实现）；vip /
  coupon 与 `cl_my_asset` → `/coupon`；`his_favo_guide_model`；
  `container_hot`（未证实不派）；播放器检测完整页（code 12 仅 uri
  门控）；Mine Cookie 数据已获 step25 E2E 自动化覆盖，TV `access_key`
  态仍待实测。

## 7.10 验证状态（2026-12-23，Round 13）

- 代码：commit `0ac52f2`（父 `b6ed4de`）；Mine 收藏容器数据源改造：
  Cookie 态 `fetchFavFolders`（`up_mid` 优先
  `TvAuthStore.isValid() ? TvAuthStore.mid() : 0` → `AuthSession.mid()`
  （新增 `parseMid` 纯函数 + `mid()` 解析 `dede_user_id`）→ `fetchNav`
  兜底）+ `hasFavoriteForContainer`（Σ`media_count`>0）显示
  `container_favorite_v2`「我的收藏」，点击 `FavActivity` `MODE_FAV`；
  失败 / 无收藏隐藏 + `favoriteDesc` GONE；TV-only 保留
  `fetchCheeseFavList(accessKey)` + `applyContainer` 门控（回归修复）。
  `MinePageLogic.countContainerItems` 支持 `mDataList`、跳过
  null / 非数组识别键继续查、全不可用→0、无识别键非空对象→1；
  `totalFavMediaCount` / `hasFavoriteForContainer` 纯函数。
  `isImplementedCode` 不变。清单见 `docs/alignment/RESOLUTION.md` §1.12。
- 调查 / 审查：reviewer-79 调查（vectr #1626）：cheese / follow 参数与
  官方一致；`cheese/fav/list` 课堂收藏专用；`/x/tv/follow(follow_type=1)`
  空 `access_key` 被拒 -400（非参数可修）；`container_hot` 需
  `access_key`；`container_favorite_v2` 官方走 cheese showClass（语义未
  完全证实），普通收藏在
  `/x/v3/fav/folder/created/list-all?up_mid=&web_location=333.1387`
  （Cookie）可用；`countContainerItems` 不认 `mDataList`。实现
  reviewer-80 **REJECT** → worker-mine-fav-container-fix 整改（`favMid`
  加 `isValid` 守卫、`parseMid` / `fetchNav` 兜底测试、跳过不可用键、
  `favoriteDesc` GONE）→ reviewer-81 **APPROVE**。
- 单测：round-031 **947/0/0/0**（+3 vs 944）→ round-032
  **949/0/0/0**（+2 vs 947；累计 +5 vs 944），65 个 XML。工具
  selftest `run_round.py` **492/492**、`pngstat.py` 12/12。
- E2E round-031（26 步，2026-12-23 08:42:46→08:54:01，695s）：
  **PASS 24 / FAIL 0 / UNVERIFIED 2**（step03 / step07 数据态），断言
  P158 / F0 / U2（160 条），`defects.json=[]`，exit 0；APK 7,875,290 B，
  sha256 `c8c8eabec6ed25467a6c672d3dc5d690b4bd5171def594b1345fdf303af5622a`；
  step25 PASS（P8/F0/U0，19s）：`container_watch_later` bounds
  `(471, 366, 791, 551)` 仍屏内。收藏容器补充实测
  （`docs/e2e/rounds/round-031/evidence/fav-container-supplement.md`）：
  `container_favorite_v2` `[128,366][448,551]`「我的收藏」、
  `container_watch_later` `[471,366][791,551]`、`container_hot` 不在 dump；
  logcat `folders=9 totalMedia=95 visible=true`；点收藏容器 →
  `FavActivity`（9 个夹 / 默认夹 72 内容）→ BACK 回 Mine 仍可见；无
  FATAL，dropbox 3→3。
- E2E round-032（26 步，2026-12-23 08:58:19→09:09:28，669s）：
  **最终验收**（reviewer-81 APPROVE 后最终代码重跑），**PASS 24 /
  FAIL 0 / UNVERIFIED 2**，断言 P158 / F0 / U2，`defects.json=[]`，
  exit 0；APK 7,875,339 B，sha256
  `d46f10d96b80166cbf8c212674c7658cc94f82b34a193bbb4a018483396acd7e`；
  step25 PASS（P8/F0/U0，20s）。收藏容器轻量复核
  （`docs/e2e/rounds/round-032/evidence/fav-container-recheck.md`）：
  COLD 447ms、folders=9 totalMedia=95、点 → `FavActivity` 9 夹 → BACK；
  dropbox 3→3，无 FATAL。
- 部署：round-031 无 TV 部署记录；round-032 部署由另一成员尝试
  （`docs/e2e/evidence/tv-deploy-round032.md`，2026-12-23 09:12–09:13，
  **BLOCKED**：跳板机 `weather` 离线，未安装，只读引用、本节未修改）；
  电视当前仍为 round-011 APK。剩余：
  `container_hot` 仍待 `access_key`；TRI-05/09/10/11/12/14/15/16 阻塞
  （两个 P1 探针见 §7.7）；change_mode（code 8，待 `access_key`）；
  help 提交（不可做）；已登录 `switch_account` 账号管理（不建议实现）；
  vip / coupon 与 `cl_my_asset` → `/coupon`；`his_favo_guide_model`；
  播放器检测完整页（code 12 仅 uri 门控）；myinfo / combine 的 TV
  `access_key` 态仍待实测。


## 7.11 验证状态（2026-12-24，907「跳过片头片尾」实现 + round-035 + 复现验证）

- 代码：commit `2e68f2e`（907 实现）+ `6205982`（复现验证证据）；
  `BiliClient.fetchTvPlayUrlClip`（`GET /x/tv/playurl`，`https` /
  `ts` 签名，type=1 UGC / type=2 PGC 参数）解析
  `data.clip{switch,clip_list_info[]}` → `ClipPoint`；`ClipSkipLogic`
  纯逻辑（预警窗 `[start-5, start)` 弹「即将跳过片头，可在播放设置中
  取消」/ seek 到 `end*1000` 弹「已跳过片头」/ 开关关闭不跳）；
  `Prefs` 键 `skip_titles_endings`（默认 true）；`PlayerSettingsPanel`
  「更多」907 动态行（仅 `clipAvailable` 时展示，PGC 行序
  906/902/903/**907**/908/911；907 行在播放器「更多」面板，不在
  `SettingActivity` 播放设置 tab，§1 行 0 口径不变）；`ClipFetchGate`
  per-key token 保位 / 代际 / 回退（防过期回调串扰，失败回退正常
  播放）。清单见 `docs/alignment/RESOLUTION.md` §1.13。
- 审查：reviewer-907 **REJECT** → fix → reviewer-907-2 **REJECT**
  （Gate 全局单键）→ fix2 → reviewer-907-3 **APPROVE**。
- 单测：**983/0/0/0**（较 round-034 的 949，+34 为 907 新增：
  `ClipSkipLogicTest` / `TvPlayUrlClipParamsTest` 等）；工具 selftest
  504/504 为 `96c7784` 时记录的工具链状态，round-035 `evidence/`
  未留 selftest 输出（REPORT §1 如实记缺口），不作本轮自测宣称。
- E2E round-035（26 步，2026-12-24 10:30:52→10:42:12，680s）：
  **PASS 24 / FAIL 0 / UNVERIFIED 2**（step03 / step07 数据态），断言
  **P162 / F0 / U2**（164 条），`overall=UNVERIFIED`、exit_code=0，
  `defects.json=[]`；APK 7,885,157 B，sha256
  `948cfaa8c6b8b79b69344da1f73f037b888a52916ff900796456315de0d2e26b`；
  step19–25 全部保持 PASS（step25 P12/F0/U0，25s）；登录态
  `uname=lsCoco` 计数 1、`firstInstallTime` 不变，dropbox 3→3。
- 907 补充实测（`docs/e2e/rounds/round-035/evidence/clip-907-supplement.md`，
  fresh11）：PGC ep 276902 / season 28000 COLD 直达、READY、
  duration=1415330ms、episodes count=11；预警 toast 两次捕获
  （`fresh11-poll-3.xml` 01:43、`fresh11-poll-5.xml`），证 clip 已落地，
  全量 logcat 无 `tv clip missing` / `tv clip fetch failed`；「更多」
  907 行展示与 seek 到 `end*1000` + done toast 因 HUD 3s 自动隐藏 vs
  uiautomator dump ~5s 竞态 **UNVERIFIED**；UGC `BV1wUUDzpEqh` 播放
  正常、clip 日志 0 行（907 行缺席 dump UNVERIFIED）。
- 907 复现验证（`docs/e2e/rounds/round-035/evidence/clip-907-verify.md`，
  `emulator-5556`，复刻 `run_round.py` `_open_menu_and_dump` 时序）：
  ① 907 行展示 **PASS**（`跳过片头片尾` `[905,310][1010,338]`、值
  `开启`；6 行序含 907）；② seek **PASS**（07:29/449s → 预警 hint →
  09:09/549s + `已跳过片头`）；③ 开关关闭 **PASS**（值 `关闭`、Prefs
  `skip_titles_endings=false`；534→546→557s 跨 458–549 无跳变）；
  ③b 恢复开启 **PASS**；UGC 对照播放正常、clip 日志 0 行 **PASS**，
  UGC 907 行缺席 dump **UNVERIFIED**（未进入二级面板，门控由代码 +
  探针 note #1639 + clip 日志 0 行佐证）。
- 部署：round-035 无 TV 部署记录；电视连通性探测
  `docs/e2e/evidence/tv-connectivity-2026-12-24.md`（2026-12-24 09:51，
  **BLOCKED**：跳板机 `weather` 离线约 9 小时、SSH 超时、零 UI 操作；
  用户指示电视不可用、全部改在 `emulator-5556` 复现），只读引用、
  本节未修改；电视当前仍为 round-011 APK。剩余：TRI-05/09/10/11/12/
  14/15 阻塞（`fetchTvCardView` 探针解锁 39/42/53/59）；`container_hot`
  仍待 `access_key`；change_mode（code 8，待 `access_key`）；help 提交
  （不可做）；已登录 `switch_account` 账号管理（不建议实现）；vip /
  coupon 与 `cl_my_asset` → `/coupon`；`his_favo_guide_model`；播放器
  检测完整页（code 12 仅 uri 门控）；myinfo / combine 的 TV
  `access_key` 态仍待实测。

## 7.12 验证状态（2026-12-24，901「弹幕开关」VOD/PGC「更多」二级面板 + round-036~039）

- 代码：commit `b2d2753`（901 实现，step 26 自动化修复 `b79d691`）；
  `PlayerSettingsPanel`「更多」二级面板 901 插为第二位（906→**901**→
  902→903→908→911，907 仅 `clipAvailable` 时动态插入）；初始值取
  当前弹幕开关态，切换翻转行值并走 `setDanmakuEnabled` 链路
  （hint `弹幕已关` / `弹幕已开` + logcat `danmaku toggled: off/on`）；
  `PlayerActivity` 打开「更多」同步当前态，弹幕设置 overlay /
  进「更多」重同步 901 行值。本节 901 是 VOD/PGC「更多」二级面板
  行，与 TRI-33 直播形态 901（并入直播单行菜单）是两个入口。
  清单见 `docs/alignment/RESOLUTION.md` §1.14。
- 审查：reviewer-901-2 **REJECT**（overlay 不同步）→ fix →
  reviewer-901-3 **APPROVE**。
- 单测：**989/0/0/0**（round-035 的 983，+6；`PlayerMorePanelTest` /
  `PlayerLiveMorePanelTest`）；app 代码自 `b2d2753` 至 round-039
  未改，单测恒 989。
- E2E round-036（26 步，2026-12-24 13:14:16→13:25:35，679s）：
  **PASS 24 / FAIL 0 / UNVERIFIED 2**（step03 / step07 数据态），
  断言 **P162 / F0 / U2**（164 条），exit_code=0，`defects.json=[]`；
  APK 7,886,429 B，sha256
  `c7a3651219af468fa88f120773c193ced27cf3d6432d9d8f0c7a8db6528d9a1e`
  （未重装，设备 base.apk 与本地一致）；901 补充实测
  `evidence/danmaku-901-supplement.md`（最终一轮 13:34:08→13:35:21，
  `901-result.json`）：**6/6 PASS**——第 2 位 / 初始 `开启` /
  切换翻 `关闭` + hint `弹幕已关` + logcat `danmaku toggled: off` /
  切回 `开启` + `danmaku toggled: on`（首轮与补充前两轮未进二级 /
  落空结果如实保留）。
- step 26 自动化（27 步，工具扩至 00–26）：
  round-037（14:11:24→14:23:33，729s）**PASS 24 / FAIL 1 /
  UNVERIFIED 2**、断言 P164/F1/U6、exit_code=1，`NEW_DEFECT` 1
  `EMU-26-danmaku-more-row`（step26 FAIL P2/F1/U4）——根因
  `evidence/step26-diagnosis.md`：harness tap 开面板后首个
  DPAD_DOWN 被焦点层夺焦、计数整体偏移一格，非面板导航逻辑错误；
  D-pad 导航修复（`b79d691`，不改 app 代码）→ round-038
  （15:09:10→15:21:38，749s）**PASS 24 / FAIL 0 / UNVERIFIED 3**、
  断言 P168/F0/U3、exit_code=0，`defects.json=[]`，step26
  **UNVERIFIED P6/F0/U1**（行 / 切换 / 切回 / BACK 全部 PASS，
  仅 `danmaku_more_hint` 未捕获，hint 1600ms 淡出时序敏感）→
  hint 1600ms 窗口 ~200ms 轮询抓取修复（`b79d691`）→ round-039
  （15:28:55→15:41:26，751s）**PASS 25 / FAIL 0 / UNVERIFIED 2**、
  断言 **P169 / F0 / U2**（171 条），exit_code=0，`defects.json=[]`，
  step26 **PASS P7/F0/U0**（含 hint `弹幕已关`，切回 dump 含
  `弹幕已开`）；selftest 520/520 → 524/524 → **526/526**，
  `pngstat.py` 恒 12/12；APK `6c2542b5…` → `9001603d…` →
  `2cc3d8f4b9f40aaeecffb0a0f7200dee07f6b0b0e30777628935eba38e6c79ac`
  （7,886,433 B）；保数据 `install -r`、`firstInstallTime` 不变、
  `uname=lsCoco` 计数 1、dropbox 3→3。
- 结论：901 **已实现、已验证**（人工 6/6 + step 26 自动化含 hint
  全 PASS）。剩余 UNVERIFIED 2（step03 / step07）均为服务端数据态。

## 7.13 验证状态（2026-12-24，gated card/view_v2 数据层 + round-040；910 维持缺席）

- 代码：commit `4387249`（父 `b79d691`，已推送 origin main）；
  `BiliClient.fetchViewV2(cardType, objectId, cb)` 仅
  `TvAuthStore.isValid()` + access_key 非空时发请求（异常按无凭据），
  `card_type` / `object_id` 双空 → `postError` 不发 HTTP；参数
  `buildViewV2Params` 按官方 38 参顺序（`view_type="1"` … `playlist_id`）
  后接公共参数 + `ts`，`signParams(APPSEC)` + TV UA + Buvid；
  `Models.AutoPlayCard` 补 `autoPlay` / `liveExt` / `pgcExt`
  （`entrance` 7 字段 + `entranceV2` / `entranceV3` 空模型占位）/
  `ugcExt.upExt.liveRoom`（String URL）/ `adExt`（`blue_link_ad`
  `List<LinkAd>` 空模型占位）/ `purchaseEntry`（9 字段 String
  占位，不消费）；纯函数 `extractRoomIdFromLiveRoom`（无 `?` /
  无 `roomId` / 空值 / 非数字 → -1，首个命中、百分号解码）。
  `PlayerActivity` 仅 `STATE_READY` 且 `!isLive && epId<=0 &&
  resolvedAid>0` 时以 `card_type="1"` / `object_id=aid` 拉取，
  `viewV2Gen` + `issuedKey` 去重、回调代际校验；**仅 `roomId>0`
  → `openLiveFromEndPage` 直播路由**（42）。39 / 53 仅解析存
  `lastViewV2Card`、不消费；59 无消费入口。清单见
  `docs/alignment/RESOLUTION.md` §1.15。
- 审查：reviewer-card-2 **APPROVE**（diff 只读审查，未运行测试 /
  构建；1002 为实现自报，round-040 实测确认；vectr #1675）。
- 单测：新增 `CardViewV2Test` 13 用例 → **1002/0/0/0**（基线 989
  +13）；`:app:assembleRelease --offline` BUILD SUCCESSFUL。
- E2E round-040（27 步，2026-12-24 16:01:33→16:14:05，752s）：
  **PASS 25 / FAIL 0 / UNVERIFIED 2**（step03 / step07 数据态），
  断言 **P169 / F0 / U2**（171 条），exit_code=0，`defects.json=[]`
  （NEW_DEFECT 0）；step19–26 全部保持 PASS（step26 P7/F0/U0）；
  step11/12/13/14 播放全部 PASS；APK 7,890,121 B，sha256
  `ca3f122522989d1dedf533ddc9108700ddeaab5b3b9ef52ab3ede926a0241822`；
  保数据 `install -r`、`firstInstallTime` 不变、`uname=lsCoco`
  计数 1、dropbox 3→3；selftest **526/526**、`pngstat.py` 12/12；
  本轮无 TV `access_key`，门控不发请求且不影响播放。
- 未验证风险：带 TV access_key 时 `view_type=1` 是否下发四 ext、
  `object_id=aid` 口径均未带 key 实测（游客 `view_type=1` 恒
  76346、`view_type=2` 无四 ext）；`EntranceV2` / `EntranceV3` /
  `LinkAd` 内部字段未取证（空模型占位）。42 数据层已实现、待带
  key 实测；39 / 53 只解析；59 无入口、涉资金须独立评审。
- 910（音量均衡，49）：ExoPlayer 无 loudnorm 等价 DSP，维持缺席，
  不展示入口（TRI-05 / §4 口径不变）。

## 7.14 验证状态（2026-12-24，fetchViewV2 空白口径修复 + Setting skip 行 + step21/26 工具改进 + round-041~043）

- 代码：commit `009af2f`（fetchViewV2 空白双空门控统一
  `isBlankStr` + roomId 百分号解码正例）+ `dfa21f9`
  （SettingActivity 播放设置「跳过片头片尾」行）+ `a1fb1d4`
  （E2E 工具 step21 三行顺序断言 + step26 hint logcat 兜底，
  `tools/emulator-e2e/run_round.py`）；app 代码自 `dfa21f9`
  至 round-043 未改。清单见 `docs/alignment/RESOLUTION.md`
  §1.16 / §1.17。
- fetchViewV2 修复：`fetchViewV2` 的 `card_type` / `object_id`
  双空判空由 `isEmptyStr`（不 trim）统一为 `isBlankStr`（trim
  后判空），与 `shouldRequestViewV2` 同口径，纯空白不再误发
  HTTP；`extractRoomIdFromLiveRoom` 百分号解码正例
  （`roomId=%34%35%36→456`、混合 `%3456`、键 `%72oomId`、
  解码后 `abc→-1`）。`CardViewV2Test` 13 → 15/0/0/0，全量单测
  **1004/0/0/0**（round-041）。
- Setting skip 行：`SettingActivity.rebuildPlayRows` 播放设置
  pane 新增 `ROW_SKIP_TITLES_ENDINGS` 行，官方子序
  清晰度 → 跳过片头片尾 → 在线人数显示，读写复用
  `Prefs.getSkipTitlesAndEndings()`（默认 true），与播放器
  907 同源；reviewer-setting-skip **APPROVE**。`SettingPageTest`
  **24/0/0/0**，全量单测 **1007/0/0/0**（round-042 起恒 1007）。
- E2E 工具改进：step21 `setting_play_default` 改 bounds top
  升序三行断言；step26 `danmaku_more_hint` dump 轮询耗尽后
  logcat 兜底（切换前 `logcat -c`、末条 `danmaku toggled`
  方向判据）；reviewer-020 **REJECT**（乱序夹具测屏外门控）→
  fix → reviewer-020-2 **APPROVE**；selftest
  **526/526 → 541/541**（+15），`pngstat.py` 恒 12/12。
- E2E round-041（27 步，2026-12-24 16:29:54→16:42:10，736s）：
  **PASS 25 / FAIL 0 / UNVERIFIED 2**（step03 / step07 数据态），
  断言 **P169 / F0 / U2**（171 条），exit_code=0，`defects.json=[]`；
  step19–26 全部保持 PASS，step11/12/13/14 播放全部 PASS；
  APK 7,890,126 B，sha256
  `7ca1467b81f4343c7116e8b7db18f607e3119e086de157b7608fd36e4dfbef55`；
  保数据 `install -r`、`firstInstallTime` 不变、`uname=lsCoco`
  计数 1、dropbox 3→3；selftest 526/526。
- E2E round-042（27 步，2026-12-24 16:57:03→17:09:45，762s）：
  **PASS 24 / FAIL 0 / UNVERIFIED 3**，断言 **P168 / F0 / U3**
  （171 条），exit_code=0，`defects.json=[]`；step19–25 保持
  PASS，step11/12/13/14 播放全部 PASS；step21 PASS 但
  `setting_play_default` 只断言两行（未含 skip 行），skip 行
  由补充实测单独验证 **PASS**（三行 bounds 序：清晰度
  `[464,221][531,255]` → 跳过片头片尾 `[464,381][599,415]` →
  在线人数显示 `[464,541][599,575]`；开启 → 关闭 → 开启恢复，
  `bilitv_prefs.xml` `skip_titles_endings=true`，
  `evidence/setting-skip-supplement.md`）；step26 唯一新增
  UNVERIFIED 为 `danmaku_more_hint`（1600ms 窗口 6 次 dump 均
  无 `tv_player_hint`，行值已翻转，时序波动）；APK 7,890,634 B，
  sha256
  `12e12db44013159f18714161f0b912bc1e68fb7a20758bf6ee8e0c62d7c96917`；
  保数据 `install -r`、`firstInstallTime` 不变、`uname=lsCoco`
  计数 1、dropbox 3→3；selftest 526/526。
- E2E round-043（27 步，2026-12-24 17:33:27→17:45:58，751s）：
  **PASS 25 / FAIL 0 / UNVERIFIED 2**（step03 / step07 数据态），
  断言 **P169 / F0 / U2**（171 条），exit_code=0，`defects.json=[]`；
  step21 `setting_play_default` 三行顺序断言 **PASS**；step26
  `danmaku_more_hint` **PASS**（dump 命中
  `tv_player_hint='弹幕已关'`，与翻转方向一致；本轮未触发
  logcat 兜底，兜底仅 selftest 夹具覆盖）；step19–26 全部 PASS，
  step11/12/13/14 播放全部 PASS；APK 7,890,639 B，sha256
  `79b150609c23d4578ee187ad6d31f1d4ecbdeb7ac277a9678067894b5e51be06`
  （app 源码未改，新鲜 `assembleRelease --rerun-tasks` 重建，
  较 round-042 +5 B）；保数据 `install -r`、`firstInstallTime`
  不变、`uname=lsCoco` 计数 1、dropbox 3→3；selftest
  **541/541**。
- 部署 / 剩余：round-041~043 无 TV 部署记录，电视当前仍为
  round-011 APK；42 数据层仍待带 TV `access_key` 实测下发四
  ext / `object_id=aid` 口径，39 / 53 只解析、59 无入口；
  TRI-05/09/10/11/12/14/15 阻塞口径不变；`container_hot` 仍待
  `access_key`；change_mode（code 8）不实现、待 `access_key`；
  help 提交不可做；已登录 `switch_account` 账号管理不建议
  实现；vip / coupon 与 `cl_my_asset` → `/coupon`；
  `his_favo_guide_model`；播放器检测完整页（code 12 仅 uri
  门控）；myinfo / combine 的 TV `access_key` 态仍待实测；
  910（49）维持缺席。
