# E2E 证据总索引（跨轮次定位）

> 本索引汇总 `docs/e2e/` 全部入库证据的位置与定位方法。原则：每轮一个目录、产物不混轮；
> 文本证据（json/tsv/md/log/txt/xml/jsonl）可直接在仓库内检索；二进制证据（png/apk）
> 中 `*.apk` 因 `.gitignore` 规则不入库（sha256 均有文本留档）。
> 构建/诊断类 `/tmp` 日志按仓库约定**不入库**，其结论已提炼入轮次 REPORT 与
> `evidence/build-and-tests.md`。

## 1. 顶层结构

```
docs/e2e/
  README.md                     # 流程、目录约定、判据与红线、轮次记录表
  FINAL_ACCEPTANCE_REPORT.md    # 最终验收报告（round-002/003 早期收敛口径）
  FINAL_ACCEPTANCE_REPORT_ALIGNMENT.md  # 对齐阶段最终验收报告（round-004~011，验收轮 round-011；2026-12-22 晚增补 round-012~014；2026-12-23 增补 Phase 2 首批 + round-015；Phase 2b + round-016/017 见 §13；Round 5 + round-018 见 §14；Round 6 + round-019/020 见 §15；Round 7 + round-021/022 见 §16）
  EVIDENCE_INDEX.md             # 本文件
  evidence/
    build-and-tests.md          # 构建/单测/洁净扫描/APK 探针/部署去向汇总
    tv-deploy-round2.md         # TCL 电视静默部署记录（脱敏，零测试声明）
    tv-deploy-round010.md       # TCL 电视部署 round-010 APK（945872d6…，19:19:00）
    tv-deploy-round011.md       # TCL 电视部署 round-011 APK（bdc2f7ea…，20:16:34）
    tv-deploy-round014.md       # TCL 电视部署 round-014 APK（2e44112d…，BLOCKED：电视不可达，未安装；§7 2026-12-22 23:20–23:22 重试仍 BLOCKED）
    tv-deploy-round015.md       # TCL 电视部署 round-015 APK（dde75393…，BLOCKED：跳板机 weather 离线，未安装）
    tv-deploy-round017.md       # TCL 电视部署 round-017 APK（bf3ba760…，BLOCKED：跳板机 weather 离线，未安装）
    tv-deploy-round018.md       # TCL 电视部署 round-018 APK（c837af07…，BLOCKED：跳板机 weather 离线，未安装）
    tv-deploy-round020.md       # TCL 电视部署 round-020 APK（1e526fc7…，BLOCKED：跳板机 weather 离线，未安装）
    tv-deploy-round022.md       # TCL 电视部署 round-022 APK（b03c16ee…，BLOCKED：跳板机 weather 离线，未安装）
    tv-playback-bug-diagnosis.md  # TV 播放中途黑屏→转圈→回 0:00 诊断与保位修复记录
  rounds/
    round-001/                  # 第 1 轮（FAIL：EMU-08-pixel-diff-）
    round-002/                  # 第 2 轮（0 新增缺陷；EMU-08 修复验证）
    round-003/                  # 第 3 轮（0 新增缺陷；最终工具链复核）
    round-004/ ~ round-011/     # 对齐阶段轮次（见 §6；验收轮 round-011）
    round-012/ ~ round-014/     # 登录三模式 + 个人中心 Phase 1 轮次（见 §7；最终验收轮 round-014）
    round-015/                  # Phase 2 首批验证轮（见 §8）
    round-016/                  # Phase 2b 首跑：环境瞬断留档 FAIL（见 §9，无 REPORT.md）
    round-017/                  # Phase 2b 最终验收轮（见 §9）
    round-018/                  # Round 5 验证轮：21 步，文案修正 + 版本升级 code 1（见 §10）
    round-019/                  # Round 6 验证轮：SettingActivity code 0/13 + Mine 未登录态（见 §11）
    round-020/                  # Round 6 最终验收轮：登录谓词小修重跑（见 §11）
    round-021/                  # Round 7 验证轮：PlayerLab code 6 + step21 setting-pages（见 §12）
    round-022/                  # Round 7 最终验收轮：PlayerLab 最后一次小修重跑（见 §12）
```

## 2. 每轮通用文件布局

每个 `rounds/round-NNN/` 目录内：

| 路径 | 内容 |
|---|---|
| `REPORT.md` | 该轮中文报告（轮次元信息 / 18 步结果表 / 关键对比证据 / 缺陷与根因 / 红线核查 / 证据清单） |
| `summary.json` | 轮次汇总（步骤/断言明细、totals、overall、exit_code、defects）——**所有轮次数字的最终依据** |
| `summary.tsv` | 同 summary 的表格式导出（逐步 verdict/P/F/U/耗时/截图） |
| `defects.json` / `defects.md` | 缺陷登记（含 is_new 标记；机器可读 / 人类可读） |
| `results.jsonl` | 逐步结果流（每步一行，与 summary 逐步一致） |
| `run.log` | 全程运行日志（安装、按键序列、保活计数、判据、耗时、收尾前台） |
| `screenshots/` | 逐页截图 PNG |
| `dumps/` | uiautomator XML（各步导航与判据锚点） |
| `asserts/` | 每步断言明细 TSV（`NN-<slug>.asserts.tsv`） |
| `logs/` | 每步运行日志（`NN-<slug>.log`） |
| `evidence/` | 轮级证据（APK 信息/安装回执/健康探针/播放 metrics 与 logcat 切片/app-base.apk） |

### 2.1 命名模式

- 截图：`NN-<slug>.png` 为步骤终态帧；过程/对照帧带后缀——
  `NN-…-before.png`（操作前对照）、`NN-…-2.png`（第二帧）、`NN-…-retryN.png`
  （加载态重试帧）、`NN-…-bottom.png`（滚动底部）、`13-menu-rN-shot.png`（菜单唤出
  第 N 轮）、`12-menu-probe-shot.png`（形态探针）等。
- dump：`NN-<场景>.xml`（如 `03-bubbles.xml`、`08-input.xml`、`13-menu-r3.xml`、
  `14-panel.xml`、`17-dialog.xml`）。
- 播放证据：`evidence/11|12-metrics-pre.txt`（播放触发前基线）、
  `evidence/11|12-metrics.txt`（播放后快照）、`evidence/11|12-player-slice.log`
  （tag 白名单 logcat 切片）。
- APK 证据：`evidence/00-apk-info.txt`（设备侧 pm path/sha256/size/版本/洁净扫描）、
  `evidence/00-apk-install.txt`（本地 APK sha256/安装回执/安装后版本）。

### 2.2 app-base.apk 说明

各轮 `evidence/app-base.apk` 为设备已装包留档，**因 `.gitignore` 第 10 行 `*.apk`
规则不入库**；其 sha256/size/版本在 `evidence/00-apk-info.txt` 与
`00-apk-install.txt` 文本留档（round-001：`87daec90…`，round-002/003：`8b126cbf…`）。

## 3. 逐轮证据清单

### round-001（2026-12-17，FAIL：EMU-08-pixel-diff-；约 19 MB）

| 项 | 数量 | 关键文件 |
|---|---|---|
| 步骤判定 | P15/F1/U2（断言 P86/F1/U3，exit 1） | `summary.json`、`REPORT.md` |
| screenshots/ | 26 | 缺陷对照帧 `08-search-before.png` + `08-search-query.png` |
| dumps/ | 58 | 缺陷证据 `08-exitdlg.xml`、`08-home.xml`、`08-input.xml`；step13 假 U 证据 `13-menu-r3.xml` |
| asserts/ | 18 | 缺陷断言 `08-search-query.asserts.tsv` |
| logs/ | 18 | `13-player-menu.log`（step13 三轮 miss 过程） |
| evidence/ | 13（入库 12，app-base.apk 除外） | `00-apk-info.txt`、`00-health.log`（签名）、播放切片 |
| 缺陷 | 1 | `defects.json`（EMU-08-pixel-diff-，is_new=true）、`defects.md` |

### round-002（2026-12-17，0 新增缺陷；约 20 MB）

| 项 | 数量 | 关键文件 |
|---|---|---|
| 步骤判定 | P17/F0/U1（断言 P89/F0/U1，exit 0） | `summary.json`、`REPORT.md` |
| screenshots/ | 24 | EMU-08 验证 `08-search-before.png`/`08-search-query.png`；step13 `13-menu-shot.png`；step12 加载态重试 `12-player-vod-retry1.png` |
| dumps/ | 56 | step13 判据 `13-menu.xml`、step14 `14-panel.xml`、step03 `03-bubbles.xml`、step08 `08-input.xml` |
| asserts/ | 18 | `08-search-query.asserts.tsv`（MEANDIFF=23.422）、`13-player-menu.asserts.tsv` |
| logs/ | 18 | `13-player-menu.log`（保活 2×DPAD_UP 计数行） |
| evidence/ | 13（入库 12，app-base.apk 除外） | `00-apk-info.txt`/`00-apk-install.txt`（8b126cbf 四重一致）、`12-metrics*.txt` |
| 缺陷 | 0 | `defects.json`（`[]`）、`defects.md` |

### round-003（2026-12-17，0 新增缺陷；最终工具链复核轮；约 21 MB）

| 项 | 数量 | 关键文件 |
|---|---|---|
| 步骤判定 | P16/F0/U2（断言 P88/F0/U2，exit 0） | `summary.json`、`REPORT.md` |
| screenshots/ | 27 | step12 黑帧对 `12-player-vod.png`/`12-player-vod-2.png`（+retry1/2）；step13 `13-menu-r3-shot.png`（唤出轮次 3）；`08-search-query.png`（MEANDIFF=21.626） |
| dumps/ | 57 | step13 判据 `13-menu-r3.xml`、step12 `12-menu-probe.xml`、step03 `03-bubbles.xml` |
| asserts/ | 18 | `12-player-vod.asserts.tsv`（加载态 U 判据链）、`13-player-menu.asserts.tsv` |
| logs/ | 18 | `13-player-menu.log`（三段保活 24/24/5 次计数行） |
| evidence/ | 13（入库 12，app-base.apk 除外） | **`12-player-slice.log`（BUFFERING 19 处缓冲证据）**、`12-metrics.txt`（新增 72 条） |
| 缺陷 | 0 | `defects.json`（`[]`）、`defects.md` |

## 3.1 对齐阶段轮次（round-004 ~ round-011，详见 §6）

round-004~011 每轮目录布局与 §2 相同（`REPORT.md` / `summary.json` /
`summary.tsv` / `defects.json` / `results.jsonl` / `run.log` /
`screenshots/` / `dumps/` / `asserts/` / `logs/` / `evidence/`）。
其中 round-005 另有单步复跑 `round-005-step14-rerun/`（仅 step14，U）。
各轮数字以 `summary.json` 为最终依据（脚本实算汇总见 §6 表）。

## 4. 不入库的 /tmp 产物（结论已提炼入库）

| 路径 | 内容 | 结论提炼处 |
|---|---|---|
| `/tmp/emulator-e2e-build3/`（test.log、assembleRelease.log、apk-scan/） | round-002/003 所测包的构建与单测日志、APK 解压扫描工作目录 | `evidence/build-and-tests.md` |
| `/tmp/fix-search-test.log` | EMU-08 修复轮首跑单测日志 | 同上 |
| `/tmp/search-diag/`（report.md、probe*.py、live-*.png） | EMU-08 根因对照实验（9/15 vs 0/11） | round-001 REPORT §6 与 FINAL §6.1 |
| `/tmp/emulator-e2e-smoke-13-r8/` 等 smoke 目录 | 工具链修复后的设备冒烟轮 | round-002 REPORT §1 工具链行 |
| `/tmp/round-00{1,2,3}-run.stdout` | 各轮 stdout 全量 | 各轮 run.log（同源） |
| `/tmp/tv-deploy-round2/`（DEPLOY_EVIDENCE_retry.md、certcheck/） | 电视部署原始证据与 CERT.RSA | `evidence/tv-deploy-round2.md` |
| `/tmp/emulator-e2e-emulator-5556.lock` | 设备锁文件（运行时产物） | 无需入库 |

