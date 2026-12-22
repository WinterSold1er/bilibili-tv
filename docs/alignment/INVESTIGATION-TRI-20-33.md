# 调查：BACKLOG needs_verify 类 TRI-20/21/22/23/24/25/28/32/33 官方一手取证

- 调查人：worker-investigate-verify-p5（只写调查文档，未改 app/、测试、scripts）
- 取证口径：官方资产 `/home/csy/Downloads/tv-bili/ibili-spec/decoded/`（smali/layout/values/assets）
  与当前源码 `app/src/main/java/com/wintersold1er/bilitv/**` 逐行核对。
  app 侧先用 vectr MCP 检索；decoded 在工作区索引之外，vectr 无索引，故降级
  用 grep/read 直接取证（已说明原因）。
- 判定口径：**确定结论** = smali/JSON/values 有直接行证据；**无法证实** =
  decoded 内搜不到对应调用点/形态，不臆测官方行为。

---

## TRI-21 Main BACK 退出路径 500ms 去抖 + 回选中 tab

**结论：确定结论（官方有去抖与回选中 tab；app 的回顶/退出语义已分层实现，
500ms 去抖在 app 退出弹窗路径上多余——isShowing 守卫已等价防双弹；
“回选中 tab”分支在 app 架构下无对应场景）。建议：不改代码，仅记录差异。**

证据：

- 官方 `smali_classes5/com/xiaodianshi/tv/yst/ui/main/MainActivity.smali:8394-8425`
  `onBackPressed`：`ServerClock.now()` 与字段 `y`（:296 声明）之差
  `< 0x1f4`（500ms）直接 `return-void`；否则写回 `y`。
- 同文件 `:8440-8599`：`MainFragment.W1()`（FixedViewPager）`getCurrentItem()`
  与 `MainFragment.N1()`（选中 tab）比较，不一致 → `setCurrentItem(N1(), false)`
  回选中 tab（:8560-8580 附近 cond_a）；一致 → `t1()`（:4897-4930：未登录走
  `Q0()`，已登录 `HalfLogin171.jumpHalfLoginIfNeeded`，即退出/半登录流程）。
- app `MainActivity.java:1894-1911` `handleBackKeyExit`：`exitDialog.isShowing()`
  守卫后弹 `ExitConfirmDialog`，无 500ms 去抖、无 `lastBack`（全仓 grep 无命中）；
  `onKeyDown` BACK 与 `onBackPressed()`（:1917-1920）共用 `handleBackNavigation`
  （:1830 起）：覆盖页关闭 → tab 行隐藏恢复 → `decideBackAction`（:1810-1819）
  内容区持焦 `GO_TOP` / 顶栏持焦 `EXIT`。即 app 已有官方 dispatch
  `cond_24`（smali:3906-3940：`f2()` 为假 → `IMainPagerFragment.go2Top()` 并消费）
  的分层等价。
- app 无 ViewPager，tab 切换即时切页，无“ViewPager 当前项 != 选中 tab”状态，
  故回选中 tab 分支无对应物（BACKLOG 原备注属实）。

建议修复：无。快速双按 BACK 时第二次命中 `isShowing` 守卫只弹一次；
弹窗关闭后 500ms 内再按属新一次退出确认，与官方“500ms 内吞掉第二次”行为
差异仅在“弹窗已关 + 500ms 内再按”这一窄窗口，风险低。如要逐字对齐，
可加 `SystemClock.elapsedRealtime()` 500ms 去抖，但会与已实现的分层
GO_TOP/EXIT 计数语义叠加，需真机回归，收益不抵风险。

风险：低。误判点：官方去抖是 onBackPressed 层，app 的去抖等价点在弹窗层，
二者时序不同；真机连按复现已由弹窗守卫覆盖，未见双弹报告。

---

## TRI-22 播放器双按 BACK 退出窗口 3000ms vs 官方 double_back_exit_play

**结论：确定结论——官方窗口是 5000ms（0x1388），不是 3000ms；app 3000ms
偏短，需对齐常量。**

证据：

