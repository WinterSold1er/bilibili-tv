#!/usr/bin/env bash
# acceptance.sh — bilibili-tv × TCL tcl_m7642 一键验收链（分阶段 / 可续跑 / 结果结构化）。
#
# 用法:
#   tools/tv-e2e/acceptance.sh                      # 全链（阶段 0–6）
#   tools/tv-e2e/acceptance.sh --from 3             # 从阶段 3 续跑（阶段 0 门禁仍执行）
#   tools/tv-e2e/acceptance.sh --only 4             # 只跑单阶段
#   tools/tv-e2e/acceptance.sh --no-sweep           # 跳过阶段 5 巡检
#   tools/tv-e2e/acceptance.sh --out /tmp/acc-x     # 指定输出目录
#   tools/tv-e2e/acceptance.sh --serial 127.0.0.1:15555
#   tools/tv-e2e/acceptance.sh --help
#
# 阶段设计（判定语义只有 PASS/FAIL/UNVERIFIED/SKIPPED/BLOCKED；证据拿不到一律 UNVERIFIED，绝不当 PASS）:
#   0 channel      tvconnect.sh 恢复 ssh 隧道通道。失败 → 整体 BLOCKED_DEVICE，中止，退出码 3。
#                  （通道恢复本身不操作设备 UI，按 tvconnect.sh 约定无需锁；恢复后的设备操作各阶段自管。）
#   1 build-clean  硬门槛：pm path → pull base.apk → sha256 留档 → 解压 dex/arsc/so →
#                  插桩关键字 grep -c（ACCEPT_DIRTY_KEYWORDS，默认 INSTRUMENT|instrLog|instrument4003|FAULT-INJECT）。
#                  命中 → FAIL(DIRTY_BUILD) 中止全链（后续阶段记 SKIPPED，绝不在插桩构建上出结论）；
#                  证据拿不到（pm path 空/pull 失败/解压失败）→ UNVERIFIED(BUILD_UNVERIFIED)，继续但封顶整体判定。
#   2 login-state  进个人中心 dump 查 lsCoco。⚠ 严禁点「退出登录」、严禁向个人中心/覆盖页发 OK；
#                  只允许 tap dump 找到的入口 + 一次 BACK 退出。查不到 → UNVERIFIED(LOGIN_UNVERIFIED)，继续不中止。
#   3 repro-4003   verify/repro4003.sh 最多 3 次，要求 3/3 全部成功才 PASS；首次失败即早停
#                  （「连续 3 次」判据已破，不再重试到假阳性）→ FAIL(REPRO_NOT_FOUND)，逐次记录证据路径。
#   4 fallback     verify/verify_fallback.sh --skip-repro（A 用户可见提示文案[本固件捕获受限，
#                  未捕获=UNVERIFIED 不判 FAIL] / A2 metrics 级联机制证据 / B 无终态错误页 /
#                  C 播放连续性[进度秒或连续性探针]）。依赖阶段 3 PASS；否则 SKIPPED(DEP_REPRO_FAILED)。
#                  子脚本 VERDICT 映射：PASS→PASS；PASS_WITH_UNVERIFIED_A(_A2)→UNVERIFIED
#                  （机制证据全过但用户可见提示未验证——不得记 PASS）；FAIL→FAIL；其余 rc→UNVERIFIED。
#   5 sweep        sweeps/sweep.sh --deep（18 步巡检，内部每步自持 tvlock，故本阶段不加外层锁）。
#                  解析 SUMMARY 行：FAIL>0→FAIL；UNVERIFIED>0→UNVERIFIED；否则 PASS。
#                  前台污染守卫中止（sweep 退出码 6 / ROUND_STATUS=INVALID_CONTAMINATED）→
#                  UNVERIFIED(INVALID_CONTAMINATED)：轮次结论无效，非 App FAIL、不得当 PASS。
#   6 summary      合并各阶段 fragment → ACCEPTANCE_RESULT.json + 人类可读摘要 + 总退出码。
#
# 总退出码: 0=PASS  1=FAIL  2=UNVERIFIED  3=BLOCKED_DEVICE  4=参数错误  5=验收脚本自身 bug（非 App 结论）
#
# 安全铁律（本脚本硬约束，改动时不得破坏）:
#   - 所有设备操作经 tvlock.sh 串行化（阶段 5 除外：sweep.sh 内部逐操作自锁，见上）。
#   - 禁止 adb kill-server / adb install。
#   - 绝对禁止 keyevent 26（POWER）及任何待机/关机键——本脚本全文不出现、不发送（历史事故：
#     POWER 使电视待机并切断网络 adb，远程无法唤醒，失联 8 小时）。
#   - 只操作电视 serial（默认 127.0.0.1:15555）；--serial 传 emulator-* / *:5554 / *:5556 直接拒绝（退出码 4）。
#     所有 adb 命令显式 -s；仅 `adb devices` 只读列表例外（不选中设备）。
#
# 环境变量（输入）:
#   TV_ADB_SERIAL           电视 serial（默认 127.0.0.1:15555；可被 --serial 覆盖）
#   ACCEPT_DIRTY_KEYWORDS   插桩关键字 | 分隔正则（默认 INSTRUMENT|instrLog|instrument4003|FAULT-INJECT）
#   TV_EVID_DIR             repro/fallback 证据根（默认本脚本设为 $OUT_DIR/e2e-verify 并 export）
#   TV_LOCK_FILE/TV_LOCK_TIMEOUT  透传 tvlock.sh（默认 /tmp/tv-device.lock，600s）
#   BV/TITLE/KW             透传 repro4003.sh 候选视频覆盖
#
# 输出（$OUT_DIR，默认 /tmp/acceptance-<时间戳>/）:
#   ACCEPTANCE_RESULT.json          结构化验收结果（阶段/判定/证据/时间戳/总判定/退出码）
#   logs/stage-NN-*.log             各阶段设备操作与子脚本输出转录
#   stages/stage-NN.json            各阶段判定 fragment（续跑时合并）
#   evidence/app-base.apk           阶段 1 APK 留档 + sha256
#   evidence/build-scan/            阶段 1 解压出的 dex/arsc/so 扫描对象
#   e2e-verify/repro-*/ fallback-*/ 阶段 3/4 证据（TV_EVID_DIR 指向此处）
#   sweep-round/                    阶段 5 巡检轮次目录（summary.json/tsv 在内）

