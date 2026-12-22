# tv-e2e/sweeps — bilibili-tv 实机端到端巡检

`tools/tv-e2e/` 既有工具链之上的**全功能面巡检驱动**。所有设备操作经 `tvlock.sh`
串行化（与其他成员共用同一台 TCL 电视），只操作 `TV_ADB_SERIAL`（默认
`127.0.0.1:15555`），绝不触碰 emulator-5554/5556。

## 文件

| 文件 | 作用 |
|---|---|
| `sweep.sh` | 巡检驱动：18 步（00 准备 + 01–17 功能面），逐步截图 + 结构化断言 + 汇总 |
| `pngstat.py` | 截图像素断言（PIL+numpy）：stats / region / diff / check --not-blank / --selftest |
| `build_summary.py` | 由 round 目录重建 summary.json / summary.tsv（`sweep.sh --summarize DIR`） |
| `../tvhier.py` | `dumpsys activity top` 的 PlayerActivity View Hierarchy 解析（step11 `_tvhier_live_state` 导入其 `parse_player_tree` 断言直播播放态/官方底栏；step13/14 播放期替代证据通道 CLI：player-visible / panel-settings / row2-right-count） |

**复用同事工具（不另起一套）**：`tvdump.sh`（uiautomator dump+文案解析）、
`tvmetrics.sh`（media.metrics 摘要）、`tvcrash.sh`（dropbox 崩溃取证）、
`tvlib.sh`（probe_logcat 阳性对照 / device_online）。sweep 内 `dump_channel()`
优先调 tvdump.sh，缺失时回退内部 deep_dump。

## 通道形态（tcl_m7642 实测，2026-12-13）

| 通道 | 状态 | sweep 的用法 |
|---|---|---|
| logcat | **固件阻断**（注入读不回；crash 缓冲恒 0 字节） | 00 步阳性对照探测（`probe_logcat`）；不可用时日志类证据自动降级，**绝不把"读不到"当"无 FATAL"** |
| screencap | 非播放页正常；**播放中全黑**（HWC overlay 不被捕获，mean≈0.25/255） | 播放步骤（11–14）截图仅留档，**断言一律不依赖截图** |
| dropbox | 可用（data_app_crash/native/anr 全文） | 唯一崩溃取证通道（tvcrash.sh）：轮初基线 N₀，逐步判增量 |
| media.metrics | 可用（logcat 被阻断时的唯一解码诊断通道） | 播放证据：播放前/后快照差集（新增 finalized 记录 id + codecs 聚合） |
| uiautomator dump | 可用（会先打印 dalvik-cache 噪音，以文件生成为准） | 播放态 UI 取证 + 引导 tap 的唯一可靠通道 |

## 用法

```bash
tools/tv-e2e/sweeps/sweep.sh                 # 新一轮全量巡检（/tmp/e2e-sweep/round-N 自增）
tools/tv-e2e/sweeps/sweep.sh --deep          # 附加 uiautomator 文案断言（非播放步骤）
tools/tv-e2e/sweeps/sweep.sh --only 12       # 只跑指定步骤（NN / NN-slug / slug；纯数字自动补零）
tools/tv-e2e/sweeps/sweep.sh --list          # 打印步骤计划（不碰设备）
tools/tv-e2e/sweeps/sweep.sh --dry-run       # 校验计划（不碰设备、不建目录）
tools/tv-e2e/sweeps/sweep.sh --summarize DIR # 由既有 round 目录重建汇总
tools/tv-e2e/sweeps/sweep.sh --round-dir DIR # 指定轮次目录（已存在则报错，防混轮）
python3 tools/tv-e2e/sweeps/pngstat.py --selftest   # 本地合成 PNG 自测断言栈（不碰设备）
```

## 步骤计划（18 步）

