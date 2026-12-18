#!/usr/bin/env bash
# tvlib.sh — tv-e2e 工具链共享函数（被 tvlog.sh / tvhealth.sh / tvcrash.sh source）。
#
# 核心：probe_logcat —— logcat 证据通道的"阳性对照"探测。
#   tcl_m7642 固件（实测 2026-12-13）阻断用户态日志写入→读取路径：
#   `log -t TAG` 注入返回 rc=0 但 logcat 永远读不回；persist.sys.logd.level=S、
#   tclklogd=stopped、crash 缓冲恒 0 字节。因此"读不到日志"绝不能被呈现为
#   "窗口内无 FATAL"——那是虚假安全结论。本函数是唯一判定实现，三处共用。
#
# 用法（在 source 本文件的脚本中）：
#   if probe_logcat; then ...可用...; else ...不可用，$LOGCAT_PROBE_DETAIL 为原因...; fi
# 绝不直接以 `probe_logcat` 作为 set -e 语境下的裸语句调用（它按约定返回 0/1）。

# 未持设备锁告警：所有触碰设备的脚本都应先调用。
# tvlock.sh 会在子进程导出 TV_LOCK_HELD=1；未经 tvlock 包裹时给出 stderr 告警（不改退出码）。
lock_warn() {
  if [[ "${TV_LOCK_HELD:-}" != "1" ]]; then
    echo "WARN: 未持有设备锁——本操作可能与其他成员并发冲突；建议: tools/tv-e2e/tvlock.sh <本命令>（见 README「并发污染」）" >&2
  fi
}

# 设备在线检查（显式 -s 目标 serial，绝不触碰其他设备）。
# 用法: device_online "$SERIAL" || { echo "ERROR: ..." >&2; exit 1; }
device_online() {
  local serial="$1"
  adb devices | grep -q "^${serial}[[:space:]]*device$"
}

# logcat 阳性对照探测。
# 原理：向 logcat 注入一条带唯一 tag 的已知日志，再尝试读回。
#   读回成功 -> return 0（通道可用，日志计数才有证据效力）
#   读回失败 -> return 1（通道不可用；任何"0 行/0 FATAL"都不构成健康证据）
# 设置全局变量：
#   LOGCAT_PROBE         OK | UNAVAILABLE
#   LOGCAT_PROBE_DETAIL  人类可读的判定依据（含固件诊断属性）
# 依赖：adb；serial 解析顺序 $SERIAL -> $TV_ADB_SERIAL -> 默认 127.0.0.1:15555
#（调用方可能是 `bash -c` 片段，只 export 了 TV_ADB_SERIAL——sweep.sh 即此形态）；
# 可选 $TV_PROBE_WAIT（读回等待秒数，默认 1.5）
probe_logcat() {
  local serial="${SERIAL:-${TV_ADB_SERIAL:-127.0.0.1:15555}}"
  local wait="${TV_PROBE_WAIT:-1.5}"
  local tag="TV_E2E_PROBE_$$"

  if ! adb -s "$serial" shell "log -t $tag -p i probe-message" >/dev/null 2>&1; then
    LOGCAT_PROBE="UNAVAILABLE"
    LOGCAT_PROBE_DETAIL="注入命令失败（设备 log 命令不可用或 shell 无写入权限）——无法建立阳性对照，日志通道按不可用处理"
    return 1
  fi
  sleep "$wait"
  if adb -s "$serial" logcat -d -s "$tag" 2>/dev/null | grep -q "$tag"; then
    LOGCAT_PROBE="OK"
    LOGCAT_PROBE_DETAIL="注入日志 ${tag} 读回成功，写入→读取路径贯通"
    return 0
  fi
  local level
  level="$(adb -s "$serial" shell getprop persist.sys.logd.level 2>/dev/null | tr -d '\r' || true)"
  LOGCAT_PROBE="UNAVAILABLE"
  LOGCAT_PROBE_DETAIL="注入日志 ${tag} 未能读回——写入→读取路径被固件阻断（persist.sys.logd.level='${level:-未知}'；tcl_m7642 实测即此形态），FATAL/ERROR 计数不具证据效力"
  return 1
}