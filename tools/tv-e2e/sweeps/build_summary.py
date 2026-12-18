#!/usr/bin/env python3
"""build_summary.py — 由 round 目录重建 summary.json / summary.tsv。

用法:
  build_summary.py ROUND_DIR [ROUND_NAME SERIAL APP_VERSION DEEP START_EPOCH END_EPOCH]

数据源（优先）:
  results.jsonl   — sweep 过程实时写入的每步 JSON（含断言明细）
回退:
  steps-meta.tsv  — 步骤元数据行
  asserts/*.tsv   — 断言明细
"""
import json
import os
import sys


def load_jsonl_steps(d):
    steps = []
    jsonl = os.path.join(d, "results.jsonl")
    if os.path.exists(jsonl):
        with open(jsonl, encoding="utf-8") as f:
            for line in f:
                line = line.strip()
                if not line:
                    continue
                try:
                    steps.append(json.loads(line))
                except json.JSONDecodeError:
                    continue
    return steps


def load_meta_steps(d):
    steps = []
    meta = os.path.join(d, "steps-meta.tsv")
    if not os.path.exists(meta):
        return steps
    with open(meta, encoding="utf-8") as f:
        for line in f:
            p = line.rstrip("\n").split("\t")
            if len(p) < 12:
                continue
            rec = {
                "step": p[0], "slug": p[1], "name": p[2], "page": p[3],
                "expect_activity": p[4], "verdict": p[5],
                "asserts_pass": int(p[6] or 0), "asserts_fail": int(p[7] or 0),
                "asserts_unverified": int(p[8] or 0), "duration_s": int(p[9] or 0),
                "screenshot": p[10], "notes": p[11], "assertions": [],
            }
            af = os.path.join(d, "asserts", f"{p[0]}-{p[1]}.asserts.tsv")
            if os.path.exists(af):
                with open(af, encoding="utf-8") as g:
                    for al in g:
                        ap = al.rstrip("\n").split("\t")
                        if len(ap) >= 2:
                            rec["assertions"].append(
                                {"id": ap[0], "verdict": ap[1],
                                 "detail": ap[2] if len(ap) > 2 else ""})
            steps.append(rec)
    return steps


def main():
    if len(sys.argv) < 2:
        print("用法: build_summary.py ROUND_DIR [round_name serial app_version deep start end]",
              file=sys.stderr)
        sys.exit(3)
    d = sys.argv[1]
    if not os.path.isdir(d):
        print(f"ERROR: 目录不存在: {d}", file=sys.stderr)
        sys.exit(2)
    round_name = sys.argv[2] if len(sys.argv) > 2 else os.path.basename(d)
    serial = sys.argv[3] if len(sys.argv) > 3 else ""
    app_version = sys.argv[4] if len(sys.argv) > 4 else ""
    deep = sys.argv[5] if len(sys.argv) > 5 else "unknown"
    start = sys.argv[6] if len(sys.argv) > 6 else ""
    end = sys.argv[7] if len(sys.argv) > 7 else ""

    steps = load_jsonl_steps(d) or load_meta_steps(d)
    totals = {"steps": len(steps)}
    for v in ("PASS", "FAIL", "UNVERIFIED"):
        totals[v] = sum(1 for s in steps if s.get("verdict") == v)

    summary = {
        "round": round_name, "device_serial": serial, "app_version": app_version,
        "deep": deep, "started_epoch": start, "finished_epoch": end,
        "totals": totals, "steps": steps,
    }
    out_json = os.path.join(d, "summary.json")
    with open(out_json, "w", encoding="utf-8") as f:
        json.dump(summary, f, ensure_ascii=False, indent=2)

    cols = ["step", "slug", "name", "page", "expect_activity", "verdict",
            "asserts_pass", "asserts_fail", "asserts_unverified", "duration_s",
            "screenshot", "notes"]
    out_tsv = os.path.join(d, "summary.tsv")
    with open(out_tsv, "w", encoding="utf-8") as f:
        f.write("\t".join(cols) + "\n")
        for s in steps:
            f.write("\t".join(
                str(s.get(c, "")).replace("\t", " ").replace("\n", " ")
                for c in cols) + "\n")
    print(f"OK: {out_json}（{len(steps)} 步，PASS={totals['PASS']} "
          f"FAIL={totals['FAIL']} UNVERIFIED={totals['UNVERIFIED']}）+ {out_tsv}")


if __name__ == "__main__":
    main()