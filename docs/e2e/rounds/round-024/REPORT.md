# Round-024 模拟器全功能 E2E 回归报告（23 步 + HelpFeedback/WatchLater 修复复测）

> 结论：**23 步全量执行完成，exit_code=0（`overall=UNVERIFIED`，仅 2 步数据态 UNVERIFIED）**。步骤 **PASS 21 / FAIL 0 / UNVERIFIED 2**；
> 断言合计 **P140 / F0 / U2**（共 142 条）；E2E `defects.json` **0 个缺陷**（App 缺陷 0、工具/环境问题 0，`NEW_DEFECT` 0）。
> step 19/20/21/22 保持 PASS；step 03/07 数据态 UNVERIFIED 与 round-023 一致。
> 单测新鲜重跑 **940/0/0/0**（round-023 为 936）；APK sha256 由 `4a78a378…` 变为 **`fdf2d6d9…`**（−760 B）。
> **补充复测（E2E 之后）**：HelpFeedback type1「快捷反馈」**崩溃已修复**（手动 tap 不再 FATAL），
> 但反馈分类网格仍有**残留渲染缺陷**：6 个分类 TextView 全部零宽，dump 不出现、截图空白、
> DPAD/边缘 tap 无法切换分类（引导文案恒为 index 0）；short_feedback_docs 引导文案与双 QR
> 滚动后正常显示。type3「联系客服」PASS；**冷态直启 HelpFeedbackActivity 不再 `Prefs.init` 崩溃**（PASS）；
> WatchLater 直启存活但本轮数据态 `cards=0` 空列表（round-023 为 2 卡），无首卡可 tap。
> 补充明细见 `evidence/phase2c-recheck.md`。
> 本轮未修改任何应用代码、测试或 E2E 工具链，未 `git commit/push`；未改 round-023 既有文件；E2E FAIL 无可掩盖，
> UNVERIFIED 与补充残留缺陷按原始结果保留。

## 1. 构建、测试与部署

| 项 | 值 |
|---|---|
| 网络预检 | `ping -c 1 -W 3 api.bilibili.com` → 1 received, 0% loss（a.w.bilicdn1.com 112.83.140.13，0.258ms，05:36:53 CST）；E2E step_00 `network_reachability` PASS |
| 工具链 selftest | `run_round.py --selftest` → **SELFTEST: 459/459 通过**（exit=0）；`run_round.py --list` → **共 23 步（00–22）**；`pngstat.py --selftest` → **SELFTEST: 12/12 通过**（exit=0） |
| 单测 | `./gradlew :app:processDebugResources :app:cleanTestDebugUnitTest :app:testDebugUnitTest --offline --no-build-cache --rerun-tasks` → **BUILD SUCCESSFUL in 6s**（22 actionable tasks: 22 executed；05:37:39→05:37:46 CST）；**tests=940 failures=0 errors=0 skipped=0**（65 个 XML） |
| 发布构建 | `./gradlew :app:assembleRelease --offline` → **BUILD SUCCESSFUL in 8s**（44 actionable tasks: 15 executed, 1 from cache, 28 up-to-date；05:37:47→05:37:56 CST） |
| APK | `app/build/outputs/apk/release/app-release.apk`，**7,873,695 B**，sha256 **`fdf2d6d97ade5cd97b6647e09362efab3701d5c8e83f32a8a05439584a8e45bc`**；轮内 step_00 `build_clean` PASS，`evidence/app-base.apk` 留档，设备 `base.apk` sha256 与本地一致 |
| 覆盖安装 | `ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556 install -r app/build/outputs/apk/release/app-release.apk` → `Performing Streamed Install / Success`（INSTALL_EXIT=0，05:38:09→05:38:10 CST；未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER） |
| 登录态保留 | `bilitv_auth.xml` 中 `name="uname"` 值为 `lsCoco`：安装前计数 1、安装后计数 1、终态计数 1（仅校验 uname 键与计数，未输出 token/SESSDATA/cookie，见 `evidence/00-pre-install-login.txt` / `00-post-install-login.txt` / `00-final-state.txt`）；`firstInstallTime=2026-12-18 04:02:31` 安装前后不变；`lastUpdateTime` 由 `2026-12-22 21:16:30` 更新为 `2026-12-22 21:38:09`（设备本地时区 UTC） |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25）；`build_clean` PASS；通道 logcat/dropbox/media_metrics/screencap/uiautomator 全部 OK |

