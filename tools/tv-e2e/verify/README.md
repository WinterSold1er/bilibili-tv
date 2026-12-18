# tools/tv-e2e/verify — 4003 确定性复现与降级验证脚本

针对 TCL tcl_m7642（adb serial `127.0.0.1:15555`）上 bilitv `com.wintersold1er.bilitv`
的「解码失败（4003 族）确定性触发 + 自动降级验证」。

## 脚本

### repro4003.sh — 确定性触发 4003（解码族错误）
一键把 App 带到确定性失败的播放场景并断言解码族错误发生：

```bash
tools/tv-e2e/tvlock.sh tools/tv-e2e/verify/repro4003.sh            # 默认候选：BV1rp4y1e745 4K120 HDR10《文字大战》
tools/tv-e2e/tvlock.sh tools/tv-e2e/verify/repro4003.sh --via history   # 历史记录入口（视频已播过一次后更稳）
BV=... TITLE=... KW=... tools/tv-e2e/tvlock.sh tools/tv-e2e/verify/repro4003.sh   # 覆盖候选视频
```

- 默认候选 **BV1rp4y1e745**「B站首支4K 120FPS HDR10影片《文字大战》」：4K@120fps HEVC
  Main10 需要 3,888,000 blocks/s，超设备 OMX.MS.HEVC.Decoder 声明上限 2,088,960 约 1.86 倍，
  且 app capBitOfCodec 不分 Main/Main10 profile → 必选此轨送厂商解码器 → 预期确定性解码失败。
- **搜索可达性（host 侧 API 实测，2026-12-13）**：默认序(totalrank)搜 `4K 120FPS HDR10`
  目标在第 2 页第 14（需深滚动+懒加载）；**切「播放多」排序 chip（order=click）后目标居
  首页第 1**（numPages 50→5）。app 排序 chips = {totalrank, pubdate, click}（SORT_ORDERS），
  第三个 chip 文案含「播放」。脚本三级策略：默认序 → 播放多 chip → 深滚动(72 位)兜底。
- 关键词含空格：搜索键盘仅 A-Z/0-9（无空格键），脚本按空格分段键入，空格走
  KEYCODE_SPACE(62)；逐段 dump 校验。
- 备选：`BV=BV1ts4y1u7qA TITLE=黑神话 KW=4K120`（4K120 HDR 黑神话）、
  `BV=BV15z4y1Z734 TITLE=地球Online KW=4KHDR`（4K HDR30 Main10 纯 profile 测试）。
- 证据（`$TV_EVID_DIR/repro-<ts>/`，默认 /tmp/e2e-verify）：
  metrics 前/中/后快照、每步 uiautomator dump、截图（非播放态）、导航轨迹日志。
- 退出码：0=解码族错误已复现（metrics diff 出现新 errcode 条目）；1=未复现/环境失败（打印可读原因）。

### verify_fallback.sh — 降级恢复验证（须在 repro4003.sh 复现成功后跑）
断言 App 自动降级并恢复播放：

```bash
tools/tv-e2e/tvlock.sh tools/tv-e2e/verify/verify_fallback.sh           # 内部先调 repro4003.sh
tools/tv-e2e/tvlock.sh tools/tv-e2e/verify/verify_fallback.sh --skip-repro  # 复用刚跑过的复现态
```

#### 断言模型（r5 诚实化改造，2026-12-15）

本固件（TCL tcl_m7642）上「用户可见降级提示」的 UI 捕获**结构性受限**：提示胶囊
仅存活 ≈1.85s（PlayerActivity.java:11847 showHint 1600ms + :930 250ms 淡出→GONE），
而 uiautomator dump 周期实测 3.5-4s（r4 实测 15 帧全零文本）。**抓不到提示 ≠ 机制
没触发**。因此把「用户可见提示」与「机制触发证据」拆成两条独立断言，分开报告，
绝不互相顶替：

