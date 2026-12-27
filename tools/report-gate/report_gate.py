#!/usr/bin/env python3
"""Deterministic Report Gate linter.

Input is a normalized render trace (JSON), produced by an adapter from
JasperPrint/Pageless/XLSX/DOCX. The linter intentionally knows nothing
about JasperReports, DynamicJasper, or the designer internals: every
engine must emit the same trace contract and pass the same invariants.
"""
from __future__ import annotations

import argparse
import json
import re
import sys
from dataclasses import asdict, dataclass
from decimal import Decimal, InvalidOperation
from pathlib import Path
from typing import Any, Iterable

EPS = 0.75  # pt tolerance for exporter rounding
ELLIPSIS = ("...", "…")
FORMULA_PREFIXES = ("=", "+", "-", "@", "\t=", "\r=")
NUMERIC_TYPES = {"NUMBER", "MONEY", "DATE", "DATETIME"}
TABLE_CELL_ROLES = {"COLUMN_HEADER", "DETAIL", "GROUP_TOTAL",
                    "GRAND_TOTAL", "SUMMARY"}
FOOTER_CELL_ROLES = {"GROUP_TOTAL", "GRAND_TOTAL", "SUMMARY"}
BORDER_EDGES = ("top", "right", "bottom", "left")
BORDER_PRESETS = {"GRID", "HORIZONTAL", "OUTER", "NONE"}
ORACLE_PROVENANCES = {"FIXTURE", "HANDWRITTEN", "API", "ORACLE",
                      "ORACLE_FIXTURE", "SEEDED"}
DESIGNER_EVIDENCE_FIELDS = ("chromiumDesignerCreate",
                            "chromiumDesignerConfigure",
                            "saveReload", "publish", "pageless")


@dataclass(frozen=True)
class Finding:
    rule: str
    severity: str
    message: str
    page: int | None = None
    element: str | None = None


def dec(value: Any) -> Decimal | None:
    if value is None:
        return None
    try:
        return Decimal(str(value).replace(",", ""))
    except (InvalidOperation, ValueError):
        return None


def elements(trace: dict[str, Any]) -> Iterable[tuple[int, dict[str, Any]]]:
    for page in trace.get("pages", []):
        for el in page.get("elements", []):
            yield int(page.get("number", 0)), el


def bbox(el: dict[str, Any]) -> tuple[float, float, float, float]:
    return (float(el.get("x", 0)), float(el.get("y", 0)),
            float(el.get("width", 0)), float(el.get("height", 0)))


def overlaps(a: dict[str, Any], b: dict[str, Any]) -> bool:
    ax, ay, aw, ah = bbox(a)
    bx, by, bw, bh = bbox(b)
    return (min(ax + aw, bx + bw) - max(ax, bx) > EPS and
            min(ay + ah, by + bh) - max(ay, by) > EPS)


def check_row_geometry(trace: dict[str, Any], out: list[Finding]) -> None:
    """RG-GEO-001/002: one logical row = one height, shared column edges."""
    rows: dict[str, list[tuple[int, dict[str, Any]]]] = {}
    for page_no, el in elements(trace):
        if el.get("rowId"):
            rows.setdefault(str(el["rowId"]), []).append((page_no, el))
    for row_id, cells in rows.items():
        heights = [bbox(el)[3] for _, el in cells]
        ys = [bbox(el)[1] for _, el in cells]
        if max(heights) - min(heights) > EPS or max(ys) - min(ys) > EPS:
            out.append(Finding(
                "RG-GEO-001", "major",
                f"Row {row_id} cells do not share one y/height: "
                f"y={ys} height={heights}", cells[0][0], row_id))
        ordered = sorted(cells, key=lambda item: bbox(item[1])[0])
        for (_, left), (_, right) in zip(ordered, ordered[1:]):
            lx, _, lw, _ = bbox(left)
            rx, _, _, _ = bbox(right)
            # A declared gap is legal; an undeclared drift is not.
            gap = float(right.get("gapBeforePt", 0) or 0)
            if abs((lx + lw + gap) - rx) > EPS:
                out.append(Finding(
                    "RG-GEO-002", "major",
                    f"Row {row_id} column edge drift between "
                    f"{left.get('id')} and {right.get('id')}: "
                    f"expected x={lx + lw + gap:.2f}, actual {rx:.2f}",
                    cells[0][0], row_id))


def check_overlap(trace: dict[str, Any], out: list[Finding]) -> None:
    """RG-GEO-003: visible elements never overlap unless declared layer."""
    for page in trace.get("pages", []):
        els = [e for e in page.get("elements", [])
               if e.get("visible", True) and not e.get("layer")]
        for i, a in enumerate(els):
            for b in els[i + 1:]:
                if a.get("rowId") and a.get("rowId") == b.get("rowId"):
                    continue
                if overlaps(a, b):
                    out.append(Finding(
                        "RG-GEO-003", "major",
                        f"Elements {a.get('id')} and {b.get('id')} overlap",
                        int(page.get("number", 0)), str(a.get("id"))))


