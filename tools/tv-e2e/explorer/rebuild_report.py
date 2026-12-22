#!/usr/bin/env python3
"""rebuild_report.py — 由已有 run 目录的 JSONL/状态文件重建报告（不碰设备）。

用法: python3 tools/tv-e2e/explorer/rebuild_report.py <run-dir>
用于工具口径修正后（如重复统计/异常 triage）重新生成 summary / anomalies / evidence_index。
"""
from __future__ import annotations

import json
import sys
import time
from pathlib import Path
from types import SimpleNamespace

if __package__ in (None, ""):
    _pkg_parent = str(Path(__file__).resolve().parent.parent)
    if _pkg_parent not in sys.path:
        sys.path.insert(0, _pkg_parent)
    __package__ = "explorer"

from explorer.engine import Budget  # noqa: E402
from explorer.report import generate_reports  # noqa: E402


class LoadedGraph:
    def __init__(self, states, edges):
        self.states = states
        self.edges = edges
        self.sig_to_sid = {st.get("sig", ""): sid for sid, st in states.items()}


def load_run(outdir: Path):
    old_summary = json.loads((outdir / "summary.json").read_text(encoding="utf-8"))
    states = {}
    for p in sorted((outdir / "states").glob("s*.json")):
        d = json.loads(p.read_text(encoding="utf-8"))
        sid = d.get("sid") or p.stem
        d["sid"] = sid
        states[sid] = d
    edges = []
    first_state_sid = None
    for line in (outdir / "state_graph.jsonl").read_text(encoding="utf-8").splitlines():
        if not line.strip():
            continue
        d = json.loads(line)
        if d.get("type") == "state" and first_state_sid is None:
            first_state_sid = d.get("sid")
        elif d.get("type") == "edge":
            edges.append(d)
    anomalies = [json.loads(l) for l in (outdir / "anomalies.jsonl").read_text(encoding="utf-8").splitlines() if l.strip()] if (outdir / "anomalies.jsonl").exists() else []
    findings = [json.loads(l) for l in (outdir / "findings.jsonl").read_text(encoding="utf-8").splitlines() if l.strip()] if (outdir / "findings.jsonl").exists() else []
    meta = dict(old_summary.get("run") or {})
    budget_old = old_summary.get("budget") or {}
    elapsed = float(meta.get("elapsed_seconds") or 0.0)
    budget = Budget(
        max_actions=int(budget_old.get("max_actions", 180)),
        max_states=int(budget_old.get("max_states", 150)),
        max_seconds=float(budget_old.get("max_seconds", 900.0)),
        started=time.monotonic() - elapsed,
        actions=int(budget_old.get("actions_used", 0)),
        exhausted_reason="",
    )
    final_sid = old_summary.get("final_sid")
    if not final_sid:
        for f in findings:
            if f.get("kind") == "FINAL_RESTORE":
                final_sid = (f.get("data") or {}).get("after_sid")
    exp = SimpleNamespace(
        graph=LoadedGraph(states, edges),
        anomalies=anomalies,
        findings=findings,
        budget=budget,
        scenario_results=old_summary.get("scenarios") or {},
        stop_reason=old_summary.get("stop_reason") or "",
        initial_sid=first_state_sid or old_summary.get("initial_sid"),
        current_sid=final_sid or (sorted(states.keys())[-1] if states else None),
        action_no=int((old_summary.get("stats") or {}).get("actions_used") or budget.actions),
        state=states.get(final_sid) if final_sid else (states[sorted(states)[-1]] if states else {}),
    )
    return exp, meta


def main(argv):
    if len(argv) != 2:
        print(__doc__, file=sys.stderr)
        return 2
    outdir = Path(argv[1])
    if not (outdir / "states").exists():
        print("ERROR: not a run dir: %s" % outdir, file=sys.stderr)
        return 2
    exp, meta = load_run(outdir)
    summary = generate_reports(exp, outdir, meta)
    print(json.dumps({
        "outdir": str(outdir),
        "states": summary["stats"]["states"],
        "edges": summary["stats"]["edges_total"],
        "anomalies": summary["stats"]["anomalies"],
        "findings": summary["stats"]["findings"],
        "summary_md": str(outdir / "summary.md"),
    }, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
