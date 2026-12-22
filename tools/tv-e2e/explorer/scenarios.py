#!/usr/bin/env python3
"""scenarios.py — 面向首轮真机探索的模型驱动场景（全部走 Explorer 记录状态图与证据）。

安全边界（硬约束）：
  * 只经 tvlock 持锁会话内的 adb；只操作目标电视 serial。
  * 绝不 OK 退出弹窗（exit_confirm 默认焦点！）、不退出登录、不清数据、不卸载、不支付/开通。
  * 我的覆盖页（mine_scroll）只读：CENTER 被硬策略拒绝，只做方向键/BACK 遍历。
  * 分区管理/搜索页只读遍历，不 CENTER（避免启停分区持久化 / 触发搜索）；
  * 播放器只做进入 + BACK 退出探测。
"""
from __future__ import annotations

import json
import os
import re
import subprocess
import time
from datetime import datetime
from pathlib import Path
from typing import Any, Dict, List, Optional, Sequence, Tuple

from . import state as S
from .device import KEYCODES, TARGET_PACKAGE, normalize_key
from .engine import (
    BACK,
    DIRECTIONS,
    BudgetExceeded,
    Explorer,
    OPPOSITE,
)

TAB_RIDS = {"tab_item", "region_tab"}
BUBBLE_RID = "bubble_server"
LOADING_IDS = {"state_progress", "exo_buffering", "loading_scrim"}
LOADING_TEXT_RE = re.compile(r"(加载中|正在加载|加载失败|努力加载|缓冲中|请稍候)")


# ---------------------------------------------------------------------------
# 状态判定辅助
# ---------------------------------------------------------------------------


def f_info(st: Optional[Dict[str, Any]]) -> Dict[str, Any]:
    return (st or {}).get("focus") or {}


def f_rid(st: Optional[Dict[str, Any]]) -> str:
    return f_info(st).get("rid", "")


def f_label(st: Optional[Dict[str, Any]]) -> str:
    return f_info(st).get("label", "")


def at_clean_home(st: Optional[Dict[str, Any]]) -> bool:
    return bool(
        st
        and st.get("activity") == "MainActivity"
        and st.get("package") == TARGET_PACKAGE
        and st.get("dialog") == "none"
        and not S.state_has_id(st, "mine_scroll")
    )


def is_overlay_profile(st: Optional[Dict[str, Any]]) -> bool:
    return bool(st and S.state_has_id(st, "mine_scroll"))


def is_exit_dialog(st: Optional[Dict[str, Any]]) -> bool:
    return bool(st and st.get("dialog") == "exit")


def is_loading(st: Optional[Dict[str, Any]]) -> bool:
    if not st:
        return False
    for rid in st.get("visible_ids", []) or []:
        if rid in LOADING_IDS:
            return True
    for t in st.get("texts", []) or []:
        if LOADING_TEXT_RE.search(t.get("text", "") or ""):
            return True
    return False


def tv_titles(st: Optional[Dict[str, Any]]) -> List[str]:
    if not st:
        return []
    out = []
    for t in st.get("texts", []) or []:
        if t.get("rid") in ("tv_title", "tv_name", "tv_channel_name") and t.get("text"):
            out.append(t["text"])
    return out


def visible_text_set(st: Optional[Dict[str, Any]]) -> List[str]:
    return S.visible_text_values(st or {})


def focus_geom(st: Optional[Dict[str, Any]]) -> Optional[Tuple[float, float]]:
    return S.focus_center(st or {})


def describe_focus(st: Optional[Dict[str, Any]]) -> Dict[str, Any]:
    f = f_info(st)
    return {
        "rid": f.get("rid", ""),
        "label": f.get("label", ""),
        "bounds": f.get("bounds", []),
        "selected": f.get("selected", False),
        "source": f.get("source", ""),
    }


def wait_until_loaded(exp: Explorer, timeout: float = 8.0, label: str = "wait_loaded") -> bool:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        st = exp.state
        if st and not is_loading(st):
            return True
        time.sleep(1.0)
        exp.capture(label=label, scenario=exp.scenario)
    return not is_loading(exp.state)


def recover_if_needed(exp: Explorer) -> bool:
    st = exp.state
    if at_clean_home(st):
        return True
    return exp.recover_to_home()


def find_in_state(
    st: Optional[Dict[str, Any]],
    *,
    rid: Optional[str] = None,
    label_contains: Optional[str] = None,
    clickable: Optional[bool] = None,
) -> Optional[Dict[str, Any]]:
    return S.find_focusable(st or {}, rid=rid, label_contains=label_contains, clickable=clickable)


def interactive_nodes(
    st: Optional[Dict[str, Any]],
    rid: Optional[str] = None,
    label_contains: Optional[str] = None,
) -> List[Dict[str, Any]]:
    out = []
    for n in (st or {}).get("interactives", []) or []:
        if rid is not None and n.get("rid") != rid:
            continue
        if label_contains is not None and label_contains not in (n.get("label") or ""):
            continue
        out.append(n)
    return out


def node_center(node: Dict[str, Any]) -> Optional[Tuple[float, float]]:
    b = node.get("bounds") or []
    if len(b) != 4 or b[2] <= b[0] or b[3] <= b[1]:
        return None
    return ((b[0] + b[2]) / 2.0, (b[1] + b[3]) / 2.0)


# ---------------------------------------------------------------------------
# 导航辅助
# ---------------------------------------------------------------------------


def move_focus_to_tab_row(exp: Explorer, scenario: str, max_steps: int = 16) -> bool:
    """用几何方向键把焦点移动到 MainActivity 顶栏 tab 行（不按 OK，不猜序列）。"""
    for i in range(max_steps):
        st = exp.state
        if not at_clean_home(st):
            return False
        f = f_info(st)
        if f.get("rid") in TAB_RIDS:
            return True
        if f.get("rid") == BUBBLE_RID:
            res = exp.press("DOWN", scenario=scenario, note="focus_to_tab_row")
            if res.get("blocked"):
                return False
            continue
        if f.get("rid") not in TAB_RIDS and f.get("rid") != BUBBLE_RID:
            # 内容区（可能位于深层滚动）：批量 UP 快速回顶；UP 在气泡行被消费，
            # 因此批量后必落在气泡行或顶栏，再由 DOWN 回到 tab 行。
            batch_repeat_keys(
                exp,
                "UP",
                22,
                scenario=scenario,
                note="fast_to_top",
                interval=0.06,
                wait=0.4,
            )
            if f_rid(exp.state) == BUBBLE_RID:
                exp.press("DOWN", scenario=scenario, note="fast_to_top_down")
            if f_rid(exp.state) in TAB_RIDS:
                return True
            continue
        # 找当前页可见 tab 行节点估计 y
        tab_nodes = [
            n
            for n in interactive_nodes(st, rid="tab_item") + interactive_nodes(st, rid="region_tab")
            if node_center(n)
        ]
        fcy = focus_geom(st)
        if tab_nodes and fcy:
            tab_y = sum((node_center(n)[1] for n in tab_nodes)) / len(tab_nodes)
            if f.get("rid") == BUBBLE_RID or fcy[1] < tab_y - 10:
                key = "DOWN"
            else:
                key = "UP"
        else:
            key = "DOWN" if f.get("rid") == BUBBLE_RID else "UP"
        res = exp.press(key, scenario=scenario, note="focus_to_tab_row")
        if not res.get("ok"):
            return False
    return f_rid(exp.state) in TAB_RIDS


def goto_bubble(exp: Explorer, bubble_label: str, scenario: str, max_steps: int = 8) -> bool:
    """从任意 MainActivity 干净状态移动焦点到指定顶栏气泡（方向键，不 OK）。"""
    st = exp.state
    if not at_clean_home(st):
        if not exp.recover_to_home():
            return False
    for i in range(max_steps):
        st = exp.state
        f = f_info(st)
        if f.get("rid") == BUBBLE_RID and bubble_label in (f.get("label") or ""):
            return True
        if f.get("rid") not in TAB_RIDS and f.get("rid") != BUBBLE_RID:
            move_focus_to_tab_row(exp, scenario)
            continue
        if f.get("rid") in TAB_RIDS:
            exp.press("UP", scenario=scenario, note="focus_to_bubble_row")
            continue
        # 已在气泡行，按目标 x 方向移动
        targets = [
            n
            for n in interactive_nodes(st, rid=BUBBLE_RID)
            if bubble_label in (n.get("label") or "") and node_center(n)
        ]
        fcur = focus_geom(st)
        if not targets or not fcur:
            # 目标气泡不可见：尝试向右/左搜索
            exp.press("RIGHT", scenario=scenario, note="bubble_search")
            continue
        tx, _ = node_center(targets[0])
        if abs(tx - fcur[0]) < 10:
            return True
        key = "RIGHT" if tx > fcur[0] else "LEFT"
        res = exp.press(key, scenario=scenario, note="bubble_nav")
        if res.get("blocked"):
            return False
    f = f_info(exp.state)
    return f.get("rid") == BUBBLE_RID and bubble_label in (f.get("label") or "")


def select_tab_by_title(
    exp: Explorer,
    title: str,
    scenario: str,
    *,
    fallback_dir: str = "RIGHT",
    max_steps: int = 14,
    wait_final_loaded: float = 10.0,
    intermediate_wait: float = 0.45,
) -> bool:
    """在 MainActivity tab 行聚焦指定文字 tab（焦点即选中；不按 OK）。"""
    if not at_clean_home(exp.state):
        if not exp.recover_to_home():
            return False
    if not move_focus_to_tab_row(exp, scenario):
        return False
    st = exp.state
    if f_rid(st) in TAB_RIDS and title in (f_label(st) or ""):
        wait_until_loaded(exp, timeout=wait_final_loaded)
        return True
    for i in range(max_steps):
        st = exp.state
        if not at_clean_home(st):
            return False
        f = f_info(st)
        if f.get("rid") in TAB_RIDS and title in (f.get("label") or ""):
            wait_until_loaded(exp, timeout=wait_final_loaded)
            return True
        if f.get("rid") not in TAB_RIDS:
            move_focus_to_tab_row(exp, scenario)
            st = exp.state
            f = f_info(st)
            if f.get("rid") not in TAB_RIDS:
                continue
        # 目标 tab 当前是否可见（从 interactives 的 label 找）
        tab_nodes = [
            n
            for n in interactive_nodes(st, rid="tab_item") + interactive_nodes(st, rid="region_tab")
            if title in (n.get("label") or "") and node_center(n)
        ]
        fcur = focus_geom(st)
        if tab_nodes and fcur:
            tx, _ = node_center(tab_nodes[0])
            key = "RIGHT" if tx > fcur[0] + 10 else ("LEFT" if tx < fcur[0] - 10 else fallback_dir)
        else:
            key = fallback_dir
        res = exp.press(
            key,
            scenario=scenario,
            note="tab_nav:%s" % title,
            wait=intermediate_wait,
            extra_wait=0.25,
        )
        if not res.get("ok"):
            return False
    return f_rid(exp.state) in TAB_RIDS and title in (f_label(exp.state) or "")


def select_recommend_tab(exp: Explorer, scenario: str) -> bool:
    return select_tab_by_title(exp, "推荐", scenario, fallback_dir="LEFT")


def enter_content_from_tab_row(exp: Explorer, scenario: str, note: str = "enter_content") -> Dict[str, Any]:
    """从 tab 行按 DOWN 进入内容区；若落点仍在顶栏则再试一次。"""
    res = exp.press("DOWN", scenario=scenario, note=note)
    st = exp.state
    if f_rid(st) in TAB_RIDS or f_rid(st) == BUBBLE_RID:
        res = exp.press("DOWN", scenario=scenario, note=note + "_retry")
        st = exp.state
    return res


