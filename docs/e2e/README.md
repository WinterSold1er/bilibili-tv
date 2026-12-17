# bilibili-tv 模拟器 E2E 验收流程与目录约定

本项目在 redroid 模拟器（`emulator-5556`，Android 13）上执行全功能 E2E 巡检，
以「轮次（round）」为单位累积证据，循环推进直至无新增缺陷，最终产出验收报告。

## 1. 目录约定

```
tools/emulator-e2e/          # E2E 工具链（自包含，运行时不依赖 tools/tv-e2e/）
  run_round.py               #   轮次驱动：18 步巡检（00 准备 + 01–17 功能面）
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
  FINAL_ACCEPTANCE_REPORT.md # 【最终】全项目验收报告（所有轮次收敛后产出）
  EVIDENCE_INDEX.md          # 【最终】证据总索引（跨轮次证据定位）
```

约定要点：

- `--out` 指向的轮次目录**已存在且非空则拒绝写入**（防混轮）；此前预跑/草稿轮与被拒版本
  一律不入仓库。
- 旧电视工具链 `tools/tv-e2e/` 语义仅作承鉴，不入库、不被模拟器工具链引用。
- 构建日志、诊断脚本等 `/tmp` 产物不入库；需要留档的证据放入轮次目录 `evidence/`。

## 2. 运行方式

```bash
# 全量 18 步（含 00 准备步），先装 APK 再开轮（sha256/version 写入证据）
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

1. **跑轮**：完整 18 步，产物落 `rounds/round-NNN/`；
2. **对比**：`is_new=true` 的缺陷即本轮新增缺陷（App/工具/环境分类）；
3. **诊断**：新增 App 缺陷先做独立根因诊断（对照实验 + 日志实证）再下修复结论；
4. **修复**：修复提交带缺陷编号，单元测试覆盖；工具链缺陷修工具链并过 selftest；
5. **回归**：下一轮带 `--known-defects` 复跑，确认旧缺陷消失、无新增缺陷；
6. **推送**：每轮结束将轮次目录与对应修复提交推送 `origin main`（不 force、不改史）。

**收敛条件**：连续一轮 0 新增缺陷且全部已知缺陷修复验证通过 → 产出
`docs/e2e/FINAL_ACCEPTANCE_REPORT.md`（验收结论）与 `docs/e2e/EVIDENCE_INDEX.md`（证据索引）。

## 5. 轮次记录

| 轮次 | 日期 | 结果 | 新增缺陷 | 报告 |
|---|---|---|---|---|
| round-001 | 2026-12-17 | FAIL（P15/F1/U2，断言 P86/F1/U3，exit 1） | EMU-08-pixel-diff-（搜索接口缺 buvid3 触发风控 412） | [REPORT.md](rounds/round-001/REPORT.md) |
| round-002 | 2026-12-17 | UNVERIFIED（P17/F0/U1，断言 P89/F0/U1，exit 0；唯一 U=step03 数据态） | 0（EMU-08 修复验证通过：step08 MEANDIFF 0.874→23.422；step13 保活修复验证通过） | [REPORT.md](rounds/round-002/REPORT.md) |
| round-003 | 2026-12-17 | UNVERIFIED（P16/F0/U2，断言 P88/F0/U2，exit 0；U=step03 数据态 + step12 网络缓冲加载态） | 0（最终工具链复核轮，selftest 246/246） | [REPORT.md](rounds/round-003/REPORT.md) |

**最终判定（round-002/003 连续两轮 0 新增缺陷，收敛）**：**通过**——0 未解决缺陷。
详见 [FINAL_ACCEPTANCE_REPORT.md](FINAL_ACCEPTANCE_REPORT.md)（最终验收报告）与
[EVIDENCE_INDEX.md](EVIDENCE_INDEX.md)（证据总索引）；构建/部署佐证见
[evidence/build-and-tests.md](evidence/build-and-tests.md) 与
[evidence/tv-deploy-round2.md](evidence/tv-deploy-round2.md)。