# 最终对齐验收报告（FINAL ACCEPTANCE — ALIGNMENT）

> 验收日期：2026-12-22。验收轮：**round-011**（`docs/e2e/rounds/round-011/`）。
> 代码基线：HEAD `96b2793`（已推送 `origin main`）。
> 本报告数字全部以各轮 `summary.json` / `REPORT.md` / `evidence/` 与电视部署记录为准；
> 与历史 `FINAL_ACCEPTANCE_REPORT.md`（round-002/003 收敛口径）不冲突——后者是
> 早期轮次收敛记录，本报告是官方对齐阶段（TRI 34 项 + 线路(14) + 保位修复）的收口。
> 对齐状态权威表见 `docs/alignment/RESOLUTION.md`。

## 1. 目标与范围

- 与哔哩哔哩官方 TV 版逐项对齐（34 项 TRI 分诊 + reviewer-4 额外缺口），去除多余功能；
- 专职 Reviewer 把关（REJECT → 整改 → APPROVE 闭环）；
- 全量 E2E 闭环：每轮 18 步（00 准备 + 01–17 功能面），模拟器 `emulator-5556`
  （redroid14 / Android 14，1280x720 @ 240dpi，设计画布 1024x576），
  保数据覆盖安装、登录态（Web Cookie，`uname=lsCoco`）全程保留；
- 真机电视（TCL `tcl_m7642`，1920x1080）仅做静默部署验证（零 UI 测试声明）。

## 2. 构建与测试（验收轮 round-011）

| 项 | 值 |
|---|---|
| 工具链 selftest | `run_round.py --selftest` 379/379；`pngstat.py --selftest` 12/12 |
| 单测 | **655 tests / 0 failures / 0 errors / 0 skipped**（强制重跑，52 个 XML） |
| 发布构建 | `assembleRelease` BUILD SUCCESSFUL in 38s |
| APK | 7,715,142 B，sha256 `bdc2f7eae1ed090451a9a73c0ea81885ecb9feeb91f94d93bfac0d14d3752d01`；`build_clean` PASS（INSTRUMENT / FAULT-INJECT 等关键字无命中） |
| 版本 | `versionName=0.10.0-beta`，`versionCode=10010` |

历史单测基线（各轮 REPORT §1 实跑）：round-008 608/0/0/0；round-009、round-010
617/0/0/0；round-004~007 的单测数字以各轮 REPORT §1 为准（本报告不重复抄录未核实值）。

## 3. 验收轮 round-011 结果

- 18 步全量执行，exit_code=0（`overall=UNVERIFIED`，因 4 个步骤 UNVERIFIED、无 FAIL）；
  2026-12-22 20:03:39 → 20:11:06，墙钟 447s。
- 步骤 **PASS 14 / FAIL 0 / UNVERIFIED 4**；断言 **P83 / F0 / U4**（共 87 条）；
  `defects.json` = `[]`（NEW_DEFECTS 0，App 缺陷 0、工具 / 环境问题 0）。
- 与 round-010 相比：step11 由 UNVERIFIED 改善为 PASS（直播间重试后起播非黑
  mean=71.593；`playback_metrics:直播解码会话` 新增 22 条）；step07「大家都在搜」PASS、
  「猜你想搜」仍 UNVERIFIED（`hot_guess` 数据为空）；step17 两段 BACK 全 PASS。
- UNVERIFIED 4（均为数据态 / 无官方入口，非缺陷）：
  - step03：服务端气泡行无「历史 / 收藏」气泡（数据驱动）；
  - step07：动态区「猜你想搜」缺失（服务端 `hot_guess.list` 当前为空）；
  - step15 / 16：官方 VIP 中心无「关于我们」/「用户协议」入口，
    `AboutActivity` / `LegalTextActivity` 无官方 UI 入径（需 TV `access_key`）。

## 4. 轮次汇总（round-004 ~ round-011）

数字取自各轮 `summary.json` 的 `totals` 与断言计数（脚本实算）及 `REPORT.md` 头部结论；

| 轮次 | 日期 | 步骤 P/F/U | 断言 P/F/U | exit | 新增缺陷 | 要点 |
|---|---|---|---|---|---|---|
| round-004 | 2026-12-19 | 12/0/6 | 77/0/8 | 0 | 0 | P0 官方化验证；step12/13/14 为脚本未适配官方封面预览页（非 App 回归），step14 手动补充实测 PASS |
| round-005 | 2026-12-19 | 14/0/4 | 80/0/5 | 0 | 0 | P0 剥离 + 分区管理精简；step14 为 dump 通道与保活键并发冲突（`could not get idle state.`），手动流程实测 PASS；单步复跑 `round-005-step14-rerun` 仍 UNVERIFIED（确认可复现） |
| round-006 | 2026-12-20 | 15/0/3 | 82/0/3 | 0 | 0 | step14 自动 PASS（round-005 的 UNVERIFIED 消除）；剩余 U 均为按设计 / 数据态 |
| round-007 | 2026-12-20 | 14/0/4 | 81/0/4 | 0 | 0 | step12 新增 1 项 U（数据 / 时序抖动，非 App 回归）；未改任何代码 / 脚本 / 断言 |
| round-008 | 2026-12-22 | 13/1/4 | 78/2/5 | 1 | 2（step17） | **唯一 FAIL 轮**：step17 由 PASS 回退 FAIL（`pixel_diff` MEANDIFF=1.097、`exit_dialog` dump 无弹窗）；诊断结论为**工具断言过时**（App 已落地官方 BACK 两段语义，旧工具仍按一次 BACK 断言弹窗），非 App 缺陷，见 `rounds/round-008/DIAGNOSIS-step17.md` |
| round-009 | 2026-12-22 | 13/0/5 | 81/0/6 | 0 | 0 | step17 恢复 PASS（工具修复验证）；step07 动态区仍 U（工具断言文案过时 + 时序竞态，见 `rounds/round-009/DIAGNOSIS-step07.md`）；step11 直播黑帧但 dump 通道不可用 → U（不判 App 黑屏） |
| round-010 | 2026-12-22 | 13/0/5 | 82/0/5 | 0 | 0 | step07「大家都在搜」PASS（有界轮询修复验证）、「猜你想搜」仍 U（`hot_guess` 空）；step11 仍 U（同 round-009）；APK 与 round-009 相同（`945872d6…`） |
| round-011 | 2026-12-22 | **14/0/4** | **83/0/4** | **0** | **0** | **验收轮**：含线路(14) 多线路 + 重 prepare 保位修复；step11 改善为 PASS；单测 655 |

round-001~003（2026-12-17）为早期收敛轮，见 `FINAL_ACCEPTANCE_REPORT.md` 与
`docs/e2e/README.md` §5 历史记录；不纳入本对齐阶段验收口径，但保留原样不抹除。

## 5. 缺陷与诊断

| 缺陷 / 问题 | 分类 | 结论与处置 |
|---|---|---|
| round-008 step17：`EMU-17-pixel-diff-`、`EMU-17-exit-dialog`（2 个 NEW_DEFECT） | 工具过时 | App 已按官方落地 BACK 两段语义（内容区持焦先 go2Top、顶栏持焦才出退出弹窗）；旧 `step_17` 仍按一次 BACK 断言弹窗。修工具后 round-009 step17 恢复 PASS。原始产物保留未改写 |
| round-009 step07：动态区「猜你想搜 / 热门搜索」UNVERIFIED | 工具过时 + 时序竞态 | 断言文案「热门搜索」过时（官方本地文案为「大家都在搜」）；固定 sleep + 单次 dump 落空。有界轮询（≤9s）修复后 round-010「大家都在搜」PASS；「猜你想搜」随 `hot_guess` 数据态仍 U |
| TV 播放中途黑屏 → 转圈 → 回 0:00 | App 缺陷（已修复） | 根因：重 prepare 丢位置（`detectStall` 12/15s 自愈链 + 4003/1004 解码降级链）。统一 restore intent 修复（`resolveRestoreSeekMs` 边界 + 统一 invalidate），reviewer-14 APPROVE；随 round-011 部署电视，**用户复测待定**。详见 `docs/e2e/evidence/tv-playback-bug-diagnosis.md` |
| step03 / step15 / 16 持续 UNVERIFIED | 数据态 / 无官方入口 | 非缺陷：服务端气泡数据态、官方 VIP 中心无关于 / 用户协议入口；解锁需 TV `access_key` |

## 6. 审查摘要

- 线路(14) 直播 + VOD 多线路：reviewer-11 REJECT → 整改 → reviewer-12 **APPROVE**。
- TV 播放重 prepare 保位修复：reviewer-13 REJECT → 整改 → reviewer-14 **APPROVE**。
- 其余 TRI 实现随 `29c8bc8` / `16721d0` 提交并经 round-004~011 E2E 回归；
  关键结论与证据文件见 `docs/alignment/RESOLUTION.md` §1/§3。

## 7. 电视部署（round-010 / round-011）

| 轮次 | APK | 部署时间（Asia/Shanghai） | 记录 |
|---|---|---|---|
| round-010 | 7,709,582 B，`945872d68992cad9d3973ab79b568349a811d13821e95ab9780df5f50f9ab8c0` | 2026-12-22 19:19:00（`lastUpdateTime`） | `docs/e2e/evidence/tv-deploy-round010.md`（commit `d395c2a`） |
| round-011 | 7,715,142 B，`bdc2f7eae1ed090451a9a73c0ea81885ecb9feeb91f94d93bfac0d14d3752d01` | 2026-12-22 20:16:34（`lastUpdateTime`） | `docs/e2e/evidence/tv-deploy-round011.md`（commit `96b2793`） |

两轮均为 TCL 系统安装服务静默安装（无 `adb install` / `pm install`），sha256 四重一致
（本地 / 设备暂存 / 安装后拉回 base.apk / 安装前旧值对照），零 UI 测试声明；
`firstInstallTime` 保持 2026-12-08，未卸载、未清数据。

## 8. 剩余阻塞项

1. **需 TV `access_key`（扫码登录）**：关于 / 用户协议 / 隐私政策 / 设置列表入口；
   我的资产 / 权益中心（另需 H5 / WebView 承载）。
2. **端点 / 数据未证实**：TRI-05、06、09、10、11、12、14、15、16、18。
3. **数据态 UNVERIFIED**：step03 气泡、step07「猜你想搜」随服务端数据变化。
4. **待用户复测**：TV 播放保位修复（round-011 已装电视）。

## 9. 验收结论

**对齐阶段验收通过**：以 round-011 为验收轮——18 步 exit 0、0 FAIL、0 新增缺陷、
单测 655/0/0/0；34 项 TRI 全部有结论（已实现 18、阻塞 9、不适用 3、记录差异 4，
18+9+3+4=34，见 `RESOLUTION.md` §1）；剩余项均为已证实的阻塞 / 数据态 / 待复测，
无悬空缺陷。阻塞项待解锁条件满足后逐项补实现并以新一轮 E2E 复验。

## 10. 证据索引

- 对齐：`docs/alignment/RESOLUTION.md`、`INVESTIGATION-TRI-05-07.md`、
  `INVESTIGATION-TRI-20-33.md`、`BACKLOG.md` / `triage.jsonl`（初始快照）。
- E2E：`docs/e2e/rounds/round-004` ~ `round-011`（每轮 `REPORT.md` / `summary.json` /
  `defects.json` / `evidence/`）；`rounds/round-008/DIAGNOSIS-step17.md`、
  `rounds/round-009/DIAGNOSIS-step07.md`。
- 电视与诊断：`docs/e2e/evidence/tv-deploy-round010.md`、`tv-deploy-round011.md`、
  `docs/e2e/evidence/tv-playback-bug-diagnosis.md`；总索引 `docs/e2e/EVIDENCE_INDEX.md`。

## 11. 增补（2026-12-22 晚）：登录三模式 + 个人中心 Phase 1 + round-012~014 最终验收

> 本节为增补，不改写 §1~§10 的 round-011 收口记录。代码基线：`647040c`
> （父 `7bb7d29`）；TV 部署记录 `7b0355d`。数字以各轮 `summary.json` /
> `REPORT.md` 为准。

### 11.1 登录三模式对齐（TRI-25 → 已实现）

`LoginActivity` 单页三模式（扫码 / 手机号验证 / 账号密码）：`LoginModeStateMachine`
面板可见性纯状态机、`LoginBusyState`、`SmsResendGate`、`PassportCrypto`
（签名公共参数 / RFC3986 编码 / did16 近似）、`TvPassportHttp` / `TvSmsClient` /
`TvAccountClient` / `TvAuthClient` / `TvAuthStore`。reviewer-18 / 20 / 21 REJECT
→ 整改 → reviewer-22 **APPROVE**；E2E 新增 step18 只切模式不登录，三面板 PASS。
**未证实 / 降级项（不夸大）**：native `signQuery` 细节未逐行取证、deviceDid
为近似实现、`top_speed` / `teenager_mode` 等降级为 `"0"`、memory / mode_switch
等未实现；手机号 / 账号密码真实登录未做真机短信验证。

### 11.2 个人中心页重建 Phase 1

reviewer-17 发现旧「我的覆盖页」错误复刻首页 `VipHeader`（自造会员影视榜 /
大卡 / 小卡 / `live_square_entry`，decoded 无证据）→ 按官方 `MainMyFragment`
重建独立 `MineActivity`：info_bar / vip_bar（combine gating）/ 收藏 / 稍后再看 /
最近常看 / 我的资产（展示 gating）/ history「我在看」/ `settings_title`「常用功能」
+ `setting_rv` 6 列 fallback 10 项（`about`=4 → `AboutActivity` 已通）；
删除旧 overlay / `page_account` / `live_square_entry` / 会员影视榜 / 自研说明弹窗；
`BiliClient` 容器 API 参数 / Cookie / `tv_brand` 官方口径修正。reviewer-23 / 24
REJECT → 整改 → reviewer-25 APPROVE；debugger-mine-nav 修复「子 TextView 吞点击」
→ reviewer-27 APPROVE。step04（MineActivity 锚点）与 step15/16（MineActivity →
关于 → 用户协议）PASS。

