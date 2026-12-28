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
    text = str(value).strip()
    # Vietnamese print format 1.260.000 / 1.260.000,50: dot groups
    # thousands, comma is the decimal mark. Plain 1260000.50 and
    # 1,260,000 keep their existing meaning.
    if re.fullmatch(r"-?\d{1,3}(\.\d{3})+(,\d+)?", text):
        text = text.replace(".", "").replace(",", ".")
    else:
        text = text.replace(",", "")
    try:
        return Decimal(text)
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
    "COLUMN_HEADER": 3, "BROUGHT_FORWARD": 3.5, "DETAIL": 4,
    "CARRY_FORWARD": 4.5, "GROUP_TOTAL": 5,
    "GRAND_TOTAL": 6, "AMOUNT_IN_WORDS": 6.5, "GROUP_NOTE": 7,
    "SUMMARY": 8, "SIGNATURE": 8.5,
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
            new_table = el.get("tableId") and scope and any(
                e.get("tableId") and e["tableId"] != el["tableId"]
                for e in scope) and el["role"] in (
                    "MASTER_BLOCK", "COLUMN_HEADER", "TITLE")
            if scope and (el["role"] == "MASTER_BLOCK" or new_table):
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
    if borders == "ALL":
        return True
    if isinstance(borders, (list, tuple, set)):
        return edge in {str(b).lower() for b in borders}
    return isinstance(borders, dict) and edge in borders


def _edge_present(el: dict[str, Any], edge: str) -> bool:
    """Own border on one edge: bool shorthand or {present,widthPt}."""
    borders = el.get("borders")
    if borders == "ALL":
        return True
    if isinstance(borders, (list, tuple, set)):
        return edge in {str(b).lower() for b in borders}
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
                if el.get("borders") is None:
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
            if cell.get("borders") is None:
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
    if isinstance(trace.get("tables"), list) and trace["tables"]:
        return  # RG-TBL-001 checks header per table
    table = trace.get("table") or {}
    mode = str(table.get("headerMode")
               or trace.get("headerMode") or "").upper()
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

def check_header_mode(trace: dict[str, Any],
                      out: list[Finding]) -> None:
    """RG-HDR-001: multi-page table header repeat/first/none.

    REPEAT: every printed page carrying detail rows carries a
    column-header row (continuation pages repeat it at the top of
    the detail area; a new master block mid-page carries its own).
    FIRST: header only on the first page carrying detail.
    NONE: no column header anywhere. XLSX/Pageless are not
    paginated: exactly one header row for REPEAT/FIRST.
    A header row wedged between detail rows with no intervening
    master block / group total is a duplicate/break defect.
    Row loss/duplication at the break stays RG-DAT-001; a header
    row split across pages stays RG-ROW-001.
    """
    if isinstance(trace.get("tables"), list) and trace["tables"]:
        return  # RG-TBL-001 checks header per table
    mode = str(trace.get("headerMode")
               or (trace.get("table") or {}).get("headerMode")
               or "REPEAT").upper()
    if mode not in ("REPEAT", "FIRST", "NONE"):
        out.append(Finding("RG-HDR-001", "major",
                           f"Unknown headerMode {mode!r}"))
        return
    fmt = str(trace.get("format", "PDF")).upper()
    pages = sorted(trace.get("pages", []),
                   key=lambda pg: int(pg.get("number", 0)))
    detail_pages = []
    header_rows = []  # (page_no, row_key, y)
    for page in pages:
        page_no = int(page.get("number", 0))
        els = sorted(page.get("elements", []),
                     key=lambda e: (float(e.get("y", 0)),
                                    float(e.get("x", 0))))
        if any(e.get("role") == "DETAIL" for e in els):
            detail_pages.append(page_no)
        seen_detail = False
        pending_break = True  # header legal before first detail
        rows_seen = set()
        group_rows = {str(e.get("rowId") or e.get("id")) for e in els
                      if e.get("role") == "COLUMN_HEADER"
                      and e.get("columnGroupKey")}
        for e in els:
            role = e.get("role")
            if role == "COLUMN_HEADER" and not e.get("columnGroupKey"):
                key = str(e.get("rowId") or e.get("id"))
                if key in group_rows:
                    continue
                if key not in rows_seen:
                    rows_seen.add(key)
                    header_rows.append((page_no, key,
                                        float(e.get("y", 0))))
                    if seen_detail and not pending_break:
                        out.append(Finding(
                            "RG-HDR-001", "major",
                            "Column header duplicated between "
                            "detail rows (table break)",
                            page_no, key))
                pending_break = False
            elif role == "DETAIL":
                seen_detail = True
                pending_break = False
            elif role in ("MASTER_BLOCK", "GROUP_TOTAL",
                          "GRAND_TOTAL", "TITLE", "PAGE_HEADER"):
                pending_break = True
    # QA28-B-1: a repeated header row whose labels were
    # replaced by the interactive sort glyph (U+E001) still
    # counts as "header present" above. Header text must carry
    # the authored column labels on every REPEAT detail page
    # (FIRST: first detail page), and private-use glyphs never
    # belong in a header cell.
    expected_labels = [str(c["label"]) for c in
                       trace.get("columns", [])
                       if isinstance(c, dict) and c.get("label")]
    if not expected_labels and isinstance(
            trace.get("headerLabels"), list):
        expected_labels = [str(v) for v in trace["headerLabels"]]
    for page in pages:
        page_no = int(page.get("number", 0))
        header_texts = [str(e.get("text") or "")
                        for e in page.get("elements", [])
                        if e.get("role") == "COLUMN_HEADER"
                        and not e.get("columnGroupKey")]
        for text in header_texts:
            if any("\ue000" <= ch <= "\uf8ff" for ch in text):
                out.append(Finding(
                    "RG-HDR-001", "major",
                    "Column header label replaced by sort glyph "
                    f"{text!r} on page {page_no}", page_no))
        if not expected_labels or page_no not in detail_pages:
            continue
        if mode == "FIRST" and page_no != detail_pages[0]:
            continue
        if mode == "NONE":
            continue
        joined = " ".join(header_texts)
        for label in expected_labels:
            if label not in joined:
                out.append(Finding(
                    "RG-HDR-001", "major",
                    f"headerMode={mode} page {page_no} header "
                    f"missing label {label!r}", page_no))
    if not detail_pages:
        return
    header_pages = {pg for pg, _, _ in header_rows}
    if fmt in ("XLSX", "PAGELESS", "CSV"):
        # S10: NONE suppresses the repeated print header only;
        # unpaginated formats keep exactly one header row.
        if len(header_rows) != 1:
            out.append(Finding(
                "RG-HDR-001", "major",
                f"{fmt} headerMode={mode} must render exactly one "
                f"header row, found {len(header_rows)}"))
        return
    if mode == "NONE":
        if header_rows:
            out.append(Finding(
                "RG-HDR-001", "major",
                "headerMode=NONE but column header rendered on "
                f"page(s) {sorted(header_pages)}"))
        return
    first = detail_pages[0]
    if mode == "FIRST":
        if first not in header_pages:
            out.append(Finding(
                "RG-HDR-001", "major",
                "headerMode=FIRST but no column header on first "
                f"detail page {first}", first))
        extra = sorted(header_pages - {first})
        if extra:
            out.append(Finding(
                "RG-HDR-001", "major",
                "headerMode=FIRST but column header repeats on "
                f"page(s) {extra}", extra[0]))
    else:  # REPEAT
        for page_no in detail_pages:
            if page_no not in header_pages:
                out.append(Finding(
                    "RG-HDR-001", "major",
                    "headerMode=REPEAT but page with detail rows "
                    "has no repeated column header", page_no))


REGISTERED_FONTS = {"Report Sans", "DejaVu Sans", "DejaVu Serif",
                    "DejaVu Sans Condensed",
                    "DejaVu Serif Condensed",
                    "DejaVu Sans Mono", "Noto Emoji"}


def check_fonts(trace: dict[str, Any], out: list[Finding]) -> None:
    """RG-FNT-001: designer font must be registered, embedded and
    glyph-complete; silent fallback / missing glyph / tofu fails.
    Ellipsis caused by a wider font stays RG-TXT-001/002."""
    for font in trace.get("fonts", []):
        family = str(font.get("family", ""))
        if family not in REGISTERED_FONTS:
            out.append(Finding(
                "RG-FNT-001", "major",
                f"Unregistered font family {family!r} "
                "(silent fallback at print/export)"))
        if font.get("embedded") is False and \
                str(trace.get("format", "PDF")).upper() == "PDF":
            out.append(Finding(
                "RG-FNT-001", "major",
                f"Font {family!r} not embedded in PDF"))
        missing = font.get("missingGlyphs") or []
        if missing:
            out.append(Finding(
                "RG-FNT-001", "major",
                f"Font {family!r} missing glyphs: "
                f"{''.join(str(m) for m in missing)[:40]!r}"))
        if font.get("fallbackUsed"):
            out.append(Finding(
                "RG-FNT-001", "major",
                f"Font {family!r} fell back to "
                f"{font.get('fallbackUsed')!r} silently"))
    for page_no, el in elements(trace):
        family = el.get("fontFamily")
        if family and str(family) not in REGISTERED_FONTS:
            out.append(Finding(
                "RG-FNT-001", "major",
                f"Element font {family!r} not in registry",
                page_no, str(el.get("id"))))
        if "\ufffd" in str(el.get("text", "")):
            out.append(Finding(
                "RG-FNT-001", "major",
                "Replacement character (missing glyph) in output",
                page_no, str(el.get("id"))))


