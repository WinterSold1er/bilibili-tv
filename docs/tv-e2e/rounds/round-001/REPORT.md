# 电视全功能端到端 E2E 第 1 轮巡检报告

- 日期：2026-12-18（Asia/Shanghai）
- 设备：TCL `tcl_m7642`（Android 9，1920×1080，无 root；adb `127.0.0.1:15555`，经跳板机 `weather` 的 SSH 隧道 → 电视 `192.168.15.127:5555`）
- App：`com.wintersold1er.bilitv` `0.10.0-beta` / versionCode `10010`，TV 上安装 APK sha256 `8b126cbf8608051a5317fe007d8d6a09b3688b4137c7160124140d2d8fcaeb94`
- 状态：第 1 轮完成（存在 1 项环境/服务侧阻塞，未宣称通过）；证据已入库 `docs/tv-e2e/rounds/round-001/`

## 1. 结论摘要

| 阶段 | 结果 | 说明 |
|---|---|---|
| stage 0 channel | PASS | 跳板机/隧道/adb device 正常 |
| stage 1 build-clean | PASS | 扫描 4 个 dex/so/arsc，插桩关键字 0 命中；APK sha 核验一致 |
| stage 2 login-state | PASS | 个人中心 `lsCoco`、年度大会员至 2027-04-28 |
| stage 3 repro-4003 | **FAIL (REPRO_NOT_FOUND)** | 两轮尝试均 2/3：前两次成功、第 3 次失败；失败 run 无任何新增 media.metrics 记录（无解码器实例）；未伪造通过 |
| stage 4 fallback | SKIPPED | 依赖 stage 3 PASS，不满足 |
| stage 5 sweep（`--deep`，18 步） | **UNVERIFIED (SWEEP_PARTIAL)** | **PASS=15 / FAIL=0 / UNVERIFIED=3**：step03（数据态无历史/收藏气泡）、step13/14（播放期间 uiautomator 0 文本，结构性失明） |
| stage 6 summary | PASS | `ACCEPTANCE_RESULT.json` 已生成；总体判定由阶段 0–5 决定 → `FAIL (REPRO_NOT_FOUND)` |

- **18 步全功能巡检无 FAIL**，无新增崩溃（限定 dropbox 通道；crash 缓冲被固件阻断）。
- 本轮发现的确定性缺陷均为**测试工具缺陷**（见 §4），已在 `tools/tv-e2e/verify/repro4003.sh` 修复并留 diff；**尚未发现可归因于 App 的缺陷**。
- **未解决阻塞**：4003 复现的第 3 次连续尝试稳定失败（成功后约 25–30 分钟恢复），现象为 4K HEVC 播放完全未起播（无 AudioTrack/无解码器/无 media.metrics 新记录）；疑似 B 站服务端 4K/大会员并发播放或风控限流（见 §5），需要服务侧/换账号/等待冷却复核，**不得把 2/3 当 3/3**。

## 2. 本轮执行与证据

命令（首轮全链，`/tmp/tv-e2e-goal/acceptance-001`，产物已复制到本目录）：

```bash
TV_TARGET_HOST=192.168.15.127 TV_ADB_SERIAL=127.0.0.1:15555 \
  tools/tv-e2e/acceptance.sh --out /tmp/tv-e2e-goal/acceptance-001
```

续跑 stage 3 两轮：

```bash
TV_TARGET_HOST=192.168.15.127 TV_ADB_SERIAL=127.0.0.1:15555 \
  tools/tv-e2e/acceptance.sh --only 3 --out /tmp/tv-e2e-goal/acceptance-001
```

证据索引（均在本目录）：

