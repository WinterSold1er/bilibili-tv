# 对齐最终状态权威表（RESOLUTION）

> **权威声明（2026-12-22）**：本文是 TRI（官方对齐分诊）34 项的**最终状态权威表**。
> `BACKLOG.md` 与 `triage.jsonl` 由 `tools/alignment/build_triage.py` 幂等生成，
> 是 **2026-12-21 的初始分诊快照**，其中多项状态已过时（生成物本身不改写，
> 重跑脚本会按初始口径重新生成）；凡状态与本文冲突时，**以本文为准**。
> 本文结论只依据：当前工作树代码（文件 + 函数名，不写易漂移的精确行号）、
> `docs/alignment/INVESTIGATION-TRI-05-07.md`、`INVESTIGATION-TRI-20-33.md`、
> vectr 交接 note（#1380/#1390/#1391/#1392/#1393/#1394/#1395/#1396）、
> `docs/e2e/rounds/round-011/`（summary.json / REPORT.md / evidence/）；
> 2026-12-22 晚增补依据：`docs/e2e/rounds/round-012/`、`round-013/`、
> `round-014/`（summary.json / REPORT.md）、`docs/e2e/evidence/tv-deploy-round014.md`。
> 代码基线：HEAD `647040c`（已推送 `origin main`，父 `7bb7d29`；另 `7b0355d`
> 为 round-014 TV 部署 BLOCKED 记录）；此前 `29c8bc8`
> （TRI 对齐 + round-004~010 证据）、`d395c2a`（round-010 电视部署记录）、
> `16721d0`（线路(14) 多线路 + 重 prepare 保位修复 + round-011 证据）。
> §1 表中 TRI-25 行与 §2/§3/§4 的 2026-12-22 晚增补以 `647040c` 为准；
> 其余行仍以 `96b2793` 基线为准。

状态口径：**已实现** = 代码已落地并有单测/E2E 覆盖；**阻塞** = 数据源/端点/支付/
承载能力未证实或栈内无等价能力，不做假入口；**不适用** = 官方形态在 app 架构下
无对应场景；**记录差异** = 已调查、结论为有意裁剪或与官方一致，保留差异记录。

## 1. TRI 34 项最终状态表