def _required_dec(entry: dict[str, Any], field: str, rule: str,
                  out: list[Finding], where: str) -> Decimal | None:
    value = dec(entry.get(field))
    if value is None:
        out.append(Finding(
            rule, "critical",
            f"{where}: missing/unparseable {field}="
            f"{entry.get(field)!r} (fail-closed, no silent skip)"))
    return value


def check_carried_forward(trace: dict[str, Any],
                          out: list[Finding]) -> None:
    """RG-CAR-001: Cộng chuyển trang / mang sang khớp luỹ kế.

    pageCarry[] per printed page: cumulativeDetailTotal is the
    running detail sum up to and including that page;
    carriedForwardTotal (Cộng chuyển sang trang sau, every page but
    the last) must equal it, broughtForwardTotal (Cộng trang trước
    chuyển sang, every page but the first) must equal the previous
    page's carried/cumulative, and the final cumulative must equal
    the oracle grand total. A CARRY_FORWARD/BROUGHT_FORWARD element
    without the pageCarry contract fails closed.
    """
    carry = trace.get("pageCarry")
    roles = {str(el.get("role")) for _, el in elements(trace)}
    if carry is None:
        if roles & {"CARRY_FORWARD", "BROUGHT_FORWARD"}:
            out.append(Finding(
                "RG-CAR-001", "critical",
                "Carry-forward row rendered but trace has no "
                "pageCarry contract to verify it against"))
        return
    entries = sorted(carry, key=lambda e: int(e.get("page", 0)))
    prev_cumulative: Decimal | None = None
    for i, entry in enumerate(entries):
        page_no = int(entry.get("page", 0))
        where = f"pageCarry page {page_no}"
        cumulative = _required_dec(entry, "cumulativeDetailTotal",
                                   "RG-CAR-001", out, where)
        if i > 0:
            brought = _required_dec(entry, "broughtForwardTotal",
                                    "RG-CAR-001", out, where)
            if (brought is not None and prev_cumulative is not None
                    and brought != prev_cumulative):
                out.append(Finding(
                    "RG-CAR-001", "critical",
                    f"{where}: brought-forward {brought} != previous "
                    f"page cumulative {prev_cumulative}", page_no))
        if i < len(entries) - 1:
            carried = _required_dec(entry, "carriedForwardTotal",
                                    "RG-CAR-001", out, where)
            if (carried is not None and cumulative is not None
                    and carried != cumulative):
                out.append(Finding(
                    "RG-CAR-001", "critical",
                    f"{where}: carried-forward {carried} != page "
                    f"cumulative {cumulative}", page_no))
        elif entry.get("carriedForwardTotal") is not None and \
                cumulative is not None and \
                dec(entry["carriedForwardTotal"]) != cumulative:
            out.append(Finding(
                "RG-CAR-001", "critical",
                f"{where}: last page carries forward "
                f"{entry['carriedForwardTotal']} != cumulative "
                f"{cumulative}", page_no))
        prev_cumulative = cumulative
    oracle = dec(trace.get("oracleGrandTotal"))
    if entries and oracle is not None \
            and prev_cumulative is not None \
            and prev_cumulative != oracle:
        out.append(Finding(
            "RG-CAR-001", "critical",
            f"Final cumulative {prev_cumulative} != oracle grand "
            f"total {oracle}"))


def check_balances(trace: dict[str, Any], out: list[Finding]) -> None:
    """RG-BAL-001: số dư đầu + phát sinh = số dư cuối; B01 cân đối.

    balances[] entries are either signed {opening, increase,
    decrease, closing} or ledger debit/credit {openingDebit,
    openingCredit, debit, credit, closingDebit, closingCredit}
    (S03b sổ cái: closing net = opening net + debit - credit).
    balanceSheet {totalAssets, totalLiabilities, totalEquity} must
    balance: assets = liabilities + equity (B01-DN).
    """
    for entry in trace.get("balances", []):
        where = f"balance {entry.get('key') or entry.get('account')}"
        if any(k in entry for k in ("openingDebit", "debit",
                                    "closingDebit")):
            vals = {f: _required_dec(entry, f, "RG-BAL-001", out,
                                     where)
                    for f in ("openingDebit", "openingCredit",
                              "debit", "credit", "closingDebit",
                              "closingCredit")}
            if None not in vals.values():
                want = (vals["openingDebit"] - vals["openingCredit"]
                        + vals["debit"] - vals["credit"])
                got = vals["closingDebit"] - vals["closingCredit"]
                if got != want:
                    out.append(Finding(
                        "RG-BAL-001", "critical",
                        f"{where}: closing net {got} != opening net "
                        f"+ debit - credit {want}"))
        else:
            vals = {f: _required_dec(entry, f, "RG-BAL-001", out,
                                     where)
                    for f in ("opening", "increase", "decrease",
                              "closing")}
            if None not in vals.values():
                want = (vals["opening"] + vals["increase"]
                        - vals["decrease"])
                if vals["closing"] != want:
                    out.append(Finding(
                        "RG-BAL-001", "critical",
                        f"{where}: closing {vals['closing']} != "
                        f"opening + increase - decrease {want}"))
    sheet = trace.get("balanceSheet")
    if sheet is not None:
        vals = {f: _required_dec(sheet, f, "RG-BAL-001", out,
                                 "balanceSheet")
                for f in ("totalAssets", "totalLiabilities",
                          "totalEquity")}
        if None not in vals.values() and vals["totalAssets"] != \
                vals["totalLiabilities"] + vals["totalEquity"]:
            out.append(Finding(
                "RG-BAL-001", "critical",
                f"B01 not balanced: assets {vals['totalAssets']} "
                f"!= liabilities {vals['totalLiabilities']} + "
                f"equity {vals['totalEquity']}"))


def check_crosstabs(trace: dict[str, Any],
                    out: list[Finding]) -> None:
    """RG-XTB-001: crosstab tổng hàng = tổng cột = grand total.

    crosstabs[] {rowTotals[], columnTotals[], grandTotal} and,
    when cells[][] is emitted, every row/column of cells must sum
    to its declared total (a swapped/dropped cell cannot hide
    behind matching margins alone).
    """
    for xt in trace.get("crosstabs", []):
        where = f"crosstab {xt.get('key')}"
        rows = [dec(v) for v in xt.get("rowTotals", [])]
        cols = [dec(v) for v in xt.get("columnTotals", [])]
        grand = _required_dec(xt, "grandTotal", "RG-XTB-001", out,
                              where)
        if None in rows or None in cols or not rows or not cols:
            out.append(Finding(
                "RG-XTB-001", "critical",
                f"{where}: rowTotals/columnTotals missing or "
                "unparseable (fail-closed)"))
            continue
        if sum(rows) != sum(cols) or \
                (grand is not None and sum(rows) != grand):
            out.append(Finding(
                "RG-XTB-001", "critical",
                f"{where}: sum(rowTotals)={sum(rows)} "
                f"sum(columnTotals)={sum(cols)} grand={grand}"))
        cells = xt.get("cells")
        if cells is not None:
            grid = [[dec(v) for v in row] for row in cells]
            if len(grid) != len(rows) or any(
                    len(r) != len(cols) or None in r for r in grid):
                out.append(Finding(
                    "RG-XTB-001", "critical",
                    f"{where}: cells shape does not match "
                    f"{len(rows)}x{len(cols)} margins"))
                continue
            for i, row in enumerate(grid):
                if sum(row) != rows[i]:
                    out.append(Finding(
                        "RG-XTB-001", "critical",
                        f"{where}: cells row {i} sums {sum(row)} "
                        f"!= rowTotal {rows[i]}"))
            for j in range(len(cols)):
                col_sum = sum(grid[i][j] for i in range(len(grid)))
                if col_sum != cols[j]:
                    out.append(Finding(
                        "RG-XTB-001", "critical",
                        f"{where}: cells column {j} sums {col_sum} "
                        f"!= columnTotal {cols[j]}"))


def check_aging(trace: dict[str, Any], out: list[Finding]) -> None:
    """RG-AGE-001: aging bucket tổng = tổng phải thu.

    aging {buckets[{key, amount}], totalReceivable}: bucket sum
    must equal the receivable total exactly; a negative bucket is
    a defect (overdue buckets never net against current).
    """
    aging = trace.get("aging")
    if aging is None:
        return
    total = _required_dec(aging, "totalReceivable", "RG-AGE-001",
                          out, "aging")
    buckets = aging.get("buckets") or []
    if not buckets:
        out.append(Finding(
            "RG-AGE-001", "critical",
            "aging declared with no buckets (fail-closed)"))
        return
    amounts = []
    for bucket in buckets:
        amount = _required_dec(bucket, "amount", "RG-AGE-001", out,
                               f"aging bucket {bucket.get('key')}")
        if amount is not None:
            amounts.append(amount)
            if amount < 0:
                out.append(Finding(
                    "RG-AGE-001", "critical",
                    f"aging bucket {bucket.get('key')} is negative: "
                    f"{amount}"))
    if total is not None and len(amounts) == len(buckets) \
            and sum(amounts) != total:
        out.append(Finding(
            "RG-AGE-001", "critical",
            f"aging buckets sum {sum(amounts)} != total receivable "
            f"{total}"))


