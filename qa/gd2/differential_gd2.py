#!/usr/bin/env python3
"""Differential GĐ2: 3 miền GĐ0 + miền lạ, oracle độc lập (Python).

Phạm vi đóng ở GĐ2: create / update / transition / assert(guard).
appendMovement + số dư vật chất hoá là carry-over GĐ3 tường minh —
guard ở đây chỉ assert trên trường của chính bản ghi, KHÔNG chứng minh
trừ tồn/trừ phép/thu nợ nguyên tử nhiều bản ghi.

Oracle tự mô hình hoá: trạng thái, rowVersion, dữ liệu; dự đoán HTTP
status + errorCode cho từng thao tác (hợp lệ, cạnh sai, guard chặn,
phiên bản cũ, sửa status qua CRUD, tenant khác). Lệch oracle = FAIL.

Chạy: QA_BASE_URL=http://127.0.0.1:18084 python3 differential_gd2.py
"""
import random
import sys
from decimal import Decimal

from common import RUN, blocked, call, check, create, field, publish, \
    summary, transition

SEED = 20261224

# Mỗi miền: trường decimal, cạnh (from -> to, guard biểu thức, guard oracle)
DOMAINS = [
    {
        "key": "stockIssue", "label": "xuất kho (phiếu)",
        "initial": "DRAFT",
        "fields": [field("code", required=True), field("qty", "decimal"),
                   field("onHand", "decimal")],
        "transitions": [
            {"name": "approve", "fromStatuses": ["DRAFT"],
             "toStatus": "APPROVED",
             "guardExpression": "qty > 0 && qty <= onHand",
             "labels": {"vi": "Duyệt"}},
            {"name": "cancel", "fromStatuses": ["DRAFT", "APPROVED"],
             "toStatus": "CANCELLED", "guardExpression": None,
             "labels": {"vi": "Huỷ"}},
        ],
        "guard": {"approve": lambda d: Decimal(d["qty"]) > 0
                  and Decimal(d["qty"]) <= Decimal(d["onHand"])},
        "sample": lambda rng: {"code": f"PX-{rng.randint(1,99999)}",
                               "qty": str(rng.choice([0, 1, 5, 7, 10, 15])),
                               "onHand": "10"},
        "mutate": lambda rng, d: {**d, "qty": str(
            rng.choice([0, 1, 5, 7, 10, 15]))},
    },
    {
        "key": "leaveRequest", "label": "ngày phép",
        "initial": "PENDING",
        "fields": [field("code", required=True), field("days", "decimal"),
                   field("balanceDays", "decimal")],
        "transitions": [
            {"name": "approve", "fromStatuses": ["PENDING"],
             "toStatus": "APPROVED",
             "guardExpression": "days > 0 && days <= balanceDays",
             "labels": {"vi": "Duyệt"}},
            {"name": "reject", "fromStatuses": ["PENDING"],
             "toStatus": "REJECTED", "guardExpression": None,
             "labels": {"vi": "Từ chối"}},
            {"name": "cancel", "fromStatuses": ["APPROVED"],
             "toStatus": "CANCELLED", "guardExpression": None,
             "labels": {"vi": "Huỷ (hoàn phép ở GĐ3)"}},
        ],
        "guard": {"approve": lambda d: Decimal(d["days"]) > 0
                  and Decimal(d["days"]) <= Decimal(d["balanceDays"])},
        "sample": lambda rng: {"code": f"NP-{rng.randint(1,99999)}",
                               "days": str(rng.choice([0, 1, 3, 5, 8])),
                               "balanceDays": "5"},
        "mutate": lambda rng, d: {**d, "days": str(
            rng.choice([0, 1, 3, 5, 8]))},
    },
    {
        "key": "receivable", "label": "công nợ",
        "initial": "OPEN",
        "fields": [field("code", required=True),
                   field("totalAmount", "decimal"),
                   field("paidAmount", "decimal")],
        "transitions": [
            {"name": "settle", "fromStatuses": ["OPEN", "PARTIAL"],
             "toStatus": "SETTLED",
             "guardExpression": "paidAmount >= totalAmount",
             "labels": {"vi": "Tất toán"}},
            {"name": "markPartial", "fromStatuses": ["OPEN"],
             "toStatus": "PARTIAL",
             "guardExpression":
                 "paidAmount > 0 && paidAmount < totalAmount",
             "labels": {"vi": "Thu một phần"}},
            {"name": "writeOff", "fromStatuses": ["OPEN", "PARTIAL"],
             "toStatus": "WRITTEN_OFF", "guardExpression": None,
             "labels": {"vi": "Xoá nợ"}},
        ],
        "guard": {
            "settle": lambda d: Decimal(d["paidAmount"])
            >= Decimal(d["totalAmount"]),
            "markPartial": lambda d: Decimal(0) < Decimal(d["paidAmount"])
            < Decimal(d["totalAmount"]),
        },
        "sample": lambda rng: {"code": f"CN-{rng.randint(1,99999)}",
                               "totalAmount": "1000",
                               "paidAmount": str(rng.choice(
                                   [0, 200, 500, 1000, 1200]))},
        "mutate": lambda rng, d: {**d, "paidAmount": str(
            rng.choice([0, 200, 500, 1000, 1200]))},
    },
    {
        "key": "bookLoan", "label": "miền lạ: mượn sách",
        "initial": "BORROWED",
        "fields": [field("code", required=True),
                   field("renewCount", "decimal")],
        "transitions": [
            {"name": "renew", "fromStatuses": ["BORROWED"],
             "toStatus": "RENEWED",
             "guardExpression": "renewCount < 2",
             "labels": {"vi": "Gia hạn"}},
            {"name": "returnBook",
             "fromStatuses": ["BORROWED", "RENEWED"],
             "toStatus": "RETURNED", "guardExpression": None,
             "labels": {"vi": "Trả sách"}},
        ],
        "guard": {"renew": lambda d: Decimal(d["renewCount"]) < 2},
        "sample": lambda rng: {"code": f"MS-{rng.randint(1,99999)}",
                               "renewCount": str(rng.choice([0, 1, 2, 3]))},
        "mutate": lambda rng, d: {**d, "renewCount": str(
            rng.choice([0, 1, 2, 3]))},
    },
]


