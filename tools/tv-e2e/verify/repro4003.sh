#!/usr/bin/env bash
# repro4003.sh — 把 bilitv 带到确定性解码失败场景并断言解码族错误（4001-4005，典型 4003）发生。
#
# 默认候选：BV1rp4y1e745「B站首支4K 120FPS HDR10影片《文字大战》」
#   4K@120fps HEVC Main10 需 3,888,000 blocks/s，超设备 OMX.MS.HEVC.Decoder 声明上限
#   2,088,960/s 约 1.86 倍；app capBitOfCodec 不区分 Main/Main10 → 必选此轨 → 预期确定性失败。
#
# 用法（必须经设备锁，脚本自带锁自守护）：
#   tools/tv-e2e/tvlock.sh tools/tv-e2e/verify/repro4003.sh
#   BV=BV1ts4y1u7qA TITLE=黑神话 KW=4K120 tools/tv-e2e/tvlock.sh tools/tv-e2e/verify/repro4003.sh
#   --via history   从历史记录进入（视频播过一次后更稳）
# 退出码：0=解码族错误已复现；1=未复现或环境失败（打印可读原因）。
set -uo pipefail

SERIAL="${TV_ADB_SERIAL:-127.0.0.1:15555}"
PKG="com.wintersold1er.bilitv"
EVID_ROOT="${TV_EVID_DIR:-/tmp/e2e-verify}"
TS="$(date +%Y%m%d-%H%M%S)"
EVID="$EVID_ROOT/repro-$TS"

# 候选视频（可被环境变量覆盖）
BV="${BV:-BV1rp4y1e745}"
TITLE="${TITLE:-文字大战}"          # 结果/联想行文本匹配锚（中文，来自 uiautomator dump）
KW="${KW:-4K 120FPS HDR10}"          # 搜索关键词（仅回退路径用；实测本机空格键入路径
                                     # 已坏，见 fix-repro-input 注释——主策略为 BV 直搜）
VIA="${REPRO_VIA:-search}"   # fix-search-bypass (2026-12-15, r4): REPRO_VIA=history 环境变量透传
                             # （搜索接口被风控时的历史入口；--via 参数仍可覆盖）

# 时间预算（秒）
T_SEARCH=25      # 搜索页加载+结果出现
T_PLAYER=30      # 等待 PlayerActivity
T_PLAY=12        # 起播观察（autoplay 关时需手动 OK）
T_FAIL=120       # 解码失败观察窗（厂商错误多在起播后数秒~数十秒）

# fix-log-stdout (2026-12-15, r3): log 改写 stderr。原写法 stdout 会被
# $() 捕获——res_dump_retry 内部 log + 末尾 echo 路径，调用处
# RES_CUR="$(res_dump_retry ...)" 把 WARN 日志行混进返回值（实锤:
# acceptance-20261215-154832 run2 python FileNotFoundError，把整段日志当
# 文件路径打开）。所有运行上下文均 2>&1 归并，日志输出不丢。
log()  { printf '[%s] %s\n' "$(date +%H:%M:%S)" "$*" >&2; }
fail() { printf 'FAIL: %s\n证据目录: %s\n' "$*" "$EVID" >&2; exit 1; }

# ---------- 锁自守护：未持锁则无条件在 tvlock 下重入 ----------
# 缺陷修复（2026-12-13, worker-deploy-verify）：旧实现用 `flock -n` 探测锁归属，
# 锁被**其他成员**持有时探测失败，脚本会走「继续」分支——无锁执行设备操作，
# 串行化被静默破坏（探测无法区分"外层 tvlock 持有"与"他人持有"）。
# 改为显式持锁标志：tvlock.sh 向子命令 export TV_LOCK_HELD=1（见 tvlock.sh:22），
# 无标志即无条件重入 tvlock——不探测、无歧义。
# 注意：本块必须位于参数解析之前——解析的 shift 会消耗 "$@"，若放在解析后，
# 重入 tvlock 时 --via 等标志会静默丢失（worker-deploy-verify 实测发现）。
if [[ "${TV_LOCK_HELD:-0}" != "1" ]]; then
  exec "$(dirname "$0")/../tvlock.sh" "$0" "$@"
fi

while [[ $# -gt 0 ]]; do
  case "$1" in
    --via) VIA="${2:?--via 需要参数 search|history}"; shift 2 ;;
    *) fail "未知参数: $1（支持 --via search|history）" ;;
  esac
done

mkdir -p "$EVID"
TOOLS="$(cd "$(dirname "$0")/.." && pwd)"

adbsh() { adb -s "$SERIAL" shell "$@"; }

# uiautomator dump：timeout+重试（该固件 UI 冻结时会无限挂起）
# fix-repro-launch (2026-12-15, r2)：timeout 无法执行 shell 函数——旧写法
# `timeout 25 adbsh ...` 必报「无法运行命令」（实测 rc=127），且 stderr 被
# 2>/dev/null 吞掉后伪装成"dump 失败/UI 冻结"。改直调 adb；stdout/stderr 留证
# 到 ui-dump.log。
DUMP_RETRIES=3
ui_dump() { # $1=输出文件名（$EVID 下）
  local out="$EVID/$1" i
  for ((i=1; i<=DUMP_RETRIES; i++)); do
    if timeout 25 adb -s "$SERIAL" shell uiautomator dump /sdcard/e2e_ui.xml >>"$EVID/ui-dump.log" 2>&1 \
       && timeout 15 adb -s "$SERIAL" pull /sdcard/e2e_ui.xml "$out" >>"$EVID/ui-dump.log" 2>&1 \
       && [[ -s "$out" ]]; then
      return 0
    fi
    log "WARN: ui dump 第 $i 次失败（UI 无响应/设备挂起？），重试…（stderr: $EVID/ui-dump.log）"
    sleep 2
  done
  return 1
}

