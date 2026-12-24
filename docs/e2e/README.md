# bilibili-tv 模拟器 E2E 验收流程与目录约定

本项目在 redroid 模拟器（`emulator-5556`）上执行全功能 E2E 巡检，
以「轮次（round）」为单位累积证据，循环推进直至无新增缺陷，最终产出验收报告。
设备现状（round-004 起实测）：**redroid14（Android 14 / SDK 34，1280x720 @ 240dpi）**；
本文件早期文字中的「Android 13」为旧基线记录，round-004~011 各轮 REPORT §1
均已按 Android 14 / redroid14 记录，以各轮实测为准。

## 1. 目录约定

```
tools/emulator-e2e/          # E2E 工具链（自包含，运行时不依赖 tools/tv-e2e/）
  run_round.py               #   轮次驱动：26 步巡检（00 准备 + 01–25 功能面，含 step18 登录三模式、step19 Mine Phase 2 四入口、step20 通知中心直启、step21 setting-pages 设置页四 tab、step22 player-lab-page 播放实验室页、step23 watch-later-page 稍后再看直启、step24 help-feedback-panels 帮助与反馈 type1/3 面板、step25 mine-cookie-data Mine Cookie 数据实测）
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
  FINAL_ACCEPTANCE_REPORT_ALIGNMENT.md # 对齐阶段最终验收报告（round-004~011 收口，验收轮 round-011；2026-12-22 晚增补 round-012~014 / 登录三模式 / 个人中心 Phase 1；2026-12-23 增补 Phase 2 首批 + round-015；Phase 2b + round-016/017 见 §13；Round 5 + round-018 见 §14；Round 6 + round-019/020 见 §15；Round 7 + round-021/022 见 §16；Round 8 + round-023~025 见 §17；Round 9 + round-026 见 §18；Round 10 + round-027 见 §19；Round 11 + round-028 见 §20；Round 12 + round-029/030 见 §21）
  EVIDENCE_INDEX.md          # 【最终】证据总索引（跨轮次证据定位）
```

约定要点：

- `--out` 指向的轮次目录**已存在且非空则拒绝写入**（防混轮）；此前预跑/草稿轮与被拒版本
  一律不入仓库。
- 旧电视工具链 `tools/tv-e2e/` 语义仅作承鉴，不入库、不被模拟器工具链引用。
- 构建日志、诊断脚本等 `/tmp` 产物不入库；需要留档的证据放入轮次目录 `evidence/`。

## 2. 运行方式