| 路径 | 内容 |
|---|---|
| `acceptance/ACCEPTANCE_RESULT.json` | 首轮全链结构化结果（overall FAIL） |
| `acceptance/stages/stage-0{0..6}.json` | 各阶段判定、耗时、证据引用 |
| `acceptance/logs/` | 各阶段完整日志、stage3 三次 run 日志（第一轮 19:52–19:58 与重试轮 20:20–20:26） |
| `acceptance/e2e-verify/repro-*` | 每次 repro-4003 的 `metrics-before/poll-*/after`、`am-start.log`、UI dump、`cascade-timeline.tsv`/`live-timeline.tsv` |
| `acceptance/evidence/` | 构建洁净哈希、登录态 dump（`login-profile.xml` 等） |
| `sweep/summary.json` / `sweep/summary.tsv` | 18 步汇总（P15/F0/U3） |
| `sweep/asserts/*.tsv` | 每步逐条断言结果 |
| `sweep/deep/` | `--deep` 文本/状态断言用 uiautomator dump |
| `sweep/01-*.png … 17-*.png` | 每步截图（播放中截图全黑/10,595 B 属固件 HWC 限制，不作断言） |
| `sweep/evidence/` | 崩溃基线、build scan、step11/12 metrics 前后快照等 |
| `repro-fix/repro4003.patch` / `.before` | repro4003.sh 修复 diff 与修复前备份 |

## 3. 18 步全功能巡检明细（`--deep`）

| 步骤 | 页面/流程 | 判定 | P/F/U | 耗时 | 说明 |
|---|---|---|---:|---:|---|
| 00 | 冷启动+体检+崩溃基线 | PASS | 5/0/0 | 24s | 设备在线、MainActivity、版本 0.10.0-beta、构建洁净、dropbox 基线 0 |
| 01 | 首页默认页（推荐） | PASS | 4/0/0 | 73s | 冷启动默认页+数据加载 |
| 02 | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 101s | 焦点右移切页 |
| 03 | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 120s | 当前数据态无该气泡入口；入口不存在≠入口坏 |
| 04 | 气泡行账号→我的覆盖页 | PASS | 6/0/0 | 174s | 进入覆盖页只读断言；未按 OK（避免登出风险） |
| 05 | 历史页 | PASS | 4/0/0 | 207s | 首页「在追」→「我的常看」→ HistoryActivity |
| 06 | 收藏页（收藏模式） | PASS | 8/0/0 | 252s | rail 切到「我的收藏」、计数/结构断言 |
| 07 | 搜索页初始态 | PASS | 5/0/0 | 273s | 含软键盘区域像素启发式 |
| 08 | 搜索页关键词搜索 | PASS | 4/0/0 | 305s | `mv` 输入 + ENTER + 结果 |
| 09 | 分区管理页 | PASS | 4/0/0 | 364s | 只读，未点 OK 启停 |
| 10 | 直播广场页 | PASS | 4/0/0 | 390s | 顶栏直播入口 |
| 11 | 直播广场→直播间进入 | PASS | 3/0/0 | 461s | PlayerActivity 前台 + metrics 新增解码记录 |
| 12 | VOD 播放（首页首卡） | PASS | 3/0/0 | 528s | metrics 新增解码记录 |
| 13 | 播放器控制条唤出 | UNVERIFIED | 2/0/1 | 592s | 播放期间 uiautomator dump 0 文本（结构性失明）；不判 FAIL |
| 14 | 播放器设置面板 | UNVERIFIED | 2/0/1 | 660s | 同 step13 根因，无法引导 tap 「设置」；不判 FAIL |
| 15 | 关于页 | PASS | 4/0/0 | 709s | 顶栏个人中心→覆盖页下滚→关于我们 |
| 16 | 用户协议页 | PASS | 4/0/0 | 758s | 只读；未点 OK |
| 17 | 首页 BACK 退出确认弹窗 | PASS | 5/0/0 | 796s | BACK 取消关闭；未点确定（确定=退出 App） |

总计 18 步：PASS 15 / FAIL 0 / UNVERIFIED 3。UNVERIFIED 的 3 项已如实保留，不视为通过。

## 4. 本轮发现的缺陷与修复（测试工具）

### H1（已修复）repro4003.sh 在 4K 起播观察窗内盲发 DPAD_CENTER 可能暂停已自动起播的播放器

