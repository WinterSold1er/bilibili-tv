#!/usr/bin/env python3
"""一键运行官方契约抽取 + app/src 静态覆盖矩阵。

用法：
  python3 tools/alignment/run_alignment.py
  python3 tools/alignment/run_alignment.py --decoded /path/to/decoded --out docs/alignment
"""

from __future__ import annotations

import argparse
import json
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPO_DEFAULT = HERE.parents[1]


def main() -> int:
    ap = argparse.ArgumentParser(description="Run alignment extraction + static coverage matrix")
    ap.add_argument("--decoded", default="/home/csy/Downloads/tv-bili/ibili-spec/decoded")
    ap.add_argument("--repo", default=str(REPO_DEFAULT))
    ap.add_argument("--out", default="docs/alignment")
    ap.add_argument("--skip-extract", action="store_true")
    ap.add_argument("--skip-coverage", action="store_true")
    ap.add_argument("--quiet", action="store_true")
    args = ap.parse_args()

    repo = Path(args.repo).resolve()
    out_dir = Path(args.out)
    if not out_dir.is_absolute():
        out_dir = repo / out_dir

    py = sys.executable
    if not args.skip_extract:
        cmd = [py, str(HERE / "extract_contracts.py"), "--decoded", args.decoded, "--out", str(out_dir)]
        if args.quiet:
            cmd.append("--quiet")
        rc = subprocess.call(cmd)
        if rc != 0:
            return rc
    if not args.skip_coverage:
        cmd = [py, str(HERE / "build_coverage.py"), "--repo", str(repo), "--out", str(out_dir)]
        if args.quiet:
            cmd.append("--quiet")
        rc = subprocess.call(cmd)
        if rc != 0:
            return rc

    stats_path = out_dir / "stats.json"
    cov_path = out_dir / "coverage_stats.json"
    if stats_path.exists():
        s = json.loads(stats_path.read_text(encoding="utf-8"))
        print(f"contracts total: {s.get('total_contracts')} by_category={s.get('by_category')}")
    if cov_path.exists():
        cs = json.loads(cov_path.read_text(encoding="utf-8"))
        print(f"coverage totals: {cs.get('totals')}")
    print(f"out dir: {out_dir}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
