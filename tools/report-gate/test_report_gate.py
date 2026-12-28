"""Seeded-defect benchmark for the Report Gate.

Every recurring defect the user had to repeat becomes one mutation of
a clean trace; the gate must catch it with the named rule. A clean
trace for each engine (FLATTEN/NATIVE/DYNAMICJASPER) must pass.
"""
import copy
import unittest

from report_gate import lint


def grid_borders(**over):
    borders = {edge: {"present": True, "widthPt": 0.5}
               for edge in ("top", "right", "bottom", "left")}
    for edge, present in over.items():
        borders[edge] = {"present": present, "widthPt": 0.5}
    return borders


def el(id_, role, y, text="", row=None, x=0, w=100, h=14, **extra):
    item = {"id": id_, "role": role, "x": x, "y": y, "width": w,
            "height": h, "text": text}
    if role in ("COLUMN_HEADER", "DETAIL", "GROUP_TOTAL",
                "GRAND_TOTAL", "SUMMARY"):
        item["borders"] = grid_borders()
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
                  "evidence": {
                      "browser": "Chromium",
                      "chromiumDesignerCreate": True,
                      "chromiumDesignerConfigure": True,
                      "saveReload": True, "publish": True,
                      "pageless": True,
                      "exportFormats": ["PDF", "XLSX", "DOCX"]}},
        "table": {"borderPreset": "GRID", "grouped": True},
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



def vat_trace(fmt="PDF", preset="GRID"):
    """Column-group header: span 'Thuế GTGT' over leaf cells
    'Tiền thuế GTGT' | 'Thuế suất', detail + Cộng footer."""
    def cell(id_, role, y, text, row, x, w, **extra):
        item = el(id_, role, y, text, row=row, x=x, w=w, **extra)
        if preset == "NONE":
            item["borders"] = grid_borders(
                top=False, right=False, bottom=False, left=False)
        elif preset == "HORIZONTAL":
            item["borders"] = grid_borders(left=False, right=False)
        return item
    return {
        "engine": "FLATTEN", "format": fmt,
        "proof": {"claimsDesignerProof": False,
                  "provenance": "ORACLE_FIXTURE",
                  "label": "ORACLE_ONLY"},
        "table": {"borderPreset": preset,
                  "columns": ["item", "vatAmount", "vatRate"],
                  "columnGroups": [{"key": "vat",
                                    "label": "Thuế GTGT",
                                    "children": ["vatAmount",
                                                 "vatRate"]}]},
        "pages": [{"number": 1, "heightPt": 800, "elements": [
            cell("h-item", "COLUMN_HEADER", 40, "Tên hàng", "hdr0",
                 0, 200, columnKey="item", columnStart=0,
                 headerLevel=0),
            cell("h-vat", "COLUMN_HEADER", 40, "Thuế GTGT", "hdr0",
                 200, 200, columnGroupKey="vat", columnStart=1,
                 columnEnd=2, colSpan=2, headerLevel=0,
                 internalDividers=[False]),
            cell("h-item-leaf", "COLUMN_HEADER", 54, "Tên hàng",
                 "hdr1", 0, 200, columnKey="item", columnStart=0,
                 headerLevel=1),
            cell("h-amt", "COLUMN_HEADER", 54, "Tiền thuế GTGT",
                 "hdr1", 200, 120, columnKey="vatAmount",
                 columnStart=1, headerLevel=1),
            cell("h-rate", "COLUMN_HEADER", 54, "Thuế suất",
                 "hdr1", 320, 80, columnKey="vatRate",
                 columnStart=2, headerLevel=1),
            cell("d-item", "DETAIL", 68, "Hàng A", "r1", 0, 200,
                 columnKey="item", columnStart=0,
                 logicalRowId="r1"),
            cell("d-amt", "DETAIL", 68, "10.000", "r1", 200, 120,
                 columnKey="vatAmount", columnStart=1),
            cell("d-rate", "DETAIL", 68, "10%", "r1", 320, 80,
                 columnKey="vatRate", columnStart=2),
            cell("f-label", "GROUP_TOTAL", 82, "Cộng", "ft", 0, 200,
                 columnStart=0),
            cell("f-amt", "GROUP_TOTAL", 82, "10.000", "ft",
                 200, 120, columnStart=1),
            cell("f-rate", "GROUP_TOTAL", 82, "", "ft", 320, 80,
                 columnStart=2),
        ]}],
    }


def by_id(trace, id_):
    return next(e for e in trace["pages"][0]["elements"]
                if e["id"] == id_)


class BorderGateTest(unittest.TestCase):
    def test_legitimate_span_grid_passes(self):
        # Divider absent only inside the span; leaf divider below.
        self.assertEqual([], lint(vat_trace()))

    def test_missing_vat_divider(self):
        t = vat_trace()
        by_id(t, "h-amt")["borders"] = grid_borders(right=False)
        by_id(t, "h-rate")["borders"] = grid_borders(left=False)
        found = [f for f in lint(t) if f.rule == "RG-BRD-001"]
        self.assertTrue(found)
        self.assertTrue(any("Tiền thuế GTGT" in f.message
                            and "Thuế suất" in f.message
                            for f in found))

    def test_span_swallows_leaf_divider(self):
        t = vat_trace()
        els = t["pages"][0]["elements"]
        els.remove(by_id(t, "h-rate"))
        amt = by_id(t, "h-amt")
        amt.update(width=200, columnEnd=2, colSpan=2)
        self.assertIn("RG-BRD-001", rules(t))

    def test_leaf_divider_below_span_missing_in_detail(self):
        t = vat_trace()
        by_id(t, "d-amt")["borders"] = grid_borders(right=False)
        by_id(t, "d-rate")["borders"] = grid_borders(left=False)
        self.assertIn("RG-BRD-001", rules(t))

    def test_divider_inside_span(self):
        t = vat_trace()
        by_id(t, "h-vat")["internalDividers"] = [True]
        self.assertIn("RG-BRD-001", rules(t))

    def test_group_swallows_leaf_header_cell(self):
        t = vat_trace()
        t["pages"][0]["elements"].remove(by_id(t, "h-rate"))
        self.assertIn("RG-BRD-001", rules(t))

    def test_footer_missing_divider(self):
        t = vat_trace()
        by_id(t, "f-amt")["borders"] = grid_borders(right=False)
        by_id(t, "f-rate")["borders"] = grid_borders(left=False)
        found = [f for f in lint(t) if f.rule == "RG-BRD-001"]
        self.assertTrue(any("GROUP_TOTAL" in f.message
                            for f in found))

    def test_cell_without_own_borders(self):
        t = vat_trace()
        del by_id(t, "d-amt")["borders"]
        self.assertIn("RG-BRD-001", rules(t))

    def test_cell_without_geometry(self):
        t = vat_trace()
        by_id(t, "d-amt")["width"] = 0
        self.assertIn("RG-BRD-001", rules(t))

    def test_no_border_preset_passes(self):
        self.assertEqual([], lint(vat_trace(preset="NONE")))

    def test_none_preset_with_border_fails(self):
        t = vat_trace(preset="NONE")
        by_id(t, "d-amt")["borders"] = grid_borders()
        self.assertIn("RG-BRD-001", rules(t))

    def test_horizontal_preset_semantics(self):
        self.assertEqual([], lint(vat_trace(preset="HORIZONTAL")))
        t = vat_trace(preset="HORIZONTAL")
        by_id(t, "d-amt")["borders"] = grid_borders(left=False)
        self.assertIn("RG-BRD-001", rules(t))

    def test_divider_segment_satisfies_grid(self):
        t = vat_trace()
        by_id(t, "h-amt")["borders"] = grid_borders(right=False)
        by_id(t, "h-rate")["borders"] = grid_borders(left=False)
        t["pages"][0]["dividers"] = [
            {"x": 320, "y": 54, "width": 0, "height": 14}]
        self.assertNotIn("RG-BRD-001", rules(t))

    def test_pageless_and_canvas_traces_checked(self):
        for fmt in ("PAGELESS", "CANVAS"):
            with self.subTest(fmt=fmt):
                self.assertEqual([], lint(vat_trace(fmt=fmt)))
                t = vat_trace(fmt=fmt)
                by_id(t, "d-amt")["borders"] = grid_borders(
                    right=False)
                by_id(t, "d-rate")["borders"] = grid_borders(
                    left=False)
                self.assertIn("RG-BRD-001", rules(t))

    def test_merged_region_borders_all_cells(self):
        for fmt in ("XLSX", "DOCX"):
            with self.subTest(fmt=fmt):
                t = vat_trace(fmt=fmt)
                cells = [{"row": r, "col": c,
                          "borders": grid_borders()}
                         for r in range(2) for c in range(2)]
                t["mergedRegions"] = [{"id": "m1", "rowSpan": 2,
                                       "colSpan": 2,
                                       "cells": cells}]
                self.assertEqual([], lint(t))
                # Anchor-only borders: the classic XLSX/DOCX bug.
                cells[3]["borders"] = grid_borders(
                    top=False, right=False, bottom=False,
                    left=False)
                self.assertIn("RG-BRD-001", rules(t))
                t["mergedRegions"][0]["cells"] = cells[:1]
                self.assertIn("RG-BRD-001", rules(t))


