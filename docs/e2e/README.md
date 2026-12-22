# bilibili-tv 模拟器 E2E 验收流程与目录约定

本项目在 redroid 模拟器（`emulator-5556`）上执行全功能 E2E 巡检，
以「轮次（round）」为单位累积证据，循环推进直至无新增缺陷，最终产出验收报告。
设备现状（round-004 起实测）：**redroid14（Android 14 / SDK 34，1280x720 @ 240dpi）**；
本文件早期文字中的「Android 13」为旧基线记录，round-004~011 各轮 REPORT §1
均已按 Android 14 / redroid14 记录，以各轮实测为准。

## 1. 目录约定

```
tools/emulator-e2e/          # E2E 工具链（自包含，运行时不依赖 tools/tv-e2e/）
  run_round.py               #   轮次驱动：22 步巡检（00 准备 + 01–21 功能面，含 step18 登录三模式、step19 Mine Phase 2 四入口、step20 通知中心直启、step21 setting-pages 设置页四 tab）
  pngstat.py                 #   像素断言模块（白屏/前后帧 diff，含 --selftest）
  README.md                  #   工具链用法与判据说明
  BASELINE.md                #   设备基线勘察（仅存在性与形态，无凭据明文）
docs/e2e/
  README.md                  #   本文件：流程与约定
  rounds/round-NNN/          #   每轮一个目录（round-001、round-002 …），产物不混轮
    summary.json / summary.tsv   # 轮次汇总（verdict/断言/overall/exit_code）
    defects.json / defects.md    # 缺陷登记（含 is_new 标记）
    results.jsonl / run.log      # 结果流与全程日志
    screenshots/ dumps/ asserts/ logs/ evidence/   # 分步证据
    REPORT.md                #   该轮中文报告（轮次元信息/结果表/缺陷与根因）
  FINAL_ACCEPTANCE_REPORT.md # 【最终】全项目验收报告（round-002/003 早期收敛口径）
  FINAL_ACCEPTANCE_REPORT_ALIGNMENT.md # 对齐阶段最终验收报告（round-004~011 收口，验收轮 round-011；2026-12-22 晚增补 round-012~014 / 登录三模式 / 个人中心 Phase 1；2026-12-23 增补 Phase 2 首批 + round-015；Phase 2b + round-016/017 见 §13；Round 5 + round-018 见 §14；Round 6 + round-019/020 见 §15；Round 7 + round-021/022 见 §16）
  EVIDENCE_INDEX.md          # 【最终】证据总索引（跨轮次证据定位）
```

约定要点：

- `--out` 指向的轮次目录**已存在且非空则拒绝写入**（防混轮）；此前预跑/草稿轮与被拒版本
  一律不入仓库。
- 旧电视工具链 `tools/tv-e2e/` 语义仅作承鉴，不入库、不被模拟器工具链引用。
- 构建日志、诊断脚本等 `/tmp` 产物不入库；需要留档的证据放入轮次目录 `evidence/`。

## 2. 运行方式

```bash
# 全量 22 步（含 00 准备步），先装 APK 再开轮（sha256/version 写入证据）
python3 tools/emulator-e2e/run_round.py --serial emulator-5556 \
  --out docs/e2e/rounds/round-NNN \
  --apk app/build/outputs/apk/release/app-release.apk

# 不碰设备：--list 看步骤计划 / --dry-run 校验参数
# 只跑部分步骤：--only 00,01,07（不含 00 时自动补跑基线）
```

工具链依赖：python3 + Pillow + numpy + adb；自测入口
`run_round.py --selftest`、`pngstat.py --selftest`（提交前必须全绿）。

## 3. 判据与安全红线

- **独占设备锁**：开轮前获取 `/tmp/emulator-e2e-<serial>.lock`，全程单驱动操作该设备。
- **红线**（违反即废轮）：禁止退出登录；禁止在弹窗上按「确定」；step09 分区管理只读；
  step04 气泡覆盖页禁按 OK；禁发 POWER 键；只允许操作指定 serial。
