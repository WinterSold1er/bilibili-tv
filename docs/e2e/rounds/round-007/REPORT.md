# Round-007 模拟器全功能 E2E 回归报告（Round-3 改动全量构建验证）

> 结论：**18 步全量执行完成，exit_code=0**。步骤 **PASS 14 / FAIL 0 / UNVERIFIED 4**；
> 断言合计 **P81 / F0 / U4**（共 85 条）；`defects.json = []`（0 App 缺陷）。
> 与 Round-006 基线（15 PASS / 0 FAIL / 3 UNVERIFIED，P82/F0/U3）相比：**无新增 FAIL**；
> 差异仅为 **step12 新增 1 项 UNVERIFIED**（`content_type_vod_form`），已按真实日志初步定位为
> 数据/时序型 E2E 抖动（首页首卡为 31.3s 短视频恰在暂停探针前播完 + 播放中 uidump 耗时 5s >
> 菜单 3s 自动隐藏），**非 App 回归**——同 APK 的 step13/step14 菜单首轮命中、面板 5 行全 PASS。
> 本轮未改动任何应用代码、E2E 脚本或断言。

## 1. 构建与部署

| 项 | 值 |
|---|---|
| 发布构建 | `./gradlew assembleRelease` → **BUILD SUCCESSFUL in 35s**（44 actionable tasks: 15 executed, 1 from cache, 28 up-to-date），`BUILD_RC=0` |
| APK | `app/build/outputs/apk/release/app-release.apk`，7,653,061 B，sha256 `efa154dfc9cbddde5a04c20f432243e0511d3852014aac63f5ab392e42e72d90`（与轮内 `evidence/00-apk-info.txt` 一致；构建记录见 `evidence/00-build-apk-info.txt`） |
| 覆盖安装 | `adb -s emulator-5556 install -r app/build/outputs/apk/release/app-release.apk` → `Performing Streamed Install / Success`，`INSTALL_RC=0`（未卸载、未清数据） |
| 登录态保留 | `bilitv_auth.xml` 中 `name="uname"` 值为 `lsCoco`：安装前计数 1、安装后计数 1（仅校验 uname，未输出 token/SESSDATA/cookie，见 `evidence/00-pre-install-login.txt` / `00-post-install-login.txt`）；`firstInstallTime=2026-12-18 04:02:31` 安装前后不变；`lastUpdateTime` 由 `2026-12-19 17:20:54` 更新为 `2026-12-19 19:25:14` |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25）；`build_clean` PASS（3 dex + 0 so + resources.arsc，关键字 `INSTRUMENT|instrLog|instrument4003|FAULT-INJECT` 无命中） |

## 2. E2E 执行命令与耗时

```bash
python3 tools/emulator-e2e/run_round.py --serial emulator-5556 \
  --out docs/e2e/rounds/round-007
```

- 开始：`2026-12-20T03:25:30`；结束：`2026-12-20T03:32:58`；墙钟 **448s**，18 步累计 **435s**；进程退出码 **0**。
- 通道状态：`logcat/dropbox/media_metrics/screencap/uiautomator` 全部 **OK**；`could not get idle state` 全文命中 **0** 次。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`screenshots/`、`dumps/`、`evidence/`、`asserts/`、`logs/`。
- 说明：当前 `tools/emulator-e2e/run_round.py` 本身只自动写出 `summary.json / summary.tsv / results.jsonl / defects.json / defects.md`，不直接写 `REPORT.md`；本报告按 Round-005/006 同口径依据本轮实测产物汇总生成并校验。

## 3. 18 步结果明细

