# bilibili-tv 模拟器全功能 E2E 最终验收报告

> **最终验收判定：通过。**
> 三轮正式巡检（round-001/002/003）完成「发现缺陷 → 根因诊断 → 修复 → 回归验证」闭环：
> round-002 与 round-003 **连续两轮 `defects.json = []`（0 新增缺陷）**，满足
> `docs/e2e/README.md` 第 4 节收敛条件；唯一 App 缺陷 **EMU-08-pixel-diff-** 已修复并
> 连续两轮验证通过，**0 未解决缺陷**。两项 UNVERIFIED（step03 服务端气泡数据态、
> round-003 step12 网络缓冲加载态）为环境/数据态如实记录，不计为 App 缺陷。
> 本报告全部数字逐项对照各轮磁盘产物（summary.json / defects.json / results.jsonl /
> REPORT.md / evidence）核对；构建与部署佐证见 `evidence/build-and-tests.md`、
> `evidence/tv-deploy-round2.md`。日期：2026-12-17（Asia/Shanghai）。

## 1. 目标与结论

**目标**：在 redroid 模拟器上对 bilibili-tv（TV 版哔哩哔哩第三方客户端）执行 18 步
全功能 E2E 巡检，循环推进「跑轮 → 缺陷对比 → 诊断 → 修复 → 回归」，直至一轮巡检
无新增缺陷，产出最终验收报告与证据索引。

**结论**：

| 判定项 | 结果 |
|---|---|
| 巡检轮次 | 3 轮正式轮（round-001 FAIL → round-002/003 收敛） |
| 未解决缺陷 | **0**（EMU-08-pixel-diff- 修复验证通过；round-002/003 连续 0 新增） |
| 最终两轮判定 | round-002：PASS 17/FAIL 0/U1（断言 P89/F0/U1，exit 0）；round-003：PASS 16/FAIL 0/U2（断言 P88/F0/U2，exit 0） |
| 最终 APK | sha256 `8b126cbf8608051a5317fe007d8d6a09b3688b4137c7160124140d2d8fcaeb94`（0.10.0-beta / 10010） |
| UNVERIFIED 项 | 2 项，均为环境/数据态如实记录（§6），非缺陷 |
| 电视侧 | Round-2 APK 已按用户指示静默部署（零测试，§7） |

## 2. 验收环境

| 项 | 值 |
|---|---|
| 设备 | `emulator-5556`（redroid13_x86_64，Android 13 / SDK 33），1280x720 @ 240dpi（scale=1.25，设计画布 1024x576），adb root |
| 设备锁 | `/tmp/emulator-e2e-emulator-5556.lock` 独占；全程未触碰 emulator-5554 |
| 包 | `com.wintersold1er.bilitv`，uid 10093；登录态 uname=lsCoco（`bilitv_auth.xml` 三轮运行前后逐字节一致，全程未退出登录） |
| APK | `app/build/outputs/apk/release/app-release.apk`，7,682,868 B，versionName=0.10.0-beta，versionCode=10010 |
| 签名 | BiliTV 发布签名，证书 SHA-256 `639e4d9d…88eb5c`（round-001 用包 `87daec90…` 7,682,637 B；round-002/003 用包 `8b126cbf…`） |
| 网络 | api.bilibili.com 可达（各轮 step00 ping 0 丢包）；round-003 step12 出现网络缓冲波动（§6.2） |

## 3. 构建与测试质量门（round-002/003 所测包）

- **单元测试**：`./gradlew test --rerun-tasks` → debug / release 双变体各 **33 测试类 /
  389 用例 / 0 failures / 0 errors / 0 skipped**（375 基线 + AuthSessionCookieTest 14 例）。
- **构建洁净扫描**：解压 APK 扫 3 dex + 0 so + resources.arsc，插桩关键字
  `INSTRUMENT|instrLog|instrument4003|FAULT-INJECT` **0 命中**（各轮 step00 build_clean
  PASS，`evidence/00-apk-info.txt` 留档）；测试类/junit/mockito/robolectric/espresso
  混入扫描 **0 命中**。
