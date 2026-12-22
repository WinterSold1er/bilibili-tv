#!/usr/bin/env bash
# sweep.sh — bilibili-tv TCL 真机端到端巡检驱动（tools/tv-e2e/sweeps/）
#
# 用法:
#   tools/tv-e2e/sweeps/sweep.sh                 # 新一轮全量巡检（round-N 自增）
#   tools/tv-e2e/sweeps/sweep.sh --deep          # 附加 uiautomator 文本断言
#   tools/tv-e2e/sweeps/sweep.sh --only 12       # 只跑指定步骤（NN / NN-slug / slug）
#   tools/tv-e2e/sweeps/sweep.sh --list          # 打印步骤计划（不碰设备）
#   tools/tv-e2e/sweeps/sweep.sh --dry-run       # 打印执行计划（不碰设备、不建目录）
#   tools/tv-e2e/sweeps/sweep.sh --summarize DIR # 由既有 round 目录重建 summary
#   tools/tv-e2e/sweeps/sweep.sh --round-dir DIR # 指定轮次目录（已存在则报错，防混轮）
#
# 硬性约定:
#   - 所有设备操作经 tools/tv-e2e/tvlock.sh 串行化（其他成员共用同一台电视）。
#   - 只操作 TV_ADB_SERIAL（默认 127.0.0.1:15555），绝不触碰 emulator-5554/5556。
#   - 判定诚实: 断言未跑/跑不了 → UNVERIFIED；绝不把未验证写成 PASS。
#   - 幂等: 每轮 cold launch 起步；步骤间 ensure_home；09 分区管理只读（不 OK）。
#   - 前台污染守卫 (fix-sweep-guard/guard2, 2026-12-15): 每步开始前与每步结束后
#     （00 除外）校验前台属于本 App；被外部 App 抢占 → 立刻中止本轮，轮次标
#     INVALID_CONTAMINATED（退出码 6，非 App FAIL），不反抢、不反复重试、不再
#     发送任何按键。步后复检防「步中抢占」被记成该步断言的 App FAIL
#     （acceptance-20261215-152354 步 02 实测教训）。
#   - 退出弹窗守卫 (fix-sweep-dialog-guard, 2026-12-15 r2): ensure_home 非冷启动
#     分支发现残留 ExitConfirmDialog（独立窗口，Activity 检查看不见，独占 dump、
#     吞按键）→ tap「取消」关闭；双 resource-id exit_cancel+exit_confirm 判据，
#     绝不 tap「确定」。
#   - 覆盖页守卫 (fix-sweep-step10-overlay-clean, 2026-12-20): 官方直播链路
#     home→我的覆盖页(MainActivity)→LiveSquareActivity，单 BACK 只回覆盖页而非
#     首页；ensure_home / enter_live_square_official / step10 收尾识别
#     mine_scroll/live_square_entry 并受检 BACK 关闭（仅在覆盖页在场时发 BACK，
#     防干净首页 BACK 误触退出弹窗），step10 收尾断言 dump 无覆盖页/退出弹窗。
#   - 绝不点「退出登录」（首页用户卡 btn_logout）与退出弹窗「确定」。
#   - 构建洁净性硬前提: 00 步拉取 APK 扫描验证插桩关键字（SWEEP_DIRTY_KEYWORDS），
#     命中 → FAIL(DIRTY_BUILD) 中止本轮——绝不在插桩构建上出巡检结论。
#   - 通道形态（tcl_m7642 实测，见 tv-e2e/README）: logcat 被固件阻断（阳性对照
#     探测后才可用）；崩溃取证=dropbox（tvcrash.sh）；解码诊断=media.metrics
#     （tvmetrics.sh）；播放中 screencap 全黑（HWC 保护面）→ 播放态断言一律走
#     View 层 dump（tvdump.sh）/metrics，不依赖截图。工具优先复用，不另起一套。
#
# 输出（round 目录内）:
#   NN-<slug>.png        每步截图（tvscreen.sh，已剥离固件 banner；播放步骤仅留档）
#   steps-meta.tsv       每步元数据行
#   asserts/NN-*.tsv     每步断言明细（assert_id \t verdict \t detail）
#   logs/NN-*.log        每步设备操作转录
#   deep/NN*.xml         uiautomator dump（dump 通道）
#   evidence/            健康检查/APK 留档/安装时间/logcat 探测/dropbox 基线/
#                        metrics 基线与每步快照/崩溃检查全文
#   results.jsonl        每步一条 JSON（流式追加）
#   summary.tsv          汇总（step/slug/name/page/expect/verdict/.../notes）
#   summary.json         机器可读全量汇总
#   ROUND_STATUS         仅污染中止时存在：INVALID_CONTAMINATED + 中止位置
#                        （aborted_before_step=步前校 / contaminated_during_step=步后复检）
#   evidence/contamination-guard.txt  仅污染中止时存在：抢占现场 dumpsys 证据
#
# 退出码: 0=正常汇总; 1=轮次 FAIL(00-setup 致命失败); 2=--summarize 目录不存在;
#         3=参数错误/--round-dir 已存在; 6=INVALID_CONTAMINATED(前台污染守卫中止,
#         轮次结论无效——非 App FAIL，stdout 无 SUMMARY 行，只有 ROUND_STATUS 行)。
#
# 环境变量（均有默认值）:
#   TV_ADB_SERIAL=127.0.0.1:15555  SWEEP_ROUNDS_ROOT=/tmp/e2e-sweep
#   TV_LOCK_TIMEOUT=180  SWEEP_HOME_WAIT=6  SWEEP_SEARCH_WAIT=6  SWEEP_PLAYER_WAIT=25
#   SWEEP_LIVE_READY_WAIT=30  SWEEP_DIFF_PAGE=2.0  SWEEP_REGION_STD_MIN=1.5
#   SWEEP_DIRTY_KEYWORDS='INSTRUMENT|instrLog|instrument4003'

set -uo pipefail

SELF_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TVE="$(cd "$SELF_DIR/.." && pwd)"            # tools/tv-e2e
PKG="com.wintersold1er.bilitv"
SERIAL="${TV_ADB_SERIAL:-127.0.0.1:15555}"
export TV_ADB_SERIAL="$SERIAL"
export TV_LOCK_TIMEOUT="${TV_LOCK_TIMEOUT:-180}"
ROUNDS_ROOT="${SWEEP_ROUNDS_ROOT:-/tmp/e2e-sweep}"

HOME_WAIT="${SWEEP_HOME_WAIT:-6}"
SEARCH_WAIT="${SWEEP_SEARCH_WAIT:-6}"
PLAYER_WAIT="${SWEEP_PLAYER_WAIT:-25}"
LIVE_READY_WAIT="${SWEEP_LIVE_READY_WAIT:-30}"
DIFF_PAGE="${SWEEP_DIFF_PAGE:-2.0}"
REGION_STD_MIN="${SWEEP_REGION_STD_MIN:-1.5}"
# 构建洁净性关键字（验证插桩标记）：00 步拉取 APK 解压扫描 dex/arsc/so；
# 命中 → FAIL(DIRTY_BUILD) 中止本轮。插桩标记变更时同步此清单。
SWEEP_DIRTY_KEYWORDS="${SWEEP_DIRTY_KEYWORDS:-INSTRUMENT|instrLog|instrument4003}"

DEEP=0; ONLY=""; ROUND_DIR=""; LIST=0; DRYRUN=0; SUMMARIZE=""

# ---------------------------------------------------------------- 步骤计划
# id|名称|页面|期望前台 Activity（|软着陆=允许降级为 UNVERIFIED 的 Activity）|导航路径|高风险
STEPS=(
"00|轮次准备：冷启动+体检+崩溃基线|设备/App 状态|-|tvlaunch --cold + tvhealth + crash 基线|"
"01|首页默认页（推荐）|首页 tab=推荐|MainActivity|冷启动默认页，等待数据（≥2s 风控闸门+网络）|"
"02|首页 tab 遍历（推荐→影视→动画）|首页 tab 行|MainActivity|UP(内容→tab 行)+RIGHT×2（焦点选中即切页；图片 tab 不可聚焦自动跳过）|"
"03|气泡行「历史/收藏」入口|HistoryActivity|HistoryActivity|dump 锚点「历史/收藏」tap（存在才 tap；缺失→UNVERIFIED，入口不存在≠入口坏）|"
"04|气泡行「账号」入口→我的覆盖页|MainActivity(覆盖页)|MainActivity|dump 锚点「个人中心」(顶栏) tap 进入；锚点缺失→UNVERIFIED；顶部断言直播广场（VIP 卡区）→下滚断言会员影视榜（官方 VIP 中心底部）；⚠️覆盖页只读，禁盲发 OK/CENTER|high"
"05|历史页|HistoryActivity|HistoryActivity|dump 锚点导航：首页「在追」tab→「我的常看」入口卡→HistoryActivity（子页 exported=false，am start 必拒）|"
"06|收藏页(收藏模式)|历史收藏页(histfav)|HistoryActivity|05 路径进 histfav 页→pre 校验初始选中态→DPAD_DOWN 落焦「我的收藏」（未落焦回退 tap 聚焦）→DPAD_CENTER 触发 rail 切换→断言 rail selected 反转+收藏夹结构标记+历史时间戳不残留+计数文本在屏内（fix-sweep-step06-dpad：tap rail 只移焦点不触发 click；FavActivity 无调用点=代码事实，UI 永不可达）|"
"07|搜索页初始态|SearchActivity|SearchActivity|顶栏「搜索」锚点 tap（缺失回退 SEARCH 键 84）；含软键盘区域像素启发式断言|"
"08|搜索页关键词搜索|SearchActivity|SearchActivity|顶栏「搜索」锚点 tap（回退 SEARCH 键）+ input text 'mv' + ENTER（硬件键盘字符路径）|"
"09|分区管理页|RegionManageActivity|RegionManageActivity|tab 行移焦右滚到端→「分区管理」锚点 CENTER；官方列表锚点断言（region_manage_root/region_list_container/rv_region_manage + ≥1 tv_region_name 行 + 无 tv_page_title 页标题）；⚠️只读禁 OK（启停 tab 会破坏幂等）|high"
"10|直播广场页|LiveSquareActivity|LiveSquareActivity|官方路径：首页顶栏「个人中心」气泡(bubble_server)→我的覆盖页 VIP 卡「直播广场」live_square_entry（rid 优先、顶栏/页内文案兜底）→LiveSquareActivity；dump 页面专属锚点断言（live_square_title 标题/live_group_rv 分组含「全部推荐」/live_square_body 内 card_root 直播卡）：结构锚点缺失=FAIL，dump 不可用/解析失败/0 卡=UNVERIFIED；收尾退出 LiveSquare 并受检关闭我的覆盖页回干净首页（断言 dump 无 mine_scroll/live_square_entry）|"
"11|直播广场→直播间进入|PlayerActivity(直播分支)|PlayerActivity|官方路径同 10（个人中心气泡→live_square_entry）→到达双确认（fg=LiveSquareActivity 或页面专属锚点 live_square_title/live_square_body，未确认不选卡防误开 VOD）→dump 定位 live_square_body 内首个 card_root 直播卡 tap（未达重选重试一次；不可用回退盲键 DOWN×3+CENTER）；播放证据=metrics 新增解码记录 + view-hierarchy 直播播放态（有界重试等待起播；仍 loading/缓冲→UNVERIFIED，不判假 FAIL）与官方直播底栏断言（PASS 要求 bottom_bar 及 btn_menu_live_square/btn_menu_danmaku/btn_menu_quality/btn_menu_watch_phone 可见、btn_menu_settings/btn_icon_settings 不可见）；未达 PlayerActivity 判 UNVERIFIED|high"
"12|VOD 播放（首页首卡）|PlayerActivity|PlayerActivity|冷启动首页→CENTER（初始焦点=内容区首卡）→playVideo；播放证据=media.metrics 新增记录（播放中截图恒黑不作断言）；首页空态/风控致首卡缺失时如实 FAIL|high"
"13|播放器控制条唤出|PlayerActivity|PlayerActivity|进播放器→DOWN 唤出底栏；优先 view-hierarchy 断言 bottom_bar + btn_menu_quality/btn_menu_speed/btn_menu_settings 可见；回退 dump 文案含 清晰度/倍速/设置（dump 0 可见文本→UNVERIFIED，仅 dump 有可见文本而菜单缺席才 FAIL，fix-sweep-player-dump-blind）|high"
"14|播放器设置面板|PlayerActivity|PlayerActivity|优先 view-hierarchy 解析 row2 可见项→RIGHT×N→CENTER 设置→panel-settings 校验；回退 dump 引导 tap「设置」项→断言官方 5 行（播放方式/弹幕设置/线路/全屏长按【OK】效果/更多，且不含自动播放）；通道不可用判 UNVERIFIED|high"
"15|关于页|AboutActivity|AboutActivity|官方 VIP 中心页无「常用功能」区块与「关于我们」入口——AboutActivity 无官方 UI 导航路径；显式 UNVERIFIED（不伪造导航/断言；旧「检查更新」按钮已剥离）|"
"16|用户协议页|LegalTextActivity|LegalTextActivity|官方 VIP 中心页无「常用功能」区块与「用户协议」入口——LegalTextActivity 无官方 UI 导航路径；显式 UNVERIFIED（不伪造导航/断言）|"
"17|首页 BACK 退出确认弹窗|MainActivity(弹窗)|MainActivity|冷启动首页→BACK→ExitConfirmDialog；⚠️禁 OK（确定=退出 App）；BACK 取消关闭|"
)

step_field() { # $1=id-prefix $2=field-index
  local s
  for s in "${STEPS[@]}"; do
    if [[ "${s%%|*}" == "$1" ]]; then
      echo "$s" | cut -d'|' -f$(( $2 + 1 ))
      return 0
    fi
  done
  return 1
}
step_ids() { local s; for s in "${STEPS[@]}"; do echo "${s%%|*}"; done; }
step_matches() { # $1=selector $2=step-id
  local slug="${2#*-}"
  [[ "$1" == "$2" || "$2" == "$1-"* || "$slug" == "$1" ]]
}

usage() { sed -n '2,40p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; }

select_run_ids() { # --only 校验（在建 round 目录前调用，防误参留下空轮次目录）
  local s id
  RUN_IDS=()
  for s in "${STEPS[@]}"; do
    id="${s%%|*}"
    if [[ -z "$ONLY" ]] || step_matches "$ONLY" "$id"; then
      RUN_IDS+=("$id")
    fi
  done
  if (( ${#RUN_IDS[@]} == 0 )); then
    echo "ERROR: --only '$ONLY' 未匹配任何步骤。可用: $(step_ids | tr '\n' ' ')" >&2
    exit 3
  fi
}

# ---------------------------------------------------------------- 参数解析
while (( $# )); do
  case "$1" in
    --deep) DEEP=1 ;;
    --only) ONLY="${2:?--only 需要参数}"; shift
            # 纯数字选择子补零归一（1 → 01），与步骤 id 对齐
            if [[ "$ONLY" =~ ^[0-9]+$ ]]; then ONLY="$(printf '%02d' "$ONLY")"; fi ;;
    --list) LIST=1 ;;
    --dry-run) DRYRUN=1 ;;
    --summarize) SUMMARIZE="${2:?--summarize 需要目录}"; shift ;;
    --round-dir) ROUND_DIR="${2:?--round-dir 需要目录}"; shift ;;
    -h|--help) usage; exit 0 ;;
    *) echo "ERROR: 未知参数 '$1'（--help 看用法）" >&2; exit 3 ;;
  esac
  shift
done

log() { printf '[sweep %s] %s\n' "$(date +%H:%M:%S)" "$*"; }

# ---------------------------------------------------------------- --list / --dry-run
if (( LIST )); then
  echo "步骤计划（共 ${#STEPS[@]} 步；DEEP 默认关）:"
  printf '%-4s %-6s %-46s %-28s %s\n' "ID" "风险" "名称" "期望 Activity" "导航"
  for s in "${STEPS[@]}"; do
    IFS='|' read -r id name page expect nav risk <<< "$s"
    printf '%-4s %-6s %-46s %-28s %s\n' "$id" "${risk:--}" "$name" "$expect" "$nav"
  done
  exit 0
fi

if (( DRYRUN )); then
  echo "DRY-RUN：仅校验计划，不碰设备、不建目录。"
  echo "设备 serial=$SERIAL  轮次根=$ROUNDS_ROOT  deep=$DEEP  only='${ONLY:-<全部>}'"
  n=0
  for s in "${STEPS[@]}"; do
    IFS='|' read -r id name page expect nav risk <<< "$s"
    if [[ -z "$ONLY" ]] || step_matches "$ONLY" "$id"; then
      echo "  [$id] $name → expect=$expect nav=$nav"
      (( n++ ))
    fi
  done
  echo "DRY-RUN：计划步骤数=$n。pngstat 自测: python3 $SELF_DIR/pngstat.py --selftest"
  exit 0
fi

# ---------------------------------------------------------------- --summarize（独立重建汇总）
if [[ -n "$SUMMARIZE" ]]; then
  build_summary() { python3 "$SELF_DIR/build_summary.py" "$1"; }
  [[ -d "$SUMMARIZE" ]] || { echo "ERROR: 目录不存在: $SUMMARIZE" >&2; exit 2; }
  build_summary "$SUMMARIZE" && exit 0
  exit $?
fi

# ---------------------------------------------------------------- 轮次目录
# 先校验 --only（未匹配直接退出，不建目录），再建轮次目录
select_run_ids
mkdir -p "$ROUNDS_ROOT"
if [[ -z "$ROUND_DIR" ]]; then
  N=1
  while [[ -d "$ROUNDS_ROOT/round-$N" ]]; do (( N++ )); done
  ROUND_DIR="$ROUNDS_ROOT/round-$N"
