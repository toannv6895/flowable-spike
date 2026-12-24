#!/usr/bin/env python3
"""QA F / E5 G5.3 + rollback drill: checksum chuẩn hoá (canonical).

Quy tắc chuẩn hoá QA F đề xuất (integrator/lát E chốt cùng đặc tả migration):
  - khoá object sắp xếp, chuỗi NFC, null khác thiếu trường (giữ nguyên),
  - số JSON và chuỗi thập phân cùng chuẩn về dạng decimal không số 0 thừa
    (1.00 -> "1", 1e2 -> "100") NHƯNG mọi biến đổi phải có dòng báo cáo
    migration; checksum khớp không che ép kiểu im lặng,
  - mảng giữ thứ tự, bool/null giữ nguyên.
Checksum bản ghi = SHA-256 JSON chuẩn; checksum tập = SHA-256 của danh
sách "id:checksum" đã sắp xếp. Dùng đối chiếu gốc<->đích và trước/sau rollback.

Chạy: python3 checksum.py records.json   (list {id, data} hoặc {id: data})
"""
import hashlib
import json
import pathlib
import sys
import unicodedata
from decimal import Decimal


def canonical(node):
    if isinstance(node, dict):
        if set(node) == {"$dec"}:
            return {"$dec": canon_decimal(node["$dec"])}
        return {unicodedata.normalize("NFC", k): canonical(node[k])
                for k in sorted(node)}
    if isinstance(node, list):
        return [canonical(v) for v in node]
    if isinstance(node, bool) or node is None:
        return node
    if isinstance(node, (int, float)):
        return {"$dec": canon_decimal(repr(node))}
    if isinstance(node, str):
        return unicodedata.normalize("NFC", node)
    return node


def canon_decimal(value):
    d = Decimal(str(value)).normalize()
    s = format(d, "f")
    return "0" if s == "-0" else s


def record_checksum(data):
    blob = json.dumps(canonical(data), ensure_ascii=False,
                      separators=(",", ":"), sort_keys=True)
    return hashlib.sha256(blob.encode()).hexdigest()


def main():
    data = json.loads(pathlib.Path(sys.argv[1]).read_text())
    records = data if isinstance(data, list) else \
        [{"id": k, "data": v} for k, v in data.items()]
    lines = sorted(f"{r['id']}:{record_checksum(r.get('data', r))}"
                   for r in records)
    print(json.dumps({
        "records": len(records),
        "set_checksum": hashlib.sha256("\n".join(lines).encode()).hexdigest(),
        "per_record": dict(line.split(":", 1) for line in lines),
    }, ensure_ascii=False, indent=1))
    return 0


if __name__ == "__main__":
    sys.exit(main())
