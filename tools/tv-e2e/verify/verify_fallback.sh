#!/usr/bin/env bash
# verify_fallback.sh — 在 repro4003.sh 复现解码族错误成功后，断言 App 自动降级并恢复播放。
#
# ── 断言模型（r5 诚实化改造，2026-12-15）────────────────────────────────────
# 本固件（TCL tcl_m7642）上「用户可见降级提示」的 UI 捕获是结构性受限的：
# 提示胶囊仅存活 ≈1.85s（PlayerActivity.java:11847 showHint 1600ms + :930
# 250ms 淡出→GONE），而 uiautomator dump 周期实测 3.5-4s——抓不到不等于机制
# 没触发。因此把「用户可见提示」与「机制触发证据」拆成两条独立断言，分开报告：
#
#   A.  用户可见降级提示（提示文案捕获）：
#       UI dump 含「播放解码异常/正在切换编码/已切换…/已降档…/软解」之一
#       （证据源 = repro 失败时 dump + 级联密集帧 ui-cascade-*/ui-live-* +
#        本脚本观察窗密集 dump，多源合并）。
#       判定：捕获到 → PASS；未捕获 → UNVERIFIED(CAPTURE_LIMITED)（如实输出
#       受限原因）。⚠ 本断言绝不因抓不到而判 FAIL（固件捕获窗限制，非机制
#       失败证据），也绝不把"机制已触发"（A2）当作"提示已捕获"判 PASS。
#   A2. 降级机制证据（metrics 级联，a2_cascade.py 评估）：
#       media.metrics before/after diff（repro 源为主 + fb 窗并集）证明级联
#       真实触发：同档换编码（HEVC→AVC）/ 降档换分辨率 / 音频重准备（latency），
#       与失败条目同 pid。判定：有证据 → PASS；有源零证据 → FAIL；
#       源缺失 → UNVERIFIED。⚠ 这是「机制触发」证据，不是「用户可见提示」
#       证据——与 A 分开输出，绝不互相顶替。
#   B.  不存在最终错误页（终态文案锚点：「播放解码失败」=app 降档穷尽 showError；
#       「播放失败」/「ERROR_CODE_」=ExoPlayer 通用错误页，实测形态
#       「播放失败：错误码 1004(ERROR_CODE_FAILED_RUNTIME_CHECK)：Unexpected
#       runtime error｜重试」——r5 验收实测 repro-20261215-164811，旧锚点漏检）。
#       证据源 = repro 级联帧（B源1）∪ 观察窗帧（B源2），任一命中即 FAIL。
#       判定：无终态文案 → PASS；出现 → FAIL。
#   C.  播放连续性（已恢复）：
#       主路径 = 进度秒推进（tv_time_current 两次 dump 间递增）；但本固件
#       bottom_bar（含 tv_time_current）在播放中/唤醒/暂停三态均不进 uiautomator
#       dump（固件 accessibility 层限制，实测 showMenu 置 VISIBLE 仍不现），
#       进度秒路径在本设备结构性不可用——有效主判据 = 播放连续性探针：
#       间隔 20s 双采样 AudioTrack state:started + app CPU%，双 started 且
#       任一 CPU>5% → PASS（证据源替代，记录 cont-probe.tsv）。两路皆否 → FAIL。
#   D.  （加分项，单独报告不计入判定）fb 窗 metrics diff 出现新 codec 实例条目。
#
# ── VERDICT 语义（诚实分层；为什么不能叫纯 PASS）────────────────────────────
#   PASS                     exit 0  A/A2/B/C 全过（提示捕获+机制证据+无终态页+连续性）
#   PASS_WITH_UNVERIFIED_A   exit 2  A2/B/C 全过，A 未捕获（本固件常态）。
#                            机制触发有确定性证据，但「用户确实看到了提示」
#                            这一 UX 事实未验证——不能叫纯 PASS，因为 A 的
#                            证据不存在（捕获窗 1.85s < dump 周期 3.5-4s）。
#   PASS_WITH_UNVERIFIED_A2  exit 2  A 捕获到但 A2 无 metrics 证据（矛盾态：
#                            UI 直接证据在，机制证据缺——按未完全验证处理）。
#   UNVERIFIED               exit 2  A2 源缺失且 A 未捕获等：机制与提示都无
#                            证据（B/C 可能仍过）——不得当 PASS。
#   FAIL                     exit 1  B 出现终态错误页 / C 播放未恢复 /
#                            （A2=FAIL 且 A 未捕获）机制无证据——确定性失败。
#
# 用法（必须经设备锁，脚本自带锁自守护）：
#   tools/tv-e2e/tvlock.sh tools/tv-e2e/verify/verify_fallback.sh
#   tools/tv-e2e/tvlock.sh tools/tv-e2e/verify/verify_fallback.sh --skip-repro  # 复用刚跑过的复现态
# 环境变量与 repro4003.sh 相同（BV/TITLE/KW/VIA/TV_ADB_SERIAL/TV_EVID_DIR）；
# 搜索接口被风控时可 REPRO_VIA=history 走历史入口（透传给内部 repro4003）。
set -uo pipefail

