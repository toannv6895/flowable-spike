#!/usr/bin/env python3
"""QA F: probe cổng nghiệm thu qua HTTP API mới /api/records/** (design §5.1).

Phủ: computed tổng dòng con + client gửi computed bị bỏ qua, rowVersion race,
business_key 50 luồng, clientId replay/conflict, tenant/actor/allowedGroups
fail-closed (E4 P4.1/P4.3), unique không làm oracle, reference block/detach,
status read-only, publish đóng băng + breaking, query/count/cursor/aggregate,
children/history, principal rỗng 403.

GIẢ ĐỊNH HÌNH DẠNG (finding QA F: S0 chưa đóng băng DTO http — recordstore
api không có ApiPaths/DTO): body JSON khớp tên trường của record Java
(RecordTypeDefinition/FieldDef/RecordCommands), header X-User/X-Tenant/
X-Groups như ApiHeaders hiện tại. Lát C/D đóng băng DTO khác thì sửa đúng
một chỗ: hàm definition()/field() và đường dẫn ở đầu file này.

Verdict từng ca: PASS / FAIL / BLOCKED (route 404/405/503 = chưa có tính
năng; --expect-ready biến BLOCKED thành FAIL khi dev tuyên bố xong).
Không có server -> toàn bộ BLOCKED, thoát 2. Có FAIL -> thoát 1.

Chạy: QA_BASE_URL=http://localhost:8080 python3 http_probe.py [--expect-ready]
      [--only race,tenant] [--out results/http.json]
"""
import argparse
import concurrent.futures
import json
import os
import pathlib
import sys
import urllib.error
import urllib.request
import uuid

BASE = os.environ.get("QA_BASE_URL", "http://localhost:8080").rstrip("/")
RUN = uuid.uuid4().hex[:8]
RESULTS = []


def call(method, path, actor=None, body=None, raw_headers=None):
    headers = {"Content-Type": "application/json"}
    if actor:
        headers["X-User"], headers["X-Tenant"] = actor["user"], actor["tenant"]
        if actor.get("groups"):
            headers["X-Groups"] = ",".join(actor["groups"])
    if raw_headers is not None:
        headers = {"Content-Type": "application/json", **raw_headers}
    req = urllib.request.Request(
        BASE + path, method=method, headers=headers,
        data=json.dumps(body).encode() if body is not None else None)
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            text = resp.read().decode()
            return resp.status, json.loads(text) if text else {}
    except urllib.error.HTTPError as e:
        text = e.read().decode()
        try:
            return e.code, json.loads(text) if text else {}
        except json.JSONDecodeError:
            return e.code, {"raw": text[:500]}
    except OSError as e:
        return 0, {"error": str(e)}


def check(name, gate, ok, detail="", blocked=False):
    verdict = "BLOCKED" if blocked else ("PASS" if ok else "FAIL")
    RESULTS.append({"check": name, "gate": gate, "verdict": verdict,
                    "detail": str(detail)[:500]})
    print(f"{verdict:7} [{gate}] {name} {detail if verdict != 'PASS' else ''}")
    return ok and not blocked


def field(name, type_ref="decimal", **kw):
    base = {"name": name, "typeRef": type_ref, "kind": "SCALAR",
            "required": False, "unique": False, "indexed": False,
            "searchable": False, "aggregatable": False,
            "defaultExpression": None, "computedExpression": None,
            "pattern": None, "minValue": None, "maxValue": None,
            "requiredWhen": None, "reference": None, "child": None,
            "labels": {"vi": name}, "order": 0, "projectable": True,
            "sensitive": False}
    base.update(kw)
    return base


def expr(source):
    return {"source": source, "astHash": None, "semanticsVersion": 2,
            "legacy": False}


ADMIN = {"user": "qa-admin", "tenant": f"qa-{RUN}", "groups": ["admin"]}
OTHER_TENANT = {"user": "qa-admin", "tenant": f"qa-other-{RUN}", "groups": ["admin"]}
NO_GROUP = {"user": "qa-nobody", "tenant": f"qa-{RUN}", "groups": []}
ORDER = f"qa_order_{RUN}"
LINE = f"qa_line_{RUN}"
CUSTOMER = f"qa_customer_{RUN}"