## 6. 对齐阶段证据索引（round-004 ~ round-011）

数字取自各轮 `summary.json` 的 `totals` 与断言计数（脚本实算）及 `REPORT.md` 头部；
APK sha256 前缀取自各轮 step00 `build_clean` 记录；单测取各轮 REPORT §1 实跑值。

| 轮次 | 日期 | 步骤 P/F/U | 断言 P/F/U | exit | APK sha256（前缀） | 单测 | 关键证据 |
|---|---|---|---|---|---|---|---|
| round-004 | 2026-12-19 | 12/0/6 | 77/0/8 | 0 | `7fa0d65d…` | 以 REPORT §1 为准 | `REPORT.md`（P0 官方化；step12/13/14 脚本未适配封面预览页） |
| round-005 | 2026-12-19 | 14/0/4 | 80/0/5 | 0 | `01bedc7f…` | 以 REPORT §1 为准 | `REPORT.md`（step14 dump 并发冲突）；`round-005-step14-rerun/` 单步复跑 |
| round-006 | 2026-12-20 | 15/0/3 | 82/0/3 | 0 | `ece50259…` | 以 REPORT §1 为准 | `REPORT.md`（step14 自动 PASS） |
| round-007 | 2026-12-20 | 14/0/4 | 81/0/4 | 0 | `efa154df…` | 以 REPORT §1 为准 | `REPORT.md`（step12 时序抖动 U） |
| round-008 | 2026-12-22 | 13/1/4 | 78/2/5 | 1 | `58264910…` | 608/0/0/0 | **`DIAGNOSIS-step17.md`**（工具断言过时，非 App 缺陷）；`defects.json` 2 个 NEW_DEFECT（step17） |
| round-009 | 2026-12-22 | 13/0/5 | 81/0/6 | 0 | `945872d6…` | 617/0/0/0 | **`DIAGNOSIS-step07.md`**（断言文案过时 + 时序竞态）；step17 恢复 PASS |
| round-010 | 2026-12-22 | 13/0/5 | 82/0/5 | 0 | `945872d6…`（与 round-009 相同） | 617/0/0/0 | `REPORT.md`（step07「大家都在搜」修复验证 PASS） |
| round-011 | 2026-12-22 | **14/0/4** | **83/0/4** | **0** | **`bdc2f7ea…`**（7,715,142 B） | **655/0/0/0** | **验收轮**：`REPORT.md` §8（线路(14)多线路 + 保位修复）；`evidence/`（`11/12-metrics*.txt`、`*-slice.log`） |

### 6.1 诊断与电视部署指针

| 证据 | 位置 | 内容 |
|---|---|---|
| round-008 step17 诊断 | `rounds/round-008/DIAGNOSIS-step17.md` | App 已落地官方 BACK 两段语义，旧工具断言过时；round-009 验证通过 |
| round-009 step07 诊断 | `rounds/round-009/DIAGNOSIS-step07.md` | hotwords 断言文案过时（「热门搜索」→「大家都在搜」）+ 进入搜索页等待不足 |
| TV 播放保位诊断 | `evidence/tv-playback-bug-diagnosis.md` | 根因 = 重 prepare 丢位置（`detectStall` 12/15s + 4003/1004 解码降级）；`media.metrics` 证据摘要（codec 反复释放、`latency.max≈30s`、logcat 静默 0 条 BiliTV）；`resolveRestoreSeekMs` 边界与统一 invalidate；reviewer-13 REJECT → reviewer-14 APPROVE；用户复测待定 |
| 电视部署 round-010 | `evidence/tv-deploy-round010.md` | `945872d6…`，7,709,582 B，19:19:00，commit `d395c2a` |
| 电视部署 round-011 | `evidence/tv-deploy-round011.md` | `bdc2f7ea…`，7,715,142 B，20:16:34，commit `96b2793`（保位修复随此包入电视） |
| 对齐状态权威表 | `docs/alignment/RESOLUTION.md` | TRI 34 项最终状态 + reviewer-4 额外缺口 + 审查闭环（`BACKLOG.md` / `triage.jsonl` 为初始快照） |
| 对齐调查 | `docs/alignment/INVESTIGATION-TRI-05-07.md`、`INVESTIGATION-TRI-20-33.md` | TRI-05~15/29/30/33 与 needs_verify 类官方一手取证 |
| 验收报告 | `FINAL_ACCEPTANCE_REPORT_ALIGNMENT.md` | 对齐阶段目标 / 轮次汇总 / 缺陷与诊断 / 审查 / 电视部署 / 剩余阻塞 / 证据索引（2026-12-22 晚增补 §11 round-012~014） |
| Phase 2/3 待办 | `docs/alignment/PHASE2_BACKLOG.md` | 个人中心 Phase 2/3 与其它未实现目标任务清单（优先级 / 前置条件） |

## 7. 登录三模式 + 个人中心 Phase 1 证据索引（round-012 ~ round-014）

2026-12-22 晚，commit `647040c`（父 `7bb7d29`）：官方登录三模式对齐
（TRI-25 已实现，含未证实/降级项，见 `docs/alignment/RESOLUTION.md` §1）+
个人中心页重建 Phase 1（独立 `MineActivity`，见 RESOLUTION §1.1）+ E2E 工具
扩至 **19 步**（step18 登录三模式；step04 MineActivity 锚点、step10/11 直启
LiveSquare、step15/16 经 MineActivity→关于→用户协议、step12 playing 单帧瞬态
补拍；selftest 412/412、pngstat 12/12；设备 redroid14 / `emulator-5556`）。
各轮布局与 §2 相同；数字以 `summary.json` 为最终依据。

| 轮次 | 日期 | 步骤 P/F/U | 断言 P/F/U | exit | APK sha256（前缀） | 单测 | 关键证据 |
|---|---|---|---|---|---|---|---|
| round-012 | 2026-12-22 | 13/2/4 | 93/4/4 | 1 | `86bdc108…`（7,748,917 B） | 738/0/0/0 | 19 步首跑：step04 FAIL（`EMU-04-mine-anchor-*` ×3，顶部 dump 锚点）、step12 FAIL（`EMU-12-playback-screens` 首帧 uniform，诊断为 redroid screencap 瞬态灰帧，非 app 回退）、step15/16 UNVERIFIED（「子 TextView 吞点击」）；step18 登录三模式 PASS |
| round-013 | 2026-12-22 | **17/0/2** | **104/0/2** | **0** | **`2e44112d…`**（7,749,210 B） | **741/0/0/0** | round-012 全部 FAIL/NEW_DEFECT 消除：step04 滚动后锚点 PASS、step12 补拍两帧 PASS、step15/16 经 MineActivity 导航 PASS；selftest 409/409 |
| round-014 | 2026-12-22 | **17/0/2** | **104/0/2** | **0** | **`2e44112d…`**（7,749,210 B） | **741/0/0/0** | **最终验收轮**：与 round-013 完全一致；工具安全整改后 selftest **412/412**；`defects.json=[]`；UNVERIFIED 2 均为数据态（step03 气泡、step07「猜你想搜」） |

### 7.1 诊断与部署指针（本批）

| 证据 | 位置 | 内容 |
|---|---|---|
| 登录三模式审查 | vectr #（reviewer-18/20/21 REJECT → reviewer-22 APPROVE） | `LoginActivity` 三模式、`PassportCrypto` / `TvPassportHttp` / `TvSmsClient` / `TvAccountClient`；未证实：native `signQuery` 细节、deviceDid 近似、`top_speed`/`teenager_mode` 降级 `"0"` |
| 个人中心 Phase 1 | vectr #1412/#1416/#1418/#1420/#1421（reviewer-19 规格、reviewer-23/24 REJECT → reviewer-25 APPROVE） | 旧覆盖页错配发现与 `MineActivity` 重建；`MinePageLogic` fallback 10 项；Phase 2/3 no-op 清单见 `docs/alignment/PHASE2_BACKLOG.md` |
| Mine 点击修复 | vectr #1430（debugger-mine-nav）/ reviewer-27 APPROVE | 「子 TextView 吞点击」实证与修复；step15/16 导航打通 |
| E2E 工具整改 | reviewer-26/28 REJECT → reviewer-29 APPROVE | step04 滚动后锚点、step12 playing 单帧补拍、step15/16 焦点校验、step18 判据；selftest 409→412 |
| 电视部署 round-014 | `evidence/tv-deploy-round014.md`（commit `7b0355d`） | **BLOCKED**：2026-12-22 23:08–23:10 隧道正常但电视 `192.168.15.127:5555` adb offline，未安装、未发 POWER；电视当前仍为 round-011 APK `bdc2f7ea…` |
| 对齐权威表 / 待办 | `docs/alignment/RESOLUTION.md`、`docs/alignment/PHASE2_BACKLOG.md` | TRI-25 已实现 + §1.1 个人中心 Phase 1 + §2/§3/§4 更新；Phase 2/3 任务清单 |

## 8. Phase 2 首批 + round-015 证据索引（2026-12-23）

2026-12-23，commit `a8b5fb7`（父 `ae77171`）：Phase 2 首批——WebView/H5
宿主与 `H5Url`（code 7 权限信息、code 15 项目指引、privilege/capital 门控）、
NetDiagnosis（code 5）、HelpFeedback（code 11，部分）、code 12 uri 门控、
tv_assistant（code 16）过滤，`isImplementedCode={4,5,7,11,12,15}`；审查
reviewer-33 / 36 / 38 APPROVE。round-015 为模拟器验证轮（19 步，与
round-014 同口径）；数字以 `rounds/round-015/summary.json` 为最终依据。

| 轮次 | 日期 | 步骤 P/F/U | 断言 P/F/U | exit | APK sha256（前缀） | 单测 | 关键证据 |
|---|---|---|---|---|---|---|---|
| round-015 | 2026-12-23 | **17/0/2** | **104/0/2** | **0** | **`dde75393…`**（7,785,557 B） | **818/0/0/0** | `REPORT.md`（与 round-014 判定完全一致，无回归；selftest **412/412** + pngstat 12/12）；`evidence/phase2-supplement.md` + `phase2-dumps/` + `phase2-shots/`（Phase 2 补充实测 code 5/11/7/15，四项无崩溃） |

### 8.1 补充实测与部署指针（本批）

| 证据 | 位置 | 内容 |
|---|---|---|
| Phase 2 补充实测 | `rounds/round-015/evidence/phase2-supplement.md` | code 5 网络诊断四段「正常」→「网络一切正常哦~」；code 11 帮助与反馈 7 tabs、首 tab 安全占位「意见反馈入口尚未接入，敬请期待」；code 7 → `ScrollableWebViewActivity` 加载权限说明页（截图视觉核对）；code 15 → `WebViewActivity` 加载投屏指引；实际文案 code7=「权限信息」、code15=「项目指引」；四项前后 crash 核查无目标包命中 |
| 补充实测 dump | `rounds/round-015/evidence/phase2-dumps/` | `p2-{5,11,7,15}-*.xml`（含 `p2-5-网络诊断-late.xml` 四段全正常）、`p2-find-*.xml`、`p2-final-main.xml` |
| 补充实测截图 | `rounds/round-015/evidence/phase2-shots/` | `p2-{5,11,7,15}-*.png` + `p2-final-main.png`（code 7/15 WebView 加载视觉核对） |
| Phase 2 首批审查 | vectr（reviewer-33 / 36 / 38 APPROVE） | WebView APPROVE；NetDiag reviewer-34 REJECT → 整改 → reviewer-36 APPROVE；HelpFeedback reviewer-35 REJECT → 整改 → reviewer-37 REJECT → 整改 → reviewer-38 APPROVE；单测 `NetDiagnosisTest` 34 / `HelpFeedbackTest` 22 / `MinePageTest` 36 |
| 电视部署 round-014 重试 | `evidence/tv-deploy-round014.md` §7 | 2026-12-22 23:20–23:22：隧道正常，两轮各等待 45s 仍 `offline`，结论仍 **BLOCKED**、未安装；原 §1–§6 保留不变 |
| 电视部署 round-015 | `evidence/tv-deploy-round015.md` | **BLOCKED**：2026-12-23 00:33–00:34 两轮 `tvconnect.sh` 均因跳板机 `weather` ssh 超时 / `tailscale` offline（last seen 1h ago）未建隧道，未安装、未发 POWER；电视当前仍为 round-011 APK `bdc2f7ea…` |
| 对齐权威表 / 待办 | `docs/alignment/RESOLUTION.md` §1.2、`docs/alignment/PHASE2_BACKLOG.md` §7 | Phase 2 首批清单与审查 / 单测 / round-015 验证状态；剩余：设置 / 隐私 / 通知 / 模式 / 升级、player_lab / 检测完整页、FEEDBACK/KEFU、资产 coupon/H5 需 `access_key`、watch_later/hot/his_favo_guide、switch_account |