- **弹窗守卫 / 动态几何 / 逐页截图**：按设计画布（1024x576）比例换算坐标，不硬编码分辨率；
  每步留截图 + dump + 断言 TSV + 日志，UNVERIFIED 必须如实记录并说明原因。
- **脱敏**：产物只记凭据键名与存在性，绝不落盘任何 token/cookie 明文。

## 4. 新缺陷对比与逐轮规则

```bash
# 与上一轮对比缺陷（服务「循环至无新增缺陷」）
python3 tools/emulator-e2e/run_round.py \
  --baseline docs/e2e/rounds/round-(N-1)/summary.json \
  --known-defects docs/e2e/rounds/round-(N-1)/defects.json
```

每轮循环规则：

1. **跑轮**：完整 22 步（round-021 起；round-018~020 为 21 步，round-012~017 为 19 步，round-011 及以前为 18 步），产物落 `rounds/round-NNN/`；
2. **对比**：`is_new=true` 的缺陷即本轮新增缺陷（App/工具/环境分类）；
3. **诊断**：新增 App 缺陷先做独立根因诊断（对照实验 + 日志实证）再下修复结论；
4. **修复**：修复提交带缺陷编号，单元测试覆盖；工具链缺陷修工具链并过 selftest；
5. **回归**：下一轮带 `--known-defects` 复跑，确认旧缺陷消失、无新增缺陷；
6. **推送**：每轮结束将轮次目录与对应修复提交推送 `origin main`（不 force、不改史）。

**收敛条件**：连续一轮 0 新增缺陷且全部已知缺陷修复验证通过 → 产出
`docs/e2e/FINAL_ACCEPTANCE_REPORT.md`（验收结论）与 `docs/e2e/EVIDENCE_INDEX.md`（证据索引）。
对齐阶段（round-004~011）按同一口径以 round-011 为验收轮，收口报告为
`docs/e2e/FINAL_ACCEPTANCE_REPORT_ALIGNMENT.md`（见 §5）。

## 5. 轮次记录

