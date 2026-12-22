# TRI-05~15 / TRI-29 / TRI-30 / TRI-33 官方证据调查与可行性判定

> 调查范围：`docs/alignment/BACKLOG.md` 的 TRI-05、TRI-06、TRI-07、TRI-09~TRI-15、
> TRI-29、TRI-30、TRI-33。只产出调查文档，不改 `app/` 源码。
> 官方证据：`/home/csy/Downloads/tv-bili/ibili-spec/decoded/`（`assets/menu_v2_default.json`、
> `smali*/`、`res/values/`）、`/home/csy/Downloads/tv-bili/api-extra/`（`API-EXTRA.md` + `samples/`）。
> 当前代码：`app/src/main/java/com/wintersold1er/bilitv/`（工作树状态，行号以调查时为准）。
> 判定口径：`可直接实现` = 数据/端点已证实且当前栈可落地；`需补接口` = 官方端点已证实，
> 当前 `BiliClient`/`Models` 缺方法/字段；`阻塞/不可落地` = 官方行为或数据源未证实，
> 或当前播放器栈无等价能力；`需真机抓包` = 静态证据不足以定性，必须抓官方 TV 流量。
> 本文档不臆造端点/参数：未在 smali/API 资产中出现的端点一律写「未证实」。

## 0. 全局结论（先读这一节）

1. **官方播放器菜单是服务端驱动的，不是客户端硬编码。**
   `MenuV2Manager.initLocalData`（`decoded/smali/com/xiaodianshi/tv/yst/player/menu/v2/MenuV2Manager.smali:435-701`）
   先读远程配置 `yst.default_menu_from_remote_config` / `is_menu_use_api`，走 API 时调用
   `BiliApiApiService.getMenuList` = `GET /x/tv/playurl/menu?access_key=`（`decoded/smali_classes5/.../api/BiliApiApiService.smali`，
   `getMenuList` 方法），本地兜底才是 `assets/menu_v2_default.json`（同文件 `:586-592`）。
   因此 menu JSON 里的页名（`no_detail_common_v159`、`feed_ugc_ddc`、`live_view`……）是
   **服务端按内容形态下发的页**，同一 type 在不同页出现/不出现，不代表客户端按内容类型
   自行判断。当前 app 全部菜单硬编码（`PlayerActivity` 固定行1/行2 + `PlayerSettingsPanel` 5 行），
   是上述全部 TRI 的共同结构性缺口；逐项「补一个按钮」只能近似，长期应接
   `/x/tv/playurl/menu` 下发并按 type 分发（分发层见各节证据）。
2. **type 常量权威表在 `MenuV2Manager` 静态字段**
   （`decoded/smali/.../MenuV2Manager.smali:49-127`）：
   49=`EXTERNAL_TYPE_VOLUME_EQ`、47=`EXTERNAL_TYPE_LIVE_REPORT`、34=`EXTERNAL_TYPE_NEGATIVE_FEEDBACK`、
   39=`EXTERNAL_TYPE_UNITE_DDC`、42=`EXTERNAL_TYPE_RELATED_LIVE`、53=`EXTERNAL_TYPE_LINK_AD`、
   54=`EXTERNAL_TYPE_BLOCK_SCREEN_LISTEN`、33=`EXTERNAL_USE_PHONE_WATCH`（注意：33 在该表被命名为
   「用手机看」，见 §TRI-13）、15=`EXTERNAL_TYPE_RELATED_PLAYMODE`（命名亦不直观，见 §TRI-14）、
   59=`EXTERNAL_TYPE_CHARGE_BUY`、14=`EXTERNAL_TYPE_LINE`、46=`EXTERNAL_TYPE_MORE_SETTING`、9=`EXTERNAL_TYPE_MORE`。
   菜单名（音量均衡/举报/不感兴趣……）全部来自 JSON 下发，smali 中无中文硬编码（已全仓
   `rg` 中文名 0 命中），不要按中文名在 smali 里搜。
3. **`api-extra/` 对本批 TRI 全部无覆盖。** `API-EXTRA.md` 仅覆盖弹幕（§1）、评论（§2）、
   直播房间/播放地址/WS（§3）、PGC（§4），`samples/` 同范围。没有 feedback、live/feedback、
   playurl/menu、shop/goods、charge/cashier、playurl 响应字段（intro/ed、multiView、ddc 等）
   的任何文档或样本。以下结论全部来自 decoded smali + menu JSON；凡需样本验证的均标
   `需真机抓包`。
4. **当前代码基线缺口（已核）**：`BiliClient` 无 `feedback*` / `liveFeedback*` / `getMenuList`
   方法（grep 0 命中）；`Models.ViewData`（`Models.java:120-127`）只有
   `bvid/title/desc/pic/owner/cid/duration/pages`，无原片、直播间、商品、多视角字段；
   `PlayerSettingsPanel` 5 行（`MAIN_ROWS`）无音量均衡行、「更多」OK 死行（`onConfirm` 仅
   `selectedRow==1` 有动作，`adjust case 4` 注释「OK 亦无附加动作」）；`PlayerActivity` 行1 仅 5 项
   且注释自认 34 缺失（`:8392-8480` 的 `wireMenuControls` 注释）。
   `access_key` 基础设施已有（`BiliClient.java:431-530` 的 `redactAccessKey`/`tvRecommendUrl`
   等 TV 接口已在用），补 TV 端点时可复用，不需另建凭据体系。

