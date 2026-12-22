# tools/tv-e2e/ACCEPTANCE.md — 一键验收链（acceptance.sh）

针对 TCL `tcl_m7642`（adb serial `127.0.0.1:15555`，经 weather 跳板 ssh 隧道）上
bilitv `com.wintersold1er.bilitv` 的**设备恢复后端到端验收编排**。把
`tvconnect.sh` / 构建洁净性核对 / 登录态检查 / `verify/repro4003.sh` /
`verify/verify_fallback.sh` / `sweeps/sweep.sh` 串成一条可中断、可续跑、
结果结构化的链。**复用既有工具链，本脚本不重造任何设备原语。**

## 一条命令

```bash
tools/tv-e2e/acceptance.sh                 # 全链（阶段 0–6），默认输出 /tmp/acceptance-<时间戳>/
```

设备不可达时它会停在阶段 0 并给出 `BLOCKED_DEVICE`（退出码 3）——先按
`tvconnect.sh` 的诊断恢复通道（常见：现场唤醒 weather 跳板机；电视待机需
**物理遥控器**唤醒），然后续跑：

```bash
tools/tv-e2e/acceptance.sh --from 1 --out /tmp/acceptance-<原时间戳>/
```

### 常用变体

```bash
tools/tv-e2e/acceptance.sh --no-sweep              # 跳过 18 步巡检（快验 4003 修复）
tools/tv-e2e/acceptance.sh --only 3                # 只跑 4003 复现（仍过阶段 0 门禁）
tools/tv-e2e/acceptance.sh --from 4 --out <dir>    # 续跑降级验证（需同目录且阶段 3 已 PASS）
tools/tv-e2e/acceptance.sh --only 6 --out <dir>    # 只重新汇总既有 fragment（纯本地，免门禁）
tools/tv-e2e/acceptance.sh --serial 127.0.0.1:15555 --out /tmp/acc-x
```

- `--from <0-6>` 续跑 / `--only <0-6>` 单阶段（互斥）；阶段 0 是**门禁**：
  任何涉及设备的运行都会先执行通道恢复，失败即 `BLOCKED_DEVICE` 中止。
  `--only 6` / `--from 6` 为纯本地汇总，免门禁。
- 续跑请复用同一 `--out` 目录：各阶段 fragment 落在 `<out>/stages/stage-NN.json`，
  汇总时合并；未重跑的阶段沿用既有 fragment。
- 输出目录默认 `/tmp/acceptance-<时间戳>/`；所有证据（APK 留档、dump、metrics、
  巡检轮次）都收在目录内，可整目录归档。

## 阶段设计与检查内容

| 阶段 | slug | 检查什么 | 工具 | 判定来源 |
|---|---|---|---|---|
| 0 | channel | ssh 隧道 + adb 通道恢复 | `tvconnect.sh` | rc=0→PASS；否则 BLOCKED |
| 1 | build-clean | 已装 APK 无验证插桩（硬门槛） | `pm path`→pull→sha256→解压 dex/arsc/so→`grep -c` | 命中→FAIL(DIRTY_BUILD) 中止；拿不到证据→UNVERIFIED |
| 2 | login-state | 个人中心存在 `lsCoco`（登录态） | `tvlaunch`+`tvdump`（仅 tap 入口/BACK） | 见到→PASS；否则 UNVERIFIED（继续） |
| 3 | repro-4003 | 4K HEVC 解码族错误（典型 4003）确定性复现，**连续 3/3** | `verify/repro4003.sh` | 3/3→PASS；否则 FAIL(REPRO_NOT_FOUND) |
| 4 | fallback | 降级阶梯：A 用户可见提示文案（本固件捕获受限，未捕获=UNVERIFIED 不判 FAIL）/ A2 metrics 级联机制证据 / B 无终态错误页 / C 播放连续性（进度秒或连续性探针） | `verify/verify_fallback.sh --skip-repro` + `verify/a2_cascade.py` | 透传其 VERDICT（PASS_WITH_UNVERIFIED_A* → 本阶段 UNVERIFIED，不记 PASS）；依赖阶段 3 PASS |
| 5 | sweep | 18 步全功能巡检（deep 文本断言） | `sweeps/sweep.sh --deep` | SUMMARY 行映射（见下） |
| 6 | summary | 合并结果 + 人类可读摘要 | 本脚本 | 汇报器，不参与总判定 |

### 阶段 1 细节（为什么必须解压再 grep）

