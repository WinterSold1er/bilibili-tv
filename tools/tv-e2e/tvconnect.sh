#!/usr/bin/env bash
# tvconnect.sh — 恢复真实电视（TCL tcl_m7642）的 adb 通道。
#
# 通道路径（历史验证过的唯一路径）：
#   本机 --ssh--> weather 跳板机（Tailscale，位于电视所在 192.168.15.0/24 网段）
#        ssh -L 本地隧道 --> 127.0.0.1:15555 --> 192.168.15.126:5555（电视 adbd）
#   adb serial = 127.0.0.1:15555
#
# 用法:
#   tools/tv-e2e/tvconnect.sh                 # 检查/复用或重建隧道 + connect + 等待 device
#   tools/tv-e2e/tvconnect.sh --rebuild-tunnel  # 强制重建隧道（疑似半开死隧道时）
#
# 环境变量:
#   TV_JUMP_HOST        ssh 跳板别名（默认 weather，见 ~/.ssh/config）
#   TV_TARGET_HOST      电视 IP（默认 192.168.15.126）
#   TV_TARGET_PORT      电视 adbd 端口（默认 5555）
#   TV_TUNNEL_PORT      本地隧道端口（默认 15555）
#   TV_ADB_SERIAL       最终 adb serial（默认 127.0.0.1:${TV_TUNNEL_PORT}）
#   TV_CONNECT_TIMEOUT  每阶段等待 device 状态的秒数（默认 45）
#
# 退出码: 0=通道已恢复（adb state=device）；1=恢复失败（附诊断证据链）；2=参数/环境错误
#
# ⚠ 实测坑（2026-12-13 排查结论，详见 README「通道恢复」小节）：
#   1. 本机 clash-meta TUN（接口 Meta，fake-ip 模式）经策略路由劫持了
#      192.168.15.0/24：从本机 ping 该 IP 会得到 0.3ms 的本地假应答，
#      TCP 5555 握手也在本地完成（tcpdump 实证：应答在 TUN 内生成，
#      物理网卡零真实报文），但 adb 协议数据永远不通。
#      => 禁止用本机 ping/TCP 电视 IP 的结果判断电视可达性；只有 adb
#         state（经隧道）才是有效判据。
#   2. 禁止向电视发送 keyevent 26（POWER）：待机即切断网络 adb 且远程
#      无法唤醒（README 已知坑 8）。本脚本只建通道，绝不发任何键。
#   3. 禁止 adb kill-server（会连带打断 redroid 容器隧道）；不触碰
#      emulator-5554 / emulator-5556。
#   4. 本脚本不执行任何设备操作（无 UI/按键影响），故无需 tvlock 包裹；
#      但恢复成功后的设备操作仍必须经 tools/tv-e2e/tvlock.sh。

set -uo pipefail

JUMP="${TV_JUMP_HOST:-weather}"
TV_HOST="${TV_TARGET_HOST:-192.168.15.126}"
TV_PORT="${TV_TARGET_PORT:-5555}"
LPORT="${TV_TUNNEL_PORT:-15555}"
SERIAL="${TV_ADB_SERIAL:-127.0.0.1:${LPORT}}"
WAIT="${TV_CONNECT_TIMEOUT:-45}"
REBUILD=0

case "${1:-}" in
  --rebuild-tunnel) REBUILD=1 ;;
  "") ;;
  *) echo "[tvconnect] 未知参数: $1（可用: --rebuild-tunnel）" >&2; exit 2 ;;
esac

log() { echo "[tvconnect] $*"; }
diag() { echo "[tvconnect][诊断] $*" >&2; }

# ---------- 基础探测 ----------

jump_hostname() { ssh -G "$JUMP" 2>/dev/null | awk '$1=="hostname"{print $2; exit}'; }

port_open() {
  # 本地隧道端口是否可连（ss 优先，缺失时退回 /dev/tcp）
  if command -v ss >/dev/null 2>&1; then
    ss -ltn "sport = :${LPORT}" 2>/dev/null | grep -q LISTEN && return 0
    return 1
  fi
  timeout 1 bash -c "exec 3<>/dev/tcp/127.0.0.1/${LPORT}" 2>/dev/null
}