---

## TRI-05 音量均衡（49）— 阻塞：当前 ExoPlayer 栈无等价 DSP（需架构决策/真机验证）

- **结论：阻塞/不可落地（等价效果）。** 三档 UI + 持久化可做，但官方的真实效果是
  IJK 原生 loudnorm 音频滤波，ExoPlayer 栈无此能力；做成「只存档不生效」的假按钮违反
  「不做假按钮」原则（BACKLOG TRI-05 备注同），应暂缓或先验证 ExoPlayer 替代方案。
- **官方证据**：
  - 出现位置：`menu_v2_default.json` 中 49 仅出现在 `feed_ad_ogv`、`feed_ad_ugc`、
    `no_detail_common_v159*`、`detail_common_v159*`、`no_detail_common_ad_v177` 的独立 tab 行，
    button 组恒为 `492 影音模式 / 491 标准模式 / 490 关闭`（顺序固定，见调查脚本 dump）。
    另注意：`9 更多` button 组里还有一个 `910 音量均衡`（几乎所有页），**910 与 49 是两个
    入口**，BACKLOG 未区分——910 的点击在 `MoreMenuData$b`（`decoded/smali_classes6/.../menudata/MoreMenuData$b.smali:3005-3020`）
    仅见 `isSelected` 翻转 + `setDotVisibility`，其实际音量模式应用路径未在静态证据中完整追到
    `setAudioFilterMode`，单列为待核子项（见 §TRI-04 相关说明，不在本批范围）。
  - 点击映射：`VolueEQMenuData$a.O()`（`decoded/smali_classes6/.../menudata/VolueEQMenuData$a.smali:656-780`）：
    `"492"→mode 2`、`"491"→mode 1`、其余（`"490"`）→`mode 0`，调用
    `IPlayerCoreService.getAudioFilterMode()` / `setAudioFilterMode(I)`；持久化由
    `TvUtils.getAudioFilterMode/setAudioFilterMode`（`decoded/smali/.../support/TvUtils.smali:5004-5035, 8596-8625`）
    写 SharedPreferences 键 `enable_audio_filter`（默认 -1/回退 1）。切档只存模式 + 埋点
    `ott-platform.play-control.set-voice.choose.click`（含 avid/cid/seasonid/epid/up_mid/voice_id），
    无任何网络请求。
  - 真实 DSP：`biliplayerimpl/core/b.smali:3053-3070` `setAudioFilterMode` 校验 `0<=mode<3` 后
    透传给 `IjkMediaPlayAdapter.getAudioFilterParams(I)`（`decoded/smali_classes7/.../coreV2/adapter/ijk/IjkMediaPlayAdapter.smali:162-560`），
    按 mode 配置 `IjkAudioFilterParams` 的 `setEnableLoudnorm` / `setLoudnormFastDynamic` /
    `setTargetI/setTargetTP/setTargetOffset` 等（ffmpeg loudnorm 参数），最终
    `IjkMediaPlayer.setAudioFilters(...)`（同文件 `:2183-2199`）。即官方是**原生 loudnorm**，
    不是 Android `AudioEffect`（全仓 `LoudnessEnhancer|Equalizer|Visualizer` 0 命中）。
- **当前代码能否落地**：`PlayerActivity` 用 ExoPlayer（`player` 字段，见 `handleVodEndedByPlayMode`
  等）。ExoPlayer 无 loudnorm；`android.media.effect.LoudnessEnhancer` 需 `AudioSessionId`
  （ExoPlayer 的 `DefaultAudioSink` 不暴露），且效果与 loudnorm 不等价；`DynamicAudioSink` /
  自定义 `AudioSink` 做 RMS 归一化是另一套非官方算法。**没有等价实现路径被证实。**
- **建议实现步骤（若 Lead 决定做近似版）**：先在真机验证 ExoPlayer `AudioAttributes` +
  系统音量均衡器是否已有（`LoudnessEnhancer` 需 session id，ExoPlayer 3.x 的
  `DefaultAudioSink` 在部分版本可经 `getAudioSessionId()` 拿到——本仓库未核实，须先写探针）；
  若无 session id，登记能力缺口并**不加入口**；若有，只做「开启 LoudnessEnhancer（gain 0dB）」
  近似并在文档注明不等价。不要先做三档互斥 UI 再补效果。
- **风险**：假按钮（UI 可切、声音不变）是最差结果；loudnorm 参数（targetI 等）来自 IJK
  原生库默认值，未在 smali 中完整提取（`getAudioFilterParams` 内含远程配置分支），照抄
  491/492 差异也无法保证。

## TRI-06 举报（47）— 需补接口：官方端点已证实（直播反馈两步）

- **结论：需补接口。** 47 只在直播页出现（`no_feed_live` 行4、`common_live` 行3、
  `common_live_v2`/`common_live_v2_square` 行4，均为独立 tab 行）。官方是「先拉原因列表 →
  选原因 → 提交」的直播反馈面板，不是单次 POST。当前 `BiliClient` 无对应方法。
