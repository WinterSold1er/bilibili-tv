# 电视 E2E 第 2 轮（harness 修复验证 + 4003 阻塞复核）

- 日期：2026-12-18 21:50–21:56（Asia/Shanghai）
- 前置：round-001 已修复 `tools/tv-e2e/verify/repro4003.sh`（AudioTrack 起播判据 H1 + 首页就绪等待 H2），commit `a637ada`。
- 触发：等待约 26 分钟后（上次 4K 失败 21:24，期间未操作电视/未发 4K 请求），在 21:50 执行验证。

## 结果

| Attempt | 开始 | 结果 | 关键观测 |
|---|---|---|---|
| 1 | 21:50:20 | **PASS**（21:51:45） | patched 脚本打印「检测到 AudioTrack 已开始播放（自动起播）——不发送 DPAD_CENTER（避免误暂停）」；`HIT: 观察 0s` 出现新增 errcode（OMX.MS.HEVC + AVC 3840×1920，`errcode=-1879048191`）；PASS 后经 `input keyevent 4`（BACK）干净退出 PlayerActivity |
| 2 | 21:51:52 | **FAIL**（21:54:46，120s 观察窗无新增 errcode） | patched 脚本同样检测到 AudioTrack 已起播且**未发送 DPAD_CENTER**；但 120s 内无任何新增 media.metrics 记录（metrics-before/after 完全一致；当前 AudioTrack 仍 `state:started`，`mCurrentFocus=PlayerActivity`）；随后 force-stop 亦未 flush 新 metrics 记录 |

- 第 2 次失败证据：`attempt-2/run.log`、`attempt-2/metrics-before.txt`、`attempt-2/metrics-after.txt`（二者一致）、`attempt-2/live-timeline.tsv`。
- 第 1 次成功证据：`attempt-1/run.log`、`attempt-1/metrics-after.txt`（含新增 errcode record 120/123）、`attempt-1/cascade-timeline.tsv`。
- 结论：
  1. H1 修复有效：成功 run 在「已自动起播」时不再误发 DPAD_CENTER；仍可靠捕获真实 errcode。
  2. 第 2 次失败**不是** DPAD_CENTER 误暂停造成（已无 DPAD_CENTER，AudioTrack 仍 started 达 120s）。失败形态为：**音频轨起播、但视频解码器/errcode 未出现、media.metrics 零新增**。结合 round-001 的多组 2/3 模式与普通 1080P 播放正常，仍指向外部 4K 流/服务限制或 App 4K 视频轨启动异常；由于 TV 无 root/logcat 阻断，无法进一步取 HTTP 响应证据。
  3. round-002 **未新增 App 缺陷**；stage3 3/3 仍未通过（环境阻塞未解），Stage 4 继续 blocked。
- 下一轮建议：
  - 持续冷却后单独运行 `acceptance.sh --only 3`；或改用不同大会员账号（需用户提供，不能擅自登出）；
  - 联系用户确认电视侧网络/B 站限流（TV 无 root 无法抓包）；
  - 若获得一次成功 repro，立刻运行 `verify_fallback.sh --skip-repro` 以补 stage 4 降级阶梯证据。
