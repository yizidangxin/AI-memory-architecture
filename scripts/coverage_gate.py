#!/usr/bin/env python3
"""Coverage gates for the memory library, mirroring scripts/acceptance.ps1.

Usage: python3 scripts/coverage_gate.py [path/to/jacoco.csv]

Gates:
  core.* line coverage        >= 70%
  core.rules branch coverage  >= 80%

Same numbers as the Windows acceptance script, so CI and local runs cannot drift.

Deliberately stdlib-only: this runs on a bare GitHub Actions runner.
"""

from __future__ import annotations

import csv
import os
import sys

CORE_LINE_GATE = 0.70
RULES_BRANCH_GATE = 0.80


def summarize(rows: list[dict[str, str]]) -> tuple[float, float, int]:
    core = [r for r in rows if r["PACKAGE"].startswith("core")]
    line_missed = sum(int(r["LINE_MISSED"]) for r in core)
    line_covered = sum(int(r["LINE_COVERED"]) for r in core)
    line_total = line_missed + line_covered
    line_ratio = line_covered / line_total if line_total else 0.0

    rules = [r for r in rows if r["PACKAGE"] == "core.rules"]
    branch_missed = sum(int(r["BRANCH_MISSED"]) for r in rules)
    branch_covered = sum(int(r["BRANCH_COVERED"]) for r in rules)
    branch_total = branch_missed + branch_covered
    # No branches recorded means nothing to gate on, matching the PowerShell script.
    branch_ratio = branch_covered / branch_total if branch_total else 1.0

    return line_ratio, branch_ratio, line_total


def main(argv: list[str]) -> int:
    path = argv[1] if len(argv) > 1 else "target/site/jacoco/jacoco.csv"
    if not os.path.isfile(path):
        print(f"coverage csv not found: {path}", file=sys.stderr)
        return 2

    with open(path, newline="", encoding="utf-8") as handle:
        rows = list(csv.DictReader(handle))

    if not rows:
        print(f"coverage csv is empty: {path}", file=sys.stderr)
        return 2

    line_ratio, branch_ratio, line_total = summarize(rows)
    line_ok = line_ratio >= CORE_LINE_GATE
    branch_ok = branch_ratio >= RULES_BRANCH_GATE

    print(f"core line coverage   {line_ratio:7.2%}  gate {CORE_LINE_GATE:.0%}  "
          f"{'PASS' if line_ok else 'FAIL'}  ({line_total} lines)")
    print(f"core.rules branches  {branch_ratio:7.2%}  gate {RULES_BRANCH_GATE:.0%}  "
          f"{'PASS' if branch_ok else 'FAIL'}")

    summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary_path:
        with open(summary_path, "a", encoding="utf-8") as handle:
            handle.write("| metric | value | gate | result |\n")
            handle.write("|---|---:|---:|---|\n")
            handle.write(f"| core line coverage | {line_ratio:.2%} | {CORE_LINE_GATE:.0%} | "
                         f"{'pass' if line_ok else 'fail'} |\n")
            handle.write(f"| core.rules branch coverage | {branch_ratio:.2%} | "
                         f"{RULES_BRANCH_GATE:.0%} | {'pass' if branch_ok else 'fail'} |\n")

    return 0 if (line_ok and branch_ok) else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))
