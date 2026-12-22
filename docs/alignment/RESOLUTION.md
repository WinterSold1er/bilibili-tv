# 对齐最终状态权威表（RESOLUTION）

> **权威声明（2026-12-22）**：本文是 TRI（官方对齐分诊）34 项的**最终状态权威表**。
> `BACKLOG.md` 与 `triage.jsonl` 由 `tools/alignment/build_triage.py` 幂等生成，
> 是 **2026-12-21 的初始分诊快照**，其中多项状态已过时（生成物本身不改写，
> 重跑脚本会按初始口径重新生成）；凡状态与本文冲突时，**以本文为准**。
> 本文结论只依据：当前工作树代码（文件 + 函数名，不写易漂移的精确行号）、
> `docs/alignment/INVESTIGATION-TRI-05-07.md`、`INVESTIGATION-TRI-20-33.md`、
> vectr 交接 note（#1380/#1390/#1391/#1392/#1393/#1394/#1395/#1396）、
> `docs/e2e/rounds/round-011/`（summary.json / REPORT.md / evidence/）。
> 代码基线：HEAD `96b2793`（已推送 `origin main`）；此前 `29c8bc8`
> （TRI 对齐 + round-004~010 证据）、`d395c2a`（round-010 电视部署记录）、
> `16721d0`（线路(14) 多线路 + 重 prepare 保位修复 + round-011 证据）。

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
| TRI-25 | 官方登录方式（手机/密码/康佳通行证）未核：app 现仅 TV 扫码 | 记录差异 | `LoginActivity.java`：仅 TV 扫码登录（`TvAuthStore`）；官方三模式中康佳 / 忘密无接线，app 有意保持 TV 扫码-only | `INVESTIGATION-TRI-20-33.md`（TRI-25） |
| TRI-26 | 触底翻页无预取阈值：仅 `lastVisible ==` 末位才加载（官方 prePosition 提前触发） | 已实现 | `FeedPage.shouldLoadMore` / `ChannelPage.shouldLoadMore` / `PgcPartitionPage.shouldLoadMore`：`PREFETCH_MARGIN = 2` 提前触发（官方 prePosition 口径） | round-011 单测 |
| TRI-27 | DPAD_DOWN 触底直达加载未实现：仅靠 RecyclerView 滚动监听 | 已实现 | 上述三页 `shouldLoadMoreOnDpadDown`（持焦进预取窗口 / 末位无位移时 DPAD_DOWN 直达加载），滚动监听保留 | round-011 单测 |
| TRI-28 | 官方 `back_left_side`「按【返回键】回侧边列表」提示未实现 | 不适用 | `MainActivity.decideBackAction` 四段（覆盖页 / 恢复 tab 行 / 回顶 / 退出）无侧边列表概念；app 无对应 UI | `INVESTIGATION-TRI-20-33.md`（TRI-28） |
| TRI-29 | 线路(14) 仅在设置面板行2，官方为底栏一级 tab | 已实现 | `PlayerActivity.java`：底栏 `btn_menu_line` 一级入口（直播复用 `currentLivePlayInfo.lineUrls` 不重取、VOD `selectLineFromCandidates` 全候选选址）；`LivePlayInfo.java` `lineUrls` / `lineNames` / `wrapLineIndex`；`PlayerSettingsPanel.nextLineIndex(current, size, direction)` 全 wrap；设置面板行保留、双入口同源（`line_index` 持久化） | `PlayerLiveVodLineTest`（15 项）；reviewer-11 REJECT → 整改 → reviewer-12 APPROVE；round-011 E2E |
| TRI-30 | 弹幕开关(35) 状态文案与官方 checked/unchecked 语义未核 | 已实现 | `PlayerActivity.java`：弹幕切换标签按 `danmakuEnabled` 显示当前状态；切换 toast `player_hint_danmaku_on` / `player_hint_danmaku_off` | round-011 单测 |
| TRI-31 | 播放方式 2501「自动连播」勾选态 / 持久化语义未核 | 已实现 | `PlayerSettingsPanel.java`：三态互斥单选 + `setPlayMode` 持久化键 `play_mode`；与 TRI-08 同一改造 | round-011 单测 |
| TRI-32 | PlayerActivity DPAD_UP 唤起控制条 / 收起语义未核（与官方 MENU 长按唤条对照） | 记录差异 | 可见态 UP 行为与官方一致；隐藏态唤条无官方反证，保留现有 DPAD_UP 路由 + MENU 长按（500ms）唤条 | `INVESTIGATION-TRI-20-33.md`（TRI-32） |
| TRI-33 | 直播「弹幕开关」(901) 与「更多」(46) 子面板未核：app 直播单行仅并入弹幕按钮 | 已实现 | `PlayerActivity.java`：直播形态 901 弹幕开关并入直播单行菜单（`btn_menu_danmaku`）；903 问题反馈仍阻塞（见 TRI-18），故「更多」子面板仅含已证实项 | round-011 E2E step11/13 |
| TRI-34 | 设置面板「更多」行 OK 键死行：确认无附加动作（应打开二级面板） | 已实现 | `PlayerSettingsPanel.java`：`onConfirm` 在「更多」行打开二级面板（906/908/911），BACK 返回主面板并回焦「更多」行；与 TRI-04 同一改造 | round-011 单测 / E2E step14 |