| 断言 | 内容 | 判定 |
|---|---|---|
| **A** | 用户可见降级提示：UI dump（repro 失败帧+级联密集帧+观察窗密集帧）含「播放解码异常/正在切换编码/已切换…/已降档…/软解」之一 | 捕获→PASS；未捕获→**UNVERIFIED(CAPTURE_LIMITED)**（如实输出受限原因）。⚠ 绝不因抓不到判 FAIL，也绝不拿 A2 顶替判 PASS |
| **A2** | 降级**机制**证据（`a2_cascade.py`，r5 ts 批次规则）：media.metrics before/after diff（repro 源为主 + fb 窗并集），以失败条目（首个 video+errcode）的 ts 为基准——**核心**：同 pid 第二个视频解码器实例（ts ≥ 失败 ts；同秒 AVC 尝试实测存在）标注同档换编码/降档换分辨率/同规格重准备；**辅助**：音频重准备/音频轨重建（ts **严格** > 失败 ts——同秒音频条目是初始设置批次，旧「latency 即重准备」判据会把初始音频误标，实测 repro-20261215-164811 假阳性已修） | 有核心或辅助证据→PASS；有源零证据→FAIL；源缺失→UNVERIFIED。⚠ 这是「机制触发」证据，不是「用户可见提示」证据 |
| **B** | 无最终错误页。锚点（r5 扩展）：「播放解码失败」（app 降档穷尽 showError）+「播放失败」/「ERROR_CODE_」（ExoPlayer 通用错误页，实测形态「播放失败：错误码 1004(ERROR_CODE_FAILED_RUNTIME_CHECK)｜重试」——旧锚点漏检，repro-20261215-164811 实锤）。证据源：**B源1**=repro 级联帧（at-failure+cascade+live）∪ **B源2**=观察窗帧，任一命中即 FAIL | 两源皆无→PASS；任一有→FAIL |
| **C** | 播放连续性。主路径=进度秒推进（tv_time_current），但本固件 bottom_bar 在播放中/唤醒/暂停**三态均不进 dump**（固件 accessibility 层限制，showMenu 置 VISIBLE 仍不现，实测三轮）——进度秒路径在本设备结构性不可用，**有效主判据=播放连续性探针**：间隔 20s 双采样 AudioTrack started + app CPU%，双 started 且任一 CPU>5%→PASS（cont-probe.tsv） | 进度推进或探针过→PASS；两路皆否→FAIL |
| D | （加分项，单独报告不计入判定）fb 窗 metrics diff 新 codec 实例条目 | 仅报告 |

#### VERDICT 语义（为什么不能叫纯 PASS）

| VERDICT | 退出码 | 条件 | 含义 |
|---|---|---|---|
| `PASS` | 0 | A/A2/B/C 全过 | 提示捕获 + 机制证据 + 无终态页 + 播放连续，全证据 |
| `PASS_WITH_UNVERIFIED_A` | 2 | A2/B/C 全过，A 未捕获 | 机制触发有确定性证据，但「用户确实看到提示」未验证（本固件常态）。**不能叫纯 PASS：A 的证据不存在**（提示窗 1.85s < dump 周期 3.5-4s） |
| `PASS_WITH_UNVERIFIED_A2` | 2 | A 捕获到但 A2 无 metrics 证据 | 矛盾态：UI 直接证据在、机制证据缺——按未完全验证处理 |
| `UNVERIFIED` | 2 | A 未捕获且 A2 源缺失（B/C 可能仍过） | 机制与提示均无证据，不得当 PASS |
| `FAIL` | 1 | B 终态错误页 / C 播放未恢复 / A2=FAIL 且 A 未捕获 | 确定性失败（要上报 App 的缺陷证据） |

证据存 `$TV_EVID_DIR/fallback-<ts>/`（含 `a2-evaluate.txt`、`cont-probe.tsv`）。
stdout 输出 `VERDICT=`/`EXPLANATION=`/`EVID_DIR=` 机读行。
acceptance.sh 阶段 4 映射：`PASS_WITH_UNVERIFIED_A*` → 阶段记 **UNVERIFIED**
（code `FB_A_CAPTURE_LIMITED`/`FB_A2_EVIDENCE_GAP`），不记 PASS。

