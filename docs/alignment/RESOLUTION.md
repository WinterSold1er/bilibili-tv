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
> 2026-12-23 增补依据：Phase 2 首批 commit `a8b5fb7`（父 `ae77171`）、
> `docs/e2e/rounds/round-015/REPORT.md` 与 `evidence/phase2-supplement.md`、
> `docs/e2e/evidence/tv-deploy-round014.md` §7 重试记录（2026-12-22 23:20–23:22，
> 仍 BLOCKED）；`docs/e2e/evidence/tv-deploy-round015.md`（2026-12-23
> 00:33–00:34，两轮均因跳板机 `weather` 离线 BLOCKED、未安装），电视当前
> 仍为 round-011 APK。
> 2026-12-23 Phase 2b 增补依据：commit `16f0abf`（父 `31ed8e6`）、
> `docs/e2e/rounds/round-016/`（summary.json / defects.json / REPORT 缺失的留档
> summary/defects/asserts/dumps 与 `evidence/phase2b-supplement*.md`）、
> `docs/e2e/rounds/round-017/`（REPORT.md / summary.json / `evidence/phase2b-supplement.md`
> / `evidence/build-and-tests.txt`）。`docs/e2e/evidence/tv-deploy-round017.md`
> 已由另一成员生成：`docs/e2e/evidence/tv-deploy-round017.md`（2026-12-23 01:45–01:46，BLOCKED：跳板机 `weather` 离线，未安装）；本文只读引用、未修改。电视当前仍为 round-011 APK。
> 2026-12-23 Round 5 增补依据：commit `df8e86e`（父 `8842274`，已推送），
> `docs/e2e/rounds/round-018/`（`REPORT.md` / `summary.json` / `defects.json` /
> `evidence/build-and-tests.txt` / `evidence/upgrade-supplement.md`）。
> `docs/e2e/evidence/tv-deploy-round018.md` 已由另一成员生成（2026-12-23
> 02:47–02:48，BLOCKED：跳板机 `weather` 离线，未安装），本文只读引用、
> 未修改；电视部署状态仍按 round-011 APK 口径（见 §4 第 5 项）。
> 2026-12-23 Round 6 增补依据：commit `f795500`（父 `be0bd92`，已推送），
> `docs/e2e/rounds/round-019/`（`REPORT.md` / `summary.json` / `defects.json` /
> `evidence/build-and-tests.txt` / `evidence/setting-supplement.md`）、
> `docs/e2e/rounds/round-020/`（`REPORT.md` / `summary.json` / `defects.json` /
> `evidence/build-and-tests.txt` / `evidence/smoke-supplement.md`）。
> `docs/e2e/evidence/tv-deploy-round020.md` 已由另一成员生成（2026-12-23
> 03:41，BLOCKED：跳板机 `weather` 离线，未安装），本文只读引用、
> 未修改；电视部署状态仍按 round-011 APK 口径。
> 2026-12-23 Round 7 增补依据：commit `97b70e8`（父 `ede5b45`，已推送），
> `docs/e2e/rounds/round-021/`（`REPORT.md` / `summary.json` / `defects.json` /
> `evidence/build-and-tests.txt` / `evidence/playerlab-supplement.md`）、
> `docs/e2e/rounds/round-022/`（`REPORT.md` / `summary.json` / `defects.json` /
> `evidence/build-and-tests.txt` / `evidence/smoke-supplement.md`）。
> `docs/e2e/evidence/tv-deploy-round022.md` 已由另一成员生成（2026-12-23
> 04:42，BLOCKED：跳板机 `weather` 离线，未安装），本文只读引用、
> 未修改；电视部署状态仍按 round-011 APK 口径。
> 2026-12-23 Round 9 增补依据：commit `13f161c`（父 `db2f94b`，已推送），
> `docs/e2e/rounds/round-026/`（`REPORT.md` / `summary.json` / `defects.json` /
> `evidence/build-and-tests.txt`）；reviewer-70 TRI 阻塞项复查（vectr #1581）。
> `docs/e2e/evidence/tv-deploy-round026.md` 已由另一成员生成（2026-12-23
> 06:54，BLOCKED：跳板机 `weather` 离线，未安装），本文只读引用、
> 未修改；电视部署状态仍按 round-011 APK 口径。
> 2026-12-23 Round 10 增补依据：commit `7721f9a`（父 `2ab3408`，已推送），
> `docs/e2e/rounds/round-027/`（`REPORT.md` / `summary.json` /
> `defects.json` / `evidence/build-and-tests.txt` /
> `evidence/ui-polish-smoke.md`）；reviewer-73 TV playurl / `AutoPlayCard`
> 取证（vectr #1594）。`docs/e2e/evidence/tv-deploy-round027.md` 已由
> 另一成员生成（2026-12-23 07:19，BLOCKED：跳板机 `weather` 离线，未
> 安装），本文只读引用、未修改；电视部署状态仍按 round-011 APK 口径。
> 2026-12-23 Round 11 增补依据：commit `ecd8afe`（父 `df1eebf`，已推送），
> `docs/e2e/evidence/mine-cookie-auth-probe.md`（+ `mine-cookie-probe/` 截图
> / dumps）、`docs/e2e/rounds/round-028/`（`REPORT.md` / `summary.json` /
> `defects.json` / `evidence/mine-data-supplement.md` + `mine-supplement/`）。
> `docs/e2e/evidence/tv-deploy-round028.md` 已由另一成员生成（2026-12-23
> 07:45，BLOCKED：跳板机 `weather` 离线，未安装），本文只读引用、未修改；
> 电视部署状态仍按 round-011 APK 口径。
> 代码基线：HEAD `647040c`（已推送 `origin main`，父 `7bb7d29`；另 `7b0355d`
> 为 round-014 TV 部署 BLOCKED 记录）；此前 `29c8bc8`
> （TRI 对齐 + round-004~010 证据）、`d395c2a`（round-010 电视部署记录）、
> `16721d0`（线路(14) 多线路 + 重 prepare 保位修复 + round-011 证据）。
> §1 表中 TRI-25 行与 §2/§3/§4 的 2026-12-22 晚增补以 `647040c` 为准；
> 其余行仍以 `96b2793` 基线为准。
> §1.2 与 §2/§3/§4 的 2026-12-23 增补以 `a8b5fb7` 为准。
> §1.3 与 TRI-04/18/33 行、§3/§4 的 Phase 2b 增补以 `16f0abf` 为准。
> §1.4 与 §3/§4 的 Round 5 增补以 `df8e86e` 为准。
> §1.5 与 §1.1/§3/§4 的 Round 6 增补以 `f795500` 为准。
> §1.6 与 §1.1/§2/§3/§4 的 Round 7 增补以 `97b70e8` 为准。
> §1.8 与 §3/§4 的 Round 9 增补以 `13f161c` 为准；TRI-06 状态以
> reviewer-70 复查（vectr #1581）为准。
> §1.9 与 §3/§4 的 Round 10 增补以 `7721f9a` 为准；TRI-09/10/11/15/16
> 数据源纠正以 reviewer-73 取证（vectr #1594）为准。
> §1.10 与 §2/§3/§4 的 Round 11 增补以 `ecd8afe` 为准；Mine Cookie 数据
> 门控实测以 `mine-cookie-auth-probe.md` 与 round-028 补证为准。

状态口径：**已实现** = 代码已落地并有单测/E2E 覆盖；**阻塞** = 数据源/端点/支付/
承载能力未证实或栈内无等价能力，不做假入口；**不适用** = 官方形态在 app 架构下
无对应场景；**记录差异** = 已调查、结论为有意裁剪或与官方一致，保留差异记录。

## 1. TRI 34 项最终状态表

| ID | 标题 | 状态 | 实现 / 结论证据（文件 + 函数） | 对应测试或调查文档 |
|---|---|---|---|---|
| TRI-01 | 首页连按 UP 3 次（500ms 内）无「按【返回键】回到顶部」提示 | 已实现 | `MainActivity.java`：UP 计数（3 次 / 500ms 窗口）→ `Toast`（`R.string.main_scroll_to_top`）；纯逻辑判定供单测 | `docs/e2e/rounds/round-011/REPORT.md`（单测 655）；`BACKLOG.md` 初始条目 |
| TRI-02 | 弹幕子菜单缺 5205「记忆弹幕开关状态」 | 已实现 | `PlayerActivity.java`：弹幕设置 overlay 首组 `player_dm_remember_switch`；`Prefs.java` 弹幕开关持久化键 | round-011 单测 / E2E step14 设置面板 |
| TRI-03 | 弹幕子菜单缺 5206「底部字幕区域防挡」 | 已实现 | `PlayerActivity.java`：弹幕设置 overlay「底部字幕区域防挡」开关；`Prefs.java` `dm_bottom_avoid` 键；`DanmakuView` 轨道避让 | round-011 单测 |
| TRI-04 | 「更多」(9) 子面板整体缺失：906 进度显示 / 902 视频信息 / 911 在线人数显示无入口 | 已实现（部分） | `PlayerSettingsPanel.java`：「更多」二级面板（`toggleMoreState` / `moreRowValueRes`）；906 进度显示、911 在线人数显示已落地；902 视频信息复用 `PlayerActivity` 已有视频信息数据；Phase 2b 补齐 903 问题反馈（VOD/PGC 行序 906→**901 弹幕开关（第二位，见 §1.14）**→902→903→908→911，907 仅 `clipAvailable` 时动态插入，直播 46 更多面板 901→903，见 TRI-18/33）；**907 已实现（见 §1.13 / TRI-16）；910 仍显式阻塞，不展示入口** | `docs/alignment/INVESTIGATION-TRI-05-07.md`；round-011 E2E step14；round-017 补充实测；round-036~039 step26 |
| TRI-05 | 音量均衡(49) 子面板缺失：影音模式(492) / 标准模式(491) / 关闭(490) | 阻塞 | ExoPlayer 栈无 loudnorm 等价 DSP（`PlayerActivity` / `PlayerSettingsPanel` 无音量均衡行）；不做假按钮。reviewer-70 复查维持阻塞：Media3 无 loudnorm 等价能力；2026-12-24 901 / card 收口复查维持：910（49）仍缺席，不展示入口 | `INVESTIGATION-TRI-05-07.md`（阻塞判定）；reviewer-70（vectr #1581） |
| TRI-06 | 举报(47) 入口缺失 | **已实现** | reviewer-70 复查纠正：47 = `0x2f`（此前按十进制记 47 误导）。app 已有 `BiliClient.buildTvLiveFeedbackListUrl` / `fetchTvLiveFeedbackList` / `submitTvLiveFeedback`（`/x/tv/live/feedback/list`、`/x/tv/live/feedback/add`）、`PlayerActivity.openLiveFeedbackPanel`；需 `access_key` | `FeedbackDataTest` / `PlayerFeedbackPanelTest`；reviewer-70（vectr #1581） |
| TRI-07 | 「不感兴趣」(34) 底栏入口缺失 | 已实现 | `PlayerActivity.java`：`btn_menu_disliked`（行1 点赞与收藏之间）；`BiliClient.java` dislike 写端点 | round-011 单测 / E2E step13 |
| TRI-08 | 播放方式(25) 仅「自动连播」二值，缺「单集循环」(2503) | 已实现 | `PlayerSettingsPanel.java`：三态 `nextPlayMode` / `clampPlayMode` / `getPlayMode`（自动连播 / 单集循环 / 单集）；`PlayerActivity.handleVodEndedByPlayMode` 按模式收尾 | round-011 单测 |
| TRI-09 | 「视频同款」(53) 入口缺失 | 阻塞 | 53 = `0x35`。reviewer-73 纠正数据源：`AutoPlayCard` 来自独立链路 `GET /x/tv/card/view_v2`（`VideoPlayApiService`，`GeneralResponse<AutoPlayCard>`；`ad_ext.blue_link_ad` 为 `LinkAd`），**不是** `/x/tv/playurl` 响应字段；官方 `BiliAccount.getAccessKey()` 直传、无 null 守卫，Web Cookie 恒 -101（TV 族需 `access_key`+appkey/sign），无 TV `access_key` 时服务端行为未证实；无入口。**数据层已实现（§1.15，`4387249`）：`ad_ext` 解析（`blue_link_ad` 空模型占位）仅解析、不消费 / 不上报，入口仍缺席** | `INVESTIGATION-TRI-05-07.md`；reviewer-70（vectr #1581）；reviewer-73（vectr #1594）；reviewer-card-2（vectr #1675）；round-040 |
| TRI-10 | 「去看原片」(39) 入口缺失 | 阻塞 | 39 = `0x27`。reviewer-73：`AutoPlayCard.pgc_ext` 的 `entrance` / `entrance_v2` / `entrance_v3`（`buttons[].schema` / `jump_url`）→ Router `handStrUrl` 深链，数据源为 `GET /x/tv/card/view_v2`（见 TRI-09），**不是** playurl 字段；无 TV `access_key` 时阻塞；无入口。**数据层已实现（§1.15，`4387249`）：`pgc_ext` 仅解析存 `lastViewV2Card`、不消费跳转，入口仍缺席** | `INVESTIGATION-TRI-05-07.md`；reviewer-70（vectr #1581）；reviewer-73（vectr #1594）；reviewer-card-2（vectr #1675）；round-040 |
| TRI-11 | 「正在直播」(42) 入口缺失 | 阻塞 | 42 = `0x2a`。reviewer-73：`AutoPlayCard.ugc_ext.up_ext.live_room` 含 `roomId`，数据源为 `GET /x/tv/card/view_v2`（见 TRI-09），**不是** playurl 字段；无 TV `access_key` 时阻塞；`roomId` 解析成本小（→ 现有直播入口），优先级最高。**数据层已实现（§1.15，`4387249`）：`extractRoomIdFromLiveRoom` + `roomId>0` → `openLiveFromEndPage` 直播路由；待带 TV key 实测下发，入口未在实机 / 模拟器登录态验证** | `INVESTIGATION-TRI-05-07.md`；reviewer-70（vectr #1581）；reviewer-73（vectr #1594）；reviewer-card-2（vectr #1675）；round-040 |
| TRI-12 | 「听视频」(54) 入口缺失 | 阻塞 | 54 = `0x36`。reviewer-70：仅儿童模式 `BlockScreenListen` 遮罩；无入口 | `INVESTIGATION-TRI-05-07.md`；reviewer-70（vectr #1581） |
| TRI-13 | 「播放列表」(33) 入口缺失 | 已实现 | `PlayerActivity.java`：播放列表入口（队列 ≥2 时可见），复用当前队列数据 | round-011 单测 / E2E step13 |
| TRI-14 | 「多视角切换」(15) 入口缺失 | 阻塞 | 15 = `0xf`。reviewer-70：`RelatedLiveMenuData` 用 `PlayerDataSource` 多路列表，本仓直播为单格式；无入口 | `INVESTIGATION-TRI-05-07.md`；reviewer-70（vectr #1581） |
| TRI-15 | 「为TA充电」(59) 入口缺失 | 阻塞 | 59 = `0x3b`。reviewer-73：`AutoPlayCard.purchase_entry`（`button_style` / `jump_type` / `schema` 等）→ `cashier_desk` 原生收银台（非 WebView），数据源为 `GET /x/tv/card/view_v2`（见 TRI-09），无 TV `access_key` 时阻塞；涉资金，不做假入口。**数据层已实现（§1.15，`4387249`）：`purchaseEntry` 仅 9 字段模型占位、无消费入口** | `INVESTIGATION-TRI-05-07.md`；reviewer-70（vectr #1581）；reviewer-73（vectr #1594）；reviewer-card-2（vectr #1675） |
| TRI-16 | 「跳过片头片尾」(907) 缺失 | **已实现** | 2026-12-24 `2e68f2e`：`GET /x/tv/playurl`（`https` / `ts` 签名，type=1 UGC / type=2 PGC 参数）响应 `data.clip{switch,clip_list_info[]}` → `ClipPoint`（`BiliClient.fetchTvPlayUrlClip`）；纯逻辑 `ClipSkipLogic`（预警窗 `[start-5, start)` / seek 到 `end*1000` / done toast / 开关门控）+ `Prefs` 键 `skip_titles_endings`（默认 true）+ `PlayerSettingsPanel`「更多」907 动态行（仅 `clipAvailable` 时展示，行序 906/902/903/**907**/908/911）；保位 / 代际 / 回退处理（`ClipFetchGate` per-key token 防过期回调串扰）。游客态探针已证实 PGC 下发 `data.clip`（ep 276902 首段 `start=458`、`end=549`），UGC `data.clip` 恒 null → 907 行门控排除。三轮门禁 reviewer-907 REJECT → fix → reviewer-907-2 REJECT（Gate 全局单键）→ fix2 → reviewer-907-3 **APPROVE**；单测 983/0/0/0（+34 vs round-034 的 949）。round-035 补充实测预警 toast 已捕获；`6205982` 复现验证 907 行展示 / 458→549 seek / 开关关闭不再跳均 PASS（UGC 行缺席 dump UNVERIFIED，见 §1.13） | `ClipSkipLogicTest` / `TvPlayUrlClipParamsTest`；`docs/e2e/rounds/round-035/REPORT.md` §6；`evidence/clip-907-supplement.md`、`evidence/clip-907-verify.md`；reviewer-907 / 907-2 / 907-3 |
| TRI-17 | 「镜像播放」(908) 缺失 | 已实现 | `PlayerSettingsPanel.java`：「更多」二级面板 908 开关（`toggleMoreState`）；`Prefs.getMirrorPlayback` / `setMirrorPlayback`；`PlayerActivity.mirrorScaleX`（`setScaleX` 翻转画面） | round-011 单测 |
| TRI-18 | 「问题反馈」(903) 缺失 | **已实现** | Phase 2b：`PlayerActivity` 点击 903 暂停播放（`userPaused`）并 `startActivityForResult(HelpFeedbackActivity, 0x3040)`，打开官方 `/faq` 页（code 11 `help_self`）；返回焦点恢复（直播 `showMenu` 回焦 / 设置 `restoreAtMoreRow`），`feedbackLaunchPending` OK-UP 吞键守卫（唯一发键点在 `openHelpFeedback` try/catch 内，启动异常 catch 清 pending + Toast + restore）；触摸 903 行直达不分流 `selectedRow` | round-017 补充实测：VOD 设置面板 → 更多 → 问题反馈（第 3 次尝试）到达 `HelpFeedbackActivity`，无崩溃；reviewer-39/41 → fix2 → reviewer-43 APPROVE |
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
| TRI-33 | 直播「弹幕开关」(901) 与「更多」(46) 子面板未核：app 直播单行仅并入弹幕按钮 | 已实现 | `PlayerActivity.java`：直播形态 901 弹幕开关并入直播单行菜单（`btn_menu_danmaku`）；Phase 2b 扩展直播 46 更多面板为 901→903（903 同 TRI-18：暂停 + `startActivityForResult(HelpFeedbackActivity, 0x3040)`，返回 `showMenu` 回焦） | round-011 E2E step11/13；round-017 补充实测（VOD 903 路径验证入口可达） |
| TRI-34 | 设置面板「更多」行 OK 键死行：确认无附加动作（应打开二级面板） | 已实现 | `PlayerSettingsPanel.java`：`onConfirm` 在「更多」行打开二级面板（906/908/911），BACK 返回主面板并回焦「更多」行；与 TRI-04 同一改造 | round-011 单测 / E2E step14 |

