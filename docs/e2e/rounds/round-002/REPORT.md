# Round-002 模拟器全功能 E2E 巡检报告

> 结论：**overall = UNVERIFIED（exit_code = 0）**。18 步全部跑完：PASS 17 / FAIL 0 /
> UNVERIFIED 1；断言合计 **P89 / F0 / U1**。`defects.json = []`——**本轮 0 新增缺陷**，
> Round-001 已知缺陷 EMU-08-pixel-diff- **未复现**（step08 搜索 pixel_diff 由 0.874 FAIL
> 转为 23.422 PASS，修复生效）。唯一 UNVERIFIED 为 step03（服务端气泡数据态，非缺陷）。
> 本报告全部数字逐项对照磁盘产物（summary.json / summary.tsv / run.log / defects.json /
> results.jsonl / 各步 asserts/logs/evidence）核对。

## 1. 轮次元信息

| 项 | 值 | 来源 |
|---|---|---|
| 轮次 | round-002（正式轮，第 2 轮；EMU-08 修复 + 工具链 step13 保活修复后的回归轮） | summary.json |
| 日期 | 2026-12-17（started 20:27:22 → finished 20:35:08，历时 466s；18 步累计 451s） | summary.json / run.log |
| 设备 | `emulator-5556`（redroid13_x86_64，Android 13 / SDK 33，1280x720 @ 240dpi，设计画布 1024x576，scale=1.25） | summary.json / BASELINE.md |
| 设备锁 | `/tmp/emulator-e2e-emulator-5556.lock`（独占持有；全程未触碰 emulator-5554 与电视隧道 15555） | run.log 首行 |
| 包名 | `com.wintersold1er.bilitv`（uid 10093 不变，`install -r` 保数据） | summary.json / evidence |
| APK | `app/build/outputs/apk/release/app-release.apk`，sha256 `8b126cbf8608051a5317fe007d8d6a09b3688b4137c7160124140d2d8fcaeb94`，7,682,868 B | evidence/00-apk-info.txt、00-apk-install.txt |
| 版本 | versionName=0.10.0-beta，versionCode=10010（安装后复核一致） | evidence/00-apk-install.txt |
| 签名 | BiliTV 发布签名（证书 SHA-256 `639e4d9d…88eb5c`，与 round-001 相同签名主体） | evidence/00-health.log |
| 工具链 | `tools/emulator-e2e/`（run_round.py + pngstat.py + README.md + BASELINE.md），含 round-001 后两批修复：step13 菜单保活（worker-fix-harness-5）+ reviewer-8 三项整改（worker-fix-harness-6：保活键 shr 结构化通道失败语义 / interval·attempts 参数校验 / 保活线程生命周期与实时计数）；自测 `run_round --selftest` **246/246**、`pngstat --selftest` **12/12**（本报告落盘时重跑复核通过） | 工具链目录 |

**运行命令**（执行者记录）：

```bash
python3 tools/emulator-e2e/run_round.py --serial emulator-5556 \
  --out docs/e2e/rounds/round-002 \
  --apk app/build/outputs/apk/release/app-release.apk \
  --known-defects docs/e2e/rounds/round-001/defects.json
```

**本轮所测修复内容**（Round-001 → Round-002 之间的变更）：

1. **App：EMU-08-pixel-diff 修复**（reviewer-7 定向审查 APPROVE）
   - `AuthSession.getCookieHeader()`：登录态 Cookie 缺 `buvid3` 时回退 `Prefs.buvid3()`
     拼入（新增纯函数 `appendBuvid3Fallback` / `containsCookieKey`：头已含 buvid3 不重复
     追加、无可用值不伪造）。根因：B 站 search/type 对缺 buvid3 的登录请求概率性风控
     HTTP 412，对照实验实测无 buvid3 9/15（≈60%）被封、带 buvid3 0/11 全 200。
   - `SearchActivity.onError`：补 `Log.w` 记录失败 reason（此前静默丢弃，412 在 logcat
     无痕迹）；仅记 reason，不含任何凭据值，错误 UI 行为不变。
   - 新增 `AuthSessionCookieTest`（14 例）；全量单测 debug+release 双变体 33 类 / 389 例
     0F/0E/0S。构建证据见 `docs/e2e/evidence/build-and-tests.md`。
2. **工具链：step13 菜单保活 + 健壮性整改**（round-001 step13 假 UNVERIFIED 根因修复）
   - 后台线程每 1s 发 DPAD_UP(19) 保活键覆盖截图+dump 全程（菜单 3s 自动隐藏 vs dump
     单次实测 2–5s）；保活键两态语义经源码核实（menuVisible=纯焦点移动；隐藏态=
     showMenu() 重新唤出，正向兜底）。
   - reviewer-8 三项整改：保活键走 shr 结构化通道（rc/超时失败不被吞）、interval 与
     attempts 入口校验（非法值 RoundError，拒绝先于任何设备接触）、保活线程 join 宽限
     与 attempts/success 分离实时计数。
   - 设备冒烟判别：`/tmp/emulator-e2e-smoke-13-r8` `--only 13` 全 PASS；组合跑中
     12/13 曾因播放卡顿链 UNVERIFIED（环境），隔离 13 复跑 PASS 证明非代码回归。