### 11.3 轮次 round-012~014

| 轮次 | 步骤 P/F/U | 断言 P/F/U | exit | 单测 | APK | 要点 |
|---|---|---|---|---|---|---|
| round-012 | 13/2/4 | 93/4/4 | 1 | 738/0/0/0 | `86bdc108…`（7,748,917 B） | 19 步首跑：step04 顶部 dump 锚点 FAIL（下滚 dump 含锚点）、step12 首帧 uniform FAIL（redroid screencap 瞬态灰帧，非 app 回退）、step15/16 未达目标页（子 TextView 吞点击）；step18 PASS |
| round-013 | **17/0/2** | **104/0/2** | **0** | **741/0/0/0** | `2e44112d…`（7,749,210 B） | round-012 全部 FAIL/NEW_DEFECT 消除；selftest 409/409 |
| round-014 | **17/0/2** | **104/0/2** | **0** | **741/0/0/0** | `2e44112d…`（7,749,210 B） | **最终验收轮**：与 round-013 完全一致；selftest **412/412**；`defects.json=[]`；commit `647040c` |

工具现为 **19 步**，selftest `run_round.py` 412/412 + `pngstat.py` 12/12，
设备 redroid14（`emulator-5556`）。剩余 UNVERIFIED 2 均为数据态：
step03 气泡行无历史 / 收藏气泡；step07「猜你想搜」缺失（`hot_guess` 空，
「大家都在搜」PASS）。

### 11.4 剩余阻塞与 TV 部署现状

1. **个人中心 Phase 2/3 未实现（点击安全 no-op）**：setting grid 其余 12 项
   目标页、`switch_account`、vip_bar 四钮（vip_buy / privilege / capital /
   coupon → H5 或缺数据）、`cl_my_asset` → `/coupon`、container_watch_later /
   hot 点击、`his_favo_guide_model`；WebView / H5 宿主无，资产 / 权益 H5 需
   TV `access_key` + WebView，myinfo / combine 需 `access_key` 实测。
   任务清单见 `docs/alignment/PHASE2_BACKLOG.md`。
2. **登录未证实项**：见 §11.1（`signQuery`、deviceDid、`top_speed` /
   `teenager_mode`、真机短信验证）。
3. **TV 部署 round-014 BLOCKED**：2026-12-22 23:08–23:10 隧道正常但电视
   `192.168.15.127:5555` adb offline，未安装、未发 POWER / 未唤醒
   （`docs/e2e/evidence/tv-deploy-round014.md`）；**电视当前仍为 round-011
   APK**（`bdc2f7ea…`）。待物理唤醒后重跑部署流程。
4. 其余阻塞不变：TRI-05、06、09、10、11、12、14、15、16、18（端点 / 数据
   未证实）；TV 播放保位修复用户复测待定。

## 12. 增补（2026-12-23）：Phase 2 首批与 round-015

> 本节为增补，不改写 §1~§11 的收口记录。代码基线：`a8b5fb7`
> （父 `ae77171`）。数字以 `docs/e2e/rounds/round-015/summary.json` /
> `REPORT.md` / `evidence/phase2-supplement.md` 为准。

### 12.1 Phase 2 首批实现

- **WebView / H5 宿主与 `H5Url`**：`H5Url`（https-only 校验 / `appendQuery` /
  官方常量 / `privilegeUrl` / `capitalUrl`）；`WebViewActivity` /
  `ScrollableWebViewActivity`（extras `url` / `autoFocus` / `from`，BACK
  `canGoBack→goBack` 否则 `finish`，JS / DOM storage 最小集，
  `activity_web.xml`）；Mine 接线：code 7 权限信息 →
  `ScrollableWebViewActivity` + 官方兜底 URL、code 15 项目指引 →
  `WebViewActivity` + 官方兜底 URL + `from`、privilege / capital /
  `cl_my_asset` 经 URL 判定非空才开 WebView，否则 no-op。
- **NetDiagnosis（code 5）**：`NetDiagnosisActivity` / `NetDiagnosisLogic` /
  `PingRunner` / `NetworkChecker`；TV 段恒 SUCCESS、仅 ROUTE ERROR + 短路；
  IPv4 / IPv6 网关；`diagnosis_internet` 键；runner 超时 / 读流防御；
  `NetDiagnosisTest` 34。
- **HelpFeedback（code 11，部分）**：`HelpFeedbackActivity` / `HelpPageLogic`；
  `BiliClient.fetchHelpTabAndContent`（GET `/x/tv/personal_center/help_self`）；
  QA 展开、`show_entry` 客服条点击安全 Toast 降级、jump https 跳 WebView、
  image 占位、WebView tab type2、FEEDBACK / KEFU 安全占位、解析防御 /
  默认值；`HelpFeedbackTest` 22。提交端点与 FEEDBACK / KEFU 完整流程延后。
- **Mine 集成**：`isImplementedCode={4,5,7,11,12,15}`；`shouldShowTvAssistant()=false`
  + `resolveSettingCodes` 过滤 code 16；`routeClassName` /
  `shouldJumpPlayerCheck` / `resolvePlayerCheckUrl`；Manifest 注册
  `NetDiagnosisActivity` / `HelpFeedbackActivity`；`MineActivity` case 5/11/12
  接线，code 12 仅 uri 合法 https → WebView，否则 no-op
  （`enableLab=false` 常量注释无 AB 来源）；`MinePageTest` 36。

### 12.2 审查与验证

- 审查：reviewer-33（WebView）**APPROVE**；reviewer-34（NetDiag）REJECT →
  worker-netdiag-fix 整改 → reviewer-36 **APPROVE**；reviewer-35
  （HelpFeedback）REJECT → worker-help-feedback-fix → reviewer-37 REJECT →
  worker-helpfeedback-fix2 → reviewer-38 **APPROVE**。
- 全量单测 **818/0/0/0**（较 round-014 的 741 增长 +77）；工具 selftest
  `run_round.py` **412/412**、`pngstat.py` 12/12。

### 12.3 round-015 结果与 Phase 2 补充实测

| 项 | 值 |
|---|---|
| 步骤 | 19 步 **PASS 17 / FAIL 0 / UNVERIFIED 2**（step03 / step07 数据态）；断言 **P104 / F0 / U2**（106 条）；`defects.json` 0 个缺陷 |
| APK | 7,785,557 B，sha256 `dde75393cf0280d7ac2c13ccb316edcc7b69ffc0e616780a78e3d16775a93168` |
| 与 round-014 | 判定完全一致（无回归）；单测 741 → 818 |

Phase 2 补充实测（`rounds/round-015/evidence/phase2-supplement.md` +
`phase2-dumps/` + `phase2-shots/`，2026-12-23 00:23:57→00:25:21 CST）：
code 5 网络诊断四段均「正常」，`check_result` 变「网络一切正常哦~」；
code 11 帮助与反馈进入，7 tabs、首 tab 安全占位；code 7 权限信息 →
`ScrollableWebViewActivity` 加载权限说明页；code 15 项目指引 →
`WebViewActivity` 加载投屏指引；四项均无目标包崩溃。实际官方文案
code7=「权限信息」、code15=「项目指引」（非任务描述的「协议&隐私保护」
/「扫码投屏」）。

### 12.4 TV 部署现状

round-014 部署两次尝试均 **BLOCKED**：2026-12-22 23:08–23:10 首次尝试及
23:20–23:22 重试（`docs/e2e/evidence/tv-deploy-round014.md` §7），电视
`192.168.15.127:5555` adb offline、隧道正常，未安装、未发 POWER / 未唤醒。
round-015 部署亦 **BLOCKED**（2026-12-23 00:33–00:34，`docs/e2e/evidence/tv-deploy-round015.md`：
两轮 `tvconnect.sh` 均因跳板机 `weather` ssh 超时 / `tailscale` offline 未建
隧道，未安装）。**电视当前仍为 round-011 APK**（`bdc2f7ea…`）。剩余阻塞见
`docs/alignment/PHASE2_BACKLOG.md` §7：
设置 / 隐私 / 通知 / 模式 / 升级、player_lab / 检测完整页、FEEDBACK/KEFU、
资产 coupon/H5 需 `access_key`、watch_later/hot/his_favo_guide、
switch_account。

## 13. 增补（2026-12-23）：Phase 2b 与 round-017

> 本节为增补，不改写 §1~§12 的收口记录。代码基线：`16f0abf`
> （父 `31ed8e6`）。数字以 `docs/e2e/rounds/round-016/`、
> `docs/e2e/rounds/round-017/`（`REPORT.md` / `summary.json` /
> `evidence/phase2b-supplement.md` / `evidence/build-and-tests.txt`）为准。
> `docs/e2e/evidence/tv-deploy-round017.md` 已由另一成员生成（2026-12-23
> 01:45–01:46，**BLOCKED**：跳板机 `weather` 离线，未安装），本文只读引用、
> 未修改；电视当前仍为 round-011 APK。

### 13.1 Phase 2b 实现

- **播放器 903 问题反馈（TRI-18 已实现）**：直播 46 更多面板行序 901→903；
  VOD/PGC 设置面板「更多」行序 906→902→903→908→911（907/910 仍不展示）；
  点击 903 暂停播放（`userPaused`）并
  `startActivityForResult(HelpFeedbackActivity, 0x3040)`，打开官方 `/faq` 页；
  返回焦点恢复（直播 `showMenu` 回焦 / 设置 `restoreAtMoreRow`）；
  `feedbackLaunchPending` OK-UP 吞键守卫（唯一发键点在 `openHelpFeedback`
  try/catch 内；启动异常 catch 清 pending + Toast + restore）；触摸 903 行
  直达，不分流 `selectedRow`。审查 reviewer-39 / 41 REJECT → 整改 →
  reviewer-41 REJECT（启动异常）→ fix2 → reviewer-43 **APPROVE**。
- **通知中心 `NotificationCenterActivity`（code 14）**：两 Tab——系统通知
  （type=1）/ 预约提醒（type=2）；`GET /x/tv/message/list`
  （`list` / `has_read_all` / `cursor` int 官方字段）；`POST /x/tv/message/read/one`、
  `/read/all`；分页 / 空 / 错误 / 重试；点击 jump_url 空 → return，否则先
  `readIt` + https → `WebViewActivity`，非 https no-op；每 Tab 独立
  `TabState` / 代次守卫 / `readAllInFlight`；`has_read_all==1` 显示全部已读。
  官方 fallback `[0,8,11,1,4,5,6,7,12,15]` 不含 14：旧样式 fallback 不显示
  通知中心，服务端 settings 含 14 才显示（官方口径）。Mine 集成：
  `isImplementedCode={4,5,7,11,12,14,15}`；`routeClassName(14)=NotificationCenterActivity`；
  `MineActivity` case 14；Manifest 注册。审查 reviewer-40 / 42 REJECT →
  fix → reviewer-42 REJECT（code 小数）→ fix2 → reviewer-44 **APPROVE**。

### 13.2 round-016 / round-017 结果

| 轮次 | 步骤 P/F/U | 断言 P/F/U | exit | 单测 | APK | 要点 |
|---|---|---|---|---|---|---|
| round-016 | 16/1/2 | 103/1/2 | 1 | 843/0/0/0 | `bf3ba760…`（7,801,235 B） | **环境瞬断留档**：唯一 FAIL 为 step00 `network_reachability`（`api.bilibili.com` 不可达，1 个 environment NEW_DEFECT `EMU-00-network-reachability`）；成员中断，**无完整 REPORT.md**，留档 summary/defects/asserts/dumps 与部分 `evidence/phase2b-supplement*.md` |
| round-017 | **17/0/2** | **104/0/2** | **0** | **843/0/0/0**（60 个 XML） | **`bf3ba76082249000c64432e1d6ea992e9f995fd3d9487a6585d329558228032a`**（7,801,235 B） | **Phase 2b 最终验收**：与 round-015 判定一致（PASS 17 / FAIL 0 / UNVERIFIED 2，step03 / step07 数据态）；`defects.json=[]`；step00 环境瞬断已恢复；selftest 412/412 + 12/12 |

Phase 2b 补充实测（`rounds/round-017/evidence/phase2b-supplement.md` +
`phase2b-dumps/` + `phase2b-shots/`）：通知中心直启成功——Tab 系统通知
3 条真实数据 / 切换预约提醒空态「暂无通知」（未从 Mine 网格进入，因官方
fallback 不含 14）；903 经 VOD 设置面板 → 更多 → 问题反馈成功到达
`HelpFeedbackActivity`（导航第 3 次尝试成功，按键导航不稳如实记录）。
全量单测 **843/0/0/0**（较 round-015 的 818 增长 +25）。

### 13.3 剩余阻塞与 TV 部署现状

剩余：setting grid 设置 / 隐私 / 模式 / 升级、`player_lab` 与播放器检测
完整页（code 12 目前仅 uri 门控）、帮助反馈 FEEDBACK / KEFU 提交端点、
`switch_account`、vip_bar 中 vip_buy / coupon 与 `cl_my_asset` → `/coupon`、
watch_later / hot 点击、`his_favo_guide_model`；TRI-05、06、09、10、11、
12、14、15、16 仍阻塞（端点 / 数据未证实）。任务清单见
`docs/alignment/PHASE2_BACKLOG.md` §7.1。TV 部署：round-017 **BLOCKED**
（2026-12-23 01:45–01:46，`docs/e2e/evidence/tv-deploy-round017.md`），
电视当前仍为 round-011 APK（`bdc2f7ea…`）。

## 14. 增补（2026-12-23）：Round 5 与 round-018

> 本节为增补，不改写 §1~§13 的收口记录。代码基线：`df8e86e`
> （父 `8842274`，已推送）。数字以 `docs/e2e/rounds/round-018/`
> （`REPORT.md` / `summary.json` / `defects.json` /
> `evidence/build-and-tests.txt` / `evidence/upgrade-supplement.md`）为准。
> `docs/e2e/evidence/tv-deploy-round018.md` 已由另一成员生成（2026-12-23
> 02:47–02:48，**BLOCKED**：跳板机 `weather` 离线，未安装），本文只读
> 引用、未修改；电视当前仍为 round-011 APK。