# 从 dump XML 找含指定文本的节点中心坐标 → 输出 "x y"；找不到返回 1
# $3 可选：max_y——只匹配 y1 < max_y 的节点（排除正文区误匹配，用于顶部 chip/入口）
find_text_center() { # $1=xml $2=needle [$3=max_y]
  python3 - "$1" "$2" "${3:-}" <<'PY'
import re, sys
xml, needle = open(sys.argv[1], encoding='utf-8').read(), sys.argv[2]
max_y = int(sys.argv[3]) if len(sys.argv) > 3 and sys.argv[3] else None
for n in re.findall(r'<node[^>]*/?>', xml):
    t = re.search(r'text="([^"]*)"', n)
    d = re.search(r'content-desc="([^"]*)"', n)
    texts = [m.group(1) for m in (t, d) if m]
    if not any(needle in (x or '') for x in texts):
        continue
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
    if not b:
        continue
    x1, y1, x2, y2 = map(int, b.groups())
    if max_y is not None and y1 >= max_y:
        continue
    if x2 > x1 and y2 > y1:
        print(f"{(x1+x2)//2} {(y1+y2)//2}")
        sys.exit(0)
sys.exit(1)
PY
}

# fix-history-entry (2026-12-15, r4)：dump XML 中 resource-id 以指定后缀结尾且文本
# 含 needle 的节点中心坐标 → 输出 "x y"；找不到返回 1。
# 动机：精选页历史块（JxHistoryBlock）有两类标题节点——入口卡
# tv_jx_hist_item_title（「历史记录」卡，tap → HistoryActivity）与视频卡
# tv_jx_hist_card_title（tap → 续播 PlayerActivity）。普通 find_text_center
# 按文档序先命中入口卡标题（实测 repro-20261215-162223：tap 后 30s 未进
# PlayerActivity）。用 rid 过滤精确锁定视频卡。
find_text_center_rid() { # $1=xml $2=needle $3=rid_suffix
  python3 - "$1" "$2" "$3" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding='utf-8').read()
needle, rid_suf = sys.argv[2], sys.argv[3]
for n in re.findall(r'<node[^>]*/?>', xml):
    rid = re.search(r'resource-id="([^"]*)"', n)
    if not rid or not rid.group(1).endswith(rid_suf):
        continue
    t = re.search(r'text="([^"]*)"', n)
    d = re.search(r'content-desc="([^"]*)"', n)
    texts = [m.group(1) for m in (t, d) if m]
    if not any(needle in (x or '') for x in texts):
        continue
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
    if not b:
        continue
    x1, y1, x2, y2 = map(int, b.groups())
    if x2 > x1 and y2 > y1:
        print(f"{(x1+x2)//2} {(y1+y2)//2}")
        sys.exit(0)
sys.exit(1)
PY
}

# dump 中是否存在含指定文本的节点
ui_has_text() { # $1=xml $2=needle
  python3 - "$1" "$2" <<'PY'
import re, sys
xml, needle = open(sys.argv[1], encoding='utf-8').read(), sys.argv[2]
for n in re.findall(r'<node[^>]*/?>', xml):
    for attr in ('text', 'content-desc'):
        m = re.search(attr + r'="([^"]*)"', n)
        if m and needle in m.group(1):
            sys.exit(0)
sys.exit(1)
PY
}

# ---- fix-repro-input (2026-12-15, r2)：本机输入路径实测损坏的辅助函数 ----
# 实测证据（/tmp/acceptance-20261215-152354/e2e-verify/repro-20261215-152421/
# ui_typed.xml）：
#   ① `input keyevent 62`（KEYCODE_SPACE）在本机实际键入 'A'
#      （search_text=4KA120FPSAHDR10）；
#   ② App 端 SearchActivity.dispatchKeyEvent（SearchActivity.java:1050）只
#      appendChar 字母/数字，硬件空格事件落到 super，而输入框 focusable=false
#      （TV 遥控语义）被丢弃。
#   → 含空格关键词（默认 "4K 120FPS HDR10"）无法经硬件键路径完整键入。
# 策略：BV 直搜（纯字母数字，input text 逐字符实测全部正确落字）为主策略，
#   关键词路径保留为回退并加失真检测。
dump_search_text() { # $1=xml → 输出搜索框（resource-id 含 search_text）文本；无则空串
  python3 - "$1" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding='utf-8').read()
for n in re.findall(r'<node[^>]*/?>', xml):
    if re.search(r'resource-id="[^"]*search_text"', n):
        m = re.search(r'text="([^"]*)"', n)
        if m:
            sys.stdout.write(m.group(1))
        break
PY
}

clear_input_box() { # $1=用于定位「清空」锚点的 xml → 清除搜索框残留输入
  local cxy i
  if ui_has_text "$1" "清空"; then
    if cxy="$(find_text_center "$1" "清空")"; then
      # shellcheck disable=SC2086
      timeout 15 "$TOOLS/tvtap.sh" $cxy >/dev/null 2>&1 || true
      log "已 tap 「清空」清除输入框残留"
      sleep 0.5
      return 0
    fi
  fi
  for ((i=0; i<24; i++)); do adbsh input keyevent 67 >/dev/null 2>&1; done
  log "未见「清空」锚点——KEYCODE_DEL×24 兜底清输入框"
}

