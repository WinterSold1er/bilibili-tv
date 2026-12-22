# Round-006 模拟器全功能 E2E 回归报告（关于页检查更新按钮剥离 + step14 暂停播放捕获验证）

> 结论：**18 步全量执行完成，exit_code=0**。步骤 **PASS 15 / FAIL 0 / UNVERIFIED 3**；
> 断言合计 **P82 / F0 / U3**（共 85 条）；`defects.json = []`（0 App 缺陷）。
> **step14 自动 PASS**（Round-005 的 UNVERIFIED 已消除，全流程 0 次 `could not get idle state.`）。
> 3 项 UNVERIFIED 均为按设计/数据态留档：step03 服务端气泡行无「历史/收藏」入口；
> step15/16 官方 VIP 中心无「关于我们」/「用户协议」入口（无官方 UI 导航路径）。

## 1. 构建与部署

| 项 | 值 |
|---|---|
| 发布构建 | `./gradlew assembleRelease` → **BUILD SUCCESSFUL in 38s**（44 actionable tasks: 15 executed, 1 from cache, 28 up-to-date），`BUILD_RC=0` |
| APK | `app/build/outputs/apk/release/app-release.apk`，7,656,547 B，sha256 `ece50259e6a59cd84ed5497fc73438841b8c6802dab0689c4427908a664192ba`（与轮内 `evidence/00-apk-info.txt` 一致） |
| 覆盖安装 | `adb -s emulator-5556 install -r app/build/outputs/apk/release/app-release.apk` → `Performing Streamed Install / Success`，`INSTALL_RC=0`（未卸载、未清数据） |
| 登录态保留 | 共享首选项 `bilitv_auth.xml` 中 `name="uname"` 值为 `lsCoco`：安装前计数 1、安装后计数 1（仅校验 uname，未输出 token/SESSDATA/cookie）；`firstInstallTime=2026-12-18 04:02:31` 安装前后不变；`lastUpdateTime` 由 `2026-12-19 15:38:50` 更新为 `2026-12-19 17:20:54` |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（redroid14_x86_64，1280x720 @ 240dpi，设计画布 1024x576 scale=1.25）；`build_clean` PASS（3 dex + 0 so + resources.arsc，关键字 `INSTRUMENT|instrLog|instrument4003|FAULT-INJECT` 无命中） |

## 2. E2E 执行命令与耗时

```bash
python3 tools/emulator-e2e/run_round.py --serial emulator-5556 \
  --out docs/e2e/rounds/round-006
```

- 开始：`2026-12-20T01:21:04`；结束：`2026-12-20T01:28:21`；墙钟 **437s**，18 步累计 **423s**；进程退出码 **0**。
- 通道状态：`logcat/dropbox/media_metrics/screencap/uiautomator` 全部 **OK**；`could not get idle state` 全文命中 **0** 次。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`screenshots/`、`dumps/`、`evidence/`、`asserts/`、`logs/`。
- 说明：当前 `tools/emulator-e2e/run_round.py` 本身只自动写出 `summary.json / summary.tsv / results.jsonl / defects.json / defects.md`，不直接写 `REPORT.md`；本报告按 Round-005 同口径依据本轮实测产物汇总生成并校验。

## 3. 18 步结果明细