set -euo pipefail

SELF_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TVE="$SELF_DIR"
export TVE   # 阶段主体脚本（tvlock 子进程）需要定位同目录工具
PKG="com.wintersold1er.bilitv"

# ---------------------------------------------------------------- 参数解析
usage() {
  cat <<'EOF'
acceptance.sh — bilibili-tv TCL 真机一键验收链（分阶段/可续跑/结果结构化）

用法:
  tools/tv-e2e/acceptance.sh [选项]

选项:
  --from <0-6>     从阶段 N 续跑（阶段 0 通道门禁仍执行；6=仅汇总）
  --only <0-6>     只跑阶段 N（1–5 仍需阶段 0 门禁；0=仅通道；6=仅汇总）
  --no-sweep       跳过阶段 5 全功能巡检（记 SKIPPED）
  --out <dir>      输出目录（默认 /tmp/acceptance-<时间戳>/；续跑请复用同一目录）
  --serial <s>     电视 adb serial（默认 $TV_ADB_SERIAL 或 127.0.0.1:15555；
                   拒绝 emulator-*/5554/5556——严禁操作 redroid 容器）
  -h, --help       本帮助

阶段:
  0 channel      通道恢复（tvconnect.sh）            失败 → BLOCKED_DEVICE(退出 3)
  1 build-clean  构建洁净性硬门槛（插桩关键字=0）    DIRTY_BUILD → 中止全链
  2 login-state  个人中心 lsCoco（严禁点退出登录）   查不到 → UNVERIFIED 继续
  3 repro-4003   4003 确定性复现（3/3 连续成功）     未复现 → REPRO_NOT_FOUND
  4 fallback     降级阶梯 A/B/C（依赖阶段 3 PASS）
  5 sweep        18 步全功能巡检（--deep）
  6 summary      ACCEPTANCE_RESULT.json + 摘要

总退出码: 0=PASS  1=FAIL  2=UNVERIFIED  3=BLOCKED_DEVICE  4=参数错误  5=脚本自身bug
安全: 全部设备操作经 tvlock.sh；禁 adb kill-server；绝不发 POWER(26)/待机键；只碰电视 serial。
EOF
}

FROM="" ; ONLY="" ; NO_SWEEP=0 ; OUT_DIR="" ; SERIAL_OPT=""
while (( $# )); do
  case "$1" in
    --from)    FROM="${2:?--from 需要阶段号 0-6}"; shift ;;
    --only)    ONLY="${2:?--only 需要阶段号 0-6}"; shift ;;
    --no-sweep) NO_SWEEP=1 ;;
    --out)     OUT_DIR="${2:?--out 需要目录}"; shift ;;
    --serial)  SERIAL_OPT="${2:?--serial 需要 serial}"; shift ;;
    -h|--help) usage; exit 0 ;;
    *) echo "ERROR: 未知参数 '$1'（--help 看用法）" >&2; exit 4 ;;
  esac
  shift
done

[[ -z "$FROM" || "$FROM" =~ ^[0-6]$ ]] || { echo "ERROR: --from 须为阶段号 0-6（收到 '$FROM'）" >&2; exit 4; }
[[ -z "$ONLY" || "$ONLY" =~ ^[0-6]$ ]] || { echo "ERROR: --only 须为阶段号 0-6（收到 '$ONLY'）" >&2; exit 4; }
if [[ -n "$FROM" && -n "$ONLY" ]]; then
  echo "ERROR: --from 与 --only 互斥，不能同时使用" >&2; exit 4
fi

SERIAL="${SERIAL_OPT:-${TV_ADB_SERIAL:-127.0.0.1:15555}}"
# serial 合法性 + 模拟器硬拒绝（绝不操作 emulator-5554/5556）
[[ "$SERIAL" =~ ^[A-Za-z0-9._:-]+$ ]] || { echo "ERROR: serial '$SERIAL' 含非法字符" >&2; exit 4; }
case "$SERIAL" in
  emulator-*|*:5554|*:5556)
    echo "ERROR: 拒绝 serial '$SERIAL'——emulator-5554/5556 是 redroid 容器，严禁操作；请指定电视 serial（默认 127.0.0.1:15555）" >&2
    exit 4 ;;
esac
export TV_ADB_SERIAL="$SERIAL"

OUT_DIR="${OUT_DIR:-/tmp/acceptance-$(date +%Y%m%d-%H%M%S)}"
mkdir -p "$OUT_DIR/logs" "$OUT_DIR/stages" "$OUT_DIR/evidence"
export OUT_DIR
export TV_EVID_DIR="${TV_EVID_DIR:-$OUT_DIR/e2e-verify}"
mkdir -p "$TV_EVID_DIR"
export ACCEPT_DIRTY_KEYWORDS="${ACCEPT_DIRTY_KEYWORDS:-INSTRUMENT|instrLog|instrument4003|FAULT-INJECT}"
DIRTY_KEYWORDS="$ACCEPT_DIRTY_KEYWORDS"

# ---------------------------------------------------------------- 脚本自身错误可见化
# 子命令失败一律显式捕获 rc（|| rc=$?），因此本 trap 只会因「验收脚本自身缺陷/未预期失败」触发。
on_unexpected_error() {
  local rc=$? line="${1:-?}"
  cat >&2 <<EOF

################################################################
# ACCEPTANCE SCRIPT ERROR — 验收脚本自身意外失败（行 $1, rc=$rc）。
# 这是 harness 缺陷/环境异常，不是 App 或设备的判定结论；
# 本次运行的判定不可引用。输出目录: ${OUT_DIR}
# 排查: bash -x tools/tv-e2e/acceptance.sh ... ；阶段日志 ${OUT_DIR}/logs/
################################################################
EOF
  exit 5
}
trap 'on_unexpected_error $LINENO' ERR

# ---------------------------------------------------------------- 通用工具
now_iso() { date +%Y-%m-%dT%H:%M:%S%z; }

log()  { printf '[acceptance %s] %s\n' "$(date +%H:%M:%S)" "$*"; }

# 每阶段状态
STAGE_NO=0 ; STAGE_SLUG="" ; STAGE_LOG="" ; STAGE_START_EPOCH=0 ; STAGE_START_ISO=""
STAGE_EVIDENCE="" ; STAGE3_PASS=0 ; RUN_VERDICTS="" ; FINAL_EXIT=0
ABORT_CHAIN=0   # 阶段 1 DIRTY_BUILD → 中止全链（插桩构建上不出任何结论）

