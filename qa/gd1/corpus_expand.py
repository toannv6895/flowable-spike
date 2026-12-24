#!/usr/bin/env python3
"""QA F / E2: sinh ca mở rộng corpus (>=106 ca để 394 -> >=500).

Oracle độc lập: Python Decimal (precision 60) cho số/tổng hợp, unicodedata
NFC + so sánh code point cho chuỗi tiếng Việt, zoneinfo cho múi giờ.
Không chép expected từ engine TS/Java nào.

CẢNH BÁO HỢP ĐỒNG: cú pháp $record/$input/$currentUser/$now, enum,
reference một cấp và hourIn/dateOf lấy từ gd1-design §6 + expression-spec
khung S0, CHƯA đóng băng. Ca ở đây là đề xuất QA F; lát A/B xác nhận cú
pháp, integrator mới đưa vào contracts/expression/corpus.json kèm đặc tả.
Ca nào cú pháp bị bác thì sửa biểu thức, giữ oracle.

Chạy: python3 corpus_expand.py  -> corpus_expansion.json (hạt giống cố định)
"""
import json
import pathlib
import unicodedata
from decimal import Decimal, ROUND_HALF_UP, getcontext
from zoneinfo import ZoneInfo
from datetime import datetime

getcontext().prec = 60
OUT = pathlib.Path(__file__).with_name("corpus_expansion.json")
cases = []


def add(cat, expr, scope, expected, note=""):
    cases.append({"id": f"qa-{cat}-{sum(1 for c in cases if c['cat'] == cat) + 1:03d}",
                  "cat": cat, "custom": expr, "scope": scope,
                  "expected": expected, "note": note})


def dec(v):
    d = Decimal(v)
    s = format(d.normalize(), "f") if d == d.to_integral() or d.normalize() == d else str(d)
    return {"t": "dec", "v": s if s != "-0" else "0"}


def D(s):
    return {"$dec": s}


# --- enum: so sánh kiểu chặt, enum là chuỗi có miền giá trị (đặc tả chờ chốt)
for a, b in [("OPEN", "OPEN"), ("OPEN", "CLOSED"), ("open", "OPEN"),
             ("ĐÃ_DUYỆT", "ĐÃ_DUYỆT"), ("", "OPEN")]:
    add("enum", "status == 'OPEN'" if b == "OPEN" else f"status == '{b}'",
        {"status": a}, {"t": "bool", "v": a == b}, "enum bằng nhau sau NFC, phân biệt hoa thường")
for expr, scope, exp in [
    ("status != 'OPEN'", {"status": "CLOSED"}, True),
    ("status == 1", {"status": "OPEN"}, False),          # kiểu chặt
    ("status == null", {"status": None}, True),
    ("coalesce(status, 'OPEN')", {"status": None}, "OPEN"),
    ("upper(status)", {"status": "đã_duyệt"}, "ĐÃ_DUYỆT"),
    ("len(status)", {"status": "ĐÃ_DUYỆT"}, 8),
    ("contains(status, 'DUYỆT')", {"status": "ĐÃ_DUYỆT"}, True),
    ("status == 'OPEN' ? 'mở' : 'đóng'", {"status": "OPEN"}, "mở"),
    ("status == 'OPEN' ? 'mở' : 'đóng'", {"status": None}, "đóng"),
    ("status > 'CLOSED'", {"status": "OPEN"}, True),     # code point
    ("status < 'OPEN'", {"status": "CLOSED"}, True),
    ("contains(status, 'PEN')", {"status": "OPEN"}, True),
    ("startsWith(status, 'OP')", {"status": "OPEN"}, True),
    ("status + ''", {"status": "OPEN"}, "OPEN"),
    ("status + 1", {"status": "OPEN"}, None),            # lỗi kiểu -> error
]:
    if exp is None:
        add("enum", expr, scope, {"t": "error"}, "chuỗi+số là lỗi kiểu chặt")
    elif isinstance(exp, bool):
        add("enum", expr, scope, {"t": "bool", "v": exp})
    elif isinstance(exp, int):
        add("enum", expr, scope, dec(exp))
    else:
        add("enum", expr, scope, {"t": "str", "v": exp})

