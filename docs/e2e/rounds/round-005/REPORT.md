# Round-005 模拟器全功能 E2E 回归报告（P0 剥离 + P1 分区管理精简 + 行卡焦点动画剥离验证）

> 结论：**18 步全量执行完成，exit_code=0**。步骤 **PASS 14 / FAIL 0 / UNVERIFIED 4**；
> 断言合计 **P80 / F0 / U5**（共 85 条）；`defects.json = []`（0 App 缺陷）。
> 4 项 UNVERIFIED 中：step03 为服务端气泡数据态（与既往一致）；step15/16 为官方化后
> 无官方 UI 入口（脚本按设计显式 UNVERIFIED）；step14 为 E2E 工具链 uiautomator dump
> 通道与保活键并发冲突导致 `ERROR: could not get idle state.`（非 App 缺陷，已复现根因，
> 并通过无并发键的手动流程实测官方 5 行设置面板 PASS，见 §5）。

## 1. 构建与部署

| 项 | 值 |
|---|---|
| 发布构建 | `./gradlew assembleRelease` → **BUILD SUCCESSFUL in 34s**（44 actionable tasks: 15 executed, 1 from cache, 28 up-to-date），`PIPE_RC=0` |
| APK | `app/build/outputs/apk/release/app-release.apk`，7,657,765 B，sha256 `01bedc7f43a10795bd33452b7cf56b844d8e226ce83c4f8c3e0b9f22b7f5cfeb`（与轮次内 `build_clean` 记录一致） |
| 覆盖安装 | `adb -s emulator-5556 install -r app/build/outputs/apk/release/app-release.apk` → `Performing Streamed Install / Success`，`INSTALL_RC=0`（未卸载、未清数据） |
| 登录态保留 | `firstInstallTime=2026-12-18 04:02:31` 安装前后不变；`lastUpdateTime` 由 `2026-12-19 14:29:30` 更新为 `2026-12-19 15:38:50`；手动 dump `manual-supplement/login-state-mine.xml` 中仍含 `lsCoco` / `年度大会员 至 2027-04-28` / `live_square_entry` |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（redroid14_x86_64，1280x720 @ 240dpi，设计画布 1024x576 scale=1.25）；`build_clean` PASS（3 dex + 0 so + resources.arsc，关键字 `INSTRUMENT|instrLog|instrument4003|FAULT-INJECT` 无命中） |

## 2. E2E 执行命令与耗时

```bash
python3 tools/emulator-e2e/run_round.py --serial emulator-5556 \
  --out docs/e2e/rounds/round-005
```

- 开始：`2026-12-19T23:38:57`；结束：`2026-12-19T23:48:24`；墙钟 **567s**，18 步累计 **555s**；进程退出码 **0**。
- 通道状态：`logcat/dropbox/media_metrics/screencap/uiautomator` 全部 **OK**（步骤级第 14 步 dump 失败为局部并发冲突，非基线通道不可用）。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`screenshots/`、`dumps/`、`evidence/`、`asserts/`、`logs/`、`manual-supplement/`。
- 复现轮补充：`python3 tools/emulator-e2e/run_round.py --only 14 --serial emulator-5556 --out docs/e2e/rounds/round-005-step14-rerun` → step14 仍 **UNVERIFIED**（6 次 dump 全部失败，耗时 116s，RERUN_RC=0），确认 step14 dump 失败可复现、非偶发。

## 3. 18 步结果明细