stage_slug() { # $1=stage_no → slug
  case "$1" in
    0) echo channel ;; 1) echo build-clean ;; 2) echo login-state ;;
    3) echo repro-4003 ;; 4) echo fallback ;; 5) echo sweep ;; 6) echo summary ;;
    *) echo "stage-$1" ;;
  esac
}

stage_evidence() { STAGE_EVIDENCE="${STAGE_EVIDENCE}${1}"$'\n'; }

stage_begin() { # $1=stage_no $2=slug
  STAGE_NO="$1"; STAGE_SLUG="$2"
  STAGE_START_EPOCH="$(date +%s)"; STAGE_START_ISO="$(now_iso)"
  STAGE_LOG="$OUT_DIR/logs/stage-$(printf '%02d' "$1")-$2.log"
  : > "$STAGE_LOG"
  STAGE_EVIDENCE=""
  log "==== [阶段 $1] 开始: $2 ===="
}

# 写阶段 fragment（JSON）并打印阶段结论行
finish_stage() { # $1=verdict $2=code $3=notes（可多行）
  local verdict="$1" code="$2" notes="$3"
  local end_epoch end_iso dur
  end_epoch="$(date +%s)"; end_iso="$(now_iso)"; dur=$(( end_epoch - STAGE_START_EPOCH ))
  FRAG_STAGE="$STAGE_NO" FRAG_NAME="$STAGE_SLUG" FRAG_VERDICT="$verdict" \
  FRAG_CODE="$code" FRAG_START="$STAGE_START_ISO" FRAG_END="$end_iso" FRAG_DUR="$dur" \
  FRAG_EVIDENCE="$STAGE_EVIDENCE" FRAG_NOTES="$notes" FRAG_LOG="$STAGE_LOG" \
  python3 - <<'PY'
import json, os
rec = {
    "stage": int(os.environ["FRAG_STAGE"]),
    "name": os.environ["FRAG_NAME"],
    "verdict": os.environ["FRAG_VERDICT"],
    "code": os.environ.get("FRAG_CODE", ""),
    "started_at": os.environ.get("FRAG_START", ""),
    "ended_at": os.environ.get("FRAG_END", ""),
    "duration_s": int(os.environ.get("FRAG_DUR", "0") or 0),
    "log": os.environ.get("FRAG_LOG", ""),
    "evidence": [x for x in os.environ.get("FRAG_EVIDENCE", "").splitlines() if x.strip()],
    "notes": os.environ.get("FRAG_NOTES", ""),
}
p = os.path.join(os.environ["OUT_DIR"], "stages", "stage-%02d.json" % rec["stage"])
with open(p, "w", encoding="utf-8") as f:
    json.dump(rec, f, ensure_ascii=False, indent=2)
PY
  log "==== [阶段 $STAGE_NO] 判定: $verdict ${code:+($code)}  耗时 ${dur}s ===="
  if [[ -n "$notes" ]]; then printf '%s\n' "$notes" | sed 's/^/         /'; fi
  RUN_VERDICTS="$RUN_VERDICTS $verdict"
}

mark_skipped() { # $1=stage_no $2=slug $3=code $4=reason
  STAGE_NO="$1"; STAGE_SLUG="$2"
  STAGE_START_EPOCH="$(date +%s)"; STAGE_START_ISO="$(now_iso)"
  STAGE_LOG="/dev/null"; STAGE_EVIDENCE=""
  finish_stage "SKIPPED" "$3" "$4"
}

# ---------------------------------------------------------------- 阶段 0：通道
stage0_channel() {
  stage_begin 0 channel
  log "阶段 0：通道恢复（tvconnect.sh——跳板检查/隧道重建/等待 device；本步不操作设备 UI）"
  local rc=0
  "$TVE/tvconnect.sh" 2>&1 | tee -a "$STAGE_LOG" || rc=$?
  if (( rc == 0 )); then
    stage_evidence "$STAGE_LOG"
    finish_stage PASS "" "通道已恢复（serial=$TV_ADB_SERIAL）。诊断全文: $STAGE_LOG"
    return 0
  fi
  stage_evidence "$STAGE_LOG"
  finish_stage BLOCKED "BLOCKED_DEVICE" \
"tvconnect.sh rc=$rc——跳板机/隧道/电视任一环节不可达（诊断证据链见 $STAGE_LOG）。
处置：按 tvconnect.sh 输出恢复通道（常见：现场唤醒 weather 跳板机；电视待机需物理遥控器唤醒，
严禁 adb 发唤醒键/POWER）后重跑：tools/tv-e2e/acceptance.sh --from 1 --out $OUT_DIR"
  return 1
}