_VI_DIGITS = ("không", "một", "hai", "ba", "bốn", "năm", "sáu",
              "bảy", "tám", "chín")
_VI_SCALES = ("", "nghìn", "triệu", "tỷ", "nghìn tỷ", "triệu tỷ",
              "tỷ tỷ")


def _vi_three_digits(group: int, has_higher: bool) -> str:
    hundreds, rest = divmod(group, 100)
    tens, unit = divmod(rest, 10)
    parts: list[str] = []
    if hundreds:
        parts.append(f"{_VI_DIGITS[hundreds]} trăm")
    elif has_higher and rest:
        parts.append("không trăm")
    if tens == 0:
        if unit and (hundreds or has_higher):
            parts.append(f"lẻ {_VI_DIGITS[unit]}")
        elif unit:
            parts.append(_VI_DIGITS[unit])
    elif tens == 1:
        parts.append("mười")
        if unit == 5:
            parts.append("lăm")
        elif unit:
            parts.append(_VI_DIGITS[unit])
    else:
        parts.append(f"{_VI_DIGITS[tens]} mươi")
        if unit == 1:
            parts.append("mốt")
        elif unit == 5:
            parts.append("lăm")
        elif unit:
            parts.append(_VI_DIGITS[unit])
    return " ".join(parts)


def vi_amount_words(amount: Decimal) -> str:
    """Canonical Vietnamese reading of an amount (no currency)."""
    if amount == 0:
        return "không"
    sign = "âm " if amount < 0 else ""
    amount = abs(amount)
    whole = int(amount)
    fraction = amount - whole
    groups = []
    rest = whole
    while rest:
        groups.append(rest % 1000)
        rest //= 1000
    parts = []
    for i in range(len(groups) - 1, -1, -1):
        if groups[i]:
            words = _vi_three_digits(groups[i], i < len(groups) - 1)
            parts.append(f"{words} {_VI_SCALES[i]}".strip())
    text = sign + (" ".join(parts) if parts else "không")
    if fraction:
        digits = format(fraction.normalize(), "f").split(".")[1]
        text += " phẩy " + " ".join(_VI_DIGITS[int(d)]
                                     for d in digits)
    return text


def _normalize_words(text: str) -> str:
    text = re.sub(r"[.,:;()\[\]]", " ", str(text).lower())
    text = " ".join(text.split())
    text = re.sub(r"^bằng chữ\s*", "", text)
    text = re.sub(r"\s*(đồng chẵn|đồng|vnđ|vnd)$", "", text)
    # Accepted regional/variant readings of the same number.
    text = text.replace("ngàn", "nghìn").replace("linh", "lẻ")
    text = text.replace("mươi tư", "mươi bốn")
    return text.strip()


def check_amount_in_words(trace: dict[str, Any],
                          out: list[Finding]) -> None:
    """RG-AMW-001: số tiền bằng chữ khớp tổng số.

    amountInWords {amount, words}: words must be the canonical
    Vietnamese reading of amount (variant ngàn/linh/mươi tư and a
    trailing đồng/đồng chẵn accepted), and amount must equal the
    oracle grand total when one is declared. An AMOUNT_IN_WORDS
    element without the contract fails closed.
    """
    entry = trace.get("amountInWords")
    if entry is None:
        if any(el.get("role") == "AMOUNT_IN_WORDS"
               for _, el in elements(trace)):
            out.append(Finding(
                "RG-AMW-001", "critical",
                "Amount-in-words rendered but trace has no "
                "amountInWords contract to verify it against"))
        return
    amount = _required_dec(entry, "amount", "RG-AMW-001", out,
                           "amountInWords")
    oracle = dec(trace.get("oracleGrandTotal"))
    if amount is not None and oracle is not None and amount != oracle:
        out.append(Finding(
            "RG-AMW-001", "critical",
            f"amountInWords amount {amount} != oracle grand total "
            f"{oracle}"))
    if amount is not None:
        want = vi_amount_words(amount)
        got = _normalize_words(entry.get("words", ""))
        if got != want:
            out.append(Finding(
                "RG-AMW-001", "critical",
                f"Amount in words {entry.get('words')!r} does not "
                f"read as {amount}: expected {want!r}"))


def _payload_fields(payload: str) -> dict[str, str] | None:
    text = str(payload).strip()
    try:
        parsed = json.loads(text)
    except (ValueError, TypeError):
        parsed = None
    if isinstance(parsed, dict):
        return {str(k): str(v) for k, v in parsed.items()}
    fields: dict[str, str] = {}
    for pair in re.split(r"[;|]", text):
        if "=" in pair:
            key, value = pair.split("=", 1)
            fields[key.strip()] = value.strip()
    return fields or None


def check_codes(trace: dict[str, Any], out: list[Finding]) -> None:
    """RG-QR-001: QR/barcode payload decode khớp chứng từ.

    codes[] {id, kind QR|BARCODE, decodedPayload, expectedPayload}
    and/or expectedFields {invoiceNo, taxCode, total, ...}: the
    adapter must decode the rendered code back; an undecodable or
    missing payload, a payload differing from expected, or a field
    (số hoá đơn/MST/tổng tiền) differing from the document fails.
    """
    for code in trace.get("codes", []):
        where = f"code {code.get('id')} ({code.get('kind')})"
        decoded = code.get("decodedPayload")
        if not decoded:
            out.append(Finding(
                "RG-QR-001", "critical",
                f"{where}: rendered code did not decode "
                "(missing decodedPayload, fail-closed)"))
            continue
        expected = code.get("expectedPayload")
        if expected is not None and str(decoded) != str(expected):
            out.append(Finding(
                "RG-QR-001", "critical",
                f"{where}: decoded payload {decoded!r} != expected "
                f"{expected!r}"))
        want_fields = code.get("expectedFields") or {}
        if want_fields:
            got_fields = _payload_fields(str(decoded))
            if got_fields is None:
                out.append(Finding(
                    "RG-QR-001", "critical",
                    f"{where}: payload is not structured, cannot "
                    "verify document fields"))
                continue
            for key, want in want_fields.items():
                got = got_fields.get(str(key))
                want_dec, got_dec = dec(want), dec(got)
                same = (want_dec == got_dec
                        if want_dec is not None
                        and got_dec is not None
                        else got == str(want))
                if not same:
                    out.append(Finding(
                        "RG-QR-001", "critical",
                        f"{where}: field {key} decoded {got!r} != "
                        f"document {want!r}"))


def check_signature(trace: dict[str, Any],
                    out: list[Finding]) -> None:
    """RG-SGN-001: khối chữ ký sau tổng/ghi chú, đủ cột, không đè
    footer.

    signatureBlock {columns[{key}]} declares the signing columns
    (Người lập / Kế toán trưởng / Giám đốc...); SIGNATURE elements
    carry signatureColumn. Every declared column must render, the
    block sits after the grand total and group note (page, then y),
    never overlaps the page footer, and columns do not overlap
    each other horizontally.
    """
    declared = [str(c.get("key"))
                for c in (trace.get("signatureBlock") or {})
                .get("columns", [])]
    sig = [(page_no, el) for page_no, el in elements(trace)
           if el.get("role") == "SIGNATURE"]
    if declared and not sig:
        out.append(Finding(
            "RG-SGN-001", "major",
            "signatureBlock declared but no SIGNATURE element "
            "rendered"))
        return
    if not sig:
        return
    rendered = {str(el.get("signatureColumn")) for _, el in sig
                if el.get("signatureColumn")}
    for key in declared:
        if key not in rendered:
            out.append(Finding(
                "RG-SGN-001", "major",
                f"Signature column {key} declared but not rendered"))
    anchors = [(page_no, bbox(el)[1] + bbox(el)[3])
               for page_no, el in elements(trace)
               if el.get("role") in ("GRAND_TOTAL", "GROUP_NOTE",
                                     "AMOUNT_IN_WORDS")]
    if anchors:
        anchor_page, anchor_bottom = max(anchors)
        for page_no, el in sig:
            if page_no < anchor_page or (
                    page_no == anchor_page
                    and bbox(el)[1] < anchor_bottom - EPS):
                out.append(Finding(
                    "RG-SGN-001", "major",
                    "Signature block starts before the grand "
                    "total / note ends", page_no, str(el.get("id"))))
    footers = {page_no: el for page_no, el in elements(trace)
               if el.get("role") == "PAGE_FOOTER"}
    for page_no, el in sig:
        footer = footers.get(page_no)
        if footer is not None and overlaps(el, footer):
            out.append(Finding(
                "RG-SGN-001", "major",
                "Signature block overlaps the page footer",
                page_no, str(el.get("id"))))
    ordered = sorted(sig, key=lambda item: (item[0], bbox(item[1])[0]))
    for (page_a, a), (page_b, b) in zip(ordered, ordered[1:]):
        if page_a == page_b and overlaps(a, b):
            out.append(Finding(
                "RG-SGN-001", "major",
                f"Signature columns {a.get('id')} and "
                f"{b.get('id')} overlap", page_a, str(a.get("id"))))


