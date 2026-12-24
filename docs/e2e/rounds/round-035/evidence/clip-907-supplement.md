# Round-035 907「跳过片头片尾」补充实测

> 目标：PGC `ep 276902`（season `28000`，探针 note #1639 证 `clip.switch=true`）播放 10s+，
> 记录 907 行展示、clip 日志、是否跳过片头、toast；无法直达则用 UGC 验证 907 不展示且播放正常。
> 设备：仅 `emulator-5556`，`ANDROID_ADB_SERVER_PORT=5041`；未 `kill-server`、未卸载、未 `pm clear`、
> 未清数据、未退出登录、未发 `KEYCODE_POWER`。本补充只写 `docs/e2e/rounds/round-035/**`。
> 导航上限（Lead 催办）：PGC 入口已多次直达成功，阻塞点在「设置 → 更多」面板 dump；
> 达到上限后转 UGC 并收尾，不再长导航。

## 结论（分项，不合并掩盖）

| 检查项 | 结论 | 证据 |
|---|---|---|
| PGC ep 276902 直达与播放 | **PASS** | COLD 启动、READY、duration=1415330ms、episodes season=28000 count=11（`fresh11-logcat.txt`） |
| PGC clip 已落地（功能证据） | **PASS** | `tv_player_hint` 两次出现「即将跳过片头，可在播放设置中取消」（预警 toast），dump `fresh11-poll-3.xml`（tv_time_current=01:43）、`fresh11-poll-5.xml`；对应截图 `fresh11-poll-3.png` / `fresh11-poll-5.png` |
| PGC clip 日志无失败 | **PASS（无负证据）** | fresh11 全量 logcat 中 `tv playurl clip` / `tv clip` / `clip missing` / `clip fetch` 命中 **0 行**——成功路径静默（`BiliClient.fetchTvPlayUrlClip` 成功不打日志，仅 `applyClip`），缺失/失败才打 `tv clip missing` / `tv clip fetch failed`，本次无此类行 |
| PGC 907 行（「更多」二级面板）展示 | **UNVERIFIED** | 菜单→设置→更多 dump 多轮（fresh5–fresh11）均未捕获设置面板；见「导航阻塞」 |
| PGC 跳 seek 到片头结束（`end*1000`）与 done toast | **UNVERIFIED** | 快进轮次中播放头未进入 ≥549s 区间（seek-45 读数为 00:02，DPAD_RIGHT 在菜单可见时多落焦点导航而非 seek）；仅预警 toast 已证 clip 生效 |
| UGC 播放正常 | **PASS** | `BV1wUUDzpEqh`（cid 44702762153）READY、duration=1665340ms、`onIsPlayingChanged: true`；preview 叠层按 OK 后进入播放（`ugc1-logcat-final.txt`） |
| UGC 907 行不展示 | **UNVERIFIED（dump）+ 代码/探针佐证** | 单次菜单尝试未捕获菜单（HUD 隐藏 dump 8049B）；但 UGC clip fetch 在本次未发出（见下），且探针证 UGC `data.clip` 恒 null → `isAvailable` 为 false → 907 行按门控排除 |

## PGC 实测过程（fresh11，决定性一轮）

- 启动：`am force-stop`（进程确认死）→ `am start -W -n com.wintersold1er.bilitv/.PlayerActivity --el ep_id 276902 --el season_id 28000 --es title 907-supplement-ep276902` → `LaunchState: COLD`，`READY=True`（`fresh11-am-start.txt`）。
- 播放：logcat `pgc episodes loaded: season=28000 count=11 current=0`、`danmaku load: duration=1416s`、`onPlaybackStateChanged: READY ... duration=1415330`。
- 预警 toast（clip 生效的直接证据）：poll 轮次中两次稳定捕获
  - `fresh11-poll-3.xml`：`tv_time_current="01:43"`，hint 节点 `text="即将跳过片头，可在播放设置中取消"`；
  - `fresh11-poll-5.xml`：`text="即将跳过片头，可在播放设置中取消"`。
  该文案为 `ClipSkipLogic` 预警窗 `[start-5, start)` 的 `tv_toast`，仅在 clip 已 `applyClip`、Tracker 判定进入预警窗时弹出——说明 `x/tv/playurl`（type=2）返回了 `switch=true` 且列表非空的 clip 并落地。探针首条分段 `start=458 end=549` 为列表首项而非最小 start，实测预警出现在约 100s 区间，提示该集另有更早分段（本补充未逐段枚举）。