- **官方证据**：
  - `BiliApiApiService.liveFeedbackList` = `GET /x/tv/live/feedback/list`
    （`decoded/smali_classes5/.../api/BiliApiApiService.smali:3528` 附近），Query：
    `access_key`、`room_id`(J)、`up_mid`；返回 `GeneralResponse<LiveFeedBackRes>`
    （`title/subTitle/contents`，见 `decoded/smali/.../api/play/LiveFeedBackRes.smali:12-38`）。
  - `BiliApiApiService.liveFeedback` = `POST /x/tv/live/feedback/add`（同文件 `:3484` 附近），
    FormUrlEncoded：`access_key`、`room_id`(J)、`up_mid`、`reason`（字符串）。
  - 调用方 `LiveFeedbackService`（`decoded/smali_classes6/.../video/service/LiveFeedbackService.smali`）：
    `W()` 拉列表（`:1371` 调用 `liveFeedbackList`），`F(String)` 提交（`:327` 调用 `liveFeedback`），
    `onItemClick` 选原因后提交；数据取自 `TvPlayableParams` 的 `roomId`/`up_mid`。
- **当前代码能否落地**：`PlayerActivity` 已有 `roomId`（`:881`、`:1494-1499` 从 Intent 取）、
  `LiveRoomInfo` 有 `uid`（`:11`）可作 `up_mid`，`access_key` 基础设施已有。缺：
  `BiliClient` 的 `liveFeedbackList` / `liveFeedback` 方法 + `Models.LiveFeedback` 解析 +
  举报面板 UI（原因列表 + BACK 返回）。**可落地，前置仅为补这三件。**
- **建议实现步骤**：1) `BiliClient` 加两方法（GET 列表 / POST form 提交，沿用现有
  `getRaw`/`postForm` 风格，`access_key` 脱敏复用 `redactAccessKey`）；
  2) `Models` 加 `LiveFeedbackList`（title/subTitle/contents[]）；
  3) 仅 `isLive && roomId>0` 时显示入口；面板打开先拉列表，空/失败给错误态不弹假原因；
  4) 提交成功提示、BACK 回播放器。单测：参数构造（room_id/up_mid/reason）、列表解析、
  未登录/无 access_key 时不发请求。
- **风险**：`reason` 的取值口径未证实（`contents[]` 的 id 还是文本？`LiveFeedbackService.F`
  内部如何拼 `reason` 未逐行核）；`up_mid` 在 `TvPlayableParams` 里取法未核——实现时须先读
  `LiveFeedbackService.O()`（`:476`）确认字段来源。提交后官方是否关闭面板/提示文案未证实，
  需真机对一次。

## TRI-07 「不感兴趣」（34）— 需补接口：官方是反馈面板，不是 dislike 一键接口

- **结论：需补接口。** BACKLOG 建议的「核 `/x/feed/dislike`」方向错误：官方 34 点击打开
  **反馈原因面板**（先拉列表、选原因、再提交），且 34 在不同页名不同（见下）。当前
  `BiliClient` 只有只读 `interactState`（`dislike` 布尔，`BiliClient.java:1952,1972`），无写端点。
- **官方证据**：
  - 出现位置与命名：`feed_ogv/feed_ugc/detail_common/no_detail_common*` 行1 `34 不感兴趣`；
    `ugc_view/pgc_view` 行0 `34 反馈`（同 type、不同名，服务端下发）；`feed_ugc_ddc` 的
    `9 更多` button 组末项 `34 不感兴趣`；`feed_ugc_live` 的 `9 更多` button 组末项亦为 34。
    即 34 不是行1 专属，出现在更多子菜单时语义相同。
  - `BiliApiApiService.feedbackList` = `GET /x/tv/feed/feedback/list`（同文件 `:1191` 附近），
    Query：`access_key`、`aid`、`sid`(seasonid)、`epid`、`business`；返回 `GeneralResponse<FeedBackRes>`
    （`list`/`teenEntry`/`kidBlacklistEntry`，见 `decoded/smali/.../api/play/FeedBackRes.smali:12-38`；
    `FeedBack`：`id/content[]/subTitle/type`，`Content`：`id`）。
  - `BiliApiApiService.feedback` = `POST /x/tv/feed/feedback/add`（同文件 `:1100`），FormUrlEncoded
    字段：`aid`、`cid`、`sid`、`epid`、`ep_type`、`upid`、`access_key`、`type_id`、`content`、
    `scene`、`from_spmid`、`spmid`、`is_ad`。
  - 调用方 `NegativeFeedbackService`（`decoded/smali_classes6/.../video/service/NegativeFeedbackService.smali`）：
    `b0()` 组装上述参数调用 `feedback`（`:3108-3300`，含 `j0()/f0()/m0()/g0()` 派生 scene/is_ad/
    is_serial_page/collection_id）；`onItemClick`（`:3961`）选原因后提交。面板还含青少年模式
    分支（`Y()`、埋点 `ott-platform.play-control.feedback.youth_type.*`）——本批不复刻青少年模式。
- **当前代码能否落地**：缺 `BiliClient.feedbackList/feedback`、`Models.Feedback*`、反馈面板 UI。
  参数来源：UGC 需 `aid/cid/upid`（`PlayerActivity` 已有 aid/cid，upid 取 `ViewData.owner.mid`）；
  PGC 需 `sid/epid/ep_type`（`PgcSeasonDetail` 有 season/ep id，`ep_type` 口径未证实）。
  `scene`/`is_ad`/`business` 的取值规则在 `NegativeFeedbackService` 的 `f0/m0/g0/j0` 中，
  **实现前必须逐行核**，不能猜。