SERIAL="${TV_ADB_SERIAL:-127.0.0.1:15555}"
PKG="com.wintersold1er.bilitv"
EVID_ROOT="${TV_EVID_DIR:-/tmp/e2e-verify}"
TS="$(date +%Y%m%d-%H%M%S)"
EVID="$EVID_ROOT/fallback-$TS"
WINDOW="${FB_WINDOW:-150}"     # 降级观察窗（秒）
SKIP_REPRO=0

# fix-log-stdout (2026-12-15, r3): 同 repro4003.sh——log 改 stderr，防 $() 捕获污染返回值。
log()  { printf '[%s] %s\n' "$(date +%H:%M:%S)" "$*" >&2; }
fail() { printf 'FAIL: %s\n证据目录: %s\n' "$*" "$EVID" >&2; exit 1; }

# ---------- 锁自守护：未持锁则无条件在 tvlock 下重入 ----------
# 缺陷修复（2026-12-13, worker-deploy-verify）：与 repro4003.sh 同一缺陷——旧实现
# `flock -n` 探测在锁被其他成员持有时失败，脚本无锁继续跑，串行化被静默破坏。
# 改为显式持锁标志 TV_LOCK_HELD（tvlock.sh:22 向子命令 export），无标志即重入。
# 注意：本块必须位于参数解析之前——解析的 shift 会消耗 "$@"，若放在解析后，
# 重入 tvlock 时 --skip-repro 等标志会静默丢失（worker-deploy-verify 实测发现）。
if [[ "${TV_LOCK_HELD:-0}" != "1" ]]; then
  exec "$(dirname "$0")/../tvlock.sh" "$0" "$@"
fi

while [[ $# -gt 0 ]]; do
  case "$1" in
    --skip-repro) SKIP_REPRO=1; shift ;;
    *) fail "未知参数: $1（支持 --skip-repro）" ;;
  esac
done

mkdir -p "$EVID"

adbsh() { adb -s "$SERIAL" shell "$@"; }

DUMP_RETRIES=2
ui_dump() { # $1=输出文件名（$EVID 下）
  local out="$EVID/$1" i
  for ((i=1; i<=DUMP_RETRIES; i++)); do
    # fix-repro-launch (2026-12-15, r2)：timeout 无法执行 shell 函数（同
    # repro4003.sh 根因，rc=127「无法运行命令」）——改直调 adb，stderr 留证。
    if timeout 20 adb -s "$SERIAL" shell uiautomator dump /sdcard/e2e_ui.xml >>"$EVID/ui-dump.log" 2>&1 \
       && timeout 10 adb -s "$SERIAL" pull /sdcard/e2e_ui.xml "$out" >/dev/null 2>&1 \
       && [[ -s "$out" ]]; then
      return 0
    fi
    sleep 1
  done
  return 1
}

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

metrics_snapshot() { # $1=tag
  # fix-repro-launch (2026-12-15, r2)：同上根因；且旧写法 stderr 写进快照文件
  # 本身会污染 diff 判据。改直调 adb；失败 stderr 单独留证 + 显式标记。
  local f="$EVID/metrics-$1.txt" rc=0
  timeout 30 adb -s "$SERIAL" shell dumpsys media.metrics >"$f" 2>"$f.stderr" || rc=$?
  if (( rc != 0 )); then
    log "WARN: metrics 快照 $1 失败 rc=$rc（stderr 留证: $f.stderr）"
    printf 'SNAPSHOT_FAILED rc=%s\n' "$rc" >>"$f"
  else
    rm -f "$f.stderr"
  fi
}

