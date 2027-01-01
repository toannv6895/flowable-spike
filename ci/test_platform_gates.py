#!/usr/bin/env python3
"""Seeded regression tests for supplychain-gate + bundle-budget."""
import importlib.util, json, tempfile, unittest
from pathlib import Path

def load(name):
    p = Path(__file__).parent / name
    spec = importlib.util.spec_from_file_location(name, p)
    m = importlib.util.module_from_spec(spec); spec.loader.exec_module(m)
    return m

sc = load("supplychain-gate.py")
bb = load("bundle-budget.py")

def fixture(root, license_="MIT", integrity="sha512-x"):
    (root / "frontend").mkdir(parents=True)
    (root / "frontend/package-lock.json").write_text(json.dumps({
        "lockfileVersion": 3, "packages": {"": {},
        "node_modules/left-pad": {"version": "1.0.0",
        "license": license_, "integrity": integrity}}}))
    (root / "pom.xml").write_text("maven-enforcer-plugin")
    (root / "LICENSE").write_text("MIT")
    (root / "Dockerfile").write_text(
        "FROM eclipse-temurin:21-jre-alpine@sha256:abc\n")
    (root / "frontend/package.json").write_text(json.dumps(
        {"dependencies": {"left-pad": "1.0.0"}}))

class SupplychainTest(unittest.TestCase):
    def test_clean_lock_passes(self):
        with tempfile.TemporaryDirectory() as d:
            fixture(Path(d)); errors, comps = sc.check(Path(d))
            self.assertEqual(errors, []); self.assertEqual(len(comps), 1)
    def test_bad_license_fails(self):
        with tempfile.TemporaryDirectory() as d:
            fixture(Path(d), license_="GPL-3.0")
            errors, _ = sc.check(Path(d)); self.assertTrue(errors)
    def test_missing_integrity_fails(self):
        with tempfile.TemporaryDirectory() as d:
            fixture(Path(d), integrity="")
            errors, _ = sc.check(Path(d)); self.assertTrue(errors)
    def test_missing_lock_fails(self):
        with tempfile.TemporaryDirectory() as d:
            errors, _ = sc.check(Path(d)); self.assertTrue(errors)

class BundleTest(unittest.TestCase):
    BUDGET = {"maxInitialJsGzipKb": 10, "maxTotalJsGzipKb": 10,
              "maxSingleJsGzipKb": 5, "maxSingleCssGzipKb": 5}
    def test_small_bundle_passes(self):
        with tempfile.TemporaryDirectory() as d:
            (Path(d) / "assets").mkdir()
            (Path(d) / "assets/a.js").write_text("x" * 100)
            (Path(d) / "index.html").write_text(
                '<script src="/assets/a.js"></script>')
            _, _, errors, _ = bb.check(Path(d), self.BUDGET)
            self.assertEqual(errors, [])
    def test_oversize_bundle_fails(self):
        with tempfile.TemporaryDirectory() as d:
            import os
            (Path(d) / "assets").mkdir()
            (Path(d) / "assets/a.js").write_bytes(os.urandom(60000))
            (Path(d) / "index.html").write_text(
                '<script src="/assets/a.js"></script>')
            _, _, errors, _ = bb.check(Path(d), self.BUDGET)
            self.assertTrue(errors)

if __name__ == "__main__":
    unittest.main(verbosity=2)