### 14.1 官方 fallback 文案修正

`MinePageLogic` fallback 文案按官方口径修正：code 4「关于我们」、6
「播放实验室」、7「协议&隐私保护」、8「模式切换」、12「播放检测」、
15「扫码投屏」、16「TV 助手」；旧「关于 / 播放器实验室 / 权限信息 /
切换模式 / 播放器检测 / 项目指引 / 电视助手」弃用。审查 reviewer-49
复核通过。

### 14.2 版本升级 code 1（已实现，有意简化登记）

- **列表副文案**：`tv_prompt`（`item_setting.xml` 新增）——
  `version.hasUpdate` → `setting_need_upgrade`「有新版本」（#e9653a
  加粗）；否则「已是最新版本」（#66eeeeee）；`bindSettingsFromServer`
  保留 `version.hasUpdate`。无 server `version` 数据时 `tv_prompt`
  为 GONE（round-018 补充实测未观察到副文案，如实记录）。
- **点击检查**：Toast「检查中」+ 防重入 → `GET
  https://api.bilibili.com/x/tv/upgradeV2`（`mobi_app=android_tv_yst` /
  `model` / `sdkint` / `channel=master` / `seed=50` / `sysver` / `brand`；
  `fawkes_app_key` 未证实，不发送）→ 解析 `BiliUpgradeInfoV2`（含升级
  Patch `new_id` / `old_id`）；null / 错误 → Toast「已经是最新版本」；
  `isChannel` → 无动作；否则打开 `UpgradeActivity`。
- **UpgradeActivity**：`activity_upgrade_dialog`（title / message /
  progress / downloading / ensure / cancel）；`is_force` / `is_upgrade==0`
  规则、ensure / cancel / back；AsyncTask 下载（10s 超时、Content-Type
  校验 apk / octet-stream、`externalFilesDir("update")/bilibili_<build>.apk`
  fallback `cacheDir/update`、size + MD5 校验、失败删除、进度、
  `isCancelled` / `onCancelled`、日志）；FileProvider 安装（`file_paths`
  收窄）、SDK ≥ 26 未知来源权限（0x2766）流程、`REQUEST_INSTALL_PACKAGES`；
  Manifest 注册。
- **有意简化（`UpgradeLogic` / `UpgradeActivity` / `MineActivity`
  三处注释登记）**：`isUpgrade==1` 与 `!=1` 都开弹窗内下载（官方 `a$d`
  是 `isUpgrade==1` 后台 `util/d` 下载）；品牌旁路 kukai / konka / TCL、
  自动检查 `a.d`、`patch` / `is_push` / `is_gray` / `policy` 语义延后。
- 审查：reviewer-49 REJECT → fix → reviewer-51 **APPROVE**。
  `isImplementedCode={1,4,5,7,11,12,14,15}`。

### 14.3 E2E 工具 21 步（step19 / step20）

- step19 `mine-phase2-pages`：气泡 → Mine：网络诊断 →
  `NetDiagnosisActivity` + 终态结果轮询（≤60s）；帮助与反馈 →
  `HelpFeedbackActivity` 标题 + 至少一个 Tab（有界轮询 10s）；协议&隐私
  保护 → `ScrollableWebViewActivity`；扫码投屏 → `WebViewActivity`；
  两级 tap、`tap_missed` 判据、tag 唯一 `19-code*`。
- step20 `notification-center-direct`：直启
  `NotificationCenterActivity`；标题 + 双 Tab；焦点门控切 Tab，不发无
  门控 CENTER。
- 审查：reviewer-48 REJECT → worker-harness-013-fix →
  reviewer-50 **APPROVE**。工具 selftest **429/429**、`pngstat.py`
  12/12。

### 14.4 round-018 结果与升级补充实测

| 项 | 值 |
|---|---|
| 步骤 | 21 步 **PASS 19 / FAIL 0 / UNVERIFIED 2**（step03 / step07 数据态）；断言 **P120 / F0 / U2**（122 条）；`defects.json=[]`；exit 0；2026-12-23 02:32–02:41，墙钟 546s |
| 单测 | **862/0/0/0**（62 个 XML；较 round-017 的 843 增长 +19） |
| APK | 7,818,048 B，sha256 `c837af07195cc2c09f8367f11c8955d25eb45eeb6eee1844dfcf8d0be29c274c` |
| step19 / step20 | step19 PASS（P10）、step20 PASS（P6），首次自动化 |

升级补充实测（`rounds/round-018/evidence/upgrade-supplement.md`，
02:42→02:44）：Mine「版本升级」行在场；无 server `version` 数据时
`tv_prompt` GONE（未观察到副文案）；tap 后发出 `GET upgradeV2` 返回
空 → 日志「接口数据为空」→ 前台仍 `MineActivity`、无
`UpgradeActivity`、无崩溃；Toast 未捕获，如实记录。未实际下载 /
安装。

### 14.5 剩余阻塞与 TV 部署现状

剩余：setting grid 设置 / 隐私 / 模式（code 0 / 13 / 8）、`player_lab`
与播放器检测完整页（code 12 目前仅 uri 门控）、帮助反馈 FEEDBACK /
KEFU 提交端点、`switch_account`、vip_bar 中 vip_buy / coupon 与
`cl_my_asset` → `/coupon`、watch_later / hot 点击、
`his_favo_guide_model`；版本升级延后项见 §14.2；TRI-05、06、09、10、
11、12、14、15、16 仍阻塞（端点 / 数据未证实）。任务清单见
`docs/alignment/PHASE2_BACKLOG.md` §7.2。TV 部署：round-014/015/017
均 BLOCKED；round-018 部署亦 **BLOCKED**（2026-12-23 02:47–02:48，
`docs/e2e/evidence/tv-deploy-round018.md`，跳板机 `weather` 离线，未安装）；
电视当前仍为 round-011 APK（`bdc2f7ea…`）。

## 15. 增补（2026-12-23）：Round 6 与 round-019/020（最终验收）

> 本节为增补，不改写 §1~§14 的收口记录。代码基线：`f795500`
> （父 `be0bd92`，已推送）。数字以 `docs/e2e/rounds/round-019/`、
> `docs/e2e/rounds/round-020/`（`REPORT.md` / `summary.json` /
> `defects.json` / `evidence/build-and-tests.txt` /
> `evidence/setting-supplement.md` / `evidence/smoke-supplement.md`）为准。
> `docs/e2e/evidence/tv-deploy-round020.md` 已由另一成员生成（2026-12-23
> 03:41，**BLOCKED**：跳板机 `weather` 离线，未安装），本文只读引用、
> 未修改；电视当前仍为 round-011 APK。

### 15.1 SettingActivity（code 0 / 13，已实现）

- **入口与左栏**：`activity_setting` 左栏四 tab——播放设置 / 隐私设置 /
  高级设置 / 分区管理，右栏内容容器；`bundle_position` int 优先、
  string 兜底解析（缺失 / 越界 → 0）；code 0 → pos 0、code 13
  （`privacy_settings` / info_bar privacy）→ pos 1。Manifest 已注册；
  `MinePageLogic` `isImplementedCode` 增 0 / 13（`{0,1,4,5,7,11,12,13,14,15}`）、
  `routeClassName(0/13)=SettingActivity`；`MineActivity` case 0 / 13 接线。
  纯逻辑在 `SettingPageLogic`（零 Android 依赖）。
- **播放设置（已实现并实测）**：仅有真实消费点 / 数据的两行——清晰度
  （复用 `Prefs.getQuality()`，`PlayerActivity` 起播消费；实测当前
  720P 高清 selected）、在线人数显示（`Prefs.getOnlineDisplay()`；
  实测开启只读）。其它行（画面比例 / 编码格式 / 跳过片头片尾 / 开机
  自动播放 / 音量均衡 / 解码等）因无消费点 / 数据未展示，`SettingPageLogic`
  gating 逻辑由单测覆盖，不做假入口。
- **隐私设置**：`GET /x/tv/setting/privacy?access_key`（`TvAuthStore`
  key / 空串 fallback）；列表过滤 `radio==null` / labels 空项；点击不同
  项 → 立即提交 `POST /x/tv/setting/privacy_submit?access_key&
  guest_access_key&appkey`，JSON body 官方形状
  `{"settings":[{"name":...,"radio_selected":...}]}`；同值 no-op；
  防重入；成功才更新本地 `selected`，失败不改本地 + Toast；加载 / 空 /
  错误 + 重试；缓存，二次进入不重复请求。本地 `home_switch` 追加与
  末尾「注销账号」未实现（注释登记）。
- **高级设置**：个性化推荐 switch——`Prefs` 键
  `" individuation_setting_switch"`（前导空格实证，默认 true）；关闭时
  确认对话框「关闭个性化内容推荐」/「保持现状」「关闭」；`GET
  /x/tv/global_config` 获取 `feedIntroduce.desc` 说明（失败回落本地
  文案 + 错误重试）；开启方向直接持久化。
- **分区管理**：tab 临时复用现有 `RegionManageActivity`（启动；返回后
  选中状态保持），不复制第二套实现。
- 审查：reviewer-46 规格 → worker-setting-page → reviewer-53 **REJECT**
  （提交体形状、pane 重入缓存、tab3 初始、guest 脱敏、低项）→
  worker-setting-page-fix → reviewer-54 **APPROVE**。

### 15.2 Mine 未登录态对齐（reviewer-52 调查后修复）

- 未登录 `switch_account`「立即登录」点击 → `LoginActivity`；已登录
  「账号管理」点击 no-op（账号管理页未实现）；未登录 `logoutTip`
  「登录后解锁更多权益」；`guestName` 仅服务端 `info.guestName` 非空
  显示、空则 GONE（不再显示「未登录」）；旧字符串
  `mine_not_logged_in` / `mine_login_action` 删除。
- 统一登录谓词 `MinePageLogic.isLoggedIn(AuthSession.isLogin(),
  TvAuthStore.isValid())` 用于 `switch_account` 点击、
  `applyLocalAccountFallback`、`applyVipBar` / `shouldShowVipBar`；
  `applyAccountInfo` 复位 `switch_account` 文案。
- 审查：worker-mine-login-state → reviewer-55 **REJECT**（`AuthSession.isLogin()`
  生产恒 false 误判 TV 登录用户）→ worker-mine-login-state-fix →
  reviewer-56 **APPROVE**。reviewer-52 其它结论：直播菜单 type=41 官方
  存在且 app 一致，无需改；营销气泡落点 `MineActivity` 系无
  `VipActivity` 的代理（P3 保持，注明）。

### 15.3 round-019 / round-020 结果与补充实测

| 轮次 | 步骤 P/F/U | 断言 P/F/U | exit | 单测 | APK | 要点 |
|---|---|---|---|---|---|---|
| round-019 | **19/0/2** | **120/0/2** | **0** | **885/0/0/0**（63 个 XML） | **7,846,816 B**，`b8cbebf9cca40c72ed13f3a04c4bcca7e009fc05d3bd3c895425314adb163413` | 21 步（03:13–03:22，547s）；`defects.json=[]`；Setting 修复版，未含最终登录谓词修复；selftest 429/429 + 12/12 |
| round-020 | **19/0/2** | **120/0/2** | **0** | **887/0/0/0**（63 个 XML） | **7,847,065 B**，`1e526fc70ea0a39ca1c78ab2a58a6b5fee48b6f675384da713306e4772f01e33` | **最终验收**（03:27–03:36，539s）；登录谓词小修重跑，较 round-019 增长 +2；`defects.json=[]`；selftest 429/429 + 12/12 |

两轮 UNVERIFIED 2 均为数据态（step03 气泡、step07「猜你想搜」
`hot_guess` 空），非缺陷。Setting 补充实测
（`rounds/round-019/evidence/setting-supplement.md`）：Mine tap「设置」
→ `SettingActivity` 四 tab；播放设置（清晰度 720P、在线人数开启只读）；
隐私设置加载成功（同步历史记录 / 展示收藏记录均开启）；高级设置个性化
推荐开启 + 服务端说明文字 + 点关闭弹出确认框（「保持现状」/「关闭」）
选「保持现状」；分区管理 tap → `RegionManageActivity` → BACK 返回；
已登录 `switch_account` tap no-op；无崩溃。round-020 轻量补充核验
（`rounds/round-020/evidence/smoke-supplement.md`）：`SettingActivity`
四 tab、隐私加载 2 项、已登录 `switch_account` no-op，无崩溃；完整四
tab 实测引用 round-019。

### 15.4 剩余阻塞与 TV 部署现状

剩余：setting grid 模式（code 8）、`player_lab`（code 6）与播放器检测
完整页（code 12 目前仅 uri 门控）、帮助反馈 type1/3（FEEDBACK / KEFU）
提交端点、myinfo / combine 实测、vip / coupon 与 `cl_my_asset` →
`/coupon`、已登录 `switch_account` 账号管理页、watch_later / hot
点击、`his_favo_guide_model`；设置页未实现子项（播放其余行、隐私
`home_switch` / 注销账号）；版本升级延后项见 §14.2；TRI-05、06、09、
10、11、12、14、15、16 仍阻塞（端点 / 数据未证实）。任务清单见
`docs/alignment/PHASE2_BACKLOG.md` §7.3。TV 部署：round-014/015/017/018
均 BLOCKED；round-020 部署亦 **BLOCKED**（2026-12-23 03:41，
`docs/e2e/evidence/tv-deploy-round020.md`，跳板机 `weather` 离线，未安装，
只读引用）；电视当前仍为 round-011 APK（`bdc2f7ea…`）。

## 16. 增补（2026-12-23）：Round 7 与 round-021/022（最终验收）