| ID | 功能面 | 期望前台 Activity | 导航/断言要点 | 风险 |
|---|---|---|---|---|
| 00 | 轮次准备 | - | 冷启动+体检+**构建洁净性扫描（DIRTY_BUILD 硬前提）**+logcat 探测+dropbox 基线 | - |
| 01 | 首页默认推荐页 | MainActivity | activity/不黑屏/无新崩溃/deep(推荐\|在追)——tab 行 App 静态锚点（fix-sweep-nav2：气泡行服务端驱动，无固定「历史/收藏」气泡） | - |
| 02 | 首页 tab 遍历（推荐→影视→动画） | MainActivity | UP+RIGHT×2（焦点选中即切页）；diff(01,02)≥2.0 | - |
| 03 | 气泡行「历史/收藏」入口 | HistoryActivity | dump 锚点「历史/收藏」tap（存在才 tap；缺失→UNVERIFIED） | - |
| 04 | 气泡行「账号」→我的覆盖页 | MainActivity(覆盖页) | dump 锚点「个人中心」(顶栏) tap；diff(01,04)≥2.0 + **分步滚动采集**（fix-sweep-deep-scroll：顶部 dump 断言「直播广场」=VIP 卡区，12×DOWN 下滚后底部 dump 断言「会员影视榜」=官方 VIP 中心底部——旧自研「常用功能」区块已剥离，不再断言其文案；uiautomator dump 排除屏外节点，两组文案分居不同滚动位置，分步采集要求每个文案在归属位置出现）；⚠️覆盖页只读，禁盲发 OK/CENTER | high |
| 05 | 历史页 | HistoryActivity | dump 锚点导航：「在追」tab→「我的常看」入口卡（子页 exported=false，am start 必拒） | - |
| 06 | 收藏页(收藏模式) | HistoryActivity | 05 路径→pre 校验初始选中态（历史记录 selected=true）→**DPAD_DOWN 落焦「我的收藏」**（未落焦回退 tap 聚焦）→**DPAD_CENTER 触发 rail 切换**→判别性断言：rail selected 反转（我的收藏=true 且 历史记录=false）+ 收藏夹结构标记（folder_root/fav_content_host/tv_folder_title 或「暂无收藏内容」）+ 历史时间戳不残留（fix-sweep-step06-dpad：旧 tap rail 只移焦点不触发 OnClickListener=虚假 PASS 根因，rail 文案断言无判别力；FavActivity 无调用点=代码事实，UI 永不可达）；清理**单 BACK**（fix-sweep-back-stack：栈深仅 MainActivity→HistoryActivity 一层，「在追」是 tab 不入栈，HistFavBase 文件夹列表层级 BACK 直接 finish——旧双 BACK 的第 2 个 BACK 在首页触发退出弹窗，残留弹窗吞掉 07 搜索 tap=假 FAIL 实锤） | - |
| 07 | 搜索页初始态 | SearchActivity | 顶栏「搜索」锚点 tap（回退 SEARCH 键 84）；软键盘区域启发式（画布 1024x576×1.875）+ deep | - |
| 08 | 搜索关键词搜索 | SearchActivity | 「搜索」锚点 tap + input text 'mv' + ENTER（硬件键盘路径）；结果 diff≥1.5 | - |
| 09 | 分区管理页 | RegionManageActivity | tab 行右滚到端→「分区管理」锚点 CENTER；**官方列表锚点断言**（region_manage_root/region_list_container/rv_region_manage 在场 + ≥1 个 tv_region_name 分类行 + 无 tv_page_title 页标题）；⚠️只读禁 OK（启停 tab 破坏幂等） | high |
| 10 | 直播广场页 | LiveSquareActivity | 官方入口路径：首页顶栏「个人中心」气泡（bubble_server）→ 我的覆盖页 VIP 卡「直播广场」`live_square_entry`（rid 优先、文案兜底）→ 直播广场；dump 锚点断言 `live_square_title` / `live_group_rv` 含 `tv_group_name`（含首组「全部推荐」）/ `live_square_body` 内可点击 `card_root` 直播卡：**结构锚点缺失=FAIL**；dump 通道不可用/解析失败/0 张卡=UNVERIFIED（空态/数据未就绪，不判假 FAIL）；收尾 BACK 退出 LiveSquare 并受检关闭我的覆盖页回干净首页（`home_clean_after` 断言 dump 无 mine_scroll/live_square_entry、无退出弹窗；确认不了干净首页=UNVERIFIED，残留退出弹窗=FAIL） | - |
| 11 | 直播广场→直播间 | PlayerActivity(直播) | 官方路径同 10（个人中心气泡→`live_square_entry`→直播广场→首卡）；到达双确认（fg=LiveSquareActivity 或 dump 页面专属锚点 `live_square_title`/`live_square_body`，未确认不选卡防误开 VOD→`nav_live_square` UNVERIFIED）：dump 定位 `live_square_body` 内首个 clickable `card_root` 直播卡 tap（首次 tap 8s 未达重选卡重试一次；dump 不可用/无卡回退盲键 DOWN×3+CENTER）；metrics 解码证据（播放前基线+会话结束后结算轮询，0 条→UNVERIFIED）；直播播放态有界轮询（每 3s 抓 `dumpsys activity top` 视图树，上限 `SWEEP_LIVE_READY_WAIT` 默认 30s；仅显式错误或已加载后暂停/异常早退，loading/center 仍可见即使 paused=1 也继续等到 deadline）：就绪→PASS，显式错误/受限态或已加载后异常/暂停→FAIL，超时仍 loading/缓冲→UNVERIFIED（记实际 elapsed）；官方直播底栏断言（DPAD_DOWN 唤出，PASS 要求 bottom_bar 及 `btn_menu_live_square`/`btn_menu_danmaku`/`btn_menu_quality`/`btn_menu_watch_phone` 可见、`btn_menu_settings`/`btn_icon_settings` 不可见；残留点播项或缺项→FAIL，未捕获→UNVERIFIED）；未达 PlayerActivity 判 UNVERIFIED | high |
| 12 | VOD 播放（首页首卡） | PlayerActivity | 冷启动→CENTER；**播放证据=metrics 新增记录**（截图恒黑不作断言）；首卡缺失如实 FAIL | high |
| 13 | 播放器控制条唤出 | PlayerActivity | DOWN 唤出底栏；**优先 view-hierarchy 断言**（bottom_bar + btn_menu_quality/btn_menu_speed/btn_menu_settings 可见）；回退 dump 文案含 清晰度/倍速/设置（dump 0 可见文本=通道失明→UNVERIFIED 不判 FAIL；仅 dump 有可见文本而菜单缺席才 FAIL，fix-sweep-player-dump-blind） | high |
| 14 | 播放器设置面板 | PlayerActivity | **优先 view-hierarchy 导航**（row2 可见项 RIGHT×N→CENTER 设置→panel-settings 行数校验）；回退 dump 引导 tap「设置」→**官方 5 行硬断言**（播放方式/弹幕设置/线路/全屏长按【OK】效果/更多，且不含「自动播放」）；通道不可用判 UNVERIFIED | high |
| 15 | 关于页 | AboutActivity | 官方 VIP 中心页（我的页）无「常用功能」区块与「关于我们」入口（自研入口已移除）——AboutActivity 无官方 UI 导航路径 → 显式 UNVERIFIED（不伪造导航/断言；旧「检查更新」按钮已剥离） | - |
| 16 | 用户协议页 | LegalTextActivity | 官方 VIP 中心页（我的页）无「常用功能」区块与「用户协议」入口（自研入口已移除）——LegalTextActivity 无官方 UI 导航路径 → 显式 UNVERIFIED（不伪造导航/断言） | - |
| 17 | 首页 BACK 退出确认弹窗 | MainActivity(弹窗) | BACK 唤起；⚠️禁 OK（确定=退出 App）；deep(取消\|确定) | - |