## 9. Phase 2b + round-016/017 证据索引（2026-12-23）

2026-12-23，commit `16f0abf`（父 `31ed8e6`）：播放器 903 问题反馈
（TRI-18 解锁，直播 46 更多 901→903、VOD/PGC 更多行序 906→902→903→908→911，
暂停 + `startActivityForResult(HelpFeedbackActivity, 0x3040)` 打开官方 `/faq` 页）
与通知中心 `NotificationCenterActivity`（code 14，双 Tab，`isImplementedCode`
更新为 `{4,5,7,11,12,14,15}`）；审查 reviewer-39/41 → fix2 → reviewer-43、
reviewer-40/42 → fix2 → reviewer-44 APPROVE。数字以各轮 `summary.json` 为
最终依据。`docs/e2e/evidence/tv-deploy-round017.md` 已生成（2026-12-23 01:45–01:46，**BLOCKED**：跳板机 `weather` 离线，未安装），本文只读引用、未修改。

| 轮次 | 日期 | 步骤 P/F/U | 断言 P/F/U | exit | APK sha256（前缀） | 单测 | 关键证据 |
|---|---|---|---|---|---|---|---|
| round-016 | 2026-12-23 | 16/1/2 | 103/1/2 | 1 | `bf3ba760…`（7,801,235 B） | 843/0/0/0 | **无完整 REPORT.md**（成员中断留档）；`summary.json` / `defects.json`（1 个 environment NEW_DEFECT `EMU-00-network-reachability`）/ `summary.tsv` / `asserts/` / `dumps/` / `logs/` / `results.jsonl` / `run.log`；`evidence/phase2b-supplement.md` + `-retry.md` + `-retry2.md` + `phase2b-dumps/` + `phase2b-shots/`（通知中心网格滚动确认 fallback 无 code 14、903 预览未确认中止） |
| round-017 | 2026-12-23 | **17/0/2** | **104/0/2** | **0** | **`bf3ba760…`**（7,801,235 B，`bf3ba76082249000c64432e1d6ea992e9f995fd3d9487a6585d329558228032a`） | **843/0/0/0**（60 个 XML） | `REPORT.md`；`defects.json=[]`；step00 `network_reachability` 恢复 PASS；`evidence/phase2b-supplement.md` + `phase2b-dumps/` + `phase2b-shots/`（通知中心直启两 Tab、903 第 3 次尝试到达 `HelpFeedbackActivity`）；`evidence/build-and-tests.txt`（selftest 412/412 + 12/12、单测、APK sha256） |

### 9.1 补充实测与审查指针（本批）

| 证据 | 位置 | 内容 |
|---|---|---|
| round-017 补充实测 | `rounds/round-017/evidence/phase2b-supplement.md` | a) 通知中心直启：系统通知 3 条真实数据 / 预约提醒空态「暂无通知」（Mine 网格未进入因官方 fallback `[0,8,11,1,4,5,6,7,12,15]` 不含 14）；b) 903 经 VOD 设置面板 → 更多 → 问题反馈第 3 次尝试成功到达 `HelpFeedbackActivity`（按键导航不稳如实记录）；c) BACK 回 PlayerActivity 后冷启动回 MainActivity；崩溃核查目标包 0 |
| round-017 补充 dump/截图 | `rounds/round-017/evidence/phase2b-dumps/`、`phase2b-shots/` | `a-notification-*.xml` / `a-notification-*.png`；`b-*.xml`（第 1 次）、`b2-menu-*.xml`（失稳中止）、`b3-*.xml` / `b3-*.png`（成功到达 903） |
| round-016 留档补充 | `rounds/round-016/evidence/phase2b-supplement*.md`、`phase2b-dumps/`、`phase2b-shots/` | Mine 网格滚动 6 次确认无「通知中心」；903 预览起播未确认后中止（无盲按）；部分补充，未完成 |
| Phase 2b 审查 | reviewer-39/41 → fix2 → reviewer-43（play 903）；reviewer-40/42 → fix2 → reviewer-44（通知） | 903 启动异常与通知 code 小数整改后 APPROVE；单测 818 → 843（+25） |
| 对齐权威表 / 待办 | `docs/alignment/RESOLUTION.md` §1.3、`docs/alignment/PHASE2_BACKLOG.md` §7.1 | TRI-18 已实现、code 14 完成（含 fallback 不显示说明）；剩余：设置 / 隐私 / 模式 / 升级、player_lab / 检测完整页、FEEDBACK/KEFU、资产 coupon/H5 需 `access_key`、watch_later/hot/his_favo_guide、switch_account |
| 电视部署 round-017 | `evidence/tv-deploy-round017.md` | **BLOCKED**：2026-12-23 01:45–01:46 两轮 `tvconnect.sh` 均因跳板机 `weather` ssh 超时 / `tailscale` offline（last seen 2h ago）未建隧道，未安装、未发 POWER；电视当前仍为 round-011 APK `bdc2f7ea…` |

## 10. Round 5 + round-018 证据索引（2026-12-23）

2026-12-23，commit `df8e86e`（父 `8842274`）：官方 fallback 文案修正
（code 4 关于我们 / 6 播放实验室 / 7 协议&隐私保护 / 8 模式切换 / 12
播放检测 / 15 扫码投屏 / 16 TV 助手）与版本升级 code 1（`tv_prompt`
副文案 + `GET /x/tv/upgradeV2` + `UpgradeActivity` 弹窗下载安装，
`isImplementedCode={1,4,5,7,11,12,14,15}`，有意简化与延后项见
`docs/alignment/RESOLUTION.md` §1.4）；E2E 工具扩至 21 步
（step19 `mine-phase2-pages`、step20 `notification-center-direct`）。
审查：文案 reviewer-49 复核；版本升级 reviewer-49 REJECT → fix →
reviewer-51 APPROVE；step19/20 reviewer-48 REJECT → 整改 →
reviewer-50 APPROVE。数字以 `rounds/round-018/summary.json` 为最终依据。
`docs/e2e/evidence/tv-deploy-round018.md` 已由另一成员生成（2026-12-23
02:47–02:48，**BLOCKED**：跳板机 `weather` 离线，未安装），本文只读引用、
未修改；电视当前仍为 round-011 APK。

| 轮次 | 日期 | 步骤 P/F/U | 断言 P/F/U | exit | APK sha256（前缀） | 单测 | 关键证据 |
|---|---|---|---|---|---|---|---|
| round-018 | 2026-12-23 | **19/0/2** | **120/0/2** | **0** | **`c837af07…`**（7,818,048 B，`c837af07195cc2c09f8367f11c8955d25eb45eeb6eee1844dfcf8d0be29c274c`） | **862/0/0/0**（62 个 XML） | `REPORT.md`（02:32–02:41，546s）；`defects.json=[]`；step19 PASS（P10）/ step20 PASS（P6）首次自动化；`evidence/build-and-tests.txt`（selftest 429/429 + 12/12）；`evidence/upgrade-supplement.md` + `upgrade-dumps/` + `upgrade-shots/` + `upgrade-logcat.txt` |

### 10.1 step19/20 与升级补充实测指针（本批）

| 证据 | 位置 | 内容 |
|---|---|---|
| step19 断言 | `rounds/round-018/asserts/19-mine-phase2-pages.asserts.tsv` | 气泡 → Mine：网络诊断 `NetDiagnosisActivity` + 终态结果轮询（≤60s）、帮助与反馈标题 + ≥1 Tab（有界轮询 10s）、协议&隐私保护 → `ScrollableWebViewActivity`、扫码投屏 → `WebViewActivity`；P10/F0/U0 |
| step20 断言 | `rounds/round-018/asserts/20-notification-center-direct.asserts.tsv` | 直启 `NotificationCenterActivity`：标题 + 双 Tab、列表容器、焦点门控 DPAD_RIGHT 切「预约提醒」；P6/F0/U0 |
| 升级补充实测 | `rounds/round-018/evidence/upgrade-supplement.md` | 02:42→02:44：Mine「版本升级」行在场；无 server `version` 数据时 `tv_prompt` GONE（三次 dump 均无节点，未臆造副文案）；tap → `GET upgradeV2` 返回空 → 日志「接口数据为空」→ 前台仍 `MineActivity`、无 `UpgradeActivity`、无崩溃；Toast 未捕获如实记录；未下载 / 安装 |
| 升级补充 dump/截图 | `rounds/round-018/evidence/upgrade-dumps/`、`upgrade-shots/`、`upgrade-logcat.txt` | `upgrade-mine-{0,1,2,3}.xml` / `.png`（grid 行序与文案核对）、`upgrade-after-tap.xml`、`upgrade-{before,after}-tap.png`、脱敏 logcat 摘录 |
| 对齐权威表 / 待办 | `docs/alignment/RESOLUTION.md` §1.4、`docs/alignment/PHASE2_BACKLOG.md` §7.2 | Round 5 清单、审查 / 单测 / round-018 验证状态；剩余：设置 / 隐私 / 模式 / player_lab / 检测完整页、FEEDBACK/KEFU、资产 coupon/H5 需 `access_key`、watch_later/hot/his_favo_guide、switch_account；版本升级延后项（品牌旁路 / 自动检查 / `patch` / `is_push` / `is_gray` / `policy`） |

## 11. Round 6 + round-019/020 证据索引（2026-12-23）

2026-12-23，commit `f795500`（父 `be0bd92`）：设置页 `SettingActivity`
（code 0 / 13，`isImplementedCode={0,1,4,5,7,11,12,13,14,15}`）与 Mine
未登录态统一登录谓词。审查：Setting reviewer-53 REJECT → fix →
reviewer-54 APPROVE；Mine reviewer-55 REJECT → fix → reviewer-56
APPROVE。数字以各轮 `summary.json` 为最终依据。
`docs/e2e/evidence/tv-deploy-round020.md` 已由另一成员生成（2026-12-23
03:41，**BLOCKED**：跳板机 `weather` 离线，未安装），本文只读引用、
未修改；电视当前仍为 round-011 APK。

| 轮次 | 日期 | 步骤 P/F/U | 断言 P/F/U | exit | APK sha256（前缀） | 单测 | 关键证据 |
|---|---|---|---|---|---|---|---|
| round-019 | 2026-12-23 | **19/0/2** | **120/0/2** | **0** | **`b8cbebf9…`**（7,846,816 B，`b8cbebf9cca40c72ed13f3a04c4bcca7e009fc05d3bd3c895425314adb163413`） | **885/0/0/0**（63 个 XML） | `REPORT.md`（03:13–03:22，547s）；`defects.json=[]`；`evidence/setting-supplement.md` + `setting-supplement-dumps/` + `setting-supplement-shots/`（四 tab 实测）；`evidence/build-and-tests.txt`（selftest 429/429 + 12/12） |
| round-020 | 2026-12-23 | **19/0/2** | **120/0/2** | **0** | **`1e526fc7…`**（7,847,065 B，`1e526fc70ea0a39ca1c78ab2a58a6b5fee48b6f675384da713306e4772f01e33`） | **887/0/0/0**（63 个 XML） | **最终验收**：`REPORT.md`（03:27–03:36，539s）；`defects.json=[]`；`evidence/smoke-supplement.md` + `smoke-supplement-dumps/` + `smoke-supplement-shots/`（轻量补充核验）；`evidence/build-and-tests.txt`（selftest 429/429 + 12/12） |

