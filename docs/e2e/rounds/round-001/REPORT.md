# Round-001 模拟器全功能 E2E 巡检报告

> 结论：**overall = FAIL（exit_code = 1）**。18 步全部跑完：PASS 15 / FAIL 1 / UNVERIFIED 2；
> 断言合计 **P86 / F1 / U3**。唯一新增缺陷 **EMU-08-pixel-diff-**（step08 搜索接口，App 缺陷，
> 根因已独立诊断确认为登录后 Cookie 缺 `buvid3` 触发 B 站概率性风控 412），修复计划见 §6。
> 本报告全部数字逐项对照磁盘产物（summary.json / run.log / defects.json / 各步 asserts/logs）核对。

## 1. 轮次元信息

| 项 | 值 | 来源 |
|---|---|---|
| 轮次 | round-001（正式轮，第 1 轮） | summary.json |
| 日期 | 2026-12-17（started 19:59:53 → finished 20:07:40，历时约 7 分 47 秒；18 步累计 453s） | summary.json |
| 设备 | `emulator-5556`（redroid13_x86_64，Android 13 / SDK 33，1280x720 @ 240dpi，设计画布 1024x576，scale=1.25，adb root） | summary.json / BASELINE.md |
| 设备锁 | `/tmp/emulator-e2e-emulator-5556.lock`（独占持有，全程未触碰 emulator-5554） | run.log 首行 |
| 包名 | `com.wintersold1er.bilitv` | summary.json |
| APK | `app/build/outputs/apk/release/app-release.apk`，sha256 `87daec90f5a79d80cc926aafaab559bb83ce59146397a2230debf817c9e6c624`，7,682,637 B | evidence/00-apk-info.txt、00-apk-install.txt |
| 版本 | versionName=0.10.0-beta，versionCode=10010（安装后复核一致） | evidence/00-apk-install.txt |
| 签名 | BiliTV 发布签名，V2 证书 SHA-256 `639e4d9da66f7bef6d39dd5fc40d7df25c94af20e7f178d980d441e2d188eb5c`（DN: CN=BiliTV, OU=Dev, O=BiliTV），与设备已装 APK 一致 | evidence/00-health.log |
| 工具链 | `tools/emulator-e2e/`（run_round.py + pngstat.py + README.md + BASELINE.md）；自测复核：`pngstat --selftest` 12/12、`run_round --selftest` 207/207（本报告落盘时重跑通过）；多轮 adversarial review 后 reviewer-6 定向复核 APPROVE | 工具链目录 |

**运行命令**：

```bash
python3 tools/emulator-e2e/run_round.py --serial emulator-5556 \
  --out docs/e2e/rounds/round-001 \
  --apk app/build/outputs/apk/release/app-release.apk
```

**清场与前置**：开轮前获取设备独占锁；step00 冷启动（force-stop + `am start -W` 稳定到前台
MainActivity）+ 体检 + 构建洁净扫描 + 五通道基线（logcat/dropbox/media.metrics/screencap/
uiautomator 全 OK）+ 崩溃基线（dropbox 目标包条目 N=0）+ 网络可达（api.bilibili.com ping 0 丢包）。
设备数据迁移自旧 debug 包，原 `uname=lsCoco` 登录态完整保留（uid 10093）。

**构建洁净**：APK 解压扫描 3 dex + 0 so + resources.arsc，关键字
`INSTRUMENT|instrLog|instrument4003|FAULT-INJECT` 无命中（evidence/00-apk-info.txt：
`scan=CLEAN … 成功读取 4 个目标`）；无 *Test 类混入。

**单元测试**（`./gradlew test --rerun-tasks`，日志 `/tmp/emulator-e2e-build2/`，不入库）：
debug / release 双变体各 **32 测试类 / 375 用例 / 0 failures / 0 errors / 0 skipped**
（本报告落盘时对 `app/build/test-results/*/TEST-*.xml` 逐文件重汇总核实）。

## 2. 18 步结果表