构建与单测原始输出摘要见 `evidence/build-and-tests.txt`。

## 2. E2E 执行命令与耗时

```bash
ANDROID_ADB_SERVER_PORT=5041 python3 tools/emulator-e2e/run_round.py \
  --serial emulator-5556 --out docs/e2e/rounds/round-024 \
  --baseline docs/e2e/rounds/round-023/summary.json \
  --known-defects docs/e2e/rounds/round-023/defects.json
```

- 开始：`2026-12-23T05:38:24`（summary `started_at`）；结束：`2026-12-23T05:48:42`；墙钟 **618s**；进程退出码 **0**（`overall=UNVERIFIED`，因 2 步数据态 UNVERIFIED，无 FAIL）。
- 前置：设备 `adb shell id` 为 `uid=0(root)`（无需 `adb root`）；运行前确认无其它 `run_round` 进程；`docs/e2e/rounds/round-024` 在安装与 E2E 启动时均不存在
  （`run_round.py` 对非空 `--out` 拒绝防混轮，安装证据先写于 `/tmp/round024-precheck/` 再恢复至 `evidence/`，时间戳为安装时实测值）。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`asserts/`、`dumps/`、`screenshots/`、`logs/`、`evidence/`。

## 3. 23 步结果

| 步 | 名称 | 判定 | 断言 P/F/U | 耗时 | 备注 |
|---|---|---|---|---|---|
| 00 | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | **PASS** | 11/0/0 | 12s | `network_reachability` PASS；build_clean PASS，sha256=fdf2d6d9… |
| 01 | 首页默认页（推荐） | PASS | 4/0/0 | 10s | 首页 tab 锚点命中 |
| 02 | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 12s | pixel_diff 命中 |
| 03 | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6s | 气泡行（服务端数据驱动）无「历史/收藏」气泡——入口不存在≠入口坏，dump 已留档（与 round-023 一致） |
| 04 | 气泡「个人中心」→MineActivity 个人中心页 | PASS | 11/0/0 | 18s | setting grid 全渲染；activity MineActivity → BACK 回 MainActivity |
| 05 | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 21s | HistoryActivity，rail 命中 |
| 06 | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 32s | 收藏模式选中，计数可见 |
| 07 | 搜索页初始态 | UNVERIFIED | 6/0/1 | 15s | `deep_text:搜索页动态区:猜你想搜` **UNVERIFIED**（动态内容缺失，数据驱动区块不判 FAIL）；其余 6 条断言 PASS，dump 已留档 |
| 08 | 搜索关键词结果 | PASS | 5/0/0 | 26s | 关键词上屏，结果视觉变化 |
| 09 | 分区管理页（只读） | PASS | 4/0/0 | 23s | 分类行命中 |
| 10 | 直播广场页 | PASS | 4/0/0 | 9s | 直启 LiveSquareActivity |
| 11 | 直播广场→直播间播放 | PASS | 4/0/0 | 62s | `playback_screens` / `playback_metrics:直播解码会话` PASS |
| 12 | VOD 播放（首页首卡） | PASS | 5/0/0 | 62s | `playback_screens` / `playback_metrics:VOD解码会话` PASS |
| 13 | 播放器控制条唤出 | PASS | 4/0/0 | 36s | 菜单命中，VOD 形态 |
| 14 | 播放器设置面板 | PASS | 4/0/0 | 41s | 设置面板官方 5 行全命中 |
| 15 | 关于页 | PASS | 5/0/0 | 19s | 经 MineActivity setting grid 关于项进入 AboutActivity；`about_anchors` 全命中 |
| 16 | 用户协议页 | PASS | 5/0/0 | 21s | 经 About 页用户协议进入 LegalTextActivity；`legal_anchors` 全命中 |
| 17 | 首页两段 BACK（go2Top→退出确认弹窗） | PASS | 7/0/0 | 23s | 两段 BACK 全部断言 PASS |
| 18 | 登录页三模式（扫码/手机号/账号密码） | PASS | 8/0/0 | 16s | 直启 LoginActivity，只切模式不登录；三面板全 PASS；末尾 BACK 回首页 |
| 19 | 个人中心 Phase 2 四入口（网络诊断/帮助与反馈/协议&隐私保护/扫码投屏） | **PASS** | 10/0/0 | 47s | 四入口依次进入 NetDiagnosis/HelpFeedback/ScrollableWebView/WebViewActivity 并 BACK 回首页；`no_new_crash` PASS（仅页面进入级，type1 内容未深验） |
| 20 | 通知中心直启页面（code14 仅页面级） | **PASS** | 6/0/0 | 18s | 直启 NotificationCenterActivity，标题+Tab 齐备、列表容器在场、DPAD_RIGHT 切「预约提醒」选中，BACK 回首页 |
| 21 | 设置页四 tab（播放/隐私/高级/分区管理） | **PASS** | **10/0/0** | **37s** | `setting_tabs` 四 tab 齐备；`setting_play_default` 默认播放 pane；`setting_privacy_state` 隐私 pane 终态 list；`setting_advanced_dialog`（alertTitle「关闭个性化内容推荐」+「保持现状」/「关闭」）+ `setting_advanced_keep`；`setting_category_nav` 分区管理 → RegionManageActivity + `setting_category_back` BACK 回 SettingActivity；末尾 BACK 回首页 |
| 22 | **播放实验室页（code6：倍速/4K chip + 脏检查对话框 + 恢复默认）** | **PASS** | **10/0/0** | **35s** | `playerlab_open`「播放实验室」入口达 PlayerLabActivity；`playerlab_rows` 标题+「倍速/4K」+「恢复默认配置」齐备；`playerlab_reset_initial`/`playerlab_toggle`（倍速「开启」chip）/`playerlab_dirty_dialog`（alertTitle「提示」+「确定」/「重新设置」）/`playerlab_dismissed`/`playerlab_reset`/`playerlab_reset_back`（reset 后 BACK 直回 MineActivity）/`activity` 回 MainActivity/`no_new_crash`（2→2）全 PASS |

