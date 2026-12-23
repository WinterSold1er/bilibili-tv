# TV playurl / card/view_v2 游客态实测探针

- 探针：`debugger-tv-playurl-probe`（只读，host Python3 `urllib`，未改 app 源码/测试/工具，未 commit；探针脚本仅存于 `/tmp`，未入库）
- 依据：reviewer-73 取证 vectr #1594；`docs/alignment/PHASE2_BACKLOG.md` §4
- 脱敏：全程**不带 Cookie、不带 access_key**；不打印/不落盘 Cookie、SESSDATA、access_key 与 appsec 明文（appsec 仅在探针运行时从 `TvAuthClient.java:53` 读取，证据中只引用位置）；响应只记录 HTTP status、`code`/`message`、`data` 顶层 keys 与 clip 标量字段，不全量 dump。
- 测试素材：公开无登录接口——`/x/web-interface/popular`、`/x/web-interface/ranking/v2`、`/x/web-interface/view`、`/pgc/view/web/season` 取得 aid/cid/ep_id。

## 1. 签名与公共参数（实证口径）

签名复用 `TvAuthClient.signParams`（`TvAuthClient.java:106-130`）：除 `sign` 外全部参数按 key 字典序（TreeMap 自然序）排序，值 RFC 3986 百分号编码（未保留字符全编码、大写 hex），拼 `k=v&k=v...` 后直接拼 appsec，取 32 位小写 MD5；`appkey` 用公开常量 `4409e2ce8ffd12b8`（`TvAuthClient.java:52`）。

公共参数（对齐 `BiliClient.tvFollowBangumi` 已验证模板 `BiliClient.java:2550-2559`）：

```
platform=android, mobi_app=android_tv_yst, appkey=4409e2ce8ffd12b8,
build=109000, channel=master, sys_ver=34, brand=Android, model=TV,
uid=0, tv_brand=master, ts=<当前秒级时间戳>
```

> 关键坑（实测）：**必须带 `ts`**——缺 `ts` 时服务端先报 `-400 请求错误`；`brand`/`model` 含空格（如 `AOSP on x86_64`）时签名校验失败 `-3 API校验密匙错误`（RFC 3986 / quote_plus / 不编码三种签名变体均失败），改用无空格 ASCII 值后签名通过。故实现时用无空格的 brand/model。

## 2. A) `GET https://api.bilibili.com/x/tv/playurl`（游客，无 access_key、无 Cookie）

### UGC（`playurl_type=1`）

业务参数：`object_id=<aid>`（**注意：`object_id=cid` 恒 `-404 啥都木有`，`object_id=aid` 才 code=0**，与 #1594 的 smali 推断 `1=cid` 不符，以实测为准）、`cid=<cid>`、`fnver=0`、`fnval=4048`、`qn=80`、`force_host=0`、`from_outside=0`、`drm_tech_type=0`、`ogv_aid=""`、`source_type=0`、`play_model=0`、`is_switch_qn=1`、`disable_ad=0`、`ad_type=0`、`is_portrait=0`、`play_scene=0`、`resource_from=bilibili`。

| 样本 | 结果 |
|---|---|
| popular 30 条 + popular pn2-5（120 条）+ ranking 100 条（共 250 条 UGC） | **全部 HTTP 200 / code=0 / message=OK**，`data` 50 个顶层 keys（含 `dash`、`durl`、`clip`），`is_login=False` |
| `data.clip` | **250/250 为 `null`**（键存在、值为 null） |
| `object_id=cid` 变体（3 个视频） | 恒 `-404 啥都木有` |
| `fnval=1`（`object_id=aid`） | code=0，`clip=null`，`dash`/`durl` 仍在 |

### PGC（`playurl_type=2`）

业务参数：`object_id=<ep_id>`、`cid=<cid>`、`ogv_aid=<avid>`、`season_id=<sid>`，其余同上。

| 样本 | 结果 |
|---|---|
| season 38471 前 12 集、40233 前 3 集（`switch=False`） | code=0，`data.clip` 为 dict：`keys=['switch']`，`switch=False`，无 `clip_list_info` |
| **season 28000 前 3 集、season 26000 前 3 集** | **code=0，`switch=True`，`clip_list_info` 长度 1–2** |
| season 28000 ep 276902（aid 58209777 / cid 304206371）首条 | `clip.keys=['clip_list_info','switch']`；首条 `keys=['clipType','clip_type','end','start','toastText','tv_toast','tv_toast_done']`，标量：`start=458, end=549, clip_type=1`，`clipType='CLIP_TYPE_OP'`，`toastText='即将跳过片头'`，`tv_toast='即将跳过片头，可在播放设置中取消'`，`tv_toast_done='已跳过片头'` |