class ProvenanceGateTest(unittest.TestCase):
    def test_oracle_labelled_fixture_passes(self):
        self.assertEqual([], lint(vat_trace()))

    def test_fixture_without_oracle_label_fails(self):
        t = vat_trace()
        del t["proof"]["label"]
        self.assertIn("RG-DES-001", rules(t))

    def test_api_provenance_claiming_designer_fails(self):
        t = vat_trace()
        t["proof"].update(provenance="API",
                          claimsDesignerProof=True)
        self.assertIn("RG-DES-001", rules(t))

    def test_designer_claim_without_evidence_fields_fails(self):
        t = clean_trace()
        t["proof"] = {"claimsDesignerProof": True,
                      "provenance": "DESIGNER",
                      "saveReloadPublish": True}
        found = [f for f in lint(t) if f.rule == "RG-DES-001"]
        self.assertTrue(found)
        self.assertIn("chromiumDesignerCreate", found[0].message)
        self.assertIn("pageless", found[0].message)

    def test_designer_claim_missing_export_fails(self):
        t = clean_trace()
        del t["proof"]["evidence"]["exportFormats"]
        self.assertIn("RG-DES-001", rules(t))


def flat_trace(mode, header_pages):
    pages = []
    for number in (1, 2, 3):
        els = []
        if number in header_pages:
            els.append(el(f"h{number}", "COLUMN_HEADER", 40,
                          "Tên hàng", row=f"hdr{number}", x=0,
                          w=200))
            els.append(el(f"h{number}b", "COLUMN_HEADER", 40,
                          "Thành tiền", row=f"hdr{number}", x=200,
                          w=200))
        els.append(el(f"d{number}", "DETAIL", 54, "Hàng",
                      row=f"r{number}", x=0, w=200,
                      logicalRowId=f"r{number}"))
        els.append(el(f"d{number}b", "DETAIL", 54, "1.000",
                      row=f"r{number}", x=200, w=200))
        pages.append({"number": number, "heightPt": 800,
                      "elements": els})
    return {"engine": "FLATTEN", "format": "PDF",
            "proof": {"claimsDesignerProof": False,
                      "provenance": "ORACLE_FIXTURE",
                      "label": "ORACLE_ONLY"},
            "table": {"borderPreset": "GRID", "headerMode": mode},
            "pages": pages}


class HeaderRepeatGateTest(unittest.TestCase):
    def test_flat_repeat_first_none_pass(self):
        self.assertEqual([], lint(flat_trace("REPEAT", {1, 2, 3})))
        self.assertEqual([], lint(flat_trace("FIRST", {1})))
        self.assertEqual([], lint(flat_trace("NONE", set())))

    def test_flat_repeat_missing_page_header_fails(self):
        self.assertIn("RG-HDR-001",
                      rules(flat_trace("REPEAT", {1, 3})))

    def test_flat_first_repeated_header_fails(self):
        self.assertIn("RG-HDR-001",
                      rules(flat_trace("FIRST", {1, 2})))

    def test_flat_none_with_header_fails(self):
        self.assertIn("RG-HDR-001",
                      rules(flat_trace("NONE", {1})))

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