# 从 dump 提取播放进度秒数。
# 缺陷修复（2026-12-13, worker-deploy-verify）：旧实现对所有时间文本取「最大」秒数，
# 而播放器同时有两个 TextView——tv_time_current（递增）+ tv_time_total（常量，
# 如 "/ 46:32"，见 PlayerActivity.java:4517-4523）——取 max 必然命中 total，
# 两次采样恒相等 → C 断言恒假 FAIL。
# 主路径：按 resource-id 精确取 tv_time_current（com.wintersold1er.bilitv:id/tv_time_current）；
# 回退路径：取不到/文本不可解析（如直播态 "● …"）时取所有时间文本中的「最小」值；
# 两路径均保留 y>=100 排除状态栏时钟（避免整点跳变假阳性）。
# ⚠ r5 注：本固件 bottom_bar（含 tv_time_current）三态均不进 dump（固件
# accessibility 层限制），本函数在播放态恒不可解析——C 的有效主判据是
# 下方的播放连续性探针，不是本函数。保留本路径仅为其它固件/状态兜底。
progress_sec() { # $1=xml → 输出秒数；不可解析输出空串
  python3 - "$1" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding='utf-8').read()

def parse_sec(text):
    for m in re.finditer(r'(\d{1,2}):(\d{2})(?::(\d{2}))?', text):
        a, bb, c = m.group(1), m.group(2), m.group(3)
        v = int(a) * 3600 + int(bb) * 60 + int(c) if c else int(a) * 60 + int(bb)
        if 0 <= v <= 20 * 3600:   # 合理播放时长上限 20h
            return v
    return None

# 主路径：resource-id 以 :id/tv_time_current 结尾的节点
for n in re.findall(r'<node[^>]*/?>', xml):
    rid = re.search(r'resource-id="([^"]*)"', n)
    if not rid or not rid.group(1).endswith(':id/tv_time_current'):
        continue
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
    if b and int(b.group(2)) < 100:   # 状态栏区域不算进度（防御性保留）
        continue
    for attr in ('text', 'content-desc'):
        t = re.search(attr + r'="([^"]*)"', n)
        if t:
            v = parse_sec(t.group(1))
            if v is not None:
                print(v)
                sys.exit(0)
    break   # 节点存在但文本不可解析（直播态）→ 落回退路径

# 回退路径：所有时间文本中的最小值（y>=100 排除状态栏时钟）
best = None
for n in re.findall(r'<node[^>]*/?>', xml):
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
    if not b or int(b.group(2)) < 100:
        continue
    for attr in ('text', 'content-desc'):
        t = re.search(attr + r'="([^"]*)"', n)
        if not t:
            continue
        v = parse_sec(t.group(1))
        if v is not None and (best is None or v < best):
            best = v
print(best if best is not None else '')
PY
}

# ---------- 0. 前置：复现 ----------
REPRO_EVID=""
if (( SKIP_REPRO == 0 )); then
  log "== 前置：运行 repro4003.sh =="
  REPRO_OUT="$(BV="${BV:-BV1rp4y1e745}" TITLE="${TITLE:-文字大战}" KW="${KW:-HDR10}" \
    "$(dirname "$0")/repro4003.sh" 2>&1)"
  REPRO_RC=$?
  printf '%s\n' "$REPRO_OUT" > "$EVID/repro-output.txt"
  REPRO_EVID="$(printf '%s\n' "$REPRO_OUT" | sed -n 's/^EVID_DIR=//p' | tail -1)"
  if (( REPRO_RC != 0 )); then
    fail "前置复现未成功（repro4003 rc=$REPRO_RC）——降级验证无意义。详见 $EVID/repro-output.txt"
  fi
  log "OK: 前置复现成功（repro 证据: ${REPRO_EVID:-未知}）"
