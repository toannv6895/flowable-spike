"""Seeded-defect benchmark for the Report Gate.

Every recurring defect the user had to repeat becomes one mutation of
a clean trace; the gate must catch it with the named rule. A clean
trace for each engine (FLATTEN/NATIVE/DYNAMICJASPER) must pass.
"""
import copy
import unittest

from report_gate import lint


def el(id_, role, y, text="", row=None, x=0, w=100, h=14, **extra):
    item = {"id": id_, "role": role, "x": x, "y": y, "width": w,
            "height": h, "text": text}
    if row:
        item["rowId"] = row
    item.update(extra)
    return item


def clean_trace(engine="FLATTEN"):
    return {
        "engine": engine, "format": "PDF",
        "usableWidthPt": 527, "solvedWidthPt": 527,
        "expectedRowIds": ["HD-001-1", "HD-001-2", "HD-002-1"],
        "renderedRowIds": ["HD-001-1", "HD-001-2", "HD-002-1"],
        "oracleGrandTotal": "1260000",
        "formatTotals": {"PDF": "1260000", "XLSX": "1260000",
                         "DOCX": "1260000", "PAGELESS": "1260000"},
        "groups": [
            {"key": "KH-A", "oracleTotal": "210000",
             "renderedTotal": "210000"},
            {"key": "KH-B", "oracleTotal": "1050000",
             "renderedTotal": "1050000"}],
        "proof": {"claimsDesignerProof": True, "provenance": "DESIGNER",
                  "saveReloadPublish": True},
        "visualAnchor": {"masterAboveColumnHeader": True,
                         "continuousTableBorder": True,
                         "headerDistinct": True},
        "access": {"exportWithoutPermission": "DENIED",
                   "crossTenant": "DENIED",
                   "sampleDataExport": "DENIED"},
        "maskedRawValues": ["987654321"],
        "pages": [{"number": 1, "heightPt": 800, "elements": [
            el("ph", "PAGE_HEADER", 0, "CÔNG TY", h=16),
            el("master", "MASTER_BLOCK", 20, "Khách hàng: KH-A", h=16),
            el("h1", "COLUMN_HEADER", 40, "Tên hàng", row="hdr",
               x=0, w=300),
            el("h2", "COLUMN_HEADER", 40, "Thành tiền", row="hdr",
               x=300, w=227, valueType="MONEY"),
            el("d1", "DETAIL", 56, "Bút bi", row="r1", x=0, w=300,
               mergeAnchor=True),
            el("d2", "DETAIL", 56, "210.000", row="r1", x=300, w=227,
               valueType="MONEY", sentinel="210.000"),
            el("gt1", "GROUP_TOTAL", 72, "Cộng KH-A", row="gt",
               x=0, w=300),
            el("gt2", "GROUP_TOTAL", 72, "210.000", row="gt",
               x=300, w=227, valueType="MONEY"),
            el("grand1", "GRAND_TOTAL", 88, "TỔNG CỘNG", row="grand",
               x=0, w=300),
            el("grand2", "GRAND_TOTAL", 88, "1.260.000", row="grand",
               x=300, w=227, valueType="MONEY"),
            el("note", "GROUP_NOTE", 104, "Ghi chú: giao giờ hành chính"),
            el("pf", "PAGE_FOOTER", 784, "Trang 1", h=16),
        ]}],
    }


def rules(trace):
    return {f.rule for f in lint(trace)}


class CleanTraceTest(unittest.TestCase):
    def test_clean_all_engines_pass(self):
        for engine in ("FLATTEN", "NATIVE", "DYNAMICJASPER"):
            with self.subTest(engine=engine):
                self.assertEqual([], lint(clean_trace(engine)))