**汇总**：已实现 21 项（含 TRI-04 部分落地、TRI-25 三模式
对齐——未证实/降级项见 TRI-25 行，不夸大为全部细节已证实；Phase 2b 后 TRI-18
由阻塞转为已实现；Round 9 reviewer-70 复查后 TRI-06 由阻塞转为已实现；2026-12-24
`2e68f2e` 后 TRI-16（907）由阻塞转为已实现，见 §1.13）；
阻塞 7 项
（TRI-05、09、10、11、12、14、15；另 TRI-04 中的 910 子项显式阻塞，不另计数）；
不适用 3 项（TRI-21、23、28）；记录差异 3 项（TRI-20、24、32）。21+7+3+3=34，无悬空项。
阻塞项的共同根因与下一步 P1 见 §1.9：39/42/53/59 数据源为
`GET /x/tv/card/view_v2` 的 `AutoPlayCard`（无 TV `access_key` 时阻塞）；
907 已由 `GET /x/tv/playurl` 的 `data.clip` 解锁并实现（见 §1.13）。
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

Phase 2 首批已落地（见 §1.2）：`net_diagnosis`（code 5）、`help_feedback`
（code 11，部分）、`permission_info` webview（code 7）、`proj_guide` webview
（code 15）、`player_check` 的 uri 门控（code 12，完整检测页待补）及
`tv_assistant`（code 16）过滤；`isImplementedCode={4,5,7,11,12,15}`。
Phase 2b 补齐 `notification_center`（code 14），`isImplementedCode` 更新为
`{4,5,7,11,12,14,15}`（见 §1.3）。
Round 5 补齐 `upgrade`（code 1），`isImplementedCode` 更新为
`{1,4,5,7,11,12,14,15}`（见 §1.4；无 server `version` 数据时 `tv_prompt`
为 GONE）。
Round 6 补齐设置页 `SettingActivity`（code 0 / 13），`isImplementedCode`
更新为 `{0,1,4,5,7,11,12,13,14,15}`（见 §1.5；播放设置仅在线人数 / 清晰度
两行消费点、隐私 / 高级为子集，分区管理临时复用 `RegionManageActivity`）。
Round 7 补齐播放实验室 `PlayerLabActivity`（code 6，仅本地项），
`isImplementedCode` 更新为 `{0,1,4,5,6,7,11,12,13,14,15}`（见 §1.6；
远程 `player` 追加项与 TopSpeed 版本切换延后）。
仍未实现（点击安全 no-op，不做假入口）：setting grid 其余目标页
（`change_mode`）、已登录态 `switch_account` 账号管理页
（未登录态已接 `LoginActivity`，见 §1.5）、vip_bar 中
vip_buy / coupon 点击（privilege / capital 已有 URL 门控 WebView 跳转，
但仍需 `access_key` 数据支撑）、`cl_my_asset` → `/coupon`、
container_hot 点击、`his_favo_guide_model`。Round 11 起 `container_watch_later`
点击已实测（Cookie 态容器可见 → `WatchLaterActivity`，见 §1.10）；myinfo /
combine / personal_center / to_views 已在 Web Cookie 态实测成功（空
`access_key` + Cookie），仅 `follow`（-400）与 cheese（data 空）未返回数据。
reviewer-57 调查结论：已登录账号管理不建议实现（删除当前账号 = 退出登录
红线、无多账号凭据库，仅只读展示可选）；`change_mode` 可派半屏 + 本地存储
（接口切换二期，注意 model==5 强制 mid_model=0、仅 mid_model==5 才
switch_mode）；`container_watch_later` 可派极简页（复用 `BiliClient`
to_views；官方实际路由 `/favorite showWatchLater=true`）；`container_hot`
目标 URI 未证实不派；HelpFeedback type1/3 维持占位（见 §1.6）。
详见 §4 与 `docs/alignment/PHASE2_BACKLOG.md`。

### 审查 / 测试结果

reviewer-23 / 24 REJECT → 整改 → reviewer-25 APPROVE；debugger-mine-nav
修复点击转发 → reviewer-27 APPROVE；全量单测 **741/0/0/0**（56 个 XML，
含 `MinePageTest` 等）；E2E step04 MineActivity 锚点 PASS（round-013/014）。

## 1.2 Phase 2 首批（2026-12-23，`a8b5fb7`）

> 本节为 §1.1 Phase 1 之后的首批 Phase 2 落地，与 `PHASE2_BACKLOG.md`
> 对应条目同步关闭 / 部分关闭。旧 Phase 2「阻塞」已部分落地：关于入口与
> WebView 宿主已具备，剩余项见 §4 与 `PHASE2_BACKLOG.md`。

### WebView / H5 宿主与 H5Url

- `H5Url`：https-only 校验、`appendQuery`、官方常量、`privilegeUrl` /
  `capitalUrl`。
- `WebViewActivity` / `ScrollableWebViewActivity`：extras `url` / `autoFocus` /
  `from`；BACK `canGoBack→goBack` 否则 `finish`；`autoFocus`；JS / DOM storage
  最小集；`activity_web.xml`。
- Mine 接线：code 7 权限信息 → `ScrollableWebViewActivity` + 官方兜底 URL；
  code 15 项目指引 → `WebViewActivity` + 官方兜底 URL + `from`；
  privilege / capital / `cl_my_asset` 经 URL 判定非空才开 WebView，否则
  no-op（无 URL 不做假入口）。

### NetDiagnosis（code 5 网络诊断）

- `NetDiagnosisActivity` / `NetDiagnosisLogic` / `PingRunner` /
  `NetworkChecker`、布局 / strings；Manifest 已注册。
- TV 段恒 SUCCESS、仅 ROUTE ERROR + 短路；IPv4 / IPv6 网关；
  `diagnosis_internet` 键；runner 超时 / 读流防御；单测
  `NetDiagnosisTest` 34。

### HelpFeedback（code 11 帮助与反馈，部分）

- `HelpFeedbackActivity` / `HelpPageLogic`；Models 追加
  `HelpFeedbackData` / `HelpTabPage` / `QuestionAnswer` / `FeedbackExt` 等；
  `BiliClient.fetchHelpTabAndContent`（GET `/x/tv/personal_center/help_self`）。
- QA 展开（question 绑定）；`show_entry` 客服条点击安全 Toast 降级；
  jump https 跳 WebView；image 占位；WebView tab type2；FEEDBACK / KEFU
  安全占位；解析防御 / 默认值。提交端点与 FEEDBACK / KEFU 完整流程延后。
  单测 `HelpFeedbackTest` 22。

### Mine 集成

- `MinePageLogic`：`shouldShowTvAssistant()=false` + `resolveSettingCodes`
  过滤 code 16；`isImplementedCode={4,5,7,11,12,15}`；`routeClassName`；
  `shouldJumpPlayerCheck` / `resolvePlayerCheckUrl`；Manifest 注册
  `NetDiagnosisActivity` / `HelpFeedbackActivity`。
- `MineActivity` case 5 / 11 / 12 接线：code 12 仅 uri 合法 https →
  WebView，否则 no-op；`enableLab=false` 常量注释无 AB 来源。单测
  `MinePageTest` 36。

### 审查 / 测试 / E2E

- 审查：reviewer-33（WebView）**APPROVE**；reviewer-34（NetDiag）REJECT →
  worker-netdiag-fix 整改 → reviewer-36 **APPROVE**；reviewer-35
  （HelpFeedback）REJECT → worker-help-feedback-fix → reviewer-37 REJECT →
  worker-helpfeedback-fix2 → reviewer-38 **APPROVE**。
- 全量单测 **818/0/0/0**（较 round-014 的 741 增长 +77）。
- round-015（模拟器，Phase 2 新页面实测）：19 步 **PASS 17 / FAIL 0 /
  UNVERIFIED 2**（step03 / step07 数据态），断言 P104 / F0 / U2，
  `defects.json` 0 个缺陷；APK 7,785,557 B，sha256
  `dde75393cf0280d7ac2c13ccb316edcc7b69ffc0e616780a78e3d16775a93168`；
  工具 selftest `run_round.py` **412/412**、`pngstat.py` 12/12。
  补充实测（`evidence/phase2-supplement.md`，code 5/11/7/15）：code 5 四段
  「正常」→「网络一切正常哦~」、code 11 进入 7 tabs 且首 tab 安全占位、
  code 7 → `ScrollableWebViewActivity` 加载权限说明页、code 15 →
  `WebViewActivity` 加载投屏指引，均无崩溃；实际官方文案 code7=「权限信息」、
  code15=「项目指引」。

## 1.3 Phase 2b（2026-12-23，`16f0abf`）

> 本节为 §1.2 之后 Phase 2b 落地：播放器 903 问题反馈（TRI-18 解锁）与通知中心
> code 14。数字以 `docs/e2e/rounds/round-016/`、`round-017/` 产物为准。

### 播放器 903 问题反馈（TRI-18 已实现）

- `PlayerActivity` 直播 46 更多面板行序 901→903；VOD/PGC 设置面板「更多」行序
  906→902→903→908→911（907/910 仍不展示）。
- 点击 903 暂停播放（`userPaused`）并 `startActivityForResult(HelpFeedbackActivity, 0x3040)`，
  打开官方 `/faq` 页（与 code 11 `help_self` 同源）；返回焦点恢复（直播
  `showMenu` 回焦 / 设置 `restoreAtMoreRow`）；`feedbackLaunchPending` OK-UP 吞键
  守卫（唯一发键点在 `openHelpFeedback` try/catch 内；启动异常 catch 清 pending
  + Toast + restore）；触摸 903 行直达，不分流 `selectedRow`。
- 审查：reviewer-39 / 41（play 903）REJECT → 整改 → reviewer-41 REJECT
  （启动异常）→ fix2 → reviewer-43 **APPROVE**。

### 通知中心 NotificationCenterActivity（code 14）

- 两 Tab：系统通知（type=1）/ 预约提醒（type=2）；`GET /x/tv/message/list`
  （`list` / `has_read_all` / `cursor` int 官方字段）；`POST /x/tv/message/read/one`、
  `/read/all`；分页 / 空 / 错误 / 重试；点击 jump_url 空 → return，否则先
  `readIt` + https → `WebViewActivity`，非 https no-op；每 Tab 独立
  `TabState` / 代次守卫 / `readAllInFlight`；`has_read_all==1` 显示全部已读。
- 官方 fallback `[0,8,11,1,4,5,6,7,12,15]` 不含 14：旧样式 fallback 不显示通知中心，
  服务端 settings 含 14 才显示（官方口径）；round-016 补充实测已从 Mine 网格
  滚动确认无「通知中心」项。Mine 集成：`isImplementedCode={4,5,7,11,12,14,15}`；
  `routeClassName(14)=NotificationCenterActivity`；`MineActivity` case 14；
  Manifest 注册。
- 审查：reviewer-40 / 42 / 44（通知）REJECT → fix → reviewer-42 REJECT
  （code 小数）→ fix2 → reviewer-44 **APPROVE**。

### 测试 / E2E

- 全量单测 **843/0/0/0**（60 个 XML；round-015 为 818，+25）。
- round-016（`docs/e2e/rounds/round-016/`）：19 步 **PASS 16 / FAIL 1 /
  UNVERIFIED 2**，断言 P103 / F1 / U2，exit 1；唯一 FAIL 为 step00
  `network_reachability`（`api.bilibili.com` 不可达，1 个 environment
  NEW_DEFECT `EMU-00-network-reachability`）；成员中断，**无完整 REPORT.md**，
  留档 summary/defects/asserts/dumps 与部分 `evidence/phase2b-supplement*.md`。
- round-017（`docs/e2e/rounds/round-017/`）：19 步 **PASS 17 / FAIL 0 /
  UNVERIFIED 2**（step03 / step07 数据态），断言 P104 / F0 / U2，
  `defects.json=[]`，exit 0；843 单测；APK 7,801,235 B，sha256
  `bf3ba76082249000c64432e1d6ea992e9f995fd3d9487a6585d329558228032a`。
  补充实测（`evidence/phase2b-supplement.md`）：通知中心直启成功——Tab
  系统通知 3 条真实数据 / 切换预约提醒空态「暂无通知」（未从 Mine 网格进入，
  因官方 fallback 不含 14）；903 经 VOD 设置面板 → 更多 → 问题反馈成功到达
  `HelpFeedbackActivity`（导航第 3 次尝试成功，按键导航不稳如实记录）。
  round-016 的 step00 环境瞬断在 round-017 预检已恢复（ping 0 丢包）。

## 1.4 Round 5（2026-12-23，`df8e86e`）

> 本节为 §1.3 之后 Round 5 收口：官方 fallback 文案修正、版本升级 code 1
> 实现、E2E 工具扩至 21 步（step19/20）与 round-018 验证轮。TRI 34 项
> 口径不变（code 1 不属于 TRI 34 项）；数字以 `docs/e2e/rounds/round-018/`
> 产物为准。

### 官方 fallback 文案修正

- `MinePageLogic` fallback 文案按官方口径修正：code 4「关于我们」、6
  「播放实验室」、7「协议&隐私保护」、8「模式切换」、12「播放检测」、
  15「扫码投屏」、16「TV 助手」；旧「关于 / 播放器实验室 / 权限信息 /
  切换模式 / 播放器检测 / 项目指引 / 电视助手」弃用。审查
  reviewer-49 复核通过。

### 版本升级 code 1（已实现，有意简化登记）

- **列表副文案**：`tv_prompt`（`item_setting.xml` 新增）——
  `version.hasUpdate` → `setting_need_upgrade`「有新版本」（#e9653a 加粗）；
  否则「已是最新版本」（#66eeeeee）；`bindSettingsFromServer` 保留
  `version.hasUpdate`。无 server `version` 数据时 `tv_prompt` 为 GONE
  （round-018 补充实测三次 dump 均无该节点，如实记录，未臆造副文案文本）。
- **点击检查**：Toast「检查中」+ 防重入 → `GET
  https://api.bilibili.com/x/tv/upgradeV2`（`mobi_app=android_tv_yst` /
  `model` / `sdkint` / `channel=master` / `seed=50` / `sysver` / `brand`；
  `fawkes_app_key` 未证实，不发送）→ 解析 `BiliUpgradeInfoV2`（含升级
  Patch `new_id` / `old_id`）；状态机 null / 错误 → Toast「已经是最新
  版本」；`isChannel` → 无动作；否则打开 `UpgradeActivity`。
- **UpgradeActivity**：`activity_upgrade_dialog`（title / message /
  progress / downloading / ensure / cancel）；`is_force` / `is_upgrade==0`
  规则、ensure / cancel / back；AsyncTask 下载（10s 超时、Content-Type
  校验 apk / octet-stream、`externalFilesDir("update")/bilibili_<build>.apk`
  fallback `cacheDir/update`、size + MD5 校验、失败删除、进度、
  `isCancelled` / `onCancelled`、日志）；FileProvider 安装（`file_paths`
  收窄）、SDK ≥ 26 未知来源权限（0x2766）流程、`REQUEST_INSTALL_PACKAGES`；
  Manifest 注册。
- **有意简化（已在 `UpgradeLogic` / `UpgradeActivity` / `MineActivity`
  三处注释登记）**：`isUpgrade==1` 与 `!=1` 都开弹窗内下载（官方 `a$d`
  是 `isUpgrade==1` 后台 `util/d` 下载）；品牌旁路 kukai / konka / TCL、
  自动检查 `a.d`、`patch` / `is_push` / `is_gray` / `policy` 语义延后。
- 审查：reviewer-49 REJECT → fix → reviewer-51 **APPROVE**。
  `isImplementedCode={1,4,5,7,11,12,14,15}`。

### E2E 工具 21 步（step19 / step20）

- step19 `mine-phase2-pages`：气泡 → Mine：网络诊断 →
  `NetDiagnosisActivity` + 终态结果轮询（≤60s）；帮助与反馈 →
  `HelpFeedbackActivity` 标题 + 至少一个 Tab（有界轮询 10s）；协议&隐私
  保护 → `ScrollableWebViewActivity`；扫码投屏 → `WebViewActivity`；
  两级 tap、`tap_missed` 判据、tag 唯一 `19-code*`。
- step20 `notification-center-direct`：直启
  `NotificationCenterActivity`；标题 + 双 Tab；焦点门控切 Tab，不发无
  门控 CENTER。