else
  [[ ! -e "$ROUND_DIR" ]] || { echo "ERROR: --round-dir 已存在（防混轮）: $ROUND_DIR" >&2; exit 3; }
fi
mkdir -p "$ROUND_DIR"/{asserts,logs,deep,evidence}
ROUND_NAME="$(basename "$ROUND_DIR")"
META_TSV="$ROUND_DIR/steps-meta.tsv"
JSONL="$ROUND_DIR/results.jsonl"
: > "$META_TSV"; : > "$JSONL"
log "轮次目录: $ROUND_DIR"

# ---------------------------------------------------------------- 设备操作原语（全部经 tvlock）
locked() { # $1=snippet（在 tvlock 内以 bash -c 执行；$TVE/$SERIAL 已 export 展开）
  "$TVE/tvlock.sh" bash -c "$1"
}
key()   { locked "$TVE/tvkey.sh $1"; }
tap()   { locked "$TVE/tvtap.sh $1 $2"; }
shot()  { locked "$TVE/tvscreen.sh $1" >> "$STEP_LOG" 2>&1; }
am_start() { # $1=Activity $2=extras(可空)
  locked "adb -s '$SERIAL' shell am start -W -n '$PKG/$1' ${2:-}" >> "$STEP_LOG" 2>&1
}
# ---- fix-sweep-nav (2026-12-13)：UI 入口导航辅助 ----
# 背景（真机实测，见 /tmp/acceptance-20261213-203944/sweep-round/logs/）：
# ① HistoryActivity/FavActivity/SearchActivity/RegionManageActivity/
#   LiveSquareActivity/AboutActivity/LegalTextActivity 在 Manifest 全部
#   exported=false，adb shell（uid=2000）am start 必抛 Permission Denial
#   ——无 root 下直达子页不可达，旧 am_start 路径产生的是必然假 FAIL；
# ② 气泡行由服务端数据驱动（实测 搜索/直播/个人中心/购买超大），静态
#   「历史/收藏+账号」气泡仅存在于无服务端数据兜底分支——静态序假设失效。
# 故子页入口一律改「dump 锚点 tap」，不依赖 am start / 静态序号。
find_text_center() { # $1=needle $2=xml [$3=y1 上限过滤，顶栏锚点用] → stdout "x y"
  python3 - "$1" "$2" "${3:-}" <<'PY'
import re, sys
needle, path = sys.argv[1], sys.argv[2]
maxy = int(sys.argv[3]) if len(sys.argv) > 3 and sys.argv[3] else None
xml = open(path, encoding='utf-8').read()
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
    if maxy is not None and y1 > maxy:
        continue
    if x2 > x1 and y2 > y1:
        print(f"{(x1+x2)//2} {(y1+y2)//2}")
        sys.exit(0)
sys.exit(1)
PY
}
tap_text() { # $1=needle $2=xml [$3=maxy] → 0=tapped
  local xy
  xy="$(find_text_center "$1" "$2" "${3:-}")" || return 1
  [[ -n "$xy" ]] || return 1
  # shellcheck disable=SC2086
  tap $xy
}
find_id_center() { # $1=resource-id 末段（如 exit_cancel） $2=xml → stdout "x y"（首个 resource-id 形如 pkg:id/$1 的节点）
  python3 - "$1" "$2" <<'PY'
import re, sys
rid, path = sys.argv[1], sys.argv[2]
xml = open(path, encoding='utf-8').read()
# resource-id 形如 com.wintersold1er.bilitv:id/exit_cancel —— 末段以 /$rid 结尾
pat = re.compile(r'resource-id="[^"]*/' + re.escape(rid) + r'"')
for n in re.findall(r'<node[^>]*/?>', xml):
    if not pat.search(n):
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

# ---- fix-sweep-live-official (2026-12-20)：直播入口官方化 ----
# 官方路径（与 tools/emulator-e2e/run_round.py `_enter_live_square` 同口径）：
#   首页顶栏气泡「个人中心/账号」(bubble_server，服务端 topbar/combine 动态下发)
#   → 我的覆盖页（官方 VIP 中心 page_account.xml）
#   → VIP 卡「直播广场」live_square_entry → LiveSquareActivity → 直播卡片 → 直播间。
# P0 已移除本地硬编码顶栏「直播」气泡；旧 tap「直播」文案（y≤110）在服务端气泡
# 变化时会误点/缺失。本组辅助函数一律 rid 优先、文案兜底，且失败如实返回原因。
find_rid_label_center() { # $1=resource-id 末段 $2=xml [$3=文案过滤(可空, text/content-desc 包含)] [$4=y1 上限(可空)] → stdout "x y"
  python3 - "$1" "$2" "${3:-}" "${4:-}" <<'PY'
import re, sys
import xml.etree.ElementTree as ET
rid, path, want, maxy = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4]
try:
    root = ET.parse(path).getroot()
except Exception:
    sys.exit(1)
for n in root.iter('node'):
    r = n.get('resource-id') or ''
    if not (r == rid or r.endswith('/' + rid)):
        continue
    if want:
        label = (n.get('text') or '') + '\n' + (n.get('content-desc') or '')
        if want not in label:
            continue
    m = re.match(r'\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]', n.get('bounds') or '')
    if not m:
        continue
    x1, y1, x2, y2 = (int(g) for g in m.groups())
    if maxy and y1 > int(maxy):
        continue
    if x2 > x1 and y2 > y1:
        print(f"{(x1 + x2) // 2} {(y1 + y2) // 2}")
        sys.exit(0)
sys.exit(1)
PY
}

_live_square_state() { # $1=xml → stdout "ok|title|group_rv|body|groups|has_all|cards"；rc 0=解析成功
  local xml_path="$1"
  [[ -n "$xml_path" && -f "$xml_path" ]] || { printf 'unavailable\n'; return 1; }
  python3 - "$xml_path" <<'PY'
import re, sys
import xml.etree.ElementTree as ET

path = sys.argv[1]
try:
    root = ET.parse(path).getroot()
except Exception:
    print("parse_err")
    sys.exit(1)
tails = set()
groups = []
body = None
for n in root.iter('node'):
    rid = (n.get('resource-id') or '').rsplit('/', 1)[-1]
    if rid:
        tails.add(rid)
    if rid == 'tv_group_name':
        lbl = (n.get('text') or n.get('content-desc') or '').strip()
        if lbl and lbl not in groups:
            groups.append(lbl)
    if rid == 'live_square_body' and body is None:
        body = n
cards = 0
if body is not None:
    for n in body.iter('node'):
        if n.get('clickable') != 'true':
            continue
        if not (n.get('resource-id') or '').endswith('/card_root'):
            continue
        m = re.match(r'\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]', n.get('bounds') or '')
        if not m:
            continue
        x1, y1, x2, y2 = (int(g) for g in m.groups())
        if x2 > x1 and y2 > y1:
            cards += 1
print("ok|%d|%d|%d|%d|%d|%d" % (
    int('live_square_title' in tails),
    int('live_group_rv' in tails),
    int(body is not None),
    len(groups),
    int('全部推荐' in groups),
    cards))
PY
}

_live_square_first_card_center() { # $1=xml → stdout "x y"（live_square_body 子树内首个 clickable card_root 中心）
  python3 - "$1" <<'PY'
import re, sys
import xml.etree.ElementTree as ET

try:
    root = ET.parse(sys.argv[1]).getroot()
except Exception:
    sys.exit(1)
body = None
for n in root.iter('node'):
    if (n.get('resource-id') or '').endswith('/live_square_body'):
        body = n
        break
if body is None:
    sys.exit(1)
for n in body.iter('node'):
    if n.get('clickable') != 'true':
        continue
    if not (n.get('resource-id') or '').endswith('/card_root'):
        continue
    m = re.match(r'\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]', n.get('bounds') or '')
    if not m:
        continue
    x1, y1, x2, y2 = (int(g) for g in m.groups())
    if x2 > x1 and y2 > y1:
        print(f"{(x1 + x2) // 2} {(y1 + y2) // 2}")
        sys.exit(0)
sys.exit(1)
PY
}

_tvhier_live_state() { # $1=viewtree → stdout "ok|info|title|loading|center|paused|bottom_bar|menu_settings|icon_settings|menu_live_square|menu_danmaku|menu_quality|menu_watch_phone|state_err"
  local tree="$1"
  [[ -n "$tree" && -f "$tree" ]] || { printf 'unavailable\n'; return 1; }
  python3 - "$tree" "$TVE" <<'PY'
import sys
tree_path, tve = sys.argv[1], sys.argv[2]
sys.path.insert(0, tve)
try:
    import tvhier
    nodes = tvhier.parse_player_tree(tree_path)
except Exception:
    print("parse_error")
    sys.exit(1)
if not nodes:
    print("no_player_tree")
    sys.exit(1)
by_id = {}
for n in nodes:
    rid = n.get('id') or ''
    if rid and rid not in by_id:
        by_id[rid] = n
def vis(rid):
    n = by_id.get(rid)
    return int(bool(n and n['eff_vis'] and tvhier.nonzero(n)))
state_err = int(bool(vis('tv_player_state') or vis('btn_player_retry') or vis('btn_vip_login')))
print("ok|%d|%d|%d|%d|%d|%d|%d|%d|%d|%d|%d|%d|%d" % (
    vis('live_info_block'), vis('tvLiveTitle'), vis('loading_scrim'),
    vis('center_state'), vis('iv_pause_center'), vis('bottom_bar'),
    vis('btn_menu_settings'), vis('btn_icon_settings'),
    vis('btn_menu_live_square'), vis('btn_menu_danmaku'),
    vis('btn_menu_quality'), vis('btn_menu_watch_phone'), state_err))
PY
}

wait_player_activity() { # $1=超时秒(默认 8) → 0=PlayerActivity 已在前台
  local deadline=$(( $(date +%s) + ${1:-8} )) cur=""
  while :; do
    cur="$(fg_activity)"
    if [[ "$cur" == "$PKG/.PlayerActivity"* ]]; then
      return 0
    fi
    (( $(date +%s) >= deadline )) && return 1
    sleep 1
  done
}

NAV_REASON=""
enter_live_square_official() { # $1=步骤标签(10|11) → 0=已沿官方路径 tap live_square_entry（进入直播广场）；1=失败（原因写入 NAV_REASON）
  local tag="$1" xy="" mine_visible=0
  local xml_home="$ROUND_DIR/deep/${tag}-home.xml"
  local xml_mine="$ROUND_DIR/deep/${tag}-mine.xml"
  NAV_REASON=""
  if ! dump_channel "$xml_home"; then
    NAV_REASON="home dump 通道不可用（dump: ${xml_home:-none}）"
    return 1
  fi
  # 退出弹窗污染判据（与 emulator-e2e _enter_live_square 同口径）：弹窗独占 dump
  if grep -q 'id/exit_cancel' "$xml_home" 2>/dev/null && grep -q 'id/exit_confirm' "$xml_home" 2>/dev/null; then
    NAV_REASON="home dump 为退出弹窗（exit_cancel/exit_confirm 在场）——判弹窗污染，非顶栏「个人中心」气泡缺失"
    return 1
  fi
  # 覆盖页守卫（fix-sweep-step10-overlay-clean）：官方链路 home→我的覆盖页
  # (MainActivity)→LiveSquareActivity，单 BACK 只回覆盖页；若入口 dump 实为
  # 我的覆盖页（mine_scroll/live_square_entry 在场），先受检 BACK 关闭并重取
  # 干净首页 dump，再走顶栏气泡官方路径——不依赖覆盖页残留时顶栏气泡仍可见的
  # 偶然重入（也不让 tag-home.xml / 后续证据文件命名失真）。
  local ov_rc=0
  close_mine_overlay_if_open "$tag-home" "$xml_home" || ov_rc=$?
  if (( ov_rc == 1 )); then
    NAV_REASON="我的覆盖页清理后 dump 通道不可用（dump: ${xml_home:-none}）"
    return 1
  elif (( ov_rc == 2 )); then
    NAV_REASON="我的覆盖页残留无法关闭（BACK×2 后 mine_scroll/live_square_entry 仍在；dump: ${xml_home:-none}）"
    return 1
  fi
  if grep -q 'id/exit_cancel' "$xml_home" 2>/dev/null && grep -q 'id/exit_confirm' "$xml_home" 2>/dev/null; then
    NAV_REASON="home 清理后 dump 为退出弹窗（exit_cancel/exit_confirm 在场）——非干净首页（dump: $xml_home）"
    return 1
  fi
  local cur_home
  cur_home="$(fg_activity)"
  if [[ "$cur_home" != "$PKG/.MainActivity"* ]]; then
    NAV_REASON="首页确认失败：fg=${cur_home:-<未知>}（期望 MainActivity；dump: ${xml_home:-none}）"
    return 1
  fi
  # 顶栏气泡：bubble_server rid + 文案优先（服务端 topbar/combine 动态下发，
  # 无本地硬编码「直播」气泡）；rid 缺失时才按顶栏文案兜底（y1<=110 防误点内容卡）。
  xy="$(find_rid_label_center bubble_server "$xml_home" "个人中心" 110 || true)"
  if [[ -z "$xy" ]]; then
    xy="$(find_rid_label_center bubble_server "$xml_home" "账号" 110 || true)"
  fi
  if [[ -z "$xy" ]]; then
    xy="$(find_text_center "个人中心" "$xml_home" 110 || true)"
  fi
  if [[ -z "$xy" ]]; then
    xy="$(find_text_center "账号" "$xml_home" 110 || true)"
  fi
  if [[ -z "$xy" ]]; then
    NAV_REASON="home dump 无顶栏「个人中心」气泡锚点（bubble_server/「个人中心」，dump: ${xml_home:-none}）"
    return 1
  fi
  log "导航: 顶栏气泡「个人中心」tap（$xy）"
  # shellcheck disable=SC2086
  tap $xy
  sleep 4
  if ! dump_channel "$xml_mine"; then
    NAV_REASON="我的覆盖页 dump 通道不可用（dump: ${xml_mine:-none}）"
    return 1
  fi
  if _mine_overlay_in_xml "$xml_mine"; then mine_visible=1; fi
  if (( ! mine_visible )); then
    NAV_REASON="tap 顶栏「个人中心」后未进入我的覆盖页（dump 无 mine_scroll/live_square_entry；dump: ${xml_mine:-none}）"
    return 1
  fi
  # 我的覆盖页（官方 VIP 中心 page_account.xml）入口：live_square_entry rid 优先，
  # 文案「直播广场」兜底（覆盖页文案；不再使用已移除的顶栏「直播」气泡）。
  xy="$(find_rid_label_center live_square_entry "$xml_mine" "直播广场" || true)"
  if [[ -z "$xy" ]]; then
    xy="$(find_text_center "直播广场" "$xml_mine" || true)"
  fi
  if [[ -z "$xy" ]]; then
    key BACK   # 清理：关闭残留覆盖页，避免污染下一步 home dump
    NAV_REASON="我的覆盖页 dump 无 VIP 卡「直播广场」live_square_entry 入口锚点（dump: ${xml_mine:-none}）"
    return 1
  fi
  log "导航: VIP 卡「直播广场」live_square_entry tap（$xy）"
  # shellcheck disable=SC2086
  tap $xy
  sleep 7   # 网络 + 开页落焦兜底 1.8s
  return 0
}
# fix-sweep-tvlock-noise (2026-12-15, r3): tvlock.sh 的持锁/释放两条通知走 stdout，
# 混进 adb_shell_out 的命令替换捕获——实证（/tmp/e2e-sweep-pre/round-1 summary.json）：
# ① step00 versionName 捕获值=锁通知本身（断言"非空即 PASS"空转，证据被污染）；
# ② metrics_snapshot_to/assert_playback_metrics 的 pidof 捕获变成多行
#   "[tvlock]\n<pid>\n[tvlock]"，整串塞进 tvmetrics.sh --pid → 播放步 11/12 的
#   解码证据基线必然坏；且 pidof 恒非空 → "App 进程不存在"分支永不触发。
# 滤 ^[tvlock] 行（设备输出不可能以该前缀开头）；|| true 防 grep 全滤后 rc=1。
adb_shell_out() { # $1=shell 命令串 → stdout（经锁；滤除 tvlock 持锁通知行）
  locked "adb -s '$SERIAL' shell \"$1\"" 2>/dev/null | grep -v '^\[tvlock\]' || true
}

fg_activity() {
  adb_shell_out "dumpsys activity activities | grep -m1 mResumedActivity" \
    | grep -oE '[A-Za-z0-9_.]+/[.A-Za-z0-9_]+' | head -n1 || true
}

# ---- fix-sweep-guard (2026-12-15)：前台污染守卫 ----
# 背景（上轮实测，/tmp/acceptance-20261213-203944/sweep-round）：巡检期间用户在
# 电视上并发使用 cn.miguvideo.migutv / app.orchard.tv，每步拍到别人界面被记成
# App FAIL（18 步 15 FAIL）——无效结论。规则：每步开始前（00 除外）校验前台属于
# 本 App；被外部 App 抢占 → 立刻中止本轮，轮次标 INVALID_CONTAMINATED（非 App
# FAIL）。守卫触发 = 有人正在用电视：不反抢、不反复重试、不留残留状态——记录
# 证据后直接收尾（连 HOME/冷启动都不发，把电视还给用户）。
# 防误伤：首采不符时 2s 后复采一次（排除转场瞬间焦点切换）；dumpsys 无信号
# （输出为空）不判污染，WARN 后放行为步骤自身断言裁决。
fg_focus_pkg() { # 前台包名；无信号 → 空串
  local line
  line="$(adb_shell_out "dumpsys window | grep -m1 mCurrentFocus" | tr -d '\r')"
  [[ -z "$line" ]] && line="$(adb_shell_out "dumpsys activity activities | grep -m1 mResumedActivity" | tr -d '\r')"
  [[ -z "$line" ]] && { printf ''; return 0; }
  grep -oE '[A-Za-z0-9_.]+/[.A-Za-z0-9_$]+' <<<"$line" | head -n1 | cut -d/ -f1 || true
}

