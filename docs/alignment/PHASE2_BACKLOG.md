# Phase 2/3 待办清单（个人中心 + 其它未实现目标）

> 建立：2026-12-22（`647040c` 收口）。来源：个人中心 Phase 1 规格
> worker-mine-page-p1 / reviewer-19（vectr #1412/#1416/#1418/#1420/#1421）、
> `docs/alignment/RESOLUTION.md` §1.1 / §2 / §4、TRI 34 项阻塞表。
> 口径：当前 Phase 2/3 项均为**点击安全 no-op**（`MinePageLogic.isImplementedCode`
> 仅放行 `about`=4，其余只记日志），不做假入口、不展示无证据 UI。
> 优先级：P0 = 阻塞后续验收 / 需数据前置；P1 = 目标页可独立实现；
> P2 = 依赖 H5 / access_key / 端点实测，解锁条件满足后排期。
> 每项实现后须：单测覆盖 → reviewer APPROVE → E2E 轮次复验（19 步），
> 不直接改写 `BACKLOG.md` / `triage.jsonl` 生成物。

## 1. 个人中心 Phase 2：setting grid 目标页（12 项）

fallback 10 项与服务端 `personal_center` 同口径（label→code，`MinePageLogic`）。
当前全部 no-op；`about`=4 已实现（Phase 1）。

| code | 目标 | 优先级 | 所需页面 / 数据 | 前置条件 |
|---|---|---|---|---|
| 0 | `setting_activity` 设置 | P1 | 设置页 Activity（官方 SettingsAdapter 结构待取证） | decoded 取证设置页布局与项序；无 access_key 时本地项先行 |
| 13 | `privacy_settings` 隐私设置 | P1 | 隐私设置页 | decoded 取证；接口 / 持久化键未证实 |
| 14 | `notification_center` 通知中心 | P1 | 通知中心页 | decoded 取证；通知数据端点未证实 |
| 8 | `change_mode` 切换模式 | P2 | 模式切换页 / 逻辑 | 官方语义未取证（与登录 `mode_switch` 未实现相关） |
| 11 | `help_feedback` 帮助与反馈 | P1 | FAQ / 反馈页（与 TRI-18 的 903 同源） | FAQ 路由 / 提交端点未证实（`MoreMenuData` 903 分派 `/faq`） |
| 1 | `upgrade` 版本升级 | P1 | 升级检查 / 提示页 | `personal_center` 的 `version` 字段已建模；升级下载 / 校验口径未证实 |
| 5 | `net_diagnosis` 网络诊断 | P1 | 诊断页（本地网络 / 播放指标） | 可用本地数据先行；官方诊断项未取证 |
| 6 | `player_lab` 播放器实验室 | P2 | 实验开关页 | 官方实验项未取证；勿自造开关 |
| 7 | `permission_info` 权限信息 | P1 | 权限信息 webview 页 | 需 WebView 宿主（见 §3） |
| 12 | `player_check` 播放器检测 | P1 | 检测页 | 官方检测项未取证；可先用本地播放 metrics |
| 15 | `proj_guide` 项目指引 | P1 | 指引 webview 页 | 需 WebView 宿主（见 §3） |
| 16 | `tv_assistant` 电视助手 | P2 | 助手页 / 路由 | 官方形态未取证 |

## 2. 个人中心 Phase 2/3：资产 / 权益 / 账号（H5 与 access_key 依赖）

| 项 | 优先级 | 所需数据 / 页面 | 前置条件 |
|---|---|---|---|
| `switch_account` 账号切换 | P2 | 账号管理页 / 多账号存储 | TV `access_key` 登录态实测；当前 `TvAuthStore` 单账号口径 |
| vip_bar 四钮：vip_buy（开通）/ privilege（权益）/ capital（资产）/ coupon（优惠券） | P2 | H5 通用路由（`combine` 的 `vip_jump_url` / `jumpurl`） | TV `access_key` + WebView / H5 宿主；combine 响应需实测 |
| `cl_my_asset` → `/coupon` | P2 | 优惠券页 / H5 | 同上；`AssetInfo.jump_url` 字段需实测 |
| container_watch_later 点击（稍后再看列表） | P1 | 稍后再看列表页 | 容器接口字段结构已只判非空，列表解码需实测数据（access_key） |
| container_hot 点击（最近常看 / 热门容器） | P1 | 容器列表页 | 同上；follow(1) / follow(2) 语义需实测确认 |
| `his_favo_guide_model`（历史 / 收藏引导模型） | P2 | 引导条 UI / 数据模型 | decoded 取证引导触发条件未证实 |
| myinfo / combine 实测 | P0 | 真实响应样本（脱敏） | TV 扫码登录取 `access_key`；验证 Models 字段名（`name`/`vip`/`due_date` 等已按 decoded 修正，仍待实测） |
| `personal_center` 服务端 `settings` 实测 | P0 | 真实响应样本 | 同上；无 access_key 时回落 fallback 10 项 |

## 3. 基础设施前置

| 项 | 优先级 | 说明 |
|---|---|---|
| WebView / H5 宿主 | P0 | 权限信息（7）、项目指引（15）、资产 / 权益 / 优惠券 H5 均依赖；官方为 H5 通用路由，需 TV 焦点 / 返回键 / 加载态对齐取证 |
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
- TV 播放保位修复用户复测待定（round-011 已装电视）。

## 6. 派工建议

1. P0 先行：WebView 宿主 + `access_key` 取证通道（解锁 §2 大部分与 §1 的 7/15）。
2. P1 可并行：§1 中本地可实现的设置 / 通知 / 隐私 / 网络诊断 / 播放器检测 /
   升级（逐页 decoded 取证 + 单测 + reviewer）。
3. P2 待数据：vip_bar 四钮 / `cl_my_asset` / `switch_account` / `change_mode` /
   `player_lab` / `tv_assistant` / `his_favo_guide_model` / 登录 `signQuery`
   与短信真机验证。
4. 每轮结束：E2E 19 步回归 + 单测全绿 + reviewer APPROVE 后方可关闭对应条目。