APK 是 zip，dex 通常 deflate 压缩存储——**直接 grep APK 二进体会漏检**。流程：
`pm path` 取 base.apk 路径 → `adb pull` 留档到 `evidence/app-base.apk` →
`sha256sum` 写入 `evidence/build-clean.sha256` → python zipfile 把
`.dex` / `resources.arsc` / `.so` 解压到 `evidence/build-scan/` →
对关键字清单 `ACCEPT_DIRTY_KEYWORDS`（默认 `INSTRUMENT|instrLog|instrument4003|FAULT-INJECT`）
逐关键字 `grep -ac` 汇总命中行数。**命中 >0 → `FAIL(DIRTY_BUILD)` 并中止全链**
（后续阶段记 SKIPPED）——绝不在插桩构建上出任何验收结论。与 sweep.sh 00 步的
内置检查同一策略（sweep 的关键字清单是其自有默认，本阶段是其超集）。

### 阶段 2 细节（登录态的安全边界）

- 只允许两种设备交互：tap 主页 dump 中找到的「个人中心/我的」入口 + 一次 BACK 退出。
- **严禁**向个人中心/「我的」覆盖页发送 OK（覆盖页无登出钮，但含登录/「我的资产」/
  「权益中心」/「直播广场」等可交互入口，仅只读核验后一次 BACK），
  **严禁**点首页用户卡「退出登录」（`btn_logout`）或退出弹窗「确定」——
  登录凭据清掉不可恢复（2026-12-13 团队记录）。
- 查不到 `lsCoco`（dump 失败 / 无锚点 / 未见文案）→ `UNVERIFIED(LOGIN_UNVERIFIED)`，
  **不中止**后续阶段，但整体判定封顶 UNVERIFIED，需人工复核。

### 阶段 3 细节（诚实复现，不追假阳性）

最多跑 3 次 `repro4003.sh`，**3/3 全部成功才 PASS**；首次失败即早停
（「连续 3 次」判据已破，继续重试只会把偶发当确定性）→ `FAIL(REPRO_NOT_FOUND)`。
每次尝试的证据目录（`evidence/e2e-verify/repro-<ts>/`，含 metrics 前/后快照与
errcode diff 源文件、逐步 uiautomator dump）逐次记录在 fragment 与阶段日志。

### 阶段 5 细节

`sweep.sh` 内部对每个设备操作自持 `tvlock`（与其他成员共享电视），因此本阶段
**不加外层锁**（避免整轮巡检长期霸锁）。轮次目录固定落在
`<out>/sweep-round/`（已存在则自动加时间戳后缀，防混轮）。判定映射：
SUMMARY 行 `FAIL>0 → FAIL(SWEEP_STEPS)`；否则 `UNVERIFIED>0 → UNVERIFIED(SWEEP_PARTIAL)`；
否则 `PASS`。sweep rc 异常（非 0/1）或无 SUMMARY 行 → `UNVERIFIED(SWEEP_ERROR)`。

## 判定语义表（诚实铁律）

每个阶段只能是以下五种之一；**证据拿不到一律 UNVERIFIED，绝不当 PASS**：

| 判定 | 含义 | 对总判定的影响 |
|---|---|---|
| `PASS` | 有正面证据且断言通过 | 不降级 |
| `FAIL` | 有实锤负面证据（插桩命中/复现失败/降级断言失败/巡检步骤 FAIL） | 整体 FAIL |
| `UNVERIFIED` | 证据通道缺失/结果不可解析——**不是通过，也不是失败** | 整体封顶 UNVERIFIED |
| `SKIPPED` | 未执行（`--no-sweep`、依赖失败 `DEP_REPRO_FAILED`、门禁阻断） | 不降级（依赖方的判定已体现） |
| `BLOCKED` | 设备/通道不可用，未接触设备 | 整体 BLOCKED，非零退出 |

总判定优先级：`BLOCKED > FAIL > UNVERIFIED > PASS`（只由阶段 0–5 决定；阶段 6 是汇报器）。

### 总退出码

| 退出码 | 含义 |
|---|---|
| 0 | 整体 PASS |
| 1 | 整体 FAIL（App/设备层面的实锤失败，如 DIRTY_BUILD / REPRO_NOT_FOUND / 降级断言失败 / 巡检 FAIL） |
| 2 | 整体 UNVERIFIED（证据不足） |
| 3 | BLOCKED_DEVICE（阶段 0 通道失败） |
| 4 | 参数错误（含 serial 指向 emulator-5554/5556 的硬拒绝） |
| 5 | **验收脚本自身 bug**——stderr 有 `ACCEPTANCE SCRIPT ERROR` 横幅；本次判定不可引用，是 harness 问题不是 App 问题 |

子命令失败一律显式捕获 rc，因此退出码 5 只会来自脚本自身缺陷/未预期异常；
看到退出码 5 先怀疑 `acceptance.sh`，用 `bash -x` 复跑定位。