- 文案：`res/values/strings.xml:266` `double_back_exit_play=再次按返回键退出播放`
  （app 已对齐）。
- 唯一真实调用点（`sget ...->double_back_exit_play:I`，其余命中均为
  `Lbl/*` 的 `R$string` 字段定义）：`smali_classes6/bl/u91.smali:55-101`
  （`ExitToastWidget.kt`，`createContentView` 把文案设进 toast TextView）。
- 退出判定在 `smali_classes6/bl/t91.smali:2342-2474`（`ExitToastService.onBackPressed`）：
  首次 BACK → `l0(true)` 显示 ExitToast 并写 `i = elapsedRealtime()`，
  返回 false（继续冒泡）；第二次 BACK 且 toast 仍 `isShowing` 且
  `|now - i| < 0x1388`（= 5000ms，:2450）→ `hide(true)` 并返回 true（消费）；
  窗口外/未显示 → 重新 `l0` 提示。toast 自动消失亦为 `0x1388`（:2291
  `postDelayed`）。`0x2710`（10000，:2324）为另一时序（非退出窗口）。
  注：官方语义是“窗口内二按收 toast 后由后续处理退出”，并非本 app 的
  “窗口内二按直接 finish”，但窗口时长口径明确为 5000ms。
- app `PlayerActivity.java:205` `EXIT_BACK_HINT_WINDOW_MS = 3_000L`，
  `handleExitBackKey()`（:8559-8570）：`now - lastExitBackHintAt <= 3000`
  时 `finish()`，否则出提示并写时间戳。

建议修复：`EXIT_BACK_HINT_WINDOW_MS` 3000 → 5000，并同步单测窗口边界
（4999/5000/5001ms）；语义差异（官方二按收 toast 后继续退出流程 vs app
二按直接 finish）如要逐字对齐需重构 ExitToast 层——建议只对齐窗口常量，
语义差异登记在案（BACKLOG 备注：app 已有“首按提示、二按退出”两键语义）。

风险：中低。改常量后真机边界需复核；语义未对齐前不要声称“与官方一致”。

---

## TRI-23 首页 MENU(0x82) 分发

**结论：确定结论——官方 MainActivity / MainFragment 无 0x82(MENU) 分支，
首页按 MENU 无官方行为；app 无需处理。**

证据：

- `smali_classes5/com/xiaodianshi/tv/yst/ui/main/MainActivity.smali`：
  `__Ghost$Origin$dispatchKeyEvent`（:3281-3944）分支表只含
  `0x4`(BACK)/`0x8`(DPAD_LEFT)/`0xa`(DPAD_RIGHT)/`0x13`(DPAD_UP)/
  `0x14`(DPAD_DOWN)/`0xc` 等，无 `const/16 ... 0x82`（grep -c = 0）；
  `dispatchKeyEvent`（:6715）仅转发 Hook。
- `smali/com/xiaodianshi/tv/yst/ui/main/MainFragment.smali`：`0x82` 命中 0。
- 全 `ui/main/` 下 `0x82` 命中仅在 `ChildrenSettingActivity`、
  `DynamicFragment` 等子页（非首页主分发），与首页无关。
- app `MainActivity.java` grep `KEYCODE_MENU` 无命中（BACKLOG 原状属实）。

建议修复：无。登记为已对齐（官方亦无处理），关闭。

风险：无。run-001 F014“无可见状态变化”与官方一致。

---

## TRI-24 历史/收藏页 BACK 回顶

**结论：确定结论——官方 HistoryFavActivity 的 BACK 只有“fakeView 持焦时
requestDefaultFocus、否则 super→finish”，无 go2Top/scrollToPosition(0)；
go2Top 是 IMainPagerFragment（首页各页）专属接口。app HistFavBase
当前行为与官方等价（收藏夹内 BACK 关文件夹后 finish），无需补回顶。**

证据：

- `smali_classes5/com/xiaodianshi/tv/yst/ui/historyfav/view/HistoryFavActivity.smali:962-1010`
  `onBackPressed`：`fakeView.hasFocus()` 为真 → `requestDefaultFocus` 并返回；
  否则 `super.onBackPressed()`。无 `go2Top`/`scrollToPosition` 调用。