| 轮次 | 日期 | 结果 | 新增缺陷 | 报告 |
|---|---|---|---|---|
| round-001 | 2026-12-17 | FAIL（P15/F1/U2，断言 P86/F1/U3，exit 1） | EMU-08-pixel-diff-（搜索接口缺 buvid3 触发风控 412） | [REPORT.md](rounds/round-001/REPORT.md) |
| round-002 | 2026-12-17 | UNVERIFIED（P17/F0/U1，断言 P89/F0/U1，exit 0；唯一 U=step03 数据态） | 0（EMU-08 修复验证通过：step08 MEANDIFF 0.874→23.422；step13 保活修复验证通过） | [REPORT.md](rounds/round-002/REPORT.md) |
| round-003 | 2026-12-17 | UNVERIFIED（P16/F0/U2，断言 P88/F0/U2，exit 0；U=step03 数据态 + step12 网络缓冲加载态） | 0（最终工具链复核轮，selftest 246/246） | [REPORT.md](rounds/round-003/REPORT.md) |
| round-004 | 2026-12-19 | UNVERIFIED（P12/F0/U6，断言 P77/F0/U8，exit 0） | 0（详见 REPORT.md：step12/13/14 为脚本未适配官方封面预览页） | [REPORT.md](rounds/round-004/REPORT.md) |
| round-005 | 2026-12-19 | UNVERIFIED（P14/F0/U4，断言 P80/F0/U5，exit 0） | 0（详见 REPORT.md：step14 dump 通道与保活键并发冲突） | [REPORT.md](rounds/round-005/REPORT.md) |
| round-006 | 2026-12-20 | UNVERIFIED（P15/F0/U3，断言 P82/F0/U3，exit 0） | 0（step14 自动 PASS；详见 REPORT.md） | [REPORT.md](rounds/round-006/REPORT.md) |
| round-007 | 2026-12-20 | UNVERIFIED（P14/F0/U4，断言 P81/F0/U4，exit 0） | 0（step12 时序抖动 U；未改代码/脚本/断言） | [REPORT.md](rounds/round-007/REPORT.md) |
| round-008 | 2026-12-22 | FAIL（P13/F1/U4，断言 P78/F2/U5，exit 1） | 2（step17 均诊断为工具断言过时，非 App 缺陷；见 [DIAGNOSIS-step17.md](rounds/round-008/DIAGNOSIS-step17.md)） | [REPORT.md](rounds/round-008/REPORT.md) |
| round-009 | 2026-12-22 | UNVERIFIED（P13/F0/U5，断言 P81/F0/U6，exit 0） | 0（step17 恢复 PASS；step07 诊断见 [DIAGNOSIS-step07.md](rounds/round-009/DIAGNOSIS-step07.md)） | [REPORT.md](rounds/round-009/REPORT.md) |
| round-010 | 2026-12-22 | UNVERIFIED（P13/F0/U5，断言 P82/F0/U5，exit 0） | 0（step07「大家都在搜」修复验证 PASS；APK 与 round-009 相同） | [REPORT.md](rounds/round-010/REPORT.md) |
| round-011 | 2026-12-22 | UNVERIFIED（P14/F0/U4，断言 P83/F0/U4，exit 0） | 0（对齐阶段验收轮：线路(14)多线路 + 重 prepare 保位修复；step11 改善为 PASS） | [REPORT.md](rounds/round-011/REPORT.md) |
| round-012 | 2026-12-22 | FAIL（P13/F2/U4，断言 P93/F4/U4，exit 1） | 4（19 步首跑：step04 MineActivity 顶部 dump 锚点 3 条 + step12 首帧 uniform 1 条；step15/16 未达目标页；均为后续整改对象） | [REPORT.md](rounds/round-012/REPORT.md) |
| round-013 | 2026-12-22 | UNVERIFIED（P17/F0/U2，断言 P104/F0/U2，exit 0） | 0（round-012 全部 FAIL/NEW_DEFECT 消除；741 tests；APK `2e44112d`） | [REPORT.md](rounds/round-013/REPORT.md) |
| round-014 | 2026-12-22 | UNVERIFIED（P17/F0/U2，断言 P104/F0/U2，exit 0） | 0（**最终验收轮**：与 round-013 完全一致，selftest 412/412；APK `2e44112d`，commit `647040c`） | [REPORT.md](rounds/round-014/REPORT.md) |
| round-015 | 2026-12-23 | UNVERIFIED（P17/F0/U2，断言 P104/F0/U2，exit 0） | 0（Phase 2 首批验证轮：与 round-014 判定完全一致，无回归；818 tests；APK `dde75393`，commit `a8b5fb7`；另有 Phase 2 补充实测 code 5/11/7/15 四项无崩溃） | [REPORT.md](rounds/round-015/REPORT.md) |
| round-016 | 2026-12-23 | FAIL（P16/F1/U2，断言 P103/F1/U2，exit 1） | 1（环境瞬断留档：step00 `network_reachability` FAIL `EMU-00-network-reachability`，`api.bilibili.com` 不可达；其余 18 步 P16/U2；无完整 REPORT.md，留档 summary/defects/asserts/dumps 与部分 `phase2b-supplement*.md`） | [summary.json](rounds/round-016/summary.json) |
| round-017 | 2026-12-23 | UNVERIFIED（P17/F0/U2，断言 P104/F0/U2，exit 0） | 0（Phase 2b 最终验收：843 tests；APK `bf3ba760` 7,801,235 B，commit `16f0abf`；step00 环境瞬断已恢复；补充实测通知中心直启 + 903 到达 `HelpFeedbackActivity`） | [REPORT.md](rounds/round-017/REPORT.md) |
| round-018 | 2026-12-23 | UNVERIFIED（P19/F0/U2，断言 P120/F0/U2，exit 0） | 0（Round 5：21 步，step19/20 首次自动化均 PASS；862 tests；APK `c837af07` 7,818,048 B，commit `df8e86e`；升级补充实测 tap → upgradeV2 空数据 fail-closed，无 server version 数据时 tv_prompt GONE） | [REPORT.md](rounds/round-018/REPORT.md) |
| round-019 | 2026-12-23 | UNVERIFIED（P19/F0/U2，断言 P120/F0/U2，exit 0） | 0（Round 6：SettingActivity code 0/13 + Mine 未登录态；885 tests；APK `b8cbebf9` 7,846,816 B，commit `f795500`；Setting 补充实测四 tab 可达、无崩溃） | [REPORT.md](rounds/round-019/REPORT.md) |
| round-020 | 2026-12-23 | UNVERIFIED（P19/F0/U2，断言 P120/F0/U2，exit 0） | 0（**最终验收**：登录谓词小修重跑；887 tests；APK `1e526fc7` 7,847,065 B；轻量补充核验四 tab / 隐私 2 项 / 已登录 `switch_account` no-op、无崩溃） | [REPORT.md](rounds/round-020/REPORT.md) |
| round-021 | 2026-12-23 | UNVERIFIED（P20/F0/U2，断言 P130/F0/U2，exit 0） | 0（Round 7：22 步，step21 setting-pages 首次自动化 PASS（P10）；907 tests；APK `64a6abb6` 7,857,671 B，commit `97b70e8`；PlayerLab 补充实测全通过） | [REPORT.md](rounds/round-021/REPORT.md) |
| round-022 | 2026-12-23 | UNVERIFIED（P20/F0/U2，断言 P130/F0/U2，exit 0） | 0（**最终验收**：PlayerLab 最后一次小修重跑；907 tests；APK `b03c16ee` 7,857,742 B；轻量 smoke 播放实验室标题 / 行齐备、prefs 未变、BACK 无对话框） | [REPORT.md](rounds/round-022/REPORT.md) |

