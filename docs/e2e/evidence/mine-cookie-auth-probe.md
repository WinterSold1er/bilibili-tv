# Mine Web Cookie 鉴权探针（mine-cookie-probe）

日期：2026-12-23 · 设备：emulator-5556（root，`ANDROID_ADB_SERVER_PORT=5041`）
登录态：Web Cookie（`bilitv_auth` uname=lsCoco，`AuthSession.isLogin()` 为真），
`TvAuthStore` 无 access_key。安装前后核对：`firstInstallTime=2026-12-18 04:02:31`
不变、uname=lsCoco 不变（`install -r`，未卸载/未 pm clear/未退出登录）。

## 结论：部分成功，保留改动

Web Cookie 态以空 `access_key`（get/getRaw 通道自动携带 `AuthSession` Cookie）
调用 6 个 Mine 接口：**4 个 code==0 返回真实数据；cheese code==0 但 data 为空
（该账号无 cheese 收藏，非鉴权失败）；follow code=-400（Cookie+空 key 被拒，
容器隐藏）**。`loadData` 门控由旧 `hasKey = !empty(TvAuthStore.access_key)`
改为统一登录谓词 `MinePageLogic.isLoggedIn(AuthSession.isLogin(), TvAuthStore.isValid())`，
无登录仍不调；TV 登录态仍带真实 access_key。失败/空数据仍走本地 fallback 或
容器隐藏，不崩、不伪造。follow 的 -400 在 getRaw 通道下与改动前视觉等价
（容器隐藏），故不为单个接口回滚统一门控。

## 接口实测（冷态直启 `am start -W -n com.wintersold1er.bilitv/.MineActivity`，等 6-7s）

判读方法：`get()`（myinfo/combine/personal_center）信封 code!=0 或 data 空时
`JsonCallback` 必打 `response rejected` 日志并走 onError——全程无该日志且 UI
出现仅 onSuccess 能产生的服务端字段 ⇒ code==0 且 data 非空。`getRaw()`（cheese/
to_views/follow）不校验信封 code，故临时加 `TEMP-PROBE` 日志（记录信封 code，
实测后已撤除、git diff 中 BiliClient 无残留）直读 code：

| 接口 | 实际 code | 结果 | UI 证据 |
|---|---|---|---|
| `/x/tv/account/myinfo` | **0**（无 rejected 日志 + 服务端字段覆盖） | ✅ 成功 | name=lsCoco、**UID 9261535**（兜底 TvAuthStore.mid()=0 只会显示「UID」）、**Lv.6**（兜底只会显示 VIP 态文案） |
| `/x/tv/user/combine` | **0**（同上） | ✅ 成功 | **vip_bar 出现**：超级大会员、`开通会员立享丰富权益`、`立即开通`、`权益中心` |
| `/x/tv/personal_center` | **0**（同上） | ✅ 成功 | settings 经 `bindSettingsFromServer`：版本升级行出现 `已是最新版本` 副文案（fallback prompt 恒 null）；共 10 项：设置/模式切换/帮助与反馈/版本升级/关于我们/网络诊断/播放实验室/协议&隐私保护/播放检测/扫码投屏 |
| `/x/tv/cheese/fav/list` | **0**（TEMP-PROBE 实读） | ⚠️ data 空 | 收藏容器隐藏：`countContainerItems`=0（data 空数组），鉴权通过 |
| `/x/tv/to_views` | **0**（TEMP-PROBE 实读） | ✅ 成功 | **稍后再看容器可见**（与 round-023 cards=2 同源） |
| `/x/tv/follow` (follow_type=1) | **-400**（TEMP-PROBE 实读） | ❌ 被拒 | 最近常看容器隐藏：code!=0 → `countContainerItems`=0 |

撤除 TEMP-PROBE 后重装最终构建复验：6 个 GET 全部发出、无 rejected/无
FATAL、UI 与探针构建一致（mine_final.*）。

截图/dump：`docs/e2e/evidence/mine-cookie-probe/mine_top2.png/.xml`（顶部：
info_bar/vip_bar/稍后再看）、`mine_settings.png/.xml`（settings 10 项）、
`mine_final.png/.xml`（撤除 TEMP-PROBE 的最终构建复验，UI 一致）。

## 顺带修复：冷态直启 Prefs.init 崩溃

首次改门控后冷态直启崩溃：`loadData → fetchMyInfo → AuthSession.getCookieHeader()
→ Prefs.buvid3()` 抛 `IllegalStateException: Prefs.init(Context) 未调用`
（改动前 hasKey=false 掩盖了 MineActivity.onCreate 缺 Prefs.init）。
已在 `MineActivity.onCreate` 首行补 `Prefs.init(this)`（与各 Activity 同口径），
重装后 COLD 启动 336ms 正常。

## 代码改动（未 commit/push）

- `MineActivity.loadData`：`hasKey` → `loggedIn` 统一谓词；`accessKey` 仍为
  TV 有效时取真实 key、否则 `""`；`onCreate` 补 `Prefs.init(this)`。
- `MinePageLogic.isLoggedIn` 注释同步（loadData 现用该谓词）。
- `MinePageTest.loadDataGatesOnUnifiedLoginWithEmptyAccessKeyForCookieState`（新增 1 个）：
  断言门控/空键/6 个 fetch 在门控内/无 hasKey/冷启 Prefs.init 先于 loadData。

## 测试

`./gradlew :app:processDebugResources :app:testDebugUnitTest --offline`
→ **BUILD SUCCESSFUL，total=944, skipped=0, failures=0, errors=0**
（943 基线 + 1 新增）。构建：`:app:assembleRelease --offline` 成功。

## 对 E2E step04/19/21/24 的影响预测

- step04（Mine 登录态/头像昵称）：Cookie 态下 UID/Lv 由服务端覆盖本地兜底，
  断言若只认兜底文案需放宽；头像/昵称一致。
- step19/21/24（settings/vip_bar/容器相关）：settings 仍为 10 项且 title 与
  fallback 一致（本实测无 title 变化），但数据来源变为服务端
  （版本升级副文案出现）；vip_bar 在 Cookie 态现会渲染（此前恒隐藏）；
  稍后再看容器现可见（此前恒隐藏）。相关步骤如断言「vip_bar/容器隐藏」须改为
  按登录态条件断言。TV-only 与未登录路径行为不变。
- follow 在 Cookie 态 code=-400 已实读确认（非 -101）；如后续要让最近常看在
  Cookie 态也显示，需另行证实该接口的签名/access_key 要求，当前统一门控在
  失败时视觉等价，无需为此回滚。

## 风险

- 仅模拟器单账号（lsCoco）实测，真机 Cookie 态未验；服务端策略可能随时变化，
  失败时各回调降级保持原状。
