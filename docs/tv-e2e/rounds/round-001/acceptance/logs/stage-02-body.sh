#!/usr/bin/env bash
# stage-02 登录态检查主体（由 acceptance.sh 写入，在 tvlock.sh 设备锁下执行）。
# 硬规则：只允许 tap dump 找到的「个人中心/我的」入口 + 一次 BACK 退出；
#         严禁向个人中心/覆盖页发 OK（btn_mine_logout 登出钮风险），严禁点「退出登录」。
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