**历史收敛（round-002/003 连续两轮 0 新增缺陷）**：**通过**——0 未解决缺陷。
详见 [FINAL_ACCEPTANCE_REPORT.md](FINAL_ACCEPTANCE_REPORT.md)（早期最终验收报告）与
[evidence/tv-deploy-round2.md](evidence/tv-deploy-round2.md)。

**对齐阶段收敛说明（以 round-011 为对齐阶段验收轮）**：round-011 18 步 exit 0，
0 FAIL / 0 新增缺陷（`defects.json=[]`），单测 655/0/0/0；剩余 UNVERIFIED 4
（step03 / step07 / step15 / step16）均为数据态或无官方入口态，非缺陷。
验收结论见 [FINAL_ACCEPTANCE_REPORT_ALIGNMENT.md](FINAL_ACCEPTANCE_REPORT_ALIGNMENT.md)；
对齐状态权威表见 [docs/alignment/RESOLUTION.md](../alignment/RESOLUTION.md)；
电视部署见 [evidence/tv-deploy-round010.md](evidence/tv-deploy-round010.md) 与
[evidence/tv-deploy-round011.md](evidence/tv-deploy-round011.md)；播放保位诊断见
[evidence/tv-playback-bug-diagnosis.md](evidence/tv-playback-bug-diagnosis.md)。
构建/部署佐证另见 [evidence/build-and-tests.md](evidence/build-and-tests.md)。

**2026-12-22 晚最终验收（round-012~014，commit `647040c`）**：工具现为
**19 步**（新增 step18 登录三模式；step04 改 MineActivity 锚点、step10/11 直启
LiveSquare 页面测试、step15/16 经 MineActivity→关于→AboutActivity→用户协议、
step12 playing 单帧瞬态补拍）；selftest **412/412**（`run_round.py`）+ 12/12
（`pngstat.py`）；设备 redroid14（`emulator-5556`，Android 14 / 1280x720 @ 240dpi）。
round-012（P13/F2/U4，738 tests，APK `86bdc108`）暴露的 step04 锚点 / step12
首帧 / step15-16 未达问题已全部修复；round-013 与 **round-014（最终验收轮）**
均为 **PASS 17 / FAIL 0 / UNVERIFIED 2**（断言 P104/F0/U2，`defects.json=[]`，
单测 **741/0/0/0**，APK `2e44112d`，7,749,210 B），剩余 UNVERIFIED 2 均为
数据态（step03 气泡数据、step07「猜你想搜」`hot_guess` 空）。登录三模式
（TRI-25）已实现、个人中心 Phase 1 已实现（Phase 2/3 阻塞清单见
[docs/alignment/PHASE2_BACKLOG.md](../alignment/PHASE2_BACKLOG.md)）。
**TV 部署 round-014 BLOCKED**（2026-12-22 23:08–23:10 电视不可达/offline，
未安装）；电视当前仍为 round-011 APK，记录见
[evidence/tv-deploy-round014.md](evidence/tv-deploy-round014.md)。