- 位置：`tools/tv-e2e/verify/repro4003.sh` 约 600 行「起播观察」段。
- 旧逻辑：进入 `PlayerActivity` 后 `sleep T_PLAY(12s)`，只在 `dumpsys media.metrics | tail -40` 中找 `OMX.MS.(HEVC|AVC).Decoder`；找不到即打印「未见硬解实例起播…」并发送 `DPAD_CENTER(keycode 23)`，再等 12s 后开始 120s 观察窗。
- 问题证据：`dumpsys audio` 播放器事件历史显示 App 自动起播约 1–2s 就创建 AudioTrack 并 `state:started`，随后在脚本发送 DPAD_CENTER 的同一时刻变为 `state:paused`：
  - 19:54:31:084 new AudioTrack piid 4311 → 19:54:31:148 `state:started` → **19:54:42:584 `state:paused`**（旧脚本 DPAD_CENTER 时刻）
  - 19:55:58:031 new AudioTrack piid 4319 → 19:55:59:230 `state:started` → **19:56:14:952 `state:paused`**
  - 20:53/20:56 同型。
- 由于 4003 errcode 出现前 media.metrics 本来就没有新记录，旧判据会把「已经自动起播」误判为「封面预览态未起播」，再用 OK 把播放暂停，之后观察窗自然永无 errcode。这是测试工具的判据缺陷，不是 App 缺陷。
- 修复：增加 `app_audio_started()`（按 `dumpsys package` 的 `userId` 匹配 `dumpsys audio` 的 `u/pid:<uid>/... state:started`），在 `T_PLAY` 秒内每秒判定；检测到已起播则**绝不发送 DPAD_CENTER**；仅无音频活动时才发送手动起播并等待。PASS 判据不变（仍必须检测到新增 errcode）。
- 另：在 `search` 入口前增加首页就绪等待（最多 8×1.5s 直到 dump 到「搜索」锚点）与 SearchActivity 复点重试，消除冷启动后首页顶栏数据尚未渲染导致的假 FAIL（实测 20:45 一次）。

修复 diff：`repro-fix/repro4003.patch`；`bash -n tools/tv-e2e/verify/repro4003.sh` 通过。

> 修复后验证：于 21:24 的失败窗口（阻塞期）执行仍失败（无 AudioTrack，属环境阻塞而非旧暂停缺陷）；待 B 站 4K 请求恢复后需再跑 3/3 验证。

### H2（已修复）冷启动首页数据未就绪导致搜索入口导航偶发误判

- 现象：2026-12-18 20:45 诊断 run 中 `dump 未见搜索入口→兜底 tap(158,66)` 后未进入 `SearchActivity`，脚本 fail。
- 修复：`ui_home.xml` 的「搜索」锚点等待/重试 + 未进 SearchActivity 时补点一次（见上 diff）。App 侧无异常证据。

### App 缺陷排查

- 本轮 18 步巡检 0 FAIL；登录态/大会员态正常；build-clean；无新增 dropbox 崩溃记录。
- 未发现可归因于 App 的确定性缺陷；stage3 阻塞的归因见 §5，不臆断为 App 缺陷。

## 5. stage 3 repro-4003 第 3 次失败分析（环境阻塞，待解）

### 观测事实

1. 4003 复现的 PASS 判据是：本次 run 期间 `dumpsys media.metrics` 出现**新增** `errcode=-1879048191`（0x90000001）记录，且 codec 为 `OMX.MS.HEVC.Decoder` / `OMX.MS.AVC.Decoder`，分辨率 `3840×1920`，`errstate=STARTED`。成功 run 的新增条数与时间：
   - `repro-20261218-195224`（19:53:52 PASS）：2 条新 errcode
   - `repro-20261218-195352`（19:55:21 PASS）：2 条
   - `repro-20261218-195521`（第 3 次 19:58:31 FAIL）：**0 条**（metrics 文件大小前后完全一致 37,625 B；Submissions 1381→1381）
   - 重试轮 `repro-20261218-202003`（20:21:32 PASS，HINT_SEEN=播放解码异常|已切换）、`repro-20261218-202132`（20:23:40 PASS）；`repro-20261218-202340`（20:26:45 FAIL）：0 条新记录（Submissions 1401→1401）
   - 手工诊断 20:13 FAIL、20:50 PASS、20:52 PASS、20:53/20:56/21:02/21:24 均 FAIL（失败均无新增 metrics 记录）。