| 步 | slug | 步骤 | verdict | P/F/U | 耗时(s) | 结论/证据 |
|---|---|---|---|---|---|---|
| 00 | setup | 轮次准备 | PASS | 11/0/0 | 12 | 几何/冷启动/版本/构建洁净/logcat/dropbox/通道/网络全通过 |
| 01 | home-default | 首页默认页 | PASS | 4/0/0 | 10 | MainActivity，tab 锚点「推荐/在追」 |
| 02 | home-tab-walk | 首页 tab 遍历 | PASS | 4/0/0 | 12 | 推荐→影视→动画，pixel_diff MEANDIFF=90.465 |
| 03 | bubble-histfav-entry | 气泡「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6 | 服务端气泡行无该气泡（数据态，与既往一致） |
| 04 | bubble-mine-overlay | 我的覆盖页 | **PASS** | 6/0/0 | 22 | 官方 VIP 卡元素全在、禁止项命中 0（§4.1） |
| 05 | histfav-page | 在追→常看→历史收藏 | PASS | 4/0/0 | 21 | HistoryActivity，历史记录/我的收藏锚点命中 |
| 06 | fav-page | 收藏页 | PASS | 8/0/0 | 32 | 收藏模式 rail 切换与内容区渲染通过 |
| 07 | search-page | 搜索页初始态 | PASS | 7/0/0 | 13 | SearchActivity，综合/默认排序/猜你想搜/热门搜索命中 |
| 08 | search-query | 搜索关键词结果 | PASS | 5/0/0 | 27 | 输入 mv 上屏，pixel_diff MEANDIFF=24.072 |
| 09 | region-manage | 分区管理页（只读） | **PASS** | 4/0/0 | 23 | 精简布局锚点命中、`tv_page_title` 彻底消除（§4.2） |
| 10 | live-square | 直播广场页 | **PASS** | 4/0/0 | 22 | 从 VIP 卡 `live_square_entry` 进入 LiveSquareActivity |
| 11 | live-room | 直播广场→直播间播放 | **PASS** | 4/0/0 | 66 | 进直播流+解码证据；未触发暂停播放捕获（§4.3） |
| 12 | player-vod | VOD 播放（首页首卡） | **UNVERIFIED**（较基线新增） | 4/0/1 | 80 | 播放/解码证据全 PASS；`content_type_vod_form` 3 轮 dump 未命中菜单 rid（根因见 §5） |
| 13 | player-menu | 播放器控制条唤出 | **PASS** | 4/0/0 | 34 | 首轮命中菜单 rid + 清晰度 label `720P 高清`（§4.4） |
| 14 | player-settings-panel | 播放器设置面板 | **PASS** | 4/0/0 | 40 | 官方 5 行面板全命中、无「自动播放」（§4.5） |
| 15 | about-page | 关于页 | UNVERIFIED | 1/0/1 | 0 | 官方 VIP 中心无「关于我们」入口——无官方 UI 入径 |
| 16 | legal-agreement | 用户协议页 | UNVERIFIED | 1/0/1 | 0 | 官方 VIP 中心无「用户协议」入口——无官方 UI 入径 |
| 17 | exit-dialog | 首页 BACK 退出弹窗 | PASS | 5/0/0 | 15 | 双 id + 取消/确定文案在场；全程未点确定 |

汇总：**步骤 PASS 14 / FAIL 0 / UNVERIFIED 4**；**断言 P81 / F0 / U4**（共 85 条，无 FAIL）；`defects.json=[]`。

### 3.1 与 Round-006 基线对比

| 指标 | Round-006 | Round-007 | 差异 |
|---|---|---|---|
| 步骤 PASS/FAIL/UNVERIFIED | 15 / 0 / 3 | 14 / 0 / 4 | UNVERIFIED +1（仅 step12） |
| 断言 P/F/U | 82 / 0 / 3 | 81 / 0 / 4 | 仅 step12 `content_type_vod_form` 由 PASS → UNVERIFIED |
| 总断言数 | 85 | 85 | 0 |
| 退出码 / defects | 0 / `[]` | 0 / `[]` | 0 回归 |
| step04/09/10/11/13/14 | 全 PASS | 全 PASS | 断言数与通过状态均一致 |
| step03/15/16 | UNVERIFIED（设计/数据态） | UNVERIFIED（设计/数据态） | 原因完全一致 |

## 4. 关键步骤实测证据（含回归对比）