**2026-12-23 Phase 2 首批 + round-015（commit `a8b5fb7`）**：WebView/H5
宿主 + `H5Url`、NetDiagnosis（code 5）、HelpFeedback（code 11，部分）、
code 12 uri 门控、tv_assistant（code 16）过滤，`isImplementedCode={4,5,7,11,12,15}`；
审查 reviewer-33 / 36 / 38 APPROVE；全量单测 **818/0/0/0**，工具 selftest
**412/412**（`run_round.py`）+ 12/12（`pngstat.py`）。round-015 19 步
**PASS 17 / FAIL 0 / UNVERIFIED 2**（step03 / step07 数据态），断言
P104/F0/U2，`defects.json` 0 个缺陷，APK 7,785,557 B，sha256
`dde75393cf0280d7ac2c13ccb316edcc7b69ffc0e616780a78e3d16775a93168`；
Phase 2 补充实测（`rounds/round-015/evidence/phase2-supplement.md` +
`phase2-dumps/` + `phase2-shots/`）：code 5 网络诊断四段正常
「网络一切正常哦~」、code 11 帮助与反馈 7 tabs 首 tab 安全占位、
code 7 权限信息 → `ScrollableWebViewActivity` 加载、code 15 项目指引 →
`WebViewActivity` 加载，均无崩溃（实际文案 code7=「权限信息」、
code15=「项目指引」）。**TV 部署现状**：round-014 两次尝试均 BLOCKED
（2026-12-22 23:08–23:10 及 §7 重试 23:20–23:22，电视 offline，未安装）；
round-015 部署亦 BLOCKED（2026-12-23 00:33–00:34，`evidence/tv-deploy-round015.md`：
两轮均因跳板机 `weather` ssh 超时 / `tailscale` offline 未建隧道，未安装）；
电视当前仍为 round-011 APK。

**2026-12-23 Phase 2b + round-016/017（commit `16f0abf`）**：播放器 903
问题反馈（TRI-18 解锁：直播 46 更多 901→903、VOD/PGC 更多行序
906→902→903→908→911，暂停 + `startActivityForResult(HelpFeedbackActivity, 0x3040)`
打开官方 `/faq` 页）与通知中心 code 14（`NotificationCenterActivity` 双 Tab，
`isImplementedCode={4,5,7,11,12,14,15}`；官方 fallback 不含 14，服务端
settings 含 14 才显示）。审查 reviewer-39/41 → fix2 → reviewer-43、
reviewer-40/42 → fix2 → reviewer-44 APPROVE；全量单测 **843/0/0/0**。
round-016 19 步 **PASS 16 / FAIL 1 / UNVERIFIED 2**（断言 P103/F1/U2，
exit 1），唯一 FAIL 为 step00 `network_reachability` 环境瞬断（1 个
environment NEW_DEFECT），无完整 REPORT.md，留档 summary/defects/asserts/dumps
与部分 `evidence/phase2b-supplement*.md`。round-017 19 步 **PASS 17 / FAIL 0 /
UNVERIFIED 2**（step03 / step07 数据态），断言 P104/F0/U2，`defects.json=[]`，
exit 0，APK 7,801,235 B，sha256
`bf3ba76082249000c64432e1d6ea992e9f995fd3d9487a6585d329558228032a`；
补充实测（`rounds/round-017/evidence/phase2b-supplement.md`）：通知中心直启
两 Tab 均可达（系统通知 3 条真实数据 / 预约提醒空态「暂无通知」；未从 Mine
网格进入因官方 fallback 不含 14）；903 经 VOD 设置面板 → 更多 → 问题反馈
第 3 次尝试成功到达 `HelpFeedbackActivity`（按键导航不稳如实记录）。
round-016 的 step00 环境瞬断在 round-017 预检已恢复。TV 部署：round-017
记录 `evidence/tv-deploy-round017.md`（2026-12-23 01:45–01:46，两轮
`tvconnect.sh` 均因跳板机 `weather` ssh 超时 / `tailscale` offline 未建隧道，
**BLOCKED**、未安装）；电视当前仍为 round-011 APK。