BORDER_SIDES = ("top", "right", "bottom", "left")
CELL_BORDER_ROLES = {"COLUMN_HEADER", "DETAIL", "GROUP_TOTAL",
                    "GRAND_TOTAL", "CARRY_FORWARD",
                    "BROUGHT_FORWARD"}


def _border_sides(el: dict[str, Any]) -> set[str] | None:
    borders = el.get("borders")
    if borders is None:
        return None
    if borders == "ALL":
        return set(BORDER_SIDES)
    if isinstance(borders, dict):
        sides = set()
        for side in BORDER_SIDES:
            value = borders.get(side)
            if isinstance(value, dict):
                width = value.get("widthPt")
                if value.get("present") and (width is None
                                             or float(width) > 0):
                    sides.add(side)
            elif value:
                sides.add(side)
        return sides
    if isinstance(borders, (list, tuple, set)):
        return {str(side).lower() for side in borders}
    return set()


def check_cell_borders(trace: dict[str, Any],
                       out: list[Finding]) -> None:
    """RG-BRD-001: mọi header/detail/footer cell border riêng;
    columnGroups không nuốt border cột con.

    Active when the trace declares the border contract
    (borderMode=CELL, any element borders, or columnGroups): then
    every table cell (column header, detail, Cộng/Tổng cộng/carry
    footer rows) must carry its own four-side border, and a column
    group header (e.g. Thuế GTGT over Thuế suất + Tiền thuế GTGT)
    must not swallow its child columns: each childColumnKey keeps
    its own bordered COLUMN_HEADER cell under the group.
    """
    groups = trace.get("columnGroups") or []
    active = (str(trace.get("borderMode", "")).upper() == "CELL"
              or bool(groups))
    if not active:
        return
    headers_by_column: dict[str, tuple[int, dict[str, Any]]] = {}
    for page_no, el in elements(trace):
        if el.get("role") in CELL_BORDER_ROLES:
            sides = _border_sides(el)
            if sides != set(BORDER_SIDES):
                out.append(Finding(
                    "RG-BRD-001", "major",
                    f"Table cell {el.get('id')} ({el.get('role')}) "
                    f"has no own full border: sides="
                    f"{sorted(sides) if sides else sides}",
                    page_no, str(el.get("id"))))
            if el.get("role") == "COLUMN_HEADER" \
                    and el.get("columnKey"):
                headers_by_column[str(el["columnKey"])] = (page_no,
                                                            el)
    for group in groups:
        where = f"columnGroup {group.get('key')}"
        children = [str(k) for k in group.get("childColumnKeys", [])]
        if not children:
            out.append(Finding(
                "RG-BRD-001", "major",
                f"{where}: declared with no childColumnKeys "
                "(fail-closed)"))
            continue
        group_cells = [el for _, el in elements(trace)
                       if el.get("columnGroupKey") == group.get("key")
                       and el.get("role") == "COLUMN_GROUP_HEADER"]
        if not group_cells:
            out.append(Finding(
                "RG-BRD-001", "major",
                f"{where}: no COLUMN_GROUP_HEADER cell rendered"))
        for cell in group_cells:
            if _border_sides(cell) != set(BORDER_SIDES):
                out.append(Finding(
                    "RG-BRD-001", "major",
                    f"{where}: group header cell has no own full "
                    "border", element=str(cell.get("id"))))
        for child in children:
            found = headers_by_column.get(child)
            if found is None:
                out.append(Finding(
                    "RG-BRD-001", "major",
                    f"{where}: child column {child} has no own "
                    "COLUMN_HEADER cell (group swallowed it)"))
            elif _border_sides(found[1]) != set(BORDER_SIDES):
                out.append(Finding(
                    "RG-BRD-001", "major",
                    f"{where}: child column {child} header lost "
                    "its own border under the group",
                    found[0], str(found[1].get("id"))))


DESIGNER_CLAIM_SOURCES = {"FIXTURE", "HANDWRITTEN", "API", "SEEDED",
                          "CODE", "TEMPLATE_FIXTURE"}


def check_sample_provenance(trace: dict[str, Any],
                            out: list[Finding]) -> None:
    """RG-PRV-001: provenance từng mẫu; fixture/API claim designer
    = fail.

    samples[] {key, provenance, claimsDesignerProof,
    saveReloadPublish, createdVia}: every sample carries its own
    provenance; a sample claiming designer proof must be
    provenance=DESIGNER with save->reload->publish, and a
    definition created via fixture/API/code can never claim
    designer proof however it is labelled. A trace-level designer
    claim (proof) with any non-designer sample also fails: one
    designer sample does not launder the rest. RG-DES-001 stays
    the trace-level rule.
    """
    samples = trace.get("samples")
    if samples is None:
        return
    trace_claims = bool((trace.get("proof") or {})
                        .get("claimsDesignerProof"))
    for sample in samples:
        where = f"sample {sample.get('key')}"
        provenance = str(sample.get("provenance", "")).upper()
        claims = bool(sample.get("claimsDesignerProof")) \
            or trace_claims
        if not provenance:
            out.append(Finding(
                "RG-PRV-001", "major",
                f"{where}: no provenance declared (fail-closed)"))
            continue
        if not claims:
            continue
        if provenance != "DESIGNER":
            out.append(Finding(
                "RG-PRV-001", "major",
                f"{where}: claims designer proof but provenance "
                f"is {provenance}"))
        created_via = str(sample.get("createdVia", "")).upper()
        if created_via in DESIGNER_CLAIM_SOURCES:
            out.append(Finding(
                "RG-PRV-001", "major",
                f"{where}: definition created via {created_via} "
                "cannot claim designer proof"))
        if provenance == "DESIGNER" \
                and not sample.get("saveReloadPublish"):
            out.append(Finding(
                "RG-PRV-001", "major",
                f"{where}: designer sample lacks save -> reload "
                "-> publish evidence"))


def _jrxml_count(value: Any) -> int | None:
    """A declared JRXML count: int >= 0, or None when malformed.

    bool is not a count; a float/string count is a broken adapter,
    never something to coerce silently (fail-closed)."""
    if isinstance(value, bool) or not isinstance(value, int):
        return None
    return value if value >= 0 else None


def _jrxml_table_count(jrxml: dict[str, Any],
                       out: list[Finding]) -> int | None:
    """Native table components actually in the JRXML, when declared.

    Canonical: jrxml.tableComponentCount. Aliases an adapter may
    emit instead: tableComponents[] (its length), counts.table /
    tagCounts.table. Several sources must agree; a contradiction
    is a broken trace, not a choice. None = count not declared
    (legacy tags-only trace; presence of the table tag then only
    proves count >= 1, never an exact multiple-table count)."""
    found: dict[str, int] = {}
    if "tableComponentCount" in jrxml:
        count = _jrxml_count(jrxml["tableComponentCount"])
        if count is None:
            out.append(Finding(
                "RG-JRX-001", "major",
                "jrxml.tableComponentCount is not an int >= 0: "
                f"{jrxml['tableComponentCount']!r} (fail-closed)"))
        else:
            found["tableComponentCount"] = count
    components = jrxml.get("tableComponents")
    if isinstance(components, list):
        found["tableComponents"] = len(components)
    elif components is not None:
        count = _jrxml_count(components)
        if count is None:
            out.append(Finding(
                "RG-JRX-001", "major",
                "jrxml.tableComponents is neither a list nor an "
                f"int >= 0: {components!r} (fail-closed)"))
        else:
            found["tableComponents"] = count
    for section in ("counts", "tagCounts"):
        counts = jrxml.get(section)
        if isinstance(counts, dict) and "table" in counts:
            count = _jrxml_count(counts["table"])
            if count is None:
                out.append(Finding(
                    "RG-JRX-001", "major",
                    f"jrxml.{section}.table is not an int >= 0: "
                    f"{counts['table']!r} (fail-closed)"))
            else:
                found[f"{section}.table"] = count
    if len(set(found.values())) > 1:
        out.append(Finding(
            "RG-JRX-001", "major",
            "JRXML table component count sources disagree: "
            + ", ".join(f"{k}={v}" for k, v in sorted(found.items()))
            + " (contradictory trace, fail-closed)"))
        return None
    return next(iter(found.values()), None)