- 跳 seek：未证实。seek 轮次（DPAD_RIGHT×45）后读数回落（seek-45=00:02），与 PlayerActivity 菜单可见时 LEFT/RIGHT 走焦点/进度条分支、seek 需 READY 态落地的行为一致；未把播放头送入 OP 区间，故「seek 到 end 并弹 done toast」不作 PASS 宣称。

## UGC 对照实测（ugc1，单次）

- 样本：热门接口取 `BV1wUUDzpEqh`（cid 44702762153，1666s）。
- 启动：COLD → `preview shown` 叠层 → `DPAD_CENTER`（OK）→ `enter playback` → `aid resolved: 117835061796501` → `READY ... duration=1665340`，`onIsPlayingChanged: true`，播放正常。
- clip：READY 后 +18s 全量 logcat `grep -i clip`（排除 clipboard）**0 行**。原因（代码核实）：`PlayerActivity.requestPlaybackUrl` 中 `fetchClipForPlayback(1, resolvedAid, cid, ...)` 以请求时刻 `resolvedAid > 0` 为门控；bvid 入口时 aid 在 playurl 回调后才解析（04:11:15），且 UGC 无 PGC 的 `maybeFetchPgcClipBackfill` 回填路径，故本次未发出 `x/tv/playurl`（type=1），既无成功日志也无 `tv clip missing` 日志。叠加探针 note #1639（UGC 250 条热门 `data.clip` 全 null），907 门控 `ClipSkipLogic.isAvailable` 在 UGC 上恒为 false。
- 菜单：「更多」面板单次尝试未捕获（dump 8049B，仅顶栏；HUD 3s 自动隐藏 vs uiautomator dump ~5s 竞态），按上限停止，不作行展示 PASS/FAIL 宣称。

## 导航阻塞（如实记录）

设置一级面板 dump 在 fresh5–fresh11 共 7 轮均为空/极小（5398–8010B，仅顶栏），「更多」从未被 dump 到；唯一一次 44181B 的「MORE」dump 实为选集面板（`选集（11）`）。根因：菜单 HUD 3s 自动隐藏，`uiautomator dump` 单次 3–5s 且播放中等待空闲态更慢；保活（DPAD_UP 1.0s）+ 暂停校验轮次仍有多数 miss。E2E `run_round.py` 的 `_open_menu_and_dump`（保活 + 暂停 + idle 窗口）可稳定捕获，手工脚本未完全复刻其暂停核验时序。本补充以功能证据（预警 toast）+ 代码门控替代行展示宣称，未重试掩盖。

## 证据文件

- PGC：`evidence/clip-907/logs/fresh11-{am-start,summary,logcat}.txt`、`dumps/fresh11-poll-{3,5}.xml`、`screenshots/fresh11-poll-{3,5}.png`（前序 fresh2–fresh10 原始 dump/log 保留，未删）。
- UGC：`evidence/clip-907/logs/ugc1-{am-start,summary,logcat-final}.txt`、`dumps/ugc1-menu.xml`、`screenshots/ugc1-menu.png`。
- 探针背景：vectr note #1639（`x/tv/playurl` 游客态：PGC sid 28000 前 3 集 switch=True；ep276902 首条 start=458 end=549、OP、toastText=即将跳过片头；UGC clip 恒 null）。
