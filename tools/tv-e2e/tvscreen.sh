#!/usr/bin/env bash
# tvscreen.sh — TCL 电视截图（自动剥离固件 banner 污染），并打印当前前台 Activity。
#
# 画面内容判据（2026-12-13 新增）：PNG 完整性 ≠ 画面正常。本机型播放中
# screencap 常全黑（HWC overlay 不被截图捕获，实测 mean≈0.25/255），旧版只
# 校验魔数/IEND 会对黑帧打印 OK——虚假成功。现按灰度直方图判：
#   mean < 2/255            -> FRAME_BLACK（rc=2，截图不构成界面证据）
#   mean >= 2 且 stdev < 1  -> SUSPECT_BLACK（rc=3，近单色帧，证据存疑）
#   其余                    -> OK（rc=0，附 mean/stdev 实测值）
#   python3-PIL 缺失        -> FRAME_ANALYSIS_UNAVAILABLE（rc=4，画面未验证，绝不当 OK）
# 用法: tvscreen.sh <out.png>
# 坑:  该固件 `exec-out screencap -p` 输出前部被 "Init wrapper sys mutex ..." banner
#      污染（实测偏移 44-45 字节，脚本按 PNG 魔数定位，不依赖固定偏移）。
# 退出码: 0=OK  1=硬错误（设备离线/screencap 失败/PNG 不完整）
#         2=FRAME_BLACK  3=SUSPECT_BLACK  4=FRAME_ANALYSIS_UNAVAILABLE（PIL 缺失）
set -euo pipefail

SERIAL="${TV_ADB_SERIAL:-127.0.0.1:15555}"
OUT="${1:?用法: tvscreen.sh <out.png>}"

command -v adb >/dev/null || { echo "ERROR: adb 不存在" >&2; exit 1; }

# 未持设备锁告警（并发安全，见 README）
if [[ "${TV_LOCK_HELD:-}" != "1" ]]; then
  echo "WARN: 未持有设备锁——建议经 tools/tv-e2e/tvlock.sh 包裹执行（并发安全）" >&2
fi

# 设备连通性预检（给出可读错误而非静默失败）
if ! adb devices | grep -q "^${SERIAL}[[:space:]]*device$"; then
  echo "ERROR: 设备 ${SERIAL} 不在线。恢复步骤:" >&2
  echo "  ssh -f -N -L ${SERIAL##*:}:192.168.15.126:5555 weather" >&2
  echo "  adb connect ${SERIAL}" >&2
  exit 1
fi

TMP="$(mktemp /tmp/tvscreen.XXXXXX.png)"
trap 'rm -f "$TMP"' EXIT

adb -s "$SERIAL" exec-out screencap -p >"$TMP" 2>/dev/null || {
  echo "ERROR: screencap 命令失败（设备 ${SERIAL}）" >&2; exit 1; }

# 幂等剥离 banner + PNG 完整性校验 + 画面内容判据。
# 退出码由 python 决定：0=OK 1=硬错误 2=FRAME_BLACK 3=SUSPECT_BLACK 4=PIL 缺失。
set +e
python3 - "$TMP" "$OUT" <<'PYEOF'
import sys
src, dst = sys.argv[1], sys.argv[2]
MAGIC = b"\x89PNG\r\n\x1a\n"
with open(src, "rb") as f:
    data = f.read()
if not data:
    sys.exit("ERROR: screencap 返回空数据，设备可能异常")
i = data.find(MAGIC)
if i < 0:
    sys.exit(f"ERROR: 输出中找不到 PNG 魔数（{len(data)} 字节），screencap 可能返回了错误文本")
payload = data[i:]
if len(payload) < 100 or b"IEND" not in payload[-64:]:
    sys.exit("ERROR: PNG 数据不完整（缺少 IEND 结尾），截图被截断")
with open(dst, "wb") as f:
    f.write(payload)

# 画面内容判据：PNG 合法不代表拍到了正常画面（播放中 HWC 黑帧实测 mean≈0.25/255）
try:
    from PIL import Image
except ImportError:
    print(f"FRAME_ANALYSIS_UNAVAILABLE: 截图已落盘 {dst}，但 python3-PIL 缺失，画面内容未验证"
          "——不得据此判定界面正常；请安装 Pillow 后重拍或改用 tvdump.sh 取证", file=sys.stderr)
    sys.exit(4)
img = Image.open(dst).convert("L")
hist = img.histogram()
n = sum(hist)
mean = sum(k * v for k, v in enumerate(hist)) / n
var = sum(v * (k - mean) ** 2 for k, v in enumerate(hist)) / n
sd = var ** 0.5

banner = f"（已剥离 {i} 字节 banner）" if i > 0 else "（输出本就合法，未改动）"
if mean < 2.0:
    print(f"FRAME_BLACK: 截图 {len(payload)} 字节 -> {dst}{banner}，但画面近全黑 "
          f"mean={mean:.2f}/255 (<2.0)。播放中 screencap 受 HWC 限制常全黑——"
          "此截图不构成界面证据；界面取证改用 tvdump.sh（View 层文案）/ tvmetrics.sh（解码指标）")
    sys.exit(2)
if sd < 1.0:
    print(f"SUSPECT_BLACK: 截图 {len(payload)} 字节 -> {dst}{banner}，但画面方差极低 "
          f"mean={mean:.2f}/255 stdev={sd:.2f} (<1.0)——疑似单色/近黑帧，界面证据存疑，"
          "建议改用 tvdump.sh 交叉验证")
    sys.exit(3)
print(f"OK: 截图 {len(payload)} 字节 -> {dst}{banner}")
print(f"画面检查: mean={mean:.2f}/255 stdev={sd:.2f}（正常帧，非黑屏判据 mean>=2 且 stdev>=1）")
PYEOF
PY_RC=$?
set -e
if (( PY_RC != 0 )); then
  # 硬错误（rc=1）时 python 已把原因写到 stderr；分类状态码 2/3/4 也已打印状态行
  exit $PY_RC
fi

# 顺带打印前台 Activity（焦点为主、mResumedActivity 为辅；取不到时如实显示 <未知>）
FOCUS="$(adb -s "$SERIAL" shell 'dumpsys window 2>/dev/null | grep -m1 "mCurrentFocus"' 2>/dev/null | tr -d '\r' | sed 's/.*mCurrentFocus=//' || true)"
ACT="$(adb -s "$SERIAL" shell "dumpsys activity activities | grep -m1 'mResumedActivity'" 2>/dev/null | grep -oE '[A-Za-z0-9_.]+/[.A-Za-z0-9_]+(.\$[0-9]+)?' | head -n1 || true)"
echo "前台焦点: ${FOCUS:-<未知>}；mResumedActivity: ${ACT:-<未知>}"