`playurl_type=3` 同集实测 `-403 访问权限不足`（未深挖）。

**结论 A：游客态 `/x/tv/playurl` 可用且不需要 access_key。** `data.clip` 键在游客响应中恒存在，但只有部分视频（实测仅 PGC 中有 OP/ED 标记的集）返回 `switch=True` + 非空 `clip_list_info`；UGC 抽样 250 条、PGC 其余抽样均 `null`/`switch=False`。**907 可做，但必须按「clip 可能为 null / switch=False / clip_list_info 缺失」防御解析，只在 `switch=True` 且列表非空时跳过；`start`/`end` 单位未在响应中标注，本探针不假定单位（沿用 #1581 待证实项）。**

## 3. B) `GET https://api.bilibili.com/x/tv/card/view_v2`（游客）

业务参数最小集：`view_type`、`card_type`、`object_id`（+ `auto_play`/`from_spmid`/`access_key=""` 变体），签名/公共参数同 A。

| 组合 | 结果 |
|---|---|
| `view_type=1`（UGC：aid/cid/bvid；PGC：ep_id/aid），`card_type=1` 或 `2`，有无 `ts`、有无 `auto_play`/`from_spmid`、有无空 `access_key` | **恒 HTTP 200 / `code=76346`「啊偶，暂时无法播放额，先看看别的吧」/ `data=None`**（12+ 次） |
| `view_type=1, card_type=1, object_id=<bvid>` | `-400 请求错误` |
| `view_type=2`（PGC ep_id 与 UGC aid 均试），`card_type=1` / `2` / `4` | **code=0 / OK**，但 `data` 为通用结束页卡：keys 仅 `['UserProfileInternalTrackID','auto_play','card_from','card_id','card_type','charging_ext','endpage_button','high_light','horizontal_url','jump_line','key','proj_ext','proj_token','schema','search_ext','shop_ext','title']`（`card_type=2` 另有 `play_list`，`card_type=4` 另有 `live_ext`）；`proj_ext.keys=['end_page_switch']`；`schema` 为空串 |
| `view_type=2, card_type=3` | `-500`；`card_type=5` | `-400` |
| `view_type=3` | `76261 输入参数不合法` |

**关键：游客态所有 `view_type=2` 响应中均无 `pgc_ext` / `ugc_ext` / `ad_ext` / `purchase_entry` / `uploader` 字段**——即 39（`pgc_ext.entrance*`）、42（`ugc_ext.up_ext.live_room`）、53（`ad_ext.blue_link_ad`）、59（`purchase_entry`）所需字段在游客态**全部缺失**。`view_type=1` 游客态直接 76346 失败。

**结论 B：游客态 card/view_v2 不可用于 39/42/53/59。** `view_type=2` 的通用卡与 AutoPlayCard 所需的 ext 字段无关。是否带 TV `access_key` 后 `view_type=1`/`2` 能下发 `pgc_ext` 等字段，本探针未测（本机无 TV access_key；可选的 Web Cookie 探针按任务要求跳过，未读取/打印任何 Cookie）。**39/42/53/59 仍阻塞于 TV access_key 探针；907 不依赖 card 链路。**

## 4. 结论汇总

| 项 | 游客态判定 |
|---|---|
| 907 跳过片头片尾（`/x/tv/playurl` `data.clip`） | **可做（有条件）**：游客 code=0；`switch=True`+`clip_list_info` 非空时才跳过，须防御 `null`/`switch=False`；`start`/`end` 单位待播放器侧证实 |
| 39 去看原片 / 42 正在直播 / 53 同款 / 59 充电（`card/view_v2` AutoPlayCard ext 字段） | **阻塞**：游客 `view_type=1` 恒 76346；`view_type=2` 通用卡无所需 ext 字段；待带 TV `access_key` 复测 |

## 5. 限制 / 未证实点

1. 未测带 `access_key` 的 playurl/card（无 TV access_key）；未测 Web Cookie 调 playurl（按任务可选跳过，未碰 Cookie）。
2. UGC `clip` 是否在某些带片头片尾标记的稿件上游客可得，未定位到 UGC 正例；正例仅来自 PGC（sid 28000/26000）。
3. `object_id=aid`（UGC type 1）与 smali 推断 `1=cid` 不符——实现以实测为准，但未验证所有 UGC 子类型。
4. `view_type=2, card_type=4` 的 `live_ext` 内容未展开（与 42 的 `ugc_ext.up_ext.live_room` 是否同源未证实）。
5. `start`/`end` 单位、`clip_type` 取值全集（除实测 `1=CLIP_TYPE_OP`）未证实。
6. 签名对含空格/特殊字符公共参数的官方编码口径未完全还原；实现用无空格 brand/model 规避。
