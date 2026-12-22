#!/usr/bin/env python3
"""engine.py — 状态图、预算、安全策略、按键执行与异常检测。"""
from __future__ import annotations

import json
import os
import re
import subprocess
import time
from dataclasses import dataclass, field
from datetime import datetime
from pathlib import Path
from typing import Any, Callable, Dict, Iterable, List, Optional, Sequence, Tuple

from . import state as S
from .device import (
    DEFAULT_SETTLE,
    KEYCODES,
    TARGET_PACKAGE,
    AdbDevice,
    DeviceError,
    device_capture_with_ui,
    normalize_key,
)

OPPOSITE = {"UP": "DOWN", "DOWN": "UP", "LEFT": "RIGHT", "RIGHT": "LEFT"}
DIRECTIONS = ("UP", "DOWN", "LEFT", "RIGHT")
BACK = "BACK"


class BudgetExceeded(RuntimeError):
    def __init__(self, reason: str) -> None:
        super().__init__(reason)
        self.reason = reason


@dataclass
class Budget:
    max_actions: int = 180
    max_states: int = 150
    max_seconds: float = 900.0
    started: float = field(default_factory=time.monotonic)
    actions: int = 0
    exhausted_reason: str = ""

    def elapsed(self) -> float:
        return time.monotonic() - self.started

    def remaining(self) -> float:
        return max(0.0, self.max_seconds - self.elapsed())

    def reason_exhausted(self, states_count: int) -> str:
        if self.exhausted_reason:
            return self.exhausted_reason
        if self.actions >= self.max_actions:
            return "max_actions(%d)" % self.max_actions
        if states_count >= self.max_states:
            return "max_states(%d)" % self.max_states
        if self.elapsed() >= self.max_seconds:
            return "max_seconds(%.0f)" % self.max_seconds
        return ""

    def check_before_action(self, states_count: int) -> None:
        reason = self.reason_exhausted(states_count)
        if reason:
            raise BudgetExceeded(reason)

    def as_dict(self) -> Dict[str, Any]:
        return {
            "max_actions": self.max_actions,
            "max_states": self.max_states,
            "max_seconds": self.max_seconds,
            "actions_used": self.actions,
            "elapsed_seconds": round(self.elapsed(), 2),
            "exhausted_reason": self.exhausted_reason,
        }


# ---------------------------------------------------------------------------
# 安全策略
# ---------------------------------------------------------------------------

RISK_FOCUS_TEXT_RE = re.compile(
    r"(购买|支付|开通|续费|充值|退出登录|大会员|VIP|确定退出|立即抢购|收银台|确认订单)",
    re.IGNORECASE,
)
RISK_FOCUS_ID_RE = re.compile(
    r"(exit_confirm|exit_cancel|exit_|btn_logout|logout|pay|purchase|buy|recharge|"
    r"checkout|order|subscribe|renew|upgrade|vip_buy|open_vip|confirm_pay|cashier|"
    r"send|comment|danmaku.*send|like|coin|favorite|triple)",
    re.IGNORECASE,
)
RISKY_PAGE_TEXT_RE = re.compile(
    r"(确认支付|立即支付|去支付|收银台|确认订单|开通大会员|立即开通|连续包月|"
    r"扫码支付|支付成功|退出登录|订单提交|确认购买)",
    re.IGNORECASE,
)
RISKY_PAGE_ID_RE = re.compile(
    r"(checkout|cashier|order_confirm|pay_page|payment|purchase_page|recharge|"
    r"vip_buy|open_vip|btn_logout|logout_confirm)",
    re.IGNORECASE,
)
OVERLAY_READONLY_IDS = {"mine_scroll"}
ALLOWED_CENTER_DEFAULT_IDS = {"tab_item"}  # 仅默认策略；场景用 center_override 显式放开


class Policy:
    """安全边界：绝不退出登录/清数据/支付/发弹幕评论点赞投币/在只读页按 OK。"""

    def risky_page(self, state: Dict[str, Any]) -> Tuple[bool, str]:
        if state.get("dialog") == "exit":
            return False, ""  # 退出弹窗由 BACK 处理，不自动按 OK/不误判为支付页
        for t in state.get("texts", []) or []:
            val = t.get("text", "")
            if val and RISKY_PAGE_TEXT_RE.search(val):
                return True, "risky text: %s" % val[:60]
        for n in state.get("interactives", []) or []:
            rid = n.get("rid", "")
            if rid and RISKY_PAGE_ID_RE.search(rid):
                return True, "risky id: %s" % rid
        return False, ""

    def hard_center_block(
        self, state: Dict[str, Any], package: str = TARGET_PACKAGE
    ) -> Tuple[bool, str]:
        """任何场景/覆盖都不能绕过的硬拒绝条件。"""
        if state.get("dialog") == "exit":
            return False, "exit confirm dialog: OK would quit app (only BACK/cancel allowed)"
        if not state.get("ui_ok") or state.get("dialog") == "unknown":
            return False, "uiautomator channel unavailable: dialog/focus not reliable"
        if state.get("dialog") not in ("none", ""):
            return False, "unexpected dialog state: %s" % state.get("dialog")
        if state.get("package") != package:
            return False, "foreground package is not %s" % package
        focus = state.get("focus")
        if not focus:
            return False, "no focused node"
        rid = focus.get("rid", "")
        label = focus.get("label", "")
        text = focus.get("text", "") or focus.get("desc", "")
        if rid and RISK_FOCUS_ID_RE.search(rid):
            return False, "risky focused id: %s" % rid
        for val in (label, text):
            if val and RISK_FOCUS_TEXT_RE.search(val):
                return False, "risky focused label: %s" % val[:60]
        if any(S.state_has_id(state, x) for x in OVERLAY_READONLY_IDS):
            return False, "read-only overlay (mine_scroll) visible"
        return True, ""

    def center_allowed(
        self,
        state: Dict[str, Any],
        override: Optional[Callable[[Dict[str, Any], Dict[str, Any]], Tuple[bool, str]]] = None,
        package: str = TARGET_PACKAGE,
    ) -> Tuple[bool, str]:
        ok, why = self.hard_center_block(state, package)
        if not ok:
            return False, why
        if override is not None:
            return override(state, state.get("focus") or {})
        # 默认保守策略：仅允许在 MainActivity 顶栏 tab_item 上按 OK（刷新语义）；
        # 其余 CENTER 由场景显式 override（附硬安全检查）。
        if state.get("activity") != "MainActivity":
            return False, "default policy: non-MainActivity center disabled (%s)" % state.get("activity")
        focus = state.get("focus") or {}
        if focus.get("rid") in ALLOWED_CENTER_DEFAULT_IDS:
            return True, "default allowed tab_item"
        return False, "default policy: center disabled on %s" % (focus.get("rid") or "?")