## 前台污染守卫（fix-sweep-guard，2026-12-15）

**为什么**：上轮巡检（18 步 15 FAIL）期间用户正在电视上并发使用其他
App（cn.miguvideo.migutv / app.orchard.tv），每一步都拍到别人的界面并被
记成 App 的 FAIL——那是**环境噪声，不是 App 缺陷**，整轮结论无效。

**机制**（fix-sweep-guard2 增补，2026-12-15）：
- 每步开始前（00 除外——00 的职责就是冷启动本 App 抢回前台）校验前台
  `mCurrentFocus`（回退 `mResumedActivity`）的包名 == `com.wintersold1er.bilitv`；
  **每步结束后立即复验一次**（步后复检）——边界校验只能抓「步开始前」的
  抢占，实测（acceptance-20261215-152354 步 02）步中抢占会让该步断言把
  环境噪声记成 App FAIL；步后复检让这种轮次在当步结束即中止，`ROUND_STATUS`
  用 `contaminated_during_step=NN` 标记（步前校中止则是 `aborted_before_step=NN`）。
- 被外部 App 抢占 → **立刻中止本轮**：轮次目录写 `ROUND_STATUS`
  （`INVALID_CONTAMINATED` + 中止位置），现场 dumpsys 证据存
  `evidence/contamination-guard.txt`，stdout 只打 `ROUND_STATUS` 行
  （**不打 SUMMARY 行**，防止被解析成正常轮次结论），**退出码 6**。
