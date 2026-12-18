# bilibili-tv 实机验收报告（TCL tcl_m7642 · 2026-12-15 最终版）

- 报告生成：2026-12-15 晚（worker-final-report；在 18:25:28 最终验收汇总之后生成）
- 取代：2026-12-13 旧版报告（本版所有数字均重新对照磁盘证据文件核对，非转述）
- 对象：bilitv `com.wintersold1er.bilitv` v0.10.0-beta（versionCode 10010）
- 被测包：sha256 `15529f24d9f266a791e9ae5149ad3b232d5daf32bad0bbcd56501a6bb133efee`（7,681,213 字节，零插桩，2026-12-15 17:22:44 部署上机）
- 证据根目录：`/tmp/acceptance-20261215-174227/`（正式验收）、`/tmp/acceptance-20261215-164546/`（旧包对照）、`/tmp/deploy-1004/`（部署+1004 复验）、`/tmp/e2e-verify/`（历次复现会话）
- 设备 serial：`127.0.0.1:15555`（weather 跳板隧道）；电视终态：系统主页 `com.tcl.cyberui/.MainActivity`，app 后台存活，登录态保留

---

## 1. 结论摘要

### 1.1 一句话结论

**最终判定：`UNVERIFIED`（exit 2）——无 FAIL，但存在 2 个 UNVERIFIED 阶段，按判定纪律不得视为通过。**
UNVERIFIED 的语义是「证据不足/未执行」：它既不是通过，也不是失败，更不蕴含缺陷存在；
只有 FAIL 才表示验证到了反面证据。两项缺陷修复（4003 降级阶梯、1004 泄漏路由）均已在真机上取得
**机制级确定性证据**；未验证项全部来自**固件/环境结构性限制**（提示胶囊捕获窗口、播放器 dump 失明、
服务端气泡数据）与一个**候选真缺陷**（搜索接口间歇性加载失败，未定因），而非修复本身失效。

最终判定文件：`/tmp/acceptance-20261215-174227/ACCEPTANCE_RESULT.json`
（`overall.verdict=UNVERIFIED`，`overall.code=FB_A_CAPTURE_LIMITED`，`exit_code=2`，
generated_at `2026-12-15T18:25:28+08:00`）。
run1（17:42 首跑，sweep 判据未修时）总判定为 `FAIL`（`SWEEP_STEPS`，exit 1），已留档于
`run1-preserved/ACCEPTANCE_RESULT.json`；18:12 以 `--from 5` 续跑修好判据后的巡检轮，产出上表最终判定。

### 1.2 能宣称什么（每条均有磁盘证据，索引见 §5）

1. **4003 解码族错误在真机确定性复现 3/3**（阶段 3 PASS）：errcode `-1879048191`（=0x90000001），
   `OMX.MS.HEVC.Decoder` 与 `OMX.MS.AVC.Decoder` 双族 3840x1920、errstate=STARTED；素材 BV1rp4y1e745。
2. **修复后不再出现 1004 终态错误页，且级联恢复机制真实生效**：
   - 新包真机 6 会话复验，4/4 有效会话 39 个 dump 帧终态锚点（1004/ERROR_CODE/播放失败/播放解码失败/错误码）全 0，
     全部级联恢复播放（PlayerActivity 存活 + CPU 活跃 + audiotrack/aac 记录）；
   - 旧包对照会话同素材同 errcode 出现「播放失败：错误码 1004(ERROR_CODE_FAILED_RUNTIME_CHECK)」终态页（硬证据 dump 在案）；
   - 降级验证 A2（metrics 级联：同档换编码 HEVC→AVC）/ B（无终态错误页）/ C（播放连续性）PASS。
3. **18 步全功能巡检首次完整跑完**：最终轮 15 PASS / 0 FAIL / 3 UNVERIFIED（三个 UNVERIFIED 均为
   结构性/环境性原因：03 服务端气泡数据无入口、13/14 播放器 dump 失明）。
4. **构建与测试洁净**：发布包零插桩（4 关键字全 0）、部署包 pull 回验一致、单测 31 类 / 369 用例 / 0 失败。
5. **登录态 lsCoco 全程保留**（大会员至 2027-04-28；只 dump 未点退出登录）。

### 1.3 不能宣称什么

1. **不能宣称「用户可见降级提示胶囊出现过」**——阶段 4 A 项 UNVERIFIED：本固件提示胶囊窗口 ≈1.85s
   < uiautomator dump 周期 3.5-4s，结构性捕获受限。机制触发 ≠ 用户看到提示，不得记纯 PASS。
2. **不能宣称巡检 18/18 全绿**——03/13/14 三步 UNVERIFIED（见 §4.2）。
3. **不能宣称搜索接口稳定**——间歇性「加载失败，按确定重试」为候选真缺陷，未定因（§3 D6）。
4. **不能宣称级联终点已完全定性**（纯软解 vs 级联早停）——固件阻断 app 日志，只能证明「无新硬解条目 +
   播放恢复」，不能证明最终由哪个解码器出帧。
5. **不能宣称修复已提交**——修复代码、测试与 tools/ 全部未 git commit（§3.7）。

---

## 2. 环境与设备事实

### 2.1 设备

| 项 | 值 | 来源 |
|---|---|---|
| 机型 | TCL `tcl_m7642` | `tools/tv-e2e/README.md` |
| Android 版本 | Android 9 | 同上 |
| 固件 | `V8-T652T01-LF1V446` | README（dropbox 崩溃样本交叉印证） |
| 分辨率 | 1920x1080 | README |
| root | **无**（`/data/data`、`/data/tombstones`、`/data/anr`、`dmesg` 均 Permission denied） | README 已知坑 |
| 安装约束 | 固件硬禁 `adb install`（install_switch_flag=0）；必须走 TCL PackageInstallerService（本日部署实证：`am startservice com.tcl.packageinstaller.service.renew.PackageInstallerService`） | `/tmp/deploy-1004/vectr-report.txt` |
| 并发约束 | 本机另有 emulator-5554/5556 两个 redroid，禁止触碰；所有设备操作经 `tvlock.sh` 串行 | README |