### 11.1 Setting 补充实测与审查指针（本批）

| 证据 | 位置 | 内容 |
|---|---|---|
| round-019 Setting 补充实测 | `rounds/round-019/evidence/setting-supplement.md` | Mine tap「设置」→ `SettingActivity` 左栏四 tab（播放设置 / 隐私设置 / 高级设置 / 分区管理）；播放设置清晰度 720P 高清 selected、在线人数显示开启只读；隐私设置加载成功（同步历史记录 / 展示收藏记录均开启，无加载中 / 空 / 错误态）；高级设置个性化推荐开启 + 服务端 `global_config` 说明文字，点关闭弹出确认框（「保持现状」/「关闭」）选「保持现状」未改持久化；分区管理 → `RegionManageActivity` → BACK 返回；已登录 `switch_account` tap no-op；崩溃核查目标包 0 |
| round-020 轻量补充核验 | `rounds/round-020/evidence/smoke-supplement.md` | Mine →「设置」直进 `SettingActivity` 四 tab 齐备；隐私设置等 3s 列表已加载（2 项）；BACK 回 Mine；已登录 `switch_account` tap 仍 no-op；无崩溃。完整四 tab 实测引用 round-019 |
| Round 6 审查 | reviewer-53 → fix → reviewer-54（Setting）；reviewer-55 → fix → reviewer-56（Mine 未登录态）；reviewer-52 调查 | Setting 提交体形状 / pane 重入缓存 / tab3 初始 / guest 脱敏整改后 APPROVE；`AuthSession.isLogin()` 生产恒 false 误判整改后 APPROVE；type=41 官方存在且 app 一致无需改、营销气泡 `MineActivity` 代理 P3 保持 |
| 对齐权威表 / 待办 | `docs/alignment/RESOLUTION.md` §1.5、`docs/alignment/PHASE2_BACKLOG.md` §7.3 | Round 6 清单、审查 / 单测 / round-019/020 验证状态；剩余：mode（code 8）、`player_lab`（code 6）、`player_check` 完整页、HelpFeedback type1/3（FEEDBACK / KEFU）提交端点、myinfo / combine 实测、vip / coupon、已登录 `switch_account` 账号管理页、watch_later / hot 点击、`his_favo_guide_model`；设置页未实现子项（播放其余行、隐私 `home_switch` / 注销账号） |
| TV 部署 round-020 | `evidence/tv-deploy-round020.md` | **BLOCKED**：2026-12-23 03:41 跳板机 `weather` ssh 超时 / `tailscale` offline（last seen 4h ago）未建隧道，未安装、未发 POWER；电视当前仍为 round-011 APK `bdc2f7ea…` |

## 12. Round 7 + round-021/022 证据索引（2026-12-23）

2026-12-23，commit `97b70e8`（父 `ede5b45`）：播放实验室
`PlayerLabActivity`（code 6，仅本地项：倍速 / 4K 三 chip 自动-开启-关闭
写 `lab_speed` / `lab_4k` / `lab_interaction` prefs、reset `{-1,-1,0}`、
BACK 脏检查对话框、原地更新保持焦点；`isImplementedCode` 更新为
`{0,1,4,5,6,7,11,12,13,14,15}`；远程 `GET /x/tv/setting/player` 追加项
与 TopSpeed 版本切换延后）与 E2E 工具扩至 22 步（step21 `setting-pages`）。
审查：PlayerLab reviewer-57 规格 → reviewer-59 REJECT → fix → reviewer-61
REJECT → fix2 → reviewer-62 APPROVE；step21 reviewer-58 REJECT →
worker-harness-014-fix → reviewer-60 APPROVE。数字以各轮 `summary.json`
为最终依据。`docs/e2e/evidence/tv-deploy-round022.md` 已由另一成员生成
（2026-12-23 04:42，**BLOCKED**：跳板机 `weather` 离线，未安装），本文
只读引用、未修改；round-021 无 TV 部署记录；电视当前仍为 round-011 APK。

| 轮次 | 日期 | 步骤 P/F/U | 断言 P/F/U | exit | APK sha256（前缀） | 单测 | 关键证据 |
|---|---|---|---|---|---|---|---|
| round-021 | 2026-12-23 | **20/0/2** | **130/0/2** | **0** | **`64a6abb6…`**（7,857,671 B，`64a6abb64df86444085e98819cd6cc995157a686ce643ee2a53d85820cf8d634`） | **907/0/0/0**（64 个 XML） | `REPORT.md`（04:14–04:23）；`defects.json=[]`；step21 `setting-pages` PASS（P10）；`evidence/build-and-tests.txt`（selftest 443/443 + 12/12）；`evidence/playerlab-supplement.md` + `playerlab-dumps/` + `playerlab-shots/`（PlayerLab 补充实测全通过） |
| round-022 | 2026-12-23 | **20/0/2** | **130/0/2** | **0** | **`b03c16ee…`**（7,857,742 B，`b03c16ee18af2bea884ec5d5bd794af01d25671763b211760dfea059434dc885`） | **907/0/0/0**（64 个 XML） | **最终验收**（04:28–04:38，含 PlayerLab 最后一次小修）；`defects.json=[]`；`evidence/build-and-tests.txt`（selftest 443/443 + 12/12）；`evidence/smoke-supplement.md` + `playerlab-dumps/`（轻量 smoke：标题 / 行齐备、prefs 未变、BACK 无对话框→Main） |

### 12.1 step21 与 PlayerLab 补充实测指针（本批）

| 证据 | 位置 | 内容 |
|---|---|---|
| step21 断言 | `rounds/round-021/asserts/21-setting-pages.asserts.tsv`（round-022 同名文件一致） | Mine→设置→`SettingActivity`：四 tab 齐备、播放默认两行 AND（清晰度 + 在线人数显示）、隐私终态（list / retry / empty / 超时）、高级「个性化推荐」关闭确认框（仅当原开启→tap 关闭→对话框断言→tap 保持现状，屏内门控 + 对话框消失 + 仍开启）、分区→`RegionManageActivity`→BACK；P10/F0/U0 |
| round-021 PlayerLab 补充实测 | `rounds/round-021/evidence/playerlab-supplement.md` | Mine tap「播放实验室」→标题「播放实验室」/ 倍速 / 4K 自动→tap 倍速「开启」（prefs `lab_speed=1`）→BACK 弹「提示」对话框（确定 / 重新设置）→「重新设置」仅关框保留开启→「恢复默认配置」回自动→BACK 直接回 Mine 无对话框；prefs 回到 `-1` / `-1` / `0`；dump `playerlab-dumps/`（01–08）、截图 `playerlab-shots/`（03–08） |
| round-022 轻量 smoke | `rounds/round-022/evidence/smoke-supplement.md` | Mine→播放实验室→标题 / 行齐备、prefs 进入前后未变（`-1` / `-1` / `0`）→BACK 直接回 `MineActivity`（无 AlertDialog）→`MainActivity`；dump `playerlab-dumps/`（01–04）；复核 round-021 最终小修（删残留 `notifyDataSetChanged` 分支与空 rows 回退） |
| Round 7 审查 | reviewer-57 规格 → reviewer-59 → fix → reviewer-61 → fix2 → reviewer-62（PlayerLab）；reviewer-58 → worker-harness-014-fix → reviewer-60（step21） | 焦点丢失 / 残留 else 整改后 APPROVE；负例 dump 队列错位整改后 APPROVE；单测 887 → 907（+20） |
| 对齐权威表 / 待办 | `docs/alignment/RESOLUTION.md` §1.6、`docs/alignment/PHASE2_BACKLOG.md` §7.4 | Round 7 清单、审查 / 单测 / round-021/022 验证状态；剩余：mode（code 8）、`player_check` 完整页、HelpFeedback type1/3、myinfo / combine 实测、vip / coupon、已登录 `switch_account` 账号管理（不建议实现）、watch_later 极简页 / hot 点击（未证实不派）、`his_favo_guide_model`、播放实验室远程 / TopSpeed 延后项 |
| TV 部署 round-022 | `evidence/tv-deploy-round022.md` | **BLOCKED**：2026-12-23 04:42 跳板机 `weather` ssh 超时 / `tailscale` offline（last seen 5h ago）未建隧道，未安装、未发 POWER；电视当前仍为 round-011 APK `bdc2f7ea…`（round-021 无部署记录） |

## 13. Round 8 + round-023/024/025 证据索引（2026-12-23）

2026-12-23，commit `a737a86`（父 `9cea277`）：稍后再看
`WatchLaterActivity`（`WatchLaterLogic` `/x/tv/to_views` 分页 ps=100、
4 列网格、触底分页防重入、点击 `EXTRA_AID` 或 Toast；Mine 统一谓词
未登录 → `LoginActivity`、已登录 → `WatchLaterActivity`；容器可见性
依赖 `access_key` 数据）与 HelpFeedback type1/3 展示版（无提交；6 分类
+ `short_feedback_docs` 首条匹配 `HtmlCompat` 渲染 + 双 QR；type3
标题 → QR → 设备信息 →「扫码反馈问题」+ `feed_link`）及 E2E 工具扩至
23 步（step22 `player-lab-page`）。审查：WatchLater reviewer-66
APPROVE；HelpFeedback reviewer-67 APPROVE → fix → reviewer-68
APPROVE → round-024 零宽实测 → fix2 → reviewer-69 APPROVE；step22
reviewer-64 REJECT → worker-harness-015-fix → reviewer-65 APPROVE；
reviewer-57/63：change_mode 不实现待 `access_key`、AccountManager 不
建议、container_hot 未证实不派。数字以各轮 `summary.json` 为最终依据。
`docs/e2e/evidence/tv-deploy-round025.md` 由另一成员尝试生成（可能刚
生成），本文只读引用、未修改；round-023 / round-024 无 TV 部署记录；
电视当前仍为 round-011 APK。

| 轮次 | 日期 | 步骤 P/F/U | 断言 P/F/U | exit | APK sha256（前缀） | 单测 | 关键证据 |
|---|---|---|---|---|---|---|---|
| round-023 | 2026-12-23 | **21/0/2** | **140/0/2** | **0** | **`4a78a378…`**（7,874,455 B，`4a78a378a2b08a9043da23ade72c822ff241d76acff96eaf829e7b29b1a76ce6`） | **936/0/0/0**（65 个 XML） | `REPORT.md`（05:16–05:26）；`defects.json=[]`；step22 `player-lab-page` PASS（P10）；`evidence/build-and-tests.txt`（selftest 459/459 + 12/12）；`evidence/phase2c-supplement.md` + `phase2c-dumps/`（WatchLater 直启 cards=2、Mine 容器无 access_key 隐藏、type1 崩溃 + 冷启 Prefs 崩溃） |
| round-024 | 2026-12-23 | **21/0/2** | **140/0/2** | **0** | **`fdf2d6d9…`**（7,873,695 B，`fdf2d6d97ade5cd97b6647e09362efab3701d5c8e83f32a8a05439584a8e45bc`） | **940/0/0/0**（65 个 XML） | `REPORT.md`（05:38–05:48）；`defects.json=[]`；`evidence/build-and-tests.txt`（selftest 459/459 + 12/12）；`evidence/phase2c-recheck.md` + `phase2c-dumps/`（崩溃已修、type1 零宽 / HTML 直显残留、WatchLater cards=0）；`evidence/type1-fix-verify.md` + `type1-fix-dumps/`（fix2：6 分类 378/379 px、切换 doc 更新、HTML 正常、941/941） |
| round-025 | 2026-12-23 | **21/0/2** | **140/0/2** | **0** | **`e0b6a337…`**（7,873,586 B，`e0b6a33739152cad3f0ae158496dfcc7964ff5a251981c101368d349ce5c1a77`） | **941/0/0/0**（65 个 XML） | **最终验收**（06:02–06:12）；`defects.json=[]`；`evidence/build-and-tests.txt`（selftest 459/459 + 12/12）；`evidence/type1-recheck.md` + `type1-dumps/` + `type1-screenshots/`（6 分类非零宽、切换「音画不同步」doc 更新、HTML 正常、冷启 COLD、dropbox 2→2） |

