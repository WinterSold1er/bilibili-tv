# Phase 2c 补充实测 — round-023（E2E 23 步之后，2026-12-23 05:27–05:31 CST）

> 范围：E2E 之后顺序补充实测新功能。**未改源码/测试/工具链，未卸载/pm clear/清数据/退出登录，未发 KEYCODE_POWER**。
> 所有 adb 均带 `ANDROID_ADB_SERVER_PORT=5041`，shell `uid=0(root)`。
> dumps/截图在 `evidence/phase2c-dumps/`（01–17）。本文只记录观测到的真实结果；
> **发现 1 个真缺陷（HelpFeedback type1 反馈渲染崩溃）**，见 §2.1；WatchLater Mine 入口不可达原因见 §1。
> E2E 的 `summary.json`/`defects.json`（23 步，0 缺陷）未改动——补充实测缺陷不在 23 步断言覆盖内。

## 1. 稍后再看（WatchLater）

### 1.1 Mine 容器：不可见，无法经 Mine tap 进入（数据态/凭据态，非点击失败）

- 代码确认：`MineActivity` 绑定 `R.id.container_watch_later`（布局 `activity_mine.xml`，
  标题 `@string/watch_later`「稍后再看」，`clickable/focusable=true`，初始 `visibility=gone`）；
  点击走 `bindForwardingClick` → `MinePageLogic.isLoggedIn(AuthSession.isLogin(), TvAuthStore.isValid())`
  （`webLogin || tvValid`）→ 未登录 `LoginActivity` / 已登录 `WatchLaterActivity`。
- 实测：直启 `MineActivity`（05:27，dump `01-mine-initial.xml`，前台 MineActivity，`name=lsCoco`），
  DPAD_DOWN×6 滚动（`02-mine-scrolled.xml`，setting grid 齐备）后等待 5s 再复 dump
  （`03-mine-after-wait.xml`）：**`container_watch_later` / `watch_later_title` / `watch_later_description`
  三个节点均不存在**（其余容器收藏/最近常看同样缺失）。
- 原因（代码链 + 设备键名核查）：`MineActivity.loadData()` 仅当
  `TvAuthStore.isValid()`（`bilitv_tv_auth.xml` 有非空 `access_key` 且未过期）时才请求
  `fetchWatchLater`；设备该 prefs **只有 `tv_local_id` 键、无 `access_key`**（仅查键名，未读值），
  故 `hasKey=false`、容器请求从未发出、保持布局初始 GONE。容器可见性还需
  `MinePageLogic.containerVisible(count>0)`。即：**当前登录态是 web cookie（`bilitv_auth.xml` 有 `uname=lsCoco`），
  无 TV access_key，Mine 容器行整体不渲染**——不是「稍后再看」入口坏，而是凭据态下容器不出现。
  因此本轮**未发生 Mine→tap→WatchLater/Login 的跳转**，入口路由未通过 Mine 实测验证（记录为未验证，非 PASS）。

### 1.2 WatchLaterActivity 页面级直启：列表正常加载

- 直启 `WatchLaterActivity`（进程已由 Main 初始化，05:28），等 2s 后 dump `04-watchlater-direct.xml`：
  前台 `WatchLaterActivity`；标题 `watch_later_title`「稍后再看」`[91,27][208,71]`；
  `watch_later_grid` `[64,71][1216,648]` 下 **2 个卡片**（`tv_title`×2）：
  「只接受预定！空运食材！私房重庆火锅值得来吃吗？【凭啥这么贵ep89-青川·山城老火锅工作室】」
  （王师傅和小毛毛）、「带你步入6分钟无敌领域，深度解析拒绝者puck对线AQ女王…」（陈天宇_Cty）；
  `state_view`/`state_text`/`retry_button`/`state_progress` 均不在 dump（状态覆盖层隐藏，非 loading/空态/错误态）。
- logcat：`BiliTV.WatchLater: page 1 ok: cards=2, total=2, hasMore=false`。
  （页面走 Cookie 通道，不依赖 TV access_key，故能出数据；与 §1.1 容器不请求不矛盾。）
- BACK → 直接回 `MineActivity`（05:28）。无崩溃（本节）。

## 2. 帮助与反馈（HelpFeedbackActivity，type1 / type3）

### 2.0 进入与 tabs 全量读出

- 正常路径进入：MainActivity → MineActivity（DPAD_DOWN×6）→ tap setting grid「帮助与反馈」
  `[488,345][618,384]` 中心 (553,364) → 前台 `HelpFeedbackActivity`（dump `14-help-via-mine.xml`）。
  （注：进程冷态直启 HelpFeedbackActivity 会崩 `Prefs.init(Context) 未调用`——见 §2.3，
  故一律经 Main 初始化后进入；这也是 E2E step 19 的路径。）
- `help_tabs` 渲染 **8 个 tab**（`help_tabs` 8 个子项，逐字读出）：
  1. 快捷反馈（type1 反馈，见 §2.1）
  2. 会员问题
  3. 会员转移
  4. 登录问题
  5. 播放问题
  6. 投屏问题
  7. 其他问题
  8. 联系客服（type3 客服，见 §2.2；父容器 bounds 仅 `[1255,141][1260,188]`，右缘被裁切，文字节点 `[1255,145][1260,183]`）
