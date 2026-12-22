# Phase 2c 补充复测 — round-024（E2E 23 步之后，2026-12-23 05:49–05:52 CST）

> 范围：修复后代码重跑的重点复测——HelpFeedback type1「快捷反馈」崩溃修复、
> type3「联系客服」、冷态直启 HelpFeedbackActivity、WatchLater 直启。
> **未改源码/测试/工具链，未卸载/pm clear/清数据/退出登录，未发 KEYCODE_POWER(26)，未 `adb kill-server`。**
> 所有 adb 均带 `ANDROID_ADB_SERVER_PORT=5041`，shell `uid=0(root)`；dumps/截图在
> `evidence/phase2c-dumps/`（01–18）。只记录观测到的真实结果。
>
> **总判：崩溃已修复（type1 手动点选不再 FATAL、冷态直启不再 `Prefs.init` 崩溃、type3 正常），
> 但 type1 反馈分类网格仍有残留渲染缺陷：6 个分类 TextView 全部零宽（x 6→6 / 18→18），
> uiautomator dump 不出现、截图空白、DPAD/边缘 tap 无法切换分类，引导文案始终停在 index 0。**
> 引导文案（short_feedback_docs）与双 QR 滚动后可正常显示。E2E 的 `summary.json`/`defects.json`
> （23 步，0 缺陷）未改动——本节残留缺陷不在 23 步断言覆盖内（step 19 仅页面进入级）。

## 0. 基线

- E2E 结束时 dropbox 目标包 `data_app_crash` 计数 **2**（均为 round-023 补充实测遗留：
  `2026-12-22 21:29:48` GridLayout 崩溃、`2026-12-22 21:30:09` Prefs.init 崩溃）。
  本节全程前后计数均为 **2→2**，无新增（见各节 `crash_count` 与收尾 `00-final-state.txt`）。
- 进入路径：MainActivity（dump `01-main.xml`，气泡「个人中心」`[165,24][294,64]`）
  → tap → MineActivity（`02-mine-via-bubble.xml`，`name=lsCoco`）
  → DPAD_DOWN×6（`03-mine-scrolled.xml`，setting grid 齐备）→ tap「帮助与反馈」
  `[469,297][638,432]` 中心 (553,364) → HelpFeedbackActivity。

## 1. type1「快捷反馈」复测：**不崩，但分类网格零宽、不可切换（残留缺陷）**

### 1.1 8 tabs 与初始渲染（dump `04-help-initial.xml` / `05-help-type1-wait.xml`，截图 `04-*.png`）

- 渲染 **8 个 tab**，逐字读出：快捷反馈 / 会员问题 / 会员转移 / 登录问题 / 播放问题 /
  投屏问题 / 其他问题 / 联系客服（末 tab 父容器仍仅 `[1255,141][1260,188]`，右缘裁切）。
- 初始自动选中 tab 0：`help_feedback_title`「快捷反馈」`[100,225][230,274]` +
  `help_feedback_grid` `[100,311][1280,645]` 在场；**grid 子节点在 uiautomator dump 中为 0**
  （两份 dump 均为 40 节点、14604 B，grid 无任何子项）；截图仅见标题，网格区空白。
- `dumpsys activity top` 证实 6 个分类 TextView **已创建**，但全部零宽：
  `6,6-6,194` / `6,206-6,446` / `6,458-6,615` / `18,6-18,194` / `18,206-18,446` / `18,458-18,615`
  （首项 `VFED..C..` 已获焦点+选中）。故分类文案在 dump/截图中不可见——
  预期 6 项（源码 `HelpPageLogic.FEEDBACK_CATEGORIES`：播放卡顿 / 音画不同步 /
  黑屏 花屏 / 频繁加载失败 / 闪退、设备响应慢 / 无法播放）**未在 UI 层实测读出**。
- logcat：`GET https://api.bilibili.com/x/tv/short_feedback_docs` 有发出，无
  `render help tabs crashed` / `column indices must be positive`。

### 1.2 手动 tap「快捷反馈」（dump `06-help-type1-tap.xml`，截图同名）

- tap 首 tab (172,164)，等 3s：**前台仍 HelpFeedbackActivity，无 FATAL，dropbox 2→2**
  （与 round-023 手动点选致进程崩溃不同——**崩溃修复确认**）。logcat 再次发出
  `short_feedback_docs` 请求。grid 仍零子节点（同上）。

### 1.3 滚动读引导文案与双 QR（dump `08/09/13`，截图 `08/09/13`）

- 内容为 ScrollView：doc 与 QR 行在首屏下方。swipe (640,450)→(640,150) 后：
  - `help_feedback_doc` `[100,473][1280,598]`（dump `08`）返回**真实引导文案**
    （index 0，播放卡顿）：「可能由设备性能和进程占用等原因导致，您可以尝试以下方式解决：
    1.请至【个人中心-设置-播放设置】切换播放器… 2.请至【个人中心-播放实验室】切换至极速版」
    ——以**原始 HTML 转义文本**显示（`<br>` / `<font color="#FFFFFF">` 字面量，未做 HTML 渲染）。
    即 `short_feedback_docs` **已返回 doc**，非空提示 `help_feedback_doc_empty`。
  - 双 QR ImageView 存在：`help_feedback_qr_left` content-desc「反馈QQ群」
    `[100,399][325,624]`，`help_feedback_qr_right` content-desc「微信公众号」
    `[385,399][610,624]`（dump `09`）；下方标题 TextView「反馈QQ群」`[100,639][198,645]`、
    「微信公众号」`[385,639][498,645]`；截图 `09-help-type1-swipe2.png` 两张二维码均已渲染。