else
  # --skip-repro：取最近的 repro 证据目录
  REPRO_EVID="$(ls -1dt "$EVID_ROOT"/repro-* 2>/dev/null | head -1)"
  [[ -n "$REPRO_EVID" && -d "$REPRO_EVID" ]] || fail "--skip-repro 但未找到既有 repro 证据（$EVID_ROOT/repro-*）"
  log "OK: --skip-repro，复用 repro 证据: $REPRO_EVID"
fi

# ---------- A 源 1：repro 失败时 dump + 级联密集帧的提示证据 ----------
# fix-cascade-capture (2026-12-15, r4)：repro4003 现于 errcode 命中后背靠背密集
# 抓拍 18s（ui-cascade-*.xml，帧时刻见 cascade-timeline.tsv），捕获降级级联的
# 1.85s 提示窗；A 源 1 一并扫描（sort -u 去重汇总，判据文案不变）。
HINT_FROM_REPRO=""
FATAL_FROM_REPRO=""
if [[ -n "$REPRO_EVID" ]]; then
  HINT_FROM_REPRO="$(for xmlf in "$REPRO_EVID/ui-at-failure.xml" "$REPRO_EVID"/ui-cascade-*.xml "$REPRO_EVID"/ui-live-*.xml; do
    [[ -f "$xmlf" ]] || continue
    for anchor in "播放解码异常" "正在切换编码" "已切换" "已降档" "软解"; do
      ui_has_text "$xmlf" "$anchor" && printf '%s\n' "$anchor"
    done
  done | sort -u | paste -sd'|' -)"
  [[ -n "$HINT_FROM_REPRO" ]] && log "A源1(repro dump+级联帧): 已见降级提示 [$HINT_FROM_REPRO]"
  # r5 B源1：repro 级联帧的终态错误页扫描（锚点扩展见脚本头 B 注）。
  # 终态错误页一旦出现即播放已死（无自动恢复路径），后续帧/窗口证据不推翻它；
  # --skip-repro 复用时窗口可能从错误页已挂起的状态才开始，B源1 保证历史证据不漏。
  FATAL_FROM_REPRO="$(for xmlf in "$REPRO_EVID/ui-at-failure.xml" "$REPRO_EVID"/ui-cascade-*.xml "$REPRO_EVID"/ui-live-*.xml; do
    [[ -f "$xmlf" ]] || continue
    for anchor in "播放解码失败" "播放失败" "ERROR_CODE_"; do
      if ui_has_text "$xmlf" "$anchor"; then
        printf '%s\n' "$(basename "$xmlf"):[$anchor]"
        break
      fi
    done
  done | sort -u | paste -sd'|' -)"
  [[ -n "$FATAL_FROM_REPRO" ]] && log "B源1(repro 级联帧): 发现终态错误页 [$FATAL_FROM_REPRO]"
fi

metrics_snapshot fb-start

# ---------- 观察窗：密集 dump 捕获提示 + 进度推进 + 终态检查 ----------
# fix-cascade-capture (2026-12-15, r4)：
#   1) 改墙钟截止循环（原名义 t 累加与墙钟脱节：dump 自身耗时 1.5-4s 未计入）；
#   2) 密集段（前 24s）间隔收紧为 sleep 0.5——实际采样周期 = dump 耗时 + 0.5s。
#      提示胶囊仅存活 1.85s（PlayerActivity.java:11847 showHint 1600ms + :930
#      250ms 淡出后 GONE），原 sleep 2（实际周期 4-6s）命中率过低；
#   3) 进度对前移至密集段结束后立即采（降级级联在 errcode 后约 0-16s 收敛，
#      彼时播放已恢复且视频大概率仍在播）；收尾补采对保留兜底。
#   r5：A 捕获继续尝试（抓到=PASS），抓不到=UNVERIFIED(CAPTURE_LIMITED)，不判 FAIL。
scan_dump() { # $1=dump 文件名（$EVID 下相对名）→ 更新 HINT_LIVE / FATAL_LIVE（全局）
  local dump_file="$1" anchor now
  now=$(( $(date +%s) - win_start ))
  ui_dump "$dump_file" || return 0
  for anchor in "播放解码异常" "正在切换编码" "已切换" "已降档" "软解"; do
    if [[ -z "$HINT_LIVE" ]] && ui_has_text "$EVID/$dump_file" "$anchor"; then
      HINT_LIVE="$anchor"
      log "A源2(观察窗 t=${now}s): 捕获降级提示 [$anchor] → $dump_file"
    fi
  done
  if [[ -z "$FATAL_LIVE" ]]; then
    for anchor in "播放解码失败" "播放失败" "ERROR_CODE_"; do
      if ui_has_text "$EVID/$dump_file" "$anchor"; then
        FATAL_LIVE="t=${now}s $dump_file [$anchor]"
        log "B源2检查(t=${now}s): 发现终态错误页文案 [$anchor] → $dump_file"
        break
      fi
    done
  fi
}

