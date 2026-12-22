#!/usr/bin/env python3
"""Build verified official-parity triage backlog from hand-checked evidence.

Reads no external inputs except (optionally) the contract library for
--check validation. The ITEMS table below is the curated, code-verified
evidence set (every ``current`` file:line was read against the worktree at
triage time); this script only validates, sorts and renders it
deterministically into:

    docs/alignment/triage.jsonl   (machine-readable)
    docs/alignment/BACKLOG.md     (human-readable, priority-sorted)

Idempotent: re-running rewrites byte-identical output. No hardcoded
overrides, no heuristics over coverage suspect/missing -- items that could
not be confirmed are marked ``needs_verify`` with a reason instead of
being asserted as defects.

Usage:
    python3 tools/alignment/build_triage.py [--repo .] [--check]
"""

import argparse
import json
import sys
from pathlib import Path

SEVERITY_ORDER = {"P0": 0, "P1": 1, "P2": 2}
VALID_CATEGORIES = {
    "key_back_focus_scroll", "menu_entry", "menu_subpanel",
    "player_controls", "danmaku", "state_machine", "strings_ui",
    "pagination",
}
VALID_VERDICTS = {"missing", "mismatch", "needs_verify"}

# ---------------------------------------------------------------------------
# Curated, code-verified items. Fields:
#   id, category, page, title, contract_ids, official (evidence string),
#   current (file:line + verdict + note), verdict, severity,
#   fix, verify, notes (optional caveat / why not yet asserted)
# ---------------------------------------------------------------------------
ITEMS = [
    {
        "id": "TRI-01", "category": "key_back_focus_scroll", "page": "MainActivity",
        "title": "首页连按 UP 3 次（500ms 内）无「按【返回键】回到顶部」提示",
        "contract_ids": ["STR-000574", "BEH-000105"],
        "official": "decoded/res/values/strings.xml:478 main_scroll_to_top=按【返回键】回到顶部；"
                    "decoded/smali_classes5/.../ui/main/MainActivity.smali:481-486 W=3、X=0x1f4(500ms)；"
                    "dispatchKeyEvent keyCode 0x13(DPAD_UP)+ACTION_DOWN 分支（~3495-3630）计数 V，"
                    "达 W 且 MainFragment.i2() 时 TvToastHelper.showToastShort(getBackTip() ?: main_scroll_to_top)，重置 V。"
                    "全仓扫描：各页 getBackTip() 均返回 null（IMainPagerFragment$DefaultImpls:62-70），故统一回退此文案。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/MainActivity.java:1496-1514 "
                   "(dispatchKeyEvent 仅登出钮 UP 特殊处理)、1556-1603 (handleDirectionKey UP 链无计数/提示)；"
                   "grep 全 app/src/main 无 main_scroll_to_top / getBackTip 命中。",
        "verdict": "missing", "severity": "P0",
        "fix": "在 MainActivity 维护 upPressCount/lastUpAt（W=3、窗口 500ms）；UP ACTION_DOWN 计数，"
               "超窗重置为 1，达 3 时 Toast「按【返回键】回到顶部」并重置计数。仅在内容区持焦（非气泡/首行回 tab 链）"
               "触发，避免与既有 UP 焦点链冲突；抽纯函数 decideUpHint(count, elapsedMs) 供单测。",
        "verify": "单测：3 次 UP 间隔 <500ms 触发、间隔 >500ms 重置、达标后清零；真机：深层滚动后连按 UP×3 出现提示，"
                  "UP×2 无提示；BACK 回顶（TRI 已修）不受影响。",
    },
    {
        "id": "TRI-02", "category": "danmaku", "page": "PlayerActivity 弹幕设置 overlay",
        "title": "弹幕子菜单缺 5205「记忆弹幕开关状态」",
        "contract_ids": ["MENU-000775"],
        "official": "decoded/assets/menu_v2_default.json: no_feed_live / projection / common_live_v2 等 15 页 "
                    "弹幕设置(52) button 组首项 5205 记忆弹幕开关状态（contracts_menu 抽取自该 json）。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java:385 "
                   "(danmakuEnabled 仅会话字段，默认 true)、412 (DM_SET_SWITCH 注释「会话态」)、"
                   "6555-6625 (initDanmakuSettingsOverlay 六组无记忆开关项)；Prefs.java 无弹幕开关持久化键。",
        "verdict": "missing", "severity": "P0",
        "fix": "新增 Prefs 键 dm_remember_switch（默认待核：官方默认语义需 smali 核）与 dm_switch_persisted；"
               "overlay 首组加 checkbox「记忆弹幕开关状态」；开则 onCreate/onNewIntent 从 Prefs 恢复 danmakuEnabled 并落盘每次切换，关则恒 true。",
        "verify": "单测：开记忆→关弹幕→重进播放器保持关；关记忆→重进恢复默认。overlay 焦点链顺序与官方 button 组一致。",
        "notes": "默认开启/关闭状态官方未在 menu json 标注，需 smali/实测确认后定默认值，故默认值部分 needs_verify。",
    },
    {
        "id": "TRI-03", "category": "danmaku", "page": "PlayerActivity 弹幕设置 overlay",
        "title": "弹幕子菜单缺 5206「底部字幕区域防挡」",
        "contract_ids": ["MENU-000780"],
        "official": "decoded/assets/menu_v2_default.json: 弹幕设置(52) button 组含 5206 底部字幕区域防挡 "
                    "（no_feed_live/projection/common_live_v2/no_detail_common_v159* 等；common_ugc 例外无此项）。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java:6555-6625 "
                   "(overlay 六组：开关/不透明度/字号/显示区域/速度/类型，无防挡项)；DanmakuView 无对应 API（待核）。",
        "verdict": "missing", "severity": "P0",
        "fix": "overlay 增「底部字幕区域防挡」开关（Prefs 键 dm_bottom_avoid）；开启时 DanmakuView 底部弹幕轨道避让字幕/控制条安全区。",
        "verify": "单测：开关持久化与 DanmakuView 轨道计算；真机：开/关对比底部弹幕是否压住字幕行。",
        "notes": "DanmakuView 轨道实现细节未逐行核（仅确认 overlay 无入口）；若 DanmakuView 无轨道概念，修复需先补轨道避让能力。",
    },
    {
        "id": "TRI-04", "category": "menu_subpanel", "page": "PlayerActivity / PlayerSettingsPanel",
        "title": "「更多」(9) 子面板整体缺失：906 进度显示 / 902 视频信息 / 911 在线人数显示无入口",
        "contract_ids": [],
        "official": "decoded/assets/menu_v2_default.json: 全部页 9 更多 button 组含 906 进度显示、902 视频信息、911 在线人数显示 "
                    "（如 no_detail_common_v159 第 7 行：906/902/903/907/908/910/911）。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/PlayerSettingsPanel.java:63-68 "
                   "(ROW_LABEL_RES 5 行含「更多」)、216-251 (adjust case 4 注释「无子页定义，OK 亦无附加动作」)；"
                   "grep 全 app/src/main 无「进度显示」「在线人数显示」命中。902/911 所需数据已存在："
                   "PlayerActivity:2933/4114 在线人数拉取、upperMid 视频信息填充。",
        "verdict": "missing", "severity": "P0",
        "fix": "将设置面板「更多」行改为可打开二级面板（906/902/903/907/908/910/911 顺序同官方），"
               "先落地 906（进度条显隐开关）、911（顶栏在线人数显隐开关，复用已有拉取）、902（视频信息浮层，复用 upperMid 数据）；"
               "903/907/908/910 见 TRI-19~22。",
        "verify": "单测：二级面板行序/开关持久化；真机：打开更多→切 911 顶栏人数行即时隐藏/恢复、906 进度行显隐。",
    },
    {
        "id": "TRI-05", "category": "menu_subpanel", "page": "PlayerActivity 播放器菜单",
        "title": "音量均衡(49) 子面板缺失：影音模式(492) / 标准模式(491) / 关闭(490)",
        "contract_ids": [],
        "official": "decoded/assets/menu_v2_default.json: 49 音量均衡 button 组 = 492 影音模式、491 标准模式、490 关闭 "
                    "（feed_ad_ogv/common_ugc/no_detail_common_v159* 等）；910 音量均衡亦在「更多」组出现。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/PlayerSettingsPanel.java:60-68 "
                   "(MAIN_ROWS=5 行：播放方式/弹幕设置/线路/长按OK/更多，无音量均衡)；"
                   "grep 全 app/src/main 无「音量均衡」「影音模式」命中。",
        "verdict": "missing", "severity": "P0",
        "fix": "在设置面板或「更多」二级面板增音量均衡行（491/492/490 三档互斥），映射到 ExoPlayer 音频处理（LoudnessEnhancer/VolumeNormalizer 待核）；"
               "若 ExoPlayer 栈无可用均衡器，先做持久化占位开关并标注能力缺口，不做假按钮。",
        "verify": "单测：三档互斥与持久化；真机：切档后音量曲线变化（或明确记录能力缺口并移除入口）。",
    },
    {
        "id": "TRI-06", "category": "menu_entry", "page": "PlayerActivity 播放器菜单",
        "title": "举报(47) 入口缺失",
        "contract_ids": [],
        "official": "decoded/assets/menu_v2_default.json: common_live_v2/common_live_v2_square/no_feed_live 等页行尾 47 举报 "
                    "（common_live_v2 第 4 行）。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java:7467-7468 "
                   "(注释已登记：官方行尾 47 举报「当前无举报面板实现，仅登记缺口」)；grep 全 app 无举报面板/端点。",
        "verdict": "missing", "severity": "P0",
        "fix": "先核官方举报提交端点与字段（smali/接口）；有端点则加举报面板（原因列表+提交），无则保留缺口登记并在 TRI 中标注阻塞原因。",
        "verify": "端点核实后：单测提交参数构造；真机：打开举报→选原因→提交成功提示。",
        "notes": "端点未核，修复前需先做接口取证；不要凭空造假举报入口。",
    },
    {
        "id": "TRI-07", "category": "menu_entry", "page": "PlayerActivity 底栏行1",
        "title": "「不感兴趣」(34) 底栏入口缺失（行1 官方 6 项仅 5 项）",
        "contract_ids": [],
        "official": "decoded/assets/menu_v2_default.json: 底栏行1 序 35 弹幕 / 26 点赞 / 34 不感兴趣 / 28 收藏 / 27 投币 / 44 分享 "
                    "（no_detail_common_v159* / feed_ad_* 等）。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java:549-551, 582-584 "
                   "(行1 注释「不感兴趣暂缺，因无 BiliClient 写端点」)；activity_player.xml 行1 仅 5 个按钮。",
        "verdict": "missing", "severity": "P0",
        "fix": "核 BiliClient 是否已有 dislike/feedback 写端点（/x/feed/dislike 等）；有则在点赞与收藏之间插入按钮并接写端点，"
               "无则先补端点取证再落地。",
        "verify": "单测：写端点参数与成功判据；真机：点不感兴趣后该视频不再出现于推荐（或官方等价反馈）。",
    },
    {
        "id": "TRI-08", "category": "menu_subpanel", "page": "PlayerSettingsPanel 播放方式",
        "title": "播放方式(25) 仅「自动连播」二值，缺「单集循环」(2503)",
        "contract_ids": [],
        "official": "decoded/assets/menu_v2_default.json: 25 播放方式 button 组 = 2501 自动连播 / 2503 单集循环（24 页）。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/PlayerSettingsPanel.java:216-225 "
                   "(case 0 仅 autoNext 布尔取反)、362-371 (rowValueRes 仅自动连播/单集两文案)；"
                   "grep 无「单集循环」命中（「单集」仅出现在 rowValueRes 的非连播文案语境）。",
        "verdict": "missing", "severity": "P1",
        "fix": "播放方式改为三态：自动连播 / 单集循环 / 单集（不连播）；单集循环时播完 seek(0) 重播而非 next。",
        "verify": "单测：三态切换与持久化；真机：单集循环播完重播、自动连播播完切下一集。",
    },
    {
        "id": "TRI-09", "category": "menu_entry", "page": "PlayerActivity 播放器菜单",
        "title": "「视频同款」(53) 入口缺失",
        "contract_ids": [],
        "official": "decoded/assets/menu_v2_default.json: 53 视频同款 出现于 detail_common_v159*（行0）/ feed_ad_ugc / no_detail_common_ad_v177。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java:549-584 "
                   "(行1/行2 菜单枚举无 53)；grep 全 app/src/main 无「视频同款」命中。",
        "verdict": "missing", "severity": "P1",
        "fix": "核 53 的官方打开行为（同款商品浮层/跳转）；有数据端点则加行1 按钮打开同款列表，否则登记能力缺口。",
        "verify": "端点核实后：单测同款列表解析；真机：点视频同款打开列表、BACK 返回。",
        "notes": "官方 53 打开后的页面形态未取证，先核 smali/接口再定实现形态。",
    },
    {
        "id": "TRI-10", "category": "menu_entry", "page": "PlayerActivity 播放器菜单",
        "title": "「去看原片」(39) 入口缺失",
        "contract_ids": [],
        "official": "decoded/assets/menu_v2_default.json: 39 去看原片 出现于 no_detail_common_v159*（行0, line=2）。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java:549-584 "
                   "(菜单枚举无 39)；grep 全 app/src/main 无「去看原片」命中。",
        "verdict": "missing", "severity": "P1",
        "fix": "核 39 语义（转投原视频 bvid）；仅当内容带原片字段时显示入口，点击打开原片。",
        "verify": "单测：原片字段缺失时入口隐藏；真机：有原片内容时跳转原片。",
        "notes": "适用内容范围（仅投稿/转载）未核，先取证字段来源。",
    },
    {
        "id": "TRI-11", "category": "menu_entry", "page": "PlayerActivity 播放器菜单",
        "title": "「正在直播」(42) 入口缺失",
        "contract_ids": [],
        "official": "decoded/assets/menu_v2_default.json: 42 正在直播 出现于 no_detail_common_v159*（行0, line=2）/ no_detail_common_ad_v177。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java:549-584 "
                   "(菜单枚举无 42)；grep 全 app/src/main 无「正在直播」命中（仅 BiliClient 注释提及直播广场）。",
        "verdict": "missing", "severity": "P1",
        "fix": "核 42 语义（UP 主正在直播时跳转其直播间）；仅 UP 主有直播间且开播时显示入口。",
        "verify": "单测：开播状态门控；真机：UP 主开播时入口出现并跳转直播间。",
        "notes": "开播状态数据源未核，先取证。",
    },
    {
        "id": "TRI-12", "category": "menu_entry", "page": "PlayerActivity 播放器菜单",
        "title": "「听视频」(54) 入口缺失",
        "contract_ids": [],
        "official": "decoded/assets/menu_v2_default.json: 54 听视频 出现于 carousel 页（行0 附近）。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java:549-584 "
                   "(菜单枚举无 54)；grep 全 app/src/main 无「听视频」命中。",
        "verdict": "missing", "severity": "P1",
        "fix": "核 54 语义（音频模式/隐藏画面）；实现为仅音频播放 + 画面隐藏开关，BACK/再次点击恢复画面。",
        "verify": "单测：音频模式状态切换；真机：听视频后画面隐藏音频继续，退出恢复。",
        "notes": "官方 54 是否屏蔽画面未取证，先核 smali。",
    },
    {
        "id": "TRI-13", "category": "menu_entry", "page": "PlayerActivity 播放器菜单",
        "title": "「播放列表」(33) 入口缺失",
        "contract_ids": [],
        "official": "decoded/assets/menu_v2_default.json: 33 播放列表 出现于 carousel 页 L1 tab #5。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java:549-584 "
                   "(菜单枚举无 33)；grep 无播放列表面板实现（仅注释提及）。",
        "verdict": "missing", "severity": "P1",
        "fix": "核 33 打开形态（当前队列列表）；复用选集/分集面板数据打开队列浮层。",
        "verify": "真机：打开播放列表→选中切换→BACK 回播放器。",
        "notes": "队列数据来源未核，先取证。",
    },
    {
        "id": "TRI-14", "category": "menu_entry", "page": "PlayerActivity 播放器菜单",
        "title": "「多视角切换」(15) 入口缺失",
        "contract_ids": [],
        "official": "decoded/assets/menu_v2_default.json: 15 多视角切换 出现于 carousel 页 L1（PGC 多视角内容）。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java:549-584 "
                   "(菜单枚举无 15)；grep 全 app/src/main 无「多视角」命中。",
        "verdict": "missing", "severity": "P1",
        "fix": "核多视角数据（aid/cid 多路）；仅多视角内容显示入口，点击切换视角并重播。",
        "verify": "单测：多视角列表解析与门控；真机：切换视角后画面与 cid 变化。",
        "notes": "多视角端点未核，先取证；非多视角内容不得显示入口。",
    },
    {
        "id": "TRI-15", "category": "menu_entry", "page": "PlayerActivity 播放器菜单",
        "title": "「为TA充电」(59) 入口缺失",
        "contract_ids": [],
        "official": "decoded/assets/menu_v2_default.json: 59 为TA充电 出现于 no_detail_common_v159_ugc / detail_common_v159_ugc（行0）。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java:549-584 "
                   "(菜单枚举无 59)；grep 全 app/src/main 无「为TA充电」命中。",
        "verdict": "missing", "severity": "P1",
        "fix": "核 59 打开形态（充电面板/支付）；TV 端支付链路未核前不做假入口，登记阻塞原因。",
        "verify": "支付链路核实后：单测面板状态机；真机：打开充电面板、BACK 返回。",
        "notes": "涉及支付，先核官方形态与支付通道；未核前不实现。",
    },
    {
        "id": "TRI-16", "category": "menu_subpanel", "page": "PlayerActivity「更多」子面板",
        "title": "「跳过片头片尾」(907) 缺失",
        "contract_ids": [],
        "official": "decoded/assets/menu_v2_default.json: 907 跳过片头片尾 出现于 feed_ad_ogv / no_detail_common_v159*「更多」组。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java:549-584 "
                   "(无 907)；BiliClient.java grep intro/ed_time 无片头片尾字段（待核 playurl 响应）。",
        "verdict": "needs_verify", "severity": "P1",
        "fix": "先核 playurl 响应是否带 intro/ed 时间段（官方 smali 取字段）；有则播到区间自动跳过并在设置中开关，无则登记缺口。",
        "verify": "端点核实后：单测区间判定；真机：播到片头自动跳过。",
        "notes": "数据来源未确认，标记待核而非断言缺失端点。",
    },
    {
        "id": "TRI-17", "category": "menu_subpanel", "page": "PlayerActivity「更多」子面板",
        "title": "「镜像播放」(908) 缺失",
        "contract_ids": [],
        "official": "decoded/assets/menu_v2_default.json: 908 镜像播放 出现于 projection / feed_ad_* / no_detail_common_v159*「更多」组。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java:549-584 "
                   "(无 908)；grep 全 app/src/main 无「镜像播放」命中；ExoPlayer 渲染层无镜像开关（待核）。",
        "verdict": "needs_verify", "severity": "P1",
        "fix": "先核镜像实现路径（SurfaceView scaleX=-1 或渲染器变换）；可行则在「更多」加开关，切换时翻转画面。",
        "verify": "真机：开镜像后画面左右翻转、关恢复；焦点/控制条不受影响。",
        "notes": "渲染层可行性未核，先取证再实现。",
    },
    {
        "id": "TRI-18", "category": "menu_subpanel", "page": "PlayerActivity「更多」子面板",
        "title": "「问题反馈」(903) 缺失",
        "contract_ids": [],
        "official": "decoded/assets/menu_v2_default.json: 903 问题反馈 在 33 页出现（「更多」组 button，含 child_view 的 5503 变体）。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java:549-584 "
                   "(无 903)；grep 全 app/src/main 无「问题反馈」命中。",
        "verdict": "needs_verify", "severity": "P1",
        "fix": "核 903 提交端点/表单字段；有端点则加反馈面板（分类+描述+提交），无则登记缺口。",
        "verify": "端点核实后：单测提交参数；真机：提交成功提示。",
        "notes": "端点未核，先取证。",
    },
    {
        "id": "TRI-19", "category": "danmaku", "page": "PlayerActivity 弹幕设置 overlay",
        "title": "弹幕子菜单行序与官方 button 组不一致（速度在官方第 2 位、app 在末组）",
        "contract_ids": [],
        "official": "decoded/assets/menu_v2_default.json: 弹幕设置 button 组序 = 5205 记忆弹幕开关状态、5201 滚动速度、"
                    "5202 字号大小、5203 不透明度、5204 显示区域、5206 底部字幕区域防挡。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java:6555-6625 "
                   "(overlay 组序：开关→不透明度→字号→显示区域→速度→类型屏蔽；速度不在第 2 位，且无 5205/5206)。",
        "verdict": "mismatch", "severity": "P1",
        "fix": "按官方 button 组序重排 overlay 组：记忆开关→滚动速度→字号→不透明度→显示区域→防挡；类型屏蔽（滚动/顶部/底部/彩色）为 app 既有能力，保留在末组并注明非官方 button 组。",
        "verify": "单测：overlay 组序与官方 button 组一致；真机：DPAD_DOWN 顺序与官方一致。",
    },
    {
        "id": "TRI-20", "category": "pagination", "page": "FeedPage / ChannelPage",
        "title": "加载更多无可见加载态（run-001/run-002 loading_seen=False）",
        "contract_ids": ["BEH-005363"],
        "official": "decoded/smali_classes5/.../dynamicview/LoadMoreHelper.smali:269-343 loadMore()→safeLoadData() "
                    "(hasMore && !isLoading 门控)；官方触底加载伴随加载指示（契约 focus_infinite_list 869 条）。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/FeedPage.java:549-566 (maybeLoadMore 仅 fetch(page+1)，"
                   "无 footer 加载指示)；ChannelPage.java:411-420 (同)；run-001 §4.1 与 run-002 §4 实证 loading_seen=False。",
        "verdict": "needs_verify", "severity": "P1",
        "fix": "先确认官方加载指示形态（footer spinner/文案）；再在 FeedPage/ChannelPage 触底请求期间显示 footer 加载态，失败保留现有 footer 错误态。",
        "verify": "单测：加载中门控不重复请求；真机：触底时 footer 出现加载态、完成后消失。",
        "notes": "官方加载指示具体形态未取证（smali 仅见 safeLoadData 门控），故标记待核。",
    },
    {
        "id": "TRI-21", "category": "key_back_focus_scroll", "page": "MainActivity",
        "title": "Main BACK 退出路径无 500ms 去抖（官方 onBackPressed 有 500ms 去抖 + 回选中 tab）",
        "contract_ids": ["BEH-005299"],
        "official": "decoded/smali_classes5/.../ui/main/MainActivity.smali:8394-8599 onBackPressed："
                    "ServerClock 与上次时间戳差 < 0x1f4(500ms) 去抖；ViewPager 当前项 != 选中 Tab 时 setCurrentItem(选中) "
                    "回选中 tab，一致才 t1() 退出流程。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/MainActivity.java:1770-1795 "
                   "(handleBackKeyExit 直接弹 ExitConfirmDialog，仅 isShowing 防重入，无去抖/回选中 tab 概念)；"
                   "grep 无 lastBack/debounce 命中。app 无 ViewPager，tab 切换即时切页，「回选中 tab」分支无对应场景。",
        "verdict": "needs_verify", "severity": "P2",
        "fix": "确认快速双按 BACK 是否会双弹/误退（isShowing 守卫已挡双弹）；如无可复现问题，登记为已由弹窗守卫等价覆盖并关闭；"
               "若有，补 500ms 去抖。",
        "verify": "真机：500ms 内连按 BACK×2 应只弹一次退出弹窗；连按间隔 >500ms 行为不变。",
        "notes": "app 架构无 ViewPager，官方回选中 tab 分支不适用；去抖价值取决于双弹复现，标记待核。",
    },
    {
        "id": "TRI-22", "category": "key_back_focus_scroll", "page": "PlayerActivity",
        "title": "播放器双按 BACK 退出窗口 3000ms 与官方 double_back_exit_play 窗口未核",
        "contract_ids": ["STR-000366"],
        "official": "decoded/res/values/strings.xml:266 double_back_exit_play=再次按返回键退出播放（文案已对齐）；"
                    "官方窗口时长需 smali 核（未取证）。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java:198 "
                   "(EXIT_BACK_HINT_WINDOW_MS = 3_000L)、8011-8019 (handleExitBackKey 窗口内再按 finish)。",
        "verdict": "needs_verify", "severity": "P2",
        "fix": "核官方播放器 BACK 退出窗口常量（smali 搜 double_back_exit_play 调用点）；不一致则对齐常量。",
        "verify": "单测：窗口内再按退出、窗口外仅提示；真机复核窗口边界。",
        "notes": "官方窗口未取证，当前 3000ms 不判定为缺陷。",
    },
    {
        "id": "TRI-23", "category": "key_back_focus_scroll", "page": "MainActivity 首页",
        "title": "首页 MENU 键无可见状态变化（run-001 F014）",
        "contract_ids": [],
        "official": "decoded/smali_classes5/.../ui/main/MainActivity.smali: dispatchKeyEvent 分支表含 0x4/0x8/0xa/0x13/0x14 "
                    "等，未见 0x82(KEYCODE_MENU) 分支（grep 无命中，待核其他分发点）。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/MainActivity.java: grep KEYCODE_MENU 无命中；"
                   "run-001 §5 MENU_KEY_PROBE:「MENU 键在首页 feed 上无可见状态变化」。",
        "verdict": "needs_verify", "severity": "P2",
        "fix": "先核官方 MENU 在 MainActivity 的真实行为（smali 全量搜 0x82）；若官方亦无处理，登记为已对齐；"
               "若有（打开菜单/设置），补分发。",
        "verify": "真机：首页按 MENU 前后状态对比官方预期。",
        "notes": "官方行为未取证，标记待核，不断言缺失。",
    },
    {
        "id": "TRI-24", "category": "key_back_focus_scroll", "page": "HistFavBase 历史/收藏",
        "title": "历史页深层滚动 BACK 直接 finish，无先回顶（官方各页 go2Top 模式）",
        "contract_ids": ["BEH-005299"],
        "official": "decoded/.../MainActivity.smali:3906-3940 焦点不在顶栏时 BACK 先 go2Top() 并消费；"
                    "各内容页均有 go2Top()（MainRecommendFragment:2113 等）。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/HistFavBase.java:229-235 "
                   "(onKeyDown 仅 MODE_FAV && inMediaLevel 时 BACK 关文件夹，其余 super→finish)；"
                   "历史页滚动到底后 BACK 未见回顶分支。",
        "verdict": "needs_verify", "severity": "P2",
        "fix": "确认官方历史/收藏页（MyTabFragment go2Top 候选 BEH-0053xx）BACK 语义；若先回顶，则 HistFavBase 补「非首行 BACK 先 scrollToPosition(0)+回顶焦点」。",
        "verify": "真机：历史页滚到底 BACK 先回顶、再按 BACK 才退出。",
        "notes": "官方 MyTabFragment 是否在 BACK 时回顶未逐行核，标记待核。",
    },
    {
        "id": "TRI-25", "category": "strings_ui", "page": "LoginActivity",
        "title": "官方登录方式（手机/密码/康佳通行证）未核：app 现仅 TV 扫码",
        "contract_ids": ["STR-000028", "STR-000030", "STR-000031"],
        "official": "decoded/res/values-zh-rCN/strings.xml:30-34 account_forget_button=忘记密码、"
                    "account_passport_button=康佳通行证登录、account_password_tip=请输入登录密码（登录页含账号密码模式）。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/LoginActivity.java:303-587 "
                   "(仅 TV 扫码二维码轮询状态机)；工作树 SmsAuthClient.java 已删除（git status D），"
                   "app 无账号密码登录入口。",
        "verdict": "needs_verify", "severity": "P2",
        "fix": "确认产品决策：TV 扫码-only 是否有意；若需对齐官方登录页，恢复账号密码模式（短信/密码）并接状态机。",
        "verify": "真机：登录页可切换扫码/账号密码两种模式，错误提示文案与官方 strings 一致。",
        "notes": "可能是有意产品裁剪（TV 扫码），需 Lead 确认范围后定性，标记待核。",
    },
    {
        "id": "TRI-26", "category": "pagination", "page": "FeedPage / ChannelPage / PgcPartitionPage",
        "title": "触底翻页无预取阈值：仅 lastVisible == 末位才加载（官方 prePosition 提前触发）",
        "contract_ids": ["BEH-005363"],
        "official": "decoded/smali_classes5/.../dynamicview/LoadMoreHelper.smali:269-320 loadMore()："
                    "position >= lastPagePosition - prePosition 时 safeLoadData()（提前 prePosition 个位置触发）。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/FeedPage.java:326-328 "
                   "(shouldLoadMore: lastVisible >= headerCount + itemCount - 1)、ChannelPage.java:411-420 "
                   "(last >= itemCount - 1)、PgcPartitionPage.java:215-223 (last >= itemCount - 1)，均无预取裕量。",
        "verdict": "mismatch", "severity": "P2",
        "fix": "引入 prefetchMargin（如 2-3 个位置），shouldLoadMore 判定改为 last >= itemCount - 1 - margin；"
               "保持 loading/done 门控不变，补单测边界。",
        "verify": "单测：边界位置（末位-margin 触发、更早不触发）；真机：滚动接近底部即开始加载而非触底才加载。",
    },
    {
        "id": "TRI-27", "category": "key_back_focus_scroll", "page": "FeedPage / ChannelPage / PgcPartitionPage",
        "title": "DPAD_DOWN 触底直达加载未实现：仅靠 RecyclerView 滚动监听",
        "contract_ids": ["BEH-005363"],
        "official": "decoded/smali_classes5/.../dynamicview/LoadMoreHelper.smali:347-383 dispatchKeyEvent()："
                    "ACTION_DOWN 且 keyCode==0x14(DPAD_DOWN) 直接 loadMore()（按键直达，不依赖滚动事件）。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/FeedPage.java:238-241 "
                   "(grid.addOnScrollListener → maybeLoadMore)、ChannelPage.java:271-274、PgcPartitionPage.java:207-210，"
                   "均无 DPAD_DOWN 按键直达分支。",
        "verdict": "needs_verify", "severity": "P2",
        "fix": "确认焦点已在末位且滚动无位移时 DOWN 是否仍能触发加载（实测）；若不能，在 PageController 层补 DPAD_DOWN→maybeLoadMore。",
        "verify": "真机：焦点停在末位连按 DOWN 持续追加页数；无重复请求（loading 门控）。",
        "notes": "滚动监听在多数情况下已覆盖按键滚动，价值取决于末位无位移场景，标记待核。",
    },
    {
        "id": "TRI-28", "category": "strings_ui", "page": "MainActivity",
        "title": "官方 back_left_side「按【返回键】回侧边列表」提示未实现（侧边列表语义待核）",
        "contract_ids": ["STR-000223"],
        "official": "decoded/res/values/strings.xml:115 back_left_side=按【返回键】回侧边列表；"
                    "coverage STR-000223 suspect（app 仅片段命中）。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/MainActivity.java:1707-1716 "
                   "(decideBackAction 四段：覆盖页/恢复 tab 行/回顶/退出，无侧边列表概念)；grep 无 back_left_side 命中。",
        "verdict": "needs_verify", "severity": "P2",
        "fix": "先核官方「侧边列表」对应页面（smali 搜 back_left_side 调用点）；若对应 app 已有侧栏（分区/我的），补提示；"
               "若无对应 UI，登记为不适用。",
        "verify": "取证后真机复核提示时机。",
        "notes": "侧边列表在 app 中的对应物未核，标记待核。",
    },
    {
        "id": "TRI-29", "category": "menu_entry", "page": "PlayerActivity 底栏行2",
        "title": "线路(14) 仅在设置面板行2，官方为底栏一级 tab",
        "contract_ids": [],
        "official": "decoded/assets/menu_v2_default.json: 14 线路 在多数页行0/行尾为一级 tab（如 no_detail_common_v159 第 6 行 tab、"
                    "common_live_v2 第 3 行 tab）。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/PlayerSettingsPanel.java:63-68 "
                   "(线路仅为设置面板第 3 行)；PlayerActivity.java:549-584 底栏行2 无线路按钮。",
        "verdict": "mismatch", "severity": "P1",
        "fix": "在底栏行2（或直播单行）增线路按钮，点击切换主/备线并复用 PlayerSettingsPanel.setLineIndex 持久化；"
               "设置面板行保留（双入口同源）。",
        "verify": "单测：底栏线路切换与设置面板行值一致；真机：底栏点线路即时切换。",
    },
    {
        "id": "TRI-30", "category": "menu_entry", "page": "PlayerActivity 底栏行1",
        "title": "弹幕开关(35) 状态文案与官方 checked/unchecked 语义未核",
        "contract_ids": [],
        "official": "decoded/assets/menu_v2_default.json: type 35 弹幕 含 icon/checked_icon 与 checked_toast=弹幕已开 / "
                    "unchecked_toast=弹幕已关；但 name_checked/name_unchecked 在不同页取值相反"
                    "（projection: checked=开启；no_feed_live: checked=关闭）。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java:7093-7094 "
                   "(tvMenuDmLabel 按 danmakuEnabled 显示 player_menu_dm_state_on/off)；"
                   "grep 全 app 无「弹幕已开」「弹幕已关」命中（toast 文案为 player_hint_danmaku_on/off）。",
        "verdict": "needs_verify", "severity": "P2",
        "fix": "先核官方 type 35 按钮的实际显示语义（是「当前状态」还是「点击后状态」）；对齐标签与切换 toast 文案（弹幕已开/弹幕已关）。",
        "verify": "真机：点弹幕按钮后标签与 toast 与官方语义一致。",
        "notes": "官方各页 checked/unchecked 取值自相矛盾，需 smali/实测定语义，标记待核。",
    },
    {
        "id": "TRI-31", "category": "menu_subpanel", "page": "PlayerActivity 播放方式",
        "title": "播放方式 2501「自动连播」勾选态/持久化语义未核",
        "contract_ids": [],
        "official": "decoded/assets/menu_v2_default.json: 25 播放方式 button 组 2501 自动连播 / 2503 单集循环（互斥单选）。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/PlayerSettingsPanel.java:216-225 "
                   "(case 0 autoNext 布尔取反，rowValueRes 显示自动连播/单集)；单集循环缺失见 TRI-08。",
        "verdict": "needs_verify", "severity": "P2",
        "fix": "随 TRI-08 三态改造一并核实：互斥单选、持久化键、播完行为；本条仅跟踪勾选态语义核实。",
        "verify": "单测：三态互斥；真机：切态后播完行为符合所选。",
        "notes": "与 TRI-08 同一改造，单独列出以免勾选态语义被遗漏。",
    },
    {
        "id": "TRI-32", "category": "key_back_focus_scroll", "page": "PlayerActivity",
        "title": "PlayerActivity DPAD_UP 唤起控制条/收起语义未核（与官方 MENU 长按唤条对照）",
        "contract_ids": [],
        "official": "decoded menu_v2_default.json 无按键语义；PlayerActivity MENU 长按 ≥500ms 唤起控制条为 app 既有行为"
                    "（MENU_LONG_PRESS_MS=500，PlayerActivity:155, 5419）。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java:4785, 5050, 5167 "
                   "(多处 DPAD_UP 分支：面板内回 tab、控制条唤起等)；官方 DPAD_UP 在播放器的完整路由未取证。",
        "verdict": "needs_verify", "severity": "P2",
        "fix": "先核官方 PlayerActivity dispatchKeyEvent 的 DPAD_UP 分支（smali 搜 0x13）；对照 app 分支表，补缺失分支。",
        "verify": "真机：控制条隐藏/可见两种状态下 UP 行为与官方一致。",
        "notes": "官方播放器按键路由未取证，标记待核。",
    },
    {
        "id": "TRI-33", "category": "menu_entry", "page": "PlayerActivity 直播菜单",
        "title": "直播「弹幕开关」(901) 与「更多」(46) 子面板未核：app 直播单行仅并入弹幕按钮",
        "contract_ids": [],
        "official": "decoded/assets/menu_v2_default.json: feed_live 行2 46 更多 → button 901 弹幕开关 / 903 问题反馈；"
                    "no_feed_live 行3 tab 901 弹幕开关。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java:556-562 "
                   "(直播形态 btnMenuDanmaku 并入行2，单行菜单)；grep 无直播 901/46 子面板实现。",
        "verdict": "needs_verify", "severity": "P2",
        "fix": "核直播形态下 901 是否为一级 tab 还是「更多」子项；若为子项，直播单行补「更多」入口打开 901/903 子面板。",
        "verify": "真机直播：更多→弹幕开关切换弹幕、问题反馈入口可见。",
        "notes": "直播菜单形态 app 已做单行合并，901/46 的层级需对照官方确认。",
    },
    {
        "id": "TRI-34", "category": "strings_ui", "page": "PlayerSettingsPanel",
        "title": "设置面板「更多」行 OK 键死行：确认无附加动作（应打开二级面板）",
        "contract_ids": [],
        "official": "decoded/assets/menu_v2_default.json: 9 更多 为一级 tab，展开 button 子组（906/902/903/907/908/910/911）。",
        "current": "app/src/main/java/com/wintersold1er/bilitv/PlayerSettingsPanel.java:206-215 "
                   "(onConfirm 仅 selectedRow==1 打开弹幕 overlay；adjust case 4 注释「OK 亦无附加动作」)。",
        "verdict": "missing", "severity": "P1",
        "fix": "随 TRI-04 改造：onConfirm 在 selectedRow==4 时打开「更多」二级面板，BACK 返回主面板并回焦「更多」行。",
        "verify": "单测：更多行 OK 打开二级面板、BACK 回焦；真机：焦点链 更多→子面板→更多 完整。",
        "notes": "与 TRI-04 同一改造；单独列出以便按行级验收。",
    },
]