| ID | 标题 | 状态 | 实现 / 结论证据（文件 + 函数） | 对应测试或调查文档 |
|---|---|---|---|---|
| TRI-01 | 首页连按 UP 3 次（500ms 内）无「按【返回键】回到顶部」提示 | 已实现 | `MainActivity.java`：UP 计数（3 次 / 500ms 窗口）→ `Toast`（`R.string.main_scroll_to_top`）；纯逻辑判定供单测 | `docs/e2e/rounds/round-011/REPORT.md`（单测 655）；`BACKLOG.md` 初始条目 |
| TRI-02 | 弹幕子菜单缺 5205「记忆弹幕开关状态」 | 已实现 | `PlayerActivity.java`：弹幕设置 overlay 首组 `player_dm_remember_switch`；`Prefs.java` 弹幕开关持久化键 | round-011 单测 / E2E step14 设置面板 |
| TRI-03 | 弹幕子菜单缺 5206「底部字幕区域防挡」 | 已实现 | `PlayerActivity.java`：弹幕设置 overlay「底部字幕区域防挡」开关；`Prefs.java` `dm_bottom_avoid` 键；`DanmakuView` 轨道避让 | round-011 单测 |
| TRI-04 | 「更多」(9) 子面板整体缺失：906 进度显示 / 902 视频信息 / 911 在线人数显示无入口 | 已实现（部分） | `PlayerSettingsPanel.java`：「更多」二级面板（`toggleMoreState` / `moreRowValueRes`）；906 进度显示、911 在线人数显示已落地；902 视频信息复用 `PlayerActivity` 已有视频信息数据；**903/907/910 显式阻塞，不展示入口** | `docs/alignment/INVESTIGATION-TRI-05-07.md`；round-011 E2E step14 |
| TRI-05 | 音量均衡(49) 子面板缺失：影音模式(492) / 标准模式(491) / 关闭(490) | 阻塞 | ExoPlayer 栈无 loudnorm 等价 DSP（`PlayerActivity` / `PlayerSettingsPanel` 无音量均衡行）；不做假按钮 | `INVESTIGATION-TRI-05-07.md`（阻塞判定） |
| TRI-06 | 举报(47) 入口缺失 | 阻塞 | 举报提交端点与字段未证实；`PlayerActivity` 仅登记缺口注释，无假入口 | `INVESTIGATION-TRI-05-07.md` |
| TRI-07 | 「不感兴趣」(34) 底栏入口缺失 | 已实现 | `PlayerActivity.java`：`btn_menu_disliked`（行1 点赞与收藏之间）；`BiliClient.java` dislike 写端点 | round-011 单测 / E2E step13 |
| TRI-08 | 播放方式(25) 仅「自动连播」二值，缺「单集循环」(2503) | 已实现 | `PlayerSettingsPanel.java`：三态 `nextPlayMode` / `clampPlayMode` / `getPlayMode`（自动连播 / 单集循环 / 单集）；`PlayerActivity.handleVodEndedByPlayMode` 按模式收尾 | round-011 单测 |
| TRI-09 | 「视频同款」(53) 入口缺失 | 阻塞 | 打开形态与数据端点未证实；无入口 | `INVESTIGATION-TRI-05-07.md` |
| TRI-10 | 「去看原片」(39) 入口缺失 | 阻塞 | 原片字段来源未证实；无入口 | `INVESTIGATION-TRI-05-07.md` |
| TRI-11 | 「正在直播」(42) 入口缺失 | 阻塞 | UP 主开播状态数据源未证实；无入口 | `INVESTIGATION-TRI-05-07.md` |
| TRI-12 | 「听视频」(54) 入口缺失 | 阻塞 | 音频模式 / 屏蔽画面语义未取证（smali）；无入口 | `INVESTIGATION-TRI-05-07.md` |
| TRI-13 | 「播放列表」(33) 入口缺失 | 已实现 | `PlayerActivity.java`：播放列表入口（队列 ≥2 时可见），复用当前队列数据 | round-011 单测 / E2E step13 |
| TRI-14 | 「多视角切换」(15) 入口缺失 | 阻塞 | 多视角数据（aid/cid 多路）端点未证实；无入口 | `INVESTIGATION-TRI-05-07.md` |
| TRI-15 | 「为TA充电」(59) 入口缺失 | 阻塞 | 充电面板 / 支付链路未证实；TV 端支付未核前不做假入口 | `INVESTIGATION-TRI-05-07.md` |
| TRI-16 | 「跳过片头片尾」(907) 缺失 | 阻塞 | playurl 响应无片头片尾分段数据（`BiliClient` 无 intro/ed 字段）；无入口 | `INVESTIGATION-TRI-20-33.md` 范围外，数据未证实 |
| TRI-17 | 「镜像播放」(908) 缺失 | 已实现 | `PlayerSettingsPanel.java`：「更多」二级面板 908 开关（`toggleMoreState`）；`Prefs.getMirrorPlayback` / `setMirrorPlayback`；`PlayerActivity.mirrorScaleX`（`setScaleX` 翻转画面） | round-011 单测 |
| TRI-18 | 「问题反馈」(903) 缺失 | 阻塞 | 903 独立提交端点 / 表单字段未证实；「更多」子面板显式不展示 | `INVESTIGATION-TRI-20-33.md` 范围外，端点未证实 |
| TRI-19 | 弹幕子菜单行序与官方 button 组不一致（速度在官方第 2 位、app 在末组） | 已实现 | `PlayerActivity.java`：弹幕设置 overlay 组序按官方 button 组重排（5205 → 5201 速度 → 5202 字号 → 5203 不透明度 → 5204 显示区域 → 5206 防挡）；类型屏蔽保留末组并注明非官方组 | round-011 单测 |
| TRI-20 | 加载更多无可见加载态（run-001/run-002 `loading_seen=False`） | 记录差异 | `FeedPage` / `ChannelPage` / `PgcPartitionPage`：官方无 footer spinner UI；保留现有加载门控与 footer 错误态，不新增 spinner | `INVESTIGATION-TRI-20-33.md`（TRI-20） |
| TRI-21 | Main BACK 退出路径无 500ms 去抖（官方 onBackPressed 有 500ms 去抖 + 回选中 tab） | 不适用 | `MainActivity.handleBackKeyExit`：`exitDialog.isShowing()` 守卫等价防双弹；app 无 ViewPager，「回选中 tab」分支无对应场景 | `INVESTIGATION-TRI-20-33.md`（TRI-21） |
| TRI-22 | 播放器双按 BACK 退出窗口 3000ms 与官方 `double_back_exit_play` 窗口未核 | 已实现 | `PlayerActivity.java`：`EXIT_BACK_HINT_WINDOW_MS` + `shouldExitOnSecondBack` 纯逻辑（窗口内再按 BACK 退出）；官方窗口常量未逐行取证，当前以纯逻辑 + 单测为准 | round-011 单测 |
| TRI-23 | 首页 MENU 键无可见状态变化（run-001 F014） | 不适用 | 官方 `MainActivity` smali 无 `KEYCODE_MENU`（0x82）分发分支；app `MainActivity` 亦无 MENU 分支，与官方一致 | `INVESTIGATION-TRI-20-33.md`（TRI-23） |
| TRI-24 | 历史页深层滚动 BACK 直接 finish，无先回顶（官方各页 go2Top 模式） | 记录差异 | 官方 HistoryFav BACK 不回顶（`HistFavBase.onKeyDown` 语义与官方一致：收藏文件夹内 BACK 关文件夹，其余退出） | `INVESTIGATION-TRI-20-33.md`（TRI-24） |
| TRI-25 | 官方登录方式（手机/密码/康佳通行证）未核：app 现仅 TV 扫码 | **已实现** | `LoginActivity.java` 单页三模式（扫码 / 手机号验证 / 账号密码）：`LoginModeStateMachine`（面板可见性纯状态机）、`LoginBusyState`、`SmsResendGate`（短信重发门控）、`PassportCrypto`（签名公共参数 / RFC3986 编码 / did16 近似）、`TvPassportHttp` / `TvSmsClient` / `TvAccountClient` / `TvAuthClient` / `TvAuthStore`；多轮 reviewer 18/20/21 REJECT → 整改 → reviewer-22 APPROVE；E2E step18 只切模式不登录验证三面板。**未证实 / 降级项**：native `signQuery` 细节未逐行取证、deviceDid 为近似实现、`top_speed` / `teenager_mode` 等降级为 `"0"`、memory / mode_switch 等未实现；手机号 / 账号密码真实登录未做真机短信验证（详见代码注释与 vectr 交接） | `INVESTIGATION-TRI-20-33.md`（TRI-25 原始调查）；`LoginModesTest` / `LoginReviewer21FixTest` / `PassportCryptoTest`；round-012~014 E2E step18 PASS |
| TRI-26 | 触底翻页无预取阈值：仅 `lastVisible ==` 末位才加载（官方 prePosition 提前触发） | 已实现 | `FeedPage.shouldLoadMore` / `ChannelPage.shouldLoadMore` / `PgcPartitionPage.shouldLoadMore`：`PREFETCH_MARGIN = 2` 提前触发（官方 prePosition 口径） | round-011 单测 |
| TRI-27 | DPAD_DOWN 触底直达加载未实现：仅靠 RecyclerView 滚动监听 | 已实现 | 上述三页 `shouldLoadMoreOnDpadDown`（持焦进预取窗口 / 末位无位移时 DPAD_DOWN 直达加载），滚动监听保留 | round-011 单测 |
| TRI-28 | 官方 `back_left_side`「按【返回键】回侧边列表」提示未实现 | 不适用 | `MainActivity.decideBackAction` 四段（覆盖页 / 恢复 tab 行 / 回顶 / 退出）无侧边列表概念；app 无对应 UI | `INVESTIGATION-TRI-20-33.md`（TRI-28） |
| TRI-29 | 线路(14) 仅在设置面板行2，官方为底栏一级 tab | 已实现 | `PlayerActivity.java`：底栏 `btn_menu_line` 一级入口（直播复用 `currentLivePlayInfo.lineUrls` 不重取、VOD `selectLineFromCandidates` 全候选选址）；`LivePlayInfo.java` `lineUrls` / `lineNames` / `wrapLineIndex`；`PlayerSettingsPanel.nextLineIndex(current, size, direction)` 全 wrap；设置面板行保留、双入口同源（`line_index` 持久化） | `PlayerLiveVodLineTest`（15 项）；reviewer-11 REJECT → 整改 → reviewer-12 APPROVE；round-011 E2E |
| TRI-30 | 弹幕开关(35) 状态文案与官方 checked/unchecked 语义未核 | 已实现 | `PlayerActivity.java`：弹幕切换标签按 `danmakuEnabled` 显示当前状态；切换 toast `player_hint_danmaku_on` / `player_hint_danmaku_off` | round-011 单测 |
| TRI-31 | 播放方式 2501「自动连播」勾选态 / 持久化语义未核 | 已实现 | `PlayerSettingsPanel.java`：三态互斥单选 + `setPlayMode` 持久化键 `play_mode`；与 TRI-08 同一改造 | round-011 单测 |
| TRI-32 | PlayerActivity DPAD_UP 唤起控制条 / 收起语义未核（与官方 MENU 长按唤条对照） | 记录差异 | 可见态 UP 行为与官方一致；隐藏态唤条无官方反证，保留现有 DPAD_UP 路由 + MENU 长按（500ms）唤条 | `INVESTIGATION-TRI-20-33.md`（TRI-32） |
| TRI-33 | 直播「弹幕开关」(901) 与「更多」(46) 子面板未核：app 直播单行仅并入弹幕按钮 | 已实现 | `PlayerActivity.java`：直播形态 901 弹幕开关并入直播单行菜单（`btn_menu_danmaku`）；903 问题反馈仍阻塞（见 TRI-18），故「更多」子面板仅含已证实项 | round-011 E2E step11/13 |
| TRI-34 | 设置面板「更多」行 OK 键死行：确认无附加动作（应打开二级面板） | 已实现 | `PlayerSettingsPanel.java`：`onConfirm` 在「更多」行打开二级面板（906/908/911），BACK 返回主面板并回焦「更多」行；与 TRI-04 同一改造 | round-011 单测 / E2E step14 |

