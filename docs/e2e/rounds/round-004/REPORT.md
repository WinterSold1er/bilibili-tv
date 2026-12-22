# Round-004 模拟器全功能 E2E 回归报告（P0 官方化改动验证）

> 结论：**18 步全量执行完成，exit_code=0**。步骤 **PASS 12 / FAIL 0 / UNVERIFIED 6**；
> 断言合计 **P77 / F0 / U8**（共 85 条）；`defects.json = []`，**无 App 缺陷**。
> 6 项 UNVERIFIED 中：step03 为服务端气泡数据态（与既往一致）；step15/16 为官方化后
> 无官方 UI 入口（脚本按设计显式 UNVERIFIED）；step12/13/14 为 **E2E 脚本未适配官方
> 封面预览页** 所致（P0 已恢复官方 `showPreview`，脚本仍按「自动直进播放」流程按
> DPAD_DOWN 唤菜单），非 App 回归。其中 **step14 官方 5 行设置面板** 与 **step11 直播
> 底栏隐藏设置** 已通过同构建手动补充流程实测验证通过（见 §5）。

## 1. 构建与部署

| 项 | 值 |
|---|---|
| debug 构建 | `./gradlew assembleDebug` → BUILD SUCCESSFUL in 11s；`app/build/outputs/apk/debug/app-debug.apk`，9,471,804 B，sha256 `612def0cfecc3823632457192c9e6e0972cb14e8daa885dce5e916fe3cd80a57`，Android Debug 签名 |
| debug 安装失败 | `adb -s emulator-5556 install -r app-debug.apk` → `Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: Existing package com.wintersold1er.bilitv signatures do not match newer version; ignoring!]`。原因：5556 已装包为 BiliTV 发布签名（`CN=BiliTV`，SHA-256 `639e4d9d…88eb5c`），与 debug 签名不同；红线禁止卸载/清数据（登录态 `uname=lsCoco` 不可恢复） |
| 同签名发布构建 | `./gradlew assembleRelease` → BUILD SUCCESSFUL in 45s；`app/build/outputs/apk/release/app-release.apk`，7,660,387 B，sha256 `7fa0d65d606cf66e3a7c93a1486be0f743894c44213d31d18936ed04489d8940`，BiliTV 发布签名（与已装包一致） |
| 安装结果 | `adb -s emulator-5556 install -r app-release.apk` → `Success`；`firstInstallTime=2026-12-18 04:02:31` 保留；`lastUpdateTime=2026-12-19 14:29:30`；安装后拉取 base.apk sha256 与本地一致 `7fa0d65d…` |
| 版本/洁净 | versionName=`0.10.0-beta`，versionCode=`10010`；`build_clean` PASS（3 dex + 0 so + resources.arsc 扫描 `INSTRUMENT|instrLog|instrument4003|FAULT-INJECT` 无命中） |
| 设备 | `emulator-5556`（redroid_x86_64，本次实测 Android 14 / SDK 34，1280x720 @ 240dpi，设计画布 1024x576 scale=1.25）；登录态 `uname=lsCoco` 全程保留 |

## 2. E2E 执行命令与耗时

```bash
python3 tools/emulator-e2e/run_round.py --serial emulator-5556 \
  --out docs/e2e/rounds/round-004
```

- 开始：2026-12-19 22:29:58；结束：22:37:04；墙钟 426s，18 步累计 415s；进程退出码 **0**。
- 通道状态：logcat/dropbox/media_metrics/screencap/uiautomator 全部 **OK**。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`screenshots/`、`dumps/`、`evidence/`、`asserts/`、`logs/`、`manual-p0-verify/`。

## 3. 18 步结果明细