tunnel_pids() { pgrep -f -- "-L ${LPORT}:${TV_HOST}:${TV_PORT}" 2>/dev/null || true; }

kill_tunnel() {
  local pids
  pids="$(tunnel_pids)"
  if [[ -n "$pids" ]]; then
    log "杀掉旧隧道进程: $(echo "$pids" | tr '\n' ' ')"
    # shellcheck disable=SC2086
    kill $pids 2>/dev/null || true
    sleep 1
  fi
}

adb_state_of() { adb devices 2>/dev/null | awk -v s="$SERIAL" '$1==s{print $2; exit}'; }

# ---------- 步骤 0：环境检查 ----------

command -v adb >/dev/null 2>&1 || { diag "找不到 adb"; exit 2; }
command -v ssh >/dev/null 2>&1 || { diag "找不到 ssh"; exit 2; }

# 清理本机直连电视 IP 产生的假 offline 条目（被 clash-meta TUN 劫持的
# 直连永远不会通；disconnect 只影响该 serial，不触碰其他设备）。
direct_state="$(adb devices 2>/dev/null | awk -v s="${TV_HOST}:${TV_PORT}" '$1==s{print $2; exit}')"
if [[ "$direct_state" == "offline" ]]; then
  log "发现被 TUN 劫持的直连假条目 ${TV_HOST}:${TV_PORT} (offline)——disconnect 清理"
  adb disconnect "${TV_HOST}:${TV_PORT}" >/dev/null 2>&1 || true
fi

# ---------- 步骤 1：跳板机可达性（fail fast） ----------

check_jump() {
  # 仅返回 ssh 的输出与 rc，不打日志（调用方负责捕获，避免污染输出）
  ssh -o BatchMode=yes -o ConnectTimeout=8 "$JUMP" true 2>&1
}

diag_jump_down() {
  local jh ssh_out
  jh="$(jump_hostname)"
  ssh_out="$1"
  diag "跳板机 ${JUMP} 不可达。证据链："
  diag "  1) ssh 输出: ${ssh_out}"
  if command -v tailscale >/dev/null 2>&1 && [[ -n "$jh" ]]; then
    diag "  2) tailscale status 中该节点："
    tailscale status 2>/dev/null | grep -F "$jh" | sed 's/^/       /' >&2 || \
      diag "       （tailscale status 未列出 ${jh}）"
  fi
  diag "  3) 本机到 ${TV_HOST} 无直连路由，且 clash-meta TUN 对该网段的"
  diag "     ping/TCP 应答均为本地伪造（README「通道恢复」有 tcpdump 实证），"
  diag "     不能作为电视可达的依据。"
  diag "结论：需现场唤醒/开机 weather 跳板机（Windows 睡眠是常见原因）。"
  diag "      恢复后重跑: tools/tv-e2e/tvconnect.sh"
}

log "检查跳板机 ${JUMP} (HostName=$(jump_hostname)) ssh 可达性..."
jump_out="$(check_jump)"; jump_rc=$?
if (( jump_rc != 0 )); then
  diag_jump_down "$jump_out"
  exit 1
fi
log "跳板机可达。"

# ---------- 步骤 2：隧道 ----------

start_tunnel() {
  log "建立隧道: ssh -f -N -L ${LPORT}:${TV_HOST}:${TV_PORT} ${JUMP} ..."
  ssh -f -N \
    -o BatchMode=yes -o ConnectTimeout=10 \
    -o ServerAliveInterval=15 -o ServerAliveCountMax=3 \
    -o ExitOnForwardFailure=yes \
    -L "${LPORT}:${TV_HOST}:${TV_PORT}" \
    "$JUMP" || return 1
  local i
  for i in 1 2 3 4 5; do
    port_open && return 0
    sleep 1
  done
  return 1
}

ensure_tunnel() {
  if (( REBUILD )); then
    kill_tunnel
  elif port_open; then
    local pids
    pids="$(tunnel_pids)"
    if [[ -n "$pids" ]]; then
      log "隧道端口 ${LPORT} 已有监听（ssh pid: $(echo "$pids" | tr '\n' ' ')）——复用。"
      return 0
    fi
    log "警告: 端口 ${LPORT} 被非本隧道进程占用，无法确认指向——强制重建。"
  fi
  start_tunnel
}