TOP_N = 15


def validate(repo: Path) -> list[str]:
    errors = []
    seen = set()
    for item in ITEMS:
        if item["id"] in seen:
            errors.append(f"duplicate id {item['id']}")
        seen.add(item["id"])
        if item["severity"] not in SEVERITY_ORDER:
            errors.append(f"{item['id']}: bad severity {item['severity']}")
        if item["category"] not in VALID_CATEGORIES:
            errors.append(f"{item['id']}: bad category {item['category']}")
        if item["verdict"] not in VALID_VERDICTS:
            errors.append(f"{item['id']}: bad verdict {item['verdict']}")
        if item["verdict"] == "needs_verify" and not item.get("notes"):
            errors.append(f"{item['id']}: needs_verify requires notes")
        # current file:line existence: first token like app/...java:NNN
        head = item["current"].split(";", 1)[0].strip()
        if ":" in head:
            path, _, line = head.rpartition(":")
            if line.isdigit():
                f = repo / path
                if not f.is_file():
                    errors.append(f"{item['id']}: current file missing {path}")
                elif int(line) > len(f.read_text(errors='ignore').splitlines()):
                    errors.append(f"{item['id']}: current line {line} beyond {path}")
    if not (25 <= len(ITEMS) <= 50):
        errors.append(f"item count {len(ITEMS)} outside 25-50")
    return errors