| 步 | slug | 步骤 | verdict | P/F/U | 耗时(s) | 结论/证据 |
|---|---|---|---|---|---|---|
| 00 | setup | 轮次准备 | PASS | 11/0/0 | 12 | 几何/冷启动/版本/构建洁净/logcat/dropbox/通道/网络全通过 |
| 01 | home-default | 首页默认页 | PASS | 4/0/0 | 11 | MainActivity，tab 锚点「推荐/在追」 |
| 02 | home-tab-walk | 首页 tab 遍历 | PASS | 4/0/0 | 12 | 推荐→影视→动画，pixel_diff MEANDIFF=74.593 |
| 03 | bubble-histfav-entry | 气泡「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6 | 服务端气泡行无该气泡（数据态，与既往一致） |
| 04 | bubble-mine-overlay | 我的覆盖页 | **PASS** | 6/0/0 | 22 | 官方 VIP 卡元素全在、禁止项命中 0（§4.1） |
| 05 | histfav-page | 在追→常看→历史收藏 | PASS | 4/0/0 | 21 | HistoryActivity，历史记录/我的收藏锚点命中 |
| 06 | fav-page | 收藏页 | PASS | 8/0/0 | 32 | 收藏模式 rail 切换与内容区渲染通过 |
| 07 | search-page | 搜索页初始态 | PASS | 7/0/0 | 13 | SearchActivity，综合/默认排序/猜你想搜/热门搜索命中 |
| 08 | search-query | 搜索关键词结果 | PASS | 5/0/0 | 26 | 输入 mv 上屏，pixel_diff MEANDIFF=27.327 |
| 09 | region-manage | 分区管理页（只读） | **PASS** | 4/0/0 | 23 | 精简布局锚点命中、`tv_page_title` 彻底消除（§4.2） |
| 10 | live-square | 直播广场页 | **PASS** | 4/0/0 | 22 | 从 VIP 卡 `live_square_entry` 进入 LiveSquareActivity |
| 11 | live-room | 直播广场→直播间播放 | **PASS** | 4/0/0 | 66 | 进直播流+解码证据；未触发暂停播放捕获（§4.3） |
| 12 | player-vod | VOD 播放（首页首卡） | **PASS** | 5/0/0 | 67 | 预览页自动起播→暂停捕获→菜单 VOD 形态 PASS（§4.4） |
| 13 | player-menu | 播放器控制条唤出 | **PASS** | 4/0/0 | 35 | 预览起播→暂停捕获→菜单项 rid+清晰度 label 命中（§4.4） |
| 14 | player-settings-panel | 播放器设置面板 | **PASS** | 4/0/0 | 40 | 预览起播→暂停捕获→官方 5 行面板全命中、无「自动播放」（§4.5） |
| 15 | about-page | 关于页 | UNVERIFIED | 1/0/1 | 0 | 官方 VIP 中心无「关于我们」入口——无官方 UI 入径 |
| 16 | legal-agreement | 用户协议页 | UNVERIFIED | 1/0/1 | 0 | 官方 VIP 中心无「用户协议」入口——无官方 UI 入径 |
| 17 | exit-dialog | 首页 BACK 退出弹窗 | PASS | 5/0/0 | 15 | 双 id + 取消/确定文案在场；全程未点确定 |

汇总：**步骤 PASS 15 / FAIL 0 / UNVERIFIED 3**；**断言 P82 / F0 / U3**（共 85 条，无 FAIL）；`defects.json=[]`。

## 4. 关键步骤实测证据（含回归对比）

### 4.1 step04 我的页（PASS，无回退）
- 脚本断言：顶部 VIP 卡（命中「直播广场」）、底部会员影视榜（命中「会员影视榜」）、滚动 `pixel_diff` MEANDIFF=57.617、截图非黑、Activity、无新崩溃，6/0/0 全 PASS（与 Round-005 同为 6/0/0）。
- `dumps/04-overlay-top.xml` / `04-overlay-bottom.xml` 核对官方 VIP 卡元素：顶部含 `lsCoco`、`年度大会员`、`我的资产`、`权益中心`、`直播广场`、`会员影视榜`；底部含 `我的资产`、`权益中心`、`直播广场`、`会员影视榜`。
- 禁止项（`退出登录` / `常用功能` / `投屏` / `关于我们` / `用户协议` / `隐私政策` / `DLNA`）在两份 dump 中命中数均为 **0**。

### 4.2 step09 分区管理页（PASS，无回退）
- `dumps/09-region.xml`：`region_manage_root`、`region_list_container`、`rv_region_manage` 锚点均在场；分类行 9 个（在追/精选/推荐/影视/动画/TV专享/蓝色星球3/频道/番剧），每行含 `tv_region_name`。
- `tv_page_title` 出现次数 = **0**（旧页标题彻底消除）；脚本 `region_manage_list` PASS，截图非黑、Activity、无新崩溃全 PASS（与 Round-005 同为 4/0/0）。

### 4.3 step10 / step11 直播广场与直播播放（PASS，无回退）
- step10：VIP 卡 `live_square_entry` → `LiveSquareActivity`；`dumps/10-livesquare.xml` 含 `live_square_title`/`live_square_body` 与「全部推荐」，4/0/0 PASS。
- step11：进入 `PlayerActivity` 直播间；`playback_screens` 两帧非黑 PASS（mean=90.755 / 91.064）；`playback_metrics:直播解码会话` 新增 20 条解码/播放记录（`OMX.google.aac.decoderx10`、`OMX.google.h264.decoderx10`）；无新崩溃，4/0/0 PASS（与 Round-005 同为 4/0/0）。
- 本轮 step11 日志中**没有**「菜单捕获前暂停播放」记录，直播路径未受暂停捕获逻辑影响。

