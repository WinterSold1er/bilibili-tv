#!/usr/bin/env bash
# tvlaunch.sh — 拉起/重启 App com.wintersold1er.bilitv/.MainActivity 并等待稳定。
# 用法: tvlaunch.sh [--cold]
#   默认: force-stop 后冷启动（等同 --cold）。--warm 时不 force-stop，仅 am start。
#   稳定判据: 前台 Activity 连续 2 次（间隔 1s）保持为 App 内页面。
# 环境变量: TV_ADB_SERIAL（默认 127.0.0.1:15555）、TV_LAUNCH_TIMEOUT（默认 20 秒）、
#   TV_COLD_SETTLE（--cold force-stop 后的静置秒数，默认 6）、
#   TV_COLD_RECOVER（--cold 不稳定时的恢复重试次数，默认 2）
#
# fix-watchdog-race (2026-12-15, r4): 电视看家狗 app.orchard.tv（Aerial 1.76-guard，
#   HomeGuardService Accessibility）在我方 App 从前台被 force-stop 后 ~1s「补位」
#   （实验 E: t=1s 抢占、保持 60s+），其 MainActivity 拉起过渡窗（约 t0.5~4s）内
#   我方 am start 会被「拉回」（dex "came to the front; bringing Aerial back"，
#   #15000 限速常量 + postDelayed 复查）。旧实现 force-stop→sleep 1→am start 恰好
#   落进过渡窗——15:48/15:54 两轮巡检 step_02 被抢即此机制（INVALID_CONTAMINATED）。
#   实测（/tmp/watchdog-race/，2026-12-15 16:04-16:1x，10 组试验）：
#     delay=0 立即启动: 输赢不定（W0-shape 稳 / D0-imm-a 丢@2s / D0-imm-b 稳）
#     delay=1（旧行为）: 丢@4s（D1-sleep1，3/3 复现巡检失败时序）
#     delay=5/10:       30s 稳定（T5/T10——补位过渡窗过后启动不再触发拉回）
#   策略: force-stop 后静置 TV_COLD_SETTLE（默认 6s，> 过渡窗上界+裕量）再启动；
#   仍不稳定时恢复循环（sleep 2 → am start → 重检 ×TV_COLD_RECOVER）——过渡窗后
#   的暖启动不触发拉回（实测 ensure_ours 被抢后暖启动均成功）。
set -euo pipefail

SERIAL="${TV_ADB_SERIAL:-127.0.0.1:15555}"
PKG="com.wintersold1er.bilitv"
ACT="${PKG}/.MainActivity"
TIMEOUT="${TV_LAUNCH_TIMEOUT:-20}"
SETTLE="${TV_COLD_SETTLE:-6}"
RECOVER="${TV_COLD_RECOVER:-2}"
MODE="${1:---cold}"

# 未持设备锁告警：force-stop/am start 会改变设备状态，并发下互相污染（见 README）
if [[ "${TV_LOCK_HELD:-}" != "1" ]]; then
  echo "WARN: 未持有设备锁——建议经 tools/tv-e2e/tvlock.sh 包裹执行（并发安全，见 README）" >&2
fi

if ! adb devices | grep -q "^${SERIAL}[[:space:]]*device$"; then
  echo "ERROR: 设备 ${SERIAL} 不在线（见 README 恢复步骤）" >&2; exit 1
fi

resume_activity() {
  adb -s "$SERIAL" shell "dumpsys activity activities | grep -m1 'mResumedActivity'" 2>/dev/null \
    | grep -oE '[A-Za-z0-9_.]+/[.A-Za-z0-9_]+(.\$[0-9]+)?' | head -n1 || true
}

case "$MODE" in
  --cold)
    adb -s "$SERIAL" shell am force-stop "$PKG"
    # fix-watchdog-race: 静置越过看家狗补位过渡窗（见头部注释实测数据）
    sleep "$SETTLE"
    adb -s "$SERIAL" shell am start -W -n "$ACT" >/dev/null
    ;;
  --warm)
    adb -s "$SERIAL" shell am start -W -n "$ACT" >/dev/null
    ;;
  *)
    echo "ERROR: 未知参数 '$MODE'（支持 --cold / --warm）" >&2; exit 1;;
esac

# 等待前台进入 App；--cold 下不稳定时走恢复循环（fix-watchdog-race：
# 恢复 am start 落在补位过渡窗之后，实测不触发看家狗拉回）
attempt=0
while :; do
  attempt=$((attempt+1))
  deadline=$(( $(date +%s) + TIMEOUT ))
  last=""
  ok=0
  cur=""
  while :; do
    cur="$(resume_activity)"
    if [[ "$cur" == "$PKG"* ]]; then
      if [[ "$cur" == "$last" ]]; then ok=1; break; fi
      last="$cur"
    else
      last=""
    fi
    if (( $(date +%s) >= deadline )); then break; fi
    sleep 1
  done
  if (( ok == 1 )); then
    echo "OK: App 已启动并稳定，前台 Activity = $cur"
    exit 0
  fi
  if [[ "$MODE" != "--cold" ]] || (( attempt > RECOVER )); then
    echo "ERROR: ${TIMEOUT}s 内 App 未稳定到前台（最后一次: '${cur:-<空>}'）" >&2
    exit 1
  fi
  echo "WARN: 前台不稳定（最后一次: '${cur:-<空>}'）——恢复重试 $attempt/$RECOVER（疑似看家狗拉回，2s 后重新 am start）" >&2
  sleep 2
  adb -s "$SERIAL" shell am start -W -n "$ACT" >/dev/null
done