| 步 | slug | 步骤 | verdict | P/F/U | 耗时(s) | 结论/证据 |
|---|---|---|---|---|---|---|
| 00 | setup | 轮次准备 | PASS | 11/0/0 | 13 | 几何/冷启动/版本/构建洁净/logcat/dropbox/通道/网络全通过 |
| 01 | home-default | 首页默认页 | PASS | 4/0/0 | 10 | MainActivity，tab 锚点「推荐/在追」 |
| 02 | home-tab-walk | 首页 tab 遍历 | PASS | 4/0/0 | 12 | 推荐→影视→动画，pixel_diff MEANDIFF=72.635 |
| 03 | bubble-histfav-entry | 气泡「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6 | 服务端气泡行无该气泡（数据态，同前几轮） |
| 04 | bubble-mine-overlay | 我的覆盖页 | **PASS** | 6/0/0 | 22 | 官方 VIP 卡元素全在、禁止项命中 0（§4.1） |
| 05 | histfav-page | 在追→常看→历史收藏 | PASS | 4/0/0 | 21 | HistoryActivity，历史记录/我的收藏锚点命中 |
| 06 | fav-page | 收藏页 | PASS | 8/0/0 | 32 | 收藏模式 rail 切换与内容区渲染通过 |
| 07 | search-page | 搜索页初始态 | PASS | 7/0/0 | 13 | SearchActivity，综合/默认排序/猜你想搜/热门搜索命中 |
| 08 | search-query | 搜索关键词结果 | PASS | 5/0/0 | 27 | 输入 mv 上屏，pixel_diff MEANDIFF=27.303 |
| 09 | region-manage | 分区管理页（只读） | **PASS** | 4/0/0 | 23 | 精简布局锚点命中、`tv_page_title` 彻底消除（§4.2） |
| 10 | live-square | 直播广场页 | **PASS** | 4/0/0 | 22 | 从 VIP 卡 `live_square_entry` 进入 LiveSquareActivity |
| 11 | live-room | 直播广场→直播间播放 | **PASS** | 4/0/0 | 68 | 进直播流+解码证据；底栏官方化手动补测通过（§4.3） |
| 12 | player-vod | VOD 播放（首页首卡） | **PASS** | 5/0/0 | 119 | 预览页自动点「播放」→ 起播+菜单 VOD 形态确认（§4.4） |
| 13 | player-menu | 播放器控制条唤出 | **PASS** | 4/0/0 | 35 | 预览页自动点「播放」→ 菜单项 rid+清晰度 label 命中 |
| 14 | player-settings-panel | 播放器设置面板 | UNVERIFIED | 2/0/2 | 117 | 预览起播 OK；dump 通道被保活键并发阻塞，手动实测 5 行面板 PASS（§5） |
| 15 | about-page | 关于页 | UNVERIFIED | 1/0/1 | 0 | 官方 VIP 中心无「关于我们」入口——无官方 UI 入径 |
| 16 | legal-agreement | 用户协议页 | UNVERIFIED | 1/0/1 | 0 | 官方 VIP 中心无「用户协议」入口——无官方 UI 入径 |
| 17 | exit-dialog | 首页 BACK 退出弹窗 | PASS | 5/0/0 | 15 | 双 id + 取消/确定文案在场；全程未点确定 |

汇总：**步骤 PASS 14 / FAIL 0 / UNVERIFIED 4**；**断言 P80 / F0 / U5**（共 85 条，无 FAIL）；`defects.json=[]`。

## 4. 关键步骤实测证据

### 4.1 step04 我的页（PASS）
- 脚本断言：顶部 VIP 卡（命中「直播广场」）、底部会员影视榜（命中「会员影视榜」）、滚动 `pixel_diff` MEANDIFF=57.942、截图非黑、Activity、无新崩溃，6/0/0 全 PASS。
- `dumps/04-overlay-top.xml` / `04-overlay-bottom.xml` 核对官方 VIP 卡元素：`lsCoco`、`年度大会员 至 2027-04-28`、`开通超级大会员`、`我的资产`、`权益中心`、`直播广场`、`会员影视榜奉上~精彩一键直达` 均在。
- 禁止项（`退出登录` / `常用功能` / `投屏` / `关于我们` / `用户协议` / `隐私政策` / `DLNA`）在两份 dump 中命中数均为 **0**。

### 4.2 step09 分区管理页（PASS）
- `dumps/09-region.xml`：`region_manage_root`、`region_list_container`、`rv_region_manage` 锚点均在场；分类行 9 个（1 在追、2 精选、3 推荐、4 影视、5 动画、6 TV专享、7 蓝色星球3、8 频道、9 番剧），每行含 `tv_region_name` 与「已启用」。
- `tv_page_title` 出现次数 = **0**（旧页标题彻底消除）；脚本 `region_manage_list` PASS，截图非黑、Activity、无新崩溃全 PASS。

### 4.3 step10 / step11 直播广场与直播播放（PASS + 手动底栏补证）
- step10：VIP 卡 `live_square_entry` → `LiveSquareActivity`；`dumps/10-livesquare.xml` 含页面专属锚点与「全部推荐」。
- step11：进入 `PlayerActivity` 直播间；`playback_screens` 两帧任一非黑 PASS；`playback_metrics:直播解码会话` 新增 20 条解码/播放记录（`OMX.google.aac.decoderx3`、`OMX.google.h264.decoderx3`）；无新崩溃。
- 底栏手动补测（`manual-supplement/live-menu.xml/.png`，脚本 step11 本身不唤出直播菜单）：
  - `bottom_bar` 在场；官方直播项 `btn_menu_danmaku`、`btn_menu_quality`、`btn_menu_live_booking`、`btn_menu_live_square`、`btn_menu_watch_phone` 在场；文案「开启 / 720P 高清 / 用手机看 / 开播提醒 / 直播广场 / ● 直播中」。
  - `btn_menu_settings`、`btn_icon_settings`、`btn_icon_comment`、`btn_icon_chatlist`、`btn_menu_next`、`btn_menu_speed` 全部 **缺席**；截图 `live-menu.png` 显示直播正常播放画面，无设置按钮与非官方图标。