if ! ensure_tunnel; then
  diag "隧道建立失败（ssh -f 退出或端口 ${LPORT} 未监听）。"
  diag "可能原因: 跳板机可达但 sshd/密钥异常，或端口 ${LPORT} 被其他进程占用。"
  diag "当前 adb devices:"
  adb devices 2>/dev/null | sed 's/^/       /' >&2
  exit 1
fi

# ---------- 步骤 3：connect + 等待 device ----------

wait_device() {
  local deadline=$(( $(date +%s) + WAIT ))
  local state="" retried_offline=0
  while (( $(date +%s) < deadline )); do
    state="$(adb_state_of)"
    if [[ "$state" == "device" ]]; then
      return 0
    fi
    if [[ "$state" == "offline" && $retried_offline -eq 0 ]]; then
      retried_offline=1
      log "state=offline——按 README 失效恢复步骤 disconnect 后重连一次..."
      adb disconnect "$SERIAL" >/dev/null 2>&1 || true
      sleep 1
      adb connect "$SERIAL" >/dev/null 2>&1 || true
    fi
    sleep 2
  done
  return 1
}

attempt() {
  log "adb connect ${SERIAL} ..."
  adb connect "$SERIAL" 2>&1 | sed 's/^/[adb] /' || true
  wait_device
}

if attempt; then
  log "✅ 通道已恢复。"
  adb devices 2>/dev/null | grep -F "$SERIAL" | sed 's/^/       /'
  log "验证设备: tools/tv-e2e/tvlock.sh adb -s ${SERIAL} shell echo ok"
  exit 0
fi

# ---------- 步骤 4：第一次失败——跳板仍可达则强制重建隧道再试一次 ----------

log "第一次等待 ${WAIT}s 未出现 device。复查跳板机..."
if ! check_jump >/dev/null 2>&1; then
  diag "等待期间跳板机 ${JUMP} 也失联了——回到「跳板离线」分支。"
  diag_jump_down "ssh 复查失败（等待期间掉线）"
  exit 1
fi
log "跳板仍可达——强制重建隧道后重试（半开死隧道是常见残留）。"
REBUILD=1
if ! ensure_tunnel; then
  diag "重建隧道失败。"
  exit 1
fi
if attempt; then
  log "✅ 通道已恢复（重建隧道后）。"
  adb devices 2>/dev/null | grep -F "$SERIAL" | sed 's/^/       /'
  log "验证设备: tools/tv-e2e/tvlock.sh adb -s ${SERIAL} shell echo ok"
  exit 0
fi

# ---------- 步骤 5：最终诊断（不静默成功） ----------

diag "通道未恢复。最终证据链："
diag "  1) 跳板机 ${JUMP}: 可达（本轮 ssh 复查通过）。"
port_open && diag "  2) 隧道端口 ${LPORT}: 监听中。" || diag "  2) 隧道端口 ${LPORT}: 未监听！"
diag "  3) 隧道进程: $(tunnel_pids | tr '\n' ' ' || true)"
diag "  4) adb devices 全表："
adb devices 2>/dev/null | sed 's/^/       /' >&2
final_state="$(adb_state_of)"
diag "  5) 目标 serial ${SERIAL} 状态: ${final_state:-<不在列表>}"
diag "解读：跳板可达且隧道在，但电视 ${TV_HOST}:${TV_PORT} 无 adb 应答。"
diag "结合 2026-12-13 记录（POWER 事故后电视待机、经跳板 ping 不可达、5555 关闭），"
diag "电视极可能仍处于待机/关机/断网状态。"
diag "=> 需用户现场用物理遥控器/机身按键唤醒电视。"
diag "   严禁寄望 adb 发唤醒键：待机电视的网络 adb 已断，任何键都送不进去"
diag "   （README 已知坑 8）。唤醒前也可再跑本脚本轮询等待其自行恢复。"
exit 1
