#!/usr/bin/env bash
# tvlog.sh — 采集/查看/停止 logcat（过滤 FATAL|AndroidRuntime|MediaCodec|ExoPlayer|error）。
#
# ⚠ 证据效力声明（tcl_m7642 实测 2026-12-13，见 README「logcat 被固件阻断」）：
#   本机型固件阻断用户态日志写入→读取路径（log 注入 rc=0 但永远读不回；
#   persist.sys.logd.level=S、crash 缓冲恒 0 字节）。因此本脚本 start 先做
#   阳性对照（tvlib.sh probe_logcat）：通道不可用就报 LOGCAT_UNAVAILABLE 并以
#   退出码 3 拒绝建立"采集"，绝不把空流伪装成"窗口内无关键字"。
#   替代取证通道：tvcrash.sh / tvmetrics.sh / tvdump.sh。
#
# 用法:
#   tvlog.sh start   阳性对照通过后清空 logcat 缓冲并后台采集到带时间戳文件；
#                    对照失败 -> LOGCAT_UNAVAILABLE + exit 3（不建立采集）
#   tvlog.sh dump    打印采集文件路径 + 行数 + 状态 + 末尾 50 行；
#                    0 行时强制重新探测并打印 LOGCAT_STATUS，禁止把 0 行读成"无 FATAL"
#   tvlog.sh stop    停止采集（幂等，返回文件路径）
# 退出码: 0=成功  1=错误（设备离线/状态缺失等）  3=LOGCAT_UNAVAILABLE（阳性对照失败）
# 环境变量: TV_ADB_SERIAL（默认 127.0.0.1:15555）、TV_LOG_DIR（默认 /tmp/tv-e2e-logs）、
#           TV_PROBE_WAIT（阳性对照读回等待秒数，默认 1.5）
set -euo pipefail

SERIAL="${TV_ADB_SERIAL:-127.0.0.1:15555}"
LOG_DIR="${TV_LOG_DIR:-/tmp/tv-e2e-logs}"
STATE_PID="$LOG_DIR/.capture.pid"
STATE_FILE="$LOG_DIR/.capture.file"
FILTER='FATAL|AndroidRuntime|MediaCodec|ExoPlayer|error'

LIB_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=./tvlib.sh
source "$LIB_DIR/tvlib.sh"

mkdir -p "$LOG_DIR"
lock_warn

# 参数校验先于设备检查（离线时也不掩盖用法错误）
if [[ $# -lt 1 ]]; then
  echo "ERROR: 用法: tvlog.sh start|dump|stop" >&2; exit 1
fi
case "$1" in
  start|dump|stop) ;;
  *) echo "ERROR: 未知子命令 '$1'（支持 start|dump|stop）" >&2; exit 1;;
esac

if ! device_online "$SERIAL"; then
  echo "ERROR: 设备 ${SERIAL} 不在线（见 README 恢复步骤）" >&2; exit 1
fi

capture_running() {
  [[ -f "$STATE_PID" ]] && kill -0 "$(cat "$STATE_PID")" 2>/dev/null
}

case "${1:?用法: tvlog.sh start|dump|stop}" in
  start)
    if capture_running; then
      echo "OK: 采集已在运行（pid=$(cat "$STATE_PID")，文件=$(cat "$STATE_FILE")）"
      exit 0
    fi
    echo "[probe] logcat 阳性对照（注入已知日志→读回）..."
    if ! probe_logcat; then
      echo "LOGCAT_UNAVAILABLE: ${LOGCAT_PROBE_DETAIL}" >&2
      echo "LOGCAT_UNAVAILABLE: logcat 证据通道不存在——拒绝建立采集（空文件会被误读为「无 FATAL」）。" >&2
      echo "替代取证: tools/tv-e2e/tvcrash.sh（dropbox 崩溃痕迹）/ tvmetrics.sh（解码指标）/ tvdump.sh（View 层文案）。" >&2
      exit 3
    fi
    echo "[probe] 通过: ${LOGCAT_PROBE_DETAIL}"
    adb -s "$SERIAL" logcat -c
    FILE="$LOG_DIR/logcat-$(date +%Y%m%d-%H%M%S).log"
    # setsid 独立进程组，stop 时整组 kill，避免 grep/adb 残留
    setsid bash -c "adb -s '$SERIAL' logcat -v time | grep --line-buffered -E '$FILTER' >> '$FILE'" &
    CAP_PID=$!
    echo "$CAP_PID" > "$STATE_PID"
    echo "$FILE" > "$STATE_FILE"
    sleep 1
    if ! capture_running; then
      echo "ERROR: logcat 采集进程启动失败" >&2; rm -f "$STATE_PID" "$STATE_FILE"; exit 1
    fi
    echo "OK: 已开始采集 -> $FILE（过滤: $FILTER，pid=$CAP_PID；阳性对照通过）"
    ;;
  dump)
    if [[ ! -f "$STATE_FILE" ]]; then
      echo "ERROR: 尚未 start（找不到 $STATE_FILE）" >&2; exit 1
    fi
    FILE="$(cat "$STATE_FILE")"
    if [[ ! -f "$FILE" ]]; then
      echo "ERROR: 采集文件不存在: $FILE" >&2; exit 1
    fi
    LINES="$(wc -l < "$FILE")"
    echo "文件: $FILE"
    echo "行数: $LINES"
    if (( LINES == 0 )); then
      # 0 行必须给出证据通道结论，绝不允许呈现为"窗口内无关键字，属正常"
      if probe_logcat; then
        echo "LOGCAT_STATUS: OK（阳性对照通过；0 行 = 该窗口内确实无匹配关键字）"
      else
        echo "LOGCAT_STATUS: UNAVAILABLE（${LOGCAT_PROBE_DETAIL}）"
        echo "WARNING: 0 行不可解读为「无 FATAL / 应用健康」——logcat 证据通道不存在，"
        echo "         采集文件行数不构成任何证据。请改用 tvcrash.sh / tvmetrics.sh / tvdump.sh。"
      fi
    else
      echo "LOGCAT_STATUS: 文件含 $LINES 行（通道有效性以 start 时阳性对照为准）"
    fi
    if capture_running; then echo "状态: 采集中（pid=$(cat "$STATE_PID")）"; else echo "状态: 已停止"; fi
    echo "--- 末尾 50 行 ---"
    tail -n 50 "$FILE"
    ;;
  stop)
    if capture_running; then
      PID="$(cat "$STATE_PID")"
      kill -- "-$PID" 2>/dev/null || kill "$PID" 2>/dev/null || true
      sleep 0.5
      if capture_running; then
        echo "ERROR: 无法停止采集进程 pid=$PID" >&2; exit 1
      fi
      echo "OK: 采集已停止"
    else
      echo "OK: 采集未在运行（无需停止）"
    fi
    [[ -f "$STATE_FILE" ]] && echo "日志文件: $(cat "$STATE_FILE")"
    ;;
  *)
    echo "ERROR: 未知子命令（支持 start|dump|stop）" >&2; exit 1;;
esac