**汇总**：已实现 19 项（含 TRI-04 部分落地、TRI-33 的 901 部分、TRI-25 三模式
对齐——未证实/降级项见 TRI-25 行，不夸大为全部细节已证实）；阻塞 9 项
（TRI-05、09、10、11、12、14、15、16、18；另 TRI-04/33 中的 903/907/910 子项显式阻塞，不另计数）；
不适用 3 项（TRI-21、23、28）；记录差异 3 项（TRI-20、24、32）。19+9+3+3=34，无悬空项。
34 项均已给出结论，无悬空项；阻塞项的解锁条件见 §2 与 §3。

## 1.1 个人中心页重建（2026-12-22，`647040c`）

> 本节为 TRI 34 项之外的个人中心重建收口，与 §2「关于我们 / 用户协议 / 设置列表」
> 及「我的资产 / 权益中心」缺口直接相关。规格来源：worker-mine-page-p1 /
> reviewer-19（vectr #1412/#1416/#1418/#1420/#1421）。

### 旧错配发现

reviewer-17 发现旧「我的覆盖页」错误复刻首页 `VipHeader`：自造会员影视榜 /
大卡 / 小卡 / `live_square_entry`、自研说明弹窗等，decoded 无证据。按官方
`MainMyFragment` 重建独立 `MineActivity`，删除旧覆盖页与全部自造入口。