# --- reference một cấp có dữ liệu / thiếu đích / đích null
cust = {"name": "Công ty Ánh Dương", "creditLimit": D("500000000"), "active": True}
for expr, scope, exp, note in [
    ("customer.name", {"customer": cust}, {"t": "str", "v": cust["name"]}, ""),
    ("customer.creditLimit > 100000000", {"customer": cust}, {"t": "bool", "v": True}, "oracle lọc reference P4.2"),
    ("customer.creditLimit + 1", {"customer": cust}, dec("500000001"), ""),
    ("customer.active && amount > 0", {"customer": cust, "amount": D("1")}, {"t": "bool", "v": True}, ""),
    ("customer.name", {"customer": None}, {"t": "null"}, "đích null -> null lan truyền, không lỗi"),
    ("customer.creditLimit > 0", {"customer": None}, {"t": "null"}, "so sánh thứ tự với null -> null"),
    ("coalesce(customer.name, 'chưa có')", {"customer": None}, {"t": "str", "v": "chưa có"}, ""),
    ("customer.missing", {"customer": cust}, {"t": "error"}, "trường đích lạ = lỗi type-check"),
    ("customer.address.city", {"customer": cust}, {"t": "error"}, "sâu hơn một cấp bị từ chối"),
    ("customer.name == 'Công ty Ánh Dương'", {"customer": cust}, {"t": "bool", "v": True}, ""),
    ("len(customer.name)", {"customer": cust}, dec(len(unicodedata.normalize("NFC", cust["name"]))), "len code point sau NFC"),
    ("upper(customer.name)", {"customer": {"name": "ánh dương"}}, {"t": "str", "v": "ÁNH DƯƠNG"}, ""),
]:
    add("reference", expr, scope, exp, note)
for i in range(13):
    limit = Decimal(1000000) * (i + 1)
    add("reference", "customer.creditLimit >= amount",
        {"customer": {"creditLimit": D(str(limit))}, "amount": D(str(limit))},
        {"t": "bool", "v": True}, "biên bằng nhau reference")

# --- ngữ cảnh $record/$input/$currentUser/$now (đồng hồ tiêm)
for expr, scope, exp in [
    ("$record.amount + $input.fee", {"$record": {"amount": D("100.10")}, "$input": {"fee": D("0.20")}}, dec("100.3")),
    ("$record.amount", {"$record": {"amount": None}}, {"t": "null"}),
    ("$input.qty * $record.price", {"$input": {"qty": D("3")}, "$record": {"price": D("0.1")}}, dec("0.3")),
    ("$currentUser == 'alice'", {"$currentUser": "alice"}, {"t": "bool", "v": True}),
    ("$currentUser == 'alice'", {"$currentUser": "bob"}, {"t": "bool", "v": False}),
    ("$record.status == $input.status", {"$record": {"status": "OPEN"}, "$input": {"status": "OPEN"}}, {"t": "bool", "v": True}),
    ("coalesce($input.note, $record.note, '')", {"$input": {"note": None}, "$record": {"note": "ghi chú"}}, {"t": "str", "v": "ghi chú"}),
    ("$record.missing", {"$record": {}}, {"t": "error"}),
    ("$temp.x", {"$temp": {"x": D("1")}}, {"t": "error"}),  # ngoài ngữ cảnh form
]:
    add("context", expr, scope, exp, "cú pháp ngữ cảnh chờ đóng băng đặc tả")
for i in range(16):
    add("context", "$record.amount + $input.amount",
        {"$record": {"amount": D(f"{i}.10")}, "$input": {"amount": D("0.20")}},
        dec(Decimal(f"{i}.10") + Decimal("0.20")), "decimal chính xác qua ngữ cảnh")

# --- múi giờ: $now tiêm, hourIn/dateOf theo IANA (spec khung)
instants = ["2026-12-23T17:30:00Z", "2026-01-01T00:30:00Z", "2026-06-15T12:00:00Z"]
zones = ["Asia/Ho_Chi_Minh", "UTC", "America/New_York", "Asia/Tokyo", "Europe/London"]
for iso in instants:
    dt = datetime.fromisoformat(iso.replace("Z", "+00:00"))
    for zone in zones:
        local = dt.astimezone(ZoneInfo(zone))
        add("timezone", f"hourIn($now, '{zone}')", {"$now": {"$ts": iso}}, dec(local.hour),
            "giờ địa phương của $now tiêm")
        add("timezone", f"dateOf($now, '{zone}')", {"$now": {"$ts": iso}},
            {"t": "date", "v": local.date().isoformat()}, "ngày địa phương biên múi giờ")