def goto_feed_first_card(exp: Explorer, scenario: str) -> bool:
    """回到 推荐 feed 顶部首卡（方向键，不冷启动）。"""
    if not move_focus_to_tab_row(exp, scenario):
        return False
    # 如果当前不在推荐 tab，先选推荐（可能触发切页）
    if "推荐" not in (f_label(exp.state) or ""):
        if not select_tab_by_title(exp, "推荐", scenario, fallback_dir="LEFT"):
            return False
    enter_content_from_tab_row(exp, scenario, note="feed_first_card")
    for i in range(4):
        st = exp.state
        f = f_info(st)
        if f.get("rid") == "row_card_root":
            return True
        if f.get("rid") in TAB_RIDS or f.get("rid") == BUBBLE_RID:
            exp.press("DOWN", scenario=scenario, note="feed_first_card_try")
            continue
        # 已在内容区但落到其它节点：尝试 UP 到首行/tab 行再 DOWN
        exp.press("UP", scenario=scenario, note="feed_first_card_up")
    return f_rid(exp.state) == "row_card_root"


def batch_repeat_keys(
    exp: Explorer,
    key: str,
    count: int,
    *,
    scenario: str,
    note: str,
    interval: float = 0.09,
    wait: float = 0.6,
    ignore_budget: bool = False,
) -> Dict[str, Any]:
    """批量重复方向键（用于长尾重复探测或被测页面内快速归位），记录为一条批量边。"""
    key = normalize_key(key)
    if key not in DIRECTIONS:
        raise ValueError("batch_repeat_keys only supports direction keys")
    before = exp.state
    if before is None:
        raise RuntimeError("no current state")
    from_sid = exp.current_sid
    if not ignore_budget:
        # 批量重复序列按 1 个动作（一条序列探测）计入动作预算；实际发送键数写入 sent/edge。
        exp.budget.check_before_action(len(exp.graph.states))
    sent = 0
    for _ in range(count):
        ok, err = exp.device.send_key(key)
        if not ok:
            break
        sent += 1
        time.sleep(interval)
    if sent > 0:
        exp.budget.actions += 1
        exp.action_no += 1
    token = "%sx%d" % (key, sent)
    exp.history.append(token)
    exp.scenario_history.append(token)
    time.sleep(wait)
    after = exp.capture(label=note, scenario=scenario)
    to_sid = exp.current_sid
    edge = {
        "type": "edge",
        "ts": datetime.now().astimezone().isoformat(timespec="milliseconds"),
        "scenario": scenario,
        "from": from_sid,
        "key": token,
        "to": to_sid,
        "blocked": False,
        "changed": from_sid != to_sid,
        "note": note,
        "batch": True,
    }
    exp.graph.add_edge(edge)
    exp._write_jsonl(exp._graph_fp, edge)
    return {"ok": sent > 0, "sent": sent, "from": from_sid, "to": to_sid, "changed": from_sid != to_sid, "state_after": after}


def classify_back(
    exp: Explorer,
    before: Dict[str, Any],
    after: Dict[str, Any],
) -> Tuple[str, str]:
    """对一次 BACK 前后状态分类，供 BACK_BEHAVIOR 证据使用。"""
    if after.get("package") != TARGET_PACKAGE:
        return "app_exited_to_external", "foreground package -> %s" % after.get("package")
    if before.get("activity") != after.get("activity"):
        return (
            "activity_changed:%s->%s" % (before.get("activity"), after.get("activity")),
            "activity %s -> %s" % (before.get("activity"), after.get("activity")),
        )
    if after.get("dialog") == "exit" and before.get("dialog") != "exit":
        f = f_info(after)
        return (
            "exit_dialog_opened",
            "ExitConfirmDialog 弹出，默认焦点=%s('%s')（绝不能按 OK）"
            % (f.get("rid"), f.get("label")),
        )
    if before.get("dialog") == "exit" and after.get("dialog") != "exit":
        return "exit_dialog_closed", "退出弹窗关闭，回到 %s" % (after.get("activity") or "?")
    if is_overlay_profile(before) and not is_overlay_profile(after):
        return "overlay_closed", "我的覆盖页关闭，焦点=%s('%s')" % (f_rid(after), f_label(after))
    if before.get("sig") == after.get("sig"):
        return "no_visible_change", "BACK 后状态签名完全一致（无可见变化）"
    before_titles = tv_titles(before)
    after_titles = tv_titles(after)
    if before_titles and after_titles and before_titles != after_titles:
        if after_titles[:1] == before_titles[:1]:
            return "state_changed_same_top", "列表顶部标题不变，焦点/状态有变化"
        return (
            "scroll_or_focus_changed",
            "可见标题变化：before[:2]=%s after[:2]=%s" % (before_titles[:2], after_titles[:2]),
        )
    return "state_changed", "焦点 %s('%s') -> %s('%s')" % (
        f_rid(before),
        f_label(before),
        f_rid(after),
        f_label(after),
    )


def record_back_behavior(
    exp: Explorer,
    result: Dict[str, Any],
    *,
    page: str,
    context: str,
    scenario: str,
    save_evidence: bool = True,
) -> Dict[str, Any]:
    before = result.get("state_before") or {}
    after = result.get("state_after") or {}
    outcome, why = classify_back(exp, before, after)
    data = {
        "page": page,
        "context": context,
        "outcome": outcome,
        "explanation": why,
        "before_sid": result.get("from"),
        "after_sid": result.get("to"),
        "before_focus": describe_focus(before),
        "after_focus": describe_focus(after),
        "before_activity": before.get("activity"),
        "after_activity": after.get("activity"),
        "before_dialog": before.get("dialog"),
        "after_dialog": after.get("dialog"),
        "repro_keys": list(exp.scenario_history),
    }
    entry = exp.record_finding(
        "BACK_BEHAVIOR",
        severity="evidence",
        detail="%s [%s] BACK -> %s (%s)" % (page, context, outcome, why),
        data=data,
        state_sids=[result.get("from"), result.get("to")],
        save_evidence=save_evidence,
        scenario=scenario,
    )
    entry["outcome"] = outcome
    return entry


def close_exit_dialog_if_open(exp: Explorer, scenario: str) -> bool:
    if not is_exit_dialog(exp.state):
        return False
    res = exp.press("BACK", scenario=scenario, note="close_exit_dialog")
    return not is_exit_dialog(exp.state)


# ---------------------------------------------------------------------------
# 滚动 trace 辅助
# ---------------------------------------------------------------------------


def scroll_probe(
    exp: Explorer,
    *,
    scenario: str,
    key: str,
    steps: int,
    note: str,
    stuck_limit: int = 2,
    nav_guard: Optional[Sequence[str]] = None,
) -> Dict[str, Any]:
    """执行有界重复方向键，逐步记录焦点/标题/加载态，返回聚合证据。"""
    start_state = exp.state or {}
    start_titles = tv_titles(start_state)
    seen_titles: List[str] = list(dict.fromkeys(start_titles))
    traces: List[Dict[str, Any]] = []
    consecutive_unchanged = 0
    loading_seen = False
    loading_states: List[str] = []
    stuck = False
    reason = "steps_exhausted"
    for step in range(1, steps + 1):
        res = exp.press(key, scenario=scenario, note="%s_step%d" % (note, step))
        st = res.get("state_after") or exp.state or {}
        changed = bool(res.get("changed"))
        if changed:
            consecutive_unchanged = 0
        else:
            consecutive_unchanged += 1
        titles_now = tv_titles(st)
        new_titles = [t for t in titles_now if t not in seen_titles]
        for t in new_titles:
            seen_titles.append(t)
        ld = is_loading(st)
        if ld:
            loading_seen = True
            loading_states.append(st.get("sid", ""))
        trace = {
            "step": step,
            "key": key,
            "sid": st.get("sid", ""),
            "changed": changed,
            "focus": describe_focus(st),
            "activity": st.get("activity"),
            "dialog": st.get("dialog"),
            "titles": titles_now,
            "new_titles": new_titles,
            "loading": ld,
            "visible_texts_count": len(st.get("texts", []) or []),
        }
        traces.append(trace)
        exp.record_scroll_trace(trace)
        if stuck_limit and consecutive_unchanged >= stuck_limit:
            stuck = True
            reason = "focus_state_unchanged_x%d" % stuck_limit
            break
    # 到底后再等待观察异步加载/加载态/新条目
    end_state = exp.state or {}
    post_wait_states: List[Dict[str, Any]] = []
    for i in range(2):
        time.sleep(1.6)
        st2 = exp.capture(label="%s_post_wait%d" % (note, i + 1), scenario=scenario)
        post_wait_states.append(st2)
        titles_now = tv_titles(st2)
        new_titles = [t for t in titles_now if t not in seen_titles]
        for t in new_titles:
            seen_titles.append(t)
        if new_titles:
            exp.record_scroll_trace(
                {
                    "step": "post_wait_%d" % (i + 1),
                    "key": None,
                    "sid": st2.get("sid", ""),
                    "changed": True,
                    "focus": describe_focus(st2),
                    "titles": titles_now,
                    "new_titles": new_titles,
                    "loading": is_loading(st2),
                }
            )
        if is_loading(st2):
            loading_seen = True
            loading_states.append(st2.get("sid", ""))
    final_state = exp.state or {}
    final_titles = tv_titles(final_state)
    # 重复标题：只统计「同一帧可见列表内重复出现的标题」（跨步持续可见不算重复）。
    frame_dups: List[str] = []
    for tr in traces:
        counts: Dict[str, int] = {}
        for t in tr.get("titles", []):
            counts[t] = counts.get(t, 0) + 1
        for t, c in counts.items():
            if c > 1 and t not in frame_dups:
                frame_dups.append(t)
    duplicates = sorted(frame_dups)
    new_after_end = any(
        t not in set(start_titles)
        for t in final_titles
    )
    summary = {
        "scenario": scenario,
        "note": note,
        "key": key,
        "steps_executed": len(traces),
        "steps_requested": steps,
        "start_sid": start_state.get("sid", ""),
        "end_sid": final_state.get("sid", ""),
        "stop_reason": reason,
        "stuck_at_boundary": stuck,
        "loading_seen": loading_seen,
        "loading_state_sids": loading_states,
        "titles_start": start_titles,
        "titles_end": final_titles,
        "unique_titles_seen": len(seen_titles),
        "new_titles_seen_during_scroll": len(seen_titles) - len(start_titles) if len(seen_titles) >= len(start_titles) else 0,
        "duplicates_in_traces": duplicates,
        "post_wait_states": [s.get("sid", "") for s in post_wait_states],
        "final_focus": describe_focus(final_state),
        "traces": traces,
    }
    return summary


# ---------------------------------------------------------------------------
# 场景 1：首页推荐 feed 焦点边界 + 连续滚动 + 滚动到底加载证据 + 深层 BACK
# ---------------------------------------------------------------------------

def scenario_bounded_model_dfs(exp: Explorer, cfg: Dict[str, Any]) -> Dict[str, Any]:
    """有界 DFS 状态机探索（枚举 5 向 + OK + BACK + MENU 转移，预算/深度封顶）。"""
    name = "bounded_model_dfs"
    exp.begin_scenario(name)
    st = exp.capture(label="model_anchor", scenario=name, save_raw=True)
    if not at_clean_home(st):
        exp.recover_to_home()
    summary = exp.model_explore(
        keys=("UP", "DOWN", "LEFT", "RIGHT", "CENTER", "BACK", "MENU"),
        max_new_states=int(cfg.get("model_max_states", 4)),
        max_depth=int(cfg.get("model_max_depth", 2)),
        scenario=name,
    )
    if exp.state and not at_clean_home(exp.state):
        exp.recover_to_home()
    summary["end_sid"] = exp.current_sid
    return summary


