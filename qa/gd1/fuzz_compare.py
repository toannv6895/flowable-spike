#!/usr/bin/env python3
"""QA F / E2 P2.2: đối chiếu kết quả hai phía (+ oracle) của fuzz/corpus.

Đầu vào JSONL mỗi dòng: {"id": ..., "t": "dec|str|bool|date|null|error",
"v": ..., "code": ..., "position": ...}. Decimal so theo giá trị Decimal
(không so chuỗi: 1.00 == 1 về giá trị; scale là ca riêng P2.3).
Lệch một ca = FAIL cổng; in tối đa 20 ca lệch đầu để tối thiểu hoá vào corpus.

Chạy: fuzz_compare.py fuzz.jsonl java.jsonl ts.jsonl
      (fuzz.jsonl chứa expected của oracle; hai file sau là kết quả engine)
"""
import json
import pathlib
import sys
from decimal import Decimal


def load(path):
    out = {}
    for line in pathlib.Path(path).read_text().splitlines():
        if line.strip():
            row = json.loads(line)
            out[row["id"]] = row
    return out


def norm(row):
    exp = row.get("expected", row)
    t, v = exp.get("t"), exp.get("v")
    if t == "dec":
        return ("dec", Decimal(str(v)).normalize())
    if t == "error":
        return ("error", exp.get("code"))
    return (t, v)


def main():
    if len(sys.argv) < 3:
        print(__doc__)
        return 2
    oracle = load(sys.argv[1])
    sides = {p: load(p) for p in sys.argv[2:]}
    mismatches = []
    for cid, exp_row in oracle.items():
        want = norm(exp_row)
        for name, rows in sides.items():
            got_row = rows.get(cid)
            if got_row is None:
                mismatches.append((cid, name, "thiếu kết quả", want))
            elif norm(got_row) != want and not (
                    want[0] == "error" and want[1] is None
                    and norm(got_row)[0] == "error"):
                mismatches.append((cid, name, norm(got_row), want))
    print(json.dumps({"cases": len(oracle),
                      "sides": list(sides), "mismatches": len(mismatches),
                      "first": [str(m) for m in mismatches[:20]],
                      "verdict": "PASS" if not mismatches else "FAIL"},
                     ensure_ascii=False, indent=1))
    return 0 if not mismatches else 1


if __name__ == "__main__":
    sys.exit(main())