**2026-12-23 Round 5 + round-018（commit `df8e86e`，父 `8842274`）**：
官方 fallback 文案修正（code 4 关于我们 / 6 播放实验室 / 7 协议&隐私保护 /
8 模式切换 / 12 播放检测 / 15 扫码投屏 / 16 TV 助手）与版本升级 code 1
（`tv_prompt` 副文案 + `GET /x/tv/upgradeV2` 检查 + `UpgradeActivity`
弹窗下载安装；`isImplementedCode={1,4,5,7,11,12,14,15}`；有意简化与
延后项见 `docs/alignment/RESOLUTION.md` §1.4）；E2E 工具扩至 **21 步**
（step19 `mine-phase2-pages`、step20 `notification-center-direct`），
审查 reviewer-49 / 51、reviewer-48 / 50 APPROVE；全量单测 **862/0/0/0**，
selftest **429/429** + 12/12。round-018 21 步 **PASS 19 / FAIL 0 /
UNVERIFIED 2**（step03 / step07 数据态），断言 P120/F0/U2，exit 0，
`defects.json=[]`，APK 7,818,048 B，sha256
`c837af07195cc2c09f8367f11c8955d25eb45eeb6eee1844dfcf8d0be29c274c`；
step19 PASS（P10）、step20 PASS（P6）。升级补充实测
（`rounds/round-018/evidence/upgrade-supplement.md`）：Mine「版本升级」
行在场、无 server `version` 数据时 `tv_prompt` GONE；tap 发出
`GET upgradeV2` 返回空 → 日志「接口数据为空」→ 前台仍 `MineActivity`、
无 `UpgradeActivity`、无崩溃，Toast 未捕获如实记录。TV 部署记录
`evidence/tv-deploy-round018.md`（2026-12-23 02:47–02:48，跳板机
`weather` 离线，**BLOCKED**、未安装）；电视当前仍为 round-011 APK。

**2026-12-23 Round 6 + round-019/020（commit `f795500`，父 `be0bd92`）**：
设置页 `SettingActivity`（code 0 / 13：左栏播放设置 / 隐私设置 / 高级设置
/ 分区管理，`bundle_position` int/string 解析；播放设置仅清晰度 / 在线人数
两行有消费点，隐私服务端列表 + 立即提交、高级个性化推荐 + `global_config`
说明、分区管理复用 `RegionManageActivity`；`isImplementedCode` 更新为
`{0,1,4,5,7,11,12,13,14,15}`）与 Mine 未登录态对齐（统一登录谓词
`MinePageLogic.isLoggedIn(AuthSession.isLogin(), TvAuthStore.isValid())`、
未登录「立即登录」→ `LoginActivity`、已登录 `switch_account` no-op）。
审查 Setting reviewer-53 REJECT → fix → reviewer-54 APPROVE；Mine
reviewer-55 REJECT → fix → reviewer-56 APPROVE；全量单测 round-019
**885/0/0/0** → round-020 **887/0/0/0**（63 个 XML），selftest
**429/429** + 12/12。round-019 与 round-020 21 步均为 **PASS 19 / FAIL 0 /
UNVERIFIED 2**（step03 / step07 数据态），断言 P120/F0/U2，`defects.json=[]`；
round-019 APK 7,846,816 B，sha256
`b8cbebf9cca40c72ed13f3a04c4bcca7e009fc05d3bd3c895425314adb163413`；
round-020（最终验收）APK 7,847,065 B，sha256
`1e526fc70ea0a39ca1c78ab2a58a6b5fee48b6f675384da713306e4772f01e33`。
Setting 补充实测（`rounds/round-019/evidence/setting-supplement.md`）：Mine
tap「设置」→ `SettingActivity` 四 tab；播放设置（清晰度 720P、在线人数
开启只读）；隐私设置加载成功（同步历史记录 / 展示收藏记录均开启）；高级
设置个性化推荐开启 + 服务端说明文字，点关闭弹出确认框选「保持现状」；
分区管理 → `RegionManageActivity` → BACK 返回；已登录 `switch_account`
tap no-op；无崩溃。round-020 轻量补充核验
（`rounds/round-020/evidence/smoke-supplement.md`）：四 tab、隐私加载 2 项、
已登录 `switch_account` no-op，无崩溃。TV 部署记录
`evidence/tv-deploy-round020.md`（2026-12-23 03:41，跳板机 `weather`
离线，**BLOCKED**、未安装，只读引用）；电视当前仍为 round-011 APK。