def _jrxml_owners(value: Any, label: str,
                  out: list[Finding]) -> dict[str, Any] | None:
    """Normalize an authored-semantics declaration to owner -> value.

    Accepted shapes (adapter freedom, one meaning): a list of
    owner strings (value True), a list of {owner|key|id, ...}
    dicts, or a dict owner -> value. Anything else, an entry
    without an owner, or one owner declared twice with different
    values is malformed and fails closed. Returns None when the
    section is absent (not declared = not checked)."""
    if value is None:
        return None
    entries: list[tuple[str, Any]] = []
    if isinstance(value, dict):
        entries = [(str(k), v) for k, v in value.items()]
    elif isinstance(value, list):
        for item in value:
            if isinstance(item, str):
                entries.append((item, True))
            elif isinstance(item, dict):
                owner = item.get("owner") or item.get("key") \
                    or item.get("id")
                if not owner:
                    out.append(Finding(
                        "RG-JRX-001", "major",
                        f"jrxml.{label} entry without owner/key/id: "
                        f"{item!r} (fail-closed)"))
                    continue
                entries.append((str(owner), item))
            else:
                out.append(Finding(
                    "RG-JRX-001", "major",
                    f"jrxml.{label} entry is neither owner string "
                    f"nor object: {item!r} (fail-closed)"))
    else:
        out.append(Finding(
            "RG-JRX-001", "major",
            f"jrxml.{label} must be a list or owner map, got "
            f"{value!r} (fail-closed)"))
        return {}
    owners: dict[str, Any] = {}
    for owner, item in entries:
        if owner in owners:
            # Same owner twice (even identical) is how two tables'
            # unqualified printWhen/span collapse into one entry.
            out.append(Finding(
                "RG-JRX-001", "major",
                f"jrxml.{label} owner {owner!r} declared twice "
                "(duplicate owner; qualify per table, fail-closed)"))
            continue
        if not owner.strip():
            out.append(Finding(
                "RG-JRX-001", "major",
                f"jrxml.{label} entry with blank owner "
                "(fail-closed)"))
            continue
        owners[owner] = item
    return owners


def _jrxml_spans(jrxml: dict[str, Any], field: str,
                 out: list[Finding]) -> dict[str, int] | None:
    """Authored rowSpan/colSpan per owner, spans > 1 only.

    JRXML writes rowSpan="1" on every native cell, so span == 1
    is the no-span default and normalizes away; an expected span
    > 1 met by an actual 1 is therefore a missing span. A span
    that is not an int >= 1 is malformed (fail-closed)."""
    raw = jrxml.get(field)
    if raw is None:
        raw = jrxml.get(field + "s")
    owners = _jrxml_owners(raw, field, out)
    if owners is None:
        return None
    spans: dict[str, int] = {}
    for owner, item in owners.items():
        value = item.get(field) if isinstance(item, dict) else item
        if isinstance(value, bool) or not isinstance(value, int) \
                or value < 1:
            out.append(Finding(
                "RG-JRX-001", "major",
                f"jrxml.{field} owner {owner!r} span is not an "
                f"int >= 1: {value!r} (fail-closed)"))
            continue
        if value > 1:
            spans[owner] = value
    return spans


def _jrxml_expected_spans(jrxml: dict[str, Any], field: str,
                          out: list[Finding]) -> dict[str, int] | None:
    expected = {k: v for k, v in jrxml.items()
                if k.lower() == f"expected{field}".lower()
                or k.lower() == f"expected{field}s".lower()}
    if not expected:
        return None
    merged: dict[str, Any] = {}
    for key, value in expected.items():
        merged.update(_jrxml_owners(value, key, out) or {})
    spans: dict[str, int] = {}
    for owner, item in merged.items():
        value = item.get(field) if isinstance(item, dict) else item
        if isinstance(value, bool) or not isinstance(value, int) \
                or value < 1:
            out.append(Finding(
                "RG-JRX-001", "major",
                f"expected {field} owner {owner!r} span is not an "
                f"int >= 1: {value!r} (fail-closed)"))
            continue
        if value > 1:
            spans[owner] = value
    return spans


def check_jrxml_native(trace: dict[str, Any],
                       out: list[Finding]) -> None:
    """RG-JRX-001: native is the default table engine.

    A trace carrying a jrxml{} section for engine=NATIVE (or with
    no engine declared, which means NATIVE) must prove the JRXML
    contains a real JasperReports table component:
    dataset + datasetRun + component(table), and a declared
    tableComponentCount >= 1 (== expectedTableComponentCount
    when the definition's table count is declared, so multiple
    tables cannot collapse into one component). FLATTEN JRXML is
    legal only as an explicitly declared fallback
    (jrxml.explicitFallback=true) with no native table component;
    silent flatten fails. An unknown engine fails closed.

    Authored semantics, when declared in the trace, must survive
    lowering on every engine: jrxml.printWhen[] owners must
    match expectedPrintWhen[] exactly (table/group/band/element
    printWhen neither dropped nor invented; internal JRXML
    printWhenExpression guards are not authored entries and the
    adapter must not list them), and jrxml.rowSpan/colSpan per
    owner must match expectedRowSpan/expectedColSpan exactly
    (span 1 = no span). Declared-but-malformed fails closed;
    undeclared sections are not checked (legacy traces)."""
    jrxml = trace.get("jrxml")
    if not isinstance(jrxml, dict):
        return
    engine = str(jrxml.get("engine") or trace.get("engine")
                 or "NATIVE").upper()
    tags = {str(t) for t in jrxml.get("tags", [])}
    count = _jrxml_table_count(jrxml, out)
    if engine not in ("NATIVE", "FLATTEN", "DYNAMICJASPER"):
        out.append(Finding(
            "RG-JRX-001", "major",
            f"Unknown JRXML engine {engine!r} "
            "(NATIVE|FLATTEN|DYNAMICJASPER, fail-closed)"))
    elif engine == "FLATTEN":
        if not jrxml.get("explicitFallback"):
            out.append(Finding(
                "RG-JRX-001", "major",
                "FLATTEN JRXML without explicitFallback=true: "
                "flatten is fallback-only, native is default"))
        if count:
            out.append(Finding(
                "RG-JRX-001", "major",
                f"FLATTEN JRXML declares {count} native table "
                "component(s); engine label contradicts the JRXML"))
    elif engine == "NATIVE":
        required = {"dataset", "datasetRun",
                    "componentElement", "table"}
        missing = sorted(required - tags)
        if missing:
            out.append(Finding(
                "RG-JRX-001", "major",
                "NATIVE JRXML missing table component tags: "
                + ", ".join(missing)))
        if count is not None and count < 1:
            out.append(Finding(
                "RG-JRX-001", "major",
                "NATIVE JRXML tableComponentCount="
                f"{count} (< 1): no native table component, "
                "whatever the tags claim"))
        expected = None
        for key in ("expectedTableComponentCount",
                    "expectedTableCount"):
            if key in jrxml:
                expected = _jrxml_count(jrxml[key])
                if expected is None:
                    out.append(Finding(
                        "RG-JRX-001", "major",
                        f"jrxml.{key} is not an int >= 0: "
                        f"{jrxml[key]!r} (fail-closed)"))
                break
        if expected is not None:
            if expected < 1:
                out.append(Finding(
                    "RG-JRX-001", "major",
                    "NATIVE JRXML expectedTableComponentCount="
                    f"{expected} (< 1): a native table report "
                    "declares at least one table"))
            elif count is None:
                out.append(Finding(
                    "RG-JRX-001", "major",
                    "NATIVE JRXML declares expectedTableComponent"
                    f"Count={expected} but no actual table "
                    "component count to prove it (fail-closed)"))
            elif count != expected:
                out.append(Finding(
                    "RG-JRX-001", "major",
                    f"NATIVE JRXML tableComponentCount={count} != "
                    f"expected {expected}: authored tables "
                    "collapsed, dropped or duplicated in lowering"))
        # Each native table runs its own dataset: fewer dataset /
        # datasetRun than table components means tables share one
        # row stream (cross-table row bleed).
        for key in ("datasetCount", "datasetRunCount"):
            if key in jrxml and count:
                declared = _jrxml_count(jrxml[key])
                if declared is None or declared < count:
                    out.append(Finding(
                        "RG-JRX-001", "major",
                        f"NATIVE JRXML {key}={jrxml[key]!r} < "
                        f"tableComponentCount={count}: each native "
                        "table needs its own dataset/datasetRun"))
    # Authored printWhen / spans: checked on every engine when
    # declared, so an explicit FLATTEN fallback cannot silently
    # drop semantics the native path would have kept.
    actual_pw = _jrxml_owners(jrxml.get("printWhen"),
                              "printWhen", out)
    expected_pw = _jrxml_owners(jrxml.get("expectedPrintWhen"),
                                "expectedPrintWhen", out)
    if expected_pw is not None:
        actual_owners = set(actual_pw or {})
        for owner in sorted(set(expected_pw) - actual_owners):
            out.append(Finding(
                "RG-JRX-001", "major",
                f"Authored printWhen dropped in JRXML lowering: "
                f"{owner!r} (expectedPrintWhen has it, "
                "jrxml.printWhen does not)"))
        for owner in sorted(set(expected_pw) & actual_owners):
            want, got = expected_pw[owner], (actual_pw or {})[owner]
            for field in ("expression", "scope"):
                wv = want.get(field) if isinstance(want, dict) else None
                gv = got.get(field) if isinstance(got, dict) else None
                norm = lambda v: " ".join(str(v).split()) \
                    if v is not None else None
                if wv is not None and norm(wv) != norm(gv):
                    out.append(Finding(
                        "RG-JRX-001", "major",
                        f"Authored printWhen {field} changed in "
                        f"lowering for {owner!r}: expected {wv!r}, "
                        f"actual {gv!r} (owner kept, semantics lost)"))
        for owner in sorted(actual_owners - set(expected_pw)):
            out.append(Finding(
                "RG-JRX-001", "major",
                f"JRXML printWhen invented in lowering: {owner!r} "
                "(not in expectedPrintWhen; internal guards must "
                "not be listed as authored printWhen)"))
    for field in ("rowSpan", "colSpan"):
        actual = _jrxml_spans(jrxml, field, out)
        expected_spans = _jrxml_expected_spans(jrxml, field, out)
        if expected_spans is None:
            continue
        actual = actual or {}
        for owner, span in sorted(expected_spans.items()):
            if actual.get(owner) != span:
                out.append(Finding(
                    "RG-JRX-001", "major",
                    f"Authored {field}={span} for {owner!r} not "
                    f"in JRXML (actual {actual.get(owner, 1)}): "
                    "span dropped or resized in lowering"))
        for owner, span in sorted(actual.items()):
            if owner not in expected_spans:
                out.append(Finding(
                    "RG-JRX-001", "major",
                    f"JRXML {field}={span} for {owner!r} invented "
                    "in lowering (not in expected"
                    f"{field[0].upper() + field[1:]})"))