### 13.1 phase2c-supplement / phase2c-recheck / type1-fix-verify / type1-recheck 指针（本批）

| 证据 | 位置 | 内容 |
|---|---|---|
| round-023 补充实测 | `rounds/round-023/evidence/phase2c-supplement.md` | Mine 容器无 `access_key` 不渲染（`TvAuthStore` 仅 `tv_local_id` 键）、WatchLater 直启 `cards=2` 正常；type1 `GridLayout.spec(-1)` 渲染崩溃（自动选中兜底加载失败、手动点选进程崩溃）、冷态直启 `Prefs.init` 崩溃；type3 展示 PASS（设备信息 + QR） |
| round-024 补充复测 | `rounds/round-024/evidence/phase2c-recheck.md` | 崩溃已修（手动 tap 不再 FATAL）、冷态直启 PASS、type3 PASS；type1 6 分类零宽（`6→6` / `18→18`）不可切换、doc HTML 直显残留；WatchLater 直启 `cards=0` 空列表（数据态） |
| type1 fix2 验证 | `rounds/round-024/evidence/type1-fix-verify.md` | 根因（GridLayout 列权重 + `setText(raw)`）与修复（2 行 × 3 列 `LinearLayout` weight + `HtmlCompat.fromHtml`）；冷启 6 分类非零宽（378/379 px）、tap「音画不同步」doc 刷新、HTML 正常、941/941、无新增崩溃 |
| round-025 type1 复核 | `rounds/round-025/evidence/type1-recheck.md` | 冷启 COLD + 6 分类非零宽（378/379 px）、tap「音画不同步」选中态与 doc 更新、HTML 正常、dropbox 2→2 无新增崩溃；零宽 / 不可切换残留缺陷确认已消除 |
| step22 断言 | `rounds/round-023/asserts/22-player-lab-page.asserts.tsv`（round-024/025 同名文件一致） | ensure_home → Mine → 播放实验室 → rows → reset → 倍速「开启」tap → BACK 脏对话框 →「重新设置」→ 对话框消失 → reset → BACK 回 Mine；屏内门控 / 无盲 CENTER / 不点确定；P10/F0/U0 |
| Round 8 审查 | reviewer-66（WatchLater）；reviewer-67 → fix → reviewer-68 → fix2 → reviewer-69（HelpFeedback）；reviewer-64 → worker-harness-015-fix → reviewer-65（step22）；reviewer-57/63 调查 | WatchLater / HelpFeedback 展示版 / step22 整改后 APPROVE；change_mode 不实现待 `access_key`、AccountManager 不建议、HelpFeedback 无提交、container_hot 未证实不派；单测 907 → 936 → 940 → 941 |
| 对齐权威表 / 待办 | `docs/alignment/RESOLUTION.md` §1.7、`docs/alignment/PHASE2_BACKLOG.md` §7.5 | Round 8 清单、审查 / 单测 / round-023~025 验证状态；剩余：change_mode（待 `access_key`）、WatchLater 容器可见性（待 `access_key` 数据）、help 提交（不可做）、AccountManager（不建议）、vip / coupon、myinfo / combine、`his_favo_guide_model`、`container_hot`（未证实不派）、播放器检测完整页（code 12 仅 uri 门控） |
| TV 部署 round-025 | `evidence/tv-deploy-round025.md` | 由另一成员尝试生成（可能刚生成），**只读引用、未修改**；round-022 亦 BLOCKED，电视当前仍为 round-011 APK `bdc2f7ea…`（round-023 / round-024 无部署记录） |

## 14. Round 9 + round-026 证据索引（2026-12-23）

2026-12-23，commit `13f161c`（父 `db2f94b`）：仅 E2E 工具改动
（`tools/emulator-e2e/run_round.py` 新增 step23 `watch-later-page` /
step24 `help-feedback-panels`），app 代码 / 单测未改；reviewer-70
TRI 阻塞项复查（vectr #1581）：type 常量十六进制纠正、TRI-06
举报（47）已实现、其余阻塞项共同根因（web playurl 无
`AutoPlayCard`/`clip`）与下一步 P1 TV playurl 探针。审查：step23/24
reviewer-71 REJECT → worker-harness-016-fix → reviewer-72 APPROVE。
数字以 `summary.json` 为最终依据。`docs/e2e/evidence/tv-deploy-round026.md`
已由另一成员生成（2026-12-23 06:54，**BLOCKED**：跳板机 `weather`
离线，未安装），本文只读引用、未修改；电视当前仍为 round-011 APK。

| 轮次 | 日期 | 步骤 P/F/U | 断言 P/F/U | exit | APK sha256（前缀） | 单测 | 关键证据 |
|---|---|---|---|---|---|---|---|
| round-026 | 2026-12-23 | **23/0/2** | **150/0/2** | **0** | **`91dbb202…`**（7,873,593 B，`91dbb202515cd4a7dcec41af7e1932624e750136131ed0de6f438fd5b1766ddc`） | **941/0/0/0**（65 个 XML） | `REPORT.md`（06:39–06:50，649s）；`defects.json=[]`；step23 `watch-later-page` PASS（P4/F0/U0，kind=list）；step24 `help-feedback-panels` PASS（P6/F0/U0）；`evidence/build-and-tests.txt`（selftest 480/480 + 12/12）；APK 与 round-025 差异仅 `META-INF/version-control-info.textproto` git revision（`9cea277` → `db2f94b`），dex / 资源不变；dropbox 2→2 |

### 14.1 step23/24 与 Round 9 审查指针（本批）

| 证据 | 位置 | 内容 |
|---|---|---|
| step23 断言 | `rounds/round-026/asserts/23-watch-later-page.asserts.tsv` | 直启 `WatchLaterActivity`：`watchlater_open` 前台 + `watch_later_title`「稍后再看」、`watchlater_state` 终态 kind=list（`card_root` + `tv_title`）、`watchlater_back` BACK ≤3s 回 `MainActivity`、`no_new_crash`（2→2）；P4/F0/U0 |
| step24 断言 | `rounds/round-026/asserts/24-help-feedback-panels.asserts.tsv` | Mine → `HelpFeedbackActivity`：tabs 有界轮询命中 `help_tab_title`、type1 6 分类全在场且宽 > 0 + doc 异步轮询（占位 → 真实）、切「音画不同步」doc 变化、type3「扫码反馈问题」+ `help_kefu_qr` + 设备信息 4 行（swipe 上滚 1 次后屏内可见）、`no_new_crash`（2→2）；P6/F0/U0 |
| Round 9 审查 | reviewer-71 → worker-harness-016-fix → reviewer-72（step23/24）；reviewer-70（TRI 复查，vectr #1581） | reviewer-71 REJECT：type3 无滚动假 FAIL、type1 doc 异步假 PASS、`_kefu_missing` 无屏内判据；整改后 APPROVE；reviewer-70：TRI-06 已实现、其余阻塞项最新链路与共同根因（web playurl 无 `AutoPlayCard`/`clip`） |
| 对齐权威表 / 待办 | `docs/alignment/RESOLUTION.md` §1.8、`docs/alignment/PHASE2_BACKLOG.md` §7.6 | Round 9 清单、审查 / 单测 / round-026 验证状态；剩余：TRI-05/09/10/11/12/14/15/16 阻塞（P1 TV playurl / `AutoPlayCard` 探针解锁 39/42/53/59/907，15/12/05/59 维持阻塞）、change_mode（待 `access_key`）、WatchLater 容器可见性、help 提交（不可做）、vip / coupon、myinfo / combine、`his_favo_guide_model`、`container_hot`（未证实不派）、播放器检测完整页（code 12 仅 uri 门控） |
| TV 部署 round-026 | `evidence/tv-deploy-round026.md` | **BLOCKED**：2026-12-23 06:54 跳板机 `weather` 离线，未安装、未发 POWER；电视当前仍为 round-011 APK `bdc2f7ea…`（只读引用、未修改） |

## 15. Round 10 + round-027 证据索引（2026-12-23）

2026-12-23，commit `7721f9a`（父 `2ab3408`）：reviewer 次要项收口
（worker-ui-polish，`bg_feedback_category` selector / `WatchLaterLogic.hasMore`
`page.num<=0` 守卫 / loading 显示 `R.string.loading` / `MineActivity`
注释，+2 测试 → 943），reviewer-75 **APPROVE**；reviewer-73 TV playurl /
`AutoPlayCard` 取证（vectr #1594）：39/42/53/59 数据源纠正为
`GET /x/tv/card/view_v2` 的 `AutoPlayCard`（无 TV `access_key` 时阻塞），
907 数据源为 `GET /x/tv/playurl` 的 `data.clip`（待游客态探针）。
数字以 `summary.json` 为最终依据。`docs/e2e/evidence/tv-deploy-round027.md`
已由另一成员生成（2026-12-23 07:19，**BLOCKED**：跳板机 `weather`
离线，未安装），本文只读引用、未修改；电视当前仍为 round-011 APK。

| 轮次 | 日期 | 步骤 P/F/U | 断言 P/F/U | exit | APK sha256（前缀） | 单测 | 关键证据 |
|---|---|---|---|---|---|---|---|
| round-027 | 2026-12-23 | **23/0/2** | **150/0/2** | **0** | **`883d64b4…`**（7,874,442 B，`883d64b422a04f087da3e76f94d49d1771d205cf5e87830148ee471319cf6012`） | **943/0/0/0**（65 个 XML） | `REPORT.md`（07:04:42→07:15:19，637s）；`defects.json=[]`；step19/20/21/22/23/24 全部保持 PASS；`evidence/build-and-tests.txt`（selftest 480/480 + 12/12）；APK 与 round-026 `91dbb202…` +849 B（本轮源码变更）；dropbox 2→2 |

### 15.1 round-027 与 Round 10 审查指针（本批）

| 证据 | 位置 | 内容 |
|---|---|---|
| step23 断言 | `rounds/round-027/asserts/23-watch-later-page.asserts.tsv` | 直启 `WatchLaterActivity`：`watchlater_open` 前台 + `watch_later_title`「稍后再看」、`watchlater_state` 终态 kind=list（`card_root` + `tv_title`）、`watchlater_back` BACK ≤3s 回 `MainActivity`、`no_new_crash`（2→2）；P4/F0/U0（WatchLater 小改回归通过） |
| step24 断言 | `rounds/round-027/asserts/24-help-feedback-panels.asserts.tsv` | Mine → `HelpFeedbackActivity`：tabs 有界轮询命中 `help_tab_title`、type1 6 分类全在场且宽 > 0 + doc 异步轮询（占位 → 真实）、切「音画不同步」doc 变化、type3「扫码反馈问题」+ `help_kefu_qr` + 设备信息 4 行（swipe 上滚 1 次后屏内可见）、`no_new_crash`（2→2）；P6/F0/U0（HelpFeedback selector 小改回归通过） |
| 轻量冒烟 | `rounds/round-027/evidence/ui-polish-smoke.md`（+ `ui-polish-smoke-switch.md`、截图 `smoke-sw-type1-before-switch.png` / `smoke-sw-type1-after-switch.png`） | 直启 `HelpFeedbackActivity` → 「快捷反馈」：6 分类宽 378–379 px、初始「播放卡顿」`selected=true`；点「音画不同步」`selected` 转移、doc 文案变化、无崩溃；截图目视选中项粉色填充背景 |
| Round 10 审查 | reviewer-75（次要项收口，APPROVE）；reviewer-73（TV playurl / `AutoPlayCard` 取证，vectr #1594） | reviewer-75 APPROVE；reviewer-73：两条独立链路（`card/view_v2` → `AutoPlayCard` 解锁 39/42/53/59；`playurl` `data.clip` 解锁 907），无 `access_key` 时 39/42/53/59 阻塞、907 待游客探针 |
| 对齐权威表 / 待办 | `docs/alignment/RESOLUTION.md` §1.9、`docs/alignment/PHASE2_BACKLOG.md` §7.7 | Round 10 清单、审查 / 单测 / round-027 验证状态；剩余：两个 P1 探针（`fetchTvCardView` 解锁 39/42/53/59、`fetchTvPlayUrlMeta` 游客态 `data.clip` 解锁 907）、TRI-05/12/14/15 维持阻塞、change_mode（待 `access_key`）、WatchLater 容器可见性、help 提交（不可做）、vip / coupon、myinfo / combine、`his_favo_guide_model`、`container_hot`（未证实不派）、播放器检测完整页（code 12 仅 uri 门控） |
| TV 部署 round-027 | `evidence/tv-deploy-round027.md` | **BLOCKED**：2026-12-23 07:19 跳板机 `weather` 离线，未安装、未发 POWER；APK `883d64b4…` 本地核对一致；电视当前仍为 round-011 APK `bdc2f7ea…`（只读引用、未修改） |

