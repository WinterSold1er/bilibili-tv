# BASELINE — redroid 模拟器 emulator-5556 基线勘察

勘察时间：2026-12-17（Asia/Shanghai）。所有命令显式 `adb -s emulator-5556`；
**全程未触碰 emulator-5554（redroid11）**；未卸载/未清数据/未发任何待机键。
本文件只记录**存在性与形态**，不含任何 token/SESSDATA/cookie 明文。

## 1. 系统与几何

| 项 | 实测值 | 命令 |
|---|---|---|
| 设备 | `emulator-5556` product=redroid_x86_64 model=redroid13_x86_64 | `adb devices -l` |
| Android | 13（SDK 33） | `getprop ro.build.version.release` / `.sdk` |
| 屏幕 | `Physical size: 1280x720` | `wm size` |
| 密度 | `Physical density: 240` | `wm density` |
| adb 权限 | `uid=0(root)`（含 input/log/sdcard 组） | `shell id` |
| 设计画布缩放 | `min(1280/1024, 720/576) = 1.25`，画布精确铺满全屏（无黑边、无系统栏） | ScaledLayout/UiScale 源码口径 + dump 实测 |

**坐标带实测**（物理像素，uiautomator dump）：气泡行 y≈24–64、tab 行 y≈79–125、
内容卡自 y≈146 起。工具链按 `scale=1.25` 从设计坐标换算（气泡带 ≤ 设计 y55、
tab 带设计 y55–110），不硬编码任何分辨率。

## 2. 已装 App 版本与签名

| 项 | 实测值 |
|---|---|
| versionName / versionCode | `0.10.0-beta` / `10010`（minSdk 21 / targetSdk 34） |
| firstInstallTime / lastUpdateTime | 2026-12-10 11:56:03 / 2026-12-12 05:32:58 |
| base.apk 路径 | `/data/app/~~QyhhMCLyNXmI2mmnWZAc9w==/com.wintersold1er.bilitv-T_IrC-mf15aIYBunP4u8Eg==/base.apk` |
| base.apk sha256 | `144d904acecb42721b595d694f1407680d014b4d16a5d37bc33fbe745a60b0d0` |
| 构建洁净性 | `CLEAN`：5 dex + resources.arsc + .so 扫描 `INSTRUMENT\|instrLog\|instrument4003\|FAULT-INJECT` 无命中 |

## 3. 登录态（仅存在性，不读取明文）

- `/data/data/com.wintersold1er.bilitv/shared_prefs/bilitv_auth.xml` 存在
  （1518 字节，mtime 2026-12-11 20:49；冒烟轮后 mtime 不变）。
- 键名清单（仅 name 属性）：`bili_jct / dede_user_id / face / raw_cookie / sessdata /
  sid / uname / vip_due_date / vip_status / vip_type` —— 凭据键齐全。
- **uname = `lsCoco`**（`<string name="uname">` 元素文本，非敏感）。
- 冒烟巡检结束后复核：文件 mtime 未变、uname 仍在、前台回到 MainActivity。

## 4. 证据通道形态（与 TCL 电视的关键差异）

| 通道 | 实测状态 | 备注 |
|---|---|---|
| logcat | **可用** | 阳性对照：`log -t TAG` 注入 → `logcat -d -s TAG` 读回成功（TCL 固件此路径被阻断） |
| dropbox | 可用 | `Drop box contents: 148 entries`；目标包条目 0（轮初基线） |
| media.metrics | 可用 | `Metrics gathering: enabled; Since Boot: Submissions: 17913` |
| uiautomator dump | 可用 | 首页 120 节点 / 关于页 17 节点；**root `<hierarchy>` 节点无 bounds 属性**，子节点均有 |
| screencap | 可用 | 完整 1280x720；暗色主题页 mean≈4.7 / stddev≈23.5（有内容，非黑屏）；播放中亦可拍真实画面 |
| 网络 | 可达 | `ping -c 1 -W 3 api.bilibili.com`：0 丢包，rtt≈0.33ms |