# ---------------------------------------------------------------- 阶段 1：构建洁净性
stage1_build() {
  stage_begin 1 build-clean
  local apk="$OUT_DIR/evidence/app-base.apk"
  local sha_file="$OUT_DIR/evidence/build-clean.sha256"
  local scan_dir="$OUT_DIR/evidence/build-scan"
  mkdir -p "$scan_dir"
  log "阶段 1：构建洁净性硬门槛（关键字: $DIRTY_KEYWORDS）"

  # 1a) pm path（经设备锁）
  local rc=0 pm_raw apk_path
  pm_raw="$("$TVE/tvlock.sh" bash -c "adb -s '$TV_ADB_SERIAL' shell pm path '$PKG' 2>/dev/null" \
    | tr -d '\r' | tee -a "$STAGE_LOG")" || rc=$?
  apk_path="$(sed -n 's/^package://p' <<<"$pm_raw" | head -n1)"
  if (( rc != 0 )) || [[ -z "$apk_path" ]]; then
    finish_stage UNVERIFIED "BUILD_UNVERIFIED" \
"pm path 失败或为空（rc=$rc）——App 可能未安装；构建洁净性无法核对，不得给出任何 PASS 结论。
处置：先部署干净包（参考 REPORT.md §5）再重跑本阶段。"
    return 0
  fi
  log "pm path: $apk_path"

  # 1b) pull base.apk（经设备锁）
  rc=0
  "$TVE/tvlock.sh" adb -s "$TV_ADB_SERIAL" pull "$apk_path" "$apk" >>"$STAGE_LOG" 2>&1 || rc=$?
  if (( rc != 0 )) || [[ ! -s "$apk" ]]; then
    finish_stage UNVERIFIED "BUILD_UNVERIFIED" \
"APK pull 失败（rc=$rc, 源: $apk_path）——构建洁净性无法核对。"
    return 0
  fi

  # 1c) sha256 留档（仅留档用途：失败降级为告警，不改变本阶段判定路径）
  rc=0
  ( cd "$OUT_DIR/evidence" && sha256sum "$(basename "$apk")" ) > "$sha_file" 2>/dev/null || rc=$?
  if (( rc != 0 )); then
    log "WARN: sha256sum 失败（rc=$rc）——留档不完整，继续扫描"
  fi

  # 1d) 解压扫描对象（APK 是 zip，dex 通常压缩存储——直接 grep APK 二进体会漏，必须解压后搜）
  local py_rc=0 py_out n_extracted
  py_out="$(python3 - "$apk" "$scan_dir" <<'PY'
import os, sys, zipfile
apk, outdir = sys.argv[1], sys.argv[2]
try:
    z = zipfile.ZipFile(apk)
except Exception as e:
    print(f"ERROR apk-zip: {e}")
    sys.exit(2)
n = 0
for name in z.namelist():
    if name.endswith(".dex") or name.endswith(".so") or name == "resources.arsc":
        safe = name.replace("/", "_").replace("..", "_")
        try:
            with open(os.path.join(outdir, safe), "wb") as f:
                f.write(z.read(name))
            n += 1
        except Exception as e:
            print(f"WARN extract {name}: {e}")
print(f"EXTRACTED={n}")
PY
)" || py_rc=$?
  printf '%s\n' "$py_out" >> "$STAGE_LOG"
  if (( py_rc != 0 )); then
    finish_stage UNVERIFIED "BUILD_UNVERIFIED" \
"APK 解压扫描失败（rc=$py_rc）: $(head -n1 <<<"$py_out")——不得给出 PASS 结论。"
    return 0
  fi
  n_extracted="$(sed -n 's/^EXTRACTED=//p' <<<"$py_out" | tail -1)"
  log "解压扫描对象: $n_extracted 个（dex/so/arsc）→ $scan_dir"

  # 1e) grep -c 插桩关键字（逐关键字汇总命中行数；必须全 0）
  local kw c total=0 hits_detail="" dirty=0
  IFS='|' read -ra KWS <<< "$DIRTY_KEYWORDS"
  if [[ ${#KWS[@]} -eq 0 || -z "${KWS[0]:-}" ]]; then
    finish_stage UNVERIFIED "BUILD_UNVERIFIED" "关键字清单为空（ACCEPT_DIRTY_KEYWORDS='$DIRTY_KEYWORDS'）——无法扫描。"
    return 0
  fi
  local f n
  for kw in "${KWS[@]}"; do
    c=0
    while IFS= read -r f; do
      n="$(grep -ac -- "$kw" "$f" 2>/dev/null || true)"
      c=$(( c + ${n:-0} ))
    done < <(find "$scan_dir" -maxdepth 1 -type f 2>/dev/null)
    total=$(( total + c ))
    hits_detail+="  关键字 '$kw' 命中行数: $c"$'\n'
    if (( c > 0 )); then dirty=1; fi
  done
  printf '%s' "$hits_detail" >> "$STAGE_LOG"
  stage_evidence "$apk"
  stage_evidence "$sha_file"
  stage_evidence "$scan_dir"
  local sha_line
  sha_line="$(head -n1 "$sha_file" 2>/dev/null || true)"

  if (( dirty == 1 )); then
    ABORT_CHAIN=1
    finish_stage FAIL "DIRTY_BUILD" \
"发现验证插桩（总命中行数=$total，APK sha256: $sha_line）。中止全链——绝不在插桩构建上出任何结论。
$hits_detail
处置：卸载/覆盖部署干净 release 包后重跑（--from 1）。"
    return 0
  fi
  finish_stage PASS "" \
"构建洁净：扫描 $n_extracted 个 dex/so/arsc，关键字 [$DIRTY_KEYWORDS] 命中全 0。APK sha256: $sha_line"
}

# ---------------------------------------------------------------- 阶段 2：登录态
stage2_login() {
  stage_begin 2 login-state
  log "阶段 2：登录态检查（个人中心 dump 查 lsCoco；严禁点「退出登录」/向该页发 OK）"
  local body="$OUT_DIR/logs/stage-02-body.sh"
  # 主体落盘为脚本文件（含嵌套 heredoc，故不用 bash -c 内联），在 tvlock 下执行。
  cat > "$body" <<'BODY'
#!/usr/bin/env bash
# stage-02 登录态检查主体（由 acceptance.sh 写入，在 tvlock.sh 设备锁下执行）。
# 硬规则：只允许 tap dump 找到的「个人中心/我的」入口 + 一次 BACK 退出；
#         严禁向个人中心/覆盖页发 OK（覆盖页无登出钮，但含登录/我的资产/权益中心/
#         直播广场等可交互入口，仅只读核验）；严禁点首页用户卡「退出登录」
#         （btn_logout）或退出弹窗「确定」。
set -uo pipefail
O="${OUT_DIR:?}"; T="${TVE:?}"
DETAIL="$O/logs/stage-02-detail.log"
: > "$DETAIL"
verdict() { printf 'LOGIN_CHECK=%s\n' "$1"; }

dump_to() { "$T/tvdump.sh" "$1" >>"$DETAIL" 2>&1; }

find_center() { # $1=xml $2=needle → "x y"
  python3 - "$1" "$2" <<'PY'
import re, sys
xml, needle = open(sys.argv[1], encoding='utf-8').read(), sys.argv[2]
for n in re.findall(r'<node[^>]*/?>', xml):
    texts = []
    for attr in ('text', 'content-desc'):
        m = re.search(attr + r'="([^"]*)"', n)
        if m:
            texts.append(m.group(1))
    if not any(needle in (x or '') for x in texts):
        continue
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
    if not b:
        continue
    x1, y1, x2, y2 = map(int, b.groups())
    if x2 > x1 and y2 > y1:
        print(f"{(x1+x2)//2} {(y1+y2)//2}")
        sys.exit(0)
sys.exit(1)
PY
}

echo "== [stage2] 登录态检查开始 =="
rc=0
timeout 60 "$T/tvlaunch.sh" --cold >>"$DETAIL" 2>&1 || rc=$?
if (( rc != 0 )); then
  echo "[stage2] ERROR: tvlaunch 冷启动失败（rc=$rc，详见 $DETAIL）"
  verdict ERROR; exit 0
fi
sleep 1
rc=0; dump_to "$O/evidence/login-home.xml" || rc=$?
if (( rc != 0 )); then
  echo "[stage2] ERROR: 主页 uiautomator dump 失败（rc=$rc；tcl_m7642 dump 通道异常时按 UNVERIFIED 处理）"
  verdict ERROR; exit 0
fi
xy=""
for anchor in "个人中心" "我的"; do
  if xy="$(find_center "$O/evidence/login-home.xml" "$anchor")"; then
    echo "[stage2] 入口锚点 '$anchor' @ $xy"
    break
  fi
  xy=""
done
if [[ -z "$xy" ]]; then
  echo "[stage2] ERROR: 主页 dump 未见「个人中心/我的」锚点（版本差异？）——evidence/login-home.xml"
  verdict ERROR; exit 0
fi
# shellcheck disable=SC2086
rc=0; timeout 20 "$T/tvtap.sh" $xy >>"$DETAIL" 2>&1 || rc=$?
if (( rc != 0 )); then
  echo "[stage2] WARN: 入口 tap 失败（rc=$rc），仍尝试 dump 当前页面"
fi
sleep 2.5
rc=0; dump_to "$O/evidence/login-profile.xml" || rc=$?
if (( rc != 0 )); then
  echo "[stage2] ERROR: 个人中心 dump 失败（rc=$rc）"
  verdict ERROR; exit 0
fi
if grep -q "lsCoco" "$O/evidence/login-profile.xml"; then
  echo "[stage2] FOUND: 个人中心出现 lsCoco"
  verdict FOUND
else
  echo "[stage2] NOT_FOUND: 个人中心 dump 未见 lsCoco（证据: $O/evidence/login-profile.xml）——可能未登录/展示差异，人工复核"
  verdict NOT_FOUND
fi
# 退出个人中心：只按 BACK；严禁 OK/退出登录
rc=0; timeout 15 "$T/tvkey.sh" BACK >>"$DETAIL" 2>&1 || rc=$?
if (( rc != 0 )); then
  echo "[stage2] WARN: BACK 退出失败（rc=$rc）——下一阶段冷启动会重置前台，无碍"
fi
exit 0
BODY
  chmod +x "$body"

  local rc=0 check=""
  "$TVE/tvlock.sh" bash "$body" 2>&1 | tee -a "$STAGE_LOG" || rc=$?
  check="$(sed -n 's/^LOGIN_CHECK=//p' "$STAGE_LOG" | head -n1)"

  stage_evidence "$OUT_DIR/evidence/login-home.xml"
  stage_evidence "$OUT_DIR/evidence/login-profile.xml"
  if (( rc != 0 )); then
    finish_stage UNVERIFIED "LOGIN_UNVERIFIED" \
"阶段主体异常退出（rc=$rc）——登录态未验证（非 App 结论；详见 $STAGE_LOG）。"
    return 0
  fi
  case "$check" in
    FOUND)
      finish_stage PASS "" "个人中心确认 lsCoco 在线（dump 证据: $OUT_DIR/evidence/login-profile.xml）" ;;
    NOT_FOUND)
      finish_stage UNVERIFIED "LOGIN_UNVERIFIED" \
"dump 已获取但未见 lsCoco——无法确认登录态（可能未登录或页面展示差异）。
不中止后续阶段，但整体判定封顶 UNVERIFIED；请人工复核电视端账号（⚠ 严禁点退出登录）。" ;;
    *)
      finish_stage UNVERIFIED "LOGIN_UNVERIFIED" \
