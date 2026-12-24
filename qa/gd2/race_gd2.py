#!/usr/bin/env python3
"""Race/idempotency/tenant-oracle GĐ2 trên PostgreSQL thật.

- F-01: transition ghi change log op='transitioned'; nếu constraint DB
  chưa có giá trị này (V32) thì transition rollback toàn bộ. Script
  phát hiện qua hành vi HTTP + đối soát trạng thái/phiên bản/history,
  không sửa DB. Race duyệt đôi chỉ có nghĩa sau khi F-01 được sửa
  (migration của đội B/integrator); trước đó ghi BLOCKED kèm bằng chứng.
- Race duyệt đôi >= 20 vòng: 2 luồng cùng rowVersion, đúng 1 thắng,
  thua 409 RECORD_VERSION_CONFLICT (khoá hàng FOR UPDATE tuần tự hoá;
  thiết kế ghi INVALID_TRANSITION — lệch này được báo riêng), history
  TRANSITIONED đúng 1, rowVersion +1.
- Idempotency: 100 create trùng clientId cùng payload đồng thời ->
  đúng 1 bản ghi/1 CREATED; kỳ vọng 1x201 + 99 replay 200. Trùng id
  khác payload -> 409. Replay transition 100 lần -> 1 thực thi.
  Idempotency-key của executor hành động (clientId + payload hash trên
  bảng execution) chưa có trên main: BLOCKED chờ đội B, kỳ vọng ghi ở
  README (100 trùng khoá = 1 thực thi + 99 replay; khác payload 409;
  guard chặn không tiêu khoá).
- Tenant oracle: mọi verb cross-tenant 404 thống nhất, gồm replay
  create bằng id của tenant khác.
- Deadlock A->B/B->A: executor nhiều bản ghi chưa có; probe hiện tại
  chỉ chứng minh transition đơn bản ghi không deadlock. lockAll id
  tăng dần + retry có trần là yêu cầu executor (BLOCKED).

Chạy: QA_BASE_URL=http://127.0.0.1:18084 QA_POOL_MAX=50 \
      python3 race_gd2.py
Pool phải khớp DB_POOL_MAX của app và được ghi vào kết quả.
"""
import concurrent.futures
import os
import sys
import threading
import uuid

from common import RUN, blocked, call, check, create, field, publish, \
    summary, transition

TENANT = f"qa-gd2-race-{RUN}"
OTHER = f"qa-gd2-race-other-{RUN}"
POOL = os.environ.get("QA_POOL_MAX", "không khai")
ROUNDS = int(os.environ.get("QA_RACE_ROUNDS", "25"))


def setup():
    publish(TENANT, "raceOrder",
            [field("code", required=True), field("total", "decimal")],
            [{"name": "approve", "fromStatuses": ["DRAFT"],
              "toStatus": "APPROVED", "guardExpression": "total > 0",
              "labels": {"vi": "Duyệt"}},
             {"name": "cancel", "fromStatuses": ["DRAFT", "APPROVED"],
              "toStatus": "CANCELLED", "guardExpression": None,
              "labels": {"vi": "Huỷ"}}],
            "DRAFT")
    # Tenant kia có cùng định nghĩa để oracle phân biệt 404-do-tenant
    # với 404-do-thiếu-định-nghĩa.
    publish(OTHER, "raceOrder",
            [field("code", required=True), field("total", "decimal")],
            [{"name": "approve", "fromStatuses": ["DRAFT"],
              "toStatus": "APPROVED", "guardExpression": "total > 0",
              "labels": {"vi": "Duyệt"}}],
            "DRAFT")


def history(tenant, rid):
    s, r = call("GET", f"/api/records/raceOrder/instances/{rid}/history",
                tenant)
    return s, r if isinstance(r, list) else []


def f01_probe():
    """True nếu transition chạy được trên PG thật (F-01 đã sửa)."""
    s, r = create(TENANT, "raceOrder", {"code": "F01", "total": "10"})
    assert s == 201, (s, r)
    rid = r["id"]
    s, r = transition(TENANT, "raceOrder", rid, "approve", 1)
    if s == 200 and r.get("status") == "APPROVED":
        check("F-01 transition trên PG thật", True)
        return True
    # Kỳ vọng rollback sạch: trạng thái/phiên bản/history không đổi.
    s2, after = call("GET", f"/api/records/raceOrder/instances/{rid}",
                     TENANT)
    hs, hist = history(TENANT, rid)
    rollback_clean = (s2 == 200 and after.get("status") == "DRAFT"
                      and after.get("rowVersion") == 1
                      and [e.get("op") for e in hist] == ["CREATED"])
    check("F-01 transition rollback sạch (không hiệu ứng rác)",
          rollback_clean,
          f"transition {s} {r}; after {after.get('status')} "
          f"v{after.get('rowVersion')}; history "
          f"{[e.get('op') for e in hist]}")
    check("F-01 transition trên PG thật phải thành công", False,
          f"{s} {r} — nghi constraint record_change_log.op thiếu "
          f"'transitioned' (V32), xem log app SQLState 23514")
    return False