**前台信号字段形态（Android 13 适配点）**：本 redroid13 **没有 `mResumedActivity` 字段**。
可用信号：`dumpsys window → mCurrentFocus=Window{... pkg/.Activity}`（首选）、
`dumpsys activity activities → topResumedActivity / mFocusedApp`（兜底）。
工具链 `fg_activity()` 按此优先级回退（smoke-1 曾因只查 mResumedActivity 而 cold_launch 假 FAIL，
smoke-2 起修复）。另注意 mCurrentFocus 的类名是**全限定**形态
（`com.wintersold1er.bilitv/.MainActivity`），与 Manifest 相对简写需归一比较。

## 5. 首页真实锚点（2026-12-17 dump 实测）

- 气泡行（服务端数据驱动）：`搜索 / 直播 / 个人中心 / 购买超大` —— **无「历史/收藏」气泡**
  （与 TCL 实测一致：该气泡仅静态兜底分支存在；step 03 在此数据态下应记 UNVERIFIED）。
- tab 行：`首页 / 在追 / 蓝色星球3(图片tab) / 精选 / 推荐(selected=true) / 影视 / 动画 /
  TV专享 / 蓝色星球3 / 频道 / 番剧 / 国创` + 行尾「分区管理」入口（item_region_tab，
  需右滚到端）。默认选中 = 推荐。
- 内容卡：iv_cover/tv_title/tv_source/iv_marker（时长）结构；右侧为纯静态氛围背景层
  （preview_ambient/ambient_bg_cover/ambient_shade，无「查看详情」假入口）。
- resource-id 可用锚点：`bubble_server`（根节点 content-desc=文案）、`bubble_text`、
  `tab_title`/`iv_title`、退出弹窗 `exit_cancel`+`exit_confirm`（dialog_exit_confirm.xml 专用）、
  histfav rail 文案「历史记录/我的收藏」、收藏文件夹 `folder_root`/`tv_folder_title`/
  `tv_folder_count`（`%d 个内容`）。
- 搜索页软键盘：KeyboardView 6×6 键，设计坐标 x 51–297.5 / y 221–470 → ×1.25 物理
  64–372 / 276–588；dump 中键位字符节点包围盒实测 (64,276)-(373,588)，与换算一致。
  搜索页静态区文案「综合/默认排序」、动态区「猜你想搜/热门搜索」当日均在屏。

## 6. 工具链冒烟结果（真实运行摘要）