"登录态检查未能执行（原因见 $STAGE_LOG 的 [stage2] ERROR 行）。整体判定封顶 UNVERIFIED。" ;;
  esac
}

# ---------------------------------------------------------------- 阶段 3：4003 复现
stage3_repro() {
  stage_begin 3 repro-4003
  log "阶段 3：4003 确定性复现（repro4003.sh，最多 3 次，要求 3/3 连续成功；首次失败即早停）"
  local i rc succ=0 evid hints runlog
  for i in 1 2 3; do
    runlog="$OUT_DIR/logs/stage-03-repro-run$i.log"
    echo "--- repro 第 $i/3 次尝试 ---" >> "$STAGE_LOG"
    rc=0
    "$TVE/tvlock.sh" "$TVE/verify/repro4003.sh" 2>&1 | tee "$runlog" >> "$STAGE_LOG" || rc=$?
    evid="$( { sed -n 's/^EVID_DIR=//p' "$runlog"; sed -n 's/^证据目录: //p' "$runlog"; } | tail -1 )"
    hints="$(grep -m1 '^HINT_SEEN=' "$runlog" || true)"
    log "[stage3] 第 $i 次: rc=$rc 证据=${evid:-无} ${hints}"
    if [[ -n "$evid" ]]; then
      stage_evidence "$evid"
      if [[ -f "$evid/metrics-after.txt" ]]; then
        stage_evidence "$evid/metrics-after.txt"
      fi
    fi
    if (( rc == 0 )); then
      succ=$(( succ + 1 ))
    else
      log "[stage3] 第 $i 次失败——早停：「连续 3 次成功」判据已破，不再重试（防止重试到假阳性）"
      break
    fi
  done
  if (( succ == 3 )); then
    STAGE3_PASS=1
    finish_stage PASS "" "4003 解码族错误连续 3 次复现（逐次证据目录已记录；metrics errcode diff 在各 repro-*/metrics-after.txt）"
  else
    STAGE3_PASS=0
    finish_stage FAIL "REPRO_NOT_FOUND" \
"4003 未达成连续 3 次复现（成功 $succ/3）。诚实记录，不重试到假阳性。
逐次结果与证据目录见 $STAGE_LOG 及 $OUT_DIR/logs/stage-03-repro-run*.log。
处置：人工复核素材/设备状态（4K 档是否开启、/data 不可读时清晰度设置无法直读）后 --from 3 重跑。"
  fi
}