- **建议实现步骤**：1) 先核 `NegativeFeedbackService` 的 `f0/m0/g0/j0` 与 `i0()`（`:1330-1738`，
  含 `scene`、`is_ad`、`is_serial_page`、`collection_id` 拼装）定参数口径；
  2) `BiliClient` 加 `feedbackList(accessKey, aid, sid, epid, business)` 与
  `feedback(...)`（form，字段同上）；
  3) 行1 在点赞与收藏之间插入「不感兴趣」，仅当列表拉取成功才可提交；提交后关面板提示。
- **风险**：参数口径未完全提取（`scene` 等）；PGC 与 UGC 两条路径字段不同，PGC 路径
  `ep_type` 未证实；青少年模式分支不做时须确保普通路径不误入。

## TRI-09 「视频同款」（53）— 阻塞：点击行为与数据源未证实

- **结论：阻塞/需真机抓包。** 53 仅出现在 `detail_common_v159*` 行0 line=2、
  `feed_ad_ugc` 行0、`no_detail_common_ad_v177` 行0（服务端下发）。静态证据只追到
  「曝光埋点」，追不到打开什么页面、数据从哪来。
- **官方证据**：
  - `MenuV2Manager`：53=`EXTERNAL_TYPE_LINK_AD`（`:65`）——命名指向「广告/蓝链」，
    不是普通商品列表。
  - `PlayerControlWidget.L2()`（`decoded/smali_classes6/.../unite/decoupling/PlayerControlWidget.smali:1373, 1843-1930`）
    的 `"53"` 分支仅组装 `{avid, button_name}` 上报
    `ott-platform.play-control.advertisement.bluelink.show`，随后进入通用后续流程（未追到
    Intent/URL 打开）；`ChildModePlayerControlWidget` 的 `"53"` 分支同构（仅埋点）。
  - `BiliApiApiService` 中唯一商品相关端点是 `getProductQR` = `GET /x/tv/shop/goods/link`
    （`room_id`、`goods_id`、`source`、`h5_url`，`:getProductQR`）——这是**直播间商品**
    的二维码链接，与 UGC 详情页 53 无字段对应（无 room_id/goods_id 来源）。
    `BiliVideoDetail`（`decoded/smali/.../api/video/BiliVideoDetail.smali:64-264`）无商品字段；
    `GetWorkInfo$Response`（chronos）有 `commercial` Map（`.../receive/GetWorkInfo$Response.smali:50`），
    但其填充来源（服务端还是本地）未证实。
- **当前代码能否落地**：不能。无数据源字段、无打开目标、无端点对应。
- **建议实现步骤**：真机抓官方 TV 点 53 的流量：确认是否请求 `/x/tv/shop/goods/link` 或
  其它端点、是否打开 H5/二维码浮层；抓到后先补 `Models` 字段再定 UI。未抓到前**不加入口**。
- **风险**：53 可能是广告位（`LINK_AD`），对非广告内容不应显示；服务端下发时才出现，
  硬编码入口会误显。

## TRI-10 「去看原片」（39）— 阻塞：原片字段来源未证实

- **结论：阻塞/需真机抓包。** 39 只出现在 `feed_ugc_ddc`（行0 首项）与
  `no_detail_common_v159*`/`no_detail_common_ad_v177` 行0 line=2。点击应跳原视频，
  但「原片 bvid/aid」在已核的模型里不存在。
- **官方证据**：
  - `MenuV2Manager`：39=`EXTERNAL_TYPE_UNITE_DDC`（`:109`）；`getStatParam`（`:1465-1595`）
    中 39 的埋点为 `ott-platform.play-control.view-more.al.click`（与 39 的 ddc 语义吻合：
    ddc = 转投稿/搬运的原片跳转）。
  - `BiliVideoDetail` 全部字段（见 §TRI-09）无 `ddc`/`origin`/`original` 字段；
    `TvPlayableParams` 无 `getDdc*` 方法（grep 0 命中）；`BiliApiApiService` 无 ddc 相关端点。
    推测原片信息随服务端菜单下发（`/x/tv/playurl/menu` 返回的页/菜单项携带跳转参数），
    但 `getMenuList` 的返回模型未在 smali 中完整提取，**未证实**。
- **当前代码能否落地**：不能。`Models.ViewData` 无原片字段，`PlayerActivity` 无跳转目标。
- **建议实现步骤**：真机抓 `/x/tv/playurl/menu` 响应，确认 39 菜单项是否带原片
  `aid/bvid` 参数；同时抓点 39 的跳转（是否新开播放器实例）。确认后：`Models` 加原片字段、
  仅字段非空时显示入口、点击复用现有 `openVideoByBvid` 路径。
- **风险**：若原片信息只在服务端菜单响应里，硬编码入口必然无数据；DDC 内容范围
  （仅转载？）未证实。

## TRI-11 「正在直播」（42）— 阻塞：UP 主开播状态数据源未证实

