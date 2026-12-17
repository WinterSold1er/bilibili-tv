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
- 内容卡：iv_cover/tv_title/tv_source/iv_marker（时长）结构；右侧 ambient_jump_text「查看详情」。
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

自测：`pngstat.py --selftest` 12/12；`run_round.py --selftest` 207/207（合成夹具；
含 H1 锁争用/释放、H2 弹窗取消复验、H3 菜单文案与形态判别、H4 加载态黑帧分流、H5 卡片
未达留证、H6 VOD 形态探针、H7 切片命令、H8 上屏校验、metrics 时间戳指纹/无损 kv、
pidof 静默重试等新增用例）。reviewer-5 五条实质缺陷（H1 幂等释放契约/H4 重试轮状态
分支顺序/H5·H12 时序竞态+静默省略/H6 整页文案污染形态判据/H8 任意节点兜底）修复后
新增 22 条 R5 判别性用例（185→207）：H1 同一 fh 重复释放不抛且可重获（旧恒真
`expect(..., True)` 已废除）、H4 重试轮 dump=None → UNVERIFIED、H5/H12 单次 fg 门控
（到达后秒退/fg 变空 → 播放/形态/metrics 显式 UNVERIFIED，步骤非 PASS）、H6 菜单/形态
判据 rid 口径（标题含「倍速/直播广场」且菜单未唤出 → 不 PASS；设置 tap 锚定
btn_menu_settings rid）、H8 空输入框+页面无关节点含 mv → FAIL（兜底已删）。
**判别性验证**：五个旧缺陷逐一回填 /tmp 副本后对应 R5 用例均 BAD（rc=1）——
新用例真实可判别，非恒真。`py_compile` 通过。serial 守卫实测：`--serial emulator-5554` /
任意其它值 → 退出码 2 拒绝。

冒烟后设备状态：App 在 `MainActivity` 前台，登录态（uname=lsCoco）完好，bilitv_auth.xml
凭据键齐全。