> 本节为增补，不改写 §1~§15 的收口记录。代码基线：`97b70e8`
> （父 `ede5b45`，已推送）。数字以 `docs/e2e/rounds/round-021/`、
> `docs/e2e/rounds/round-022/`（`REPORT.md` / `summary.json` /
> `defects.json` / `evidence/build-and-tests.txt` /
> `evidence/playerlab-supplement.md` / `evidence/smoke-supplement.md`）
> 为准。`docs/e2e/evidence/tv-deploy-round022.md` 已由另一成员生成
> （2026-12-23 04:42，**BLOCKED**：跳板机 `weather` 离线，未安装），
> 本文只读引用、未修改；电视当前仍为 round-011 APK。

### 16.1 PlayerLabActivity（code 6 播放实验室，已实现：仅本地项）

- `PlayerLabActivity` + `PlayerLabLogic`：映射 stored 1→index1 开启、
  0→index2 关闭、其它→index0 自动；reset `{-1,-1,0}`；`isDirty` 快照；
  `rowsFor` gating（倍速恒显 + 4K，无 TopSpeed 能力时显示）；`Prefs`
  追加 `lab_speed` / `lab_4k` / `lab_interaction` 默认 `-1` / `-1` / `0`。
- 布局 `activity_player_lab`（标题「播放实验室」、说明、列表、恢复默认
  配置）+ `item_player_lab_setting` + `strings_player_lab`（官方文案含
  `lab_warning_*` 官方原拼写 `messge`）；倍速 / 4K 行三 chip
  自动 / 开启 / 关闭，选中即写 prefs（不发网络请求）、原地更新保持焦点
  （`buildChipsOnce` / `updateChip` / `restoreChipFocus` / 无焦兜底
  `focusFallback`）；恢复默认配置无确认写 reset 并刷新；BACK 脏检查
  对话框（提示 / 确定 / 重新设置；正 finish、负仅关闭对话框）；onDestroy
  清理。
- 跳过（注释登记）：top_speed 版本切换（无 SuperSpeedOpened）、远程
  `GET /x/tv/setting/player` 追加项（无 danmakuDynamicOpen；
  `lab_interaction` 仅本地键）、官方 TopSpeed reset、SettingAdapter uri
  优先。集成：`MinePageLogic` `isImplementedCode` 加 6（现
  `{0,1,4,5,6,7,11,12,13,14,15}`）+ `routeClassName=PlayerLabActivity`；
  `MineActivity` case 6；Manifest 注册。
- 审查：reviewer-57 规格 → reviewer-59 REJECT（焦点丢失 / 次要）→
  worker-playerlab-fix（`buildChipsOnce` / 原地更新 / `rowsFor` 唯一
  入口 / 删 `OPTION_LABELS`）→ reviewer-61 REJECT（残留 else
  `notifyDataSetChanged`）→ worker-playerlab-fix2 → reviewer-62
  **APPROVE**。

### 16.2 E2E 工具 22 步（step21 `setting-pages`）

- step21 `setting-pages`：Mine→设置→`SettingActivity`；四 tab；播放默认
  两行 AND（清晰度 + 在线人数显示）；隐私终态（list / retry / empty /
  超时）；高级设置「个性化推荐」+ 关闭确认框（仅当原开启→tap 关闭→
  对话框断言→tap 保持现状，需屏内门控 + 对话框消失 + 仍开启）；分区→
  `RegionManageActivity`→BACK；全程无盲 CENTER 不点「关闭」。
- 审查：reviewer-58 REJECT（负例 dump 队列错位等）→ worker-harness-014-fix
  → reviewer-60 **APPROVE**。工具 selftest **443/443**（较 429 增长 +14，
  含修正），`pngstat.py` 12/12。

### 16.3 reviewer-57 剩余建议

- **AccountManager 不建议实现**：删除当前账号 = 退出登录红线，无多账号
  凭据库；仅只读展示可选。
- **change_mode 可派半屏 + 本地存储**（接口切换二期）：注意 model==5 强制
  `mid_model=0`、仅 `mid_model==5` 才 switch_mode；
  `TeenagerHalfScreenActivity` 读 `/x/tv/modes`；mode 3 分支未证实。
- **container_watch_later 可派极简页**：复用 `BiliClient` to_views；官方
  实际路由 `/favorite showWatchLater=true`。
- **container_hot 目标 URI 未证实，不派**；**HelpFeedback type1/3 维持占位**。

### 16.4 round-021 / round-022 结果与补充实测

| 轮次 | 步骤 P/F/U | 断言 P/F/U | exit | 单测 | APK | 要点 |
|---|---|---|---|---|---|---|
| round-021 | **20/0/2** | **130/0/2** | **0** | **907/0/0/0**（64 个 XML） | **7,857,671 B**，`64a6abb64df86444085e98819cd6cc995157a686ce643ee2a53d85820cf8d634` | 22 步（04:14–04:23）；`defects.json=[]`；step21 PASS（P10）；selftest 443/443 + 12/12 |
| round-022 | **20/0/2** | **130/0/2** | **0** | **907/0/0/0**（64 个 XML） | **7,857,742 B**，`b03c16ee18af2bea884ec5d5bd794af01d25671763b211760dfea059434dc885` | **最终验收**（04:28–04:38，含 PlayerLab 最后一次小修）；`defects.json=[]`；selftest 443/443 + 12/12 |

两轮 UNVERIFIED 2 均为数据态（step03 气泡、step07「猜你想搜」
`hot_guess` 空），非缺陷。PlayerLab 补充实测
（`rounds/round-021/evidence/playerlab-supplement.md`）全通过：Mine tap
播放实验室→倍速 / 4K 自动→tap 开启→BACK 弹提示 / 确定 / 重新设置→
重新设置仅关框保留开启→恢复默认配置回自动→BACK 直接回 Mine 无对话框；
prefs 回到 `-1` / `-1` / `0`。round-022 轻量 smoke
（`rounds/round-022/evidence/smoke-supplement.md`）：Mine→播放实验室→
标题 / 行齐备、prefs 未变、BACK 直接回 Mine（无对话框）→Main。

### 16.5 剩余阻塞与 TV 部署现状

剩余：setting grid 模式（code 8）、播放器检测完整页（code 12 目前仅
uri 门控）、帮助反馈 type1/3（FEEDBACK / KEFU）提交端点、myinfo /
combine 实测、vip / coupon 与 `cl_my_asset` → `/coupon`、已登录
`switch_account` 账号管理页（不建议实现）、watch_later 极简页 / hot
点击（未证实不派）、`his_favo_guide_model`；播放实验室远程 / TopSpeed
延后项见 §16.1；TRI-05、06、09、10、11、12、14、15、16 仍阻塞
（端点 / 数据未证实）。任务清单见
`docs/alignment/PHASE2_BACKLOG.md` §7.4。TV 部署：round-014/015/017/
018/020 均 BLOCKED；round-021 无记录；round-022 部署亦 **BLOCKED**
（2026-12-23 04:42，`docs/e2e/evidence/tv-deploy-round022.md`，
跳板机 `weather` 离线，未安装，只读引用）；电视当前仍为
round-011 APK（`bdc2f7ea…`）。

## 17. 增补（2026-12-23）：Round 8 与 round-023~025（最终验收）

> 本节为增补，不改写 §1~§16 的收口记录。代码基线：`a737a86`
> （父 `9cea277`，已推送）。数字以 `docs/e2e/rounds/round-023/`、
> `round-024/`、`round-025/`（`REPORT.md` / `summary.json` /
> `defects.json` / `evidence/build-and-tests.txt` /
> `evidence/phase2c-supplement.md` / `evidence/phase2c-recheck.md` /
> `evidence/type1-fix-verify.md` / `evidence/type1-recheck.md`）
> 为准。`docs/e2e/evidence/tv-deploy-round025.md` 由另一成员尝试
> 生成（可能刚生成），本文只读引用、未修改；电视当前仍为 round-011
> APK。

### 17.1 稍后再看 WatchLaterActivity（已实现；容器可见性待 access_key 数据）

- Mine `container_watch_later` 点击：统一登录谓词（`webLogin ||
  tvValid`）未登录 → `LoginActivity`；已登录 → `WatchLaterActivity`。
- `WatchLaterLogic`：`buildUrl`（pn≥1、ps=100、guide 缺省 `"0"`）；
  解析 `/x/tv/to_views` → `WatchLaterContent{cards,page}`（`AutoPlayCard`
  的 card_id / card_type / title / desc / subtitle / horizontal_url /
  vertical_url / cornermark / uploader；`WatchPage` 裸 int）；`hasMore`
  （有 pages 时 `pn<pages`，否则 `pn*ps<total`，注明偏离官方
  `ceil(total/32)` quirk）；`dedupeAppend`；`coverUrl`（horizontal 优先 /
  vertical 兜底）；`clickAction`（card_id>0 → PLAY，否则 TOAST）；
  `emptyKey`（`no_watch_later_data` / `not_login_watch_later`）；
  `accessKeyForRequest` 仅 `TvAuthStore` 有效取 key，否则 `""` 照调。
- `BiliClient`：`watchLaterUrl` 三参重载 + `fetchWatchLaterPaged`
  （`getRaw` + 解析）；Activity 4 列网格复用 `item_fav_card` /
  `PgcAdapter.loadCover`，滚动 / 末卡触底分页防重入，首屏
  loading / 空 / 错 + 重试，追加失败保留列表 + Toast；点击 →
  `PlayerActivity` `EXTRA_AID` 或 Toast；Manifest 注册。
- **未做**：时长 / 进度 / 集数派生字段、PGC / 课堂 / 直播分流、删除长按。
  Mine 容器可见性依赖 `access_key` 数据：模拟器 Web Cookie 登录
  （`uname=lsCoco`）无 TV `access_key` 时不请求 `fetchWatchLater`、
  容器保持 GONE，Mine→WatchLater 跳转未实测（round-023
  `evidence/phase2c-supplement.md` §1）；直启 WatchLaterActivity
  round-023 `cards=2`、round-024 `cards=0`（数据态变化）。
- 审查：reviewer-66 **APPROVE**。

### 17.2 HelpFeedback type1 / type3 展示版（已实现：无提交）

- type1「快捷反馈」：6 分类（播放卡顿 483 / 音画不同步 484 /
  黑屏 花屏 482 / 频繁加载失败 486 / 闪退、设备响应慢 487 /
  无法播放 488，以源码 `HelpPageLogic.FEEDBACK_CATEGORIES` 为准）；
  `short_feedback_docs`（GET，`FeedbackDoc{type,doc}`）首条 type 匹配
  doc 经 `HtmlCompat` 渲染；官方双 QR 图片 URL（`sl7TuSshsP.png`
  反馈 QQ 群 / `IZxSBvcSK4.png` 微信公众号）Glide 加载；无提交。
- type3「联系客服」：标题 → QR → 设备信息（设备型号 / 设备 ID / MID /
  当前版本，缺值「-」；编码格式无来源不显示）→ 「扫码反馈问题」+
  `feed_link`（合法 https 可点跳 / 可图）；客服 QR 默认 URL
  （`service.bilibili.com…robotFlag=32`）ZXing 生成或 `feed_link`；
  无提交。
- **修复链**：reviewer-67 APPROVE（小项）→ worker-help-display-fix
  （reviewer-68 APPROVE）→ round-024 实测发现 GridLayout 权重零宽
  （6 分类宽 0 / 不可点）与 HTML 原样直显 → worker-help-display-fix2
  → reviewer-69 **APPROVE**。修复：分类网格改为 2 行 × 3 列
  `LinearLayout` weight 均分（`feedbackGridCell` 保留）；
  `HtmlCompat.fromHtml` 渲染 doc；`Prefs.init` 于
  `HelpFeedbackActivity.onCreate`（修冷态直启崩）；`feedbackDocForType`
  首条匹配即定；kefu 布局顺序标题 → QR → 设备信息；两 pane 加
  `ScrollView`；清理死代码 / 字符串 / 注释。
- 实测：round-023 type1 `GridLayout.spec(-1)` 渲染崩溃 + 冷启
  `Prefs.init` 崩溃；round-024 崩溃已修但零宽 / HTML 直显残留；
  round-025 type1 复核 6 分类非零宽（378/379 px）、切换「音画不同步」
  doc 更新、HTML 正常、无新增崩溃（dropbox 2→2）。

### 17.3 E2E 工具 23 步（step22 `player-lab-page`）

- step22 `player-lab-page`：ensure_home → Mine → 播放实验室 → rows →
  reset → 倍速「开启」tap → BACK 脏对话框 → 「重新设置」→ 对话框消失
  → reset → BACK 回 Mine；全程屏内门控 / 无盲 CENTER / 不点确定。
- 审查：reviewer-64 REJECT（假 PASS / 轮询等）→ worker-harness-015-fix
  → reviewer-65 **APPROVE**。工具 selftest **459/459**，`pngstat.py`
  12/12。

### 17.4 reviewer-57 / 63 调查结论

- **change_mode（code 8）不实现**：无 `access_key` 时官方模式切换均为
  服务端 POST / 扫码；现态只空壳半屏 → 失败关闭（no-op）；保持 no-op，
  等 `access_key`。**AccountManager 不建议**：删当前账号 = 退出登录
  红线。HelpFeedback 已做展示版、无提交。`container_hot` 目标未证实
  （不派）；WatchLater 已做（见 §17.1）。

### 17.5 round-023 / round-024 / round-025 结果