def hard_trace():
    """Clean trace carrying every hard-sample contract at once."""
    trace = clean_trace()
    els = trace["pages"][0]["elements"]
    for e in els:
        if e["role"] in ("COLUMN_HEADER", "DETAIL", "GROUP_TOTAL",
                         "GRAND_TOTAL"):
            e["borders"] = "ALL"
    els[2]["columnKey"] = "item"
    els[3]["columnKey"] = "amount"
    # Group header Thuế GTGT over Thuế suất + Tiền thuế GTGT,
    # children keep their own bordered header cells.
    els.insert(2, el("gh", "COLUMN_GROUP_HEADER", 24, "Thuế GTGT",
                     row="ghdr", x=300, w=227, borders="ALL",
                     columnGroupKey="vat"))
    els.insert(3, el("hvat1", "COLUMN_HEADER", 40, "Thuế suất",
                     row="hdr", x=300, w=100, borders="ALL",
                     columnKey="vatRate"))
    # amount header shrinks to the remaining child width
    els[5].update(x=400, w=127, columnKey="vatAmount")
    els[5]["text"] = "Tiền thuế GTGT"
    for e in els:
        if e["id"] == "note":
            e["y"] = 136
    els.insert(12, el("words", "AMOUNT_IN_WORDS", 120,
                      "Bằng chữ: Một triệu hai trăm sáu mươi "
                      "nghìn đồng"))
    els.insert(14, el("sig1", "SIGNATURE", 152, "Người lập biểu",
                      row="sig", x=0, w=175, h=40,
                      signatureColumn="preparer"))
    els.insert(15, el("sig2", "SIGNATURE", 152, "Kế toán trưởng",
                      row="sig", x=175, w=176, h=40,
                      signatureColumn="chiefAccountant"))
    els.insert(16, el("sig3", "SIGNATURE", 152, "Giám đốc",
                      row="sig", x=351, w=176, h=40,
                      signatureColumn="director"))
    trace.update(
        borderMode="CELL",
        columnGroups=[{"key": "vat", "label": "Thuế GTGT",
                       "childColumnKeys": ["vatRate", "vatAmount"]}],
        pageCarry=[{"page": 1, "cumulativeDetailTotal": "1260000"}],
        balances=[
            {"key": "111", "openingDebit": "1000000",
             "openingCredit": "0", "debit": "500000",
             "credit": "240000", "closingDebit": "1260000",
             "closingCredit": "0"},
            {"key": "131", "opening": "0", "increase": "1260000",
             "decrease": "0", "closing": "1260000"}],
        balanceSheet={"totalAssets": "1260000",
                      "totalLiabilities": "260000",
                      "totalEquity": "1000000"},
        crosstabs=[{"key": "sales-by-month",
                    "cells": [["100000", "110000"],
                              ["500000", "550000"]],
                    "rowTotals": ["210000", "1050000"],
                    "columnTotals": ["600000", "660000"],
                    "grandTotal": "1260000"}],
        aging={"buckets": [
                   {"key": "current", "amount": "1000000"},
                   {"key": "1-30", "amount": "200000"},
                   {"key": "31-60", "amount": "60000"},
                   {"key": "over-90", "amount": "0"}],
               "totalReceivable": "1260000"},
        amountInWords={
            "amount": "1260000",
            "words": "Một triệu hai trăm sáu mươi nghìn đồng"},
        codes=[{"id": "qr1", "kind": "QR",
                "decodedPayload": "invoiceNo=HD-001;taxCode="
                                  "0101234567;total=1260000",
                "expectedFields": {"invoiceNo": "HD-001",
                                   "taxCode": "0101234567",
                                   "total": "1260000"}}],
        signatureBlock={"columns": [
            {"key": "preparer"}, {"key": "chiefAccountant"},
            {"key": "director"}]},
        samples=[
            {"key": "hoa-don-ban-hang", "provenance": "DESIGNER",
             "claimsDesignerProof": True, "saveReloadPublish": True,
             "createdVia": "DESIGNER"},
            {"key": "s03b-so-cai", "provenance": "DESIGNER",
             "claimsDesignerProof": True, "saveReloadPublish": True,
             "createdVia": "DESIGNER"}],
    )
    return trace


class HardSampleGateTest(unittest.TestCase):
    def mutate(self, fn):
        trace = copy.deepcopy(hard_trace())
        fn(trace)
        return trace

    def test_hard_clean_all_engines_pass(self):
        for engine in ("FLATTEN", "NATIVE", "DYNAMICJASPER"):
            with self.subTest(engine=engine):
                t = hard_trace()
                t["engine"] = engine
                self.assertEqual([], lint(t))

    # RG-CAR-001
    def test_carried_forward_mismatch(self):
        t = multipage_trace("REPEAT")
        t["pageCarry"] = [
            {"page": 1, "cumulativeDetailTotal": "630000",
             "carriedForwardTotal": "630001"},
            {"page": 2, "broughtForwardTotal": "630000",
             "cumulativeDetailTotal": "1260000"}]
        self.assertIn("RG-CAR-001", rules(t))

    def test_brought_forward_mismatch_and_final_vs_oracle(self):
        t = multipage_trace("REPEAT")
        t["pageCarry"] = [
            {"page": 1, "cumulativeDetailTotal": "630000",
             "carriedForwardTotal": "630000"},
            {"page": 2, "broughtForwardTotal": "600000",
             "cumulativeDetailTotal": "1200000"}]
        self.assertIn("RG-CAR-001", rules(t))

    def test_carry_row_without_contract(self):
        def fn(t):
            del t["pageCarry"]
            t["pages"][0]["elements"].append(
                el("carry", "CARRY_FORWARD", 104, "Cộng chuyển trang",
                   row="carry", x=0, w=300, borders="ALL"))
        self.assertIn("RG-CAR-001", rules(self.mutate(fn)))

    # RG-BAL-001
    def test_ledger_closing_mismatch(self):
        t = self.mutate(lambda t: t["balances"][0]
                        .update(closingDebit="1260001"))
        self.assertIn("RG-BAL-001", rules(t))

    def test_signed_balance_and_b01_unbalanced(self):
        t = self.mutate(lambda t: t["balances"][1]
                        .update(closing="1259999"))
        self.assertIn("RG-BAL-001", rules(t))
        t = self.mutate(lambda t: t["balanceSheet"]
                        .update(totalEquity="999999"))
        self.assertIn("RG-BAL-001", rules(t))

    # RG-XTB-001
    def test_crosstab_margins_mismatch(self):
        t = self.mutate(lambda t: t["crosstabs"][0]
                        .update(grandTotal="1260001"))
        self.assertIn("RG-XTB-001", rules(t))

    def test_crosstab_cell_swapped_behind_margins(self):
        def fn(t):
            t["crosstabs"][0]["cells"] = [["110000", "100000"],
                                          ["500000", "550000"]]
        self.assertIn("RG-XTB-001", rules(self.mutate(fn)))

    # RG-AGE-001
    def test_aging_buckets_not_total(self):
        t = self.mutate(lambda t: t["aging"]["buckets"][0]
                        .update(amount="999999"))
        self.assertIn("RG-AGE-001", rules(t))

    def test_aging_negative_bucket(self):
        def fn(t):
            t["aging"]["buckets"][3]["amount"] = "-60000"
            t["aging"]["buckets"][0]["amount"] = "1060000"
        self.assertIn("RG-AGE-001", rules(self.mutate(fn)))

    # RG-AMW-001
    def test_amount_words_wrong(self):
        t = self.mutate(lambda t: t["amountInWords"].update(
            words="Một triệu hai trăm năm mươi nghìn đồng"))
        self.assertIn("RG-AMW-001", rules(t))

    def test_amount_words_amount_not_grand_total(self):
        t = self.mutate(lambda t: t["amountInWords"].update(
            amount="210000",
            words="Hai trăm mười nghìn đồng"))
        self.assertIn("RG-AMW-001", rules(t))

    def test_amount_words_variants_ok(self):
        for amount, words in (
                ("0", "Không đồng"),
                ("1005", "Một ngàn không trăm linh năm đồng chẵn"),
                ("21024", "Hai mươi mốt ngàn không trăm hai mươi "
                          "tư đồng"),
                ("1000000000", "Một tỷ đồng")):
            with self.subTest(amount=amount):
                t = self.mutate(lambda t, a=amount, w=words: (
                    t.update(oracleGrandTotal=a),
                    t["amountInWords"].update(amount=a, words=w)))
                self.assertNotIn("RG-AMW-001", rules(t))

    # RG-QR-001
    def test_qr_payload_field_mismatch(self):
        t = self.mutate(lambda t: t["codes"][0].update(
            decodedPayload="invoiceNo=HD-001;taxCode=0101234567;"
                           "total=1260001"))
        self.assertIn("RG-QR-001", rules(t))

    def test_qr_undecodable(self):
        t = self.mutate(lambda t: t["codes"][0]
                        .update(decodedPayload=None))
        self.assertIn("RG-QR-001", rules(t))

    # RG-SGN-001
    def test_signature_missing_column(self):
        def fn(t):
            t["pages"][0]["elements"] = [
                e for e in t["pages"][0]["elements"]
                if e["id"] != "sig2"]
        self.assertIn("RG-SGN-001", rules(self.mutate(fn)))

    def test_signature_before_total(self):
        def fn(t):
            for e in t["pages"][0]["elements"]:
                if e["role"] == "SIGNATURE":
                    e["y"] = 60
        self.assertIn("RG-SGN-001", rules(self.mutate(fn)))

    def test_signature_overlaps_footer(self):
        def fn(t):
            for e in t["pages"][0]["elements"]:
                if e["role"] == "SIGNATURE":
                    e["y"] = 760
        self.assertIn("RG-SGN-001", rules(self.mutate(fn)))

    # RG-BRD-001
    def test_detail_cell_missing_border(self):
        def fn(t):
            for e in t["pages"][0]["elements"]:
                if e["id"] == "d2":
                    e["borders"] = ["top", "bottom"]
        self.assertIn("RG-BRD-001", rules(self.mutate(fn)))

    def test_group_swallows_child_border(self):
        # Tiền thuế GTGT child header loses its own border under
        # the Thuế GTGT group header.
        def fn(t):
            for e in t["pages"][0]["elements"]:
                if e.get("columnKey") == "vatAmount":
                    del e["borders"]
        self.assertIn("RG-BRD-001", rules(self.mutate(fn)))

    def test_group_swallows_child_column(self):
        def fn(t):
            t["pages"][0]["elements"] = [
                e for e in t["pages"][0]["elements"]
                if e.get("columnKey") != "vatRate"]
        self.assertIn("RG-BRD-001", rules(self.mutate(fn)))

    # RG-PRV-001
    def test_fixture_sample_claims_designer(self):
        t = self.mutate(lambda t: t["samples"][1]
                        .update(provenance="FIXTURE"))
        self.assertIn("RG-PRV-001", rules(t))

    def test_api_created_sample_claims_designer(self):
        t = self.mutate(lambda t: t["samples"][0]
                        .update(createdVia="API"))
        self.assertIn("RG-PRV-001", rules(t))

    def test_designer_sample_without_save_reload_publish(self):
        t = self.mutate(lambda t: t["samples"][0]
                        .update(saveReloadPublish=False))
        self.assertIn("RG-PRV-001", rules(t))

    def test_sample_without_provenance(self):
        t = self.mutate(lambda t: t["samples"][0]
                        .pop("provenance"))
        self.assertIn("RG-PRV-001", rules(t))


    # RG-JRX-001 native default / flatten fallback-only
    def test_native_jrxml_without_table_component(self):
        t = self.mutate(lambda t: t.update(
            engine="NATIVE",
            jrxml={"engine": "NATIVE", "tags": ["jasperReport"]}))
        self.assertIn("RG-JRX-001", rules(t))

    def test_absent_engine_jrxml_means_native(self):
        t = self.mutate(lambda t: (t.pop("engine", None),
                                   t.update(jrxml={"tags": []})))
        self.assertIn("RG-JRX-001", rules(t))

    def test_silent_flatten_jrxml_fails(self):
        t = self.mutate(lambda t: t.update(
            engine="FLATTEN",
            jrxml={"engine": "FLATTEN", "tags": ["jasperReport"]}))
        self.assertIn("RG-JRX-001", rules(t))

    def test_explicit_flatten_fallback_and_native_table_pass(self):
        t = self.mutate(lambda t: t.update(
            engine="FLATTEN",
            jrxml={"engine": "FLATTEN", "explicitFallback": True,
                   "tags": ["jasperReport"]}))
        self.assertNotIn("RG-JRX-001", rules(t))
        t = self.mutate(lambda t: t.update(
            engine="NATIVE",
            jrxml={"engine": "NATIVE",
                   "tags": ["dataset", "datasetRun",
                            "componentElement", "table"]}))
        self.assertNotIn("RG-JRX-001", rules(t))