- **不反抢、不反复重试**：守卫触发 = 有人正在用电视——不再发送任何按键
  （连 HOME/冷启动都不发），把电视还给用户；已跑步骤的部分结果保留在
  summary 中仅供参考。
- **防误伤**：首采不符时 2s 后复采一次（排除 Activity 转场瞬间的焦点
  切换）；dumpsys 无信号（空输出）不判污染，WARN 后放行为步骤自身断言
  裁决。本 App 自己是前台时守卫静默通过。真机双向验证过：本 App 前台
  （含 SearchActivity）→ 放行；app.orchard.tv 前台 → 中止（守卫实弹触发
  记录见 acceptance-20261215-152354 阶段 5）。
- 调用方语义（acceptance.sh 阶段 5）：rc=6 / ROUND_STATUS → 阶段判
  `UNVERIFIED(INVALID_CONTAMINATED)`——**不是 App FAIL，也不能当 PASS**。

## 退出弹窗守卫（fix-sweep-dialog-guard，2026-12-15 r2）

**为什么**：ExitConfirmDialog 是挂在 MainActivity 上的**独立窗口**——
`mResumedActivity` 仍是 MainActivity，Activity 级检查（`fg_activity`/
`ensure_home`）看不见它；而 uiautomator dump 在弹窗存在时**只含弹窗节点**
（07-home.xml 实锤：dump 只剩 取消/确定/标题，首页「搜索/个人中心」全部
不可见），并吞掉后续 tap 与按键。step06 旧双 BACK 清理的第 2 个 BACK 在
首页弹出此窗（acceptance-20261215-164546 实测）→ step07 搜索 tap 被吞 →
假 FAIL。这是环境状态残留，不是 App 缺陷，也不该让下一步替它买单。

**机制**：
- `ensure_home` 非冷启动分支（前台已是 MainActivity）必执行
  `dismiss_exit_dialog`：dump → **同时**含 resource-id `exit_cancel` 与
  `exit_confirm`（该二 id 仅 `dialog_exit_confirm.xml` 使用，双 id 判据防
  误报）→ 判定残留弹窗 → 按 `exit_cancel` bounds 中心坐标 tap「取消」关闭
  （源码：cancel→dismiss）。冷启动分支不需要（tvlaunch --cold = force-stop，
  弹窗随进程灭）。