### 2.2 通道拓扑（本日全程可达）

```
本机(192.168.0.0/24, clash-meta TUN)
   │  ssh -f -N -L 15555:192.168.15.126:5555 weather
   ▼
weather 跳板机（Windows，Tailscale）
   ▼
电视 192.168.15.126:5555    adb serial = 127.0.0.1:15555
```

- weather 跳板机是本机到电视网段的唯一通路；它睡眠则隧道断。
- 电视待机后网络 adb 彻底断（offline/端口关闭/ARP 老化）且 **adb 侧发不进任何唤醒键，只能物理唤醒**——
  跳板机与电视任一侧未恢复，通道均不可达，两者需分别现场恢复。
- 本日（12-15）通道全程可用：阶段 0 PASS（18:12:13，1s 内恢复）。

### 2.3 证据通道形态（决定一切判据设计，tcl_m7642 实测）

| 通道 | 状态 | 含义 |
|---|---|---|
| logcat | **固件阻断**（阳性对照注入读不回；crash 缓冲恒 0 字节） | 任何 FATAL/ERROR 计数无证据效力；「0 行」≠健康。搜索缺陷因此无法根因定位 |
| screencap | 非播放页正常；**播放中全黑**（HWC overlay 不被捕获，mean≈0.25/255） | 播放态取证只能用 tvdump/tvmetrics；深色主题页面截图 mean 可低至 ~4，黑屏判据须按亮度重构（pngstat check_luma） |
| dropbox | 可用（全文可打印） | 唯一崩溃取证通道 |
| media.metrics | 可用（本机型唯一解码诊断通道） | 4003/1004 errcode 的唯一取证通道；**含跨天历史且有结算周期**，必须快照 diff、会话结算后读取 |
| uiautomator dump | 可用，但**对本固件播放器 UI 结构性失明**（播放期间 0 文本节点；`tv_time_current` 等控件不可达） | 非播放页 UI 取证可靠；播放器内菜单/面板断言不可行（巡检 13/14 UNVERIFIED 的根因）。注意：dump 仅反映 View 层节点状态，受 dump 周期限制，瞬时弹窗（如降级提示胶囊）不保证捕获，须与 metrics 互证而非绝对替代 |

### 2.4 禁用事项（工具链与本报告一致遵守）

- 禁止 `adb kill-server`（连带打断 redroid 与隧道会话）；禁止 `adb install`（固件硬禁）。
- **禁止 POWER 键（keyevent 26）**——12-13 历史事故：电视待机断网且远程无法唤醒，只能物理唤醒。本日全程未发 POWER。
- **严禁点「退出登录」**——会清双槽且不可恢复；电视端主号 lsCoco（大会员至 2027-04-28）。
  我的覆盖页/退出弹窗禁 OK；巡检中曾误触 BACK 弹出退出对话框，立即 BACK 关闭、未点确定（`/tmp/deploy-1004/vectr-report.txt` 在案）。

### 2.5 陷阱清单（历史 + 本日新增，全部实测）

1. **logcat 被固件阻断**：用 tvcrash/tvmetrics/tvdump 替代；「0 行」≠无 FATAL。
2. **播放中 screencap 全黑（HWC）**：播放步骤截图仅留档，断言一律不依赖截图。
3. **POWER 键切断网络 adb**：待机后 offline/端口关闭/ARP 老化，adb 发不进唤醒键。
4. **PNG banner 污染**：`adb exec-out screencap -p` 前部 44-45 字节固件 banner；tvscreen.sh 按魔数定位剥离。
5. **/data 不可读（无 root）**：崩溃痕迹靠 dropbox；tombstone 通道不可用。
6. **clash-meta TUN 假应答**：本机对 192.168.15.126 的 ping/TCP「通」是 TUN 内 gvisor 本地伪造
   （0.3ms 应答、物理网卡零报文）；唯一有效判据是隧道 serial 上的 adb state。
7. **media.metrics 跨天历史 + 结算周期**：断言必须「运行前快照 vs 运行后」diff，禁止全量 grep；
   且解码记录在会话结算后才入 dumpsys——播放器关闭前读取会漏（本日巡检 11/12 步因此误判，
   修复为结算后读 + 3 读 20s 轮询，`sweeps/sweep.sh` fix-sweep-metrics-settle）。
8. **APK 非字节可复现构建**：部署等价性须用内容级（解压逐文件 sha256）比对，不能只比整包 sha。
9. **tvkey/tvtap 只证明「命令已发出」**：UI 响应须另取 dump/截图/metrics 证据。
10. **uiautomator dump 前置噪音**（dalvik-cache Permission denied）：无害，以文件是否生成为准。
11. **搜索键盘无空格键**：`input text` 仅 ASCII；中文标题靠 dump 匹配定位。
12. **看家狗补位（本日实测）**：电视自带 `app.orchard.tv`（Aerial 1.76-guard，HomeGuardService
    Accessibility）在我方 App 被 force-stop 后 **~1s 补位**抢占前台；`tvlaunch.sh --cold` 已加
    静置沉降 `SETTLE=${TV_COLD_SETTLE:-6}`（默认 6s，`tvlaunch.sh:29`；10 组试验实测数据
    `/tmp/watchdog-race/`，16:04-16:1x）。巡检另有前台污染守卫（`cn.miguvideo.migutv` /
    `app.orchard.tv` 前台即中止，`sweeps/README.md` fix-sweep-guard）。