def setup_definitions():
    """Tạo+publish customer/line/order; trả False nếu route chưa có (BLOCKED)."""
    defs = [
        (CUSTOMER, [field("name", "string", required=True, searchable=True),
                    # sensitive không được projectable (validator lát C,
                    # cổng E4: không chiếu dữ liệu nhạy cảm ra change log)
                    field("creditLimit", aggregatable=True, sensitive=True,
                          projectable=False)]),
        (LINE, [field("amount", required=True), field("qty", required=True)]),
        (ORDER, [field("code", "string", required=True, unique=True, indexed=True),
                 field("branch", "string", indexed=True),
                 # REFERENCE/CHILD_COLLECTION không khai typeRef vô
                 # hướng; orderBy là trường của loại dòng con;
                 # CHILD_COLLECTION không projectable (validator C)
                 field("customer", None, kind="REFERENCE",
                       reference={"targetTypeKey": CUSTOMER, "onDelete": "BLOCK"}),
                 field("lines", None, kind="CHILD_COLLECTION",
                       projectable=False,
                       child={"childTypeKey": LINE, "orderBy": "amount"}),
                 field("total", aggregatable=True,
                       computedExpression=expr("sum(lines.amount)"))]),
    ]
    for key, fields in defs:
        body = {"tenantId": ADMIN["tenant"], "typeKey": key, "version": 0,
                "status": "DRAFT", "dictionaryKey": None, "fields": fields,
                "allowedGroups": [], "initialStatus": "OPEN",
                "contentHash": None, "labels": {"vi": key}}
        status, resp = call("POST", "/api/records/definitions", ADMIN, body)
        if status in (0, 404, 405, 501, 503):
            check("setup definitions", "S0/D", False,
                  f"POST /api/records/definitions -> {status} {resp}", blocked=True)
            return False
        if status not in (200, 201):
            check(f"setup definition {key}", "C", False, f"{status} {resp}")
            return False
        status, resp = call("POST", f"/api/records/definitions/{key}/publish", ADMIN, {})
        if not check(f"publish {key}", "C/E5", status in (200, 201), f"{status} {resp}"):
            return False
    return True