### 1.4 切换另一个分类尝试：**未生效，文案未变化**

- DPAD_RIGHT（焦点移到第二分类）+ DPAD_CENTER 激活，等 1.2s（dump `11`）→ 滚动读 doc
  （dump `12`/`13`）：引导文案**仍为 index 0 原文**，未变为「音画不同步」对应文案。
- 另试 tap 网格左缘 (12,400)（dump `14`）：doc 仍为 index 0 原文。
- 结论：零宽分类 View 无有效点击/焦点区域，**分类切换在 UI 层不可达**；无崩溃。
  切换失败不判为「文案不变的正常」，而是网格渲染残留缺陷（见 §4）。

## 2. type3「联系客服」复测：**PASS**

- tap 末 tab 父容器 (1257,164)，等 2.5s（dump `15-help-kefu.xml`，截图同名）：
  前台仍 HelpFeedbackActivity，无崩溃（dropbox 2→2）。
  - `help_kefu_title`「联系客服」`[100,225][230,274]`；
  - `help_kefu_qr` ImageView `[100,319][400,619]`（content-desc「扫码反馈问题」）；
  - `help_kefu_qr_text`「扫码反馈问题」`[100,641][235,645]`（首屏仅露 4px）。
- swipe 滚动后（dump `16-help-kefu-scrolled.xml`，截图同名）：顺序与内容齐备——
  标题 → QR `[100,225][400,360]` → 「扫码反馈问题」`[100,383][235,416]` →
  `help_kefu_device_info` `[100,454][626,584]` 4 行：
  `设备型号：redroid14_x86_64` / `设备ID：XX14EA3F688B144514BFC785C820285922` /
  `MID：-` / `当前版本：0.10.0-beta` →
  `help_kefu_feed_link` `[100,614][1280,645]`「客服链接：https://i0.hdslb.com/…/OqtNcrxgDt.png」。
  `dumpsys activity top` 视图顺序与上一致。**无崩溃。**

## 3. 冷态直启 HelpFeedbackActivity：**PASS（Prefs.init 修复确认）**

- `am force-stop com.wintersold1er.bilitv` → `am start -W -n com.wintersold1er.bilitv/.HelpFeedbackActivity`
  → 等 2s（dump `17-help-cold-start.xml`，截图同名）：
  - `Status: ok`、`LaunchState: COLD`、`TotalTime: 482`；前台
    `com.wintersold1er.bilitv/.HelpFeedbackActivity`；8 tabs 全部渲染，tab 0 自动选中
    （`help_feedback_title` + `help_feedback_grid` 在场）。
  - **无 `Prefs.init(Context) 未调用` 崩溃**，dropbox 仍 2（round-023 冷态直启崩溃
    `21:30:09` 未复现）。BACK → Launcher（task 要求 BACK；随后直启 WatchLater）。

## 4. WatchLater 直启复测：**页面存活，当前数据态空列表（与 round-023 不同）**

- `am start -W -n com.wintersold1er.bilitv/.WatchLaterActivity` → 等 3s
  （dump `18-watchlater-direct.xml`，截图同名）：
  - `Status: ok`、`LaunchState: WARM`、`TotalTime: 199`；前台 WatchLaterActivity；
    标题 `watch_later_title`「稍后再看」`[91,27][208,71]`；`watch_later_grid` 在场。
  - logcat：`BiliTV.WatchLater: page 1 ok: cards=0, total=0, hasMore=false`
    （round-023 为 `cards=2`——**服务端/数据态变化，非页面故障**）；
    `state_view`/`state_text` 可见：「登录后查看你的稍后再看内容」`[530,317][749,343]`。
  - **无卡片可 tap**：首卡 tap 与「进入 PlayerActivity」未执行（无首卡，非未试）；
    BACK → Launcher → `am start` MainActivity 回首页。无新崩溃（dropbox 2→2）。

## 5. 收尾

- 终态（`evidence/00-final-state.txt`，2026-12-23 05:52:34 CST）：前台
  `com.wintersold1er.bilitv/.MainActivity`；`uid=0(root)`；
  `uname_count=1 / uname_value=lsCoco`；`firstInstallTime=2026-12-18 04:02:31` 不变；
  `lastUpdateTime=2026-12-22 21:38:09`；versionName=`0.10.0-beta`，versionCode=`10010`；
  设备 `base.apk` sha256 与本地一致（`fdf2d6d9…`）。
- dropbox `data_app_crash` 前后均为 **2**（仅 round-023 遗留 2 条），logcat crash 缓冲
  最后目标包条目仍为 21:30:09（round-023），本轮 E2E + 补充实测**无新增崩溃**。

## 6. 残留缺陷（不掩盖，供修复跟进）

1. **type1 反馈分类网格零宽**：6 个分类 TextView 布局宽为 0（`6→6` / `18→18`），
   uiautomator dump 缺失、截图空白、焦点/点击不可达，引导文案恒为 index 0。
   崩溃（`GridLayout.spec(-1)`）已修复，但 `width=0` + 列权重 spec 在当前
   GridLayout 布局下未生效。证据：`dumpsys activity top` 6 项零宽 bounds +
   `04/06` dump（grid 0 子节点）+ `09` 截图（网格区空白、doc/QR 正常）。
2. type1 引导文案以原始 HTML 转义文本直显（`<br>`/`<font>` 字面量），未做 HTML 渲染——
   内容可读但排版失真（截图 `09` 可见）。
3. type1 / type3 末 tab「联系客服」父容器仅露 5px（`[1255,141][1260,188]`），
   文字裁切（与 round-023 一致，本轮 tap (1257,164) 仍可命中）。