# ---------------------------------------------------------------- 阶段 4：降级验证
stage4_fallback() {
  stage_begin 4 fallback
  log "阶段 4：降级阶梯验证（verify_fallback.sh --skip-repro；A 用户可见提示 / A2 metrics 级联机制证据 / B 无终态错误页 / C 播放连续性）"
  if (( STAGE3_PASS != 1 )); then
    finish_stage SKIPPED "DEP_REPRO_FAILED" \
"阶段 3 未 PASS（复现未达 3/3）——降级验证无意义，跳过。先 --from 3 修复复现。"
    return 0
  fi
  local rc=0 verdict_line fb_evid
  "$TVE/tvlock.sh" "$TVE/verify/verify_fallback.sh" --skip-repro 2>&1 | tee -a "$STAGE_LOG" || rc=$?
  verdict_line="$(sed -n 's/^VERDICT=//p' "$STAGE_LOG" | tail -1)"
  fb_evid="$(sed -n 's/^EVID_DIR=//p' "$STAGE_LOG" | tail -1)"
  if [[ -n "$fb_evid" ]]; then stage_evidence "$fb_evid"; fi
  # r5 verdict 映射（verify_fallback 退出码 0=PASS / 1=FAIL / 2=UNVERIFIED 系）：
  # PASS_WITH_UNVERIFIED_A* 记 UNVERIFIED——机制证据（A2/B/C）全过但「用户可见
  # 提示」未验证（本固件提示窗 ≈1.85s < dump 周期 3.5-4s，结构性捕获受限），
  # 不得记 PASS 混过去。
  case $rc in
    0)
      if [[ "$verdict_line" == "PASS" ]]; then
        finish_stage PASS "" "降级验证 PASS（A/A2/B/C 全过；D 加分项见日志）。证据: ${fb_evid:-见日志}"
      else
        finish_stage UNVERIFIED "FB_INCONSISTENT" \
"verify_fallback rc=0 但未输出 VERDICT=PASS（verdict='$verdict_line'）——结果不一致，按 UNVERIFIED 诚实处理。证据: ${fb_evid:-见日志}"
      fi ;;
    2)
      case "$verdict_line" in
        PASS_WITH_UNVERIFIED_A)
          finish_stage UNVERIFIED "FB_A_CAPTURE_LIMITED" \
"降级机制证据全过（A2 metrics 级联 + B 无终态错误页 + C 播放连续性），但 A（用户可见降级提示）未捕获——本固件提示胶囊 ≈1.85s < uiautomator dump 周期 3.5-4s，结构性捕获受限。机制触发≠用户看到提示，不能记纯 PASS。逐项与证据: $STAGE_LOG / ${fb_evid:-见日志}" ;;
        PASS_WITH_UNVERIFIED_A2)
          finish_stage UNVERIFIED "FB_A2_EVIDENCE_GAP" \
"提示文案已捕获（A）但 metrics 级联证据缺失/矛盾（A2）——UI 直接证据在、机制证据缺，按未完全验证处理。详见 $STAGE_LOG / ${fb_evid:-见日志}" ;;
        UNVERIFIED*)
          finish_stage UNVERIFIED "FB_UNPROVEN" \
"verify_fallback 未得到结论（verdict='$verdict_line'：机制与提示均无证据，B/C 可能仍过）——不得当 PASS。详见 $STAGE_LOG / ${fb_evid:-见日志}" ;;
        *)
          finish_stage UNVERIFIED "FB_UNEXPECTED" \
"verify_fallback rc=2 且 verdict='$verdict_line'（非预期组合）——按 UNVERIFIED 诚实处理。详见 $STAGE_LOG" ;;
      esac ;;
    1)
      if [[ "$verdict_line" == "FAIL" ]]; then
        finish_stage FAIL "FALLBACK_ASSERT" \
"降级断言失败（B 终态错误页 / C 播放未恢复 / A2 无机制证据且 A 未捕获，逐项见 $STAGE_LOG）——这是要上报 App 的缺陷证据。证据: ${fb_evid:-见日志}"
      else
        finish_stage UNVERIFIED "FB_ENV_ERROR" \
"verify_fallback rc=1 但非断言 FAIL（可能环境/证据缺失，verdict='$verdict_line'）——按 UNVERIFIED 处理。详见 $STAGE_LOG"
      fi ;;
    *)
      finish_stage UNVERIFIED "FB_ERROR" \
"verify_fallback 异常退出（rc=$rc）——降级验证未得到结论。详见 $STAGE_LOG" ;;
  esac
}

