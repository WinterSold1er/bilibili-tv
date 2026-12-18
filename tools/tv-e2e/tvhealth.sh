#!/usr/bin/env bash
# tvhealth.sh — 三态体检：HEALTHY / DEGRADED / UNKNOWN（连通性失败单列）。
#
# 核心原则：「证据不可用」与「证据显示健康」严格区分——
#   * logcat 阳性对照失败（tcl_m7642 固件阻断，实测）→ FATAL 计数 0 不构成
#     健康证据 → 结果至少为 UNKNOWN（rc=2），绝不输出"体检通过"；
#   * 有实锤负面证据（可信通道 FATAL>0，或 dropbox 有目标包崩溃条目）→ DEGRADED（rc=1）；
#   * 仅当证据通道可用且无负面证据 → HEALTHY（rc=0）。
# 注意：在 tcl_m7642 上本体检恒为 UNKNOWN 或 DEGRADED——这是预期行为（证据
# 通道确实不存在），不是脚本故障；替代证据见输出中 dropbox / media.metrics 通道状态。
#
# 退出码: 0=HEALTHY  1=DEGRADED  2=UNKNOWN  3=连通性/基础设施失败
# 用法: tvhealth.sh
# 环境变量: TV_ADB_SERIAL（默认 127.0.0.1:15555）、TV_PROBE_WAIT（默认 1.5）
set -uo pipefail   # 体检脚本故意不因单项失败退出，最终统一判定

SERIAL="${TV_ADB_SERIAL:-127.0.0.1:15555}"
PKG="com.wintersold1er.bilitv"
HOST="${SERIAL%%:*}"; PORT="${SERIAL##*:}"

LIB_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=./tvlib.sh
source "$LIB_DIR/tvlib.sh"

lock_warn

DEGRADED=0   # 实锤负面证据
UNKNOWN=0    # 证据通道不可用（≠ 有问题，也 ≠ 健康）
DROPBOX_STATE="未探测"
METRICS_STATE="未探测"

note_degraded() { echo "[DEGRADED] $1"; DEGRADED=1; }
note_unknown()  { echo "[UNKNOWN ] $1"; UNKNOWN=1; }

echo "== TV 三态健康检查: ${SERIAL} =="

# 1. TCP 隧道端口
if nc -z -w 3 "$HOST" "$PORT" 2>/dev/null; then
  echo "[OK]   TCP 隧道 ${HOST}:${PORT} 可达"
else
  echo "[FAIL] TCP 隧道 ${HOST}:${PORT} 不可达。恢复: ssh -f -N -L ${PORT}:192.168.15.126:5555 weather"
  echo "== 体检结果: CONNECT_FAIL (rc=3) =="
  exit 3
fi

# 2. adb 设备状态
STATE="$(adb devices | awk -v s="$SERIAL" '$1==s {print $2}')"
case "$STATE" in
  device)
    echo "[OK]   adb 设备 ${SERIAL} 在线";;
  offline|"")
    echo "[WARN] adb 未连接，尝试 adb connect ${SERIAL} ..."
    adb connect "$SERIAL" >/dev/null 2>&1 || true
    STATE="$(adb devices | awk -v s="$SERIAL" '$1==s {print $2}')"
    if [[ "$STATE" == "device" ]]; then
      echo "[OK]   adb connect 后设备在线"
    else
      echo "[FAIL] adb 设备不可用（state='${STATE:-无}'）"
      echo "== 体检结果: CONNECT_FAIL (rc=3) =="
      exit 3
    fi;;
  *)
    echo "[FAIL] adb 设备状态异常: ${STATE}"
    echo "== 体检结果: CONNECT_FAIL (rc=3) =="
    exit 3;;
esac

# 3. 前台焦点/Activity（dumpsys window 焦点为主，mResumedActivity 为辅）
FOCUS="$(adb -s "$SERIAL" shell 'dumpsys window 2>/dev/null | grep -m1 "mCurrentFocus"' 2>/dev/null | tr -d '\r' | sed 's/.*mCurrentFocus=//' || true)"
ACT="$(adb -s "$SERIAL" shell "dumpsys activity activities | grep -m1 'mResumedActivity'" 2>/dev/null \
  | grep -oE '[A-Za-z0-9_.]+/[.A-Za-z0-9_]+(.\$[0-9]+)?' | head -n1 || true)"
echo "[INFO] 前台焦点: ${FOCUS:-<未知>}；mResumedActivity: ${ACT:-<未知>}"
APPPID="$(adb -s "$SERIAL" shell "pidof $PKG" 2>/dev/null | tr -d '\r' | awk '{print $1}' || true)"
if [[ -n "$APPPID" ]]; then
  echo "[OK]   $PKG 进程在运行（pid=$APPPID）"
else
  echo "[INFO] $PKG 进程未运行（可能尚未启动；不影响证据通道判定）"
fi

# 4. App 版本
VER="$(adb -s "$SERIAL" shell "dumpsys package $PKG | grep -m1 versionName" 2>/dev/null | tr -d '\r' | sed 's/.*=//' || true)"
if [[ -n "$VER" ]]; then
  echo "[OK]   $PKG versionName=$VER"
else
  note_degraded "无法读取 $PKG 版本（App 未安装或 dumpsys package 不可用）——这是实锤负面证据"
fi

