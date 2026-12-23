# Mine 收藏容器轻量复核 — round-032

日期：2026-12-23 09:09:47→09:10:15 CST（E2E 结束后顺序执行）。设备：`emulator-5556`
（所有 adb 带 `ANDROID_ADB_SERVER_PORT=5041`；shell `uid=0(root)`）。
APK：`app-release.apk` 7,875,339 B，sha256
`d46f10d96b80166cbf8c212674c7658cc94f82b34a193bbb4a018483396acd7e`
（与 round-032 E2E 安装的同一 APK，reviewer-81 APPROVE 后的最终代码）。
未卸载 / 未 `pm clear` / 未清数据 / 未退出登录 / 未发 KEYCODE_POWER(26) / 未 `adb kill-server`。

## 数据源背景

Mine 收藏容器 `container_favorite_v2` 由收藏夹 API 判定 Σ`media_count`>0 才显示；
round-031 补充实测后，worker-mine-fav-container-fix 按 reviewer-80 整改
（Cookie 态收藏夹 API / TV-only 保留 cheese 分流；`favMid` 加 `isValid` 守卫；
`AuthSession.parseMid` 纯函数+测试；`fetchNav` 兜底测试；`countContainerItems`
跳过不可用键；`favoriteDesc` GONE），单测 947→949。本复核用最终代码重验可见性与点击路由。

## 实测步骤与结果

1. 复核前 dropbox `data_app_crash` 基线 3 条（与 E2E step_00 基线 N=3 相同文件名）；
   `logcat -c` 清空后 `am force-stop` + `am start -W -n com.wintersold1er.bilitv/.MineActivity`
   （COLD，TotalTime=447ms），等 5s dump：
   - `container_favorite_v2` **可见**：bounds `[128,366][448,551]`，
     子项 `favorite_title_v2`「我的收藏」`[168,417][294,465]`，clickable=true；
   - `container_watch_later` **可见**：bounds `[471,366][791,551]`，
     子项 `watch_later_title`「稍后再看」；
   - `container_hot` **不在 dump**（隐藏，如现状）；
   - 账号栏：`name`=`lsCoco`、`tv_uid`=`UID 9261535`。
   - logcat（清空后重采，设备 UTC）：`12-23 01:09:49.252 I MineActivity: favorite container: folders=9 totalMedia=95 visible=true`
     （9 个收藏夹、Σ`media_count`=95 > 0）。
   - 证据：`../dumps/fav-recheck-mine.xml`、`../screenshots/fav-recheck-mine.png`
2. 点收藏容器中心 (288,458)，等 2s：
   - 前台 `com.wintersold1er.bilitv/.FavActivity`；
   - 收藏夹列表可见：`tv_page_title`「历史/收藏」、tab「历史记录」/「我的收藏」、
     `默认收藏夹`（72 个内容）、`娄小ke`（2）、`烹饪`（5）、`流行音乐`（1）、
     `Computer Science`（1）、`古典吉他`（7）、`DOTA2`（3）、`番剧`（1）、
     `学习`（3）——共 9 个夹，与 logcat `folders=9` 一致。
   - 证据：`../dumps/fav-recheck-fav.xml`、`../screenshots/fav-recheck-fav.png`
3. `KEYCODE_BACK(4)` → ≤2s 回 `com.wintersold1er.bilitv/.MineActivity`，
   `container_favorite_v2` 仍可见（bounds `[128,366][448,551]`），
   `container_watch_later` 仍可见 `[471,366][791,551]`，`container_hot` 仍不在 dump。
   - 证据：`../dumps/fav-recheck-mine-back.xml`、`../screenshots/fav-recheck-mine-back.png`
4. 终态：Mine 为直启任务栈，BACK 落 Launcher 后显式
   `am start -W -n com.wintersold1er.bilitv/.MainActivity`（WARM，TotalTime=364ms）
   确认前台 `com.wintersold1er.bilitv/.MainActivity`；`uname` 计数=1、值=`lsCoco`；
   dropbox `data_app_crash` 仍 3 条（与复核前/E2E 基线相同文件名，无新增）；
   本段 logcat `FATAL EXCEPTION` 计数=0（见 `evidence/00-final-state.txt`）。

## 结论

最终代码下收藏容器门控实机复现：Σ`media_count`=95>0 时「我的收藏」可见、可点进
FavActivity 且 9 个夹完整渲染，BACK 回 Mine 后容器仍可见；`container_hot`
保持隐藏。与 round-031 补充实测 bounds/logcat 完全一致。
E2E step 25 中 `container_watch_later` bounds `(471, 366, 791, 551)` 仍完全屏内，
step 25 保持 PASS（P8/F0/U0）。