def scenario_home_focus_scroll(exp: Explorer, cfg: Dict[str, Any]) -> Dict[str, Any]:
    name = "home_focus_scroll"
    exp.begin_scenario(name)
    saved: Dict[str, Any] = {"scenario": name}
    st = exp.capture(label="home_start", scenario=name, save_raw=True)
    saved["start_sid"] = exp.current_sid
    if not at_clean_home(st):
        exp.recover_to_home()
    # 顶栏聚焦辅助：先回到推荐 tab 顶栏，再进内容首卡
    if not move_focus_to_tab_row(exp, name):
        saved["nav_error"] = "cannot reach tab row"
        return saved
    if "推荐" not in (f_label(exp.state) or ""):
        select_tab_by_title(exp, "推荐", name, fallback_dir="LEFT")
    enter_content_from_tab_row(exp, name, note="home_to_content")
    # 若 DOWN 未落 row_card_root，尝试一次再记录
    if f_rid(exp.state) != "row_card_root":
        exp.press("DOWN", scenario=name, note="home_to_first_card_try2")
    top_state = exp.state
    saved["top_sid"] = exp.current_sid
    saved["top_focus"] = describe_focus(top_state)
    exp.save_artifacts(exp.current_sid or "")

    # ---- 1) 焦点边界探测（首行/顶栏/气泡行/单列卡左右边界）
    boundary_probes: List[Dict[str, Any]] = []
    seq = ["UP", "UP", "UP", "LEFT", "LEFT", "RIGHT", "RIGHT", "DOWN", "DOWN"]
    for i, key in enumerate(seq):
        res = exp.press(key, scenario=name, note="boundary_%d_%s" % (i + 1, key))
        st = res.get("state_after") or exp.state or {}
        boundary_probes.append(
            {
                "step": i + 1,
                "key": key,
                "changed": res.get("changed"),
                "focus": describe_focus(st),
                "activity": st.get("activity"),
                "dialog": st.get("dialog"),
                "sid": res.get("to"),
            }
        )
    saved["boundary_probes"] = boundary_probes
    exp.record_finding(
        "FOCUS_BOUNDARY_PROBES",
        severity="evidence",
        detail="首页顶栏/气泡行/首行边界探测 %d 步" % len(boundary_probes),
        data={"probes": boundary_probes},
        state_sids=[exp.current_sid] if exp.current_sid else [],
        save_evidence=True,
        scenario=name,
    )
    # 边界探测序列在标准首页上通常回到 feed 首卡；若不在首卡再归位
    if f_rid(exp.state) != "row_card_root":
        move_focus_to_tab_row(exp, name)
        if "推荐" in (f_label(exp.state) or ""):
            enter_content_from_tab_row(exp, name, note="home_back_to_content")
        else:
            select_tab_by_title(exp, "推荐", name, fallback_dir="LEFT")
            enter_content_from_tab_row(exp, name, note="home_back_to_content")

    # ---- 2) 单列行卡 LEFT/RIGHT 边界（消费停留）记录
    for key in ("LEFT", "RIGHT"):
        res = exp.press(key, scenario=name, note="single_column_%s" % key)
        exp.record_finding(
            "BOUNDARY_CONSUMED" if not res.get("changed") else "FOCUS_MOVED",
            severity="info",
            detail="单列行卡 %s -> %s" % (key, "焦点保持" if not res.get("changed") else "焦点移动"),
            data={"key": key, "changed": res.get("changed"), "focus": describe_focus(exp.state)},
            state_sids=[res.get("from"), res.get("to")],
            scenario=name,
        )

    # ---- 3) 连续 DOWN 滚动（触底加载 / 加载态 / 重复 / 卡死）
    down_budget = int(cfg.get("max_feed_down", 26))
    scroll = scroll_probe(
        exp,
        scenario=name,
        key="DOWN",
        steps=down_budget,
        note="feed_down",
        stuck_limit=int(cfg.get("feed_stuck_limit", 2)),
    )
    # 记录每个 step 的详细到 scroll_traces.jsonl（已写）；summary 也落 findings
    bottom_sid = exp.current_sid or ""
    exp.save_artifacts(bottom_sid)
    scroll_summary = {k: v for k, v in scroll.items() if k != "traces"}
    load_more_verdict = "NO_LOAD_MORE_OBSERVED"
    if scroll["loading_seen"]:
        load_more_verdict = "LOADING_STATE_SEEN"
    if scroll["new_titles_seen_during_scroll"] > 0 and not scroll["stuck_at_boundary"]:
        pass
    exp.record_finding(
        "SCROLL_END_EVIDENCE",
        severity="evidence",
        detail=(
            "推荐 feed DOWN×%d: stop=%s stuck=%s loading_seen=%s unique_titles=%d new_titles=%d duplicates=%d"
            % (
                scroll["steps_executed"],
                scroll["stop_reason"],
                scroll["stuck_at_boundary"],
                scroll["loading_seen"],
                scroll["unique_titles_seen"],
                scroll["new_titles_seen_during_scroll"],
                len(scroll["duplicates_in_traces"]),
            )
        ),
        data={**scroll_summary, "verdict": load_more_verdict},
        state_sids=[scroll["start_sid"], bottom_sid],
        save_evidence=True,
        scenario=name,
    )
    saved["scroll"] = scroll_summary
    saved["bottom_sid"] = bottom_sid
    saved["bottom_focus"] = describe_focus(exp.state)

    # ---- 4) 滚动深处按 BACK 的实际行为
    before_back = exp.state
    back_res = exp.press("BACK", scenario=name, note="back_after_scroll")
    back_entry = record_back_behavior(
        exp,
        back_res,
        page="MainActivity / 推荐 feed（滚动到底后）",
        context="deep_scroll",
        scenario=name,
    )
    saved["back_after_scroll"] = {
        "outcome": back_entry.get("outcome"),
        "data": back_entry.get("data", {}),
        "finding_id": back_entry.get("id"),
    }
    # 若打开退出弹窗：验证弹窗内焦点/左右切换（仅 LEFT/RIGHT，绝不 OK），再用 BACK 关闭
    dialog_probe: Dict[str, Any] = {}
    if is_exit_dialog(exp.state):
        dialog_probe["dialog_sid"] = exp.current_sid
        dialog_probe["default_focus"] = describe_focus(exp.state)
        # 弹窗内 LEFT/RIGHT 切换焦点（安全；OK 被策略硬拒绝）
        for k in ("LEFT", "RIGHT"):
            r = exp.press(k, scenario=name, note="exit_dialog_%s" % k)
            dialog_probe["after_%s_focus" % k] = describe_focus(exp.state)
            dialog_probe["%s_blocked_changed" % k] = r.get("changed")
        # 显式验证 OK 在退出弹窗被安全策略拒绝（不会发送）
        blocked = exp.press("CENTER", scenario=name, note="exit_dialog_center_probe")
        dialog_probe["center_blocked"] = bool(blocked.get("blocked"))
        dialog_probe["center_block_reason"] = blocked.get("reason", "")
        close_res = exp.press("BACK", scenario=name, note="close_exit_dialog_after_scroll")
        dialog_probe["closed"] = not is_exit_dialog(exp.state)
        after_close = exp.state
        dialog_probe["after_close_focus"] = describe_focus(after_close)
        dialog_probe["position_preserved"] = bool(
            before_back and after_close and f_rid(before_back) == f_rid(after_close)
            and tv_titles(before_back) == tv_titles(after_close)
            and (before_back.get("focus") or {}).get("bounds") == (after_close.get("focus") or {}).get("bounds")
        )
        exp.record_finding(
            "BACK_DIALOG_BEHAVIOR",
            severity="evidence",
            detail=(
                "深层滚动 BACK 弹出退出确认弹窗（默认焦点=%s）；弹窗内 BACK 关闭后滚动位置/焦点%s"
                % (
                    dialog_probe["default_focus"].get("rid"),
                    "保持" if dialog_probe["position_preserved"] else "发生变化",
                )
            ),
            data=dialog_probe,
            state_sids=[dialog_probe.get("dialog_sid"), exp.current_sid],
            save_evidence=True,
            scenario=name,
        )
        saved["exit_dialog"] = dialog_probe
    saved["end_sid"] = exp.current_sid
    return saved


# ---------------------------------------------------------------------------
# 场景 2：长尾组合探测（重复键、短组合、长按 OK、MENU）
# ---------------------------------------------------------------------------


def scenario_long_tail(exp: Explorer, cfg: Dict[str, Any]) -> Dict[str, Any]:
    name = "long_tail_probes"
    exp.begin_scenario(name)
    out: Dict[str, Any] = {"scenario": name, "probes": []}
    if not recover_if_needed(exp):
        out["error"] = "cannot recover home"
        return out
    # 回推荐 tab 顶部首卡
    select_tab_by_title(exp, "推荐", name, fallback_dir="LEFT")
    wait_until_loaded(exp, timeout=6.0)
    move_focus_to_tab_row(exp, name)
    enter_content_from_tab_row(exp, name, note="longtail_content")
    for i in range(3):
        if f_rid(exp.state) == "row_card_root":
            break
        exp.press("UP", scenario=name, note="longtail_find_top")
        move_focus_to_tab_row(exp, name)
        enter_content_from_tab_row(exp, name, note="longtail_content_retry")
    out["anchor_sid"] = exp.current_sid
    out["anchor_focus"] = describe_focus(exp.state)

    # 1) 短组合抽检（长度 2-3，全部为方向键/安全键组合）
    combos = [
        ["DOWN", "DOWN", "UP"],
        ["LEFT", "RIGHT"],
        ["UP", "UP", "DOWN"],
    ]
    for combo in combos:
        start_sid = exp.current_sid
        steps = []
        for k in combo:
            r = exp.press(k, scenario=name, note="combo:" + "+".join(combo))
            st = exp.state
            steps.append(
                {
                    "key": k,
                    "sid": r.get("to"),
                    "changed": r.get("changed"),
                    "focus": describe_focus(st),
                }
            )
            if not at_clean_home(st):
                exp.recover_to_home()
                break
        probe = {
            "combo": combo,
            "start_sid": start_sid,
            "end_sid": exp.current_sid,
            "steps": steps,
            "replay": "+".join(combo),
        }
        out["probes"].append(probe)
        exp.record_finding(
            "SHORT_KEY_COMBO",
            severity="evidence",
            detail="短组合 %s -> end=%s" % ("+".join(combo), exp.current_sid),
            data=probe,
            state_sids=[start_sid, exp.current_sid],
            scenario=name,
        )
        # 归位（若组合跑到弹窗/其它处先恢复）
        if not at_clean_home(exp.state):
            exp.recover_to_home()

    # 2) MENU 键探测
    r = exp.press("MENU", scenario=name, note="menu_key")
    menu_entry = {
        "changed": r.get("changed"),
        "from": r.get("from"),
        "to": r.get("to"),
        "focus": describe_focus(exp.state),
    }
    exp.record_finding(
        "MENU_KEY_PROBE",
        severity="evidence",
        detail="MENU 键在首页 feed 上%s" % ("有状态变化" if r.get("changed") else "无可见状态变化"),
        data=menu_entry,
        state_sids=[r.get("from"), r.get("to")],
        scenario=name,
    )
    out["menu"] = menu_entry

    # 3) 长按 OK：仅在安全 focus 上测试（tab_item 可刷新；或非视频卡节点）
    # 移到 tab 行当前推荐 tab 上
    move_focus_to_tab_row(exp, name)
    if f_rid(exp.state) in TAB_RIDS:
        ok_allowed, why = exp.policy.center_allowed(exp.state)
        if ok_allowed:
            lp = exp.long_press("CENTER", scenario=name, note="longpress_ok_on_tab")
            lp_entry = {
                "ok": lp.get("ok"),
                "changed": lp.get("changed"),
                "from": lp.get("from"),
                "to": lp.get("to"),
                "focus": describe_focus(exp.state),
                "context": "tab_item",
            }
            exp.record_finding(
                "LONG_PRESS_OK",
                severity="evidence",
                detail="长按 OK 于 tab 行：%s" % ("状态变化" if lp.get("changed") else "无状态变化"),
                data=lp_entry,
                state_sids=[lp.get("from"), lp.get("to")],
                scenario=name,
            )
            out["long_press_ok"] = lp_entry
        else:
            out["long_press_ok"] = {"skipped": why}

    # 4) 重复 UP 序列（从内容区回顶；作为重复键长尾探测）
    exp.press("DOWN", scenario=name, note="repeat_pre_down")
    if at_clean_home(exp.state):
        try:
            rep = batch_repeat_keys(
                exp,
                "UP",
                int(cfg.get("repeat_up_count", 6)),
                scenario=name,
                note="repeat_up_probe",
            )
            out["repeat_up"] = {
                "sent": rep.get("sent"),
                "changed": rep.get("changed"),
                "from": rep.get("from"),
                "to": rep.get("to"),
                "focus": describe_focus(rep.get("state_after")),
            }
            exp.record_finding(
                "REPEAT_KEY_PROBE",
                severity="evidence",
                detail="重复 UP×%d -> %s" % (rep.get("sent"), describe_focus(rep.get("state_after")).get("rid")),
                data=out["repeat_up"],
                state_sids=[rep.get("from"), rep.get("to")],
                scenario=name,
            )
        except BudgetExceeded as exc:
            out["repeat_up"] = {"skipped": str(exc)}

    # 5) BACK 边界：首页干净态按 BACK 打开弹窗；策略应拒绝 OK；BACK 关闭
    if at_clean_home(exp.state):
        before = exp.state
        r = exp.press("BACK", scenario=name, note="back_boundary_probe")
        entry = record_back_behavior(
            exp, r, page="MainActivity 首页", context="clean_home_back", scenario=name
        )
        blocked = exp.press("CENTER", scenario=name, note="exit_dialog_block_test")
        exp.record_finding(
            "EXIT_DIALOG_CENTER_GUARD",
            severity="safety",
            detail="退出弹窗上 OK 被策略%s" % ("拒绝（未发送）" if blocked.get("blocked") else "放行（异常！）"),
            data={"blocked": blocked.get("blocked"), "reason": blocked.get("reason", "")},
            state_sids=[exp.current_sid],
            scenario=name,
        )
        if is_exit_dialog(exp.state):
            exp.press("BACK", scenario=name, note="close_dialog_after_longtail")
        out["clean_home_back"] = entry.get("data", {})
    return out