ROLE_ORDER = {
    "PAGE_HEADER": 0, "TITLE": 1, "MASTER_BLOCK": 2,
    "COLUMN_HEADER": 3, "DETAIL": 4, "GROUP_TOTAL": 5,
    "GRAND_TOTAL": 6, "GROUP_NOTE": 7, "SUMMARY": 8,
    "PAGE_FOOTER": 9,
}


def check_order_and_boundaries(trace: dict[str, Any],
                               out: list[Finding]) -> None:
    """RG-ORD-001/002/003.

    Flow order per group: master block -> column header -> detail ->
    group total (Cộng) -> grand total -> note (Ghi chú). Page
    header/footer live only at page boundaries and never split a table.
    """
    for page in trace.get("pages", []):
        page_no = int(page.get("number", 0))
        height = float(page.get("heightPt", 0) or 0)
        els = sorted((e for e in page.get("elements", [])
                      if e.get("role") in ROLE_ORDER),
                     key=lambda e: (bbox(e)[1], bbox(e)[0]))
        # Order is checked inside one group scope; a new master block
        # legitimately restarts the sequence on the same page.
        scope: list[dict[str, Any]] = []

        def flush(items: list[dict[str, Any]]) -> None:
            ranks = [ROLE_ORDER[e["role"]] for e in items
                     if e["role"] not in ("PAGE_HEADER", "PAGE_FOOTER")]
            if ranks != sorted(ranks):
                out.append(Finding(
                    "RG-ORD-001", "major",
                    "Flow order broken; expected master -> column header "
                    "-> detail -> Cộng -> Tổng cộng -> Ghi chú, got "
                    + " -> ".join(e["role"] for e in items), page_no))

        for el in els:
            if el["role"] == "MASTER_BLOCK" and scope:
                flush(scope)
                scope = []
            scope.append(el)
            x, y, w, h = bbox(el)
            # Boundary zone, not the paper edge: real reports carry
            # page margins, so header/footer sit inside the margin
            # band (<=72pt from the edge), never mid-page.
            if el["role"] == "PAGE_HEADER" and y > 72:
                out.append(Finding(
                    "RG-ORD-002", "major",
                    "Page header is not at the top page boundary",
                    page_no, str(el.get("id"))))
            if (el["role"] == "PAGE_FOOTER" and height
                    and (y + h) < height - 72):
                out.append(Finding(
                    "RG-ORD-002", "major",
                    "Page footer is not at the bottom page boundary",
                    page_no, str(el.get("id"))))
        flush(scope)

    # Duplicate grand total / duplicate group total for one group.
    totals = [el for _, el in elements(trace)
              if el.get("role") in ("GROUP_TOTAL", "GRAND_TOTAL")]
    grand = [e for e in totals if e["role"] == "GRAND_TOTAL"]
    grand_rows = {str(e.get("rowId") or e.get("id")) for e in grand}
    if len(grand_rows) > 1:
        out.append(Finding(
            "RG-ORD-003", "major",
            f"Grand total rendered {len(grand_rows)} times"))
    seen_groups: set[str] = set()
    for el in totals:
        if el["role"] == "GROUP_TOTAL" and el.get("groupKey"):
            key = str(el["groupKey"])
            if key in seen_groups:
                out.append(Finding(
                    "RG-ORD-003", "major",
                    f"Group total duplicated for group {key}",
                    element=str(el.get("id"))))
            seen_groups.add(key)
    groups = trace.get("groups", [])
    if len(groups) == 1 and grand and any(
            e["role"] == "GROUP_TOTAL" for e in totals):
        out.append(Finding(
            "RG-ORD-003", "major",
            "Single group renders both Cộng and Tổng cộng for the "
            "same scope (duplicate total semantics)"))


def check_merge(trace: dict[str, Any], out: list[Finding]) -> None:
    """RG-MRG-001/002: merge anchor carries data; continuation labelled."""
    for page_no, el in elements(trace):
        if el.get("mergeAnchor"):
            text = str(el.get("text", "")).strip()
            if not text:
                out.append(Finding(
                    "RG-MRG-001", "major",
                    "Merged cell anchor is empty; first merged cell must "
                    "carry the group value or an explicit placeholder",
                    page_no, str(el.get("id"))))
        if el.get("mergeContinuation"):
            text = str(el.get("text", ""))
            if "(tiếp)" not in text and trace.get("format") == "PDF":
                out.append(Finding(
                    "RG-MRG-002", "major",
                    "Merged cell continued across a page without a "
                    "(tiếp) continuation label",
                    page_no, str(el.get("id"))))


