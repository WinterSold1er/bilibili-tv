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
> `{0,1,4,5,6,7,11,12,13,14,15}`；验证状态见 §7.4。剩余 Phase 2/3 项仍为**点击安全
> no-op**，不做假入口、不展示无证据 UI。
> 优先级：P0 = 阻塞后续验收 / 需数据前置；P1 = 目标页可独立实现；
> P2 = 依赖 H5 / access_key / 端点实测，解锁条件满足后排期。
> 每项实现后须：单测覆盖 → reviewer APPROVE → E2E 轮次复验（22 步，round-021 起；round-018~020 为 21 步），
> 不直接改写 `BACKLOG.md` / `triage.jsonl` 生成物。

## 1. 个人中心 Phase 2：setting grid 目标页（12 项）

fallback 10 项与服务端 `personal_center` 同口径（label→code，`MinePageLogic`）。
`about`=4 已实现（Phase 1）；2026-12-23 首批已实现 5、7、11（部分）、12
（uri 门控）、15，code 16 已过滤（不展示）；Phase 2b 已实现 14（通知中心）；
Round 5 已实现 1（版本升级，副文案 + 检查 + 弹窗下载安装）并修正 fallback
文案（4 关于我们 / 6 播放实验室 / 7 协议&隐私保护 / 8 模式切换 / 12
播放检测 / 15 扫码投屏 / 16 TV 助手）；Round 6 已实现 0 / 13（设置页
`SettingActivity`，子范围见下表：播放子集 / 隐私 / 高级 / 分区复用）；
Round 7 已实现 6（播放实验室 `PlayerLabActivity`，仅本地项，见下表）。
其余（8）仍 no-op。