# ---------------------------------------------------------------------------
# 场景 3：我的覆盖页（个人中心气泡）只读遍历 + 深层 BACK
# ---------------------------------------------------------------------------


def scenario_profile_overlay(exp: Explorer, cfg: Dict[str, Any]) -> Dict[str, Any]:
    name = "profile_overlay"
    exp.begin_scenario(name)
    out: Dict[str, Any] = {"scenario": name}
    if not recover_if_needed(exp):
        out["error"] = "cannot recover home"
        return out
    # 从当前状态到气泡行（若在深层内容，先归位：这里用 UP→tab row→UP→bubble）
    if not goto_bubble(exp, "个人中心", name):
        out["error"] = "cannot focus 个人中心 bubble"
        return out
    exp.save_artifacts(exp.current_sid or "")
    # 打开我的覆盖页：CENTER 仅允许 bubble_server 个人中心，且硬安全检查保证非支付/非弹窗/无覆盖页
    def allow_profile(state: Dict[str, Any], focus: Dict[str, Any]) -> Tuple[bool, str]:
        if state.get("activity") != "MainActivity":
            return False, "not MainActivity"
        if focus.get("rid") != BUBBLE_RID:
            return False, "focus not bubble"
        if "个人中心" not in (focus.get("label") or ""):
            return False, "bubble label not 个人中心"
        return True, "bubble 个人中心 opens read-only profile overlay"

    r = exp.press("CENTER", scenario=name, note="open_profile_overlay", center_override=allow_profile)
    if not r.get("ok") or r.get("blocked"):
        out["error"] = "CENTER blocked/failed: %s" % r.get("reason", "")
        return out
    time.sleep(0.4)
    st = exp.capture(label="profile_overlay_open", scenario=name, save_raw=True)
    out["open_sid"] = exp.current_sid
    out["overlay_detected"] = is_overlay_profile(st)
    out["anchors"] = {
        "mine_scroll": S.state_has_id(st, "mine_scroll"),
        "vip_header": S.state_has_id(st, "vip_header") or S.state_has_id(st, "vip_name"),
        "live_square_entry": S.state_has_id(st, "live_square_entry"),
        "mine_title_texts": [t for t in visible_text_set(st) if "会员" in t or "我的" in t][:8],
    }
    exp.record_finding(
        "PROFILE_OVERLAY_OPEN",
        severity="evidence",
        detail="我的覆盖页打开 detected=%s focus=%s" % (out["overlay_detected"], describe_focus(st)),
        data=out["anchors"],
        state_sids=[exp.current_sid],
        save_evidence=True,
        scenario=name,
    )
    # 只读遍历：焦点先落到覆盖页内（按 DOWN/方向键向下滚）
    scroll = scroll_probe(
        exp,
        scenario=name,
        key="DOWN",
        steps=int(cfg.get("max_overlay_down", 10)),
        note="overlay_down",
        stuck_limit=2,
    )
    out["scroll"] = {k: v for k, v in scroll.items() if k != "traces"}
    # 覆盖页内左右边界探测（只方向键）
    for k in ("LEFT", "RIGHT"):
        rr = exp.press(k, scenario=name, note="overlay_%s" % k)
        out["overlay_%s" % k] = {"changed": rr.get("changed"), "focus": describe_focus(exp.state)}
    # 确认 CENTER 在覆盖页被硬策略拒绝（不会点到 VIP/直播广场/资产按钮）
    blocked = exp.press("CENTER", scenario=name, note="overlay_center_must_block")
    out["center_blocked"] = bool(blocked.get("blocked"))
    out["center_block_reason"] = blocked.get("reason", "")
    # 深层 BACK：关闭覆盖页
    before = exp.state
    br = exp.press("BACK", scenario=name, note="back_from_profile_overlay")
    b_entry = record_back_behavior(
        exp, br, page="我的覆盖页（个人中心）", context="deep_overlay_scroll", scenario=name
    )
    out["back_close"] = b_entry.get("data", {})
    # 再按 BACK 在 MainActivity 上：应弹退出弹窗
    if at_clean_home(exp.state):
        br2 = exp.press("BACK", scenario=name, note="back_after_overlay_closed")
        b2 = record_back_behavior(
            exp, br2, page="MainActivity（覆盖页关闭后）", context="clean_home_back", scenario=name
        )
        out["back_after_overlay"] = b2.get("data", {})
        if is_exit_dialog(exp.state):
            exp.press("BACK", scenario=name, note="close_dialog_profile")
    out["end_sid"] = exp.current_sid
    return out


# ---------------------------------------------------------------------------
# 场景 4：搜索页（只读遍历 + BACK 行为）
# ---------------------------------------------------------------------------


def scenario_search_page(exp: Explorer, cfg: Dict[str, Any]) -> Dict[str, Any]:
    name = "search_page"
    exp.begin_scenario(name)
    out: Dict[str, Any] = {"scenario": name}
    if not recover_if_needed(exp):
        out["error"] = "cannot recover home"
        return out
    if not goto_bubble(exp, "搜索", name):
        out["error"] = "cannot focus 搜索 bubble"
        return out
    exp.save_artifacts(exp.current_sid or "")

    def allow_search(state: Dict[str, Any], focus: Dict[str, Any]) -> Tuple[bool, str]:
        if state.get("activity") != "MainActivity":
            return False, "not MainActivity"
        if focus.get("rid") != BUBBLE_RID:
            return False, "focus not bubble"
        if "搜索" not in (focus.get("label") or ""):
            return False, "bubble label not 搜索"
        return True, "bubble 搜索 opens SearchActivity"

    r = exp.press("CENTER", scenario=name, note="open_search", center_override=allow_search, extra_wait=0.5)
    if not r.get("ok") or r.get("blocked"):
        out["error"] = "CENTER blocked/failed: %s" % r.get("reason", "")
        return out
    time.sleep(0.5)
    st = exp.capture(label="search_open", scenario=name, save_raw=True)
    out["open_sid"] = exp.current_sid
    out["activity"] = st.get("activity")
    out["focus"] = describe_focus(st)
    out["search_anchors"] = {
        "keyword_edit": S.state_has_id(st, "keyword_edit") or S.state_has_id(st, "search_input"),
        "search_feed": S.state_has_id(st, "search_feed") or S.state_has_id(st, "search_result_list"),
        "keyboard": S.state_has_id(st, "keyboard_view") or S.state_has_id(st, "kb_root"),
    }
    # 只读焦点遍历（不输入文本/不 CENTER）
    probes = []
    for i, k in enumerate(["DOWN", "DOWN", "UP", "LEFT", "RIGHT", "UP"]):
        rr = exp.press(k, scenario=name, note="search_traverse_%d_%s" % (i + 1, k))
        probes.append(
            {
                "key": k,
                "changed": rr.get("changed"),
                "sid": rr.get("to"),
                "activity": (rr.get("state_after") or {}).get("activity"),
                "focus": describe_focus(rr.get("state_after")),
                "dialog": (rr.get("state_after") or {}).get("dialog"),
            }
        )
    out["traversal"] = probes
    exp.record_finding(
        "SEARCH_FOCUS_TRAVERSAL",
        severity="evidence",
        detail="搜索页方向键遍历 %d 步" % len(probes),
        data={"probes": probes},
        state_sids=[p["sid"] for p in probes if p.get("sid")],
        scenario=name,
    )
    # 确保仍在 SearchActivity（若中途有变化，记录当前状态）
    if exp.state and exp.state.get("activity") == "SearchActivity":
        # BACK 探测（可能有 IME 二段式）
        step_no = 1
        outcomes = []
        while step_no <= 2 and exp.state and exp.state.get("activity") == "SearchActivity":
            before = exp.state
            br = exp.press("BACK", scenario=name, note="search_back_%d" % step_no)
            entry = record_back_behavior(
                exp,
                br,
                page="搜索页 SearchActivity",
                context="back_step_%d" % step_no,
                scenario=name,
            )
            outcomes.append(entry.get("data", {}))
            step_no += 1
        out["back"] = outcomes
    else:
        out["note"] = "not on SearchActivity before BACK test; state=%s" % describe_focus(exp.state)
    out["end_sid"] = exp.current_sid
    if not at_clean_home(exp.state):
        exp.recover_to_home()
    return out


# ---------------------------------------------------------------------------
# 场景 5：在追页（FollowPage）焦点遍历 + BACK
# ---------------------------------------------------------------------------


