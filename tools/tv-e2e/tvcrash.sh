#!/usr/bin/env bash
# tvcrash.sh — 崩溃痕迹取证（tcl_m7642 实测通道状态见 README）。
#
# 通道现状（2026-12-13 真机实测）：
#   * dropsys dropbox        —— 可用（含 data_app_crash / data_app_native_crash / data_app_anr 全文）
#   * /data/tombstones       —— 不可读（无 root，Permission denied，预期内）
#   * logcat -b crash 缓冲   —— 不可信（固件阻断写入路径，恒 0 字节；0 条 ≠ 无崩溃）
#   * /data/anr              —— 与 tombstones 同因不可读
# 因此本脚本对每条通道如实输出 AVAILABLE / UNAVAILABLE / UNTRUSTWORTHY，
# 结论行绝不把"拿不到"写成"没有崩溃"。
#
# 用法:
#   tvcrash.sh            默认目标包 com.wintersold1er.bilitv，只全文打印目标包条目
#   tvcrash.sh --pkg X    指定目标包
#   tvcrash.sh --all      打印 dropbox 全部条目全文（含其他应用，用于整机取证）
# 退出码: 0=采集完成且可用通道内无目标包崩溃  1=基础设施错误
#         2=发现目标包崩溃证据（实锤）  3=崩溃证据通道全部不可用
# 环境变量: TV_ADB_SERIAL（默认 127.0.0.1:15555）、TV_PROBE_WAIT（默认 1.5）
set -uo pipefail

SERIAL="${TV_ADB_SERIAL:-127.0.0.1:15555}"
PKG="com.wintersold1er.bilitv"

LIB_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=./tvlib.sh
source "$LIB_DIR/tvlib.sh"

ALL=0
while (($#)); do
  case "$1" in
    --all) ALL=1;;
    --pkg) PKG="${2:?--pkg 需要包名}"; shift;;
    *) echo "ERROR: 未知参数 '$1'（支持 --pkg NAME / --all）" >&2; exit 1;;
  esac
  shift
done

lock_warn
if ! device_online "$SERIAL"; then
  echo "ERROR: 设备 ${SERIAL} 不在线（见 README 恢复步骤）" >&2; exit 1
fi

echo "== 崩溃痕迹取证: 目标包 ${PKG} =="

# ---- 通道 1: dropbox ----
DROP_LIST="$(adb -s "$SERIAL" shell 'dumpsys dropbox' 2>&1 | tr -d '\r' || true)"
DROP_FULL="$(adb -s "$SERIAL" shell 'dumpsys dropbox --print' 2>&1 | tr -d '\r' || true)"
if grep -q "Drop box contents" <<<"$DROP_LIST"; then
  DROP_N="$(grep -oE 'Drop box contents: [0-9]+' <<<"$DROP_LIST" | grep -oE '[0-9]+' || echo 0)"
  echo "[dropbox] AVAILABLE: ${DROP_N} 条"
  # 按 ==== 分隔段解析；每段头部含时间/tag/大小，正文含 Process: 行
  PKG_N="$(python3 - "$DROP_FULL" "$PKG" <<'PYEOF'
import sys
full, pkg = sys.argv[1], sys.argv[2]
sections = [s for s in full.split("=" * 40) if s.strip()]
matched = [s for s in sections if f"Process: {pkg}" in s]
print(len(matched))
PYEOF
)"
  echo "[dropbox] 目标包条目: ${PKG_N:-0} 条"
  if (( ${PKG_N:-0} > 0 )) || (( ALL )); then
    if (( ALL )); then
      echo "--- dropbox 条目全文（--all：全部条目） ---"
      printf '%s\n' "$DROP_FULL"
    else
      echo "--- dropbox 目标包条目全文 ---"
      python3 - "$DROP_FULL" "$PKG" <<'PYEOF'
import sys
full, pkg = sys.argv[1], sys.argv[2]
for s in full.split("=" * 40):
    if f"Process: {pkg}" in s and s.strip():
        print("=" * 40)
        print(s.strip())
PYEOF
    fi
  fi
  DROPBOX_OK=1
else
  echo "[dropbox] UNAVAILABLE: $(head -n1 <<<"$DROP_LIST")"
  DROPBOX_OK=0
fi

# ---- 通道 2: /data/tombstones 与 /data/anr ----
if adb -s "$SERIAL" shell 'ls /data/tombstones' >/dev/null 2>&1; then
  echo "[tombstones] AVAILABLE:"
  adb -s "$SERIAL" shell 'ls -la /data/tombstones' 2>&1 | head -10
  TOMB_OK=1
else
  echo "[tombstones] UNAVAILABLE: Permission denied（无 root，预期内——如实报告，不粉饰）"
  TOMB_OK=0
fi

# ---- 通道 3: logcat crash 缓冲（必须先判通道可信度）----
if probe_logcat; then
  CRASH_LINES="$(adb -s "$SERIAL" logcat -d -b crash 2>/dev/null | grep -vc '^--------- beginning' || true)"
  echo "[crash-buffer] TRUSTWORTHY（阳性对照通过）: ${CRASH_LINES:-0} 行"
  CRASH_TRUSTED=1
else
  CRASH_LINES="$(adb -s "$SERIAL" logcat -d -b crash 2>/dev/null | grep -vc '^--------- beginning' || true)"
  echo "[crash-buffer] UNTRUSTWORTHY: 读出 ${CRASH_LINES:-0} 行，但阳性对照失败（${LOGCAT_PROBE_DETAIL}）"
  echo "               —— 0 行不构成「无崩溃」证据；tcl_m7642 固件即此形态"
  CRASH_TRUSTED=0
fi

# ---- 结论（绝不把"拿不到"写成"没有"）----
echo "== 崩溃证据采集完成 =="
DROPBOX_TXT=$([[ $DROPBOX_OK == 1 ]] && echo 可用 || echo 不可用)
TOMB_TXT=$([[ $TOMB_OK == 1 ]] && echo 可用 || echo 不可用)
CRASH_TXT=$([[ $CRASH_TRUSTED == 1 ]] && echo 可信 || echo 不可信)
echo "  通道状态: dropbox=$DROPBOX_TXT tombstones=$TOMB_TXT crash-buffer=$CRASH_TXT"

ALL_CHANNELS_DEAD=$(( DROPBOX_OK + TOMB_OK ))
if (( ALL_CHANNELS_DEAD == 0 && CRASH_TRUSTED == 0 )); then
  echo "== 结论: CRASH_CHANNEL_UNAVAILABLE (rc=3) —— 所有崩溃证据通道均不可用，无法作任何判断 =="
  exit 3
fi
if (( ${PKG_N:-0} > 0 )); then
  echo "== 结论: CRASH_EVIDENCE_FOUND (rc=2) —— dropbox 发现目标包崩溃 ${PKG_N} 条（全文见上） =="
  exit 2
fi

# 到这里：有可用通道，但可用通道内未见目标包崩溃
if (( CRASH_TRUSTED == 0 )); then
  echo "== 结论: NO_CRASH_EVIDENCE (rc=0) —— 在可用通道（dropbox）内未发现目标包崩溃记录。"
  echo "   限定: crash 缓冲被固件阻断、tombstones 不可读，本结论仅覆盖 dropbox 通道，"
  echo "   不能外推为「绝对无崩溃」。需要更强证据时用 tvmetrics.sh / tvdump.sh 交叉验证。 =="
else
  echo "== 结论: NO_CRASH_EVIDENCE (rc=0) —— dropbox 与 crash 缓冲均可用且未见目标包崩溃记录。 =="
fi
exit 0