| code | 目标 | 优先级 | 所需页面 / 数据 | 前置条件 |
|---|---|---|---|---|
| 0 | `setting_activity` 设置 | P1 | 设置页 Activity（官方 SettingsAdapter 结构待取证） | **已完成（Round 6，`f795500`）**：`SettingActivity`（`activity_setting` 左栏 + 右容器）四 tab——播放设置（仅在线人数显示 `people_num_display` / 清晰度 `Prefs.getQuality()` 两行有消费点，其余比例 / 编码 / 跳过片头片尾 / 自动播放 / 音量均衡 / 解码等无消费点不展示，`SettingPageLogic` gating 单测覆盖）、高级设置（个性化推荐 `Prefs` 键 `" individuation_setting_switch"` 前导空格默认 true，关闭确认对话框，`GET /x/tv/global_config` 的 `feedIntroduce.desc` 说明，失败回落本地文案 + 重试）、分区管理（临时复用 `RegionManageActivity`，返回后选中状态保持）；`bundle_position` int 优先 / string 兜底、缺失 / 越界 → 0；Mine code 0 → pos 0。**未实现子项**：播放设置其余行、青少年「家长设置」与 AB debug「播放调试」不展示。审查 reviewer-53 REJECT → fix → reviewer-54 APPROVE；round-019 补充实测四 tab 可达、无崩溃 |
| 13 | `privacy_settings` 隐私设置 | P1 | 隐私设置页 | **已完成（Round 6，`f795500`）**：`SettingActivity` 隐私 tab（Mine code 13 / info_bar privacy → `bundle_position` 1）；`GET /x/tv/setting/privacy?access_key`（`TvAuthStore` key / 空串 fallback），`radio==null` / labels 空过滤；点击不同项立即提交 `POST /x/tv/setting/privacy_submit?access_key&guest_access_key&appkey`，body 官方形状 `{"settings":[{"name":...,"radio_selected":...}]}`；同值 no-op、防重入、成功才更新 `selected`、失败不改本地 + Toast；加载 / 空 / 错误 + 重试、缓存二次进入不重复请求。**未实现子项**：本地 `home_switch` 追加（需 `homeModeSwitch` 配置，app 无）、末尾「注销账号」LogoffFragment（app 无）。审查 reviewer-53 REJECT → fix → reviewer-54 APPROVE；round-019 补充实测加载成功（同步历史记录 / 展示收藏记录均开启）、round-020 轻量核验 2 项加载 |
| 14 | `notification_center` 通知中心 | P1 | 通知中心页 | **已完成（Phase 2b，`16f0abf`）**：`NotificationCenterActivity` 双 Tab（系统通知 type=1 / 预约提醒 type=2），`GET /x/tv/message/list`（list / has_read_all / cursor int）、`POST /x/tv/message/read/one`、`/read/all`；分页 / 空 / 错误 / 重试；点击先 `readIt` + https → WebView，非 https / 空 jump_url no-op；Round 5 后 `isImplementedCode={1,4,5,7,11,12,14,15}`。**不支持 fallback 显示**：官方 fallback `[0,8,11,1,4,5,6,7,12,15]` 不含 14，旧样式 fallback 不显示通知中心，服务端 settings 含 14 才显示（官方口径；round-016 补充实测从 Mine 网格确认无此项，round-017 直启页面本体实测） |
| 8 | `change_mode` 切换模式 | P2 | 模式切换页 / 逻辑 | reviewer-57 结论：可派半屏 + 本地存储（接口切换二期）；注意 model==5 强制 `mid_model=0`、仅 `mid_model==5` 才 switch_mode；`TeenagerHalfScreenActivity` 读 `/x/tv/modes`；mode 3 分支未证实；与登录 `mode_switch` 未实现相关 |
| 11 | `help_feedback` 帮助与反馈 | P1 | FAQ / 反馈页（与 TRI-18 的 903 同源） | **部分完成（2026-12-23）**：`HelpFeedbackActivity` / `HelpPageLogic` + `BiliClient.fetchHelpTabAndContent`（GET `/x/tv/personal_center/help_self`），QA 展开 / `show_entry` 客服条 Toast 降级 / jump https 跳 WebView / WebView tab type2；FEEDBACK / KEFU 与提交端点延后，仍未证实。Phase 2b 补齐播放器 903 入口：点击暂停（`userPaused`）+ `startActivityForResult(HelpFeedbackActivity, 0x3040)` 打开官方 `/faq` 页（TRI-18 已实现），返回焦点恢复 + `feedbackLaunchPending` 吞键守卫；提交端点仍未证实 |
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
| vip_bar 四钮：vip_buy（开通）/ privilege（权益）/ capital（资产）/ coupon（优惠券） | P2 | H5 通用路由（`combine` 的 `vip_jump_url` / `jumpurl`） | **部分完成（2026-12-23）**：WebView / H5 宿主已具备（`H5Url.privilegeUrl` / `capitalUrl`）；privilege / capital 经 URL 判定非空才开 WebView，否则 no-op。vip_buy / coupon 仍未实现；URL 数据仍需 TV `access_key` + combine 响应实测 |
| `cl_my_asset` → `/coupon` | P2 | 优惠券页 / H5 | **部分完成（2026-12-23）**：`cl_my_asset` 经 URL 判定非空才开 WebView，否则 no-op（不再无条件 no-op）；`/coupon` 优惠券页 / 数据仍需 TV `access_key` 实测 `AssetInfo.jump_url` |
| container_watch_later 点击（稍后再看列表） | P1 | 稍后再看列表页（极简页） | reviewer-57 结论：可派极简页，复用 `BiliClient` to_views；官方实际路由 `/favorite showWatchLater=true`；容器接口字段结构已只判非空，列表解码需实测数据（access_key） |
| container_hot 点击（最近常看 / 热门容器） | P1 | 容器列表页 | reviewer-57 结论：**目标 URI 未证实，不派**；follow(1) / follow(2) 语义需实测确认 |
| `his_favo_guide_model`（历史 / 收藏引导模型） | P2 | 引导条 UI / 数据模型 | decoded 取证引导触发条件未证实 |
| myinfo / combine 实测 | P0 | 真实响应样本（脱敏） | TV 扫码登录取 `access_key`；验证 Models 字段名（`name`/`vip`/`due_date` 等已按 decoded 修正，仍待实测） |
| `personal_center` 服务端 `settings` 实测 | P0 | 真实响应样本 | 同上；无 access_key 时回落 fallback 10 项 |