## 每类失败怎么处置

| 现象 | 处置 |
|---|---|
| 阶段 0 `BLOCKED_DEVICE` | 看 `<out>/logs/stage-00-channel.log` 的诊断证据链。跳板机离线→现场唤醒 weather；电视待机→**物理遥控器**唤醒（严禁 adb 发键/POWER，待机后网络 adb 已断，任何键都送不进去）。恢复后 `--from 1 --out <同目录>` |
| 阶段 1 `DIRTY_BUILD` | 设备上装了验证插桩包。部署干净 release 包后 `--from 1` 重跑。中止是有意设计：插桩构建上的一切结论无效 |
| 阶段 1 `BUILD_UNVERIFIED` | App 未安装 / pull 失败 / APK 非法 zip。先确认部署，再 `--only 1` 补验 |
| 阶段 2 `LOGIN_UNVERIFIED` | 人工看 `<out>/evidence/login-*.xml` 与 stage-02 日志确认是未登录还是 dump 通道异常。⚠ 复核时**严禁点退出登录** |
| 阶段 3 `REPRO_NOT_FOUND` | 看逐次 run 日志：素材未命中问题轨（4K 档未开？`/data` 不可读时清晰度设置无法直读）、设备状态异常、搜索锚点失效。复核后 `--from 3`。不要连跑赌假阳性 |
| 阶段 4 `FALLBACK_ASSERT` | 降级链路真失败（B 终态错误页 / C 播放未恢复 / A2 无机制证据且 A 未捕获，逐项在 stage-04 日志）——这是要上报 App 的缺陷证据 |
| 阶段 4 `FB_A_CAPTURE_LIMITED` | 机制证据全过（A2/B/C）但用户可见提示未捕获（本固件提示窗 ≈1.85s < dump 周期 3.5-4s）——**不是 App 缺陷**，是取证通道限制；机制触发≠用户看到提示，故记 UNVERIFIED 不记 PASS |
| 阶段 4 `SKIPPED(DEP_REPRO_FAILED)` | 阶段 3 未 PASS 时的有意跳过；先修阶段 3 |
| 阶段 5 `SWEEP_STEPS` / `SWEEP_PARTIAL` | 看 `<out>/sweep-round/summary.tsv` 逐步明细；UNVERIFIED 步骤多为证据通道缺失（如 logcat 被固件阻断），逐项人工定性 |
| 退出码 5 | 脚本自身 bug：带 `ACCEPTANCE SCRIPT ERROR` 横幅与行号，`bash -x` 复跑，修 harness 后重跑 |

## 安全铁律（本脚本硬约束）

1. **所有设备操作经 `tvlock.sh`** 串行化（阶段 0 通道恢复不操作设备 UI，按
   `tvconnect.sh` 约定无需锁；阶段 5 由 sweep.sh 内部逐操作自锁）。
2. **禁止 `adb kill-server`**（会连带打断 redroid 容器隧道）；禁止 `adb install`。
3. **绝对禁止 `keyevent 26`（POWER）及任何待机/关机键**——历史事故：POWER 使电视
   待机并切断网络 adb，远程无法唤醒，失联 8 小时。本脚本全文不发送任何键，
   仅阶段 2 使用 `tvtap.sh <x> <y>` 与 `tvkey.sh BACK`。
4. **不碰 emulator-5554 / emulator-5556**（redroid 容器）：`--serial` 传
   `emulator-*` / `*:5554` / `*:5556` 直接拒绝（退出码 4）；所有 adb 命令显式
   `-s "$TV_ADB_SERIAL"`（仅 `adb devices` 只读列表例外，不选中设备）。

## 常见坑（tcl_m7642 实测，详见 tv-e2e/README.md）

1. **logcat 被固件阻断**：注入日志读不回、crash 缓冲恒 0 字节。任何「0 行日志/无
   FATAL」都不构成健康证据（`tvlib.sh probe_logcat` 阳性对照）。崩溃取证走 dropbox
   （`tvcrash.sh`），解码诊断走 `dumpsys media.metrics`。
2. **播放中 screencap 全黑**（HWC overlay 不被捕获，mean≈0.25/255）：播放态断言一律
   走 View 层 dump（`tvdump.sh`）/ metrics，不依赖截图。
3. **POWER 断网**（见安全铁律 3）：黑屏判据用播放中截图，不用 POWER 键。
4. **PNG banner 污染**：`adb exec-out screencap -p` 输出前部有 44–45 字节固件 banner，
   `tvscreen.sh` 已按 PNG 魔数剥离；自行取图时注意校验魔数。