log "降级观察窗 ${WINDOW}s（前 24s 密集捕获[周期≈dump耗时+0.5s]，之后每 5s）…"
HINT_LIVE=""
FATAL_LIVE=""
PROG_A=""
PROG_B=""
win_start=$(date +%s)
dense_end=$(( win_start + 24 ))
win_end=$(( win_start + WINDOW ))
frame=0
# 第一段：密集窗（捕获级联提示/终态文案）
while (( $(date +%s) < dense_end )); do
  frame=$((frame+1))
  scan_dump "$(printf 'ui-t%03d.xml' "$frame")"
  sleep 0.5
done
# 进度对：密集段结束后立即采（间隔真实 3s）——C 直接证据源（本固件恒不可解析，见 progress_sec 注）
ui_dump prog-a.xml || true
PROG_A="$(progress_sec "$EVID/prog-a.xml" 2>/dev/null)"
sleep 3
ui_dump prog-b.xml || true
PROG_B="$(progress_sec "$EVID/prog-b.xml" 2>/dev/null)"
log "进度对(密集段后 t=$(( $(date +%s) - win_start ))s): A=${PROG_A:-不可解析} B=${PROG_B:-不可解析}"
# 第二段：余窗（终态监控，每 5s）
while (( $(date +%s) < win_end )); do
  frame=$((frame+1))
  scan_dump "$(printf 'ui-t%03d.xml' "$frame")"
  sleep 5
done

metrics_snapshot fb-end

# 进度推进补充采样（上面进度对 dump 失败/文本不可解析时兜底）
if [[ -z "$PROG_A" || -z "$PROG_B" ]]; then
  log "WARN: 进度对缺失（A=${PROG_A:-∅} B=${PROG_B:-∅}）——收尾再补采一对"
  ui_dump prog-a2.xml || true
  A2P="$(progress_sec "$EVID/prog-a2.xml" 2>/dev/null)"
  sleep 3
  ui_dump prog-b2.xml || true
  B2P="$(progress_sec "$EVID/prog-b2.xml" 2>/dev/null)"
  PROG_A="${PROG_A:-$A2P}"; PROG_B="${PROG_B:-$B2P}"
fi

# ---------- C 主判据：播放连续性探针 ----------
# fix-verify-c (2026-12-15, r4) + r5 诚实化：进度秒（tv_time_current）在本固件
# 结构性不可测——bottom_bar 在播放中/唤醒(DPAD_UP keyevent 19 → showMenu 置
# bottomBar VISIBLE@7304-7307)/暂停(keyevent 23)三态均不进 uiautomator dump
# （实测 repro-20261215-162656 + 三轮唤醒/暂停探针：仅 top_bar 4 条文本可见；
# showMenu 代码明确置 VISIBLE 仍不现 → 固件 accessibility 层限制，外部不可
# 定性）。进度对不可解析属取证工具链结构性限制，不是播放未恢复的证据。
# 有效主判据 =「播放连续性探针」：间隔 20s 双采样 AudioTrack state:started
# （dumpsys audio）+ 应用 CPU%（top -n 1 -p，$9 列），双 started 且任一
# CPU>5% → C=PASS（证据源替代，记录 cont-probe.tsv 与判定日志）。
# 进度秒若可解析且推进，仍作为更强的直接证据优先采纳。
CONT_EVID=""
if [[ -n "$PROG_A" && -n "$PROG_B" ]] && (( PROG_B > PROG_A )); then
  log "C: 进度秒直接证据成立（${PROG_A}s → ${PROG_B}s，3s 间隔）——无需探针"