- **结论：阻塞/需真机抓包。** 42 只在 `feed_ugc_live` 行0、`no_detail_common_v159*` 行0 line=2、
  `no_detail_common_ad_v177` 行0（服务端下发，且带黑板远程配置图标
  `activity.hdslb.com/blackboard/static/...` JSON URL）。点击应跳 UP 主直播间，
  但「UP 主当前是否开播 + room_id」无已证实的 REST 数据源。
- **官方证据**：
  - `MenuV2Manager`：42=`EXTERNAL_TYPE_RELATED_LIVE`（`:91`）。
  - 唯一相关内部接口是 chronos RPC `GetLiveRoomInfo$Response`（`.../receive/GetLiveRoomInfo$Response.smali:15-24`）
    只有 `isLiveRoom` + `roomID` 两个字段，调用方未在静态证据中追到（chronos 为官方
    内部 RPC 框架，本仓库无法复刻）；`BiliApiApiService` 无「按 up_mid 查直播间」端点
    （`liveDetail` 是按 `room_id` 查详情，方向相反）。
  - `RelatedLiveMenuData`（`decoded/smali_classes6/.../menudata/RelatedLiveMenuData.smali:124-290`）
    从 `PlayerDataSource.getAvailableVideoItemList()` 取当前队列条目建列表（标注「直播」），
    是另一套「队列内直播条目」语义，不等于 UP 主开播跳转——不要误用它实现 42。
- **当前代码能否落地**：不能。`BiliClient` 无按 up_mid 查直播间方法；`LiveRoomInfo` 只能
  按已知 `room_id` 拉详情。
- **建议实现步骤**：真机抓官方点 42 前后流量：确认查直播间状态的端点（可能是
  `/x/space/wbi/...` 之外的 TV 端点或 playurl 响应内嵌字段）；确认后补 `BiliClient` 方法 +
  门控（仅 `isLiveRoom` 时显示，复用现有直播间打开路径）。
- **风险**：开播状态有时效性，缓存策略未证实；图标是远程黑板配置，硬编码文案/图标会偏离。

## TRI-12 「听视频」（54）— 阻塞：仅儿童模式页，不属于普通播放器菜单

- **结论：阻塞（范围外）。** BACKLOG 的「carousel 页」定位错误：54 只出现在
  `child_view` 行0（`收藏 / 不感兴趣 / 清晰度 / 听视频`，单行四项）。官方点击行为
  （是否屏蔽画面、是否仅音频）在静态证据中未证实，且该页是儿童模式专用菜单。
- **官方证据**：
  - `MenuV2Manager`：54=`EXTERNAL_TYPE_BLOCK_SCREEN_LISTEN`（`:49`）——命名「屏蔽画面听」，
    语义与 BACKLOG 猜测一致，但 smali 中无画面屏蔽实现可追（`UniteMenuAdapter:5258` 的
    `"54"` 分支只是绑定时的 `B0()` 占位处理）。
  - `child_view` 页在 `MenuV2Manager` 中为 `CHILD_MODE_PAGE`（`:44`），菜单由儿童模式
    控制器（`ChildModePlayerControlWidget`）处理，其 `"53"` 分支仅埋点（见 §TRI-09），
    未见 54 的画面/音频切换代码。
- **当前代码能否落地**：不能（且不应在普通菜单加）。本仓库无儿童模式播放器形态；
  「画面隐藏 + 音频继续」若做，必须先定儿童模式范围。
- **建议实现步骤**：Lead 先定儿童模式是否在对齐范围；若在，另行取证 `child_view` 的
  54 点击链（画面 View 隐藏 + 音频 session 保持），不要在本批顺手加普通菜单入口。
- **风险**：在普通菜单误加 54 会与官方页分布不符（官方普通页从不出现 54）。

## TRI-13 「播放列表」（33）— 可直接实现（以现有分集/队列数据为源，需门控）

- **结论：可直接实现（局部）。** 33 只出现在 `carousel` 行0（`收藏 / 设置 / 选集 / 选集 /
  播放列表 / 清晰度`）。官方打开的是当前可播列表浮层，数据来自播放器已加载的
  `PlayerMenuItem` 列表（封面/标题），与当前 app 的分集数据同源。
- **官方证据**：
  - `MenuV2Manager`：33=`EXTERNAL_USE_PHONE_WATCH`（`:131`）——命名与「播放列表」不符，
    可能是常量命名滞后；以 menu JSON 的 `33 播放列表` 为准。
  - `PlayerListItemHolder`（`decoded/smali_classes6/.../menuadapter/PlayerListItemHolder.smali:108-295`）
    消费 `PlayerMenuItem`（`epItem`：cover/title），渲染列表项并设置 `setTag` 供点击切换。
  - `RelatedLiveMenuData.m()`（`:154-166`）从 `PlayerDataSource.getAvailableVideoItemList()`
    取队列——说明官方「播放列表」数据源是播放器队列，而非额外网络请求。
- **当前代码能否落地**：PGC 路径已有 `PgcSeasonDetail.episodes`（`Models.java:329` 附近，
  含 `id=ep_id/aid/cid/cover`）；UGC 分 P 有 `ViewData.pages`（`cid/part`）。缺一个
  「当前队列」抽象：`PlayerActivity` 切换集时已有 `onMenuNext`/`switchTo*` 路径，
  浮层选中项即可复用。**非 PGC/非分 P 的「推荐队列」数据源未证实**——若无队列数据，
  入口应隐藏（门控：可播项数 ≥2）。
