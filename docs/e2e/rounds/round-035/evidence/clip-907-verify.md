# Round-035 907「跳过片头片尾」emulator 复现验证（debugger-907-verify / task-11）

- 设备：仅 `emulator-5556`，所有 adb 带 `ANDROID_ADB_SERVER_PORT=5041`；未 `kill-server`、未卸载、未 `pm clear`、未清数据、未退出登录、未发 `KEYCODE_POWER`。未改源码/工具链，未 commit/push。
- 已装 APK：`com.wintersold1er.bilitv` versionCode=10010 / versionName=0.10.0-beta，设备 base.apk sha256 与 `00-apk-info.txt` 一致（`948cfaa8…`），与 HEAD `2e68f2e`（907 实现）对应——**无需 assembleRelease / `install -r`**，故无本轮 `00-pre/post-install-login.txt`（沿用 round-035 既有安装记录；登录态只查 uname 计数/值：count=1，未输出 token/cookie）。
- 样本：PGC `ep 276902` / `season 28000`（探针证 clip `switch=true`，OP 首段 `start=458`、`end=549` 秒）；UGC 对照 `BV1wUUDzpEqh`（cid 44702762153）。
- 方法：`tools/emulator-e2e/run_round.py` 的 `_open_menu_and_dump`（:3542）/ `_pause_playback_for_menu_capture`（:3784）时序复刻（暂停 → DPAD_DOWN → DPAD_UP 保活 <3s → 挂起保活取 tick 锁 + 末发保活键 + 静置 → 空闲窗口 dump）；seek 用隐藏态 DPAD_RIGHT（`PlayerActivity.seekRelative`，`SEEK_STEP_MS=10_000`）×44 定位到 ~450s 后播放，轮询 `tv_time_current`。驱动脚本：`evidence/clip-907-verify/driver.py`（含丢键重试经验：dump 后需静置数秒，面板导航用 1.5–2.5s 键间隔；本轮多次丢键均已留档，未掩盖）。

## 结论（分项）

| 检查项 | 结论 | 关键证据 |
|---|---|---|
| ① 907 行「跳过片头片尾」在「更多」面板展示 | **PASS** | `dumps/907v-row-more.xml`：`跳过片头片尾` bounds=`[905,310][1010,338]`，值节点 `开启` `[1010,310][1170,338]`；6 行序：进度显示/视频信息/问题反馈/**跳过片头片尾**/镜像播放/在线人数显示。截图 `screenshots/907v-row-more.png` |
| ② 播放进度跨过 start=458s 后 seek 到 end=549s | **PASS** | 暂停态 seek×44 后 `tv_time_current=07:29`（449s）→ 播放轮询：`seek-poll-0` hint=`即将跳过片头，可在播放设置中取消` → `seek-poll-1` `tv_time_current=09:09`（549s）+ hint=`已跳过片头`。序列见 `logs/seek-seq.txt` |
| ③ 切换开关关闭后不再跳 | **PASS** | 新启动（fresh Tracker）打开更多面板，DOWN×3 到 907 行按 OK：值 `开启`→`关闭`（`dumps/907v-off2-toggled.xml`，值 bounds=`[1010,310][1170,338]`）；root 查 `bilitv_prefs.xml`：`skip_titles_endings" value="false"`。随后 seek 到 454s 播放，轮询连续读数 `08:54`(534s) → `09:06`(546s) → `09:17`(557s)，跨过 458–549 区间无跳变、无 hint（`logs/off2-play-seq.txt`、`dumps/off2-play-{11,13,15}.xml`） |
| ③b 恢复开启 | **PASS** | 更多面板 907 行按 OK：值 `关闭`→`开启`（`dumps/907v-restore4-toggled.xml`，`[905,310][1010,338]` / 值 `[1010,310][1170,338]`）；Prefs 复查 `skip_titles_endings" value="true"` |
| UGC 对照：播放正常、无 clip 日志 | **PASS** | `BV1wUUDzpEqh` COLD → preview → READY `duration=1665340`、`onIsPlayingChanged: true`（`logs/ugc-logcat-full.txt`）；`grep -i clip`（排除 clipboard）**0 行**，无 `tv clip missing` / `tv clip fetch failed` |
| UGC 对照：907 行缺席（dump） | **UNVERIFIED** | 菜单捕获成功（`dumps/907v-ugc-menu-r2.xml`，`btn_menu_settings` 在场）、主设置面板已 dump（`907v-ugc-panel.xml`），但 DOWN×4+OK 未进入二级面板（与 PGC 轮次同类丢键，`907v-ugc-more.xml` 仍为主面板）→ 行缺席未由 dump 直接证实；佐证：本轮 UGC logcat clip 命中 0 行 + 既有探针 note #1639（UGC `data.clip` 恒 null → `ClipSkipLogic.isAvailable` 为 false → 907 门控排除）+ 前序 `clip-907-supplement.md` 的 ugc1 结论 |
| clip 失败日志 | **无失败行** | `seek-done` / `off2-play-done` / `ugc` 三份全量 logcat `grep "tv clip"` 均 0 行（成功路径 `applyClip` 静默，仅失败打 `tv clip missing:` / `tv clip fetch failed:`，与 investigator-2 结论一致） |

## seek 序列原文

```
seek-after-seek44.xml : tv_time_current="07:29"  bounds=[1098,623][1151,649]   # 暂停态 DPAD_RIGHT×44
seek-poll-0.xml       : tv_player_hint="即将跳过片头，可在播放设置中取消" bounds=[355,315][925,404]
seek-poll-1.xml       : tv_time_current="09:09"  bounds=[1096,623][1151,649]
                        tv_player_hint="已跳过片头" bounds=[520,315][760,404]       # 458→549 seek 已发生
```

## 开关关闭序列原文

```
907v-off2-toggled.xml : 跳过片头片尾 [905,310][1010,338] -> 值 "关闭" [1010,310][1170,338]
off2-play-11.xml      : tv_time_current="08:54" (534s)
off2-play-13.xml      : tv_time_current="09:06" (546s)
off2-play-15.xml      : tv_time_current="09:17" (557s)   # 连续跨过 458–549，无 seek 到 549 的跳变
907v-restore4-toggled.xml: 跳过片头片尾 [905,310][1010,338] -> 值 "开启" [1010,310][1170,338]
```

## 证据文件

- 907 行 / seek：`evidence/clip-907-verify/dumps/907v-row-more.xml`、`dumps/seek-after-seek44.xml`、`dumps/seek-poll-{0,1}.xml`、`screenshots/907v-row-more.png`、`logs/{row-more,seek-done}-logcat-full.txt`、`logs/seek-seq.txt`
- 开关关闭 / 恢复：`dumps/907v-off2-toggled.xml`、`dumps/off2-play-{11,13,15}.xml`、`dumps/907v-restore4-toggled.xml`、`logs/{off2-play-done,restore4}-logcat-full.txt`、`logs/off2-play-seq.txt`
- UGC 对照：`logs/{ugc-am-start,ugc-logcat-full,ugc-more-done}-logcat-full.txt`、`dumps/907v-ugc-{menu-r2,panel,more}.xml`
- 驱动与过程日志：`driver.py`、`logs/driver.log`（含丢键重试轮次原文）