- `ui/base/BaseActivity.smali:874-881` `onBackPressed` → `backProcess$default`
  （即默认退出路径）。
- `ui/main/content/IMainPagerFragment.smali:47` `go2Top()` 为首页 pager
  接口方法；`MainRecommendFragment.smali:2113-2150` 的 `go2Top()` =
  `scrollToPosition(0)` + `onScrollTop` + `go2Title` + `showTab`。
  historyfav 树内 `go2Top` 命中 0；`HistoryFeedFragment.smali:570` 的
  `scrollToPosition` 在 `K1()` 数据刷新回调中（非 BACK 路径）。
- app `HistFavBase.java:233-239`：`KEYCODE_BACK && MODE_FAV && inMediaLevel`
  → `closeFolder()`，其余 `super.onKeyDown` → finish。与官方等价。

建议修复：无。BACKLOG 建议的“补回顶”不成立——官方历史页亦不回顶。

风险：低。若后续产品口径要“深滚后先回顶”，属新增功能而非对齐，须单独立项。

---

## TRI-25 登录方式：账号密码 / 康佳通行证 / 忘记密码

**结论：确定结论（分层）——官方登录页确实有三模式（扫码 / 短信 / 账号密码），
但“康佳通行证登录”“忘记密码”“请输入登录密码”三个 strings 在 decoded
smali 中无任何 `sget` 调用点（仅 R 字段定义），属遗留/未接线字符串；
app 现行 TV 扫码-only 是有据可查的裁剪（LoginActivity 类注释明示），
SmsAuthClient 在 HEAD 仍存在但已无调用方。建议：保持扫码-only，记录差异；
不恢复账号密码/康佳/忘记密码，除非 Lead 明确改产品决策。**

证据：

- 官方三模式：`smali_classes6/com/xiaodianshi/tv/yst/widget/LoginAdapter.smali:69-121`
  依次构造 `LoginMode`：`login_qr` + `LoginType.QR`（:81-85）、
  `login_phone_number` + `LoginType.SMS`（:98-100）、`login_account` +
  `LoginType.ACCOUNT`（:115-121）。
- 账号密码 UI：`smali_classes6/com/xiaodianshi/tv/yst/widget/AccountView.smali:564`
  `login_account_username_tips`、`:705` `login_account_password_tips`；
  `res/values/strings.xml:423` `login_account=账号密码登录`、`:432-433`
  `请输入密码` / `请输入手机号或邮箱`。
- 康佳/忘记密码：`res/values-zh-rCN/strings.xml:30-33`
  `account_forget_button=忘记密码`、`account_passport_button=康佳通行证登录`、
  `account_password_tip=请输入登录密码`（`res/values/strings.xml:55-60` 同名）；
  全 decoded smali 中 `->account_forget_button:I` /
  `->account_passport_button:I` / `->account_password_tip:I` 的 `sget`
  命中为 0（仅 `Lbl/*` 的 R 字段定义）——无实现接线。
- app：`LoginActivity.java:31-46` 类注释明示“仅保留官方 TV 端扫码登录”
  （passport-tv-login/qrcode/auth_code → ZXing 渲染 → 3s 轮询）；
  `SmsAuthClient.java` 在 HEAD 仍跟踪，但 `grep -rln SmsAuthClient
  app/src/main/java` 无命中（无调用方，孤儿文件）；`LoginActivity` 无
  密码/短信入口。

建议修复：保持现状。差异登记：官方有 SMS/账号密码模式（app 未接线）；
康佳通行证/忘记密码在官方 decoded 中亦无实现（strings 遗留），不值得恢复。
如 Lead 要求对齐 SMS/账号密码，需新建登录模式切换 + AccountView 等价 UI，
属功能新增而非缺陷修复，应另立任务并先定短信签名/账号接口口径。

