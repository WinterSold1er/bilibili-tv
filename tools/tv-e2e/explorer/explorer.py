#!/usr/bin/env python3
"""explorer.py — 真机模型驱动 E2E 穷尽探索器 CLI。

用法:
  python3 tools/tv-e2e/explorer/explorer.py selftest
      离线自测（解析器夹具 / 安全策略 / 假设备状态机 / 异常 / 预算 / 报告），不碰设备。

  python3 tools/tv-e2e/explorer/explorer.py probe [--out DIR]
      采集一次当前状态（View Hierarchy + uiautomator）并打印摘要（干跑验证通道）。

  python3 tools/tv-e2e/explorer/explorer.py run --out docs/e2e/explorer/run-XXXX \
      [--scenarios home_focus_scroll,profile_overlay,...] \
      [--max-actions 180] [--max-states 150] [--max-seconds 900] \
      [--max-feed-down 26] [--max-channel-down 16] [--max-overlay-down 10] \
      [--model-states 4] [--model-depth 2] [--no-cold-restore]
      真机有界探索（自动经 tools/tv-e2e/tvlock.sh 重执行自身，整轮持锁）。

环境变量: TV_ADB_SERIAL（默认 127.0.0.1:15555）。
"""
from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
import time
from datetime import datetime
from pathlib import Path
from typing import Any, Dict, List, Optional

# 直接作为脚本运行时，把 tools/tv-e2e 加入 sys.path 并以 package `explorer` 导入，
# 使模块间相对导入与包内行为一致。
if __package__ in (None, ""):
    _pkg_parent = str(Path(__file__).resolve().parent.parent)
    if _pkg_parent not in sys.path:
        sys.path.insert(0, _pkg_parent)
    __package__ = "explorer"

from explorer import state as S  # noqa: E402
from explorer.device import AdbDevice, TARGET_PACKAGE, device_capture_with_ui  # noqa: E402
from explorer.engine import Budget, BudgetExceeded, Explorer, Policy  # noqa: E402
from explorer.scenarios import at_clean_home, run_scenarios  # noqa: E402
from explorer.report import generate_reports  # noqa: E402


TVLOCK = Path(__file__).resolve().parent.parent / "tvlock.sh"
WORKSPACE = Path(__file__).resolve().parents[3]
DEFAULT_OUT_ROOT = WORKSPACE / "docs" / "e2e" / "explorer"


def ensure_tvlock() -> None:
    """设备命令必须持锁：未持锁时经 tools/tv-e2e/tvlock.sh 重新执行自身（整轮持锁）。"""
    if os.environ.get("TV_LOCK_HELD") == "1":
        return
    if not TVLOCK.exists():
        raise SystemExit("ERROR: 找不到 tools/tv-e2e/tvlock.sh: %s" % TVLOCK)
    os.execv(
        str(TVLOCK),
        [str(TVLOCK), sys.executable, str(Path(__file__).resolve()), *sys.argv[1:]],
    )


def cmd_selftest(args: argparse.Namespace) -> int:
    from explorer import selftest

    return selftest.run_all()


def cmd_probe(args: argparse.Namespace) -> int:
    ensure_tvlock()
    device = AdbDevice(serial=args.serial)
    if not device.is_online():
        print("ERROR: device %s offline; run tools/tv-e2e/tvconnect.sh" % device.serial, file=sys.stderr)
        return 2
    raw, ui_xml = device_capture_with_ui(device)
    st = S.build_snapshot(
        top_text=raw.get("top", ""),
        window_text=raw.get("window", ""),
        activities_text=raw.get("activities", ""),
        ui_xml=ui_xml,
        package=TARGET_PACKAGE,
    )
    if args.out:
        out = Path(args.out)
        out.mkdir(parents=True, exist_ok=True)
        (out / "probe.top.txt").write_text(raw.get("top", ""), encoding="utf-8", errors="replace")
        (out / "probe.window.txt").write_text(raw.get("window", ""), encoding="utf-8", errors="replace")
        (out / "probe.activities.txt").write_text(raw.get("activities", ""), encoding="utf-8", errors="replace")
        if ui_xml:
            (out / "probe.ui.xml").write_text(ui_xml, encoding="utf-8", errors="replace")
        with open(out / "probe.state.json", "w", encoding="utf-8") as fp:
            json.dump(S.state_for_file(st), fp, ensure_ascii=False, indent=2, sort_keys=True)
    summary = S.state_summary(st)
    summary["sig"] = st["sig"]
    summary["ts"] = st["ts"]
    summary["resources"] = {
        "activity_component": st.get("activity_component"),
        "window_component": st.get("window_component"),
        "hierarchy_activity": st.get("hierarchy_activity"),
    }
    summary["visible_ids_sample"] = st.get("visible_ids", [])[:30]
    print("PROBE_JSON " + json.dumps(summary, ensure_ascii=False, sort_keys=True))
    return 0