5. **无 root 只读边界**：`/data/data/...`、`/data/tombstones/`、`/data/anr` 不可读；
   App 私有数据/清晰度设置无法直读（4K 档是否开启只能靠 metrics 实际分辨率反推）。
6. **media.metrics 含跨天历史条目**：errcode 断言必须用「运行前快照 vs 运行后」diff，
   不能全量 grep（`repro4003.sh new_errcodes` 即此实现）。
7. **clash-meta TUN 伪造应答**：本机 TUN 劫持 192.168.15.0/24，ping 电视 IP 得
   0.3ms 假应答、TCP 5555 握手本地完成，但 adb 数据永不通。禁止用本机
   ping/TCP 结果判断电视可达性；唯一有效判据是隧道 serial 上的 adb state。
8. **uiautomator dump 噪音**：dump 前打印 `mkdir: '/data/local/tmp/dalvik-cache':
   Permission denied` 属预期，以文件是否生成为准。
9. **`adb input text` 只支持 ASCII**：搜索关键词须 ASCII，中文标题靠 dump 匹配定位；
   键盘无空格键，空格走 KEYCODE_SPACE(62) 分段键入。
10. **搜索联想行 tap 只移焦**：需再按 DPAD_CENTER(23)；`repro4003.sh` 已内置处理。

## 与既有脚本的接口衔接

| 衔接点 | 约定 |
|---|---|
| `TV_ADB_SERIAL` | 本脚本解析 `--serial`/`$TV_ADB_SERIAL` 后 **export**，所有子脚本显式 `-s` 该值 |
| `TV_EVID_DIR` | 默认设为 `<out>/e2e-verify` 并 export（repro/fallback 证据收进验收目录）；用户显式设置时尊重 |
| `TV_LOCK_FILE` / `TV_LOCK_TIMEOUT` | 透传 `tvlock.sh`（默认 `/tmp/tv-device.lock`，600s）；自测时可指向临时锁文件 |
| `TV_LOCK_HELD` | `tvlock.sh` 向子命令 export；`repro4003.sh`/`verify_fallback.sh` 据此避免重入锁（本脚本已用 tvlock 包裹它们，不会死锁） |
| `ACCEPT_DIRTY_KEYWORDS` | 阶段 1 插桩关键字清单（`|` 分隔），默认含 sweep 三关键字 + `FAULT-INJECT` |
| `BV` / `TITLE` / `KW` | 透传 `repro4003.sh` 候选视频覆盖（备选：`BV1ts4y1u7qA` 黑神话 / `BV15z4y1Z734` 地球Online） |
| 子脚本退出码 | `tvconnect` 0/1/2；`repro4003` 0/1；`verify_fallback` 0=PASS/1=FAIL/2=UNVERIFIED 系（PASS_WITH_UNVERIFIED_A、PASS_WITH_UNVERIFIED_A2、UNVERIFIED）+ stdout `VERDICT=`/`EXPLANATION=`/`EVID_DIR=` 行；`sweep` 0/1/3 + stdout `SUMMARY` 行——本脚本全部显式捕获映射，绝不把子脚本异常 rc 当判定 |
| 结果结构 | `<out>/ACCEPTANCE_RESULT.json`（schema `tv-acceptance-v1`）：`overall{verdict,code,why,exit_code}` + `stages[]{stage,name,verdict,code,started_at,ended_at,duration_s,log,evidence[],notes}` |

## 离线自测（无设备时）

不碰真设备的失败路径自测（假 ssh/假 adb shim + 假 serial，详见团队记录；核心断言）：

```bash
# 1) 语法 + 帮助
bash -n tools/tv-e2e/acceptance.sh && tools/tv-e2e/acceptance.sh --help

# 2) 模拟器 serial 硬拒绝（退出码必须 4）
tools/tv-e2e/acceptance.sh --serial emulator-5554; echo "rc=$?"

# 3) 跳板不可达 → BLOCKED_DEVICE（退出码必须 3，且绝不静默成功）
#    用假 ssh（rc=255）+ 假 adb shim + TV_LOCK_FILE 指临时文件，
#    PATH 前置 shim 目录后运行 --out /tmp/acc-selftest-blocked

# 4) 假设备全链（FAKE_ADB_DIRTY=1 → 阶段 1 DIRTY_BUILD 中止；
#    干净 → 阶段 2/3 UNVERIFIED/REPRO_NOT_FOUND 诚实失败，退出码非零）
#    shim 的 adb 调用日志必须：无 emulator-5554/5556、无 kill-server、无 keyevent 26
```

真实执行记录（2026-12-13 离线自测）见 worker-acceptance 回报；自测 shim 属临时
脚手架，不入库。