## 16. Round 11 + round-028 证据索引（2026-12-23）

2026-12-23，commit `ecd8afe`（父 `df1eebf`）：Mine Web Cookie 数据门控
统一登录谓词（worker-mine-cookie-probe，`loadData` 门控改
`MinePageLogic.isLoggedIn(AuthSession.isLogin(), TvAuthStore.isValid())`、
Cookie 态空 `access_key` + `AuthSession` Cookie、TV 态真 key、未登录不调；
`MineActivity.onCreate` 首行补 `Prefs.init` 修冷启崩；+1 测试 → 944），
reviewer-76 **APPROVE**。数字以 `summary.json` 为最终依据。
`docs/e2e/evidence/tv-deploy-round028.md` 已由另一成员生成（2026-12-23
07:45，**BLOCKED**：跳板机 `weather` 离线，未安装），本文只读引用、未修改；
电视当前仍为 round-011 APK。

| 轮次 | 日期 | 步骤 P/F/U | 断言 P/F/U | exit | APK sha256（前缀） | 单测 | 关键证据 |
|---|---|---|---|---|---|---|---|
| round-028 | 2026-12-23 | **23/0/2** | **150/0/2** | **0** | **`6e750a3a…`**（7,874,553 B，`6e750a3a68c2941d16502b72068f0bcc2861c517b70f38e30117e7c446c41315`） | **944/0/0/0**（65 个 XML） | `REPORT.md`（07:30:45→07:41:31，646s）；`defects.json=[]`；step04/19/20/21/22/23/24 全部保持 PASS；`evidence/build-and-tests.txt`（selftest 480/480 + 12/12）；APK 与 round-027 `883d64b4…` +111 B；dropbox 基线 3（含 23:25:36 既有条目）→ 3→3 |

### 16.1 mine-cookie-auth-probe / mine-data-supplement 与 Round 11 审查指针（本批）

| 证据 | 位置 | 内容 |
|---|---|---|
| Mine Cookie 探针 | `evidence/mine-cookie-auth-probe.md`（+ `mine-cookie-probe/mine_top2.png/.xml`、`mine_settings.png/.xml`、`mine_final.png/.xml`） | 模拟器 Web Cookie（uname=lsCoco，无 `access_key`，空 key 调用）6 接口：myinfo code=0（UID 9261535 / Lv.6）；combine code=0（`vip_bar`：超级大会员 / 立即开通 / 权益中心）；personal_center code=0（服务端绑定，「已是最新版本」，10 项 title 与 fallback 一致）；to_views code=0（稍后再看容器可见）；cheese code=0 data 空（收藏容器隐藏）；follow(follow_type=1) **-400**（最近常看容器隐藏）；冷启 `Prefs.init` 崩溃修复（COLD 336ms）；`TEMP-PROBE` 已撤除、最终构建复验 UI 一致 |
| Mine 数据补证 | `rounds/round-028/evidence/mine-data-supplement.md`（+ `mine-supplement/` dumps / 截图） | E2E 后 force-stop 冷态直启 `MineActivity` COLD 372ms 不崩；`info_bar` lsCoco / Lv.6 / UID 9261535；`vip_bar` 三元素；仅 `container_watch_later` 在场（收藏 / 热门 / 资产 0）；版本升级「已是最新版本」；点稍后再看 → `WatchLaterActivity` list 态 `cards=2 total=2 hasMore=false`；BACK 回 Mine；logcat 无 `FATAL EXCEPTION`；dropbox 3→3 |
| Round 11 审查 | reviewer-76（Mine Cookie 数据门控，APPROVE） | `loadData` 统一登录谓词 + 空 key / `isStale` 守卫 + `Prefs.init`；新增 `MinePageTest.loadDataGatesOnUnifiedLoginWithEmptyAccessKeyForCookieState` |
| 对齐权威表 / 待办 | `docs/alignment/RESOLUTION.md` §1.10、`docs/alignment/PHASE2_BACKLOG.md` §7.8 | Round 11 清单、审查 / 单测 / round-028 验证状态；剩余：两个 P1 探针（`fetchTvCardView` / `fetchTvPlayUrlMeta`）、TRI-05/12/14/15 维持阻塞、change_mode（待 `access_key`）、follow Cookie 态 -400 / cheese 空数据（TV `access_key` 态仍待实测）、help 提交（不可做）、vip / coupon、`his_favo_guide_model`、`container_hot`（未证实不派）、播放器检测完整页（code 12 仅 uri 门控） |
| TV 部署 round-028 | `evidence/tv-deploy-round028.md` | **BLOCKED**：2026-12-23 07:45 跳板机 `weather` 离线，未安装、未发 POWER；APK `6e750a3a…` 本地核对一致；电视当前仍为 round-011 APK `bdc2f7ea…`（只读引用、未修改） |

## 17. Round 12 + round-029/030 证据索引（2026-12-23）

2026-12-23，commit `5bde845`（父 `09aa39f`）：`MinePageTest` 门控补强
（6 fetch 逐个在 `if (loggedIn)` 内 / else 不含 /
`super.onCreate < Prefs.init < loadData`，测试数仍 944）+ E2E 工具扩至
26 步（step25 `mine-cookie-data`）；reviewer-77 **REJECT** →
worker-harness-017-fix → reviewer-78 **APPROVE**。数字以
`summary.json` 为最终依据。`docs/e2e/evidence/tv-deploy-round030.md`
由另一成员尝试（2026-12-23 08:26，**BLOCKED**：跳板机 `weather` 离线，
未安装，只读引用、未修改）；电视当前仍为 round-011 APK。

| 轮次 | 日期 | 步骤 P/F/U | 断言 P/F/U | exit | APK sha256（前缀） | 单测 | 关键证据 |
|---|---|---|---|---|---|---|---|
| round-029 | 2026-12-23 | **24/0/2** | **158/0/2** | **0** | **`6640d5aa…`**（7,874,556 B，`6640d5aa2641aceddf13c7f4352c5e6a44411836eeee241b34fcaecd82d86142`） | **944/0/0/0**（65 个 XML） | `REPORT.md`（07:57:58→08:09:14，676s）；`defects.json=[]`；selftest 489/489（旧版工具）+ 12/12；APK 与 round-028 `6e750a3a…` +3 B（生产代码未改）；step25 PASS（P8/F0/U0，20s）；dropbox 3→3 |
| round-030 | 2026-12-23 | **24/0/2** | **158/0/2** | **0** | **`6640d5aa…`**（7,874,556 B，与 round-029 完全一致） | **944/0/0/0**（65 个 XML） | `REPORT.md`（08:12:18→08:23:35）；`defects.json=[]`；**最终验收**：最终工具 selftest **492/492** + 12/12；step25 PASS（P8，新判据）；dropbox 3→3 |

### 17.1 step25 mine-cookie-data 断言与 Round 12 审查指针（本批）

| 证据 | 位置 | 内容 |
|---|---|---|
| step25 断言（round-029） | `rounds/round-029/asserts/25-mine-cookie-data.asserts.tsv` | `mine_cookie_info` info_bar 屏内 + `tv_uid='UID 9261535'`；`mine_cookie_vip` vip_bar 完全屏内 + `vip_buy_btn_present=True`（旧 bounds 判据）；`mine_cookie_watchlater_container` bounds=(152, 366, 471, 551) 完全屏内；tap ≤5s 达 `WatchLaterActivity`；`mine_cookie_watchlater_state` 终态 kind=list（`card_root` + `tv_title`）；BACK ≤3s 回 Mine；复 dump `mine_cookie_upgrade_prompt` `tv_prompt='已是最新版本'`；`no_new_crash` 3→3 |
| step25 断言（round-030） | `rounds/round-030/asserts/25-mine-cookie-data.asserts.tsv` | `mine_cookie_info` info_bar 屏内 + `tv_uid='UID 9261535'`；`mine_cookie_vip` vip_bar 完全屏内 **且 `vip_buy_btn='立即开通'` 非空**（整改后判据，INVISIBLE 初态会判 FAIL）；`mine_cookie_watchlater_container` bounds=(152, 366, 471, 551)；tap ≤5s 达 `WatchLaterActivity`；`mine_cookie_watchlater_state` kind=list；BACK ≤3s 回 Mine；下滚 2 次（≤12）`mine_cookie_upgrade_prompt` `tv_prompt='已是最新版本'` |
| step25 整改判据 | `rounds/round-030/REPORT.md`（selftest 489→492） | reviewer-77 REJECT：`vip_bar` INVISIBLE 假 PASS、滚动 6 次不足、末次 dump 失败用旧 root、README 漂移 → worker-harness-017-fix（vip 文案非空门控 + INVISIBLE 夹具、升级提示滚动 ≤12、末次 dump 重 dump）→ reviewer-78 APPROVE；selftest +3 |
| Round 12 审查 | reviewer-77 → worker-harness-017-fix → reviewer-78（APPROVE） | `MinePageTest` 门控补强（reviewer-76 minor）+ step25 屏内门控 / `UID\s*\d+` / 新 vip 门控 / 滚动 ≤12；测试数 944 不变 |
| 对齐权威表 / 待办 | `docs/alignment/RESOLUTION.md` §1.11、`docs/alignment/PHASE2_BACKLOG.md` §7.9 | Round 12 清单、审查 / 单测 / round-029/030 验证状态；剩余：两个 P1 探针、TRI-05/12/14/15 维持阻塞、change_mode（待 `access_key`）、follow Cookie 态 -400 / cheese 空数据（TV `access_key` 态仍待实测）、help 提交（不可做）、vip / coupon、`his_favo_guide_model`、`container_hot`（未证实不派）、播放器检测完整页（code 12 仅 uri 门控）；Mine Cookie 数据已获 step25 自动化覆盖 |
| TV 部署 round-030 | `evidence/tv-deploy-round030.md` | **BLOCKED**：2026-12-23 08:26 跳板机 `weather` 离线，未安装（只读引用、未修改）；电视当前仍为 round-011 APK |

## 18. Round 13 + round-031/032 证据索引（2026-12-23）

2026-12-23，commit `0ac52f2`（父 `b6ed4de`）：Mine 收藏容器数据源
改造（Cookie 态收藏夹 API 门控 + TV-only cheese 分流）；reviewer-79
调查（vectr #1626）→ reviewer-80 **REJECT** → fix → reviewer-81
**APPROVE**。数字以 `summary.json` 为最终依据。
`docs/e2e/evidence/tv-deploy-round032.md`（2026-12-23 09:12–09:13，
**BLOCKED**：跳板机 `weather` 离线，未安装，只读引用、未修改）；电视
当前仍为 round-011 APK。

