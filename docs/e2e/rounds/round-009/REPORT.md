# Round-009 模拟器全功能 E2E 回归报告

> 结论：**18 步全量执行完成，exit_code=0（`overall=UNVERIFIED`）**。步骤 **PASS 13 / FAIL 0 / UNVERIFIED 5**；
> 断言合计 **P81 / F0 / U6**（共 87 条）；`defects.json` **0 个缺陷**（App 缺陷 0、工具/环境问题 0）。
> 与 Round-008 基线（13 PASS / 1 FAIL / 4 UNVERIFIED，P78/F2/U5，`defects.json` 2 个 NEW_DEFECT，均在 step 17，exit_code=1）相比：
> **step 17 由 FAIL 恢复为 PASS**——两段 BACK 全部断言通过（`back_precondition` / `back_go_top_official` / `exit_dialog` / `pixel_diff:退出弹窗出现`），round-008 的 2 个 NEW_DEFECT 均消失；
> step 11 由 PASS 变为 UNVERIFIED（直播间两帧黑帧但 `11-loading` dump 通道不可用，`playback_metrics` 解码证据仍 PASS，不判 App 黑屏）；
> step 07 动态区「猜你想搜 / 热门搜索」**仍 UNVERIFIED**（与 round-008 相同，两条动态区断言均缺失，未恢复命中）；其余步骤无新增 FAIL。
> 本轮未改动任何应用代码、E2E 脚本或断言；UNVERIFIED 未重试掩盖，原始产物已保留。
> 工具链 selftest 全绿（357/357、12/12）；单测 617/0/0/0；Release 构建成功；保数据安装后登录态保留。

## 1. 构建、测试与部署

| 项 | 值 |
|---|---|
| 工具链 selftest | `run_round.py --selftest` → **SELFTEST: 357/357 通过**（exit=0，2026-12-22 18:36:35→18:36:48 CST）；`pngstat.py --selftest` → **SELFTEST: 12/12 通过**（exit=0，18:36:52→18:36:53 CST） |
| 单测 | `./gradlew :app:processDebugResources :app:testDebugUnitTest --offline` → **BUILD SUCCESSFUL**；首次 18:36:56→18:36:57 为 UP-TO-DATE（XML 18:32:41），追加 `:app:cleanTestDebugUnitTest :app:testDebugUnitTest --offline --no-build-cache` 真实重跑 18:37:06→18:37:10 CST，**tests=617 failures=0 errors=0 skipped=0**（50 个 XML） |
| 发布构建 | `./gradlew :app:assembleRelease` → **BUILD SUCCESSFUL in 38s**（44 actionable tasks: 8 executed, 36 up-to-date），2026-12-22 18:37:14→18:37:53 CST |
| APK | `app/build/outputs/apk/release/app-release.apk`，7,709,582 B，sha256 `945872d68992cad9d3973ab79b568349a811d13821e95ab9780df5f50f9ab8c0`；轮内 step 00 `build_clean` PASS，`evidence/app-base.apk` 留档，设备 `base.apk` sha256 与本地一致 |
| 覆盖安装 | `ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556 install -r app/build/outputs/apk/release/app-release.apk` → `Performing Streamed Install / Success`，2026-12-22 18:38:20 CST（未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER） |
| 登录态保留 | `bilitv_auth.xml` 中 `name="uname"` 值为 `lsCoco`：安装前计数 1、安装后计数 1（仅校验 uname 键与计数，未输出 token/SESSDATA/cookie，见 `evidence/00-pre-install-login.txt` / `00-post-install-login.txt`）；`firstInstallTime=2026-12-18 04:02:31` 安装前后不变；`lastUpdateTime` 由 `2026-12-22 10:15:06` 更新为 `2026-12-22 10:38:20`（设备本地时区 UTC） |
| 版本/设备 | versionName=`0.10.0-beta`，versionCode=`10010`；`emulator-5556`（1280x720 @ 240dpi，设计画布 1024x576 scale=1.25）；`build_clean` PASS（3 dex + 0 so + resources.arsc，关键字 `INSTRUMENT|instrLog|instrument4003|FAULT-INJECT` 无命中） |

构建与单测原始输出摘要见 `evidence/build-and-tests.txt`。

## 2. E2E 执行命令与耗时

```bash
ANDROID_ADB_SERVER_PORT=5041 python3 tools/emulator-e2e/run_round.py \
  --serial emulator-5556 --out docs/e2e/rounds/round-009 \
  --baseline docs/e2e/rounds/round-008/summary.json \
  --known-defects docs/e2e/rounds/round-008/defects.json
```

