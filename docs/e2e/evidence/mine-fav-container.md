# Mine 收藏容器门控整改（mine-fav-container）

日期：2026-12-23。设备：`emulator-5556`（`ANDROID_ADB_SERVER_PORT=5041` 全部 adb）。
账号未改动：`uname=lsCoco`、`UID 9261535`；`firstInstallTime=2026-12-18 04:02:31`
（安装前后一致）；未卸载 / 未 `pm clear` / 未退出登录 / 未 `kill-server` / 未发 KEYCODE_POWER。

## 改动

| 文件 | 内容 |
|---|---|
| `app/src/main/java/com/wintersold1er/bilitv/MineActivity.java` | `loadData` 的 `if (loggedIn)` 内移除 `fetchCheeseFavList`，改为普通收藏夹门控：`up_mid` 优先 `TvAuthStore.mid()` / `AuthSession.mid()`，缺失时 `fetchNav` 兜底（Cookie 通道，与 `HistFavBase.loadFolders` 同口径）→ `fetchFavFolders(mid)`；`MinePageLogic.hasFavoriteForContainer(data)`（Σ`media_count`>0）才 `setContainerVisible(container_favorite_v2, true)`，失败/无收藏隐藏不崩；`isStale` 守卫不变；点击仍进 `FavActivity`（`MODE_FAV`）。 |
| `app/src/main/java/com/wintersold1er/bilitv/MinePageLogic.java` | 新增纯逻辑 `totalFavMediaCount(List<FavFolder>)`（null/空条目按 0、负数不计入）、`hasFavoriteForContainer(List)` / `hasFavoriteForContainer(FavFoldersData)`；`countContainerItems` 识别键增加 `mDataList`，且识别键已出现但为 null/非数组时返回 0（不落入非空对象兜底误显示）。 |
| `app/src/main/java/com/wintersold1er/bilitv/AuthSession.java` | 新增 `mid()`：读已保存的 `dede_user_id`（`saveCookieString` 时写入）解析为 long，无/非数字 → 0。只返回用户 id，不涉及 Cookie/token。 |
| `app/src/test/java/com/wintersold1er/bilitv/MinePageTest.java` | `loadDataGatesOnUnifiedLoginWithEmptyAccessKeyForCookieState`：6-fetch 清单 `fetchCheeseFavList` → `fetchFavFolders`，并断言 `fetchNav` 兜底在 `if (loggedIn)` 内、`fetchCheeseFavList` 已移除、门控与 `FavActivity` 点击路由；新增 `countContainerItemsCountsMDataList`、`favoriteContainerGatedOnTotalMediaCount`、`authSessionMidIsZeroBeforeInit`。 |

`container_hot`（follow -400）未改，保持隐藏；`BiliClient.fetchCheeseFavList` 方法保留（URL 既有测试仍用），仅 MineActivity 不再调用。

## 单测

```
./gradlew :app:processDebugResources :app:cleanTestDebugUnitTest :app:testDebugUnitTest --offline
BUILD SUCCESSFUL
tests=947 failures=0 errors=0 skipped=0   # 原 944 + 新增 3
```

## 构建与安装

```
./gradlew :app:processDebugResources :app:assembleRelease --offline   # BUILD SUCCESSFUL
ANDROID_ADB_SERVER_PORT=5041 adb -s emulator-5556 install -r app/build/outputs/apk/release/app-release.apk  # Success
# lastUpdateTime 00:12:07 -> 00:39:18；firstInstallTime 2026-12-18 04:02:31 不变
```

## 真机实测（emulator-5556）

1. `am force-stop` 后 `am start -W -n com.wintersold1er.bilitv/.MineActivity`（COLD，+377ms），等 5s dump：
   - `container_favorite_v2` **可见**：bounds `[128,366][448,551]`，子项「我的收藏」；
     `container_watch_later` 可见；`container_hot` 不在 dump（隐藏，如现状）；
   - 账号栏：`lsCoco` / `Lv.6` / `UID 9261535`。
   - logcat：`MineActivity: favorite container: folders=9 totalMedia=95 visible=true`
     （即 Σ`media_count`=95 > 0，9 个收藏夹）——不是 sum=0 隐藏情形。
2. 点收藏容器中心 (288,458) → 前台 `topResumedActivity=.../.FavActivity`，
   夹列表可见（默认收藏夹「72 个内容」、学习/流行音乐/番剧等）。
3. `KEYCODE_BACK(4)` → 回 `.../.MineActivity`，`container_favorite_v2` 仍可见
   （bounds `[128,366][448,551]`）。
4. logcat 无 `FATAL EXCEPTION` / 崩溃。

## 证据

`docs/e2e/evidence/mine-fav-container/`：

- `mine-after-5s.xml` / `mine-after-5s.png`：启动 5s 后 Mine dump/截图
- `fav-after-tap.xml` / `fav-after-tap.png`：点击收藏容器后的 FavActivity
- `mine-after-back.xml` / `mine-after-back.png`：BACK 回 Mine 后
- `logcat-mine-fav.txt`：过滤后 logcat（Displayed / favorite container 判定行 / 无崩溃）

## 风险 / 备注

- `up_mid` 仅取本地已有状态或 `fetchNav`；若两者皆无（极端坏 Cookie），容器隐藏不崩，
  与改造前降级一致。
- `favorite_description_v2` 在收藏夹门控下无 desc 数据源，置 GONE（不伪造文案）；
  容器仅显示标题「我的收藏」，点击行为不变。
- 仅改门控数据源，未动 `container_hot` 与其它容器逻辑。