# 5. logcat 阳性对照（tvlib.sh probe_logcat：注入已知日志→读回）
echo "[probe] logcat 阳性对照..."
if probe_logcat; then
  echo "[OK]   logcat 通道可用: ${LOGCAT_PROBE_DETAIL}"
  LOGCAT_STATE="可用"
else
  echo "[UNKNOWN] logcat 通道不可用: ${LOGCAT_PROBE_DETAIL}"
  note_unknown "logcat 证据通道被阻断——后续 FATAL 计数无证据效力"
  LOGCAT_STATE="不可用"
fi

# 6. FATAL 计数（必须标注证据效力；0 绝不等于健康）
FATAL_MAIN="$(adb -s "$SERIAL" shell "logcat -d -v time" 2>/dev/null | grep -c 'FATAL' || true)"
FATAL_CRASH="$(adb -s "$SERIAL" shell "logcat -d -b crash" 2>/dev/null | grep -c 'FATAL' || true)"
if [[ "$LOGCAT_STATE" == "可用" ]]; then
  echo "[INFO] 最近 FATAL 计数（通道可信）: main=${FATAL_MAIN:-0}，crash=${FATAL_CRASH:-0}"
  if (( ${FATAL_MAIN:-0} + ${FATAL_CRASH:-0} > 0 )); then
    note_degraded "logcat 可信通道中发现 FATAL 行（main=${FATAL_MAIN:-0} crash=${FATAL_CRASH:-0}）"
  fi
else
  echo "[INFO] 最近 FATAL 计数（⚠ 通道不可信，数字无证据效力）: main=${FATAL_MAIN:-0}，crash=${FATAL_CRASH:-0}"
fi

# 7. dropbox 崩溃痕迹（tcl_m7642 上实测可用的崩溃证据通道）
DROP_LIST="$(adb -s "$SERIAL" shell 'dumpsys dropbox' 2>&1 | tr -d '\r' || true)"
if grep -q "Drop box contents" <<<"$DROP_LIST"; then
  DROP_N="$(grep -oE 'Drop box contents: [0-9]+' <<<"$DROP_LIST" | grep -oE '[0-9]+' || echo 0)"
  DROP_PKG_N="$(adb -s "$SERIAL" shell 'dumpsys dropbox --print' 2>/dev/null | tr -d '\r' | grep -c "^Process: ${PKG}\$" || true)"
  DROPBOX_STATE="可用（${DROP_N} 条，目标包 ${DROP_PKG_N:-0} 条）"
  echo "[OK]   dropbox 可读: 共 ${DROP_N} 条；其中目标包 $PKG 崩溃条目 ${DROP_PKG_N:-0} 条（详见 tvcrash.sh）"
  if (( ${DROP_PKG_N:-0} > 0 )); then
    note_degraded "dropbox 发现目标包崩溃记录 ${DROP_PKG_N:-0} 条（实锤证据，详见 tvcrash.sh --pkg $PKG）"
  fi
else
  DROPBOX_STATE="不可用"
  note_unknown "dropbox 不可读（首行: $(head -n1 <<<"$DROP_LIST")）——崩溃痕迹通道缺失"
fi

# 8. tombstones（无 root 预期不可读，如实报告，不粉饰）
if adb -s "$SERIAL" shell 'ls /data/tombstones' >/dev/null 2>&1; then
  TOMB_STATE="可用"
  echo "[OK]   /data/tombstones 可读"
else
  TOMB_STATE="不可用（无 root，预期内）"
  echo "[INFO] /data/tombstones 不可读（无 root，预期内）——tombstone 通道不可用；崩溃痕迹以 dropbox 为准"
fi

# 9. media.metrics 通道可用性（解码诊断通道，摘要见 tvmetrics.sh）
if adb -s "$SERIAL" shell 'dumpsys media.metrics' 2>/dev/null | head -n1 | grep -q "media.metrics"; then
  METRICS_STATE="可用（摘要: tvmetrics.sh）"
  echo "[OK]   dumpsys media.metrics 可读（解码指标通道，本机型唯一；摘要用 tvmetrics.sh）"
else
  METRICS_STATE="不可用"
  note_unknown "dumpsys media.metrics 不可读——解码诊断通道缺失"
fi

# ===== 三态判定 =====
echo "== 证据通道状态汇总 =="
echo "  logcat:         $LOGCAT_STATE"
echo "  dropbox:        $DROPBOX_STATE"
echo "  tombstones:     ${TOMB_STATE:-未探测}"
echo "  media.metrics:  $METRICS_STATE"
echo "  （View 层文案通道 uiautomator 按需使用: tvdump.sh）"

if (( DEGRADED )); then
  echo "== 体检结果: DEGRADED (rc=1) —— 存在实锤负面证据，见上方 [DEGRADED] 行 =="
  exit 1
elif (( UNKNOWN )); then
  echo "== 体检结果: UNKNOWN (rc=2) =="
  echo "   注意: UNKNOWN ≠ 应用有问题，也 ≠ 应用健康——是「现有通道无法证明健康」。"
  echo "   本机型 logcat 被固件阻断，FATAL 0/0 类计数一律无证据效力；"
  echo "   需要进一步证据时用: tvcrash.sh（崩溃痕迹）/ tvmetrics.sh（解码指标）/ tvdump.sh（界面文案）。"
  exit 2
else
  echo "== 体检结果: HEALTHY (rc=0) =="
  exit 0
fi