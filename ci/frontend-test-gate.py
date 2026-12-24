#!/usr/bin/env python3
"""Frontend test ratchet gate.

Vitest is red on main for known, reviewed reasons (see baseline file).
This gate fails the pipeline on any NEW failing test, and reports
baseline entries that now pass so the baseline only shrinks -- the
same ratchet idea as the architecture baseline. It never turns a new
failure green.

Usage: frontend-test-gate.py [--strict] <vitest-json-report> <baseline.txt>
Exit 0 = no new failures, 1 = new failures, 2 = report unreadable.
--strict (release tier): ANY failure fails, and a baseline entry that
now passes also fails -- the release gate carries no known-red debt
and no stale baseline.
"""
import json
import os
import sys


def main():
    args = [a for a in sys.argv[1:] if a != "--strict"]
    strict = "--strict" in sys.argv[1:]
    report_path, baseline_path = args[0], args[1]
    try:
        report = json.load(open(report_path, encoding="utf-8"))
    except Exception as exc:  # noqa: BLE001
        print(f"frontend-test-gate: BLOCKED cannot read report: {exc}")
        return 2
    baseline = set()
    if os.path.exists(baseline_path):
        for line in open(baseline_path, encoding="utf-8"):
            line = line.strip()
            if line and not line.startswith("#"):
                baseline.add(line)
    failed = set()
    total = passed = 0
    for suite in report.get("testResults", []):
        fname = os.path.basename(suite.get("name", ""))
        for assertion in suite.get("assertionResults", []):
            total += 1
            if assertion.get("status") == "passed":
                passed += 1
            elif assertion.get("status") == "failed":
                failed.add(f"{fname}::{assertion.get('title', '')}")
    new = sorted(failed - baseline)
    known = sorted(failed & baseline)
    fixed = sorted(baseline - failed)
    print(f"frontend tests: total={total} passed={passed} "
          f"failed={len(failed)} known_baseline={len(known)} new={len(new)}")
    for item in known:
        print(f"  known-red: {item}")
    for item in fixed:
        print(f"  baseline entry now passes, delete it: {item}")
    if strict and (failed or fixed):
        for item in sorted(failed):
            print(f"  STRICT FAILURE: {item}")
        for item in fixed:
            print(f"  STRICT stale baseline entry, delete it: {item}")
        print("frontend-test-gate: FAIL (strict release gate: "
              f"{len(failed)} failed, {len(fixed)} stale baseline)")
        return 1
    if new:
        for item in new:
            print(f"  NEW FAILURE: {item}")
        print("frontend-test-gate: FAIL (new failures beyond baseline)")
        return 1
    print("frontend-test-gate: PASS (no new failures; "
          f"{len(known)} known-red remain in baseline)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