def check_text_and_width(trace: dict[str, Any],
                         out: list[Finding]) -> None:
    """RG-TXT-001/002 + RG-WID-001.

    Number/money/date cells never ellipsis, clip, or lose their tail.
    The width solver funds money from sparse text and reports
    CONTENT_UNDERFUNDED instead of silently truncating.
    """
    for page_no, el in elements(trace):
        text = str(el.get("text", ""))
        kind = str(el.get("valueType", "")).upper()
        if kind in NUMERIC_TYPES and any(e in text for e in ELLIPSIS):
            out.append(Finding(
                "RG-TXT-001", "major",
                f"{kind} cell truncated with ellipsis: {text!r}",
                page_no, str(el.get("id"))))
        if kind in NUMERIC_TYPES and el.get("wrapMode") in (
                "ELLIPSIS", "CLIP"):
            out.append(Finding(
                "RG-TXT-001", "major",
                f"{kind} column configured wrapMode={el['wrapMode']}",
                page_no, str(el.get("id"))))
        sentinel = el.get("sentinel")
        if sentinel and str(sentinel) not in text:
            out.append(Finding(
                "RG-TXT-002", "major",
                f"Cell lost its tail; sentinel {sentinel!r} absent "
                f"from {text!r}", page_no, str(el.get("id"))))
        if el.get("clipped"):
            out.append(Finding(
                "RG-TXT-002", "major",
                f"Element clipped: {text[:60]!r}",
                page_no, str(el.get("id"))))
    for warning in trace.get("solverWarnings", []):
        if warning.get("code") == "CONTENT_UNDERFUNDED" and not warning.get(
                "acknowledged"):
            out.append(Finding(
                "RG-WID-001", "major",
                "Width solver underfunded a column without an "
                "acknowledged designer warning: "
                + str(warning.get("column"))))
    usable = dec(trace.get("usableWidthPt"))
    solved = dec(trace.get("solvedWidthPt"))
    if usable is not None and solved is not None and solved > usable:
        out.append(Finding(
            "RG-WID-001", "major",
            f"Solved table width {solved}pt exceeds usable {usable}pt"))


def check_rows_and_totals(trace: dict[str, Any],
                          out: list[Finding]) -> None:
    """RG-DAT-001/002: no lost/duplicated/reordered rows; totals exact."""
    expected = [str(r) for r in trace.get("expectedRowIds", [])]
    actual = [str(r) for r in trace.get("renderedRowIds", [])]
    if expected and actual != expected:
        missing = [r for r in expected if r not in actual]
        extra = [r for r in actual if r not in expected]
        dupes = sorted({r for r in actual if actual.count(r) > 1})
        out.append(Finding(
            "RG-DAT-001", "critical",
            f"Rendered rows differ from oracle: missing={missing[:5]} "
            f"extra={extra[:5]} duplicates={dupes[:5]} "
            f"orderMatches={actual == expected}"))
    oracle_total = dec(trace.get("oracleGrandTotal"))
    for fmt, total in (trace.get("formatTotals") or {}).items():
        value = dec(total)
        if oracle_total is not None and value != oracle_total:
            out.append(Finding(
                "RG-DAT-002", "critical",
                f"{fmt} grand total {value} != oracle {oracle_total}"))
    for group in trace.get("groups", []):
        want, got = dec(group.get("oracleTotal")), dec(
            group.get("renderedTotal"))
        if want is not None and got != want:
            out.append(Finding(
                "RG-DAT-002", "critical",
                f"Group {group.get('key')} total {got} != oracle {want}"))


def check_provenance_and_anchor(trace: dict[str, Any],
                                out: list[Finding]) -> None:
    """RG-DES-001 + RG-VIS-001.

    A hand-written fixture never proves the designer path. The visual
    anchor is a contract: master/invoice block above the column
    header, one continuous bordered table, page footer at boundary.
    """
    proof = trace.get("proof") or {}
    provenance = str(proof.get("provenance") or "").upper()
    claims = bool(proof.get("claimsDesignerProof"))
    # Fixture/API/hand-written artifacts are oracle evidence only:
    # they must say so explicitly and never claim the designer path.
    if provenance in ORACLE_PROVENANCES:
        if claims:
            out.append(Finding(
                "RG-DES-001", "major",
                f"Provenance {provenance} is oracle-only and cannot "
                "claim designer proof"))
        if str(proof.get("label") or "").upper() != "ORACLE_ONLY":
            out.append(Finding(
                "RG-DES-001", "major",
                f"Provenance {provenance} must be labelled "
                "ORACLE_ONLY (fixture/API proof is not designer "
                "proof)"))
    if claims and provenance != "DESIGNER":
        out.append(Finding(
            "RG-DES-001", "major",
            "Artifact claims designer proof but provenance is "
            f"{proof.get('provenance')!r}, not DESIGNER"))
    if claims or provenance == "DESIGNER":
        # Designer proof = the whole path was driven in Chromium:
        # create + configure in the designer, save -> reload ->
        # publish, Pageless render and export. A lone legacy
        # saveReloadPublish flag is not evidence.
        evidence = proof.get("evidence") or {}
        missing = [field for field in DESIGNER_EVIDENCE_FIELDS
                   if not evidence.get(field)]
        if str(evidence.get("browser") or "") != "Chromium":
            missing.append("browser=Chromium")
        formats = [str(f).upper() for f in
                   evidence.get("exportFormats") or []]
        if not formats:
            missing.append("exportFormats")
        if missing:
            out.append(Finding(
                "RG-DES-001", "major",
                "Designer proof lacks evidence fields: "
                + ", ".join(sorted(set(missing)))
                + " (required: Chromium designer create/configure, "
                "save-reload, publish, Pageless, export)"))
    anchor = trace.get("visualAnchor") or {}
    for key, label in (
            ("masterAboveColumnHeader", "master block above column header"),
            ("continuousTableBorder", "one continuous bordered table"),
            ("headerDistinct", "distinct column header")):
        if anchor.get(key) is False:
            out.append(Finding(
                "RG-VIS-001", "major",
                f"Visual anchor violated: {label}"))