class SeededDefectTest(unittest.TestCase):
    def mutate(self, fn):
        trace = copy.deepcopy(clean_trace())
        fn(trace)
        return trace

    def test_header_cell_shorter_than_row(self):
        # "Số lượng"/"Tính toán" header shrunk to half the row height.
        t = self.mutate(lambda t: t["pages"][0]["elements"][3]
                        .update(height=7))
        self.assertIn("RG-GEO-001", rules(t))

    def test_footer_label_value_height_mismatch(self):
        # Cộng khách hàng X vs Thành tiền cuối không cùng chiều cao.
        t = self.mutate(lambda t: t["pages"][0]["elements"][7]
                        .update(height=9))
        self.assertIn("RG-GEO-001", rules(t))

    def test_column_edge_drift(self):
        t = self.mutate(lambda t: t["pages"][0]["elements"][3]
                        .update(x=306))
        self.assertIn("RG-GEO-002", rules(t))

    def test_chart_table_overlap(self):
        def fn(t):
            t["pages"][0]["elements"].append(
                el("chart", "SUMMARY", 60, "", h=40))
        self.assertIn("RG-GEO-003", rules(self.mutate(fn)))

    def test_note_between_group_and_grand_total(self):
        # Ghi chú chen giữa Cộng và Tổng cộng.
        def fn(t):
            els = t["pages"][0]["elements"]
            note = els.pop(10)
            note["y"] = 80
            els.insert(8, note)
            for e in els[9:11]:
                e["y"] += 16
        self.assertIn("RG-ORD-001", rules(self.mutate(fn)))

    def test_page_footer_mid_page_breaks_table(self):
        t = self.mutate(lambda t: t["pages"][0]["elements"][11]
                        .update(y=400))
        self.assertIn("RG-ORD-002", rules(t))

    def test_single_group_duplicate_total(self):
        t = self.mutate(lambda t: t.update(groups=t["groups"][:1]))
        self.assertIn("RG-ORD-003", rules(t))

    def test_merge_anchor_empty(self):
        t = self.mutate(lambda t: t["pages"][0]["elements"][4]
                        .update(text=""))
        self.assertIn("RG-MRG-001", rules(t))

    def test_money_ellipsis(self):
        t = self.mutate(lambda t: t["pages"][0]["elements"][5]
                        .update(text="2.423.783..."))
        self.assertIn("RG-TXT-001", rules(t))

    def test_money_column_configured_ellipsis(self):
        t = self.mutate(lambda t: t["pages"][0]["elements"][3]
                        .update(wrapMode="ELLIPSIS"))
        self.assertIn("RG-TXT-001", rules(t))

    def test_lost_tail_sentinel(self):
        t = self.mutate(lambda t: t["pages"][0]["elements"][5]
                        .update(text="210.00"))
        self.assertIn("RG-TXT-002", rules(t))

    def test_solver_underfunded_silent(self):
        t = self.mutate(lambda t: t.update(solverWarnings=[
            {"code": "CONTENT_UNDERFUNDED", "column": "amount"}]))
        self.assertIn("RG-WID-001", rules(t))

    def test_lost_and_duplicated_rows(self):
        t = self.mutate(lambda t: t.update(
            renderedRowIds=["HD-001-1", "HD-001-1", "HD-002-1"]))
        self.assertIn("RG-DAT-001", rules(t))

    def test_format_total_mismatch(self):
        t = self.mutate(lambda t: t["formatTotals"]
                        .update(XLSX="1260001"))
        self.assertIn("RG-DAT-002", rules(t))

    def test_handwritten_fixture_claims_designer_proof(self):
        t = self.mutate(lambda t: t["proof"]
                        .update(provenance="HANDWRITTEN"))
        self.assertIn("RG-DES-001", rules(t))

    def test_visual_anchor_master_below_header(self):
        t = self.mutate(lambda t: t["visualAnchor"]
                        .update(masterAboveColumnHeader=False))
        self.assertIn("RG-VIS-001", rules(t))

    def test_masked_value_leak(self):
        t = self.mutate(lambda t: t["pages"][0]["elements"][4]
                        .update(text="lương 987654321"))
        self.assertIn("RG-SEC-001", rules(t))

    def test_formula_injection(self):
        def fn(t):
            t["format"] = "XLSX"
            t["pages"][0]["elements"][4].update(
                text="=cmd|' /C calc'!A0", cellType="TEXT")
        self.assertIn("RG-SEC-002", rules(self.mutate(fn)))

    def test_export_without_permission(self):
        t = self.mutate(lambda t: t["access"]
                        .update(exportWithoutPermission="ALLOWED"))
        self.assertIn("RG-SEC-003", rules(t))

    def test_cross_tenant(self):
        t = self.mutate(lambda t: t["access"]
                        .update(crossTenant="ALLOWED"))
        self.assertIn("RG-SEC-004", rules(t))


if __name__ == "__main__":
    unittest.main()