guard_foreground() { # $1=step id [$2=阶段标签，默认"步前校"] → 0=放行（本 App 前台/瞬态/无信号）；1=确认污染（已留证，本轮须中止）
  local id="$1" phase="${2:-步前校}" pkg
  pkg="$(fg_focus_pkg)"
  if [[ "$pkg" == "$PKG" ]]; then
    return 0
  fi
  if [[ -z "$pkg" ]]; then
    log "WARN: [$id] 前台守卫无信号（dumpsys 空输出）——不判污染，由步骤自身断言裁决"
    return 0
  fi
  sleep 2   # 复采一次：排除转场瞬间焦点切换（防误伤中止）
  pkg="$(fg_focus_pkg)"
  if [[ "$pkg" == "$PKG" ]]; then
    log "[$id] 前台守卫复采通过（先前为转场瞬态焦点，现已回到 $PKG）"
    return 0
  fi
  if [[ -z "$pkg" ]]; then
    log "WARN: [$id] 前台守卫复采无信号——不判污染，继续"
    return 0
  fi
  {
    echo "time=$(date +%Y-%m-%dT%H:%M:%S%z)"
    echo "attempted_step=$id"
    echo "phase=$phase"
    echo "foreground_pkg=$pkg"
    echo "--- dumpsys window (mCurrentFocus/mFocusedApp) ---"
    adb_shell_out "dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'"
    echo "--- dumpsys activity (mResumedActivity) ---"
    adb_shell_out "dumpsys activity activities | grep -m1 mResumedActivity"
  } > "$ROUND_DIR/evidence/contamination-guard.txt" 2>&1
  log "GUARD: [$id $phase] 前台被外部 App 抢占（$pkg）——本轮中止 INVALID_CONTAMINATED（非 App FAIL）"
  log "GUARD: 证据=$ROUND_DIR/evidence/contamination-guard.txt；不反抢、不重试、不再发按键（电视还给用户）"
  return 1
}

# ---- 证据通道（tcl_m7642 实测通道形态，见 tv-e2e/README 与 tvlib.sh probe_logcat）----
#   * logcat：固件阻断写入→读取路径（crash 缓冲恒 0 字节）→ 阳性对照探测后才可用
#   * 崩溃取证：dropbox（tvcrash.sh，唯一可用通道；tombstones 无 root 不可读）
#   * 解码诊断：media.metrics（tvmetrics.sh，logcat 被阻断时的唯一解码通道）
#   * UI 取证：uiautomator dump（tvdump.sh；播放中 screencap 全黑=HWC 保护面）

probe_logcat_channel() { # 阳性对照探测（tvlib.probe_logcat，经锁）→ 设 LOGCAT_OK
  local raw rc=0
  raw="$(locked "source '$TVE/tvlib.sh'; probe_logcat; echo \"PROBE_RC=\$?\"; echo \"DETAIL=\$LOGCAT_PROBE_DETAIL\"" 2>&1)" || rc=$?
  printf '%s\n' "$raw" > "$ROUND_DIR/evidence/00-logcat-probe.txt"
  if [[ "$raw" == *"PROBE_RC=0"* ]]; then
    LOGCAT_OK=1
    log "logcat 通道: 可用（阳性对照通过）"
  else
    LOGCAT_OK=0
    log "logcat 通道: 不可用（固件阻断）—— 日志类断言自动降级，不构成'无 FATAL'证据"
  fi
}

crash_channel_snapshot() { # $1=outfile → 设 CRASH_BASELINE_N / CRASH_CHANNEL_OK（轮初基线）
  local out rc=0 n
  out="$(locked "$TVE/tvcrash.sh" 2>&1)" || rc=$?
  printf '%s\n' "$out" > "$1"
  n="$(sed -n 's/.*目标包条目: \([0-9]*\) 条.*/\1/p' <<<"$out" | head -n1)"
  case $rc in
    0|2)
      CRASH_CHANNEL_OK=1
      CRASH_BASELINE_N="${n:-0}"
      if (( rc == 2 )); then
        log "注意: 基线已含目标包崩溃 ${CRASH_BASELINE_N} 条（历史残留）—— 本轮只判增量"
      fi ;;
    *)
      CRASH_CHANNEL_OK=0
      CRASH_BASELINE_N=-1
      log "注意: 崩溃证据通道不可用（tvcrash rc=$rc）—— 本轮 no_new_crash 断言降级 UNVERIFIED" ;;
  esac
}

metrics_snapshot_to() { # $1=outfile；用当前进程 pid 取 media.metrics 摘要 → rc 0=成功
  local pid out rc=0
  pid="$(adb_shell_out "pidof $PKG" | tr -d '\r' | awk '{print $1}')"
  # fix-sweep-tvlock-noise: pid 必须纯数字，否则视同"进程不存在"（恢复 pidof empty 分支语义）
  [[ "$pid" =~ ^[0-9]+$ ]] || pid=""
  if [[ -z "$pid" ]]; then
    echo "pidof empty（App 进程不存在）" > "$1"
    return 1
  fi
  out="$(locked "$TVE/tvmetrics.sh" --pid "$pid" 2>&1)" || rc=$?
  printf '%s\n' "$out" > "$1"
  return $rc
}

# dump 通道：优先复用同事的 tvdump.sh（已落地），缺失时回退内部 deep_dump
dump_channel() { # $1=xml 输出路径 → rc 0=成功（含 0 条文案，tvdump 明示）3=不可用
  if [[ -x "$TVE/tvdump.sh" ]]; then
    timeout 90 "$TVE/tvlock.sh" "$TVE/tvdump.sh" "$1" >> "$ROUND_DIR/logs/tvdump.log" 2>&1
    return $?
  fi
  deep_dump "$1"
}

# fix-sweep-viewtree (2026-12-18)：播放期间 uiautomator dump 对本固件播放器 View 层
# 结构性失明（0 文本），但 `dumpsys activity top` 的 PlayerActivity View Hierarchy
# 仍含 View class / resource-id / 可见性(V/G/I) / bounds。此通道用于 step13（控制条
# 显隐）与 step14（设置面板）替代验证，不改变任何事实判据。
tvhier_player_dump() { # $1=输出文件 → rc 0=含 PlayerActivity 视图树（经 tvlock；滤除 [tvlock] 通知行）
  local try out
  for try in 1 2; do
    # 硬约定（sweep.sh:14 / ACCEPTANCE.md:83）：所有设备操作经 tvlock 串行化。
    # fix-sweep-tvlock-noise：tvlock.sh 的持锁/释放通知走 stdout，必须滤除，
    # 否则混入视图树文件污染 tvhier 解析（同 adb_shell_out 口径）。
    out="$(locked "timeout 40 adb -s '$SERIAL' shell dumpsys activity top" 2>/dev/null \
      | grep -v '^\[tvlock\]' || true)"
    printf '%s\n' "$out" > "$1"
    grep -q 'ACTIVITY com.wintersold1er.bilitv/.PlayerActivity' "$1" 2>/dev/null && return 0
    sleep 1
  done
  return 1
}

# 构建洁净性检查（硬前提）：拉取已安装 APK，解压扫描 dex/arsc/so 中验证插桩关键字。
# 发现插桩 → FAIL(DIRTY_BUILD) → 中止本轮；绝不在插桩构建上出巡检结论。
# APK 是 zip：dex 通常 deflate 压缩，直接 grep APK 二进体会漏——必须 zipfile.read 解压后搜。
assert_build_clean() {
  local pkgl path apk out rc=0
  pkgl="$(adb_shell_out "pm path $PKG" | tr -d '\r')"
  path="$(sed -n 's/^package://p' <<<"$pkgl" | head -n1)"
  if [[ -z "$path" ]]; then
    record_assert "build_clean" "FAIL" "pm path 为空 —— App 未安装或无 base.apk，无法核对构建洁净性"
    return
  fi
  apk="$ROUND_DIR/evidence/app-base.apk"
  locked "adb -s '$SERIAL' pull '$path' '$apk'" >> "$STEP_LOG" 2>&1
  if [[ ! -s "$apk" ]]; then
    record_assert "build_clean" "UNVERIFIED" "APK pull 失败（$path）—— 构建洁净性未核对，建议人工确认后再跑巡检"
    return
  fi
  out="$(python3 - "$apk" "$SWEEP_DIRTY_KEYWORDS" <<'PY'
import sys, zipfile
apk, pat = sys.argv[1], sys.argv[2]
pats = [p.encode() for p in pat.split('|') if p]
try:
    z = zipfile.ZipFile(apk)
except Exception as e:
    print(f"APK 无法按 zip 解析: {e}")
    sys.exit(2)
hits, ndex = [], 0
for n in z.namelist():
    if n.endswith('.dex'):
        ndex += 1
    elif not (n.endswith('.so') or n == 'resources.arsc'):
        continue
    try:
        data = z.read(n)
    except Exception:
        continue
    for p in pats:
        i = data.find(p)
        if i >= 0:
            hits.append(f"{n}: 关键字 '{p.decode()}' @ offset {i}")
if hits:
    print("DIRTY: " + "; ".join(hits[:10]))
    sys.exit(1)
print(f"CLEAN: 扫描 {ndex} 个 dex + resources.arsc + .so，关键字 [{pat}] 无命中")
PY
)" || rc=$?
  case $rc in
    0) record_assert "build_clean" "PASS" "$out（APK 留档: $apk）" ;;
    1) record_assert "build_clean" "FAIL" "DIRTY_BUILD 发现验证插桩 —— $out。中止本轮：绝不能在插桩构建上出巡检结论（关键字清单: SWEEP_DIRTY_KEYWORDS='$SWEEP_DIRTY_KEYWORDS'，若插桩标记变更需同步）" ;;
    *) record_assert "build_clean" "UNVERIFIED" "洁净性扫描失败 rc=$rc: $out" ;;
  esac
}

# 播放态解码证据（media.metrics）：播放触发前/后各快照一次，比较新增 finalized 记录 id。
# 注意：必须用「触发播放前、同一进程」的基线——cold launch 会换 pid，跨重启比 id 会全量误报。
assert_playback_metrics() { # $1=label $2=播放前基线文件
  local label="$1" pre="$2" pid out rc=0 new codecs f attempt
  f="$ROUND_DIR/evidence/${STEP_ID}-metrics.txt"
  if [[ ! -s "$pre" ]] || grep -q 'pidof empty' "$pre"; then
    record_assert "playback_metrics:$label" "UNVERIFIED" "播放前 metrics 基线不可用（$pre）—— 解码证据无法取得"
    return
  fi
  pid="$(adb_shell_out "pidof $PKG" | tr -d '\r' | awk '{print $1}')"
  # fix-sweep-tvlock-noise: pid 必须纯数字，否则视同"进程已消失"
  [[ "$pid" =~ ^[0-9]+$ ]] || pid=""
  if [[ -z "$pid" ]]; then
    record_assert "playback_metrics:$label" "FAIL" "pidof 为空 —— App 进程已消失（崩溃或退出？交叉核对 no_new_crash）"
    return
  fi
  # fix-sweep-metrics-settle (2026-12-15 验收轮)：解码 metrics 在会话结算后才入 dumpsys
  # （探针实测：播放器关闭后记录才出现，基线 117→126 条）。单次读取可能早于结算——
  # 加结算轮询（最多 3 读、间隔 20s），仍为 0 才记 UNVERIFIED（不放宽：无记录≠PASS）。
  new=0
  for attempt in 1 2 3; do
    rc=0
    out="$(locked "$TVE/tvmetrics.sh" --pid "$pid" 2>&1)" || rc=$?
    printf '%s\n' "$out" > "$f"
    if (( rc != 0 )); then
      record_assert "playback_metrics:$label" "UNVERIFIED" "tvmetrics rc=$rc: $(head -n1 <<<"$out")"
      return
    fi
    new="$(comm -13 <(LC_ALL=C grep -oE 'id=[0-9]+' "$pre" | LC_ALL=C sort -u) \
                    <(LC_ALL=C grep -oE 'id=[0-9]+' "$f" | LC_ALL=C sort -u) | grep -c . || true)"
    if (( new > 0 )); then break; fi
    if (( attempt < 3 )); then
      log "[metrics] $label 暂无新增记录（结算周期），20s 后复读（$attempt/3）"
      sleep 20
    fi
  done
  codecs="$(sed -n 's/^# codecs: //p' "$f" | head -n1)"
  if (( new > 0 )); then
    record_assert "playback_metrics:$label" "PASS" "新增解码 metrics 记录 ${new} 条（结算轮询第 ${attempt} 读到；codecs: ${codecs:-无}；证据 $f）"
  else
    record_assert "playback_metrics:$label" "UNVERIFIED" "无新增 finalized metrics 记录（3 读/~40s 结算轮询后仍 0；0≠不健康：指标有结算周期）—— 建议人工复核"
  fi
}

# ---- fix-sweep-dialog-guard (2026-12-15, r2): 退出弹窗守卫 ----
# 背景（acceptance-20261215-164546 实锤）：ExitConfirmDialog 是挂在 MainActivity 上的
# 独立窗口——mResumedActivity 仍是 MainActivity，Activity 级检查看不见它；残留弹窗
# 独占 uiautomator dump（07-home.xml 实锤：dump 只剩 取消/确定/标题节点，首页节点
# 全不可见）并吞掉后续 tap/按键（step07 搜索 tap 被吞 → 假 FAIL）。
# 判据：dump 同时含 resource-id exit_cancel 与 exit_confirm（该二 id 仅
# dialog_exit_confirm.xml 使用，双 id 防误报）→ tap「取消」中心关闭
# （ExitConfirmDialog: cancel→dismiss；confirm=finish 是红线，绝不 tap、绝不发 OK）。
# dump 不可用/找不到取消坐标 → WARN 放行，交步骤自身断言裁决（同污染守卫哲学）。
dismiss_exit_dialog() { # $1=调用方标签 → rc 0=无弹窗或已关闭；1=无法核对（WARN 放行）
  local tag="$1" xml xy
  xml="$ROUND_DIR/deep/${tag}-exitdlg.xml"
  if ! dump_channel "$xml"; then
    log "WARN: [$tag] 弹窗守卫 dump 通道不可用 —— 无法核对退出弹窗残留，放行为步骤自身断言裁决"
    return 1
  fi
  if ! grep -q 'id/exit_cancel' "$xml" || ! grep -q 'id/exit_confirm' "$xml"; then
    return 0   # 无残留弹窗
  fi
  xy="$(find_id_center "exit_cancel" "$xml")" || {
    log "WARN: [$tag] 退出弹窗在 dump 中但无「取消」按钮坐标 —— 不发任何按键，交步骤断言裁决"
    return 1
  }
  log "[$tag] 弹窗守卫: 检测到残留退出弹窗（$xml）—— tap「取消」关闭（红线：绝不 tap「确定」）"
  # shellcheck disable=SC2086
  tap $xy
  sleep 1
  return 0
}

_mine_overlay_in_xml() { # $1=xml → 0=我的覆盖页在场（官方 page_account.xml 静态锚点）
  grep -qE 'resource-id="[^"]*/(mine_scroll|live_square_entry)"' "$1" 2>/dev/null
}

close_mine_overlay_if_open() { # $1=调用方标签 $2=当前页 dump → 0=无覆盖页或已关闭；1=关闭后 dump 不可用（状态未确认）；2=BACK×2 后仍残留
  local tag="$1" xml="$2" try
  _mine_overlay_in_xml "$xml" || return 0
  for try in 1 2; do
    log "[$tag] 覆盖页守卫: 检测到残留我的覆盖页（mine_scroll/live_square_entry；dump: $xml）—— BACK 关闭（$try/2）"
    key BACK
    sleep 1
    if ! dump_channel "$xml"; then
      log "WARN: [$tag] 覆盖页 BACK 后 dump 通道不可用 —— 无法确认是否回到首页"
      return 1
    fi
    _mine_overlay_in_xml "$xml" || return 0
  done
  return 2
}