### Phase 1 实现内容（已实现）

- 独立 `MineActivity`（`ScaledActivityBase`，Manifest `exported=false` 横屏）+
  `MinePageLogic`（零 Android 依赖：label→code 13 项、fallback 10 项
  `[0,8,11,1,4,5,6,7,12,15]`、服务端 `personal_center` 优先 + 去重 + 全未知回落、
  `vip_bar` gating、容器计数）；
- 结构：`info_bar`（myinfo 覆盖兜底）、`vip_bar`（combine gating）、收藏 /
  稍后再看 / 最近常看三大容器、我的资产（`cl_my_asset`）、history「我在看」
  （`LocalHistoryStore`，PGC/VOD 分流播放）、`settings_title`「常用功能」+
  `setting_rv` 6 列网格（fallback 10 项）；
- `BiliClient` 容器 API（personal_center / myinfo / combine / cheese fav /
  watch_later / follow）参数、Cookie、`tv_brand` 官方口径修正；日志脱敏
  `access_key`；
- 删除：旧 overlay、`page_account.xml`、`live_square_entry`、会员影视榜、
  自研说明弹窗 `showAcctNoticeDialog`；`MainActivity` 6 处入口改
  `startActivity(MineActivity)`；收藏容器已接 `FavActivity MODE_FAV`。

