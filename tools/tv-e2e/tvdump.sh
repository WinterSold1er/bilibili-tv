#!/usr/bin/env bash
# tvdump.sh — uiautomator dump + 解析可见文案/控件坐标。
#
# 背景：tcl_m7642 播放中 screencap 常全黑（HWC overlay 不被截图捕获，实测
# mean≈0.25/255，见 README），此时 View 层文案是唯一的界面取证手段。
# 本机型实测 uiautomator dump 可用（会先打印一条 dalvik-cache mkdir 噪音，
# 以文件是否生成为准）。
#
# 用法: tvdump.sh [输出.xml]
#   默认输出 $TV_DUMP_DIR/uidump-<时间戳>.xml（目录默认 /tmp/tv-e2e-dumps）
#   stdout 打印: 节点总数、可见文案清单（文案 + bounds + resource-id + 焦点态）
# 退出码: 0=dump 成功（含"0 条可见文案"——会明示，播放画面可能本就无文本节点）
#         1=设备/命令错误  3=UI_DUMP_UNAVAILABLE（dump 未生成文件/输出为空/XML 不可解析）
# 环境变量: TV_ADB_SERIAL（默认 127.0.0.1:15555）、TV_DUMP_DIR（默认 /tmp/tv-e2e-dumps）
set -euo pipefail

SERIAL="${TV_ADB_SERIAL:-127.0.0.1:15555}"
DUMP_DIR="${TV_DUMP_DIR:-/tmp/tv-e2e-dumps}"
REMOTE="/sdcard/tv-e2e-uidump.xml"

LIB_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=./tvlib.sh
source "$LIB_DIR/tvlib.sh"

mkdir -p "$DUMP_DIR"
OUT="${1:-$DUMP_DIR/uidump-$(date +%Y%m%d-%H%M%S).xml}"

lock_warn
if ! device_online "$SERIAL"; then
  echo "ERROR: 设备 ${SERIAL} 不在线（见 README 恢复步骤）" >&2; exit 1
fi

echo "[dump] uiautomator dump -> $REMOTE ..."
DUMP_OUT="$(adb -s "$SERIAL" shell uiautomator dump "$REMOTE" 2>&1)" || true
echo "[dump] 设备输出: $(head -n2 <<<"$DUMP_OUT" | tr '\n' ' ')"
if ! adb -s "$SERIAL" shell "test -s $REMOTE" >/dev/null 2>&1; then
  echo "UI_DUMP_UNAVAILABLE: uiautomator 未生成非空文件 $REMOTE（输出: $DUMP_OUT）" >&2
  exit 3
fi

adb -s "$SERIAL" exec-out cat "$REMOTE" >"$OUT" 2>/dev/null
BYTES="$(wc -c <"$OUT")"
if (( BYTES == 0 )); then
  echo "UI_DUMP_UNAVAILABLE: exec-out cat 取回 0 字节（$REMOTE 在设备上非空）" >&2
  rm -f "$OUT"
  exit 3
fi
echo "[dump] XML 已取回: $OUT（$BYTES 字节）"

# 解析：节点总数、可见文案清单、焦点控件。解析失败 = 通道不可用（绝不呈现为成功）。
set +e
python3 - "$OUT" <<'PYEOF'
import sys, xml.etree.ElementTree as ET
path = sys.argv[1]
try:
    tree = ET.parse(path)
except ET.ParseError as e:
    print(f"UI_DUMP_UNAVAILABLE: XML 解析失败（{e}）——原始文件保留在 {path} 供人工检查", file=sys.stderr)
    sys.exit(3)
root = tree.getroot()
nodes = list(root.iter("node"))
texts, focused = [], []
for n in nodes:
    txt = (n.get("text") or "").strip()
    desc = (n.get("content-desc") or "").strip()
    bounds = n.get("bounds") or "?"
    rid = (n.get("resource-id") or "").rsplit("/", 1)[-1] or "-"
    cls = (n.get("class") or "").rsplit(".", 1)[-1]
    if n.get("focused") == "true":
        focused.append(f"text='{txt or desc}' class={cls} bounds={bounds}")
    if txt or desc:
        texts.append(f"  {bounds} id={rid} focused={n.get('focused')} '{txt or desc}'")
print(f"UI_DUMP_OK: 节点总数={len(nodes)}  可见文案={len(texts)} 条")
if focused:
    print("焦点控件:")
    for f in focused[:5]:
        print(f"  {f}")
else:
    print("焦点控件: <无 focused=true 节点>")
if texts:
    print("可见文案清单:")
    for t in texts[:200]:
        print(t)
    if len(texts) > 200:
        print(f"  ...（其余 {len(texts)-200} 条略，完整数据在 {path}）")
else:
    print("注意: dump 成功但 0 条可见文案——播放画面可能无文本节点（Surface 渲染）；")
    print("      这不等于界面异常，也不等于界面正常，仅表示 View 层无文案证据。")
PYEOF
PY_RC=$?
set -e

# 清理设备端临时文件（失败不影响结果）
adb -s "$SERIAL" shell "rm -f $REMOTE" >/dev/null 2>&1 || true

if (( PY_RC != 0 )); then
  echo "UI_DUMP_UNAVAILABLE: 解析阶段失败（rc=$PY_RC），原始 XML 保留: $OUT" >&2
  exit 3
fi
echo "[dump] 完成: $OUT"
exit 0