ensure_home() { # 前台不是 MainActivity 时冷启动回首页；已是 MainActivity 时查杀残留退出弹窗/我的覆盖页
  local cur; cur="$(fg_activity)"
  if [[ "$cur" != "$PKG/.MainActivity"* ]]; then
    locked "$TVE/tvlaunch.sh --cold" >> "$STEP_LOG" 2>&1 || true
    sleep "$HOME_WAIT"
    # 冷启动分支无需弹窗守卫：tvlaunch --cold = force-stop，弹窗随进程灭。
    # 覆盖页随进程灭，同样无需额外清理。
    return
  fi
  # fix-sweep-dialog-guard: 弹窗是独立窗口，fg_activity=MainActivity ≠ 首页干净；
  # 残留弹窗独占 dump 并吞按键（step07 假 FAIL 实锤），必查杀。
  local dlg_xml="$ROUND_DIR/deep/ensure_home-exitdlg.xml" dlg_rc=0
  dismiss_exit_dialog "ensure_home" || dlg_rc=$?
  # fix-sweep-step10-overlay-clean: 同为 MainActivity，残留的我的覆盖页（mine_scroll/
  # live_square_entry 覆盖视图）也不等于首页——旧实现只查弹窗不清理，step10 单 BACK
  # 后覆盖页残留污染后续 home dump。优先复用 dismiss_exit_dialog 的无弹窗 dump；
  # 若弹窗刚被取消（其 dump 仍是弹窗节点）或 dump 失败则重取当前页再判。
  local xml="$dlg_xml" have=0 ov_rc=0
  if (( dlg_rc == 0 )) && [[ -s "$dlg_xml" ]] && ! grep -q 'id/exit_cancel' "$dlg_xml" 2>/dev/null; then
    have=1
  else
    xml="$ROUND_DIR/deep/ensure_home-overlay.xml"
    if dump_channel "$xml"; then have=1; fi
  fi
  if (( ! have )); then
    log "WARN: [ensure_home] 覆盖页守卫 dump 通道不可用 —— 无法核对我的覆盖页残留，放行交步骤断言裁决"
    return 0
  fi
  close_mine_overlay_if_open "ensure_home" "$xml" || ov_rc=$?
  if (( ov_rc != 0 )); then
    # 覆盖页清理未能确认关闭 → 冷启动回干净首页（force-stop 清空 MainActivity
    # 覆盖视图状态），不把残留状态带入下一步。
    log "[ensure_home] 我的覆盖页清理未确认（rc=$ov_rc）—— 冷启动回干净首页"
    locked "$TVE/tvlaunch.sh --cold" >> "$STEP_LOG" 2>&1 || true
    sleep "$HOME_WAIT"
  fi
}

cold_home() {
  locked "$TVE/tvlaunch.sh --cold" >> "$STEP_LOG" 2>&1 || true
  sleep "$HOME_WAIT"
}

deep_dump() { # $1=xml 输出路径 → rc 0=成功
  local out="$1" dev="/sdcard/e2e-sweep-dump-$$.xml" rc=0
  local script="$ROUND_DIR/.deepdump.$$.sh"
  cat > "$script" <<EOF
adb -s '$SERIAL' shell uiautomator dump '$dev'
adb -s '$SERIAL' pull '$dev' '$out'
adb -s '$SERIAL' shell rm -f '$dev'
EOF
  timeout 60 "$TVE/tvlock.sh" bash "$script" >> "$ROUND_DIR/logs/deepdump.log" 2>&1 || rc=$?
  rm -f "$script"
  [[ $rc -eq 0 && -s "$out" ]]
}

deep_bounds_of_text() { # $1=xml $2=目标文案 → stdout "x1 y1 x2 y2"（首个匹配 text= 或 content-desc 含之）
  python3 - "$1" "$2" <<'PY'
import re, sys
import xml.etree.ElementTree as ET
path, target = sys.argv[1], sys.argv[2]
try:
    root = ET.parse(path).getroot()
except Exception:
    sys.exit(1)
def walk(n):
    for c in n:
        t = c.attrib.get('text') or ''
        d = c.attrib.get('content-desc') or ''
        if t == target or (target and target in d):
            m = re.match(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]', c.attrib.get('bounds', ''))
            if m and int(m.group(3)) > int(m.group(1)) and int(m.group(4)) > int(m.group(2)):
                print(' '.join(m.groups())); sys.exit(0)
        r = walk(c)
        if r: sys.exit(0)
walk(root)
sys.exit(1)
PY
}

# ---- fix-sweep-step06-dpad (2026-12-15)：histfav rail/内容状态提取 ----
# ---- fix-histfav-sweep-count-assert (2026-12-15)：追加「N 个内容」屏内/越界计数 ----
# 从 histfav 页 dump 提取判别性状态（step_06 专用）：
#   输出 h_sel|h_foc|f_sel|f_foc|fav_marker|hist_time|login_prompt|fav_cnt_in|fav_cnt_out
#   h_*/f_* = rail1「历史记录」/「我的收藏」tab 的 selected/focused（missing=锚点缺失，
#     parse_err=dump 不可解析）；fav_marker=收藏夹结构判据（folder_root/fav_content_host/
#     tv_folder_title resource-id 或「暂无收藏内容」空态文案——fav 模式独有，历史模式
#     dump 实测 0 命中）；hist_time=历史卡相对时间残留（N分钟前/N小时前/N天前，
#     HistCardAdapter 口径）；login_prompt=未登录浮层标记。
#     fix-histfav-canvas 修复后，收藏夹右侧「N 个内容」（tv_folder_count）不再被 clipChildren
#     裁切出画布，dump 中可检出；fav_cnt_in/fav_cnt_out 分别统计文本含「个内容」且 bounds
#     在 [0,1920]×[0,1080] 内 / 越界的节点数（解析失败或文件缺失时均为 0）。
_inspect_histfav_xml() { # $1=xml 路径 → stdout 状态串；rc 0=解析成功 1=不可用
  local xml_path="$1"
  if [[ -z "$xml_path" || ! -f "$xml_path" ]]; then
    printf 'missing|missing|missing|missing|0|0|0|0|0\n'
    return 1
  fi
  python3 - "$xml_path" <<'PY'
import re
import sys
import xml.etree.ElementTree as ET

path = sys.argv[1]
try:
    tree = ET.parse(path)
    root = tree.getroot()
except Exception:
    print("parse_err|parse_err|parse_err|parse_err|0|0|0|0|0")
    sys.exit(1)

BOUNDS_RE = re.compile(r"^\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]$")
targets = {"历史记录": None, "我的收藏": None}
all_texts = []
raw_ids = set()
fav_cnt_in = 0
fav_cnt_out = 0

for elem in root.iter():
    txt = (elem.attrib.get("text") or "").strip()
    desc = (elem.attrib.get("content-desc") or "").strip()
    label = txt or desc
    if label:
        all_texts.append(label)
    if "个内容" in txt:
        b_match = BOUNDS_RE.match((elem.attrib.get("bounds") or "").strip())
        if b_match:
            x1, y1, x2, y2 = (int(g) for g in b_match.groups())
            if 0 <= x1 <= x2 <= 1920 and 0 <= y1 <= y2 <= 1080:
                fav_cnt_in += 1
            else:
                fav_cnt_out += 1
        else:
            fav_cnt_out += 1
    if label in targets and targets[label] is None:
        targets[label] = (
            elem.attrib.get("selected", "false").lower() == "true",
            elem.attrib.get("focused", "false").lower() == "true",
        )
    rid = elem.attrib.get("resource-id") or ""
    if rid:
        raw_ids.add(rid.rsplit("/", 1)[-1])

joined = "\n".join(all_texts)
# 收藏夹结构判据：fav 模式独有 id（实测两模式 dump id 集互斥）或空态文案。
# fix-histfav-canvas 修复后计数节点已在 dump 中且可在屏内（1920x1080）校验；
# 计数可见性由独立断言 fav_folder_count_visible 承担，has_fav_marker 判据本身不变。
fav_id_hit = any(i in raw_ids for i in ("folder_root", "fav_content_host", "tv_folder_title"))
has_fav_marker = 1 if (fav_id_hit or "暂无收藏内容" in joined) else 0
has_hist_time = 1 if re.search(r"(分钟前|小时前|天前)", joined) else 0
has_login_prompt = 1 if ("立即登录" in joined or "登录后" in joined) else 0

def fmt(pair):
    if pair is None:
        return ("missing", "missing")
    return ("true" if pair[0] else "false", "true" if pair[1] else "false")

h_sel, h_foc = fmt(targets["历史记录"])
f_sel, f_foc = fmt(targets["我的收藏"])
print(
    f"{h_sel}|{h_foc}|{f_sel}|{f_foc}|{has_fav_marker}|{has_hist_time}|{has_login_prompt}|{fav_cnt_in}|{fav_cnt_out}"
)
PY
}

# ---- fix-sweep-region-official (2026-12-20)：分区管理页官方化锚点状态提取 ----
# 官方页（activity_region_manage.xml）仅列表内容区：无页标题（tv_page_title 已剥离）、
# 无模式提示条/底部操作条；锚点 = region_manage_root / region_list_container /
# rv_region_manage + 行内 tv_region_name。输出状态串；rc 0=解析成功 1=不可用。
_region_manage_state() { # $1=xml 路径 → stdout "root=..|container=..|list=..|title=..|rows=N"
  local xml_path="$1"
  [[ -n "$xml_path" && -f "$xml_path" ]] || { printf 'unavailable\n'; return 1; }
  python3 - "$xml_path" <<'PY'
import sys
import xml.etree.ElementTree as ET

path = sys.argv[1]
try:
    root = ET.parse(path).getroot()
except Exception:
    print("parse_err")
    sys.exit(1)
tails = set()
rows = []
for elem in root.iter():
    rid = (elem.attrib.get("resource-id") or "").rsplit("/", 1)[-1]
    if rid:
        tails.add(rid)
    if rid == "tv_region_name":
        lbl = (elem.attrib.get("text") or elem.attrib.get("content-desc") or "").strip()
        if lbl and lbl not in rows:
            rows.append(lbl)
print("root=%d|container=%d|list=%d|title=%d|rows=%d" % (
    int("region_manage_root" in tails),
    int("region_list_container" in tails),
    int("rv_region_manage" in tails),
    int("tv_page_title" in tails),
    len(rows)))
PY
}

# ---------------------------------------------------------------- 断言记录
STEP_ID=""; STEP_SLUG=""; STEP_NAME=""; STEP_PAGE=""; EXPECT_ACT=""
STEP_NOTES=""; ASSERT_FILE=""; STEP_LOG=""; SHOT_PATH=""

record_assert() { # $1=assert_id $2=verdict $3=detail
  printf '%s\t%s\t%s\n' "$1" "$2" "${3:-}" >> "$ASSERT_FILE"
  printf '  [%s] %s — %s\n' "$1" "$2" "${3:-}"
}

aggregate_verdict() { # $1=asserts 文件 → FAIL > UNVERIFIED > PASS；空=UNVERIFIED
  local f="$1" total pass fail unv
  total=$(wc -l < "$f" | tr -d ' ')
  fail=$(cut -f2 "$f" | grep -cx 'FAIL' || true)
  unv=$(cut -f2 "$f" | grep -cx 'UNVERIFIED' || true)
  if (( total == 0 )); then echo "UNVERIFIED"; return; fi
  if (( fail > 0 )); then echo "FAIL"; return; fi
  if (( unv > 0 )); then echo "UNVERIFIED"; return; fi
  echo "PASS"
}

assert_activity() { # $1=期望组件 $2=软着陆组件(可空, 命中则 UNVERIFIED) $3=label
  local expect="${1:-$EXPECT_ACT}" soft="${2:-}" cur
  cur="$(fg_activity)"
  echo "fg_activity=$cur" >> "$STEP_LOG"
  if [[ -n "$expect" && ( "$cur" == "$expect"* ) ]]; then
    record_assert "activity" "PASS" "前台=$cur (期望 ${3:-$expect})"
  elif [[ -n "$soft" && ( "$cur" == "$soft"* ) ]]; then
    record_assert "activity" "UNVERIFIED" "前台=$cur，未达期望 ${expect} 但落在软着陆 $soft（导航路径推测未证实，非应用缺陷定论）"
  else
    record_assert "activity" "FAIL" "前台=${cur:-<未知>}，期望 ${expect}"
  fi
}

assert_not_blank() { # $1=png
  local out rc=0
  out="$(python3 "$SELF_DIR/pngstat.py" check "$1" --not-blank 2>&1)" || rc=$?
  case "$out" in
    VERDICT=PASS*) record_assert "screen_not_blank" "PASS" "$out" ;;
    VERDICT=FAIL*) record_assert "screen_not_blank" "FAIL" "$out" ;;
    *) record_assert "screen_not_blank" "UNVERIFIED" "pngstat 错误: $out" ;;
  esac
}

assert_pixel_diff() { # $1=a $2=b $3=阈值 $4=label $5=不符时判级(FAIL|UNVERIFIED)
  local out md rc=0
  out="$(python3 "$SELF_DIR/pngstat.py" diff "$1" "$2" 2>&1)" || rc=$?
  if (( rc != 0 )); then
    record_assert "pixel_diff:$4" "UNVERIFIED" "pngstat 错误: $out"
    return
  fi
  md="${out#MEANDIFF=}"; md="${md%% *}"
  local ok
  ok=$(python3 -c "print(1 if float('$md') >= $3 else 0)")
  ok=${ok:-0}
  if (( ok )); then
    record_assert "pixel_diff:$4" "PASS" "$out (阈值>=$3)"
  else
    record_assert "pixel_diff:$4" "${5:-FAIL}" "$out (阈值>=$3 未达)"
  fi
}

assert_region_std() { # $1=png $2..$5=坐标 $6=stddev 阈值 $7=label
  local x0="$2" y0="$3" x1="$4" y1="$5" thr="$6" label="$7" out sd rc=0
  out="$(python3 "$SELF_DIR/pngstat.py" region "$1" "$x0" "$y0" "$x1" "$y1" 2>&1)" || rc=$?
  if (( rc != 0 )); then
    record_assert "region:$label" "UNVERIFIED" "pngstat 错误: $out"
    return
  fi
  sd="$(python3 -c "import json,sys; print(json.loads(sys.argv[1])['stddev'])" "$out")"
  local ok
  ok=$(python3 -c "print(1 if float('$sd') >= $thr else 0)")
  ok=${ok:-0}
  if (( ok )); then
    record_assert "region:$label" "PASS" "stddev=$sd >= $thr ($out)"
  else
    record_assert "region:$label" "FAIL" "stddev=$sd < $thr（启发式判据，需人工复核截图: $out）"
  fi
}

assert_no_new_crash() {
  # 崩溃取证=tvcrash.sh（dropbox 通道）。tcl_m7642 实测：crash 缓冲被固件阻断恒 0 字节、
  # tombstones 无 root 不可读——dropbox 是唯一可用通道；结论限定 dropbox，不外推绝对无崩溃。
  if (( CRASH_CHANNEL_OK != 1 )); then
    record_assert "no_new_crash" "UNVERIFIED" "崩溃证据通道不可用（见 evidence/00-crash-baseline.txt）—— 无法断言无崩溃"
    return
  fi
  local out rc=0 n
  out="$(locked "$TVE/tvcrash.sh" 2>&1)" || rc=$?
  printf '%s\n' "$out" > "$ROUND_DIR/asserts/${STEP_ID}-crash-check.txt"
  case $rc in
    2) record_assert "no_new_crash" "FAIL" "dropbox 发现目标包崩溃（实锤 rc=2，全文 $ROUND_DIR/asserts/${STEP_ID}-crash-check.txt）" ;;
    0) n="$(sed -n 's/.*目标包条目: \([0-9]*\) 条.*/\1/p' <<<"$out" | head -n1)"; n="${n:-0}"
       if (( n > CRASH_BASELINE_N )); then
         record_assert "no_new_crash" "FAIL" "dropbox 目标包条目增加: 基线 ${CRASH_BASELINE_N} → 当前 ${n}（全文 $ROUND_DIR/asserts/${STEP_ID}-crash-check.txt）"
       else
         record_assert "no_new_crash" "PASS" "dropbox 无新增目标包崩溃（${CRASH_BASELINE_N}→${n}；限定 dropbox 通道——crash 缓冲被固件阻断、tombstones 不可读，不外推绝对无崩溃）"
       fi ;;
    3) record_assert "no_new_crash" "UNVERIFIED" "崩溃证据通道全部不可用（tvcrash rc=3）" ;;
    *) record_assert "no_new_crash" "UNVERIFIED" "tvcrash rc=$rc（基础设施错误，见 $ROUND_DIR/asserts/${STEP_ID}-crash-check.txt）" ;;
  esac
}