| 轮次 | 步骤 | 结果 |
|---|---|---|
| /tmp/emulator-e2e-smoke-1 | 00,01,07,15 | 00 FAIL（harness bug：A13 无 mResumedActivity → cold_launch 假 FAIL）——已修复，此轮如实留档 |
| /tmp/emulator-e2e-smoke-2 | 同上 | 01/07/15 FAIL×3（harness bug：组件名相对/全限定形态不归一 → activity 假 FAIL）——已修复 |
| /tmp/emulator-e2e-smoke-3 | 同上 | **4/4 步全 PASS，exit 0**（00=11 断言、01=4、07=6、15=5；收尾前台 MainActivity） |
| /tmp/emulator-e2e-smoke-4 | --only 01 + --baseline smoke-3 | 00+01 全 PASS、无新增缺陷、exit 0（--baseline 链路验证） |
| /tmp/emulator-e2e-smoke-10 | 00,01,07,15（H1–H8+reviewer-4 修复后） | **4/4 步全 PASS，exit_code=0 同源**（00=11 断言、01=4、07=7、15=5）；设备锁实测：轮中第二实例 → rc=2「设备被其它巡检占用」（含持有者 pid/serial/时间），E2E_LOCK_WAIT_S=2 等待语义生效；锁轮末释放，summary.json device_lock 字段落档 |
| /tmp/emulator-e2e-smoke-11 | --only 08（H8 验证） | 00 PASS；08 FAIL（疑似缺陷候选，非 harness）：search_input_onscreen PASS（keyword 'mv' ENTER 前上屏实证）、activity PASS（停留 SearchActivity）；**搜索结果接口失败**——截图右侧「加载失败，按确定重试」，pixel_diff MEANDIFF=0.898<1.5 如实 FAIL；logcat 实证 `D/SearchActivity: GET .../search/type?keyword=mv&page=1` 已发出而 suggest/square 接口正常（联想词已更新为 mv 系）；证据 08-search-failure-logcat.txt + 双截图 |
| /tmp/emulator-e2e-smoke-12 | --only 08 复跑（间歇性判别） | 08 同签名 FAIL（MEANDIFF=0.889）；两轮 after 截图近逐像素一致（meandiff=0.085）——**search/type 失败当前为确定性复现（2/2 干净环境），非间歇**；标记「疑似 App/接口缺陷待正式轮确认」，未改 App 代码 |
| /tmp/emulator-e2e-smoke-13-fix5a | --only 13（H3 保活修复验证 #1） | **00+13 全 PASS，exit 0**；13=menu_items/menu_vod_form/activity/no_new_crash 全 PASS（P4/F0/U0，唤出轮次 1）；保活日志 `2×DPAD_UP(间隔 1.0s，覆盖截图+dump 3.0s)`；dump 32458B 含全菜单 rid（btn_menu_next/speed/settings + tv_menu_quality_label='720P 高清'/tv_menu_speed_label='倍速 1.25x'）；截图实拍控制条在屏与 dump 一致；收尾前台 MainActivity、uname=lsCoco、auth mtime 不变 |
| /tmp/emulator-e2e-smoke-13-fix5b | --only 13（H3 保活修复验证 #2） | **00+13 全 PASS，exit 0**（同签名复现：P4/F0/U0 轮次 1；保活 2×DPAD_UP 覆盖 3.0s；dump 32561B 同 rid/label 命中）——step13 稳定 PASS 2/2；对照 round-001：同步骤 3 轮 dump 全 miss（dump ~5s > 3s 自动隐藏，8051B 收起形态） |
| /tmp/emulator-e2e-smoke-14 | --only 12,13,14（reviewer-8 三缺陷修复后） | 00 P(11 断言)/12 U(P4F0U1)/13 U(P2F0U2)/14 **P**(P4F0U0)，overall=UNVERIFIED exit 0；12 playback_screens=U：真实播放卡顿（logcat 切片 `playback stalled, no backup; refetch playurl`×2→`retries exhausted`→`player error: 播放持续卡顿` + BUFFERING×28，复现 2/2——疑似 App/接口缺陷候选，待 Lead 判定）；13 dump 通道 6 连败（12-14s/次：播放器卡顿期 uiautomator 无法达 idle；20:45:26 起恢复，exitdlg 44KB 命中）；14 控制条+设置面板全 PASS（**step14 复用 _open_menu_and_dump 实机验证**：轮次 1 命中，保活 3× 覆盖 4.0s）；保活计数全诚实（24/23/24/3 尝试=成功，新格式 `N×DPAD_UP(尝试 N，间隔 1.0s，覆盖…)`） |
| /tmp/emulator-e2e-smoke-14b | --only 12,13,14 复跑（可复现性判别） | 同签名复现：12 U（卡顿 logcat 证据同上）/13 U（dump 6 连败）/14 **P**(P4F0U0：轮 1 dump 通道 2 连败→轮 2 31327B 命中——H3 多轮重试兜底实证；保活 24/24+9/9 尝试=成功)——12/13 U 为环境/数据态（复现 2/2，非保活/harness 缺陷；不伪造 PASS） |
| /tmp/emulator-e2e-smoke-13-r8 | --only 13 隔离（step13 新代码实机验证） | **00+13 全 PASS，exit 0**（13=P4F0U0：menu_items label='720P 高清'/menu_vod_form/activity/no_new_crash；保活 `2×DPAD_UP(尝试 2，间隔 1.0s，覆盖截图+dump 3.0s)`；dump 32495B 轮次 1 命中）——隔离判别：step13+新保活代码实机 PASS，组合跑 13 U 系 12 前置卡顿连锁（UI 忙→uiautomator idle 失败），非新代码回归 |