```bash
# 全量 26 步（含 00 准备步），先装 APK 再开轮（sha256/version 写入证据）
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

1. **跑轮**：完整 26 步（round-029 起；round-026~028 为 25 步，round-023~025 为 23 步，round-021~022 为 22 步，round-018~020 为 21 步，round-012~017 为 19 步，round-011 及以前为 18 步），产物落 `rounds/round-NNN/`；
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
| round-023 | 2026-12-23 | UNVERIFIED（P21/F0/U2，断言 P140/F0/U2，exit 0） | 0（Round 8：23 步，step22 player-lab-page 首次自动化 PASS（P10）；936 tests；APK `4a78a378` 7,874,455 B，commit `a737a86`；补充实测发现 type1 崩溃 + 冷启 Prefs 崩溃，WatchLater 直启 cards=2、Mine 容器无 access_key 隐藏） | [REPORT.md](rounds/round-023/REPORT.md) |
| round-024 | 2026-12-23 | UNVERIFIED（P21/F0/U2，断言 P140/F0/U2，exit 0） | 0（23 步；940 tests；APK `fdf2d6d9` 7,873,695 B；补充复测崩溃已修但 type1 分类零宽 / HTML 直显残留；WatchLater 直启 cards=0 数据态） | [REPORT.md](rounds/round-024/REPORT.md) |
| round-025 | 2026-12-23 | UNVERIFIED（P21/F0/U2，断言 P140/F0/U2，exit 0） | 0（**最终验收**：941 tests；APK `e0b6a337` 7,873,586 B；type1 复核 6 分类非零宽（378/379 px）、切换「音画不同步」doc 更新、HTML 正常、dropbox 2→2） | [REPORT.md](rounds/round-025/REPORT.md) |
| round-026 | 2026-12-23 | UNVERIFIED（P23/F0/U2，断言 P150/F0/U2，exit 0） | 0（Round 9：25 步，step23 watch-later-page PASS（4/0/0，kind=list）、step24 help-feedback-panels PASS（6/0/0）；941 tests；APK `91dbb202` 7,873,593 B，commit `13f161c`；selftest 480/480；APK 与 round-025 差异仅 git revision 嵌入，dex/资源不变；dropbox 2→2） | [REPORT.md](rounds/round-026/REPORT.md) |
| round-027 | 2026-12-23 | UNVERIFIED（P23/F0/U2，断言 P150/F0/U2，exit 0） | 0（Round 10：25 步，step19/20/21/22/23/24 全部保持 PASS；943 tests；APK `883d64b4` 7,874,442 B，commit `7721f9a`；selftest 480/480；APK 与 round-026 `91dbb202…` +849 B（本轮源码变更）；HelpFeedback 6 分类宽 378–379 px、选中视觉 smoke 粉色背景、selected 转移；dropbox 2→2） | [REPORT.md](rounds/round-027/REPORT.md) |
| round-028 | 2026-12-23 | UNVERIFIED（P23/F0/U2，断言 P150/F0/U2，exit 0） | 0（Round 11：Mine Cookie 数据门控，25 步 step04/19/20/21/22/23/24 全部保持 PASS；944 tests；APK `6e750a3a` 7,874,553 B，commit `ecd8afe`；selftest 480/480；APK 与 round-027 `883d64b4…` +111 B；Cookie 态 myinfo/combine/personal_center/to_views code=0、vip_bar/稍后再看容器可见、cheese data 空、follow -400；补证冷启 COLD 372ms、Mine → WatchLaterActivity cards=2；dropbox 3→3） | [REPORT.md](rounds/round-028/REPORT.md) |
| round-029 | 2026-12-23 | UNVERIFIED（P24/F0/U2，断言 P158/F0/U2，exit 0） | 0（Round 12：26 步，step25 mine-cookie-data 首次自动化 PASS（P8）；944 tests；APK `6640d5aa` 7,874,556 B，commit `5bde845`；selftest 489/489（旧版工具）；APK 与 round-028 `6e750a3a…` +3 B（生产代码未改）；step25 `tv_uid='UID 9261535'`、vip_bar 在场、watch later kind=list、升级提示「已是最新版本」；dropbox 3→3） | [REPORT.md](rounds/round-029/REPORT.md) |
| round-030 | 2026-12-23 | UNVERIFIED（P24/F0/U2，断言 P158/F0/U2，exit 0） | 0（**最终验收**：最终工具 selftest 492/492；同款 APK `6640d5aa` 与 round-029 完全一致；step25 新判据 PASS（P8）：`vip_buy_btn='立即开通'` 非空、`tv_uid='UID 9261535'`、kind=list、下滚 2 次命中「已是最新版本」；944 tests；dropbox 3→3） | [REPORT.md](rounds/round-030/REPORT.md) |
| round-031 | 2026-12-23 | UNVERIFIED（P24/F0/U2，断言 P158/F0/U2，exit 0） | 0（Round 13：收藏容器门控验证，26 步；947 tests；APK `c8c8eabe` 7,875,290 B，commit `0ac52f2`；selftest 492/492；step25 PASS（P8），`container_watch_later` bounds 右移 `(471, 366, 791, 551)` 仍屏内；收藏容器补充实测 folders=9 totalMedia=95 visible=true、点 → FavActivity 9 夹 → BACK 仍可见；dropbox 3→3） | [REPORT.md](rounds/round-031/REPORT.md) |
| round-032 | 2026-12-23 | UNVERIFIED（P24/F0/U2，断言 P158/F0/U2，exit 0） | 0（**最终验收**：reviewer-81 APPROVE 后最终代码重跑；949 tests；APK `d46f10d9` 7,875,339 B；selftest 492/492、26 步、pngstat 12/12；收藏容器复核 COLD 447ms、folders=9 totalMedia=95、点 → FavActivity 9 夹 → BACK；dropbox 3→3） | [REPORT.md](rounds/round-032/REPORT.md) |
| round-035 | 2026-12-24 | UNVERIFIED（P24/F0/U2，断言 P162/F0/U2，exit 0） | 0（907「跳过片头片尾」实现后回归：26 步，983 tests（+34 vs 949）；APK `948cfaa8` 7,885,157 B，commit `2e68f2e`；step19–25 全部保持 PASS；907 补充实测 PGC 预警 toast 已捕获，907 行 / seek 因 HUD 竞态 UNVERIFIED；复现验证（`6205982`）907 行 / 458→549 seek / 开关关闭不再跳 PASS，UGC 行缺席 dump UNVERIFIED；电视连通性 BLOCKED，改虚拟机复现） | [REPORT.md](rounds/round-035/REPORT.md) |
| round-036 | 2026-12-24 | UNVERIFIED（P24/F0/U2，断言 P162/F0/U2，exit 0） | 0（901「弹幕开关」实现后回归：26 步，989 tests（+6 vs 983）；APK `c7a36512` 7,886,429 B，commit `b2d2753`；step19–25 全部保持 PASS；901 补充实测最终一轮 **6/6 PASS**（第 2 位 / 切换 hint+logcat / 切回开启），首轮未进二级面板 UNVERIFIED 如实保留） | [REPORT.md](rounds/round-036/REPORT.md) |
| round-037 | 2026-12-24 | FAIL（P24/F1/U2，断言 P164/F1/U6，exit 1） | 1（27 步新增 step26 `danmaku-more` 首跑 FAIL：`EMU-26-danmaku-more-row` step26 `danmaku_more_row` P2/F1/U4——tap 开面板首键被焦点层夺焦、计数偏移一格（`evidence/step26-diagnosis.md`）；989 tests；APK `6c2542b5` 7,886,433 B；selftest 520/520；app 代码自 `b2d2753` 未改） | [REPORT.md](rounds/round-037/REPORT.md) |
| round-038 | 2026-12-24 | UNVERIFIED（P24/F0/U3，断言 P168/F0/U3，exit 0） | 0（D-pad 导航进面板修复复验：step26 二级面板已进入、行 / 切换 / 切回 / BACK 全部 PASS，但 `danmaku_more_hint` 未捕获（1600ms 淡出时序）整步 UNVERIFIED P6/F0/U1；989 tests；APK `9001603d` 7,886,433 B；selftest 524/524） | [REPORT.md](rounds/round-038/REPORT.md) |
| round-039 | 2026-12-24 | UNVERIFIED（P25/F0/U2，断言 P169/F0/U2，exit 0） | 0（hint 轮询抓取修复复验：step26 含 hint **PASS P7/F0/U0**（`弹幕已关` 与翻转方向一致）；989 tests；APK `2cc3d8f4` 7,886,433 B；selftest 526/526；901 已验证） | [REPORT.md](rounds/round-039/REPORT.md) |
| round-040 | 2026-12-24 | UNVERIFIED（P25/F0/U2，断言 P169/F0/U2，exit 0） | 0（gated card/view_v2 数据层复验：27 步，1002 tests（+13 `CardViewV2Test`）；APK `ca3f1225` 7,890,121 B，commit `4387249`；无 TV key 门控不发请求、step11–14 播放正常；42 数据层已实现待带 key 实测，39/53 只解析、59 无入口；selftest 526/526） | [REPORT.md](rounds/round-040/REPORT.md) |
| round-041 | 2026-12-24 | UNVERIFIED（P25/F0/U2，断言 P169/F0/U2，exit 0） | 0（fetchViewV2 空白双空口径修复复验：27 步，`isEmptyStr` → 统一 `isBlankStr`（trim）与 `shouldRequestViewV2` 同口径 + roomId 百分号解码正例；1004 tests（+2 `CardViewV2Test` 15）；APK `7ca1467b` 7,890,126 B，commit `009af2f`；step19–26 全部 PASS、播放正常；selftest 526/526） | [REPORT.md](rounds/round-041/REPORT.md) |
| round-042 | 2026-12-24 | UNVERIFIED（P24/F0/U3，断言 P168/F0/U3，exit 0） | 0（SettingActivity 跳过片头片尾行实测：27 步，1007 tests（+3 `SettingPageTest` 24）；APK `12e12db4` 7,890,634 B，commit `dfa21f9`；step21 PASS 但只断言两行，补充实测三行 bounds 序 + 开启→关闭→开启恢复 PASS；step26 仅 `danmaku_more_hint` UNVERIFIED（1600ms 时序）；selftest 526/526） | [REPORT.md](rounds/round-042/REPORT.md) |
| round-043 | 2026-12-24 | UNVERIFIED（P25/F0/U2，断言 P169/F0/U2，exit 0） | 0（E2E 工具 step21/26 改进复验：27 步，step21 三行顺序断言 + step26 hint logcat 兜底；reviewer-020 REJECT → fix → reviewer-020-2 APPROVE；app 代码自 round-042 未改，1007 tests；APK `79b15060` 7,890,639 B，commit `a1fb1d4`；step21 三行 PASS、step26 hint PASS（dump 命中，兜底仅 selftest 541/541 夹具覆盖）；selftest 541/541） | [REPORT.md](rounds/round-043/REPORT.md) |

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

**2026-12-23 Round 8 + round-023~025（commit `a737a86`，父 `9cea277`）**：
稍后再看 `WatchLaterActivity`（`WatchLaterLogic` `/x/tv/to_views` 分页
ps=100、4 列网格、触底分页防重入、点击 `EXTRA_AID` 或 Toast；Mine 统一
谓词未登录 → `LoginActivity`、已登录 → `WatchLaterActivity`；容器可见性
依赖 `access_key` 数据，模拟器 Web Cookie 登录无 key 时隐藏；未做时长 /
进度 / 集数派生字段、PGC / 课堂 / 直播分流、删除长按）与 HelpFeedback
type1/3 展示版（无提交：type1 6 分类 + `short_feedback_docs` 首条匹配
`HtmlCompat` 渲染 + 双 QR；type3 标题 → QR → 设备信息 →「扫码反馈问题」
+ `feed_link`；修复 GridLayout 权重零宽 → 2 行 × 3 列 `LinearLayout`
weight 均分、`Prefs.init` 于 onCreate、kefu 顺序 + 两 pane `ScrollView`）
及 E2E 工具扩至 **23 步**（step22 `player-lab-page`：Mine → 播放实验室
→ reset → 倍速「开启」tap → BACK 脏对话框 →「重新设置」→ reset → BACK
回 Mine；屏内门控 / 无盲 CENTER / 不点确定）。审查 WatchLater
reviewer-66 APPROVE、HelpFeedback reviewer-67 → fix → reviewer-68 →
fix2 → reviewer-69 APPROVE、step22 reviewer-64 REJECT → fix →
reviewer-65 APPROVE；reviewer-57/63：change_mode 不实现待 `access_key`、
AccountManager 不建议、container_hot 未证实不派。单测 round-023
**936/0/0/0** → round-024 **940/0/0/0** → round-025 **941/0/0/0**
（均 65 个 XML），selftest **459/459** + 12/12。三轮 23 步均为
**PASS 21 / FAIL 0 / UNVERIFIED 2**（step03 / step07 数据态），断言
P140/F0/U2，`defects.json=[]`；APK round-023 7,874,455 B，sha256
`4a78a378a2b08a9043da23ade72c822ff241d76acff96eaf829e7b29b1a76ce6`；
round-024 7,873,695 B，sha256
`fdf2d6d97ade5cd97b6647e09362efab3701d5c8e83f32a8a05439584a8e45bc`；
round-025（最终验收）7,873,586 B，sha256
`e0b6a33739152cad3f0ae158496dfcc7964ff5a251981c101368d349ce5c1a77`。
补充实测：round-023 type1 崩溃 + 冷启 `Prefs.init` 崩溃、WatchLater
直启 `cards=2`；round-024 崩溃已修但零宽 / HTML 直显残留、WatchLater
`cards=0` 数据态；round-025 type1 复核 6 分类非零宽（378/379 px）、
切换「音画不同步」doc 更新、HTML 正常、dropbox 2→2。TV 部署：
round-022 BLOCKED；round-025 部署由另一成员尝试
（`evidence/tv-deploy-round025.md` 可能刚生成，只读引用、本段未修改，
文件不存在时不虚构结论）；电视当前仍为 round-011 APK。

**2026-12-23 Round 9 + round-026（commit `13f161c`，父 `db2f94b`）**：
E2E 工具扩至 **25 步**（step23 `watch-later-page`：直启
WatchLaterActivity，标题「稍后再看」+ list/empty/error/loading 有界
轮询 + BACK；step24 `help-feedback-panels`：Mine → 帮助与反馈 →
tabs 轮询 → type1 6 分类非零宽 + doc 异步轮询（占位 → 真实）+ 切
「音画不同步」doc 变化 → type3 联系客服 QR /「扫码反馈问题」/ 设备
信息 swipe 上滚后屏内可见）。审查 reviewer-71 REJECT（type3 无滚动
假 FAIL、type1 doc 异步假 PASS、`_kefu_missing` 无屏内判据）→
worker-harness-016-fix → reviewer-72 APPROVE；selftest **480/480**
（原 459 + 21）+ 12/12（`pngstat.py`）。reviewer-70 TRI 阻塞项复查
（vectr #1581）：type 常量为十六进制纠正；TRI-06 举报（47）已实现
（`/x/tv/live/feedback/list|add`），从阻塞表移除；其余阻塞项共同根因
为 web playurl 无 `AutoPlayCard`/`clip`，下一步 P1 接 TV playurl /
`AutoPlayCard` 探针（解锁 39/42/53/59/907）。round-026 25 步
**PASS 23 / FAIL 0 / UNVERIFIED 2**（step03 / step07 数据态），断言
P150/F0/U2，`defects.json=[]`，exit 0；单测 **941/0/0/0**（65 个 XML）；
APK 7,873,593 B，sha256
`91dbb202515cd4a7dcec41af7e1932624e750136131ed0de6f438fd5b1766ddc`
（与 round-025 `e0b6a337…` 差异仅 `META-INF/version-control-info.textproto`
git revision `9cea277` → `db2f94b`，dex / 资源不变）；step23 PASS
4/0/0（kind=list）、step24 PASS 6/0/0；dropbox 2→2 无新崩溃。
TV 部署：round-026 部署记录 `evidence/tv-deploy-round026.md`
（2026-12-23 06:54，跳板机 `weather` 离线，**BLOCKED**、未安装，
只读引用、本段未修改）；电视当前仍为 round-011 APK。

**2026-12-23 Round 10 + round-027（commit `7721f9a`，父 `2ab3408`）**：
reviewer 次要项收口（worker-ui-polish）：HelpFeedback 分类新增
`bg_feedback_category` selector（selected / focused 粉色填充 + 描边，
替换 `bg_acct_btn`）；`WatchLaterLogic.hasMore` 加 `page.num<=0`
边界守卫（退回 total / 满页口径）；`WatchLaterActivity` loading 显示
`R.string.loading`；`MineActivity` 注释更新；新增 2 测试。审查
reviewer-75 **APPROVE**。reviewer-73 TV playurl / `AutoPlayCard`
取证（vectr #1594）：纠正数据源——39/42/53/59 来自
`GET /x/tv/card/view_v2` 的 `AutoPlayCard`（无 TV `access_key` 时
阻塞），907 来自 `GET /x/tv/playurl` 的 `data.clip`（待游客态探针）。
全量单测 **943/0/0/0**（65 个 XML），selftest **480/480** + 12/12。
round-027 25 步 **PASS 23 / FAIL 0 / UNVERIFIED 2**（step03 / step07
数据态），断言 P150/F0/U2，`defects.json=[]`，exit 0（07:04:42→07:15:19，
637s）；step19/20/21/22/23/24 全部保持 PASS；APK 7,874,442 B，sha256
`883d64b422a04f087da3e76f94d49d1771d205cf5e87830148ee471319cf6012`
（与 round-026 `91dbb202…` +849 B）。轻量冒烟
（`rounds/round-027/evidence/ui-polish-smoke.md`）：HelpFeedback「快捷反馈」
6 分类宽 378–379 px、初始「播放卡顿」`selected=true`、点「音画不同步」
`selected` 转移、截图目视粉色选中背景、无崩溃；dropbox 2→2。
TV 部署：round-027 部署记录 `evidence/tv-deploy-round027.md`
（2026-12-23 07:19，跳板机 `weather` 离线，**BLOCKED**、未安装，
只读引用、本段未修改）；电视当前仍为 round-011 APK。

**2026-12-23 Round 11 + round-028（commit `ecd8afe`，父 `df1eebf`）**：
Mine Web Cookie 数据门控（worker-mine-cookie-probe）：`MineActivity.loadData`
门控改统一登录谓词 `MinePageLogic.isLoggedIn(AuthSession.isLogin(),
TvAuthStore.isValid())`，`accessKey` TV 有效取真 key、否则空串；6 个 fetch
全部在 `if (loggedIn)` 内（未登录不调、Cookie 态空 key + `AuthSession`
Cookie）；回调 `isStale` 守卫；`MineActivity.onCreate` 首行补
`Prefs.init(this)` 修冷启崩。审查 reviewer-76 **APPROVE**。6 接口实测
（`evidence/mine-cookie-auth-probe.md`）：myinfo / combine /
personal_center / to_views code=0（UID 9261535 / Lv.6、`vip_bar` 出现、
settings 服务端绑定「已是最新版本」、稍后再看容器可见）；cheese code=0
data 空；follow **-400**。新增 1 测试，全量单测 **944/0/0/0**（65 个
XML），selftest **480/480** + 12/12。round-028 25 步 **PASS 23 / FAIL 0
/ UNVERIFIED 2**（step03 / step07 数据态），断言 P150/F0/U2，
`defects.json=[]`，exit 0（07:30:45→07:41:31，646s）；step04/19/20/21/22/23/24
全部保持 PASS；APK 7,874,553 B，sha256
`6e750a3a68c2941d16502b72068f0bcc2861c517b70f38e30117e7c446c41315`
（与 round-027 `883d64b4…` +111 B）；dropbox 基线 3（含 23:25:36 既有
条目）全程 3→3。Mine 数据补证（`rounds/round-028/evidence/mine-data-supplement.md`）：
冷态直启 COLD 372ms 不崩、`info_bar` / `vip_bar` / 仅稍后再看容器在场、
点容器 → `WatchLaterActivity` list 态 cards=2、BACK 回 Mine、无 FATAL。
TV 部署：round-028 部署记录 `evidence/tv-deploy-round028.md`
（2026-12-23 07:45，跳板机 `weather` 离线，**BLOCKED**、未安装，
只读引用、本段未修改）；电视当前仍为 round-011 APK。

**2026-12-23 Round 12 + round-029/030（commit `5bde845`，父
`09aa39f`）**：`MinePageTest` 门控补强（6 个 fetch 逐个断言位于
`if (loggedIn)` 内、else 不含；`super.onCreate < Prefs.init <
loadData` 顺序，测试数仍 944）；E2E 工具扩至 **26 步**（step25
`mine-cookie-data`：有界轮询 ≤6s 等 `info_bar` 屏内 + `tv_uid`
匹配 `UID\s*\d+`（裸 UID→FAIL）+ `vip_bar` 屏内 + `container_watch_later`
屏内；容器中心 tap → `WatchLaterActivity` 复用 `_watchlater_state`
终态 → BACK 回 Mine → 升级提示 `tv_prompt` DOWN 逐发滚动 ≤12 次 →
清理回 Main；全程屏内门控、禁盲 CENTER）。审查 reviewer-77 **REJECT**
（`vip_bar` INVISIBLE 假 PASS 致命、滚动 6 次不足、末次 dump 失败用
旧 root、README 漂移）→ worker-harness-017-fix → reviewer-78
**APPROVE**；selftest **492/492**（原 489 + 3）+ 12/12。round-029
（旧版工具 489/489）与 round-030（最终验收、最终工具 492/492）26 步
均为 **PASS 24 / FAIL 0 / UNVERIFIED 2**（step03 / step07 数据态），
断言 P158/F0/U2，`defects.json=[]`，exit 0；单测 **944/0/0/0**；
APK 7,874,556 B，sha256
`6640d5aa2641aceddf13c7f4352c5e6a44411836eeee241b34fcaecd82d86142`
（round-029 与 round-030 完全一致，与 round-028 `6e750a3a…` +3 B，
生产代码未改）；step25 两轮 PASS（P8）：round-030 `vip_buy_btn='立即开通'`
（新文案非空门控）、`tv_uid='UID 9261535'`、watch later kind=list、
升级提示下滚 2 次命中「已是最新版本」；dropbox 3→3 无新增。TV 部署：
round-029 无记录；round-030 部署由另一成员尝试
（`evidence/tv-deploy-round030.md`，2026-12-23 08:26，跳板机 `weather`
离线，**BLOCKED**、未安装，只读引用、本段未修改）；电视当前仍为 round-011 APK。

**2026-12-23 Round 13 + round-031/032（commit `0ac52f2`，父
`b6ed4de`）**：Mine 收藏容器数据源改造——reviewer-79 调查（vectr
#1626）确认 `cheese/fav/list` 课堂收藏专用、普通收藏走 Cookie 收藏夹
API；Cookie 态 `fetchFavFolders`（`TvAuthStore.mid()` →
`AuthSession.mid()` / `parseMid` → `fetchNav` 兜底）+ Σ`media_count`
> 0 门控显示 `container_favorite_v2`，TV-only 保留 cheese 门控；
`countContainerItems` 支持 `mDataList` / 跳过不可用键。reviewer-80
REJECT → fix → reviewer-81 APPROVE。round-031（947 tests，APK
`c8c8eabe` 7,875,290 B）与 round-032（**最终验收**，949 tests，APK
`d46f10d9` 7,875,339 B）26 步均为 **PASS 24 / FAIL 0 / UNVERIFIED
2**（step03 / step07 数据态），断言 P158/F0/U2，`defects.json=[]`，
exit 0；selftest 492/492 + 12/12。收藏容器实测（round-031
`evidence/fav-container-supplement.md`、round-032
`evidence/fav-container-recheck.md`）：`container_favorite_v2`
`[128,366][448,551]`「我的收藏」、`container_watch_later`
`[471,366][791,551]`、`container_hot` 不在 dump；logcat
`folders=9 totalMedia=95 visible=true`；点 → `FavActivity` 9 夹 →
BACK 回 Mine 仍可见；无 FATAL，dropbox 3→3。TV 部署：round-031 无
记录；round-032 部署由另一成员尝试（`evidence/tv-deploy-round032.md`，
2026-12-23 09:12–09:13，**BLOCKED**：跳板机 `weather` 离线，未安装，
只读引用、本段未修改）；电视当前仍为 round-011 APK。


**2026-12-24 Round 15（907「跳过片头片尾」）+ round-035（commit
`2e68f2e`，复现验证 `6205982`）**：`BiliClient.fetchTvPlayUrlClip`
（`GET /x/tv/playurl`，`https` / `ts` 签名，type=1 UGC / type=2 PGC
参数）解析 `data.clip{switch,clip_list_info[]}` → `ClipPoint`；
`ClipSkipLogic` 纯逻辑（预警窗 `[start-5, start)` 弹「即将跳过片头，
可在播放设置中取消」/ seek 到 `end*1000` 弹「已跳过片头」/ 开关关闭
不跳）；`Prefs` 键 `skip_titles_endings`（默认 true）；
`PlayerSettingsPanel`「更多」907 动态行（仅 `clipAvailable` 时展示，
PGC 行序 906/902/903/**907**/908/911）；`ClipFetchGate` per-key
token 保位 / 代际 / 回退。审查 reviewer-907 **REJECT** → fix →
reviewer-907-2 **REJECT**（Gate 全局单键）→ fix2 → reviewer-907-3
**APPROVE**。全量单测 **983/0/0/0**（较 round-034 的 949，+34 为
907 新增：`ClipSkipLogicTest` / `TvPlayUrlClipParamsTest` 等）；
工具 selftest 504/504 为 `96c7784` 时记录的工具链状态，round-035
`evidence/` 未留 selftest 输出（REPORT §1 如实记缺口），不作本轮自测
宣称。round-035 26 步 **PASS 24 / FAIL 0 / UNVERIFIED 2**（step03 /
step07 数据态），断言 P162/F0/U2，`defects.json=[]`，exit 0
（10:30:52→10:42:12，680s）；APK 7,885,157 B，sha256
`948cfaa8c6b8b79b69344da1f73f037b888a52916ff900796456315de0d2e26b`；
step19–25 全部保持 PASS（step25 P12/F0/U0，25s）；登录态
`uname=lsCoco` 计数 1、`firstInstallTime` 不变，dropbox 3→3。907
补充实测（`rounds/round-035/evidence/clip-907-supplement.md`，fresh11）：
PGC ep 276902 / season 28000 预警 toast 两次捕获、clip 日志无失败；
907 行展示与 seek 因 HUD 3s 自动隐藏 vs uiautomator dump ~5s 竞态
**UNVERIFIED**；UGC `BV1wUUDzpEqh` 播放正常、clip 日志 0 行。复现
验证（`rounds/round-035/evidence/clip-907-verify.md`，`emulator-5556`，
复刻 `run_round.py` `_open_menu_and_dump` 时序）：① 907 行展示
**PASS**；② seek **PASS**（07:29/449s → 预警 hint → 09:09/549s +
「已跳过片头」）；③ 开关关闭不再跳 **PASS**（534→546→557s 跨
458–549 无跳变）；③b 恢复开启 **PASS**；UGC 对照播放正常、clip 日志
0 行 **PASS**，UGC 907 行缺席 dump **UNVERIFIED**（门控由代码 +
探针 note #1639 + clip 日志 0 行佐证）。TV 部署：round-035 无记录；
电视连通性探测 `evidence/tv-connectivity-2026-12-24.md`（2026-12-24
09:51，**BLOCKED**：跳板机 `weather` 离线约 9 小时、SSH 超时、零 UI
操作；用户指示电视不可用、全部改在 `emulator-5556` 复现），只读引用、
本段未修改；电视当前仍为 round-011 APK。

**2026-12-24 901「弹幕开关」+ gated card/view_v2（commit `b2d2753` /
`b79d691` / `4387249`）**：901 插为 VOD/PGC「更多」二级面板第二位
（906→**901**→902→903→908→911），`PlayerActivity` 打开面板同步当前态、
弹幕 overlay / 进「更多」重同步；reviewer-901-2 REJECT（overlay 不同步）
→ fix → reviewer-901-3 APPROVE。round-036（26 步）901 补充实测最终一轮
**6/6 PASS**；step 26 自动化 round-037 **FAIL**（tap 首键夺焦，`EMU-26-danmaku-more-row`）
→ D-pad 导航修复 → round-038 **UNVERIFIED**（step26 P6/F0/U1，hint 未捕获）
→ hint 1600ms 轮询修复 → round-039 step26 含 hint **PASS P7/F0/U0**，
27 步 P25/F0/U2、断言 P169/F0/U2、selftest 526/526、APK `2cc3d8f4`，
单测恒 989。gated card/view_v2：`fetchViewV2` 仅
`TvAuthStore.isValid()` 发请求（38 参官方顺序 + 公共参数 + `ts`），
四 ext 解析、42 `extractRoomIdFromLiveRoom` → 直播路由；39/53 只解析、
59 无入口；reviewer-card-2 APPROVE；单测 **1002/0/0/0**（+13
`CardViewV2Test`）。round-040（27 步）**PASS 25 / FAIL 0 /
UNVERIFIED 2**、断言 P169/F0/U2、`defects.json=[]`、APK `ca3f1225`
（7,890,121 B），无 TV key 门控不发请求、播放正常；带 key 下发四
ext / `object_id=aid` 口径未实测（游客恒 76346），42 待带 key 验证。
910（音量均衡）ExoPlayer 无 loudnorm 等价 DSP，维持缺席。TV 部署：
round-036~040 无 TV 部署记录，电视当前仍为 round-011 APK。

**2026-12-24 fetchViewV2 空白口径修复 + Setting skip 行 + step21/26
工具改进（commit `009af2f` / `dfa21f9` / `a1fb1d4`）**：`fetchViewV2`
双空判空 `isEmptyStr` → 统一 `isBlankStr`（trim）与
`shouldRequestViewV2` 同口径（纯空白不再误发请求）+ roomId
百分号解码正例（`%34%35%36→456` 等），`CardViewV2Test` 15、单测
**1004/0/0/0**；round-041 27 步 **PASS 25 / FAIL 0 /
UNVERIFIED 2**、断言 P169/F0/U2、APK `7ca1467b`（7,890,126 B），
step19–26 全部 PASS。`SettingActivity` 播放设置新增「跳过片头片尾」
行（官方子序 清晰度 → 跳过片头片尾 → 在线人数显示，复用
`Prefs skip_titles_endings` 默认 true，与 907 同源），
reviewer-setting-skip APPROVE，`SettingPageTest` 24、单测
**1007/0/0/0**；round-042 27 步 **PASS 24 / FAIL 0 /
UNVERIFIED 3**、断言 P168/F0/U3、APK `12e12db4`（7,890,634 B），
step21 只断言两行，补充实测三行 bounds 序 + 开启→关闭→开启恢复
PASS，step26 仅 `danmaku_more_hint` 时序 UNVERIFIED。E2E 工具
改进：step21 `setting_play_default` 改 bounds top 升序三行断言；
step26 hint dump 轮询耗尽后 logcat 兜底（切换前 `logcat -c`、
末条 `danmaku toggled` 方向判据）；reviewer-020 REJECT（乱序夹具
测屏外门控）→ fix → reviewer-020-2 APPROVE，selftest
**541/541**（+15）；app 代码自 round-042 未改，单测恒 1007；
round-043 27 步 **PASS 25 / FAIL 0 / UNVERIFIED 2**、断言
P169/F0/U2、APK `79b15060`（7,890,639 B），step21 三行断言 PASS、
step26 hint PASS（dump 命中，logcat 兜底仅 selftest 夹具覆盖）。
TV 部署：round-041~043 无记录，电视当前仍为 round-011 APK。