deep_text_assert() { # $1=文案（'|' 分隔） [$2=xml 路径，默认 deep/NN.xml] [$3=label → 断言 id=deep_text[:label]]
  (( DEEP )) || return 0
  local texts="${1:-}" xml="${2:-$ROUND_DIR/deep/${STEP_ID}.xml}" label="${3:-}"
  local aid="deep_text"; [[ -n "$label" ]] && aid="deep_text:$label"
  if ! dump_channel "$xml"; then
    record_assert "$aid" "UNVERIFIED" "dump 通道不可用（tvdump rc=3/内部 deep_dump 失败），文案断言未执行: ${texts}"
    return
  fi
  local t missing=()
  IFS='|' read -ra cand <<< "$texts"
  for t in "${cand[@]}"; do
    grep -q -- "$t" "$xml" || missing+=("$t")
  done
  if (( ${#missing[@]} == 0 )); then
    record_assert "$aid" "PASS" "全部命中: ${texts}"
  else
    record_assert "$aid" "FAIL" "缺失文案: ${missing[*]}（dump: $xml）"
  fi
}

logcat_slice() { # $1=outfile $2=grep -E 模式 $3=tail 行数
  adb_shell_out "logcat -d -v time | grep -iE '$2' | tail -n ${3:-200}" | tr -d '\r' > "$1" || true
}

# ---------------------------------------------------------------- 步骤上下文
begin_step() { # $1=id
  STEP_ID="${1%%-*}"; STEP_SLUG="${1#*-}"
  STEP_NAME="$(step_field "$STEP_ID" 1)"
  STEP_PAGE="$(step_field "$STEP_ID" 2)"
  EXPECT_ACT="$(step_field "$STEP_ID" 3)"
  local nav risk
  nav="$(step_field "$STEP_ID" 4)"
  risk="$(step_field "$STEP_ID" 5)"
  STEP_NOTES="导航: ${nav}; 风险: ${risk:--}"
  ASSERT_FILE="$ROUND_DIR/asserts/${STEP_ID}-${STEP_SLUG}.asserts.tsv"
  STEP_LOG="$ROUND_DIR/logs/${STEP_ID}-${STEP_SLUG}.log"
  SHOT_PATH="$ROUND_DIR/${STEP_ID}-${STEP_SLUG}.png"
  : > "$ASSERT_FILE"; : > "$STEP_LOG"
  log "▶ [$STEP_ID] $STEP_NAME"
}

end_step() { # $1=起始 epoch
  local t1 verdict dur pass fail unv
  t1=$(date +%s); dur=$(( t1 - $1 ))
  verdict="$(aggregate_verdict "$ASSERT_FILE")"
  pass=$(cut -f2 "$ASSERT_FILE" | grep -cx 'PASS' || true)
  fail=$(cut -f2 "$ASSERT_FILE" | grep -cx 'FAIL' || true)
  unv=$(cut -f2 "$ASSERT_FILE" | grep -cx 'UNVERIFIED' || true)
  # meta 行（notes 去 tab/换行）
  local notes_clean="${STEP_NOTES//[$'\t\r\n']/ }"
  printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' \
    "$STEP_ID" "$STEP_SLUG" "$STEP_NAME" "$STEP_PAGE" "$EXPECT_ACT" "$verdict" \
    "$pass" "$fail" "$unv" "$dur" "$SHOT_PATH" "$notes_clean" >> "$META_TSV"
  # results.jsonl（python 保证转义）
  python3 - "$JSONL" "$STEP_ID" "$STEP_SLUG" "$STEP_NAME" "$STEP_PAGE" "$EXPECT_ACT" \
    "$verdict" "$pass" "$fail" "$unv" "$dur" "$SHOT_PATH" "$notes_clean" "$ASSERT_FILE" <<'PY'
import json, sys
a = sys.argv[1:]
path, step, slug, name, page, expect, verdict, p, f, u, dur, shot, notes, af = a
asserts = []
try:
    with open(af, encoding='utf-8') as fh:
        for line in fh:
            parts = line.rstrip('\n').split('\t')
            if len(parts) >= 2:
                asserts.append({"id": parts[0], "verdict": parts[1],
                                "detail": parts[2] if len(parts) > 2 else ""})
except OSError:
    pass
rec = {"step": step, "slug": slug, "name": name, "page": page,
       "expect_activity": expect, "verdict": verdict,
       "asserts_pass": int(p), "asserts_fail": int(f), "asserts_unverified": int(u),
       "duration_s": int(dur), "screenshot": shot, "notes": notes,
       "assertions": asserts}
with open(path, 'a', encoding='utf-8') as fh:
    fh.write(json.dumps(rec, ensure_ascii=False) + "\n")
PY
  # stdout 结构化结果行
  printf 'RESULT\tround=%s\tstep=%s\tslug=%s\tverdict=%s\tpass=%s\tfail=%s\tunver=%s\tdur=%ss\tshot=%s\n' \
    "$ROUND_NAME" "$STEP_ID" "$STEP_SLUG" "$verdict" "$pass" "$fail" "$unv" "$dur" "$SHOT_PATH"
  log "◀ [$STEP_ID] $verdict（${dur}s，断言 P${pass}/F${fail}/U${unv}）"
}

# ---------------------------------------------------------------- 步骤实现
step_00() {
  local t0=$SECS_START
  begin_step 00-setup
  # 设备在线
  # fix-sweep-adbdevices-lock：`adb devices` 同样经 tvlock 串行（滤除 [tvlock] 通知行）
  local dev_list
  dev_list="$(locked "adb devices" 2>/dev/null | grep -v '^\[tvlock\]' || true)"
  if grep -q "^${SERIAL}[[:space:]]*device$" <<< "$dev_list"; then
    record_assert "device_online" "PASS" "adb devices: $SERIAL state=device"
  else
    record_assert "device_online" "FAIL" "adb devices 无 $SERIAL device 状态（隧道断？见 tv-e2e/README 恢复步骤）"
    end_step "$t0"; ROUND_FAILED=1; return
  fi
  # 体检快照
  locked "$TVE/tvhealth.sh" > "$ROUND_DIR/evidence/00-health.log" 2>&1
  echo "tvhealth rc=$?" >> "$ROUND_DIR/evidence/00-health.log"
  # 冷启动
  locked "$TVE/tvlaunch.sh --cold" >> "$STEP_LOG" 2>&1
  local lrc=$?
  if (( lrc == 0 )); then
    record_assert "cold_launch" "PASS" "tvlaunch --cold 稳定到前台 MainActivity"
  else
    record_assert "cold_launch" "FAIL" "tvlaunch --cold rc=$lrc（见 $STEP_LOG）"
  fi
  sleep "$HOME_WAIT"
  # 版本与安装信息
  # fix-sweep-tvlock-noise: grep -oE 精准提取 versionName 字段值（替代 sed 's/.*=//'
  # 贪婪截断——多 = 行/异常行不会截出错误片段）
  local ver
  ver="$(adb_shell_out "dumpsys package $PKG | grep -m1 versionName" | tr -d '\r' | grep -oE 'versionName=[^[:space:]]+' | head -n1 | cut -d= -f2- || true)"
  if [[ -n "$ver" ]]; then
    record_assert "app_version" "PASS" "versionName=$ver"
    APP_VERSION="$ver"
  else
    record_assert "app_version" "FAIL" "无法读取 versionName（App 未安装？）"
  fi
  adb_shell_out "dumpsys package $PKG | grep -E 'lastUpdateTime|firstInstallTime' | tr -d '\r'" \
    > "$ROUND_DIR/evidence/00-install-times.txt" 2>&1 || true
  # 构建洁净性（硬前提）：发现验证插桩 → FAIL(DIRTY_BUILD) → 中止本轮
  assert_build_clean
  # 证据通道探测与基线（logcat 阳性对照 / dropbox 崩溃基线）
  probe_logcat_channel
  crash_channel_snapshot "$ROUND_DIR/evidence/00-crash-baseline.txt"
  if (( CRASH_CHANNEL_OK == 1 )); then
    record_assert "crash_baseline" "PASS" "dropbox 目标包条目基线 N=${CRASH_BASELINE_N}（tvcrash 语义，见 evidence/00-crash-baseline.txt）"
  else
    record_assert "crash_baseline" "UNVERIFIED" "崩溃证据通道不可用 —— 本轮 no_new_crash 断言将降级 UNVERIFIED"
  fi
  end_step "$t0"
  # 致命失败 → 中止本轮
  local v; v="$(aggregate_verdict "$ASSERT_FILE")"
  if [[ "$v" == "FAIL" ]]; then ROUND_FAILED=1; fi
}

step_01() {
  local t0=$SECS_START
  begin_step 01-home-default
  sleep 8   # 首页数据：≥2s 风控闸门 + 网络
  shot "$SHOT_PATH"
  assert_activity "$PKG/.MainActivity"
  assert_not_blank "$SHOT_PATH"
  assert_no_new_crash
  # fix-sweep-nav2 (2026-12-15, r2): 旧断言「推荐|历史/收藏」基于静态气泡行假设——
  # 实测（launch-verify-r2 + acceptance-20261215-152354 dump）气泡行是服务端数据
  # 驱动（当日：搜索/直播/个人中心/购买超大），无「历史/收藏」气泡 → 假 FAIL
  # （与 03 步入口逻辑同类问题；03 已锚点化）。改 tab 行两个 App 静态锚点：
  # 推荐(PAGE_RCMD)、在追(PAGE_FOLLOW)，当日均实测在位。
  deep_text_assert "推荐|在追"
  end_step "$t0"
}

step_02() {
  local t0=$SECS_START
  begin_step 02-home-tab-walk
  cold_home
  key DPAD_UP      # 内容区首行 → tab 行（冷启动初始焦点=内容区首卡）
  key DPAD_RIGHT   # 推荐 → 影视
  key DPAD_RIGHT   # 影视 → 动画（PGC 分区页，版式与推荐单列差异大）
  sleep 2
  shot "$SHOT_PATH"
  assert_activity "$PKG/.MainActivity"
  assert_not_blank "$SHOT_PATH"
  if [[ -s "$ROUND_DIR/01-home-default.png" ]]; then
    assert_pixel_diff "$ROUND_DIR/01-home-default.png" "$SHOT_PATH" "$DIFF_PAGE" "tab切页视觉变化" FAIL
  else
    record_assert "pixel_diff:tab切页视觉变化" "UNVERIFIED" "01 截图缺失（--only 单跑？）"
  fi
  assert_no_new_crash
  end_step "$t0"
}

step_03() {
  local t0=$SECS_START
  begin_step 03-bubble-histfav-entry
  cold_home
  # fix-sweep-nav：气泡行服务端数据驱动，「历史/收藏」气泡仅静态兜底分支有。
  # 先 dump 查锚点存在性：存在才 tap；不存在记 UNVERIFIED（入口不存在≠入口坏，
  # 不得记假 FAIL）。
  local xml="$ROUND_DIR/deep/03-bubbles.xml"
  if ! dump_channel "$xml"; then
    record_assert "bubble_histfav_entry" "UNVERIFIED" "dump 通道不可用，无法核对「历史/收藏」气泡存在性"
    assert_no_new_crash
    end_step "$t0"
    return
  fi
  if ! tap_text "历史/收藏" "$xml"; then
    record_assert "bubble_histfav_entry" "UNVERIFIED" "当前气泡行为服务端数据驱动，无「历史/收藏」气泡（仅静态兜底路径，dump: $xml）"
    assert_no_new_crash
    end_step "$t0"
    return
  fi
  sleep 4
  shot "$SHOT_PATH"
  assert_activity "$PKG/.HistoryActivity"
  assert_not_blank "$SHOT_PATH"
  if [[ -s "$ROUND_DIR/01-home-default.png" ]]; then
    assert_pixel_diff "$ROUND_DIR/01-home-default.png" "$SHOT_PATH" "$DIFF_PAGE" "入口页视觉变化" FAIL
  fi
  assert_no_new_crash
  deep_text_assert "历史记录|全部"
  key BACK                        # 清理：回首页
  end_step "$t0"
}

step_04() {
  local t0=$SECS_START
  begin_step 04-bubble-mine-overlay
  cold_home
  # fix-sweep-nav(04 对齐, 2026-12-15)：气泡行服务端数据驱动（实测 搜索/直播/
  # 个人中心/购买超大），旧「静态第 3 气泡=账号」盲键路径（UP×2+LEFT×4+RIGHT×2
  # +CENTER）在该结论下自相矛盾——气泡序一变就 tap 错目标，CENTER 激活不可预期
  # 目标更危险。改 dump 锚点「个人中心」tap（与 15/16 同路径）；锚点缺失 →
  # UNVERIFIED（入口不存在≠入口坏）。
  # ⚠️ 覆盖页只读：只 DOWN/锚点 tap，绝不盲发 OK/CENTER。
  local xml="$ROUND_DIR/deep/04-home.xml"
  if ! (dump_channel "$xml" && tap_text "个人中心" "$xml" 110); then
    record_assert "nav_mine_overlay" "UNVERIFIED" "home dump 无顶栏「个人中心」气泡锚点（dump: ${xml:-none}）"
    assert_no_new_crash
    end_step "$t0"
    return
  fi
  sleep 4
  shot "$SHOT_PATH"
  assert_activity "$PKG/.MainActivity"   # 覆盖页在 MainActivity 内，Activity 不变
  assert_not_blank "$SHOT_PATH"
  if [[ -s "$ROUND_DIR/01-home-default.png" ]]; then
    assert_pixel_diff "$ROUND_DIR/01-home-default.png" "$SHOT_PATH" "$DIFF_PAGE" "覆盖页视觉变化" FAIL
  fi
  assert_no_new_crash
  # fix-sweep-deep-scroll (2026-12-15, r2) + 官方化对齐 (2026-12-20)：覆盖页 = 官方 VIP
  # 中心（page_account.xml）——顶部 VIP 卡区含「直播广场」live_square_entry，下滚后底部
  # 为「会员影视榜」区块（旧自研「常用功能」区块已剥离，不再断言关于我们/用户协议/隐私政策）。
  # uiautomator dump 排除屏外节点，故分步滚动采集：顶部 dump 断言 VIP 卡区，下滚后底部
  # dump 断言会员影视榜区。
  # ⚠️ 全程只发 DOWN 与坐标 tap，绝不盲发 OK/CENTER（覆盖页只读防误触）。
  local xml_top="$ROUND_DIR/deep/04-overlay-top.xml"
  local xml_bot="$ROUND_DIR/deep/04-overlay-bottom.xml" i
  deep_text_assert "直播广场" "$xml_top" "覆盖页顶部VIP卡"
  for i in $(seq 1 12); do key DPAD_DOWN; done
  sleep 1
  deep_text_assert "会员影视榜" "$xml_bot" "覆盖页底部会员影视榜"
  # ⚠️ 到此为止仅发 BACK 关闭覆盖页，全程不发送 OK/CENTER
  key BACK                        # 清理：关闭覆盖页
  end_step "$t0"
}

step_05() {
  local t0=$SECS_START
  begin_step 05-histfav-page
  ensure_home
  sleep 3
  # fix-sweep-nav：HistoryActivity exported=false，am start 必 Permission Denial。
  # 真机 UI 入口 = 首页「在追」tab → 页内入口卡「我的常看」（FollowPage javadoc：
  # 我的常看 → HistoryActivity）。
  local xml="$ROUND_DIR/deep/05-home.xml" xml2="$ROUND_DIR/deep/05-follow.xml"
  if ! (dump_channel "$xml" && tap_text "在追" "$xml"); then
    record_assert "nav_follow_tab" "UNVERIFIED" "home dump 无「在追」tab 锚点（dump: ${xml:-none}）"
    assert_no_new_crash
    end_step "$t0"
    return
  fi
  sleep 4
  if ! (dump_channel "$xml2" && tap_text "我的常看" "$xml2"); then
    record_assert "nav_my_follow_card" "UNVERIFIED" "在追页 dump 无「我的常看」入口卡锚点（dump: ${xml2:-none}）"
    assert_no_new_crash
    key BACK
    end_step "$t0"
    return
  fi
  sleep "$SEARCH_WAIT"
  shot "$SHOT_PATH"
  assert_activity "$PKG/.HistoryActivity"
  assert_not_blank "$SHOT_PATH"
  assert_no_new_crash
  deep_text_assert "历史记录|我的收藏|全部"
  key BACK
  end_step "$t0"
}

step_06() {
  local t0=$SECS_START
  begin_step 06-fav-page
  ensure_home
  sleep 3
  # fix-sweep-step06-dpad (2026-12-15, reviewer-4 裁决): 旧实现两处虚假 PASS——
  # ① `tap_text "我的收藏"` 点 rail：实测（acceptance-20261215-181214 deep/06*.xml）
  #   tap 只把 focused 移到「我的收藏」，selected 未变、历史记录仍 selected=true，
  #   页面内容仍是历史卡——tap 未触发 rail 的 OnClickListener→switchMode；
  # ② 断言 deep_text "我的收藏" 查的是 rail 静态标签（两种模式都在），无判别力。
  # 新实现：DPAD_DOWN 落焦「我的收藏」+ DPAD_CENTER 激活（TextView focused+
  # clickable → performClick → switchMode，真机探针 /tmp/step06-probe 实证 selected
  # 反转），断言改为判别性三件套：rail selected 反转（主判据，updateTabStates 仅
  # 由 switchMode 驱动）+ 收藏夹结构标记（fav_content_host/folder_root/tv_folder_title
  # 或「暂无收藏内容」空态）+ 历史时间戳不残留。App 事实：FavActivity 全源码无
  # startActivity 调用点（UI 不可达死代码），收藏 UI = HistFavBase rail1 原位
  # switchMode（同 Activity），故期望前台仍 HistoryActivity。
  local xml="$ROUND_DIR/deep/06-home.xml" xml2="$ROUND_DIR/deep/06-follow.xml"
  local xml_pre="$ROUND_DIR/deep/06-histfav-pre.xml" xml_focus="$ROUND_DIR/deep/06-focus.xml"
  local xml_focus_fb="$ROUND_DIR/deep/06-focus-fallback.xml" xml3="$ROUND_DIR/deep/06.xml"
  if ! (dump_channel "$xml" && tap_text "在追" "$xml"); then
    record_assert "nav_follow_tab" "UNVERIFIED" "home dump 无「在追」tab 锚点（dump: ${xml:-none}）"
    assert_no_new_crash
    end_step "$t0"
    return
  fi
  sleep 4
  if ! (dump_channel "$xml2" && tap_text "我的常看" "$xml2"); then
    record_assert "nav_my_follow_card" "UNVERIFIED" "在追页 dump 无「我的常看」入口卡锚点（dump: ${xml2:-none}）"
    assert_no_new_crash
    key BACK
    end_step "$t0"
    return
  fi
  sleep "$SEARCH_WAIT"

  # 1. pre-dump：rail 锚点齐备 + 初始态确为历史模式（历史记录 selected=true 且
  #    我的收藏 selected=false）——前置不成立则后续「切换」断言失去基线，如实记录。
  dump_channel "$xml_pre"
  local pre_rc=$? pre_info
  pre_info="$(_inspect_histfav_xml "$xml_pre")"
  local pre_h_sel pre_h_foc pre_f_sel pre_f_foc
  IFS='|' read -r pre_h_sel pre_h_foc pre_f_sel pre_f_foc _ _ _ _ _ <<<"$pre_info"
  if [[ "$pre_h_sel" == "missing" || "$pre_f_sel" == "missing" || "$pre_h_sel" == "parse_err" ]]; then
    record_assert "rail_pre_state" "UNVERIFIED" "histfav pre-dump 缺失 rail 锚点或解析失败（rc=${pre_rc}, state=${pre_info}, dump=${xml_pre}）"
    assert_no_new_crash
    key BACK   # fix-sweep-back-stack: 单 BACK 即回首页（双 BACK 教训见函数尾注释）
    end_step "$t0"
    return
  fi
  if [[ "$pre_h_sel" != "true" || "$pre_f_sel" != "false" ]]; then
    record_assert "rail_pre_state" "FAIL" "histfav 初始选中态异常（期望 历史记录.selected=true 且 我的收藏.selected=false，实际=${pre_info}，dump=${xml_pre}）"
  else
    record_assert "rail_pre_state" "PASS" "histfav 初始态=历史模式（state=${pre_info}，dump=${xml_pre}）"
  fi

  # 2. DPAD_DOWN 移焦至「我的收藏」（入场焦点=rail1 当前模式 tab=历史记录，
  #    focusActiveRailTab；两 tab 垂直相邻同列）。未落焦回退 tap 聚焦（实测 tap
  #    可移焦）再校验；仍不行 → UNVERIFIED 收尾（不瞎猜）。
  key DPAD_DOWN
  sleep 1.5
  local foc_info foc_xml_used
  foc_xml_used="$xml_focus"
  dump_channel "$foc_xml_used"
  foc_info="$(_inspect_histfav_xml "$foc_xml_used")"
  local foc_f_foc
  IFS='|' read -r _ _ _ foc_f_foc _ _ _ _ _ <<<"$foc_info"
  if [[ "$foc_f_foc" != "true" ]]; then
    if tap_text "我的收藏" "$foc_xml_used"; then
      sleep 1
      foc_xml_used="$xml_focus_fb"
      dump_channel "$foc_xml_used"
      foc_info="$(_inspect_histfav_xml "$foc_xml_used")"
      IFS='|' read -r _ _ _ foc_f_foc _ _ _ _ _ <<<"$foc_info"
    fi
  fi
  if [[ "$foc_f_foc" != "true" ]]; then
    record_assert "fav_rail_focus" "UNVERIFIED" "DPAD_DOWN（及回退 tap）后「我的收藏」仍未获焦（state=${foc_info}, dump=${foc_xml_used}）——rail 聚焦不可达，切换未执行"
    assert_no_new_crash
    key BACK
    end_step "$t0"
    return
  fi
  record_assert "fav_rail_focus" "PASS" "「我的收藏」已获焦（state=${foc_info}, dump=${foc_xml_used}）"

  # 3. DPAD_CENTER 激活 → switchMode(MODE_FAV) → updateTabStates。判别性断言：
  #    rail_mode_selected（主判据）+ fav_content（收藏夹渲染/空态；历史时间戳
  #    残留=内容未切出判 FAIL；皆无=加载/通道异常判 UNVERIFIED，不放宽）。
  key DPAD_CENTER
  sleep 3
  dump_channel "$xml3"
  local after_rc=$? after_info
  after_info="$(_inspect_histfav_xml "$xml3")"
  local aft_h_sel aft_h_foc aft_f_sel aft_f_foc has_fav_marker has_hist_time has_login_prompt fav_cnt_in fav_cnt_out
  IFS='|' read -r aft_h_sel aft_h_foc aft_f_sel aft_f_foc has_fav_marker has_hist_time has_login_prompt fav_cnt_in fav_cnt_out <<<"$after_info"
  if [[ "$aft_f_sel" == "missing" || "$aft_h_sel" == "missing" || "$aft_f_sel" == "parse_err" ]]; then
    record_assert "rail_mode_selected" "UNVERIFIED" "切换后 dump 缺失 rail 锚点或解析失败（rc=${after_rc}, state=${after_info}, dump=${xml3}）"
    record_assert "fav_content" "UNVERIFIED" "切换后 dump 不可用，收藏内容未校验（dump=${xml3}）"
    record_assert "fav_folder_count_visible" "UNVERIFIED" "切换后 dump 不可用，收藏夹「N 个内容」计数未校验（dump=${xml3}）"
  else
    if [[ "$aft_f_sel" == "true" && "$aft_h_sel" == "false" ]]; then
      record_assert "rail_mode_selected" "PASS" "收藏模式已选中：我的收藏.selected=true 且 历史记录.selected=false（state=${after_info}, dump=${xml3}）"
    else
      record_assert "rail_mode_selected" "FAIL" "收藏模式选中态未切换：期望 我的收藏.selected=true 且 历史记录.selected=false，实际 state=${after_info}（dump=${xml3}）"
    fi
    if [[ "$has_fav_marker" == "1" ]]; then
      record_assert "fav_content" "PASS" "收藏内容区已渲染：命中收藏夹结构标记（folder_root/fav_content_host/tv_folder_title 或「暂无收藏内容」空态；state=${after_info}, dump=${xml3}）"
    elif [[ "$has_hist_time" == "1" ]]; then
      record_assert "fav_content" "FAIL" "未见收藏夹标记且历史时间戳仍残留（内容区未切出历史态；state=${after_info}, dump=${xml3}）"
    else
      record_assert "fav_content" "UNVERIFIED" "未见收藏夹标记亦无历史时间戳残留（login_prompt=${has_login_prompt}, rc=${after_rc}——加载失败/空 dump/未登录浮层均可能，无法证伪收藏渲染；state=${after_info}, dump=${xml3}）"
    fi
    # fix-histfav-sweep-count-assert (2026-12-15)：校验收藏夹「N 个内容」计数文本屏内可见性
    if [[ ! "$fav_cnt_in" =~ ^[0-9]+$ || ! "$fav_cnt_out" =~ ^[0-9]+$ ]]; then
      record_assert "fav_folder_count_visible" "UNVERIFIED" "收藏夹计数解析异常（fav_cnt_in=${fav_cnt_in}, fav_cnt_out=${fav_cnt_out}, state=${after_info}, dump=${xml3}）"
    elif [[ "$has_fav_marker" != "1" ]]; then
      record_assert "fav_folder_count_visible" "UNVERIFIED" "收藏内容未渲染（has_fav_marker=${has_fav_marker}），跳过「N 个内容」计数校验（state=${after_info}, dump=${xml3}）"
    elif (( fav_cnt_out > 0 )); then
      record_assert "fav_folder_count_visible" "FAIL" "收藏夹「N 个内容」计数存在越界节点（fav_cnt_out=${fav_cnt_out}, fav_cnt_in=${fav_cnt_in}，疑似 clipChildren 裁切缺陷回归；dump=${xml3}）"
    elif (( fav_cnt_in > 0 )); then
      record_assert "fav_folder_count_visible" "PASS" "收藏夹「N 个内容」计数在屏内可见（fav_cnt_in=${fav_cnt_in}, fav_cnt_out=${fav_cnt_out}, dump=${xml3}）"
    else
      record_assert "fav_folder_count_visible" "UNVERIFIED" "未检出「个内容」计数节点（fav_cnt_in=0, fav_cnt_out=0；可能为空态收藏夹或无夹列表，如实记录；state=${after_info}, dump=${xml3}）"
    fi
  fi

  shot "$SHOT_PATH"
  assert_activity "$PKG/.HistoryActivity" "" "收藏模式(histfav 同 Activity rail 切换)"
  assert_not_blank "$SHOT_PATH"
  assert_no_new_crash
  # fix-sweep-back-stack (2026-12-15, r2): 旧双 BACK 清理是错的——栈深只有
  # MainActivity→HistoryActivity 一层（「在追」是 MainActivity 内 tab，不入栈）；
  # HistFavBase 仅在夹内网格（inMediaLevel）拦截 BACK，文件夹列表层级 BACK 直接
  # finish 回首页。第 2 个 BACK 落在首页会触发 ExitConfirmDialog
  # （MainActivity.handleBackKeyExit），残留弹窗为独立窗口（Activity 检查看不见）、
  # 独占 dump 并吞掉下一步搜索 tap（07-home.xml 实锤：dump 只剩 取消/确定 节点）
  # → step07 假 FAIL。改单 BACK。
  key BACK
  end_step "$t0"
}

step_07() {
  local t0=$SECS_START
  begin_step 07-search-page
  ensure_home
  sleep 2
  # fix-sweep-nav：SearchActivity exported=false；真入口 = 气泡行「搜索」锚点
  # tap（服务端气泡 type 101 → SearchActivity）；锚点缺失回退遥控 SEARCH 键
  # （keycode=84，MainActivity.onKeyDown KEYCODE_SEARCH 分支）。
  local xml="$ROUND_DIR/deep/07-home.xml" entered=0
  if dump_channel "$xml" && tap_text "搜索" "$xml" 110; then
    entered=1
  fi
  if (( ! entered )); then
    log "搜索气泡锚点缺失，改用 SEARCH 键入口（keycode=84）"
    key 84
  fi
  sleep 4
  shot "$SHOT_PATH"
  assert_activity "$PKG/.SearchActivity"
  assert_not_blank "$SHOT_PATH"
  # 软键盘区域启发式：画布 1024x576 → 1920x1080 缩放 ×1.875；键盘设计区
  # x 51..297.5 / y 221..470 → 物理 x 96..558 / y 414..881（SearchActivity javadoc）
  assert_region_std "$SHOT_PATH" 90 408 565 890 "$REGION_STD_MIN" "软键盘区域有内容"
  assert_no_new_crash
  deep_text_assert "猜你想搜|热门搜索|默认排序|综合"
  key BACK
  end_step "$t0"
}

step_08() {
  local t0=$SECS_START
  begin_step 08-search-query
  ensure_home
  sleep 2
  # fix-sweep-nav：同 07——气泡「搜索」锚点 tap 优先，SEARCH 键兜底。
  local xml="$ROUND_DIR/deep/08-home.xml"
  if ! (dump_channel "$xml" && tap_text "搜索" "$xml" 110); then
    log "搜索气泡锚点缺失，改用 SEARCH 键入口（keycode=84）"
    key 84
  fi
  sleep 3
  local before="$ROUND_DIR/evidence/08-search-before.png"
  shot "$before"
  locked "adb -s '$SERIAL' shell input text 'mv'" >> "$STEP_LOG" 2>&1   # 硬件键盘字符路径
  sleep 1
  key ENTER
  sleep 10   # ≥2s 风控闸门 + 搜索网络 + 渲染
  shot "$SHOT_PATH"
  assert_activity "$PKG/.SearchActivity"
  assert_not_blank "$SHOT_PATH"
  assert_pixel_diff "$before" "$SHOT_PATH" "1.5" "搜索结果视觉变化" FAIL
  assert_no_new_crash
  end_step "$t0"
}

step_09() {
  local t0=$SECS_START
  begin_step 09-region-manage
  ensure_home
  sleep 2
  # fix-sweep-nav：RegionManageActivity exported=false；真入口 = tab 行右端
  # 「✎ 分区管理」可聚焦入口（可能在屏右外——tab 行两端不绕回，先移焦 tab 行
  # 再右滚到端），锚点核身后 DPAD_CENTER 激活进入。
  key DPAD_UP
  local i xml="$ROUND_DIR/deep/09-tabrow.xml"
  for i in $(seq 1 14); do key DPAD_RIGHT; done
  sleep 2
  if dump_channel "$xml" && grep -q "分区管理" "$xml"; then
    key DPAD_CENTER
    sleep 4
    shot "$SHOT_PATH"
    assert_activity "$PKG/.RegionManageActivity"
    assert_not_blank "$SHOT_PATH"
    assert_no_new_crash
    # 官方化口径（与 emulator-e2e step_09 同判据）：列表锚点在场 + ≥1 个 tv_region_name
    # 分类行 + 无 tv_page_title 页标题（官方页仅列表内容区）。旧「deep_text_assert 分区管理」
    # 依赖已剥离的页标题，官方化后必假 FAIL，已替换。
    local xml_reg="$ROUND_DIR/deep/09-region.xml" reg_rc=0 reg_state
    if dump_channel "$xml_reg"; then
      reg_state="$(_region_manage_state "$xml_reg")" || reg_rc=$?
      if (( reg_rc != 0 )); then
        record_assert "region_manage_list" "UNVERIFIED" "09-region dump 解析失败（state=${reg_state}；dump: $xml_reg）"
      else
        local r_root r_container r_list r_title r_rows
        IFS='|' read -r r_root r_container r_list r_title r_rows <<<"$reg_state"
        if [[ "$r_title" == "title=1" ]]; then
          record_assert "region_manage_list" "FAIL" "分区管理页残留 tv_page_title 页标题（官方页无页标题；dump: $xml_reg）"
        elif [[ "$r_root" != "root=1" || "$r_container" != "container=1" || "$r_list" != "list=1" ]]; then
          record_assert "region_manage_list" "FAIL" "09-region dump 缺官方列表锚点（${reg_state}；dump: $xml_reg）"
        elif [[ "$r_rows" == "rows=0" ]]; then
          record_assert "region_manage_list" "FAIL" "rv_region_manage 列表内无 tv_region_name 分区行（${reg_state}；dump: $xml_reg）"
        else
          record_assert "region_manage_list" "PASS" "分区列表锚点命中: region_manage_root/region_list_container/rv_region_manage，${r_rows}（无 tv_page_title 页标题；dump: $xml_reg）"
        fi
      fi
    else
      record_assert "region_manage_list" "UNVERIFIED" "09-region dump 通道不可用，分区列表锚点断言未执行"
    fi
    # ⚠️ 进入后只读：不发送任何 OK（启停/排序 tab 会持久改变首页配置，破坏幂等）
    key BACK
  else
    record_assert "nav_region_entry" "UNVERIFIED" "tab 行右滚到端后 dump 无「分区管理」锚点（dump: ${xml:-none}）"
    assert_no_new_crash
  fi
  end_step "$t0"
}

step_10() {
  local t0=$SECS_START
  begin_step 10-live-square
  ensure_home
  sleep 2
  # 官方路径（fix-sweep-live-official，与 emulator-e2e _enter_live_square 同口径）：
  # 首页顶栏「个人中心」气泡 → 我的覆盖页（官方 VIP 中心）→ VIP 卡「直播广场」
  # live_square_entry → LiveSquareActivity；旧本地硬编码顶栏「直播」气泡 P0 已移除。
  if ! enter_live_square_official 10; then
    record_assert "nav_live_entry" "UNVERIFIED" "$NAV_REASON"
    assert_no_new_crash
    end_step "$t0"
    return
  fi
  shot "$SHOT_PATH"
  assert_activity "$PKG/.LiveSquareActivity"
  assert_not_blank "$SHOT_PATH"
  assert_no_new_crash
  # 官方页锚点硬断言（与 emulator-e2e step_10 / _live_square_confirmed /
  # _live_card_center 同源码级判据，替代旧纯文案 deep_text_assert「全部推荐」）：
  # 顶栏标题 live_square_title + 左侧分组 rail live_group_rv/tv_group_name（含首组
  # 「全部推荐」）+ 右侧 live_square_body 内可点击直播卡片 card_root。
  # 页面结构锚点缺失=FAIL；卡片 0 张（空态/接口数据未就绪）如实 UNVERIFIED，不判 PASS。
  local xml="$ROUND_DIR/deep/10-livesquare.xml" ls_state="" ls_rc=0
  if ! dump_channel "$xml"; then
    record_assert "live_square_anchors" "UNVERIFIED" "直播广场 dump 通道不可用，页面锚点断言未执行"
  else
    ls_state="$(_live_square_state "$xml")" || ls_rc=$?
    local ls_ok="" ls_title="" ls_grv="" ls_body="" ls_groups="" ls_all="" ls_cards=""
    IFS='|' read -r ls_ok ls_title ls_grv ls_body ls_groups ls_all ls_cards <<< "$ls_state"
    if (( ls_rc != 0 )) || [[ "$ls_ok" != "ok" ]]; then
      record_assert "live_square_anchors" "UNVERIFIED" "10-livesquare dump 解析失败（state=${ls_state:-unavailable}；dump: $xml）"
    elif [[ "$ls_title" != "1" ]]; then
      record_assert "live_square_anchors" "FAIL" "直播广场缺少顶栏标题锚点 live_square_title（state=${ls_state}；dump: $xml）"
    elif [[ "$ls_grv" != "1" || "$ls_groups" == "0" || "$ls_all" != "1" ]]; then
      record_assert "live_square_anchors" "FAIL" "直播广场缺少分组 rail 锚点或「全部推荐」首组（live_group_rv=${ls_grv:-0} groups=${ls_groups:-0} has_all=${ls_all:-0}；dump: $xml）"
    elif [[ "$ls_body" != "1" ]]; then
      record_assert "live_square_anchors" "FAIL" "直播广场缺少卡片容器锚点 live_square_body（dump: $xml）"
    elif [[ "$ls_cards" == "0" ]]; then
      record_assert "live_square_anchors" "UNVERIFIED" "live_square_body 内无 card_root 直播卡片（空态/接口数据未就绪，不判 FAIL；dump: $xml）"
    else
      record_assert "live_square_anchors" "PASS" "直播广场官方锚点命中：live_square_title 标题 + live_group_rv 分组（${ls_groups} 组含「全部推荐」）+ live_square_body 内 ${ls_cards} 张 card_root 直播卡片（dump: $xml）"
    fi
  fi
  # 收尾清理（fix-sweep-step10-overlay-clean）：官方链路 home→我的覆盖页(MainActivity)
  # →LiveSquareActivity，单 BACK 只回到覆盖页而非首页（旧实现残留覆盖页，step11
  # 的 11-home.xml 实为覆盖页 dump）。先 BACK 退出 LiveSquare；随后受检清理：
  # 仅 dump 确认 mine_scroll/live_square_entry 覆盖页仍在时才补 BACK 关闭（避免
  # 在已干净首页盲发 BACK 误触退出确认弹窗）；收尾断言干净首页、无覆盖页/弹窗。
  key BACK
  sleep 2
  local xml_after="$ROUND_DIR/deep/10-home-after.xml" clean=0 try fg_now
  for try in 1 2 3; do
    if ! dump_channel "$xml_after"; then
      log "收尾清理: dump 通道不可用（try $try/3），无法核对当前页"
      sleep 1
      continue
    fi
    if _mine_overlay_in_xml "$xml_after"; then
      log "收尾清理: 检测到我的覆盖页残留（$xml_after）—— BACK 关闭回首页（try $try/3）"
      key BACK
      sleep 1
      continue
    fi
    if grep -qE 'resource-id="[^"]*/live_square_(title|body)"' "$xml_after" 2>/dev/null; then
      log "收尾清理: 仍在 LiveSquareActivity（$xml_after）—— BACK 退出（try $try/3）"
      key BACK
      sleep 1
      continue
    fi
    fg_now="$(fg_activity)"
    if [[ "$fg_now" == "$PKG/.MainActivity"* ]]; then
      clean=1
      break
    fi
    sleep 1
  done
  if (( ! clean )); then
    record_assert "home_clean_after" "UNVERIFIED" "step10 收尾未能确认回到干净首页（dump/前台不可确认；dump: $xml_after）"
  elif grep -q 'id/exit_cancel' "$xml_after" 2>/dev/null && grep -q 'id/exit_confirm' "$xml_after" 2>/dev/null; then
    record_assert "home_clean_after" "FAIL" "step10 收尾误触发退出确认弹窗（期望停在干净首页；dump: $xml_after）"
  else
    record_assert "home_clean_after" "PASS" "step10 收尾回到干净首页：fg=MainActivity，dump 无 mine_scroll/live_square_entry、无退出弹窗（dump: $xml_after）"
  fi
  end_step "$t0"
}

step_11() {
  local t0=$SECS_START
  begin_step 11-live-room
  ensure_home
  sleep 2
  # 官方路径同 step10：个人中心气泡 → 我的覆盖页 live_square_entry → 直播广场
  # （am start 必 Permission Denial；旧顶栏「直播」气泡已移除）。
  if ! enter_live_square_official 11; then
    record_assert "nav_live_entry" "UNVERIFIED" "$NAV_REASON"
    assert_no_new_crash
    end_step "$t0"
    return
  fi
  sleep 2
  # 到达校验必须先行（与 emulator-e2e step_11 / _live_square_confirmed 同判据）：
  # 双确认 = fg=LiveSquareActivity 或 dump 命中页面专属 resource-id
  # live_square_title/live_square_body（activity_live_square.xml 源码级锚点）。
  # 禁止用「直播广场/全部推荐」通用文案兜底——我的覆盖页/首页内容卡都可能含
  # 同名文案，未达广场时 tap 首页卡会打开 VOD PlayerActivity 被记成假 PASS。
  local xml="$ROUND_DIR/deep/11-livesquare.xml" dump_ok=0 fg_now="" confirmed=0 why=""
  if dump_channel "$xml"; then dump_ok=1; fi
  fg_now="$(fg_activity)"
  if [[ "$fg_now" == "$PKG/.LiveSquareActivity"* ]]; then
    confirmed=1; why="fg=LiveSquareActivity"
  elif (( dump_ok )) && grep -qE 'resource-id="[^"]*/live_square_(title|body)"' "$xml"; then
    confirmed=1; why="dump 页面专属锚点 live_square_title/live_square_body 命中"
  fi
  if (( ! confirmed )); then
    record_assert "nav_live_square" "UNVERIFIED" "直播广场到达未证实: fg=${fg_now:-<未知>}，dump 无页面专属锚点 live_square_title/live_square_body（dump: ${xml:-none}）——入口点击可能未生效，拒绝选卡避免误开 VOD"
    assert_no_new_crash
    end_step "$t0"
    return
  fi
  log "直播广场到达校验通过: $why"
  # 播放前 metrics 基线必须在卡片 tap/盲键（播放触发）之前采集（与 emulator-e2e
  # step_11 同序；修复旧实现把基线放在引导 tap 之后的不一致）。进入直播广场属导航
  # 不算触发；基线失败原因已写入证据文件，播放解码证据将如实 UNVERIFIED。
  local pre="$ROUND_DIR/evidence/11-metrics-pre.txt"
  metrics_snapshot_to "$pre" || true
  # dump 引导优先：live_square_body 子树内首个 clickable card_root（源码级锚点，
  # 仅直播广场页存在该容器；旧全树「cx>500 且 y1>150 可点击文本节点」启发式会跳过
  # 首卡且可能误选非卡节点）。不可用/找不到卡片 → 回退盲键 DOWN×3+CENTER。
  local entered=0 b="" cx="" cy=""
  if (( dump_ok )); then
    b="$(_live_square_first_card_center "$xml" || true)"
    if [[ -n "$b" ]]; then
      read -r cx cy <<< "$b"
      log "引导 tap 直播卡片 ($cx,$cy)"
      tap "$cx" "$cy"
      entered=1
    else
      log "dump 中 live_square_body 无 card_root 可点击卡片，回退盲键路径"
    fi
  else
    log "dump 通道不可用，回退盲键路径"
  fi
  if (( ! entered )); then
    key DPAD_DOWN; key DPAD_DOWN; key DPAD_DOWN
    key DPAD_CENTER
  elif ! wait_player_activity 8; then
    # 首次卡片 tap 未达 → re-dump 重选卡重试一次（与 emulator-e2e step_11 同语义；
    # tap 直播卡只会打开播放器，无红线风险）
    log "首次卡片 tap 后仍未达 PlayerActivity——re-dump 重选卡再试一次"
    local xml_retry="$ROUND_DIR/deep/11-retry.xml" b2="" cx2="" cy2=""
    if dump_channel "$xml_retry"; then
      b2="$(_live_square_first_card_center "$xml_retry" || true)"
      if [[ -n "$b2" ]]; then
        read -r cx2 cy2 <<< "$b2"
        log "重试 tap 直播卡片 ($cx2,$cy2)"
        tap "$cx2" "$cy2"
      else
        log "重试 dump 未找到直播卡片，放弃重试"
      fi
    else
      log "重试 dump 通道不可用，放弃重试"
    fi
  fi
  # 起播等待（fix-sweep-live-ready-wait）：旧实现固定 sleep 15 后单次抓树/判定，
  # 慢网或起播未完成会把 loading 态误判 FAIL（emulator README H4：loading 态→
  # UNVERIFIED/重试，FAIL 仅限已加载后的异常）。改为有界轮询（每 3s 抓一次
  # PlayerActivity 视图树，总等待上限 SWEEP_LIVE_READY_WAIT 默认 30s）直到播放态
  # 就绪；超时仍 loading/缓冲 → UNVERIFIED（文案记实际 elapsed），绝不假 PASS / 假 FAIL。
  local vtree="$ROUND_DIR/deep/11-live-viewtree.txt" vtree_menu="$ROUND_DIR/deep/11-live-menu-viewtree.txt"
  local vstate="unavailable" vrc=1
  local st_ok="" st_info="" st_title="" st_loading="" st_center="" st_paused="" st_bottom="" st_mset="" st_iset="" st_lsq="" st_dmk="" st_mqual="" st_mphone="" st_lerr=""
  local live_start live_deadline live_elapsed
  live_start=$(date +%s)
  live_deadline=$(( live_start + LIVE_READY_WAIT ))
  while :; do
    vstate="unavailable"; vrc=1; st_ok=""
    if tvhier_player_dump "$vtree"; then
      vrc=0
      vstate="$(_tvhier_live_state "$vtree")" || vrc=$?
      IFS='|' read -r st_ok st_info st_title st_loading st_center st_paused st_bottom st_mset st_iset st_lsq st_dmk st_mqual st_mphone st_lerr <<< "$vstate"
    fi
    if [[ "$st_ok" == "ok" && "$st_info" == "1" && "$st_title" == "1" && "$st_loading" == "0" && "$st_center" == "0" && "$st_paused" == "0" ]]; then
      break
    fi
    # 早退仅限：显式错误/受限态；或已加载完成（loading/center 均不可见）后的异常/
    # 暂停态。loading_scrim/center_state 仍可见时（即使 iv_pause_center 伴随为 1）
    # 必须继续轮询到 deadline——初载期 paused 位可为 1，旧实现据此早退会漏掉随后
    # 的起播就绪而被误记 UNVERIFIED。
    if [[ "$st_ok" == "ok" && "$st_lerr" == "1" ]]; then
      break
    fi
    if [[ "$st_ok" == "ok" && "$st_paused" == "1" && "$st_loading" == "0" && "$st_center" == "0" ]]; then
      break
    fi
    (( $(date +%s) >= live_deadline )) && break
    sleep 3
  done
  live_elapsed=$(( $(date +%s) - live_start ))
  log "直播起播有界等待结束：已耗时 ${live_elapsed}s（上限 ${LIVE_READY_WAIT}s；state=${vstate:-unavailable}）"
  shot "$SHOT_PATH"   # 仅留档：播放中 screencap 全黑（HWC 保护面），不作断言
  assert_activity "$PKG/.PlayerActivity" "$PKG/.LiveSquareActivity" "直播间"
  # fix-sweep-metrics-settle (2026-12-15 验收轮)：旧顺序在播放器关闭前读 metrics，
  # 结构上早于结算（记录在会话关闭后才入 dumpsys）——改为清理退出后等待结算再读。
  local was_player=0
  if [[ "$(fg_activity)" == "$PKG/.PlayerActivity"* ]]; then was_player=1; fi
  # 直播态官方 View 层断言（与 tv-verify-006 #11/#12 同口径；播放期 uiautomator
  # 对 PlayerActivity View 层结构性失明，改用 dumpsys activity top 视图树）：
  # ① 播放态：live_info_block/tvLiveTitle 可见（直播信息已加载）、loading_scrim/
  #    center_state/iv_pause_center 均不可见（无加载/错误、未暂停=播放中）；
  #    有界等待后仍 loading/缓冲（loading_scrim/center_state 可见且无显式错误）
  #    → UNVERIFIED（H4 口径）；显式错误/受限态或已加载后的信息块异常 → FAIL。
  # ② DPAD_DOWN 唤出底栏：bottom_bar 可见，官方直播底栏无设置项——
  #    btn_menu_settings/btn_icon_settings 不可见（GONE/0 bounds）；PASS 必须包含
  #    官方直播底栏必要可见项 btn_menu_live_square/btn_menu_danmaku/
  #    btn_menu_quality/btn_menu_watch_phone。
  #    （btn_icon_comment/btn_icon_chatlist 已从 activity_player.xml 彻底删除、
  #    资源层无定义——不作为恒 0 空断言。）
  if (( was_player )); then
    if [[ "$st_ok" != "ok" ]]; then
      record_assert "live_playback_state" "UNVERIFIED" "直播播放态视图树不可用（解析=${vstate:-unavailable}, rc=${vrc}，有界等待已耗时 ${live_elapsed}s（上限 ${LIVE_READY_WAIT}s）；树: $vtree）"
    elif [[ "$st_lerr" == "1" ]]; then
      record_assert "live_playback_state" "FAIL" "直播播放态异常：显式错误/受限态可见（state_err=${st_lerr:-?}；view-hierarchy: $vtree）"
    elif [[ "$st_info" == "1" && "$st_title" == "1" && "$st_loading" == "0" && "$st_center" == "0" && "$st_paused" == "0" ]]; then
      record_assert "live_playback_state" "PASS" "直播播放态正常：live_info_block/tvLiveTitle 可见（直播信息已加载），loading_scrim/center_state/iv_pause_center 均不可见（无加载/错误、未暂停=播放中；view-hierarchy: $vtree）"
    elif [[ "$st_loading" == "1" || "$st_center" == "1" ]]; then
      record_assert "live_playback_state" "UNVERIFIED" "有界等待已耗时 ${live_elapsed}s（上限 ${LIVE_READY_WAIT}s）后仍处于加载/缓冲态：loading_scrim=${st_loading:-?} center_state=${st_center:-?} iv_pause_center=${st_paused:-?}（H4：loading 态→UNVERIFIED，不判 FAIL；view-hierarchy: $vtree）"
    else
      record_assert "live_playback_state" "FAIL" "直播播放态异常：live_info_block=${st_info:-?} tvLiveTitle=${st_title:-?} loading_scrim=${st_loading:-?} center_state=${st_center:-?} iv_pause_center=${st_paused:-?}（期望信息块可见且 loading/center/pause 不可见；view-hierarchy: $vtree）"
    fi
    local mstate="unavailable" mrc=1 m_ok="" m_info="" m_title="" m_loading="" m_center="" m_paused="" m_bottom="" m_mset="" m_iset="" m_lsq="" m_dmk="" m_mqual="" m_mphone="" m_lerr="" attempt=0
    for attempt in 1 2; do
      mstate="unavailable"; mrc=1; m_ok=""; m_info=""; m_title=""; m_loading=""; m_center=""; m_paused=""
      m_bottom=""; m_mset=""; m_iset=""; m_lsq=""; m_dmk=""; m_mqual=""; m_mphone=""; m_lerr=""
      key DPAD_DOWN
      if tvhier_player_dump "$vtree_menu"; then
        mrc=0
        mstate="$(_tvhier_live_state "$vtree_menu")" || mrc=$?
        IFS='|' read -r m_ok m_info m_title m_loading m_center m_paused m_bottom m_mset m_iset m_lsq m_dmk m_mqual m_mphone m_lerr <<< "$mstate"
      fi
      if [[ "$m_ok" == "ok" && "$m_bottom" == "1" ]]; then break; fi
    done
    if [[ "$m_ok" != "ok" ]]; then
      record_assert "live_bottom_bar_official" "UNVERIFIED" "直播底栏视图树不可用（解析=${mstate:-unavailable}, rc=${mrc}；树: $vtree_menu）"
    elif [[ "$m_bottom" != "1" ]]; then
      record_assert "live_bottom_bar_official" "UNVERIFIED" "DPAD_DOWN 后 bottom_bar 未捕获（2 次尝试，疑错过 3s 自动隐藏窗；树: $vtree_menu）"
    elif [[ "$m_mset" == "1" || "$m_iset" == "1" ]]; then
      record_assert "live_bottom_bar_official" "FAIL" "直播底栏残留点播/非官方项：btn_menu_settings=${m_mset} btn_icon_settings=${m_iset}（官方直播底栏无设置；树: $vtree_menu）"
    elif [[ "$m_lsq" != "1" || "$m_dmk" != "1" || "$m_mqual" != "1" || "$m_mphone" != "1" ]]; then
      record_assert "live_bottom_bar_official" "FAIL" "直播底栏缺少官方直播必要可见项：btn_menu_live_square=${m_lsq} btn_menu_danmaku=${m_dmk} btn_menu_quality=${m_mqual} btn_menu_watch_phone=${m_mphone}（期望均 VISIBLE；树: $vtree_menu）"
    else
      record_assert "live_bottom_bar_official" "PASS" "直播底栏官方化：bottom_bar=VISIBLE；btn_menu_settings/btn_icon_settings 不可见（GONE/0 bounds）；官方直播底栏可见项 btn_menu_live_square/btn_menu_danmaku/btn_menu_quality/btn_menu_watch_phone 均 VISIBLE（树: $vtree_menu）"
    fi
  else
    record_assert "live_playback_state" "UNVERIFIED" "activity 门控未通过（未达 PlayerActivity）——直播播放态视图树未采集（避免非播放器页误判）"
    record_assert "live_bottom_bar_official" "UNVERIFIED" "activity 门控未通过（未达 PlayerActivity）——直播底栏视图树未采集（避免非播放器页误判）"
  fi
  if (( LOGCAT_OK == 1 )); then
    logcat_slice "$ROUND_DIR/evidence/11-live-slice.log" "BiliTV|ExoPlayer|MediaCodec|live" 200
  fi
  assert_no_new_crash
  key BACK; key BACK   # 清理（播放器首按 BACK 为提示语义，双按退出）
  sleep 6
  if (( was_player )); then
    assert_playback_metrics "直播解码会话" "$pre"
  fi
  ensure_home
  end_step "$t0"
}

step_12() {
  local t0=$SECS_START
  begin_step 12-player-vod
  cold_home
  sleep 8   # 首页数据就绪（首卡存在才可播）
  local pre="$ROUND_DIR/evidence/12-metrics-pre.txt"
  metrics_snapshot_to "$pre" || true   # 播放前基线（cold launch 后的同一进程）
  key DPAD_CENTER    # 初始焦点=内容区首卡 → playVideo
  sleep "$PLAYER_WAIT"   # view→cid→playurl→DASH（风控闸门+网络）
  shot "$SHOT_PATH"   # 仅留档：播放中 screencap 全黑（HWC 保护面），不作断言
  assert_activity "$PKG/.PlayerActivity" "" "播放器"
  # 播放态断言不依赖截图（该固件播放中恒黑）：解码证据=media.metrics 新增记录；
  # 运动 diff 判据在本机永远为 0（全黑帧），已废弃。
  # fix-sweep-metrics-settle (2026-12-15 验收轮)：同 step_11——清理退出播放器、
  # 等待结算后再读解码证据（旧顺序读于关闭前，结构上早于结算）。
  local was_player=0
  if [[ "$(fg_activity)" == "$PKG/.PlayerActivity"* ]]; then was_player=1; fi
  if (( LOGCAT_OK == 1 )); then
    logcat_slice "$ROUND_DIR/evidence/12-player-slice.log" "BiliTV.Player|ExoPlayer|MediaCodec|4003|decod|error" 300
  fi
  assert_no_new_crash
  key BACK; key BACK   # 清理
  sleep 6
  if (( was_player )); then
    assert_playback_metrics "VOD解码会话" "$pre"
  fi
  ensure_home
  end_step "$t0"
}

step_13() {
  local t0=$SECS_START
  begin_step 13-player-menu
  cold_home
  sleep 8
  key DPAD_CENTER
  sleep 20
  assert_activity "$PKG/.PlayerActivity"
  # fix-sweep-viewtree：控制条隐藏时 DOWN 唤出底栏（3s 自动隐藏）；立即抓
  # dumpsys activity top 视图树验证 bottom_bar 与菜单按钮可见（取两次机会，
  # 仅当 dump 捕获恰好越过自动隐藏窗时补按一次 DOWN）。
  local vtree="$ROUND_DIR/deep/13-viewtree.txt" hier_ok=0 attempt
  for attempt in 1 2; do
    key DPAD_DOWN
    if tvhier_player_dump "$vtree" \
       && python3 "$TVE/tvhier.py" "$vtree" player-visible \
            bottom_bar btn_menu_quality btn_menu_speed btn_menu_settings >>"$STEP_LOG" 2>&1; then
      hier_ok=1
      break
    fi
  done
  shot "$SHOT_PATH"   # 仅留档：播放中 screencap 全黑，不作断言
  # 硬断言（View 层，不依赖截图）：控制条唤出后 dump 文案必含菜单项
  local xml="$ROUND_DIR/deep/13-menu.xml" t miss=() ntext=0
  if (( hier_ok == 1 )); then
    record_assert "menu_items" "PASS" "view-hierarchy 替代通道（uiautomator 播放期失明；dumpsys activity top）：bottom_bar + btn_menu_quality/btn_menu_speed/btn_menu_settings 均 VISIBLE 非零 bounds（树: $vtree）"
  elif dump_channel "$xml"; then
    for t in 清晰度 倍速 设置; do
      grep -q -- "$t" "$xml" || miss+=("$t")
    done
    # fix-sweep-player-dump-blind (2026-12-15 验收轮)：本固件播放期间 uiautomator dump
    # 对播放器 View 层结构性不可达——级联帧 ui-cascade-01.xml / ui-at-failure.xml 与本轮
    # 13-menu.xml 均 0 文本节点，verify_fallback 三态实测「bottom_bar 本固件 dump 不可达」。
    # dump 0 可见文本时无法区分「菜单未唤出」与「通道失明」，不得在失明探针上出 FAIL；
    # 仅当 dump 有可见文本而菜单文案缺失才判 FAIL（通道有可见性、菜单确实缺席）。
    # 检测力不降：通道可见的任何场景仍照旧 PASS/FAIL。
    ntext="$(python3 -c 'import re,sys; xml=open(sys.argv[1],encoding="utf-8").read(); print(sum(1 for n in re.findall(r"<node[^>]*>",xml) if re.search(r"text=\"[^\"]+\"",n) or re.search(r"content-desc=\"[^\"]+\"",n)))' "$xml" 2>/dev/null || echo 0)"
    if (( ${#miss[@]} == 0 )); then
      record_assert "menu_items" "PASS" "控制条菜单文案全命中: 清晰度|倍速|设置（dump: $xml）"
    elif (( ntext > 0 )); then
      record_assert "menu_items" "FAIL" "dump 有 ${ntext} 个可见文本节点但控制条菜单文案缺失: ${miss[*]}（通道有可见性，菜单确实未唤出；dump: $xml）"
    else
      record_assert "menu_items" "UNVERIFIED" "播放期间 dump 对本固件播放器 UI 结构性失明（0 文本节点；级联帧/三态实测交叉验证）——无法区分「菜单未唤出」与「通道失明」，不下 FAIL（dump: $xml）"
    fi
  else
    record_assert "menu_items" "UNVERIFIED" "dump 通道不可用，控制条文案断言未执行"
  fi
  assert_no_new_crash
  key BACK; key BACK
  ensure_home
  end_step "$t0"
}

step_14() {
  local t0=$SECS_START
  begin_step 14-player-settings-panel
  cold_home
  sleep 8
  key DPAD_CENTER
  sleep 20
  assert_activity "$PKG/.PlayerActivity"
  # fix-sweep-viewtree：菜单隐藏态先抓视图树，解析 row2 可见项中「设置」序号
  # （btn_menu_follow 等 GONE 项按内容型自动跳过）；再单次 adb shell 连发
  # DOWN(showMenu→焦点 seekBar) → DOWN(row1) → DOWN(row2 首项) → RIGHT×N →
  # CENTER → 打开设置面板；最后用视图树断言 PlayerSettingsPanel 可见。全程
  # 不依赖播放期失明的 uiautomator dump。
  local pre_tree="$ROUND_DIR/deep/14-menu-pre-viewtree.txt" tree2="$ROUND_DIR/deep/14-panel-viewtree.txt" nright=-1 hier_done=0 ri seq
  if tvhier_player_dump "$pre_tree"; then
    nright="$(python3 "$TVE/tvhier.py" "$pre_tree" row2-right-count 2>/dev/null || echo -1)"
  fi
  if [[ "$nright" =~ ^[0-9]+$ ]] && (( nright >= 0 )); then
    seq="input keyevent 20; sleep 0.15; input keyevent 20; sleep 0.15; input keyevent 20"
    for ((ri = 0; ri < nright; ri++)); do
      seq+="; sleep 0.15; input keyevent 22"
    done
    seq+="; sleep 0.15; input keyevent 23; sleep 1.5"
    log "view-hierarchy 导航：showMenu→row1→row2 首项→RIGHT×${nright}→CENTER（设置）"
    locked "adb -s '$SERIAL' shell '$seq'" >>"$STEP_LOG" 2>&1 || true
    shot "$SHOT_PATH"   # 仅留档：播放中 screencap 全黑，不作断言
    if tvhier_player_dump "$tree2" && hier_msg="$(python3 "$TVE/tvhier.py" "$tree2" panel-settings 2>&1)"; then
      record_assert "settings_panel" "PASS" "view-hierarchy 替代通道（uiautomator 播放期失明；dumpsys activity top）：${hier_msg}（树: $tree2）"
    else
      record_assert "settings_panel" "FAIL" "view-hierarchy 导航（RIGHT×${nright}→CENTER）后 PlayerSettingsPanel 不可见（树: $tree2；pre: $pre_tree）"
    fi
    hier_done=1
  fi
  if (( hier_done == 0 )); then
    key DPAD_DOWN        # 视图树解析失败时的旧路径：唤出控制条
    sleep 2
    shot "$SHOT_PATH"   # 仅留档：播放中 screencap 全黑，不作断言
  # dump 引导 tap「设置」菜单项 → 面板行硬断言（View 层文案，不依赖截图；
  # 菜单项焦点位置不确定，盲键路径不可靠，故必须走引导 tap）
  local xml="$ROUND_DIR/deep/14-menu.xml" bounds cx cy
  if dump_channel "$xml"; then
    bounds="$(deep_bounds_of_text "$xml" "设置" || true)"
    if [[ -n "$bounds" ]]; then
      read -r x1 y1 x2 y2 <<< "$bounds"
      cx=$(( (x1 + x2) / 2 )); cy=$(( (y1 + y2) / 2 ))
      log "引导 tap 设置项 ($cx,$cy)"
      tap "$cx" "$cy"
      sleep 2
      shot "$SHOT_PATH"
      local xml2="$ROUND_DIR/deep/14-panel.xml"
      if dump_channel "$xml2"; then
        local t miss=() extra=()
        # 官方 5 行（G-07，与 PlayerSettingsPanel 行序/文案同口径）：按 text 属性精确匹配，
        # 避免值文案（主线路等）或标题整段文案里的同名子串造成假命中/假缺失。
        for t in 播放方式 弹幕设置 线路 '全屏长按【OK】效果' 更多; do
          grep -q -- "text=\"$t\"" "$xml2" || miss+=("$t")
        done
        # P0 已移除的多余「自动播放」行：出现即 FAIL。
        for t in 自动播放; do
          grep -q -- "text=\"$t\"" "$xml2" && extra+=("$t")
        done
        if (( ${#miss[@]} == 0 && ${#extra[@]} == 0 )); then
          record_assert "settings_panel" "PASS" "设置面板官方 5 行命中（播放方式/弹幕设置/线路/全屏长按【OK】效果/更多，无自动播放；dump: $xml2）"
        else
          record_assert "settings_panel" "FAIL" "面板行不符（缺失: ${miss[*]:-无}；多余: ${extra[*]:-无}）（dump: $xml2）"
        fi
      else
        record_assert "settings_panel" "UNVERIFIED" "面板 dump 通道不可用"
      fi
    else
      record_assert "settings_panel" "UNVERIFIED" "dump 中未找到「设置」菜单项（bounds 缺失），引导 tap 未执行——与 step 13 同根因：播放期间 dump 对本固件播放器 UI 结构性失明（0 文本节点），引导 tap 通道不可用"
    fi
  else
    record_assert "settings_panel" "UNVERIFIED" "菜单 dump 通道不可用"
  fi
  fi
  assert_no_new_crash
  key BACK; key BACK; key BACK
  ensure_home
  end_step "$t0"
}

step_15() {
  local t0=$SECS_START
  begin_step 15-about-page
  ensure_home
  # 官方化口径（与 emulator-e2e step_15 同判据）：我的覆盖页 = 官方 VIP 中心（page_account.xml），
  # 无「常用功能」区块与「关于我们」入口（自研入口已移除；AboutActivity 旧「检查更新」按钮
  # btn_about_update 亦已随官方化剥离）→ AboutActivity 当前无官方 UI 导航路径。
  # 显式 UNVERIFIED，不伪造导航/断言。
  record_assert "nav_about_entry" "UNVERIFIED" "官方 VIP 中心页无「关于我们」入口（自研常用功能区块已移除）——AboutActivity 当前无官方 UI 导航路径（未执行页面断言）"
  assert_no_new_crash
  end_step "$t0"
}

step_16() {
  local t0=$SECS_START
  begin_step 16-legal-agreement
  ensure_home
  # 官方化口径（与 emulator-e2e step_16 同判据）：我的覆盖页 = 官方 VIP 中心（page_account.xml），
  # 无「常用功能」区块与「用户协议」入口（自研入口已移除）→ LegalTextActivity 当前无官方
  # UI 导航路径。显式 UNVERIFIED，不伪造导航/断言。
  record_assert "nav_agreement_entry" "UNVERIFIED" "官方 VIP 中心页无「用户协议」入口（自研常用功能区块已移除）——LegalTextActivity 当前无官方 UI 导航路径（未执行页面断言）"
  assert_no_new_crash
  end_step "$t0"
}

step_17() {
  local t0=$SECS_START
  begin_step 17-exit-dialog
  cold_home
  sleep 6
  local a="$ROUND_DIR/evidence/17-dialog-a.png"
  shot "$a"
  key BACK           # 首页 BACK → ExitConfirmDialog（独立窗口，Activity 不变）
  sleep 2
  shot "$SHOT_PATH"
  assert_activity "$PKG/.MainActivity"
  assert_pixel_diff "$a" "$SHOT_PATH" "$DIFF_PAGE" "退出弹窗出现" FAIL
  assert_not_blank "$SHOT_PATH"
  assert_no_new_crash
  deep_text_assert "取消|确定"
  # ⚠️ 绝不发送 OK（确定=退出 App；弹窗默认焦点在「取消」安全侧）
  key BACK           # 关闭弹窗
  end_step "$t0"
}

# ---------------------------------------------------------------- 主流程
SECS_START=$(date +%s)
ROUND_FAILED=0
APP_VERSION=""
# 证据通道状态（00 步探测后生效）
LOGCAT_OK=0            # logcat 阳性对照通过才为 1（tcl_m7642 固件实测阻断）
CRASH_CHANNEL_OK=1     # tvcrash/dropbox 通道可用
CRASH_BASELINE_N=-1    # dropbox 目标包条目基线

# 00-setup 总是执行（基线/冷启动是后续步骤前提）；--only 非 00 时也补跑 setup
setup_needed=1
for id in "${RUN_IDS[@]}"; do [[ "$id" == "00" ]] && setup_needed=0; done
if (( setup_needed )); then
  RUN_IDS=("00" "${RUN_IDS[@]}")
fi

run_step_by_id() {
  case "$1" in
    00) step_00 ;; 01) step_01 ;; 02) step_02 ;; 03) step_03 ;;
    04) step_04 ;; 05) step_05 ;; 06) step_06 ;; 07) step_07 ;;
    08) step_08 ;; 09) step_09 ;; 10) step_10 ;; 11) step_11 ;;
    12) step_12 ;; 13) step_13 ;; 14) step_14 ;; 15) step_15 ;;
    16) step_16 ;; 17) step_17 ;;
    *) echo "ERROR: 未实现步骤 $1" >&2; return 1 ;;
  esac
}