def check_security(trace: dict[str, Any], out: list[Finding]) -> None:
    """RG-SEC-001..004: masking, formula injection, RBAC, tenant."""
    raw_secrets = [str(s) for s in trace.get("maskedRawValues", []) if s]
    for page_no, el in elements(trace):
        text = str(el.get("text", ""))
        for secret in raw_secrets:
            if secret in text:
                out.append(Finding(
                    "RG-SEC-001", "critical",
                    "Masked raw value leaked into rendered output",
                    page_no, str(el.get("id"))))
        if trace.get("format") in ("XLSX", "CSV") and text.startswith(
                FORMULA_PREFIXES) and el.get("cellType") == "TEXT":
            out.append(Finding(
                "RG-SEC-002", "critical",
                f"Spreadsheet formula injection not neutralised: "
                f"{text[:40]!r}", page_no, str(el.get("id"))))
    access = trace.get("access") or {}
    if access.get("exportWithoutPermission") == "ALLOWED":
        out.append(Finding(
            "RG-SEC-003", "critical",
            "EXPORT allowed without permission (EXPORT must differ "
            "from READ and fail closed)"))
    if access.get("crossTenant") == "ALLOWED":
        out.append(Finding(
            "RG-SEC-004", "critical",
            "Cross-tenant report access allowed"))
    if access.get("sampleDataExport") == "ALLOWED":
        out.append(Finding(
            "RG-SEC-003", "critical",
            "Sample-data definition exported as a real report"))


def check_table_invariants(trace: dict[str, Any],
                           out: list[Finding]) -> None:
    """RG-ROW-001 + RG-TXT-003/004 + RG-WID-002.

    A logical table row (header included) is never split/cut across
    pages; long cell content expands the column or wraps at word
    boundaries ("hợp đồng" -> "hợp"/"đồng", never "hợp đồ"/"ng");
    a single long token needs an explicit tokenPolicy; number/money
    columns are funded first by expanding, never ellipsis/clip.
    Uniform row height itself is RG-GEO-001.
    """
    pages_of: dict[str, set[int]] = {}
    for page_no, el in elements(trace):
        logical = el.get("logicalRowId")
        if logical and not el.get("mergeContinuation") \
                and el.get("role") != "COLUMN_HEADER":
            pages_of.setdefault(str(logical), set()).add(page_no)
        if el.get("splitAcrossPages") or int(
                el.get("rowFragment", 1) or 1) > 1:
            out.append(Finding(
                "RG-ROW-001", "major",
                "Table row split/cut across pages: "
                + str(el.get("logicalRowId") or el.get("id")),
                page_no, str(el.get("id"))))
        lines = [str(x) for x in el.get("lines", [])]
        source = str(el.get("sourceText", ""))
        policy = el.get("tokenPolicy")
        if el.get("longToken") and policy not in (
                "EXPAND_COLUMN", "SCALE_FONT", "BREAK_TOKEN"):
            out.append(Finding(
                "RG-TXT-004", "major",
                "Long token without explicit tokenPolicy "
                "(EXPAND_COLUMN|SCALE_FONT|BREAK_TOKEN): "
                + source[:60], page_no, str(el.get("id"))))
        if len(lines) > 1 and source:
            joined = "".join(lines).replace(" ", "")
            if joined != source.replace(" ", "").replace("\n", ""):
                out.append(Finding(
                    "RG-TXT-003", "major",
                    "Wrapped lines do not reconstruct source text: "
                    + repr(lines)[:80], page_no, str(el.get("id"))))
            elif policy != "BREAK_TOKEN":
                # A boundary inside a word: previous line ends and
                # next line starts alphanumeric while the source has
                # no whitespace at that junction.
                pos = 0
                flat = source.replace("\n", " ")
                for line in lines[:-1]:
                    idx = flat.find(line.strip(), pos)
                    if idx < 0:
                        break
                    end = idx + len(line.strip())
                    pos = end
                    if (end < len(flat) and not flat[end].isspace()
                            and line.strip()
                            and line.strip()[-1].isalnum()
                            and flat[end].isalnum()):
                        out.append(Finding(
                            "RG-TXT-003", "major",
                            "Text wrapped inside a word: "
                            + repr(lines)[:80],
                            page_no, str(el.get("id"))))
                        break
    for logical, pages in pages_of.items():
        if len(pages) > 1:
            out.append(Finding(
                "RG-ROW-001", "major",
                f"Logical row {logical} rendered on pages "
                f"{sorted(pages)} (row break across pages)"))
    columns = trace.get("columns", [])
    numeric_under = [c for c in columns
                     if str(c.get("valueType", "")).upper()
                     in NUMERIC_TYPES
                     and float(c.get("requiredWidthPt", 0) or 0)
                     > float(c.get("solvedWidthPt", 0) or 0) + EPS]
    for col in numeric_under:
        out.append(Finding(
            "RG-WID-002", "major",
            "Number/money column not expanded to required width "
            f"(priority over text): {col.get('key')} required="
            f"{col.get('requiredWidthPt')} solved="
            f"{col.get('solvedWidthPt')}"))
    if numeric_under and any(
            str(c.get("valueType", "")).upper() not in NUMERIC_TYPES
            and float(c.get("solvedWidthPt", 0) or 0)
            > float(c.get("authoredWidthPt", 0) or 0) + EPS
            for c in columns):
        out.append(Finding(
            "RG-WID-002", "major",
            "Text column expanded while a number/money column is "
            "underfunded (numeric expansion has priority)"))


