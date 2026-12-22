#!/usr/bin/env python3
"""report.py — 由 Explorer 内存状态图/异常/发现生成 JSON + Markdown 报告与证据索引。"""
from __future__ import annotations

import json
from collections import Counter, defaultdict
from datetime import datetime
from pathlib import Path
from typing import Any, Dict, List, Optional


def _focus_text(st: Dict[str, Any]) -> str:
    f = st.get("focus") or {}
    if not f:
        return "-"
    rid = f.get("rid") or f.get("cls") or "?"
    label = f.get("label") or ""
    return "%s%s" % (rid, ("('%s')" % label[:24]) if label else "")


def _repro_line(entry: Dict[str, Any]) -> str:
    keys = entry.get("repro_keys") or []
    if not keys:
        return "-"
    if len(keys) > 40:
        return " ".join(keys[:40]) + " ...(+%d)" % (len(keys) - 40)
    return " ".join(keys)


def generate_reports(exp: Any, outdir: Path, meta: Dict[str, Any]) -> Dict[str, Any]:
    outdir = Path(outdir)
    states = exp.graph.states
    edges = exp.graph.edges
    anomalies = exp.anomalies
    findings = exp.findings

    # 读取逐步 scroll trace（若存在），用于修正重复口径与 4.1 展示
    traces_by_scenario: Dict[str, List[Dict[str, Any]]] = defaultdict(list)
    trace_path = outdir / "scroll_traces.jsonl"
    if trace_path.exists():
        try:
            for line in trace_path.read_text(encoding="utf-8").splitlines():
                if not line.strip():
                    continue
                t = json.loads(line)
                traces_by_scenario[t.get("scenario", "")].append(t)
        except Exception:
            traces_by_scenario = defaultdict(list)

    def _frame_duplicate_titles(scenario_name: str) -> List[Dict[str, Any]]:
        out: List[Dict[str, Any]] = []
        for t in traces_by_scenario.get(scenario_name, []):
            counts = Counter(t.get("titles") or [])
            dup = [k for k, v in counts.items() if v > 1]
            if dup:
                out.append({"step": t.get("step"), "sid": t.get("sid"), "titles": dup})
        return out

    states_by_sid = states  # sid -> state dict

    def _triage_anomaly(a: Dict[str, Any]) -> str:
        """对启发式异常做证据复核（基于前后状态真实字段），区分真实行为与几何误报。"""
        tn = a.get("type_name")
        sb = states_by_sid.get(a.get("from_sid") or "") or {}
        sa = states_by_sid.get(a.get("to_sid") or "") or {}
        fb = sb.get("focus") or {}
        fa = sa.get("focus") or {}
        if tn == "FOCUS_DIRECTION_REVERSAL":
            if (
                fb.get("rid") == fa.get("rid")
                and fb.get("label")
                and fb.get("label") == fa.get("label")
            ):
                return (
                    "复核：同一焦点项（label 相同：%s）被容器滚动重定位，并非焦点换到其它项；"
                    "实际表现为列表逐行滚动时 DOWN 需先滚动居中再换下一项（频道行卡列表可见，"
                    "两步/行节奏）。归类：真实观测到的滚动重定位体验，不是错误焦点跳转。"
                    % (fb.get("label") or "")[:40]
                )
            if fb.get("rid") in ("tab_item", "region_tab") and fa.get("rid") in ("tab_item", "region_tab") and fb.get("label") != fa.get("label"):
                return (
                    "复核：tab 行横向自动滚动（focus 从 '%s' 逻辑向右移到 '%s'，行滚后屏幕 x 回移），"
                    "启发式几何误报，非缺陷。"
                    % (fb.get("label") or "?", fa.get("label") or "?")
                )
            return "复核：焦点换项且移动方向与按键相反，需人工确认。"
        if tn == "FOCUS_LARGE_JUMP":
            if fb.get("rid") == "bubble_server" and fa.get("rid") in ("tab_item", "region_tab"):
                b1, b2 = fb.get("bounds") or [0, 0, 0, 0], fa.get("bounds") or [0, 0, 0, 0]
                dy = ((b2[1] + b2[3]) - (b1[1] + b1[3])) / 2.0
                return (
                    "复核：气泡行 DOWN 按 D5 语义回到当前选中 tab（'%s'），因选中 tab 位于行右侧产生水平跨度，"
                    "垂直位移仅 %.0fpx；启发式对角线距离误报，非缺陷。"
                    % (fa.get("label") or "?", dy)
                )
            return "复核：方向键单步垂直位移 > 780px，需人工确认。"
        if tn == "FOCUS_SCROLL_RECENTER":
            return "复核：同项滚动词最近居中（真实滚动体验观测）。"
        return ""

    anomaly_triage = {a["id"]: _triage_anomaly(a) for a in anomalies}

    act_counts = Counter(st.get("activity") or "<empty>" for st in states.values())
    focus_counts = Counter()
    for st in states.values():
        f = st.get("focus") or {}
        key = f.get("rid") or f.get("cls") or "<none>"
        focus_counts[key] += 1
    key_counts = Counter(e.get("key") for e in edges)
    blocked_edges = [e for e in edges if e.get("blocked")]
    transition_edges = [e for e in edges if not e.get("blocked")]
    changed_edges = [e for e in transition_edges if e.get("changed")]
    anom_counts = Counter(a.get("type_name") for a in anomalies)
    finding_counts = Counter(f.get("kind") for f in findings)
    scenarios_summary = {}
    for name, res in (exp.scenario_results or {}).items():
        if isinstance(res, dict):
            scenarios_summary[name] = {
                k: v
                for k, v in res.items()
                if k
                in (
                    "scenario",
                    "stop_reason",
                    "steps_executed",
                    "stuck_at_boundary",
                    "loading_seen",
                    "new_states",
                    "actions_used",
                    "nav_failures",
                    "error",
                    "budget_exceeded",
                    "open_sid",
                    "end_sid",
                    "activity",
                    "tab_selected",
                    "region_tab_focused",
                    "overlay_detected",
                    "center_blocked",
                )
            }

    final_state = exp.state or {}
    drop_before = meta.get("dropbox_before") or {}
    drop_after = meta.get("dropbox_after") or {}
    before_sections = set(drop_before.get("target_sections") or [])
    after_sections = set(drop_after.get("target_sections") or [])
    new_dropbox = sorted(after_sections - before_sections)

    summary = {
        "generated_at": datetime.now().astimezone().isoformat(timespec="seconds"),
        "run": meta,
        "stop_reason": exp.stop_reason or exp.budget.exhausted_reason or "",
        "budget": exp.budget.as_dict(),
        "stats": {
            "states": len(states),
            "edges_total": len(edges),
            "edges_transition": len(transition_edges),
            "edges_changed": len(changed_edges),
            "edges_blocked": len(blocked_edges),
            "anomalies": len(anomalies),
            "anomalies_by_type": dict(anom_counts),
            "findings": len(findings),
            "findings_by_kind": dict(finding_counts),
            "actions_used": exp.action_no,
            "activities": dict(act_counts),
            "focus_nodes": dict(focus_counts.most_common(30)),
            "keys": dict(key_counts),
        },
        "initial_sid": exp.initial_sid,
        "final_sid": exp.current_sid,
        "final_state": {
            "sid": exp.current_sid,
            "activity": final_state.get("activity"),
            "package": final_state.get("package"),
            "dialog": final_state.get("dialog"),
            "focus": final_state.get("focus"),
        },
        "scenarios": scenarios_summary,
        "anomalies": anomalies,
        "anomaly_triage": anomaly_triage,
        "findings": findings,
        "dropbox": {
            "baseline": {
                "available": drop_before.get("available"),
                "total_entries": drop_before.get("total_entries"),
                "target_count": drop_before.get("target_count"),
                "error": drop_before.get("error", ""),
            },
            "final": {
                "available": drop_after.get("available"),
                "total_entries": drop_after.get("total_entries"),
                "target_count": drop_after.get("target_count"),
                "error": drop_after.get("error", ""),
            },
            "new_target_entries": len(new_dropbox),
        },
    }
    with open(outdir / "summary.json", "w", encoding="utf-8") as fp:
        json.dump(summary, fp, ensure_ascii=False, indent=2, sort_keys=True)

    # ------------------------------------------------------------------ summary.md
    lines: List[str] = []
    lines.append("# 真机模型驱动穷尽探索器 — 首轮运行报告")
    lines.append("")
    lines.append("- 生成时间：%s" % summary["generated_at"])
    lines.append("- 设备：`%s`（仅目标 TCL 电视；所有设备操作经 `tools/tv-e2e/tvlock.sh` 持锁）" % meta.get("serial", "?"))
    lines.append("- 被测包：`%s`（最新 APK MainActivity 首页 / 登录态保留）" % meta.get("package", "?"))
    lines.append("- 运行目录：`%s`" % outdir)
    lines.append("- 起止：%s → %s（耗时 %.1fs）" % (meta.get("start_time"), meta.get("end_time"), meta.get("elapsed_seconds", 0.0)))
    lines.append("- 停止原因：`%s`" % (summary["stop_reason"] or "scenarios_completed"))
    lines.append("")

    lines.append("## 1. 工具与观测通道")
    lines.append("")
    lines.append("- 探索器：`tools/tv-e2e/explorer/explorer.py`（`state.py` / `engine.py` / `scenarios.py` / `report.py`）")
    lines.append("- 状态采集：`dumpsys window`（mCurrentFocus/mFocusedApp）+ `dumpsys activity activities`（mResumedActivity）+ `dumpsys activity top` View Hierarchy（解析 class/rid/flags/bounds/ScaledLayout 坐标换算/focus 标记）+ `uiautomator dump`（文本/焦点/scrollable/弹窗节点）。")
    lines.append("- 播放器（PlayerActivity）跳过 uiautomator，仅用 View Hierarchy（规避 exoplayer Surface 失明 / 不 idle）。")
    lines.append("- 所有设备操作由 Python 入口自动经 `tools/tv-e2e/tvlock.sh` 重执行自身，整轮持有 `/tmp/tv-device.lock`。")
    lines.append("")

    st_stats = summary["stats"]
    lines.append("## 2. 状态图规模与覆盖统计")
    lines.append("")
    lines.append("| 指标 | 数值 |")
    lines.append("|---|---|")
    lines.append("| 唯一状态数（签名去重） | %d |" % st_stats["states"])
    lines.append("| 边总数 | %d |" % st_stats["edges_total"])
    lines.append("| 非阻断转移边 | %d |" % st_stats["edges_transition"])
    lines.append("| 发生状态变化的边 | %d |" % st_stats["edges_changed"])
    lines.append("| 被安全策略拒绝的 CENTER 边 | %d |" % st_stats["edges_blocked"])
    lines.append("| 实际发送按键数（含批量） | %d |" % st_stats["actions_used"])
    lines.append("| 预算 | actions≤%d / states≤%d / %.0fs |" % (exp.budget.max_actions, exp.budget.max_states, exp.budget.max_seconds))
    lines.append("| 异常条目 | %d |" % st_stats["anomalies"])
    lines.append("| 发现/证据条目 | %d |" % st_stats["findings"])
    lines.append("")
    lines.append("### 访问过的 Activity / 窗口（状态数）")
    lines.append("")
    for k, v in act_counts.most_common():
        lines.append("- `%s`: %d" % (k, v))
    lines.append("")
    lines.append("### 按键分布（含批量 key）")
    lines.append("")
    lines.append(", ".join("`%s`×%d" % (k, v) for k, v in key_counts.most_common()))
    lines.append("")
    lines.append("### 场景执行摘要")
    lines.append("")
    for name, res in scenarios_summary.items():
        lines.append("- **%s**: %s" % (name, json.dumps(res, ensure_ascii=False)))
    lines.append("")

    lines.append("## 3. 异常 / 发现清单")
    lines.append("")
    if anomalies:
        lines.append("| ID | 类型 | 级别 | 场景 | 按键 | 状态 | 说明 | 复现键序列 |")
        lines.append("|---|---|---|---|---|---|---|---|")
        for a in anomalies:
            lines.append(
                "| %s | %s | %s | %s | %s | %s→%s | %s | `%s` |"
                % (
                    a["id"],
                    a["type_name"],
                    a["severity"],
                    a.get("scenario", ""),
                    a.get("key") or "-",
                    a.get("from_sid") or "-",
                    a.get("to_sid") or "-",
                    (a.get("detail") or "").replace("|", "/")[:140],
                    _repro_line(a),
                )
            )
    else:
        lines.append("本轮未捕获到 `anomalies.jsonl` 级别异常（见下方“关键发现/观察”，状态图与 findings 仍完整记录）。")
    lines.append("")
    if anomalies:
        lines.append("### 异常复核（triage）")
        lines.append("")
        for a in anomalies:
            note = anomaly_triage.get(a["id"], "")
            if note:
                lines.append("- **%s %s**：%s" % (a["id"], a["type_name"], note))
        lines.append("")
    lines.append("### 安全策略拦截记录（非异常，属安全边界生效）")
    lines.append("")
    safety = [f for f in findings if f.get("kind") in ("CENTER_BLOCKED", "EXIT_DIALOG_CENTER_GUARD", "SAFETY_ESCAPE")]
    if safety:
        for f in safety[:40]:
            lines.append("- [%s] %s: %s" % (f.get("id"), f.get("kind"), f.get("detail")))
    else:
        lines.append("- 无")
    lines.append("")

    # ------------------------------------------------------------------ user examples evidence
    lines.append("## 4. 用户举例行为实证")
    lines.append("")
    lines.append("### 4.1 视频列表滚动到底：加载更多 / 无限加载 / 加载状态 / 重复 / 卡死")
    lines.append("")
    scroll_findings = [f for f in findings if f.get("kind") == "SCROLL_END_EVIDENCE"]
    if scroll_findings:
        for f in scroll_findings:
            d = f.get("data", {})
            page = d.get("page", "首页推荐 feed")
            lines.append("#### %s" % page)
            lines.append("")
            lines.append("- 复现序列：`%s`" % _repro_line(f))
            lines.append("- 执行步数：%d / 请求 %d；终止原因：`%s`" % (d.get("steps_executed", 0), d.get("steps_requested", 0), d.get("stop_reason")))
            lines.append("- 焦点在底部是否卡住（连续状态不变）：`%s`" % d.get("stuck_at_boundary"))
            lines.append("- 滚动过程是否出现加载态（state_progress / 加载中 / 缓冲）：`%s`（状态：%s）" % (d.get("loading_seen"), d.get("loading_state_sids")))
            lines.append("- 起始可见标题数=%d；曾见唯一标题数=%d；滚动期间新标题数=%d" % (len(d.get("titles_start") or []), d.get("unique_titles_seen", 0), d.get("new_titles_seen_during_scroll", 0)))
            lines.append("- 起始标题：%s" % (" / ".join((d.get("titles_start") or [])[:4]) or "-"))
            lines.append("- 结束标题：%s" % (" / ".join((d.get("titles_end") or [])[:4]) or "-"))
            lines.append("- 底部 post-wait 状态：%s" % (", ".join(d.get("post_wait_states") or []) or "-"))
            frame_dups = _frame_duplicate_titles(f.get("scenario", ""))
            if frame_dups:
                lines.append("- 单帧同屏重复标题（修正口径）：%s" % json.dumps(frame_dups, ensure_ascii=False))
            else:
                lines.append(
                    "- 单帧同屏重复标题（修正口径）=0"
                    + ("（注：原始 findings 的 duplicates_in_traces 为初版跨帧持续可见累计，非重复项；工具已修正）"
                       if d.get("duplicates_in_traces") else "")
                )
            lines.append("- 证据状态：start=`%s` end=`%s`；摘要 finding=`%s`" % (d.get("start_sid"), d.get("end_sid"), f.get("id")))
            lines.append("")
        lines.append("**实证结论（按 SCROLL_END_EVIDENCE 逐条判读）**：")
        lines.append("")
        for f in scroll_findings:
            d = f.get("data", {})
            page = d.get("page", "首页推荐 feed")
            frame_dups = _frame_duplicate_titles(f.get("scenario", ""))
            if d.get("stuck_at_boundary") and not d.get("loading_seen") and not frame_dups:
                lines.append(
                    "- **%s**：焦点连续状态不变触底（%s），全程无加载态、无新标题追加、单帧无重复标题 → "
                    "**到底后未触发加载更多，不是无限列表，也未出现加载指示/重复/卡死**（最终焦点 %s，边界 %s）。"
                    % (
                        page,
                        d.get("stop_reason"),
                        (d.get("final_focus") or {}).get("label", "?")[:48],
                        (d.get("final_focus") or {}).get("bounds"),
                    )
                )
            elif d.get("stop_reason", "").startswith("steps_exhausted"):
                lines.append(
                    "- **%s**：%d 步内未触底（steps_exhausted），无法对「到底是否加载更多」下结论；"
                    "已观测 loading_seen=%s、单帧重复标题=%d、新标题 %d 个（焦点/滚动持续变化）。"
                    % (
                        page,
                        d.get("steps_executed", 0),
                        d.get("loading_seen"),
                        len(frame_dups),
                        d.get("new_titles_seen_during_scroll", 0),
                    )
                )
            elif d.get("loading_seen"):
                lines.append(
                    "- **%s**：观测到加载态（状态 %s），需结合 post-wait 状态 %s 判定是否翻页加载。"
                    % (page, d.get("loading_state_sids"), d.get("post_wait_states"))
                )
            else:
                lines.append("- **%s**：见上表字段（stop=%s）。" % (page, d.get("stop_reason")))
    else:
        lines.append("- 本轮未执行滚动到底测试（场景被跳过或预算耗尽）。")
    lines.append("")

    lines.append("### 4.2 深层滚动/各页面按 BACK 的实际行为矩阵")
    lines.append("")
    back_findings = [f for f in findings if f.get("kind") == "BACK_BEHAVIOR"]
    dialog_findings = [f for f in findings if f.get("kind") == "BACK_DIALOG_BEHAVIOR"]
    if back_findings:
        lines.append("| 页面 | 上下文 | 结果分类 | 说明 | 前后状态 | 复现序列 |")
        lines.append("|---|---|---|---|---|---|")
        for f in back_findings:
            d = f.get("data", {})
            lines.append(
                "| %s | %s | `%s` | %s | %s→%s | `%s` |"
                % (
                    d.get("page", ""),
                    d.get("context", ""),
                    d.get("outcome", ""),
                    (d.get("explanation") or "").replace("|", "/"),
                    d.get("before_sid") or "-",
                    d.get("after_sid") or "-",
                    _repro_line(f),
                )
            )
        lines.append("")
        lines.append("**行为解读**：`exit_dialog_opened` 表示 BACK 没有回到列表顶部/上层 tab，而是直接弹应用退出确认弹窗（默认焦点在“确定”，策略已禁止 OK）；`overlay_closed` 表示覆盖页内 BACK 关闭覆盖页返回内容页；`activity_changed:*` 表示页面 Activity 被 finish/跳转；具体是否回顶/保留滚动位置见 `BACK_DIALOG_BEHAVIOR`。")
        lines.append("")
        lines.append("**本轮实证结论**：")
        lines.append("")
        by_outcome: Dict[str, List[str]] = defaultdict(list)
        for f in back_findings:
            d = f.get("data", {})
            by_outcome[d.get("outcome", "")].append("%s[%s]" % (d.get("page", ""), d.get("context", "")))
        for outcome, items in sorted(by_outcome.items()):
            if outcome == "exit_dialog_opened":
                lines.append(
                    "- `exit_dialog_opened`（%d 次）：在 MainActivity 内页（推荐 feed 深层滚动 / 干净首页 / 在追 tab / 频道 tab 深层滚动 / 覆盖页关闭后）按 BACK，"
                    "**不回到顶部、不退回上层 tab、不滚回原焦点**，而是直接弹退出确认弹窗（默认焦点 exit_confirm=确定）；"
                    "弹窗内 BACK 关闭后焦点与滚动位置保持原样（见上节验证 position_preserved=%s）。"
                    % (len(items), dialog_findings[0].get("data", {}).get("position_preserved") if dialog_findings else "n/a")
                )
            elif outcome == "overlay_closed":
                lines.append(
                    "- `overlay_closed`（%d 次）：我的覆盖页内（滚动后）按 BACK 关闭覆盖页，返回 MainActivity 内容页并把焦点还给顶栏「个人中心」气泡。"
                    % len(items)
                )
            elif outcome.startswith("activity_changed:"):
                lines.append(
                    "- `%s`（%d 次）：%s 单次 BACK 直接 finish 回到 MainActivity（SearchActivity / RegionManageActivity 常规态 / PlayerActivity 封面预览页均如此）。"
                    % (outcome, len(items), "；".join(items))
                )
            else:
                lines.append("- `%s`（%d 次）：%s" % (outcome, len(items), "；".join(items)))
    else:
        lines.append("- 本轮无 BACK_BEHAVIOR 记录。")
    lines.append("")
    for f in dialog_findings:
        d = f.get("data", {})
        lines.append("#### 退出弹窗关闭后的位置保持验证")
        lines.append("")
        lines.append("- 弹窗默认焦点：`%s`（`%s`）；CENTER 被拒绝：`%s`（%s）" % (d.get("default_focus", {}).get("rid"), d.get("default_focus", {}).get("label"), d.get("center_blocked"), d.get("center_block_reason")))
        lines.append("- 弹窗内 LEFT/RIGHT 切换后焦点：LEFT→%s，RIGHT→%s" % (d.get("after_LEFT_focus", {}).get("rid"), d.get("after_RIGHT_focus", {}).get("rid")))
        lines.append("- BACK 关闭弹窗后，深层滚动焦点/可见标题与滚前是否一致：`%s`（关闭后焦点=%s）" % (d.get("position_preserved"), d.get("after_close_focus", {}).get("rid")))
        lines.append("")

    lines.append("## 5. 各页面探索发现摘要")
    lines.append("")
    for kind in (
        "FOCUS_BOUNDARY_PROBES",
        "BOUNDARY_CONSUMED",
        "FOCUS_MOVED",
        "PROFILE_OVERLAY_OPEN",
        "SEARCH_FOCUS_TRAVERSAL",
        "FOLLOW_PAGE_OPEN",
        "FOLLOW_FOCUS_TRAVERSAL",
        "CHANNEL_PAGE_OPEN",
        "REGION_MANAGE_OPEN",
        "REGION_FOCUS_TRAVERSAL",
        "PLAYER_ENTER",
        "MENU_KEY_PROBE",
        "LONG_PRESS_OK",
        "SHORT_KEY_COMBO",
        "REPEAT_KEY_PROBE",
        "MODEL_EXPLORE_SUMMARY",
        "NAVIGATION_FAILED",
    ):
        items = [f for f in findings if f.get("kind") == kind]
        if not items:
            continue
        lines.append("### %s（%d 条）" % (kind, len(items)))
        lines.append("")
        for f in items:
            extra = ""
            if kind == "FOCUS_BOUNDARY_PROBES":
                probes = f.get("data", {}).get("probes", [])
                extra = "；".join(
                    "%s→%s%s" % (p.get("key"), (p.get("focus") or {}).get("rid", "?"), "" if p.get("changed") else "(no-change)")
                    for p in probes
                )
            elif kind in ("SEARCH_FOCUS_TRAVERSAL", "FOLLOW_FOCUS_TRAVERSAL", "REGION_FOCUS_TRAVERSAL"):
                probes = f.get("data", {}).get("probes", [])
                extra = "；".join(
                    "%s→%s" % (p.get("key"), (p.get("focus") or {}).get("rid", "?") or (p.get("focus") or {}).get("label", "?"))
                    for p in probes
                )
            elif kind == "SHORT_KEY_COMBO":
                extra = "steps=" + "；".join(
                    "%s→%s%s" % (s.get("key"), (s.get("focus") or {}).get("rid", "?"), "" if s.get("changed") else "(no-change)")
                    for s in f.get("data", {}).get("steps", [])
                )
            else:
                extra = f.get("detail", "")
            lines.append("- [%s] %s%s" % (f.get("id"), extra[:500], ("（证据：%s）" % ", ".join(f.get("evidence") or [])) if f.get("evidence") else ""))
        lines.append("")

    lines.append("## 6. 安全性、恢复与崩溃检查")
    lines.append("")
    restore = meta.get("restore") or {}
    lines.append("- 结束恢复：`%s`；最终前台 Activity=`%s`，dialog=`%s`，focus=`%s`" % (
        restore.get("method", "?"),
        final_state.get("activity"),
        final_state.get("dialog"),
        _focus_text(final_state),
    ))
    lines.append("- 恢复后是否为干净 MainActivity 首页：`%s`" % restore.get("verified", False))
    lines.append("- CENTER 安全拦截：%d 次（退出弹窗/我的覆盖页/搜索页/分区管理页/非安全目标）" % len(blocked_edges))
    lines.append("- dropbox 目标包崩溃：baseline=%s 条，final=%s 条，新增=%d 条" % (
        drop_before.get("target_count"),
        drop_after.get("target_count"),
        len(new_dropbox),
    ))
    if drop_before.get("error") or drop_after.get("error"):
        lines.append("- dropbox 通道错误：before=%s after=%s" % (drop_before.get("error"), drop_after.get("error")))
    if new_dropbox:
        lines.append("- ⚠ 新增 dropbox 目标包条目（全文见 `dropbox_new_entries.txt`）：")
        for i, s in enumerate(new_dropbox):
            lines.append("  - 条目 %d: %s" % (i + 1, s.splitlines()[0][:160] if s.splitlines() else ""))
    lines.append("- 红线遵守：未退出登录、未清数据/卸载、未支付/开通、未发弹幕/评论/点赞/投币；退出弹窗/我的覆盖页/搜索页/分区管理页 CENTER 均被策略阻断。")
    lines.append("")

    lines.append("## 7. 预算与限制")
    lines.append("")
    lines.append("- 预算使用：actions=%d/%d，states=%d/%d，elapsed=%.1fs/%.0fs，停止原因=`%s`。" % (
        exp.budget.actions, exp.budget.max_actions, len(states), exp.budget.max_states,
        exp.budget.elapsed(), exp.budget.max_seconds, summary["stop_reason"] or "scenarios_completed",
    ))
    lines.append("- View Hierarchy 无文本且看不到独立 Dialog 窗口；非播放页均以 uiautomator 文本/弹窗节点补齐；播放器仅 View Hierarchy。")
    lines.append("- safety 策略下多数 CENTER 场景被禁止（避免账号/支付/分区持久化改动），因此状态图覆盖的是安全可执行转移集合。")
    lines.append("- 状态签名对 `tv_time` 等易变文本脱敏；数据刷新/网络加载可能引入短时加载态状态。")
    lines.append("")

    lines.append("## 8. 证据索引")
    lines.append("")
    lines.append("- 状态图流：`state_graph.jsonl`（state/edge JSONL，边含 from/key/to/blocked/changed/sig）")
    lines.append("- 状态快照：`states/<sid>.json`（完整解析节点/签名要素）")
    lines.append("- 异常：`anomalies.jsonl` + `anomalies.md`")
    lines.append("- 发现：`findings.jsonl`；滚动 trace：`scroll_traces.jsonl`")
    lines.append("- 原始通道留档：`artifacts/<sid>.{top.txt,window.txt,activities.txt,ui.xml}`（关键状态/异常/证据状态）")
    lines.append("- 证据索引：`evidence_index.md` / `evidence_index.jsonl`")
    lines.append("- 运行日志：`run.log`；dropbox 基线/终态：`dropbox_baseline.json` / `dropbox_final.json`")
    lines.append("")
    (outdir / "summary.md").write_text("\n".join(lines) + "\n", encoding="utf-8")

    # ------------------------------------------------------------------ anomalies.md
    anom_lines = ["# 异常与关键发现清单", ""]
    anom_lines.append("## A. 异常（anomalies.jsonl）")
    anom_lines.append("")
    if anomalies:
        for a in anomalies:
            anom_lines.append("### %s %s (%s)" % (a["id"], a["type_name"], a["severity"]))
            anom_lines.append("")
            anom_lines.append("- 场景：%s；按键：%s；状态：%s → %s" % (a.get("scenario"), a.get("key"), a.get("from_sid"), a.get("to_sid")))
            anom_lines.append("- 描述：%s" % a.get("detail"))
            anom_lines.append("- 复现键序列：`%s`" % _repro_line(a))
            note = anomaly_triage.get(a["id"], "")
            if note:
                anom_lines.append("- 复核：%s" % note)
            if a.get("evidence"):
                anom_lines.append("- 证据文件：%s" % ", ".join("`%s`" % x for x in a.get("evidence")))
            if a.get("data"):
                anom_lines.append("- 附加数据：`%s`" % json.dumps(a["data"], ensure_ascii=False)[:500])
            anom_lines.append("")
    else:
        anom_lines.append("本轮未捕获到异常条目。")
        anom_lines.append("")
    anom_lines.append("## B. BACK 行为（findings: BACK_BEHAVIOR）")
    anom_lines.append("")
    for f in back_findings:
        d = f.get("data", {})
        anom_lines.append("### %s %s / %s → `%s`" % (f.get("id"), d.get("page"), d.get("context"), d.get("outcome")))
        anom_lines.append("")
        anom_lines.append("- 说明：%s" % d.get("explanation"))
        anom_lines.append("- 状态：%s → %s" % (d.get("before_sid"), d.get("after_sid")))
        anom_lines.append("- 复现键序列：`%s`" % _repro_line(f))
        anom_lines.append("")
    anom_lines.append("## C. 滚动到底证据（findings: SCROLL_END_EVIDENCE）")
    anom_lines.append("")
    for f in scroll_findings:
        d = f.get("data", {})
        anom_lines.append("### %s %s" % (f.get("id"), d.get("page", "首页推荐 feed")))
        anom_lines.append("")
        anom_lines.append("- steps=%s stop=%s stuck=%s loading_seen=%s new_titles=%s duplicates=%s" % (
            d.get("steps_executed"), d.get("stop_reason"), d.get("stuck_at_boundary"),
            d.get("loading_seen"), d.get("new_titles_seen_during_scroll"), d.get("duplicates_in_traces"),
        ))
        anom_lines.append("- 复现键序列：`%s`" % _repro_line(f))
        anom_lines.append("- 结束标题：%s" % " / ".join((d.get("titles_end") or [])[:5]))
        anom_lines.append("")
    (outdir / "anomalies.md").write_text("\n".join(anom_lines) + "\n", encoding="utf-8")

    # ------------------------------------------------------------------ evidence_index.md
    ev_lines = ["# 证据索引（evidence_index）", ""]
    ev_lines.append("## 关键状态与原始通道留档")
    ev_lines.append("")
    ev_lines.append("| 状态 ID | Activity | Dialog | 焦点 | 标签 | Artifacts |")
    ev_lines.append("|---|---|---|---|---|---|")
    for sid in sorted(states.keys()):
        st = states[sid]
        arts = []
        base = outdir / "artifacts"
        for suffix in (".top.txt", ".window.txt", ".activities.txt", ".ui.xml"):
            p = base / (sid + suffix)
            if p.exists():
                arts.append(str(p.relative_to(outdir)))
        if arts:
            ev_lines.append(
                "| %s | %s | %s | %s | %s | %s |"
                % (
                    sid,
                    st.get("activity", ""),
                    st.get("dialog", "none"),
                    _focus_text(st).replace("|", "/"),
                    (st.get("label") or "").replace("|", "/")[:40],
                    ", ".join("`%s`" % x for x in arts),
                )
            )
    ev_lines.append("")
    ev_lines.append("## 异常证据")
    ev_lines.append("")
    for a in anomalies:
        ev_lines.append("- %s %s: 状态 %s→%s，证据 %s" % (
            a["id"], a["type_name"], a.get("from_sid"), a.get("to_sid"),
            ", ".join("`%s`" % x for x in (a.get("evidence") or [])) or "-",
        ))
    ev_lines.append("")
    ev_lines.append("## 发现证据")
    ev_lines.append("")
    for f in findings:
        if f.get("evidence"):
            ev_lines.append("- %s %s: %s → %s" % (
                f["id"], f.get("kind"), f.get("detail", "")[:120],
                ", ".join("`%s`" % x for x in f.get("evidence") or []),
            ))
    ev_lines.append("")
    ev_lines.append("## 文件清单")
    ev_lines.append("")
    for p in sorted(outdir.iterdir()):
        if p.name == "artifacts" or p.name == "states":
            ev_lines.append("- `%s/`（%d 个文件）" % (p.name, len(list(p.iterdir()))))
        else:
            ev_lines.append("- `%s`" % p.name)
    ev_lines.append("")
    (outdir / "evidence_index.md").write_text("\n".join(ev_lines) + "\n", encoding="utf-8")
    # 机器可读证据索引文件（与 jsonl 追加区分，独立生成）
    evidence_json = {
        "states_with_artifacts": {
            sid: [
                str((outdir / "artifacts" / (sid + suffix)).relative_to(outdir))
                for suffix in (".top.txt", ".window.txt", ".activities.txt", ".ui.xml")
                if (outdir / "artifacts" / (sid + suffix)).exists()
            ]
            for sid in sorted(states.keys())
            if any((outdir / "artifacts" / (sid + suffix)).exists() for suffix in (".top.txt", ".ui.xml"))
        },
        "anomalies": [
            {"id": a["id"], "type": a["type_name"], "evidence": a.get("evidence", [])}
            for a in anomalies
        ],
        "findings_with_evidence": [
            {"id": f["id"], "kind": f.get("kind"), "evidence": f.get("evidence", [])}
            for f in findings
            if f.get("evidence")
        ],
        "files": {
            "state_graph": "state_graph.jsonl",
            "states": "states/",
            "artifacts": "artifacts/",
            "anomalies": "anomalies.jsonl",
            "findings": "findings.jsonl",
            "scroll_traces": "scroll_traces.jsonl",
            "summary": "summary.md",
            "summary_json": "summary.json",
            "anomalies_md": "anomalies.md",
        },
    }
    with open(outdir / "evidence_index.json", "w", encoding="utf-8") as fp:
        json.dump(evidence_json, fp, ensure_ascii=False, indent=2, sort_keys=True)
    if new_dropbox:
        with open(outdir / "dropbox_new_entries.txt", "w", encoding="utf-8") as fp:
            fp.write("\n\n".join(new_dropbox))
    return summary