- **红线**：绝不 tap「确定」（exit_confirm→finish 退出 App）、绝不发 OK。
- dump 不可用 / 弹窗在 dump 中但找不到取消坐标 → WARN 放行，交步骤自身
  断言裁决（与污染守卫同哲学：核不了就不判，不瞎猜）。
- 兜住所有残留来源：06 单 BACK 修复后理论无残留，11–14 播放器双 BACK
  清理语义变化、任何未来步骤残留都被此守卫拦截。

## tvlock 通知噪声过滤（fix-sweep-tvlock-noise，2026-12-15 r3）

**为什么**：`tvlock.sh` 的持锁/释放两条通知走 **stdout**，`adb_shell_out()` 的命令
替换捕获会把它们混进设备输出。实锤（e2e-sweep-pre/round-1 summary.json）：00 步
versionName 捕获值=锁通知本身（"非空即 PASS"断言空转）；`metrics_snapshot_to` /
`assert_playback_metrics` 的 pidof 捕获变成 `[tvlock]\n<pid>\n[tvlock]` 多行垃圾
整串传给 `tvmetrics.sh --pid` → 播放步 11/12 解码证据基线必然坏，且 pidof 恒非空
使"App 进程不存在"分支永不触发。

**机制**：`adb_shell_out()` 统一 `grep -v '^\[tvlock\]'`（设备输出不可能以该前缀
开头；`|| true` 防 grep 全滤后 rc=1）；pidof 结果加 `^[0-9]+$` 纯数字校验（非数字
视同进程不存在）；versionName 改 `grep -oE 'versionName=[^[:space:]]+'` 精准提取
（替代贪婪 `sed 's/.*=//'`）。`locked()` 直调方（key/tap/shot/日志类）不受影响——
那里的锁行对 STEP_LOG/evidence 是无害上下文。

## 断言判据（诚实原则）

步骤判定：**任一断言 FAIL → FAIL；无 FAIL 但有 UNVERIFIED → UNVERIFIED；全 PASS → PASS**。
断言未执行/跑不了 → 记 UNVERIFIED，绝不写成 PASS。

