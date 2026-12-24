# Round-035 模拟器全功能 E2E 回归报告（26 步：907 clip 实现后回归 + 907 补充实测）

> 结论：**26 步全量执行完成，exit_code=0（`overall=UNVERIFIED`，仅 2 步数据态 UNVERIFIED）**。步骤 **PASS 24 / FAIL 0 / UNVERIFIED 2**；
> 断言合计 **P162 / F0 / U2**（共 164 条）；E2E `defects.json` **0 个缺陷**（App 缺陷 0、工具/环境问题 0，`NEW_DEFECT` 0）。
> step 03/07 数据态 UNVERIFIED 与 round-034 一致；**step 19–25 全部保持 PASS**（step25 `mine-cookie-data` P12/F0/U0，25s）。
> 单测 **983/0/0/0**（round-034 为 949，+34 为 907 clip 实现新增用例：`ClipSkipLogicTest` / `TvPlayUrlClipParamsTest` 等）；
> APK sha256 **`948cfaa8c6b8b79b69…`**，7,885,157 B，设备安装件与本地一致。
> **907 补充实测**：PGC `ep 276902` 直达播放正常，预警 toast「即将跳过片头，可在播放设置中取消」实证 clip 已落地；
> 「更多」907 行展示与 seek 跳片头结束未捕获（HUD 3s 自动隐藏 vs uiautomator dump ~5s 竞态，导航达上限后如实记 UNVERIFIED）；
> UGC 对照播放正常，clip fetch 按代码门控未发出、探针证 UGC `data.clip` 恒 null。详见 `evidence/clip-907-supplement.md`。
> 本轮未修改任何应用代码、测试或 E2E 工具链，未 `git commit/push`；E2E 已完整时未删目录重跑（见 §2 处置）；
> UNVERIFIED 按原始结果保留，未重试掩盖。

## 1. 构建、测试与部署

| 项 | 值 |
|---|---|
| 网络预检 | `ping -c 1 -W 3 api.bilibili.com` → 1 received, 0% loss（复核时 103.151.151.133，0.287ms）；E2E step_00 通道 logcat/dropbox/media_metrics/screencap/uiautomator 全部 OK |
| 单测 | `./gradlew :app:processDebugResources :app:cleanTestDebugUnitTest :app:testDebugUnitTest --offline` → **BUILD SUCCESSFUL**，**tests=983 failures=0 errors=0 skipped=0**（67 个 XML）；`--no-build-cache` 新鲜复核（worker-e2e35c，11:03 CST）`testDebugUnitTest` 实际执行（2 executed，非 FROM-CACHE），计数一致。原始输出见 `evidence/build-and-tests.txt` |
| 发布构建 | `./gradlew :app:assembleRelease` → **BUILD SUCCESSFUL**（43–44 actionable tasks，产物 up-to-date 复用）；APK `app/build/outputs/apk/release/app-release.apk` **7,885,157 B**，sha256 **`948cfaa8c6b8b79b69344da1f73f037b888a52916ff900796456315de0d2e26b`** |
| 覆盖安装 | `ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556 install -r app/build/outputs/apk/release/app-release.apk` → `Performing Streamed Install / Success`（`evidence/00-install.log`；未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER） |
| 登录态保留 | `bilitv_auth.xml` 中 `name="uname"` 值为 `lsCoco`：安装前计数 1、安装后计数 1、E2E 后终态计数 1（仅校验 uname 键与计数，未输出 token/SESSDATA/cookie，见 `evidence/00-pre-install-login.txt` / `00-post-install-login.txt` / `00-final-state.txt`）；`firstInstallTime=2026-12-18 04:02:31` 安装前后不变；`lastUpdateTime` 更新为 `2026-12-24 02:30:45`（设备本地时区 UTC） |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25，Android 14 / SDK 34）；step_00 `build_clean` PASS，设备 `base.apk` sha256 与本地一致；dropbox 基线 N=3 |
| 工具 selftest | 本轮 `evidence/` 未留 `run_round.py --selftest` / `pngstat.py --selftest` 输出（如实记缺口）；E2E 26 步由既有工具链完整执行并产出全部断言，通道全部 OK |

## 2. E2E 执行命令与处置

```bash
ANDROID_ADB_SERVER_PORT=5041 python3 tools/emulator-e2e/run_round.py \
  --serial emulator-5556 --out docs/e2e/rounds/round-035 \
  --baseline docs/e2e/rounds/round-034/summary.json \
  --known-defects docs/e2e/rounds/round-034/defects.json
```

- **处置（worker-e2e35c 核查）**：接手时 `docs/e2e/rounds/round-035/` 已存在且完整——`summary.tsv`（27 行含表头）、`summary.json`（`started_at=2026-12-24T10:30:52`、`finished_at=2026-12-24T10:42:12`、`overall=UNVERIFIED`、`exit_code=0`）、`defects.json`（`defects: []`）、`run.log` 尾部为「汇总：…summary.json / summary.tsv / defects.json / defects.md」收尾行，`results.jsonl` 26 行、`dumps/` 130 个、`screenshots/` 44 张；无 `run_round` 残留进程。按指令「缺什么补什么；若 E2E 未完整才删目录重跑」——**E2E 已完整，未删除、未重跑**；只补缺失的 `REPORT.md` 与 907 补充证据，并新鲜复核单测/assembleRelease（§1）。
- 墙钟 **680s**（10:30:52→10:42:12）；进程退出码 **0**（因 2 步数据态 UNVERIFIED，无 FAIL）。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`asserts/`、`dumps/`、`screenshots/`、`logs/`、`evidence/`。