| 轮次 | 步骤 P/F/U | 断言 P/F/U | exit | 单测 | APK | 要点 |
|---|---|---|---|---|---|---|
| round-023 | **21/0/2** | **140/0/2** | **0** | **936/0/0/0**（65 个 XML） | **7,874,455 B**，`4a78a378a2b08a9043da23ade72c822ff241d76acff96eaf829e7b29b1a76ce6` | 23 步（05:16–05:26）；`defects.json=[]`；step22 PASS（P10）；selftest 459/459 + 12/12；补充实测 type1 崩溃 + 冷启崩溃、WatchLater 直启 cards=2 |
| round-024 | **21/0/2** | **140/0/2** | **0** | **940/0/0/0**（65 个 XML） | **7,873,695 B**，`fdf2d6d97ade5cd97b6647e09362efab3701d5c8e83f32a8a05439584a8e45bc` | 23 步（05:38–05:48）；`defects.json=[]`；补充复测崩溃已修、type1 零宽 / HTML 直显残留、WatchLater cards=0 数据态；fix2 验证 941/941 |
| round-025 | **21/0/2** | **140/0/2** | **0** | **941/0/0/0**（65 个 XML） | **7,873,586 B**，`e0b6a33739152cad3f0ae158496dfcc7964ff5a251981c101368d349ce5c1a77` | **最终验收**（06:02–06:12）；`defects.json=[]`；selftest 459/459 + 12/12；type1 复核 6 分类非零宽、切换 doc 更新、HTML 正常、dropbox 2→2 |

三轮 UNVERIFIED 2 均为数据态（step03 气泡、step07「猜你想搜」
`hot_guess` 空），非缺陷。type1-fix-verify 中间态已记 941（940 +
新增 1），与 round-025 新鲜重跑 941 一致。

### 17.6 剩余阻塞与 TV 部署现状

剩余：change_mode（code 8）**不实现、待 `access_key`**；WatchLater
容器可见性（待 `access_key` 数据，或说明）；help 提交（不可做，
端点未证实）；已登录 `switch_account` 账号管理（AccountManager
**不建议**）；vip / coupon 与 `cl_my_asset` → `/coupon`；myinfo /
combine 实测；`his_favo_guide_model`；`container_hot`（目标未证实
不派）；播放器检测完整页（code 12 仅 uri 门控）；TRI-05、06、09、
10、11、12、14、15、16 仍阻塞（端点 / 数据未证实）。任务清单见
`docs/alignment/PHASE2_BACKLOG.md` §7.5。TV 部署：round-022
**BLOCKED**；round-023 / round-024 无记录；round-025 部署由另一
成员尝试（`docs/e2e/evidence/tv-deploy-round025.md` 只读引用、
本文未修改；文件不存在时不虚构结论）；电视当前仍为 round-011
APK（`bdc2f7ea…`）。

## 18. 增补（2026-12-23）：Round 9 与 round-026（最终验收）

> 本节为增补，不改写 §1~§17 的收口记录。代码基线：`13f161c`
> （父 `db2f94b`，已推送；仅 E2E 工具改动，app 代码 / 单测未改）。
> 数字以 `docs/e2e/rounds/round-026/`（`REPORT.md` / `summary.json` /
> `defects.json` / `evidence/build-and-tests.txt`）与 reviewer-70
> TRI 复查（vectr #1581）为准。`docs/e2e/evidence/tv-deploy-round026.md`
> 已由另一成员生成（2026-12-23 06:54，BLOCKED：跳板机 `weather`
> 离线，未安装），本文只读引用、未修改；电视当前仍为 round-011 APK。

### 18.1 E2E 工具 25 步（step23 `watch-later-page` / step24 `help-feedback-panels`）

- step23 `watch-later-page`：直启 `WatchLaterActivity`——标题
  「稍后再看」+ 状态 list/empty/error/loading 有界轮询（round-026
  实测 kind=list：`card_root` + `tv_title` 在场），BACK 回 MainActivity。
- step24 `help-feedback-panels`：Mine → 帮助与反馈 → tabs 有界轮询 →
  type1 快捷反馈 6 分类非零宽 + doc 异步轮询（占位 → 真实）+ 切
  「音画不同步」doc 变化；type3 联系客服 QR /「扫码反馈问题」/ 设备
  信息 swipe 上滚后屏内可见。
- 审查链：reviewer-71 **REJECT**（type3 无滚动假 FAIL、type1 doc
  异步假 PASS、`_kefu_missing` 无屏内判据等）→ worker-harness-016-fix
  → reviewer-72 **APPROVE**。工具 selftest **480/480**（原 459 + 21），
  `pngstat.py` 12/12；`--list` 共 25 步（00–24）。

### 18.2 reviewer-70 TRI 阻塞项复查

- **关键纠正**：type 常量是十六进制——15=`0xf` RELATED_LIVE、42=`0x2a`
  UNITE_LIVE、39=`0x27` UNITE_DDC、47=`0x2f` LIVE_REPORT、53=`0x35`
  LINK_AD、54=`0x36` BLOCK_SCREEN_LISTEN、59=`0x3b` CHARGE_BUY。
- **TRI-06 举报（47）已实现**，从阻塞表移除：app 已有
  `BiliClient.buildTvLiveFeedbackListUrl` / `fetchTvLiveFeedbackList` /
  `submitTvLiveFeedback`（`/x/tv/live/feedback/list`、`/x/tv/live/feedback/add`）、
  `PlayerActivity.openLiveFeedbackPanel`，`FeedbackDataTest` /
  `PlayerFeedbackPanelTest` 覆盖；需 `access_key`。
- 其余仍阻塞：TRI-09（53，`AdExt.linkAds` 门控，终点未追）、TRI-10
  （39，PGC `entrance.buttons[0].schema` / `entranceV2`、
  `entranceV3.jumpUrl` → Router `handStrUrl` 深链）、TRI-11（42，
  `AutoPlayCard.ugcExt.upExt.liveRoom` 含 `roomId`，无状态接口）、
  TRI-12（54，仅儿童模式 `BlockScreenListen` 遮罩）、TRI-14（15，
  `RelatedLiveMenuData` 用 `PlayerDataSource` 多路列表，本仓直播单格式）、
  TRI-15（59，`PurchaseEntry` → `cashier_desk` → 原生 `VipWindow`，
  非 WebView，涉资金不做假入口）、TRI-16（907，TV playurl
  `clip{switch,clip_list_info[]}` 数据模型已证实——`ClipPoint` 的
  `start`/`end`/`clip_type`/`tv_toast`——但 web playurl 无 `clip`
  字段，`Models.PlayurlData` 无 `clip`）、TRI-05（49/910，IJK loudnorm，
  Media3 无等价）。
- **共同根因**：官方 39/42/53/59 依赖当前视频 `AutoPlayCard`（TV
  playurl 下发）；本仓播放器只用 web playurl（`/x/player/playurl`、
  `/pgc/player/web/playurl`、`/x/web-interface/view`），从不取
  `AutoPlayCard`。下一步 **P1**：接 TV playurl / `AutoPlayCard` 探针
  （解锁 39/42/53/59/907 数据，含 clip 实测）；42 解析 `roomId` 成本
  小；907 ExoPlayer seek；15/12/05/59 维持阻塞。
- TRI 汇总更新：已实现 **20**、阻塞 **8**（TRI-05、09、10、11、12、
  14、15、16）、不适用 3、记录差异 3，20+8+3+3=34。

### 18.3 round-026 结果

| 轮次 | 步骤 P/F/U | 断言 P/F/U | exit | 单测 | APK | 要点 |
|---|---|---|---|---|---|---|
| round-026 | **23/0/2** | **150/0/2** | **0** | **941/0/0/0**（65 个 XML） | **7,873,593 B**，`91dbb202515cd4a7dcec41af7e1932624e750136131ed0de6f438fd5b1766ddc` | **最终验收**（06:39–06:50，649s）；25 步；`defects.json=[]`；step23 PASS（P4/F0/U0，kind=list）、step24 PASS（P6/F0/U0）；selftest 480/480 + 12/12；APK 与 round-025 `e0b6a337…` 差异仅 git revision 嵌入（`9cea277` → `db2f94b`），dex / 资源不变；dropbox 2→2 |

两步 UNVERIFIED 均为数据态（step03 气泡、step07「猜你想搜」
`hot_guess` 空），与 round-025 一致，非缺陷。

### 18.4 剩余阻塞与 TV 部署现状

剩余：TRI-05、09、10、11、12、14、15、16 仍阻塞（共同根因与
下一步 P1 见 §18.2）；change_mode（code 8）**不实现、待
`access_key`**；WatchLater 容器可见性（待 `access_key` 数据）；
help 提交（不可做，端点未证实）；已登录 `switch_account` 账号管理
（AccountManager **不建议**）；vip / coupon 与 `cl_my_asset` →
`/coupon`；myinfo / combine 实测；`his_favo_guide_model`；
`container_hot`（目标未证实不派）；播放器检测完整页（code 12 仅
uri 门控）。任务清单见 `docs/alignment/PHASE2_BACKLOG.md` §7.6。
TV 部署：round-026 部署记录 `docs/e2e/evidence/tv-deploy-round026.md`
（2026-12-23 06:54，BLOCKED：跳板机 `weather` 离线，未安装，
只读引用、本文未修改）；电视当前仍为 round-011 APK
（`bdc2f7ea…`）。

## 19. 增补（2026-12-23）：Round 10 与 round-027（最终验收）

> 本节为增补，不改写 §1~§18 的收口记录。代码基线：`7721f9a`
> （父 `2ab3408`，已推送）。数字以 `docs/e2e/rounds/round-027/`
> （`REPORT.md` / `summary.json` / `defects.json` /
> `evidence/build-and-tests.txt` / `evidence/ui-polish-smoke.md`）
> 与 reviewer-73 TV playurl / `AutoPlayCard` 取证（vectr #1594）
> 为准。`docs/e2e/evidence/tv-deploy-round027.md` 已由另一成员
> 生成（2026-12-23 07:19，BLOCKED：跳板机 `weather` 离线，未
> 安装），本文只读引用、未修改；电视当前仍为 round-011 APK。
> §19.2 对 §18.2「TV playurl 下发 `AutoPlayCard`」的共同根因口径
> 作数据源纠正，以 §19.2 为准。

### 19.1 reviewer 次要项收口（worker-ui-polish）

- HelpFeedback 分类新增 `res/drawable/bg_feedback_category.xml`
  selector（selected / focused 粉色填充 + 描边，替换 `bg_acct_btn`）；
  `WatchLaterLogic.hasMore` 加 `page.num<=0` 边界守卫（退回
  total / 满页口径）；`WatchLaterActivity` loading 显示
  `R.string.loading`；`MineActivity` 注释更新。新增 2 测试
  （`HelpFeedbackTest` / `WatchLaterTest`），单测 **941 → 943**。
- 审查：reviewer-75 **APPROVE**。round-027 E2E 后轻量冒烟
  （`rounds/round-027/evidence/ui-polish-smoke.md`）：直启
  `HelpFeedbackActivity` → 点「快捷反馈」，6 分类全在场且宽
  **378–379 px**、初始「播放卡顿」`selected=true`；点「音画不同步」
  后 `selected` 转移、doc 文案变化、无崩溃；截图目视确认选中项
  粉色填充背景。

### 19.2 reviewer-73 TV playurl / AutoPlayCard 取证（vectr #1594）：两条独立链路

- **纠正**：`AutoPlayCard` **不是** `/x/tv/playurl` 响应字段；39/42/53/59
  与 907 分属两条独立链路：
  - (a) `GET /x/tv/playurl`（`PlayUrlServiceApi`，`@BaseUrl
    http://api.bilibili.com`，query map；仅 `TvAuthStore` 有
    `access_key` 时携带；`playurl_type` / `cid` / `object_id` /
    `ogv_aid` / `fnver` / `fnval` / `qn` / `source_type` /
    `play_model` 等 + `DefaultRequestInterceptor` 公共参数 +
    `LibBili.signQuery`）：响应 `data` → `MediaResource`；
    `data.clip{switch,clip_list_info[]}` → `ClipPoint{start,end,
    toastText,clipType,tv_toast,clip_type,tv_toast_done}`。
    **907（TRI-16）数据源在此**。
  - (b) `GET /x/tv/card/view_v2`（`VideoPlayApiService`，
    `GeneralResponse<AutoPlayCard>`；参数 `view_type` / `card_type` /
    `object_id` / `access_key` 等；官方 `BiliAccount.getAccessKey()`
    直传、无 null 守卫）：`AutoPlayCard` 字段含 `pgc_ext`
    （`entrance` / `entrance_v2` / `entrance_v3` 的 `buttons[].schema`
    / `jump_url`）、`ugc_ext.up_ext.live_room`、`ad_ext.blue_link_ad`
    （`LinkAd`）、`purchase_entry`（`button_style` / `jump_type` /
    `schema` 等）、`uploader` 等。**39（TRI-10）/ 42（TRI-11）/
    53（TRI-09）/ 59（TRI-15）数据源在此**。
- **可行性**：无 TV `access_key`（Web Cookie）时 `card/view_v2`
  服务端行为未证实，且 TV 族 Web Cookie 恒 -101（需 `access_key` +
  appkey/sign）→ **39/42/53/59 阻塞**；907 仅待「游客态
  `/x/tv/playurl` 是否下发 `data.clip`」探针判定。
- **建议最小实现**（待 TV 可达 / `access_key` 可用时）：并行异步只取
  元数据（不改现有 web playurl 播放链）——`fetchTvPlayUrlMeta`（带
  `TvAuthStore` `access_key` 若有效，复用 TV 公共参数 + `signParams`；
  解析 `data.clip`）；`fetchTvCardView`（必带 `access_key`，无则
  `onError`）；播放后按 39/42/53/59 门控重判菜单显隐（现
  `PlayerActivity` 无这些按钮 / 布局）。优先级：①42 正在直播
  （`live_room` → `roomId` → 现有直播入口）②907 clip seek + 设置行
  907 ③39 原片（`entrance` `jumpUrl` + 深链解析）④53 蓝链二维码
  ⑤59 充值（`cashier_desk` 原生收银台，涉资金禁止假入口）。
- TRI 汇总不变：已实现 **20**、阻塞 **8**（TRI-05、09、10、11、12、
  14、15、16）、不适用 3、记录差异 3，20+8+3+3=34；阻塞项解锁条件
  按 §19.2 拆为两个探针。

### 19.3 round-027 结果

