#!/usr/bin/env python3
"""QA F / E3 P3.1 (phần tĩnh): kiểm kê consumer ba API cũ + dataObjectTask.

Quét code (modules/, frontend/src/, app/src/test) tìm đường dẫn API cũ,
service nội bộ và DataObjectTask; phân loại nội bộ/test/template.
Phần telemetry lượng gọi theo endpoint/consumer phải chèn từ GĐ1 —
không có danh sách + số gọi thì không tuyên bố tắt API cũ được (G3.2).

Chạy: python3 consumer_inventory.py
"""
import collections
import json
import pathlib
import re

ROOT = pathlib.Path(__file__).resolve().parents[2]
PATTERNS = {
    "api_data_objects": r"/api/data-objects|data-objects/",
    "api_data_dictionary": r"/api/data-dictionary|data-dictionary/",
    "api_master_data": r"/api/master-data|master-data/",
    "dataObjectTask": r"dataObjectTask|DataObjectTask",
    "service_dataobject": r"DataObject(Instance|Definition)Service",
    "service_masterdata": r"MasterDataService",
    "service_dictionary": r"DataDictionaryService",
}
SKIP_DIRS = {"target", "node_modules"}


def classify(path):
    parts = set(path.parts)
    if "test" in parts or path.name.endswith(("Test.java", ".test.ts", ".test.tsx")):
        return "test"
    if "frontend" in parts:
        return "frontend"
    return "backend-internal"


def main():
    hits = collections.defaultdict(list)
    for base in ("modules", "frontend/src", "app/src"):
        for path in (ROOT / base).rglob("*"):
            if path.suffix not in (".java", ".ts", ".tsx") or \
                    SKIP_DIRS & set(path.parts):
                continue
            text = path.read_text(errors="ignore")
            for name, pattern in PATTERNS.items():
                if re.search(pattern, text):
                    hits[name].append(str(path.relative_to(ROOT)))
    report = {}
    for name, files in sorted(hits.items()):
        by_class = collections.Counter(classify(pathlib.Path(f)) for f in files)
        report[name] = {"files": len(files), "by_class": dict(by_class),
                        "sample": sorted(files)[:12]}
    print(json.dumps(report, ensure_ascii=False, indent=1))
    print("LƯU Ý: đây là kiểm kê tĩnh; consumer ngoài (template khách, script, "
          "tích hợp) + lượng gọi thật cần telemetry từ GĐ1 (G3.2).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