- 审查：reviewer-48 REJECT → worker-harness-013-fix →
  reviewer-50 **APPROVE**。工具 selftest **429/429**（较 412 增长 +17，
  含 step19/20），`pngstat.py` 12/12。

### 测试 / round-018

- 全量单测 **862/0/0/0**（62 个 XML；较 round-017 的 843 增长 +19：
  `UpgradeLogicTest` / `UpgradeWiringTest` / `MinePageTest` 等）。
- round-018（2026-12-23 02:32–02:41，墙钟 546s）：21 步 **PASS 19 /
  FAIL 0 / UNVERIFIED 2**（step03 / step07 数据态），断言 **P120 / F0 /
  U2**（122 条），`defects.json=[]`，exit 0；step19 PASS（P10）、
  step20 PASS（P6）；APK 7,818,048 B，sha256
  `c837af07195cc2c09f8367f11c8955d25eb45eeb6eee1844dfcf8d0be29c274c`。
- 升级补充实测（`docs/e2e/rounds/round-018/evidence/upgrade-supplement.md`，
  02:42→02:44）：Mine「版本升级」行在场；无 server `version` 数据时
  `tv_prompt` GONE（未观察到副文案）；tap 后发出 `GET upgradeV2` 返回
  空 → 日志「接口数据为空」→ 前台仍 `MineActivity`、无
  `UpgradeActivity`、无崩溃；Toast 未捕获，如实记录。未实际下载 / 安装。

## 1.5 Round 6（2026-12-23，`f795500`）

> 本节为 §1.4 之后 Round 6 收口：设置页 `SettingActivity`（code 0 / 13）与
> Mine 未登录态对齐，含 reviewer-52 调查结论。TRI 34 项口径不变
> （code 0 / 13 不属于 TRI 34 项）；数字以 `docs/e2e/rounds/round-019/`、
> `docs/e2e/rounds/round-020/` 产物为准。

### SettingActivity（code 0 / 13，已实现）

- **入口与左栏**：`activity_setting` 左栏四 tab——播放设置 / 隐私设置 /
  高级设置 / 分区管理，右栏内容容器；`bundle_position` int 优先、
  string 兜底解析（缺失 / 越界 → 0）；code 0 → pos 0（播放设置）、
  code 13（`privacy_settings` / info_bar privacy）→ pos 1（隐私设置）。
  Manifest 已注册 `SettingActivity`；`MinePageLogic` `isImplementedCode`
  增 0 / 13、`routeClassName(0/13)=SettingActivity`；`MineActivity`
  case 0 / 13 → `SettingActivity`。纯逻辑在 `SettingPageLogic`
  （零 Android 依赖）。
- **播放设置（已实现并实测）**：仅有真实消费点 / 数据的两行——清晰度
  （复用 `Prefs.getQuality()`，`PlayerActivity` 起播消费，实测当前
  720P 高清 selected）、在线人数显示（`Prefs.getOnlineDisplay()`，
  `PlayerActivity` 已消费，实测开启只读）。其它行（画面比例 / 编码格式 /
  跳过片头片尾 / 开机自动播放 / 音量均衡 / 解码等）因无消费点 / 数据未
  展示——`SettingPageLogic` gating 逻辑由单测覆盖，不做假入口。
- **隐私设置**：`GET /x/tv/setting/privacy?access_key`（`TvAuthStore`
  key，空串 fallback）；列表过滤 `radio==null` / labels 空项；点击不同项
  → 立即提交 `POST /x/tv/setting/privacy_submit?access_key&
  guest_access_key&appkey`，JSON body 官方形状
  `{"settings":[{"name":...,"radio_selected":...}]}`；同值 no-op；
  防重入；成功才更新本地 `selected`，失败不改本地 + Toast；加载 / 空 /
  错误 + 重试；缓存，二次进入不重复请求。本地 `home_switch` 追加与
  末尾「注销账号」未实现（注释登记）。
- **高级设置**：个性化推荐 switch——`Prefs` 键
  `" individuation_setting_switch"`（前导空格实证，默认 true）；关闭时
  确认对话框「关闭个性化内容推荐」/「保持现状」「关闭」；`GET
  /x/tv/global_config` 获取 `feedIntroduce.desc` 说明（失败回落本地
  文案 + 错误重试）；开启方向直接持久化。
- **分区管理**：tab 临时复用现有 `RegionManageActivity`（启动；返回后
  选中状态保持），不复制第二套实现。
- 审查：reviewer-46 规格 → worker-setting-page → reviewer-53 **REJECT**
  （提交体形状、pane 重入缓存、tab3 初始、guest 脱敏、低项）→
  worker-setting-page-fix → reviewer-54 **APPROVE**。

### Mine 未登录态对齐（reviewer-52 调查后修复）

- 未登录 `switch_account`「立即登录」点击 → `LoginActivity`；已登录
  「账号管理」点击 no-op（账号管理页未实现）；未登录 `logoutTip`
  「登录后解锁更多权益」；`guestName` 仅服务端 `info.guestName` 非空
  显示、空则 GONE（不再显示「未登录」）；旧字符串
  `mine_not_logged_in` / `mine_login_action` 删除。
- 统一登录谓词 `MinePageLogic.isLoggedIn(AuthSession.isLogin(),
  TvAuthStore.isValid())` 用于 `switch_account` 点击、
  `applyLocalAccountFallback`、`applyVipBar` / `shouldShowVipBar`；
  `applyAccountInfo` 复位 `switch_account` 文案。
- 审查：worker-mine-login-state → reviewer-55 **REJECT**（`AuthSession.isLogin()`
  生产恒 false 误判 TV 登录用户）→ worker-mine-login-state-fix →
  reviewer-56 **APPROVE**。
- reviewer-52 其它结论：直播菜单 type=41 官方存在且 app 一致，无需改；
  营销气泡落点 `MineActivity` 系无 `VipActivity` 的代理（P3 保持，注明）；
  未登录问题已修。

### 测试 / round-019 / round-020

- round-019（`docs/e2e/rounds/round-019/`）：21 步 **PASS 19 / FAIL 0 /
  UNVERIFIED 2**（step03 / step07 数据态），断言 **P120 / F0 / U2**
  （122 条），`defects.json=[]`；单测 **885/0/0/0**（63 个 XML，Setting
  修复版，未含最终登录谓词修复）；APK 7,846,816 B，sha256
  `b8cbebf9cca40c72ed13f3a04c4bcca7e009fc05d3bd3c895425314adb163413`。
  SettingActivity 补充实测（`evidence/setting-supplement.md`）：Mine tap
  「设置」→ `SettingActivity` 四 tab；播放设置（清晰度 720P、在线人数
  开启只读）；隐私设置加载成功（同步历史记录 / 展示收藏记录均开启）；
  高级设置个性化推荐开启 + 服务端说明文字 + 点关闭弹出确认框
  （「保持现状」/「关闭」）选「保持现状」；分区管理 tap →
  `RegionManageActivity` → BACK 返回；已登录 `switch_account` tap
  no-op；无崩溃。
- round-020（`docs/e2e/rounds/round-020/`）：最终验收；21 步
  **PASS 19 / FAIL 0 / UNVERIFIED 2**（step03 / step07 数据态），断言
  **P120 / F0 / U2**（122 条），`defects.json=[]`；单测 **887/0/0/0**
  （63 个 XML；较 round-019 的 885 增长 +2）；APK 7,847,065 B，sha256
  `1e526fc70ea0a39ca1c78ab2a58a6b5fee48b6f675384da713306e4772f01e33`；
  轻量补充核验（`evidence/smoke-supplement.md`）：`SettingActivity` 四
  tab、隐私加载 2 项、已登录 `switch_account` no-op、无崩溃。
- 工具 selftest `run_round.py` **429/429**、`pngstat.py` 12/12（21 步）。

## 1.6 Round 7（2026-12-23，`97b70e8`）

> 本节为 §1.5 之后 Round 7 收口：播放实验室 `PlayerLabActivity`（code 6，
> 旧版本地项）与 E2E 工具 22 步（step21 `setting-pages`）及 round-021/022
> 验证轮。TRI 34 项口径不变（code 6 不属于 TRI 34 项）；数字以
> `docs/e2e/rounds/round-021/`、`docs/e2e/rounds/round-022/` 产物为准。

### PlayerLabActivity（code 6 播放实验室，已实现：仅本地项）

- `PlayerLabActivity` + `PlayerLabLogic`：映射 stored 1→index1 开启、
  0→index2 关闭、其它→index0 自动；reset `{-1,-1,0}`；`isDirty` 快照；
  `rowsFor` gating（倍速恒显 + 4K，无 TopSpeed 能力时显示）；`Prefs`
  追加 `lab_speed` / `lab_4k` / `lab_interaction` 默认 `-1` / `-1` / `0`。
- 布局 `activity_player_lab`（标题「播放实验室」、说明、列表、恢复默认
  配置）+ `item_player_lab_setting` + `strings_player_lab`（官方文案含
  `lab_warning_*` 官方原拼写 `messge`）；倍速 / 4K 行三 chip
  自动 / 开启 / 关闭，选中即写 prefs（不发网络请求）、原地更新保持焦点
  （`buildChipsOnce` / `updateChip` / `restoreChipFocus` / 无焦兜底
  `focusFallback`）；恢复默认配置无确认写 reset 并刷新；BACK 脏检查
  对话框（提示 / 确定 / 重新设置；正 finish、负仅关闭对话框）；onDestroy
  清理。
- 跳过（注释登记）：top_speed 版本切换（无 SuperSpeedOpened）、远程
  `GET /x/tv/setting/player` 追加项（无 danmakuDynamicOpen；
  `lab_interaction` 仅本地键）、官方 TopSpeed reset、SettingAdapter uri
  优先。集成：`MinePageLogic` `isImplementedCode` 加 6（现
  `{0,1,4,5,6,7,11,12,13,14,15}`）+ `routeClassName=PlayerLabActivity`；
  `MineActivity` case 6；Manifest 注册。
- 审查：reviewer-57 规格 → reviewer-59 REJECT（焦点丢失 / 次要）→
  worker-playerlab-fix（`buildChipsOnce` / 原地更新 / `rowsFor` 唯一
  入口 / 删 `OPTION_LABELS`）→ reviewer-61 REJECT（残留 else
  `notifyDataSetChanged`）→ worker-playerlab-fix2 → reviewer-62 **APPROVE**。

### E2E 工具 22 步（step21 `setting-pages`）

- step21 `setting-pages`：Mine→设置→`SettingActivity`；四 tab；播放默认
  两行 AND（清晰度 + 在线人数显示）；隐私终态（list / retry / empty /
  超时）；高级设置「个性化推荐」+ 关闭确认框（仅当原开启→tap 关闭→
  对话框断言→tap 保持现状，需屏内门控 + 对话框消失 + 仍开启）；分区→
  `RegionManageActivity`→BACK；全程无盲 CENTER 不点「关闭」。
- 审查：reviewer-58 REJECT（负例 dump 队列错位等）→ worker-harness-014-fix
  → reviewer-60 **APPROVE**。工具 selftest **443/443**（较 429 增长 +14，
  含修正），`pngstat.py` 12/12。

### reviewer-57 剩余建议（供后续派工）

- **AccountManager 不建议实现**：删除当前账号 = 退出登录红线，无多账号
  凭据库；仅只读展示可选。
- **change_mode 可派半屏 + 本地存储**（接口切换二期）：注意 model==5 强制
  `mid_model=0`、仅 `mid_model==5` 才 switch_mode；`TeenagerHalfScreenActivity`
  读 `/x/tv/modes`；mode 3 分支未证实。
- **container_watch_later 可派极简页**：复用 `BiliClient` to_views；官方
  实际路由 `/favorite showWatchLater=true`。
- **container_hot 目标 URI 未证实，不派**；**HelpFeedback type1/3 维持占位**。

### 测试 / round-021 / round-022

- 全量单测 **907/0/0/0**（64 个 XML；较 round-020 的 887 增长 +20）。
- round-021（`docs/e2e/rounds/round-021/`）：22 步 **PASS 20 / FAIL 0 /
  UNVERIFIED 2**（step03 / step07 数据态），断言 **P130 / F0 / U2**（132
  条），`defects.json=[]`；step21 PASS（P10）；APK 7,857,671 B，sha256
  `64a6abb64df86444085e98819cd6cc995157a686ce643ee2a53d85820cf8d634`。
  PlayerLab 补充实测（`evidence/playerlab-supplement.md`）全通过：Mine tap
  播放实验室→倍速 / 4K 自动→tap 开启→BACK 弹提示 / 确定 / 重新设置→
  重新设置仅关框保留开启→恢复默认配置回自动→BACK 直接回 Mine 无对话框；
  prefs 回到 `-1` / `-1` / `0`。
- round-022（`docs/e2e/rounds/round-022/`）：最终验收（含 PlayerLab 最后
  一次小修）；22 步 **PASS 20 / FAIL 0 / UNVERIFIED 2**（step03 / step07
  数据态），断言 **P130 / F0 / U2**，`defects.json=[]`；907 单测（64 XML）；
  APK 7,857,742 B，sha256
  `b03c16ee18af2bea884ec5d5bd794af01d25671763b211760dfea059434dc885`。
  轻量 smoke（`evidence/smoke-supplement.md`）：Mine→播放实验室→标题 / 行
  齐备、prefs 未变、BACK 直接回 Mine（无对话框）→Main。

## 1.7 Round 8（2026-12-23，`a737a86`，父 `9cea277`）

> 本节为 §1.6 之后 Round 8 收口：稍后再看 `WatchLaterActivity` 与
> HelpFeedback type1 / type3 展示版 + 两轮修复，以及 E2E 工具 23 步
> （step22 `player-lab-page`）和 round-023~025 验证轮。数字以
> `docs/e2e/rounds/round-023/`、`round-024/`、`round-025/` 产物为准。
> `isImplementedCode` 不变（WatchLater 为容器点击、HelpFeedback 为既有
> code 11 的展示补齐，非新 setting code）；单测 907 → 936 → 940 → **941**。

### 稍后再看 WatchLaterActivity（已实现；容器可见性待 access_key 数据）

- Mine `container_watch_later` 点击：统一登录谓词（`webLogin ||
  tvValid`）未登录 → `LoginActivity`；已登录 → `WatchLaterActivity`。
- `WatchLaterLogic`：`buildUrl`（pn≥1、ps=100、guide 缺省 `"0"`）；
  解析 `/x/tv/to_views` → `WatchLaterContent{cards,page}`（`AutoPlayCard`
  的 card_id / card_type / title / desc / subtitle / horizontal_url /
  vertical_url / cornermark / uploader；`WatchPage` 裸 int）；`hasMore`
  （有 pages 时 `pn<pages`，否则 `pn*ps<total`，注明偏离官方
  `ceil(total/32)` quirk）；`dedupeAppend`；`coverUrl`（horizontal 优先 /
  vertical 兜底）；`clickAction`（card_id>0 → PLAY，否则 TOAST）；
  `emptyKey`（`no_watch_later_data` / `not_login_watch_later`）；
  `accessKeyForRequest` 仅 `TvAuthStore` 有效取 key，否则 `""` 照调。
- `BiliClient`：`watchLaterUrl` 三参重载 + `fetchWatchLaterPaged`
  （`getRaw` + 解析）；Activity 4 列网格复用 `item_fav_card` /
  `PgcAdapter.loadCover`，滚动 / 末卡触底分页防重入，首屏
  loading / 空 / 错 + 重试，追加失败保留列表 + Toast；点击 →
  `PlayerActivity` `EXTRA_AID` 或 Toast；Manifest 注册。
- **未做**：时长 / 进度 / 集数派生字段、PGC / 课堂 / 直播分流、删除长按。
- 审查：reviewer-66 **APPROVE**。实测：round-023 直启 `cards=2`、
  round-024 直启 `cards=0`（服务端数据态变化，非页面故障）；
  Mine 容器可见性依赖 `access_key` 数据——模拟器 Web Cookie 登录
  （`uname=lsCoco`）无 TV `access_key` 时 `MineActivity` 不请求
  `fetchWatchLater`、容器保持 GONE，Mine→WatchLater 跳转未实测
  （round-023 `evidence/phase2c-supplement.md` §1）。

### HelpFeedback type1 / type3 展示版（已实现：无提交）

- type1「快捷反馈」：6 分类（播放卡顿 483 / 音画不同步 484 /
  黑屏 花屏 482 / 频繁加载失败 486 / 闪退、设备响应慢 487 /
  无法播放 488，以源码 `HelpPageLogic.FEEDBACK_CATEGORIES` 为准）；
  `short_feedback_docs`（GET，`FeedbackDoc{type,doc}`）首条 type 匹配
  doc 经 `HtmlCompat` 渲染；官方双 QR 图片 URL（`sl7TuSshsP.png`
  反馈 QQ 群 / `IZxSBvcSK4.png` 微信公众号）Glide 加载；无提交。
- type3「联系客服」：标题 → QR → 设备信息（设备型号 / 设备 ID / MID /
  当前版本，缺值「-」；编码格式无来源不显示）→ 「扫码反馈问题」+
  `feed_link`（合法 https 可点跳 / 可图）；客服 QR 默认 URL
  （`service.bilibili.com…robotFlag=32`）ZXing 生成或 `feed_link`；
  无提交。
- **修复链**：reviewer-67 APPROVE（小项）→ worker-help-display-fix
  （reviewer-68 APPROVE）→ round-024 实测发现 GridLayout 权重零宽
  （6 分类宽 0 / 不可点）与 HTML 原样直显 → worker-help-display-fix2
  → reviewer-69 **APPROVE**。修复内容：分类网格改为 2 行 × 3 列
  `LinearLayout` weight 均分（`feedbackGridCell` 保留）；`HtmlCompat.fromHtml`
  渲染 doc；`Prefs.init` 于 `HelpFeedbackActivity.onCreate`（修冷态直启崩）；
  `feedbackDocForType` 首条匹配即定；kefu 布局顺序标题 → QR → 设备信息；
  两 pane 加 `ScrollView`；清理死代码 / 字符串 / 注释。
