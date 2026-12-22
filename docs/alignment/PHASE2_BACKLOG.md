# Phase 2/3 待办清单（个人中心 + 其它未实现目标）

> 建立：2026-12-22（`647040c` 收口）。来源：个人中心 Phase 1 规格
> worker-mine-page-p1 / reviewer-19（vectr #1412/#1416/#1418/#1420/#1421）、
> `docs/alignment/RESOLUTION.md` §1.1 / §2 / §4、TRI 34 项阻塞表。
> 2026-12-23 更新：Phase 2 首批已落地（commit `a8b5fb7`，父 `ae77171`），
> `MinePageLogic.isImplementedCode={4,5,7,11,12,15}`；已完成 / 部分完成项
> 见 §1–§3 标注与 §7 验证状态。剩余 Phase 2/3 项仍为**点击安全 no-op**，
> 不做假入口、不展示无证据 UI。
> 优先级：P0 = 阻塞后续验收 / 需数据前置；P1 = 目标页可独立实现；
> P2 = 依赖 H5 / access_key / 端点实测，解锁条件满足后排期。
> 每项实现后须：单测覆盖 → reviewer APPROVE → E2E 轮次复验（19 步），
> 不直接改写 `BACKLOG.md` / `triage.jsonl` 生成物。

## 1. 个人中心 Phase 2：setting grid 目标页（12 项）

fallback 10 项与服务端 `personal_center` 同口径（label→code，`MinePageLogic`）。
`about`=4 已实现（Phase 1）；2026-12-23 首批已实现 5、7、11（部分）、12
（uri 门控）、15，code 16 已过滤（不展示）。其余仍 no-op。

| code | 目标 | 优先级 | 所需页面 / 数据 | 前置条件 |
|---|---|---|---|---|
| 0 | `setting_activity` 设置 | P1 | 设置页 Activity（官方 SettingsAdapter 结构待取证） | decoded 取证设置页布局与项序；无 access_key 时本地项先行 |
| 13 | `privacy_settings` 隐私设置 | P1 | 隐私设置页 | decoded 取证；接口 / 持久化键未证实 |
| 14 | `notification_center` 通知中心 | P1 | 通知中心页 | decoded 取证；通知数据端点未证实 |
| 8 | `change_mode` 切换模式 | P2 | 模式切换页 / 逻辑 | 官方语义未取证（与登录 `mode_switch` 未实现相关） |
| 11 | `help_feedback` 帮助与反馈 | P1 | FAQ / 反馈页（与 TRI-18 的 903 同源） | **部分完成（2026-12-23）**：`HelpFeedbackActivity` / `HelpPageLogic` + `BiliClient.fetchHelpTabAndContent`（GET `/x/tv/personal_center/help_self`），QA 展开 / `show_entry` 客服条 Toast 降级 / jump https 跳 WebView / WebView tab type2；FEEDBACK / KEFU 与提交端点延后，仍未证实 |
| 1 | `upgrade` 版本升级 | P1 | 升级检查 / 提示页 | `personal_center` 的 `version` 字段已建模；升级下载 / 校验口径未证实 |
| 5 | `net_diagnosis` 网络诊断 | P1 | 诊断页（本地网络 / 播放指标） | **已完成（2026-12-23）**：`NetDiagnosisActivity` / `NetDiagnosisLogic` / `PingRunner` / `NetworkChecker`；TV 段恒 SUCCESS、仅 ROUTE ERROR + 短路；IPv4 / IPv6 网关；`diagnosis_internet` 键；`NetDiagnosisTest` 34 |
| 6 | `player_lab` 播放器实验室 | P2 | 实验开关页 | 官方实验项未取证；勿自造开关 |
| 7 | `permission_info` 权限信息 | P1 | 权限信息 webview 页 | **已完成（2026-12-23）**：`ScrollableWebViewActivity` + 官方兜底 URL；WebView 宿主见 §3 |
| 12 | `player_check` 播放器检测 | P1 | 检测页 | **已完成（门控，2026-12-23）**：`shouldJumpPlayerCheck` / `resolvePlayerCheckUrl`，仅 uri 合法 https → WebView，否则 no-op；`enableLab=false` 常量注释无 AB 来源。完整检测页仍待补 |
| 15 | `proj_guide` 项目指引 | P1 | 指引 webview 页 | **已完成（2026-12-23）**：`WebViewActivity` + 官方兜底 URL + `from`；WebView 宿主见 §3 |
| 16 | `tv_assistant` 电视助手 | P2 | 助手页 / 路由 | **已过滤（2026-12-23）**：`shouldShowTvAssistant()=false` + `resolveSettingCodes` 过滤 code 16，不展示；官方形态未取证，页本身未实现 |

## 2. 个人中心 Phase 2/3：资产 / 权益 / 账号（H5 与 access_key 依赖）

| 项 | 优先级 | 所需数据 / 页面 | 前置条件 |
|---|---|---|---|
| `switch_account` 账号切换 | P2 | 账号管理页 / 多账号存储 | TV `access_key` 登录态实测；当前 `TvAuthStore` 单账号口径 |
| vip_bar 四钮：vip_buy（开通）/ privilege（权益）/ capital（资产）/ coupon（优惠券） | P2 | H5 通用路由（`combine` 的 `vip_jump_url` / `jumpurl`） | **部分完成（2026-12-23）**：WebView / H5 宿主已具备（`H5Url.privilegeUrl` / `capitalUrl`）；privilege / capital 经 URL 判定非空才开 WebView，否则 no-op。vip_buy / coupon 仍未实现；URL 数据仍需 TV `access_key` + combine 响应实测 |
| `cl_my_asset` → `/coupon` | P2 | 优惠券页 / H5 | **部分完成（2026-12-23）**：`cl_my_asset` 经 URL 判定非空才开 WebView，否则 no-op（不再无条件 no-op）；`/coupon` 优惠券页 / 数据仍需 TV `access_key` 实测 `AssetInfo.jump_url` |
| container_watch_later 点击（稍后再看列表） | P1 | 稍后再看列表页 | 容器接口字段结构已只判非空，列表解码需实测数据（access_key） |
| container_hot 点击（最近常看 / 热门容器） | P1 | 容器列表页 | 同上；follow(1) / follow(2) 语义需实测确认 |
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
| TRI-18 | 「问题反馈」(903) | 独立提交端点 / 表单字段（与 §1 help_feedback 同源） |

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
- TV 播放保位修复用户复测待定（round-011 已装电视）。

## 6. 派工建议

1. P0 先行：`access_key` 取证通道（解锁 §2 大部分与 §1 剩余项的数据实测；
   WebView 宿主已完成）。
2. P1 可并行：§1 中剩余本地可实现的设置 / 隐私 / 通知 / 升级 + 播放器检测
   完整页（code 12 目前仅 uri 门控）+ help_feedback FEEDBACK / KEFU 提交
   端点（逐页 decoded 取证 + 单测 + reviewer）。
3. P2 待数据：vip_buy / coupon 与 `cl_my_asset` → `/coupon` 数据、
   `switch_account` / `change_mode` / `player_lab` / `his_favo_guide_model` /
   登录 `signQuery` 与短信真机验证。
4. 每轮结束：E2E 19 步回归 + 单测全绿 + reviewer APPROVE 后方可关闭对应条目。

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
