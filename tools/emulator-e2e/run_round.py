#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""run_round.py — bilibili-tv redroid 模拟器端到端巡检轮驱动（tools/emulator-e2e/）。

语义承自 tools/tv-e2e/sweeps/sweep.sh（TCL 真机 18 步巡检：00 准备 + 01–17 功能面），
按 redroid 模拟器实测形态改写为自包含 Python 驱动（仅依赖 python3 + Pillow + numpy + adb）：

  * 只操作 --serial（默认且唯一允许 emulator-5556，Android 13 / 1280x720 / 240dpi）；
    传入其它值（含 emulator-5554）硬拒绝，退出码 2。所有 adb 调用强制 -s <serial>。
  * 几何全部动态推导：设计画布 1024x576，scale = min(W/1024, H/576)（1280x720 → 1.25），
    顶栏/tab 行/键盘区域过滤阈值按 scale 换算，绝不硬编码 1920x1080 坐标。
  * 证据通道（redroid 实测全部可用，仍逐个阳性对照探测后才依赖）：
    logcat / dropbox / media.metrics / uiautomator dump / screencap（播放中亦可拍真实画面，
    播放步截图留档 + 非黑断言，FAIL 优先帧判：任一帧黑即 FAIL、无 FAIL 任一非黑过、
    判据异常仅 UNVERIFIED——工具异常绝不伪装成 App 黑屏）。
  * 判定诚实铁律：断言未执行/证据不可得 → UNVERIFIED，绝不写 PASS；
    任一断言 FAIL → 步骤 FAIL；无 FAIL 有 UNVERIFIED → 步骤 UNVERIFIED；全 PASS → PASS。
  * 前台污染守卫：每步前（00 除外）与每步后校验前台包名 == 本 App；被外部 App 抢占
    → 本轮 INVALID_CONTAMINATED 中止（退出码 3），留证、不反抢、不再发按键。
  * 设备独占锁（H1）：整轮入口获取基于 serial 的 flock（/tmp/emulator-e2e-<serial>.lock），
    被占用 → 短等待后退出码 2 明确报错「设备被其它巡检占用」，绝不并发跑同一设备
    （round-001-draft 根因：两个 harness 实例同设备并发互相污染，guard 对同包并发全盲）。
  * 安全红线（内置，人工复跑同样遵守）：
      - 绝不发送 POWER(26)/任何待机键（keycode 层硬拒绝）；
      - 绝不点退出弹窗「确定」（exit_confirm）；覆盖页仅锚点 tap，不发 OK/CENTER；
      - 04 我的覆盖页 / 15 / 16 全程禁 OK/CENTER；09 分区管理只读禁 OK；17 弹窗禁 OK；
      - 不卸载 / 不 pm clear / 不清数据（模拟器登录态 uname=lsCoco 不可恢复）；
      - 不 adb kill-server；报告中不泄露 token/SESSDATA/cookie 明文。
  * 构建洁净性硬前提：00 步拉取已装 APK 解压扫描 dex/arsc/so 关键字
    （默认 INSTRUMENT|instrLog|instrument4003|FAULT-INJECT），命中 → DIRTY_BUILD 中止。

用法：
  python3 tools/emulator-e2e/run_round.py                       # 全量 22 步
  python3 tools/emulator-e2e/run_round.py --only 00,01,07       # 指定步骤（--only 非 00 时自动补跑 00）
  python3 tools/emulator-e2e/run_round.py --list                # 步骤计划（不碰设备）
  python3 tools/emulator-e2e/run_round.py --dry-run             # 校验计划（不碰设备、不建目录）
  python3 tools/emulator-e2e/run_round.py --selftest            # 合成夹具自测（不碰设备）
  python3 tools/emulator-e2e/run_round.py --apk app/build/.../app-release.apk
  python3 tools/emulator-e2e/run_round.py --baseline <prev>/summary.json   # 输出新增缺陷
  python3 tools/emulator-e2e/run_round.py --known-defects <defects.json>

退出码：0=无 FAIL/无污染（PASS 或纯 UNVERIFIED）；1=有 FAIL；2=参数/工具错误；3=污染中止。
（2 含设备锁争用：另一巡检正在使用同一 serial。）
summary.json 的 exit_code 与进程退出码同源（round_exit_code 单一判定），绝不各写各的。

输出（--out 轮次目录）：
  screenshots/NN-slug[-variant].png   每步/关键状态截图
  dumps/NN-*.xml                      uiautomator dump
  logs/NN-slug.log                    每步设备操作转录
  asserts/NN-slug.asserts.tsv         每步断言明细（id \\t verdict \\t detail）
  evidence/                           健康检查/APK 留档/logcat 探测/dropbox 基线/
                                      metrics 基线与快照/污染现场
  run.log / results.jsonl / summary.json / summary.tsv / defects.json / defects.md
  ROUND_STATUS                        仅污染中止时存在（INVALID_CONTAMINATED + 位置）

stdout 协议：每步一行 RESULT\\t...；正常轮末 SUMMARY\\t...（+ NEW_DEFECTS 行如有）；
污染轮无 SUMMARY，只有 ROUND_STATUS\\t...（退出码 3）。
"""

import argparse
import datetime
import fcntl
import hashlib
import json
import os
import re
import subprocess
import sys
import tempfile
import threading
import time
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import pngstat  # noqa: E402  同目录像素断言模块

# ------------------------------------------------------------------ 常量

PKG = "com.wintersold1er.bilitv"
DEFAULT_SERIAL = "emulator-5556"
FORBIDDEN_SERIALS = {"emulator-5554"}          # 绝不触碰
ALLOWED_SERIALS = {DEFAULT_SERIAL}             # 唯一允许目标（硬约束）

DESIGN_W, DESIGN_H = 1024, 576                 # App 设计画布（ScaledLayout/UiScale）
# 设计坐标带（App 实测/源码口径，单位=设计 px；物理坐标 = 设计值 × scale）：
BUBBLE_BAND = (0, 55)        # 气泡行：y 约 19–51 设计 px（bubble_server 高 51-16padding）
TAB_BAND = (55, 110)         # tab 行：y 约 63–100 设计 px（tab_title/iv_title/item_region_tab）

DEFAULT_DIRTY_KEYWORDS = "INSTRUMENT|instrLog|instrument4003|FAULT-INJECT"
FORBIDDEN_KEYCODES = {26}                      # POWER；任何待机/关机键一律拒绝
KEY_MAP = {
    "DPAD_UP": 19, "DPAD_DOWN": 20, "DPAD_LEFT": 21, "DPAD_RIGHT": 22,
    "DPAD_CENTER": 23, "BACK": 4, "HOME": 3, "MENU": 82, "ENTER": 66,
    "SEARCH": 84,
}

# 等待/阈值（env 可覆盖；默认按模拟器节奏，无 TCL 看家狗 6s cold settle）
HOME_WAIT = float(os.environ.get("E2E_HOME_WAIT", "5"))
SEARCH_WAIT = float(os.environ.get("E2E_SEARCH_WAIT", "5"))
# step07 动态区有界轮询：进入搜索页后 rec_words 经 HomeFetchGate 串行门可能
# 延迟到达（round-009 根因），固定 sleep 后单次 dump 易落空。用 07-search-wait
# 轮询至多 SEARCH_DYNAMIC_WAIT_S 秒、每 SEARCH_DYNAMIC_POLL_S 秒一次，直到
# 出现动态标记（大家都在搜 / 猜你想搜）才停；超时/ dump 失败仍走最终
# 07-search 断言（UNVERIFIED 诚实语义不变，轮询本身不记断言）。
SEARCH_DYNAMIC_WAIT_S = float(os.environ.get("E2E_SEARCH_DYNAMIC_WAIT", "9"))
SEARCH_DYNAMIC_POLL_S = float(os.environ.get("E2E_SEARCH_DYNAMIC_POLL", "1"))
PLAYER_WAIT = float(os.environ.get("E2E_PLAYER_WAIT", "20"))
HOME_DATA_WAIT = float(os.environ.get("E2E_HOME_DATA_WAIT", "8"))
DIFF_PAGE = float(os.environ.get("E2E_DIFF_PAGE", "2.0"))
DIFF_SEARCH = float(os.environ.get("E2E_DIFF_SEARCH", "1.5"))
REGION_STD_MIN = float(os.environ.get("E2E_REGION_STD_MIN", "1.5"))
METRICS_SETTLE_S = float(os.environ.get("E2E_METRICS_SETTLE_S", "15"))
METRICS_ATTEMPTS = int(os.environ.get("E2E_METRICS_ATTEMPTS", "3"))
SEARCH_QUERY = os.environ.get("E2E_SEARCH_QUERY", "mv")
DIRTY_KEYWORDS = os.environ.get("E2E_DIRTY_KEYWORDS", DEFAULT_DIRTY_KEYWORDS)

# H1 设备独占锁：整轮持锁（flock LOCK_EX），争用短等待（默认 0=非阻塞）后 rc=2 拒绝并发。
DEVICE_LOCK_PATH = "/tmp/emulator-e2e-{serial}.lock"
LOCK_WAIT_S = float(os.environ.get("E2E_LOCK_WAIT_S", "0"))

# H3/H6 播放器菜单断言常量（源码口径）：
# - 菜单 3s 自动隐藏：PlayerActivity.MENU_AUTO_HIDE_DELAY_MS=3_000L（:162）。
#   round-001 实测：uiautomator dump 单次 2–5s（step13 三轮 DOWN→dump 均 ~5s 全未命中，
#   step14 ~2s 侥幸命中）——快照常落在菜单收起后（hideMenu→bottomBar GONE，
#   uiautomator 排除 GONE 子树 → 菜单 rid 从 dump 消失）→ 假 UNVERIFIED。
#   修复 = 捕获期间保活（下述），不再赌「<2s 窗口」；
# - 菜单保活（源码口径）：PlayerActivity.dispatchKeyEvent（fix-overlay-auto-hide
#   唯一收口点，:4934 附近）——menuVisible 期间任意键 ACTION_DOWN →
#   scheduleMenuAutoHide() 幂等重置 3s 计时（含被焦点条目/seekbar OnKeyListener
#   消费的键）。保活键取 DPAD_UP(19)：焦点在进度条（VOD showMenu 默认焦点）→
#   wireSeekBarFocusKeys → moveMenuFocusVertical(-1) 纯焦点移动；焦点在菜单行 →
#   onKeyDown menuVisible 分支 → 同样纯焦点移动（边界不环绕、不点击）。
#   弃用键：LEFT/RIGHT（seekbar 持焦时 seekRelative 快进/快退，有副作用）、
#   OK/ENTER（播/暂切换或点击菜单项）、BACK/MENU（直接收菜单）；
MENU_KEEPALIVE_KEY = "DPAD_UP"
# reviewer-8(缺陷2)：保活间隔合法域硬约束——≤0 时 Event.wait 立即返回，adb 往返
# 速度高频发 DPAD_UP 洪泛干扰 dump；≥3.0（=菜单自动隐藏延时）时首个保活键必然
# 晚于自动隐藏，保活失效。校验函数 parse_keepalive_interval 在 RoundError 定义后
# 立即执行（import fail-fast）；0 < interval < 0.1 为软下限（技术合法，自测注入
# 用 0.02），仅 WARN 不拒绝。
MENU_KEEPALIVE_MIN_S = 0.1
MENU_KEEPALIVE_MAX_S = 3.0
try:
    MENU_KEEPALIVE_INTERVAL_S = float(os.environ.get("E2E_MENU_KEEPALIVE_INTERVAL", "1.0"))
except ValueError:
    raise ValueError("E2E_MENU_KEEPALIVE_INTERVAL 须为数字（秒，0 < 值 < 3.0）: "
                     + repr(os.environ.get("E2E_MENU_KEEPALIVE_INTERVAL")))
# reviewer-8(缺陷3)：单次保活 adb 往返上限——须明确小于 join 宽限
# （MENU_KA_JOIN_TIMEOUT_S），超时判失败（tick 抛 RoundError → 循环 WARN 停止），
# 绝不让一次卡死的 input 拖穿主线程 join；join 超时后主线程二次宽限 + WARN。
MENU_KEEPALIVE_TICK_TIMEOUT_S = 2.0
MENU_KA_JOIN_TIMEOUT_S = 5.0
# reviewer-8(缺陷2)：菜单唤出重试轮数上限——attempts 须 1..10 整数
# （≤0 旧实现静默返回空结果、非整数抛裸 TypeError，均显式拒绝）。
MENU_KA_MAX_ATTEMPTS = 10
# step14/Round-005 根因修复（idle-state 冲突）：
# 保活线程每 ka_interval 秒注入 DPAD_UP，虽然能重置 3s 自动隐藏计时，但持续
# 的 input 注入让 uiautomator 的空闲判定（waitForIdle）永远等不到静默窗口，
# `uiautomator dump` 报 "ERROR: could not get idle state." 取不到快照 → dump
# 全失败、step13/14 假 UNVERIFIED。修复：uidump 前先挂起保活线程（pause 标志
# + 取 tick 锁等待在飞 tick 结束），静置 MENU_KA_DUMP_SETTLE_S 等输入事件排空，
# 再以空闲窗口执行 dump；dump 后恢复保活并补发一发保活键重置 3s 计时，给调用
# 方（step13/14 随即断言/tap 设置项）留足菜单可见窗口。轮次未命中/异常时按
# 指数退避（base*2^(n-1)，封顶 max）重试，避免短周期连续 DOWN/UP 轰炸。
MENU_KA_DUMP_SETTLE_RAW = os.environ.get("E2E_MENU_KA_DUMP_SETTLE", "0.25")
MENU_DUMP_BACKOFF_BASE_RAW = os.environ.get("E2E_MENU_DUMP_BACKOFF", "0.5")
MENU_DUMP_BACKOFF_MAX_RAW = os.environ.get("E2E_MENU_DUMP_BACKOFF_MAX", "2.0")
# - 清晰度按钮实际标签 = Prefs.qualityLabelDesc(displayQuality())：「360P 流畅/480P 标清/
#   720P 高清/1080P 蓝光/4K」——「清晰度」三字永不出现，断言改 quality label 正则；
# - 菜单形态分化 applyMenuVisibilityForContent（PlayerActivity:7618）：
#   行2 下一集(btn_menu_next)/倍速(btn_menu_speed) 仅 VOD/PGC 可见；
#   直播广场(btn_menu_live_square)/开播提醒(btn_menu_live_booking)/用手机看
#   (btn_menu_watch_phone) 仅直播可见（后两者另有 roomId/live_status 附加条件）；
#   设置(btn_menu_settings)/清晰度(btn_menu_quality) 两形态均可用。
#   VOD 步骤（12–14）据此判别内容形态，直播形态→UNVERIFIED。
# reviewer-5(H6)：形态/菜单断言只锚定菜单容器 resource-id——真 dump 口径
#   （ui09a.xml 实测）：菜单项容器带 rid、文案在其子 TextView；uiautomator
#   排除 GONE 子树 → 菜单容器/菜单项 rid 在 dump ⇔ 该项 VISIBLE。整页文案
#   匹配已废弃——页面标题/简介含「倍速」「直播广场」等不得构成形态或菜单项
#   证据（文案可被任意内容污染，rid 不能）。
MENU_VOD_RIDS = ("btn_menu_next", "btn_menu_speed")
MENU_LIVE_RIDS = ("btn_menu_live_square", "btn_menu_live_booking", "btn_menu_watch_phone")
MENU_ITEM_RIDS = ("btn_menu_quality", "btn_menu_settings")
MENU_CONTAINER_RIDS = ("bottom_bar", "player_menu_row", "player_menu_row2", "player_icon_row")
QUALITY_LABEL_RE = re.compile(r"\d{2,4}\s*[Pp]|4[Kk]|高清|标清|蓝光|流畅|超清|原画")

# H4 播放加载态判据（activity_player.xml + P2-11 加载态源码口径）：loading_scrim/tv_player_loading
# id 或「加载中」文案在 dump 中 → 加载/缓冲态（画面天然近纯黑，不得判 App 黑屏）。
LOADING_TEXT_MARK = "加载中"
PLAYBACK_RETRY_WAIT_S = float(os.environ.get("E2E_PLAYBACK_RETRY_WAIT", "5"))
PLAYBACK_RETRY_ATTEMPTS = int(os.environ.get("E2E_PLAYBACK_RETRY_ATTEMPTS", "2"))
# playing 态单帧瞬态补拍（round-012 step12：首帧 uniform 灰 stddev≈0.25 而
# 3s 后帧正常、解码 metrics 正常——redroid screencap/TextureView 偶发空帧，
# 非 app 黑屏）：仅「一帧 PASS + 一帧 FAIL」时补拍验证，绝不无条件放过。
PLAYBACK_TRANSIENT_RETRY_WAIT_S = float(os.environ.get("E2E_PLAYBACK_TRANSIENT_WAIT", "1"))
PLAYBACK_TRANSIENT_RETRY_ATTEMPTS = int(os.environ.get("E2E_PLAYBACK_TRANSIENT_ATTEMPTS", "2"))

# H5/H6 前台轮询与等待：卡片/首卡触发后 1s 间隔轮询 fg 确认 PlayerActivity；
# 直播起播等待与 13/14 菜单步的起播等待（菜单可在加载态唤出，无需等满 PLAYER_WAIT）。
FG_POLL_INTERVAL_S = 1.0
LIVE_PLAY_WAIT = float(os.environ.get("E2E_LIVE_PLAY_WAIT", "12"))
PLAYER_MENU_WAIT = float(os.environ.get("E2E_PLAYER_MENU_WAIT", "8"))
# 菜单捕获前暂停的状态核验（Round-007 step12 根因修复）：
# 短视频自然播完进入 STATE_ENDED 后，隐藏态 DPAD_CENTER 走 togglePlayPause 的
# 「播完按 OK 从头再播」分支（PlayerActivity.togglePlayPause：STATE_ENDED 被排除在
# 暂停意图外 → seekTo(0)+play()），并没有暂停；重播期间 UI 持续刷新，uiautomator
# 等空闲态耗时 >3s，快照落在菜单自动隐藏之后 → 菜单 rid 消失假 UNVERIFIED。
# 暂停 helper 读取 BiliTV.Player 日志（onPlaybackStateChanged / onIsPlayingChanged /
# onPlayWhenReadyChanged（若应用挂出）/ menu shown|hidden）确认当前进程播放状态；
# ENDED 时执行有界「CENTER 重播 → MENU 收菜单 → CENTER 暂停」流程，并核验
# playWhenReady=false 后再进入菜单 dump。
PLAYER_STATE_LOG_TAG = "BiliTV.Player"
PLAYER_STATE_LOG_TAIL_N = 200
PAUSE_STATE_POLL_S = 0.25
PAUSE_LOG_CMD_TIMEOUT_S = 10.0
PAUSE_ENDED_MAX_ROUNDS = 4
try:
    PAUSE_RESTART_TIMEOUT_S = float(os.environ.get("E2E_PAUSE_RESTART_TIMEOUT", "5.0"))
    PAUSE_VERIFY_TIMEOUT_S = float(os.environ.get("E2E_PAUSE_VERIFY_TIMEOUT", "3.0"))
except ValueError:
    raise ValueError("E2E_PAUSE_RESTART_TIMEOUT / E2E_PAUSE_VERIFY_TIMEOUT 须为数字（秒）: "
                     + repr((os.environ.get("E2E_PAUSE_RESTART_TIMEOUT"),
                             os.environ.get("E2E_PAUSE_VERIFY_TIMEOUT"))))
if PAUSE_RESTART_TIMEOUT_S <= 0 or PAUSE_VERIFY_TIMEOUT_S <= 0:
    raise ValueError("E2E_PAUSE_RESTART_TIMEOUT / E2E_PAUSE_VERIFY_TIMEOUT 须 > 0: "
                     + repr((PAUSE_RESTART_TIMEOUT_S, PAUSE_VERIFY_TIMEOUT_S)))

# P0 封面预览页（GM-038，activity_player.xml preview_overlay）：VOD 进
# PlayerActivity 后官方默认先展示封面预览页（preview_overlay / btn_preview_play
# 「播放」），按 OK 或点击「播放」才进入真实播放。step12–14 进入播放器后须先
# 确认并按需起播，否则菜单/进度断言落在预览页上（round-004 step12–14 UNVERIFIED 根因）。
# 锚点（源码 resource-id 末段口径）：preview_overlay / btn_preview_play /
# tv_preview_title / preview_cover；无 rid 的精确「播放」文本作兜底。播放态底栏
# 图标 btn_play_state content-desc 亦为「播放」、标题节点文本可任意——须排除，
# 否则直进播放器（或标题恰为「播放」）会误判为预览页。
PREVIEW_RID_TAILS = ("preview_overlay", "btn_preview_play", "tv_preview_title",
                     "preview_cover")
PREVIEW_PLAY_TEXT = "播放"
PREVIEW_TEXT_EXCLUDE_RIDS = ("btn_play_state", "tv_player_title")
# P1-D4：播放态专属 chrome/容器锚点（预览页 showPreview 时 topBar/bottomBar/菜单
# 等均置 GONE，dump 不含；与 preview_overlay 互斥）。根/子树出现任一 → 精确
# 「播放」文本兜底失效，避免全屏播放态内容文本被误判为预览页。
PLAYBACK_CHROME_RIDS = ("top_bar", "bottom_bar", "player_progress_row", "player_seek_bar",
                        "btn_play_state", "player_menu_row", "player_menu_row2",
                        "player_icon_row", "center_state")
# 起播就绪：预览锚点全消失 + 播放界面锚点在場。优先认控制条/进度锚点
# （bottom_bar/player_progress_row/player_seek_bar/btn_play_state）；加载态两栏
# 收起（syncStateOverlayBars）时须等加载锚点消失；菜单 3s 自动隐藏后 dump 可能
# 只剩 player 面锚点，非加载态下仍视为已起播，避免 uiautomator dump 耗时（2–5s）
# 跨过自动隐藏导致误超时。
PLAYBACK_CONTROL_RIDS = ("bottom_bar", "player_progress_row", "player_seek_bar",
                         "btn_play_state")
PLAYBACK_SURFACE_RIDS = ("root_player", "player_view")
PLAYBACK_READY_RIDS = PLAYBACK_CONTROL_RIDS + PLAYBACK_SURFACE_RIDS
PREVIEW_OK_STATES = ("not_preview", "started")
PREVIEW_WAIT_TIMEOUT_S = float(os.environ.get("E2E_PREVIEW_WAIT_TIMEOUT", "20"))
PREVIEW_POLL_INTERVAL_S = float(os.environ.get("E2E_PREVIEW_POLL_INTERVAL", "1.0"))
PREVIEW_TRIGGER_ATTEMPTS = int(os.environ.get("E2E_PREVIEW_TRIGGER_ATTEMPTS", "2"))

# H7 logcat 切片 tag 白名单（精确 tag，logcat 原生 *:S 静默 + 显式 :V）：
# 绝不用裸 'BiliTV' -i 匹配——大小写不敏感会命中每一行含包名 com.wintersold1er.bilitv
# 的 uiautomator dumper/TaskPersister 噪音（round-001-draft 实测淹没 tail+45s 超时截断）。
# tag 来源：PlayerActivity(TAG=BiliTV.Player)/LiveSquareActivity(BiliTV.LiveSquare)/
# BiliClient(BiliTV.Api)/PlayerInfoClient/ExoPlayerImplInternal/MediaCodec/AndroidRuntime。
PLAYBACK_LOG_TAGS = ("BiliTV.Player", "BiliTV.LiveSquare", "BiliTV.Api",
                     "PlayerInfoClient", "ExoPlayerImplInternal", "MediaCodec",
                     "AndroidRuntime")

STEPS = [
    # (id, slug, 名称, 页面, 期望前台 Activity 或 None, 高风险)
    ("00", "setup", "轮次准备：冷启动+体检+构建洁净+通道基线+崩溃基线", "设备/App 状态", None, ""),
    ("01", "home-default", "首页默认页（推荐）", "首页 tab=推荐", PKG + "/.MainActivity", ""),
    ("02", "home-tab-walk", "首页 tab 遍历（推荐→影视→动画）", "首页 tab 行", PKG + "/.MainActivity", ""),
    ("03", "bubble-histfav-entry", "气泡行「历史/收藏」入口", "HistoryActivity", PKG + "/.HistoryActivity", ""),
    ("04", "bubble-mine", "气泡「个人中心」→MineActivity 个人中心页", "MineActivity", PKG + "/.MineActivity", "high"),
    ("05", "histfav-page", "在追→我的常看→历史收藏页", "HistoryActivity", PKG + "/.HistoryActivity", ""),
    ("06", "fav-page", "收藏页（收藏模式 rail 切换）", "HistoryActivity", PKG + "/.HistoryActivity", ""),
    ("07", "search-page", "搜索页初始态", "SearchActivity", PKG + "/.SearchActivity", ""),
    ("08", "search-query", "搜索关键词结果", "SearchActivity", PKG + "/.SearchActivity", ""),
    ("09", "region-manage", "分区管理页（只读）", "RegionManageActivity", PKG + "/.RegionManageActivity", "high"),
    ("10", "live-square", "直播广场页", "LiveSquareActivity", PKG + "/.LiveSquareActivity", ""),
    ("11", "live-room", "直播广场→直播间播放", "PlayerActivity(直播)", PKG + "/.PlayerActivity", "high"),
    ("12", "player-vod", "VOD 播放（首页首卡）", "PlayerActivity", PKG + "/.PlayerActivity", "high"),
    ("13", "player-menu", "播放器控制条唤出", "PlayerActivity", PKG + "/.PlayerActivity", "high"),
    ("14", "player-settings-panel", "播放器设置面板", "PlayerActivity", PKG + "/.PlayerActivity", "high"),
    ("15", "about-page", "关于页", "AboutActivity", PKG + "/.AboutActivity", ""),
    ("16", "legal-agreement", "用户协议页", "LegalTextActivity", PKG + "/.LegalTextActivity", ""),
    ("17", "exit-dialog", "首页两段 BACK（go2Top→退出确认弹窗）", "MainActivity(弹窗)", PKG + "/.MainActivity", ""),
    ("18", "login-page-modes", "登录页三模式（扫码/手机号/账号密码）", "LoginActivity", PKG + "/.LoginActivity", ""),
    ("19", "mine-phase2-pages", "个人中心 Phase 2 四入口（网络诊断/帮助与反馈/协议&隐私保护/扫码投屏）", "MineActivity→Phase2 页面", PKG + "/.MineActivity", ""),
    ("20", "notification-center-direct", "通知中心直启页面（code14 仅页面级）", "NotificationCenterActivity", PKG + "/.NotificationCenterActivity", ""),
    ("21", "setting-pages", "设置页四 tab（播放/隐私/高级/分区管理）", "SettingActivity 四 tab", PKG + "/.SettingActivity", ""),
    ("22", "player-lab-page", "播放实验室页（code6：倍速/4K chip + 脏检查对话框 + 恢复默认）", "PlayerLabActivity", PKG + "/.PlayerLabActivity", ""),
    ("23", "watch-later-page", "稍后再看页直启（WatchLaterActivity：标题 + 列表/空/错误终态）", "WatchLaterActivity", PKG + "/.WatchLaterActivity", ""),
    ("24", "help-feedback-panels", "帮助与反馈 type1 快捷反馈 6 分类 + type3 联系客服面板", "HelpFeedbackActivity", PKG + "/.HelpFeedbackActivity", ""),
    ("25", "mine-cookie-data", "Mine Cookie 登录态数据（info_bar/vip_bar/收藏容器→FavActivity/稍后再看容器→WatchLaterActivity）", "MineActivity→FavActivity→WatchLaterActivity", PKG + "/.MineActivity", ""),
    ("26", "danmaku-more", "播放器「更多」二级面板 901 弹幕开关（906 后第二位：行值/切换翻转/hint/切回恢复）", "PlayerActivity 更多二级面板", PKG + "/.PlayerActivity", "high"),
]

# 播放器设置面板官方 5 行（G-07：官方 off_setting2 rv_first_menu 一级菜单；
# 与 app 单测 SettingsPanelRowsTest 同口径）：播放方式/弹幕设置/线路/
# 全屏长按【OK】效果/更多。断言按节点精确文案匹配，避免值文案（主线路等）
# 或视频标题里的同名子串造成假命中。
SETTINGS_PANEL_OFFICIAL_ROWS = (
    "播放方式",
    "弹幕设置",
    "线路",
    "全屏长按【OK】效果",
    "更多",
)
# P0 已移除的自研多余行：面板 dump 出现该精确行节点即判 FAIL。
SETTINGS_PANEL_REMOVED_ROWS = ("自动播放",)
# 「更多」二级面板（PlayerSettingsPanel ALL_MORE_ROW_IDS 官方序）首两行：
# 906 进度显示 → 901 弹幕开关（第二位）。901 行值只有 开启/关闭（当前态，
# 初始态不硬编码——记忆开关 5205 恢复上次态时可为 关闭）。
MORE_PANEL_FIRST_ROW = "进度显示"
MORE_PANEL_DANMAKU_LABEL = "弹幕开关"
DANMAKU_ROW_VALUES = ("开启", "关闭")

# 断言 id 前缀 → 缺陷归类（tool/environment 与 app 分开）
ASSERT_CATEGORY = {
    "device_online": "environment",
    "network_reachability": "environment",
    "logcat_probe": "tool",
    "crash_baseline": "tool",
    "metrics_channel": "tool",
    "dump_channel": "tool",
    "screen_channel": "tool",
    "cold_launch": "environment",
    "app_version": "tool",
}
ASSERT_SEVERITY = {
    "activity": "high", "build_clean": "high", "no_new_crash": "high",
    "screen_not_blank": "high", "playback_screens": "high",
    "rail_mode_selected": "high", "menu_items": "high", "settings_panel": "high",
    "device_online": "high", "cold_launch": "high",
}


def category_of(assert_id):
    base = assert_id.split(":", 1)[0]
    return ASSERT_CATEGORY.get(base, "app")


def severity_of(assert_id):
    base = assert_id.split(":", 1)[0]
    return ASSERT_SEVERITY.get(base, "medium")


class RoundError(Exception):
    """参数/工具错误 → 退出码 2。"""


def parse_keepalive_interval(raw, name="E2E_MENU_KEEPALIVE_INTERVAL"):
    """reviewer-8(缺陷2)：保活间隔区间校验。硬约束 0 < interval < 3.0
    （PlayerActivity.MENU_AUTO_HIDE_DELAY_MS=3s）：≤0 → Event.wait 立即返回，
    adb 往返速度高频发 DPAD_UP 洪泛干扰 dump；≥3.0 → 首个保活键必然晚于
    自动隐藏，保活失效。非数字 → RoundError。0 < interval < MENU_KEEPALIVE_MIN_S
    为软下限（技术合法，自测注入用 0.02）：不拒绝，由调用方按上下文 WARN。
    → 校验后的 float。"""
    try:
        iv = float(raw)
    except (TypeError, ValueError):
        raise RoundError(f"{name}={raw!r} 非数字（保活间隔秒数，须满足 0 < 值 < {MENU_KEEPALIVE_MAX_S}）")
    if not iv > 0:
        raise RoundError(f"{name}={iv} 非法：保活间隔须 >0（≤0 使 Event.wait 立即返回，"
                         "adb 往返速度高频发 DPAD_UP 洪泛干扰 dump）")
    if iv >= MENU_KEEPALIVE_MAX_S:
        raise RoundError(f"{name}={iv} 非法：保活间隔须 <{MENU_KEEPALIVE_MAX_S}s"
                         "（菜单 3s 自动隐藏，保活键必然晚于自动隐藏 → 保活失效）")
    return iv


def validate_menu_attempts(attempts):
    """reviewer-8(缺陷2)：attempts（菜单唤出重试轮数）须为 1..MENU_KA_MAX_ATTEMPTS
    整数。≤0 旧实现静默返回 (False,None,None,0)、非整数抛裸 TypeError——均在此
    显式 RoundError。bool 是 int 子类，一并拒绝。→ attempts。"""
    if isinstance(attempts, bool) or not isinstance(attempts, int):
        raise RoundError(f"attempts={attempts!r} 非法：须为正整数（1..{MENU_KA_MAX_ATTEMPTS}）")
    if not 1 <= attempts <= MENU_KA_MAX_ATTEMPTS:
        raise RoundError(f"attempts={attempts} 非法：须为 1..{MENU_KA_MAX_ATTEMPTS} 整数"
                         "（≤0 静默空结果，过大无意义洪泛）")
    return attempts


def parse_nonneg_seconds(raw, name="interval"):
    """step14 修复新增参数校验：非负有限秒数（拒绝负数/NaN/Inf/非数字）。"""
    try:
        v = float(raw)
    except (TypeError, ValueError):
        raise RoundError(f"{name}={raw!r} 非数字（须为 ≥0 的秒数）")
    if not (v >= 0) or v == float("inf"):
        raise RoundError(f"{name}={v} 非法：须为有限非负数（秒）")
    return v


def _menu_retry_backoff(attempt, base=None, cap=None):
    """菜单 dump 未命中/异常后的指数退避秒数：attempt（≥1）轮 → base*2^(attempt-1)，
    封顶 cap。避免失败时短周期连续唤出+保活导致设备/工具通道被高频按键淹没。"""
    base = (MENU_DUMP_BACKOFF_BASE_S if base is None
            else parse_nonneg_seconds(base, "ka_backoff"))
    cap = (MENU_DUMP_BACKOFF_MAX_S if cap is None
           else parse_nonneg_seconds(cap, "ka_backoff_max"))
    if cap < base:
        raise RoundError(f"ka_backoff_max={cap} < ka_backoff={base} 非法")
    if isinstance(attempt, bool) or not isinstance(attempt, int) or attempt < 1:
        raise RoundError(f"attempt={attempt!r} 非法：须为 ≥1 整数")
    delay = base
    for _ in range(attempt - 1):
        delay *= 2
        if delay >= cap:
            return cap
    return min(delay, cap)


# reviewer-8(缺陷2)：import fail-fast——env 保活间隔非法立即报错（消息含原值与
# 合法区间），不等 step13/14 运行期才暴露。
MENU_KEEPALIVE_INTERVAL_S = parse_keepalive_interval(MENU_KEEPALIVE_INTERVAL_S)
MENU_KA_DUMP_SETTLE_S = parse_nonneg_seconds(
    MENU_KA_DUMP_SETTLE_RAW, "E2E_MENU_KA_DUMP_SETTLE")
if MENU_KA_DUMP_SETTLE_S >= MENU_KEEPALIVE_MAX_S:
    raise RoundError(f"E2E_MENU_KA_DUMP_SETTLE={MENU_KA_DUMP_SETTLE_S} 非法："
                     f"须 <{MENU_KEEPALIVE_MAX_S}s（菜单 3s 自动隐藏，静置过长菜单已收起）")
MENU_DUMP_BACKOFF_BASE_S = parse_nonneg_seconds(
    MENU_DUMP_BACKOFF_BASE_RAW, "E2E_MENU_DUMP_BACKOFF")
MENU_DUMP_BACKOFF_MAX_S = parse_nonneg_seconds(
    MENU_DUMP_BACKOFF_MAX_RAW, "E2E_MENU_DUMP_BACKOFF_MAX")
if MENU_DUMP_BACKOFF_MAX_S < MENU_DUMP_BACKOFF_BASE_S:
    raise RoundError(f"E2E_MENU_DUMP_BACKOFF_MAX={MENU_DUMP_BACKOFF_MAX_S} "
                     f"< E2E_MENU_DUMP_BACKOFF={MENU_DUMP_BACKOFF_BASE_S} 非法")


class CmdResult:
    """单次命令执行结果。rc=None 表示超时（timed_out=True）；stdout/stderr 为解码
    文本，raw 为原始字节。调用方解析前必须核查 rc + 空输出 + 有效头，
    绝不把空串当「无内容」——通道失败与内容为空是两回事。"""
    __slots__ = ("rc", "stdout", "stderr", "raw", "timed_out")

    def __init__(self, rc, stdout="", stderr="", raw=b"", timed_out=False):
        self.rc = rc
        self.stdout = stdout
        self.stderr = stderr
        self.raw = raw
        self.timed_out = timed_out

    @property
    def ok(self):
        return self.rc == 0


def run_adb(serial, args, timeout=60, runner=None):
    """执行 adb 命令 → CmdResult。超时 → rc=None/timed_out=True（绝不静默返回空串）。
    runner 可注入（selftest 用假 runner 离线测通道语义，不碰真 adb）。"""
    runner = runner or subprocess.run
    cmd = ["adb", "-s", serial] + [str(a) for a in args]
    try:
        r = runner(cmd, capture_output=True, timeout=timeout)
    except subprocess.TimeoutExpired:
        return CmdResult(None, "", f"timeout({timeout}s)", timed_out=True)
    out_b = r.stdout or b""
    err_b = r.stderr or b""
    return CmdResult(r.returncode,
                     out_b.decode(errors="replace").replace("\r", ""),
                     err_b.decode(errors="replace").strip(),
                     raw=out_b)


# ------------------------------------------------------------------ 纯逻辑（selftest 可测，不碰设备）

def validate_serial(serial):
    """硬约束：只允许 emulator-5556；其它（含 emulator-5554）一律拒绝。"""
    if serial in FORBIDDEN_SERIALS:
        raise RoundError(f"硬拒绝 serial={serial}：本工具链绝不允许操作该设备")
    if serial not in ALLOWED_SERIALS:
        raise RoundError(f"硬拒绝 serial={serial}：本工具链唯一允许 {sorted(ALLOWED_SERIALS)}")
    return serial


# ------------------------------------------------------------------ H1 设备独占锁

def lock_path_for(serial):
    return DEVICE_LOCK_PATH.format(serial=serial)


def acquire_device_lock(serial, wait_s=None, path=None):
    """H1：设备独占锁（flock LOCK_EX|LOCK_NB）。同一 serial 的第二个实例在锁被持有期间
    短等待（wait_s，默认 LOCK_WAIT_S）后 RoundError（rc=2）明确报错「设备被其它巡检占用」
    ——绝不并发跑（round-001-draft 根因：guard 只看前台包名，对同包并发全盲）。
    进程崩溃/被 kill 时 OS 随 fd 回收自动释放，不会留下死锁；正常路径显式
    release_device_lock。→ (文件句柄, 锁文件路径)。"""
    if wait_s is None:
        wait_s = LOCK_WAIT_S
    path = path or lock_path_for(serial)
    fh = open(path, "a+")
    deadline = time.time() + max(0.0, float(wait_s))
    while True:
        try:
            fcntl.flock(fh.fileno(), fcntl.LOCK_EX | fcntl.LOCK_NB)
            break
        except OSError:
            if time.time() >= deadline:
                holder = ""
                try:
                    fh.seek(0)
                    holder = fh.read(200).strip()
                except OSError:
                    pass
                fh.close()
                raise RoundError(
                    f"设备被其它巡检占用（{path} 锁被持有"
                    + (f"；持有者信息: {holder}" if holder else "")
                    + f"）——拒绝并发运行（退出码 2）；请等待该轮结束或排查残留进程")
            time.sleep(0.5)
    fh.seek(0)
    fh.truncate()
    fh.write(f"pid={os.getpid()} serial={serial} "
             f"started={datetime.datetime.now().isoformat(timespec='seconds')}\n")
    fh.flush()
    return fh, path


def release_device_lock(fh):
    """幂等释放：LOCK_UN + close；fh=None/已关闭均安全（进程死亡时 OS 亦自动释放）。
    reviewer-5(H1)：已关闭 fh 上调 fileno() 抛 ValueError（非 OSError 子类）——
    必须先查 fh.closed 短路并兜底捕获 ValueError，否则对同一 fh 二次释放即抛，
    「幂等释放」契约失实（旧实现只捕 OSError，二次释放直接崩溃调用方）。"""
    if fh is None:
        return
    try:
        if not fh.closed:
            fcntl.flock(fh.fileno(), fcntl.LOCK_UN)
    except (OSError, ValueError):
        pass
    try:
        fh.close()
    except (OSError, ValueError):
        pass


def scale_for(width, height):
    """设计画布等比缩放系数 min(W/1024, H/576)。"""
    return min(width / DESIGN_W, height / DESIGN_H)


def keycode_for(name):
    """键名/数字 → keycode；POWER/待机键与 26 硬拒绝。"""
    if re.fullmatch(r"\d+", name or ""):
        code = int(name)
        if code in FORBIDDEN_KEYCODES or not (0 <= code <= 255):
            raise RoundError(f"硬拒绝 keycode={code}（待机/关机/越界键一律禁止）")
        return code
    up = (name or "").upper()
    if up in ("POWER", "SLEEP", "SHUTDOWN", "SUSPEND"):
        raise RoundError(f"硬拒绝键名 {name}：绝不发送待机/关机键")
    if up not in KEY_MAP:
        raise RoundError(f"未知键名 {name}")
    if KEY_MAP[up] in FORBIDDEN_KEYCODES:
        raise RoundError(f"硬拒绝键名 {name}（keycode={KEY_MAP[up]}）")
    return KEY_MAP[up]


def parse_bounds(s):
    m = re.fullmatch(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", (s or "").strip())
    if not m:
        return None
    x1, y1, x2, y2 = (int(g) for g in m.groups())
    if x2 <= x1 or y2 <= y1:
        return None
    return x1, y1, x2, y2


def node_label(n):
    return ((n.get("text") or "").strip() or (n.get("content-desc") or "").strip())


def iter_nodes(root):
    return [n for n in root.iter("node")]


def find_anchor(nodes, needle, rid_suffix=None, band=None, exact_text=False):
    """在节点列表中找锚点：文案包含 needle（text 或 content-desc）；可选 resource-id
    末段匹配与设计坐标带过滤（band=(ymin_design, ymax_design)）。
    → (bounds, node) 或 None。rid 优先：给了 rid_suffix 时先找 rid 命中节点，
    找不到再退回纯文案匹配（band 仍生效）。"""
    def candidate(n):
        label = node_label(n)
        if not label:
            return False
        if exact_text:
            if label != needle:
                return False
        elif needle not in label:
            return False
        b = parse_bounds(n.get("bounds"))
        if not b:
            return False
        if band is not None:
            # band 为设计坐标；bounds 为物理坐标——比较时除以 scale 在调用方换算，
            # 这里直接收物理 band（调用方已换算），语义见物理 band 参数说明。
            y1 = b[1]
            if y1 < band[0] or y1 > band[1]:
                return False
        return True

    if rid_suffix:
        pat = re.compile(r"(^|/)" + re.escape(rid_suffix) + r"$")
        for n in nodes:
            rid = n.get("resource-id") or ""
            if pat.search(rid) and candidate(n):
                return parse_bounds(n.get("bounds")), n
    for n in nodes:
        if candidate(n):
            return parse_bounds(n.get("bounds")), n
    return None


def center_of(bounds):
    x1, y1, x2, y2 = bounds
    return (x1 + x2) // 2, (y1 + y2) // 2


def act_matches(cur, expect):
    """组件匹配归一：期望为 Manifest 相对写法 PKG/.MainActivity；实际可能是
    PKG/.MainActivity 或 mCurrentFocus 的全限定写法 PKG/com.wintersold1er.bilitv.MainActivity。
    （smoke-2 实测：两种形态并存，直接 startswith 会假 FAIL。）"""
    if not cur or not expect:
        return False
    if cur.startswith(expect):
        return True
    try:
        cp, cc = cur.split("/", 1)
        ep, ec = expect.split("/", 1)
    except ValueError:
        return False
    ec = ec.lstrip(".")
    return cp == ep and (cc == ec or cc.endswith("." + ec))


def extract_histfav_state(xml_text, width, height):
    """histfav 页判别性状态提取（step 06 专用，语义承自 sweep.sh _inspect_histfav_xml，
    屏内/越界计数按实际屏幕 W/H 判定——不再硬编码 1920x1080）。
    → dict 或 None（解析失败）。字段：h_sel/h_foc/f_sel/f_foc/fav_marker/hist_time/
    login_prompt/fav_cnt_in/fav_cnt_out（missing/parse_err 语义保留）。"""
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError:
        return {"parse_err": True}
    targets = {"历史记录": None, "我的收藏": None}
    texts, raw_ids = [], set()
    cnt_in = cnt_out = 0
    for n in root.iter("node"):
        txt = (n.get("text") or "").strip()
        label = txt or (n.get("content-desc") or "").strip()
        if label:
            texts.append(label)
        rid = n.get("resource-id") or ""
        if rid:
            raw_ids.add(rid.rsplit("/", 1)[-1])
        if "个内容" in txt:
            b = parse_bounds(n.get("bounds"))
            if b and 0 <= b[0] <= b[2] <= width and 0 <= b[1] <= b[3] <= height:
                cnt_in += 1
            else:
                cnt_out += 1
        if label in targets and targets[label] is None:
            targets[label] = (n.get("selected", "false").lower() == "true",
                              n.get("focused", "false").lower() == "true")
    joined = "\n".join(texts)
    fav_id_hit = any(i in raw_ids for i in ("folder_root", "fav_content_host", "tv_folder_title"))

    def fmt(pair):
        if pair is None:
            return "missing"
        return "true" if pair[0] else "false"

    def fmt_focus(pair):
        if pair is None:
            return "missing"
        return "true" if pair[1] else "false"

    return {
        "h_sel": fmt(targets["历史记录"]), "h_foc": fmt_focus(targets["历史记录"]),
        "f_sel": fmt(targets["我的收藏"]), "f_foc": fmt_focus(targets["我的收藏"]),
        "fav_marker": 1 if (fav_id_hit or "暂无收藏内容" in joined) else 0,
        "hist_time": 1 if re.search(r"(分钟前|小时前|天前)", joined) else 0,
        "login_prompt": 1 if ("立即登录" in joined or "登录后" in joined) else 0,
        "fav_cnt_in": cnt_in, "fav_cnt_out": cnt_out,
    }


def detect_exit_dialog(root):
    """退出弹窗检测：resource-id exit_cancel 与 exit_confirm 同时在场（双 id 防误报，
    该二 id 仅 dialog_exit_confirm.xml 使用）。→ (present, cancel_bounds|None)。"""
    if root is None:
        return False, None
    has_cancel = has_confirm = False
    cancel_b = None
    for n in root.iter("node"):
        rid = n.get("resource-id") or ""
        if rid.endswith("/exit_cancel"):
            has_cancel = True
            if cancel_b is None:
                cancel_b = parse_bounds(n.get("bounds"))
        elif rid.endswith("/exit_confirm"):
            has_confirm = True
    return (has_cancel and has_confirm), cancel_b


def visible_text_count(root):
    if root is None:
        return 0
    c = 0
    for n in root.iter("node"):
        if (n.get("text") or "").strip() or (n.get("content-desc") or "").strip():
            c += 1
    return c


METRICS_HEADER_RE = re.compile(
    r"Dump of the media\.metrics|Metrics gathering|Protocol Version|Since Boot|Records Discarded")


def metrics_header_ok(text):
    """metrics 通道有效头校验（结构化）。服务名子串判定不可靠——
    'No service found ... media.metrics' 之类错误文本同样包含服务名。"""
    return bool(METRICS_HEADER_RE.search(text or ""))


def _split_kv_pairs(s):
    """「k=v, k=v, ...」按花括号深度 0 的逗号切分 → [(k, v), ...]。
    值可含空格/逗号/嵌套花括号（实测 android.media.audiotrack.attributes=
    { Content type: ... Tags:  }）——裸 split(", ") 会撕碎这类值产生伪键
    （reviewer-4 缺陷 1）：只有括号外逗号才是分隔符。无 '=' 的 token 丢弃。"""
    out = []
    depth = 0
    start = 0
    for i, ch in enumerate(s):
        if ch == "{":
            depth += 1
        elif ch == "}":
            if depth > 0:
                depth -= 1
        elif ch == "," and depth == 0:
            out.append(s[start:i])
            start = i + 1
    out.append(s[start:])
    pairs = []
    for tok in out:
        k, sep, v = tok.partition("=")
        if not sep:
            continue
        pairs.append((k.strip(), v.strip()))
    return pairs


def _parse_metrics_brace(m):
    """花括号形态记录行 → record dict；结构不符 → None（保守丢弃，不猜）。
    redroid/Android 13 实测形态：N: {type, (MM-DD HH:MM:SS.mmm), (uid, pid, uid), (k=v, ...)}
    reviewer-4 缺陷 1：保留时间字段——归一为无空白 token tstr（"12-12T01:58:35.866"），
    内容指纹必须含时间戳，否则「同内容仅时间不同」（旧记录淘汰+新记录复用/序号轮转）
    会漏报；kv 切分改 _split_kv_pairs（深度感知，值含空格/嵌套花括号不碎）。"""
    fm = re.match(r"\s*([^,{(]+?)\s*,\s*\(([^)]*)\)\s*,\s*\(([^)]*)\)\s*(?:,\s*\((.*)\))?\s*$",
                  m.group(2))
    if not fm:
        return None
    tstr = re.sub(r"\s+", "T", (fm.group(2) or "").strip())
    uid_fields = [x.strip() for x in fm.group(3).split(",") if x.strip()]
    uid = ""
    for f_ in reversed(uid_fields):
        if f_.isdigit():
            uid = f_
            break
    if not uid and uid_fields:
        uid = uid_fields[-1]
    upid = uid_fields[1] if len(uid_fields) >= 2 else ""
    kv = {}
    if fm.group(4):
        for k, v in _split_kv_pairs(fm.group(4)):
            if k and re.fullmatch(r"[A-Za-z0-9_.#-]+", k):
                kv[k] = v
    return {"idx": m.group(1), "type": fm.group(1).strip(), "id": m.group(1),
            "uid": uid, "pkg": kv.get("callingPackage", ""), "pid": upid,
            "ts": 0, "tstr": tstr, "kv": kv}


def parse_metrics(raw, pid=None, uid=None):
    """dumpsys media.metrics 解析（语义承自 tvmetrics.sh）：返回 (records, header_lines)。
    record = {type,id,uid,pkg,pid,ts,kv}。兼容两种记录形态：
      方括号（TCL 真机口径）: N: [type:id:uid:pkg:::ts_ns:nkv:k=v:...]
      花括号（redroid 实测）: N: {type, (时间), (uid, pid, uid), (k=v, ...)}
    过滤：pid/uid 任一命中保留；pkg==PKG 的记录恒保留；两者皆 None → 全收（旧语义）。"""
    records, headers = [], []
    for line in raw.splitlines():
        if METRICS_HEADER_RE.search(line):
            headers.append("# " + line.strip())
            continue
        m = re.match(r"\s*(\d+): \[(.*)\]\s*$", line)
        if m:
            toks = m.group(2).split(":")
            if len(toks) < 10:
                continue
            f = toks[:10]
            try:
                ts = int(f[8]) // 10 ** 9
            except ValueError:
                ts = 0
            nkv = int(f[9]) if f[9].isdigit() else -1
            kv = {}
            for tok in (toks[10:10 + nkv] if nkv > 0 else toks[10:]):
                k, _, v = tok.partition("=")
                if k:
                    kv[k] = v
            rec = {"idx": m.group(1), "type": f[1], "id": f[2], "uid": f[3],
                   "pkg": f[4], "pid": f[6], "ts": ts, "kv": kv}
        else:
            m2 = re.match(r"\s*(\d+): \{(.*)\}\s*$", line)
            if not m2:
                continue
            rec = _parse_metrics_brace(m2)
            if rec is None:
                continue
        if pid is None and uid is None:
            records.append(rec)
            continue
        if ((pid and rec.get("pid") == str(pid)) or (uid and rec.get("uid") == str(uid))
                or rec.get("pkg") == PKG):
            records.append(rec)
    return records, headers


def metrics_snapshot_text(raw, pid, uid=None):
    """→ 可留档/diff 的快照文本（记录行含 id=，聚合行含 codecs）。
    reviewer-4 缺陷 1：记录行追加可选 t=<时间 token> 与无损 kv=<JSON> 尾——
    人类可读 token 以空白拼接，含空格/嵌套花括号的值（audiotrack.attributes）
    往返解析会碎成伪键，指纹必须能无损往返；旧格式行（无 kv= 尾）仍可按旧
    解析路径读取（历史夹具/既有轮次证据兼容）。"""
    records, headers = parse_metrics(raw, pid=pid, uid=uid)
    lines = list(headers)
    import collections
    import json as _json
    codec_counts = collections.Counter()
    for r in sorted(records, key=lambda r: int(r["id"]) if r["id"].isdigit() else 0):
        kvs = " ".join(f"{k}={r['kv'][k]}" for k in sorted(r["kv"]))
        tpart = f" t={r['tstr']}" if r.get("tstr") else ""
        kv_json = _json.dumps(r["kv"], ensure_ascii=False, separators=(",", ":"),
                              sort_keys=True)
        parts = [f"[{r['type']}] id={r['id']} uid={r['uid'] or '-'}",
                 f"pkg={r['pkg'] or '-'} pid={r['pid'] or '-'} ts={r['ts']}{tpart}"]
        if kvs:
            parts.append(kvs)
        parts.append(f"kv={kv_json}")
        lines.append(" ".join(parts))
        if "android.media.mediacodec.codec" in r["kv"]:
            codec_counts[r["kv"]["android.media.mediacodec.codec"]] += 1
    lines.append(f"# records_total={len(records)}")
    if codec_counts:
        lines.append("# codecs: " + " ".join(f"{k}x{v}" for k, v in sorted(codec_counts.items())))
    if not records:
        lines.append("# 注意: 0 条 finalized 记录 ≠ 解码健康（指标有结算周期）")
    return "\n".join(lines)


_SNAP_REC_RE = re.compile(
    r"^\[([^\]]*)\] id=(\S+) uid=(\S+) pkg=(\S*) pid=(\S+) ts=(\d+)"
    r"(?: t=(\S+))? (.*)kv=(\{.*\})\s*$")
_SNAP_REC_LEGACY_RE = re.compile(
    r"^\[([^\]]*)\] id=(\S+) uid=(\S+) pkg=(\S*) pid=(\S+) ts=(\d+) (.*)$")


def snapshot_records(text):
    """解析快照文本中的记录行——锚定记录行行首 '[type] id='。
    绝不用 findall(r"id=(\\d+)") 裸匹配：那会把快照行里 uid=/pid= 的
    数字子串误当记录 id（reviewer-2 缺陷 3 指出的碰撞面）。
    双格式：新格式（可选 t= + 无损 kv= JSON 尾，reviewer-4 缺陷 1）优先；
    旧格式（空白拼接 kv token）兜底——历史夹具与既有轮次证据文件兼容。"""
    recs = []
    for line in (text or "").splitlines():
        m = _SNAP_REC_RE.match(line)
        if m:
            try:
                kv = json.loads(m.group(9))
                if not isinstance(kv, dict):
                    kv = {}
            except (ValueError, TypeError):
                kv = {}
            recs.append({"type": m.group(1), "id": m.group(2), "uid": m.group(3),
                         "pkg": m.group(4), "pid": m.group(5), "ts": int(m.group(6)),
                         "tstr": m.group(7) or "", "kv": kv})
            continue
        m = _SNAP_REC_LEGACY_RE.match(line)
        if not m:
            continue
        kv = {}
        for tok in m.group(7).split():
            k, _, v = tok.partition("=")
            if k and re.fullmatch(r"[A-Za-z0-9_.#-]+", k):
                kv[k] = v
        recs.append({"type": m.group(1), "id": m.group(2), "uid": m.group(3),
                     "pkg": m.group(4), "pid": m.group(5), "ts": int(m.group(6)),
                     "tstr": "", "kv": kv})
    return recs


def _record_fingerprint(r):
    """记录内容指纹（reviewer-3 缺陷 1 + reviewer-4 缺陷 1）：
    type+ts+tstr+uid+pid+pkg+排序 kv——绝不含 dump 行首序号或记录 id。
    花括号形态记录体没有独立稳定 id（其 id 即行首 dump 序号）；列表因过期/
    容量淘汰前移时旧记录换新序号会被误当新增，新记录复用旧序号则漏报。
    内容指纹是唯一可靠差集键。reviewer-4 缺陷 1：指纹必须含时间戳
    （ts/tstr）且 kv 无损（新格式经 JSON 尾往返）——否则「同内容仅时间
    不同」的淘汰+复用会漏报，含空格/嵌套花括号的 kv 变化不可识别。"""
    return (r.get("type", ""), str(r.get("ts", "")), r.get("tstr", "") or "",
            str(r.get("uid", "")), str(r.get("pid", "")), str(r.get("pkg", "")),
            tuple(sorted((str(k), str(v)) for k, v in (r.get("kv") or {}).items())))


def metrics_new_records(pre_text, post_text):
    """post ⊖ pre 的新增记录（内容指纹多重集计数）→ 新记录 dict 列表。
    差集键为内容指纹而非行首 dump 序号/记录 id（reviewer-3 缺陷 1）：
    序号在环形缓冲淘汰下不稳定（旧记录前移换号 ≠ 新增，复用旧号 ≠ 免检）。
    多重集语义：post 中与 pre 相同内容的记录按 pre 计数逐一抵销，
    超出部分（含第 N 份同内容重复）才判新增；记录 id 字段不参与比较。"""
    import collections
    pre_counts = collections.Counter(_record_fingerprint(r) for r in snapshot_records(pre_text))
    new = []
    for r in snapshot_records(post_text):
        fp = _record_fingerprint(r)
        if pre_counts.get(fp, 0) > 0:
            pre_counts[fp] -= 1
            continue
        new.append(r)
    return new


def metrics_new_ids(pre_text, post_text):
    """新增记录 id 数（post ⊖ pre）。"""
    return len(metrics_new_records(pre_text, post_text))


DECODE_KV_PREFIXES = ("android.media.mediacodec", "android.media.codec", "android.media.player")
DECODE_TYPE_PREFIXES = ("media.codec", "media:frame", "video.decoder", "codec.")
PLAYER_TYPE_PREFIXES = ("audio.",)


def classify_playback_records(recs, app_uid=""):
    """播放证据分级 → (解码类, 播放会话类, 其它)。
    解码类：type 为 media.codec/media:frame/video.decoder/codec.* 或 kv 含
    android.media.mediacodec*/android.media.codec*/android.media.player* 字段；
    播放会话类：audio.* 且可归因本 App（pkg==PKG 或 uid==app_uid）——
    播放窗口的音频焦点/track 事件即播放器会话行为（redroid 实测 buffer 无
    mediacodec 记录时这是可得的最强播放证据）；
    其它：不足以证明解码健康，不计入 PASS 证据。"""
    dec, plr, oth = [], [], []
    for r in recs:
        t = r.get("type", "")
        kvs = r.get("kv", {})
        if any(t.startswith(p) for p in DECODE_TYPE_PREFIXES) or \
                any(k.startswith(DECODE_KV_PREFIXES) for k in kvs):
            dec.append(r)
        elif any(t.startswith(p) for p in PLAYER_TYPE_PREFIXES) and \
                (r.get("pkg") == PKG or (app_uid and r.get("uid") == str(app_uid))):
            plr.append(r)
        else:
            oth.append(r)
    return dec, plr, oth


def dirty_scan(apk_path, keywords):
    """APK 洁净性扫描：解压 .dex/.so/resources.arsc 搜关键字字节。
    → (rc, detail)；rc 0=CLEAN 1=DIRTY 2=扫描失败/不可证。APK 是 zip，必须解压后搜。
    严格判据（reviewer-2 缺陷 5）：统计成功读取的目标数；任一扫描目标读取异常、
    zip 内无 dex（空扫描面）或缺 resources.arsc → rc=2（CLEAN 不可证）——
    空扫描/全部读取失败绝不得伪装成 CLEAN 放行。"""
    pats = [p.encode() for p in keywords.split("|") if p]
    try:
        z = zipfile.ZipFile(apk_path)
    except Exception as e:
        return 2, f"APK 无法按 zip 解析: {e}"
    hits, errors = [], []
    scanned = {"dex": 0, "so": 0, "arsc": 0}
    for name in z.namelist():
        if name.endswith(".dex"):
            kind = "dex"
        elif name.endswith(".so"):
            kind = "so"
        elif name == "resources.arsc":
            kind = "arsc"
        else:
            continue
        try:
            data = z.read(name)
        except Exception as e:
            errors.append(f"{name}: {e}")
            continue
        scanned[kind] += 1
        for p in pats:
            i = data.find(p)
            if i >= 0:
                hits.append(f"{name}: 关键字 '{p.decode()}' @ offset {i}")
    if hits:
        return 1, "DIRTY: " + "; ".join(hits[:10])
    if errors:
        return 2, (f"UNVERIFIED: {len(errors)} 个扫描目标读取失败"
                   f"（例: {errors[0][:100]}）——洁净性不可证，不得按 CLEAN 放行")
    if scanned["dex"] == 0:
        return 2, "UNVERIFIED: zip 内无 .dex（空扫描面）——洁净性不可证"
    if scanned["arsc"] == 0:
        return 2, "UNVERIFIED: zip 内缺 resources.arsc（扫描面不完整）——洁净性不可证"
    return 0, (f"CLEAN: 扫描 {scanned['dex']} 个 dex + {scanned['so']} 个 so + "
               f"resources.arsc（成功读取 {sum(scanned.values())} 个目标），"
               f"关键字 [{keywords}] 无命中")


def aggregate_verdict(asserts):
    """→ FAIL > UNVERIFIED > PASS；空列表=UNVERIFIED（没跑任何断言不算过）。"""
    if not asserts:
        return "UNVERIFIED"
    vs = [a["verdict"] for a in asserts]
    if "FAIL" in vs:
        return "FAIL"
    if "UNVERIFIED" in vs:
        return "UNVERIFIED"
    return "PASS"


def _step_matches(sid, slug, s):
    """选择子匹配：s==id、slug==s、id 以 s-'开头（前缀）、'NN-slug*' 复合形态。"""
    if s == sid or slug == s:
        return True
    if sid.startswith(s + "-"):
        return True
    if "-" in s:
        num, _, rest = s.partition("-")
        if num == sid and rest and (slug == rest or slug.startswith(rest + "-")):
            return True
    return False


def select_steps(only):
    """--only 选择子（逗号分隔；NN / NN-slug / slug；纯数字补零）→ 步骤列表。"""
    if not only:
        return list(STEPS)
    sels = []
    for s in only.split(","):
        s = s.strip()
        if not s:
            continue
        if re.fullmatch(r"\d+", s):
            s = f"{int(s):02d}"
        sels.append(s)
    if not sels:
        raise RoundError(f"--only '{only}' 无有效选择子")
    out = []
    for st in STEPS:
        sid, slug = st[0], st[1]
        if any(_step_matches(sid, slug, s) for s in sels):
            out.append(st)
    if not out:
        raise RoundError(f"--only '{only}' 未匹配任何步骤。可用: " +
                         " ".join(st[0] for st in STEPS))
    return out


# ------------------------------------------------------------------ 设备封装

class Device:
    """一切设备操作强制 -s <serial>；serial 构造时即硬校验。"""

    def __init__(self, serial, log=None, runner=None):
        self.serial = validate_serial(serial)
        self.log = log or (lambda m: None)
        self.runner = runner        # 可注入 subprocess.run 兼容 callable（离线 selftest 用）

    def _exec(self, args, timeout=60):
        return run_adb(self.serial, args, timeout=timeout, runner=self.runner)

    def _run(self, args, timeout=60, binary=False):
        r = self._exec(args, timeout=timeout)
        if r.timed_out:
            raise RoundError(f"adb 命令超时({timeout}s): {' '.join(args[:4])}...")
        if binary:
            if r.rc != 0:
                raise RoundError(f"adb 失败 rc={r.rc}: {' '.join(args[:4])}: "
                                 + r.stderr[:200])
            return r.raw
        out = r.stdout
        errtxt = r.stderr
        return out if r.rc == 0 else f"{out}\n[stderr] {errtxt}"

    def shell(self, cmd, timeout=60):
        return self._run(["shell", cmd], timeout=timeout)

    def shr(self, cmd, timeout=60):
        """结构化命令通道：→ CmdResult(rc/stdout/stderr/raw/timed_out)。
        需要判定成败的关键证据通道一律用本接口——绝不拿空 stdout 猜结果。"""
        return self._exec(["shell", cmd], timeout=timeout)

    def pull(self, remote, local, timeout=120):
        """adb pull → CmdResult（结构化通道，selftest 可注入 runner；
        APK 留档等关键步骤不再裸调 subprocess，超时/失败语义与 shr 一致）。"""
        return self._exec(["pull", remote, str(local)], timeout=timeout)

    def sh(self, cmd, timeout=60):
        """文本便利版：只取 stdout（超时 → 空串；stderr 丢弃）。
        仅限能从文本内容自行判定的调用点；关键通道必须用 shr。"""
        return self.shr(cmd, timeout=timeout).stdout

    def devices_online(self):
        try:
            r = subprocess.run(["adb", "devices"], capture_output=True, timeout=15)
        except subprocess.TimeoutExpired:
            return False
        for line in r.stdout.decode(errors="replace").splitlines():
            parts = line.split()
            if len(parts) >= 2 and parts[0] == self.serial and parts[1] == "device":
                return True
        return False

    def screencap(self, path):
        """exec-out screencap -p → 校验 PNG 魔数/IEND → 落盘。→ True/False。"""
        try:
            data = self._run(["exec-out", "screencap", "-p"], timeout=30, binary=True)
        except RoundError as e:
            self.log(f"screencap 失败: {e}")
            return False
        if not data or data[:8] != b"\x89PNG\r\n\x1a\n" or b"IEND" not in data[-64:]:
            self.log(f"screencap 输出非法 PNG（{len(data or b'')} 字节）")
            return False
        Path(path).write_bytes(data)
        return True

    def uidump(self, remote):
        """uiautomator dump → 取回字节。→ bytes 或 None（rc≠0/无 dumped to 均失败）。"""
        r = self.shr(f"uiautomator dump '{remote}'", timeout=45)
        if not r.ok or "dumped to" not in r.stdout:
            detail = "timeout" if r.timed_out else (
                (r.stderr or r.stdout or "<无输出>").strip().replace("\n", " ")[:200])
            self.log(f"uidump 失败（{remote.rsplit('/', 1)[-1]}）rc={r.rc} "
                     f"timed_out={r.timed_out}: {detail}")
            return None
        try:
            data = self._run(["exec-out", "cat", remote], timeout=30, binary=True)
        except RoundError as e:
            self.log(f"uidump 取回失败: {e}")
            return None
        self.shr(f"rm -f '{remote}'")
        return data if data else None


# ------------------------------------------------------------------ 轮次上下文

class Step:
    def __init__(self, spec):
        self.id, self.slug, self.name, self.page, self.expect, self.risk = spec
        self.asserts = []          # [{id,verdict,detail,expected,actual,category}]
        self.verdict = None
        self.duration_s = 0
        self.screenshot = None
        self.notes = ""
        self.t0 = 0.0

    @property
    def label(self):
        return f"{self.id}-{self.slug}"


class Round:
    def __init__(self, out_dir, dev, only=None, apk=None):
        self.out = Path(out_dir)
        self.dev = dev
        self.only = only
        self.apk = apk
        for sub in ("screenshots", "dumps", "logs", "asserts", "evidence"):
            (self.out / sub).mkdir(parents=True, exist_ok=True)
        self._runlog = open(self.out / "run.log", "a", encoding="utf-8")
        self._jsonl = open(self.out / "results.jsonl", "a", encoding="utf-8")
        self.steps = []
        self.cur = None
        self.started = datetime.datetime.now()
        self.geometry = None           # (w, h, scale)
        self.channels = {}             # logcat/dropbox/media_metrics/uiautomator/screencap
        self.app_version = ""
        self.version_code = ""
        self.crash_baseline_n = -1
        self.crash_channel_ok = False
        self.logcat_ok = False
        self.contaminated = None       # (step_id, phase)
        self.round_failed = False
        self.uid_seq = 0
        self.device_lock = ""          # H1：本轮持有的设备锁路径（main 注入）

    # ---- 日志
    def log(self, msg):
        line = f"[emu-e2e {datetime.datetime.now():%H:%M:%S}] {msg}"
        print(line, flush=True)
        self._runlog.write(line + "\n")
        self._runlog.flush()

    def slog(self, msg):
        if self.cur is None:
            return
        p = self.out / "logs" / f"{self.cur.label}.log"
        with open(p, "a", encoding="utf-8") as f:
            f.write(f"[{datetime.datetime.now():%H:%M:%S}] {msg}\n")
        self.log(msg)

    # ---- 断言
    def record(self, aid, verdict, detail, expected="", actual=""):
        a = {"id": aid, "verdict": verdict, "detail": detail,
             "expected": expected, "actual": actual or detail,
             "category": category_of(aid)}
        self.cur.asserts.append(a)
        with open(self.out / "asserts" / f"{self.cur.label}.asserts.tsv", "a", encoding="utf-8") as f:
            f.write(f"{aid}\t{verdict}\t{detail}\n")
        self.log(f"  [{self.cur.id}] {aid} {verdict} — {detail[:160]}")
        return a

    def unverified(self, aid, reason, expected=""):
        return self.record(aid, "UNVERIFIED", reason, expected=expected)

    # ---- 设备原语
    def key(self, name, settle=0.8):
        code = keycode_for(name)               # POWER 等在这里硬拒绝
        self.dev.sh(f"input keyevent {code}")
        self.slog(f"key {name}({code})")
        time.sleep(settle)

    def tap(self, x, y):
        self.dev.sh(f"input tap {int(x)} {int(y)}")
        self.slog(f"tap {int(x)},{int(y)}")

    def swipe(self, x1, y1, x2, y2, duration_ms=300):
        self.dev.sh(f"input swipe {int(x1)} {int(y1)} {int(x2)} {int(y2)} {int(duration_ms)}")
        self.slog(f"swipe ({int(x1)},{int(y1)})->({int(x2)},{int(y2)}) {duration_ms}ms")

    def input_text(self, s):
        if not re.fullmatch(r"[A-Za-z0-9 ._+-]*", s or ""):
            raise RoundError(f"input text 仅允许 ASCII 安全字符: {s!r}")
        self.dev.sh(f"input text '{s}'")
        self.slog(f"input text {s!r}")

    def shot(self, name):
        """截图到 screenshots/<name>.png。→ Path 或 None（失败已留日志）。"""
        p = self.out / "screenshots" / f"{name}.png"
        ok = self.dev.screencap(p)
        self.slog(f"screenshot {name} -> {'OK' if ok else 'FAILED'} ({p})")
        if not ok:
            return None
        if p.stat().st_size < 100:
            self.log(f"WARN: 截图 {name} 过小({p.stat().st_size}B)，视为失败")
            return None
        return p

    def dump(self, tag):
        """uiautomator dump → dumps/<tag>.xml。→ (ok, root|None, path)。"""
        self.uid_seq += 1
        remote = f"/sdcard/e2e-uidump-{os.getpid()}-{self.uid_seq}.xml"
        local = self.out / "dumps" / f"{tag}.xml"
        for attempt in (1, 2):
            try:
                data = self.dev.uidump(remote)
            except Exception as e:
                # 通道异常（如 uiautomator 报 could not get idle state / adb 故障）
                # 优雅降级为一次失败尝试，交下一次重试/上层退避，绝不炸步骤主流程。
                data = None
                self.slog(f"dump {tag} 第 {attempt} 次尝试异常: {e!r}")
            if data:
                try:
                    root = ET.fromstring(data)
                    local.write_bytes(data)
                    self.slog(f"dump {tag} OK ({len(data)}B -> {local})")
                    return True, root, local
                except ET.ParseError as e:
                    local.write_bytes(data)
                    self.slog(f"dump {tag} XML 解析失败: {e}")
            self.slog(f"dump {tag} 第 {attempt} 次尝试失败")
            if attempt < 2:
                time.sleep(2)
        return False, None, local

    # Android 13（redroid13 实测）无 mResumedActivity 字段——前台信号按优先级回退：
    # mCurrentFocus（dumpsys window）→ topResumedActivity/mResumedActivity/mFocusedApp。
    FG_PRIMARY = "dumpsys window | grep -m1 mCurrentFocus"
    FG_FALLBACK = ("dumpsys activity activities | "
                   "grep -m1E 'topResumedActivity|mResumedActivity|mFocusedApp'")

    def _fg_line(self):
        line = self.dev.sh(self.FG_PRIMARY, timeout=20)
        if not re.search(r"[A-Za-z0-9_.]+/[.A-Za-z0-9_.$]+", line):
            line = self.dev.sh(self.FG_FALLBACK, timeout=20)
        return line

    def fg_activity(self):
        m = re.search(r"([A-Za-z0-9_.]+)/([.A-Za-z0-9_.$]+)", self._fg_line())
        return f"{m.group(1)}/{m.group(2)}" if m else ""

    def fg_focus_pkg(self):
        """前台焦点包名；无信号→空串。"""
        m = re.search(r"([A-Za-z0-9_.]+)/([.A-Za-z0-9_.$]+)", self._fg_line())
        return m.group(1) if m else ""

    # ---- 导航
    def cold_home(self):
        """force-stop + am start -W 冷启动，等待前台稳定（App 内页面连续 2 次同值）。"""
        self.dev.sh(f"am force-stop {PKG}")
        time.sleep(1.0)
        out = self.dev.sh(f"am start -W -n {PKG}/.MainActivity", timeout=30)
        self.slog("cold start: " + " | ".join(l.strip() for l in out.splitlines()
                                              if l.startswith(("Status", "TotalTime", "Error"))))
        deadline = time.time() + 20
        last, stable = "", 0
        while time.time() < deadline:
            cur = self.fg_activity()
            if cur.startswith(PKG + "/") and cur == last:
                stable += 1
                if stable >= 1:
                    return True
            else:
                last, stable = cur, 0
            time.sleep(1)
        return False

    def dismiss_exit_dialog(self, tag, retries=2):
        """残留退出弹窗查杀：dump 双 id 判据 → tap「取消」；绝不 tap「确定」。
        H2 时序补强（round-001-draft §2）：tap「取消」后 re-dump 复验确实关闭
        （≤retries 轮）；重试后仍在 → "residue"（调用方必须中止该步，不得带着
        弹窗继续导航误判）；dump 通道不可用 → "unknown"（存在性不可证，交步骤
        自身 dump 断言降级裁决）。
        → "clear"=无弹窗或复验已关闭；"residue"=弹窗仍在；"unknown"=不可核对。"""
        for attempt in range(retries + 1):
            dtag = f"{tag}-exitdlg" if attempt == 0 else f"{tag}-exitdlg-r{attempt}"
            ok, root, p = self.dump(dtag)
            if not ok:
                self.log(f"WARN: [{tag}] 弹窗守卫 dump 通道不可用——弹窗存在性不可核对，"
                         f"交步骤断言裁决")
                return "unknown"
            present, cancel_b = detect_exit_dialog(root)
            if not present:
                if attempt > 0:
                    self.log(f"[{tag}] 取消后复验：弹窗已关闭（第 {attempt} 轮）")
                return "clear"
            if cancel_b is None:
                self.log(f"WARN: [{tag}] 退出弹窗在 dump 中但无「取消」坐标——不发按键，"
                         f"判 residue")
                return "residue"
            if attempt == retries:
                self.log(f"WARN: [{tag}] 退出弹窗 {retries} 轮取消重试后仍在——判 residue"
                         f"（调用方必须中止该步）")
                return "residue"
            cx, cy = center_of(cancel_b)
            self.log(f"[{tag}] 检测到残留退出弹窗——tap「取消」关闭（红线：绝不 tap「确定」）")
            self.tap(cx, cy)
            time.sleep(1)
        return "residue"  # 理论不达（循环内已覆盖全部分支）

    def ensure_home(self, tag="ensure"):
        """回首页并清理残留退出弹窗（每步开头导航前复扫，H2）。
        → "clear"/"residue"/"unknown"（语义见 dismiss_exit_dialog）。fg 非
        MainActivity 时冷启动归位（弹窗随进程灭，clear）；fg==MainActivity 时
        弹窗查杀——residue 时调用方必须中止该步。"""
        cur = self.fg_activity()
        if not act_matches(cur, PKG + "/.MainActivity"):
            self.slog(f"ensure_home: 前台={cur or '<未知>'} → 冷启动回首页")
            self.cold_home()
            time.sleep(HOME_WAIT)
            return "clear"
        return self.dismiss_exit_dialog(tag)

    # ---- 前台污染守卫
    def guard(self, step_id, phase):
        pkg = self.fg_focus_pkg()
        if pkg == PKG:
            return True
        if not pkg:
            self.log(f"WARN: [{step_id} {phase}] 前台守卫无信号（dumpsys 空输出）——不判污染")
            return True
        time.sleep(2)
        pkg = self.fg_focus_pkg()
        if pkg == PKG or not pkg:
            return True
        ev = self.out / "evidence" / "contamination-guard.txt"
        with open(ev, "w", encoding="utf-8") as f:
            f.write(f"time={datetime.datetime.now().isoformat()}\n"
                    f"attempted_step={step_id}\nphase={phase}\nforeground_pkg={pkg}\n"
                    + self.dev.sh("dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'", timeout=20)
                    + self.dev.sh(Round.FG_FALLBACK, timeout=20))
        self.log(f"GUARD: [{step_id} {phase}] 前台被外部 App 抢占（{pkg}）——本轮中止 "
                 f"INVALID_CONTAMINATED（非 App FAIL）；不反抢、不重试、不再发按键。证据={ev}")
        self.contaminated = (step_id, phase)
        return False

    # ---- 步骤生命周期
    def begin(self, spec):
        self.cur = Step(spec)
        self.cur.t0 = time.time()
        (self.out / "asserts" / f"{self.cur.label}.asserts.tsv").write_text("", encoding="utf-8")
        (self.out / "logs" / f"{self.cur.label}.log").write_text("", encoding="utf-8")
        self.log(f"▶ [{self.cur.id}] {self.cur.name}")

    def end(self):
        c = self.cur
        c.duration_s = int(time.time() - c.t0)
        c.verdict = aggregate_verdict(c.asserts)
        p = sum(1 for a in c.asserts if a["verdict"] == "PASS")
        f_ = sum(1 for a in c.asserts if a["verdict"] == "FAIL")
        u = sum(1 for a in c.asserts if a["verdict"] == "UNVERIFIED")
        rec = {"step": c.id, "slug": c.slug, "name": c.name, "page": c.page,
               "expect_activity": c.expect, "verdict": c.verdict,
               "asserts_pass": p, "asserts_fail": f_, "asserts_unverified": u,
               "duration_s": c.duration_s,
               "screenshot": str(Path(os.path.relpath(c.screenshot, self.out))
                                 if c.screenshot else ""),
               "notes": c.notes, "assertions": c.asserts}
        self.steps.append(rec)
        with open(self.out / "results.jsonl", "a", encoding="utf-8") as fh:
            fh.write(json.dumps(rec, ensure_ascii=False) + "\n")
        shot_rel = os.path.relpath(c.screenshot, self.out) if c.screenshot else ""
        print(f"RESULT\tround={self.out.name}\tstep={c.id}\tslug={c.slug}\tverdict={c.verdict}"
              f"\tpass={p}\tfail={f_}\tunver={u}\tdur={c.duration_s}s\tshot={shot_rel}", flush=True)
        self.log(f"◀ [{c.id}] {c.verdict}（{c.duration_s}s，断言 P{p}/F{f_}/U{u}）")
        self.cur = None
        return rec

    # ---- 收尾
    def close(self):
        try:
            self._runlog.close()
        except Exception:
            pass
        try:
            self._jsonl.close()
        except Exception:
            pass


# ------------------------------------------------------------------ 步骤实现

def steps_ctx(rnd):
    """步骤内共用小工具绑定（几何/锚点换算）。"""
    w, h, scale = rnd.geometry

    def phys_band(band):
        return (int(band[0] * scale), int(band[1] * scale))

    return phys_band


def step_00(rnd):
    rnd.begin(STEPS[0])
    c = rnd.cur
    # 1. 设备在线
    if rnd.dev.devices_online():
        rnd.record("device_online", "PASS", f"adb devices: {rnd.dev.serial} state=device")
    else:
        rnd.record("device_online", "FAIL", f"adb devices 无 {rnd.dev.serial} device 状态")
        rnd.round_failed = True
        rnd.end()
        return
    # 2. 几何勘察（wm size/density → scale；后续所有坐标带据此换算）
    size_out = rnd.dev.sh("wm size")
    m = re.search(r"Physical size:\s*(\d+)x(\d+)", size_out)
    if not m:
        rnd.record("geometry", "FAIL", f"无法读取物理分辨率: {size_out.strip()[:80]}")
        rnd.round_failed = True
        rnd.end()
        return
    W, H = int(m.group(1)), int(m.group(2))
    scale = scale_for(W, H)
    rnd.geometry = (W, H, scale)
    rnd.record("geometry", "PASS", f"{W}x{H} density={rnd.dev.sh('wm density').strip()[:40]} "
                                   f"scale={scale:.4f}（画布 {DESIGN_W}x{DESIGN_H}）",
               expected=f"{W}x{H}")
    # 3. 体检快照留档
    health = []
    for cmd in ("getprop ro.build.version.release", "getprop ro.build.version.sdk",
                "wm size", "wm density", f"dumpsys package {PKG} | grep -m1 versionName",
                f"dumpsys package {PKG} | grep -m1 versionCode",
                f"dumpsys package {PKG} | grep -E 'lastUpdateTime|firstInstallTime'",
                "dumpsys window | grep -m1 mCurrentFocus",
                f"pidof {PKG}"):
        health.append(f"$ {cmd}\n{rnd.dev.sh(cmd, timeout=25)}")
    (rnd.out / "evidence" / "00-health.log").write_text("\n".join(health), encoding="utf-8")
    # 4. 冷启动
    if rnd.cold_home():
        rnd.record("cold_launch", "PASS", f"force-stop + am start -W 稳定到前台 "
                                          f"{rnd.fg_activity()}")
    else:
        rnd.record("cold_launch", "FAIL", f"冷启动 20s 未稳定到前台（最后={rnd.fg_activity()}）")
        rnd.round_failed = True
    time.sleep(HOME_WAIT)
    # 5. 版本
    pkg_dump = rnd.dev.sh(f"dumpsys package {PKG} | grep -E 'versionName|versionCode'")
    vm = re.search(r"versionName=(\S+)", pkg_dump)
    vc = re.search(r"versionCode=(\d+)", pkg_dump)
    if vm:
        rnd.app_version = vm.group(1)
        rnd.record("app_version", "PASS", f"versionName={rnd.app_version}")
    else:
        rnd.record("app_version", "FAIL", "无法读取 versionName（App 未安装？）")
    if vc:
        rnd.version_code = vc.group(1)
    # 6. 构建洁净性（硬前提）：拉已装 APK 解压扫描
    pm_path = rnd.dev.sh(f"pm path {PKG}")
    apk_path = ""
    for line in pm_path.splitlines():
        if line.startswith("package:"):
            apk_path = line[len("package:"):].strip()
            break
    if not apk_path:
        rnd.record("build_clean", "FAIL", "pm path 为空——App 未安装或无 base.apk，无法核对洁净性")
        rnd.round_failed = True
    else:
        apk_local = rnd.out / "evidence" / "app-base.apk"
        # pull 与本地合法性校验统一收口（reviewer-3 缺陷 6）：任何路径都必须
        # 记录 build_clean 断言——pull rc=0 但本地缺失/0 字节不再静默跳过。
        pull_err = ""
        r_pull = None
        try:
            r_pull = rnd.dev.pull(apk_path, apk_local)
        except Exception as e:
            pull_err = f"APK pull 调用异常: {e}"
        if pull_err:
            rnd.record("build_clean", "UNVERIFIED", f"{pull_err}——洁净性未核对")
        elif r_pull.timed_out or r_pull.rc != 0:
            rnd.record("build_clean", "UNVERIFIED",
                       f"APK pull 失败（rc={r_pull.rc}, timed_out={r_pull.timed_out}, "
                       f"stderr={r_pull.stderr[:80]!r}）——洁净性未核对")
        elif not apk_local.exists():
            rnd.record("build_clean", "UNVERIFIED",
                       "APK pull rc=0 但本地文件不存在——洁净性未核对")
        elif apk_local.stat().st_size <= 0:
            rnd.record("build_clean", "UNVERIFIED",
                       "拉取的本地 APK 为 0 字节——洁净性未核对")
        else:
            sha = hashlib.sha256(apk_local.read_bytes()).hexdigest()
            rc, detail = dirty_scan(str(apk_local), DIRTY_KEYWORDS)
            info = (rnd.out / "evidence" / "00-apk-info.txt")
            info.write_text(f"pm_path={apk_path}\nsha256={sha}\nsize={apk_local.stat().st_size}\n"
                            f"versionName={rnd.app_version}\nversionCode={rnd.version_code}\n"
                            f"dirty_keywords={DIRTY_KEYWORDS}\nscan={detail}\n", encoding="utf-8")
            if rc == 0:
                rnd.record("build_clean", "PASS", f"{detail}（sha256={sha[:16]}…，留档 {apk_local}）")
            elif rc == 1:
                rnd.record("build_clean", "FAIL", f"DIRTY_BUILD 发现插桩关键字——{detail}。"
                                                  f"中止本轮：绝不在插桩构建上出巡检结论")
                rnd.round_failed = True
            else:
                rnd.record("build_clean", "UNVERIFIED", f"洁净性扫描失败: {detail}")
    # 7. 通道阳性对照
    tag = f"EMU_E2E_PROBE_{os.getpid()}"
    rnd.dev.sh(f"log -t {tag} -p i probe-message")
    time.sleep(1.5)
    probe = rnd.dev.sh(f"logcat -d -s {tag}", timeout=25)
    (rnd.out / "evidence" / "00-logcat-probe.txt").write_text(probe, encoding="utf-8")
    if tag in probe:
        rnd.logcat_ok = True
        rnd.channels["logcat"] = "OK"
        rnd.record("logcat_probe", "PASS", f"注入日志 {tag} 读回成功，写入→读取路径贯通")
    else:
        rnd.record("logcat_probe", "UNVERIFIED",
                   f"注入日志未读回——日志通道按不可用处理，日志类断言降级（不构成无 FATAL 证据）")
        rnd.channels["logcat"] = "UNAVAILABLE"
    # 8. dropbox 崩溃基线（结构化校验：rc + 'Drop box contents' 有效头 + 非空，
    #    本地计数；废弃远端 grep -c pipeline——dumpsys 失败时远端 grep 仍输出 0，
    #    会伪装成「无崩溃」）
    drop_list = rnd.dev.shr("dumpsys dropbox", timeout=25)
    (rnd.out / "evidence" / "00-dropbox-list.txt").write_text(
        (drop_list.stdout or "")
        + ("" if drop_list.ok else f"\n[rc={drop_list.rc} stderr] {drop_list.stderr}"),
        encoding="utf-8")
    ok_db, n_db, why_db = _dropbox_pkg_count(rnd.dev)
    if ok_db:
        rnd.crash_baseline_n = n_db
        rnd.crash_channel_ok = True
        rnd.channels["dropbox"] = "OK"
        rnd.record("crash_baseline", "PASS",
                   f"dropbox 目标包条目基线 N={n_db}（rc=0+有效头校验，本地计数；本轮只判增量）")
    else:
        rnd.channels["dropbox"] = "UNAVAILABLE"
        rnd.record("crash_baseline", "UNVERIFIED",
                   f"dropbox 不可读（{why_db}）——本轮 no_new_crash 断言降级 UNVERIFIED")
    # 9. media.metrics 通道（结构化有效头校验——服务名子串判定不可靠：
    #    'No service found ... media.metrics' 等错误文本同样包含服务名）
    r_mm = rnd.dev.shr("dumpsys media.metrics | head -5", timeout=25)
    if r_mm.ok and metrics_header_ok(r_mm.stdout):
        rnd.channels["media_metrics"] = "OK"
        first = r_mm.stdout.splitlines()[0][:60] if r_mm.stdout.strip() else ""
        rnd.record("metrics_channel", "PASS", f"dumpsys media.metrics 可读（有效头命中；{first}）")
    else:
        rnd.channels["media_metrics"] = "UNAVAILABLE"
        rnd.record("metrics_channel", "UNVERIFIED",
                   f"media.metrics 无有效头（rc={r_mm.rc}；前 80 字: {r_mm.stdout[:80]!r}）"
                   f"——播放解码证据将降级")
    # 10. screencap / uiautomator 通道
    tp = rnd.out / "evidence" / "00-screen-probe.png"
    if rnd.dev.screencap(tp):
        rnd.channels["screencap"] = "OK"
        rnd.record("screen_channel", "PASS", f"screencap 可拍（{tp.name} {tp.stat().st_size}B）")
    else:
        rnd.channels["screencap"] = "UNAVAILABLE"
        rnd.record("screen_channel", "UNVERIFIED", "screencap 失败——截图断言将降级")
    ok, root, p = rnd.dump("00-probe")
    if ok and root is not None:
        rnd.channels["uiautomator"] = "OK"
        rnd.record("dump_channel", "PASS", f"uiautomator dump 可用（{len(iter_nodes(root))} 节点）")
    else:
        rnd.channels["uiautomator"] = "UNAVAILABLE"
        rnd.record("dump_channel", "UNVERIFIED", "uiautomator dump 失败——文案断言将降级")
    # 11. 网络可达性（环境类断言）
    ping = rnd.dev.sh("ping -c 1 -W 3 api.bilibili.com", timeout=20)
    if "1 received" in ping:
        rnd.record("network_reachability", "PASS", "api.bilibili.com ping 0 丢包")
    else:
        rnd.record("network_reachability", "FAIL",
                   f"api.bilibili.com 不可达: {ping.strip().splitlines()[-1][:80] if ping.strip() else '<空>'}")
    rnd.end()


def _shot_assert(rnd, name, expect_activity=None, extra_notes=None):
    """通用：截图 + 非黑断言（非播放步骤）。→ shot path or None。"""
    shot = rnd.shot(name)
    if shot is None:
        rnd.unverified("screen_not_blank", "截图通道失败，非黑断言未执行")
        return None
    rnd.cur.screenshot = shot
    try:
        verdict, detail = pngstat.check_not_blank(str(shot))
    except SystemExit:
        rnd.unverified("screen_not_blank", "pngstat 判据异常")
        return shot
    rnd.record("screen_not_blank", verdict, f"{detail}（{shot.name}）")
    return shot


def _assert_activity(rnd, expect, soft=None, label=None, cur=None):
    """前台断言 → bool（是否达期望前台）。
    cur：调用方已采集的前台值（reviewer-5 H5/H12）——门控与断言复用同一次 fg
    查询结果，杜绝「断言一次查询 + 分支另一次查询」的分裂（两次独立查询之间
    播放器秒退会造成断言与后续分支不一致：截图拍错页仍 PASS、metrics 静默跳过）。
    返回 True 仅当 act_matches 命中期望；软着陆/不符均返回 False，调用方据此
    门控播放/形态等后续断言（False 时后续断言必须显式记 UNVERIFIED，不得省略）。"""
    if cur is None:
        cur = rnd.fg_activity()
    rnd.slog(f"fg_activity={cur}")
    exp = expect or rnd.cur.expect
    if not exp:
        return True
    if act_matches(cur, exp):
        rnd.record("activity", "PASS", f"前台={cur}（期望 {label or exp}）", expected=exp, actual=cur)
        return True
    elif soft and act_matches(cur, soft):
        rnd.unverified("activity", f"前台={cur}，未达期望 {exp} 但落在软着陆 {soft}"
                                   "（导航推测未证实，非缺陷定论）", expected=exp)
        return False
    else:
        rnd.record("activity", "FAIL", f"前台={cur or '<未知>'}，期望 {exp}", expected=exp, actual=cur)
        return False


def _dump_text(rnd, root, needle):
    if root is None:
        return False
    return any(needle in node_label(n) for n in iter_nodes(root))


def _deep_text(rnd, texts, root=None, dump_tag=None, label=None, dynamic=False, aid="deep_text"):
    """dump 文案断言。texts='A|B|C' 全命中 PASS；缺失 → 缺的列出。
    dynamic=True 时全缺 → UNVERIFIED（数据驱动内容，不判 FAIL）。"""
    aid_l = f"{aid}:{label}" if label else aid
    if root is None and dump_tag:
        ok, root, _ = rnd.dump(dump_tag)
        if not ok:
            rnd.unverified(aid_l, f"dump 通道不可用，文案断言未执行: {texts}")
            return
    if root is None:
        rnd.unverified(aid_l, f"无 dump 可用，文案断言未执行: {texts}")
        return
    cand = [t for t in texts.split("|") if t]
    missing = [t for t in cand if not any(t in node_label(n) for n in iter_nodes(root))]
    if not missing:
        rnd.record(aid_l, "PASS", f"全部命中: {texts}")
    elif dynamic and len(missing) == len(cand):
        rnd.unverified(aid_l, f"动态内容全部缺失: {missing}（数据驱动区块，接口/数据态可能不含，"
                              f"不判 FAIL；dump 已留档）")
    else:
        rnd.record(aid_l, "FAIL", f"缺失文案: {missing}（dump 已留档）",
                   expected=texts, actual="missing=" + "|".join(missing))


def _anchor_missing(rnd, aid, reason, root):
    """H2(c)：锚点缺失时的 UNVERIFIED 记录——若 dump 恰为退出弹窗（exit_cancel/
    exit_confirm 双 id 在场）则显式标注「弹窗污染」：残留弹窗使页面 dump 只剩
    少数节点，锚点必然缺失，不得误读为入口/页面缺失（round-001-draft §2a 案例：
    05-home/09-tabrow 均 9 节点弹窗 dump）。"""
    if root is not None:
        present, _cb = detect_exit_dialog(root)
        if present:
            rnd.unverified(aid, reason + "；且 dump 为退出弹窗（exit_cancel/exit_confirm 在场）"
                               "——判弹窗污染（残留弹窗），非入口/页面缺失")
            return
    rnd.unverified(aid, reason)


def _dropbox_pkg_count(dev):
    """dropbox 目标包条目计数（结构化）：取 --print 全文后本地计数。
    校验 rc=0 + 非空输出 + 'Drop box contents' 有效头；任一不满足 → (False, None, 原因)。
    绝不用远端 'grep -c' pipeline：dumpsys 失败时远端 grep 仍会输出 0，
    会被误读成「无新增崩溃」。→ (ok, n|None, detail)。"""
    r = dev.shr("dumpsys dropbox --print", timeout=90)
    out = r.stdout or ""
    if r.timed_out:
        return False, None, "dumpsys dropbox --print 超时"
    if not r.ok:
        return False, None, f"dumpsys dropbox --print 失败 rc={r.rc} stderr={r.stderr[:120]!r}"
    if not out.strip():
        return False, None, "dumpsys dropbox --print 空输出"
    if "Drop box contents" not in out:
        return False, None, f"无 'Drop box contents' 有效头（前 120 字: {out[:120]!r}）"
    n = len(re.findall(r"^Process: " + re.escape(PKG) + r"\b", out, re.M))
    return True, n, ""


def _no_new_crash(rnd, step_slug):
    if not rnd.crash_channel_ok:
        rnd.unverified("no_new_crash", "崩溃证据通道/基线不可用（见 evidence/00-dropbox-list.txt）")
        return
    ok_db, n, why = _dropbox_pkg_count(rnd.dev)
    if not ok_db:
        # 通道中途失效：如实降级，绝不按「计数未增」记 PASS
        rnd.unverified("no_new_crash", f"dropbox 通道校验失败（{why}）——增量不可判，不记 PASS")
        return
    if n > rnd.crash_baseline_n:
        # 抓新增条目全文留证
        full = rnd.dev.shr("dumpsys dropbox --print", timeout=90)
        sections = [s for s in (full.stdout or "").split("=" * 40)
                    if f"Process: {PKG}" in s and s.strip()]
        p = rnd.out / "asserts" / f"{step_slug}-crash-check.txt"
        p.write_text(f"baseline={rnd.crash_baseline_n} now={n}\n" + "=" * 40 +
                     "\n".join(sections[-5:]), encoding="utf-8")
        rnd.record("no_new_crash", "FAIL",
                   f"dropbox 目标包条目增加: {rnd.crash_baseline_n}→{n}（全文 {p}）")
    else:
        rnd.record("no_new_crash", "PASS",
                   f"dropbox 无新增目标包崩溃（{rnd.crash_baseline_n}→{n}；"
                   f"限定 dropbox 通道，rc+有效头已校验）")


def _pixel_diff(rnd, pa, pb, thr, label, fail_verdict="FAIL"):
    aid = f"pixel_diff:{label}"
    if pa is None or pb is None or not Path(pa).exists() or not Path(pb).exists():
        rnd.unverified(aid, "对比截图缺失（前序步骤未跑/截图失败？）")
        return
    try:
        d = pngstat.mean_diff(str(pa), str(pb))
    except (ValueError, SystemExit) as e:
        rnd.unverified(aid, f"pngstat 错误: {e}")
        return
    md = d["meandiff"]
    if md >= thr:
        rnd.record(aid, "PASS", f"MEANDIFF={md} >= {thr}（{d}）")
    else:
        rnd.record(aid, fail_verdict, f"MEANDIFF={md} < {thr} 未达（{d}）",
                   expected=f">={thr}", actual=f"meandiff={md}")


def _nav_to_histfav(rnd, tag_prefix):
    """05/06 共用路径：首页「在追」tab → 「我的常看」入口卡。→ True=到达 histfav 页。"""
    ok, root, _ = rnd.dump(f"{tag_prefix}-home")
    if not ok:
        rnd.unverified("nav_follow_tab", "home dump 通道不可用")
        return False
    w, h, scale = rnd.geometry
    band = (int(TAB_BAND[0] * scale), int(TAB_BAND[1] * scale))
    hit = find_anchor(iter_nodes(root), "在追", rid_suffix="tab_title", band=band)
    if hit is None:
        hit = find_anchor(iter_nodes(root), "在追", band=band)
    if hit is None:
        _anchor_missing(rnd, "nav_follow_tab", "home dump 无「在追」tab 锚点（dump 已留档）", root)
        return False
    cx, cy = center_of(hit[0])
    rnd.tap(cx, cy)
    time.sleep(4)
    ok2, root2, _ = rnd.dump(f"{tag_prefix}-follow")
    if not ok2:
        rnd.unverified("nav_my_follow_card", "在追页 dump 通道不可用")
        return False
    hit2 = find_anchor(iter_nodes(root2), "我的常看")
    if hit2 is None:
        _anchor_missing(rnd, "nav_my_follow_card",
                        "在追页 dump 无「我的常看」入口卡锚点（dump 已留档）", root2)
        return False
    cx2, cy2 = center_of(hit2[0])
    rnd.tap(cx2, cy2)
    time.sleep(SEARCH_WAIT)
    return True


def step_01(rnd):
    rnd.begin(STEPS[1])
    time.sleep(HOME_DATA_WAIT)   # ≥2s 风控闸门 + 网络
    _shot_assert(rnd, "01-home-default")
    _assert_activity(rnd, PKG + "/.MainActivity")
    _no_new_crash(rnd, "01-home-default")
    ok, root, _ = rnd.dump("01-home")
    if ok and root is not None:
        _deep_text(rnd, "推荐|在追", root=root, label="首页tab锚点")
    else:
        rnd.unverified("deep_text:首页tab锚点", "dump 通道不可用")
    rnd.end()


def step_02(rnd):
    rnd.begin(STEPS[2])
    rnd.cold_home()
    time.sleep(HOME_WAIT)
    rnd.key("DPAD_UP")       # 内容区 → tab 行
    rnd.key("DPAD_RIGHT")    # 推荐 → 影视
    rnd.key("DPAD_RIGHT")    # 影视 → 动画
    time.sleep(2)
    _shot_assert(rnd, "02-home-tab-walk")
    _assert_activity(rnd, PKG + "/.MainActivity")
    prev = rnd.out / "screenshots" / "01-home-default.png"
    cur = rnd.cur.screenshot
    _pixel_diff(rnd, prev, cur, DIFF_PAGE, "tab切页视觉变化")
    _no_new_crash(rnd, "02-home-tab-walk")
    rnd.end()


def step_03(rnd):
    rnd.begin(STEPS[3])
    if rnd.ensure_home("03") == "residue":
        rnd.unverified("exit_dialog_residue",
                       "取消重试（≤2 轮）后退出弹窗仍在——中止该步：不发导航按键，"
                       "避免把弹窗误判为页面异常（弹窗 dump 已留档）")
        _no_new_crash(rnd, "03-bubble-histfav-entry")
        rnd.end()
        return
    time.sleep(2)
    ok, root, _ = rnd.dump("03-bubbles")
    if not ok:
        rnd.unverified("bubble_histfav_entry", "dump 通道不可用，无法核对「历史/收藏」气泡存在性")
        _no_new_crash(rnd, "03-bubble-histfav-entry")
        rnd.end()
        return
    w, h, scale = rnd.geometry
    band = (0, int(BUBBLE_BAND[1] * scale))
    hit = find_anchor(iter_nodes(root), "历史/收藏", band=band)
    if hit is None:
        # 气泡行服务端数据驱动：无该气泡 ≠ 入口坏（弹窗污染时显式标注，H2c）
        _anchor_missing(rnd, "bubble_histfav_entry",
                        "当前气泡行（服务端数据驱动）无「历史/收藏」气泡——入口不存在≠入口坏，"
                        "如实记录（dump 已留档）", root)
        _no_new_crash(rnd, "03-bubble-histfav-entry")
        rnd.end()
        return
    cx, cy = center_of(hit[0])
    rnd.tap(cx, cy)
    time.sleep(4)
    _shot_assert(rnd, "03-bubble-histfav-entry")
    _assert_activity(rnd, PKG + "/.HistoryActivity")
    _no_new_crash(rnd, "03-bubble-histfav-entry")
    rnd.key("BACK")
    rnd.end()


def _wait_fg(rnd, expect, timeout_s=5.0, interval=0.5):
    """短轮询前台（转场宽容窗口）：窗口内某刻 fg 命中期望 → True；超时 → False
    （调用方据此记断言，绝不把转场瞬态误判为到达/未达）。"""
    deadline = time.time() + timeout_s
    while True:
        if act_matches(rnd.fg_activity(), expect):
            return True
        if time.time() >= deadline:
            return False
        time.sleep(interval)


def _has_rid(root, tail):
    """dump 中是否存在 resource-id 末段 == tail 的节点。⚠️ uiautomator 仅排除
    GONE 子树：INVISIBLE 节点仍出现在 dump 中且无 visible-to-user 判别字段
    → 在场 ≠ VISIBLE（仅能证 GONE 缺席，不得据在场推断可见）。root=None → False。"""
    if root is None:
        return False
    return any((n.get("resource-id") or "").endswith("/" + tail)
               for n in iter_nodes(root))


def _bounds_on_screen(b, w, h):
    """bounds 完全落在屏幕 [0,w)×[0,h) 内（tap/可见断言口径；屏外已布局节点
    也在 dump 中，勿以在场代替屏内）。"""
    return bool(b) and 0 <= b[0] < w and 0 <= b[1] < h and 0 < b[2] <= w and 0 < b[3] <= h


def _bounds_intersects_screen(b, w, h):
    """bounds 与屏幕矩形有重叠（容器在场口径，比完全屏内宽松）。"""
    return bool(b) and b[0] < w and b[1] < h and b[2] > 0 and b[3] > 0


def _rid_bounds(root, tail):
    """首个 resource-id 末段 == tail 且有合法 bounds 的节点 bounds；无 → None。"""
    if root is None:
        return None
    for n in iter_nodes(root):
        if (n.get("resource-id") or "").endswith("/" + tail):
            b = parse_bounds(n.get("bounds"))
            if b:
                return b
    return None


def _any_rid_on_screen(root, tail, w, h):
    """是否存在末段 == tail 且 bounds 完全屏内的节点。"""
    if root is None:
        return False
    return any((n.get("resource-id") or "").endswith("/" + tail)
               and _bounds_on_screen(parse_bounds(n.get("bounds")), w, h)
               for n in iter_nodes(root))


# 旧 MainActivity 覆盖页（page_account.xml）非官方元素：MineActivity 重构后
# 一律不得出现。⚠️ 只认旧非官方 rid/节点，不查整页文案子串——settings 网格
# 文案由服务端 title/desc 驱动（bindSettingsFromServer/applyContainer），
# 服务端文案含「直播广场/会员影视榜」属正常数据，文案命中不构成旧页残留证据。
MINE_LEGACY_RIDS = ("live_square_entry", "vip_header", "sub_content", "page_account")


def _mine_legacy_hits(root):
    """→ 旧覆盖页 rid 命中列表（仅 rid 口径，见 MINE_LEGACY_RIDS 注释）；
    root=None → []（无证据不报命中）。"""
    if root is None:
        return []
    return [t for t in MINE_LEGACY_RIDS if _has_rid(root, t)]


def step_04(rnd):
    rnd.begin(STEPS[4])
    if rnd.ensure_home("04") == "residue":
        rnd.unverified("exit_dialog_residue",
                       "取消重试（≤2 轮）后退出弹窗仍在——中止该步：不发导航按键，"
                       "避免把弹窗误判为页面异常（弹窗 dump 已留档）")
        _no_new_crash(rnd, "04-bubble-mine")
        rnd.end()
        return
    time.sleep(2)
    # ⚠️ 红线：MineActivity 仅锚点 tap / DOWN 滚动，绝不发 OK/CENTER 盲操作
    ok, root, _ = rnd.dump("04-home")
    if not ok:
        rnd.unverified("nav_mine", "home dump 通道不可用")
        _no_new_crash(rnd, "04-bubble-mine")
        rnd.end()
        return
    w, h, scale = rnd.geometry
    band = (0, int(BUBBLE_BAND[1] * scale))
    hit = find_anchor(iter_nodes(root), "个人中心", rid_suffix="bubble_server", band=band)
    if hit is None:
        _anchor_missing(rnd, "nav_mine",
                        "home dump 无顶栏「个人中心」气泡锚点（dump 已留档）", root)
        _no_new_crash(rnd, "04-bubble-mine")
        rnd.end()
        return
    cx, cy = center_of(hit[0])
    rnd.tap(cx, cy)
    # 转场宽容等待（≤5s 短轮询）：观测不到 MineActivity → activity 断言 FAIL，
    # 不盲滚/不发其它按键（可能仍停首页，DOWN 滚首页会污染后续断言）。
    if not _wait_fg(rnd, PKG + "/.MineActivity", timeout_s=5.0):
        _assert_activity(rnd, PKG + "/.MineActivity")
        _no_new_crash(rnd, "04-bubble-mine")
        rnd.end()
        return
    shot_top = _shot_assert(rnd, "04-bubble-mine")
    _assert_activity(rnd, PKG + "/.MineActivity")
    _no_new_crash(rnd, "04-bubble-mine")
    # ⚠️ 真机 round-012 证据：未滚动顶部 dump（04-mine-top）只有首屏区块
    # （scroll_view/info_bar/mine_containers_row/history_title），uiautomator
    # 不输出屏外未布局节点——settings_title/setting_rv/setting_item_root 仅
    # 在 DOWN×12 滚动后的 04-mine-bottom dump 中出现。故顶部只断言首屏
    # scroll_view；设置区锚点一律在滚动后 dump 断言（顶部断言恒 FAIL）。
    # info_bar 初态 INVISIBLE 仍在 dump 中 → 在场恒真，仅记日志不作断言；
    # vip_bar 仅登录 + combine personalCard 才可见 → 只记日志不作断言。
    ok_top, root_top, _ = rnd.dump("04-mine-top")
    if ok_top and root_top is not None:
        if _has_rid(root_top, "scroll_view"):
            rnd.record("mine_anchor:scroll_view", "PASS", "scroll_view（页面根）在场")
        else:
            rnd.record("mine_anchor:scroll_view", "FAIL",
                       "顶部 dump 无 scroll_view 页面根（dump 已留档）",
                       expected="scroll_view", actual="missing")
        # info_bar：缺席时复 dump 一次看 GONE→在场 的异步 showInfoBar 变化，
        # 仍仅日志（在场不等于可见）。
        if _has_rid(root_top, "info_bar"):
            rnd.slog("04-mine-top: info_bar 在 dump 中（INVISIBLE 也在 dump，"
                     "在场不等于可见；仅日志）")
        else:
            time.sleep(2)
            ok_r, root_r, _ = rnd.dump("04-mine-info-retry")
            rnd.slog(f"04-mine-info-retry: info_bar_present="
                     f"{bool(ok_r and root_r is not None and _has_rid(root_r, 'info_bar'))}"
                     "（复 dump 仅日志，不作断言）")
        rnd.slog(f"04-mine-top: vip_bar_present={_has_rid(root_top, 'vip_bar')} "
                 f"mine_containers_row_present={_has_rid(root_top, 'mine_containers_row')}"
                 "（均数据 gating，仅记日志）")
    else:
        rnd.unverified("mine_anchor:scroll_view",
                       "04-mine-top dump 通道不可用，首屏锚点未执行")
    # 下滚验证可滚 + 网格项屏内可见（NestedScrollView）；禁 OK/CENTER。
    # setting_rv 仅 2 行（6 列×10 项）且 NestedScrollView 只跟随焦点——
    # 无历史时页面约 565dp 贴满屏，DOWN×12 不产生滚动位移。故 grid_visible
    # 以「至少一个 setting_item_root bounds 完全屏内」判据（屏外已布局节点
    # 在 dump 中也算在场，_has_rid 不能代替屏内证据）；pixel_diff 只在
    # 几何上确有滚动/溢出证据时才要求（否则跳过并日志说明，不恒 UNVERIFIED）。
    top_rv_bounds = _rid_bounds(root_top, "setting_rv") if ok_top and root_top is not None else None
    for _ in range(12):
        rnd.key("DPAD_DOWN", settle=0.35)
    time.sleep(1)
    shot_bot = rnd.shot("04-bubble-mine-bottom")
    ok_bot, root_bot, _ = rnd.dump("04-mine-bottom")
    if ok_bot and root_bot is not None:
        # 设置区锚点：滚动后 dump（真机顶部无设置区，见上）
        hit_st = find_anchor(iter_nodes(root_bot), "常用功能",
                             rid_suffix="settings_title")
        if hit_st is not None:
            rnd.record("mine_anchor:settings_title", "PASS",
                       "滚动后 settings_title「常用功能」在场")
        else:
            rnd.record("mine_anchor:settings_title", "FAIL",
                       "滚动后 dump 无 settings_title「常用功能」锚点（dump 已留档）",
                       expected="settings_title=常用功能", actual="missing")
        bot_rv_bounds = _rid_bounds(root_bot, "setting_rv")
        if bot_rv_bounds is not None:
            rnd.record("mine_anchor:setting_rv", "PASS", "滚动后 setting_rv 在场")
        else:
            rnd.record("mine_anchor:setting_rv", "FAIL",
                       "滚动后 dump 无 setting_rv（dump 已留档）",
                       expected="setting_rv", actual="missing")
        if _has_rid(root_bot, "setting_item_root"):
            rnd.record("mine_anchor:setting_grid", "PASS",
                       "滚动后 setting_rv 网格项（setting_item_root）在场")
        else:
            rnd.record("mine_anchor:setting_grid", "FAIL",
                       "滚动后 dump 无 setting_item_root 网格项（fallback 应恒有 10 项）",
                       expected="≥1 setting_item_root", actual="missing")
        grid_on_screen = _any_rid_on_screen(root_bot, "setting_item_root", w, h)
        if bot_rv_bounds is not None and _bounds_intersects_screen(bot_rv_bounds, w, h) and grid_on_screen:
            rnd.record("mine_scroll:grid_visible", "PASS",
                       "下滚后 setting_rv 与屏内 setting_item_root 网格项均在场"
                       "（bounds 屏内判据）")
        else:
            rnd.record("mine_scroll:grid_visible", "FAIL",
                       f"下滚后无屏内网格项（setting_rv_bounds={bot_rv_bounds} "
                       f"grid_on_screen={grid_on_screen}；dump 已留档）",
                       expected="setting_rv+屏内 setting_item_root", actual="missing/off-screen")
    else:
        bot_rv_bounds = None
        for aid in ("mine_anchor:settings_title", "mine_anchor:setting_rv",
                    "mine_anchor:setting_grid", "mine_scroll:grid_visible"):
            rnd.unverified(aid, "04-mine-bottom dump 通道不可用，滚动后锚点未执行")
    # mine_no_legacy：顶部 + 底部两个 dump 合并查旧 rid（命中即 FAIL；
    # 两个 dump 均不可用 → UNVERIFIED；任一可用且无命中 → PASS）
    _legacy_roots = [r for r in (root_top, root_bot) if r is not None]
    if _legacy_roots:
        _legacy_hits = []
        for _r in _legacy_roots:
            for _t in _mine_legacy_hits(_r):
                if _t not in _legacy_hits:
                    _legacy_hits.append(_t)
        if not _legacy_hits:
            rnd.record("mine_no_legacy", "PASS",
                       "顶部+滚动后 dump 均无旧覆盖页 rid（live_square_entry/vip_header/"
                       "sub_content/page_account；仅 rid 口径，不查服务端文案）")
        else:
            rnd.record("mine_no_legacy", "FAIL",
                       f"旧覆盖页 rid 残留：{_legacy_hits}",
                       expected="无旧覆盖页 rid", actual=str(_legacy_hits))
    else:
        rnd.unverified("mine_no_legacy", "顶部与滚动后 dump 均不可用，旧元素断言未执行")
    if ok_top and ok_bot and bot_rv_bounds is not None and (
            top_rv_bounds is None or bot_rv_bounds[1] < top_rv_bounds[1] - 1
            or bot_rv_bounds[3] > h or (top_rv_bounds is not None and top_rv_bounds[3] > h)):
        # 滚动证据：顶部无 setting_rv（设置区屏外未布局）而底部有，或 bounds
        # 有位移/溢出 → 要求视觉 diff
        _pixel_diff(rnd, shot_top, shot_bot, DIFF_PAGE, "mine页滚动视觉变化",
                    fail_verdict="UNVERIFIED")
    elif ok_top and ok_bot and top_rv_bounds is not None and bot_rv_bounds is not None:
        rnd.slog("04-mine: setting_rv bounds 下滚前后无位移且未溢出屏幕"
                 "（内容贴满屏）——跳过 pixel_diff，不强行要求视觉变化")
    else:
        # 几何证据缺失（dump 不可用）→ 仍走 _pixel_diff：截图缺失时 UNVERIFIED，
        # 截图齐备时以视觉 diff 作滚动证据（不静默缺失）
        _pixel_diff(rnd, shot_top, shot_bot, DIFF_PAGE, "mine页滚动视觉变化",
                    fail_verdict="UNVERIFIED")
    # ⚠️ 到此绝不发 OK/CENTER；BACK finish → 回 MainActivity（断言前台）
    rnd.key("BACK")
    _wait_fg(rnd, PKG + "/.MainActivity", timeout_s=3.0)   # 转场宽容等待
    _assert_activity(rnd, PKG + "/.MainActivity", label="BACK 回首页")
    rnd.end()


def step_05(rnd):
    rnd.begin(STEPS[5])
    if rnd.ensure_home("05") == "residue":
        rnd.unverified("exit_dialog_residue",
                       "取消重试（≤2 轮）后退出弹窗仍在——中止该步：不发导航按键，"
                       "避免把弹窗误判为页面异常（弹窗 dump 已留档）")
        _no_new_crash(rnd, "05-histfav-page")
        rnd.end()
        return
    time.sleep(3)
    reached = _nav_to_histfav(rnd, "05")
    if not reached:
        _no_new_crash(rnd, "05-histfav-page")
        # 导航失败清理：可能停在「在追」tab（MainActivity 内），BACK 会触发退出弹窗——
        # 用冷启动归位（幂等，弹窗随进程灭）。
        rnd.cold_home()
        rnd.end()
        return
    _shot_assert(rnd, "05-histfav-page")
    _assert_activity(rnd, PKG + "/.HistoryActivity")
    _no_new_crash(rnd, "05-histfav-page")
    ok, root, _ = rnd.dump("05-histfav")
    _deep_text(rnd, "历史记录|我的收藏", root=root if ok else None, label="histfav_rail")
    rnd.key("BACK")
    rnd.end()


def step_06(rnd):
    rnd.begin(STEPS[6])
    if rnd.ensure_home("06") == "residue":
        rnd.unverified("exit_dialog_residue",
                       "取消重试（≤2 轮）后退出弹窗仍在——中止该步：不发导航按键，"
                       "避免把弹窗误判为页面异常（弹窗 dump 已留档）")
        _no_new_crash(rnd, "06-fav-page")
        rnd.end()
        return
    time.sleep(3)
    w, h, scale = rnd.geometry
    if not _nav_to_histfav(rnd, "06"):
        _no_new_crash(rnd, "06-fav-page")
        rnd.cold_home()   # 同 05：导航失败冷启动归位（BACK 会触发首页退出弹窗）
        rnd.end()
        return

    def state_of(root):
        if root is None:
            return None
        return extract_histfav_state(ET.tostring(root, encoding="unicode"), w, h)

    # 1. pre：初始态应为历史模式（历史记录 selected=true 且 我的收藏 selected=false）
    ok_pre, root_pre, p_pre = rnd.dump("06-histfav-pre")
    pre = state_of(root_pre) if ok_pre else None
    if not pre or pre.get("parse_err") or pre["h_sel"] == "missing" or pre["f_sel"] == "missing":
        rnd.unverified("rail_pre_state", f"histfav pre-dump 缺失 rail 锚点或解析失败"
                                         f"（state={pre}, dump={p_pre}）")
        _no_new_crash(rnd, "06-fav-page")
        rnd.key("BACK")   # 单 BACK：栈深仅 MainActivity→HistoryActivity 一层
        rnd.end()
        return
    if pre["h_sel"] != "true" or pre["f_sel"] != "false":
        rnd.record("rail_pre_state", "FAIL",
                   f"histfav 初始选中态异常（期望 历史记录.sel=true 且 我的收藏.sel=false，"
                   f"实际={pre}，dump={p_pre}）",
                   expected="h_sel=true,f_sel=false", actual=str(pre))
    else:
        rnd.record("rail_pre_state", "PASS", f"histfav 初始态=历史模式（{p_pre}）")
    # 2. DPAD_DOWN 落焦「我的收藏」（未落焦回退 tap 聚焦）
    rnd.key("DPAD_DOWN")
    time.sleep(1.5)
    ok_f, root_f, p_f = rnd.dump("06-focus")
    foc = state_of(root_f) if ok_f else None
    if not foc or foc.get("parse_err") or foc["f_foc"] != "true":
        if root_f is not None:
            hit = find_anchor(iter_nodes(root_f), "我的收藏")
            if hit:
                cx, cy = center_of(hit[0])
                rnd.tap(cx, cy)
                time.sleep(1)
                ok_f2, root_f2, p_f2 = rnd.dump("06-focus-fallback")
                if ok_f2:
                    foc = state_of(root_f2)
                    p_f = p_f2
    if not foc or foc.get("parse_err") or foc["f_foc"] != "true":
        rnd.unverified("fav_rail_focus", f"DPAD_DOWN（及回退 tap）后「我的收藏」仍未获焦"
                                         f"（state={foc}, dump={p_f}）——切换未执行")
        _no_new_crash(rnd, "06-fav-page")
        rnd.key("BACK")
        rnd.end()
        return
    rnd.record("fav_rail_focus", "PASS", f"「我的收藏」已获焦（{p_f}）")
    # 3. DPAD_CENTER 激活 → switchMode → 判别性断言
    rnd.key("DPAD_CENTER")
    time.sleep(3)
    ok_a, root_a, p_a = rnd.dump("06-fav-mode")
    aft = state_of(root_a) if ok_a else None
    if not aft or aft.get("parse_err"):
        rnd.unverified("rail_mode_selected", f"切换后 dump 不可用/解析失败（dump={p_a}）")
        rnd.unverified("fav_content", "切换后 dump 不可用，收藏内容未校验")
        rnd.unverified("fav_folder_count_visible", "切换后 dump 不可用，计数未校验")
    else:
        if aft["f_sel"] == "true" and aft["h_sel"] == "false":
            rnd.record("rail_mode_selected", "PASS",
                       f"收藏模式已选中：我的收藏.sel=true 且 历史记录.sel=false（{p_a}）")
        else:
            rnd.record("rail_mode_selected", "FAIL",
                       f"收藏模式选中态未切换：期望 f_sel=true,h_sel=false，实际={aft}（dump={p_a}）",
                       expected="f_sel=true,h_sel=false", actual=str(aft))
        if aft["fav_marker"] == 1:
            rnd.record("fav_content", "PASS",
                       f"收藏内容区已渲染：命中收藏夹结构标记/空态（{p_a}）")
        elif aft["hist_time"] == 1:
            rnd.record("fav_content", "FAIL",
                       "未见收藏夹标记且历史时间戳仍残留（内容区未切出历史态）",
                       expected="fav_marker=1", actual=str(aft))
        else:
            rnd.unverified("fav_content",
                           f"未见收藏夹标记亦无历史时间戳残留（login_prompt={aft['login_prompt']}——"
                           f"加载失败/空 dump/未登录浮层均可能，无法证伪收藏渲染；{p_a}）")
        if aft["fav_cnt_out"] > 0:
            rnd.record("fav_folder_count_visible", "FAIL",
                       f"收藏夹「N 个内容」计数存在越界节点（in={aft['fav_cnt_in']} "
                       f"out={aft['fav_cnt_out']}，屏幕 {w}x{h}；dump={p_a}）",
                       expected="fav_cnt_out=0", actual=str(aft))
        elif aft["fav_cnt_in"] > 0:
            rnd.record("fav_folder_count_visible", "PASS",
                       f"收藏夹「N 个内容」计数在屏内可见（in={aft['fav_cnt_in']} out={aft['fav_cnt_out']}）")
        elif aft["fav_marker"] != 1:
            rnd.unverified("fav_folder_count_visible",
                           f"收藏内容未渲染（fav_marker=0），跳过计数校验（{p_a}）")
        else:
            rnd.unverified("fav_folder_count_visible",
                           f"未检出「个内容」计数节点（可能为空态收藏夹，如实记录；{p_a}）")
    _shot_assert(rnd, "06-fav-page")
    _assert_activity(rnd, PKG + "/.HistoryActivity", label="收藏模式（histfav 同 Activity rail 切换）")
    _no_new_crash(rnd, "06-fav-page")
    rnd.key("BACK")   # 单 BACK 清理
    rnd.end()


def _enter_search(rnd, tag_prefix):
    """07/08 共用入口：气泡「搜索」tap（回退 SEARCH 键 84）。→ True=进入 SearchActivity。"""
    ok, root, _ = rnd.dump(f"{tag_prefix}-home")
    entered = False
    if ok and root is not None:
        w, h, scale = rnd.geometry
        band = (0, int(BUBBLE_BAND[1] * scale))
        hit = find_anchor(iter_nodes(root), "搜索", rid_suffix="bubble_server", band=band)
        if hit is None:
            hit = find_anchor(iter_nodes(root), "搜索", band=band)
        if hit:
            cx, cy = center_of(hit[0])
            rnd.tap(cx, cy)
            entered = True
    if not entered:
        rnd.slog("搜索气泡锚点缺失，改用 SEARCH 键入口（keycode=84）")
        rnd.key("SEARCH")
    time.sleep(4)
    return act_matches(rnd.fg_activity(), PKG + "/.SearchActivity")


# step07 动态区标记（任一出现即认为 rec_words 动态区已上屏）：
# - 「大家都在搜」：hotwords 区块标题——官方本地 title_hot_search
#   （decoded/res/values/strings.xml:1068；smali defaults/e.smali:1146），
#   SearchActivity.rebuildSuggestRows（:888-893）按官方用本地文案，
#   不采用服务端 hotwords.title「热门搜索」（旧文案断言已废）；
# - 「猜你想搜」：hot_guess 区块标题，数据为空即隐藏（dynamic 语义）。
SEARCH_DYNAMIC_MARKERS = ("大家都在搜", "猜你想搜")


def _search_dynamic_ready(root):
    """纯判定：dump root 文本中是否已出现任一动态区标记。root=None → False
    （无证据不判就绪）；仅静态区文案 → False。"""
    if root is None:
        return False
    return any(m in node_label(n) for m in SEARCH_DYNAMIC_MARKERS
               for n in iter_nodes(root))


def _wait_search_dynamic(rnd, timeout_s=None, interval=None):
    """进入搜索页后有界轮询动态区上屏（dump 名 07-search-wait，最终断言
    仍用独立的 07-search dump）。→ True=窗口内命中动态标记；超时或 dump
    通道持续失败 → False（不记断言，交最终 07-search 断言按 UNVERIFIED
    诚实裁决）。dump 失败轮继续等待至窗口结束（Round.dump 已内部重试）。"""
    timeout_s = SEARCH_DYNAMIC_WAIT_S if timeout_s is None else timeout_s
    interval = SEARCH_DYNAMIC_POLL_S if interval is None else interval
    deadline = time.time() + timeout_s
    polls = 0
    while True:
        polls += 1
        ok, root, _ = rnd.dump("07-search-wait")
        if ok and root is not None and _search_dynamic_ready(root):
            rnd.slog(f"搜索页动态区轮询: 第 {polls} 次 dump 命中动态标记"
                     f"（大家都在搜/猜你想搜）")
            return True
        if time.time() >= deadline:
            rnd.slog(f"搜索页动态区轮询: {timeout_s}s/{polls} 次内未命中动态标记"
                     f"（dump ok={ok}）——交最终 07-search 断言裁决")
            return False
        time.sleep(interval)


def step_07(rnd):
    rnd.begin(STEPS[7])
    if rnd.ensure_home("07") == "residue":
        rnd.unverified("exit_dialog_residue",
                       "取消重试（≤2 轮）后退出弹窗仍在——中止该步：不发导航按键，"
                       "避免把弹窗误判为页面异常（弹窗 dump 已留档）")
        _no_new_crash(rnd, "07-search-page")
        rnd.end()
        return
    time.sleep(2)
    _enter_search(rnd, "07")
    # 有界轮询等待 rec_words 动态区上屏（HomeFetchGate 串行门可能延迟；
    # round-009 时序根因）。轮询只等待、不记断言、不改静态区判据；
    # 最终断言仍取独立的 07-search dump。
    _wait_search_dynamic(rnd)
    _shot_assert(rnd, "07-search-page")
    _assert_activity(rnd, PKG + "/.SearchActivity")
    # 软键盘区域断言：dump 键位节点包围盒优先（数据驱动），回退设计区×scale 换算
    ok, root, _ = rnd.dump("07-search")
    w, h, scale = rnd.geometry
    shot = rnd.cur.screenshot
    kb_chars = set("ABCDEF GHIJKL MNOPQR STUVWX YZ1234 567890".replace(" ", ""))
    region = None
    if ok and root is not None:
        xs0, ys0, xs1, ys1 = None, None, None, None
        for n in iter_nodes(root):
            t = (n.get("text") or "").strip()
            if len(t) == 1 and t in kb_chars:
                b = parse_bounds(n.get("bounds"))
                if not b:
                    continue
                xs0 = b[0] if xs0 is None else min(xs0, b[0])
                ys0 = b[1] if ys0 is None else min(ys0, b[1])
                xs1 = b[2] if xs1 is None else max(xs1, b[2])
                ys1 = b[3] if ys1 is None else max(ys1, b[3])
        if xs0 is not None:
            region = (xs0, ys0, xs1, ys1)
            rnd.slog(f"键盘区域(dump 键位包围盒)={region}")
    if region is None:
        # 回退：官方键区设计坐标 x 51..297.5 / y 221..470（SearchActivity javadoc）× scale
        region = (int(51 * scale), int(221 * scale), int(297.5 * scale), int(470 * scale))
        rnd.slog(f"键盘区域(dump 无键位节点，回退设计区×scale)={region}")
    if shot is None:
        rnd.unverified("region:软键盘区域有内容", "截图失败，区域断言未执行")
    else:
        try:
            rs = pngstat.region_stats(str(shot), *region)
        except (ValueError, SystemExit) as e:
            rnd.unverified("region:软键盘区域有内容", f"区域统计失败: {e}")
            rs = None
        if rs:
            if rs["stddev"] >= REGION_STD_MIN:
                rnd.record("region:软键盘区域有内容", "PASS", f"stddev={rs['stddev']} >= {REGION_STD_MIN}（{rs}）")
            else:
                rnd.record("region:软键盘区域有内容", "FAIL",
                           f"stddev={rs['stddev']} < {REGION_STD_MIN}（启发式判据，需人工复核截图 {rs}）",
                           expected=f">={REGION_STD_MIN}", actual=f"stddev={rs['stddev']}")
    _no_new_crash(rnd, "07-search-page")
    root_s = root if ok else None
    # 静态区（非数据驱动）：缺失=FAIL；dump 不可用 → _deep_text 内置 UNVERIFIED
    _deep_text(rnd, "综合|默认排序", root=root_s, label="搜索页静态区")
    # 动态区：SearchActivity.rebuildSuggestRows——「猜你想搜」「大家都在搜」
    # 两分区各自数据为空即整体隐藏（独立条件渲染，源码口径），不得合并成
    # 一条断言：拆独立断言后任一分区缺席 → 该分区 UNVERIFIED（数据态，
    # 不判 FAIL）。hotwords 标题断言官方本地 title_hot_search「大家都在搜」
    # （strings.xml:1068 / defaults/e.smali:1146；SearchActivity:888-893
    # 注释明示不采用服务端 hotwords.title「热门搜索」——旧断言文案已废，
    # round-007 的 PASS 系旧构建偏差行为）。「猜你想搜」保持 dynamic：
    # hot_guess.list 为空即隐藏 → UNVERIFIED，非恒真 PASS/FAIL。
    _deep_text(rnd, "猜你想搜", root=root_s, label="搜索页动态区:猜你想搜", dynamic=True)
    _deep_text(rnd, "大家都在搜", root=root_s, label="搜索页动态区:大家都在搜", dynamic=True)
    rnd.key("BACK")
    rnd.end()


def step_08(rnd):
    rnd.begin(STEPS[8])
    if rnd.ensure_home("08") == "residue":
        rnd.unverified("exit_dialog_residue",
                       "取消重试（≤2 轮）后退出弹窗仍在——中止该步：不发导航按键，"
                       "避免把弹窗误判为页面异常（弹窗 dump 已留档）")
        _no_new_crash(rnd, "08-search-query")
        rnd.end()
        return
    time.sleep(2)
    _enter_search(rnd, "08")
    time.sleep(1)
    before = rnd.shot("08-search-before")
    rnd.input_text(SEARCH_QUERY)
    time.sleep(1)
    # H8：ENTER 前 dump 验证 keyword 实际上屏——区分「输入链路失败」与「提交链路
    # 失败」（round-001-draft step08 教训：input 后无上屏证据，fg 回退只能猜）。
    # reviewer-5(H8)：上屏证据只认 search_text（KeywordEditText，R.id.search_text，
    # 真 dump class=android.widget.EditText）或任意 EditText 输入节点——废弃
    # 「任意节点 label 含关键词」兜底：页面历史/热搜/联想/任意文本含关键词
    # （默认 'mv' 词面极常见）时，search_text 为空会被兜底命中记假 PASS，
    # 掩盖输入未上屏；锚点缺失记 UNVERIFIED（不可证），绝不拿页面其它文本作证据。
    ok_in, root_in, p_in = rnd.dump("08-input")
    kw_on = None            # None=上屏校验未执行（dump 通道不可用）
    anchor_missing = False  # dump 可用但无输入节点锚点——上屏态不可证
    if ok_in and root_in is not None:
        anchors = [n for n in iter_nodes(root_in)
                   if (n.get("resource-id") or "").endswith("/search_text")
                   or n.get("class") == "android.widget.EditText"]
        if anchors:
            kw_on = any(SEARCH_QUERY in node_label(n) for n in anchors)
        else:
            anchor_missing = True
    if anchor_missing:
        rnd.unverified("search_input_onscreen",
                       f"dump 无 search_text/EditText 输入节点——上屏锚点缺失，keyword 上屏态"
                       f"不可证（不拿页面其它文本作证据；dump/截图已留档；{p_in}）")
    elif kw_on is None:
        rnd.unverified("search_input_onscreen",
                       "ENTER 前 dump 通道不可用，keyword 上屏校验未执行")
    elif kw_on:
        rnd.record("search_input_onscreen", "PASS",
                   f"keyword '{SEARCH_QUERY}' 已上屏（08-input dump search_text/EditText 锚点；{p_in}）")
    else:
        rnd.record("search_input_onscreen", "FAIL",
                   f"input text '{SEARCH_QUERY}' 后 search_text/EditText 无 keyword——输入链路未生效"
                   f"（dump/截图已留档；{p_in}）",
                   expected=f"keyword '{SEARCH_QUERY}' 上屏",
                   actual="search_text/EditText 无 keyword")
        rnd.shot("08-input-not-onscreen")
    rnd.key("ENTER")
    time.sleep(10)   # ≥2s 风控闸门 + 搜索网络 + 渲染
    _shot_assert(rnd, "08-search-query")
    _assert_activity(rnd, PKG + "/.SearchActivity")
    # H8：activity 不符时抓任务栈留证——区分 stray BACK（任务被拆）vs App 自退
    cur = rnd.fg_activity()
    if not act_matches(cur, PKG + "/.SearchActivity"):
        (rnd.out / "evidence" / "08-task-stack.txt").write_text(
            rnd.dev.sh("dumpsys activity activities | "
                       "grep -E 'topResumedActivity|mResumedActivity|mFocusedApp|SearchActivity'",
                       timeout=20), encoding="utf-8")
    _pixel_diff(rnd, before, rnd.cur.screenshot, DIFF_SEARCH, "搜索结果视觉变化")
    _no_new_crash(rnd, "08-search-query")
    rnd.key("BACK")
    rnd.end()


def _region_manage_state(root):
    """分区管理页官方化后的真实锚点（activity_region_manage.xml）：页面无页标题
    （tv_page_title 已剥离），仅 region_manage_root / region_list_container /
    rv_region_manage 列表 + item_region_manage 行内 tv_region_name 分类名。
    → dict|None（root 为 None 时 None）。"""
    if root is None:
        return None
    tails = _rid_tails(root)
    rows = []
    for n in iter_nodes(root):
        tail = (n.get("resource-id") or "").rsplit("/", 1)[-1]
        if tail != "tv_region_name":
            continue
        lbl = node_label(n)
        if lbl and lbl not in rows:
            rows.append(lbl)
    return {
        "root": "region_manage_root" in tails,
        "container": "region_list_container" in tails,
        "list": "rv_region_manage" in tails,
        "rows": rows,
        "title": "tv_page_title" in tails,
    }


def step_09(rnd):
    rnd.begin(STEPS[9])
    if rnd.ensure_home("09") == "residue":
        rnd.unverified("exit_dialog_residue",
                       "取消重试（≤2 轮）后退出弹窗仍在——中止该步：不发导航按键，"
                       "避免把弹窗误判为页面异常（弹窗 dump 已留档）")
        _no_new_crash(rnd, "09-region-manage")
        rnd.end()
        return
    time.sleep(2)
    # ⚠️ 只读：绝不发送 OK 到任何启停/排序项（持久改变首页 tab 配置，破坏幂等）。
    # 唯一 OK 用途 = 激活 tab 行右端「分区管理」入口（聚焦不切页，源码口径）。
    rnd.key("DPAD_UP")
    for _ in range(14):
        rnd.key("DPAD_RIGHT", settle=0.4)
    time.sleep(2)
    ok, root, _ = rnd.dump("09-tabrow")
    w, h, scale = rnd.geometry
    band = (int(TAB_BAND[0] * scale), int(TAB_BAND[1] * scale))
    hit = find_anchor(iter_nodes(root), "分区管理", band=band) if ok and root is not None else None
    if hit is None:
        _anchor_missing(rnd, "nav_region_entry",
                        "tab 行右滚到端后 dump 无「分区管理」锚点（dump 已留档）",
                        root if ok else None)
        _no_new_crash(rnd, "09-region-manage")
        rnd.end()
        return
    rnd.key("DPAD_CENTER")   # 激活入口（仅此处；进入后只读）
    time.sleep(4)
    _shot_assert(rnd, "09-region-manage")
    _assert_activity(rnd, PKG + "/.RegionManageActivity")
    _no_new_crash(rnd, "09-region-manage")
    ok2, root2, p2 = rnd.dump("09-region")
    st2 = _region_manage_state(root2 if ok2 else None)
    if st2 is None:
        rnd.unverified("region_manage_list",
                       f"09-region dump 通道不可用，分区列表锚点断言未执行（{p2}）")
    elif st2["title"]:
        rnd.record("region_manage_list", "FAIL",
                   "分区管理页残留 tv_page_title 页标题（官方页无页标题；dump 已留档）",
                   expected="无 tv_page_title", actual="tv_page_title 在场")
    elif not (st2["root"] and st2["container"] and st2["list"]):
        rnd.record("region_manage_list", "FAIL",
                   f"09-region dump 缺官方列表锚点（root={st2['root']} "
                   f"container={st2['container']} list={st2['list']}；dump 已留档；{p2}）",
                   expected="region_manage_root+region_list_container+rv_region_manage",
                   actual=(f"root={st2['root']} container={st2['container']} "
                           f"list={st2['list']}"))
    elif not st2["rows"]:
        rnd.record("region_manage_list", "FAIL",
                   f"rv_region_manage 列表内无 tv_region_name 分区行（dump 已留档；{p2}）",
                   expected="≥1 个 tv_region_name 分类项", actual="rows=0")
    else:
        rnd.record("region_manage_list", "PASS",
                   f"分区列表锚点命中: region_list_container/rv_region_manage，"
                   f"分类行 {len(st2['rows'])} 个（{'/'.join(st2['rows'][:4])}；{p2}）")
    rnd.key("BACK")
    rnd.end()


def _enter_live_square(rnd, tag_prefix):
    """页面级测试直启：`am start -W -n PKG/.LiveSquareActivity`。
    旧入口（我的覆盖页 VIP 卡 live_square_entry，page_account.xml）已随
    MineActivity 重构删除；官方 UI 入口只存在于历史 isLive 数据分支
    （MainActivity 历史卡数据不可控），故 10/11 不再经气泡/覆盖页导航——
    直启只证明页面级可达，入口可达性不作断言。tag_prefix 保留签名兼容
    （调用方不再消费中间 dump；失败原因回传）。→ (ok, reason)。"""
    rnd.slog("直播广场页面测试直启（am start -W）；官方 UI 入口仅历史 isLive "
             "数据分支，数据不可控，不经气泡/覆盖页导航")
    r = rnd.dev.shr(f"am start -W -n {PKG}/.LiveSquareActivity", timeout=30)
    if not r.ok:
        return False, (f"am start LiveSquareActivity 失败 rc={r.rc}"
                       f" timed_out={r.timed_out} stderr={(r.stderr or '')[:120]!r}")
    time.sleep(2)
    return True, ""


def _live_square_confirmed(rnd, root, ok):
    """直播广场到达校验（reviewer-3 缺陷 2 + reviewer-4 缺陷 3）：
    _enter_live_square 返回 True 只证明 `am start -W` 命令成功，不证明到达
    LiveSquareActivity（直启可能被系统拒/页面异常）。双确认：fg==LiveSquareActivity，或 dump 命中**页面专属
    resource-id**（live_square_title 顶栏 / live_square_body 卡片容器——
    activity_live_square.xml 源码级锚点，仅该页存在）。
    reviewer-4 缺陷 3：废弃通用文案子串兜底（「直播广场/全部推荐」）——
    首页内容卡都可能含这些文案，fg 已明确为其它 Activity 时子串命中会误判页面。
    直启未到达（仍停首页）时两者皆不可命中 → 拒绝选卡。→ (confirmed, fg, why)。"""
    fg = rnd.fg_activity()
    if act_matches(fg, PKG + "/.LiveSquareActivity"):
        return True, fg, "fg=LiveSquareActivity"
    if ok and root is not None:
        for n in iter_nodes(root):
            rid = n.get("resource-id") or ""
            if rid.endswith("/live_square_title") or rid.endswith("/live_square_body"):
                return True, fg, f"dump 页面专属锚点 {rid.rsplit('/', 1)[-1]} 命中"
    return False, fg, ""


def _live_card_center(root, w, h):
    """直播卡片中心 (cx,cy) 或 None（reviewer-3 缺陷 2）：card_root id 在 15 个
    布局复用（首页/历史/搜索等），不能单凭 rid 判别直播卡；限定 live_square_body
    子树内的 clickable card_root 节点——该容器 id 仅存在于
    activity_live_square.xml（源码级锚点；item_live_card.xml 卡根）。
    首页内容卡由此不再成为候选，杜绝误开 VOD PlayerActivity 假导航。"""
    body = None
    for n in iter_nodes(root):
        if (n.get("resource-id") or "").endswith("/live_square_body"):
            body = n
            break
    if body is None:
        return None
    for n in body.iter("node"):
        if n.get("clickable") != "true":
            continue
        if not (n.get("resource-id") or "").endswith("/card_root"):
            continue
        b = parse_bounds(n.get("bounds"))
        if not b:
            continue
        cx, cy = (b[0] + b[2]) // 2, (b[1] + b[3]) // 2
        if cx > 0.30 * w and b[1] > 0.15 * h:   # 右侧卡片列表区（排除左侧 rail 与顶部）
            return cx, cy
    return None


def step_10(rnd):
    rnd.begin(STEPS[10])
    if rnd.ensure_home("10") == "residue":
        rnd.unverified("exit_dialog_residue",
                       "取消重试（≤2 轮）后退出弹窗仍在——中止该步：不发导航按键，"
                       "避免把弹窗误判为页面异常（弹窗 dump 已留档）")
        _no_new_crash(rnd, "10-live-square")
        rnd.end()
        return
    time.sleep(2)
    ok_nav, why_nav = _enter_live_square(rnd, "10")
    if not ok_nav:
        rnd.unverified("nav_live_entry", why_nav)
        _no_new_crash(rnd, "10-live-square")
        rnd.end()
        return
    _shot_assert(rnd, "10-live-square")
    _assert_activity(rnd, PKG + "/.LiveSquareActivity")
    _no_new_crash(rnd, "10-live-square")
    ok, root, _ = rnd.dump("10-livesquare")
    _deep_text(rnd, "全部推荐", root=root if ok else None)
    rnd.key("BACK")
    rnd.end()


def _app_uid(dev, pid):
    """App uid（/proc/<pid>/status 的 Uid 行首列）；读取失败 → ""。"""
    r = dev.shr(f"cat /proc/{pid}/status")
    if not r.ok:
        return ""
    m = re.search(r"^Uid:\s+(\d+)", r.stdout, re.M)
    return m.group(1) if m else ""


def logcat_slice_cmd(tags, tail=300):
    """H7 纯函数：构造 logcat 切片命令——`*:S` 全静默 + tag 白名单显式 `:V`，
    logcat 原生过滤，无 grep/-i pipeline。绝不用裸 'BiliTV' 大小写不敏感匹配：
    那会命中每一行含包名 com.wintersold1er.bilitv 的 uiautomator dumper/
    TaskPersister 噪音（round-001-draft 实测淹没 tail -200 + 45s 超时截断，
    tap 窗口证据完全丢失）。tag 合法性校验，非法 → RoundError。"""
    clean = []
    for t in tags:
        if not re.fullmatch(r"[A-Za-z0-9_.\-]+", t or ""):
            raise RoundError(f"非法 logcat tag: {t!r}")
        clean.append(t)
    if not clean:
        raise RoundError("logcat 切片 tag 白名单为空")
    return ("logcat -d -v time *:S " + " ".join(f"{t}:V" for t in clean)
            + f" | tail -n {int(tail)}")


def _logcat_slice(rnd, out_name, tags=PLAYBACK_LOG_TAGS, tail=300):
    """H7：logcat 切片留档（tag 白名单精确过滤）。失败也留证（rc/stderr 注记）。
    → True=切片写入且非空。"""
    p = rnd.out / "evidence" / out_name
    cmd = logcat_slice_cmd(tags, tail=tail)
    r = rnd.dev.shr(cmd, timeout=45)
    txt = r.stdout or ""
    if not r.ok:
        txt += f"\n[rc={r.rc} stderr] {(r.stderr or '')[:200]}\n"
    if r.timed_out:
        txt += "\n[timeout 45s——切片可能不完整]\n"
    p.write_text(txt, encoding="utf-8")
    return r.ok and bool((r.stdout or "").strip())


def _wait_player_fg(rnd, timeout_s=8, interval=None):
    """H5(b)：1s 间隔轮询前台，确认进入 PlayerActivity（捕捉「播放器起后秒退」
    与 tap 未达两种情形；转场期 MainActivity 短暂残留不误判——轮询到窗口结束）。
    → True=窗口内某刻 fg==PlayerActivity。"""
    interval = FG_POLL_INTERVAL_S if interval is None else interval
    deadline = time.time() + timeout_s
    while True:
        if act_matches(rnd.fg_activity(), PKG + "/.PlayerActivity"):
            return True
        if time.time() >= deadline:
            return False
        time.sleep(interval)


def _metrics_snapshot(rnd, out_name):
    """播放 metrics 基线快照（必须在播放触发前调用）。显式校验（reviewer-2 缺陷 3）：
    pidof 纯数字 / dumpsys rc=0 / metrics 有效头；失败原因写入文件首行
    '# baseline_ok=0 reason=...'。→ (path, ok)。"""
    p = rnd.out / "evidence" / out_name
    r = rnd.dev.shr(f"pidof {PKG}")
    toks = r.stdout.split() if r.ok else []
    pid = toks[0] if toks and toks[0].isdigit() else ""
    if not pid:
        p.write_text(f"# baseline_ok=0 reason=pidof 无纯数字 pid"
                     f"（rc={r.rc}, timed_out={r.timed_out}, out={r.stdout.strip()[:60]!r}）\n",
                     encoding="utf-8")
        return p, False
    r2 = rnd.dev.shr("dumpsys media.metrics", timeout=60)
    if not r2.ok:
        p.write_text(f"# baseline_ok=0 reason=media.metrics dumpsys 失败 "
                     f"rc={r2.rc} stderr={r2.stderr[:120]!r}\n", encoding="utf-8")
        return p, False
    if not metrics_header_ok(r2.stdout):
        p.write_text(f"# baseline_ok=0 reason=无 metrics 有效头"
                     f"（前 120 字: {r2.stdout[:120]!r}）\n", encoding="utf-8")
        return p, False
    uid = _app_uid(rnd.dev, pid)
    p.write_text("# baseline_ok=1\n" + metrics_snapshot_text(r2.stdout, pid, uid=uid or None),
                 encoding="utf-8")
    return p, True


def _assert_playback_metrics(rnd, label, pre_path):
    """播放后解码证据：结算轮询（最多 N 次、间隔 METRICS_SETTLE_S）。
    PASS 硬判据（reviewer-2 缺陷 3）：新增记录中至少 1 条解码类
    （mediacodec/codec/player 字段或类型）或播放会话类（audio.* 且归因本 App）——
    「有新增记录」本身不再是 PASS 理由；codecs 为空也绝不装作出解码证据。"""
    aid = f"playback_metrics:{label}"
    pre_txt = ""
    if pre_path.exists():
        try:
            pre_txt = pre_path.read_text(encoding="utf-8")
        except OSError as e:
            rnd.unverified(aid, f"pre 基线文件不可读: {e}")
            return
    if not pre_txt.startswith("# baseline_ok=1"):
        reason = (pre_txt.split("reason=", 1)[1].splitlines()[0]
                  if "reason=" in pre_txt else "文件缺失或无基线标记")
        rnd.unverified(aid, f"播放前 metrics 基线不可用（{pre_path}；{reason}）"
                            f"——解码证据无法取得")
        return
    r = rnd.dev.shr(f"pidof {PKG}")
    # 通道错误与进程不存在必须分流（reviewer-3 缺陷 3 + reviewer-4 缺陷 2）：
    # timed_out/rc 异常意味着 App 存活性不可证——与 _metrics_snapshot 同语义记
    # UNVERIFIED，绝不记 FAIL（adb 超时会制造假 FAIL 使整轮 exit 1）。pidof 语义：
    # 仅 rc=1 且 stdout 与 stderr 均空白才是「无匹配进程」形态——且设备瞬时
    # offline 也可能呈现静默，先重试一次再判消失；rc=1 带 stderr/非空输出 =
    # 通道异常（device offline 等），一律 UNVERIFIED，绝不判进程消失。
    if r.timed_out or r.rc is None or r.rc not in (0, 1):
        rnd.unverified(aid, f"pidof 通道不可用（rc={r.rc}, timed_out={r.timed_out}, "
                            f"stderr={r.stderr[:80]!r}）——App 存活性不可证，不判进程消失")
        return
    toks = r.stdout.split() if r.rc == 0 else []
    pid = toks[0] if toks and toks[0].isdigit() else ""
    if not pid and r.rc == 1 and not r.stdout.strip() and not r.stderr.strip():
        # rc=1 全静默：形似「无匹配进程」，但排除设备瞬时 offline——重试一次
        rnd.slog("[pidof] rc=1 静默输出——重试一次排除设备瞬时 offline")
        r2 = rnd.dev.shr(f"pidof {PKG}")
        toks2 = r2.stdout.split() if r2.rc == 0 else []
        if not r2.timed_out and r2.rc == 0 and toks2 and toks2[0].isdigit():
            pid = toks2[0]
        elif (r2.rc == 1 and not r2.stdout.strip() and not r2.stderr.strip()):
            rnd.record(aid, "FAIL",
                       "pidof rc=1 静默输出（重试一次仍静默）——App 进程已消失"
                       "（崩溃或退出？交叉核对 no_new_crash）")
            return
        else:
            rnd.unverified(aid, f"pidof 重试输出异常（rc={r2.rc}, out={r2.stdout.strip()[:60]!r}, "
                                f"err={r2.stderr.strip()[:80]!r}, timed_out={r2.timed_out}）"
                                f"——App 存活性不可证，不判进程消失")
            return
    if not pid:
        if r.rc == 1:
            # rc=1 带 stderr/非空输出：不是「无匹配进程」的静默形态
            rnd.unverified(aid, f"pidof rc=1 但输出/stderr 非空（out={r.stdout.strip()[:60]!r}, "
                                f"err={r.stderr.strip()[:80]!r}）——App 存活性不可证"
                                f"（设备 offline 等通道异常），不判进程消失")
        else:
            # rc=0 却无纯数字输出：违反 pidof 约定（rc=0 必有 pid），按输出异常降级
            rnd.unverified(aid, f"pidof rc=0 但输出无纯数字 pid（out={r.stdout.strip()[:60]!r}）"
                                f"——通道输出异常，App 存活性不可证")
        return
    uid = _app_uid(rnd.dev, pid)
    post = rnd.out / "evidence" / f"{rnd.cur.id}-metrics.txt"
    new_recs, codecs = [], ""
    attempt = 0
    for attempt in range(1, METRICS_ATTEMPTS + 1):
        r2 = rnd.dev.shr("dumpsys media.metrics", timeout=60)
        if not r2.ok or not metrics_header_ok(r2.stdout):
            rnd.unverified(aid, f"media.metrics 通道不可用（rc={r2.rc}；"
                                f"前 120 字: {r2.stdout[:120]!r}）")
            return
        post.write_text(metrics_snapshot_text(r2.stdout, pid, uid=uid or None),
                        encoding="utf-8")
        post_txt = post.read_text(encoding="utf-8")
        new_recs = metrics_new_records(pre_txt, post_txt)
        if new_recs:
            for line in post_txt.splitlines():
                if line.startswith("# codecs:"):
                    codecs = line[len("# codecs:"):].strip()
            break
        if attempt < METRICS_ATTEMPTS:
            rnd.slog(f"[metrics] {label} 暂无新增记录（结算周期），{METRICS_SETTLE_S}s 后复读"
                     f"（{attempt}/{METRICS_ATTEMPTS}）")
            time.sleep(METRICS_SETTLE_S)
    if not new_recs:
        rnd.unverified(aid, f"无新增 finalized metrics 记录（{METRICS_ATTEMPTS} 读/{METRICS_SETTLE_S}s "
                            f"结算轮询后仍 0；0≠不健康：指标有结算周期）——建议人工复核")
        return
    dec, plr, oth = classify_playback_records(new_recs, app_uid=uid)
    types_brief = ",".join(sorted({x["type"] for x in new_recs})[:6])
    if dec or plr:
        rnd.record(aid, "PASS",
                   f"新增播放证据记录 {len(new_recs)} 条（解码类 {len(dec)} / "
                   f"播放会话类 {len(plr)} / 其它 {len(oth)}；类型: {types_brief}；"
                   f"codecs: {codecs or '无'}；第 {attempt} 读到；证据 {post}）",
                   expected="新增记录含解码/播放会话特定证据",
                   actual=f"decode={len(dec)},player={len(plr)},other={len(oth)}")
    else:
        rnd.unverified(aid, f"仅新增 {len(new_recs)} 条非解码/播放会话类记录"
                            f"（类型: {types_brief}）——不足以证明解码健康，不记 PASS；证据 {post}")


def _loading_state(rnd, tag):
    """H4：dump 判定加载/缓冲态。加载态画面（黑底 + spinner + 「加载中...」，
    P2-11/activity_player.xml 源码口径）天然近纯黑——round-001-draft step12
    教训：截帧恰逢 BUFFERING 被 check_luma 判 near-pure-black → App 假 FAIL，
    而实际解码 metrics PASS。判据：dump 命中 loading_scrim/tv_player_loading
    id 或「加载中」文案（uiautomator 排除 GONE 节点，加载叠层隐藏即不在 dump）。
    → ("loading"|"playing"|"unknown", root)。unknown=dump 通道不可用。"""
    ok, root, _ = rnd.dump(tag)
    if not ok or root is None:
        return "unknown", None
    for n in iter_nodes(root):
        rid = n.get("resource-id") or ""
        if rid.endswith("/loading_scrim") or rid.endswith("/tv_player_loading"):
            return "loading", root
        if LOADING_TEXT_MARK in node_label(n):
            return "loading", root
    return "playing", root


def _playback_screen_assert(rnd, base_name):
    """播放中截图断言（模拟器 screencap 可拍真实画面），按有效 verdict 分流
    （reviewer-3 缺陷 4）+ 加载态先判（H4）：
      * 任一帧 FAIL（黑）→ 先 dump 判加载/缓冲态：
        - loading：短重试（≤PLAYBACK_RETRY_ATTEMPTS 轮，间隔 PLAYBACK_RETRY_WAIT_S）
          等起播——重试帧非黑 → PASS；重试后仍 loading/黑帧 → UNVERIFIED
          （环境加载态，不判 App 黑屏）；重试帧黑且加载标记消失 → FAIL（真黑屏）；
        - playing（dump 无加载标记）：一帧 PASS + 一帧 FAIL → 单帧瞬态补拍验证
          （≤PLAYBACK_TRANSIENT_RETRY_ATTEMPTS 帧、间隔 ~1s、<base>-rN.png 留档、
          不发键不改播放状态）：任一补拍帧 PASS → PASS（首帧异常经重拍恢复，
          环境 screencap 瞬态）；补拍帧全非 PASS → FAIL。其余组合（两帧 FAIL /
          FAIL+UNVERIFIED 等）→ FAIL（真黑屏候选，证据保留）。绝不无条件
          「任一 PASS 即 PASS」；
        - unknown（dump 通道不可用）：UNVERIFIED（状态不可证，不判黑屏）。
      * 无 FAIL 任一非黑 → PASS；两帧判据均异常/不完整 → UNVERIFIED——
        PNG 损坏/PIL 异常绝不伪装成 App 黑屏 FAIL。
    证据保留：截图（含重试帧）+ 加载态 dump（dumps/NN-loading*.xml）+
    logcat 切片（调用方经 _logcat_slice 留存）。"""
    aid = "playback_screens"
    s1 = rnd.shot(base_name)
    time.sleep(2.5)
    s2 = rnd.shot(f"{base_name}-2")
    if s1 is None and s2 is None:
        rnd.unverified(aid, "播放中截图通道失败——画面证据未获得")
        return
    if rnd.cur.screenshot is None and s1 is not None:
        rnd.cur.screenshot = s1

    def check(s):
        if s is None:
            return None
        try:
            v, d = pngstat.check_not_blank(str(s))
        except SystemExit:
            v, d = "UNVERIFIED", "pngstat 判据异常"
        return (s.name, v, d)

    def brief(results):
        return "; ".join(f"{n} {v} {d}" for n, v, d in results)

    base = [r for r in (check(s1), check(s2)) if r]
    if not base:
        rnd.unverified(aid, "截图部分失败，判据不完整")
        return
    vs = [v for _, v, _ in base]
    if "FAIL" not in vs:
        if "PASS" in vs:
            rnd.record(aid, "PASS", "播放画面非黑（两帧任一）: " + brief(base))
        else:
            rnd.unverified(aid, "两帧判据均异常/不完整——画面证据未获得，不判黑屏: "
                           + brief(base))
        return
    # 黑帧检出——H4：先判加载/缓冲态，加载态画面天然近纯黑，不得直接判 App 黑屏
    state, _root = _loading_state(rnd, f"{rnd.cur.id}-loading")
    if state == "playing" and len(base) == 2 and sorted(vs) == ["FAIL", "PASS"]:
        # playing 态单帧瞬态补拍验证（round-012 step12 首帧 uniform 灰假 FAIL）：
        # dump 已证播放态（无加载标记），一帧 PASS 证明渲染管线曾出图——
        # 另一帧的 uniform/黑可能只是 screencap 空帧瞬态。只补拍（间隔 ~1s，
        # 不发键/不 tap、不改变播放状态）验证，任一补拍帧 PASS 才放行；
        # 补拍帧全非 PASS → 维持原 FAIL 判据（真黑屏/渲染异常）。绝不改为
        # 「两帧任一 PASS 即 PASS」：必须过补拍验证。补拍截图以
        # <base>-rN.png 留档供报告引用。两帧同为 FAIL（无 PASS 帧）不进此分支。
        retries = []
        for attempt in range(1, PLAYBACK_TRANSIENT_RETRY_ATTEMPTS + 1):
            rnd.slog(f"播放画面断言：playing 态一帧 PASS 一帧 FAIL（疑 screencap "
                     f"瞬态空帧）——{PLAYBACK_TRANSIENT_RETRY_WAIT_S}s 后补拍 "
                     f"{attempt}/{PLAYBACK_TRANSIENT_RETRY_ATTEMPTS}（不改变播放状态）")
            time.sleep(PLAYBACK_TRANSIENT_RETRY_WAIT_S)
            cr = check(rnd.shot(f"{base_name}-r{attempt}"))
            if cr is None:
                continue
            retries.append(cr)
            if cr[1] == "PASS":
                rnd.record(aid, "PASS",
                           "首帧异常经重拍恢复，环境 screencap 瞬态（playing 态单帧 "
                           f"uniform/黑，补拍 {attempt} 轮非黑）: base={brief(base)}; "
                           f"retry={cr[1]} {cr[2]}")
                return
        rnd.record(aid, "FAIL",
                   "确认播放态（dump 无加载标记）且检出黑帧，补拍验证仍全非 PASS"
                   "——真黑屏候选（证据：截图+补拍帧+加载态 dump+logcat 切片）: "
                   + brief(base) + (f"; retries={brief(retries)}" if retries else ""),
                   expected="任一帧非黑", actual=str(base))
        return
    if state == "playing":
        rnd.record(aid, "FAIL",
                   "确认播放态（dump 无加载标记）且检出黑帧——真黑屏候选"
                   "（证据：截图+加载态 dump+logcat 切片）: " + brief(base),
                   expected="任一帧非黑", actual=str(base))
    elif state == "unknown":
        rnd.unverified(aid, "检出黑帧但加载态不可证（dump 通道不可用）——不判 App 黑屏: "
                       + brief(base))
    else:  # loading
        for attempt in range(1, PLAYBACK_RETRY_ATTEMPTS + 1):
            rnd.slog(f"播放画面断言：黑帧+dump 加载态——{PLAYBACK_RETRY_WAIT_S}s 后重试 "
                     f"{attempt}/{PLAYBACK_RETRY_ATTEMPTS} 等起播")
            time.sleep(PLAYBACK_RETRY_WAIT_S)
            sr = rnd.shot(f"{base_name}-retry{attempt}")
            st, _ = _loading_state(rnd, f"{rnd.cur.id}-loading-r{attempt}")
            cr = check(sr)
            if cr is None:
                continue
            if cr[1] == "PASS":
                rnd.record(aid, "PASS",
                           f"黑帧为加载态；第 {attempt} 轮重试后已起播画面非黑: "
                           f"base={brief(base)}; retry={cr[1]} {cr[2]}")
                return
            # reviewer-5(H4)：unknown 必须先于 FAIL 判据——dump 通道不可用即状态
            # 不可证。旧实现 `cr[1]=="FAIL" and st != "loading"` 中 st=="unknown"
            # 同样满足 st!="loading"，重试帧黑+dump 不可用会被记真黑屏 FAIL 并
            # return，下方 unknown→UNVERIFIED 分支永不可达（与本函数 docstring
            # 「unknown（dump 通道不可用）：UNVERIFIED」矛盾）。
            if st == "unknown":
                rnd.unverified(aid, "加载态重试中 dump 通道不可用——状态不可证，不判黑屏: "
                               + brief(base))
                return
            if cr[1] == "FAIL" and st == "playing":
                rnd.record(aid, "FAIL",
                           "黑帧持续且加载标记消失（真黑屏候选，证据保留）: "
                           f"base={brief(base)}; retry={cr[1]} {cr[2]} state={st}",
                           expected="任一帧非黑", actual=str(base))
                return
            # st=="loading" 且重试帧黑/判据异常 → 继续重试；循环耗尽 → 环境加载态
        rnd.unverified(aid, "加载态持续（短重试后仍 loading/黑帧）——环境加载态，不判 App "
                       "黑屏（网络 stall/缓冲中，交叉核对 logcat 切片 BUFFERING）: "
                       + brief(base))


def step_11(rnd):
    rnd.begin(STEPS[11])
    if rnd.ensure_home("11") == "residue":
        rnd.unverified("exit_dialog_residue",
                       "取消重试（≤2 轮）后退出弹窗仍在——中止该步：不发导航按键，"
                       "避免把弹窗误判为页面异常（弹窗 dump 已留档）")
        _no_new_crash(rnd, "11-live-room")
        rnd.end()
        return
    time.sleep(2)
    ok_nav, why_nav = _enter_live_square(rnd, "11")
    if not ok_nav:
        rnd.unverified("nav_live_entry", why_nav)
        _no_new_crash(rnd, "11-live-room")
        rnd.end()
        return
    time.sleep(2)
    ok, root, _ = rnd.dump("11-livesquare")
    # 到达校验必须先行（reviewer-3 缺陷 2 + reviewer-4 缺陷 3）：直启未到达仍停首页时，
    # 首页内容卡可满足「右侧可点击」条件被 tap 打开 VOD PlayerActivity——
    # 恰为 step_11 期望页，会记成假 PASS。未确认即中止，绝不发卡片 tap/盲键。
    confirmed, fg_now, why = _live_square_confirmed(rnd, root, ok)
    if not confirmed:
        rnd.unverified("nav_live_square",
                       f"直播广场到达未证实: fg={fg_now or '<未知>'}，dump 无页面专属锚点 "
                       f"live_square_title/live_square_body（dump 已留档）——直启可能未生效，"
                       f"拒绝选卡避免误开 VOD")
        _no_new_crash(rnd, "11-live-room")
        rnd.end()
        return
    rnd.slog(f"直播广场到达校验通过: {why}")
    # 基线必须在播放触发（卡片 tap/盲键 CENTER）之前采集（reviewer-2 缺陷 3）：
    # 进入直播广场属导航不算触发；基线失败原因已写入证据文件，播放解码证据将 UNVERIFIED
    pre, pre_ok = _metrics_snapshot(rnd, "11-metrics-pre.txt")
    if not pre_ok:
        rnd.slog("metrics 基线不可用（原因见 evidence/11-metrics-pre.txt）——播放解码证据将记 UNVERIFIED")
    # H5(c)：dump 引导选直播卡（live_square_body 子树 + card_root 源码级锚点，
    # reviewer-3 缺陷 2）；首次 tap 未达 → re-dump 重选卡再试一次（安全：tap 直播卡
    # 只会打开播放器，无红线风险）；盲键仅无卡可用时最后兜底（DOWN×3+CENTER，不触红线键）
    w, h, _scale = rnd.geometry
    tap_desc = ""
    if ok and root is not None:
        best = _live_card_center(root, w, h)
        if best:
            rnd.slog(f"引导 tap 直播卡片 {best}")
            rnd.tap(*best)
            tap_desc = f"card{best}"
        else:
            rnd.slog("dump 中 live_square_body 子树无 card_root 可点击卡片，回退盲键路径")
    else:
        rnd.slog("dump 通道不可用，回退盲键路径")
    if not tap_desc:
        rnd.key("DPAD_DOWN"); rnd.key("DPAD_DOWN"); rnd.key("DPAD_DOWN")
        rnd.key("DPAD_CENTER")
        tap_desc = "blind-key"
    # H5(b)：tap 后 1s 间隔轮询 fg 确认进入 PlayerActivity（捕捉「播放器起后秒退」
    # 与 tap 未达）；未达 re-dump 重选卡再试一次
    reached = _wait_player_fg(rnd, timeout_s=8)
    if not reached and tap_desc != "blind-key":
        rnd.slog("首次卡片 tap 后仍未达 PlayerActivity——re-dump 重选卡再试一次")
        ok2, root2, _ = rnd.dump("11-retry")
        best2 = _live_card_center(root2, w, h) if ok2 and root2 is not None else None
        if best2:
            rnd.slog(f"重试 tap 直播卡片 {best2}")
            rnd.tap(*best2)
            reached = _wait_player_fg(rnd, timeout_s=8)
    if not reached:
        # 未达：现场留证（dump/截图/tag 精确 logcat 切片/任务栈）→ UNVERIFIED，
        # 播放断言不执行（H5a/d：绝不在非播放器页面给播放 PASS/FAIL）
        rnd.dump("11-not-reached")
        rnd.shot("11-not-reached")
        if rnd.logcat_ok:
            _logcat_slice(rnd, "11-live-slice.log")
        (rnd.out / "evidence" / "11-task-stack.txt").write_text(
            rnd.dev.sh("dumpsys activity activities | "
                       "grep -E 'topResumedActivity|mResumedActivity|mFocusedApp'", timeout=20),
            encoding="utf-8")
        rnd.unverified("nav_live_room",
                       f"直播卡片点击（{tap_desc}）后仍未达 PlayerActivity: "
                       f"fg={rnd.fg_activity() or '<未知>'}——dump/截图/logcat/任务栈已留存，"
                       f"根因待查（并发尾部按键 / roomid≤0 拦截 / 点击未派发）")
        rnd.unverified("playback_screens",
                       "未达播放器——画面断言未执行（避免在非播放器页面误判）")
        _no_new_crash(rnd, "11-live-room")
        rnd.key("BACK")   # 若停直播广场，BACK 回首页（LiveSquare BACK 无弹窗语义）
        rnd.ensure_home("11")
        rnd.end()
        return
    time.sleep(LIVE_PLAY_WAIT)   # room/player 接口 + HLS 起播
    # H5(a)+reviewer-5(H5/H12)：fg 只查询一次——_assert_activity 的查询结果同时
    # 作为 activity 断言与播放断言门控。旧实现在断言后再独立查一次 fg
    # （was_player）：两次查询之间播放器秒退时，①画面断言对非播放器页（如
    # LiveSquare）截图非黑记 playback_screens PASS；②was_player=False 静默跳过
    # metrics——整步可假 PASS。修复：门控不过 → 画面断言不执行且显式记
    # UNVERIFIED；playback_metrics 同样显式 UNVERIFIED（禁止静默省略）。
    cur_fg = rnd.fg_activity()
    in_player = _assert_activity(rnd, PKG + "/.PlayerActivity",
                                 soft=PKG + "/.LiveSquareActivity",
                                 label="直播间", cur=cur_fg)
    if in_player:
        _playback_screen_assert(rnd, "11-live-room")
    else:
        rnd.unverified("playback_screens",
                       f"activity 门控未通过（fg={cur_fg or '<未知>'}，未达 PlayerActivity）"
                       f"——播放画面断言未执行（避免在非播放器页面误判；播放器秒退/tap 未达）")
    if rnd.logcat_ok:
        _logcat_slice(rnd, "11-live-slice.log")   # H7：tag 精确切片（live flow: room= 留证）
    _no_new_crash(rnd, "11-live-room")
    rnd.key("BACK"); rnd.key("BACK")   # 播放器首按 BACK 提示语义，双按退出
    time.sleep(6)
    if in_player:
        _assert_playback_metrics(rnd, "直播解码会话", pre)
    else:
        rnd.unverified("playback_metrics:直播解码会话",
                       f"activity 门控未通过（fg={cur_fg or '<未知>'}）——已退出播放器/"
                       f"前台不可证，解码证据未采集（显式 UNVERIFIED，不静默省略）")
    rnd.ensure_home("11")
    rnd.end()


def step_12(rnd):
    rnd.begin(STEPS[12])
    rnd.cold_home()
    time.sleep(HOME_DATA_WAIT)
    # H6：首页首卡内容不确定（feed 服务端驱动乱序，首卡可为任意 VOD；「首页首卡」
    # 假设本身脆弱）——先 dump 留首卡证据 + 弹窗守卫；内容形态在进播放器后经
    # 菜单探针（_vod_form_probe）判别，不得拿直播页当 VOD 测
    ok_home, root_home, _ = rnd.dump("12-home")
    if ok_home and root_home is not None:
        present, _cb = detect_exit_dialog(root_home)
        if present:
            rnd.unverified("exit_dialog_residue",
                           "home dump 为退出弹窗——冷启动不应有残留弹窗，中止该步（dump 已留档）")
            rnd.end()
            return
    pre, pre_ok = _metrics_snapshot(rnd, "12-metrics-pre.txt")   # 播放触发（CENTER）前基线
    if not pre_ok:
        rnd.slog("metrics 基线不可用（原因见 evidence/12-metrics-pre.txt）——播放解码证据将记 UNVERIFIED")
    rnd.key("DPAD_CENTER")   # 初始焦点=内容区首卡 → playVideo
    if not _wait_player_fg(rnd, timeout_s=10):
        # 未达：现场留证 → UNVERIFIED，播放断言不执行（避免非播放器页面误判）
        rnd.dump("12-not-player")
        rnd.shot("12-not-player")
        if rnd.logcat_ok:
            _logcat_slice(rnd, "12-player-slice.log")
        rnd.unverified("nav_player_vod",
                       f"首页首卡 CENTER 后 10s 轮询未达 PlayerActivity: "
                       f"fg={rnd.fg_activity() or '<未知>'}——dump/截图/logcat 已留存，根因待查")
        rnd.unverified("playback_screens",
                       "未达播放器——画面断言未执行（避免在非播放器页面误判）")
        _no_new_crash(rnd, "12-player-vod")
        rnd.ensure_home("12")
        rnd.end()
        return
    # P0 封面预览页（GM-038）：VOD 进 PlayerActivity 后官方默认停预览页
    # （preview_overlay/btn_preview_play）；须先确认并按需起播（tap 播放/DPAD_CENTER），
    # 再等 PLAYER_WAIT 供解码稳定——不得在预览页上直接截帧/菜单探针误判。
    pv_status, pv_detail = _dismiss_preview_if_needed(rnd, "12")
    if pv_status in PREVIEW_OK_STATES:
        rnd.slog(f"封面预览适配: status={pv_status}（{pv_detail}）")
    else:
        rnd.slog(f"封面预览适配失败: status={pv_status}（{pv_detail}）")
    time.sleep(PLAYER_WAIT)
    # H4/H5+reviewer-5(H5/H12)：fg 只查询一次——activity 断言与画面/形态探针
    # 共用同一门控（同 step_11）；门控不过时 playback_screens /
    # content_type_vod_form / playback_metrics 全部显式记 UNVERIFIED
    # （旧实现：metrics 静默省略 + 形态探针不受 activity 结果门控）。
    cur_fg = rnd.fg_activity()
    in_player = _assert_activity(rnd, PKG + "/.PlayerActivity", label="播放器", cur=cur_fg)
    if in_player and pv_status in PREVIEW_OK_STATES:
        # H4/H5：画面断言在 activity 确认之后（避免非播放器页面误判）
        _playback_screen_assert(rnd, "12-player-vod")
        # H6：VOD/直播形态判别（菜单探针）——直播形态 → UNVERIFIED，不拿直播页当 VOD 测
        _vod_form_probe(rnd, "12", pause_playback=(pv_status == "started"))
    elif in_player:
        rnd.dump("12-preview-fail")
        rnd.shot("12-preview-fail")
        rnd.unverified("playback_screens",
                       f"封面预览页未能确认起播（status={pv_status}: {pv_detail}）——"
                       f"画面断言未执行（避免在预览页误判）")
        rnd.unverified("content_type_vod_form",
                       f"封面预览页未能确认起播（status={pv_status}: {pv_detail}）——"
                       f"VOD/直播形态未判别（形态探针未执行）")
    else:
        rnd.unverified("playback_screens",
                       f"activity 门控未通过（fg={cur_fg or '<未知>'}）——画面断言未执行"
                       f"（避免在非播放器页面误判）")
        rnd.unverified("content_type_vod_form",
                       f"activity 门控未通过（fg={cur_fg or '<未知>'}）——VOD/直播形态未判别"
                       f"（形态探针未执行）")
    if rnd.logcat_ok:
        _logcat_slice(rnd, "12-player-slice.log")   # H7：tag 精确切片
    _no_new_crash(rnd, "12-player-vod")
    rnd.key("BACK"); rnd.key("BACK")
    time.sleep(6)
    if in_player:
        _assert_playback_metrics(rnd, "VOD解码会话", pre)
    else:
        rnd.unverified("playback_metrics:VOD解码会话",
                       f"activity 门控未通过（fg={cur_fg or '<未知>'}）——已退出播放器/"
                       f"前台不可证，解码证据未采集（显式 UNVERIFIED，不静默省略）")
    rnd.ensure_home("12")
    rnd.end()


def _menu_visible(root):
    """菜单可见性判别（reviewer-5 H6 修复）：dump 中出现菜单容器/菜单项
    resource-id（bottom_bar/player_menu_row*/player_icon_row/btn_menu_*）——
    uiautomator 排除 GONE 子树，rid 在场 ⇔ 菜单确实唤出（真 dump 口径
    ui09a.xml：菜单容器带 rid、菜单唤出时 bottom_bar/两行容器全在）。
    旧实现整页文案匹配（设置/倍速/…）——页面标题含「设置」「倍速」即误判
    菜单已唤出，后续形态/菜单项断言被页面文本污染。"""
    return bool(_rid_tails(root) & set(MENU_CONTAINER_RIDS + MENU_ITEM_RIDS
                                       + MENU_VOD_RIDS + MENU_LIVE_RIDS))


def _rid_tails(root):
    """收集 dump 全部节点 resource-id 末段集合。uiautomator 排除 GONE 子树 →
    末段在 dump ⇔ 对应 View VISIBLE（applyMenuVisibilityForContent 显隐口径）。"""
    tails = set()
    if root is None:
        return tails
    for n in iter_nodes(root):
        rid = n.get("resource-id") or ""
        if rid:
            tails.add(rid.rsplit("/", 1)[-1])
    return tails


def _menu_form_hits(root):
    """VOD/直播形态判别（reviewer-5 H6）：只取菜单项容器 rid——VOD/PGC：
    btn_menu_next/btn_menu_speed；直播：btn_menu_live_square/btn_menu_live_booking/
    btn_menu_watch_phone（后两者有 roomId/live_status 附加条件，直播广场直播
    形态恒显）。页面文案（标题/简介）不构成形态证据。→ (vod_hit, live_hit)。"""
    tails = _rid_tails(root)
    vod_hit = [r for r in MENU_VOD_RIDS if r in tails]
    live_hit = [r for r in MENU_LIVE_RIDS if r in tails]
    return vod_hit, live_hit


def _node_by_rid(root, rid_tail):
    """按 resource-id 末段找首个节点（菜单容器锚点 tap 目标）→ node 或 None。
    旧 find_anchor(整页文案) 可命中标题/任意文本节点；容器锚点只认 rid
    （reviewer-5 H6：step14 设置项 tap 目标必须锚定 btn_menu_settings）。"""
    if root is None:
        return None
    for n in iter_nodes(root):
        rid = n.get("resource-id") or ""
        if rid and rid.rsplit("/", 1)[-1] == rid_tail:
            return n
    return None


# ------------------------------------------------------------------ P0 封面预览页适配

def _preview_text_fallback_ok(root_tails):
    """无 rid 精确「播放」文本兜底的门控（reviewer-P1-4）：
    ① 根内出现播放态 chrome 锚点（top_bar/bottom_bar/进度/菜单行/center_state/
       btn_play_state 等，showPreview 时均 GONE，与 preview_overlay 互斥）→
       文本可能来自全屏播放态内容/控制条，禁止判预览；
    ② 根含播放器面容器（root_player/player_view）但无 preview_overlay 容器 →
       处于播放/加载态（GONE preview_overlay 不进 dump），禁止仅凭文本「播放」
       判预览。→ bool。"""
    if root_tails & set(PLAYBACK_CHROME_RIDS):
        return False
    if (root_tails & set(PLAYBACK_SURFACE_RIDS)) and "preview_overlay" not in root_tails:
        return False
    return True


def _preview_markers(root):
    """封面预览页锚点命中（源码口径 activity_player.xml）：resource-id 末段
    preview_overlay/btn_preview_play/tv_preview_title/preview_cover，或精确
    「播放」文本（无 rid 兜底，受 _preview_text_fallback_ok 播放态门控）；
    排除播放态图标 btn_play_state 与标题节点 tv_player_title（content-desc/文本
    同为「播放」时不得误判预览）。→ list[str]。"""
    if root is None:
        return []
    tails = _rid_tails(root)
    text_ok = _preview_text_fallback_ok(tails)
    hits = []
    for n in iter_nodes(root):
        rid = n.get("resource-id") or ""
        tail = rid.rsplit("/", 1)[-1] if rid else ""
        if tail in PREVIEW_RID_TAILS:
            hit = tail
        elif tail in PREVIEW_TEXT_EXCLUDE_RIDS:
            continue
        elif node_label(n) == PREVIEW_PLAY_TEXT and text_ok:
            hit = f"text:{PREVIEW_PLAY_TEXT}"
        else:
            continue
        if hit not in hits:
            hits.append(hit)
    return hits


def _preview_play_target(root):
    """预览页起播点击目标：优先 btn_preview_play 节点 bounds 中心（源码 setClick
    PREVIEW_PLAY）；其次精确「播放」文本节点（排除 preview_cover 全屏封面——无
    点击接线、居中 tap 不是官方按钮；排除 btn_play_state/tv_player_title；
    同一播放态门控 _preview_text_fallback_ok）。
    → (x, y) 或 None（None 时调用方走 DPAD_CENTER 预览 OK 键起播路径）。"""
    if root is None:
        return None
    for n in iter_nodes(root):
        rid = n.get("resource-id") or ""
        if rid.rsplit("/", 1)[-1] == "btn_preview_play":
            b = parse_bounds(n.get("bounds"))
            if b:
                return center_of(b)
    text_ok = _preview_text_fallback_ok(_rid_tails(root))
    for n in iter_nodes(root):
        rid = n.get("resource-id") or ""
        tail = rid.rsplit("/", 1)[-1] if rid else ""
        if tail in ("preview_cover",) + PREVIEW_TEXT_EXCLUDE_RIDS:
            continue
        if node_label(n) == PREVIEW_PLAY_TEXT and text_ok:
            b = parse_bounds(n.get("bounds"))
            if b:
                return center_of(b)
    return None


def _loading_markers(root):
    """加载/缓冲态锚点（H4 同口径）：loading_scrim / tv_player_loading rid 或
    「加载中」文案 → True。UGC 进 PlayerActivity 后先 showLoading 再异步
    fetchView → showPreview，加载过渡帧不得误判为直进播放器。"""
    if root is None:
        return False
    for n in iter_nodes(root):
        rid = n.get("resource-id") or ""
        tail = rid.rsplit("/", 1)[-1] if rid else ""
        if tail in ("loading_scrim", "tv_player_loading"):
            return True
        if LOADING_TEXT_MARK in node_label(n):
            return True
    return False


def _playback_ready(root):
    """预览退场后的播放界面就绪判据：预览锚点全消失，且
    ① 控制条/进度锚点（bottom_bar/player_progress_row/player_seek_bar/
       btn_play_state）在场（加载态两栏由 syncStateOverlayBars 收起，出现即已
       起播/控制条可见）；或
    ② 非加载态（loading 锚点消失）+ player 面锚点在場（vod-playing 实测形态：
       控制条 3s 自动隐藏后 dump 可能只剩 player 面）。
    → (ready, anchors)。"""
    if root is None or _preview_markers(root):
        return False, []
    tails = _rid_tails(root)
    ctrl = [r for r in PLAYBACK_CONTROL_RIDS if r in tails]
    surf = [r for r in PLAYBACK_SURFACE_RIDS if r in tails]
    if ctrl:
        return True, ctrl + surf
    if _loading_markers(root):
        return False, []
    return bool(surf), surf


def _dismiss_preview_if_needed(rnd, tag, timeout_s=None, interval=None,
                               attempts=None):
    """step12–14 进入 PlayerActivity 后适配官方封面预览页（GM-038）：
    若当前处于 preview_overlay/btn_preview_play 预览态，则点击「播放」按钮
    （无坐标/重试改 DPAD_CENTER——源码 onKeyDown previewShowing → enterPlayback），
    轮询等待预览锚点消失且播放界面锚点（bottom_bar/进度/player 面）出现后再放行；
    未处于预览态（直进播放器/直播）不发送任何起播键，直接兼容旧流程。

    UGC 异步时序防御：进入 PlayerActivity 后可能先停在 showLoading（fetchView
    未回），预览页尚未上屏——此时在 timeout_s 窗口内等待 preview_overlay 出现，
    或等待直进播放器就绪；两者皆未出现按直进播放器兼容（不误发预览键）。
    预览页本身出现后按阶段二起播（触发 ≤attempts 次、等待 ≤timeout_s、轮询
    interval），全部可注入（离线自测用），值域显式校验（非法 → RoundError）。
    初始检查 dump 不可用 → 不发送任何按键（避免在播放态误触播/暂），返回
    "unknown" 交调用方如实记 UNVERIFIED。
    → (status, detail)：not_preview | started | timeout | unknown。"""
    if timeout_s is None:
        timeout_s = PREVIEW_WAIT_TIMEOUT_S
    if interval is None:
        interval = PREVIEW_POLL_INTERVAL_S
    if attempts is None:
        attempts = PREVIEW_TRIGGER_ATTEMPTS
    if isinstance(timeout_s, bool) or not isinstance(timeout_s, (int, float)) or timeout_s <= 0:
        raise RoundError(f"封面预览等待超时须 > 0（当前 {timeout_s!r}）")
    if isinstance(interval, bool) or not isinstance(interval, (int, float)) or interval <= 0:
        raise RoundError(f"封面预览轮询间隔须 > 0（当前 {interval!r}）")
    if isinstance(attempts, bool) or not isinstance(attempts, int) or not (1 <= attempts <= 10):
        raise RoundError(f"封面预览触发次数须为 1..10 整数（当前 {attempts!r}）")

    ok, root, p = rnd.dump(f"{tag}-preview-check")
    if not ok or root is None:
        rnd.slog("封面预览态检查: dump 通道不可用——无法判别是否预览页，"
                 "不发送预览起播键（避免在播放态误触播/暂）")
        return "unknown", f"dump 通道不可用（{p}）"
    marks = _preview_markers(root)
    if not marks:
        ready, anchors = _playback_ready(root)
        if ready:
            rnd.slog(f"封面预览态检查: 未处于预览页且已见播放界面锚点"
                     f"（{'/'.join(anchors)}）——直进播放器，直接执行后续断言（{p}）")
            return "not_preview", f"dump={p}; detect_polls=0; anchors={'/'.join(anchors)}"
        # 首帧既无预览锚点也无有效播放界面（UGC 进页先 showLoading，fetchView
        # 异步回调后才 showPreview；直进播放器也可能仍在加载）——窗口内观察
        # 预览页是否上屏；出现 → 转起播流程，直进播放器就绪 → not_preview。
        rnd.slog(f"封面预览态检查: 首帧未见预览锚点也未见已起播证据"
                 f"（loading={_loading_markers(root)}）——{timeout_s}s 内等待预览页"
                 f"上屏（UGC fetchView 异步回调）或直进播放器就绪（{p}）")
        deadline = time.time() + timeout_s
        detect_polls = 0
        valid_detect_polls = 0
        seen_loading = _loading_markers(root)
        found_preview = False
        while time.time() < deadline:
            time.sleep(interval)
            detect_polls += 1
            ok2, root2, p2 = rnd.dump(f"{tag}-preview-detect{detect_polls}")
            if not ok2 or root2 is None:
                rnd.slog(f"封面预览观察: 轮询 {detect_polls} dump 通道不可用——继续等待（{p2}）")
                continue
            valid_detect_polls += 1
            seen_loading = seen_loading or _loading_markers(root2)
            marks2 = _preview_markers(root2)
            if marks2:
                root, p, marks = root2, p2, marks2
                found_preview = True
                rnd.slog(f"封面预览观察: 第 {detect_polls} 轮检测到预览页（锚点 "
                         f"{'/'.join(marks)}）——转起播流程（{p2}）")
                break
            ready2, anchors2 = _playback_ready(root2)
            if ready2:
                rnd.slog(f"封面预览观察: 第 {detect_polls} 轮未见预览页且播放界面锚点在場"
                         f"（{'/'.join(anchors2)}）——直进播放器（{p2}）")
                return "not_preview", (f"dump={p2}; detect_polls={detect_polls}; "
                                       f"anchors={'/'.join(anchors2)}")
        if not found_preview:
            if valid_detect_polls == 0:
                rnd.slog(f"封面预览观察: 观察窗 {timeout_s}s/{detect_polls} 轮内 dump "
                         "通道持续不可用——无法判别预览页是否上屏，返回 unknown")
                return "unknown", (f"观察窗 dump 通道持续不可用（wait={timeout_s}s; "
                                   f"detect_polls={detect_polls}; {p}）")
            rnd.slog(f"封面预览观察: {timeout_s}s/{detect_polls} 轮内未出现预览页"
                     f"（loading={seen_loading}）——按直进播放器兼容，不发送预览键")
            return "not_preview", (f"未出现预览页（wait={timeout_s}s; "
                                   f"detect_polls={detect_polls}; "
                                   f"loading={seen_loading}; {p}）")

    rnd.slog(f"封面预览态检查: 检测到封面预览页（锚点 {'/'.join(marks)}）——触发起播"
             f"（最多 {attempts} 次/等待上限 {timeout_s}s；{p}）")
    deadline = time.time() + timeout_s
    triggered = polls = 0
    last_root, last_p = root, p
    # fresh：last_root 是否来自最近一轮成功 dump。dump 失败轮必须置 False ——
    # 严禁沿用陈旧 last_root 盲发下一次 DPAD_CENTER（视频可能已起播，此时
    # DPAD_CENTER 会暂停播出；reviewer-P1-2）。
    fresh = True
    while True:
        if time.time() >= deadline:
            break
        if fresh and _preview_markers(last_root) and triggered < attempts:
            triggered += 1
            # 首次优先点击 btn_preview_play 坐标；重试/无坐标走 DPAD_CENTER 兜底
            target = _preview_play_target(last_root) if triggered == 1 else None
            if target is not None:
                rnd.slog(f"封面预览起播: 第 {triggered}/{attempts} 次 tap btn_preview_play "
                         f"中心 ({target[0]},{target[1]})")
                rnd.tap(*target)
            else:
                rnd.slog(f"封面预览起播: 第 {triggered}/{attempts} 次 DPAD_CENTER"
                         f"（预览页 OK 键 enterPlayback 路径）")
                rnd.key("DPAD_CENTER")
        if time.time() >= deadline:
            break
        time.sleep(interval)
        polls += 1
        ok2, root2, p2 = rnd.dump(f"{tag}-preview-wait{polls}")
        if not ok2 or root2 is None:
            fresh = False
            rnd.slog(f"封面预览起播: 轮询 {polls} dump 通道不可用——标记陈旧态，"
                     f"不沿用上一轮 dump 重发起播键，继续等待（{p2}）")
            continue
        last_root, last_p = root2, p2
        fresh = True
        if not _preview_markers(root2):
            ready, anchors = _playback_ready(root2)
            if ready:
                rnd.slog(f"封面预览起播确认: 预览锚点已消失，播放界面锚点在場"
                         f"（{'/'.join(anchors)}；触发 {triggered} 次/轮询 {polls} 次；{p2}）")
                return "started", (f"dump={p2}; triggers={triggered}; polls={polls}; "
                                   f"anchors={'/'.join(anchors)}")
            rnd.slog("封面预览起播: 预览锚点已消失但尚未确认起播"
                     f"（loading={_loading_markers(root2)}，未见 bottom_bar/进度或非加载"
                     "播放面锚点）——继续等待播放界面")
    if fresh and _preview_markers(last_root):
        return "timeout", (f"触发 {triggered} 次后 {timeout_s}s 内仍处预览页"
                           f"（锚点 {'/'.join(_preview_markers(last_root))}；"
                           f"轮询 {polls} 次；{last_p}）")
    if not fresh:
        return "timeout", (f"最后轮询 dump 通道不可用（陈旧 root 不复用；最近成功 dump "
                           f"{last_p or '<无>'}；触发 {triggered} 次/轮询 {polls} 次）")
    return "timeout", (f"预览锚点已消失但 {timeout_s}s 内未检测到播放界面锚点"
                       f"（{'/'.join(PLAYBACK_READY_RIDS)}；触发 {triggered} 次/"
                       f"轮询 {polls} 次；{last_p}）")


def _quality_label_text(root):
    """清晰度菜单项标签文本（tv_menu_quality_label 源码级锚点）——避免标题/
    其它行含同词（如视频标题含「高清」）假满足正则。实际标签 =
    Prefs.qualityLabelDesc：「360P 流畅/480P 标清/720P 高清/1080P 蓝光/4K」。
    → str（可能为空）。"""
    for n in iter_nodes(root):
        rid = n.get("resource-id") or ""
        if rid.endswith("/tv_menu_quality_label"):
            lbl = node_label(n)
            if lbl:
                return lbl
    return ""


def _menu_keepalive_tick(rnd):
    """发一次保活键。键选取依据 MENU_KEEPALIVE_KEY 注释与源码核实：
    menuVisible 期间 DPAD_UP(19) 落 moveMenuFocusVertical 纯焦点移动
    （seekbar OnKeyListener 与 onKeyDown menuVisible 分支，无点击/无 seek/
    不开面板/不收菜单）；菜单隐藏态 onKeyDown DPAD_UP 分支
    （PlayerActivity.java:5369-5381）调用 showMenu() 重新唤出控制条——
    对保活属正向兜底（菜单被误收时下一发保活键重新唤出），非副作用键。

    reviewer-8(缺陷1)：走 shr 结构化通道——Device.sh 只取 stdout、超时返回
    空串、丢弃 rc/stderr，无法判定成败（未送达会被记成成功保活）。单次往返
    超时 MENU_KEEPALIVE_TICK_TIMEOUT_S（明确小于 join 宽限）；超时/非零 rc →
    RoundError（循环如实 WARN 并停止，不把失败尝试计为成功）。"""
    cmd = f"input keyevent {keycode_for(MENU_KEEPALIVE_KEY)}"
    to = MENU_KEEPALIVE_TICK_TIMEOUT_S
    r = rnd.dev.shr(cmd, timeout=to)
    if r.timed_out:
        raise RoundError(f"保活键发送超时({to}s): {cmd}")
    if not r.ok:
        raise RoundError(f"保活键发送失败 rc={r.rc}: {r.stderr[:200] or '<无 stderr>'}")


def _menu_keepalive_send(rnd, tick, stats, stats_lock):
    """发一次保活键并实时记账（attempts/success 分离，失败不计 success）。
    失败不向主流程抛出：WARN（含第 N 次尝试/已成功数/原因）后返回 False。"""
    with stats_lock:
        stats["attempts"] += 1
        att, suc = stats["attempts"], stats["success"]
    try:
        tick(rnd)
    except Exception as e:
        msg = (f"WARN: 菜单保活键发送失败（第 {att} 次尝试/已成功 {suc}）：{e}"
               "——保活失效，交重试轮兜底")
        log = getattr(rnd, "log", None)
        if log:
            log(msg)
        return False
    with stats_lock:
        stats["success"] += 1
    return True


def _menu_keepalive_loop(rnd, stop_evt, interval=None, tick=None, stats=None,
                         stats_lock=None, pause_evt=None, tick_lock=None):
    """后台保活循环：每 interval 秒发一次键直到 stop_evt 置位，返回成功次数。
    interval 必须显著小于菜单自动隐藏延时（3s），保证每次重置都先于上一个
    计时到期（parse_keepalive_interval 区间校验）；tick 可注入（离线自测用
    计数替身；默认 _menu_keepalive_tick）。

    reviewer-8(缺陷1)：attempts 与 success 分开统计——tick 失败（抛错，含
    shr rc≠0/超时的 RoundError）不计入 success；WARN 消息含尝试序号/成功数/
    原因，如实记录后停止：保活失效交重试轮兜底，绝不让保活线程异常打断
    主取证流程。
    reviewer-8(缺陷3)：stats（dict {attempts,success}）与 stats_lock 在循环内
    实时累加——主线程 join 超时、线程未返回时也能读到真实计数（旧实现只在
    循环返回后赋值 state["n"]，join 超时记 0 次而实际已发按键）。
    step14/Round-005：pause_evt 置位（uidump 空闲窗口）期间不发键；tick_lock
    供主线程在 pause 置位后等待在飞 tick 结束并独占捕获窗口（避免 keyevent
    注入与 uiautomator dump 并发）；stop_evt 置位后即使在锁上排队也不再发键。"""
    interval = parse_keepalive_interval(
        MENU_KEEPALIVE_INTERVAL_S if interval is None else interval, name="ka_interval")
    tick = tick or _menu_keepalive_tick
    if stats is None:
        stats = {"attempts": 0, "success": 0}
    if stats_lock is None:
        stats_lock = threading.Lock()
    while not stop_evt.wait(interval):
        if pause_evt is not None and pause_evt.is_set():
            continue
        if tick_lock is None:
            if not _menu_keepalive_send(rnd, tick, stats, stats_lock):
                break
            continue
        with tick_lock:
            if stop_evt.is_set():
                break
            if pause_evt is not None and pause_evt.is_set():
                continue
            if not _menu_keepalive_send(rnd, tick, stats, stats_lock):
                break
    with stats_lock:
        return stats["success"]


def _open_menu_and_dump(rnd, base_tag, attempts=3, ka_interval=None,
                        ka_tick=None, ka_join_timeout=None, ka_settle=None,
                        ka_backoff=None, ka_backoff_max=None):
    """H3（round-001 根因修复）：唤出菜单 → 保活期「截图+dump」→ 命中即停。

    根因（round-001 实测）：uiautomator dump 单次 2–5s（step13 三轮 DOWN→dump
    均 ~5s 全未命中；step14 ~2s 侥幸命中）——菜单唤出 3s 后自动隐藏
    （menuHideRunnable→hideMenu→bottomBar GONE；uiautomator 排除 GONE 子树 →
    菜单 rid 从 dump 消失），旧序列 DOWN→截图→dump 的快照常落在收起后，
    三轮全 miss（假 UNVERIFIED）。「<2s 窗口」赌注不稳健，dump 耗时不可控。

    修复（源码口径，不松判）：dispatchKeyEvent 唯一收口点——menuVisible 期间
    任意键 ACTION_DOWN 重置 3s 自动隐藏计时；后台线程每 ka_interval 秒发
    DPAD_UP(19)（menuVisible 期纯焦点移动；隐藏态重新唤出控制条，见
    _menu_keepalive_tick 源码口径）。循环「DOWN→保活(截图+dump)→命中即停」
    （≤attempts 轮）；保活尝试/成功数与覆盖时长记入步骤日志（诚实证据）。

    step14/Round-005 修复（idle-state 并发冲突）：保活键在 uidump 期间持续注入
    会使 uiautomator 永远等不到空闲态（ERROR: could not get idle state.）。
    现在 uidump 前先挂起保活：pause 置位 + 取 tick 锁等在飞 tick 结束 +
    末发一发保活键重置 3s 自动隐藏计时 + 静置 ka_settle 等输入排空，再在
    无按键注入的空闲窗口执行 dump；dump 后解除挂起并补发一发保活键给调用方
    随即断言/tap 留足菜单可见窗口。轮次未命中/异常时按指数退避（ka_backoff
    base*2^(n-1)，封顶 ka_backoff_max）重试，避免短周期连续轰炸。

    reviewer-8(缺陷2)：attempts（1..10 整数）与 interval（0 < iv < 3.0）入口
    显式校验（RoundError），软下限以下 WARN；ka_settle/ka_backoff/
    ka_backoff_max 同样入口校验（先于任何设备操作）。
    reviewer-8(缺陷3)：保活线程生命周期防御——tick 单发 adb 往返 ≤2s
    （明确小于 join 宽限 5s）；stop 置位后循环不再发新键；join 超时 →
    二次宽限 + WARN（在飞 tick 至多一发自然结束，adb 子进程由超时 kill）；
    计数经 stats+锁实时累加，主线程按读取时刻如实记录（不再只在线程返回
    后赋值）。ka_interval/ka_tick/ka_join_timeout/ka_settle/ka_backoff/
    ka_backoff_max 仅离线自测注入（真实执行走默认值/环境变量）。
    → (ok, root, path, 轮数)。"""
    attempts = validate_menu_attempts(attempts)
    iv = parse_keepalive_interval(
        MENU_KEEPALIVE_INTERVAL_S if ka_interval is None else ka_interval, name="ka_interval")
    settle = (MENU_KA_DUMP_SETTLE_S if ka_settle is None
              else parse_nonneg_seconds(ka_settle, "ka_settle"))
    if settle >= MENU_KEEPALIVE_MAX_S:
        raise RoundError(f"ka_settle={settle} 非法：须 <{MENU_KEEPALIVE_MAX_S}s"
                         "（菜单 3s 自动隐藏，静置过长菜单已收起）")
    backoff_base = (MENU_DUMP_BACKOFF_BASE_S if ka_backoff is None
                    else parse_nonneg_seconds(ka_backoff, "ka_backoff"))
    backoff_cap = (MENU_DUMP_BACKOFF_MAX_S if ka_backoff_max is None
                   else parse_nonneg_seconds(ka_backoff_max, "ka_backoff_max"))
    if backoff_cap < backoff_base:
        raise RoundError(f"ka_backoff_max={backoff_cap} < ka_backoff={backoff_base} 非法")
    if iv < MENU_KEEPALIVE_MIN_S:
        rnd.log(f"WARN: 保活间隔 {iv}s < 软下限 {MENU_KEEPALIVE_MIN_S}s——adb 往返"
                "高频发键可能干扰 dump（自测注入场景）")
    jt = MENU_KA_JOIN_TIMEOUT_S if ka_join_timeout is None else ka_join_timeout
    tick_fn = ka_tick or _menu_keepalive_tick
    last = (False, None, None)
    used = 0
    for attempt in range(1, attempts + 1):
        rnd.key("DPAD_DOWN", settle=0.4)
        used = attempt
        tag = base_tag if attempt == 1 else f"{base_tag}-r{attempt}"
        stop = threading.Event()
        pause = threading.Event()
        tick_lock = threading.Lock()
        ka_stats = {"attempts": 0, "success": 0}
        ka_lock = threading.Lock()

        # 默认参数绑定当轮对象：杜绝循环闭包晚绑定——若上一轮线程病存（两次
        # join 宽限后仍活），其闭包仍指向旧 stop（已置位）而非下一轮新 Event，
        # 返回后绝不会再发新保活键。
        def _ka(_stop=stop, _stats=ka_stats, _lock=ka_lock, _iv=iv, _tick=ka_tick,
                _pause=pause, _tlock=tick_lock):
            _menu_keepalive_loop(rnd, _stop, _iv, tick=_tick,
                                 stats=_stats, stats_lock=_lock,
                                 pause_evt=_pause, tick_lock=_tlock)

        ka = threading.Thread(target=_ka, daemon=True, name=f"menu-ka-{tag}")
        t0 = time.monotonic()
        ok, root, p, shot = False, None, None, None
        pause_locked = False
        ka.start()
        try:
            shot = rnd.shot(f"{tag}-shot")
            # uidump 前挂起保活：pause 置位 + 取 tick 锁等在飞 tick 结束 →
            # 独占无按键注入的空闲窗口；末发一发键重置 3s 自动隐藏计时后静置。
            pause.set()
            pause_locked = tick_lock.acquire(timeout=jt)
            if pause_locked:
                if _menu_keepalive_send(rnd, tick_fn, ka_stats, ka_lock):
                    rnd.slog(f"保活挂起: {MENU_KEEPALIVE_KEY} 重置自动隐藏计时，"
                             f"静置 {settle}s 后 uidump（空闲窗口）")
            else:
                rnd.log(f"WARN: 保活线程在飞 tick 未在 {jt}s 内结束——已置 pause "
                        "不再发新键，本轮 dump 可能受在飞键干扰（交退避重试）")
            if settle > 0:
                time.sleep(settle)
            try:
                ok, root, p = rnd.dump(tag)
            except Exception as e:
                ok, root, p = False, None, None
                rnd.log(f"WARN: dump {tag} 异常 {e!r}——按失败处理，交退避重试")
            if pause_locked:
                # dump 完成后再补发一发保活键重置自动隐藏计时（此键晚于 uidump，
                # 不干扰已捕获快照），给调用方随即断言/tap 留足菜单可见窗口。
                _menu_keepalive_send(rnd, tick_fn, ka_stats, ka_lock)
                rnd.slog("保活恢复: uidump 已完成，补发保活键并解除挂起")
        finally:
            # dump 结束恢复保活（清 pause + 放 tick 锁），再停本轮保活线程
            pause.clear()
            if pause_locked:
                tick_lock.release()
            stop.set()
            ka.join(timeout=jt)
            if ka.is_alive():
                # tick 单发 ≤2s < join 宽限：在飞 tick 本应在宽限内结束；仍存活
                # 说明通道病卡——二次宽限 + WARN（stop 已置位：至多一发在飞
                # tick 自然结束，不会再发新键）。
                rnd.log(f"WARN: 保活线程 {jt}s 内未退出（tick 通道病卡?）——"
                        "二次宽限等待；stop 已置位，不会再发新保活键，"
                        "至多一发在飞 tick 自然结束")
                ka.join(timeout=jt)
                if ka.is_alive():
                    rnd.log("WARN: 保活线程仍存活（daemon 线程随进程退出兜底）——"
                            "本轮计数以实时读取为准，可能不含未结束一发")
        with ka_lock:
            att, suc = ka_stats["attempts"], ka_stats["success"]
        rnd.slog(f"保活: {suc}×{MENU_KEEPALIVE_KEY}(尝试 {att}，间隔 {iv}s，"
                 f"覆盖截图+dump {time.monotonic() - t0:.1f}s)")
        if ok and root is not None and _menu_visible(root):
            if shot is not None:
                rnd.cur.screenshot = shot
            return ok, root, p, used
        last = (ok, root, p)
        rnd.slog(f"菜单 dump 第 {attempt} 轮未命中菜单节点——重新唤出重试")
        if attempt < attempts:
            delay = _menu_retry_backoff(attempt, base=backoff_base, cap=backoff_cap)
            if delay > 0:
                rnd.slog(f"退避 {delay:.2f}s 后重试菜单唤出（第 {attempt + 1} 轮）")
                time.sleep(delay)
    return last[0], last[1], last[2], used


_PLAYER_LOG_LINE_RE = re.compile(
    r"\b[VDIWEF]/(BiliTV\.Player)\s*\(\s*(\d+)\):\s*(.*)$")
_PLAYER_STATE_RE = re.compile(
    r"^onPlaybackStateChanged:\s*([A-Z]+),\s*playWhenReady=(true|false)\b")
_PLAYER_PLAYING_RE = re.compile(r"^onIsPlayingChanged:\s*(true|false)\b")
# onPlayWhenReadyChanged：应用日志若挂出按 `onPlayWhenReadyChanged: false` /
# `onPlayWhenReadyChanged(playWhenReady=false, reason=...)` 解析；无该日志时
# state 行内的 playWhenReady 字段仍是同源权威值。
_PLAYER_PWR_RE = re.compile(
    r"^onPlayWhenReadyChanged\s*(?::\s*|\(\s*)(?:playWhenReady\s*=\s*)?(true|false)\b")
_PLAYER_MENU_RE = re.compile(r"^menu (shown|hidden)\b")


def parse_player_log_state(text, pid=None):
    """解析 BiliTV.Player logcat 切片为当前播放器状态快照（纯函数）。

    只取最后一条 onPlaybackStateChanged / onIsPlayingChanged /
    onPlayWhenReadyChanged / menu shown|hidden。pwr 为两路 playWhenReady 信号的
    末态（state 行内 playWhenReady 与 onPlayWhenReadyChanged 行按日志顺序
    last-wins），pwr_line 记录该末态来源行以便判定“是否出现新 pwr 证据”。
    pid 给定时仅采信该进程行：logcat -d 保留历史进程日志（Round-007 实证：上一
    步骤直播播放器 pid 65243 的 READY/暂停行仍在 buffer 中），旧进程状态不得污染
    当前 PlayerActivity 判定。→ dict 或 None（无匹配行）。"""
    if not text:
        return None
    snap = {"pid": str(pid) if pid else "", "state": None, "pwr": None,
            "state_line": "", "pwr_line": "",
            "is_playing": None, "playing_line": "",
            "pwr_changed": None, "pwr_changed_line": "",
            "menu": None, "menu_line": ""}
    seen = False
    for line in text.splitlines():
        m = _PLAYER_LOG_LINE_RE.search(line)
        if not m:
            continue
        line_pid, msg = m.group(2), m.group(3).strip()
        if pid and line_pid != str(pid):
            continue
        seen = True
        ms = _PLAYER_STATE_RE.match(msg)
        if ms:
            snap["state"] = ms.group(1)
            snap["pwr"] = ms.group(2) == "true"
            snap["state_line"] = line.rstrip("\r\n")
            snap["pwr_line"] = snap["state_line"]
            continue
        mw = _PLAYER_PWR_RE.match(msg)
        if mw:
            snap["pwr_changed"] = mw.group(1) == "true"
            snap["pwr_changed_line"] = line.rstrip("\r\n")
            snap["pwr"] = snap["pwr_changed"]
            snap["pwr_line"] = snap["pwr_changed_line"]
            continue
        mp = _PLAYER_PLAYING_RE.match(msg)
        if mp:
            snap["is_playing"] = mp.group(1) == "true"
            snap["playing_line"] = line.rstrip("\r\n")
            continue
        mm = _PLAYER_MENU_RE.match(msg)
        if mm:
            snap["menu"] = mm.group(1)
            snap["menu_line"] = line.rstrip("\r\n")
    return snap if seen else None


def _player_log_snapshot(rnd):
    """读取当前 App 进程的播放器日志状态快照。→ dict 或 None（通道不可用/无日志）。

    失败/超时一律返回 None（调用方退回旧单次 CENTER 行为，不因日志通道异常
    阻塞或误操作）；pid 由 pidof 实时取得，避免历史进程日志串台。"""
    if not getattr(rnd, "logcat_ok", False):
        return None
    r = rnd.dev.shr(f"pidof {PKG}", timeout=PAUSE_LOG_CMD_TIMEOUT_S)
    if not r.ok or r.timed_out:
        return None
    pids = re.findall(r"\d+", r.stdout or "")
    if not pids:
        return None
    lr = rnd.dev.shr(
        f"logcat -d -v time *:S {PLAYER_STATE_LOG_TAG}:V | "
        f"tail -n {PLAYER_STATE_LOG_TAIL_N}", timeout=PAUSE_LOG_CMD_TIMEOUT_S)
    if not lr.ok or lr.timed_out:
        return None
    return parse_player_log_state(lr.stdout or "", pid=pids[0])


def _wait_player_log(rnd, pred, timeout_s, interval_s=None):
    """有界轮询播放器日志快照直至 pred(snap) 为真 → 最后快照（可能 None）。
    每轮 sleep interval_s（虚拟时钟自测同样推进），超时即返回，不无限等待。"""
    iv = PAUSE_STATE_POLL_S if interval_s is None else interval_s
    deadline = time.monotonic() + timeout_s
    snap = None
    while True:
        snap = _player_log_snapshot(rnd)
        if snap is not None and pred(snap):
            return snap
        if time.monotonic() >= deadline:
            return snap
        time.sleep(iv)


def _pause_playback_for_menu_capture(rnd, tag):
    """菜单 dump 前的播放暂停（E2E 工具稳定化，不改 App/不改判定口径）：
    播放中 PlayerActivity 每秒 updateProgress 会改写 tv_time_current/seek_bar
    并产生无障碍事件，uiautomator 在菜单 3s 自动隐藏前等不到空闲态（实测
    dump 耗时 4–5s，快照落在菜单收起后 → 菜单 rid 消失）；暂停后进度不再
    变化，dump ~2s 即可在菜单可见期内捕获（manual-supplement 实测口径）。
    菜单隐藏态下 DPAD_CENTER = handleOkKey → togglePlayPause + showMenu
    （PlayerActivity:5387-5423），即暂停播放并顺带唤出控制条；随后
    _open_menu_and_dump 的 DPAD_DOWN 仅作菜单内焦点移动/重置计时，不点任何项。
    调用前提：菜单处于隐藏态（_enter_player_menu 等满 PLAYER_MENU_WAIT 后 /
    _vod_form_probe 开头），避免 CENTER 被菜单焦点条目消费。

    Round-007 step12 修复（ENDED 短视频）：播放自然播完进入 STATE_ENDED 时，
    隐藏态 DPAD_CENTER 的 togglePlayPause 判定 playIntent=false（STATE_ENDED
    显式排除在暂停意图外）→ 走「播完按 OK 从头再播」else 分支 seekTo(0)+play()
    并 showMenu。旧实现到此即止，误以为已暂停，实际在重播（logcat: BUFFERING/
    READY playWhenReady=true → menu shown → 3s 后 menu hidden），uidump 等空闲态
    5.3s 超过自动隐藏窗口 → 菜单 rid 消失假 UNVERIFIED。现以当前进程的播放器
    日志状态为据：ENDED 时执行有界「CENTER 重播 → MENU 收菜单（menuVisible 分支
    hideMenu，不喂退出流程）→ 待重播起播 → CENTER 暂停」流程，仅在
    playWhenReady=false / onIsPlayingChanged=false 新事件落地后返回；非 ENDED
    且播放意图在时保持既有单次 CENTER 不变；已暂停时跳过 CENTER 防止误续播；
    日志通道不可用时退回旧单次 CENTER。

    reviewer-r4b 缺陷整改（盲发键 + 暂停核验误判/误续播）：
    - MENU 只在快照 menu=="shown" 时发；menu=="hidden"（3s 自动隐藏）跳过 MENU
      直接进 CENTER；menu is None（无 menu shown/hidden 日志、可见性未知）WARN
      停止不发任何键。隐藏态短按 MENU 在 PlayerActivity.handleMenuKey 走
      toggleDanmaku()（menuVisible=false 分支），盲发会误切弹幕开关。
    - MENU 收条后再次快照必须确认 menu=="hidden" 才发 CENTER，否则停止。
    - 暂停核验：出现新 pwr 行（onPlaybackStateChanged 内 playWhenReady 或
      onPlayWhenReadyChanged）时以该值为准——新 state 行且 pwr=true（重播后
      短暂 BUFFERING 等）判未暂停；新 pwr=false 判暂停。无新 pwr 行时，
      新 onIsPlayingChanged=false 判暂停（media3 READY 暂停不改 state 行），
      新 onIsPlayingChanged=true 判未暂停。缓冲中暂停（isPlaying 已 false，
      media3 不发新 state/false 行）的等价权威信号：隐藏态 CENTER 走
      handleOkKey→togglePlayPause（前置 state!=ENDED 且 pwr=true 必进 pause
      分支）→showMenu，新 menu shown 行 + 无新 pwr=true/isPlaying=true 证据。
    - 核验失败且 state!=ENDED 立即停止，不再发 CENTER（避免 togglePlayPause
      else→play() 误续播）；仅 state==ENDED 才进下一轮重播。"""
    snap = _player_log_snapshot(rnd)
    if snap is None or snap.get("state") is None:
        why = ("日志通道未启用" if not getattr(rnd, "logcat_ok", False)
               else "未读到当前进程播放器状态日志")
        rnd.key("DPAD_CENTER", settle=0.5)
        rnd.slog(f"菜单捕获前暂停播放（DPAD_CENTER 隐藏态=播/暂切换+showMenu；"
                 f"{why}，沿用单次切换）：{tag}")
        return
    state, pwr = snap.get("state"), snap.get("pwr")
    rnd.slog(f"菜单捕获前播放器状态（logcat 当前进程）：state={state} "
             f"playWhenReady={pwr} isPlaying={snap.get('is_playing')} "
             f"menu={snap.get('menu')}（{tag}）")
    if state != "ENDED" and (pwr is False
                             or (state == "READY" and snap.get("is_playing") is False)):
        # 已暂停：再发 CENTER 会走 play() 误续播并唤出菜单（菜单 dump 仍会慢）。
        # 注：media3 暂停不改 playbackState，onPlaybackStateChanged 状态行可能仍是
        # READY/playWhenReady=true（实跑 Round-007 修复验证日志实证），权威信号是
        # 新落地的 onIsPlayingChanged=false。
        rnd.slog(f"播放器已暂停（state={state} playWhenReady={pwr} "
                 f"isPlaying={snap.get('is_playing')}）——跳过 CENTER，"
                 f"避免误续播（{tag}）")
        return
    if state != "ENDED":
        # 非 ENDED 且播放意图在（READY/BUFFERING, playWhenReady=true）：既有单次
        # CENTER 即暂停 + showMenu，行为保持不变。
        rnd.key("DPAD_CENTER", settle=0.5)
        rnd.slog(f"菜单捕获前暂停播放（DPAD_CENTER 隐藏态=播/暂切换+showMenu）：{tag}")
        return
    rnd.slog(f"检测到播放已 ENDED（playWhenReady={pwr}；{tag}）——ENDED 隐藏态 CENTER "
             f"会走「从头再播」+showMenu 不会暂停；执行有界「重播→MENU 收菜单→"
             f"CENTER 暂停」流程（≤{PAUSE_ENDED_MAX_ROUNDS} 轮）")
    for attempt in range(1, PAUSE_ENDED_MAX_ROUNDS + 1):
        cur = _player_log_snapshot(rnd)
        if cur is None or cur.get("state") is None:
            rnd.slog(f"WARN: ENDED 暂停流程第 {attempt} 轮读取播放器状态失败——"
                     f"停止后续按键（{tag}）")
            return
        st, cpwr = cur.get("state"), cur.get("pwr")
        if st != "ENDED" and cpwr is False:
            rnd.slog(f"ENDED→重播后暂停成功（第 {attempt} 轮）：state={st} "
                     f"playWhenReady=false isPlaying={cur.get('is_playing')}（{tag}）")
            return
        menu = cur.get("menu")
        if menu is None:
            rnd.slog(f"WARN: ENDED 暂停流程第 {attempt} 轮菜单可见性未知（快照无 "
                     f"menu shown/hidden 日志）——不盲发 MENU/CENTER，停止后续按键"
                     f"（{tag}）")
            return
        if menu == "shown":
            # 菜单可见时 CENTER 会被焦点菜单项消费：仅快照 menu=="shown" 才用
            # MENU 收条（onKeyDown menuVisible 分支 hideMenu + 吞 UP；不触发
            # BACK 退出提示/不点菜单项）。隐藏态短按 MENU 会 toggleDanmaku()，
            # 故 menu=="hidden" 分支不得发 MENU。
            rnd.key("MENU", settle=0.4)
            rnd.slog(f"暂停流程第 {attempt} 轮：控制条可见，MENU 收条"
                     f"（menuVisible→hideMenu，不喂退出流程）")
            cur = _player_log_snapshot(rnd)
            if cur is None or cur.get("state") is None:
                rnd.slog(f"WARN: 暂停流程第 {attempt} 轮收条后状态读取失败——"
                         f"停止后续按键（{tag}）")
                return
            if cur.get("menu") != "hidden":
                rnd.slog(f"WARN: 暂停流程第 {attempt} 轮 MENU 收条后菜单未确认隐藏"
                         f"（menu={cur.get('menu')!r}）——不盲发 CENTER，停止后续按键"
                         f"（{tag}）")
                return
            st, cpwr = cur.get("state"), cur.get("pwr")
            if st != "ENDED" and cpwr is False:
                rnd.slog(f"ENDED→重播后暂停成功（第 {attempt} 轮）：state={st} "
                         f"playWhenReady=false isPlaying={cur.get('is_playing')}（{tag}）")
                return
        # menu=="hidden"：控制条已 3s 自动隐藏，跳过 MENU 直接进 CENTER 暂停。
        ref_state_line = cur.get("state_line") or ""
        ref_play_line = cur.get("playing_line") or ""
        ref_pwr_line = cur.get("pwr_line") or ref_state_line
        ref_menu_line = cur.get("menu_line") or ""
        rnd.key("DPAD_CENTER", settle=0.5)
        if st == "ENDED":
            rnd.slog(f"第 {attempt} 轮 CENTER 命中 ENDED「从头再播」——等待重播起播"
                     f"日志（≤{PAUSE_RESTART_TIMEOUT_S}s）")

            def _restarted(s, _sline=ref_state_line, _pline=ref_play_line):
                if not s:
                    return False
                if (s.get("state") == "READY" and s.get("pwr") is True
                        and (s.get("state_line") or "") != _sline):
                    return True
                return (s.get("is_playing") is True
                        and (s.get("playing_line") or "") != _pline)

            restarted = _wait_player_log(rnd, _restarted, PAUSE_RESTART_TIMEOUT_S)
            if restarted is None or not _restarted(restarted):
                rnd.slog(f"WARN: 第 {attempt} 轮 CENTER 后未观测到重播起播证据"
                         f"（state=None）——停止后续按键以免误操作（{tag}）")
                return
            rnd.slog(f"重播已起播（第 {attempt} 轮）：state={restarted.get('state')} "
                     f"playWhenReady={restarted.get('pwr')} "
                     f"isPlaying={restarted.get('is_playing')} "
                     f"menu={restarted.get('menu')}")
            continue
        # 非 ENDED 且播放意图在：此 CENTER = 暂停 + showMenu，核验暂停日志证据。

        def _paused(s, _sline=ref_state_line, _pline=ref_play_line,
                    _plline=ref_pwr_line, _mline=ref_menu_line):
            if not s:
                return False
            # ① 新 pwr 行（state 行内 playWhenReady 或 onPlayWhenReadyChanged）：
            # 以其值为准。新 state 行且 pwr=true（重播后短暂 BUFFERING 等）→ 未暂停。
            if (s.get("pwr") is not None
                    and (s.get("pwr_line") or "") != _plline):
                return s.get("pwr") is False
            # ② 新 onIsPlayingChanged=false（READY 暂停无新 state 行时的权威信号）；
            # 缓冲转换误报的新 false 行已在 ① 被新 state 行 pwr=true 拦下。
            if (s.get("is_playing") is False
                    and (s.get("playing_line") or "") != _pline):
                return True
            if (s.get("is_playing") is True
                    and (s.get("playing_line") or "") != _pline):
                return False
            # ③ 等价权威信号（缓冲中暂停无新播放器事件）：隐藏态 CENTER 走
            # handleOkKey→togglePlayPause（前置 state!=ENDED 且 pwr=true ⇒ 必进
            # pause 分支）→showMenu；新 menu shown 行 + ① 无新 pwr=true 证据。
            return (s.get("menu") == "shown"
                    and (s.get("menu_line") or "") != _mline)

        paused = _wait_player_log(rnd, _paused, PAUSE_VERIFY_TIMEOUT_S)
        if paused is not None and _paused(paused):
            new_pwr = (paused.get("pwr") is not None
                       and (paused.get("pwr_line") or "") != ref_pwr_line)
            new_play_false = (paused.get("is_playing") is False
                              and (paused.get("playing_line") or "") != ref_play_line)
            if new_pwr and paused.get("pwr_changed_line") == paused.get("pwr_line"):
                ev = ("新 onPlayWhenReadyChanged 行（playWhenReady=false 权威信号）")
            elif new_pwr:
                ev = ("新 onPlaybackStateChanged 行（playWhenReady=false 权威信号）")
            elif new_play_false:
                ev = ("新 onIsPlayingChanged=false 行（权威暂停信号；state 行仍是旧值 "
                      "playWhenReady=true——media3 暂停不发新 state 行）")
            else:
                ev = ("等价权威信号：新 menu shown 行（缓冲中暂停无新播放事件；隐藏态 "
                      "CENTER→handleOkKey→togglePlayPause 暂停分支→showMenu）+ "
                      "无新 pwr=true/isPlaying=true 证据")
            rnd.slog(f"ENDED→重播后暂停成功（logcat 证据，第 {attempt} 轮）：{ev}；"
                     f"state={paused.get('state')} pwr={paused.get('pwr')} "
                     f"isPlaying={paused.get('is_playing')} menu={paused.get('menu')}"
                     f"（{tag}）")
            return
        rnd.slog(f"WARN: 第 {attempt} 轮 CENTER 后未观测到暂停日志证据"
                 f"（state={None if paused is None else paused.get('state')} "
                 f"playWhenReady={None if paused is None else paused.get('pwr')} "
                 f"isPlaying={None if paused is None else paused.get('is_playing')} "
                 f"menu={None if paused is None else paused.get('menu')}）")
        if paused is not None and paused.get("state") == "ENDED":
            continue
        rnd.slog(f"WARN: 暂停核验失败且 state!=ENDED——停止，不再发 CENTER"
                 f"（避免 togglePlayPause else→play() 误续播；{tag}）")
        return
    rnd.slog(f"WARN: ENDED 暂停流程 {PAUSE_ENDED_MAX_ROUNDS} 轮内未完成暂停（{tag}）")


def _vod_form_probe(rnd, tag, pause_playback=False):
    """H6（reviewer-5 修复）：VOD/直播形态判别（菜单探针）。复用
    _open_menu_and_dump 多轮时序（DOWN→保活(截图+dump)→菜单容器 rid 命中即停，
    ≤attempts 轮；菜单 3s 自动隐藏，保活键保证捕获期间恒可见），
    确认 _menu_visible 后才做形态判别；形态标记只从菜单项容器 rid 取值
    （applyMenuVisibilityForContent:7618 源码口径），禁止整页文案匹配——
    反例：菜单未唤出但标题/简介含「倍速」或「直播广场」会假命中形态。
    VOD 形态（rid 口径）→ content_type_vod_form PASS；直播形态 → UNVERIFIED
    （本步 VOD 断言语境不成立，不得拿直播页当 VOD 测）；菜单未唤出/形态 rid
    冲突或缺失/dump 不可用 → UNVERIFIED。收尾 BACK 关闭菜单（菜单态
    BACK=hideMenu，不退播放器）；菜单未成功唤出时该 BACK 可能落在播放器主体
    （退出播放器）——后续清理链路（双 BACK+ensure_home）幂等，不受影响。"""
    if pause_playback:
        _pause_playback_for_menu_capture(rnd, f"{tag}-vod-probe")
    ok, root, p, used = _open_menu_and_dump(rnd, f"{tag}-menu-probe")
    aid = "content_type_vod_form"
    rnd.key("BACK", settle=0.5)
    if not ok or root is None:
        rnd.unverified(aid, "菜单探针 dump 通道不可用——VOD/直播形态未判别")
        return
    if not _menu_visible(root):
        rnd.unverified(aid,
                       f"唤出 {used} 轮后仍无菜单容器/菜单项 rid（菜单未唤出或超时）——"
                       f"形态未判别（dump 已留档；{p}）")
        return
    vod_hit, live_hit = _menu_form_hits(root)
    if vod_hit and not live_hit:
        rnd.record(aid, "PASS",
                   f"VOD 形态菜单确认（rid 口径）：{'/'.join(vod_hit)} 可见且无直播形态项"
                   f"（唤出轮次 {used}；{p}）")
    elif live_hit and not vod_hit:
        rnd.unverified(aid,
                       f"直播形态菜单命中（rid 口径：{'/'.join(live_hit)}）——本步 VOD 断言"
                       f"语境不成立，不得拿直播页当 VOD 测（dump 已留档）")
    else:
        rnd.unverified(aid,
                       f"菜单可见但形态 rid 冲突/缺失（vod={'/'.join(vod_hit) or '无'}；"
                       f"live={'/'.join(live_hit) or '无'}）——形态未判别（{p}）")


def _enter_player_menu(rnd, tag_prefix):
    """13/14 共用：冷启动 → CENTER 进播放器 → 轮询 fg 确认 PlayerActivity（≤10s）
    → P0 封面预览页适配（_dismiss_preview_if_needed：预览态点播放/OK 起播；
    直进播放器不发多余键）→ 等起播。菜单唤出移至 _open_menu_and_dump（H3：
    保活期捕获，菜单 3s 自动隐藏，保活键保证捕获期间恒可见）。
    → (ok, why)：True=到达 PlayerActivity 且已确认起播；False=未达/预览起播失败
    （调用方记 UNVERIFIED 中止，dump/截图已留档）。"""
    rnd.cold_home()
    time.sleep(HOME_DATA_WAIT)
    rnd.key("DPAD_CENTER")
    if not _wait_player_fg(rnd, timeout_s=10):
        rnd.dump(f"{tag_prefix}-not-player")
        rnd.shot(f"{tag_prefix}-not-player")
        rnd.slog(f"首卡 CENTER 未达 PlayerActivity: fg={rnd.fg_activity() or '<未知>'}")
        return False, "首页首卡 CENTER 后 10s 轮询未达 PlayerActivity"
    pv_status, pv_detail = _dismiss_preview_if_needed(rnd, tag_prefix)
    if pv_status not in PREVIEW_OK_STATES:
        rnd.dump(f"{tag_prefix}-preview-fail")
        rnd.shot(f"{tag_prefix}-preview-fail")
        why = (f"封面预览页未能确认起播（status={pv_status}: {pv_detail}）——"
               f"仍处预览页或未检测到播放界面")
        rnd.slog(why)
        return False, why
    rnd.slog(f"封面预览适配: status={pv_status}（{pv_detail}）")
    time.sleep(PLAYER_MENU_WAIT)
    if pv_status == "started":
        _pause_playback_for_menu_capture(rnd, tag_prefix)
    return True, ""


def step_13(rnd):
    rnd.begin(STEPS[13])
    ok_enter, why_enter = _enter_player_menu(rnd, "13")
    if not ok_enter:
        rnd.unverified("nav_player_menu",
                       f"{why_enter}——dump/截图已留档，菜单断言未执行")
        _no_new_crash(rnd, "13-player-menu")
        rnd.ensure_home("13")
        rnd.end()
        return
    # H3：保活期捕获（菜单 3s 自动隐藏，DPAD_UP 保活恒可见）——
    # 「DOWN→截图+dump→命中即停」循环
    ok, root, p, used = _open_menu_and_dump(rnd, "13-menu")
    _assert_activity(rnd, PKG + "/.PlayerActivity")
    if not ok or root is None:
        rnd.unverified("menu_items", "dump 通道不可用，控制条文案断言未执行")
        rnd.unverified("menu_vod_form", "dump 通道不可用，VOD/直播形态未判别")
    else:
        # reviewer-5(H6)：菜单/形态判据只锚定菜单容器 resource-id——废弃整页
        # 文案 `in joined` 匹配。反例：整页标题同时含「倍速」「直播广场」时
        # 旧代码文案命中绕过 live_hit and not vod_hit 分支，menu_items 借
        # 标题「倍速」假命中；标题含「倍速」而菜单未唤出时假 PASS。
        menu_visible = _menu_visible(root)
        tails = _rid_tails(root)
        vod_hit, live_hit = _menu_form_hits(root)
        if live_hit and not vod_hit:
            # H6：直播形态菜单（rid 口径）——本步前提为 VOD 语境，菜单形态差异
            # 属设计（applyMenuVisibilityForContent），断言语义不成立，不记假 FAIL
            rnd.unverified("menu_items",
                           f"直播形态菜单命中（rid 口径 {'/'.join(live_hit)}）——本步前提为 VOD 语境，"
                           f"菜单形态差异属设计，VOD 菜单断言语义不成立（dump 已留档）")
            rnd.unverified("menu_vod_form",
                           f"直播形态菜单命中（rid 口径 {'/'.join(live_hit)}）——不得拿直播页当 VOD 测"
                           f"（dump 已留档）")
        elif not menu_visible:
            rnd.unverified("menu_items",
                           f"唤出 {used} 轮后仍无菜单容器/菜单项 rid（菜单未唤出或超时）——"
                           f"控制条断言未判定（dump 已留档；{p}）")
            rnd.unverified("menu_vod_form",
                           f"菜单唤出未命中任何菜单 rid（可能未唤出/超时）——形态未判别（{p}）")
        else:
            # H3+R5(H6)：菜单项断言只认菜单容器节点——行2 播控
            # btn_menu_next/btn_menu_speed + 设置入口 btn_menu_settings 的 rid
            # 在场（VISIBLE）+ 清晰度 label tv_menu_quality_label 文本正则
            # （rid 锚定，源码确认）。「清晰度」字面永不出现（实际标签=
            # qualityLabelDesc「720P 高清」形态）
            need = [r for r in ("btn_menu_next", "btn_menu_speed", "btn_menu_settings")
                    if r not in tails]
            q_text = _quality_label_text(root)
            q_hit = bool(QUALITY_LABEL_RE.search(q_text)) if q_text else None
            ntext = visible_text_count(root)
            if not need and q_hit:
                rnd.record("menu_items", "PASS",
                           f"控制条菜单命中（rid 口径）: 下一集/倍速/设置可见+清晰度 label 正则"
                           f"（label='{q_text}'；"
                           f"唤出轮次 {used}；{p}）")
            elif not need and q_hit is None:
                rnd.unverified("menu_items",
                               f"菜单项 rid 命中但 tv_menu_quality_label 节点/标签缺失——"
                               f"清晰度子项不可核对（{p}）")
            elif ntext > 0:
                rnd.record("menu_items", "FAIL",
                           f"dump 有 {ntext} 个可见文本节点、菜单可见但 VOD 菜单项 rid 缺失: "
                           f"{need} 或清晰度 label 正则未命中（label='{q_text}'；通道有可见性，"
                           f"菜单项确实缺失；{p}）",
                           expected="btn_menu_next|btn_menu_speed|btn_menu_settings rid + "
                                    "清晰度label(\\d{2,4}P|4K|高清…)",
                           actual="missing_rids=" + "|".join(need) + f",quality_regex={q_hit}")
            else:
                rnd.unverified("menu_items",
                               f"播放期间 dump 0 可见文本节点——无法区分「菜单未唤出」与"
                               f"「通道失明」，不下 FAIL（{p}）")
            if vod_hit and not live_hit:
                rnd.record("menu_vod_form", "PASS",
                           f"VOD 形态菜单确认（rid 口径）：{'/'.join(vod_hit)} 可见，"
                           f"无直播形态项（唤出轮次 {used}；{p}）")
            else:
                rnd.unverified("menu_vod_form",
                               f"菜单可见但形态 rid 冲突/缺失（vod={'/'.join(vod_hit) or '无'}；"
                               f"live={'/'.join(live_hit) or '无'}）——形态未判别（{p}）")
    _no_new_crash(rnd, "13-player-menu")
    rnd.key("BACK"); rnd.key("BACK")
    rnd.ensure_home("13")
    rnd.end()


def step_14(rnd):
    rnd.begin(STEPS[14])
    ok_enter, why_enter = _enter_player_menu(rnd, "14")
    if not ok_enter:
        rnd.unverified("nav_player_menu",
                       f"{why_enter}——dump/截图已留档，面板断言未执行")
        _no_new_crash(rnd, "14-player-settings-panel")
        rnd.ensure_home("14")
        rnd.end()
        return
    ok, root, p, used = _open_menu_and_dump(rnd, "14-menu")
    _assert_activity(rnd, PKG + "/.PlayerActivity")
    if not ok or root is None:
        rnd.unverified("settings_panel", "菜单 dump 通道不可用")
        rnd.unverified("menu_vod_form", "菜单 dump 通道不可用，VOD/直播形态未判别")
    else:
        # reviewer-5(H6)：形态/设置入口判据只锚定菜单容器 resource-id——废弃
        # 整页文案 `in joined` 匹配（标题/简介含「倍速」「直播广场」「设置」
        # 不得构成形态/入口证据）
        vod_hit, live_hit = _menu_form_hits(root)
        # H6：VOD 形态判别（rid 口径，同一菜单 dump）
        if vod_hit and not live_hit:
            rnd.record("menu_vod_form", "PASS",
                       f"VOD 形态菜单确认（rid 口径）：{'/'.join(vod_hit)} 可见，"
                       f"无直播形态项（唤出轮次 {used}；{p}）")
        elif live_hit and not vod_hit:
            rnd.unverified("menu_vod_form",
                           f"直播形态菜单命中（rid 口径 {'/'.join(live_hit)}）——本步前提为 VOD 语境，"
                           f"不得拿直播页当 VOD 测（dump 已留档）")
        else:
            rnd.unverified("menu_vod_form",
                           f"菜单 dump 形态 rid 冲突/缺失（vod={'/'.join(vod_hit) or '无'}；"
                           f"live={'/'.join(live_hit) or '无'}）——形态未判别（{p}）")
        if live_hit and not vod_hit:
            rnd.unverified("settings_panel",
                           f"直播形态菜单命中（rid 口径 {'/'.join(live_hit)}）——本步前提为 VOD 语境，"
                           f"设置入口断言语义不成立（dump 已留档）")
        else:
            # reviewer-5(H6)：设置入口锚点 = btn_menu_settings 菜单容器 rid
            # （旧 find_anchor 整页文案「设置」可命中标题/其它节点）
            anchor = _node_by_rid(root, "btn_menu_settings")
            ab = parse_bounds(anchor.get("bounds")) if anchor is not None else None
            if ab is None:
                rnd.unverified("settings_panel",
                               "dump 未找到 btn_menu_settings 菜单项（或无 bounds），"
                               "引导 tap 未执行（dump 已留档）")
            else:
                cx, cy = center_of(ab)
                rnd.slog(f"引导 tap 设置项（btn_menu_settings rid 锚点） ({cx},{cy})")
                rnd.tap(cx, cy)
                time.sleep(2)
                shot2 = rnd.shot("14-player-settings-panel")
                if shot2 is not None:
                    rnd.cur.screenshot = shot2
                ok2, root2, p2 = rnd.dump("14-panel")
                if not ok2 or root2 is None:
                    rnd.unverified("settings_panel", "面板 dump 通道不可用")
                else:
                    # 面板行为程序化构建节点、无 resource-id（PlayerSettingsPanel
                    # .rebuildRows），行文案是面板内容的唯一口径；但「dump 仍为
                    # 菜单形态」的判别改用菜单容器 rid（reviewer-5 H6：旧
                    # `"设置" in joined2` 整页文案可被标题污染）
                    joined2 = "\n".join(
                        lbl for lbl in (node_label(n) for n in iter_nodes(root2)) if lbl)
                    labels2 = {node_label(n) for n in iter_nodes(root2) if node_label(n)}
                    miss = [t for t in SETTINGS_PANEL_OFFICIAL_ROWS
                            if t not in labels2]
                    extra = [t for t in SETTINGS_PANEL_REMOVED_ROWS
                             if t in labels2]
                    if not miss and not extra:
                        rnd.record("settings_panel", "PASS",
                                   f"设置面板官方 5 行全命中（菜单唤出轮次 {used}；面板行文案源码口径 "
                                   f"PlayerSettingsPanel.rebuildRows: "
                                   f"{'/'.join(SETTINGS_PANEL_OFFICIAL_ROWS)}，"
                                   f"无已移除行；{p2}）")
                    elif _menu_visible(root2) and "播放方式" not in labels2:
                        # 面板未打开：dump 仍为菜单形态（菜单容器 rid 在场、面板行
                        # 缺席）——tap 可能未生效，不记面板内容 FAIL（区分「面板开
                        # 了但缺行」）
                        rnd.unverified("settings_panel",
                                       f"tap 设置后 dump 仍为菜单形态（菜单容器 rid 在场、"
                                       f"面板行缺席）——tap 可能未生效（dump 已留档；{p2}）")
                    else:
                        detail = []
                        if miss:
                            detail.append(f"面板行缺失: {miss}")
                        if extra:
                            detail.append(f"不应出现的多余行: {extra}")
                        actual = "missing=" + "|".join(miss)
                        if extra:
                            actual += "; extra=" + "|".join(extra)
                        rnd.record("settings_panel", "FAIL",
                                   f"{'；'.join(detail)}（{p2}）",
                                   expected="|".join(SETTINGS_PANEL_OFFICIAL_ROWS),
                                   actual=actual)
    _no_new_crash(rnd, "14-player-settings-panel")
    rnd.key("BACK"); rnd.key("BACK"); rnd.key("BACK")
    rnd.ensure_home("14")
    rnd.end()


def _enter_mine(rnd, tag_prefix):
    """15/16 共用：气泡「个人中心」→ MineActivity。⚠️ 仅锚点 tap，禁 OK/CENTER。
    → (ok, reason)。"""
    ok, root, _ = rnd.dump(f"{tag_prefix}-home")
    if not ok or root is None:
        return False, "home dump 通道不可用"
    w, h, scale = rnd.geometry
    band = (0, int(BUBBLE_BAND[1] * scale))
    hit = find_anchor(iter_nodes(root), "个人中心", rid_suffix="bubble_server", band=band)
    if hit is None:
        # H2(c)：dump 恰为退出弹窗 → 显式标注弹窗污染，不误读为气泡缺失
        present, _cb = detect_exit_dialog(root)
        if present:
            return False, ("home dump 为退出弹窗（exit_cancel/exit_confirm 在场）"
                           "——判弹窗污染，非顶栏气泡缺失")
        return False, "home dump 无顶栏「个人中心」气泡锚点（dump 已留档）"
    cx, cy = center_of(hit[0])
    rnd.tap(cx, cy)
    if not _wait_fg(rnd, PKG + "/.MineActivity", timeout_s=5.0):
        return False, (f"气泡 tap 后 5s 内未达 MineActivity: "
                       f"fg={rnd.fg_activity() or '<未知>'}")
    return True, ""


def _find_about_setting(root):
    """setting_rv 网格内关于项（文案口径）：rid 末段 setting_title 且文案精确
    为「关于」（MinePageLogic.fallbackTitle(4)）或「关于我们」。⚠️ 服务端 title
    优先（bindSettingsFromServer），服务端其它标题时本函数返回 None ≠ 关于项
    缺失——调用方须降 UNVERIFIED，绝不据文案缺失判 FAIL。→ (bounds, node) 或 None。"""
    if root is None:
        return None
    for n in iter_nodes(root):
        if not (n.get("resource-id") or "").endswith("/setting_title"):
            continue
        if node_label(n) not in ("关于", "关于我们"):
            continue
        b = parse_bounds(n.get("bounds"))
        if b:
            return b, n
    return None


def _has_setting_title(root):
    """dump 是否含任何 setting_title 节点（网格已布局的判据）。"""
    return root is not None and any(
        (n.get("resource-id") or "").endswith("/setting_title")
        for n in iter_nodes(root))


def _about_root_bounds(root, title_bounds):
    """关于项可点击父容器 setting_item_root 的 bounds（优先 clickable 且
    含文案中心者）；无父容器 → 回退文案 bounds。⚠️ 文案节点本身
    clickable=false，tap 应打父容器中心（真机 round-012 文案中心与父容器
    中心不同坐标，父容器口径更稳）。"""
    if root is None or not title_bounds:
        return title_bounds
    cx, cy = center_of(title_bounds)
    for n in iter_nodes(root):
        if not (n.get("resource-id") or "").endswith("/setting_item_root"):
            continue
        b = parse_bounds(n.get("bounds"))
        if b and b[0] <= cx <= b[2] and b[1] <= cy <= b[3]:
            if n.get("clickable") == "true":
                return b
    for n in iter_nodes(root):
        if not (n.get("resource-id") or "").endswith("/setting_item_root"):
            continue
        b = parse_bounds(n.get("bounds"))
        if b and b[0] <= cx <= b[2] and b[1] <= cy <= b[3]:
            return b
    return title_bounds


def _about_inset_point(tb):
    """setting_item_root 内缩点（left+18, top+16）：避开标题子 TextView 中心
    （子视图可能吞点击，app 侧另修）；容器过窄时钳制到中心以内、永不越出 bounds。"""
    if not tb:
        return 0, 0
    return min(tb[0] + 18, center_of(tb)[0]), min(tb[1] + 16, center_of(tb)[1])


def _about_root_focused(root, title_bounds, root_bounds=None):
    """第三级 DPAD_CENTER 前的焦点门控：复 dump 中 focused="true" 节点必须
    确为关于项父容器 setting_item_root 且 bounds 与 _about_root_bounds 定位
    的 about root 完全一致。焦点在 switch_account / container_favorite_v2 /
    history 项等其它节点、无 focused 节点、或无父容器（root_bounds 回退为
    文案 bounds）时一律 False——调用方不发 CENTER，降 about_unverified，
    绝不凭 fg==MineActivity 就激活可能落错的聚焦项。"""
    if root is None or not title_bounds:
        return False
    tb = root_bounds if root_bounds is not None else _about_root_bounds(root, title_bounds)
    if not tb:
        return False
    for n in iter_nodes(root):
        if n.get("focused") != "true":
            continue
        if parse_bounds(n.get("bounds")) != tb:
            continue
        if (n.get("resource-id") or "").endswith("/setting_item_root"):
            return True
    return False


def _enter_about(rnd, tag_prefix):
    """15/16 共用：首页 → MineActivity → setting_rv「关于/关于我们」项 →
    AboutActivity。⚠️ 仅当命中节点 bounds 完全屏内才 tap（tap() 无钳制，
    屏外已布局节点 tap 被忽略）；屏外按 about root bounds 方向滚动——
    top<0（在屏上方）DPAD_UP×6、在屏下方 DPAD_DOWN×6 后复 dump，未命中
    （无 bounds 证据）沿用 DPAD_DOWN×6 探查，至多 3 轮（滚动至多 2 次）。
    → (ok, reason, stage)；stage ∈ mine/about/about_unverified/activity/ok：
    mine=气泡/MineActivity 未达；about=滚动后 dump 成功且网格无任何
    setting_title 节点（FAIL 口径）；about_unverified=dump 不可用 / 关于项
    始终屏外 / 有 setting_title 但无「关于」文案（服务端 title 未知，不假 FAIL）
    / 第三级复 dump focused 节点非关于 setting_item_root（不发 DPAD_CENTER）；
    activity=已 tap 屏内项（中心→inset→焦点已验证后 DPAD_CENTER 三级）但
    未达 AboutActivity。"""
    ok, why = _enter_mine(rnd, tag_prefix)
    if not ok:
        return False, why, "mine"
    w, h = rnd.geometry[:2] if rnd.geometry else (1280, 720)
    last_ok, last_root = False, None
    for attempt in range(3):
        ok2, root2, _ = rnd.dump(f"{tag_prefix}-mine"
                                 if attempt == 0 else f"{tag_prefix}-mine-scrolled-{attempt}")
        last_ok, last_root = ok2, root2
        hit = _find_about_setting(root2) if ok2 and root2 is not None else None
        if hit is not None and _bounds_on_screen(hit[0], w, h):
            # tap 父容器 setting_item_root（文案节点本身不可点击），三级策略：
            # ① 中心 tap；② inset 点 tap（left+18/top+16，避开标题子视图中心
            #    吞点击）；③ DPAD_CENTER——仅仍在 MineActivity 且复 dump 校验
            #    focused="true" 节点确为关于 setting_item_root 时才发（前两级
            #    tap 未达说明焦点未必在关于 root，可能落在 switch_account /
            #    container_favorite_v2/history 项，盲发 CENTER 会误激活）；
            #    焦点未验证 → 不发 CENTER，降 about_unverified（step 记
            #    UNVERIFIED，不判 FAIL）。每级未达 → 复 dump 重定位再试下一级；
            #    三级均未达 → activity（step 调用方记 UNVERIFIED）。
            for _try in range(3):
                tb = _about_root_bounds(root2, hit[0])
                if _try == 2:
                    if not act_matches(rnd.fg_activity(), PKG + "/.MineActivity"):
                        return False, ("关于项两次 tap 未达 AboutActivity，且前台已非 "
                                        f"MineActivity（fg={rnd.fg_activity() or '<未知>'}）"
                                        "——不发 DPAD_CENTER"), "activity"
                    # 焦点门控：另复 dump 一次（mine-focus），不复用 inset tap
                    # 后的 retry2 dump——焦点须在发 CENTER 前的最新状态核验。
                    time.sleep(1)
                    ok_f, root_f, _ = rnd.dump(f"{tag_prefix}-mine-focus")
                    if not ok_f or root_f is None:
                        return False, ("关于项两次 tap 未达且仍在 MineActivity，但焦点 "
                                       f"复 dump（{tag_prefix}-mine-focus）不可用"
                                       "——不发 DPAD_CENTER"), "about_unverified"
                    hit_f = (_find_about_setting(root_f)
                             if root_f is not None else None)
                    if hit_f is None or not _bounds_on_screen(hit_f[0], w, h):
                        return False, ("关于项两次 tap 未达且仍在 MineActivity，但焦点 "
                                       "复 dump 无屏内关于项——不发 DPAD_CENTER"), "about_unverified"
                    tb_f = _about_root_bounds(root_f, hit_f[0])
                    if not _about_root_focused(root_f, hit_f[0], tb_f):
                        return False, ("关于项两次 tap 未达且仍在 MineActivity，但焦点复 "
                                       f"dump 的 focused 节点非关于 setting_item_root"
                                       f"（about root bounds={tb_f}）——不发 DPAD_CENTER"), "about_unverified"
                    rnd.slog(f"{tag_prefix}-mine: 前两次 tap 未达且仍在 MineActivity，"
                             f"焦点复 dump 已校验 focused=关于 setting_item_root"
                             f"（bounds={tb_f}），DPAD_CENTER 兜底（尝试 3/3）")
                    rnd.key("DPAD_CENTER")
                    if _wait_fg(rnd, PKG + "/.AboutActivity", timeout_s=5.0):
                        return True, "", "ok"
                    break
                px, py = center_of(tb) if _try == 0 else _about_inset_point(tb)
                rnd.slog(f"{tag_prefix}-mine: tap 关于父容器"
                         f"{'中心' if _try == 0 else 'inset 点'} ({px},{py}) "
                         f"bounds={tb}（文案 bounds={hit[0]}，尝试 {_try + 1}/3）")
                rnd.tap(px, py)
                if _wait_fg(rnd, PKG + "/.AboutActivity", timeout_s=5.0):
                    return True, "", "ok"
                if _try < 2:
                    time.sleep(1)
                    ok_r, root_r, _ = rnd.dump(
                        f"{tag_prefix}-mine-retry" if _try == 0
                        else f"{tag_prefix}-mine-retry2")
                    hit_r = (_find_about_setting(root_r)
                             if ok_r and root_r is not None else None)
                    if hit_r is None or not _bounds_on_screen(hit_r[0], w, h):
                        return False, (f"第 {_try + 1} 次激活关于项后 5s 内未达 AboutActivity，且复 dump 无屏内关于项"
                                       f"（fg={rnd.fg_activity() or '<未知>'}）"), "activity"
                    root2, hit = root_r, hit_r
            return False, ("三次关于项激活（中心 tap / inset tap / DPAD_CENTER）均未达 "
                           f"AboutActivity: fg={rnd.fg_activity() or '<未知>'}"), "activity"
        # 屏外/未命中滚动（有界：attempt 至多 3 轮 → 滚动至多 2 次×6 发）：
        # 方向按 about root bounds——top<0（在屏上方）DPAD_UP 把内容下推入
        # 屏；在屏下方（top>=0 但未完全屏内）DPAD_DOWN；无命中无 bounds
        # 证据时沿用 DPAD_DOWN 探查网格。只 DOWN 会让上方项越滚越远。
        if attempt < 2:
            if hit is not None:
                rb = _about_root_bounds(root2, hit[0])
                scroll_key = "DPAD_UP" if rb and rb[1] < 0 else "DPAD_DOWN"
                rnd.slog(f"{tag_prefix}-mine: 关于项 bounds={hit[0]} "
                         f"root bounds={rb} 屏外（{w}x{h}），不 tap 屏外坐标，"
                         f"先 {scroll_key}×6 复 dump")
            else:
                scroll_key = "DPAD_DOWN"
                rnd.slog(f"{tag_prefix}-mine: 本轮未命中关于项，"
                         "先 DPAD_DOWN×6 复 dump 探查")
            for _ in range(6):
                rnd.key(scroll_key, settle=0.35)
            time.sleep(1)
    if not last_ok or last_root is None:
        return False, (f"{tag_prefix}-mine(-scrolled) dump 通道不可用"
                       "（滚动复 dump 仍不可用）"), "about_unverified"
    if _find_about_setting(last_root) is not None:
        return False, ("关于项在 dump 中但滚动后 bounds 仍屏外，"
                       "无法以屏内坐标 tap（dump 已留档）"), "about_unverified"
    if not _has_setting_title(last_root):
        return False, ("MineActivity setting_rv 网格无任何 setting_title 节点"
                       "（fallback 码表恒含 code=4，网格未布局属实缺失，dump 已留档）"), "about"
    return False, ("setting_title 节点存在但无「关于」/「关于我们」文案——"
                   "服务端 title 优先（bindSettingsFromServer），标题未知时"
                   "不判缺失（dump 已留档）"), "about_unverified"


def _about_anchors(rnd, root):
    """About 页锚点（page_about.xml 源码口径）：about_title「关于我们」+
    about_body 正文 + btn_about_agreement「用户协议」+ about_version 版本行。
    → 缺失列表（空=全命中）。root=None → 全部缺失（调用方按 dump 不可用分流）。"""
    if root is None:
        return ["about_title", "about_body", "btn_about_agreement", "about_version"]
    missing = []
    if find_anchor(iter_nodes(root), "关于我们", rid_suffix="about_title") is None:
        missing.append("about_title")
    if not _has_rid(root, "about_body"):
        missing.append("about_body")
    if find_anchor(iter_nodes(root), "用户协议",
                   rid_suffix="btn_about_agreement") is None:
        missing.append("btn_about_agreement")
    if not _has_rid(root, "about_version"):
        missing.append("about_version")
    return missing


def step_15(rnd):
    rnd.begin(STEPS[15])
    if rnd.ensure_home("15") == "residue":
        rnd.unverified("exit_dialog_residue",
                       "取消重试（≤2 轮）后退出弹窗仍在——中止该步：不发导航按键，"
                       "避免把弹窗误判为页面异常（弹窗 dump 已留档）")
        _no_new_crash(rnd, "15-about-page")
        rnd.end()
        return
    time.sleep(2)
    ok, reason, stage = _enter_about(rnd, "15")
    if not ok:
        if stage == "about":
            # 仅「dump 成功且网格无任何 setting_title 节点」才 FAIL（fallback
            # 码表恒含 code=4，网格未布局属实缺失）；dump 不可用/服务端标题
            # 未知/关于项始终屏外 → about_unverified → UNVERIFIED，不假 FAIL。
            rnd.record("nav_about_entry", "FAIL", reason,
                       expected="setting_rv 网格含 setting_title 节点（fallback 恒含 code=4）",
                       actual="missing")
        else:
            rnd.unverified("nav_about_entry", reason)
        _no_new_crash(rnd, "15-about-page")
        rnd.end()
        return
    _shot_assert(rnd, "15-about-page")
    _assert_activity(rnd, PKG + "/.AboutActivity")
    _no_new_crash(rnd, "15-about-page")
    ok_d, root_d, _ = rnd.dump("15-about")
    if not ok_d or root_d is None:
        rnd.unverified("about_anchors", "15-about dump 通道不可用，About 页锚点未执行")
    else:
        missing = _about_anchors(rnd, root_d)
        if not missing:
            rnd.record("about_anchors", "PASS",
                       "About 页锚点全命中：about_title「关于我们」/about_body/"
                       "btn_about_agreement「用户协议」/about_version")
        else:
            rnd.record("about_anchors", "FAIL",
                       f"About 页锚点缺失：{missing}（dump 已留档）",
                       expected="about_title+about_body+btn_about_agreement+about_version",
                       actual="missing=" + "|".join(missing))
    # BACK（AboutActivity 无 onBackPressed 覆写 → finish）回 MineActivity；
    # 再 BACK 回 MainActivity：第二段只记日志/软断言，不硬判失败（收尾由
    # 下一步 ensure_home 兜底归位）。
    rnd.key("BACK")
    _wait_fg(rnd, PKG + "/.MineActivity", timeout_s=3.0)
    _assert_activity(rnd, PKG + "/.MineActivity", label="BACK 回 MineActivity")
    rnd.key("BACK")
    if _wait_fg(rnd, PKG + "/.MainActivity", timeout_s=3.0):
        rnd.slog("15 收尾：第二 BACK 已回 MainActivity")
    else:
        rnd.slog(f"15 收尾：第二 BACK 后未达 MainActivity（fg={rnd.fg_activity() or '<未知>'}），"
                 "交下一步 ensure_home 归位，不硬判失败")
    rnd.end()


def _legal_anchors(rnd, root):
    """LegalTextActivity 锚点（page_legal.xml 源码口径）：legal_title「用户协议」
    （EXTRA_TITLE 经 LegalTextActivity.open 传入）+ legal_scroll + legal_body。
    → 缺失列表（空=全命中）；root=None → 全部缺失。"""
    if root is None:
        return ["legal_title", "legal_scroll", "legal_body"]
    missing = []
    if find_anchor(iter_nodes(root), "用户协议", rid_suffix="legal_title") is None:
        missing.append("legal_title")
    if not _has_rid(root, "legal_scroll"):
        missing.append("legal_scroll")
    if not _has_rid(root, "legal_body"):
        missing.append("legal_body")
    return missing


def step_16(rnd):
    rnd.begin(STEPS[16])
    if rnd.ensure_home("16") == "residue":
        rnd.unverified("exit_dialog_residue",
                       "取消重试（≤2 轮）后退出弹窗仍在——中止该步：不发导航按键，"
                       "避免把弹窗误判为页面异常（弹窗 dump 已留档）")
        _no_new_crash(rnd, "16-legal-agreement")
        rnd.end()
        return
    time.sleep(2)
    ok, reason, stage = _enter_about(rnd, "16")
    if not ok:
        if stage == "about":
            # 同 step15：仅 dump 成功且网格无 setting_title 节点才 FAIL；
            # about_unverified（dump 不可用/服务端标题未知/始终屏外）→ UNVERIFIED。
            rnd.record("nav_about_entry", "FAIL", reason,
                       expected="setting_rv 网格含 setting_title 节点（fallback 恒含 code=4）",
                       actual="missing")
        else:
            rnd.unverified("nav_about_entry", reason)
        _no_new_crash(rnd, "16-legal-agreement")
        rnd.end()
        return
    _assert_activity(rnd, PKG + "/.AboutActivity", label="经 MineActivity 进入关于页")
    ok_a, root_a, _ = rnd.dump("16-about")
    hit = (find_anchor(iter_nodes(root_a), "用户协议",
                       rid_suffix="btn_about_agreement")
           if ok_a and root_a is not None else None)
    if hit is None:
        # 静态布局钮（page_about.xml 恒在）：缺失属实 FAIL；dump 不可用则
        # UNVERIFIED（证据不可得，不伪造导航）。
        if not ok_a or root_a is None:
            rnd.unverified("nav_agreement_entry", "16-about dump 通道不可用，「用户协议」钮未执行")
        else:
            rnd.record("nav_agreement_entry", "FAIL",
                       "About 页 dump 无 btn_about_agreement「用户协议」钮（dump 已留档）",
                       expected="btn_about_agreement=用户协议", actual="missing")
        _no_new_crash(rnd, "16-legal-agreement")
        rnd.end()
        return
    cx, cy = center_of(hit[0])
    rnd.tap(cx, cy)
    if not _wait_fg(rnd, PKG + "/.LegalTextActivity", timeout_s=5.0):
        rnd.unverified("nav_agreement_entry",
                       f"tap「用户协议」后 5s 内未达 LegalTextActivity: "
                       f"fg={rnd.fg_activity() or '<未知>'}")
        _no_new_crash(rnd, "16-legal-agreement")
        rnd.end()
        return
    _shot_assert(rnd, "16-legal-agreement")
    _assert_activity(rnd, PKG + "/.LegalTextActivity")
    _no_new_crash(rnd, "16-legal-agreement")
    ok_d, root_d, _ = rnd.dump("16-legal")
    if not ok_d or root_d is None:
        rnd.unverified("legal_anchors", "16-legal dump 通道不可用，协议页锚点未执行")
    else:
        missing = _legal_anchors(rnd, root_d)
        if not missing:
            rnd.record("legal_anchors", "PASS",
                       "协议页锚点全命中：legal_title「用户协议」/legal_scroll/legal_body")
        else:
            rnd.record("legal_anchors", "FAIL",
                       f"协议页锚点缺失：{missing}（dump 已留档）",
                       expected="legal_title+legal_scroll+legal_body",
                       actual="missing=" + "|".join(missing))
    # BACK → 回 AboutActivity（默认 finish）；再 BACK → MineActivity：记录
    # 即可（不硬判失败，下一步 ensure_home 兜底归位）。
    rnd.key("BACK")
    if _wait_fg(rnd, PKG + "/.AboutActivity", timeout_s=3.0):
        rnd.slog("16 收尾：BACK 已回 AboutActivity")
    else:
        rnd.slog(f"16 收尾：BACK 后未达 AboutActivity（fg={rnd.fg_activity() or '<未知>'}），"
                 "交下一步 ensure_home 归位，不硬判失败")
    rnd.key("BACK")
    rnd.end()


def _login_panel_assert(rnd, tag, visible_tails, hidden_tails, aid, label, root=None):
    """登录三模式面板判据（activity_login.xml 源码口径）：uiautomator 仅排除
    GONE 子树（INVISIBLE 仍在 dump）——本判据依赖三面板切换为 GONE/VISIBLE
    语义：visible rid 在场 ⇔ 面板非 GONE、hidden rid 缺席 ⇔ 对应面板 GONE。
    dump 不可用 → UNVERIFIED；visible 缺失或 hidden 残留 → FAIL。
    root 给定时复用调用方已采集的 dump（不重复采样）。"""
    if root is None:
        ok, root, _ = rnd.dump(tag)
        if not ok or root is None:
            rnd.unverified(aid, f"{label}：{tag} dump 通道不可用，面板断言未执行")
            return
    missing = [t for t in visible_tails if not _has_rid(root, t)]
    extra = [t for t in hidden_tails if _has_rid(root, t)]
    if not missing and not extra:
        rnd.record(aid, "PASS",
                   f"{label}：可见 {visible_tails} 全在、隐藏 {hidden_tails} 均缺席")
    else:
        detail = []
        if missing:
            detail.append(f"应可见缺失：{missing}")
        if extra:
            detail.append(f"应隐藏残留：{extra}")
        rnd.record(aid, "FAIL", f"{label} 面板状态异常：{'；'.join(detail)}（dump 已留档）",
                   expected=f"visible={visible_tails} hidden={hidden_tails}",
                   actual=f"missing={missing} extra={extra}")


def step_18(rnd):
    rnd.begin(STEPS[18])
    if rnd.ensure_home("18") == "residue":
        rnd.unverified("exit_dialog_residue",
                       "取消重试（≤2 轮）后退出弹窗仍在——中止该步：不发导航按键，"
                       "避免把弹窗误判为页面异常（弹窗 dump 已留档）")
        _no_new_crash(rnd, "18-login-page-modes")
        rnd.end()
        return
    time.sleep(2)
    # 页面级测试直启（LoginActivity exported=true；不带 -S，绝不清登录数据）；
    # ⚠️ 全程只切模式看面板，绝不点任何登录/发送验证码/退出操作。
    rnd.slog("登录页页面测试直启（am start -W，不清数据）；只切模式，不登录")
    r = rnd.dev.shr(f"am start -W -n {PKG}/.LoginActivity", timeout=30)
    if not r.ok:
        rnd.unverified("nav_login_page",
                       f"am start LoginActivity 失败 rc={r.rc} timed_out={r.timed_out}")
        _no_new_crash(rnd, "18-login-page-modes")
        rnd.end()
        return
    if not _wait_fg(rnd, PKG + "/.LoginActivity", timeout_s=5.0):
        _assert_activity(rnd, PKG + "/.LoginActivity")
        _no_new_crash(rnd, "18-login-page-modes")
        rnd.end()
        return
    _shot_assert(rnd, "18-login-page-modes")
    _assert_activity(rnd, PKG + "/.LoginActivity")
    _no_new_crash(rnd, "18-login-page-modes")
    # 默认 QR 面板：三模式按钮文案恒在（左列表）+ panel_qr 可见、其余 GONE。
    # 模式切换由 OnFocusChangeListener hasFocus 触发（LoginActivity.bindModeFocus），
    # 故 DPAD_DOWN 落焦即切面板——只按 DOWN、不发 OK/CENTER。
    ok_q, root_q, _ = rnd.dump("18-login-qr")
    _deep_text(rnd, "扫码登录|手机号验证|账号密码登录",
               root=root_q if ok_q else None, label="login_modes")
    _login_panel_assert(rnd, "18-login-qr",
                        ("panel_qr", "iv_tv_qrcode"),
                        ("panel_sms", "panel_account", "et_sms_phone",
                         "et_account_username"),
                        "login_panel:qr", "默认 QR 面板", root=root_q if ok_q else None)
    rnd.key("DPAD_DOWN")   # btn_mode_qr → btn_mode_sms（焦点触发切 panel_sms）
    time.sleep(1)
    _login_panel_assert(rnd, "18-login-sms",
                        ("panel_sms", "et_sms_phone", "et_sms_code"),
                        ("panel_qr", "panel_account", "et_account_username"),
                        "login_panel:sms", "手机号验证面板")
    rnd.key("DPAD_DOWN")   # btn_mode_sms → btn_mode_account
    time.sleep(1)
    _login_panel_assert(rnd, "18-login-account",
                        ("panel_account", "et_account_username", "et_account_password"),
                        ("panel_qr", "panel_sms", "et_sms_phone"),
                        "login_panel:account", "账号密码面板")
    # BACK（无 onBackPressed 覆写 → finish）回 MainActivity
    rnd.key("BACK")
    _wait_fg(rnd, PKG + "/.MainActivity", timeout_s=3.0)
    _assert_activity(rnd, PKG + "/.MainActivity", label="BACK 回首页")
    rnd.end()


# 顶栏（tab 行 + 气泡行）持焦判据：dump 中 focused="true" 节点的 resource-id
# 后缀集合。对应本 App MainActivity.isFocusInTopChrome()（MainActivity.java:1822-1827：
# 仅 tabScroll / bubbleList 容器内持焦）与官方 MainFragment.f2()（标题栏持焦）。
# 集合只含这两个容器内、layout 根 focusable="true" 的可持焦根（已逐一核对）：
#   tabScroll/tabRow 内：tab_item（item_tab.xml:22-30 根 focusable；
#     MainActivity.buildTabs 逐 tab inflate 进 tabRow）、region_tab
#     （item_region_tab.xml:12-21 根 focusable；MainActivity:990 inflate 进 tabRow）
#   bubbleList 内：bubble（item_bubble.xml:7-17 根 focusable；
#     MainActivity.addBubble:467-474 inflate 进 bubbleList）、bubble_server
#     （item_bubble_server.xml:11-19 根 focusable）、bubble_marketing
#     （item_bubble_marketing.xml:9-20 根 focusable；addMarketingBubble:437-443
#     inflate 进 bubbleList）
# 明确排除：tab_title（item_tab.xml:36-45 子 TextView，无 focusable）与
# bubble_text（item_bubble*.xml 子 TextView）永不持 focused=true；
# follow_tab_root（item_follow_tab.xml:9-15）是 FollowPage 左竖内容 tab，
# inflate 进 tabCol 内容容器而非 tabScroll/bubbleList——持此焦点 App 返回
# GO_TOP（内容区语义），误列顶栏会假 FAIL。go2Top 落点：restoreTabFocus
# （MainActivity.java:1434-1453）只对 tabViews（tab_item 根）requestFocus，
# 不落气泡行。故 after-go2top 判据以此集合为准即可。
TOP_BAR_FOCUS_RIDS = frozenset((
    "tab_item", "region_tab", "bubble", "bubble_server", "bubble_marketing",
))


def focused_rid(root):
    """dump 中 focused="true" 节点的 resource-id 后缀；无 focused 节点 → None。"""
    if root is None:
        return None
    for n in root.iter("node"):
        if (n.get("focused") or "").lower() == "true":
            rid = n.get("resource-id") or ""
            if rid:
                return rid.rsplit("/", 1)[-1]
            # 首个 focused 节点 rid 为空：继续找下一个有 rid 的 focused 节点，
            # 绝不因空 rid 提前判 None（所有 focused 节点均无 rid 才返回 None）。
    return None


def is_top_bar_focus(root):
    """起始/回顶后焦点是否落在顶栏（tab 行或气泡行）。"""
    return focused_rid(root) in TOP_BAR_FOCUS_RIDS


def _verify_exit_dialog(rnd, base_shot):
    """弹窗段公共验证（顶栏直达路径与 go2Top 后第二 BACK 共用）：截图非黑 +
    前台仍 MainActivity + 与 base_shot 的 pixel_diff + 无新崩溃 + dump 弹窗判据。
    ⚠️ 绝不发送 OK/CENTER（确定=退出 App）；收尾用 BACK 关闭弹窗。"""
    _shot_assert(rnd, "17-exit-dialog")
    _assert_activity(rnd, PKG + "/.MainActivity", label="弹窗挂在 MainActivity")
    _pixel_diff(rnd, base_shot, rnd.cur.screenshot, DIFF_PAGE, "退出弹窗出现")
    _no_new_crash(rnd, "17-exit-dialog")
    ok, root, p = rnd.dump("17-dialog")
    if not ok or root is None:
        rnd.unverified("exit_dialog", "dump 通道不可用，弹窗断言未执行")
    else:
        present, cancel_b = detect_exit_dialog(root)
        texts_ok = _dump_text(rnd, root, "取消") and _dump_text(rnd, root, "确定")
        if present or texts_ok:
            rnd.record("exit_dialog", "PASS",
                       f"退出弹窗在场（双 id 判据={present}，取消/确定文案={texts_ok}；{p}）")
        else:
            rnd.record("exit_dialog", "FAIL",
                       "BACK 后 dump 未见退出弹窗（exit_cancel/exit_confirm id 与 取消/确定 文案均缺失）",
                       expected="exit_cancel+exit_confirm 或 取消|确定 文案", actual=str(p))
    rnd.key("BACK")   # 关闭弹窗（不发 OK/ENTER）
    return ok


def step_17(rnd):
    """官方两段 BACK 语义（MainActivity.decideBackAction / 官方 dispatchKeyEvent
    :cond_24 + onBackPressed）：
    - 内容区持焦 → 第 1 次 BACK 触发 go2Top（列表回顶 + 焦点收至顶栏 tab 行）
      并消费按键，不出退出弹窗；第 2 次 BACK 才出 ExitConfirmDialog。
    - 顶栏持焦 → 第 1 次 BACK 即出 ExitConfirmDialog。
    旧假设「冷启动后按一次 BACK 必出弹窗」已过时（round-008 FAIL 根因，
    见 docs/e2e/rounds/round-008/DIAGNOSIS-step17.md）。"""
    rnd.begin(STEPS[17])
    rnd.cold_home()
    time.sleep(HOME_WAIT + 1)
    before = rnd.shot("17-exit-dialog-before")
    # 起始前置：冷启动已 force-stop，弹窗随进程灭；仍 dump 复核，不假设干净。
    ok, root, p = rnd.dump("17-pre")
    if not ok or root is None:
        rnd.unverified("back_precondition", "17-pre dump 通道不可用，起始焦点/弹窗存在性不可判")
        rnd.unverified("back_go_top_official", "起始 dump 不可用，未执行 go2Top 断言")
        rnd.unverified("exit_dialog", "起始 dump 不可用，弹窗断言未执行")
        _no_new_crash(rnd, "17-exit-dialog")
        rnd.end()
        return
    present, _cb = detect_exit_dialog(root)
    if present:
        rnd.unverified("back_precondition",
                       "冷启动后起始 dump 已含退出弹窗（弹窗污染）——中止该步："
                       "不发 BACK 导航，避免把残留弹窗误判为页面异常（dump 已留档）")
        rnd.unverified("back_go_top_official",
                       "起始残留弹窗污染，未执行 go2Top 断言")
        rnd.unverified("exit_dialog",
                       "起始残留弹窗污染，弹窗断言未执行（不发 BACK）")
        _no_new_crash(rnd, "17-exit-dialog")
        rnd.end()
        return
    if is_top_bar_focus(root):
        rnd.record("back_precondition", "PASS",
                   f"起始焦点已在顶栏（{focused_rid(root)}），首 BACK 应直接出退出弹窗")
        rnd.key("BACK")   # 顶栏持焦 BACK → ExitConfirmDialog
        time.sleep(2)
        _verify_exit_dialog(rnd, before)
        rnd.end()
        return
    # 内容区持焦（含 row_card_root 等非顶栏 / 无 focused 节点）：第 1 次 BACK → go2Top。
    rnd.record("back_precondition", "PASS",
               f"起始焦点在内容区（{focused_rid(root) or '无 focused 节点'}），"
               "首 BACK 应 go2Top 并消费")
    rnd.key("BACK")
    time.sleep(2)
    ok2, root2, p2 = rnd.dump("17-after-go2top")
    if not ok2 or root2 is None:
        # dump 不可用：无法区分首 BACK 已弹窗 / go2Top 失败，绝不盲发第二 BACK
        # （若首 BACK 实际已弹窗，第二 BACK 会把它关掉造成假 FAIL）。
        # 成对 UNVERIFIED 中止，仅保留无新崩溃复核。
        rnd.unverified("back_go_top_official",
                       "17-after-go2top dump 通道不可用，go2Top 断言未执行")
        rnd.unverified("exit_dialog",
                       "17-after-go2top dump 不可用，弹窗断言未执行（未盲发第二 BACK）")
        _no_new_crash(rnd, "17-exit-dialog")
        rnd.end()
        return
    else:
        present2, _cb2 = detect_exit_dialog(root2)
        texts2 = _dump_text(rnd, root2, "取消") and _dump_text(rnd, root2, "确定")
        if present2 or texts2:
            rnd.record("back_go_top_official", "FAIL",
                       "第 1 次 BACK 后已出现退出弹窗（内容区 BACK 应 go2Top 消费，"
                       "不应直接弹窗）",
                       expected="无退出弹窗 + 焦点落顶栏",
                       actual=f"双 id 判据={present2}，取消/确定文案={texts2}（{p2}）")
        elif is_top_bar_focus(root2):
            rnd.record("back_go_top_official", "PASS",
                       f"第 1 次 BACK: 无退出弹窗 + 焦点落顶栏（{focused_rid(root2)}；{p2}）")
        else:
            rnd.record("back_go_top_official", "FAIL",
                       "第 1 次 BACK 后焦点未落顶栏（go2Top 未生效）",
                       expected="顶栏焦点（tab_item/bubble_server 等）",
                       actual=f"focused={focused_rid(root2) or '无'}（{p2}）")
    go2top_shot = rnd.shot("17-go2top")   # go2Top 后基准，供弹窗段 pixel_diff 对比
    rnd.key("BACK")   # 第 2 次 BACK（顶栏持焦）→ 退出弹窗；不发 OK/CENTER
    time.sleep(2)
    _verify_exit_dialog(rnd, go2top_shot)
    rnd.end()


# ------------------------------------------------------------------ step 19/20（Phase 2 页面）
# 网络诊断结果终态文案（strings_net_diagnosis.xml 源码口径）：check_result 初始
# 「正在检测网络状态...」；检测完成换成全正常 / 三类不可达之一。判据取显式
# 终态集合 + 宽松子串兜底（异常文案后续改字时「未连接/未联网/网络访问错误」
# 仍可命中），绝不把「正在检测中」当结果。
NETDIAG_TERMINAL_TEXTS = ("网络一切正常哦~", "TV设备未连接上路由器",
                          "路由器未联网", "网络访问错误")
NETDIAG_CHECKING_TEXT = "正在检测网络状态..."
# 默认 60s（env E2E_NETDIAG_WAIT 覆盖）：最坏耗时 NetDiagnosisLogic 两次 ping
# 各 20s 超时 + 网关 5s + Internet 延迟 1s ≈ 46s，20s 默认会把慢链路误判 FAIL。
NETDIAG_WAIT_S = float(os.environ.get("E2E_NETDIAG_WAIT", "60"))
NETDIAG_POLL_S = float(os.environ.get("E2E_NETDIAG_POLL", "1.0"))
# 帮助页 Tab 渲染有界轮询（env E2E_HELP_WAIT/E2E_HELP_POLL 覆盖）：静态标题
# help_title 不随加载/空态移除，Tab 仅 fetch 成功后渲染，单次 dump 会误判。
HELP_WAIT_S = float(os.environ.get("E2E_HELP_WAIT", "10"))
HELP_POLL_S = float(os.environ.get("E2E_HELP_POLL", "1.0"))
# type1 doc 异步填充（env E2E_HELP_DOC_WAIT/E2E_HELP_DOC_POLL 覆盖）：
# HelpFeedbackActivity.renderFeedback 先 selectFeedbackCategory(0) 后才
# fetchFeedbackDocs()，showFeedbackDoc 在 feedbackDocs==null 时显示占位
# help_feedback_doc_empty（strings_help.xml），真实文案靠异步回调填充。
# 占位文案在此逐字同步 app strings；轮询至 doc 非占位/非空才可判 PASS，
# 超时仍占位/空 → UNVERIFIED（绝不把占位当 PASS）；切换同口径轮询至变化。
HELP_DOC_WAIT_S = float(os.environ.get("E2E_HELP_DOC_WAIT", "10"))
HELP_DOC_POLL_S = float(os.environ.get("E2E_HELP_DOC_POLL", "1.0"))
HELP_DOC_EMPTY_TEXT = "暂无该分类的引导说明"
# Phase 2 setting_rv 入口（MinePageLogic.fallbackTitle 官方本地文案，code
# 5/11/7/15）：每项 (文案别名组, 目标 Activity, kind, code)。reviewer-45 官方
# 文案审计后 code7「权限信息」→「协议&隐私保护」、code15「项目指引」→
# 「扫码投屏」（code5/11 不变）；新旧文案均接受，兼容未改 fallback 的构建。
# tag 按 code 唯一化（19-code5/11/7/15）：两 WebView 项 kind 同为 webview，
# 若按 kind 拼 tag 其 dump/截图会互相覆盖。
PHASE2_ENTRIES = (
    (("网络诊断",), PKG + "/.NetDiagnosisActivity", "netdiag", 5),
    (("帮助与反馈",), PKG + "/.HelpFeedbackActivity", "help", 11),
    (("协议&隐私保护", "权限信息"), PKG + "/.ScrollableWebViewActivity", "webview", 7),
    (("扫码投屏", "项目指引"), PKG + "/.WebViewActivity", "webview", 15),
)


def _find_setting_by_text(root, labels):
    """setting_rv 网格内文案精确等于 labels 任一者的 setting_title 节点
    （同 _find_about_setting 口径：服务端 title 优先，文案未知 ≠ 缺失）。
    → (bounds, node) 或 None。"""
    if isinstance(labels, str):
        labels = (labels,)
    if root is None:
        return None
    for n in iter_nodes(root):
        if not (n.get("resource-id") or "").endswith("/setting_title"):
            continue
        if node_label(n) not in labels:
            continue
        b = parse_bounds(n.get("bounds"))
        if b:
            return b, n
    return None


def _open_phase2_entry(rnd, tag_prefix, label, expect_act):
    """MineActivity 内定位 setting_rv「label」项并 tap（同 _enter_about 滚动
    判据：仅父容器 setting_item_root bounds 完全屏内才 tap；屏外按 root
    bounds 方向 DPAD_UP/DOWN×6 复 dump；至多 3 轮/滚动 2 次）。
    屏内命中后两级 tap（中心 → inset 点，级间复 dump 重定位，同 _enter_about
    前两级；禁无门控 DPAD_CENTER 盲激活）。
    → (ok, stage)：stage ∈ ok / grid_empty（dump 成功但无任何 setting_title，
    网格未布局 → FAIL 口径）/ tap_missed（tap 已发生、两级均未达目标
    Activity → 调用方记 FAIL）/ unverified（dump 不可用 / 有 setting_title 但
    无该文案（服务端 title 未知）/ 始终屏外 → 调用方记 UNVERIFIED）。"""
    disp = label[0] if isinstance(label, (tuple, list)) else label
    w, h = rnd.geometry[:2] if rnd.geometry else (1280, 720)
    last_ok, last_root = False, None
    for attempt in range(3):
        ok, root, _ = rnd.dump(f"{tag_prefix}-mine"
                               if attempt == 0 else f"{tag_prefix}-mine-scrolled-{attempt}")
        last_ok, last_root = ok, root
        hit = _find_setting_by_text(root, label) if ok and root is not None else None
        if hit is not None and _bounds_on_screen(hit[0], w, h):
            for _try in range(2):
                tb = _about_root_bounds(root, hit[0])
                if not _bounds_on_screen(tb, w, h):
                    tb = hit[0]
                px, py = center_of(tb) if _try == 0 else _about_inset_point(tb)
                rnd.slog(f"{tag_prefix}-mine: tap 「{disp}」父容器"
                         f"{'中心' if _try == 0 else 'inset 点'} ({px},{py}) bounds={tb}（尝试 {_try + 1}/2）")
                rnd.tap(px, py)
                if _wait_fg(rnd, expect_act, timeout_s=5.0):
                    return True, "", "ok"
                if _try == 0:
                    time.sleep(1)
                    ok_r, root_r, _ = rnd.dump(f"{tag_prefix}-mine-retry")
                    hit_r = (_find_setting_by_text(root_r, label)
                             if ok_r and root_r is not None else None)
                    if hit_r is None or not _bounds_on_screen(hit_r[0], w, h):
                        break  # tap 已发生但复 dump 无屏内项 → tap_missed
                    root, hit = root_r, hit_r
            return False, ("两次 tap（中心/inset 点）后 5s 内未达目标 Activity: "
                           f"fg={rnd.fg_activity() or '<未知>'}（期望 {expect_act}）"), "tap_missed"
        if attempt < 2:
            if hit is not None:
                rb = _about_root_bounds(root, hit[0])
                scroll_key = "DPAD_UP" if rb and rb[1] < 0 else "DPAD_DOWN"
            else:
                scroll_key = "DPAD_DOWN"
            rnd.slog(f"{tag_prefix}-mine: 「{disp}」未命中/屏外，先 {scroll_key}×6 复 dump")
            for _ in range(6):
                rnd.key(scroll_key, settle=0.35)
            time.sleep(1)
    if not last_ok or last_root is None:
        return False, f"{tag_prefix}-mine dump 通道不可用（滚动复 dump 仍不可用）", "unverified"
    if _find_setting_by_text(last_root, label) is not None:
        return False, "目标项在 dump 中但滚动后 bounds 仍屏外，无法屏内 tap（dump 已留档）", "unverified"
    if not _has_setting_title(last_root):
        return False, ("MineActivity setting_rv 网格无任何 setting_title 节点"
                       "（fallback 码表恒含 Phase 2 四码，网格未布局属实缺失）"), "grid_empty"
    return False, (f"setting_title 节点存在但无「{disp}」文案——服务端 title 优先，"
                   "标题未知时不判缺失（dump 已留档）"), "unverified"


def _netdiag_result_text(root):
    """check_result 节点文案；无该 rid → None（dump 未含结果行）。"""
    if root is None:
        return None
    for n in iter_nodes(root):
        if (n.get("resource-id") or "").endswith("/check_result"):
            return node_label(n)
    return None


def _netdiag_terminal(text):
    """check_result 是否已达终态：显式终态文案集合或异常子串命中；
    「正在检测网络状态...」/空 → 未达。"""
    if not text or text == NETDIAG_CHECKING_TEXT:
        return False
    return (text in NETDIAG_TERMINAL_TEXTS
            or any(s in text for s in ("正常", "未连接", "未联网", "网络访问错误")))


def step_19(rnd):
    """Phase 2 个人中心四入口真实导航：气泡「个人中心」→ MineActivity →
    setting_rv 依次「网络诊断」(code5)/「帮助与反馈」(code11)/
    「协议&隐私保护」(code7)/「扫码投屏」(code15；新旧文案均接受)。
    每项 tap→轮询前台→dump 断言→截图→
    BACK 回 Mine（单项失败不崩溃，继续下一项；网格未布局时中止剩余项）。
    ⚠️ 全程仅锚点 tap / DPAD 滚动，禁 OK/CENTER 盲激活；WebView 页不改 UI。"""
    rnd.begin(STEPS[19])
    if rnd.ensure_home("19") == "residue":
        rnd.unverified("exit_dialog_residue",
                       "取消重试（≤2 轮）后退出弹窗仍在——中止该步：不发导航按键")
        _no_new_crash(rnd, "19-mine-phase2-pages")
        rnd.end()
        return
    time.sleep(2)
    ok, why = _enter_mine(rnd, "19")
    if not ok:
        rnd.unverified("phase2_nav", why)
        _no_new_crash(rnd, "19-mine-phase2-pages")
        rnd.end()
        return
    for labels, expect_act, kind, code in PHASE2_ENTRIES:
        label = labels[0]
        tag = f"19-code{code}"
        entered, why, stage = _open_phase2_entry(rnd, tag, label, expect_act)
        if not entered:
            if stage == "grid_empty":
                rnd.record("phase2_nav", "FAIL", why,
                           expected="setting_rv 网格含 setting_title 节点（fallback 恒含 Phase 2 四码）",
                           actual="missing")
                break
            if stage == "tap_missed":
                # tap 已发生且 fg 不符 → 实证未进入，记 FAIL（区别于未找到/
                # 屏外/ dump 不可用 → UNVERIFIED）。
                if kind == "webview":
                    rnd.record(f"phase2_webview:{label}", "FAIL", why,
                               expected=expect_act, actual=rnd.fg_activity() or "<未知>")
                else:
                    rnd.record(f"phase2_nav:{label}", "FAIL", why,
                               expected=expect_act, actual=rnd.fg_activity() or "<未知>")
            else:
                rnd.unverified(f"phase2_nav:{label}", why)
            if not act_matches(rnd.fg_activity(), PKG + "/.MineActivity"):
                # tap 可能落入意外页面：BACK 尝试归位，仍非 Mine 则冷启动重进，
                # 保证后续项从干净起点开始（单项失败不连带崩溃）。
                rnd.key("BACK")
                if not _wait_fg(rnd, PKG + "/.MineActivity", timeout_s=3.0):
                    rnd.cold_home()
                    ok2, why2 = _enter_mine(rnd, "19-reenter")
                    if not ok2:
                        rnd.unverified("phase2_nav:reenter", why2)
                        break
            continue
        rnd.shot(f"{tag}-after")
        _assert_activity(rnd, expect_act, label=f"「{label}」入口")
        if kind == "netdiag":
            # 有界轮询 check_result 终态（实测可达 ~10-20s）：dump 不可用
            # → 提前结束轮询按未达记 FAIL（证据不可得时不假 PASS）。
            terminal = None
            deadline = time.time() + NETDIAG_WAIT_S
            while time.time() < deadline:
                ok_d, root_d, _ = rnd.dump(f"{tag}-poll")
                if not ok_d or root_d is None:
                    break
                txt = _netdiag_result_text(root_d)
                if txt is None:
                    break  # 前台已达但 dump 无结果行 → 证据异常，提前记未达
                if _netdiag_terminal(txt):
                    terminal = txt
                    break
                time.sleep(NETDIAG_POLL_S)
            if terminal is not None:
                rnd.record("phase2_netdiag_result", "PASS",
                           f"check_result 终态文案: {terminal!r}（正常/不可达类）")
            else:
                rnd.record("phase2_netdiag_result", "FAIL",
                           f"{NETDIAG_WAIT_S:.0f}s 内 check_result 未达终态"
                           "（仍检测中 / dump 不可用；dump 已留档）",
                           expected="check_result 终态（网络一切正常哦~ 或不可达类文案）",
                           actual=terminal or "checking/unavailable")
        elif kind == "help":
            # 有界轮询：静态标题 help_title 不随加载/空态/失败移除，Tab 仅
            # fetch 成功后渲染 → 判据必须 help_title（rid+文案）且至少一个
            # help_tab_title；轮询期间要求前台仍为 HelpFeedbackActivity。
            # 若已见 Tab 后前台自动转 WebViewActivity（首 Tab 为 WEBVIEW 时
            # renderContent 自动打开属页面行为）→ 视为 Tab 已渲染，PASS。
            help_ok, help_dump_ok, help_tab_seen, help_left = False, False, False, False
            deadline = time.time() + HELP_WAIT_S
            while time.time() < deadline:
                ok_d, root_d, _ = rnd.dump(f"{tag}-poll")
                help_dump_ok = bool(ok_d and root_d is not None)
                if not help_dump_ok:
                    break
                if _has_rid(root_d, "help_tab_title"):
                    help_tab_seen = True
                title_ok = any(node_label(n) == "帮助与反馈"
                               and (n.get("resource-id") or "").endswith("/help_title")
                               for n in iter_nodes(root_d))
                if title_ok and help_tab_seen:
                    if act_matches(rnd.fg_activity(), PKG + "/.HelpFeedbackActivity"):
                        help_ok = True
                        break
                    if act_matches(rnd.fg_activity(), PKG + "/.WebViewActivity") or \
                            act_matches(rnd.fg_activity(), PKG + "/.ScrollableWebViewActivity"):
                        # Tab 已渲染且页面自动开 WebView，不误判为缺 Tab。
                        help_ok = True
                        break
                    help_left = True
                    break  # 已离开帮助页且无自动开 WebView 证据 → 证据不足
                if not act_matches(rnd.fg_activity(), PKG + "/.HelpFeedbackActivity"):
                    help_left = True
                    break  # 前台已离开帮助页（Tab 未渲染证据）→ 不判 PASS/FAIL
                time.sleep(HELP_POLL_S)
            if help_ok:
                rnd.record("phase2_help_title", "PASS",
                           "HelpFeedback 轮询命中 help_title「帮助与反馈」+ 至少一个 help_tab_title")
            elif not help_dump_ok or help_left:
                rnd.unverified("phase2_help_title",
                               f"{tag}-poll dump 通道不可用" if not help_dump_ok
                               else "轮询期间前台已离开 HelpFeedbackActivity，Tab 证据不足")
            else:
                rnd.record("phase2_help_title", "FAIL",
                           f"{HELP_WAIT_S:.0f}s 轮询内 help_title+help_tab_title 未同时在场"
                           f"（标题在场但 Tab 无 → 加载/空态/失败未渲染 Tab；dump 已留档）",
                           expected="help_title=帮助与反馈 且至少一个 help_tab_title",
                           actual="tab_missing")
        else:
            # WebView 页：uiautomator dump 可能无文本（round-015 实测权限信息
            # dump 仅 8 节点）→ 只证前台 + dump 通道 + 截图，不查文案。
            ok_d, root_d, _ = rnd.dump(f"{tag}-after")
            if not ok_d or root_d is None:
                rnd.unverified(f"phase2_webview:{label}",
                               "WebView 页 dump 通道不可用（前台/截图已留档）")
            else:
                rnd.record(f"phase2_webview:{label}", "PASS",
                           f"前台 {expect_act} + dump 可用（WebView 文本可为空，不查文案）")
        # BACK 回 MineActivity；未达则尝试冷启动重进（同上单项隔离）。
        rnd.key("BACK")
        if not _wait_fg(rnd, PKG + "/.MineActivity", timeout_s=3.0):
            rnd.slog(f"19 收尾：BACK 后未达 MineActivity（fg={rnd.fg_activity() or '<未知>'}）")
            rnd.cold_home()
            ok2, why2 = _enter_mine(rnd, "19-reenter")
            if not ok2:
                rnd.unverified("phase2_nav:reenter", why2)
                break
    # 终态回 MainActivity：仍在 Mine 则 BACK；已在 Main 则直接断言。
    if act_matches(rnd.fg_activity(), PKG + "/.MineActivity"):
        rnd.key("BACK")
        _wait_fg(rnd, PKG + "/.MainActivity", timeout_s=3.0)
    _assert_activity(rnd, PKG + "/.MainActivity", label="BACK 回首页")
    _no_new_crash(rnd, "19-mine-phase2-pages")
    rnd.end()


def _focused_notification_tab(root):
    """dump 中 focused="true" 的 notification_tab_item 内部 notification_tab_title
    文案；无焦点 Tab → None。Tab 切换判据（round-017 实测：初焦系统通知 Tab，
    DPAD_RIGHT 后焦点落预约提醒 Tab item）。"""
    if root is None:
        return None
    for n in iter_nodes(root):
        if n.get("focused") != "true":
            continue
        if not (n.get("resource-id") or "").endswith("/notification_tab_item"):
            continue
        for d in n.iter("node"):
            if (d.get("resource-id") or "").endswith("/notification_tab_title") and node_label(d):
                return node_label(d)
        return None
    return None


def _notification_tab_switch(rnd, ok_d, root_d):
    """Tab 切换门控：先确认焦点在 Tab 行（数据态首焦可能在列表首项，单发
    RIGHT 是竞态）——有界 DPAD_UP×3 复 dump 找回 Tab 焦点，仍不在 Tab 行
    → UNVERIFIED 且不发 RIGHT/CENTER（避免列表项误触）。RIGHT 后复 dump
    仅当 focused 节点确为「预约提醒」Tab item 才 PASS 并门控发 DPAD_CENTER
    （无门控 CENTER 会激活列表首项/全部已读等写操作）；选中态为下划线颜色，
    dump 无判别字段 → 选中后仅留档不硬判。"""
    def _do_right():
        rnd.key("DPAD_RIGHT")
        time.sleep(1)
        ok_t, root_t, _ = rnd.dump("20-notification-center-tab2")
        if not ok_t or root_t is None:
            rnd.unverified("notification_tab_switch", "切 Tab 后 dump 通道不可用，焦点未核对")
            return
        if _focused_notification_tab(root_t) == "预约提醒":
            rnd.record("notification_tab_switch", "PASS",
                        "DPAD_RIGHT 后焦点落「预约提醒」Tab item（round-017 口径）")
            rnd.key("DPAD_CENTER")
            time.sleep(1)
            ok_s, root_s, _ = rnd.dump("20-notification-center-tab2-selected")
            if ok_s and root_s is not None:
                rnd.slog(f"20 切 Tab 后选中留档: focused_tab={_focused_notification_tab(root_s)} "
                         f"status_present={_has_rid(root_s, 'notification_status')} "
                         f"list_present={_has_rid(root_s, 'notification_list')}")
        else:
            rnd.unverified("notification_tab_switch",
                            f"DPAD_RIGHT 后焦点 Tab={_focused_notification_tab(root_t)!r}"
                            "（未稳落预约提醒；dump 已留档，未发 DPAD_CENTER）")
    focused_tab = _focused_notification_tab(root_d) if ok_d else None
    if focused_tab is not None:
        if focused_tab == "预约提醒":
            rnd.record("notification_tab_switch", "PASS",
                        "焦点已在「预约提醒」Tab item（无须 RIGHT）")
        else:
            _do_right()
        return
    if ok_d:
        for _up in range(3):
            rnd.key("DPAD_UP")
            time.sleep(0.5)
            ok_u, root_u, _ = rnd.dump(f"20-notification-center-focus-{_up + 1}")
            if not ok_u or root_u is None:
                break
            focused_tab = _focused_notification_tab(root_u)
            if focused_tab:
                break
    if focused_tab is None:
        rnd.unverified("notification_tab_switch",
                       "有界 DPAD_UP×3 复 dump 后焦点仍不在 Tab 行"
                       "（或首 dump 不可用）——未发 RIGHT/CENTER，避免列表项误触")
    elif focused_tab == "预约提醒":
        rnd.record("notification_tab_switch", "PASS",
                    "DPAD_UP 后焦点已在「预约提醒」Tab item（无须 RIGHT）")
    else:
        _do_right()


def step_20(rnd):
    """通知中心页面级直启测试：官方旧样式 fallback 列表不含 code14
    （通知中心），MineActivity 网格无法触达 → 仅直启页面本体验证。
    ⚠️ 直启仅页面级测试，不证 UI 入口可达性；不点条目/全部已读等写操作。"""
    rnd.begin(STEPS[20])
    if rnd.ensure_home("20") == "residue":
        rnd.unverified("exit_dialog_residue",
                       "取消重试（≤2 轮）后退出弹窗仍在——中止该步：不发导航按键")
        _no_new_crash(rnd, "20-notification-center-direct")
        rnd.end()
        return
    time.sleep(1)
    rnd.slog("通知中心页面级直启（am start -W，不清数据）；fallback 不含 code14，"
             "直启仅证页面本体，入口可达性不在本步判据内")
    r = rnd.dev.shr(f"am start -W -n {PKG}/.NotificationCenterActivity", timeout=30)
    if not r.ok:
        rnd.unverified("nav_notification_center",
                       f"am start NotificationCenterActivity 失败 rc={r.rc} timed_out={r.timed_out}")
        _no_new_crash(rnd, "20-notification-center-direct")
        rnd.end()
        return
    if not _wait_fg(rnd, PKG + "/.NotificationCenterActivity", timeout_s=5.0):
        _assert_activity(rnd, PKG + "/.NotificationCenterActivity")
        _no_new_crash(rnd, "20-notification-center-direct")
        rnd.end()
        return
    rnd.shot("20-notification-center")
    _assert_activity(rnd, PKG + "/.NotificationCenterActivity")
    _no_new_crash(rnd, "20-notification-center-direct")
    ok_d, root_d, _ = rnd.dump("20-notification-center")
    if not ok_d or root_d is None:
        rnd.unverified("notification_anchors", "20-notification-center dump 通道不可用，锚点未执行")
    else:
        title_ok = any(node_label(n) == "通知中心"
                       and (n.get("resource-id") or "").endswith("/notification_title")
                       for n in iter_nodes(root_d))
        tab_texts = [node_label(n) for n in iter_nodes(root_d)
                     if (n.get("resource-id") or "").endswith("/notification_tab_title")]
        if title_ok and "系统通知" in tab_texts and "预约提醒" in tab_texts:
            rnd.record("notification_anchors", "PASS",
                       "标题「通知中心」(notification_title) + Tab 系统通知/预约提醒 齐备")
        else:
            rnd.record("notification_anchors", "FAIL",
                       f"通知中心锚点缺失: title_ok={title_ok} tab_texts={tab_texts}（dump 已留档）",
                       expected="notification_title=通知中心 + Tab 系统通知/预约提醒",
                       actual=f"title_ok={title_ok} tabs={tab_texts}")
        # 列表 / 空态 / 错误态留档（仅记录现状，不硬判数据态）。
        if _has_rid(root_d, "notification_status"):
            status_txt = next((node_label(n) for n in iter_nodes(root_d)
                               if (n.get("resource-id") or "").endswith("/notification_status")), "")
            rnd.record("notification_state", "PASS",
                       f"状态行在场（空态/错误态）: {status_txt!r}")
        elif _has_rid(root_d, "notification_list"):
            rnd.record("notification_state", "PASS", "notification_list 列表容器在场")
        else:
            rnd.unverified("notification_state",
                           "dump 无 notification_status 与 notification_list（可能加载中）")
    # Tab 切换门控见 _notification_tab_switch：焦点须先在 Tab 行，RIGHT 后
    # 复 dump 确认「预约提醒」才发 DPAD_CENTER（禁无门控 CENTER 误触写操作）。
    _notification_tab_switch(rnd, ok_d, root_d)
    rnd.key("BACK")
    _wait_fg(rnd, PKG + "/.MainActivity", timeout_s=3.0)
    _assert_activity(rnd, PKG + "/.MainActivity", label="BACK 回首页")
    rnd.end()


# ------------------------------------------------------------------ step 21（SettingActivity 四 tab）
# 源码口径（SettingActivity/SettingPageLogic/strings_setting.xml +
# round-019 setting-supplement 实测 dump）：左栏 setting_tab_text 四 tab
# （播放设置/隐私设置/高级设置/分区管理，TextView 本身 clickable/focusable）；
# 播放 pane 行程序化无 rid（文案 清晰度/跳过片头片尾/在线人数显示 + chips 文案，
# 子序见 PLAY_ROWS_ORDER，round-042 setting-skip-supplement 实测）；
# 隐私 pane：setting_privacy_status/setting_privacy_rv/setting_privacy_retry
# （错误态 retry 由 GONE→VISIBLE，uiautomator 排除 GONE 子树 → retry 节点在场
# ⇔ 错误重试态）/ 行 privacy_item_label；高级 pane：setting_advanced_title/
# setting_advanced_label（个性化推荐）/setting_advanced_chips（开启/关闭 chip，
# selected 标记当前态）；关闭确认 AlertDialog：android:id/alertTitle
# 「关闭个性化内容推荐」（strings_setting.xml；实测服务端 message 措辞不同，
# 标题以本地 strings 为准，兼容「关闭个性化内容显示」表述）+ button1
# 「保持现状」（仅 dismiss，不持久化）/ button2 「关闭」（持久化 false，禁点）；
# 分区管理 tab：selectTab(3) 直接 startActivity RegionManageActivity（无内嵌
# pane），BACK 返回 SettingActivity（selectedTab 保持 3）。
SETTING_TABS = ("播放设置", "隐私设置", "高级设置", "分区管理")
# 播放设置 pane 三行官方子序（round-042 setting-skip-supplement 实测 dump
# 01-initial.xml bounds top：清晰度 [464,221] → 跳过片头片尾 [464,381] →
# 在线人数显示 [464,541]；行程序化无 rid，文案为唯一口径）。三行初始
# chip 选中态不硬编码（skip/在线人数默认开启但 5205 类记忆/上次态可变），
# 仅断行在场 + 屏内 + 按 bounds top 升序与本序一致。
PLAY_ROWS_ORDER = ("清晰度", "跳过片头片尾", "在线人数显示")
SETTING_DIALOG_TITLES = ("关闭个性化内容推荐", "关闭个性化内容显示")
SETTING_PRIVACY_WAIT_S = float(os.environ.get("E2E_SETTING_PRIVACY_WAIT", "10"))
SETTING_PRIVACY_POLL_S = float(os.environ.get("E2E_SETTING_PRIVACY_POLL", "1.0"))
SETTING_DIALOG_WAIT_S = float(os.environ.get("E2E_SETTING_DIALOG_WAIT", "5"))
SETTING_DIALOG_POLL_S = float(os.environ.get("E2E_SETTING_DIALOG_POLL", "0.5"))


def _play_rows_order(root, w, h):
    """播放设置 pane 三行顺序判据 → (ok, found)：
    仅收文案精确等于 PLAY_ROWS_ORDER 任一成员且 bounds 完全屏内的节点
    （屏外已布局节点在 dump 中也算在场，不得作屏内证据），按 bounds top
    升序排列后须与 PLAY_ROWS_ORDER 逐项一致（缺行/乱序/重复同名不计——
    每行只取首个屏内命中）；found 为按 top 升序的命中文案列表（供 FAIL
    detail 定位缺哪行/序错在哪）。root=None → (False, [])。不查 chip
    selected——初始值不硬编码。"""
    if root is None or not w or not h:
        return False, []
    hits = {}
    for n in iter_nodes(root):
        label = node_label(n)
        if label not in PLAY_ROWS_ORDER or label in hits:
            continue
        b = parse_bounds(n.get("bounds"))
        if b and _bounds_on_screen(b, w, h):
            hits[label] = b[1]
    found = [label for label, _top in sorted(hits.items(), key=lambda kv: kv[1])]
    return found == list(PLAY_ROWS_ORDER), found


def _find_setting_tab(root, label):
    """左栏 setting_tab_text 文案精确等于 label 的 tab 节点 → (bounds, node)。"""
    if root is None:
        return None
    for n in iter_nodes(root):
        if not (n.get("resource-id") or "").endswith("/setting_tab_text"):
            continue
        if node_label(n) != label:
            continue
        b = parse_bounds(n.get("bounds"))
        if b:
            return b, n
    return None


def _chip_in_container(root, container_tail, text):
    """容器（resource-id 末段 == container_tail）子树内文案精确等于 text 的
    chip 节点 → (bounds, node)；无容器/无命中 → None。chip 程序化无 rid，
    必须限定容器子树（隐私/播放/高级 chips 文案「开启/关闭」互撞）。"""
    if root is None:
        return None
    for n in iter_nodes(root):
        if not (n.get("resource-id") or "").endswith("/" + container_tail):
            continue
        for d in n.iter("node"):
            if d is n:
                continue
            if node_label(d) != text:
                continue
            b = parse_bounds(d.get("bounds"))
            if b:
                return b, d
        return None
    return None


def _privacy_state(root):
    """隐私 pane 终态分类 → (kind, detail)：
    list=至少一个 privacy_item_label（列表已加载）；retry=setting_privacy_retry
    节点在场（错误态，GONE→VISIBLE 口径）；empty=setting_privacy_status 文案
    「暂无数据」（加载完成空态）；none=其余（加载中/状态不可判）。"""
    if root is None:
        return "none", ""
    labels = [node_label(n) for n in iter_nodes(root)
              if (n.get("resource-id") or "").endswith("/privacy_item_label")
              and node_label(n)]
    if labels:
        return "list", "privacy_item_label=" + "、".join(labels)
    status_txt = ""
    for n in iter_nodes(root):
        if (n.get("resource-id") or "").endswith("/setting_privacy_status"):
            status_txt = node_label(n)
            break
    if any((n.get("resource-id") or "").endswith("/setting_privacy_retry")
           for n in iter_nodes(root)):
        return "retry", f"setting_privacy_retry 在场（错误重试态；status={status_txt!r}）"
    if status_txt == "暂无数据":
        return "empty", "setting_privacy_status=暂无数据（加载完成空态）"
    return "none", f"status={status_txt!r}"


def _dialog_state(root):
    """关闭确认 AlertDialog 判据（rid 口径）→ (title, button1_bounds, button2_bounds)；
    alertTitle 文案 ∈ SETTING_DIALOG_TITLES 且 button1「保持现状」+ button2
    「关闭」rid 节点齐备才算在场，否则 (None, None, None)。"""
    if root is None:
        return None, None, None
    title = None
    for n in iter_nodes(root):
        if (n.get("resource-id") or "").endswith("/alertTitle") \
                and node_label(n) in SETTING_DIALOG_TITLES:
            title = node_label(n)
            break
    if title is None:
        return None, None, None

    def _btn(tail, text):
        for n in iter_nodes(root):
            if (n.get("resource-id") or "").endswith("/" + tail) \
                    and node_label(n) == text:
                b = parse_bounds(n.get("bounds"))
                if b:
                    return b
        return None

    b1, b2 = _btn("button1", "保持现状"), _btn("button2", "关闭")
    if b1 is None or b2 is None:
        return None, None, None
    return title, b1, b2


def _select_setting_tab(rnd, tag, label, expect_act=None):
    """dump 定位左栏「label」tab（setting_tab_text），仅 bounds 完全屏内才 tap
    中心 → ≤5s 轮询前台 expect_act（默认 SettingActivity）。
    → (ok, stage, why)；stage ∈ ok / dump_unavailable / tab_missing /
    tab_offscreen / tap_missed（tap 已发生但前台未达，调用方按 pane 语义分流）。"""
    expect_act = expect_act or PKG + "/.SettingActivity"
    ok, root, _ = rnd.dump(f"{tag}-tab")
    if not ok or root is None:
        return False, "dump_unavailable", f"{tag}-tab dump 通道不可用，tab 切换未执行"
    hit = _find_setting_tab(root, label)
    if hit is None:
        return False, "tab_missing", f"{tag}-tab dump 无 setting_tab_text「{label}」"
    w, h = rnd.geometry[:2] if rnd.geometry else (1280, 720)
    if not _bounds_on_screen(hit[0], w, h):
        return False, "tab_offscreen", f"{tag}-tab「{label}」bounds={hit[0]} 屏外，不 tap"
    cx, cy = center_of(hit[0])
    rnd.slog(f"{tag}: tap 左栏 tab「{label}」 ({cx},{cy}) bounds={hit[0]}")
    rnd.tap(cx, cy)
    if not _wait_fg(rnd, expect_act, timeout_s=5.0):
        return False, "tap_missed", (f"tap「{label}」后 5s 内未达 {expect_act}: "
                                     f"fg={rnd.fg_activity() or '<未知>'}")
    return True, "ok", ""


def _setting21_privacy(rnd):
    """隐私设置 tab：切 tab 后 ≤SETTING_PRIVACY_WAIT_S 轮询 dump，列表项 /
    错误重试态 / 空态任一终态 → PASS（记录实际 kind）；前台离开
    SettingActivity → FAIL；超时仍无终态（dump 可用、前台仍在）→ UNVERIFIED；
    dump 不可用 → UNVERIFIED。→ 前台是否仍为 SettingActivity。"""
    entered, _stage, why = _select_setting_tab(rnd, "21-privacy", "隐私设置")
    if not entered:
        rnd.unverified("setting_privacy_state", why + "——隐私 pane 未切换，加载态未执行")
        rnd.shot("21-setting-privacy")
        return act_matches(rnd.fg_activity(), PKG + "/.SettingActivity")
    state, last_dump_ok = None, False
    deadline = time.time() + SETTING_PRIVACY_WAIT_S
    while time.time() < deadline:
        ok_d, root_d, _ = rnd.dump("21-privacy-poll")
        if not ok_d or root_d is None:
            break
        last_dump_ok = True
        kind, detail = _privacy_state(root_d)
        if kind in ("list", "retry", "empty"):
            state = (kind, detail)
            break
        if not act_matches(rnd.fg_activity(), PKG + "/.SettingActivity"):
            state = ("left", rnd.fg_activity() or "<未知>")
            break
        time.sleep(SETTING_PRIVACY_POLL_S)
    if state is not None and state[0] == "left":
        rnd.record("setting_privacy_state", "FAIL",
                   f"隐私轮询期间前台已离开 SettingActivity: fg={state[1]}",
                   expected=PKG + "/.SettingActivity", actual=state[1])
    elif state is not None:
        rnd.record("setting_privacy_state", "PASS",
                   f"隐私 pane 终态 kind={state[0]}：{state[1]}")
    elif not act_matches(rnd.fg_activity(), PKG + "/.SettingActivity"):
        rnd.record("setting_privacy_state", "FAIL",
                   f"隐私轮询结束前台已离开 SettingActivity: "
                   f"fg={rnd.fg_activity() or '<未知>'}",
                   expected=PKG + "/.SettingActivity",
                   actual=rnd.fg_activity() or "<未知>")
    elif not last_dump_ok:
        rnd.unverified("setting_privacy_state",
                       "21-privacy-poll dump 通道不可用，隐私加载态未执行")
    else:
        rnd.unverified("setting_privacy_state",
                       f"{SETTING_PRIVACY_WAIT_S:.0f}s 轮询内既无 privacy_item_label"
                       "列表项、也无 setting_privacy_retry 重试态/「暂无数据」空态"
                       "（仍加载中或状态不可判；dump 已留档）")
    rnd.shot("21-setting-privacy")
    return act_matches(rnd.fg_activity(), PKG + "/.SettingActivity")


def _setting21_advanced(rnd):
    """高级设置 tab：断言 setting_advanced_title + setting_advanced_label
    「个性化推荐」；当前为开启态时 tap setting_advanced_chips 内「关闭」chip
    触发关闭确认对话框（有界轮询 alertTitle/button1/button2），命中则 tap
    「保持现状」取消并复 dump 校验开启态未变。chip/已关态/对话框未触发 →
    setting_advanced_dialog + setting_advanced_keep UNVERIFIED（不硬失败、
    不改持久化）；button1 屏外不 tap、_wait_fg 未达亦记 keep UNVERIFIED，
    复 dump 对话框仍在场记 keep FAIL（不拿遮挡旧态假 PASS）。→ 前台是否
    仍为 SettingActivity。"""
    entered, _stage, why = _select_setting_tab(rnd, "21-advanced", "高级设置")
    if not entered:
        rnd.unverified("setting_advanced_label", why + "——高级 pane 未切换")
        rnd.unverified("setting_advanced_dialog", why + "——关闭确认对话框未触发")
        rnd.unverified("setting_advanced_keep", why + "——对话框未触发，保持现状未执行")
        return act_matches(rnd.fg_activity(), PKG + "/.SettingActivity")
    ok_d, root_d, p_d = rnd.dump("21-setting-advanced")
    if not ok_d or root_d is None:
        rnd.unverified("setting_advanced_label", "21-setting-advanced dump 通道不可用")
        rnd.unverified("setting_advanced_dialog", "dump 通道不可用，关闭确认未触发")
        rnd.unverified("setting_advanced_keep", "dump 通道不可用，保持现状未执行")
        return act_matches(rnd.fg_activity(), PKG + "/.SettingActivity")
    title_ok = any(node_label(n) == "高级设置"
                   and (n.get("resource-id") or "").endswith("/setting_advanced_title")
                   for n in iter_nodes(root_d))
    label_ok = any(node_label(n) == "个性化推荐"
                   and (n.get("resource-id") or "").endswith("/setting_advanced_label")
                   for n in iter_nodes(root_d))
    if title_ok and label_ok:
        rnd.record("setting_advanced_label", "PASS",
                   "setting_advanced_title=高级设置 + setting_advanced_label=个性化推荐")
    elif visible_text_count(root_d) == 0:
        rnd.unverified("setting_advanced_label",
                       f"dump 0 可见文本节点——无法区分「高级 pane 未上屏」与"
                       f"「通道失明」，不下 FAIL（{p_d}）")
    else:
        rnd.record("setting_advanced_label", "FAIL",
                   f"高级 pane 锚点缺失: title_ok={title_ok} label_ok={label_ok}（{p_d}）",
                   expected="setting_advanced_title=高级设置 + setting_advanced_label=个性化推荐",
                   actual=f"title_ok={title_ok} label_ok={label_ok}")
    rnd.shot("21-setting-advanced")
    w, h = rnd.geometry[:2] if rnd.geometry else (1280, 720)
    on_chip = _chip_in_container(root_d, "setting_advanced_chips", "开启")
    off_chip = _chip_in_container(root_d, "setting_advanced_chips", "关闭")
    if not on_chip or not off_chip or not _bounds_on_screen(off_chip[0], w, h):
        rnd.unverified("setting_advanced_dialog",
                       "未见 setting_advanced_chips 内屏内「开启/关闭」chip——"
                       "未触发关闭确认对话框（dump 已留档）")
        rnd.unverified("setting_advanced_keep",
                       "chip 缺失/屏外未触发关闭确认对话框——保持现状未执行")
        return act_matches(rnd.fg_activity(), PKG + "/.SettingActivity")
    if on_chip[1].get("selected") != "true" or off_chip[1].get("selected") == "true":
        rnd.unverified("setting_advanced_dialog",
                       f"当前非开启态（开启 selected={on_chip[1].get('selected')!r}，"
                       f"关闭 selected={off_chip[1].get('selected')!r}）——"
                       "不触发关闭确认，不改状态")
        rnd.unverified("setting_advanced_keep",
                       "当前非开启态未触发关闭确认对话框——保持现状未执行")
        return act_matches(rnd.fg_activity(), PKG + "/.SettingActivity")
    cx, cy = center_of(off_chip[0])
    rnd.slog(f"21-advanced: tap「关闭」chip ({cx},{cy}) bounds={off_chip[0]}（仅触发确认对话框）")
    rnd.tap(cx, cy)
    dialog = None
    deadline = time.time() + SETTING_DIALOG_WAIT_S
    while time.time() < deadline:
        ok_g, root_g, _ = rnd.dump("21-advanced-dialog-poll")
        if not ok_g or root_g is None:
            break
        title, b1, _b2 = _dialog_state(root_g)
        if title is not None:
            dialog = (title, b1)
            break
        time.sleep(SETTING_DIALOG_POLL_S)
    if dialog is None:
        rnd.unverified("setting_advanced_dialog",
                       f"tap「关闭」chip 后 {SETTING_DIALOG_WAIT_S:.0f}s 内未见 AlertDialog"
                       "（alertTitle/button1/button2）——未触发确认，持久化状态未改"
                       "（dump 已留档）")
        rnd.unverified("setting_advanced_keep",
                       "关闭确认对话框未触发——保持现状未执行")
        return act_matches(rnd.fg_activity(), PKG + "/.SettingActivity")
    rnd.record("setting_advanced_dialog", "PASS",
               f"关闭确认 AlertDialog 在场: alertTitle={dialog[0]!r} + "
               "button1「保持现状」/button2「关闭」")
    # button1 屏内门控：屏外已布局节点也会出现在 dump 中，屏外不 tap。
    if not _bounds_on_screen(dialog[1], w, h):
        rnd.unverified("setting_advanced_keep",
                       f"button1「保持现状」bounds={dialog[1]} 屏外，不 tap——"
                       "对话框未取消，开启态未复核（dump 已留档）")
        return act_matches(rnd.fg_activity(), PKG + "/.SettingActivity")
    cx, cy = center_of(dialog[1])
    rnd.slog(f"21-advanced: tap「保持现状」(button1) ({cx},{cy}) 取消关闭确认")
    rnd.tap(cx, cy)
    if not _wait_fg(rnd, PKG + "/.SettingActivity", timeout_s=5.0):
        rnd.unverified("setting_advanced_keep",
                       f"tap「保持现状」后 5s 内未达 SettingActivity: "
                       f"fg={rnd.fg_activity() or '<未知>'}——对话框取消结果不可判")
        return act_matches(rnd.fg_activity(), PKG + "/.SettingActivity")
    ok_k, root_k, p_k = rnd.dump("21-advanced-after-keep")
    if not ok_k or root_k is None:
        rnd.unverified("setting_advanced_keep",
                       "保持现状后复 dump 通道不可用——开启态未复核")
    elif _dialog_state(root_k)[0] is not None:
        # 对话框仍在场：chip selected=true 只是对话框遮挡下的旧态，绝不假 PASS。
        rnd.record("setting_advanced_keep", "FAIL",
                   f"tap「保持现状」后复 dump 对话框仍在场"
                   f"（alertTitle={_dialog_state(root_k)[0]!r}）——取消未生效"
                   "（dump 已留档）",
                   expected="复 dump 对话框消失（_dialog_state==None）",
                   actual=f"alertTitle={_dialog_state(root_k)[0]!r}")
    else:
        kept = _chip_in_container(root_k, "setting_advanced_chips", "开启")
        if kept is None:
            rnd.unverified("setting_advanced_keep",
                           "保持现状后复 dump 无 setting_advanced_chips「开启」chip"
                           f"——开启态未复核（{p_k}）")
        elif kept[1].get("selected") == "true":
            rnd.record("setting_advanced_keep", "PASS",
                       "保持现状后对话框已消失且「开启」chip selected=true"
                       "——持久化状态未改")
        else:
            rnd.record("setting_advanced_keep", "FAIL",
                       f"保持现状后「开启」chip selected={kept[1].get('selected')!r}"
                       "——取消确认后状态不应改变（dump 已留档）",
                       expected="开启 selected=true", actual=str(kept[1].get("selected")))
    return act_matches(rnd.fg_activity(), PKG + "/.SettingActivity")


def _setting21_category(rnd):
    """分区管理 tab：tap 后 ≤5s 轮询前台 RegionManageActivity（tap 已发生未达
    → FAIL；tab 缺失/屏外/dump 不可用 → UNVERIFIED）；到达后截图并 BACK
    返回 SettingActivity（未回 → FAIL）。"""
    entered, stage, why = _select_setting_tab(
        rnd, "21-category", "分区管理", expect_act=PKG + "/.RegionManageActivity")
    if not entered:
        if stage == "tap_missed":
            rnd.record("setting_category_nav", "FAIL", why,
                       expected=PKG + "/.RegionManageActivity",
                       actual=rnd.fg_activity() or "<未知>")
        else:
            rnd.unverified("setting_category_nav", why)
        # 未到达 RegionManageActivity → BACK 返回未执行，back 断言不得静默缺失。
        rnd.unverified("setting_category_back",
                       why + "——未到达 RegionManageActivity，BACK 返回未执行")
        return
    rnd.shot("21-setting-region")
    rnd.record("setting_category_nav", "PASS",
               "tap「分区管理」tab 后前台 RegionManageActivity（临时复用既有实现）")
    rnd.key("BACK")
    if _wait_fg(rnd, PKG + "/.SettingActivity", timeout_s=5.0):
        rnd.record("setting_category_back", "PASS", "BACK 返回 SettingActivity")
    else:
        rnd.record("setting_category_back", "FAIL",
                   f"BACK 后 5s 内未返回 SettingActivity: fg={rnd.fg_activity() or '<未知>'}",
                   expected=PKG + "/.SettingActivity",
                   actual=rnd.fg_activity() or "<未知>")


def _setting21_cleanup(rnd):
    """幂等回 MainActivity：Setting/RegionManage/Mine 逐级 BACK（至多 4 次），
    未知前台不发键（交 _assert_activity 裁决）。"""
    for _ in range(4):
        fg = rnd.fg_activity()
        if act_matches(fg, PKG + "/.MainActivity"):
            return
        if any(act_matches(fg, a) for a in (PKG + "/.SettingActivity",
                                            PKG + "/.RegionManageActivity",
                                            PKG + "/.MineActivity")):
            rnd.key("BACK")
            time.sleep(1)
            continue
        return


def step_21(rnd):
    """SettingActivity 四 tab 真实导航：气泡「个人中心」→ MineActivity →
    setting_rv「设置」(code0) → SettingActivity（默认播放设置）→ 左栏依次
    隐私设置/高级设置/分区管理。只读核对：不改播放/隐私开关，不点对话框
    「关闭」（仅「保持现状」取消）；分区管理 BACK 返回 SettingActivity。
    ⚠️ 全程锚点 tap / 屏内门控，禁盲 OK/CENTER；不触登录/退出/危险操作。"""
    rnd.begin(STEPS[21])
    if rnd.ensure_home("21") == "residue":
        rnd.unverified("exit_dialog_residue",
                       "取消重试（≤2 轮）后退出弹窗仍在——中止该步：不发导航按键")
        _no_new_crash(rnd, "21-setting-pages")
        rnd.end()
        return
    time.sleep(1)
    ok, why = _enter_mine(rnd, "21")
    if not ok:
        rnd.unverified("setting_open", why)
        _no_new_crash(rnd, "21-setting-pages")
        rnd.end()
        return
    entered, why, stage = _open_phase2_entry(rnd, "21-code0", ("设置",),
                                             PKG + "/.SettingActivity")
    if not entered:
        if stage in ("grid_empty", "tap_missed"):
            rnd.record("setting_open", "FAIL", why,
                       expected=PKG + "/.SettingActivity",
                       actual=rnd.fg_activity() or "<未知>")
        else:
            rnd.unverified("setting_open", why)
        if act_matches(rnd.fg_activity(), PKG + "/.MineActivity"):
            rnd.key("BACK")
            _wait_fg(rnd, PKG + "/.MainActivity", timeout_s=3.0)
        _no_new_crash(rnd, "21-setting-pages")
        rnd.end()
        return
    # 默认播放设置 pane：左栏四 tab + 默认行（静态布局，dump 可用时缺失=FAIL）
    ok_d, root_d, p_d = rnd.dump("21-setting-play")
    if not ok_d or root_d is None:
        rnd.unverified("setting_tabs", "21-setting-play dump 通道不可用，左栏 tab 未执行")
        rnd.unverified("setting_play_default", "dump 通道不可用，默认播放 pane 未执行")
    else:
        tab_texts = [node_label(n) for n in iter_nodes(root_d)
                     if (n.get("resource-id") or "").endswith("/setting_tab_text")]
        missing_tabs = [t for t in SETTING_TABS if t not in tab_texts]
        if not missing_tabs:
            rnd.record("setting_tabs", "PASS",
                       "左栏四 tab 齐备: " + "、".join(SETTING_TABS))
        else:
            rnd.record("setting_tabs", "FAIL",
                       f"左栏 tab 缺失: {missing_tabs}（在场: {tab_texts}；{p_d}）",
                       expected="、".join(SETTING_TABS), actual="missing=" + "|".join(missing_tabs))
        title_ok = any(node_label(n) == "播放设置"
                       and (n.get("resource-id") or "").endswith("/setting_play_title")
                       for n in iter_nodes(root_d))
        # 三行顺序判据（round-042 实测）：清晰度 → 跳过片头片尾 → 在线人数显示，
        # 按 bounds top 升序、屏内门控；任一行缺失/乱序即锚点不完整。
        _w21, _h21 = rnd.geometry[:2] if rnd.geometry else (1280, 720)
        rows_ok, rows_found = _play_rows_order(root_d, _w21, _h21)
        if title_ok and rows_ok:
            rnd.record("setting_play_default", "PASS",
                       "默认播放 pane 在场（setting_play_title=播放设置）且三行按"
                       "bounds top 升序齐备（清晰度 → 跳过片头片尾 → 在线人数显示）")
        elif visible_text_count(root_d) == 0:
            rnd.unverified("setting_play_default",
                           "dump 0 可见文本节点——无法区分「播放 pane 未上屏」与"
                           f"「通道失明」，不下 FAIL（{p_d}）")
        else:
            rnd.record("setting_play_default", "FAIL",
                       f"默认播放 pane 锚点缺失/行序不符: title_ok={title_ok} "
                       f"rows_ok={rows_ok} rows_found={rows_found}（{p_d}）",
                       expected="setting_play_title=播放设置 + 清晰度/跳过片头片尾/"
                                "在线人数显示三行按 bounds top 升序且屏内",
                       actual=f"title_ok={title_ok} rows_found={rows_found}")
    rnd.shot("21-setting-play")
    # 隐私 → 高级 → 分区管理；任一段前台已非 SettingActivity 则后续段显式
    # UNVERIFIED（不静默省略），清理回 MainActivity。
    if _setting21_privacy(rnd):
        if _setting21_advanced(rnd):
            _setting21_category(rnd)
        else:
            rnd.unverified("setting_category_nav",
                           "高级段后前台已非 SettingActivity——分区段未执行")
            rnd.unverified("setting_category_back",
                           "高级段后前台已非 SettingActivity——分区 BACK 返回未执行")
    else:
        rnd.unverified("setting_advanced_label",
                       "隐私段后前台已非 SettingActivity——高级段未执行")
        rnd.unverified("setting_advanced_dialog",
                       "隐私段后前台已非 SettingActivity——关闭确认段未执行")
        rnd.unverified("setting_advanced_keep",
                       "隐私段后前台已非 SettingActivity——保持现状未执行")
        rnd.unverified("setting_category_nav",
                       "隐私段后前台已非 SettingActivity——分区段未执行")
        rnd.unverified("setting_category_back",
                       "隐私段后前台已非 SettingActivity——分区 BACK 返回未执行")
    _setting21_cleanup(rnd)
    _assert_activity(rnd, PKG + "/.MainActivity", label="BACK 回首页")
    _no_new_crash(rnd, "21-setting-pages")
    rnd.end()


# ------------------------------------------------------------------ step 22（PlayerLabActivity 播放实验室，Phase 2 code 6）
# 源码口径（PlayerLabActivity/PlayerLabLogic/strings_player_lab.xml +
# round-021 playerlab-supplement 实测 dump 03–08）：标题 player_lab_title
# 「播放实验室」+ 说明 player_lab_info；列表两行 player_lab_item_label
# 「倍速」「4K」，每行 player_lab_item_chips 内程序化三个 chip
# （自动/开启/关闭，无 resource-id，靠行子树限定区分两行同名 chip）；
# reset_setting「恢复默认配置」无确认直接写 -1/-1/0 并刷新；BACK 脏检查
# （进入快照 vs 当前 prefs）→ AlertDialog alertTitle「提示」+
# button1「确定」（退出，禁点）/ button2「重新设置」（仅关框留页）；
# 未改动 BACK 直接 finish。仅写本地 prefs，不发请求。
PLAYERLAB_DIALOG_WAIT_S = float(os.environ.get("E2E_PLAYERLAB_DIALOG_WAIT", "5"))
PLAYERLAB_DIALOG_POLL_S = float(os.environ.get("E2E_PLAYERLAB_DIALOG_POLL", "0.5"))


def _playerlab_rows_ok(root):
    """静态行锚点 → (ok, missing)：player_lab_title「播放实验室」+
    player_lab_item_label 含「倍速」「4K」+ reset_setting「恢复默认配置」。
    root=None → (False, 全部缺失)。"""
    if root is None:
        return False, ["player_lab_title", "player_lab_item_label:倍速",
                       "player_lab_item_label:4K", "reset_setting"]
    missing = []
    if not any(node_label(n) == "播放实验室"
               and (n.get("resource-id") or "").endswith("/player_lab_title")
               for n in iter_nodes(root)):
        missing.append("player_lab_title")
    labels = {node_label(n) for n in iter_nodes(root)
              if (n.get("resource-id") or "").endswith("/player_lab_item_label")}
    for lab in ("倍速", "4K"):
        if lab not in labels:
            missing.append(f"player_lab_item_label:{lab}")
    if not any(node_label(n) == "恢复默认配置"
               and (n.get("resource-id") or "").endswith("/reset_setting")
               for n in iter_nodes(root)):
        missing.append("reset_setting")
    return not missing, missing


def _playerlab_chip(root, row_label, chip_text):
    """行子树限定 chip 定位：按文档序找 player_lab_item_label 文案 == row_label，
    取其后首个 player_lab_item_chips 容器，再在其子树内找文案 == chip_text
    的节点 → (bounds, node)。chip 程序化无 rid，禁止整页文案首命中（4K 行
    同名「开启」会串位）；无行/无容器/无 chip → None。"""
    if root is None:
        return None
    nodes = iter_nodes(root)
    for i, n in enumerate(nodes):
        if not (n.get("resource-id") or "").endswith("/player_lab_item_label"):
            continue
        if node_label(n) != row_label:
            continue
        for m in nodes[i + 1:]:
            if not (m.get("resource-id") or "").endswith("/player_lab_item_chips"):
                continue
            for d in m.iter("node"):
                if d is m or node_label(d) != chip_text:
                    continue
                b = parse_bounds(d.get("bounds"))
                if b:
                    return b, d
            return None
    return None


def _chip_selected(root, row_label, chip_text):
    """行 chip selected 判别 → True/False；chip 缺失或无 selected 属性 → None
    （不可判，调用方记录不强制）。"""
    hit = _playerlab_chip(root, row_label, chip_text)
    if hit is None:
        return None
    sel = hit[1].get("selected")
    if sel not in ("true", "false"):
        return None
    return sel == "true"


def _playerlab_dirty_dialog(root):
    """BACK 脏检查 AlertDialog 判据（rid 口径）→ (title, button1_bounds,
    button2_bounds)；alertTitle 文案「提示」且 button1「确定」+ button2
    「重新设置」rid 节点齐备才算在场，否则 (None, None, None)。"""
    if root is None:
        return None, None, None
    title = None
    for n in iter_nodes(root):
        if (n.get("resource-id") or "").endswith("/alertTitle") \
                and node_label(n) == "提示":
            title = node_label(n)
            break
    if title is None:
        return None, None, None

    def _btn(tail, text):
        for n in iter_nodes(root):
            if (n.get("resource-id") or "").endswith("/" + tail) \
                    and node_label(n) == text:
                b = parse_bounds(n.get("bounds"))
                if b:
                    return b
        return None

    b1, b2 = _btn("button1", "确定"), _btn("button2", "重新设置")
    if b1 is None or b2 is None:
        return None, None, None
    return title, b1, b2


def _playerlab_tap_reset(rnd, root, tag, aid):
    """tap 屏内 reset_setting「恢复默认配置」→ 等 1s 复 dump。
    → (tapped, new_root)。未找到/屏外 → UNVERIFIED(aid)，不 tap。"""
    w, h = rnd.geometry[:2] if rnd.geometry else (1280, 720)
    rb = _rid_bounds(root, "reset_setting")
    if rb is None or not _bounds_on_screen(rb, w, h):
        rnd.unverified(aid, f"reset_setting bounds={rb} 缺失/屏外，不 tap（dump 已留档）")
        return False, None
    cx, cy = center_of(rb)
    rnd.slog(f"{tag}: tap「恢复默认配置」 ({cx},{cy}) bounds={rb}")
    rnd.tap(cx, cy)
    time.sleep(1)
    ok_d, root_d, _ = rnd.dump(f"{tag}-after-reset")
    if not ok_d or root_d is None:
        rnd.unverified(aid, f"{tag}-after-reset dump 通道不可用，重置结果未复核")
        return True, None
    return True, root_d


def _playerlab_reset_check(rnd, root_r, aid):
    """「恢复默认配置」复 dump 统一判据（reset_initial / 二次 reset 共用）：
    前台仍 PlayerLabActivity 且倍速「自动」selected=true → PASS；
    前台离开 / selected=false → FAIL；selected 不可判（None：chip 缺失或无
    selected 属性）→ UNVERIFIED（默认态不可证，绝不拿「dump 可用」假 PASS）。
    调用前置：_playerlab_tap_reset 已 tap 且复 dump 成功（未 tap/复 dump
    不可用时由该 helper 记 UNVERIFIED，本函数不调用）。"""
    fg = rnd.fg_activity()
    auto_sel = _chip_selected(root_r, "倍速", "自动")
    if not act_matches(fg, PKG + "/.PlayerLabActivity"):
        rnd.record(aid, "FAIL",
                   f"「恢复默认配置」复 dump 前台离开 PlayerLabActivity: "
                   f"fg={fg or '<未知>'}（倍速「自动」selected={auto_sel}）",
                   expected=PKG + "/.PlayerLabActivity", actual=fg or "<未知>")
    elif auto_sel is False:
        rnd.record(aid, "FAIL",
                   "「恢复默认配置」后倍速「自动」selected=false"
                   "——应回默认 -1（dump 已留档）",
                   expected="倍速「自动」selected=true", actual="selected=false")
    elif auto_sel is True:
        rnd.record(aid, "PASS",
                   "「恢复默认配置」复 dump 前台仍 PlayerLabActivity"
                   "且倍速「自动」selected=true（默认起点 -1/-1/0）")
    else:
        rnd.unverified(aid,
                       f"「恢复默认配置」复 dump 前台={fg or '<未知>'} 但 dump 无"
                       "selected 判别（「自动」chip 缺失/无 selected 属性）"
                       "——默认态不可证，不假 PASS",
                       expected="倍速「自动」selected=true")


def _playerlab_cleanup(rnd):
    """幂等回 MainActivity：PlayerLab 脏对话框在场时先 tap「重新设置」关框
    （屏内门控；绝不点「确定」），再逐级 BACK（至多 5 轮）；未知前台/ dump
    不可用不发键，交 _assert_activity 裁决。"""
    for _ in range(5):
        fg = rnd.fg_activity()
        if act_matches(fg, PKG + "/.MainActivity"):
            return
        if act_matches(fg, PKG + "/.PlayerLabActivity"):
            ok, root, _ = rnd.dump("22-cleanup-check")
            if not ok or root is None:
                return
            _title, _b1, b2 = _playerlab_dirty_dialog(root)
            if b2 is not None:
                w, h = rnd.geometry[:2] if rnd.geometry else (1280, 720)
                if _bounds_on_screen(b2, w, h):
                    cx, cy = center_of(b2)
                    rnd.slog(f"22 cleanup: 脏对话框在场，tap「重新设置」 ({cx},{cy}) 关框")
                    rnd.tap(cx, cy)
                    time.sleep(1)
                    continue
                return
            rnd.key("BACK")
            time.sleep(1)
            continue
        if act_matches(fg, PKG + "/.MineActivity"):
            rnd.key("BACK")
            time.sleep(1)
            continue
        return


def step_22(rnd):
    """播放实验室（code6）：气泡「个人中心」→ MineActivity → setting_rv
    「播放实验室」→ PlayerLabActivity → 行锚点断言 → tap「恢复默认配置」
    复位默认起点 → 倍速行「开启」chip 切换（行子树限定）→ BACK 脏检查
    对话框 →「重新设置」仅关框留页 → 再「恢复默认配置」→ BACK 直接回
    MineActivity。仅写本地 PlayerLab prefs，终态回默认 -1/-1/0。
    ⚠️ 全程锚点 tap / 屏内门控，禁盲 OK/CENTER；绝不点对话框「确定」；
    不触登录/退出/其它写操作。"""
    rnd.begin(STEPS[22])
    if rnd.ensure_home("22") == "residue":
        rnd.unverified("exit_dialog_residue",
                       "取消重试（≤2 轮）后退出弹窗仍在——中止该步：不发导航按键")
        _no_new_crash(rnd, "22-player-lab-page")
        rnd.end()
        return
    time.sleep(1)
    ok, why = _enter_mine(rnd, "22")
    if not ok:
        rnd.unverified("playerlab_open", why)
        _no_new_crash(rnd, "22-player-lab-page")
        rnd.end()
        return
    entered, why, stage = _open_phase2_entry(rnd, "22-code6", ("播放实验室",),
                                             PKG + "/.PlayerLabActivity")
    if not entered:
        if stage in ("grid_empty", "tap_missed"):
            rnd.record("playerlab_open", "FAIL", why,
                       expected=PKG + "/.PlayerLabActivity",
                       actual=rnd.fg_activity() or "<未知>")
        else:
            rnd.unverified("playerlab_open", why)
        if act_matches(rnd.fg_activity(), PKG + "/.MineActivity"):
            rnd.key("BACK")
            _wait_fg(rnd, PKG + "/.MainActivity", timeout_s=3.0)
        _no_new_crash(rnd, "22-player-lab-page")
        rnd.end()
        return
    rnd.record("playerlab_open", "PASS",
               f"「播放实验室」入口达 PlayerLabActivity（fg={rnd.fg_activity() or '<未知>'}）",
               expected=PKG + "/.PlayerLabActivity")
    # 入口 dump：标题 + 两行 + 恢复默认配置锚点（静态布局，缺失=FAIL）
    ok_d, root_d, p_d = rnd.dump("22-playerlab-entry")
    if not ok_d or root_d is None:
        rnd.unverified("playerlab_rows", "22-playerlab-entry dump 通道不可用")
        rnd.unverified("playerlab_reset_initial", "入口 dump 不可用，复位未执行")
        rnd.unverified("playerlab_toggle", "入口 dump 不可用，chip 切换未执行")
        rnd.unverified("playerlab_dirty_dialog", "入口 dump 不可用，BACK 脏检查未执行")
        rnd.unverified("playerlab_dismissed", "脏对话框未触发，重新设置未执行")
        rnd.unverified("playerlab_reset", "入口 dump 不可用，二次恢复默认未执行")
        rnd.unverified("playerlab_reset_back", "入口 dump 不可用，reset 后 BACK 未执行")
        _playerlab_cleanup(rnd)
        _assert_activity(rnd, PKG + "/.MainActivity", label="BACK 回首页")
        _no_new_crash(rnd, "22-player-lab-page")
        rnd.end()
        return
    rows_ok, missing = _playerlab_rows_ok(root_d)
    if rows_ok:
        rnd.record("playerlab_rows", "PASS",
                   "player_lab_title「播放实验室」+ 行「倍速」「4K」+ reset_setting「恢复默认配置」齐备")
    elif visible_text_count(root_d) == 0:
        rnd.unverified("playerlab_rows",
                       f"dump 0 可见文本节点——无法区分「页面未上屏」与「通道失明」，不下 FAIL（{p_d}）")
    else:
        rnd.record("playerlab_rows", "FAIL",
                   f"播放实验室行锚点缺失: {missing}（{p_d}）",
                   expected="player_lab_title + 倍速/4K 行 + reset_setting",
                   actual="missing=" + "|".join(missing))
    rnd.shot("22-playerlab-entry")
    # 复位默认起点：确定性消除上次残留 prefs（已是默认时 tap 无害）
    _tapped, root_r = _playerlab_tap_reset(rnd, root_d, "22-initial-reset",
                                           "playerlab_reset_initial")
    if _tapped and root_r is not None:
        # 与二次 reset 同口径：验 fg + 「自动」selected（不可判 → UNVERIFIED）
        _playerlab_reset_check(rnd, root_r, "playerlab_reset_initial")
        root_d = root_r
    # 未 tap / 复 dump 不可用：_playerlab_tap_reset 已记 UNVERIFIED
    # 倍速行「开启」chip 切换（行子树限定，禁整页首命中串到 4K 行）
    w, h = rnd.geometry[:2] if rnd.geometry else (1280, 720)
    chip = _playerlab_chip(root_d, "倍速", "开启")
    if chip is None or not _bounds_on_screen(chip[0], w, h):
        rnd.unverified("playerlab_toggle",
                       f"倍速行「开启」chip bounds={chip[0] if chip else None} 缺失/屏外，不 tap")
        rnd.unverified("playerlab_dirty_dialog", "chip 未切换，BACK 脏检查未执行")
        rnd.unverified("playerlab_dismissed", "脏对话框未触发，重新设置未执行")
        rnd.unverified("playerlab_reset", "chip 未切换，二次恢复默认未执行")
        rnd.unverified("playerlab_reset_back", "chip 未切换，reset 后 BACK 未执行")
    else:
        cx, cy = center_of(chip[0])
        rnd.slog(f"22: tap 倍速行「开启」chip ({cx},{cy}) bounds={chip[0]}（行子树限定）")
        rnd.tap(cx, cy)
        time.sleep(0.7)
        ok_t, root_t, _ = rnd.dump("22-after-speed-on")
        if not ok_t or root_t is None:
            rnd.unverified("playerlab_toggle", "22-after-speed-on dump 通道不可用，切换未复核")
            rnd.unverified("playerlab_dirty_dialog", "切换复 dump 不可用，BACK 脏检查未执行")
            rnd.unverified("playerlab_dismissed", "脏对话框未触发，重新设置未执行")
            rnd.unverified("playerlab_reset", "切换复 dump 不可用，二次恢复默认未执行")
            rnd.unverified("playerlab_reset_back", "切换复 dump 不可用，reset 后 BACK 未执行")
        else:
            sel = _chip_selected(root_t, "倍速", "开启")
            if sel is False:
                # tap 未命中/未选中：前台仍在也不构成切换证据 -> FAIL，
                # 后续脏检查段未执行成对 UNVERIFIED（不进 BACK 轮询）
                rnd.record("playerlab_toggle", "FAIL",
                           "tap 倍速行「开启」chip 后复 dump「开启」selected=false"
                           "——chip 未选中，切换未生效（dump 已留档）",
                           expected="倍速「开启」selected=true",
                           actual="selected=false")
                rnd.unverified("playerlab_dirty_dialog", "chip 未选中，BACK 脏检查未执行")
                rnd.unverified("playerlab_dismissed", "脏对话框未触发，重新设置未执行")
                rnd.unverified("playerlab_reset", "chip 未选中，二次恢复默认未执行")
                rnd.unverified("playerlab_reset_back", "chip 未选中，reset 后 BACK 未执行")
            elif not act_matches(rnd.fg_activity(), PKG + "/.PlayerLabActivity"):
                rnd.record("playerlab_toggle", "FAIL",
                           f"tap 倍速行「开启」chip 后前台离开 PlayerLabActivity: "
                           f"fg={rnd.fg_activity() or '<未知>'}",
                           expected=PKG + "/.PlayerLabActivity",
                           actual=rnd.fg_activity() or "<未知>")
                rnd.unverified("playerlab_dirty_dialog", "切换后前台已离开 PlayerLabActivity，BACK 脏检查未执行")
                rnd.unverified("playerlab_dismissed", "切换后前台已离开 PlayerLabActivity，重新设置未执行")
                rnd.unverified("playerlab_reset", "切换后前台已离开 PlayerLabActivity，二次恢复默认未执行")
                rnd.unverified("playerlab_reset_back", "切换后前台已离开 PlayerLabActivity，reset 后 BACK 未执行")
                _playerlab_cleanup(rnd)
                _assert_activity(rnd, PKG + "/.MainActivity", label="BACK 回首页")
                _no_new_crash(rnd, "22-player-lab-page")
                rnd.end()
                return
            elif sel is None:
                # dump 无 selected 判别：不假 PASS，记 UNVERIFIED；
                # 仍进 BACK 轮询以脏对话框作间接证据
                rnd.unverified("playerlab_toggle",
                               "tap 倍速行「开启」chip 后前台仍 PlayerLabActivity"
                               "但 dump 无 selected 判别（「开启」chip 缺失/无 selected 属性）"
                               "——切换未复核，不假 PASS",
                               expected="倍速「开启」selected=true")
            else:
                rnd.record("playerlab_toggle", "PASS",
                           "tap 倍速行「开启」chip 后前台仍 PlayerLabActivity"
                           f"且倍速「开启」selected={sel}")
            if sel is not False:
                # BACK → 有界轮询脏检查对话框
                rnd.key("BACK")
                dialog, last_dump_ok = None, False
                deadline = time.time() + PLAYERLAB_DIALOG_WAIT_S
                while time.time() < deadline:
                    ok_g, root_g, _ = rnd.dump("22-dirty-dialog-poll")
                    if not ok_g or root_g is None:
                        # 单次 dump 失败不 break：继续轮询至 deadline（首轮成功
                        # 后失败不得误 FAIL）；仅全程无成功 dump -> 下方 UNVERIFIED
                        time.sleep(PLAYERLAB_DIALOG_POLL_S)
                        continue
                    last_dump_ok = True
                    title, b1, b2 = _playerlab_dirty_dialog(root_g)
                    if title is not None:
                        dialog = (title, b1, b2)
                        break
                    if not act_matches(rnd.fg_activity(), PKG + "/.PlayerLabActivity"):
                        break  # 已退出且无对话框 → 轮询无意义
                    time.sleep(PLAYERLAB_DIALOG_POLL_S)
                if dialog is not None:
                    rnd.record("playerlab_dirty_dialog", "PASS",
                               f"BACK 后脏检查 AlertDialog 在场: alertTitle={dialog[0]!r} + "
                               "button1「确定」/button2「重新设置」")
                    rnd.shot("22-dirty-dialog")
                    # 「重新设置」仅关框留页（button2 屏内门控）
                    if not _bounds_on_screen(dialog[2], w, h):
                        rnd.unverified("playerlab_dismissed",
                                       f"button2「重新设置」bounds={dialog[2]} 屏外，不 tap——对话框未关")
                        rnd.unverified("playerlab_reset", "对话框未关，二次恢复默认未执行")
                        rnd.unverified("playerlab_reset_back", "对话框未关，reset 后 BACK 未执行")
                    else:
                        cx2, cy2 = center_of(dialog[2])
                        rnd.slog(f"22: tap「重新设置」(button2) ({cx2},{cy2}) 仅关框留页")
                        rnd.tap(cx2, cy2)
                        if not _wait_fg(rnd, PKG + "/.PlayerLabActivity", timeout_s=5.0):
                            rnd.unverified("playerlab_dismissed",
                                           f"tap「重新设置」后 5s 内未留 PlayerLabActivity: "
                                           f"fg={rnd.fg_activity() or '<未知>'}——关框结果不可判")
                            rnd.unverified("playerlab_reset", "重新设置后前台不符，二次恢复默认未执行")
                            rnd.unverified("playerlab_reset_back", "重新设置后前台不符，reset 后 BACK 未执行")
                        else:
                            # 短轮询复 dump（≤3 次/约 ≤2s，首次无对话框即停）
                            # 避动画竞态单 dump 误判；用最后一次成功 dump 裁决
                            _last_ok_k, root_k = False, None
                            for _try_k in range(3):
                                ok_k, root_k_try, _p_k = rnd.dump("22-after-resetting")
                                if ok_k and root_k_try is not None:
                                    _last_ok_k, root_k = True, root_k_try
                                    if _playerlab_dirty_dialog(root_k)[0] is None:
                                        break
                                if _try_k < 2:
                                    time.sleep(PLAYERLAB_DIALOG_POLL_S)
                            if not _last_ok_k:
                                rnd.unverified("playerlab_dismissed",
                                               "重新设置后复 dump 通道不可用——对话框消失未复核")
                                rnd.unverified("playerlab_reset", "复 dump 不可用，二次恢复默认未执行")
                                rnd.unverified("playerlab_reset_back", "复 dump 不可用，reset 后 BACK 未执行")
                            elif _playerlab_dirty_dialog(root_k)[0] is not None:
                                # 对话框仍在场：绝不拿遮挡旧态假 PASS。
                                rnd.record("playerlab_dismissed", "FAIL",
                                           f"tap「重新设置」后短轮询复 dump 对话框仍在场"
                                           f"（alertTitle={_playerlab_dirty_dialog(root_k)[0]!r}）——关框未生效",
                                           expected="复 dump 对话框消失",
                                           actual=f"alertTitle={_playerlab_dirty_dialog(root_k)[0]!r}")
                                rnd.unverified("playerlab_reset", "对话框仍在场，二次恢复默认未执行")
                                rnd.unverified("playerlab_reset_back", "对话框仍在场，reset 后 BACK 未执行")
                            else:
                                rnd.record("playerlab_dismissed", "PASS",
                                           "「重新设置」后对话框已消失且前台仍 PlayerLabActivity（仅关框留页）")
                                _t2, root_r2 = _playerlab_tap_reset(
                                    rnd, root_k, "22-reset", "playerlab_reset")
                                if _t2 and root_r2 is not None:
                                    # 与 reset_initial 同口径：验 fg + 「自动」selected
                                    _playerlab_reset_check(rnd, root_r2, "playerlab_reset")
                                    # reset 回进入快照 → BACK 应直接回 Mine（无对话框）
                                    rnd.key("BACK")
                                    if _wait_fg(rnd, PKG + "/.MineActivity", timeout_s=5.0):
                                        ok_b, root_b, _ = rnd.dump("22-back-to-mine")
                                        if not ok_b or root_b is None:
                                            rnd.unverified("playerlab_reset_back",
                                                           "reset 后 BACK 前台已回 MineActivity 但复 dump 通道不可用"
                                                           "——无对话框未复核，不假 PASS")
                                        elif _playerlab_dirty_dialog(root_b)[0] is not None:
                                            rnd.record("playerlab_reset_back", "FAIL",
                                                       "reset 后 BACK 前台 MineActivity 但复 dump 仍见脏检查对话框",
                                                       expected="MineActivity 且无脏检查对话框",
                                                       actual="dialog_present")
                                        else:
                                            rnd.record("playerlab_reset_back", "PASS",
                                                       "reset 后 BACK 直接回 MineActivity（无脏检查对话框）")
                                    else:
                                        ok_b, root_b, _ = rnd.dump("22-back-to-mine")
                                        if ok_b and root_b is not None \
                                                and _playerlab_dirty_dialog(root_b)[0] is not None:
                                            rnd.record("playerlab_reset_back", "FAIL",
                                                       "reset 后 BACK 仍弹脏检查对话框（前台未回 Mine）"
                                                       "——reset 应回到进入快照",
                                                       expected=PKG + "/.MineActivity（无对话框）",
                                                       actual=rnd.fg_activity() or "<未知>")
                                        else:
                                            rnd.record("playerlab_reset_back", "FAIL",
                                                       f"reset 后 BACK 5s 内未回 MineActivity: "
                                                       f"fg={rnd.fg_activity() or '<未知>'}",
                                                       expected=PKG + "/.MineActivity",
                                                       actual=rnd.fg_activity() or "<未知>")
                                else:
                                    # _t2=False / root_r2=None：_playerlab_tap_reset
                                    # 已记 playerlab_reset UNVERIFIED；补记 reset_back
                                    rnd.unverified("playerlab_reset_back",
                                                   "二次「恢复默认配置」未执行/复 dump 不可用，reset 后 BACK 未执行")
                elif not last_dump_ok:
                    rnd.unverified("playerlab_dirty_dialog",
                                   f"BACK 后 {PLAYERLAB_DIALOG_WAIT_S:.0f}s 内 dump 通道不可用"
                                   "——对话框存在性未执行")
                    rnd.unverified("playerlab_dismissed", "脏对话框未核实，重新设置未执行")
                    rnd.unverified("playerlab_reset", "脏对话框未核实，二次恢复默认未执行")
                    rnd.unverified("playerlab_reset_back", "脏对话框未核实，reset 后 BACK 未执行")
                else:
                    rnd.record("playerlab_dirty_dialog", "FAIL",
                               f"tap「开启」后 BACK {PLAYERLAB_DIALOG_WAIT_S:.0f}s 内未弹脏检查对话框"
                               f"（前台={rnd.fg_activity() or '<未知>'}；dump 已留档）",
                               expected="alertTitle「提示」+ button1「确定」/button2「重新设置」",
                               actual="dialog_missing")
                    rnd.unverified("playerlab_dismissed", "脏对话框未弹出，重新设置未执行")
                    rnd.unverified("playerlab_reset", "脏对话框未弹出，二次恢复默认未执行")
                    rnd.unverified("playerlab_reset_back", "脏对话框未弹出，reset 后 BACK 未执行")
    _playerlab_cleanup(rnd)
    _assert_activity(rnd, PKG + "/.MainActivity", label="BACK 回首页")
    _no_new_crash(rnd, "22-player-lab-page")
    rnd.end()


# ------------------------------------------------------------------ step 23（WatchLaterActivity 直启）
# 源码口径（WatchLaterActivity/activity_watch_later.xml/view_page_state.xml +
# strings_watch_later.xml + WatchLaterLogic）：标题 watch_later_title「稍后再看」
# + watch_later_grid 4 列卡片（item_watch_later_card: card_root/tv_title）+
# 页级状态覆盖层 state_view/state_progress/state_text/retry_button。
# 首屏 loading（showState progress，无文案）→ 成功有卡 hideState 出列表 /
# 空 showEmpty（已登录 no_watch_later_data「什么都没有哦~可在手机上添加」 /
# 未登录 not_login_watch_later「登录后查看你的稍后再看内容」）/ 首屏失败
# showState(..., load_failed「加载失败：%1$s」, retry)。uiautomator 排除 GONE
# 子树：state_view/retry_button 在场 ⇔ 可见。Mine 容器 container_watch_later
# 仅 TvAuthStore.isValid()（access_key）时请求且 count>0 才渲染（round-023
# §1.1 实测：仅 web cookie 时容器 GONE），故本步页面级直启、不证入口可达性。
WATCHLATER_WAIT_S = float(os.environ.get("E2E_WATCHLATER_WAIT", "10"))
WATCHLATER_POLL_S = float(os.environ.get("E2E_WATCHLATER_POLL", "1.0"))
# 标题有界轮询（env E2E_WATCHLATER_TITLE_WAIT/E2E_WATCHLATER_TITLE_POLL）：
# 直启后首 dump 可能落在标题渲染前，单次缺失不得直接 FAIL。
STEP23_TITLE_WAIT_S = float(os.environ.get("E2E_WATCHLATER_TITLE_WAIT", "3"))
STEP23_TITLE_POLL_S = float(os.environ.get("E2E_WATCHLATER_TITLE_POLL", "0.5"))
WATCHLATER_EMPTY_TEXTS = ("什么都没有哦~可在手机上添加", "登录后查看你的稍后再看内容")


def _watchlater_state(root):
    """WatchLaterActivity 页级状态 → (kind, detail)：
    list=card_root 在场且 ≥1 个 tv_title 非空文案；empty=state_text 命中
    no_watch_later_data / not_login_watch_later；error=retry_button 在场且
    state_text 含「加载失败」；loading=state_view/state_progress 在场；
    其余（root=None / 无任何状态证据）→ unknown（证据不足，不假判终态）。"""
    if root is None:
        return "unknown", "root=None"
    has_card = _has_rid(root, "card_root")
    has_title = any(node_label(n) and (n.get("resource-id") or "").endswith("/tv_title")
                    for n in iter_nodes(root))
    if has_card and has_title:
        return "list", "card_root + tv_title 在场"
    state_text = ""
    for n in iter_nodes(root):
        if (n.get("resource-id") or "").endswith("/state_text"):
            state_text = node_label(n)
            break
    if state_text in WATCHLATER_EMPTY_TEXTS or any(t in state_text for t in WATCHLATER_EMPTY_TEXTS):
        return "empty", f"state_text={state_text!r}"
    if _has_rid(root, "retry_button") and "加载失败" in state_text:
        return "error", f"retry_button + state_text={state_text!r}"
    if _has_rid(root, "state_progress") or _has_rid(root, "state_view"):
        return "loading", f"state_text={state_text!r}"
    return "unknown", f"state_text={state_text!r} has_card={has_card} has_title={has_title}"


# ------------------------------------------------------------------ step 24（HelpFeedback type1/type3）
# 源码口径（HelpFeedbackActivity/HelpPageLogic + help_feedback_pane.xml +
# help_kefu_pane.xml + strings_help.xml + round-025 type1-recheck 实测）：
# type1（快捷反馈）：help_feedback_grid 2 行×3 列 LinearLayout 动态建 6 分类
# （HelpPageLogic.feedbackCategories 逐字：播放卡顿/音画不同步/黑屏 花屏/
# 频繁加载失败/闪退、设备响应慢/无法播放；子项 width=0+weight=1 均分，
# round-024 修复前 GridLayout 列权重 spec 全零宽已弃用——本步逐分类验宽>0）+
# help_feedback_doc（HtmlCompat 渲染 short_feedback_docs）+ 双 QR
# help_feedback_qr_left/right（标题 反馈QQ群/微信公众号）；点另一分类 doc
# 应切换（round-025：播放卡顿→音画不同步文案不同）。
# type3（联系客服）：help_kefu_title + help_kefu_qr + help_kefu_qr_text
# 「扫码反馈问题」+ help_kefu_device_info 4 行（HelpPageLogic.deviceInfoLines：
# 设备型号：/设备ID：/MID：/当前版本：，全角冒号）。tabs 来自服务端
# help_self，文案缺失/不同 ≠ 页面坏 → tab 缺失记 UNVERIFIED。
HELP_FEEDBACK_CATEGORIES = ("播放卡顿", "音画不同步", "黑屏 花屏",
                            "频繁加载失败", "闪退、设备响应慢", "无法播放")
HELP_KEFU_DEVICE_LABELS = ("设备型号：", "设备ID：", "MID：", "当前版本：")


def _find_text_on_screen(root, text, w, h, rid_tail=None):
    """文案精确等于 text 且 bounds 完全屏内的节点 → (bounds, node) 或 None。
    rid_tail 给定时只认该 rid 末段节点（tab 认 help_tab_title，防正文同名
    文案串位）。"""
    if root is None:
        return None
    for n in iter_nodes(root):
        if rid_tail and not (n.get("resource-id") or "").endswith("/" + rid_tail):
            continue
        if node_label(n) != text:
            continue
        b = parse_bounds(n.get("bounds"))
        if b and _bounds_on_screen(b, w, h):
            return b, n
    return None


def _feedback_category_hits(root, w, h):
    """6 分类文案精确命中 → {label: bounds|None}（文案在场但 bounds 解析
    失败/零宽 → None；完全缺席 → 不入 dict）。供 type1 逐项宽>0 判据。"""
    hits = {}
    if root is None:
        return hits
    for label in HELP_FEEDBACK_CATEGORIES:
        for n in iter_nodes(root):
            if node_label(n) == label:
                hits[label] = parse_bounds(n.get("bounds"))
                break
    return hits


def _feedback_doc_text(root):
    """help_feedback_doc 节点文案；节点缺席 → None（区域缺失）；在场但
    无文案 → ""（区域在场内容未载）。"""
    if root is None:
        return None
    for n in iter_nodes(root):
        if (n.get("resource-id") or "").endswith("/help_feedback_doc"):
            return node_label(n)
    return None


def _is_placeholder_doc(text):
    """doc 文本是否为占位/空：None（区域缺失由调用方另判）、"" 或
    help_feedback_doc_empty 逐字占位——占位不是真实引导文案，绝不算 PASS。"""
    return text is None or text == "" or text == HELP_DOC_EMPTY_TEXT


def _poll_feedback_doc(rnd, tag, timeout_s, poll_s, initial_root=None, accept=None):
    """有界轮询 dump 直到 accept(root, doc_text) 为 True 或超时。
    accept=None 时默认：doc 非占位/非空。initial_root 给定时先验它，
    命中即返回不额外 dump；否则立即 dump、未命中按 poll_s 重 dump。
    返回 (dump_ok_any, last_root, last_doc)：last_root 为最后一次成功
    dump 的 root（无成功 dump → None）；dump_ok_any=任一成功 dump。"""
    if accept is None:
        accept = lambda _root, doc: not _is_placeholder_doc(doc)
    deadline = time.time() + timeout_s
    root = initial_root
    dump_ok_any = root is not None
    if root is not None and accept(root, _feedback_doc_text(root)):
        return True, root, _feedback_doc_text(root)
    while True:
        ok_d, root_d, _ = rnd.dump(tag)
        if ok_d and root_d is not None:
            dump_ok_any = True
            root = root_d
            if accept(root, _feedback_doc_text(root)):
                break
        if time.time() >= deadline:
            break
        time.sleep(poll_s)
    return dump_ok_any, root, (_feedback_doc_text(root) if root is not None else None)


# type3 ScrollView 滚动（env E2E_KEFU_SCROLL_MAX 覆盖）：首屏 QR 占满
# 319..619、qr_text 仅露 4px、device_info 在折叠线下（round-024
# 15-help-kefu.xml 实证），须 swipe 上滚复 dump 直到锚点屏内。
KEFU_SCROLL_MAX = int(os.environ.get("E2E_KEFU_SCROLL_MAX", "6"))
# 可见性阈值：bounds 完全屏内且宽高均 ≥16px（4px 残片/零宽不算可见）。
KEFU_MIN_VISIBLE_PX = 16


def _kefu_visible(root, tail, w=None, h=None):
    """rid 末段节点存在且 bounds 完全屏内（w/h 给定时）且宽高 ≥
    KEFU_MIN_VISIBLE_PX → 节点或 None。"""
    if root is None:
        return None
    for n in iter_nodes(root):
        if not (n.get("resource-id") or "").endswith("/" + tail):
            continue
        b = parse_bounds(n.get("bounds"))
        if b and b[2] - b[0] >= KEFU_MIN_VISIBLE_PX and b[3] - b[1] >= KEFU_MIN_VISIBLE_PX \
                and (w is None or _bounds_on_screen(b, w, h)):
            return n
    return None


def _kefu_missing(root, w=None, h=None):
    """type3 锚点缺失清单（可见性口径）：help_kefu_qr_text「扫码反馈问题」
    + help_kefu_qr 须 bounds 完全屏内且宽高 ≥KEFU_MIN_VISIBLE_PX；
    help_kefu_device_info 同样须屏内可见且文案含 4 设备标签。仅在场
    （如首屏 4px 残片 / 折叠线下节点）一律算缺失。root=None → 全部缺失。"""
    if root is None:
        return ["help_kefu_qr_text", "help_kefu_device_info", "help_kefu_qr"] + list(HELP_KEFU_DEVICE_LABELS)
    missing = []
    qr_text_node = _kefu_visible(root, "help_kefu_qr_text", w, h)
    if qr_text_node is None or node_label(qr_text_node) != "扫码反馈问题":
        missing.append("help_kefu_qr_text:扫码反馈问题")
    device_node = _kefu_visible(root, "help_kefu_device_info", w, h)
    if device_node is None:
        missing.append("help_kefu_device_info")
    else:
        device_text = node_label(device_node)
        for lab in HELP_KEFU_DEVICE_LABELS:
            if lab not in device_text:
                missing.append(f"device_info:{lab}")
    if _kefu_visible(root, "help_kefu_qr", w, h) is None:
        missing.append("help_kefu_qr")
    return missing


def _kefu_scroll_needed(root, w, h):
    """缺失是否为可见性问题（节点屏外/残片/缺席）：是才值得 swipe 复
    dump；设备节点已屏内可见但 4 标签文案不全时滚动无用，直接 FAIL。"""
    return (_kefu_visible(root, "help_kefu_qr_text", w, h) is None
            or _kefu_visible(root, "help_kefu_device_info", w, h) is None
            or _kefu_visible(root, "help_kefu_qr", w, h) is None)


def step_23(rnd):
    """稍后再看页面级直启：`am start -W -n PKG/.WatchLaterActivity`（不带
    `-S`；Mine 容器需 access_key 数据才渲染，见上方口径注释——直启仅证
    页面本体，入口可达性不在本步判据内）。≤5s 轮询前台 → dump 断言标题
    「稍后再看」→ 有界轮询（默认 ≤10s）页级状态终态（列表/空/错误+重试，
    超时仍 loading/未知 → UNVERIFIED）→ 截图 → BACK 回 MainActivity
    （未达则 ensure_home 冷启动归位）。标题有界轮询 ≤3s（env 可覆盖），
    全程不点卡片、不点重试（不触发播放/重载写操作）。"""
    rnd.begin(STEPS[23])
    if rnd.ensure_home("23") == "residue":
        rnd.unverified("exit_dialog_residue",
                       "取消重试（≤2 轮）后退出弹窗仍在——中止该步：不发导航按键")
        _no_new_crash(rnd, "23-watch-later-page")
        rnd.end()
        return
    time.sleep(1)
    rnd.slog("稍后再看页面级直启（am start -W，不清数据）；Mine 容器需 access_key"
             " 数据才渲染，直启仅证页面本体")
    r = rnd.dev.shr(f"am start -W -n {PKG}/.WatchLaterActivity", timeout=30)
    if not r.ok:
        rnd.unverified("watchlater_open",
                       f"am start WatchLaterActivity 失败 rc={r.rc} timed_out={r.timed_out}")
        rnd.unverified("watchlater_state", "直启失败，状态终态未执行")
        rnd.unverified("watchlater_back", "直启失败，BACK 回首页未执行")
        _no_new_crash(rnd, "23-watch-later-page")
        rnd.end()
        return
    if not _wait_fg(rnd, PKG + "/.WatchLaterActivity", timeout_s=5.0):
        rnd.record("watchlater_open", "FAIL",
                   f"am start 后 5s 内未达 WatchLaterActivity: fg={rnd.fg_activity() or '<未知>'}",
                   expected=PKG + "/.WatchLaterActivity", actual=rnd.fg_activity() or "<未知>")
        rnd.unverified("watchlater_state", "前台未达 WatchLaterActivity，状态终态未执行")
        rnd.unverified("watchlater_back", "前台未达 WatchLaterActivity，BACK 回首页未执行")
        _no_new_crash(rnd, "23-watch-later-page")
        rnd.end()
        return
    # 标题有界轮询（≤STEP23_TITLE_WAIT_S）：首 dump 落在标题渲染前时
    # 重 dump 复核，耗尽仍缺失才 FAIL（单次缺失不得直接判失败）。
    root = None
    saw_dump = False
    title_hit = False
    title_deadline = time.time() + STEP23_TITLE_WAIT_S
    while True:
        ok_d, root_d, _ = rnd.dump("23-watch-later-open")
        if ok_d and root_d is not None:
            saw_dump = True
            root = root_d
            if any(node_label(n) == "稍后再看"
                   and (n.get("resource-id") or "").endswith("/watch_later_title")
                   for n in iter_nodes(root_d)):
                title_hit = True
                break
        if time.time() >= title_deadline:
            break
        time.sleep(STEP23_TITLE_POLL_S)
    if title_hit:
        rnd.record("watchlater_open", "PASS",
                   "前台 WatchLaterActivity + watch_later_title「稍后再看」在场")
    elif not saw_dump:
        rnd.unverified("watchlater_open", "23-watch-later-open dump 通道不可用，标题未核对")
    else:
        rnd.record("watchlater_open", "FAIL",
                   f"前台 WatchLaterActivity 但 {STEP23_TITLE_WAIT_S:.0f}s 轮询内 dump 无"
                   " watch_later_title「稍后再看」（dump 已留档）",
                   expected="watch_later_title=稍后再看", actual="title_missing")
    # 状态终态有界轮询：标题轮询的最后成功 dump 先复用，避免重复 dump。
    kind, detail = None, ""
    first = saw_dump
    deadline = time.time() + WATCHLATER_WAIT_S
    while time.time() < deadline:
        if first:
            first = False
        else:
            ok_d, root, _ = rnd.dump("23-watch-later-state")
            if not ok_d or root is None:
                time.sleep(WATCHLATER_POLL_S)
                continue
            saw_dump = True
        kind, detail = _watchlater_state(root)
        if kind in ("list", "empty", "error"):
            break
        time.sleep(WATCHLATER_POLL_S)
    if kind in ("list", "empty", "error"):
        rnd.record("watchlater_state", "PASS", f"终态 kind={kind}：{detail}")
    elif not saw_dump:
        rnd.unverified("watchlater_state",
                       f"{WATCHLATER_WAIT_S:.0f}s 轮询内 dump 通道不可用，状态终态未执行")
    else:
        rnd.unverified("watchlater_state",
                       f"{WATCHLATER_WAIT_S:.0f}s 轮询耗尽仍 {kind}（{detail}）"
                       "——超时不假 PASS（dump 已留档）")
    rnd.shot("23-watch-later")
    rnd.key("BACK")
    if _wait_fg(rnd, PKG + "/.MainActivity", timeout_s=3.0):
        rnd.record("watchlater_back", "PASS", "BACK 后 ≤3s 回 MainActivity")
    else:
        rnd.ensure_home("23-back")
        if act_matches(rnd.fg_activity(), PKG + "/.MainActivity"):
            rnd.record("watchlater_back", "PASS", "BACK 未达，ensure_home 冷启动归位 MainActivity")
        else:
            rnd.record("watchlater_back", "FAIL",
                       f"BACK + ensure_home 后仍未回 MainActivity: fg={rnd.fg_activity() or '<未知>'}",
                       expected=PKG + "/.MainActivity", actual=rnd.fg_activity() or "<未知>")
    _no_new_crash(rnd, "23-watch-later-page")
    rnd.end()


def _help24_back_to_main(rnd):
    """Help → Mine → Main 两段 BACK（≤3s/段）；未达则 ensure_home 归位。
    仅导航清理，不记断言（type 断言已在各段记录）。"""
    rnd.key("BACK")
    _wait_fg(rnd, PKG + "/.MineActivity", timeout_s=3.0)
    rnd.key("BACK")
    if not _wait_fg(rnd, PKG + "/.MainActivity", timeout_s=3.0):
        rnd.ensure_home("24-back")


# ------------------------------------------------------------------ step 25（Mine Cookie 登录态数据）
# 源码/实测口径（MineActivity.loadData/applyAccountInfo/applyVipBar +
# view_person_center_account.xml/activity_mine.xml/item_setting.xml +
# round-028 mine-supplement dumps）：
# - info_bar 初态 INVISIBLE，服务端 myinfo 到达后 showInfoBar() VISIBLE；
#   tv_uid 文案 = strings.mine_uid「UID %1$s」仅 info.mid>0 时写入
#   （兜底 mid<=0 时裸「UID」——数据未生效判据）；name/tv_level 同步到达。
# - vip_bar 初态 invisible（仍占布局、bounds 恒 [800,29][1152,323]），
#   combine.personalCard 非空才 VISIBLE；uiautomator 仅排除 GONE 子树
#   （INVISIBLE 仍在 dump）→ 仅 bounds 屏内会把 INVISIBLE 误判 PASS。
#   vip_buy_btn 布局无默认 text，仅 applyVipBar 成功（shouldShowVipBar +
#   vipBuyText 非空）才 set「立即开通」/「立即续费」→ 可见判据 =
#   vip_bar 屏内 且 vip_buy_btn 文案非空（不硬编码具体开通/续费文案）。
# - container_watch_later 初态 GONE，非空数据才 VISIBLE（GONE 即不在 dump，
#   在场+屏内 ⇔ 可见）；tap 父容器中心 → WatchLaterActivity。
# - container_favorite_v2 初态 GONE，收藏夹 API Σmedia_count>0 才 VISIBLE
#   （round-032 fav-recheck-mine.xml 实测 bounds [128,366][448,551]、子项
#   favorite_title_v2「我的收藏」[168,417][294,465]，clickable=true）；
#   在场+屏内+子文案「我的收藏」⇔ 可见；tap 父容器中心 → FavActivity
#   （Manifest .FavActivity；round-032 实测 tv_page_title「历史/收藏」+
#   tv_folder_title「默认收藏夹」/tv_folder_count「72 个内容」+ 9 夹列表）。
#   该账号有收藏（folders=9/totalMedia=95）→ 期望 PASS；容器缺席（GONE）
#   可能无收藏（Σmedia_count==0 / 0 收藏）、收藏 API 加载失败、nav 无 mid
#   或未加载完 → mine_cookie_favorite_container UNVERIFIED 且跳过点击，
#   不假 FAIL（缺席≠数据 0 唯一解释）；容器在场但屏外/标题异常 → FAIL。
# - 版本升级副文案 tv_prompt（item_setting）= setting_upgrade_newest
#   「已是最新版本」/ setting_need_upgrade「有新版本」，位于 setting_rv
#   可能屏外 → 滚动复 dump 仍缺失记 UNVERIFIED（可选断言，不假 FAIL）。
MINE_COOKIE_WAIT_S = float(os.environ.get("E2E_MINE_COOKIE_WAIT", "6"))
MINE_COOKIE_POLL_S = float(os.environ.get("E2E_MINE_COOKIE_POLL", "1.0"))
# 收藏容器单独有界等待（readiness 只等 info/vip/watchlater，收藏 API 异步
# 到达可能晚于三件套）：缺席时复 dump 至多 E2E_MINE_FAVORITE_WAIT 秒。
MINE_FAVORITE_WAIT_S = float(os.environ.get("E2E_MINE_FAVORITE_WAIT", "6.0"))
# FavActivity 收藏夹列表有界等待：loadFolders 需 fetchNav→fetchFavFolders
# 两跳异步才渲染 tv_folder_title，固定 sleep 单次 dump 在慢网络下假 FAIL。
# 轮询至 _mine_fav_page_ok 或超时；超时且 histfav_state_text 在场（空/错误
# 态）→ UNVERIFIED，超时且无状态文案 → FAIL。
FAV_PAGE_WAIT_S = float(os.environ.get("E2E_FAV_PAGE_WAIT", "9"))
FAV_PAGE_POLL_S = float(os.environ.get("E2E_FAV_PAGE_POLL", "1.0"))
MINE_COOKIE_UID_RE = re.compile(r"UID\s*\d+")
MINE_COOKIE_UPGRADE_PROMPTS = ("已是最新版本", "有新版本")


def _rid_node(root, tail):
    """首个 resource-id 末段 == tail 的节点；root=None → None。"""
    if root is None:
        return None
    for n in iter_nodes(root):
        if (n.get("resource-id") or "").endswith("/" + tail):
            return n
    return None


def _mine_uid_text(root):
    """tv_uid 节点文案；节点缺席 → None。"""
    n = _rid_node(root, "tv_uid")
    return node_label(n) if n is not None else None


def _mine_vip_buy_text(root):
    """vip_buy_btn 文案；节点缺席 → None。布局无默认 text，仅 applyVipBar
    成功（MineActivity:488-493，shouldShowVipBar + vipBuyText 非空）才写入
    「立即开通」/「立即续费」——INVISIBLE 初态时文案为空。"""
    n = _rid_node(root, "vip_buy_btn")
    return node_label(n) if n is not None else None


def _mine_vip_ready(root, w, h):
    """vip_bar 可见判据：vip_bar bounds 完全屏内 且 vip_buy_btn 文案非空。
    仅 bounds 会把初态 INVISIBLE（仍占布局、bounds 恒屏内、uiautomator 仅
    排除 GONE）误判为可见；buy 文本非空是 applyVipBar 成功（VISIBLE）的
    dump 可见证据。"""
    return (_any_rid_on_screen(root, "vip_bar", w, h)
            and bool(_mine_vip_buy_text(root)))


def _mine_cookie_ready(root, w, h):
    """Mine Cookie 数据三件套就绪：info_bar 屏内 + tv_uid 含数字 +
    vip_bar 可见（屏内且 vip_buy_btn 文案非空，见 _mine_vip_ready）+
    container_watch_later 屏内（有界轮询停止条件）。"""
    if root is None:
        return False
    uid = _mine_uid_text(root)
    return (_any_rid_on_screen(root, "info_bar", w, h)
            and bool(uid and MINE_COOKIE_UID_RE.search(uid))
            and _mine_vip_ready(root, w, h)
            and _any_rid_on_screen(root, "container_watch_later", w, h))


def _mine_favorite_status(root, w, h):
    """container_favorite_v2 状态 → (state, node, bounds, title_text)：
    ok=容器 bounds 完全屏内 且 favorite_title_v2 文案精确「我的收藏」且
    其 bounds 完全屏内（round-032 实测 [128,366][448,551] /
    [168,417][294,465]）；absent=容器节点缺席（GONE，可能 Σmedia_count
    ==0/无收藏、收藏 API 加载失败、nav 无 mid 或未加载完，调用方记
    UNVERIFIED 跳过点击）；invalid=容器在场但 bounds
    非法/屏外或标题文案/屏内判据不满足（调用方记 FAIL，不 tap）。"""
    if root is None:
        return "absent", None, None, None
    node = _rid_node(root, "container_favorite_v2")
    if node is None:
        return "absent", None, None, None
    bounds = parse_bounds(node.get("bounds"))
    title = _rid_node(root, "favorite_title_v2")
    title_text = node_label(title) if title is not None else None
    title_bounds = parse_bounds(title.get("bounds")) if title is not None else None
    if (bounds and _bounds_on_screen(bounds, w, h) and title_text == "我的收藏"
            and title_bounds and _bounds_on_screen(title_bounds, w, h)):
        return "ok", node, bounds, title_text
    return "invalid", node, bounds, title_text


def _mine_fav_page_ok(root, w, h):
    """FavActivity 收藏页锚点 → (ok, detail)：tv_page_title 文案精确
    「历史/收藏」且完全屏内 **且** 至少一个 tv_folder_title 非空文案且
    完全屏内（round-032：默认收藏夹/72 个内容 + 9 夹；不硬编码具体夹名/
    计数——账号夹名随数据变，列表已渲染才是判据）。仅左栏 tab「我的收藏」
    不算列表证据。root=None → (False, ...)（调用方按 dump 不可用降
    UNVERIFIED）。"""
    if root is None:
        return False, "root=None"
    title_ok = False
    for n in iter_nodes(root):
        if (n.get("resource-id") or "").endswith("/tv_page_title"):
            title_ok = (node_label(n) == "历史/收藏"
                        and _bounds_on_screen(parse_bounds(n.get("bounds")), w, h))
            break
    folder_text = None
    for n in iter_nodes(root):
        if (n.get("resource-id") or "").endswith("/tv_folder_title"):
            if node_label(n) and _bounds_on_screen(parse_bounds(n.get("bounds")), w, h):
                folder_text = node_label(n)
                break
    if title_ok and folder_text:
        return True, f"tv_page_title=历史/收藏 + tv_folder_title={folder_text!r} 屏内"
    return False, f"title_ok={title_ok} folder_title={folder_text!r}"


def _mine_fav_state_present(root):
    """histfav_state_text 在场 → True。初态 visibility=gone（uiautomator
    排除 GONE 子树），仅 HistFavBase.showState（空列表/错误态）置
    VISIBLE——在场即空/错误状态层已渲染，无夹列表不可据此判 FAIL。"""
    return _rid_node(root, "histfav_state_text") is not None


def _mine_upgrade_prompt(root):
    """tv_prompt 节点命中「已是最新版本」/「有新版本」→ 文案；否则 None。"""
    n = _rid_node(root, "tv_prompt")
    if n is None:
        return None
    text = node_label(n)
    return text if text in MINE_COOKIE_UPGRADE_PROMPTS else None


def _mine25_to_main(rnd):
    """清理回 MainActivity：BACK ≤3s，未达则 ensure_home 冷启动归位。"""
    rnd.key("BACK")
    if not _wait_fg(rnd, PKG + "/.MainActivity", timeout_s=3.0):
        rnd.ensure_home("25-back")


def step_25(rnd):
    """Mine Cookie 登录态数据：气泡「个人中心」→ MineActivity → 有界轮询
    （≤6s）info_bar（tv_uid 含数字）/vip_bar/container_watch_later 屏内就绪
    → 收藏容器单独有界复 dump（≤6s）→ 断言 info/vip/收藏容器/
    稍后再看容器 + 截图 → 收藏容器在场时 tap 屏内 container_favorite_v2
    → ≤5s 前台 FavActivity → 有界轮询 dump（≤FAV_PAGE_WAIT_S，每
    FAV_PAGE_POLL_S）收藏页锚点至 _mine_fav_page_ok（超时且
    histfav_state_text 在场→UNVERIFIED、无状态文案→FAIL）→ 截图 → BACK 回 Mine
    （缺席（可能无收藏/加载失败/未完成）UNVERIFIED 跳过点击，屏外/异常=FAIL）→ 复 dump 取
    container_watch_later 新 bounds → tap 屏内 container_watch_later → ≤5s 前台
    WatchLaterActivity → 复用 step23 _watchlater_state 有界轮询（≤10s）
    终态 → BACK 回 Mine → 版本升级 tv_prompt 副文案（滚动复 dump 兜底）
    → 清理回 MainActivity。
    ⚠️ 全程屏内 bounds 门控 tap，禁盲 OK/CENTER，不触登录/退出/危险操作。"""
    rnd.begin(STEPS[25])
    _ids25 = ("mine_cookie_info", "mine_cookie_vip",
              "mine_cookie_favorite_container", "mine_cookie_watchlater_container",
              "mine_cookie_favorite_nav", "mine_cookie_favorite_page",
              "mine_cookie_favorite_back", "mine_cookie_upgrade_prompt",
              "mine_cookie_watchlater_nav", "mine_cookie_watchlater_state",
              "mine_cookie_watchlater_back")
    if rnd.ensure_home("25") == "residue":
        rnd.unverified("exit_dialog_residue",
                       "取消重试（≤2 轮）后退出弹窗仍在——中止该步：不发导航按键")
        for aid in _ids25:
            rnd.unverified(aid, "退出弹窗残留中止，断言未执行")
        _no_new_crash(rnd, "25-mine-cookie-data")
        rnd.end()
        return
    time.sleep(1)
    ok, why = _enter_mine(rnd, "25")
    if not ok:
        for aid in _ids25:
            rnd.unverified(aid, f"Mine 未达，断言未执行: {why}")
        _no_new_crash(rnd, "25-mine-cookie-data")
        rnd.end()
        return
    w, h = rnd.geometry[:2] if rnd.geometry else (1280, 720)
    # 有界轮询：数据异步到达（myinfo/combine），固定 sleep 单次 dump 易假 FAIL
    root, saw_dump, last_dump_ok = None, False, False
    deadline = time.time() + MINE_COOKIE_WAIT_S
    while True:
        ok_d, root_d, _ = rnd.dump("25-mine-cookie-poll")
        last_dump_ok = bool(ok_d and root_d is not None)
        if last_dump_ok:
            saw_dump, root = True, root_d
            if _mine_cookie_ready(root, w, h):
                break
        if time.time() >= deadline:
            break
        time.sleep(MINE_COOKIE_POLL_S)
    if saw_dump and not last_dump_ok:
        # deadline 后最后一次 dump 失败：上轮 root 可能已过期（数据可能已
        # 到达）→ 重 dump 一次，若可用更新 root 再断言（不拿旧 root 假 FAIL）。
        ok_r, root_r, _ = rnd.dump("25-mine-cookie-poll-final")
        if ok_r and root_r is not None:
            root = root_r
    if not saw_dump:
        for aid in _ids25:
            rnd.unverified(aid, "25-mine-cookie-poll dump 通道不可用，断言未执行")
        _mine25_to_main(rnd)
        _no_new_crash(rnd, "25-mine-cookie-data")
        rnd.end()
        return
    # 收藏容器单独有界等待：readiness 只等 info/vip/watchlater（收藏 API
    # 异步到达可能更晚），初始 root 已 ok 则零额外 dump；否则复 dump 至多
    # MINE_FAVORITE_WAIT_S 秒，刷新 root（watchlater bounds 在收藏容器
    # 出现后会右移，见 round-031：[152,366]→[471,366]，故容器断言/ tap
    # 一律用等待后的最新 root）。
    fav_state, _fav_node, fav_bounds, fav_title_text = _mine_favorite_status(root, w, h)
    if fav_state != "ok":
        _fav_deadline = time.time() + MINE_FAVORITE_WAIT_S
        while fav_state != "ok" and time.time() < _fav_deadline:
            time.sleep(MINE_COOKIE_POLL_S)
            _ok_f, _root_f, _ = rnd.dump("25-mine-favorite-poll")
            if _ok_f and _root_f is not None:
                root = _root_f
                fav_state, _fav_node, fav_bounds, fav_title_text = _mine_favorite_status(root, w, h)
            # 单次 dump 失败继续复 dump 至 deadline，不提前放弃
    uid_text = _mine_uid_text(root)
    info_on = _any_rid_on_screen(root, "info_bar", w, h)
    if info_on and uid_text and MINE_COOKIE_UID_RE.search(uid_text):
        rnd.record("mine_cookie_info", "PASS",
                   f"info_bar bounds 屏内 + tv_uid={uid_text!r}（服务端数据）")
    else:
        rnd.record("mine_cookie_info", "FAIL",
                   f"info_bar_on_screen={info_on} tv_uid={uid_text!r}"
                   "——期望 info_bar 屏内且 tv_uid 匹配 UID\\s*\\d+（裸「UID」=数据未生效）",
                   expected=r"info_bar 屏内 + tv_uid UID\s*\d+",
                   actual=f"info_on={info_on} tv_uid={uid_text!r}")
    vip_on = _any_rid_on_screen(root, "vip_bar", w, h)
    buy_text = _mine_vip_buy_text(root)
    if _mine_vip_ready(root, w, h):
        rnd.record("mine_cookie_vip", "PASS",
                   f"vip_bar bounds 完全屏内 且 vip_buy_btn={buy_text!r} 非空"
                   "（applyVipBar 成功才 set 立即开通/立即续费；仅 bounds 会把"
                   "INVISIBLE 初态误判 PASS）")
    else:
        rnd.record("mine_cookie_vip", "FAIL",
                   f"轮询耗尽 vip_bar 屏内={vip_on} vip_buy_btn={buy_text!r}"
                   "——vip_bar 不在场/屏外或 vip_buy_btn 文案为空（INVISIBLE"
                   "初态/未达 applyVipBar；dump 已留档）",
                    expected="vip_bar 屏内 且 vip_buy_btn 文案非空",
                    actual=f"vip_on={vip_on} vip_buy_btn={buy_text!r}")
    # 收藏容器断言（等待后最新 root）：ok→PASS；absent（GONE）→ UNVERIFIED
    # （可能无收藏/加载失败/未完成，下游跳过点击）；invalid→FAIL。
    if fav_state == "ok":
        rnd.record("mine_cookie_favorite_container", "PASS",
                    f"container_favorite_v2 bounds={fav_bounds} 完全屏内 + "
                    f"favorite_title_v2={fav_title_text!r}")
    elif fav_state == "absent":
        rnd.unverified("mine_cookie_favorite_container",
                        "有界复 dump 耗尽仍无 container_favorite_v2（GONE="
                        "可能无收藏（Σmedia_count==0/0 收藏）、收藏 API 加载"
                        "失败、nav 无 mid 或未加载完，round-032 有收藏账号"
                        "期望可见；缺席（可能无收藏/加载失败/未完成）→ "
                        "UNVERIFIED，跳过点击）")
    else:
        rnd.record("mine_cookie_favorite_container", "FAIL",
                    f"container_favorite_v2 在场但 bounds={fav_bounds} 屏外/非法"
                    f"或 favorite_title_v2={fav_title_text!r} 非「我的收藏」/屏外"
                    "——在场≠可见（dump 已留档），不 tap",
                    expected="container_favorite_v2 屏内 + favorite_title_v2「我的收藏」屏内",
                    actual=f"bounds={fav_bounds} title={fav_title_text!r}")
    wl_node = _rid_node(root, "container_watch_later")
    wl_bounds = parse_bounds(wl_node.get("bounds")) if wl_node is not None else None
    if wl_bounds and _bounds_on_screen(wl_bounds, w, h):
        rnd.record("mine_cookie_watchlater_container", "PASS",
                    f"container_watch_later bounds={wl_bounds} 完全屏内")
    else:
        rnd.record("mine_cookie_watchlater_container", "FAIL",
                    f"轮询耗尽 container_watch_later bounds={wl_bounds} 不在场/屏外"
                    "（dump 已留档）",
                    expected="container_watch_later 屏内", actual=str(wl_bounds))
    rnd.shot("25-mine-cookie-data")
    # --- 收藏容器点击段（先于稍后再看：两容器同行，返回后复 dump 取新
    # bounds，避免收藏点击/焦点变化影响 watchlater 定位） ---
    wl_root = root
    if fav_state == "ok":
        cx, cy = center_of(fav_bounds)
        rnd.slog(f"25: tap container_favorite_v2 中心 ({cx},{cy}) bounds={fav_bounds}")
        rnd.tap(cx, cy)
        if not _wait_fg(rnd, PKG + "/.FavActivity", timeout_s=5.0):
            rnd.record("mine_cookie_favorite_nav", "FAIL",
                        f"tap 收藏容器后 5s 内未达 FavActivity: "
                        f"fg={rnd.fg_activity() or '<未知>'}",
                        expected=PKG + "/.FavActivity",
                        actual=rnd.fg_activity() or "<未知>")
            rnd.unverified("mine_cookie_favorite_page", "前台未达 FavActivity，收藏页锚点未执行")
            rnd.unverified("mine_cookie_favorite_back", "前台未达 FavActivity，BACK 未执行")
            # 未导航时前台应仍在 Mine，可继续稍后再看段（用等待后 root）；
            # 前台已离开 Mine 则不 tap 任何容器，成对 UNVERIFIED 清理。
            if not act_matches(rnd.fg_activity(), PKG + "/.MineActivity"):
                rnd.unverified("mine_cookie_watchlater_nav", "收藏 tap 后前台非 MineActivity，稍后再看导航未执行")
                rnd.unverified("mine_cookie_watchlater_state", "导航未执行，状态终态未执行")
                rnd.unverified("mine_cookie_watchlater_back", "导航未执行，BACK 未执行")
                rnd.unverified("mine_cookie_upgrade_prompt", "导航未执行，版本升级副文案未执行")
                _mine25_to_main(rnd)
                _no_new_crash(rnd, "25-mine-cookie-data")
                rnd.end()
                return
        else:
            rnd.record("mine_cookie_favorite_nav", "PASS",
                        f"tap container_favorite_v2 后 ≤5s 达 FavActivity"
                        f"（fg={rnd.fg_activity() or '<未知>'}）")
            # 有界轮询：loadFolders 两跳异步（fetchNav→fetchFavFolders）
            # 才渲染 tv_folder_title，固定 sleep(2)+单次 dump 在慢网络下
            # 只有静态 tv_page_title 即假 FAIL。轮询至 _mine_fav_page_ok；
            # 单次 dump 失败继续复 dump 至 deadline，不提前放弃。
            _page_deadline = time.time() + FAV_PAGE_WAIT_S
            root_fav, _page_ok, _page_detail = None, False, ""
            _saw_fav_dump = False
            while True:
                ok_fav, _root_fav, _ = rnd.dump("25-favorite-page")
                if ok_fav and _root_fav is not None:
                    _saw_fav_dump, root_fav = True, _root_fav
                    _page_ok, _page_detail = _mine_fav_page_ok(root_fav, w, h)
                    if _page_ok:
                        break
                if time.time() >= _page_deadline:
                    break
                time.sleep(FAV_PAGE_POLL_S)
            if not _saw_fav_dump:
                rnd.unverified("mine_cookie_favorite_page",
                                "25-favorite-page 轮询全程 dump 通道不可用，"
                                "收藏页锚点未执行")
            elif _page_ok:
                rnd.record("mine_cookie_favorite_page", "PASS", _page_detail)
            elif _mine_fav_state_present(root_fav):
                # 超时仍无夹列表但状态文案在场（空列表/错误态已渲染，
                # HistFavBase.showState）→ 数据/加载态不可证，不假 FAIL。
                rnd.unverified("mine_cookie_favorite_page",
                               f"轮询耗尽（≤{FAV_PAGE_WAIT_S}s）仍无 tv_folder_title"
                               f"但 histfav_state_text 在场（空/错误态）：{_page_detail}"
                               "——缺席（可能无收藏/加载失败/未完成）→ UNVERIFIED",
                               expected="tv_page_title「历史/收藏」屏内 + "
                                        "≥1 个 tv_folder_title 非空屏内 或 "
                                        "histfav_state_text 空/错误态")
            else:
                rnd.record("mine_cookie_favorite_page", "FAIL",
                            f"轮询耗尽（≤{FAV_PAGE_WAIT_S}s）FavActivity dump "
                            f"可用但收藏页锚点缺失且无 histfav_state_text：{_page_detail}"
                            "（dump 已留档）",
                            expected="tv_page_title「历史/收藏」屏内 + ≥1 个 tv_folder_title 非空屏内",
                            actual=_page_detail)
            rnd.shot("25-favorite-from-mine")
            rnd.key("BACK")
            if _wait_fg(rnd, PKG + "/.MineActivity", timeout_s=3.0):
                rnd.record("mine_cookie_favorite_back", "PASS", "BACK 后 ≤3s 回 MineActivity")
                # 回 Mine 后复 dump 取 watchlater 新 bounds（焦点/位置可能变化）
                ok_after, root_after, _ = rnd.dump("25-mine-after-favorite")
                if ok_after and root_after is not None:
                    wl_root = root_after
                else:
                    # 复 dump 失败不静默：显式回退收藏等待后的旧 wl_root
                    # bounds（仍走下方屏内门控，bounds 已过期则不 tap）。
                    rnd.slog("25: 25-mine-after-favorite 复 dump 失败，回退旧 "
                             "wl_root bounds（收藏等待后的 root），不以新 "
                             "bounds 断言；watchlater 段仍按旧 bounds 屏内门控")
            else:
                rnd.record("mine_cookie_favorite_back", "FAIL",
                            f"BACK 后 3s 内未回 MineActivity: fg={rnd.fg_activity() or '<未知>'}",
                            expected=PKG + "/.MineActivity",
                            actual=rnd.fg_activity() or "<未知>")
                rnd.unverified("mine_cookie_watchlater_nav", "BACK 未回 MineActivity，稍后再看导航未执行")
                rnd.unverified("mine_cookie_watchlater_state", "导航未执行，状态终态未执行")
                rnd.unverified("mine_cookie_watchlater_back", "导航未执行，BACK 未执行")
                rnd.unverified("mine_cookie_upgrade_prompt", "BACK 未回 MineActivity，版本升级副文案未执行")
                _mine25_to_main(rnd)
                _no_new_crash(rnd, "25-mine-cookie-data")
                rnd.end()
                return
    elif fav_state == "absent":
        rnd.unverified("mine_cookie_favorite_nav", "收藏容器缺席（可能无收藏/加载失败/未完成），跳过点击——导航未执行")
        rnd.unverified("mine_cookie_favorite_page", "导航未执行，收藏页锚点未执行")
        rnd.unverified("mine_cookie_favorite_back", "导航未执行，BACK 未执行")
    else:  # invalid：已 FAIL，不 tap
        rnd.unverified("mine_cookie_favorite_nav", "收藏容器屏外/异常，不 tap——导航未执行")
        rnd.unverified("mine_cookie_favorite_page", "导航未执行，收藏页锚点未执行")
        rnd.unverified("mine_cookie_favorite_back", "导航未执行，BACK 未执行")
    # --- 稍后再看点击段（用 wl_root 的最新 bounds，屏内门控） ---
    wl_node2 = _rid_node(wl_root, "container_watch_later")
    wl_bounds = parse_bounds(wl_node2.get("bounds")) if wl_node2 is not None else None
    if wl_bounds is None or not _bounds_on_screen(wl_bounds, w, h):
        rnd.unverified("mine_cookie_watchlater_nav",
                        "container_watch_later 最新 bounds 不在场/屏外，不 tap——导航未执行")
        rnd.unverified("mine_cookie_watchlater_state", "导航未执行，状态终态未执行")
        rnd.unverified("mine_cookie_watchlater_back", "导航未执行，BACK 未执行")
        rnd.unverified("mine_cookie_upgrade_prompt", "导航未执行，版本升级副文案未执行")
        _mine25_to_main(rnd)
        _no_new_crash(rnd, "25-mine-cookie-data")
        rnd.end()
        return
    cx, cy = center_of(wl_bounds)
    rnd.slog(f"25: tap container_watch_later 中心 ({cx},{cy}) bounds={wl_bounds}")
    rnd.tap(cx, cy)
    if not _wait_fg(rnd, PKG + "/.WatchLaterActivity", timeout_s=5.0):
        rnd.record("mine_cookie_watchlater_nav", "FAIL",
                   f"tap 容器后 5s 内未达 WatchLaterActivity: "
                   f"fg={rnd.fg_activity() or '<未知>'}",
                   expected=PKG + "/.WatchLaterActivity",
                   actual=rnd.fg_activity() or "<未知>")
        rnd.unverified("mine_cookie_watchlater_state", "前台未达 WatchLaterActivity，状态终态未执行")
        rnd.unverified("mine_cookie_watchlater_back", "前台未达 WatchLaterActivity，BACK 未执行")
        rnd.unverified("mine_cookie_upgrade_prompt", "前台未达 WatchLaterActivity，版本升级副文案未执行")
        _mine25_to_main(rnd)
        _no_new_crash(rnd, "25-mine-cookie-data")
        rnd.end()
        return
    rnd.record("mine_cookie_watchlater_nav", "PASS",
               f"tap container_watch_later 后 ≤5s 达 WatchLaterActivity"
               f"（fg={rnd.fg_activity() or '<未知>'}）")
    # 状态终态有界轮询（复用 step23 判据与时窗）
    kind, detail = None, ""
    state_saw_dump = False
    deadline = time.time() + WATCHLATER_WAIT_S
    while time.time() < deadline:
        ok_d, root_d, _ = rnd.dump("25-watchlater-state")
        if not ok_d or root_d is None:
            time.sleep(WATCHLATER_POLL_S)
            continue
        state_saw_dump = True
        kind, detail = _watchlater_state(root_d)
        if kind in ("list", "empty", "error"):
            break
        time.sleep(WATCHLATER_POLL_S)
    if kind in ("list", "empty", "error"):
        rnd.record("mine_cookie_watchlater_state", "PASS", f"终态 kind={kind}：{detail}")
    elif not state_saw_dump:
        rnd.unverified("mine_cookie_watchlater_state",
                       f"{WATCHLATER_WAIT_S:.0f}s 轮询内 dump 通道不可用，状态终态未执行")
    else:
        rnd.unverified("mine_cookie_watchlater_state",
                       f"{WATCHLATER_WAIT_S:.0f}s 轮询耗尽仍 {kind}（{detail}）"
                       "——超时不假 PASS（dump 已留档）")
    rnd.shot("25-watchlater-from-mine")
    rnd.key("BACK")
    if _wait_fg(rnd, PKG + "/.MineActivity", timeout_s=3.0):
        rnd.record("mine_cookie_watchlater_back", "PASS", "BACK 后 ≤3s 回 MineActivity")
    else:
        rnd.record("mine_cookie_watchlater_back", "FAIL",
                   f"BACK 后 3s 内未回 MineActivity: fg={rnd.fg_activity() or '<未知>'}",
                   expected=PKG + "/.MineActivity", actual=rnd.fg_activity() or "<未知>")
    # 版本升级副文案：回 Mine 后查 tv_prompt；屏外逐发 DPAD_DOWN + 复 dump
    # 至多 12 次（step04 DOWN×12 口径，DOWN×6 常不足把 setting_rv 滚入
    # 布局）直至 tv_prompt 命中或 tv_prompt 已屏内即停（setting_rv 屏内但
    # tv_prompt 缺席继续下滚——焦点滚动才拉布局）
    if act_matches(rnd.fg_activity(), PKG + "/.MineActivity"):
        ok_u, root_u, _ = rnd.dump("25-mine-upgrade")
        prompt = _mine_upgrade_prompt(root_u) if ok_u and root_u is not None else None
        if not ok_u or root_u is None:
            rnd.unverified("mine_cookie_upgrade_prompt",
                           "25-mine-upgrade dump 通道不可用，版本升级副文案未执行")
        elif prompt:
            rnd.record("mine_cookie_upgrade_prompt", "PASS",
                       f"tv_prompt={prompt!r}（setting_need_upgrade/setting_upgrade_newest）")
        else:
            prompt2, saw_scroll_dump = None, False
            for _scroll_i in range(1, 13):
                rnd.key("DPAD_DOWN", settle=0.35)
                ok_u2, root_u2, _ = rnd.dump(f"25-mine-upgrade-scrolled-{_scroll_i}")
                if not ok_u2 or root_u2 is None:
                    continue  # 单次 dump 失败继续下滚复 dump，不提前放弃
                saw_scroll_dump = True
                prompt2 = _mine_upgrade_prompt(root_u2)
                if prompt2 or _any_rid_on_screen(root_u2, "tv_prompt", w, h):
                    break  # 命中目标文案，或 tv_prompt 已屏内（文案非目标，继续滚无益）
            if prompt2:
                rnd.record("mine_cookie_upgrade_prompt", "PASS",
                           f"循环下滚复 dump 后 tv_prompt={prompt2!r}")
            elif not saw_scroll_dump:
                rnd.unverified("mine_cookie_upgrade_prompt",
                               "循环下滚复 dump 通道不可用，版本升级副文案未执行")
            else:
                rnd.unverified("mine_cookie_upgrade_prompt",
                               "回 Mine + 循环下滚 ≤12 次复 dump 仍无 tv_prompt"
                               "「已是最新版本」/「有新版本」（可选断言，设置区可能屏外，"
                               "不假 FAIL；dump 已留档）")
    else:
        rnd.unverified("mine_cookie_upgrade_prompt",
                       "BACK 未回 MineActivity，版本升级副文案未执行")
    _mine25_to_main(rnd)
    _no_new_crash(rnd, "25-mine-cookie-data")
    rnd.end()


def _panel_rows(root, w, h):
    """设置一级/「更多」二级面板行提取（PlayerSettingsPanel 程序化构建行、无
    resource-id：行文案是面板内容的唯一口径，见 step_14）。右缘锚定：取
    面板 label 左缘 x >= 880/1280*w 的文本节点（run_901.py:23 实测口径，
    按分辨率比例缩放而非写死像素）且 80/720*h <= top <= 500/720*h（行体
    top 108..445，标题 top~50 排除），按 top 聚类（行内 label 左、value
    右）——屏下 HUD（「分享」[713,554]、时间 [1099,623]、菜单项文案）
    落在左缘/top 上界之外，不得聚成伪行污染行序；→ [{top, label, value,
    bounds（行内节点并集）, label_bounds, value_bounds}]，按 top 升序。"""
    if root is None or not w or not h:
        return []
    nodes = []
    for n in iter_nodes(root):
        t = (n.get("text") or "").strip()
        b = parse_bounds(n.get("bounds"))
        if not t or not b:
            continue
        if b[0] < 880 / 1280 * w or b[1] < 80 / 720 * h or b[1] > 500 / 720 * h:
            continue
        nodes.append((b[1], b[0], t, b))
    nodes.sort()
    clusters = []
    tol = max(12, int(h * 0.02))
    for top, left, t, b in nodes:
        if clusters and abs(top - clusters[-1][0]) <= tol:
            clusters[-1][1].append((left, t, b))
        else:
            clusters.append([top, [(left, t, b)]])
    rows = []
    for top, items in clusters:
        items.sort()
        label = items[0][1]
        value = items[-1][1] if len(items) > 1 and items[-1][1] != label else ""
        union = (min(it[2][0] for it in items), min(it[2][1] for it in items),
                 max(it[2][2] for it in items), max(it[2][3] for it in items))
        rows.append({"top": top, "label": label, "value": value, "bounds": union,
                     "label_bounds": items[0][2],
                     "value_bounds": items[-1][2] if len(items) > 1 else None})
    return rows


def _hint_text(root):
    """tv_player_hint 当前文案（弹幕切换提示「弹幕已关」/「弹幕已开」，
    hint 仅 1600ms 淡出——dump 时序敏感，缺失交调用方记 UNVERIFIED）；
    无节点 → None。"""
    if root is None:
        return None
    for n in iter_nodes(root):
        if (n.get("resource-id") or "").endswith("/tv_player_hint"):
            return (n.get("text") or "").strip()
    return None


def _poll_danmaku_hint(rnd, expected_hint, flipped_value, w, h):
    """切换后 1600ms 淡出窗口内快速轮询 dump 抓 tv_player_hint：首 dump 已
    由调用方判定未命中方向一致 hint（行值已翻转）时调用，至多再 dump 5 次
    （含首 dump 共 6 次），间隔 0.2s；任一次含 expected_hint 且 901 行值
    仍为 flipped_value（防 hint 与行值脱钩误 PASS）即命中，返回
    (hint, True)；dump 不可用立即停（Round.dump 内部已重试一次、退避 2s
    已超出淡出窗口）。全部未命中返回 (last_hint, False)，last_hint 为轮询
    期间见到的最后 hint 文案（None/方向不符），供调用方记 UNVERIFIED——
    绝不假 PASS。"""
    last_hint = None
    for i in range(5):
        time.sleep(0.2)
        ok_p, root_p, _p = rnd.dump(f"26-after-toggle-poll{i + 1}")
        if not ok_p or root_p is None:
            break
        hint_p = _hint_text(root_p)
        if hint_p:
            last_hint = hint_p
        if hint_p and expected_hint in hint_p:
            rows_p = _panel_rows(root_p, w, h)
            idx_p = next((j for j, r in enumerate(rows_p)
                          if r["label"] == MORE_PANEL_DANMAKU_LABEL), -1)
            if idx_p >= 0 and rows_p[idx_p]["value"] == flipped_value:
                return hint_p, True
    return last_hint, False


# 弹幕切换 logcat 兜底（round-036 人工实测：PlayerActivity.setDanmakuEnabled
# 以 TAG=BiliTV.Player 打 `danmaku toggled: on|off`，直播附 ` (live)` 后缀；
# tv_player_hint 仅 1600ms 淡出，dump 轮询 6 次仍可能全 miss——logcat 为
# 同一 setDanmakuEnabled 调用点的第二证据通道）。仅在 dump 轮询耗尽且行值
# 已翻转时作兜底：方向须与翻转一致（开启→关闭=off、关闭→开启=on），
# 取 buffer 内最后一条（切换前已 logcat -c 清 buffer，历史条目不得作证）；
# 无条目/方向相反 → 不命中，调用方记 UNVERIFIED，绝不假 PASS。
DANMAKU_TOGGLED_RE = re.compile(
    r"BiliTV\.Player[^:\n]*: danmaku toggled: (on|off)\b")


def _danmaku_toggled_states(text):
    """logcat 文本中 TAG=BiliTV.Player 的 `danmaku toggled: on|off` 有序状态
    列表（其它 tag 的同文案/其它 BiliTV.Player 日志均排除；` (live)` 后缀
    兼容）。text 为空/None → []。"""
    return DANMAKU_TOGGLED_RE.findall(text or "")


def _danmaku_logcat_match(text, initial, flipped_value):
    """logcat 兜底方向判据 → (matched, last_state)：
    须 flipped_value ∈ DANMAKU_ROW_VALUES 且与 initial 不同；取最后一条
    toggled 状态，flipped_value 为「关闭」期望末条 off、「开启」期望末条
    on——仅末条方向一致才命中（历史条目在末条之前不作证，防旧日志假 PASS）。
    无条目/方向相反/未翻转 → (False, 末条或 None)。"""
    if flipped_value not in DANMAKU_ROW_VALUES or flipped_value == initial:
        return False, None
    states = _danmaku_toggled_states(text)
    if not states:
        return False, None
    expected = "off" if flipped_value == "关闭" else "on"
    return states[-1] == expected, states[-1]


def _clear_logcat_before_toggle(rnd):
    """切换 CENTER 前清 logcat buffer（`logcat -c`），使兜底抓取只含本次
    切换产生的条目——历史 toggled 条目不得污染方向判据。失败仅记日志
    （兜底仍以末条方向判，不因清 buffer 失败中止切换）。"""
    try:
        rnd.dev.shr("logcat -c", timeout=10)
    except Exception as e:
        rnd.slog(f"26: logcat -c 清 buffer 失败（兜底以末条方向判）: {e!r}")


def _danmaku_hint_logcat(rnd, initial, flipped_value):
    """dump 轮询耗尽后 logcat 兜底：复用 logcat_slice_cmd 的 tag 白名单
    精确过滤（BiliTV.Player:V，结构化 shr 通道查 rc/超时），→
    (matched, last_state)（语义见 _danmaku_logcat_match；通道失败 →
    (False, None)，不以空输出猜「无条目」）。"""
    try:
        r = rnd.dev.shr(logcat_slice_cmd((PLAYER_STATE_LOG_TAG,), tail=100),
                        timeout=25)
    except Exception as e:
        rnd.slog(f"26: hint logcat 兜底抓取异常: {e!r}")
        return False, None
    if not getattr(r, "ok", False) or getattr(r, "timed_out", False):
        rnd.slog(f"26: hint logcat 兜底通道失败 rc={getattr(r, 'rc', '?')} "
                 f"timed_out={getattr(r, 'timed_out', '?')}")
        return False, None
    return _danmaku_logcat_match(r.stdout or "", initial, flipped_value)


def _danmaku_more_cleanup(rnd):
    """早期失败/中止清理：四发 BACK（二级→一级→关面板→退出播放器）+ 回首页。
    不记 danmaku_more_back——成功路径的 BACK 断言在 _danmaku_more_exit 单独核验。"""
    for _ in range(4):
        rnd.key("BACK", settle=0.5)
    rnd.ensure_home("26")


def _danmaku_more_exit(rnd):
    """成功路径退出：四发 BACK 后有界轮询 MainActivity → danmaku_more_back。"""
    for _ in range(4):
        rnd.key("BACK", settle=0.5)
    if _wait_fg(rnd, PKG + "/.MainActivity", timeout_s=3.0):
        rnd.record("danmaku_more_back", "PASS", "四发 BACK 后 ≤3s 回 MainActivity")
    else:
        rnd.record("danmaku_more_back", "FAIL",
                   f"四发 BACK 后 3s 内未回 MainActivity: fg={rnd.fg_activity() or '<未知>'}",
                   expected=PKG + "/.MainActivity",
                   actual=rnd.fg_activity() or "<未知>")
        rnd.ensure_home("26")


def step_26(rnd):
    """播放器「更多」二级面板 901 弹幕开关：复用 _enter_player_menu 进 VOD
    播放器（同 13/14：冷启动→首卡 CENTER→预览适配）→ _open_menu_and_dump
    保活期捕获菜单 → 纯 D-pad 导航进一级设置面板（round-037 诊断：tap 开面板
    后首个 DPAD_DOWN 被焦点层夺焦、selectedRow 保持 0，其余 DOWN 被预路由
    消费致计数偏移；故 DPAD_DOWN≤6 每发 dump 查 focused 落 ROW2 →
    DPAD_RIGHT≤8 每发 dump 查 focused==btn_menu_settings → DPAD_CENTER 开
    面板，焦点未达设置项则 UNVERIFIED 不盲发 CENTER）
    → 「更多」行 bounds 门控 DPAD_DOWN×idx + DPAD_CENTER 进二级面板（面板行
    程序化无 rid、不可点击——PlayerSettingsPanel.onMoreKeyDown 仅键驱动，
    故行序由 dump 定位、DOWN 步数由 dump idx 推导，非盲键）→ 断言 901
    「弹幕开关」在 906「进度显示」之后第二位、行值 开启/关闭 之一（初始态
    不硬编码，5205 记忆开关可恢复关闭）→ DOWN×idx + DPAD_CENTER 切换（短
    settle 立即截图+复 dump，hint 仅 1600ms）→ 行值翻转且 tv_player_hint
    「弹幕已关」/「弹幕已开」与翻转方向一致（未翻转则 hint 不作 PASS 证据；
    首 dump 未命中方向一致 hint 时在 1600ms 窗口内以 ~200ms 间隔至多再
    dump 5 次、共 6 次轮询抓 hint，任一次命中即 PASS；轮询耗尽时以切换
    前 logcat -c 清 buffer 后的 BiliTV.Player `danmaku toggled: off|on`
    末条方向兜底（与翻转一致即 PASS，否则 UNVERIFIED，不假 PASS）
    ）→ DPAD_CENTER 切回恢复原值（切回段沿用单次 dump 判行值
    恢复，不设 hint 判定）→
    四发 BACK 回 Main。⚠️ 全程屏内 bounds 门控、禁无门控 OK/CENTER，不触
    退出登录/危险操作。失败分流：二级面板未进/无 901 行 → FAIL（901 已在
    round-036 实测存在，非 UNVERIFIED）；切换无翻转 → FAIL；hint 缺失 →
    UNVERIFIED（时序敏感）；dump 通道不可用/入口未达 → UNVERIFIED。"""
    rnd.begin(STEPS[26])
    _ids26 = ("danmaku_more_row", "danmaku_more_toggle", "danmaku_more_hint",
              "danmaku_more_restore", "danmaku_more_back")
    w, h = rnd.geometry[:2] if rnd.geometry else (1280, 720)
    ok_enter, why_enter = _enter_player_menu(rnd, "26")
    if not ok_enter:
        for aid in _ids26:
            rnd.unverified(aid, f"{why_enter}——901 断言未执行")
        _no_new_crash(rnd, "26-danmaku-more")
        rnd.ensure_home("26")
        rnd.end()
        return
    ok, root, p, used = _open_menu_and_dump(rnd, "26-menu")
    _assert_activity(rnd, PKG + "/.PlayerActivity")
    if not ok or root is None or not _menu_visible(root):
        for aid in _ids26:
            rnd.unverified(aid, "菜单 dump 通道不可用或菜单未唤出——901 断言未执行")
        _no_new_crash(rnd, "26-danmaku-more")
        rnd.key("BACK"); rnd.key("BACK")
        rnd.ensure_home("26")
        rnd.end()
        return
    vod_hit, live_hit = _menu_form_hits(root)
    if live_hit and not vod_hit:
        for aid in _ids26:
            rnd.unverified(aid, f"直播形态菜单命中（rid 口径 {'/'.join(live_hit)}）——"
                            "本步前提为 VOD 语境，不得拿直播页当 VOD 测")
        _no_new_crash(rnd, "26-danmaku-more")
        rnd.key("BACK"); rnd.key("BACK")
        rnd.ensure_home("26")
        rnd.end()
        return
    # 纯 D-pad 开一级面板（round-037 诊断 §4，901 成功路径口径）：菜单焦点
    # 自适应 DOWN 至播控行（ROW2）→ RIGHT 至 btn_menu_settings，每发 dump
    # 查 focused_rid；tap 开面板后首键会被焦点层夺焦（focus→btn_icon_next，
    # selectedRow 保持 0），故禁 tap 引导。焦点未达设置项 → UNVERIFIED，
    # 不盲发 CENTER（CENTER 落在非设置项会误触其它菜单动作）。
    _row2_rids26 = ("btn_menu_next", "btn_menu_quality", "btn_menu_speed",
                    "btn_menu_follow", "btn_menu_settings", "btn_menu_line",
                    "btn_menu_playlist")
    _ft26 = None
    for _i in range(6):
        rnd.key("DPAD_DOWN", settle=0.6)
        _ok_f, _root_f, _ = rnd.dump(f"26-focus-down{_i}")
        _ft26 = focused_rid(_root_f) if _ok_f and _root_f is not None else None
        rnd.slog(f"26: DOWN#{_i + 1} focused={_ft26!r}")
        if _ft26 in _row2_rids26:
            break
    for _i in range(8):
        if _ft26 == "btn_menu_settings":
            break
        rnd.key("DPAD_RIGHT", settle=0.6)
        _ok_f, _root_f, _ = rnd.dump(f"26-focus-right{_i}")
        _ft26 = focused_rid(_root_f) if _ok_f and _root_f is not None else None
        rnd.slog(f"26: RIGHT#{_i + 1} focused={_ft26!r}")
        if _ft26 not in _row2_rids26:
            break
    if _ft26 != "btn_menu_settings":
        for aid in _ids26:
            rnd.unverified(aid, f"焦点导航未落 btn_menu_settings"
                            f"（最后 focused={_ft26!r}）——不盲发 CENTER，"
                            "一级面板未执行")
        _danmaku_more_cleanup(rnd)
        _no_new_crash(rnd, "26-danmaku-more")
        rnd.end()
        return
    rnd.key("DPAD_CENTER", settle=1.0)
    time.sleep(1.0)
    ok2, root2, p2 = rnd.dump("26-panel")
    if not ok2 or root2 is None:
        for aid in _ids26:
            rnd.unverified(aid, "一级设置面板 dump 通道不可用")
        _danmaku_more_cleanup(rnd)
        _no_new_crash(rnd, "26-danmaku-more")
        rnd.end()
        return
    # 面板打开判别先取 _panel_rows（对照 step_14:4216-4228 顺序）：真实 dump
    # 中面板打开时 bottom_bar/btn_menu_* 仍在场（round-036 901-settings.xml），
    # 故 _menu_visible(root2) 恒真——只凭它判「面板未打开」会使一级面板 dump
    # 后即全量 UNVERIFIED、二级逻辑永不执行。仅当无任何面板行（无「更多」）
    # 且菜单 rid 在场时才走未打开分支；有面板行但无「更多」属面板已开缺行 → FAIL。
    rows1 = _panel_rows(root2, w, h)
    idx_more = next((i for i, r in enumerate(rows1) if r["label"] == "更多"), -1)
    if idx_more < 0:
        if not rows1 and _menu_visible(root2):
            for aid in _ids26:
                rnd.unverified(aid, "CENTER 开面板后 dump 仍为菜单形态——面板未打开，"
                                "CENTER 可能未生效（dump 已留档）")
            _danmaku_more_cleanup(rnd)
            _no_new_crash(rnd, "26-danmaku-more")
            rnd.end()
            return
        rnd.record("danmaku_more_row", "FAIL",
                   f"一级面板 dump 可用但无「更多」行（行序={[r['label'] for r in rows1]}；{p2}）"
                   "——二级面板入口缺失（dump 已留档）",
                   expected="一级面板含「更多」行",
                   actual="labels=" + "|".join(r["label"] for r in rows1))
        for aid in _ids26[1:]:
            rnd.unverified(aid, "一级面板无「更多」行，二级面板未执行")
        _danmaku_more_cleanup(rnd)
        _no_new_crash(rnd, "26-danmaku-more")
        rnd.end()
        return
    if not _bounds_on_screen(rows1[idx_more]["bounds"], w, h):
        for aid in _ids26:
            rnd.unverified(aid, "「更多」行 bounds 屏外——不导航，二级面板未执行")
        _danmaku_more_cleanup(rnd)
        _no_new_crash(rnd, "26-danmaku-more")
        rnd.end()
        return
    # 进二级面板：DOWN×idx_more 落「更多」行（selectedRow 初始 0），DPAD_CENTER
    # 打开；首 dump 仍为一级面板时重发整组 DOWN×idx_more + DPAD_CENTER 重试
    # 一次（首轮 DOWN×4+CENTER 仍停一级时 selectedRow 状态不可
    # 假设——只补发 CENTER 在 selectedRow=1 时会误开弹幕设置 overlay；整组
    # 重发对齐 run_901.py:122-131 最终 PASS 路径：每轮 DOWN×idx + CENTER）。
    ok_2, root_2, p_2 = False, None, ""
    rows_2 = []
    for _try in (1, 2):
        for _ in range(idx_more):
            rnd.key("DPAD_DOWN", settle=0.5)
        rnd.key("DPAD_CENTER", settle=0.5)
        time.sleep(1.0)
        ok_2, root_2, p_2 = rnd.dump(f"26-more-try{_try}")
        rows_2 = _panel_rows(root_2, w, h) if ok_2 and root_2 is not None else []
        if any(r["label"] == MORE_PANEL_DANMAKU_LABEL for r in rows_2):
            break
        if _try == 2 or not (any(r["label"] == "更多" for r in rows_2)
                             and not any(r["label"] == MORE_PANEL_FIRST_ROW
                                         for r in rows_2)):
            break
        rnd.slog("26: 首发后仍为一级面板——重发整组 DOWN×idx + CENTER 重试进二级面板")
    if not ok_2 or root_2 is None:
        for aid in _ids26:
            rnd.unverified(aid, "二级面板 dump 通道不可用")
        _danmaku_more_cleanup(rnd)
        _no_new_crash(rnd, "26-danmaku-more")
        rnd.end()
        return
    idx901 = next((i for i, r in enumerate(rows_2)
                   if r["label"] == MORE_PANEL_DANMAKU_LABEL), -1)
    if idx901 < 0:
        rnd.record("danmaku_more_row", "FAIL",
                   f"二级面板 dump 可用但无『{MORE_PANEL_DANMAKU_LABEL}』行"
                   f"（行序={[r['label'] for r in rows_2]}；{p_2}）——901 已实测存在，"
                   "二级面板未进或 901 行缺失",
                   expected=f"二级面板第二位『{MORE_PANEL_DANMAKU_LABEL}』",
                   actual="labels=" + "|".join(r["label"] for r in rows_2))
        for aid in _ids26[1:]:
            rnd.unverified(aid, "二级面板无 901 行，切换未执行")
        _danmaku_more_cleanup(rnd)
        _no_new_crash(rnd, "26-danmaku-more")
        rnd.end()
        return
    row901 = rows_2[idx901]
    if not _bounds_on_screen(row901["bounds"], w, h):
        for aid in _ids26:
            rnd.unverified(aid, f"901 行在场但 bounds={row901['bounds']} 屏外"
                            "——不切换，行值不可证可见")
        _danmaku_more_cleanup(rnd)
        _no_new_crash(rnd, "26-danmaku-more")
        rnd.end()
        return
    initial = row901["value"]
    second_ok = (idx901 == 1 and len(rows_2) >= 2
                 and rows_2[0]["label"] == MORE_PANEL_FIRST_ROW)
    if not second_ok or initial not in DANMAKU_ROW_VALUES:
        rnd.record("danmaku_more_row", "FAIL",
                   f"901『{MORE_PANEL_DANMAKU_LABEL}』位于第 {idx901 + 1} 位"
                   f"（首行={rows_2[0]['label'] if rows_2 else '?'}，期望第二位且首行"
                   f"『{MORE_PANEL_FIRST_ROW}』），初始值={initial!r}"
                   f"（期望 开启/关闭 之一；{p_2}）",
                   expected=f"901 第 2 位 + 首行『{MORE_PANEL_FIRST_ROW}』+ 值 开启/关闭",
                   actual=f"idx={idx901} value={initial!r}")
        for aid in _ids26[1:]:
            rnd.unverified(aid, "901 行位置/值不符，切换未执行（避免切错行）")
        _danmaku_more_cleanup(rnd)
        _no_new_crash(rnd, "26-danmaku-more")
        rnd.end()
        return
    rnd.record("danmaku_more_row", "PASS",
               f"901『{MORE_PANEL_DANMAKU_LABEL}』位于第 2 位（首行="
               f"{MORE_PANEL_FIRST_ROW}），初始值={initial!r}，"
               f"全行序={[r['label'] for r in rows_2]}（唤出轮次 {used}；{p_2}）")
    rnd.shot("26-danmaku-more")
    # 切换：DOWN×idx901 落 901 行（moreSelectedRow 初始 0），DPAD_CENTER 切换；
    # 短 settle 立即截图+复 dump——tv_player_hint 仅 1600ms 淡出，首 dump
    # 未命中方向一致 hint 时由 _poll_danmaku_hint 在窗口内快速轮询抓取；
    # 轮询耗尽后以切换时刻 logcat（切换前 logcat -c 清 buffer）兜底。
    for _ in range(idx901):
        rnd.key("DPAD_DOWN", settle=0.5)
    _clear_logcat_before_toggle(rnd)
    rnd.key("DPAD_CENTER", settle=0.15)
    shot_off = rnd.shot("26-after-toggle")
    if shot_off is not None:
        rnd.cur.screenshot = shot_off
    ok_a, root_a, p_a = rnd.dump("26-after-toggle")
    if not ok_a or root_a is None:
        rnd.unverified("danmaku_more_toggle", "切换后 dump 通道不可用，行值翻转未执行")
        rnd.unverified("danmaku_more_hint", "切换后 dump 通道不可用，hint 未执行")
        rnd.unverified("danmaku_more_restore", "切换后 dump 不可用，切回未执行")
        _danmaku_more_cleanup(rnd)
        _no_new_crash(rnd, "26-danmaku-more")
        rnd.end()
        return
    rows_a = _panel_rows(root_a, w, h)
    idx_a = next((i for i, r in enumerate(rows_a)
                  if r["label"] == MORE_PANEL_DANMAKU_LABEL), -1)
    val_a = rows_a[idx_a]["value"] if idx_a >= 0 else "?"
    flipped = idx_a >= 0 and val_a in DANMAKU_ROW_VALUES and val_a != initial
    if flipped:
        rnd.record("danmaku_more_toggle", "PASS",
                   f"切换后 901 行值 {initial!r} -> {val_a!r}（dump {p_a}）")
    else:
        rnd.record("danmaku_more_toggle", "FAIL",
                   f"切换后 901 行值 {initial!r} -> {val_a!r}（未翻转；dump {p_a}）",
                   expected=f"行值翻转为 {'关闭' if initial == '开启' else '开启'}",
                   actual=f"value={val_a!r}")
    expected_hint = "弹幕已关" if initial == "开启" else "弹幕已开"
    hint = _hint_text(root_a)
    # hint 判据与翻转脱钩整改：expected_hint 仅由 initial 推导，未要求行值
    # 实际翻转——无翻转时残留/误触 hint 亦可误 PASS。仅 flipped 且
    # val_a != initial 时 hint 才作 PASS 证据；未翻转但有 hint → UNVERIFIED。
    if flipped and val_a != initial and hint and expected_hint in hint:
        rnd.record("danmaku_more_hint", "PASS",
                   f"tv_player_hint={hint!r} 与翻转方向一致（{initial!r} -> {val_a!r}）")
    elif flipped and val_a != initial:
        # 首 dump 未捕获方向一致 hint：1600ms 淡出窗口内快速轮询复 dump
        # （_poll_danmaku_hint：~200ms 间隔、含首 dump 共 6 次），任一次
        # 命中即 PASS；全部未命中仍 UNVERIFIED，不假 PASS。
        polled_hint, matched = _poll_danmaku_hint(rnd, expected_hint, val_a, w, h)
        if matched:
            rnd.record("danmaku_more_hint", "PASS",
                       f"tv_player_hint={polled_hint!r} 轮询捕获且与翻转方向一致"
                       f"（{initial!r} -> {val_a!r}）")
        else:
            # dump 轮询耗尽：logcat 兜底（切换前已 logcat -c 清 buffer，
            # 末条 BiliTV.Player `danmaku toggled: off|on` 方向须与行值
            # 翻转一致才命中——同一 setDanmakuEnabled 调用点第二证据）。
            logcat_ok, log_state = _danmaku_hint_logcat(rnd, initial, val_a)
            if logcat_ok:
                rnd.record("danmaku_more_hint", "PASS",
                           f"dump 轮询 6 次未捕获 tv_player_hint，logcat 兜底命中"
                           f"BiliTV.Player `danmaku toggled: {log_state}` 与翻转"
                           f"方向一致（{initial!r} -> {val_a!r}）")
            elif polled_hint:
                rnd.unverified("danmaku_more_hint",
                               f"轮询期间 tv_player_hint={polled_hint!r} 未命中方向一致"
                               f"hint（期望『{expected_hint}』，{initial!r} -> {val_a!r}）；"
                               f"logcat 兜底末条 toggled={log_state!r} 方向不一致/无条目"
                               "（1600ms 淡出窗口内 6 次 dump 均未捕获方向一致 hint，"
                               "方向/时序不可证，不假 FAIL；dump 已留档）")
            else:
                rnd.unverified("danmaku_more_hint",
                               f"切换后 1600ms 窗口内 6 次 dump 均无 tv_player_hint"
                               f"（hint 仅 1600ms 淡出，dump 时序敏感；行值已翻转"
                               f"={flipped}）；logcat 兜底末条 toggled={log_state!r}"
                               f"无方向一致条目（dump {p_a} 已留档）")
    elif hint:
        rnd.unverified("danmaku_more_hint",
                       f"tv_player_hint={hint!r} 未获翻转佐证"
                       f"（flipped={flipped}，{initial!r} -> {val_a!r}，期望『{expected_hint}』）"
                       "（方向/时序不可证，不假 FAIL；dump 已留档）")
    else:
        rnd.unverified("danmaku_more_hint",
                       f"切换后 dump 无 tv_player_hint（hint 仅 1600ms 淡出，dump 时序"
                       f"敏感；行值已翻转={flipped}；dump {p_a} 已留档）")
    if not flipped:
        # 未翻转即不再盲发切回键（再 CENTER 会把未切换态切走，恢复判据失真）。
        rnd.unverified("danmaku_more_restore", "切换未翻转，切回语义未成立，不再发切回键")
        _danmaku_more_cleanup(rnd)
        _no_new_crash(rnd, "26-danmaku-more")
        rnd.end()
        return
    # 切回恢复：焦点仍在 901 行，直接 DPAD_CENTER；短 settle 后截图+复 dump。
    rnd.key("DPAD_CENTER", settle=0.15)
    shot_b = rnd.shot("26-after-restore")
    if shot_b is not None:
        rnd.cur.screenshot = shot_b
    ok_b, root_b, p_b = rnd.dump("26-after-restore")
    if not ok_b or root_b is None:
        rnd.unverified("danmaku_more_restore", "切回后 dump 通道不可用，恢复未执行")
    else:
        rows_b = _panel_rows(root_b, w, h)
        idx_b = next((i for i, r in enumerate(rows_b)
                      if r["label"] == MORE_PANEL_DANMAKU_LABEL), -1)
        val_b = rows_b[idx_b]["value"] if idx_b >= 0 else "?"
        if idx_b >= 0 and val_b == initial:
            rnd.record("danmaku_more_restore", "PASS",
                       f"切回后 901 行值 {val_b!r}（恢复为初始 {initial!r}；dump {p_b}）")
        else:
            rnd.record("danmaku_more_restore", "FAIL",
                       f"切回后 901 行值 {val_b!r}（期望恢复为 {initial!r}；dump {p_b}）",
                       expected=f"value={initial}", actual=f"value={val_b!r}")
    _no_new_crash(rnd, "26-danmaku-more")
    _danmaku_more_exit(rnd)
    rnd.end()


def step_24(rnd):
    """帮助与反馈面板：home→气泡个人中心→Mine→setting_rv「帮助与反馈」
    （code11，`_open_phase2_entry` 两级 tap/滚动判据）→ HelpFeedbackActivity
    有界轮询 tabs → type1「快捷反馈」6 分类宽/doc 异步轮询至非占位 +
    切分类轮询至 doc 变化（未变重试 tap 一次）→ type3「联系客服」
    swipe 上滚复 dump 至扫码文案 + 设备信息 4 行屏内可见 → BACK 回 Main。
    ⚠️ 全程屏内 bounds 门控 tap，禁盲 OK/CENTER；tab 文案由服务端驱动，
    缺失/不同 → UNVERIFIED 跳过该子段（不假 FAIL）；分类缺失/零宽/doc
    未变/客服锚点缺失 → FAIL。不触登录/退出/提交（type1/type3 均为纯
    展示页，点分类只切引导文案）。"""
    rnd.begin(STEPS[24])
    if rnd.ensure_home("24") == "residue":
        rnd.unverified("exit_dialog_residue",
                       "取消重试（≤2 轮）后退出弹窗仍在——中止该步：不发导航按键")
        _no_new_crash(rnd, "24-help-feedback-panels")
        rnd.end()
        return
    time.sleep(1)
    ok, why = _enter_mine(rnd, "24")
    if not ok:
        rnd.unverified("helpfeedback_open", why)
        rnd.unverified("helpfeedback_type1", "Mine 未达，type1 未执行")
        rnd.unverified("helpfeedback_type1_switch", "Mine 未达，分类切换未执行")
        rnd.unverified("helpfeedback_type3", "Mine 未达，type3 未执行")
        _no_new_crash(rnd, "24-help-feedback-panels")
        rnd.end()
        return
    entered, why, stage = _open_phase2_entry(rnd, "24-code11", ("帮助与反馈",),
                                             PKG + "/.HelpFeedbackActivity")
    if not entered:
        if stage in ("grid_empty", "tap_missed"):
            rnd.record("helpfeedback_open", "FAIL", why,
                       expected=PKG + "/.HelpFeedbackActivity",
                       actual=rnd.fg_activity() or "<未知>")
        else:
            rnd.unverified("helpfeedback_open", why)
        rnd.unverified("helpfeedback_type1", "HelpFeedbackActivity 未达，type1 未执行")
        rnd.unverified("helpfeedback_type1_switch", "HelpFeedbackActivity 未达，分类切换未执行")
        rnd.unverified("helpfeedback_type3", "HelpFeedbackActivity 未达，type3 未执行")
        if act_matches(rnd.fg_activity(), PKG + "/.MineActivity"):
            rnd.key("BACK")
            _wait_fg(rnd, PKG + "/.MainActivity", timeout_s=3.0)
        _no_new_crash(rnd, "24-help-feedback-panels")
        rnd.end()
        return
    rnd.record("helpfeedback_open", "PASS",
               "「帮助与反馈」入口达 HelpFeedbackActivity（fg="
               f"{rnd.fg_activity() or '<未知>'}）")
    w, h = rnd.geometry[:2] if rnd.geometry else (1280, 720)
    # tabs 有界轮询（同 step19 help 口径）：至少一个 help_tab_title 屏内在场。
    tabs_ok, tabs_dump_ok, tabs_left = False, False, False
    tabs_root = None
    deadline = time.time() + HELP_WAIT_S
    while time.time() < deadline:
        ok_d, root_d, _ = rnd.dump("24-help-tabs-poll")
        tabs_dump_ok = bool(ok_d and root_d is not None)
        if not tabs_dump_ok:
            break
        tabs_root = root_d
        if any((n.get("resource-id") or "").endswith("/help_tab_title")
               and _bounds_on_screen(parse_bounds(n.get("bounds")), w, h)
               for n in iter_nodes(root_d)):
            if act_matches(rnd.fg_activity(), PKG + "/.HelpFeedbackActivity"):
                tabs_ok = True
                break
            tabs_left = True
            break
        if not act_matches(rnd.fg_activity(), PKG + "/.HelpFeedbackActivity"):
            tabs_left = True
            break
        time.sleep(HELP_POLL_S)
    if tabs_ok:
        rnd.record("helpfeedback_tabs", "PASS",
                   "HelpFeedback 轮询命中至少一个屏内 help_tab_title")
    elif not tabs_dump_ok or tabs_left:
        rnd.unverified("helpfeedback_tabs",
                       "24-help-tabs-poll dump 通道不可用" if not tabs_dump_ok
                       else "轮询期间前台已离开 HelpFeedbackActivity，tabs 证据不足")
        rnd.unverified("helpfeedback_type1", "tabs 未渲染，type1 未执行")
        rnd.unverified("helpfeedback_type1_switch", "tabs 未渲染，分类切换未执行")
        rnd.unverified("helpfeedback_type3", "tabs 未渲染，type3 未执行")
        _help24_back_to_main(rnd)
        _no_new_crash(rnd, "24-help-feedback-panels")
        rnd.end()
        return
    else:
        rnd.record("helpfeedback_tabs", "FAIL",
                   f"{HELP_WAIT_S:.0f}s 轮询内无屏内 help_tab_title（dump 已留档）",
                   expected="至少一个屏内 help_tab_title", actual="tab_missing")
        rnd.unverified("helpfeedback_type1", "tabs 未渲染，type1 未执行")
        rnd.unverified("helpfeedback_type1_switch", "tabs 未渲染，分类切换未执行")
        rnd.unverified("helpfeedback_type3", "tabs 未渲染，type3 未执行")
        _help24_back_to_main(rnd)
        _no_new_crash(rnd, "24-help-feedback-panels")
        rnd.end()
        return
    # ---------------- type1「快捷反馈」
    type1_root = tabs_root
    tab_hit = _find_text_on_screen(type1_root, "快捷反馈", w, h, rid_tail="help_tab_title")
    if tab_hit is None:
        rnd.unverified("helpfeedback_type1",
                       "屏内无 help_tab_title「快捷反馈」（服务端 tab 文案缺失/不同"
                       "，不假 FAIL，跳过 type1 子段）")
        rnd.unverified("helpfeedback_type1_switch", "「快捷反馈」tab 缺失，分类切换未执行")
    else:
        cx, cy = center_of(tab_hit[0])
        rnd.slog(f"24: tap「快捷反馈」tab ({cx},{cy}) bounds={tab_hit[0]}")
        rnd.tap(cx, cy)
        # doc 异步：renderFeedback 先 selectFeedbackCategory(0) 后才
        # fetchFeedbackDocs()，首 dump 常为占位 help_feedback_doc_empty。
        # 有界轮询至 doc 非占位/非空才判；超时仍占位/空 → UNVERIFIED，
        # 绝不把占位当 PASS（网络全挂也不 PASS）。
        dump_ok_any, type1_root, doc_text = _poll_feedback_doc(
            rnd, "24-help-type1", HELP_DOC_WAIT_S, HELP_DOC_POLL_S)
        if not dump_ok_any or type1_root is None:
            rnd.unverified("helpfeedback_type1", "24-help-type1 dump 通道不可用，6 分类未核对")
            rnd.unverified("helpfeedback_type1_switch", "type1 dump 不可用，分类切换未执行")
        else:
            hits = _feedback_category_hits(type1_root, w, h)
            missing = [lab for lab in HELP_FEEDBACK_CATEGORIES if lab not in hits]
            zero_width = [lab for lab, b in hits.items()
                          if b is None or b[2] - b[0] <= 0
                          or not _bounds_on_screen(b, w, h)]
            if missing or zero_width:
                rnd.record("helpfeedback_type1", "FAIL",
                           f"6 分类缺失={missing} 零宽/屏外={zero_width} "
                           f"doc 区域={'缺席' if doc_text is None else '在场'}（dump 已留档）",
                           expected="6 分类全在场且宽>0 + help_feedback_doc 在场",
                           actual=f"missing={missing} zero_width={zero_width}")
                rnd.unverified("helpfeedback_type1_switch",
                               "6 分类缺失/零宽，切换基线不可信，切换未执行")
            elif doc_text is None:
                rnd.record("helpfeedback_type1", "FAIL",
                           "6 分类全在场且宽>0 但 help_feedback_doc 区域缺席（dump 已留档）",
                           expected="6 分类全在场且宽>0 + help_feedback_doc 在场",
                           actual="doc_missing")
                rnd.unverified("helpfeedback_type1_switch",
                               "type1 doc 区域缺失，无切换基线，切换未执行")
            elif _is_placeholder_doc(doc_text):
                rnd.unverified("helpfeedback_type1",
                               f"{HELP_DOC_WAIT_S:.0f}s 轮询内 doc 仍占位/空"
                               f"（{doc_text!r}，异步 fetch 未到），不假 PASS")
                rnd.unverified("helpfeedback_type1_switch",
                               "type1 doc 未就绪（占位超时），切换未执行")
            else:
                rnd.record("helpfeedback_type1", "PASS",
                           f"6 分类全在场且宽>0；doc={doc_text[:80]!r}"
                           + ("…" if len(doc_text) > 80 else ""))
                # 切换另一分类「音画不同步」→ doc 应变化（round-025 实测据）。
                # 轮询至 doc 变化；未变可能是 tap 漏点（docs 已载时切换应
                # 同步），故复 dump 重定位后重试 tap 一次再轮询。
                def _accept_change(_root, doc):
                    return doc is not None and not _is_placeholder_doc(doc) \
                        and doc != doc_text

                def _switch_poll():
                    return _poll_feedback_doc(
                        rnd, "24-help-type1-switch", HELP_DOC_WAIT_S,
                        HELP_DOC_POLL_S, accept=_accept_change)

                sw_hit = _find_text_on_screen(type1_root, "音画不同步", w, h)
                if sw_hit is None:
                    rnd.unverified("helpfeedback_type1_switch",
                                   "type1 dump 无屏内「音画不同步」分类节点，切换未执行")
                else:
                    sx, sy = center_of(sw_hit[0])
                    rnd.slog(f"24: tap「音画不同步」({sx},{sy}) bounds={sw_hit[0]}")
                    rnd.tap(sx, sy)
                    ok_s, switch_root, new_doc = _switch_poll()
                    if not ok_s or switch_root is None:
                        rnd.unverified("helpfeedback_type1_switch",
                                       "24-help-type1-switch dump 通道不可用，doc 变化未复核")
                    elif _accept_change(switch_root, new_doc):
                        rnd.record("helpfeedback_type1_switch", "PASS",
                                   f"切「音画不同步」后 doc 已变化：{new_doc[:60]!r}")
                        rnd.shot("24-help-type1-switch")
                    elif new_doc is None:
                        rnd.record("helpfeedback_type1_switch", "FAIL",
                                   "切「音画不同步」后 help_feedback_doc 区域缺席（dump 已留档）",
                                   expected="doc 文本与「播放卡顿」不同且非空",
                                   actual="new_doc=None")
                        rnd.shot("24-help-type1-switch")
                    elif _is_placeholder_doc(new_doc):
                        rnd.unverified("helpfeedback_type1_switch",
                                       f"{HELP_DOC_WAIT_S:.0f}s 轮询内 doc 仍占位/空"
                                       f"（{new_doc!r}），切换未证实")
                        rnd.shot("24-help-type1-switch")
                    else:
                        # doc 未变但非占位：疑 tap 漏点 → 复 dump 重定位重试一次。
                        retry_hit = _find_text_on_screen(switch_root, "音画不同步", w, h)
                        if retry_hit is None:
                            rnd.record("helpfeedback_type1_switch", "FAIL",
                                       f"切「音画不同步」后 doc 未变化且复 dump 无屏内"
                                       f"分类节点，无法重试：old={doc_text!r} new={new_doc!r}",
                                       expected="doc 文本与「播放卡顿」不同且非空",
                                       actual=f"new_doc={new_doc!r}")
                        else:
                            rx, ry = center_of(retry_hit[0])
                            rnd.slog(f"24: 重试 tap「音画不同步」({rx},{ry}) bounds={retry_hit[0]}")
                            rnd.tap(rx, ry)
                            ok_s, switch_root, new_doc = _switch_poll()
                            if not ok_s or switch_root is None:
                                rnd.unverified("helpfeedback_type1_switch",
                                               "重试 tap 后 dump 通道不可用，doc 变化未复核")
                            elif _accept_change(switch_root, new_doc):
                                rnd.record("helpfeedback_type1_switch", "PASS",
                                           f"重试 tap 后切「音画不同步」doc 已变化：{new_doc[:60]!r}")
                            elif new_doc is None:
                                rnd.record("helpfeedback_type1_switch", "FAIL",
                                           "重试 tap 后 help_feedback_doc 区域缺席（dump 已留档）",
                                           expected="doc 文本与「播放卡顿」不同且非空",
                                           actual="new_doc=None")
                            elif _is_placeholder_doc(new_doc):
                                rnd.unverified("helpfeedback_type1_switch",
                                               f"重试 tap 后 {HELP_DOC_WAIT_S:.0f}s 轮询内 doc 仍占位/空"
                                               f"（{new_doc!r}），切换未证实")
                            else:
                                rnd.record("helpfeedback_type1_switch", "FAIL",
                                           f"重试 tap 后 doc 仍未变化："
                                           f"old={doc_text!r} new={new_doc!r}（dump 已留档）",
                                           expected="doc 文本与「播放卡顿」不同且非空",
                                           actual=f"new_doc={new_doc!r}")
                        rnd.shot("24-help-type1-switch")
            rnd.shot("24-help-type1")
    # ---------------- type3「联系客服」
    ok_k, tabs_root2, _ = rnd.dump("24-help-tabs-kefu")
    if not ok_k or tabs_root2 is None:
        rnd.unverified("helpfeedback_type3", "24-help-tabs-kefu dump 通道不可用，客服 tab 未核对")
    else:
        kefu_hit = _find_text_on_screen(tabs_root2, "联系客服", w, h,
                                        rid_tail="help_tab_title")
        if kefu_hit is None:
            rnd.unverified("helpfeedback_type3",
                           "屏内无 help_tab_title「联系客服」（服务端 tab 文案缺失/不同"
                           "，不假 FAIL）")
        else:
            kx, ky = center_of(kefu_hit[0])
            rnd.slog(f"24: tap「联系客服」tab ({kx},{ky}) bounds={kefu_hit[0]}")
            rnd.tap(kx, ky)
            time.sleep(1)
            ok_3, root_3, _ = rnd.dump("24-help-type3")
            if not ok_3 or root_3 is None:
                rnd.unverified("helpfeedback_type3", "24-help-type3 dump 通道不可用，客服锚点未核对")
            elif not act_matches(rnd.fg_activity(), PKG + "/.HelpFeedbackActivity"):
                rnd.record("helpfeedback_type3", "FAIL",
                           f"tap「联系客服」后前台离开 HelpFeedbackActivity: "
                           f"fg={rnd.fg_activity() or '<未知>'}",
                           expected=PKG + "/.HelpFeedbackActivity",
                           actual=rnd.fg_activity() or "<未知>")
            else:
                # 首屏设备信息在 ScrollView 折叠线下（round-024 实证）：
                # 有界 swipe 上滚 + 复 dump，直到 _kefu_missing（屏内+
                # 宽高≥阈值口径）为空或达最大次数。
                missing = _kefu_missing(root_3, w, h)
                scrolls = 0
                dump_unavailable = False
                fg_left = False
                while missing and scrolls < KEFU_SCROLL_MAX and _kefu_scroll_needed(root_3, w, h):
                    scrolls += 1
                    rnd.swipe(w // 2, int(h * 0.65), w // 2, int(h * 0.35))
                    time.sleep(0.6)
                    ok_s, root_s, _ = rnd.dump("24-help-type3-scrolled")
                    if not ok_s or root_s is None:
                        dump_unavailable = True
                        break
                    root_3 = root_s
                    if not act_matches(rnd.fg_activity(), PKG + "/.HelpFeedbackActivity"):
                        fg_left = True
                        break
                    missing = _kefu_missing(root_3, w, h)
                if dump_unavailable:
                    rnd.unverified("helpfeedback_type3",
                                   "滚动复 dump 通道不可用，客服锚点未核对")
                elif fg_left:
                    rnd.record("helpfeedback_type3", "FAIL",
                               f"滚动后前台离开 HelpFeedbackActivity: "
                               f"fg={rnd.fg_activity() or '<未知>'}",
                               expected=PKG + "/.HelpFeedbackActivity",
                               actual=rnd.fg_activity() or "<未知>")
                elif missing:
                    rnd.record("helpfeedback_type3", "FAIL",
                               f"滚动 {scrolls} 次后客服锚点仍缺失/未屏内可见: {missing}"
                               "（dump 已留档）",
                               expected="扫码反馈问题 + 设备型号/设备ID/MID/当前版本 + help_kefu_qr（均屏内可见）",
                               actual="missing=" + "|".join(missing))
                else:
                    rnd.record("helpfeedback_type3", "PASS",
                               "「扫码反馈问题」+ help_kefu_qr + 设备信息 4 行齐备"
                               + (f"（首屏折叠，swipe 上滚 {scrolls} 次后屏内可见）"
                                  if scrolls else ""))
                rnd.shot("24-help-type3")
    _help24_back_to_main(rnd)
    _no_new_crash(rnd, "24-help-feedback-panels")
    rnd.end()


STEP_FUNCS = {
    "00": step_00, "01": step_01, "02": step_02, "03": step_03, "04": step_04,
    "05": step_05, "06": step_06, "07": step_07, "08": step_08, "09": step_09,
    "10": step_10, "11": step_11, "12": step_12, "13": step_13, "14": step_14,
    "15": step_15, "16": step_16, "17": step_17, "18": step_18,
    "19": step_19, "20": step_20, "21": step_21, "22": step_22,
    "23": step_23, "24": step_24, "25": step_25, "26": step_26,
}


# ------------------------------------------------------------------ 汇总/缺陷

def build_defects(rnd, known_keys):
    defects = []
    for rec in rnd.steps:
        for a in rec["assertions"]:
            if a["verdict"] != "FAIL":
                continue
            key = f"{rec['step']}::{a['id']}"
            ev = []
            for f in sorted((rnd.out / "screenshots").glob(f"{rec['step']}-*")):
                ev.append(f"screenshots/{f.name}")
            for f in sorted((rnd.out / "dumps").glob(f"{rec['step']}-*.xml")):
                ev.append(f"dumps/{f.name}")
            ev.append(f"asserts/{rec['step']}-{rec['slug']}.asserts.tsv")
            defects.append({
                "id": f"EMU-{rec['step']}-{re.sub(r'[^A-Za-z0-9]+', '-', a['id'])}",
                "step": rec["step"], "slug": rec["slug"], "page": rec["page"],
                "assert_id": a["id"], "expected": a.get("expected", ""),
                "actual": a.get("actual", a["detail"]),
                "severity": severity_of(a["id"]), "category": a["category"],
                "evidence": ev, "is_new": key not in known_keys,
                "_key": key,
            })
    return defects


def known_keys_from_baseline(path):
    """从既有 summary.json / defects.json 提取已知缺陷 key 集合（step::assert_id）。"""
    keys = set()
    p = Path(path)
    if not p.exists():
        raise RoundError(f"--baseline/--known-defects 文件不存在: {path}")
    data = json.loads(p.read_text(encoding="utf-8"))
    if isinstance(data, dict) and "defects" in data:
        for d in data.get("defects", []):
            if d.get("step") and d.get("assert_id"):
                keys.add(f"{d['step']}::{d['assert_id']}")
    elif isinstance(data, dict) and "steps" in data:
        for st in data.get("steps", []):
            for a in st.get("assertions", []):
                if a.get("verdict") == "FAIL":
                    keys.add(f"{st.get('step')}::{a.get('id')}")
    return keys


def round_exit_code(rnd, totals):
    """轮次退出码唯一判定源：round_failed 或任一 FAIL → 1，否则 0。
    summary.json 的 exit_code 与 main 返回值必须同源于本函数（reviewer-2 缺陷 2：
    旧实现 write_summary 固定写 0、main 另行 return 1，产物自相矛盾）。"""
    if rnd.round_failed or totals.get("FAIL", 0) > 0:
        return 1
    return 0


def write_summary(rnd):
    totals = {"PASS": 0, "FAIL": 0, "UNVERIFIED": 0}
    for rec in rnd.steps:
        totals[rec["verdict"]] = totals.get(rec["verdict"], 0) + 1
    overall = ("INVALID_CONTAMINATED" if rnd.contaminated
               else ("FAIL" if totals["FAIL"] else
                     ("UNVERIFIED" if totals["UNVERIFIED"] else "PASS")))
    rc = round_exit_code(rnd, totals)
    w, h, scale = rnd.geometry if rnd.geometry else (0, 0, 0.0)
    summary = {
        "round": rnd.out.name,
        "serial": rnd.dev.serial,
        "device_lock": getattr(rnd, "device_lock", ""),
        "pkg": PKG,
        "app_version": rnd.app_version,
        "version_code": rnd.version_code,
        "started_at": rnd.started.isoformat(timespec="seconds"),
        "finished_at": datetime.datetime.now().isoformat(timespec="seconds"),
        "geometry": {"width": w, "height": h, "scale": scale,
                     "design_canvas": [DESIGN_W, DESIGN_H]},
        "channels": rnd.channels,
        "steps": rnd.steps,
        "totals": totals,
        "overall": overall,
        "exit_code": rc,
        "dirty_keywords": DIRTY_KEYWORDS,
    }
    (rnd.out / "summary.json").write_text(
        json.dumps(summary, ensure_ascii=False, indent=1), encoding="utf-8")
    # summary.tsv
    lines = ["step\tslug\tname\tpage\texpect\tverdict\tpass\tfail\tunver\t"
             "duration_s\tscreenshot"]
    for rec in rnd.steps:
        lines.append("\t".join(str(x) for x in (
            rec["step"], rec["slug"], rec["name"], rec["page"], rec["expect_activity"] or "-",
            rec["verdict"], rec["asserts_pass"], rec["asserts_fail"], rec["asserts_unverified"],
            rec["duration_s"], rec["screenshot"] or "-")))
    (rnd.out / "summary.tsv").write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"SUMMARY\tround={rnd.out.name}\tsteps={len(rnd.steps)}\t"
          f"PASS={totals['PASS']}\tFAIL={totals['FAIL']}\tUNVERIFIED={totals['UNVERIFIED']}\t"
          f"overall={overall}\texit_code={rc}", flush=True)
    return summary, totals, overall, rc


def write_defects(rnd, defects):
    for d in defects:
        d.pop("_key", None)
    (rnd.out / "defects.json").write_text(json.dumps(
        {"generated_at": datetime.datetime.now().isoformat(timespec="seconds"),
         "serial": rnd.dev.serial, "app_version": rnd.app_version,
         "defects": defects}, ensure_ascii=False, indent=1), encoding="utf-8")
    md = ["# defects — " + rnd.out.name, ""]
    app = [d for d in defects if d["category"] == "app"]
    others = [d for d in defects if d["category"] != "app"]
    for title, group in (("App 缺陷", app), ("工具/环境问题", others)):
        md.append(f"## {title}（{len(group)}）")
        md.append("")
        if not group:
            md.append("（无）")
            md.append("")
            continue
        for d in group:
            md.append(f"### {d['id']}  [{'NEW' if d['is_new'] else 'known'}] "
                      f"severity={d['severity']}")
            md.append(f"- step: {d['step']} {d['slug']}（{d['page']}）")
            md.append(f"- assert: `{d['assert_id']}`")
            md.append(f"- 预期: {d['expected'] or '—'}")
            md.append(f"- 实际: {d['actual']}")
            md.append(f"- 证据: " + ", ".join(f"`{e}`" for e in d["evidence"]))
            md.append("")
    (rnd.out / "defects.md").write_text("\n".join(md), encoding="utf-8")
    news = [d for d in defects if d["is_new"]]
    if news:
        print(f"NEW_DEFECTS n={len(news)}", flush=True)
        for d in news:
            print(f"NEW_DEFECT\tid={d['id']}\tstep={d['step']}\tassert={d['assert_id']}\t"
                  f"severity={d['severity']}\tcategory={d['category']}", flush=True)


# ------------------------------------------------------------------ selftest

class _FakeTime:
    """离线自测时钟：sleep 空转但推进虚拟时间（步骤代码含结算轮询/前台稳定循环，
    真实等待会让 selftest 极慢）。仅在 selftest 期间替换模块 time。"""

    def __init__(self):
        self.t = 1000.0

    def sleep(self, s):
        self.t += float(s)

    def time(self):
        return self.t

    def monotonic(self):
        return self.t


class FakeDev:
    """离线步骤自测设备替身：无 adb、无真机。sh 响应表驱动（mCurrentFocus/pidof/
    proc status/dumpsys 内建路由），uidump/screencap 按调用序编程，事件顺序记录
    供时序断言（如「基线必须先于播放触发」）。on_tap(n) 钩子：第 n 次 tap 回调。"""
    serial = "emulator-5556"

    def __init__(self):
        self.sh_map = []            # [(子串, str|callable(cmd)->str)]
        self.uidump_responses = []  # 每次 uidump 调用：bytes|None
        self.screencap_plan = []    # 每次 screencap 调用：True|False（用尽后视为 True）
        self.screencap_vary = False  # True：第 2 次起截图用反相图（pixel_diff 真实 diff）
        self.app_pid_txt = "3246\n"
        self.proc_status = ""
        self.dropbox_raw = ""
        self.metrics_raw = None     # str 或 [str,...]（按调用序消费，末条重复）
        self.fg = PKG + "/.MainActivity"
        self.on_tap = None
        self.on_key = None          # keyevent 钩子：第 n 次按键回调（code, count）
        self.pidof_result = None      # CmdResult 或 [CmdResult,...]（按调用序消费，末条重复）：
                                      # 注入 pidof 通道失败/重试语义（缺陷3 + reviewer-4 缺陷2用例）
        self.pull_result = None       # CmdResult 或 None：注入 pull 通道语义（None=默认占位文件）
        self.shr_override = None      # CmdResult 或 None：任意 shr 调用统一返回（通道失败注入）
        self.events = []            # [(kind, payload)...] 调用序
        self._uid = 0
        self._sc = 0
        self._m_idx = 0
        self._taps = 0
        self._pidof_idx = 0

    def _sh_resp(self, cmd):
        if "mCurrentFocus" in cmd:
            return f"  mCurrentFocus=Window({self.fg})"
        if "pidof" in cmd:
            return self.app_pid_txt
        if cmd.startswith("cat /proc/"):
            return self.proc_status
        if cmd.startswith("dumpsys media.metrics"):
            if isinstance(self.metrics_raw, list):
                i = min(self._m_idx, len(self.metrics_raw) - 1)
                self._m_idx += 1
                return self.metrics_raw[i]
            return self.metrics_raw or ""
        if cmd.startswith("dumpsys dropbox"):
            return self.dropbox_raw
        for sub, resp in self.sh_map:
            if sub in cmd:
                return resp(cmd) if callable(resp) else resp
        return ""

    def sh(self, cmd, timeout=60):
        self.events.append(("sh", cmd))
        if cmd.startswith("input tap") and self.on_tap:
            self._taps += 1
            self.on_tap(self._taps)
        if cmd.startswith("input keyevent") and self.on_key:
            m = re.search(r"keyevent (\d+)", cmd)
            self._keys = getattr(self, "_keys", 0) + 1
            self.on_key(int(m.group(1)) if m else 0, self._keys)
        return self._sh_resp(cmd)

    def shr(self, cmd, timeout=60):
        self.events.append(("sh", cmd))
        if self.shr_override is not None:
            return self.shr_override
        if "pidof" in cmd and self.pidof_result is not None:
            if isinstance(self.pidof_result, list):
                i = min(self._pidof_idx, len(self.pidof_result) - 1)
                self._pidof_idx += 1
                return self.pidof_result[i]
            return self.pidof_result
        return CmdResult(0, self._sh_resp(cmd), "")

    def screencap(self, path):
        self._sc += 1
        self.events.append(("screencap", self._sc))
        if self._sc <= len(self.screencap_plan) and not self.screencap_plan[self._sc - 1]:
            return False
        try:
            import numpy as np
            from PIL import Image
            arr = np.tile(np.arange(64, dtype=np.uint8), (64, 1))
            if self.screencap_vary and self._sc > 1:
                arr = (255 - arr.astype(np.int16)).astype(np.uint8)
            Image.fromarray(arr, "L").convert("RGB").save(path)
        except Exception:
            Path(path).write_bytes(b"\x89PNG\r\n\x1a\n" + b"0" * 200 + b"IEND......")
        return True

    def uidump(self, remote):
        self.events.append(("uidump", self._uid))
        i = self._uid
        self._uid += 1
        return self.uidump_responses[i] if i < len(self.uidump_responses) else None

    def devices_online(self):
        return True   # 离线替身视为在线（步骤级自测不探测真实 adb）

    def pull(self, remote, local, timeout=120):
        """APK 拉取替身：pull_result 注入时直接返回（测试控制缺失/0字节/失败）；
        默认写 4 字节占位文件 + rc=0（非法 zip → dirty_scan UNVERIFIED 路径）。"""
        self.events.append(("pull", remote))
        if self.pull_result is not None:
            return self.pull_result
        Path(local).write_bytes(b"PK\x03\x04")
        return CmdResult(0, f"1 file pulled, 0 skipped. ({Path(local).stat().st_size} bytes)", "")


class _FlipFgDev(FakeDev):
    """前台翻转替身（reviewer-5 H5/H12 自测专用）：mCurrentFocus 查询按调用序
    回放 seq（耗尽后重复末值；"" = dumpsys 无信号 → fg_activity 返回空串）。
    用于模拟「到达播放器后秒退/前台校验后变化」——单次 fg 门控必须捕获该时序
    并显式 UNVERIFIED（不执行播放/形态断言、不静默省略 metrics），整步不得 PASS。"""

    def __init__(self, seq):
        super().__init__()
        self._fg_seq = seq
        self._fg_q = 0

    def _sh_resp(self, cmd):
        if "mCurrentFocus" in cmd:
            v = self._fg_seq[min(self._fg_q, len(self._fg_seq) - 1)]
            self._fg_q += 1
            return f"  mCurrentFocus=Window({v})" if v else ""
        return super()._sh_resp(cmd)


def selftest():
    """合成夹具自测：解析/几何/verdict 聚合/洁净扫描/metrics/serial 守卫/键映射。
    全部真实期望值，无恒真断言。任一失败 → exit 1。"""
    checks = []

    def expect(label, ok, info=""):
        checks.append(bool(ok))
        print(f"  [{'OK' if ok else 'BAD'}] {label} {info}")

    # 几何缩放
    expect("scale 1280x720 → 1.25", abs(scale_for(1280, 720) - 1.25) < 1e-9,
           str(scale_for(1280, 720)))
    expect("scale 1920x1080 → 1.875", abs(scale_for(1920, 1080) - 1.875) < 1e-9)
    expect("scale 1024x576 → 1.0", abs(scale_for(1024, 576) - 1.0) < 1e-9)

    # serial 守卫
    expect("validate_serial(emulator-5556) 通过", validate_serial("emulator-5556") == "emulator-5556")
    for bad in ("emulator-5554", "127.0.0.1:15555", "emulator-5555"):
        try:
            validate_serial(bad)
            expect(f"validate_serial({bad}) 拒绝", False)
        except RoundError:
            expect(f"validate_serial({bad}) 拒绝", True)

    # 键映射（POWER 硬拒绝）
    expect("keycode DPAD_UP=19", keycode_for("DPAD_UP") == 19)
    expect("keycode BACK=4", keycode_for("BACK") == 4)
    expect("keycode '84'=84", keycode_for("84") == 84)
    for bad in ("POWER", "26", "SLEEP"):
        try:
            keycode_for(bad)
            expect(f"keycode({bad}) 拒绝", False)
        except RoundError:
            expect(f"keycode({bad}) 拒绝", True)

    # dump 锚点解析（合成首页：气泡/tab/内容卡同名文案判别）
    home_xml = """<?xml version='1.0' encoding='UTF-8'?>
<hierarchy rotation="0">
 <node text="" resource-id="com.wintersold1er.bilitv:id/bubble_server" class="android.widget.LinearLayout" bounds="[60,24][151,64]" clickable="true"/>
 <node text="搜索" resource-id="com.wintersold1er.bilitv:id/bubble_text" bounds="[100,29][138,58]"/>
 <node text="直播" content-desc="" resource-id="com.wintersold1er.bilitv:id/bubble_server" bounds="[165,24][256,64]" clickable="true"/>
 <node text="个人中心" resource-id="com.wintersold1er.bilitv:id/bubble_server" bounds="[270,24][399,64]" clickable="true"/>
 <node text="在追" resource-id="com.wintersold1er.bilitv:id/tab_title" bounds="[144,81][236,121]" clickable="true"/>
 <node text="推荐" resource-id="com.wintersold1er.bilitv:id/tab_title" bounds="[449,81][541,121]" selected="true"/>
 <node text="直播间：直播中精彩现场" resource-id="com.wintersold1er.bilitv:id/tv_title" bounds="[258,300][464,350]"/>
 <node text="历史/收藏" resource-id="x" bounds="[0,0][0,0]"/>
</hierarchy>"""
    root = ET.fromstring(home_xml)
    nodes = iter_nodes(root)
    scale = 1.25
    bubble_band = (0, int(BUBBLE_BAND[1] * scale))
    tab_band = (int(TAB_BAND[0] * scale), int(TAB_BAND[1] * scale))
    hit = find_anchor(nodes, "直播", rid_suffix="bubble_server", band=bubble_band)
    expect("find_anchor 直播→bubble_server 命中", hit is not None and hit[0] == (165, 24, 256, 64),
           str(hit[0] if hit else None))
    # 顶栏带过滤：内容卡「直播间：直播中…」不得被顶栏锚点命中
    hit2 = find_anchor(nodes, "直播", band=bubble_band)
    expect("find_anchor 顶栏带排除内容卡同名文案", hit2 is not None and hit2[0][1] <= int(55 * scale))
    hit3 = find_anchor(nodes, "在追", rid_suffix="tab_title", band=tab_band)
    expect("find_anchor 在追→tab_title 命中", hit3 is not None and hit3[0] == (144, 81, 236, 121))
    expect("find_anchor 零宽节点拒绝", find_anchor(nodes, "历史/收藏") is None)
    expect("find_anchor 缺失文案 → None", find_anchor(nodes, "不存在XYZ") is None)

    # histfav 状态提取
    fav_xml = """<?xml version='1.0' encoding='UTF-8'?>
<hierarchy rotation="0">
 <node text="历史记录" selected="true" focused="true" bounds="[10,80][120,140]"/>
 <node text="我的收藏" selected="false" focused="false" bounds="[10,150][120,210]"/>
 <node text="folder" resource-id="com.wintersold1er.bilitv:id/folder_root" bounds="[200,100][600,300]"/>
 <node text="12 个内容" resource-id="com.wintersold1er.bilitv:id/tv_folder_count" bounds="[500,260][600,290]"/>
</hierarchy>"""
    st = extract_histfav_state(fav_xml, 1280, 720)
    expect("histfav 状态: h_sel=true f_sel=false", st["h_sel"] == "true" and st["f_sel"] == "false", str(st))
    expect("histfav 状态: fav_marker=1", st["fav_marker"] == 1)
    expect("histfav 状态: 计数屏内 in=1 out=0", st["fav_cnt_in"] == 1 and st["fav_cnt_out"] == 0)
    st2 = extract_histfav_state(fav_xml.replace('bounds="[500,260][600,290]"',
                                                'bounds="[1300,260][1400,290]"'), 1280, 720)
    expect("histfav 状态: 越界计数 out=1", st2["fav_cnt_out"] == 1 and st2["fav_cnt_in"] == 0)
    st3 = extract_histfav_state("<hierarchy><node text='历史记录' selected='true'/></hierarchy>", 1280, 720)
    expect("histfav 状态: 缺失锚点=missing", st3["f_sel"] == "missing")
    st4 = extract_histfav_state("<not-xml", 1280, 720)
    expect("histfav 状态: 解析失败=parse_err", bool(st4 and st4.get("parse_err")))
    hist_time_xml = "<hierarchy><node text='3分钟前' bounds='[0,0][10,10]'/></hierarchy>"
    st5 = extract_histfav_state(hist_time_xml, 1280, 720)
    expect("histfav 状态: 历史时间戳检出", st5["hist_time"] == 1)

    # 退出弹窗检测
    dlg_xml = ("<hierarchy><node resource-id='p:id/exit_cancel' text='取消' bounds='[500,400][600,440]'/>"
               "<node resource-id='p:id/exit_confirm' text='确定' bounds='[680,400][780,440]'/></hierarchy>")
    present, cb = detect_exit_dialog(ET.fromstring(dlg_xml))
    expect("exit dialog 双 id → present + cancel bounds", present and cb == (500, 400, 600, 440))
    present2, _ = detect_exit_dialog(ET.fromstring(
        "<hierarchy><node resource-id='p:id/exit_cancel' text='取消'/></hierarchy>"))
    expect("exit dialog 单 id → 不 present（防误报）", not present2)
    expect("exit dialog None root → 不 present", not detect_exit_dialog(None)[0])

    # 组件匹配归一（Manifest 相对写法 vs mCurrentFocus 全限定写法）
    expect("act_matches 相对==相对", act_matches(PKG + "/.MainActivity", PKG + "/.MainActivity"))
    expect("act_matches 全限定==相对简写",
           act_matches(PKG + "/com.wintersold1er.bilitv.SearchActivity", PKG + "/.SearchActivity"))
    expect("act_matches 异 Activity 不匹配",
           not act_matches(PKG + "/com.wintersold1er.bilitv.SearchActivity", PKG + "/.MainActivity"))
    expect("act_matches 异包不匹配",
           not act_matches("com.other/.MainActivity", PKG + "/.MainActivity"))
    expect("act_matches 前缀误配防护（.MainActivityX）",
           not act_matches(PKG + "/com.wintersold1er.bilitv.MainActivityX", PKG + "/.MainActivity"))

    # verdict 聚合
    def mk(v):
        return {"id": "x", "verdict": v, "detail": ""}
    expect("aggregate [] → UNVERIFIED", aggregate_verdict([]) == "UNVERIFIED")
    expect("aggregate [P,P] → PASS", aggregate_verdict([mk("PASS"), mk("PASS")]) == "PASS")
    expect("aggregate [P,U] → UNVERIFIED", aggregate_verdict([mk("PASS"), mk("UNVERIFIED")]) == "UNVERIFIED")
    expect("aggregate [U,F] → FAIL", aggregate_verdict([mk("UNVERIFIED"), mk("FAIL")]) == "FAIL")

    # 缺陷归类/严重度
    expect("category device_online=environment", category_of("device_online") == "environment")
    expect("category activity=app", category_of("activity") == "app")
    expect("severity activity=high", severity_of("activity") == "high")
    expect("severity deep_text:*=medium", severity_of("deep_text:x") == "medium")

    # 洁净扫描（合成 zip）
    with tempfile.TemporaryDirectory() as td:
        clean = Path(td) / "clean.apk"
        with zipfile.ZipFile(clean, "w") as z:
            z.writestr("classes.dex", b"\x00plain dex bytes")
            z.writestr("resources.arsc", b"arsc")
            z.writestr("lib/x.so", b"so")
        rc, detail = dirty_scan(str(clean), DIRTY_KEYWORDS)
        expect("dirty_scan 干净 zip → rc=0", rc == 0, detail[:60])
        dirty = Path(td) / "dirty.apk"
        with zipfile.ZipFile(dirty, "w") as z:
            z.writestr("classes.dex", b"\x00INSTRUMENT_MARKER bytes")
        rc2, d2 = dirty_scan(str(dirty), DIRTY_KEYWORDS)
        expect("dirty_scan 含关键字 dex → rc=1", rc2 == 1, d2[:80])
        dirty2 = Path(td) / "dirty2.apk"
        with zipfile.ZipFile(dirty2, "w") as z:
            z.writestr("lib/y.so", b"prefix FAULT-INJECT suffix")
        rc3, d3 = dirty_scan(str(dirty2), DIRTY_KEYWORDS)
        expect("dirty_scan 含关键字 so → rc=1", rc3 == 1, d3[:80])
        # 缺陷5严格判据：空扫描面/缺 arsc/损坏 entry 一律 rc=2（绝不伪装 CLEAN）
        empty = Path(td) / "empty.apk"
        with zipfile.ZipFile(empty, "w") as z:
            z.writestr("assets/readme.txt", b"INSTRUMENT inside assets is not scanned")
        rc4, d4 = dirty_scan(str(empty), DIRTY_KEYWORDS)
        expect("dirty_scan 空扫描面（仅 assets 无 dex/arsc）→ rc=2", rc4 == 2, d4[:80])
        noarsc = Path(td) / "noarsc.apk"
        with zipfile.ZipFile(noarsc, "w") as z:
            z.writestr("classes.dex", b"\x00plain dex bytes")
        rc_na, d_na = dirty_scan(str(noarsc), DIRTY_KEYWORDS)
        expect("dirty_scan 缺 resources.arsc → rc=2", rc_na == 2, d_na[:80])
        bad = Path(td) / "badcrc.apk"
        with zipfile.ZipFile(bad, "w", zipfile.ZIP_STORED) as z:
            z.writestr("classes.dex", b"DEXDATA0123456789ABCDEF")
            z.writestr("resources.arsc", b"arsc-bytes")
        raw = bytearray(bad.read_bytes())
        i = raw.find(b"DEXDATA0123456789ABCDEF")
        raw[i + 3] ^= 0xFF     # 损坏 STORED 数据段 → CRC 失配 → z.read 抛异常
        bad.write_bytes(bytes(raw))
        rc_bad, d_bad = dirty_scan(str(bad), DIRTY_KEYWORDS)
        expect("dirty_scan 损坏 entry 读取异常 → rc=2（不再静默跳过）", rc_bad == 2, d_bad[:80])
        mixed = Path(td) / "mixed.apk"
        with zipfile.ZipFile(mixed, "w") as z:
            z.writestr("classes.dex", b"\x00plain dex bytes")
            z.writestr("resources.arsc", b"arsc")
            z.writestr("assets/readme.txt", b"INSTRUMENT inside assets is not scanned")
        rc_m, d_m = dirty_scan(str(mixed), DIRTY_KEYWORDS)
        expect("dirty_scan assets 关键字不触发 + 有效扫描面 → rc=0", rc_m == 0, d_m[:80])

    # metrics 解析/差集（字段序按 tvmetrics.sh 反推口径：f[1]=type f[2]=id f[3]=uid
    # f[4]=pkg f[6]=pid f[8]=纳秒 ts f[9]=kv 数）
    raw1 = ("Dump of the media.metrics process:\n"
            "Metrics gathering: enabled\n"
            "  1: [media:frame:101:10041:com.x::1001::1700000000000000000:2:a=1:]\n"
            "  2: [media:frame:102:10041:com.x::1001::1700000001000000000:3:b=1:c=OMQ:]\n")
    recs1, hdrs = parse_metrics(raw1, pid="1001")
    expect("metrics 解析: 2 条记录", len(recs1) == 2, str([r['id'] for r in recs1]))
    expect("metrics 解析: id/pid 字段正确",
           recs1 and recs1[0]["id"] == "101" and recs1[0]["pid"] == "1001")
    expect("metrics 解析: header 保留", any("Metrics gathering" in h for h in hdrs))
    snap1 = metrics_snapshot_text(raw1, "1001")
    raw2 = raw1 + "  3: [media:frame:103:10041:com.x::1001::1700000002000000000:2:a=2:]\n"
    snap2 = metrics_snapshot_text(raw2, "1001")
    expect("metrics 差集: 新增 1 条", metrics_new_ids(snap1, snap2) == 1)
    expect("metrics 差集: 无新增 0 条", metrics_new_ids(snap1, snap1) == 0)
    snap_other = metrics_snapshot_text(raw1, "9999")
    expect("metrics pid 过滤: 他进程 0 条", "records_total=0" in snap_other)

    # 缺陷3/6：花括号形态解析（redroid 实测）、有效头校验、锚定差集、证据分级
    raw_brace = ("Dump of the media.metrics process:\n"
                 "Metrics gathering: enabled\n"
                 "    0: {audio.focus, (12-12 01:58:35.866), (10092, 0, 10092), "
                 "(callingPackage=com.wintersold1er.bilitv, event#=requestAudioFocus, flags=0)}\n"
                 "    1: {audio.track.92, (12-12 01:57:32.555), (audioserver, 0, 1041), "
                 "(event#=stop, underrun=0)}\n")
    recs_b, _ = parse_metrics(raw_brace, pid="3246", uid="10092")
    expect("metrics 花括号解析: uid 过滤仅留 App 记录",
           len(recs_b) == 1 and recs_b[0]["id"] == "0", str([r["id"] for r in recs_b]))
    expect("metrics 花括号解析: pkg=callingPackage 归因",
           bool(recs_b) and recs_b[0]["pkg"] == PKG)
    expect("metrics 有效头: 真实头 → True", metrics_header_ok(raw_brace))
    expect("metrics 有效头: 错误文本（含服务名子串）→ False",
           not metrics_header_ok("No service found to handle the command: media.metrics"))
    snap_a = ("# baseline_ok=1\n[audio.focus] id=1 uid=10092 pkg=- pid=0 ts=0 event#=x\n")
    snap_uidchg = snap_a.replace("uid=10092", "uid=20000")
    recs_uidchg = snapshot_records(snap_uidchg)
    expect("metrics 锚定解析: uid=20000 仍不误读为记录边界 → 仅 1 条记录",
           len(recs_uidchg) == 1 and recs_uidchg[0]["uid"] == "20000")
    expect("metrics 差集(缺陷1): 内容指纹不同（uid 变化）→ 1 新增（旧 id 集合差分会漏此面）",
           metrics_new_ids(snap_a, snap_uidchg) == 1)
    snap_new = snap_a + "[audio.track.92] id=2 uid=10092 pkg=- pid=0 ts=0 event#=stop\n"
    expect("metrics 差集: 真实新增记录 → 1", metrics_new_ids(snap_a, snap_new) == 1)
    recs_n = metrics_new_records(snap_a, snap_new)
    expect("metrics 新增记录明细: 类型/id 正确",
           bool(recs_n) and recs_n[0]["type"] == "audio.track.92" and recs_n[0]["id"] == "2")
    dec_r = {"type": "media.codec", "id": "1", "uid": "", "pkg": "", "pid": "", "kv": {}}
    plr_r = {"type": "audio.focus", "id": "2", "uid": "10092", "pkg": PKG, "pid": "0",
             "kv": {"callingPackage": PKG}}
    oth_r = {"type": "audio.track.92", "id": "3", "uid": "99999", "pkg": "", "pid": "0", "kv": {}}
    c_d, c_p, c_o = classify_playback_records([dec_r, plr_r, oth_r], app_uid="10092")
    expect("播放证据分级: 解码/播放会话/其它三分",
           len(c_d) == 1 and len(c_p) == 1 and len(c_o) == 1)
    kv_r = {"type": "x.y", "id": "4", "uid": "", "pkg": "", "pid": "",
            "kv": {"android.media.mediacodec.codec": "c2.android.avc.decoder"}}
    c_d2, _, _ = classify_playback_records([kv_r])
    expect("播放证据分级: mediacodec 字段 → 解码类", len(c_d2) == 1)

    # --only 选择子（NN / NN-slug / slug；纯数字补零）
    sel = select_steps("0,07-search-page,fav-page")
    ids = [s[0] for s in sel]
    # 选择结果按 STEPS 声明序输出：00、06(fav-page)、07
    expect("select_steps 混合选择子", ids == ["00", "06", "07"], str(ids))
    sel2 = [s[0] for s in select_steps("search-page,02-home")]
    expect("select_steps slug/NN-slug 复合", sel2 == ["02", "07"], str(sel2))
    try:
        select_steps("99")
        expect("select_steps 无效 → RoundError", False)
    except RoundError:
        expect("select_steps 无效 → RoundError", True)

    # ---- H1 设备独占锁（真 flock，临时路径；不触碰真实锁文件）----
    with tempfile.TemporaryDirectory() as td:
        lp = str(Path(td) / "dev.lock")
        fh1, p1 = acquire_device_lock("emulator-5556", wait_s=0, path=lp)
        expect("H1 锁: 首次获取成功 + 持有者信息写入",
               p1 == lp and "pid=" in Path(lp).read_text(encoding="utf-8"))
        try:
            acquire_device_lock("emulator-5556", wait_s=0, path=lp)
            expect("H1 锁: 第二实例并发争用 → RoundError", False)
        except RoundError as e:
            expect("H1 锁: 第二实例并发争用 → RoundError（设备被其它巡检占用）",
                   "占用" in str(e), str(e)[:90])
        t0 = time.time()
        try:
            acquire_device_lock("emulator-5556", wait_s=0.6, path=lp)
            expect("H1 锁: 短等待期间锁仍被持有 → 应拒绝", False)
        except RoundError:
            expect("H1 锁: 短等待(0.6s)仍持有 → 等待语义超时后拒绝",
                   time.time() - t0 >= 0.5)
        release_device_lock(fh1)
        # reviewer-5(H1)：真实「同一 fh 重复释放」——旧实现对已关闭 fh 调
        # fh.fileno() 抛 ValueError（非 OSError 子类，旧代码只捕 OSError），
        # 「幂等释放」契约失实；本用例断言重复释放不抛且锁可重新获取。
        raised = None
        try:
            release_device_lock(fh1)
            release_device_lock(fh1)
        except Exception as e:   # 自测断言「绝不抛异常」契约本身
            raised = e
        expect("H1(R5) 锁: 同一 fh 重复释放（2/3 次）不抛异常且 fh.closed",
               raised is None and fh1.closed, repr(raised))
        fh2, _p2 = acquire_device_lock("emulator-5556", wait_s=0, path=lp)
        expect("H1 锁: 释放后重新获取成功（锁已释放）",
               fh2 is not None and not fh2.closed)
        raised2 = None
        try:
            release_device_lock(fh2)
            release_device_lock(fh2)
            release_device_lock(None)
        except Exception as e:
            raised2 = e
        expect("H1(R5) 锁: fh2 重复释放 + release(None) 均不抛（旧 3417 行恒真断言已废除）",
               raised2 is None, repr(raised2))

    # ---- H3 菜单断言判据（实际文案，源码口径）----
    expect("H3 quality 正则: 720P 高清 命中", bool(QUALITY_LABEL_RE.search("720P 高清")))
    expect("H3 quality 正则: 480P 标清 命中", bool(QUALITY_LABEL_RE.search("480P 标清")))
    expect("H3 quality 正则: 1080P 蓝光 命中", bool(QUALITY_LABEL_RE.search("1080P 蓝光")))
    expect("H3 quality 正则: 4K 命中", bool(QUALITY_LABEL_RE.search("4K")))
    expect("H3 quality 正则: 普通标题不误命中",
           not QUALITY_LABEL_RE.search("中直悲歌，吉田海伟vs丹羽孝希！"))
    # 真 dump 口径 fixture（ui09a.xml 实测形态）：菜单项容器带 rid、文案在子
    # TextView；菜单唤出时 bottom_bar/菜单行容器 rid 全在
    menu_vod_x = ("<hierarchy>"
                  "<node resource-id='com.wintersold1er.bilitv:id/bottom_bar' bounds='[0,500][1280,720]'>"
                  "<node resource-id='com.wintersold1er.bilitv:id/player_menu_row2' bounds='[32,600][1120,640]'>"
                  "<node resource-id='com.wintersold1er.bilitv:id/btn_menu_next' bounds='[50,600][150,640]'>"
                  "<node text='下一集' bounds='[60,605][140,635]'/>"
                  "</node>"
                  "<node resource-id='com.wintersold1er.bilitv:id/btn_menu_quality' bounds='[300,600][420,640]'>"
                  "<node text='720P 高清' resource-id='com.wintersold1er.bilitv:id/tv_menu_quality_label' bounds='[310,605][410,635]'/>"
                  "</node>"
                  "<node resource-id='com.wintersold1er.bilitv:id/btn_menu_speed' bounds='[500,600][600,640]'>"
                  "<node text='倍速 1.25x' resource-id='com.wintersold1er.bilitv:id/tv_menu_speed_label' bounds='[510,605][590,635]'/>"
                  "</node>"
                  "<node resource-id='com.wintersold1er.bilitv:id/btn_menu_settings' bounds='[900,600][1000,640]'>"
                  "<node text='设置' bounds='[910,605][950,635]'/>"
                  "</node>"
                  "</node>"
                  "</node></hierarchy>")
    expect("H3 _menu_visible: VOD 菜单（容器 rid 口径）命中",
           _menu_visible(ET.fromstring(menu_vod_x)))
    expect("H3 _menu_visible: 无菜单节点 → False",
           not _menu_visible(ET.fromstring("<hierarchy><node text='title'/></hierarchy>")))
    expect("H3 _quality_label_text: tv_menu_quality_label 锚点提取",
           _quality_label_text(ET.fromstring(menu_vod_x)) == "720P 高清")
    expect("H3 _quality_label_text: 无锚点节点 → 空串（不回退全文搜索）",
           _quality_label_text(ET.fromstring("<hierarchy><node text='720P 高清'/></hierarchy>")) == "")
    # reviewer-5(H6)：页面文案污染防御——标题/任意文本含形态词不构成证据
    polluted_menu_x = ("<hierarchy>"
                       "<node text='倍速纪元：影视设置全攻略' bounds='[20,20][900,60]'/>"
                       "<node text='直播广场' bounds='[20,70][300,100]'/>"
                       "</hierarchy>")
    expect("H6(R5) _menu_visible: 标题含 倍速/设置/直播广场 文案但无菜单 rid → False",
           not _menu_visible(ET.fromstring(polluted_menu_x)))
    menu_live_x = ("<hierarchy>"
                   "<node resource-id='com.wintersold1er.bilitv:id/bottom_bar' bounds='[0,500][1280,720]'>"
                   "<node resource-id='com.wintersold1er.bilitv:id/btn_menu_quality' bounds='[300,600][420,640]'>"
                   "<node text='720P 高清' resource-id='com.wintersold1er.bilitv:id/tv_menu_quality_label' bounds='[310,605][410,635]'/>"
                   "</node>"
                   "<node resource-id='com.wintersold1er.bilitv:id/btn_menu_settings' bounds='[900,600][1000,640]'>"
                   "<node text='设置' bounds='[910,605][950,635]'/>"
                   "</node>"
                   "<node resource-id='com.wintersold1er.bilitv:id/btn_menu_live_square' bounds='[1000,600][1120,640]'>"
                   "<node text='直播广场' bounds='[1010,605][1110,635]'/>"
                   "</node>"
                   "</node></hierarchy>")
    # P0 封面预览页（GM-038）真 dump 口径 fixture（round-004 实测形态）：
    # preview_overlay + preview_cover(desc 播放) + tv_preview_title +
    # btn_preview_play(text/desc 播放, focused=true, bounds [60,605][208,645])。
    preview_x = ("<hierarchy>"
                 "<node resource-id='com.wintersold1er.bilitv:id/root_player' bounds='[0,0][1280,720]'>"
                 "<node resource-id='com.wintersold1er.bilitv:id/player_view' bounds='[0,0][1280,720]'/>"
                 "<node resource-id='com.wintersold1er.bilitv:id/preview_overlay' bounds='[0,0][1280,720]'>"
                 "<node resource-id='com.wintersold1er.bilitv:id/preview_cover' content-desc='播放' bounds='[0,0][1280,720]'/>"
                 "<node resource-id='com.wintersold1er.bilitv:id/tv_preview_title' text='某 VOD 标题' bounds='[60,470][640,510]'/>"
                 "<node resource-id='com.wintersold1er.bilitv:id/btn_preview_play' text='播放' bounds='[60,605][208,645]' clickable='true' focused='true'/>"
                 "</node>"
                 "</node>"
                 "</hierarchy>")
    # P0 播放态（直进播放器/预览关闭后）：无预览锚点；btn_play_state desc 同为
    # 「播放」、标题可为任意文本——用于验证不误判预览页且不误发起播键。
    playing_x = ("<hierarchy>"
                 "<node resource-id='com.wintersold1er.bilitv:id/root_player' bounds='[0,0][1280,720]'>"
                 "<node resource-id='com.wintersold1er.bilitv:id/player_view' bounds='[0,0][1280,720]'/>"
                 "<node resource-id='com.wintersold1er.bilitv:id/bottom_bar' bounds='[0,500][1280,720]'>"
                 "<node resource-id='com.wintersold1er.bilitv:id/player_progress_row' bounds='[60,485][1220,525]'>"
                 "<node resource-id='com.wintersold1er.bilitv:id/btn_play_state' content-desc='播放' bounds='[60,494][84,515]'/>"
                 "<node resource-id='com.wintersold1er.bilitv:id/player_seek_bar' bounds='[104,485][1220,525]'/>"
                 "</node>"
                 "</node>"
                 "</node>"
                 "</hierarchy>")
    # 播放态但控制条自动隐藏（vod-playing 实测形态）：仅 player 面锚点。
    playing_plain_x = ("<hierarchy>"
                       "<node resource-id='com.wintersold1er.bilitv:id/root_player' bounds='[0,0][1280,720]'>"
                       "<node resource-id='com.wintersold1er.bilitv:id/player_view' bounds='[0,0][1280,720]'/>"
                       "</node>"
                       "</hierarchy>")
    # UGC 进 PlayerActivity 首帧加载态（showLoading → fetchView 异步回调 → showPreview）：
    # 预览页尚未上屏，须等待而不能误判直进播放器。
    preview_loading_x = ("<hierarchy>"
                         "<node resource-id='com.wintersold1er.bilitv:id/root_player' bounds='[0,0][1280,720]'>"
                         "<node resource-id='com.wintersold1er.bilitv:id/player_view' bounds='[0,0][1280,720]'/>"
                         "<node resource-id='com.wintersold1er.bilitv:id/loading_scrim' bounds='[0,0][1280,720]'/>"
                         "<node text='加载中...' resource-id='com.wintersold1er.bilitv:id/tv_player_loading' "
                         "bounds='[600,400][680,430]'/>"
                         "</node>"
                         "</hierarchy>")
    _mv_root = ET.fromstring(menu_vod_x)
    _fv, _fl = _menu_form_hits(_mv_root)
    expect("H6(R5) _menu_form_hits: VOD fixture → vod={btn_menu_next,btn_menu_speed}、live 空",
           sorted(_fv) == ["btn_menu_next", "btn_menu_speed"] and _fl == [], str((_fv, _fl)))
    _fv2, _fl2 = _menu_form_hits(ET.fromstring(menu_live_x))
    expect("H6(R5) _menu_form_hits: 直播 fixture（btn_menu_live_square）→ live 命中、vod 空",
           _fv2 == [] and _fl2 == ["btn_menu_live_square"], str((_fv2, _fl2)))
    expect("H6(R5) _menu_form_hits: 标题污染页（倍速/直播广场 文案）→ 双空（文案非形态证据）",
           _menu_form_hits(ET.fromstring(polluted_menu_x)) == ([], []))
    _anchor = _node_by_rid(_mv_root, "btn_menu_settings")
    expect("H6(R5) _node_by_rid: btn_menu_settings 容器锚点命中（bounds 可解析）",
           _anchor is not None
           and parse_bounds(_anchor.get("bounds")) == (900, 600, 1000, 640))
    expect("H6(R5) _node_by_rid: 同名文案节点（标题「设置」无 rid）不作锚点 → None",
           _node_by_rid(ET.fromstring(polluted_menu_x), "btn_menu_settings") is None)

    # ---- H3 菜单保活（round-001 根因修复：dump 实测 2–5s > 3s 自动隐藏 →
    #      捕获期间 DPAD_UP 保活恒可见；源码口径 dispatchKeyEvent 收口重置计时）----
    expect("H3(ka) 保活键 = DPAD_UP(19)，且非 BACK/OK/ENTER/MENU/LEFT/RIGHT"
           "（源码口径：seekRelative 快进快退/播暂切换/收菜单均有副作用）",
           MENU_KEEPALIVE_KEY == "DPAD_UP" and keycode_for(MENU_KEEPALIVE_KEY) == 19
           and keycode_for(MENU_KEEPALIVE_KEY) not in {4, 21, 22, 23, 66, 82})
    expect("H3(ka) 保活间隔默认 <菜单自动隐藏 3s（重置必先到期前送达）",
           0 < MENU_KEEPALIVE_INTERVAL_S < 3.0, str(MENU_KEEPALIVE_INTERVAL_S))

    # tick 单发：恰好一次 input keyevent 19（无其它键/命令混入）
    class _KaRndStub:
        """仅承载 .dev 的最小替身（_menu_keepalive_tick 只访问 rnd.dev）。"""

        def __init__(self, dev):
            self.dev = dev

    ka_dev = FakeDev()
    _menu_keepalive_tick(_KaRndStub(ka_dev))
    expect("H3(ka) tick 单发 = 恰好一次 input keyevent 19",
           [e for e in ka_dev.events if e[0] == "sh"] == [("sh", "input keyevent 19")],
           str(ka_dev.events))

    # 循环确定性计数：注入 tick 第 3 次发送后置 stop → 返回 3（不恒真：多发/死循环均 BAD）
    _ka_stop = threading.Event()
    _ka_cnt = {"n": 0}

    def _ka_tick_stop3(_rnd):
        _ka_cnt["n"] += 1
        if _ka_cnt["n"] >= 3:
            _ka_stop.set()

    _ka_ret = _menu_keepalive_loop(None, _ka_stop, interval=0.005, tick=_ka_tick_stop3)
    expect("H3(ka) 循环: 注入 tick 第 3 次后 stop → 返回 3（无多发/无死循环）",
           _ka_ret == 3 and _ka_cnt["n"] == 3, str((_ka_ret, _ka_cnt["n"])))

    # 循环异常防御：tick 抛错 → 停止并返回已发数（不向上炸主流程）
    def _ka_tick_boom(_rnd):
        raise RoundError("adb 通道模拟异常")

    _ka_stop2 = threading.Event()

    class _KaLogStub:
        def log(self, msg):
            pass

    try:
        _ka_ret2 = _menu_keepalive_loop(_KaLogStub(), _ka_stop2, interval=0.005,
                                        tick=_ka_tick_boom)
        expect("H3(ka) 循环: tick 抛错 → 吞错停止返回 0（保活失效交重试轮，不炸主流程）",
               _ka_ret2 == 0, str(_ka_ret2))
    except Exception as e:
        expect("H3(ka) 循环: tick 抛错 → 吞错停止返回 0（不炸主流程）", False, repr(e))

    # ---- H3(ka) _open_menu_and_dump 集成（FakeDev + 虚拟时钟 + 真实时延 uidump）----
    # 场景 A（round-001 回归形态）：第 1 轮 dump 为菜单收起形态（无菜单 rid）、
    # 第 2 轮命中 VOD 菜单 → used==2；捕获期间保活键真实发出（计数替身）；
    # 全程键集合 ⊆ {DPAD_DOWN=20, DPAD_UP=19}（无 BACK/OK/LEFT/RIGHT/MENU 副作用键）。
    real_time_mod = time

    class _SlowUidumpDev(FakeDev):
        """uidump 真实时延替身：单次 0.1s 真实睡眠（虚拟时钟下 instant sleep
        不可靠）——覆盖保活间隔，保证 dump 窗口内保活线程至少一发（stop 只能在
        dump 返回 ≥0.1s 真实时间后置位，首个 tick 必落在窗口内）。"""

        def uidump(self, remote):
            real_time_mod.sleep(0.1)
            return super().uidump(remote)

    menu_hidden_x = ("<hierarchy>"
                     "<node resource-id='com.wintersold1er.bilitv:id/player_view' bounds='[0,0][1280,720]'>"
                     "<node resource-id='com.wintersold1er.bilitv:id/top_bar' bounds='[0,0][1280,60]'/>"
                     "</node>"
                     "</hierarchy>")
    with tempfile.TemporaryDirectory() as td:
        dev = _SlowUidumpDev()
        dev.fg = PKG + "/.PlayerActivity"
        dev.uidump_responses = [menu_hidden_x.encode(), menu_vod_x.encode()]
        dev.screencap_plan = [True, True]
        rnd = Round(td, dev)
        rnd.geometry = (1280, 720, 1.25)
        rnd.begin(STEPS[13])
        _orig_tick = _menu_keepalive_tick
        _ka_hits = {"n": 0}

        def _counting_tick(_rnd):
            _ka_hits["n"] += 1
            _orig_tick(_rnd)

        globals()["_menu_keepalive_tick"] = _counting_tick
        try:
            ok_a, root_a, p_a, used_a = _open_menu_and_dump(rnd, "ka-t", attempts=2,
                                                            ka_interval=0.02)
        finally:
            globals()["_menu_keepalive_tick"] = _orig_tick
        keycodes = [int(e[1].rsplit(" ", 1)[-1]) for e in dev.events
                    if e[0] == "sh" and e[1].startswith("input keyevent ")]
        expect("H3(ka) 集成A: 第1轮收起形态未命中 → 第2轮命中（used==2, ok）",
               ok_a and root_a is not None and used_a == 2, str((ok_a, used_a)))
        expect("H3(ka) 集成A: 命中轮 dump 含菜单 rid（btn_menu_next 在档）",
               p_a is not None and "btn_menu_next" in Path(p_a).read_text(encoding="utf-8"))
        expect("H3(ka) 集成A: 捕获期间保活键真实发出（≥2 次 DPAD_UP）",
               _ka_hits["n"] >= 2 and keycodes.count(19) >= 2,
               str((_ka_hits["n"], keycodes)))
        expect("H3(ka) 集成A: 全程键集合 ⊆ {DOWN=20, UP=19}（无副作用键混入）",
               set(keycodes) <= {20, 19}, str(keycodes))
        rnd.close()

    # 场景 B：dump 通道全失败（uidump 恒 None）→ ok=False、用满 attempts 轮，
    # 保活仍在每轮发出（失败路径不静默跳过保活）。
    with tempfile.TemporaryDirectory() as td:
        dev = _SlowUidumpDev()
        dev.fg = PKG + "/.PlayerActivity"
        dev.uidump_responses = []          # uidump 恒 None → Round.dump 两次重试均失败
        dev.screencap_plan = [True] * 6
        rnd = Round(td, dev)
        rnd.geometry = (1280, 720, 1.25)
        rnd.begin(STEPS[13])
        _orig_tick = _menu_keepalive_tick
        _ka_hits = {"n": 0}

        def _counting_tick2(_rnd):
            _ka_hits["n"] += 1
            _orig_tick(_rnd)

        globals()["_menu_keepalive_tick"] = _counting_tick2
        try:
            ok_b, root_b, _p_b, used_b = _open_menu_and_dump(rnd, "ka-f", attempts=2,
                                                             ka_interval=0.02)
        finally:
            globals()["_menu_keepalive_tick"] = _orig_tick
        expect("H3(ka) 集成B: dump 全失败 → ok=False/None、用满 2 轮（不伪造命中）",
               not ok_b and root_b is None and used_b == 2, str((ok_b, root_b, used_b)))
        expect("H3(ka) 集成B: 失败路径保活仍发出（≥2 次）", _ka_hits["n"] >= 2,
               str(_ka_hits["n"]))
        rnd.close()

    # ---- step14/Round-005：保活挂起闸门（uidump 空闲窗口）----
    # A) 循环 pause 闸门：挂起期间不发键，恢复后继续保活；stop 后线程退出。
    _pz_stop = threading.Event()
    _pz_pause = threading.Event()
    _pz_n = {"n": 0}

    def _pz_tick(_rnd):
        _pz_n["n"] += 1

    _pz_pause.set()
    _pz_th = threading.Thread(
        target=lambda: _menu_keepalive_loop(
            None, _pz_stop, interval=0.005, tick=_pz_tick, pause_evt=_pz_pause),
        daemon=True)
    _pz_th.start()
    real_time_mod.sleep(0.06)
    _pz_paused_n = _pz_n["n"]
    _pz_pause.clear()
    real_time_mod.sleep(0.06)
    _pz_resumed_n = _pz_n["n"]
    _pz_stop.set()
    _pz_th.join(timeout=1.0)
    expect("KA-pause 循环: 挂起期间不发保活键（n==0，uidump 空闲窗口）",
           _pz_paused_n == 0, str(_pz_paused_n))
    expect("KA-pause 循环: 恢复后继续保活且 stop 后线程退出",
           _pz_resumed_n > 0 and not _pz_th.is_alive(),
           str((_pz_resumed_n, _pz_th.is_alive())))

    # B) 集成：uidump 执行期间不得有任何按键注入；dump 前末发保活键、dump 后
    #    补发保活键（给调用方留足 3s 菜单可见窗口）；结束后无保活线程泄漏。
    class _KaDumpProbeDev(FakeDev):
        def __init__(self):
            super().__init__()
            self.during_dump_keys = []

        def uidump(self, remote):
            def _key_n():
                return sum(1 for e in self.events
                           if e[0] == "sh" and str(e[1]).startswith("input keyevent"))
            before = _key_n()
            real_time_mod.sleep(0.08)     # interval=0.01 下若未挂起必发多枚键
            after = _key_n()
            self.during_dump_keys.append(after - before)
            return super().uidump(remote)

    with tempfile.TemporaryDirectory() as td:
        dev = _KaDumpProbeDev()
        dev.fg = PKG + "/.PlayerActivity"
        dev.uidump_responses = [menu_vod_x.encode()]
        dev.screencap_plan = [True]
        rnd = Round(td, dev)
        rnd.geometry = (1280, 720, 1.25)
        rnd.begin(STEPS[13])
        _th_before = {t.name for t in threading.enumerate()}
        ok_p, root_p, _p_p, used_p = _open_menu_and_dump(
            rnd, "ka-pause", attempts=1, ka_interval=0.01, ka_settle=0.01)
        _th_after = {t.name for t in threading.enumerate()}
        ev = dev.events
        _uid_idx = next((i for i, e in enumerate(ev) if e[0] == "uidump"), None)
        _key_ev = [e[1] for e in ev if e[0] == "sh"
                   and str(e[1]).startswith("input keyevent ")]
        _keys_pre = (sum(1 for e in ev[:_uid_idx] if e[0] == "sh"
                         and str(e[1]).startswith("input keyevent "))
                     if _uid_idx is not None else 0)
        _keys_post = (sum(1 for e in ev[_uid_idx + 1:] if e[0] == "sh"
                          and str(e[1]).startswith("input keyevent "))
                      if _uid_idx is not None else 0)
        expect("KA-dump: 挂起保活后 uidump 期间 0 次按键注入（idle 窗口）",
               ok_p and used_p == 1 and dev.during_dump_keys == [0],
               str((ok_p, dev.during_dump_keys)))
        expect("KA-dump: dump 前末发保活键重置自动隐藏 + dump 后补发保活键；键集⊆{UP,DOWN}",
               _keys_pre >= 2 and _keys_post >= 1
               and {int(c.rsplit(" ", 1)[-1]) for c in _key_ev} <= {19, 20},
               str((_keys_pre, _keys_post, _key_ev)))
        expect("KA-dump: 结束后无 menu-ka 保活线程泄漏",
               not [n for n in (_th_after - _th_before) if n.startswith("menu-ka-")]
               and not [t for t in threading.enumerate() if t.name.startswith("menu-ka-")],
               str(_th_after - _th_before))
        rnd.close()

    # ---- reviewer-8 缺陷1：保活键走 shr 结构化通道——真实失败语义（rc≠0/超时）----
    # 旧实现 Device.sh 只取 stdout、丢弃 rc/stderr、超时返回空串：未送达的键
    # 被计为成功保活、循环不 WARN 不停止。以下用 FakeDev.shr_override 注入
    # 真实 CmdResult 失败语义（非直接抛异常替身）。
    ka_dev_rc1 = FakeDev()
    ka_dev_rc1.shr_override = CmdResult(1, "", "input: 注入失败")
    try:
        _menu_keepalive_tick(_KaRndStub(ka_dev_rc1))
        expect("R8-1 tick: shr rc=1 → RoundError（旧实现吞失败记成功）", False)
    except RoundError as e:
        expect("R8-1 tick: shr rc=1 → RoundError（消息含 rc 与 stderr）",
               "rc=1" in str(e) and "注入失败" in str(e), str(e))

    ka_dev_to = FakeDev()
    ka_dev_to.shr_override = CmdResult(None, "", "timeout(2s)", timed_out=True)
    try:
        _menu_keepalive_tick(_KaRndStub(ka_dev_to))
        expect("R8-1 tick: shr 超时(timed_out=True) → RoundError（旧实现空串正常返回）", False)
    except RoundError as e:
        expect("R8-1 tick: shr 超时 → RoundError（消息含超时语义与秒数）",
               "超时" in str(e) and "2.0s" in str(e), str(e))

    # 循环 + 真实失败 tick（经 shr rc=1 通道语义，非直接抛异常替身）：
    # 停止并如实计数——success=0/attempts=1，WARN 含原因与计数
    _r8_logs = []

    class _KaLogCollect:
        def log(self, m):
            _r8_logs.append(m)

    _r8_stats = {"attempts": 0, "success": 0}

    def _real_fail_tick(_rnd):
        _menu_keepalive_tick(_KaRndStub(ka_dev_rc1))

    _ka_ret3 = _menu_keepalive_loop(_KaLogCollect(), threading.Event(), interval=0.005,
                                    tick=_real_fail_tick, stats=_r8_stats)
    expect("R8-1 循环: 真实失败 tick(shr rc=1) → success=0/attempts=1，WARN 含原因+计数",
           _ka_ret3 == 0 and _r8_stats == {"attempts": 1, "success": 0}
           and any("WARN" in m and "rc=1" in m and "第 1 次尝试" in m for m in _r8_logs),
           str((_ka_ret3, _r8_stats, _r8_logs)))

    # ---- reviewer-8 缺陷2：interval/attempts 参数校验 ----
    # 旧行为：interval=0/负 → Event.wait 立即返回高频洪泛；≥3 → 保活必晚于
    # 自动隐藏；attempts≤0 静默返回 (False,None,None,0)；非整数抛裸 TypeError。
    for bad_iv in ("0", "-1.5", "3.0", "abc", "nan", "inf"):
        try:
            parse_keepalive_interval(bad_iv)
            expect(f"R8-2 interval={bad_iv} → RoundError", False)
        except RoundError:
            expect(f"R8-2 interval={bad_iv} → RoundError", True)
    expect("R8-2 interval=1.0/0.02 合法（0.02<软下限 0.1 为自测注入值，不拒绝）",
           parse_keepalive_interval(1.0) == 1.0 and parse_keepalive_interval("0.02") == 0.02)
    for bad_att in (0, -1, 11, 2.5, "3", True):
        try:
            validate_menu_attempts(bad_att)
            expect(f"R8-2 attempts={bad_att!r} → RoundError", False)
        except RoundError:
            expect(f"R8-2 attempts={bad_att!r} → RoundError", True)
    expect("R8-2 attempts=1/10 边界合法",
           validate_menu_attempts(1) == 1 and validate_menu_attempts(10) == 10)
    # ---- step14/Round-005：退避参数域与指数退避策略 ----
    expect("KA-retry 常量: 0 ≤ settle < 3s（菜单自动隐藏）且 0 ≤ backoff ≤ max",
           0 <= MENU_KA_DUMP_SETTLE_S < MENU_KEEPALIVE_MAX_S
           and 0 <= MENU_DUMP_BACKOFF_BASE_S <= MENU_DUMP_BACKOFF_MAX_S,
           str((MENU_KA_DUMP_SETTLE_S, MENU_DUMP_BACKOFF_BASE_S,
                MENU_DUMP_BACKOFF_MAX_S)))
    for bad_sec in ("-0.1", "nan", "inf", "abc", None):
        try:
            parse_nonneg_seconds(bad_sec, "ka_settle")
            expect(f"KA-retry parse_nonneg_seconds({bad_sec!r}) → RoundError", False)
        except RoundError:
            expect(f"KA-retry parse_nonneg_seconds({bad_sec!r}) → RoundError", True)
    expect("KA-retry 退避: attempt 1/2/3 指数增长并封顶 cap（非固定短周期）",
           _menu_retry_backoff(1, base=0.5, cap=2.0) == 0.5
           and _menu_retry_backoff(2, base=0.5, cap=2.0) == 1.0
           and _menu_retry_backoff(3, base=0.5, cap=2.0) == 2.0
           and _menu_retry_backoff(9, base=0.5, cap=2.0) == 2.0,
           str([_menu_retry_backoff(i, base=0.5, cap=2.0) for i in range(1, 10)]))
    for bad_att_b in (0, -1, 1.5, True):
        try:
            _menu_retry_backoff(bad_att_b, base=0.5, cap=2.0)
            expect(f"KA-retry attempt={bad_att_b!r} → RoundError", False)
        except RoundError:
            expect(f"KA-retry attempt={bad_att_b!r} → RoundError", True)
    # _open_menu_and_dump 入口校验：拒绝必须发生在接触设备之前——tripwire 替身
    # 任何属性访问即失败（比 rnd=None 更强：证明校验先于任何设备操作）。
    class _KaTripwire:
        def __getattr__(self, name):
            raise AssertionError(f"校验前访问了 {name}（校验须先于设备接触）")

    for kw in ({"attempts": 0}, {"attempts": 2.5}, {"attempts": True},
               {"ka_interval": 0}, {"ka_interval": -0.5}, {"ka_interval": 3.0},
               {"ka_settle": -0.1}, {"ka_settle": 3.0}, {"ka_settle": "nan"},
               {"ka_backoff": -1}, {"ka_backoff": "abc"},
               {"ka_backoff": 0.5, "ka_backoff_max": 0.1}):
        try:
            _open_menu_and_dump(_KaTripwire(), "r8-x", **kw)
            expect(f"R8-2 入口 {kw} → RoundError（接触设备前）", False)
        except RoundError:
            expect(f"R8-2 入口 {kw} → RoundError（接触设备前）", True)
        except AssertionError as e:
            expect(f"R8-2 入口 {kw} → RoundError（接触设备前）", False, str(e))

    # ---- reviewer-8 缺陷3：实时计数 / 短超时 / join 生命周期 ----
    # 旧行为：tick 无短超时（默认 60s）；join(timeout=5) 不查 is_alive；
    # state["n"] 只在循环返回后赋值——join 超时记 0 次而实际已发按键。
    expect("R8-3 tick 单发超时 2s 明确 < join 宽限 5s（超时判失败不拖 join）",
           0 < MENU_KEEPALIVE_TICK_TIMEOUT_S < MENU_KA_JOIN_TIMEOUT_S,
           str((MENU_KEEPALIVE_TICK_TIMEOUT_S, MENU_KA_JOIN_TIMEOUT_S)))

    # 实时计数：主线程在循环线程未返回期间读 stats（旧实现只能等线程返回）
    _r8_live_stats = {"attempts": 0, "success": 0}
    _r8_live_lock = threading.Lock()
    _r8_live_stop = threading.Event()

    def _slow_count_tick(_rnd):
        real_time_mod.sleep(0.02)

    def _live_loop():
        _menu_keepalive_loop(None, _r8_live_stop, interval=0.01, tick=_slow_count_tick,
                             stats=_r8_live_stats, stats_lock=_r8_live_lock)

    _r8_live_th = threading.Thread(target=_live_loop, daemon=True)
    _r8_live_th.start()
    real_time_mod.sleep(0.2)   # 每轮 ~0.03s → 此刻应 ~6 发；下限断言 ≥2 防负载抖动
    with _r8_live_lock:
        _r8_mid_att, _r8_mid_suc = _r8_live_stats["attempts"], _r8_live_stats["success"]
    _r8_live_stop.set()
    _r8_live_th.join(timeout=2)
    expect("R8-3 实时计数: 主线程中途读(线程未返回) success≥2 且 attempts-success≤1",
           (not _r8_live_th.is_alive()) and _r8_mid_suc >= 2 and _r8_mid_att - _r8_mid_suc <= 1,
           str((_r8_mid_att, _r8_mid_suc, _r8_live_th.is_alive())))

    # 慢 tick + 短 join 注入（确定性）：join 超时 → WARN 与二次宽限；返回后除
    # 至多一发在飞自然结束外不再发新键；保活计数行按读取时刻如实记录。
    with tempfile.TemporaryDirectory() as td:
        # 确定性：截图阶段等保活线程先进入慢 tick（持 tick 锁在飞），再让主线程
        # 走到 pause/取锁——稳定覆盖「在飞 tick 阻塞 uidump 挂起」的超时路径。
        _slow_started = threading.Event()

        class _SlowShotDev(_SlowUidumpDev):
            def screencap(self, path):
                _slow_started.wait(timeout=1.0)
                return super().screencap(path)

        dev = _SlowShotDev()
        dev.fg = PKG + "/.PlayerActivity"
        dev.uidump_responses = [menu_hidden_x.encode()]   # 单轮收起形态 → attempts=1 返回
        dev.screencap_plan = [True] * 4
        rnd = Round(td, dev)
        rnd.geometry = (1280, 720, 1.25)
        rnd.begin(STEPS[13])
        _r8_logs2 = []
        _orig_rnd_log = rnd.log
        rnd.log = lambda m: (_r8_logs2.append(m), _orig_rnd_log(m))[1]
        _r8_slow_n = {"n": 0}

        def _slow_ka_tick(_rnd):
            _r8_slow_n["n"] += 1
            _slow_started.set()
            real_time_mod.sleep(0.5)   # 在飞时长 > join 宽限(0.05×2)

        _open_menu_and_dump(rnd, "ka-slow", attempts=1, ka_interval=0.01,
                            ka_tick=_slow_ka_tick, ka_join_timeout=0.05)
        _r8_at_return = _r8_slow_n["n"]
        real_time_mod.sleep(0.7)       # 排空：在飞 tick 结束，stop 已置位 → 无新键
        _r8_at_drain = _r8_slow_n["n"]
        real_time_mod.sleep(0.15)
        expect("R8-3 join超时: 保活线程宽限内未退出 → WARN(二次宽限)记录",
               any("保活线程" in m and "WARN" in m for m in _r8_logs2), str(_r8_logs2))
        expect("R8-3 join超时: 返回后不再发新保活键（至多一发在飞结束，计数稳定）",
               _r8_at_return >= 1 and _r8_slow_n["n"] == _r8_at_return == _r8_at_drain,
               str((_r8_at_return, _r8_at_drain, _r8_slow_n["n"])))
        _ka_line = [m for m in _r8_logs2 if m.startswith("保活:")]
        _m_att = re.search(r"尝试 (\d+)", _ka_line[0]) if _ka_line else None
        expect("R8-3 join超时: 保活计数行如实记录（含尝试字段≥1 揭示在飞；旧实现无线程未返回即记 0）",
               len(_ka_line) == 1 and _m_att is not None and int(_m_att.group(1)) >= 1,
               str(_ka_line))
        rnd.close()

    # ---- H7 logcat 切片命令（tag 白名单，无裸 BiliTV/-i）----
    cmd_sl = logcat_slice_cmd(("BiliTV.Player", "AndroidRuntime"), tail=300)
    expect("H7 切片命令: *:S 静默 + 显式 tag :V",
           "*:S" in cmd_sl and "BiliTV.Player:V" in cmd_sl and "AndroidRuntime:V" in cmd_sl
           and "tail -n 300" in cmd_sl)
    expect("H7 切片命令: 无 grep/-i（裸 BiliTV 大小写不敏感匹配根除）",
           "grep" not in cmd_sl and " -i" not in cmd_sl)
    try:
        logcat_slice_cmd(("bad tag!",))
        expect("H7 切片命令: 非法 tag → RoundError", False)
    except RoundError:
        expect("H7 切片命令: 非法 tag → RoundError", True)
    try:
        logcat_slice_cmd(())
        expect("H7 切片命令: 空白名单 → RoundError", False)
    except RoundError:
        expect("H7 切片命令: 空白名单 → RoundError", True)

    # ---- Round-007 step12：播放器日志状态解析（当前进程过滤 + 末态口径）----
    _p_log = "\n".join([
        "12-19 19:29:49.428 I/BiliTV.Player(65243): onPlaybackStateChanged: READY, "
        "playWhenReady=false, buffered=19500, duration=-9223372036854775807",
        "12-19 19:30:21.391 I/BiliTV.Player( 9602): onPlaybackStateChanged: READY, "
        "playWhenReady=true, buffered=14883, duration=31300",
        "12-19 19:30:46.478 I/BiliTV.Player( 9602): onPlaybackStateChanged: ENDED, "
        "playWhenReady=true, buffered=31300, duration=31300",
        "12-19 19:30:46.478 I/BiliTV.Player( 9602): onIsPlayingChanged: false",
        "12-19 19:30:49.047 I/BiliTV.Player( 9602): menu shown",
        "12-19 19:30:53.238 I/BiliTV.Player( 9602): menu hidden",
    ])
    _snap = parse_player_log_state(_p_log, pid="9602")
    expect("R7 step12: 播放器日志解析取当前 pid 末态（ENDED/pwr=true/isPlaying=false/menu=hidden）",
           _snap is not None and _snap["state"] == "ENDED" and _snap["pwr"] is True
           and _snap["is_playing"] is False and _snap["menu"] == "hidden"
           and _snap["state_line"].endswith("duration=31300"), str(_snap))
    _snap_old = parse_player_log_state(_p_log, pid="65243")
    expect("R7 step12: 按 pid 精确过滤（旧进程 65243 仅见其 READY playWhenReady=false）",
           _snap_old is not None and _snap_old["state"] == "READY"
           and _snap_old["pwr"] is False, str(_snap_old))
    expect("R7 step12: 无当前进程日志 → None（不采信历史进程状态）",
           parse_player_log_state(_p_log, pid="9999") is None)

    # ---- reviewer-4 缺陷 1：指纹含时间戳 + kv 无损 ----
    m_hdr = "Dump of the media.metrics process:\nMetrics gathering: enabled\n"
    snap_t1 = metrics_snapshot_text(
        m_hdr + "    0: {audio.focus, (12-12 01:00:00.000), (10092, 0, 10092), (event#=req)}\n",
        pid="9999", uid="10092")
    snap_t2 = metrics_snapshot_text(
        m_hdr + "    0: {audio.focus, (12-12 02:00:00.000), (10092, 0, 10092), (event#=req)}\n",
        pid="9999", uid="10092")
    expect("R4-1: 同内容仅时间戳不同（序号复用/淘汰）→ 计 1 新增",
           metrics_new_ids(snap_t1, snap_t2) == 1)
    attrs1 = "{ Content type: AUDIO_CONTENT_TYPE_UNKNOWN Usage: AUDIO_USAGE_MEDIA Flags: 0xa00 Tags:  }"
    attrs2 = "{ Content type: AUDIO_CONTENT_TYPE_MOVIE Flags: 0xb00 Tags: x }"

    def _attr_snap(attrs, port):
        return metrics_snapshot_text(
            m_hdr + (f"    0: {{audiotrack, (12-17 11:58:35.866), (10093, 0, 10093), "
                     f"(android.media.audiotrack.attributes={attrs}, "
                     f"android.media.audiotrack.portId={port})}}\n"),
            pid="9999", uid="10093")
    sa_r, sb_r = _attr_snap(attrs1, 140), _attr_snap(attrs2, 140)
    expect("R4-1: 含空格/嵌套花括号 kv 变化 → 可识别（1 新增）",
           metrics_new_ids(sa_r, sb_r) == 1)
    expect("R4-1: 同内容重复快照 → 0 新增", metrics_new_ids(sa_r, _attr_snap(attrs1, 140)) == 0)
    rec_round = snapshot_records(sa_r)
    expect("R4-1: 快照 kv 无损往返（attributes 完整/tstr 保留）",
           bool(rec_round)
           and rec_round[0]["kv"].get("android.media.audiotrack.attributes") == attrs1
           and rec_round[0]["kv"].get("android.media.audiotrack.portId") == "140"
           and rec_round[0]["tstr"] == "12-17T11:58:35.866")
    snap_ev1 = metrics_snapshot_text(
        m_hdr + "    0: {audio.focus, (12-12 01:00:00.000), (10092, 0, 10092), (event#=req)}\n"
                "    1: {audio.track.92, (12-12 01:00:01.000), (audioserver, 0, 1041), (event#=stop)}\n",
        pid="9999", uid="10092")
    snap_ev2 = metrics_snapshot_text(
        m_hdr + "    0: {audio.track.92, (12-12 01:00:01.000), (audioserver, 0, 1041), (event#=stop)}\n"
                "    1: {audio.focus, (12-12 03:00:00.000), (10092, 0, 10092), (event#=req)}\n",
        pid="9999", uid="10092")
    expect("R4-1: 旧记录淘汰+同内容新记录（序号复用、时间不同）→ 1 新增",
           metrics_new_ids(snap_ev1, snap_ev2) == 1)
    # 括号形态 ts（epoch）在快照往返中保留
    snap_br = metrics_snapshot_text(
        "Dump of the media.metrics process:\nMetrics gathering: enabled\n"
        "  1: [media:frame:101:10041:com.x::1001::1700000000000000000:2:a=1:]\n", pid="1001")
    rec_br = snapshot_records(snap_br)
    expect("R4-1: 括号形态 epoch ts 快照往返保留",
           bool(rec_br) and rec_br[0]["ts"] == 1700000000, str(rec_br[:1]))

    # pngstat 判据（经模块函数）
    import numpy as np
    from PIL import Image
    with tempfile.TemporaryDirectory() as td:
        black_p = Path(td) / "b.png"
        Image.fromarray(np.zeros((32, 32), dtype=np.uint8), "L").convert("RGB").save(black_p)
        grad_p = Path(td) / "g.png"
        Image.fromarray(np.tile(np.arange(32, dtype=np.uint8), (32, 1)), "L").convert("RGB").save(grad_p)
        v1, _ = pngstat.check_not_blank(str(black_p))
        v2, _ = pngstat.check_not_blank(str(grad_p))
        expect("pngstat 纯黑 FAIL / 渐变 PASS", v1 == "FAIL" and v2 == "PASS")
        dd = pngstat.mean_diff(str(grad_p), str(grad_p))
        expect("pngstat 自 diff == 0", dd["meandiff"] == 0.0)

    # 已知缺陷 key 提取
    with tempfile.TemporaryDirectory() as td:
        bp = Path(td) / "prev.json"
        bp.write_text(json.dumps({"steps": [{"step": "07", "assertions": [
            {"id": "activity", "verdict": "FAIL"}, {"id": "x", "verdict": "PASS"}]}]}),
            encoding="utf-8")
        ks = known_keys_from_baseline(str(bp))
        expect("baseline key 提取: 仅 FAIL 断言", ks == {"07::activity"}, str(ks))

    # ---- reviewer-2 缺陷回归用例（缺陷1/2/4/6 + baseline/known-defects 非空分支）----
    import types as _types

    def fake_runner(kind):
        def runner(cmd, capture_output=True, timeout=None):
            if kind == "timeout":
                raise subprocess.TimeoutExpired(cmd, timeout)
            if kind == "fail":
                return _types.SimpleNamespace(returncode=3, stdout=b"", stderr=b"boom")
            return _types.SimpleNamespace(returncode=0, stdout=b"hello\n", stderr=b"")
        return runner

    # 缺陷6：命令封装 rc/stderr/超时语义（注入 runner，不碰真 adb）
    dev_ok = Device("emulator-5556", runner=fake_runner("ok"))
    r_ok = dev_ok.shr("dumpsys x")
    expect("shr: rc=0 stdout 解码", r_ok.ok and r_ok.stdout == "hello\n")
    dev_fail = Device("emulator-5556", runner=fake_runner("fail"))
    r_fail = dev_fail.shr("dumpsys x")
    expect("shr: rc≠0 stderr 保留", r_fail.rc == 3 and "boom" in r_fail.stderr)
    dev_to = Device("emulator-5556", runner=fake_runner("timeout"))
    r_to = dev_to.shr("dumpsys x", timeout=1)
    expect("shr: 超时 → rc=None/timed_out（绝不静默空串）",
           r_to.rc is None and r_to.timed_out and r_to.stdout == "")
    expect("sh: 文本兼容（超时 → 空串；关键通道必须走 shr）", dev_to.sh("x") == "")
    # step14/Round-005：uidump 失败时必须把设备侧真实报错（如 could not get idle
    # state）写入日志，而不是静默返回 None；返回语义仍为 None。
    _ud_logs = []

    def _idle_fail_runner(cmd, capture_output=True, timeout=None):
        if "uiautomator dump" in " ".join(cmd):
            return _types.SimpleNamespace(
                returncode=0, stdout=b"",
                stderr=b"ERROR: could not get idle state.\n")
        return _types.SimpleNamespace(returncode=0, stdout=b"", stderr=b"")

    dev_ud_fail = Device("emulator-5556", log=_ud_logs.append,
                         runner=_idle_fail_runner)
    expect("KA-dump Device.uidump: 失败返回 None 且日志留存 could not get idle state",
           dev_ud_fail.uidump("/sdcard/x.xml") is None
           and any("could not get idle state" in m for m in _ud_logs),
           str(_ud_logs))

    # 缺陷6：dropbox 计数结构化校验（远端 grep -c 的 0 伪装被根除）
    db_ok_txt = ("Drop box contents: 2 entries\n" + "=" * 40 + "\nProcess: " + PKG +
                 "\nSubject: x\n" + "=" * 40 + "\nProcess: system_server\n")
    db1 = FakeDev()
    db1.dropbox_raw = db_ok_txt
    ok_b, n_b, why_b = _dropbox_pkg_count(db1)
    expect("dropbox 计数: 有效头 + 本地计数（目标包 1 条）", ok_b and n_b == 1, why_b)
    db2 = FakeDev()
    db2.dropbox_raw = ""
    ok_e, _, why_e = _dropbox_pkg_count(db2)
    expect("dropbox 计数: 空输出 → 不可证", not ok_e, why_e)
    db3 = FakeDev()
    db3.dropbox_raw = "garbage no header\n"
    ok_h, _, why_h = _dropbox_pkg_count(db3)
    expect("dropbox 计数: 无 'Drop box contents' 有效头 → 不可证", not ok_h, why_h)
    ok_f, _, why_f = _dropbox_pkg_count(Device("emulator-5556", runner=fake_runner("fail")))
    expect("dropbox 计数: rc≠0 → 不可证（不再按 0 条记 PASS）", not ok_f, why_f)

    # 缺陷2：exit_code 与真实 rc 同源（smoke-2 类回归必须为 1）
    with tempfile.TemporaryDirectory() as td:
        rnd_s = Round(td, Device("emulator-5556", runner=fake_runner("ok")))
        rnd_s.steps.append({"step": "01", "slug": "home-default", "name": "n", "page": "p",
                            "expect_activity": None, "verdict": "PASS", "asserts_pass": 1,
                            "asserts_fail": 0, "asserts_unverified": 0, "duration_s": 1,
                            "screenshot": "", "notes": "", "assertions": []})
        s1, _t1, o1, rc1 = write_summary(rnd_s)
        expect("summary: 全 PASS → rc=0 且 exit_code 同源",
               rc1 == 0 and s1["exit_code"] == 0 and o1 == "PASS")
        rnd_s.steps[0]["verdict"] = "FAIL"
        rnd_s.steps[0]["assertions"] = [{"id": "activity", "verdict": "FAIL", "detail": "x"}]
        s2, _t2, o2, rc2 = write_summary(rnd_s)
        expect("summary: 有 FAIL → rc=1 且 exit_code=1", rc2 == 1 and s2["exit_code"] == 1
               and o2 == "FAIL")
        rnd_s.round_failed = True
        _s3, _t3, _o3, rc3 = write_summary(rnd_s)
        expect("summary: round_failed → rc=1", rc3 == 1 and _s3["exit_code"] == 1)
        rnd_s.close()

    # --baseline/--known-defects 非空分支：已知抑制 + 新缺陷提示
    with tempfile.TemporaryDirectory() as td:
        kd = Path(td) / "kd.json"
        kd.write_text(json.dumps({"defects": [{"step": "07", "assert_id": "activity"}]}),
                      encoding="utf-8")
        ks2 = known_keys_from_baseline(str(kd))
        expect("known-defects 提取: defects.json 格式（step::assert_id）",
               ks2 == {"07::activity"}, str(ks2))
        rnd_d = Round(td, Device("emulator-5556", runner=fake_runner("ok")))
        rnd_d.geometry = (1280, 720, 1.25)
        rnd_d.steps.append({"step": "07", "slug": "search-page", "name": "n",
                            "page": "SearchActivity", "verdict": "FAIL",
                            "assertions": [{"id": "activity", "verdict": "FAIL",
                                            "detail": "x", "expected": "", "actual": "y",
                                            "category": "app"}]})
        ds_known = build_defects(rnd_d, {"07::activity"})
        expect("build_defects: 已知缺陷命中 → is_new=False（抑制）",
               bool(ds_known) and ds_known[0]["is_new"] is False)
        ds_new = build_defects(rnd_d, set())
        expect("build_defects: 无已知集合 → is_new=True（新缺陷提示）",
               bool(ds_new) and ds_new[0]["is_new"] is True)
        rnd_d.close()

    # ---- 步骤级自测（FakeDev + 虚拟时钟，不碰设备）----
    real_time = time
    globals()["time"] = _FakeTime()
    try:
        # step07 动态区就绪纯判定 _search_dynamic_ready（轮询出口）
        _mk_root = lambda txt: ET.fromstring(
            f'<hierarchy><node text="{txt}" bounds="[0,0][10,10]"/></hierarchy>')
        expect("step07 动态判定: 大家都在搜 → 就绪",
               _search_dynamic_ready(_mk_root("大家都在搜")) is True)
        expect("step07 动态判定: 猜你想搜 → 就绪",
               _search_dynamic_ready(_mk_root("猜你想搜")) is True)
        expect("step07 动态判定: 仅静态区文案 → 未就绪",
               _search_dynamic_ready(_mk_root("综合")) is False
               and _search_dynamic_ready(_mk_root("默认排序")) is False)
        expect("step07 动态判定: root=None → 未就绪（无证据不判就绪）",
               _search_dynamic_ready(None) is False)
        expect("step07 动态判定: 空 hierarchy → 未就绪",
               _search_dynamic_ready(ET.fromstring("<hierarchy/>")) is False)

        # 缺陷1：step07 dump 全失败 → 文案断言显式 UNVERIFIED，步骤不得 PASS
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.fg = PKG + "/com.wintersold1er.bilitv.SearchActivity"
            # 07-home ×2 + 07-search-wait 轮询（dump 失败轮继续至窗口）+ 07-search ×2
            # 全部失败；超出列表 FakeDev 恒返 None，24 条留足轮询重试消耗。
            dev.uidump_responses = [None] * 24
            dev.screencap_plan = [False]
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            step_07(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step07 dump 全失败: 静态区断言记 UNVERIFIED（不静默跳过）",
                   aids.get("deep_text:搜索页静态区") == "UNVERIFIED", str(sorted(aids)))
            expect("step07 dump 全失败: 动态区两分区均记 UNVERIFIED",
                   aids.get("deep_text:搜索页动态区:猜你想搜") == "UNVERIFIED"
                   and aids.get("deep_text:搜索页动态区:大家都在搜") == "UNVERIFIED")
            expect("step07 dump 全失败: 步骤 verdict 非 PASS",
                   rnd.steps[0]["verdict"] != "PASS", rnd.steps[0]["verdict"])
            rnd.close()

        # 缺陷4：仅静态区有数据 → 动态区 UNVERIFIED 而非误报 FAIL
        # （轮询窗口内 07-search-wait 均无动态标记 → 超时，07-search 最终
        # dump 同为静态-only；多供 static_only 保证轮询次数变化不耗尽最终 dump）
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.fg = PKG + "/com.wintersold1er.bilitv.SearchActivity"
            home_x = ("<hierarchy><node text=\"搜索\" "
                      "resource-id=\"com.wintersold1er.bilitv:id/bubble_server\" "
                      "bounds=\"[100,29][138,58]\" clickable=\"true\"/></hierarchy>")
            static_only = ("<hierarchy><node text=\"综合\" bounds=\"[10,100][80,130]\"/>"
                           "<node text=\"默认排序\" bounds=\"[90,100][200,130]\"/></hierarchy>")
            dev.uidump_responses = [home_x.encode()] + [static_only.encode()] * 20
            dev.screencap_plan = [True]
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            step_07(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step07 静态区命中 → PASS",
                   aids.get("deep_text:搜索页静态区") == "PASS")
            expect("step07 动态区无数据 → UNVERIFIED 而非 FAIL（缺陷4回归）",
                   aids.get("deep_text:搜索页动态区:猜你想搜") == "UNVERIFIED"
                   and aids.get("deep_text:搜索页动态区:大家都在搜") == "UNVERIFIED"
                   and "FAIL" not in set(aids.values()), str(aids))
            rnd.close()

        # 轮询延迟到达：首轮 wait 无标记、次轮 wait 命中「大家都在搜」即停
        # （不烧满窗口），最终 07-search dump 仍独立产出并断言 PASS；
        # 「猜你想搜」本例无数据 → UNVERIFIED（数据空即隐藏，不恒真）。
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.fg = PKG + "/com.wintersold1er.bilitv.SearchActivity"
            home_x = ("<hierarchy><node text=\"搜索\" "
                      "resource-id=\"com.wintersold1er.bilitv:id/bubble_server\" "
                      "bounds=\"[100,29][138,58]\" clickable=\"true\"/></hierarchy>")
            static_only = ("<hierarchy><node text=\"综合\" bounds=\"[10,100][80,130]\"/>"
                           "<node text=\"默认排序\" bounds=\"[90,100][200,130]\"/></hierarchy>")
            hot_x = ("<hierarchy><node text=\"综合\" bounds=\"[10,100][80,130]\"/>"
                     "<node text=\"默认排序\" bounds=\"[90,100][200,130]\"/>"
                     "<node text=\"大家都在搜\" bounds=\"[10,200][200,230]\"/></hierarchy>")
            # 消费序：07-home / wait#1(静态-only) / wait#2(命中) / 07-search
            dev.uidump_responses = [home_x.encode(), static_only.encode(),
                                    hot_x.encode(), hot_x.encode()]
            dev.screencap_plan = [True]
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            step_07(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step07 轮询命中大家都在搜: hotwords PASS + 猜你想搜 UNVERIFIED + 静态 PASS",
                   aids.get("deep_text:搜索页动态区:大家都在搜") == "PASS"
                   and aids.get("deep_text:搜索页动态区:猜你想搜") == "UNVERIFIED"
                   and aids.get("deep_text:搜索页静态区") == "PASS", str(aids))
            expect("step07 轮询命中即停: 仅 wait×2 + 最终 dump（共 4 次 uidump）且 wait/07-search 证据均留档",
                   dev._uid == 4
                   and (Path(td) / "dumps" / "07-search-wait.xml").exists()
                   and (Path(td) / "dumps" / "07-search.xml").exists(),
                   f"uid={dev._uid}")
            rnd.close()

        # 轮询 OR 标记：仅「猜你想搜」到达 → 猜你想搜 PASS、大家都在搜仍 UNVERIFIED
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.fg = PKG + "/com.wintersold1er.bilitv.SearchActivity"
            home_x = ("<hierarchy><node text=\"搜索\" "
                      "resource-id=\"com.wintersold1er.bilitv:id/bubble_server\" "
                      "bounds=\"[100,29][138,58]\" clickable=\"true\"/></hierarchy>")
            static_only = ("<hierarchy><node text=\"综合\" bounds=\"[10,100][80,130]\"/>"
                           "<node text=\"默认排序\" bounds=\"[90,100][200,130]\"/></hierarchy>")
            guess_x = ("<hierarchy><node text=\"综合\" bounds=\"[10,100][80,130]\"/>"
                       "<node text=\"默认排序\" bounds=\"[90,100][200,130]\"/>"
                       "<node text=\"猜你想搜\" bounds=\"[10,200][200,230]\"/></hierarchy>")
            dev.uidump_responses = [home_x.encode(), guess_x.encode(), guess_x.encode()]
            dev.screencap_plan = [True]
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            step_07(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step07 轮询命中猜你想搜: 猜你想搜 PASS + 大家都在搜 UNVERIFIED",
                   aids.get("deep_text:搜索页动态区:猜你想搜") == "PASS"
                   and aids.get("deep_text:搜索页动态区:大家都在搜") == "UNVERIFIED"
                   and aids.get("deep_text:搜索页静态区") == "PASS", str(aids))
            rnd.close()

        # step04（MineActivity 重构）：气泡 tap → fg=MineActivity → 官方结构锚点
        # + 旧覆盖页元素不存在 + 下滚网格可见 + 底部截图失败 → diff UNVERIFIED
        # （不静默跳过）+ BACK 回 MainActivity；全程无 CENTER(23)。
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.fg = PKG + "/.MainActivity"
            nodlg = "<hierarchy><node text=\"home\" bounds=\"[0,0][10,10]\"/></hierarchy>"
            home_mine = ("<hierarchy><node text=\"个人中心\" "
                         "resource-id=\"com.wintersold1er.bilitv:id/bubble_server\" "
                         "bounds=\"[270,24][399,64]\" clickable=\"true\"/></hierarchy>")
            mine_top = ("<hierarchy>"
                        "<node resource-id=\"com.wintersold1er.bilitv:id/scroll_view\" bounds=\"[0,0][1280,720]\"/>"
                        "<node resource-id=\"com.wintersold1er.bilitv:id/info_bar\" bounds=\"[40,20][500,200]\"/>"
                        "<node text=\"常用功能\" resource-id=\"com.wintersold1er.bilitv:id/settings_title\" "
                        "bounds=\"[40,400][200,440]\"/>"
                        "<node resource-id=\"com.wintersold1er.bilitv:id/setting_rv\" bounds=\"[40,460][1240,640]\"/>"
                        "<node resource-id=\"com.wintersold1er.bilitv:id/setting_item_root\" bounds=\"[40,460][240,540]\"/>"
                        "<node text=\"设置\" resource-id=\"com.wintersold1er.bilitv:id/setting_title\" "
                        "bounds=\"[60,480][140,510]\"/>"
                        "</hierarchy>")
            mine_bot = ("<hierarchy>"
                        "<node text=\"常用功能\" resource-id=\"com.wintersold1er.bilitv:id/settings_title\" bounds=\"[40,180][200,220]\"/>"
                        "<node resource-id=\"com.wintersold1er.bilitv:id/setting_rv\" bounds=\"[40,200][1240,400]\"/>"
                        "<node resource-id=\"com.wintersold1er.bilitv:id/setting_item_root\" bounds=\"[40,200][240,280]\"/>"
                        "</hierarchy>")
            dev.uidump_responses = [nodlg.encode(), home_mine.encode(),
                                    mine_top.encode(), mine_bot.encode()]
            dev.screencap_plan = [True, False]   # 顶部 OK、底部失败
            dev.on_tap = lambda n: setattr(dev, "fg", PKG + "/.MineActivity") if n == 1 else None

            def _back_home(code, count):
                if code == 4:
                    dev.fg = PKG + "/.MainActivity"
            dev.on_key = _back_home
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            step_04(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step04 MineActivity: 官方结构锚点全 PASS（info_bar 仅日志不作断言）",
                   all(aids.get(k) == "PASS" for k in (
                       "mine_anchor:settings_title", "mine_anchor:setting_rv",
                       "mine_anchor:scroll_view", "mine_anchor:setting_grid",
                       "mine_no_legacy", "mine_scroll:grid_visible"))
                   and "mine_anchor:info_bar" not in aids, str(aids))
            expect("step04 底部截图失败: 滚动 diff 断言记 UNVERIFIED（不静默跳过）",
                   aids.get("pixel_diff:mine页滚动视觉变化") == "UNVERIFIED", str(sorted(aids)))
            expect("step04: 仅气泡 1 次 tap、无 CENTER(23)、BACK 回 MainActivity",
                   len([e for e in dev.events if e[0] == "sh"
                        and str(e[1]).startswith("input tap")]) == 1
                   and not any(e[0] == "sh" and "keyevent 23" in str(e[1])
                               for e in dev.events)
                   and aids.get("activity") == "PASS", str(sorted(aids)))
            rnd.close()
        # step04 diff PASS 正例：setting_rv bounds 下滚位移（460→200）且截图
        # 反相 → pixel_diff 真实 diff PASS（FakeDev screencap_vary）
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.fg = PKG + "/.MainActivity"
            dev.screencap_vary = True
            dev.uidump_responses = [nodlg.encode(), home_mine.encode(),
                                    mine_top.encode(), mine_bot.encode()]
            dev.on_tap = lambda n: setattr(dev, "fg", PKG + "/.MineActivity") if n == 1 else None
            dev.on_key = lambda code, count: setattr(
                dev, "fg", PKG + "/.MainActivity") if code == 4 else None
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            step_04(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step04: 几何滚动证据 + 反相截图 → pixel_diff PASS",
                   aids.get("pixel_diff:mine页滚动视觉变化") == "PASS"
                   and aids.get("mine_scroll:grid_visible") == "PASS", str(sorted(aids)))
            rnd.close()
        # step04 无溢出：setting_rv bounds 下滚前后无位移且未溢出（贴满屏）→
        # 跳过 pixel_diff（不恒 UNVERIFIED），grid_visible 以屏内 bounds 判 PASS
        mine_bot_flat = ("<hierarchy>"
                         "<node text=\"常用功能\" resource-id=\"com.wintersold1er.bilitv:id/settings_title\" bounds=\"[40,440][200,480]\"/>"
                         "<node resource-id=\"com.wintersold1er.bilitv:id/setting_rv\" bounds=\"[40,460][1240,640]\"/>"
                         "<node resource-id=\"com.wintersold1er.bilitv:id/setting_item_root\" bounds=\"[40,460][240,540]\"/>"
                         "</hierarchy>")
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.fg = PKG + "/.MainActivity"
            dev.uidump_responses = [nodlg.encode(), home_mine.encode(),
                                    mine_top.encode(), mine_bot_flat.encode()]
            dev.on_tap = lambda n: setattr(dev, "fg", PKG + "/.MineActivity") if n == 1 else None
            dev.on_key = lambda code, count: setattr(
                dev, "fg", PKG + "/.MainActivity") if code == 4 else None
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            step_04(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step04: 无滚动/溢出几何证据 → 跳过 pixel_diff 且 grid_visible PASS",
                   "pixel_diff:mine页滚动视觉变化" not in aids
                   and aids.get("mine_scroll:grid_visible") == "PASS", str(sorted(aids)))
            rnd.close()
        # step04 屏外网格项：底部 dump 仅屏外 setting_item_root → grid_visible FAIL
        mine_bot_off = ("<hierarchy>"
                        "<node resource-id=\"com.wintersold1er.bilitv:id/setting_rv\" bounds=\"[40,760][1240,900]\"/>"
                        "<node resource-id=\"com.wintersold1er.bilitv:id/setting_item_root\" bounds=\"[40,760][240,840]\"/>"
                        "</hierarchy>")
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.fg = PKG + "/.MainActivity"
            dev.uidump_responses = [nodlg.encode(), home_mine.encode(),
                                    mine_top.encode(), mine_bot_off.encode()]
            dev.on_tap = lambda n: setattr(dev, "fg", PKG + "/.MineActivity") if n == 1 else None
            dev.on_key = lambda code, count: setattr(
                dev, "fg", PKG + "/.MainActivity") if code == 4 else None
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            step_04(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step04: 底部网格项仅屏外（dump 在场≠屏内）→ grid_visible FAIL",
                   aids.get("mine_scroll:grid_visible") == "FAIL", str(sorted(aids)))
            rnd.close()
        # step04 负例：dump 含旧覆盖页 live_square_entry/会员影视榜 → mine_no_legacy FAIL
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.fg = PKG + "/.MainActivity"
            nodlg = "<hierarchy><node text=\"home\" bounds=\"[0,0][10,10]\"/></hierarchy>"
            home_mine = ("<hierarchy><node text=\"个人中心\" "
                         "resource-id=\"com.wintersold1er.bilitv:id/bubble_server\" "
                         "bounds=\"[270,24][399,64]\" clickable=\"true\"/></hierarchy>")
            legacy_top = ("<hierarchy>"
                          "<node text=\"直播广场\" "
                          "resource-id=\"com.wintersold1er.bilitv:id/live_square_entry\" "
                          "bounds=\"[100,200][300,260]\"/>"
                          "<node text=\"会员影视榜奉上~精彩一键直达\" bounds=\"[100,600][420,640]\"/>"
                          "</hierarchy>")
            dev.uidump_responses = [nodlg.encode(), home_mine.encode(),
                                    legacy_top.encode(), legacy_top.encode()]
            dev.screencap_plan = [True, True]
            dev.on_tap = lambda n: setattr(dev, "fg", PKG + "/.MineActivity") if n == 1 else None
            dev.on_key = lambda code, count: setattr(
                dev, "fg", PKG + "/.MainActivity") if code == 4 else None
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            step_04(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step04 旧覆盖页元素残留 → mine_no_legacy FAIL",
                   aids.get("mine_no_legacy") == "FAIL", str(sorted(aids)))
            rnd.close()

        # 缺陷3：step11 基线先于播放触发 + 播放会话证据 PASS
        m_base = ("Dump of the media.metrics process:\n"
                  "Metrics gathering: enabled\n"
                  "    0: {audio.focus, (12-12 01:58:35.866), (10092, 0, 10092), "
                  "(callingPackage=com.wintersold1er.bilitv, event#=requestAudioFocus, flags=0)}\n")
        m_new = (m_base +
                 "    1: {audio.focus, (12-12 02:00:00.000), (10092, 0, 10092), "
                 "(callingPackage=com.wintersold1er.bilitv, event#=abandonAudioFocus, flags=0)}\n")
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.metrics_raw = [m_base, m_new]
            dev.proc_status = "Name:\tbilitv\nUid:\t10092\t10092\t10092\t10092\n"
            dev.dropbox_raw = ("Drop box contents: 1 entries\n" + "=" * 40 +
                               "\nProcess: system_server\nSubject: x\n")
            nodlg = "<hierarchy><node text=\"home\" bounds=\"[0,0][10,10]\"/></hierarchy>"
            # 直启入口：无 home/mine dump 消费；dump#1=11-exitdlg、dump#2=11-livesquare
            square = ("<hierarchy>"
                      "<node text=\"直播广场\" bounds=\"[20,20][120,50]\"/>"
                      "<node text=\"全部推荐\" bounds=\"[20,80][110,110]\"/>"
                      "<node resource-id=\"com.wintersold1er.bilitv:id/live_square_body\">"
                      "<node text=\"直播间：直播中精彩现场\" "
                      "resource-id=\"com.wintersold1er.bilitv:id/card_root\" "
                      "clickable=\"true\" bounds=\"[400,300][700,420]\"/>"
                      "</node>"
                      "</hierarchy>")
            dev.uidump_responses = [nodlg.encode(), square.encode()]
            dev.screencap_plan = [True, True]
            dev.on_tap = lambda n: setattr(
                dev, "fg",
                PKG + "/com.wintersold1er.bilitv.PlayerActivity") if n == 1 else None
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_11(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            detail = next((a["detail"] for a in rnd.steps[0]["assertions"]
                           if a["id"] == "playback_metrics:直播解码会话"), "")
            expect("step11 播放 metrics: 播放会话证据 → PASS",
                   aids.get("playback_metrics:直播解码会话") == "PASS", detail[:120])
            expect("step11 直启入口：am start LiveSquareActivity 已发且无气泡/入口 tap",
                   any(e[0] == "sh" and "am start -W -n" in str(e[1])
                       and "LiveSquareActivity" in str(e[1]) for e in dev.events)
                   and len([e for e in dev.events if e[0] == "sh"
                            and str(e[1]).startswith("input tap")]) == 1, str(dev.events[:6]))
            m_idx = next(i for i, e in enumerate(dev.events)
                         if e == ("sh", "dumpsys media.metrics"))
            tap_idx = [i for i, e in enumerate(dev.events)
                       if e[0] == "sh" and str(e[1]).startswith("input tap")]
            expect("step11 基线快照先于播放触发（卡片 tap）",
                   len(tap_idx) >= 1 and m_idx < tap_idx[0],
                   f"metrics@{m_idx} taps@{tap_idx}")
            pre_txt = (rnd.out / "evidence" / "11-metrics-pre.txt").read_text(encoding="utf-8")
            expect("step11 pre 基线文件带 baseline_ok=1 标记",
                   pre_txt.startswith("# baseline_ok=1"))
            rnd.close()

        # 缺陷3：基线快照校验失败 → 解码证据 UNVERIFIED（不记 PASS）
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.metrics_raw = "No service found to handle the command: media.metrics\n"
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.begin(STEPS[11])
            p, ok = _metrics_snapshot(rnd, "t-pre.txt")
            expect("metrics 基线: 无有效头 → ok=False 且落盘 baseline_ok=0",
                   not ok and p.read_text(encoding="utf-8").startswith("# baseline_ok=0"))
            _assert_playback_metrics(rnd, "t", p)
            expect("metrics 基线失败: 解码证据 UNVERIFIED（不记 PASS）",
                   bool(rnd.cur.asserts) and rnd.cur.asserts[-1]["verdict"] == "UNVERIFIED")
            rnd.end()
            rnd.close()

        # 缺陷3：仅新增非解码/播放会话类记录 → UNVERIFIED（new>0 不再是 PASS 理由）
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            m_base2 = ("Dump of the media.metrics process:\nMetrics gathering: enabled\n"
                       "    0: {audio.focus, (12-12 01:58:35.866), (10092, 0, 10092), "
                       "(callingPackage=com.wintersold1er.bilitv, event#=requestAudioFocus)}\n")
            m_oth = (m_base2 +
                     "    1: {misc.thing, (12-12 02:00:00.000), (10092, 0, 10092), "
                     "(event#=x)}\n")
            dev.metrics_raw = [m_base2, m_oth]
            dev.proc_status = "Uid:\t10092\t10092\t10092\t10092\n"
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.begin(STEPS[11])
            p, ok = _metrics_snapshot(rnd, "t-pre.txt")
            expect("metrics 基线（非解码夹具）: 有效头 → ok=True", ok)
            _assert_playback_metrics(rnd, "t", p)
            last = rnd.cur.asserts[-1]
            expect("metrics 仅非解码/播放会话新增 → UNVERIFIED",
                   last["verdict"] == "UNVERIFIED" and "非解码" in last["detail"],
                   last["detail"][:100])
            rnd.end()
            rnd.close()
        # ---- reviewer-3 缺陷回归用例（1 序号漂移差集 / 2 直播广场校验 / 3 pidof
        #      分流 / 4 verdict 分流 / 5 版本号空 / 6 pull 缺失）----
        # 缺陷1：内容指纹多重集差集——dump 序号不是差集键
        snap_ord = ("# baseline_ok=1\n"
                    "[audio.focus] id=5 uid=10092 pkg=- pid=0 ts=0 event#=req\n"
                    "[audio.track.92] id=6 uid=10092 pkg=- pid=0 ts=0 event#=stop\n")
        snap_shift = ("# baseline_ok=1\n"
                      "[audio.focus] id=1 uid=10092 pkg=- pid=0 ts=0 event#=req\n"
                      "[audio.track.92] id=2 uid=10092 pkg=- pid=0 ts=0 event#=stop\n")
        expect("metrics 差集(缺陷1): 旧记录淘汰致序号前移 → 仍 0 新增",
               metrics_new_ids(snap_ord, snap_shift) == 0)
        snap_reuse = ("# baseline_ok=1\n"
                      "[audio.focus] id=5 uid=10092 pkg=- pid=0 ts=0 event#=req-new\n")
        expect("metrics 差集(缺陷1): 新记录复用旧序号 → 仍识别为新增",
               metrics_new_ids(snap_ord, snap_reuse) == 1)
        snap_dup = snap_shift + "[audio.focus] id=9 uid=10092 pkg=- pid=0 ts=0 event#=req\n"
        expect("metrics 差集(缺陷1): 多重集计数——第 3 份同内容记录 → 1 新增",
               metrics_new_ids(snap_shift, snap_dup) == 1)
        # 缺陷1（端到端）：花括号记录经 parse→snapshot 后序号整体轮转，差集仍 0
        raw_b_pre = ("Dump of the media.metrics process:\nMetrics gathering: enabled\n"
                     "    3: {audio.focus, (12-12 01:58:35.866), (10092, 0, 10092), "
                     "(callingPackage=com.wintersold1er.bilitv, event#=req)}\n"
                     "    4: {audio.track.92, (12-12 01:57:32.555), (audioserver, 0, 1041), "
                     "(event#=stop)}\n")
        raw_b_shift = ("Dump of the media.metrics process:\nMetrics gathering: enabled\n"
                       "    0: {audio.focus, (12-12 01:58:35.866), (10092, 0, 10092), "
                       "(callingPackage=com.wintersold1er.bilitv, event#=req)}\n"
                       "    1: {audio.track.92, (12-12 01:57:32.555), (audioserver, 0, 1041), "
                       "(event#=stop)}\n")
        snap_b_pre = metrics_snapshot_text(raw_b_pre, pid="9999", uid="10092")
        snap_b_shift = metrics_snapshot_text(raw_b_shift, pid="9999", uid="10092")
        expect("metrics 差集(缺陷1): 花括号记录序号轮转整体前移 → 0 新增（端到端）",
               metrics_new_ids(snap_b_pre, snap_b_shift) == 0,
               f"pre={[r['id'] for r in snapshot_records(snap_b_pre)]}")

        # 缺陷2：直启未到达仍停 MainActivity（fg 未证实 + dump 无页面专属标记）
        # → 中止不选卡（首页 VOD 卡不得被误 tap）
        nodlg = "<hierarchy><node text=\"home\" bounds=\"[0,0][10,10]\"/></hierarchy>"
        home_vod = ("<hierarchy>"
                    "<node text=\"某 VOD 内容卡\" clickable=\"true\" bounds=\"[500,300][800,420]\"/>"
                    "</hierarchy>")
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            # dump#1=11-exitdlg（无弹窗）、dump#2=11-livesquare（直启未达：仍首页）
            dev.uidump_responses = [nodlg.encode(), home_vod.encode()]
            dev.on_tap = lambda n: None   # fg 始终 MainActivity
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = False
            step_11(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            taps = [e for e in dev.events if e[0] == "sh" and str(e[1]).startswith("input tap")]
            center_keys = [e for e in dev.events
                           if e[0] == "sh" and "keyevent 23" in str(e[1])]
            expect("step11(缺陷2): 直启未达仍 MainActivity → nav_live_square UNVERIFIED",
                   aids.get("nav_live_square") == "UNVERIFIED", str(sorted(aids)))
            expect("step11(缺陷2): 中止后未发卡片 tap/盲键（直启无 tap）",
                   len(taps) == 0 and not center_keys, str(taps))
            expect("step11(缺陷2): activity 断言未记 PASS（VOD 假导航被拦截）",
                   aids.get("activity") != "PASS")
            expect("step11(缺陷2): 步骤 verdict 非 PASS",
                   rnd.steps[0]["verdict"] != "PASS", rnd.steps[0]["verdict"])
            rnd.close()

        # 缺陷2（正向）：fg=LiveSquareActivity → 校验通过并 tap 卡片（card_root 锚点）
        square_fg = ("<hierarchy><node resource-id=\"com.wintersold1er.bilitv:id/live_square_body\">"
                     "<node text=\"某直播间\" resource-id=\"com.wintersold1er.bilitv:id/card_root\" "
                     "clickable=\"true\" bounds=\"[420,300][760,420]\"/></node></hierarchy>")
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            # dump#1=11-exitdlg、dump#2=11-livesquare（live_square_body 专属锚点确认）
            dev.uidump_responses = [nodlg.encode(), square_fg.encode()]

            def _tap_fg(n):
                if n == 1:
                    dev.fg = PKG + "/.PlayerActivity"
            dev.on_tap = _tap_fg
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = False
            step_11(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            taps = [e for e in dev.events if e[0] == "sh" and str(e[1]).startswith("input tap")]
            expect("step11(缺陷2): 专属锚点确认 → 校验通过（不记 nav_live_square）",
                   "nav_live_square" not in aids, str(sorted(aids)))
            expect("step11(缺陷2): 仅卡片 1 次 tap 且 activity=PlayerActivity PASS",
                   len(taps) == 1 and aids.get("activity") == "PASS", str(aids))
            rnd.close()

        # 缺陷3：pidof 通道错误分流——超时/异常 rc → UNVERIFIED；rc=1 空输出 → FAIL
        pre_ok_txt = "# baseline_ok=1\n[audio.focus] id=1 uid=10092 pkg=- pid=0 ts=0 event#=x\n"

        def _run_pidof(pidof_res):
            with tempfile.TemporaryDirectory() as td:
                dev = FakeDev()
                dev.pidof_result = pidof_res
                rnd = Round(td, dev)
                pre = Path(td) / "pre.txt"
                pre.write_text(pre_ok_txt, encoding="utf-8")
                rnd.begin(STEPS[11])
                _assert_playback_metrics(rnd, "t", pre)
                a = rnd.cur.asserts[-1]
                rnd.end()
                rnd.close()
                return a["verdict"], a["detail"]

        v_to, d_to = _run_pidof(CmdResult(None, "", "timeout(20s)", timed_out=True))
        expect("pidof(缺陷3): 超时 → UNVERIFIED（App 存活性不可证，不记进程消失 FAIL）",
               v_to == "UNVERIFIED" and "pidof" in d_to, d_to[:100])
        v_rc7, d_rc7 = _run_pidof(CmdResult(7, "", "boom"))
        expect("pidof(缺陷3): rc∉{0,1} → UNVERIFIED", v_rc7 == "UNVERIFIED", d_rc7[:100])
        v_rc1, d_rc1 = _run_pidof(CmdResult(1, "", ""))
        expect("pidof(缺陷3): rc=1 无输出 → FAIL（进程确证消失，双向判别）",
               v_rc1 == "FAIL" and "消失" in d_rc1, d_rc1[:100])
        # reviewer-4 缺陷 2：rc=1 带 stderr/非空输出 ≠ 进程消失；静默须重试一次
        v_off, d_off = _run_pidof(CmdResult(1, "", "error: device offline"))
        expect("R4-2: pidof rc=1 带 stderr（device offline）→ UNVERIFIED（不判进程消失）",
               v_off == "UNVERIFIED" and "非空" in d_off, d_off[:110])
        v_rt, d_rt = _run_pidof([CmdResult(1, "", ""), CmdResult(1, "", "error: device offline")])
        expect("R4-2: 静默→重试带 stderr → UNVERIFIED（重试输出异常）",
               v_rt == "UNVERIFIED" and "重试" in d_rt, d_rt[:110])
        v_s2, d_s2 = _run_pidof([CmdResult(1, "", ""), CmdResult(1, "", "")])
        expect("R4-2: 静默→重试仍静默 → FAIL（进程确证消失）",
               v_s2 == "FAIL" and "消失" in d_s2 and "重试" in d_s2, d_s2[:110])
        v_out, d_out = _run_pidof(CmdResult(1, "some output", ""))
        expect("R4-2: rc=1 带非空 stdout → UNVERIFIED",
               v_out == "UNVERIFIED", d_out[:110])

        # 缺陷4：playback_screens 按有效 verdict 分流（FAIL 优先；仅 UNVERIFIED 不判黑屏）
        # + H4：黑帧先判加载态（loading→UNVERIFIED/短重试；playing 黑→FAIL）
        def _run_screens(seq, dumps=()):
            orig = pngstat.check_not_blank
            it = iter(seq)
            pngstat.check_not_blank = lambda p: next(it)
            try:
                with tempfile.TemporaryDirectory() as td:
                    dev = FakeDev()
                    dev.screencap_plan = [True, True]
                    dev.uidump_responses = [d.encode() if d else None for d in dumps]
                    rnd = Round(td, dev)
                    rnd.begin(STEPS[11])
                    _playback_screen_assert(rnd, "t")
                    a = rnd.cur.asserts[-1]
                    rnd.end()
                    rnd.close()
                    return a["verdict"]
            finally:
                pngstat.check_not_blank = orig

        def _run_screens_detail(seq, dumps=()):
            """同 _run_screens，另返回 (verdict, screencap 次数, 截图文件名集合)
            ——验证补拍是否触发/留档（两帧全 PASS 不得补拍）。"""
            orig = pngstat.check_not_blank
            it = iter(seq)
            pngstat.check_not_blank = lambda p: next(it)
            try:
                with tempfile.TemporaryDirectory() as td:
                    dev = FakeDev()
                    dev.screencap_plan = [True] * 4
                    dev.uidump_responses = [d.encode() if d else None for d in dumps]
                    rnd = Round(td, dev)
                    rnd.begin(STEPS[11])
                    _playback_screen_assert(rnd, "t")
                    a = rnd.cur.asserts[-1]
                    names = sorted(p.name for p in (Path(td) / "screenshots").glob("*.png"))
                    rnd.end()
                    rnd.close()
                    return a["verdict"], len([e for e in dev.events
                                              if e[0] == "screencap"]), names
            finally:
                pngstat.check_not_blank = orig

        U = ("UNVERIFIED", "pngstat 判据异常")
        F = ("FAIL", "全黑")
        P = ("PASS", "非黑")
        screens_playing_x = "<hierarchy><node text='title' bounds='[10,10][200,40]'/></hierarchy>"
        loading_x = ("<hierarchy>"
                     "<node resource-id='com.wintersold1er.bilitv:id/loading_scrim' bounds='[0,0][1280,720]'/>"
                     "<node text='加载中...' resource-id='com.wintersold1er.bilitv:id/tv_player_loading' bounds='[600,400][680,430]'/>"
                     "</hierarchy>")
        expect("playback_screens(缺陷4): 两帧 UNVERIFIED → UNVERIFIED（工具异常不装 App 黑屏 FAIL）",
               _run_screens([U, U]) == "UNVERIFIED")
        expect("playback_screens(缺陷4): 一 FAIL（播放态无加载标记）→ FAIL",
               _run_screens([F, U], dumps=[screens_playing_x]) == "FAIL")
        expect("playback_screens(playing 单帧瞬态): 一 PASS 一 FAIL + 补拍两帧全 FAIL → FAIL"
               "（补拍验证未恢复，黑帧不被掩盖）",
               _run_screens([P, F, F, F], dumps=[screens_playing_x]) == "FAIL")
        expect("playback_screens(playing 单帧瞬态): 首帧 uniform + 另一帧非黑，补拍好帧 → PASS"
               "（round-012 step12 screencap 瞬态）",
               _run_screens([F, P, P], dumps=[screens_playing_x]) == "PASS")
        expect("playback_screens(playing 单帧瞬态): 补拍首帧仍 FAIL、第二帧非黑 → PASS",
               _run_screens([P, F, F, P], dumps=[screens_playing_x]) == "PASS")
        expect("playback_screens(playing 单帧瞬态): 补拍帧全 FAIL → FAIL（不无条件放过）",
               _run_screens([F, P, F, F], dumps=[screens_playing_x]) == "FAIL")
        _v_pp, _n_pp, _names_pp = _run_screens_detail([P, P])
        expect("playback_screens(playing 单帧瞬态): 两帧全 PASS → 直接 PASS 且不补拍（2 次截图、无 -r 帧）",
               _v_pp == "PASS" and _n_pp == 2 and not any("-r" in n for n in _names_pp),
               f"v={_v_pp} n={_n_pp} names={_names_pp}")
        _v_fu, _n_fu, _ = _run_screens_detail([F, U], dumps=[screens_playing_x])
        expect("playback_screens(playing 单帧瞬态): FAIL+UNVERIFIED（无 PASS 帧）→ FAIL 且不补拍",
               _v_fu == "FAIL" and _n_fu == 2, f"v={_v_fu} n={_n_fu}")
        _v_ff, _n_ff, _ = _run_screens_detail([F, F], dumps=[screens_playing_x])
        expect("playback_screens(playing 单帧瞬态): 两帧 FAIL → FAIL 且不补拍",
               _v_ff == "FAIL" and _n_ff == 2, f"v={_v_ff} n={_n_ff}")
        _v_rec, _n_rec, _names_rec = _run_screens_detail([F, P, P], dumps=[screens_playing_x])
        expect("playback_screens(playing 单帧瞬态): 补拍截图留档 t-r1.png",
               _v_rec == "PASS" and _n_rec == 3 and "t-r1.png" in _names_rec,
               f"v={_v_rec} n={_n_rec} names={_names_rec}")
        expect("playback_screens(缺陷4): 任一非黑且无 FAIL → PASS",
               _run_screens([P, U]) == "PASS")
        # H4 新用例（round-001-draft step12 教训：BUFFERING 截帧假 FAIL）
        expect("H4: 黑帧+加载态（短重试后仍 loading/黑帧）→ UNVERIFIED（环境加载态）",
               _run_screens([F, F, F, F], dumps=[loading_x] * 3) == "UNVERIFIED")
        expect("H4: 黑帧+加载态 → 第 1 轮重试已起播（帧非黑）→ PASS",
               _run_screens([F, F, P], dumps=[loading_x] * 2) == "PASS")
        expect("H4: 黑帧+加载态 → 重试帧黑且加载标记消失 → FAIL（真黑屏）",
               _run_screens([F, F, F], dumps=[loading_x, screens_playing_x]) == "FAIL")
        expect("H4: 黑帧+播放态（dump 无加载标记）→ FAIL（真黑屏候选）",
               _run_screens([F, F], dumps=[screens_playing_x]) == "FAIL")
        expect("H4: 黑帧+加载态不可证（dump 通道不可用）→ UNVERIFIED",
               _run_screens([F, F], dumps=[None]) == "UNVERIFIED")
        # reviewer-5(H4)：重试循环内 unknown 分支可达性——旧实现
        # `cr[1]=="FAIL" and st!="loading"` 先命中（unknown!="loading"），
        # 重试帧黑+dump 不可用被记真黑屏 FAIL，unknown→UNVERIFIED 永不可达
        expect("H4(R5): 初始 loading + 重试帧黑 + 后续 dump=None(unknown) → UNVERIFIED（非 FAIL）",
               _run_screens([F, F, F], dumps=[loading_x, None]) == "UNVERIFIED")
        expect("H4(R5): 重试帧非黑（已起播）+ dump 不可用 → PASS（正向证据优先，不被 unknown 吞）",
               _run_screens([F, F, P], dumps=[loading_x, None]) == "PASS")

        # ---- H2 退出弹窗守卫时序（round-001-draft §2 教训）----
        dlg_x = ("<hierarchy>"
                 "<node resource-id='com.wintersold1er.bilitv:id/exit_cancel' text='取消' bounds='[500,400][600,440]'/>"
                 "<node resource-id='com.wintersold1er.bilitv:id/exit_confirm' text='确定' bounds='[680,400][780,440]'/>"
                 "</hierarchy>")
        nodlg_x = "<hierarchy><node text='home' bounds='[0,0][10,10]'/></hierarchy>"
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()   # fg=MainActivity
            dev.uidump_responses = [dlg_x.encode(), nodlg_x.encode()]
            rnd = Round(td, dev)
            res = rnd.dismiss_exit_dialog("t")
            taps = [e for e in dev.events
                    if e[0] == "sh" and str(e[1]).startswith("input tap")]
            expect("H2: 弹窗→tap取消→re-dump 复验关闭 → clear", res == "clear" and len(taps) == 1,
                   f"res={res} taps={taps}")
            expect("H2: tap 坐标=取消按钮中心（绝不 tap 确定）",
                   bool(taps) and "550 420" in str(taps[0][1]), str(taps))
            rnd.close()
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.uidump_responses = [None, None]   # dump 通道不可用（含 dump 内部重试）
            rnd = Round(td, dev)
            res = rnd.dismiss_exit_dialog("t")
            expect("H2: dump 通道不可用 → unknown（存在性不可证，交步骤断言裁决）",
                   res == "unknown", str(res))
            rnd.close()
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.uidump_responses = [dlg_x.encode()] * 3   # 三轮都在弹窗
            rnd = Round(td, dev)
            res = rnd.dismiss_exit_dialog("t")
            taps = [e for e in dev.events
                    if e[0] == "sh" and str(e[1]).startswith("input tap")]
            expect("H2: 取消重试后弹窗仍在 → residue（≤2 轮重试=2 次取消 tap）",
                   res == "residue" and len(taps) == 2, f"res={res} taps={len(taps)}")
            rnd.close()
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()   # fg=MainActivity；三轮弹窗
            dev.uidump_responses = [dlg_x.encode()] * 3
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = False
            step_03(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            taps = [e for e in dev.events
                    if e[0] == "sh" and str(e[1]).startswith("input tap")]
            keys = [e for e in dev.events if e[0] == "sh" and "keyevent" in str(e[1])]
            expect("H2: residue → step_03 显式 exit_dialog_residue UNVERIFIED 中止",
                   aids.get("exit_dialog_residue") == "UNVERIFIED", str(sorted(aids)))
            expect("H2: 中止步不发导航按键（仅 2 次取消 tap，无 keyevent）",
                   len(taps) == 2 and not keys, f"taps={taps} keys={keys}")
            expect("H2: 步骤 verdict 非 PASS", rnd.steps[0]["verdict"] != "PASS",
                   rnd.steps[0]["verdict"])
            rnd.close()

        # ---- reviewer-4 缺陷 3：直播广场确认只认页面专属 resource-id ----
        overlay_x = ("<hierarchy><node text='直播广场' "
                     "resource-id='com.wintersold1er.bilitv:id/live_square_entry' "
                     "bounds='[100,200][300,260]'/></hierarchy>")
        lstitle_x = ("<hierarchy><node text='直播广场' "
                     "resource-id='com.wintersold1er.bilitv:id/live_square_title' "
                     "bounds='[20,20][300,60]'/></hierarchy>")
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()   # fg=MainActivity
            rnd = Round(td, dev)
            rnd.begin(STEPS[11])
            c1, _, _w1 = _live_square_confirmed(rnd, ET.fromstring(overlay_x), True)
            c2, _, _w2 = _live_square_confirmed(rnd, ET.fromstring(lstitle_x), True)
            rnd.end()
            rnd.close()
            expect("R4-3: fg=MainActivity + 通用文案（旧 live_square_entry 残留）→ 拒绝确认",
                   not c1)
            expect("R4-3: 页面专属 resource-id（live_square_title）→ 确认", c2)

        # ---- H5：step_11 卡片 tap 未达播放器（含重试）→ 留证 UNVERIFIED ----
        nodlg = "<hierarchy><node text=\"home\" bounds=\"[0,0][10,10]\"/></hierarchy>"
        square_x = ("<hierarchy><node text=\"直播广场\" bounds=\"[20,20][120,50]\"/>"
                    "<node resource-id=\"com.wintersold1er.bilitv:id/live_square_body\">"
                    "<node text=\"直播间：直播中精彩现场\" "
                    "resource-id=\"com.wintersold1er.bilitv:id/card_root\" "
                    "clickable=\"true\" bounds=\"[400,300][700,420]\"/>"
                    "</node></hierarchy>")
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            # dump 消费序：11-exitdlg / 11-livesquare / 11-retry / 11-not-reached /
            # 11-exitdlg（收尾 ensure_home：fg 仍 MainActivity → 弹窗查杀）
            dev.uidump_responses = [nodlg.encode(), square_x.encode(), square_x.encode(),
                                    nodlg.encode(), nodlg.encode()]
            dev.on_tap = lambda n: None   # 卡片 tap（n=1/2）无效：fg 停 MainActivity
            dev.sh_map = [("logcat",
                           "12-17 11:00:00.000 I/BiliTV.Player( 3246): live flow: room=123")]
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = False
            rnd.logcat_ok = True
            step_11(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            taps = [e for e in dev.events
                    if e[0] == "sh" and str(e[1]).startswith("input tap")]
            expect("H5: 卡片 tap（含重试一次）仍未达 → nav_live_room UNVERIFIED",
                   aids.get("nav_live_room") == "UNVERIFIED", str(sorted(aids)))
            expect("H5: 未达时播放断言不执行（playback_screens UNVERIFIED，绝不在非播放器页误判）",
                   aids.get("playback_screens") == "UNVERIFIED")
            expect("H5: 卡片共 tap 两次（首次+重试，直启无入口 tap）", len(taps) == 2, str(taps))
            slice_p = rnd.out / "evidence" / "11-live-slice.log"
            expect("H5: 未达现场 logcat 切片留存（tag 精确，含 live flow 行）",
                   slice_p.exists() and "live flow" in slice_p.read_text(encoding="utf-8"))
            expect("H5: 任务栈证据留存",
                   (rnd.out / "evidence" / "11-task-stack.txt").exists())
            rnd.close()
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.uidump_responses = [nodlg.encode(), square_x.encode(), square_x.encode()]
            def _tap_live2(n):
                if n == 2:
                    dev.fg = PKG + "/.PlayerActivity"   # 重试 tap 生效
            dev.on_tap = _tap_live2
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = False
            step_11(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("H5: 重试 tap 达播放器 → activity PASS 且播放断言已执行",
                   aids.get("activity") == "PASS" and "playback_screens" in aids,
                   str(sorted(aids)))
            rnd.close()

        # ---- reviewer-5(H5/H12)：单次 fg 门控——到达检查后 fg 秒退/变空 不得 PASS ----
        # 旧实现：_assert_activity 查询 1 + was_player 查询 2 相互独立，两次
        # 查询之间播放器秒退 → ①对 LiveSquare 截图非黑记 playback_screens PASS
        # ②was_player=False 静默跳过 metrics——整步可假 PASS。修复后单次查询
        # 结果门控全部播放/形态断言，门控不过显式 UNVERIFIED（禁止静默省略）。
        with tempfile.TemporaryDirectory() as td:
            dev = _FlipFgDev([PKG + "/.MainActivity",         # ensure_home 首采
                              PKG + "/.LiveSquareActivity",   # _live_square_confirmed
                              PKG + "/.PlayerActivity",       # _wait_player_fg 到达
                              PKG + "/.LiveSquareActivity"])  # 门控查询：播放器秒退
            dev.uidump_responses = [nodlg.encode(), square_x.encode()]
            # dump 消费序：11-exitdlg / 11-livesquare
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = False
            step_11(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("H5/H12(R5): 到达后 fg 回 LiveSquare → activity 软着陆 UNVERIFIED + 画面断言未执行",
                   aids.get("activity") == "UNVERIFIED"
                   and aids.get("playback_screens") == "UNVERIFIED", str(sorted(aids)))
            expect("H5/H12(R5): metrics 显式 UNVERIFIED（禁止静默省略）且步骤 verdict 非 PASS",
                   aids.get("playback_metrics:直播解码会话") == "UNVERIFIED"
                   and rnd.steps[0]["verdict"] != "PASS", rnd.steps[0]["verdict"])
            expect("H5/H12(R5): 门控不过不拍 11-live-room 截图（不在错误页面取证）",
                   not (rnd.out / "screenshots" / "11-live-room.png").exists())
            rnd.close()
        with tempfile.TemporaryDirectory() as td:
            dev = _FlipFgDev([PKG + "/.MainActivity", PKG + "/.MainActivity",  # cold_home 稳定
                              PKG + "/.PlayerActivity",                        # _wait_player_fg 到达
                              ""])                                             # 门控查询：fg 变空
            dev.uidump_responses = [nodlg.encode()]   # dump 消费序：12-home
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = False
            step_12(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("H5/H12(R5): step12 到达后 fg 变空 → 画面/形态/metrics 全显式 UNVERIFIED",
                   aids.get("playback_screens") == "UNVERIFIED"
                   and aids.get("content_type_vod_form") == "UNVERIFIED"
                   and aids.get("playback_metrics:VOD解码会话") == "UNVERIFIED",
                   str(sorted(aids)))
            expect("H5/H12(R5): step12 门控不过 verdict 非 PASS 且形态探针未执行（无 12-menu-probe dump）",
                   rnd.steps[0]["verdict"] != "PASS"
                   and not (rnd.out / "dumps" / "12-menu-probe.xml").exists(),
                   rnd.steps[0]["verdict"])
            rnd.close()

        # step15：气泡→MineActivity→setting_rv「关于」→AboutActivity→锚点→BACK×2
        # dump 消费序：15-exitdlg / 15-home / 15-mine / 15-about
        nodlg15 = "<hierarchy><node text=\"home\" bounds=\"[0,0][10,10]\"/></hierarchy>"
        home_mine15 = ("<hierarchy><node text=\"个人中心\" "
                       "resource-id=\"com.wintersold1er.bilitv:id/bubble_server\" "
                       "bounds=\"[270,24][399,64]\" clickable=\"true\"/></hierarchy>")
        mine_grid15 = ("<hierarchy>"
                       "<node resource-id=\"com.wintersold1er.bilitv:id/setting_rv\" bounds=\"[40,460][1240,640]\"/>"
                       "<node resource-id=\"com.wintersold1er.bilitv:id/setting_item_root\" bounds=\"[40,460][240,540]\"/>"
                       "<node text=\"关于\" resource-id=\"com.wintersold1er.bilitv:id/setting_title\" "
                       "bounds=\"[60,480][140,510]\"/>"
                       "</hierarchy>")
        about_x15 = ("<hierarchy>"
                     "<node text=\"关于我们\" resource-id=\"com.wintersold1er.bilitv:id/about_title\" "
                     "bounds=\"[500,80][700,120]\"/>"
                     "<node resource-id=\"com.wintersold1er.bilitv:id/about_body\" bounds=\"[140,200][1100,320]\"/>"
                     "<node text=\"用户协议\" resource-id=\"com.wintersold1er.bilitv:id/btn_about_agreement\" "
                     "bounds=\"[400,500][560,540]\"/>"
                     "<node resource-id=\"com.wintersold1er.bilitv:id/about_version\" bounds=\"[500,560][700,590]\"/>"
                     "</hierarchy>")
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            dev.uidump_responses = [nodlg15.encode(), home_mine15.encode(),
                                    mine_grid15.encode(), about_x15.encode()]
            dev.screencap_plan = [True]

            def _tap15(n):
                if n == 1:
                    dev.fg = PKG + "/.MineActivity"
                elif n == 2:
                    dev.fg = PKG + "/.AboutActivity"
            dev.on_tap = _tap15

            def _back15(code, count):
                if code == 4 and count == 1:
                    dev.fg = PKG + "/.MineActivity"
                elif code == 4 and count == 2:
                    dev.fg = PKG + "/.MainActivity"
            dev.on_key = _back15
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_15(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step15: Mine→关于→AboutActivity 全程 PASS（锚点+activity+BACK 回首页）",
                   aids.get("about_anchors") == "PASS" and aids.get("activity") == "PASS"
                   and "nav_about_entry" not in aids, str(aids))
            expect("step15: 仅 2 次 tap（气泡+关于项），无 CENTER(23)",
                   len([e for e in dev.events if e[0] == "sh"
                        and str(e[1]).startswith("input tap")]) == 2
                   and not any(e[0] == "sh" and "keyevent 23" in str(e[1])
                               for e in dev.events))
            rnd.close()
        # step15 负例（服务端标题未知）：有 setting_title 但无「关于」文案
        # → UNVERIFIED（服务端 title 优先，不假 FAIL）；不盲 tap
        mine_noabout15 = ("<hierarchy>"
                          "<node resource-id=\"com.wintersold1er.bilitv:id/setting_rv\" bounds=\"[40,460][1240,640]\"/>"
                          "<node resource-id=\"com.wintersold1er.bilitv:id/setting_item_root\" bounds=\"[40,460][240,540]\"/>"
                          "<node text=\"设置\" resource-id=\"com.wintersold1er.bilitv:id/setting_title\" "
                          "bounds=\"[60,480][140,510]\"/>"
                          "</hierarchy>")
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            dev.uidump_responses = [nodlg15.encode(), home_mine15.encode(),
                                    mine_noabout15.encode(), mine_noabout15.encode(),
                                    mine_noabout15.encode()]
            dev.on_tap = lambda n: setattr(dev, "fg", PKG + "/.MineActivity") if n == 1 else None
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_15(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step15: setting_title 存在但无关于文案（服务端标题未知）→ UNVERIFIED",
                   aids.get("nav_about_entry") == "UNVERIFIED", str(sorted(aids)))
            expect("step15: 标题未知不盲 tap（仅气泡 1 次）",
                   len([e for e in dev.events if e[0] == "sh"
                        and str(e[1]).startswith("input tap")]) == 1)
            rnd.close()
        # step15 负例（网格空）：dump 成功且无任何 setting_title 节点 → FAIL
        mine_empty15 = ("<hierarchy>"
                        "<node resource-id=\"com.wintersold1er.bilitv:id/setting_rv\" bounds=\"[40,460][1240,640]\"/>"
                        "</hierarchy>")
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            dev.uidump_responses = [nodlg15.encode(), home_mine15.encode(),
                                    mine_empty15.encode(), mine_empty15.encode(),
                                    mine_empty15.encode()]
            dev.on_tap = lambda n: setattr(dev, "fg", PKG + "/.MineActivity") if n == 1 else None
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_15(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step15: dump 成功且网格无 setting_title 节点 → nav_about_entry FAIL",
                   aids.get("nav_about_entry") == "FAIL", str(sorted(aids)))
            rnd.close()
        # step15 屏外关于项：首 dump 关于 bounds 屏外（y>720）→ 不 tap，先
        # DPAD_DOWN×6 复 dump 屏内再 tap → 全程 PASS
        mine_off15 = ("<hierarchy>"
                      "<node resource-id=\"com.wintersold1er.bilitv:id/setting_rv\" bounds=\"[40,760][1240,900]\"/>"
                      "<node resource-id=\"com.wintersold1er.bilitv:id/setting_item_root\" bounds=\"[40,760][240,840]\"/>"
                      "<node text=\"关于\" resource-id=\"com.wintersold1er.bilitv:id/setting_title\" "
                      "bounds=\"[60,780][140,810]\"/>"
                      "</hierarchy>")
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            dev.uidump_responses = [nodlg15.encode(), home_mine15.encode(),
                                    mine_off15.encode(), mine_grid15.encode(),
                                    about_x15.encode()]
            dev.screencap_plan = [True]
            dev.on_tap = _tap15
            dev.on_key = _back15
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_15(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            down_keys = [e for e in dev.events if e[0] == "sh" and "keyevent 20" in str(e[1])]
            expect("step15: 关于项首 dump 屏外 → 下滚复 dump 屏内 tap → PASS",
                   aids.get("about_anchors") == "PASS" and "nav_about_entry" not in aids
                   and len(down_keys) >= 6, str(sorted(aids)) + f" downs={len(down_keys)}")
            rnd.close()
        # step15 屏外（上方）：首 dump 关于 root bounds top<0 → 不 tap，先
        # DPAD_UP×6（非 DOWN）复 dump 屏内再 tap → 全程 PASS；只 DOWN 会越滚越远
        mine_above15 = ("<hierarchy>"
                        "<node resource-id=\"com.wintersold1er.bilitv:id/setting_rv\" bounds=\"[40,-80][1240,60]\"/>"
                        "<node resource-id=\"com.wintersold1er.bilitv:id/setting_item_root\" bounds=\"[40,-80][240,0]\"/>"
                        "<node text=\"关于\" resource-id=\"com.wintersold1er.bilitv:id/setting_title\" "
                        "bounds=\"[60,-60][140,-30]\"/>"
                        "</hierarchy>")
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            dev.uidump_responses = [nodlg15.encode(), home_mine15.encode(),
                                    mine_above15.encode(), mine_grid15.encode(),
                                    about_x15.encode()]
            dev.screencap_plan = [True]
            dev.on_tap = _tap15
            dev.on_key = _back15
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_15(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            up_keys = [e for e in dev.events if e[0] == "sh" and "keyevent 19" in str(e[1])]
            down_keys = [e for e in dev.events if e[0] == "sh" and "keyevent 20" in str(e[1])]
            expect("step15: 关于项首 dump 在屏上方(top<0) → DPAD_UP×6 复 dump 屏内 tap → PASS（无 DOWN）",
                   aids.get("about_anchors") == "PASS" and "nav_about_entry" not in aids
                   and len(up_keys) >= 6 and not down_keys,
                   str(sorted(aids)) + f" ups={len(up_keys)} downs={len(down_keys)}")
            rnd.close()
        # step15 首 tap（中心）未达 → 复 dump 重试 inset tap → 达 AboutActivity
        # dump 序：exitdlg/home/mine(首)/mine-retry(重试)/about；tap#2 无效、tap#3 有效
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            dev.uidump_responses = [nodlg15.encode(), home_mine15.encode(),
                                    mine_grid15.encode(), mine_grid15.encode(),
                                    about_x15.encode()]
            dev.screencap_plan = [True]

            def _tap15_retry(n):
                if n == 1:
                    dev.fg = PKG + "/.MineActivity"
                elif n == 3:
                    dev.fg = PKG + "/.AboutActivity"
            dev.on_tap = _tap15_retry
            dev.on_key = _back15
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_15(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            tap_events = [str(e[1]) for e in dev.events if e[0] == "sh"
                          and str(e[1]).startswith("input tap")]
            expect("step15: 中心 tap 未达 → 复 dump inset tap → AboutActivity PASS（3 次 tap）",
                   aids.get("about_anchors") == "PASS" and "nav_about_entry" not in aids
                   and len(tap_events) == 3, str(sorted(aids)) + f" taps={tap_events}")
            expect("step15: inset tap 坐标=root 左上角内缩 (58,476)，中心 tap (140,500)",
                   len(tap_events) == 3 and "input tap 140 500" in tap_events[1]
                   and "input tap 58 476" in tap_events[2], str(tap_events))
            rnd.close()
        expect("step15: _about_inset_point 钳制（宽容器内缩 18/16、窄容器不越界）",
               _about_inset_point((40, 460, 240, 540)) == (58, 476)
               and _about_inset_point((0, 0, 20, 20)) == (10, 10))
        # step15 两次 tap 均未达 → DPAD_CENTER 兜底（仍在 MineActivity）→ AboutActivity
        # 焦点复 dump（mine-focus）focused=关于 setting_item_root 才发 CENTER；
        # dump 序：exitdlg/home/mine/mine-retry/mine-retry2/mine-focus/about；
        # tap#2/#3 无效，CENTER 有效
        mine_focus15 = ("<hierarchy>"
                        "<node resource-id=\"com.wintersold1er.bilitv:id/setting_rv\" bounds=\"[40,460][1240,640]\"/>"
                        "<node resource-id=\"com.wintersold1er.bilitv:id/setting_item_root\" bounds=\"[40,460][240,540]\" focused=\"true\"/>"
                        "<node text=\"关于\" resource-id=\"com.wintersold1er.bilitv:id/setting_title\" "
                        "bounds=\"[60,480][140,510]\"/>"
                        "</hierarchy>")
        # 焦点复 dump 负例：focused 落 switch_account（非关于 root）——
        # 绝不发 CENTER，降 UNVERIFIED（误激活收藏/播放等防护）
        mine_focus_other15 = ("<hierarchy>"
                              "<node resource-id=\"com.wintersold1er.bilitv:id/setting_rv\" bounds=\"[40,460][1240,640]\"/>"
                              "<node resource-id=\"com.wintersold1er.bilitv:id/switch_account\" bounds=\"[40,360][240,440]\" focused=\"true\" clickable=\"true\"/>"
                              "<node resource-id=\"com.wintersold1er.bilitv:id/setting_item_root\" bounds=\"[40,460][240,540]\"/>"
                              "<node text=\"关于\" resource-id=\"com.wintersold1er.bilitv:id/setting_title\" "
                              "bounds=\"[60,480][140,510]\"/>"
                              "</hierarchy>")
        expect("step15: _about_root_focused 判别（focused=关于 root→True；focused=switch_account→False）",
               _about_root_focused(ET.fromstring(mine_focus15),
                                   _find_about_setting(ET.fromstring(mine_focus15))[0]) is True
               and _about_root_focused(ET.fromstring(mine_focus_other15),
                                       _find_about_setting(ET.fromstring(mine_focus_other15))[0]) is False)
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            dev.uidump_responses = [nodlg15.encode(), home_mine15.encode(),
                                    mine_grid15.encode(), mine_grid15.encode(),
                                    mine_grid15.encode(), mine_focus15.encode(),
                                    about_x15.encode()]
            dev.screencap_plan = [True]

            def _tap15_center(n):
                if n == 1:
                    dev.fg = PKG + "/.MineActivity"
            dev.on_tap = _tap15_center

            def _key15_center(code, count):
                if code == 23:
                    dev.fg = PKG + "/.AboutActivity"
                elif code == 4 and dev.fg == PKG + "/.AboutActivity":
                    dev.fg = PKG + "/.MineActivity"
                elif code == 4 and dev.fg == PKG + "/.MineActivity":
                    dev.fg = PKG + "/.MainActivity"
            dev.on_key = _key15_center
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_15(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            tap_events = [str(e[1]) for e in dev.events if e[0] == "sh"
                          and str(e[1]).startswith("input tap")]
            centers = [e for e in dev.events if e[0] == "sh" and "keyevent 23" in str(e[1])]
            expect("step15: 中心+inset tap 均未达 → DPAD_CENTER 兜底 → AboutActivity PASS",
                   aids.get("about_anchors") == "PASS" and "nav_about_entry" not in aids
                   and len(tap_events) == 3 and len(centers) == 1,
                   str(sorted(aids)) + f" taps={tap_events} centers={len(centers)}")
            rnd.close()
        # step15 焦点已验证但 CENTER 亦未达 → UNVERIFIED（activity 口径，不假 FAIL）
        # dump 序含 mine-focus（focused=关于 root，故 CENTER 被发出但无效）
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            dev.uidump_responses = [nodlg15.encode(), home_mine15.encode(),
                                    mine_grid15.encode(), mine_grid15.encode(),
                                    mine_grid15.encode(), mine_focus15.encode()]
            dev.on_tap = lambda n: setattr(dev, "fg", PKG + "/.MineActivity") if n == 1 else None
            dev.on_key = lambda code, count: None   # CENTER 亦无效
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_15(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            tap_events = [str(e[1]) for e in dev.events if e[0] == "sh"
                          and str(e[1]).startswith("input tap")]
            keys = [str(e[1]) for e in dev.events if e[0] == "sh" and "keyevent" in str(e[1])]
            expect("step15: 焦点已验证但中心/inset/CENTER 三级均未达 → nav_about_entry UNVERIFIED（非 FAIL）",
                   aids.get("nav_about_entry") == "UNVERIFIED"
                   and len(tap_events) == 3 and keys == ["input keyevent 23"],
                   str(sorted(aids)) + f" taps={tap_events} keys={keys}")
            rnd.close()
        # step15 负例：焦点复 dump focused 在 switch_account（非关于 root）
        # → 不发任何 CENTER（keyevent 23），nav_about_entry UNVERIFIED（非 FAIL）
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            dev.uidump_responses = [nodlg15.encode(), home_mine15.encode(),
                                    mine_grid15.encode(), mine_grid15.encode(),
                                    mine_grid15.encode(), mine_focus_other15.encode()]
            dev.on_tap = lambda n: setattr(dev, "fg", PKG + "/.MineActivity") if n == 1 else None
            dev.on_key = lambda code, count: setattr(dev, "fg", PKG + "/.AboutActivity") if code == 23 else None
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_15(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            tap_events = [str(e[1]) for e in dev.events if e[0] == "sh"
                          and str(e[1]).startswith("input tap")]
            keys = [str(e[1]) for e in dev.events if e[0] == "sh" and "keyevent" in str(e[1])]
            expect("step15: 焦点复 dump 非关于 root → 未发 CENTER(23) 且 nav_about_entry UNVERIFIED",
                   aids.get("nav_about_entry") == "UNVERIFIED"
                   and len(tap_events) == 3 and keys == [],
                   str(sorted(aids)) + f" taps={tap_events} keys={keys}")
            rnd.close()
        # step15 dump 不可用：mine dump 恒 None → UNVERIFIED（不 FAIL）
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            dev.uidump_responses = [nodlg15.encode(), home_mine15.encode(),
                                    None, None, None, None]
            dev.on_tap = lambda n: setattr(dev, "fg", PKG + "/.MineActivity") if n == 1 else None
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_15(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step15: mine dump 不可用 → nav_about_entry UNVERIFIED（非 FAIL）",
                   aids.get("nav_about_entry") == "UNVERIFIED", str(sorted(aids)))
            rnd.close()
        # step16：About 页「用户协议」钮→LegalTextActivity→锚点
        # dump 消费序：16-exitdlg / 16-home / 16-mine / 16-about / 16-legal
        legal_x16 = ("<hierarchy>"
                     "<node text=\"用户协议\" resource-id=\"com.wintersold1er.bilitv:id/legal_title\" "
                     "bounds=\"[500,80][700,120]\"/>"
                     "<node resource-id=\"com.wintersold1er.bilitv:id/legal_scroll\" bounds=\"[140,160][1100,600]\"/>"
                     "<node resource-id=\"com.wintersold1er.bilitv:id/legal_body\" bounds=\"[140,160][1100,600]\"/>"
                     "</hierarchy>")
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            dev.uidump_responses = [nodlg15.encode(), home_mine15.encode(),
                                    mine_grid15.encode(), about_x15.encode(),
                                    legal_x16.encode()]
            dev.screencap_plan = [True]

            def _tap16(n):
                if n == 1:
                    dev.fg = PKG + "/.MineActivity"
                elif n == 2:
                    dev.fg = PKG + "/.AboutActivity"
                elif n == 3:
                    dev.fg = PKG + "/.LegalTextActivity"
            dev.on_tap = _tap16

            def _back16(code, count):
                if code == 4 and count == 1:
                    dev.fg = PKG + "/.AboutActivity"
                elif code == 4 and count == 2:
                    dev.fg = PKG + "/.MineActivity"
            dev.on_key = _back16
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_16(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step16: About→用户协议→LegalTextActivity 全程 PASS",
                   aids.get("legal_anchors") == "PASS" and aids.get("activity") == "PASS"
                   and "nav_agreement_entry" not in aids, str(aids))
            expect("step16: 3 次 tap（气泡+关于项+用户协议），无 CENTER(23)",
                   len([e for e in dev.events if e[0] == "sh"
                        and str(e[1]).startswith("input tap")]) == 3
                   and not any(e[0] == "sh" and "keyevent 23" in str(e[1])
                               for e in dev.events))
            rnd.close()
        # step16 负例：About 页无 btn_about_agreement 钮 → nav_agreement_entry FAIL
        about_no_btn16 = ("<hierarchy>"
                          "<node text=\"关于我们\" resource-id=\"com.wintersold1er.bilitv:id/about_title\" "
                          "bounds=\"[500,80][700,120]\"/>"
                          "</hierarchy>")
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            dev.uidump_responses = [nodlg15.encode(), home_mine15.encode(),
                                    mine_grid15.encode(), about_no_btn16.encode()]
            dev.on_tap = lambda n: setattr(
                dev, "fg", PKG + "/.MineActivity" if n == 1
                else PKG + "/.AboutActivity" if n == 2 else dev.fg)
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_16(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step16: About 页无用户协议钮 → nav_agreement_entry FAIL",
                   aids.get("nav_agreement_entry") == "FAIL", str(sorted(aids)))
            rnd.close()

        # step10：直启 LiveSquareActivity → 前台 + 「全部推荐」文案
        square_x10 = ("<hierarchy>"
                      "<node text=\"全部推荐\" resource-id=\"com.wintersold1er.bilitv:id/live_square_title\" "
                      "bounds=\"[20,20][220,60]\"/>"
                      "<node resource-id=\"com.wintersold1er.bilitv:id/live_square_body\" "
                      "bounds=\"[20,80][1200,600]\"/>"
                      "</hierarchy>")
        with tempfile.TemporaryDirectory() as td:
            dev = _FlipFgDev([PKG + "/.MainActivity", PKG + "/.LiveSquareActivity"])
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            dev.uidump_responses = [nodlg15.encode(), square_x10.encode()]
            dev.screencap_plan = [True]
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_10(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step10: 直启 LiveSquareActivity → activity + 全部推荐 PASS",
                   aids.get("activity") == "PASS" and aids.get("deep_text") == "PASS",
                   str(sorted(aids)))
            expect("step10: 直启 am start -W（无 -S）、仅 BACK 清理",
                   any(e[0] == "sh" and "am start -W -n" in str(e[1])
                       and "LiveSquareActivity" in str(e[1]) and " -S " not in str(e[1])
                       for e in dev.events)
                   and not any(e[0] == "sh" and str(e[1]).startswith("input tap")
                               for e in dev.events), str([e for e in dev.events if e[0] == "sh"][:6]))
            rnd.close()
        # step10 负例：直启后前台仍 MainActivity → activity FAIL（不装到达）
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()   # fg 恒 MainActivity
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            dev.uidump_responses = [nodlg15.encode(), square_x10.encode()]
            dev.screencap_plan = [True]
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_10(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step10: 前台未达 LiveSquareActivity → activity FAIL",
                   aids.get("activity") == "FAIL", str(sorted(aids)))
            rnd.close()
        # step18：直启 LoginActivity → 三模式文案 + DPAD_DOWN 焦点切面板（rid 口径）
        # fg 序列：ensure_home / _wait_fg(Login) / _assert_activity(Login) /
        #          BACK _wait_fg(Main) / _assert_activity(Main)
        nodlg18 = "<hierarchy><node text=\"home\" bounds=\"[0,0][10,10]\"/></hierarchy>"
        qr_x18 = ("<hierarchy>"
                  "<node text=\"扫码登录\" resource-id=\"com.wintersold1er.bilitv:id/btn_mode_qr\" bounds=\"[40,120][300,180]\"/>"
                  "<node text=\"手机号验证\" resource-id=\"com.wintersold1er.bilitv:id/btn_mode_sms\" bounds=\"[40,200][300,260]\"/>"
                  "<node text=\"账号密码登录\" resource-id=\"com.wintersold1er.bilitv:id/btn_mode_account\" bounds=\"[40,280][300,340]\"/>"
                  "<node resource-id=\"com.wintersold1er.bilitv:id/panel_qr\" bounds=\"[400,100][900,500]\"/>"
                  "<node resource-id=\"com.wintersold1er.bilitv:id/iv_tv_qrcode\" bounds=\"[500,120][800,420]\"/>"
                  "</hierarchy>")
        sms_x18 = ("<hierarchy>"
                   "<node text=\"扫码登录\" resource-id=\"com.wintersold1er.bilitv:id/btn_mode_qr\" bounds=\"[40,120][300,180]\"/>"
                   "<node text=\"手机号验证\" resource-id=\"com.wintersold1er.bilitv:id/btn_mode_sms\" bounds=\"[40,200][300,260]\"/>"
                   "<node text=\"账号密码登录\" resource-id=\"com.wintersold1er.bilitv:id/btn_mode_account\" bounds=\"[40,280][300,340]\"/>"
                   "<node resource-id=\"com.wintersold1er.bilitv:id/panel_sms\" bounds=\"[400,100][900,500]\"/>"
                   "<node resource-id=\"com.wintersold1er.bilitv:id/et_sms_phone\" bounds=\"[420,120][880,180]\"/>"
                   "<node resource-id=\"com.wintersold1er.bilitv:id/et_sms_code\" bounds=\"[420,200][880,260]\"/>"
                   "</hierarchy>")
        acct_x18 = ("<hierarchy>"
                    "<node text=\"扫码登录\" resource-id=\"com.wintersold1er.bilitv:id/btn_mode_qr\" bounds=\"[40,120][300,180]\"/>"
                    "<node text=\"手机号验证\" resource-id=\"com.wintersold1er.bilitv:id/btn_mode_sms\" bounds=\"[40,200][300,260]\"/>"
                    "<node text=\"账号密码登录\" resource-id=\"com.wintersold1er.bilitv:id/btn_mode_account\" bounds=\"[40,280][300,340]\"/>"
                    "<node resource-id=\"com.wintersold1er.bilitv:id/panel_account\" bounds=\"[400,100][900,500]\"/>"
                    "<node resource-id=\"com.wintersold1er.bilitv:id/et_account_username\" bounds=\"[420,120][880,180]\"/>"
                    "<node resource-id=\"com.wintersold1er.bilitv:id/et_account_password\" bounds=\"[420,200][880,260]\"/>"
                    "</hierarchy>")
        with tempfile.TemporaryDirectory() as td:
            dev = _FlipFgDev([PKG + "/.MainActivity", PKG + "/.LoginActivity",
                              PKG + "/.LoginActivity", PKG + "/.MainActivity",
                              PKG + "/.MainActivity"])
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            # on_key 驱动：初始全部预编为 QR 面板——仅当 DPAD_DOWN(20) 实际
            # 到达时才把「下一 dump」切换为 sms/acct，证明测的是焦点切换而
            # 非预编 dump 序（无 on_key 时 sms/acct 恒为 QR → FAIL）。
            dev.uidump_responses = [nodlg18.encode(), qr_x18.encode(),
                                    qr_x18.encode(), qr_x18.encode()]

            def _key18(code, count):
                if code == 20 and count == 1:
                    dev.uidump_responses[dev._uid] = sms_x18.encode()
                elif code == 20 and count == 2:
                    dev.uidump_responses[dev._uid] = acct_x18.encode()
            dev.on_key = _key18
            dev.screencap_plan = [True]
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_18(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step18: on_key(DPAD_DOWN) 驱动 QR→SMS→账号面板逐切全 PASS",
                   aids.get("deep_text:login_modes") == "PASS"
                   and aids.get("login_panel:qr") == "PASS"
                   and aids.get("login_panel:sms") == "PASS"
                   and aids.get("login_panel:account") == "PASS"
                   and aids.get("activity") == "PASS"
                   and len([e for e in dev.events if e[0] == "sh"
                            and "keyevent 20" in str(e[1])]) >= 2, str(aids))
            expect("step18: 直启 LoginActivity（am start -W，无 -S 清数据）、无 tap/OK",
                   any(e[0] == "sh" and "am start -W -n" in str(e[1])
                       and "LoginActivity" in str(e[1]) and " -S " not in str(e[1])
                       for e in dev.events)
                   and not any(e[0] == "sh" and str(e[1]).startswith("input tap")
                               for e in dev.events)
                   and not any(e[0] == "sh" and "keyevent 23" in str(e[1])
                               for e in dev.events))
            rnd.close()
        # step18 负例：DOWN 后仍停 QR 面板 → login_panel:sms FAIL（不装切换成功）
        with tempfile.TemporaryDirectory() as td:
            dev = _FlipFgDev([PKG + "/.MainActivity", PKG + "/.LoginActivity",
                              PKG + "/.LoginActivity", PKG + "/.MainActivity",
                              PKG + "/.MainActivity"])
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            dev.uidump_responses = [nodlg18.encode(), qr_x18.encode(),
                                    qr_x18.encode(), acct_x18.encode()]
            dev.screencap_plan = [True]
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_18(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step18: DOWN 后仍 QR 面板 → login_panel:sms FAIL",
                   aids.get("login_panel:sms") == "FAIL", str(sorted(aids)))
            rnd.close()

        # ---- step 19/20：Phase 2 个人中心四入口 + 通知中心直启 ----
        nodlg19 = "<hierarchy><node text=\"home\" bounds=\"[0,0][10,10]\"/></hierarchy>"
        home_mine19 = ("<hierarchy><node text=\"个人中心\" "
                       "resource-id=\"com.wintersold1er.bilitv:id/bubble_server\" "
                       "bounds=\"[270,24][399,64]\" clickable=\"true\"/></hierarchy>")
        def _mine_grid19(*labels):
            parts = ["<hierarchy>",
                     "<node resource-id=\"com.wintersold1er.bilitv:id/setting_rv\" bounds=\"[40,300][1240,640]\"/>"]
            for i, lab in enumerate(labels):
                y1, y2 = 300 + i * 80, 400 + i * 80
                parts.append(f"<node resource-id=\"com.wintersold1er.bilitv:id/setting_item_root\" "
                             f"bounds=\"[40,{y1}][240,{y2}]\" clickable=\"true\"/>")
                parts.append(f"<node text=\"{lab.replace('&', '&amp;')}\" resource-id=\"com.wintersold1er.bilitv:id/setting_title\" "
                             f"bounds=\"[60,{y1 + 20}][200,{y1 + 50}]\"/>")
            return "".join(parts) + "</hierarchy>"
        mine_grid19 = _mine_grid19("网络诊断", "帮助与反馈", "协议&隐私保护", "扫码投屏")
        netdiag_ok19 = ("<hierarchy>"
                        "<node text=\"网络诊断\" resource-id=\"com.wintersold1er.bilitv:id/diagnosis_title\" bounds=\"[100,60][300,110]\"/>"
                        "<node text=\"正常\" resource-id=\"com.wintersold1er.bilitv:id/diagnosis_tv_status\" bounds=\"[100,150][200,180]\"/>"
                        "<node text=\"网络一切正常哦~\" resource-id=\"com.wintersold1er.bilitv:id/check_result\" bounds=\"[200,600][900,640]\"/>"
                        "</hierarchy>")
        help_ok19 = ("<hierarchy>"
                     "<node text=\"帮助与反馈\" resource-id=\"com.wintersold1er.bilitv:id/help_title\" bounds=\"[100,55][350,104]\"/>"
                     "<node text=\"快捷反馈\" resource-id=\"com.wintersold1er.bilitv:id/help_tab_title\" bounds=\"[100,145][245,188]\"/>"
                     "</hierarchy>")
        webview_empty19 = "<hierarchy><node bounds=\"[0,0][1280,720]\"/></hierarchy>"
        webview_guide19 = ("<hierarchy><node text=\"扫码投屏页\" bounds=\"[100,100][400,150]\"/>"
                           "</hierarchy>")

        def _run19(dumps, tap_map, key_map, key_fn=None):
            dev = FakeDev()
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            dev.uidump_responses = dumps
            dev.screencap_plan = [True] * 4
            dev.on_tap = lambda n: setattr(dev, "fg", tap_map.get(n, dev.fg)) if n in tap_map else None
            if key_fn is not None:
                # 滚动例：DOWN 等键不应占用 BACK 的 (code,count) 序号，改按 BACK 计数。
                dev.on_key = lambda code, count: key_fn(dev, code)
            else:
                dev.on_key = lambda code, count: setattr(dev, "fg", key_map.get((code, count), dev.fg)) if (code, count) in key_map else None
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_19(rnd)
            return dev, rnd

        _tap19 = {1: PKG + "/.MineActivity", 2: PKG + "/.NetDiagnosisActivity",
                  3: PKG + "/.HelpFeedbackActivity", 4: PKG + "/.ScrollableWebViewActivity",
                  5: PKG + "/.WebViewActivity"}
        _key19 = {(4, 1): PKG + "/.MineActivity", (4, 2): PKG + "/.MineActivity",
                  (4, 3): PKG + "/.MineActivity", (4, 4): PKG + "/.MineActivity",
                  (4, 5): PKG + "/.MainActivity"}
        _dumps19 = [nodlg19.encode(), home_mine19.encode(), mine_grid19.encode(),
                    netdiag_ok19.encode(), mine_grid19.encode(), help_ok19.encode(),
                    mine_grid19.encode(), webview_empty19.encode(),
                    mine_grid19.encode(), webview_guide19.encode()]
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run19(_dumps19, _tap19, _key19)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step19: 四入口全程 PASS（网络诊断终态/帮助标题/WebView 前台）",
                   aids.get("phase2_netdiag_result") == "PASS"
                   and aids.get("phase2_help_title") == "PASS"
                   and aids.get("phase2_webview:协议&隐私保护") == "PASS"
                   and aids.get("phase2_webview:扫码投屏") == "PASS"
                   and aids.get("activity") == "PASS"
                   and rnd.steps[0]["verdict"] == "PASS", str(aids))
            expect("step19: 5 次 tap（气泡+四入口），无 OK/CENTER",
                   len([e for e in dev.events if e[0] == "sh"
                        and str(e[1]).startswith("input tap")]) == 5
                   and not any(e[0] == "sh" and "keyevent 23" in str(e[1])
                               for e in dev.events))
            rnd.close()
        # step19 负例：check_result 始终检测中 → phase2_netdiag_result FAIL（缩短轮询窗口）
        netdiag_checking19 = ("<hierarchy>"
                              "<node text=\"正在检测网络状态...\" resource-id=\"com.wintersold1er.bilitv:id/check_result\" bounds=\"[200,600][900,640]\"/>"
                              "</hierarchy>")
        with tempfile.TemporaryDirectory() as td:
            _saved_wait = globals()["NETDIAG_WAIT_S"]
            globals()["NETDIAG_WAIT_S"] = 2.0
            try:
                dev, rnd = _run19([nodlg19.encode(), home_mine19.encode(), mine_grid19.encode(),
                                   netdiag_checking19.encode(), netdiag_checking19.encode(),
                                   netdiag_checking19.encode(), mine_grid19.encode(), help_ok19.encode(),
                                   mine_grid19.encode(), webview_empty19.encode(),
                                   mine_grid19.encode(), webview_guide19.encode()],
                                  _tap19, _key19)
            finally:
                globals()["NETDIAG_WAIT_S"] = _saved_wait
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step19: check_result 未达终态 → phase2_netdiag_result FAIL",
                   aids.get("phase2_netdiag_result") == "FAIL"
                   and rnd.steps[0]["verdict"] == "FAIL", str(aids))
            rnd.close()
        # step19 负例：帮助页缺标题与 Tab → phase2_help_title FAIL
        help_bad19 = ("<hierarchy>"
                      "<node text=\"加载失败，请重试\" resource-id=\"com.wintersold1er.bilitv:id/help_status\" bounds=\"[200,400][600,440]\"/>"
                      "</hierarchy>")
        with tempfile.TemporaryDirectory() as td:
            _saved_hwait, _saved_hpoll = globals()["HELP_WAIT_S"], globals()["HELP_POLL_S"]
            globals()["HELP_WAIT_S"], globals()["HELP_POLL_S"] = 1.0, 0.2
            try:
                dev, rnd = _run19([nodlg19.encode(), home_mine19.encode(), mine_grid19.encode(),
                                   netdiag_ok19.encode(), mine_grid19.encode()]
                                  + [help_bad19.encode()] * 6
                                  + [mine_grid19.encode(), webview_empty19.encode(),
                                     mine_grid19.encode(), webview_guide19.encode()],
                                  _tap19, _key19)
            finally:
                globals()["HELP_WAIT_S"], globals()["HELP_POLL_S"] = _saved_hwait, _saved_hpoll
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step19: 帮助页缺标题/Tab → 轮询耗尽 phase2_help_title FAIL",
                   aids.get("phase2_help_title") == "FAIL", str(aids))
            rnd.close()
        # step19 负例：加载态（静态标题在场、Tab 未渲染）→ 轮询耗尽 FAIL（不恒真 PASS）
        help_loading19 = ("<hierarchy>"
                          "<node text=\"帮助与反馈\" resource-id=\"com.wintersold1er.bilitv:id/help_title\" bounds=\"[100,55][350,104]\"/>"
                          "</hierarchy>")
        with tempfile.TemporaryDirectory() as td:
            _saved_hwait, _saved_hpoll = globals()["HELP_WAIT_S"], globals()["HELP_POLL_S"]
            globals()["HELP_WAIT_S"], globals()["HELP_POLL_S"] = 1.0, 0.2
            try:
                dev, rnd = _run19([nodlg19.encode(), home_mine19.encode(), mine_grid19.encode(),
                                   netdiag_ok19.encode(), mine_grid19.encode()]
                                  + [help_loading19.encode()] * 6
                                  + [mine_grid19.encode(), webview_empty19.encode(),
                                     mine_grid19.encode(), webview_guide19.encode()],
                                  _tap19, _key19)
            finally:
                globals()["HELP_WAIT_S"], globals()["HELP_POLL_S"] = _saved_hwait, _saved_hpoll
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step19: 帮助加载态（标题在/Tab 无）→ 轮询后 phase2_help_title FAIL",
                   aids.get("phase2_help_title") == "FAIL", str(aids))
            rnd.close()
        # step19 负例：协议&隐私保护两次 tap 后前台不符 → tap_missed → phase2_webview FAIL
        _tap19_bad = dict(_tap19)
        _tap19_bad[4] = PKG + "/.HelpFeedbackActivity"
        _tap19_bad[6] = PKG + "/.WebViewActivity"  # 两级 tap 后 tap 编号 +1
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run19([nodlg19.encode(), home_mine19.encode(), mine_grid19.encode(),
                               netdiag_ok19.encode(), mine_grid19.encode(), help_ok19.encode(),
                               mine_grid19.encode(), mine_grid19.encode(),  # 中心 tap + inset 复 dump
                               mine_grid19.encode(), webview_guide19.encode()],
                              _tap19_bad, _key19)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step19: 协议&隐私保护前台不符 → phase2_webview:协议&隐私保护 FAIL 且整步 FAIL",
                   aids.get("phase2_webview:协议&隐私保护") == "FAIL"
                   and rnd.steps[0]["verdict"] == "FAIL", str(aids))
            rnd.close()
        # step19 负例：网格无任何 setting_title → phase2_nav FAIL 且中止剩余项
        mine_empty19 = ("<hierarchy><node resource-id=\"com.wintersold1er.bilitv:id/setting_rv\" "
                        "bounds=\"[40,300][1240,640]\"/></hierarchy>")
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run19([nodlg19.encode(), home_mine19.encode(),
                               mine_empty19.encode(), mine_empty19.encode(), mine_empty19.encode()],
                              _tap19, _key19)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step19: 网格无 setting_title → phase2_nav FAIL 且仅气泡 1 tap 中止",
                   aids.get("phase2_nav") == "FAIL"
                   and len([e for e in dev.events if e[0] == "sh"
                            and str(e[1]).startswith("input tap")]) == 1, str(aids))
            rnd.close()

        # step19 正例：Mine 网格滚动路径——扫码投屏首屏屏外（y>720），
        # DPAD_DOWN×6 复 dump 后屏内命中并 tap 成功（非首屏直达）。
        mine_grid_off19 = ("<hierarchy>"
                           "<node resource-id=\"com.wintersold1er.bilitv:id/setting_rv\" bounds=\"[40,300][1240,640]\"/>"
                           "<node resource-id=\"com.wintersold1er.bilitv:id/setting_item_root\" bounds=\"[40,300][240,380]\" clickable=\"true\"/>"
                           "<node text=\"网络诊断\" resource-id=\"com.wintersold1er.bilitv:id/setting_title\" bounds=\"[60,320][200,350]\"/>"
                           "<node resource-id=\"com.wintersold1er.bilitv:id/setting_item_root\" bounds=\"[40,760][240,840]\" clickable=\"true\"/>"
                           "<node text=\"扫码投屏\" resource-id=\"com.wintersold1er.bilitv:id/setting_title\" bounds=\"[60,780][200,810]\"/>"
                           "</hierarchy>")
        with tempfile.TemporaryDirectory() as td:
            _backs19 = {"n": 0}

            def _key_scroll(dev, code):
                if code == 4:
                    _backs19["n"] += 1
                    dev.fg = (PKG + "/.MainActivity" if _backs19["n"] >= 5
                              else PKG + "/.MineActivity")
            dev, rnd = _run19([nodlg19.encode(), home_mine19.encode(), mine_grid19.encode(),
                               netdiag_ok19.encode(), mine_grid19.encode(), help_ok19.encode(),
                               mine_grid19.encode(), webview_empty19.encode(),
                               mine_grid_off19.encode(), mine_grid19.encode(),
                               webview_guide19.encode()],
                              _tap19, _key19, key_fn=_key_scroll)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step19: 目标项首屏屏外 → DPAD_DOWN 滚动复 dump 后命中 PASS",
                   aids.get("phase2_webview:扫码投屏") == "PASS"
                   and rnd.steps[0]["verdict"] == "PASS"
                   and any(e[0] == "sh" and "keyevent 20" in str(e[1]) for e in dev.events),
                   str(aids))
            rnd.close()
        # step19 负例：服务端 title 未知（有 setting_title 但无四入口文案）
        # → phase2_nav UNVERIFIED（不假 FAIL），不盲 tap。
        mine_unknown19 = _mine_grid19("自定义设置甲", "自定义设置乙")
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run19([nodlg19.encode(), home_mine19.encode()]
                              + [mine_unknown19.encode()] * 12, _tap19, _key19)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step19: 服务端 title 未知 → phase2_nav:网络诊断 UNVERIFIED 且仅气泡 tap",
                   aids.get("phase2_nav:网络诊断") == "UNVERIFIED"
                   and "phase2_nav:网络诊断" not in [a["id"] for a in rnd.steps[0]["assertions"]
                                                     if a["verdict"] == "FAIL"]
                   and len([e for e in dev.events if e[0] == "sh"
                            and str(e[1]).startswith("input tap")]) == 1, str(aids))
            rnd.close()
        # step19 文案兼容：旧 fallback 文案（权限信息/项目指引）仍命中新旧
        # 双文案查找；新文案同样命中（reviewer-45 官方文案审计切换）。
        _old_grid19 = _mine_grid19("网络诊断", "帮助与反馈", "权限信息", "项目指引")
        _root_old19 = ET.fromstring(_old_grid19)
        expect("step19: _find_setting_by_text 旧文案别名命中（权限信息/项目指引）",
               _find_setting_by_text(_root_old19, ("协议&隐私保护", "权限信息")) is not None
               and _find_setting_by_text(_root_old19, ("扫码投屏", "项目指引")) is not None)
        expect("step19: _find_setting_by_text 新文案命中",
               _find_setting_by_text(ET.fromstring(mine_grid19),
                                     ("协议&隐私保护", "权限信息")) is not None)

        # ---- step 20：通知中心直启 ----
        def _notif_xml(focus_idx, status=""):
            items = []
            for i, lab in enumerate(("系统通知", "预约提醒")):
                x1 = 100 + i * 165
                items.append(f"<node resource-id=\"com.wintersold1er.bilitv:id/notification_tab_item\" "
                             f"bounds=\"[{x1},145][{x1 + 145},191]\" focused=\"{'true' if i == focus_idx else 'false'}\" clickable=\"true\">"
                             f"<node text=\"{lab}\" resource-id=\"com.wintersold1er.bilitv:id/notification_tab_title\" "
                             f"bounds=\"[{x1},148][{x1 + 145},188]\"/></node>")
            st = (f"<node text=\"{status}\" resource-id=\"com.wintersold1er.bilitv:id/notification_status\" "
                  f"bounds=\"[645,418][735,451]\"/>" if status else "")
            return ("<hierarchy><node text=\"通知中心\" resource-id=\"com.wintersold1er.bilitv:id/notification_title\" "
                    "bounds=\"[100,55][230,104]\"/>" + "".join(items) + st + "</hierarchy>")
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            dev.uidump_responses = [nodlg19.encode(), _notif_xml(0, "暂无通知").encode(),
                                    _notif_xml(1, "暂无通知").encode(), _notif_xml(1, "暂无通知").encode()]
            dev.screencap_plan = [True]
            dev.sh_map.append(("NotificationCenterActivity",
                               lambda cmd: (setattr(dev, "fg", PKG + "/.NotificationCenterActivity"), "")[1]))
            dev.on_key = lambda code, count: setattr(dev, "fg", PKG + "/.MainActivity") if code == 4 else None
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_20(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step20: 直启通知中心 → 标题/双 Tab/空态 PASS",
                   aids.get("notification_anchors") == "PASS"
                   and aids.get("notification_state") == "PASS"
                   and aids.get("activity") == "PASS", str(aids))
            expect("step20: DPAD_RIGHT 焦点移至预约提醒 → notification_tab_switch PASS",
                   aids.get("notification_tab_switch") == "PASS", str(aids))
            expect("step20: 直启 am start -W 无 -S（页面级，不清数据）",
                   any(e[0] == "sh" and "am start -W -n" in str(e[1])
                       and "NotificationCenterActivity" in str(e[1]) and " -S " not in str(e[1])
                       for e in dev.events))
            rnd.close()
        # step20 负例：直启失败 → nav_notification_center UNVERIFIED（不伪造到达）
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            dev.shr_override = CmdResult(1, "", "Error: can't find service")
            dev.uidump_responses = [nodlg19.encode()]
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_20(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step20: am start 失败 → nav_notification_center UNVERIFIED",
                   aids.get("nav_notification_center") == "UNVERIFIED", str(sorted(aids)))
            rnd.close()
        # step20 负例：DPAD_RIGHT 后焦点仍在「系统通知」→ UNVERIFIED 且不发 DPAD_CENTER
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            dev.uidump_responses = [nodlg19.encode(), _notif_xml(0, "暂无通知").encode(),
                                    _notif_xml(0, "暂无通知").encode()]
            dev.screencap_plan = [True]
            dev.sh_map.append(("NotificationCenterActivity",
                               lambda cmd: (setattr(dev, "fg", PKG + "/.NotificationCenterActivity"), "")[1]))
            dev.on_key = lambda code, count: setattr(dev, "fg", PKG + "/.MainActivity") if code == 4 else None
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_20(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step20: Tab 未切（焦点仍系统通知）→ UNVERIFIED 且无 DPAD_CENTER",
                   aids.get("notification_tab_switch") == "UNVERIFIED"
                   and not any(e[0] == "sh" and "keyevent 23" in str(e[1]) for e in dev.events),
                   str(aids))
            rnd.close()
        # step20 负例：锚点缺失（无 notification_title）→ notification_anchors FAIL
        notif_no_title20 = ("<hierarchy>"
                            "<node resource-id=\"com.wintersold1er.bilitv:id/notification_tab_item\" bounds=\"[100,145][245,191]\" focused=\"true\" clickable=\"true\">"
                            "<node text=\"系统通知\" resource-id=\"com.wintersold1er.bilitv:id/notification_tab_title\" bounds=\"[100,148][245,188]\"/></node>"
                            "<node resource-id=\"com.wintersold1er.bilitv:id/notification_tab_item\" bounds=\"[265,145][410,191]\" focused=\"false\" clickable=\"true\">"
                            "<node text=\"预约提醒\" resource-id=\"com.wintersold1er.bilitv:id/notification_tab_title\" bounds=\"[265,148][410,188]\"/></node>"
                            "<node text=\"暂无通知\" resource-id=\"com.wintersold1er.bilitv:id/notification_status\" bounds=\"[645,418][735,451]\"/>"
                            "</hierarchy>")
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            dev.uidump_responses = [nodlg19.encode(), notif_no_title20.encode(),
                                    _notif_xml(1, "暂无通知").encode(),
                                    _notif_xml(1, "暂无通知").encode()]
            dev.screencap_plan = [True]
            dev.sh_map.append(("NotificationCenterActivity",
                               lambda cmd: (setattr(dev, "fg", PKG + "/.NotificationCenterActivity"), "")[1]))
            dev.on_key = lambda code, count: setattr(dev, "fg", PKG + "/.MainActivity") if code == 4 else None
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_20(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step20: 锚点缺失（无 notification_title）→ notification_anchors FAIL",
                   aids.get("notification_anchors") == "FAIL", str(aids))
            rnd.close()

        # ---- step 21：SettingActivity 四 tab ----
        def _setting_tabs21():
            return "".join(
                f"<node text=\"{t}\" resource-id=\"com.wintersold1er.bilitv:id/setting_tab_text\" "
                f"bounds=\"[50,{y}][414,{y + 75}]\" clickable=\"true\"/>"
                for t, y in (("播放设置", 141), ("隐私设置", 229),
                             ("高级设置", 316), ("分区管理", 404)))
        # round-042 setting-skip-supplement 01-initial.xml 等价三行顺序：
        # 清晰度 [464,221] → 跳过片头片尾 [464,381] → 在线人数显示 [464,541]。
        setting_play21 = ("<hierarchy>" + _setting_tabs21()
                          + "<node text=\"播放设置\" resource-id=\"com.wintersold1er.bilitv:id/setting_play_title\" bounds=\"[464,140][574,181]\"/>"
                          + "<node resource-id=\"com.wintersold1er.bilitv:id/setting_play_rows\" bounds=\"[464,221][1180,645]\">"
                          + "<node text=\"清晰度\" bounds=\"[464,221][531,255]\"/>"
                          + "<node text=\"720P 高清\" bounds=\"[766,274][903,341]\" selected=\"true\" clickable=\"true\"/>"
                          + "<node text=\"跳过片头片尾\" bounds=\"[464,381][599,415]\"/>"
                          + "<node text=\"开启\" bounds=\"[464,434][549,501]\" selected=\"true\" clickable=\"true\"/>"
                          + "<node text=\"关闭\" bounds=\"[564,434][649,501]\" selected=\"false\" clickable=\"true\"/>"
                          + "<node text=\"在线人数显示\" bounds=\"[464,541][599,575]\"/>"
                          + "<node text=\"开启\" bounds=\"[464,594][549,605]\" selected=\"true\" clickable=\"true\"/>"
                          + "<node text=\"关闭\" bounds=\"[564,594][649,605]\" selected=\"false\" clickable=\"true\"/>"
                          + "</node></hierarchy>")
        setting_privacy_list21 = ("<hierarchy>" + _setting_tabs21()
                          + "<node text=\"隐私设置\" resource-id=\"com.wintersold1er.bilitv:id/setting_privacy_title\" bounds=\"[464,140][574,181]\"/>"
                          + "<node resource-id=\"com.wintersold1er.bilitv:id/setting_privacy_rv\" bounds=\"[464,221][1180,645]\"/>"
                          + "<node text=\"同步历史记录\" resource-id=\"com.wintersold1er.bilitv:id/privacy_item_label\" bounds=\"[464,234][599,268]\"/>"
                          + "<node text=\"展示收藏记录\" resource-id=\"com.wintersold1er.bilitv:id/privacy_item_label\" bounds=\"[464,440][599,474]\"/>"
                          + "</hierarchy>")
        setting_privacy_error21 = ("<hierarchy>" + _setting_tabs21()
                          + "<node text=\"隐私设置\" resource-id=\"com.wintersold1er.bilitv:id/setting_privacy_title\" bounds=\"[464,140][574,181]\"/>"
                          + "<node text=\"网络访问错误\" resource-id=\"com.wintersold1er.bilitv:id/setting_privacy_status\" bounds=\"[464,221][900,260]\"/>"
                          + "<node text=\"重试\" resource-id=\"com.wintersold1er.bilitv:id/setting_privacy_retry\" bounds=\"[464,600][700,650]\" clickable=\"true\"/>"
                          + "</hierarchy>")
        # poll 次数由真实时钟决定（wait/poll 注入后约 2–3 次）：fixture 兼含
        # advanced 锚点，使轮询消费数漂移时后续段仍对齐（本例只断 privacy 判据）。
        setting_privacy_loading21 = ("<hierarchy>" + _setting_tabs21()
                          + "<node text=\"隐私设置\" resource-id=\"com.wintersold1er.bilitv:id/setting_privacy_title\" bounds=\"[464,140][574,181]\"/>"
                          + "<node text=\"加载中…\" resource-id=\"com.wintersold1er.bilitv:id/setting_privacy_status\" bounds=\"[464,221][700,260]\"/>"
                          + "<node text=\"高级设置\" resource-id=\"com.wintersold1er.bilitv:id/setting_advanced_title\" bounds=\"[464,140][574,181]\"/>"
                          + "<node text=\"个性化推荐\" resource-id=\"com.wintersold1er.bilitv:id/setting_advanced_label\" bounds=\"[464,351][576,385]\"/>"
                          + "<node resource-id=\"com.wintersold1er.bilitv:id/setting_advanced_chips\" bounds=\"[464,405][1180,473]\">"
                          + "<node text=\"开启\" bounds=\"[464,405][549,473]\" selected=\"true\" clickable=\"true\"/>"
                          + "<node text=\"关闭\" bounds=\"[564,405][649,473]\" selected=\"false\" clickable=\"true\"/>"
                          + "</node></hierarchy>")
        setting_advanced21 = ("<hierarchy>" + _setting_tabs21()
                          + "<node text=\"高级设置\" resource-id=\"com.wintersold1er.bilitv:id/setting_advanced_title\" bounds=\"[464,140][574,181]\"/>"
                          + "<node text=\"说明文字\" resource-id=\"com.wintersold1er.bilitv:id/setting_advanced_desc\" bounds=\"[464,221][1180,311]\"/>"
                          + "<node text=\"个性化推荐\" resource-id=\"com.wintersold1er.bilitv:id/setting_advanced_label\" bounds=\"[464,351][576,385]\"/>"
                          + "<node resource-id=\"com.wintersold1er.bilitv:id/setting_advanced_chips\" bounds=\"[464,405][1180,473]\">"
                          + "<node text=\"开启\" bounds=\"[464,405][549,473]\" selected=\"true\" clickable=\"true\"/>"
                          + "<node text=\"关闭\" bounds=\"[564,405][649,473]\" selected=\"false\" clickable=\"true\"/>"
                          + "</node></hierarchy>")
        setting_dialog21 = (setting_advanced21[:-len("</hierarchy>")]
                          + "<node text=\"关闭个性化内容推荐\" resource-id=\"android:id/alertTitle\" bounds=\"[284,251][995,295]\"/>"
                          + "<node text=\"保持现状\" resource-id=\"android:id/button1\" bounds=\"[893,418][1013,490]\" clickable=\"true\"/>"
                          + "<node text=\"关闭\" resource-id=\"android:id/button2\" bounds=\"[797,418][893,490]\" clickable=\"true\"/>"
                          + "</hierarchy>")
        setting_missing_tabs21 = ("<hierarchy>"
                          + "<node text=\"播放设置\" resource-id=\"com.wintersold1er.bilitv:id/setting_tab_text\" bounds=\"[50,141][414,216]\" clickable=\"true\"/>"
                          + "<node text=\"隐私设置\" resource-id=\"com.wintersold1er.bilitv:id/setting_tab_text\" bounds=\"[50,229][414,304]\" clickable=\"true\"/>"
                          + "<node text=\"播放设置\" resource-id=\"com.wintersold1er.bilitv:id/setting_play_title\" bounds=\"[464,140][574,181]\"/>"
                          + "<node text=\"清晰度\" bounds=\"[464,381][531,415]\"/>"
                          + "</hierarchy>")
        mine_grid21 = _mine_grid19("设置", "网络诊断")

        def _run21(dumps, tap_map, key_map):
            dev = FakeDev()
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            dev.uidump_responses = dumps
            dev.screencap_plan = [True] * 6
            dev.on_tap = lambda n: setattr(dev, "fg", tap_map.get(n, dev.fg)) if n in tap_map else None
            dev.on_key = lambda code, count: setattr(dev, "fg", key_map.get((code, count), dev.fg)) if (code, count) in key_map else None
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_21(rnd)
            return dev, rnd

        _tap21 = {1: PKG + "/.MineActivity", 2: PKG + "/.SettingActivity",
                  3: PKG + "/.SettingActivity", 4: PKG + "/.SettingActivity",
                  5: PKG + "/.SettingActivity", 6: PKG + "/.SettingActivity",
                  7: PKG + "/.RegionManageActivity"}
        _key21 = {(4, 1): PKG + "/.SettingActivity", (4, 2): PKG + "/.MineActivity",
                  (4, 3): PKG + "/.MainActivity"}
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run21(
                [nodlg19.encode(), home_mine19.encode(), mine_grid21.encode(),
                 setting_play21.encode(), setting_play21.encode(),
                 setting_privacy_list21.encode(), setting_privacy_list21.encode(),
                 setting_advanced21.encode(), setting_dialog21.encode(),
                 setting_advanced21.encode(), setting_advanced21.encode()],
                _tap21, _key21)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step21: 四 tab 全程 PASS（tabs/默认行/隐私列表/高级标签/对话框保持现状/分区往返）",
                   all(aids.get(k) == "PASS" for k in (
                       "setting_tabs", "setting_play_default", "setting_privacy_state",
                       "setting_advanced_label", "setting_advanced_dialog",
                       "setting_advanced_keep", "setting_category_nav",
                       "setting_category_back", "activity", "no_new_crash"))
                   and rnd.steps[0]["verdict"] == "PASS", str(aids))
            expect("step21: 7 次 tap（气泡+设置+3 tab+关闭 chip+保持现状），无 OK/CENTER",
                   len([e for e in dev.events if e[0] == "sh"
                        and str(e[1]).startswith("input tap")]) == 7
                   and not any(e[0] == "sh" and "keyevent 23" in str(e[1])
                               for e in dev.events), str(aids))
            rnd.close()
        # step21 负例：设置 tap 未达 SettingActivity（tap_missed）→ setting_open FAIL
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run21(
                [nodlg19.encode(), home_mine19.encode(), mine_grid21.encode(),
                 mine_grid21.encode()],
                {1: PKG + "/.MineActivity"}, {(4, 1): PKG + "/.MainActivity"})
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step21: 设置 tap 未达 SettingActivity → setting_open FAIL",
                   aids.get("setting_open") == "FAIL"
                   and rnd.steps[0]["verdict"] == "FAIL", str(sorted(aids)))
            rnd.close()
        # step21 负例：左栏缺高级/分区 tab → setting_tabs FAIL，后续段 UNVERIFIED。
        # dump 消费序（逐项钉死，队列错位任一项都会使对应断言翻转）：
        #  1 nodlg19            ensure_home 弹窗查杀
        #  2 home_mine19        _enter_mine 气泡 dump
        #  3 mine_grid21        _open_phase2_entry 首 dump（tap 达 SettingActivity）
        #  4 setting_missing…   21-setting-play（仅播放/隐私 tab + 仅「清晰度」行：
        #                       setting_tabs FAIL 且 AND 口径 setting_play_default FAIL）
        #  5 setting_missing…   21-privacy-tab（隐私 tab 在场 → tap 成功）
        #  6 setting_privacy…   21-privacy-poll 首轮 list → privacy PASS 立即停轮
        #  7 setting_missing…   21-advanced-tab（高级 tab 缺失 → tab_missing）
        #  8 setting_missing…   21-category-tab（分区 tab 缺失 → tab_missing）
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run21(
                [nodlg19.encode(), home_mine19.encode(), mine_grid21.encode(),
                 setting_missing_tabs21.encode(), setting_missing_tabs21.encode(),
                 setting_privacy_list21.encode(), setting_missing_tabs21.encode(),
                 setting_missing_tabs21.encode()],
                {1: PKG + "/.MineActivity", 2: PKG + "/.SettingActivity",
                 3: PKG + "/.SettingActivity"},
                {(4, 1): PKG + "/.MineActivity", (4, 2): PKG + "/.MainActivity"})
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step21: 缺高级/分区 tab → setting_tabs/play_default FAIL、隐私 PASS、后续段全 UNVERIFIED",
                   aids.get("setting_tabs") == "FAIL"
                   and aids.get("setting_play_default") == "FAIL"
                   and aids.get("setting_privacy_state") == "PASS"
                   and aids.get("setting_advanced_label") == "UNVERIFIED"
                   and aids.get("setting_advanced_dialog") == "UNVERIFIED"
                   and aids.get("setting_advanced_keep") == "UNVERIFIED"
                   and aids.get("setting_category_nav") == "UNVERIFIED"
                   and aids.get("setting_category_back") == "UNVERIFIED", str(aids))
            rnd.close()
        # step21 负例：隐私轮询超时既无列表也无重试/空态 → UNVERIFIED（不假 FAIL）
        with tempfile.TemporaryDirectory() as td:
            _saved_pwait, _saved_ppoll = globals()["SETTING_PRIVACY_WAIT_S"], globals()["SETTING_PRIVACY_POLL_S"]
            globals()["SETTING_PRIVACY_WAIT_S"], globals()["SETTING_PRIVACY_POLL_S"] = 0.5, 0.25
            try:
                dev, rnd = _run21(
                    [nodlg19.encode(), home_mine19.encode(), mine_grid21.encode(),
                     setting_play21.encode(), setting_play21.encode()]
                    + [setting_privacy_loading21.encode()] * 3
                    + [setting_advanced21.encode(), setting_dialog21.encode(),
                       setting_advanced21.encode(), setting_advanced21.encode()],
                    _tap21, _key21)
            finally:
                globals()["SETTING_PRIVACY_WAIT_S"], globals()["SETTING_PRIVACY_POLL_S"] = _saved_pwait, _saved_ppoll
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step21: 隐私加载态无列表无重试 → setting_privacy_state UNVERIFIED",
                   aids.get("setting_privacy_state") == "UNVERIFIED"
                   and "setting_privacy_state" not in [a["id"] for a in rnd.steps[0]["assertions"]
                                                        if a["verdict"] == "FAIL"], str(aids))
            rnd.close()
        # step21 负例：分区 tab tap 未达 RegionManageActivity → setting_category_nav FAIL
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run21(
                [nodlg19.encode(), home_mine19.encode(), mine_grid21.encode(),
                 setting_play21.encode(), setting_play21.encode(),
                 setting_privacy_list21.encode(), setting_privacy_list21.encode(),
                 setting_advanced21.encode(), setting_dialog21.encode(),
                 setting_advanced21.encode(), setting_advanced21.encode()],
                {k: v for k, v in _tap21.items() if k != 7},
                {(4, 1): PKG + "/.MineActivity", (4, 2): PKG + "/.MainActivity"})
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step21: 分区未达 RegionManageActivity → setting_category_nav FAIL 且 back UNVERIFIED",
                   aids.get("setting_category_nav") == "FAIL"
                   and aids.get("setting_advanced_dialog") == "PASS"
                   and aids.get("setting_category_back") == "UNVERIFIED", str(aids))
            rnd.close()
        # step21 负例：tap「保持现状」后复 dump 对话框仍在场 → keep FAIL
        # （绝不拿对话框遮挡下的 chip selected=true 假 PASS；消费序同全程正例，
        # 第 10 个 dump after-keep 改为 dialog 态，第 11 个为分区 tab dump）
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run21(
                [nodlg19.encode(), home_mine19.encode(), mine_grid21.encode(),
                 setting_play21.encode(), setting_play21.encode(),
                 setting_privacy_list21.encode(), setting_privacy_list21.encode(),
                 setting_advanced21.encode(), setting_dialog21.encode(),
                 setting_dialog21.encode(), setting_advanced21.encode()],
                _tap21, _key21)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step21: 保持现状后对话框仍在场 → setting_advanced_keep FAIL（非假 PASS）",
                   aids.get("setting_advanced_dialog") == "PASS"
                   and aids.get("setting_advanced_keep") == "FAIL"
                   and aids.get("setting_category_nav") == "PASS", str(aids))
            rnd.close()
        # step21 负例：button1 屏外 → 不 tap「保持现状」，keep UNVERIFIED。
        # 消费序：无 after-keep dump，第 10 个即分区 tab dump；tap 共 6 次（无 keep tap）。
        setting_dialog_off21 = setting_dialog21.replace(
            'bounds="[893,418][1013,490]"', 'bounds="[2000,418][2120,490]"')
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run21(
                [nodlg19.encode(), home_mine19.encode(), mine_grid21.encode(),
                 setting_play21.encode(), setting_play21.encode(),
                 setting_privacy_list21.encode(), setting_privacy_list21.encode(),
                 setting_advanced21.encode(), setting_dialog_off21.encode(),
                 setting_advanced21.encode()],
                # keep tap 被屏内门控拦截：分区 tap 顺延为第 6 次 → 映射 RegionManage
                {**_tap21, 6: PKG + "/.RegionManageActivity"}, _key21)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step21: button1 屏外 → keep UNVERIFIED 且不发 keep tap（6 tap）",
                   aids.get("setting_advanced_dialog") == "PASS"
                   and aids.get("setting_advanced_keep") == "UNVERIFIED"
                   and aids.get("setting_category_nav") == "PASS"
                   and len([e for e in dev.events if e[0] == "sh"
                            and str(e[1]).startswith("input tap")]) == 6, str(aids))
            rnd.close()
        # step21 负例：tap「保持现状」后 _wait_fg 未达 SettingActivity → keep UNVERIFIED，
        # 不复 dump 判开启态（消费序止于 dialog dump；分区段随前台不符显式 UNVERIFIED）。
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run21(
                [nodlg19.encode(), home_mine19.encode(), mine_grid21.encode(),
                 setting_play21.encode(), setting_play21.encode(),
                 setting_privacy_list21.encode(), setting_privacy_list21.encode(),
                 setting_advanced21.encode(), setting_dialog21.encode()],
                {**_tap21, 6: PKG + "/.MainActivity"}, _key21)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step21: 保持现状后 _wait_fg 未达 → keep UNVERIFIED 且分区段 UNVERIFIED",
                   aids.get("setting_advanced_dialog") == "PASS"
                   and aids.get("setting_advanced_keep") == "UNVERIFIED"
                   and aids.get("setting_category_nav") == "UNVERIFIED"
                   and aids.get("setting_category_back") == "UNVERIFIED", str(aids))
            rnd.close()
        # step21 正例：隐私错误重试态 → setting_privacy_state PASS（kind=retry）
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run21(
                [nodlg19.encode(), home_mine19.encode(), mine_grid21.encode(),
                 setting_play21.encode(), setting_play21.encode(),
                 setting_privacy_error21.encode(), setting_play21.encode(),
                 setting_advanced21.encode(), setting_dialog21.encode(),
                 setting_advanced21.encode(), setting_advanced21.encode()],
                _tap21, _key21)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            _priv = next((a for a in rnd.steps[0]["assertions"]
                          if a["id"] == "setting_privacy_state"), {})
            expect("step21: 隐私错误重试态 → setting_privacy_state PASS（kind=retry）",
                   aids.get("setting_privacy_state") == "PASS"
                   and "kind=retry" in _priv.get("detail", ""), str(_priv))
            rnd.close()
        # step21 helper 判别：tab/chip 容器限定/隐私分类/对话框 rid 判据
        _root_play21 = ET.fromstring(setting_play21)
        _root_adv21 = ET.fromstring(setting_advanced21)
        _root_dlg21 = ET.fromstring(setting_dialog21)
        expect("step21 helper: _find_setting_tab 命中隐私设置且拒绝未知文案",
               _find_setting_tab(_root_play21, "隐私设置") is not None
               and _find_setting_tab(_root_play21, "家长设置") is None)
        expect("step21 helper: _chip_in_container 限定容器子树（高级 chips 关闭命中/播放 chips 不串）",
               _chip_in_container(_root_adv21, "setting_advanced_chips", "关闭") is not None
               and _chip_in_container(_root_play21, "setting_advanced_chips", "关闭") is None
               and _chip_in_container(_root_play21, "setting_play_rows", "关闭") is not None)
        expect("step21 helper: _privacy_state 列表/重试/空态/加载分类",
               _privacy_state(ET.fromstring(setting_privacy_list21))[0] == "list"
               and _privacy_state(ET.fromstring(setting_privacy_error21))[0] == "retry"
               and _privacy_state(ET.fromstring(
                   "<hierarchy><node text=\"暂无数据\" resource-id=\"com.wintersold1er.bilitv:id/setting_privacy_status\" bounds=\"[0,0][10,10]\"/></hierarchy>"))[0] == "empty"
               and _privacy_state(ET.fromstring(setting_privacy_loading21))[0] == "none")
        expect("step21 helper: _dialog_state 命中 AlertDialog 且非对话框 dump 拒绝",
               _dialog_state(_root_dlg21)[0] == "关闭个性化内容推荐"
               and _dialog_state(_root_dlg21)[1] == (893, 418, 1013, 490)
               and _dialog_state(_root_adv21) == (None, None, None))
        # _play_rows_order：三行 top 升序正例；缺 skip 行/乱序/屏外均拒，
        # 且不查 chip selected（初始值不硬编码）。
        expect("step21 helper: _play_rows_order 三行 top 升序 → ok",
               _play_rows_order(_root_play21, 1280, 720)
               == (True, ["清晰度", "跳过片头片尾", "在线人数显示"]))
        _play_noskip21 = setting_play21.replace(
            '<node text="跳过片头片尾" bounds="[464,381][599,415]"/>', '')
        expect("step21 helper: _play_rows_order 缺跳过片头片尾行 → 不 ok（found 仅两行）",
               _play_rows_order(ET.fromstring(_play_noskip21), 1280, 720)
               == (False, ["清晰度", "在线人数显示"]))
        # 屏内互换：跳过片头片尾 381→541、在线人数显示 541→381（两行均
        # 完全屏内，575<=720），只改 top 序不触发 _bounds_on_screen 排除——
        # 否则 found 仅剩两行、忽略 top 排序的实现也能通过，隔离不到排序。
        _play_reorder21 = setting_play21.replace(
            'bounds="[464,381][599,415]"', 'bounds="[464,1111][599,1112]"').replace(
            'bounds="[464,541][599,575]"', 'bounds="[464,381][599,415]"').replace(
            'bounds="[464,1111][599,1112]"', 'bounds="[464,541][599,575]"')
        expect("step21 helper: _play_rows_order skip/在线人数 top 互换（乱序）→ 不 ok",
               _play_rows_order(ET.fromstring(_play_reorder21), 1280, 720)
               == (False, ["清晰度", "在线人数显示", "跳过片头片尾"]))
        _play_offscreen21 = setting_play21.replace(
            'bounds="[464,381][599,415]"', 'bounds="[464,2000][599,2034]"')
        expect("step21 helper: _play_rows_order skip 行屏外 → 不 ok（屏内门控）",
               _play_rows_order(ET.fromstring(_play_offscreen21), 1280, 720)
               == (False, ["清晰度", "在线人数显示"]))
        expect("step21 helper: _play_rows_order(None) → (False, [])",
               _play_rows_order(None, 1280, 720) == (False, []))
        # step21 负例：仅缺跳过片头片尾行（其余两行顺序/屏内正常）→
        # setting_play_default FAIL（旧两行口径会假 PASS），后续段仍正常。
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run21(
                [nodlg19.encode(), home_mine19.encode(), mine_grid21.encode(),
                 _play_noskip21.encode(), setting_play21.encode(),
                 setting_privacy_list21.encode(), setting_privacy_list21.encode(),
                 setting_advanced21.encode(), setting_dialog21.encode(),
                 setting_advanced21.encode(), setting_advanced21.encode()],
                _tap21, _key21)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step21: 缺跳过片头片尾行 → setting_play_default FAIL（tabs/后续段不受连带）",
                   aids.get("setting_tabs") == "PASS"
                   and aids.get("setting_play_default") == "FAIL"
                   and aids.get("setting_privacy_state") == "PASS"
                   and aids.get("setting_category_nav") == "PASS", str(aids))
            rnd.close()

        # ---- step 22：PlayerLabActivity 播放实验室（code6）----
        def _playerlab_xml22(speed_on=False, include_speed=True):
            def _row(label, y_label, y_chip, on):
                chips = ""
                for txt, x1, x2, sel in (("自动", 50, 135, not on),
                                          ("开启", 150, 235, on),
                                          ("关闭", 250, 335, False)):
                    chips += (f"<node text=\"{txt}\" bounds=\"[{x1},{y_chip}][{x2},{y_chip + 68}]\" "
                              f"selected=\"{str(sel).lower()}\" focused=\"false\" clickable=\"true\"/>")
                return (f"<node text=\"{label}\" resource-id=\"com.wintersold1er.bilitv:id/player_lab_item_label\" "
                        f"bounds=\"[50,{y_label}][95,{y_label + 33}]\"/>"
                        f"<node resource-id=\"com.wintersold1er.bilitv:id/player_lab_item_chips\" "
                        f"bounds=\"[50,{y_chip}][1230,{y_chip + 68}]\">{chips}</node>")
            rows = (_row("倍速", 233, 286, speed_on) if include_speed else "")
            rows += _row("4K", 404, 455, False)
            return ("<hierarchy>"
                    "<node text=\"播放实验室\" resource-id=\"com.wintersold1er.bilitv:id/player_lab_title\" bounds=\"[50,53][213,101]\"/>"
                    "<node text=\"说明\" resource-id=\"com.wintersold1er.bilitv:id/player_lab_info\" bounds=\"[50,126][1130,180]\"/>"
                    + rows
                    + "<node text=\"恢复默认配置\" resource-id=\"com.wintersold1er.bilitv:id/reset_setting\" bounds=\"[50,553][223,620]\"/>"
                    "</hierarchy>")
        playerlab_entry22 = _playerlab_xml22(speed_on=False)
        playerlab_on22 = _playerlab_xml22(speed_on=True)
        playerlab_nospeed22 = _playerlab_xml22(speed_on=False, include_speed=False)
        playerlab_dialog22 = ("<hierarchy>"
                              "<node text=\"提示\" resource-id=\"android:id/alertTitle\" bounds=\"[284,267][995,311]\"/>"
                              "<node text=\"部分不支持或存在风险的功能…\" resource-id=\"android:id/message\" bounds=\"[248,323][1031,393]\"/>"
                              "<node text=\"重新设置\" resource-id=\"android:id/button2\" bounds=\"[797,401][917,473]\" clickable=\"true\"/>"
                              "<node text=\"确定\" resource-id=\"android:id/button1\" bounds=\"[917,401][1013,473]\" clickable=\"true\"/>"
                              "</hierarchy>")
        mine_grid22 = _mine_grid19("播放实验室")
        _dumps22_base = [nodlg19.encode(), home_mine19.encode(), mine_grid22.encode(),
                         playerlab_entry22.encode(), playerlab_entry22.encode(),
                         playerlab_on22.encode()]
        _tap22 = {1: PKG + "/.MineActivity", 2: PKG + "/.PlayerLabActivity",
                  3: PKG + "/.PlayerLabActivity", 4: PKG + "/.PlayerLabActivity",
                  5: PKG + "/.PlayerLabActivity", 6: PKG + "/.PlayerLabActivity"}
        _key22 = {(4, 1): PKG + "/.PlayerLabActivity", (4, 2): PKG + "/.MineActivity",
                  (4, 3): PKG + "/.MainActivity"}

        def _run22(dumps, tap_map, key_map):
            dev = FakeDev()
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            dev.uidump_responses = dumps
            dev.screencap_plan = [True] * 4
            dev.on_tap = lambda n: setattr(dev, "fg", tap_map.get(n, dev.fg)) if n in tap_map else None
            dev.on_key = lambda code, count: setattr(dev, "fg", key_map.get((code, count), dev.fg)) if (code, count) in key_map else None
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_22(rnd)
            return dev, rnd

        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run22(
                _dumps22_base + [playerlab_dialog22.encode(), playerlab_on22.encode(),
                                 playerlab_entry22.encode(), mine_grid22.encode()],
                _tap22, _key22)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step22: 全程 PASS（open/rows/复位/chip 切换/脏对话框/重新设置留页/reset/BACK 回 Mine）",
                   all(aids.get(k) == "PASS" for k in (
                       "playerlab_open", "playerlab_rows", "playerlab_reset_initial",
                       "playerlab_toggle", "playerlab_dirty_dialog", "playerlab_dismissed",
                       "playerlab_reset", "playerlab_reset_back", "activity", "no_new_crash"))
                   and rnd.steps[0]["verdict"] == "PASS", str(aids))
            expect("step22: 6 次 tap（气泡+播放实验室+2×恢复默认+倍速开启+重新设置），无 OK/CENTER",
                   len([e for e in dev.events if e[0] == "sh"
                        and str(e[1]).startswith("input tap")]) == 6
                   and not any(e[0] == "sh" and "keyevent 23" in str(e[1])
                               for e in dev.events), str(aids))
            _taps22 = [str(e[1]) for e in dev.events if e[0] == "sh"
                       and str(e[1]).startswith("input tap")]
            expect("step22: 倍速「开启」tap 打行子树 chip 中心 (192,320) 而非 4K 行 (192,489)",
                   "input tap 192 320" in _taps22 and "input tap 192 489" not in _taps22, str(_taps22))
            rnd.close()
        # step22 负例：入口 tap 未达 PlayerLabActivity → playerlab_open FAIL
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run22(
                [nodlg19.encode(), home_mine19.encode(), mine_grid22.encode(),
                 mine_grid22.encode()],
                {1: PKG + "/.MineActivity"}, {(4, 1): PKG + "/.MainActivity"})
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step22: 播放实验室 tap 未达 PlayerLabActivity → playerlab_open FAIL",
                   aids.get("playerlab_open") == "FAIL"
                   and rnd.steps[0]["verdict"] == "FAIL", str(sorted(aids)))
            rnd.close()
        # step22 负例：入口 dump 缺「倍速」行 → playerlab_rows FAIL（整步 FAIL）
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run22(
                [nodlg19.encode(), home_mine19.encode(), mine_grid22.encode(),
                 playerlab_nospeed22.encode(), playerlab_entry22.encode(),
                 playerlab_on22.encode(), playerlab_dialog22.encode(),
                 playerlab_on22.encode(), playerlab_entry22.encode(), mine_grid22.encode()],
                _tap22, _key22)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step22: 缺「倍速」行 → playerlab_rows FAIL",
                   aids.get("playerlab_rows") == "FAIL"
                   and rnd.steps[0]["verdict"] == "FAIL", str(aids))
            rnd.close()
        # step22 负例：tap「开启」后 BACK 未弹脏对话框 → playerlab_dirty_dialog FAIL
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run22(
                _dumps22_base + [playerlab_on22.encode()] * 14 + [playerlab_on22.encode()],
                _tap22, {(4, 1): PKG + "/.PlayerLabActivity", (4, 2): PKG + "/.MainActivity"})
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step22: BACK 未弹脏对话框 → playerlab_dirty_dialog FAIL 且 dismissed UNVERIFIED",
                   aids.get("playerlab_dirty_dialog") == "FAIL"
                   and aids.get("playerlab_dismissed") == "UNVERIFIED"
                   and aids.get("playerlab_toggle") == "PASS", str(aids))
            rnd.close()
        # step22 负例：tap「重新设置」后短轮询复 dump 对话框仍在场 → playerlab_dismissed FAIL
        # （短轮询 ≤3 次：dialog 轮询 1 次 + after-resetting 3 次 + cleanup 1 次 entry）
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run22(
                _dumps22_base + [playerlab_dialog22.encode()] * 4
                + [playerlab_entry22.encode()],
                _tap22, _key22)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step22: 重新设置后对话框仍在场 → playerlab_dismissed FAIL（非假 PASS）",
                   aids.get("playerlab_dirty_dialog") == "PASS"
                   and aids.get("playerlab_dismissed") == "FAIL"
                   and rnd.steps[0]["verdict"] == "FAIL", str(aids))
            rnd.close()
        # step22 负例：tap「开启」后复 dump「开启」selected=false（entry 态，tap 未命中）
        # → playerlab_toggle FAIL 且脏检查段成对 UNVERIFIED（非假 PASS）
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run22(
                [nodlg19.encode(), home_mine19.encode(), mine_grid22.encode(),
                 playerlab_entry22.encode(), playerlab_entry22.encode(),
                 playerlab_entry22.encode()]
                + [playerlab_entry22.encode()] * 8,
                _tap22, _key22)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step22: after-speed-on「开启」selected=false → playerlab_toggle FAIL 且下游 UNVERIFIED",
                   aids.get("playerlab_toggle") == "FAIL"
                   and aids.get("playerlab_dirty_dialog") == "UNVERIFIED"
                   and aids.get("playerlab_dismissed") == "UNVERIFIED"
                   and aids.get("playerlab_reset") == "UNVERIFIED"
                   and aids.get("playerlab_reset_back") == "UNVERIFIED"
                   and rnd.steps[0]["verdict"] == "FAIL", str(aids))
            rnd.close()
        # step22 负例：初始复位复 dump「自动」selected=false（on 态）→ playerlab_reset_initial FAIL
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run22(
                [nodlg19.encode(), home_mine19.encode(), mine_grid22.encode(),
                 playerlab_entry22.encode(), playerlab_on22.encode(),
                 playerlab_on22.encode(), playerlab_dialog22.encode(),
                 playerlab_on22.encode(), playerlab_entry22.encode(), mine_grid22.encode()],
                _tap22, _key22)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step22: 初始复位后「自动」selected=false → playerlab_reset_initial FAIL（非假 PASS）",
                   aids.get("playerlab_reset_initial") == "FAIL"
                   and aids.get("playerlab_toggle") == "PASS"
                   and rnd.steps[0]["verdict"] == "FAIL", str(aids))
            rnd.close()
        # step22 负例：reset 后 BACK 前台回 Mine 但复 dump 不可用 → playerlab_reset_back UNVERIFIED
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run22(
                _dumps22_base + [playerlab_dialog22.encode(), playerlab_on22.encode(),
                                 playerlab_entry22.encode(), None, None],
                _tap22, _key22)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step22: reset 后 BACK 回 Mine 但复 dump 不可用 → playerlab_reset_back UNVERIFIED（非假 PASS）",
                   aids.get("playerlab_reset") == "PASS"
                   and aids.get("playerlab_reset_back") == "UNVERIFIED", str(aids))
            rnd.close()
        # step22 负例：reset 后 BACK 未回 Mine（无对话框）→ playerlab_reset_back FAIL
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run22(
                _dumps22_base + [playerlab_dialog22.encode(), playerlab_on22.encode(),
                                 playerlab_entry22.encode(), playerlab_entry22.encode(),
                                 playerlab_entry22.encode()],
                _tap22, {(4, 1): PKG + "/.PlayerLabActivity", (4, 3): PKG + "/.MainActivity"})
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step22: reset 后 BACK 未回 Mine → playerlab_reset_back FAIL",
                   aids.get("playerlab_reset") == "PASS"
                   and aids.get("playerlab_reset_back") == "FAIL", str(aids))
            rnd.close()
        # step22 负例：reset 后 BACK 仍弹脏对话框 → playerlab_reset_back FAIL
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run22(
                _dumps22_base + [playerlab_dialog22.encode(), playerlab_on22.encode(),
                                 playerlab_entry22.encode(), playerlab_dialog22.encode(),
                                 playerlab_entry22.encode()],
                _tap22, {(4, 1): PKG + "/.PlayerLabActivity", (4, 3): PKG + "/.MainActivity"})
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step22: reset 后 BACK 仍弹脏对话框 → playerlab_reset_back FAIL",
                   aids.get("playerlab_reset_back") == "FAIL"
                   and rnd.steps[0]["verdict"] == "FAIL", str(aids))
            rnd.close()
        # step22 helper 判别：行子树 chip 定位/selected/脏对话框 rid 判据
        _root_entry22 = ET.fromstring(playerlab_entry22)
        _root_on22 = ET.fromstring(playerlab_on22)
        _root_dlg22 = ET.fromstring(playerlab_dialog22)
        expect("step22 helper: _playerlab_chip 行子树限定（倍速开启 [150,286] 非 4K 行 [150,455]）",
               _playerlab_chip(_root_entry22, "倍速", "开启")[0] == (150, 286, 235, 354)
               and _playerlab_chip(_root_entry22, "4K", "开启")[0] == (150, 455, 235, 523)
               and _playerlab_chip(_root_entry22, "倍速", "不存在") is None)
        expect("step22 helper: _chip_selected 切换前后判别",
               _chip_selected(_root_entry22, "倍速", "自动") is True
               and _chip_selected(_root_on22, "倍速", "开启") is True
               and _chip_selected(_root_on22, "倍速", "自动") is False
               and _chip_selected(_root_on22, "4K", "自动") is True)
        expect("step22 helper: _playerlab_dirty_dialog 命中且非对话框 dump 拒绝",
               _playerlab_dirty_dialog(_root_dlg22)[0] == "提示"
               and _playerlab_dirty_dialog(_root_dlg22)[1] == (917, 401, 1013, 473)
               and _playerlab_dirty_dialog(_root_dlg22)[2] == (797, 401, 917, 473)
               and _playerlab_dirty_dialog(_root_entry22) == (None, None, None))
        expect("step22 helper: _playerlab_rows_ok 齐备/缺倍速行/None",
               _playerlab_rows_ok(_root_entry22)[0] is True
               and _playerlab_rows_ok(ET.fromstring(playerlab_nospeed22))[1] == ["player_lab_item_label:倍速"]
               and _playerlab_rows_ok(None)[0] is False)

        # ---- step 23：WatchLaterActivity 直启 ----
        wl_list23 = ("<hierarchy>"
                     "<node text=\"稍后再看\" resource-id=\"com.wintersold1er.bilitv:id/watch_later_title\" bounds=\"[91,27][208,71]\"/>"
                     "<node resource-id=\"com.wintersold1er.bilitv:id/watch_later_grid\" bounds=\"[64,71][1216,648]\">"
                     "<node resource-id=\"com.wintersold1er.bilitv:id/card_root\" bounds=\"[64,71][300,300]\" clickable=\"true\">"
                     "<node text=\"某视频标题\" resource-id=\"com.wintersold1er.bilitv:id/tv_title\" bounds=\"[80,220][280,250]\"/></node></node>"
                     "</hierarchy>")
        wl_loading23 = ("<hierarchy>"
                        "<node text=\"稍后再看\" resource-id=\"com.wintersold1er.bilitv:id/watch_later_title\" bounds=\"[91,27][208,71]\"/>"
                        "<node resource-id=\"com.wintersold1er.bilitv:id/state_view\" bounds=\"[0,0][1280,720]\">"
                        "<node resource-id=\"com.wintersold1er.bilitv:id/state_progress\" bounds=\"[600,340][680,420]\"/></node>"
                        "</hierarchy>")
        wl_empty23 = ("<hierarchy>"
                      "<node text=\"稍后再看\" resource-id=\"com.wintersold1er.bilitv:id/watch_later_title\" bounds=\"[91,27][208,71]\"/>"
                      "<node resource-id=\"com.wintersold1er.bilitv:id/state_view\" bounds=\"[0,0][1280,720]\">"
                      "<node text=\"登录后查看你的稍后再看内容\" resource-id=\"com.wintersold1er.bilitv:id/state_text\" bounds=\"[530,317][749,343]\"/></node>"
                      "</hierarchy>")
        wl_error23 = ("<hierarchy>"
                      "<node text=\"稍后再看\" resource-id=\"com.wintersold1er.bilitv:id/watch_later_title\" bounds=\"[91,27][208,71]\"/>"
                      "<node resource-id=\"com.wintersold1er.bilitv:id/state_view\" bounds=\"[0,0][1280,720]\">"
                      "<node text=\"加载失败：boom\" resource-id=\"com.wintersold1er.bilitv:id/state_text\" bounds=\"[530,317][749,343]\"/>"
                      "<node text=\"重试\" resource-id=\"com.wintersold1er.bilitv:id/retry_button\" bounds=\"[600,360][680,400]\" clickable=\"true\"/></node>"
                      "</hierarchy>")

        def _run23(dumps, set_fg=True):
            dev = FakeDev()
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            dev.uidump_responses = dumps
            dev.screencap_plan = [True]
            if set_fg:
                dev.sh_map.append(("WatchLaterActivity",
                                   lambda cmd: (setattr(dev, "fg", PKG + "/.WatchLaterActivity"), "")[1]))
            dev.on_key = lambda code, count: setattr(dev, "fg", PKG + "/.MainActivity") if code == 4 else None
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_23(rnd)
            return dev, rnd

        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run23([nodlg19.encode(), wl_list23.encode()])
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step23: 直启列表态 → watchlater_open/state(kind=list)/back 全 PASS",
                   aids.get("watchlater_open") == "PASS"
                   and aids.get("watchlater_state") == "PASS"
                   and "kind=list" in next((a["detail"] for a in rnd.steps[0]["assertions"]
                                            if a["id"] == "watchlater_state"), "")
                   and aids.get("watchlater_back") == "PASS"
                   and rnd.steps[0]["verdict"] == "PASS", str(aids))
            expect("step23: 直启 am start -W 无 -S（页面级，不清数据）",
                   any(e[0] == "sh" and "am start -W -n" in str(e[1])
                       and "WatchLaterActivity" in str(e[1]) and " -S " not in str(e[1])
                       for e in dev.events))
            rnd.close()
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run23([nodlg19.encode(), wl_empty23.encode()])
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step23: 空态（not_login_watch_later）→ watchlater_state PASS kind=empty",
                   aids.get("watchlater_state") == "PASS"
                   and "kind=empty" in next((a["detail"] for a in rnd.steps[0]["assertions"]
                                             if a["id"] == "watchlater_state"), "")
                   and rnd.steps[0]["verdict"] == "PASS", str(aids))
            rnd.close()
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run23([nodlg19.encode(), wl_error23.encode()])
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step23: 错误+重试态 → watchlater_state PASS kind=error",
                   aids.get("watchlater_state") == "PASS"
                   and "kind=error" in next((a["detail"] for a in rnd.steps[0]["assertions"]
                                             if a["id"] == "watchlater_state"), "")
                   and rnd.steps[0]["verdict"] == "PASS", str(aids))
            rnd.close()
        # step23 负例：状态轮询耗尽仍 loading → watchlater_state UNVERIFIED（不假 PASS）
        with tempfile.TemporaryDirectory() as td:
            _saved_wl = globals()["WATCHLATER_WAIT_S"], globals()["WATCHLATER_POLL_S"]
            globals()["WATCHLATER_WAIT_S"], globals()["WATCHLATER_POLL_S"] = 1.0, 0.2
            try:
                dev, rnd = _run23([nodlg19.encode(), wl_loading23.encode()]
                                  + [wl_loading23.encode()] * 10)
            finally:
                globals()["WATCHLATER_WAIT_S"], globals()["WATCHLATER_POLL_S"] = _saved_wl
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step23: 轮询耗尽仍 loading → watchlater_state UNVERIFIED 且 open/back PASS",
                   aids.get("watchlater_open") == "PASS"
                   and aids.get("watchlater_state") == "UNVERIFIED"
                   and aids.get("watchlater_back") == "PASS"
                   and rnd.steps[0]["verdict"] == "UNVERIFIED", str(aids))
            rnd.close()
        # step23：标题首 dump 缺失（渲染前）→ 有界轮询第二 dump 命中 PASS
        with tempfile.TemporaryDirectory() as td:
            _saved_tt = globals()["STEP23_TITLE_WAIT_S"], globals()["STEP23_TITLE_POLL_S"]
            globals()["STEP23_TITLE_WAIT_S"], globals()["STEP23_TITLE_POLL_S"] = 1.0, 0.2
            try:
                wl_notitle23 = ("<hierarchy>"
                                "<node resource-id=\"com.wintersold1er.bilitv:id/state_view\" bounds=\"[0,0][1280,720]\">"
                                "<node resource-id=\"com.wintersold1er.bilitv:id/state_progress\" bounds=\"[600,340][680,420]\"/></node>"
                                "</hierarchy>")
                dev, rnd = _run23([nodlg19.encode(), wl_notitle23.encode(), wl_list23.encode()])
            finally:
                globals()["STEP23_TITLE_WAIT_S"], globals()["STEP23_TITLE_POLL_S"] = _saved_tt
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step23: 标题首 dump 缺失 → 轮询命中 PASS（不单次假 FAIL）",
                   aids.get("watchlater_open") == "PASS"
                   and aids.get("watchlater_state") == "PASS"
                   and rnd.steps[0]["verdict"] == "PASS", str(aids))
            rnd.close()
        # step23 负例：直启未达 WatchLaterActivity → watchlater_open FAIL
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run23([nodlg19.encode()], set_fg=False)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step23: 直启未达 → watchlater_open FAIL、state/back UNVERIFIED",
                   aids.get("watchlater_open") == "FAIL"
                   and aids.get("watchlater_state") == "UNVERIFIED"
                   and aids.get("watchlater_back") == "UNVERIFIED"
                   and rnd.steps[0]["verdict"] == "FAIL", str(aids))
            rnd.close()
        expect("step23 helper: _watchlater_state list/empty/error/loading/unknown 判别",
               _watchlater_state(ET.fromstring(wl_list23))[0] == "list"
               and _watchlater_state(ET.fromstring(wl_empty23))[0] == "empty"
               and _watchlater_state(ET.fromstring(wl_error23))[0] == "error"
               and _watchlater_state(ET.fromstring(wl_loading23))[0] == "loading"
               and _watchlater_state(None)[0] == "unknown")

        # ---- step 24：HelpFeedback type1/type3 ----
        def _help_tabs24(tabs):
            parts = ["<hierarchy><node text=\"帮助与反馈\" resource-id=\"com.wintersold1er.bilitv:id/help_title\" bounds=\"[100,55][350,104]\"/>"]
            for i, lab in enumerate(tabs):
                x1 = 100 + i * 200
                parts.append(f"<node text=\"{lab}\" resource-id=\"com.wintersold1er.bilitv:id/help_tab_title\" bounds=\"[{x1},145][{x1 + 145},188]\"/>")
            return "".join(parts) + "</hierarchy>"
        _tabs_all24 = _help_tabs24(("快捷反馈", "会员问题", "联系客服"))
        _tabs_missing24 = _help_tabs24(("会员问题", "播放问题"))

        def _type1_xml24(doc_text, zero_width=False):
            cats = (("播放卡顿", 100, 311, 478, 385), ("音画不同步", 500, 311, 879, 385),
                    ("黑屏 花屏", 901, 311, 1280, 385), ("频繁加载失败", 100, 408, 478, 481),
                    ("闪退、设备响应慢", 500, 408, 879, 481), ("无法播放", 901, 408, 1280, 481))
            parts = [_tabs_all24[:-len("</hierarchy>")],
                     "<node text=\"快捷反馈\" resource-id=\"com.wintersold1er.bilitv:id/help_feedback_title\" bounds=\"[100,225][230,274]\"/>",
                     "<node resource-id=\"com.wintersold1er.bilitv:id/help_feedback_grid\" bounds=\"[100,311][1280,481]\">"]
            for lab, x1, y1, x2, y2 in cats:
                if zero_width and lab == "音画不同步":
                    x2 = x1  # 零宽回退（parse_bounds → None）
                parts.append(f"<node text=\"{lab}\" bounds=\"[{x1},{y1}][{x2},{y2}]\" clickable=\"true\" focused=\"false\"/>")
            parts.append("</node>")
            parts.append(f"<node text=\"{doc_text}\" resource-id=\"com.wintersold1er.bilitv:id/help_feedback_doc\" bounds=\"[100,500][1280,600]\"/>")
            parts.append("</hierarchy>")
            return "".join(parts)
        _type1_a24 = _type1_xml24("DOC-播放卡顿：请切换播放器试试")
        _type1_b24 = _type1_xml24("DOC-音画不同步：快进快退再回到当前位置")
        _type1_zero24 = _type1_xml24("DOC-播放卡顿：请切换播放器试试", zero_width=True)
        _type1_placeholder24 = _type1_xml24(HELP_DOC_EMPTY_TEXT)
        _type1_empty24 = _type1_xml24("")
        # type3 真实布局（round-024 15/16 dumps）：首屏 QR [100,319][400,619]、
        # qr_text 仅露 4px [100,641][235,645]、device_info 在折叠线下无节点；
        # swipe 上滚后 QR/qr_text/device_info 全部屏内可见。
        _kefu_first24 = ("<hierarchy><node text=\"联系客服\" resource-id=\"com.wintersold1er.bilitv:id/help_kefu_title\" bounds=\"[100,225][230,274]\"/>"
                         "<node resource-id=\"com.wintersold1er.bilitv:id/help_kefu_qr\" bounds=\"[100,319][400,619]\"/>"
                         "<node text=\"扫码反馈问题\" resource-id=\"com.wintersold1er.bilitv:id/help_kefu_qr_text\" bounds=\"[100,641][235,645]\"/>"
                         "</hierarchy>")
        _kefu_ok24 = ("<hierarchy><node text=\"联系客服\" resource-id=\"com.wintersold1er.bilitv:id/help_kefu_title\" bounds=\"[100,80][230,129]\"/>"
                      "<node resource-id=\"com.wintersold1er.bilitv:id/help_kefu_qr\" bounds=\"[100,225][400,360]\"/>"
                      "<node text=\"扫码反馈问题\" resource-id=\"com.wintersold1er.bilitv:id/help_kefu_qr_text\" bounds=\"[100,383][235,416]\"/>"
                      "<node text=\"设备型号：redroid14_x86_64&#10;设备ID：XX14EA3F688B144514BFC785C820285922&#10;MID：-&#10;当前版本：0.10.0-beta\" resource-id=\"com.wintersold1er.bilitv:id/help_kefu_device_info\" bounds=\"[100,454][626,584]\"/>"
                      "</hierarchy>")
        _kefu_bad24 = _kefu_ok24.replace("设备型号：redroid14_x86_64&#10;设备ID：XX14EA3F688B144514BFC785C820285922&#10;MID：-&#10;当前版本：0.10.0-beta",
                                          "设备型号：redroid14_x86_64")
        mine_grid24 = _mine_grid19("帮助与反馈")

        def _run24(dumps):
            dev = FakeDev()
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            dev.uidump_responses = dumps
            dev.screencap_plan = [True] * 6
            dev.on_tap = lambda n: setattr(dev, "fg", PKG + "/.MineActivity") if n == 1 else (
                setattr(dev, "fg", PKG + "/.HelpFeedbackActivity") if n >= 2 else None)
            dev.on_key = lambda code, count: setattr(
                dev, "fg", PKG + "/.MineActivity" if count == 1 else PKG + "/.MainActivity") if code == 4 else None
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_24(rnd)
            return dev, rnd

        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run24([nodlg19.encode(), home_mine19.encode(), mine_grid24.encode(),
                               _tabs_all24.encode(), _type1_a24.encode(), _type1_b24.encode(),
                               _tabs_all24.encode(), _kefu_first24.encode(), _kefu_ok24.encode()])
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step24: type1 6 分类宽>0 + doc 切换 + type3 首屏滚动后锚点 全 PASS",
                   all(aids.get(k) == "PASS" for k in ("helpfeedback_open", "helpfeedback_tabs",
                                                       "helpfeedback_type1", "helpfeedback_type1_switch",
                                                       "helpfeedback_type3", "no_new_crash"))
                   and rnd.steps[0]["verdict"] == "PASS", str(aids))
            expect("step24: 5 次 tap（气泡+帮助+快捷反馈+音画不同步+联系客服）+ ≥1 次 type3 swipe，无 OK/CENTER",
                   len([e for e in dev.events if e[0] == "sh"
                        and str(e[1]).startswith("input tap")]) == 5
                   and len([e for e in dev.events if e[0] == "sh"
                            and str(e[1]).startswith("input swipe")]) >= 1
                   and not any(e[0] == "sh" and "keyevent 23" in str(e[1])
                               for e in dev.events))
            rnd.close()
        # step24 负例：tab 文案缺失 → type1/type3 UNVERIFIED（服务端驱动，不假 FAIL）
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run24([nodlg19.encode(), home_mine19.encode(), mine_grid24.encode(),
                               _tabs_missing24.encode(), _tabs_missing24.encode()])
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step24: 快捷反馈/联系客服 tab 缺失 → type1/type3 UNVERIFIED 且仅气泡+帮助 2 tap",
                   aids.get("helpfeedback_tabs") == "PASS"
                   and aids.get("helpfeedback_type1") == "UNVERIFIED"
                   and aids.get("helpfeedback_type3") == "UNVERIFIED"
                   and rnd.steps[0]["verdict"] == "UNVERIFIED"
                   and len([e for e in dev.events if e[0] == "sh"
                            and str(e[1]).startswith("input tap")]) == 2, str(aids))
            rnd.close()
        # step24 负例：分类零宽 → helpfeedback_type1 FAIL、switch UNVERIFIED
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run24([nodlg19.encode(), home_mine19.encode(), mine_grid24.encode(),
                               _tabs_all24.encode(), _type1_zero24.encode(),
                               _tabs_all24.encode(), _kefu_ok24.encode()])
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step24: 音画不同步分类零宽 → helpfeedback_type1 FAIL、switch UNVERIFIED",
                   aids.get("helpfeedback_type1") == "FAIL"
                   and aids.get("helpfeedback_type1_switch") == "UNVERIFIED"
                   and aids.get("helpfeedback_type3") == "PASS"
                   and rnd.steps[0]["verdict"] == "FAIL", str(aids))
            rnd.close()
        # step24 负例：切分类后 doc 未变化 → helpfeedback_type1_switch FAIL
        # （轮询超时后重试 tap 一次仍未变；提供足够 _type1_a 供两次轮询消费）
        with tempfile.TemporaryDirectory() as td:
            _saved_hd = globals()["HELP_DOC_WAIT_S"], globals()["HELP_DOC_POLL_S"]
            globals()["HELP_DOC_WAIT_S"], globals()["HELP_DOC_POLL_S"] = 0.6, 0.2
            try:
                dev, rnd = _run24([nodlg19.encode(), home_mine19.encode(), mine_grid24.encode(),
                                   _tabs_all24.encode()]
                                  + [_type1_a24.encode()] * 10
                                  + [_tabs_all24.encode(), _kefu_ok24.encode()])
            finally:
                globals()["HELP_DOC_WAIT_S"], globals()["HELP_DOC_POLL_S"] = _saved_hd
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step24: 切「音画不同步」后 doc 相同（重试 tap 后仍同）→ helpfeedback_type1_switch FAIL",
                   aids.get("helpfeedback_type1") == "PASS"
                   and aids.get("helpfeedback_type1_switch") == "FAIL"
                   and aids.get("helpfeedback_type3") == "PASS"
                   and rnd.steps[0]["verdict"] == "FAIL", str(aids))
            rnd.close()
        # step24：type1 首 dump 占位（异步未到）→ 轮询至真实 doc PASS
        with tempfile.TemporaryDirectory() as td:
            _saved_hd = globals()["HELP_DOC_WAIT_S"], globals()["HELP_DOC_POLL_S"]
            globals()["HELP_DOC_WAIT_S"], globals()["HELP_DOC_POLL_S"] = 2.0, 0.2
            try:
                dev, rnd = _run24([nodlg19.encode(), home_mine19.encode(), mine_grid24.encode(),
                                   _tabs_all24.encode(), _type1_placeholder24.encode(),
                                   _type1_a24.encode(), _type1_b24.encode(),
                                   _tabs_all24.encode(), _kefu_first24.encode(), _kefu_ok24.encode()])
            finally:
                globals()["HELP_DOC_WAIT_S"], globals()["HELP_DOC_POLL_S"] = _saved_hd
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step24: type1 doc 首 dump 占位 → 轮询至真实 doc PASS、switch/type3 PASS",
                   aids.get("helpfeedback_type1") == "PASS"
                   and aids.get("helpfeedback_type1_switch") == "PASS"
                   and aids.get("helpfeedback_type3") == "PASS"
                   and rnd.steps[0]["verdict"] == "PASS", str(aids))
            rnd.close()
        # step24 负例：doc 轮询超时仍占位 → type1/switch UNVERIFIED（不假 PASS）
        with tempfile.TemporaryDirectory() as td:
            _saved_hd = globals()["HELP_DOC_WAIT_S"], globals()["HELP_DOC_POLL_S"]
            globals()["HELP_DOC_WAIT_S"], globals()["HELP_DOC_POLL_S"] = 0.6, 0.2
            try:
                dev, rnd = _run24([nodlg19.encode(), home_mine19.encode(), mine_grid24.encode(),
                                   _tabs_all24.encode()]
                                  + [_type1_placeholder24.encode()] * 6
                                  + [_tabs_all24.encode(), _kefu_ok24.encode()])
            finally:
                globals()["HELP_DOC_WAIT_S"], globals()["HELP_DOC_POLL_S"] = _saved_hd
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step24: doc 轮询超时仍占位 → type1/switch UNVERIFIED、type3 PASS",
                   aids.get("helpfeedback_type1") == "UNVERIFIED"
                   and aids.get("helpfeedback_type1_switch") == "UNVERIFIED"
                   and aids.get("helpfeedback_type3") == "PASS"
                   and rnd.steps[0]["verdict"] == "UNVERIFIED", str(aids))
            rnd.close()
        # step24 负例：type3 首屏无设备信息且滚动耗尽仍首屏 → FAIL（swipe 次数受限）
        with tempfile.TemporaryDirectory() as td:
            _saved_ks = globals()["KEFU_SCROLL_MAX"]
            globals()["KEFU_SCROLL_MAX"] = 2
            try:
                dev, rnd = _run24([nodlg19.encode(), home_mine19.encode(), mine_grid24.encode(),
                                   _tabs_all24.encode(), _type1_a24.encode(), _type1_b24.encode(),
                                   _tabs_all24.encode()]
                                  + [_kefu_first24.encode()] * 3)
            finally:
                globals()["KEFU_SCROLL_MAX"] = _saved_ks
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step24: type3 滚动耗尽仍首屏（无设备信息/4px 残片）→ FAIL 且 swipe×2",
                   aids.get("helpfeedback_type3") == "FAIL"
                   and rnd.steps[0]["verdict"] == "FAIL"
                   and len([e for e in dev.events if e[0] == "sh"
                            and str(e[1]).startswith("input swipe")]) == 2, str(aids))
            rnd.close()
        # step24 负例：type3 设备信息缺 MID/当前版本等 → helpfeedback_type3 FAIL
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run24([nodlg19.encode(), home_mine19.encode(), mine_grid24.encode(),
                               _tabs_all24.encode(), _type1_a24.encode(), _type1_b24.encode(),
                               _tabs_all24.encode(), _kefu_bad24.encode()])
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step24: type3 设备信息缺锚点 → helpfeedback_type3 FAIL",
                   aids.get("helpfeedback_type3") == "FAIL"
                   and rnd.steps[0]["verdict"] == "FAIL", str(aids))
            rnd.close()
        expect("step24 helper: _feedback_category_hits 6 分类齐备/零宽→None、doc 读取",
               len(_feedback_category_hits(ET.fromstring(_type1_a24), 1280, 720)) == 6
               and all(b is not None for b in _feedback_category_hits(ET.fromstring(_type1_a24), 1280, 720).values())
               and _feedback_category_hits(ET.fromstring(_type1_zero24), 1280, 720)["音画不同步"] is None
               and _feedback_doc_text(ET.fromstring(_type1_a24)) == "DOC-播放卡顿：请切换播放器试试"
               and _feedback_doc_text(ET.fromstring(_tabs_all24)) is None)
        expect("step24 helper: _kefu_missing 滚动后屏内齐备/首屏 4px+无设备信息/缺锚点/None",
               _kefu_missing(ET.fromstring(_kefu_ok24), 1280, 720) == []
               and "help_kefu_device_info" in _kefu_missing(ET.fromstring(_kefu_first24), 1280, 720)
               and "help_kefu_qr_text:扫码反馈问题" in _kefu_missing(ET.fromstring(_kefu_first24), 1280, 720)
               and len(_kefu_missing(ET.fromstring(_kefu_bad24), 1280, 720)) >= 3
               and len(_kefu_missing(None)) == 7)
        expect("step24 helper: _is_placeholder_doc 占位/空/None 判别、真实 doc 不占位",
               _is_placeholder_doc(HELP_DOC_EMPTY_TEXT)
               and _is_placeholder_doc("")
               and _is_placeholder_doc(None)
               and not _is_placeholder_doc("DOC-播放卡顿：请切换播放器试试")
               and _feedback_doc_text(ET.fromstring(_type1_placeholder24)) == HELP_DOC_EMPTY_TEXT
               and _feedback_doc_text(ET.fromstring(_type1_empty24)) == "")
        expect("step24 helper: _find_text_on_screen rid 门控（tab 认 help_tab_title）",
               _find_text_on_screen(ET.fromstring(_tabs_all24), "快捷反馈", 1280, 720,
                                     rid_tail="help_tab_title") is not None
               and _find_text_on_screen(ET.fromstring(_type1_a24), "快捷反馈", 1280, 720,
                                        rid_tail="help_tab_title") is not None
               and _find_text_on_screen(ET.fromstring(_tabs_all24), "播放卡顿", 1280, 720,
                                        rid_tail="help_tab_title") is None)

        # ---- step 25：Mine Cookie 登录态数据 ----
        _mine_top25 = ("<hierarchy>"
                       "<node resource-id=\"com.wintersold1er.bilitv:id/info_bar\" bounds=\"[128,29][771,323]\"/>"
                       "<node text=\"lsCoco\" resource-id=\"com.wintersold1er.bilitv:id/name\" bounds=\"[269,48][366,91]\"/>"
                       "<node text=\"Lv.6\" resource-id=\"com.wintersold1er.bilitv:id/tv_level\" bounds=\"[269,101][315,137]\"/>"
                       "<node text=\"UID 9261535\" resource-id=\"com.wintersold1er.bilitv:id/tv_uid\" bounds=\"[445,74][595,110]\"/>"
                       "<node text=\"账号管理\" resource-id=\"com.wintersold1er.bilitv:id/switch_account\" bounds=\"[152,174][361,228]\" clickable=\"true\"/>"
                       "<node resource-id=\"com.wintersold1er.bilitv:id/vip_bar\" bounds=\"[800,29][1152,323]\"/>"
                       "<node text=\"开通会员立享丰富权益\" resource-id=\"com.wintersold1er.bilitv:id/tv_vip_deadline\" bounds=\"[839,128][1132,172]\"/>"
                       "<node text=\"立即开通\" resource-id=\"com.wintersold1er.bilitv:id/vip_buy_btn\" bounds=\"[839,201][1048,255]\" clickable=\"true\"/>"
                       "<node text=\"权益中心\" resource-id=\"com.wintersold1er.bilitv:id/privilege_button\" bounds=\"[1078,201][1152,255]\" clickable=\"true\"/>"
                       "<node resource-id=\"com.wintersold1er.bilitv:id/container_watch_later\" bounds=\"[152,366][471,551]\" clickable=\"true\">"
                       "<node text=\"稍后再看\" resource-id=\"com.wintersold1er.bilitv:id/watch_later_title\" bounds=\"[191,417][317,465]\"/></node>"
                       "</hierarchy>")
        _mine_baduid25 = _mine_top25.replace('text="UID 9261535"', 'text="UID"')
        _mine_novip25 = _mine_top25.replace(
            "<node resource-id=\"com.wintersold1er.bilitv:id/vip_bar\" bounds=\"[800,29][1152,323]\"/>", "")
        # INVISIBLE 夹具：vip_bar 仍在场且 bounds 恒屏内，但 vip_buy_btn
        # 文案为空（初态 invisible / combine 未达 applyVipBar）→ 仅 bounds
        # 判据会假 PASS，须 ready False / mine_cookie_vip FAIL。
        _mine_invisible25 = _mine_top25.replace('text="立即开通" ', '')
        _mine_bottom25 = ("<hierarchy>"
                          "<node text=\"版本升级\" resource-id=\"com.wintersold1er.bilitv:id/setting_title\" bounds=\"[673,541][776,579]\"/>"
                          "<node text=\"已是最新版本\" resource-id=\"com.wintersold1er.bilitv:id/tv_prompt\" bounds=\"[660,586][789,619]\"/>"
                          "</hierarchy>")
        # round-032 fav-recheck-mine.xml 真实结构：收藏容器 [128,366][448,551]
        # + favorite_title_v2「我的收藏」[168,417][294,465]；稍后再看容器
        # 右移 [471,366][791,551]。
        _fav_node25 = ("<node resource-id=\"com.wintersold1er.bilitv:id/container_favorite_v2\" "
                       "bounds=\"[128,366][448,551]\" clickable=\"true\">"
                       "<node text=\"我的收藏\" resource-id=\"com.wintersold1er.bilitv:id/favorite_title_v2\" "
                       "bounds=\"[168,417][294,465]\"/></node>")
        _mine_both25 = _mine_top25.replace(
            "<node resource-id=\"com.wintersold1er.bilitv:id/container_watch_later\" bounds=\"[152,366][471,551]\"",
            _fav_node25 + "<node resource-id=\"com.wintersold1er.bilitv:id/container_watch_later\" bounds=\"[471,366][791,551]\"")
        # 收藏容器在场但 bounds 屏外（x2>1280）→ invalid/FAIL，不 tap。
        _mine_fav_off25 = _mine_both25.replace("[128,366][448,551]", "[1200,366][1520,551]")
        # round-032 fav-recheck-fav.xml 真实锚点：tv_page_title「历史/收藏」
        # + tv_tab_name「我的收藏」selected + tv_folder_title「默认收藏夹」。
        _fav_page25 = ("<hierarchy>"
                       "<node text=\"历史/收藏\" resource-id=\"com.wintersold1er.bilitv:id/tv_page_title\" bounds=\"[76,55][219,104]\"/>"
                       "<node text=\"历史记录\" resource-id=\"com.wintersold1er.bilitv:id/tv_tab_name\" bounds=\"[121,119][216,173]\"/>"
                       "<node text=\"我的收藏\" resource-id=\"com.wintersold1er.bilitv:id/tv_tab_name\" bounds=\"[121,185][216,239]\" selected=\"true\"/>"
                       "<node text=\"默认收藏夹\" resource-id=\"com.wintersold1er.bilitv:id/tv_folder_title\" bounds=\"[530,134][1164,165]\"/>"
                       "<node text=\"72 个内容\" resource-id=\"com.wintersold1er.bilitv:id/tv_folder_count\" bounds=\"[1179,135][1260,164]\"/>"
                       "</hierarchy>")
        # FavActivity 标题/tab 在场但无 tv_folder_title（列表未渲染）→ page FAIL。
        _fav_page_noanchor25 = ("<hierarchy>"
                                "<node text=\"历史/收藏\" resource-id=\"com.wintersold1er.bilitv:id/tv_page_title\" bounds=\"[76,55][219,104]\"/>"
                                "<node text=\"我的收藏\" resource-id=\"com.wintersold1er.bilitv:id/tv_tab_name\" bounds=\"[121,185][216,239]\" selected=\"true\"/>"
                                "</hierarchy>")
        # 错误/空态：标题在场 + histfav_state_text VISIBLE（showState），无
        # tv_folder_title → 轮询耗尽应 UNVERIFIED（非 FAIL）。
        _fav_page_err25 = ("<hierarchy>"
                           "<node text=\"历史/收藏\" resource-id=\"com.wintersold1er.bilitv:id/tv_page_title\" bounds=\"[76,55][219,104]\"/>"
                           "<node text=\"我的收藏\" resource-id=\"com.wintersold1er.bilitv:id/tv_tab_name\" bounds=\"[121,185][216,239]\" selected=\"true\"/>"
                           "<node text=\"网络开小差了，请稍后重试\" resource-id=\"com.wintersold1er.bilitv:id/histfav_state_text\" bounds=\"[440,330][840,390]\"/>"
                           "</hierarchy>")

        def _run25(dumps, watchlater_tap=True, back_stuck=False, fav_tap=True,
                   fav_back_stuck=False):
            dev = FakeDev()
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            dev.uidump_responses = dumps
            dev.screencap_plan = [True] * 5
            # 按 tap 坐标路由（气泡 (334,44) / 收藏 (288,458) / 稍后再看
            # (311|631,458)）：坐标取自 FakeDev 已记录的本次 input tap 事件。
            def _on_tap(n):
                m = re.search(r"input tap (\d+) (\d+)", str(dev.events[-1][1]) if dev.events else "")
                if not m:
                    return
                x, y = int(m.group(1)), int(m.group(2))
                if y < 100:
                    dev.fg = PKG + "/.MineActivity"
                elif y > 300 and x < 300:
                    if fav_tap:
                        dev.fg = PKG + "/.FavActivity"
                elif y > 300:
                    if watchlater_tap:
                        dev.fg = PKG + "/.WatchLaterActivity"
            dev.on_tap = _on_tap
            _stuck = {"fav": 0, "wl": 0}
            def _on_key(code, count):
                if code != 4:
                    return
                if dev.fg.endswith("/.FavActivity"):
                    if fav_back_stuck:
                        _stuck["fav"] += 1
                        if _stuck["fav"] >= 2:
                            dev.fg = PKG + "/.MainActivity"
                    else:
                        dev.fg = PKG + "/.MineActivity"
                elif dev.fg.endswith("/.WatchLaterActivity"):
                    if back_stuck:
                        _stuck["wl"] += 1
                        if _stuck["wl"] >= 2:
                            dev.fg = PKG + "/.MainActivity"
                    else:
                        dev.fg = PKG + "/.MineActivity"
                elif dev.fg.endswith("/.MineActivity"):
                    dev.fg = PKG + "/.MainActivity"
            dev.on_key = _on_key
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            # FAV_PAGE_WAIT=0.2/POLL=0.2 → 失败路径恰 2 次 dump、命中即停；
            # 证明轮询而非固定 sleep 单次 dump。
            _saved_fav = (globals()["MINE_FAVORITE_WAIT_S"], globals()["MINE_COOKIE_POLL_S"],
                          globals()["FAV_PAGE_WAIT_S"], globals()["FAV_PAGE_POLL_S"])
            globals()["MINE_FAVORITE_WAIT_S"], globals()["MINE_COOKIE_POLL_S"] = 0.4, 0.2
            globals()["FAV_PAGE_WAIT_S"], globals()["FAV_PAGE_POLL_S"] = 0.2, 0.2
            try:
                step_25(rnd)
            finally:
                (globals()["MINE_FAVORITE_WAIT_S"], globals()["MINE_COOKIE_POLL_S"],
                 globals()["FAV_PAGE_WAIT_S"], globals()["FAV_PAGE_POLL_S"]) = _saved_fav
            return dev, rnd

        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run25([nodlg19.encode(), home_mine19.encode(), _mine_both25.encode(),
                                _fav_page25.encode(), _mine_both25.encode(),
                                wl_list23.encode(), _mine_bottom25.encode()])
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step25: Cookie 数据全 PASS（info/vip/收藏容器+导航+页锚点+回Mine/稍后再看容器/导航/state kind=list/回 Mine/升级副文案）",
                    all(aids.get(k) == "PASS" for k in ("mine_cookie_info", "mine_cookie_vip",
                                                        "mine_cookie_favorite_container",
                                                        "mine_cookie_favorite_nav",
                                                        "mine_cookie_favorite_page",
                                                        "mine_cookie_favorite_back",
                                                        "mine_cookie_watchlater_container",
                                                        "mine_cookie_watchlater_nav",
                                                        "mine_cookie_watchlater_state",
                                                        "mine_cookie_watchlater_back",
                                                        "mine_cookie_upgrade_prompt"))
                    and "kind=list" in next((a["detail"] for a in rnd.steps[0]["assertions"]
                                             if a["id"] == "mine_cookie_watchlater_state"), "")
                    and rnd.steps[0]["verdict"] == "PASS", str(aids))
            expect("step25: 仅 3 次 tap（气泡+收藏容器+稍后再看容器），无 OK/CENTER",
                    len([e for e in dev.events if e[0] == "sh"
                         and str(e[1]).startswith("input tap")]) == 3
                    and not any(e[0] == "sh" and "keyevent 23" in str(e[1])
                                for e in dev.events))
            rnd.close()
        # step25 负例：tv_uid 裸「UID」无数字 → mine_cookie_info FAIL，其余 PASS
        with tempfile.TemporaryDirectory() as td:
            _saved25 = globals()["MINE_COOKIE_WAIT_S"], globals()["MINE_COOKIE_POLL_S"]
            globals()["MINE_COOKIE_WAIT_S"], globals()["MINE_COOKIE_POLL_S"] = 1.0, 0.2
            try:
                dev, rnd = _run25([nodlg19.encode(), home_mine19.encode()]
                                  + [_mine_baduid25.encode()] * 12
                                  + [wl_list23.encode(), _mine_bottom25.encode()])
            finally:
                globals()["MINE_COOKIE_WAIT_S"], globals()["MINE_COOKIE_POLL_S"] = _saved25
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step25: tv_uid 裸「UID」无数字 → mine_cookie_info FAIL、vip/容器/导航/state/back PASS",
                    aids.get("mine_cookie_info") == "FAIL"
                    and aids.get("mine_cookie_vip") == "PASS"
                    and aids.get("mine_cookie_favorite_container") == "UNVERIFIED"
                    and aids.get("mine_cookie_favorite_nav") == "UNVERIFIED"
                    and aids.get("mine_cookie_watchlater_container") == "PASS"
                    and aids.get("mine_cookie_watchlater_nav") == "PASS"
                    and aids.get("mine_cookie_watchlater_state") == "PASS"
                    and aids.get("mine_cookie_watchlater_back") == "PASS"
                    and rnd.steps[0]["verdict"] == "FAIL", str(aids))
            rnd.close()
        # step25 负例：vip_bar 缺席 → mine_cookie_vip FAIL
        with tempfile.TemporaryDirectory() as td:
            _saved25 = globals()["MINE_COOKIE_WAIT_S"], globals()["MINE_COOKIE_POLL_S"]
            globals()["MINE_COOKIE_WAIT_S"], globals()["MINE_COOKIE_POLL_S"] = 1.0, 0.2
            try:
                dev, rnd = _run25([nodlg19.encode(), home_mine19.encode()]
                                  + [_mine_novip25.encode()] * 12
                                  + [wl_list23.encode(), _mine_bottom25.encode()])
            finally:
                globals()["MINE_COOKIE_WAIT_S"], globals()["MINE_COOKIE_POLL_S"] = _saved25
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step25: vip_bar 缺席 → mine_cookie_vip FAIL、info/容器 PASS",
                    aids.get("mine_cookie_vip") == "FAIL"
                    and aids.get("mine_cookie_info") == "PASS"
                    and aids.get("mine_cookie_favorite_container") == "UNVERIFIED"
                    and aids.get("mine_cookie_watchlater_container") == "PASS"
                    and rnd.steps[0]["verdict"] == "FAIL", str(aids))
            rnd.close()
        # step25 负例（INVISIBLE 假 PASS 防护）：vip_bar 在场屏内但
        # vip_buy_btn 文案为空 → ready 不就绪（轮询耗尽）、mine_cookie_vip FAIL
        with tempfile.TemporaryDirectory() as td:
            _saved25 = globals()["MINE_COOKIE_WAIT_S"], globals()["MINE_COOKIE_POLL_S"]
            globals()["MINE_COOKIE_WAIT_S"], globals()["MINE_COOKIE_POLL_S"] = 1.0, 0.2
            try:
                dev, rnd = _run25([nodlg19.encode(), home_mine19.encode()]
                                  + [_mine_invisible25.encode()] * 12
                                  + [wl_list23.encode(), _mine_bottom25.encode()])
            finally:
                globals()["MINE_COOKIE_WAIT_S"], globals()["MINE_COOKIE_POLL_S"] = _saved25
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step25: vip_bar 屏内但 vip_buy_btn 空（INVISIBLE）→ mine_cookie_vip FAIL、info/容器 PASS",
                    aids.get("mine_cookie_vip") == "FAIL"
                    and aids.get("mine_cookie_info") == "PASS"
                    and aids.get("mine_cookie_favorite_container") == "UNVERIFIED"
                    and aids.get("mine_cookie_watchlater_container") == "PASS"
                    and rnd.steps[0]["verdict"] == "FAIL", str(aids))
            rnd.close()
        # step25：升级 tv_prompt 首 dump 缺席，循环下滚复 dump 命中 → PASS
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run25([nodlg19.encode(), home_mine19.encode(), _mine_both25.encode(),
                                _fav_page25.encode(), _mine_both25.encode(),
                                wl_list23.encode(), _mine_top25.encode(),
                                _mine_bottom25.encode()])
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step25: tv_prompt 首 dump 缺席、下滚复 dump 命中 → mine_cookie_upgrade_prompt PASS",
                    aids.get("mine_cookie_upgrade_prompt") == "PASS"
                    and aids.get("mine_cookie_vip") == "PASS"
                    and aids.get("mine_cookie_favorite_page") == "PASS"
                    and rnd.steps[0]["verdict"] == "PASS", str(aids))
            rnd.close()
        # step25 负例：容器 tap 未达 WatchLaterActivity → nav FAIL、state/back/upgrade UNVERIFIED
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run25([nodlg19.encode(), home_mine19.encode(), _mine_both25.encode(),
                                _fav_page25.encode(), _mine_both25.encode()],
                               watchlater_tap=False)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step25: 容器 tap 未达 → mine_cookie_watchlater_nav FAIL、state/back/upgrade UNVERIFIED",
                    aids.get("mine_cookie_watchlater_nav") == "FAIL"
                    and aids.get("mine_cookie_watchlater_state") == "UNVERIFIED"
                    and aids.get("mine_cookie_watchlater_back") == "UNVERIFIED"
                    and aids.get("mine_cookie_upgrade_prompt") == "UNVERIFIED"
                    and aids.get("mine_cookie_info") == "PASS"
                    and aids.get("mine_cookie_favorite_nav") == "PASS"
                    and aids.get("mine_cookie_favorite_back") == "PASS"
                    and rnd.steps[0]["verdict"] == "FAIL", str(aids))
            rnd.close()
        # step25 负例：WatchLater 轮询耗尽仍 loading → state UNVERIFIED、nav/back PASS
        with tempfile.TemporaryDirectory() as td:
            _saved25 = globals()["WATCHLATER_WAIT_S"], globals()["WATCHLATER_POLL_S"]
            globals()["WATCHLATER_WAIT_S"], globals()["WATCHLATER_POLL_S"] = 1.0, 0.2
            try:
                dev, rnd = _run25([nodlg19.encode(), home_mine19.encode(), _mine_both25.encode(),
                                    _fav_page25.encode(), _mine_both25.encode()]
                                  + [wl_loading23.encode()] * 10
                                  + [_mine_bottom25.encode()])
            finally:
                globals()["WATCHLATER_WAIT_S"], globals()["WATCHLATER_POLL_S"] = _saved25
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step25: WatchLater 轮询耗尽仍 loading → state UNVERIFIED、nav/back PASS",
                    aids.get("mine_cookie_watchlater_nav") == "PASS"
                    and aids.get("mine_cookie_watchlater_state") == "UNVERIFIED"
                    and aids.get("mine_cookie_watchlater_back") == "PASS"
                    and rnd.steps[0]["verdict"] == "UNVERIFIED", str(aids))
            rnd.close()
        # step25 负例：BACK 未回 Mine → mine_cookie_watchlater_back FAIL
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run25([nodlg19.encode(), home_mine19.encode(), _mine_both25.encode(),
                                _fav_page25.encode(), _mine_both25.encode(),
                                wl_list23.encode(), _mine_bottom25.encode()], back_stuck=True)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step25: BACK 未回 Mine → mine_cookie_watchlater_back FAIL、state PASS",
                    aids.get("mine_cookie_watchlater_back") == "FAIL"
                    and aids.get("mine_cookie_watchlater_state") == "PASS"
                    and aids.get("mine_cookie_upgrade_prompt") == "UNVERIFIED"
                    and aids.get("mine_cookie_favorite_back") == "PASS"
                    and rnd.steps[0]["verdict"] == "FAIL", str(aids))
            rnd.close()
        # step25 负例：收藏容器 tap 未达 FavActivity → fav nav FAIL、page/back
        # UNVERIFIED，稍后再看段仍继续（前台仍 Mine）全 PASS
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run25([nodlg19.encode(), home_mine19.encode(), _mine_both25.encode(),
                                wl_list23.encode(), _mine_bottom25.encode()],
                               fav_tap=False)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step25: 收藏 tap 未达 FavActivity → favorite_nav FAIL、page/back UNVERIFIED、watchlater 全 PASS",
                    aids.get("mine_cookie_favorite_container") == "PASS"
                    and aids.get("mine_cookie_favorite_nav") == "FAIL"
                    and aids.get("mine_cookie_favorite_page") == "UNVERIFIED"
                    and aids.get("mine_cookie_favorite_back") == "UNVERIFIED"
                    and aids.get("mine_cookie_watchlater_nav") == "PASS"
                    and aids.get("mine_cookie_watchlater_state") == "PASS"
                    and aids.get("mine_cookie_watchlater_back") == "PASS"
                    and aids.get("mine_cookie_upgrade_prompt") == "PASS"
                    and rnd.steps[0]["verdict"] == "FAIL", str(aids))
            rnd.close()
        # step25 负例：FavActivity dump 可用但无 tv_folder_title 且无状态
        # 文案，轮询耗尽（2 次 dump）→ page FAIL
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run25([nodlg19.encode(), home_mine19.encode(), _mine_both25.encode()]
                              + [_fav_page_noanchor25.encode()] * 2
                              + [_mine_both25.encode(),
                                 wl_list23.encode(), _mine_bottom25.encode()])
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step25: FavActivity 缺收藏夹列表锚点（轮询耗尽、无状态文案）→ favorite_page FAIL、nav/back PASS",
                    aids.get("mine_cookie_favorite_nav") == "PASS"
                    and aids.get("mine_cookie_favorite_page") == "FAIL"
                    and aids.get("mine_cookie_favorite_back") == "PASS"
                    and aids.get("mine_cookie_watchlater_state") == "PASS"
                    and rnd.steps[0]["verdict"] == "FAIL", str(aids))
            rnd.close()
        # step25 轮询证明：首 dump 无夹锚点（两跳未达），次 dump 命中
        # tv_folder_title → favorite_page PASS（固定 sleep 单次 dump 会 FAIL）
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run25([nodlg19.encode(), home_mine19.encode(), _mine_both25.encode(),
                                _fav_page_noanchor25.encode(), _fav_page25.encode(),
                                _mine_both25.encode(),
                                wl_list23.encode(), _mine_bottom25.encode()])
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step25: 收藏页首 dump 无夹锚点、次 dump 命中 → favorite_page PASS（有界轮询）",
                    aids.get("mine_cookie_favorite_nav") == "PASS"
                    and aids.get("mine_cookie_favorite_page") == "PASS"
                    and aids.get("mine_cookie_favorite_back") == "PASS"
                    and aids.get("mine_cookie_watchlater_state") == "PASS"
                    and rnd.steps[0]["verdict"] == "PASS", str(aids))
            rnd.close()
        # step25 错误态：轮询耗尽仍无夹列表但 histfav_state_text 在场
        # → favorite_page UNVERIFIED（非 FAIL），整步 UNVERIFIED
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run25([nodlg19.encode(), home_mine19.encode(), _mine_both25.encode()]
                              + [_fav_page_err25.encode()] * 2
                              + [_mine_both25.encode(),
                                 wl_list23.encode(), _mine_bottom25.encode()])
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step25: 收藏页超时 histfav_state_text 在场 → favorite_page UNVERIFIED、nav/back/state PASS",
                    aids.get("mine_cookie_favorite_nav") == "PASS"
                    and aids.get("mine_cookie_favorite_page") == "UNVERIFIED"
                    and aids.get("mine_cookie_favorite_back") == "PASS"
                    and aids.get("mine_cookie_watchlater_state") == "PASS"
                    and rnd.steps[0]["verdict"] == "UNVERIFIED", str(aids))
            rnd.close()
        # step25 回退显式化：BACK 后复 dump 失败（None×2）→ slog 记回退
        # 旧 wl_root bounds，watchlater 仍按旧 bounds tap 全 PASS
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run25([nodlg19.encode(), home_mine19.encode(), _mine_both25.encode(),
                                _fav_page25.encode(), None, None,
                                wl_list23.encode(), _mine_bottom25.encode()])
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            _log25 = (rnd.out / "logs" / "25-mine-cookie-data.log").read_text(
                encoding="utf-8")
            expect("step25: BACK 复 dump 失败 → slog 回退旧 wl_root bounds、watchlater 仍 PASS",
                    aids.get("mine_cookie_favorite_back") == "PASS"
                    and aids.get("mine_cookie_watchlater_nav") == "PASS"
                    and aids.get("mine_cookie_watchlater_state") == "PASS"
                    and rnd.steps[0]["verdict"] == "PASS"
                    and "回退旧 wl_root bounds" in _log25, str(aids))
            rnd.close()
        # step25 负例：FavActivity BACK 未回 Mine → favorite_back FAIL，
        # 稍后再看/升级成对 UNVERIFIED
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run25([nodlg19.encode(), home_mine19.encode(), _mine_both25.encode(),
                                _fav_page25.encode()],
                               fav_back_stuck=True)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step25: 收藏 BACK 未回 Mine → favorite_back FAIL、watchlater/upgrade UNVERIFIED",
                    aids.get("mine_cookie_favorite_nav") == "PASS"
                    and aids.get("mine_cookie_favorite_page") == "PASS"
                    and aids.get("mine_cookie_favorite_back") == "FAIL"
                    and aids.get("mine_cookie_watchlater_nav") == "UNVERIFIED"
                    and aids.get("mine_cookie_watchlater_state") == "UNVERIFIED"
                    and aids.get("mine_cookie_watchlater_back") == "UNVERIFIED"
                    and aids.get("mine_cookie_upgrade_prompt") == "UNVERIFIED"
                    and rnd.steps[0]["verdict"] == "FAIL", str(aids))
            rnd.close()
        # step25 缺席：收藏容器缺席（可能无收藏/加载失败/未完成）→ container UNVERIFIED + 跳过
        # 点击，稍后再看全 PASS，整步 UNVERIFIED（无 FAIL）
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run25([nodlg19.encode(), home_mine19.encode()]
                              + [_mine_top25.encode()] * 12
                              + [wl_list23.encode(), _mine_bottom25.encode()])
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step25: 收藏容器缺席（可能无收藏/加载失败/未完成）→ container/nav/page/back UNVERIFIED、watchlater 全 PASS",
                    aids.get("mine_cookie_favorite_container") == "UNVERIFIED"
                    and aids.get("mine_cookie_favorite_nav") == "UNVERIFIED"
                    and aids.get("mine_cookie_favorite_page") == "UNVERIFIED"
                    and aids.get("mine_cookie_favorite_back") == "UNVERIFIED"
                    and aids.get("mine_cookie_watchlater_nav") == "PASS"
                    and aids.get("mine_cookie_watchlater_state") == "PASS"
                    and aids.get("mine_cookie_watchlater_back") == "PASS"
                    and aids.get("mine_cookie_upgrade_prompt") == "PASS"
                    and len([e for e in dev.events if e[0] == "sh"
                             and str(e[1]).startswith("input tap")]) == 2
                    and rnd.steps[0]["verdict"] == "UNVERIFIED", str(aids))
            rnd.close()
        # step25 负例：收藏容器在场但 bounds 屏外 → container FAIL，不 tap
        with tempfile.TemporaryDirectory() as td:
            dev, rnd = _run25([nodlg19.encode(), home_mine19.encode()]
                              + [_mine_fav_off25.encode()] * 12
                              + [wl_list23.encode(), _mine_bottom25.encode()])
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step25: 收藏容器屏外 → favorite_container FAIL、nav/page/back UNVERIFIED、watchlater PASS",
                    aids.get("mine_cookie_favorite_container") == "FAIL"
                    and aids.get("mine_cookie_favorite_nav") == "UNVERIFIED"
                    and aids.get("mine_cookie_favorite_page") == "UNVERIFIED"
                    and aids.get("mine_cookie_favorite_back") == "UNVERIFIED"
                    and aids.get("mine_cookie_watchlater_nav") == "PASS"
                    and aids.get("mine_cookie_watchlater_state") == "PASS"
                    and len([e for e in dev.events if e[0] == "sh"
                             and str(e[1]).startswith("input tap")]) == 2
                    and rnd.steps[0]["verdict"] == "FAIL", str(aids))
            rnd.close()
        expect("step25 helper: _mine_favorite_status ok/absent/invalid/None 判别",
               _mine_favorite_status(ET.fromstring(_mine_both25), 1280, 720)[0] == "ok"
               and _mine_favorite_status(ET.fromstring(_mine_both25), 1280, 720)[2] == (128, 366, 448, 551)
               and _mine_favorite_status(ET.fromstring(_mine_top25), 1280, 720)[0] == "absent"
               and _mine_favorite_status(ET.fromstring(_mine_fav_off25), 1280, 720)[0] == "invalid"
               and _mine_favorite_status(None, 1280, 720)[0] == "absent")
        expect("step25 helper: _mine_fav_page_ok 标题+夹列表/缺夹列表/None 判别",
               _mine_fav_page_ok(ET.fromstring(_fav_page25), 1280, 720)[0]
               and not _mine_fav_page_ok(ET.fromstring(_fav_page_noanchor25), 1280, 720)[0]
               and not _mine_fav_page_ok(ET.fromstring(_mine_top25), 1280, 720)[0]
               and not _mine_fav_page_ok(None, 1280, 720)[0])
        expect("step25 helper: _mine_fav_state_present 状态文案在场/缺席/None 判别",
               _mine_fav_state_present(ET.fromstring(_fav_page_err25))
               and not _mine_fav_state_present(ET.fromstring(_fav_page25))
               and not _mine_fav_state_present(ET.fromstring(_fav_page_noanchor25))
               and not _mine_fav_state_present(None))
        expect("step25 常量: MINE_FAVORITE_WAIT_S≥6、FAV_PAGE_WAIT_S 8–10s、FAV_PAGE_POLL_S≈1s",
               MINE_FAVORITE_WAIT_S >= 6.0
               and 8.0 <= FAV_PAGE_WAIT_S <= 10.0
               and 0.5 <= FAV_PAGE_POLL_S <= 1.5)
        expect("step25 helper: _mine_cookie_ready 三件套判别（好/裸UID/无vip/None）",
               _mine_cookie_ready(ET.fromstring(_mine_top25), 1280, 720)
               and not _mine_cookie_ready(ET.fromstring(_mine_baduid25), 1280, 720)
               and not _mine_cookie_ready(ET.fromstring(_mine_novip25), 1280, 720)
               and not _mine_cookie_ready(None, 1280, 720)
               and _mine_uid_text(ET.fromstring(_mine_top25)) == "UID 9261535")
        expect("step25 helper: _mine_vip_ready 屏内+vip_buy_btn 非空判别（好/INVISIBLE 空文本/无vip/None）",
               _mine_vip_ready(ET.fromstring(_mine_top25), 1280, 720)
               and not _mine_vip_ready(ET.fromstring(_mine_invisible25), 1280, 720)
               and not _mine_cookie_ready(ET.fromstring(_mine_invisible25), 1280, 720)
               and not _mine_vip_ready(ET.fromstring(_mine_novip25), 1280, 720)
               and not _mine_vip_ready(None, 1280, 720)
               and _mine_vip_buy_text(ET.fromstring(_mine_top25)) == "立即开通"
               and not _mine_vip_buy_text(ET.fromstring(_mine_invisible25)))
        expect("step25 helper: _mine_upgrade_prompt 命中/缺席判别",
               _mine_upgrade_prompt(ET.fromstring(_mine_bottom25)) == "已是最新版本"
               and _mine_upgrade_prompt(ET.fromstring(_mine_top25)) is None
               and _mine_upgrade_prompt(None) is None)

        # ---- H6：step_12 确定性 VOD 导航（未达/弹窗守卫/形态探针）----
        nodlg12 = "<hierarchy><node text=\"home\" bounds=\"[0,0][10,10]\"/></hierarchy>"
        home_vod12 = ("<hierarchy><node text=\"某 VOD 内容卡\" clickable=\"true\" "
                      "bounds=\"[500,300][800,420]\"/></hierarchy>")
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()   # fg 恒 MainActivity：CENTER 无效
            dev.uidump_responses = [home_vod12.encode(), nodlg12.encode(), nodlg12.encode()]
            # dump 消费序：12-home / 12-not-player / 12-exitdlg(收尾 ensure_home)
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = False
            step_12(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("H6: step_12 首卡 CENTER 未达播放器 → nav_player_vod UNVERIFIED",
                   aids.get("nav_player_vod") == "UNVERIFIED", str(sorted(aids)))
            expect("H6: 未达时播放断言不执行", aids.get("playback_screens") == "UNVERIFIED")
            expect("H6: 未达现场 dump/截图留存",
                   (rnd.out / "dumps" / "12-not-player.xml").exists()
                   and (rnd.out / "screenshots" / "12-not-player.png").exists())
            rnd.close()
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dlg12 = ("<hierarchy>"
                     "<node resource-id='com.wintersold1er.bilitv:id/exit_cancel' text='取消' bounds='[500,400][600,440]'/>"
                     "<node resource-id='com.wintersold1er.bilitv:id/exit_confirm' text='确定' bounds='[680,400][780,440]'/>"
                     "</hierarchy>")
            dev.uidump_responses = [dlg12.encode()]
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            step_12(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            center_keys = [e for e in dev.events if e[0] == "sh" and "keyevent 23" in str(e[1])]
            expect("H6: step_12 home dump 为退出弹窗 → 中止且不发送 CENTER",
                   aids.get("exit_dialog_residue") == "UNVERIFIED" and not center_keys,
                   str(sorted(aids)))
            rnd.close()
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.fg = PKG + "/.PlayerActivity"   # 预置已达播放器
            # reviewer-5(H6)：fixture 改用真 dump 口径 menu_vod_x（容器 rid+子
            # label，H3 段定义）——旧合成 fixture 无容器 rid，与新判据脱节
            # P0：进入播放器后先做封面预览态检查（playing_x=直进播放器兼容路径）
            dev.uidump_responses = [nodlg12.encode(), playing_x.encode(),
                                    menu_vod_x.encode()]
            # dump 消费序：12-home / 12-preview-check / 12-menu-probe
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = False
            step_12(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("H6: step_12 VOD 形态菜单探针 → content_type_vod_form PASS",
                   aids.get("content_type_vod_form") == "PASS", str(sorted(aids)))
            expect("H6: step_12 播放画面（合成渐变帧）PASS",
                   aids.get("playback_screens") == "PASS")
            taps12_direct = [e for e in dev.events
                             if e[0] == "sh" and str(e[1]).startswith("input tap")]
            center12_direct = [e for e in dev.events
                               if e[0] == "sh" and str(e[1]) == "input keyevent 23"]
            expect("P0: step_12 非预览态（直进播放器）→ 不触发预览 tap/额外 CENTER，照常 PASS",
                   not taps12_direct and len(center12_direct) == 1
                   and aids.get("playback_screens") == "PASS",
                   f"taps={taps12_direct} centers={center12_direct} aids={sorted(aids)}")
            rnd.close()
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.fg = PKG + "/.PlayerActivity"
            dev.uidump_responses = [nodlg12.encode(), playing_x.encode(),
                                    menu_live_x.encode()]
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = False
            step_12(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("H6: step_12 直播形态命中 → content_type_vod_form UNVERIFIED（不拿直播页当 VOD 测）",
                   aids.get("content_type_vod_form") == "UNVERIFIED", str(sorted(aids)))
            rnd.close()
        # reviewer-5(H6)：非菜单标题含 倍速 且菜单未唤出 → 不得 PASS。反例签名
        # （旧实现整页文案 `in joined`）：标题含「倍速」→ vod_hit 假命中且无直播
        # 文案 → 直接假记 content_type_vod_form PASS；新判据 3 轮均无菜单 rid →
        # 显式 UNVERIFIED。「倍速+直播广场」同页混合场景由 step_13 mixed 用例覆盖。
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.fg = PKG + "/.PlayerActivity"
            polluted12 = ("<hierarchy>"
                          "<node text='倍速入门：一文学会倍速播放' bounds='[20,20][900,60]'/>"
                          "<node text='简介：本视频详解各档倍速的适用场景' bounds='[20,70][900,110]'/>"
                          "</hierarchy>")
            # dump 消费序：12-home / 12-preview-check / 12-menu-probe(-r2/-r3)
            dev.uidump_responses = ([nodlg12.encode(), playing_x.encode()]
                                    + [polluted12.encode()] * 3)
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = False
            step_12(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("H6(R5): step_12 标题含 倍速（无直播文案）且菜单未唤出（3 轮无 rid）→ content_type_vod_form UNVERIFIED（非 PASS）",
                   aids.get("content_type_vod_form") == "UNVERIFIED", str(sorted(aids)))
            rnd.close()

        # ---- Round-007 step12 回归：短视频 ENDED → 重播 → 暂停 → 菜单 dump ----
        class _EndedReplayDev(FakeDev):
            """播放器状态机替身（PlayerActivity 源码口径：togglePlayPause 在 ENDED
            走 seekTo(0)+play() 而非暂停；handleOkKey showMenu；menuVisible 分支
            MENU→hideMenu，隐藏态 MENU→toggleDanmaku()（handleMenuKey 短按，
            不再忽略）；隐藏态 DOWN→showMenu；隐藏态 BACK 走双次退出流程；
            控制条 3s 自动隐藏（auto_hide_after_s 注入加速）。uidump 记录快照
            时刻播放器状态，用于验证菜单 dump 确实发生在暂停态（而非重播播放中）。

            可选故障/时序注入（仅自测用，默认关闭）：
            - auto_hide_after_s: 菜单显示后超过该虚拟秒数即在下次 logcat 读取时
              自动隐藏（menu hidden）；None=不自动隐藏。
            - silent_pause: 暂停 CENTER 不产生任何日志/状态变化（核验失败用例）。
            - pause_into_buffering: 暂停 CENTER 实际转入 BUFFERING playWhenReady=true
              + onIsPlayingChanged=false（假暂停误判用例）。
            - pause_via_pwr_changed: 暂停 CENTER 仅落 onPlayWhenReadyChanged:false
              日志（应用挂出该回调时的权威新 pwr 行用例）。
            - buffering_before_pause: MENU 收条后立即转入 BUFFERING（isPlaying=false,
              pwr=true），随后 CENTER 命中缓冲中暂停（仅新 menu shown 等价信号）。"""
            def __init__(self):
                super().__init__()
                self.app_pid_txt = "3246\n"
                self.in_player = False
                self.pstate = "IDLE"
                self.pwr = False
                self.playing = False
                self.menu_shown = False
                self.danmaku_enabled = True
                self.menu_shown_at = None
                self.auto_hide_after_s = None
                self.exit_back_presses = 0
                self.silent_pause = False
                self.pause_into_buffering = False
                self.pause_via_pwr_changed = False
                self.buffering_before_pause = False
                self.log_lines = []
                self._ts = 0
                self.applied_keys = []
                self.dump_states = []
                self._append_log("onPlaybackStateChanged: IDLE, playWhenReady=false, "
                                 "buffered=0, duration=-1")

            def _append_log(self, msg):
                self._ts += 1
                self.log_lines.append(
                    f"12-19 19:30:{self._ts:02d}.000 I/BiliTV.Player( 3246): {msg}")

            def _set_menu(self, shown):
                self.menu_shown = shown
                if shown:
                    self.menu_shown_at = (time.monotonic()
                                          if self.auto_hide_after_s is not None else None)
                    self._append_log("menu shown")
                else:
                    self.menu_shown_at = None
                    self._append_log("menu hidden")

            def _maybe_auto_hide(self):
                if (self.menu_shown and self.auto_hide_after_s is not None
                        and self.menu_shown_at is not None
                        and time.monotonic() - self.menu_shown_at >= self.auto_hide_after_s):
                    self._set_menu(False)

            def _start_then_end(self):
                """预览 tap 起播 → PLAYER_WAIT 内短视频自然播完（Round-007 31.3s 形态）。"""
                self._append_log("onPlaybackStateChanged: READY, playWhenReady=true, "
                                 "buffered=14883, duration=31300")
                self._append_log("onIsPlayingChanged: true")
                self.pstate, self.pwr, self.playing = "ENDED", True, False
                self.menu_shown = False
                self.menu_shown_at = None
                self._append_log("onPlaybackStateChanged: ENDED, playWhenReady=true, "
                                 "buffered=31300, duration=31300")
                self._append_log("onIsPlayingChanged: false")
                self._append_log("menu hidden")

            def _apply_key(self, code):
                if not self.in_player or code not in (19, 23, 82, 20, 4):
                    return
                self.applied_keys.append(code)
                if code == 19:  # DPAD_UP：菜单可见=焦点移动（重置自动隐藏计时）；隐藏=showMenu
                    if self.menu_shown:
                        if self.menu_shown_at is not None:
                            self.menu_shown_at = time.monotonic()
                    else:
                        self._set_menu(True)
                elif code == 23:  # DPAD_CENTER
                    if self.menu_shown:
                        return   # 菜单可见：OK 被焦点条目消费，不改播/暂
                    if self.pstate == "ENDED":
                        self.pstate, self.pwr = "BUFFERING", True
                        self._append_log("onPlaybackStateChanged: BUFFERING, "
                                         "playWhenReady=true, buffered=0, duration=31300")
                        self.pstate, self.pwr, self.playing = "READY", True, True
                        self._append_log("onPlaybackStateChanged: READY, "
                                         "playWhenReady=true, buffered=13653, duration=31300")
                        self._append_log("onIsPlayingChanged: true")
                        self._set_menu(True)
                    elif self.pwr:
                        if self.silent_pause:
                            return   # 暂停无任何日志/状态落地（核验失败用例）
                        if self.pause_into_buffering:
                            self.pause_into_buffering = False
                            self.pstate, self.pwr, self.playing = "BUFFERING", True, False
                            self._append_log("onPlaybackStateChanged: BUFFERING, "
                                             "playWhenReady=true, buffered=0, duration=31300")
                            self._append_log("onIsPlayingChanged: false")
                            self._set_menu(True)
                            return
                        if self.pause_via_pwr_changed:
                            self.pwr, self.playing = False, False
                            self._append_log("onPlayWhenReadyChanged: false")
                            self._set_menu(True)
                            return
                        was_playing = self.playing
                        self.pwr, self.playing = False, False
                        if was_playing:
                            self._append_log("onIsPlayingChanged: false")
                        self._set_menu(True)
                    else:
                        self.pwr, self.playing = True, True
                        self._append_log("onPlaybackStateChanged: READY, "
                                         "playWhenReady=true, buffered=31300, duration=31300")
                        self._append_log("onIsPlayingChanged: true")
                        self._set_menu(True)
                elif code == 82:  # MENU
                    if self.menu_shown:
                        self._set_menu(False)
                        if self.buffering_before_pause:
                            self.buffering_before_pause = False
                            was_playing = self.playing
                            self.pstate, self.pwr, self.playing = "BUFFERING", True, False
                            self._append_log("onPlaybackStateChanged: BUFFERING, "
                                             "playWhenReady=true, buffered=0, duration=31300")
                            if was_playing:
                                self._append_log("onIsPlayingChanged: false")
                    else:
                        # 真实 PlayerActivity.handleMenuKey：menuVisible=false 短按
                        # MENU → toggleDanmaku()（controls 不弹出）
                        self.danmaku_enabled = not self.danmaku_enabled
                        self._append_log("danmaku toggled: "
                                         + ("on" if self.danmaku_enabled else "off"))
                elif code == 20:  # DPAD_DOWN
                    if not self.menu_shown:
                        self._set_menu(True)
                elif code == 4:  # BACK
                    if self.menu_shown:
                        self._set_menu(False)
                    else:
                        # 隐藏态 BACK = handleExitBackKey 双次退出（首次提示/二次退出）
                        self.exit_back_presses += 1
                        if self.exit_back_presses >= 2:
                            self.in_player = False

            def _sh_resp(self, cmd):
                if cmd.startswith("logcat"):
                    self._maybe_auto_hide()
                    return "\n".join(self.log_lines[-PLAYER_STATE_LOG_TAIL_N:])
                if cmd.startswith("input tap") and not self.in_player:
                    self.in_player = True
                    self._start_then_end()
                    return ""
                m = re.fullmatch(r"input keyevent (\d+)", cmd)
                if m:
                    self._apply_key(int(m.group(1)))
                    return ""
                return super()._sh_resp(cmd)

            def uidump(self, remote):
                i = self._uid
                if i < len(self.uidump_responses) and self.uidump_responses[i]:
                    self.dump_states.append(
                        (i, self.pstate, self.pwr, self.playing, self.menu_shown))
                return super().uidump(remote)

        with tempfile.TemporaryDirectory() as td:
            dev = _EndedReplayDev()
            dev.fg = PKG + "/.PlayerActivity"
            # 真实时序：12-home / 12-preview-check(preview_x) → tap 起播预览消失 /
            # 12-preview-wait1(playing_x, started) / 12-menu-probe(menu_vod_x)
            dev.uidump_responses = [nodlg12.encode(), preview_x.encode(),
                                    playing_x.encode(), menu_vod_x.encode()]
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = False
            rnd.logcat_ok = True
            step_12(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("R7 step12: ENDED 短视频→CENTER 重播→MENU 收条→CENTER 暂停→菜单 dump(bottom_bar) → content_type_vod_form PASS",
                   aids.get("content_type_vod_form") == "PASS",
                   f"aids={sorted(aids.items())} keys={dev.applied_keys} "
                   f"dumps={dev.dump_states}")
            expect("R7 step12: ENDED 暂停流程键序=CENTER→MENU→CENTER→DPAD_DOWN（无菜单态误点）",
                   dev.applied_keys[:4] == [23, 82, 23, 20],
                   str(dev.applied_keys))
            _menu_dumps = [d for d in dev.dump_states if d[4]]
            expect("R7 step12: 菜单 dump 时刻播放器确为暂停（READY/playWhenReady=false/isPlaying=false/menu=shown）",
                   bool(_menu_dumps) and _menu_dumps[-1][1] == "READY"
                   and _menu_dumps[-1][2] is False and _menu_dumps[-1][3] is False,
                   str(dev.dump_states))
            expect("R7 step12: 菜单 dump XML 含 bottom_bar（捕获到菜单容器 rid）",
                   "bottom_bar" in (rnd.out / "dumps" / "12-menu-probe.xml")
                   .read_text(encoding="utf-8"))
            rnd.close()

        # 非 ENDED 路径不受影响：READY+playWhenReady=true 仍保持既有单次 CENTER；
        # 已暂停（READY+playWhenReady=false）跳过 CENTER，避免误续播。
        _ready_play_log = (
            "12-19 19:30:21.391 I/BiliTV.Player( 3246): onPlaybackStateChanged: READY, "
            "playWhenReady=true, buffered=14883, duration=31300\n"
            "12-19 19:30:21.392 I/BiliTV.Player( 3246): onIsPlayingChanged: true")
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.sh_map = [("logcat", _ready_play_log)]
            rnd = Round(td, dev)
            rnd.begin(STEPS[12])
            rnd.logcat_ok = True
            _pause_playback_for_menu_capture(rnd, "r7-ready")
            keys = [e[1] for e in dev.events
                    if e[0] == "sh" and "keyevent" in str(e[1])]
            expect("R7 pause 非 ENDED: READY playWhenReady=true 保持旧行为=仅一次 CENTER",
                   keys == ["input keyevent 23"], str(keys))
            rnd.end()
            rnd.close()
        _ready_paused_log = (
            "12-19 19:30:21.391 I/BiliTV.Player( 3246): onPlaybackStateChanged: READY, "
            "playWhenReady=false, buffered=14883, duration=31300\n"
            "12-19 19:30:21.392 I/BiliTV.Player( 3246): onIsPlayingChanged: false")
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.sh_map = [("logcat", _ready_paused_log)]
            rnd = Round(td, dev)
            rnd.begin(STEPS[12])
            rnd.logcat_ok = True
            _pause_playback_for_menu_capture(rnd, "r7-paused")
            keys = [e[1] for e in dev.events
                    if e[0] == "sh" and "keyevent" in str(e[1])]
            expect("R7 pause 已暂停: READY playWhenReady=false → 跳过 CENTER 不误续播",
                   not keys, str(keys))
            rnd.end()
            rnd.close()
        # media3 暂停不发新 onPlaybackStateChanged（状态行仍 READY/playWhenReady=true，
        # 实跑日志实证）——新落地的 onIsPlayingChanged=false 即暂停权威信号，仍须跳过。
        _ready_paused_stale_log = (
            "12-19 19:59:33.724 I/BiliTV.Player( 3246): onPlaybackStateChanged: READY, "
            "playWhenReady=true, buffered=12863, duration=420900\n"
            "12-19 19:59:34.720 I/BiliTV.Player( 3246): onIsPlayingChanged: false")
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.sh_map = [("logcat", _ready_paused_stale_log)]
            rnd = Round(td, dev)
            rnd.begin(STEPS[12])
            rnd.logcat_ok = True
            _pause_playback_for_menu_capture(rnd, "r7-paused-stale")
            keys = [e[1] for e in dev.events
                    if e[0] == "sh" and "keyevent" in str(e[1])]
            expect("R7 pause 已暂停（状态行滞后）: READY/playWhenReady=true + onIsPlayingChanged=false → 跳过 CENTER",
                   not keys, str(keys))
            rnd.end()
            rnd.close()
        # ENDED 后异常设备始终不产生重播日志（快照 menu=hidden 已知）：有界停止，
        # 只发一次 CENTER，不盲发 MENU/二次 CENTER（防止在未知 UI 态误点菜单项）。
        _ended_log = (
            "12-19 19:30:46.478 I/BiliTV.Player( 3246): onPlaybackStateChanged: ENDED, "
            "playWhenReady=true, buffered=31300, duration=31300\n"
            "12-19 19:30:46.478 I/BiliTV.Player( 3246): onIsPlayingChanged: false\n"
            "12-19 19:30:46.478 I/BiliTV.Player( 3246): menu hidden")
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.sh_map = [("logcat", _ended_log)]
            rnd = Round(td, dev)
            rnd.begin(STEPS[12])
            rnd.logcat_ok = True
            _pause_playback_for_menu_capture(rnd, "r7-ended-stuck")
            keys = [e[1] for e in dev.events
                    if e[0] == "sh" and "keyevent" in str(e[1])]
            expect("R7 pause ENDED（menu=hidden）无重播证据: 有界停止（仅 1 次 CENTER，无盲发 MENU/二次 CENTER）",
                   keys == ["input keyevent 23"], str(keys))
            rnd.end()
            rnd.close()
        # reviewer-r4b：快照无 menu shown/hidden 日志（menu=None，可见性未知）→
        # WARN 停止，不盲发任何键（MENU 隐藏态会 toggleDanmaku；CENTER 可能被
        # 可见菜单焦点条目消费）。
        _ended_menu_unknown_log = (
            "12-19 19:30:46.478 I/BiliTV.Player( 3246): onPlaybackStateChanged: ENDED, "
            "playWhenReady=true, buffered=31300, duration=31300\n"
            "12-19 19:30:46.478 I/BiliTV.Player( 3246): onIsPlayingChanged: false")
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.sh_map = [("logcat", _ended_menu_unknown_log)]
            rnd = Round(td, dev)
            rnd.begin(STEPS[12])
            rnd.logcat_ok = True
            _pause_playback_for_menu_capture(rnd, "r7-ended-menu-unknown")
            keys = [e[1] for e in dev.events
                    if e[0] == "sh" and "keyevent" in str(e[1])]
            _log_txt = (rnd.out / "logs" / "12-player-vod.log").read_text(encoding="utf-8")
            expect("R4b-1: ENDED + 快照 menu=None（可见性未知）→ WARN 停止，零按键（不盲发）",
                   not keys and "菜单可见性未知" in _log_txt, f"keys={keys}")
            rnd.end()
            rnd.close()
        # reviewer-r4b：onPlayWhenReadyChanged 日志捕获（格式 + pid 精确过滤）
        _pwr_log = "\n".join([
            "12-19 19:30:21.391 I/BiliTV.Player( 3246): onPlaybackStateChanged: READY, "
            "playWhenReady=true, buffered=14883, duration=31300",
            "12-19 19:30:21.392 I/BiliTV.Player( 9999): onPlayWhenReadyChanged: false",
            "12-19 19:30:21.393 I/BiliTV.Player( 3246): onPlayWhenReadyChanged: false, "
            "reason=PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST",
        ])
        _snap_pwr = parse_player_log_state(_pwr_log, pid="3246")
        expect("R4b-2: onPlayWhenReadyChanged 解析（pid=3246 取当前进程 false，忽略旧 pid 9999）",
               _snap_pwr is not None and _snap_pwr["pwr_changed"] is False
               and _snap_pwr["pwr"] is False
               and _snap_pwr["pwr_line"] == _snap_pwr["pwr_changed_line"]
               and _snap_pwr["pwr_line"].endswith("reason=PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST"),
               str(_snap_pwr))
        _snap_pwr_old = parse_player_log_state(_pwr_log, pid="9999")
        expect("R4b-2: 旧进程日志中 onPlayWhenReadyChanged:false 只归属 9999（3246 侧为 false 来自自身行）",
               _snap_pwr_old is not None and _snap_pwr_old["pwr_changed"] is False
               and _snap_pwr_old["pwr_changed_line"] != _snap_pwr["pwr_changed_line"],
               str(_snap_pwr_old))
        _snap_pwr_alt = parse_player_log_state(
            "12-19 19:30:21.394 I/BiliTV.Player( 3246): "
            "onPlayWhenReadyChanged(playWhenReady=false, reason=USER_REQUEST)", pid="3246")
        expect("R4b-2: onPlayWhenReadyChanged 括号格式（playWhenReady=false）亦可解析",
               _snap_pwr_alt is not None and _snap_pwr_alt["pwr_changed"] is False
               and _snap_pwr_alt["pwr"] is False, str(_snap_pwr_alt))

        # reviewer-r4b：fake 隐藏态 MENU → toggleDanmaku（真实 handleMenuKey 口径），
        # 菜单可见时 MENU 才收条。
        _dk_dev = _EndedReplayDev()
        _dk_dev.in_player = True
        _dk_dev.sh("input keyevent 82")   # 隐藏态 MENU
        _dk_hidden_menu_ok = (_dk_dev.danmaku_enabled is False
                              and _dk_dev.menu_shown is False
                              and _dk_dev.log_lines[-1].endswith("danmaku toggled: off"))
        _dk_dev.sh("input keyevent 20")   # 隐藏态 DOWN → showMenu
        _dk_dev.sh("input keyevent 82")   # 菜单可见 MENU → hideMenu（不动弹幕）
        expect("R4b-3 fake: 隐藏态 MENU 触发 toggleDanmaku（弹幕 off 日志）、菜单态 MENU 仅收条不切弹幕",
               _dk_hidden_menu_ok and _dk_dev.menu_shown is False
               and _dk_dev.danmaku_enabled is False
               and _dk_dev.log_lines[-1].endswith("menu hidden"),
               f"danmaku={_dk_dev.danmaku_enabled} menu={_dk_dev.menu_shown} "
               f"log={_dk_dev.log_lines[-3:]}")

        # reviewer-r4b：自动隐藏 + 盲发回归（真实时序：重播 READY 期间控制条 3s
        # 已自动隐藏 → 旧 must_close_menu=True 在 menu=hidden 时仍发 MENU →
        # toggleDanmaku 误切弹幕）。现仅 menu=="shown" 才发 MENU，隐藏态跳过。
        with tempfile.TemporaryDirectory() as td:
            dev = _EndedReplayDev()
            dev.auto_hide_after_s = 0.2   # 虚拟时钟：键后 settle 0.5s > 0.2s 即自动隐藏
            dev.fg = PKG + "/.PlayerActivity"
            dev.uidump_responses = [nodlg12.encode(), preview_x.encode(),
                                    playing_x.encode(), menu_vod_x.encode()]
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = False
            rnd.logcat_ok = True
            step_12(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            _log_txt = (rnd.out / "logs" / "12-player-vod.log").read_text(encoding="utf-8")
            expect("R4b-4: 自动隐藏+盲发：重播后菜单自动隐藏→不发 MENU（不切弹幕），直接 CENTER 暂停并 PASS",
                   aids.get("content_type_vod_form") == "PASS"
                   and 82 not in dev.applied_keys
                   and dev.danmaku_enabled is True
                   and dev.applied_keys[:3] == [23, 23, 20],
                   f"aids={sorted(aids.items())} keys={dev.applied_keys} "
                   f"danmaku={dev.danmaku_enabled} dumps={dev.dump_states}")
            expect("R4b-4: 自动隐藏后重播日志确认 menu=hidden（流程未依赖 must_close_menu）",
                   "重播已起播" in _log_txt and "menu=hidden" in _log_txt, _log_txt[-400:])
            rnd.close()

        def _run_pause_helper(setup):
            with tempfile.TemporaryDirectory() as td:
                dev = _EndedReplayDev()
                dev.in_player = True
                dev._start_then_end()
                setup(dev)
                rnd = Round(td, dev)
                rnd.begin(STEPS[12])
                rnd.logcat_ok = True
                _pause_playback_for_menu_capture(rnd, "r4b-pause")
                log = (rnd.out / "logs" / "12-player-vod.log").read_text(encoding="utf-8")
                centers = sum(1 for e in dev.events
                              if e[0] == "sh" and e[1] == "input keyevent 23")
                menus = sum(1 for e in dev.events
                            if e[0] == "sh" and e[1] == "input keyevent 82")
                rnd.end()
                rnd.close()
                return dev, log, centers, menus

        # 重播 READY 后短暂 BUFFERING（新 state 行 playWhenReady=true 带来的新
        # onIsPlayingChanged:false）不得假判暂停成功；核验失败且 state!=ENDED
        # 立即停止（不再发 CENTER）。
        _dev, _log, _centers, _menus = _run_pause_helper(
            lambda d: setattr(d, "pause_into_buffering", True))
        expect("R4b-5: BUFFERING 转换误判防护：新 state 行 pwr=true + 新 false 行→不判暂停成功，核验失败即停（CENTER=2 无重试）",
               "暂停成功" not in _log and "核验失败且 state!=ENDED" in _log
               and _centers == 2 and _menus == 1,
               f"centers={_centers} menus={_menus} log_tail={_log[-400:]}")

        # 静默暂停（无任何新日志落地）：缓冲/静默场景核验超时 → 失败即停，
        # 绝不进入下一轮再发 CENTER（旧实现会 4 轮抖动并 togglePlayPause else→play 误续播）。
        _dev, _log, _centers, _menus = _run_pause_helper(
            lambda d: setattr(d, "silent_pause", True))
        expect("R4b-6: 暂停核验失败(state!=ENDED)→停止不再发 CENTER（旧实现 4 轮重试；新实现 CENTER=2）",
               _centers == 2 and "暂停成功" not in _log
               and "核验失败且 state!=ENDED" in _log,
               f"centers={_centers} menus={_menus} log_tail={_log[-400:]}")

        # 缓冲中暂停（isPlaying 已 false、media3 不发新 state/false 行）：
        # 等价权威信号（隐藏态 CENTER→handleOkKey→togglePlayPause 暂停分支→
        # showMenu 新 menu shown 行）判暂停成功，不超时、不重试。
        _dev, _log, _centers, _menus = _run_pause_helper(
            lambda d: setattr(d, "buffering_before_pause", True))
        expect("R4b-7: 缓冲中暂停等价权威信号（新 menu shown + 无新 pwr=true）→暂停成功（CENTER=2）",
               "暂停成功" in _log and "核验失败" not in _log and _centers == 2
               and _menus == 1,
               f"centers={_centers} menus={_menus} log_tail={_log[-400:]}")

        # 应用日志若挂出 onPlayWhenReadyChanged:false（新 pwr 行权威信号）→
        # 直接判暂停成功，不依赖 onIsPlayingChanged/menu 兜底。
        _dev, _log, _centers, _menus = _run_pause_helper(
            lambda d: setattr(d, "pause_via_pwr_changed", True))
        expect("R4b-8: onPlayWhenReadyChanged:false 新 pwr 行 → 直接判暂停成功（日志标注来源行）",
               "暂停成功" in _log and "onPlayWhenReadyChanged 行" in _log
               and _centers == 2,
               f"centers={_centers} log_tail={_log[-400:]}")

        # ---- H3：step_13 菜单断言（实际文案）+ VOD 形态判别 ----
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.fg = PKG + "/.PlayerActivity"
            # P0：dump 消费序：13-preview-check（playing_x 直进播放器）/ 13-menu
            dev.uidump_responses = [playing_x.encode(), menu_vod_x.encode()]
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = False
            step_13(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("H3: step_13 VOD 菜单（rid 口径 next/speed/settings + 720P 高清）→ menu_items PASS",
                   aids.get("menu_items") == "PASS", str(sorted(aids.items())))
            expect("H3: step_13 下一集/倍速 rid 在场 → menu_vod_form PASS",
                   aids.get("menu_vod_form") == "PASS")
            expect("H3: 截图取自菜单可见窗口（13-menu-shot）",
                   (rnd.out / "screenshots" / "13-menu-shot.png").exists())
            taps13_direct = [e for e in dev.events
                             if e[0] == "sh" and str(e[1]).startswith("input tap")]
            centers13_direct = [e for e in dev.events
                                if e[0] == "sh" and str(e[1]) == "input keyevent 23"]
            expect("P0: step_13 非预览态（直进播放器）→ 不触发预览 tap，仅入口 CENTER 一次",
                   not taps13_direct and len(centers13_direct) == 1,
                   f"taps={taps13_direct} centers={centers13_direct}")
            rnd.close()
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.fg = PKG + "/.PlayerActivity"
            dev.uidump_responses = [playing_x.encode(), menu_live_x.encode()]
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = False
            step_13(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("H3: step_13 直播形态 → menu_items/menu_vod_form 均 UNVERIFIED（不记假 FAIL）",
                   aids.get("menu_items") == "UNVERIFIED"
                   and aids.get("menu_vod_form") == "UNVERIFIED", str(sorted(aids.items())))
            rnd.close()
        # reviewer-5(H6)：标题含「倍速」而菜单未唤出（无菜单 rid）→ 不 PASS
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.fg = PKG + "/.PlayerActivity"
            polluted13 = ("<hierarchy>"
                          "<node text='倍速纪元：影视倍速播放教程' bounds='[20,20][900,60]'/></hierarchy>")
            dev.uidump_responses = ([playing_x.encode()]
                                    + [polluted13.encode()] * 3)   # 13-menu 3 轮均未唤出
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = False
            step_13(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("H6(R5): step_13 标题含 倍速 且菜单未唤出（3 轮无 rid）→ menu_items/menu_vod_form 均 UNVERIFIED（非 PASS）",
                   aids.get("menu_items") == "UNVERIFIED"
                   and aids.get("menu_vod_form") == "UNVERIFIED", str(sorted(aids.items())))
            rnd.close()
        # reviewer-5(H6)：整页同时含「倍速」(标题) 与直播菜单 rid——旧代码文案
        # 命中绕过 live_hit and not vod_hit 分支、menu_items 借标题「倍速」假命中；
        # rid 口径下形态只看菜单容器 → 直播分支成立
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.fg = PKG + "/.PlayerActivity"
            mixed13 = ("<hierarchy>"
                       "<node text='倍速玩法大盘点' bounds='[20,20][900,60]'/>"
                       "<node resource-id='com.wintersold1er.bilitv:id/bottom_bar' bounds='[0,500][1280,720]'>"
                       "<node resource-id='com.wintersold1er.bilitv:id/btn_menu_live_square' bounds='[1000,600][1120,640]'>"
                       "<node text='直播广场' bounds='[1010,605][1110,635]'/>"
                       "</node>"
                       "</node></hierarchy>")
            dev.uidump_responses = [playing_x.encode(), mixed13.encode()]   # 13-menu 首轮命中（直播 rid）
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = False
            step_13(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("H6(R5): step_13 标题「倍速」+直播菜单 rid 混合 → 直播分支成立（两断言 UNVERIFIED，不借标题假命中）",
                   aids.get("menu_items") == "UNVERIFIED"
                   and aids.get("menu_vod_form") == "UNVERIFIED", str(sorted(aids.items())))
            rnd.close()

        # ---- reviewer-5(H6)：step_14 设置入口锚定 btn_menu_settings rid ----
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.fg = PKG + "/.PlayerActivity"
            panel14 = ("<hierarchy>"
                       "<node text='设置' bounds='[960,40][1060,70]'/>"
                       "<node text='播放方式' bounds='[960,80][1100,110]'/>"
                       "<node text='弹幕设置' bounds='[960,120][1100,150]'/>"
                       "<node text='线路' bounds='[960,160][1100,190]'/>"
                       "<node text='全屏长按【OK】效果' bounds='[960,200][1160,230]'/>"
                       "<node text='更多' bounds='[960,240][1100,270]'/>"
                       "</hierarchy>")
            # P0 dump 消费序：14-preview-check（playing_x）/ 14-menu / 14-panel
            dev.uidump_responses = [playing_x.encode(), menu_vod_x.encode(),
                                    panel14.encode()]
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = False
            step_14(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            taps = [e for e in dev.events
                    if e[0] == "sh" and str(e[1]).startswith("input tap")]
            expect("H6(R5): step_14 设置 tap 锚定 btn_menu_settings 容器中心 (950,620)",
                   len(taps) == 1 and "950 620" in str(taps[0][1]), str(taps))
            expect("H6(R5): step_14 面板行全命中 → settings_panel PASS + menu_vod_form PASS（rid 口径）",
                   aids.get("settings_panel") == "PASS"
                   and aids.get("menu_vod_form") == "PASS", str(sorted(aids.items())))
            rnd.close()

        # ---- P0：设置面板官方 5 行（移除多余「自动播放」行）回归 ----
        def _run_step14_panel(panel_xml):
            with tempfile.TemporaryDirectory() as td:
                dev = FakeDev()
                dev.fg = PKG + "/.PlayerActivity"
                # P0 dump 消费序：14-preview-check（playing_x）/ 14-menu / 14-panel
                dev.uidump_responses = [playing_x.encode(), menu_vod_x.encode(),
                                        panel_xml.encode()]
                rnd = Round(td, dev)
                rnd.geometry = (1280, 720, 1.25)
                rnd.crash_channel_ok = False
                step_14(rnd)
                aids = {a["id"]: a for a in rnd.steps[0]["assertions"]}
                rnd.close()
                return aids

        legacy_panel14 = ("<hierarchy>"
                          "<node text='设置' bounds='[960,40][1060,70]'/>"
                          "<node text='播放方式' bounds='[960,80][1100,110]'/>"
                          "<node text='弹幕设置' bounds='[960,120][1100,150]'/>"
                          "<node text='自动播放' bounds='[960,160][1100,190]'/>"
                          "</hierarchy>")
        a14 = _run_step14_panel(legacy_panel14).get("settings_panel", {})
        expect("P0: step_14 旧三行夹具（含已移除「自动播放」、缺官方行）→ settings_panel FAIL",
               a14.get("verdict") == "FAIL"
               and "线路" in a14.get("detail", "")
               and "全屏长按" in a14.get("detail", "")
               and "自动播放" in a14.get("detail", "")
               and a14.get("expected") == "|".join(SETTINGS_PANEL_OFFICIAL_ROWS),
               str(a14))

        official_plus_autoplay14 = ("<hierarchy>"
                                    "<node text='播放方式' bounds='[960,80][1100,110]'/>"
                                    "<node text='弹幕设置' bounds='[960,120][1100,150]'/>"
                                    "<node text='线路' bounds='[960,160][1100,190]'/>"
                                    "<node text='全屏长按【OK】效果' bounds='[960,200][1160,230]'/>"
                                    "<node text='更多' bounds='[960,240][1100,270]'/>"
                                    "<node text='自动播放' bounds='[960,280][1100,310]'/>"
                                    "</hierarchy>")
        a14 = _run_step14_panel(official_plus_autoplay14).get("settings_panel", {})
        expect("P0: step_14 官方 5 行 + 多余「自动播放」行 → settings_panel FAIL（多余行不容忍）",
               a14.get("verdict") == "FAIL"
               and "自动播放" in a14.get("detail", "")
               and "extra=自动播放" in a14.get("actual", ""),
               str(a14))

        missing_one14 = ("<hierarchy>"
                         "<node text='播放方式' bounds='[960,80][1100,110]'/>"
                         "<node text='弹幕设置' bounds='[960,120][1100,150]'/>"
                         "<node text='线路' bounds='[960,160][1100,190]'/>"
                         "<node text='全屏长按【OK】效果' bounds='[960,200][1160,230]'/>"
                         "</hierarchy>")
        a14 = _run_step14_panel(missing_one14).get("settings_panel", {})
        expect("P0: step_14 缺官方「更多」行 → settings_panel FAIL",
               a14.get("verdict") == "FAIL" and "更多" in a14.get("detail", ""),
               str(a14))

        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.fg = PKG + "/.PlayerActivity"
            # 菜单可见（btn_menu_quality rid）但无 btn_menu_settings；标题含「设置」
            # 文案——旧 find_anchor(整页文案) 会 tap 标题节点；rid 锚点下无锚点
            menu_nosettings14 = ("<hierarchy>"
                                 "<node text='设置中心：完全指南' bounds='[20,20][900,60]'/>"
                                 "<node resource-id='com.wintersold1er.bilitv:id/bottom_bar' bounds='[0,500][1280,720]'>"
                                 "<node resource-id='com.wintersold1er.bilitv:id/btn_menu_quality' bounds='[300,600][420,640]'>"
                                 "<node text='720P 高清' resource-id='com.wintersold1er.bilitv:id/tv_menu_quality_label' bounds='[310,605][410,635]'/>"
                                 "</node>"
                                 "</node></hierarchy>")
            # P0 dump 消费序：14-preview-check（playing_x）/ 14-menu
            dev.uidump_responses = [playing_x.encode(), menu_nosettings14.encode()]
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = False
            step_14(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            taps = [e for e in dev.events
                    if e[0] == "sh" and str(e[1]).startswith("input tap")]
            expect("H6(R5): step_14 无 btn_menu_settings rid（标题含「设置」文案）→ 不 tap 标题、settings_panel UNVERIFIED",
                   not taps and aids.get("settings_panel") == "UNVERIFIED",
                   f"taps={taps} aids={sorted(aids.items())}")
            expect("H6(R5): step_14 形态 rid 缺失（无 vod/live 项）→ menu_vod_form UNVERIFIED",
                   aids.get("menu_vod_form") == "UNVERIFIED", str(sorted(aids.items())))
            rnd.close()
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.fg = PKG + "/.MainActivity"   # CENTER 无效：未达播放器
            dev.uidump_responses = [nodlg12.encode(), nodlg12.encode()]
            # dump 消费序：13-not-player / 收尾 ensure_home exitdlg
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = False
            step_13(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("H3: step_13 未达播放器 → nav_player_menu UNVERIFIED（菜单断言不执行）",
                   aids.get("nav_player_menu") == "UNVERIFIED"
                   and "menu_items" not in aids, str(sorted(aids)))
            rnd.close()

        # ---- step_26 danmaku-more：901「弹幕开关」二级面板 ----
        # 面板行 helper 直接判别（标题排除/行序/值/hint 提取）
        _more_unit_x = ("<hierarchy>"
                        "<node text='更多' bounds='[905,50][975,78]'/>"
                        "<node text='进度显示' bounds='[905,108][975,136]'/>"
                        "<node text='开启' bounds='[975,108][1170,136]'/>"
                        "<node text='弹幕开关' bounds='[905,175][975,203]'/>"
                        "<node text='开启' bounds='[975,175][1170,203]'/>"
                        "<node text='视频信息' bounds='[905,243][975,271]'/>"
                        "</hierarchy>")
        _rows_u = _panel_rows(ET.fromstring(_more_unit_x), 1280, 720)
        expect("step26 _panel_rows: 标题排除 + 901 第二位/首行 906 + 值提取",
               [r["label"] for r in _rows_u] == ["进度显示", "弹幕开关", "视频信息"]
               and _rows_u[1]["value"] == "开启"
               and _rows_u[1]["bounds"] == (905, 175, 1170, 203), str(_rows_u))
        expect("step26 _hint_text: 无 hint 节点 → None；有节点 → 文案",
               _hint_text(ET.fromstring(_more_unit_x)) is None
               and _hint_text(ET.fromstring(
                   "<hierarchy><node text='弹幕已关' resource-id='p:id/tv_player_hint' "
                   "bounds='[500,600][780,640]'/></hierarchy>")) == "弹幕已关")

        def _row26(label, top, value=""):
            v = (f"<node text='{value}' bounds='[975,{top}][1170,{top + 28}]'/>" if value else "")
            return (f"<node text='{label}' bounds='[905,{top}][975,{top + 28}]'/>{v}")

        # 真实结构夹具（round-036 901-settings.xml / 901-more-try1.xml 等价）：
        # 面板打开时 bottom_bar/btn_menu_* 菜单 rid 仍在场（_menu_visible 恒真），
        # 屏下 HUD 污染行「分享」[713,554]、时间 [1099,623]/[1156,623] 亦在场。
        # 旧纯手写节点无菜单 rid 的夹具掩盖了「tap 后 _menu_visible 门控恒真」
        # 与 _panel_rows 阈值过宽两缺陷——现全部 step_26 夹具带此 HUD，回归
        # 证明：含菜单 rid 时仍凭 _panel_rows 进二级、污染行不聚成伪行。
        _hud26 = ("<node resource-id='com.wintersold1er.bilitv:id/bottom_bar' bounds='[0,0][1280,720]'>"
                  "<node resource-id='com.wintersold1er.bilitv:id/player_icon_row' bounds='[60,410][398,458]'/>"
                  "<node resource-id='com.wintersold1er.bilitv:id/player_menu_row' bounds='[60,545][778,593]'>"
                  "<node resource-id='com.wintersold1er.bilitv:id/btn_menu_danmaku' bounds='[60,545][178,593]'>"
                  "<node text='开启' resource-id='com.wintersold1er.bilitv:id/tv_menu_dm_label' "
                  "bounds='[113,554][150,583]'/></node>"
                  "<node resource-id='com.wintersold1er.bilitv:id/btn_menu_share' bounds='[685,545][778,593]'>"
                  "<node text='分享' bounds='[713,554][750,583]'/></node></node>"
                  "<node resource-id='com.wintersold1er.bilitv:id/player_menu_row2' bounds='[60,613][649,660]'>"
                  "<node resource-id='com.wintersold1er.bilitv:id/btn_menu_settings' bounds='[510,613][629,660]'>"
                  "<node text='设置' bounds='[564,621][601,650]'/></node></node>"
                  "<node text='00:16' resource-id='com.wintersold1er.bilitv:id/tv_time_current' "
                  "bounds='[1099,623][1151,649]'/>"
                  "<node text='/02:03' resource-id='com.wintersold1er.bilitv:id/tv_time_total' "
                  "bounds='[1156,623][1220,649]'/>"
                  "<node text='幼年糖果vs幼年头鸽，2016奥地利公开赛男单1/64决赛，雨果4:2王楚钦。' "
                  "resource-id='com.wintersold1er.bilitv:id/tv_player_title' bounds='[48,29][628,66]'/>"
                  "</node>")

        def _more_x26(danmaku_value, hint=None, omit_danmaku=False):
            rows = _row26("进度显示", 108, "开启")
            if not omit_danmaku:
                rows += _row26("弹幕开关", 175, danmaku_value)
            rows += (_row26("视频信息", 243) + _row26("问题反馈", 310)
                     + _row26("镜像播放", 378, "关闭")
                     + _row26("在线人数显示", 445, "开启"))
            hint_n = (f"<node text='{hint}' resource-id='com.wintersold1er.bilitv:id/tv_player_hint' "
                      f"bounds='[500,600][780,640]'/>" if hint else "")
            return ("<hierarchy>" + _hud26 + "<node text='更多' bounds='[885,50][930,88]'/>"
                    + rows + hint_n + "</hierarchy>")

        _primary26 = ("<hierarchy>" + _hud26 + "<node text='设置' bounds='[885,50][930,88]'/>"
                      + _row26("播放方式", 108, "单集播放") + _row26("弹幕设置", 175)
                      + _row26("线路", 243, "主线路") + _row26("全屏长按【OK】效果", 310, "一键三连")
                      + _row26("更多", 378) + "</hierarchy>")
        # _panel_rows 污染回归：含菜单 rid + HUD 污染行时，一级/二级行序干净
        _rows_p26 = _panel_rows(ET.fromstring(_primary26), 1280, 720)
        expect("step26 _panel_rows(真实 HUD 夹具): 菜单 rid/HUD 污染行排除 + 一级行序",
               [r["label"] for r in _rows_p26]
               == ["播放方式", "弹幕设置", "线路", "全屏长按【OK】效果", "更多"]
               and _menu_visible(ET.fromstring(_primary26)), str(_rows_p26))
        _rows_m26 = _panel_rows(ET.fromstring(_more_x26("开启")), 1280, 720)
        expect("step26 _panel_rows(真实 HUD 夹具): 二级行序 + 901 第二位 + 菜单 rid 在场",
               [r["label"] for r in _rows_m26]
               == ["进度显示", "弹幕开关", "视频信息", "问题反馈", "镜像播放", "在线人数显示"]
               and _rows_m26[1]["value"] == "开启"
               and _menu_visible(ET.fromstring(_more_x26("开启"))), str(_rows_m26))

        def _run_step26(uidumps, logcat=None):
            with tempfile.TemporaryDirectory() as td:
                dev = FakeDev()
                dev.fg = PKG + "/.PlayerActivity"
                if logcat is not None:
                    # logcat -d 注入（hint 兜底用例）；logcat -c 仍返回空串。
                    dev.sh_map.append(("logcat -d", logcat))
                dev.uidump_responses = [u.encode() for u in uidumps]
                _backs = {"n": 0}

                def _on_key26(code, count):
                    if code == 4:
                        _backs["n"] += 1
                        if _backs["n"] >= 4:
                            dev.fg = PKG + "/.MainActivity"

                dev.on_key = _on_key26
                rnd = Round(td, dev)
                rnd.geometry = (1280, 720, 1.25)
                rnd.crash_channel_ok = False
                step_26(rnd)
                aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
                verdict = rnd.steps[0]["verdict"]
                rnd.close()
                return aids, verdict, dev

        # D-pad 开面板导航夹具（round-037 诊断 §4）：focused="true" 落在给定
        # rid 上——DOWN 序列：首行 btn_menu_danmaku（非 ROW2）→ ROW2
        # btn_menu_next；RIGHT 序列：quality → speed → btn_menu_settings。
        def _focus26(rid):
            return ("<hierarchy>"
                    "<node resource-id='com.wintersold1er.bilitv:id/bottom_bar' "
                    "bounds='[0,500][1280,720]'>"
                    f"<node resource-id='com.wintersold1er.bilitv:id/{rid}' "
                    f"bounds='[60,600][180,640]' focused='true'>"
                    f"<node text='{rid}' bounds='[70,605][170,635]'/></node>"
                    "</node></hierarchy>")

        _nav26 = [_focus26("btn_menu_danmaku"), _focus26("btn_menu_next"),
                  _focus26("btn_menu_quality"), _focus26("btn_menu_speed"),
                  _focus26("btn_menu_settings")]

        def _with_nav26(*after_nav):
            """菜单 dump 后插入标准 D-pad 导航 dump 序列，再接面板/二级 dump。"""
            return [playing_x, menu_vod_x, *_nav26, *after_nav]

        def _key26_count(dev, code):
            return len([e for e in dev.events if e[0] == "sh"
                        and str(e[1]) == f"input keyevent {code}"])

        _ids26_selftest = ("danmaku_more_row", "danmaku_more_toggle",
                           "danmaku_more_hint", "danmaku_more_restore",
                           "danmaku_more_back")
        # 正常路径：初始 开启 → 切换 关闭 + hint 弹幕已关 → 切回 开启
        aids26, verdict26, dev26 = _run_step26(
            _with_nav26(_primary26, _more_x26("开启"),
                        _more_x26("关闭", hint="弹幕已关"), _more_x26("开启")))
        expect("step26 正常路径（初始开启）: row/toggle/hint/restore/back 全 PASS",
               aids26.get("danmaku_more_row") == "PASS"
               and aids26.get("danmaku_more_toggle") == "PASS"
               and aids26.get("danmaku_more_hint") == "PASS"
               and aids26.get("danmaku_more_restore") == "PASS"
               and aids26.get("danmaku_more_back") == "PASS", str(sorted(aids26.items())))
        expect("step26 正常路径: 五个 901 断言全 PASS + 截图已发"
               "（整步 verdict 含 no_new_crash UNVERIFIED 属 crash_channel_ok=False 口径）",
               all(aids26.get(k) == "PASS" for k in _ids26_selftest)
               and any(e[0] == "screencap" for e in dev26.events), str(verdict26))
        expect("step26 D-pad 导航: DOWN×2 落 ROW2 + RIGHT×3 落 btn_menu_settings "
               "+ CENTER×5（入口/导航/更多/切换/切回），无 tap 开面板"
               "（DOWN 总数含 _open_menu_and_dump 唤出 1 发）",
               _key26_count(dev26, 20) == 8
               and _key26_count(dev26, 22) == 3
               and _key26_count(dev26, 23) == 5
               and not any(str(e[1]).startswith("input tap")
                           for e in dev26.events if e[0] == "sh"),
               f"DOWN={_key26_count(dev26, 20)} RIGHT={_key26_count(dev26, 22)} "
               f"CENTER={_key26_count(dev26, 23)} "
               f"taps={[e for e in dev26.events if e[0]=='sh' and str(e[1]).startswith('input tap')]}")
        # 正常路径（反向）：初始 关闭 → 切换 开启 + hint 弹幕已开 → 切回 关闭
        aids26b, _, _ = _run_step26(
            _with_nav26(_primary26, _more_x26("关闭"),
                        _more_x26("开启", hint="弹幕已开"), _more_x26("关闭")))
        expect("step26 反向路径（初始关闭）: 翻转方向/hint/restore 不硬编码初始态",
               aids26b.get("danmaku_more_row") == "PASS"
               and aids26b.get("danmaku_more_toggle") == "PASS"
               and aids26b.get("danmaku_more_hint") == "PASS"
               and aids26b.get("danmaku_more_restore") == "PASS", str(sorted(aids26b.items())))
        # 负例：二级面板无 901 行 → FAIL（非 UNVERIFIED），且不发切换 CENTER
        aids26c, _, dev26c = _run_step26(
            _with_nav26(_primary26, _more_x26("开启", omit_danmaku=True)))
        expect("step26 负例 无 901 行: danmaku_more_row FAIL + 下游 UNVERIFIED",
               aids26c.get("danmaku_more_row") == "FAIL"
               and aids26c.get("danmaku_more_toggle") == "UNVERIFIED"
               and aids26c.get("danmaku_more_restore") == "UNVERIFIED",
               str(sorted(aids26c.items())))
        expect("step26 负例 无 901 行: 仅入口/导航/更多 CENTER 三发（不切换）",
               _key26_count(dev26c, 23) == 3,
               str([e for e in dev26c.events if e[0] == "sh" and "keyevent" in str(e[1])]))
        # 负例：切换后行值未翻转 → toggle FAIL，不再盲发切回 CENTER
        aids26d, _, dev26d = _run_step26(
            _with_nav26(_primary26, _more_x26("开启"),
                        _more_x26("开启", hint="弹幕已关")))
        expect("step26 负例 切换无翻转: danmaku_more_toggle FAIL + restore UNVERIFIED",
               aids26d.get("danmaku_more_row") == "PASS"
               and aids26d.get("danmaku_more_toggle") == "FAIL"
               and aids26d.get("danmaku_more_restore") == "UNVERIFIED",
               str(sorted(aids26d.items())))
        expect("step26 负例 切换无翻转: CENTER 恰四发（入口/导航/更多/切换），无切回 CENTER",
               _key26_count(dev26d, 23) == 4,
               str([e for e in dev26d.events if e[0] == "sh" and "keyevent" in str(e[1])]))
        expect("step26 负例 切换无翻转但有 hint: hint 不 PASS（与翻转脱钩，UNVERIFIED）",
               aids26d.get("danmaku_more_hint") == "UNVERIFIED",
               str(sorted(aids26d.items())))
        # 回归（reviewer-019 致命项）：一级/二级夹具含 bottom_bar/btn_menu_*
        # 菜单 rid（_menu_visible 恒真）时仍进二级——正常路径全 PASS 已证；
        # 进二级重试：首发 DOWN×idx+CENTER 后仍一级，整组重发后进二级
        aids26f, _, dev26f = _run_step26(
            _with_nav26(_primary26, _primary26, _more_x26("开启"),
                        _more_x26("关闭", hint="弹幕已关"), _more_x26("开启")))
        expect("step26 重试进二级（首发仍一级，整组重发 DOWN×idx+CENTER）: 五项全 PASS",
               all(aids26f.get(k) == "PASS" for k in _ids26_selftest),
               str(sorted(aids26f.items())))
        expect("step26 重试进二级: CENTER 恰六发（入口/导航/首发/重试/切换/切回）",
               _key26_count(dev26f, 23) == 6,
               str([e for e in dev26f.events if e[0] == "sh" and "keyevent" in str(e[1])]))
        # 未打开分支保留：无面板行（仅菜单 rid/HUD）才判面板未打开 → 全 UNVERIFIED
        aids26g, _, _ = _run_step26(
            _with_nav26("<hierarchy>" + _hud26 + "</hierarchy>"))
        expect("step26 面板未打开（无面板行 + 菜单 rid 在场）: 五项 UNVERIFIED",
               all(aids26g.get(k) == "UNVERIFIED" for k in _ids26_selftest),
               str(sorted(aids26g.items())))
        # 负例：行值翻转但 6 次 dump（首 dump + 轮询 5 次）全无 hint →
        # hint UNVERIFIED（时序敏感，不假 PASS），其余 PASS
        aids26e, _, _ = _run_step26(
            _with_nav26(_primary26, _more_x26("开启"),
                        *([_more_x26("关闭")] * 6), _more_x26("开启")))
        expect("step26 负例 hint 轮询耗尽全缺失: toggle/restore PASS + hint UNVERIFIED",
               aids26e.get("danmaku_more_toggle") == "PASS"
               and aids26e.get("danmaku_more_hint") == "UNVERIFIED"
               and aids26e.get("danmaku_more_restore") == "PASS",
               str(sorted(aids26e.items())))
        # hint 轮询：首 dump 无 hint、次 dump 命中方向一致 hint → hint PASS
        aids26k, _, _ = _run_step26(
            _with_nav26(_primary26, _more_x26("开启"),
                        _more_x26("关闭"), _more_x26("关闭", hint="弹幕已关"),
                        _more_x26("开启")))
        expect("step26 hint 轮询首 dump 无 hint 次 dump 命中: row/toggle/hint/restore/back 全 PASS",
               all(aids26k.get(k) == "PASS" for k in _ids26_selftest),
               str(sorted(aids26k.items())))
        # hint 轮询反向耗尽：初始关闭 → 6 次 dump 全无 hint → hint UNVERIFIED
        aids26l, _, _ = _run_step26(
            _with_nav26(_primary26, _more_x26("关闭"),
                        *([_more_x26("开启")] * 6), _more_x26("关闭")))
        expect("step26 反向 hint 轮询耗尽全缺失: toggle/restore PASS + hint UNVERIFIED",
               aids26l.get("danmaku_more_toggle") == "PASS"
               and aids26l.get("danmaku_more_hint") == "UNVERIFIED"
               and aids26l.get("danmaku_more_restore") == "PASS",
               str(sorted(aids26l.items())))
        # logcat 兜底纯函数：TAG 精确 + 末条方向 + 历史条目不作证
        _lc_off = ("12-24 05:35:08.400  2822  2822 I BiliTV.Player: "
                   "danmaku toggled: off\n")
        _lc_on_live = ("12-24 05:35:11.168 I/BiliTV.Player(2822): "
                       "danmaku toggled: on (live)\n")
        expect("step26 _danmaku_toggled_states: 两种 logcat 形态解析 + 其它 tag/日志排除",
               _danmaku_toggled_states(_lc_off + _lc_on_live) == ["off", "on"]
               and _danmaku_toggled_states(
                   "12-24 05:35:08.400 I BiliTV.Api: danmaku toggled: off\n"
                   "12-24 05:35:08.401 I BiliTV.Player: menu shown\n") == []
               and _danmaku_toggled_states("") == [])
        expect("step26 _danmaku_logcat_match: 方向一致命中（开启→关闭 off / 关闭→开启 on）",
               _danmaku_logcat_match(_lc_off, "开启", "关闭") == (True, "off")
               and _danmaku_logcat_match(_lc_on_live, "关闭", "开启") == (True, "on"))
        expect("step26 _danmaku_logcat_match: 方向相反/无条目/未翻转 → 不命中",
               _danmaku_logcat_match(_lc_on_live, "开启", "关闭") == (False, "on")
               and _danmaku_logcat_match("", "开启", "关闭") == (False, None)
               and _danmaku_logcat_match(_lc_off, "关闭", "关闭") == (False, None))
        expect("step26 _danmaku_logcat_match: 仅末条作证（历史 off 后末条 on ≠ 关闭翻转）",
               _danmaku_logcat_match(_lc_off + _lc_on_live, "开启", "关闭") == (False, "on"))
        # logcat 兜底集成：dump 轮询 6 次全无 hint，但 logcat 末条方向一致 → PASS
        aids26m, _, dev26m = _run_step26(
            _with_nav26(_primary26, _more_x26("开启"),
                        *([_more_x26("关闭")] * 6), _more_x26("开启")),
            logcat=_lc_off)
        expect("step26 logcat 兜底（开启→关闭 off）: dump 全 miss + logcat 方向一致 → hint PASS",
               aids26m.get("danmaku_more_toggle") == "PASS"
               and aids26m.get("danmaku_more_hint") == "PASS"
               and aids26m.get("danmaku_more_restore") == "PASS"
               and any("logcat -c" in str(e[1]) for e in dev26m.events
                       if e[0] == "sh"), str(sorted(aids26m.items())))
        _clear_idx26m = next((i for i, e in enumerate(dev26m.events)
                              if e[0] == "sh" and str(e[1]) == "logcat -c"), -1)
        _next_key26m = next((str(e[1]) for e in dev26m.events[_clear_idx26m + 1:]
                             if e[0] == "sh" and "input keyevent" in str(e[1])),
                            "") if _clear_idx26m >= 0 else ""
        expect("step26 logcat -c 清 buffer 在切换 CENTER 之前（首个后续 keyevent 为 CENTER）",
               _clear_idx26m >= 0 and _next_key26m == "input keyevent 23",
               f"clear_idx={_clear_idx26m} next_key={_next_key26m!r} "
               f"events={[e for e in dev26m.events if e[0] == 'sh' and ('logcat' in str(e[1]) or 'keyevent' in str(e[1]))]}")
        aids26n, _, _ = _run_step26(
            _with_nav26(_primary26, _more_x26("关闭"),
                        *([_more_x26("开启")] * 6), _more_x26("关闭")),
            logcat=_lc_on_live)
        expect("step26 logcat 兜底反向（关闭→开启 on (live)）: hint PASS",
               aids26n.get("danmaku_more_hint") == "PASS"
               and aids26n.get("danmaku_more_restore") == "PASS",
               str(sorted(aids26n.items())))
        # logcat 方向相反 → 仍 UNVERIFIED（不假 PASS）；logcat 无 toggled 条目 → UNVERIFIED
        aids26o, _, _ = _run_step26(
            _with_nav26(_primary26, _more_x26("开启"),
                        *([_more_x26("关闭")] * 6), _more_x26("开启")),
            logcat=_lc_on_live)
        expect("step26 logcat 兜底方向相反（开启→关闭却末条 on）: hint UNVERIFIED",
               aids26o.get("danmaku_more_toggle") == "PASS"
               and aids26o.get("danmaku_more_hint") == "UNVERIFIED"
               and aids26o.get("danmaku_more_restore") == "PASS",
               str(sorted(aids26o.items())))
        aids26p, _, _ = _run_step26(
            _with_nav26(_primary26, _more_x26("开启"),
                        *([_more_x26("关闭")] * 6), _more_x26("开启")),
            logcat="12-24 05:35:08.401 I BiliTV.Player: menu shown\n")
        expect("step26 logcat 兜底无 toggled 条目: hint UNVERIFIED",
               aids26p.get("danmaku_more_hint") == "UNVERIFIED"
               and aids26p.get("danmaku_more_restore") == "PASS",
               str(sorted(aids26p.items())))
        # D-pad 导航直达：首发 DOWN 即落 btn_menu_settings → RIGHT 零发进面板
        aids26h, _, dev26h = _run_step26(
            [playing_x, menu_vod_x, _focus26("btn_menu_settings"), _primary26,
             _more_x26("开启"), _more_x26("关闭", hint="弹幕已关"),
             _more_x26("开启")])
        expect("step26 导航直达 btn_menu_settings: 五项全 PASS 且 RIGHT 零发",
               all(aids26h.get(k) == "PASS" for k in _ids26_selftest)
               and _key26_count(dev26h, 22) == 0
               and _key26_count(dev26h, 20) == 7
               and _key26_count(dev26h, 23) == 5,
               f"{sorted(aids26h.items())} DOWN={_key26_count(dev26h, 20)} "
               f"RIGHT={_key26_count(dev26h, 22)} CENTER={_key26_count(dev26h, 23)}")
        # D-pad 导航失败：DOWN×6 始终未落 ROW2（首行焦点）→ RIGHT 首发
        # 仍非 ROW2 即停，全 UNVERIFIED 且不盲发导航 CENTER
        aids26i, _, dev26i = _run_step26(
            [playing_x, menu_vod_x]
            + [_focus26("btn_menu_danmaku")] * 7)
        expect("step26 导航 DOWN 未落 ROW2: 五项 UNVERIFIED + CENTER 仅入口一发",
               all(aids26i.get(k) == "UNVERIFIED" for k in _ids26_selftest)
               and _key26_count(dev26i, 20) == 7
               and _key26_count(dev26i, 22) == 1
               and _key26_count(dev26i, 23) == 1,
               f"{sorted(aids26i.items())} DOWN={_key26_count(dev26i, 20)} "
               f"RIGHT={_key26_count(dev26i, 22)} CENTER={_key26_count(dev26i, 23)}")
        # D-pad 导航失败：DOWN 落 ROW2 但 RIGHT×8 未落 btn_menu_settings
        aids26j, _, dev26j = _run_step26(
            [playing_x, menu_vod_x, _focus26("btn_menu_next")]
            + [_focus26("btn_menu_quality")] * 8)
        expect("step26 导航 RIGHT 未落 settings: 五项 UNVERIFIED + CENTER 仅入口一发",
               all(aids26j.get(k) == "UNVERIFIED" for k in _ids26_selftest)
               and _key26_count(dev26j, 20) == 2
               and _key26_count(dev26j, 22) == 8
               and _key26_count(dev26j, 23) == 1,
               f"{sorted(aids26j.items())} DOWN={_key26_count(dev26j, 20)} "
               f"RIGHT={_key26_count(dev26j, 22)} CENTER={_key26_count(dev26j, 23)}")

        # ---- P0：官方封面预览页（GM-038）适配：检测 → 起播 → 再断言 ----
        _pv_root = ET.fromstring(preview_x)
        expect("P0 preview: 真实 dump 锚点命中 preview_overlay/btn_preview_play/"
               "tv_preview_title/preview_cover",
               set(_preview_markers(_pv_root)) == {
                   "preview_overlay", "btn_preview_play",
                   "tv_preview_title", "preview_cover"},
               str(_preview_markers(_pv_root)))
        expect("P0 preview: 播放态（bottom_bar+btn_play_state desc 播放）不误判预览页",
               _preview_markers(ET.fromstring(playing_x)) == [],
               str(_preview_markers(ET.fromstring(playing_x))))
        expect("P0 preview: 标题含「播放方式」不误判（精确文本口径）",
               _preview_markers(ET.fromstring(
                   "<hierarchy><node text='播放方式' bounds='[0,0][10,10]'/></hierarchy>")) == [])
        expect("P0 preview: 无 rid 精确「播放」文本节点 → 兜底判预览",
               _preview_markers(ET.fromstring(
                   "<hierarchy><node text='播放' bounds='[60,605][208,645]'/></hierarchy>"))
               == ["text:播放"])
        expect("P0 preview: None root → 无锚点", _preview_markers(None) == [])
        expect("P0 preview: btn_preview_play bounds 中心 = (134,625)",
               _preview_play_target(_pv_root) == (134, 625),
               str(_preview_play_target(_pv_root)))
        expect("P0 preview: 仅 preview_cover（全屏封面）不误作点击目标",
               _preview_play_target(ET.fromstring(
                   "<hierarchy><node resource-id='com.wintersold1er.bilitv:id/preview_cover' "
                   "content-desc='播放' bounds='[0,0][1280,720]'/></hierarchy>")) is None)
        expect("P0 preview: 播放态 btn_play_state desc 播放不误作预览按钮目标",
               _preview_play_target(ET.fromstring(playing_x)) is None)
        expect("P0 preview: _playback_ready 预览锚点在场 → False",
               _playback_ready(_pv_root)[0] is False)
        expect("P0 preview: _playback_ready 控制条隐藏态（player 面锚点）→ True",
               _playback_ready(ET.fromstring(playing_plain_x))[0] is True)
        expect("P0 preview: 加载态（loading_scrim/tv_player_loading）→ _loading_markers True 且未起播",
               _loading_markers(ET.fromstring(preview_loading_x)) is True
               and _playback_ready(ET.fromstring(preview_loading_x))[0] is False)
        # P1-D4：全屏播放态内容含精确「播放」文本不得误判预览页/误作点击目标
        playing_play_text_x = ("<hierarchy>"
                               "<node resource-id='com.wintersold1er.bilitv:id/root_player' "
                               "bounds='[0,0][1280,720]'>"
                               "<node resource-id='com.wintersold1er.bilitv:id/player_view' "
                               "bounds='[0,0][1280,720]'/>"
                               "<node resource-id='com.wintersold1er.bilitv:id/bottom_bar' "
                               "bounds='[0,500][1280,720]'>"
                               "<node resource-id='com.wintersold1er.bilitv:id/btn_play_state' "
                               "content-desc='播放' bounds='[60,494][84,515]'/>"
                               "</node>"
                               "<node text='播放' bounds='[400,300][460,330]'/>"
                               "</node></hierarchy>")
        playing_plain_play_text_x = ("<hierarchy>"
                                     "<node resource-id='com.wintersold1er.bilitv:id/root_player' "
                                     "bounds='[0,0][1280,720]'>"
                                     "<node resource-id='com.wintersold1er.bilitv:id/player_view' "
                                     "bounds='[0,0][1280,720]'/>"
                                     "<node text='播放' bounds='[400,300][460,330]'/>"
                                     "</node></hierarchy>")
        expect("P1-D4: 全屏播放态（bottom_bar chrome + 内容文本「播放」）→ 不误判预览页",
               _preview_markers(ET.fromstring(playing_play_text_x)) == []
               and _preview_play_target(ET.fromstring(playing_play_text_x)) is None,
               str(_preview_markers(ET.fromstring(playing_play_text_x))))
        expect("P1-D4: 播放态控制条隐藏（仅 root_player/player_view + 内容文本「播放」）→ 不误判预览页",
               _preview_markers(ET.fromstring(playing_plain_play_text_x)) == []
               and _preview_play_target(ET.fromstring(playing_plain_play_text_x)) is None,
               str(_preview_markers(ET.fromstring(playing_plain_play_text_x))))

        # UGC 异步时序：首帧加载态 → 预览页异步上屏 → tap 起播 → 播放态
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.uidump_responses = [preview_loading_x.encode(), preview_x.encode(),
                                    playing_x.encode()]
            rnd = Round(td, dev)
            st, det = _dismiss_preview_if_needed(rnd, "pv0", timeout_s=2.0,
                                                 interval=0.5, attempts=2)
            taps = [e for e in dev.events
                    if e[0] == "sh" and str(e[1]).startswith("input tap")]
            dumps = [e for e in dev.events if e[0] == "uidump"]
            expect("P0 preview: 首帧加载态 → 观察窗等预览页上屏 → tap (134,625) → started",
                   st == "started" and len(taps) == 1
                   and taps[0][1] == "input tap 134 625" and len(dumps) == 3
                   and "triggers=1" in det and "polls=1" in det,
                   f"st={st} det={det} taps={taps} dumps={len(dumps)}")
            expect("P0 preview: 异步观察期 dump 留证（pv0-preview-detect1）",
                   (rnd.out / "dumps" / "pv0-preview-detect1.xml").exists())
            rnd.close()

        # 直进播放器（首帧加载 → 加载结束进入播放面，无预览页）→ not_preview 且不发键
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.uidump_responses = [preview_loading_x.encode(),
                                    playing_plain_x.encode()]
            rnd = Round(td, dev)
            st, det = _dismiss_preview_if_needed(rnd, "pv0b", timeout_s=2.0,
                                                 interval=0.5, attempts=2)
            sh_events = [e for e in dev.events if e[0] == "sh"]
            expect("P0 preview: 首帧加载 → 直进播放面就绪 → not_preview 且零按键",
                   st == "not_preview" and not sh_events and "detect_polls=1" in det,
                   f"st={st} det={det} sh={sh_events}")
            rnd.close()

        # 观察窗内一直加载且无预览页 → 按直进播放器兼容（不误记 timeout/不盲发键）
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.uidump_responses = [preview_loading_x.encode()] * 6
            rnd = Round(td, dev)
            st, det = _dismiss_preview_if_needed(rnd, "pv0c", timeout_s=1.0,
                                                 interval=0.5, attempts=2)
            sh_events = [e for e in dev.events if e[0] == "sh"]
            expect("P0 preview: 观察窗内持续加载无预览页 → not_preview（兼容直进，零按键）",
                   st == "not_preview" and not sh_events
                   and "loading=True" in det and "detect_polls=2" in det,
                   f"st={st} det={det} sh={sh_events}")
            rnd.close()

        # 首帧加载态后 dump 通道持续不可用 → 观察窗内不可证 → unknown（零盲键）
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.uidump_responses = [preview_loading_x.encode()] + [None] * 8
            rnd = Round(td, dev)
            st, det = _dismiss_preview_if_needed(rnd, "pv0e", timeout_s=1.0,
                                                 interval=0.5, attempts=2)
            sh_events = [e for e in dev.events if e[0] == "sh"]
            expect("P0 preview: 观察窗内 dump 持续不可用 → unknown（不假定直进、零按键）",
                   st == "unknown" and not sh_events
                   and "持续不可用" in det and "detect_polls=" in det,
                   f"st={st} det={det} sh={sh_events}")
            rnd.close()

        # 点预览播放后进入加载态（preview 消失但 loading 锚点仍在）→ 等加载消失才 started
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.uidump_responses = [preview_x.encode(), preview_loading_x.encode(),
                                    playing_x.encode()]
            rnd = Round(td, dev)
            st, det = _dismiss_preview_if_needed(rnd, "pv0d", timeout_s=3.0,
                                                 interval=0.5, attempts=2)
            expect("P0 preview: 预览起播后加载态不算就绪 → 轮询至播放面才 started",
                   st == "started" and "triggers=1" in det and "polls=2" in det
                   and "anchors=" in det,
                   f"st={st} det={det}")
            rnd.close()

        # 辅助函数：单击 btn_preview_play 起播 → 首次轮询见播放态即 started
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.uidump_responses = [preview_x.encode(), playing_x.encode()]
            rnd = Round(td, dev)
            st, det = _dismiss_preview_if_needed(rnd, "pv1", timeout_s=2.0,
                                                 interval=0.5, attempts=2)
            taps = [e for e in dev.events
                    if e[0] == "sh" and str(e[1]).startswith("input tap")]
            keys = [e for e in dev.events
                    if e[0] == "sh" and "keyevent" in str(e[1])]
            dumps = [e for e in dev.events if e[0] == "uidump"]
            expect("P0 preview: 预览态 → tap btn_preview_play 中心 (134,625)，轮询见播放态 → started",
                   st == "started" and len(taps) == 1
                   and taps[0][1] == "input tap 134 625" and not keys
                   and len(dumps) == 2 and "anchors=" in det,
                   f"st={st} det={det} taps={taps} keys={keys} dumps={len(dumps)}")
            expect("P0 preview: 检查/轮询 dump 证据落盘",
                   (rnd.out / "dumps" / "pv1-preview-check.xml").exists()
                   and (rnd.out / "dumps" / "pv1-preview-wait1.xml").exists())
            rnd.close()

        # 预览持续（首次 tap 未生效）→ 第 2 次 DPAD_CENTER 兜底 → 轮询见播放态 started
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.uidump_responses = [preview_x.encode(), preview_x.encode(),
                                    playing_x.encode()]
            rnd = Round(td, dev)
            st, det = _dismiss_preview_if_needed(rnd, "pv2", timeout_s=10.0,
                                                 interval=1.0, attempts=2)
            taps = [e for e in dev.events
                    if e[0] == "sh" and str(e[1]).startswith("input tap")]
            centers = [e for e in dev.events
                       if e[0] == "sh" and str(e[1]) == "input keyevent 23"]
            expect("P0 preview: 首次 tap 后仍预览 → 第 2 次 DPAD_CENTER 兜底并 started",
                   st == "started" and len(taps) == 1 and len(centers) == 1
                   and "triggers=2" in det and "polls=2" in det,
                   f"st={st} det={det} taps={taps} centers={centers}")
            rnd.close()

        # 仅 preview_overlay 锚点、无 btn_preview_play 坐标 → 直接 DPAD_CENTER（不盲 tap）
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            preview_no_btn_x = ("<hierarchy>"
                                "<node resource-id='com.wintersold1er.bilitv:id/preview_overlay' "
                                "bounds='[0,0][1280,720]'>"
                                "<node resource-id='com.wintersold1er.bilitv:id/tv_preview_title' "
                                "text='某 VOD 标题' bounds='[60,470][640,510]'/>"
                                "</node></hierarchy>")
            dev.uidump_responses = [preview_no_btn_x.encode(), playing_x.encode()]
            rnd = Round(td, dev)
            st, det = _dismiss_preview_if_needed(rnd, "pv3", timeout_s=2.0,
                                                 interval=0.5, attempts=2)
            taps = [e for e in dev.events
                    if e[0] == "sh" and str(e[1]).startswith("input tap")]
            centers = [e for e in dev.events
                       if e[0] == "sh" and str(e[1]) == "input keyevent 23"]
            expect("P0 preview: 无 btn_preview_play 坐标 → DPAD_CENTER 起播（不盲 tap）→ started",
                   st == "started" and not taps and len(centers) == 1,
                   f"st={st} det={det} taps={taps} centers={centers}")
            rnd.close()

        # P1-D2：轮询 dump 失败（None）不得沿用陈旧 last_root 盲发 DPAD_CENTER——
        # 首次 tap 后轮询失败（两轮重试均 None），随后 dump 显示已起播：修复前会在
        # 失败轮后按陈旧预览根补发 DPAD_CENTER，若视频已起播会把视频暂停。
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.uidump_responses = [preview_x.encode(), None, None, playing_x.encode()]
            rnd = Round(td, dev)
            st, det = _dismiss_preview_if_needed(rnd, "pv-stale", timeout_s=10.0,
                                                 interval=0.5, attempts=2)
            taps = [e for e in dev.events
                    if e[0] == "sh" and str(e[1]).startswith("input tap")]
            centers = [e for e in dev.events
                       if e[0] == "sh" and str(e[1]) == "input keyevent 23"]
            expect("P1-D2: 轮询 dump 失败（None）→ 置陈旧态，不盲发 DPAD_CENTER，后续起播 started",
                   st == "started" and len(taps) == 1 and not centers
                   and "triggers=1" in det,
                   f"st={st} det={det} taps={taps} centers={centers}")
            rnd.close()

        # P1-D2 正向：失败轮后重新获得新鲜预览 dump → 仍允许重试（门控不误杀重试）
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.uidump_responses = [preview_x.encode(), preview_x.encode(),
                                    None, None, preview_x.encode(), playing_x.encode()]
            rnd = Round(td, dev)
            st, det = _dismiss_preview_if_needed(rnd, "pv-stale2", timeout_s=10.0,
                                                 interval=0.5, attempts=3)
            taps = [e for e in dev.events
                    if e[0] == "sh" and str(e[1]).startswith("input tap")]
            centers = [e for e in dev.events
                       if e[0] == "sh" and str(e[1]) == "input keyevent 23"]
            ev = list(dev.events)
            uid_pos = [i for i, e in enumerate(ev) if e[0] == "uidump"]
            center_pos = [i for i, e in enumerate(ev)
                          if e[0] == "sh" and e[1] == "input keyevent 23"]
            expect("P1-D2 正向: dump 失败轮不触发，新成功预览 dump 后重试仍生效（triggers=3）",
                   st == "started" and len(taps) == 1 and len(centers) == 2
                   and "triggers=3" in det,
                   f"st={st} det={det} taps={taps} centers={centers}")
            expect("P1-D2 正向: 重试键在失败轮之后的新鲜预览 dump 之后发出（非盲发）",
                   len(center_pos) == 2 and len(uid_pos) >= 6
                   and center_pos[1] > uid_pos[4] and center_pos[1] < uid_pos[5],
                   f"centers={center_pos} uids={uid_pos}")
            rnd.close()

        # 预览一直不消失（如起播失败）→ 触发次数上限 + 超时返回 timeout（有界）
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.uidump_responses = [preview_x.encode()] * 8
            rnd = Round(td, dev)
            st, det = _dismiss_preview_if_needed(rnd, "pv4", timeout_s=3.0,
                                                 interval=1.0, attempts=2)
            taps = [e for e in dev.events
                    if e[0] == "sh" and str(e[1]).startswith("input tap")]
            centers = [e for e in dev.events
                       if e[0] == "sh" and str(e[1]) == "input keyevent 23"]
            dumps = [e for e in dev.events if e[0] == "uidump"]
            expect("P0 preview: 预览持续 → timeout（触发 2 次上限=1 tap + 1 DPAD_CENTER，轮询有界）",
                   st == "timeout" and len(taps) == 1 and len(centers) == 1
                   and len(dumps) == 4 and "仍处预览页" in det and "触发 2 次" in det,
                   f"st={st} det={det} taps={taps} centers={centers} dumps={len(dumps)}")
            rnd.close()

        # 初始检查 dump 不可用 → unknown 且零按键（避免播放态误触播/暂）
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.uidump_responses = [None, None]
            rnd = Round(td, dev)
            st, det = _dismiss_preview_if_needed(rnd, "pv5", timeout_s=2.0,
                                                 interval=0.5, attempts=2)
            sh_events = [e for e in dev.events if e[0] == "sh"]
            expect("P0 preview: 初始 dump 不可用 → unknown 且零按键（不盲发 OK/tap）",
                   st == "unknown" and not sh_events and "dump 通道不可用" in det,
                   f"st={st} det={det} sh={sh_events}")
            rnd.close()

        # 参数校验：非法 timeout/interval/attempts 显式 RoundError（不静默放行）
        for bad_kw, bad_val in (("timeout_s", 0), ("interval", -1),
                                ("attempts", 0), ("attempts", 11)):
            with tempfile.TemporaryDirectory() as td:
                _r = Round(td, FakeDev())
                try:
                    _dismiss_preview_if_needed(_r, "pvbad", **{bad_kw: bad_val})
                    expect(f"P0 preview: 非法 {bad_kw}={bad_val} → RoundError（拒绝执行）", False)
                except RoundError:
                    expect(f"P0 preview: 非法 {bad_kw}={bad_val} → RoundError（拒绝执行）", True)
                finally:
                    _r.close()

        # 集成：step_12 预览页 → 起播后再做画面/形态断言
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.fg = PKG + "/.PlayerActivity"
            # 真实 UGC 时序：12-home / 首帧 loading → 异步 showPreview →
            # tap 起播后 playing / 菜单探针
            dev.uidump_responses = [nodlg12.encode(), preview_loading_x.encode(),
                                    preview_x.encode(), playing_x.encode(),
                                    menu_vod_x.encode()]
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = False
            step_12(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            taps = [e for e in dev.events
                    if e[0] == "sh" and str(e[1]).startswith("input tap")]
            ev_sh = [e[1] for e in dev.events if e[0] == "sh"]
            expect("P0 preview: step_12 预览页 → tap btn_preview_play(134,625) 起播后画面/形态断言 PASS",
                   aids.get("playback_screens") == "PASS"
                   and aids.get("content_type_vod_form") == "PASS"
                   and len(taps) == 1 and taps[0][1] == "input tap 134 625",
                   f"aids={sorted(aids.items())} taps={taps}")
            try:
                order_ok = (ev_sh.index("input tap 134 625")
                            < ev_sh.index("input keyevent 20"))
            except ValueError:
                order_ok = False
            expect("P0 preview: step_12 起播 tap 先于菜单探针 DPAD_DOWN", order_ok, str(ev_sh))
            expect("P0 preview: step_12 异步加载→预览页观察 dump 留证（12-preview-detect1）",
                   (rnd.out / "dumps" / "12-preview-detect1.xml").exists())
            rnd.close()

        # 集成：step_12 预览页起播超时 → 显式 UNVERIFIED（不硬跑断言）
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.fg = PKG + "/.PlayerActivity"
            dev.uidump_responses = ([nodlg12.encode(), preview_x.encode()]
                                    + [preview_x.encode()] * 40)
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = False
            step_12(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            details = {a["id"]: a["detail"] for a in rnd.steps[0]["assertions"]}
            downs = [e for e in dev.events
                     if e[0] == "sh" and str(e[1]) == "input keyevent 20"]
            expect("P0 preview: step_12 预览页起播超时 → playback_screens/content_type_vod_form UNVERIFIED",
                   aids.get("playback_screens") == "UNVERIFIED"
                   and aids.get("content_type_vod_form") == "UNVERIFIED"
                   and "封面预览页未能确认起播" in details.get("playback_screens", "")
                   and "timeout" in details.get("playback_screens", ""),
                   f"aids={sorted(aids.items())} detail={details.get('playback_screens')}")
            expect("P0 preview: step_12 预览页起播超时 → 不发菜单 DPAD_DOWN、留证 12-preview-fail",
                   not downs and (rnd.out / "dumps" / "12-preview-fail.xml").exists(),
                   f"downs={downs}")
            rnd.close()

        # 集成：step_13 预览页 → tap 起播 → 菜单断言 PASS
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.fg = PKG + "/.PlayerActivity"
            dev.uidump_responses = [preview_x.encode(), playing_x.encode(),
                                    menu_vod_x.encode()]
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = False
            step_13(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            taps = [e for e in dev.events
                    if e[0] == "sh" and str(e[1]).startswith("input tap")]
            ev_sh = [e[1] for e in dev.events if e[0] == "sh"]
            try:
                order_ok = (ev_sh.index("input tap 134 625")
                            < ev_sh.index("input keyevent 20"))
            except ValueError:
                order_ok = False
            expect("P0 preview: step_13 预览页 → tap 起播后 OSD 菜单断言 PASS",
                   aids.get("menu_items") == "PASS"
                   and aids.get("menu_vod_form") == "PASS"
                   and len(taps) == 1 and order_ok,
                   f"aids={sorted(aids.items())} taps={taps} sh={ev_sh}")
            rnd.close()

        # 集成：step_14 预览页 → tap 起播 → 设置面板 5 行断言 PASS
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.fg = PKG + "/.PlayerActivity"
            dev.uidump_responses = [preview_x.encode(), playing_x.encode(),
                                    menu_vod_x.encode(), panel14.encode()]
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = False
            step_14(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            taps = [e for e in dev.events
                    if e[0] == "sh" and str(e[1]).startswith("input tap")]
            expect("P0 preview: step_14 预览页 → 预览起播 tap 后再 tap 设置并断言 5 行 PASS",
                   aids.get("settings_panel") == "PASS"
                   and aids.get("menu_vod_form") == "PASS"
                   and len(taps) == 2
                   and taps[0][1] == "input tap 134 625"
                   and taps[1][1] == "input tap 950 620",
                   f"aids={sorted(aids.items())} taps={taps}")
            rnd.close()

        # 集成：step_13 预览页起播超时 → nav_player_menu UNVERIFIED，不误发菜单键
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.fg = PKG + "/.PlayerActivity"
            dev.uidump_responses = [preview_x.encode()] + [preview_x.encode()] * 30
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = False
            step_13(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            details = {a["id"]: a["detail"] for a in rnd.steps[0]["assertions"]}
            downs = [e for e in dev.events
                     if e[0] == "sh" and str(e[1]) == "input keyevent 20"]
            expect("P0 preview: step_13 预览页起播超时 → nav_player_menu UNVERIFIED 且菜单断言未执行",
                   aids.get("nav_player_menu") == "UNVERIFIED"
                   and "menu_items" not in aids
                   and "封面预览页未能确认起播" in details.get("nav_player_menu", ""),
                   f"aids={sorted(aids.items())} detail={details.get('nav_player_menu')}")
            expect("P0 preview: step_13 预览页超时 → 不发菜单 DPAD_DOWN、留证 13-preview-fail",
                   not downs and (rnd.out / "dumps" / "13-preview-fail.xml").exists(),
                   f"downs={downs}")
            rnd.close()

        # 集成：step_14 初始 dump 不可用 → unknown → nav_player_menu UNVERIFIED 且零盲键
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.fg = PKG + "/.PlayerActivity"
            dev.uidump_responses = [None] * 6
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = False
            step_14(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            details = {a["id"]: a["detail"] for a in rnd.steps[0]["assertions"]}
            keys = [e for e in dev.events
                    if e[0] == "sh" and "keyevent" in str(e[1])]
            expect("P0 preview: step_14 预览态检查 dump 不可用 → unknown → nav_player_menu UNVERIFIED（无预览盲键）",
                   aids.get("nav_player_menu") == "UNVERIFIED"
                   and "封面预览页未能确认起播" in details.get("nav_player_menu", "")
                   and "unknown" in details.get("nav_player_menu", "")
                   and len(keys) == 1
                   and keys[0][1] == "input keyevent 23",
                   f"aids={sorted(aids.items())} keys={keys} detail={details.get('nav_player_menu')}")
            rnd.close()

        # ---- P1-D1：step_09 分区管理页官方化后真实锚点（无页标题）----
        tabrow_region_x = ("<hierarchy>"
                           "<node resource-id='com.wintersold1er.bilitv:id/region_tab' "
                           "bounds='[1040,81][1180,121]'>"
                           "<node resource-id='com.wintersold1er.bilitv:id/tv_region_title' "
                           "text='分区管理' bounds='[1060,90][1160,112]'/>"
                           "</node></hierarchy>")
        region_page_x = ("<hierarchy>"
                         "<node resource-id='com.wintersold1er.bilitv:id/region_manage_root' "
                         "bounds='[0,0][1280,720]'>"
                         "<node resource-id='com.wintersold1er.bilitv:id/region_list_container' "
                         "bounds='[35,2][1245,718]'>"
                         "<node resource-id='com.wintersold1er.bilitv:id/rv_region_manage' "
                         "bounds='[35,2][1245,718]'>"
                         "<node resource-id='com.wintersold1er.bilitv:id/tv_region_name' "
                         "text='动画' bounds='[80,10][400,40]'/>"
                         "<node resource-id='com.wintersold1er.bilitv:id/tv_region_name' "
                         "text='游戏' bounds='[80,60][400,90]'/>"
                         "</node></node></node></hierarchy>")
        region_title_only_x = ("<hierarchy>"
                               "<node resource-id='com.wintersold1er.bilitv:id/region_manage_root' "
                               "bounds='[0,0][1280,720]'>"
                               "<node resource-id='com.wintersold1er.bilitv:id/tv_page_title' "
                               "text='分区管理' bounds='[60,40][400,90]'/>"
                               "</node></hierarchy>")

        class _RegionNavDev(FakeDev):
            """DPAD_CENTER 后前台切到 RegionManageActivity 的替身。"""

            def sh(self, cmd, timeout=60):
                out = super().sh(cmd, timeout)
                if cmd == "input keyevent 23":
                    self.fg = PKG + "/.RegionManageActivity"
                return out

        def _run_step09(region_resp):
            with tempfile.TemporaryDirectory() as td:
                dev = _RegionNavDev()
                dev.uidump_responses = [nodlg12.encode(), tabrow_region_x.encode(),
                                        region_resp]
                rnd = Round(td, dev)
                rnd.geometry = (1280, 720, 1.25)
                rnd.crash_channel_ok = False
                step_09(rnd)
                aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
                rnd.close()
                return aids

        aids09 = _run_step09(region_page_x.encode())
        expect("P1-D1: step_09 官方化分区页（region_list_container/rv_region_manage + "
               "tv_region_name 行）→ region_manage_list PASS 且不再断言「分区管理」文案",
               aids09.get("region_manage_list") == "PASS" and "deep_text" not in aids09,
               str(sorted(aids09.items())))
        aids09b = _run_step09(region_title_only_x.encode())
        expect("P1-D1: step_09 仅旧页标题 tv_page_title（无官方列表锚点）→ FAIL",
               aids09b.get("region_manage_list") == "FAIL" and "deep_text" not in aids09b,
               str(sorted(aids09b.items())))

        # ---- H8：step_08 keyword 上屏校验 ----
        home_search8 = ("<hierarchy><node text=\"搜索\" "
                        "resource-id=\"com.wintersold1er.bilitv:id/bubble_server\" "
                        "bounds=\"[100,29][138,58]\" clickable=\"true\"/></hierarchy>")
        input_ok8 = ("<hierarchy><node text=\"mv\" "
                     "resource-id=\"com.wintersold1er.bilitv:id/search_text\" "
                     "bounds=\"[100,100][300,140]\"/></hierarchy>")
        # reviewer-5(H8) 负例：search_text 空（hint 文案）+页面无关节点含 mv——
        # 旧实现「兜底任意节点」会借「mv 大作战攻略」假命中记 PASS，掩盖输入未上屏
        input_bad8 = ("<hierarchy>"
                      "<node text=\"输入关键字或关键字首字母\" "
                      "resource-id=\"com.wintersold1er.bilitv:id/search_text\" "
                      "bounds=\"[100,100][300,140]\"/>"
                      "<node text=\"mv 大作战攻略\" bounds=\"[100,200][300,240]\"/>"
                      "</hierarchy>")
        # reviewer-5(H8) 锚点缺失：dump 无任何 search_text/EditText 输入节点，
        # 页面含 mv 文案 → UNVERIFIED（不可证；不拿页面其它文本作上屏证据）
        input_noanchor8 = ("<hierarchy>"
                           "<node text=\"mv 相关搜索\" bounds=\"[100,200][300,240]\"/>"
                           "</hierarchy>")

        def _run_step08(input_resp):
            with tempfile.TemporaryDirectory() as td:
                dev = FakeDev()
                # dump 消费序：08-exitdlg / 08-home / 08-input
                dev.uidump_responses = [nodlg12.encode(), home_search8.encode(), input_resp]
                def _tap8(n):
                    if n == 1:
                        dev.fg = PKG + "/com.wintersold1er.bilitv.SearchActivity"
                dev.on_tap = _tap8
                dev.screencap_plan = [True, True]
                rnd = Round(td, dev)
                rnd.geometry = (1280, 720, 1.25)
                rnd.crash_channel_ok = False
                step_08(rnd)
                aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
                rnd.close()
                return aids

        aids8 = _run_step08(input_ok8.encode())
        expect("H8: keyword 上屏（search_text 含 mv）→ search_input_onscreen PASS",
               aids8.get("search_input_onscreen") == "PASS", str(sorted(aids8)))
        aids8b = _run_step08(input_bad8.encode())
        expect("H8(R5): search_text 空 + 无关节点含 mv → FAIL（兜底已删，不假 PASS）",
               aids8b.get("search_input_onscreen") == "FAIL", str(sorted(aids8b)))
        aids8d = _run_step08(input_noanchor8.encode())
        expect("H8(R5): 无 search_text/EditText 锚点（页面含 mv）→ UNVERIFIED（锚点缺失不可证）",
               aids8d.get("search_input_onscreen") == "UNVERIFIED", str(sorted(aids8d)))
        aids8c = _run_step08(None)
        expect("H8: ENTER 前 dump 不可用 → search_input_onscreen UNVERIFIED（不中止提交）",
               aids8c.get("search_input_onscreen") == "UNVERIFIED")

        # 缺陷6：step00 build_clean 任何 pull 路径必记（缺失/0字节/失败/洁净正向）
        def _run_step00(pull_res, pre_file=None):
            with tempfile.TemporaryDirectory() as td:
                dev = FakeDev()
                dev.sh_map = [
                    ("wm size", "Physical size: 1280x720\nOverride size: 1280x720"),
                    ("wm density", "Physical density: 240"),
                    (f"dumpsys package {PKG}", "    versionName=7.9.0\n    versionCode=790"),
                    (f"pm path {PKG}", f"package:/data/app/{PKG}-x/base.apk"),
                ]
                dev.pull_result = pull_res
                if pre_file is not None:
                    (Path(td) / "evidence").mkdir(parents=True, exist_ok=True)
                    (Path(td) / "evidence" / "app-base.apk").write_bytes(pre_file)
                rnd = Round(td, dev)
                step_00(rnd)
                bc = [a for a in rnd.steps[0]["assertions"] if a["id"] == "build_clean"]
                rnd.close()
                return (bc[0]["verdict"], bc[0]["detail"]) if bc else (None, "build_clean 断言缺失")

        v1, d1 = _run_step00(CmdResult(0, "1 file pulled", ""))
        expect("step00(缺陷6): pull rc=0 但本地缺失 → build_clean 显式 UNVERIFIED",
               v1 == "UNVERIFIED" and "不存在" in d1, d1[:100])
        v2, d2 = _run_step00(CmdResult(0, "1 file pulled", ""), pre_file=b"")
        expect("step00(缺陷6): pull rc=0 但本地 0 字节 → build_clean 显式 UNVERIFIED",
               v2 == "UNVERIFIED" and "0 字节" in d2, d2[:100])
        v3, d3 = _run_step00(CmdResult(1, "", "No such file"))
        expect("step00(缺陷6): pull rc≠0 → build_clean UNVERIFIED（通道失败语义）",
               v3 == "UNVERIFIED" and "pull 失败" in d3, d3[:100])
        with tempfile.TemporaryDirectory() as td0:
            cz = Path(td0) / "clean.apk"
            with zipfile.ZipFile(cz, "w") as z:
                z.writestr("classes.dex", b"\x00plain dex bytes")
                z.writestr("resources.arsc", b"arsc")
            v4, d4 = _run_step00(CmdResult(0, "1 file pulled", ""), pre_file=cz.read_bytes())
        expect("step00(缺陷6): 洁净 APK 正向 → build_clean PASS（收口路径不误伤正向）",
               v4 == "PASS", d4[:100])

        # ---- step14/Round-005：dump 异常退避重试（虚拟时钟，不碰设备）----
        class _BoomDumpDev(FakeDev):
            """前 boom_calls 次 uidump 抛异常，其后返回菜单 XML——验证 Round.dump
            异常降级重试 + 外层轮次退避重试不会炸穿步骤。"""

            def __init__(self, boom_calls, then_bytes):
                super().__init__()
                self._boom_calls = boom_calls
                self._then_bytes = then_bytes
                self._calls = 0

            def uidump(self, remote):
                self._calls += 1
                if self._calls <= self._boom_calls:
                    self.events.append(("uidump-boom", self._calls))
                    raise RoundError("模拟 uiautomator dump 异常: could not get idle state")
                self.events.append(("uidump", self._uid))
                self._uid += 1
                return self._then_bytes

        with tempfile.TemporaryDirectory() as td:
            dev = _BoomDumpDev(2, menu_vod_x.encode())
            dev.fg = PKG + "/.PlayerActivity"
            dev.screencap_plan = [True, True]
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.begin(STEPS[14])
            _logs_rt = []
            _orig_rt_log = rnd.log
            rnd.log = lambda m: (_logs_rt.append(m), _orig_rt_log(m))[1]
            t_rt0 = time.monotonic()
            ok_rt, root_rt, _p_rt, used_rt = _open_menu_and_dump(
                rnd, "ka-rt", attempts=2, ka_interval=0.02,
                ka_settle=0.0, ka_backoff=0.25, ka_backoff_max=1.0)
            t_rt1 = time.monotonic()
            _boom_n = sum(1 for e in dev.events if e[0] == "uidump-boom")
            expect("KA-retry: Round.dump 捕获通道异常（2 次 boom）→ 外层第 2 轮命中",
                   ok_rt and used_rt == 2 and _boom_n == 2
                   and "btn_menu_next" in Path(_p_rt).read_text(encoding="utf-8"),
                   str((ok_rt, used_rt, _boom_n)))
            expect("KA-retry: 异常/未命中后真实退避（虚拟耗时 ≥ 2+0.25s，非紧循环）",
                   t_rt1 - t_rt0 >= 2.25
                   and any("退避 0.25s" in m for m in _logs_rt),
                   str((t_rt1 - t_rt0, [m for m in _logs_rt if "退避" in m])))
            rnd.close()

        # 外层 dump 自身抛异常（防御）→ 记录 WARN、本轮按失败退避，下一轮命中。
        with tempfile.TemporaryDirectory() as td:
            dev = FakeDev()
            dev.fg = PKG + "/.PlayerActivity"
            dev.uidump_responses = [menu_vod_x.encode()]
            dev.screencap_plan = [True, True]
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.begin(STEPS[14])
            _logs_ex = []
            _orig_ex_log = rnd.log
            rnd.log = lambda m: (_logs_ex.append(m), _orig_ex_log(m))[1]
            _orig_rdump = rnd.dump
            _ex_n = {"n": 0}

            def _flaky_rdump(tag):
                _ex_n["n"] += 1
                if _ex_n["n"] == 1:
                    raise RoundError("模拟 Round.dump 自身异常")
                return _orig_rdump(tag)

            rnd.dump = _flaky_rdump
            ok_ex, root_ex, _p_ex, used_ex = _open_menu_and_dump(
                rnd, "ka-ex", attempts=2, ka_interval=0.02,
                ka_settle=0.0, ka_backoff=0.1, ka_backoff_max=0.2)
            expect("KA-retry: dump 抛异常被捕获并退避重试（不炸步骤），第 2 轮命中",
                   ok_ex and used_ex == 2 and root_ex is not None
                   and any("WARN: dump ka-ex 异常" in m for m in _logs_ex),
                   str((ok_ex, used_ex, [m for m in _logs_ex if "异常" in m])))
            rnd.close()

        # ---- step17 官方两段 BACK（内容区 go2Top → 顶栏弹窗 / 顶栏直达）----
        class _VaryCapDev(FakeDev):
            """逐次 screencap 亮度递增（真实 pixel_diff 可 PASS，非恒真）。"""
            def screencap(self, path):
                self._sc += 1
                self.events.append(("screencap", self._sc))
                try:
                    import numpy as np
                    from PIL import Image
                    base = np.tile(np.arange(64, dtype=np.uint8), (64, 1))
                    Image.fromarray(np.clip(base.astype(int) + self._sc * 20,
                                            0, 255).astype(np.uint8), "L").convert("RGB").save(path)
                except Exception:
                    Path(path).write_bytes(b"\x89PNG\r\n\x1a\n" + b"0" * 200 + b"IEND......")
                return True

        def _keys(dev, code):
            return [e for e in dev.events if e[0] == "sh" and f"keyevent {code}" in str(e[1])]

        _content_x = ("<hierarchy><node text='卡' "
                      "resource-id='com.wintersold1er.bilitv:id/row_card_root' "
                      "bounds='[54,140][486,254]' focused='true'/></hierarchy>")
        _topbar_x = ("<hierarchy><node text='推荐' "
                     "resource-id='com.wintersold1er.bilitv:id/tab_item' "
                     "bounds='[449,79][541,125]' focused='true'/></hierarchy>")
        _bubble_x = ("<hierarchy><node text='搜索' "
                     "resource-id='com.wintersold1er.bilitv:id/bubble_server' "
                     "bounds='[60,24][151,64]' focused='true'/></hierarchy>")
        _dialog_x = ("<hierarchy><node resource-id='com.wintersold1er.bilitv:id/exit_cancel' "
                     "text='取消' bounds='[500,400][600,440]'/>"
                     "<node resource-id='com.wintersold1er.bilitv:id/exit_confirm' "
                     "text='确定' bounds='[680,400][780,440]'/></hierarchy>")
        expect("step17 顶栏判据: tab_item/bubble_server → 顶栏",
               is_top_bar_focus(ET.fromstring(_topbar_x))
               and is_top_bar_focus(ET.fromstring(_bubble_x)))
        expect("step17 顶栏判据: row_card_root → 内容区；None → 非顶栏",
               not is_top_bar_focus(ET.fromstring(_content_x))
               and not is_top_bar_focus(None)
               and focused_rid(ET.fromstring(_topbar_x)) == "tab_item")
        # 缺陷1回归：漏判真实顶栏可聚焦根（bubble/bubble_marketing）与误判
        # 内容区节点（follow_tab_root）、死条目（子 TextView tab_title/bubble_text）。
        _bubble_plain_x = ("<hierarchy><node text='推荐' "
                           "resource-id='com.wintersold1er.bilitv:id/bubble' "
                           "bounds='[60,24][151,64]' focused='true'/></hierarchy>")
        _bubble_mkt_x = ("<hierarchy><node text='年卡' "
                         "resource-id='com.wintersold1er.bilitv:id/bubble_marketing' "
                         "bounds='[700,24][900,64]' focused='true'/></hierarchy>")
        _region_x = ("<hierarchy><node text='分区管理' "
                     "resource-id='com.wintersold1er.bilitv:id/region_tab' "
                     "bounds='[1100,79][1200,125]' focused='true'/></hierarchy>")
        _follow_x = ("<hierarchy><node text='在追' "
                     "resource-id='com.wintersold1er.bilitv:id/follow_tab_root' "
                     "bounds='[0,320][109,363]' focused='true'/></hierarchy>")
        _tab_title_x = ("<hierarchy><node text='推荐' "
                        "resource-id='com.wintersold1er.bilitv:id/tab_title' "
                        "bounds='[449,79][541,125]' focused='true'/></hierarchy>")
        _bubble_text_x = ("<hierarchy><node text='搜索' "
                          "resource-id='com.wintersold1er.bilitv:id/bubble_text' "
                          "bounds='[60,24][151,64]' focused='true'/></hierarchy>")
        expect("step17 顶栏判据: bubble/bubble_marketing/region_tab → 顶栏",
               is_top_bar_focus(ET.fromstring(_bubble_plain_x))
               and is_top_bar_focus(ET.fromstring(_bubble_mkt_x))
               and is_top_bar_focus(ET.fromstring(_region_x)))
        expect("step17 顶栏判据: follow_tab_root/tab_title/bubble_text → 非顶栏",
               not is_top_bar_focus(ET.fromstring(_follow_x))
               and not is_top_bar_focus(ET.fromstring(_tab_title_x))
               and not is_top_bar_focus(ET.fromstring(_bubble_text_x)))
        # focused_rid：首个 focused 节点 rid 为空时继续找下一个有 rid 的。
        _empty_then_real_x = ("<hierarchy><node resource-id='' focused='true'/>"
                              "<node resource-id='com.wintersold1er.bilitv:id/tab_item' "
                              "focused='true'/></hierarchy>")
        _empty_only_x = ("<hierarchy><node resource-id='' focused='true'/></hierarchy>")
        expect("step17 focused_rid: 空 rid 的 focused 节点跳过取下一个；全空 → None",
               focused_rid(ET.fromstring(_empty_then_real_x)) == "tab_item"
               and focused_rid(ET.fromstring(_empty_only_x)) is None)
        # 内容区路径：pre=内容 → BACK → go2Top（顶栏、无弹窗）→ BACK → 弹窗 → BACK 关闭
        with tempfile.TemporaryDirectory() as td:
            dev = _VaryCapDev()
            dev.uidump_responses = [_content_x.encode(), _topbar_x.encode(),
                                    _dialog_x.encode()]
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_17(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step17 内容区: back_go_top_official PASS（首 BACK 无弹窗+落顶栏）",
                   aids.get("back_go_top_official") == "PASS", str(sorted(aids)))
            expect("step17 内容区: exit_dialog PASS（第二 BACK 弹窗）",
                   aids.get("exit_dialog") == "PASS", str(sorted(aids)))
            expect("step17 内容区: pixel_diff 弹窗出现 PASS",
                   aids.get("pixel_diff:退出弹窗出现") == "PASS", str(sorted(aids)))
            expect("step17 内容区: BACK×3 且无 OK(23)/ENTER(66)",
                   len(_keys(dev, 4)) == 3 and not _keys(dev, 23) and not _keys(dev, 66),
                   f"BACK={len(_keys(dev, 4))} CENTER={len(_keys(dev, 23))} ENTER={len(_keys(dev, 66))}")
            expect("step17 内容区: 步骤 PASS", rnd.steps[0]["verdict"] == "PASS",
                   rnd.steps[0]["verdict"])
            rnd.close()
        # 顶栏直达路径：pre=顶栏 → 单 BACK 即弹窗
        with tempfile.TemporaryDirectory() as td:
            dev = _VaryCapDev()
            dev.uidump_responses = [_topbar_x.encode(), _dialog_x.encode()]
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_17(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step17 顶栏直达: exit_dialog PASS 且无 go2Top 断言",
                   aids.get("exit_dialog") == "PASS"
                   and "back_go_top_official" not in aids, str(sorted(aids)))
            expect("step17 顶栏直达: back_precondition PASS + pixel_diff 弹窗出现 PASS",
                   aids.get("back_precondition") == "PASS"
                   and aids.get("pixel_diff:退出弹窗出现") == "PASS", str(sorted(aids)))
            expect("step17 顶栏直达: BACK×2 且无 OK(23)/ENTER(66)",
                   len(_keys(dev, 4)) == 2 and not _keys(dev, 23) and not _keys(dev, 66),
                   f"BACK={len(_keys(dev, 4))}")
            expect("step17 顶栏直达: 步骤 PASS", rnd.steps[0]["verdict"] == "PASS",
                   rnd.steps[0]["verdict"])
            rnd.close()
        # bubble_marketing 顶栏直达（缺陷1：漏判会被误走内容区分支假 FAIL）。
        with tempfile.TemporaryDirectory() as td:
            dev = _VaryCapDev()
            dev.uidump_responses = [_bubble_mkt_x.encode(), _dialog_x.encode()]
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_17(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step17 bubble_marketing 直达: back_precondition/exit_dialog/pixel_diff PASS 且无 go2Top 断言",
                   aids.get("back_precondition") == "PASS"
                   and aids.get("exit_dialog") == "PASS"
                   and aids.get("pixel_diff:退出弹窗出现") == "PASS"
                   and "back_go_top_official" not in aids, str(sorted(aids)))
            expect("step17 bubble_marketing 直达: BACK×2 且无 OK(23)/ENTER(66)",
                   len(_keys(dev, 4)) == 2 and not _keys(dev, 23) and not _keys(dev, 66),
                   f"BACK={len(_keys(dev, 4))}")
            expect("step17 bubble_marketing 直达: 步骤 PASS", rnd.steps[0]["verdict"] == "PASS",
                   rnd.steps[0]["verdict"])
            rnd.close()
        # follow_tab_root 内容区（缺陷1：误列顶栏会期望立即可弹窗假 FAIL）：
        # 首 BACK 应 go2Top 落顶栏，第二 BACK 才弹窗。
        with tempfile.TemporaryDirectory() as td:
            dev = _VaryCapDev()
            dev.uidump_responses = [_follow_x.encode(), _topbar_x.encode(),
                                    _dialog_x.encode()]
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            rnd.crash_channel_ok = True
            rnd.crash_baseline_n = 0
            step_17(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step17 follow_tab_root 内容区: back_precondition/go2Top/exit_dialog PASS",
                   aids.get("back_precondition") == "PASS"
                   and aids.get("back_go_top_official") == "PASS"
                   and aids.get("exit_dialog") == "PASS", str(sorted(aids)))
            expect("step17 follow_tab_root 内容区: BACK×3 且无 OK(23)/ENTER(66)",
                   len(_keys(dev, 4)) == 3 and not _keys(dev, 23) and not _keys(dev, 66),
                   f"BACK={len(_keys(dev, 4))}")
            expect("step17 follow_tab_root 内容区: 步骤 PASS", rnd.steps[0]["verdict"] == "PASS",
                   rnd.steps[0]["verdict"])
            rnd.close()
        # 起始残留弹窗：三项成对 UNVERIFIED 且不发任何 BACK。
        with tempfile.TemporaryDirectory() as td:
            dev = _VaryCapDev()
            dev.uidump_responses = [_dialog_x.encode()]
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            step_17(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step17 起始残留弹窗: back_precondition/go2Top/exit_dialog 三项 UNVERIFIED 且未发 BACK",
                   aids.get("back_precondition") == "UNVERIFIED"
                   and aids.get("back_go_top_official") == "UNVERIFIED"
                   and aids.get("exit_dialog") == "UNVERIFIED"
                   and not _keys(dev, 4) and not _keys(dev, 23) and not _keys(dev, 66),
                   str(sorted(aids)))
            rnd.close()
        # 17-after-go2top dump 不可用（两次尝试均 None）：成对 UNVERIFIED，
        # 绝不盲发第二 BACK（仅首 BACK×1），保留 no_new_crash。
        with tempfile.TemporaryDirectory() as td:
            dev = _VaryCapDev()
            dev.uidump_responses = [_content_x.encode(), None, None]
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            step_17(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step17 17-after-go2top 不可用: go2Top/exit_dialog UNVERIFIED + no_new_crash 在场 + 仅首 BACK×1",
                   aids.get("back_go_top_official") == "UNVERIFIED"
                   and aids.get("exit_dialog") == "UNVERIFIED"
                   and "no_new_crash" in aids
                   and len(_keys(dev, 4)) == 1
                   and not _keys(dev, 23) and not _keys(dev, 66),
                   f"{sorted(aids)} BACK={len(_keys(dev, 4))}")
            rnd.close()
        # 首 BACK 已弹窗（内容区误弹窗）：back_go_top_official FAIL（不恒真）。
        with tempfile.TemporaryDirectory() as td:
            dev = _VaryCapDev()
            dev.uidump_responses = [_content_x.encode(), _dialog_x.encode(),
                                    _dialog_x.encode()]
            dev.dropbox_raw = "Drop box contents: 0 entries\n"
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            step_17(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step17 首 BACK 已弹窗: back_go_top_official FAIL 且步骤非 PASS",
                   aids.get("back_go_top_official") == "FAIL"
                   and rnd.steps[0]["verdict"] != "PASS",
                   f"{sorted(aids)} {rnd.steps[0]['verdict']}")
            expect("step17 首 BACK 已弹窗: BACK×3 且无 OK(23)/ENTER(66)",
                   len(_keys(dev, 4)) == 3 and not _keys(dev, 23) and not _keys(dev, 66),
                   f"BACK={len(_keys(dev, 4))}")
            rnd.close()
        # go2Top 未生效：首 BACK 后仍内容持焦 → back_go_top_official FAIL（不恒真）
        with tempfile.TemporaryDirectory() as td:
            dev = _VaryCapDev()
            dev.uidump_responses = [_content_x.encode(), _content_x.encode(),
                                    _dialog_x.encode()]
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            step_17(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step17 go2Top 未生效: back_go_top_official FAIL",
                   aids.get("back_go_top_official") == "FAIL", str(sorted(aids)))
            expect("step17 go2Top 未生效: 步骤非 PASS", rnd.steps[0]["verdict"] != "PASS",
                   rnd.steps[0]["verdict"])
            rnd.close()
        # 起始 dump 不可用 → 诚实 UNVERIFIED 且不发任何 BACK
        with tempfile.TemporaryDirectory() as td:
            dev = _VaryCapDev()
            dev.uidump_responses = [None, None]   # 17-pre 两次尝试均失败
            rnd = Round(td, dev)
            rnd.geometry = (1280, 720, 1.25)
            step_17(rnd)
            aids = {a["id"]: a["verdict"] for a in rnd.steps[0]["assertions"]}
            expect("step17 起始 dump 不可用: go2Top/弹窗 UNVERIFIED 且未发 BACK",
                   aids.get("back_go_top_official") == "UNVERIFIED"
                   and aids.get("exit_dialog") == "UNVERIFIED"
                   and not _keys(dev, 4), str(sorted(aids)))
            rnd.close()
    finally:
        globals()["time"] = real_time

    n_ok = sum(checks)
    print(f"SELFTEST: {n_ok}/{len(checks)} 通过")
    return 0 if n_ok == len(checks) else 1


# ------------------------------------------------------------------ main

def list_steps():
    print(f"步骤计划（共 {len(STEPS)} 步；serial 唯一允许 {DEFAULT_SERIAL}）:")
    print(f"{'ID':<4} {'风险':<6} {'名称':<40} {'期望 Activity':<34}")
    for sid, slug, name, page, expect, risk in STEPS:
        print(f"{sid:<4} {risk or '-':<6} {name:<40} {expect or '-':<34}")


def main(argv=None):
    ap = argparse.ArgumentParser(add_help=True, description=__doc__.splitlines()[0])
    ap.add_argument("--serial", default=DEFAULT_SERIAL)
    ap.add_argument("--out", default=None, help="轮次目录（默认 /tmp/emulator-e2e/round-<ts>）")
    ap.add_argument("--apk", default=None, help="先 install -r 该 APK 再开轮")
    ap.add_argument("--only", default=None, help="逗号分隔步骤选择子")
    ap.add_argument("--list", action="store_true")
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--selftest", action="store_true")
    ap.add_argument("--baseline", default=None, help="上一轮 summary.json（新增缺陷对比）")
    ap.add_argument("--known-defects", default=None, help="既有 defects.json")
    args = ap.parse_args(argv)

    try:
        if args.selftest:
            return selftest()
        if args.list:
            list_steps()
            return 0
        serial = validate_serial(args.serial)
        plan = select_steps(args.only)
        if args.dry_run:
            if args.apk and not Path(args.apk).exists():
                raise RoundError(f"--apk 文件不存在: {args.apk}")
            print(f"DRY-RUN：serial={serial} only='{args.only or '<全部>'}' "
                  f"apk={args.apk or '-'} 计划步骤={[s[0] for s in plan]}")
            print("DRY-RUN：不碰设备、不建目录。自测: python3 "
                  f"{Path(__file__).name} --selftest")
            return 0
        # H1 设备独占锁：实跑前获取（争用 → RoundError rc=2「设备被其它巡检占用」，
        # 绝不并发）；持锁贯穿整轮，finally 显式释放（进程死亡 OS 亦自动释放）。
        lock_fh, lock_path = acquire_device_lock(serial)
        try:
            return _run_locked(args, serial, plan, lock_path)
        finally:
            release_device_lock(lock_fh)
    except RoundError as e:
        print(f"ERROR: {e}", file=sys.stderr)
        return 2
    except Exception:
        import traceback
        traceback.print_exc()
        print("ERROR: 未预期异常——按工具错误处理（退出码 2），已产生的部分证据保留在轮次目录",
              file=sys.stderr)
        return 2


def _run_locked(args, serial, plan, lock_path):
    """持锁主体（main 拆分）：轮次执行全流程。异常语义与原 main 一致
    （RoundError→2；未预期→2+traceback；污染→3；FAIL→1；否则 0）。"""
    try:
        # 实跑
        out = Path(args.out) if args.out else Path(
            f"/tmp/emulator-e2e/round-{datetime.datetime.now():%Y%m%d-%H%M%S}")
        if out.exists() and any(out.iterdir()):
            raise RoundError(f"--out 目录已存在且非空（防混轮）: {out}")
        out.mkdir(parents=True, exist_ok=True)
        dev = Device(serial)
        rnd = Round(out, dev, only=args.only, apk=args.apk)
        rnd.device_lock = lock_path   # H1：锁路径入 summary（并发感知元数据）
        rnd.log(f"轮次目录: {out}；serial={serial}；计划步骤={[s[0] for s in plan]}；"
                f"设备锁: {lock_path}（独占持有中）")

        known_keys = set()
        if args.baseline:
            known_keys |= known_keys_from_baseline(args.baseline)
        if args.known_defects:
            known_keys |= known_keys_from_baseline(args.known_defects)

        # --apk：先安装（失败硬中止，绝不静默测旧包）
        if args.apk:
            apk_p = Path(args.apk)
            if not apk_p.exists():
                raise RoundError(f"--apk 文件不存在: {args.apk}")
            sha = hashlib.sha256(apk_p.read_bytes()).hexdigest()
            rnd.log(f"安装 APK: {apk_p} sha256={sha}")
            try:
                r = subprocess.run(["adb", "-s", serial, "install", "-r", str(apk_p)],
                                   capture_output=True, timeout=180)
                inst = r.stdout.decode(errors="replace") + r.stderr.decode(errors="replace")
            except subprocess.TimeoutExpired:
                raise RoundError("adb install 超时(180s)——中止，不静默测旧包")
            (rnd.out / "evidence" / "00-apk-install.txt").write_text(
                f"apk={apk_p}\nsha256={sha}\nsize={apk_p.stat().st_size}\n"
                f"install_rc={r.returncode}\noutput={inst}\n", encoding="utf-8")
            if r.returncode != 0 or "Success" not in inst:
                raise RoundError(f"APK 安装失败 rc={r.returncode}: {inst.strip()[:200]}")
            pv = dev.sh(f"dumpsys package {PKG} | grep -E 'versionName|versionCode'")
            vm = re.search(r"versionName=(\S+)", pv)
            vc = re.search(r"versionCode=(\d+)", pv)
            rnd.app_version = vm.group(1) if vm else ""
            rnd.version_code = vc.group(1) if vc else ""
            with open(rnd.out / "evidence" / "00-apk-install.txt", "a", encoding="utf-8") as f:
                f.write(f"post_install_versionName={rnd.app_version}\n"
                        f"post_install_versionCode={rnd.version_code}\n")
            rnd.log(f"安装后版本: versionName={rnd.app_version} versionCode={rnd.version_code}")

        # 00 总是先跑（--only 非 00 时补上：基线/冷启动是后续前提）
        run_ids = [s for s in plan]
        if "00" not in [s[0] for s in run_ids]:
            run_ids = [STEPS[0]] + run_ids

        exit_code = 0
        try:
            for spec in run_ids:
                sid = spec[0]
                if sid != "00" and rnd.contaminated is None:
                    if not rnd.guard(sid, "步前校"):
                        break
                fn = STEP_FUNCS.get(sid)
                if fn is None:
                    raise RoundError(f"未实现步骤 {sid}")
                fn(rnd)
                if rnd.round_failed:
                    rnd.log(f"轮次中止：{sid} 致命失败（设备/构建问题），后续步骤未执行")
                    break
                if sid != "00" and rnd.contaminated is None:
                    if not rnd.guard(sid, "步后复检"):
                        break
        finally:
            # 正常完成：回到 MainActivity（幂等收尾）；污染中止：不反抢
            if rnd.contaminated is None:
                try:
                    rnd.ensure_home("final")
                    fg = rnd.fg_activity()
                    rnd.log(f"收尾前台: {fg or '<未知>'}")
                except Exception as e:
                    rnd.log(f"收尾 ensure_home 异常: {e}")

        # 污染中止：ROUND_STATUS + 退出码 3，无 SUMMARY 语义（partial 结果仅参考）
        if rnd.contaminated is not None:
            sid, phase = rnd.contaminated
            pos = (f"contaminated_during_step={sid}" if phase == "步后复检"
                   else f"aborted_before_step={sid}")
            (rnd.out / "ROUND_STATUS").write_text(
                f"INVALID_CONTAMINATED\n{pos}\ndetail=evidence/contamination-guard.txt\n",
                encoding="utf-8")
            print(f"ROUND_STATUS\tround={rnd.out.name}\tstatus=INVALID_CONTAMINATED\tstep={sid}",
                  flush=True)
            rnd.log(f"轮次状态: INVALID_CONTAMINATED（{pos}；已跑部分结果仅供参考）")
            rnd.close()
            return 3

        summary, totals, overall, rc = write_summary(rnd)
        defects = build_defects(rnd, known_keys)
        write_defects(rnd, defects)
        summary["defects"] = [{k: v for k, v in d.items()} for d in defects]
        (rnd.out / "summary.json").write_text(
            json.dumps(summary, ensure_ascii=False, indent=1), encoding="utf-8")
        rnd.log(f"汇总: {rnd.out}/summary.json / summary.tsv / defects.json / defects.md")
        rnd.close()
        return rc
    except RoundError as e:
        print(f"ERROR: {e}", file=sys.stderr)
        return 2
    except Exception:
        import traceback
        traceback.print_exc()
        print("ERROR: 未预期异常——按工具错误处理（退出码 2），已产生的部分证据保留在轮次目录",
              file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