def validate_contract_ids(repo: Path) -> list[str]:
    known = set()
    for name in ("contracts.jsonl", "contracts_behavior.jsonl", "contracts_menu.jsonl",
                 "contracts_strings.jsonl", "contracts_ui.jsonl"):
        p = repo / "docs/alignment" / name
        if p.is_file():
            for line in p.read_text(errors="ignore").splitlines():
                try:
                    known.add(json.loads(line)["contract_id"])
                except (json.JSONDecodeError, KeyError):
                    continue
    errors = []
    for item in ITEMS:
        for cid in item["contract_ids"]:
            if known and cid not in known:
                errors.append(f"{item['id']}: unknown contract_id {cid}")
    return errors


def sort_key(item):
    return (SEVERITY_ORDER[item["severity"]], item["id"])


def render_jsonl() -> str:
    return "".join(
        json.dumps(item, ensure_ascii=False, sort_keys=True) + "\n"
        for item in sorted(ITEMS, key=sort_key)
    )


def render_md() -> str:
    ordered = sorted(ITEMS, key=sort_key)
    by_sev = {s: [i for i in ordered if i["severity"] == s] for s in ("P0", "P1", "P2")}
    by_cat = {}
    for i in ordered:
        by_cat.setdefault(i["category"], []).append(i)
    by_verdict = {}
    for i in ordered:
        by_verdict[i["verdict"]] = by_verdict.get(i["verdict"], 0) + 1

    out = []
    out.append("# 官方对齐分诊待办（BACKLOG）")
    out.append("")
    out.append("> 由 `tools/alignment/build_triage.py` 生成（幂等）。每条均已对照当前工作树代码核验 "
               "`file:line`，官方证据来自 `docs/alignment/contracts_*.jsonl` 与 "
               "`/home/csy/Downloads/tv-bili/ibili-spec/decoded/` 一手资产。")
    out.append("> `needs_verify` 条目未确认的官方语义已在备注中说明，不当作确定缺陷。")
    out.append("> 已排除：worker-listback 已修的无限列表/BACK 回顶（MainActivity.decideBackAction 等）、"
               "Round0-4 已对齐项（退出弹窗默认焦点、播放器双按 BACK 提示文案、弹幕 overlay 六组、"
               "HistFav 文件夹 BACK、RegionManage 调整态 BACK 等）。")
    out.append("")
    out.append("## 统计")
    out.append("")
    out.append(f"- 待办总数：**{len(ordered)}**")
    for s in ("P0", "P1", "P2"):
        out.append(f"- {s}：**{len(by_sev[s])}**")
    out.append("- 判定分布：" + "、".join(f"{k} {v}" for k, v in sorted(by_verdict.items())))
    out.append("- 类别分布：" + "、".join(f"`{k}` {len(v)}" for k, v in sorted(by_cat.items())))
    out.append("")
    out.append("## Top 15 立即修")
    out.append("")
    for i in ordered[:TOP_N]:
        out.append(f"- **{i['id']} [{i['severity']}]** {i['title']}（{i['page']}）")
    out.append("")
    for sev in ("P0", "P1", "P2"):
        out.append(f"## {sev} 待办（{len(by_sev[sev])}）")
        out.append("")
        for i in by_sev[sev]:
            out.append(f"### {i['id']} {i['title']}")
            out.append("")
            out.append(f"- 类别：`{i['category']}` · 页面/组件：{i['page']} · 判定：`{i['verdict']}`")
            if i["contract_ids"]:
                out.append(f"- 契约：{', '.join('`' + c + '`' for c in i['contract_ids'])}")
            out.append(f"- 官方证据：{i['official']}")
            out.append(f"- 当前代码：{i['current']}")
            out.append(f"- 建议修复：{i['fix']}")
            out.append(f"- 验证方式：{i['verify']}")
            if i.get("notes"):
                out.append(f"- 备注：{i['notes']}")
            out.append("")
    return "\n".join(out).rstrip() + "\n"


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--repo", default=".")
    ap.add_argument("--check", action="store_true", help="validate only, write nothing")
    args = ap.parse_args()
    repo = Path(args.repo).resolve()
    errors = validate(repo) + validate_contract_ids(repo)
    if errors:
        for e in errors:
            print(f"ERROR: {e}", file=sys.stderr)
        return 1
    if args.check:
        print(f"OK: {len(ITEMS)} items validated")
        return 0
    out_dir = repo / "docs/alignment"
    out_dir.mkdir(parents=True, exist_ok=True)
    (out_dir / "triage.jsonl").write_text(render_jsonl(), encoding="utf-8")
    (out_dir / "BACKLOG.md").write_text(render_md(), encoding="utf-8")
    print(f"wrote {len(ITEMS)} items -> {out_dir / 'BACKLOG.md'}, {out_dir / 'triage.jsonl'}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