def _edge_declared(el: dict[str, Any], edge: str) -> bool:
    borders = el.get("borders")
    return isinstance(borders, dict) and edge in borders


def _edge_present(el: dict[str, Any], edge: str) -> bool:
    """Own border on one edge: bool shorthand or {present,widthPt}."""
    borders = el.get("borders")
    if not isinstance(borders, dict) or edge not in borders:
        return False
    value = borders[edge]
    if isinstance(value, dict):
        if not value.get("present"):
            return False
        width = value.get("widthPt")
        return width is None or float(width) > 0
    return bool(value)


def _dividers(page: dict[str, Any]) -> list[dict[str, Any]]:
    """Free-standing divider segments (line/rectangle/frame edges an
    engine drew instead of cell pens), normalized to x/y/w/h."""
    out = [dict(d) for d in page.get("dividers", [])]
    for el in page.get("elements", []):
        if el.get("role") in ("DIVIDER", "LINE"):
            out.append(el)
    return out


def _segment_covers(page: dict[str, Any], vertical: bool, pos: float,
                    start: float, end: float) -> bool:
    for seg in _dividers(page):
        x, y, w, h = bbox(seg)
        if vertical and abs(x - pos) <= EPS and w <= 2 * EPS + 1:
            if y <= start + EPS and y + h >= end - EPS:
                return True
        if not vertical and abs(y - pos) <= EPS and h <= 2 * EPS + 1:
            if x <= start + EPS and x + w >= end - EPS:
                return True
    return False


def _effective_edge(page: dict[str, Any], el: dict[str, Any],
                    edge: str) -> bool:
    """Edge is drawn: own pen, or a divider segment on the geometry."""
    if _edge_present(el, edge):
        return True
    x, y, w, h = bbox(el)
    if edge == "left":
        return _segment_covers(page, True, x, y, y + h)
    if edge == "right":
        return _segment_covers(page, True, x + w, y, y + h)
    if edge == "top":
        return _segment_covers(page, False, y, x, x + w)
    return _segment_covers(page, False, y + h, x, x + w)


def _is_table_cell(el: dict[str, Any]) -> bool:
    if el.get("tableCell") is not None:
        return bool(el["tableCell"])
    return el.get("role") in TABLE_CELL_ROLES and bool(el.get("rowId"))


def _preset(trace: dict[str, Any], el: dict[str, Any]) -> str | None:
    raw = el.get("borderPreset") or (trace.get("table") or {}).get(
        "borderPreset")
    return str(raw).upper() if raw else None


def _expected_edges(preset: str, el: dict[str, Any], first: bool,
                    last: bool) -> dict[str, bool]:
    """Preset semantics, mirroring the designer's table style:
    GRID every edge; HORIZONTAL row rules only; OUTER perimeter
    only; NONE no borders. Header/footer rows close the table."""
    role = el.get("role")
    header_or_footer = role == "COLUMN_HEADER" or \
        role in FOOTER_CELL_ROLES
    if preset == "GRID":
        return {edge: True for edge in BORDER_EDGES}
    if preset == "HORIZONTAL":
        return {"top": header_or_footer, "bottom": True,
                "left": False, "right": False}
    if preset == "OUTER":
        return {"top": header_or_footer, "bottom": role != "DETAIL",
                "left": first, "right": last}
    return {edge: False for edge in BORDER_EDGES}


def _coverage(el: dict[str, Any]) -> tuple[int, int] | None:
    """Leaf-column coverage [start, end] inclusive, when declared."""
    start = el.get("columnStart", el.get("columnIndex"))
    if start is None:
        return None
    start = int(start)
    end = el.get("columnEnd")
    if end is None:
        end = start + int(el.get("colSpan", 1) or 1) - 1
    return start, int(end)


def _cell_name(el: dict[str, Any]) -> str:
    return str(el.get("text") or el.get("columnKey")
               or el.get("id") or "?")