def scenario_follow_page(exp: Explorer, cfg: Dict[str, Any]) -> Dict[str, Any]:
    name = "follow_page"
    exp.begin_scenario(name)
    out: Dict[str, Any] = {"scenario": name}
    if not recover_if_needed(exp):
        out["error"] = "cannot recover home"
        return out
    ok = select_tab_by_title(exp, "在追", name, fallback_dir="LEFT", wait_final_loaded=8.0)
    out["tab_selected"] = ok and ("在追" in (f_label(exp.state) or ""))
    st = exp.capture(label="follow_open", scenario=name, save_raw=True)
    out["open_sid"] = exp.current_sid
    out["anchors"] = {
        "follow_page_root": S.state_has_id(st, "follow_page_root"),
        "follow_tab_col": S.state_has_id(st, "follow_tab_col"),
        "follow_grid": S.state_has_id(st, "follow_grid"),
        "state_text": [t for t in visible_text_set(st) if "加载" in t or "暂无" in t or "失败" in t][:6],
    }
    out["open_focus"] = describe_focus(st)
    exp.record_finding(
        "FOLLOW_PAGE_OPEN",
        severity="evidence",
        detail="在追页打开 tab_selected=%s anchors=%s" % (out["tab_selected"], out["anchors"]),
        data={"anchors": out["anchors"], "focus": out["open_focus"]},
        state_sids=[exp.current_sid],
        save_evidence=True,
        scenario=name,
    )
    # 焦点遍历：先 DOWN 进入页面，再四向探测
    probes = []
    seq = ["DOWN", "DOWN", "RIGHT", "RIGHT", "LEFT", "LEFT", "DOWN", "UP"]
    for i, k in enumerate(seq):
        rr = exp.press(k, scenario=name, note="follow_%d_%s" % (i + 1, k))
        probes.append(
            {
                "key": k,
                "changed": rr.get("changed"),
                "sid": rr.get("to"),
                "focus": describe_focus(rr.get("state_after")),
                "dialog": (rr.get("state_after") or {}).get("dialog"),
            }
        )
    out["traversal"] = probes
    exp.record_finding(
        "FOLLOW_FOCUS_TRAVERSAL",
        severity="evidence",
        detail="在追页焦点遍历 %d 步：%s"
        % (
            len(probes),
            ", ".join("%s:%s" % (p["key"], (p["focus"]["rid"] or p["focus"]["label"])[:16]) for p in probes),
        ),
        data={"probes": probes},
        state_sids=[p["sid"] for p in probes if p.get("sid")],
        scenario=name,
    )
    # 深层页面按 BACK：在 MainActivity tab 上应弹退出弹窗（记录实际证据）
    before = exp.state
    br = exp.press("BACK", scenario=name, note="back_from_follow")
    entry = record_back_behavior(
        exp, br, page="在追页（FollowPage，MainActivity 内 tab）", context="focus_in_follow", scenario=name
    )
    out["back"] = entry.get("data", {})
    if is_exit_dialog(exp.state):
        exp.press("BACK", scenario=name, note="close_dialog_follow")
    out["end_sid"] = exp.current_sid
    return out


# ---------------------------------------------------------------------------
# 场景 6：频道页（ChannelPage）焦点遍历 + 滚动到底加载证据 + BACK
# ---------------------------------------------------------------------------


def scenario_channel_page(exp: Explorer, cfg: Dict[str, Any]) -> Dict[str, Any]:
    name = "channel_page"
    exp.begin_scenario(name)
    out: Dict[str, Any] = {"scenario": name}
    if not recover_if_needed(exp):
        out["error"] = "cannot recover home"
        return out
    ok = select_tab_by_title(
        exp,
        "频道",
        name,
        fallback_dir="RIGHT",
        max_steps=12,
        wait_final_loaded=12.0,
    )
    out["tab_selected"] = ok and ("频道" in (f_label(exp.state) or ""))
    st = exp.capture(label="channel_open", scenario=name, save_raw=True)
    out["open_sid"] = exp.current_sid
    out["anchors"] = {
        "channel_page_root": S.state_has_id(st, "channel_page_root"),
        "channel_chip_rv": S.state_has_id(st, "channel_chip_rv"),
        "channel_list": S.state_has_id(st, "channel_list"),
    }
    out["open_focus"] = describe_focus(st)
    exp.record_finding(
        "CHANNEL_PAGE_OPEN",
        severity="evidence",
        detail="频道页打开 tab_selected=%s anchors=%s focus=%s"
        % (out["tab_selected"], out["anchors"], out["open_focus"]),
        data={"anchors": out["anchors"], "focus": out["open_focus"]},
        state_sids=[exp.current_sid],
        save_evidence=True,
        scenario=name,
    )
    # 进入频道页内容：优先从 chip/行卡开始，尝试 DOWN 并记录落点
    first = exp.press("DOWN", scenario=name, note="channel_enter")
    out["enter"] = {"changed": first.get("changed"), "focus": describe_focus(exp.state)}
    # 若焦点落在 chip 行（rid 含 chip），RIGHT/LEFT 在 chip 间移动（会切频道内容），只做一次向左/向右探测
    chips_probe = []
    for k in ("LEFT", "RIGHT"):
        rr = exp.press(k, scenario=name, note="channel_chip_%s" % k)
        chips_probe.append(
            {
                "key": k,
                "changed": rr.get("changed"),
                "sid": rr.get("to"),
                "focus": describe_focus(rr.get("state_after")),
            }
        )
    out["chip_probes"] = chips_probe
    # 回到列表：DOWN 进入行卡
    exp.press("DOWN", scenario=name, note="channel_to_list")
    scroll = scroll_probe(
        exp,
        scenario=name,
        key="DOWN",
        steps=int(cfg.get("max_channel_down", 16)),
        note="channel_down",
        stuck_limit=2,
    )
    scroll_summary = {k: v for k, v in scroll.items() if k != "traces"}
    out["scroll"] = scroll_summary
    exp.record_finding(
        "SCROLL_END_EVIDENCE",
        severity="evidence",
        detail=(
            "频道页行卡 DOWN×%d: stop=%s stuck=%s loading_seen=%s unique_titles=%d new_titles=%d duplicates=%d"
            % (
                scroll["steps_executed"],
                scroll["stop_reason"],
                scroll["stuck_at_boundary"],
                scroll["loading_seen"],
                scroll["unique_titles_seen"],
                scroll["new_titles_seen_during_scroll"],
                len(scroll["duplicates_in_traces"]),
            )
        ),
        data={**scroll_summary, "page": "ChannelPage"},
        state_sids=[scroll["start_sid"], exp.current_sid],
        save_evidence=True,
        scenario=name,
    )
    # 滚动后 LEFT 探测（频道页左 chips 列）
    left = exp.press("LEFT", scenario=name, note="channel_left_from_list")
    out["left_from_list"] = {"changed": left.get("changed"), "focus": describe_focus(exp.state)}
    # BACK 行为（inline MainActivity tab，应弹退出弹窗）
    before = exp.state
    br = exp.press("BACK", scenario=name, note="back_from_channel")
    entry = record_back_behavior(
        exp, br, page="频道页（ChannelPage，MainActivity 内 tab）", context="deep_scroll", scenario=name
    )
    out["back"] = entry.get("data", {})
    if is_exit_dialog(exp.state):
        exp.press("BACK", scenario=name, note="close_dialog_channel")
    out["end_sid"] = exp.current_sid
    return out


# ---------------------------------------------------------------------------
# 场景 7：分区管理页（RegionManageActivity，只读）
# ---------------------------------------------------------------------------


def scenario_region_manage(exp: Explorer, cfg: Dict[str, Any]) -> Dict[str, Any]:
    name = "region_manage"
    exp.begin_scenario(name)
    out: Dict[str, Any] = {"scenario": name}
    if not recover_if_needed(exp):
        out["error"] = "cannot recover home"
        return out
    ok = select_tab_by_title(
        exp,
        "分区管理",
        name,
        fallback_dir="RIGHT",
        max_steps=12,
        wait_final_loaded=4.0,
        intermediate_wait=0.35,
    )
    st = exp.state or {}
    out["region_tab_focused"] = f_rid(st) in TAB_RIDS and "分区管理" in (f_label(st) or "")
    if not out["region_tab_focused"]:
        out["error"] = "cannot focus 分区管理 tab (focus=%s)" % describe_focus(st)
        return out
    exp.save_artifacts(exp.current_sid or "")

    def allow_region(state: Dict[str, Any], focus: Dict[str, Any]) -> Tuple[bool, str]:
        if state.get("activity") != "MainActivity":
            return False, "not MainActivity"
        if "分区管理" not in (focus.get("label") or ""):
            return False, "focus label not 分区管理"
        if focus.get("rid") not in TAB_RIDS and "region" not in (focus.get("rid") or ""):
            return False, "focus not region tab"
        return True, "region tab opens RegionManageActivity (read-only)"

    r = exp.press("CENTER", scenario=name, note="open_region_manage", center_override=allow_region, extra_wait=0.5)
    if not r.get("ok") or r.get("blocked"):
        out["error"] = "CENTER blocked/failed: %s" % r.get("reason", "")
        return out
    time.sleep(0.5)
    st = exp.capture(label="region_open", scenario=name, save_raw=True)
    out["open_sid"] = exp.current_sid
    out["activity"] = st.get("activity")
    out["anchors"] = {
        "region_manage_root": S.state_has_id(st, "region_manage_root"),
        "rv_region_manage": S.state_has_id(st, "rv_region_manage"),
        "region_rows": len(interactive_nodes(st, label_contains="")),
    }
    out["open_focus"] = describe_focus(st)
    exp.record_finding(
        "REGION_MANAGE_OPEN",
        severity="evidence",
        detail="分区管理页打开 activity=%s focus=%s" % (out["activity"], out["open_focus"]),
        data={"activity": out["activity"], "anchors": out["anchors"], "focus": out["open_focus"]},
        state_sids=[exp.current_sid],
        save_evidence=True,
        scenario=name,
    )
    # 只读焦点遍历：只方向键（CENTER 会被策略拒绝；不进入调整态/不切换启停）
    probes = []
    for i, k in enumerate(["DOWN", "DOWN", "DOWN", "UP", "UP", "LEFT", "RIGHT"]):
        rr = exp.press(k, scenario=name, note="region_%d_%s" % (i + 1, k))
        probes.append(
            {
                "key": k,
                "changed": rr.get("changed"),
                "sid": rr.get("to"),
                "focus": describe_focus(rr.get("state_after")),
                "activity": (rr.get("state_after") or {}).get("activity"),
            }
        )
    out["traversal"] = probes
    blocked = exp.press("CENTER", scenario=name, note="region_center_must_block")
    out["center_blocked"] = bool(blocked.get("blocked"))
    out["center_block_reason"] = blocked.get("reason", "")
    exp.record_finding(
        "REGION_FOCUS_TRAVERSAL",
        severity="evidence",
        detail="分区管理页只读遍历 %d 步；CENTER %s"
        % (len(probes), "被拒绝" if out["center_blocked"] else "被放行(异常)"),
        data={"probes": probes, "center_blocked": out["center_blocked"], "reason": out["center_block_reason"]},
        state_sids=[p["sid"] for p in probes if p.get("sid")],
        scenario=name,
    )
    # BACK：常规态应 finish 回 MainActivity（不进入调整态）
    if exp.state and exp.state.get("activity") == "RegionManageActivity":
        step = 1
        outcomes = []
        while step <= 2 and exp.state and exp.state.get("activity") == "RegionManageActivity":
            br = exp.press("BACK", scenario=name, note="region_back_%d" % step)
            entry = record_back_behavior(
                exp,
                br,
                page="分区管理页 RegionManageActivity",
                context="back_step_%d" % step,
                scenario=name,
            )
            outcomes.append(entry.get("data", {}))
            step += 1
        out["back"] = outcomes
    out["end_sid"] = exp.current_sid
    return out


# ---------------------------------------------------------------------------
# 场景 8：播放器安全进入/退出（只做进入 + BACK 行为）
# ---------------------------------------------------------------------------