- 实测：round-023 发现 type1 `GridLayout.spec(-1)` 渲染崩溃 + 冷启
  `Prefs.init` 崩溃；round-024 崩溃已修但仍零宽 / HTML 直显；
  round-025 type1 复核 6 分类非零宽（378/379 px）、切换「音画不同步」
  doc 更新、HTML 正常、无新增崩溃（dropbox 2→2，见
  `round-025/evidence/type1-recheck.md`）。

### E2E 工具 23 步（step22 `player-lab-page`）

- step22 `player-lab-page`：ensure_home → Mine → 播放实验室 → rows →
  reset → 倍速「开启」tap → BACK 脏对话框 → 「重新设置」→ 对话框消失
  → reset → BACK 回 Mine；全程屏内门控 / 无盲 CENTER / 不点确定。
- 审查：reviewer-64 REJECT（假 PASS / 轮询等）→ worker-harness-015-fix
  → reviewer-65 **APPROVE**。工具 selftest **459/459**（较 443 增长
  +16），`pngstat.py` 12/12。

### reviewer-57 / 63 调查结论（供后续）

- **change_mode（code 8）不实现**：无 `access_key` 时官方模式切换均为
  服务端 POST / 扫码；现态只空壳半屏 → 失败关闭（no-op）；保持 no-op，
  等 `access_key`。**AccountManager 不建议**：删当前账号 = 退出登录
  红线。HelpFeedback 已做展示版、无提交。`container_hot` 目标未证实
  （不派）；WatchLater 已做（见上）。

### 测试 / round-023 / round-024 / round-025

- round-023：23 步 **PASS 21 / FAIL 0 / UNVERIFIED 2**（step03 / step07
  数据态），断言 **P140 / F0 / U2**，`defects.json=[]`；单测 **936/0/0/0**
  （65 个 XML）；APK 7,874,455 B，sha256
  `4a78a378a2b08a9043da23ade72c822ff241d76acff96eaf829e7b29b1a76ce6`；
  补充实测发现 type1 崩溃与冷启崩溃（见上）。
- round-024：23 步 **PASS 21 / FAIL 0 / UNVERIFIED 2**，断言 P140/F0/U2，
  `defects.json=[]`；单测 **940/0/0/0**（65 个 XML）；APK 7,873,695 B，
  sha256 `fdf2d6d97ade5cd97b6647e09362efab3701d5c8e83f32a8a05439584a8e45bc`；
  补充复测崩溃已修、零宽 / HTML 直显残留（见上）。
- round-025：最终验收；23 步 **PASS 21 / FAIL 0 / UNVERIFIED 2**，
  断言 P140/F0/U2，`defects.json=[]`；单测 **941/0/0/0**（65 个 XML）；
  APK 7,873,586 B，sha256
  `e0b6a33739152cad3f0ae158496dfcc7964ff5a251981c101368d349ce5c1a77`；
  type1 复核通过（6 分类非零宽、切换 doc 更新、HTML 正常、dropbox 2→2）。
  说明：type1-fix-verify 中间态已记 941（940 + 新增 1），与 round-025
  新鲜重跑 941 一致。
- TV 部署：round-022 **BLOCKED**；round-025 部署由另一成员尝试
   （`docs/e2e/evidence/tv-deploy-round025.md`，只读引用、本文未修改，
   文件不存在时不虚构结论）；电视仍为 round-011 APK。

## 1.8 Round 9（2026-12-23，`13f161c`，父 `db2f94b`）

> 本节为 §1.7 之后 Round 9 收口：E2E 工具扩至 25 步（step23/24）与
> reviewer-70 TRI 阻塞项复查，验证轮 round-026。数字以
> `docs/e2e/rounds/round-026/`（`REPORT.md` / `summary.json` /
> `defects.json` / `evidence/build-and-tests.txt`）与 vectr #1581
> （reviewer-70 复查）为准。Round 9 未改 app 代码 / 单测——工具改动
> 仅 `tools/emulator-e2e/run_round.py`，APK 变化仅 git revision
> 嵌入（见下）。

### E2E 工具 25 步（step23 `watch-later-page` / step24 `help-feedback-panels`）

- step23 `watch-later-page`：直启 `WatchLaterActivity`——标题
  「稍后再看」+ 状态 list/empty/error/loading 有界轮询（round-026
  实测 kind=list：`card_root` + `tv_title` 在场），BACK 回 MainActivity。
- step24 `help-feedback-panels`：Mine → 帮助与反馈 → tabs 有界轮询 →
  type1 快捷反馈 6 分类非零宽 + doc 异步轮询（占位 → 真实）+ 切
  「音画不同步」doc 变化；type3 联系客服 QR /「扫码反馈问题」/ 设备
  信息 swipe 上滚后屏内可见。
- 审查链：reviewer-71 **REJECT**（type3 无滚动假 FAIL、type1 doc
  异步假 PASS、`_kefu_missing` 无屏内判据等）→ worker-harness-016-fix
  → reviewer-72 **APPROVE**。工具 selftest **480/480**（原 459 + 21），
  `pngstat.py` 12/12；`--list` 共 25 步（00–24）。

### reviewer-70 TRI 阻塞项复查（vectr #1581）

- **关键纠正**：type 常量是十六进制——15=`0xf` RELATED_LIVE、42=`0x2a`
  UNITE_LIVE、39=`0x27` UNITE_DDC、47=`0x2f` LIVE_REPORT、53=`0x35`
  LINK_AD、54=`0x36` BLOCK_SCREEN_LISTEN、59=`0x3b` CHARGE_BUY。
  §1 表中 TRI-05/09/10/11/12/14/15/16 行已按此口径更新。
- **TRI-06 举报（47）已实现**，从阻塞表移除：app 已有
  `BiliClient.buildTvLiveFeedbackListUrl` / `fetchTvLiveFeedbackList` /
  `submitTvLiveFeedback`（`/x/tv/live/feedback/list`、`/x/tv/live/feedback/add`）、
  `PlayerActivity.openLiveFeedbackPanel`，`FeedbackDataTest` /
  `PlayerFeedbackPanelTest` 覆盖；需 `access_key`。
- 其余仍阻塞：TRI-09（53，`AdExt.linkAds` 门控，终点未追）、TRI-10
  （39，PGC `entrance.buttons[0].schema` / `entranceV2`、`entranceV3.jumpUrl`
  → Router `handStrUrl` 深链）、TRI-11（42，`AutoPlayCard.ugcExt.upExt.liveRoom`
  含 `roomId`，无状态接口）、TRI-12（54，仅儿童模式 `BlockScreenListen`
  遮罩）、TRI-14（15，`RelatedLiveMenuData` 用 `PlayerDataSource` 多路
  列表，本仓直播单格式）、TRI-15（59，`PurchaseEntry` → `cashier_desk`
  → 原生 `VipWindow`，非 WebView，涉资金不做假入口）、TRI-16（907，
  TV playurl `clip{switch,clip_list_info[]}` 数据模型已证实——`ClipPoint`
  的 `start`/`end`/`clip_type`/`tv_toast`——但 web playurl 无 `clip`
  字段，`Models.PlayurlData` 无 `clip`）、TRI-05（49/910，IJK loudnorm，
  Media3 无等价）。
- **共同根因**：官方 39/42/53/59 依赖当前视频 `AutoPlayCard`（TV
  playurl 下发）；本仓播放器只用 web playurl（`/x/player/playurl`、
  `/pgc/player/web/playurl`、`/x/web-interface/view`），从不取
  `AutoPlayCard`。下一步 **P1**：接 TV playurl / `AutoPlayCard` 探针
  （解锁 39/42/53/59/907 数据，含 clip 实测）；42 解析 `roomId` 成本
  小；907 ExoPlayer seek；15/12/05/59 维持阻塞。

### 测试 / round-026

- round-026：25 步 **PASS 23 / FAIL 0 / UNVERIFIED 2**（step03/07
  数据态，与 round-025 一致），断言 **P150 / F0 / U2**（152 条），
  `defects.json=[]`，exit 0；step23 PASS 4/0/0（kind=list）、step24
  PASS 6/0/0（6 分类宽 > 0、切「音画不同步」doc 变化、type3 滚动 1 次
  后设备信息 4 行可见）；dropbox 2→2 无新崩溃。
- 单测新鲜重跑 **941/0/0/0**（65 个 XML）；工具 selftest
  **480/480**、`pngstat.py` 12/12。
- APK 7,873,593 B，sha256
  `91dbb202515cd4a7dcec41af7e1932624e750136131ed0de6f438fd5b1766ddc`；
  与 round-025 `e0b6a337…` 的差异仅 `META-INF/version-control-info.textproto`
  的 git revision（`9cea277` → `db2f94b`），dex / 资源不变（1087 个
  条目逐条比对全同，签名文件随之变化）。
- TV 部署：round-026 部署记录 `docs/e2e/evidence/tv-deploy-round026.md`
  （2026-12-23 06:54，BLOCKED：跳板机 `weather` 离线，未安装），
  只读引用、本文未修改；电视仍为 round-011 APK。

## 1.9 Round 10（2026-12-23，`7721f9a`，父 `2ab3408`）

> 本节为 §1.8 之后 Round 10 收口：reviewer 次要项收口（worker-ui-polish，
> reviewer-75 **APPROVE**）+ reviewer-73 TV playurl / `AutoPlayCard`
> 取证（vectr #1594），验证轮 round-027。数字以
> `docs/e2e/rounds/round-027/`（`REPORT.md` / `summary.json` /
> `defects.json` / `evidence/build-and-tests.txt` /
> `evidence/ui-polish-smoke.md`）与 commit `7721f9a` 为准。

### reviewer 次要项收口（worker-ui-polish）

- HelpFeedback 分类新增 `res/drawable/bg_feedback_category.xml` selector
  （selected / focused 粉色填充 + 描边，替换 `bg_acct_btn`），选中视觉
  有可见填充；`WatchLaterLogic.hasMore` 加 `page.num<=0` 边界守卫
  （退回 total / 满页口径）；`WatchLaterActivity` loading 显示
  `R.string.loading`；`MineActivity` 注释更新。新增 2 测试
  （`HelpFeedbackTest` / `WatchLaterTest`），单测 **941 → 943**。
- 审查：reviewer-75 **APPROVE**。round-027 E2E 后轻量冒烟
  （`evidence/ui-polish-smoke.md`）：直启 `HelpFeedbackActivity` → 点
  「快捷反馈」，6 分类全在场且宽 **378–379 px**、初始「播放卡顿」
  `selected=true`；点「音画不同步」后 `selected` 转移、doc 文案变化、
  无崩溃；截图目视确认选中项粉色填充背景。

### reviewer-73 TV playurl / AutoPlayCard 取证（vectr #1594）：两条独立链路

- **纠正（对 §1.8 / reviewer-70「TV playurl 下发 `AutoPlayCard`」的口径）**：
  `AutoPlayCard` **不是** `/x/tv/playurl` 响应字段；39/42/53/59 与 907
  分属两条独立链路：
  - (a) `GET /x/tv/playurl`（`PlayUrlServiceApi`，`@BaseUrl
    http://api.bilibili.com`，query map；仅 `TvAuthStore` 有
    `access_key` 时携带；`playurl_type` / `cid` / `object_id` /
    `ogv_aid` / `fnver` / `fnval` / `qn` / `source_type` / `play_model`
    等 + `DefaultRequestInterceptor` 公共参数 + `LibBili.signQuery`）：
    响应 `data` → `MediaResource`；`data.clip{switch,clip_list_info[]}`
    → `ClipPoint{start,end,toastText,clipType,tv_toast,clip_type,
    tv_toast_done}`。**907（TRI-16）数据源在此**。
  - (b) `GET /x/tv/card/view_v2`（`VideoPlayApiService`，
    `GeneralResponse<AutoPlayCard>`；参数 `view_type` / `card_type` /
    `object_id` / `access_key` 等；官方 `BiliAccount.getAccessKey()`
    直传、无 null 守卫）：`AutoPlayCard` 字段含 `pgc_ext`
    （`entrance` / `entrance_v2` / `entrance_v3` 的 `buttons[].schema` /
    `jump_url`）、`ugc_ext.up_ext.live_room`、`ad_ext.blue_link_ad`
    （`LinkAd`）、`purchase_entry`（`button_style` / `jump_type` /
    `schema` 等）、`uploader` 等。**39（TRI-10）/ 42（TRI-11）/
    53（TRI-09）/ 59（TRI-15）数据源在此**。
- **可行性**：无 TV `access_key`（Web Cookie）时 `card/view_v2`
  服务端行为未证实，且 TV 族 Web Cookie 恒 -101（需 `access_key` +
  appkey/sign）→ **39/42/53/59 阻塞**；907 仅待「游客态
  `/x/tv/playurl` 是否下发 `data.clip`」探针判定，不依赖
  `card/view_v2` 的 `access_key` 前提。
- **建议最小实现**（待 TV 可达 / `access_key` 可用时）：并行异步只取
  元数据（不改现有 web playurl 播放链）——`fetchTvPlayUrlMeta`（带
  `TvAuthStore` `access_key` 若有效，复用 TV 公共参数 + `signParams`；
  解析 `data.clip`）；`fetchTvCardView`（必带 `access_key`，无则
  `onError`）；播放后按 39/42/53/59 门控重判菜单显隐（现
  `PlayerActivity` 无这些按钮 / 布局）。优先级：①42 正在直播
  （`live_room` → `roomId` → 现有直播入口）②907 clip seek + 设置行
  907 ③39 原片（`entrance` `jumpUrl` + 深链解析）④53 蓝链二维码
  ⑤59 充值（`cashier_desk` 原生收银台，涉资金禁止假入口）。

### 测试 / round-027

- round-027：25 步 **PASS 23 / FAIL 0 / UNVERIFIED 2**（step03/07
  数据态，与 round-026 一致），断言 **P150 / F0 / U2**（152 条），
  `defects.json=[]`，exit 0；step19/20/21/22/23/24 全部保持 PASS；
  dropbox 2→2 无新崩溃；工具 selftest **480/480**、`pngstat.py`
  12/12（2026-12-23 07:04:42→07:15:19，637s）。
- 单测新鲜重跑 **943/0/0/0**（65 个 XML，round-026 的 941 + 2）。
- APK 7,874,442 B，sha256
  `883d64b422a04f087da3e76f94d49d1771d205cf5e87830148ee471319cf6012`；
  与 round-026 `91dbb202…` 不同（+849 B，含本轮源码变更）。
- TV 部署：round-027 部署记录 `docs/e2e/evidence/tv-deploy-round027.md`
  （2026-12-23 07:19，BLOCKED：跳板机 `weather` 离线，未安装），
  只读引用、本文未修改；电视仍为 round-011 APK。

## 1.10 Round 11（2026-12-23，`ecd8afe`，父 `df1eebf`）

> 本节为 §1.9 之后 Round 11 收口：Mine Web Cookie 数据门控统一登录谓词
> （worker-mine-cookie-probe，reviewer-76 **APPROVE**）与验证轮 round-028。
> 数字以 `docs/e2e/evidence/mine-cookie-auth-probe.md`、`docs/e2e/rounds/round-028/`
> （`REPORT.md` / `summary.json` / `defects.json` /
> `evidence/mine-data-supplement.md`）为准。TRI 34 项口径不变（Mine 数据
> 门控不属于 TRI 34 项）；`isImplementedCode` 不变。

### Mine Cookie 数据门控（部分达成：Cookie 态可用）

- `MineActivity.loadData`：旧 `hasKey = !empty(TvAuthStore.access_key)` 改为
  统一登录谓词 `loggedIn = MinePageLogic.isLoggedIn(AuthSession.isLogin(),
  TvAuthStore.isValid())`；`accessKey = TvAuthStore.isValid() ?
  TvAuthStore.access_key() : ""`。6 个 fetch（myinfo / combine /
  personal_center / cheese fav / to_views / follow）全部在 `if (loggedIn)`
  内：未登录不调；TV 态带真实 `access_key`；Cookie 态传空 key（`get` /
  `getRaw` 自动携带 `AuthSession` Cookie）。回调带 `isStale` 守卫；UI 路径
  与旧一致；`applyVipBar` 已用同一统一谓词。新增 1 测试
  `MinePageTest.loadDataGatesOnUnifiedLoginWithEmptyAccessKeyForCookieState`
  （门控 / 空键 / 6 fetch 在门控内 / 无 hasKey / 冷启 `Prefs.init` 先于
  `loadData`）。
- `MineActivity.onCreate` 首行补 `Prefs.init(this)`：此前冷态直启经
  `loadData → fetchMyInfo → AuthSession.getCookieHeader() → Prefs.buvid3()`
  抛 `IllegalStateException: Prefs.init(Context) 未调用`（旧 `hasKey=false`
  掩盖了缺失）；修复后探针冷启 COLD 336ms、round-028 补证 COLD 372ms，
  均不崩。

### 6 接口实测（模拟器 Web Cookie，uname=lsCoco，无 access_key，空 key 调用）

| 接口 | code | 结果 / UI 证据 |
|---|---|---|
| `/x/tv/account/myinfo` | **0** | UID **9261535**、**Lv.6**（`info_bar` name=lsCoco） |
| `/x/tv/user/combine` | **0** | `vip_bar` 出现：超级大会员 / 立即开通 / 权益中心 |
| `/x/tv/personal_center` | **0** | settings 服务端绑定（版本升级副文案「已是最新版本」；10 项 title 与 fallback 一致） |
| `/x/tv/to_views` | **0** | 稍后再看容器可见 |
| `/x/tv/cheese/fav/list` | **0** | data 为空 → 收藏容器隐藏（该账号无 cheese 收藏，非鉴权失败） |
| `/x/tv/follow`（follow_type=1） | **-400** | 最近常看容器隐藏（Cookie + 空 key 被拒；失败时视觉等价，不为单接口回滚统一门控） |

