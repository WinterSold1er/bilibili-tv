# TV 播放中途黑屏 → 加载转圈 → 回 0:00 诊断与修复记录

> 来源：debugger-tv-playback 只读排查（vectr #1391）+ worker-tv-playback-fix / fix2 修复
> + reviewer-13 REJECT → reviewer-14 APPROVE（vectr #1393/#1394/#1395）。
> 诊断为只读取证，未改文件；本文不编造日志细节——电视 logcat 被固件静默，
> 播放器状态日志不可取证（见 §3），结论以代码路径 + `media.metrics` 间接证据为准。
> 修复已随 round-011 APK（sha256 `bdc2f7eae1ed090451a9a73c0ea81885ecb9feeb91f94d93bfac0d14d3752d01`）
> 于 2026-12-22 20:16:34 部署至 TCL 电视（`docs/e2e/evidence/tv-deploy-round011.md`）；
> **用户复测确认待定**。

## 1. 现象

用户反馈（TCL 电视真机，包 `0.10.0-beta` / versionCode 10010，源码 `29c8bc8`）：
播放中途出现 **黑屏 → 加载中 / 转圈 → 卡一会 → 回到 0:00**。

## 2. 根因：所有「重新 prepare」路径丢位置

`prepareSource` 与 `prepareDash` 均为 `setMediaSource` + `prepare()`，**无 seek 恢复**；
原 resume 机制 `applyResumeSeekIfNeeded` 只消费一次（`resumeSeekApplied` 标记），
重取播放地址后 READY 直接返回，不再恢复位置。两条自动触发链都会重 prepare：

1. **停滞自愈**（`detectStall`，1Hz tick）：播放头冻结 `STALL_TICKS_THRESHOLD = 12` 次 tick
   或 `BUFFERING` 持续 `BUFFERING_TICKS_THRESHOLD = 15` 次 tick → 有 `fallbackUrl` 时
   `prepareSource(backup, null)`；否则 `showLoading()`（全屏黑 `loading_scrim` + spinner）
   并 `refetchPlayUrl` 重取 → `prepareDash` / `prepareSource`，均从 0 起播。
   黑屏 + 转圈 + 卡 12–15s + 回 0:00 全链与现象吻合。
2. **解码降级**（`onPlayerError` 的 4003 / 1004 解码族 → `handleDecoderFailureFallback`）：
   同档换编码 / `stepDownDecoderFallback` 降档 → `decoderFallbackDashCallback` /
   `durlCallback` 重 prepare，同样丢位置，且同样 `showLoading`。

手动 `restartPlayback`（切清晰度等）同属丢位置路径。已排除：`onPause` / `onResume` /
`onStop` 只 pause 不 re-prepare；`togglePlayPause` 的 seek(0) 仅 ENDED / 距末尾 <500ms；
`handleVodEndedByPlayMode` 收尾映射正确；直播分支 `detectStall` 早退、解码降级跳过直播。

## 3. 电视实机证据（间接证据）

- 设备时间 2026-12-22 19:36 CST（`tcl_m7642`，经 `127.0.0.1:15555` 隧道）；
  `persist.sys.logd.level=S`，logcat main 缓冲 **0 条 BiliTV**（182 处 `Log.*` 全不落盘，
  ExoPlayer 状态不可取证）。
- `dumpsys media.metrics`（uid 10076）：codec 会话反复释放、重建——
  19:29:22 HEVC 1440x1078 极短会话 → 19:34:37 AVC 1280x720 会话
  `latency.max ≈ 30s`（30,081,022 µs / 29,586,431 µs，约 30s 解码停滞）→
  19:34:37~19:37 无新 codec 会话（播放器仍前台，卡在加载 / 缓冲）→
  19:39:01 HEVC 1920x1080 新会话 → 19:39:18 前台转 MainActivity（用户自行退出）。
  codec 反复释放 = 反复重 prepare；无日志无法区分自动（停滞 / 解码降级）与手动触发。

## 4. 修复机制（统一 restore intent）

- 重 prepare 前统一 **arm** restore intent（`pendingReprepareRestore`，`LineSwitchIntent`），
  记录 cid + 当前位置；`prepareDash` / `prepareSource` 唯一消费点恢复 seek。
- 纯逻辑 `PlayerActivity.resolveRestoreSeekMs(savedMs, durationMs, cidMatch)` 决定是否恢复，
  边界（返回 -1 = 不恢复）：
  - `!cidMatch`（cid 不匹配）→ 不恢复；
  - `savedMs <= 0` → 不恢复；
  - `durationMs <= 0`（时长未知）→ 不恢复；
  - `savedMs >= durationMs`（越界）→ 不恢复；
  - 距结尾 `< 10s`（`durationMs - savedMs < 10_000`）→ 不恢复；恰好 10s 及更早恢复。
- 统一 **invalidate**：所有重 prepare 触发点 arm / 消费 / 失效成对收口——
  切集 / 切季（`switchToSeason` 两处收口）、切清晰度、线路切换与重 prepare 意图互斥
  （`invalidateRestoreIntents`）、`onNewIntent` / 错误 / VIP 提示 / 播放回退路径等失效；
  线路意图与 reprepare 意图不得互相残留。消费后 seek 前先清暂存、置
  `resumeSeekApplied`，避免重复 seek；READY 兜底仅在暂存 `> 0` 时惰性恢复。
- 涉及测试：`app/src/test/java/com/wintersold1er/bilitv/PlayerReprepareRestoreTest.java`
  （`resolveRestoreSeekMs` 全边界 + 接线顺序断言）；`PlayerLinePlaylistMenuTest.java`
  互斥接线断言。round-011 单测 655 / 0 / 0 / 0（含新增保位测试）。

## 5. 审查与部署闭环

- reviewer-13 REJECT（重复 seek、cid 回退、`switchToSeason` 收口、意图互斥等问题）
  → worker-tv-playback-fix2 整改（vectr #1394）→ reviewer-14 **APPROVE**（vectr #1395）。
- 修复随 `16721d0`（线路(14) 多线路 + 重 prepare 保位修复）提交，并经 round-011
  E2E（步骤 PASS 14 / FAIL 0 / UNVERIFIED 4，断言 P83/F0/U4）验证后部署电视。
- **用户复测确认待定**：round-011 部署为零 UI 测试（仅静默安装 + `dumpsys` / sha256
  核验），保位效果需用户在电视上实际复测确认。

## 6. 复现抓包建议（留档）

复现时立即记录：`tvlock.sh` 包裹 `logcat -d`（固件阻断，大概率空）+
`tvmetrics.sh --uid 10076` 时间点快照，并记播放方式 / 画质 / 是否手动切档，
以便区分停滞自愈、解码降级与手动重 prepare 三类触发。