def _write_json(path: Path, obj: Any) -> None:
    with open(path, "w", encoding="utf-8") as fp:
        json.dump(obj, fp, ensure_ascii=False, indent=2, sort_keys=True)


def _dropbox_for_file(snap: Dict[str, Any]) -> Dict[str, Any]:
    out = dict(snap)
    secs = out.get("target_sections") or []
    out["target_sections_count"] = len(secs)
    out["target_sections_first_line"] = [
        (s.splitlines()[0][:200] if s.splitlines() else "") for s in secs[:20]
    ]
    out["target_sections"] = secs  # 保留全文供 diff
    return out


def restore_final_home(exp: Explorer, args: argparse.Namespace) -> Dict[str, Any]:
    """结束恢复：优先 tvlaunch --cold（回到干净 MainActivity 首页），兜底 recover_to_home。"""
    exp.begin_scenario("final_restore")
    before = exp.capture(label="before_restore")
    info: Dict[str, Any] = {
        "method": "",
        "before_sid": exp.current_sid,
        "before_activity": before.get("activity"),
        "launch_rc": None,
        "launch_output": "",
        "verified": False,
    }
    launch_script = Path(__file__).resolve().parent.parent / "tvlaunch.sh"
    if not args.no_cold_restore and launch_script.exists():
        env = dict(os.environ)
        env["TV_LOCK_HELD"] = "1"
        env["TV_ADB_SERIAL"] = exp.device.serial
        try:
            cp = subprocess.run(
                [str(launch_script), "--cold"],
                stdout=subprocess.PIPE,
                stderr=subprocess.STDOUT,
                timeout=50,
                env=env,
                text=True,
            )
            info["method"] = "tvlaunch.sh --cold"
            info["launch_rc"] = cp.returncode
            info["launch_output"] = cp.stdout or ""
        except Exception as exc:
            info["method"] = "tvlaunch.sh --cold (failed: %r)" % (exc,)
            info["launch_output"] = repr(exc)
        time.sleep(1.2)
        st = exp.capture(label="after_cold_restore", save_raw=True)
        info["after_sid"] = exp.current_sid
        info["after_activity"] = st.get("activity")
        if at_clean_home(st):
            info["verified"] = True
        else:
            exp.log("cold restore not clean (activity=%s dialog=%s); trying recover_to_home" % (st.get("activity"), st.get("dialog")))
    if not info["verified"]:
        ok = exp.recover_to_home()
        after = exp.capture(label="after_recover_restore", save_raw=True)
        info["method"] = (info["method"] + " + recover_to_home").strip(" +")
        info["after_sid"] = exp.current_sid
        info["after_activity"] = after.get("activity")
        info["verified"] = bool(ok and at_clean_home(after))
    exp.record_finding(
        "FINAL_RESTORE",
        severity="evidence",
        detail="结束恢复 %s -> activity=%s verified=%s"
        % (info["method"], info.get("after_activity"), info["verified"]),
        data={k: v for k, v in info.items() if k != "launch_output"},
        state_sids=[info.get("before_sid"), info.get("after_sid")],
        save_evidence=True,
        scenario="final_restore",
    )
    return info