- **建议实现步骤**：1) 抽 `currentPlayableQueue()`（PGC→episodes，UGC→pages，单集→null）；
  2) 加播放列表浮层（封面+标题+当前项高亮，复用现有选集浮层样式）；
  3) 选中项走现有切集路径；4) 单测：队列 <2 时入口隐藏、当前项定位正确。
- **风险**：`carousel` 页的触发条件（何种内容进入 carousel）未证实；若官方 carousel
  仅用于特定形态，硬编码显示会误显——先按「队列 ≥2」门控，再真机对照。

## TRI-14 「多视角切换」（15）— 阻塞：仅直播多视角，数据与端点未证实

- **结论：阻塞/需真机抓包。** BACKLOG 的「carousel 页 L1（PGC 多视角内容）」定位错误：
  15 只出现在 `live_view` 行4（独立 tab 行：`设置 / 清晰度 / 推荐功能 / 线路 / 多视角切换 / 更多`）。
  即多视角是**直播**功能，不是 PGC。
- **官方证据**：
  - `MenuV2Manager`：15=`EXTERNAL_TYPE_RELATED_PLAYMODE`（`:87`）——命名亦不直观，
    以 JSON `15 多视角切换` 为准。
  - 唯一内部接口 `SwitchMultiView$Request`（`.../receive/SwitchMultiView$Request.smali:16-64`）
    只有 `clickType` + `epId` 两个字段；调用方未追到（chronos RPC，无法复刻）。
    `BiliApiApiService` 无多视角端点；`getVideoDetails`/`/x/tv/ugc/view` 响应模型
    `BiliVideoDetail` 无多视角字段；直播 `liveDetail`（`/x/tv/live/view`）返回的
    `NormalLiveDetail` 未核（`decoded/smali/.../api/eg/`），**多视角数据源未证实**。
- **当前代码能否落地**：不能。`BiliClient` 无多视角数据，`LiveRoomInfo` 无视角列表。
- **建议实现步骤**：真机抓多视角直播间的播放地址/房间详情流量，确认视角列表字段
  （如 `multi_view`/`camera` 等）与切换参数（是否重拉 playurl 带视角 id）；
  确认后补 `Models` 字段 + 直播菜单入口（仅视角数 ≥2 时显示）。
- **风险**：多视角可能依赖直播 CDN 的特殊参数，ExoPlayer 侧重拉流的成本未评估。

## TRI-15 「为TA充电」（59）— 阻塞：支付链路未证实

- **结论：阻塞。** 59 只出现在 `no_detail_common_v159_ugc` / `detail_common_v159_ugc`
  行0 line=2（UGC 详情页）。官方形态（面板/支付）与支付通道未证实，BACKLOG 的
  「不做假入口」结论维持。
- **官方证据**：
  - `MenuV2Manager`：59=`EXTERNAL_TYPE_CHARGE_BUY`（`:51`）——「充电购买」。
  - `BiliApiApiService` 中支付相关端点：`getCashierDesk`（`/x/tv/background/cashier_desk`，参数含
    `season_id/ep_id/entry/source`）、`getPayWindow`（`x/tv/pay/window`，`entry/benefit_pack_id`）、
    `getProductQR`（`/x/tv/shop/goods/link`）。三者均未追到与 59 的调用关系
    （`UniteMenuAdapter:4517,6593,8769` 的 `"59"` 分支只是图标/选中态绑定，`O0()` 只是
    56/57/59 的样式分组判断）；`BiliVideoDetail` 无充电状态/档位字段。
- **当前代码能否落地**：不能。无充电面板、无支付通道对接。
- **建议实现步骤**：真机抓点 59 的流量，确认打开形态（收银台浮层？二维码？）与
  `entry` 取值；未确认前不加入口。充电涉及真实资金，禁止用假面板占位。
- **风险**：支付链路涉及账号/资金安全，误实现成本高；服务端下发时才出现，硬编码必误显。

## TRI-29 线路（14）— 可直接实现：官方为一级 tab，复用现有线路逻辑

- **结论：可直接实现。** 14 在几乎所有页都是 `tab` 级（不是 `button` 子项）：
  `no_detail_common_v159*` 行6 独立 tab 行、`detail_common_v159*` 行6、
  `common_live_v2` 行3 独立 tab 行、`common_live_v2_square` 行3、`feed_live` 行0 tab[1]、
  `common_live` 行0 tab[1]、`projection` 行5、`live_view` 行3。BACKLOG「行0/行尾一级 tab」
  的表述不完整——**准确表述：14 恒为一级 tab（常为独立一行），不在任何子面板里**。
- **官方证据**：
  - `LineMenuData$a`（`decoded/smali_classes6/.../menudata/LineMenuData$a.smali`）：
    主线路/备用线路（`主线路`/`备用线路`），点击经
    `ResolveMediaResourceParams.setLineIndex(I)`（`:727`）重解析媒体资源，
    直播走 `switchLiveLine`（`:808-849`，日志 `switchLiveLine success!`）；
    无独立网络端点，线路切换 = 本地重取播放地址。
  - `MenuV2Manager`：14=`EXTERNAL_TYPE_LINE`（`:63`）；`e()` 过滤集合（`:732-864`）中
    14 属「内部处理」类型（1/10/37/7/8/14/40/41/35/29）。