可见变化：Cookie 态 Mine 现显示 `vip_bar` 与稍后再看容器、`info_bar`
服务端数据（此前恒隐藏）；未登录 / TV 态路径不变。探针结论「部分成功，
保留改动」；`TEMP-PROBE` 信封 code 日志实测后已撤除（`BiliClient` 无残留），
撤除后最终构建复验 6 个 GET 全部发出、无 rejected / FATAL、UI 一致。

### 测试 / round-028

- 全量单测新鲜重跑 **944/0/0/0**（65 个 XML；round-027 的 943 + 1，
  与探针自报一致）。
- round-028（2026-12-23 07:30:45→07:41:31，646s）：25 步 exit 0，
  **PASS 23 / FAIL 0 / UNVERIFIED 2**（step03 / step07 数据态，与
  round-027 一致），断言 **P150 / F0 / U2**（152 条），`defects.json=[]`；
  step04 / 19 / 20 / 21 / 22 / 23 / 24 全部保持 PASS；工具 selftest
  `run_round.py` **480/480**、`pngstat.py` 12/12。APK 7,874,553 B，sha256
  `6e750a3a68c2941d16502b72068f0bcc2861c517b70f38e30117e7c446c41315`
  （与 round-027 `883d64b4…` +111 B，含本轮源码变更）。dropbox 基线
  3（含 23:25:36 既有条目）→ 全程 3→3 无新增。
- Mine 数据补证（E2E 后，`evidence/mine-data-supplement.md`）：force-stop
  冷态直启 MineActivity COLD 372ms 不崩；`info_bar` lsCoco / Lv.6 /
  UID 9261535；`vip_bar` 三元素；仅 `container_watch_later` 在场（收藏 /
  热门 / 资产 0）；版本升级「已是最新版本」；点稍后再看 →
  `WatchLaterActivity` list 态 `cards=2 total=2 hasMore=false`；BACK 回
  Mine；logcat 无 `FATAL EXCEPTION`；回 MainActivity。
- TV 部署：round-027 仍 **BLOCKED**；round-028 部署由另一成员尝试，
  `docs/e2e/evidence/tv-deploy-round028.md` 已由另一成员生成
  （2026-12-23 07:45，BLOCKED：跳板机 `weather` 离线，未安装），
  只读引用、本文未修改；电视仍为 round-011 APK。

## 1.11 Round 12（2026-12-23，`5bde845`，父 `09aa39f`）

> 本节为 §1.10 之后 Round 12 收口：`MinePageTest` 门控补强（reviewer-76
> minor）+ E2E 工具新增 step25 `mine-cookie-data`（reviewer-77 REJECT →
> worker-harness-017-fix → reviewer-78 **APPROVE**）与验证轮 round-029 /
> round-030（最终验收）。数字以 `docs/e2e/rounds/round-029/`、
> `docs/e2e/rounds/round-030/`（`REPORT.md` / `summary.json` /
> `defects.json` / `asserts/25-mine-cookie-data.asserts.tsv`）为准。
> `isImplementedCode` 不变；app 生产代码自 round-028 未改。

### MinePageTest 门控补强（reviewer-76 minor）

- 6 个 fetch（myinfo / combine / personal_center / cheese fav / to_views /
  follow）逐个断言位于 `if (loggedIn)` 内、else 不含；并断言
  `super.onCreate < Prefs.init < loadData` 顺序。测试总数仍 **944**
  （仅测试代码补强，不新增测试）。

### E2E 工具 26 步（step25 `mine-cookie-data`）

- step25 `mine-cookie-data`（Mine Cookie 数据实测）：有界轮询 ≤6s 等
  `info_bar` 屏内 + `tv_uid` 匹配 `UID\s*\d+`（裸 UID→FAIL）+ `vip_bar`
  屏内 + `container_watch_later` 屏内；容器中心 tap → `WatchLaterActivity`
  → 复用 `_watchlater_state` 终态 → BACK 回 Mine → 升级提示 `tv_prompt`
  （DOWN 逐发滚动 ≤12 次）→ 清理回 Main；全程屏内门控、禁盲 CENTER。
- **vip 判据（reviewer-77 整改）**：`vip_bar` 屏内且 `vip_buy_btn` 文案
  非空（立即开通 / 立即续费），避免 `INVISIBLE` 初态仅凭 bounds 假 PASS；
  末次 dump 失败时重 dump，不用旧 root。审查 reviewer-77 **REJECT**
  （`vip_bar` INVISIBLE 假 PASS 致命、滚动 6 次不足、末次 dump 失败用旧
  root、README 漂移）→ worker-harness-017-fix → reviewer-78 **APPROVE**；
  selftest **492/492**（原 489 + 3；round-029 用旧版工具 489/489）。

### 测试 / round-029 / round-030

- 全量单测新鲜重跑 **944/0/0/0**（65 个 XML），round-029 与 round-030
  均一致。
- round-029（07:57:58→08:09:14，676s）：26 步 exit 0，**PASS 24 /
  FAIL 0 / UNVERIFIED 2**（step03 / step07 数据态），断言 **P158 / F0 /
  U2**（160 条），`defects.json=[]`；APK 7,874,556 B，sha256
  `6640d5aa2641aceddf13c7f4352c5e6a44411836eeee241b34fcaecd82d86142`
  （与 round-028 `6e750a3a…` +3 B，生产代码未改，构建元数据层面差异）；
  selftest 489/489（旧版工具）；step25 PASS（P8/F0/U0，20s）：
  `tv_uid='UID 9261535'`、`vip_buy_btn` 在场、watch later kind=list、
  升级提示 `tv_prompt='已是最新版本'`；dropbox 3→3 无新增。
- round-030（08:12:18→08:23:35）：最终验收（最终工具 selftest
  **492/492**），同款 APK（与 round-029 完全一致 `6640d5aa…`）重跑，
  26 步 **PASS 24 / FAIL 0 / UNVERIFIED 2**、断言 P158/F0/U2、
  `defects.json=[]`；step25 PASS（P8）：`vip_buy_btn='立即开通'`
  （新文案非空门控）、`tv_uid='UID 9261535'`、watch later kind=list、
  升级提示下滚 2 次命中「已是最新版本」；dropbox 3→3 无新增。
- TV 部署：round-028 仍 **BLOCKED**；round-030 部署由另一成员尝试
  （`docs/e2e/evidence/tv-deploy-round030.md`，2026-12-23 08:26，
  **BLOCKED**：跳板机 `weather` 离线，未安装，只读引用、本文未修改）；电视仍为 round-011
  APK。

## 1.12 Round 13（2026-12-23，`0ac52f2`，父 `b6ed4de`）

> 本节为 §1.11 之后 Round 13 收口：Mine 收藏容器数据源改造
> （Cookie 态收藏夹 API / TV-only cheese 分流）+ 验证轮 round-031 /
> round-032（最终验收）。数字以 `docs/e2e/rounds/round-031/`、
> `docs/e2e/rounds/round-032/`（`REPORT.md` / `summary.json` /
> `defects.json` / `evidence/fav-container-supplement.md` /
> `evidence/fav-container-recheck.md`）为准。`isImplementedCode` 不变；
> E2E 工具仍 26 步（无新增步骤）。

### reviewer-79 调查（vectr #1626）

- cheese / follow 参数与官方一致；`cheese/fav/list` 是课堂收藏专用，
  不是普通收藏数据源；`/x/tv/follow`（`follow_type=1`）空 `access_key`
  被拒 -400（非参数可修）；`container_hot` 需 `access_key`；
  `container_favorite_v2` 官方走 cheese showClass（语义未完全证实），但
  用户普通收藏在
  `/x/v3/fav/folder/created/list-all?up_mid=&web_location=333.1387`
  （Cookie）可用；`countContainerItems` 不认 `mDataList`。

### Mine 收藏容器改造（worker-mine-fav-container → fix）

- **Cookie 态**（`AuthSession.isLogin()`）：`fetchFavFolders`
  （`up_mid` 优先 `TvAuthStore.isValid() ? TvAuthStore.mid() : 0` →
  `AuthSession.mid()`（解析 `dede_user_id`，新增 `parseMid` 纯函数 +
  `mid()`）→ `fetchNav` 兜底）→ `hasFavoriteForContainer`
  （Σ`media_count` > 0）→ 显示 `container_favorite_v2`「我的收藏」；
  点击仍 `FavActivity` `MODE_FAV`；失败 / 无收藏隐藏 +
  `favoriteDesc` GONE。
- **TV-only**（无 Cookie，TV 登录有效）：保留原
  `fetchCheeseFavList(accessKey)` + `applyContainer` 门控
  （回归修复）。
- `MinePageLogic.countContainerItems` 支持 `mDataList`、跳过
  null / 非数组识别键继续查、全不可用 → 0、无识别键非空对象 → 1；
  `totalFavMediaCount` / `hasFavoriteForContainer` 纯函数。
- 审查：reviewer-80 **REJECT** → worker-mine-fav-container-fix 整改
  （`favMid` 加 `isValid` 守卫、`parseMid` / `fetchNav` 兜底测试、
  `countContainerItems` 跳过不可用键、`favoriteDesc` GONE）→
  reviewer-81 **APPROVE**。

### 测试 / round-031 / round-032

- 单测：round-031 **947/0/0/0**（+3 vs 944）；round-032
  **949/0/0/0**（+2 vs 947；累计 +5 vs 944），65 个 XML。
- round-031（08:42:46→08:54:01，695s）：26 步 exit 0，**PASS 24 /
  FAIL 0 / UNVERIFIED 2**（step03 / step07 数据态），断言
  **P158 / F0 / U2**（160 条），`defects.json=[]`；APK 7,875,290 B，
  sha256
  `c8c8eabec6ed25467a6c672d3dc5d690b4bd5171def594b1345fdf303af5622a`；
  selftest 492/492、`pngstat.py` 12/12；step25 PASS（P8/F0/U0，19s）：
  收藏容器新增后 `container_watch_later` bounds 由 round-030 的
  `(152, 366, 471, 551)` 右移为 `(471, 366, 791, 551)` 仍完全屏内。
  收藏容器补充实测（`evidence/fav-container-supplement.md`）：
  `container_favorite_v2` 可见 `[128,366][448,551]`「我的收藏」、
  `container_watch_later` `[471,366][791,551]`、`container_hot` 不在
  dump；logcat `folders=9 totalMedia=95 visible=true`；点收藏容器 →
  `FavActivity`（9 个夹 / 默认夹 72 内容）→ BACK 回 Mine 仍可见；
  无 FATAL，dropbox 3→3。
- round-032（08:58:19→09:09:28，669s）：**最终验收**（reviewer-81
  APPROVE 后最终代码重跑），同 26 步 **PASS 24 / FAIL 0 /
  UNVERIFIED 2**、断言 P158/F0/U2、`defects.json=[]`；APK
  7,875,339 B，sha256
  `d46f10d96b80166cbf8c212674c7658cc94f82b34a193bbb4a018483396acd7e`
  （与 round-031 `c8c8eabe…` 不同，reviewer-80 整改改了源码）；
  selftest 492/492、26 步、pngstat 12/12；step25 PASS（P8/F0/U0，20s）；
  收藏容器轻量复核（`evidence/fav-container-recheck.md`）：COLD
  447ms、folders=9 totalMedia=95、点 → `FavActivity` 9 夹 → BACK；
  dropbox 3→3，无 FATAL。
- TV 部署：round-032 部署由另一成员尝试
  （`docs/e2e/evidence/tv-deploy-round032.md`，2026-12-23 09:12–09:13，
  **BLOCKED**：跳板机 `weather` 离线，未安装，只读引用、本文未修改）；
  电视仍为 round-011 APK。

## 1.13 907「跳过片头片尾」（2026-12-24，`2e68f2e`，复现验证 `6205982`）

> 本节为 §1.12 之后 907（TRI-16）收口：PGC `GET /x/tv/playurl`
> `data.clip` 链路实现 + round-035 回归 + `emulator-5556` 复现验证。
> 数字以 `docs/e2e/rounds/round-035/REPORT.md` / `summary.json`、
> `evidence/clip-907-supplement.md`、`evidence/clip-907-verify.md` 为准。
> 电视不可用（用户指示改虚拟机复现），907 不在电视上实测；
> `docs/e2e/evidence/tv-connectivity-2026-12-24.md` 最终结论 **BLOCKED**
> （跳板机 `weather` 离线，零 UI 操作）。

### 实现（`2e68f2e`）

- 数据链路：`BiliClient.fetchTvPlayUrlClip` 调 `GET /x/tv/playurl`
  （`https` / `ts` 签名，type=1 UGC / type=2 PGC 参数），解析
  `data.clip{switch,clip_list_info[]}` → `ClipPoint`；游客态已证实 PGC
  下发（探针 note #1639：PGC sid 28000 前 3 集 `switch=true`，ep 276902
  首段 `start=458`、`end=549`、toastText「即将跳过片头」；UGC 250 条
  热门 `data.clip` 全 null）。
- 纯逻辑 `ClipSkipLogic`：预警窗 `[start-5, start)` 弹
  `tv_player_hint`「即将跳过片头，可在播放设置中取消」，进入区间后
  seek 到 `end*1000` 并弹 done toast「已跳过片头」；开关关闭时不跳。
- 持久化 / UI：`Prefs` 键 `skip_titles_endings`（默认 true）；
  `PlayerSettingsPanel`「更多」二级面板 907 动态行（仅
  `clipAvailable` 时展示，PGC 行序 906/902/903/**907**/908/911；
  UGC 无 clip 时门控排除）。注意：907 行在播放器「更多」面板，不在
  `SettingActivity` 播放设置 tab（§1.5 口径不变）。
- 保位 / 代际 / 回退：`ClipFetchGate` per-key token 防过期回调串扰；
  clip fetch 失败 / 缺失时回退正常播放，不阻塞 playurl 主链路。
- 审查：reviewer-907 **REJECT** → fix → reviewer-907-2 **REJECT**
  （Gate 全局单键）→ fix2 → reviewer-907-3 **APPROVE**。
- 单测：**983/0/0/0**（较 round-034 的 949，+34 为 907 新增：
  `ClipSkipLogicTest` / `TvPlayUrlClipParamsTest` 等）。

### round-035 回归（26 步，2026-12-24 10:30:52→10:42:12，680s）

- 步骤 **PASS 24 / FAIL 0 / UNVERIFIED 2**（step03 气泡、step07
  「猜你想搜」数据态，与 round-034 一致），断言 **P162 / F0 / U2**
  （164 条），`overall=UNVERIFIED`、exit_code=0，`defects.json=[]`
  （App 缺陷 0、工具 / 环境问题 0，`NEW_DEFECT` 0）；step19–25 全部
  保持 PASS（step25 `mine-cookie-data` P12/F0/U0，25s）。
- APK 7,885,157 B，sha256
  `948cfaa8c6b8b79b69344da1f73f037b888a52916ff900796456315de0d2e26b`
  （设备安装件与本地一致）；登录态 `uname=lsCoco` 计数 1、
  `firstInstallTime` 不变；dropbox 3→3。
- 工具 selftest 504/504 为 `96c7784` 时记录的工具链状态；round-035
  `evidence/` 未留 `run_round.py --selftest` 输出（REPORT §1 如实记
  缺口），不作本轮自测宣称。
- 907 补充实测（`evidence/clip-907-supplement.md`，fresh11）：PGC
  ep 276902 / season 28000 COLD 直达、READY、duration=1415330ms、
  episodes count=11；预警 toast「即将跳过片头，可在播放设置中取消」
  两次捕获（`fresh11-poll-3.xml` 01:43、`fresh11-poll-5.xml`），证
  clip 已落地、全量 logcat 无 `tv clip missing` / `tv clip fetch failed`；
  「更多」907 行展示与 seek 到 `end*1000` + done toast 因 HUD 3s
  自动隐藏 vs uiautomator dump ~5s 竞态 **UNVERIFIED**；UGC
  `BV1wUUDzpEqh` 播放正常、clip 日志 0 行（907 行缺席 dump UNVERIFIED，
  代码门控 + 探针佐证）。

### 复现验证（`6205982`，`evidence/clip-907-verify.md`）

复刻 `run_round.py` 的 `_open_menu_and_dump` /
`_pause_playback_for_menu_capture` 时序（暂停 → 保活 <3s → 空闲窗口
dump），已装 APK 与 `2e68f2e` 对应、无需重装：

| 检查项 | 结论 | 关键证据 |
|---|---|---|
| ① 907 行展示 | **PASS** | `dumps/907v-row-more.xml`：`跳过片头片尾` `[905,310][1010,338]`、值 `开启` `[1010,310][1170,338]`；6 行序：进度显示 / 视频信息 / 问题反馈 / **跳过片头片尾** / 镜像播放 / 在线人数显示 |
| ② seek 458→549 | **PASS** | 暂停态 DPAD_RIGHT×44 后 `tv_time_current=07:29`（449s）→ 轮询 `seek-poll-0` 预警 hint → `seek-poll-1` `tv_time_current=09:09`（549s）+ hint `已跳过片头` |
| ③ 开关关闭不再跳 | **PASS** | 值 `开启`→`关闭`、Prefs `skip_titles_endings=false`；seek 到 454s 播放连续读数 08:54（534s）→ 09:06（546s）→ 09:17（557s），跨 458–549 无跳变、无 hint；恢复开启 PASS（Prefs 复查 `true`） |
| UGC 对照播放正常 / clip 日志 0 行 | **PASS** | `BV1wUUDzpEqh` READY duration=1665340ms；`grep -i clip`（排除 clipboard）0 行 |
| UGC 对照 907 行缺席（dump） | **UNVERIFIED** | 主设置面板已 dump 但未进入二级面板（丢键）；佐证：clip 命中 0 行 + 探针 note #1639（UGC `data.clip` 恒 null → `isAvailable` 为 false） |