- **APK 修复代码探针**：classes3.dex 中检出 `appendBuvid3Fallback`、
  `containsCookieKey`、`search page failed: `——确认 EMU-08 修复与可观测性日志已编入
  release 包。
- **四重一致性**：每轮 step00 核验本地源 APK == 设备已装 base.apk == evidence 留档 ==
  summary 记录 sha256（均 `8b126cbf…`）。
- 命令、日志路径与逐项数据：`evidence/build-and-tests.md`。

## 4. 工具链与审查摘要

**工具链**（`tools/emulator-e2e/`，自包含）：run_round.py（18 步轮次驱动）+
pngstat.py（像素断言）+ README/BASELINE。安全与诚实机制：

- **独占设备锁**（flock，防并发污染）；**红线内置**（禁退出登录/禁弹窗按确定/
  step09 只读/step04 禁 OK/禁 POWER/仅指定 serial）；
- **动态几何**（按设计画布 1024x576 比例换算，不硬编码分辨率）+ 弹窗守卫 + **逐页截图**
  （每步截图+dump+断言 TSV+日志）；
- **诚实判据**：UNVERIFIED 绝不写 PASS、加载态先判不判假黑屏、rid 口径菜单断言、
  metrics 内容指纹差集分级判据、缺陷/新缺陷对比（`--known-defects`）；
- **自测**：`run_round.py --selftest` **246/246**、`pngstat.py --selftest` **12/12**
  （最终交付时重跑复核通过）。

**多轮 adversarial review 摘要**（reviewer 只认 diff 与实跑日志）：

| 阶段 | 审查 | 结果 |
|---|---|---|
| 工具链初版（round-001 前） | reviewer-1…6 多轮（累计修复：幂等锁释放、弹窗复验、菜单判别、加载态分流、卡片留证、VOD 探针、上屏校验、metrics 指纹等） | reviewer-6 定向复核 **APPROVE**（selftest 207/207，随 8ffa8b0 提交） |
| step13 保活修复（harness-5）+ reviewer-8 三缺陷整改（harness-6：shr 失败语义/参数校验/线程生命周期） | reviewer-8 REJECT 三条 → 全修（selftest 218→246） | reviewer-9 定向复核 **APPROVE**（其两处非阻断文档措辞瑕疵已随本次提交修正） |
| App：EMU-08 修复（AuthSession buvid3 回退 + onError 日志 + 14 例单测） | reviewer-7 定向审查 | **APPROVE** |

App 与工具链的最终审查状态均为 APPROVE，无未处置 REJECT 项。

## 5. 轮次总表

| 轮次 | APK | 步骤 P/F/U | 断言 P/F/U | exit | overall | 新增缺陷 | 说明 |
|---|---|---|---|---|---|---|---|
| round-001 | `87daec90…`（7,682,637 B） | 15/1/2 | 86/1/3 | 1 | FAIL | **1**（EMU-08-pixel-diff-） | step08 搜索 412 风控；step03 数据态 U；step13 工具链假 U（后续修复） |
| round-002 | `8b126cbf…`（7,682,868 B） | 17/0/1 | 89/0/1 | 0 | UNVERIFIED | **0** | EMU-08 修复验证 PASS（23.422）；step13 保活修复验证 PASS（轮次 1）；唯一 U=step03 数据态 |
| round-003 | `8b126cbf…`（同一包） | 16/0/2 | 88/0/2 | 0 | UNVERIFIED | **0** | 最终工具链复核轮；step08 PASS（21.626）、step13 PASS（轮次 3）；U=step03 数据态 + step12 网络缓冲加载态 |

**收敛**：round-002 与 round-003 连续两轮 0 新增缺陷、已知缺陷 0 复现 → 循环终止，
产出本报告。各轮详情见 `rounds/round-001/REPORT.md`、`rounds/round-002/REPORT.md`、
`rounds/round-003/REPORT.md`。

## 6. 缺陷台账

### 6.1 EMU-08-pixel-diff-（App 缺陷，已修复并验证）