### 4.4 step12 / step13 / step14 VOD 播放与预览页起播
- 新适配的官方封面预览页逻辑三步均生效：
  - step12：`12-preview-check.xml` 命中 `preview_overlay/preview_cover/tv_preview_title/btn_preview_play` → 自动 tap 播放按钮中心 `(134,625)` → `12-preview-wait1.xml` 预览锚点消失、播放界面锚点在场 → 起播成功；随后菜单探测前两轮 dump 失败，第 3 轮命中 `btn_menu_next/btn_menu_speed`，`content_type_vod_form` PASS；播放两帧非黑，VOD 解码 metrics 20 条。
  - step13：`13-preview-check.xml` 预览态 → tap `(134,625)` → `13-preview-wait1.xml` 起播确认（`bottom_bar/player_progress_row/player_seek_bar/btn_play_state/root_player/player_view`）→ 首轮菜单 dump 即命中：`btn_menu_next/btn_menu_speed/btn_menu_settings` 可见、清晰度 label=`720P 高清`、`menu_vod_form` PASS。
  - step14：预览态自动起播成功（`14-preview-check.xml` → tap `(134,625)` → `14-preview-wait1.xml` loading → `14-preview-wait2.xml` 起播确认，`polls=2`）；但随后 `_open_menu_and_dump` 3 轮 × 每轮 2 次 dump 全部失败，脚本如实记 `settings_panel` / `menu_vod_form` UNVERIFIED。根因见 §5。

## 5. step14 UNVERIFIED 根因与手动补充验证

### 根因（E2E 工具链问题，非 App 缺陷）
- `logs/14-player-settings-panel.log`：3 轮保活期间 dump 全部失败；但同轮截图 `screenshots/14-menu-shot.png`、`14-menu-r2-shot.png`、`14-menu-r3-shot.png` 均清晰显示 VOD 底栏菜单已唤出（含齿轮「设置」项、下一集/720P 高清/倍速 1.25x）。
- 手动复现：播放中以后台每 1s 发送 `DPAD_UP` 模拟保活，同时执行 `adb -s emulator-5556 shell uiautomator dump /sdcard/manual-ka.xml` → 输出 `ERROR: could not get idle state.`（耗时 11.222s，文件未生成）。即 `_open_menu_and_dump` 的并发保活键持续打断 UI 空闲态，uiautomator 无法取到 idle state；是否成功依赖时序（step12 第 3 轮、step13 首轮成功，step14 两轮共 6 次全失败）。
- 不并发发键时手工 dump 正常：预览页/暂停后的 VOD 菜单/设置面板/直播菜单均 <3s 成功（见 `manual-supplement/`）。

### 手动补充实测（同构建、同 emulator-5556，未修改 App 或 run_round.py）
1. 进入 VOD 播放 → 暂停 → `DPAD_DOWN` 唤出菜单 → dump `manual-supplement/vod-menu.xml`：`menu_visible=True`、`vod_hit=['btn_menu_next','btn_menu_speed']`、`live_hit=[]`、`btn_menu_settings` 在场、清晰度标签 `720P 高清`，`bottom_bar/btn_play_state` 均在场。
2. 点击 `btn_menu_settings` 中心 → dump `manual-supplement/vod-panel.xml`，截图 `vod-panel.png`：
   - 面板官方 5 行全命中：`播放方式`（单集播放）、`弹幕设置`、`线路`（主线路）、`全屏长按【OK】效果`（二倍速）、`更多`。
   - 已移除行 `自动播放` **不存在**；用 run_round.py 官方常量评估：`miss=[] extra=[] => PASS`（`verify.txt`）。
3. 直播菜单复核见 §4.3，使用相同无并发键暂停法获取 `live-menu.xml/.png`。

> 说明：step14 脚本 verdict 仍如实保留 UNVERIFIED；上述手动证据仅证明 App 侧 5 行官方设置面板功能正确，工具链 `_open_menu_and_dump` 并发保活导致的 dump 失败需由后续修复处理。

## 6. 缺陷与收尾

- `defects.json`：`{"generated_at":"2026-12-19T23:48:24","serial":"emulator-5556","app_version":"0.10.0-beta","defects":[]}`（0 App 缺陷；工具链问题已在本报告 §5 记录，不伪造成 App 缺陷）。
- `dropbox` 全程 0 新增目标包崩溃；`logcat/showLoading` 无异常；`build_clean` 通过。
- 设备终态：app 前台 `com.wintersold1er.bilitv/.MainActivity`，登录态 `lsCoco` 保留（未卸载、未清数据）。
- 产物目录：`docs/e2e/rounds/round-005/`（正式轮）+ `docs/e2e/rounds/round-005-step14-rerun/`（step14 复现轮）+ `manual-supplement/`（手动补证）。