log "计划步骤: ${RUN_IDS[*]}  deep=$DEEP  serial=$SERIAL"
CONTAMINATED=0
ABORT_STEP=""
ABORT_PHASE="pre"
for id in "${RUN_IDS[@]}"; do
  # 前台污染守卫：每步开始前校验（00 除外——00 的职责就是冷启动本 App 拉前台，
  # 轮次开始前第三方 App 在前台是正常状态，不是污染）。
  if [[ "$id" != "00" ]] && (( CONTAMINATED == 0 )); then
    if ! guard_foreground "$id"; then
      CONTAMINATED=1
      ABORT_STEP="$id"
      ABORT_PHASE="pre"
      break
    fi
  fi
  run_step_by_id "$id"
  if (( ROUND_FAILED )); then
    log "轮次中止：00-setup 失败（设备/启动问题），后续步骤未执行"
    break
  fi
  # fix-sweep-guard2 (2026-12-15, r2): 步后复检——边界校验只能抓「步开始前」的
  # 抢占；实测（acceptance-20261215-152354 步 02）步中抢占会让该步断言把环境
  # 噪声记成 App FAIL。步结束立即复验前台：非本 App → 该步结果仅供参考，整轮
  # 标污染中止。
  if [[ "$id" != "00" ]] && (( CONTAMINATED == 0 )); then
    if ! guard_foreground "$id" "步后复检"; then
      CONTAMINATED=1
      ABORT_STEP="$id"
      ABORT_PHASE="post"
      break
    fi
  fi
