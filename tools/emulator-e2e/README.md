# emulator-e2e — bilibili-tv redroid 模拟器全功能 E2E 巡检工具链

自包含 Python 驱动（`run_round.py`）+ 像素断言模块（`pngstat.py`），仅依赖
**python3 + Pillow + numpy + adb**。语义承自 `tools/tv-e2e/sweeps/`（TCL 真机 18 步
巡检），按 redroid 模拟器实测形态改写；**运行时不依赖 tools/tv-e2e 任何文件**。
设备基线与通道形态见 `BASELINE.md`。

## 用法

```bash
# 全量 27 步（00 准备 + 01–26 功能面），轮次目录自动 /tmp/emulator-e2e/round-<时间戳>
python3 tools/emulator-e2e/run_round.py

# 指定步骤（逗号分隔；NN / NN-slug / slug 均可；--only 不含 00 时自动补跑 00 基线）
python3 tools/emulator-e2e/run_round.py --only 00,01,07

# 指定轮次目录（已存在且非空 → 拒绝，防混轮）
python3 tools/emulator-e2e/run_round.py --out /tmp/emulator-e2e/round-manual-1

# 先安装 APK（install -r，不轻数据）再开轮；sha256/versionName/versionCode 写入证据；
# 安装失败 → 退出码 2 中止，绝不静默测旧包
python3 tools/emulator-e2e/run_round.py --apk app/build/outputs/apk/release/app-release.apk

# 新增缺陷对比（服务「循环至无新增缺陷」）：上一轮 summary.json 或既有 defects.json
python3 tools/emulator-e2e/run_round.py --baseline /tmp/.../round-1/summary.json
python3 tools/emulator-e2e/run_round.py --known-defects /tmp/.../round-1/defects.json

# 不碰设备的模式
python3 tools/emulator-e2e/run_round.py --list        # 步骤计划表
python3 tools/emulator-e2e/run_round.py --dry-run     # 校验参数与计划（不建目录）
python3 tools/emulator-e2e/run_round.py --selftest    # 合成夹具自测（解析/几何/聚合/守卫；当前 541/541）
python3 tools/emulator-e2e/pngstat.py --selftest      # 像素断言栈自测
```

### 参数

| 参数 | 说明 |
|---|---|
| `--serial` | 默认 `emulator-5556`。**唯一允许值**；传入其它值（含 `emulator-5554`）硬拒绝，退出码 2 |
| `--out DIR` | 本轮所有产物写入该目录；已存在且非空 → 报错（防混轮） |
| `--apk PATH` | 可选：先 `adb install -r`，APK sha256/versionName/versionCode 写入 `evidence/00-apk-install.txt`；失败硬中止 |
| `--only LIST` | 逗号分隔步骤选择子（`07`、`07-search-page`、`search-page`） |
| `--list` / `--dry-run` | 打印计划，不碰设备 |
| `--selftest` | 本地合成夹具自测，不碰设备 |
| `--baseline PREV` / `--known-defects F` | 已知缺陷 key（step::assert_id）集合；本轮 FAIL 中不在集合内的 → `NEW_DEFECTS` 输出 + defects.json `is_new=true` |

### 退出码

| rc | 语义 |
|---|---|
| 0 | 正常汇总，无 FAIL 且无污染（overall=PASS 或纯 UNVERIFIED） |
| 1 | 本轮有 FAIL（含 00 步 DIRTY_BUILD/设备致命失败中止） |
| 2 | 参数/工具错误（serial 拒绝、**设备锁争用：另一巡检正在使用同一 serial（H1）**、--only 无匹配、APK 安装失败、依赖缺失、轮次目录冲突、未预期异常） |
| 3 | 前台污染中止（INVALID_CONTAMINATED；轮次结论无效——非 App FAIL；stdout 只有 ROUND_STATUS 行，无 SUMMARY 语义） |

`summary.json` 的 `exit_code` 字段与进程退出码**同源**（`round_exit_code()` 单一判定，
写入与返回同一变量）；有 FAIL / round_failed 的轮次必为 1，不再出现「overall=FAIL 但
exit_code=0」的自相矛盾产物。

## 步骤计划（27 步）