13. **搜索 API 风控（本日）**：搜索接口间歇性返回「加载失败，按确定重试」，阻塞搜索路径复现；
    `verify/repro4003.sh` 已支持 `REPRO_VIA=history` 环境变量走历史路径绕过（`repro4003.sh:26`，
    fix-search-bypass）。缺陷本身见 §3 D6。
14. **提示胶囊捕获窗口（本日实测）**：降级提示胶囊显示 ≈1.85s < dump 周期 3.5-4s，结构性无法捕获
    （阶段 4 A 项 UNVERIFIED 的根因；`/tmp/acceptance-20261215-174227/logs/stage-04-fallback.log`）。
15. **深色主题页面截图低均值**：关于页/协议页 mean≈4.3-4.6/255 属正常渲染，旧「近纯黑」判据误报
    FAIL；pngstat 黑屏判据已按亮度分布重构（check_luma，selftest 14/14）。

---

## 3. 缺陷清单

### D1【已修复 · 真机已验证（机制级）】4003 解码族错误直达错误页，无自动降级

- **现象**：4K 高帧率 HEVC 播放触发解码族错误（典型 4003 `ERROR_CODE_DECODING_FAILED`），App 死在错误页。
- **根因**（12-13 定位，本报告沿用）：候选视频码流超设备 OMX.MS.HEVC.Decoder 声明能力；media3 1.3.1
  `setEnableDecoderFallback` 只覆盖解码器初始化失败，运行时解码失败直接抛错 → 降级决策必须在应用层。