def race_double_approve():
    bad = 0
    loser_codes = {}
    for rnd in range(ROUNDS):
        s, r = create(TENANT, "raceOrder",
                      {"code": f"RACE-{rnd}", "total": "10"})
        assert s == 201, (s, r)
        rid = r["id"]
        barrier = threading.Barrier(2)

        def approve(user):
            barrier.wait(timeout=30)
            return transition(TENANT, "raceOrder", rid, "approve", 1)

        with concurrent.futures.ThreadPoolExecutor(2) as ex:
            results = list(ex.map(approve, ["qa-a", "qa-b"]))
        wins = [x for x in results if x[0] == 200]
        losses = [x for x in results if x[0] != 200]
        for ls, lr in losses:
            loser_codes[(ls, lr.get("errorCode"))] = \
                loser_codes.get((ls, lr.get("errorCode")), 0) + 1
        s2, after = call("GET",
                         f"/api/records/raceOrder/instances/{rid}",
                         TENANT)
        _, hist = history(TENANT, rid)
        trans = [e for e in hist if e.get("op") == "TRANSITIONED"]
        ok = (len(wins) == 1 and len(losses) == 1
              and after.get("status") == "APPROVED"
              and after.get("rowVersion") == 2 and len(trans) == 1)
        if not ok:
            bad += 1
            check(f"race duyệt đôi vòng {rnd}", False,
                  f"results={results} after={after.get('status')} "
                  f"v{after.get('rowVersion')} trans={len(trans)}")
    check(f"race duyệt đôi {ROUNDS} vòng (pool max={POOL}): "
          f"đúng 1 thắng/vòng, TRANSITIONED=1, version+1; "
          f"mã thua={loser_codes}", bad == 0)


def transition_replay_100():
    s, r = create(TENANT, "raceOrder", {"code": "REPLAY-T", "total": "10"})
    assert s == 201, (s, r)
    rid = r["id"]
    barrier = threading.Barrier(100)

    def approve(_):
        barrier.wait(timeout=60)
        return transition(TENANT, "raceOrder", rid, "approve", 1)

    with concurrent.futures.ThreadPoolExecutor(100) as ex:
        results = list(ex.map(approve, range(100)))
    wins = sum(1 for x in results if x[0] == 200)
    codes = {}
    for ls, lr in results:
        if ls != 200:
            codes[(ls, lr.get("errorCode"))] = \
                codes.get((ls, lr.get("errorCode")), 0) + 1
    _, hist = history(TENANT, rid)
    trans = [e for e in hist if e.get("op") == "TRANSITIONED"]
    check(f"replay transition 100 đồng thời (pool max={POOL}): "
          f"thắng {wins}, thua {codes}, TRANSITIONED {len(trans)}",
          wins == 1 and len(trans) == 1)


def create_idempotency_100():
    client_id = str(uuid.uuid4())
    payload = {"code": "IDEM-100", "total": "42"}
    barrier = threading.Barrier(100)

    def do_create(_):
        barrier.wait(timeout=60)
        return create(TENANT, "raceOrder", payload, client_id=client_id)

    with concurrent.futures.ThreadPoolExecutor(100) as ex:
        results = list(ex.map(do_create, range(100)))
    created = sum(1 for x in results if x[0] == 201)
    replayed = sum(1 for x in results if x[0] == 200)
    others = {}
    for ls, lr in results:
        if ls not in (200, 201):
            others[(ls, lr.get("errorCode"))] = \
                others.get((ls, lr.get("errorCode")), 0) + 1
    _, hist = history(TENANT, client_id)
    created_ops = [e for e in hist if e.get("op") == "CREATED"]
    check(f"idempotency create 100 trùng clientId (pool max={POOL}): "
          f"201x{created} replay200x{replayed} khác={others} "
          f"CREATED={len(created_ops)}",
          created == 1 and replayed == 99 and len(created_ops) == 1)
    # Tuần tự sau đó: cùng payload = replay 200, khác payload = 409.
    s, r = create(TENANT, "raceOrder", payload, client_id=client_id)
    check("replay create tuần tự cùng payload -> 200 nguyên kết quả",
          s == 200 and r.get("id") == client_id, f"{s} {r}")
    s, r = create(TENANT, "raceOrder",
                  {"code": "IDEM-100", "total": "43"},
                  client_id=client_id)
    check("trùng clientId khác payload -> 409",
          s == 409, f"{s} {r}")
    return client_id, payload