| 阶段 | 内容 |
|---|---|
| 发现 | round-001 step08「搜索关键词结果」FAIL：pixel_diff MEANDIFF=0.874 < 1.5（changedfrac=0.0099，结果区无内容）；缺陷登记 `rounds/round-001/defects.json`（is_new=true，severity=medium） |
| 根因诊断 | 独立对照实验（/tmp/search-diag/，主机 curl 同网络路径）：B 站 `/x/web-interface/search/type` 对「登录态但缺 `buvid3` cookie」的请求**概率性风控 HTTP 412**。App 登录后 Cookie 由 `AuthSession.getCookieHeader()` 从 auth prefs 拼装，而该 prefs 常态无 buvid3 键（实际存于 `Prefs.buvid3()`）。**实测：无 buvid3 合计 9/15（≈60%）被封；带 buvid3 0/11 全部 200**；Referer 必需、WBI 签名非因素、square 接口风控宽松（解释历史「间歇失败」）。onError 静默丢弃 reason 导致 logcat 无痕迹 |
| 修复 | `AuthSession.getCookieHeader()` 缺 buvid3 时回退 `Prefs.buvid3()`（纯函数 `appendBuvid3Fallback`/`containsCookieKey`：不伪造、不重复、不出空值）；`SearchActivity.onError` 补 `Log.w` 记 reason（不含凭据）；新增 `AuthSessionCookieTest` 14 例；reviewer-7 APPROVE；单测 389×2 全绿 |
| 验证 | round-002 step08 PASS（MEANDIFF=23.422 ≥ 1.5）；round-003 step08 PASS（21.626 ≥ 1.5）——连续两轮无间歇失败，`--known-defects` 对比 0 复现；APK 探针确认修复代码在包 |

### 6.2 基线已修缺陷（round-001 之前，概述）

- **4003/1004 解码失败**：PlayerActivity 错误路由/回退会话/降级原因收口 + 复位点补齐 +
  质量阶梯可观测（commit 94d39ed；新增 5 个测试类）。
- **历史/收藏画布**：HistFavBase/activity_histfav.xml 画布几何修复（1024x576 比例换算，
  去除硬编码）+ 文案整改（同 commit）。
- 两项均随 94d39ed 提交（375 例双变体全绿），round-001 起巡检未复现。

### 6.3 工具链缺陷与环境 UNVERIFIED（分列，不计为 App 缺陷）

| 类别 | 项 | 处置 |
|---|---|---|
| 工具链缺陷 | round-001 step13 假 UNVERIFIED（菜单 3s 自动隐藏 vs dump 2–5s，三轮快照全 miss） | harness-5 保活修复 + harness-6 reviewer-8 三整改；round-002 PASS（轮次 1）、round-003 PASS（轮次 3）验证闭环 |
| 环境/数据态 | round-002/003 step03 气泡入口不存在（服务端数据驱动） | 如实 UNVERIFIED，非缺陷（§6.4） |
| 环境 | round-003 step12 播放加载缓冲（网络 stall） | 如实 UNVERIFIED，非缺陷（§6.4）；同步骤 round-002 重试后 PASS 证明链路可用 |

### 6.4 UNVERIFIED 项说明（如实记录，不判缺陷）

1. **step03 气泡「历史/收藏」入口**（三轮均 U）：当前服务端气泡行数据不含该气泡——
   「入口不存在 ≠ 入口坏」；dump 留档（03-bubbles.xml）。入口页本身已由 step05/06
   （在追→历史收藏页、收藏模式切换）全 PASS 覆盖。
2. **round-003 step12 VOD 播放**（U）：两帧近纯黑（mean=0.146）但 logcat 切片
   BUFFERING 19 处、playback_metrics 新增 72 条（含 OMX.google.aac/h264.decoder 解码
   会话）——判网络缓冲加载态，按 H4 不判 App 黑屏。
3. **round-001 step13**（曾 U）：工具链缺陷（非 App），已由保活修复闭环（§6.3）。

## 7. 电视推送记录（部署不测试）

