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
        "engine": engine, "format": "PDF", "headerMode": "REPEAT",
        "fonts": [{"family": "DejaVu Serif", "embedded": True,
                   "missingGlyphs": []}],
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
        "columns": [
            {"key": "item", "valueType": "TEXT",
             "authoredWidthPt": 320, "solvedWidthPt": 300,
             "requiredWidthPt": 180},
            {"key": "amount", "valueType": "MONEY",
             "authoredWidthPt": 120, "solvedWidthPt": 227,
             "requiredWidthPt": 200}],
        "pages": [{"number": 1, "heightPt": 800, "elements": [
            el("ph", "PAGE_HEADER", 0, "CÔNG TY", h=16),
            el("master", "MASTER_BLOCK", 20, "Khách hàng: KH-A", h=16),
            el("h1", "COLUMN_HEADER", 40, "Tên hàng", row="hdr",
               x=0, w=300),
            el("h2", "COLUMN_HEADER", 40, "Thành tiền", row="hdr",
               x=300, w=227, valueType="MONEY"),
            el("d1", "DETAIL", 56, "hợp đồng", row="r1", x=0, w=300,
               mergeAnchor=True, logicalRowId="r1",
               sourceText="hợp đồng", lines=["hợp", "đồng"]),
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

    def test_row_split_across_pages(self):
        def fn(t):
            t["pages"].append({"number": 2, "heightPt": 800,
                               "elements": [el(
                                   "d1b", "DETAIL", 40, "tiếp",
                                   row="r1b", logicalRowId="r1")]})
        self.assertIn("RG-ROW-001", rules(self.mutate(fn)))

    def test_row_fragment_flag(self):
        t = self.mutate(lambda t: t["pages"][0]["elements"][4]
                        .update(splitAcrossPages=True))
        self.assertIn("RG-ROW-001", rules(t))

    def test_word_wrap_inside_word(self):
        # "hợp đồng" must wrap hợp/đồng, never hợp đồ/ng.
        t = self.mutate(lambda t: t["pages"][0]["elements"][4]
                        .update(lines=["hợp đồ", "ng"]))
        self.assertIn("RG-TXT-003", rules(t))

    def test_long_token_without_policy(self):
        t = self.mutate(lambda t: t["pages"][0]["elements"][4]
                        .update(longToken=True,
                                sourceText="HD20261227XXXX",
                                lines=["HD2026", "1227XXXX"]))
        self.assertIn("RG-TXT-004", rules(t))

    def test_long_token_break_policy_ok(self):
        t = self.mutate(lambda t: t["pages"][0]["elements"][4]
                        .update(longToken=True,
                                tokenPolicy="BREAK_TOKEN",
                                sourceText="HD20261227XXXX",
                                lines=["HD2026", "1227XXXX"]))
        self.assertNotIn("RG-TXT-003", rules(t))
        self.assertNotIn("RG-TXT-004", rules(t))

    def test_money_column_not_expanded(self):
        t = self.mutate(lambda t: t["columns"][1]
                        .update(solvedWidthPt=120))
        self.assertIn("RG-WID-002", rules(t))

    def test_text_expanded_before_money(self):
        def fn(t):
            t["columns"][0].update(solvedWidthPt=360)
            t["columns"][1].update(solvedWidthPt=120)
        self.assertIn("RG-WID-002", rules(self.mutate(fn)))

    def test_header_row_height_uniform(self):
        # Header is a row too: one height for every header cell.
        t = self.mutate(lambda t: t["pages"][0]["elements"][2]
                        .update(height=28))
        self.assertIn("RG-GEO-001", rules(t))

    def test_footer_overlaps_last_detail(self):
        # Cộng label box taller than its row, overlapping the
        # last detail row (user screenshot 2026-12-27).
        def fn(t):
            els = t["pages"][0]["elements"]
            els[6].update(y=62, height=24)   # Cộng label
            els[7].update(height=14)         # Thành tiền value
        found = rules(self.mutate(fn))
        self.assertIn("RG-GEO-001", found)
        self.assertIn("RG-GEO-003", found)

def multipage_trace(mode="REPEAT", fmt="PDF"):
    """3 printed pages of detail; header placement per mode."""
    pages = []
    for pg in (1, 2, 3):
        els = [el(f"pf{pg}", "PAGE_FOOTER", 784, f"Trang {pg}", h=16)]
        y = 40
        if mode == "REPEAT" or (mode == "FIRST" and pg == 1):
            els.append(el(f"h{pg}a", "COLUMN_HEADER", y, "Tên hàng",
                          row=f"hdr{pg}", x=0, w=300))
            els.append(el(f"h{pg}b", "COLUMN_HEADER", y, "Thành tiền",
                          row=f"hdr{pg}", x=300, w=227,
                          valueType="MONEY"))
            y += 16
        for i in range(3):
            rid = f"HD-{pg}-{i}"
            els.append(el(f"d{pg}{i}a", "DETAIL", y, rid,
                          row=f"r{pg}{i}", x=0, w=300,
                          logicalRowId=f"r{pg}{i}"))
            els.append(el(f"d{pg}{i}b", "DETAIL", y, "210.000",
                          row=f"r{pg}{i}", x=300, w=227,
                          valueType="MONEY"))
            y += 16
        pages.append({"number": pg, "heightPt": 800, "elements": els})
    trace = clean_trace()
    trace.update(headerMode=mode, format=fmt, pages=pages)
    return trace


class HeaderModeTest(unittest.TestCase):
    def test_repeat_first_none_clean_all_engines(self):
        for engine in ("FLATTEN", "NATIVE", "DYNAMICJASPER"):
            for mode in ("REPEAT", "FIRST", "NONE"):
                with self.subTest(engine=engine, mode=mode):
                    t = multipage_trace(mode)
                    t["engine"] = engine
                    self.assertNotIn("RG-HDR-001", rules(t))

    def test_repeat_missing_header_page2(self):
        t = multipage_trace("REPEAT")
        t["pages"][1]["elements"] = [
            e for e in t["pages"][1]["elements"]
            if e["role"] != "COLUMN_HEADER"]
        self.assertIn("RG-HDR-001", rules(t))

    def test_first_repeats_on_page2(self):
        t = multipage_trace("REPEAT")
        t["headerMode"] = "FIRST"
        self.assertIn("RG-HDR-001", rules(t))

    def test_none_still_renders_header(self):
        t = multipage_trace("FIRST")
        t["headerMode"] = "NONE"
        self.assertIn("RG-HDR-001", rules(t))

    def test_header_duplicated_between_details(self):
        t = multipage_trace("REPEAT")
        els = t["pages"][0]["elements"]
        els.append(el("hx", "COLUMN_HEADER", 80, "Tên hàng",
                      row="hdrx", x=0, w=300))
        self.assertIn("RG-HDR-001", rules(t))

    def test_header_split_across_pages(self):
        t = multipage_trace("REPEAT")
        t["pages"][1]["elements"].append(
            el("h1c", "COLUMN_HEADER", 24, "Tên hàng", row="hdr1",
               x=0, w=300, splitAcrossPages=True))
        self.assertIn("RG-ROW-001", rules(t))

    def test_lost_row_at_page_break(self):
        t = multipage_trace("REPEAT")
        t["renderedRowIds"] = t["expectedRowIds"][:-1]
        self.assertIn("RG-DAT-001", rules(t))

    def test_xlsx_and_pageless_single_header(self):
        for fmt in ("XLSX", "PAGELESS"):
            with self.subTest(fmt=fmt):
                self.assertNotIn(
                    "RG-HDR-001",
                    rules(multipage_trace("FIRST", fmt)))
                self.assertIn(
                    "RG-HDR-001",
                    rules(multipage_trace("REPEAT", fmt)))


class FontGateTest(unittest.TestCase):
    def test_unregistered_font(self):
        t = clean_trace()
        t["fonts"] = [{"family": "Arial", "embedded": True}]
        self.assertIn("RG-FNT-001", rules(t))

    def test_missing_vietnamese_glyphs(self):
        t = clean_trace()
        t["fonts"] = [{"family": "DejaVu Serif", "embedded": True,
                       "missingGlyphs": list("ơưảạ")}]
        self.assertIn("RG-FNT-001", rules(t))

    def test_not_embedded_and_fallback(self):
        t = clean_trace()
        t["fonts"] = [{"family": "DejaVu Sans Mono",
                       "embedded": False,
                       "fallbackUsed": "Courier New"}]
        self.assertIn("RG-FNT-001", rules(t))

    def test_tofu_in_output(self):
        t = clean_trace()
        t["pages"][0]["elements"][4]["text"] = "h\ufffdp đồng"
        self.assertIn("RG-FNT-001", rules(t))

if __name__ == "__main__":
    unittest.main()
