#!/usr/bin/env python3
"""Seeded regression for quality-ratchet: each debt dimension, when
seeded worse, must turn the gate red (pairwise with a clean fixture)."""
import importlib.util, json, tempfile, unittest
from pathlib import Path

spec = importlib.util.spec_from_file_location(
    "qr", Path(__file__).parent / "quality-ratchet.py")
qr = importlib.util.module_from_spec(spec); spec.loader.exec_module(qr)

def fixture(root: Path):
    (root / "modules/platform/alpha/src/main/java/com/example/spike/alpha").mkdir(parents=True)
    (root / "modules/platform/alpha/src/test/java").mkdir(parents=True)
    (root / "modules/platform/alpha/src/main/java/com/example/spike/alpha/A.java").write_text("class A {}\n")
    (root / "modules/platform/alpha/src/test/java/ATest.java").write_text("// roundtrip\n")
    (root / "frontend/src/api").mkdir(parents=True)
    (root / "frontend/src/api/http.ts").write_text("export const fetchWithTimeout = fetch;\n")
    (root / "frontend/src/i18n").mkdir(parents=True)
    (root / "frontend/src/i18n/literalBaseline.json").write_text('{"src/a.ts": 3}')
    (root / "frontend/src/stories").mkdir(parents=True)
    (root / "frontend/src/stories/axe-exemptions.json").write_text("[]")
    (root / "app/src/main/resources/db/migration").mkdir(parents=True)
    (root / "app/src/main/resources/db/migration/V1__x.sql").write_text(
        "create index i on t (tenant_id);\n")
    (root / "app/src/main/resources/application-prod.properties").write_text(
        "spike.sample.enabled=false\n")
    (root / "README.md").write_text("gate `ci/quality-ratchet.py`\n")
    (root / "ci").mkdir(exist_ok=True)
    (root / "ci/quality-ratchet.py").write_text("# gate\n")
    return qr.metrics(root)

class RatchetTest(unittest.TestCase):
    def run_case(self, mutate):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d); base = fixture(root)
            self.assertEqual(qr.check(root, base), [])
            mutate(root)
            self.assertTrue(qr.check(root, base), "seeded worsening must fail")

    def test_new_zero_test_module(self):
        self.run_case(lambda r: (r / "modules/platform/beta/src/main").mkdir(parents=True))
    def test_god_file_growth(self):
        def m(r):
            p = r / "modules/platform/alpha/src/main/java/com/example/spike/alpha/A.java"
            p.write_text("x\n" * 3001)
        self.run_case(m)
    def test_new_raw_fetch(self):
        self.run_case(lambda r: (r / "frontend/src/api/b.ts").write_text("fetch('/x');\n"))
    def test_unbounded_executor(self):
        def m(r):
            p = r / "modules/platform/alpha/src/main/java/com/example/spike/alpha/A.java"
            p.write_text("class A { Object e = Executors.newSingleThreadExecutor(); }\n")
        self.run_case(m)
    def test_literal_growth_and_sample_on(self):
        def m(r):
            (r / "frontend/src/i18n/literalBaseline.json").write_text('{"src/a.ts": 4}')
            (r / "app/src/main/resources/application-prod.properties").write_text(
                "spike.sample.enabled=true\n")
        self.run_case(m)
    def test_cache_without_ttl_and_broken_readme(self):
        def m(r):
            p = r / "modules/platform/alpha/src/main/java/com/example/spike/alpha/A.java"
            p.write_text("class A { Map<String,String> cache = new ConcurrentHashMap<>(); }\n")
            (r / "README.md").write_text("`docs/missing.md`\n")
        self.run_case(m)
    def test_roundtrip_coverage_loss(self):
        self.run_case(lambda r: (r / "modules/platform/alpha/src/test/java/ATest.java")
                      .write_text("// plain\n"))

if __name__ == "__main__":
    unittest.main()
