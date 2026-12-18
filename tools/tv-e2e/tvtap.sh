#!/usr/bin/env bash
# tvtap.sh — 按坐标发送 tap（部分 TV 界面 D-pad 无效时用）。
# 用法: tvtap.sh <x> <y>
# 环境变量: TV_ADB_SERIAL（默认 127.0.0.1:15555）、TV_SETTLE（默认 0.8 秒）
# 注意: 坐标为物理像素，本机电视 1920x1080。
set -euo pipefail

SERIAL="${TV_ADB_SERIAL:-127.0.0.1:15555}"
SETTLE="${TV_SETTLE:-0.8}"
X="${1:?用法: tvtap.sh <x> <y>（像素，屏幕 1920x1080）}"
Y="${2:?用法: tvtap.sh <x> <y>（像素，屏幕 1920x1080）}"

# 未持设备锁告警：input tap 只证明命令已发出，不证明 UI 响应（见 README 证据强度边界）
if [[ "${TV_LOCK_HELD:-}" != "1" ]]; then
  echo "WARN: 未持有设备锁——建议经 tools/tv-e2e/tvlock.sh 包裹执行（并发安全，见 README）" >&2
fi

[[ "$X" =~ ^[0-9]+$ && "$Y" =~ ^[0-9]+$ ]] || {
  echo "ERROR: 坐标必须是整数: x='$X' y='$Y'" >&2; exit 1; }
if (( X > 1920 || Y > 1080 )); then
  echo "WARN: 坐标 (${X},${Y}) 超出 1920x1080，设备可能忽略" >&2
fi
if ! [[ "$SETTLE" =~ ^[0-9]+([.][0-9]+)?$ ]]; then
  echo "ERROR: TV_SETTLE='$SETTLE' 不是合法秒数" >&2; exit 1
fi

if ! adb devices | grep -q "^${SERIAL}[[:space:]]*device$"; then
  echo "ERROR: 设备 ${SERIAL} 不在线（见 README 恢复步骤）" >&2; exit 1
fi

adb -s "$SERIAL" shell input tap "$X" "$Y"
sleep "$SETTLE"
echo "OK: 已 tap (${X},${Y})，settle=${SETTLE}s"