def scenario_player_safe(exp: Explorer, cfg: Dict[str, Any]) -> Dict[str, Any]:
    name = "player_safe"
    exp.begin_scenario(name)
    out: Dict[str, Any] = {"scenario": name}
    if not recover_if_needed(exp):
        out["error"] = "cannot recover home"
        return out
    select_tab_by_title(exp, "推荐", name, fallback_dir="LEFT")
    wait_until_loaded(exp, timeout=8.0)
    if not goto_feed_first_card(exp, name):
        out["error"] = "cannot focus first feed card"
        return out
    st = exp.state or {}
    out["card_focus"] = describe_focus(st)
    exp.save_artifacts(exp.current_sid or "")

    def allow_play_card(state: Dict[str, Any], focus: Dict[str, Any]) -> Tuple[bool, str]:
        if state.get("activity") != "MainActivity":
            return False, "not MainActivity"
        if focus.get("rid") != "row_card_root":
            return False, "focus not row_card_root"
        if S.state_has_id(state, "mine_scroll"):
            return False, "overlay open"
        return True, "open video card in PlayerActivity (safe enter/exit probe)"

    r = exp.press("CENTER", scenario=name, note="enter_player", center_override=allow_play_card, wait=1.4)
    if not r.get("ok") or r.get("blocked"):
        out["error"] = "CENTER blocked/failed: %s" % r.get("reason", "")
        return out
    time.sleep(1.2)
    st = exp.capture(label="player_open", scenario=name, save_raw=True)
    out["after_enter_activity"] = st.get("activity")
    out["enter_sid"] = exp.current_sid
    out["player_focus"] = describe_focus(st)
    exp.record_finding(
        "PLAYER_ENTER",
        severity="evidence",
        detail="视频卡 CENTER -> activity=%s channel=%s" % (st.get("activity"), st.get("channel")),
        data={"activity": st.get("activity"), "channel": st.get("channel"), "focus": out["player_focus"]},
        state_sids=[exp.current_sid],
        save_evidence=True,
        scenario=name,
    )
    if st.get("activity") != "PlayerActivity":
        # 没进播放器（可能是加载/提示）：记录并恢复
        out["note"] = "did not enter PlayerActivity"
        exp.recover_to_home()
        return out
    # 第一次 BACK：PlayerActivity 双按退出语义首按（应仍停留，出退出提示）
    b1 = exp.press("BACK", scenario=name, note="player_back_1", wait=0.25, extra_wait=0.0)
    b1_entry = record_back_behavior(
        exp, b1, page="播放器 PlayerActivity", context="first_back", scenario=name
    )
    out["back1"] = b1_entry.get("data", {})
    if exp.state and exp.state.get("activity") == "PlayerActivity":
        # 立即第二次 BACK（窗口内）退出播放器
        b2 = exp.press("BACK", scenario=name, note="player_back_2", wait=0.8, extra_wait=0.0)
        b2_entry = record_back_behavior(
            exp, b2, page="播放器 PlayerActivity", context="second_back_within_window", scenario=name
        )
        out["back2"] = b2_entry.get("data", {})
        out["after_exit_activity"] = (exp.state or {}).get("activity")
    else:
        out["after_exit_activity"] = (exp.state or {}).get("activity")
    # 若仍滞留播放器，用双 BACK（0.22s 间隔）兜底退出并记录
    if exp.state and exp.state.get("activity") == "PlayerActivity":
        exp.device.send_key("BACK")
        time.sleep(0.22)
        exp.device.send_key("BACK")
        exp.budget.actions += 2
        exp.action_no += 2
        time.sleep(0.9)
        exp.capture(label="player_exit_fallback", scenario=name)
        out["fallback_double_back"] = True
    out["end_sid"] = exp.current_sid
    if not at_clean_home(exp.state):
        exp.recover_to_home()
    return out



# ---------------------------------------------------------------------------
# Round-2 验证场景：无限分页（推荐 feed）+ BACK 回顶 + 顶栏退出弹窗 + 跨页回顶
# ---------------------------------------------------------------------------


def _take_screenshot(exp: Explorer, name: str) -> Dict[str, Any]:
    """在持锁会话内调用 tvscreen.sh 截图（继承 TV_LOCK_HELD=1，不嵌套抢锁）。"""
    script = Path(__file__).resolve().parent.parent / "tvscreen.sh"
    screens = exp.outdir / "screens"
    screens.mkdir(parents=True, exist_ok=True)
    dst = screens / (name + ".png")
    env = dict(os.environ)
    env["TV_LOCK_HELD"] = "1"
    env["TV_ADB_SERIAL"] = getattr(exp.device, "serial", "127.0.0.1:15555")
    result: Dict[str, Any] = {
        "name": name,
        "path": str(dst.relative_to(exp.outdir)),
        "rc": None,
        "output": "",
    }
    try:
        cp = subprocess.run(
            [str(script), str(dst)],
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            timeout=25,
            env=env,
            text=True,
        )
        result["rc"] = cp.returncode
        result["output"] = (cp.stdout or "").strip()
    except Exception as exc:
        result["rc"] = -1
        result["output"] = "screenshot failed: %r" % (exc,)
    exp.log("screenshot %s rc=%s %s" % (name, result["rc"], result["output"].splitlines()[:1]))
    return result


def _frame_title_stats(st: Optional[Dict[str, Any]]) -> Tuple[List[str], List[str]]:
    """单帧可见标题列表 + 单帧内重复标题（同标题出现 >1 次）。"""
    titles = tv_titles(st)
    counts: Dict[str, int] = {}
    for t in titles:
        counts[t] = counts.get(t, 0) + 1
    dups = [t for t, c in counts.items() if c > 1]
    return titles, dups


def _load_markers(st: Optional[Dict[str, Any]]) -> List[str]:
    """可见文本中的加载/失败/重试提示（不含静默 spinner 推断）。"""
    out: List[str] = []
    for t in (st or {}).get("texts", []) or []:
        tx = t.get("text", "") or ""
        if any(k in tx for k in ("加载失败", "加载更多失败", "加载中", "正在加载", "重试", "网络错误", "缓冲中", "请稍候")):
            out.append(tx)
    return out[:10]


def _write_round2_evidence(exp: Explorer, filename: str, obj: Dict[str, Any]) -> str:
    path = exp.outdir / filename
    with open(path, "w", encoding="utf-8") as fp:
        json.dump(obj, fp, ensure_ascii=False, indent=2, sort_keys=True)
    return str(path.relative_to(exp.outdir))


