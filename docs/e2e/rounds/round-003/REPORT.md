# Round-003 模拟器全功能 E2E 巡检报告（最终工具链复核轮）

> 结论：**overall = UNVERIFIED（exit_code = 0）**。18 步全部跑完：PASS 16 / FAIL 0 /
> UNVERIFIED 2；断言合计 **P88 / F0 / U2**。`defects.json = []`——**本轮 0 新增缺陷**。
> 与 round-002 连续两轮 0 新增缺陷，满足「循环直至一轮巡检无新增缺陷」收敛条件。
> 两项 UNVERIFIED 均为环境/数据态如实记录（step03 服务端气泡数据态；step12 网络缓冲
> 加载态），不计为 App 缺陷。本报告全部数字逐项对照磁盘产物
> （summary.json / summary.tsv / run.log / defects.json / results.jsonl / asserts/logs/evidence）核对。

## 1. 轮次元信息

| 项 | 值 | 来源 |
|---|---|---|
| 轮次 | round-003（正式轮，第 3 轮；**最终工具链**复核轮） | summary.json |
| 日期 | 2026-12-17（started 20:54:31 → finished 21:03:09，历时 518s；18 步累计 503s） | summary.json / run.log |
| 设备 | `emulator-5556`（redroid13_x86_64，Android 13 / SDK 33，1280x720 @ 240dpi，设计画布 1024x576，scale=1.25） | summary.json / BASELINE.md |
| 设备锁 | `/tmp/emulator-e2e-emulator-5556.lock`（独占持有；全程未触碰 emulator-5554 与电视隧道 15555） | run.log 首行 |
| 包名 | `com.wintersold1er.bilitv`（uid 10093 不变，`install -r` 保数据） | summary.json / evidence |
| APK | `app/build/outputs/apk/release/app-release.apk`，sha256 `8b126cbf8608051a5317fe007d8d6a09b3688b4137c7160124140d2d8fcaeb94`，7,682,868 B（与 round-002 同一 APK） | evidence/00-apk-info.txt、00-apk-install.txt |
| 版本 | versionName=0.10.0-beta，versionCode=10010（安装后复核一致） | evidence/00-apk-install.txt |
| 签名 | BiliTV 发布签名（证书 SHA-256 `639e4d9d…88eb5c`） | evidence/00-health.log |
| 工具链 | `tools/emulator-e2e/` **最终版**：step13 保活（harness-5）+ reviewer-8 三项整改（harness-6）+ 文档同步；`run_round --selftest` **246/246**、`pngstat --selftest` **12/12**（本报告落盘时重跑复核通过）；**reviewer-9 定向复核 APPROVE**（其指出的两处非阻断文档措辞瑕疵——工具链 README 步骤表 step13 行「DPAD_UP 仅纯焦点移动」与 BASELINE「非副作用键」未注隐藏态 showMenu 语义——已随本次提交修正，与「已知局限」节两态口径对齐，不改代码） | 工具链目录 |

**运行命令**（执行者记录）：

```bash
python3 tools/emulator-e2e/run_round.py --serial emulator-5556 \
  --out docs/e2e/rounds/round-003 \
  --apk app/build/outputs/apk/release/app-release.apk
```

（round-002 的 `defects.json` 为空，本轮是否附带 `--known-defects` 对判定无影响。）

## 2. 18 步结果表

| 步 | slug | 步骤名 | verdict | P/F/U | 耗时(s) | 截图 |
|---|---|---|---|---|---|---|
| 00 | setup | 轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线 | PASS | 11/0/0 | 12 | —（00-screen-probe.png 存 evidence/） |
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
| 11 | live-room | 直播广场→直播间播放 | PASS | 4/0/0 | 61 | 11-live-room.png |
| 12 | player-vod | VOD 播放（首页首卡） | **UNVERIFIED** | 4/0/1 | 74 | 12-menu-probe-shot.png |
| 13 | player-menu | 播放器控制条唤出 | PASS | 4/0/0 | 81 | 13-menu-r3-shot.png |
| 14 | player-settings-panel | 播放器设置面板 | PASS | 4/0/0 | 32 | 14-player-settings-panel.png |
| 15 | about-page | 关于页 | PASS | 5/0/0 | 23 | 15-about-page.png |
| 16 | legal-agreement | 用户协议页 | PASS | 4/0/0 | 25 | 16-legal-agreement.png |
| 17 | exit-dialog | 首页 BACK 退出确认弹窗 | PASS | 5/0/0 | 15 | 17-exit-dialog.png |

步骤判定汇总：**PASS 16 / FAIL 0 / UNVERIFIED 2**；断言合计 P88/F0/U2；
overall=UNVERIFIED、exit_code=0（退出码只由 FAIL 驱动，本轮无 FAIL）。

## 3. 两项 UNVERIFIED 的证据与定性

### 3.1 step12 VOD 播放（环境加载态，不判 App 黑屏）

- 现象：播放触发后两帧截图近纯黑——`12-player-vod.png` mean=0.146 / stddev=5.386、
  `12-player-vod-2.png` mean=0.146 / stddev=5.384（reason=near-pure-black），短重试后
  仍为加载/黑帧。