**前置与清场**：step00 冷启动（force-stop + `am start -W` 稳定前台 MainActivity，
TotalTime 848ms）+ 体检 + 构建洁净扫描（CLEAN，4 目标读取成功）+ 五通道基线全 OK +
崩溃基线 dropbox N=0 + api.bilibili.com ping 0 丢包。设备数据与登录态（uname=lsCoco）
完整保留。

## 2. 18 步结果表

| 步 | slug | 步骤名 | verdict | P/F/U | 耗时(s) | 截图 |
|---|---|---|---|---|---|---|
| 00 | setup | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | PASS | 11/0/0 | 13 | —（00-screen-probe.png 存 evidence/） |
| 01 | home-default | 首页默认页（推荐） | PASS | 4/0/0 | 10 | 01-home-default.png |
| 02 | home-tab-walk | 首页 tab 遍历（推荐→影视→动画） | PASS | 4/0/0 | 12 | 02-home-tab-walk.png |
| 03 | bubble-histfav-entry | 气泡行「历史/收藏」入口 | **UNVERIFIED** | 1/0/1 | 6 | —（dumps/03-bubbles.xml 留档） |
| 04 | bubble-mine-overlay | 气泡「个人中心」→我的覆盖页 | PASS | 6/0/0 | 21 | 04-bubble-mine-overlay.png |
| 05 | histfav-page | 在追→我的常看→历史收藏页 | PASS | 4/0/0 | 21 | 05-histfav-page.png |
| 06 | fav-page | 收藏页（收藏模式 rail 切换） | PASS | 8/0/0 | 31 | 06-fav-page.png |
| 07 | search-page | 搜索页初始态 | PASS | 7/0/0 | 13 | 07-search-page.png |
| 08 | search-query | 搜索关键词结果 | PASS | 5/0/0 | 27 | 08-search-query.png |
| 09 | region-manage | 分区管理页（只读） | PASS | 4/0/0 | 23 | 09-region-manage.png |
| 10 | live-square | 直播广场页 | PASS | 4/0/0 | 16 | 10-live-square.png |
| 11 | live-room | 直播广场→直播间播放 | PASS | 4/0/0 | 60 | 11-live-room.png |
| 12 | player-vod | VOD 播放（首页首卡） | PASS | 5/0/0 | 66 | 12-menu-probe-shot.png |
| 13 | player-menu | 播放器控制条唤出 | PASS | 4/0/0 | 27 | 13-menu-shot.png |
| 14 | player-settings-panel | 播放器设置面板 | PASS | 4/0/0 | 42 | 14-player-settings-panel.png |
| 15 | about-page | 关于页 | PASS | 5/0/0 | 23 | 15-about-page.png |
| 16 | legal-agreement | 用户协议页 | PASS | 4/0/0 | 25 | 16-legal-agreement.png |
| 17 | exit-dialog | 首页 BACK 退出确认弹窗 | PASS | 5/0/0 | 15 | 17-exit-dialog.png |

步骤判定汇总：**PASS 17 / FAIL 0 / UNVERIFIED 1**；断言合计 P89/F0/U1；
overall=UNVERIFIED、exit_code=0（退出码只由 FAIL 驱动，本轮无 FAIL）。

## 3. 关键对比证据（Round-001 → Round-002）

### 3.1 step08 搜索（EMU-08-pixel-diff 修复验证）

| 轮次 | verdict | pixel_diff 实测 | 说明 |
|---|---|---|---|
| round-001 | **FAIL** | MEANDIFF=0.874 < 1.5（changedfrac=0.0099） | 登录态搜索 412 风控 → 结果区无内容 → 前后帧几乎无差异 |
| round-002 | **PASS** | MEANDIFF=23.422 ≥ 1.5（changedfrac=0.227） | buvid3 回退生效后搜索结果正常渲染 |

配套证据：keyword 'mv' 上屏校验（`dumps/08-input.xml`，search_text/EditText 锚点）、
前台 SearchActivity、截图 `screenshots/08-search-before.png` / `08-search-query.png`、
`asserts/08-search-query.asserts.tsv`（5/5 PASS）。

### 3.2 step13 播放器控制条（工具链保活修复验证）

| 轮次 | verdict | 说明 |
|---|---|---|
| round-001 | UNVERIFIED | 菜单 3s 自动隐藏 vs dump 2–5s，三轮快照全 miss（假 UNVERIFIED） |
| round-002 | **PASS** | 保活 `2×DPAD_UP(间隔 1.0s，覆盖截图+dump 3.0s)`，**唤出轮次 1** 即命中：btn_menu_next/btn_menu_speed/btn_menu_settings rid 在场 + 清晰度 label='720P 高清'；无直播形态项。证据 `dumps/13-menu.xml`、`screenshots/13-menu-shot.png` |