| 步 | slug | 步骤名 | verdict | P/F/U | 耗时(s) | 截图 |
|---|---|---|---|---|---|---|
| 00 | setup | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | PASS | 11/0/0 | 14 | — |
| 01 | home-default | 首页默认页（推荐） | PASS | 4/0/0 | 10 | 01-home-default.png |
| 02 | home-tab-walk | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 12 | 02-home-tab-walk.png |
| 03 | bubble-histfav-entry | 气泡行「历史/收藏」入口 | UNVERIFIED | 1/0/1 | 6 | — |
| 04 | bubble-mine-overlay | 气泡「个人中心」→我的覆盖页 | PASS | 6/0/0 | 21 | 04-bubble-mine-overlay.png |
| 05 | histfav-page | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 21 | 05-histfav-page.png |
| 06 | fav-page | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 31 | 06-fav-page.png |
| 07 | search-page | 搜索页初始态 | PASS | 7/0/0 | 13 | 07-search-page.png |
| 08 | search-query | 搜索关键词结果 | **FAIL** | 4/1/0 | 27 | 08-search-query.png |
| 09 | region-manage | 分区管理页（只读） | PASS | 4/0/0 | 23 | 09-region-manage.png |
| 10 | live-square | 直播广场页 | PASS | 4/0/0 | 16 | 10-live-square.png |
| 11 | live-room | 直播广场→直播间播放 | PASS | 4/0/0 | 61 | 11-live-room.png |
| 12 | player-vod | VOD 播放（首页首卡） | PASS | 5/0/0 | 66 | 12-menu-probe-shot.png |
| 13 | player-menu | 播放器控制条唤出 | UNVERIFIED | 2/0/2 | 38 | —（过程截图见 §5.2） |
| 14 | player-settings-panel | 播放器设置面板 | PASS | 4/0/0 | 31 | 14-player-settings-panel.png |
| 15 | about-page | 关于页 | PASS | 5/0/0 | 23 | 15-about-page.png |
| 16 | legal-agreement | 用户协议页 | PASS | 4/0/0 | 25 | 16-legal-agreement.png |
| 17 | exit-dialog | 首页 BACK 退出确认弹窗 | PASS | 5/0/0 | 15 | 17-exit-dialog.png |

截图均位于 `screenshots/`（26 张，含各步过程/对照帧）；逐步断言明细见 `asserts/<NN>-<slug>.asserts.tsv`。

## 3. 汇总

| 指标 | 值 |
|---|---|
| 步骤 verdict | **PASS 15 / FAIL 1 / UNVERIFIED 2**（共 18） |
| 断言合计 | **PASS 86 / FAIL 1 / UNVERIFIED 3**（共 90） |
| overall / exit_code | **FAIL / 1** |
| 新增缺陷 | 1（EMU-08-pixel-diff-，category=app）；工具/环境缺陷 0 |
| 崩溃 | dropbox 目标包新增崩溃 0（基线 0 → 终态 0，每步 no_new_crash 全 PASS） |
| 收尾状态 | 前台回到 `MainActivity`；登录态完好（uname=lsCoco 巡检后复核仍在） |

## 4. 缺陷详情：EMU-08-pixel-diff-（NEW）

- **位置**：step08 search-query（`SearchActivity`），断言 `pixel_diff:搜索结果视觉变化`
- **现象**：输入关键词 `mv` 提交后，结果区显示「加载失败，按确定重试」；
  前后帧 pixel_diff `meandiff=0.874 < 1.5`（maxdiff=217，changedfrac=0.0099——仅结果区变化，页面框架正常）
- **severity / category**：medium / **app**
- **证据**：`screenshots/08-search-before.png`、`screenshots/08-search-query.png`、
  `dumps/08-{home,input,exitdlg}.xml`、`asserts/08-search-query.asserts.tsv`、`logs/08-search-query.log`

### 4.1 根因（独立诊断已确认，诊断报告 `/tmp/search-diag/report.md`，置信度：高）

**触发源（App 缺陷）× 触发条件（B 站风控）的复合根因**：

1. `AuthSession.getCookieHeader()`（AuthSession.java:171-184）拼接登录 Cookie 时从
   `bilitv_auth.xml` 读 `buvid3` 键，**但该 xml 从未写入过此键**（设备侧键名实证：仅
   bili_jct / dede_user_id / face / raw_cookie / sessdata / sid / uname / vip_*）；
   `buvid3` 实际存于 `bilitv_prefs.xml`（`Prefs.buvid3()`）→ **登录态请求的 Cookie 必然缺 buvid3**。
2. B 站 `/x/web-interface/search/type` 对「登录态但缺 buvid3」的请求做**概率性风控**
   （HTTP 412 / `{"code":-412,"message":"request was banned"}`）。
3. 对照实验（同网络路径 curl，凭据仅内存内使用）：**无 buvid3 9/15 ≈ 60% 被封；带 buvid3 0/11 全部 200 code=0**；
   WBI 签名非必需（带与不带均 code=0）；独立复现 + 设备 logcat（GET 后零错误行）双重印证。
4. 历史真机时期「间歇失败」即同一机制（无 buvid3 时封禁为概率性）；`SearchActivity` onError
   （:1143-1152）丢弃 reason 且不打日志，故 logcat 无痕迹——失败提示 UI 本身行为正确。