# ---------------------------------------------------------------- 阶段 5：全功能巡检
stage5_sweep() {
  stage_begin 5 sweep
  if (( NO_SWEEP == 1 )); then
    finish_stage SKIPPED "SKIP_BY_USER" "--no-sweep 指定跳过全功能巡检。"
    return 0
  fi
  log "阶段 5：18 步全功能巡检（sweep.sh --deep；内部逐操作自持 tvlock，本阶段不加外层锁）"
  local round="$OUT_DIR/sweep-round" rc=0
  if [[ -e "$round" ]]; then
    round="$OUT_DIR/sweep-round-$(date +%Y%m%d-%H%M%S)"
    log "[stage5] 轮次目录已存在（续跑场景）——改用 $round（防混轮）"
  fi
  rc=0
  "$TVE/sweeps/sweep.sh" --deep --round-dir "$round" 2>&1 | tee -a "$STAGE_LOG" || rc=$?
  # fix-sweep-guard 衔接 (2026-12-15)：前台污染中止（sweep 退出码 6 / ROUND_STATUS）——
  # 轮次结论无效：不是 App FAIL，也不能当 PASS；诚实记 UNVERIFIED(INVALID_CONTAMINATED)。
  if (( rc == 6 )) || grep -q '^INVALID_CONTAMINATED' "$round/ROUND_STATUS" 2>/dev/null; then
    stage_evidence "$round/ROUND_STATUS"
    stage_evidence "$round/evidence/contamination-guard.txt"
    finish_stage UNVERIFIED "INVALID_CONTAMINATED" \
"巡检被前台污染守卫中止（sweep rc=$rc）：轮次期间外部 App 抢占电视前台。
本轮结论 = INVALID_CONTAMINATED——不是 App FAIL，也不能视为 PASS。
抢占现场证据: $round/evidence/contamination-guard.txt（部分步骤结果仅供参考: $round/summary.tsv）。
处置：确认电视空闲后重跑 tools/tv-e2e/acceptance.sh --from 5 --out $OUT_DIR"
    return 0
  fi
  local sum_line p_count f_count u_count
  sum_line="$(grep -m1 '^SUMMARY' "$STAGE_LOG" || true)"
  p_count="$(sed -n 's/.*PASS=\([0-9]*\).*/\1/p' <<<"$sum_line" | tail -1)"
  f_count="$(sed -n 's/.*FAIL=\([0-9]*\).*/\1/p' <<<"$sum_line" | tail -1)"
  u_count="$(sed -n 's/.*UNVERIFIED=\([0-9]*\).*/\1/p' <<<"$sum_line" | tail -1)"
  if [[ -e "$round/summary.json" ]]; then stage_evidence "$round/summary.json"; fi
  if [[ -e "$round/summary.tsv" ]]; then stage_evidence "$round/summary.tsv"; fi
  stage_evidence "$round"

  if [[ -z "$sum_line" ]] || { (( rc != 0 && rc != 1 )); }; then
    finish_stage UNVERIFIED "SWEEP_ERROR" \
"巡检未产出有效 SUMMARY（sweep rc=$rc）。详见 $STAGE_LOG 与轮次目录 $round。"
    return 0
  fi
  if (( ${f_count:-0} > 0 )); then
    finish_stage FAIL "SWEEP_STEPS" \
"巡检存在 FAIL 步骤（PASS=${p_count:-?} FAIL=${f_count:-?} UNVERIFIED=${u_count:-?}）。逐步明细: $round/summary.tsv"
  elif (( ${u_count:-0} > 0 )); then
    finish_stage UNVERIFIED "SWEEP_PARTIAL" \
"巡检无 FAIL 但存在 UNVERIFIED 步骤（PASS=${p_count:-?} UNVERIFIED=${u_count:-?}）——未验证项不得视为通过。明细: $round/summary.tsv"
  else
    finish_stage PASS "" "巡检全过（steps 级 PASS=${p_count:-?}，无 FAIL/UNVERIFIED）。明细: $round/summary.tsv"
  fi
}

# ---------------------------------------------------------------- 阶段 6：汇总
stage6_summarize() {
  stage_begin 6 summary
  # 合并由单次 python 完成：读阶段 0–5 fragment → 总判定 → 追加阶段 6 自身记录 →
  # 写 ACCEPTANCE_RESULT.json → 打印人类可读摘要 + 末行 ACCEPTANCE_OVERALL verdict=X exit=N。
  # 合并崩溃/异常由下方显式检查兜底（退出码 5，明确标注是脚本自身问题而非 App 结论）。
  local overall_out rc=0 ov
  overall_out="$(
    OUT_DIR="$OUT_DIR" TV_ADB_SERIAL="$TV_ADB_SERIAL" ACCEPT_DIRTY_KEYWORDS="$DIRTY_KEYWORDS" \
    python3 - "$PKG" <<'PY'
import json, os, sys
from datetime import datetime

pkg = sys.argv[1]
out = os.environ["OUT_DIR"]
stages = []
for n in range(6):  # 阶段 0–5 的 fragment（可能部分缺失=未执行/未选）
    p = os.path.join(out, "stages", "stage-%02d.json" % n)
    if os.path.exists(p):
        with open(p, encoding="utf-8") as f:
            stages.append(json.load(f))
stages.sort(key=lambda s: s["stage"])

# 总判定只由阶段 0–5 决定（阶段 6 是汇报器，不参与降级）
blocked = [s for s in stages if s["verdict"] == "BLOCKED"]
fails   = [s for s in stages if s["verdict"] == "FAIL"]
unvs    = [s for s in stages if s["verdict"] == "UNVERIFIED"]

EXIT_MAP = {"PASS": 0, "FAIL": 1, "UNVERIFIED": 2, "BLOCKED": 3}
if not stages:
    verdict, code, why = "UNVERIFIED", "NO_STAGES_RUN", "本次运行未执行任何验收阶段"
elif blocked:
    verdict, code, why = "BLOCKED", blocked[0]["code"], "设备/通道不可用（阶段 0）"
elif fails:
    verdict = "FAIL"
    code = fails[0]["code"]
    why = "阶段 %d (%s) 失败%s" % (fails[0]["stage"], fails[0]["name"],
                                  ("；另有 %d 个 FAIL 阶段" % (len(fails) - 1)) if len(fails) > 1 else "")
elif unvs:
    verdict = "UNVERIFIED"
    code = unvs[0]["code"]
    why = "存在 UNVERIFIED 阶段（%d 个），证据不足不得视为通过" % len(unvs)
else:
    verdict, code, why = "PASS", "", "全部已执行阶段 PASS"

res_path = os.path.join(out, "ACCEPTANCE_RESULT.json")
rec6 = {
    "stage": 6, "name": "summary", "verdict": "PASS", "code": "",
    "started_at": datetime.now().astimezone().isoformat(timespec="seconds"),
    "ended_at": datetime.now().astimezone().isoformat(timespec="seconds"),
    "duration_s": 0,
    "log": os.path.join(out, "logs", "stage-06-summary.log"),
    "evidence": [res_path],
    "notes": "ACCEPTANCE_RESULT.json 已生成；总判定仅由阶段 0–5 决定",
}
result = {
    "schema": "tv-acceptance-v1",
    "generated_at": datetime.now().astimezone().isoformat(timespec="seconds"),
    "serial": os.environ.get("TV_ADB_SERIAL", ""),
    "package": pkg,
    "dirty_keywords": os.environ.get("ACCEPT_DIRTY_KEYWORDS", ""),
    "overall": {"verdict": verdict, "code": code, "why": why,
                "exit_code": EXIT_MAP[verdict]},
    "stages": stages + [rec6],
}
with open(res_path, "w", encoding="utf-8") as f:
    json.dump(result, f, ensure_ascii=False, indent=2)
with open(os.path.join(out, "stages", "stage-06.json"), "w", encoding="utf-8") as f:
    json.dump(rec6, f, ensure_ascii=False, indent=2)

# 人类可读摘要
print("=" * 62)
print("ACCEPTANCE SUMMARY  serial=%s" % result["serial"])
print("out: %s" % out)
print("-" * 62)
for s in result["stages"]:
    line = "stage %d %-12s %s" % (s["stage"], s["name"], s["verdict"])
    if s["code"]:
        line += "  (%s)" % s["code"]
    print(line)
    first_note = (s["notes"].strip().splitlines() or [""])[0]
    if first_note:
        print("           %s" % first_note)
print("-" * 62)
print("总体判定: %s %s" % (verdict, ("(%s)" % code) if code else ""))
print("说明: %s" % why)
print("结果文件: %s" % res_path)
print("总退出码: %d" % EXIT_MAP[verdict])
print("=" * 62)
print("ACCEPTANCE_OVERALL verdict=%s exit=%d" % (verdict, EXIT_MAP[verdict]))
PY
  )" || rc=$?
  # 人类可读摘要：直接打印到 stdout（同时落阶段日志），不吞输出
  printf '%s\n' "$overall_out" | tee -a "$STAGE_LOG"

  if (( rc != 0 )); then
    echo "ERROR: 汇总合并失败（python rc=$rc）——验收脚本自身缺陷，退出码 5（非 App 结论）" >&2
    exit 5
  fi
  ov="$(tail -n1 <<<"$overall_out")"
  if [[ "$ov" != ACCEPTANCE_OVERALL* ]]; then
    echo "ERROR: 汇总合并失败（未见 ACCEPTANCE_OVERALL 行）——验收脚本自身缺陷，退出码 5" >&2
    printf '%s\n' "$overall_out" >&2
    exit 5
  fi
  FINAL_EXIT="$(sed -n 's/^ACCEPTANCE_OVERALL verdict=[A-Z]* exit=\([0-9]*\)$/\1/p' <<<"$ov")"
  [[ "$FINAL_EXIT" =~ ^[0-9]+$ ]] || { echo "ERROR: 总退出码解析失败（'$ov'）——脚本自身缺陷" >&2; exit 5; }
}