NATIVE_TAGS = ["dataset", "datasetRun", "componentElement", "table"]


def jrxml_trace(jrxml, engine="NATIVE"):
    trace = clean_trace(engine)
    trace["jrxml"] = jrxml
    return trace


class JrxmlNativeCountSpanPrintWhenTest(unittest.TestCase):
    """RG-JRX-001 mở rộng (slice A): count>=1, multiple tables,
    printWhen/rowSpan/colSpan authored phải sống qua lowering."""

    def test_count_zero_fails_despite_tags(self):
        t = jrxml_trace({"engine": "NATIVE", "tags": NATIVE_TAGS,
                         "tableComponentCount": 0})
        self.assertIn("RG-JRX-001", rules(t))

    def test_count_one_and_multiple_tables_pass(self):
        for count in (1, 2, 3):
            with self.subTest(count=count):
                t = jrxml_trace({
                    "engine": "NATIVE", "tags": NATIVE_TAGS,
                    "tableComponentCount": count,
                    "expectedTableComponentCount": count,
                    "datasetCount": count,
                    "datasetRunCount": count})
                self.assertNotIn("RG-JRX-001", rules(t))

    def test_multiple_tables_collapsed_to_one_fails(self):
        # 2 bảng authored, JRXML chỉ 1 component: bảng thứ hai mất.
        t = jrxml_trace({"engine": "NATIVE", "tags": NATIVE_TAGS,
                         "tableComponentCount": 1,
                         "expectedTableComponentCount": 2})
        self.assertIn("RG-JRX-001", rules(t))

    def test_extra_table_component_fails(self):
        t = jrxml_trace({"engine": "NATIVE", "tags": NATIVE_TAGS,
                         "tableComponentCount": 2,
                         "expectedTableComponentCount": 1})
        self.assertIn("RG-JRX-001", rules(t))

    def test_expected_without_actual_count_fails_closed(self):
        t = jrxml_trace({"engine": "NATIVE", "tags": NATIVE_TAGS,
                         "expectedTableComponentCount": 2})
        self.assertIn("RG-JRX-001", rules(t))

    def test_malformed_counts_fail_closed(self):
        for bad in ("2", 1.5, -1, True, None):
            with self.subTest(bad=bad):
                t = jrxml_trace({"engine": "NATIVE",
                                 "tags": NATIVE_TAGS,
                                 "tableComponentCount": bad})
                self.assertIn("RG-JRX-001", rules(t))

    def test_count_sources_must_agree(self):
        t = jrxml_trace({"engine": "NATIVE", "tags": NATIVE_TAGS,
                         "tableComponentCount": 2,
                         "tableComponents": [{"key": "lines"}]})
        self.assertIn("RG-JRX-001", rules(t))
        t = jrxml_trace({"engine": "NATIVE", "tags": NATIVE_TAGS,
                         "tableComponents": [{"key": "a"},
                                             {"key": "b"}],
                         "expectedTableCount": 2})
        self.assertNotIn("RG-JRX-001", rules(t))

    def test_tables_sharing_one_dataset_run_fails(self):
        t = jrxml_trace({"engine": "NATIVE", "tags": NATIVE_TAGS,
                         "tableComponentCount": 2,
                         "expectedTableComponentCount": 2,
                         "datasetRunCount": 1})
        self.assertIn("RG-JRX-001", rules(t))

    def test_unknown_engine_fails_closed(self):
        t = jrxml_trace({"engine": "NATVE", "tags": NATIVE_TAGS,
                         "tableComponentCount": 1})
        self.assertIn("RG-JRX-001", rules(t))

    def test_flatten_with_native_component_is_mislabelled(self):
        t = jrxml_trace({"engine": "FLATTEN",
                         "explicitFallback": True,
                         "tags": NATIVE_TAGS,
                         "tableComponentCount": 1},
                        engine="FLATTEN")
        self.assertIn("RG-JRX-001", rules(t))

    def test_printwhen_table_and_group_survive(self):
        owners = [{"owner": "table:lines", "scope": "TABLE"},
                  {"owner": "group:byCustomer", "scope": "GROUP"}]
        t = jrxml_trace({"engine": "NATIVE", "tags": NATIVE_TAGS,
                         "tableComponentCount": 1,
                         "printWhen": owners,
                         "expectedPrintWhen": owners})
        self.assertNotIn("RG-JRX-001", rules(t))

    def test_printwhen_dropped_or_invented_fails(self):
        expected = ["table:lines", "group:byCustomer"]
        t = jrxml_trace({"engine": "NATIVE", "tags": NATIVE_TAGS,
                         "tableComponentCount": 1,
                         "printWhen": ["table:lines"],
                         "expectedPrintWhen": expected})
        self.assertIn("RG-JRX-001", rules(t))
        # Guard nội bộ bị liệt kê như authored = invented.
        t = jrxml_trace({"engine": "NATIVE", "tags": NATIVE_TAGS,
                         "tableComponentCount": 1,
                         "printWhen": expected + ["guard:totalRows"],
                         "expectedPrintWhen": expected})
        self.assertIn("RG-JRX-001", rules(t))
        # Expected khai mà actual vắng hẳn section = dropped.
        t = jrxml_trace({"engine": "NATIVE", "tags": NATIVE_TAGS,
                         "tableComponentCount": 1,
                         "expectedPrintWhen": expected})
        self.assertIn("RG-JRX-001", rules(t))

    def test_rowspan_static_survives_and_mutations_fail(self):
        base = {"engine": "NATIVE", "tags": NATIVE_TAGS,
                "tableComponentCount": 1,
                "expectedRowSpan": {"detail:customer": 3}}
        t = jrxml_trace({**base, "rowSpan": {"detail:customer": 3}})
        self.assertNotIn("RG-JRX-001", rules(t))
        for actual in ({"detail:customer": 2},
                       {"detail:customer": 1}, {}, None):
            with self.subTest(actual=actual):
                jrxml = dict(base)
                if actual is not None:
                    jrxml["rowSpan"] = actual
                self.assertIn("RG-JRX-001",
                              rules(jrxml_trace(jrxml)))
        # Span bịa thêm ở owner khác.
        t = jrxml_trace({**base, "rowSpan": {"detail:customer": 3,
                                             "detail:item": 2}})
        self.assertIn("RG-JRX-001", rules(t))

    def test_colspan_detail_wrapper_survives_and_mutations_fail(self):
        base = {"engine": "NATIVE", "tags": NATIVE_TAGS,
                "tableComponentCount": 1,
                "expectedColSpan": [
                    {"owner": "detail:note", "colSpan": 2}]}
        t = jrxml_trace({**base, "colSpans": [
            {"owner": "detail:note", "colSpan": 2}]})
        self.assertNotIn("RG-JRX-001", rules(t))
        t = jrxml_trace({**base, "colSpan": {"detail:note": 1}})
        self.assertIn("RG-JRX-001", rules(t))

    def test_malformed_spans_fail_closed(self):
        for field, bad in (("rowSpan", {"detail:x": 0}),
                           ("rowSpan", {"detail:x": "3"}),
                           ("colSpan", [{"colSpan": 2}]),
                           ("printWhen", [{"scope": "TABLE"}]),
                           ("printWhen", "table:lines")):
            with self.subTest(field=field, bad=bad):
                t = jrxml_trace({"engine": "NATIVE",
                                 "tags": NATIVE_TAGS,
                                 "tableComponentCount": 1,
                                 field: bad})
                self.assertIn("RG-JRX-001", rules(t))

    def test_span_one_is_no_span_not_a_finding(self):
        # JRXML ghi rowSpan="1" mọi cell: adapter liệt kê cũng
        # không được thành finding khi không có expected span.
        t = jrxml_trace({"engine": "NATIVE", "tags": NATIVE_TAGS,
                         "tableComponentCount": 1,
                         "rowSpan": {"detail:a": 1, "detail:b": 1},
                         "colSpan": {"detail:a": 1}})
        self.assertNotIn("RG-JRX-001", rules(t))

    def test_flatten_fallback_still_keeps_semantics(self):
        # Fallback tường minh không được nuốt printWhen/span.
        t = jrxml_trace({"engine": "FLATTEN",
                         "explicitFallback": True,
                         "tags": ["jasperReport"],
                         "tableComponentCount": 0,
                         "printWhen": [],
                         "expectedPrintWhen": ["table:lines"],
                         "rowSpan": {},
                         "expectedRowSpan": {"detail:customer": 3}},
                        engine="FLATTEN")
        self.assertIn("RG-JRX-001", rules(t))

    def test_dynamicjasper_no_native_count_but_spans_checked(self):
        t = jrxml_trace({"engine": "DYNAMICJASPER",
                         "tags": ["jasperReport"]},
                        engine="DYNAMICJASPER")
        self.assertNotIn("RG-JRX-001", rules(t))
        t = jrxml_trace({"engine": "DYNAMICJASPER",
                         "tags": ["jasperReport"],
                         "colSpan": {},
                         "expectedColSpan": {"detail:note": 2}},
                        engine="DYNAMICJASPER")
        self.assertIn("RG-JRX-001", rules(t))