- 初始自动选中 tab 0「快捷反馈」即触发 §2.1 异常，页面落「加载失败，请重试」+「重试」按钮
  （`help_status`/`help_retry`，dump `05/06/14-help-*.xml`）。

### 2.1 type1「快捷反馈」反馈展示：**缺陷 — 渲染抛 IllegalArgumentException，手动点选致进程崩溃**

- 首屏自动选中 tab 0 时 logcat（05:28:39）：
  `E HelpFeedbackActivity: render help tabs crashed` /
  `java.lang.IllegalArgumentException: column indices must be positive.` /
  `at android.widget.GridLayout.handleInvalidParams(GridLayout.java:861)` …
  `at com.wintersold1er.bilitv.HelpFeedbackActivity.renderFeedback(HelpFeedbackActivity.java:365)`
  `at …renderContent(HelpFeedbackActivity.java:300)` `at …selectTab(HelpFeedbackActivity.java:249)`
  `at …$1.onSuccess(HelpFeedbackActivity.java:135)` —— 该路径被 onSuccess 的 try/catch 兜底为
  `showEmpty(help_load_failed)`「加载失败，请重试」，**未进入反馈展示页**（6 分类/引导文案/双 QR 均未出现）。
- 按「重试」一次（tap `help_retry` (690,518)，05:29:11）：**同一异常复现**（logcat 第二条
  `render help tabs crashed` + `column indices must be positive.`），仍停留在加载失败态（dump `07-help-after-retry.xml`）。
- **手动点选 tab 0（DPAD_CENTER，焦点在首 tab）→ 未捕获异常，进程崩溃**（05:29:48，`logcat -b crash`）：
  `FATAL EXCEPTION: main` / `Process: com.wintersold1er.bilitv, PID: 395` /
  `java.lang.IllegalArgumentException: column indices must be positive.` /
  `at …HelpFeedbackActivity.renderFeedback(HelpFeedbackActivity.java:365)` … `at …selectTab(…:249)` …
  `at …lambda$renderTabs$1…(HelpFeedbackActivity.java:220)`（onClick 直调 selectTab，无 try/catch）。
  dropbox 新增 `data_app_crash@1797974988400.txt`（21:29 UTC）。前台随后回到 MineActivity。
  **结论：type1 反馈展示版本轮 FAIL（真缺陷），6 分类/引导/双 QR 未能验证。**
  根因定位：`renderFeedback` 给 GridLayout 子项构造
  `new GridLayout.LayoutParams(GridLayout.spec(-1, 1f), GridLayout.spec(-1, 1f))` 时 GridLayout 拒绝该参数
  （本轮未改源码，仅记录证据与堆栈行号）。

### 2.2 type3「联系客服」客服展示：PASS

- tap 末 tab「联系客服」父容器 (1257,164)（05:31，dump `16-help-kefu-tap.xml`，前台仍 HelpFeedbackActivity）：
  - `help_kefu_title`「联系客服」`[100,225][230,274]`；
  - `help_kefu_device_info` 4 行：`设备型号：redroid14_x86_64` / `设备ID：XX14EA3F688B144514BFC785C820285922` /
    `MID：-` / `当前版本：0.10.0-beta`；
  - `help_kefu_qr` ImageView 在场 `[100,486][400,645]`（二维码图片已渲染，见截图 `16-help-kefu-tap.png`）；
  - `help_kefu_qr_text`「扫码反馈问题」与 `help_kefu_feed_link`「客服链接：https://i0.hdslb.com/…/OqtNcrxgDt.png」
    节点在屏外（bounds y=645，uiautomator dump 跳过不可见子节点，logcat AccessibilityNodeInfoDumper 留有原文证据）。
  - 对照 QA tab（tap「会员问题」337,164，dump `15-help-member.xml`）：5 个 `help_qa_question` 正常渲染，证明 tabs/内容分派本身可用，问题仅在 type1。

### 2.3 过程性崩溃（测试手法，非用户路径）

- 补充实测中曾在进程冷态 `am start HelpFeedbackActivity`（上一进程已崩）：`Unable to start activity … IllegalStateException: Prefs.init(Context) 未调用`
  （05:30:09，dropbox `data_app_crash@1797975009358.txt`）。属直启首 Activity 绕过 Main 初始化所致，
  经 Main→Mine→grid 正常路径进入不复现。记录备查，不计为 App 缺陷；但本轮 dropbox 共新增上述 2 个崩溃文件
  （1 个真缺陷 + 1 个直启手法），E2E 23 步期间 dropbox 增量仍为 0→0（见 REPORT §3）。

## 3. 收尾

- BACK：HelpFeedback → MineActivity → MainActivity（05:31，dump `17-final-main.xml`）。
- 终态：前台 `com.wintersold1er.bilitv/.MainActivity`；`uname_count=1 / uname_value=lsCoco`；
  `firstInstallTime=2026-12-18 04:02:31` 不变；`lastUpdateTime=2026-12-22 21:16:30`；
  设备 base.apk sha256 与本地一致（`4a78a378…`）；见 `evidence/00-final-state.txt`。