### 3.3 其余播放链步骤

- **step12 VOD 播放 PASS（5/5）**：首两帧近纯黑（mean=0.309/0.321）按 H4 判加载态，
  第 1 轮重试后起播非黑（mean=55.713）→ PASS（正向证据优先，不判 App 黑屏）；
  VOD 形态菜单 rid 确认；playback_metrics 新增 74 条（解码类 4 / 播放会话类 67 /
  其它 3，codecs 含 OMX.google.aac.decoder 与 OMX.google.h264.decoder）。
- **step11 直播间 PASS（4/4）**：两帧画面非黑（mean=56.536 / 56.200）；metrics 新增
  22 条（解码 4 / 会话 17 / 其它 1）。
- **step14 设置面板 PASS（4/4）**：面板行全命中（播放方式/弹幕设置/线路/全屏长按/
  自动播放/更多，`dumps/14-panel.xml`）。

## 4. 唯一 UNVERIFIED：step03（数据态，非缺陷）

当前服务端数据驱动的气泡行**不存在**「历史/收藏」气泡——「入口不存在 ≠ 入口坏」，
如实记 UNVERIFIED（dump `dumps/03-bubbles.xml` 留档；no_new_crash PASS）。与
round-001 表现一致，属预期数据态；若未来服务端气泡配置变化才会真实进入该入口。

## 5. 缺陷登记

`defects.json`：**`defects = []`**；`defects.md`：App 缺陷 0、工具/环境问题 0。
Round-001 已知缺陷 EMU-08-pixel-diff- 经 `--known-defects` 对比**未复现**（修复验证通过）；
本轮无新增缺陷。**至此满足「循环直至一轮巡检无新增缺陷」的收敛条件之一**（最终判定见
`docs/e2e/FINAL_ACCEPTANCE_REPORT.md`）。

## 6. 登录态与红线遵守情况

- **登录态**：`bilitv_auth.xml` 运行前后 sha256 逐字节一致
  （`47c35be30f6a599ba3bef54da2c1e6889ae9e59b380fc2afda743ee8c8c0f3ff`）；
  uname=lsCoco 登录态保留；未做任何归位操作。
- **红线核查**（对照 `logs/*.log` 全部按键序列）：
  - 按键全集：DPAD_DOWN×40、BACK×21、DPAD_RIGHT×16、DPAD_CENTER×5、DPAD_UP×2、
    ENTER×1（另有保活线程 DPAD_UP，见各步日志「保活」行）；
  - 未发送任何 POWER(26) 键（全日志 0 命中）；
  - 未在弹窗上按过确定（DPAD_CENTER/ENTER 全部为导航用途：06 收藏模式切换、09 分区
    tab 选择、12/13/14 播放与菜单导航、08 搜索提交；04 步无任何确认键）；
  - step09 分区管理全程只读；step04 覆盖页未发送 OK；
  - 所有命令显式 `adb -s emulator-5556`，未触碰 emulator-5554 与电视隧道（15555 本轮
    全程未操作）；
  - 收尾前台 `com.wintersold1er.bilitv/.MainActivity`，窗口列表无弹窗残留。
- **脱敏**：本轮全部文本产物提交前扫描，无凭据明文（凭据仅出现键名与规则性表述）。

## 7. 证据清单

目录 `docs/e2e/rounds/round-002/`，共约 **20 MB**：

| 路径 | 数量 | 内容 |
|---|---|---|
| `screenshots/` | 24（约 7.5M） | 各步终态与过程/对照帧 PNG（含 08-search-before/query、11/12 播放双帧与重试帧、13/14 菜单与面板） |
| `dumps/` | 56（约 2.1M） | 各步 uiautomator XML（03-bubbles、08-input、13-menu、14-panel、17-dialog 等关键判据 dump） |
| `evidence/` | 13（约 9.5M） | APK 信息与安装回执 / 健康与通道探针 / 直播与播放 media.metrics 前后快照及 logcat 切片 / app-base.apk 留档（因 `.gitignore` 的 `*.apk` 规则不入库，sha256 在 00-apk-info.txt / 00-apk-install.txt 留档） |
| `asserts/` | 18 | 每步断言明细 TSV |
| `logs/` | 18 | 每步运行日志（按键序列、保活计数、判据、耗时） |
| `summary.json` / `summary.tsv` | 2 | 轮次汇总（本报告数字的最终依据） |
| `defects.json` / `defects.md` | 2 | 缺陷登记（空） |
| `results.jsonl` / `run.log` | 2 | 逐步结果流（18 行与 summary 逐步一致）/ 全程运行日志 |

构建/测试与冒烟日志（`/tmp/emulator-e2e-build3/`、`/tmp/emulator-e2e-smoke-13-r8/` 等）
**不入库**，结论汇总见 `docs/e2e/evidence/build-and-tests.md`。