res_dump_retry() { # $1=当前xml $2=base名（如 ui_res）→ echo 最终 xml 路径
  # 结果页加载失败重试：实测 search_state_text「加载失败，按确定重试」
  # （OK=重试加载，搜索页无退出登录风险）。最多 2 次；新 dump 另存
  # ${base}_rN.xml（旧 dump 保留不覆盖，证据链完整）。
  local cur="$1" base="$2" n=0
  while ui_has_text "$cur" "加载失败" && (( n < 2 )); do
    n=$((n+1))
    log "WARN: 结果页「加载失败，按确定重试」——发 OK 重试（$n/2）"
    adbsh input keyevent 23 >/dev/null 2>&1
    sleep 3
    if ui_dump "${base}_r${n}.xml"; then
      cur="$EVID/${base}_r${n}.xml"
    else
      log "WARN: 重试后 dump 失败——沿当前页继续"
      break
    fi
  done
  ui_has_text "$cur" "加载失败" && log "WARN: 重试 $n 次后仍加载失败——如实继续查找（预期报未找到）"
  printf '%s' "$cur"
}

metrics_snapshot() { # $1=tag
  # fix-repro-launch (2026-12-15, r2)：同上根因——`timeout 30 adbsh ...` 必失败，
  # 且旧写法 stderr 会写进快照文件本身、污染 new_errcodes 的 diff 判据。改直调
  # adb；失败时 stderr 单独留证（*.stderr），快照文件内显式标记 SNAPSHOT_FAILED。
  local f="$EVID/metrics-$1.txt" rc=0
  timeout 30 adb -s "$SERIAL" shell dumpsys media.metrics >"$f" 2>"$f.stderr" || rc=$?
  if (( rc != 0 )); then
    log "WARN: metrics 快照 $1 失败 rc=$rc（继续；stderr 留证: $f.stderr）"
    printf 'SNAPSHOT_FAILED rc=%s\n' "$rc" >>"$f"
  else
    rm -f "$f.stderr"
  fi
}

# metrics diff：返回运行后新增的非零 errcode 行（该固件 media.metrics 含跨天历史条目，必须 diff；
# 再按原文去重，排除旧条目字段刷新造成的 diff 噪声）
new_errcodes() { # $1=before文件 $2=after文件
  # fix-pipefail (2026-12-15, r3): 本脚本 set -o pipefail，diff 在文件有差异时退出码为 1，
  # 使整条管道退出码=1，调用处 `if HIT="$(new_errcodes ...)"` 恒假——新增 errcode 永不触发。
  # 实锤: /tmp/acceptance-20261215-154832 轮 poll-0 已含 2 条新增 errcode(-1879048191) 却判「无新增」。
  # 修法: diff 输出先落变量（|| true 吞退出码）；判据本身（'>' 新增行 + errcode=- + 按原文对
  # before 去重）一字未动。
  local before="$1" after="$2" line body d
  d="$(diff "$before" "$after" 2>/dev/null || true)"
  printf '%s\n' "$d" | { grep '^>' | grep -E 'errcode=-[0-9]' || true; } | while IFS= read -r line; do
    body="${line#\> }"
    grep -qF "$body" "$before" 2>/dev/null || printf '%s\n' "$line"
  done
  return 0
}

wait_activity() { # $1=组件片段 $2=超时秒
  local want="$1" t=0
  while (( t < "$2" )); do
    if adbsh 'dumpsys activity activities | grep mResumedActivity | head -1' 2>/dev/null \
        | grep -q "$want"; then
      return 0
    fi
    sleep 1.5; t=$((t+2))
  done
  return 1
}

# 播放起播的音频侧证据（2026-12-18 fix-repro-audio-start）：
# 进入 PlayerActivity 后 autoplay 约 1s 内建 AudioTrack 并置 state:started
# （dumpsys audio 历史实证）。旧「起播观察」只看 dumpsys media.metrics 是否已有
# OMX.MS.(HEVC|AVC) 记录——4003 未发生前 metrics 恒无记录，脚本 12s 后误判
# 「未见硬解实例起播」并向可能已自动起播的播放器发 DPAD_CENTER；dumpsys audio
# 日志显示成功/失败 run 的 AudioTrack 恰在 OK 时刻由 state:started 变
# state:paused（如 19:54:31→19:54:42、19:55:59→19:56:14），会把起播中的播放
# 暂停。dumpsys audio 是独立可用通道（本固件仅 logcat 被阻断）；这里只做
# 正向起播证据判定，不改变 4003 errcode 的 PASS 判据。
app_audio_started() {
  local uid
  uid="$(adbsh "dumpsys package $PKG 2>/dev/null" | grep -m1 'userId=' | sed 's/.*userId=//' | tr -dc '0-9')"
  [[ -n "$uid" ]] || return 1
  adbsh 'dumpsys audio 2>/dev/null' | grep -E "u/pid:${uid}/[0-9]+ .*state:started" | grep -q .
}

# ---------- 0. 预检 ----------
log "== repro4003: 候选 BV=$BV 标题锚=$TITLE 搜索词=$KW 入口=$VIA =="
KW_RE='^[A-Za-z0-9._ -]+$'
[[ "$KW" =~ $KW_RE ]] || fail "搜索词 '$KW' 含非 ASCII 字符（adb input text 限制），请换 ASCII 关键词"