- 开始：`2026-12-22T18:38:41`；结束：`2026-12-22T18:46:21`；墙钟 **460s**；进程退出码 **0**（`overall=UNVERIFIED`，因 5 个步骤 UNVERIFIED、无 FAIL）。
- 前置：设备 `adb devices` 为 `device`，`adb shell id` 为 `uid=0(root)`（无需 `adb root`）；运行前确认无其它 `run_round` 进程（`/tmp/emulator-e2e-emulator-5556.lock` 内 pid 3562355 已不存在，属残留锁文件）。
- `--out` 说明：`run_round.py` 拒绝已存在且非空的 `--out` 目录（防混轮）。本轮安装前后证据先暂存 `/tmp/round009-evidence/`，E2E 完成后再并回 `docs/e2e/rounds/round-009/evidence/`，内容未改动。
- 通道状态：`logcat/dropbox/media_metrics/screencap/uiautomator` 全部 **OK**（step 00）；全程 dropbox 目标包崩溃计数 0→0（`no_new_crash` 全部 PASS）。
- 产物：`summary.json`、`summary.tsv`、`run.log`、`results.jsonl`、`defects.json`、`defects.md`、`asserts/`、`dumps/`、`screenshots/`、`logs/`、`evidence/`。

## 3. 18 步结果

| 步 | 名称 | 判定 | 断言 P/F/U | 耗时 | 备注 |
|---|---|---|---|---|---|
| 00 | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | PASS | 11/0/0 | 12s | build_clean PASS，sha256=945872d6… |
| 01 | 首页默认页（推荐） | PASS | 4/0/0 | 10s | 首页 tab 锚点命中 |
| 02 | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 12s | pixel_diff=75.807 |
| 03 | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6s | 气泡行（服务端数据驱动）无「历史/收藏」气泡——入口不存在≠入口坏，dump 已留档 |
| 04 | 气泡「个人中心」→我的覆盖页 | PASS | 6/0/0 | 22s | 顶部 VIP 卡 / 底部会员影视榜命中 |
| 05 | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 21s | HistoryActivity，rail 命中 |
| 06 | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 32s | 收藏模式选中，计数可见 |
| 07 | 搜索页初始态 | UNVERIFIED | 5/0/2 | 13s | **动态区「猜你想搜」「热门搜索」仍全部缺失**（数据驱动区块），静态区 / 软键盘区域 PASS；dump `dumps/07-search.xml`、截图 `screenshots/07-search-page.png` 已留档 |
| 08 | 搜索关键词结果 | PASS | 5/0/0 | 26s | keyword 'mv' 上屏，结果视觉变化 pixel_diff=23.073 |
| 09 | 分区管理页（只读） | PASS | 4/0/0 | 23s | 分类行 9 个 |
| 10 | 直播广场页 | PASS | 4/0/0 | 22s | 「全部推荐」命中 |
| 11 | 直播广场→直播间播放 | UNVERIFIED | 3/0/1 | 90s | 两帧近黑（mean≈0.33，near-pure-black）但 `11-loading` dump 两次尝试失败、加载态不可证 → 不判 App 黑屏；`playback_metrics:直播解码会话` PASS（新增 22 条，解码类 2 / 播放会话类 19）。与 round-008（重试后恢复 PASS）不同，本轮未恢复 |
| 12 | VOD 播放（首页首卡） | PASS | 5/0/0 | 61s | 播放画面非黑（mean≈148），VOD 形态菜单，解码证据 20 条 |
| 13 | 播放器控制条唤出 | PASS | 4/0/0 | 34s | 菜单命中，清晰度 label='720P 高清' |
| 14 | 播放器设置面板 | PASS | 4/0/0 | 40s | 设置面板官方 5 行全命中 |
| 15 | 关于页 | UNVERIFIED | 1/0/1 | 0s | 官方 VIP 中心页无「关于我们」入口，AboutActivity 无官方 UI 导航路径（与 round-008 相同） |
| 16 | 用户协议页 | UNVERIFIED | 1/0/1 | 0s | 官方 VIP 中心页无「用户协议」入口，LegalTextActivity 无官方 UI 导航路径（与 round-008 相同） |
| 17 | 首页两段 BACK（go2Top→退出确认弹窗） | **PASS** | 7/0/0 | 23s | **修复验证通过**：`back_precondition`（起始焦点 row_card_root）PASS → 第 1 次 BACK `back_go_top_official` PASS（无弹窗 + 焦点落顶栏 tab_item）→ 第 2 次 BACK 退出弹窗 `exit_dialog` PASS（双 id 判据 + 取消/确定文案），`pixel_diff:退出弹窗出现` MEANDIFF=38.652 ≥ 2.0 |

## 4. 与 Round-008 对比