| 轮次 | 日期 | 步骤 P/F/U | 断言 P/F/U | exit | APK sha256（前缀） | 单测 | 关键证据 |
|---|---|---|---|---|---|---|---|
| round-031 | 2026-12-23 | **24/0/2** | **158/0/2** | **0** | **`c8c8eabe…`**（7,875,290 B，`c8c8eabec6ed25467a6c672d3dc5d690b4bd5171def594b1345fdf303af5622a`） | **947/0/0/0**（+3 vs 944；65 个 XML） | `REPORT.md`（08:42:46→08:54:01，695s）；`defects.json=[]`；selftest 492/492 + 12/12；step25 PASS（P8/F0/U0，19s）：`container_watch_later` bounds `(471, 366, 791, 551)`；收藏容器补充实测 `evidence/fav-container-supplement.md`（folders=9 totalMedia=95 visible=true）；dropbox 3→3 |
| round-032 | 2026-12-23 | **24/0/2** | **158/0/2** | **0** | **`d46f10d9…`**（7,875,339 B，`d46f10d96b80166cbf8c212674c7658cc94f82b34a193bbb4a018483396acd7e`） | **949/0/0/0**（+2 vs 947；65 个 XML） | `REPORT.md`（08:58:19→09:09:28，669s）；`defects.json=[]`；**最终验收**：selftest 492/492、26 步、pngstat 12/12；step25 PASS（P8/F0/U0，20s）；收藏容器复核 `evidence/fav-container-recheck.md`（COLD 447ms、folders=9 totalMedia=95）；dropbox 3→3 |

### 18.1 收藏容器实测与 Round 13 审查指针（本批）

| 证据 | 位置 | 内容 |
|---|---|---|
| 收藏容器补充实测（round-031） | `rounds/round-031/evidence/fav-container-supplement.md` | COLD 310ms：`container_favorite_v2` 可见 `[128,366][448,551]`「我的收藏」、子项 `favorite_title_v2` `[168,417][294,465]`；`container_watch_later` `[471,366][791,551]`；`container_hot` 不在 dump；logcat `folders=9 totalMedia=95 visible=true`；点 (288,458) → `FavActivity` 9 个夹（默认收藏夹 72 内容等）；BACK ≤2s 回 Mine 仍可见；无 FATAL，dropbox 3→3 |
| 收藏容器轻量复核（round-032） | `rounds/round-032/evidence/fav-container-recheck.md` | COLD 447ms：`container_favorite_v2` 可见 `[128,366][448,551]`（clickable=true）、`container_watch_later` `[471,366][791,551]`、`container_hot` 不在 dump；`tv_uid='UID 9261535'`；logcat `folders=9 totalMedia=95 visible=true`；点 → `FavActivity` 9 夹 → BACK 仍可见；无 FATAL，dropbox 3→3 |
| Round 13 审查 | reviewer-79（vectr #1626）→ reviewer-80 REJECT → fix → reviewer-81 APPROVE | Cookie 态 `fetchFavFolders`（`TvAuthStore.mid()` → `AuthSession.mid()` / `parseMid` → `fetchNav` 兜底）+ Σ`media_count`>0 门控；TV-only cheese 分流；`countContainerItems` 支持 `mDataList` / 跳过不可用键；`favoriteDesc` GONE |
| 对齐权威表 / 待办 | `docs/alignment/RESOLUTION.md` §1.12、`docs/alignment/PHASE2_BACKLOG.md` §7.10 | Round 13 清单、审查 / 单测 / round-031/032 验证状态；剩余：`container_hot` 仍待 `access_key`、两个 P1 探针、change_mode（待 `access_key`）、help 提交（不可做）、vip / coupon、`his_favo_guide_model`、播放器检测完整页（code 12 仅 uri 门控） |
| TV 部署 round-032 | `evidence/tv-deploy-round032.md` | **BLOCKED**：2026-12-23 09:12–09:13 跳板机 `weather` 离线，未安装（只读引用、未修改）；电视当前仍为 round-011 APK |

## 19. 907「跳过片头片尾」实现 + round-035 + 复现验证证据索引（2026-12-24）

2026-12-24，commit `2e68f2e`（907 实现）+ `6205982`（复现验证）：
`fetchTvPlayUrlClip`（`https` / `ts` 签名、type=1 UGC / type=2 PGC）+
`ClipSkipLogic` + `Prefs skip_titles_endings`（默认 true）+ 907 动态行
（仅 `clipAvailable`）+ `ClipFetchGate` per-key token；reviewer-907
REJECT → fix → reviewer-907-2 REJECT（Gate 全局单键）→ fix2 →
reviewer-907-3 **APPROVE**。数字以 `round-035/summary.json` 为最终
依据。电视连通性 `evidence/tv-connectivity-2026-12-24.md`（2026-12-24
09:51，**BLOCKED**：跳板机 `weather` 离线约 9 小时、SSH 超时、零 UI
操作；用户指示电视不可用、全部改在 `emulator-5556` 复现），只读引用、
未修改；电视当前仍为 round-011 APK。

| 轮次 | 日期 | 步骤 P/F/U | 断言 P/F/U | exit | APK sha256（前缀） | 单测 | 关键证据 |
|---|---|---|---|---|---|---|---|
| round-035 | 2026-12-24 | **24/0/2** | **162/0/2** | **0** | **`948cfaa8…`**（7,885,157 B，`948cfaa8c6b8b79b69344da1f73f037b888a52916ff900796456315de0d2e26b`） | **983/0/0/0**（+34 vs 949；67 个 XML） | `REPORT.md`（10:30:52→10:42:12，680s）；`defects.json=[]`；step19–25 全部保持 PASS（step25 P12/F0/U0，25s）；step03 / step07 数据态 UNVERIFIED；`evidence/build-and-tests.txt`；工具 selftest 504/504 为 `96c7784` 时记录的工具链状态，本轮 `evidence/` 未留 selftest 输出（REPORT §1 记缺口）；907 补充实测 `evidence/clip-907-supplement.md`（预警 toast 已捕获，907 行 / seek HUD 竞态 UNVERIFIED）；复现验证 `evidence/clip-907-verify.md`（907 行 / seek / 开关关闭 PASS，UGC 行缺席 dump UNVERIFIED）；dropbox 3→3 |

### 19.1 907 补充实测与复现验证指针（本批）

| 证据 | 位置 | 内容 |
|---|---|---|
| 907 补充实测（决定性一轮 fresh11） | `rounds/round-035/evidence/clip-907-supplement.md` + `evidence/clip-907/logs/fresh11-*.txt`、`dumps/fresh11-poll-{3,5}.xml`、`screenshots/fresh11-poll-{3,5}.png` | PGC ep 276902 / season 28000 COLD 直达、READY、duration=1415330ms、episodes count=11；预警 toast「即将跳过片头，可在播放设置中取消」两次捕获（01:43 / poll-5），证 clip 已落地；全量 logcat 无 `tv clip missing` / `tv clip fetch failed`；907 行展示与 seek 到 `end*1000` + done toast **UNVERIFIED**（HUD 3s 自动隐藏 vs uiautomator dump ~5s 竞态，fresh5–fresh11 共 7 轮）；UGC `BV1wUUDzpEqh` 播放正常、clip 日志 0 行（907 行缺席 dump UNVERIFIED） |
| 907 复现验证 | `rounds/round-035/evidence/clip-907-verify.md` + `evidence/clip-907-verify/`（dumps / logs / screenshots / driver.py） | 复刻 `run_round.py` `_open_menu_and_dump` / `_pause_playback_for_menu_capture` 时序；① 907 行展示 **PASS**（`跳过片头片尾` `[905,310][1010,338]`、值 `开启`，6 行序含 907）；② seek **PASS**（07:29/449s → 预警 hint → 09:09/549s + `已跳过片头`）；③ 开关关闭 **PASS**（值 `关闭`、Prefs `skip_titles_endings=false`；534→546→557s 跨 458–549 无跳变）；③b 恢复开启 **PASS**；UGC 对照播放正常、clip 日志 0 行 **PASS**，UGC 907 行缺席 dump **UNVERIFIED**（主面板已 dump、未进入二级面板；门控由代码 + 探针 note #1639 + clip 日志 0 行佐证） |
| 907 审查 | reviewer-907 REJECT → fix → reviewer-907-2 REJECT（Gate 全局单键）→ fix2 → reviewer-907-3 APPROVE | `ClipSkipLogic` 纯逻辑 / `fetchTvPlayUrlClip`（https/ts 签名、type1-type2）/ `Prefs skip_titles_endings` / 907 动态行（仅 `clipAvailable`）/ `ClipFetchGate` per-key token 保位 / 代际 / 回退；单测 949 → 983（+34） |
| 对齐权威表 / 待办 | `docs/alignment/RESOLUTION.md` §1.13、`docs/alignment/PHASE2_BACKLOG.md` §7.11 | TRI-16 由阻塞转为已实现已复现；剩余：TRI-05/09/10/11/12/14/15 阻塞（`fetchTvCardView` 探针解锁 39/42/53/59）、`container_hot` 仍待 `access_key`、change_mode（待 `access_key`）、help 提交（不可做）、vip / coupon、`his_favo_guide_model`、播放器检测完整页（code 12 仅 uri 门控） |
| 电视连通性 | `evidence/tv-connectivity-2026-12-24.md` | **BLOCKED**：2026-12-24 09:51 跳板机 `weather` 离线约 9 小时、SSH 超时、两轮 `tvconnect.sh` 均 fail fast，未到达电视、零 UI 操作；用户指示电视不可用、全部改在 `emulator-5556` 复现（只读引用、未修改） |

## 20. 901「弹幕开关」+ gated card/view_v2 + round-036~040 证据索引（2026-12-24）

2026-12-24，commit `b2d2753`（901 实现）+ `b79d691`（step26 D-pad
导航 + hint 轮询修复）+ `4387249`（gated card/view_v2 数据层，已推送
origin main）：901 插为「更多」二级面板第二位（906→**901**→902→903→
908→911），`PlayerActivity` 同步当前态、overlay / 进「更多」重同步；
reviewer-901-2 REJECT → fix → reviewer-901-3 APPROVE。`fetchViewV2`
仅 `TvAuthStore.isValid()` 发请求、四 ext 解析、42 `roomId` 提取 →
直播路由；39 / 53 只解析、59 无入口；reviewer-card-2 APPROVE
（diff 只读，未运行测试 / 构建）。数字以各轮 `summary.json` 为最终
依据。round-036~040 无 TV 部署记录；电视当前仍为 round-011 APK。