### 已修复

- 关于入口：setting grid `about`（code 4）→ `AboutActivity` 已通，step15/16
  经 MineActivity → 关于 → 用户协议 → `LegalTextActivity` PASS（round-013/014）；
- 「子 TextView 吞点击」：debugger-mine-nav 实证命中 `setting_title` 子视图时
  触摸被子 TextView 消费不冒泡到 root；修复后 reviewer-27 APPROVE；
- `BiliClient` 容器参数 / Cookie / `tv_brand` 官方口径修正（reviewer-23 整改后
  Models 字段名按 decoded 真实 JSON 名修正，含 `name` / `vip` / `due_date` 等）。

### Phase 2/3 未实现（点击安全 no-op，不做假入口）

setting grid 其余 12 项目标页（`setting_activity` / `privacy_settings` /
`notification_center` / `net_diagnosis` / `player_lab` / `help_feedback` /
`change_mode` / `upgrade` / `player_check` / `permission_info` webview /
`proj_guide` webview / `tv_assistant`）、`switch_account`、vip_bar 四钮点击
（vip_buy / privilege / capital / coupon → H5 或缺数据）、`cl_my_asset` →
`/coupon`、container_watch_later / hot 点击、`his_favo_guide_model`；WebView /
H5 宿主无，资产 / 权益 H5 需 TV `access_key` + WebView，myinfo / combine
需 `access_key` 实测。详见 §4 与 `docs/alignment/PHASE2_BACKLOG.md`。

### 审查 / 测试结果

reviewer-23 / 24 REJECT → 整改 → reviewer-25 APPROVE；debugger-mine-nav
修复点击转发 → reviewer-27 APPROVE；全量单测 **741/0/0/0**（56 个 XML，
含 `MinePageTest` 等）；E2E step04 MineActivity 锚点 PASS（round-013/014）。

## 2. reviewer-4 额外缺口（`docs/alignment` 仅 vectr note #1380 留档）