def check_borders(trace: dict[str, Any], out: list[Finding]) -> None:
    """RG-BRD-001: every logical cell owns border + geometry.

    Header/detail/footer cells each declare borders per edge under
    the table preset; adjacent cells share a distinct vertical
    divider when the preset draws one (GRID). A columnGroup/span
    header swallows no child border: the divider is absent only
    inside the span itself, and present between the leaf cells
    below it. Merged XLSX/DOCX regions carry borders on every
    region cell, not only the anchor. Pageless/canvas traces are
    checked identically (one continuous page, no exemption).
    """
    table = trace.get("table") or {}
    active = bool(table.get("borderPreset")) or any(
        el.get("borders") is not None or el.get("tableCell")
        or el.get("mergedRegion") for _, el in elements(trace)) \
        or bool(trace.get("mergedRegions"))
    if not active:
        return  # legacy trace without border contract
    fmt = str(trace.get("format") or "").upper()
    if fmt in ("PAGELESS", "CANVAS") and len(
            trace.get("pages", [])) > 1:
        out.append(Finding(
            "RG-BRD-001", "major",
            f"{fmt} trace must be one continuous page, got "
            f"{len(trace.get('pages', []))} pages"))
    columns = table.get("columns") or []
    column_keys = [str(c.get("key") if isinstance(c, dict) else c)
                   for c in columns]
    for page in trace.get("pages", []):
        page_no = int(page.get("number", 0))
        rows: dict[str, list[dict[str, Any]]] = {}
        for el in page.get("elements", []):
            if _is_table_cell(el):
                rows.setdefault(str(el.get("rowId") or
                                    f"y{bbox(el)[1]}"), []).append(el)
        for row_id, cells in rows.items():
            cells.sort(key=lambda e: bbox(e)[0])
            for idx, el in enumerate(cells):
                preset = _preset(trace, el)
                x, y, w, h = bbox(el)
                if w <= 0 or h <= 0:
                    out.append(Finding(
                        "RG-BRD-001", "major",
                        f"Cell {_cell_name(el)!r} has no own "
                        f"geometry (width={w} height={h})",
                        page_no, str(el.get("id"))))
                if not isinstance(el.get("borders"), dict):
                    out.append(Finding(
                        "RG-BRD-001", "major",
                        f"Cell {_cell_name(el)!r} ({el.get('role')}) "
                        "declares no own borders per edge",
                        page_no, str(el.get("id"))))
                    continue
                missing_decl = [e for e in BORDER_EDGES
                                if not _edge_declared(el, e)]
                if missing_decl:
                    out.append(Finding(
                        "RG-BRD-001", "major",
                        f"Cell {_cell_name(el)!r} borders missing "
                        f"edge declaration(s): {missing_decl}",
                        page_no, str(el.get("id"))))
                if preset not in BORDER_PRESETS:
                    if preset is not None:
                        out.append(Finding(
                            "RG-BRD-001", "major",
                            f"Unknown borderPreset {preset!r}",
                            page_no, str(el.get("id"))))
                    continue
                expected = _expected_edges(
                    preset, el, idx == 0, idx == len(cells) - 1)
                for edge in BORDER_EDGES:
                    if expected[edge] and not _effective_edge(
                            page, el, edge):
                        out.append(Finding(
                            "RG-BRD-001", "major",
                            f"Cell {_cell_name(el)!r} "
                            f"({el.get('role')}) missing {edge} "
                            f"border under preset {preset}",
                            page_no, str(el.get("id"))))
                    # Unexpected vertical/NONE borders break preset
                    # semantics; a duplicated horizontal rule does
                    # not (engines may draw top instead of bottom).
                    if not expected[edge] and _edge_present(el, edge) \
                            and (edge in ("left", "right")
                                 or preset == "NONE"):
                        out.append(Finding(
                            "RG-BRD-001", "major",
                            f"Cell {_cell_name(el)!r} draws {edge} "
                            f"border forbidden by preset {preset}",
                            page_no, str(el.get("id"))))
                # Span: divider absent only inside the span.
                cov = _coverage(el)
                span = (cov[1] - cov[0] + 1) if cov else int(
                    el.get("colSpan", 1) or 1)
                if span > 1:
                    internal = el.get("internalDividers")
                    if internal is not None and (
                            len(internal) != span - 1
                            or any(internal)):
                        out.append(Finding(
                            "RG-BRD-001", "major",
                            f"Span cell {_cell_name(el)!r} declares "
                            "a divider inside the span; internal "
                            "dividers must be absent inside a span",
                            page_no, str(el.get("id"))))
                    for seg in _dividers(page):
                        sx, sy, sw, sh = bbox(seg)
                        if x + EPS < sx < x + w - EPS \
                                and sy <= y + EPS \
                                and sy + sh >= y + h - EPS:
                            out.append(Finding(
                                "RG-BRD-001", "major",
                                f"Divider segment inside span cell "
                                f"{_cell_name(el)!r} at x={sx}",
                                page_no, str(el.get("id"))))
                    # A leaf/detail cell may not swallow the leaf
                    # divider by spanning leaf columns, unless it
                    # is a declared merge. Footer labels may span.
                    leaf = el.get("headerLevel", 0) and int(
                        el["headerLevel"]) >= 1
                    if (leaf or el.get("role") == "DETAIL") \
                            and not el.get("mergeAnchor") \
                            and not el.get("mergedRegion"):
                        out.append(Finding(
                            "RG-BRD-001", "major",
                            f"Leaf cell {_cell_name(el)!r} spans "
                            f"{span} leaf columns and swallows the "
                            "leaf divider below the group span",
                            page_no, str(el.get("id"))))
            # Adjacent cells: one distinct vertical divider.
            for left, right in zip(cells, cells[1:]):
                lx, ly, lw, lh = bbox(left)
                rx, _, _, _ = bbox(right)
                if abs((lx + lw) - rx) > EPS:
                    continue  # declared gap; RG-GEO-002 owns drift
                preset = _preset(trace, left) or _preset(
                    trace, right)
                drawn = _edge_present(left, "right") or \
                    _edge_present(right, "left") or _segment_covers(
                        page, True, rx, ly, ly + lh)
                if preset == "GRID" and not drawn:
                    out.append(Finding(
                        "RG-BRD-001", "major",
                        "Missing vertical divider between "
                        f"{_cell_name(left)!r} | "
                        f"{_cell_name(right)!r} "
                        f"({left.get('role')} row {row_id})",
                        page_no, str(left.get("id"))))
                if preset in ("HORIZONTAL", "NONE", "OUTER") and drawn:
                    out.append(Finding(
                        "RG-BRD-001", "major",
                        "Vertical divider between "
                        f"{_cell_name(left)!r} | "
                        f"{_cell_name(right)!r} forbidden by "
                        f"preset {preset}",
                        page_no, str(left.get("id"))))
            # Leaf-column coverage: no gap, no double-cover.
            if column_keys and any(_coverage(c) for c in cells):
                covered: list[int] = []
                for el in cells:
                    cov = _coverage(el)
                    if cov is None:
                        out.append(Finding(
                            "RG-BRD-001", "major",
                            f"Cell {_cell_name(el)!r} declares no "
                            "leaf-column coverage",
                            page_no, str(el.get("id"))))
                    else:
                        covered.extend(range(cov[0], cov[1] + 1))
                if sorted(covered) != list(range(len(column_keys))):
                    out.append(Finding(
                        "RG-BRD-001", "major",
                        f"Row {row_id} leaf-column coverage "
                        f"{sorted(covered)} != columns "
                        f"{column_keys}; a span/group swallowed or "
                        "dropped a child cell",
                        page_no, row_id))
        _check_column_groups(trace, page, page_no, column_keys, out)
        _check_merged_regions(trace, page, page_no, out)


