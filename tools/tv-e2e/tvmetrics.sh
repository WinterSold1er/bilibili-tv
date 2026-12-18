#!/usr/bin/env bash
# tvmetrics.sh — dumpsys media.metrics 摘要（tcl_m7642 实测可用的唯一解码诊断通道）。
#
# 背景：本机型 logcat 被固件阻断（README「logcat 被固件阻断」），解码器错误/丢帧/
# 卡顿只能靠 media.metrics。记录字段语义（uid/pid/时间戳的位置）按 2026-12-13
# 真机样本反推：f3=uid、f6=pid、f8=纳秒时间戳（douyu 崩溃 pid=14770 与记录 f6
# 交叉验证一致）；pkg 字段（f4）仅部分记录携带。
#
# 用法:
#   tvmetrics.sh                 可 diff 摘要（按记录 id 排序、kv 按 key 排序、含聚合行）
#   tvmetrics.sh --raw           原始 dumpsys 输出（取证留档）
#   tvmetrics.sh --pkg NAME      按 pkg 字段过滤（记录不携带 pkg 时会提示改用 --pid/--uid）
#   tvmetrics.sh --pid N         按 pid 字段过滤（如 pidof com.wintersold1er.bilitv）
#   tvmetrics.sh --uid N         按 uid 字段过滤
# 退出码: 0=通道可用（含"0 条记录"，会明示 0 条≠解码健康）  1=设备/命令错误
#         3=MEDIA_METRICS_UNAVAILABLE（dumpsys 通道本身失败）
# 环境变量: TV_ADB_SERIAL（默认 127.0.0.1:15555）
set -euo pipefail

SERIAL="${TV_ADB_SERIAL:-127.0.0.1:15555}"
LIB_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=./tvlib.sh
source "$LIB_DIR/tvlib.sh"

lock_warn

# 参数解析先于设备检查（离线时也不掩盖用法错误）
RAW_MODE=0; FILTER_KEY=""; FILTER_VAL=""; FIELD=""
while (($#)); do
  case "$1" in
    --raw) RAW_MODE=1; shift;;
    --pkg|--pid|--uid)
      FILTER_KEY="$1"; FILTER_VAL="${2:?选项 $1 需要值}"
      case "$FILTER_KEY" in
        --pkg) FIELD=pkg;; --pid) FIELD=pid;; --uid) FIELD=uid;;
      esac
      shift 2;;
    *) echo "ERROR: 未知参数 '$1'（支持 --raw / --pkg / --pid / --uid）" >&2; exit 1;;
  esac
done

if ! device_online "$SERIAL"; then
  echo "ERROR: 设备 ${SERIAL} 不在线（见 README 恢复步骤）" >&2; exit 1
fi

RAW="$(adb -s "$SERIAL" shell dumpsys media.metrics 2>&1)" || {
  echo "ERROR: dumpsys media.metrics 执行失败: $RAW" >&2; exit 1; }
if ! grep -q "media.metrics" <<<"$RAW"; then
  echo "MEDIA_METRICS_UNAVAILABLE: dumpsys 输出异常（首行: $(head -n1 <<<"$RAW")）——解码诊断通道不可用" >&2
  exit 3
fi

if (( RAW_MODE )); then
  printf '%s\n' "$RAW"
  exit 0
fi

python3 - "$RAW" "${FIELD:-}" "${FILTER_VAL:-}" <<'PYEOF'
import sys, re, datetime, collections

raw = sys.argv[1]
field = sys.argv[2] if len(sys.argv) > 2 else ""
filt = sys.argv[3] if len(sys.argv) > 3 else ""

# 头部统计行（原样保留，可 diff）
for line in raw.splitlines():
    if re.search(r"(Protocol Version|Metrics gathering|Since Boot|Records Discarded)", line):
        print("# " + line.strip())

recs = []
bad = 0
for line in raw.splitlines():
    m = re.match(r"\s*(\d+): \[(.*)\]\s*$", line)
    if not m:
        continue
    idx, body = m.group(1), m.group(2)
    toks = body.split(":")
    if len(toks) < 10:
        bad += 1
        print(f"# [warn] record {idx} 结构异常（<10 字段），原样保留: {body}")
        continue
    f = toks[:10]
    rtype, rid, uid, pkg, pid = f[1], f[2], f[3], f[4], f[6]
    try:
        ts = int(f[8]) // 10**9
    except ValueError:
        ts = 0
    nkv = int(f[9]) if f[9].isdigit() else -1
    kvs = toks[10:10 + nkv] if nkv > 0 else toks[10:]
    # 记录体常以悬空冒号结尾（...=value:]），会切出一个空 token——过滤掉，
    # 否则空列表被误判为"有结构外内容"
    extra = [t for t in (toks[10 + nkv:] if nkv > 0 else []) if t]
    if nkv > 0 and len(toks) not in (10 + nkv, 10 + nkv + 1):
        print(f"# [warn] record {idx} token 数({len(toks)})与声明 kv 数({nkv})不符，可能有值内含 ':'——原样并入 extra")
    kvmap = {}
    for kv in kvs:
        k, _, v = kv.partition("=")
        kvmap[k] = v
    if extra:
        # 值内含 ':' 等结构外内容时不丢数据，并入 extra
        kvmap["<structure-extra>"] = ":".join(extra)
    recs.append(dict(idx=idx, type=rtype, id=rid, uid=uid, pkg=pkg, pid=pid, ts=ts, kv=kvmap))

if bad:
    print(f"# [warn] {bad} 条记录结构异常（已在上方原样保留）")

if field:
    matched = [r for r in recs if (r.get(field) or "") == filt]
    if not matched:
        print(f"0 条记录匹配 {field}={filt}（共 {len(recs)} 条）")
        if field == "pkg":
            print("# 注意: media.metrics 记录常不携带 pkg 字段——请改用 --pid $(pidof 包名) 或 --uid 过滤")
        print("# 0 条匹配 ≠ 解码健康，仅表示无匹配记录")
        sys.exit(0)
    recs = matched

def sort_key(r):
    return int(r["id"]) if str(r["id"]).isdigit() else 0

type_counts = collections.Counter()
dropped_total = 0
codec_counts = collections.Counter()
for r in sorted(recs, key=sort_key):
    type_counts[r["type"]] += 1
    tstr = datetime.datetime.fromtimestamp(r["ts"]).strftime("%Y-%m-%d %H:%M:%S") if r["ts"] else "-"
    kvs = " ".join(f"{k}={r['kv'][k]}" for k in sorted(r["kv"]))
    print(f"[{r['type']}] id={r['id']} uid={r['uid']} pkg={r['pkg'] or '-'} pid={r['pid']} ts={tstr} {kvs}")
    for k, v in r["kv"].items():
        if k.endswith(".dropped"):
            try:
                dropped_total += int(v)
            except ValueError:
                pass
        if k == "android.media.mediacodec.codec":
            codec_counts[v] += 1

print("# --- 聚合（可 diff） ---")
print(f"# records_total={len(recs)} types=" + " ".join(f"{k}:{v}" for k, v in sorted(type_counts.items())))
print(f"# dropped_frames_total={dropped_total}")
if codec_counts:
    print("# codecs: " + " ".join(f"{k}x{v}" for k, v in sorted(codec_counts.items())))
if not recs:
    print("# 注意: 0 条 finalized 记录 ≠ 解码健康，仅表示当前无已结算指标（指标有结算周期）")
PYEOF