def cmd_run(args: argparse.Namespace) -> int:
    ensure_tvlock()
    outdir = Path(args.out) if args.out else DEFAULT_OUT_ROOT / ("run-" + datetime.now().strftime("%Y%m%d-%H%M%S"))
    if outdir.exists() and any(outdir.iterdir()):
        print("ERROR: output directory exists and is non-empty: %s" % outdir, file=sys.stderr)
        return 2
    outdir.mkdir(parents=True, exist_ok=True)
    device = AdbDevice(serial=args.serial)
    if not device.is_online():
        print("ERROR: device %s offline (run tools/tv-e2e/tvconnect.sh first)" % device.serial, file=sys.stderr)
        return 2

    start_dt = datetime.now().astimezone()
    t0 = time.monotonic()
    config = {
        "serial": device.serial,
        "package": TARGET_PACKAGE,
        "outdir": str(outdir),
        "max_actions": args.max_actions,
        "max_states": args.max_states,
        "max_seconds": args.max_seconds,
        "scenarios": args.scenarios or "all",
        "max_feed_down": args.max_feed_down,
        "max_channel_down": args.max_channel_down,
        "max_overlay_down": args.max_overlay_down,
        "feed_stuck_limit": args.feed_stuck_limit,
        "model_max_states": args.model_states,
        "model_max_depth": args.model_depth,
        "repeat_up_count": args.repeat_up,
        "round2_max_feed_down": args.round2_max_feed_down,
        "round2_target_unique": args.round2_target_unique,
        "round2_boundary_attempts": args.round2_boundary_attempts,
        "round2_cross_down": args.round2_cross_down,
        "round2_follow_down": args.round2_follow_down,
        "no_cold_restore": args.no_cold_restore,
        "argv": sys.argv,
    }
    _write_json(outdir / "run_config.json", config)

    # 基线 dropbox
    drop_before = device.dropbox_snapshot()
    _write_json(outdir / "dropbox_baseline.json", _dropbox_for_file(drop_before))

    budget = Budget(
        max_actions=args.max_actions,
        max_states=args.max_states,
        max_seconds=args.max_seconds,
    )
    exp = Explorer(
        device,
        str(outdir),
        budget=budget,
        policy=Policy(),
        log_to_stdout=True,
    )
    exp.log("run start serial=%s out=%s budgets actions=%d states=%d seconds=%.0f" % (
        device.serial, outdir, budget.max_actions, budget.max_states, budget.max_seconds))
    initial = exp.capture(label="initial", scenario="init", save_raw=True)
    exp.save_artifacts(exp.current_sid or "")
    exp.log("initial state sid=%s activity=%s dialog=%s focus=%s" % (
        exp.current_sid, initial.get("activity"), initial.get("dialog"), S.focus_rid(initial)))

    only = None
    if args.scenarios:
        only = [x.strip() for x in args.scenarios.split(",") if x.strip()]
    cfg = {
        "max_feed_down": args.max_feed_down,
        "max_channel_down": args.max_channel_down,
        "max_overlay_down": args.max_overlay_down,
        "feed_stuck_limit": args.feed_stuck_limit,
        "model_max_states": args.model_states,
        "model_max_depth": args.model_depth,
        "repeat_up_count": args.repeat_up,
        "round2_max_feed_down": args.round2_max_feed_down,
        "round2_target_unique": args.round2_target_unique,
        "round2_boundary_attempts": args.round2_boundary_attempts,
        "round2_cross_down": args.round2_cross_down,
        "round2_follow_down": args.round2_follow_down,
    }
    results = run_scenarios(exp, only=only, cfg=cfg)
    exp.log("scenarios finished; stop_reason=%s states=%d actions=%d" % (
        exp.stop_reason or exp.budget.exhausted_reason or "", len(exp.graph.states), exp.budget.actions))

    # 恢复首页
    restore = restore_final_home(exp, args)
    exp.log("final restore verified=%s method=%s" % (restore.get("verified"), restore.get("method")))

    # 终态 dropbox
    drop_after = device.dropbox_snapshot()
    _write_json(outdir / "dropbox_final.json", _dropbox_for_file(drop_after))
    before_set = set(drop_before.get("target_sections") or [])
    after_set = set(drop_after.get("target_sections") or [])
    new_sections = sorted(after_set - before_set)
    if new_sections:
        (outdir / "dropbox_new_entries.txt").write_text("\n\n".join(new_sections) + "\n", encoding="utf-8")

    end_dt = datetime.now().astimezone()
    elapsed = time.monotonic() - t0
    meta = {
        "start_time": start_dt.isoformat(timespec="seconds"),
        "end_time": end_dt.isoformat(timespec="seconds"),
        "elapsed_seconds": round(elapsed, 2),
        "serial": device.serial,
        "package": TARGET_PACKAGE,
        "config": config,
        "dropbox_before": drop_before,
        "dropbox_after": drop_after,
        "restore": {k: v for k, v in restore.items() if k != "launch_output"},
        "scenario_results": results,
    }
    summary = generate_reports(exp, outdir, meta)
    summary_extra = {
        "new_dropbox_target_entries": len(new_sections),
        "restore_verified": restore.get("verified"),
    }
    exp.log("run finished elapsed=%.1fs states=%d edges=%d anomalies=%d findings=%d restore=%s new_crash=%d" % (
        elapsed,
        len(exp.graph.states),
        len(exp.graph.edges),
        len(exp.anomalies),
        len(exp.findings),
        restore.get("verified"),
        len(new_sections),
    ))
    exp.close()

    print(json.dumps({
        "outdir": str(outdir),
        "elapsed_seconds": round(elapsed, 2),
        "states": summary["stats"]["states"],
        "edges": summary["stats"]["edges_total"],
        "anomalies": summary["stats"]["anomalies"],
        "findings": summary["stats"]["findings"],
        "stop_reason": summary.get("stop_reason"),
        "restore_verified": restore.get("verified"),
        "new_dropbox_target_entries": len(new_sections),
        "final_activity": summary.get("final_state", {}).get("activity"),
        "final_dialog": summary.get("final_state", {}).get("dialog"),
        "summary_md": str(outdir / "summary.md"),
    }, ensure_ascii=False, indent=2))
    if not restore.get("verified"):
        return 3
    if new_sections:
        return 4
    return 0