timeout 10 adb -s "$SERIAL" get-state >/dev/null 2>&1 || fail "设备 $SERIAL 不可达（get-state 失败）。隧道/设备排查：tools/tv-e2e/tvhealth.sh"
timeout 10 adb -s "$SERIAL" shell pidof "$PKG" >/dev/null 2>&1 || log "WARN: app 进程未运行，将冷启动"
adbsh 'am force-stop '"$PKG" >/dev/null 2>&1
# fix-watchdog-race (2026-12-15, r4)：force-stop 后看家狗 ~1s 补位，其过渡窗
# （约 t0.5~4s）内 am start 会被拉回（实测数据与策略见 tvlaunch.sh 头部注释；
# delay=0 立即启动输赢不定，delay=1 必丢，delay≥5 稳定）。静置 6s 越过过渡窗
# 再启动，与 tvlaunch --cold 同策略——阶段 3 三连击每次预检不再掷竞态硬币。
sleep 6
# fix-repro-launch (2026-12-13)：旧实现 stderr 丢弃且单次不重试，瞬时失败（实测
# 20:40:02）直接判 FAIL 且无从诊断。改为：stderr 留证 + 有界重试 ×3。启动是
# 复现的前置条件而非复现判据本身——3/3 errcode 判据不变，不追假阳性。
# fix-repro-launch (2026-12-15, r2)：旧写法 `timeout 20 adbsh ...` —— timeout
# 无法执行 shell 函数（rc=127「无法运行命令 "adbsh"」），重试 ×3 全部失败，
# App 从未被启动（上轮证据 /tmp/acceptance-20261213-203944/e2e-verify/
# repro-20261213-205438/am-start.log 三连错误行）→ 上轮 REPRO_NOT_FOUND 不可信。
# 改直调 adb；stderr 留证与重试 ×3 策略不变，errcode 判据不放宽。
launch_log="$EVID/am-start.log"
: > "$launch_log"
launch_ok=0
for launch_attempt in 1 2 3; do
  if timeout 20 adb -s "$SERIAL" shell "am start -n $PKG/.MainActivity" >>"$launch_log" 2>&1; then
    launch_ok=1
    break
  fi
  log "WARN: am start 第 $launch_attempt 次失败，2s 后重试（stderr 见 $launch_log）"
  sleep 2
done
(( launch_ok == 1 )) || fail "am start MainActivity 连续 3 次失败（stderr: $launch_log）"
wait_activity "$PKG/.MainActivity" 25 || fail "MainActivity 未在前台稳定（25s）——检查 app 是否崩溃/被桌面抢占"
log "OK: MainActivity 已在前台"

metrics_snapshot before

# ---------- 1. 进入目标视频 ----------
if [[ "$VIA" == "history" ]]; then
  # fix-history-entry (2026-12-15, r4)：旧锚点「个人中心→历史」不存在——mine 覆盖页
  # （page_account.xml）实机 dump 核实（repro-20261215-162048/ui_profile.xml）只有
  # 我的资产/权益中心/直播广场/退出登录，无历史行。真实入口 = 首页「精选」tab 的
  # 历史块（JxHistoryBlock，GM-025/off_12_jx.xml）：视频卡 CENTER → 续播
  # （onPlayHistory 携 bvid/cid/progress）；入口卡「历史记录」→ HistoryActivity
  # 全量列表。路径：tap 精选 tab → 历史块找 TITLE 卡（折叠线下则 DPAD 下滚再
  # dump）→ 找不到卡则入口卡进 HistoryActivity → tap 卡 → 公共尾部等 PlayerActivity。
  ui_dump ui_home.xml || fail "主页 ui dump 失败"
  if ! xy="$(find_text_center "$EVID/ui_home.xml" "精选")"; then
    fail "主页 tab 行无「精选」锚点——历史块不可达（tab 行结构变了？）"
  fi
  log "入口: tap 「精选」tab @ $xy"
  # shellcheck disable=SC2086
  timeout 15 "$TOOLS/tvtap.sh" $xy >/dev/null 2>&1 || true
  sleep 4   # 精选页加载 + 历史块数据（HomeFetchGate ≥2s 门控 + fetchHistory）
  ui_dump ui_jx.xml || fail "精选页 ui dump 失败"
  HIST_XML=""
  if ui_has_text "$EVID/ui_jx.xml" "$TITLE"; then
    HIST_XML="$EVID/ui_jx.xml"
    log "精选页历史块直接命中 '$TITLE'"
  else
    # 可能在折叠线下（RecyclerView 懒加载，屏外节点不入 dump）：下滚入视口再抓
    for ((i=0; i<6; i++)); do adbsh input keyevent 20 >/dev/null 2>&1; sleep 0.4; done
    ui_dump ui_jx2.xml || fail "精选页下滚后 dump 失败"
    if ui_has_text "$EVID/ui_jx2.xml" "$TITLE"; then
      HIST_XML="$EVID/ui_jx2.xml"
      log "精选页历史块下滚后命中 '$TITLE'"
    elif xy_ent="$(find_text_center "$EVID/ui_jx2.xml" "历史记录")"; then
      # 兜底：入口卡 → HistoryActivity 全量历史
      log "历史块无 '$TITLE' 卡——tap 入口卡「历史记录」进历史页"
      # shellcheck disable=SC2086
      timeout 15 "$TOOLS/tvtap.sh" $xy_ent >/dev/null 2>&1 || true
      sleep 3
      # fix-entry-tap (2026-12-15, acceptance-final2 续跑)：feed 变化后 DPAD_DOWN×6 可能
      # 不移焦（焦点滞留 banner、页面仅滚 15px，对照 run1 滚 450px 焦点跟走），此时 tap
      # 入口卡只移焦不点击（同 L399 视频卡路径已知坑）。补救：未进页先 dump 留存现场
      # （ui_jx3.xml，补救前真实现场），再按焦点分流——入口卡已获焦→CENTER 激活；
      # 焦点未落入口（仍在别处）→重打 tap（避免 CENTER 误开 banner 等异页）。
      if ! wait_activity "HistoryActivity" 2; then
        ui_dump ui_jx3.xml || true
        if ! wait_activity "HistoryActivity" 1; then
          entry_focused="$(python3 -c '
import sys, xml.etree.ElementTree as ET
try:
    root = ET.parse(sys.argv[1]).getroot()
except Exception:
    print("0"); sys.exit(0)
def has_focused_entry(node, in_entry=False):
    rid = node.attrib.get("resource-id", "")
    cur_in = in_entry or ("jx_hist_entry_root" in rid)
    if cur_in and node.attrib.get("focused") == "true":
        return True
    return any(has_focused_entry(ch, cur_in) for ch in node)