907 结论：**已实现、已复现**（PGC 行展示 / seek / 开关门控三项 PASS）；
仅 UGC 行缺席的 dump 直接证据 UNVERIFIED（门控由代码 + 探针 + clip
日志 0 行佐证）。910 仍阻塞，不展示入口。

## 1.14 901「弹幕开关」VOD/PGC「更多」二级面板（2026-12-24，`b2d2753`；step26 自动化闭环于 round-039）

> 本节为 §1.13 之后 901（VOD/PGC「更多」二级面板第二位）收口：实现 +
> round-036 补充实测 + step 26 自动化三轮修复复验。数字以
> `docs/e2e/rounds/round-036` ~ `round-039/`（`REPORT.md` /
> `summary.json`）为准。注意：本节 901 是 VOD/PGC「更多」二级面板行，
> 与 TRI-33 直播形态 901（并入直播单行菜单 `btn_menu_danmaku`）是
> 两个入口；直播 46 更多面板行序 901→903 口径不变。

### 实现（`b2d2753`）

- 槽位：`PlayerSettingsPanel`「更多」二级面板五槽位顺序为
  906 进度显示 → **901 弹幕开关（第二位）** → 902 视频信息 →
  903 问题反馈 → 908 镜像播放 → 911 在线人数显示（907 仅
  `clipAvailable` 时动态插入，见 §1.13）；初始值取当前弹幕开关态
  （`开启` / `关闭`），切换翻转行值并走 `setDanmakuEnabled` 链路
  （hint `弹幕已关` / `弹幕已开` + logcat `danmaku toggled: off/on`）。
- 同步：`PlayerActivity` 打开「更多」面板时同步当前态；弹幕设置
  overlay 打开 / 关闭与进「更多」时重同步 901 行值，避免 overlay
  内切换后面板行值滞后。
- 审查：reviewer-901-2 **REJECT**（overlay 不同步）→ fix →
  reviewer-901-3 **APPROVE**。
- 单测：**989/0/0/0**（round-035 的 983，+6；`PlayerMorePanelTest` /
  `PlayerLiveMorePanelTest` 等）。

### round-036 补充实测（26 步，2026-12-24 13:14:16→13:25:35，679s）

- 26 步（00–25，无 step 26）**PASS 24 / FAIL 0 / UNVERIFIED 2**，
  断言 **P162 / F0 / U2**（164 条），exit_code=0，`defects.json=[]`；
  单测 989/0/0/0；APK 7,886,429 B，sha256
  `c7a3651219af468fa88f120773c193ced27cf3d6432d9d8f0c7a8db6528d9a1e`
  （本轮未重装，设备 base.apk 与本地一致）；step19–25 全部保持 PASS。
- 901 补充实测（`evidence/danmaku-901-supplement.md`，最终一轮
  13:34:08→13:35:21，`901-result.json`）：**6/6 检查 PASS**——901
  位于第 2 位、初始 `开启`，切换后行值翻 `关闭` 且 `tv_player_hint`
  实证「弹幕已关」、logcat `danmaku toggled: off`，切回后行值恢复
  `开启` 且 logcat `danmaku toggled: on`。首轮（13:27，DPAD_DOWN×4
  + CENTER 未进二级面板）与补充前两轮未进二级 / 切换落空的结果
  如实保留在证据中（`run.log` 尾行仍记 UNVERIFIED，与
  `901-result.json` 的 6/6 并存），本节结论以 `901-result.json` +
  三个 dump + logcat 原文为准。

### step 26 自动化闭环（round-037 → round-039，app 代码自 `b2d2753` 未改，单测恒 989）

| 轮次 | 结果 | step 26 | 根因 / 修复 |
|---|---|---|---|
| round-037（14:11:24→14:23:33，729s） | 27 步 **PASS 24 / FAIL 1 / UNVERIFIED 2**，断言 P164/F1/U6，exit_code=1，`NEW_DEFECT` 1：`EMU-26-danmaku-more-row` | **FAIL P2/F1/U4**：两次进入二级面板 dump 仍为一级 5 行 | `evidence/step26-diagnosis.md`：harness 用 tap 开面板，首个 DPAD_DOWN 被焦点层夺焦（`selectedRow` 保持 0，后续键被预路由消费，计数整体偏移一格）——非面板导航逻辑错误。修复为纯 D-pad 开面板路径（`b79d691`），不改 app 代码 |
| round-038（15:09:10→15:21:38，749s） | 27 步 **PASS 24 / FAIL 0 / UNVERIFIED 3**，断言 P168/F0/U3，exit_code=0，`defects.json=[]` | **UNVERIFIED P6/F0/U1**：二级面板已进入、行 / 切换翻转 / 切回 / BACK 全部 PASS，唯一未验证为 `danmaku_more_hint`（切换后 dump 无 `tv_player_hint`，hint 仅 1600ms 淡出、dump 时序敏感） | hint 抓取修复：1600ms 窗口内 ~200ms 轮询 dump（最多 6 次，`b79d691`） |
| round-039（15:28:55→15:41:26，751s） | 27 步 **PASS 25 / FAIL 0 / UNVERIFIED 2**，断言 P169/F0/U2，exit_code=0，`defects.json=[]` | **PASS P7/F0/U0**：`danmaku_more_hint` 捕获 `tv_player_hint='弹幕已关'` 且与行值翻转方向一致（`开启`→`关闭`），切回 dump 亦含 `弹幕已开` | — |

- 工具 selftest：round-037 **520/520** → round-038 **524/524** →
  round-039 **526/526**（`pngstat.py` 恒 12/12）；APK：round-037
  `6c2542b5…`（7,886,433 B）→ round-038 `9001603d…` → round-039
  `2cc3d8f4b9f40aaeecffb0a0f7200dee07f6b0b0e30777628935eba38e6c79ac`
  （7,886,433 B）。三轮保数据 `install -r`、`firstInstallTime` 不变、
  `uname=lsCoco` 计数 1、dropbox 3→3。
- 901 结论：**已实现、已验证**——人工补充实测 6/6 + step 26
  自动化在 round-039 含 hint 全 PASS。剩余 UNVERIFIED 2（step03 气泡、
  step07「猜你想搜」）均为服务端数据态，与 901 无关。

## 1.15 gated card/view_v2 数据层（2026-12-24，`4387249`；round-040 复验）