class S8S11OrphanParityGateTest(unittest.TestCase):
    """Seeded S8-S10 defects: orphan, header on summary-only
    page, Pageless differential, NONE pageless header."""

    def test_group_header_orphan_at_page_bottom(self):
        t = copy.deepcopy(clean_trace())
        t["pages"].append({"number": 2, "heightPt": 800, "elements": [
            el("d9", "DETAIL", 40, "row", row="r9", x=0, w=300),
            el("master2", "MASTER_BLOCK", 700, "Khach KH-B", h=16),
            el("pf2", "PAGE_FOOTER", 784, "Trang 2", h=16),
        ]})
        self.assertIn("RG-ORD-004", rules(t))

    def test_group_total_orphan_at_page_top(self):
        t = copy.deepcopy(clean_trace())
        t["pages"].append({"number": 2, "heightPt": 800, "elements": [
            el("gt9", "GROUP_TOTAL", 40, "Cong", row="gt9",
               x=0, w=300),
            el("pf2", "PAGE_FOOTER", 784, "Trang 2", h=16),
        ]})
        self.assertIn("RG-ORD-004", rules(t))

    def test_header_repeated_on_summary_only_page(self):
        t = copy.deepcopy(clean_trace())
        t["pages"].append({"number": 2, "heightPt": 800, "elements": [
            el("h9", "COLUMN_HEADER", 40, "Ten hang", row="hdr9",
               x=0, w=300),
            el("grand9", "GRAND_TOTAL", 56, "TONG", row="grand9",
               x=0, w=300),
            el("pf2", "PAGE_FOOTER", 784, "Trang 2", h=16),
        ]})
        self.assertIn("RG-HDR-002", rules(t))

    def test_grand_total_alone_on_closing_page_is_clean(self):
        t = copy.deepcopy(clean_trace())
        t["pages"].append({"number": 2, "heightPt": 800, "elements": [
            el("grand9", "GRAND_TOTAL", 40, "TONG", row="grand9",
               x=0, w=300),
            el("pf2", "PAGE_FOOTER", 784, "Trang 2", h=16),
        ]})
        self.assertNotIn("RG-HDR-002", rules(t))
        self.assertNotIn("RG-ORD-004", rules(t))

    def test_qa28_b1_repeat_header_label_replaced_by_glyph(self):
        # QA28-B-1: REPEAT page 2 header row exists but the
        # sorted columns' labels became the U+E001 sort glyph.
        t = copy.deepcopy(clean_trace())
        t["columns"][0]["label"] = "Mã KH"
        t["columns"][1]["label"] = "Thành tiền"
        t["pages"].append({"number": 2, "heightPt": 800, "elements": [
            el("h9", "COLUMN_HEADER", 40, "\ue001", row="hdr9",
               x=0, w=300),
            el("h10", "COLUMN_HEADER", 40, "Thành tiền",
               row="hdr9", x=300, w=227, valueType="MONEY"),
            el("d9", "DETAIL", 56, "row", row="r9", x=0, w=300),
            el("pf2", "PAGE_FOOTER", 784, "Trang 2", h=16),
        ]})
        self.assertIn("RG-HDR-001", rules(t))

    def test_qa28_b1_repeat_header_labels_complete_is_clean(self):
        t = copy.deepcopy(clean_trace())
        t["columns"][0]["label"] = "Tên hàng"
        t["columns"][1]["label"] = "Thành tiền"
        t["pages"].append({"number": 2, "heightPt": 800, "elements": [
            el("h9", "COLUMN_HEADER", 40, "Tên hàng", row="hdr9",
               x=0, w=300),
            el("h10", "COLUMN_HEADER", 40, "Thành tiền",
               row="hdr9", x=300, w=227, valueType="MONEY"),
            el("d9", "DETAIL", 56, "row", row="r9", x=0, w=300),
            el("pf2", "PAGE_FOOTER", 784, "Trang 2", h=16),
        ]})
        self.assertNotIn("RG-HDR-001", rules(t))

    def test_qa28_b2_summary_label_orphaned_alone(self):
        # QA28-B-2: grand total value ends page 1, the authored
        # SUMMARY "Tổng cộng" label strands alone on page 2.
        t = copy.deepcopy(clean_trace())
        t["pages"].append({"number": 2, "heightPt": 800, "elements": [
            el("sum9", "SUMMARY", 40, "Tổng cộng", row="sum9",
               x=300, w=227),
            el("pf2", "PAGE_FOOTER", 784, "Trang 2", h=16),
        ]})
        self.assertIn("RG-ORD-004", rules(t))

    def test_qa28_c4_silent_export_failure(self):
        t = copy.deepcopy(clean_trace())
        t["exports"] = [{"format": "PDF", "attempted": True,
                         "downloaded": False, "errorMessage": ""}]
        self.assertIn("RG-EXP-001", rules(t))
        t["exports"][0]["errorMessage"] = (
            "Điều kiện in không hợp lệ")
        self.assertNotIn("RG-EXP-001", rules(t))

    def test_qa28_c3_chart_missing_from_pdf(self):
        t = copy.deepcopy(clean_trace())
        t["charts"] = [{"key": "chart2", "title": "QA-CHART",
                        "inPageless": True, "pdfImages": 0}]
        self.assertIn("RG-CHT-001", rules(t))
        t["charts"][0]["pdfImages"] = 1
        self.assertNotIn("RG-CHT-001", rules(t))

    def test_pageless_differential_divergence(self):
        t = copy.deepcopy(clean_trace())
        t["parity"] = {
            "pdfRowIds": ["r1", "r2"],
            "pagelessRowIds": ["r2", "r1"],
            "pdfCrosstabColumns": ["0-30", "31-60", ">90"],
            "pagelessCrosstabColumns": [">90", "0-30", "31-60"],
            "printWhenHiddenPdf": ["note"],
            "printWhenHiddenPageless": [],
            "pdfTotal": "987653461680111.61",
            "pagelessTotal": "987653461680111.6",
            "headerMode": "NONE", "pagelessHeaderCount": 0,
        }
        self.assertIn("RG-PAR-003", rules(t))

    def test_pageless_differential_match_is_clean(self):
        t = copy.deepcopy(clean_trace())
        t["parity"] = {
            "pdfRowIds": ["r1", "r2"],
            "pagelessRowIds": ["r1", "r2"],
            "pdfTotal": "100.00", "pagelessTotal": "100",
            "headerMode": "NONE", "pagelessHeaderCount": 1,
        }
        self.assertNotIn("RG-PAR-003", rules(t))