def _check_column_groups(trace: dict[str, Any],
                         page: dict[str, Any], page_no: int,
                         column_keys: list[str],
                         out: list[Finding]) -> None:
    groups = (trace.get("table") or {}).get("columnGroups") or []
    headers = [el for el in page.get("elements", [])
               if el.get("role") == "COLUMN_HEADER"]
    if not groups or not headers:
        return
    for group in groups:
        children = [str(c) for c in group.get("children", [])]
        span_cells = [el for el in headers
                      if el.get("columnGroupKey") == group.get("key")]
        if not span_cells:
            out.append(Finding(
                "RG-BRD-001", "major",
                f"columnGroup {group.get('key')!r} has no span "
                "header cell", page_no))
            continue
        if column_keys and all(c in column_keys for c in children):
            want = (column_keys.index(children[0]),
                    column_keys.index(children[-1]))
            for el in span_cells:
                if _coverage(el) != want:
                    out.append(Finding(
                        "RG-BRD-001", "major",
                        f"columnGroup {group.get('key')!r} span "
                        f"covers {_coverage(el)}, children cover "
                        f"{want}", page_no, str(el.get("id"))))
        # Children keep their own leaf header cells below the span.
        for child in children:
            leaf = [el for el in headers
                    if el.get("columnKey") == child
                    and not el.get("columnGroupKey")]
            if not leaf:
                out.append(Finding(
                    "RG-BRD-001", "major",
                    f"columnGroup {group.get('key')!r} swallowed "
                    f"leaf header cell {child!r}",
                    page_no))
            elif any((_coverage(el) or (0, 0))[1]
                     - (_coverage(el) or (0, 0))[0] > 0
                     for el in leaf):
                out.append(Finding(
                    "RG-BRD-001", "major",
                    f"Leaf header cell {child!r} spans leaf "
                    "columns under its columnGroup",
                    page_no, str(leaf[0].get("id"))))


