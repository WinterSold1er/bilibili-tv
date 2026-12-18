#!/usr/bin/env bash
# tvkey.sh — 发送遥控按键到 TCL 电视。
# 用法: tvkey.sh <KEYCODE>
#   KEYCODE 可为别名（DPAD_UP/DPAD_DOWN/DPAD_LEFT/DPAD_RIGHT/DPAD_CENTER/BACK/HOME/MENU/
#   MEDIA_PLAY_PAUSE/ENTER/EXIT/PLAY/PAUSE/VOLUME_UP/VOLUME_DOWN/POWER）或十进制数字键码。
# 环境变量: TV_ADB_SERIAL（默认 127.0.0.1:15555）、TV_SETTLE（按键后稳定延时秒数，默认 0.8）
set -euo pipefail

SERIAL="${TV_ADB_SERIAL:-127.0.0.1:15555}"
SETTLE="${TV_SETTLE:-0.8}"
KEY="${1:?用法: tvkey.sh <KEYCODE|数字键码>}"

# 未持设备锁告警：input keyevent 只证明命令已发出，不证明电视消费了按键（见 README 证据强度边界）
if [[ "${TV_LOCK_HELD:-}" != "1" ]]; then
  echo "WARN: 未持有设备锁——建议经 tools/tv-e2e/tvlock.sh 包裹执行（并发安全，见 README）" >&2
fi

declare -A MAP=(
  [DPAD_UP]=19 [DPAD_DOWN]=20 [DPAD_LEFT]=21 [DPAD_RIGHT]=22 [DPAD_CENTER]=23
  [BACK]=4 [HOME]=3 [MENU]=82 [ENTER]=66 [EXIT]=4
  [MEDIA_PLAY_PAUSE]=126 [PLAY]=126 [PAUSE]=126 [PLAYPAUSE]=126
  [VOLUME_UP]=24 [VOLUME_DOWN]=25 [POWER]=26
)

if [[ "$KEY" =~ ^[0-9]+$ ]]; then
  CODE="$KEY"
elif [[ -n "${MAP[$KEY]:-}" ]]; then
  CODE="${MAP[$KEY]}"
else
  echo "ERROR: 未知键名 '$KEY'。支持: ${!MAP[*]} 或直接给数字键码" >&2
  exit 1
fi

# settle 必须是合法数字
if ! [[ "$SETTLE" =~ ^[0-9]+([.][0-9]+)?$ ]]; then
  echo "ERROR: TV_SETTLE='$SETTLE' 不是合法秒数" >&2; exit 1
fi

if ! adb devices | grep -q "^${SERIAL}[[:space:]]*device$"; then
  echo "ERROR: 设备 ${SERIAL} 不在线（见 README 恢复步骤）" >&2; exit 1
fi

adb -s "$SERIAL" shell input keyevent "$CODE"
sleep "$SETTLE"
echo "OK: 已发送 ${KEY}(keycode=${CODE})，settle=${SETTLE}s"