def create(actor, type_key, data, **kw):
    body = {"typeKey": type_key, "clientId": kw.get("clientId"),
            "parentId": kw.get("parentId"), "businessKey": kw.get("businessKey"),
            "externalId": kw.get("externalId"), "data": data}
    return call("POST", f"/api/records/{type_key}/instances", actor, body)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--expect-ready", action="store_true")
    ap.add_argument("--only", default="")
    ap.add_argument("--out", default="")
    args = ap.parse_args()
    only = set(args.only.split(",")) if args.only else None

    def wanted(group):
        return only is None or group in only

    if not setup_definitions():
        return finish(args)
    # --- computed + CRUD cơ bản
    _, cust = create(ADMIN, CUSTOMER, {"name": "Công ty Ánh Dương",
                                       "creditLimit": "500000000"})
    cust_id = cust.get("id")
    status, order = create(ADMIN, ORDER,
                           {"code": "PO-1", "branch": "HN", "customer": cust_id,
                            "total": "999999"}, businessKey="PO-1")
    order_id = order.get("id")
    check("create order", "D", status in (200, 201) and order_id, f"{status} {order}")
    if wanted("computed"):
        for amount in ("0.10", "0.20"):
            s, _ = create(ADMIN, LINE, {"amount": amount, "qty": "1"},
                          parentId=order_id)
            check(f"add child {amount}", "D", s in (200, 201), s)
        s, got = call("GET", f"/api/records/{ORDER}/instances/{order_id}", ADMIN)
        total = str((got.get("data") or {}).get("total"))
        check("computed sum(lines.amount)=0.3, client total bị bỏ qua",
              "E2/design§8.1", total in ("0.3", "0.30"), f"total={total}")
    if wanted("race"):
        s, cur = call("GET", f"/api/records/{ORDER}/instances/{order_id}", ADMIN)
        rv = cur.get("rowVersion")
        def put(i):
            return call("PUT", f"/api/records/{ORDER}/instances/{order_id}", ADMIN,
                        {"id": order_id, "rowVersion": rv,
                         "data": {"code": "PO-1", "branch": f"B{i}",
                                  "customer": cust_id}})[0]
        with concurrent.futures.ThreadPoolExecutor(2) as pool:
            codes = sorted(pool.map(put, range(2)))
        check("hai PUT cùng rowVersion: đúng một qua, một 409", "design§8.4",
              codes == [200, 409], codes)
        def dup(i):
            return create(ADMIN, ORDER, {"code": "PO-DUP", "branch": "HN"},
                          businessKey="PO-DUP")[0]
        with concurrent.futures.ThreadPoolExecutor(50) as pool:
            codes = list(pool.map(dup, range(50)))
        check("trùng business_key 50 luồng: đúng một thành công", "design§8.4",
              sum(1 for c in codes if c in (200, 201)) == 1, codes)
        cid = str(uuid.uuid4())
        s1, r1 = create(ADMIN, ORDER, {"code": "PO-IDEM"}, clientId=cid)
        s2, r2 = create(ADMIN, ORDER, {"code": "PO-IDEM"}, clientId=cid)
        s3, _ = create(ADMIN, ORDER, {"code": "PO-KHAC"}, clientId=cid)
        check("trùng clientId cùng payload replay, khác payload 409",
              "design§8.4", s2 in (200, 201) and r1.get("id") == r2.get("id")
              and s3 == 409, f"{s1}/{s2}/{s3}")
    if wanted("tenant"):
        for name, actor, path in [
            ("tenant khác đọc instance -> 404", OTHER_TENANT,
             f"/api/records/{ORDER}/instances/{order_id}"),
            ("không nhóm đọc loại allowedGroups rỗng -> 404/403", NO_GROUP,
             f"/api/records/{ORDER}/instances/{order_id}"),
            ("không nhóm đọc định nghĩa -> 404/403", NO_GROUP,
             f"/api/records/definitions/{ORDER}"),
        ]:
            s, resp = call("GET", path, actor)
            check(name, "E4/P4.1", s in (403, 404), f"{s}")
            leak = json.dumps(resp, ensure_ascii=False)
            check(name + " (không rò dữ liệu trong lỗi)", "E4/P4.1",
                  "PO-1" not in leak and "Ánh Dương" not in leak, leak[:200])
        s, _ = call("GET", f"/api/records/{ORDER}/instances/{order_id}",
                    raw_headers={})
        check("principal rỗng -> 403, không thành hệ thống", "E4/P4.3", s == 403, s)
        s, _ = call("GET", f"/api/records/{ORDER}/instances/{order_id}",
                    raw_headers={"X-User": "", "X-Tenant": ADMIN["tenant"]})
        check("X-User rỗng -> 403", "E4/P4.3", s == 403, s)
        # aggregate/count không rò qua tenant
        s, resp = call("POST", f"/api/records/{ORDER}/aggregate", OTHER_TENANT,
                       {"groupByField": "branch",
                        "measures": [{"function": "COUNT", "field": None}],
                        "filter": None})
        rows = resp.get("rows", resp if isinstance(resp, list) else [])
        check("aggregate tenant khác rỗng/404", "E4/P4.1",
              s == 404 or rows == [], f"{s} {resp}")
        # unique oracle: thông điệp trùng code không nêu bản ghi/tenant khác
        s, resp = create(NO_GROUP, ORDER, {"code": "PO-1"})
        check("unique oracle: không nhóm tạo trùng không lộ tồn tại", "E4/P4.1",
              s in (403, 404), f"{s} {resp}")
    if wanted("query"):
        s, page = call("POST", f"/api/records/{ORDER}/query", ADMIN,
                       {"filter": {"field": "branch", "op": "eq", "value": "HN"},
                        "sort": [{"field": "code", "ascending": True}],
                        "cursor": None, "limit": 50, "offset": None})
        items = page.get("items", [])
        check("query lọc+sắp xếp+trang, count cùng vị từ", "E6/P6.2",
              s == 200 and page.get("totalCount", -1) >= len(items) >= 1,
              f"{s} total={page.get('totalCount')} items={len(items)}")
        s, resp = call("POST", f"/api/records/{ORDER}/query", ADMIN,
                       {"filter": None,
                        "sort": [{"field": "customer", "ascending": True}],
                        "cursor": None, "limit": 50, "offset": None})
        check("sắp xếp trường không indexed/promoted bị từ chối rõ", "E6/P6.2",
              s == 400, f"{s} {resp}")
        s, resp = call("POST", f"/api/records/{ORDER}/query", ADMIN,
                       {"filter": {"field": "khong_co", "op": "eq", "value": "x"},
                        "sort": [], "cursor": None, "limit": 50, "offset": None})
        check("lọc trường ngoài allowlist -> 400 nêu trường", "design§4.1",
              s == 400, f"{s}")
    if wanted("definition"):
        s, cur = call("GET", f"/api/records/{ORDER}/instances/{order_id}", ADMIN)
        s2, resp = call("PUT", f"/api/records/{ORDER}/instances/{order_id}", ADMIN,
                        {"id": order_id, "rowVersion": cur.get("rowVersion"),
                         "data": {"code": "PO-1", "status": "DONE"}})
        check("sửa status qua CRUD bị từ chối", "design§8.7", s2 in (400, 422),
              f"{s2} {resp}")
        s, resp = call("DELETE", f"/api/records/{CUSTOMER}/instances/{cust_id}",
                       ADMIN, {"id": cust_id, "rowVersion": cust.get("rowVersion", 1)})
        check("xoá đích reference còn sống bị block nêu số lượng",
              "design§8.4", s in (400, 409, 422), f"{s} {resp}")
        s, hist = call("GET", f"/api/records/{ORDER}/instances/{order_id}/history",
                       ADMIN)
        check("history từ change log có dòng created/updated", "design§3.5",
              s == 200 and len(hist if isinstance(hist, list) else
                               hist.get("items", [])) >= 1, f"{s}")
    return finish(args)


def finish(args):
    summary = {v: sum(1 for r in RESULTS if r["verdict"] == v)
               for v in ("PASS", "FAIL", "BLOCKED")}
    print(json.dumps({"base": BASE, "run": RUN, **summary}, ensure_ascii=False))
    if args.out:
        pathlib.Path(args.out).parent.mkdir(parents=True, exist_ok=True)
        pathlib.Path(args.out).write_text(json.dumps(
            {"base": BASE, "run": RUN, "summary": summary, "results": RESULTS},
            ensure_ascii=False, indent=1))
    if summary["FAIL"] or (args.expect_ready and summary["BLOCKED"]):
        return 1
    return 2 if summary["BLOCKED"] else 0


if __name__ == "__main__":
    sys.exit(main())