| 缺口 | 状态 | 证据 / 原因 | 解锁条件 |
|---|---|---|---|
| 直播线路(14) | **已实现** | 官方证据与实现规格见 vectr #1380（`live_stream_v2` / `LiveLine` / `LineMenuData`）；实现见 TRI-29 行证据；reviewer-11 REJECT → 整改 → reviewer-12 APPROVE（vectr #1390/#1392） | —（已随 `16721d0` + round-011 部署电视） |
| 「关于我们 / 用户协议 / 隐私政策 / 设置列表」入口 | **已实现（Phase 1）** | 2026-12-22 按官方 `MainMyFragment` 重建独立 `MineActivity`：`setting_rv` 6 列网格（fallback 10 项，服务端 `personal_center` 有 `access_key` 时优先），`about`（code 4）→ `AboutActivity` → 用户协议 → `LegalTextActivity` 已通（E2E step15/16 PASS，round-013/014）；`MinePageLogic.isImplementedCode` 仅放行 about，其余 code 安全 no-op。隐私政策等其余 setting 项目标页仍未实现（见 §1.1 / `PHASE2_BACKLOG.md`），且无 `access_key` 时服务端 `settings` 字段仍为空、回落 fallback——模拟器登录态仍为 Web Cookie（`bilitv_auth`，`uname=lsCoco`），`TvAuthStore` 无 `access_key` | 其余 setting 目标页需逐页实现 / 实测；服务端 `settings` 结构需 TV `access_key` 登录态实测 |
| 「我的资产 / 权益中心」 | 阻塞 | 官方 `x/tv/user/combine?access_key=` 的 `personal_card.vip_jump_url` / `AssetInfo.jump_url` 走 H5 通用路由；app 无 WebView / H5 宿主，无 `access_key` 时字段为空。旧自研说明弹窗 `showAcctNoticeDialog` 已随个人中心重建删除；Phase 1 仅做 `vip_bar` / `cl_my_asset` 展示 gating（无数据 GONE），点击安全 no-op | 需 TV `access_key` + H5 / WebView 承载；combine 响应需 `access_key` 实测 |
| 播放方式 mode 4 列表循环 | 不适用 | 仅 legacy 定义；menu JSON 只有 2501 / 2503 可达 | — |

## 3. 审查与验证闭环

- **线路(14) 直播 + VOD 多线路**：reviewer-11 REJECT → worker-live-line-fix 整改
  （vectr #1390）→ reviewer-12 **APPROVE**（vectr #1392）。
- **TV 播放重 prepare 保位修复**：worker-tv-playback-fix / fix2 统一 restore intent
  （`resolveRestoreSeekMs` 边界 + 全部重 prepare 触发点 arm / 消费 / 失效，
  `switchToSeason` 等收口）→ reviewer-13 REJECT → 整改（vectr #1394）→ reviewer-14
  **APPROVE**（vectr #1395）；新增 `PlayerReprepareRestoreTest` 等单测。诊断见
  `docs/e2e/evidence/tv-playback-bug-diagnosis.md`。
- **单测**：round-011 实跑 **655 tests / 0 failures / 0 errors / 0 skipped**
  （`docs/e2e/rounds/round-011/REPORT.md` §1，52 个 XML 强制重跑）。
- **登录三模式**：reviewer-18 / 20 / 21 REJECT → 整改 → reviewer-22 **APPROVE**；
  单测 655 → 738（round-012）→ **741/0/0/0**（round-013/014，56 个 XML）；
  未证实 / 降级项见 §1 TRI-25 行。
- **个人中心 Phase 1**：reviewer-23 / 24 REJECT → 整改 → reviewer-25 **APPROVE**；
  debugger-mine-nav 修复「子 TextView 吞点击」→ reviewer-27 **APPROVE**；
  E2E 工具 reviewer-26 / 28 REJECT → 整改 → reviewer-29 **APPROVE**
  （selftest 412/412）。
- **E2E**：round-011（`docs/e2e/rounds/round-011/`）18 步 exit 0，步骤
  **PASS 14 / FAIL 0 / UNVERIFIED 4**；断言 **P83 / F0 / U4**（87 条）；
  `defects.json` 为 `[]`（NEW_DEFECTS 0）。UNVERIFIED：step03（服务端气泡无
  历史 / 收藏入口）、step07 动态区「猜你想搜」（服务端 `hot_guess.list` 当前为空，
  数据态；「大家都在搜」PASS）、step15/16（官方 VIP 中心无关于 / 用户协议入口，
  `AboutActivity` / `LegalTextActivity` 无官方 UI 入径）。
  APK：7,715,142 B，sha256
  `bdc2f7eae1ed090451a9a73c0ea81885ecb9feeb91f94d93bfac0d14d3752d01`。