## 4. 与 Round-023 对比

| 维度 | Round-023 | Round-024 | 变化 |
|---|---|---|---|
| 步骤 | PASS 21 / FAIL 0 / UNVERIFIED 2（23 步） | **PASS 21 / FAIL 0 / UNVERIFIED 2（23 步）** | 一致 |
| 断言 | P140 / F0 / U2（142 条） | **P140 / F0 / U2（142 条）** | 一致 |
| overall / exit_code | UNVERIFIED / 0 | **UNVERIFIED / 0** | 一致 |
| defects.json / NEW_DEFECTS（E2E 23 步） | 0 个 | **0 个** | 一致（补充复测残留缺陷另见 §6） |
| 工具 selftest | run_round 459/459、pngstat 12/12 | **run_round 459/459、pngstat 12/12** | 一致 |
| 单测 | 936/0/0/0 | **940/0/0/0** | **+4** |
| step 00 | PASS（11/0/0，13s） | **PASS（11/0/0，12s）** | build_clean 新 sha256=fdf2d6d9… |
| step 03 / 07 | UNVERIFIED（数据态） | UNVERIFIED（数据态） | 一致 |
| step 19 / 20 / 21 / 22 | PASS（P10 / P6 / P10 / P10） | **PASS（P10 / P6 / P10 / P10）** | 保持 |
| APK | 7,874,455 B / `4a78a378a2b0…` | **7,873,695 B / `fdf2d6d97ade…`** | **−760 B** |
| E2E 耗时 | 612s | **618s** | +6s |
| HelpFeedback type1（补充实测） | 渲染抛 `IllegalArgumentException`，手动点选 **FATAL 崩溃** | **不崩**（手动 tap 无 FATAL）；但分类网格零宽不可见/不可切换（残留） | 崩溃修复 ✓；渲染未达标 |
| 冷态直启 HelpFeedback | `Prefs.init` 崩溃 | **不崩**（COLD 启动成功） | 修复 ✓ |
| HelpFeedback type3（补充实测） | PASS | **PASS** | 保持 |
| WatchLater 直启（补充实测） | 2 卡，`cards=2` | 页面存活，**`cards=0`** 空态（数据态变化） | 数据态变化 |

## 5. 缺陷与 UNVERIFIED 说明

- **E2E 23 步：FAIL 0，NEW_DEFECT 0。** `defects.json` 为空数组，`defects.md` 无 App 缺陷、无工具/环境问题。
  23 条 `no_new_crash` 全部 PASS（dropbox 目标包崩溃 2→2，基线为 round-023 补充实测遗留 2 条）。
