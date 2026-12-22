# Round-017 Phase 2b 补充实测（E2E 19 步之外）

设备：`emulator-5556`；所有 adb 调用均带 `ANDROID_ADB_SERVER_PORT=5041`；shell `uid=0(root)`。
未卸载、未 `pm clear`、未清数据、未退出登录、未发 KEYCODE_POWER(26)。
dump 在 `evidence/phase2b-dumps/`，截图在 `evidence/phase2b-shots/`；驱动脚本在 `/tmp/round017-supplement-*.py`（仅写本轮 evidence 与 `/tmp`）。
时间均为 CST（2026-12-23）。E2E 19 步结束后顺序执行。

## a) 通知中心（直接启动页面本体）

**为何不从 Mine 网格进入**：官方旧样式 fallback 列表 `[0,8,11,1,4,5,6,7,12,15]` **不含 code 14**，
故在无服务器 settings 的 fallback 状态下 Mine 网格不会出现「通知中心」——这是官方口径
（reviewer-31 / round-016 已确认），不是缺陷；有服务端 settings 时列表含 14 才显示。
本轮按任务改为直接启动页面本体实测。

- `am start -W -n com.wintersold1er.bilitv/.NotificationCenterActivity` → `Status: ok`，`Activity: com.wintersold1er.bilitv/.NotificationCenterActivity`（TotalTime 87ms）。
- 等 2s 后前台断言：`topResumedActivity=…com.wintersold1er.bilitv/.NotificationCenterActivity`。
- 初始 dump（`a-notification-initial.xml`）：标题 `notification_title`「通知中心」；Tab `notification_tab_title`「系统通知」「预约提醒」；「全部已读」；列表为**真实数据**（3 条 `notification_item_root`，含「超级大会员服务过期通知」「超级大会员服务到期提醒」，带「未读」与日期 2026-12-05 / 2026-12-01）。非空态、非错误重试态。
- DPAD 右：焦点由首 Tab（`notification_tab_item` bounds `[100,145][245,191]`，focused=true）移到第二 Tab（`[265,145][410,191]`），列表仍为系统通知（切换需 OK）。DPAD 下：焦点落到首条 `notification_item_root`。再次 DPAD 右：焦点仍在列表首条（`a-notification-after-right/down/right2.xml`）。
- 补做 OK 切换（`a2`）：DPAD 右聚焦「预约提醒」后 DPAD_CENTER → 前台仍为 `NotificationCenterActivity`，列表 `notification_item_root` 计数 0，显示空态 `notification_status`「暂无通知」（`a-notification-tab2-selected.xml` / `.png`）。两 Tab 均可达。
- BACK → 前台 `com.wintersold1er.bilitv/.MainActivity`。
- 崩溃核查：前后 `logcat -d -b crash` 仅有旧的系统 `bluetooth@1.1-s` SIGABRT（12-22 14:55，非目标包），无目标包提及；补充实测终态 `dumpsys dropbox` 目标包计数 0。

## b) 播放器 903「问题反馈」（尝试，实际到达）

导航口径取自 `tools/emulator-e2e/run_round.py` 的 step_12/13/14：冷启动首页 → 等 8s → 首卡 DPAD_CENTER 进播放器 → 封面预览页 DPAD_CENTER 起播 → 等 15s → 隐藏态 DPAD_CENTER 暂停并唤出控制条 → DPAD_UP 保活 dump 取 `btn_menu_settings` bounds 并 tap 其中心 → 设置面板。

- 第 1 次尝试（`b-*`，01:39）：到达 VOD 播放器并打开设置面板（5 行：播放方式 / 弹幕设置 / 线路 / 全屏长按【OK】效果 / 更多，`b-panel.xml`），但 DPAD_DOWN×4 后 CENTER 未打开「更多」二级面板（dump 仍为主面板，`b-more-panel.xml`）；logcat 仅见 `settings panel open` / 末尾 `settings panel close`，无二级面板打开。按实记录为未完成该次尝试。
- 中途一次状态失稳尝试（`b2-*`）：CENTER 误续播、dump 慢、菜单 3s 自动隐藏，3 轮未取到 `btn_menu_settings`，中止（未臆造）。
- 第 3 次尝试（`b3-*`，01:41:07→01:41:59）：同一冷启动路径，`btn_menu_settings` 第 1 轮命中（bounds `[510,613][629,660]`），tap 后设置面板 5 行全在；UP 环绕后 CENTER 仍未开二级面板，随后 DPAD_DOWN×4 + CENTER 打开二级「更多」面板（`b3-more-panel-retry.xml`）：行序为「更多 / 进度显示 / 开启 / 视频信息 / **问题反馈** / 镜像播放 / 关闭 / 在线人数显示 / 开启」；再 DPAD_DOWN×2 落「问题反馈」后 DPAD_CENTER → **前台 `com.wintersold1er.bilitv/.HelpFeedbackActivity`**（`b3-feedback.xml` / `.png`）：标题「帮助与反馈」，Tab 为 快捷反馈 / 会员问题 / 会员转移 / 登录问题 / 播放问题 / 投屏问题 / 其他问题 / 联系客服，首 Tab 文案「意见反馈入口尚未接入，敬请期待」。logcat `PlayerSettings: settings panel close`（17:41:55，与 903 打开反馈页收面板一致）。
- 结论：**903 问题反馈入口存在且可达**（主面板「更多」二级面板第 3 行）；从设置面板到二级面板的按键导航在本轮实测中不稳定（UP 环绕未生效、DOWN 需重试），记录如实，不掩盖；入口本身已验证进入 `HelpFeedbackActivity` 且无崩溃。

## c) 结束后回 MainActivity

- 从 `HelpFeedbackActivity` 发 BACK → 回 `PlayerActivity`（903 返回口径）；随后 `am force-stop` + `am start -W -n com.wintersold1er.bilitv/.MainActivity`（冷启动）→ 前台 `MainActivity`（01:42:22，`evidence/00-final-state.txt`）。
- 终态：`uname_count=1`、`uname_value=lsCoco`；`versionName=0.10.0-beta` / `versionCode=10010`；`firstInstallTime=2026-12-18 04:02:31` 不变；`lastUpdateTime=2026-12-22 17:29:31`（本轮安装）；本地与设备 `base.apk` sha256 均为 `bf3ba76082249000c64432e1d6ea992e9f995fd3d9487a6585d329558228032a`。
- 崩溃核查：`logcat -d -b crash` 与 `dumpsys dropbox` 中 `com.wintersold1er` 计数均为 **0**。

## 证据清单

- `phase2b-dumps/a-notification-*.xml`、`a-notification-tab2-*.xml`；`phase2b-shots/a-notification-*.png`。
- `phase2b-dumps/b-*.xml`（第 1 次尝试）、`b2-menu-*.xml`（失稳中止）、`b3-*.xml`（成功到达 903）；`phase2b-shots/b3-*.png`。
- `/tmp/round017-evidence/supplement-a.log`、`supplement-a2.log`、`supplement-b.log`、`supplement-b2.log`、`supplement-b3.log`（驱动原始输出）。