| 步 | slug | 步骤 | verdict | P/F/U | 耗时(s) | 结论/证据 |
|---|---|---|---|---|---|---|
| 00 | setup | 轮次准备 | PASS | 11/0/0 | 12 | 几何/冷启动/版本/构建洁净/logcat/dropbox 全通过 |
| 01 | home-default | 首页默认页 | PASS | 4/0/0 | 11 | MainActivity，tab 锚点「推荐/在追」 |
| 02 | home-tab-walk | 首页 tab 遍历 | PASS | 4/0/0 | 12 | 推荐→影视→动画，diff≥2.0 |
| 03 | bubble-histfav-entry | 气泡「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6 | 服务端气泡行无该气泡（数据态，同前几轮） |
| 04 | bubble-mine-overlay | 我的覆盖页 | **PASS** | 6/0/0 | 22 | 官方 VIP 卡（见 §4） |
| 05 | histfav-page | 在追→常看→历史收藏 | PASS | 4/0/0 | 21 | HistoryActivity |
| 06 | fav-page | 收藏页 | PASS | 8/0/0 | 32 | 收藏模式切换 |
| 07 | search-page | 搜索页初始态 | PASS | 7/0/0 | 13 | SearchActivity |
| 08 | search-query | 搜索关键词结果 | PASS | 5/0/0 | 28 | 结果页 diff 通过 |
| 09 | region-manage | 分区管理页（只读） | PASS | 4/0/0 | 23 | RegionManageActivity |
| 10 | live-square | 直播广场页 | **PASS** | 4/0/0 | 22 | 官方 VIP 卡 `live_square_entry` 入口（见 §4） |
| 11 | live-room | 直播广场→直播间播放 | **PASS** | 4/0/0 | 66 | 进直播流+解码证据；底栏隐藏设置补充实测通过（§5） |
| 12 | player-vod | VOD 播放（首页首卡） | UNVERIFIED | 4/0/1 | 58 | 进 PlayerActivity 且画面非黑，但停在官方封面预览页；脚本未点「播放」→ 菜单未唤出，形态断言未判定 |
| 13 | player-menu | 播放器控制条唤出 | UNVERIFIED | 2/0/2 | 40 | 同上：预览页无底栏菜单 rid；控制条/形态断言未判定 |
| 14 | player-settings-panel | 播放器设置面板 | UNVERIFIED | 2/0/2 | 34 | 同上；**手动补充流程已验证官方 5 行+无自动播放（§5）** |
| 15 | about-page | 关于页 | UNVERIFIED | 1/0/1 | 0 | 官方 VIP 中心无「关于我们」入口（自研常用功能已移除）——无官方 UI 入径 |
| 16 | legal-agreement | 用户协议页 | UNVERIFIED | 1/0/1 | 0 | 官方 VIP 中心无「用户协议」入口——无官方 UI 入径 |
| 17 | exit-dialog | 首页 BACK 退出弹窗 | PASS | 5/0/0 | 15 | 双 id + 取消/确定文案在场；全程未点确定 |

汇总：**步骤 PASS 12 / FAIL 0 / UNVERIFIED 6**（步骤通过率 12/18 = 66.7%；无 FAIL）；
**断言 P77 / F0 / U8**（可判定断言 77/77 全 PASS = 100%）。

## 4. P0 核心步骤验证

### step04 我的页（PASS，真实 dump 证据）
- `dumps/04-overlay-top.xml` / `04-overlay-bottom.xml`：
  - 官方 VIP 卡对齐：`vip_header`（`lsCoco`、`年度大会员 至 2027-04-28`）、`vip_header_coupon_bt`「我的资产」、`vip_header_privilege_bt`「权益中心」、`live_square_entry`「直播广场」、`会员影视榜` 标题/榜单卡。
  - 禁止项检索命中 0：`退出登录`、`常用功能`、`投屏`、`关于我们`、`用户协议`、`隐私政策`、`DLNA` 均未出现；无非官方直接登出入口、无常用功能区块、无投屏开关。
  - 脚本断言：`deep_text:覆盖页顶部VIP卡`（直播广场）PASS、`deep_text:覆盖页底部会员影视榜` PASS、滚动 `pixel_diff` MEANDIFF=56.774 PASS。

### step10 / step11 直播广场与直播流（PASS）
- 入口路径真实走官方 VIP 卡：
  - 首页气泡 `个人中心`（`bubble_server`，tap 229,44）→ 我的覆盖页 `dumps/10-mine.xml`（含 `live_square_entry` 锚点）→ tap 133,290 → `LiveSquareActivity`；`dumps/10-livesquare.xml` 含页面专属 `live_square_title` / `live_square_body` 与「全部推荐」。
  - step11 同样从 VIP 卡进入直播广场（`11-mine.xml` → `11-livesquare.xml`），tap 直播卡片 545,249 后进入 `PlayerActivity`；`playback_screens` 非黑 PASS；`playback_metrics:直播解码会话` 新增 20 条（解码类 2 / 播放会话类 17 / 其它 1，codecs `OMX.google.aac.decoderx1` `OMX.google.h264.decoderx1`）；无新崩溃。
