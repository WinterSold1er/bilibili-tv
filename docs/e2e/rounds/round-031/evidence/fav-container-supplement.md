# Mine 收藏容器补充实测 — round-031

日期：2026-12-23 08:54 CST（E2E 结束后顺序执行）。设备：`emulator-5556`
（所有 adb 带 `ANDROID_ADB_SERVER_PORT=5041`；shell `uid=0(root)`）。
APK：`app-release.apk` 7,875,290 B，sha256
`c8c8eabec6ed25467a6c672d3dc5d690b4bd5171def594b1345fdf303af5622a`
（与 round-031 E2E 安装的同一 APK）。未卸载 / 未 `pm clear` / 未清数据 /
未退出登录 / 未发 KEYCODE_POWER(26) / 未 `adb kill-server`。

## 数据源背景

Mine 收藏容器 `container_favorite_v2` 改为由收藏夹 API
（`fetchFavFolders`，`up_mid` 优先 `TvAuthStore.mid()` / `AuthSession.mid()`，
缺失时 `fetchNav` 兜底）判定 Σ`media_count`>0 才显示；`countContainerItems`
增 `mDataList` 识别键。补充实测验证该门控在真机登录态下的可见性与点击路由。

## 实测步骤与结果

1. `am force-stop` 后 `am start -W -n com.wintersold1er.bilitv/.MineActivity`
   （COLD，TotalTime=310ms），等 5s dump：
   - `container_favorite_v2` **可见**：bounds `[128,366][448,551]`，
     子项 `favorite_title_v2`「我的收藏」`[168,417][294,465]`；
   - `container_watch_later` **可见**：bounds `[471,366][791,551]`，
     子项 `watch_later_title`「稍后再看」；
   - `container_hot` **不在 dump**（隐藏，如现状）；
   - 账号栏：`name`=`lsCoco`。
   - logcat（本段清空后重采）：`MineActivity: favorite container: folders=9
     totalMedia=95 visible=true`（9 个收藏夹、Σ`media_count`=95 > 0）。
   - 证据：`../dumps/fav-supplement-mine.xml`、`../screenshots/fav-supplement-mine.png`
2. 点收藏容器中心 (288,458)，等 2s：
   - 前台 `com.wintersold1er.bilitv/.FavActivity`；
   - 收藏夹列表可见：`tv_page_title`「历史/收藏」、tab「历史记录」/「我的收藏」、
     `默认收藏夹`（72 个内容）、`娄小ke`（2）、`烹饪`（5）、`流行音乐`（1）、
     `Computer Science`（1）、`古典吉他`（7）、`DOTA2`（3）、`番剧`（1）、
     `学习`（3）。
   - 证据：`../dumps/fav-supplement-fav.xml`、`../screenshots/fav-supplement-fav.png`
3. `KEYCODE_BACK(4)` → ≤2s 回 `com.wintersold1er.bilitv/.MineActivity`，
   `container_favorite_v2` 仍可见（bounds `[128,366][448,551]`），
   `container_watch_later` 仍可见，`container_hot` 仍不在 dump。
   - 证据：`../dumps/fav-supplement-mine-back.xml`、
     `../screenshots/fav-supplement-mine-back.png`
4. 终态：Mine 为直启任务栈，BACK 落 Launcher 后显式
   `am start -W -n com.wintersold1er.bilitv/.MainActivity`（WARM）确认前台
   `com.wintersold1er.bilitv/.MainActivity`；`uname` 计数=1、值=`lsCoco`；
   dropbox `data_app_crash` 仍 3 条（与 E2E 基线相同文件名，无新增）；
   本段 logcat `FATAL EXCEPTION` 计数=0。

## 结论

收藏容器门控实机复现：Σ`media_count`=95>0 时「我的收藏」可见、可点进
FavActivity 且夹列表完整渲染，BACK 回 Mine 后容器仍可见；`container_hot`
保持隐藏。E2E step 25 中 `container_watch_later` bounds 由 round-030 的
`(152, 366, 471, 551)` 右移为 `(471, 366, 791, 551)`，即收藏容器占用的
左侧容器位，与本补充实测一致，step 25 仍 PASS（P8/F0/U0）。