- 交叉证据（H4 加载态判据链）：
  - logcat 切片 `evidence/12-player-slice.log`（300 行）中 **BUFFERING 命中 19 处**
    （含 `buffered=0` 与 `buffered=14998` 两形态；切片覆盖两个播放会话进程
    pid 50142 / 53760）——网络 stall/缓冲中；
  - `playback_metrics` 新增播放证据 **72 条**（解码类 4 / 播放会话类 65 / 其它 3；
    codecs 含 OMX.google.aac.decoder×52、OMX.google.h264.decoder×52；
    `evidence/12-metrics.txt`）——解码/播放会话真实建立；
  - 其余断言全 PASS：前台 PlayerActivity、VOD 形态菜单 rid 确认
    （`dumps/12-menu-probe.xml`）、dropbox 无新增崩溃。
- 定性：加载画面天然近纯黑且播放管线指标健康，按 H4「加载态先判」记 **UNVERIFIED
  （状态不可证/环境加载态）**，**不判 App 黑屏**；如实保留，未重跑未改判。
  （round-002 同步骤经 1 轮重试即起播非黑 PASS，说明该步链路本身可用，本轮属网络缓冲
  环境波动。）

### 3.2 step03 气泡「历史/收藏」入口（数据态，非缺陷）

当前服务端数据驱动的气泡行不存在「历史/收藏」气泡——入口不存在 ≠ 入口坏，如实记
UNVERIFIED（dump `dumps/03-bubbles.xml` 留档；no_new_crash PASS）。与 round-001/002
表现一致，属预期数据态。

## 4. 关键 PASS 证据

- **step08 搜索 PASS（5/5）**：keyword 'mv' 上屏（search_text/EditText 锚点）+
  pixel_diff **MEANDIFF=21.626 ≥ 1.5**（changedfrac=0.228）——EMU-08 修复连续第二轮
  生效，无间歇失败（对照：round-001 FAIL 0.874、round-002 PASS 23.422）。
- **step13 控制条 PASS（4/4）**：保活机制下**唤出轮次 3** 命中（三段保活
  24/24/5 次 DPAD_UP，见 `logs/13-player-menu.log`「保活」行），
  btn_menu_next/btn_menu_speed/btn_menu_settings rid 在场 + 清晰度 label='720P 高清'，
  无直播形态项；证据 `dumps/13-menu-r3.xml`、`screenshots/13-menu-r3-shot.png`。
- **step14 设置面板 PASS（4/4）**：面板行全命中（播放方式/弹幕设置/线路/全屏长按/
  自动播放/更多）。
- **step11 直播间 PASS（4/4）**：metrics 新增 22 条（解码 4 / 会话 17 / 其它 1）。

## 5. 缺陷登记

`defects.json`：**`defects = []`**；`defects.md`：App 缺陷 0、工具/环境问题 0。

**round-002 与 round-003 连续两轮 0 新增缺陷** → 满足
`docs/e2e/README.md` 第 4 节收敛条件；最终验收判定见
`docs/e2e/FINAL_ACCEPTANCE_REPORT.md`。

## 6. 登录态与红线遵守情况

- **登录态**：`bilitv_auth.xml` 运行前后一致（1518B，mtime 2026-12-11 20:49，
  uname=lsCoco）；未做任何归位操作。
- **红线**：无 POWER 键；弹窗未按「确定」；step09 只读；step04 无 OK；所有命令显式
  `adb -s emulator-5556`，未触碰 emulator-5554 与电视隧道（15555 全程未操作）。
- **终态**：前台 `com.wintersold1er.bilitv/.MainActivity`，窗口列表无弹窗残留。
- **脱敏**：本轮全部文本产物提交前扫描，无凭据明文。

## 7. 证据清单

目录 `docs/e2e/rounds/round-003/`，共约 **21 MB**：

| 路径 | 数量 | 内容 |
|---|---|---|
| `screenshots/` | 27 | 各步终态与过程帧 PNG（含 12 播放黑帧对、13-menu-r3、14 面板等） |
| `dumps/` | 57 | 各步 uiautomator XML（03-bubbles、12-menu-probe、13-menu-r3、14-panel 等关键判据 dump） |
| `evidence/` | 13 | APK 信息与安装回执 / 健康与通道探针 / 直播与播放 media.metrics 前后快照及 logcat 切片（含 12-player-slice.log 缓冲证据）/ app-base.apk 留档（因 `.gitignore` 的 `*.apk` 规则不入库，sha256 在 00-apk-info.txt / 00-apk-install.txt 留档） |
| `asserts/` | 18 | 每步断言明细 TSV |
| `logs/` | 18 | 每步运行日志（按键序列、保活计数、判据、耗时） |
| `summary.json` / `summary.tsv` | 2 | 轮次汇总（本报告数字的最终依据） |
| `defects.json` / `defects.md` | 2 | 缺陷登记（空） |
| `results.jsonl` / `run.log` | 2 | 逐步结果流 / 全程运行日志 |

构建/测试日志（`/tmp/emulator-e2e-build3/` 等）与轮次 stdout
（`/tmp/round-003-run.stdout`）**不入库**，结论汇总见
`docs/e2e/evidence/build-and-tests.md`。