| 断言 | 判据 | 说明 |
|---|---|---|
| build_clean | APK 解压扫描 dex/arsc/so 无插桩关键字 | **硬前提**：命中 → FAIL(DIRTY_BUILD) 中止本轮；关键字 `SWEEP_DIRTY_KEYWORDS`（默认 INSTRUMENT\|instrLog\|instrument4003，插桩标记变更需同步）；APK 是 zip，dex 压缩存储——必须解压后搜，直接 grep APK 会漏 |
| activity | dumpsys mResumedActivity == 期望组件 | 确定性；软着陆命中 → UNVERIFIED（导航推测未证实） |
| screen_not_blank | 5 < mean < 250 且 stddev ≥ 1.0 | 启发式黑白屏判据；**仅非播放步骤**（播放中恒黑属预期） |
| no_new_crash | dropbox 目标包条目相对轮初基线无增量（tvcrash.sh） | 限定 dropbox 通道——crash 缓冲被固件阻断、tombstones 不可读，**不外推绝对无崩溃**；通道不可用 → UNVERIFIED |
| playback_metrics | 播放前/后 media.metrics 快照差集（同进程 pid） | 新增 finalized 记录 → PASS（附 codecs 聚合）；0 条 → UNVERIFIED（指标有结算周期，0≠不健康）；基线必须取**播放触发前、同一进程**（cold launch 换 pid 会全量误报） |
| menu_items / settings_panel | step13 优先 view-hierarchy（bottom_bar + 三菜单键可见）；step14 官方 5 行（播放方式/弹幕设置/线路/全屏长按【OK】效果/更多，且无自动播放）；dump 文案硬断言兜底 | 不依赖截图；播放期 uiautomator 失明时走 dumpsys activity top View Hierarchy（tvhier.py）；通道不可用 → UNVERIFIED |
| live_square_anchors | step10 `10-livesquare.xml`：`live_square_title` / `live_group_rv` 含 `tv_group_name`（含首组「全部推荐」）/ `live_square_body` 内 clickable `card_root` 直播卡 | 结构锚点缺失 → FAIL；dump 通道不可用/解析失败/0 张卡 → UNVERIFIED（空态/接口数据未就绪），不判假 FAIL |
| home_clean_after | step10 收尾：BACK 退 LiveSquare，受检 BACK 关闭我的覆盖页（仅 dump 检出 mine_scroll/live_square_entry 时），3 次尝试确认 fg=MainActivity 且 dump 无覆盖页/退出弹窗 | dump/前台不可确认回到干净首页 → UNVERIFIED；残留 exit_cancel+exit_confirm 退出弹窗 → FAIL |
| live_playback_state | step11 PlayerActivity 视图树（`dumpsys activity top` / `_tvhier_live_state`）：有界轮询至起播就绪（每 3s，上限 `SWEEP_LIVE_READY_WAIT` 默认 30s）；仅显式错误或已加载后暂停/异常早退 | 就绪（live_info_block/tvLiveTitle 可见且 loading_scrim/center_state/iv_pause_center 不可见）→ PASS；显式错误/受限态或已加载后异常/暂停 → FAIL；超时仍 loading/缓冲 → UNVERIFIED（文案记实际 elapsed）；视图树不可用/未达 PlayerActivity → UNVERIFIED |
| live_bottom_bar_official | step11 DPAD_DOWN 唤出底栏（2 次尝试防 3s 自动隐藏）：bottom_bar 可见 + `btn_menu_live_square`/`btn_menu_danmaku`/`btn_menu_quality`/`btn_menu_watch_phone` 可见 + `btn_menu_settings`/`btn_icon_settings` 不可见 | 残留点播/非官方设置项或缺官方直播必要项 → FAIL；bottom_bar 未捕获/视图树不可用/未达 PlayerActivity → UNVERIFIED |
| region_manage_list | 09-region dump：region_manage_root / region_list_container / rv_region_manage 在场 + ≥1 个 tv_region_name 分类行 + 无 tv_page_title | 官方页仅列表内容区（无页标题）；dump 通道不可用 → UNVERIFIED |
| pixel_diff:* | 相邻截图 MEANDIFF ≥ 阈值（页面 2.0） | 仅非播放步骤；视觉变化证据 |
| region:* | 区域 stddev ≥ 1.5 | 启发式（搜索软键盘坐标换算），FAIL 需人工复核截图 |
| deep_text | dump 含全部期望文案 | 仅 --deep 的非播放步骤；dump 失败 → UNVERIFIED |

## 输出（round 目录）

```
/tmp/e2e-sweep/round-N/
├── NN-<slug>.png          每步截图（播放步骤仅留档——恒黑属预期）
├── steps-meta.tsv         每步元数据行
├── asserts/NN-*.tsv       每步断言明细（id / verdict / detail）
├── asserts/NN-crash-check.txt  每步 tvcrash 全文
├── logs/NN-*.log          每步设备操作转录
├── deep/NN*.xml           uiautomator dump
├── evidence/              健康检查 / app-base.apk 留档 / 安装时间 / logcat 探测 /
│                          dropbox 基线 / metrics 基线与每步快照 / 崩溃新增全文
├── results.jsonl          每步一条 JSON（流式追加）
├── ROUND_STATUS           仅污染中止时存在（INVALID_CONTAMINATED + 中止位置）
├── evidence/contamination-guard.txt  仅污染中止时存在（抢占现场 dumpsys）
├── summary.tsv            汇总
└── summary.json           机器可读全量汇总
```

stdout 每步一行 `RESULT\tround=...\tstep=...\tverdict=...`，正常轮末一行
`SUMMARY\t...`；污染中止轮**无 SUMMARY 行**，只有
`ROUND_STATUS\tround=...\tstatus=INVALID_CONTAMINATED\tstep=NN`（退出码 6）。