### 4.4 step12 / step13 VOD 播放与预览页起播（PASS，无回退）
- step12（5/0/0，与 Round-005 同断言数）：
  - `12-preview-check.xml` 命中官方封面预览锚点 → 自动 tap `btn_preview_play` 中心 `(134,625)` → `12-preview-wait1.xml` 起播确认（`root_player/player_view`，triggers=1, polls=1）。
  - 播放两帧非黑（mean=74.500 / 76.031）；`playback_metrics:VOD解码会话` 新增 20 条记录（`OMX.google.aac.decoderx11`、`OMX.google.h264.decoderx11`）。
  - 菜单探针前调用暂停播放捕获（`logs/12-player-vod.log:15`："菜单捕获前暂停播放（DPAD_CENTER 隐藏态=播/暂切换+showMenu）：12-vod-probe"），随后 `12-menu-probe.xml` 首轮即命中 `btn_menu_next/btn_menu_speed`，`content_type_vod_form` PASS。
- step13（4/0/0，与 Round-005 同断言数）：
  - `13-preview-check.xml` 预览态 → tap `(134,625)` → `13-preview-wait1.xml` 起播确认。
  - 暂停播放捕获（`logs/13-player-menu.log:11`）后 `13-menu.xml` 首轮命中：`btn_menu_next/btn_menu_speed/btn_menu_settings` 可见、清晰度 label=`720P 高清`、`menu_vod_form` PASS。

### 4.5 step14 播放器设置面板（自动 PASS，Round-005 修复验证）
- `logs/14-player-settings-panel.log` 流程：
  1. 冷启动进首页首卡 → `14-preview-check.xml` 检测到官方封面预览页；
  2. tap `btn_preview_play` 中心 `(134,625)` → `14-preview-wait1.xml` 起播确认（status=started，triggers=1，polls=1）；
  3. 菜单捕获前暂停播放（`logs/14-player-settings-panel.log:11`："菜单捕获前暂停播放（DPAD_CENTER 隐藏态=播/暂切换+showMenu）：14"）；
  4. `DPAD_DOWN` 唤出菜单 + 保活挂起（静置 0.25s 后 uidump，空闲窗口）→ `14-menu.xml` 30622B 成功（首轮命中），`menu_vod_form` PASS；
  5. tap `btn_menu_settings` 中心 `(569,636)` → `14-panel.xml` 40008B，`14-player-settings-panel.png` 截图成功；
  6. 断言 `settings_panel` PASS：官方 5 行 **播放方式 / 弹幕设置 / 线路 / 全屏长按【OK】效果 / 更多** 全部命中；已移除行 `自动播放` 出现次数 = **0**；`no_new_crash` PASS。
- 全程日志中 `could not get idle state` 命中 **0** 次，无 3 轮重试失败；Round-005 的 UNVERIFIED 根因（保活键与 uidump 并发）在本轮完整流程中未复现。

## 5. 新增暂停播放捕获的副作用排查

- 全轮 `run.log` 中「菜单捕获前暂停播放」仅出现 **3 次**，对应 `logs/12-player-vod.log:15`、`logs/13-player-menu.log:11`、`logs/14-player-settings-panel.log:11`；其它步骤（01–11、15–17）均未触发。
- 受影响的 3 个步骤（12/13/14）均为 **PASS**，且后续/相邻步骤无异常：
  - step12 暂停捕获后仍完成 VOD 形态菜单断言与 20 条播放 metrics 采集（PASS）；
  - step13 暂停捕获后菜单项/清晰度 label/形态断言全 PASS；
  - step14 暂停捕获后官方 5 行面板断言 PASS；
  - step04/09/10/11 与 Round-005 断言数一致、全部 PASS（无回退）；
  - step15/16 仍为原设计的 UNVERIFIED，step17 退出弹窗 PASS；
  - 全程 dropbox 无新增目标包崩溃（0→0），未出现新的工具/环境缺陷。
- 结论：暂停播放捕获仅作用于 VOD 预览起播后的 12/13/14 菜单捕获路径，未引起其它步骤异常或状态泄漏。

## 6. 缺陷与收尾

- `defects.json`：`{"generated_at":"2026-12-20T01:28:21","serial":"emulator-5556","app_version":"0.10.0-beta","defects":[]}`（0 App 缺陷）。
- 设备终态：`mCurrentFocus` / `topResumedActivity` 均为 `com.wintersold1er.bilitv/.MainActivity`；`firstInstallTime=2026-12-18 04:02:31` 保持不变；`bilitv_auth.xml` 中 `uname=lsCoco` 仍存在（登录态保留，未卸载、未清数据）。
- 产物目录：`docs/e2e/rounds/round-006/`（`REPORT.md`、`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`screenshots/`、`dumps/`、`evidence/`、`asserts/`、`logs/`）。