done

# 污染中止：不执行 ensure_home（不反抢——电视还给用户），不打印 SUMMARY 行
#（防被解析成正常轮次结论）；ROUND_STATUS 标记 + 退出码 6 供调用方
#（acceptance.sh 阶段 5）识别。已跑步骤的部分结果仍保留在汇总中（仅供参考）。
if (( CONTAMINATED == 1 )); then
  {
    echo "INVALID_CONTAMINATED"
    if [[ "$ABORT_PHASE" == "post" ]]; then
      echo "contaminated_during_step=$ABORT_STEP"
    else
      echo "aborted_before_step=$ABORT_STEP"
    fi
    echo "detail=$ROUND_DIR/evidence/contamination-guard.txt"
  } > "$ROUND_DIR/ROUND_STATUS"
  if [[ "$ABORT_PHASE" == "post" ]]; then
    log "轮次状态: INVALID_CONTAMINATED（步骤 $ABORT_STEP 执行期间被抢占；该步结果仅供参考）"
  else
    log "轮次状态: INVALID_CONTAMINATED（步骤 $ABORT_STEP 开始前中止；已跑部分结果仅供参考）"
  fi
  python3 "$SELF_DIR/build_summary.py" "$ROUND_DIR" "$ROUND_NAME" "$SERIAL" "$APP_VERSION" "$DEEP" "$SECS_START" "$(date +%s)" \
    >> "$ROUND_DIR/logs/final.log" 2>&1 || true
  printf 'ROUND_STATUS\tround=%s\tstatus=INVALID_CONTAMINATED\tstep=%s\n' \
    "$ROUND_NAME" "$ABORT_STEP"
  exit 6
fi

# 轮次收尾：恢复干净状态（回首页冷启动）
ensure_home >> "$ROUND_DIR/logs/final.log" 2>&1 || true

# 汇总
python3 "$SELF_DIR/build_summary.py" "$ROUND_DIR" "$ROUND_NAME" "$SERIAL" "$APP_VERSION" "$DEEP" "$SECS_START" "$(date +%s)"
log "汇总: $ROUND_DIR/summary.tsv / summary.json"

# 总判定行
total_pass=$(cut -f6 "$META_TSV" | grep -cx 'PASS' || true)
total_fail=$(cut -f6 "$META_TSV" | grep -cx 'FAIL' || true)
total_unv=$(cut -f6 "$META_TSV" | grep -cx 'UNVERIFIED' || true)
printf 'SUMMARY\tround=%s\tsteps=%s\tPASS=%s\tFAIL=%s\tUNVERIFIED=%s\n' \
  "$ROUND_NAME" "$(wc -l < "$META_TSV" | tr -d ' ')" "$total_pass" "$total_fail" "$total_unv"
(( ROUND_FAILED )) && exit 1
exit 0