else
  if [[ -n "$PROG_A" && -n "$PROG_B" ]]; then
    log "WARN: 进度对可解析但未推进（A=$PROG_A B=$PROG_B）——仍跑探针交叉验证（视频收尾/换集等非降级因素也会造成不推进）"
  else
    log "WARN: 进度对不可解析（bottom_bar 本固件 dump 不可达，三态实测）——启用播放连续性探针（音频+CPU 双采样，20s 间隔）"
  fi
  APP_PID="$(timeout 8 adb -s "$SERIAL" shell pidof com.wintersold1er.bilitv 2>/dev/null | tr -d ' \r\n')"
  cont_sample() { # $1=tag → stdout "<started数> <cpu%>"；同时记 cont-probe.tsv
    local st cpu
    st="$(timeout 10 adb -s "$SERIAL" shell dumpsys audio 2>/dev/null \
      | awk -v p="$APP_PID" '/AudioTrack/ && $0 ~ ("u/pid:[0-9]+/" p " ") && /state:started/ {n++} END {print n+0}')"
    cpu="$(timeout 10 adb -s "$SERIAL" shell "top -n 1 -p ${APP_PID}" 2>/dev/null \
      | sed 's/\x1b\[[0-9;]*m//g' | awk -v p="$APP_PID" '$1==p {gsub(/%/,"",$9); print $9; exit}')"
    printf '%s\t%s\t%s\n' "$1" "${st:-0}" "${cpu:-0}" >> "$EVID/cont-probe.tsv"
    log "  连续性探针[$1]: audio_started=${st:-0} cpu=${cpu:-?}%"
    printf '%s %s\n' "${st:-0}" "${cpu:-0}"
  }
  if [[ -n "$APP_PID" ]]; then
    read -r S1 C1 <<< "$(cont_sample t0)"
    sleep 20
    read -r S2 C2 <<< "$(cont_sample t20)"
    C1="${C1:-0}"; C2="${C2:-0}"
    if (( S1 > 0 && S2 > 0 )) && awk -v a="$C1" -v b="$C2" 'BEGIN{exit !(a>5 || b>5)}'; then
      CONT_EVID="audio_started×2(${S1}/${S2}) + cpu(${C1}%/${C2}%)"
      log "OK: 连续性探针通过——音频持续 started、解码 CPU 活跃（C 主判据成立，证据源替代，详见 cont-probe.tsv）"
    else
      log "WARN: 连续性探针未过（S1=$S1 S2=$S2 C1=$C1 C2=$C2）——无法证明播放持续"
      # r5 诊断（只加上下文，不改判定）：区分「视频播完收尾」与「播放真死」。
      # 实测 fallback-20261215-164039：复用 16 分钟前的老会话，视频恰在探针窗
      # 前播完（音频停+CPU 0+无新 metrics 条目+PlayerActivity 仍前台）→ C=FAIL
      # 是诚实测量但根因是收尾而非降级失败。验收链中阶段 4 紧跟阶段 3 新复现
      # 会话（视频仅数分钟龄），不会踩此边缘。
      ALIVE_PID="$(timeout 8 adb -s "$SERIAL" shell pidof com.wintersold1er.bilitv 2>/dev/null | tr -d ' \r\n')"
      FOREGROUND="$(timeout 10 adb -s "$SERIAL" shell dumpsys activity activities 2>/dev/null | grep -m1 'mResumedActivity' || true)"
      log "  探针失败上下文: app_pid=${ALIVE_PID:-无} resumed=${FOREGROUND:-未知}"
      log "  注: app 仍在前台+音频停止+无新 prepare = 可能是视频已播完（收尾态）而非降级失败——根因交人工定性，判定不放宽"
    fi
  else
    log "WARN: 无法获取 app pid——连续性探针跳过"
  fi
fi