## 3. 基础设施前置

| 项 | 优先级 | 说明 |
|---|---|---|
| WebView / H5 宿主 | P0 | **已完成（2026-12-23）**：`WebViewActivity` / `ScrollableWebViewActivity`（extras `url` / `autoFocus` / `from`，BACK `canGoBack→goBack` 否则 `finish`，JS / DOM storage 最小集，`activity_web.xml`）+ `H5Url`（https-only 校验 / `appendQuery` / 官方常量）；已接 code 7 / 15 / privilege / capital / `cl_my_asset`。资产 / 权益 / 优惠券 H5 仍依赖 URL 数据（`access_key` 实测） |
| TV `access_key` 登录态取证通道 | P0 | 扫码登录写入 `bilitv_tv_auth` 的实测流程；注意不改模拟器 Web Cookie 登录态测试前提（`uname=lsCoco`） |
| 登录三模式未证实项 | P1 | native `signQuery` 逐行取证；deviceDid 近似改实证；`top_speed` / `teenager_mode`（现降级 `"0"`）实测；手机号 / 账号密码真机短信验证 |

## 4. TRI 阻塞项（非个人中心，解锁条件不变）

| ID | 标题 | 解锁条件 |
|---|---|---|
| TRI-05 | 音量均衡(49) 子面板 | ExoPlayer 栈无 loudnorm 等价 DSP；需能力评估 |
| TRI-06 | 举报(47) 入口 | 举报提交端点与字段取证 |
| TRI-09 | 「视频同款」(53) | 打开形态与数据端点取证 |
| TRI-10 | 「去看原片」(39) | 原片字段来源取证 |
| TRI-11 | 「正在直播」(42) | UP 主开播状态数据源取证 |
| TRI-12 | 「听视频」(54) | 音频模式 / 屏蔽画面语义取证 |
| TRI-14 | 「多视角切换」(15) | 多视角数据（aid/cid 多路）端点取证 |
| TRI-15 | 「为TA充电」(59) | 充电面板 / TV 支付链路核实 |
| TRI-16 | 「跳过片头片尾」(907) | playurl 片头片尾分段数据 |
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
- TV 播放保位修复用户复测待定（round-011 已装电视）。

## 6. 派工建议

1. P0 先行：`access_key` 取证通道（解锁 §2 大部分与 §1 剩余项的数据实测；
   WebView 宿主已完成）。
2. P1 可并行：§1 中剩余本地可实现的播放器检测完整页（code 12 目前仅
   uri 门控）+ help_feedback FEEDBACK / KEFU 提交端点（逐页 decoded 取证
   + 单测 + reviewer）。通知中心 code 14、播放器 903、版本升级 code 1、
   设置页 code 0 / 13 与播放实验室 code 6 已分别随 Phase 2b / Round 5 /
   Round 6 / Round 7 完成。watch_later 极简页（复用 to_views）与
   change_mode 半屏 + 本地存储（reviewer-57 结论）可派。
3. P2 待数据 / 不派：vip_buy / coupon 与 `cl_my_asset` → `/coupon` 数据、
   `his_favo_guide_model` / 登录 `signQuery` 与短信真机验证；版本升级延后项
   （品牌旁路 / 自动检查 / `patch` / `is_push` / `is_gray` / `policy` 语义）；
   设置页未实现子项（播放其余行、隐私 `home_switch` / 注销账号）；播放实验室
   远程 / TopSpeed 延后项；已登录 `switch_account` 账号管理**不建议实现**
   （reviewer-57：退出登录红线、无多账号凭据库）；container_hot 目标 URI
   未证实**不派**；HelpFeedback type1/3 维持占位。
4. 每轮结束：E2E 22 步回归 + 单测全绿 + reviewer APPROVE 后方可关闭对应条目。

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