用户指示（2026-12-17 20:20）：「我开电视了，你每完成一个版本都推到电视。但是别在
电视进行测试。」Round-2 APK `8b126cbf…` 已于 **2026-12-17 20:40:33** 静默部署到 TCL
电视（系统 PackageInstaller 服务，非 adb install）：电视换 IP 后重建隧道定向重连；
安装前后 lastUpdateTime `2026-12-15 19:04:30 → 2026-12-17 20:40:33`；拉回 base.apk
sha256 与签名（`639e4d9d…88eb5c`）均与本地目标一致；**全程零 UI 操作、零电视测试**。
详见 `evidence/tv-deploy-round2.md`。

## 8. 残余风险与局限

1. **服务端不可控**：B 站 search/type 风控为服务端概率行为；本修复以 buvid3 补齐将
   实测封禁率从 ≈60% 降至 0/11，但无法从客户端保证服务端永不风控（onError 日志已
   补，复发可在 logcat 直接定位）。
2. **step03 入口不可实测**：气泡入口依赖服务端数据配置，数据变化前该步恒 UNVERIFIED；
   入口页面功能已由 step05/06 覆盖。
3. **播放链对网络敏感**：round-003 step12 加载态波动说明模拟器网络环境下 VOD 起播
   存在偶发缓冲；加载态判据已能如实区分，不产生假 FAIL。
4. **单设备验收**：正式轮均在 emulator-5556 执行；电视侧按用户指示仅部署未测试。
5. **保活键语义依赖源码现状**：step13/14 保活基于当前 PlayerActivity 菜单实现
   （3s 自动隐藏、DPAD_UP 两态语义）；若播放器菜单实现变更需重估（README/BASELINE
   已注记）。
6. **推荐 feed 数据态**：step11–14 内容来自服务端推荐（跨轮不保证同一内容），已用
   形态探针与 rid 口径断言规避内容耦合。

## 9. 可复现命令

```bash
# 构建与单测（389×2 全绿）
./gradlew test --rerun-tasks
./gradlew assembleRelease

# 工具链自测（提交前必须全绿：246/246 与 12/12）
python3 tools/emulator-e2e/run_round.py --selftest
python3 tools/emulator-e2e/pngstat.py --selftest

# 正式轮巡检（含上一轮缺陷对比；--out 目录已存在且非空则拒绝，防混轮）
python3 tools/emulator-e2e/run_round.py --serial emulator-5556 \
  --out docs/e2e/rounds/round-NNN \
  --apk app/build/outputs/apk/release/app-release.apk \
  --known-defects docs/e2e/rounds/round-(N-1)/defects.json

# 部分步骤/干跑
python3 tools/emulator-e2e/run_round.py --list          # 看步骤计划（不碰设备）
python3 tools/emulator-e2e/run_round.py --only 00,08    # 指定步骤
```

## 10. 证据索引与提交链

- **证据总索引**：`docs/e2e/EVIDENCE_INDEX.md`（逐轮目录结构与关键文件定位）。
- **轮次报告**：`rounds/round-001/REPORT.md`、`rounds/round-002/REPORT.md`、
  `rounds/round-003/REPORT.md`。
- **佐证文档**：`evidence/build-and-tests.md`（构建/测试/洁净扫描/APK 探针）、
  `evidence/tv-deploy-round2.md`（电视部署，脱敏）。
- **GitHub 提交链**（origin=WinterSold1er/bilibili-tv，main）：
  1. `94d39ed` fix(player,histfav): 4003/1004 解码失败自动降级 + 历史收藏画布修复
  2. `8ffa8b0` feat(e2e): 模拟器全功能 E2E 工具链 + 第 1 轮巡检证据（EMU-08）
  3. 本次交付（按序三个提交）：`fix(search)` EMU-08 修复与单测 → `fix(e2e)` step13
     保活与工具链整改 → `docs(e2e)` 第 2/3 轮报告 + 最终验收报告与证据清单
     （各提交完整 hash 以 `git log origin/main` 为准；本次提交即本报告的落盘提交）。