class Oracle:
    """Mô hình độc lập của một bản ghi; không đọc code server."""

    def __init__(self, domain, data):
        self.domain = domain
        self.status = domain["initial"]
        self.version = 1
        self.data = dict(data)

    def predict_transition(self, name, row_version):
        t = next((x for x in self.domain["transitions"]
                  if x["name"] == name), None)
        if row_version != self.version:
            return 409, "RECORD_VERSION_CONFLICT"
        if t is None or self.status not in t["fromStatuses"]:
            return 422, "RECORD_INVALID_TRANSITION"
        guard = self.domain["guard"].get(name)
        if guard is not None and not guard(self.data):
            return 422, "RECORD_INVALID_TRANSITION"
        return 200, None

    def locked(self):
        # ADR-0003 F-03: đích của một cạnh và không là nguồn cạnh nào
        # = trạng thái cuối đã khoá vòng đời, sửa/xoá bị 409.
        ts = self.domain["transitions"]
        return (any(t["toStatus"] == self.status for t in ts)
                and not any(self.status in t["fromStatuses"]
                            for t in ts))

    def apply_transition(self, name):
        t = next(x for x in self.domain["transitions"]
                 if x["name"] == name)
        self.status = t["toStatus"]
        self.version += 1


def run_domain(domain, tenant, other_tenant, rng, ops=60):
    key, label = domain["key"], domain["label"]
    publish(tenant, key, domain["fields"], domain["transitions"],
            domain["initial"])
    records = []  # (id, Oracle)
    mismatches = 0
    for i in range(ops):
        action = rng.choice(
            ["create", "transition", "transition", "update",
             "stale", "status_crud", "cross_tenant"]
            if records else ["create"])
        if action == "create":
            data = domain["sample"](rng)
            s, r = create(tenant, key, data)
            ok = s == 201 and r.get("status") == domain["initial"] \
                and r.get("rowVersion") == 1
            if not ok:
                mismatches += 1
                check(f"{label} create#{i}", False, f"{s} {r}")
            else:
                records.append((r["id"], Oracle(domain, data)))
        elif action == "transition":
            rid, oracle = rng.choice(records)
            name = rng.choice([t["name"] for t in domain["transitions"]]
                              + ["khongCoCanhNay"])
            exp_status, exp_code = oracle.predict_transition(
                name, oracle.version)
            s, r = transition(tenant, key, rid, name, oracle.version)
            ok = s == exp_status and (exp_code is None
                                      or r.get("errorCode") == exp_code)
            if ok and s == 200:
                oracle.apply_transition(name)
                ok = r.get("status") == oracle.status \
                    and r.get("rowVersion") == oracle.version
            if not ok:
                mismatches += 1
                check(f"{label} transition {name}#{i}", False,
                      f"oracle {exp_status}/{exp_code} "
                      f"status={oracle.status} v={oracle.version} "
                      f"data={oracle.data} != server {s} {r}")
        elif action == "update":
            rid, oracle = rng.choice(records)
            new_data = domain["mutate"](rng, oracle.data)
            s, r = call("PUT", f"/api/records/{key}/instances/{rid}",
                        tenant, {"rowVersion": oracle.version,
                                 "data": new_data})
            if oracle.locked():
                if not (s == 409 and r.get("errorCode")
                        == "RECORD_STATE_LOCKED"):
                    mismatches += 1
                    check(f"{label} update-locked#{i}", False,
                          f"status={oracle.status} server {s} {r}")
            elif s == 200 and r.get("rowVersion") == oracle.version + 1:
                oracle.data = new_data
                oracle.version += 1
            else:
                mismatches += 1
                check(f"{label} update#{i}", False,
                      f"v={oracle.version} server {s} {r}")
        elif action == "stale":
            rid, oracle = rng.choice(records)
            name = domain["transitions"][0]["name"]
            s, r = transition(tenant, key, rid, name,
                              oracle.version + 99)
            if not (s == 409
                    and r.get("errorCode") == "RECORD_VERSION_CONFLICT"):
                mismatches += 1
                check(f"{label} stale-version#{i}", False, f"{s} {r}")
        elif action == "status_crud":
            rid, oracle = rng.choice(records)
            s, r = call("PUT", f"/api/records/{key}/instances/{rid}",
                        tenant, {"rowVersion": oracle.version,
                                 "data": {**oracle.data,
                                          "status": "APPROVED"}})
            exp = ((409, "RECORD_STATE_LOCKED") if oracle.locked()
                   else (400, "RECORD_STATUS_READ_ONLY"))
            if not (s == exp[0] and r.get("errorCode") == exp[1]):
                mismatches += 1
                check(f"{label} status-qua-CRUD#{i}", False, f"{s} {r}")
        elif action == "cross_tenant":
            rid, oracle = rng.choice(records)
            name = domain["transitions"][0]["name"]
            s, r = transition(other_tenant, key, rid, name,
                              oracle.version)
            # Định nghĩa không tồn tại ở tenant kia cũng phải 404
            # thống nhất, không lộ bản ghi/định nghĩa tenant này.
            if s != 404:
                mismatches += 1
                check(f"{label} cross-tenant transition#{i}", False,
                      f"{s} {r}")
    # Đối soát cuối: đọc lại mọi bản ghi, so oracle.
    final_bad = 0
    for rid, oracle in records:
        s, r = call("GET", f"/api/records/{key}/instances/{rid}", tenant)
        if not (s == 200 and r.get("status") == oracle.status
                and r.get("rowVersion") == oracle.version):
            final_bad += 1
    check(f"differential {label}: {ops} thao tác, {len(records)} bản ghi, "
          f"lệch oracle {mismatches}, đối soát cuối lệch {final_bad}",
          mismatches == 0 and final_bad == 0)
    return mismatches + final_bad


def main():
    tenant = f"qa-gd2-diff-{RUN}"
    other = f"qa-gd2-diff-other-{RUN}"
    rng = random.Random(SEED)
    total_bad = 0
    for domain in DOMAINS:
        total_bad += run_domain(domain, tenant, other, rng)
    blocked("appendMovement/số dư nguyên tử 3 miền",
            "carry-over GĐ3 tường minh, GĐ2 chỉ đóng "
            "create/update/transition/assert")
    _, fails, _ = summary("differential GĐ2 (oracle độc lập)")
    sys.exit(1 if fails or total_bad else 0)


if __name__ == "__main__":
    main()