#### a2_cascade.py — A2 证据评估器（可离线单测）

```bash
python3 tools/tv-e2e/verify/a2_cascade.py --repro-dir <repro证据目录> \
  [--fb-start <fb-start.txt> --fb-end <fb-end.txt>]
# 退出码 0=PASS 1=FAIL 2=UNVERIFIED；末行 A2=<状态>，证据行 A2 证据: ...
```

`--skip-repro` 复用复现态时级联多发生在**复现阶段**、fb 窗 diff 常为空
（实测 fallback-20261215-163605），故 repro 的 metrics-before/after/poll diff
是 A2 主证据源；fb 窗 diff 取并集覆盖「级联晚触发」。

r5 离线基准（4 会话实测，判据修订依据）：

| 会话 | 形态 | 新判据 | 旧判据 |
|---|---|---|---|
| repro-20261215-162656（r4） | HEVC败→AVC败(+1s)→音频重准备，软解救回 | PASS（核心+2辅助） | PASS |
| repro-20261215-164608 | HEVC败→AVC败(同秒)→aac重准备(+1s) | PASS（核心 ts≥ 规则+辅助） | PASS |
| repro-20261215-164709 | HEVC败→AVC败(+1s)→aac(+1s) | PASS | PASS |
| repro-20261215-164811 | HEVC败后**无任何新记录**，数秒后 ExoPlayer 1004 终态页 | **FAIL**（正确） | **PASS（假阳性**：初始 aac 带 latency 被误标为重准备） |

## 已知边缘（如实记录）

- **视频播完收尾态 vs C 判 FAIL**（实测 fallback-20261215-164039）：`--skip-repro`
  复用很老的会话时，视频可能在观察窗/探针窗内恰好播完——音频停+CPU 0+无新
  metrics 条目，探针未过 → C=FAIL。这是诚实测量，但根因是「播完收尾」而非
  「降级失败」；脚本在探针失败路径输出上下文诊断（pid/resumed/无新 prepare）
  供人工定性，判定不放宽。验收链中阶段 4 紧跟阶段 3 新复现会话（视频数分钟
  龄 ≪ 片长），不会踩此边缘。

## 已知设备约束（脚本已适配）
- logcat 被固件阻断（0 行）→ 证据通道只有 `dumpsys media.metrics` + `uiautomator dump`。
- 播放中 screencap 全黑（HWC 限制）→ 播放态不靠截图判定；非播放态才截图。
- media.metrics 含跨天历史条目 → errcode 断言必须用「运行前快照 vs 运行后」diff，不能全量 grep。
- 4003 实际形态（2026-12-13 04:39 实测）：`codec=OMX.MS.HEVC.Decoder width=3840 height=2160
  mime=video/hevc errcode=-1879048188(=0x90000004) errstate=STARTED`。
- PlayerActivity exported=false、无 deep-link scheme → 只能 UI 导航（搜索/历史）或投屏直链。
- 搜索页联想行 tap 只移焦，需再按 DPAD_CENTER(23)；搜索结果偶发「加载失败」重按 23 恢复。
- `adb shell input text` 只支持 ASCII → 搜索关键词必须是 ASCII（标题中文靠 dump 匹配定位）。
- 设备无 root：/data/data 不可读，App 清晰度设置无法直接读 → 若 4K 档未开，复现会失败并提示。

## 运行前置
1. 隧道通：`ssh -f -N -L 15555:192.168.15.126:5555 weather && adb connect 127.0.0.1:15555`
   （IP 漂移时用 `tools/tv-e2e/tvhealth.sh` 诊断；跳板机扫描命令见团队记录）。
2. App 已登录大会员（4K/HDR 轨需要登录态；未登录 playurl 只回 ≤480P）。
3. App 清晰度设置建议为 4K（脚本会检测实际播放分辨率并在非 4K 时给出提示）。
4. 所有设备操作经 tvlock.sh 串行化（脚本自带锁自守护：未持锁时自动在锁下重入）。