# ---------------------------------------------------------------- 主流程
log "acceptance.sh 启动：serial=$TV_ADB_SERIAL out=$OUT_DIR 关键字=***"

# 选择要执行的阶段（1–5；0 是门禁，6 是汇总，另行处理）
SELECTED=()
if [[ -n "$ONLY" ]]; then
  SELECTED=("$ONLY")
elif [[ -n "$FROM" ]]; then
  for (( s = FROM; s <= 5; s++ )); do SELECTED+=("$s"); done
else
  for (( s = 1; s <= 5; s++ )); do SELECTED+=("$s"); done
fi

# 门禁判定：涉及任何设备阶段（0–5）就跑阶段 0 通道；纯汇总（--only 6 / --from 6）是本地操作，免门禁
GATE_NEEDED=0
if [[ "$ONLY" == "0" ]]; then GATE_NEEDED=1
elif [[ -n "$ONLY" && "$ONLY" != "6" ]]; then GATE_NEEDED=1
elif [[ -z "$ONLY" && -z "$FROM" ]]; then GATE_NEEDED=1
elif [[ -n "$FROM" && "$FROM" != "6" ]]; then GATE_NEEDED=1
fi

ABORTED=0
BLOCKED=0

if (( GATE_NEEDED == 1 )); then
  rc=0
  stage0_channel || rc=$?
  if (( rc != 0 )); then
    BLOCKED=1
    ABORTED=1
    for (( s = 1; s <= 5; s++ )); do
      in_sel=0
      for x in "${SELECTED[@]:-}"; do
        if [[ -n "$x" && "$x" == "$s" ]]; then in_sel=1; fi
      done
      if (( in_sel == 1 )); then
        mark_skipped "$s" "$(stage_slug "$s")" "BLOCKED_DEVICE" "阶段 0 通道失败——未接触设备，本阶段未执行。"
      fi
    done
  fi
fi

if (( ABORTED == 0 )); then
  for s in "${SELECTED[@]:-}"; do
    [[ -n "$s" ]] || continue
    case "$s" in
      1) stage1_build ;;
      2) stage2_login ;;
      3) stage3_repro ;;
      4) stage4_fallback ;;
      5) stage5_sweep ;;
    esac
    if (( ABORT_CHAIN == 1 )); then
      # DIRTY_BUILD 中止：剩余已选阶段记 SKIPPED，绝不在插桩构建上继续出结论
      for (( r = s + 1; r <= 5; r++ )); do
        in_sel=0
        for x in "${SELECTED[@]:-}"; do
          if [[ -n "$x" && "$x" == "$r" ]]; then in_sel=1; fi
        done
        if (( in_sel == 1 )); then
          mark_skipped "$r" "$(stage_slug "$r")" "ABORTED_DIRTY_BUILD" \
"阶段 1 判定 DIRTY_BUILD——中止全链，本阶段未执行（插桩构建上不出任何结论）。"
        fi
      done
      break
    fi
  done
else
  # BLOCKED_DEVICE：SELECTED 内阶段已记 SKIPPED；未入选阶段留空（续跑时自然补齐）。
  :
fi

# 阶段 6 汇总：全链默认跑、--from 任意值跑（含 --from 6 仅汇总）、--only 6 跑；
# --only N(N≠6) 单阶段不产结果文件；但前序中止/阻断时强制落结构化结果。
RUN_SUMMARY=0
if [[ -n "$ONLY" ]]; then
  if [[ "$ONLY" == "6" ]]; then RUN_SUMMARY=1; fi
elif [[ -n "$FROM" ]]; then
  RUN_SUMMARY=1
else
  RUN_SUMMARY=1
fi
if (( RUN_SUMMARY == 0 )) && (( ABORTED == 1 || BLOCKED == 1 )); then
  RUN_SUMMARY=1
fi
if (( RUN_SUMMARY == 1 )); then
  stage6_summarize
else
  log "未选择阶段 6——跳过汇总文件生成（判定结论仍打印于上；需结果文件请加 --from 6 或全链运行）"
  # 未生成结果文件时，退出码按本次运行各阶段最差判定映射（诚实：不静默成功）
  if [[ "$RUN_VERDICTS" == *BLOCKED* ]]; then FINAL_EXIT=3
  elif [[ "$RUN_VERDICTS" == *FAIL* ]]; then FINAL_EXIT=1
  elif [[ "$RUN_VERDICTS" == *UNVERIFIED* ]]; then FINAL_EXIT=2
  fi
fi

exit "$FINAL_EXIT"