## 3. 26 步结果

| 步 | 名称 | 判定 | 断言 P/F/U | 耗时 | 备注 |
|---|---|---|---|---|---|
| 00 | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | **PASS** | 11/0/0 | 13s | 通道全部 OK；build_clean PASS（sha256=948cfaa8…）；dropbox 基线 N=3 |
| 01 | 首页默认页（推荐） | PASS | 4/0/0 | 11s | 首页 tab 锚点命中 |
| 02 | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 12s | pixel_diff 命中 |
| 03 | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6s | 气泡行（服务端数据驱动）无「历史/收藏」气泡——入口不存在≠入口坏，dump 已留档（与 round-034 一致） |
| 04 | 气泡「个人中心」→MineActivity 个人中心页 | PASS | 11/0/0 | 18s | Cookie 态 Mine 新布局下 setting grid 全渲染 |
| 05 | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 21s | HistoryActivity，rail 命中 |
| 06 | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 32s | 收藏模式选中，计数可见 |
| 07 | 搜索页初始态 | UNVERIFIED | 6/0/1 | 15s | `deep_text:搜索页动态区:猜你想搜` **UNVERIFIED**（动态内容缺失，数据驱动区块不判 FAIL）；其余 6 条 PASS，「大家都在搜」命中 |
| 08 | 搜索关键词结果 | PASS | 5/0/0 | 26s | 关键词上屏，结果视觉变化 |
| 09 | 分区管理页（只读） | PASS | 4/0/0 | 23s | 分类行命中 |
| 10 | 直播广场页 | PASS | 4/0/0 | 9s | 直启 LiveSquareActivity |
| 11 | 直播广场→直播间播放 | PASS | 4/0/0 | 62s | `playback_screens` / `playback_metrics:直播解码会话` PASS |
| 12 | VOD 播放（首页首卡） | PASS | 5/0/0 | 61s | `playback_screens` / `playback_metrics:VOD解码会话` PASS |
| 13 | 播放器控制条唤出 | PASS | 4/0/0 | 35s | 菜单命中，VOD 形态 |
| 14 | 播放器设置面板 | PASS | 4/0/0 | 42s | 设置面板官方 5 行全命中 |
| 15 | 关于页 | PASS | 5/0/0 | 19s | 经 MineActivity setting grid 关于项进入 AboutActivity |
| 16 | 用户协议页 | PASS | 5/0/0 | 21s | 经 About 页用户协议进入 LegalTextActivity |
| 17 | 首页两段 BACK（go2Top→退出确认弹窗） | PASS | 7/0/0 | 23s | 两段 BACK 全部断言 PASS |
| 18 | 登录页三模式（扫码/手机号/账号密码） | PASS | 8/0/0 | 16s | 直启 LoginActivity，只切模式不登录；三面板全 PASS |
| 19 | 个人中心 Phase 2 四入口（网络诊断/帮助与反馈/协议&隐私保护/扫码投屏） | **PASS** | 10/0/0 | 45s | 四入口依次进入并 BACK 回首页；`no_new_crash` PASS |
| 20 | 通知中心直启页面（code14 仅页面级） | **PASS** | 6/0/0 | 18s | 直启 NotificationCenterActivity，标题+Tab 齐备、DPAD_RIGHT 切「预约提醒」选中 |
| 21 | 设置页四 tab（播放/隐私/高级/分区管理） | **PASS** | **10/0/0** | **37s** | 四 tab 齐备；播放/隐私/高级对话框/分区管理导航全 PASS |
| 22 | **播放实验室页（code6：倍速/4K chip + 脏检查对话框 + 恢复默认）** | **PASS** | **10/0/0** | **35s** | 全部断言 PASS |
| 23 | **稍后再看页直启（WatchLaterActivity：标题 + 列表/空/错误终态）** | **PASS** | **4/0/0** | **6s** | 终态 kind=list：`card_root` + `tv_title` 在场；BACK ≤3s 回首页 |
| 24 | **帮助与反馈 type1 快捷反馈 6 分类 + type3 联系客服面板** | **PASS** | **6/0/0** | **31s** | 6 分类全在场、切分类 doc 变化；type3「扫码反馈问题」+ `help_kefu_qr` + 设备信息齐备 |
| 25 | **Mine Cookie 登录态数据（info_bar/vip_bar/收藏容器→FavActivity/稍后再看容器→WatchLaterActivity）** | **PASS** | **12/0/0** | **25s** | `tv_uid='UID 9261535'`；vip_bar 屏内且 `vip_buy_btn='立即开通'`；收藏容器 bounds=(128, 366, 448, 551) → FavActivity（`tv_page_title=历史/收藏` + `tv_folder_title='默认收藏夹'`），BACK ≤3s 回 Mine；稍后再看容器 bounds=(471, 366, 791, 551) → WatchLaterActivity 终态 kind=list；升级提示 `tv_prompt='已是最新版本'` |