| ID | 功能面 | 期望前台 | 导航/断言要点 | 风险 |
|---|---|---|---|---|
| 00 | 轮次准备 | - | 设备在线/几何勘察（wm size → scale）/冷启动（force-stop+`am start -W`）/版本/**构建洁净性扫描（DIRTY_BUILD 硬前提）**/logcat 阳性对照/dropbox 基线/media.metrics/screencap/uiautomator/网络可达性 | - |
| 01 | 首页默认页（推荐） | MainActivity | 非黑屏/无新崩溃/dump tab 锚点「推荐\|在追」 | - |
| 02 | 首页 tab 遍历 | MainActivity | 冷启动 → UP + RIGHT×2（推荐→影视→动画）；diff(01,02)≥2.0 | - |
| 03 | 气泡「历史/收藏」入口 | HistoryActivity | dump 锚点存在才 tap；**当前服务端气泡行无此气泡 → 如实 UNVERIFIED**（入口不存在≠入口坏） | - |
| 04 | 气泡「个人中心」→MineActivity 个人中心页 | MineActivity | 顶栏气泡「个人中心」（`bubble_server`）锚点 tap → **≤5s 短轮询等转场** → 断言前台 `MineActivity`；**顶部 dump 只断言首屏 `scroll_view`**（真机 round-012：未滚动顶部 dump 无设置区——uiautomator 不输出屏外未布局节点）；`info_bar` 初态 INVISIBLE 仍在 dump 中、在场恒真 → **仅记日志不作断言**；`vip_bar` 仅登录+combine 才可见，只记日志不作断言。DOWN×12 下滚 → **滚动后 dump** 断言设置区 `settings_title`「常用功能」/`setting_rv`/`setting_item_root` + `setting_rv` 与**屏内**（bounds 完全屏内）网格项 + 仅在 `setting_rv` bounds 有位移/溢出几何证据（或顶部无 `setting_rv` 而滚动后有）时才要求滚动前后视觉 diff（无溢出贴满屏则跳过并日志说明）+ 顶部+滚动后合并查**旧覆盖页 rid 不存在**（仅 `live_square_entry`/`vip_header`/`sub_content`/`page_account` rid 口径；服务端文案含「直播广场/会员影视榜」不判残留）；BACK → 断言回 `MainActivity` | **high：全程禁 OK/CENTER**（仅锚点 tap / DOWN 滚动） |
| 05 | 在追→我的常看→历史收藏页 | HistoryActivity | dump 锚点导航「在追」tab → 「我的常看」入口卡；rail 文案「历史记录\|我的收藏」；导航失败冷启动归位（BACK 会触发首页退出弹窗） | - |
| 06 | 收藏页（收藏模式） | HistoryActivity | 05 路径 → pre 校验初始态（历史记录.sel=true）→ **DPAD_DOWN 落焦「我的收藏」**（回退 tap 聚焦）→ **DPAD_CENTER 激活** → 判别断言：rail selected 反转 + 收藏结构标记（folder_root/fav_content_host/tv_folder_title 或空态文案）+ 历史时间戳不残留 + 「N 个内容」计数屏内（按实际 1280x720 判越界）；清理**单 BACK** | - |
| 07 | 搜索页初始态 | SearchActivity | 气泡「搜索」tap（回退 SEARCH 键 84）；进入后**有界轮询等待动态区上屏**（`07-search-wait` dump，至多 `E2E_SEARCH_DYNAMIC_WAIT`=9s、每 `E2E_SEARCH_DYNAMIC_POLL`=1s 一次，命中「大家都在搜」/「猜你想搜」任一即停；轮询只等待不记断言，最终仍以独立 `07-search` dump 断言——rec_words 经 HomeFetchGate 串行门可能延迟，固定 sleep 后单次 dump 易落空）；软键盘区域断言：**dump 键位字符包围盒优先**（数据驱动），回退设计区×scale；静态区「综合\|默认排序」必在（缺失=FAIL）；动态区「猜你想搜」「大家都在搜」**拆独立断言**（SearchActivity 两分区各自数据为空即整体隐藏）——任一分区缺席记该分区 UNVERIFIED，不连带误报 FAIL；hotwords 标题断言官方本地 `title_hot_search`「大家都在搜」（`strings.xml:1068` / `defaults/e.smali:1146`；App `SearchActivity:888-893` 不采用服务端 `hotwords.title`「热门搜索」——**旧文案「热门搜索」已废**）；dump 失败路径同样显式记 UNVERIFIED（不静默跳过） | - |
| 08 | 搜索关键词结果 | SearchActivity | 入口同上 + `input text 'mv'` + **ENTER 前 dump 验证 keyword 上屏**（只认 search_text/EditText 输入节点——任意节点兜底已废：历史/热搜/联想等页面文案含关键词会对空输入框假 PASS；锚点缺失 → UNVERIFIED，不拿页面其它文本作证据——区分输入链路失败 vs 提交链路失败）+ ENTER；结果页 diff≥1.5；activity 不符时抓任务栈留证（区分 stray BACK vs App 自退） | - |
| 09 | 分区管理页 | RegionManageActivity | UP → RIGHT×14 右滚到端 → dump「分区管理」锚点 → CENTER 激活；唯一 OK 用途=激活入口；页面断言官方列表锚点 `region_manage_root`/`region_list_container`/`rv_region_manage` + ≥1 个 `tv_region_name` 分区行，且无 `tv_page_title` 页标题 | **high：进入后只读，绝不 OK 任何启停/排序项** |
| 10 | 直播广场页 | LiveSquareActivity | **页面测试直启**：`am start -W -n PKG/.LiveSquareActivity`（旧入口「我的覆盖页 VIP 卡 `live_square_entry`」已随 MineActivity 重构删除；官方 UI 入口仅历史 isLive 数据分支，数据不可控，不作入口可达性断言）；断言前台 + 「全部推荐」文案 | - |
| 11 | 直播广场→直播间 | PlayerActivity(直播) | 直启同 10 → **直播广场到达校验先行**（fg=LiveSquareActivity，或 dump 命中**页面专属 resource-id** `live_square_title`/`live_square_body`——通用文案「直播广场/全部推荐」不作兜底：首页内容卡也含该文案；直启未到达（如仍停首页）→ UNVERIFIED 中止，绝不选卡——防误开 VOD 假 PASS）；**metrics 基线先于播放触发采集**（卡片 tap/盲键之前；进直播广场属导航）；dump 引导 tap 首个卡片——限定 `live_square_body` 子树内 clickable `card_root`（源码级锚点；card_root 在 15 个布局复用，不能单凭 rid 判别）；**卡片 tap 后 1s 间隔轮询 fg ≤8s 确认进入 PlayerActivity，未达 re-dump 重选卡再试一次**；仍未达 → 现场留证（dump/截图/tag 精确 logcat 切片/任务栈）记 UNVERIFIED，播放断言不执行；盲键 DOWN×3+CENTER 仅无卡可用时兜底；**单次 fg 查询门控**（activity 断言与播放断言共用同一次查询结果）：未达 PlayerActivity → 画面断言不执行且 playback_screens 显式 UNVERIFIED、playback_metrics 同样显式 UNVERIFIED（禁止静默省略——播放器秒退不得整步 PASS）；播放证据=metrics 新增记录分级判据（见下表）；播放中截图 FAIL 优先帧判+加载态先判（见断言判据表） | high |
| 12 | VOD 播放（首页首卡） | PlayerActivity | 冷启动 → home dump 留首卡证据+弹窗守卫 → **播放触发（CENTER）前** metrics 基线 → **CENTER 后 1s 间隔轮询 fg ≤10s**，未达 → 现场留证 UNVERIFIED（播放断言不执行）→ **单次 fg 查询门控**（同 11：未达 → 画面/形态/metrics 全显式 UNVERIFIED）→ **菜单探针判别 VOD/直播形态**（content_type_vod_form：**rid 口径**——复用唤出多轮时序确认菜单可见后，btn_menu_next/btn_menu_speed 可见且无 btn_menu_live_square 等直播项 rid → PASS；整页文案匹配已废——标题/简介含「倍速」「直播广场」不构成形态证据；直播形态 → UNVERIFIED，不拿直播页当 VOD 测）；播放证据同 11；logcat 切片 tag 白名单留档 | high |
| 13 | 播放器控制条唤出 | PlayerActivity | **保活期捕获**（round-001 根因修复）：「DOWN→保活(截图+dump)→菜单容器 rid 命中即停」循环 ≤3 轮。菜单 3s 自动隐藏（PlayerActivity.MENU_AUTO_HIDE_DELAY_MS=3000 源码口径）而 uiautomator dump 单次实测 2–5s——快照常落在收起后（hideMenu→bottomBar GONE，uiautomator 排除 GONE 子树）致三轮全 miss 假 UNVERIFIED；修复=后台线程每 1s 发 DPAD_UP(19) 保活键覆盖截图+dump 全程（源码口径：dispatchKeyEvent 收口点 menuVisible 期间任意键 ACTION_DOWN 重置计时；DPAD_UP 分两态——reviewer-8 修正，不得笼统称「恒纯焦点移动」：menuVisible 期间=moveMenuFocusVertical 纯焦点移动（无点击/无 seek/不开面板/不收菜单），菜单隐藏态=onKeyDown DPAD_UP 分支调 showMenu() 重新唤出控制条（对保活属正向兜底：菜单被误收时下一发保活键重新唤出，非副作用；详见「已知局限」节）；LEFT/RIGHT/OK/BACK/MENU 均有副作用已排除），保活次数/覆盖时长记入步骤日志；断言只认菜单容器节点（**rid 口径**）：**btn_menu_next/btn_menu_speed/btn_menu_settings rid 在场 + 清晰度 label 正则**（tv_menu_quality_label 锚点提取；实际标签=qualityLabelDesc「720P 高清/1080P 蓝光/4K」形态，「清晰度」字面永不出现）——整页文案匹配已废（标题借「倍速」假命中根除）；**menu_vod_form** 判别 VOD 形态（rid 口径）；菜单未唤出（无菜单 rid）→ 两断言 UNVERIFIED；直播形态命中 → 两断言 UNVERIFIED（形态差异属设计，不记假 FAIL）；**dump 盲态保护**保留：菜单可见但 0 可见文本 → UNVERIFIED，菜单可见且有可见文本而菜单项 rid 缺席才 FAIL | high |
| 14 | 播放器设置面板 | PlayerActivity | 同 13 唤出路径（保活期捕获）→ menu_vod_form 判别（rid 口径）→ **btn_menu_settings rid 锚点**引导 tap 设置项（整页文案「设置」可命中标题，已废）→ 面板行硬断言官方 5 行「播放方式/弹幕设置/线路/全屏长按【OK】效果/更多」且不含已移除「自动播放」（PlayerSettingsPanel.rebuildRows 源码口径；官方 5 行缺任一或出现「自动播放」=FAIL；面板行无 rid，文案为面板内容唯一口径）+ 面板截图；tap 后 dump 仍为菜单形态（菜单容器 rid 在场、面板行缺席）→ UNVERIFIED「tap 未生效」（区分面板开了但缺行=FAIL） | high |
| 15 | 关于页 | AboutActivity | 真实导航：首页气泡「个人中心」→ MineActivity（≤5s 轮询）→ dump 找 `setting_rv` 网格内「关于」/「关于我们」项（`setting_title` rid；**仅 bounds 完全屏内才 tap 父容器 `setting_item_root` 中心**（文案节点本身不可点击），屏外按 about root bounds 方向滚动后复 dump（`top<0` 在屏上方 → DPAD_UP×6；在屏下方 → DPAD_DOWN×6；未命中无 bounds 证据 → DPAD_DOWN×6 探查），至多 3 轮（滚动至多 2 次）；屏内 tap 三级策略：① `setting_item_root` 中心 tap → ② 复 dump 重定位后 inset 点 tap（left+18/top+16，避开标题子 TextView 中心吞点击）→ ③ 仍在 MineActivity **且焦点复 dump（`mine-focus`）校验 `focused="true"` 节点确为关于 `setting_item_root`（bounds 与 about root 一致）时**才发 DPAD_CENTER（不发其它键；焦点落在 switch_account/container/history 等其它节点、或焦点复 dump 不可用/无屏内关于项 → **不发 CENTER，降 `about_unverified`**）；①② 每级 5s 未达 → 复 dump 重定位再试下一级，复 dump 无屏内关于项则直接 UNVERIFIED；三级均未达 → UNVERIFIED）→ 断言前台 `AboutActivity`；dump 断言 About 锚点 `about_title`「关于我们」/`about_body`/`btn_about_agreement`「用户协议」/`about_version`；BACK → 断言回 MineActivity，再 BACK 回 MainActivity（第二段只记录不硬判失败）。dump 成功且网格无任何 `setting_title` 节点 → **FAIL**（`MinePageLogic` fallback 码表恒含 code=4，网格未布局属实缺失）；dump 不可用 / 有 `setting_title` 但无关于文案（服务端 title 优先，标题未知）/ 关于项始终屏外 / 气泡·Mine 未达 / 第三级焦点未验证 → UNVERIFIED | - |
| 16 | 用户协议页 | LegalTextActivity | 同 15 进 AboutActivity → dump 找 `btn_about_agreement`「用户协议」钮 → tap → 断言前台 `LegalTextActivity`；dump 断言协议页锚点 `legal_title`「用户协议」/`legal_scroll`/`legal_body`；BACK → 记录回 AboutActivity（不硬判失败）。About 页无协议钮 → FAIL；dump 不可用 → UNVERIFIED | - |
| 17 | 首页两段 BACK（go2Top→退出确认弹窗） | MainActivity(弹窗) | 冷启动 → `17-pre` dump 判起始焦点：**内容区持焦**（如 `row_card_root`）→ 第 1 次 BACK 应 go2Top（`back_go_top_official`：无退出弹窗 + 焦点落顶栏 `tab_item`/`bubble_server` 等）并拍 `17-go2top` 基准 → 第 2 次 BACK（不发 OK/CENTER）出弹窗；**顶栏持焦**则第 1 次 BACK 即出弹窗。弹窗段：diff(基准,弹窗)≥2.0；dump 断言 `exit_cancel`+`exit_confirm` 双 id 或「取消\|确定」文案；dump 不可用 → UNVERIFIED；**绝不点「确定」**，关闭用 BACK | - |
| 18 | 登录页三模式（扫码/手机号/账号密码） | LoginActivity | **页面测试直启**：`am start -W -n PKG/.LoginActivity`（**不带 `-S` 清数据**；全程不点任何登录/发送验证码/退出操作）；dump 断言三模式文案「扫码登录\|手机号验证\|账号密码登录」+ 默认 QR 面板 rid（`panel_qr`/`iv_tv_qrcode` 在场、`panel_sms`/`panel_account`/`et_sms_phone` 缺席）→ DPAD_DOWN（焦点触发切面板，`LoginActivity.bindModeFocus`）→ `panel_sms`/`et_sms_phone`/`et_sms_code` → 再 DOWN → `panel_account`/`et_account_username`/`et_account_password`；BACK 回 MainActivity | - |
| 19 | 个人中心 Phase 2 四入口（网络诊断/帮助与反馈/协议&隐私保护/扫码投屏） | MineActivity→各目标页 | 真实导航：气泡「个人中心」→ MineActivity → `setting_rv` 依次 tap 四项（code 5/11/7/15，官方本地新文案；code7 旧别名「权限信息」、code15 旧别名「项目指引」兼容接受；tag 按 code 唯一化 `19-code5/11/7/15` 防 dump/截图撞名；**仅父容器 `setting_item_root` bounds 完全屏内才 tap**，屏外按 root bounds 方向 DPAD_UP/DOWN×6 复 dump，至多 3 轮/滚动 2 次；屏内命中两级 tap 中心→inset 点、级间复 dump 重定位，禁无门控 DPAD_CENTER）；网络诊断有界轮询 `check_result` 终态（默认 ≤`E2E_NETDIAG_WAIT`=60s，覆盖两次 ping 各 20s 超时+网关 5s+延迟 1s 最坏耗时）；帮助与反馈有界轮询（`E2E_HELP_WAIT`=10s）要求 `help_title`「帮助与反馈」**且**至少一个 `help_tab_title` 且前台仍为 HelpFeedbackActivity；协议&隐私保护/扫码投屏只证前台 + dump 通道 + 截图（WebView 文本可为空，不查文案）；每项 BACK 回 Mine（未达则冷启动重进，单项失败不连带崩溃）；终态 BACK 回 MainActivity | -（禁 OK/CENTER 盲激活；不改 WebView 内容） |
| 20 | 通知中心直启页面（code14 仅页面级） | NotificationCenterActivity | **页面级直启**：`am start -W -n PKG/.NotificationCenterActivity`（**不带 `-S`**）——官方旧样式 fallback 列表不含 code14，MineActivity 网格无法触达，直启仅证页面本体、不证入口可达性；断言前台 + `notification_title`「通知中心」+ Tab「系统通知」「预约提醒」+ 列表/空态/错误态（`notification_status`/`notification_list`）留档；Tab 切换门控：焦点须先在 Tab 行（不在则有界 DPAD_UP×3 复 dump 找回，仍不在不发 RIGHT/CENTER），DPAD_RIGHT 后复 dump 确认焦点为「预约提醒」才门控发 DPAD_CENTER 选中留档（焦点口径，选中态为下划线颜色 dump 不可判）；BACK 回 MainActivity。不点条目/全部已读等写操作 | - |
| 21 | 设置页四 tab（播放/隐私/高级/分区管理） | SettingActivity | 真实导航：气泡「个人中心」→ MineActivity → `setting_rv`「设置」(code0，`_open_phase2_entry` 两级 tap/滚动判据）→ `SettingActivity` 默认播放设置；左栏 `setting_tab_text` 四 tab 齐备 + 默认播放行（`setting_play_title` + 清晰度 → 跳过片头片尾 → 在线人数显示三行按 bounds top 升序且屏内，初始 chip 选中态不硬编码）→ 切「隐私设置」有界轮询（≤`E2E_SETTING_PRIVACY_WAIT`=10s）隐私终态（列表项/错误重试态/「暂无数据」空态）→ 切「高级设置」断言 `setting_advanced_label`「个性化推荐」，开启态时 tap「关闭」chip 触发关闭确认对话框（`alertTitle`+`button1`「保持现状」/`button2`「关闭」rid 口径），命中则 tap「保持现状」（button1 屏内门控 + `_wait_fg` 未达记 `setting_advanced_keep` UNVERIFIED）取消并复 dump——**先断言对话框消失（`_dialog_state==None`）**再校验开启态未变（对话框仍在场 → keep FAIL，不拿遮挡旧态假 PASS）→ 切「分区管理」tap → 前台 `RegionManageActivity`，BACK 返回 `SettingActivity`；幂等 BACK 回 `MainActivity`。只读：不改任何开关，不点对话框「关闭」 | -（禁 OK/CENTER 盲激活；tab/chip/button1 均屏内 bounds 门控） |
| 22 | 播放实验室页（code6） | PlayerLabActivity | 真实导航：气泡「个人中心」→ MineActivity → `setting_rv`「播放实验室」(code6，`_open_phase2_entry` 两级 tap/滚动判据）→ `PlayerLabActivity`；入口 dump 断言 `player_lab_title`「播放实验室」+ `player_lab_item_label`「倍速」「4K」行 + `reset_setting`「恢复默认配置」→ 先 tap「恢复默认配置」复位默认起点（消除上次残留 prefs；复 dump 验前台 + 倍速「自动」`selected=true`，不可判 → UNVERIFIED）→ **倍速行子树限定** tap「开启」chip（`player_lab_item_chips` 子树内定位，禁整页首命中串到 4K 行同名 chip；复 dump 验「开启」`selected=true`，`selected=false` → FAIL）→ BACK 有界轮询（≤`E2E_PLAYERLAB_DIALOG_WAIT`=5s，单次 dump 失败不 break 继续轮询）脏检查对话框（`alertTitle`「提示」+ `button1`「确定」/`button2`「重新设置」rid 口径）→ tap「重新设置」（button2 屏内门控）短轮询复 dump（≤3 次/约 ≤2s）**先断言对话框消失**再断前台仍 PlayerLabActivity（对话框仍在场 → FAIL）→ 再 tap「恢复默认配置」（同口径验前台 + 「自动」`selected=true`）→ BACK ≤5s 直接回 `MineActivity` 且复 dump 成功无对话框（仍弹框/未回 → FAIL，复 dump 不可用 → UNVERIFIED；reset 应回到进入快照）；幂等清理回 `MainActivity`（脏对话框在场时先 tap「重新设置」关框）。仅写本地 `lab_speed`/`lab_4k`/`lab_interaction` prefs，终态回默认 -1/-1/0 | -（禁 OK/CENTER 盲激活；chip/button2/reset 均屏内 bounds 门控；**绝不点对话框「确定」**；不触登录/退出/其它写操作） |
| 23 | 稍后再看页直启（WatchLaterActivity） | WatchLaterActivity | **页面级直启**：`am start -W -n PKG/.WatchLaterActivity`（**不带 `-S`**）——Mine 容器 `container_watch_later` 遵循 `MineActivity.loadData` 统一登录谓词（`AuthSession.isLogin()` 或 `TvAuthStore.isValid()` 任一），Cookie 态亦拉 `fetchWatchLater`、count>0 时容器可见（round-028 Cookie 实测 uname=lsCoco 容器屏内可 tap），未登录/拉取失败时 `onError` 隐藏容器；无直接入口，故直启仅证页面本体、不证入口可达性；≤5s 轮询前台 → **标题有界轮询（默认 ≤`E2E_WATCHLATER_TITLE_WAIT`=3s，每 `E2E_WATCHLATER_TITLE_POLL`=0.5s）** dump 断言 `watch_later_title`「稍后再看」（首 dump 缺失重 dump 复核，耗尽仍缺失才 FAIL）→ 有界轮询（默认 ≤`E2E_WATCHLATER_WAIT`=10s，每 `E2E_WATCHLATER_POLL`=1s）页级状态终态：列表（`card_root` + 非空 `tv_title`）/ 空（`state_text` 命中 `no_watch_later_data`「什么都没有哦~可在手机上添加」或 `not_login_watch_later`「登录后查看你的稍后再看内容」）/ 错误+重试（`retry_button` 在场且 `state_text` 含「加载失败」）三者任一 → PASS 记 `kind`；超时仍 loading/未知 → **UNVERIFIED 不假 PASS**，dump 不可用 → UNVERIFIED；截图 → BACK ≤3s 回 `MainActivity`（未达则 `ensure_home` 冷启动归位，仍未回 → FAIL）。不点卡片、不点重试 | -（禁 OK/CENTER 盲激活；直启仅页面级） |
| 24 | 帮助与反馈 type1 快捷反馈 + type3 联系客服 | HelpFeedbackActivity | 真实导航：气泡「个人中心」→ MineActivity → `setting_rv`「帮助与反馈」(code11，`_open_phase2_entry` 两级 tap/滚动判据）→ 有界轮询（`E2E_HELP_WAIT`=10s）至少一个屏内 `help_tab_title`；**type1**：屏内 `help_tab_title`「快捷反馈」tap → **doc 异步有界轮询（默认 ≤`E2E_HELP_DOC_WAIT`=10s，每 `E2E_HELP_DOC_POLL`=1s）**：`renderFeedback` 先选分类后才 `fetchFeedbackDocs()`，首 dump 常为占位 `help_feedback_doc_empty`「暂无该分类的引导说明」，轮询至 doc 非占位/非空才断言 `HelpPageLogic` 6 分类全在场（播放卡顿/音画不同步/黑屏 花屏/频繁加载失败/闪退、设备响应慢/无法播放，逐项 bounds 宽 >0 且屏内，防 round-024 零宽回退）+ doc 文本（超时仍占位/空 → **UNVERIFIED，绝不把占位当 PASS**；doc 区域缺失/分类缺失/零宽 → FAIL）→ tap「音画不同步」→ 同口径轮询至 doc 变化或超时（未变时复 dump 重定位重试 tap 一次再轮询；仍未变 → FAIL；轮询超时仍占位/空 → UNVERIFIED；doc 区域缺失 → FAIL）；**type3**：屏内「联系客服」tab tap → dump 后 **有界 swipe 上滚复 dump（至多 `E2E_KEFU_SCROLL_MAX`=6 次）** 直到 `help_kefu_qr_text`「扫码反馈问题」+ `help_kefu_qr` + `help_kefu_device_info` 4 行（设备型号：/设备ID：/MID：/当前版本：）**均 bounds 完全屏内且宽高 ≥16px**（首屏 QR 占满、qr_text 仅露 4px、设备信息在 ScrollView 折叠线下，round-024 实证——不滚动必假 FAIL；设备节点已屏内但标签文案不全时滚动无用直接 FAIL）；tabs/分类/doc/客服段均截图；两段 BACK 回 `MainActivity`（未达 `ensure_home`）。tab 文案服务端驱动：缺失/不同 → 该子段 **UNVERIFIED 跳过**（不假 FAIL） | -（禁 OK/CENTER 盲激活；全程屏内 bounds 门控 tap；不触登录/退出/提交——type1/type3 均为纯展示页） |
| 25 | Mine Cookie 登录态数据（info_bar/vip_bar/收藏容器→FavActivity/稍后再看容器→WatchLaterActivity） | MineActivity→FavActivity→WatchLaterActivity | 真实导航：气泡「个人中心」→ MineActivity → **有界轮询（默认 ≤`E2E_MINE_COOKIE_WAIT`=6s，每 `E2E_MINE_COOKIE_POLL`=1s）** 至 `info_bar` 屏内 + `tv_uid` 匹配 `UID\s*\d+`（服务端 myinfo，裸「UID」=mid≤0 兜底）+ `vip_bar` 可见（屏内且 `vip_buy_btn` 文案非空，见下表 `mine_cookie_vip`）+ `container_watch_later` 屏内 → **收藏容器单独有界复 dump（默认 ≤`E2E_MINE_FAVORITE_WAIT`=6s）** 至 `container_favorite_v2` 屏内 + `favorite_title_v2`「我的收藏」屏内（缺席（可能无收藏/加载失败/未完成）→ UNVERIFIED，见下表）→ 断言 info/vip/收藏容器/稍后再看容器 + 截图 → 收藏容器在场时**屏内中心 tap** → ≤5s 前台 `FavActivity` → **有界轮询 dump（默认 ≤`E2E_FAV_PAGE_WAIT`=9s，每 `E2E_FAV_PAGE_POLL`=1s）至 `_mine_fav_page_ok`** 收藏页锚点（见下表 `mine_cookie_favorite_page`）+ 截图 → BACK 回 `MineActivity` → **复 dump 取 `container_watch_later` 新 bounds（复 dump 失败时 slog 显式回退旧 `wl_root` bounds，不静默）** → **屏内中心 tap**（禁盲 OK/CENTER）→ ≤5s 前台 `WatchLaterActivity` → 复用 step 23 `_watchlater_state` 有界轮询（≤`E2E_WATCHLATER_WAIT`=10s）终态（list/empty/error）→ 截图 → BACK 回 `MineActivity` → `tv_prompt`「已是最新版本」/「有新版本」（屏外逐发 DPAD_DOWN+复 dump 至多 12 次）→ 清理回 `MainActivity`。前提为已登录 Cookie/TV 态（统一登录谓词，容器可见）；Cookie 态（uname=lsCoco、无 TV access_key）数据实测见 round-028 `mine-data-supplement.md`；收藏容器 round-032 `fav-container-recheck.md` 实测（bounds `[128,366][448,551]`、folders=9/totalMedia=95） | -（禁 OK/CENTER 盲激活；两容器 tap 均屏内 bounds 门控；不触登录/退出/危险操作） |

| 26 | 播放器「更多」二级面板 901 弹幕开关 | PlayerActivity | 复用 `_enter_player_menu` 进 VOD 播放器 → `_open_menu_and_dump` 保活期捕获菜单 → **纯 D-pad 导航开一级设置面板（round-037 诊断：tap 开面板后首个 DPAD_DOWN 被焦点层夺焦、selectedRow 保持 0，其余 DOWN 被预路由消费致进二级计数偏移；`DPAD_DOWN` settle=0.6 至多 6 次、每发 dump 查 `focused_rid` 落播控行 ROW2（btn_menu_next/quality/speed/follow/settings/line/playlist）→ `DPAD_RIGHT` settle=0.6 至多 8 次、每发 dump 查 `focused_rid==btn_menu_settings` → `DPAD_CENTER` settle=1.0 + sleep 1.0 后 dump；焦点未达设置项 → 五项 UNVERIFIED 不盲发 CENTER）** → 先取 `_panel_rows` 判面板打开（面板打开时菜单 rid 仍在场，不以 `_menu_visible` 单独判未打开；仅无面板行且菜单 rid 在场才 UNVERIFIED）→ 「更多」行屏内 bounds 门控 `DPAD_DOWN×idx` + `DPAD_CENTER` 进二级面板，首 dump 仍一级时重发整组 `DPAD_DOWN×idx` + `DPAD_CENTER` 重试一次（面板行程序化无 rid、仅键驱动，行序由 dump 定位、DOWN 步数由 dump idx 推导）→ `danmaku_more_row`：901「弹幕开关」在 906「进度显示」之后第二位、行值「开启」/「关闭」之一（初始态不硬编码，5205 记忆开关可恢复关闭）→ `DPAD_DOWN×idx` + `DPAD_CENTER` 切换，短 settle 立即截图+复 dump → `danmaku_more_toggle`：行值翻转；`danmaku_more_hint`：行值已翻转且 `tv_player_hint`「弹幕已关」/「弹幕已开」与翻转方向一致（首 dump 未命中方向一致 hint 时在 1600ms 窗口内以 ~200ms 间隔至多再 dump 5 次、共 6 次轮询抓取，任一次命中即 PASS；轮询耗尽时以切换前 `logcat -c` 清 buffer 后的 `BiliTV.Player` `danmaku toggled: off|on` 末条方向兜底（与翻转一致即 PASS，否则 UNVERIFIED，不假 PASS）→ 再 `DPAD_CENTER` 切回（切回段单次 dump 判行值恢复，无 hint 判定） → `danmaku_more_restore`：行值恢复原值 → 四发 BACK ≤3s 回 `MainActivity`（`danmaku_more_back`）。二级面板未进/无 901 行 → **FAIL**（round-036 已实测存在）；切换无翻转 → **FAIL**；dump 通道不可用/入口未达 → UNVERIFIED | high（禁无门控 OK/CENTER；不触退出登录/危险操作） |

`--only` 不含 00 时自动补跑 00（基线/冷启动是后续步骤前提）。

## 断言判据（诚实原则）

步骤判定：**任一断言 FAIL → FAIL；无 FAIL 但有 UNVERIFIED → UNVERIFIED；全 PASS → PASS**。
断言未执行/证据不可得 → UNVERIFIED，绝不写 PASS；不为迎合通过写恒真断言。

| 断言 | 判据 |
|---|---|
| build_clean | APK 解压扫 dex/arsc/so 无 `INSTRUMENT\|instrLog\|instrument4003\|FAULT-INJECT`（env `E2E_DIRTY_KEYWORDS` 可覆盖）；命中 → FAIL(DIRTY_BUILD) 中止本轮。**严格判据**：统计成功读取的目标数；任一目标读取异常、zip 内无 dex（空扫描面）或缺 resources.arsc → rc=2/UNVERIFIED（洁净性不可证），空扫描绝不伪装 CLEAN。pull 通道失败/本地文件缺失/0 字节 → UNVERIFIED（任何路径必记 build_clean 断言，绝不静默缺失） |
| activity | 前台组件 == 期望（归一比较：Manifest 相对简写 vs mCurrentFocus 全限定两种形态）；软着陆命中 → UNVERIFIED。**步骤 11/12 单次查询门控**：同一次 fg 查询结果既记 activity 断言又门控播放画面/形态/metrics——门控不过时三者显式 UNVERIFIED（禁止静默省略；播放器秒退/前台变空绝不得整步 PASS） |
| screen_not_blank | 5<mean<250 且 stddev≥1（暗色主题稀疏内容页不误杀；判据同 tv-e2e fix-sweep-black-criterion） |
| playback_screens | 播放中两帧截图 **FAIL 优先帧判** + **加载态先判（H4）**：任一帧黑 → 先 dump 判加载/缓冲态（loading_scrim/tv_player_loading id 或「加载中」文案）——加载态画面天然近纯黑（草稿轮 step12 BUFFERING 截帧假 FAIL 教训）：loading → 短重试（≤2 轮×5s）等起播，重试帧非黑 → PASS（正向证据优先）；重试帧黑且 dump 不可用（unknown）→ **UNVERIFIED（状态不可证，unknown 先于 FAIL 判——不判 App 黑屏）**；重试帧黑且仍 loading → 重试耗尽 UNVERIFIED（环境加载态）；重试帧黑且 playing（加载标记消失）→ FAIL（真黑屏候选）；**playing 态一帧 PASS + 一帧 FAIL → 单帧瞬态补拍验证**（round-012 step12 首帧 uniform 灰 stddev≈0.25、3s 后帧正常且解码 metrics 正常——redroid screencap/TextureView 偶发空帧瞬态，非 app 黑屏）：补拍 ≤2 帧、间隔 ~1s、`<base>-rN.png` 留档、不发键不改变播放状态，任一补拍帧非黑 → PASS（detail 记「首帧异常经重拍恢复，环境 screencap 瞬态」）；补拍帧全非 PASS → 维持 FAIL。其余 playing 组合（两帧 FAIL / FAIL+UNVERIFIED 等）→ FAIL。绝不改为「两帧任一 PASS 即 PASS」无条件放过，必须过补拍验证。无 FAIL 任一非黑 → PASS；两帧判据均异常/不完整 → UNVERIFIED——工具异常绝不伪装成 App 黑屏 FAIL。证据保留：截图（含重试帧/补拍帧）+ 加载态 dump + logcat 切片 |
| no_new_crash | dropbox 目标包条目相对轮初基线无增量（限定 dropbox 通道，不外推绝对无崩溃）。**结构化校验**：`--print` 全文 rc=0 + 非空 + `Drop box contents` 有效头后**本地计数**（废弃远端 `grep -c` pipeline——dumpsys 失败时远端 grep 仍输出 0，会伪装成无崩溃）；校验失败/通道不可用 → UNVERIFIED |
| playback_metrics | 播放触发前/后 media.metrics 快照差集（**基线先于播放触发采集**；快照显式校验 pidof 纯数字 + dumpsys rc=0 + metrics 有效头，失败落盘 `# baseline_ok=0 reason=...`；差集按**内容指纹多重集计数**（type+ts+**tstr 时间戳**+uid+pid+pkg+排序 kv，kv 经 JSON 尾**无损往返**——含空格/嵌套花括号的值如 audiotrack.attributes 不碎），绝不用行首 dump 序号/记录 id 作差集键——旧记录淘汰致序号前移不误判新增、新记录复用旧序号不漏报；锚定行解析防 uid=/pid= 数字子串误读；兼容方括号（TCL）与花括号（redroid/Android 13）两种记录形态，按 pid/uid/callingPackage 归因过滤）。**PASS 硬判据**：新增记录中至少 1 条解码类（`android.media.mediacodec*`/`android.media.codec*`/`android.media.player*` 字段或 media.codec/media:frame/video.decoder/codec.* 类型）或播放会话类（audio.* 且归因本 App）；仅「有新增」不再构成 PASS；0 条/仅非解码类 → UNVERIFIED（0≠不健康）；播放后 pidof 超时/rc 异常 → UNVERIFIED（App 存活性不可证）；**仅 rc=1 且 stdout/stderr 均空白才属「无匹配进程」形态，且先重试一次排除设备瞬时 offline——重试仍静默才判进程消失 FAIL；rc=1 带 stderr/非空输出（device offline 等）→ UNVERIFIED，绝不判消失** |
| menu_items / menu_vod_form / settings_panel / deep_text | 菜单断言 **rid 口径**（uiautomator 排除 GONE 子树 → 菜单容器/菜单项 rid 在 dump ⇔ VISIBLE）：menu_items 只认菜单容器节点（btn_menu_next/btn_menu_speed/btn_menu_settings rid + tv_menu_quality_label 文本正则）——整页文案匹配已废（标题借「倍速」假命中根除）；menu_vod_form 判别 VOD 形态（btn_menu_next/btn_menu_speed）vs 直播形态（btn_menu_live_square/btn_menu_live_booking/btn_menu_watch_phone）；settings_panel 设置入口 tap 锚定 btn_menu_settings rid，面板行硬断言官方 5 行（播放方式/弹幕设置/线路/全屏长按【OK】效果/更多）且不含已移除「自动播放」，区分「面板未打开（tap 未生效）=UNVERIFIED」与「面板开了但缺行/含已移除行=FAIL」（面板行程序化无 rid，文案为唯一口径）；菜单未唤出/dump 不可用/盲态 → UNVERIFIED |
| deep_text:搜索页静态区 / 动态区（step 07） | 静态区「综合\|默认排序」全命中 PASS、缺失 FAIL（非数据驱动）；动态区「猜你想搜」「大家都在搜」**拆独立断言**，各自 `dynamic=True`：全缺 → 该分区 UNVERIFIED（数据为空即隐藏，`hot_guess.list` 为空时「猜你想搜」不存在属数据态，非恒真）；hotwords 标题以官方本地 `title_hot_search`「大家都在搜」为准（服务端 `hotwords.title`「热门搜索」旧文案已废）。进入搜索页后先有界轮询 `07-search-wait`（≤9s/1s，命中任一动态标记即停），最终断言取独立 `07-search` dump；dump 不可用 → UNVERIFIED |
| pixel_diff:* | 相邻截图 MEANDIFF ≥ 阈值（页面 2.0 / 搜索 1.5；env 可覆盖） |
| mine_anchor:* / mine_no_legacy / mine_scroll（step 04） | MineActivity 结构锚点 rid 口径：顶部 dump 只断言首屏 `scroll_view`；`settings_title`「常用功能」/`setting_rv`/`setting_item_root` 在**滚动后** dump 断言（真机顶部 dump 无设置区），缺失 → FAIL；`info_bar` 初态 INVISIBLE 仍在 dump（uiautomator 仅排除 GONE 子树、在场≠可见）→ 仅记日志不作断言；`vip_bar` 仅登录+combine personalCard 可见，未登录 INVISIBLE 不作断言（只记日志）；`mine_no_legacy`：**仅 rid 口径**——顶部+滚动后 dump 合并查旧覆盖页 rid（`live_square_entry`/`vip_header`/`sub_content`/`page_account`）任一在场 → FAIL，整页文案子串不查（服务端 title/desc 驱动）；`mine_scroll:grid_visible`：下滚后 `setting_rv` 与至少一个 bounds 完全屏内的 `setting_item_root`（屏外已布局节点在 dump 中也算在场，不作屏内证据）；`pixel_diff` 仅在 `setting_rv` bounds 有位移/溢出几何证据（或顶部无 `setting_rv` 而滚动后有）时要求 |
| about_anchors / legal_anchors（step 15/16） | 静态布局锚点 rid 口径：About 页 `about_title`「关于我们」/`about_body`/`btn_about_agreement`「用户协议」/`about_version`；协议页 `legal_title`「用户协议」/`legal_scroll`/`legal_body`——缺任一 → FAIL，dump 不可用 → UNVERIFIED。入口分流：`nav_about_entry` 仅 dump 成功且网格无任何 `setting_title` 节点 → FAIL；dump 不可用 / 服务端标题未知（有 `setting_title` 但无「关于」文案）/ 关于项始终屏外 / 气泡·Mine 未达 / tap 后未达目标页 → UNVERIFIED。tap 前必须校验关于项 bounds 完全屏内 |
| login_panel:*（step 18） | 面板 rid 口径（uiautomator 仅排除 GONE 子树；判据依赖三面板 GONE/VISIBLE 切换语义）：当前模式面板 rid 在场且其余面板/输入 rid 缺席才 PASS；visible 缺失或 hidden 残留 → FAIL（DOWN 未切面板不装成功）；dump 不可用 → UNVERIFIED |
| phase2_nav / phase2_nav:*（step 19 入口） | `setting_title` 文案精确命中 + 父容器 `setting_item_root` bounds 完全屏内才 tap（同 step 15 滚动判据；屏内两级 tap 中心→inset 点）；dump 成功且网格无任何 `setting_title` 节点 → **FAIL**（fallback 码表恒含 Phase 2 四码）并中止剩余项；dump 不可用 / 有 `setting_title` 但无目标文案（服务端 title 优先，标题未知）/ 始终屏外 → UNVERIFIED；两次 tap 后仍未达目标 Activity（`tap_missed`，tap 已发生且 fg 不符）→ **FAIL**（WebView 项记 `phase2_webview:*` FAIL，其余记 `phase2_nav:*` FAIL）。注：root 屏外时回退 tap 文案 bounds（MineActivity 已 bindForwardingClick 转发，见代码 `_open_phase2_entry`） |
| phase2_netdiag_result（step 19） | `NetDiagnosisActivity` 有界轮询（默认 ≤60s/1s，`E2E_NETDIAG_WAIT`/`E2E_NETDIAG_POLL` 覆盖）`check_result` 终态：显式终态文案「网络一切正常哦~」或三类不可达（TV 设备未连接上路由器/路由器未联网/网络访问错误，含宽松子串兜底）→ PASS；超时仍「正在检测网络状态...」或 dump 无结果行/不可用 → **FAIL**（绝不把检测中当结果） |
| phase2_help_title / phase2_webview:*（step 19） | 帮助页：有界轮询（`E2E_HELP_WAIT`=10s/`E2E_HELP_POLL`=1s）要求 `help_title`（rid+文案「帮助与反馈」）**且**至少一个 `help_tab_title` 且前台仍为 HelpFeedbackActivity → PASS（已见 Tab 后自动开 WebView 属页面行为，仍 PASS）；轮询耗尽仍无 Tab → **FAIL**，dump 不可用或前台离开帮助页 → UNVERIFIED（静态标题不随加载/空态移除，单次 dump 不判）；WebView 页（`ScrollableWebViewActivity`/`WebViewActivity`）：只证前台 + dump 通道 + 截图（WebView 文本可为空，round-015 实测），dump 不可用 → UNVERIFIED |
| notification_anchors / notification_tab_switch（step 20） | `notification_title`「通知中心」+ `notification_tab_title` 含「系统通知」「预约提醒」齐备 → PASS，缺 → FAIL，dump 不可用 → UNVERIFIED；Tab 切换门控：焦点须先在 Tab 行（有界 DPAD_UP×3 复 dump 找回，仍不在 → UNVERIFIED 且不发 RIGHT/CENTER），DPAD_RIGHT 后 `focused="true"` 的 `notification_tab_item` 内部文案为「预约提醒」→ PASS 并门控发 DPAD_CENTER 选中留档（无门控 CENTER 禁发，避免激活列表首项/全部已读；选中态下划线颜色 dump 不可判，仅留档不硬判）；未稳落 → UNVERIFIED |
| setting_open（step 21 入口） | Mine `setting_title`「设置」(code0) 屏内两级 tap（中心→inset）达 `SettingActivity`；dump 成功且网格无任何 `setting_title` 节点 → **FAIL**（fallback 恒含 code0）；两次 tap 后仍未达（`tap_missed`）→ **FAIL**；dump 不可用 / 有 `setting_title` 但无「设置」文案（服务端 title 优先）/ 始终屏外 / 气泡·Mine 未达 → UNVERIFIED |
| setting_tabs / setting_play_default（step 21 默认 pane） | 左栏 `setting_tab_text` 四文案（播放设置/隐私设置/高级设置/分区管理）齐备 → PASS，dump 可用时缺 → **FAIL**（静态布局）；`setting_play_title`「播放设置」+「清晰度」→「跳过片头片尾」→「在线人数显示」**三行按 bounds top 升序且 bounds 完全屏内** → PASS（round-042 setting-skip-supplement 实测子序，`_play_rows_order`；初始 chip 选中态不硬编码），dump 可用且有可见文本但任一行缺失/乱序/屏外 → **FAIL**；dump 不可用 / 0 可见文本（通道盲态）→ UNVERIFIED |
| setting_privacy_state（step 21） | 切隐私 tab 后有界轮询（默认 ≤10s/`E2E_SETTING_PRIVACY_WAIT`）三终态任一 → PASS（detail 记 `kind=list\|retry\|empty`）：≥1 个 `privacy_item_label`（列表已加载）/ `setting_privacy_retry` 节点在场（错误态 GONE→VISIBLE 口径）/ `setting_privacy_status`「暂无数据」空态；轮询期间前台离开 `SettingActivity` → **FAIL**；超时仍无终态（前台仍在、dump 可用）→ UNVERIFIED（仍加载中）；dump 不可用 / tab 未切换 → UNVERIFIED |
| setting_advanced_label / setting_advanced_dialog / setting_advanced_keep（step 21） | `setting_advanced_title`「高级设置」+ `setting_advanced_label`「个性化推荐」齐备 → PASS，缺 → FAIL，dump 不可用/盲态 → UNVERIFIED；关闭确认：仅当前「开启」chip `selected=true` 时 tap `setting_advanced_chips` 内「关闭」chip（容器子树限定，禁与播放/隐私 chips 串位），有界轮询（≤`E2E_SETTING_DIALOG_WAIT`=5s）`alertTitle`「关闭个性化内容推荐」（兼容「关闭个性化内容显示」）+ `button1`「保持现状」/`button2`「关闭」rid 节点齐备 → PASS 并 tap「保持现状」取消（**绝不点 button2「关闭」**；button1 须完全屏内才 tap，屏外不 tap；tap 后 `_wait_fg` 未达 `SettingActivity` → keep UNVERIFIED），复 dump **先断言对话框消失（`_dialog_state==None`）**再校验「开启」仍 `selected=true` → `setting_advanced_keep` PASS（对话框仍在场 → FAIL，变 → FAIL；复 dump 无 chip → UNVERIFIED）；chip 缺失/屏外/已为关闭态/对话框未触发/高级 tab 未切换/上游前台不符 → `setting_advanced_dialog` **与** `setting_advanced_keep` 成对 UNVERIFIED（断言集不缺项；不硬失败、不改持久化） |
| setting_category_nav / setting_category_back（step 21） | tap 左栏「分区管理」`setting_tab_text`（屏内门控）后 ≤5s 前台 `RegionManageActivity` → PASS；tap 已发生未达 → **FAIL**；tab 缺失/屏外/dump 不可用 → UNVERIFIED；**任一未到达分支 `setting_category_back` 亦记 UNVERIFIED**（BACK 未执行，断言集不缺项）；到达后 BACK ≤5s 返回 `SettingActivity` → PASS，未回 → FAIL |
| playerlab_open（step 22 入口） | Mine `setting_title`「播放实验室」(code6) 屏内两级 tap（中心→inset）达 `PlayerLabActivity`；dump 成功且网格无任何 `setting_title` 节点 → **FAIL**（fallback 恒含 code6）；两次 tap 后仍未达（`tap_missed`）→ **FAIL**；dump 不可用 / 有 `setting_title` 但无「播放实验室」文案（服务端 title 优先）/ 始终屏外 / 气泡·Mine 未达 → UNVERIFIED |
| playerlab_rows（step 22） | 入口 dump 静态布局锚点：`player_lab_title`「播放实验室」+ `player_lab_item_label`「倍速」「4K」+ `reset_setting`「恢复默认配置」齐备 → PASS，dump 可用且有可见文本但缺任一 → **FAIL**；dump 不可用 / 0 可见文本（通道盲态）→ UNVERIFIED |
| playerlab_reset_initial / playerlab_toggle（step 22） | 入口先 tap 屏内 `reset_setting` 复位默认起点，复 dump 验前台仍 PlayerLabActivity **且**倍速「自动」`selected=true` → PASS；前台离开或 `selected=false` → **FAIL**；`selected` 不可判（chip 缺失/无 `selected` 属性）→ UNVERIFIED（默认态不可证，不假 PASS）；reset 缺失/屏外/复 dump 不可用 → UNVERIFIED，不 tap。倍速行「开启」chip 按 `player_lab_item_label`「倍速」后首个 `player_lab_item_chips` **子树限定**定位、屏内门控 tap 后复 dump：前台仍 PlayerLabActivity **且**「开启」`selected=true` → PASS；`selected=false`（tap 未命中/未选中）或前台离开 → **FAIL**；`selected` 不可判 → UNVERIFIED（detail 写清；仍进 BACK 轮询以脏对话框作间接证据）；chip 缺失/屏外 → UNVERIFIED 且脏对话框/重置/BACK 段成对 UNVERIFIED（未切换不装已切换） |
| playerlab_dirty_dialog / playerlab_dismissed（step 22） | tap「开启」后 BACK 有界轮询（≤`E2E_PLAYERLAB_DIALOG_WAIT`=5s）`alertTitle`「提示」+ `button1`「确定」/`button2`「重新设置」rid 节点齐备 → PASS；**单次 dump 失败不 break，继续轮询至 deadline**（首轮成功后失败不得误 FAIL），仅全程无成功 dump → UNVERIFIED；有成功 dump 但超时未弹 → **FAIL**（切换已实证应脏）；button2 屏内门控 tap「重新设置」后 `_wait_fg` 达 PlayerLabActivity 且**短轮询复 dump（≤3 次/约 ≤2s，首次无对话框即停，用最后一次成功 dump 裁决）先断言对话框消失** → PASS（对话框仍在场 → **FAIL**，不拿遮挡旧态假 PASS；button2 屏外/全程复 dump 不可用/前台不符 → UNVERIFIED） |
| playerlab_reset / playerlab_reset_back（step 22） | 「重新设置」留页后 tap 屏内 `reset_setting`，复 dump 验前台仍 PlayerLabActivity **且**倍速「自动」`selected=true` → PASS；前台离开或 `selected=false` → **FAIL**；`selected` 不可判 → UNVERIFIED（与 `playerlab_reset_initial` 同口径）；reset 后 BACK ≤5s 直接回 `MineActivity` 且复 dump 成功且无脏检查对话框 → PASS；复 dump 不可用 → UNVERIFIED（不假 PASS）；未回 Mine → **FAIL**，复 dump 仍见脏检查对话框 → **FAIL**（reset 应回到进入快照）；reset 未执行/复 dump 不可用（`_playerlab_tap_reset` 已记 `playerlab_reset` UNVERIFIED）→ `playerlab_reset_back` 亦记 UNVERIFIED（断言集不缺项） |
| watchlater_open（step 23） | `am start -W` 后 ≤5s 前台 `WatchLaterActivity` **且** 标题有界轮询（默认 ≤3s/`E2E_WATCHLATER_TITLE_WAIT`）内 dump 命中 `watch_later_title`「稍后再看」→ PASS；前台未达 → **FAIL**；轮询耗尽 dump 可用但标题缺失 → **FAIL**；`am start` 失败或 dump 不可用 → UNVERIFIED（直启仅页面级，Mine 容器按统一登录谓词（Cookie 或 TV 任一）+ count>0 才渲染，入口可达性不在判据内） |
| watchlater_state（step 23） | 有界轮询（默认 ≤10s）终态：列表（`card_root` 在场且 ≥1 个 `tv_title` 非空文案）/ 空（`state_text` 命中 `no_watch_later_data` 或 `not_login_watch_later` 逐字文案）/ 错误+重试（`retry_button` 在场且 `state_text` 含「加载失败」，uiautomator 排除 GONE 子树 → 在场 ⇔ 可见）任一 → PASS 并记 `kind=list\|empty\|error`；超时仍 loading（`state_progress`/`state_view` 在场）/ 未知 → **UNVERIFIED**（不假 PASS）；全程 dump 不可用 → UNVERIFIED |
| watchlater_back（step 23） | BACK ≤3s 回 `MainActivity` → PASS；未达则 `ensure_home` 冷启动归位后复查 → 仍未回 → **FAIL** |
| helpfeedback_open / helpfeedback_tabs（step 24） | Mine `setting_title`「帮助与反馈」(code11) 屏内两级 tap（中心→inset）达 `HelpFeedbackActivity` → PASS；dump 成功且网格无 `setting_title` / 两次 tap 后未达（`tap_missed`）→ **FAIL**；dump 不可用 / 服务端 title 未知 / 始终屏外 / 气泡·Mine 未达 → UNVERIFIED。tabs：有界轮询（`E2E_HELP_WAIT`=10s）至少一个屏内 `help_tab_title` 且前台仍为 HelpFeedbackActivity → PASS；轮询耗尽仍无 tab → **FAIL**；dump 不可用 / 前台离开 → UNVERIFIED |
| helpfeedback_type1 / helpfeedback_type1_switch（step 24） | 屏内 `help_tab_title`「快捷反馈」tap → **doc 异步有界轮询（默认 ≤10s/`E2E_HELP_DOC_WAIT`，每 `E2E_HELP_DOC_POLL`=1s）至 doc 非占位/非空**：`HelpPageLogic.feedbackCategories()` 6 分类文案精确全命中且逐项 bounds 宽 >0 且完全屏内（防 GridLayout 零宽回退）**且** doc 非占位（占位=`help_feedback_doc_empty`「暂无该分类的引导说明」，fetch 异步填充，**占位绝不算 PASS**）→ PASS（记录 doc 文本）；分类缺失/零宽/屏外或 doc 区域缺失 → **FAIL**；轮询超时 doc 仍占位/空 → **UNVERIFIED**；「快捷反馈」tab 缺失/不同（服务端驱动）→ UNVERIFIED 并跳过 type1 子段。切换：tap 屏内「音画不同步」→ 同口径轮询至 doc 变化或超时，doc 非占位/非空且与初选「播放卡顿」不同 → PASS；未变时复 dump 重定位重试 tap 一次再轮询，仍未变 → **FAIL**；轮询超时仍占位/空 → **UNVERIFIED**；doc 区域缺失 → **FAIL**；dump 不可用 / 分类节点缺失 → UNVERIFIED |
| helpfeedback_type3（step 24） | 屏内 `help_tab_title`「联系客服」tap → dump 后 **有界 swipe 上滚复 dump（至多 `E2E_KEFU_SCROLL_MAX`=6 次）**：前台仍 HelpFeedbackActivity **且** `help_kefu_qr_text`「扫码反馈问题」+ `help_kefu_qr` + `help_kefu_device_info` 文案含「设备型号：」「设备ID：」「MID：」「当前版本：」4 行，且三节点 bounds **完全屏内且宽高 ≥16px**（首屏 qr_text 仅露 4px、设备信息在折叠线下时滚动复 dump，`_kefu_missing` 屏内可见口径）→ PASS；滚动耗尽仍缺失/未屏内可见或前台离开 → **FAIL**；设备节点已屏内但标签文案不全 → **FAIL**（滚动无用）；「联系客服」tab 缺失/不同 → UNVERIFIED（不假 FAIL）；dump/滚动复 dump 不可用 → UNVERIFIED |
| mine_cookie_info（step 25） | 有界轮询（≤`E2E_MINE_COOKIE_WAIT`=6s）内 `info_bar` bounds 完全屏内 **且** `tv_uid` 文案匹配 `UID\s*\d+` → PASS；轮询耗尽 dump 可用但 `info_bar` 屏外或 `tv_uid` 裸「UID」无数字（兜底 mid≤0，数据未生效）→ **FAIL**；dump 不可用 → UNVERIFIED |
| mine_cookie_vip（step 25） | 轮询内 `vip_bar` bounds 完全屏内 **且** `vip_buy_btn` 文案非空 → PASS（`vip_bar` 初态 INVISIBLE 仍占布局、bounds 恒屏内，uiautomator 仅排除 GONE 子树，**仅 bounds 会假 PASS**；`vip_buy_btn` 布局无默认 text，仅 `applyVipBar` 成功才 set「立即开通」/「立即续费」，故非空文本是 VISIBLE 证据，不硬编码具体文案）；轮询耗尽仍不在场/屏外或 `vip_buy_btn` 文案为空 → **FAIL**；dump 不可用 → UNVERIFIED |
| mine_cookie_watchlater_container（step 25） | 轮询内 `container_watch_later`（初态 GONE，非空数据才 VISIBLE）在场且 bounds 完全屏内 → PASS；轮询耗尽仍缺席/屏外 → **FAIL**；dump 不可用 → UNVERIFIED |
| mine_cookie_favorite_container（step 25） | readiness 三件套就绪后**单独有界复 dump（默认 ≤`E2E_MINE_FAVORITE_WAIT`=6s）**：`container_favorite_v2` bounds 完全屏内 **且** `favorite_title_v2` 文案精确「我的收藏」且完全屏内 → PASS（round-032 实测 `[128,366][448,551]`/`[168,417][294,465]`，Σ`media_count`>0 才 VISIBLE）；有界复 dump 耗尽仍**缺席（GONE）→ UNVERIFIED**（缺席（可能无收藏/加载失败/未完成）：Σ`media_count`==0/0 收藏、收藏 API 加载失败、nav 无 mid 或未加载完均可能，非 App 坏；下游 nav/page/back 成对 UNVERIFIED 且跳过点击）；容器**在场但屏外/非法或标题文案/屏内判据不满足 → FAIL**，不 tap |
| mine_cookie_favorite_nav / mine_cookie_favorite_page（step 25） | 收藏容器在场屏内时中心 tap 后 ≤5s 前台 `FavActivity`（Manifest `.FavActivity`）→ PASS；tap 已发生未达 → **FAIL**，page/back 成对 UNVERIFIED（前台仍 Mine 时稍后再看段继续）。到达后**有界轮询 dump（默认 ≤`E2E_FAV_PAGE_WAIT`=9s，每 `E2E_FAV_PAGE_POLL`=1s，`loadFolders` 两跳异步才渲染夹列表）至 `_mine_fav_page_ok`**：`tv_page_title`「历史/收藏」屏内 **且** ≥1 个 `tv_folder_title` 非空文案屏内 → PASS（round-032 默认收藏夹/72 个内容 + 9 夹；不硬编码夹名/计数，仅左栏 tab 不算列表证据）；轮询耗尽仍无夹列表但 `histfav_state_text` 在场（空/错误态）→ **UNVERIFIED**；轮询耗尽且无状态文案 → **FAIL**；全程 dump 不可用 → UNVERIFIED |
| mine_cookie_favorite_back（step 25） | FavActivity BACK ≤3s 回 `MineActivity` → PASS，并复 dump 取 `container_watch_later` 新 bounds 再 tap；复 dump 失败时 `slog` 显式记录**回退旧 `wl_root` bounds**（不静默），watchlater 段仍按旧 bounds 屏内门控；未回 → **FAIL**，稍后再看 nav/state/back 与升级副文案成对 UNVERIFIED（清理回 Main）；导航未执行时亦记 UNVERIFIED（断言集不缺项） |
| mine_cookie_watchlater_nav / mine_cookie_watchlater_state（step 25） | 屏内 `container_watch_later` 中心 tap 后 ≤5s 前台 `WatchLaterActivity` → PASS；tap 已发生未达 → **FAIL**；容器不在场/屏外不 tap → nav UNVERIFIED。状态复用 step 23 `_watchlater_state` 有界轮询（≤10s）终态 list/empty/error → PASS 记 `kind`；超时仍 loading/未知 → **UNVERIFIED**；dump 不可用 → UNVERIFIED |
| mine_cookie_watchlater_back / mine_cookie_upgrade_prompt（step 25） | BACK ≤3s 回 `MineActivity` → PASS；未回 → **FAIL**。回 Mine 后 `tv_prompt` 命中「已是最新版本」/「有新版本」→ PASS；屏外时逐发 DPAD_DOWN+复 dump 至多 12 次（命中或 `tv_prompt` 已屏内即停）仍缺失 → **UNVERIFIED**（可选断言，不假 FAIL）；未回 Mine / dump 不可用 → UNVERIFIED |
| danmaku_more_row / danmaku_more_toggle / danmaku_more_hint / danmaku_more_restore / danmaku_more_back（step 26） | 二级面板行文案口径（`_panel_rows`：右缘锚定 `left >= 880/1280*w` 且 `80/720*h <= top <= 500/720*h`（按分辨率缩放，排除屏下 HUD「分享」/时间等污染行）文本节点按 top 聚类、标题行排除，面板行程序化无 rid）：901「弹幕开关」**第二位**（首行 906「进度显示」）且行值「开启」/「关闭」之一、bounds 完全屏内 → `danmaku_more_row` PASS；dump 可用但无 901 行/位置或值不符 → **FAIL**（round-036 `danmaku-901-supplement.md` 6/6 实测存在，非 UNVERIFIED）；901 行屏外 → UNVERIFIED 不切换。切换（DOWN×dump idx + DPAD_CENTER，短 settle 立即截图+复 dump）：行值翻转 → `danmaku_more_toggle` PASS，未翻转 → **FAIL**（不再盲发切回键，`danmaku_more_restore` 成对 UNVERIFIED）；行值已翻转且 `tv_player_hint` 含与翻转方向一致的「弹幕已关」（初始开启）/「弹幕已开」（初始关闭）→ `danmaku_more_hint` PASS；首 dump 未命中时在 1600ms 窗口内 ~200ms 间隔轮询至多 5 次（共 6 次 dump）、任一次命中即 PASS；轮询耗尽时以切换前 `logcat -c` 清 buffer 后的 `BiliTV.Player` `danmaku toggled: off|on` 末条方向兜底（与翻转一致即 PASS，历史条目不作证），**仍无方向一致条目或未翻转 → UNVERIFIED**（1600ms 淡出、dump 时序敏感；hint 不与翻转脱钩，轮询命中亦要求 901 行值仍为翻转后值）。切回后行值恢复原值 → `danmaku_more_restore` PASS，否则 FAIL；四发 BACK ≤3s 回 `MainActivity` → `danmaku_more_back` PASS，否则 FAIL。入口未达/菜单未唤出/dump 不可用/开面板 D-pad 导航焦点未落 `btn_menu_settings` → 五项 UNVERIFIED（不盲发 CENTER） |
| region:软键盘 | 键区 stddev ≥ 1.5（dump 键位包围盒优先，回退设计区×scale） |
| logcat_probe | 注入唯一 tag → 读回成功（阳性对照；失败 → 日志类断言降级，不构成「无 FATAL」证据） |
| search_input_onscreen | ENTER 前 dump 验证 keyword 上屏：**只认 search_text（R.id.search_text）/EditText 输入节点**含关键词——任意节点兜底已废（历史/热搜/联想等页面文案含 'mv' 会对空输入框假 PASS）；输入节点存在但无关键词 → FAIL（输入链路未生效）；dump 无输入节点锚点 → UNVERIFIED（不可证，不拿页面其它文本作证据）；dump 不可用 → UNVERIFIED |
| content_type_vod_form / menu_vod_form | 播放器菜单形态判别（applyMenuVisibilityForContent 源码口径，**rid 判据**）：先经唤出多轮时序确认菜单可见（菜单容器 rid 在场），VOD 专属项 rid（btn_menu_next/btn_menu_speed）在场且无直播项 rid（btn_menu_live_square 等）→ PASS；直播形态 → UNVERIFIED（本步 VOD 语境不成立）；页面标题/简介文案不构成形态证据；菜单未唤出/标记冲突缺失/dump 不可用 → UNVERIFIED |
| exit_dialog_residue | 步骤开头弹窗查杀：取消重试（≤2 轮）后弹窗仍在 → 该步显式 UNVERIFIED 中止（不发导航按键，避免把弹窗误判为页面异常） |
| back_precondition / back_go_top_official / exit_dialog（step 17） | 官方两段 BACK 语义：`17-pre` dump 先判起始焦点（顶栏可聚焦根 `tab_item`/`region_tab`/`bubble`/`bubble_server`/`bubble_marketing`——仅 `MainActivity.isFocusInTopChrome()` 的 `tabScroll`/`bubbleList` 容器内 focusable 根；子 TextView `tab_title`/`bubble_text` 非 focusable 永不持焦，内容区左竖 tab `follow_tab_root` 不在顶栏容器 vs 内容区如 `row_card_root`）与无弹窗残留（残留/dump 不可用 → 三项成对 UNVERIFIED 中止，不发 BACK）；内容区路径首 BACK 断言 `back_go_top_official`（`17-after-go2top` dump 无 `exit_cancel`/`exit_confirm` 与「取消/确定」且 focused 落顶栏；首 BACK 已弹窗或焦点未落顶栏 → FAIL，dump 不可用 → go2Top/exit_dialog 成对 UNVERIFIED 且不盲发第二 BACK，仅保留 no_new_crash），第二 BACK 走弹窗段；顶栏路径首 BACK 直接走弹窗段（不记 go2Top 断言）。弹窗段 `exit_dialog` 沿用双 id 或「取消\|确定」文案判据 |

## 前台污染守卫

每步开始前（00 除外）与每步结束后校验前台包名 == `com.wintersold1er.bilitv`
（mCurrentFocus 优先、topResumedActivity/mFocusedApp 兜底；首采不符 2s 后复采防转场误伤；
dumpsys 无信号 → WARN 放行）。被外部 App 抢占 → 本轮 `INVALID_CONTAMINATED` 中止
（退出码 3）：写 `ROUND_STATUS` + `evidence/contamination-guard.txt`，**不反抢、不重试、
不再发按键**，已跑步骤部分结果仅供参考。

## 设备独占锁（H1，防并发污染根因）

整轮入口获取基于 serial 的 `flock` 独占锁（`/tmp/emulator-e2e-<serial>.lock`，
默认非阻塞，`E2E_LOCK_WAIT_S` 可设短等待）：同一设备的第二个巡检实例在锁被持有
期间启动 → **退出码 2 明确报错「设备被其它巡检占用」，绝不并发跑**。锁贯穿整轮，
正常结束显式释放；进程崩溃/被 kill 时 OS 随 fd 回收自动释放，无死锁风险。
背景：round-001-draft 与另一冒烟进程并发在 emulator-5556 互相污染（前台守卫只看
包名，对同包并发全盲），是草稿轮 00–10 多数异常的第一根因。锁路径写入
summary.json `device_lock` 字段（并发感知元数据）。

## 证据结构（--out 轮次目录）

```
<out>/
├── screenshots/NN-slug[-variant].png   每步/关键状态截图（播放步含 -2 第二帧）
├── dumps/NN-*.xml                      uiautomator dump（含 *-exitdlg 弹窗守卫采样）
├── logs/NN-slug.log                    每步设备操作转录
├── asserts/NN-slug.asserts.tsv         每步断言明细（id \t verdict \t detail）
├── evidence/                           00 体检/APK 留档与 sha256/logcat 探测/dropbox 基线/
│                                       metrics 基线与快照/logcat 切片/污染现场
├── run.log                             全程驱动日志
├── results.jsonl                       每步一条 JSON（流式追加）
├── summary.json / summary.tsv          汇总（summary.json 含 defects 数组）
├── defects.json / defects.md           缺陷条目（App 缺陷与工具/环境问题分节；is_new 标记）
└── ROUND_STATUS                        仅污染中止时存在（INVALID_CONTAMINATED + 位置）
```

stdout 协议：每步 `RESULT\tround=...\tstep=...\tverdict=...`；正常轮末
`SUMMARY\tround=...\tPASS=..\tFAIL=..\tUNVERIFIED=..\toverall=...`；有新增缺陷时
`NEW_DEFECTS n=..` + 逐条 `NEW_DEFECT\t...`；污染轮无 SUMMARY，只有
`ROUND_STATUS\tround=...\tstatus=INVALID_CONTAMINATED\tstep=..`。

## 环境变量（均有默认值）

`E2E_HOME_WAIT=5` · `E2E_SEARCH_WAIT=5` · `E2E_PLAYER_WAIT=20` · `E2E_HOME_DATA_WAIT=8` ·
`E2E_DIFF_PAGE=2.0` · `E2E_DIFF_SEARCH=1.5` · `E2E_REGION_STD_MIN=1.5` ·
`E2E_METRICS_SETTLE_S=15` · `E2E_METRICS_ATTEMPTS=3` · `E2E_SEARCH_QUERY=mv` ·
`E2E_DIRTY_KEYWORDS='INSTRUMENT|instrLog|instrument4003|FAULT-INJECT'` ·
`E2E_LOCK_WAIT_S=0`（设备锁争用短等待，0=非阻塞） · `E2E_PLAYBACK_RETRY_WAIT=5` /
`E2E_PLAYBACK_RETRY_ATTEMPTS=2`（播放黑帧加载态短重试） · `E2E_LIVE_PLAY_WAIT=12` /
`E2E_PLAYER_MENU_WAIT=8`（直播起播/菜单步起播等待）
`E2E_WATCHLATER_WAIT=10` / `E2E_WATCHLATER_POLL=1.0`（23 稍后再看状态终态轮询）·
`E2E_SETTING_PRIVACY_WAIT=10` / `E2E_SETTING_PRIVACY_POLL=1.0`（21 隐私 pane 终态轮询）·
`E2E_SETTING_DIALOG_WAIT=5` / `E2E_SETTING_DIALOG_POLL=0.5`（21 关闭确认对话框轮询）·
`E2E_MENU_KEEPALIVE_INTERVAL=1.0`（13/14 菜单捕获保活键间隔，秒；硬约束 0 < 值 < 3.0：
≤0 会使 Event.wait 立即返回、adb 往返速度高频发 DPAD_UP 洪泛干扰 dump，≥3.0（=菜单
自动隐藏延时）首个保活键必晚于自动隐藏、保活失效——非法值 import 即 RoundError/
ValueError fail-fast；0 < 值 < 0.1 软下限仅 WARN 不拒绝）

## 安全红线（工具已内置；人工复跑同样遵守）

- **只操作 `emulator-5556`**；所有 adb 命令强制 `-s`；serial 校验在构造层硬拒绝其它值。
- **绝不发送 POWER(26)/任何待机键**（keycode 层黑名单硬拒绝）；不 `adb kill-server`。
- **绝不卸载 App / pm clear / 清数据**——模拟器登录态（uname=lsCoco）不可恢复。
- **绝不点「退出登录」**（首页用户卡 `btn_logout`；MineActivity 无登出钮）与退出弹窗**「确定」**（exit_confirm）；
  04 个人中心全程禁 OK/CENTER；09 分区管理只读；18 登录页只切模式看面板，绝不点登录/发码/退出；
  21 设置页只读核对：不改播放/隐私/个性化开关，不点关闭确认对话框「关闭」按钮（仅「保持现状」取消），不触注销；
  23 稍后再看直启只读：不点卡片、不点重试；24 帮助与反馈只切展示面板：点分类/tab 只换引导文案/客服展示，绝不提交反馈、不触登录/退出。
- 报告中不泄露 token/SESSDATA/cookie 明文（登录态只查键名与 uname）。

## 已知局限（如实记录）

- 03 气泡「历史/收藏」在当前服务端数据下不存在 → 恒 UNVERIFIED（数据态，非缺陷）；
  若未来气泡行回到静态兜底分支才会真实进入。
- 04/15/16 `info_bar`/`vip_bar`/容器行均数据 gating：未登录时 `vip_bar` 与三大容器
  恒不可见（官方未登录态）、`info_bar` 须等 `loadData` 回调 `showInfoBar`——断言只
  硬认恒在的 `settings_title`/`setting_rv`/网格项，`info_bar` 缺席时复 dump
  一次（`04-mine-info-retry`）**仅记日志**（在场不等于可见，复 dump 仍无
  **不记 UNVERIFIED、不作断言**）、`vip_bar` 只记日志；15/16 关于项文案取「关于」（fallback）或
  「关于我们」（服务端 title 优先），二者皆认。
- 10/11 直播广场为 harness 直启（`am start -W`），官方 UI 入口仅历史 isLive
  数据分支（数据不可控）——页面级断言有效，入口可达性不在本轮证实范围；
  直启成功（rc=0）≠ 到达，仍以 fg/页面专属 rid 双确认门控选卡。
- 11 直播卡片选择限定 `live_square_body` 子树内 clickable `card_root`（源码级锚点，
  非旧「右侧启发式」）；卡片 tap 后 1s 轮询 fg ≤8s + 一次 re-dump 重试，仍未达
  PlayerActivity 判 UNVERIFIED 并留存 dump/截图/logcat 切片/任务栈，不以盲键成功
  冒充导航证实。
- 12–14「首页首卡」为推荐 feed 服务端数据（内容跨冷启动不确定，但推荐 tab 卡片
  均为 VOD 源）；进播放器后以菜单形态探针判别 VOD/直播语境，直播形态命中 →
  UNVERIFIED（不拿直播页当 VOD 测），不硬认「首卡必为某内容」。
- 13/14 菜单捕获靠保活键维持菜单可见（菜单 3s 自动隐藏，dump 单次实测 2–5s 不可
  控；round-001 教训：赌「<2s 窗口」三轮全 miss）。保活键 DPAD_UP 源码核实分两态
  （reviewer-8 修正，不得笼统称「恒纯焦点移动」）：menuVisible 期间落
  moveMenuFocusVertical 纯焦点移动（无点击/无 seek/不开面板/不收菜单）；菜单
  隐藏态 onKeyDown DPAD_UP 分支（PlayerActivity.java:5369-5381）调用 showMenu()
  重新唤出控制条——对保活属正向兜底（菜单被误收时下一发保活键重新唤出），
  非副作用键。**保活期间菜单焦点位置会逐轮上移**（moveMenuFocusVertical 边界
  不环绕，至多停在首行）——对 rid/text 断言与 btn_menu_settings 坐标 tap 无
  影响；若未来断言改为依赖初始焦点位置需重估。「DOWN→保活(截图+dump)→命中
  即停」循环 ≤attempts 轮兜底（默认 3，硬上限 10；≤0/非整数入口 RoundError），
  attempts 轮仍未命中按盲态保护分流（UNVERIFIED/FAIL）。
- 保活线程语义（reviewer-8）：保活键走 shr 结构化通道（Device.sh 只取 stdout
  会吞 rc/超时失败）——单次 adb 往返超时 2s（明确小于 join 宽限 5s），超时/
  rc≠0 判失败：循环 WARN（含尝试序号/成功数/原因）后停止，绝不把未送达计为
  成功；attempts 与 success 分开统计、带锁实时累加（主线程 join 超时不丢计数，
  计数行按读取时刻如实记录）；join 超时 → 二次宽限 + WARN（stop 已置位：至多
  一发在飞 tick 自然结束，返回后不再发新保活键；闭包默认参数绑定杜绝跨轮
  晚绑定泄漏）。interval/attempts 入口校验见「环境变量」节。
- 12/11 metrics 判据 0 条 ≠ 不健康（结算周期）；播放「正在动」以解码会话出现为证据下限。
- redroid/Android 13 实测 media.metrics buffer 以 audio.track/audio.focus 为主、无
  mediacodec 解码记录——此时播放证据下限为「播放会话类」（audio.* 且归因本 App），
  解码类字段存在时才升格为解码证据；两者皆无 → UNVERIFIED（不装作出解码证据）。
- 07 动态区（猜你想搜/大家都在搜）依赖搜索接口数据且两分区独立隐藏，已拆独立断言：
  任一分区缺席记该分区 UNVERIFIED，不误报 App FAIL。「猜你想搜」为数据驱动
  （`hot_guess.list` 为空即隐藏 → UNVERIFIED，非恒真）；hotwords 标题为官方
  本地 `title_hot_search`「大家都在搜」，服务端 `hotwords.title`「热门搜索」
  旧文案已废。进入搜索页后有界轮询（`07-search-wait`，≤9s/1s）等待动态区
  上屏再做最终 `07-search` 断言，超时/dump 不可用仍按 UNVERIFIED 口径裁决。
- uiautomator dump 偶发失败自动重试一次，仍失败 → 相关断言降级 UNVERIFIED。
- 污染守卫依赖 dumpsys 前台信号；红绿部署下若信号消失（空输出）按 WARN 放行，
  由步骤自身断言裁决——不产生假 PASS。
- 插桩关键字清单须与当前验证插桩标记同步（`E2E_DIRTY_KEYWORDS`）。

## host 自测命令

```bash
python3 -m py_compile tools/emulator-e2e/run_round.py tools/emulator-e2e/pngstat.py
python3 tools/emulator-e2e/pngstat.py --selftest    # 12/12（合成 PNG 断言栈）
python3 tools/emulator-e2e/run_round.py --selftest  # 541/541（几何/锚点/聚合/守卫/洁净扫描严格判据/
                                                   #  metrics 双形态解析与证据分级（含时间戳指纹/
                                                   #  无损 kv 往返）/命令通道语义/exit_code 同源/
                                                   #  known-defects 非空分支/
                                                   #  H1 设备锁争用与释放/H2 弹窗取消复验与 residue
                                                   #  中止/H3 菜单文案与形态判别/H4 加载态黑帧分流/
                                                   #  playing 态单帧瞬态补拍（补拍恢复 PASS/
                                                   #  补拍全 FAIL 维持 FAIL/两帧全 PASS 不补拍）/
                                                   #  H5 卡片未达留证/H6 VOD 形态探针/H7 切片命令/
                                                   #  H8 上屏校验/pidof 静默重试/
                                                   #  reviewer-5(R5) 五缺陷判别性用例：H1 同一 fh
                                                   #  重复释放/H4 重试轮 unknown→UNVERIFIED/H5·H12
                                                   #  单次 fg 门控（秒退·fg 变空不 PASS）/H6 rid 口径
                                                   #  形态与菜单锚点（标题污染不 PASS）/H8 空输入框
                                                   #  +页面含关键词不假 PASS——全部经旧缺陷回填验证
                                                   #  可判别（回填即 BAD）/
                                                   #  FakeDev 步骤级回归：dump 失败、底部截图失败、
                                                   #  动态分区数据态、step07 动态区轮询（命中即停/
                                                   #  猜你想搜 OR 标记/超时 UNVERIFIED）、11 步基线时序/
                                                   #  reviewer-8 三缺陷判别性用例：保活 shr 失败
                                                   #  语义(rc≠0/超时)/interval·attempts 校验
                                                   #  (0/负/≥3/非整数)/实时计数与 join 超时
                                                   #  生命周期——经回填判别（回填即 BAD）/
                                                   #  MineActivity 重构适配：step04 结构锚点/
                                                   #  旧覆盖页残留 FAIL/底部截图失败 UNVERIFIED、
                                                   #  10/11 直启入口与基线时序、15/16 关于/
                                                   #  协议真实导航与缺失 FAIL 负例、15 关于项
                                                    #  三级激活（中心→inset→焦点复 dump 校验
                                                    #  focused=关于 root 才 DPAD_CENTER 兜底/
                                                    #  焦点非关于 root 不发 CENTER/屏外按
                                                    #  bounds 方向 UP·DOWN 滚动/
                                                    #  三级均未达 UNVERIFIED）、
                                                   #  18 登录三模式面板逐切与未切 FAIL、
                                                   #  19 Phase 2 四入口全程 PASS 与网络诊断未达/
                                                   #  帮助缺标题/WebView 前台不符/网格空 FAIL 负例、
                                                   #  20 通知中心直启与 DPAD_RIGHT 切 Tab 及直启失败 UNVERIFIED、
                                                   #  21 SettingActivity 四 tab 全程 PASS（tabs/默认行/
                                                   #  隐私列表/高级对话框保持现状/分区往返）与设置未达
                                                   #  FAIL/缺 tab FAIL+后续 UNVERIFIED/隐私无终态 UNVERIFIED/分区未达 FAIL+back UNVERIFIED/隐私错误重试态 PASS/缺 tab 负例按
                                                   #  dump 消费序钉死（8 dump：nodlg/home/mine/play/隐私 tab/隐私 poll/高级 tab/
                                                   #  分区 tab → tabs+play_default FAIL、隐私 PASS、advanced label/dialog/keep 与
                                                   #  category nav/back 全 UNVERIFIED）/保持现状复 dump 对话框仍在 FAIL/button1
                                                   #  屏外不 tap+keep UNVERIFIED/_wait_fg 未达 keep UNVERIFIED 及 tab·chip 容器·
                                                   #  隐私分类·对话框 rid helper 判别 + 播放设置三行顺序（_play_rows_order：正常/缺跳过片头片尾 FAIL/乱序/屏外拒）与缺 skip 行 step21 负例、
                                                   #  22 PlayerLab 全程 PASS（open/rows/复位/倍速行子树 chip
                                                   #  (192,320) 非 4K 行/脏对话框/重新设置留页/reset/BACK 回
                                                   #  Mine，6 tap 无 OK/CENTER）与入口未达 FAIL/缺倍速行
                                                   #  FAIL/BACK 未弹框 FAIL/重新设置后对话框仍在 FAIL/
                                                   #  reset 后 BACK 未回 Mine·仍弹框 FAIL 及 chip 行子树·
                                                   #  selected·脏对话框 rid·rows_ok helper 判别）、26 hint logcat 兜底（_danmaku_logcat_match 末条方向/历史不作证 + dump 全 miss 但 logcat 方向一致 PASS、方向相反/无条目 UNVERIFIED）
```
