#!/usr/bin/env bash
# QA F: arch-gate + kiểm tra tĩnh riêng GĐ1.
#   qa/gd1/arch_gate_qa.sh            đầy đủ (cần java/mvn; thiếu -> BLOCKED phần mvn)
#   qa/gd1/arch_gate_qa.sh --static   chỉ phần chạy được không cần Java
# Không sửa baseline/ratchet: baseline thuộc integrator; QA chỉ đọc + báo.
set -u
cd "$(dirname "$0")/../.." || exit 2
fail=0; blocked=0

echo "== check-index =="
tools/arch/check-index --check || fail=1

echo "== DAG ba module GĐ1 (pom khai báo) =="
python3 - <<'PY' || fail=1
import pathlib, re, sys
allowed = {
    "expression": {"kernel"},
    "recordmodel": {"kernel", "expression", "datadictionary"},
    "recordstore": {"kernel", "expression", "recordmodel"},
}
bad = []
for mod, ok in allowed.items():
    pom = pathlib.Path(f"modules/platform/{mod}/pom.xml").read_text()
    deps = set(re.findall(r"<artifactId>spike-([a-z0-9]+)</artifactId>", pom))
    deps.discard(mod)
    print(mod, "->", sorted(deps) or "(chưa cạnh nào)")
    if not deps <= ok:
        bad.append((mod, sorted(deps - ok)))
if bad:
    print("FAIL cạnh ngoài DAG ADR-0002:", bad); sys.exit(1)
print("PASS DAG")
PY

echo "== V32 khung: bảng/slot/safe-cast =="
python3 - <<'PY' || fail=1
import pathlib, re, sys
sql = pathlib.Path("app/src/main/resources/db/migration/V32__record_core.sql").read_text()
tables = re.findall(r"create table (\w+)", sql)
slots = re.findall(r"prom_(?:text|num|ts|bool)_\d", sql)
funcs = re.findall(r"function (safe_\w+)", sql)
print("tables", tables)
print("slot columns (unique)", sorted(set(slots)))
print("safe-cast", funcs)
need_t = {"record_definition", "record_instance", "record_relation",
          "record_change_log", "record_field_index", "record_migration_map"}
ok = need_t <= set(tables) and len(set(slots)) == 12 and len(funcs) == 4
print("PASS" if ok else "FAIL")
sys.exit(0 if ok else 1)
PY

echo "== cấm cast trực tiếp trong DDL sinh ra / SQL pushdown ngoài trắng =="
# Chỉ quét code recordstore khi lát D có code; S0 chưa có -> ghi rõ.
if grep -rn --include='*.java' -E "::(numeric|timestamptz|date|boolean)" \
     modules/platform/recordstore/src 2>/dev/null; then
  echo "FAIL cast trực tiếp, phải qua safe_*"; fail=1
else
  echo "PASS không cast trực tiếp (hoặc chưa có code recordstore)"
fi

echo "== quét credential trong qa/gd1 (trước mọi push) =="
if grep -rnE "(password|secret|api[_-]?key|token)\s*[:=]\s*['\"][^'\"]{8,}" qa/gd1 \
     --exclude-dir=results 2>/dev/null; then
  echo "FAIL nghi credential"; fail=1
else
  echo "PASS"
fi

if [ "${1:-}" != "--static" ]; then
  echo "== arch-gate đầy đủ (ratchet + DependencyGraphTest + check-index) =="
  if command -v java >/dev/null && command -v "${MVN:-mvn}" >/dev/null; then
    tools/arch/arch-gate || fail=1
  else
    echo "BLOCKED: máy này không có java/mvn; chạy trên EC2 một heavy job,"
    echo "         output dán vào báo cáo đợt (checklist S0 còn mở mục này)."
    blocked=1
  fi
fi

echo "arch_gate_qa: fail=$fail blocked=$blocked"
[ "$fail" -ne 0 ] && exit 1
[ "$blocked" -ne 0 ] && exit 2
exit 0