2. 失败 run 中 `PlayerActivity` 确实在前台，但播放完全没有进入解码：部分失败 run 连 App 的 AudioTrack 都未创建（`dumpsys audio` 无 `uid 10076` 新 AudioTrack；仅 `requestAudioFocus` 来自 `PlayerActivity$7`），部分失败 run 有 AudioTrack 但同样没有解码器 metrics；`onResume` 已请求音频焦点。
3. 成功 run 在 `PlayerActivity` 进入后约 1–2s 即出现 4K HEVC/AVC 解码器并产生 errcode；失败 run 等待 120s 也没有任何解码器实例。
4. 模式（三组独立观测）：
   - 19:53/19:55 成功 → 19:56 起失败；
   - 20:20/20:21（重试轮实际 20:21:32 / 20:23:40）成功 → 20:23 起失败；
   - 20:50/20:52 成功 → 20:53 起失败（包括换备用 4K 候选 `BV=BV1ts4y1u7qA TITLE=黑神话` 也失败）；
   - 之后 20:56、21:02、21:24 都失败；20:13 诊断失败。成功对之间约 26–29 分钟；失败 attempt 之后约 25 分钟内不复成功（21:24 距 20:52 已 31 分钟仍失败，因 21:02 的失败可能重新计时）。
5. 同期普通视频（720P/1080P，非 4K）播放正常：18 步 sweep 的 step11/12 均 PASS，且 metrics 出现 1920×1032 HEVC 或 1440×1080 AVC 的新增记录；仅 4K 播放被阻塞。
6. 电视登录态正常：每次失败后打开个人中心仍显示 `lsCoco`、`年度大会员 至 2027-04-28`；排除「被钳回 720P 的非 VIP 路径」（`AuthSession.isVip()` 为真）。`Prefs.quality` 无法直接读（无 root），但成功 run 证明 4K 档偏好为 120 且未被持久改成 720（普通季至少从 4K 轨道起播才会出现 3840×1920 errcode；设备无其它 4K 源）。

### 推断

- 非每视频限制（换 `BV1ts4y1u7qA` 同样失败）；非 App 登录/大会员态失效；非简单随机网络抖动（连续 4 次以上失败且总在固定 2 次成功之后）；最可能是 **B 站服务端/账号维度的 4K 播放频率/并发限制（或入口页 playurl 风控）**，在成功播放 2 次后拒绝/挂起 4K 流请求，约 25 分钟后恢复；也可能是 TV 厂商解码服务在两次 4K HEVC 硬解失败（errcode）后的恢复期。
- 因为 TV 无 root、logcat 被固件阻断，无法直接读取 playurl HTTP 响应；只能从「无音轨/无解码器/无 media.metrics 新记录」+ 时间窗模式判定。**未将 2/3 伪造成 3/3**；该阻塞应如实记为环境/外部服务限制，待进一步验证（换账号/冷却 25+ 分钟无失败请求后再尝试/服务端日志）。

## 6. 设备固有限制（TV 特有，已在脚本内建模）

- logcat 被固件阻断 → 无 logcat 断言，只有 `dumpsys media.metrics`、`dumpsys audio`、dropbox（受限）、uiautomator dump、activity 栈。
- 播放期间 uiautomator dump 仅 0 个文本节点（step13/14 因此 UNVERIFIED）；播放中 screencap 全黑（HWC），不能作视觉断言。
- `PlayerActivity` 不可 exported 直接 `am start`；只能 UI 导航。
- 禁 POWER/登出/退出确认确定等红线已遵守。
- 首页冷启动需 ≥2s 数据加载（看家狗 `app.orchard.tv` 会在 force-stop 后短暂抢占，脚本按 6s 静置）。

## 7. 下一轮（Round 2）计划

1. 等待 4K 冷却/服务恢复（期间不再发 4K playurl），用修复后的 `repro4003.sh` 验证 3/3 连续 PASS；若仍受阻，记录证据并升级为外部阻塞，不伪造。
2. stage 3 PASS 后执行 stage 4（`verify_fallback.sh` 降级阶梯 A/A2/B/C）与 stage 6 汇总。
3. 在 18 步之外补细节巡检（按 `docs`/源码覆盖：播放器清晰度/倍速/选集/搜索历史与结果详情/直播聊天/关于与协议细节等，可在限制内验证的项）。
4. 所有轮次结果与证据推送到 GitHub；重复巡检直至一轮无新增缺陷。