- **UNVERIFIED（2 步，数据态，非缺陷）**：
  - step 03：当前气泡行（服务端数据驱动）无「历史/收藏」气泡，`bubble_histfav_entry` UNVERIFIED（「入口不存在≠入口坏」），dump 已留档。
  - step 07：动态区「猜你想搜」全部缺失（数据驱动区块，接口/数据态可能不含），`deep_text:搜索页动态区:猜你想搜` UNVERIFIED；其余 6 条断言 PASS，dump 与截图已留档。
- **补充复测残留缺陷（E2E 之后，1 个）**：HelpFeedback type1 反馈分类网格零宽——
  `renderFeedback` 6 个分类 TextView 布局宽为 0（`dumpsys activity top`：`6,6-6,194` 等），
  uiautomator dump 中 grid 0 子节点、截图空白、DPAD_RIGHT+CENTER 与边缘 tap 均无法切换分类
  （引导文案恒为 index 0）。**崩溃本身已修复**：手动 tap「快捷反馈」前台仍 HelpFeedbackActivity、
  dropbox 2→2，无 `column indices must be positive`。引导文案（short_feedback_docs）与双 QR
  滚动后正常。step 19 只验页面进入级，故未暴露。证据见 `evidence/phase2c-recheck.md` §1/§6。
- 未重试掩盖任何 FAIL/UNVERIFIED；E2E 内置重试/补拍均按工具判据执行，原始产物保留在 `screenshots/`、`dumps/`、`asserts/`。

## 6. 新功能补充复测（E2E 之后，2026-12-23 05:49–05:52 CST）

明细见 `evidence/phase2c-recheck.md`，dumps/截图在 `evidence/phase2c-dumps/`（01–18）。

- **帮助与反馈 — tabs**：正常路径（Main→气泡「个人中心」→Mine→「帮助与反馈」）进入后渲染
  **8 个 tab**：快捷反馈 / 会员问题 / 会员转移 / 登录问题 / 播放问题 / 投屏问题 / 其他问题 / 联系客服。
- **HelpFeedback type1「快捷反馈」— 不崩，残留渲染缺陷**：初始自动选中与手动 tap「快捷反馈」
  均不崩（前台 HelpFeedbackActivity，dropbox 2→2，logcat 无 `render help tabs crashed`）。
  但 6 分类 TextView 全部零宽（见 §5），dump/截图不可见、不可切换；
  滚动后 `help_feedback_doc` 返回 index 0 真实引导文案（原始 HTML 转义文本直显），
  双 QR ImageView「反馈QQ群」`[100,399][325,624]` /「微信公众号」`[385,399][610,624]` 及标题正常。
- **HelpFeedback type3「联系客服」— PASS**：顺序 标题 → QR `[100,319][400,619]` →「扫码反馈问题」
  → `help_kefu_device_info`（设备型号 redroid14_x86_64 / 设备ID XX14EA3F… / MID：- /
  当前版本 0.10.0-beta）→ `help_kefu_feed_link` 客服链接；无崩溃。
- **冷态直启 HelpFeedbackActivity — PASS**：`force-stop` 后 `am start -W`，`LaunchState: COLD`、
  `Status: ok`，前台 HelpFeedbackActivity、8 tabs 渲染，无 `Prefs.init` 崩溃（dropbox 仍 2）。
- **WatchLater 直启 — 页面存活，空列表**：标题「稍后再看」+ grid 在场，logcat
  `page 1 ok: cards=0, total=0, hasMore=false`（round-023 为 2 卡，数据态变化）；
  `state_text`「登录后查看你的稍后再看内容」可见；无首卡，tap 首卡未执行。无崩溃。
- **收尾**：BACK → MainActivity；`uname=lsCoco`；dropbox `data_app_crash` 前后均为 2（无新增）。

## 7. 设备终态

- 2026-12-23 05:52:34 CST（见 `evidence/00-final-state.txt`）：前台 `com.wintersold1er.bilitv/.MainActivity`；`uid=0(root)`。
- `uname_count=1`、`uname_value=lsCoco`；`firstInstallTime=2026-12-18 04:02:31` 不变；`lastUpdateTime=2026-12-22 21:38:09`；versionName=`0.10.0-beta`，versionCode=`10010`；设备 `base.apk` sha256 与本地一致（`fdf2d6d9…`）。
- E2E 全程 23 条 `no_new_crash` 全部 PASS（2→2）；补充复测期间 dropbox 无新增崩溃（2→2）。
- 本轮未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER(26)，未 `adb kill-server`。