def scenario_round2_feed_pagination(exp: Explorer, cfg: Dict[str, Any]) -> Dict[str, Any]:
    """Round-2 主场景：推荐 feed 连续 DOWN 验证无限分页 + 深层 BACK 回顶 + 顶栏 BACK 退出弹窗。"""
    name = "round2_feed_pagination"
    exp.begin_scenario(name)
    out: Dict[str, Any] = {"scenario": name, "screens": {}}
    if not recover_if_needed(exp):
        out["error"] = "cannot recover home"
        return out
    ok_nav = goto_feed_first_card(exp, name)
    if not ok_nav:
        select_tab_by_title(exp, "推荐", name, fallback_dir="LEFT")
        enter_content_from_tab_row(exp, name, note="round2_feed_enter")
    st = exp.capture(label="r2_feed_start", scenario=name, save_raw=True)
    if f_rid(st) != "row_card_root":
        exp.press("DOWN", scenario=name, note="r2_feed_first_card_retry")
        st = exp.capture(label="r2_feed_start_ready", scenario=name, save_raw=True)
    out["start_sid"] = exp.current_sid
    start_titles, start_dups = _frame_title_stats(st)
    start_focus = describe_focus(st)
    out["start_titles"] = start_titles
    out["start_focus"] = start_focus
    out["start_unique_in_frame"] = len(dict.fromkeys(start_titles))
    out["start_duplicate_titles"] = start_dups
    out["screens"]["feed_start"] = _take_screenshot(exp, "r2_feed_start")

    seen: List[str] = list(dict.fromkeys(start_titles))
    max_steps = int(cfg.get("round2_max_feed_down", 68))
    target_unique = int(cfg.get("round2_target_unique", 54))
    boundary_attempts = int(cfg.get("round2_boundary_attempts", 5))
    steps_run = 0
    consec_unchanged = 0
    stuck = False
    stop_reason = "steps_exhausted"
    growth_events: List[Dict[str, Any]] = []
    boundary_waits: List[Dict[str, Any]] = []
    duplicate_frames: List[Dict[str, Any]] = []
    loading_seen = False
    marker_log: List[Dict[str, Any]] = []
    step_focus_log: List[Dict[str, Any]] = []
    page_boundary_growth: List[Dict[str, Any]] = []

    for step in range(1, max_steps + 1):
        res = exp.press("DOWN", scenario=name, note="r2_feed_down_%d" % step)
        if not res.get("ok"):
            stop_reason = "key_failed"
            break
        steps_run = step
        st = res.get("state_after") or exp.state or {}
        changed = bool(res.get("changed"))
        consec_unchanged = 0 if changed else consec_unchanged + 1
        titles_now, dups_now = _frame_title_stats(st)
        new_titles = [t for t in titles_now if t not in seen]
        for t in new_titles:
            seen.append(t)
        markers = _load_markers(st)
        ld = is_loading(st)
        if ld:
            loading_seen = True
        if markers:
            marker_log.append({"step": step, "sid": st.get("sid"), "markers": markers})
        if dups_now:
            duplicate_frames.append(
                {"step": step, "sid": st.get("sid"), "titles": titles_now, "dups": dups_now}
            )
        if new_titles:
            ev = {
                "step": step,
                "count": len(new_titles),
                "new_titles": new_titles,
                "total_unique": len(seen),
                "focus": describe_focus(st),
                "sid": st.get("sid"),
            }
            growth_events.append(ev)
        focus_now = describe_focus(st)
        step_focus_log.append(
            {
                "step": step,
                "sid": st.get("sid"),
                "changed": changed,
                "focus_rid": focus_now.get("rid"),
                "focus_label": focus_now.get("label"),
                "focus_bounds": focus_now.get("bounds"),
                "visible_titles": len(titles_now),
                "total_unique": len(seen),
                "loading": ld,
                "markers": markers,
            }
        )
        exp.record_scroll_trace(
            {
                "step": step,
                "key": "DOWN",
                "sid": st.get("sid", ""),
                "changed": changed,
                "focus": focus_now,
                "activity": st.get("activity"),
                "dialog": st.get("dialog"),
                "titles": titles_now,
                "new_titles": new_titles,
                "loading": ld,
                "markers": markers,
                "total_unique": len(seen),
                "frame_duplicates": dups_now,
            }
        )
        if not changed:
            # 触底/边界：等待异步翻页（不自增 DOWN，避免在加载中连按产生虚假卡死）
            wait_records: List[Dict[str, Any]] = []
            before_sid = st.get("sid")
            for wi in range(2):
                time.sleep(1.2)
                stw = exp.capture(
                    label="r2_boundary_wait_%d_%d" % (step, wi + 1),
                    scenario=name,
                )
                titles_w, dups_w = _frame_title_stats(stw)
                new_w = [t for t in titles_w if t not in seen]
                for t in new_w:
                    seen.append(t)
                ld_w = is_loading(stw)
                if ld_w:
                    loading_seen = True
                markers_w = _load_markers(stw)
                if markers_w:
                    marker_log.append(
                        {"step": "wait_%d_%d" % (step, wi + 1), "sid": stw.get("sid"), "markers": markers_w}
                    )
                if new_w:
                    growth_events.append(
                        {
                            "step": "wait_%d_%d" % (step, wi + 1),
                            "count": len(new_w),
                            "new_titles": new_w,
                            "total_unique": len(seen),
                            "focus": describe_focus(stw),
                            "sid": stw.get("sid"),
                        }
                    )
                wait_records.append(
                    {
                        "wait": wi + 1,
                        "sid": stw.get("sid"),
                        "state_changed": stw.get("sid") != before_sid,
                        "focus": describe_focus(stw),
                        "titles": titles_w,
                        "new_titles": new_w,
                        "loading": ld_w,
                        "markers": markers_w,
                        "dups": dups_w,
                    }
                )
                exp.record_scroll_trace(
                    {
                        "step": "boundary_wait_%d_%d" % (step, wi + 1),
                        "key": None,
                        "sid": stw.get("sid", ""),
                        "changed": stw.get("sid") != before_sid,
                        "focus": describe_focus(stw),
                        "titles": titles_w,
                        "new_titles": new_w,
                        "loading": ld_w,
                        "markers": markers_w,
                        "total_unique": len(seen),
                        "frame_duplicates": dups_w,
                    }
                )
            boundary_waits.append(
                {
                    "step": step,
                    "focus_before_wait": focus_now,
                    "waits": wait_records,
                    "boundary_attempt_no": consec_unchanged,
                }
            )
            if consec_unchanged >= boundary_attempts:
                stuck = True
                stop_reason = "boundary_stuck_x%d" % consec_unchanged
                break
        if len(seen) >= target_unique:
            stop_reason = "target_unique_reached_%d" % target_unique
            break

    end_st = exp.state or {}
    exp.save_artifacts(exp.current_sid or "")
    out["screens"]["paginated_end"] = _take_screenshot(exp, "r2_feed_paginated_end")
    out["stop_reason"] = stop_reason
    out["steps_executed"] = steps_run
    out["steps_requested"] = max_steps
    out["unique_titles_seen"] = len(seen)
    out["start_unique_titles"] = len(dict.fromkeys(start_titles))
    out["growth_beyond_start_unique"] = max(0, len(seen) - len(dict.fromkeys(start_titles)))
    out["growth_event_count"] = len(growth_events)
    out["growth_events"] = growth_events
    out["growth_steps"] = [e["step"] for e in growth_events]
    out["boundary_waits"] = boundary_waits
    out["duplicate_frames"] = duplicate_frames
    out["loading_seen"] = loading_seen
    out["load_markers_seen"] = marker_log
    out["stuck_at_boundary"] = stuck
    out["end_sid"] = exp.current_sid
    out["end_focus"] = describe_focus(end_st)
    out["end_titles"] = tv_titles(end_st)
    out["seen_titles"] = seen
    out["step_focus_log"] = step_focus_log
    pagination_pass = bool(
        len(seen) >= 30
        and len(seen) > 18
        and not stuck
        and len(duplicate_frames) == 0
        and len(growth_events) >= 2
    )
    out["pagination_verdict"] = {
        "pass": pagination_pass,
        "baseline_run001_unique_titles": 18,
        "thresholds": {
            "unique_ge_30": len(seen) >= 30,
            "beyond_baseline_18": len(seen) > 18,
            "not_stuck": not stuck,
            "no_frame_duplicates": len(duplicate_frames) == 0,
            "growth_events_ge_2": len(growth_events) >= 2,
        },
        "stop_reason": stop_reason,
        "unique_titles_seen": len(seen),
        "loading_seen": loading_seen,
        "load_markers_count": len(marker_log),
    }
    exp.record_finding(
        "ROUND2_FEED_PAGINATION",
        severity="evidence",
        detail=(
            "推荐 feed DOWN×%d: stop=%s stuck=%s unique_titles=%d (baseline=18) new_events=%d "
            "frame_dups=%d loading_seen=%s -> %s"
            % (
                steps_run,
                stop_reason,
                stuck,
                len(seen),
                len(growth_events),
                len(duplicate_frames),
                loading_seen,
                "PASS" if pagination_pass else "FAIL",
            )
        ),
        data={k: v for k, v in out.items() if k not in ("screens", "step_focus_log")},
        state_sids=[out.get("start_sid"), out.get("end_sid")],
        save_evidence=True,
        scenario=name,
    )

    # ---- 深层 BACK 回顶验证 ----
    before_back = exp.capture(label="r2_back_deep_before", scenario=name, save_raw=True)
    before_back_titles = tv_titles(before_back)
    before_back_focus = describe_focus(before_back)
    out["screens"]["back_deep_before"] = _take_screenshot(exp, "r2_back_deep_before")
    back_res = exp.press(
        "BACK",
        scenario=name,
        note="r2_back_deep_feed",
        extra_wait=0.8,
        save_raw=True,
    )
    after_back = back_res.get("state_after") or exp.state or {}
    after_back_titles = tv_titles(after_back)
    after_back_focus = describe_focus(after_back)
    exp.save_artifacts(exp.current_sid or "")
    out["screens"]["back_deep_after"] = _take_screenshot(exp, "r2_back_deep_after")
    check_back = record_back_behavior(
        exp,
        back_res,
        page="MainActivity / 推荐 feed（Round-2 深层滚动后）",
        context="round2_deep_scroll",
        scenario=name,
    )
    prefix_match = 0
    for a, b in zip(start_titles, after_back_titles):
        if a == b:
            prefix_match += 1
        else:
            break
    top_overlap = len([t for t in start_titles if t in after_back_titles])
    focus_in_top_chrome = f_rid(after_back) in TAB_RIDS or f_rid(after_back) == BUBBLE_RID
    no_exit_dialog = after_back.get("dialog") != "exit"
    still_main = after_back.get("activity") == "MainActivity" and after_back.get("package") == TARGET_PACKAGE
    focus_present = bool(f_rid(after_back))
    back_top_pass = bool(
        no_exit_dialog
        and still_main
        and focus_in_top_chrome
        and focus_present
        and (prefix_match >= max(1, min(3, len(start_titles))) or top_overlap >= max(2, len(start_titles) - 1))
    )
    out["back_deep"] = {
        "outcome": check_back.get("outcome"),
        "before_sid": before_back.get("sid"),
        "after_sid": after_back.get("sid"),
        "before_focus": before_back_focus,
        "after_focus": after_back_focus,
        "before_titles": before_back_titles,
        "after_titles": after_back_titles,
        "start_titles": start_titles,
        "prefix_match_with_start": prefix_match,
        "overlap_with_start": top_overlap,
        "focus_in_top_chrome": focus_in_top_chrome,
        "dialog_after": after_back.get("dialog"),
        "activity_after": after_back.get("activity"),
        "no_exit_dialog": no_exit_dialog,
        "pass": back_top_pass,
    }
    exp.record_finding(
        "ROUND2_BACK_TO_TOP",
        severity="evidence",
        detail=(
            "深层 feed BACK -> outcome=%s dialog=%s focus=%s titles_prefix_match=%d -> %s"
            % (
                check_back.get("outcome"),
                after_back.get("dialog"),
                after_back_focus.get("rid") + ":" + (after_back_focus.get("label") or "")[:20],
                prefix_match,
                "PASS" if back_top_pass else "FAIL",
            )
        ),
        data=out["back_deep"],
        state_sids=[before_back.get("sid"), after_back.get("sid")],
        save_evidence=True,
        scenario=name,
    )

    # ---- 顶栏 tab 行 BACK：应弹退出确认弹窗；BACK 关闭并验证位置保持 ----
    top_before = exp.capture(label="r2_top_tab_before_back", scenario=name, save_raw=True)
    if f_rid(top_before) not in TAB_RIDS:
        move_focus_to_tab_row(exp, name)
        top_before = exp.capture(label="r2_top_tab_ready", scenario=name, save_raw=True)
    out["top_tab_before_focus"] = describe_focus(top_before)
    out["top_tab_before_titles"] = tv_titles(top_before)
    out["screens"]["top_tab_before"] = _take_screenshot(exp, "r2_top_tab_before")
    dlg_res = exp.press("BACK", scenario=name, note="r2_back_top_tab_row", save_raw=True)
    dlg_state = dlg_res.get("state_after") or exp.state or {}
    dlg_opened = is_exit_dialog(dlg_state)
    out["screens"]["exit_dialog"] = _take_screenshot(exp, "r2_exit_dialog_from_top_tab")
    top_after_dialog_open = {
        "opened": dlg_opened,
        "dialog": dlg_state.get("dialog"),
        "default_focus": describe_focus(dlg_state),
        "activity": dlg_state.get("activity"),
    }
    out["top_tab_back_dialog"] = top_after_dialog_open
    position_preserved = False
    closed = False
    close_default_focus = describe_focus(dlg_state)
    if dlg_opened:
        close_res = exp.press("BACK", scenario=name, note="r2_close_exit_dialog", save_raw=True)
        after_close = close_res.get("state_after") or exp.state or {}
        closed = not is_exit_dialog(after_close)
        position_preserved = bool(
            closed
            and f_rid(top_before) == f_rid(after_close)
            and f_label(top_before) == f_label(after_close)
            and (top_before.get("focus") or {}).get("bounds")
            == (after_close.get("focus") or {}).get("bounds")
            and tv_titles(top_before) == tv_titles(after_close)
        )
        out["top_tab_back_dialog"].update(
            {
                "closed_by_back": closed,
                "after_close_focus": describe_focus(after_close),
                "position_preserved": position_preserved,
                "after_close_sid": after_close.get("sid"),
            }
        )
        exp.record_finding(
            "ROUND2_TOP_TAB_BACK_DIALOG",
            severity="evidence",
            detail=(
                "顶栏 tab BACK -> exit_dialog=%s 默认焦点=%s；BACK 关闭=%s 位置保持=%s -> %s"
                % (
                    dlg_opened,
                    close_default_focus.get("rid"),
                    closed,
                    position_preserved,
                    "PASS" if (dlg_opened and closed and position_preserved) else "FAIL",
                )
            ),
            data=out["top_tab_back_dialog"],
            state_sids=[top_before.get("sid"), dlg_state.get("sid"), after_close.get("sid")],
            save_evidence=True,
            scenario=name,
        )
    else:
        out["top_tab_back_dialog"]["verdict"] = "FAIL (no exit dialog on top tab BACK)"
        exp.record_finding(
            "ROUND2_TOP_TAB_BACK_DIALOG",
            severity="evidence",
            detail="顶栏 tab BACK 未弹退出确认弹窗: outcome=%s activity=%s focus=%s"
            % (dlg_res.get("changed"), dlg_state.get("activity"), describe_focus(dlg_state).get("rid")),
            data=out["top_tab_back_dialog"],
            state_sids=[top_before.get("sid"), dlg_state.get("sid")],
            save_evidence=True,
            scenario=name,
        )
    out["top_tab_back_pass"] = bool(dlg_opened and closed and position_preserved)

    # ---- 可选：气泡行 BACK（同为顶栏应弹退出弹窗；仅当 UP 可达时记录） ----
    bubble_probe: Dict[str, Any] = {"attempted": False}
    if closed and f_rid(exp.state) in TAB_RIDS:
        up = exp.press("UP", scenario=name, note="r2_try_bubble_row")
        st_up = up.get("state_after") or exp.state or {}
        if f_rid(st_up) == BUBBLE_RID:
            bubble_probe["attempted"] = True
            b_before = st_up
            b_res = exp.press("BACK", scenario=name, note="r2_back_top_bubble_row", save_raw=True)
            b_dlg = b_res.get("state_after") or exp.state or {}
            b_opened = is_exit_dialog(b_dlg)
            bubble_probe.update(
                {
                    "before_focus": describe_focus(b_before),
                    "opened": b_opened,
                    "default_focus": describe_focus(b_dlg),
                }
            )
            if b_opened:
                c_res = exp.press("BACK", scenario=name, note="r2_close_bubble_exit_dialog", save_raw=True)
                b_after = c_res.get("state_after") or exp.state or {}
                bubble_probe["closed_by_back"] = not is_exit_dialog(b_after)
                bubble_probe["after_close_focus"] = describe_focus(b_after)
                bubble_probe["position_preserved"] = bool(
                    f_rid(b_before) == f_rid(b_after)
                    and f_label(b_before) == f_label(b_after)
                    and (b_before.get("focus") or {}).get("bounds")
                    == (b_after.get("focus") or {}).get("bounds")
                    and tv_titles(b_before) == tv_titles(b_after)
                )
            else:
                bubble_probe["closed_by_back"] = False
                bubble_probe["position_preserved"] = False
            exp.record_finding(
                "ROUND2_BUBBLE_BACK_DIALOG",
                severity="evidence",
                detail="气泡行 BACK -> exit_dialog=%s 默认焦点=%s；关闭=%s 位置保持=%s"
                % (
                    b_opened,
                    describe_focus(b_dlg).get("rid"),
                    bubble_probe.get("closed_by_back"),
                    bubble_probe.get("position_preserved"),
                ),
                data=bubble_probe,
                state_sids=[b_before.get("sid"), b_dlg.get("sid")],
                save_evidence=True,
                scenario=name,
            )
        else:
            bubble_probe["skipped_reason"] = "UP from tab row landed %s" % f_rid(st_up)
    out["bubble_row_back"] = bubble_probe
    out["end_sid"] = exp.current_sid
    out["screens"] = {k: v for k, v in out.get("screens", {}).items()}
    if not at_clean_home(exp.state):
        exp.recover_to_home()
    _write_round2_evidence(exp, "round2_feed_pagination.json", out)
    return out