- **当前代码能否落地**：`PlayerSettingsPanel` 已有线路二值切换（`adjust case 2`，
  `line=(line+direction+2)%2` + `setLineIndex` 持久化），`PlayerActivity` 已接
  `onLineChanged`。缺的只是底栏行2 的一级入口按钮（BACKLOG 已核：行2 无线路按钮）。
- **建议实现步骤**：底栏行2 增「线路」按钮，点击复用 `PlayerSettingsPanel` 的
  `setLineIndex` + `onLineChanged` 路径（双入口同源）；单测：底栏切换与设置面板行值一致。
  直播形态是否也显示：官方 `live_view/common_live_v2` 均有 14，按 `isLive` 同样显示，
  点击走现有直播切线路径（若直播切线未接，单列直播切线任务，不阻塞 VOD 入口）。
- **风险**：低。仅需确认 `onLineChanged` 在直播下是否已重解析（若未接，直播侧单列）。

## TRI-30 弹幕开关（35）— 需真机确认直播页语义；VOD 页可按现行逻辑对齐 toast

- **结论：部分可定。** 35 的标签是「当前状态」而非「点击后状态」——以 v159/projection
  页为准；但 `projection_live` / `common_live_v2` 的 `name_checked/name_unchecked` 与之
  **相反**，直播页语义未定。toast 文案已定：`checked_toast=弹幕已开` /
  `unchecked_toast=弹幕已关`（全页一致），当前 app 的 `弹幕 开/关` 应改为 `弹幕已开/弹幕已关`。
- **官方证据**（`menu_v2_default.json` 行0 tab[0]，`type:35`）：
  - `no_detail_common_v159` / `detail_common_v159*`：`name_checked=开启`、`name_unchecked=关闭`；
    `projection`：同上（`name_checked=开启`）。
  - `projection_live` / `common_live_v2` / `common_live_v2_square`：**反转**——
    `name_checked=关闭`、`name_unchecked=开启`（初始 `name` 亦为 `关闭`）。
  - 全部页：`checked_toast=弹幕已开`、`unchecked_toast=弹幕已关`、`line=1`。
  - `MoreMenuData$b`（`:2918-2970`）的 901 切换：`setSelected` 翻转后按选中态写
    `弹幕已关` / `弹幕已开` 文本——即 901 的标签也是「切换后状态」，与 toast 同口径。
  - 当前代码：`PlayerActivity.updateMenuDanmakuLabel()`（`:7207-7215`）按 `danmakuEnabled`
    显示 `开启/关闭`（`player_menu_dm_state_on/off`）；切换提示 `showHint` 用
    `player_hint_danmaku_on/off` = `弹幕 开/弹幕 关`（`res/values/player_strings.xml:8-9`）。
- **判定**：VOD 页现行标签逻辑（on→开启、off→关闭）与 v159 语义一致，**无需改标签**，
  只改 toast 为 `弹幕已开/弹幕已关`；直播页（common_live_v2 族）若按官方 `name_checked=关闭`
  理解，则标签语义是「点击后的目标状态」，与 VOD 相反——但这也可能是 JSON 下发时
  checked 态的定义差异，**静态证据不足以定性，必须真机对照直播页点 35 前后标签**。
- **建议实现步骤**：1) toast 文案对齐 `弹幕已开/弹幕已关`（901 切换同文案）；
  2) 真机验证直播页 35 标签（开→显示何者）；3) 若直播页确为目标态语义，直播侧
  `updateMenuDanmakuLabel` 反向映射，VOD 保持现行。
- **风险**：低。改错直播标签语义只影响文案，不影响开关功能。

## TRI-33 直播「弹幕开关」（901）与「更多」（46）— 层级已定：901 既有一级 tab 也有子项

- **结论：需补实现（层级不再是 needs_verify）。** 901 在不同直播页层级不同：
  `no_feed_live` 行3 为**一级 tab**（独立行）；`feed_live` 行2 的 `9 更多` button 组首项、
  `common_live` 行2 的 `46 更多` button 组首项为**子项**；`common_live_v2` 的 `46 更多`
  是行0 tab（`button` 组未在该页 dump 中展开，但 `46` 与 `9` 同为「更多」类入口，
  其子项应与 `common_live` 一致：901/903——**此推断待真机确认子组内容**）。
- **官方证据**（`menu_v2_default.json`）：
  - `no_feed_live`：行0 `8 清晰度 / 46 更多`、行1 `52 弹幕设置`、行2 `14 线路`、
    行3 `901 弹幕开关`（tab）、行4 `47 举报`（tab）——901 一级。
  - `feed_live`：行0 `8 清晰度 / 14 线路 / 29 设置`、行1 `8 清晰度`、
    行2 `9 更多` → button `901 弹幕开关 / 903 问题反馈`。
  - `common_live`：行0 `8 清晰度 / 14 线路 / 46 更多`、行2 `46 更多` → button
    `901 弹幕开关 / 903 问题反馈`、行3 `47 举报`。
  - `common_live_v2`：行0 `35 弹幕 / 40 开播提醒 / 41 直播广场 / 8 清晰度 / 51 用手机看 / 46 更多`、
    行2 `52 弹幕设置`、行3 `14 线路`、行4 `47 举报`。
  - `MenuV2Manager`：46=`EXTERNAL_TYPE_MORE_SETTING`（`:79`），9=`EXTERNAL_TYPE_MORE`（`:69`）；
    901 在 `MoreMenuData$b`（`:2918-2970`）为选中态翻转的本地弹幕开关（无网络）。