- **修复实现**（`app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java`，未提交；行号为当前工作区
  经 vectr 符号定位核对）：
  - `MAX_DECODER_FALLBACK_ACTIONS = 4`:1004（降级预算，失败入口一次消耗、级联派发不重复计数）；
    `runtimeUnstableCodecBits`:1014（运行时不稳定编码族位掩码）；
  - `isDecoderErrorCode`:3234（仅解码族 4001-4005 触发）；
    `isVideoRendererError`:3257（video/* 进阶梯，audio/* 落错误页）；
  - `handleDecoderFailureFallback`:3337（降级入口）→ 阶梯 A 同档换编码（DASH 重拉）→
    `stepDownDecoderFallback`:3397 / `nextLowerQuality`:3516（严格递减 4K→1080P→1080→720→480→360；
    PGC durl 钳 ≤720）→ 阶梯 B/C 降清晰度档 / durl·PGC 720 兜底；
  - 软解兜底诚实性：`rejectedPickReason`:3856 / `downgradeReason`:3895（三类成因分别断言，禁止文案撒谎）；
  - 文案：`app/src/main/res/values/strings_player.xml:176`（`player_decode_fallback_hint`）、
    rejected 三类 :186/:188/:190、downgraded 两类 :200/:202。
- **真机验证（本日）**：
  - 复现：阶段 3 PASS，3/3（`/tmp/acceptance-20261215-174227/e2e-verify/repro-20261215-{174250,174552,174653}/`）；
  - 降级机制：A2 PASS——`fallback-20261215-174759/a2-evaluate.txt` 核心证据「同档换编码
    rid=1082 OMX.MS.HEVC.Decoder(video/hevc)→OMX.MS.AVC.Decoder(video/avc) pid=21237」+ 音频重准备 rid=1083；
  - 单测：`PlayerQualityLadderTest` / `PlayerRejectedReasonTest` / `PlayerDowngradeReasonTest` 等（§4.5）。

### D2【已修复 · 真机已验证】1004 泄漏：ERROR_CODE_FAILED_RUNTIME_CHECK 不走降级阶梯，直达终态错误页

- **现象**：部分运行时解码失败被 media3 包成 `ERROR_CODE_FAILED_RUNTIME_CHECK`（1004，cause=
  IllegalStateException，栈帧在 MediaCodec/media3 codec adapter 内），旧代码不识别为解码族错误，
  直接显示终态错误页「播放失败：错误码 1004(ERROR_CODE_FAILED_RUNTIME_CHECK)：Unexpected runtime error」。
- **旧包硬证据**（对照会话，装的是 12-13 包 `ea5d5146…`）：
  `/tmp/acceptance-20261215-164546/e2e-verify/repro-20261215-164811/ui-at-failure.xml` 与
  `ui-cascade-01.xml`：`text="播放失败：错误码 1004(ERROR_CODE_FAILED_RUNTIME_CHECK)：Unexpected runtime error"`
  + 「重试」按钮；同会话阶段 4 `VERDICT=FAIL`（C=FAIL 播放未恢复，`logs/stage-04-fallback.log`）。
- **修复实现**：`isLeakedDecoderRuntimeError`（`PlayerActivity.java:3304`）——
  errorCode==ERROR_CODE_FAILED_RUNTIME_CHECK 且 cause 为 IllegalStateException 且栈帧命中
  `android.media.MediaCodec*` / `androidx.media3.exoplayer.mediacodec.*` → 路由进解码降级阶梯；
  生产调用点 `onPlayerError`（`PlayerActivity.java:1846`）。与 4003 分支互斥不重叠（单测钉死）。
- **审查**：reviewer-3 裁决 APPROVE（vectr note #1176）。
- **真机验证（本日，6 会话）**：见 §4.3——4/4 有效会话零终态页、全部级联恢复；对照旧包同路径产生 1004 终态页。
- **单测**：`PlayerDecoderErrorRoutingTest` 新增 6 例专测本函数（框架栈帧/媒体3适配栈帧/链上任一帧/
  非编解码栈不命中/cause 与 code 双守卫/与 4003 分支不相交）。

### D3【已修复 · 单测钉死】rejected/downgraded 文案撒谎

- 旧实现对一切 rejected 显示「设备不支持该编码硬解，已使用软解播放」，三类成因下不成立。
- 修复：纯函数 `rejectedPickReason`/`downgradeReason` 三分 + 诚实文案（strings_player.xml，见 D1）；
  单测 `PlayerRejectedReasonTest` / `PlayerDowngradeReasonTest`。

### D4/D5【已修复（工具链，历史）】logcat「0 行」假安全 / tvscreen 播放黑帧假 OK

- 阳性对照探测（tvlib probe_logcat）、tvlog 拒采（rc=3）、tvhealth 三态；tvscreen 黑帧判据
  FRAME_BLACK/SUSPECT_BLACK。本日巡检继续使用，未再出现假安全结论。

### D6【候选真缺陷 · 未定因】搜索接口间歇性「加载失败，按确定重试」

- **表现**：搜索页输入关键词后结果区不加载，弹「加载失败，按确定重试」。
- **磁盘证据**：
  - 16:19-16:20 四次 dump 原文：`/tmp/e2e-verify/repro-20261215-161948/` 的 `ui_search2.xml`、
    `ui_res_bv.xml`、`ui_res_bv_r1.xml`、`ui_res_bv_r2.xml` 均含 `text="加载失败，按确定重试"`；
  - 正式巡检 run1 步骤 08 FAIL：`sweep-round/asserts/08-search-query.asserts.tsv`——
    pixel_diff「搜索结果视觉变化」MEANDIFF=0.871（阈值 ≥1.5 未达），即搜索后结果区无视觉变化；
  - 恢复：最终轮步骤 08 PASS（18:16:40，MEANDIFF=20.262 / CHANGEDFRAC=0.2236，
    `logs/stage-05-sweep.log:149`）。
- **计数**：2 败（16:19 组 + run1-08）1 成（最终轮）——flaky，疑服务端/风控瞬态；
  18:10 人工探针复测失败一次（**checkpoint 级证据**，worker-acceptance-final note #1180，无独立文件工件 → 该次标记 UNVERIFIED）。
- **未定因**：logcat 被固件阻断，无法取服务端响应/错误码；不影响两项修复的判定（复现已改走
  `REPRO_VIA=history` 历史路径）。**作为独立缺陷候选移交后续排查。**

### D7【已修复（harness 判据，未提交）】巡检 4 处判据缺陷（run1 → run2 实证）

| # | 判据 | run1 表现 | 修复 | run2 表现 |
|---|---|---|---|---|
| 1 | pngstat 黑屏判据 | 15/16 步深色主题页面被误判 near-pure-black FAIL（mean 4.3-4.6） | check_luma 亮度分布重构 + 2 selftest 例 | 15/16 PASS（selftest 14/14，本报告生成时亲跑复核） |
| 2 | step13 播放器 dump 失明 | 控制条文案缺失记 FAIL | 失明判别：0 文本节点时记 UNVERIFIED（区分「菜单未唤出」与「通道失明」） | 13 UNVERIFIED（如实） |
| 3 | step11/12 metrics 时序 | 播放器关闭前读 metrics → 无新增记录记 UNVERIFIED | 会话结算后读 + 3 读 20s 轮询（fix-sweep-metrics-settle，`sweep.sh:478/:1197`） | 11/12 PASS（新记录第 1 读即中） |
| 4 | step14 归因文案 | — | 与 step13 同根因归因说明 | 14 UNVERIFIED（归因清晰） |

修改文件：`tools/tv-e2e/sweeps/pngstat.py`、`tools/tv-e2e/sweeps/sweep.sh`（tools/ 整体未提交）。

### 3.7 工作区状态（截至本报告生成，全部未提交）

`git status`（亲跑核对）：
- `M app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java`（D1/D2 修复）
- `M app/src/main/res/values/strings_player.xml`（诚实文案）
- `??` 4 个测试类：`PlayerQualityLadderTest` / `PlayerDecoderErrorRoutingTest` /
  `PlayerRejectedReasonTest` / `PlayerDowngradeReasonTest`
- `?? tools/`（整目录未跟踪，含本工具链与本报告）

未执行 git commit（按指令）。提交策略由 Lead 决定。

---

## 4. 验证结果

### 4.1 阶段 0-6 判定表（最终 run，`ACCEPTANCE_RESULT.json`）

| 阶段 | 名称 | 判定 | code | 时间 | 要点 |
|---|---|---|---|---|---|
| 0 | channel | PASS | — | 18:12:13-14（1s） | serial=127.0.0.1:15555 通道恢复 |
| 1 | build-clean | PASS | — | 17:42:28-29 | 扫描 4 个 dex/so/arsc，关键字 INSTRUMENT/instrLog/instrument4003/FAULT-INJECT 命中全 0；APK sha256=15529f24… |
| 2 | login-state | PASS | — | 17:42:29-50 | 个人中心 dump 确认 lsCoco 在线（evidence/login-profile.xml，含「至 2027-04-28」） |
| 3 | repro-4003 | **PASS** | — | 17:42:50-17:47:59（309s） | 4003 解码族错误连续 3 次复现，逐次证据目录在案 |
| 4 | fallback | **UNVERIFIED** | FB_A_CAPTURE_LIMITED | 17:47:59-17:51:06（187s） | A2/B/C PASS，A（提示胶囊）结构性未捕获 |
| 5 | sweep | **UNVERIFIED** | SWEEP_PARTIAL | 18:12:14-18:25:28（794s） | 无 FAIL，PASS=15 UNVERIFIED=3 |
| 6 | summary | PASS | — | 18:25:28 | ACCEPTANCE_RESULT.json 生成 |
| — | **overall** | **UNVERIFIED** | FB_A_CAPTURE_LIMITED | exit 2 | 「存在 UNVERIFIED 阶段（2 个），证据不足不得视为通过」 |

run1 对照（留档 `run1-preserved/`）：阶段 0-3/6 PASS、4 UNVERIFIED、5 **FAIL**（SWEEP_STEPS，9P/4F/5U）→ overall FAIL exit 1。

### 4.2 18 步全功能巡检表（最终轮 `sweep-round-20261215-181214/`，summary.tsv 亲核）

| 步 | slug | 最终轮 | run1 | 说明 |
|---|---|---|---|---|
| 00 | setup | PASS | PASS | 冷启动+体检+崩溃基线 |
| 01 | home-default | PASS | PASS | 首页推荐 tab |
| 02 | home-tab-walk | PASS | PASS | tab 遍历（推荐→影视→动画） |
| 03 | bubble-histfav-entry | **UNVERIFIED** | UNVERIFIED | 气泡行服务端数据驱动，当前无「历史/收藏」气泡（deep/03-bubbles.xml）；入口不存在 ≠ 入口坏 |
| 04 | bubble-mine-overlay | PASS | PASS | 个人中心覆盖页（⚠ 全程禁 OK） |
| 05 | histfav-page | PASS | PASS | 历史页（「在追」→「我的常看」路径） |
| 06 | fav-page | PASS | PASS | 收藏模式（histfav 页原位切换；FavActivity 无调用点=代码事实） |
| 07 | search-page | PASS | PASS | 搜索页初始态（含软键盘像素启发式） |
| 08 | search-query | **PASS** | **FAIL** | run1 搜索接口瞬态失败（D6）；最终轮 MEANDIFF=20.262 恢复 |
| 09 | region-manage | PASS | PASS | 分区管理（只读禁 OK） |
| 10 | live-square | PASS | PASS | 直播广场 |
| 11 | live-room | **PASS** | UNVERIFIED | metrics 结算时序修复后第 1 读即中 |
| 12 | player-vod | **PASS** | UNVERIFIED | 同上（VOD 播放，播放证据=metrics 新增记录） |
| 13 | player-menu | **UNVERIFIED** | FAIL | 播放期间 dump 对播放器 UI 结构性失明（0 文本节点，deep/13-menu.xml），无法区分「未唤出」与「失明」 |
| 14 | player-settings-panel | **UNVERIFIED** | UNVERIFIED | 与 13 同根因：dump 无「设置」项 bounds，引导 tap 不可用 |
| 15 | about-page | **PASS** | FAIL | pngstat 亮度判据重构后通过（含版本号文案断言） |
| 16 | legal-agreement | **PASS** | FAIL | 同上 |
| 17 | exit-dialog | PASS | PASS | BACK 退出确认弹窗（禁 OK，BACK 取消） |

合计（summary.json 亲核）：`{"steps": 18, "PASS": 15, "FAIL": 0, "UNVERIFIED": 3}`。

### 4.3 1004 真机复验表（新包 6 会话，`/tmp/deploy-1004/`；素材 BV1rp4y1e745，`repro4003.sh --via history`）

| 会话 | 时间 | 结果 | errcode | 终态页 | 级联/恢复证据 | 证据目录 |
|---|---|---|---|---|---|---|
| s1 | 17:25 | 有效 | -1879048191×2（HEVC4K FLUSHING + AVC4K STARTED） | 0（FATAL=0；迟查 +40s 锚点全 0） | 级联 1051-1055（aac latency n=4）；CPU 77→48%；PlayerActivity 存活 | /tmp/e2e-verify/repro-20261215-172524 |
| s2 | 17:26 | 有效 | ×2 | 0（FATAL=0/FATALPOST=0） | 级联 1056-1059；存活；audio=12 | repro-20261215-172650 |
| s3 | 17:28 | 未起播（环境性） | — | — | pid14514 零 codec/audiotrack 条目；CPU 98% 无解码器 | repro-20261215-172841 |
| s4 | 17:32 | 有效 | ×2 | 0 | 级联 1060-1064（aac n=3）；CPU 62→47%；存活；audio=12 | repro-20261215-173245 |
| s5 | 17:34 | 未起播（环境性） | — | — | pid16701 零条目；CPU 127→53% 无解码器 | repro-20261215-173434 |
| s6 | 17:39 | 有效 | ×2 | 0 | 级联 1065-1068；存活；audio=12 | repro-20261215-173902 |

成功判据 2/2 PASS（`/tmp/deploy-1004/vectr-report.txt` + `sessions-summary.tsv`）：
1. **无 1004 终态页**：4/4 有效会话 39 个 dump 帧终态锚点全 0（imm/late 迟查亦 0）；
   对照旧包 repro-20261215-164811 同路径同 errcode 产生 1004 终态页。
2. **级联恢复/合理降级**：4/4 完整级联链（HEVC4K errcode→aac→AVC4K prepare#2 errcode→aac 再 prepare）→
   无新硬解条目（软解路径）→ PlayerActivity 持续前台 + CPU 47-127% 活跃 + audiotrack 建立 + aac latency 采样。

部署事实（同目录证据）：新包本地 sha256=15529f24…（7,681,213 B）与批准值一致；签名预检 SHA1
（88:36:0F:95:AA:B5:…）与在装旧包完全相同；lastUpdateTime 2026-12-13 13:04:43 → **2026-12-15 17:22:44**
（变化确认，非返回码判据）；部署后 pm path 新目录 `com.wintersold1er.bilitv-gIv7DJNZwFD01pti1DjcYg==`，
pull 回 base.apk sha256 一致，dex 插桩 grep=0，aapt badging versionCode=10010 / versionName=0.10.0-beta。

### 4.4 4003 复现证据（阶段 3，PASS 3/3）

- 证据目录：`/tmp/acceptance-20261215-174227/e2e-verify/repro-20261215-{174250,174552,174653}/`
  （各含 metrics-before/after、cascade-timeline、ui-cascade-* dump、截图）。
- errcode 硬证据（metrics-after.txt 亲核）：`codec=OMX.MS.HEVC.Decoder mime=video/hevc 3840x1920
  errcode=-1879048191 errstate=STARTED` 与 `codec=OMX.MS.AVC.Decoder mime=video/avc 3840x1920
  errcode=-1879048191 errstate=STARTED` 成对出现（-1879048191 = 0x90000001）。
- 旧包对照会话（`/tmp/acceptance-20261215-164546/`，装 `ea5d5146…` 包）：stage-03 同样 3/3 复现
  （16:47:09/16:48:11/16:49:12），但 stage-04 `VERDICT=FAIL`（C=FAIL 播放未恢复），
  repro-164811 dump 出现 1004 终态页——即 D2 缺陷的直接对照证据。
- 口径说明：12-13 原始缺陷记录 errcode=-1879048188（0x90000004，3840x2160 HEVC）；本日复现
  errcode=-1879048191（0x90000001，3840x1920，HEVC+AVC 双族）。同属解码失败族、native 码不同；
  应用层路由依据 PlaybackException 错误码（4001-4005 族 + 泄漏 1004），不依赖 native errcode，两者均在修复覆盖内。

### 4.5 构建 / 单测 / 部署（亲核）

- 单测（`app/build/test-results/testReleaseUnitTest/TEST-*.xml`，mtime 2026-12-15 17:17）：
  **31 个测试类 / 369 用例 / 0 failures / 0 errors / 0 skipped**（awk 汇总亲跑）。
  较 12-13 旧报告的 363 例 +6，对应 D2 新增的 6 个 `isLeakedDecoderRuntimeError` 用例——一致，非矛盾。
- 发布构建：`app/build/outputs/apk/release/app-release.apk` sha256=`15529f24…`（7,681,213 B，17:10 构建），
  与验收 evidence/app-base.apk、build-clean.sha256、部署 pull 回验四处一致——sha 链闭合。
- 部署：TCL PackageInstallerService 静默安装，17:22:44 上机（§4.3）。

---

## 5. 证据索引表

可信度：**T**=真机/真实运行输出（仅表示记录真实，不代表对应断言通过） · **C**=代码/文档分析 ·
**K**=checkpoint 笔记（无独立文件工件） · **U**=未验证

| 证据项 | 路径 | 可信度 | 说明 |
|---|---|---|---|
| 最终验收判定 | `/tmp/acceptance-20261215-174227/ACCEPTANCE_RESULT.json` | T | overall UNVERIFIED exit 2；阶段 0-6 全记录 |
| run1 判定留档 | `/tmp/acceptance-20261215-174227/run1-preserved/ACCEPTANCE_RESULT.json` | T | overall FAIL SWEEP_STEPS exit 1 |
| 续跑日志 | `/tmp/acceptance-rerun.log` | T | 18:12 --from 5 续跑全程（防混轮改用新 round 目录） |
| 阶段日志 | `/tmp/acceptance-20261215-174227/logs/stage-0*.log` | T | 含 stage-04 A/B/C 逐项与 VERDICT=PASS_WITH_UNVERIFIED_A |
| 构建洁净证据 | `…/evidence/app-base.apk`、`build-clean.sha256`、`build-scan/` | T | sha256=15529f24…；4 关键字命中全 0 |
| 登录态证据 | `…/evidence/login-profile.xml`、`login-home.xml` | T | text="lsCoco"、「至 2027-04-28」 |
| 4003 复现 3 会话 | `…/e2e-verify/repro-20261215-{174250,174552,174653}/` | T | errcode=-1879048191 HEVC+AVC 对 |
| 降级验证 | `…/e2e-verify/fallback-20261215-174759/`（a2-evaluate.txt、cont-probe.tsv、ui-t0*.xml） | T | A2 核心证据 rid=1082 同档换编码；C 探针 audio×2+cpu |
| 巡检最终轮 | `…/sweep-round-20261215-181214/`（summary.tsv/json、asserts/、deep/、*.png） | T | 15P/0F/3U；03/13/14 UNVERIFIED 断言原文 |
| 巡检 run1 | `…/sweep-round/`（summary.tsv、asserts/） | T | 9P/4F/5U；08/13/15/16 FAIL 断言原文 |
| 旧包对照会话 | `/tmp/acceptance-20261215-164546/`（logs/stage-0*.log、e2e-verify/repro-20261215-164811/） | T | stage-04 FAIL（C=FAIL）；1004 终态页 dump 原文 |
| 部署+1004 复验 | `/tmp/deploy-1004/`（vectr-report.txt、sessions-summary.tsv、session-s*.log、session-*-post.txt、installed-pre/post.apk、ui_profile_r.xml） | T | 6 会话明细；部署 sha 链；登录态复核 |
| 复现会话目录 | `/tmp/e2e-verify/repro-20261215-{172524,172650,172841,173245,173434,173902}/` | T | 1004 复验 6 会话逐次证据 |
| 搜索失败原始 dump | `/tmp/e2e-verify/repro-20261215-161948/ui_search2.xml`、`ui_res_bv*.xml` | T | text="加载失败，按确定重试"（16:19-16:20，4 处） |
| 看家狗试验 | `/tmp/watchdog-race/`（16:04-16:1x，10 组） | T | tvlaunch.sh 头注引用；6s 沉降依据 |
| 修复代码 | `app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java`（:1004/:1014/:1846/:3234/:3257/:3304/:3337/:3397/:3516/:3856/:3895）、`strings_player.xml:176-202` | C | 行号经 vectr 符号定位核对（未提交） |
| 单测结果 | `app/build/test-results/testReleaseUnitTest/TEST-*.xml` | T | 31 类/369 例/0 败（mtime 17:17） |
| reviewer-3 裁决 | vectr note #1176（APPROVE） | K | 无独立文件工件；裁决内容以 vectr 笔记为准 |
| 18:10 搜索探针失败 | worker-acceptance-final note #1180（「探针A失败」） | **K/U** | 无独立文件工件，标记 checkpoint 级证据 |
| pngstat selftest | `tools/tv-e2e/sweeps/pngstat.py --selftest` | T | 本报告生成时亲跑：14/14 通过 |

---

## 6. 未验证项与残余风险

1. **降级提示胶囊用户可见性（阶段 4 A）**：固件胶囊窗口 ≈1.85s < dump 周期 3.5-4s，结构性不可捕获。
   风险：若提示实际未显示（而非仅未捕获），用户将无感知地经历降级。机制证据（A2/B/C）不受影响。
2. **巡检 03/13/14**：03 依赖服务端气泡数据下发（当前无入口）；13/14 依赖 dump 读取播放器 UI
   （本固件播放期间 0 文本节点，View 层通道对瞬时控件亦不保证捕获）。三步均无法在本机型上取得
   PASS 级证据，除非换取证通道（如厂商私有调试接口）或服务端数据变化。
3. **搜索接口间歇失败（D6）**：候选真缺陷，未定因（logcat 阻断）。风险：用户搜索偶发不可用。
   建议后续在可控网络/服务端日志条件下专项复测。
4. **级联终点定性**：只能证明「无新硬解条目 + 播放恢复」，不能证明最终出帧解码器身份（app 日志被阻断）。
5. **s3/s5 起播失败**：环境性（零媒体条目 + 高 CPU 无解码器），非 1004 回归；
   「起播失败时高 CPU 忙循环」作为独立观察项保留。
6. **修复未提交**：全部改动在工作区（§3.7）；在提交前，任何重建/换机都可能丢失修复。
7. **APK 非字节可复现**：整包 sha 会随构建漂移；部署等价性判断必须用内容级比对（陷阱 8）。

---

## 7. 复现 / 恢复步骤

```bash
# 0) 通道恢复（跳板检查/隧道重建/等待 device；疑似半开死隧道加 --rebuild-tunnel）
#    注意：weather 跳板机与电视需分别恢复——跳板机睡眠需现场唤醒，
#    电视待机需物理遥控器唤醒（POWER 键禁用，adb 送不进唤醒键）；任一侧未恢复隧道均不可达。
tools/tv-e2e/tvconnect.sh

# 1) 一键验收链（阶段 0-6；设备不可达时停阶段 0 报 BLOCKED_DEVICE exit 3）
tools/tv-e2e/acceptance.sh                      # 默认输出 /tmp/acceptance-<时间戳>/

# 常用变体（详见 tools/tv-e2e/ACCEPTANCE.md）
tools/tv-e2e/acceptance.sh --no-sweep           # 快验 4003 修复（跳过 18 步巡检）
tools/tv-e2e/acceptance.sh --only 3             # 只跑 4003 复现（仍过阶段 0 门禁）
tools/tv-e2e/acceptance.sh --from 1             # 通道中断后恢复续跑（复用同一 --out）
tools/tv-e2e/acceptance.sh --from 5 --out /tmp/acceptance-<原目录>/   # 只重跑巡检+汇总
tools/tv-e2e/acceptance.sh --only 6 --out <dir> # 纯本地重新汇总（免门禁）

# 单项复现（4003 / 降级）
tools/tv-e2e/tvlock.sh tools/tv-e2e/verify/repro4003.sh               # 搜索路径
tools/tv-e2e/tvlock.sh tools/tv-e2e/verify/repro4003.sh --via history # 搜索风控时走历史路径
tools/tv-e2e/tvlock.sh tools/tv-e2e/verify/verify_fallback.sh --skip-repro

# 交叉取证
tools/tv-e2e/tvlock.sh tools/tv-e2e/tvmetrics.sh   # 播放前后快照 diff（禁止全量 grep）
tools/tv-e2e/tvlock.sh tools/tv-e2e/tvcrash.sh     # dropbox 目标包增量
tools/tv-e2e/tvlock.sh tools/tv-e2e/tvdump.sh      # 播放黑屏期唯一 UI 通道
```

判定纪律：任何一步拿不到证据 → 记 UNVERIFIED/INCONCLUSIVE，不得计 PASS；
logcat 类证据在本机型一律无效力；「机制触发」与「用户可见」分开表述。

---

## 8. 工具链与使用说明

目录 `tools/tv-e2e/`（全部未提交；`ls` 亲核清单）：

| 文件 | 作用 |
|---|---|
| `tvconnect.sh` | 通道恢复（跳板可达性检查/隧道重建/等待 device/清理 TUN 假条目） |
| `tvlock.sh` | 设备串行锁（本机多 redroid 并发，所有设备操作必须经它） |
| `tvscreen.sh` | 截图 + 黑屏判据（PNG banner 剥离；FRAME_BLACK/SUSPECT_BLACK） |
| `tvkey.sh` / `tvtap.sh` | 键码发送 / 坐标点击（只证明命令已发出） |
| `tvlaunch.sh` | 拉起/重启 App；`--cold` = force-stop + 看家狗沉降 `TV_COLD_SETTLE`（默认 6s）+ am start + 恢复循环 |
| `tvlog.sh` | logcat 采集（本机型固件阻断 → start 拒绝建采 rc=3，防假安全） |
| `tvhealth.sh` | 三态体检（HEALTHY/DEGRADED/UNKNOWN/CONNECT_FAIL；本机型 UNKNOWN 属预期） |
| `tvmetrics.sh` | media.metrics 快照/摘要（跨天历史 → 必须 diff） |
| `tvdump.sh` | uiautomator dump + 文案解析（播放器 UI 失明是已知限制） |
| `tvcrash.sh` | dropbox 崩溃取证（唯一崩溃通道） |
| `tvlib.sh` | 公共库（probe_logcat 阳性对照 / device_online） |
| `acceptance.sh` | 阶段 0-6 验收编排（可中断、可续跑、结果结构化；本报告的判定即其产物） |
| `verify/repro4003.sh` | 4003 复现驱动（`REPRO_VIA=search|history`，`--via history` 绕过搜索风控） |
| `verify/verify_fallback.sh` | 降级阶梯验证（A/A2/B/C 四断言） |
| `verify/a2_cascade.py` | A2 metrics 级联评估器 |
| `sweeps/sweep.sh` | 18 步全功能巡检驱动（--deep；前台污染守卫；退出弹窗守卫） |
| `sweeps/pngstat.py` | 截图像素断言（stats/region/diff/check --not-blank/--selftest；check_luma 亮度判据） |
| `sweeps/build_summary.py` | 由 round 目录重建 summary.json/tsv |
| `README.md` / `ACCEPTANCE.md` / `sweeps/README.md` / `verify/README.md` | 工具链文档（通道取证实录/验收链用法/巡检与复现说明） |
| `REPORT.md` | 本报告 |

关键环境变量：`TV_ADB_SERIAL`（默认 127.0.0.1:15555）、`TV_COLD_SETTLE`（默认 6）、`REPRO_VIA`（默认 search）。

---

## 9. 附录：证据一致性核查（本报告核对过程中发现的不一致/存疑点，如实列出）

1. **sessions-summary.tsv 首行（s1）列格式与 s2-s6 不一致**：s1 无 FATALPOST 列、恢复字段写作
   `audio_started=0`（s2-s6 为 `audio=12`）——首个会话由旧格式/手工行写入。且 s1 的
   AudioTrack started 未在 post 采样中捕获，其「有效」判定依据是 errcode 复现 + FATAL=0 +
   PlayerActivity 存活 + metrics aac 记录（latency n=4），与 vectr-report.txt 叙述一致但与 tsv
   字面（audio_started=0）存在表述差异。不影响「4/4 会话零终态页」结论（该结论基于 39 个 dump 帧锚点）。
2. **run1 步骤 08 的失败模式归因是推断**：run1 自身工件只有 pixel_diff FAIL（MEANDIFF=0.871，
   搜索结果区无视觉变化；run1/deep/ 无 08 的 dump，仅 08-home.xml）。「加载失败，按确定重试」
   文案的原文证据来自 16:19-16:20 的 4 个 dump（repro-20261215-161948/）；将 run1-08 归因为同一
   接口失败是基于像素证据 + 时间窗的合理推断，非直接文案证据。
3. **18:10 搜索探针复测失败无独立文件工件**：仅见于 worker-acceptance-final checkpoint 笔记
   （note #1180「探针A失败，重跑恢复」）。报告中已标 checkpoint 级证据（K/U），不计入磁盘证据链。
4. **164546 会话不是正式验收 run**：无 ACCEPTANCE_RESULT.json（stages/ 仅 00-04；stage-05 于
   17:00:56 中断在步骤 12）。其 stage-04 `VERDICT=FAIL`（C=FAIL 播放未恢复）以日志为据；
   该会话的定位是「旧包对照」，不提供总体判定。
5. **164546 stage-04 的 B 断言锚点比最终 run 窄**（仅「播放解码失败」，最终 run 为
   「播放解码失败/播放失败/ERROR_CODE_」三锚点）：旧 run 的 B=PASS 不能用作「无 1004 终态页」
   的证据（1004 页文案是「播放失败：错误码 1004…」）；旧包 1004 的硬证据以 repro-164811 dump 帧原文为准。
6. **errcode 口径差异**（详见 §4.4）：12-13 原始记录 0x90000004（3840x2160 HEVC）vs 本日
   0x90000001（3840x1920，HEVC+AVC）。引用证据时不得混用两个码值；修复路由不依赖 native errcode。
7. **阶段 4 进度对断言未成立但 C 判 PASS**：stage-04 日志「进度对 A=不可解析/B=不可解析 →
   WARN 缺失」，C=PASS 依据 cont-probe.tsv 替代判据（audio_started×2 + CPU 45.9%/58.9%）。
   「进度字面推进」未直接验证，属判据代偿，已在 VERDICT=PASS_WITH_UNVERIFIED_A 中如实体现。
8. **旧报告（12-13）行号已过时**：fix-2 代码加入后 PlayerActivity.java 行号整体偏移
   （如 isDecoderErrorCode 3226→3234、handleDecoderFailureFallback 3275→3337、
   nextLowerQuality 3454→3516）；本报告行号为当前工作区经 vectr 符号定位核对的值。
9. **12-12 部署 sha 链不闭合（历史遗留，与今日无关）**：旧报告 §7-2 记录的 installed-on-tv.apk
   与后续 pull 包不一致问题仍无解释；今日部署链（本地构建=验收留档=pull 回验，四处 15529f24 一致）
   是闭合的，但历史链缺口保留为警示：现有归档文件哈希不一致且缺少期间安装日志，该时段设备包
   状态变化来源无法闭环确认。
10. **旧报告单测口径 363 vs 本日 369**：差值 +6 与 D2 新增 6 用例对应（PlayerDecoderErrorRoutingTest
    的 isLeakedDecoderRuntimeError 系列），属正常演进，非数据矛盾。

---

*本报告由 worker-final-report 生成；所有「已验证」断言均附磁盘证据路径，所有不确定项标 UNVERIFIED/存疑。
报告生成过程未触碰设备（未重连、未发键码；唯一执行的外部命令为 pngstat.py --selftest，纯本地像素运算）。*