def two_table_trace(engine="NATIVE", fmt="PDF", mode_b="REPEAT"):
    """Clean 2-table trace: A detail p1, B detail p2 (+p3 when the
    format paginates and B repeats). Global lists are the union."""
    trace = clean_trace(engine)
    trace["format"] = fmt
    trace["expectedRowIds"] = ["a1", "a2", "b1", "b2"]
    trace["renderedRowIds"] = ["a1", "a2", "b1", "b2"]
    trace["tables"] = [
        {"key": "A", "headerMode": "REPEAT",
         "expectedRowIds": ["a1", "a2"],
         "renderedRowIds": ["a1", "a2"],
         "expectedPrintWhen": [{"owner": "detail",
                                "expression": "$F{qty} > 0"}],
         "printWhen": [{"owner": "detail",
                        "expression": "$F{qty} > 0"}],
         "expectedRowSpan": {"detail:customer": 2},
         "rowSpan": {"detail:customer": 2}},
        {"key": "B", "headerMode": mode_b,
         "expectedRowIds": ["b1", "b2"],
         "renderedRowIds": ["b1", "b2"],
         "expectedColSpan": {"detail:note": 2},
         "colSpan": {"detail:note": 2}}]
    paginated = fmt in ("PDF", "DOCX")
    pages = [
        {"number": 1, "heightPt": 800, "elements": [
            el("ph", "PAGE_HEADER", 0, "CT", h=16),
            el("ha", "COLUMN_HEADER", 40, "A", row="hdrA", w=527,
               tableId="A"),
            el("da1", "DETAIL", 56, "a1", row="ra1", w=527,
               tableId="A", logicalRowId="ra1"),
            el("da2", "DETAIL", 72, "a2", row="ra2", w=527,
               tableId="A", logicalRowId="ra2"),
            el("pf", "PAGE_FOOTER", 784, "1", h=16)]},
        {"number": 2, "heightPt": 800, "elements": [
            el("ph2", "PAGE_HEADER", 0, "CT", h=16),
            el("db1", "DETAIL", 56, "b1", row="rb1", w=527,
               tableId="B", logicalRowId="rb1"),
            el("pf2", "PAGE_FOOTER", 784, "2", h=16)]}]
    if mode_b != "NONE":
        pages[1]["elements"].insert(
            1, el("hb", "COLUMN_HEADER", 40, "B", row="hdrB", w=527,
                  tableId="B"))
    if paginated:
        page3 = {"number": 3, "heightPt": 800, "elements": [
            el("db2", "DETAIL", 56, "b2", row="rb2", w=527,
               tableId="B", logicalRowId="rb2")]}
        if mode_b == "REPEAT":
            page3["elements"].insert(
                0, el("hb3", "COLUMN_HEADER", 40, "B", row="hdrB3",
                      w=527, tableId="B"))
        pages.append(page3)
    else:
        pages[1]["elements"].insert(
            3 if mode_b != "NONE" else 2,
            el("db2", "DETAIL", 72, "b2", row="rb2", w=527,
               tableId="B", logicalRowId="rb2"))
    if fmt == "PAGELESS":
        els = [el("ph", "PAGE_HEADER", 0, "CT", h=16),
               el("ha", "COLUMN_HEADER", 40, "A", row="hdrA", w=527,
                  tableId="A"),
               el("da1", "DETAIL", 56, "a1", row="ra1", w=527,
                  tableId="A", logicalRowId="ra1"),
               el("da2", "DETAIL", 72, "a2", row="ra2", w=527,
                  tableId="A", logicalRowId="ra2")]
        y = 88
        if mode_b != "NONE":
            els.append(el("hb", "COLUMN_HEADER", y, "B", row="hdrB",
                          w=527, tableId="B")); y += 16
        els += [el("db1", "DETAIL", y, "b1", row="rb1", w=527,
                   tableId="B", logicalRowId="rb1"),
                el("db2", "DETAIL", y + 16, "b2", row="rb2", w=527,
                   tableId="B", logicalRowId="rb2"),
                el("pf", "PAGE_FOOTER", 784, "1", h=16)]
        pages = [{"number": 1, "heightPt": 800, "elements": els}]
    trace["pages"] = pages
    trace["jrxml"] = {
        "engine": engine, "tags": NATIVE_TAGS,
        "tableComponentCount": 2, "expectedTableComponentCount": 2,
        "datasetCount": 2, "datasetRunCount": 2,
        "expectedPrintWhen": [{"owner": "A/detail",
                               "expression": "$F{qty} > 0"}],
        "printWhen": [{"owner": "A/detail",
                       "expression": "$F{qty} > 0"}],
        "expectedRowSpan": {"A/detail:customer": 2},
        "rowSpan": {"A/detail:customer": 2}}
    if engine == "FLATTEN":
        trace["jrxml"].update(explicitFallback=True, tags=[],
                              tableComponentCount=0)
        trace["jrxml"].pop("datasetCount")
        trace["jrxml"].pop("datasetRunCount")
    return trace