- **E2E 最终验收轮 round-014**（`docs/e2e/rounds/round-014/`）：19 步 exit 0，
  步骤 **PASS 17 / FAIL 0 / UNVERIFIED 2**；断言 **P104 / F0 / U2**（106 条）；
  `defects.json` 为 `[]`（NEW_DEFECTS 0）；单测 **741/0/0/0**；APK 7,749,210 B，
  sha256 `2e44112d4be9012415554d749652de3fd077c3d2580d48de6bc0ce41fd816c80`；
  commit `647040c`；selftest `run_round.py` **412/412**、`pngstat.py` 12/12。
  与 round-013 完全一致（app 源码自 round-013 后未改，仅工具安全整改
  selftest 409→412）。UNVERIFIED 2 均为数据态：step03 气泡行无历史 / 收藏
  气泡、step07「猜你想搜」缺失（`hot_guess` 空，「大家都在搜」PASS）。
  round-012（PASS 13 / FAIL 2 / UNVERIFIED 4，738 tests，APK `86bdc108`）的
  step04 锚点 / step12 首帧 FAIL 与 step15/16 未达均已在 round-013 修复验证。
- **TV 部署**：round-010 APK（`945872d6…`，7,709,582 B）2026-12-22 19:19:00 部署
  TCL 电视，记录 `docs/e2e/evidence/tv-deploy-round010.md`（commit `d395c2a`）；
  round-011 APK（`bdc2f7ea…`）20:16:34 部署，记录
  `docs/e2e/evidence/tv-deploy-round011.md`（commit `96b2793`）。保位修复随
  round-011 装入电视；**用户复测确认待定**。round-014 部署尝试 **BLOCKED**
  （2026-12-22 23:08–23:10，电视 `192.168.15.127:5555` adb offline、隧道正常，
  未安装、未发 POWER / 未唤醒），记录
  `docs/e2e/evidence/tv-deploy-round014.md`（commit `7b0355d`）；**电视当前
  仍为 round-011 APK**（`bdc2f7ea…`），round-014 APK 尚未入电视。
- 历史轮次（round-004~010）逐轮数字见 `docs/e2e/FINAL_ACCEPTANCE_REPORT_ALIGNMENT.md`
  §4 与各轮 `REPORT.md`；round-008 step17 的 2 个 NEW_DEFECT 已诊断为工具断言过时
  （`docs/e2e/rounds/round-008/DIAGNOSIS-step17.md`），round-009 step17 恢复 PASS。

## 4. 剩余阻塞项（按解锁条件归类）

1. **需 TV `access_key`（扫码登录）**：服务端 `personal_center` 的 `settings`
   结构实测、myinfo / combine 响应实测；我的资产 / 权益中心（另需 H5 /
   WebView 承载）。关于 / 用户协议入口已随个人中心 Phase 1 实现，不再阻塞。
2. **端点 / 数据未证实**：TRI-05（DSP 能力）、06、09、10、11、12、14、15、16、18。
3. **数据态（非缺陷）**：step03 气泡、step07「猜你想搜」随服务端数据变化而 UNVERIFIED。
4. **个人中心 Phase 2/3**：setting grid 其余 12 项目标页、`switch_account`、
   vip_bar 四钮、`cl_my_asset` → `/coupon`、watch_later / hot 点击、
   `his_favo_guide_model`——任务清单见 `docs/alignment/PHASE2_BACKLOG.md`。
5. **TV 部署**：round-014 APK 未入电视（BLOCKED，电视不可达）；待物理唤醒后
   重跑部署流程。电视当前为 round-011 APK。

> 本表为对齐阶段收口文档；后续若解锁条件满足，应逐项补实现并以新一轮 E2E 复验，
> 而非直接改写 `BACKLOG.md` / `triage.jsonl` 生成物。