> 本节为 §1.14 之后 `GET /x/tv/card/view_v2` 数据层收口：门控拉取 +
> 四 ext 解析 + 42 roomId 提取。数字以 `docs/e2e/rounds/round-040/`
> （`REPORT.md` / `summary.json`）、vectr #1674（实现）/ #1675
> （reviewer-card-2）/ #1679（推送）为准。官方规格取证见 vectr
> #1672：`VideoPlayApiService.requestView`（38 参 `@GET
> "/x/tv/card/view_v2"`，`GeneralResponse<AutoPlayCard>`）；游客探针
> `docs/e2e/evidence/tv-playurl-probe.md` §B：`view_type=1` 恒
> `code=76346` data=None，`view_type=2` 仅 16 个通用字段、无四 ext。

### 实现（`4387249`）

- 门控：`BiliClient.fetchViewV2(cardType, objectId, cb)` 入口先判
  `TvAuthStore.isValid()` + access_key 非空（异常按无凭据），再判
  `card_type` / `object_id` 双空 → `postError` 不发 HTTP；请求参数
  `buildViewV2Params` 按官方 38 参顺序（`view_type="1"` … `playlist_id`）
  后接公共参数（`platform` / `mobi_app` / `appkey` / `build` / `channel`
  / `sys_ver` / `brand` / `model` / `uid` / `tv_brand` / `ts`），
  `signParams(APPSEC)` + TV UA + Buvid；`shouldRequestViewV2` 纯门控。
- 四 ext 解析：`Models.AutoPlayCard` 补 `autoPlay` / `liveExt`（复用
  `LiveExt`）/ `pgcExt`（`entrance` 7 字段 + `entranceV2` / `entranceV3`
  空模型占位）/ `ugcExt.upExt.liveRoom`（String URL）/ `adExt`
  （`blue_link_ad` `List<LinkAd>` 空模型占位 + `jump_url` /
  `ott_jump_url`）/ `purchaseEntry`（9 字段 String 占位，不消费）；
  `extractRoomIdFromLiveRoom(String)` 纯函数（无 `?` / 无 `roomId` /
  空值 / 非数字 → -1，首个命中、百分号解码）。
- 消费边界：`PlayerActivity` 仅在 `STATE_READY` 且 `!isLive &&
  epId<=0 && resolvedAid>0` 时以 `card_type="1"` / `object_id=aid`
  拉取，`viewV2Gen` + `issuedKey` 去重、回调代际 + `isFinishing` /
  `isDestroyed` 校验；**仅 `roomId>0` 构造 `LiveRoom` 调
  `openLiveFromEndPage`**（42 路由）。39 / 53 仅解析存
  `lastViewV2Card`、不消费跳转 / 不上报；59 无消费入口。
- 审查：reviewer-card-2 **APPROVE**（diff 只读审查，未运行测试 /
  构建，1002 为自报、需 round-040 实测确认；见 vectr #1675）。
- 单测：新增 `CardViewV2Test` 13 用例 → **1002/0/0/0**（基线 989
  +13）；`:app:assembleRelease --offline` BUILD SUCCESSFUL。

### round-040 复验（27 步，2026-12-24 16:01:33→16:14:05，752s）

- 27 步 **PASS 25 / FAIL 0 / UNVERIFIED 2**，断言 **P169 / F0 / U2**
  （171 条），exit_code=0，`defects.json=[]`（NEW_DEFECT 0）；
  step19–26 全部保持 PASS（step26 P7/F0/U0，901 口径不变）；
  step11/12/13/14 播放全部 PASS；单测 1002/0/0/0（`CardViewV2Test`
  13/0/0/0）；APK 7,890,121 B，sha256
  `ca3f122522989d1dedf533ddc9108700ddeaab5b3b9ef52ab3ede926a0241822`；
  保数据 `install -r`、`firstInstallTime` 不变、`uname=lsCoco` 计数 1、
  dropbox 3→3；工具 selftest 526/526、`pngstat.py` 12/12。
- 门控实证：本轮无 TV `access_key`，`view_v2` 不发请求且不影响播放
  （与 round-040 REPORT 结论一致）。

### 未验证风险（不夸大）

- **带 TV access_key 时 `view_type=1` 是否下发四 ext、`object_id=aid`
  口径均未带 key 实测**（游客恒 76346，`view_type=2` 无四 ext）——
  42 数据层已实现、待带 key 实测；勿按游客推断写死。
- `EntranceV2` / `EntranceV3` / `LinkAd` 内部字段未取证，空模型占位
  解析（Gson 忽略未知字段）；39 / 53 消费跳转 / 广告上报未做。
- 59 `purchase_entry` 仅模型占位，涉付费 / 收银台链路，须独立评审，
  无入口。PGC / 直播不拉取（仅 `!isLive && epId<=0`）。
- 910（音量均衡，49）：ExoPlayer 无 loudnorm 等价 DSP，维持缺席，
  不展示入口（见 §1 / TRI-05 行）。

## 1.16 SettingActivity「跳过片头片尾」行与 fetchViewV2 空白口径修复（2026-12-24，`009af2f` / `dfa21f9`；round-041 / round-042）

> 本节为 §1.15 之后 round-041 / round-042 的 app 侧收口：先
> `fetchViewV2` 空白双空口径统一（`009af2f`，round-041），后
> `SettingActivity` 播放设置新增「跳过片头片尾」行（`dfa21f9`，
> round-042）。数字以 `docs/e2e/rounds/round-041/` /
> `docs/e2e/rounds/round-042/`（`REPORT.md` / `summary.json`）与
> `round-042/evidence/setting-skip-supplement.md` 为准。
> Setting skip 行取代 §1.5「其它行（…跳过片头片尾…）因无消费点
> 不展示」的口径——该行现已有 907 同源消费点（见下）。

### fetchViewV2 空白双空口径修复（`009af2f`，round-041）

- 修复：`BiliClient.fetchViewV2` 的 `card_type` / `object_id` 双空
  判空由 `isEmptyStr`（不 trim）统一为 `isBlankStr`（trim 后判空），
  与 `shouldRequestViewV2` 同口径；纯空白 `" "` 不再误发请求，双空
  仍 `postError`「缺少 card_type/object_id」不发 HTTP。顺带闭合
  §1.15 / `EVIDENCE_INDEX.md` §20.1 记下的 `isEmptyStr` vs
  `isBlankStr` 轻微不一致（`PlayerActivity` 恒传非空，UI 不可达，
  本轮以纯函数 / 源码接线断言钉死口径）。
- `extractRoomIdFromLiveRoom` 百分号解码正例：`roomId=%34%35%36→456`
  （带前后参数）、混合 `%3456`、键 `%72oomId`、解码后 `abc→-1`。
- 审查 / 单测：`CardViewV2Test` 13 → **15/0/0/0**，全量单测
  **1004/0/0/0**（round-040 的 1002，+2）。
- round-041 复验（27 步，2026-12-24 16:29:54→16:42:10，736s）：
  **PASS 25 / FAIL 0 / UNVERIFIED 2**，断言 **P169 / F0 / U2**
  （171 条），exit_code=0，`defects.json=[]`；step19–26 全部保持
  PASS，step11/12/13/14 播放全部 PASS；APK 7,890,126 B，sha256
  `7ca1467b81f4343c7116e8b7db18f607e3119e086de157b7608fd36e4dfbef55`；
  保数据 `install -r`、`firstInstallTime` 不变、`uname=lsCoco`
  计数 1、dropbox 3→3；工具 selftest 526/526、`pngstat.py` 12/12。

### SettingActivity「跳过片头片尾」行（`dfa21f9`，round-042）

- 实现：`SettingActivity.rebuildPlayRows` 播放设置 pane 新增
  `ROW_SKIP_TITLES_ENDINGS` 行，官方子序
  **清晰度 → 跳过片头片尾 → 在线人数显示**（quality → skip →
  online_display）；读写复用 `Prefs.getSkipTitlesAndEndings()`，
  默认 true，与播放器 907（§1.13）同源——Setting 行是设置入口，
  907 动态行仍只在播放器「更多」二级面板、仅 `clipAvailable` 时
  展示，两个入口不合并。
- 审查：reviewer-setting-skip **APPROVE**。
- 单测：`SettingPageTest` **24/0/0/0**，全量单测
  **1007/0/0/0**（round-041 的 1004，+3）。
- round-042（27 步，2026-12-24 16:57:03→17:09:45，762s）：
  **PASS 24 / FAIL 0 / UNVERIFIED 3**，断言 **P168 / F0 / U3**
  （171 条），exit_code=0，`defects.json=[]`；step19–25 保持 PASS，
  step11/12/13/14 播放全部 PASS。注意 step21 PASS 但其
  `setting_play_default` 只断言「清晰度 + 在线人数显示」两行，
  **未含新 skip 行**（工具三行断言在 round-043 落地，见 §1.17）；
  唯一新增 UNVERIFIED 为 step26 `danmaku_more_hint`（1600ms
  窗口内 6 次 dump 均无 `tv_player_hint`，行值已翻转，属时序
  波动，round-043 已收口）。APK 7,890,634 B，sha256
  `12e12db44013159f18714161f0b912bc1e68fb7a20758bf6ee8e0c62d7c96917`；
  保数据 `install -r`、`firstInstallTime` 不变、`uname=lsCoco`
  计数 1、dropbox 3→3；工具 selftest 526/526。
- 补充实测（E2E 之后单独执行，**PASS**，
  `round-042/evidence/setting-skip-supplement.md`）：直启
  `SettingActivity`，三行 bounds 序：清晰度
  `[464,221][531,255]` → 跳过片头片尾 `[464,381][599,415]` →
  在线人数显示 `[464,541][599,575]`；skip 行初始「开启」
  `selected=true`；tap「关闭」chip（606,467）翻转为「关闭」
  `selected=true`；tap「开启」chip（506,467）切回「开启」
  `selected=true`；恢复后 `bilitv_prefs.xml` 中
  `skip_titles_endings=true`；全程前台 `SettingActivity`，无新
  崩溃，BACK 回 `MainActivity`。

## 1.17 E2E 工具 step21 / step26 改进（2026-12-24，`a1fb1d4`；round-043）

> 本节为 §1.16 之后 E2E 工具（`tools/emulator-e2e/run_round.py`）
> 收口：step21 播放设置三行顺序断言 + step26 hint logcat 兜底。
> app 代码自 round-042（`dfa21f9`）未改，单测恒 1007；数字以
> `docs/e2e/rounds/round-043/`（`REPORT.md` / `summary.json`）为准。

- step21：`setting_play_default` 由「清晰度 + 在线人数显示」两行
  AND 断言改为按 bounds top 升序断言三行
  **清晰度 → 跳过片头片尾 → 在线人数显示**（含 §1.16 新行）。
- step26：`danmaku_more_hint` dump 轮询耗尽后新增 logcat 兜底——
  切换前 `logcat -c` 清空，取切换后末条 `danmaku toggled`
  方向（`off` / `on`）与行值翻转方向比对；dump 命中时不走兜底。
- 审查：reviewer-020 **REJECT**（乱序夹具测屏外门控）→ fix →
  reviewer-020-2 **APPROVE**。工具 selftest **526/526 → 541/541**
  （+15，含 step21 三行顺序 + step26 轮询耗尽 / 反向 / 负例夹具），
  `pngstat.py` 恒 12/12。
- round-043 复验（27 步，2026-12-24 17:33:27→17:45:58，751s）：
  **PASS 25 / FAIL 0 / UNVERIFIED 2**，断言 **P169 / F0 / U2**
  （171 条），exit_code=0，`defects.json=[]`；step21
  `setting_play_default` 三行顺序断言 **PASS**；step26
  `danmaku_more_hint` **PASS**（dump 轮询命中
  `tv_player_hint='弹幕已关'`，与「开启」→「关闭」翻转方向一致；
  本轮未触发 logcat 兜底，兜底路径仅由 selftest 541/541 夹具
  覆盖——如实区分，未夸大为真机兜底实测）；step19–26 全部 PASS，
  step11/12/13/14 播放全部 PASS。APK 7,890,639 B，sha256
  `79b150609c23d4578ee187ad6d31f1d4ecbdeb7ac277a9678067894b5e51be06`
  （app 源码未改，`assembleRelease --rerun-tasks` 新鲜重建，
  较 round-042 +5 B）；保数据 `install -r`、`firstInstallTime`
  不变、`uname=lsCoco` 计数 1、dropbox 3→3。剩余 UNVERIFIED 2
  仍为 step03 气泡 / step07「猜你想搜」数据态。

## 2. reviewer-4 额外缺口（`docs/alignment` 仅 vectr note #1380 留档）

| 缺口 | 状态 | 证据 / 原因 | 解锁条件 |
|---|---|---|---|
| 直播线路(14) | **已实现** | 官方证据与实现规格见 vectr #1380（`live_stream_v2` / `LiveLine` / `LineMenuData`）；实现见 TRI-29 行证据；reviewer-11 REJECT → 整改 → reviewer-12 APPROVE（vectr #1390/#1392） | —（已随 `16721d0` + round-011 部署电视） |
| 「关于我们 / 用户协议 / 隐私政策 / 设置列表」入口 | **已实现（Phase 1 + Phase 2 首批 + Round 6 + Round 7）** | 2026-12-22 按官方 `MainMyFragment` 重建独立 `MineActivity`：`setting_rv` 6 列网格（fallback 10 项，服务端 `personal_center` 有 `access_key` 时优先），`about`（code 4）→ `AboutActivity` → 用户协议 → `LegalTextActivity` 已通（E2E step15/16 PASS，round-013/014）；2026-12-23 Phase 2 首批 `isImplementedCode={4,5,7,11,12,15}`（code 5/11/7/15 进入目标页，code 12 uri 门控），code 16 已过滤；Phase 2b 补齐通知中心 code 14，`isImplementedCode={4,5,7,11,12,14,15}`（见 §1.3）；Round 5 补齐版本升级 code 1，`isImplementedCode={1,4,5,7,11,12,14,15}`（见 §1.4，有意简化与延后项登记在案）；Round 6 补齐设置页 code 0 / 13，`isImplementedCode={0,1,4,5,7,11,12,13,14,15}`（见 §1.5）；Round 7 补齐播放实验室 code 6（本地项），`isImplementedCode={0,1,4,5,6,7,11,12,13,14,15}`（见 §1.6）。仅模式（code 8）等 setting 项目标页仍未实现（见 §1.6 / `PHASE2_BACKLOG.md`），Round 11 起模拟器 Web Cookie 态（`bilitv_auth`，`uname=lsCoco`，`TvAuthStore` 无 `access_key`）空 key 调用 `personal_center` 已 code=0、settings 经服务端绑定（10 项 title 与 fallback 一致，版本升级副文案「已是最新版本」）；未登录态仍回落 fallback 10 项（见 §1.10） | 模式等 setting 目标页需逐页实现 / 实测；`settings` 服务端结构已在 Cookie 态实测，TV `access_key` 态仍待实测 |
| 「我的资产 / 权益中心」 | 部分实现（宿主已具备，数据仍阻塞） | 官方 `x/tv/user/combine?access_key=` 的 `personal_card.vip_jump_url` / `AssetInfo.jump_url` 走 H5 通用路由；Phase 2 首批已落地 WebView / H5 宿主（`WebViewActivity` / `ScrollableWebViewActivity` + `H5Url`），privilege / capital / `cl_my_asset` 经 URL 判定非空才开 WebView、否则 no-op（round-015 补充实测覆盖 code 7/15 WebView 加载）。旧自研说明弹窗 `showAcctNoticeDialog` 已随个人中心重建删除；Phase 1 仅做 `vip_bar` / `cl_my_asset` 展示 gating（无数据 GONE）；Round 11 Cookie 态空 key 调 `combine` 已 code=0、`vip_bar` 出现（超级大会员 / 立即开通 / 权益中心），但 `vip_jump_url` / `AssetInfo.jump_url` 等 URL 数据仍未证实 | 需 TV `access_key` 实测 combine 响应 / URL 数据；vip_buy / coupon → `/coupon` 仍待补 |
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
- **个人中心 Phase 2 首批**：reviewer-33（WebView）**APPROVE**；
  reviewer-34（NetDiag）REJECT → 整改 → reviewer-36 **APPROVE**；
  reviewer-35（HelpFeedback）REJECT → 整改 → reviewer-37 REJECT → 整改 →
  reviewer-38 **APPROVE**；全量单测 **818/0/0/0**。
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
- **Round 5（fallback 文案 + 版本升级 code 1 + E2E 21 步）**：文案修正
  reviewer-49 复核；版本升级 reviewer-49 REJECT → fix → reviewer-51
  **APPROVE**；E2E step19/20 reviewer-48 REJECT → 整改 →
  reviewer-50 **APPROVE**。全量单测 **862/0/0/0**（62 个 XML）；工具
  selftest **429/429**、`pngstat.py` 12/12。round-018 21 步 **PASS 19 /
  FAIL 0 / UNVERIFIED 2**、断言 P120/F0/U2、exit 0、APK `c837af07…`
  （7,818,048 B）；升级补充实测 tap → `GET upgradeV2` 空数据 →
  fail-closed 留在 `MineActivity`，无 server `version` 数据时
  `tv_prompt` GONE（见 §1.4）。
- **Round 6（SettingActivity code 0/13 + Mine 未登录态）**：Setting 页
  reviewer-46 规格 → reviewer-53 REJECT → fix → reviewer-54 **APPROVE**；
  Mine 未登录态 worker-mine-login-state → reviewer-55 REJECT（统一登录
  谓词误判）→ fix → reviewer-56 **APPROVE**。全量单测 round-019
  **885/0/0/0** → round-020 **887/0/0/0**（63 个 XML）；工具 selftest
  **429/429**、`pngstat.py` 12/12。round-019 / round-020 21 步均
  **PASS 19 / FAIL 0 / UNVERIFIED 2**、断言 P120/F0/U2、exit 0、
  `defects.json=[]`；APK `b8cbebf9…`（7,846,816 B）/ `1e526fc7…`
  （7,847,065 B）；Setting 补充实测四 tab 可达、无崩溃，round-020
  轻量补充核验四 tab / 隐私 2 项 / 已登录 `switch_account` no-op
  （见 §1.5）。
- **Round 7（PlayerLab code 6 + E2E 22 步 step21）**：PlayerLab
  reviewer-57 规格 → reviewer-59 REJECT → fix → reviewer-61 REJECT
  → fix2 → reviewer-62 **APPROVE**；step21 reviewer-58 REJECT →
  worker-harness-014-fix → reviewer-60 **APPROVE**。全量单测
  **907/0/0/0**（64 个 XML）；工具 selftest **443/443**、`pngstat.py`
  12/12。round-021 / round-022 22 步均 **PASS 20 / FAIL 0 /
  UNVERIFIED 2**、断言 P130/F0/U2、exit 0、`defects.json=[]`；APK
  `64a6abb6…`（7,857,671 B）/ `b03c16ee…`（7,857,742 B）；PlayerLab
  补充实测全通过（见 §1.6）。
- **Round 8（WatchLater + HelpFeedback type1/3 展示版 + E2E 23 步 step22）**：
   WatchLater reviewer-66 **APPROVE**；HelpFeedback reviewer-67 APPROVE →
   fix → reviewer-68 APPROVE → round-024 零宽实测 → fix2 → reviewer-69
   **APPROVE**；step22 reviewer-64 REJECT → worker-harness-015-fix →
   reviewer-65 **APPROVE**。单测 **936 → 940 → 941**（65 个 XML）；工具
   selftest **459/459**、`pngstat.py` 12/12。round-023~025 23 步均
   **PASS 21 / FAIL 0 / UNVERIFIED 2**、断言 P140/F0/U2、exit 0、
   `defects.json=[]`；APK `4a78a378…`（7,874,455 B）/ `fdf2d6d9…`
   （7,873,695 B）/ `e0b6a337…`（7,873,586 B）；round-025 type1 复核
   6 分类非零宽（378/379 px）、切换 doc 更新、HTML 正常、dropbox 2→2
   （见 §1.7）。
- **Round 9（E2E 25 步 step23/24 + reviewer-70 TRI 复查）**：step23/24
  reviewer-71 **REJECT** → worker-harness-016-fix → reviewer-72
  **APPROVE**；reviewer-70 复查 TRI-06 已实现（`/x/tv/live/feedback/list|add`）
  并给出其余阻塞项最新链路与共同根因（web playurl 无 `AutoPlayCard`/`clip`，
  vectr #1581）。工具 selftest **480/480**、`pngstat.py` 12/12；
  单测 **941/0/0/0**（65 个 XML）。round-026 25 步 **PASS 23 / FAIL 0 /
  UNVERIFIED 2**、断言 P150/F0/U2、exit 0、`defects.json=[]`；
  APK `91dbb202…`（7,873,593 B，仅 git revision 嵌入差异）；
  step23 P4/F0/U0、step24 P6/F0/U0（见 §1.8）。
- **Round 10（reviewer 次要项收口 + reviewer-73 TV playurl / `AutoPlayCard`
  取证）**：worker-ui-polish 4 项小改（`bg_feedback_category` selector /
  `WatchLaterLogic.hasMore` `page.num<=0` 守卫 / loading 显示
  `R.string.loading` / `MineActivity` 注释）+ 新增 2 测试，reviewer-75
  **APPROVE**；reviewer-73 纠正数据源（vectr #1594）：39/42/53/59 为
  `GET /x/tv/card/view_v2` 的 `AutoPlayCard`（无 `access_key` 阻塞），
  907 为 `GET /x/tv/playurl` 的 `data.clip`（待游客态探针）。单测
  **943/0/0/0**（65 个 XML）；工具 selftest **480/480**、
  `pngstat.py` 12/12。round-027 25 步 **PASS 23 / FAIL 0 /
  UNVERIFIED 2**、断言 P150/F0/U2、exit 0、`defects.json=[]`；
  APK `883d64b4…`（7,874,442 B）；轻量冒烟 HelpFeedback 6 分类宽
  378–379 px、初始「播放卡顿」`selected=true`、点「音画不同步」
  `selected` 转移、截图目视粉色选中背景、无崩溃；dropbox 2→2
  （见 §1.9）。
- **Round 11（Mine Cookie 数据门控 + round-028）**：`loadData` 门控改
  统一登录谓词（Cookie 态空 `access_key` + Cookie、TV 态真 key、未登录
  不调）+ `MineActivity.onCreate` 补 `Prefs.init` 修冷启崩；reviewer-76
  **APPROVE**。6 接口实测 4 个 code=0（myinfo UID 9261535/Lv.6、combine
  `vip_bar`、personal_center 服务端 settings、to_views 容器）、cheese code=0
  data 空、follow -400（见 §1.10）。单测 **944/0/0/0**（65 个 XML）；
  round-028 25 步 **PASS 23 / FAIL 0 / UNVERIFIED 2**、断言 P150/F0/U2、
  exit 0、`defects.json=[]`；APK `6e750a3a…`（7,874,553 B）；补证冷启
  COLD 372ms 不崩、Mine → `WatchLaterActivity` cards=2；dropbox 3→3。
- **Round 12（MinePageTest 门控补强 + step25 `mine-cookie-data` +
  round-029/030）**：`MinePageTest` 补强 6 fetch 逐个在 `if (loggedIn)`
  内 / else 不含 / `super.onCreate < Prefs.init < loadData`，测试数仍
  944；step25 屏内门控 + `UID\s*\d+` + 新 vip 门控（`vip_bar` 屏内且
  `vip_buy_btn` 文案非空）+ 滚动 ≤12；reviewer-77 REJECT → fix →
  reviewer-78 **APPROVE**，selftest **492/492**。单测 **944/0/0/0**；
  round-029 / round-030 26 步均 **PASS 24 / FAIL 0 / UNVERIFIED 2**、
  断言 P158/F0/U2、exit 0、`defects.json=[]`；APK `6640d5aa…`
  （7,874,556 B，两轮完全一致）；step25 两轮 PASS（P8），round-030
  `vip_buy_btn='立即开通'`、`tv_uid='UID 9261535'`、下滚 2 次命中
  「已是最新版本」；dropbox 3→3（见 §1.11）。
- **Round 13（Mine 收藏容器数据源改造 + round-031/032）**：reviewer-79
   调查（vectr #1626）确认 `cheese/fav/list` 课堂收藏专用、普通收藏走
   Cookie 收藏夹 API；Cookie 态 `fetchFavFolders`（`TvAuthStore.mid()` →
   `AuthSession.mid()` / `parseMid` → `fetchNav` 兜底）+ Σ`media_count`
   > 0 门控显示 `container_favorite_v2`，TV-only 保留 cheese 门控；
   `countContainerItems` 支持 `mDataList` / 跳过不可用键。reviewer-80
   REJECT → fix → reviewer-81 **APPROVE**。单测 **947 → 949**（65 个
   XML）；round-031 / round-032 26 步均 **PASS 24 / FAIL 0 /
   UNVERIFIED 2**、断言 P158/F0/U2、exit 0、`defects.json=[]`；APK
   `c8c8eabe…`（7,875,290 B）/ `d46f10d9…`（7,875,339 B）；收藏容器
   实测 folders=9 totalMedia=95 visible=true、点 → `FavActivity` 9 夹 →
   BACK 仍可见；dropbox 3→3（见 §1.12）。
- **907「跳过片头片尾」（TRI-16，`2e68f2e` + `6205982`）**：`fetchTvPlayUrlClip`
  （`https` / `ts` 签名、type1-type2 参数）+ `ClipSkipLogic` 纯逻辑 +
  `Prefs` `skip_titles_endings`（默认 true）+ `PlayerSettingsPanel` 907
  动态行（仅 `clipAvailable`）+ 保位 / 代际 / 回退（`ClipFetchGate`
  per-key token）；reviewer-907 REJECT → fix → reviewer-907-2 REJECT
  （Gate 全局单键）→ fix2 → reviewer-907-3 **APPROVE**。单测
  **983/0/0/0**（+34 vs 949）；round-035 26 步 **PASS 24 / FAIL 0 /
  UNVERIFIED 2**、断言 P162/F0/U2、`defects.json=[]`、APK
  `948cfaa8…`（7,885,157 B）；补充实测 PGC 预警 toast 已捕获（907 行
  / seek HUD 竞态 UNVERIFIED）；复现验证（`clip-907-verify.md`）907 行
  展示 / 458→549 seek / 开关关闭不再跳 / 恢复开启 / UGC 播放正常
  均 PASS，UGC 行缺席 dump UNVERIFIED（见 §1.13）。
- **901「弹幕开关」VOD/PGC「更多」二级面板（`b2d2753`，step26
  闭环于 round-039）**：901 插为二级面板第二位（906→**901**→902→
  903→908→911），`PlayerActivity` 打开面板同步当前态、弹幕 overlay /
  进「更多」重同步；reviewer-901-2 REJECT（overlay 不同步）→ fix →
  reviewer-901-3 **APPROVE**。单测 **989/0/0/0**（+6 vs 983）；
  round-036 26 步 **PASS 24 / FAIL 0 / UNVERIFIED 2**、断言
  P162/F0/U2、APK `c7a36512…`（7,886,429 B），901 补充实测
  **6/6 PASS**（第二位 / 切换 hint+logcat / 切回开启）；step 26
  自动化：round-037 **FAIL**（P24/F1/U2、断言 P164/F1/U6，
  `EMU-26-danmaku-more-row`，tap 首键夺焦）→ D-pad 导航修复 →
  round-038 **UNVERIFIED**（P24/F0/U3、step26 P6/F0/U1，hint 未捕获）
  → hint 1600ms 轮询修复 → round-039 **PASS 25 / FAIL 0 /
  UNVERIFIED 2**、断言 P169/F0/U2、step26 含 hint **P7/F0/U0**、
  selftest 526/526、APK `2cc3d8f4…`（见 §1.14）。
- **gated card/view_v2 数据层（`4387249`，round-040 复验）**：
  `BiliClient.fetchViewV2` 仅 `TvAuthStore.isValid()` + key 非空时
  发请求（38 参官方顺序 + 公共参数 + `ts`，`signParams(APPSEC)`），
  `Models.AutoPlayCard` 四 ext 解析（`pgc_ext` / `ugc_ext.up_ext.live_room`
  / `ad_ext.blue_link_ad` / `purchase_entry`），纯函数
  `extractRoomIdFromLiveRoom` → `roomId>0` 直播路由；39 / 53 只解析
  不消费、59 无入口；reviewer-card-2 **APPROVE**（diff 只读）。
  单测 **1002/0/0/0**（+13 `CardViewV2Test`）；round-040 27 步
  **PASS 25 / FAIL 0 / UNVERIFIED 2**、断言 P169/F0/U2、
  `defects.json=[]`、APK `ca3f1225…`（7,890,121 B），无 key 门控
  不发请求、播放正常。带 key 下发四 ext / `object_id=aid` 口径未
  实测，42 数据层待带 key 验证（见 §1.15）；910 维持缺席。
- **fetchViewV2 空白双空口径修复（`009af2f`，round-041）**：
  `fetchViewV2` 双空判空 `isEmptyStr` → 统一 `isBlankStr`（trim），
  与 `shouldRequestViewV2` 同口径（纯空白不再误发请求）；`roomId`
  百分号解码正例（`%34%35%36→456` 等）。`CardViewV2Test` 15/0/0/0，
  单测 **1004/0/0/0**（+2 vs 1002）；round-041 27 步 **PASS 25 /
  FAIL 0 / UNVERIFIED 2**、断言 P169/F0/U2、APK `7ca1467b…`
  （7,890,126 B），step19–26 全部 PASS（见 §1.16）。
- **SettingActivity「跳过片头片尾」行（`dfa21f9`，round-042）**：
  播放设置 pane 新增 skip 行，官方子序 quality → skip →
  online_display，复用 `Prefs skip_titles_endings`（默认 true）
  与 907 同源；reviewer-setting-skip **APPROVE**。单测
  **1007/0/0/0**（`SettingPageTest` 24，+3 vs 1004）；round-042
  27 步 **PASS 24 / FAIL 0 / UNVERIFIED 3**、断言 P168/F0/U3，
  APK `12e12db4…`（7,890,634 B）；step21 当轮只断言两行，skip 行
  由补充实测单独验证 **PASS**（三行 bounds 序 + 开启→关闭→开启
  恢复 + prefs `skip_titles_endings=true`，见 §1.16）。
- **E2E 工具 step21 / step26 改进（`a1fb1d4`，round-043）**：
  step21 `setting_play_default` 改 bounds top 升序三行断言；
  step26 `danmaku_more_hint` dump 轮询耗尽后 logcat 兜底
  （切换前 `logcat -c`、末条 `danmaku toggled` 方向判据）；
  reviewer-020 REJECT（乱序夹具测屏外门控）→ fix →
  reviewer-020-2 **APPROVE**；selftest **541/541**（+15 vs 526）。
  app 代码自 round-042 未改，单测恒 1007；round-043 27 步
  **PASS 25 / FAIL 0 / UNVERIFIED 2**、断言 P169/F0/U2、APK
  `79b15060…`（7,890,639 B）；step21 三行断言 PASS，step26 hint
  PASS（dump 命中，logcat 兜底仅 selftest 夹具覆盖，见 §1.17）。
- **Phase 2b（903 + 通知中心 code 14）**：reviewer-39 / 41（play 903）REJECT →
  整改 → reviewer-41 REJECT（启动异常）→ fix2 → reviewer-43 **APPROVE**；
  reviewer-40 / 42 / 44（通知）REJECT → fix → reviewer-42 REJECT（code 小数）
  → fix2 → reviewer-44 **APPROVE**；全量单测 **843/0/0/0**（60 个 XML）。
  round-016 留档（P16/F1/U2，exit 1，step00 环境瞬断）；round-017
  **PASS 17 / FAIL 0 / UNVERIFIED 2**、断言 P104/F0/U2、exit 0、APK
  `bf3ba76082249000c64432e1d6ea992e9f995fd3d9487a6585d329558228032a`（见 §1.3）。
- **E2E round-015（Phase 2 首批验证轮）**（`docs/e2e/rounds/round-015/`）：
  19 步 exit 0，步骤 **PASS 17 / FAIL 0 / UNVERIFIED 2**（step03 / step07
  数据态）；断言 **P104 / F0 / U2**（106 条）；`defects.json` 0 个缺陷；
  单测 **818/0/0/0**（+77）；APK 7,785,557 B，sha256
  `dde75393cf0280d7ac2c13ccb316edcc7b69ffc0e616780a78e3d16775a93168`；
  selftest `run_round.py` **412/412**、`pngstat.py` 12/12；commit `a8b5fb7`。
  与 round-014 判定完全一致（无回归），另有 Phase 2 补充实测 code 5/11/7/15
  四项进入预期 Activity 且无崩溃（见 §1.2 与
  `docs/e2e/rounds/round-015/evidence/phase2-supplement.md`）。
- **TV 部署**：round-010 APK（`945872d6…`，7,709,582 B）2026-12-22 19:19:00 部署
  TCL 电视，记录 `docs/e2e/evidence/tv-deploy-round010.md`（commit `d395c2a`）；
  round-011 APK（`bdc2f7ea…`）20:16:34 部署，记录
  `docs/e2e/evidence/tv-deploy-round011.md`（commit `96b2793`）。保位修复随
  round-011 装入电视；**用户复测确认待定**。round-014 部署尝试 **BLOCKED**
  （2026-12-22 23:08–23:10，电视 `192.168.15.127:5555` adb offline、隧道正常，
  未安装、未发 POWER / 未唤醒），记录
  `docs/e2e/evidence/tv-deploy-round014.md`（commit `7b0355d`）；**电视当前
  仍为 round-011 APK**（`bdc2f7ea…`），round-014 APK 尚未入电视。
  round-014 另有一次重试（2026-12-22 23:20–23:22，`tv-deploy-round014.md`
  §7）：两轮各等待 45s 仍 `offline`，结论仍 **BLOCKED**、未安装。
  round-015 部署亦 **BLOCKED**（2026-12-23 00:33–00:34，`tv-deploy-round015.md`：
  两轮 `tvconnect.sh` 均因跳板机 `weather` ssh 超时 / `tailscale` offline 未建
  隧道，未安装），电视仍为 round-011 APK。
- 历史轮次（round-004~010）逐轮数字见 `docs/e2e/FINAL_ACCEPTANCE_REPORT_ALIGNMENT.md`
  §4 与各轮 `REPORT.md`；round-008 step17 的 2 个 NEW_DEFECT 已诊断为工具断言过时
  （`docs/e2e/rounds/round-008/DIAGNOSIS-step17.md`），round-009 step17 恢复 PASS。

## 4. 剩余阻塞项（按解锁条件归类）

1. **需 TV `access_key`（扫码登录）**：服务端 `personal_center` 的 `settings`
   结构与 myinfo / combine 响应已在 Web Cookie 态（空 key + Cookie）实测成功
   （Round 11，见 §1.10），TV `access_key` 态仍待实测；我的资产 / 权益中心的数据与 URL
   （H5 / WebView 宿主已随 Phase 2 首批具备，见 §1.2）。关于 / 用户协议 /
   权限信息 / 项目指引入口已实现，不再阻塞。
2. **端点 / 数据未证实**：TRI-05（DSP 能力）、09、10、11、12、14、15。
   TRI-18（903）已随 Phase 2b 实现（打开官方 `/faq` 页，见 §1.3）；
   TRI-06（举报 47）已随 reviewer-70 复查确认已实现（`/x/tv/live/feedback/list|add`，
   需 `access_key`，见 §1.8）；907（TRI-16）已随 `2e68f2e` 实现并经
   `6205982` 复现验证（见 §1.13），不再阻塞。其余阻塞项按 reviewer-73
   取证（vectr #1594，见 §1.9）为同一链路：39/42/53/59 数据源为
   `GET /x/tv/card/view_v2` 的 `AutoPlayCard`（`pgc_ext` /
   `ugc_ext.up_ext.live_room` / `ad_ext.blue_link_ad` /
   `purchase_entry`），本仓只用 web playurl、从不取该接口，且无 TV
   `access_key` 时服务端行为未证实（TV 族 Web Cookie 恒 -101）→
   **阻塞**。**更新（2026-12-24，`4387249`，见 §1.15）**：原
   `fetchTvCardView` 探针已被 gated 数据层 `fetchViewV2` 取代——
   仅 `TvAuthStore.isValid()` 发请求、四 ext 解析、42 `roomId`
   提取 → 直播路由已实现；**42 数据层已实现、待带 TV key 实测
   下发**，39 / 53 只解析不消费，59 无入口。剩余阻塞：带 key
   下发四 ext / `object_id=aid` 口径实测、39 / 53 消费链路、
   59 资金链路评审（优先级 42 → 39 → 53 → 59 保留）；
   `fetchViewV2` 双空判空 `isEmptyStr`（不 trim）与
   `shouldRequestViewV2` 的 `isBlankStr` 不一致已在 `009af2f`
   修复（统一 `isBlankStr`，round-041 复验，见 §1.16）；
    907 的原 `fetchTvPlayUrlMeta` 游客态 `data.clip` 探针已被
    `fetchTvPlayUrlClip` 实现取代（见 §1.13）；15/12/05 维持阻塞，
    59 涉资金不做假入口；910（49 音量均衡）ExoPlayer 无 loudnorm
    等价 DSP，维持缺席、不展示入口。
3. **数据态（非缺陷）**：step03 气泡、step07「猜你想搜」随服务端数据变化而 UNVERIFIED。
   round-041~043 均仍为此 2 步 UNVERIFIED（round-042 的第 3 步
   step26 hint 时序 UNVERIFIED 已在 round-043 收口，见 §1.17）。
4. **个人中心 Phase 2/3 剩余**：setting grid 仍未实现的模式（code 8，
   待 `access_key`、不实现）、播放器检测完整页（code 12 目前仅 uri
   门控）、帮助反馈 FEEDBACK / KEFU 提交端点（type1/3 展示版已做，
   提交不可做）、已登录态 `switch_account` 账号管理页（不建议实现；
   未登录态已接 `LoginActivity`）、vip_bar 中 vip_buy / coupon 与
   `cl_my_asset` → `/coupon`、`container_hot` 点击（目标未证实）、
   `his_favo_guide_model`——任务清单见
   `docs/alignment/PHASE2_BACKLOG.md`。首批已完成：WebView / H5 宿主 +
   code 7/15/privilege/capital 门控、code 5 net_diagnosis、code 11
   help_feedback（部分）、code 12 uri 门控、code 16 tv_assistant 过滤
   （`isImplementedCode={4,5,7,11,12,15}`）；Phase 2b 已完成：code 14
   notification_center（`NotificationCenterActivity`）与播放器 903
   （`isImplementedCode={4,5,7,11,12,14,15}`）；Round 5 已完成：code 1
   upgrade（副文案 + upgradeV2 检查 + UpgradeActivity 弹窗下载安装，
   `isImplementedCode={1,4,5,7,11,12,14,15}`；有意简化与品牌旁路 /
   自动检查 / `patch` 等延后项见 §1.4）；Round 6 已完成：code 0 / 13
   `SettingActivity`（播放设置子集 / 隐私服务端列表 + 立即提交 / 高级
   个性化推荐 + `global_config` / 分区管理复用 `RegionManageActivity`；
   本地 home_switch / 注销账号未实现）与 Mine 未登录态统一登录谓词
   （`isImplementedCode={0,1,4,5,7,11,12,13,14,15}`；见 §1.5）。
   Round 7 已完成：code 6 `PlayerLabActivity`（仅本地项；远程
   `GET /x/tv/setting/player` 追加项与 TopSpeed 版本切换延后）与 E2E
   22 步 step21 `setting-pages`（`isImplementedCode={0,1,4,5,6,7,11,12,13,14,15}`；
   见 §1.6）。Round 8 已完成：`WatchLaterActivity`（`to_views` 分页，
   容器可见性待 `access_key` 数据）与 HelpFeedback type1/3 展示版
   （无提交；零宽 / HTML / 冷启崩溃已修）及 E2E 23 步 step22
   `player-lab-page`（见 §1.7）。Round 9 已完成：E2E 25 步
   step23 `watch-later-page` / step24 `help-feedback-panels`（见 §1.8），
   TRI-06 确认已实现。Round 10 已完成：reviewer 次要项收口
   （`bg_feedback_category` selector / `WatchLaterLogic.hasMore`
   `page.num<=0` 守卫 / loading 显示 `R.string.loading` /
   `MineActivity` 注释，+2 测试 → 943 全绿，reviewer-75 APPROVE）
   与 reviewer-73 两条链路取证（见 §1.9）；当时剩余阻塞项下一步 P1
   为两个探针：`fetchTvCardView`（`card/view_v2`，必带 `access_key`，
   解锁 39/42/53/59）与 `fetchTvPlayUrlMeta` 游客态 `data.clip`
   探针（解锁 907）——后者已由 §1.13 的 `fetchTvPlayUrlClip` 取代，
   907 已实现已复现，仅 `fetchTvCardView` 仍待派。
   剩余：change_mode（code 8）**不实现、待 `access_key`**（无
   `access_key` 时官方切换均为服务端 POST / 扫码，现态失败关闭 no-op）；
    Round 11 已完成：Mine Cookie 数据门控统一谓词 + `Prefs.init` 冷启修复
    （Cookie 态 myinfo / combine / personal_center / to_views code=0，
    `vip_bar` / 稍后再看容器 / 服务端 `info_bar` 可见；cheese data 空、
    follow -400；见 §1.10）；WatchLater 容器可见性已在 Cookie 态实测
    （Mine → `WatchLaterActivity` cards=2）；help 提交
    （不可做，端点未证实）；已登录账号管理（AccountManager **不建议**，
    退出登录红线）；vip / coupon 与 `cl_my_asset` → `/coupon`；
    myinfo / combine 的 TV `access_key` 态实测；`his_favo_guide_model`；`container_hot`
    目标未证实不派；播放器检测完整页（code 12 仅 uri 门控）。
    Round 12 已完成：`MinePageTest` 门控补强（944 不变）+ E2E 26 步
    step25 `mine-cookie-data` 自动化覆盖 Mine Cookie 数据（`info_bar` /
    `vip_bar` 新文案门控 / 稍后再看容器 → `WatchLaterActivity` / 升级
    提示，reviewer-78 APPROVE，selftest 492/492）；round-029/030 最终
    验收通过（见 §1.11）；剩余仍为 TV `access_key` 态实测与上列未证实
    Round 13 已完成：Mine 收藏容器数据源改造（Cookie 态收藏夹 API
    门控 + TV-only cheese 分流，reviewer-81 APPROVE，见 §1.12）；
    round-031/032 最终验收通过；`container_hot` 仍待 `access_key`。
    项。
     2026-12-24 已完成：`SettingActivity` 播放设置新增「跳过片头片尾」
     行（`dfa21f9`，官方子序 quality → skip → online_display，复用
     `Prefs skip_titles_endings` 与 907 同源，reviewer-setting-skip
     APPROVE，见 §1.16）；round-042 补充实测三行顺序 + 开关恢复
     PASS，round-043 step21 三行顺序断言 PASS、step26 hint 由
     round-042 的时序 UNVERIFIED 转 PASS（`a1fb1d4`，selftest
     541/541，见 §1.17）。播放设置 pane 现为三行（清晰度 / 跳过
     片头片尾 / 在线人数显示）；画面比例 / 编码格式 / 开机自动播放
     / 音量均衡 / 解码等仍无消费点、不展示。
5. **TV 部署**：round-014 APK 未入电视（两次尝试均 BLOCKED，电视不可达，
   见 `tv-deploy-round014.md` §1–§6 与 §7 重试）；round-015 部署亦 BLOCKED
   （2026-12-23 00:33–00:34，跳板机 `weather` 离线，两轮未安装，见
   `tv-deploy-round015.md`）。round-017 的 TV 部署记录
   `docs/e2e/evidence/tv-deploy-round017.md`（2026-12-23 01:45–01:46，
   两轮 `tvconnect.sh` 均因跳板机 `weather` ssh 超时 / `tailscale` offline 未建
   隧道，**BLOCKED**、未安装）。round-018 的 TV 部署记录
   `docs/e2e/evidence/tv-deploy-round018.md`（2026-12-23 02:47–02:48，
   跳板机 `weather` 离线，**BLOCKED**、未安装，只读引用）。待唤醒跳板机 /
   电视后重跑部署流程。
   round-020 的 TV 部署记录 `docs/e2e/evidence/tv-deploy-round020.md`
   （2026-12-23 03:41，跳板机 `weather` 离线，**BLOCKED**、未安装，
   只读引用）；round-019 无 TV 部署记录。
   round-021 无 TV 部署记录；round-022 的 TV 部署记录
   `docs/e2e/evidence/tv-deploy-round022.md`（2026-12-23 04:42，
   跳板机 `weather` 离线，**BLOCKED**、未安装，只读引用）；
   电视仍为 round-011 APK。
    round-023 / round-024 无 TV 部署记录；round-025 部署由另一成员尝试
    （`docs/e2e/evidence/tv-deploy-round025.md` 可能刚生成，只读引用、
    本文未修改；文件不存在时不虚构结论）。
    round-026 部署记录 `docs/e2e/evidence/tv-deploy-round026.md`
    （2026-12-23 06:54，BLOCKED：跳板机 `weather` 离线，未安装，
    只读引用、本文未修改）。
    round-027 部署记录 `docs/e2e/evidence/tv-deploy-round027.md`
    （2026-12-23 07:19，BLOCKED：跳板机 `weather` 离线，未安装，
    只读引用、本文未修改；APK `883d64b4…` 7,874,442 B 本地核对一致）。
    round-028 部署记录 `docs/e2e/evidence/tv-deploy-round028.md`
    （2026-12-23 07:45，BLOCKED：跳板机 `weather` 离线，未安装，
    只读引用、本文未修改）。
    round-029 无 TV 部署记录；round-030 部署由另一成员尝试
    （`docs/e2e/evidence/tv-deploy-round030.md`，2026-12-23 08:26，
    **BLOCKED**：跳板机 `weather` 离线，未安装，只读引用、本文未修改）。
    电视当前为 round-011 APK。
    round-031 无 TV 部署记录；round-032 部署由另一成员尝试
    （`docs/e2e/evidence/tv-deploy-round032.md`，2026-12-23 09:12–09:13，
    **BLOCKED**：跳板机 `weather` 离线，未安装，只读引用、本文未修改）；
    电视仍为 round-011 APK。
    round-035 无 TV 部署记录；电视连通性探测
    `docs/e2e/evidence/tv-connectivity-2026-12-24.md`（2026-12-24 09:51，
    **BLOCKED**：跳板机 `weather` 离线约 9 小时、SSH 超时、零 UI 操作；
    用户指示电视不可用、全部改在 `emulator-5556` 复现，907 已在虚拟机
    复现验证，见 §1.13），只读引用、本文未修改。

> 本表为对齐阶段收口文档；后续若解锁条件满足，应逐项补实现并以新一轮 E2E 复验，
> 而非直接改写 `BACKLOG.md` / `triage.jsonl` 生成物。