def check_s4s7_structure(trace: dict[str, Any],
                         out: list[Finding]) -> None:
    """RG-SPN-001 / RG-DAT-003 / RG-SUB-001 / RG-ENG-001 (S4-S7).

    Optional trace sections, fail-closed when declared:
    - authoredSpans[]: detail span > 1 must render as the same
      span with covered columns still rendered; a wrapper that
      drops a covered column (QA C2) fails.
    - tables[]: per-table row ids and totals must match the
      oracle in every declared format (multi-table parity;
      counting JRXML components alone false-greened B3).
    - subreports[]: child row ids/total must match the oracle
      and be non-empty when expected; one page-number sequence.
    - engineStamp: a saved NATIVE engine with native
      unsupported reasons is a stale stamp (save must re-stamp
      FLATTEN or refuse), never export-time death.
    - mergePlaceholders: null/empty/whitespace merge into one
      placeholder anchor per segment.
    """
    for span in trace.get("authoredSpans") or []:
        if not isinstance(span, dict):
            out.append(Finding("RG-SPN-001", "critical",
                               "authoredSpans entry malformed"))
            continue
        for field, rendered_field in (
                ("colSpan", "renderedColSpan"),
                ("rowSpan", "renderedRowSpan")):
            authored = span.get(field)
            if isinstance(authored, (int, float)) and authored > 1:
                if span.get(rendered_field) != authored:
                    out.append(Finding(
                        "RG-SPN-001", "critical",
                        f"Span {span.get('owner')} {field}="
                        f"{authored} rendered as "
                        f"{span.get(rendered_field)}"))
                if span.get("coveredColumnsRendered") is False:
                    out.append(Finding(
                        "RG-SPN-001", "critical",
                        f"Span {span.get('owner')} dropped a "
                        "covered column"))
    for table in trace.get("tables") or []:
        if not isinstance(table, dict):
            out.append(Finding("RG-DAT-003", "critical",
                               "tables entry malformed"))
            continue
        expected = table.get("expectedRowIds")
        for fmt, ids in (table.get("formatRowIds") or {}).items():
            if expected is not None and list(ids or []) != list(expected):
                out.append(Finding(
                    "RG-DAT-003", "critical",
                    f"Table {table.get('key')} {fmt} row ids "
                    f"{ids} != oracle {expected}"))
        oracle = dec(table.get("oracleTotal"))
        for fmt, total in (table.get("formatTotals") or {}).items():
            if oracle is not None and dec(total) != oracle:
                out.append(Finding(
                    "RG-DAT-003", "critical",
                    f"Table {table.get('key')} {fmt} total "
                    f"{total} != oracle {table.get('oracleTotal')}"))
    for sub in trace.get("subreports") or []:
        if not isinstance(sub, dict):
            out.append(Finding("RG-SUB-001", "critical",
                               "subreports entry malformed"))
            continue
        expected = sub.get("expectedRowIds")
        rendered = sub.get("renderedRowIds")
        if expected is not None and list(rendered or []) != list(expected):
            out.append(Finding(
                "RG-SUB-001", "critical",
                f"Subreport {sub.get('key')} row ids "
                f"{rendered} != oracle {expected}"))
        oracle = dec(sub.get("oracleTotal"))
        if oracle is not None and dec(sub.get("renderedTotal")) != oracle:
            out.append(Finding(
                "RG-SUB-001", "critical",
                f"Subreport {sub.get('key')} total "
                f"{sub.get('renderedTotal')} != oracle "
                f"{sub.get('oracleTotal')}"))
        sequences = sub.get("pageNumberSequences")
        if isinstance(sequences, (int, float)) and sequences > 1:
            out.append(Finding(
                "RG-SUB-001", "major",
                f"Subreport {sub.get('key')} prints "
                f"{sequences} page-number sequences"))
    stamp = trace.get("engineStamp")
    if isinstance(stamp, dict):
        reasons = stamp.get("nativeUnsupportedReasons") or []
        if reasons and stamp.get("savedEngine") == "NATIVE":
            out.append(Finding(
                "RG-ENG-001", "critical",
                f"Saved engine NATIVE with unsupported "
                f"reasons {reasons}; save must re-stamp "
                "FLATTEN or refuse"))
    merge = trace.get("mergePlaceholders")
    if isinstance(merge, dict):
        expected = merge.get("expectedAnchors")
        actual = merge.get("anchors")
        if expected is not None and actual != expected:
            out.append(Finding(
                "RG-MRG-001", "major",
                f"Merge placeholder anchors {actual} != "
                f"expected {expected} (null/empty/whitespace "
                "coalesce into one anchor per segment)"))


def check_orphan_and_parity(trace: dict[str, Any],
                            out: list[Finding]) -> None:
    """S8-S10 gate: RG-ORD-004 orphan, RG-HDR-002 header on a
    no-detail page, RG-PAR-003 Pageless<->PDF differential.

    Orphan: a master/group header stranded as the last flow
    element of a page, or a group total opening a page with
    no detail above it. A whole closing (grand total +
    summary + note together) alone on the closing page is
    legal; a column header above it is not. QA28-B-2: a
    SUMMARY label stranded alone after the grand total
    already printed on the previous page (closing split
    across the break) is an orphan.
    Differential fields live under trace["parity"] and are
    only checked when the adapter emitted them.
    """
    fmt = str(trace.get("format", "PDF")).upper()
    if fmt == "PDF":
        for page in trace.get("pages", []):
            page_no = int(page.get("number", 0))
            els = sorted(
                (e for e in page.get("elements", [])
                 if e.get("role") in ROLE_ORDER
                 or e.get("role") in ("GROUP_HEADER", "CROSSTAB")),
                key=lambda e: (bbox(e)[1], bbox(e)[0]))
            roles = [e.get("role") for e in els]
            flow = [r for r in roles
                    if r not in ("PAGE_HEADER", "PAGE_FOOTER")]
            if flow and flow[-1] in ("MASTER_BLOCK",
                                     "GROUP_HEADER"):
                out.append(Finding(
                    "RG-ORD-004", "major",
                    "Group/master header orphaned at page "
                    "bottom with no detail row below it",
                    page_no))
            if flow and flow[0] == "GROUP_TOTAL":
                out.append(Finding(
                    "RG-ORD-004", "major",
                    "Group total orphaned at page top with no "
                    "detail row above it", page_no))
            if (page_no > 1 and "SUMMARY" in flow
                    and "DETAIL" not in flow
                    and "GRAND_TOTAL" not in flow):
                summary_els = [e for e in els
                               if e.get("role") == "SUMMARY"]
                small_closing = all(
                    float(e.get("height", 0)) <= 200
                    and str(e.get("kind") or "").upper()
                    != "CHART" for e in summary_els)
                if small_closing:
                    out.append(Finding(
                        "RG-ORD-004", "major",
                        "Summary closing orphaned alone on "
                        "page with no detail row and no grand "
                        "total (closing split across page "
                        "break)", page_no))
            if ("COLUMN_HEADER" in roles
                    and "DETAIL" not in roles
                    and any(r in ("SUMMARY", "GRAND_TOTAL",
                                  "CROSSTAB", "GROUP_TOTAL")
                            for r in roles)):
                out.append(Finding(
                    "RG-HDR-002", "major",
                    "Column header repeated on a summary/"
                    "crosstab-only page with no detail rows",
                    page_no))
    parity = trace.get("parity") or {}
    if not isinstance(parity, dict):
        return
    pairs = (
        ("pdfRowIds", "pagelessRowIds", "row order/id set"),
        ("pdfCrosstabColumns", "pagelessCrosstabColumns",
         "crosstab column domain order"),
        ("pdfCrosstabRows", "pagelessCrosstabRows",
         "crosstab row domain order"),
        ("printWhenHiddenPdf", "printWhenHiddenPageless",
         "printWhen hidden elements"),
    )
    for pdf_key, pageless_key, label in pairs:
        if pdf_key in parity and pageless_key in parity \
                and parity[pdf_key] != parity[pageless_key]:
            out.append(Finding(
                "RG-PAR-003", "major",
                f"Pageless {label} diverges from PDF: "
                f"{parity[pageless_key]!r} != "
                f"{parity[pdf_key]!r}"))
    if "pdfTotal" in parity and "pagelessTotal" in parity:
        pdf_total = dec(parity["pdfTotal"])
        pageless_total = dec(parity["pagelessTotal"])
        if pdf_total is None or pageless_total is None \
                or pdf_total != pageless_total:
            out.append(Finding(
                "RG-PAR-003", "major",
                "Pageless total diverges from PDF total: "
                f"{parity['pagelessTotal']!r} != "
                f"{parity['pdfTotal']!r}"))
    if parity.get("headerMode") == "NONE" \
            and "pagelessHeaderCount" in parity \
            and parity["pagelessHeaderCount"] != 1:
        out.append(Finding(
            "RG-PAR-003", "major",
            "headerMode=NONE Pageless must show exactly one "
            f"header row, found "
            f"{parity['pagelessHeaderCount']!r}"))