风险：中（产品决策风险，非代码风险）。误报点：BACKLOG 原文把三个
strings 视为“登录页含账号密码模式”的证据——实为 strings 存在 ≠ UI 接线，
已用 sget 零命中证伪康佳/忘记密码部分。

---

## TRI-28 `back_left_side`「按【返回键】回侧边列表」提示

**结论：确定结论——该提示是“我的”页（MyTabFragment）右栏持焦时的
getBackTip 专属文案，经首页连按 UP 提示链弹出；app 已实现通用版
（连按 UP → main_scroll_to_top），但“我的”页无右栏两栏结构，
back_left_side 无对应 UI，属不适用（仅记录差异）。**

证据：

- 唯一调用点：`smali/com/xiaodianshi/tv/yst/ui/main/content/my/MyTabFragment.smali:20199-20265`
  `getBackTip()`：`rvRight.hasFocus()` 或 `followLoginWallButton.hasFocus()`
  为真 → `getString(back_left_side)`；否则回落 `IMainPagerFragment$DefaultImpls.getBackTip`
  （`smali_classes5/.../IMainPagerFragment$DefaultImpls.smali:62-72`，
  返回 null）。
- 触发链：`MainActivity.smali:3540-3636` dispatchKeyEvent 内 DPAD_UP
  连按计数（`W=3`、`X=0x1f4=500ms`，初始化 :481-486）达阈值 →
  `getBackTip()` 非空则用之、否则 `main_scroll_to_top`，经
  `TvToastHelper.showToastShort` 弹出（:3607-3636）。
- app 已实现通用链：`MainActivity.java:1498-1620` `UpHintTracker`
  （THRESHOLD=3、WINDOW_MS=500L）、`shouldCountUpHint` 门控
  （`!overlayOpen && !inBubbleRow && !inTabRow && inContent`），
  达阈值弹 `R.string.main_scroll_to_top`（`res/values/strings.xml:269`
  “按【返回键】回到顶部”）；全 app 无 `back_left_side` / `getBackTip`。
  app“我的”页为 `minePageView` 覆盖页（:120），`overlayOpen` 时不计数，
  且无 `rvRight` 两栏结构。

建议修复：无（当前架构下不适用）。若日后“我的”页改两栏（左 rail +
右栏），应在右栏持焦时改弹 back_left_side 文案（需新增 strings）。

风险：低。注意：不要把 back_left_side 当作 BACK 键提示——它是 UP 连按
提示链的文案，非 BACK 分支。

---

## TRI-32 PlayerActivity DPAD_UP 唤起控制条 / 收起语义

**结论：无法完全证实官方“隐藏态 UP 唤条”；已证实官方可见态 UP 被
控制层消费走焦点路由（非收起、非唤起）。app“隐藏态 UP/DOWN 唤条 +
可见态 UP 逐行上移”与官方可见态语义基本一致，隐藏态唤条属 app 合理
补全（官方证据不足以推翻），建议保持现状并记录差异。**

证据：

- 官方播放器无 `PlayerActivity.smali`（按键由 `PlayerUniteControlWidget`
  代理 `smali/com/xiaodianshi/tv/yst/video/unite/l.smali` 处理）。
  `y0(KeyEvent)`（:16792-17030）：`R()`（进度条可见，:12712）且
  `x0()`（seekBar 存在）为真 → 直接返回 true（消费，不收起、不唤起，
  交焦点导航）；`mPlayerShare` 可见时 UP(0x13) → `d1(mPlayerShare)`
  聚焦分享视图，DOWN(0x14) → 聚焦进度条（:16840-16900 区间）。
  即官方可见态 UP = 消费 + 焦点路由，**不是**收起控制条。
- 官方 MENU(0x82) 在 `l.smali:276` 仅出现在一个 keycode 数组
  `{0x21, 0x82, 0x11, 0x42}` 中（用途未进一步证实）；“MENU 长按 ≥500ms
  唤条”在 decoded 中未找到时长常量证据（app `MENU_LONG_PRESS_MS=500`
  为 app 既有口径，BACKLOG 原备注属实）。
