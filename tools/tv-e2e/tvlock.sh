#!/usr/bin/env bash
# tvlock.sh — 设备互斥包装：同一台电视上多个成员/进程的操作必须串行。
# 用法: tvlock.sh <command> [args...]
#   例: tools/tv-e2e/tvlock.sh tools/tv-e2e/tvscreen.sh /tmp/shot.png
# 实现: flock -w 600 /tmp/tv-device.lock（fd 9 持有至子命令结束）。
# 环境变量: TV_LOCK_FILE（默认 /tmp/tv-device.lock）
set -euo pipefail

LOCK_FILE="${TV_LOCK_FILE:-/tmp/tv-device.lock}"
TIMEOUT="${TV_LOCK_TIMEOUT:-600}"

(($# >= 1)) || { echo "用法: tvlock.sh <command> [args...]" >&2; exit 1; }

exec 9>"$LOCK_FILE" || { echo "ERROR: 无法打开锁文件 $LOCK_FILE" >&2; exit 1; }
if ! flock -w "$TIMEOUT" 9; then
  echo "ERROR: ${TIMEOUT}s 内未获得设备锁 ${LOCK_FILE}（有其他成员正在操作电视？）" >&2
  exit 1
fi

echo "[tvlock] 已持有设备锁，执行: $*"
# 向子命令传播"锁已持有"标志：被包装的设备脚本据此跳过未持锁告警（见 tvlib.sh lock_warn）
export TV_LOCK_HELD=1
RC=0
"$@" || RC=$?
echo "[tvlock] 命令结束（rc=$RC），释放设备锁"
exit $RC