PER_TABLE_CELL_ROLES = {"COLUMN_HEADER", "COLUMN_GROUP_HEADER",
                        "DETAIL", "GROUP_TOTAL", "GRAND_TOTAL",
                        "CARRY_FORWARD", "BROUGHT_FORWARD"}


def _table_key(table: dict[str, Any]) -> str | None:
    key = table.get("key") or table.get("id") or table.get("tableId")
    return str(key) if key and str(key).strip() else None


def _row_id_list(table: dict[str, Any], field: str, key: str,
                 out: list[Finding]) -> list[str] | None:
    raw = table.get(field)
    if not isinstance(raw, list) or any(
            not isinstance(r, (str, int)) or isinstance(r, bool)
            for r in raw):
        out.append(Finding(
            "RG-TBL-001", "critical",
            f"table {key}: {field} missing/not a row-id list "
            "(per-table oracle required, fail-closed)"))
        return None
    return [str(r) for r in raw]


def check_per_table(trace: dict[str, Any],
                    out: list[Finding]) -> None:
    """RG-TBL-001: multi-table traces are verified per table.

    The global contract (expectedRowIds, headerMode, jrxml owners)
    cannot see row bleed between tables, a header repeated for the
    wrong table, a total printed before its own table's detail, or
    unqualified printWhen/span owners colliding across tables: all
    passed green before S17 (probe 11/12 false-green). Contract:
    tables[] {key, headerMode?, expectedRowIds, renderedRowIds,
    printWhen/expectedPrintWhen?, rowSpan/colSpan + expected*?} and
    every table-cell element carries tableId. Declared tables, any
    element tableId, or a JRXML table count > 1 activates the rule
    fail-closed; legacy single-table traces without tables[] are
    untouched. JRXML printWhen/span owners in a multi-table trace
    must be table-qualified "<tableKey>/<owner>".
    """
    jrxml = trace.get("jrxml") if isinstance(
        trace.get("jrxml"), dict) else {}
    declared_count = None
    jrxml_engine = str(jrxml.get("engine") or trace.get("engine")
                       or "NATIVE").upper()
    count_fields = ("expectedTableComponentCount",
                    "expectedTableCount") + (
        ("tableComponentCount",) if jrxml_engine == "NATIVE" else ())
    for field in count_fields:
        if field in jrxml:
            declared_count = _jrxml_count(jrxml[field])
            if declared_count is not None:
                break
    tables = trace.get("tables")
    element_tables = {str(el["tableId"]) for _, el in elements(trace)
                      if el.get("tableId")}
    if tables is None:
        if element_tables:
            out.append(Finding(
                "RG-TBL-001", "critical",
                "Elements carry tableId "
                f"{sorted(element_tables)} but trace declares no "
                "tables[] per-table oracle (fail-closed)"))
        elif declared_count is not None and declared_count > 1:
            out.append(Finding(
                "RG-TBL-001", "critical",
                f"JRXML declares {declared_count} tables but trace "
                "has no tables[] per-table row-id/header oracle: "
                "a whole table can be lost or bleed rows unseen "
                "(fail-closed)"))
        return
    if not isinstance(tables, list) or not tables or any(
            not isinstance(t, dict) for t in tables):
        out.append(Finding(
            "RG-TBL-001", "critical",
            "tables[] must be a non-empty list of table objects "
            "(fail-closed)"))
        return
    keys: list[str] = []
    for table in tables:
        key = _table_key(table)
        if key is None:
            out.append(Finding(
                "RG-TBL-001", "critical",
                "tables[] entry without key/id (fail-closed)"))
        elif key in keys:
            out.append(Finding(
                "RG-TBL-001", "critical",
                f"tables[] key {key!r} declared twice: one table "
                "shadows the other (fail-closed)"))
        else:
            keys.append(key)
    if declared_count is not None and declared_count != len(tables):
        out.append(Finding(
            "RG-TBL-001", "critical",
            f"tables[] declares {len(tables)} table(s) but JRXML "
            f"table count is {declared_count}: a table is lost, "
            "collapsed or invented between definition and trace"))
    key_set = set(keys)

    # Per-table row-id oracle + cross-table bleed + global union.
    rendered_by_table: dict[str, list[str]] = {}
    for table in tables:
        key = _table_key(table)
        if key is None:
            continue
        expected = _row_id_list(table, "expectedRowIds", key, out)
        rendered = _row_id_list(table, "renderedRowIds", key, out)
        if expected is None or rendered is None:
            continue
        rendered_by_table[key] = rendered
        if rendered != expected:
            out.append(Finding(
                "RG-TBL-001", "critical",
                f"table {key}: rendered row ids differ from its "
                f"oracle (missing="
                f"{[r for r in expected if r not in rendered][:5]} "
                f"extra={[r for r in rendered if r not in expected][:5]}"
                f" orderMatches={rendered == expected}); global "
                "row-id equality cannot excuse per-table bleed"))
        dupes = sorted({r for r in rendered
                        if rendered.count(r) > 1})
        if dupes:
            out.append(Finding(
                "RG-TBL-001", "critical",
                f"table {key}: row ids duplicated {dupes[:5]}"))
    owner_of_row: dict[str, str] = {}
    for key, rendered in rendered_by_table.items():
        for row in rendered:
            if row in owner_of_row and owner_of_row[row] != key:
                out.append(Finding(
                    "RG-TBL-001", "critical",
                    f"row id {row!r} rendered by both table "
                    f"{owner_of_row[row]} and table {key} "
                    "(cross-table row bleed)"))
            owner_of_row[row] = key
    for field, per_table in (
            ("expectedRowIds", [t.get("expectedRowIds")
                                for t in tables]),
            ("renderedRowIds", list(rendered_by_table.values()))):
        global_ids = trace.get(field)
        if isinstance(global_ids, list) and all(
                isinstance(v, list) for v in per_table):
            union = sorted(str(r) for v in per_table for r in v)
            if union != sorted(str(r) for r in global_ids):
                out.append(Finding(
                    "RG-TBL-001", "critical",
                    f"global {field} is not the union of per-table "
                    f"{field}: rows exist globally that no table "
                    "owns, or a table owns rows the global oracle "
                    "never declared"))

    # Element attribution + rowId/logicalRowId collision across tables.
    by_table: dict[str, list[tuple[int, dict[str, Any]]]] = {
        k: [] for k in keys}
    row_owner: dict[str, str] = {}
    for page_no, el in elements(trace):
        role = el.get("role")
        table_id = el.get("tableId")
        if role in PER_TABLE_CELL_ROLES:
            if not table_id:
                out.append(Finding(
                    "RG-TBL-001", "major",
                    f"Table cell {el.get('id')} ({role}) has no "
                    "tableId in a multi-table trace: unattributed "
                    "cells hide bleed/header defects",
                    page_no, str(el.get("id"))))
                continue
            if str(table_id) not in key_set:
                out.append(Finding(
                    "RG-TBL-001", "major",
                    f"Table cell {el.get('id')} ({role}) tableId "
                    f"{table_id!r} is not a declared table "
                    f"{sorted(key_set)}",
                    page_no, str(el.get("id"))))
                continue
            by_table[str(table_id)].append((page_no, el))
        elif table_id and str(table_id) not in key_set:
            out.append(Finding(
                "RG-TBL-001", "major",
                f"Element {el.get('id')} tableId {table_id!r} is "
                "not a declared table", page_no, str(el.get("id"))))
        if table_id:
            for field in ("rowId", "logicalRowId"):
                value = el.get(field)
                if not value:
                    continue
                slot = f"{field}:{value}"
                if slot in row_owner and \
                        row_owner[slot] != str(table_id):
                    out.append(Finding(
                        "RG-TBL-001", "major",
                        f"{field} {value!r} shared by table "
                        f"{row_owner[slot]} and table {table_id}: "
                        "geometry/overlap checks merge the two "
                        "tables' rows", page_no, str(el.get("id"))))
                row_owner[slot] = str(table_id)

    fmt = str(trace.get("format", "PDF")).upper()
    for table in tables:
        key = _table_key(table)
        if key is None or key not in by_table:
            continue
        cells = sorted(by_table[key],
                       key=lambda item: (item[0], bbox(item[1])[1],
                                         bbox(item[1])[0]))
        # Role/page order inside this table only.
        seen_detail = False
        grand_seen = False
        for page_no, el in cells:
            role = el.get("role")
            if role == "DETAIL":
                if grand_seen:
                    out.append(Finding(
                        "RG-TBL-001", "major",
                        f"table {key}: DETAIL rendered after its "
                        "GRAND_TOTAL", page_no, str(el.get("id"))))
                seen_detail = True
            elif role in ("GROUP_TOTAL", "GRAND_TOTAL",
                          "CARRY_FORWARD"):
                if not seen_detail:
                    out.append(Finding(
                        "RG-TBL-001", "major",
                        f"table {key}: {role} rendered before any "
                        "DETAIL of its own table (role/page order "
                        "is per table, another table's detail or "
                        "master block cannot excuse it)",
                        page_no, str(el.get("id"))))
                if role == "GRAND_TOTAL":
                    grand_seen = True
            elif role == "COLUMN_HEADER" and grand_seen:
                out.append(Finding(
                    "RG-TBL-001", "major",
                    f"table {key}: COLUMN_HEADER after GRAND_TOTAL",
                    page_no, str(el.get("id"))))
        # Header mode is per table, not global.
        mode = str(table.get("headerMode")
                   or trace.get("headerMode") or "REPEAT").upper()
        if mode not in ("REPEAT", "FIRST", "NONE"):
            out.append(Finding(
                "RG-TBL-001", "major",
                f"table {key}: unknown headerMode {mode!r}"))
            continue
        detail_pages = sorted({pg for pg, el in cells
                               if el.get("role") == "DETAIL"})
        header_rows = {(pg, str(el.get("rowId") or el.get("id")))
                       for pg, el in cells
                       if el.get("role") == "COLUMN_HEADER"}
        header_pages = {pg for pg, _ in header_rows}
        if not detail_pages:
            if rendered_by_table.get(key):
                out.append(Finding(
                    "RG-TBL-001", "critical",
                    f"table {key}: declares rendered rows but no "
                    "DETAIL element is attributed to it"))
            continue
        if mode == "NONE":
            if header_rows:
                out.append(Finding(
                    "RG-TBL-001", "major",
                    f"table {key}: headerMode=NONE but its header "
                    f"renders on page(s) {sorted(header_pages)}"))
        elif fmt in ("XLSX", "PAGELESS", "CSV"):
            if len(header_rows) != 1:
                out.append(Finding(
                    "RG-TBL-001", "major",
                    f"table {key}: {fmt} headerMode={mode} must "
                    f"render exactly one header row, found "
                    f"{len(header_rows)}"))
        elif mode == "FIRST":
            if detail_pages[0] not in header_pages:
                out.append(Finding(
                    "RG-TBL-001", "major",
                    f"table {key}: headerMode=FIRST but no header "
                    f"of this table on its first detail page "
                    f"{detail_pages[0]}", detail_pages[0]))
            extra = sorted(header_pages - {detail_pages[0]})
            if extra:
                out.append(Finding(
                    "RG-TBL-001", "major",
                    f"table {key}: headerMode=FIRST but its header "
                    f"repeats on page(s) {extra}", extra[0]))
        else:  # REPEAT
            for page_no in detail_pages:
                if page_no not in header_pages:
                    out.append(Finding(
                        "RG-TBL-001", "major",
                        f"table {key}: headerMode=REPEAT but page "
                        f"{page_no} carries its detail without its "
                        "own repeated header (another table's "
                        "header does not count)", page_no))
        # Per-table printWhen / spans, when declared on the table.
        _check_table_semantics(table, key, out)

    # JRXML owners must be table-qualified in a multi-table trace.
    if len(keys) > 1 and jrxml:
        sections = [("printWhen", jrxml.get("printWhen")),
                    ("expectedPrintWhen",
                     jrxml.get("expectedPrintWhen"))]
        for field in ("rowSpan", "colSpan"):
            sections.append((field, jrxml.get(field)
                             or jrxml.get(field + "s")))
            sections.append((f"expected{field}",
                             jrxml.get(f"expected{field[0].upper()}"
                                       f"{field[1:]}")))
        for label, raw in sections:
            owners = _jrxml_owners(raw, label, out)
            for owner in sorted(owners or {}):
                prefix = owner.split("/", 1)[0] \
                    if "/" in owner else None
                if prefix not in key_set:
                    out.append(Finding(
                        "RG-TBL-001", "major",
                        f"jrxml.{label} owner {owner!r} is not "
                        "table-qualified as '<tableKey>/<owner>' "
                        f"with tableKey in {sorted(key_set)}: in a "
                        "multi-table report an unqualified owner "
                        "cannot prove which table kept its "
                        "printWhen/span"))