class PerTableGateTest(unittest.TestCase):
    """RG-TBL-001 (S17): per-table row-id/span/printWhen/role-page.

    Seeded from the S17 probe: 11/12 of these mutations passed the
    global-only gate green at 6c8a9d0e."""

    def mutate(self, fn, **kw):
        trace = two_table_trace(**kw)
        fn(trace)
        return trace

    def test_clean_two_tables_all_engines_formats_modes(self):
        ran = 0
        for engine in ("FLATTEN", "NATIVE", "DYNAMICJASPER"):
            for fmt in ("PDF", "XLSX", "DOCX", "PAGELESS"):
                for mode_b in ("REPEAT", "FIRST", "NONE"):
                    with self.subTest(engine=engine, fmt=fmt,
                                      mode_b=mode_b):
                        trace = two_table_trace(engine, fmt, mode_b)
                        if fmt in ("XLSX", "PAGELESS") \
                                and mode_b == "NONE":
                            pass  # zero headers is legal for NONE
                        self.assertEqual([], lint(trace))
                        ran += 1
        self.assertEqual(36, ran)  # pairwise/3-wise clean denominator

    def test_row_bleed_global_unchanged(self):
        def fn(t):
            t["tables"][0]["renderedRowIds"] = ["a1", "b1"]
            t["tables"][1]["renderedRowIds"] = ["a2", "b2"]
        self.assertIn("RG-TBL-001", rules(self.mutate(fn)))

    def test_wrong_table_header_repeat(self):
        def fn(t):
            t["pages"][1]["elements"][1]["tableId"] = "A"
        self.assertIn("RG-TBL-001", rules(self.mutate(fn)))

    def test_printwhen_expression_inverted_owner_kept(self):
        def fn(t):
            t["jrxml"]["printWhen"][0]["expression"] = "$F{qty} <= 0"
        self.assertIn("RG-JRX-001", rules(self.mutate(fn)))
        def fn2(t):
            t["tables"][0]["printWhen"][0]["expression"] = "false"
        self.assertIn("RG-TBL-001", rules(self.mutate(fn2)))

    def test_unqualified_span_owner_multi_table(self):
        def fn(t):
            t["jrxml"]["expectedRowSpan"] = {"detail:customer": 2}
            t["jrxml"]["rowSpan"] = {"detail:customer": 2}
        self.assertIn("RG-TBL-001", rules(self.mutate(fn)))

    def test_second_table_lost(self):
        def fn(t):
            t["tables"] = t["tables"][:1]
            t["pages"] = t["pages"][:1]
            t["expectedRowIds"] = t["renderedRowIds"] = ["a1", "a2"]
        self.assertIn("RG-TBL-001", rules(self.mutate(fn)))

    def test_multi_table_count_without_tables_oracle(self):
        trace = jrxml_trace({"engine": "NATIVE", "tags": NATIVE_TAGS,
                             "tableComponentCount": 2,
                             "expectedTableComponentCount": 2,
                             "datasetCount": 2, "datasetRunCount": 2})
        self.assertIn("RG-TBL-001", rules(trace))

    def test_total_before_own_table_detail(self):
        def fn(t):
            t["pages"][0]["elements"].insert(
                4, el("gtb", "GROUP_TOTAL", 88, "Cộng B", row="gtB",
                      w=527, tableId="B", groupKey="B"))
        self.assertIn("RG-TBL-001", rules(self.mutate(fn)))

    def test_rowid_collision_across_tables(self):
        def fn(t):
            t["pages"][1]["elements"][2].update(rowId="ra1",
                                                logicalRowId="ra1")
        self.assertIn("RG-TBL-001", rules(self.mutate(fn)))

    def test_per_table_first_repeats(self):
        trace = two_table_trace(mode_b="FIRST")
        trace["pages"][2]["elements"].insert(
            0, el("hb3", "COLUMN_HEADER", 40, "B", row="hdrB3",
                  w=527, tableId="B"))
        self.assertIn("RG-TBL-001", rules(trace))

    def test_unknown_and_missing_table_id(self):
        def fn(t):
            t["pages"][1]["elements"][2]["tableId"] = "C"
        self.assertIn("RG-TBL-001", rules(self.mutate(fn)))
        def fn2(t):
            del t["pages"][1]["elements"][2]["tableId"]
        self.assertIn("RG-TBL-001", rules(self.mutate(fn2)))

    def test_duplicate_table_key_and_duplicate_owner(self):
        def fn(t):
            t["tables"][1]["key"] = "A"
        self.assertIn("RG-TBL-001", rules(self.mutate(fn)))
        def fn2(t):
            t["jrxml"]["printWhen"] = ["A/detail", "A/detail"]
            t["jrxml"]["expectedPrintWhen"] = ["A/detail"]
        self.assertIn("RG-JRX-001", rules(self.mutate(fn2)))

    def test_per_table_span_dropped_or_invented(self):
        def fn(t):
            t["tables"][0]["rowSpan"] = {"detail:customer": 1}
        self.assertIn("RG-TBL-001", rules(self.mutate(fn)))
        def fn2(t):
            t["tables"][1]["colSpan"] = {"detail:note": 2,
                                         "detail:x": 3}
        self.assertIn("RG-TBL-001", rules(self.mutate(fn2)))

    def test_detail_after_grand_total_own_table(self):
        def fn(t):
            t["pages"][0]["elements"].append(
                el("ga", "GRAND_TOTAL", 88, "Tổng A", row="gA",
                   w=527, tableId="A"))
            t["pages"][1]["elements"].append(
                el("da3", "DETAIL", 72, "a3", row="ra3", w=527,
                   tableId="A", logicalRowId="ra3"))
        self.assertIn("RG-TBL-001", rules(self.mutate(fn)))

    def test_threewise_mutation_matrix(self):
        """3-wise high-risk: format x headerMode(B) x mutation class.
        Denominator 3x3x3=27, every cell must be caught."""
        def bleed(t):
            t["tables"][1]["renderedRowIds"] = ["a1", "b2"]
            t["tables"][0]["renderedRowIds"] = ["b1", "a2"]
        def wrong_header(t):
            for page in t["pages"]:
                for e in page["elements"]:
                    if e.get("tableId") == "B" and \
                            e["role"] == "COLUMN_HEADER":
                        e["tableId"] = "A"
                        return
            # NONE: inventing B's header is the defect instead.
            t["pages"][0]["elements"].insert(
                1, el("hbX", "COLUMN_HEADER", 200, "B", row="hdrBX",
                      w=527, tableId="B"))
        def early_total(t):
            t["pages"][0]["elements"].insert(
                4, el("gtb", "GROUP_TOTAL", 88, "Cộng B", row="gtB",
                      w=527, tableId="B", groupKey="B"))
        ran = caught = 0
        for fmt in ("PDF", "XLSX", "PAGELESS"):
            for mode_b in ("REPEAT", "FIRST", "NONE"):
                for mutation in (bleed, wrong_header, early_total):
                    trace = two_table_trace(fmt=fmt, mode_b=mode_b)
                    mutation(trace)
                    ran += 1
                    if "RG-TBL-001" in rules(trace):
                        caught += 1
                    else:
                        self.fail(f"false green fmt={fmt} "
                                  f"mode={mode_b} {mutation.__name__}")
        self.assertEqual((27, 27), (ran, caught))