# --- aggregate tập lớn / số âm / rỗng / toàn null
big = [D(str(Decimal("-1000000.01") * (i + 1))) for i in range(50)]
lines = [{"amount": v} for v in big]
total = sum(Decimal(v["$dec"]) for v in big)
avg = (total / len(big)).quantize(Decimal("0.0000000001"), rounding=ROUND_HALF_UP)
add("aggregate-large", "sum(lines.amount)", {"lines": lines}, dec(total), "50 dòng âm lớn")
add("aggregate-large", "avg(lines.amount)", {"lines": lines}, dec(avg.normalize()), "avg scale 10 HALF_UP")
add("aggregate-large", "count(lines.amount)", {"lines": lines}, dec(50))
add("aggregate-large", "min(lines.amount)", {"lines": lines}, dec(min(Decimal(v['$dec']) for v in big)))
add("aggregate-large", "max(lines.amount)", {"lines": lines}, dec(max(Decimal(v['$dec']) for v in big)))
add("aggregate-large", "sum(lines.amount)", {"lines": []}, dec(0), "sum rỗng = 0")
add("aggregate-large", "avg(lines.amount)", {"lines": []}, {"t": "null"}, "avg rỗng = null")
add("aggregate-large", "sum(lines.amount)", {"lines": [{"amount": None}] * 3}, dec(0), "sum toàn null = 0")
add("aggregate-large", "count(lines.amount)", {"lines": [{"amount": None}, {"amount": D("1")}]}, dec(1), "count bỏ null")
for n in (100, 1000, 10000):
    rows = [{"amount": D("0.01")} for _ in range(n)]
    add("aggregate-large", "sum(lines.amount)", {"lines": rows}, dec(Decimal("0.01") * n),
        f"{n} dòng, trần tổng hợp 10.000")
add("aggregate-large", "sum(lines.amount, qty > 0)",
    {"lines": [{"amount": D("10"), "qty": D("1")}, {"amount": D("99"), "qty": D("0")},
               {"amount": D("5"), "qty": D("-1")}]}, dec(10), "lọc tổng hợp")
add("aggregate-large", "sum(lines, qty * price, active == true)",
    {"lines": [{"qty": D("2"), "price": D("0.1"), "active": True},
               {"qty": D("9"), "price": D("9"), "active": False}]}, dec("0.2"), "chiếu+lọc")
add("aggregate-large", "sum(lines.amount)",
    {"lines": [{"amount": D("9007199254740993")}, {"amount": D("1")}]},
    dec("9007199254740994"), ">2^53 không mất chính xác")

# --- collation tiếng Việt: đặc tả = code point sau NFC (chờ chốt thứ tự duy nhất)
words = ["an", "ăn", "ân", "ba", "đa", "e", "ê", "o", "ô", "ơ", "u", "ư", "y", "Ánh", "ánh"]
for a, b in zip(words, words[1:]):
    na, nb = unicodedata.normalize("NFC", a), unicodedata.normalize("NFC", b)
    add("collation-vi", f"'{a}' < '{b}'", {}, {"t": "bool", "v": na < nb},
        "so sánh code point; nếu chốt collation VN thì expected đổi có lý do")
nfd = unicodedata.normalize("NFD", "tiếng Việt")
add("collation-vi", "name == 'tiếng Việt'", {"name": nfd}, {"t": "bool", "v": True}, "bằng nhau sau NFC")
add("collation-vi", "len(name)", {"name": nfd}, dec(len(unicodedata.normalize("NFC", nfd))), "len sau NFC")
add("collation-vi", "upper('đường')", {}, {"t": "str", "v": "ĐƯỜNG"})
add("collation-vi", "lower('ĐƯỜNG')", {}, {"t": "str", "v": "đường"})
add("collation-vi", "contains('Hồ sơ', 'sơ')", {}, {"t": "bool", "v": True})
add("collation-vi", "contains('Hồ sơ', 'so')", {}, {"t": "bool", "v": False},
    "contains phân biệt dấu; tìm không dấu là việc trigram/chuẩn hoá riêng")

OUT.write_text(json.dumps(
    {"semantics": "QA F expansion, oracle Python Decimal/NFC/zoneinfo; "
                  "cú pháp ngữ cảnh/enum/reference chờ đóng băng đặc tả E2",
     "cases": cases}, ensure_ascii=False, indent=1) + "\n")
import collections
print(len(cases), dict(sorted(collections.Counter(c["cat"] for c in cases).items())))