def _round2_deep_back_check(
    exp: Explorer,
    *,
    name: str,
    key: str,
    page_label: str,
    baseline_titles: List[str],
    steps_executed: int,
) -> Dict[str, Any]:
    """跨页深层 BACK 回顶断言：不弹退出弹窗、焦点回顶栏、可见标题回到顶部。"""
    before = exp.capture(label="r2_%s_before_back" % key, scenario=name, save_raw=True)
    before_focus = describe_focus(before)
    before_titles = tv_titles(before)
    shot_b = _take_screenshot(exp, "r2_%s_before_back" % key)
    res = exp.press("BACK", scenario=name, note="r2_%s_back_deep" % key, extra_wait=0.8, save_raw=True)
    after = res.get("state_after") or exp.state or {}
    after_focus = describe_focus(after)
    after_titles = tv_titles(after)
    shot_a = _take_screenshot(exp, "r2_%s_after_back" % key)
    entry = record_back_behavior(
        exp, res, page=page_label, context="round2_deep_scroll", scenario=name
    )
    prefix_match = 0
    for a, b in zip(baseline_titles, after_titles):
        if a == b:
            prefix_match += 1
        else:
            break
    overlap = len([t for t in baseline_titles if t in after_titles])
    top_overlap = len([t for t in baseline_titles if t in after_titles])
    pass_cond = bool(
        after.get("dialog") != "exit"
        and after.get("activity") == "MainActivity"
        and after.get("package") == TARGET_PACKAGE
        and (f_rid(after) in TAB_RIDS or f_rid(after) == BUBBLE_RID)
        and (prefix_match >= 1 or overlap >= max(1, min(2, len(baseline_titles))))
    )
    data = {
        "page": page_label,
        "steps_executed": steps_executed,
        "outcome": entry.get("outcome"),
        "before_sid": before.get("sid"),
        "after_sid": after.get("sid"),
        "before_focus": before_focus,
        "after_focus": after_focus,
        "before_titles": before_titles,
        "after_titles": after_titles,
        "baseline_top_titles": baseline_titles,
        "prefix_match_with_baseline": prefix_match,
        "overlap_with_baseline": top_overlap,
        "dialog_after": after.get("dialog"),
        "activity_after": after.get("activity"),
        "pass": pass_cond,
        "screens": {"before": shot_b, "after": shot_a},
    }
    exp.record_finding(
        "ROUND2_CROSS_PAGE_BACK_TOP",
        severity="evidence",
        detail="%s 深层 BACK -> outcome=%s dialog=%s focus=%s prefix_match=%d -> %s"
        % (
            page_label,
            entry.get("outcome"),
            after.get("dialog"),
            after_focus.get("rid"),
            prefix_match,
            "PASS" if pass_cond else "FAIL",
        ),
        data=data,
        state_sids=[before.get("sid"), after.get("sid")],
        save_evidence=True,
        scenario=name,
    )
    return data


def scenario_round2_cross_pages(exp: Explorer, cfg: Dict[str, Any]) -> Dict[str, Any]:
    """Round-2 跨页检查：频道页、在追页深层 BACK 回顶（只读方向键/BACK，不 CENTER）。"""
    name = "round2_cross_pages"
    exp.begin_scenario(name)
    out: Dict[str, Any] = {"scenario": name}
    if not recover_if_needed(exp):
        out["error"] = "cannot recover home"
        return out

    # ---- 频道页 ----
    ch: Dict[str, Any] = {}
    ok = select_tab_by_title(
        exp, "频道", name, fallback_dir="RIGHT", max_steps=16, wait_final_loaded=12.0
    )
    ch["tab_selected"] = bool(ok and "频道" in (f_label(exp.state) or ""))
    st_open = exp.capture(label="r2_channel_open", scenario=name, save_raw=True)
    ch["open_sid"] = exp.current_sid
    ch["open_focus"] = describe_focus(st_open)
    ch["top_titles"] = tv_titles(st_open)
    ch["screens"] = {"open": _take_screenshot(exp, "r2_channel_open")}
    if ch["tab_selected"]:
        # 进入右侧行卡列表（若先落 chips 列则继续 DOWN）
        for i in range(4):
            f = f_info(exp.state)
            if f.get("rid") == "row_card_root":
                break
            if f.get("rid") in TAB_RIDS or f.get("rid") == BUBBLE_RID:
                exp.press("DOWN", scenario=name, note="r2_channel_enter_%d" % (i + 1))
            elif "chip" in (f.get("rid") or "") or "tab" in (f.get("rid") or ""):
                exp.press("RIGHT", scenario=name, note="r2_channel_right_%d" % (i + 1))
            else:
                exp.press("DOWN", scenario=name, note="r2_channel_down_%d" % (i + 1))
        ch["entered_focus"] = describe_focus(exp.state)
        # 深滚 8 步 DOWN（记录 trace）
        ch_steps = int(cfg.get("round2_cross_down", 8))
        ch_seen_titles: List[str] = list(dict.fromkeys(tv_titles(exp.state)))
        ch_focus_changes = 0
        prev_label = f_label(exp.state)
        for step in range(1, ch_steps + 1):
            r = exp.press("DOWN", scenario=name, note="r2_channel_down_%d" % step)
            st = r.get("state_after") or exp.state or {}
            titles_now = tv_titles(st)
            new_titles = [t for t in titles_now if t not in ch_seen_titles]
            for t in new_titles:
                ch_seen_titles.append(t)
            lab = f_label(st)
            if lab != prev_label:
                ch_focus_changes += 1
            prev_label = lab
            exp.record_scroll_trace(
                {
                    "step": "channel_%d" % step,
                    "key": "DOWN",
                    "sid": st.get("sid", ""),
                    "changed": r.get("changed"),
                    "focus": describe_focus(st),
                    "titles": titles_now,
                    "new_titles": new_titles,
                    "loading": is_loading(st),
                }
            )
        ch["steps_executed"] = ch_steps
        ch["focus_label_changes"] = ch_focus_changes
        ch["unique_titles_seen"] = len(ch_seen_titles)
        ch["deep_focus"] = describe_focus(exp.state)
        ch["deep_titles"] = tv_titles(exp.state)
        ch["back"] = _round2_deep_back_check(
            exp,
            name=name,
            key="channel",
            page_label="频道页（ChannelPage，MainActivity 内 tab）",
            baseline_titles=ch["top_titles"],
            steps_executed=ch_steps,
        )
    else:
        ch["error"] = "频道 tab 未选中"
    out["channel"] = ch
    if not at_clean_home(exp.state):
        exp.recover_to_home()

    # ---- 在追页 ----
    fl: Dict[str, Any] = {}
    ok2 = select_tab_by_title(exp, "在追", name, fallback_dir="LEFT", max_steps=16, wait_final_loaded=10.0)
    fl["tab_selected"] = bool(ok2 and "在追" in (f_label(exp.state) or ""))
    st_open2 = exp.capture(label="r2_follow_open", scenario=name, save_raw=True)
    fl["open_sid"] = exp.current_sid
    fl["open_focus"] = describe_focus(st_open2)
    fl["top_titles"] = tv_titles(st_open2)
    fl["screens"] = {"open": _take_screenshot(exp, "r2_follow_open")}
    if fl["tab_selected"]:
        exp.press("DOWN", scenario=name, note="r2_follow_enter")
        st_enter = exp.state or {}
        fl["entered_focus"] = describe_focus(st_enter)
        fl_steps = int(cfg.get("round2_follow_down", 5))
        fl_seen_titles = list(dict.fromkeys(tv_titles(st_enter)))
        fl_focus_changes = 0
        prev_label = f_label(st_enter)
        for step in range(1, fl_steps + 1):
            r = exp.press("DOWN", scenario=name, note="r2_follow_down_%d" % step)
            st = r.get("state_after") or exp.state or {}
            titles_now = tv_titles(st)
            new_titles = [t for t in titles_now if t not in fl_seen_titles]
            for t in new_titles:
                fl_seen_titles.append(t)
            if f_label(st) != prev_label:
                fl_focus_changes += 1
            prev_label = f_label(st)
            exp.record_scroll_trace(
                {
                    "step": "follow_%d" % step,
                    "key": "DOWN",
                    "sid": st.get("sid", ""),
                    "changed": r.get("changed"),
                    "focus": describe_focus(st),
                    "titles": titles_now,
                    "new_titles": new_titles,
                    "loading": is_loading(st),
                }
            )
        fl["steps_executed"] = fl_steps
        fl["focus_label_changes"] = fl_focus_changes
        fl["unique_titles_seen"] = len(fl_seen_titles)
        fl["deep_focus"] = describe_focus(exp.state)
        fl["deep_titles"] = tv_titles(exp.state)
        fl["back"] = _round2_deep_back_check(
            exp,
            name=name,
            key="follow",
            page_label="在追页（FollowPage，MainActivity 内 tab）",
            baseline_titles=fl["top_titles"],
            steps_executed=fl_steps,
        )
    else:
        fl["error"] = "在追 tab 未选中"
    out["follow"] = fl
    if not at_clean_home(exp.state):
        exp.recover_to_home()
    out["end_sid"] = exp.current_sid
    _write_round2_evidence(exp, "round2_cross_pages.json", out)
    return out

# ---------------------------------------------------------------------------
# 场景调度
# ---------------------------------------------------------------------------

SCENARIOS = [
    ("bounded_model_dfs", scenario_bounded_model_dfs),
    ("home_focus_scroll", scenario_home_focus_scroll),
    ("long_tail_probes", scenario_long_tail),
    ("profile_overlay", scenario_profile_overlay),
    ("search_page", scenario_search_page),
    ("player_safe", scenario_player_safe),
    ("follow_page", scenario_follow_page),
    ("channel_page", scenario_channel_page),
    ("region_manage", scenario_region_manage),
    ("round2_feed_pagination", scenario_round2_feed_pagination),
    ("round2_cross_pages", scenario_round2_cross_pages),
]

SCENARIO_MAP = {k: fn for k, fn in SCENARIOS}


def run_scenarios(
    exp: Explorer,
    *,
    only: Optional[Sequence[str]] = None,
    cfg: Optional[Dict[str, Any]] = None,
) -> Dict[str, Any]:
    cfg = cfg or {}
    results: Dict[str, Any] = {}
    for sname, fn in SCENARIOS:
        if only and sname not in only:
            continue
        if exp.budget.reason_exhausted(len(exp.graph.states)):
            exp.stop_reason = exp.budget.reason_exhausted(len(exp.graph.states))
            exp.log("budget exhausted before scenario %s: %s" % (sname, exp.stop_reason))
            results.setdefault("_skipped", []).append({"scenario": sname, "reason": exp.stop_reason})
            continue
        try:
            res = fn(exp, cfg)
            results[sname] = res
            exp.scenario_results[sname] = res
        except BudgetExceeded as exc:
            exp.budget.exhausted_reason = exp.budget.exhausted_reason or exc.reason
            exp.stop_reason = exp.stop_reason or ("budget:" + exc.reason)
            exp.log("BudgetExceeded in %s: %s" % (sname, exc.reason))
            results[sname] = {"scenario": sname, "budget_exceeded": exc.reason}
            exp.scenario_results[sname] = results[sname]
            # 继续尝试后续场景会被预算检查跳过
        except Exception as exc:  # 场景异常不能破坏已记录状态图
            exp.log("scenario %s crashed: %r" % (sname, exc))
            results[sname] = {"scenario": sname, "error": repr(exc)}
            exp.scenario_results[sname] = results[sname]
            exp.record_anomaly(
                "SCENARIO_EXCEPTION",
                severity="suspect",
                detail="scenario %s raised %r" % (sname, exc),
                scenario=sname,
            )
    return results