- **当前代码**：直播形态 `btnMenuDanmaku` 并入行2 单行菜单（`PlayerActivity:556-562` 注释），
  无「更多」入口、无 903。901 的开关功能本身已存在（`toggleDanmaku`），缺的是层级入口。
- **建议实现步骤**：1) 直播单行增「更多」入口，打开子面板 `901 弹幕开关 / 903 问题反馈`
  （901 复用现有弹幕开关，903 依赖反馈端点——与 §TRI-06 的 liveFeedback 同族，
  903 的端点未单独证实，子面板先做 901，903 登记阻塞）；
  2) `no_feed_live` 形态（无清晰度/设置行）下 901 可直接一级显示——本 app 直播形态
  统一单行时，`更多→901` 已覆盖功能，是否再加一级 901 按钮由 Lead 按页形态定；
  3) 单测：直播更多子面板行序 901 在前、901 切换即时生效。
- **风险**：`common_live_v2` 的 46 子组内容未在 JSON dump 中展开（行0 tab 后无 button），
  按 `common_live` 推断 901/903 需真机确认；903 端点未证实。

---

## 优先级建议（供 Lead 下一轮派发）

| 优先级 | 项 | 结论 | 前置条件 |
|---|---|---|---|
| P1 | TRI-29 线路（14） | 可直接实现 | 无（复用 `PlayerSettingsPanel.setLineIndex`）；直播切线重解析需顺带核 |
| P1 | TRI-13 播放列表（33） | 可直接实现（局部） | 抽 `currentPlayableQueue()`；队列 <2 隐藏 |
| P1 | TRI-30 弹幕 toast | 可直接实现（文案） | 改 `弹幕 开/关` → `弹幕已开/弹幕已关`；直播标签语义真机确认后单列 |
| P2 | TRI-07 不感兴趣（34） | 需补接口 | 先逐行核 `NegativeFeedbackService.f0/m0/g0/j0` 参数口径；补 `feedbackList`/`feedback` + 面板 |
| P2 | TRI-06 举报（47） | 需补接口 | 核 `LiveFeedbackService.O()` 的 `up_mid` 来源与 `reason` 拼法；补 `liveFeedbackList`/`liveFeedback` + 面板 |
| P2 | TRI-33 直播更多（901/903） | 需补实现 | 901 复用现有开关；903 端点未证实，先只做 901 |
| P3 | TRI-05 音量均衡（49） | 阻塞 | 先探 ExoPlayer `AudioSessionId` 可用性；无等价方案则不加入口 |
| P3 | TRI-10 去看原片（39） | 阻塞 | 真机抓 `/x/tv/playurl/menu` 确认原片字段 |
| P3 | TRI-11 正在直播（42） | 阻塞 | 真机抓 UP 主开播状态端点 |
| P3 | TRI-14 多视角（15） | 阻塞 | 真机抓多视角直播间详情/播放地址字段 |
| P3 | TRI-09 视频同款（53） | 阻塞 | 真机抓点 53 流量，确认打开目标与端点 |
| P4 | TRI-15 为TA充电（59） | 阻塞 | 真机抓支付形态；涉及资金，不做假面板 |
| P4 | TRI-12 听视频（54） | 阻塞（范围外） | Lead 定儿童模式是否在对齐范围 |

**共同前置（建议单列任务）**：接 `GET /x/tv/playurl/menu` 服务端菜单下发并按 type 分发
（`MenuV2Manager.initLocalData` 的 remote-config / use-api 双路径），否则上述逐项补丁
会与官方页分布持续漂移。`api-extra/` 需补 feedback/live-feedback/playurl-menu 的
接口文档与样本（当前 0 覆盖）。

## 附：调查方法与未证实清单

- 方法：`vectr_search`/`vectr_recall` 先查本仓库（BACKLOG、PlayerActivity/BiliClient 现状），
  再对外部 decoded 资产用 `rg`/Python 直读 `menu_v2_default.json` 全量 dump、
  `MenuV2Manager` 常量表、`BiliApiApiService` 全部端点提取、`VolueEQMenuData` /
  `NegativeFeedbackService` / `LiveFeedbackService` / `LineMenuData` / `MoreMenuData` /
  `PlayerListItemHolder` / `IjkMediaPlayAdapter` 逐个追踪。smali 中文名 0 命中，
  全部按 type 字符串/常量追踪。
- 未证实（不臆造）：910 的音量模式应用路径；53 的打开目标与端点；39 的原片字段；
  42 的开播状态端点；15 的多视角数据源；59 的支付形态；54 的画面屏蔽实现；
  `common_live_v2` 的 46 子组内容；903 的提交端点；34 的 `scene/is_ad/business/ep_type`
  取值；47 的 `reason` 拼法；49 的 loudnorm 目标参数默认值。