**2026-12-23 Round 7 + round-021/022（commit `97b70e8`，父 `ede5b45`）**：
播放实验室 `PlayerLabActivity`（code 6，仅本地项：倍速 / 4K 三 chip
自动-开启-关闭写 `lab_speed` / `lab_4k` / `lab_interaction` prefs、
reset `{-1,-1,0}`、BACK 脏检查对话框、原地更新保持焦点；`isImplementedCode`
更新为 `{0,1,4,5,6,7,11,12,13,14,15}`；远程 `GET /x/tv/setting/player`
追加项与 TopSpeed 版本切换延后）与 E2E 工具扩至 **22 步**（step21
`setting-pages`：Mine→设置→`SettingActivity` 四 tab、播放默认两行 AND、
隐私终态、高级「个性化推荐」关闭确认框屏内门控、分区管理→BACK）。
审查 PlayerLab reviewer-59 / 61 REJECT → fix2 → reviewer-62 APPROVE；
step21 reviewer-58 REJECT → worker-harness-014-fix → reviewer-60 APPROVE；
全量单测 **907/0/0/0**（64 个 XML），selftest **443/443** + 12/12。
round-021 与 round-022（最终验收，含 PlayerLab 最后一次小修）22 步均为
**PASS 20 / FAIL 0 / UNVERIFIED 2**（step03 / step07 数据态），断言
P130/F0/U2，`defects.json=[]`；round-021 APK 7,857,671 B，sha256
`64a6abb64df86444085e98819cd6cc995157a686ce643ee2a53d85820cf8d634`；
round-022 APK 7,857,742 B，sha256
`b03c16ee18af2bea884ec5d5bd794af01d25671763b211760dfea059434dc885`。
PlayerLab 补充实测（`rounds/round-021/evidence/playerlab-supplement.md`）：
Mine tap 播放实验室→倍速 / 4K 自动→tap 开启→BACK 弹提示 / 确定 /
重新设置→重新设置仅关框保留开启→恢复默认配置回自动→BACK 直接回 Mine
无对话框；prefs 回到 `-1` / `-1` / `0`。round-022 轻量 smoke
（`rounds/round-022/evidence/smoke-supplement.md`）：标题 / 行齐备、
prefs 未变、BACK 直接回 Mine（无对话框）→Main。reviewer-57 剩余建议：
已登录账号管理不建议实现、mode（code 8）可派半屏 + 本地存储、
watch_later 可派极简页（复用 to_views）、hot 目标 URI 未证实不派、
HelpFeedback type1/3 维持占位。TV 部署：round-021 无记录；round-022 部署记录
`evidence/tv-deploy-round022.md`（2026-12-23 04:42，跳板机 `weather`
离线，**BLOCKED**、未安装，只读引用）；电视当前仍为 round-011 APK。
