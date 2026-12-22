# Round-018 版本升级补充实测（E2E 21 步之后，2026-12-23 02:42→02:44 CST）

设备：`emulator-5556`（所有 adb 带 `ANDROID_ADB_SERVER_PORT=5041`，shell `uid=0(root)`）。
本补充实测在全量 E2E 结束后顺序执行；未卸载、未 `pm clear`、未清数据、未退出登录、未发 KEYCODE_POWER(26)。
dump 在 `evidence/upgrade-dumps/`，截图在 `evidence/upgrade-shots/`，脱敏 logcat 摘录在 `evidence/upgrade-logcat.txt`。
未实际下载/安装任何更新包（本次 tap 未触发 UpgradeActivity，见下）。

## a) MineActivity setting grid 与 code1「版本升级」行

- 2026-12-23 02:42:43 CST：`adb -s emulator-5556 logcat -c` 后
  `am start -W -n com.wintersold1er.bilitv/.MineActivity` → `Status: ok`，
  前台 `com.wintersold1er.bilitv/.MineActivity`（`upgrade-mine-0.xml`：顶部 uname=lsCoco、
  会员/账号管理等在场，setting grid 在屏外）。
- 三次上滑（`input swipe 640 520 640 180 300`）后 dump（`upgrade-mine-1.xml` / `.png`）：
  「常用功能」`settings_title` 与 `setting_rv` 在场，grid 行序：
  设置 / 模式切换 / 帮助与反馈 / **版本升级** / 关于我们 / 网络诊断（第一行），
  播放实验室 / 协议&隐私保护 / 播放检测 / 扫码投屏（第二行）——与本轮 MinePageLogic
  fallback 文案修正口径一致（code4 关于我们 / 6 播放实验室 / 7 协议&隐私保护 / 15 扫码投屏 等）。
- code1「版本升级」行：`setting_title` 文本「版本升级」在场，父容器
  `setting_item_root` bounds=`[640,297][809,432]`（中心 724,364），与 tap 点一致。
- **副文案 tv_prompt：三次 dump 均无 `tv_prompt` 节点**（`upgrade-mine-1/2/3.xml` 中
  `grep -c tv_prompt` = 0；GONE 视图不进入 uiautomator dump）。
  等待约 25s 后重 dump 仍无。源码口径（只读核对）：`tv_prompt` 仅在
  `bindSettingsFromServer` 中由 `data.version` 经 `UpgradeLogic.promptText(...)` 绑定，
  无 version / fallback 兜底时为 null → GONE。故本次**未观察到「已是最新版本」或「有新版本」
  文本**，如实记录，不臆造；颜色/加粗因无节点不可判（任务允许文本即可，本次文本亦缺席）。

## b) tap「版本升级」→ upgradeV2 检查（真实结果）

- 02:43:58 CST：`logcat -c` 后 `input tap 724 364`（行中心），等待 5s 后 dump + 截图
  （`upgrade-before-tap.png` / `upgrade-after-tap.png` / `upgrade-after-tap.xml`）。
- 前台 5s 后仍为 `com.wintersold1er.bilitv/.MineActivity`（ActivityRecord ea65679，
  与 tap 前同一实例）；**未出现 UpgradeActivity**，dump 中无 dialog/title/message/
  ensure/cancel 等弹窗节点，页面仍为 Mine setting grid。
- logcat（设备时区 UTC，`evidence/upgrade-logcat.txt`，已脱敏过滤凭据）：
  - `12-22 18:43:58.421 D BiliTV.Api: GET https://api.bilibili.com/x/tv/upgradeV2?mobi_app=android_tv_yst&model=redroid14_x86_64&sdkint=34&channel=master&seed=50&sysver=14&brand=redroid`
    ——点击确实触发了 upgradeV2 检查请求（参数口径与 `UpgradeLogic.buildUpgradeV2Query` 一致）。
  - `12-22 18:43:59.686 W MineActivity: upgrade check failed: 接口数据为空`
    ——服务端返回空数据，按 `MineActivity.checkUpgrade()` 的 onError 口径应弹
    「已经是最新版本」Toast 并留在 MineActivity。
- **Toast 未在 dump/截图中捕获**：5s 后 dump 时 Toast 已消失，uiautomator dump 与
  logcat 均无 Toast 文本证据（Toast 无障碍捕获不可得）。如实写明：不臆造 Toast 文本；
  可证的是请求发出 + 空数据失败日志 + 前台未离开 MineActivity + 无弹窗 + 无崩溃。
- 无新崩溃：补充实测后 `logcat -b crash` 目标包计数 0、`dumpsys dropbox` 目标包计数 0。

## c) 终态

- BACK → 前台 `com.wintersold1er.bilitv/.MainActivity`；
  `uname_count=1` / `uname_value=lsCoco`；versionName=`0.10.0-beta`，versionCode=`10010`；
  `firstInstallTime=2026-12-18 04:02:31` 不变，`lastUpdateTime=2026-12-22 18:32:10`（本轮安装）；
  本地与设备 base.apk sha256 均为
  `c837af07195cc2c09f8367f11c8955d25eb45eeb6eee1844dfcf8d0be29c274c`。
  详见 `evidence/00-final-state.txt`。

## 结论

点击链路真实打通（tap → `GET /x/tv/upgradeV2` → 空数据 → fail-closed 留在 MineActivity），
未触发 UpgradeActivity，故未核对「前往更新/知道啦～」弹窗文案、未下载/安装（符合任务要求：
无更新时核对无崩溃、无异常弹窗）。副文案 tv_prompt 本次因无 server version 数据而 GONE，
未在 dump 中出现，属数据态观察而非断言 FAIL（本补充实测不计入 E2E 21 步判定）。