### 4.1 step04 我的页（PASS，无回退）
- 脚本断言：顶部 VIP 卡（命中「直播广场」）、底部会员影视榜（命中「会员影视榜」）、滚动 `pixel_diff` MEANDIFF=57.29、截图非黑、Activity、无新崩溃，6/0/0 全 PASS（与 Round-006 同为 6/0/0）。
- `dumps/04-overlay-top.xml` / `04-overlay-bottom.xml` 核对官方 VIP 卡元素：顶部含 `lsCoco`、`年度大会员`、`我的资产`、`权益中心`、`直播广场`、`会员影视榜`；底部含 `我的资产`、`权益中心`、`直播广场`、`会员影视榜`。
- 禁止项（`退出登录` / `常用功能` / `投屏` / `关于我们` / `用户协议` / `隐私政策` / `DLNA`）在两份 dump 中命中数均为 **0**。

### 4.2 step09 分区管理页（PASS，无回退）
- `dumps/09-region.xml`：`region_manage_root`、`region_list_container`、`rv_region_manage` 锚点均在场（各 1）；分类行 9 个（`tv_region_name`×9，在追/精选/推荐/影视/动画/TV专享/蓝色星球3/频道/番剧）。
- `tv_page_title` 出现次数 = **0**（旧页标题彻底消除）；脚本 `region_manage_list` PASS，截图非黑、Activity、无新崩溃全 PASS（与 Round-006 同为 4/0/0）。

### 4.3 step10 / step11 直播广场与直播播放（PASS，无回退）
- step10：VIP 卡 `live_square_entry` → `LiveSquareActivity`；`dumps/10-livesquare.xml` 含 `live_square_title`/`live_square_body` 与「全部推荐」，4/0/0 PASS。
- step11：进入 `PlayerActivity` 直播间；`playback_screens` 两帧非黑 PASS（mean=8.276 / 1.174）；`playback_metrics:直播解码会话` 新增 20 条解码/播放记录（解码类 2 / 播放会话类 17 / 其它 1；`OMX.google.aac.decoderx14`、`OMX.google.h264.decoder`）；无新崩溃，4/0/0 PASS（与 Round-006 同为 4/0/0）。
- 本轮 step11 日志中**没有**「菜单捕获前暂停播放」记录，直播路径未受暂停捕获逻辑影响。

### 4.4 step12 / step13 VOD 播放与菜单捕获（step13 PASS；step12 形态探针 UNVERIFIED）
- step12（4/0/1，新增 UNVERIFIED，根因见 §5）：
  - 播放链路全部正常：`12-preview-check.xml` 命中官方封面预览锚点 → 自动 tap `btn_preview_play` 中心 `(134,625)` → `12-preview-wait1.xml` 起播确认（`root_player/player_view`，triggers=1, polls=1）；`12-player-vod.png` / `12-player-vod-2.png` 两帧非黑（mean=65.460 / 64.781）；`playback_metrics:VOD解码会话` 新增 32 条记录（`OMX.google.aac.decoderx15`、`OMX.google.h264.decoderx15`）；activity/no_new_crash PASS。
  - 仅 `content_type_vod_form` UNVERIFIED：3 轮 dump 均 8071B、只含 `root_player/player_view/top_bar/player_*` 无 `bottom_bar/player_menu_row*/btn_menu_*` rid；3 张即时截图（`12-menu-probe-shot.png`、`-r2-shot`、`-r3-shot`）均显示菜单完整可见；根因与日志证据见 §5。
- step13（4/0/0，与 Round-006 一致）：
  - `13-preview-check.xml` 预览态 → tap `(134,625)` → `13-preview-wait1.xml` 起播确认。
  - 暂停播放捕获后 `13-menu.xml`（29222B）**首轮即命中**：`btn_menu_next/btn_menu_speed/btn_menu_settings` 可见、清晰度 label=`720P 高清`、`menu_vod_form` PASS。
  - 同 APK 同流程首轮成功，佐证菜单唤出/保持功能未回归。

### 4.5 step14 播放器设置面板（PASS，无回退）
- `logs/14-player-settings-panel.log` 流程：预览页 → tap `btn_preview_play` 中心 `(134,625)` → 起播确认 → 暂停播放捕获 → 保活挂起后 uidump `14-menu.xml`（29197B，首轮命中）→ tap `btn_menu_settings` 中心 `(569,636)` → `14-panel.xml`（38583B）+ `14-player-settings-panel.png`。
- 断言 `settings_panel` PASS：官方 5 行 **播放方式 / 弹幕设置 / 线路 / 全屏长按【OK】效果 / 更多** 全部命中；已移除行 `自动播放` 出现次数 = **0**；`menu_vod_form`、`activity`、`no_new_crash` 全 PASS。

