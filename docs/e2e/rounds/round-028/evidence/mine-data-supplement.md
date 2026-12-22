# Mine 数据实测补证 — round-028（worker-e2e-round28）

> E2E 25 步（07:30:45→07:41:31 CST）**之后**顺序执行；所有 adb 调用均带
> `ANDROID_ADB_SERVER_PORT=5041`、`-s emulator-5556`；shell `uid=0(root)`；
> 未卸载 / 未 `pm clear` / 未清数据 / 未点退出登录 / 未发 KEYCODE_POWER(26) /
> 未 `adb kill-server`；仅校验 `uname` 键，未输出 token/SESSDATA/cookie 明文。
> 产物：`dumps/`（`mine-cold.xml`、`mine-top.xml`、`watchlater-from-mine.xml`、
> `mine-after-back.xml`）、`screenshots/`（`mine-cold.png`、`mine-top.png`、
> `watchlater-from-mine.png`）、`cold-start.log`、`logcat-cold.txt`、
> `logcat-watchlater.txt`、`dropbox-baseline.txt` / `dropbox-final.txt`。

## 1. 冷态直启 Mine（`Prefs.init` 修复回归）

```
adb shell am force-stop com.wintersold1er.bilitv            → exit 0
adb shell am start -W -n com.wintersold1er.bilitv/.MineActivity
  Status: ok / LaunchState: COLD / TotalTime: 372ms / WaitTime: 374ms / Complete
sleep 5 → topResumedActivity = com.wintersold1er.bilitv/.MineActivity
```

**结论：冷态直启正常，未崩**（`Displayed …MineActivity for user 0: +372ms`；
`logcat-cold.txt` 无 `FATAL EXCEPTION`，仅 ActivityManager 启动/Displayed 与
uiautomator 探针的 AndroidRuntime 启动行）。dropbox `data_app_crash` 基线 N=3，
补证结束仍 N=3（见 §4）。

首次 dump（`mine-cold.xml` / `mine-cold.png`）页面停在**下部滚动位置**
（持久化滚动状态）：可见 `container_watch_later`（半屏）、`history_title`
「我在看」+ 4 条 `mine_history_title`、「常用功能」+ setting 项
设置 / 模式切换 / 帮助与反馈 / 版本升级（`tv_prompt` = **「已是最新版本」**）
/ 关于我们 / 网络诊断。随后 `input swipe 640 200 → 640 620 ×6` 滚回顶部，
`mine-top.xml` / `mine-top.png` 完整呈现：

| 区域 | 实测（dump id / 文本 / bounds） |
|---|---|
| `info_bar` | 在场 `[128,29][771,323]`；头像 `img_avatar`；`name` = **lsCoco**；`tv_level` = **Lv.6**；`tv_uid` = **UID 9261535**；钮行：账号管理 / 隐私设置 / 通知中心 |
| `vip_bar` | 在场 `[800,29][1152,323]`；`vip_bar_title` 为图片（截图目视「超」徽标 + **超级大会员**）；`tv_vip_deadline` = **「开通会员立享丰富权益」**；`vip_buy_btn` = **立即开通**；`privilege_button` = **权益中心**。`tv_vip_status` / `capital_btn` / `coupon_button` 在 top dump 中 **0 次**（非 VIP 态，未在场） |
| `mine_containers_row` | 仅 `container_watch_later` 在场 `[152,366][471,551]`，`watch_later_title` = **稍后再看**；`watch_later_description` 0 次。`container_favorite_v2`（收藏/cheese-fav）、`container_hot`（follow 驱动）、`cl_my_asset` 均 **0 次**——按预期隐藏（Cookie 态门控：非空才 VISIBLE，本账号未返回对应数据） |
| 设置区 | 「常用功能」6 项：设置、模式切换、帮助与反馈、**版本升级（副文案「已是最新版本」）**、关于我们、网络诊断 |

截图 `mine-top.png` 目视确认：lsCoco / Lv.6 / UID 9261535、超级大会员卡、
立即开通 / 权益中心、稍后再看容器，与 dump 一致。

## 2. Mine →「稍后再看」官方入口链路

`input tap 311 458`（`container_watch_later` 中心）→ 等 3s：

```
topResumedActivity = com.wintersold1er.bilitv/.WatchLaterActivity
watch_later_title = 「稍后再看」；watch_later_grid 在场
card_root ×2（首屏可见）
  1) tv_title=「只接受预定！空运食材！私房重庆火锅值得来吃吗？【凭啥这么贵ep89-青川·山城老火锅工作室】」
     tv_meta=「王师傅和小毛毛」
  2) tv_title=「带你步入6分钟无敌领域，深度解析拒绝者puck对线AQ女王.及一些中路对线基本法.」
     tv_meta=「陈天宇_Cty」
logcat: I/BiliTV.WatchLater(48604): page 1 ok: cards=2, total=2, hasMore=false
```

**结论：入口链路正确，进入 WatchLaterActivity，终态为 list（非空/非错误）**，
共 2 条，与 E2E step 23 直启结果一致。`keyevent 4`（BACK）后 ≤2s 回
`MineActivity`（`mine-after-back.xml` 仍含 lsCoco / Lv.6 / UID 9261535）。

## 3. logcat 异常

`logcat-cold.txt` + `logcat-watchlater.txt`：**无 `FATAL EXCEPTION` / 无 App
Exception**；仅 ActivityManager/WindowManager 启动与转场日志，以及 BACK 时
一条系统级 `W/InputManager-JNI … client was disposed without first being removed`
（窗口回收警告，非崩溃）。冷启与 WatchLater 往返均无 App 侧异常。

## 4. 终态核对

- `am start -W …/.MainActivity`（WARM，338ms）→ 前台
  `com.wintersold1er.bilitv/.MainActivity`（`evidence/00-final-state.txt`，
  07:43:04 CST）。
- `uname`：`<string name="uname">lsCoco</string>`，计数 1。
- `firstInstallTime=2026-12-18 04:02:31` 不变；`lastUpdateTime=2026-12-22 23:30:37`
  （设备 UTC）；versionName=`0.10.0-beta`，versionCode=`10010`。
- 设备 `base.apk` sha256 = `6e750a3a…` 与本地一致。
- dropbox `data_app_crash`：补证前 3 条 → 补证后 **3 条，无新增**
  （21:29:48 / 21:30:09 / 23:25:36，均为本轮 E2E/补证之前既有条目）。

## 5. 与 round-027 的 Mine 差异

round-027 的 Mine 仍为 access_key 门控（Cookie 态数据不进），vip_bar / 稍后再看
容器未实测出现；本轮统一登录态（Cookie + 空 access_key）后，冷启 Mine 即可
实测到 info_bar 完整数据、vip_bar、稍后再看容器与「已是最新版本」，且
E2E step 04/19/21/24 仍全部 PASS（新数据/布局未击穿既有断言）。