def _check_table_semantics(table: dict[str, Any], key: str,
                           out: list[Finding]) -> None:
    """Per-table printWhen (owner+expression) and rowSpan/colSpan."""
    actual_pw = _jrxml_owners(table.get("printWhen"),
                              f"tables[{key}].printWhen", out)
    expected_pw = _jrxml_owners(table.get("expectedPrintWhen"),
                                f"tables[{key}].expectedPrintWhen",
                                out)
    if expected_pw is not None:
        for owner in sorted(set(expected_pw) - set(actual_pw or {})):
            out.append(Finding(
                "RG-TBL-001", "major",
                f"table {key}: authored printWhen dropped: "
                f"{owner!r}"))
        for owner in sorted(set(actual_pw or {}) - set(expected_pw)):
            out.append(Finding(
                "RG-TBL-001", "major",
                f"table {key}: printWhen invented: {owner!r}"))
        for owner in sorted(set(expected_pw) & set(actual_pw or {})):
            want, got = expected_pw[owner], actual_pw[owner]
            wv = want.get("expression") if isinstance(want, dict) \
                else None
            gv = got.get("expression") if isinstance(got, dict) \
                else None
            if wv is not None and " ".join(str(wv).split()) != \
                    " ".join(str(gv).split()):
                out.append(Finding(
                    "RG-TBL-001", "major",
                    f"table {key}: printWhen expression changed "
                    f"for {owner!r}: expected {wv!r}, actual {gv!r}"))
    for field in ("rowSpan", "colSpan"):
        actual = _jrxml_spans(table, field, out)
        expected = _jrxml_expected_spans(table, field, out)
        if expected is None:
            continue
        actual = actual or {}
        for owner, span in sorted(expected.items()):
            if actual.get(owner) != span:
                out.append(Finding(
                    "RG-TBL-001", "major",
                    f"table {key}: authored {field}={span} for "
                    f"{owner!r} not rendered (actual "
                    f"{actual.get(owner, 1)})"))
        for owner, span in sorted(actual.items()):
            if owner not in expected:
                out.append(Finding(
                    "RG-TBL-001", "major",
                    f"table {key}: {field}={span} for {owner!r} "
                    "invented in lowering"))


def check_export_outcome(trace: dict[str, Any],
                         out: list[Finding]) -> None:
    """QA28-C-4/C-3: RG-EXP-001 silent export failure,
    RG-CHT-001 chart missing from the exported PDF.

    Optional trace sections, checked only when emitted:
    exports[] {format, attempted, downloaded, errorMessage}
    and charts[] {key, title, inPageless, pdfImages}.
    An attempted export that produced no file and no clear
    error message is a silent failure. A chart visible in
    Pageless must reach the PDF as an image.
    """
    for entry in trace.get("exports") or []:
        if not isinstance(entry, dict):
            continue
        if entry.get("attempted") and not entry.get("downloaded") \
                and not str(entry.get("errorMessage") or "").strip():
            out.append(Finding(
                "RG-EXP-001", "major",
                f"Export {entry.get('format', '?')} failed "
                "silently: no file and no error message"))
    for chart in trace.get("charts") or []:
        if not isinstance(chart, dict):
            continue
        if chart.get("inPageless") and not chart.get("pdfImages"):
            out.append(Finding(
                "RG-CHT-001", "major",
                f"Chart {chart.get('title') or chart.get('key')!r} "
                "visible in Pageless but missing from PDF "
                "(0 chart images)"))


CHECKS = (check_row_geometry, check_overlap, check_order_and_boundaries,
          check_merge, check_text_and_width, check_rows_and_totals,
          check_provenance_and_anchor, check_security,
          check_table_invariants, check_borders,
          check_header_repeat, check_header_mode, check_fonts,
          check_carried_forward, check_balances, check_crosstabs,
          check_aging, check_amount_in_words, check_codes,
          check_signature, check_cell_borders,
          check_sample_provenance, check_jrxml_native,
          check_s4s7_structure, check_orphan_and_parity,
          check_per_table, check_export_outcome)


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