- app `PlayerActivity.java:5402-5412`：隐藏态 UP/DOWN → `showMenu()`；
  可见态 `case KEYCODE_DPAD_UP` → `moveMenuFocusVertical(-1)`（:5299-5301
  区间）；面板内 UP 回 tab 行（:5230 区间）。可见态语义与官方 y0
  （消费 + 向上焦点移动）一致。

建议修复：无。隐藏态 UP 唤条在官方 decoded 中无直接证据（y0 的
cond_5 之后路径未证实为唤条），但 app 行为自洽且无官方反证；
如需逐字对齐须真机对照官方播放器隐藏态按 UP 的实际表现。

风险：中（证据缺口）。误判点：把 y0 的“消费”误读为“收起”——官方
可见态 UP 既不收起也不唤起，只是焦点上移。

---

## TRI-33 直播「更多」(46) / 弹幕开关(901) / 问题反馈(903)

**结论：确定结论——`common_live_v2` 首组含 46「更多」但 JSON 未声明其
button 子组（子组由 type 分派复用标准“更多”面板，含 901/903）；
`feed_live` 与 `common_live` 显式声明 `更多 → 901 弹幕开关 / 903 问题反馈`。
app 直播单行无 46 入口（弹幕已有 35 一级按钮，903 仅有行2 末尾的
47 举报），需补 46「更多」入口打开 901/903 子面板。**

证据：

- `decoded/assets/menu_v2_default.json`（list 39 页）：
  - `common_live_v2` group[0] tab = 35 弹幕 / 40 开播提醒 / 41 直播广场 /
    8 清晰度 / 51 用手机看 / **46 更多**（无 `button` 子组）；其余组为
    8 清晰度、52 弹幕设置、14 线路、47 举报。
  - `common_live` group[2]：`{"tab": [{"type": 46, "name": "更多"}],
    "button": [{"type": 901, "name": "弹幕开关"}, {"type": 903, "name": "问题反馈"}]}`。
  - `feed_live` group[2]：`{"tab": [{"type": 9, "name": "更多"}],
    "button": [{"type": 901, ...}, {"type": 903, ...}]}`。
  - `no_feed_live` group[3]：901 为一级 tab（无子组）。
  - 全 39 页 901 出现处：除上述直播页外，均为 `type: 9`「更多」的
    button 子组（ugc/pgc/live_view 等）。
- app `PlayerActivity.java:7962-7964` `liveMenuRow2Items` =
  `{btnMenuNext, btnMenuDanmaku, btnMenuLiveBooking, btnMenuLiveSquare,
  btnMenuQuality, btnMenuWatchPhone, btnMenuSpeed, btnMenuFollow,
  btnMenuSettings, btnMenuReport}`——无 `btnMenuMore`（全仓 grep
  `btnMenuMore|btn_menu_more|MENU_MORE` 无命中）；弹幕切换由一级
  `btnMenuDanmaku`（35）承担，903 问题反馈无独立入口（仅 47 举报
  `btnMenuReport`，:638/:8909）。

建议修复（可直接实现）：直播单行末尾补 46「更多」入口，打开子面板
仅含 901（弹幕开关，复用现有 danmaku 切换逻辑）与 903（问题反馈，
复用举报/反馈请求）；BACK 返回并回焦「更多」。注意与 VOD/PGC 的
`type: 9`「更多」面板（TRI-34）共用二级面板时不要把 VOD 专属子项
（906/902/907/908/910）带入直播子面板。

风险：中。`common_live_v2` 的 46 在 JSON 无 button 子组，子项构成
由 smali type 分派决定（`PlayerMenuSecondView*` / `MoreMenuData`），
未逐行核 46 的分派表；实现前应再核 `MoreMenuData` 的 46 分支，
否则 903 入口可能与 47 举报重复。

---

## TRI-20 加载更多可见态（footer loading / spinner / 文案）

**结论：无法证实官方有加载指示形态——decoded 中唯一 `LoadMoreHelper`
（dynamicview）是纯“门控 + 网络”辅助类，无 footer 视图、无 spinner、
无文案；app 无 footer 加载态与官方唯一可证实形态一致。建议：不新增
spinner/footer，仅记录差异（加载门控已由 app 的 `loading` 标志实现）。**