## 4. 与 Round-034 对比

| 维度 | Round-034 | Round-035 | 变化 |
|---|---|---|---|
| 步骤 | PASS 24 / FAIL 0 / UNVERIFIED 2（26 步） | **PASS 24 / FAIL 0 / UNVERIFIED 2（26 步）** | 一致 |
| 断言 | P162 / F0 / U2（164 条） | **P162 / F0 / U2（164 条）** | 一致 |
| overall / exit_code | UNVERIFIED / 0 | **UNVERIFIED / 0** | 一致 |
| defects.json / NEW_DEFECTS | 0 个 | **0 个** | 一致 |
| 单测 | 949/0/0/0 | **983/0/0/0** | **+34（907 clip 实现新增用例）** |
| APK | 7,875,329 B / `1ca0e3b5557f519c…` | **7,885,157 B / `948cfaa8c6b8b79b…`** | 不同（907 代码变更，非构建不确定性） |
| E2E 耗时 | 693s | **680s** | -13s（自然波动） |
| dropbox data_app_crash | 3 | **3** | 基线不变；26 条 `no_new_crash` 全部 PASS（3→3） |
| 登录态 | uname=lsCoco 计数 1，firstInstallTime 不变 | **uname=lsCoco 计数 1，firstInstallTime 不变** | 保持 |

## 5. 缺陷与 UNVERIFIED 说明

- **E2E 26 步：FAIL 0，NEW_DEFECT 0。** `defects.json` 为空数组（`defects: []`），`defects.md` 无 App 缺陷、无工具/环境问题。
  26 条 `no_new_crash` 全部 PASS（dropbox 3→3）。
- **UNVERIFIED（2 步，数据态，非缺陷）**：
  - step 03：当前气泡行（服务端数据驱动）无「历史/收藏」气泡，`bubble_histfav_entry` UNVERIFIED（「入口不存在≠入口坏」），dump 已留档。
  - step 07：动态区「猜你想搜」缺失（数据驱动区块，接口/数据态可能不含），`deep_text:搜索页动态区:猜你想搜` UNVERIFIED；其余 6 条断言 PASS，「大家都在搜」命中，dump 与截图已留档。
- 未重试掩盖任何 FAIL/UNVERIFIED；E2E 内置重试/补拍均按工具判据执行，原始产物保留在 `screenshots/`、`dumps/`、`asserts/`。

## 6. 907 补充实测摘要

详见 `evidence/clip-907-supplement.md`（PGC 决定性一轮 fresh11 + UGC 对照 ugc1，及 fresh2–fresh10 原始证据）：

- **PGC ep 276902 / season 28000**：COLD 直达、READY、duration=1415330ms、episodes count=11；
  `tv_player_hint` 两次捕获「即将跳过片头，可在播放设置中取消」（`fresh11-poll-3.xml` 01:43、`fresh11-poll-5.xml`）——
  预警 toast 仅在 clip 落地且进入 `[start-5, start)` 预警窗时弹出，证 `x/tv/playurl` clip 已生效；
  全量 logcat 无 `tv clip missing` / `tv clip fetch failed` 行。
- **UNVERIFIED（不掩盖）**：「更多」二级面板 907 行展示与 seek 跳到片头结束（`end*1000`）+ done toast 未捕获——
  菜单 HUD 3s 自动隐藏 vs uiautomator dump ~5s 竞态，fresh5–fresh11 共 7 轮设置面板 dump 均为空/极小；
  seek 轮次播放头未进入 ≥549s 区间。按 Lead 上限停止长导航。
- **UGC 对照 `BV1wUUDzpEqh`**：preview 叠层按 OK 后 READY、duration=1665340ms、播放正常；
  clip fetch 在请求时刻 `resolvedAid` 未就绪门控下未发出（UGC 无 PGC 回填路径），探针证 UGC `data.clip` 恒 null，
  907 门控恒为 false；「更多」行展示单次尝试未捕获菜单，按上限停止。

## 7. 设备终态

- E2E 终态（`evidence/00-final-state.txt`，2026-12-24 10:42:23 CST）：前台 `com.wintersold1er.bilitv/.MainActivity`；`uid=0(root)`；
  `uname_count=1`、`uname_value=lsCoco`；`firstInstallTime=2026-12-18 04:02:31` 不变；`lastUpdateTime=2026-12-24 02:30:45`；
  versionName=`0.10.0-beta`，versionCode=`10010`；设备 `base.apk` sha256 与本地一致（`948cfaa8c6b8b79b…`）。
- dropbox 终态复查仍为 3 条（2026-12-22 21:29:48 / 21:30:09 / 23:25:36，与基线相同），无新增崩溃。
- 907 补充后设备停留在 PlayerActivity（UGC 播放态）；本轮未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER，未 `adb kill-server`。