| 维度 | Round-008 | Round-009 | 变化 |
|---|---|---|---|
| 步骤 | PASS 13 / FAIL 1 / UNVERIFIED 4 | PASS 13 / FAIL 0 / UNVERIFIED 5 | step 17 FAIL→PASS；step 11 PASS→UNVERIFIED |
| 断言 | P78 / F2 / U5 | P81 / F0 / U6 | F 2→0；U 5→6（step 11 +1） |
| overall / exit_code | FAIL / 1 | UNVERIFIED / 0 | 改善 |
| defects.json | 2 个 NEW_DEFECT（step 17 `pixel_diff:退出弹窗出现`、`exit_dialog`） | 0 个缺陷 | **step 17 修复验证通过** |
| step 07 动态区 | 「猜你想搜」「热门搜索」UNVERIFIED | 仍 UNVERIFIED | **未恢复命中**，如实保留；静态区与软键盘区域 PASS |
| step 17 两段 BACK | 单 BACK 断言 FAIL（MEANDIFF=1.097 < 2.0，dump 未见弹窗） | 两段 BACK 全部 PASS | 内容区起点 → go2Top 落顶栏 → 第二 BACK 出退出弹窗，完整链路验证 |
| 单测 | 608/0/0/0 | 617/0/0/0 | +9 用例，全过 |
| 工具链 selftest | 344/344、12/12 | 357/357、12/12 | +13 用例，全过 |

## 5. 缺陷与 UNVERIFIED 说明

- **FAIL：0**。无新增 FAIL；round-008 的 2 个 step 17 NEW_DEFECT 在本轮均未复现，`defects.json` / `defects.md` 为空（App 缺陷 0、工具/环境问题 0）。
- **UNVERIFIED：5 步 / 6 条断言**，均未重试掩盖：
  - step 03：服务端数据驱动气泡行无「历史/收藏」气泡（入口不存在≠入口坏）。
  - step 07：动态区「猜你想搜」「热门搜索」数据缺失——与 round-008 相同；SearchActivity JsonNull 修复后静态区正常，但动态区块仍未命中，需服务端数据态或后续轮次复核。
  - step 11：直播间黑帧 + dump 通道不可用，加载态不可证；解码 metrics 证据 PASS，属通道限制而非 App 崩溃判定。
  - step 15 / 16：官方 VIP 中心页无对应入口，AboutActivity / LegalTextActivity 当前无官方 UI 导航路径，未执行页面断言。

## 6. 设备终态

- E2E 收尾前台：`com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity`（run.log 收尾行）。
- 轮后复查：`mCurrentFocus` / `topResumedActivity` 均为 `MainActivity`；`uname_count=1`、`uname_value=lsCoco` 仍在。
- dropbox：全程 `no_new_crash` 全部 PASS（0→0）；轮内 `evidence/00-dropbox-list.txt` 为轮次基线快照，未见本轮新增目标包崩溃。
- 未卸载、未 `pm clear`、未清数据、未点退出登录、未发 KEYCODE_POWER(26)；全程 `ANDROID_ADB_SERVER_PORT=5041`，未执行 `adb kill-server`。

## 7. 证据清单

- `evidence/build-and-tests.txt`：自测 / 单测 / Release 构建 / 安装原始输出摘要与计数。
- `evidence/00-pre-install-login.txt`、`evidence/00-post-install-login.txt`：安装前后 version / firstInstallTime / lastUpdateTime、本地与设备 base.apk sha256、uname 键与计数（无凭据）。
- `evidence/00-apk-info.txt`、`evidence/00-dropbox-list.txt`、`evidence/00-health.log`、`evidence/00-logcat-probe.txt`、`evidence/00-screen-probe.png`：step 00 通道基线。
- `evidence/11-metrics*.txt`、`evidence/12-metrics*.txt`、`evidence/11-live-slice.log`、`evidence/12-player-slice.log`、`evidence/app-base.apk`：播放证据与构建洁净留档。
- `summary.json` / `summary.tsv`：18 步与断言全量统计；`defects.json` / `defects.md`：0 缺陷。
- `dumps/`、`screenshots/`、`asserts/`、`logs/`、`run.log`、`results.jsonl`：逐步原始产物（含 step 07 `dumps/07-search.xml`、step 11 黑帧截图与 step 17 `dumps/17-after-go2top.xml` / `dumps/17-dialog.xml`）。

## 8. 补充诊断（事后，原始数据未改动）

step 07 动态区 UNVERIFIED 的根因已由 Lead 手动实测定位：**工具断言文案过时
（断言服务端「热门搜索」，App 按官方 `title_hot_search` 显示「大家都在搜」）
+ 进入搜索页固定 sleep 后单次 dump 落空（`HomeFetchGate` 串行门时序）**，
非 App 缺陷；App 的 `rec_words` JsonNull 修复已生效（`hot_guess.list` 为空
时「猜你想搜」隐藏属数据态）。详见 [`DIAGNOSIS-step07.md`](DIAGNOSIS-step07.md)。
工具已修复（`step_07` 改断言「大家都在搜」+ `07-search-wait` 有界轮询，
`--selftest` 379/379），待 round-010 用新工具全量复跑验证。