print("1" if has_focused_entry(root) else "0")
' "$EVID/ui_jx3.xml" 2>/dev/null || echo "0")"
          if [ "$entry_focused" = "1" ]; then
            log "入口卡已获焦但未开页——补 DPAD_CENTER 激活 (dump: ui_jx3.xml)"
            adbsh input keyevent 23 >/dev/null 2>&1 || true
            sleep 2
          else
            log "入口卡 tap 后未获焦且未进 HistoryActivity——重打 tap (dump: ui_jx3.xml)"
            # shellcheck disable=SC2086
            timeout 15 "$TOOLS/tvtap.sh" $xy_ent >/dev/null 2>&1 || true
            sleep 2
          fi
        fi
      fi
      wait_activity "HistoryActivity" 15 || fail "未进入 HistoryActivity（入口卡 tap 与兜底均未生效？dump: ui_jx2.xml/ui_jx3.xml）"
      ui_dump ui_hist.xml || fail "历史页 ui dump 失败"
      # fix-history-scroll (2026-12-15, acceptance-final2)：历史卡为横向 RecyclerView（官方 rv_cards，
      # 首屏仅 ~3 卡；懒加载——屏外节点不入 dump）。实证（repro-20261215-191736/ui_hist.xml 第 3 卡
      # 进度条被 x=1920 屏缘截断；手指右→左横滑 1 次后即命中，见
      # /tmp/acceptance-final2-verify/va-04-hist-v1.xml）：旧版只 dump 首屏即 fail，把「屏外」
      # 误判为「未入库」。修复：在 rv_cards 区内横滑（右→左）推进卡片流，每滑一次重 dump 再查，
      # 至多 12 次；仍未命中照旧 fail——只补全搜索范围，不放宽判据。
      max_hist_swipes=12
      hist_swipes=0
      while ! ui_has_text "$EVID/ui_hist.xml" "$TITLE"; do
        if (( hist_swipes >= max_hist_swipes )); then break; fi
        swipe_box="$(python3 -c '