| 轮次 | 步骤 P/F/U | 断言 P/F/U | exit | 单测 | APK | 要点 |
|---|---|---|---|---|---|---|
| round-027 | **23/0/2** | **150/0/2** | **0** | **943/0/0/0**（65 个 XML） | **7,874,442 B**，`883d64b422a04f087da3e76f94d49d1771d205cf5e87830148ee471319cf6012` | **最终验收**（07:04:42→07:15:19，637s）；25 步；`defects.json=[]`；step19/20/21/22/23/24 全部保持 PASS；selftest 480/480 + 12/12；APK 与 round-026 `91dbb202…` +849 B（本轮源码变更）；HelpFeedback 6 分类宽 378–379 px、选中视觉 smoke 粉色背景 / `selected` 转移；dropbox 2→2 |

两步 UNVERIFIED 均为数据态（step03 气泡、step07「猜你想搜」
`hot_guess` 空），与 round-026 一致，非缺陷。

### 19.4 剩余阻塞与 TV 部署现状

剩余：TRI-05、09、10、11、12、14、15、16 仍阻塞（两个 P1 探针
见 §19.2：`fetchTvCardView` 解锁 39/42/53/59、`fetchTvPlayUrlMeta`
游客态 `data.clip` 探针解锁 907；15/12/05 维持阻塞、59 涉资金不
做假入口）；change_mode（code 8）**不实现、待 `access_key`**；
WatchLater 容器可见性（待 `access_key` 数据）；help 提交（不可做，
端点未证实）；已登录 `switch_account` 账号管理（AccountManager
**不建议**）；vip / coupon 与 `cl_my_asset` → `/coupon`；myinfo /
combine 实测；`his_favo_guide_model`；`container_hot`（目标未证实
不派）；播放器检测完整页（code 12 仅 uri 门控）。任务清单见
`docs/alignment/PHASE2_BACKLOG.md` §7.7。
TV 部署：round-027 部署记录 `docs/e2e/evidence/tv-deploy-round027.md`
（2026-12-23 07:19，BLOCKED：跳板机 `weather` 离线，未安装，
只读引用、本文未修改）；电视当前仍为 round-011 APK
（`bdc2f7ea…`）。

## 20. 增补（2026-12-23）：Round 11 与 round-028（最终验收）

> 本节为增补，不改写 §1~§19 的收口记录。代码基线：`ecd8afe`
> （父 `df1eebf`，已推送）。数字以
> `docs/e2e/evidence/mine-cookie-auth-probe.md` 与
> `docs/e2e/rounds/round-028/`（`REPORT.md` / `summary.json` /
> `defects.json` / `evidence/build-and-tests.txt` /
> `evidence/mine-data-supplement.md`）为准。`docs/e2e/evidence/tv-deploy-round028.md`
> 已由另一成员生成（2026-12-23 07:45，BLOCKED：跳板机 `weather`
> 离线，未安装），本文只读引用、未修改；电视当前仍为 round-011 APK。

### 20.1 Mine Web Cookie 数据门控（worker-mine-cookie-probe）

- `MineActivity.loadData`：旧 `hasKey = !empty(TvAuthStore.access_key)`
  改为统一登录谓词 `loggedIn = MinePageLogic.isLoggedIn(
  AuthSession.isLogin(), TvAuthStore.isValid())`；`accessKey` TV 有效
  取真实 key、否则 `""`。6 个 fetch（myinfo / combine /
  personal_center / cheese fav / to_views / follow）全部在
  `if (loggedIn)` 内：未登录不调；TV 态带真实 `access_key`；Cookie
  态传空 key（`get` / `getRaw` 自动携带 `AuthSession` Cookie）。回调
  带 `isStale` 守卫；UI 路径与旧一致；`applyVipBar` 已用同一统一谓词。
  新增 1 测试 `MinePageTest.loadDataGatesOnUnifiedLoginWithEmptyAccessKeyForCookieState`。
- `MineActivity.onCreate` 首行补 `Prefs.init(this)`：此前冷态直启经
  `loadData → fetchMyInfo → AuthSession.getCookieHeader() →
  Prefs.buvid3()` 抛 `IllegalStateException: Prefs.init(Context)
  未调用`（旧 `hasKey=false` 掩盖了缺失）；修复后探针冷启 COLD
  336ms、round-028 补证 COLD 372ms，均不崩。
- 审查：reviewer-76 **APPROVE**。

### 20.2 6 接口实测（模拟器 Web Cookie，uname=lsCoco，无 access_key）

| 接口 | code | 结果 / UI 证据 |
|---|---|---|
| `/x/tv/account/myinfo` | **0** | UID **9261535**、**Lv.6**（`info_bar` name=lsCoco） |
| `/x/tv/user/combine` | **0** | `vip_bar` 出现：超级大会员 / 立即开通 / 权益中心 |
| `/x/tv/personal_center` | **0** | settings 服务端绑定（版本升级副文案「已是最新版本」；10 项 title 与 fallback 一致） |
| `/x/tv/to_views` | **0** | 稍后再看容器可见 |
| `/x/tv/cheese/fav/list` | **0** | data 为空 → 收藏容器隐藏（该账号无 cheese 收藏，非鉴权失败） |
| `/x/tv/follow`（follow_type=1） | **-400** | 最近常看容器隐藏（Cookie + 空 key 被拒；失败时视觉等价，不为单接口回滚统一门控） |

可见变化：Cookie 态 Mine 现显示 `vip_bar` 与稍后再看容器、`info_bar`
服务端数据（此前恒隐藏）；未登录 / TV 态路径不变。探针结论「部分成功，
保留改动」；`TEMP-PROBE` 信封 code 日志实测后已撤除（`BiliClient`
无残留），撤除后最终构建复验 6 个 GET 全部发出、无 rejected / FATAL、
UI 一致。详见 `docs/e2e/evidence/mine-cookie-auth-probe.md`。

### 20.3 round-028 结果与 Mine 数据补证

| 轮次 | 步骤 P/F/U | 断言 P/F/U | exit | 单测 | APK | 要点 |
|---|---|---|---|---|---|---|
| round-028 | **23/0/2** | **150/0/2** | **0** | **944/0/0/0**（65 个 XML） | **7,874,553 B**，`6e750a3a68c2941d16502b72068f0bcc2861c517b70f38e30117e7c446c41315` | **最终验收**（07:30:45→07:41:31，646s）；25 步；`defects.json=[]`；step04/19/20/21/22/23/24 全部保持 PASS；selftest 480/480 + 12/12；APK 与 round-027 `883d64b4…` +111 B；dropbox 基线 3（含 23:25:36 既有条目）全程 3→3 |

两步 UNVERIFIED 均为数据态（step03 气泡、step07「猜你想搜」
`hot_guess` 空），与 round-027 一致，非缺陷。Mine 数据补证
（`rounds/round-028/evidence/mine-data-supplement.md`）：force-stop
冷态直启 `MineActivity` COLD 372ms 不崩；`info_bar` lsCoco / Lv.6 /
UID 9261535；`vip_bar` 三元素；仅 `container_watch_later` 在场
（收藏 / 热门 / 资产 0）；版本升级「已是最新版本」；点稍后再看 →
`WatchLaterActivity` list 态 `cards=2 total=2 hasMore=false`；BACK 回
Mine；logcat 无 `FATAL EXCEPTION`；回 MainActivity。

### 20.4 剩余阻塞与 TV 部署现状

剩余：TRI-05、09、10、11、12、14、15、16 仍阻塞（两个 P1 探针
见 §19.2：`fetchTvCardView` 解锁 39/42/53/59、`fetchTvPlayUrlMeta`
游客态 `data.clip` 探针解锁 907；15/12/05 维持阻塞、59 涉资金不
做假入口）；change_mode（code 8）**不实现、待 `access_key`**；
follow Cookie 态 -400 与 cheese 空数据（TV `access_key` 态仍待
实测）；help 提交（不可做，端点未证实）；已登录 `switch_account`
账号管理（AccountManager **不建议**）；vip / coupon 与
`cl_my_asset` → `/coupon`；myinfo / combine 的 TV `access_key`
态实测；`his_favo_guide_model`；`container_hot`（目标未证实
不派）；播放器检测完整页（code 12 仅 uri 门控）。任务清单见
`docs/alignment/PHASE2_BACKLOG.md` §7.8。
TV 部署：round-028 部署记录 `docs/e2e/evidence/tv-deploy-round028.md`
（2026-12-23 07:45，BLOCKED：跳板机 `weather` 离线，未安装，
只读引用、本文未修改）；电视当前仍为 round-011 APK
（`bdc2f7ea…`）。

## 21. 增补（2026-12-23）：Round 12 与 round-029/030（最终验收）

> 本节为增补，不改写 §1~§20 的收口记录。代码基线：`5bde845`
> （父 `09aa39f`，已推送）。数字以 `docs/e2e/rounds/round-029/` 与
> `docs/e2e/rounds/round-030/`（`REPORT.md` / `summary.json` /
> `defects.json` / `asserts/25-mine-cookie-data.asserts.tsv`）为准。
> app 生产代码自 round-028 未改；`isImplementedCode` 不变。
> `docs/e2e/evidence/tv-deploy-round030.md` 已由另一成员生成
> （2026-12-23 08:26，**BLOCKED**：跳板机 `weather` 离线，未安装），
> 本文只读引用、未修改；电视当前仍为 round-011 APK。

### 21.1 MinePageTest 门控补强（reviewer-76 minor）

- 6 个 fetch（myinfo / combine / personal_center / cheese fav /
  to_views / follow）逐个断言位于 `if (loggedIn)` 内、else 不含；并
  断言 `super.onCreate < Prefs.init < loadData` 顺序。测试总数仍
  **944**（仅测试代码补强，不新增测试）。

### 21.2 E2E 工具 26 步（step25 `mine-cookie-data`）

- step25 `mine-cookie-data`（Mine Cookie 数据实测）：有界轮询 ≤6s 等
  `info_bar` 屏内 + `tv_uid` 匹配 `UID\s*\d+`（裸 UID→FAIL）+ `vip_bar`
  屏内 + `container_watch_later` 屏内；容器中心 tap →
  `WatchLaterActivity` → 复用 `_watchlater_state` 终态 → BACK 回 Mine
  → 升级提示 `tv_prompt`（DOWN 逐发滚动 ≤12 次）→ 清理回 Main；全程
  屏内门控、禁盲 CENTER。
- **vip 判据（reviewer-77 整改）**：`vip_bar` 屏内且 `vip_buy_btn`
  文案非空（立即开通 / 立即续费），避免 `INVISIBLE` 初态仅凭 bounds
  假 PASS；末次 dump 失败时重 dump，不用旧 root。审查 reviewer-77
  **REJECT**（`vip_bar` INVISIBLE 假 PASS 致命、滚动 6 次不足、末次
  dump 失败用旧 root、README 漂移）→ worker-harness-017-fix →
  reviewer-78 **APPROVE**；selftest **492/492**（原 489 + 3）。

### 21.3 round-029 / round-030 结果

| 轮次 | 步骤 P/F/U | 断言 P/F/U | exit | 单测 | APK | 要点 |
|---|---|---|---|---|---|---|
| round-029 | **24/0/2** | **158/0/2** | **0** | **944/0/0/0**（65 个 XML） | **7,874,556 B**，`6640d5aa2641aceddf13c7f4352c5e6a44411836eeee241b34fcaecd82d86142` | 26 步（07:57:58→08:09:14，676s）；`defects.json=[]`；selftest 489/489（旧版工具）；APK 与 round-028 `6e750a3a…` +3 B（生产代码未改，构建元数据层面）；step25 PASS（P8）：`tv_uid='UID 9261535'`、vip_bar 在场、watch later kind=list、升级提示「已是最新版本」；dropbox 3→3 |
| round-030 | **24/0/2** | **158/0/2** | **0** | **944/0/0/0**（65 个 XML） | **7,874,556 B**，`6640d5aa2641aceddf13c7f4352c5e6a44411836eeee241b34fcaecd82d86142`（与 round-029 完全一致） | **最终验收**（08:12:18→08:23:35）；最终工具 selftest **492/492** + 12/12；`defects.json=[]`；step25 PASS（P8）：新判据 `vip_buy_btn='立即开通'` 非空、`tv_uid='UID 9261535'`、kind=list、升级提示下滚 2 次命中「已是最新版本」；dropbox 3→3 |

两步 UNVERIFIED 均为数据态（step03 气泡、step07「猜你想搜」
`hot_guess` 空），与 round-028 一致，非缺陷。

### 21.4 剩余阻塞与 TV 部署现状

剩余：TRI-05、09、10、11、12、14、15、16 仍阻塞（两个 P1 探针
见 §19.2：`fetchTvCardView` 解锁 39/42/53/59、`fetchTvPlayUrlMeta`
游客态 `data.clip` 探针解锁 907；15/12/05 维持阻塞、59 涉资金不
做假入口）；change_mode（code 8）**不实现、待 `access_key`**；
follow Cookie 态 -400 与 cheese 空数据（TV `access_key` 态仍待
实测）；help 提交（不可做，端点未证实）；已登录 `switch_account`
账号管理（AccountManager **不建议**）；vip / coupon 与
`cl_my_asset` → `/coupon`；myinfo / combine 的 TV `access_key`
态实测；`his_favo_guide_model`；`container_hot`（目标未证实
不派）；播放器检测完整页（code 12 仅 uri 门控）。Mine Cookie 数据
已获 step25 E2E 自动化覆盖（round-029/030 两轮 PASS）。任务清单
见 `docs/alignment/PHASE2_BACKLOG.md` §7.9。
TV 部署：round-029 无记录；round-030 部署由另一成员尝试
（`docs/e2e/evidence/tv-deploy-round030.md`，2026-12-23 08:26，
**BLOCKED**：跳板机 `weather` 离线，未安装，只读引用、本文未修改）；电视当前仍为
round-011 APK（`bdc2f7ea…`）。

## 22. 增补（2026-12-23）：Round 13 与 round-031/032（最终验收）