- 直播底栏隐藏设置：脚本 step11 不唤出直播控制条，已在同构建手动补充实测（§5）：直播菜单 `bottom_bar` 在场，无 `btn_menu_settings` / `btn_icon_settings`，亦无 `btn_icon_comment` / `btn_icon_chatlist` 非官方图标。

### step14 播放器设置面板（脚本 UNVERIFIED，手动补充实测 PASS）
- 脚本 UNVERIFIED 根因（非 App 缺陷）：
  - P0 改动在 `PlayerActivity` 恢复了官方封面预览页（`showPreview(data)`，源码 `PlayerActivity.java:2611`），UGC 首卡进入 PlayerActivity 后停在 `preview_overlay`（`tv_preview_title` / `tv_preview_desc` / `tv_preview_up` / `btn_preview_play`），不再自动起播。
  - `run_round.py` step12/13/14 仍沿用旧假设（进播放器即播放，直接 `DPAD_DOWN` 唤菜单），从未点击预览页「播放」按钮；预览态不存在 `bottom_bar`，故三轮 dump 9078–9092B 全部只有预览节点（`dumps/12-menu-probe-r3.xml`、`13-menu-r3.xml`、`14-menu-r3.xml`），菜单 rid 缺失 → 如实记 UNVERIFIED。
- 手动补充实测（`manual-p0-verify/`）：
  - 进入 PlayerActivity 预览页（`vod-preview.xml`，`btn_preview_play` bounds `[60,605][208,645]`）→ tap 播放 (134,625) → 进入真实播放（`vod-playing.xml`，预览节点消失）。
  - DPAD_DOWN + 保活 dump 捕获控制条：`vod-menu-ka.xml`（`bottom_bar=True`，`btn_menu_settings=True`，bounds `[510,613][629,660]`）→ tap 设置 (569,636) → 面板 `vod-settings-panel.xml` + 截图 `vod-settings-panel.png`。
  - 面板精确行：`设置`(标题)、`播放方式`(单集播放)、`弹幕设置`、`线路`(主线路)、`全屏长按【OK】效果`(二倍速)、`更多`。官方 5 行全部命中，**`自动播放` 不存在**。

## 5. 手动补充验证（同 APK，`manual-p0-verify/`）

1. **VOD 设置面板（step14 P0）**：
   - 命令流：冷启动首页 → DPAD_CENTER 首卡 → 预览页 tap `btn_preview_play` → 播放 → DPAD_DOWN + DPAD_UP 保活 dump → tap `btn_menu_settings` → dump + 截图。
   - 结果：官方 5 行 `{播放方式:True, 弹幕设置:True, 线路:True, 全屏长按【OK】效果:True, 更多:True}`，`自动播放: False`；截图 `vod-settings-panel.png` 视觉一致（无自动播放行）。
2. **直播底栏（step10/11 P0）**：
   - 命令流：冷启动首页 → 气泡「个人中心」→ VIP 卡 `live_square_entry` → 直播广场首卡 → PlayerActivity → DPAD_DOWN + 保活 dump + 截图。
   - 结果：`live-menu-ka.xml` / `live-menu.png`：`bottom_bar=True`；菜单/图标 rid 仅 `btn_icon_danmaku`、`btn_icon_quality`、`btn_menu_danmaku`、`btn_menu_quality`、`btn_menu_watch_phone`、`btn_menu_live_booking`、`btn_menu_live_square`；`btn_menu_settings=False`、`btn_icon_settings=False`、`btn_icon_comment=False`、`btn_icon_chatlist=False`。直播底栏彻底无设置入口与非官方图标。

## 6. 结论与建议

- App：**0 FAIL / 0 新增缺陷**；P0 官方化（我的页 VIP 卡、直播入口经 VIP 卡、直播底栏隐藏设置、设置面板官方 5 行无自动播放）在同构建上均已实测确认。
- 工具链缺口（非 App 缺陷）：`tools/emulator-e2e/run_round.py` step12/13/14 需适配官方封面预览页——进入 PlayerActivity 后先检测 `btn_preview_play` 并 tap/OK 起播，再执行原菜单/设置面板探针；本次按回归执行边界未改动脚本，结论如实保留 UNVERIFIED。
- 状态收尾：`emulator-5556` 终态前台 `MainActivity`，`uname=lsCoco` 登录态保留，dropbox 无新增崩溃，`emulator-5554` 与 15555 隧道全程未触碰。