自测：`pngstat.py --selftest` 12/12；`run_round.py --selftest` 246/246（合成夹具；
含 H1 锁争用/释放、H2 弹窗取消复验、H3 菜单文案与形态判别、H4 加载态黑帧分流、H5 卡片
未达留证、H6 VOD 形态探针、H7 切片命令、H8 上屏校验、metrics 时间戳指纹/无损 kv、
pidof 静默重试等新增用例）。reviewer-5 五条实质缺陷（H1 幂等释放契约/H4 重试轮状态
分支顺序/H5·H12 时序竞态+静默省略/H6 整页文案污染形态判据/H8 任意节点兜底）修复后
新增 22 条 R5 判别性用例（185→207）：H1 同一 fh 重复释放不抛且可重获（旧恒真
`expect(..., True)` 已废除）、H4 重试轮 dump=None → UNVERIFIED、H5/H12 单次 fg 门控
（到达后秒退/fg 变空 → 播放/形态/metrics 显式 UNVERIFIED，步骤非 PASS）、H6 菜单/形态
判据 rid 口径（标题含「倍速/直播广场」且菜单未唤出 → 不 PASS；设置 tap 锚定
btn_menu_settings rid）、H8 空输入框+页面无关节点含 mv → FAIL（兜底已删）。
round-001 step13 根因修复（worker-fix-harness-5）新增 11 条 H3(ka) 保活用例
（207→218）：保活键=DPAD_UP(19) 非副作用键（两态语义，reviewer-8 修正：menuVisible
期间=moveMenuFocusVertical 纯焦点移动；菜单隐藏态=onKeyDown DPAD_UP 分支调
showMenu() 重新唤出控制条——对保活属正向兜底而非副作用，不得笼统称「恒纯焦点移动」）、间隔<3s 自动隐藏、tick 单发恰一次
keyevent 19、循环注入计数确定（3 发即停）、tick 抛错吞错停止、_open_menu_and_dump
集成 A（第 1 轮收起形态 miss→第 2 轮命中、保活键真实发出、全程键集合⊆{20,19}）
与集成 B（dump 全失败→ok=False 用满轮次、保活仍发出）。判别性验证：保活循环
空转→3 条 BAD（rc=1）；保活键改 OK(23)→4 条 BAD（rc=1）——非恒真。
reviewer-8 三缺陷修复（worker-fix-harness-6）新增 28 条 R8 判别性用例
（218→246）：R8-1 保活键走 shr 结构化通道的真实失败语义（FakeDev.shr_override
注入 CmdResult(rc=1)/timed_out=True，非直接抛异常替身；循环 attempts/success
分开统计、WARN 含原因+计数）；R8-2 interval（0/负/≥3/非数字/nan/inf →
RoundError，0.02 软下限不拒绝）与 attempts（0/负/11/2.5/字符串/bool →
RoundError；1/10 边界合法）+ _open_menu_and_dump 入口 tripwire 校验（拒绝先于
任何设备接触）；R8-3 tick 超时 2s<join 宽限 5s 常量不变式、实时计数中途读
（线程未返回 success≥2 且 attempts-success≤1）、慢 tick+短 join 注入
（join 超时 WARN 二次宽限、返回后不再发新键、计数行按读取时刻如实记录）。
判别性回填验证（/tmp 副本逐一回填旧语义）：B1 tick 回退 Device.sh 吞失败→
2 条 tick BAD + 失败通道循环空转不止（旧缺陷本体，timeout 杀 rc=124）；
B2 回退区间校验→12 条 BAD（234/246）；B3 回退 join/stats 旧语义→4 条 BAD
（242/246，含「计数行记 0」旧形态实证）——新用例真实可判别，非恒真。
**判别性验证**：五个旧缺陷逐一回填 /tmp 副本后对应 R5 用例均 BAD（rc=1）——
新用例真实可判别，非恒真。`py_compile` 通过。serial 守卫实测：`--serial emulator-5554` /
任意其它值 → 退出码 2 拒绝。

冒烟后设备状态：App 在 `MainActivity` 前台，登录态（uname=lsCoco）完好，bilitv_auth.xml
凭据键齐全。