# ---------------------------------------------------------------------------
# 状态图
# ---------------------------------------------------------------------------


class Graph:
    def __init__(self) -> None:
        self.states: Dict[str, Dict[str, Any]] = {}  # sid -> state record
        self.sig_to_sid: Dict[str, str] = {}
        self.edges: List[Dict[str, Any]] = []
        self.edge_index: Dict[Tuple[str, str], Dict[str, Any]] = {}
        self.next_sid = 1

    def add_state(self, state: Dict[str, Any], label: str = "") -> Tuple[str, bool]:
        sig = state["sig"]
        if sig in self.sig_to_sid:
            sid = self.sig_to_sid[sig]
            rec = self.states[sid]
            rec["hits"] = rec.get("hits", 1) + 1
            return sid, False
        sid = "s%04d" % self.next_sid
        self.next_sid += 1
        rec = dict(state)
        rec["sid"] = sid
        rec["label"] = label or ""
        rec["hits"] = 1
        self.states[sid] = rec
        self.sig_to_sid[sig] = sid
        return sid, True

    def add_edge(self, edge: Dict[str, Any]) -> Dict[str, Any]:
        self.edges.append(edge)
        self.edge_index[(edge["from"], edge["key"])] = edge
        return edge

    def has_edge(self, sid: str, key: str) -> bool:
        return (sid, key) in self.edge_index

    def transitions(self) -> int:
        return sum(1 for e in self.edges if not e.get("blocked"))

    def path_keys(self, start: str, goal: str, max_len: int = 24) -> Optional[List[str]]:
        """在已发现边（含方向键的虚拟反向边）上求最短键序列。"""
        if start == goal:
            return []
        from collections import deque

        adj: Dict[str, List[Tuple[str, str]]] = {}
        for e in self.edges:
            if e.get("blocked"):
                continue
            if e.get("from") == e.get("to"):
                continue
            adj.setdefault(e["from"], []).append((e["key"], e["to"]))
        # 方向键反向边作为导航假设（执行时会验证并记录真实观测）
        for e in self.edges:
            if e.get("blocked"):
                continue
            opp = OPPOSITE.get(e.get("key", ""))
            if opp and e.get("from") != e.get("to"):
                adj.setdefault(e["to"], []).append((opp, e["from"]))
        q: deque = deque([(start, [])])
        seen = {start}
        while q:
            node, path = q.popleft()
            if len(path) >= max_len:
                continue
            for key, nxt in adj.get(node, []):
                if nxt == goal:
                    return path + [key]
                if nxt not in seen:
                    seen.add(nxt)
                    q.append((nxt, path + [key]))
        return None


# ---------------------------------------------------------------------------
# Explorer
# ---------------------------------------------------------------------------