### 4.2 影响

登录态下搜索约 60%/次触发 412（未登录搜索不受影响）；用户可见「加载失败，按确定重试」；
不崩溃、不影响其它接口（square/suggest 等风控宽松路径正常）。

### 4.3 修复计划（Round 2 前完成）

1. **主修复**：`AuthSession.getCookieHeader()` 在 auth prefs 无 `buvid3` 时回退 `Prefs.buvid3()` 拼入；
   登录态全部接口（search/playurl/…）随之带上 buvid3（实测 0/11 封禁）。
2. **可观测性**：`SearchActivity` onError 补日志（`Log.w` 输出 reason），避免 412/风控再次静默。
3. Round 2 修复后以 `--known-defects defects.json` 对比回归，确认 EMU-08 消失且无新增缺陷。

## 5. 非缺陷 UNVERIFIED 说明（2 步）

### 5.1 step03 bubble-histfav-entry —— 服务端数据态，入口不存在 ≠ 缺陷

当前账号（lsCoco）的气泡行为服务端数据驱动，未下发「历史/收藏」气泡（`dumps/03-bubbles.xml` 留档）。
入口不存在属数据态而非入口损坏，如实记 UNVERIFIED，不计缺陷。

### 5.2 step13 player-menu —— 工具链时序限制，非 App 缺陷

- 过程截图 `screenshots/13-menu-r3-shot.png`（及 r1/r2）实测：菜单在屏，含
  点赞/投币/收藏/三连/视频简介/分享/设置/倍速(1.25x) 等菜单项；
- 但 `uiautomator dump` 单次耗时约 4s > 菜单 3s 自动隐藏时长 → 3 轮重试的 dump
  （`dumps/13-menu{,-r2,-r3}.xml`）均未含菜单 rid（见 `logs/13-player-menu.log`）；
- step14 设置面板 PASS 佐证「控制条→菜单→设置」路径真实可达；
- 结论：App 功能正常，dump 未命中属**工具链时序限制**，Round 2 修工具链（dump 前禁自动隐藏/截图先行判据）。

## 6. 登录态与红线遵守情况

- **登录态**：全程未退出登录；巡检后 `uname=lsCoco` 复核仍在，`bilitv_auth.xml` 未被本轮写入破坏。
- **红线核查**（对照 `logs/*.log` 全部按键序列）：
  - 未发送任何 POWER(26) 键；
  - 未在弹窗上按过确定（DPAD_CENTER 5 次 / ENTER 1 次全部为导航用途：06 收藏模式切换、
    09 分区 tab 选择、12/13/14 进入播放与菜单导航、08 搜索提交；04 步无任何确认键）；
  - step09 分区管理全程只读（仅方向导航 + 截图 + dump，无编辑操作）；
  - 所有命令显式 `adb -s emulator-5556`，未触碰 emulator-5554；
  - 每步收尾以 BACK 回退，终态前台 MainActivity。
- **脱敏**：本轮全部文本/XML/log/md/json 产物经提交前扫描，无任何凭据明文
  （SESSDATA/bili_jct/DedeUserID/raw_cookie 等仅出现键名与「不得泄露明文」的规则性表述；
  长串仅为 APK sha256 与 B 站 CDN 播放 URL 签名参数，非凭据）。

## 7. 证据清单

目录 `docs/e2e/rounds/round-001/`，共 **139 个文件、约 19 MB**：

| 路径 | 数量 | 内容 |
|---|---|---|
| `screenshots/` | 26 | 各步终态与过程/对照帧 PNG（7.5M） |
| `dumps/` | 58 | 各步 uiautomator XML（含 03-bubbles、13-menu-r3、17-dialog 等关键判据 dump）（2.0M） |
| `evidence/` | 13 | APK 信息/安装回执/健康与通道探针/直播与播放 media.metrics 及 logcat 切片/app-base.apk 留档（9.0M） |
| `asserts/` | 18 | 每步断言明细 TSV |
| `logs/` | 18 | 每步运行日志（按键序列、判据、耗时） |
| `summary.json` / `summary.tsv` | 2 | 轮次汇总（本报告数字的最终依据） |
| `defects.json` / `defects.md` | 2 | 缺陷登记（EMU-08） |
| `results.jsonl` / `run.log` | 2 | 逐步结果流 / 全程运行日志 |

构建与诊断日志（`/tmp/emulator-e2e-build2/`、`/tmp/search-diag/`）**不入库**，仅作本轮佐证来源。