证据：

- `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/dynamicview/LoadMoreHelper.smali`：
  方法仅 `loadData`（:199，构造 API 请求）、`loadMore`（:269，取焦点
  子项位置 ≥ lastPagePosition - prePosition → `safeLoadData`）、
  `safeLoadData`（:322-346：`hasMore && !isLoading` 才 `loadData`）、
  `dispatchKeyEvent`（:347，ACTION_DOWN + 0x14 → `loadMore`）。
  全文无 `setText` / ProgressBar / footer / spinner 引用。
- 唯一实例化点：`NewDynamicFragment$loadMoreHelper$2.smali`（动态页，
  非 Feed/Channel 通用分页）。
- `util/LoadMoreHelper.smali` 仅 `loadMore/loadMoreComplete/loadMoreFail`
  状态机，无 UI。
- strings 中 `playlist_page_loading`（`res/values/strings.xml:662`）
  仅用于播放列表（`HorizontalModuleView.smali:2557`）；`tips_loading`
  （:1066）等为其他页面；未找到 Feed/Channel 触底加载文案或 footer
  layout（`res/layout/` 无 `*load*`/`*footer*` 相关文件）。
- app `FeedPage.java:594` `maybeLoadMore`（`loading` 门控，:504/514）
  与 `ChannelPage.java` 同构，无 footer 加载指示（BACKLOG 原状属实）。

建议修复：无。不要凭空发明官方不存在的 footer spinner（违反“除去
多出来的功能，别的地方要一模一样”）。如后续官方 dump 证实有 footer，
再按形态补。

风险：低（证据缺口）。误判点：`LoadMoreHelper` 存在 ≠ 有可见加载态；
BACKLOG 原文“官方触底加载伴随加载指示（契约 focus_infinite_list）”
在 decoded 中未找到对应 UI 证据。

---

## 优先级排序

| 优先级 | TRI | 判定 | 动作 |
|---|---|---|---|
| 可直接实现 | TRI-22 | 官方 5000ms vs app 3000ms | 改 `EXIT_BACK_HINT_WINDOW_MS` 3000→5000 + 单测边界 |
| 可直接实现 | TRI-33 | 直播缺 46「更多」入口（901/903 子面板） | 补 46 入口 + 子面板（先核 `MoreMenuData` 的 46 分派表防 903/47 重复） |
| 仅需记录差异 | TRI-21 | 官方去抖/回选中 tab，app 弹窗守卫等价、无 ViewPager | 登记关闭，不改代码 |
| 仅需记录差异 | TRI-23 | 官方 Main 无 MENU 分支 | 登记关闭，不改代码 |
| 仅需记录差异 | TRI-24 | 官方 HistoryFav BACK 不回顶 | 登记关闭，不改代码 |
| 仅需记录差异 | TRI-25 | 官方三模式（扫码/短信/账号密码）；康佳/忘记密码 strings 无接线；app 扫码-only 有据 | 保持扫码-only，登记差异；SMS/账号密码如需恢复另立任务 |
| 仅需记录差异 | TRI-28 | back_left_side 仅“我的”右栏持焦；app 无两栏“我的”页 | 登记不适用；通用 UP 提示已实现 |
| 仅需记录差异 | TRI-32 | 可见态 UP 官方消费+焦点上移（已对齐）；隐藏态 UP 唤条官方无直接证据 | 保持现状，真机对照后再定 |
| 仅需记录差异 | TRI-20 | 官方 LoadMoreHelper 无 footer/spinner UI | 登记无法证实，不新增加载指示 |

阻塞：无。TRI-33 的 46 分派表细核与 TRI-32 的隐藏态真机对照是实现/定性
前的前置核查，但不阻塞其余项。

---

## 附：本次取证未改动任何 app/测试/scripts 文件

`git status` 中其他文件的修改为其他成员并行工作产物，与本调查无关；
本任务唯一写出为 `docs/alignment/INVESTIGATION-TRI-20-33.md`。