> 本节为增补，不改写 §1~§21 的收口记录。代码基线：`0ac52f2`
> （父 `b6ed4de`，已推送）。数字以 `docs/e2e/rounds/round-031/` 与
> `docs/e2e/rounds/round-032/`（`REPORT.md` / `summary.json` /
> `defects.json` / `evidence/fav-container-supplement.md` /
> `evidence/fav-container-recheck.md`）为准。E2E 工具仍 26 步；
> `isImplementedCode` 不变。`docs/e2e/evidence/tv-deploy-round032.md`
> （2026-12-23 09:12–09:13，**BLOCKED**：跳板机 `weather` 离线，未安装），
> 本文只读引用、未修改；电视当前仍为 round-011 APK。

### 22.1 reviewer-79 调查与 Mine 收藏容器改造

- reviewer-79 调查（vectr #1626）：cheese / follow 参数与官方一致；
  `cheese/fav/list` 是课堂收藏专用，不是普通收藏数据源；
  `/x/tv/follow`（`follow_type=1`）空 `access_key` 被拒 -400
  （非参数可修）；`container_hot` 需 `access_key`；
  `container_favorite_v2` 官方走 cheese showClass（语义未完全证实），
  但普通收藏在
  `/x/v3/fav/folder/created/list-all?up_mid=&web_location=333.1387`
  （Cookie）可用；`countContainerItems` 不认 `mDataList`。
- **Cookie 态**（`AuthSession.isLogin()`）：`fetchFavFolders`
  （`up_mid` 优先 `TvAuthStore.isValid() ? TvAuthStore.mid() : 0` →
  `AuthSession.mid()`（解析 `dede_user_id`，新增 `parseMid` 纯函数 +
  `mid()`）→ `fetchNav` 兜底）→ `hasFavoriteForContainer`
  （Σ`media_count` > 0）→ 显示 `container_favorite_v2`「我的收藏」；
  点击仍 `FavActivity` `MODE_FAV`；失败 / 无收藏隐藏 +
  `favoriteDesc` GONE。
- **TV-only**（无 Cookie，TV 登录有效）：保留原
  `fetchCheeseFavList(accessKey)` + `applyContainer` 门控
  （回归修复）。
- `MinePageLogic.countContainerItems` 支持 `mDataList`、跳过
  null / 非数组识别键继续查、全不可用 → 0、无识别键非空对象 → 1；
  `totalFavMediaCount` / `hasFavoriteForContainer` 纯函数。
- 审查：reviewer-80 **REJECT** → worker-mine-fav-container-fix 整改
  （`favMid` 加 `isValid` 守卫、`parseMid` / `fetchNav` 兜底测试、
  `countContainerItems` 跳过不可用键、`favoriteDesc` GONE）→
  reviewer-81 **APPROVE**。

### 22.2 round-031 / round-032 结果

| 轮次 | 步骤 P/F/U | 断言 P/F/U | exit | 单测 | APK | 要点 |
|---|---|---|---|---|---|---|
| round-031 | **24/0/2** | **158/0/2** | **0** | **947/0/0/0**（+3 vs 944；65 个 XML） | **7,875,290 B**，`c8c8eabec6ed25467a6c672d3dc5d690b4bd5171def594b1345fdf303af5622a` | 26 步（08:42:46→08:54:01，695s）；`defects.json=[]`；selftest 492/492 + 12/12；step25 PASS（P8/F0/U0，19s）：`container_watch_later` bounds `(471, 366, 791, 551)` 仍屏内；收藏容器补充实测：`container_favorite_v2` `[128,366][448,551]`、`container_hot` 不在 dump、logcat `folders=9 totalMedia=95 visible=true`、点 → `FavActivity` 9 夹 → BACK 仍可见；无 FATAL，dropbox 3→3 |
| round-032 | **24/0/2** | **158/0/2** | **0** | **949/0/0/0**（+2 vs 947；65 个 XML） | **7,875,339 B**，`d46f10d96b80166cbf8c212674c7658cc94f82b34a193bbb4a018483396acd7e` | **最终验收**（08:58:19→09:09:28，669s；reviewer-81 APPROVE 后最终代码重跑）；selftest 492/492、26 步、pngstat 12/12；step25 PASS（P8/F0/U0，20s）；收藏容器复核：COLD 447ms、folders=9 totalMedia=95、点 → `FavActivity` 9 夹 → BACK 仍可见；无 FATAL，dropbox 3→3 |

两步 UNVERIFIED 均为数据态（step03 气泡、step07「猜你想搜」
`hot_guess` 空），与 round-030 一致，非缺陷。

### 22.3 剩余阻塞与 TV 部署现状

剩余：TRI-05、09、10、11、12、14、15、16 仍阻塞（两个 P1 探针
见 §19.2：`fetchTvCardView` 解锁 39/42/53/59、`fetchTvPlayUrlMeta`
游客态 `data.clip` 探针解锁 907；15/12/05 维持阻塞、59 涉资金不
做假入口）；change_mode（code 8）**不实现、待 `access_key`**；
help 提交（不可做，端点未证实）；已登录 `switch_account` 账号管理
（AccountManager **不建议**）；vip / coupon 与
`cl_my_asset` → `/coupon`；myinfo / combine 的 TV `access_key`
态实测；`his_favo_guide_model`；`container_hot` 仍待
`access_key`（round-031/032 实测不在 dump）；播放器检测完整页
（code 12 仅 uri 门控）。任务清单见
`docs/alignment/PHASE2_BACKLOG.md` §7.10。
TV 部署：round-031 无记录；round-032 部署由另一成员尝试
（`docs/e2e/evidence/tv-deploy-round032.md`，2026-12-23 09:12–09:13，
**BLOCKED**：跳板机 `weather` 离线，未安装，只读引用、本文未修改）；
电视当前仍为 round-011 APK
（`bdc2f7ea…`）。


## 23. 增补（2026-12-24）：907「跳过片头片尾」实现 + round-035 + 复现验证

> 本节为增补，不改写 §1~§22 的收口记录。代码基线：`2e68f2e`（907
> 实现，reviewer-907-3 APPROVE）+ `6205982`（复现验证证据）。数字以
> `docs/e2e/rounds/round-035/`（`REPORT.md` / `summary.json` /
> `defects.json` / `evidence/clip-907-supplement.md` /
> `evidence/clip-907-verify.md`）为准。E2E 工具仍 26 步；
> `isImplementedCode` 不变。`docs/e2e/evidence/tv-connectivity-2026-12-24.md`
> （2026-12-24 09:51，**BLOCKED**：跳板机 `weather` 离线，零 UI
> 操作；用户指示电视不可用、全部改在 `emulator-5556` 复现），本文只读
> 引用、未修改；电视当前仍为 round-011 APK。

### 23.1 907 实现（TRI-16 由阻塞转为已实现）

- 数据链路：`BiliClient.fetchTvPlayUrlClip` 调 `GET /x/tv/playurl`
  （`https` / `ts` 签名，type=1 UGC / type=2 PGC 参数），解析
  `data.clip{switch,clip_list_info[]}` → `ClipPoint`；游客态探针已证实
  PGC 下发（ep 276902 首段 `start=458`、`end=549`），UGC `data.clip`
  恒 null → 907 行门控排除。
- 纯逻辑 `ClipSkipLogic`：预警窗 `[start-5, start)` 弹「即将跳过片头，
  可在播放设置中取消」，进入区间后 seek 到 `end*1000` 并弹 done toast
  「已跳过片头」；开关关闭时不跳。
- `Prefs` 键 `skip_titles_endings`（默认 true）；`PlayerSettingsPanel`
  「更多」907 动态行（仅 `clipAvailable` 时展示，PGC 行序
  906/902/903/**907**/908/911）；`ClipFetchGate` per-key token
  保位 / 代际 / 回退（失败回退正常播放）。
- 审查：reviewer-907 **REJECT** → fix → reviewer-907-2 **REJECT**
  （Gate 全局单键）→ fix2 → reviewer-907-3 **APPROVE**。
- 单测：**983/0/0/0**（较 round-034 的 949，+34 为 907 新增：
  `ClipSkipLogicTest` / `TvPlayUrlClipParamsTest` 等）；工具 selftest
  504/504 为 `96c7784` 时记录的工具链状态，round-035 `evidence/`
  未留 selftest 输出（REPORT §1 如实记缺口），不作本轮自测宣称。

### 23.2 round-035 结果与 907 补充 / 复现验证

| 轮次 | 步骤 P/F/U | 断言 P/F/U | exit | 单测 | APK | 要点 |
|---|---|---|---|---|---|---|
| round-035 | **24/0/2** | **162/0/2** | **0** | **983/0/0/0**（+34 vs 949；67 个 XML） | **7,885,157 B**，`948cfaa8c6b8b79b69344da1f73f037b888a52916ff900796456315de0d2e26b` | 26 步（10:30:52→10:42:12，680s）；`defects.json=[]`；step19–25 全部保持 PASS（step25 P12/F0/U0，25s）；step03 / step07 数据态 UNVERIFIED；登录态 `uname=lsCoco` 计数 1、`firstInstallTime` 不变，dropbox 3→3 |

- 907 补充实测（`evidence/clip-907-supplement.md`，fresh11）：PGC
  ep 276902 / season 28000 预警 toast 两次捕获（01:43 / poll-5），证
  clip 已落地、全量 logcat 无 `tv clip missing` / `tv clip fetch
  failed`；907 行展示与 seek 因 HUD 3s 自动隐藏 vs uiautomator dump
  ~5s 竞态 **UNVERIFIED**；UGC `BV1wUUDzpEqh` 播放正常、clip 日志 0 行。
- 907 复现验证（`evidence/clip-907-verify.md`，`emulator-5556`，
  复刻 `run_round.py` `_open_menu_and_dump` 时序）：① 907 行展示
  **PASS**（值 `开启`）；② seek **PASS**（07:29/449s → 预警 hint →
  09:09/549s + `已跳过片头`）；③ 开关关闭不再跳 **PASS**（534→546→
  557s 跨 458–549 无跳变）；③b 恢复开启 **PASS**；UGC 对照播放正常、
  clip 日志 0 行 **PASS**；UGC 907 行缺席 dump **UNVERIFIED**（门控由
  代码 + 探针 note #1639 + clip 日志 0 行佐证）。

### 23.3 剩余阻塞与 TV 部署现状

剩余：TRI-05、09、10、11、12、14、15 仍阻塞（`fetchTvCardView`
探针解锁 39/42/53/59，优先级 42 → 39 → 53 → 59；15/12/05 维持
阻塞、59 涉资金不做假入口）；907 已实现已复现，不再阻塞；
change_mode（code 8）**不实现、待 `access_key`**；help 提交（不可
做，端点未证实）；已登录 `switch_account` 账号管理（AccountManager
**不建议**）；vip / coupon 与 `cl_my_asset` → `/coupon`；myinfo /
combine 的 TV `access_key` 态实测；`his_favo_guide_model`；
`container_hot` 仍待 `access_key`；播放器检测完整页（code 12 仅 uri
门控）。任务清单见 `docs/alignment/PHASE2_BACKLOG.md` §7.11。
TV 部署：round-035 无记录；电视连通性探测
`docs/e2e/evidence/tv-connectivity-2026-12-24.md`（2026-12-24 09:51，
**BLOCKED**：跳板机 `weather` 离线约 9 小时、SSH 超时、零 UI 操作；
用户指示电视不可用、全部改在 `emulator-5556` 复现），只读引用、
本文未修改；电视当前仍为 round-011 APK
（`bdc2f7ea…`）。

## 24. 增补（2026-12-24）：901「弹幕开关」+ gated card/view_v2 数据层 + round-036~040

> 本节为增补，不改写 §1~§23 的收口记录。代码基线：`b2d2753`
> （901 实现）+ `b79d691`（step26 D-pad 导航 + hint 轮询修复）+
> `4387249`（gated card/view_v2 数据层，已推送 origin main）。
> 数字以 `docs/e2e/rounds/round-036` ~ `round-040/`（`REPORT.md` /
> `summary.json` / `defects.json` / `evidence/`）为准；E2E 工具 27
> 步（step26 `danmaku-more`）；`isImplementedCode` 不变。round-036~040
> 无 TV 部署记录，电视当前仍为 round-011 APK。

### 24.1 901「弹幕开关」VOD/PGC「更多」二级面板（已实现、已验证）

- 槽位：`PlayerSettingsPanel`「更多」二级面板 901 插为第二位
  （906 进度显示 → **901 弹幕开关** → 902 视频信息 → 903 问题反馈
  → 908 镜像播放 → 911 在线人数显示，907 仅 `clipAvailable` 时
  动态插入）；初始值取当前弹幕开关态，切换翻转行值并走
  `setDanmakuEnabled` 链路（hint `弹幕已关` / `弹幕已开` + logcat
  `danmaku toggled: off/on`）。`PlayerActivity` 打开「更多」同步
  当前态，弹幕设置 overlay 打开 / 关闭与进「更多」时重同步 901
  行值。本节 901 是 VOD/PGC「更多」二级面板行，与 TRI-33 直播
  形态 901（并入直播单行菜单）是两个入口。
- 审查：reviewer-901-2 **REJECT**（overlay 不同步）→ fix →
  reviewer-901-3 **APPROVE**。单测 **989/0/0/0**（+6 vs 983）。
- round-036 补充实测（`evidence/danmaku-901-supplement.md`，最终
  一轮 13:34:08→13:35:21，`901-result.json`）：**6/6 PASS**——
  第 2 位 / 初始 `开启` / 切换翻 `关闭` + hint `弹幕已关` + logcat
  `danmaku toggled: off` / 切回 `开启` + `danmaku toggled: on`；
  首轮未进二级面板 UNVERIFIED 如实保留。
- step 26 自动化：round-037 **FAIL**（P24/F1/U2、断言 P164/F1/U6、
  `EMU-26-danmaku-more-row`；`evidence/step26-diagnosis.md`：harness
  tap 开面板首键被焦点层夺焦、计数偏移一格）→ D-pad 导航修复
  （`b79d691`，不改 app 代码）→ round-038 **UNVERIFIED**（P24/F0/U3、
  step26 P6/F0/U1，行 / 切换 / 切回 / BACK 全部 PASS，仅
  `danmaku_more_hint` 未捕获）→ hint 1600ms 窗口 ~200ms 轮询修复
  → round-039 step26 含 hint **PASS P7/F0/U0**。app 代码自
  `b2d2753` 至 round-039 未改，单测恒 989。