def _check_merged_regions(trace: dict[str, Any],
                          page: dict[str, Any], page_no: int,
                          out: list[Finding]) -> None:
    regions = list(trace.get("mergedRegions") or [])
    for el in page.get("elements", []):
        if isinstance(el.get("mergedRegion"), dict):
            regions.append(el["mergedRegion"])
    preset = _preset(trace, {})
    for region in regions:
        rows = int(region.get("rowSpan", 1) or 1)
        cols = int(region.get("colSpan", 1) or 1)
        cells = region.get("cells") or []
        seen = {(int(c.get("row", -1)), int(c.get("col", -1)))
                for c in cells}
        want = {(r, c) for r in range(rows) for c in range(cols)}
        if seen != want:
            out.append(Finding(
                "RG-BRD-001", "major",
                f"Merged region {region.get('id')!r} declares "
                f"{len(cells)} cell(s) for a {rows}x{cols} region; "
                "every merged XLSX/DOCX cell must carry its own "
                "borders, not only the anchor", page_no))
            continue
        for cell in cells:
            r, c = int(cell["row"]), int(cell["col"])
            pseudo = {"role": "DETAIL", "borders":
                      cell.get("borders")}
            if not isinstance(cell.get("borders"), dict):
                out.append(Finding(
                    "RG-BRD-001", "major",
                    f"Merged region {region.get('id')!r} cell "
                    f"({r},{c}) declares no borders", page_no))
                continue
            if preset == "GRID":
                expected = {e: True for e in BORDER_EDGES}
            elif preset == "OUTER":
                expected = {"top": r == 0, "bottom": r == rows - 1,
                            "left": c == 0, "right": c == cols - 1}
            elif preset == "HORIZONTAL":
                expected = {"top": r == 0, "bottom": True,
                            "left": False, "right": False}
            elif preset == "NONE":
                expected = {e: False for e in BORDER_EDGES}
            else:
                continue
            for edge in BORDER_EDGES:
                if expected[edge] and not _edge_present(pseudo, edge):
                    out.append(Finding(
                        "RG-BRD-001", "major",
                        f"Merged region {region.get('id')!r} cell "
                        f"({r},{c}) missing {edge} border under "
                        f"preset {preset}", page_no))
                if not expected[edge] and _edge_present(pseudo, edge) \
                        and (edge in ("left", "right")
                             or preset == "NONE"):
                    out.append(Finding(
                        "RG-BRD-001", "major",
                        f"Merged region {region.get('id')!r} cell "
                        f"({r},{c}) draws {edge} border forbidden "
                        f"by preset {preset}", page_no))


def check_header_repeat(trace: dict[str, Any],
                        out: list[Finding]) -> None:
    """RG-HDR-001: flat (no data group) multi-page header modes.

    REPEAT: column header on every page carrying detail. FIRST:
    header on the first detail page only. NONE: no column header
    on any page. Grouped reports are out of scope here: group
    header repeat semantics belong to the group rules.
    """
    table = trace.get("table") or {}
    mode = str(table.get("headerMode") or "").upper()
    if not mode:
        return
    if mode not in ("REPEAT", "FIRST", "NONE"):
        out.append(Finding(
            "RG-HDR-001", "major",
            f"Unknown headerMode {mode!r} "
            "(REPEAT|FIRST|NONE)"))
        return
    if trace.get("groups") or table.get("grouped"):
        return
    detail_pages: list[tuple[int, bool]] = []
    for page in trace.get("pages", []):
        roles = [el.get("role") for el in page.get("elements", [])]
        if "DETAIL" in roles:
            detail_pages.append((int(page.get("number", 0)),
                                 "COLUMN_HEADER" in roles))
        elif mode == "NONE" and "COLUMN_HEADER" in roles:
            out.append(Finding(
                "RG-HDR-001", "major",
                "headerMode=NONE but a column header rendered",
                int(page.get("number", 0))))
    for idx, (page_no, has_header) in enumerate(detail_pages):
        if mode == "REPEAT" and not has_header:
            out.append(Finding(
                "RG-HDR-001", "major",
                "headerMode=REPEAT but page has detail without "
                "the column header", page_no))
        if mode == "FIRST" and idx == 0 and not has_header:
            out.append(Finding(
                "RG-HDR-001", "major",
                "headerMode=FIRST but the first detail page has "
                "no column header", page_no))
        if mode == "FIRST" and idx > 0 and has_header:
            out.append(Finding(
                "RG-HDR-001", "major",
                "headerMode=FIRST but the column header repeated "
                "on a later page", page_no))
        if mode == "NONE" and has_header:
            out.append(Finding(
                "RG-HDR-001", "major",
                "headerMode=NONE but a column header rendered",
                page_no))


CHECKS = (check_row_geometry, check_overlap, check_order_and_boundaries,
          check_merge, check_text_and_width, check_rows_and_totals,
          check_provenance_and_anchor, check_security,
          check_table_invariants, check_borders, check_header_repeat)


def lint(trace: dict[str, Any]) -> list[Finding]:
    findings: list[Finding] = []
    for check in CHECKS:
        check(trace, findings)
    return findings


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("trace", type=Path)
    parser.add_argument("--json", action="store_true")
    args = parser.parse_args(argv)
    trace = json.loads(args.trace.read_text(encoding="utf-8"))
    findings = lint(trace)
    if args.json:
        print(json.dumps([asdict(f) for f in findings],
                         ensure_ascii=False, indent=2))
    else:
        for f in findings:
            where = f" page={f.page}" if f.page else ""
            print(f"[{f.severity}] {f.rule}{where} {f.message}")
        print(f"Report Gate: {'FAIL' if findings else 'PASS'} "
              f"({len(findings)} finding(s), engine="
              f"{trace.get('engine', '?')}, format="
              f"{trace.get('format', '?')})")
    return 1 if findings else 0


if __name__ == "__main__":
    sys.exit(main())