if __name__ == "__main__":
    unittest.main()


class S4S7StructureTest(unittest.TestCase):
    """Seeded S4-S7: span drop, multi-table parity, subreport
    binding, stale engine stamp, merge placeholder coalesce."""

    def rules(self, trace):
        return {f.rule for f in lint(trace)}

    def test_span_dropped_column_fails(self):
        t = clean_trace()
        t["authoredSpans"] = [{"owner": "detail:item",
                               "colSpan": 2, "renderedColSpan": 1,
                               "coveredColumnsRendered": False}]
        self.assertIn("RG-SPN-001", self.rules(t))

    def test_multi_table_format_parity(self):
        t = clean_trace()
        t["tables"] = [
            {"key": "t1", "expectedRowIds": ["a", "b"],
             "formatRowIds": {"PDF": ["a", "b"],
                              "XLSX": ["a", "b"],
                              "DOCX": ["a", "b"],
                              "PAGELESS": ["a", "b"]},
             "oracleTotal": "300",
             "formatTotals": {"PDF": "300", "XLSX": "300",
                              "DOCX": "300", "PAGELESS": "300"}},
            {"key": "t2", "expectedRowIds": ["a", "b"],
             "formatRowIds": {"PDF": ["a", "b"], "XLSX": ["a"],
                              "DOCX": ["a", "b"],
                              "PAGELESS": ["a"]},
             "oracleTotal": "300",
             "formatTotals": {"PDF": "300", "XLSX": "100"}}]
        self.assertIn("RG-DAT-003", self.rules(t))

    def test_subreport_empty_binding_and_double_page(self):
        t = clean_trace()
        t["subreports"] = [{"key": "child",
                            "expectedRowIds": ["a", "b"],
                            "renderedRowIds": [],
                            "oracleTotal": "300",
                            "renderedTotal": "0",
                            "pageNumberSequences": 2}]
        self.assertIn("RG-SUB-001", self.rules(t))

    def test_stale_native_stamp_fails(self):
        t = clean_trace()
        t["engineStamp"] = {
            "savedEngine": "NATIVE",
            "nativeUnsupportedReasons": ["MERGE_ROWS_GROUP"]}
        self.assertIn("RG-ENG-001", self.rules(t))
        t["engineStamp"]["savedEngine"] = "FLATTEN"
        self.assertNotIn("RG-ENG-001", self.rules(t))

    def test_merge_placeholder_coalesce(self):
        t = clean_trace()
        t["mergePlaceholders"] = {"anchors": 4,
                                  "expectedAnchors": 1}
        self.assertIn("RG-MRG-001", self.rules(t))

    def test_s4s7_clean_sections_pass(self):
        t = clean_trace()
        t["authoredSpans"] = [{"owner": "footerLabel",
                               "colSpan": 2, "renderedColSpan": 2,
                               "coveredColumnsRendered": True}]
        # S17 RG-TBL-001: a declared tables[] must carry the
        # per-table oracle (rendered ids = global union) and
        # every table cell must be attributed via tableId.
        row_ids = list(t["expectedRowIds"])
        t["tables"] = [{"key": "t1", "headerMode": "REPEAT",
                        "expectedRowIds": row_ids,
                        "renderedRowIds": list(row_ids),
                        "formatRowIds": {"PDF": list(row_ids)},
                        "oracleTotal": "1",
                        "formatTotals": {"PDF": "1"}}]
        for page in t["pages"]:
            for element in page["elements"]:
                if element["role"] in (
                        "COLUMN_HEADER", "DETAIL", "GROUP_TOTAL",
                        "GRAND_TOTAL"):
                    element["tableId"] = "t1"
        t["subreports"] = [{"key": "child",
                            "expectedRowIds": ["a"],
                            "renderedRowIds": ["a"],
                            "oracleTotal": "1",
                            "renderedTotal": "1",
                            "pageNumberSequences": 1}]
        t["engineStamp"] = {"savedEngine": "FLATTEN",
                            "nativeUnsupportedReasons":
                                ["MERGE_ROWS_GROUP"]}
        t["mergePlaceholders"] = {"anchors": 1,
                                  "expectedAnchors": 1}
        self.assertEqual([], lint(t))
