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
    if proof.get("claimsDesignerProof") and proof.get(
            "provenance") != "DESIGNER":
        out.append(Finding(
            "RG-DES-001", "major",
            "Artifact claims designer proof but provenance is "
            f"{proof.get('provenance')!r}, not DESIGNER"))
    if proof.get("claimsDesignerProof") and not proof.get(
            "saveReloadPublish"):
        out.append(Finding(
            "RG-DES-001", "major",
            "Designer proof lacks save -> reload -> publish evidence"))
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
    mode = str(trace.get("headerMode", "REPEAT")).upper()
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
        for e in els:
            role = e.get("role")
            if role == "COLUMN_HEADER":
                key = str(e.get("rowId") or e.get("id"))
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
    if not detail_pages:
        return
    header_pages = {pg for pg, _, _ in header_rows}
    if mode == "NONE":
        if header_rows:
            out.append(Finding(
                "RG-HDR-001", "major",
                "headerMode=NONE but column header rendered on "
                f"page(s) {sorted(header_pages)}"))
        return
    if fmt in ("XLSX", "PAGELESS", "CSV"):
        if len(header_rows) != 1:
            out.append(Finding(
                "RG-HDR-001", "major",
                f"{fmt} headerMode={mode} must render exactly one "
                f"header row, found {len(header_rows)}"))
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


CHECKS = (check_row_geometry, check_overlap, check_order_and_boundaries,
          check_merge, check_text_and_width, check_rows_and_totals,
          check_provenance_and_anchor, check_security,
          check_table_invariants,
          check_header_mode, check_fonts)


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