**汇总**：已实现 18 项（含 TRI-04 部分落地、TRI-33 的 901 部分）；阻塞 9 项
（TRI-05、09、10、11、12、14、15、16、18；另 TRI-04/33 中的 903/907/910 子项显式阻塞，不另计数）；
不适用 3 项（TRI-21、23、28）；记录差异 4 项（TRI-20、24、25、32）。18+9+3+4=34，无悬空项。
34 项均已给出结论，无悬空项；阻塞项的解锁条件见 §2 与 §3。

## 2. reviewer-4 额外缺口（`docs/alignment` 仅 vectr note #1380 留档）

| 缺口 | 状态 | 证据 / 原因 | 解锁条件 |
|---|---|---|---|
| 直播线路(14) | **已实现** | 官方证据与实现规格见 vectr #1380（`live_stream_v2` / `LiveLine` / `LineMenuData`）；实现见 TRI-29 行证据；reviewer-11 REJECT → 整改 → reviewer-12 APPROVE（vectr #1390/#1392） | —（已随 `16721d0` + round-011 部署电视） |
| 「关于我们 / 用户协议 / 隐私政策 / 设置列表」入口 | 阻塞 | 官方 `MainMyFragment` / `SettingsAdapter` 用 `GET /x/tv/personal_center?access_key=` 返回的 `settings` 列表；无 `access_key` 时响应无 `settings` 字段。当前模拟器登录态是 Web Cookie（`bilitv_auth`，`uname=lsCoco`），`TvAuthStore` 无 `access_key`；TV 扫码登录会写 `bilitv_tv_auth` 但未做（会改登录态测试前提）。`AboutActivity` / `LegalTextActivity` 已实现但无入口 | 需 TV `access_key` 登录态（扫码）取服务端 `settings` 并复现入口结构 |
| 「我的资产 / 权益中心」 | 阻塞 | 官方 `x/tv/user/combine?access_key=` 的 `personal_card.vip_jump_url` / `AssetInfo.jump_url` 走 H5 通用路由；app 无 WebView / H5 宿主，无 `access_key` 时字段为空。当前用自研说明弹窗 `MainActivity.showAcctNoticeDialog` 占位 | 需 TV `access_key` + H5 / WebView 承载 |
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
- **E2E**：round-011（`docs/e2e/rounds/round-011/`）18 步 exit 0，步骤
  **PASS 14 / FAIL 0 / UNVERIFIED 4**；断言 **P83 / F0 / U4**（87 条）；
  `defects.json` 为 `[]`（NEW_DEFECTS 0）。UNVERIFIED：step03（服务端气泡无
  历史 / 收藏入口）、step07 动态区「猜你想搜」（服务端 `hot_guess.list` 当前为空，
  数据态；「大家都在搜」PASS）、step15/16（官方 VIP 中心无关于 / 用户协议入口，
  `AboutActivity` / `LegalTextActivity` 无官方 UI 入径）。
  APK：7,715,142 B，sha256
  `bdc2f7eae1ed090451a9a73c0ea81885ecb9feeb91f94d93bfac0d14d3752d01`。
- **TV 部署**：round-010 APK（`945872d6…`，7,709,582 B）2026-12-22 19:19:00 部署
  TCL 电视，记录 `docs/e2e/evidence/tv-deploy-round010.md`（commit `d395c2a`）；
  round-011 APK（`bdc2f7ea…`）20:16:34 部署，记录
  `docs/e2e/evidence/tv-deploy-round011.md`（commit `96b2793`）。保位修复随
  round-011 装入电视；**用户复测确认待定**。
- 历史轮次（round-004~010）逐轮数字见 `docs/e2e/FINAL_ACCEPTANCE_REPORT_ALIGNMENT.md`
  §4 与各轮 `REPORT.md`；round-008 step17 的 2 个 NEW_DEFECT 已诊断为工具断言过时
  （`docs/e2e/rounds/round-008/DIAGNOSIS-step17.md`），round-009 step17 恢复 PASS。

## 4. 剩余阻塞项（按解锁条件归类）

1. **需 TV `access_key`（扫码登录）**：关于 / 用户协议 / 隐私政策 / 设置列表入口；
   我的资产 / 权益中心（另需 H5 / WebView 承载）。
2. **端点 / 数据未证实**：TRI-05（DSP 能力）、06、09、10、11、12、14、15、16、18。
3. **数据态（非缺陷）**：step03 气泡、step07「猜你想搜」随服务端数据变化而 UNVERIFIED。

> 本表为对齐阶段收口文档；后续若解锁条件满足，应逐项补实现并以新一轮 E2E 复验，
> 而非直接改写 `BACKLOG.md` / `triage.jsonl` 生成物。