def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(description="bilibili-tv 真机模型驱动 E2E 探索器")
    sub = p.add_subparsers(dest="cmd", required=True)

    sp = sub.add_parser("selftest", help="离线自测（不碰设备）")
    sp.set_defaults(func=cmd_selftest)

    pp = sub.add_parser("probe", help="采集一次当前状态并打印摘要")
    pp.add_argument("--serial", default=None)
    pp.add_argument("--out", default=None)
    pp.set_defaults(func=cmd_probe)

    pr = sub.add_parser("run", help="真机有界探索")
    pr.add_argument("--serial", default=None)
    pr.add_argument("--out", default=None)
    pr.add_argument("--scenarios", default=None, help="逗号分隔场景名；缺省全部")
    pr.add_argument("--max-actions", type=int, default=180)
    pr.add_argument("--max-states", type=int, default=150)
    pr.add_argument("--max-seconds", type=float, default=900.0)
    pr.add_argument("--max-feed-down", type=int, default=26)
    pr.add_argument("--max-channel-down", type=int, default=16)
    pr.add_argument("--max-overlay-down", type=int, default=10)
    pr.add_argument("--feed-stuck-limit", type=int, default=2)
    pr.add_argument("--model-states", type=int, default=4)
    pr.add_argument("--model-depth", type=int, default=2)
    pr.add_argument("--repeat-up", type=int, default=6)
    pr.add_argument("--round2-max-feed-down", type=int, default=68)
    pr.add_argument("--round2-target-unique", type=int, default=54)
    pr.add_argument("--round2-boundary-attempts", type=int, default=5)
    pr.add_argument("--round2-cross-down", type=int, default=8)
    pr.add_argument("--round2-follow-down", type=int, default=5)
    pr.add_argument("--no-cold-restore", action="store_true")
    pr.set_defaults(func=cmd_run)
    return p


def main(argv: Optional[List[str]] = None) -> int:
    args = build_parser().parse_args(argv)
    return int(args.func(args))


if __name__ == "__main__":
    raise SystemExit(main())