# ---------- A2 断言：降级机制证据（metrics 级联，a2_cascade.py）----------
# r5 新增：确定性「机制触发」断言。证据源 = repro metrics diff（主）+ fb 窗
# diff（并集，覆盖级联晚触发）。--skip-repro 复用复现态时级联多发生在复现
# 阶段、fb 窗 diff 常为空（实测 fallback-20261215-163605），故 repro 源为主。
# 判据/语义见 a2_cascade.py 头注释与本脚本头注释。⚠ 与 A 分开报告。
A2_STATUS="UNVERIFIED"
A2_EVIDENCE=""
A2_DETAIL=""
if [[ -n "$REPRO_EVID" || ( -f "$EVID/metrics-fb-start.txt" && -f "$EVID/metrics-fb-end.txt" ) ]]; then
  A2_ARGS=(--repro-dir "${REPRO_EVID:-}")
  [[ -f "$EVID/metrics-fb-start.txt" && -f "$EVID/metrics-fb-end.txt" ]] \
    && A2_ARGS+=(--fb-start "$EVID/metrics-fb-start.txt" --fb-end "$EVID/metrics-fb-end.txt")
  A2_OUT="$(python3 "$(dirname "$0")/a2_cascade.py" "${A2_ARGS[@]}" 2>&1)"
  A2_RC=$?
  printf '%s\n' "$A2_OUT" > "$EVID/a2-evaluate.txt"
  A2_STATUS="$(printf '%s\n' "$A2_OUT" | sed -n 's/^A2=//p' | tail -1)"
  A2_EVIDENCE="$(printf '%s\n' "$A2_OUT" | sed -n 's/^A2_EVIDENCE=//p' | tail -1)"
  A2_DETAIL="$(printf '%s\n' "$A2_OUT" | grep -v '^A2=\|^A2_EVIDENCE=' | sed 's/^/    /')"
  case "$A2_STATUS" in
    PASS|FAIL|UNVERIFIED) ;;
    *) A2_STATUS="UNVERIFIED"; log "WARN: a2_cascade.py 输出异常（status='$A2_STATUS'）——按 UNVERIFIED 处理" ;;
  esac
  [[ "$A2_STATUS" != "" ]] || A2_STATUS="UNVERIFIED"
else
  log "WARN: A2 证据源均不可用（无 repro 目录且 fb metrics 快照缺失）——A2=UNVERIFIED"
fi

# ---------- D 加分项：新 codec 实例条目 ----------
NEW_CODECS="$(diff "$EVID/metrics-fb-start.txt" "$EVID/metrics-fb-end.txt" 2>/dev/null \
  | grep '^>' | grep -E 'codec=OMX' | grep -v 'errcode=' || true)"

# ---------- 汇总判定 ----------
A_OK=0; [[ -n "$HINT_FROM_REPRO" || -n "$HINT_LIVE" ]] && A_OK=1
B_OK=0; [[ -z "$FATAL_LIVE" && -z "$FATAL_FROM_REPRO" ]] && B_OK=1
C_OK=0
if [[ -n "$PROG_A" && -n "$PROG_B" ]] && (( PROG_B > PROG_A )); then
  C_OK=1
elif [[ -n "$CONT_EVID" ]]; then
  C_OK=1
fi

log "================ 判定汇总 ================"
log "A.  用户可见降级提示（断言 A：「用户是否看到提示」）:"
if (( A_OK == 1 )); then
  log "    A=PASS  捕获提示: repro源=[${HINT_FROM_REPRO:-无}] 观察窗=[${HINT_LIVE:-无}]"
else
  log "    A=UNVERIFIED(CAPTURE_LIMITED)  全程未捕获提示文案"
  log "    受限原因: 提示胶囊存活 ≈1.85s（showHint 1600ms+250ms 淡出）< uiautomator dump 周期实测 3.5-4s；"
  log "              本固件上该断言为概率性捕获（r4 实测 15 帧全零文本），抓不到≠机制未触发。"
  log "              「机制是否触发」由 A2 独立判定，两者分开报告，绝不互相顶替。"
fi
log "A2. 降级机制证据（断言 A2：「机制是否触发」，metrics 级联；与 A 分开）: ${A2_STATUS}"
[[ -n "$A2_DETAIL" ]] && printf '%s\n' "$A2_DETAIL" >&2
[[ -n "$A2_EVIDENCE" ]] && log "    A2 证据: ${A2_EVIDENCE}"
log "B.  最终错误页（断言 B；源1=repro 级联帧 ∪ 源2=观察窗）:"
if (( B_OK == 1 )); then
  log "    B=PASS  两源均未出现终态错误页文案（锚点: 播放解码失败/播放失败/ERROR_CODE_）"