def guard_not_consume():
    s, r = create(TENANT, "raceOrder", {"code": "GUARD", "total": "0"})
    assert s == 201, (s, r)
    rid = r["id"]
    s, r = transition(TENANT, "raceOrder", rid, "approve", 1)
    check("guard chặn (total=0) -> 422 INVALID_TRANSITION",
          s == 422 and r.get("errorCode") == "RECORD_INVALID_TRANSITION",
          f"{s} {r}")
    s2, after = call("GET", f"/api/records/raceOrder/instances/{rid}",
                     TENANT)
    check("guard chặn không tiêu phiên bản/khoá (vẫn v1 DRAFT)",
          after.get("rowVersion") == 1 and after.get("status") == "DRAFT",
          f"{after.get('status')} v{after.get('rowVersion')}")
    s, r = call("PUT", f"/api/records/raceOrder/instances/{rid}", TENANT,
                {"rowVersion": 1,
                 "data": {"code": "GUARD", "total": "5"}})
    assert s == 200, (s, r)
    s, r = transition(TENANT, "raceOrder", rid, "approve", 2)
    check("sau sửa dữ liệu, duyệt lại thành công (khoá chưa bị tiêu)",
          s == 200 and r.get("status") == "APPROVED", f"{s} {r}")


def tenant_oracle(client_id, payload):
    s, r = create(TENANT, "raceOrder", {"code": "TENANT", "total": "10"})
    assert s == 201, (s, r)
    rid = r["id"]
    cases = [
        ("GET instance", f"/api/records/raceOrder/instances/{rid}", None),
        ("PUT instance", f"/api/records/raceOrder/instances/{rid}",
         {"rowVersion": 1, "data": {"code": "TENANT", "total": "11"}}),
        ("DELETE instance", f"/api/records/raceOrder/instances/{rid}",
         {"rowVersion": 1}),
        ("POST transition", f"/api/records/raceOrder/instances/{rid}"
         "/transitions/approve", {"rowVersion": 1}),
        ("POST restore", f"/api/records/raceOrder/instances/{rid}/restore", {}),
        ("GET history", f"/api/records/raceOrder/instances/{rid}/history", None),
    ]
    for label, path, body in cases:
        s, r = call(label.split()[0], path, OTHER, body)
        check(f"tenant oracle {label} -> 404",
              s == 404, f"{s} {r}")
    # Replay create bằng id của tenant khác: 404 thống nhất, không 409
    # lộ tồn tại, không tạo bản ghi ở tenant kia.
    s, r = create(OTHER, "raceOrder", payload, client_id=client_id)
    check("tenant oracle replay create id tenant khác -> 404 thống nhất",
          s == 404, f"{s} {r}")
    s, r = call("GET", f"/api/records/raceOrder/instances/{client_id}",
                OTHER)
    check("tenant kia không có bản ghi sau replay chéo", s == 404,
          f"{s} {r}")
    # Bản ghi gốc không bị đụng.
    s, r = call("GET", f"/api/records/raceOrder/instances/{rid}", TENANT)
    check("bản ghi gốc nguyên vẹn sau oracle chéo tenant",
          s == 200 and r.get("status") == "DRAFT"
          and r.get("rowVersion") == 1, f"{s} {r}")


def deadlock_probe():
    ids = []
    for code in ("DL-A", "DL-B"):
        s, r = create(TENANT, "raceOrder", {"code": code, "total": "10"})
        assert s == 201, (s, r)
        ids.append(r["id"])
    barrier = threading.Barrier(2)

    def approve_both(order):
        barrier.wait(timeout=30)
        return [transition(TENANT, "raceOrder", ids[i], "approve", 1)[0]
                for i in order]

    with concurrent.futures.ThreadPoolExecutor(2) as ex:
        futs = [ex.submit(approve_both, [0, 1]),
                ex.submit(approve_both, [1, 0])]
        results = [f.result(timeout=120) for f in futs]
    flat = [x for row in results for x in row]
    # Mỗi bản ghi đúng một lần duyệt thắng; không treo/deadlock 500.
    check(f"probe A->B/B->A transition đơn: kết quả {results} "
          f"(2 thắng, 2 thua phiên bản, 0 lỗi 5xx)",
          flat.count(200) == 2
          and all(x in (200, 409) for x in flat))
    blocked("deadlock executor nhiều bản ghi (lockAll id tăng dần + "
            "retry trần)",
            "executor lát B chưa thi công lockAll nhiều đích "
            "(gd2-design §5); probe trên chỉ phủ transition đơn")


def main():
    print(f"pool max khai báo: {POOL}; race rounds: {ROUNDS}")
    setup()
    f01_ok = f01_probe()
    client_id, payload = create_idempotency_100()
    tenant_oracle(client_id, payload)
    if f01_ok:
        race_double_approve()
        transition_replay_100()
        guard_not_consume()
        deadlock_probe()
    else:
        blocked("race duyệt đôi / replay transition / guard / deadlock",
                "chờ sửa F-01 (constraint op) rồi chạy lại; "
                "kỳ vọng đã mã hoá trong script này")
    blocked("idempotency-key executor hành động (100 trùng khoá, "
            "conflict 409, guard không tiêu khoá)",
            "chưa có HTTP endpoint executor (cụm C); mức store đã "
            "đo ở DataActionExecutorPgTest trên PG thật")
    _, fails, _ = summary("race/idempotency/tenant GĐ2")
    sys.exit(1 if fails else 0)


if __name__ == "__main__":
    main()