## 环境变量（均有默认值）

`TV_ADB_SERIAL=127.0.0.1:15555` · `SWEEP_ROUNDS_ROOT=/tmp/e2e-sweep` · `TV_LOCK_TIMEOUT=180` ·
`SWEEP_HOME_WAIT=6` · `SWEEP_SEARCH_WAIT=6` · `SWEEP_PLAYER_WAIT=25` ·
`SWEEP_LIVE_READY_WAIT=30` ·
`SWEEP_DIFF_PAGE=2.0` · `SWEEP_REGION_STD_MIN=1.5` ·
`SWEEP_DIRTY_KEYWORDS='INSTRUMENT|instrLog|instrument4003'`

## 安全铁律（巡检脚本已内置，人工复跑时同样遵守）

- **绝不点「退出登录」**（首页用户卡 btn_logout）——清登录不可恢复。
- 我的覆盖页（04，官方 VIP 中心）进入后**禁止任何 OK/CENTER**（只读防误触）；退出弹窗（17）**禁 OK**（确定=退出 App）。
- 分区管理（09）**只读**：不 OK 任何启停/排序项（持久改变首页 tab 配置，破坏幂等）。
- **绝不在插桩构建上出巡检结论**（00 步 DIRTY_BUILD 硬前提；插桩构建的行为≠App 真实行为）。
- 不 `adb install`（TCL 固件禁止）、不 `adb kill-server`、不触碰 emulator。
- 每轮 cold launch 起步 + 步骤间 ensure_home → 幂等可重跑；`--round-dir` 防混轮。

## 已知局限（如实记录）

- 03/04 气泡导航已改 dump 锚点（历史 fix：气泡行服务端数据驱动，静态序假设
  失效）；锚点缺失记 UNVERIFIED（入口不存在≠入口坏），不记假 FAIL。
- 11 直播卡片 dump 定位 `live_square_body` 内首个 clickable `card_root` 中心（源码级
  锚点；旧可点击文本启发式已移除）；dump 不可用/无卡回退盲键
  DOWN×3+CENTER（焦点路径推测）；首次卡片 tap 8s 未达重选卡重试一次，未达
  PlayerActivity 判 UNVERIFIED。直播播放态有界等待（`SWEEP_LIVE_READY_WAIT` 默认 30s）
  超时仍 loading/缓冲 → UNVERIFIED（文案记实际 elapsed）；初载期 paused 位可为 1，
  loading/center 仍可见时继续等待，显式错误/受限态或已加载后暂停/异常才 FAIL。
- 12 metrics 判据 0 条记录 ≠ 不健康（结算周期）；播放"正在动"无法直接证明，
  以解码会话出现为证据下限。
- 07 软键盘区域坐标为画布 1024x576 → 1920x1080 线性换算的启发式。
- 04 分步断言假设覆盖页顶部 VIP 卡在滚动 0 时在视口内（登录态数据驱动渲染）；
  顶部断言 FAIL 时先人工复核 04-overlay-top.png/dump 再定性（数据态 ≠ 必然缺陷）。
- 弹窗守卫 dump 不可用时 WARN 放行（交步骤断言裁决），不产生假 PASS。
- uiautomator dump 偶发不可用（tvdump rc=3）→ 相关断言降级 UNVERIFIED。
- APK 插桩扫描关键字清单须与当前验证插桩标记同步（SWEEP_DIRTY_KEYWORDS）。
- 官方 VIP 中心页（我的页）无「常用功能」区块与「关于我们」/「用户协议」入口 → 15/16 显式
  UNVERIFIED（AboutActivity / LegalTextActivity 当前无官方 UI 导航路径；AboutActivity 旧
  「检查更新」按钮 btn_about_update 已随官方化剥离）。