import re, sys, xml.etree.ElementTree as ET
xml_path = sys.argv[1]
try:
    root = ET.parse(xml_path).getroot()
    for elem in root.iter("node"):
        rid = elem.attrib.get("resource-id", "")
        if not (rid == "rv_cards" or rid.endswith("/rv_cards")):
            continue
        m = re.match(r"^\[(\d+),(\d+)\]\[(\d+),(\d+)\]$", elem.attrib.get("bounds", ""))
        if not m:
            continue
        x0, y0, x1, y1 = map(int, m.groups())
        width = x1 - x0
        if width < 200 or y1 <= y0:
            continue
        # 步距 ~50% 视口宽（下限 300px）：相邻视口保持 ≥1 卡重叠，横滑不跳过目标卡
        delta = max(300, width // 2)
        sx_from = x1 - 40
        sx_to = max(x0 + 40, sx_from - delta)
        if sx_from > sx_to:
            print(sx_from, sx_to, (y0 + y1) // 2)
            sys.exit(0)
except Exception:
    pass
print(1860, 800, 430)
' "$EVID/ui_hist.xml")"
        read -r sx_from sx_to sy <<<"$swipe_box"
        [[ "$sx_from" =~ ^[0-9]+$ && "$sx_to" =~ ^[0-9]+$ && "$sy" =~ ^[0-9]+$ ]] \
          || fail "历史页滑动坐标解析无效: '$swipe_box'"
        adbsh input swipe "$sx_from" "$sy" "$sx_to" "$sy" 400 >/dev/null 2>&1
        hist_swipes=$((hist_swipes + 1))
        sleep 1.2
        ui_dump ui_hist.xml || fail "历史页滑动 #$hist_swipes dump 失败"
      done
      ui_has_text "$EVID/ui_hist.xml" "$TITLE" \
        || fail "历史页横滑 $hist_swipes 次后仍无 '$TITLE'——先用 --via search 播一次入库，或换 TITLE/BV"
      HIST_XML="$EVID/ui_hist.xml"
    else
      fail "精选页历史块无 '$TITLE' 且无「历史记录」入口卡（dump: ui_jx2.xml）"
    fi
  fi
  # fix-history-entry (r4)：rid 过滤精确锁定视频卡（tv_jx_hist_card_title）；
  # 未命中（如 HistoryActivity 兜底页 rid 结构不同）回退普通文本匹配。
  if ! xy="$(find_text_center_rid "$HIST_XML" "$TITLE" "tv_jx_hist_card_title")"; then
    log "WARN: rid 过滤未命中视频卡（或为 HistoryActivity 页）——回退普通文本匹配"
    xy="$(find_text_center "$HIST_XML" "$TITLE")" || fail "$HIST_XML 中未找到 '$TITLE' 节点"
  fi
  log "tap 历史卡 '$TITLE' @ $xy"
  # shellcheck disable=SC2086
  timeout 15 "$TOOLS/tvtap.sh" $xy >/dev/null 2>&1 || true
  sleep 1.5
  # 同搜索路径已知坑：tap 可能只移焦不开页，补 DPAD_CENTER
  if ! adbsh 'dumpsys activity activities | grep mResumedActivity | head -1' | grep -q "PlayerActivity"; then
    adbsh input keyevent 23 >/dev/null 2>&1
    sleep 1
  fi
else
  # 搜索入口
  # fix-repro-home-ready (2026-12-18): force-stop+冷启动后首页顶栏/气泡数据异步
  # 渲染（风控闸门 ≥2s），旧实现单次 dump 过早会「未见搜索入口→兜底 tap」并
  # 未进 SearchActivity 假 FAIL（diag-repro2 实证）。最多等待 12s 直到锚点出现。
  xy=""
  htry=0
  while (( htry < 8 )); do
    ui_dump ui_home.xml || fail "主页 ui dump 失败"
    if xy="$(find_text_center "$EVID/ui_home.xml" "搜索")"; then
      break
    fi
    xy=""
    htry=$((htry + 1))
    sleep 1.5
  done
  if [[ -n "$xy" ]]; then
    log "tap 搜索入口 @ $xy"
    # shellcheck disable=SC2086
    timeout 15 "$TOOLS/tvtap.sh" $xy >/dev/null 2>&1 || true
  else
    timeout 15 "$TOOLS/tvtap.sh" 158 66 || true   # 兜底：已知主页搜索气泡坐标
    log "WARN: dump 未见搜索入口，用兜底坐标 (158,66)"
  fi
  sleep 1.5
  if ! wait_activity "SearchActivity" 15; then
    log "WARN: 未进入 SearchActivity——复点搜索入口并重试一次"
    timeout 15 "$TOOLS/tvtap.sh" 158 66 >/dev/null 2>&1 || true
    wait_activity "SearchActivity" 15 || fail "未进入 SearchActivity"
  fi
  ui_dump ui_search.xml || fail "搜索页 ui dump 失败"
  # 聚焦输入框（旧路径保留；锚点缺失无害——dispatchKeyEvent 在 Activity 级
  # 接管，与输入框焦点无关）
  if xy="$(find_text_center "$EVID/ui_search.xml" "输入关键字")"; then
    # shellcheck disable=SC2086
    timeout 15 "$TOOLS/tvtap.sh" $xy >/dev/null 2>&1 || true
  fi
  sleep 0.5

  # fix-repro-input (2026-12-15, r2): 策略⓪ BV 直搜（主策略）。动机与证据见
  # 上方 dump_search_text 注释块——关键词空格路径在本机实测已坏。
  bv_hit=0
  RES_CUR=""
  if [[ "$BV" =~ ^[A-Za-z0-9]+$ ]]; then
    clear_input_box "$EVID/ui_search.xml"
    adbsh input text "$BV" >/dev/null 2>&1 || log "WARN: BV 键入命令失败"
    sleep 1
    ui_dump ui_bv_typed.xml || fail "BV 键入后 dump 失败"
    bv_typed="$(dump_search_text "$EVID/ui_bv_typed.xml")"
    if [[ "$bv_typed" == "$BV" ]]; then
      adbsh input keyevent 66 >/dev/null 2>&1   # ENTER 触发搜索
      sleep 3
      RES_CUR="$EVID/ui_res_bv.xml"
      ui_dump ui_res_bv.xml || fail "BV 搜索结果页 dump 失败（设备可能冻结）"
      RES_CUR="$(res_dump_retry "$RES_CUR" ui_res_bv)"
      if ui_has_text "$RES_CUR" "$TITLE"; then
        bv_hit=1
        log "OK: BV 直搜命中 '$TITLE'（$BV）"
      else
        log "WARN: BV 直搜结果未见 '$TITLE'——回退关键词路径"
      fi
    else
      log "WARN: BV 键入失真（typed='$bv_typed' 期望 '$BV'）——回退关键词路径"
    fi
  else
    log "WARN: BV='$BV' 含非字母数字字符——跳过 BV 直搜，走关键词路径"
  fi

  # 策略① 关键词路径（回退）：原分段键入+按段校验保留，加失真检测。
  if (( bv_hit == 0 )); then
    [[ -n "$KW" ]] || fail "KW 为空"
    ui_dump ui_search2.xml || fail "回退关键词路径：搜索页 dump 失败"
    clear_input_box "$EVID/ui_search2.xml"
    IFS=' ' read -ra KW_TOKS <<< "$KW"
    first=1
    for tok in "${KW_TOKS[@]}"; do
      (( first == 0 )) && adbsh input keyevent 62 >/dev/null 2>&1   # 段间 KEYCODE_SPACE（本机实测成 'A'，见上）
      adbsh input text "$tok" >/dev/null 2>&1 || fail "input text '$tok' 失败"
      first=0
      sleep 0.3
    done
    sleep 1
    ui_dump ui_typed.xml || fail "输入后 dump 失败"
    # 校验：每个无空格关键词段都应出现在 dump（空格可能渲染差异，按段校验）
    for tok in "${KW_TOKS[@]}"; do
      ui_has_text "$EVID/ui_typed.xml" "$tok" || fail "关键词段 '$tok' 未出现在输入框（键入失败？）"
    done
    # fix-repro-input: 失真检测——段拼接（去空格）≠ 输入框实际文本则 WARN
    kw_joined="$(tr -d ' ' <<< "$KW")"
    kw_typed="$(dump_search_text "$EVID/ui_typed.xml")"
    [[ "$kw_typed" == "$kw_joined" ]] || log "WARN: 输入框文本 '$kw_typed' ≠ 期望 '$kw_joined'——键入路径失真（继续尝试搜索）"
    adbsh input keyevent 66 >/dev/null 2>&1   # ENTER 触发搜索
    sleep 3
    log "OK: 已提交搜索 '$KW'，查找 '$TITLE'"
    RES_CUR="$EVID/ui_res.xml"
    ui_dump ui_res.xml || fail "搜索结果页 dump 失败（设备可能冻结）"
    RES_CUR="$(res_dump_retry "$RES_CUR" ui_res)"
  fi
  # 结果查找三级策略：①默认序首页 → ②「播放多」chip(order=click) → ③深滚动
  # （实测 order=click 下 '4K 120FPS HDR10' 的目标视频居首页第 1；默认序在第 2 页第 14）
  # fix-repro-input: RES_CUR 由上面两条路径之一给出（BV 结果页或关键词结果页），
  # 均已过「加载失败」重试。
  local_found=0
  RES_XML=""
  if ui_has_text "$RES_CUR" "$TITLE"; then
    local_found=1; RES_XML="$RES_CUR"
  fi
  if (( local_found == 0 )); then
    if xy="$(find_text_center "$RES_CUR" "播放" 300)"; then
      log "chip: tap 排序 chip（含'播放'）@ $xy → order=click 重查"
      # shellcheck disable=SC2086
      timeout 15 "$TOOLS/tvtap.sh" $xy >/dev/null 2>&1 || true
      sleep 2.5
      ui_dump ui_res_click.xml || fail "chip 切换后 dump 失败"
      if ui_has_text "$EVID/ui_res_click.xml" "$TITLE"; then
        local_found=1; RES_XML="$EVID/ui_res_click.xml"
      fi
    else
      log "WARN: dump 未见排序 chip（含'播放'），跳过 chip 策略"
    fi
  fi
  if (( local_found == 0 )); then
    log "深滚动查找 '$TITLE'（粗批 6×10 DPAD_DOWN + 细步 12×1；2 列网格+懒加载第 2 页）"
    for batch in 1 2 3 4 5 6; do
      for ((k=0; k<10; k++)); do adbsh input keyevent 20 >/dev/null 2>&1; sleep 0.25; done
      ui_dump "ui_scroll_c$batch.xml" || fail "滚动 dump 失败（设备可能冻结）"
      if ui_has_text "$EVID/ui_scroll_c$batch.xml" "$TITLE"; then
        local_found=1; RES_XML="$EVID/ui_scroll_c$batch.xml"; break
      fi
    done
    if (( local_found == 0 )); then
      for ((k=0; k<12; k++)); do
        adbsh input keyevent 20 >/dev/null 2>&1; sleep 0.4
        ui_dump "ui_scroll_f$k.xml" || fail "细滚动 dump 失败"
        if ui_has_text "$EVID/ui_scroll_f$k.xml" "$TITLE"; then
          local_found=1; RES_XML="$EVID/ui_scroll_f$k.xml"; break
        fi
      done
    fi
  fi
  (( local_found == 1 )) || fail "搜索未找到 '$TITLE'（BV直搜/默认序/播放多chip/深滚动72位均无）——换 KW/TITLE/BV 或用 --via history"
  xy="$(find_text_center "$RES_XML" "$TITLE")"
  log "tap 结果行 '$TITLE' @ $xy"
  # shellcheck disable=SC2086
  timeout 15 "$TOOLS/tvtap.sh" $xy >/dev/null 2>&1 || true
  sleep 1.5
  # 已知坑：联想行 tap 只移焦，需再按 DPAD_CENTER
  if ! adbsh 'dumpsys activity activities | grep mResumedActivity | head -1' | grep -q "PlayerActivity"; then
    adbsh input keyevent 23 >/dev/null 2>&1
    sleep 1
  fi
fi

# ---------- 2. 等待播放器并起播 ----------
wait_activity "PlayerActivity" "$T_PLAYER" || fail "未进入 PlayerActivity（$T_PLAYER s）——视频卡可能点错或加载失败（重按 23 可恢复，人工复核）"
log "OK: PlayerActivity 已在前台"

# fix-hint-capture (2026-12-15, r4)：实时捕获循环。降级提示胶囊仅存活 1.85s
# （showHint 1600ms + 250ms 淡出 → GONE，PlayerActivity:11847/:926-937）；双
# 4K 编码 errcode 在起播后 ~1-2s 即出现、级联 ~6s 内收敛——全部早于 T_PLAY
# sleep 后的首次 metrics 轮询，其后 ui-at-failure + 18s 级联捕获会错过全部
# 提示窗（实测 repro-20261215-162420：级联 5 帧 0 提示）。故 PlayerActivity
# 确认后立即起后台 dump 循环（周期 = dump 耗时 + 0.25s ≈ 2.5-3.5s），覆盖
# 起播 → errcode → 级联 → 降档收敛全程；HIT 检出后停，交接背靠背级联捕获
# （uiautomator 不允许并发 dump）。帧存 ui-live-NNN.xml、时刻存
# live-timeline.tsv，下方锚点检查一并扫描。不改变 PASS/FAIL 判据。
rm -f "$EVID/.stop-live" "$EVID/live-timeline.tsv"
(
  n=0
  while [[ ! -f "$EVID/.stop-live" ]] && (( n < 120 )); do
    n=$((n+1))
    if ui_dump "$(printf 'ui-live-%03d.xml' "$n")" >/dev/null 2>&1; then
      printf '%s\t%s\n' "$n" "$(date +%s)" >> "$EVID/live-timeline.tsv"
    fi
    sleep 0.25
  done
) &
LIVE_PID=$!
trap 'touch "$EVID/.stop-live" 2>/dev/null; wait "$LIVE_PID" 2>/dev/null || true' EXIT

metrics_snapshot mid0
# 起播观察（fix-repro-audio-start, 2026-12-18）：按 audio 侧证据判定是否已自动起播；
# 已起播绝不发送 DPAD_CENTER（旧逻辑只看 metrics 无 OMX.MS 记录就发 OK，实证会把
# state:started 的 AudioTrack 打回 paused，导致后续 120s 永无 errcode）。
audio_started=0
for ((ai = 0; ai < T_PLAY; ai++)); do
  if app_audio_started; then
    audio_started=1
    break
  fi
  sleep 1
done
if (( audio_started == 1 )); then
  log "检测到 AudioTrack 已开始播放（自动起播）——不发送 DPAD_CENTER（避免误暂停）"
else
  log "T_PLAY=${T_PLAY}s 内未见 AudioTrack 活动——可能 autoplay 关（封面预览态），发送 DPAD_CENTER 手动起播"
  adbsh input keyevent 23 >/dev/null 2>&1
  sleep "$T_PLAY"
fi
timeout 20 "$TOOLS/tvscreen.sh" "$EVID/shot-after-open.png" >/dev/null 2>&1 || log "WARN: 截图失败（播放中黑屏属预期）"

# ---------- 3. 观察窗：等待解码族错误 ----------
log "观察窗 ${T_FAIL}s：轮询 metrics 新增 errcode …"
t=0
HIT=""
while (( t < T_FAIL )); do
  metrics_snapshot "poll-$t"
  if HIT="$(new_errcodes "$EVID/metrics-before.txt" "$EVID/metrics-poll-$t.txt")" && [[ -n "$HIT" ]]; then
    log "HIT: 观察 ${t}s 出现新 errcode 条目："
    printf '%s\n' "$HIT" | sed 's/^/    /'
    break
  fi
  HIT=""
  sleep 6; t=$((t+6))
done
metrics_snapshot after

if [[ -n "$HIT" ]]; then
  # fix-hint-capture (r4)：停实时捕获循环——前台背靠背级联捕获接管 dump
  # （uiautomator 不允许并发 dump；实时循环已覆盖起播→errcode 窗）。
  if [[ -n "${LIVE_PID:-}" ]]; then
    touch "$EVID/.stop-live"
    wait "$LIVE_PID" 2>/dev/null || true
    LIVE_PID=""
  fi
  # 失败形态快照：UI dump（错误页/降级提示文案）
  ui_dump ui-at-failure.xml >/dev/null 2>&1 || log "WARN: ui-at-failure dump 失败（锚点检查跳过该帧）"

  # fix-cascade-capture (2026-12-15, r4)：失败后级联密集捕获。降级提示胶囊
  # （showHint）仅 1600ms + 250ms 淡出即 GONE（PlayerActivity.java:11847/926-937），
  # 而降级级联（同档换编码→再换→降档）的提示窗散布在 errcode 后约 0~16s——
  # 单次 dump 大概率错过。errcode 命中后背靠背 dump（周期= dump 耗时）连抓 18s，
  # 帧存 ui-cascade-NNN.xml、时刻存 cascade-timeline.tsv，供 verify_fallback A 断言
  # 与降级路径描述取证。不改变 PASS/FAIL 判据（errcode 已命中即 PASS）。
  casc_t0=$(date +%s)
  casc_n=0
  : > "$EVID/cascade-timeline.tsv"
  while (( $(date +%s) - casc_t0 < 18 )); do
    casc_n=$((casc_n+1))
    casc_f="$(printf 'ui-cascade-%02d.xml' "$casc_n")"
    if ui_dump "$casc_f" >/dev/null 2>&1; then
      printf '%s\t%s\n' "$(date +%s)" "$casc_f" >> "$EVID/cascade-timeline.tsv"
    fi
  done
  log "级联捕获完成: ${casc_n} 帧（18s 窗；时间线 $EVID/cascade-timeline.tsv）"

  # 锚点检查：ui-at-failure + 全部级联帧 + 实时捕获帧（fix-hint-capture r4：
  # live 帧覆盖起播→errcode 窗，是提示胶囊的主要取证源；去重汇总，判据文案不变）
  # r5：终态锚点扩展——「播放失败」/「ERROR_CODE_」覆盖 ExoPlayer 通用错误页
  # （实测形态「播放失败：错误码 1004(ERROR_CODE_FAILED_RUNTIME_CHECK)｜重试」，
  #  repro-20261215-164811；旧锚点仅「播放解码失败」会漏检这类终态页）。
  HINT_FOUND=""
  FATAL_FOUND=0
  for xmlf in "$EVID/ui-at-failure.xml" "$EVID"/ui-cascade-*.xml "$EVID"/ui-live-*.xml; do
    [[ -f "$xmlf" ]] || continue
    for anchor in "播放解码异常" "正在切换编码" "已切换" "已降档" "软解" "播放解码失败" "播放失败" "ERROR_CODE_"; do
      if ui_has_text "$xmlf" "$anchor"; then
        log "  $(basename "$xmlf") 含: $anchor"
        case "$anchor" in
          "播放解码失败"*|"播放失败"*|"ERROR_CODE_"*) FATAL_FOUND=1 ;;
          *) HINT_FOUND="${HINT_FOUND}${HINT_FOUND:+|}$anchor" ;;
        esac
      fi
    done
  done
  # 同锚点多帧重复命中去重（保持 HINT_SEEN 单值语义）
  if [[ -n "$HINT_FOUND" ]]; then
    HINT_FOUND="$(printf '%s' "$HINT_FOUND" | tr '|' '\n' | sort -u | paste -sd'|' -)"
  fi
  [[ -n "$HINT_FOUND" ]] && printf 'HINT_SEEN=%s\n' "$HINT_FOUND"
  (( FATAL_FOUND == 1 )) && printf 'FATAL_SEEN=1\n'
  log "PASS: 解码族错误（4001-4005 族，典型 4003）已复现"
  log "  候选: BV=$BV  新 errcode 条目数: $(printf '%s\n' "$HIT" | grep -c 'errcode=-')"
  printf 'EVID_DIR=%s\n' "$EVID"
  exit 0
fi

# 未复现：给出诊断线索
log "诊断：观察窗内无新增 errcode。检查项："
log "  1) metrics 是否有新播放会话（可能视频没起播）: $(grep -c 'codec=' "$EVID/metrics-after.txt" 2>/dev/null || echo '?')"
log "  2) 实际播放分辨率是否 4K（非 4K 档不会命中 4K 轨）:"
grep -E 'width=38[0-9][0-9]|width=76[0-9][0-9]' "$EVID/metrics-after.txt" 2>/dev/null | tail -3 | sed 's/^/     /' || log "     （无 4K 及以上分辨率条目）"
fail "未复现解码族错误（${T_FAIL}s 观察窗）——素材可能未命中问题轨/设备状态异常，证据见 $EVID"