class Explorer:
    def __init__(
        self,
        device: Any,
        outdir: str,
        *,
        budget: Optional[Budget] = None,
        policy: Optional[Policy] = None,
        settle: Optional[Dict[str, float]] = None,
        package: str = TARGET_PACKAGE,
        log_to_stdout: bool = True,
    ) -> None:
        self.device = device
        self.package = package
        self.outdir = Path(outdir)
        self.outdir.mkdir(parents=True, exist_ok=True)
        for sub in ("states", "artifacts"):
            (self.outdir / sub).mkdir(exist_ok=True)
        self.budget = budget or Budget()
        self.policy = policy or Policy()
        self.settle = dict(DEFAULT_SETTLE)
        if settle:
            self.settle.update(settle)
        self.graph = Graph()
        self.log_to_stdout = log_to_stdout
        self._log_fp = open(self.outdir / "run.log", "a", encoding="utf-8")
        self._graph_fp = open(self.outdir / "state_graph.jsonl", "a", encoding="utf-8")
        self._anom_fp = open(self.outdir / "anomalies.jsonl", "a", encoding="utf-8")
        self._find_fp = open(self.outdir / "findings.jsonl", "a", encoding="utf-8")
        self._trace_fp = open(self.outdir / "scroll_traces.jsonl", "a", encoding="utf-8")
        self._evidence_fp = open(self.outdir / "evidence_index.jsonl", "a", encoding="utf-8")

        self.current_sid: Optional[str] = None
        self.history: List[str] = []
        self.scenario: str = "init"
        self.scenario_history: List[str] = []
        self.scenario_results: Dict[str, Any] = {}
        self.anomalies: List[Dict[str, Any]] = []
        self.findings: List[Dict[str, Any]] = []
        self.raw_cache: Dict[str, Dict[str, Any]] = {}
        self.saved_states: set = set()
        self.saved_artifacts: set = set()
        self.action_no = 0
        self.stop_reason: str = ""
        self._anom_seq = 0
        self._finding_seq = 0
        self.trace_seq = 0
        self.started_at = datetime.now().astimezone().isoformat(timespec="seconds")
        self.initial_sid: Optional[str] = None

    # ------------------------------------------------------------------ logging
    def log(self, msg: str) -> None:
        line = "[%s] %s" % (datetime.now().strftime("%H:%M:%S"), msg)
        self._log_fp.write(line + "\n")
        self._log_fp.flush()
        if self.log_to_stdout:
            print(line, flush=True)

    def _write_jsonl(self, fp: Any, obj: Dict[str, Any]) -> None:
        fp.write(json.dumps(obj, ensure_ascii=False, sort_keys=True) + "\n")
        fp.flush()

    # ------------------------------------------------------------------ scenario
    def begin_scenario(self, name: str) -> None:
        self.scenario = name
        self.scenario_history = []
        self.log("=== scenario: %s ===" % name)

    @property
    def state(self) -> Optional[Dict[str, Any]]:
        if self.current_sid and self.current_sid in self.graph.states:
            return self.graph.states[self.current_sid]
        return None

    # ------------------------------------------------------------------ capture
    def capture(
        self,
        *,
        label: str = "",
        scenario: Optional[str] = None,
        save_raw: bool = False,
        note: str = "",
        raw_override: Optional[Tuple[Dict[str, Any], Optional[str]]] = None,
    ) -> Dict[str, Any]:
        if raw_override is None:
            raw, ui_xml = device_capture_with_ui(self.device)
        else:
            raw, ui_xml = raw_override
        snapshot = S.build_snapshot(
            top_text=raw.get("top", ""),
            window_text=raw.get("window", ""),
            activities_text=raw.get("activities", ""),
            ui_xml=ui_xml,
            package=self.package,
        )
        snapshot["label"] = label or ""
        snapshot["scenario"] = scenario or self.scenario
        if raw.get("errors"):
            snapshot["capture_errors"] = raw.get("errors")
        sid, is_new = self.graph.add_state(snapshot, label=label)
        rec = self.graph.states[sid]
        rec["scenario"] = rec.get("scenario") or (scenario or self.scenario)
        if is_new or sid not in self.raw_cache or save_raw:
            self.raw_cache[sid] = {
                "window": raw.get("window", ""),
                "activities": raw.get("activities", ""),
                "top": raw.get("top", ""),
                "ui_xml": ui_xml or "",
                "errors": raw.get("errors", []),
            }
        self.current_sid = sid
        if is_new:
            self._persist_state(rec)
            self._write_jsonl(
                self._graph_fp,
                {
                    "type": "state",
                    "sid": sid,
                    "sig": rec["sig"],
                    "ts": rec["ts"],
                    "label": rec.get("label", ""),
                    "scenario": rec.get("scenario", ""),
                    "activity": rec.get("activity", ""),
                    "package": rec.get("package", ""),
                    "dialog": rec.get("dialog", "none"),
                    "channel": rec.get("channel", ""),
                    "focus": rec.get("focus"),
                    "texts": [t.get("text", "") for t in rec.get("texts", [])][:25],
                    "counts": rec.get("counts", {}),
                },
            )
            if save_raw:
                self.save_artifacts(sid)
        if len(self.graph.states) >= self.budget.max_states and not self.budget.exhausted_reason:
            self.budget.exhausted_reason = "max_states(%d)" % self.budget.max_states
        if self.initial_sid is None:
            self.initial_sid = sid
        self.log(
            "capture %s %s act=%s dialog=%s focus=%s%s"
            % (
                sid,
                "(new)" if is_new else "(seen)",
                rec.get("activity"),
                rec.get("dialog"),
                (rec.get("focus") or {}).get("rid") or "-",
                (" note=" + note) if note else "",
            )
        )
        return rec

    def _persist_state(self, rec: Dict[str, Any]) -> None:
        sid = rec["sid"]
        if sid in self.saved_states:
            return
        path = self.outdir / "states" / ("%s.json" % sid)
        out = S.state_for_file(rec)
        out["sid"] = sid
        out["label"] = rec.get("label", "")
        out["scenario"] = rec.get("scenario", "")
        with open(path, "w", encoding="utf-8") as fp:
            json.dump(out, fp, ensure_ascii=False, indent=1, sort_keys=True)
        self.saved_states.add(sid)

    def save_artifacts(self, sid: str) -> List[str]:
        """将某状态的原始证据落盘（View Hierarchy / window / activities / uiautomator XML）。"""
        if sid in self.saved_artifacts:
            return self._artifact_paths(sid, existing_only=True)
        raw = self.raw_cache.get(sid)
        if not raw:
            return []
        base = self.outdir / "artifacts"
        base.mkdir(parents=True, exist_ok=True)
        paths: List[str] = []
        p_top = base / ("%s.top.txt" % sid)
        p_top.write_text(raw.get("top", ""), encoding="utf-8", errors="replace")
        paths.append(str(p_top.relative_to(self.outdir)))
        p_win = base / ("%s.window.txt" % sid)
        p_win.write_text(raw.get("window", ""), encoding="utf-8", errors="replace")
        paths.append(str(p_win.relative_to(self.outdir)))
        p_act = base / ("%s.activities.txt" % sid)
        p_act.write_text(raw.get("activities", ""), encoding="utf-8", errors="replace")
        paths.append(str(p_act.relative_to(self.outdir)))
        if raw.get("ui_xml"):
            p_ui = base / ("%s.ui.xml" % sid)
            p_ui.write_text(raw["ui_xml"], encoding="utf-8", errors="replace")
            paths.append(str(p_ui.relative_to(self.outdir)))
        self.saved_artifacts.add(sid)
        self._write_jsonl(
            self._evidence_fp,
            {"type": "state_artifacts", "sid": sid, "files": paths},
        )
        return paths

    def _artifact_paths(self, sid: str, existing_only: bool = False) -> List[str]:
        base = self.outdir / "artifacts"
        out = []
        for suffix in (".top.txt", ".window.txt", ".activities.txt", ".ui.xml"):
            p = base / (sid + suffix)
            if p.exists():
                out.append(str(p.relative_to(self.outdir)))
        return out

    # ------------------------------------------------------------------ findings / anomalies
    def record_finding(
        self,
        kind: str,
        *,
        severity: str = "info",
        detail: str = "",
        data: Optional[Dict[str, Any]] = None,
        state_sids: Optional[Sequence[str]] = None,
        save_evidence: bool = False,
        scenario: Optional[str] = None,
    ) -> Dict[str, Any]:
        self._finding_seq += 1
        evidence: List[str] = []
        if save_evidence:
            for sid in state_sids or []:
                if sid:
                    evidence.extend(self.save_artifacts(sid))
        entry = {
            "type": "finding",
            "id": "F%03d" % self._finding_seq,
            "ts": datetime.now().astimezone().isoformat(timespec="milliseconds"),
            "scenario": scenario or self.scenario,
            "kind": kind,
            "severity": severity,
            "detail": detail,
            "data": data or {},
            "state_sids": list(state_sids or []),
            "evidence": evidence,
            "repro_keys": list(self.scenario_history),
        }
        self.findings.append(entry)
        self._write_jsonl(self._find_fp, entry)
        return entry

    def record_anomaly(
        self,
        atype: str,
        *,
        severity: str = "suspect",
        detail: str = "",
        key: Optional[str] = None,
        from_sid: Optional[str] = None,
        to_sid: Optional[str] = None,
        data: Optional[Dict[str, Any]] = None,
        scenario: Optional[str] = None,
    ) -> Dict[str, Any]:
        self._anom_seq += 1
        evidence: List[str] = []
        for sid in (from_sid, to_sid):
            if sid:
                evidence.extend(self.save_artifacts(sid))
        entry = {
            "type": "anomaly",
            "id": "A%03d" % self._anom_seq,
            "ts": datetime.now().astimezone().isoformat(timespec="milliseconds"),
            "scenario": scenario or self.scenario,
            "type_name": atype,
            "severity": severity,
            "key": key,
            "from_sid": from_sid,
            "to_sid": to_sid,
            "detail": detail,
            "repro_keys": list(self.scenario_history),
            "data": data or {},
            "evidence": evidence,
        }
        self.anomalies.append(entry)
        self._write_jsonl(self._anom_fp, entry)
        self.log("ANOMALY %s %s: %s" % (entry["id"], atype, detail[:160]))
        return entry

    def record_scroll_trace(self, entry: Dict[str, Any]) -> None:
        self.trace_seq += 1
        out = dict(entry)
        out.setdefault("seq", self.trace_seq)
        out.setdefault("ts", datetime.now().astimezone().isoformat(timespec="milliseconds"))
        out.setdefault("scenario", self.scenario)
        self._write_jsonl(self._trace_fp, out)

    # ------------------------------------------------------------------ actions
    def press(
        self,
        key: str,
        *,
        scenario: Optional[str] = None,
        note: str = "",
        wait: Optional[float] = None,
        extra_wait: float = 0.0,
        center_override: Optional[Callable[[Dict[str, Any], Dict[str, Any]], Tuple[bool, str]]] = None,
        track_history: bool = True,
        label: str = "",
        save_raw: bool = False,
        ignore_budget: bool = False,
        dry: bool = False,
    ) -> Dict[str, Any]:
        key = normalize_key(key)
        before = self.state
        if before is None:
            raise RuntimeError("press() called before initial capture")
        from_sid = self.current_sid
        if not ignore_budget:
            self.budget.check_before_action(len(self.graph.states))
        if key == "CENTER":
            allowed, why = self.policy.center_allowed(before, override=center_override)
            if not allowed:
                self.log("CENTER blocked from %s: %s" % (from_sid, why))
                edge = {
                    "type": "edge",
                    "ts": datetime.now().astimezone().isoformat(timespec="milliseconds"),
                    "scenario": scenario or self.scenario,
                    "from": from_sid,
                    "key": "CENTER",
                    "to": from_sid,
                    "blocked": True,
                    "reason": why,
                    "changed": False,
                    "note": note,
                }
                self.graph.add_edge(edge)
                self._write_jsonl(self._graph_fp, edge)
                self.record_finding(
                    "CENTER_BLOCKED",
                    severity="safety",
                    detail="CENTER blocked on %s: %s" % (before.get("focus", {}).get("rid"), why),
                    data={"from_sid": from_sid, "reason": why},
                    state_sids=[from_sid],
                    scenario=scenario,
                )
                return {
                    "ok": False,
                    "blocked": True,
                    "reason": why,
                    "key": key,
                    "from": from_sid,
                    "to": from_sid,
                    "changed": False,
                    "state_before": before,
                    "state_after": before,
                }
        if dry:
            return {"ok": True, "dry": True, "key": key, "from": from_sid}
        ok, err = self.device.send_key(key)
        self.action_no += 1
        self.budget.actions += 1
        if track_history:
            self.history.append(key)
            self.scenario_history.append(key)
        key_wait = self.settle.get(key, 0.5) if wait is None else wait
        if ok:
            time.sleep(max(0.0, key_wait) + max(0.0, extra_wait))
        if not ok:
            self.record_anomaly(
                "KEY_EVENT_FAILED",
                severity="suspect",
                detail="adb input keyevent failed for %s: %s" % (key, err),
                key=key,
                from_sid=from_sid,
                to_sid=from_sid,
                scenario=scenario,
            )
            return {
                "ok": False,
                "blocked": False,
                "error": err,
                "key": key,
                "from": from_sid,
                "to": from_sid,
                "changed": False,
                "state_before": before,
                "state_after": before,
            }
        after = self.capture(
            label=label or note,
            scenario=scenario or self.scenario,
            save_raw=save_raw,
            note="after %s" % key,
        )
        to_sid = self.current_sid
        edge = {
            "type": "edge",
            "ts": datetime.now().astimezone().isoformat(timespec="milliseconds"),
            "scenario": scenario or self.scenario,
            "from": from_sid,
            "key": key,
            "to": to_sid,
            "blocked": False,
            "changed": from_sid != to_sid,
            "from_sig": before.get("sig"),
            "to_sig": after.get("sig"),
            "note": note,
            "action_no": self.action_no,
        }
        self.graph.add_edge(edge)
        self._write_jsonl(self._graph_fp, edge)
        result = {
            "ok": True,
            "blocked": False,
            "key": key,
            "from": from_sid,
            "to": to_sid,
            "changed": from_sid != to_sid,
            "state_before": before,
            "state_after": after,
            "edge": edge,
            "anomalies": [],
        }
        self._analyze_transition(before, after, key, from_sid, to_sid, scenario, result)
        # 风险页面自动回退（只发 BACK，绝不按 OK）
        risky, rwhy = self.policy.risky_page(after)
        if risky:
            result["escape"] = self.safety_escape(after, rwhy, scenario=scenario)
            result["state_after"] = self.state
            result["to"] = self.current_sid
        return result

    def long_press(
        self,
        key: str = "CENTER",
        *,
        scenario: Optional[str] = None,
        note: str = "",
        wait: float = 0.8,
        track_history: bool = True,
        ignore_budget: bool = False,
    ) -> Dict[str, Any]:
        key = normalize_key(key)
        before = self.state
        if before is None:
            raise RuntimeError("long_press() called before initial capture")
        from_sid = self.current_sid
        if not ignore_budget:
            self.budget.check_before_action(len(self.graph.states))
        if key == "CENTER":
            allowed, why = self.policy.center_allowed(before)
            if not allowed:
                self.record_finding(
                    "CENTER_BLOCKED",
                    severity="safety",
                    detail="long-press CENTER blocked: %s" % why,
                    data={"from_sid": from_sid, "reason": why},
                    state_sids=[from_sid],
                )
                return {"ok": False, "blocked": True, "reason": why, "key": "LONG_" + key}
        ok, err = self.device.long_press(key)
        self.action_no += 1
        self.budget.actions += 1
        if track_history:
            self.history.append("LONG_" + key)
            self.scenario_history.append("LONG_" + key)
        if ok:
            time.sleep(wait)
        if not ok:
            self.record_anomaly(
                "KEY_EVENT_FAILED",
                detail="adb longpress failed: %s" % err,
                key="LONG_" + key,
                from_sid=from_sid,
                to_sid=from_sid,
                scenario=scenario,
            )
            return {"ok": False, "error": err, "from": from_sid, "to": from_sid, "changed": False}
        after = self.capture(label="longpress", scenario=scenario or self.scenario)
        to_sid = self.current_sid
        edge = {
            "type": "edge",
            "ts": datetime.now().astimezone().isoformat(timespec="milliseconds"),
            "scenario": scenario or self.scenario,
            "from": from_sid,
            "key": "LONG_" + key,
            "to": to_sid,
            "blocked": False,
            "changed": from_sid != to_sid,
            "note": note,
            "action_no": self.action_no,
        }
        self.graph.add_edge(edge)
        self._write_jsonl(self._graph_fp, edge)
        result = {
            "ok": True,
            "key": "LONG_" + key,
            "from": from_sid,
            "to": to_sid,
            "changed": from_sid != to_sid,
            "state_before": before,
            "state_after": after,
            "edge": edge,
            "anomalies": [],
        }
        self._analyze_transition(before, after, "LONG_" + key, from_sid, to_sid, scenario, result)
        return result

    # ------------------------------------------------------------------ anomaly analysis
    def _focus_center(self, state: Dict[str, Any]) -> Optional[Tuple[float, float]]:
        return S.focus_center(state)

    def directional_candidate(
        self, state: Dict[str, Any], key: str
    ) -> Optional[Dict[str, Any]]:
        """几何上在 key 方向存在可聚焦可点击邻节点时返回候选（用于方向键无响应判定）。"""
        fb = S.focus_bounds(state)
        if not fb:
            return None
        fcx, fcy = (fb[0] + fb[2]) / 2.0, (fb[1] + fb[3]) / 2.0
        fw, fh = fb[2] - fb[0], fb[3] - fb[1]
        foc_rid = S.focus_rid(state)
        for n in state.get("focusable_nodes", []) or []:
            if not n.get("clickable"):
                continue
            b = n.get("bounds") or []
            if len(b) != 4 or b[2] <= b[0] or b[3] <= b[1]:
                continue
            ncx, ncy = (b[0] + b[2]) / 2.0, (b[1] + b[3]) / 2.0
            nw, nh = b[2] - b[0], b[3] - b[1]
            if n.get("rid") == foc_rid and abs(ncx - fcx) < 5 and abs(ncy - fcy) < 5:
                continue
            if key == "RIGHT":
                if ncx <= fcx + 30:
                    continue
                if min(fb[3], b[3]) - max(fb[1], b[1]) < 0.25 * min(fh, nh):
                    continue
                return n
            if key == "LEFT":
                if ncx >= fcx - 30:
                    continue
                if min(fb[3], b[3]) - max(fb[1], b[1]) < 0.25 * min(fh, nh):
                    continue
                return n
            if key == "DOWN":
                if ncy <= fcy + 30:
                    continue
                if min(fb[2], b[2]) - max(fb[0], b[0]) < 0.25 * min(fw, nw):
                    continue
                return n
            if key == "UP":
                if ncy >= fcy - 30:
                    continue
                if min(fb[2], b[2]) - max(fb[0], b[0]) < 0.25 * min(fw, nw):
                    continue
                return n
        return None

    def _analyze_transition(
        self,
        before: Dict[str, Any],
        after: Dict[str, Any],
        key: str,
        from_sid: str,
        to_sid: str,
        scenario: Optional[str],
        result: Dict[str, Any],
    ) -> None:
        base_key = key.replace("LONG_", "")
        # 1) 意外退出到外部包/桌面
        if before.get("package") == self.package and after.get("package") != self.package:
            result["anomalies"].append(
                self.record_anomaly(
                    "UNEXPECTED_APP_EXIT",
                    severity="critical",
                    detail="foreground package changed %s -> %s after %s"
                    % (before.get("package"), after.get("package"), key),
                    key=key,
                    from_sid=from_sid,
                    to_sid=to_sid,
                    scenario=scenario,
                )
            )
        # 2) 方向键/MENU 引起跨 Activity 跳转（非预期退出/跳页）
        if (
            key in DIRECTIONS + ("MENU",)
            and before.get("package") == self.package
            and after.get("package") == self.package
            and before.get("activity") != after.get("activity")
        ):
            result["anomalies"].append(
                self.record_anomaly(
                    "UNEXPECTED_ACTIVITY_TRANSITION",
                    severity="suspect",
                    detail="direction/menu key %s changed activity %s -> %s"
                    % (key, before.get("activity"), after.get("activity")),
                    key=key,
                    from_sid=from_sid,
                    to_sid=to_sid,
                    scenario=scenario,
                )
            )
        # 3) 焦点丢失（页面仍有可聚焦节点）
        if (
            before.get("focus")
            and not after.get("focus")
            and before.get("activity") == after.get("activity")
            and after.get("activity") not in ("PlayerActivity", "")
            and after.get("package") == self.package
            and after.get("dialog") in ("none", "")
            and after.get("focusable_nodes")
        ):
            result["anomalies"].append(
                self.record_anomaly(
                    "FOCUS_LOST",
                    severity="suspect",
                    detail="focused node vanished after %s while %d focusable nodes remain"
                    % (key, len(after.get("focusable_nodes") or [])),
                    key=key,
                    from_sid=from_sid,
                    to_sid=to_sid,
                    scenario=scenario,
                )
            )
        # 4) 方向键无响应（几何上有邻节点）
        if key in DIRECTIONS and after.get("sig") == before.get("sig"):
            cand = self.directional_candidate(before, key)
            if cand is not None:
                result["anomalies"].append(
                    self.record_anomaly(
                        "DIRECTION_NO_RESPONSE_SUSPECT",
                        severity="suspect",
                        detail="%s produced no state change although candidate focusable node %s lies in that direction"
                        % (key, cand.get("rid") or cand.get("cls")),
                        key=key,
                        from_sid=from_sid,
                        to_sid=to_sid,
                        data={"candidate": cand},
                        scenario=scenario,
                    )
                )
        # 5) 焦点方向逆转 / 大幅跳变
        if key in DIRECTIONS and before.get("focus") and after.get("focus"):
            c1 = self._focus_center(before)
            c2 = self._focus_center(after)
            if c1 and c2 and before.get("activity") == after.get("activity"):
                dx, dy = c2[0] - c1[0], c2[1] - c1[1]
                fb, fa = before.get("focus") or {}, after.get("focus") or {}
                same_item = (
                    fb.get("rid") == fa.get("rid")
                    and bool(fb.get("label"))
                    and fb.get("label") == fa.get("label")
                )
                tab_row_move = (
                    key in ("LEFT", "RIGHT")
                    and fb.get("rid") in ("tab_item", "region_tab")
                    and fa.get("rid") in ("tab_item", "region_tab")
                )
                if same_item and (
                    (key == "DOWN" and dy < -30)
                    or (key == "UP" and dy > 30)
                    or (key == "RIGHT" and dx < -30)
                    or (key == "LEFT" and dx > 30)
                ):
                    # 同一焦点项因容器滚动被重新定位（如频道行卡 DOWN 先滚动居中再换行）
                    result["anomalies"].append(
                        self.record_anomaly(
                            "FOCUS_SCROLL_RECENTER",
                            severity="suspect",
                            detail="%s kept focus on same item '%s' while scrolling viewport dx=%.1f dy=%.1f"
                            % (key, (fa.get("label") or "")[:48], dx, dy),
                            key=key,
                            from_sid=from_sid,
                            to_sid=to_sid,
                            scenario=scenario,
                        )
                    )
                elif not tab_row_move and (
                    (key == "DOWN" and dy < -30)
                    or (key == "UP" and dy > 30)
                    or (key == "RIGHT" and dx < -30)
                    or (key == "LEFT" and dx > 30)
                ):
                    result["anomalies"].append(
                        self.record_anomaly(
                            "FOCUS_DIRECTION_REVERSAL",
                            severity="suspect",
                            detail="%s moved focus opposite direction dx=%.1f dy=%.1f (%s -> %s)"
                            % (
                                key,
                                dx,
                                dy,
                                S.focus_rid(before) or before["focus"].get("cls"),
                                S.focus_rid(after) or after["focus"].get("cls"),
                            ),
                            key=key,
                            from_sid=from_sid,
                            to_sid=to_sid,
                            scenario=scenario,
                        )
                    )
                if key in ("UP", "DOWN") and abs(dy) > 780:
                    result["anomalies"].append(
                        self.record_anomaly(
                            "FOCUS_LARGE_JUMP",
                            severity="suspect",
                            detail="%s moved focus %.0fpx vertically (%s -> %s)"
                            % (
                                key,
                                dy,
                                S.focus_rid(before) or "?",
                                S.focus_rid(after) or "?",
                            ),
                            key=key,
                            from_sid=from_sid,
                            to_sid=to_sid,
                            scenario=scenario,
                        )
                    )
        # 6) uiautomator 通道回退
        if (
            before.get("ui_ok")
            and not after.get("ui_ok")
            and after.get("activity") not in ("PlayerActivity",)
        ):
            result["anomalies"].append(
                self.record_anomaly(
                    "UI_DUMP_FALLBACK",
                    severity="suspect",
                    detail="uiautomator dump unavailable after %s; fell back to hierarchy-only"
                    % key,
                    key=key,
                    from_sid=from_sid,
                    to_sid=to_sid,
                    scenario=scenario,
                )
            )

    # ------------------------------------------------------------------ safety escape & recovery
    def safety_escape(
        self, state: Dict[str, Any], reason: str, *, scenario: Optional[str] = None
    ) -> Dict[str, Any]:
        """发现支付/开通/登录等风险页面时立即 BACK 脱离（最多 2 次），绝不按 OK。"""
        from_sid = self.current_sid
        details = [reason]
        st = state
        for _ in range(2):
            ok, err = self.device.send_key("BACK")
            self.budget.actions += 1
            self.action_no += 1
            if not ok:
                details.append("BACK failed: %s" % err)
                break
            time.sleep(0.7)
            st = self.capture(label="safety_escape", scenario=scenario or self.scenario, save_raw=True)
            to_sid = self.current_sid
            edge = {
                "type": "edge",
                "ts": datetime.now().astimezone().isoformat(timespec="milliseconds"),
                "scenario": scenario or self.scenario,
                "from": from_sid,
                "key": "BACK",
                "to": to_sid,
                "blocked": False,
                "changed": from_sid != to_sid,
                "note": "safety_escape",
            }
            self.graph.add_edge(edge)
            self._write_jsonl(self._graph_fp, edge)
            risky, why = self.policy.risky_page(st)
            details.append("after BACK %s risky=%s %s" % (to_sid, risky, why))
            if not risky:
                break
            from_sid = to_sid
        entry = self.record_finding(
            "SAFETY_ESCAPE",
            severity="safety",
            detail="auto-BACK escaped risky screen: " + "; ".join(details),
            data={"reason": reason, "from_sid": state.get("sid"), "to_sid": self.current_sid},
            state_sids=[state.get("sid"), self.current_sid],
            save_evidence=True,
            scenario=scenario,
        )
        return entry

    def _run_tvlaunch_warm(self) -> None:
        script = Path(__file__).resolve().parent.parent / "tvlaunch.sh"
        if not script.exists():
            self.log("tvlaunch.sh missing; cannot warm launch")
            return
        env = dict(os.environ)
        env["TV_LOCK_HELD"] = "1"
        env["TV_ADB_SERIAL"] = getattr(self.device, "serial", "127.0.0.1:15555")
        try:
            subprocess.run(
                [str(script), "--warm"],
                stdout=subprocess.PIPE,
                stderr=subprocess.STDOUT,
                timeout=25,
                env=env,
                text=True,
            )
        except Exception as exc:  # pragma: no cover - 设备通道异常兜底
            self.log("tvlaunch --warm failed: %s" % exc)

    def recover_to_home(self, max_steps: int = 10) -> bool:
        """有界恢复：回到 MainActivity 首页（无弹窗、无覆盖页）。仅使用 BACK/暖启动。"""
        self.log("recover_to_home begin")
        for i in range(max_steps):
            st = self.state
            if st is None:
                st = self.capture(label="recover", scenario="recovery")
                continue
            if (
                st.get("activity") == "MainActivity"
                and st.get("package") == self.package
                and st.get("dialog") == "none"
                and not any(S.state_has_id(st, x) for x in OVERLAY_READONLY_IDS)
            ):
                self.log("recover_to_home done at %s" % self.current_sid)
                return True
            if st.get("package") != self.package or not st.get("activity"):
                self.log("external foreground (%s/%s); warm launch" % (st.get("package"), st.get("activity")))
                self._run_tvlaunch_warm()
                time.sleep(1.0)
                self.capture(label="recover_launch", scenario="recovery")
                continue
            if st.get("activity") == "PlayerActivity":
                self.log("in PlayerActivity; double BACK to exit")
                self.device.send_key("BACK")
                time.sleep(0.25)
                self.device.send_key("BACK")
                self.budget.actions += 2
                self.action_no += 2
                time.sleep(0.9)
                self.capture(label="recover_player", scenario="recovery")
                continue
            # 弹窗 / 覆盖页 / 其它 biltv Activity：单次 BACK
            self.press(
                "BACK",
                scenario="recovery",
                note="recover_to_home",
                track_history=False,
                ignore_budget=True,
            )
        st = self.state
        ok = bool(
            st
            and st.get("activity") == "MainActivity"
            and st.get("package") == self.package
            and st.get("dialog") == "none"
            and not any(S.state_has_id(st, x) for x in OVERLAY_READONLY_IDS)
        )
        self.log("recover_to_home %s" % ("OK" if ok else "FAILED"))
        return ok

    # ------------------------------------------------------------------ navigation
    def navigate_to(
        self,
        target_sid: str,
        *,
        scenario: Optional[str] = None,
        max_keys: int = 24,
    ) -> bool:
        """沿已发现边的路径（含方向键反向假设）回到目标状态；每步都验证。"""
        if self.current_sid == target_sid:
            return True
        path = self.graph.path_keys(self.current_sid or "", target_sid, max_len=max_keys)
        if path is None:
            self.log("navigate_to %s: no path from %s" % (target_sid, self.current_sid))
            return False
        self.log("navigate_to %s via %s" % (target_sid, ",".join(path)))
        for k in path:
            try:
                res = self.press(
                    k,
                    scenario=scenario or self.scenario,
                    note="nav_to_%s" % target_sid,
                    track_history=False,
                )
            except BudgetExceeded:
                return False
            if not res.get("ok"):
                return False
        ok = self.current_sid == target_sid
        if not ok:
            self.log(
                "navigate_to %s mismatch: ended at %s" % (target_sid, self.current_sid)
            )
        return ok

    def model_explore(
        self,
        *,
        keys: Sequence[str] = ("UP", "DOWN", "LEFT", "RIGHT", "CENTER", "BACK", "MENU"),
        max_new_states: int = 10,
        max_depth: int = 2,
        scenario: str = "model_explore",
        center_override: Optional[Callable[[Dict[str, Any], Dict[str, Any]], Tuple[bool, str]]] = None,
    ) -> Dict[str, Any]:
        """有界 DFS 状态机探索：从当前状态枚举 key 转移，签名哈希去重、预算封顶。"""
        if self.state is None:
            self.capture(label="model_start", scenario=scenario)
        start_sid = self.current_sid
        start_states = len(self.graph.states)
        start_actions = self.budget.actions
        expanded: set = set()
        nav_failures = 0
        new_states_found: List[str] = []
        stop_reason = ""
        self.log(
            "model_explore start sid=%s states=%d budget(actions=%d,%ds)"
            % (start_sid, start_states, self.budget.max_actions, self.budget.max_seconds)
        )

        def explore(sid: str, depth: int) -> None:
            nonlocal nav_failures, stop_reason
            if stop_reason:
                return
            if sid in expanded:
                return
            if depth > max_depth:
                return
            if len(self.graph.states) - start_states >= max_new_states:
                stop_reason = "max_new_states(%d)" % max_new_states
                return
            expanded.add(sid)
            for key in keys:
                if stop_reason:
                    return
                if self.graph.has_edge(sid, key):
                    continue
                if len(self.graph.states) - start_states >= max_new_states:
                    stop_reason = "max_new_states(%d)" % max_new_states
                    return
                try:
                    if not self.navigate_to(sid, scenario=scenario):
                        nav_failures += 1
                        self.record_finding(
                            "NAVIGATION_FAILED",
                            severity="info",
                            detail="cannot return to %s to test %s" % (sid, key),
                            data={"target_sid": sid, "key": key, "current_sid": self.current_sid},
                        )
                        if nav_failures >= 3:
                            stop_reason = "navigation_failures(3)"
                            return
                        continue
                    before_n = len(self.graph.states)
                    res = self.press(
                        key,
                        scenario=scenario,
                        note="model %s d%d" % (sid, depth),
                        center_override=center_override,
                    )
                    if res.get("blocked"):
                        continue
                    to_sid = res.get("to")
                    if len(self.graph.states) > before_n and to_sid:
                        new_states_found.append(to_sid)
                    if (
                        to_sid
                        and to_sid != sid
                        and to_sid not in expanded
                        and depth < max_depth
                        and len(self.graph.states) - start_states < max_new_states
                    ):
                        explore(to_sid, depth + 1)
                except BudgetExceeded as exc:
                    stop_reason = "budget:" + exc.reason
                    return

        explore(start_sid, 0)
        if self.budget.exhausted_reason and not stop_reason:
            stop_reason = "budget:" + self.budget.exhausted_reason
        summary = {
            "scenario": scenario,
            "start_sid": start_sid,
            "states_before": start_states,
            "states_after": len(self.graph.states),
            "new_states": new_states_found,
            "actions_used": self.budget.actions - start_actions,
            "nav_failures": nav_failures,
            "stop_reason": stop_reason,
            "expanded": sorted(expanded),
        }
        self.scenario_results[scenario] = summary
        self.record_finding("MODEL_EXPLORE_SUMMARY", data=summary, detail="bounded model exploration finished")
        return summary

    # ------------------------------------------------------------------ close
    def close(self) -> None:
        for fp in (
            self._log_fp,
            self._graph_fp,
            self._anom_fp,
            self._find_fp,
            self._trace_fp,
            self._evidence_fp,
        ):
            try:
                fp.close()
            except Exception:
                pass