else
  log "    B=FAIL  出现最终错误页——降级未兜住"
  [[ -n "$FATAL_FROM_REPRO" ]] && log "            B源1(repro 级联帧): $FATAL_FROM_REPRO"
  [[ -n "$FATAL_LIVE" ]] && log "            B源2(观察窗): $FATAL_LIVE"
fi
log "C.  播放连续性（断言 C）:"
if (( C_OK == 1 )); then
  if [[ -n "$PROG_A" && -n "$PROG_B" ]] && (( PROG_B > PROG_A )); then
    log "    C=PASS  进度秒直接证据: ${PROG_A}s → ${PROG_B}s（3s 间隔）"
  else
    log "    C=PASS  连续性探针（主判据）: ${CONT_EVID}（cont-probe.tsv）"
    log "            注: tv_time_current 进度秒在本固件三态均不进 dump（固件 accessibility 层限制，"
    log "            showMenu 置 VISIBLE 仍不现），进度秒路径结构性不可用——探针为有效主判据。"
  fi
else
  log "    C=FAIL  播放未恢复（进度对 A=${PROG_A:-∅} B=${PROG_B:-∅}；探针=${CONT_EVID:-未过/未跑}）"
fi
if [[ -n "$NEW_CODECS" ]]; then
  log "D.(加分) fb 窗新 codec 实例条目:"
  printf '%s\n' "$NEW_CODECS" | sed 's/^/    /' >&2
else
  log "D.(加分) fb 窗无新 codec 实例条目（级联多发生在复现阶段/fb 窗之前，属正常）"
fi

# ---------- VERDICT（语义见脚本头注释；UNVERIFIED 绝不当 PASS）----------
VERDICT="" ; EXPLANATION="" ; EXIT_CODE=1
if (( B_OK == 0 )); then
  VERDICT="FAIL" ; EXIT_CODE=1
  EXPLANATION="B 失败：出现最终错误页——降级未兜住（repro帧: ${FATAL_FROM_REPRO:-无}；观察窗: ${FATAL_LIVE:-无}）"
elif (( C_OK == 0 )); then
  VERDICT="FAIL" ; EXIT_CODE=1
  EXPLANATION="C 失败：播放未恢复（进度未推进且连续性探针未过）"
elif [[ "$A2_STATUS" == "FAIL" ]] && (( A_OK == 0 )); then
  VERDICT="FAIL" ; EXIT_CODE=1
  EXPLANATION="A2 失败且 A 未捕获：metrics 无级联证据、提示也未捕获——降级机制无触发证据"
elif (( A_OK == 1 )) && [[ "$A2_STATUS" == "PASS" ]]; then
  VERDICT="PASS" ; EXIT_CODE=0
  EXPLANATION="A/A2/B/C 全过：提示捕获 + 机制证据 + 无终态错误页 + 播放连续"
elif (( A_OK == 0 )) && [[ "$A2_STATUS" == "PASS" ]]; then
  VERDICT="PASS_WITH_UNVERIFIED_A" ; EXIT_CODE=2
  EXPLANATION="A2/B/C 全过（机制触发有确定性证据），但 A（用户可见提示）未捕获——本固件提示窗 ≈1.85s < dump 周期 3.5-4s，结构性捕获受限。不能叫纯 PASS：「用户确实看到提示」这一事实未验证"
elif (( A_OK == 1 )); then
  VERDICT="PASS_WITH_UNVERIFIED_A2" ; EXIT_CODE=2
  EXPLANATION="A 捕获到提示但 A2=${A2_STATUS}（metrics 证据缺失/矛盾）——UI 直接证据在、机制证据缺，按未完全验证处理"
else
  VERDICT="UNVERIFIED" ; EXIT_CODE=2
  EXPLANATION="B/C 通过但 A 未捕获且 A2=${A2_STATUS}：机制与提示均无证据——不得当 PASS"
fi

log "VERDICT=${VERDICT}"
log "EXPLANATION=${EXPLANATION}"
log "证据目录: $EVID"
printf 'VERDICT=%s\nEXPLANATION=%s\nEVID_DIR=%s\n' "$VERDICT" "$EXPLANATION" "$EVID"
exit "$EXIT_CODE"