## 5. step12 新增 UNVERIFIED 的初步定位（真实日志证据，非 App 回归）

**现象**：step12 的 `content_type_vod_form` 连续 3 轮菜单 dump 均未命中菜单容器/菜单项 rid；
其余断言（activity / playback_screens / playback_metrics / no_new_crash）全 PASS。

**真实日志/截图证据链**（设备 logcat 时区较宿主机 -8h）：

1. 首页首卡为 31.3s 短视频（`aid=116881763606210`，`cid=39747059901`）：
   - `evidence/12-player-slice.log:261` `19:30:21.391 … READY, playWhenReady=true, …, duration=31300`
   - `evidence/12-player-slice.log:268` `19:30:46.478 … ENDED, playWhenReady=true, buffered=31300, duration=31300`
   - 即视频在 step12 的暂停探针（03:30:49）**之前已自然播完**。
2. 探针发 `DPAD_CENTER`（03:30:49）→ 命中 `togglePlayPause()` 的 ENDED 分支「播完按 OK 从头再播」（`PlayerActivity.java:5376-5391` 保存的官方语义）：
   - `evidence/12-player-slice.log:272` `19:30:49.045 … BUFFERING, playWhenReady=true, buffered=0, duration=31300`
   - `evidence/12-player-slice.log:277` `19:30:49.257 … READY, playWhenReady=true, buffered=13653, duration=31300`
   - 同步日志 `19:30:49.047 … menu shown`（菜单确已唤出）；播放继续（截图时间 00:00→00:15/00:31）。
3. 播放进行中 `uiautomator dump` 受进度更新影响，单轮耗时 **5s+**（`run.log`：保活覆盖截图+dump 5.3s/5.3s/5.2s），且按 Round-005 修复 uidump 期间保活挂起；菜单自动隐藏为 3s（`PlayerActivity.java:159 MENU_AUTO_HIDE_DELAY_MS = 3_000L`）→ dump 快照落在菜单收起后，3 轮均 8071B 无菜单 rid。
4. 反向对照（同 APK、同探针、仅时序不同）：step13 / step14 的视频未播完，暂停生效，uidump 仅 **2.6s/2.7s**（<3s），`13-menu.xml` 29222B、`14-menu.xml` 29197B **首轮命中**，菜单项/形态/设置面板全 PASS。
5. 即时截图 `12-menu-probe-shot.png` / `12-menu-probe-r2-shot.png` / `12-menu-probe-r3-shot.png` 均显示完整菜单（下一集 / 720P 高清 / 倍速 1.25x / 设置 + 顶部标题条），证明菜单唤出与渲染正常。

**初步结论**：step12 UNVERIFIED 由「首卡短视频在探针前播完 → DPAD_CENTER 走官方重播语义而非暂停 → 播放态 uidump 5s 超过菜单 3s 自动隐藏」的数据/时序组合触发；属于 E2E 探针时序与随机首卡数据的抖动，**不是 Round-3 改动引入的应用功能回归**。本轮严格按要求未修改应用代码/断言掩盖该现象，保留原始 dump/截图/日志留档。

## 6. 缺陷与收尾

- `defects.json`：`{"generated_at":"2026-12-20T03:32:58","serial":"emulator-5556","app_version":"0.10.0-beta","defects":[]}`（0 App 缺陷）。
- 设备终态：`topResumedActivity=com.wintersold1er.bilitv/.MainActivity`；`firstInstallTime=2026-12-18 04:02:31` 保持不变；`bilitv_auth.xml` 中 `uname=lsCoco` 仍存在（登录态保留，未卸载、未清数据）。
- 产物目录：`docs/e2e/rounds/round-007/`（`REPORT.md`、`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`screenshots/`、`dumps/`、`evidence/`、`asserts/`、`logs/`）。