| 轮次 | 日期 | 步骤 P/F/U | 断言 P/F/U | exit | APK sha256（前缀） | 单测 | 关键证据 |
|---|---|---|---|---|---|---|---|
| round-036 | 2026-12-24 | **24/0/2** | **162/0/2** | **0** | **`c7a36512…`**（7,886,429 B，`c7a3651219af468fa88f120773c193ced27cf3d6432d9d8f0c7a8db6528d9a1e`） | **989/0/0/0**（+6 vs 983） | `REPORT.md`（13:14:16→13:25:35，679s）；`defects.json=[]`；26 步（00–25，无 step 26）；未重装，设备 base.apk 与本地一致；step19–25 全部保持 PASS；901 补充实测 `evidence/danmaku-901-supplement.md`（最终一轮 **6/6 PASS**：第 2 位 / 切换 hint `弹幕已关` + logcat `danmaku toggled: off` / 切回 `danmaku toggled: on`；首轮 13:27 未进二级 UNVERIFIED 如实保留，`run.log` 尾行 UNVERIFIED 与 `901-result.json` 并存）；dropbox 3→3 |
| round-037 | 2026-12-24 | **24/1/2** | **164/1/6** | **1** | **`6c2542b5…`**（7,886,433 B，`6c2542b5412eb12a128829073e2ba3196fc5131078770a5ad5b9e477914d5130`） | **989/0/0/0** | `REPORT.md`（14:11:24→14:23:33，729s）；27 步首跑 step26；`NEW_DEFECT` 1：`EMU-26-danmaku-more-row`（step26 FAIL P2/F1/U4，两次进入 dump 仍为一级 5 行）；`evidence/step26-diagnosis.md`（tap 首键被焦点层夺焦、计数偏移一格，非面板逻辑错误）；selftest 520/520、`pngstat.py` 12/12；保数据 `install -r` |
| round-038 | 2026-12-24 | **24/0/3** | **168/0/3** | **0** | **`9001603d…`**（7,886,433 B，`9001603d369bfd715a56de99cb2d616aa14eadc071761f29b86559adab4ec408`） | **989/0/0/0** | `REPORT.md`（15:09:10→15:21:38，749s）；`defects.json=[]`；D-pad 导航修复复验：step26 二级面板已进入、行 / 切换 / 切回 / BACK 全部 PASS，但 `danmaku_more_hint` 未捕获（1600ms 淡出）整步 **UNVERIFIED P6/F0/U1**；selftest 524/524、`pngstat.py` 12/12 |
| round-039 | 2026-12-24 | **25/0/2** | **169/0/2** | **0** | **`2cc3d8f4…`**（7,886,433 B，`2cc3d8f4b9f40aaeecffb0a0f7200dee07f6b0b0e30777628935eba38e6c79ac`） | **989/0/0/0** | `REPORT.md`（15:28:55→15:41:26，751s）；`defects.json=[]`；hint 轮询修复复验：step26 **PASS P7/F0/U0**（`tv_player_hint='弹幕已关'` 与翻转方向一致，切回 dump 含 `弹幕已开`）；selftest **526/526**、`pngstat.py` 12/12；step03 / step07 数据态 UNVERIFIED；dropbox 3→3 |
| round-040 | 2026-12-24 | **25/0/2** | **169/0/2** | **0** | **`ca3f1225…`**（7,890,121 B，`ca3f122522989d1dedf533ddc9108700ddeaab5b3b9ef52ab3ede926a0241822`） | **1002/0/0/0**（+13 `CardViewV2Test`） | `REPORT.md`（16:01:33→16:14:05，752s）；`defects.json=[]`；step19–26 全部保持 PASS（step26 P7/F0/U0）；step11/12/13/14 播放全部 PASS；无 TV `access_key`，门控不发请求且不影响播放；selftest 526/526、`pngstat.py` 12/12；`evidence/build-and-tests.txt`；dropbox 3→3 |

### 20.1 901 与 gated card/view_v2 指针（本批）

| 证据 | 位置 | 内容 |
|---|---|---|
| 901 补充实测 | `rounds/round-036/evidence/danmaku-901-supplement.md` + `evidence/danmaku-901-supplement-work/901-result.json`（6 项检查）+ `dumps/901-{more-try1,after-toggle,after-restore}.xml` | 最终一轮 13:34:08→13:35:21：901 第 2 位、初始 `开启`；切换翻 `关闭` + `tv_player_hint`「弹幕已关」+ logcat `danmaku toggled: off`；切回 `开启` + `danmaku toggled: on`。首轮（13:27）未进二级面板 UNVERIFIED 如实保留 |
| step26 FAIL 诊断 | `rounds/round-037/evidence/step26-diagnosis.md` | tap 开面板后首个 DPAD_DOWN 被焦点层夺焦（`focused=(none)` → `btn_icon_next`，`selectedRow` 保持 0），其余键被预路由消费、计数偏移一格；`PlayerSettingsPanel` `DOWN×4+CENTER` 在纯 D-pad 路径下成立，修复只需改 harness 开面板方式，不改 app 代码 |
| step26 hint 轮询修复 | `b79d691`（`tools/emulator-e2e/run_round.py`）+ round-038 / round-039 `REPORT.md` | 1600ms 窗口内 ~200ms 轮询 dump（最多 6 次）；round-038 仍 UNVERIFIED（P6/F0/U1），round-039 PASS P7/F0/U0 捕获 `弹幕已关` |
| gated card/view_v2 实现 | vectr #1674（实现）/ #1672（官方规格与判定）/ `4387249`：`BiliClient.java`（`fetchViewV2` 门控 + `buildViewV2Params` 38 参）、`Models.java`（四 ext + `extractRoomIdFromLiveRoom`）、`PlayerActivity.java`（`STATE_READY` 门控拉取 + `roomId>0` 路由）、`CardViewV2Test.java`（13 用例） | 仅 `TvAuthStore.isValid()` + key 非空发请求；39 / 53 只解析存 `lastViewV2Card`；59 无入口。未验证：带 key 下发四 ext / `object_id=aid` 口径（游客恒 76346） |
| gated card/view_v2 审查 | reviewer-card-2 **APPROVE**（vectr #1675） | diff 只读审查：门控真实、四 ext 真实、参数 / 签名与 `fetchTvFollowList` 模板一致；未运行测试 / 构建，1002 自报需 round-040 实测（已确认）；轻微不一致：`fetchViewV2` 用 `isEmptyStr`（不 trim）vs `shouldRequestViewV2` 用 `isBlankStr`（trim），`PlayerActivity` 恒传非空、UI 不可达 |
| 对齐权威表 / 待办 | `docs/alignment/RESOLUTION.md` §1.14 / §1.15、`docs/alignment/PHASE2_BACKLOG.md` §7.12 / §7.13 | 901 已实现已验证；42 数据层已实现待带 key 实测、39 / 53 只解析、59 无入口；910（49）ExoPlayer 无 loudnorm 等价 DSP，维持缺席 |

## 21. fetchViewV2 空白口径修复 + Setting skip 行 + step21/26 工具改进 + round-041~043 证据索引（2026-12-24）

2026-12-24，commit `009af2f`（fetchViewV2 空白双空门控统一
`isBlankStr` + roomId 百分号解码正例）+ `dfa21f9`
（SettingActivity 播放设置「跳过片头片尾」行，官方子序
quality → skip → online_display，复用 `Prefs
skip_titles_endings` 与 907 同源；reviewer-setting-skip
APPROVE）+ `a1fb1d4`（E2E 工具 step21 三行顺序断言 + step26
hint logcat 兜底；reviewer-020 REJECT → fix → reviewer-020-2
APPROVE）。数字以各轮 `summary.json` 为最终依据。app 代码自
`dfa21f9` 至 round-043 未改，单测恒 1007。round-041~043 无
TV 部署记录；电视当前仍为 round-011 APK。

| 轮次 | 日期 | 步骤 P/F/U | 断言 P/F/U | exit | APK sha256（前缀） | 单测 | 关键证据 |
|---|---|---|---|---|---|---|---|
| round-041 | 2026-12-24 | **25/0/2** | **169/0/2** | **0** | **`7ca1467b…`**（7,890,126 B，`7ca1467b81f4343c7116e8b7db18f607e3119e086de157b7608fd36e4dfbef55`） | **1004/0/0/0**（+2 `CardViewV2Test` 15） | `REPORT.md`（16:29:54→16:42:10，736s）；`defects.json=[]`；fetchViewV2 空白双空 `isEmptyStr` → 统一 `isBlankStr`（trim）与 `shouldRequestViewV2` 同口径（纯空白不误发），roomId 百分号解码正例（`%34%35%36→456` 等）；step19–26 全部 PASS、step11/12/13/14 播放全部 PASS；selftest 526/526、`pngstat.py` 12/12；`evidence/build-and-tests.txt`；保数据 `install -r`、dropbox 3→3 |
| round-042 | 2026-12-24 | **24/0/3** | **168/0/3** | **0** | **`12e12db4…`**（7,890,634 B，`12e12db44013159f18714161f0b912bc1e68fb7a20758bf6ee8e0c62d7c96917`） | **1007/0/0/0**（+3 `SettingPageTest` 24） | `REPORT.md`（16:57:03→17:09:45，762s）；`defects.json=[]`；step21 PASS 但 `setting_play_default` 只断言两行（未含 skip 行）；补充实测 `evidence/setting-skip-supplement.md` **PASS**：三行 bounds 序 清晰度 `[464,221][531,255]` → 跳过片头片尾 `[464,381][599,415]` → 在线人数显示 `[464,541][599,575]`，开启 → 关闭 → 开启恢复、`skip_titles_endings=true`；step26 仅 `danmaku_more_hint` UNVERIFIED（1600ms 窗口 6 次 dump 均无 `tv_player_hint`，行值已翻转）；selftest 526/526；dropbox 3→3 |
| round-043 | 2026-12-24 | **25/0/2** | **169/0/2** | **0** | **`79b15060…`**（7,890,639 B，`79b150609c23d4578ee187ad6d31f1d4ecbdeb7ac277a9678067894b5e51be06`） | **1007/0/0/0** | `REPORT.md`（17:33:27→17:45:58，751s）；`defects.json=[]`；step21 `setting_play_default` bounds top 升序三行断言 **PASS**；step26 `danmaku_more_hint` **PASS**（dump 命中 `tv_player_hint='弹幕已关'` 与翻转方向一致，本轮未触发 logcat 兜底，兜底仅 selftest 夹具覆盖）；app 源码未改、APK 新鲜重建较 round-042 +5 B；selftest **541/541**（+15）、`pngstat.py` 12/12；step03 / step07 数据态 UNVERIFIED；dropbox 3→3 |

### 21.1 fetchViewV2 修复 / Setting skip 行 / step21-26 工具指针（本批）

| 证据 | 位置 | 内容 |
|---|---|---|
| fetchViewV2 空白口径修复 | `009af2f`：`BiliClient.java`（`isEmptyStr` → `isBlankStr`）+ `CardViewV2Test.java`（空白双空同口径纯函数 / 源码接线 + `extractRoomIdPercentDecodedCases` 解码正例） | 纯空白 `" "` 不再误发请求，双空仍 `postError` 不发 HTTP；闭合 §20.1 所记 `isEmptyStr` vs `isBlankStr` 不一致；round-041 实测 1004/0/0/0 |
| Setting skip 行补充实测 | `rounds/round-042/evidence/setting-skip-supplement.md` + `evidence/setting-skip-supplement/dumps/{01-initial,02-after-toggle-off,03-restored}.xml`、`screenshots/*.png` | 直启 `SettingActivity` 三行 bounds 序 + 初始开启；tap（606,467）关闭翻转；tap（506,467）切回开启；`bilitv_prefs.xml` `skip_titles_endings=true`；无新崩溃 |
| step21 / step26 工具改进 | `a1fb1d4`：`tools/emulator-e2e/run_round.py`（step21 三行 bounds top 升序断言；step26 切换前 `logcat -c` + dump 耗尽后末条 `danmaku toggled` 方向兜底） | reviewer-020 REJECT（乱序夹具测屏外门控）→ fix → reviewer-020-2 APPROVE；selftest 526 → **541/541**（含轮询耗尽 / 反向 / 负例夹具）；round-043 真机 dump 命中 hint，兜底未真实触发 |
| 对齐权威表 / 待办 | `docs/alignment/RESOLUTION.md` §1.16 / §1.17、`docs/alignment/PHASE2_BACKLOG.md` §7.14、`docs/e2e/FINAL_ACCEPTANCE_REPORT_ALIGNMENT.md` §25 | Setting skip 行已实现已实测；42 数据层仍待带 TV `access_key` 实测、39 / 53 只解析、59 无入口；910（49）维持缺席 |

## 5. 检索建议

- 复核某轮数字：先读该轮 `summary.json` 的 `totals`/`overall`/`exit_code`/`defects`，
  再对 `summary.tsv` 逐步核 P/F/U 与耗时。
- 复核缺陷：`defects.json`（结构化）↔ `defects.md`（人读）↔ 对应步
  `asserts/NN-*.tsv` 与 `screenshots/`、`dumps/` 证据。
- 复核 APK：`evidence/00-apk-info.txt`（设备侧）+ `00-apk-install.txt`（本地侧）。
- 跨轮对比：三轮 `summary.json` 同步骤 `assertions[].detail` 逐字段对照
  （如 step08 pixel_diff：0.874 → 23.422 → 21.626）。