### 24.2 gated card/view_v2 数据层（数据层已实现；42 待带 key 实测）

- 门控：`BiliClient.fetchViewV2` 仅 `TvAuthStore.isValid()` +
  access_key 非空时发请求（异常按无凭据），`card_type` /
  `object_id` 双空 → `postError` 不发 HTTP；参数按官方 38 参
  顺序（`view_type="1"` … `playlist_id`）后接公共参数 + `ts`，
  `signParams(APPSEC)` + TV UA + Buvid。
- 四 ext 解析：`Models.AutoPlayCard` 补 `autoPlay` / `liveExt` /
  `pgcExt`（`entrance` 7 字段 + `entranceV2` / `entranceV3` 空模型
  占位）/ `ugcExt.upExt.liveRoom`（String URL）/ `adExt`
  （`blue_link_ad` 空模型占位）/ `purchaseEntry`（9 字段占位，
  不消费）；纯函数 `extractRoomIdFromLiveRoom`（无 `?` / 无
  `roomId` / 空值 / 非数字 → -1，首个命中、百分号解码）。
  `PlayerActivity` 仅 `STATE_READY` 且 `!isLive && epId<=0 &&
  resolvedAid>0` 时以 `card_type="1"` / `object_id=aid` 拉取，
  `viewV2Gen` + `issuedKey` 去重、回调代际校验；**仅 `roomId>0`
  → `openLiveFromEndPage` 直播路由**（42）。39 / 53 仅解析存
  `lastViewV2Card`、不消费；59 无消费入口。
- 审查：reviewer-card-2 **APPROVE**（diff 只读，未运行测试 /
  构建；1002 自报，round-040 实测确认）。单测 **1002/0/0/0**
  （+13 `CardViewV2Test`）。
- 未验证风险：带 TV access_key 时 `view_type=1` 是否下发四 ext、
  `object_id=aid` 口径未带 key 实测（游客恒 76346，`view_type=2`
  无四 ext）；`EntranceV2` / `EntranceV3` / `LinkAd` 内部字段未
  取证（空模型占位）。42 数据层已实现、待带 key 实测；39 / 53
  只解析；59 涉资金须独立评审。910（音量均衡，49）：ExoPlayer
  无 loudnorm 等价 DSP，维持缺席、不展示入口。

### 24.3 round-036~040 结果

| 轮次 | 步骤 P/F/U | 断言 P/F/U | exit | 单测 | APK | 要点 |
|---|---|---|---|---|---|---|
| round-036 | **24/0/2** | **162/0/2** | **0** | **989/0/0/0**（+6 vs 983） | **7,886,429 B**，`c7a3651219af468fa88f120773c193ced27cf3d6432d9d8f0c7a8db6528d9a1e` | 26 步（13:14:16→13:25:35，679s）；未重装；901 补充实测 6/6 PASS |
| round-037 | **24/1/2** | **164/1/6** | **1** | **989/0/0/0** | **7,886,433 B**，`6c2542b5412eb12a128829073e2ba3196fc5131078770a5ad5b9e477914d5130` | 27 步首跑 step26；`NEW_DEFECT` 1 `EMU-26-danmaku-more-row`（tap 首键夺焦）；selftest 520/520 |
| round-038 | **24/0/3** | **168/0/3** | **0** | **989/0/0/0** | **7,886,433 B**，`9001603d369bfd715a56de99cb2d616aa14eadc071761f29b86559adab4ec408` | D-pad 导航修复复验；step26 P6/F0/U1（仅 hint 未捕获）；selftest 524/524 |
| round-039 | **25/0/2** | **169/0/2** | **0** | **989/0/0/0** | **7,886,433 B**，`2cc3d8f4b9f40aaeecffb0a0f7200dee07f6b0b0e30777628935eba38e6c79ac` | hint 轮询修复复验；step26 **PASS P7/F0/U0**；selftest 526/526；901 已验证 |
| round-040 | **25/0/2** | **169/0/2** | **0** | **1002/0/0/0**（+13） | **7,890,121 B**，`ca3f122522989d1dedf533ddc9108700ddeaab5b3b9ef52ab3ede926a0241822` | gated card/view_v2 复验；`defects.json=[]`；无 TV key 门控不发请求、step11–14 播放正常；selftest 526/526 |

五轮保数据 `install -r`、`firstInstallTime` 不变、`uname=lsCoco`
计数 1、dropbox 3→3；UNVERIFIED（step03 气泡 / step07「猜你想搜」）
均为服务端数据态，与本批改动无关。round-036~039 的 app 代码自
`b2d2753` 未改（单测恒 989）；round-040 单测 1002（+13）。

### 24.4 剩余阻塞与 TV 部署现状

901 已实现、已验证，不再阻塞；gated card/view_v2 数据层已实现
（42 待带 key 实测、39 / 53 只解析、59 无入口）；910（49）维持
缺席。剩余：带 TV key 下发四 ext / `object_id=aid` 口径实测、
39 / 53 消费链路、59 资金链路评审；TRI-05 / 12 / 14 维持阻塞；
change_mode（code 8）**不实现、待 `access_key`**；help 提交
（不可做，端点未证实）；已登录 `switch_account` 账号管理
（AccountManager **不建议**）；vip / coupon 与
`cl_my_asset` → `/coupon`；myinfo / combine 的 TV
`access_key` 态实测；`his_favo_guide_model`；`container_hot`
仍待 `access_key`；播放器检测完整页（code 12 仅 uri 门控）。
任务清单见 `docs/alignment/PHASE2_BACKLOG.md` §7.12 / §7.13。
TV 部署：round-036~040 无记录；电视当前仍为 round-011 APK
（`bdc2f7ea…`）。

## 25. 增补（2026-12-24）：fetchViewV2 空白口径修复 + Setting skip 行 + step21/26 工具改进 + round-041~043

> 本节为增补，不改写 §1~§24 的收口记录。代码基线：`009af2f`
> （fetchViewV2 空白双空门控统一 `isBlankStr` + roomId 百分号
> 解码正例）+ `dfa21f9`（SettingActivity 播放设置「跳过片头
> 片尾」行）+ `a1fb1d4`（E2E 工具 step21 三行顺序断言 + step26
> hint logcat 兜底）。数字以 `docs/e2e/rounds/round-041` ~
> `round-043/`（`REPORT.md` / `summary.json` / `defects.json` /
> `evidence/`）为准；E2E 工具 27 步（step21 `setting-pages` /
> step26 `danmaku-more`）；`isImplementedCode` 不变。app 代码
> 自 `dfa21f9` 至 round-043 未改，单测恒 1007。round-041~043
> 无 TV 部署记录，电视当前仍为 round-011 APK。

### 25.1 fetchViewV2 空白双空口径修复（`009af2f`，round-041）

- 修复：`BiliClient.fetchViewV2` 的 `card_type` / `object_id`
  双空判空由 `isEmptyStr`（不 trim）统一为 `isBlankStr`（trim
  后判空），与 `shouldRequestViewV2` 同口径；纯空白 `" "` 不再
  误发请求，双空仍 `postError`「缺少 card_type/object_id」不发
  HTTP，闭合 §24.2 / `EVIDENCE_INDEX.md` §20.1 所记不一致。
  `extractRoomIdFromLiveRoom` 百分号解码正例：`roomId=%34%35%36→456`
  （带前后参数）、混合 `%3456`、键 `%72oomId`、解码后 `abc→-1`。
- 单测：`CardViewV2Test` 13 → **15/0/0/0**，全量单测
  **1004/0/0/0**（+2 vs 1002）。round-041 27 步 **PASS 25 /
  FAIL 0 / UNVERIFIED 2**、断言 P169/F0/U2、exit 0、
  `defects.json=[]`，APK `7ca1467b…`（7,890,126 B）；
  step19–26 全部 PASS、step11/12/13/14 播放全部 PASS；
  selftest 526/526。

### 25.2 SettingActivity「跳过片头片尾」行（`dfa21f9`，round-042）

- 实现：`SettingActivity.rebuildPlayRows` 播放设置 pane 新增
  `ROW_SKIP_TITLES_ENDINGS` 行，官方子序
  **清晰度 → 跳过片头片尾 → 在线人数显示**（quality → skip →
  online_display）；读写复用 `Prefs.getSkipTitlesAndEndings()`，
  默认 true，与播放器 907（§23）同源。Setting 行是设置入口，
  907 动态行仍只在播放器「更多」二级面板、仅 `clipAvailable`
  时展示，两个入口不合并。
- 审查：reviewer-setting-skip **APPROVE**。单测
  `SettingPageTest` **24/0/0/0**，全量单测 **1007/0/0/0**
  （+3 vs 1004）。
- round-042 27 步 **PASS 24 / FAIL 0 / UNVERIFIED 3**、断言
  P168/F0/U3、APK `12e12db4…`（7,890,634 B）；step21 PASS 但
  `setting_play_default` 只断言两行，skip 行由补充实测单独
  验证 **PASS**：三行 bounds 序 清晰度 `[464,221][531,255]` →
  跳过片头片尾 `[464,381][599,415]` → 在线人数显示
  `[464,541][599,575]`；开启 → 关闭 → 开启恢复，恢复后
  `bilitv_prefs.xml` 中 `skip_titles_endings=true`。step26 唯一
  新增 UNVERIFIED 为 `danmaku_more_hint`（1600ms 窗口 6 次
  dump 均无 `tv_player_hint`，行值已翻转，时序波动）。

### 25.3 E2E 工具 step21 / step26 改进（`a1fb1d4`，round-043）

- step21：`setting_play_default` 由两行 AND 断言改为按 bounds
  top 升序断言三行（清晰度 → 跳过片头片尾 → 在线人数显示），
  含 §25.2 新行。step26：`danmaku_more_hint` dump 轮询耗尽后
  新增 logcat 兜底——切换前 `logcat -c` 清空，取切换后末条
  `danmaku toggled` 方向（`off` / `on`）与行值翻转方向比对；
  dump 命中时不走兜底。
- 审查：reviewer-020 **REJECT**（乱序夹具测屏外门控）→ fix →
  reviewer-020-2 **APPROVE**。工具 selftest **526/526 →
  541/541**（+15，含 step21 三行顺序 + step26 轮询耗尽 /
  反向 / 负例夹具），`pngstat.py` 恒 12/12。
- round-043 27 步 **PASS 25 / FAIL 0 / UNVERIFIED 2**、断言
  P169/F0/U2、exit 0、`defects.json=[]`；step21 三行顺序断言
  **PASS**；step26 `danmaku_more_hint` **PASS**（dump 轮询命中
  `tv_player_hint='弹幕已关'`，与「开启」→「关闭」翻转方向
  一致；本轮未触发 logcat 兜底，兜底路径仅由 selftest
  541/541 夹具覆盖——如实区分，未夸大为真机兜底实测）。
  APK `79b15060…`（7,890,639 B，app 源码未改，新鲜重建较
  round-042 +5 B）；step19–26 全部 PASS、播放正常。

### 25.4 round-041~043 结果

| 轮次 | 步骤 P/F/U | 断言 P/F/U | exit | 单测 | APK | 要点 |
|---|---|---|---|---|---|---|
| round-041 | **25/0/2** | **169/0/2** | **0** | **1004/0/0/0**（+2） | **7,890,126 B**，`7ca1467b81f4343c7116e8b7db18f607e3119e086de157b7608fd36e4dfbef55` | fetchViewV2 空白口径修复复验（16:29:54→16:42:10，736s）；`defects.json=[]`；step19–26 全部 PASS；selftest 526/526 |
| round-042 | **24/0/3** | **168/0/3** | **0** | **1007/0/0/0**（+3） | **7,890,634 B**，`12e12db44013159f18714161f0b912bc1e68fb7a20758bf6ee8e0c62d7c96917` | Setting skip 行（16:57:03→17:09:45，762s）；step21 只断言两行，补充实测三行顺序 + 切换恢复 PASS；step26 仅 hint UNVERIFIED；selftest 526/526 |
| round-043 | **25/0/2** | **169/0/2** | **0** | **1007/0/0/0** | **7,890,639 B**，`79b150609c23d4578ee187ad6d31f1d4ecbdeb7ac277a9678067894b5e51be06` | step21/26 工具改进复验（17:33:27→17:45:58，751s）；step21 三行断言 PASS、step26 hint PASS（dump 命中）；app 代码未改；selftest 541/541 |

三轮保数据 `install -r`、`firstInstallTime` 不变、`uname=lsCoco`
计数 1、dropbox 3→3；UNVERIFIED（step03 气泡 / step07「猜你想搜」）
均为服务端数据态，与本批改动无关。

### 25.5 剩余阻塞与 TV 部署现状

fetchViewV2 空白口径已统一、Setting skip 行已实现已实测、
step21/26 工具改进已收口，均不再阻塞；42 数据层仍待带 TV
`access_key` 实测下发四 ext / `object_id=aid` 口径，39 / 53
只解析、59 涉资金须独立评审；910（49）维持缺席。剩余：
TRI-05 / 12 / 14 维持阻塞；change_mode（code 8）**不实现、
待 `access_key`**；help 提交（不可做，端点未证实）；已登录
`switch_account` 账号管理（AccountManager **不建议**）；vip /
coupon 与 `cl_my_asset` → `/coupon`；myinfo / combine 的 TV
`access_key` 态实测；`his_favo_guide_model`；`container_hot`
仍待 `access_key`；播放器检测完整页（code 12 仅 uri 门控）。
任务清单见 `docs/alignment/PHASE2_BACKLOG.md` §7.14。
TV 部署：round-041~043 无记录；电视当前仍为 round-011 APK
（`bdc2f7ea…`）。
